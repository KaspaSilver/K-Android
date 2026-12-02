package com.kachat.app.services.tokens

import com.kachat.app.services.GlobalNotificationCenterStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 46bde0ad: a maybe-sent trade in its own account's bell (audit 2026-12-01-3 W4), and card
 *  orders kept as what they were made as (audit 2026-12-01-2 L7). */
class TrestlyBellAndOrders46Test {

    private fun entry(id: String, at: Long = 1L) =
        GlobalNotificationCenterStore.Entry(id, "token", "t", "b", at, WalletToken.KUSDT.id, recordedAtMs = at)

    @Test
    fun `a maybe-sent trade's text says what was traded over what to check`() {
        assertEquals("Check the address.", TrestlyTrade.maybeSentBody("", "Check the address."))
        assertEquals("10 KAS → 0.26 kUSDT\nCheck the address.", TrestlyTrade.maybeSentBody("10 KAS → 0.26 kUSDT", "Check the address."))
    }

    @Test
    fun `another account's saved feed gets the row first, once, capped`() {
        val stored = listOf(entry("a"), entry("b"))
        val added = TrestlyTrade.withSavedBellEntry(stored, entry("new", 5L))
        assertNotNull(added)
        assertEquals(listOf("new", "a", "b"), added!!.map { it.id })
        // already there: nothing written
        assertNull(TrestlyTrade.withSavedBellEntry(stored, entry("a", 9L)))
        // capped as the bell caps it, the oldest going
        val full = (1..TrestlyTrade.BELL_MAX_ENTRIES).map { entry("e$it") }
        val capped = TrestlyTrade.withSavedBellEntry(full, entry("new"))!!
        assertEquals(TrestlyTrade.BELL_MAX_ENTRIES, capped.size)
        assertEquals("new", capped.first().id)
        assertFalse(capped.any { it.id == "e${TrestlyTrade.BELL_MAX_ENTRIES}" })
    }

    @Test
    fun `an order saved before kUSDT-only was kept reads as Buy Kaspa`() {
        val old = """{"session":"s1","address":"kaspa:a","label":"Address #1","spendingIndex":1,"startedAtMs":0,"stage":"ARRIVED","paidSeen":true}"""
        val buy = CardBuyTracker.decode(old)
        assertNotNull(buy)
        assertFalse(buy!!.isKusdtOnly)
        val kept = CardBuyTracker.decode(CardBuyTracker.encode(buy.copy(kusdtOnly = true)))
        assertTrue(kept!!.isKusdtOnly)
    }
}
