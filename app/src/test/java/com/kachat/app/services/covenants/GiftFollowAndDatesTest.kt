package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An opened gift or invite reaches Message & Gift Requests (reads again while the history catches up), its note drawn as a
 * payment card, never dated 1969 (iOS 68c27b0d).
 */
class GiftFollowAndDatesTest {
    private val now = 1_796_000_000_000L

    @Test
    fun `a missing block time is now, never 1969`() {
        assertEquals(now, GiftRequestChat.datedOrNow(0L, now))
        assertEquals(now, GiftRequestChat.datedOrNow(-1L, now))
        // seconds read as ms, or anything before K existed: missing
        assertEquals(now, GiftRequestChat.datedOrNow(1_700_000_000L, now))
        assertEquals(now, GiftRequestChat.datedOrNow(GiftRequestChat.EPOCH_FLOOR_MS, now))
    }

    @Test
    fun `a known time stays`() {
        val at = 1_780_000_000_000L
        assertEquals(at, GiftRequestChat.datedOrNow(at, now))
        assertEquals(GiftRequestChat.EPOCH_FLOOR_MS + 1, GiftRequestChat.datedOrNow(GiftRequestChat.EPOCH_FLOOR_MS + 1, now))
    }

    @Test
    fun `the floor is the iPhone's, 2010-01-01 UTC`() {
        assertEquals(1_262_304_000L * 1000, GiftRequestChat.EPOCH_FLOOR_MS)
    }

    @Test
    fun `the follow reads now, then again over the next minutes`() {
        val waits = GiftLinkWatchRules.FOLLOW_WAITS_S
        assertEquals(listOf(0L, 4L, 10L, 20L, 40L, 75L, 150L, 300L), waits)
        // each wait after the last read, about ten minutes in all
        assertEquals(599L, waits.sum())
    }

    @Test
    fun `a gift seen gone with no spend yet is followed once, only a funded one`() {
        assertTrue(GiftLinkWatchRules.followsGone(held = false, funded = true, followedBefore = false))
        assertFalse(GiftLinkWatchRules.followsGone(held = false, funded = true, followedBefore = true))
        // still holding Kaspa: not gone
        assertFalse(GiftLinkWatchRules.followsGone(held = true, funded = true, followedBefore = false))
        // never sent out (no txid known): nothing left it
        assertFalse(GiftLinkWatchRules.followsGone(held = false, funded = false, followedBefore = false))
    }

    @Test
    fun `a gift note splits into what happened and the amount`() {
        assertEquals("Opened your gift" to "1 KAS", GiftRequestChat.noteSplit("Opened your gift: 1 KAS", "KAS"))
        assertEquals("Sent you a gift" to "5.5 TKAS", GiftRequestChat.noteSplit("Sent you a gift: 5.5 TKAS", "TKAS"))
        // the full-width colon of Chinese and Japanese
        assertEquals("打开了你的礼物" to "1 KAS", GiftRequestChat.noteSplit("打开了你的礼物：1 KAS", "KAS"))
        // the last colon
        assertEquals("a: b" to "2 KAS", GiftRequestChat.noteSplit("a: b: 2 KAS", "KAS"))
    }

    @Test
    fun `a note without an amount stays whole`() {
        assertNull(GiftRequestChat.noteSplit("Invited you to K.", "KAS"))
        assertNull(GiftRequestChat.noteSplit("Opened your gift.", "KAS"))
        assertNull(GiftRequestChat.noteSplit("Note: no amount", "KAS"))
        assertNull(GiftRequestChat.noteSplit(": 1 KAS", "KAS"))
    }
}
