package com.kachat.app.viewmodels

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner 2026-12-08: the flipped chart is kept for the process, read again after ten minutes. */
class AlternateChartCacheTest {
    @Test
    fun aSeriesIsFreshForTenMinutes() {
        val key = "test-${System.nanoTime()}|btc|90"
        assertFalse(AlternateChartCache.isFresh(key))
        AlternateChartCache.history[key] = listOf(1L to 2.0)
        val now = System.currentTimeMillis()
        assertTrue(AlternateChartCache.isFresh(key, now))
        assertFalse(AlternateChartCache.isFresh(key, now + AlternateChartCache.FRESH_MS + 1))
        assertEquals(listOf(1L to 2.0), AlternateChartCache.history[key])
    }
}
