package com.kachat.app.ui

import android.app.UiModeManager
import android.content.Context
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate

/**
 * K is always dark, whatever the phone is set to (iOS 345a03c3, owner 2026-12-03; a Theme setting until
 * then). The theme, its window background and the launch screen are dark by themselves (themes.xml,
 * launch.xml) and Compose draws dark ([com.kachat.app.ui.theme.KaChatTheme]); this makes the app's own
 * night mode dark too, for what asks it: the system's pickers and prompts, web pages, `uiMode`.
 *
 * - Android 12+: `UiModeManager.setApplicationNightMode`, which the system keeps for the app. Anyone who
 *   had Light or System saved has it changed here at their first launch.
 * - Older: `AppCompatDelegate.setDefaultNightMode`, each launch, before the first window.
 *
 * MainActivity handles `uiMode` changes itself, so nothing is recreated when it does change.
 */
object WindowAppearance {
    fun applyDark(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // The same mode again changes no configuration, so nothing redraws.
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(UiModeManager.MODE_NIGHT_YES)
        } else if (AppCompatDelegate.getDefaultNightMode() != AppCompatDelegate.MODE_NIGHT_YES) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        }
    }
}
