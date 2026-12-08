package com.kachat.app.services

import com.kachat.app.models.SwapCoin
import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.tokens.TrestlyTarget
import com.kachat.app.viewmodels.ColdStorageViewModel
import com.kachat.app.viewmodels.generateRecyclePick
import com.kachat.app.viewmodels.knownSpendingSompi
import com.kachat.app.viewmodels.receiveRecyclePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS e0ecf6ec (audit 2026-11-29): addresses, swap and Cold Storage. */
class AddrE0eTest {
    private val q = WalletManager.QUANTUM_INDEX_BASE

    private fun entry(index: Int, kas: Long = 0L, hidden: Boolean = true, unknown: Boolean = false) =
        WalletService.SpendingAddressEntry(
            index = index, address = "kaspa:a$index", balanceSompi = kas, everUsed = kas > 0,
            isCurrent = false, hidden = hidden, liveChecked = true, balanceUnknown = unknown,
        )

    // A fresh address is never handed out twice

    @Test
    fun `a slot is taken when waiting, handed out, the Receive pointer or held`() {
        fun taken(index: Int) = WalletManager.freshIndexTaken(
            index, waiting = setOf(3), handedOut = setOf(4), receivePointer = 5, holds = listOf(6),
        )
        assertTrue(taken(3))
        assertTrue(taken(4))
        assertTrue(taken(5))
        assertTrue(taken(6))
        assertFalse(taken(7))
        // either chain (iOS 7d3fc478 `isFreshIndexTaken`): a request's quantum address or the retired pointer too
        assertTrue(WalletManager.freshIndexTaken(q + 1, setOf(q + 1), emptySet(), null, emptyList()))
        assertTrue(WalletManager.freshIndexTaken(q + 1, emptySet(), setOf(q + 1), null, emptyList()))
        assertFalse(WalletManager.freshIndexTaken(q + 2, setOf(q + 1), emptySet(), q + 1, listOf(q + 1)))
    }

    @Test
    fun `the next fresh slot goes past the chain's end and every slot handed out`() {
        val taken = setOf(6, 7, 9)
        assertEquals(8, WalletManager.nextFreshIndex(5) { it in taken })
        assertEquals(6, WalletManager.nextFreshIndex(5) { false })
        // bounded: a corrupt pointer or hold never spins
        assertEquals(1006, WalletManager.nextFreshIndex(5) { true })
    }

    @Test
    fun `recycling never takes a slot whose balance is unknown`() {
        val entries = listOf(entry(1, unknown = true), entry(2))
        assertEquals(2, receiveRecyclePick(entries, taken = emptySet()))
        assertEquals(2, generateRecyclePick(entries, quantum = false, primaryIndex = null, inFlight = emptySet(), taken = emptySet())?.index)
    }

    // Unknown balances show "--"

    @Test
    fun `Spending is unknown while any address's balance is, never a partial sum`() {
        assertEquals(15L, knownSpendingSompi(listOf(entry(1, kas = 5L), entry(2, kas = 10L, hidden = false))))
        assertNull(knownSpendingSompi(listOf(entry(1, kas = 5L), entry(2, unknown = true))))
        assertEquals(0L, knownSpendingSompi(emptyList()))
        assertEquals(Long.MAX_VALUE, knownSpendingSompi(listOf(entry(1, kas = Long.MAX_VALUE), entry(2, kas = 1L))))
    }

    private fun row(index: Int, balance: Long = 0L, unknown: Boolean = false) =
        ColdStorageViewModel.AddressRow(index, "a$index", balance, hasHistory = false, balanceUnknown = unknown)

    @Test
    fun `Cold Storage's total is unknown while any address is`() {
        assertEquals(12L, ColdStorageViewModel.knownTotalSompi(listOf(row(0, 2L), row(1, 10L))))
        assertNull(ColdStorageViewModel.knownTotalSompi(listOf(row(0, 2L), row(1, unknown = true))))
    }

