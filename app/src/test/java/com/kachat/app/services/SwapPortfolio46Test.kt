package com.kachat.app.services

import com.kachat.app.models.SwapTransaction
import com.kachat.app.ui.screens.tokens.SellFromChoice
import com.kachat.app.ui.screens.tokens.sellFromDefaultPick
import com.kachat.app.ui.screens.tokens.sellFromHasValidPick
import com.kachat.app.ui.screens.tokens.sellFromIsShort
import com.kachat.app.ui.screens.tokens.swapAmountText
import com.kachat.app.ui.screens.tokens.swapFormHasPayoutAddress
import com.kachat.app.services.tokens.TrestlyTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/** iOS 46bde0ad: swaps and Portfolio both ways (audit 2026-12-01-2 M11, 2026-12-01-3 W2), a
 *  finished swap's actual amounts (W5), the sale's address step (L6), the payout address (M1) and
 *  amounts as people read them (L39). */
class SwapPortfolio46Test {

    private fun changeNow(id: String, kasSendTxId: String? = null) = SwapTransaction(
        id = id, fromTicker = "kas", fromNetwork = "kas", toTicker = "usdc", toNetwork = "matic",
        fromAmount = "100", toAmount = "4.2", payinAddress = "0xpayin", payoutAddress = "0xpayout",
        status = "new", createdAtMillis = 1L, kasSendTxId = kasSendTxId,
    )

    private val trestly = SwapService.kusdtSwapTransaction("t".repeat(64), true, 10_000_000_000L, 2_610_000L, "kaspa:a", true, 2L)

    @Test
    fun `a swap's own Kaspa transactions`() {
        assertEquals(listOf(trestly.id), SwapService.kaspaTxIds(trestly))
        assertEquals(emptyList<String>(), SwapService.kaspaTxIds(changeNow("cn1")))
        assertEquals(listOf("dep1"), SwapService.kaspaTxIds(changeNow("cn1", kasSendTxId = "dep1")))
        // a cancelled send (empty txid) is none
        assertEquals(emptyList<String>(), SwapService.kaspaTxIds(changeNow("cn1", kasSendTxId = "")))
    }

    @Test
    fun `a swap is in a portfolio under its swap key or its Kaspa txid`() {
        val sale = changeNow("cn1", kasSendTxId = "dep1")
        assertTrue(SwapService.isInPortfolio(sale, setOf("changenow:cn1")))
        assertTrue(SwapService.isInPortfolio(sale, setOf("dep1")))
        assertFalse(SwapService.isInPortfolio(sale, setOf("cn1", "other")))
        assertTrue(SwapService.isInPortfolio(trestly, setOf(trestly.id)))
        assertTrue(SwapService.isInPortfolio(trestly, setOf("changenow:${trestly.id}")))
        assertFalse(SwapService.isInPortfolio(trestly, emptySet()))
    }

    @Test
    fun `a Kaspa transaction's other keys are the swap it was part of`() {
        val history = listOf(changeNow("cn1", kasSendTxId = "dep1"), trestly)
        assertEquals(listOf("changenow:dep1", "changenow:cn1"), SwapService.portfolioKeys("dep1", history))
        assertEquals(listOf("changenow:${trestly.id}"), SwapService.portfolioKeys(trestly.id, history))
        assertEquals(listOf("changenow:x"), SwapService.portfolioKeys("x", history))
        assertEquals(emptyList<String>(), SwapService.portfolioKeys("", history))
    }

    @Test
    fun `Import Address skips Kaspa txids of swaps the portfolio already holds`() {
        val history = listOf(changeNow("cn1", kasSendTxId = "dep1"), changeNow("cn2", kasSendTxId = "dep2"), trestly)
        assertEquals(setOf("dep1", trestly.id), SwapService.kaspaTxIdsHeldAsSwaps(setOf("changenow:cn1", "changenow:${trestly.id}"), history))
        assertEquals(emptySet<String>(), SwapService.kaspaTxIdsHeldAsSwaps(emptySet(), history))
    }

    @Test
    fun `a finished ChangeNOW swap stores what really moved`() {
        val swap = changeNow("cn1")
        val finished = SwapService.withChangeNowStatus(swap, "finished", 100.5, 4.123456789)
        assertEquals("finished", finished.status)
        assertEquals("100.5", finished.fromAmount)
        assertEquals("4.12345679", finished.toAmount)
        // not finished yet: still the quote's
        val exchanging = SwapService.withChangeNowStatus(swap, "exchanging", 100.5, 4.0)
        assertEquals("100", exchanging.fromAmount)
        assertEquals("4.2", exchanging.toAmount)
        // nothing usable answered: the stored amounts stay
        val none = SwapService.withChangeNowStatus(swap, "Finished", null, 0.0)
        assertEquals("100", none.fromAmount)
        assertEquals("4.2", none.toAmount)
        // no change: equal, so nothing is written
        assertEquals(swap, SwapService.withChangeNowStatus(swap, "new", null, null))
    }

    @Test
    fun `a sale's address must hold the Kaspa being sold`() {
        val rich = SellFromChoice(TrestlyTarget("#1", "kaspa:a1", 1), 500_000_000L)
        val poor = SellFromChoice(TrestlyTarget("#2", "kaspa:a2", 2), 100_000_000L)
        val choices = listOf(poor, rich)
        assertTrue(sellFromIsShort(poor, 200_000_000L))
        assertFalse(sellFromIsShort(poor, null))
        assertFalse(sellFromHasValidPick(choices, poor.target, 200_000_000L))
        assertTrue(sellFromHasValidPick(choices, rich.target, 200_000_000L))
        // the default pick passes over an address that can't cover it
        assertEquals("kaspa:a1", sellFromDefaultPick(true, choices, null, pickedByPerson = false, saleSompi = 200_000_000L)?.address)
        // the person's own pick stays theirs, its row saying why
        assertNull(sellFromDefaultPick(true, choices, poor.target, pickedByPerson = true, saleSompi = 200_000_000L))
    }

    @Test
    fun `the order needs where another coin goes`() {
        assertTrue(swapFormHasPayoutAddress(false, ""))
        assertFalse(swapFormHasPayoutAddress(true, "  "))
        assertTrue(swapFormHasPayoutAddress(true, "0xabc"))
    }

    @Test
    fun `saved amounts read as people read them`() {
        assertEquals("1,234.5", swapAmountText("1234.50000000", Locale.US))
        assertEquals("0.26", swapAmountText("0.26", Locale.US))
        assertEquals("100", swapAmountText("100.0", Locale.US))
        assertEquals("0.12345679", swapAmountText("0.123456789", Locale.US))
        assertEquals("12,345", swapAmountText("12345", Locale.US))
        assertEquals("1 234,5", swapAmountText("1234.5", Locale.GERMANY))
        // not a plain number: as it is
        assertEquals("~5", swapAmountText("~5", Locale.US))
        assertEquals("", swapAmountText("", Locale.US))
    }
}
