package com.kachat.app.services

/**
 * A payment K was told of (a tip's or a payment's push, or the Posts notifications) before it could be read: looked for until
 * it's in its chat (iOS 12f86a71 `followReceivedTip`, owner 2027-01-01). The Kaspa REST API lists a payment some seconds
 * late, so one read can miss it. The reads are [com.kachat.app.repository.ChatRepository]'s.
 */
object PaymentFollow {
    /** Before each look: the live reads have usually brought it by the first one. */
    val WAITS_MS = listOf(4_000L, 6_000L, 10_000L, 20_000L, 40_000L, 80_000L)

    /** How long after K opens payments are read once more. */
    const val SECOND_LOOK_MS = 20_000L

    /** Read from a little before the payment was announced. */
    const val MARGIN_MS = 2 * 60_000L

    private const val MAX_AGE_MS = 86_400_000L

    /** The payment's id as it's followed, or null when [txId] isn't one or it's a day old. */
    fun key(txId: String, atMs: Long, nowMs: Long): String? {
        val key = txId.trim().lowercase()
        if (key.length != 64 || !key.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return key.takeIf { nowMs - atMs < MAX_AGE_MS }
    }

    /** How far back a look reads, for a payment announced at [atMs] (a clock that's behind never reads the future). */
    fun lookBackMs(atMs: Long, nowMs: Long): Long = (nowMs - atMs).coerceAtLeast(0L) + MARGIN_MS
}
