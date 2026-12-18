package com.kachat.app.ui.screens.tokens

import com.kachat.app.models.SwapCoin
import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.Outpoint
import com.kachat.app.services.SwapService
import com.kachat.app.services.tokens.TrestlyTrade
import com.kachat.app.ui.screens.portfolio.PortfolioCandidateTransaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Swap, Buy and Buy/Sell History from iOS 5d9bb760 (audit 2026-12-01 M3, L8; owner 2026-12-01). */
class Swap5d9Test {

    // L8: kUSDT amounts keep at most 6 decimals

    @Test
    fun `a kUSDT amount is cut to 6 decimals`() {
        assertEquals("1.123456", SwapService.capDecimals("1.12345678", 6))
        assertEquals("1.123456", SwapService.capDecimals("1.123456", 6))
        assertEquals("1.5", SwapService.capDecimals("1.5", 6))
        assertEquals("12", SwapService.capDecimals("12", 6))
        assertEquals("0.", SwapService.capDecimals("0.", 6))
        assertEquals("", SwapService.capDecimals("", 6))
    }

    // The new Swap structure

    @Test
    fun `each Swap start has its mode, Buy and the rest none`() {
        assertEquals(SwapMode.KUSDT, swapModeFor(SwapStart.SWAP_KUSDT))
        assertEquals(SwapMode.OTHER, swapModeFor(SwapStart.SWAP_OTHER))
        assertNull(swapModeFor(SwapStart.BUY))
        assertNull(swapModeFor(SwapStart.FORM))
        assertNull(swapModeFor(SwapStart.HISTORY))
    }

    @Test
    fun `both Swaps start with nothing picked`() {
        assertTrue(swapStartResetsPick(SwapStart.SWAP_KUSDT))
        assertTrue(swapStartResetsPick(SwapStart.SWAP_OTHER))
        assertTrue(swapStartResetsPick(SwapStart.BUY))
        assertFalse(swapStartResetsPick(SwapStart.FORM))
    }

    @Test
    fun `Other Cryptos picks from Kaspa and ChangeNOW coins, never kUSDT`() {
        // every provider offered (none is since iOS 62f2b6ae: ExchangeAvailability)
        val every = SwapCoinChoices.everyCoin(includingKaspa = true, pool = true, changeNow = true)
        val coins = swapOtherPickerCoins(every)
        assertTrue(SwapCoin.KAS in coins)
        assertFalse(SwapCoin.KUSDT in coins)
        assertTrue(SwapCoin.BTC in coins)
        val first = swapOtherFirstCoin(SwapCoin.BTC, every.filter { it != SwapCoin.KAS })
        assertTrue(first != SwapCoin.KUSDT && first != SwapCoin.KAS)
    }

    @Test
    fun `picking Kaspa moves it to the picked side`() {
        // buying Kaspa (KAS is "You Get"): Kaspa picked for "You Pay" flips
        assertEquals(SwapCoinPick(flip = true, otherCoin = null), swapCoinPick(SwapCoin.KAS, SwapCoinSide.PAY, kasIsSendSide = false))
        // already there: nothing changes
        assertEquals(SwapCoinPick(flip = false, otherCoin = null), swapCoinPick(SwapCoin.KAS, SwapCoinSide.GET, kasIsSendSide = false))
        assertEquals(SwapCoinPick(flip = false, otherCoin = null), swapCoinPick(SwapCoin.KAS, SwapCoinSide.PAY, kasIsSendSide = true))
    }

    @Test
    fun `picking another coin on Kaspa's side moves Kaspa to the other`() {
        // buying Kaspa: a coin for "You Get" takes Kaspa's place, Kaspa goes to "You Pay"
        assertEquals(SwapCoinPick(flip = true, otherCoin = SwapCoin.BTC), swapCoinPick(SwapCoin.BTC, SwapCoinSide.GET, kasIsSendSide = false))
        // a coin for the side that isn't Kaspa's: just the coin
        assertEquals(SwapCoinPick(flip = false, otherCoin = SwapCoin.ETH), swapCoinPick(SwapCoin.ETH, SwapCoinSide.PAY, kasIsSendSide = false))
        assertEquals(SwapCoinPick(flip = false, otherCoin = SwapCoin.ETH), swapCoinPick(SwapCoin.ETH, SwapCoinSide.GET, kasIsSendSide = true))
        assertEquals(SwapCoinPick(flip = true, otherCoin = SwapCoin.ETH), swapCoinPick(SwapCoin.ETH, SwapCoinSide.PAY, kasIsSendSide = true))
    }

