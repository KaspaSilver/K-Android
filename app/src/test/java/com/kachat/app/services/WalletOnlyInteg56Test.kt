package com.kachat.app.services

import com.kachat.app.R
import com.kachat.app.viewmodels.generateRecyclePick
import com.kachat.app.viewmodels.receiveRecyclePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 5.6 integration: wallet-only gates, the words a wallet-only account reads, and Address #1 hidden until it holds. */
class WalletOnlyInteg56Test {
    private fun entry(index: Int, kas: Long = 0L, hidden: Boolean = true, isCurrent: Boolean = false) =
        WalletService.SpendingAddressEntry(
            index = index, address = "kaspa:a$index", balanceSompi = kas, everUsed = kas > 0,
            isCurrent = isCurrent, hidden = hidden, liveChecked = true,
        )

    @Test
    fun `a wallet-only account's Main Address rings by the spending switch`() {
        // social: the Chatting Address rings whatever the spending switch says
        assertTrue(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = true, isChatting = true, spendingOn = false, walletOnly = false))
        // wallet only: "When one of your addresses receives Kaspa" covers the Main Address (audit 2026-12-17-2)
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = true, isChatting = true, spendingOn = false, walletOnly = true))
        assertTrue(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = true, isChatting = true, spendingOn = true, walletOnly = true))
        assertFalse(AddressActivityNotifier.ringsOnReceive(featureOn = true, addressSwitchOn = false, isChatting = true, spendingOn = true, walletOnly = true))
    }

    @Test
    fun `the wallet-only words cover vaults, inheritance and Receive`() {
        assertEquals(R.string.wo56_need_around_n_main, WalletOnly.walletOnlyWord(R.string.inh56_you_need_around))
        assertEquals(R.string.wo56_need_around_15_main, WalletOnly.walletOnlyWord(R.string.vault56_need_fifteen))
        assertEquals(R.string.wo56_need_around_1_main, WalletOnly.walletOnlyWord(R.string.vault56_need_one))
        assertEquals(R.string.wo56_receive_new_each_time, WalletOnly.walletOnlyWord(R.string.w56_receive_kaspa_sub))
        // one with nothing to swap stays itself
        assertEquals(R.string.addresses, WalletOnly.walletOnlyWord(R.string.addresses))
    }

    @Test
    fun `Address #1 is never recycled, unless nobody has seen it`() {
        val entries = listOf(entry(0), entry(3))
        // an older or imported account's first slot may have been shared (iOS audit 2026-12-17 T-C, M9)
        assertEquals(3, receiveRecyclePick(entries, taken = emptySet()))
        assertEquals(3, generateRecyclePick(entries, quantum = false, primaryIndex = null, inFlight = emptySet(), taken = emptySet())?.index)
        // made here, hidden by K: the first one given out
        assertEquals(0, receiveRecyclePick(entries, taken = emptySet(), unseenFirst = true))
        assertEquals(0, generateRecyclePick(entries, quantum = false, primaryIndex = 0, inFlight = emptySet(), taken = emptySet(), unseenFirst = true)?.index)
    }

    @Test
    fun `before kUSDT is known only the unseen Address #1 is recycled`() {
        val entries = listOf(entry(0), entry(3))
        assertNull(receiveRecyclePick(entries, taken = emptySet(), mayRecycle = false))
        assertEquals(0, receiveRecyclePick(entries, taken = emptySet(), unseenFirst = true, mayRecycle = false))
        assertNull(generateRecyclePick(listOf(entry(3)), quantum = false, primaryIndex = null, inFlight = emptySet(), taken = emptySet(), mayRecycle = false))
        assertEquals(0, generateRecyclePick(entries, quantum = false, primaryIndex = null, inFlight = emptySet(), taken = emptySet(), unseenFirst = true, mayRecycle = false)?.index)
        // paid meanwhile: never
        assertNull(receiveRecyclePick(listOf(entry(0, kas = 5L)), taken = emptySet(), unseenFirst = true, mayRecycle = false))
    }
}
