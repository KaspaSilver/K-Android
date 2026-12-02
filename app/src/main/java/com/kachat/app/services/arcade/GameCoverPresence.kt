package com.kachat.app.services.arcade

import android.os.Handler
import android.os.Looper

/**
 * Game screens on screen (an arcade round and the KaPost composer over it, a 1:1 chess board, the
 * tournament waiting room, a tournament or 1v1 arena board you play on, a bot's board and its
 * composer). An Explorer link ([com.kachat.app.services.explorer.ExplorerDeepLink.open]), which
 * any app can send, closes what's open and switches to the Explorer; while one of these is up it
 * waits for the game to close instead, so it never ends a run (iOS 5d9bb760 `GameCoverPresence`,
 * audit 2026-12-01 L17; iOS 46bde0ad, audit 2026-12-01-2 L26, L27).
 */
object GameCoverPresence {
    private val open = HashSet<String>()
    private val waiting = ArrayList<() -> Unit>()

    /** Runs [action] after [delayMs] on the main thread; replaced in unit tests. */
    internal var runLater: (delayMs: Long, action: () -> Unit) -> Unit = { delayMs, action ->
        Handler(Looper.getMainLooper()).postDelayed(action, delayMs)
    }

    val isUp: Boolean get() = synchronized(this) { open.isNotEmpty() }

    /** Bumped on every [set] of an id: a held release lands only if nothing set it since. */
    private val generation = HashMap<String, Int>()

    /**
     * A game screen [id] came up or went. [holdingMs]: going down only after that long, unless
     * the id is set again first. For a screen handing over to the next part of the game (the
     * waiting room to the board, a composer back to its game), so a queued link doesn't slip in
     * between (iOS 46bde0ad `set(_:up:holding:)`).
     */
    fun set(id: String, up: Boolean, holdingMs: Long = 0L) {
        val mine = synchronized(this) {
            val next = (generation[id] ?: 0) + 1
            generation[id] = next
            if (!up && holdingMs > 0 && id in open) next else null
        }
        if (mine == null) {
            applyPresence(id, up)
            return
        }
        runLater(holdingMs) {
            if (synchronized(this) { generation[id] == mine }) applyPresence(id, up = false)
        }
    }

    private fun applyPresence(id: String, up: Boolean) {
        val run = synchronized(this) {
            if (up) open.add(id) else open.remove(id)
            if (open.isNotEmpty() || waiting.isEmpty()) null else waiting.toList().also { waiting.clear() }
        } ?: return
        // after the screen's own closing; a game opened meanwhile holds them again
        runLater(500L) { for (action in run) afterGames(action) }
    }

    /**
     * One screen's hold whose id can change under it: the tournament board whose next round opens
     * in place with a new game id. The old id is released by name rather than recomputed, or it
     * held every Explorer link for the session; the new one is set first, so there's no moment
     * with no game up (iOS 46bde0ad, audit 2026-12-01-3 P3).
     */
    class Hold(private val holdingMs: Long = 1_000L) {
        private var held: String? = null

        fun update(id: String, up: Boolean) {
            set(id, up, holdingMs)
            val old = held
            if (old != null && old != id) set(old, up = false)
            held = if (up) id else null
        }

        /** The screen is gone: whatever it holds goes down (held a beat, as [update] does). */
        fun release() {
            held?.let { set(it, up = false, holdingMs = holdingMs) }
            held = null
        }
    }

    /** Runs [action] now, or once no game screen is up. */
    fun afterGames(action: () -> Unit) {
        val held = synchronized(this) { open.isNotEmpty().also { if (it) waiting.add(action) } }
        if (!held) action()
    }
}
