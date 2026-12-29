package com.kachat.app.repository

/**
 * Reads of the payment history that go on from where the server cut the last one short (iOS 38e3570e `paymentHistory`, audit
 * 2026-12-28 M1). From the first page each time, an account with thousands of transactions used up the server's allowance
 * every try and never got to the end. In memory: after a restart it starts from the first page once.
 */
class PaymentHistoryReads<T : Any>(
    private val idOf: (T) -> String,
    private val timeOf: (T) -> Long?,
    private val pageSize: Int,
    private val maxTransactions: Int,
) {
    class Result<T>(val transactions: List<T>, val complete: Boolean)

    /** One cut short. [unsettled]: read, but what they are couldn't be told yet. */
    private class Held<T>(val key: String, val ids: Set<String>, val newest: Long, var unsettled: List<T>)

    private val lock = Any()
    private var held: Held<T>? = null

    /**
     * The transactions from [stopAt] on not given by the reads [key] names before, newest first. [page]: the one at an
     * offset, null when it can't be had.
     */
    suspend fun read(key: String, stopAt: Long, page: suspend (offset: Int) -> List<T>?): Result<T> {
        val before = synchronized(lock) { held?.takeIf { it.key == key && it.newest > OVERLAP_MS } }
        if (before == null) {
            val all = pages(0, stopAt, maxTransactions, page)
            keep(key, all.transactions, emptySet(), 0L, all.complete)
            return all
        }
        // what came since, down to what's held
        val front = pages(0, maxOf(stopAt, before.newest - OVERLAP_MS), maxTransactions, page)
        val fresh = front.transactions.filter { idOf(it) !in before.ids }
        // cut short there: a gap may be left above what's held, so that stays as it was
        if (!front.complete) return Result(fresh + before.unsettled, complete = false)
        val known = before.ids.size + fresh.size
        // then on from there, a page back in case some left the list
        val rest = pages(maxOf(0, known - pageSize), stopAt, maxOf(0, maxTransactions - known), page)
        val ids = before.ids + fresh.map(idOf)
        val older = rest.transactions.filter { idOf(it) !in ids }
        keep(key, fresh + older, before.ids, before.newest, rest.complete)
        return Result(fresh + before.unsettled + older, rest.complete)
    }

    /** Of the ones just given, these are to be given again with the next part. */
    fun leaveUnsettled(key: String, transactions: List<T>): Unit = synchronized(lock) {
        held?.takeIf { it.key == key }?.unsettled = transactions
    }

    /** What was filed is gone (a wipe, another account): the next read starts from the first page. */
    fun forget(): Unit = synchronized(lock) { held = null }

    private fun keep(key: String, read: List<T>, ids: Set<String>, newest: Long, complete: Boolean) = synchronized(lock) {
        held = when {
            !complete && (read.isNotEmpty() || ids.isNotEmpty()) ->
                Held(key, ids + read.map(idOf), maxOf(newest, read.maxOfOrNull { timeOf(it) ?: 0L } ?: 0L), emptyList())
            held?.key == key -> null
            else -> held
        }
    }

    private suspend fun pages(from: Int, stopAt: Long, limit: Int, page: suspend (Int) -> List<T>?): Result<T> {
        val all = ArrayList<T>()
        val seen = HashSet<String>()
        var offset = from
        while (offset - from < limit) {
            val batch = page(offset) ?: return Result(all, complete = false)
            // one landing between two pages moves the last one onto the next
            batch.filterTo(all) { seen.add(idOf(it)) }
            offset += batch.size
            if (batch.size < pageSize) break
            val oldest = batch.mapNotNull(timeOf).filter { it > 0 }.minOrNull()
            if (oldest != null && oldest < stopAt) break
        }
        return Result(all, complete = true)
    }

    private companion object {
        const val OVERLAP_MS = 600_000L
    }
}
