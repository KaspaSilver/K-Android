package com.kachat.app.util

import kotlin.math.abs

/**
 * The speed a post's composer picked (owner, 2026-12-08: its fee line opens the Network Fee
 * panel), kept by the post's text until it goes out, through the undo countdown and a retry (iOS
 * 7d3fc478 `KaPostFeeChoice`).
 *
 * By account and text, with when it was picked: another account's post, or the same words written
 * later (from a thread's reply bar, an hour on), never pay it (audit 2026-12-08 L2). Each post of
 * these words still to go, in the order they were posted, with its speed (Normal too): one waiting
 * keeps its own when the same words are posted again at another (audit 2026-12-08-3 L5).
 */
object KaPostFeeChoice {
    private const val KEEP_MS = 15 * 60 * 1000L

    private data class Pick(val scale: Double, val at: Long)

    private val scales = HashMap<String, MutableList<Pick>>()

    /** Milliseconds now; tests set their own. */
    @Volatile
    internal var clock: () -> Long = { System.currentTimeMillis() }

    private fun key(account: String?, text: String): String =
        (account ?: "").lowercase() + "|" + text.trim()

    private fun prune() {
        // only old picks go: the undo countdown and a retry are well within 15 minutes
        val now = clock()
        val iterator = scales.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            entry.value.removeAll { now - it.at >= KEEP_MS }
            if (entry.value.isEmpty()) iterator.remove()
        }
    }

    /** A post of these words is on its way at [scale] (two posts of a thread with the same words
     *  each pay theirs, audit 2026-12-08-2 L5). */
    @Synchronized
    fun set(scale: Double, text: String, account: String?) {
        prune()
        scales.getOrPut(key(account, text)) { mutableListOf() }.add(Pick(FeeSpeed.clamp(scale), clock()))
    }

    /** The speed of the oldest post of these words still to go. */
    @Synchronized
    fun scale(text: String, account: String?): Double {
        prune()
        return scales[key(account, text)]?.firstOrNull()?.scale ?: 1.0
    }

    /** A post of these words is still to go with a speed kept for it (a Retry pays it; one with
     *  none goes at Normal and takes no other post's). */
    @Synchronized
    fun has(text: String, account: String?): Boolean {
        prune()
        return !scales[key(account, text)].isNullOrEmpty()
    }

    /** The oldest post of these words went (or may have). */
    @Synchronized
    fun done(text: String, account: String?) {
        val key = key(account, text)
        val list = scales[key] ?: return
        if (list.isNotEmpty()) list.removeAt(0)
        if (list.isEmpty()) scales.remove(key)
    }

    /** A post of these words failed for good: its pick (the oldest) leaves the queue, so the next
     *  post of the same words never takes it, and goes with the failed post for its Retry (iOS
     *  7612c310 `failed(for:)`, audit 2026-12-08-6 M3). Null when none was kept. */
    @Synchronized
    fun failed(text: String, account: String?): Double? {
        val key = key(account, text)
        val list = scales[key] ?: return null
        if (list.isEmpty()) {
            scales.remove(key)
            return null
        }
        val first = list.removeAt(0)
        if (list.isEmpty()) scales.remove(key)
        return first.scale
    }

    /** The speed of the newest post of these words still to go (taken by an undo toast when it
     *  shows). */
    @Synchronized
    fun latest(text: String, account: String?): Double? = scales[key(account, text)]?.lastOrNull()?.scale

    /** A post of these words taken back before it went: its own speed goes with it, the newest one
     *  of that speed when known (audit 2026-12-08-5 L11), else the newest. */
    @Synchronized
    fun undone(text: String, account: String?, scale: Double? = null) {
        val key = key(account, text)
        val list = scales[key] ?: return
        if (list.isEmpty()) {
            scales.remove(key)
            return
        }
        val index = scale?.let { s -> list.indexOfLast { abs(it.scale - s) < 0.001 } }?.takeIf { it >= 0 }
        list.removeAt(index ?: list.lastIndex)
        if (list.isEmpty()) scales.remove(key)
    }

    /** Words posted with no speed picked (a thread's reply bar, the quick composer): they go at
     *  Normal, in their turn. */
    fun clear(text: String, account: String?) = set(1.0, text, account)

    /** Tests only. */
    @Synchronized
    internal fun reset() {
        scales.clear()
        clock = { System.currentTimeMillis() }
    }
}
