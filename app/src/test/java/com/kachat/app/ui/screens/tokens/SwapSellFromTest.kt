package com.kachat.app.ui.screens.tokens

import com.kachat.app.models.SwapCoin
import com.kachat.app.services.ChangeNowApiClient
import com.kachat.app.services.SwapService
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.tokens.TokenHolding
import com.kachat.app.services.tokens.TrestlyTarget
import com.kachat.app.ui.screens.QuantumProtection
import com.kachat.app.ui.screens.RecentAddressListLoad
import com.kachat.app.ui.screens.SendSource
import com.kachat.app.ui.screens.ownAddressListShown
import com.kachat.app.ui.screens.sendSourceMatchesAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 09c9e601: Sell picks the address first, Buy kUSDT, funded quantum addresses in choosers,
 *  and audit 2026-11-28 L5 / L6 / L7 / L12. */
class SwapSellFromTest {
    private val q = WalletManager.QUANTUM_INDEX_BASE

    private fun entry(index: Int, address: String, kas: Long, hidden: Boolean = false) =
        WalletService.SpendingAddressEntry(index = index, address = address, balanceSompi = kas, everUsed = kas > 0, isCurrent = false, hidden = hidden)

    private val entries = listOf(
        entry(0, "kaspa:a0", 0L),
        entry(1, "kaspa:a1", 500_000_000L, hidden = true),
        entry(2, "kaspa:a2", 0L),
        entry(q, "kaspa:q0", 300_000_000L),
        entry(q + 1, "kaspa:q1", 0L),
    )
    private val held = listOf(
        TokenHolding(null, "kaspa:chat", 1_000_000L, 1),
        TokenHolding(2, "kaspa:a2", 2_000_000L, 1),
    )

    @Test
    fun `Sell lists the Chatting Address, funded regular ones, then funded quantum ones`() {
        val choices = sellFromChoices(true, "kaspa:chat", "Chatting Address", 100L, entries, held, spentQuantum = setOf("kaspa:q0"))
        assertEquals(listOf("kaspa:chat", "kaspa:a1", "kaspa:a2", "kaspa:q0"), choices.map { it.id })
        assertEquals(1_000_000L, choices[0].target.units)
        assertNull(choices[0].target.spendingIndex)
        // the one holding only kUSDT is listed too, a hidden one holding Kaspa too
        assertEquals(2_000_000L, choices[2].target.units)
        assertEquals(QuantumProtection.REVEALED_WITH_FUNDS, choices[3].quantum)
        // Sell can go from a quantum address (for a ChangeNOW coin)
        assertFalse(choices[3].blocked)
    }

    @Test
    fun `Buy kUSDT lists the Chatting Address after the regular ones and locks quantum ones`() {
        val choices = sellFromChoices(false, "kaspa:chat", "Chatting Address", 100L, entries, held, emptySet())
        assertEquals(listOf("kaspa:a1", "kaspa:a2", "kaspa:chat", "kaspa:q0"), choices.map { it.id })
        assertFalse(choices[2].blocked)
        assertTrue(choices.last().blocked)
        assertEquals(QuantumProtection.PROTECTED, choices.last().quantum)
    }

    @Test
    fun `a pick is valid when listed and not quantum, the Chatting Address too (efebfbf2)`() {
        val sell = sellFromChoices(true, "kaspa:chat", "Chatting Address", 100L, entries, held, emptySet())
        val buy = sellFromChoices(false, "kaspa:chat", "Chatting Address", 100L, entries, held, emptySet())
        val chatting = TrestlyTarget("Chatting Address", "kaspa:chat", null)
        assertTrue(sellFromHasValidPick(sell, chatting))
        assertTrue(sellFromHasValidPick(buy, chatting))
        assertFalse(sellFromHasValidPick(buy, TrestlyTarget("Q", "kaspa:q0", q)))
        assertTrue(sellFromHasValidPick(buy, TrestlyTarget("#2", "kaspa:a1", 1)))
        assertFalse(sellFromHasValidPick(sell, null))
    }

