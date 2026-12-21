package com.kachat.app.repository

import android.content.Context
import org.json.JSONObject

/**
 * Groups that turned a message away for an epoch newer than the keys held (iOS 75f61141 `groupsAwaitingNewerRoot`, audit
 * 2026-12-20 M5), saved per account: group id -> the newest epoch turned away. The key often comes in a later launch, the
 * catch-up's cursors already past the rows, so it's kept until the re-read ran.
 */
internal class GroupsAwaitingRoot(private val context: Context) {
    private val prefs by lazy { context.getSharedPreferences("kachat_group_awaiting_root", Context.MODE_PRIVATE) }
    private var loaded: Pair<String, Map<String, Long>>? = null

    private fun load(wallet: String): Map<String, Long> {
        loaded?.let { if (it.first == wallet) return it.second }
        val map = prefs.getString(wallet, null)?.let { text ->
            runCatching {
                val json = JSONObject(text)
                json.keys().asSequence().associateWith { json.getLong(it) }
            }.getOrNull()
        }.orEmpty()
        loaded = wallet to map
        return map
    }

    private fun save(wallet: String, map: Map<String, Long>) {
        loaded = wallet to map
        if (map.isEmpty()) prefs.edit().remove(wallet).apply() else prefs.edit().putString(wallet, JSONObject(map).toString()).apply()
    }

    @Synchronized
    fun waiting(wallet: String): Map<String, Long> = load(wallet)

    @Synchronized
    fun turnedAway(wallet: String, groupId: String, epoch: Long) {
        val map = load(wallet)
        if (epoch > (map[groupId] ?: 0L)) save(wallet, map + (groupId to epoch))
    }

    /** Read again with the keys of [epoch]: done, unless a higher epoch was turned away meanwhile. */
    @Synchronized
    fun reread(wallet: String, groupId: String, epoch: Long) {
        val map = load(wallet)
        val need = map[groupId] ?: return
        if (epoch >= need) save(wallet, map - groupId)
    }

    @Synchronized
    fun clear(wallet: String) {
        save(wallet, emptyMap())
    }
}
