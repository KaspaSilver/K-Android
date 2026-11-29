package com.kachat.app.services

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Whether push has proven itself for one kind of traffic (rooms, groups), not just for being
 * registered (iOS e0ecf6ec `PushKindReliability`, audit 2026-11-29). The room sweep and the group
 * pass slowed to every 5 minutes on [PushState.isActive] alone, so a room or group whose pushes
 * never came was read only every 5 minutes.
 *
 * A message the pass finds itself, not our own, in traffic the push covers, is checked against the
 * push ledger ([PushArrivalRecord], which the FCM handler writes for every push, the ones the
 * system draws itself too) once [GRACE_MS] have passed since it was mined; no push is a miss.
 * [MISSES_TO_DISTRUST] misses in a row make the kind unreliable (every beat again) until a push of
 * that kind is seen ([notePush], or a found message the ledger has). In memory only: a launch
 * starts by trusting push as before. It can only speed a pass up.
 */
class PushKindReliability internal constructor(private val name: String) {
    private var misses = 0
    /** Messages already judged (or waiting to be), so overlapping passes count each once. */
    private val judged = HashMap<String, Long>()
    /** Pushes K saw itself, for one the ledger didn't get to record. */
    private val seenPushTxIds = HashMap<String, Long>()

    val isReliable: Boolean @Synchronized get() = misses < MISSES_TO_DISTRUST

    /** A push of this kind reached the phone (its message's txid when known). */
    @Synchronized
    fun notePush(txId: String? = null, nowMs: Long = System.currentTimeMillis()) {
        val key = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (key != null) {
            if (seenPushTxIds.size > CAP) seenPushTxIds.entries.removeAll { nowMs - it.value >= MAX_AGE_MS }
            seenPushTxIds[key] = nowMs
        }
        if (misses >= MISSES_TO_DISTRUST) log("$name: a push arrived, trusted again")
        misses = 0
    }

    /** Forget the count (account switch, sign-out). */
    @Synchronized
    fun reset() {
        misses = 0
        judged.clear()
        seenPushTxIds.clear()
    }

    /**
     * A message (not our own) the pass found in traffic the push should have announced. After the
     * grace, [pushArrived] (the ledger) says whether its push came.
     */
    fun noteFound(txId: String, blockTimeMs: Long, pushArrived: (String) -> Boolean) {
        val nowMs = System.currentTimeMillis()
        val wait = admit(txId, blockTimeMs, nowMs) ?: return
        val key = txId.trim().lowercase()
        scope.launch {
            if (wait > 0) delay(wait)
            val came = synchronized(this@PushKindReliability) { seenPushTxIds.containsKey(key) } ||
                runCatching { pushArrived(key) }.getOrDefault(true)
            settle(came)
        }
    }

    /** How long to wait before judging [txId], or null when it isn't judged: no id or time,
     *  too old to say anything, or already judged. */
    @Synchronized
    internal fun admit(txId: String, blockTimeMs: Long, nowMs: Long): Long? {
        val key = txId.trim().lowercase()
        if (key.isEmpty() || blockTimeMs <= 0L) return null
        val age = nowMs - blockTimeMs
        if (age >= MAX_AGE_MS || judged.containsKey(key)) return null
        if (judged.size > CAP) judged.entries.removeAll { nowMs - it.value >= MAX_AGE_MS }
        judged[key] = nowMs
        return maxOf(0L, GRACE_MS - age)
    }

    /** The verdict on one judged message: its push came, or it is a miss. */
    @Synchronized
    internal fun settle(pushCame: Boolean) {
        if (pushCame) {
            notePush()
            return
        }
        misses += 1
        if (misses == MISSES_TO_DISTRUST) log("$name: $misses messages with no push, back to every beat")
    }

    private fun log(text: String) {
        runCatching { Log.i(TAG, text) }
    }

    companion object {
        private const val TAG = "PushKind"
        /** How long after a message was mined its push may take. */
        internal const val GRACE_MS = 60_000L
        /** Older than this, the push may have come before the ledger's window or before the
         *  registration: says nothing. */
        internal const val MAX_AGE_MS = 15 * 60_000L
        internal const val MISSES_TO_DISTRUST = 3
        private const val CAP = 300

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        val rooms = PushKindReliability("rooms")
        val groups = PushKindReliability("groups")
    }
}