    @Test
    fun `a failed read keeps the figure known before, else the balance is unknown`() {
        assertEquals(7L, ColdStorageViewModel.balanceAfterRead(7L, null))
        assertEquals(3L, ColdStorageViewModel.balanceAfterRead(null, row(0, 3L)))
        assertNull(ColdStorageViewModel.balanceAfterRead(null, null))
        // a figure that was itself unknown isn't one
        assertNull(ColdStorageViewModel.balanceAfterRead(null, row(0, unknown = true)))
        // a read clears it
        val merged = ColdStorageViewModel.mergeBalances(listOf(row(0, unknown = true)), mapOf("a0" to 4L))
        assertFalse(merged.single().balanceUnknown)
        assertEquals(4L, merged.single().balanceSompi)
    }

    // Swap

    private val btc = SwapCoin("btc", "btc", "Bitcoin")

    @Test
    fun `the deposit is ChangeNOW's own amount, KAS rounded up to the sompi`() {
        // the same as typed: as typed
        assertEquals("100", SwapService.depositAmountText(100.0, "100", 100.0, SwapCoin.KAS))
        // no answer, or a nonsense one: as typed
        assertEquals("100", SwapService.depositAmountText(null, "100", 100.0, SwapCoin.KAS))
        assertEquals("100", SwapService.depositAmountText(Double.NaN, "100", 100.0, SwapCoin.KAS))
        assertEquals("100", SwapService.depositAmountText(-1.0, "100", 100.0, SwapCoin.KAS))
        // KAS: never a sompi short
        assertEquals("100.12345679", SwapService.depositAmountText(100.123456781, "100", 100.0, SwapCoin.KAS))
        assertEquals("100.5", SwapService.depositAmountText(100.5, "100", 100.0, SwapCoin.KAS))
        // other coins: up to 12 places, trailing zeros trimmed
        assertEquals("0.0012345", SwapService.depositAmountText(0.0012345, "0.001", 0.001, btc))
    }

    @Test
    fun `the payout must be the address previewed`() {
        assertTrue(SwapService.payoutMatchesPreview("kaspa:qABC", "kaspa:qabc"))
        assertFalse(SwapService.payoutMatchesPreview("kaspa:qabc", "kaspa:qdef"))
        assertFalse(SwapService.payoutMatchesPreview("kaspa:qabc", ""))
    }

    @Test
    fun `a sale's refund address is the Chatting Address unless the pick is this account's`() {
        val pick = TrestlyTarget("Address #3", "kaspa:a3", 3)
        assertEquals("kaspa:a3", SwapService.saleRefundAddress(SwapCoin.KAS, pick, "kaspa:chat", soldFromIsOwn = true))
        assertEquals("kaspa:chat", SwapService.saleRefundAddress(SwapCoin.KAS, pick, "kaspa:chat", soldFromIsOwn = false))
        assertNull(SwapService.saleRefundAddress(btc, pick, "kaspa:chat"))
    }

    private fun swap(from: String, to: String, fromAmount: String, toAmount: String) = SwapTransaction(
        id = "x", fromTicker = from, fromNetwork = from, toTicker = to, toNetwork = to,
        fromAmount = fromAmount, toAmount = toAmount, payinAddress = "p", payoutAddress = "q",
        status = "finished", createdAtMillis = 1L,
    )

    @Test
    fun `a dollar stablecoin's amount is US dollars, any other coin is priced by date`() {
        for (ticker in listOf("kusdt", "usdt", "usdterc20", "usdc", "usdcmatic", "dai", "USDT")) {
            assertTrue(ticker, SwapService.isDollarTicker(ticker))
        }
        for (ticker in listOf("btc", "eth", "kas", "busd")) assertFalse(ticker, SwapService.isDollarTicker(ticker))

        val bought = SwapService.portfolioPrefill(swap("usdterc20", "kas", "50", "1234.5"))!!
        assertEquals(50.0, bought.fiatValue, 0.0)
        assertEquals("usd", bought.currency)

        val btcBuy = SwapService.portfolioPrefill(swap("btc", "kas", "0.01", "1234.5"))!!
        assertEquals("buy", btcBuy.type)
        assertEquals(0.0, btcBuy.fiatValue, 0.0)
        assertNull(btcBuy.currency)

        val ethSell = SwapService.portfolioPrefill(swap("kas", "eth", "100", "0.5"))!!
        assertEquals("sell", ethSell.type)
        assertEquals(100.0, ethSell.amountKas, 0.0)
        assertNull(ethSell.currency)
    }
}
