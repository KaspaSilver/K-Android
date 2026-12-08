package com.kachat.app.services

import com.kachat.app.repository.ChatRepository
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner 2026-12-08: a pushed message and a gift's Kaspa show on their own, read again over the next seconds. */
class SettlingRefreshTest {
    @Test
    fun aPushedMessageIsReadAgainWithinAMinute() {
        val waits = ChatRepository.PUSHED_FOLLOW_UP_MS
        assertArrayEquals(longArrayOf(3_000L, 5_000L, 10_000L, 20_000L), waits)
        assertTrue(waits.first() <= 5_000L)
        assertTrue(waits.sum() < 60_000L)
    }

    @Test
    fun ownActivityIsSaidAgainOverHalfAMinute() {
        val waits = AddressActivityNotifier.SETTLING_REPEATS_MS
        assertTrue(waits.first() <= 2_000L)
        assertTrue(waits.sum() in 20_000L..40_000L)
    }
}
