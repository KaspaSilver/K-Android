package com.kachat.app.services.publicchats

/**
 * Rows a room's indexer served late (iOS e0ecf6ec `noteLateUnread`, audit 2026-11-29): a message
 * that arrives after the room was read but carries a block time older than its read marker was
 * never counted, since unread is "newer than the marker". Such a row is held by id in the read
 * state ([com.kachat.app.services.BroadcastReadStateStore.State.lateUnread]) and counted until
 * the room is read.
 */
object RoomLateUnread {
    /** How far before the marker a newly arrived row still counts as late rather than history
     *  paged in (a room's last 30 days load on joining and as you scroll up). */
    const val WINDOW_MS = 10 * 60 * 1000L
    const val CAP_PER_ROOM = 200

    /**
     * Whether a row just stored is late: the room has a marker, the row is at most [WINDOW_MS]
     * older than it (and not newer, which counts anyway), from after joining, not ours, not a
     * service or machinery room, not a reaction / edit / delete, and the room isn't open.
     */
    fun isLate(
        blockTimeMs: Long,
        markerMs: Long?,
        joinedAtMs: Long,
        isOwn: Boolean,
        isViewing: Boolean,
        isControlEnvelope: Boolean,
        isServiceOrHiddenRoom: Boolean,
    ): Boolean {
        val marker = markerMs ?: return false
        if (blockTimeMs > marker || blockTimeMs <= marker - WINDOW_MS) return false
        if (blockTimeMs < joinedAtMs) return false
        return !isOwn && !isViewing && !isControlEnvelope && !isServiceOrHiddenRoom
    }

    /** [held] with [ids] added, never past [CAP_PER_ROOM]. */
    fun added(held: Set<String>, ids: Collection<String>): Set<String> {
        if (held.size >= CAP_PER_ROOM) return held
        val next = LinkedHashSet(held)
        for (id in ids) {
            if (next.size >= CAP_PER_ROOM) break
            next.add(id)
        }
        return next
    }
}
