package com.kachat.app.services

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * K has no Nextcloud of its own since 5.6 (iOS fda98c49 `NextcloudRetirement`, owner 2026-12-19): no connection, no
 * contacts sync, nothing sent through one. A Nextcloud link someone else sends still shows as a photo, video or voice
 * note ([LinkPreviewService]).
 *
 * What a connection left on this phone goes once: each saved login's app password is revoked on its server (owner:
 * "Revoke and forget"), then the login and every Nextcloud setting are deleted. Files on the server stay. A server
 * that can't be reached is tried again on later launches, and forgotten after the fifth.
 */
object NextcloudRetirement {
    private const val TAG = "NextcloudRetirement"

    /** The encrypted file older builds kept each account's login in, keys "<base>_<wallet hash>" (bare: pre-account). */
    private const val SECURE_PREFS_NAME = "nextcloud_secure_prefs"
    private val LOGIN_KEY_BASES = listOf(
        "server", "username", "app_password", "start_folder", "backup_folder", "auto_backup_enabled",
        "last_auto_backup_ms", "media_send_enabled", "talk_calls_available",
    )
    private const val LEGACY_FOLDER_PREFS = "kachat_nextcloud_k_folder_v1"
    private const val SYNC_WORK_NAME = "kachat_nextcloud_auto_sync"

    private const val TRIES_PREFS = "kachat_nextcloud_retire"
    private const val TRIES_KEY = "kachat_nextcloud_retire_tries"
    private const val MAX_TRIES = 5
    private const val LAST_TRY_KEY = "kachat_nextcloud_retire_last_try"
    /** At most one try counted a day: background launches and a phone offline for an afternoon don't use the five up
     *  (iOS audit 2026-12-19). */
    private const val TRY_GAP_MS = 20 * 3_600_000L

    private val running = AtomicBoolean(false)

    /** At launch. [dataStore] is the app's settings store, where the sync kept its per-account stamps. */
    fun run(context: Context, dataStore: DataStore<Preferences>) {
        if (!running.compareAndSet(false, true)) return
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                // the sync's 6-hourly job goes at once, whatever the server says
                runCatching { WorkManager.getInstance(app).cancelUniqueWork(SYNC_WORK_NAME) }
                retire(app, dataStore)
            } catch (e: Exception) {
                Log.w(TAG, "Retiring Nextcloud failed: ${e.message}")
            } finally {
                running.set(false)
            }
        }
    }

    private suspend fun retire(context: Context, dataStore: DataStore<Preferences>) {
        // The Keystore may refuse the file on this launch (hardened ROMs): it is left for a later one.
        val secure = com.kachat.app.util.StartupSafety.encryptedPrefsOrInMemory(context, SECURE_PREFS_NAME, TAG)
        val opened = secure !is com.kachat.app.util.InMemorySharedPreferences
        val logins = if (opened) storedLogins(secure.all) else emptyList()
        if (logins.isEmpty()) {
            if (opened) forgetSettings(context, dataStore)
            return
        }
        val tries = context.getSharedPreferences(TRIES_PREFS, Context.MODE_PRIVATE)
        var attempt = tries.getInt(TRIES_KEY, 0)
        val now = System.currentTimeMillis()
        if (now - tries.getLong(LAST_TRY_KEY, 0L) >= TRY_GAP_MS) {
            attempt += 1
            tries.edit().putInt(TRIES_KEY, attempt).putLong(LAST_TRY_KEY, now).apply()
        }
        var left = 0
        for (login in logins) {
            if (revoke(login) || attempt >= MAX_TRIES) {
                val editor = secure.edit()
                for (base in LOGIN_KEY_BASES) editor.remove(login.key(base))
                editor.commit()
            } else {
                left += 1
            }
        }
        if (left == 0) forgetSettings(context, dataStore)
    }

    /** A saved login: only what a revoke needs. [suffix] null is the pre-account entry. */
    private data class Login(val suffix: String?, val server: String?, val username: String?, val appPassword: String?) {
        fun key(base: String) = if (suffix == null) base else "${base}_$suffix"
    }

    /** The logins [keys] hold: each account's wallet hash suffix ("server_<suffix>", "app_password_<suffix>"), and
     *  null for the one bare pre-account entry. */
    internal fun storedLoginSuffixes(keys: Set<String>): List<String?> {
        val found = linkedSetOf<String?>()
        for (key in keys) {
            when {
                key == "server" || key == "app_password" -> found.add(null)
                key.startsWith("server_") -> found.add(key.removePrefix("server_"))
                key.startsWith("app_password_") -> found.add(key.removePrefix("app_password_"))
            }
        }
        return found.toList()
    }

    private fun storedLogins(all: Map<String, *>): List<Login> =
        storedLoginSuffixes(all.keys).map { suffix ->
            fun value(base: String) = all[if (suffix == null) base else "${base}_$suffix"] as? String
            Login(suffix, value("server"), value("username"), value("app_password"))
        }

    /** True when the server confirmed it (200) or answered 401 (that password no longer works). A login that can't be
     *  read has nothing to revoke, and one that isn't https is forgotten unsent: the password never goes in the clear, nor
     *  along a redirect (iOS audit 2026-12-19). */
    private fun revoke(login: Login): Boolean {
        val server = login.server?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: return true
        val username = login.username ?: return true
        val password = login.appPassword ?: return true
        val uri = runCatching { java.net.URI(server) }.getOrNull()
        if (uri?.host.isNullOrEmpty()) return true
        if (!uri!!.scheme.equals("https", ignoreCase = true)) return true
        return try {
            val request = Request.Builder()
                .url("$server/ocs/v2.php/core/apppassword")
                .delete()
                .header("OCS-APIRequest", "true")
                .header("Authorization", okhttp3.Credentials.basic(username, password, Charsets.UTF_8))
                .build()
            client.newCall(request).execute().use { response ->
                Log.i(TAG, "Retiring: app password revoke answered HTTP ${response.code}")
                response.code == 200 || response.code == 401
            }
        } catch (e: Exception) {
            Log.w(TAG, "Retiring: app password revoke failed: ${e.message}")
            false
        }
    }

    private val client by lazy {
        OkHttpClient.Builder()
            // redirects refused and no cookies, so the Authorization header goes only to the server named
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(okhttp3.CookieJar.NO_COOKIES)
            .cache(null)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Every Nextcloud setting, its thumbnails and its sync stamps. */
    private suspend fun forgetSettings(context: Context, dataStore: DataStore<Preferences>) {
        context.deleteSharedPreferences(SECURE_PREFS_NAME)
        context.deleteSharedPreferences(LEGACY_FOLDER_PREFS)
        context.deleteSharedPreferences(TRIES_PREFS)
        java.io.File(context.cacheDir, "NextcloudThumbnails").deleteRecursively()
        runCatching {
            dataStore.edit { prefs ->
                prefs.asMap().keys.filter { it.name.startsWith("nextcloud_") }.forEach { prefs.remove(it) }
            }
        }
    }
}
