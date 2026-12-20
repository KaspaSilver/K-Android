package com.kachat.app.services.quantumsafe

import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.MessageProtocol
import com.kachat.app.util.Schnorr
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/**
 * iPhone's `QuantumSafeSelfTest`, "the app's reader" and "sending" parts: the reader as chats use it, and the real payload
 * builders sealing the quantum-safe way once a chat has a key or a text carries its setup.
 */
class QuantumSafeFlowTest {
    private val seedA = ByteArray(64) { it.toByte() }
    private val seedB = ByteArray(64) { (255 - it).toByte() }
    private val privA = ByteArray(32) { 0x11 }
    private val privB = ByteArray(32) { 0x22 }
    private val pubA = Schnorr.publicKeyXOnly(privA)
    private val pubB = Schnorr.publicKeyXOnly(privB)
    private val addrA = KaspaAddress.encode("kaspa", 0, pubA)
    private val addrB = KaspaAddress.encode("kaspa", 0, pubB)
    private val keysA = QuantumSafeKeys(seedA, addrA)
    private val keysB = QuantumSafeKeys(seedB, addrB)

    @Before
    fun setUp() {
        QuantumSafeChatKeyStore.memoryOnly = true
        QuantumSafe.sends = true
        QuantumSafeChatKeyStore.removeAll(addrA)
        QuantumSafeChatKeyStore.removeAll(addrB)
    }

    @After
    fun tearDown() {
        QuantumSafeAccount.setForTest(null)
    }

    private fun ctx(keys: QuantumSafeKeys, priv: ByteArray, peer: String?) = QuantumSafeReader.Context(keys.account, keys, priv, peer)

    private fun sealedOf(payload: ByteArray): ByteArray =
        Base64.getDecoder().decode(String(payload, Charsets.UTF_8).substringAfterLast(':'))

    private fun asA() { QuantumSafeAccount.setForTest(keysA) }
    private fun asB() { QuantumSafeAccount.setForTest(keysB) }

    @Test
    fun `a text carries the setup, then both directions are protected`() {
        val recordB = QuantumSafeKeyRecord.make(keysB, 0, 1_800_000_000_000, privB)
        asA()
        // without an offer, today's way
        val plain = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("no key yet", pubB, privA))
        assertNull(QuantumSafeCipher.kind(sealedOf(plain)))
        assertFalse(QuantumSafeLedger.isSealed(plain))

