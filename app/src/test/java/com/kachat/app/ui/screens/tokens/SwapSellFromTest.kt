package com.kachat.app.ui.screens.tokens

import com.kachat.app.models.SwapCoin
import com.kachat.app.services.ChangeNowApiClient
import com.kachat.app.services.SwapService
import com.kachat.app.services.WalletManager
import com.kachat.app.models.SwapAddress
import com.kachat.app.ui.screens.RecentAddressListLoad
import com.kachat.app.ui.screens.SendSource
import com.kachat.app.ui.screens.ownAddressListShown
import com.kachat.app.ui.screens.sendSourceMatchesAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 09c9e601: funded quantum addresses in choosers, and audit 2026-11-28 L6 / L7 / L12 (Buy
 *  kUSDT's address step left with Trestly, iOS cf8b57dd). */
class SwapSellFromTest {
    private val q = WalletManager.QUANTUM_INDEX_BASE


    @Test
    fun `a Kaspa sale refunds to the regular address sold from, else the Chatting Address`() {
        assertEquals("kaspa:a1", SwapService.saleRefundAddress(SwapCoin.KAS, SwapAddress("#2", "kaspa:a1", 1), "kaspa:chat"))
        assertEquals("kaspa:chat", SwapService.saleRefundAddress(SwapCoin.KAS, SwapAddress("Q", "kaspa:q0", q), "kaspa:chat"))
        assertEquals("kaspa:chat", SwapService.saleRefundAddress(SwapCoin.KAS, null, "kaspa:chat"))
        assertNull(SwapService.saleRefundAddress(SwapCoin.USDC_POLYGON, SwapAddress("#2", "kaspa:a1", 1), "kaspa:chat"))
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

}
