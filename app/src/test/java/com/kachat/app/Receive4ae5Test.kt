package com.kachat.app

import com.kachat.app.services.QuantumHandOut
import com.kachat.app.services.QuantumReceive
import com.kachat.app.services.QuantumReceiveSlot
import com.kachat.app.services.WalletManager
import com.kachat.app.ui.DockCopyProfileHold
import com.kachat.app.ui.screens.AccountNameSave
import com.kachat.app.viewmodels.KasPriceRefresh
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 4ae506da: Receive asks first (Kaspa on a fresh quantum-resistant address), Account Name saves only to its own
 *  account, amount keypads fetch a fresh price, Profile held on the dock's copy. */
class Receive4ae5Test {
    private val q = WalletManager.QUANTUM_INDEX_BASE
    private fun addr(index: Int) = "kaspa:q$index"
    private val freshSlot = QuantumReceiveSlot(q + 9, addr(q + 9))

    private fun pick(
        pointer: Int?,
        cached: Boolean? = null,
        inFlight: Boolean = false,
        sameOwner: Boolean = true,
        warm: QuantumReceiveSlot? = null,
        fresh: QuantumReceiveSlot? = freshSlot,
        kept: MutableList<QuantumReceiveSlot> = mutableListOf(),
    ): QuantumReceiveSlot? = runBlocking {
        QuantumReceive.pick(
            pointer = pointer,
            address = { addr(it) },
            changeInFlight = { inFlight },
            cachedUsed = { cached },
            warm = { warm },
            sameOwner = { sameOwner },
            fresh = { fresh },
            keepWarm = { kept += it },
        )
    }

    @Test
    fun `the Kaspa page reuses last time's address at once, with nothing asked of the network`() {
        // iOS 95e4fc40: only a use this phone already knows of moves it on
        assertEquals(QuantumReceiveSlot(q + 3, addr(q + 3)), pick(q + 3))
        assertEquals(QuantumReceiveSlot(q + 3, addr(q + 3)), pick(q + 3, sameOwner = false))
    }

    @Test
    fun `the slot worked out ahead comes next, and a fresh one is kept warm`() {
        val warm = QuantumReceiveSlot(q + 7, addr(q + 7))
        assertEquals(warm, pick(null, warm = warm))
        val kept = mutableListOf<QuantumReceiveSlot>()
        assertEquals(freshSlot, pick(null, kept = kept))
        assertEquals(listOf(freshSlot), kept)
        assertTrue(QuantumReceive.warmStillFree(warm, nextFresh = q + 5, handedOut = emptySet(), changeInFlight = false))
        assertFalse(QuantumReceive.warmStillFree(warm, nextFresh = q + 8, handedOut = emptySet(), changeInFlight = false))
        assertFalse(QuantumReceive.warmStillFree(warm, nextFresh = q + 5, handedOut = setOf(q + 7), changeInFlight = false))
        assertFalse(QuantumReceive.warmStillFree(warm, nextFresh = q + 5, handedOut = emptySet(), changeInFlight = true))
    }

    @Test
    fun `a used pointer, a send's change or a regular pointer goes to a fresh slot`() {
        assertEquals(freshSlot, pick(q + 3, cached = true))
        assertEquals(freshSlot, pick(q + 3, inFlight = true))
        assertEquals(freshSlot, pick(7))
        assertEquals(freshSlot, pick(null))
    }

    @Test
    fun `nothing is shown when no fresh slot could be checked or the account changed`() {
        assertNull(pick(null, fresh = null))
        assertNull(pick(null, sameOwner = false))
    }

    @Test
    fun `a slot is still ours as the pointer, or past the chain's end and never handed out`() {
        assertTrue(QuantumReceive.stillOurs(q + 3, pointer = q + 3, nextFresh = q + 5, handedOut = setOf(q + 3), changeInFlight = false))
        assertTrue(QuantumReceive.stillOurs(q + 6, pointer = q + 3, nextFresh = q + 5, handedOut = emptySet(), changeInFlight = false))
        // a request took it meanwhile: the chain's end passed it
        assertFalse(QuantumReceive.stillOurs(q + 4, pointer = q + 3, nextFresh = q + 5, handedOut = emptySet(), changeInFlight = false))
        assertFalse(QuantumReceive.stillOurs(q + 6, pointer = null, nextFresh = q + 5, handedOut = setOf(q + 6), changeInFlight = false))
        // a send's change, even the pointer
        assertFalse(QuantumReceive.stillOurs(q + 3, pointer = q + 3, nextFresh = q + 5, handedOut = emptySet(), changeInFlight = true))
    }

    private fun handOut(
        ours: Boolean = true,
        cached: Boolean? = null,
        used: Boolean? = false,
        sameOwner: Boolean = true,
        fresh: QuantumReceiveSlot? = freshSlot,
        committed: MutableList<QuantumReceiveSlot> = mutableListOf(),
    ): QuantumHandOut = runBlocking {
        QuantumReceive.handOut(
            slot = QuantumReceiveSlot(q + 3, addr(q + 3)),
            stillOurs = { ours },
            cachedUsed = { cached },
            isUsedFresh = { used },
            sameOwner = { sameOwner },
            fresh = { fresh },
            commit = { committed += it },
        )
    }

    @Test
    fun `the address shown is exactly the one handed out and remembered`() {
        val committed = mutableListOf<QuantumReceiveSlot>()
        assertEquals(QuantumHandOut.HandedOut(addr(q + 3)), handOut(committed = committed))
        assertEquals(listOf(QuantumReceiveSlot(q + 3, addr(q + 3))), committed)
        // an unanswered check keeps the one shown
        assertEquals(QuantumHandOut.HandedOut(addr(q + 3)), handOut(used = null))
    }

