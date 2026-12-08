package com.kachat.app.ui.components

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The keyboard's last height, for the panels that take its place under a composer (the Network
 * Fee panel in 1:1 chats, groups, rooms and Posts; owner, 2026-12-08, iOS 7d3fc478
 * `KeyboardHeightMemory`). Followed from launch ([Track] at the app's root), so the first group,
 * room or Posts panel has it too (audit 2026-12-08 L7).
 */
object KeyboardHeightMemory {
    /** The keyboard's height, its bottom inset (the navigation bar) included, in dp; null until one
     *  was seen. */
    @Volatile
    var lastDp: Float? = null
        private set

    /** A keyboard of [heightDp] came up; a small one (a hardware keyboard's bar) is no keyboard. */
    fun noted(heightDp: Float) {
        if (heightDp > 150f) lastDp = heightDp
    }

    /**
     * The panel's whole height, its bottom inset included: the keyboard's, or a phone's usual one
     * until a keyboard was seen; never less than its slim steps need, and a little over the
     * keyboard, so Cancel and Done sit under the keypad (iOS `panelHeight`:
     * `max(330, keyboard - bottom + 30)` above the bottom inset).
     */
    fun panelHeightDp(lastKeyboardDp: Float?, screenHeightDp: Float, bottomInsetDp: Float): Float {
        val keyboard = lastKeyboardDp ?: (if (screenHeightDp >= 800f) 336f else 260f)
        return maxOf(330f + bottomInsetDp, keyboard + 30f)
    }

    /** Notes the keyboard's height whenever it's up. Called once, at the app's root. */
    @Composable
    fun Track() {
        val density = LocalDensity.current
        val imeBottom = WindowInsets.ime.getBottom(density)
        LaunchedEffect(imeBottom) {
            if (imeBottom > 0) noted(with(density) { imeBottom.toDp().value })
        }
    }

    /** [panelHeightDp] for this screen. */
    @Composable
    fun panelHeight(): Dp {
        val density = LocalDensity.current
        val bottom = with(density) { WindowInsets.navigationBars.getBottom(density).toDp().value }
        val screen = LocalConfiguration.current.screenHeightDp.toFloat()
        return panelHeightDp(lastDp, screen, bottom).dp
    }
}
