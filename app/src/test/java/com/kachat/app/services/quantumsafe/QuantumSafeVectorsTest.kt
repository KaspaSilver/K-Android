package com.kachat.app.services.quantumsafe

import com.google.gson.JsonParser
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.Schnorr
import org.bouncycastle.crypto.prng.FixedSecureRandom
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The shared vectors every K client checks itself against (iPhone's QUANTUM_SAFE_VECTORS.json, written by its
 * `QuantumSafeSelfTest`, draft-connolly-cfrg-xwing-kem-06), and the self-test's own checks.
 */
class QuantumSafeVectorsTest {
    private val v: Map<String, String> = run {
        val text = javaClass.classLoader!!.getResourceAsStream("QUANTUM_SAFE_VECTORS.json")!!.bufferedReader().readText()
        JsonParser.parseString(text).asJsonObject.entrySet().associate { it.key to it.value.asString }
    }

    private fun b(name: String): ByteArray = KasiaCipher.hexBytes(v.getValue(name))!!
    private fun hex(bytes: ByteArray) = QuantumSafeCipher.hex(bytes)

    private val addrA get() = v.getValue("addressA")
    private val addrB get() = v.getValue("addressB")
    private val keysA get() = QuantumSafeKeys(b("seedA"), addrA)
    private val keysB get() = QuantumSafeKeys(b("seedB"), addrB)

    @Test
    fun `addresses come from the chatting keys`() {
        assertEquals(addrA, KaspaAddress.encode("kaspa", 0, Schnorr.publicKeyXOnly(b("chattingPrivateKeyA"))))
        assertEquals(addrB, KaspaAddress.encode("kaspa", 0, Schnorr.publicKeyXOnly(b("chattingPrivateKeyB"))))
        assertEquals("draft-connolly-cfrg-xwing-kem-06", v["xwingDraft"])
    }

    @Test
    fun `keys from the words`() {
        assertEquals(v["rootA"], hex(keysA.root))
        assertEquals(v["selfKeyA"], hex(keysA.selfKey))
        assertEquals(v["archiveKeyA"], hex(keysA.archiveKey))
        assertEquals(v["kemSeedA0"], hex(keysA.kemSeed(0)))
        assertEquals(v["sigSeedA0"], hex(keysA.sigSeed(0)))
        assertEquals(v["kemSeedB0"], hex(keysB.kemSeed(0)))
        assertEquals(v["sigSeedB0"], hex(keysB.sigSeed(0)))
        val testnet = QuantumSafeKeys(b("seedA"), "kaspatest:" + addrA.substringAfter(":"))
        assertFalse(testnet.root.contentEquals(keysA.root))
        assertFalse(keysA.kemSeed(0).contentEquals(keysA.kemSeed(1)))
    }

    @Test
    fun `public keys match iPhone's`() {
        assertEquals(v["xwingPublicKeyB0"], hex(QuantumSafeKEM.publicKey(keysB.kemSeed(0))))
        assertEquals(v["mldsaPublicKeyA0"], hex(QuantumSafeSigner.publicKey(keysA.sigSeed(0))))
    }

    @Test
    fun `the fixed encapsulation`() {
        assertEquals(v["ssX"], hex(QuantumSafeKEM.decapsulate(b("setupCiphertext"), keysB.kemSeed(0))))
        // with iPhone's fixed randomness, BouncyCastle makes the same ciphertext
        val (ct, ss) = QuantumSafeKEM.encapsulate(b("xwingPublicKeyB0"), FixedSecureRandom(b("encapEntropy")))
        assertEquals(v["setupCiphertext"], hex(ct))
        assertEquals(v["ssX"], hex(ss))
    }

    @Test
    fun `random encapsulations open`() {
        val pk = QuantumSafeKEM.publicKey(keysB.kemSeed(0))
        val (ct, ss) = QuantumSafeKEM.encapsulate(pk)
        assertArrayEquals(ss, QuantumSafeKEM.decapsulate(ct, keysB.kemSeed(0)))
        assertFalse(ss.contentEquals(QuantumSafeKEM.decapsulate(ct, keysA.kemSeed(0))))
    }

