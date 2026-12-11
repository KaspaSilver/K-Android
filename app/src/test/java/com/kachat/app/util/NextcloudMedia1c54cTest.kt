package com.kachat.app.util

import com.kachat.app.services.NextcloudFile
import com.kachat.app.services.NextcloudService
import com.kachat.app.services.VoiceNoteCodec
import com.kachat.app.ui.screens.nextcloudPickedKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.util.TimeZone

/** iOS 1c54aa68, third round: Nextcloud media named, shaped and drawn as iPhone does. */
class NextcloudMedia1c54cTest {
    private val utc = TimeZone.getTimeZone("UTC")
    // 2026-08-11 10:15:02 UTC
    private val at = 1_786_443_302_000L

    // Names

    @Test
    fun `uploads are named with iPhone's timestamp`() {
        assertEquals("20260811-101502", NextcloudMediaNames.stamp(at, utc))
        assertEquals("voice_20260811-101502.m4a", NextcloudMediaNames.voiceFilename(at, utc))
        assertEquals("audio/mp4", NextcloudMediaNames.VOICE.contentType)
        assertEquals("photo_20260811-101502.png", NextcloudMediaNames.photoFilename(NextcloudMediaNames.Kind("png", "image/png"), at, utc))
        assertEquals("video_20260811-101502.mov", NextcloudMediaNames.videoFilename("mov", at, utc))
    }

    @Test
    fun `a photo is named by what its bytes are`() {
        fun bytes(vararg b: Int) = ByteArray(16).also { b.forEachIndexed { i, v -> it[i] = v.toByte() } }
        assertEquals("jpg", NextcloudMediaNames.sniffImage(bytes(0xFF, 0xD8, 0xFF)).ext)
        assertEquals("image/png", NextcloudMediaNames.sniffImage(bytes(0x89, 0x50, 0x4E, 0x47)).contentType)
        assertEquals("gif", NextcloudMediaNames.sniffImage(bytes(0x47, 0x49, 0x46, 0x38)).ext)
        assertEquals("webp", NextcloudMediaNames.sniffImage("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".toByteArray(Charsets.ISO_8859_1)).ext)
        val heic = NextcloudMediaNames.sniffImage("\u0000\u0000\u0000\u0018ftypheic".toByteArray(Charsets.ISO_8859_1))
        assertEquals(NextcloudMediaNames.Kind("heic", "image/heic"), heic)
        // an AVIF is an ISO-BMFF image too: iPhone calls it heic
        assertEquals("heic", NextcloudMediaNames.sniffImage("\u0000\u0000\u0000\u0018ftypavif".toByteArray(Charsets.ISO_8859_1)).ext)
        assertEquals(NextcloudMediaNames.Kind("jpg", "image/jpeg"), NextcloudMediaNames.sniffImage(bytes(1, 2, 3)))
    }

    @Test
    fun `a video keeps mp4 only when it was one, and its fallbacks follow in iPhone's order`() {
        assertEquals(listOf("mp4", "mov", "m4v"), NextcloudMediaNames.videoTypesFor("mp4").map { it.ext })
        assertEquals(listOf("mov", "mp4", "m4v"), NextcloudMediaNames.videoTypesFor("mov").map { it.ext })
        assertEquals(listOf("mov", "mp4", "m4v"), NextcloudMediaNames.videoTypesFor("3gp").map { it.ext })
        assertEquals("mp4", NextcloudMediaNames.videoSourceExt("VID_20260811.MP4", "video/quicktime"))
        assertEquals("mov", NextcloudMediaNames.videoSourceExt(null, "video/quicktime"))
        assertEquals("mov", NextcloudMediaNames.videoSourceExt("no extension", null))
        assertEquals("webm", NextcloudMediaNames.videoSourceExt(null, "video/webm"))
    }

    @Test
    fun `a stored name keeps letters of any script, dot, dash and underscore`() {
        assertEquals("photo_20260811-101502.jpg", NextcloudService.sanitizedMediaFilename("photo_20260811-101502.jpg"))
        assertEquals("Fotoğraf_é_.heic", NextcloudService.sanitizedMediaFilename("Fotoğraf é!.heic"))
        assertEquals("K Address Book.csv", NextcloudService.sanitizedMediaFilename("K Address Book.csv", keepSpaces = true))
        assertEquals("file", NextcloudService.sanitizedMediaFilename(""))
    }

    @Test
    fun `a picked file's card kind follows iPhone's`() {
        fun file(name: String, type: String? = null) = NextcloudFile(name, name, false, type, 10L, null)
        assertEquals("image", nextcloudPickedKind(file("a.HEIC")))
        assertEquals("video", nextcloudPickedKind(file("a.mov")))
        assertEquals("audio", nextcloudPickedKind(file("voice_1.m4a")))
        assertEquals("pdf", nextcloudPickedKind(file("doc.pdf")))
        assertEquals("file", nextcloudPickedKind(file("notes.txt")))
    }

