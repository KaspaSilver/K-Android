package com.kachat.app.services

/**
 * Goes on past a discover scan's first window while the last addresses looked at are used ones, up to the scan's end: an
 * address right after them was never found (iOS 5.7 `discoverAddresses`, audit 2026-12-31).
 */
internal object ScanPastFloor {
    data class Scan(
        /** Every address looked at, by index. */
        val window: List<Pair<Int, String>>,
        val activity: AskedAddresses.EverUsed,
        /** It stopped before the used addresses did: said, never "nothing found". */
        val stoppedEarly: Boolean,
    )

    suspend fun goOn(
        window: List<Pair<Int, String>>,
        activity: AskedAddresses.EverUsed,
        gapLimit: Int,
        step: Int,
        max: Int,
        derive: suspend (List<Int>) -> List<Pair<Int, String>>,
        ask: suspend (List<String>) -> AskedAddresses.EverUsed?,
    ): Scan {
        if (window.isEmpty()) return Scan(window, activity, false)
        val all = window.toMutableList()
        var used = activity
        fun lastOnesUsed() = all.takeLast(gapLimit).any { it.second in used.used }
        var end = window.last().first + 1
        while (end < max && lastOnesUsed()) {
            val next = (end until minOf(end + step, max)).toList()
            val part = derive(next)
            val more = if (part.isEmpty()) null else ask(part.map { it.second })
            if (more == null) return Scan(all, used, true)
            all += part
            used = AskedAddresses.EverUsed(used.used + more.used, used.isFromMemory || more.isFromMemory)
            end = next.last() + 1
        }
        return Scan(all, used, stoppedEarly = end >= max && lastOnesUsed())
    }
}
