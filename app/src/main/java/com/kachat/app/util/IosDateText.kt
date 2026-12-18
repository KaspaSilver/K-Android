package com.kachat.app.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A date with its time the way iOS's `Date.formatted(.dateTime…)` writes it: the date and the time joined by the language's
 * "at" form ("Dec 19, 2027 at 7:00 PM"), whatever the date's length. Android's best pattern for a skeleton with both joins
 * them with the medium form instead ("Dec 19, 2027, 7:00 PM"), and only long and full dates get "at".
 */
object IosDateText {
    /** The glue between a date and a time in [locale]'s long date-time pattern (" 'at' " in English), or null when it
     *  can't be told apart. */
    internal fun atGlue(longPattern: String, longDate: String, time: String): String? {
        if (!longPattern.startsWith(longDate) || !longPattern.endsWith(time)) return null
        val glue = longPattern.substring(longDate.length, longPattern.length - time.length)
        return glue.takeIf { it.isNotEmpty() && longDate.length + time.length + glue.length == longPattern.length }
    }

    /** [dateSkeleton]'s parts, and the phone's clock when [withTime] ([is24] for a 24-hour one), in [locale]. */
    fun format(ms: Long, dateSkeleton: String, withTime: Boolean, locale: Locale, is24: Boolean): String {
        val clockSkeleton = if (is24) "Hmm" else "hmm"
        if (!withTime || dateSkeleton.isEmpty()) {
            val skeleton = dateSkeleton + if (withTime) clockSkeleton else ""
            return SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, skeleton), locale).format(Date(ms))
        }
        val datePattern = android.text.format.DateFormat.getBestDateTimePattern(locale, dateSkeleton)
        val timePattern = android.text.format.DateFormat.getBestDateTimePattern(locale, clockSkeleton)
        val glue = runCatching {
            val longDate = android.text.format.DateFormat.getBestDateTimePattern(locale, "yMMMMd")
            val long = (android.icu.text.DateFormat.getDateTimeInstance(
                android.icu.text.DateFormat.LONG, android.icu.text.DateFormat.SHORT, locale,
            ) as? android.icu.text.SimpleDateFormat)?.toPattern()
            // the long pattern's own date and time are its long date and short time: what's between them is the glue
            val longTime = (android.icu.text.DateFormat.getTimeInstance(android.icu.text.DateFormat.SHORT, locale) as? android.icu.text.SimpleDateFormat)?.toPattern()
            if (long == null || longTime == null) null else atGlue(long, longDate, longTime)
        }.getOrNull()
        val pattern = if (glue != null) datePattern + glue + timePattern
            else android.text.format.DateFormat.getBestDateTimePattern(locale, dateSkeleton + clockSkeleton)
        return SimpleDateFormat(pattern, locale).format(Date(ms))
    }
}
