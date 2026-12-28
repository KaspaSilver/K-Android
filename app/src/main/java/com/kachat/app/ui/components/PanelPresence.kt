package com.kachat.app.ui.components

import java.lang.ref.WeakReference

/** Something that draws one of the app's panels, and whether it's up now. */
interface PanelHolder {
    val isPanelUp: Boolean
    /** It's up, and only one of its choices closes it (iOS f4e704f4 `mustAnswer`). */
    val mustAnswer: Boolean get() = false
}

/**
 * One panel at a time, app-wide (iOS b4ca4a7b `PanelPresence`, audit 2026-12-05-2 M11): without it a bar
 * button's panel could open over another one already up (a room's sender panel, then the bell; chess'
 * Resign, then Back). A [PanelMenu], a [FloatingActionMenu] or a [PanelQuestion] that tries to open while
 * another is up is refused; a notice still shows. KaPost's own panels ([PanelQuestion] with `alwaysShows`)
 * aren't held back. Main thread only. The holder is held weakly: one gone away holds nothing up.
 */
object PanelPresence {
    private var holder: WeakReference<PanelHolder>? = null

    /** True when [who] may show its panel: nothing else is up (or it's [who]'s own). */
    fun claim(who: PanelHolder): Boolean {
        val current = holder?.get()
        if (current != null && current !== who && current.isPanelUp) return false
        holder = WeakReference(who)
        return true
    }

    fun release(who: PanelHolder) {
        if (holder?.get() === who) holder = null
    }

    /** A panel menu or question is up somewhere (the starter tips wait for it, iOS 1c54aa68, audit 2026-12-10 L1). */
    val isAnyUp: Boolean get() = holder?.get()?.isPanelUp == true

    /** A question drawn in its screen (a card's trash) is waiting for its answer: the dock around it stays where it is
     *  (iOS f4e704f4 `PanelGuard`; a [PanelQuestion] is in its own window, over the dock). */
    val mustAnswer: Boolean get() = holder?.get()?.mustAnswer == true

    /** For tests. */
    internal fun reset() {
        holder = null
    }
}

/** What a panel drawn by a composable (a question, an action button) holds its place with (iOS `PanelSlot`). */
class PanelSlot : PanelHolder {
    var isUp = false
    override val isPanelUp: Boolean get() = isUp
}
