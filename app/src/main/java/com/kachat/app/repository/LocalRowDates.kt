package com.kachat.app.repository

/**
 * When a chat really began: its earliest message that isn't one of K's own rows (gift requests, gift and invite notes),
 * which a restore or a second phone files with their old dates (iOS 7d3fc478 `earliestMessageDate(excluding:)`, audit
 * 2026-12-07-3 M4). Read [BATCH] rows at a time, oldest first, skipping K's in memory: never a NOT IN over thousands of
 * ids bound into every chat's query (audit 2026-12-07-4 L12).
 */
internal object LocalRowDates {
    const val BATCH = 16

    /**
     * The time of the earliest row [fetch] gives whose id isn't in [local] (lowercase), null for none. [fetch] reads rows
     * oldest first as (id, time), `limit` from `offset`. Stops once it has passed more rows than [local] holds: past
     * those, the next row can't be one of K's.
     */
    suspend fun earliestNotLocal(local: Set<String>, fetch: suspend (limit: Int, offset: Int) -> List<Pair<String, Long>>): Long? {
        var offset = 0
        while (true) {
            val batch = fetch(BATCH, offset)
            batch.firstOrNull { it.first.lowercase() !in local }?.let { return it.second }
            if (batch.size < BATCH) return null
            offset += BATCH
            if (offset > local.size + BATCH) return null
        }
    }
}
