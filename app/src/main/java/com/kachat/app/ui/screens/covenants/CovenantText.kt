package com.kachat.app.ui.screens.covenants

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import com.kachat.app.R
import com.kachat.app.services.SendFeeChangedException
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.services.covenants.KaspaGift
import com.kachat.app.services.covenants.KaspaGiftGiven
import com.kachat.app.services.covenants.KaspaGiftManager
import com.kachat.app.services.covenants.KaspaGiftSlots
import com.kachat.app.services.covenants.KaspaGiftState
import com.kachat.app.util.AppText
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The lengths of time Gifts and Covenants speak of. Pure, for tests. */
internal object CovenantTime {
    enum class Span { MINUTE, HOUR, DAY, WEEK, MONTH }

    const val MINUTE_MS = 60_000L
    const val HOUR_MS = 60 * MINUTE_MS
    const val DAY_MS = 24 * HOUR_MS

    /** A gift's time to be opened: "3 days", a week and a month by those names. */
    fun ofGift(ms: Long): Pair<Span, Long> = when {
        ms == 30 * DAY_MS -> Span.MONTH to 1L
        ms == 7 * DAY_MS -> Span.WEEK to 1L
        ms >= DAY_MS -> Span.DAY to ms / DAY_MS
        ms >= HOUR_MS -> Span.HOUR to ms / HOUR_MS
        else -> Span.MINUTE to ms / MINUTE_MS
    }

    /** A rule's wait, in one unit. */
    fun ofWait(seconds: Int): Pair<Span, Long> = when {
        seconds >= 604_800 -> Span.WEEK to seconds / 604_800L
        seconds >= 86_400 -> Span.DAY to seconds / 86_400L
        seconds >= 3_600 -> Span.HOUR to seconds / 3_600L
        else -> Span.MINUTE to seconds / 60L
    }

    /** What's left, in at most two units, nothing under a minute; null once it's over. */
    fun left(ms: Long): List<Pair<Span, Long>>? = when {
        ms <= 0L -> null
        ms >= DAY_MS -> listOf(Span.DAY to ms / DAY_MS, Span.HOUR to ms % DAY_MS / HOUR_MS)
        ms >= HOUR_MS -> listOf(Span.HOUR to ms / HOUR_MS, Span.MINUTE to ms % HOUR_MS / MINUTE_MS)
        else -> listOf(Span.MINUTE to maxOf(1L, ms / MINUTE_MS))
    }?.filter { it.second > 0L }

    /** "10 Minute Wait", not "10 Minutes Wait": in English the length loses its s. */
    fun nameOf(heading: String, isEnglish: Boolean): String = if (isEnglish && heading.endsWith("s")) heading.dropLast(1) else heading

    fun capitalized(text: String): String = text.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }

    /** Until when a gift can be opened: the time picked, counted from [now], or the moment picked, unless it's all but here by
     *  now (iOS `giftExpiry`), and no later than a gift can be. */
    fun giftUntil(lifetimeMs: Long?, dayMs: Long, now: Long): Long = when {
        lifetimeMs != null -> now + lifetimeMs
        dayMs > now + KaspaGift.SHORTEST_MS / 2 -> minOf(dayMs, now + KaspaGift.LONGEST_MS)
        else -> earliestGiftDay(now)
    }

    /** The first quarter of an hour at least five minutes away. */
    fun earliestGiftDay(now: Long): Long = KaspaGiftSlots.quarterFrom(now + KaspaGift.SHORTEST_MS)

    /** Left on the Review until a gift for a few minutes was nearly over: its time starts again. */
    fun isNearlyOver(expiresAt: Long, now: Long): Boolean = expiresAt < now + KaspaGift.SHORTEST_MS / 2

    /** A day as the calendar has it: its date's midnight in UTC. */
    fun utcDay(ms: Long, zone: TimeZone): Long {
        val local = Calendar.getInstance(zone).apply { timeInMillis = ms }
        return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
        }.timeInMillis
    }

    /** The quarters of an hour of a day ([utcDay]) a gift can end on. */
    fun quarters(utcDay: Long, zone: TimeZone, earliest: Long, latest: Long): List<Long> {
        val day = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcDay }
        val local = Calendar.getInstance(zone).apply {
            clear()
            set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH))
        }
        val start = local.timeInMillis
        val end = local.apply { add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
        return (KaspaGiftSlots.quarterFrom(start) until end step KaspaGiftSlots.QUARTER).filter { it in earliest..latest }
    }

    /** The one of [quarters] at [ms]'s time of day, or the nearest to it; null with none. */
    fun sameTime(ms: Long, quarters: List<Long>, zone: TimeZone): Long? {
        fun minute(at: Long): Int = Calendar.getInstance(zone).apply { timeInMillis = at }.let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }
        val wanted = minute(ms)
        return quarters.minByOrNull { kotlin.math.abs(minute(it) - wanted) }
    }

    /** A gift's Max: enough stays on the Chatting Address for the note that brings the gift back from the words, unless that
     *  would leave too little to give. [most]: what one send can carry. */
    fun giftMax(most: Long, fromChatting: Boolean, cappedAtInputLimit: Boolean): Long {
        val reserve = KaspaGift.MESSAGE_RESERVE_SOMPI + 1_000_000L
        val kept = if (fromChatting && !cappedAtInputLimit && most >= reserve + KaspaGift.MINIMUM_SOMPI) reserve else 0L
        return most - kept
    }
}

private val isEnglish: Boolean get() = AppText.locale.language == "en"

