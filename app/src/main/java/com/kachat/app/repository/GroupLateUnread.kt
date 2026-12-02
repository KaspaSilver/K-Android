package com.kachat.app.repository

/**
 * A group's read marker and the messages that arrive late under it (iOS 46bde0ad
 * `groupLateUnread`, audit 2026-12-01-3 C2, as rooms' [com.kachat.app.services.publicchats.RoomLateUnread]).
 *
 * The marker is the newest incoming block time read, never the phone's clock: unread compares
 * block times, so a clock ahead of the chain swallowed a message mined just after reading. A
 * message the indexer or a member's history serves after the group was read, with a block time
 * at or before the marker, was never counted; such a message is held by txId per group, per
 * wallet, and counted until the group is read.
 */
object GroupLateUnread {
    /** How far before the marker a newly arrived message still counts as late rather than
     *  history paged in. */
    const val WINDOW_MS = 10 * 60 * 1000L
    const val CAP_PER_GROUP = 200
    /** iOS `kachat_group_late_unread` (per wallet): one entry per wallet, group -> txIds. */
    const val PREFS = "kachat_group_late_unread"

    /**
     * Whether a just-stored message is late: incoming, the group has a marker, the message is at
     * or before it but at most [WINDOW_MS] older, the group isn't on screen, and it isn't history
     * from before this wallet was imported here ([isBackfill]).
     */
    fun isLate(
        blockTimeMs: Long,
        markerMs: Long?,
        isOutgoing: Boolean,
        isViewing: Boolean,
        isBackfill: Boolean,
    ): Boolean {
        val marker = markerMs ?: return false
        if (isOutgoing || isViewing || isBackfill) return false
        return blockTimeMs <= marker && blockTimeMs > marker - WINDOW_MS
    }

    /** [held] with [txId] added, never past [CAP_PER_GROUP]. */
    fun added(held: Set<String>, txId: String): Set<String> =
        if (held.size >= CAP_PER_GROUP || txId in held) held else held + txId

    /**
     * Where reading a group puts its marker: the newest incoming block time shown, or [nowMs]
     * with nothing loaded; never backward of [previousMs].
     */
    fun readMarker(previousMs: Long?, newestIncomingMs: Long?, nowMs: Long): Long {
        val marker = newestIncomingMs?.takeIf { it > 0 } ?: nowMs
        return if (previousMs != null && previousMs > marker) previousMs else marker
    }
}
