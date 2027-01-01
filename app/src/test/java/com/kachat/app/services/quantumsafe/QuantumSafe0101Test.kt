package com.kachat.app.services.quantumsafe

import com.kachat.app.services.SendAccountChangedException
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.MessageProtocol
import com.kachat.app.util.Schnorr
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** iOS 02665da9 (audit 2027-01-01): a restored phone doesn't write today's way to a chat it hasn't read yet. */
class QuantumSafe0101Test {
    private val privA = ByteArray(32) { 0x11 }
    private val privB = ByteArray(32) { 0x22 }
    private val pubB = Schnorr.publicKeyXOnly(privB)
    private val addrA = KaspaAddress.encode("kaspa", 0, Schnorr.publicKeyXOnly(privA))
    private val addrB = KaspaAddress.encode("kaspa", 0, pubB)
    private val keysA = QuantumSafeKeys(ByteArray(64) { it.toByte() }, addrA)
    private val keysB = QuantumSafeKeys(ByteArray(64) { (255 - it).toByte() }, addrB)
    private val recordB = QuantumSafeKeyRecord.make(keysB, 0, 1_800_000_000_000, privB)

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

    /** What one send waits for, in pauses; throws when it's refused. */
    private fun await(
        needsKeyFor: Int = Int.MAX_VALUE, pinned: Boolean = true, found: QuantumSafeKeyService.Lookup? = null,
        failedAt: MutableMap<String, Long> = HashMap(), carriesSetup: Boolean = false, now: Long = 1_000_000L,
    ): Int = runBlocking {
        var pauses = 0
        awaitQuantumSafeHistory(
            needsKey = { pauses < needsKeyFor }, isPinned = { pinned }, lookup = { found ?: error("not asked") },
            failedAt = failedAt, id = "a|b", carriesSetup = carriesSetup, now = { now }, pause = { pauses++ },
        )
        pauses
    }

    @Test
    fun `a chat already read, or its key held, sends at once`() {
        assertEquals(0, await(needsKeyFor = 0))
    }

    @Test
    fun `someone with no published key is written to as before`() {
        assertEquals(0, await(pinned = false, found = QuantumSafeKeyService.Lookup.None))
    }

    @Test
    fun `a text carries a setup once their key is known, anything else waits for the chat's own`() {
        assertEquals(0, await(carriesSetup = true))
        assertEquals(0, await(pinned = false, found = QuantumSafeKeyService.Lookup.Key(recordB), carriesSetup = true))
        assertEquals(3, await(needsKeyFor = 3))
        assertThrows(StillReadingChatException::class.java) { await() }
    }

    @Test
    fun `a key that couldn't be looked up is never no key, and isn't asked again at once`() {
        val failed = HashMap<String, Long>()
        assertThrows(StillReadingChatException::class.java) {
            await(pinned = false, found = QuantumSafeKeyService.Lookup.Unknown, failedAt = failed, carriesSetup = true)
        }
        assertEquals(1_000_000L, failed["a|b"])
        // not asked (found null would fail otherwise)
        assertThrows(StillReadingChatException::class.java) { await(pinned = false, failedAt = failed, carriesSetup = true, now = 1_029_999L) }
        assertEquals(0, await(pinned = false, found = QuantumSafeKeyService.Lookup.None, failedAt = failed, now = 1_030_000L))
    }

    @Test
    fun `a chat counts as read once both directions were`() {
        assertFalse(QuantumSafeCatchUp.isReadingChats(addrA))
        // before the cursors went back, a read says nothing about the older messages
        QuantumSafeCatchUp.noteChatRead(addrA, addrB, incoming = true)
        QuantumSafeCatchUp.noteDone(addrA, QuantumSafeCatchUp.Part.CHATS_REWOUND)
        assertTrue(QuantumSafeCatchUp.isReadingChats(addrA))
        QuantumSafeCatchUp.noteChatRead(addrA, addrB, incoming = false)
        assertFalse(QuantumSafeCatchUp.hasReadChat(addrA, addrB))
        QuantumSafeCatchUp.noteChatRead(addrA, addrB.uppercase(), incoming = true)
        QuantumSafeCatchUp.forgetCacheForTest()
        assertTrue(QuantumSafeCatchUp.hasReadChat(addrA, addrB))
        assertFalse(QuantumSafeCatchUp.hasReadChat(addrB, addrA))
        // all of them read: every chat is
        QuantumSafeCatchUp.noteDone(addrA, QuantumSafeCatchUp.Part.CHATS)
        assertTrue(QuantumSafeCatchUp.hasReadChat(addrA, "kaspa:anyone"))
        // the keys gone: due again, and only the chats
        QuantumSafeCatchUp.noteDone(addrA, QuantumSafeCatchUp.Part.GROUPS)
        QuantumSafeCatchUp.forgetChats(addrA)
        assertFalse(QuantumSafeCatchUp.hasReadChat(addrA, addrB))
        assertTrue(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.CHATS_REWOUND))
        assertFalse(QuantumSafeCatchUp.isDue(addrA, QuantumSafeCatchUp.Part.GROUPS))
    }

    @Test
    fun `a note to yourself is never a message from somebody else`() {
        val note = QuantumSafeCipher.sealSelf("mine".toByteArray(), keysA.selfKey)
        fun context(peer: String?) = QuantumSafeReader.Context(keysA.account, keysA, privA, peer)
        assertNull(QuantumSafeReader.openSealed(note, privA, context(addrB)))
        assertEquals("mine", QuantumSafeReader.openSealed(note, privA, context(addrA)))
        assertEquals("mine", QuantumSafeReader.openSealed(note, privA, context(null)))
    }

    @Test
    fun `another account signed in meanwhile never seals it`() {
        QuantumSafeAccount.setForTest(keysB)
        assertThrows(SendAccountChangedException::class.java) { MessageProtocol.encryptContextual("hi", pubB, privA, sender = addrA) }
    }

    @Test
    fun `the price counts what sealing adds`() {
        QuantumSafeAccount.setForTest(keysA)
        fun built(text: String, offer: QuantumSafeSetupOffer? = null) =
            MessageProtocol.buildCommPayload("525418dc013e", MessageProtocol.encryptContextual(text, pubB, privA, offer))
        val offer = QuantumSafeSetupOffer(addrA, addrB, recordB, keysA.selfKey)
        val setup = built("first", offer)
        assertEquals(setup.size, MessageProtocol.estimatedCommPayloadSize(5, QuantumSafeCipher.SETUP_OVERHEAD))
        QuantumSafeChatKeyStore.add(offer.chatKey(setup)!!)
        assertEquals(built("second").size, MessageProtocol.estimatedCommPayloadSize(6, QuantumSafeCipher.MESSAGE_OVERHEAD))
        assertEquals(QuantumSafeCipher.sealSelf(ByteArray(7), keysA.selfKey).size, 7 + QuantumSafeCipher.SELF_SEALED_OVERHEAD)
    }
}
