package com.kachat.app.repository

/**
 * Reactions, edits, gift notes and call signals the 1:1 polls already handled (iOS 1c54aa68
 * `handledSideTxIds`, audit 2026-12-10 H2): none is ever a row of its own, so the rewind window
 * served each again on every poll and it was decrypted again each time. Skipped before any
 * decrypt. Per account, the newest [CAP], each for [TTL_MS]. An edit counts only once its target
 * is found; payment notices aren't noted (their chain check runs again when one is read again).
 */
internal class HandledSideTxIds(private val now: () -> Long = System::currentTimeMillis) {
    private val noted = LinkedHashMap<String, Long>()

    private fun key(account: String, txId: String) = "${account.lowercase()}|${txId.lowercase()}"

    @Synchronized
    fun contains(account: String, txId: String): Boolean {
        val k = key(account, txId)
        val at = noted[k] ?: return false
        if (now() - at > TTL_MS) {
            noted.remove(k)
            return false
        }
        return true
    }

    @Synchronized
    fun note(account: String, txId: String) {
        if (txId.isBlank()) return
        val k = key(account, txId)
        noted.remove(k)
        noted[k] = now()
        val prefix = "${account.lowercase()}|"
        var count = noted.keys.count { it.startsWith(prefix) }
        if (count <= CAP) return
        val it = noted.keys.iterator()
        while (count > CAP && it.hasNext()) {
            if (it.next().startsWith(prefix)) {
                it.remove()
                count--
            }
        }
    }

    /** Everything is read again (a wipe and re-sync). */
    @Synchronized
    fun clear() = noted.clear()

    companion object {
        const val CAP = 5_000
        const val TTL_MS = 15L * 60 * 1000
    }
}
