package com.kachat.app.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A group's read marker by block time, and late arrivals under it (iOS 46bde0ad, audit 2026-12-01-3 C2). */
class GroupLateUnreadTest {

    private val marker = 1_000_000_000L

    private fun late(
        blockTime: Long,
        markerMs: Long? = marker,
        isOutgoing: Boolean = false,
        isViewing: Boolean = false,
        isBackfill: Boolean = false,
    ) = GroupLateUnread.isLate(blockTime, markerMs, isOutgoing, isViewing, isBackfill)

    @Test
    fun `a message just under the marker is late`() {
        assertTrue(late(marker))
        assertTrue(late(marker - 60_000))
        assertTrue(late(marker - GroupLateUnread.WINDOW_MS + 1))
    }

    @Test
    fun `newer than the marker counts anyway, so it is not noted`() {
        assertFalse(late(marker + 1))
    }

    @Test
    fun `older than the window is history paged in`() {
        assertFalse(late(marker - GroupLateUnread.WINDOW_MS))
        assertFalse(late(marker - 60 * 60_000))
    }

    @Test
    fun `never with no marker, your own, the group on screen, or backfill`() {
        assertFalse(late(marker, markerMs = null))
        assertFalse(late(marker, isOutgoing = true))
        assertFalse(late(marker, isViewing = true))
        assertFalse(late(marker, isBackfill = true))
    }

    @Test
    fun `the held set stops at its cap and keeps no duplicates`() {
        val one = GroupLateUnread.added(emptySet(), "a")
        assertEquals(setOf("a"), one)
        assertEquals(one, GroupLateUnread.added(one, "a"))
        val full = (1..GroupLateUnread.CAP_PER_GROUP).map { "t$it" }.toSet()
        assertEquals(full, GroupLateUnread.added(full, "new"))
    }

    @Test
    fun `reading puts the marker at the newest incoming block time, not the clock`() {
        val now = marker + 5 * 60_000
        assertEquals(marker, GroupLateUnread.readMarker(previousMs = null, newestIncomingMs = marker, nowMs = now))
    }

    @Test
    fun `with nothing stored the marker is now`() {
        assertEquals(42L, GroupLateUnread.readMarker(previousMs = null, newestIncomingMs = null, nowMs = 42L))
        assertEquals(42L, GroupLateUnread.readMarker(previousMs = null, newestIncomingMs = 0L, nowMs = 42L))
    }

    @Test
    fun `the marker never goes backward`() {
        assertEquals(marker + 10, GroupLateUnread.readMarker(previousMs = marker + 10, newestIncomingMs = marker, nowMs = marker))
        assertEquals(marker + 20, GroupLateUnread.readMarker(previousMs = marker + 10, newestIncomingMs = marker + 20, nowMs = marker))
    }
}
