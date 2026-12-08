package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7612c310 `delaysBehind`, audit 2026-12-08-6 L15: a room voice note's deferred parts go in order. */
class DeferredPartDelaysTest {
    @Test
    fun laterPartsGoAfterTheFirstsLongestWaitInOrder() {
        // the first part's first try: at most 1 s + 35 %
        val delays = DeferredPartDelays.behind(1, listOf(1_300L, 1_100L, 1_200L))
        assertEquals(listOf(1_950L, 2_550L, 3_150L), delays)
    }

    @Test
    fun aLongerOwnWaitIsKeptAndStillInOrder() {
        val delays = DeferredPartDelays.behind(1, listOf(5_000L, 1_000L))
        assertEquals(5_600L, delays[0])
        assertEquals(6_200L, delays[1])
    }

    @Test
    fun theFirstsBackoffIsCappedAtAMinute() {
        val delays = DeferredPartDelays.behind(20, listOf(0L))
        assertEquals(81_000L + DeferredPartDelays.GAP_MS, delays[0])
        assertTrue(DeferredPartDelays.behind(0, listOf(0L))[0] > 0L)
    }
}
