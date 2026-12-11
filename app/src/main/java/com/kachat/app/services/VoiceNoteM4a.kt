package com.kachat.app.services

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile

/**
 * A "via Nextcloud" voice note as iPhone uploads it (iOS `exportRecordingAsM4A`, `AVAssetExportPresetAppleM4A`): AAC
 * (LC) in an MPEG-4 audio file, ".m4a", "audio/mp4", made from the full-length 48 kHz mono original. The recipients'
 * players (iPhone's AVPlayer included) play it; a WebM-Opus upload is one iPhone can't.
 *
 * The rate, channels and profile are the recording's own (48 kHz, mono) in AAC-LC, as Apple's M4A preset keeps
 * them; its bit rate isn't readable from iOS's code, so [BIT_RATE] is the AAC-LC rate it gives a mono voice track.
 */
object VoiceNoteM4a {
    const val SAMPLE_RATE = 48_000
    const val CHANNELS = 1
    const val BIT_RATE = 64_000
    private const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val TIMEOUT_US = 10_000L
    private const val STALL_NS = 5_000_000_000L

    /**
     * [source] - the note's original WAV, or a WebM-Opus recording (decoded first, as iOS decodes its WebM when it
     * has no original) - as an .m4a at [output]. Throws when it can't be made. Heavy: call it off the main thread.
     */
    fun export(source: File, output: File, scratchDir: File) {
        if (VoiceNoteCodec.isWav(source)) {
            encodeWav(source, output)
            return
        }
        val wav = File(scratchDir, "kachat-voice-pcm-${System.nanoTime()}.wav")
        try {
            VoiceNoteCodec.decodeWebMToWav(source.readBytes(), wav) ?: throw IllegalStateException("Audio export failed.")
            encodeWav(wav, output)
        } finally {
            wav.delete()
        }
    }

    private fun encodeWav(wav: File, output: File) {
        val (start, bytes) = VoiceNoteCodec.wavData(wav) ?: throw IllegalStateException("Audio export failed.")
        RandomAccessFile(wav, "r").use { raf ->
            raf.seek(start)
            val stream = object : InputStream() {
                var left = bytes
                override fun read(): Int = if (left <= 0) -1 else raf.read().also { if (it >= 0) left-- }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (left <= 0) return -1
                    val n = raf.read(b, off, minOf(len.toLong(), left).toInt())
                    if (n > 0) left -= n
                    return n
                }
            }
            encode(stream, output)
        }
    }

    /** 16-bit little-endian mono 48 kHz PCM from [pcm] as AAC-LC in an .m4a at [output]. Throws on failure. */
    fun encode(pcm: InputStream, output: File) {
        val format = MediaFormat.createAudioFormat(MIME, SAMPLE_RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16 * 1024)
        }
        val codec = MediaCodec.createEncoderByType(MIME)
        var muxer: MediaMuxer? = null
        var muxStarted = false
        var ok = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val mux = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            var track = -1
            val info = MediaCodec.BufferInfo()
            val chunk = ByteArray(16 * 1024)
            var carry = -1 // an odd byte held over, so every buffer holds whole samples
            var samples = 0L
            var inputDone = false
            var outputDone = false
            var lastProgress = System.nanoTime()
            while (!outputDone) {
                if (!inputDone) {
                    val index = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index) ?: throw IllegalStateException("No encoder input buffer")
                        buffer.clear()
                        val room = minOf(buffer.remaining(), chunk.size) and 1.inv()
                        var filled = 0
                        if (carry >= 0) {
                            chunk[0] = carry.toByte()
                            filled = 1
                            carry = -1
                        }
                        while (filled < room) {
                            val n = pcm.read(chunk, filled, room - filled)
                            if (n < 0) break
                            filled += n
                        }
                        if (filled % 2 == 1) {
                            carry = chunk[filled - 1].toInt() and 0xFF
                            filled--
                        }
                        val presentationUs = samples * 1_000_000L / SAMPLE_RATE
                        if (filled == 0) {
                            codec.queueInputBuffer(index, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            buffer.put(chunk, 0, filled)
                            codec.queueInputBuffer(index, 0, filled, presentationUs, 0)
                            samples += filled / 2
                        }
                        lastProgress = System.nanoTime()
                    }
                }
                val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = mux.addTrack(codec.outputFormat)
                        mux.start()
                        muxStarted = true
                    }
                    index >= 0 -> {
                        val buffer = codec.getOutputBuffer(index)
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (buffer != null && info.size > 0 && !isConfig) {
                            if (!muxStarted) throw IllegalStateException("Encoder output before its format")
                            buffer.position(info.offset)
                            buffer.limit(info.offset + info.size)
                            mux.writeSampleData(track, buffer, info)
                        }
                        codec.releaseOutputBuffer(index, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        lastProgress = System.nanoTime()
                    }
                    System.nanoTime() - lastProgress > STALL_NS -> throw IllegalStateException("Audio export stalled.")
                }
            }
            if (!muxStarted) throw IllegalStateException("Audio export failed.")
            mux.stop()
            muxStarted = false
            ok = true
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            muxer?.let { m ->
                if (muxStarted) runCatching { m.stop() }
                runCatching { m.release() }
            }
            if (!ok) output.delete()
        }
    }
}
