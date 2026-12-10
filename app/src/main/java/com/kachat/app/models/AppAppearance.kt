package com.kachat.app.models

/**
 * App-wide appearance, iOS's `AppAppearance` (Models.swift; back since iOS 63daa3ed, owner
 * 2026-12-10, after K was dark only from 2026-12-03): [SYSTEM] (the default) follows the device's
 * own light/dark setting, [LIGHT] and [DARK] force one whatever the device is set to. Stored as this
 * enum's `name` (see AppSettingsRepository.KEY_APPEARANCE).
 */
enum class AppAppearance {
    SYSTEM,
    LIGHT,
    DARK;

    /** Whether the app draws dark, given what the device is set to. */
    fun isDark(systemIsDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemIsDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** The stored value, or null for nothing (or anything else) stored. */
        fun fromName(name: String?): AppAppearance? = entries.firstOrNull { it.name == name }
    }
}