    @Test
    fun `Swap's address steps can go back, with keys of their own`() {
        assertTrue(SwapStep.KusdtAddress.canGoBack)
        assertEquals("kusdtAddress", SwapStep.KusdtAddress.key)
    }

    // M3: a K send still going out is waited out, at most 4 times

    @Test
    fun `a coin a K send holds is waited for, at most 4 s`() {
        val held = Outpoint("a".repeat(64), 0)
        val free = Outpoint("b".repeat(64), 1)
        val isHeld: (String, Int) -> Boolean = { txid, index -> txid == held.transactionId && index == held.index }
        assertTrue(TrestlyTrade.coinsAwaitingSettle(listOf(free, held), 0, isHeld))
        assertTrue(TrestlyTrade.coinsAwaitingSettle(listOf(held), TrestlyTrade.MAX_SETTLE_WAITS - 1, isHeld))
        assertFalse(TrestlyTrade.coinsAwaitingSettle(listOf(held), TrestlyTrade.MAX_SETTLE_WAITS, isHeld))
        assertFalse(TrestlyTrade.coinsAwaitingSettle(listOf(free), 0, isHeld))
        assertFalse(TrestlyTrade.coinsAwaitingSettle(emptyList(), 0, isHeld))
    }

    // Add to Portfolio for swaps: the full two-step sheet

    private fun swap(from: String, to: String, fromAmount: String, toAmount: String, provider: String? = null) = SwapTransaction(
        id = "x1", fromTicker = from, fromNetwork = from, toTicker = to, toNetwork = to,
        fromAmount = fromAmount, toAmount = toAmount, payinAddress = "kaspa:payin", payoutAddress = "kaspa:payout",
        status = "finished", createdAtMillis = 42L, provider = provider,
    )

    @Test
    fun `a dollar swap into Kaspa brings its own price per KAS`() {
        val candidate = SwapService.portfolioCandidate(swap("usdc", "kas", "50", "1000"))
        assertNotNull(candidate)
        candidate!!
        assertTrue(candidate.isSwap)
        assertEquals("buy", candidate.presetType)
        assertEquals(1000.0, candidate.amountKas, 0.0)
        assertEquals(0.05, candidate.presetPricePerKas!!, 1e-12)
        assertEquals("usd", candidate.presetPriceCurrency)
        assertEquals("kaspa:payout", candidate.address)
        assertEquals(SwapService.swapSourceTxId("x1"), candidate.sourceTxId)
        assertEquals("x1", candidate.txId)
        assertEquals(42L, candidate.timestampMillis)
        assertFalse(candidate.isOutgoing)
        assertEquals("0.05", PortfolioCandidateTransaction.presetPriceText(candidate, "usd"))
        // the app counts in another currency: the day's price is looked up instead
        assertNull(PortfolioCandidateTransaction.presetPriceText(candidate, "eur"))
    }

    @Test
    fun `a ChangeNOW sale records no address and no price of its own`() {
        val candidate = SwapService.portfolioCandidate(swap("kas", "btc", "100", "0.001"))!!
        assertEquals("sell", candidate.presetType)
        assertTrue(candidate.isOutgoing)
        assertEquals("", candidate.address)
        assertNull(candidate.presetPricePerKas)
        assertNull(PortfolioCandidateTransaction.presetPriceText(candidate, "usd"))
    }

    @Test
    fun `a Trestly sale records the address that traded`() {
        val candidate = SwapService.portfolioCandidate(swap("kas", "kusdt", "100", "2.5", provider = SwapTransaction.TRESTLY))!!
        assertEquals("kaspa:payin", candidate.address)
    }

    @Test
    fun `a swap whose amounts don't read has no candidate`() {
        assertNull(SwapService.portfolioCandidate(swap("usdc", "kas", "50", "")))
        assertNull(SwapService.portfolioCandidate(swap("usdc", "kas", "50", "0")))
    }
}
