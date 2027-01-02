package com.kachat.app.repository

import com.kachat.app.models.ReactionEntity
import com.kachat.app.util.newestBlockTime

/**
 * When what's recent is asked for again (iOS e0b9b90f `lookBackIfDue`, audit 2027-01-02). What the indexer listed late is
 * dated before where a chat was read to, so the ordinary syncs never ask for it. It reads messages already here once more, so
 * at most every six hours, a day on a metered network or in Battery Saver, and only from a day before the last one, a week at
 * most. One that failed waits half an hour, then twice as long each time, up to six hours.
 */
internal object LookBack {
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 86_400_000L

    /** Whether the one tried at [triedAt] is too recent to try again, after [failures] in a row. */
    fun isTooSoon(triedAt: Long?, failures: Int, nowMs: Long): Boolean {
        if (triedAt == null) return false
        val wait = minOf(HOUR_MS / 2 * (1L shl failures.coerceIn(0, 4)), 6 * HOUR_MS)
        return nowMs - triedAt in 0 until wait
    }

    /** [last] as it counts: one from a clock since set back never happened. */
    fun checkedLast(last: Long?, nowMs: Long): Long? = last?.takeIf { it in 1..nowMs }

    fun isDue(last: Long?, savesPower: Boolean, nowMs: Long): Boolean {
        val at = checkedLast(last, nowMs) ?: return true
        return nowMs - at >= (if (savesPower) 24 else 6) * HOUR_MS
    }

    /** How many days it reads: back to a day before the last one, a week at most. */
    fun days(last: Long?, nowMs: Long): Int {
        val at = checkedLast(last, nowMs) ?: return 7
        return ((nowMs - at) / DAY_MS + 1).coerceIn(1, 7).toInt()
    }
}

/** What a look at the inbox reads and how far it moves its place (iOS `syncInbox`, audit 2027-01-02 M1, M2). */
internal object InboxLook {
    /** Reads a look makes to get to the end, [PAGES] pages each. */
    const val READS = 5
    const val PAGES = 20
    const val PAGE_LIMIT = 100

    /** One listed first message: who wrote it is empty until the indexer knows. */
    data class Row(val txId: String, val sender: String, val at: Long)

    /** Every look goes back an hour: the indexer lists some late. */
    fun since(readThrough: Long, lookingBack: Long): Long = (readThrough - maxOf(lookingBack, LookBack.HOUR_MS)).coerceAtLeast(0L)

    /**
     * Where the next look starts, or null for where it was. Never past one whose sender isn't known yet, nor one whose
     * sender's history didn't come in ([unfetched]), or that sender would never be found. One whose sender stays unknown is
     * waited for a day at most, and not at all behind more than a look can read: it would hold up everyone who wrote after.
     */
    fun nextCursor(found: List<Row>, readWhole: Boolean, unfetched: List<Long>, nowMs: Long): Long? {
        val unresolved = if (!readWhole) emptyList() else found.filter { it.sender.isBlank() && it.at > nowMs - LookBack.DAY_MS }.map { it.at }
        val newest = found.filter { !readWhole || it.sender.isNotBlank() }.map { it.at }.newestBlockTime(nowMs)
        val held = (unresolved + unfetched).minOrNull() ?: return newest
        return minOf((held - 1).coerceAtLeast(0L), newest ?: 0L)
    }
}

/** Pages of one indexer list, read to its end and kept as far as they came (iOS `getPaginated`, `reachedEnd`). */
internal object PagedRead {
    class Result<T>(val items: List<T>, val reachedEnd: Boolean)

    /** Up to [maxPages] of [limit] rows from [from]. One that fails after others came ends the read there, not at the end;
     *  the first one failing is the caller's. */
    suspend fun <T> read(
        limit: Int,
        maxPages: Int,
        from: Long?,
        idOf: (T) -> String,
        timeOf: (T) -> Long,
        fetch: suspend (limit: Int, from: Long?) -> List<T>,
    ): Result<T> {
        val items = LinkedHashMap<String, T>()
        var start = from
        var pageLimit = limit
        var stalls = 0
        for (page in 0 until maxPages) {
            val rows = try {
                fetch(pageLimit, start)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (items.isEmpty()) throw e
                return Result(items.values.toList(), reachedEnd = false)
            }
            for (row in rows) items.putIfAbsent(idOf(row), row)
            if (rows.size < pageLimit) return Result(items.values.toList(), reachedEnd = true)
            val newest = rows.map(timeOf).newestBlockTime()
            if (newest != null && (start == null || newest > start)) {
                start = newest
                continue
            }
            pageLimit = ContextualPaging.grownLimitAfterStall(pageLimit, limit, stalls++) ?: break
        }
        return Result(items.values.toList(), reachedEnd = false)
    }
}

/** Which of two reactions of one person to one message stands (iOS `applyIncomingReaction`, audit 2027-01-02). */
internal object ReactionOrder {
    /** One read again never undoes what came after it. One of yours that never showed as sent is settled by it. */
    fun isOutdated(stored: ReactionEntity?, reactedAt: Long): Boolean =
        stored != null && stored.deliveryStatus == "sent" && stored.blockTimestamp > reactedAt

    /** Its own time, so applying it again changes nothing. */
    fun timeOf(blockTime: Long, nowMs: Long = System.currentTimeMillis()): Long = if (blockTime > 0) blockTime else nowMs
}
