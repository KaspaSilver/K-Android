package com.kachat.app.ui.screens.covenants

import com.kachat.app.services.covenants.KaspaGift
import com.kachat.app.services.covenants.WaitingPeriod
import com.kachat.app.ui.screens.covenants.CovenantTime.Span
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.TimeZone

/** What the screens of Gifts and Covenants work out themselves (iOS bbb15042). */
class CovenantTimeTest {
    private val hour = CovenantTime.HOUR_MS
    private val day = CovenantTime.DAY_MS

    @Test
    fun `a gift's lifetimes read as minutes, an hour, days, a week and a month`() {
        assertEquals(
            listOf(Span.MINUTE to 5L, Span.MINUTE to 15L, Span.MINUTE to 30L, Span.HOUR to 1L, Span.DAY to 1L, Span.DAY to 3L, Span.WEEK to 1L, Span.MONTH to 1L),
            KaspaGift.LIFETIMES_MS.map { CovenantTime.ofGift(it) },
        )
    }

    @Test
    fun `a rule's waits read in one unit each`() {
        assertEquals(
            listOf(Span.MINUTE to 10L, Span.HOUR to 1L, Span.HOUR to 12L, Span.DAY to 1L, Span.DAY to 3L, Span.WEEK to 1L),
            WaitingPeriod.CHOICES.map { CovenantTime.ofWait(it) },
        )
    }

    @Test
    fun `what's left is in two units at most, a minute at least`() {
        assertNull(CovenantTime.left(0L))
        assertNull(CovenantTime.left(-5L))
        assertEquals(listOf(Span.MINUTE to 1L), CovenantTime.left(1L))
        assertEquals(listOf(Span.MINUTE to 59L), CovenantTime.left(hour - 1L))
        assertEquals(listOf(Span.HOUR to 23L, Span.MINUTE to 12L), CovenantTime.left(23 * hour + 12 * 60_000L + 5L))
        assertEquals(listOf(Span.HOUR to 2L), CovenantTime.left(2 * hour))
        assertEquals(listOf(Span.DAY to 1L, Span.HOUR to 4L), CovenantTime.left(day + 4 * hour + 60_000L))
        assertEquals(listOf(Span.DAY to 3L), CovenantTime.left(3 * day))
    }

    @Test
    fun `an English rule is a 10 Minute Wait`() {
        assertEquals("10 Minute", CovenantTime.nameOf("10 Minutes", isEnglish = true))
        assertEquals("1 Day", CovenantTime.nameOf("1 Day", isEnglish = true))
        assertEquals("3 jours", CovenantTime.nameOf("3 jours", isEnglish = false))
        assertEquals("10 Minutes", CovenantTime.capitalized("10 minutes"))
    }

    @Test
    fun `a gift's time counts from now, and a moment picked is the one, unless it's all but here`() {
        val now = 1_800_000_000_000L
        assertEquals(now + 7 * day, CovenantTime.giftUntil(7 * day, dayMs = 0L, now = now))
        assertEquals(now + 20 * day, CovenantTime.giftUntil(null, dayMs = now + 20 * day, now = now))
        assertEquals(now + 900_000L, CovenantTime.giftUntil(null, dayMs = now + 900_000L, now = now))
        // five minutes away at least: 1_800_000_000_000 is a whole hour
        assertEquals(now + 900_000L, CovenantTime.giftUntil(null, dayMs = now - day, now = now))
        assertEquals(now + 900_000L, CovenantTime.giftUntil(null, dayMs = now + 150_000L, now = now))
        assertEquals(now + 900_000L, CovenantTime.earliestGiftDay(now + 600_000L))
        assertEquals(now + 1_800_000L, CovenantTime.earliestGiftDay(now + 600_001L))
        assertEquals(true, CovenantTime.isNearlyOver(now + 149_999L, now))
        assertEquals(false, CovenantTime.isNearlyOver(now + 150_000L, now))
        assertEquals(now + KaspaGift.LONGEST_MS, CovenantTime.giftUntil(null, dayMs = now + 2 * KaspaGift.LONGEST_MS, now = now))
    }

    @Test
    fun `the calendar's day has its quarters of an hour`() {
        val zone = TimeZone.getTimeZone("America/New_York")
        // 2027-01-15, 3:00 in New York
        val now = 1_800_000_000_000L
        val today = CovenantTime.utcDay(now, zone)
        assertEquals(1_799_971_200_000L, today)
        val earliest = CovenantTime.earliestGiftDay(now)
        val latest = now + KaspaGift.LONGEST_MS
        val quarters = CovenantTime.quarters(today, zone, earliest, latest)
        assertEquals(now + 900_000L, quarters.first())
        // until midnight, 21 hours on
        assertEquals(now + 21 * hour - 900_000L, quarters.last())
        val tomorrow = CovenantTime.quarters(today + day, zone, earliest, latest)
        assertEquals(96, tomorrow.size)
        assertEquals(now + day, CovenantTime.sameTime(now, tomorrow, zone))
        // 1:00, back on today: the nearest there is
        assertEquals(quarters.first(), CovenantTime.sameTime(tomorrow[4], quarters, zone))
        assertNull(CovenantTime.sameTime(now, emptyList(), zone))
        // clocks go forward: an hour less of it
        assertEquals(92, CovenantTime.quarters(1_804_982_400_000L, zone, earliest, latest).size)
        assertEquals(emptyList<Long>(), CovenantTime.quarters(today - day, zone, earliest, latest))
    }

    @Test
    fun `a gift's Max leaves enough for its note, when there's enough to leave`() {
        val reserve = KaspaGift.MESSAGE_RESERVE_SOMPI + 1_000_000L
        assertEquals(10_000_000_000L - reserve, CovenantTime.giftMax(10_000_000_000L, fromChatting = true, cappedAtInputLimit = false))
        assertEquals(10_000_000_000L, CovenantTime.giftMax(10_000_000_000L, fromChatting = false, cappedAtInputLimit = false))
        assertEquals(10_000_000_000L, CovenantTime.giftMax(10_000_000_000L, fromChatting = true, cappedAtInputLimit = true))
        val least = reserve + KaspaGift.MINIMUM_SOMPI
        assertEquals(KaspaGift.MINIMUM_SOMPI, CovenantTime.giftMax(least, fromChatting = true, cappedAtInputLimit = false))
        assertEquals(least - 1L, CovenantTime.giftMax(least - 1L, fromChatting = true, cappedAtInputLimit = false))
    }
}