    @Test
    fun `Buy kUSDT picks the first address that can buy, else the first usable one`() {
        val buy = sellFromChoices(false, "kaspa:chat", "Chatting Address", 100L, entries, held, emptySet())
        // #1 holds 5 KAS, more than the 1.8 a buy keeps back: chosen over the Chatting Address
        // that kusdtTarget falls back to when nothing was picked
        val chatting = TrestlyTarget("Chatting Address", "kaspa:chat", null)
        assertEquals("kaspa:a1", sellFromDefaultPick(false, buy, chatting, pickedByPerson = false)?.address)
        // the Chatting Address picked by the person stays
        assertNull(sellFromDefaultPick(false, buy, chatting, pickedByPerson = true))
        // a valid pick stays
        assertNull(sellFromDefaultPick(false, buy, TrestlyTarget("#3", "kaspa:a2", 2)))
        // none can buy: the first regular one
        val poor = sellFromChoices(false, null, "", 0L, listOf(entry(2, "kaspa:a2", 100L)), emptyList(), emptySet())
        assertEquals("kaspa:a2", sellFromDefaultPick(false, poor, null)?.address)
        // nothing usable: nothing picked
        assertNull(sellFromDefaultPick(false, emptyList(), null))
    }

    @Test
    fun `selling for kUSDT from any regular address, the Chatting Address too, never a quantum one`() {
        assertFalse(sellForKusdtAllowed(null))
        assertTrue(sellForKusdtAllowed(TrestlyTarget("Chatting Address", "kaspa:chat", null)))
        assertFalse(sellForKusdtAllowed(TrestlyTarget("Q", "kaspa:q0", q)))
        assertTrue(sellForKusdtAllowed(TrestlyTarget("#1", "kaspa:a0", 0)))
    }

    @Test
    fun `the order's note under You Pay`() {
        val kept = SwapService.kasKeptForBuy
        assertEquals(SwapFormKasNote.CANT_BUY, swapFormKasNote(true, true, kept, null))
        assertEquals(SwapFormKasNote.MAX_KEEPS_BACK, swapFormKasNote(true, true, kept + 1, null))
        assertEquals(SwapFormKasNote.MAX_KEEPS_BACK, swapFormKasNote(true, true, null, null))
        // a ChangeNOW sale bigger than the address holds is said on the address step now, not
        // under You Pay before an address is picked (iOS 46bde0ad, audit 2026-12-01-2 L6)
        assertEquals(SwapFormKasNote.NONE, swapFormKasNote(false, true, 100L, 101L))
        assertEquals(SwapFormKasNote.NONE, swapFormKasNote(false, true, 100L, 100L))
        assertEquals(SwapFormKasNote.NONE, swapFormKasNote(false, true, null, 101L))
        // buying Kaspa: nothing
        assertEquals(SwapFormKasNote.NONE, swapFormKasNote(true, false, 0L, null))
    }

    @Test
    fun `a Kaspa sale refunds to the regular address sold from, else the Chatting Address`() {
        assertEquals("kaspa:a1", SwapService.saleRefundAddress(SwapCoin.KAS, TrestlyTarget("#2", "kaspa:a1", 1), "kaspa:chat"))
        assertEquals("kaspa:chat", SwapService.saleRefundAddress(SwapCoin.KAS, TrestlyTarget("Q", "kaspa:q0", q), "kaspa:chat"))
        assertEquals("kaspa:chat", SwapService.saleRefundAddress(SwapCoin.KAS, null, "kaspa:chat"))
        assertNull(SwapService.saleRefundAddress(SwapCoin.USDC_POLYGON, TrestlyTarget("#2", "kaspa:a1", 1), "kaspa:chat"))
    }

