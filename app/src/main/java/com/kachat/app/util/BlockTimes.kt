package com.kachat.app.util

/** Block times a server gave (iOS 02665da9 `newestBlockTime`, audit 2027-01-01). */
object BlockTimes {
    const val FUTURE_MARGIN_MS = 86_400_000L
}

/** The newest of these block times, leaving out any more than a day ahead of this phone's clock: one of those moved a read's
 *  place there, and nothing was read until that day came. */
fun Iterable<Long>.newestBlockTime(nowMs: Long = System.currentTimeMillis()): Long? =
    filter { it <= nowMs + BlockTimes.FUTURE_MARGIN_MS }.maxOrNull()
