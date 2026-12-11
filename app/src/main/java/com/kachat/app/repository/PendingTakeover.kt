package com.kachat.app.repository

/**
 * Whether a sent copy read back may take over a pending row of the same text (iOS 1c54aa68
 * `pendingRow(_:matchesCopy:copyTimeMs:)`, audit 2026-12-10-3 M4): only when the row was sent within
 * [WINDOW_MS] of the copy. A copy from your other device used to relabel an unrelated pending row
 * of the same text sent hours apart. A copy with no time yet (0, the mempool) is now.
 */
internal object PendingTakeover {
    const val WINDOW_MS = 10L * 60 * 1000

    fun isNear(rowMs: Long, copyMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        val copy = if (copyMs > 0) copyMs else nowMs
        if (rowMs <= 0) return false
        return kotlin.math.abs(copy - rowMs) <= WINDOW_MS
    }
}
