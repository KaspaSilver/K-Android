package com.kachat.app.services

/**
 * A map that keeps at most [maxEntries], dropping the least recently used first: the KaPost caches
 * that are keyed by post (repost origins, link previews) grew by every quoted or reposted post
 * shown, for the life of the process (audit 2026-11-27 R9). Not thread-safe: even a read reorders
 * it, so every use is under its owner's lock.
 */
internal class BoundedLruMap<K, V>(private val maxEntries: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
    init {
        require(maxEntries > 0)
    }

    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxEntries

    companion object {
        /** Per cache of found posts (KaPost link previews, repost origins): far more posts than
         *  one session shows on screen (iOS audit 2026-11-29: 1,000). */
        const val KAPOST_CACHE_ENTRIES = 1_000

        /** Per cache of failed lookups (previews' misses, repost origins' failures): one only
         *  counts for its few minutes (iOS audit 2026-11-29: 500). */
        const val KAPOST_FAILURE_ENTRIES = 500
    }
}
