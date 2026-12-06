package com.kachat.app.services

import com.kachat.app.models.SwapCoin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** ChangeNOW's answer against the quote shown and the refund address sent (iOS f5def5c8, audit 2026-12-05). */
class SwapQuoteChecksF5Test {

    private val payout = "rEb8TK3gBgk5auZkwc6sHnwrGVJH8DuaLh"
    private val refund = "kaspa:qrefund"

    private fun answer(fromAmount: Double? = 100.0, toAmount: Double? = null, refundAddress: String? = null) = ChangeNowTransaction(
        id = "abc", payinAddress = "kaspa:deposit", payoutAddress = payout,
        fromCurrency = "kas", toCurrency = "xrp", fromNetwork = "kas", toNetwork = "xrp",
        fromAmount = fromAmount, toAmount = toAmount, refundAddress = refundAddress,
    )

    @Test
    fun `a refund address echoed must be the one sent`() {
        assertTrue(SwapService.answerMatches(answer(refundAddress = refund), SwapCoin.KAS, SwapCoin.XRP, 100.0, payout, null, refundAddress = refund))
        assertTrue(SwapService.answerMatches(answer(refundAddress = refund.uppercase()), SwapCoin.KAS, SwapCoin.XRP, 100.0, payout, null, refundAddress = refund))
        // not echoed: nothing to check
        assertTrue(SwapService.answerMatches(answer(refundAddress = null), SwapCoin.KAS, SwapCoin.XRP, 100.0, payout, null, refundAddress = refund))
        assertTrue(SwapService.answerMatches(answer(refundAddress = " "), SwapCoin.KAS, SwapCoin.XRP, 100.0, payout, null, refundAddress = refund))
        assertFalse(SwapService.answerMatches(answer(refundAddress = "kaspa:qsomeoneelse"), SwapCoin.KAS, SwapCoin.XRP, 100.0, payout, null, refundAddress = refund))
    }

    @Test
    fun `the exchange's rate must be within 2 percent of the quote's`() {
        val quoted = 0.5 // 100 KAS -> 50 XRP
        assertTrue(SwapService.rateHolds(answer(toAmount = 50.0), 100.0, quoted))
        assertTrue(SwapService.rateHolds(answer(toAmount = 49.0), 100.0, quoted))
        assertFalse(SwapService.rateHolds(answer(toAmount = 48.9), 100.0, quoted))
        // rates, not amounts: a send amount 1% higher gets 1% more
        assertTrue(SwapService.rateHolds(answer(fromAmount = 101.0, toAmount = 49.5), 100.0, quoted))
        // nothing named: nothing to check
        assertTrue(SwapService.rateHolds(answer(toAmount = null), 100.0, quoted))
        assertTrue(SwapService.rateHolds(answer(toAmount = 0.0), 100.0, quoted))
        assertFalse(SwapService.rateHolds(answer(toAmount = Double.POSITIVE_INFINITY), 100.0, quoted))
    }

    @Test
    fun `only a quote for this very amount gives a rate`() {
        assertEquals(0.5, SwapService.quotedRateFor(100.0, 50.0, 100.0)!!, 1e-12)
        assertEquals(0.5, SwapService.quotedRateFor(100.05, 50.025, 100.0)!!, 1e-12)
        assertNull(SwapService.quotedRateFor(101.0, 50.5, 100.0))
        assertNull(SwapService.quotedRateFor(null, 50.0, 100.0))
        assertNull(SwapService.quotedRateFor(100.0, 0.0, 100.0))
        assertNull(SwapService.quotedRateFor(Double.NaN, 50.0, 100.0))
    }
}
