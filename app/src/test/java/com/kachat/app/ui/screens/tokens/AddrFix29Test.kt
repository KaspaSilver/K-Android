package com.kachat.app.ui.screens.tokens

import com.kachat.app.services.SwapService
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.tokens.TrestlyTarget
import com.kachat.app.services.tokens.trestlyTargetMatchesAccount
import com.kachat.app.viewmodels.generateRecyclePick
import com.kachat.app.viewmodels.manageAddressesCommitsLive
import com.kachat.app.viewmodels.receiveRecyclePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Release audit 2026-11-29: N1 (Buy kUSDT's first default pick), N2 (no carried-over pick),
 *  M1 (a waiting receive address is never handed out again), S1 (only this account's rows). */
class AddrFix29Test {
    private val q = WalletManager.QUANTUM_INDEX_BASE

    private fun entry(
        index: Int,
        kas: Long = 0L,
        hidden: Boolean = true,
        everUsed: Boolean = kas > 0,
        liveChecked: Boolean = true,
        isCurrent: Boolean = false,
    ) = WalletService.SpendingAddressEntry(
        index = index, address = "kaspa:a$index", balanceSompi = kas, everUsed = everUsed,
        isCurrent = isCurrent, hidden = hidden, liveChecked = liveChecked,
    )

    // N1

    @Test
    fun `Buy kUSDT's default picked before the list loads is replaced once a funded address arrives`() {
        val chatting = TrestlyTarget("Chatting Address", "kaspa:chat", null)
        // before the list: only the Chatting Address
        val before = sellFromChoices(false, "kaspa:chat", "Chatting Address", 0L, emptyList(), emptyList(), emptySet())
        val first = sellFromDefaultPick(false, before, chatting, pickedByPerson = false)
        assertEquals("kaspa:chat", first?.address)
        // the live list brings Address #2 with 5 KAS: the automatic pick isn't the person's
        val live = listOf(entry(2, kas = 500_000_000L, hidden = false))
        val after = sellFromChoices(false, "kaspa:chat", "Chatting Address", 0L, live, emptyList(), emptySet())
        val second = sellFromDefaultPick(false, after, first, pickedByPerson = false)
        assertEquals("kaspa:a2", second?.address)
    }

    @Test
    fun `a tapped Chatting Address stays picked on Buy kUSDT`() {
        val live = listOf(entry(2, kas = 500_000_000L, hidden = false))
        val choices = sellFromChoices(false, "kaspa:chat", "Chatting Address", 0L, live, emptyList(), emptySet())
        assertNull(sellFromDefaultPick(false, choices, TrestlyTarget("Chatting Address", "kaspa:chat", null), pickedByPerson = true))
    }

    @Test
    fun `Buy kUSDT's default is the Chatting Address only when nothing else can pay`() {
        val live = listOf(entry(2, kas = SwapService.kasKeptForBuy, hidden = false))
        val choices = sellFromChoices(false, "kaspa:chat", "Chatting Address", 500_000_000L, live, emptyList(), emptySet())
        assertEquals("kaspa:chat", sellFromDefaultPick(false, choices, null, pickedByPerson = false)?.address)
    }

    // N2

    @Test
    fun `Both Swaps start with no pick, the form opened for a card buy keeps its own`() {
        // iOS 5d9bb760: Swap > kUSDT and Swap > Other Cryptos replaced Sell and Buy kUSDT
        assertTrue(swapStartResetsPick(SwapStart.SWAP_KUSDT))
        assertTrue(swapStartResetsPick(SwapStart.SWAP_OTHER))
        // a new Buy too (iOS e0ecf6ec)
        assertTrue(swapStartResetsPick(SwapStart.BUY))
        assertFalse(swapStartResetsPick(SwapStart.FORM))
        assertFalse(swapStartResetsPick(SwapStart.HISTORY))
    }

    // M1

    @Test
    fun `Generate skips a receive address waiting for its first payment`() {
        val entries = listOf(entry(0, kas = 100L, hidden = false, isCurrent = true), entry(5), entry(6))
        assertEquals(5, generateRecyclePick(entries, quantum = false, primaryIndex = 0, inFlight = emptySet(), taken = emptySet())?.index)
        assertEquals(6, generateRecyclePick(entries, quantum = false, primaryIndex = 0, inFlight = emptySet(), taken = setOf(5))?.index)
        assertNull(generateRecyclePick(entries, quantum = false, primaryIndex = 0, inFlight = emptySet(), taken = setOf(5, 6)))
    }

    @Test
    fun `Generate's quantum recycle skips waiting and in-flight slots too`() {
        val entries = listOf(entry(q), entry(q + 1), entry(q + 2))
        assertEquals(q + 2, generateRecyclePick(entries, quantum = true, primaryIndex = null, inFlight = setOf(q), taken = setOf(q + 1))?.index)
    }

    @Test
    fun `Receive's Rule 2 skips a waiting address, never a used, funded or unchecked one`() {
        val entries = listOf(
            entry(1, everUsed = true),
            entry(2, kas = 10L),
            entry(3, liveChecked = false),
            entry(4),
            entry(5),
            entry(q + 1),
        )
        assertEquals(4, receiveRecyclePick(entries, taken = emptySet()))
        assertEquals(5, receiveRecyclePick(entries, taken = setOf(4)))
        assertNull(receiveRecyclePick(entries, taken = setOf(4, 5)))
    }

    // S1

    @Test
    fun `a card buy or sale pick must be this account's address`() {
        val chattingB = "kaspa:chatb"
        // the Chatting Address: only the signed-in account's
        assertTrue(trestlyTargetMatchesAccount(TrestlyTarget("Chatting Address", "kaspa:ChatB", null), chattingB, null))
        assertFalse(trestlyTargetMatchesAccount(TrestlyTarget("Chatting Address", "kaspa:chata", null), chattingB, null))
        assertFalse(trestlyTargetMatchesAccount(TrestlyTarget("Chatting Address", "kaspa:chata", null), null, null))
        // a spending slot: its index must derive to its address on this account
        assertTrue(trestlyTargetMatchesAccount(TrestlyTarget("Address #3", "kaspa:b3", 3), chattingB, "kaspa:b3"))
        assertFalse(trestlyTargetMatchesAccount(TrestlyTarget("Address #3", "kaspa:a3", 3), chattingB, "kaspa:b3"))
        assertFalse(trestlyTargetMatchesAccount(TrestlyTarget("Address #3", "kaspa:a3", 3), chattingB, null))
    }

    @Test
    fun `a failed live load never keeps another account's rows`() {
        // loaded: always replaces
        assertTrue(manageAddressesCommitsLive(liveLoaded = true, listEmpty = false, listOwner = "kaspa:a", loadOwner = "kaspa:b"))
        // failed, the same account's rows: kept
        assertFalse(manageAddressesCommitsLive(liveLoaded = false, listEmpty = false, listOwner = "kaspa:b", loadOwner = "kaspa:b"))
        assertFalse(manageAddressesCommitsLive(liveLoaded = false, listEmpty = false, listOwner = "kaspa:B", loadOwner = "kaspa:b"))
        // failed, another account's rows (or rows of nobody's): emptied
        assertTrue(manageAddressesCommitsLive(liveLoaded = false, listEmpty = false, listOwner = "kaspa:a", loadOwner = "kaspa:b"))
        assertTrue(manageAddressesCommitsLive(liveLoaded = false, listEmpty = false, listOwner = null, loadOwner = "kaspa:b"))
        // nothing listed: the (empty) answer goes in
        assertTrue(manageAddressesCommitsLive(liveLoaded = false, listEmpty = true, listOwner = null, loadOwner = "kaspa:b"))
    }
}