    // Fast start

    private fun box(type: String, body: ByteArray): ByteArray {
        val out = ByteBuffer.allocate(8 + body.size)
        out.putInt(8 + body.size)
        out.put(type.toByteArray(Charsets.ISO_8859_1))
        out.put(body)
        return out.array()
    }

    private fun stco(vararg offsets: Int): ByteArray {
        val b = ByteBuffer.allocate(8 + 4 * offsets.size)
        b.putInt(0)
        b.putInt(offsets.size)
        offsets.forEach { b.putInt(it) }
        return box("stco", b.array())
    }

    private fun moovWith(table: ByteArray) =
        box("moov", box("mvhd", ByteArray(12)) + box("trak", box("mdia", box("minf", box("stbl", table)))))

    @Test
    fun `the index moves ahead of the media and its chunk offsets move with it`() {
        val ftyp = box("ftyp", "isom\u0000\u0000\u0002\u0000".toByteArray(Charsets.ISO_8859_1))
        val mdat = box("mdat", ByteArray(40) { it.toByte() })
        val firstChunk = ftyp.size + 8
        val moov = moovWith(stco(firstChunk, firstChunk + 20))
        val file = ftyp + mdat + moov
        val out = Mp4FastStart.fastStart(file)
        assertEquals(file.size, out.size)
        val boxes = Mp4FastStart.topLevelBoxes(out.size.toLong()) { o, n -> out.copyOfRange(o.toInt(), o.toInt() + n) }!!
        assertEquals(listOf("ftyp", "moov", "mdat"), boxes.map { it.type })
        // the chunks' bytes are where the shifted offsets say
        val moved = out.copyOfRange(boxes[1].offset.toInt(), (boxes[1].offset + boxes[1].size).toInt())
        val table = ByteBuffer.wrap(moved, moved.size - 8, 8)
        val first = table.int
        val second = table.int
        assertEquals(firstChunk + moov.size, first)
        assertEquals(0.toByte(), out[first])
        assertEquals(20.toByte(), out[second])
    }

    @Test
    fun `a file already in that order, or one that doesn't parse, is left as it is`() {
        val ftyp = box("ftyp", ByteArray(8))
        val moov = moovWith(stco(100))
        val ordered = ftyp + moov + box("mdat", ByteArray(4))
        assertSame(ordered, Mp4FastStart.fastStart(ordered))
        val broken = ftyp + box("mdat", ByteArray(4)) + ByteArray(3)
        assertSame(broken, Mp4FastStart.fastStart(broken))
    }

    @Test
    fun `an offset that would pass 32 bits leaves the table alone`() {
        val moov = moovWith(stco(-2)) // 0xFFFFFFFE
        assertFalse(Mp4FastStart.shiftChunkOffsets(moov.copyOf(), 16))
        val fits = moovWith(stco(1000))
        assertTrue(Mp4FastStart.shiftChunkOffsets(fits, 16))
        assertEquals(1016, ByteBuffer.wrap(fits, fits.size - 4, 4).int)
    }

    @Test
    fun `the file rewrite matches the in-memory one`() {
        val ftyp = box("ftyp", ByteArray(8))
        val mdat = box("mdat", ByteArray(64) { (it * 3).toByte() })
        val file = ftyp + mdat + moovWith(stco(ftyp.size + 8))
        val input = File.createTempFile("fs-in", ".mov").apply { writeBytes(file) }
        val output = File.createTempFile("fs-out", ".mov")
        try {
            assertTrue(Mp4FastStart.rewrite(input, output))
            assertArrayEquals(Mp4FastStart.fastStart(file), output.readBytes())
        } finally {
            input.delete()
            output.delete()
        }
    }

    // The voice note's original

    @Test
    fun `a Nextcloud note's original is a WAV its samples read back from`() {
        val samples = ShortArray(4801) { (it * 7 - 3000).toShort() }
        val wav = File.createTempFile("orig", ".wav")
        try {
            VoiceNoteCodec.writeWav(samples, wav)
            assertTrue(VoiceNoteCodec.isWav(wav))
            val (start, bytes) = VoiceNoteCodec.wavData(wav)!!
            assertEquals(44L, start)
            assertEquals(samples.size * 2L, bytes)
            val raw = wav.readBytes().copyOfRange(44, 44 + samples.size * 2)
            val back = ShortArray(samples.size)
            ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(back)
            assertArrayEquals(samples, back)
        } finally {
            wav.delete()
        }
        val webm = File.createTempFile("rec", ".webm").apply { writeBytes(byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())) }
        try {
            assertFalse(VoiceNoteCodec.isWav(webm))
        } finally {
            webm.delete()
        }
    }
}
