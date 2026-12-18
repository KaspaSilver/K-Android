package com.kachat.app.util

import java.security.MessageDigest

/**
 * SeedQR, the seed-as-a-QR-code format KasSigner reads and shows (SeedSigner's public spec; iOS 5.6 `SeedQR`,
 * owner 2026-12-15):
 * - Standard: each word's BIP39 index as four digits, 48 digits for 12 words, 96 for 24 (QR numeric mode).
 * - Compact: the seed's entropy as raw bytes, 16 or 32 (QR byte mode).
 * - KasSigner's Plain Text QR: the words, lower case, a space between each.
 * K shows the Standard one: KasSigner always loads it, where about one 24-word Compact code in 266,000 has the
 * shape of one of its own frames and never loads. Reading takes all three. The passphrase is never in a SeedQR.
 * Pure: tested by SeedQRTest.
 */
object SeedQR {
    /** The Standard SeedQR's digits, or null when a word isn't on the list or the count isn't 12 or 24. */
    fun standard(words: List<String>, wordList: List<String>): String? {
        val indices = indices(words, wordList) ?: return null
        if (!isValid(indices)) return null
        return indices.joinToString("") { it.toString().padStart(4, '0') }
    }

    /** The words of whatever seed code was scanned: its text (Standard digits, or Plain Text words) or its raw
     *  byte-mode payload (Compact). Null when it isn't a valid 12 or 24-word seed. */
    fun words(scannedText: String?, payload: ByteArray?, wordList: List<String>): List<String>? {
        scannedText?.trim()?.let { text ->
            wordsFromStandard(text, wordList)?.let { return it }
            wordsFromPlainText(text, wordList)?.let { return it }
        }
        if (payload != null) wordsFromCompact(payload, wordList)?.let { return it }
        return null
    }

    fun wordsFromStandard(text: String, wordList: List<String>): List<String>? {
        if (text.length != 48 && text.length != 96) return null
        if (!text.all { it in '0'..'9' }) return null
        val indices = (0 until text.length step 4).map { text.substring(it, it + 4).toInt() }
        if (indices.any { it >= 2048 }) return null
        if (wordList.size != 2048 || !isValid(indices)) return null
        return indices.map { wordList[it] }
    }

    fun wordsFromCompact(data: ByteArray, wordList: List<String>): List<String>? {
        if ((data.size != 16 && data.size != 32) || wordList.size != 2048) return null
        // any sixteen letters are some seed's bytes, so plain text is no seed: a real one is all printable once in
        // millions (iOS audit 2026-12-17 R4)
        if (data.all { (it.toInt() and 0xFF) in 0x20..0x7e }) return null
        val checksumBits = data.size / 4
        val checksum = (sha256(data)[0].toInt() and 0xFF) ushr (8 - checksumBits)
        val bits = ArrayList<Int>(data.size * 8 + checksumBits)
        for (byte in data) for (b in 7 downTo 0) bits.add(((byte.toInt() and 0xFF) ushr b) and 1)
        for (b in checksumBits - 1 downTo 0) bits.add((checksum ushr b) and 1)
        val count = bits.size / 11
        return (0 until count).map { i ->
            var index = 0
            for (k in 0 until 11) index = (index shl 1) or bits[i * 11 + k]
            wordList[index]
        }
    }

    fun wordsFromPlainText(text: String, wordList: List<String>): List<String>? {
        val words = text.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val indices = indices(words, wordList) ?: return null
        if (!isValid(indices)) return null
        return words
    }

    private fun indices(words: List<String>, wordList: List<String>): List<Int>? {
        if ((words.size != 12 && words.size != 24) || wordList.size != 2048) return null
        val lookup = HashMap<String, Int>(4096)
        wordList.forEachIndexed { i, word -> lookup[word] = i }
        return words.map { lookup[it.lowercase()] ?: return null }
    }

    /** 12 or 24 indices whose last bits are the BIP39 checksum of the rest. */
    private fun isValid(indices: List<Int>): Boolean {
        if (indices.size != 12 && indices.size != 24) return false
        val bits = ArrayList<Int>(indices.size * 11)
        for (index in indices) for (b in 10 downTo 0) bits.add((index ushr b) and 1)
        val entropyBytes = indices.size / 3 * 4
        val checksumBits = indices.size / 3
        val entropy = ByteArray(entropyBytes)
        for (i in 0 until entropyBytes * 8) if (bits[i] == 1) entropy[i / 8] = (entropy[i / 8].toInt() or (1 shl (7 - i % 8))).toByte()
        val expected = (sha256(entropy)[0].toInt() and 0xFF) ushr (8 - checksumBits)
        var actual = 0
        for (i in entropyBytes * 8 until bits.size) actual = (actual shl 1) or bits[i]
        return expected == actual
    }

    private fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    /** What every Copy of recovery words puts on the clipboard: one per line with its place, "1. spirit" (iOS 5.6
     *  `SeedPhrase.numbered`, owner 2026-12-17). K's own Paste leaves the numbers out. */
    fun numbered(words: List<String>): String =
        words.withIndex().joinToString("\n") { (i, word) -> "${i + 1}. $word" }
}
