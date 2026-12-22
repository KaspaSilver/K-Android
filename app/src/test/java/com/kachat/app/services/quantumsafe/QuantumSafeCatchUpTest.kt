package com.kachat.app.services.quantumsafe

import com.kachat.app.repository.ChatRepository
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.MessageProtocol
import com.kachat.app.util.Schnorr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

/** Quantum-safe messages an older K read past are read again, once per account (K Desktop 5.6 (26), owner 2026-12-21). */
class QuantumSafeCatchUpTest {
    private val privA = ByteArray(32) { 0x11 }
    private val privB = ByteArray(32) { 0x22 }
    private val pubB = Schnorr.publicKeyXOnly(privB)
    private val addrA = KaspaAddress.encode("kaspa", 0, Schnorr.publicKeyXOnly(privA))
    private val addrB = KaspaAddress.encode("kaspa", 0, pubB)
    private val keysA = QuantumSafeKeys(ByteArray(64) { it.toByte() }, addrA)
    private val keysB = QuantumSafeKeys(ByteArray(64) { (255 - it).toByte() }, addrB)
    private val began = QuantumSafeCatchUp.BEGAN_MS

    @Before
    fun setUp() {
        QuantumSafeChatKeyStore.memoryOnly = true
        QuantumSafe.sends = true
        for (address in listOf(addrA, addrB)) {
            QuantumSafeChatKeyStore.removeAll(address)
            QuantumSafeCatchUp.removeAll(address)
        }
    }

    @After
    fun tearDown() {
        QuantumSafeAccount.setForTest(null)
        for (address in listOf(addrA, addrB)) QuantumSafeCatchUp.removeAll(address)
    }

