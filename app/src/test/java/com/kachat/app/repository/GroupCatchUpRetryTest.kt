package com.kachat.app.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Group catch-ups that couldn't read everything, and people taken out but not told (iOS e0b9b90f, audit 2027-01-02 M6, L13). */
class GroupCatchUpRetryTest {
    private val now = 1_800_000_000_000L

    @Test
    fun `a minute on, then twice as long, a quarter of an hour at most`() {
        assertEquals(listOf(60_000L, 120_000L, 240_000L, 480_000L, 900_000L, 900_000L), (1..6).map { incompleteCatchUpRetryMs(it) })
        assertEquals(900_000L, incompleteCatchUpRetryMs(1_000))
    }

    @Test
    fun `one that failed runs again whatever the live pass says`() {
        fun due(ago: Long, failures: Int) =
            sweepGroupCatchUpIsDue(now - 1_000L, now - ago, 180_000L, pushCoversGroups = true, nowMs = now, failuresInARow = failures)
        assertFalse(due(61_000L, 0))
        assertTrue(due(61_000L, 1))
        assertFalse(due(30_000L, 1))
        assertFalse(due(61_000L, 2))
    }

    @Test
    fun `failures in a row are counted once a catch-up, and each account's own`() {
        val failures = GroupCatchUpFailures()
        assertEquals(0, failures.inARow("a"))
        repeat(2) {
            failures.begin("a"); failures.failed("a"); failures.failed("a"); failures.finished("a")
        }
        assertEquals(2, failures.inARow("a"))
        assertEquals(0, failures.inARow("b"))
        assertEquals(0, failures.inARow(null))
        failures.begin("a"); failures.finished("a")
        assertEquals(0, failures.inARow("a"))
        failures.begin("a"); failures.failed("a")
        assertEquals("starts over", 1, failures.inARow("a"))
        failures.begin("b")
        assertEquals(0, failures.inARow("a"))
    }

    @Test
    fun `whoever was taken out is told for a week, not once they're back`() {
        val week = 7L * 24 * 60 * 60_000L
        assertEquals(OwedRemovalStep.SEND, owedRemovalStep(false, now - week, now))
        assertEquals(OwedRemovalStep.SETTLED, owedRemovalStep(false, now - week - 1, now))
        assertEquals(OwedRemovalStep.SETTLED, owedRemovalStep(true, now, now))
    }
}
