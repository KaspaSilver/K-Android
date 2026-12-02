package com.kachat.app.ui.screens.tokens

import com.kachat.app.services.SwapService
import com.kachat.app.services.tokens.TokenHolding
import com.kachat.app.services.tokens.TokenWallet
import com.kachat.app.services.tokens.TrestlyTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 4ada9c85: Buy Kaspa with kUSDT when the picked address holds none, and "Where should your
 *  Kaspa land?" picking the address holding the most kUSDT. */
class SwapNoKusdtTest {

    @Test
    fun holdingsKnownNeedsALookupForTheSignedInAccount() {
        assertTrue(TokenWallet.holdingsKnown(lastRefreshed = 1L, loadedAccount = "kaspa:me", currentAccount = "kaspa:me"))
        // never looked up yet
        assertFalse(TokenWallet.holdingsKnown(lastRefreshed = null, loadedAccount = "kaspa:me", currentAccount = "kaspa:me"))
        // another account's balances
        assertFalse(TokenWallet.holdingsKnown(lastRefreshed = 1L, loadedAccount = "kaspa:other", currentAccount = "kaspa:me"))
        assertFalse(TokenWallet.holdingsKnown(lastRefreshed = 1L, loadedAccount = null, currentAccount = "kaspa:me"))
    }

    @Test
    fun lacksKusdtOnlyWhenBuyingKaspaWithKusdtAndNoneIsKnownHeld() {
        assertTrue(lacksKusdtToPay(isKusdt = true, kasIsSendSide = false, holdingsKnown = true, fromUnits = 0L))
        // some held
        assertFalse(lacksKusdtToPay(isKusdt = true, kasIsSendSide = false, holdingsKnown = true, fromUnits = 1L))
        // not known yet: never "none"
        assertFalse(lacksKusdtToPay(isKusdt = true, kasIsSendSide = false, holdingsKnown = false, fromUnits = 0L))
        // Buy kUSDT (Kaspa sent) and ChangeNOW coins never
        assertFalse(lacksKusdtToPay(isKusdt = true, kasIsSendSide = true, holdingsKnown = true, fromUnits = 0L))
        assertFalse(lacksKusdtToPay(isKusdt = false, kasIsSendSide = false, holdingsKnown = true, fromUnits = 0L))
    }

    @Test
    fun noKusdtNoteSitsInTheChainWhereIosHasIt() {
        assertEquals(SwapFormKasNote.NO_KUSDT, swapFormKasNote(true, false, null, null, lacksKusdt = true))
        assertEquals(SwapFormKasNote.NONE, swapFormKasNote(true, false, null, null, lacksKusdt = false))
        // the red notes before it still win
        val kept = SwapService.kasKeptForBuy
        assertEquals(SwapFormKasNote.CANT_BUY, swapFormKasNote(true, true, kept, null, lacksKusdt = true))
        // (a sale too big for its address is said on the address step now: iOS 46bde0ad L6)
        assertEquals(SwapFormKasNote.NO_KUSDT, swapFormKasNote(false, true, 100L, 101L, lacksKusdt = true))
        // and it takes Max keeps…'s place
        assertEquals(SwapFormKasNote.NO_KUSDT, swapFormKasNote(true, true, kept + 1, null, lacksKusdt = true))
        assertEquals(SwapFormKasNote.MAX_KEEPS_BACK, swapFormKasNote(true, true, kept + 1, null, lacksKusdt = false))
    }

    private val choices = kusdtDestinationChoices(
        chatting = "kaspa:chat",
        chattingLabel = "Chatting Address",
        held = listOf(
            TokenHolding(spendingIndex = 1, address = "kaspa:a1", units = 50L, coins = 1),
            TokenHolding(spendingIndex = 2, address = "kaspa:a2", units = 300L, coins = 2),
            TokenHolding(spendingIndex = 3, address = "kaspa:a3", units = 300L, coins = 1),
        ),
    ) { it.address }

    @Test
    fun pickedAddressWithoutKusdtMovesToTheOneHoldingMost() {
        // the Chatting Address (default) holds none: the first holding most
        assertEquals("kaspa:a2", mostKusdtPick(choices, "kaspa:chat")?.address)
        // nothing picked yet
        assertEquals("kaspa:a2", mostKusdtPick(choices, null)?.address)
        // an address not in the list counts as holding none
        assertEquals("kaspa:a2", mostKusdtPick(choices, "kaspa:elsewhere")?.address)
    }

    @Test
    fun pickedAddressHoldingKusdtStays() {
        assertNull(mostKusdtPick(choices, "kaspa:a1"))
        assertNull(mostKusdtPick(choices, "kaspa:a3"))
    }

    @Test
    fun noAddressHoldingKusdtLeavesThePick() {
        val none = listOf(TrestlyTarget("Chatting Address", "kaspa:chat", null, 0L))
        assertNull(mostKusdtPick(none, "kaspa:chat"))
        assertNull(mostKusdtPick(emptyList(), null))
    }

    @Test
    fun chattingAddressHoldingMostIsPickedAsItself() {
        val list = listOf(
            TrestlyTarget("Chatting Address", "kaspa:chat", null, 900L),
            TrestlyTarget("Address #1", "kaspa:a1", 1, 0L),
        )
        val best = mostKusdtPick(list, "kaspa:a1")
        assertEquals("kaspa:chat", best?.address)
        // the screen passes the Chatting Address as null
        assertNull(best?.spendingIndex)
    }
}