    @Test
    fun `the setup, both ways`() {
        val ssEcA = KasiaCipher.ecdhSharedX(b("chattingPrivateKeyA"), Schnorr.publicKeyXOnly(b("chattingPrivateKeyB")))
        val ssEcB = KasiaCipher.ecdhSharedX(b("chattingPrivateKeyB"), Schnorr.publicKeyXOnly(b("chattingPrivateKeyA")))
        assertEquals(v["ssEc"], hex(ssEcA))
        assertArrayEquals(ssEcA, ssEcB)
        val (blob, chat) = QuantumSafeCipher.makeSetup(b("setupPlaintext"), 0, b("setupCiphertext"), b("ssX"), ssEcA, addrA, addrB,
            keysA.selfKey, b("setupWrapNonce"), b("setupNonce"))
        assertEquals(v["setupBlob"], hex(blob))
        assertEquals(v["convId"], hex(chat.convId))
        assertEquals(v["chatKey"], hex(chat.key))
        assertEquals(v["directionKeyA"], hex(chat.directionKey(addrA)))
        assertEquals(v["directionKeyB"], hex(chat.directionKey(addrB)))

        val setup = QuantumSafeCipher.parseSetup(b("setupBlob"))!!
        assertEquals(QuantumSafeCipher.SETUP, QuantumSafeCipher.kind(blob))
        val ssXB = QuantumSafeKEM.decapsulate(setup.ciphertext, keysB.kemSeed(setup.kid))
        val atB = QuantumSafeCipher.openSetupAsRecipient(setup, ssXB, ssEcB, addrA, addrB)
        assertArrayEquals(b("setupPlaintext"), atB.first)
        assertEquals(chat, atB.second)
        val atA = QuantumSafeCipher.openSetupAsSender(setup, keysA.selfKey, addrA, addrB)
        assertArrayEquals(b("setupPlaintext"), atA.first)
        assertEquals(chat, atA.second)
        assertNull(runCatching { QuantumSafeCipher.openSetupAsSender(setup, keysB.selfKey, addrA, addrB) }.getOrNull())
        assertNull(runCatching { QuantumSafeCipher.openSetupAsRecipient(setup, ssXB, ByteArray(32), addrA, addrB) }.getOrNull())
        val bad = blob.copyOf().also { it[200] = (it[200].toInt() xor 1).toByte() }
        val badSetup = QuantumSafeCipher.parseSetup(bad)!!
        val badSs = QuantumSafeKEM.decapsulate(badSetup.ciphertext, keysB.kemSeed(0))
        assertNull(runCatching { QuantumSafeCipher.openSetupAsRecipient(badSetup, badSs, ssEcB, addrA, addrB) }.getOrNull())
    }

    @Test
    fun `the reply, and the other direction refused`() {
        val setup = QuantumSafeCipher.parseSetup(b("setupBlob"))!!
        val chat = QuantumSafeCipher.openSetupAsSender(setup, keysA.selfKey, addrA, addrB).second
        val reply = QuantumSafeCipher.sealMessage(b("replyPlaintext"), chat, addrB, b("replyNonce"))
        assertEquals(v["replyBlob"], hex(reply))
        assertArrayEquals(chat.convId, QuantumSafeCipher.messageConvId(reply))
        assertArrayEquals(b("replyPlaintext"), QuantumSafeCipher.openMessage(b("replyBlob"), chat, addrB))
        assertNull(runCatching { QuantumSafeCipher.openMessage(reply, chat, addrA) }.getOrNull())
        val bad = reply.copyOf().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        assertNull(runCatching { QuantumSafeCipher.openMessage(bad, chat, addrB) }.getOrNull())
        assertEquals(b("replyPlaintext").size + 40, reply.size)
    }

    @Test
    fun `self-sealed`() {
        val sealed = QuantumSafeCipher.sealSelf(b("selfPlaintext"), keysA.selfKey, b("selfNonce"))
        assertEquals(v["selfBlob"], hex(sealed))
        assertArrayEquals(b("selfPlaintext"), QuantumSafeCipher.openSelf(sealed, keysA.selfKey))
        assertNull(runCatching { QuantumSafeCipher.openSelf(sealed, keysB.selfKey) }.getOrNull())
    }

    @Test
    fun `the box`() {
        val box = QuantumSafeCipher.sealBox(b("boxPlaintext"), 0, b("setupCiphertext"), b("ssX"), addrB, b("boxNonce"))
        assertEquals(v["boxBlob"], hex(box))
        val parsed = QuantumSafeCipher.parseBox(b("boxBlob"))!!
        val ss = QuantumSafeKEM.decapsulate(parsed.ciphertext, keysB.kemSeed(parsed.kid))
        assertArrayEquals(b("boxPlaintext"), QuantumSafeCipher.openBox(parsed, ss, addrB))
        assertNull(runCatching { QuantumSafeCipher.openBox(parsed, ss, addrA) }.getOrNull())
        val ssA = QuantumSafeKEM.decapsulate(parsed.ciphertext, keysA.kemSeed(0))
        assertNull(runCatching { QuantumSafeCipher.openBox(parsed, ssA, addrB) }.getOrNull())
    }

    @Test
    fun `iPhone's key record verifies here`() {
        val record = QuantumSafeKeyRecord.parse(b("recordA0"))
        assertNotNull(record)
        assertEquals(6558, b("recordA0").size)
        assertTrue(record!!.isValid(addrA))
        assertFalse(record.isValid(addrB))
        assertEquals(v["recordMessageA0"], hex(QuantumSafeKeyRecord.message(0, record.createdMs, record.kemPublicKey, record.signingPublicKey, addrA)))
        assertEquals(v["mldsaPublicKeyA0"], hex(record.signingPublicKey))
        val forged = b("recordA0").also { it[30] = (it[30].toInt() xor 1).toByte() }
        assertFalse(QuantumSafeKeyRecord.parse(forged)?.isValid(addrA) ?: false)
    }

    @Test
    fun `a record made here verifies, and key changes need the old key`() {
        val record = QuantumSafeKeyRecord.make(keysA, 0, 1_800_000_000_000, b("chattingPrivateKeyA"))
        assertTrue(record.isValid(addrA))
        assertEquals(6558, record.encoded.size)
        assertEquals(record, QuantumSafeKeyRecord.fromStashedHex(hex(record.encoded)))
        val change = QuantumSafeKeyRecord.make(keysA, 1, 1_800_000_001_000, b("chattingPrivateKeyA"))
        assertTrue(change.isValid(addrA, record.signingPublicKey))
        assertFalse(change.isValid(addrA))
        assertFalse(change.isValid(addrA, record.signingPublicKey.reversedArray()))
    }
}
