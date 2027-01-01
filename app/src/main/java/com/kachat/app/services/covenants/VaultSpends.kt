package com.kachat.app.services.covenants

import android.content.Context
import android.content.SharedPreferences

/**
 * What this phone did with a vault, or already told of: a transaction's id, and the coins it spent ("txid:index"). Anything else
 * that leaves a vault's address rings, and the push handler reads the same list, so what you do yourself never comes back as an
 * alarm (iOS 2d31512f `VaultSpends`; owner, 2026-12-31). Id to when, the newest [LIMIT].
 */
internal object VaultSpends {
    private const val PREFS = "kachat_vault_spends"
    private const val KEY = "vault_spends_v1"

    /** From when on the list is whole: what's older may be this phone's own, so nothing is said of it. */
    private const val SINCE = "vault_spends_since_v1"
    const val LIMIT = 1_000

    fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Whether something at that time, not on the list, wasn't done here. */
    @Synchronized
    fun covers(prefs: SharedPreferences, atMs: Long): Boolean {
        begin(prefs)
        return atMs > prefs.getLong(SINCE, Long.MAX_VALUE)
    }

    /** The list begins the first time a vault is looked at with it (an update, a new install). */
    @Synchronized
    fun begin(prefs: SharedPreferences, nowMs: Long = System.currentTimeMillis()) {
        if (!prefs.contains(SINCE)) prefs.edit().putLong(SINCE, nowMs).commit()
    }

    @Synchronized
    fun isKnown(prefs: SharedPreferences, id: String): Boolean = id.lowercase() in decode(prefs.getString(KEY, null))

    /** Saved before this returns: the transaction's push can be here as soon as it's sent. */
    @Synchronized
    fun note(prefs: SharedPreferences, ids: List<String>, nowMs: Long = System.currentTimeMillis()) {
        begin(prefs, nowMs)
        val (kept, since) = noted(decode(prefs.getString(KEY, null)), prefs.getLong(SINCE, nowMs), ids, nowMs)
        prefs.edit().putString(KEY, encode(kept)).putLong(SINCE, since).commit()
    }

    /** The list with [ids] on it, and from when on it's whole: past [LIMIT] the oldest go, and it's whole only since the oldest left. */
    internal fun noted(ledger: Map<String, Long>, since: Long, ids: List<String>, nowMs: Long): Pair<Map<String, Long>, Long> {
        val all = ledger + ids.associate { it.lowercase() to nowMs }
        if (all.size <= LIMIT) return all to since
        val newest = all.entries.sortedByDescending { it.value }.take(LIMIT)
        return newest.associate { it.key to it.value } to maxOf(newest.last().value, since)
    }

    internal fun encode(ledger: Map<String, Long>): String = ledger.entries.joinToString("\n") { "${it.key} ${it.value}" }

    internal fun decode(text: String?): Map<String, Long> = text.orEmpty().split("\n").mapNotNull { line ->
        val at = line.lastIndexOf(' ')
        if (at <= 0) null else line.substring(at + 1).toLongOrNull()?.let { line.substring(0, at) to it }
    }.toMap()
}
