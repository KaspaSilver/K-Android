package com.kachat.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/**
 * Forces a Compose `Dialog`'s window to be truly full-screen: MATCH_PARENT, resized for the
 * keyboard, over the status and navigation bars and into the display cutout, so the content pads
 * itself with the real insets. Call it first inside the dialog's content. Shared by KaPosts'
 * overlays and the Buy / Swap covers ([com.kachat.app.ui.screens.tokens.FullScreenCoverDialog]).
 *
 * `usePlatformDefaultWidth = false` does NOT give the dialog a MATCH_PARENT window: `DialogLayout`
 * measures its content against `Configuration.screenHeightDp` and then calls
 * `window.setLayout(child.measuredWidth, child.measuredHeight)`, so the window is only as big as
 * the content it just measured. Under this app's enforced edge-to-edge (targetSdk 36) that lands
 * the window short of the content, and the bottom of the content is clipped off the screen.
 *
 * Without `layoutInDisplayCutoutMode = ALWAYS`, a phone with a camera cutout puts the window a
 * status bar lower while it keeps the full screen height, so its bottom (Cancel / Continue, the
 * dock copy) hangs off the screen (Settings > KaPost, 2026-11-25; Buy Kaspa > Debit Card in the
 * owner's photo, 2026-11-29).
 */
@Composable
fun ForceFullScreenDialogWindow() {
    val view = LocalView.current
    // LaunchedEffect, NOT SideEffect: these window attributes only need setting once per
    // dialog. As a SideEffect this re-ran after EVERY recomposition — in the composer
    // dialogs that meant a WindowManager relayout + soft-input re-assert per keystroke,
    // which is real typing lag under an attached IME.
    LaunchedEffect(Unit) {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@LaunchedEffect
        window.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
        )
        // Deprecated from API 30, where setDecorFitsSystemWindows(false) below plus the IME inset
        // supersede it - still the only thing that resizes the window for the keyboard on this
        // app's minSdk 26..29 range, so both are set.
        @Suppress("DEPRECATION")
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        // A dialog window is still fitted between the status and navigation bars by default
        // (frame 132..2337 on a 2400 px screen) while its content is laid out for the whole
        // screen, so everything sat a status bar lower and the dock copy at the bottom went half
        // off the screen (Settings > KaPost, a poster's profile; 2026-11-25 emulator sweep). The
        // window covers the bars, as the app's own window does, and the content pads itself
        // with the real insets ([KaPostsOverlayInsets], the dock's navigationBarsPadding).
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window.attributes = window.attributes.apply {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode =
                    android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        } else {
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            // Android 9-10 phones with a cutout: the same shift, fixed the same way (ALWAYS is 30+)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode =
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
        }
    }
}
