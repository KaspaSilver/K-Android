package com.kachat.app.services.publicchats

/**
 * What an empty room shows (iOS 1c54aa68 `PublicChatChannelView.emptyState`, audit 2026-12-10-5 M9:
 * loading and an outage both read as an empty room): a spinner until its indexer first answers,
 * "Couldn't load this room's history." with Try Again when that indexer isn't answering (or still
 * hasn't after [LOAD_LIMIT_MS]), else "No messages yet". A room with no indexer is just empty.
 */
enum class RoomEmptyState {
    LOADING,
    FAILED,
    EMPTY;

    companion object {
        /** How long the spinner waits for a first answer before it says the history didn't load. */
        const val LOAD_LIMIT_MS = 30_000L

        fun of(indexed: Boolean, unreachable: Boolean, answered: Boolean, shownForMs: Long): RoomEmptyState = when {
            indexed && (unreachable || (!answered && shownForMs > LOAD_LIMIT_MS)) -> FAILED
            indexed && !answered -> LOADING
            else -> EMPTY
        }
    }
}

/**
 * Delete for Everyone in a room, one per message at a time, and none again for 10 minutes after one
 * whose outcome is unknown: it may still land (iOS 1c54aa68 `deletesInFlight` / `deletesMaybeSent`,
 * audit 2026-12-10-4 M8). Keys are the message's txId, lowercased.
 */
class RoomDeleteGuard(private val holdMs: Long = 10 * 60_000L) {
    private val inFlight = HashSet<String>()
    private val maybeSent = HashMap<String, Pair<String, Long>>()

    /** The unknown-outcome delete's txId still holding [target] back, if any. */
    @Synchronized
    fun heldBy(target: String, nowMs: Long): String? {
        val key = target.lowercase()
        val held = maybeSent[key] ?: return null
        if (nowMs - held.second < holdMs) return held.first
        maybeSent.remove(key)
        return null
    }

    /** Claims [target] for one delete; false when one is already on its way. */
    @Synchronized
    fun begin(target: String): Boolean = inFlight.add(target.lowercase())

    @Synchronized
    fun end(target: String) {
        inFlight.remove(target.lowercase())
    }

    @Synchronized
    fun noteUnknownOutcome(target: String, deleteTxId: String, nowMs: Long) {
        maybeSent[target.lowercase()] = deleteTxId to nowMs
    }
}
