package com.kachat.app.repository

import com.kachat.app.models.FeaturedBroadcastChannels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS a512e744: room messages are kept for good, and older ones page in from the indexer. */
class RoomHistoryTest {
    @Test
    fun `the next page asks from the oldest millisecond again, unless it made no progress`() {
        assertEquals(501L, RoomHistory.nextBefore(pageOldest = 500L, before = 1_000L))
        // a page that is all one millisecond steps past it
        assertEquals(500L, RoomHistory.nextBefore(pageOldest = 500L, before = 501L))
        assertNull(RoomHistory.nextBefore(pageOldest = null, before = 501L))
    }

    @Test
    fun `pages until the window is full with no gap behind the indexer's edge`() {
        // fewer rows than wanted
        assertTrue(RoomHistory.needsPage(oldestInWindow = null, before = 1_000L))
        // enough rows, but some are older than the edge: a gap between
        assertTrue(RoomHistory.needsPage(oldestInWindow = 200L, before = 1_000L))
        assertFalse(RoomHistory.needsPage(oldestInWindow = 1_000L, before = 1_000L))
        assertFalse(RoomHistory.needsPage(oldestInWindow = 5_000L, before = 1_000L))
        // the edge is the last page's oldest row plus one: a window ending exactly on it is full
        assertFalse(RoomHistory.needsPage(oldestInWindow = 999L, before = 1_000L))
        assertTrue(RoomHistory.needsPage(oldestInWindow = 998L, before = 1_000L))
    }

    /** iOS 345a03c3, audit 2026-12-03 L14. */
    @Test
    fun `rows from before a gap stay out of sight until it is filled`() {
        // the edge is the last page's oldest row plus one, so that row itself shows
        assertTrue(RoomHistory.isPastGap(blockTime = 1_000L, edge = 1_000L))
        assertTrue(RoomHistory.isPastGap(blockTime = 999L, edge = 1_000L))
        assertFalse(RoomHistory.isPastGap(blockTime = 998L, edge = 1_000L))
        // nothing older on the indexer, or none known: everything shows
        assertTrue(RoomHistory.isPastGap(blockTime = 1L, edge = null))
        // a message the Chats search found opened the room that far back (iOS 03fbc59c)
        assertTrue(RoomHistory.isPastGap(blockTime = 500L, edge = 1_000L, foundFloor = 500L))
        assertFalse(RoomHistory.isPastGap(blockTime = 499L, edge = 1_000L, foundFloor = 500L))
        assertTrue(RoomHistory.isPastGap(blockTime = 999L, edge = 1_000L, foundFloor = 5_000L))
    }

    @Test
    fun `the edge only moves back, until the room's first message`() {
        val cursors = RoomHistory.Cursors()
        assertNull(cursors.before("kaspa"))
        cursors.note("kaspa", hasMore = true, oldest = 1_000L)
        assertEquals(1_000L, cursors.before("Kaspa"))
        // a backfill repeated over a recent gap stops far above it: the edge stays
        cursors.note("kaspa", hasMore = true, oldest = 9_000L)
        assertEquals(1_000L, cursors.before("kaspa"))
        cursors.note("kaspa", hasMore = true, oldest = 400L)
        assertEquals(400L, cursors.before("kaspa"))
        cursors.note("kaspa", hasMore = false, oldest = 100L)
        assertNull(cursors.before("kaspa"))
        // the start was reached: a later repeat doesn't open it again
        cursors.note("kaspa", hasMore = true, oldest = 9_000L)
        assertNull(cursors.before("kaspa"))
        // deleted and joined again: it pages in from nothing
        cursors.forget("kaspa")
        cursors.note("kaspa", hasMore = true, oldest = 9_000L)
        assertEquals(9_000L, cursors.before("kaspa"))
        cursors.clear()
        assertTrue(cursors.cursors.value.isEmpty())
    }

    @Test
    fun `only the machinery rooms are pruned, and they never page older history`() {
        assertTrue(FeaturedBroadcastChannels.SERVICE_CHANNELS.all { it in RoomHistory.PRUNED_ROOMS })
        assertTrue(FeaturedBroadcastChannels.HIDDEN_INDEXER_ROOMS.all { it in RoomHistory.PRUNED_ROOMS })
        assertTrue(FeaturedBroadcastChannels.BUILT_IN_CURATED_NAMES.none { it in RoomHistory.PRUNED_ROOMS })
        val cursors = RoomHistory.Cursors()
        val arena = FeaturedBroadcastChannels.SERVICE_CHANNELS.first()
        cursors.note(arena, hasMore = true, oldest = 1_000L)
        assertNull(cursors.before(arena))
    }
}
