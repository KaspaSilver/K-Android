package com.kachat.app.services

import com.kachat.app.models.SwapTransaction
import com.kachat.app.ui.screens.tokens.swapProviderName
import com.kachat.app.ui.screens.tokens.swapSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Past kUSDT swaps in Buy/Sell History (iOS b49a021d `SwapTransaction.provider`): no new ones since
 *  Trestly closed (iOS cf8b57dd), but the saved ones still read. */
class KusdtSwapHistoryTest {

    private val address = "kaspa:qpk4m2xyz"
    private val txid = "ab".repeat(32)

    /** A Trestly swap as K saved it until iOS cf8b57dd: its Kaspa txid as the id, both addresses the
     *  one it traded from. */
    private fun pastTrestly(bought: Boolean, kas: String, kusdt: String) = SwapTransaction(
        id = txid,
        fromTicker = if (bought) "kas" else "kusdt", fromNetwork = "kaspa",
        toTicker = if (bought) "kusdt" else "kas", toNetwork = "kaspa",
        fromAmount = if (bought) kas else kusdt, toAmount = if (bought) kusdt else kas,
        payinAddress = address, payoutAddress = address,
        status = "finished", createdAtMillis = 9L, kasSendTxId = txid,
        provider = SwapTransaction.TRESTLY,
    )

    @Test
    fun `the provider survives a round trip, and older swaps read as ChangeNOW`() {
        val trestly = pastTrestly(bought = true, kas = "1", kusdt = "0.026")
        val changeNow = SwapTransaction(
            id = "cn1", fromTicker = "usdc", fromNetwork = "matic", toTicker = "kas", toNetwork = "kas",
            fromAmount = "50", toAmount = "1234.5", payinAddress = "0xdep", payoutAddress = address,
            status = "finished", createdAtMillis = 1L,
        )
        val back = SwapTransaction.listFromJson(SwapTransaction.listToJson(listOf(changeNow, trestly)))
        assertEquals(trestly, back[0])
        assertEquals(changeNow, back[1])
        assertNull(back[1].provider)
        assertFalse(back[1].isTrestly)
    }

    @Test
    fun `rows say which service ran the swap, kUSDT written as kUSDT`() {
        val trestly = pastTrestly(bought = true, kas = "100", kusdt = "2.61")
        assertTrue(trestly.isTrestly)
        assertEquals("Trestly", swapProviderName(trestly))
        assertEquals("100 KAS → 2.61 kUSDT", swapSummary(trestly, java.util.Locale.US))
        val changeNow = trestly.copy(
            id = "cn1", fromTicker = "usdc", toTicker = "kas", fromAmount = "50", toAmount = "1234.50000000", provider = null,
        )
        assertEquals("ChangeNOW", swapProviderName(changeNow))
        // trimmed and grouped, never eight places (iOS 46bde0ad, audit 2026-12-01-2 L39)
        assertEquals("50 USDC → 1,234.5 KAS", swapSummary(changeNow, java.util.Locale.US))
        assertEquals("kUSDT", SwapTransaction.displayTicker("KUSDT"))
        assertEquals("BTC", SwapTransaction.displayTicker("btc"))
    }

    @Test
    fun `kUSDT sold for KAS adds to Portfolio as a buy, noted as Trestly`() {
        val sale = pastTrestly(bought = false, kas = "100", kusdt = "2.61")
        val prefill = SwapService.portfolioPrefill(sale)
        assertNotNull(prefill)
        assertEquals("buy", prefill!!.type)
        assertEquals(100.0, prefill.amountKas, 0.0)
        assertEquals(2.61, prefill.fiatValue, 0.0)
        assertEquals("kUSDT swap (Trestly) $txid", prefill.notes)
        val buy = pastTrestly(bought = true, kas = "100", kusdt = "2.61")
        assertEquals("sell", SwapService.portfolioPrefill(buy)!!.type)
    }
}
