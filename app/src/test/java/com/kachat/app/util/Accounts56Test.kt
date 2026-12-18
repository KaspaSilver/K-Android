package com.kachat.app.util

import org.bitcoinj.base.Base58
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.HDKeyDerivation
import org.bitcoinj.crypto.MnemonicCode
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 5.6: RIPEMD-160 (scripts/test_ripemd160.swift's reference vectors), SeedQR (scripts/test_seedqr.swift's cases,
 *  the expected codes worked out from the BIP39 list), the kpub writer and the numbered copy of the words. */
class Accounts56Test {
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private val list: List<String> = MnemonicCode.INSTANCE.wordList

    @Test
    fun ripemd160ReferenceVectors() {
        val vectors = listOf(
            "" to "9c1185a5c5e9fc54612808977ee8f548b2258d31",
            "a" to "0bdc9d2d256b3ee9daae347be6f4dc835a467ffe",
            "abc" to "8eb208f7e05d987a9b044a8e98c6b087f15a0bfc",
            "message digest" to "5d0689ef49d2fae572b881b123a85ffa21595f36",
            "abcdefghijklmnopqrstuvwxyz" to "f71c27109c692c1b56bbdceb5b9d2865b3708dbc",
            "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq" to "12a053384a9c0c88e405a06c27dcf49ada62eb2b",
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789" to "b0e20b6e3116640286ed3a87a5713079b21f5189",
            "1234567890".repeat(8) to "9b752e45573d4b39f4dbd3323cab82bf63326bfb",
            "a".repeat(1_000_000) to "52783243c1697bdbe16d37f97f68f08325dc1528",
        )
        for ((input, expected) in vectors) assertEquals(input.take(20), expected, hex(RIPEMD160.hash(input.toByteArray())))
    }

    private val abandon12 = List(11) { "abandon" } + "about"
    private val abandon24 = List(23) { "abandon" } + "art"
    private val zoo12 = List(11) { "zoo" } + "wrong"

    @Test
    fun seedQrKnownSeeds() {
        val cases = listOf(
            Triple(abandon12, "0000".repeat(11) + "0003", ByteArray(16)),
            Triple(abandon24, "0000".repeat(23) + "0102", ByteArray(32)),
            Triple(zoo12, "2047".repeat(11) + "2037", ByteArray(16) { 0xFF.toByte() }),
        )
        for ((words, standard, compact) in cases) {
            assertEquals(standard, SeedQR.standard(words, list))
            assertEquals(words, SeedQR.words(standard, null, list))
            assertEquals(words, SeedQR.words(null, compact, list))
            assertEquals(words, SeedQR.words(words.joinToString(" "), null, list))
            // KasSigner's Plain Text QR, any case and spacing
            assertEquals(words, SeedQR.words("  " + words.joinToString("  \n").uppercase() + " ", null, list))
        }
    }

    @Test
    fun seedQrRoundTrips() {
        val random = java.util.Random(56)
        repeat(500) { n ->
            val bytes = ByteArray(if (n % 2 == 0) 16 else 32).also { random.nextBytes(it) }
            // all-printable bytes are refused as plain text; a real seed is that once in millions
            if (bytes.all { (it.toInt() and 0xFF) in 0x20..0x7e }) return@repeat
            val words = SeedQR.wordsFromCompact(bytes, list)
            assertNotNull(words)
            assertEquals(MnemonicCode.INSTANCE.toMnemonic(bytes), words)
            val digits = SeedQR.standard(words!!, list)
            assertNotNull(digits)
            assertEquals(words, SeedQR.wordsFromStandard(digits!!, list))
        }
    }

    @Test
    fun seedQrRefusals() {
        // a bad checksum, a wrong length, a non-word, a printable 16-byte payload, junk
        assertNull(SeedQR.standard(List(12) { "abandon" }, list))
        assertNull(SeedQR.words("0".repeat(47), null, list))
        assertNull(SeedQR.words("0000".repeat(12), null, list))
        assertNull(SeedQR.words("kaspa:qqxyz", ByteArray(20) { 1 }, list))
        assertNull(SeedQR.words(null, "abcdefghijklmnop".toByteArray(), list))
        assertNull(SeedQR.standard(abandon12.dropLast(1) + "notaword", list))
        assertNull(SeedQR.words("9999".repeat(12), null, list))
    }

    @Test
    fun numberedWords() {
        assertEquals("1. abandon\n2. abandon\n3. about", SeedQR.numbered(listOf("abandon", "abandon", "about")))
    }

    @Test
    fun kpubMatchesBip32AndDerivesTheSameAddresses() {
        val seed = MnemonicCode.toSeed(abandon24, "")
        val master = HDKeyDerivation.createMasterPrivateKey(seed)
        val coinType = HDKeyDerivation.deriveChildKey(HDKeyDerivation.deriveChildKey(master, ChildNumber(44, true)), ChildNumber(111111, true))
        for (account in 0..1) {
            val node = HDKeyDerivation.deriveChildKey(coinType, ChildNumber(account, true))
            val kpub = KaspaExtendedPublicKey.serialize(node.pubKey, node.chainCode, 3, coinType.pubKey, account or 0x80000000.toInt())
            assertNotNull(kpub)
            assertEquals("kpub", kpub!!.take(4))
            // the same 78 bytes as bitcoinj's own xpub, but for the four version bytes
            val ours = Base58.decodeChecked(kpub)
            val theirs = Base58.decodeChecked(node.serializePubB58(org.bitcoinj.base.BitcoinNetwork.MAINNET))
            assertArrayEquals(theirs.copyOfRange(4, 78), ours.copyOfRange(4, 78))
            // and what it derives is what the private node derives
            val root = KaspaExtendedPublicKey.toDeterministicKey(KaspaExtendedPublicKey.parse(kpub).getOrThrow())
            val viaKpub = KaspaExtendedPublicKey.deriveChildAddress(root, 0, 7, "kaspa")
            val priv = HDKeyDerivation.deriveChildKey(HDKeyDerivation.deriveChildKey(node, ChildNumber(0, false)), ChildNumber(7, false))
            assertEquals(KaspaAddress.encode("kaspa", 0x00, priv.pubKey.copyOfRange(1, 33)), viaKpub)
        }
        assertNull(KaspaExtendedPublicKey.serialize(ByteArray(32), ByteArray(32), 3, ByteArray(33), 0))
    }

    @Test
    fun ethereumHexTakesAsciiDigitsOnly() {
        assertNull(EthereumHex.bytes("０a"))
        assertNull(EthereumHex.bytes("+a"))
        assertArrayEquals(byteArrayOf(0x0a, 0xff.toByte()), EthereumHex.bytes("0x0aFF"))
    }
}
