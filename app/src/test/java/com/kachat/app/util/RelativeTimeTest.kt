package com.kachat.app.util

import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Test

/** How long ago, counted as iOS's `.relative(presentation: .named)` counts it. */
class RelativeTimeTest {
    private val zone = ZoneId.of("America/New_York")
    /** Monday 28 December 2026, 11:34:40. */
    private val now = ZonedDateTime.of(2026, 12, 28, 11, 34, 40, 0, zone)

    private fun ago(then: ZonedDateTime) = RelativeTime.ago(then, now, DayOfWeek.SUNDAY).let { it.count to it.unit }

    @Test fun `just now and a moment ahead read as now`() {
        assertEquals(0L to ChronoUnit.SECONDS, ago(now))
        assertEquals(0L to ChronoUnit.SECONDS, ago(now.plusMinutes(3)))
    }

    @Test fun `seconds, minutes and hours count the ones crossed`() {
        assertEquals(20L to ChronoUnit.SECONDS, ago(now.minusSeconds(20)))
        assertEquals(1L to ChronoUnit.MINUTES, ago(now.minusSeconds(80).plusSeconds(20)))
        // 2 h 44 min back, three clock hours crossed
        assertEquals(3L to ChronoUnit.HOURS, ago(now.withHour(8).withMinute(50)))
        assertEquals(2L to ChronoUnit.HOURS, ago(now.withHour(9).withMinute(5)))
    }

    @Test fun `days and weeks are the calendar's`() {
        assertEquals(1L to ChronoUnit.DAYS, ago(now.minusDays(1)))
        // 1 day and 20 hours back is the day before yesterday
        assertEquals(2L to ChronoUnit.DAYS, ago(now.minusDays(2).withHour(15)))
        // Sunday 20 December: last week (it began that day)
        assertEquals(1L to ChronoUnit.WEEKS, ago(now.minusDays(8)))
    }

    @Test fun `months and years`() {
        assertEquals(1L to ChronoUnit.MONTHS, ago(ZonedDateTime.of(2026, 11, 20, 9, 0, 0, 0, zone)))
        assertEquals(1L to ChronoUnit.YEARS, ago(ZonedDateTime.of(2025, 6, 1, 9, 0, 0, 0, zone)))
    }
}
