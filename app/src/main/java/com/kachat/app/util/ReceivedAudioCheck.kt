package com.kachat.app.util

/**
 * Whether a received sound file may reach the system's player (iOS 3404f8b7 `ReceivedAudioCheck`, audit 2026-12-29): told by
 * its bytes, never by the type its sender names. A format not listed never plays. Pure, for tests.
 */
object ReceivedAudioCheck {
    private val rates = 8_000..192_000

    /** Lengths that can be shown: under a day. */
    fun isShownLength(durationMs: Long): Boolean = durationMs in 0L until 86_400_000L

    fun isPlayable(data: ByteArray): Boolean {
        if (data.size < 44) return false
        fun text(at: Int) = String(data, at, 4, Charsets.ISO_8859_1)
        fun byte(at: Int) = data[at].toInt() and 0xFF
        // an M4A starts with its first box's size, never another format's name
        if (text(4) == "ftyp") return byte(0) == 0
        if (text(0) == "RIFF" && text(8) == "WAVE") return isWave(data)
        if (text(0) == "fLaC") return isFlac(data)
        if (text(0) == "OggS" || text(0).startsWith("ID3")) return true
        // WebM, what K's own voice notes are (iPhone decodes those itself)
        if (byte(0) == 0x1A && byte(1) == 0x45 && byte(2) == 0xDF && byte(3) == 0xA3) return true
        // an MPEG audio frame's or an ADTS one's first bits
        return byte(0) == 0xFF && byte(1) and 0xE0 == 0xE0
    }

    /** Its "fmt " says plain samples, one or two channels, at a rate that exists. */
    private fun isWave(data: ByteArray): Boolean {
        val head = minOf(data.size, 4_096)
        fun number(at: Int, bytes: Int): Long = (0 until bytes).fold(0L) { sum, i -> sum or ((data[at + i].toLong() and 0xFF) shl (8 * i)) }
        var at = 12L
        while (at + 24 <= head) {
            val here = at.toInt()
            val size = number(here + 4, 4)
            if (String(data, here, 4, Charsets.ISO_8859_1) == "fmt ") {
                val kind = number(here + 8, 2)
                val channels = number(here + 10, 2)
                val rate = number(here + 12, 4)
                val block = number(here + 20, 2)
                val bits = number(here + 22, 2)
                return size >= 16 && kind in listOf(1L, 3L, 0xFFFEL) && channels in 1L..2L &&
                    rate in rates.first.toLong()..rates.last.toLong() && bits in listOf(8L, 16L, 24L, 32L, 64L) &&
                    block == channels * bits / 8
            }
            if (size > data.size) return false
            at += 8 + size + size % 2
        }
        return false
    }

    /** Its STREAMINFO: the first block, 34 bytes, a rate that exists, one or two channels. */
    private fun isFlac(data: ByteArray): Boolean {
        fun byte(at: Int) = data[at].toInt() and 0xFF
        if (byte(4) and 0x7F != 0 || byte(5) != 0 || byte(6) != 0 || byte(7) != 34) return false
        val rate = (byte(18) shl 12) or (byte(19) shl 4) or (byte(20) shr 4)
        val channels = ((byte(20) shr 1) and 0x07) + 1
        return rate in rates && channels in 1..2
    }
}