private fun written(parts: List<Pair<CovenantTime.Span, Long>>, width: MeasureFormat.FormatWidth): String {
    val measures = parts.map { (unit, value) ->
        Measure(
            value,
            when (unit) {
                CovenantTime.Span.MINUTE -> MeasureUnit.MINUTE
                CovenantTime.Span.HOUR -> MeasureUnit.HOUR
                CovenantTime.Span.DAY -> MeasureUnit.DAY
                CovenantTime.Span.WEEK -> MeasureUnit.WEEK
                CovenantTime.Span.MONTH -> MeasureUnit.MONTH
            },
        )
    }
    return MeasureFormat.getInstance(AppText.locale, width).formatMeasures(*measures.toTypedArray())
}

/** [skeleton]'s parts in the app's language, with the phone's own clock when [withTime]. */
private fun date(ms: Long, skeleton: String, withTime: Boolean): String {
    val locale: Locale = AppText.locale
    val clock = if (!withTime) "" else if (DateFormat.is24HourFormat(AppText.context())) "Hmm" else "hmm"
    return SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton + clock), locale).format(Date(ms))
}

/** "Sep 24", as lists date their rows. */
internal fun rowDay(ms: Long): String = date(ms, "MMMd", withTime = false)

/** iOS bbb15042 `KaspaGiftText`. */
internal object KaspaGiftText {
    fun day(ms: Long): String = date(ms, "EEEEMMMMd", withTime = true)

    /** When an unopened gift ending at [expiresAt] is yours again: its end plus the network clock's lag, as
     *  [KaspaGiftManager.isExpired] has it. The list and the gift's own screens say the same time (iOS 1e8a5e22
     *  `yoursAgain`, audit 2026-12-06 L4: "7:48" left a gift unreturned at 7:50). */
    fun yoursAgain(expiresAt: Long): Long = expiresAt + 180_000L

    /** "12:15 PM", as the phone's clock has it. */
    fun time(ms: Long): String = date(ms, "", withTime = true)

    /** With the time when it's close. */
    fun shortDay(ms: Long, now: Long = System.currentTimeMillis()): String =
        date(ms, "MMMd", withTime = kotlin.math.abs(ms - now) < 2 * CovenantTime.DAY_MS)

    /** "3 days", in the app's language. */
    fun length(ms: Long): String {
        val text = written(listOf(CovenantTime.ofGift(ms)), MeasureFormat.FormatWidth.WIDE)
        return if (isEnglish) CovenantTime.capitalized(text) else text
    }

    /** A gift of one's own, in a line. [noNode]: no Kaspa node answers, said instead of "Checking…" (iOS 7d3fc478
     *  `NodeAnswerWatch.checking`, audit 2026-12-08-2 L23). */
    fun line(
        gift: KaspaGiftGiven,
        state: KaspaGiftState,
        noNode: Boolean = com.kachat.app.services.NodeAnswerWatch.noNode.value,
    ): String = when (state) {
        KaspaGiftState.Unknown -> com.kachat.app.services.NodeAnswerWatch.checking(noNode)
        KaspaGiftState.Empty -> tr(R.string.covuibb_on_its_way)
        is KaspaGiftState.Waiting ->
            if (KaspaGiftManager.isExpired(gift.expiresAt)) tr(R.string.covuibb_coming_back)
            // when it can really come back (iOS 1e8a5e22, audit 2026-12-06 L4)
            else tr(R.string.covuibb_not_opened_yet, shortDay(yoursAgain(gift.expiresAt)))
        is KaspaGiftState.Opened -> tr(R.string.covuibb_opened)
        is KaspaGiftState.Returned -> tr(R.string.covuibb_yours_again)
    }
}

/** iOS bbb15042 `WaitingPeriodText`. */
object WaitingPeriodText {
    /** "1 day", in the app's language. A wait picked on the wheel can be "1 day, 2 hours, 30 minutes" (owner, 2026-12-14; iOS
     *  0c5a227d); whole weeks stay weeks. */
    fun length(seconds: Int): String = written(parts(seconds), MeasureFormat.FormatWidth.WIDE)

    private fun parts(seconds: Int): List<Pair<CovenantTime.Span, Long>> {
        if (seconds >= 604_800 && seconds % 604_800 == 0) return listOf(CovenantTime.Span.WEEK to seconds / 604_800L)
        val made = listOf(
            CovenantTime.Span.DAY to seconds / 86_400L, CovenantTime.Span.HOUR to seconds % 86_400 / 3_600L, CovenantTime.Span.MINUTE to seconds % 3_600 / 60L,
        ).filter { it.second > 0L }
        return made.ifEmpty { listOf(CovenantTime.Span.MINUTE to 0L) }
    }

    /** The length where it stands alone: "1 Day". */
    fun heading(seconds: Int): String = length(seconds).let { if (isEnglish) CovenantTime.capitalized(it) else it }

    /** A rule's name: "1 Day Wait"; one unit reads "10 Minute Wait", more "1 Day, 2 Hours Wait". */
    fun title(seconds: Int): String {
        val heading = heading(seconds)
        return tr(R.string.covuibb_wait_title, if (parts(seconds).size == 1) CovenantTime.nameOf(heading, isEnglish) else heading)
    }

    /** "23 hr, 12 min"; nothing left is null. */
    fun left(untilMs: Long, now: Long): String? = CovenantTime.left(untilMs - now)?.let { written(it, MeasureFormat.FormatWidth.SHORT) }

    fun day(ms: Long): String = KaspaGiftText.day(ms)

    fun amount(sompi: Long): String = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"
}

/** What stopped one of these, worded for the person. */
internal fun covenantError(error: Throwable): String = when (error) {
    is SendOutcomeUnknownException -> tr(R.string.send_outcome_unknown)
    is SendFeeChangedException -> KaspaUnit.label(tr(R.string.send_fee_changed, KaspaUnit.plain(error.feeSompi)))
    else -> UserFacingError.message(error, tr(R.string.something_went_wrong))
}
