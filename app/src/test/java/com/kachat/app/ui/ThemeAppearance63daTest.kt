package com.kachat.app.ui

import android.app.UiModeManager
import androidx.appcompat.app.AppCompatDelegate
import com.kachat.app.models.AppAppearance
import com.kachat.app.repository.AppSettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings > Appearance > Theme (iOS 63daa3ed, owner 2026-12-10): System, Light or Dark. */
class ThemeAppearance63daTest {

    @Test
    fun `the stored value reads back, and nothing or anything unknown is System`() {
        AppAppearance.entries.forEach { assertEquals(it, AppSettingsRepository.storedAppearance(it.name)) }
        assertEquals(AppAppearance.SYSTEM, AppSettingsRepository.storedAppearance(null))
        assertEquals(AppAppearance.SYSTEM, AppSettingsRepository.storedAppearance(""))
        assertEquals(AppAppearance.SYSTEM, AppSettingsRepository.storedAppearance("dark"))
        assertEquals(AppAppearance.SYSTEM, AppSettingsRepository.storedAppearance("BLUE"))
    }

    @Test
    fun `System follows the phone, Light and Dark force one`() {
        assertTrue(AppAppearance.SYSTEM.isDark(systemIsDark = true))
        assertFalse(AppAppearance.SYSTEM.isDark(systemIsDark = false))
        assertFalse(AppAppearance.LIGHT.isDark(systemIsDark = true))
        assertTrue(AppAppearance.DARK.isDark(systemIsDark = false))
    }

    @Test
    fun `the Theme maps to the window's night mode`() {
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, WindowAppearance.uiModeNightMode(AppAppearance.SYSTEM))
        assertEquals(UiModeManager.MODE_NIGHT_NO, WindowAppearance.uiModeNightMode(AppAppearance.LIGHT))
        assertEquals(UiModeManager.MODE_NIGHT_YES, WindowAppearance.uiModeNightMode(AppAppearance.DARK))
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, WindowAppearance.appCompatNightMode(AppAppearance.SYSTEM))
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, WindowAppearance.appCompatNightMode(AppAppearance.LIGHT))
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, WindowAppearance.appCompatNightMode(AppAppearance.DARK))
    }
}
