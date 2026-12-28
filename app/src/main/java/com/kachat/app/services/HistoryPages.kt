package com.kachat.app.services

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * One page of an address's history from the Kaspa REST API, retried on a growing pause and waited for as long as the server
 * says (iOS 9eb1c52b `fetchFullTransactionsResult`).
 *
 * The server counts what one internet connection asks (3,000 points that fill back up at about 2 a second, a point an address
 * in a big lookup, shared with every other app and phone on it) and says how long to wait once that's used up: until when, per
 * host. Giving up after 8 s left gifts on "Checking…" (owner, 2026-12-28).
 */
object HistoryPages {
    /** iOS `historyPageRetryDelaysSeconds`. */
    val RETRY_DELAYS_MS = listOf(0L, 600L, 2_000L, 5_000L)

    /** The longest one page waits for the server's allowance in all. */
    const val LONGEST_WAIT_MS = 90_000L

    /** The same for a caller with another way to know, which a minute's wait would only hold up. */
    const val SHORT_WAIT_MS = 8_000L

    private const val LONGEST_TOLD_MS = 600_000L

    private val limitedUntil = ConcurrentHashMap<String, Long>()

    /** Milliseconds a Retry-After header asks for, null for none. */
    internal fun retryAfterMs(header: String?): Long? =
        header?.trim()?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
            ?.let { minOf(it * 1000.0, LONGEST_TOLD_MS.toDouble()).toLong() }

    /**
     * How long to wait before a try: its own [delayMs], or until the server's allowance is back and a [spreadMs] more, so
     * everything that waited doesn't ask in the same instant. Null once that would pass [giveUpAt].
     */
    internal fun pauseMs(delayMs: Long, limitedUntil: Long?, now: Long, giveUpAt: Long, spreadMs: Long): Long? {
        if (limitedUntil == null || limitedUntil <= now) return delayMs
        val wait = limitedUntil - now + spreadMs
        return if (now + wait > giveUpAt) null else maxOf(delayMs, wait)
    }

    /**
     * What [read] gives, null when no try did. [host]: the server on this network, another network being another allowance.
     * [open] is the API for a try, null while there is none yet.
     */
    suspend fun <T : Any> page(
        host: String,
        waitsForLimit: Boolean,
        open: (attempt: Int) -> NetworkService.HistoryPageApi?,
        nowMs: () -> Long = System::currentTimeMillis,
        sleep: suspend (Long) -> Unit = { delay(it) },
        read: suspend (KaspaRestApi) -> T,
    ): T? {
        val giveUpAt = nowMs() + if (waitsForLimit) LONGEST_WAIT_MS else SHORT_WAIT_MS
        for ((attempt, delayMs) in RETRY_DELAYS_MS.withIndex()) {
            val pause = pauseMs(delayMs, limitedUntil[host], nowMs(), giveUpAt, Random.nextLong(200L, 1_501L)) ?: return null
            if (pause > 0L) sleep(pause)
            // The first try on the shared connection, 10 s idle; a retry on a connection of its own, 20 s: a quietly dead
            // pooled one held every try (iOS 9e6d97bf).
            val page = open(attempt) ?: continue
            try {
                return read(page.api)
            } catch (e: CancellationException) {
                // this call's own end, never a try's timeout
                currentCoroutineContext().ensureActive()
            } catch (e: retrofit2.HttpException) {
                runCatching { Log.w(TAG, "History page: HTTP ${e.code()}") }
                if (e.code() == 429) {
                    retryAfterMs(e.response()?.headers()?.get("Retry-After"))?.let { limitedUntil[host] = nowMs() + it }
                } else if (e.code() < 500) {
                    // any other 4xx will not improve by asking again
                    return null
                }
            } catch (e: Exception) {
                runCatching { Log.w(TAG, "History page failed: ${e.javaClass.simpleName}") }
            } finally {
                page.close()
            }
        }
        return null
    }

    private const val TAG = "HistoryPages"
}
