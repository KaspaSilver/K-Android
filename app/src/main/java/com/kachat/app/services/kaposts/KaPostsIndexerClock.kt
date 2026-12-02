package com.kachat.app.services

/**
 * The KaPost indexer's clock less the phone's, from its last answer's Date header (iOS 46bde0ad
 * `KaPostsAPIClient.indexerClock` / `indexerAwareNow`, audit 2026-12-01-2 L15). The indexer sends
 * a scheduled post on its own clock, so a scheduled post's edit cutoff uses it when it runs ahead
 * of the phone's. Noted by [KaPostApiProvider]'s indexer client on every answer.
 */
object KaPostsIndexerClock {
    /** The last reading: the offset (indexer less phone, ms) and when it was taken (phone ms). */
    data class Reading(val offsetMs: Long, val atMs: Long)

    /** A reading older than this is not used. */
    internal const val FRESH_MS = 30 * 60_000L

    /** A day or more apart is a broken header, not a clock. */
    internal const val MAX_OFFSET_MS = 24 * 3_600_000L

    @Volatile
    private var reading: Reading? = null

    /** An indexer answer's Date header ([serverMs], epoch ms; null when it had none). */
    fun note(serverMs: Long?, phoneNowMs: Long = System.currentTimeMillis()) {
        if (serverMs == null) return
        reading = nextReading(reading, serverMs - phoneNowMs, phoneNowMs)
    }

    /** "Now" for a scheduled post's edit cutoff: the indexer's, when it runs ahead. */
    fun now(phoneNowMs: Long = System.currentTimeMillis()): Long = awareNow(reading, phoneNowMs)

    /**
     * The reading kept after one with [offsetMs] at [nowMs]: a broken header changes nothing, and
     * a cached answer (an old Date, so at or behind the phone) never replaces a fresh reading that
     * ran ahead.
     */
    internal fun nextReading(current: Reading?, offsetMs: Long, nowMs: Long): Reading? {
        if (kotlin.math.abs(offsetMs) >= MAX_OFFSET_MS) return current
        if (offsetMs <= 0 && current != null && current.offsetMs > 0 && nowMs - current.atMs < FRESH_MS) return current
        return Reading(offsetMs, nowMs)
    }

    /**
     * Never earlier than the phone's own clock, and only from a reading in the last 30 minutes.
     * The header has whole seconds and left the indexer before the trip back: a second more.
     */
    internal fun awareNow(reading: Reading?, phoneNowMs: Long): Long {
        if (reading == null || phoneNowMs - reading.atMs >= FRESH_MS || reading.offsetMs <= 0) return phoneNowMs
        return phoneNowMs + reading.offsetMs + 1_000L
    }
}
