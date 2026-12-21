package com.kachat.app.services

import com.kachat.app.models.SwapCoin
import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.tokens.TrestlyTarget
import com.kachat.app.ui.screens.ownAddressListShown
import com.kachat.app.ui.screens.tokens.SwapMode
import com.kachat.app.ui.screens.tokens.swapAsksSaleSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS bbb15042 (owner 2026-12-04): a Kaspa sale's From row on the order, its Max, the deposit K
 *  sends itself, and ChangeNOW's minimum in words. */
class SwapSaleBbbTest {
    private val picked = TrestlyTarget("Address #2", "kaspa:a1", 1)

    private fun sale(
        status: String = "new", sent: String? = null, amount: String = "100.5", fromTicker: String = "kas",
    ) = SwapTransaction(
        id = "cn1", fromTicker = fromTicker, fromNetwork = "kas", toTicker = "usdc", toNetwork = "matic",
        fromAmount = amount, toAmount = "4.2", payinAddress = "kaspa:payin", payoutAddress = "0xpayout",
        status = status, createdAtMillis = 1L, kasSendTxId = sent,
    )

    @Test
    fun `only Other Cryptos selling Kaspa has a From row`() {
        assertTrue(swapAsksSaleSource(SwapMode.OTHER, isCoinSale = true))
        assertFalse(swapAsksSaleSource(SwapMode.OTHER, isCoinSale = false))
        assertFalse(swapAsksSaleSource(SwapMode.KUSDT, isCoinSale = false))
        assertFalse(swapAsksSaleSource(null, isCoinSale = true))
    }

    @Test
    fun `more than Max is refused, else more than the address holds, and unknown never is`() {
        assertTrue(SwapService.saleExceeds(101L, maxSompi = 100L, heldSompi = 200L))
        assertFalse(SwapService.saleExceeds(100L, maxSompi = 100L, heldSompi = 200L))
        assertTrue(SwapService.saleExceeds(201L, maxSompi = null, heldSompi = 200L))
        assertFalse(SwapService.saleExceeds(200L, maxSompi = null, heldSompi = 200L))
        assertFalse(SwapService.saleExceeds(200L, maxSompi = null, heldSompi = null))
        assertFalse(SwapService.saleExceeds(null, maxSompi = 100L, heldSompi = 200L))
        // an emptied address: any amount is too much
        assertTrue(SwapService.saleExceeds(1L, maxSompi = 0L, heldSompi = 0L))
    }

    @Test
    fun `K sends a deposit once, only from the address it was sold from`() {
        assertEquals(10_050_000_000L, SwapService.depositSendSompi(sale(), picked, isOffered = true))
        assertEquals(10_050_000_000L, SwapService.depositSendSompi(sale(status = "Waiting"), picked, isOffered = true))
        // where K offers no ChangeNOW, an old unpaid sale isn't payable from K (iOS 75f61141, audit 2026-12-20 M3)
        assertNull(SwapService.depositSendSompi(sale(), picked, isOffered = false))
        // paid from another wallet (or K restarted since): no send
        assertNull(SwapService.depositSendSompi(sale(), null, isOffered = true))
        // already sent, or its answer was lost (an empty txid counts as sent)
        assertNull(SwapService.depositSendSompi(sale(sent = "dep1"), picked, isOffered = true))
        assertNull(SwapService.depositSendSompi(sale(sent = ""), picked, isOffered = true))
        // ChangeNOW has seen a deposit, or it's over
        assertNull(SwapService.depositSendSompi(sale(status = "confirming"), picked, isOffered = true))
        assertNull(SwapService.depositSendSompi(sale(status = "expired"), picked, isOffered = true))
        // not Kaspa, or an amount that doesn't read
        assertNull(SwapService.depositSendSompi(sale(fromTicker = "btc"), picked, isOffered = true))
        assertNull(SwapService.depositSendSompi(sale(amount = "?"), picked, isOffered = true))
        assertNull(SwapService.depositSendSompi(sale(amount = "0"), picked, isOffered = true))
    }

    @Test
    fun `a sale paid from another wallet is refunded to the Chatting Address`() {
        assertEquals("kaspa:chat", SwapService.saleRefundAddress(SwapCoin.KAS, null, "kaspa:chat", soldFromIsOwn = false))
    }

    @Test
    fun `ChangeNOW's minimum is read from its refusal`() {
        val body = """{"error":"deposit_too_small","message":"Out of min amount","payload":{"range":{"minAmount":8.59,"maxAmount":null}}}"""
        assertEquals(8.59, SwapService.depositMinimum(body)!!, 0.0)
        assertNull(SwapService.depositMinimum("""{"error":"pair_is_inactive","payload":{"range":{"minAmount":8.59}}}"""))
        assertNull(SwapService.depositMinimum("""{"error":"deposit_too_small","payload":{"range":{"minAmount":0}}}"""))
        assertNull(SwapService.depositMinimum("""{"error":"deposit_too_small","payload":null}"""))
        assertNull(SwapService.depositMinimum("""{"error":"deposit_too_small","payl"""))
        assertNull(SwapService.depositMinimum("[]"))
        assertNull(SwapService.depositMinimum(""))
    }

    @Test
    fun `the From list has only addresses holding Kaspa, hidden and quantum ones too`() {
        data class E(val hidden: Boolean, val quantum: Boolean, val kas: Long)
        val list = listOf(E(false, false, 0), E(false, false, 5), E(true, false, 5), E(true, false, 0), E(false, true, 5), E(false, true, 0))
        val shown = ownAddressListShown(list, false, { it.hidden }, { it.quantum }, { it.kas }, onlyFunded = true)
        assertEquals(listOf(list[1], list[2], list[4]), shown)
    }
}
