package com.kachat.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * Draws [content] in the Dark theme's colours whatever K's Theme (iOS 1c54aa68 `darkViewer` / `cameraChrome`,
 * audit 2026-12-10-6 UI2): what sits over a camera or a black page (a scanner's bar and hint, a photo or avatar
 * viewer) keeps light text and dark glass, so it reads over the picture in Light too. [overDark] false leaves the
 * theme alone (a scanner asking for access, or refused, is on the themed page).
 */
@Composable
fun DarkViewer(overDark: Boolean = true, content: @Composable () -> Unit) {
    if (!overDark) {
        content()
        return
    }
    CompositionLocalProvider(LocalAppColors provides DarkAppColors, content = content)
}
