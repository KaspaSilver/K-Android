package com.kachat.app.services

import android.content.Context
import com.kachat.app.R

/**
 * Settings > Notifications > Show in Notifications (iOS `NotificationPrivacy`, owner 2026-12-19): how much of a
 * notification the phone keeps. Push content reaches the phone sealed either way; this is about the lock screen, the
 * notification history Android keeps outside K, and what reads it on the phone. One rule for every notification K
 * posts, pushes and its own alike, so nothing shows more than the setting says.
 */
object NotificationPrivacy {
    enum class Preview(val raw: String, val labelRes: Int) {
        /** Who it's from and what it says. */
        NAME_AND_MESSAGE("full", R.string.qs56_name_and_message),
        /** Who it's from (and the group or room), never what it says. The default. */
        NAME_ONLY("name", R.string.qs56_name_only),
        /** Only that K has something: "K", "New message". */
        NOTHING("none", R.string.qs56_nothing),
    }

    private const val PREFS = "kachat_notification_privacy"
    const val KEY = "shared_notification_preview"

    @Volatile private var memory: Preview? = null

    fun current(context: Context): Preview {
        memory?.let { return it }
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        return (Preview.entries.firstOrNull { it.raw == raw } ?: Preview.NAME_ONLY).also { memory = it }
    }

    fun set(context: Context, value: Preview) {
        memory = value
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, value.raw).apply()
    }

    /** What a notification shows once the setting is applied. */
    data class Shown(
        val title: String,
        val text: String,
        /** The group or room a sender is in (the sub-text): kept unless Nothing. */
        val keepsSubText: Boolean,
        /** A sender's picture may show. */
        val showsSender: Boolean,
        /** The text is still the notification's own (Name and Message). */
        val keepsText: Boolean,
    )

    /**
     * [title] and [text] as the setting allows. [isMessage]: a chat, a group, a room, a request or a gift request (those
     * say "New message", everything else "New notification"). Nothing else (sound, what a tap opens) changes.
     */
    fun applied(context: Context, title: String, text: String, isMessage: Boolean): Shown {
        val preview = current(context)
        // nothing to hide: an empty notification stays as it is
        if (preview == Preview.NAME_AND_MESSAGE || (title.isEmpty() && text.isEmpty())) {
            return Shown(title, text, keepsSubText = true, showsSender = true, keepsText = true)
        }
        val app = runCatching { com.kachat.app.util.AppText.context() }.getOrDefault(context)
        val generic = app.getString(if (isMessage) R.string.qs56_new_message else R.string.qs56_new_notification)
        return when (preview) {
            // the title is who (or what) it's from, the sub-text the group or room a sender is in
            Preview.NAME_ONLY -> Shown(title, generic, keepsSubText = true, showsSender = true, keepsText = false)
            else -> Shown("K", generic, keepsSubText = false, showsSender = false, keepsText = false)
        }
    }
}
