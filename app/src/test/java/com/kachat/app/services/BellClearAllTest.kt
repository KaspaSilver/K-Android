package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Profile's bell: Clear All and swipe to delete (iOS a0271930). */
class BellClearAllTest {

    // MARK: - hidden by id

    @Test
    fun `a deleted KaPost row stays out by id whatever its time`() {
        val dismissed = setOf("n1")
        assertTrue(KaPostsUnseenStore.isRemoved("n1", timestampMs = 5_000L, dismissedIds = dismissed, clearedThrough = 0L))
        assertFalse(KaPostsUnseenStore.isRemoved("n2", timestampMs = 5_000L, dismissedIds = dismissed, clearedThrough = 0L))
    }

    @Test
    fun `record refuses a wallet row the person removed`() {
        val removed = setOf("wallet-abc", GlobalNotificationCenterStore.mentionId("TX1"))
        assertTrue(GlobalNotificationCenterStore.isRefused("wallet-abc", removed))
        assertTrue(GlobalNotificationCenterStore.isRefused(GlobalNotificationCenterStore.mentionId("tx1"), removed))
        assertFalse(GlobalNotificationCenterStore.isRefused("wallet-new", removed))
    }

    @Test
    fun `removed ids are remembered oldest first, without repeats, newest 1000 kept`() {
        val list = listOf("a", "b")
        assertEquals(listOf("a", "b", "c"), KaPostsUnseenStore.rememberCapped(list, listOf("b", "c", "c"), 1000))
        // nothing new: the same list back, so nothing is written
        assertSame(list, KaPostsUnseenStore.rememberCapped(list, listOf("a"), 1000))
        val full = (1..1000).map { "id$it" }
        val after = KaPostsUnseenStore.rememberCapped(full, listOf("new1", "new2"), KaPostsUnseenStore.MAX_REMEMBERED)
        assertEquals(1000, after.size)
        assertEquals("id3", after.first())
        assertEquals("new2", after.last())
    }

    // MARK: - cleared-through time

    @Test
    fun `Clear All hides everything up to its time and nothing newer`() {
        val through = 10_000L
        assertTrue(KaPostsUnseenStore.isRemoved("old", 9_999L, emptySet(), through))
        assertTrue(KaPostsUnseenStore.isRemoved("edge", 10_000L, emptySet(), through))
        assertFalse(KaPostsUnseenStore.isRemoved("new", 10_001L, emptySet(), through))
    }

    // MARK: - paging stops at the cleared point

    @Test
    fun `paging stops once a page reaches what Clear All hid`() {
        // nothing loaded yet: the first page is always fetched
        assertFalse(KaPostsUnseenStore.reachedCleared(Long.MAX_VALUE, 10_000L))
        // the page is all newer than the clear: older pages may still show rows
        assertFalse(KaPostsUnseenStore.reachedCleared(10_001L, 10_000L))
        // the page reached the clear: nothing older can show
        assertTrue(KaPostsUnseenStore.reachedCleared(10_000L, 10_000L))
        assertTrue(KaPostsUnseenStore.reachedCleared(3_000L, 10_000L))
    }

    @Test
    fun `never cleared, paging runs to the end`() {
        assertFalse(KaPostsUnseenStore.reachedCleared(1L, 0L))
    }
}
