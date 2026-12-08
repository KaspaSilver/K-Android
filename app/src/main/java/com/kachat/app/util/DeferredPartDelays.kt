package com.kachat.app.util

/**
 * Delays for a long voice note's parts behind one that waits for a confirmed coin: each after the
 * one before it, by more than any jitter, so the parts go out in order (iOS 7612c310
 * `PublicChatService.delaysBehind`, audit 2026-12-08-6 L15). Each part took its own jittered wait
 * before, and a later part could go ahead of an earlier one. Pure, for tests.
 */
object DeferredPartDelays {
    /** Gap between one part's retry and the next one's. */
    const val GAP_MS = 600L

    /**
     * [firstAttempt]: the tries so far of the part that waits (at least 1); its retry comes at most
     * its backoff (1, 2, 4 ... s, at most 60) plus 35 % jitter. [ownDelaysMs]: each later part's own
     * next wait, in order. Returns each later part's delay: past the first one's longest wait and the
     * part before it.
     */
    fun behind(firstAttempt: Int, ownDelaysMs: List<Long>): List<Long> {
        val attempt = firstAttempt.coerceAtLeast(1)
        val latestMs = (minOf(60.0, Math.pow(2.0, (attempt - 1).toDouble())) * 1.35 * 1000.0).toLong()
        var floor = latestMs
        return ownDelaysMs.map { own ->
            floor = maxOf(own, floor) + GAP_MS
            floor
        }
    }
}