    @Test
    fun `once per account and part, again once its words are back`() {
        assertEquals("2026-12-18T00:00:00Z", Instant.ofEpochMilli(began).toString())
        QuantumSafeCatchUp.noteDone(addrA.uppercase(), QuantumSafeCatchUp.Part.CHATS)
        QuantumSafeCatchUp.forgetCacheForTest()
        assertFalse(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.CHATS))
        assertTrue(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.GROUPS))
        assertTrue(QuantumSafeCatchUp.isDue(addrB, QuantumSafeCatchUp.Part.CHATS))
        QuantumSafeCatchUp.forgetDone(addrA)
        QuantumSafeCatchUp.forgetCacheForTest()
        assertTrue(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.CHATS))
    }

    @Test
    fun `what was read past is history, what came after it isn't`() {
        QuantumSafeCatchUp.noteReadTo(addrA, mapOf(addrB to began + 5_000))
        // a run cut short starts over with the cursors already back: the place never goes down
        QuantumSafeCatchUp.noteReadTo(addrA, mapOf(addrB to began + 1_000))
        QuantumSafeCatchUp.forgetCacheForTest()
        assertTrue(QuantumSafeCatchUp.wasReadPast(addrA, addrB, began + 5_000))
        assertFalse(QuantumSafeCatchUp.wasReadPast(addrA, addrB, began + 5_001))
        assertFalse(QuantumSafeCatchUp.wasReadPast(addrA, addrB, began - 1))
        assertFalse(QuantumSafeCatchUp.wasReadPast(addrB, addrA, began + 1))
        assertFalse(QuantumSafeCatchUp.wasGroupReadPast(addrA, began + 1))
        QuantumSafeCatchUp.noteGroupsReadTo(addrA, began + 9_000)
        assertTrue(QuantumSafeCatchUp.wasGroupReadPast(addrA, began + 9_000))
        assertFalse(QuantumSafeCatchUp.wasReadPast(addrA, addrB, began + 9_000))
    }

    @Test
    fun `waiting is kept over a restart, until the chat really went back`() {
        QuantumSafeCatchUp.noteWaiting(addrA, addrB, 500)
        QuantumSafeCatchUp.noteWaiting(addrA, addrB, 300)
        QuantumSafeCatchUp.noteWaiting(addrA, addrB, 400)
        QuantumSafeCatchUp.forgetCacheForTest()
        assertEquals(300L, QuantumSafeCatchUp.waitingSince(addrA, addrB))
        // no key yet: nothing is owed
        assertTrue(QuantumSafeCatchUp.owedRereads(addrA).isEmpty())
        QuantumSafeCatchUp.noteReady(addrA, addrB)
        QuantumSafeCatchUp.forgetCacheForTest()
        assertEquals(setOf(addrB), QuantumSafeCatchUp.owedRereads(addrA))
        // an earlier one noted while the chat went back to 300 keeps waiting
        QuantumSafeCatchUp.noteWaiting(addrA, addrB, 200)
        QuantumSafeCatchUp.clearWaiting(addrA, addrB, since = 300)
        assertEquals(200L, QuantumSafeCatchUp.waitingSince(addrA, addrB))
        QuantumSafeCatchUp.clearWaiting(addrA, addrB, since = 200)
        assertNull(QuantumSafeCatchUp.waitingSince(addrA, addrB))
        assertTrue(QuantumSafeCatchUp.owedRereads(addrA).isEmpty())
        // a key nothing waited for owes nothing
        QuantumSafeCatchUp.noteReady(addrA, addrB)
        assertTrue(QuantumSafeCatchUp.owedRereads(addrA).isEmpty())
    }

    @Test
    fun `a key is told of though its message waited in an earlier run, and a stored setup still gives it`() {
        val recordB = QuantumSafeKeyRecord.make(keysB, 0, began, privB)
        QuantumSafeAccount.setForTest(keysA)
        val offer = QuantumSafeSetupOffer(addrA, addrB, recordB, keysA.selfKey)
        val payload = MessageProtocol.buildCommPayload("abc", MessageProtocol.encryptContextual("first", pubB, privA, offer))
        // the form the indexer serves it in, told apart by its start
        val served = QuantumSafeCipher.hex(String(payload, Charsets.UTF_8).substringAfterLast(':').toByteArray())
        assertTrue(served.startsWith(ChatRepository.SETUP_PAYLOAD_START))
        val sealed = ChatRepository.decodeContextualMessagePayload(served)
        val setup = QuantumSafeCipher.parseSetup(sealed)
        assertNotNull(setup)

        QuantumSafeAccount.setForTest(keysB)
        val told = ArrayList<QuantumSafeChatKeyStore.Learned>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        scope.launch { QuantumSafeChatKeyStore.learned.collect { told += it } }
        // nothing noted waiting in this run
        QuantumSafeReader.open(sealed, QuantumSafeReader.Context(keysB.account, keysB, privB, addrA))
        scope.cancel()
        assertNotNull(QuantumSafeChatKeyStore.key(setup!!.convId))
        assertEquals(listOf(QuantumSafeChatKeyStore.Learned(addrA, addrB)), told)
    }

    @Test
    fun `only a quantum-safe payment record is read again for its memo`() {
        QuantumSafeAccount.setForTest(null)
        assertNull(MessageProtocol.quantumSafePaymentRecord(MessageProtocol.buildPaymentPayload("lunch", 5, pubB, privA)))
        assertNull(MessageProtocol.quantumSafePaymentRecord(ByteArray(0)))
        val record = byteArrayOf(0xFF.toByte(), 0x4B, 0x51, 0x02) + ByteArray(60)
        assertNotNull(MessageProtocol.quantumSafePaymentRecord("kchat:1:pay:".toByteArray() + record))
    }

    @Test
    fun `the rewind is kept across a restart, and the waiting list is capped (iOS audit 2026-12-21 B5, L-QS)`() {
        QuantumSafeCatchUp.noteDone(addrA, QuantumSafeCatchUp.Part.CHATS_REWOUND)
        QuantumSafeCatchUp.forgetCacheForTest()
        assertFalse(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.CHATS_REWOUND))
        assertTrue(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.CHATS))
        // no words here: rewound again once they're back
        QuantumSafeCatchUp.forgetDone(addrA)
        assertTrue(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.CHATS_REWOUND))

        val max = QuantumSafeCatchUp.MAX_WAITING
        for (i in 0 until max) QuantumSafeCatchUp.noteWaiting(addrA, "peer$i", began + 1_000L + i)
        QuantumSafeCatchUp.noteReady(addrA, "peer0")
        QuantumSafeCatchUp.noteWaiting(addrA, "newcomer", began + 999_999L)
        // a full list never refuses a new one: the earliest goes, with its owed re-read
        assertEquals(began + 999_999L, QuantumSafeCatchUp.waitingSince(addrA, "newcomer"))
        assertNull(QuantumSafeCatchUp.waitingSince(addrA, "peer0"))
        assertFalse("peer0" in QuantumSafeCatchUp.owedRereads(addrA))
        assertNotNull(QuantumSafeCatchUp.waitingSince(addrA, "peer1"))
    }
}