    @Test
    fun `one taken or used meanwhile is replaced, or leaves the screen`() {
        val committed = mutableListOf<QuantumReceiveSlot>()
        assertEquals(QuantumHandOut.HandedOut(freshSlot.address), handOut(ours = false, committed = committed))
        assertEquals(listOf(freshSlot), committed)
        assertEquals(QuantumHandOut.HandedOut(freshSlot.address), handOut(used = true))
        assertEquals(QuantumHandOut.HandedOut(freshSlot.address), handOut(cached = true))
        assertEquals(QuantumHandOut.ShownLost, handOut(used = true, fresh = null))
    }

    @Test
    fun `nothing is handed out after an account switch`() {
        val committed = mutableListOf<QuantumReceiveSlot>()
        assertEquals(QuantumHandOut.NotNow, handOut(sameOwner = false, committed = committed))
        assertEquals(QuantumHandOut.NotNow, handOut(ours = false, sameOwner = false, fresh = null, committed = committed))
        assertTrue(committed.isEmpty())
    }

    @Test
    fun `a fresh slot taken while it was checked sends the probe on past it`() = runBlocking {
        var next = q + 5
        val asked = mutableListOf<Int>()
        val marked = mutableListOf<Int>()
        val slot = QuantumReceive.verifiedFreshSlot(
            nextFresh = { next },
            probe = { atLeast -> asked += atLeast; maxOf(next, atLeast) },
            address = { addr(it) },
            // q+5 was a send's change meanwhile
            taken = { index, _ -> index == q + 5 },
            mark = { marked += it },
        )
        assertEquals(QuantumReceiveSlot(q + 6, addr(q + 6)), slot)
        assertEquals(listOf(0, q + 6), asked)
        assertEquals(listOf(q + 6), marked)
        // a request reserved past it meanwhile: the chain's end moved
        next = q + 5
        var first = true
        val moved = QuantumReceive.verifiedFreshSlot(
            nextFresh = { next },
            probe = { atLeast -> val i = maxOf(next, atLeast); if (first) { first = false; next = q + 8 }; i },
            address = { addr(it) },
            taken = { _, _ -> false },
        )
        assertEquals(QuantumReceiveSlot(q + 8, addr(q + 8)), moved)
    }

    @Test
    fun `a slot that couldn't be checked is never handed out`() = runBlocking {
        assertNull(QuantumReceive.verifiedFreshSlot(nextFresh = { q }, probe = { null }, address = { addr(it) }, taken = { _, _ -> false }))
        assertNull(QuantumReceive.verifiedFreshSlot(nextFresh = { q }, probe = { q }, address = { null }, taken = { _, _ -> false }))
        // always taken: gives up after the limit
        assertNull(QuantumReceive.verifiedFreshSlot(nextFresh = { q }, probe = { it.coerceAtLeast(q) }, address = { addr(it) }, taken = { _, _ -> true }))
    }

    @Test
    fun `the Account Name saves only to the account the page opened for`() {
        val saved = listOf("kaspa:alice", "kaspa:bob")
        assertEquals("kaspa:alice" to "Savings", AccountNameSave.target("kaspa:alice", "Main", " Savings ", saved))
        // unchanged here: nothing written, even after a switch to another account
        assertNull(AccountNameSave.target("kaspa:alice", "Main", "Main ", saved))
        assertNull(AccountNameSave.target("kaspa:alice", "Main", "   ", saved))
        // the account was removed
        assertNull(AccountNameSave.target("kaspa:carol", "Main", "Savings", saved))
        assertNull(AccountNameSave.target(null, "", "Savings", saved))
    }

    @Test
    fun `one price fetch at a time, none beside a waiting retry`() {
        assertTrue(KasPriceRefresh.mayStart(fetching = false, retryPending = false))
        assertFalse(KasPriceRefresh.mayStart(fetching = true, retryPending = false))
        // a retry asleep no longer holds a fetch up (iOS 47463893, audit 2026-12-16 N9)
        assertTrue(KasPriceRefresh.mayStart(fetching = false, retryPending = true))
        assertTrue(KasPriceRefresh.isNewer(2_000L, 1_000L))
        assertFalse(KasPriceRefresh.isNewer(1_000L, 1_000L))
    }

    @Test
    fun `Profile held on the dock copy skips its release's tap for a moment`() {
        var now = 10_000L
        val hold = DockCopyProfileHold { now }
        assertFalse(hold.takeHeld())
        hold.hold()
        now += 400L
        assertTrue(hold.takeHeld())
        // used up
        assertFalse(hold.takeHeld())
        hold.hold()
        now += 1_600L
        assertFalse(hold.takeHeld())
        assertTrue(DockCopyProfileHold.mayOpen(switching = false, canClose = true))
        assertFalse(DockCopyProfileHold.mayOpen(switching = true, canClose = true))
        assertFalse(DockCopyProfileHold.mayOpen(switching = false, canClose = false))
    }

    @Test
    fun `a send's change and a request skip the Kaspa QR's shown slot`() {
        val owner = "kaspa:qqowner"
        val base = WalletManager.QUANTUM_INDEX_BASE
        val handedOut = listOf("$owner:${base + 5}", "kaspa:qqother:${base + 9}", "$owner:${base + 6}")
        val mine = WalletManager.indicesHandedOut(handedOut, owner)
        assertEquals(listOf(base + 5, base + 6), mine)
        // chain revealed to base+4: the shown slot base+5 and base+6 are skipped, the next is base+7
        assertEquals(listOf(base + 7), WalletManager.freshQuantumAllocation(4, mine, 1))
        // nothing handed out: the next past the chain's end
        assertEquals(listOf(base + 5), WalletManager.freshQuantumAllocation(4, emptyList(), 1))
    }
}
