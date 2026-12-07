package com.kachat.app.services

import com.kachat.app.services.covenants.GiftLinkWatchRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS cf8b57dd: Receive hands out quantum-protected addresses, never one twice; a cancelled invite never rings "opened". */
class ReceiveQuantumCf8bTest {
    private val q = WalletManager.QUANTUM_INDEX_BASE

    // Receive's Rule 1: last time's pointer

    @Test
    fun `the Receive pointer is kept only while it is an untouched quantum slot`() {
        assertTrue(WalletManager.keepsReceivePointer(q + 3, changeInFlight = false, spentLocally = false, knownUsed = false))
        // an older build's regular pointer is never handed out again
        assertFalse(WalletManager.keepsReceivePointer(3, changeInFlight = false, spentLocally = false, knownUsed = false))
        assertFalse(WalletManager.keepsReceivePointer(null, changeInFlight = false, spentLocally = false, knownUsed = false))
        // a send's change in flight, a key revealed by a spend, or known used: a new slot
        assertFalse(WalletManager.keepsReceivePointer(q + 3, changeInFlight = true, spentLocally = false, knownUsed = false))
        assertFalse(WalletManager.keepsReceivePointer(q + 3, changeInFlight = false, spentLocally = true, knownUsed = false))
        assertFalse(WalletManager.keepsReceivePointer(q + 3, changeInFlight = false, spentLocally = false, knownUsed = true))
    }

    // Receive's Rule 2: a fresh quantum slot, re-checked after the probe

    @Test
    fun `a probed slot is taken when the fresh end passed it, a send holds it or it was handed out this run`() {
        assertFalse(WalletManager.receiveQuantumSlotTaken(q + 5, nextFresh = q + 5, inFlightChange = emptySet(), handedOutThisRun = false))
        assertTrue(WalletManager.receiveQuantumSlotTaken(q + 5, nextFresh = q + 6, inFlightChange = emptySet(), handedOutThisRun = false))
        assertTrue(WalletManager.receiveQuantumSlotTaken(q + 5, nextFresh = q + 5, inFlightChange = setOf(q + 5), handedOutThisRun = false))
        assertTrue(WalletManager.receiveQuantumSlotTaken(q + 5, nextFresh = q + 5, inFlightChange = emptySet(), handedOutThisRun = true))
    }

    @Test
    fun `change and requests go past a Receive pointer the chain end doesn't cover yet`() {
        // chain end at quantum #4, the QR warmed #7: the next change or request is #8
        assertEquals(q + 8, WalletManager.nextFreshQuantumIndex(4, emptySet(), q + 7))
        // a pointer already behind the chain's end changes nothing
        assertEquals(q + 5, WalletManager.nextFreshQuantumIndex(4, emptySet(), q + 2))
        // an older build's regular pointer never moves the quantum chain
        assertEquals(q + 5, WalletManager.nextFreshQuantumIndex(4, emptySet(), 9))
    }

    // Hand-out records, both chains

    @Test
    fun `a quantum slot handed out is taken like a regular one`() {
        fun taken(index: Int, waiting: Set<Int> = emptySet(), handedOut: Set<Int> = emptySet(), pointer: Int? = null) =
            WalletManager.freshIndexTaken(index, waiting, handedOut, pointer, emptyList())
        assertTrue(taken(q + 2, waiting = setOf(q + 2)))
        assertTrue(taken(q + 2, handedOut = setOf(q + 2)))
        assertTrue(taken(q + 2, pointer = q + 2))
        assertFalse(taken(q + 3, waiting = setOf(q + 2), handedOut = setOf(q + 2), pointer = q + 2))
    }

    @Test
    fun `an older build's regular Receive pointer is retired into the handed-out set once`() {
        assertEquals(setOf(1, 4), WalletManager.retiredRegularPointer(setOf(1), 4))
        assertNull(WalletManager.retiredRegularPointer(setOf(1, 4), 4))
        assertNull(WalletManager.retiredRegularPointer(setOf(1), q + 4))
        assertNull(WalletManager.retiredRegularPointer(setOf(1), null))
    }

    // A cancelled invite never rings "opened"

    @Test
    fun `a spend this phone sent back is no news, whatever its outputs`() {
        val ledger = GiftLinkWatchRules.takenBackAdding(emptyList(), "ABCDEF")
        val toSomeone = listOf("kaspa:someone" to 20_000_000L)
        assertTrue(GiftLinkWatchRules.sentBackOrToPot(ledger, "abcdef", toSomeone, pot = null))
        assertTrue(GiftLinkWatchRules.sentBackOrToPot(ledger, " ABCDEF ", toSomeone, pot = "kaspa:pot"))
        assertFalse(GiftLinkWatchRules.sentBackOrToPot(ledger, "other", toSomeone, pot = "kaspa:pot"))
        assertFalse(GiftLinkWatchRules.sentBackOrToPot(ledger, null, toSomeone, pot = null))
    }

    @Test
    fun `a spend paying the shared invite pot is no news, even unrecorded`() {
        val paid = listOf("kaspa:pot" to 20_000_000L, "kaspa:fee" to 1_000L)
        assertTrue(GiftLinkWatchRules.sentBackOrToPot(emptyList(), "tx", paid, pot = "kaspa:POT"))
        assertFalse(GiftLinkWatchRules.sentBackOrToPot(emptyList(), "tx", paid, pot = "kaspa:otherpot"))
        assertFalse(GiftLinkWatchRules.sentBackOrToPot(emptyList(), "tx", paid, pot = null))
    }
}