        val offer = QuantumSafeSetupOffer(addrA, addrB, recordB, keysA.selfKey)
        val first = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("first protected", pubB, privA, offer))
        assertEquals(QuantumSafeCipher.SETUP, QuantumSafeCipher.kind(sealedOf(first)))
        val sentKey = offer.chatKey(first)
        assertNotNull(sentKey)
        QuantumSafeChatKeyStore.add(sentKey!!)
        val second = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("second", pubB, privA))
        assertEquals(QuantumSafeCipher.MESSAGE, QuantumSafeCipher.kind(sealedOf(second)))
        val pay = MessageProtocol.buildPaymentPayload("for lunch", 5, pubB, privA)
        assertTrue(QuantumSafeLedger.isSealed(first) && QuantumSafeLedger.isSealed(second) && QuantumSafeLedger.isSealed(pay))
        // the indexer's hex(base64) form too
        val field = String(second, Charsets.UTF_8).substringAfterLast(':')
        assertTrue(QuantumSafeLedger.isSealedHex(QuantumSafeCipher.hex(field.toByteArray(Charsets.UTF_8))))
        // a photo goes protected too
        val media = """{"type":"media","mime":"image/jpeg","data":"data:image/jpeg;base64,AAAA"}"""
        assertEquals(QuantumSafeCipher.MESSAGE, QuantumSafeCipher.kind(sealedOf(
            MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual(media, pubB, privA)))))

        // B reads all of it
        asB()
        val ctxB = ctx(keysB, privB, addrA)
        val (_, firstSealed) = MessageProtocol.parseCommPayload(first)!!
        assertEquals("first protected", MessageProtocol.decrypt(firstSealed, privB, ctxB))
        val (_, secondSealed) = MessageProtocol.parseCommPayload(second)!!
        assertEquals("second", MessageProtocol.decrypt(secondSealed, privB, ctxB))
        assertEquals("for lunch", MessageProtocol.decryptPaymentPayload(pay, privB, ctxB)?.message)
        // B's reply is protected, and A reads it
        val back = MessageProtocol.buildCommPayload("def", MessageProtocol.encryptContextual("reply", pubA, privB))
        assertEquals(QuantumSafeCipher.MESSAGE, QuantumSafeCipher.kind(sealedOf(back)))
        asA()
        QuantumSafeChatKeyStore.add(sentKey)
        val (_, backSealed) = MessageProtocol.parseCommPayload(back)!!
        assertEquals("reply", MessageProtocol.decrypt(backSealed, privA, ctx(keysA, privA, addrB)))
        // A reads its own sends back
        assertEquals("second", MessageProtocol.decryptSentMessage(QuantumSafeCipher.hex(second), privA, pubB, ctx(keysA, privA, addrB)))
        assertEquals("for lunch", MessageProtocol.decryptSentPayment(pay, privA, pubB, ctx(keysA, privA, addrB))?.message)
    }

    @Test
    fun `a reply waits for its setup, then opens, and A's other device reads both`() {
        val pkB = QuantumSafeKEM.publicKey(keysB.kemSeed(0))
        val (ct, ss) = QuantumSafeKEM.encapsulate(pkB)
        val ssEc = KasiaCipher.ecdhSharedX(privA, byteArrayOf(2) + pubB)
        val (setupBlob, chat) = QuantumSafeCipher.makeSetup("hello from A".toByteArray(), 0, ct, ss, ssEc, addrA, addrB, keysA.selfKey)
        val reply = QuantumSafeCipher.sealMessage("hi A, B here".toByteArray(), chat, addrB)

        asB()
        assertNull(QuantumSafeReader.openSealed(reply, privB, ctx(keysB, privB, addrA)))
        // a setup with no counterpart isn't guessed
        assertNull(QuantumSafeReader.openSealed(setupBlob, privB, ctx(keysB, privB, null)))
        assertEquals("hello from A", QuantumSafeReader.openSealed(setupBlob, privB, ctx(keysB, privB, addrA)))
        assertEquals("hi A, B here", QuantumSafeReader.openSealedSent(reply, privB, ByteArray(0), ctx(keysB, privB, addrA)))
        assertEquals("hello from A", QuantumSafeReader.openSealed(setupBlob, privB, ctx(keysB, privB, null)))
        assertEquals(1, QuantumSafeChatKeyStore.keys(addrA).size)

        asA()
        assertEquals("hello from A", QuantumSafeReader.openSealedSent(setupBlob, privA, ByteArray(0), ctx(keysA, privA, addrB)))
        assertEquals("hi A, B here", QuantumSafeReader.openSealed(reply, privA, ctx(keysA, privA, addrB)))
        // today's messages still read
        val old = KasiaCipher.encrypt("plain", pubA)
        assertEquals("plain", QuantumSafeReader.openSealed(old.toBytes(), privA, ctx(keysA, privA, addrB)))
    }

    @Test
    fun `with two keys, the one they started`() {
        val recordB = QuantumSafeKeyRecord.make(keysB, 0, 1_800_000_000_000, privB)
        asA()
        val offer = QuantumSafeSetupOffer(addrA, addrB, recordB, keysA.selfKey)
        val first = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("mine", pubB, privA, offer))
        QuantumSafeChatKeyStore.add(offer.chatKey(first)!!)
        val pkA = QuantumSafeKEM.publicKey(keysA.kemSeed(0))
        val (ctB, ssXB) = QuantumSafeKEM.encapsulate(pkA)
        val (_, keyFromB) = QuantumSafeCipher.makeSetup("x".toByteArray(), 0, ctB, ssXB, ByteArray(32) { 1 }, addrB, addrA, keysB.selfKey)
        QuantumSafeChatKeyStore.add(keyFromB)
        val third = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("third", pubB, privA))
        assertTrue(QuantumSafeCipher.messageConvId(sealedOf(third))!!.contentEquals(keyFromB.convId))
    }

    @Test
    fun `notes to yourself are self-sealed`() {
        asA()
        val toSelf = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("a note", pubA, privA))
        assertEquals(QuantumSafeCipher.SELF_SEALED, QuantumSafeCipher.kind(sealedOf(toSelf)))
        val (_, sealed) = MessageProtocol.parseCommPayload(toSelf)!!
        assertEquals("a note", MessageProtocol.decrypt(sealed, privA, ctx(keysA, privA, null)))
        val note = com.kachat.app.util.SavedHandshakeNote.payload("""{"type":"contact"}""", pubA, addrA)
        val body = note.copyOfRange(com.kachat.app.util.SavedHandshakeNote.PREFIX.length, note.size)
        assertEquals(QuantumSafeCipher.SELF_SEALED, QuantumSafeCipher.kind(body))
    }

    @Test
    fun `sending off seals today's way`() {
        asA()
        QuantumSafe.sends = false
        try {
            val toSelf = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("a note", pubA, privA))
            assertNull(QuantumSafeCipher.kind(sealedOf(toSelf)))
        } finally {
            QuantumSafe.sends = true
        }
    }
}
