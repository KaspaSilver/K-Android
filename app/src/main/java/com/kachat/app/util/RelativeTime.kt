package com.kachat.app.util

import android.icu.text.RelativeDateTimeFormatter
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * How long ago something was, as iOS's `Date.RelativeFormatStyle(presentation: .named)` writes it: "3 hours ago",
 * "yesterday", "last week", "now". In the app's language, from the same CLDR words.
 */
object RelativeTime {
    /** How many of which unit back. */
    data class Ago(val count: Long, val unit: ChronoUnit)

    /**
     * The largest whole unit since [then], counted from the end of the one [now] is in, as iOS counts it: at 11:34, 8:50 is
     * 3 hours ago, not 2, and Monday is 2 days ago on Wednesday whatever the time.
     */
    fun ago(then: ZonedDateTime, now: ZonedDateTime, firstDayOfWeek: DayOfWeek): Ago {
        val unit = UNITS.firstOrNull { it.between(then, now) > 0 } ?: return Ago(0, ChronoUnit.SECONDS)
        val end = when (unit) {
            ChronoUnit.YEARS -> now.truncatedTo(ChronoUnit.DAYS).withDayOfYear(1).plusYears(1)
            ChronoUnit.MONTHS -> now.truncatedTo(ChronoUnit.DAYS).withDayOfMonth(1).plusMonths(1)
            ChronoUnit.WEEKS -> now.truncatedTo(ChronoUnit.DAYS).with(TemporalAdjusters.previousOrSame(firstDayOfWeek)).plusWeeks(1)
            ChronoUnit.SECONDS -> now
            else -> now.truncatedTo(unit).plus(1, unit)
        }
        return Ago(unit.between(then, end).coerceAtLeast(1), unit)
    }

    fun text(timestampMs: Long, nowMs: Long = System.currentTimeMillis()): String {
        val locale = AppText.locale
        val zone = ZoneId.systemDefault()
        val ago = ago(
            Instant.ofEpochMilli(timestampMs).atZone(zone), Instant.ofEpochMilli(nowMs).atZone(zone),
            java.time.temporal.WeekFields.of(locale).firstDayOfWeek,
        )
        val formatter = RelativeDateTimeFormatter.getInstance(
            android.icu.util.ULocale.forLocale(locale), null,
            RelativeDateTimeFormatter.Style.LONG, android.icu.text.DisplayContext.CAPITALIZATION_NONE,
        )
        if (ago.count == 0L) {
            formatter.format(RelativeDateTimeFormatter.Direction.PLAIN, RelativeDateTimeFormatter.AbsoluteUnit.NOW)?.let { return it }
        }
        // "yesterday", "last week", and Spanish's "anteayer": where the language has a word for it
        val absolute = when (ago.unit) {
            ChronoUnit.DAYS -> RelativeDateTimeFormatter.AbsoluteUnit.DAY
            ChronoUnit.WEEKS -> RelativeDateTimeFormatter.AbsoluteUnit.WEEK
            ChronoUnit.MONTHS -> RelativeDateTimeFormatter.AbsoluteUnit.MONTH
            ChronoUnit.YEARS -> RelativeDateTimeFormatter.AbsoluteUnit.YEAR
            else -> null
        }
        val direction = when (ago.count) {
            1L -> RelativeDateTimeFormatter.Direction.LAST
            2L -> RelativeDateTimeFormatter.Direction.LAST_2
            else -> null
        }
        if (absolute != null && direction != null) {
            runCatching { formatter.format(direction, absolute) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val unit = when (ago.unit) {
            ChronoUnit.YEARS -> RelativeDateTimeFormatter.RelativeUnit.YEARS
            ChronoUnit.MONTHS -> RelativeDateTimeFormatter.RelativeUnit.MONTHS
            ChronoUnit.WEEKS -> RelativeDateTimeFormatter.RelativeUnit.WEEKS
            ChronoUnit.DAYS -> RelativeDateTimeFormatter.RelativeUnit.DAYS
            ChronoUnit.HOURS -> RelativeDateTimeFormatter.RelativeUnit.HOURS
            ChronoUnit.MINUTES -> RelativeDateTimeFormatter.RelativeUnit.MINUTES
            else -> RelativeDateTimeFormatter.RelativeUnit.SECONDS
        }
        return formatter.format(ago.count.toDouble(), RelativeDateTimeFormatter.Direction.LAST, unit)
    }

    private val UNITS = listOf(
        ChronoUnit.YEARS, ChronoUnit.MONTHS, ChronoUnit.WEEKS, ChronoUnit.DAYS, ChronoUnit.HOURS, ChronoUnit.MINUTES, ChronoUnit.SECONDS,
    )
}
