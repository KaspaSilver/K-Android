package com.kachat.app.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** History lands read and silent, by its own account's start (iOS 345a03c3 `historyFloorMs`). */
class LiveBaselinesTest {

    @Test
    fun `nothing is new before the account's start is known`() {
        val baselines = LiveBaselines()
        assertFalse(baselines.isKnown("a"))
        assertTrue(baselines.isHistory(Long.MAX_VALUE - 1, "a"))
    }

    @Test
    fun `each account is judged by its own start`() {
        val baselines = LiveBaselines()
        baselines.set("a", 1_000L)
        // another account signs in while a's sync is still running
        baselines.set("b", 5_000L)
        assertFalse(baselines.isHistory(2_000L, "a"))
        assertTrue(baselines.isHistory(2_000L, "b"))
        assertTrue(baselines.isHistory(999L, "a"))
        assertFalse(baselines.isHistory(1_000L, "a"))
    }

    @Test
    fun `an unknown time is history, and a removed account starts over`() {
        val baselines = LiveBaselines()
        baselines.set("a", 1_000L)
        assertTrue(baselines.isHistory(null, "a"))
        baselines.forget("a")
        assertTrue(baselines.isHistory(2_000L, "a"))
    }
}
