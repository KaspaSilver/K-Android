package com.kachat.app.services.publicchats

/**
 * Rooms a push came for while K was open whose message wasn't served yet when the push's fetch
 * ([com.kachat.app.repository.BroadcastRepository.fetchBeforePushBanner]) gave up (iOS e0ecf6ec
 * `pushedRoomWindows`, audit 2026-11-29): read on every beat of the closed-room sweep until the
 * message is in, or the window ends. With push pacing the room otherwise waited up to 5 minutes.
 * Another push for the room extends its window. Cleared on an account switch.
 */
class PushedRoomWindows {
    private data class Entry(val untilMs: Long, val txIds: Set<String>)

    private val windows = HashMap<String, Entry>()

    /** Opens (or extends) [channel]'s window for [lengthMs], waiting for [txId] when it has one. */
    @Synchronized
    fun open(channel: String, txId: String?, nowMs: Long, lengthMs: Long) {
        val entry = windows[channel] ?: Entry(Long.MIN_VALUE, emptySet())
        val until = maxOf(entry.untilMs, nowMs + lengthMs)
        val id = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        windows[channel] = Entry(until, if (id != null) entry.txIds + id else entry.txIds)
    }

    /** The rooms whose window is still open; ended ones are dropped. */
    @Synchronized
    fun live(nowMs: Long): Set<String> {
        windows.entries.removeAll { it.value.untilMs <= nowMs }
        return windows.keys.toSet()
    }

    /** The messages [channel]'s window still waits for, or null when it has none to wait for
     *  (no window, or a push with no txid, which runs until the window ends). */
    @Synchronized
    fun waitingFor(channel: String): Set<String>? = windows[channel]?.txIds?.takeIf { it.isNotEmpty() }

    /** [held] of [channel]'s awaited messages are in the store now: the window ends once none is
     *  left (iOS `settlePushedRoomWindow`). */
    @Synchronized
    fun settle(channel: String, held: Set<String>) {
        val entry = windows[channel] ?: return
        if (entry.txIds.isEmpty()) return
        val waiting = entry.txIds - held.map { it.lowercase() }.toSet()
        if (waiting.isEmpty()) windows.remove(channel) else windows[channel] = entry.copy(txIds = waiting)
    }

    @Synchronized
    fun clear() = windows.clear()

    companion object {
        /** At least one beat falls inside the window (a beat is 30 s, 60 s on a metered path). */
        fun windowLengthMs(beatMs: Long): Long = maxOf(30_000L, beatMs) + 5_000L
    }
}
