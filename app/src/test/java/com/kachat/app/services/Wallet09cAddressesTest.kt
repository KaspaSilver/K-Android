package com.kachat.app.services

import com.kachat.app.ui.screens.showsFundButton
import com.kachat.app.ui.screens.walletKaspaTotal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 09c9e601: fresh receive addresses hidden until paid, reveals that hide only new slots
 *  (audit 2026-11-28 M4, L1), the used-address writes (M11), and the fund button (H1). */
class Wallet09cAddressesTest {

    private val account = WalletManager.Account(name = "A", address = "kaspa:a", mnemonic = "", maxSpendingAddressIndex = 3)

    @Test
    fun newlyRevealedIsPastEachChainsBound() {
        assertFalse(WalletManager.isNewlyRevealed(account, 3))
        assertTrue(WalletManager.isNewlyRevealed(account, 4))
        // no quantum slot revealed yet: quantum #0 is new
        assertTrue(WalletManager.isNewlyRevealed(account, WalletManager.QUANTUM_INDEX_BASE))
        val withQuantum = account.copy(maxQuantumAddressIndex = 2)
        assertFalse(WalletManager.isNewlyRevealed(withQuantum, WalletManager.QUANTUM_INDEX_BASE + 2))
        assertTrue(WalletManager.isNewlyRevealed(withQuantum, WalletManager.QUANTUM_INDEX_BASE + 3))
    }

    @Test
    fun shownRevealListsTheAddress() {
        val (hidden, waits) = WalletManager.revealHidden(setOf(1), 5, shown = true, newlyRevealed = true, wasHidden = false)
        assertEquals(setOf(1), hidden)
        assertFalse(waits)
    }

    @Test
    fun receiveRevealHidesASlotHandedOutNow() {
        val (hidden, waits) = WalletManager.revealHidden(setOf(4), 5, shown = false, newlyRevealed = true, wasHidden = false)
        assertEquals(setOf(4, 5), hidden)
        assertTrue(waits)
    }

    @Test
    fun receiveRevealNeverHidesAnAddressYouCanSee() {
        // picked from the list (a card buy's Choose an Address) or shown again by hand (L1, M4)
        val (hidden, waits) = WalletManager.revealHidden(emptySet(), 2, shown = false, newlyRevealed = false, wasHidden = false)
        assertEquals(emptySet<Int>(), hidden)
        assertFalse(waits)
    }

    @Test
    fun receiveRevealKeepsAHiddenSlotHidden() {
        val (hidden, waits) = WalletManager.revealHidden(emptySet(), 2, shown = false, newlyRevealed = false, wasHidden = true)
        assertEquals(setOf(2), hidden)
        assertTrue(waits)
    }

    @Test
    fun spendingRevealThenReceiveHidesTheCoveredAndTheSlot() {
        val (record, revealed) = WalletManager.spendingReveal(account, emptySet(), 6)!!
        assertEquals(6, record.maxSpendingAddressIndex)
        // 4 and 5 covered, kept hidden; 6 listed by spendingReveal
        assertEquals(setOf(4, 5), revealed)
        val (hidden, _) = WalletManager.revealHidden(revealed, 6, shown = false, newlyRevealed = WalletManager.isNewlyRevealed(account, 6), wasHidden = false)
        assertEquals(setOf(4, 5, 6), hidden)
    }

    @Test
    fun waitingAddressComesBackOnceItHoldsKaspa() {
        val byIndex = mapOf(4 to "kaspa:four", 5 to "kaspa:five", 6 to "kaspa:six")
        val balances = mapOf("kaspa:four" to 0L, "kaspa:five" to 100L)
        assertEquals(setOf(5), WalletManager.fundedWaitingIndices(setOf(4, 5, 6, 9), byIndex, balances))
        assertEquals(emptySet<Int>(), WalletManager.fundedWaitingIndices(emptySet(), byIndex, balances))
    }

    @Test
    fun fundButtonAtExactlyZeroAndWhileItsBuyFlowIsOpen() {
        assertTrue(showsFundButton(0L, buyFlowOpen = false))
        // never while the balance is still loading
        assertFalse(showsFundButton(null, buyFlowOpen = false))
        assertFalse(showsFundButton(1L, buyFlowOpen = false))
        // H1: the bought Kaspa arriving keeps the button, and the screens it opened
        assertTrue(showsFundButton(5_000_000_000L, buyFlowOpen = true))
        assertTrue(showsFundButton(null, buyFlowOpen = true))
    }

    @Test
    fun walletKaspaRowTotalsBothPartsOrShowsADash() {
        assertEquals(150L, walletKaspaTotal(100L, 50L))
        assertNull(walletKaspaTotal(100L, null))
        assertNull(walletKaspaTotal(null, 50L))
    }

    @Test
    fun usedAddressWritesAreCoalescedOverOneSecond() {
        assertEquals(1_000L, WalletManager.USED_WRITE_DELAY_MS)
    }
}
