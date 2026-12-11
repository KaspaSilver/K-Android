package com.kachat.app.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68 `sweepGroupCatchUpIsDue` (audit 2026-12-10 M9) and the sweep's group backstop interval. */
class GroupSweepCatchUp1c54bTest {
    private val now = 100_000_000L

    @Test
    fun `three minutes while traffic arrives live, one minute while not`() {
        assertEquals(180_000L, sweepGroupCatchUpIntervalMs(liveDeliveryActive = true))
        assertEquals(60_000L, sweepGroupCatchUpIntervalMs(liveDeliveryActive = false))
    }

    @Test
    fun `the turn comes at the interval, with two seconds of slack`() {
        assertTrue(sweepGroupCatchUpTurnCame(null, 180_000L, now))
        assertTrue(sweepGroupCatchUpTurnCame(now - 178_000L, 180_000L, now))
        assertFalse(sweepGroupCatchUpTurnCame(now - 177_000L, 180_000L, now))
    }

    @Test
    fun `skipped while the live pass completed within the interval`() {
        assertFalse(sweepGroupCatchUpIsDue(now - 60_000L, null, 180_000L, pushCoversGroups = false, nowMs = now))
        assertTrue(sweepGroupCatchUpIsDue(now - 181_000L, null, 180_000L, pushCoversGroups = false, nowMs = now))
        assertTrue(sweepGroupCatchUpIsDue(null, null, 180_000L, pushCoversGroups = false, nowMs = now))
    }

    @Test
    fun `with push covering groups, not within five minutes of the last catch-up`() {
        assertFalse(sweepGroupCatchUpIsDue(null, now - 200_000L, 180_000L, pushCoversGroups = true, nowMs = now))
        assertTrue(sweepGroupCatchUpIsDue(null, now - 296_000L, 180_000L, pushCoversGroups = true, nowMs = now))
        assertTrue(sweepGroupCatchUpIsDue(null, now - 200_000L, 180_000L, pushCoversGroups = false, nowMs = now))
    }
}