    @Test
    fun `ChangeNOW's exchange body carries refundAddress only when given`() {
        val with = ChangeNowApiClient.createTransactionBody("kas", "kas", "usdc", "matic", "10", "0xabc", null, "kaspa:a1")
        assertEquals("kaspa:a1", with.get("refundAddress").asString)
        assertFalse(with.has("extraId"))
        assertEquals("standard", with.get("flow").asString)
        val without = ChangeNowApiClient.createTransactionBody("usdc", "matic", "kas", "kas", "10", "kaspa:x", "7", null)
        assertFalse(without.has("refundAddress"))
        assertEquals("7", without.get("extraId").asString)
    }

    @Test
    fun `a send by index refuses when the index's address isn't the source's (L7)`() {
        val source = SendSource.Spending(3, "kaspa:Abc", "#4")
        assertTrue(sendSourceMatchesAccount(source, "kaspa:abc"))
        assertFalse(sendSourceMatchesAccount(source, "kaspa:other"))
        assertFalse(sendSourceMatchesAccount(source, null))
        assertTrue(sendSourceMatchesAccount(SendSource.Chatting, null))
    }

    @Test
    fun `choosers list funded quantum addresses even where quantum ones can't be used`() {
        data class E(val hidden: Boolean, val quantum: Boolean, val kas: Long)
        val list = listOf(E(false, false, 0), E(true, false, 0), E(true, false, 5), E(false, true, 0), E(false, true, 5))
        val shown = ownAddressListShown(list, excludeQuantum = true, { it.hidden }, { it.quantum }, { it.kas })
        assertEquals(listOf(list[0], list[2], list[4]), shown)
        val all = ownAddressListShown(list, excludeQuantum = false, { it.hidden }, { it.quantum }, { it.kas })
        assertEquals(listOf(list[0], list[2], list[3], list[4]), all)
    }

    @Test
    fun `an address list loaded in the last 20 s is reused for the same account (L12)`() {
        RecentAddressListLoad.clear()
        assertFalse(RecentAddressListLoad.isFresh("kaspa:a", now = 1_000L))
        RecentAddressListLoad.loaded("kaspa:a", now = 1_000L)
        assertTrue(RecentAddressListLoad.isFresh("kaspa:A", now = 20_999L))
        assertFalse(RecentAddressListLoad.isFresh("kaspa:a", now = 21_000L))
        assertFalse(RecentAddressListLoad.isFresh("kaspa:b", now = 2_000L))
        RecentAddressListLoad.clear()
    }

    @Test
    fun `a hide, rename or new address makes the reused list stale at once (L12)`() {
        RecentAddressListLoad.clear()
        RecentAddressListLoad.loaded("kaspa:a", now = 1_000L, changes = 7L)
        assertTrue(RecentAddressListLoad.isFresh("kaspa:a", now = 2_000L, changes = 7L))
        assertFalse(RecentAddressListLoad.isFresh("kaspa:a", now = 2_000L, changes = 8L))
        RecentAddressListLoad.clear()
    }

    @Test
    fun `Buy Kaspa with Debit Card continues with a fresh address or a picked one`() {
        assertTrue(buyAddressCanContinue(hasEthereum = true, useFresh = true, hasFresh = true, hasPicked = false))
        assertFalse(buyAddressCanContinue(hasEthereum = true, useFresh = false, hasFresh = true, hasPicked = false))
        assertTrue(buyAddressCanContinue(hasEthereum = true, useFresh = false, hasFresh = false, hasPicked = true))
        assertFalse(buyAddressCanContinue(hasEthereum = false, useFresh = false, hasFresh = true, hasPicked = true))
    }

    @Test
    fun `Swap's address steps can go back`() {
        // iOS 5d9bb760: Sell's coin step is gone; Swap's address steps go back
        assertTrue(SwapStep.SellFrom.canGoBack)
        assertEquals("sellFrom", SwapStep.SellFrom.key)
        assertTrue(SwapStep.KusdtAddress.canGoBack)
        assertEquals(SwapStep.Form, swapPairPlan(SwapCoin.KAS, SwapCoin.KUSDT, buyToChatting = false).next)
    }
}
