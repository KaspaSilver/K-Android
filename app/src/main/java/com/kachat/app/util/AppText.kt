package com.kachat.app.util

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate

/**
 * A string resource in the language chosen in Settings > Language, from anywhere: a composable, a
 * click handler or a toast. Settings > Language recreates the activity, so what's on screen re-reads
 * it. The text ported from KaPay (`strings_kapay.xml`: Portfolio, Cold Storage, Trestly) goes
 * through this, the way iOS's goes through `AppLocalization`.
 *
 * [init] runs at app start (KaChatApplication) and again from each ported screen's entry point, so
 * it is set before any of that text is read.
 */
object AppText {
    @Volatile private var app: Context? = null
    private var cachedTag: String? = null
    private var cachedContext: Context? = null

    fun init(context: Context) {
        if (app == null) app = context.applicationContext ?: context
    }

    /** The language picked in Settings > Language, copied for a process with no activity (iOS
     *  5d9bb760 `shared_app_language`, audit 2026-12-01 M11). Below Android 13, AppCompat reads the
     *  stored choice only once an activity starts, so a push handled in a cold process (FCM, the
     *  sync worker) read it as "none" and spoke the phone's language. */
    private const val LANGUAGE_PREFS = "kachat_app_language"
    private const val LANGUAGE_KEY = "shared_app_language"
    private var mirroredTag: String? = null

    /** Records [tag] ("" = follow the phone) for [context]'s fallback. Settings > Language calls it
     *  as it applies a choice; [context] also copies any choice AppCompat reports. */
    @Synchronized
    fun rememberLanguage(tag: String) {
        val base = app ?: return
        if (mirroredTag == tag) return
        mirroredTag = tag
        runCatching {
            base.getSharedPreferences(LANGUAGE_PREFS, Context.MODE_PRIVATE).edit().apply {
                if (tag.isEmpty()) remove(LANGUAGE_KEY) else putString(LANGUAGE_KEY, tag)
            }.apply()
        }
    }

    private fun storedLanguage(base: Context): String {
        mirroredTag?.let { return it }
        return runCatching {
            base.getSharedPreferences(LANGUAGE_PREFS, Context.MODE_PRIVATE).getString(LANGUAGE_KEY, null)
        }.getOrNull().orEmpty().also { mirroredTag = it }
    }

    @Synchronized
    fun context(): Context {
        val base = app ?: error("AppText.init wasn't called")
        var locales = AppCompatDelegate.getApplicationLocales()
        var tag = locales.toLanguageTags()
        if (tag.isNotEmpty()) {
            rememberLanguage(tag)
        } else if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            // No activity yet in this process: the copy (M11). From 13 on the system holds it.
            tag = storedLanguage(base)
            if (tag.isNotEmpty()) locales = androidx.core.os.LocaleListCompat.forLanguageTags(tag)
        }
        // No choice made: the app's own resources already follow the phone's language.
        if (tag.isEmpty()) return base
        cachedContext?.let { if (cachedTag == tag) return it }
        val config = Configuration(base.resources.configuration)
        config.setLocales(locales.unwrap() as LocaleList)
        return base.createConfigurationContext(config).also {
            cachedTag = tag
            cachedContext = it
        }
    }

    /** For numbers and upper-casing inside a sentence (iOS `AppLocalization.locale`). */
    val locale: java.util.Locale
        get() = (if (app == null) null else context()).let { ctx ->
            ctx?.resources?.configuration?.locales?.takeIf { !it.isEmpty }?.get(0) ?: java.util.Locale.getDefault()
        }
}

/** See [AppText]. With no [args] the string is read as-is, never run through `String.format`, so a
 *  literal "99%" in a sentence can't throw (`getString(id, *emptyArray())` still formats). */
fun tr(@StringRes id: Int, vararg args: Any?): String = AppText.context().stringOrFormat(id, *args)

/** [Context.getString] that only formats when there is something to fill in. */
fun Context.stringOrFormat(@StringRes id: Int, vararg args: Any?): String =
    if (args.isEmpty()) getString(id) else getString(id, *args)
