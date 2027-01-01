package com.kachat.app.repository

import android.content.Context
import org.json.JSONObject

/**
 * Groups that turned a message away for an epoch newer than the keys held (iOS 75f61141 `groupsAwaitingNewerRoot`, audit
 * 2026-12-20 M5), saved per account: group id -> the epoch awaited. The key often comes in a later launch, the catch-up's
 * cursors already past the rows, so it's kept until the re-read ran.
 *
 * The epoch is the sender's own, so only one within [EPOCH_WINDOW] of the epoch held is believed, and the LOWEST one there is
 * awaited, with the next lowest behind it ([later]): a member's made-up epoch near the top (or anywhere past the real next one)
 * can never hide a real one, and the re-read is never switched off for the whole group (iOS 953af3a1, audit 2026-12-21 M3 and
 * its review).
 *
 * Also the epochs each group held before the one-time quantum-safe group catch-up ([before], iOS 4a028ac8
 * `groupEpochsBeforeCatchUp`): a group the walk brings a newer epoch for has its messages read again.
 */
internal class GroupsAwaitingRoot(private val context: Context) {
    private val prefs by lazy { context.getSharedPreferences("kachat_group_awaiting_root", Context.MODE_PRIVATE) }
    /** prefs key -> (wallet, map) last read or written. */
    private val loaded = HashMap<String, Pair<String, Map<String, Long>>>()

    private fun load(prefsKey: String, wallet: String): Map<String, Long> {
        loaded[prefsKey]?.let { if (it.first == wallet) return it.second }
        val map = prefs.getString(prefsKey, null)?.let { text ->
            runCatching {
                val json = JSONObject(text)
                json.keys().asSequence().associateWith { json.getLong(it) }
            }.getOrNull()
        }.orEmpty()
        loaded[prefsKey] = wallet to map
        return map
    }

    private fun save(prefsKey: String, wallet: String, map: Map<String, Long>) {
        loaded[prefsKey] = wallet to map
        if (map.isEmpty()) prefs.edit().remove(prefsKey).apply() else prefs.edit().putString(prefsKey, JSONObject(map).toString()).apply()
    }

    // the awaited epochs keep their old key (a build before this one saved them there)
    private fun newerKey(wallet: String) = wallet
    private fun laterKey(wallet: String) = "later|$wallet"
    private fun beforeKey(wallet: String) = "before|$wallet"

    /** Group id -> the epoch awaited. One saved by an older build from a made-up epoch is dropped by [dropUnreachable]. */
    @Synchronized
    fun waiting(wallet: String): Map<String, Long> = load(newerKey(wallet), wallet)

    /**
     * A message of [groupId] was turned away for [epoch] while [currentEpoch] is held: noted only within the window, the lowest
     * awaited first and the next lowest behind it (iOS `noteAwaitingNewerRoot`).
     */
    @Synchronized
    fun turnedAway(wallet: String, groupId: String, epoch: Long, currentEpoch: Long) {
        val top = top(currentEpoch)
        if (epoch <= currentEpoch || epoch > top) return
        awaiting(wallet, groupId, epoch, currentEpoch)
    }

    /** [groupId]'s messages of [epoch] are read again, the epoch held or an earlier one too: another root came for it (iOS
     *  02665da9 `noteAwaitingRoot`, audit 2027-01-01). */
    @Synchronized
    fun awaiting(wallet: String, groupId: String, epoch: Long, currentEpoch: Long) {
        val top = top(currentEpoch)
        val newer = load(newerKey(wallet), wallet)
        val later = load(laterKey(wallet), wallet)
        val lowest = (listOfNotNull(newer[groupId], later[groupId]).filter { it <= top } + epoch).distinct().sorted()
        val nextNewer = newer + (groupId to lowest[0])
        val nextLater = if (lowest.size > 1) later + (groupId to lowest[1]) else later - groupId
        if (nextNewer != newer) save(newerKey(wallet), wallet, nextNewer)
        if (nextLater != later) save(laterKey(wallet), wallet, nextLater)
    }

    /**
     * Read again with the keys of [epoch]: the awaited epoch is done, unless a higher one was noted meanwhile; the one waiting
     * behind it is awaited next. Returns the epoch now awaited, or null when none is.
     */
    @Synchronized
    fun reread(wallet: String, groupId: String, epoch: Long): Long? {
        val newer = load(newerKey(wallet), wallet)
        val need = newer[groupId] ?: return null
        if (epoch < need) return need
        val later = load(laterKey(wallet), wallet)
        val next = later[groupId]?.takeIf { it > need }
        save(newerKey(wallet), wallet, if (next != null) newer + (groupId to next) else newer - groupId)
        if (groupId in later) save(laterKey(wallet), wallet, later - groupId)
        return next
    }

    /** An awaited epoch past the window above [currentEpoch]: saved by an older build from a sender's made-up epoch, never
     *  reached (iOS `rereadGroupsWithLateRoots`, audit 2026-12-21 M3). Returns whether it was dropped. */
    @Synchronized
    fun dropUnreachable(wallet: String, groupId: String, currentEpoch: Long): Boolean {
        val newer = load(newerKey(wallet), wallet)
        val need = newer[groupId] ?: return false
        if (need <= top(currentEpoch)) return false
        save(newerKey(wallet), wallet, newer - groupId)
        return true
    }

    /** The groups' epochs before the quantum-safe group catch-up's walk. */
    @Synchronized
    fun epochsBeforeCatchUp(wallet: String): Map<String, Long> = load(beforeKey(wallet), wallet)

    @Synchronized
    fun setEpochsBeforeCatchUp(wallet: String, epochs: Map<String, Long>) {
        save(beforeKey(wallet), wallet, epochs)
    }

    /**
     * After a control read of the walk (iOS 4a028ac8 `noteEpochsFromQuantumSafeCatchUp`): a group whose epoch moved on from the
     * one held before awaits it, so its messages turned away unnoted (by an older K, which kept no list) are read again.
     * [current] gives a group's epoch held now, or null.
     */
    @Synchronized
    fun noteEpochsMoved(wallet: String, current: (String) -> Long?) {
        val before = load(beforeKey(wallet), wallet)
        if (before.isEmpty()) return
        val nextBefore = HashMap(before)
        var newer = load(newerKey(wallet), wallet)
        for ((groupId, held) in before) {
            val now = current(groupId) ?: continue
            if (now <= held) continue
            nextBefore[groupId] = now
            // one held past the window is a sender's made-up epoch, never kept over this (audit 2026-12-21 M3)
            val waiting = newer[groupId]?.takeIf { it <= top(now) }
            newer = newer + (groupId to maxOf(waiting ?: 0L, now))
        }
        save(newerKey(wallet), wallet, newer)
        save(beforeKey(wallet), wallet, nextBefore)
    }

    @Synchronized
    fun clear(wallet: String) {
        save(newerKey(wallet), wallet, emptyMap())
        save(laterKey(wallet), wallet, emptyMap())
        save(beforeKey(wallet), wallet, emptyMap())
    }

    companion object {
        /** How far above the epoch held a turned-away message's epoch is believed (iOS `lateRootEpochWindow`). */
        const val EPOCH_WINDOW = 8L

        /** The highest epoch believed above [currentEpoch] (iOS `lateRootTop`). */
        fun top(currentEpoch: Long): Long =
            if (currentEpoch > Long.MAX_VALUE - EPOCH_WINDOW) Long.MAX_VALUE else currentEpoch + EPOCH_WINDOW
    }
}
