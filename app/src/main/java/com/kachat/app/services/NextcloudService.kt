package com.kachat.app.services

import com.kachat.app.R
import android.content.Context
import android.net.Uri
import android.util.Log
import android.util.Xml
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** A connected Nextcloud account (server + login + app password). */
data class NextcloudAccount(
    val server: String,
    val username: String,
    val appPassword: String,
    /** Where "Send from Nextcloud" starts browsing — null means the files root. */
    val startFolder: String? = null,
    /** Where message backups upload — null means the default "K" folder at the files root. */
    val backupFolder: String? = null
) {
    val displayName: String
        get() {
            val host = server.toHttpUrlOrNull()?.host ?: server
            return "$username@$host"
        }
}

/** One entry from a WebDAV folder listing. [path] is relative to the user's files root, e.g. "Photos/cat.jpg". */
data class NextcloudFile(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val contentType: String?,
    val size: Long?,
    val modifiedMs: Long?
) {
    /** Content-Type first, file extension as fallback — servers without a mimetype mapping for
     *  HEIC/MOV and friends report `application/octet-stream`, which would otherwise hide real
     *  media from the picker entirely. */
    val isImage: Boolean
        get() = contentType?.startsWith("image/") == true || extension in IMAGE_EXTENSIONS

    val isVideo: Boolean
        get() = contentType?.startsWith("video/") == true || extension in VIDEO_EXTENSIONS

    private val extension: String get() = path.substringAfterLast('.', "").lowercase()

    private companion object {
        val IMAGE_EXTENSIONS = setOf("jpg", "jpeg", "png", "gif", "webp", "avif", "heic", "heif", "bmp", "tiff")
        val VIDEO_EXTENSIONS = setOf("mov", "mp4", "m4v", "webm", "mkv", "avi")
    }
}

/**
 * The one ordering every Nextcloud listing surface uses: phone-gallery order.
 *
 * Folders stay grouped ahead of files (so a folder never lands in the middle of the thumbnail
 * grid), and within each group entries run newest-first by `getlastmodified`. Entries whose date
 * the server omitted or that failed to parse sort last rather than interleaving randomly, and name
 * is the tiebreak so equal timestamps stay deterministic.
 *
 * Applied once in [NextcloudService.listFolder]; screens only filter, never re-sort.
 */
private val NEWEST_FIRST: Comparator<NextcloudFile> =
    compareByDescending<NextcloudFile> { it.isDirectory }
        .thenByDescending { it.modifiedMs ?: Long.MIN_VALUE }
        .thenBy { it.name.lowercase() }

fun List<NextcloudFile>.sortedNewestFirst(): List<NextcloudFile> = sortedWith(NEWEST_FIRST)

/** URL + Authorization header value for a server-generated thumbnail, ready to hand to Coil. */
data class NextcloudThumbnailRequest(val url: String, val authorization: String, val cacheKey: String)

/**
 * The backup PUT finished but the server stored a different number of bytes than were sent:
 * something between this device and Nextcloud (a relay, a proxy) ended the upload early
 * (NEXTCLOUD_SYNC.md §4.6 and §7, iOS d57019a `NextcloudError.uploadCutOff`). Deliberately NOT an
 * [IOException]: it is not a transfer hiccup worth "check your connection" advice, and
 * [com.kachat.app.util.UserFacingError] shows an app-authored exception's own message, so the
 * person reads plainly what happened. The automatic sync re-marks the archive dirty and stops -
 * the next trigger tries again; nothing retries in a loop.
 */
class NextcloudUploadCutOffException(val sentBytes: Long, val storedBytes: Long) : Exception(
    "The backup upload was cut off: the server stored $storedBytes of $sentBytes bytes. " +
        "Something between this device and Nextcloud is ending large uploads early."
)

/**
 * Talks to the user's own Nextcloud server (mirrors iOS's `NextcloudService.swift`): connect with
 * an app password, browse files over WebDAV, and mint public `/s/TOKEN` share links via the OCS
 * API — so chats carry a small link the recipient's link-preview feature renders, instead of
 * pushing file bytes through the on-chain payload. Credentials live in their own
 * `EncryptedSharedPreferences` file (same secure-prefs pattern as [ColdStorageManager]) — a
 * completely separate trust domain from the wallet's own storage.
 *
 * Everything here is scoped to the ACTIVE WALLET ACCOUNT, matching iOS and desktop: every stored
 * key (credentials, folders, toggles, throttle stamp) carries the active wallet's 8-byte SHA256
 * hash suffix (same scheme as iOS's `KeychainService.walletHashSuffix`), and the service follows
 * [WalletManager.activeAddressFlow] so an account switch/logout/delete swaps the whole state and
 * one account's login never leaks into another. A single legacy (pre-per-account) global entry
 * migrates once to the first active wallet that sees it, then the global copy is deleted.
 */
@Singleton
class NextcloudService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager
) {
    companion object {
        private const val TAG = "NextcloudService"

        /** Pauses between PUT attempts while the archive is locked - half a minute in all. */
        private val LOCK_RETRY_DELAYS_SECONDS = listOf(1L, 2L, 4L, 8L, 15L)
        /** Backup passes in all when the file keeps changing under the PUT (HTTP 412, iOS
         *  46bde0ad `changedRetries`, audit 2026-12-01-3 R7). */
        private const val BACKUP_CHANGED_RETRIES = 3

        /** Thrown in English, shown in the app's language by [com.kachat.app.util.UserFacingError]
         *  (iOS 46bde0ad, audit 2026-12-01-2 M9): a translated IOException message read as a
         *  network error there. */
        const val BAD_CREDENTIALS_MESSAGE = "Nextcloud rejected the username or app password."
        const val OFF_ON_TESTNET_MESSAGE = "Nextcloud is off while Testnet is on."
        /** The server refused a public link (iOS 1c54aa68 `NextcloudError.sharingDisabled`). */
        const val SHARING_DISABLED_MESSAGE = "Your Nextcloud server doesn't allow public links, so the file can't be shared in a chat. Ask its admin to turn link sharing on."
        /** HTTP 507 (iOS 1c54aa68 `NextcloudError.quotaExceeded`). */
        const val QUOTA_EXCEEDED_MESSAGE = "Your Nextcloud storage is full. Free up space there and try again."
        private const val SECURE_PREFS_NAME = "nextcloud_secure_prefs"
        // Base names only: the active wallet's hash suffix is appended via `scopedKey`. The bare
        // names are the LEGACY pre-per-account entries, read once by the migration then deleted.
        private const val PREF_SERVER = "server"
        private const val PREF_USERNAME = "username"
        private const val PREF_APP_PASSWORD = "app_password"
        private const val PREF_START_FOLDER = "start_folder"
        private const val PREF_BACKUP_FOLDER = "backup_folder"
        // The per-account "Automatic Sync" toggle (historically "Automatic Backup" — the stored
        // key is unchanged for continuity). NextcloudSyncService gates every automatic path on it.
        private const val PREF_AUTO_BACKUP_ENABLED = "auto_backup_enabled"
        // Legacy hourly-throttle stamp from the pre-continuous-sync autoBackupIfDue path; kept in
        // ALL_PREF_BASES so disconnect/purge/migration still clean it up. NextcloudSyncService
        // owns the last-synced stamp now (DataStore).
        private const val PREF_LAST_AUTO_BACKUP_MS = "last_auto_backup_ms"
        // The retired "Send Media via Nextcloud" switch (iOS 8b13460 replaced it with an on chain
        // or via Nextcloud choice per send). Never read any more; kept in ALL_PREF_BASES so
        // disconnect/purge still clean up a value stored by an older build.
        private const val PREF_MEDIA_SEND_ENABLED = "media_send_enabled"
        // The last Nextcloud Talk check, per wallet, from when the app had calls. Calls left the
        // app (iOS 7c5c22e3): never read any more, deleted on each wallet load, and kept in
        // ALL_PREF_BASES so disconnect/purge still clean up a value stored by an older build.
        private const val PREF_TALK_CALLS = "talk_calls_available"

        /** Every per-wallet key base — the unit `disconnect`/`purgeStoredState`/migration act on. */
        private val ALL_PREF_BASES = listOf(
            PREF_SERVER, PREF_USERNAME, PREF_APP_PASSWORD, PREF_START_FOLDER, PREF_BACKUP_FOLDER,
            PREF_AUTO_BACKUP_ENABLED, PREF_LAST_AUTO_BACKUP_MS, PREF_MEDIA_SEND_ENABLED,
            PREF_TALK_CALLS
        )

        /** The thumbnails' disk folder holds at most this much; Coil drops the oldest past it. */
        private const val THUMBNAIL_DISK_BYTES = 64L * 1024 * 1024
        const val THUMBNAIL_KEY_PREFIX = "nc-thumb|"
        private const val REFUSED_MARK = ".nopreview"

        /** The answers that mean the server can't preview the file (no provider: 404, or it failed making one), as
         *  iOS's `[404, 415, 500, 501]`; null (no answer) and the rest are asked again. Pure, for the tests. */
        fun refusesPreview(httpCode: Int?): Boolean = httpCode in setOf(404, 415, 500, 501)

        /**
         * A thumbnail's cache key: the server, the user, the file and when it last changed, so an
         * edited file gets a new one (iOS 1c54aa68 `thumbnailKey`, audit 2026-12-10-6 B2).
         */
        fun thumbnailKey(server: String, username: String, path: String, modifiedMs: Long?): String {
            val stamp = modifiedMs?.let { (it / 1000).toString() } ?: ""
            val digest = java.security.MessageDigest.getInstance("SHA-256")
                .digest("$server|$username|$path|$stamp".toByteArray(Charsets.UTF_8))
            return THUMBNAIL_KEY_PREFIX + digest.joinToString("") { "%02x".format(it) }
        }

        /** iOS `sanitizedMediaFilename`: letters, marks and digits of any script stay (`CharacterSet.alphanumerics`), plus
         *  "._-" and, with [keepSpaces], the space; everything else becomes "_". Pure, for the tests. */
        fun sanitizedMediaFilename(name: String, keepSpaces: Boolean = false): String {
            val cleaned = buildString {
                var i = 0
                while (i < name.length) {
                    val cp = name.codePointAt(i)
                    val type = Character.getType(cp)
                    val kept = Character.isLetterOrDigit(cp) || type == Character.NON_SPACING_MARK.toInt() ||
                        type == Character.COMBINING_SPACING_MARK.toInt() || type == Character.ENCLOSING_MARK.toInt() ||
                        type == Character.LETTER_NUMBER.toInt() || type == Character.OTHER_NUMBER.toInt() ||
                        cp == '.'.code || cp == '_'.code || cp == '-'.code || (keepSpaces && cp == ' '.code)
                    if (kept) appendCodePoint(cp) else append('_')
                    i += Character.charCount(cp)
                }
            }
            return cleaned.ifEmpty { "file" }
        }

        /** First 8 bytes of SHA256(walletAddress) as hex — byte-identical to iOS's
         *  `KeychainService.walletHashSuffix` and desktop's per-account scheme. */
        fun walletHashSuffix(walletAddress: String): String =
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(walletAddress.toByteArray(Charsets.UTF_8))
                .take(8)
                .joinToString("") { "%02x".format(it) }

        /** "K" since 2026-11-25 (owner, iOS 961fc05a); accounts that have the old "KaChat" folder
         *  get it moved ([migrateLegacyFolderIfNeeded]). */
        const val BACKUP_FOLDER_NAME = "K"
        const val LEGACY_BACKUP_FOLDER_NAME = "KaChat"

        /** Where "Send Media via Nextcloud" uploads land: a fixed K/Media folder at the files root. */
        const val MEDIA_FOLDER_PATH = "$BACKUP_FOLDER_NAME/Media"

        /** A settled account is looked at again after a week: a phone still on an older build
         *  makes "KaChat" again and writes its contacts there, and those get merged in. */
        private const val LEGACY_FOLDER_RECHECK_MS = 7L * 24 * 3600 * 1000
        /** A MOVE refused with only "KaChat" there is tried again after a day (audit 2026-11-25
         *  M3: every backup, info read and upload used to retry it). */
        private const val LEGACY_FOLDER_RETRY_MS = 24L * 3600 * 1000
        /** Plain prefs for the folder-move records, keyed "<kind>|<wallet suffix>|<server>|<user>". */
        private const val LEGACY_FOLDER_PREFS = "kachat_nextcloud_k_folder_v1"
        /** FIXED filename, identical to iOS/desktop — same archive schema, so a backup written by
         *  one platform restores cleanly on any other. */
        const val BACKUP_FILE_NAME = "kachat-contacts.json"

        /** Bounds for [discoverExistingBackupFolder] - a connect must not become a full crawl. */
        private const val FOLDER_DISCOVERY_MAX_FOLDERS = 40
        private const val FOLDER_DISCOVERY_MAX_DEPTH = 3

        /** Normalizes user input ("mycloud.duckdns.org", trailing slashes, an accidental
         *  "/index.php" suffix) into a clean base URL, defaulting to https. Null if it doesn't
         *  parse as a URL at all, or if it explicitly asks for http:// — credentials and chat
         *  history must never travel unencrypted, so plaintext HTTP is rejected outright (the
         *  settings form shows the same rule inline before this is ever reached). */
        fun normalizeServer(input: String): String? {
            var raw = input.trim()
            if (raw.isEmpty()) return null
            if (raw.lowercase().startsWith("http://")) return null
            if (!raw.lowercase().startsWith("https://")) {
                raw = "https://$raw"
            }
            raw = raw.trimEnd('/')
            if (raw.lowercase().endsWith("/index.php")) raw = raw.dropLast("/index.php".length)
            val url = raw.toHttpUrlOrNull() ?: return null
            return if (url.host.isEmpty()) null else raw
        }

        /**
         * The verify step after every backup PUT (NEXTCLOUD_SYNC.md §4.6, iOS d57019a): true when
         * the upload must be reported as cut off. [storedBytes] and [currentEtag] come from one
         * Depth-0 PROPFIND made right after the PUT; [putEtag] is the ETag the PUT response
         * carried (null when a proxy stripped it).
         *
         * Only our own write counts: when the server's ETag has moved on from the one our PUT
         * returned, another device replaced the file in between and its size says nothing about
         * our upload. Without a PUT ETag there is nothing to tell the two apart, so a size
         * mismatch is taken at face value - as iOS does. An unknown stored size (the PROPFIND
         * failed or omitted getcontentlength) is no evidence either way.
         */
        /** The backup PUT's precondition header (iOS 46bde0ad, audit 2026-12-01-3 R7): `If-Match`
         *  with the quoted ETag the pass read, `If-None-Match: *` when there was no file, none when
         *  the ETag couldn't be read. */
        internal fun uploadConditionHeader(condition: UploadCondition): Pair<String, String>? = when (condition) {
            is UploadCondition.IfMatch -> "If-Match" to "\"${condition.etag}\""
            UploadCondition.IfNoneMatch -> "If-None-Match" to "*"
            UploadCondition.None -> null
        }

        internal fun isUploadCutOff(sentBytes: Long, storedBytes: Long?, putEtag: String?, currentEtag: String?): Boolean {
            if (storedBytes == null || storedBytes == sentBytes) return false
            return putEtag == null || currentEtag == putEtag
        }

        /** WebDAV's getlastmodified is RFC 1123 ("Mon, 11 Aug 2026 20:14:07 GMT"). */
        private fun rfc1123Formatter() = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("GMT")
        }
    }

    // The same encrypted file as always. Built at startup (NextcloudSyncService):
    // where the Keystore refuses to open it (seen on hardened ROMs), Nextcloud shows as not
    // connected for this session and the file - the saved account included - is left as it is
    // for the next launch, rather than the app failing to open.
    private val prefs = com.kachat.app.util.StartupSafety.encryptedPrefsOrInMemory(
        context,
        SECURE_PREFS_NAME,
        "NextcloudService"
    )

    // Longer write timeout than LinkPreviewService's scrape client — backup PUTs can be multi-MB
    // uploads to a home server on a slow uplink.
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * The backup PUT's client: [client] with the read timeout raised to 120 s. Once the body is
     * sent, Nextcloud can sit silent for a long time while it stores a large archive, and the
     * 60 s read timeout would give up on a write that is still succeeding. NEXTCLOUD_SYNC.md §7
     * asks anything between a client and Nextcloud to give writes at least 120 s; this device's
     * own wait is held to the same floor. Shares [client]'s connection pool.
     */
    private val backupWriteClient = client.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val _account = MutableStateFlow<NextcloudAccount?>(null)
    val account: StateFlow<NextcloudAccount?> = _account.asStateFlow()

    private val _autoBackupEnabled = MutableStateFlow(false)
    val autoBackupEnabled: StateFlow<Boolean> = _autoBackupEnabled.asStateFlow()

    /** Set when a disconnect or account removal couldn't revoke the app password on the server
     *  (offline, server error): the server's host, for the alert Settings shows (iOS 83806b3d
     *  `appPasswordRevokeFailure`). Cleared with [clearRevokeFailure]. */
    private val _appPasswordRevokeFailureHost = MutableStateFlow<String?>(null)
    val appPasswordRevokeFailureHost: StateFlow<String?> = _appPasswordRevokeFailureHost.asStateFlow()

    fun clearRevokeFailure() { _appPasswordRevokeFailureHost.value = null }

    /** Nextcloud refused the saved app password (401) during Automatic Sync or its change watcher: likely revoked on
     *  the server. Settings shows a notice under Nextcloud until the account reconnects or an automatic sync goes
     *  through (iOS 1c54aa68 `authFailed`, audit 2026-12-10-5 L6). */
    private val _authFailed = MutableStateFlow(false)
    val authFailed: StateFlow<Boolean> = _authFailed.asStateFlow()

    /** A 401 with the saved password, thrown as the usual message. */
    private fun badCredentials(): IOException = IOException(BAD_CREDENTIALS_MESSAGE)

    /** A background pass (Automatic Sync, the change watcher) failed: a 401 turns the notice on; anything else
     *  leaves it as it is (iOS `noteBackgroundFailure`). */
    fun noteBackgroundFailure(error: Throwable) {
        if (_account.value != null && error.message == BAD_CREDENTIALS_MESSAGE) _authFailed.value = true
    }

    /** An automatic sync went through: the password works after all (iOS `performAutomaticSync`). */
    fun noteBackgroundSyncWorked() {
        _authFailed.value = false
    }

    /** What Settings knows of the backup (iOS 1c54aa68 `NextcloudService.BackupLookup`, audit 2026-12-10-5 L6:
     *  any failure read as "No backup on this server yet"). */
    sealed class BackupLookup {
        data class Found(val file: NextcloudFile) : BackupLookup()
        object Missing : BackupLookup()
        data class Failed(val reason: String) : BackupLookup()
    }

    /** The last look for the backup; null while one runs (Settings shows "Checking…"). */
    private val _backupLookup = MutableStateFlow<BackupLookup?>(null)
    val backupLookup: StateFlow<BackupLookup?> = _backupLookup.asStateFlow()

    /** The active wallet's address — every credential/settings read and write is scoped to it.
     *  Null (signed out / no wallet yet) presents as disconnected and persists nothing. */
    @Volatile
    private var currentWalletAddress: String? = null

    /** Cached per-wallet suffix (8-byte SHA256 hex, see [walletHashSuffix]) for the pref keys. */
    @Volatile
    private var currentSuffix: String? = null

    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + com.kachat.app.util.StartupSafety.logOnlyHandler("NextcloudService")
    )

    init {
        // Load the current wallet's state synchronously (the settings screens may compose before
        // the collector's first dispatch), then follow every switch/logout/delete after that.
        setCurrentWallet(walletManager.activeAddressFlow.value, force = true)
        // Links to it preview even when it's on the person's own network (iOS 345a03c3 L8).
        LinkPreviewService.ownNextcloudHost = { _account.value?.server?.toHttpUrlOrNull()?.host }
        serviceScope.launch {
            walletManager.activeAddressFlow.collect { setCurrentWallet(it) }
        }
    }

    val isConnected: Boolean get() = _account.value != null

    /**
     * Off for the whole testnet launch (iOS af8ec68): the backup archive and media folder are
     * one per account across both networks, so testnet could otherwise write testnet history
     * over the mainnet backup or import mainnet history into testnet. With no account nothing
     * syncs, restores, watches or uploads, and every Nextcloud option hides as if
     * disconnected. The mainnet login is untouched and comes back on the next mainnet launch.
     */
    val isOffForTestnet: Boolean get() = com.kachat.app.util.KaspaNetwork.isTestnet

    /** The folder backups actually go to — the user's chosen folder, or "K" by default. */
    val backupFolderPath: String get() = _account.value?.backupFolder ?: BACKUP_FOLDER_NAME

    // -------------------------------------------------------------------------
    // Wallet scoping
    // -------------------------------------------------------------------------

    /** The active wallet's pref key for [base], or null when signed out (in which case nothing
     *  is read or written). */
    private fun scopedKey(base: String): String? = currentSuffix?.let { "${base}_$it" }

    private fun scopedKey(base: String, suffix: String): String = "${base}_$suffix"

    /**
     * Points the service at [walletAddress]'s stored Nextcloud state, or clears everything for
     * null. Driven by [WalletManager.activeAddressFlow], which fires on every wallet load,
     * account switch, logout and delete. Cancels any in-flight automatic backup first.
     */
    private fun setCurrentWallet(requestedAddress: String?, force: Boolean = false) {
        val walletAddress = if (isOffForTestnet) null else requestedAddress
        if (!force && walletAddress == currentWalletAddress) return

        currentWalletAddress = walletAddress
        currentSuffix = walletAddress?.let { walletHashSuffix(it) }
        // the other account's notice and backup aren't this one's (iOS 1c54aa68)
        _authFailed.value = false
        _backupLookup.value = null

        if (walletAddress == null) {
            _account.value = null
            _autoBackupEnabled.value = false
            return
        }

        migrateLegacyGlobalStateIfNeeded()

        _account.value = loadAccount()
        _autoBackupEnabled.value = resolveAutoBackupEnabled(currentSuffix ?: return, connected = _account.value != null)
        // Calls left the app (iOS 7c5c22e3 RetiredFeatureCleanup): this account's Talk check goes.
        scopedKey(PREF_TALK_CALLS)?.let { key -> if (prefs.contains(key)) prefs.edit().remove(key).apply() }
    }

    /**
     * The wallet's Automatic Sync toggle. A choice on record wins. With none, the connected
     * default is ON: Nextcloud is the only cross-device sync the app has, so a connected server
     * syncs unless told not to (iOS resolveAndMigrateAutoSyncEnabled). The resolved default is
     * written back, so every later read - here, the sync service's activation read, the
     * settings toggle - agrees.
     */
    private fun resolveAutoBackupEnabled(suffix: String, connected: Boolean): Boolean {
        val key = scopedKey(PREF_AUTO_BACKUP_ENABLED, suffix)
        if (prefs.contains(key)) return prefs.getBoolean(key, false)
        if (!connected) return false
        prefs.edit().putBoolean(key, true).apply()
        return true
    }

    /**
     * One-time migration off the pre-per-wallet storage: the single global credential entry and
     * the global toggles/throttle stamp move to the active wallet's scoped keys — the account
     * that was actually using the login keeps it — then the global entries are deleted so no
     * other account ever sees them again.
     */
    private fun migrateLegacyGlobalStateIfNeeded() {
        val suffix = currentSuffix ?: return
        var migratedAnything = false
        val editor = prefs.edit()

        val legacyServer = prefs.getString(PREF_SERVER, null)
        val legacyUsername = prefs.getString(PREF_USERNAME, null)
        val legacyPassword = prefs.getString(PREF_APP_PASSWORD, null)
        if (legacyServer != null && legacyUsername != null && legacyPassword != null) {
            if (prefs.getString(scopedKey(PREF_SERVER, suffix), null) == null) {
                editor.putString(scopedKey(PREF_SERVER, suffix), legacyServer)
                editor.putString(scopedKey(PREF_USERNAME, suffix), legacyUsername)
                editor.putString(scopedKey(PREF_APP_PASSWORD, suffix), legacyPassword)
                prefs.getString(PREF_START_FOLDER, null)?.let { editor.putString(scopedKey(PREF_START_FOLDER, suffix), it) }
                prefs.getString(PREF_BACKUP_FOLDER, null)?.let { editor.putString(scopedKey(PREF_BACKUP_FOLDER, suffix), it) }
            }
            migratedAnything = true
        }

        if (prefs.contains(PREF_AUTO_BACKUP_ENABLED)) {
            if (!prefs.contains(scopedKey(PREF_AUTO_BACKUP_ENABLED, suffix))) {
                editor.putBoolean(scopedKey(PREF_AUTO_BACKUP_ENABLED, suffix), prefs.getBoolean(PREF_AUTO_BACKUP_ENABLED, false))
            }
            migratedAnything = true
        }
        if (prefs.contains(PREF_MEDIA_SEND_ENABLED)) {
            // The retired media-send switch: nothing to carry over, only to clear (below).
            migratedAnything = true
        }
        if (prefs.contains(PREF_LAST_AUTO_BACKUP_MS)) {
            if (!prefs.contains(scopedKey(PREF_LAST_AUTO_BACKUP_MS, suffix))) {
                editor.putLong(scopedKey(PREF_LAST_AUTO_BACKUP_MS, suffix), prefs.getLong(PREF_LAST_AUTO_BACKUP_MS, 0L))
            }
            migratedAnything = true
        }

        if (migratedAnything) {
            for (base in ALL_PREF_BASES) editor.remove(base)
            editor.apply()
            Log.i(TAG, "Migrated the global Nextcloud login/settings to the active wallet's per-account storage")
        }
    }

    /**
     * Deletes a wallet's stored Nextcloud login and settings outright — used when that account
     * is removed from this device entirely (the danger-zone wipe-account flow). Storage only;
     * if the wallet is still the active one, the in-memory state clears too (the account switch
     * that follows deletion reloads state for whichever wallet becomes active).
     */
    fun purgeStoredState(walletAddress: String) {
        val suffix = walletHashSuffix(walletAddress)
        val editor = prefs.edit()
        for (base in ALL_PREF_BASES) editor.remove(scopedKey(base, suffix))
        editor.apply()
        // the folder-move dates and merged ETag outlived the account (iOS 961fc05a, audit
        // 2026-11-25 M9)
        removeLegacyFolderState(suffix)
        if (walletAddress == currentWalletAddress) {
            _account.value = null
            _autoBackupEnabled.value = false
        }
    }

    private fun loadAccount(): NextcloudAccount? {
        val server = scopedKey(PREF_SERVER)?.let { prefs.getString(it, null) } ?: return null
        val username = scopedKey(PREF_USERNAME)?.let { prefs.getString(it, null) } ?: return null
        val appPassword = scopedKey(PREF_APP_PASSWORD)?.let { prefs.getString(it, null) } ?: return null
        return NextcloudAccount(
            server = server,
            username = username,
            appPassword = appPassword,
            startFolder = scopedKey(PREF_START_FOLDER)?.let { prefs.getString(it, null) },
            backupFolder = scopedKey(PREF_BACKUP_FOLDER)?.let { prefs.getString(it, null) }
        )
    }

    private fun persistAccount(account: NextcloudAccount) {
        val suffix = currentSuffix ?: return
        prefs.edit()
            .putString(scopedKey(PREF_SERVER, suffix), account.server)
            .putString(scopedKey(PREF_USERNAME, suffix), account.username)
            .putString(scopedKey(PREF_APP_PASSWORD, suffix), account.appPassword)
            .apply {
                if (account.startFolder != null) putString(scopedKey(PREF_START_FOLDER, suffix), account.startFolder) else remove(scopedKey(PREF_START_FOLDER, suffix))
                if (account.backupFolder != null) putString(scopedKey(PREF_BACKUP_FOLDER, suffix), account.backupFolder) else remove(scopedKey(PREF_BACKUP_FOLDER, suffix))
            }
            .apply()
        _account.value = account
    }

    /**
     * Verifies the credentials against the OCS user endpoint (the cheapest authenticated call),
     * then persists them. Throws with a user-facing message — a 401 says exactly what's wrong.
     */
    suspend fun connect(serverInput: String, username: String, appPassword: String) {
        if (isOffForTestnet) throw IOException(OFF_ON_TESTNET_MESSAGE)
        if (currentWalletAddress == null) throw IOException("Sign in to a K account before connecting Nextcloud.")
        val server = normalizeServer(serverInput)
            ?: throw IOException("That doesn't look like a valid server URL.")
        val user = username.trim()
        val password = appPassword.trim()
        if (user.isEmpty() || password.isEmpty()) {
            throw IOException(BAD_CREDENTIALS_MESSAGE)
        }
        val candidate = NextcloudAccount(server = server, username = user, appPassword = password)

        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("$server/ocs/v2.php/cloud/user?format=json")
                .header("Authorization", basicAuth(candidate))
                .header("OCS-APIRequest", "true")
                .header("Accept", "application/json")
                .build()
            client.newCall(request).execute().use { response ->
                if (response.code == 401) throw IOException(BAD_CREDENTIALS_MESSAGE)
                if (!response.isSuccessful) throw IOException("Nextcloud returned HTTP ${response.code}.")
                val body = response.body?.string() ?: throw IOException("Unexpected response from the Nextcloud server.")
                val ocsData = runCatching { JSONObject(body).getJSONObject("ocs").optJSONObject("data") }.getOrNull()
                    ?: throw IOException("Unexpected response from the Nextcloud server.")
                // ocs.data existing at all is the success signal; its contents aren't needed.
                ocsData
            }
        }
        persistAccount(candidate)
        _authFailed.value = false  // reconnected with a password the server took (iOS 1c54aa68)
        // Recorded now and shown after the folder search below, so nothing syncs before the folder
        // is known: a catch-up during the search could start a second file beside the real one.
        val autoSync = resolveAutoSyncForConnect(currentSuffix ?: return)

        // Point at the backup this account already has, before anything reads or writes one.
        // Only when the user has not chosen a folder themselves - an explicit choice outranks
        // whatever a search turns up.
        if (candidate.backupFolder == null) {
            discoverExistingBackupFolder()?.let { found ->
                Log.i("NextcloudService", "Linked existing backup folder: $found")
                setBackupFolder(found)
            }
        }
        migrateLegacyFolderIfNeeded(force = true)
        _autoBackupEnabled.value = autoSync
    }

    /** Connecting starts Automatic Sync off unless a choice is on record, so nothing uploads until
     *  the user turns it on (iOS `resolveAutoSyncForConnect`). */
    private fun resolveAutoSyncForConnect(suffix: String): Boolean {
        val key = scopedKey(PREF_AUTO_BACKUP_ENABLED, suffix)
        if (prefs.contains(key)) return prefs.getBoolean(key, false)
        prefs.edit().putBoolean(key, false).apply()
        return false
    }

    fun disconnect() {
        // Revoke first, while the credentials still exist to authenticate the request (iOS).
        _account.value?.let { account ->
            serviceScope.launch(Dispatchers.IO) { revokeAppPassword(account) }
        }
        val editor = prefs.edit()
        // Only the active wallet's entries — other accounts' logins stay untouched.
        currentSuffix?.let { suffix ->
            for (base in ALL_PREF_BASES) editor.remove(scopedKey(base, suffix))
        }
        // Belt and braces: if a legacy global entry somehow still exists, remove it too so
        // disconnect can never appear to "come back" via migration.
        for (base in ALL_PREF_BASES) editor.remove(base)
        editor.apply()
        // the server's thumbnails go with the connection (iOS 1c54aa68, audit 2026-12-10-6 B2)
        currentSuffix?.let { clearThumbnails(it) }
        _account.value = null
        _autoBackupEnabled.value = false
        _authFailed.value = false
        _backupLookup.value = null
    }

    /** Delete Account: the active wallet's app password, revoked while the credentials still exist
     *  to authenticate with (iOS d063b897). Best effort; false when the server didn't confirm it. */
    suspend fun revokeAppPassword(): Boolean {
        val account = _account.value ?: return true
        return withContext(Dispatchers.IO) { revokeAppPassword(account) }
    }

    /**
     * An account being removed from this phone: revokes the app password KaChat made with its
     * stored login (signed in or not), then deletes that login and its settings. Mirrors iOS's
     * `revokeAndPurgeStoredState(forWalletAddress:)` (d23e6f7a). Best effort on the server; the
     * local copy goes whatever it says.
     */
    suspend fun revokeAndPurgeStoredState(walletAddress: String) = withContext(Dispatchers.IO) {
        val suffix = walletHashSuffix(walletAddress)
        val server = prefs.getString(scopedKey(PREF_SERVER, suffix), null)
        val username = prefs.getString(scopedKey(PREF_USERNAME, suffix), null)
        val appPassword = prefs.getString(scopedKey(PREF_APP_PASSWORD, suffix), null)
        if (server != null && username != null && appPassword != null) {
            revokeAppPassword(NextcloudAccount(server = server, username = username, appPassword = appPassword))
        }
        purgeStoredState(walletAddress)
    }

    /** Revokes [account]'s app password on its server (iOS `revokeAppPassword`), so a
     *  disconnected or deleted wallet leaves nothing that can still log in. Best effort: the local
     *  copy goes whatever the server says. True when the server confirmed it (200), or answered
     *  401 (that password no longer works); otherwise the failure is kept in
     *  [appPasswordRevokeFailureHost] for Settings to say so (iOS 83806b3d). */
    private fun revokeAppPassword(account: NextcloudAccount): Boolean {
        try {
            val request = Request.Builder()
                .url("${account.server.trimEnd('/')}/ocs/v2.php/core/apppassword")
                .delete()
                .header("Authorization", basicAuth(account))
                .header("OCS-APIRequest", "true")
                .build()
            client.newCall(request).execute().use { response ->
                Log.i("NextcloudService", "App password revoke answered HTTP ${response.code}")
                if (response.code == 200 || response.code == 401) {
                    _appPasswordRevokeFailureHost.value = null
                    return true
                }
            }
        } catch (e: Exception) {
            Log.w("NextcloudService", "App password revoke failed: ${e.message}")
        }
        // Removed here, still valid there: the person revokes it in Nextcloud themselves.
        _appPasswordRevokeFailureHost.value =
            runCatching { java.net.URI(account.server.trim()).host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: account.server
        return false
    }

    /** Persists the picker's start folder (null/"" = files root). */
    fun setStartFolder(path: String?) {
        val current = _account.value ?: return
        persistAccount(current.copy(startFolder = path?.trim()?.takeIf { it.isNotEmpty() }))
    }

    /**
     * Finds the K (or old KaChat) folder this account already has, instead of assuming there isn't one.
     *
     * The backup destination defaults to "K" at the files root, so an account whose folder
     * lives anywhere else - moved, nested under a Documents/Apps folder, made on another device
     * pointed elsewhere - looked to a fresh connection like an account with no backup at all, and
     * the app would happily start a second one beside it.
     *
     * Prefers a folder that actually holds [BACKUP_FILE_NAME]; a folder merely NAMED "K" or "KaChat"
     * at the files root, with that exact name, is the fallback (iOS 961fc05a, audit 2026-11-25 C7:
     * a "k" three levels down is someone's own folder). Breadth-first and bounded - a WebDAV walk
     * of someone's whole drive is not a thing to do on connect.
     */
    suspend fun discoverExistingBackupFolder(): String? {
        if (_account.value == null) return null
        val queue = ArrayDeque<String>().apply { add("") }
        var visited = 0
        var namedCandidate: String? = null

        while (queue.isNotEmpty() && visited < FOLDER_DISCOVERY_MAX_FOLDERS) {
            val path = queue.removeFirst()
            visited++
            val entries = runCatching { listFolder(path) }.getOrNull() ?: continue

            // A folder holding the backup file IS the answer - stop looking.
            if (entries.any { !it.isDirectory && it.name == BACKUP_FILE_NAME }) {
                return path.ifEmpty { null }
            }
            for (entry in entries.filter { it.isDirectory }) {
                if (namedCandidate == null && path.isEmpty() &&
                    (entry.name == BACKUP_FOLDER_NAME || entry.name == LEGACY_BACKUP_FOLDER_NAME)) {
                    namedCandidate = entry.path
                }
                // Depth cap: a backup folder buried deeper than this is not something the app put
                // there, and each extra level multiplies the requests.
                if (entry.path.split("/").filter { it.isNotEmpty() }.size < FOLDER_DISCOVERY_MAX_DEPTH) {
                    queue.add(entry.path)
                }
            }
        }
        return namedCandidate
    }

    /** Persists the backup destination folder (null/"" = the default "K" folder). */
    fun setBackupFolder(path: String?) {
        val current = _account.value ?: return
        persistAccount(current.copy(backupFolder = path?.trim()?.takeIf { it.isNotEmpty() }))
    }

    fun setAutoBackupEnabled(enabled: Boolean) {
        val key = scopedKey(PREF_AUTO_BACKUP_ENABLED) ?: return
        prefs.edit().putBoolean(key, enabled).apply()
        _autoBackupEnabled.value = enabled
    }

    private fun basicAuth(account: NextcloudAccount): String =
        "Basic " + android.util.Base64.encodeToString(
            "${account.username}:${account.appPassword}".toByteArray(Charsets.UTF_8),
            android.util.Base64.NO_WRAP
        )

    private fun requireAccount(): NextcloudAccount =
        _account.value ?: throw IOException("Not connected to a Nextcloud server.")

    /** WebDAV URL for a path relative to the user's files root, each segment percent-encoded. */
    private fun davUrl(account: NextcloudAccount, relativePath: String): HttpUrl {
        val base = account.server.toHttpUrlOrNull()
            ?: throw IOException("That doesn't look like a valid server URL.")
        val builder = base.newBuilder()
        for (part in "remote.php/dav/files/${account.username}/$relativePath".split("/")) {
            if (part.isNotEmpty()) builder.addPathSegment(part)
        }
        return builder.build()
    }

    // -------------------------------------------------------------------------
    // Plain files in the K folder (Portfolio CSV export / import, iOS aa5d783)
    // -------------------------------------------------------------------------

    /**
     * Uploads [bytes] as [filename] into the K folder ([backupFolderPath] - the same folder
     * the chat backup lives in), creating the folder chain if it isn't there yet, and returns the
     * stored path. A file of the same name is replaced - exports carry a timestamp in their name.
     * [keepSpaces] keeps a name the user gave (a portfolio's, "KaChat Contacts") readable in
     * Nextcloud instead of turning its spaces into underscores (iOS 87b2a0b).
     */
    suspend fun uploadToKaChatFolder(
        bytes: ByteArray,
        filename: String,
        contentType: String,
        keepSpaces: Boolean = false,
    ): String {
        migrateLegacyFolderIfNeeded()
        return uploadToBackupFolder(bytes, filename, contentType, keepSpaces)
    }

    private suspend fun uploadToBackupFolder(
        bytes: ByteArray,
        filename: String,
        contentType: String,
        keepSpaces: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val account = requireAccount()
        val folder = backupFolderPath.trim('/')
        // Level by level: MKCOL is not recursive, and 405 means the level already exists.
        var level = ""
        for (part in folder.split("/").filter { it.isNotEmpty() }) {
            level = if (level.isEmpty()) part else "$level/$part"
            val mkcol = Request.Builder().url(davUrl(account, level)).method("MKCOL", null)
                .header("Authorization", basicAuth(account)).build()
            client.newCall(mkcol).execute().use { response ->
                if (response.code == 401) throw badCredentials()
                if (!response.isSuccessful && response.code != 405) throw IOException("Nextcloud returned HTTP ${response.code}.")
            }
        }
        // iOS sanitizedMediaFilename: letters, marks and digits of any script stay (CharacterSet
        // .alphanumerics), plus "._-" and, with keepSpaces, the space.
        val storedName = sanitizedMediaFilename(filename, keepSpaces)
        val path = if (folder.isEmpty()) storedName else "$folder/$storedName"
        val mediaType = contentType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        val put = Request.Builder().url(davUrl(account, path)).put(bytes.toRequestBody(mediaType))
            .header("Authorization", basicAuth(account)).build()
        client.newCall(put).execute().use { response ->
            if (response.code == 401) throw badCredentials()
            if (!response.isSuccessful) throw IOException("Nextcloud returned HTTP ${response.code}.")
        }
        path
    }

    /** A file's bytes, for importing it. Every failure throws so the caller can say what went
     *  wrong; capped at [maxBytes]. */
    suspend fun downloadFile(relativePath: String, maxBytes: Long = 10_000_000L): ByteArray = withContext(Dispatchers.IO) {
        val account = requireAccount()
        val get = Request.Builder().url(davUrl(account, relativePath)).header("Authorization", basicAuth(account)).build()
        client.newCall(get).execute().use { response ->
            if (response.code == 401) throw badCredentials()
            if (!response.isSuccessful) throw IOException("Nextcloud returned HTTP ${response.code}.")
            val body = response.body ?: throw IOException(context.getString(R.string.nextcloud_sent_an_empty_file))
            // past the cap: iOS `downloadFile`'s `malformedResponse`
            if (body.contentLength() > maxBytes) throw IOException("Unexpected response from the Nextcloud server.")
            val bytes = body.bytes()
            if (bytes.size > maxBytes) throw IOException("Unexpected response from the Nextcloud server.")
            bytes
        }
    }

    // -------------------------------------------------------------------------
    // WebDAV browsing (the chat attach picker's data source)
    // -------------------------------------------------------------------------

    /** Lists one folder (non-recursive) of the connected account's files via a Depth-1 PROPFIND. */
    suspend fun listFolder(relativePath: String = ""): List<NextcloudFile> = withContext(Dispatchers.IO) {
        val account = requireAccount()
        val davBasePath = "/remote.php/dav/files/${account.username}"
        // Normalized form of the listed folder, for the parser's self-entry exclusion below.
        val listedPath = relativePath.split("/").filter { it.isNotEmpty() }.joinToString("/")

        val body = """
            <?xml version="1.0"?>
            <d:propfind xmlns:d="DAV:">
              <d:prop><d:displayname/><d:resourcetype/><d:getcontenttype/><d:getcontentlength/><d:getlastmodified/></d:prop>
            </d:propfind>
        """.trimIndent().toRequestBody("application/xml".toMediaType())

        val request = Request.Builder()
            .url(davUrl(account, relativePath))
            .method("PROPFIND", body)
            .header("Depth", "1")
            .header("Authorization", basicAuth(account))
            .build()

        client.newCall(request).execute().use { response ->
            if (response.code == 401) throw badCredentials()
            if (response.code != 207) throw IOException("Nextcloud returned HTTP ${response.code}.")
            val xml = response.body?.string() ?: throw IOException("Unexpected response from the Nextcloud server.")
            parseMultistatus(xml, davBasePath, listedPath)
        }
    }

    /**
     * Minimal WebDAV `multistatus` parser for folder listings. Namespace-aware, matching on local
     * names only (servers vary between `d:` and `D:` prefixes).
     *
     * A Depth-1 PROPFIND's multistatus includes the listed folder ITSELF as one of its responses —
     * without excluding it, every folder appears to contain itself (an infinite "Photos inside
     * Photos" loop when browsing). The exclusion must compare full relative paths, not just check
     * "is this the root": listing "a/b" includes an entry whose path is "a/b" at any depth.
     */
    private fun parseMultistatus(xml: String, davBasePath: String, listedPath: String): List<NextcloudFile> {
        val results = mutableListOf<NextcloudFile>()
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(xml.reader())
        }
        val dateFormatter = rfc1123Formatter()

        var inResponse = false
        var href = ""
        var displayName: String? = null
        var contentType: String? = null
        var contentLength: Long? = null
        var modifiedMs: Long? = null
        var isCollection = false
        var text = StringBuilder()

        fun appendCurrent() {
            val decoded = Uri.decode(href)
            val baseIndex = decoded.indexOf(davBasePath)
            if (baseIndex < 0) return
            val relative = decoded.substring(baseIndex + davBasePath.length).trim('/')
            if (relative.isEmpty() || relative == listedPath) return // the listed folder itself
            val fallbackName = relative.substringAfterLast('/')
            results.add(
                NextcloudFile(
                    path = relative,
                    name = displayName ?: fallbackName,
                    isDirectory = isCollection,
                    contentType = contentType,
                    size = contentLength,
                    modifiedMs = modifiedMs
                )
            )
        }

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    text = StringBuilder()
                    when (parser.name) {
                        "response" -> {
                            inResponse = true
                            href = ""
                            displayName = null
                            contentType = null
                            contentLength = null
                            modifiedMs = null
                            isCollection = false
                        }
                        "collection" -> isCollection = true
                    }
                }
                XmlPullParser.TEXT -> text.append(parser.text)
                XmlPullParser.END_TAG -> {
                    val trimmed = text.toString().trim()
                    when (parser.name) {
                        "href" -> if (inResponse && href.isEmpty()) href = trimmed
                        "displayname" -> if (inResponse && displayName == null && trimmed.isNotEmpty()) displayName = trimmed
                        "getcontenttype" -> if (inResponse && trimmed.isNotEmpty()) contentType = trimmed
                        "getcontentlength" -> if (inResponse) contentLength = trimmed.toLongOrNull()
                        "getlastmodified" -> if (inResponse && trimmed.isNotEmpty()) {
                            modifiedMs = runCatching { dateFormatter.parse(trimmed)?.time }.getOrNull()
                        }
                        "response" -> {
                            inResponse = false
                            appendCurrent()
                        }
                    }
                }
            }
            event = parser.next()
        }
        return results.sortedNewestFirst()
    }

    // -------------------------------------------------------------------------
    // Thumbnails (the picker's photo grid)
    // -------------------------------------------------------------------------

    /**
     * Server-generated square thumbnail via Nextcloud's authenticated `core/preview` endpoint
     * (`a=1` keeps aspect by cropping), as a URL + Authorization header for Coil's own loader/cache
     * to fetch. Works for images everywhere and for videos when the server has a video preview
     * provider; the grid shows an icon placeholder on failure.
     */
    fun thumbnailRequest(path: String, modifiedMs: Long? = null, size: Int = 256): NextcloudThumbnailRequest? {
        val account = _account.value ?: return null
        val base = account.server.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addPathSegments("index.php/core/preview.png")
            .addQueryParameter("file", "/$path")
            .addQueryParameter("x", size.toString())
            .addQueryParameter("y", size.toString())
            .addQueryParameter("a", "1")
            .build()
        return NextcloudThumbnailRequest(
            url = url.toString(),
            authorization = basicAuth(account),
            cacheKey = thumbnailKey(account.server, account.username, path, modifiedMs),
        )
    }

    /** One image loader per account, each with its own disk folder ([thumbnailFolder]). */
    private val thumbnailLoaders = HashMap<String, coil.ImageLoader>()

    /** This account's thumbnails in the cache folder (the system may clear it; removed on Disconnect)
     *  (iOS 1c54aa68 `thumbnailFolder`, audit 2026-12-10-6 B2). */
    private fun thumbnailFolder(suffix: String): java.io.File =
        java.io.File(java.io.File(context.cacheDir, "NextcloudThumbnails"), suffix)

    /**
     * The picker grid's loader: the app's, with the thumbnails kept on disk in this account's own
     * folder whatever the server's cache headers say, so [disconnect] can remove them (iOS B2).
     */
    fun thumbnailImageLoader(): coil.ImageLoader? {
        val suffix = currentSuffix ?: return null
        return synchronized(thumbnailLoaders) {
            thumbnailLoaders.getOrPut(suffix) {
                coil.Coil.imageLoader(context).newBuilder()
                    .diskCache {
                        coil.disk.DiskCache.Builder()
                            .directory(java.io.File(thumbnailFolder(suffix), "images"))
                            .maxSizeBytes(THUMBNAIL_DISK_BYTES)
                            .build()
                    }
                    .respectCacheHeaders(false)
                    .build()
            }
        }
    }

    /** Per account: files (by thumbnail key, without its prefix) whose server preview was refused. */
    private val refusedPreviews = HashMap<String, MutableSet<String>>()

    /** Where a refused preview is marked, beside the account's thumbnails (iOS `<key>.nopreview`). */
    private fun refusedFolder(suffix: String): java.io.File = java.io.File(thumbnailFolder(suffix), "refused")

    private fun refusedSet(suffix: String): MutableSet<String> = synchronized(refusedPreviews) {
        refusedPreviews.getOrPut(suffix) {
            refusedFolder(suffix).list()?.filter { it.endsWith(REFUSED_MARK) }?.map { it.removeSuffix(REFUSED_MARK) }
                ?.toMutableSet() ?: mutableSetOf()
        }
    }

    /**
     * Whether the server refused this file's preview: never asked again this launch, nor in a later one while its
     * marker is kept (iOS 1c54aa68 `failedPreviews`, audit 2026-12-10-6 B2: a file with no preview was asked for
     * every time its cell showed). The grid then shows its icon.
     */
    fun isPreviewRefused(cacheKey: String): Boolean {
        val suffix = currentSuffix ?: return false
        val name = cacheKey.removePrefix(THUMBNAIL_KEY_PREFIX)
        return synchronized(refusedPreviews) { name in refusedSet(suffix) }
    }

    /** A preview that failed with HTTP [httpCode]: remembered when the server can't make one ([refusesPreview]);
     *  sign-in, busy and network failures are asked again next time. */
    fun notePreviewFailure(cacheKey: String, httpCode: Int?) {
        if (!refusesPreview(httpCode)) return
        val suffix = currentSuffix ?: return
        val name = cacheKey.removePrefix(THUMBNAIL_KEY_PREFIX)
        val added = synchronized(refusedPreviews) { refusedSet(suffix).add(name) }
        if (!added) return
        val folder = refusedFolder(suffix)
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                folder.mkdirs()
                java.io.File(folder, name + REFUSED_MARK).createNewFile()
            }
        }
    }

    /** The account's thumbnails out of memory and off disk. */
    private fun clearThumbnails(suffix: String) {
        synchronized(refusedPreviews) { refusedPreviews.remove(suffix) }
        clientThumbnails.evictAll()
        val loader = synchronized(thumbnailLoaders) { thumbnailLoaders.remove(suffix) }
        val memory = coil.Coil.imageLoader(context).memoryCache
        memory?.keys?.filter { it.key.startsWith(THUMBNAIL_KEY_PREFIX) }?.forEach { memory.remove(it) }
        val folder = thumbnailFolder(suffix)
        serviceScope.launch(Dispatchers.IO) {
            loader?.diskCache?.let { disk -> runCatching { disk.clear() } }
            loader?.shutdown()
            folder.deleteRecursively()
        }
    }

    // -------------------------------------------------------------------------
    // The picker's own thumbnails (iOS `NextcloudThumbnailCell` steps 2 and 3, `storeThumbnail`)
    // -------------------------------------------------------------------------

    /** In memory, by thumbnail key: the thumbnails this phone made for files the server gave none. */
    private val clientThumbnails = object : android.util.LruCache<String, android.graphics.Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap): Int = value.byteCount
    }
    /** At most 3 originals downloading at once (iOS `downloadGate`, audit 2026-12-10-6 B2). */
    private val downloadGate = kotlinx.coroutines.sync.Semaphore(3)
    /** Thumbnails written since the folder was last trimmed (iOS `thumbnailWrites`). */
    private val clientThumbnailWrites = java.util.concurrent.atomic.AtomicInteger(0)

    /** Where this account's own thumbnails are kept, as iOS keeps them beside the server's: "<key>.thumb". */
    private fun clientThumbnailFile(file: NextcloudFile): java.io.File? {
        val suffix = currentSuffix ?: return null
        val key = thumbnailKeyFor(file) ?: return null
        return java.io.File(java.io.File(thumbnailFolder(suffix), "client"), key + ".thumb")
    }

    private fun thumbnailKeyFor(file: NextcloudFile): String? {
        val account = _account.value ?: return null
        return thumbnailKey(account.server, account.username, file.path, file.modifiedMs).removePrefix(THUMBNAIL_KEY_PREFIX)
    }

    /** A thumbnail this phone already made for [file], in memory. */
    fun cachedClientThumbnail(file: NextcloudFile): android.graphics.Bitmap? = thumbnailKeyFor(file)?.let { clientThumbnails.get(it) }

    /** Whether one was made and kept on disk: the cell then shows it without asking the server (iOS reads its
     *  "<key>.thumb" before asking). */
    fun hasClientThumbnail(file: NextcloudFile): Boolean =
        cachedClientThumbnail(file) != null || clientThumbnailFile(file)?.exists() == true

    /**
     * The picker's own thumbnail for a file whose server preview didn't come (iOS `NextcloudThumbnailCell`): the one
     * kept on disk; else for a photo (a HEIC the server can't preview) its original - at most 25 MB, 3 at once -
     * decoded at grid size; for a video, a frame 0.1 s in, read from the authenticated stream (only the bytes it
     * needs). Kept in memory and in the account's thumbnail folder, removed on Disconnect. Null when none can be made.
     */
    suspend fun clientThumbnail(file: NextcloudFile): android.graphics.Bitmap? {
        val key = thumbnailKeyFor(file) ?: return null
        clientThumbnails.get(key)?.let { return it }
        val disk = clientThumbnailFile(file) ?: return null
        val account = _account.value ?: return null
        val bitmap = withContext(Dispatchers.IO) {
            if (disk.exists()) {
                android.graphics.BitmapFactory.decodeFile(disk.absolutePath)?.let { return@withContext it to false }
            }
            val made = when {
                file.isImage -> {
                    val bytes = fileData(account, file.path, file.size) ?: return@withContext null
                    if (coroutineContext[kotlinx.coroutines.Job]?.isActive == false) return@withContext null
                    decodeThumbnail(bytes, 512)
                }
                file.isVideo -> videoFrame(account, file.path, 512)
                else -> null
            }
            made?.let { it to true }
        } ?: return null
        clientThumbnails.put(key, bitmap.first)
        if (bitmap.second) writeClientThumbnail(disk, bitmap.first)
        return bitmap.first
    }

    /** A file's bytes over WebDAV, capped at [maxBytes]: refused from its listed size or Content-Length, else the
     *  read stops once past the cap (iOS `fileData`, audit 2026-12-10-3 L8). Null on any failure. */
    private suspend fun fileData(account: NextcloudAccount, path: String, knownSize: Long?, maxBytes: Long = 25_000_000L): ByteArray? {
        if (knownSize != null && knownSize > maxBytes) return null
        // a cell scrolled away while waiting its turn gives the turn up
        return downloadGate.withPermit {
            withContext(Dispatchers.IO) {
                val call = client.newCall(Request.Builder().url(davUrl(account, path)).header("Authorization", basicAuth(account)).build())
                val job = coroutineContext[kotlinx.coroutines.Job]
                val handle = job?.invokeOnCompletion { call.cancel() }
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) return@withContext null
                        val body = response.body ?: return@withContext null
                        if (body.contentLength() > maxBytes) return@withContext null
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(64 * 1024)
                        body.byteStream().use { input ->
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                if (out.size() > maxBytes) return@withContext null
                            }
                        }
                        out.toByteArray()
                    }
                } catch (e: Exception) {
                    null
                } finally {
                    handle?.dispose()
                }
            }
        }
    }

    /** [bytes] decoded at most [maxPixel] on the longer side (HEIC included, from Android 9 as iOS reads it). */
    private fun decodeThumbnail(bytes: ByteArray, maxPixel: Int): android.graphics.Bitmap? = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            val source = android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val longer = maxOf(w, h)
                if (longer > maxPixel) {
                    val scale = maxPixel.toDouble() / longer
                    decoder.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
                }
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPixel) sample *= 2
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }.getOrNull()

    /** A frame 0.1 s in (or the first after it), at most [maxPixel] on the longer side, turned as the video is shown,
     *  read over the authenticated stream (iOS `videoFrame`, `AVAssetImageGenerator`). */
    private fun videoFrame(account: NextcloudAccount, path: String, maxPixel: Int): android.graphics.Bitmap? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(davUrl(account, path).toString(), mapOf("Authorization" to basicAuth(account)))
            val option = android.media.MediaMetadataRetriever.OPTION_NEXT_SYNC
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(100_000L, option, maxPixel, maxPixel)
            } else {
                retriever.getFrameAtTime(100_000L, option)?.let { frame ->
                    val longer = maxOf(frame.width, frame.height)
                    if (longer <= maxPixel) frame
                    else android.graphics.Bitmap.createScaledBitmap(frame, maxOf(1, frame.width * maxPixel / longer), maxOf(1, frame.height * maxPixel / longer), true)
                }
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Kept as a JPEG at 0.8 (iOS `storeThumbnail`); every 100 writes the folder keeps its newest 2,000 files. */
    private fun writeClientThumbnail(target: java.io.File, bitmap: android.graphics.Bitmap) {
        val trim = clientThumbnailWrites.incrementAndGet() % 100 == 0
        serviceScope.launch(Dispatchers.IO) {
            runCatching {
                target.parentFile?.mkdirs()
                val temp = java.io.File(target.parentFile, target.name + ".tmp")
                temp.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
                temp.renameTo(target)
            }
            if (!trim) return@launch
            val files = target.parentFile?.listFiles()?.takeIf { it.size > 2_000 } ?: return@launch
            files.sortedByDescending { it.lastModified() }.drop(2_000).forEach { it.delete() }
        }
    }

    // -------------------------------------------------------------------------
    // Public share links (OCS files_sharing API)
    // -------------------------------------------------------------------------

    /**
     * Creates a public link share (shareType 3) for [relativePath] and returns its `/s/TOKEN`
     * URL — the exact form the link-preview feature renders. If the file already has a public
     * link (creating again can fail on some configs), the existing link is reused.
     */
    suspend fun createPublicShareLink(relativePath: String): String = withContext(Dispatchers.IO) {
        val account = requireAccount()
        val request = Request.Builder()
            .url("${account.server}/ocs/v2.php/apps/files_sharing/api/v1/shares?format=json")
            .post(
                FormBody.Builder()
                    .add("path", "/$relativePath")
                    .add("shareType", "3")
                    .build()
            )
            .header("Authorization", basicAuth(account))
            .header("OCS-APIRequest", "true")
            .build()

        val code = client.newCall(request).execute().use { response ->
            if (response.code == 401) throw badCredentials()
            if (response.isSuccessful) {
                val body = response.body?.string()
                val url = body?.let { shareUrlFromOcsObject(it) }
                if (url != null) return@withContext url
            }
            response.code
        }
        existingPublicShareLink(account, relativePath)?.let { return@withContext it }
        // OCS answers 403 when public links are off, and 404 when the sharing app is (iOS 1c54aa68, audit 2026-12-10-5 L6)
        if (code == 403 || code == 404) throw IOException(SHARING_DISABLED_MESSAGE)
        if (code !in 200..299) throw IOException("Nextcloud returned HTTP $code.")
        throw IOException("Unexpected response from the Nextcloud server.")
    }

    private fun existingPublicShareLink(account: NextcloudAccount, relativePath: String): String? {
        val base = account.server.toHttpUrlOrNull() ?: return null
        val url = base.newBuilder()
            .addPathSegments("ocs/v2.php/apps/files_sharing/api/v1/shares")
            .addQueryParameter("format", "json")
            .addQueryParameter("path", "/$relativePath")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", basicAuth(account))
            .header("OCS-APIRequest", "true")
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val list = JSONObject(body).getJSONObject("ocs").optJSONArray("data") ?: return null
                for (i in 0 until list.length()) {
                    val share = list.optJSONObject(i) ?: continue
                    if (share.optInt("share_type", -1) == 3) {
                        val shareUrl = share.optString("url").takeIf { it.isNotEmpty() }
                        if (shareUrl != null) return shareUrl
                    }
                }
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun shareUrlFromOcsObject(body: String): String? = runCatching {
        JSONObject(body).getJSONObject("ocs").getJSONObject("data").optString("url").takeIf { it.isNotEmpty() }
    }.getOrNull()

    // -------------------------------------------------------------------------
    // Media sending ("Send Media via Nextcloud" — photos/voice notes as share links)
    // -------------------------------------------------------------------------

    /**
     * Uploads one media file to `K/Media/` and returns a public `/s/TOKEN` share link for it —
     * the whole "send a photo as a link instead of on-chain bytes" flow in one call. The stored
     * name is prefixed with 8 random hex chars so two `photo_<ts>.jpg` sends can never collide
     * (a PUT to an existing WebDAV path silently overwrites). Throws on any failure; callers fall
     * back to the embedded on-chain envelope.
     */
    suspend fun uploadMediaAndShare(bytes: ByteArray, filename: String, contentType: String): String =
        uploadMediaAndShareDetailed(bytes, filename, contentType).url

    /** What a media upload went up as: its share link, and the name and size of the file as uploaded (after a photo's
     *  location came out), for the sender's own preview card (iOS `seedNextcloudPreview`). */
    data class MediaUpload(val url: String, val filename: String, val byteSize: Long)

    suspend fun uploadMediaAndShareDetailed(bytes: ByteArray, filename: String, contentType: String): MediaUpload {
        // A photo goes to a public link: its location goes first (iOS 1c54aa68 `MediaLocationStrip`, audit 2026-12-10-4 M5).
        // One that can't be cleaned isn't uploaded.
        val photo = if (contentType.lowercase().startsWith("image/")) {
            withContext(Dispatchers.Default) {
                com.kachat.app.util.MediaLocationStrip.shareablePhoto(context, bytes, filename, contentType)
            } ?: throw IOException("Could not read the selected photo.")
        } else {
            com.kachat.app.util.MediaLocationStrip.Photo(bytes, filename, contentType)
        }
        val mediaType = photo.contentType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        val url = uploadMediaAndShare(photo.bytes.toRequestBody(mediaType), photo.filename)
        return MediaUpload(url, photo.filename, photo.bytes.size.toLong())
    }

    /**
     * The same upload-and-share for a file too large to hold in memory - a video picked from the
     * library with "Send Photo or Video via Nextcloud" (iOS a890102). [body] streams the bytes
     * straight from wherever they live into the PUT.
     */
    suspend fun uploadMediaAndShare(body: okhttp3.RequestBody, filename: String): String {
        migrateLegacyFolderIfNeeded()
        val relativePath = withContext(Dispatchers.IO) {
            val account = requireAccount()

            // Ensure K/ then K/Media/ exist. MKCOL answers 405 when the folder is
            // already there, which is the common case after the first send.
            for (folder in listOf(BACKUP_FOLDER_NAME, MEDIA_FOLDER_PATH)) {
                val mkcol = Request.Builder()
                    .url(davUrl(account, folder))
                    .method("MKCOL", null)
                    .header("Authorization", basicAuth(account))
                    .build()
                client.newCall(mkcol).execute().use { response ->
                    if (response.code == 401) throw badCredentials()
                    if (response.code == 507) throw IOException(QUOTA_EXCEEDED_MESSAGE)  // (iOS 1c54aa68, audit 2026-12-10-5 L6)
                    if (!response.isSuccessful && response.code != 405) {
                        throw IOException("Nextcloud returned HTTP ${response.code}.")
                    }
                }
            }

            // iOS sanitizedMediaFilename: letters, marks and digits of any script stay (CharacterSet.alphanumerics), and "._-"
            val sanitized = sanitizedMediaFilename(filename)
            val uniqueName = "${java.util.UUID.randomUUID().toString().replace("-", "").take(8)}_$sanitized"
            val path = "$MEDIA_FOLDER_PATH/$uniqueName"

            val put = Request.Builder()
                .url(davUrl(account, path))
                .put(body)
                .header("Authorization", basicAuth(account))
                .build()
            client.newCall(put).execute().use { response ->
                if (response.code == 401) throw badCredentials()
                if (response.code == 507) throw IOException(QUOTA_EXCEEDED_MESSAGE)  // (iOS 1c54aa68, audit 2026-12-10-5 L6)
                if (!response.isSuccessful) throw IOException("Nextcloud returned HTTP ${response.code}.")
            }
            path
        }
        return try {
            createPublicShareLink(relativePath)
        } catch (e: Exception) {
            // no link, no message: the uploaded file would sit in K/Media for nothing (iOS 1c54aa68, audit 2026-12-10-5 L6)
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { deleteUploadedFile(relativePath) }
            throw e
        }
    }

    /** Best effort: a file a send uploaded and can't use (iOS 1c54aa68 `deleteUploadedFile`). */
    private fun deleteUploadedFile(relativePath: String) {
        val account = _account.value ?: return
        val status = runCatching {
            val request = Request.Builder()
                .url(davUrl(account, relativePath))
                .delete()
                .header("Authorization", basicAuth(account))
                .build()
            client.newCall(request).execute().use { it.code }
        }.getOrNull()
        Log.i(TAG, "Removed an upload with no share link (status ${status ?: "none"})")
    }

    // -------------------------------------------------------------------------
    // The "KaChat" folder becomes "K" (iOS 961fc05a, owner 2026-11-25; NEXTCLOUD_SYNC.md §2)
    // -------------------------------------------------------------------------

    private val legacyFolderPrefs = context.getSharedPreferences(LEGACY_FOLDER_PREFS, Context.MODE_PRIVATE)
    /** Accounts (wallet suffix|server|user) whose old folder was already looked at this session. */
    private val legacyFolderChecked = java.util.Collections.synchronizedSet(HashSet<String>())
    /** The migration running for each account, so concurrent callers (connect, a backup, the
     *  watcher, a media send) await the one in flight instead of each issuing a MOVE (audit
     *  2026-11-25 C7). */
    private val legacyFolderMigrations = HashMap<String, kotlinx.coroutines.Deferred<Unit>>()

    /**
     * Reads the old folder's contacts file into this account's contacts by the usual rules
     * (NEXTCLOUD_SYNC.md: newest edit or deletion wins per address), set by
     * [NextcloudSyncService]: (raw file, wallet) -> true once dealt with (a file that isn't this
     * account's included), false to try again later (no key yet, the wallet changed).
     */
    @Volatile
    var legacyContactsMerger: (suspend (raw: String, wallet: String) -> Boolean)? = null

    /**
     * Moves the old "KaChat" folder to "K" the first time this account touches Nextcloud since
     * the rename (owner, 2026-11-25), one WebDAV MOVE, so the contacts backup, exports and media
     * all come along (public share links follow the file, not the path). Only for the default
     * folder (or one the search linked at the root "KaChat"): a folder the user picked stays.
     * When "K" already exists the old folder stays put: a contacts backup "K" lacks is moved in,
     * and one both hold is merged into the contacts ([legacyContactsMerger]), which the next sync
     * writes to "K". Failures leave everything as it was; the next call tries again, except a MOVE
     * refused with only "KaChat" there, which keeps using "KaChat" and is tried again after a day.
     *
     * One run per account at a time, registered before its first suspension; every later caller
     * awaits that run. Once settled it's remembered on the phone and looked at again weekly
     * ([force], from connect, looks now).
     */
    suspend fun migrateLegacyFolderIfNeeded(force: Boolean = false) {
        val account = _account.value ?: return
        val wallet = currentWalletAddress ?: return
        val suffix = currentSuffix ?: return
        val accountKey = "$suffix|${account.server}|${account.username}"
        synchronized(legacyFolderMigrations) { legacyFolderMigrations[accountKey] }?.let {
            it.await()
            return
        }
        if (!force) {
            if (accountKey in legacyFolderChecked) return
            val now = System.currentTimeMillis()
            val checkedAt = legacyFolderPrefs.getLong("checked|$accountKey", 0L)
            if (checkedAt > 0L && now - checkedAt < LEGACY_FOLDER_RECHECK_MS) {
                legacyFolderChecked += accountKey
                return
            }
            // a MOVE that failed lately: "KaChat" is in use meanwhile, tried again after a day
            if (now < legacyFolderPrefs.getLong("retry|$accountKey", 0L)) return
        }
        val task = synchronized(legacyFolderMigrations) {
            legacyFolderMigrations[accountKey] ?: serviceScope.async<Unit>(Dispatchers.IO) {
                try {
                    runLegacyFolderMigration(wallet, account, accountKey)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "The KaChat folder check failed: ${e.message}")
                }
            }.also { legacyFolderMigrations[accountKey] = it }
        }
        try {
            task.await()
        } finally {
            synchronized(legacyFolderMigrations) {
                if (legacyFolderMigrations[accountKey] === task) legacyFolderMigrations.remove(accountKey)
            }
        }
    }

    /** Settled for this account: not looked at again this session, nor for a week. */
    private fun markLegacyFolderSettled(accountKey: String) {
        legacyFolderChecked += accountKey
        legacyFolderPrefs.edit()
            .putLong("checked|$accountKey", System.currentTimeMillis())
            .remove("retry|$accountKey")
            .apply()
    }

    /** Every folder-move record of this wallet's accounts (their keys carry its suffix). */
    private fun removeLegacyFolderState(walletSuffix: String) {
        val editor = legacyFolderPrefs.edit()
        for (key in legacyFolderPrefs.all.keys) {
            if (key.substringAfter('|').startsWith("$walletSuffix|")) editor.remove(key)
        }
        editor.apply()
        synchronized(legacyFolderChecked) { legacyFolderChecked.removeAll { it.startsWith("$walletSuffix|") } }
    }

    /**
     * The migration itself. [listFolder] and [setBackupFolder] act on the CURRENT account, so the
     * account is re-checked after every request: a wallet switch mid-move drops the rest (the new
     * account runs its own).
     */
    private suspend fun runLegacyFolderMigration(wallet: String, account: NextcloudAccount, accountKey: String) {
        fun stillCurrent(): Boolean {
            val current = _account.value
            return currentWalletAddress == wallet && current != null && current.server == account.server && current.username == account.username
        }
        suspend fun rootFolders(): Pair<Boolean, Boolean>? {
            val root = runCatching { listFolder("") }.getOrNull() ?: return null
            if (!stillCurrent()) return null
            // exact case: "k" or "kachat" at the root is someone's own folder
            return root.any { it.isDirectory && it.name == LEGACY_BACKUP_FOLDER_NAME } to
                root.any { it.isDirectory && it.name == BACKUP_FOLDER_NAME }
        }
        val legacy = LEGACY_BACKUP_FOLDER_NAME
        val chosen = account.backupFolder
        if (chosen != null && chosen != legacy && chosen != BACKUP_FOLDER_NAME) {
            markLegacyFolderSettled(accountKey)
            return
        }
        var (hasLegacy, hasNew) = rootFolders() ?: return
        if (!hasLegacy) {
            if (chosen != null) setBackupFolder(null)
            markLegacyFolderSettled(accountKey)
            return
        }
        if (!hasNew) {
            if (move(account, legacy, BACKUP_FOLDER_NAME)) {
                if (!stillCurrent()) return
                Log.i(TAG, "Moved the KaChat folder to K")
                if (chosen != null) setBackupFolder(null)
                markLegacyFolderSettled(accountKey)
                return
            }
            // A failed MOVE may still mean the folder moved (another device, or an answer lost on
            // the way back): look again before deciding which folder to use.
            val again = rootFolders() ?: return
            hasLegacy = again.first
            hasNew = again.second
            if (!hasLegacy) {
                if (hasNew) {
                    if (chosen != null) setBackupFolder(null)
                    markLegacyFolderSettled(accountKey)
                }
                return
            }
            if (!hasNew) {
                // really still only "KaChat": keep using it, and try again in a day
                if (chosen == null) setBackupFolder(legacy)
                legacyFolderPrefs.edit()
                    .putLong("retry|$accountKey", System.currentTimeMillis() + LEGACY_FOLDER_RETRY_MS)
                    .apply()
                return
            }
            // both there now: on to the merge
        }
        if (chosen != null) setBackupFolder(null)
        // Both there: bring the contacts backup over if "K" has none, else merge the old one in.
        val newListing = runCatching { listFolder(BACKUP_FOLDER_NAME) }.getOrNull() ?: return
        if (!stillCurrent()) return
        val oldListing = runCatching { listFolder(legacy) }.getOrNull() ?: return
        if (!stillCurrent()) return
        val newHasBackup = newListing.any { !it.isDirectory && it.name == BACKUP_FILE_NAME }
        val oldHasBackup = oldListing.any { !it.isDirectory && it.name == BACKUP_FILE_NAME }
        if (!oldHasBackup) {
            markLegacyFolderSettled(accountKey)
            return
        }
        val oldPath = "$legacy/$BACKUP_FILE_NAME"
        if (!newHasBackup) {
            if (move(account, oldPath, "$BACKUP_FOLDER_NAME/$BACKUP_FILE_NAME")) {
                if (stillCurrent()) markLegacyFolderSettled(accountKey)
                return
            }
            if (!stillCurrent()) return
            val listing = runCatching { listFolder(BACKUP_FOLDER_NAME) }.getOrNull() ?: return
            if (!stillCurrent() || listing.none { !it.isDirectory && it.name == BACKUP_FILE_NAME }) return
            // "K" has one after all: merge the old one in below
        }
        // The same old file as last time is merged already: no download (audit 2026-11-25 M3).
        // A file whose ETag can't be read is merged anyway; merging again changes nothing.
        val oldEtag = runCatching { fetchBackupEtag(account, legacy) }.getOrNull()
        if (!stillCurrent()) return
        if (oldEtag != null && legacyFolderPrefs.getString("etag|$accountKey", null) == oldEtag) {
            markLegacyFolderSettled(accountKey)
            return
        }
        val merger = legacyContactsMerger ?: return
        val raw = runCatching { String(downloadFile(oldPath), Charsets.UTF_8) }.getOrNull() ?: return
        if (!stillCurrent()) return
        if (merger(raw, wallet)) {
            if (oldEtag != null) legacyFolderPrefs.edit().putString("etag|$accountKey", oldEtag).apply()
            markLegacyFolderSettled(accountKey)
        }
    }

    /** WebDAV MOVE of [from] to [to] (paths under the user's files), never overwriting. */
    private suspend fun move(account: NextcloudAccount, from: String, to: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(davUrl(account, from))
                .method("MOVE", null)
                .header("Destination", davUrl(account, to).toString())
                .header("Overwrite", "F")
                .header("Authorization", basicAuth(account))
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    // -------------------------------------------------------------------------
    // Chat-history backup (WebDAV PUT/GET of the archive JSON)
    // -------------------------------------------------------------------------

    /**
     * One read, merge, write of `kachat-contacts.json` (iOS performBackup). [buildBody] receives the
     * raw server content, null for a genuine 404 (no file yet), and returns what to write, or null
     * when the file already holds everything: nothing is written then. It throws, so nothing is
     * written either, on a file that must not be touched. A download that failed or stopped early
     * throws here, before [buildBody] ever sees it: a transfer problem says nothing about the file,
     * so it is never a reason to overwrite.
     *
     * The active wallet is re-checked after the download and again right before the PUT (§4.7):
     * a switch mid-sync aborts instead of writing one account's contacts into another's file.
     *
     * Returns the file's WebDAV ETag (`OC-ETag` then `ETag` on the PUT response, with a Depth-0
     * PROPFIND fallback for proxies that strip both), or null when nothing yielded one.
     * [NextcloudSyncService] records it so its remote change watcher never mistakes this device's
     * own write for another device's change. Throws [NextcloudUploadCutOffException] when the
     * server kept fewer bytes than were sent (§4.6).
     */
    suspend fun runBackup(settleFolder: Boolean = true, buildBody: suspend (String?) -> String?): String? {
        // "KaChat" -> "K" settled first, so the file read and written is the one that stays. A
        // caller that holds a lock the folder move's contacts merge takes settles it before that
        // lock and passes false.
        if (settleFolder) migrateLegacyFolderIfNeeded()
        return runBackupLocked(buildBody)
    }

    private suspend fun runBackupLocked(buildBody: suspend (String?) -> String?): String? = backupMutex.withLock {
        runBackupPasses(buildBody)
    }

    /**
     * The PUT is conditional on the file being the one this pass read (iOS 46bde0ad, audit
     * 2026-12-01-3 R7): another device writing between the download and the upload used to be
     * overwritten. When it was (HTTP 412), the pass reads, merges and writes again, up to
     * [BACKUP_CHANGED_RETRIES] times in all.
     */
    private suspend fun runBackupPasses(buildBody: suspend (String?) -> String?): String? {
        for (attempt in 1..BACKUP_CHANGED_RETRIES) {
            try {
                return runBackupPass(buildBody)
            } catch (e: BackupChangedOnServerException) {
                if (attempt >= BACKUP_CHANGED_RETRIES) break
                Log.i(TAG, "The contacts file changed during the backup; merging again")
            }
        }
        throw IOException("Nextcloud returned HTTP 412.")
    }

    /** Another device wrote the contacts file after this pass read it (HTTP 412 on the PUT). */
    private class BackupChangedOnServerException : Exception()

    /** What the backup PUT requires of the file on the server (iOS `UploadCondition`). */
    internal sealed class UploadCondition {
        /** still the version with this ETag (normalized) */
        data class IfMatch(val etag: String) : UploadCondition()
        /** no file yet */
        object IfNoneMatch : UploadCondition()
        /** unknown (the ETag read failed): written as before */
        object None : UploadCondition()
    }

    private suspend fun runBackupPass(buildBody: suspend (String?) -> String?): String? {
        // Snapshot the account/folder/wallet so a wallet switch mid-backup can't redirect the upload.
        val account = requireAccount()
        val folder = backupFolderPath
        val walletAtStart = currentWalletAddress ?: throw IOException("Open a wallet account before backing up.")
        // The ETag before the download, from WebDAV's getetag rather than the GET's header (a
        // compressing proxy can rewrite that one, and the PUT would then never match). Read first,
        // so a file replaced between the two makes the PUT fail and the pass run again: the safe
        // direction. Unreadable: the PUT goes unconditionally, as before (R7).
        val condition: UploadCondition = try {
            fetchBackupEtag(account, folder)?.let { UploadCondition.IfMatch(it) } ?: UploadCondition.IfNoneMatch
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            UploadCondition.None
        }
        val existingRemote = readBackupBody(account, folder, onProgress = null)
        ensureWalletUnchanged(walletAtStart)
        val body = buildBody(existingRemote)
        ensureWalletUnchanged(walletAtStart)
        if (body == null) return runCatching { fetchBackupEtag(account, folder) }.getOrNull()
        return writeAndVerifyBackup(body, account, folder, condition)
    }

    /**
     * Backups run one at a time on this device. Back Up Now and the automatic sync both come
     * through here, and two uploads of the same file at once had Nextcloud answering the second
     * with HTTP 423 - its write lock on the file. A caller arriving while one runs waits for it,
     * then does its own read-merge-upload on top of what that one wrote (iOS 6551904).
     */
    private val backupMutex = kotlinx.coroutines.sync.Mutex()

    /** NEXTCLOUD_SYNC.md §4.7: one wallet's history must never land in another's file. */
    private fun ensureWalletUnchanged(walletAtStart: String) {
        if (currentWalletAddress != walletAtStart) throw IOException("The active account changed during the sync.")
    }

    /**
     * Steps 5 and 6 of a sync (NEXTCLOUD_SYNC.md §4, iOS d57019a `performBackup`): PUT the body,
     * then read back the stored size with one Depth-0 PROPFIND and compare it with the bytes
     * sent. A relay that cuts a large PUT leaves a short file, which the next sync would read as
     * damaged - so a mismatch on our own write ([isUploadCutOff]) is reported plainly as
     * [NextcloudUploadCutOffException] rather than letting sync go round in circles. A failed
     * PROPFIND skips the check (no evidence either way), like iOS.
     *
     * The same PROPFIND's ETag doubles as the fallback when a proxy stripped the PUT response's
     * ETag headers (§4.5), so the common case still costs one request.
     */
    private suspend fun writeAndVerifyBackup(archiveJson: String, account: NextcloudAccount, folder: String, condition: UploadCondition): String? {
        // The exact bytes the PUT carries - the size the server must report back.
        val bytes = archiveJson.toByteArray(Charsets.UTF_8)
        val putEtag = uploadBackup(bytes, account, folder, condition)
        val stat = runCatching { statBackup(account, folder) }.getOrNull()
        if (isUploadCutOff(bytes.size.toLong(), stat?.size, putEtag, stat?.etag)) {
            Log.w(TAG, "Backup upload cut off: server stored ${stat?.size} of ${bytes.size} bytes")
            throw NextcloudUploadCutOffException(sentBytes = bytes.size.toLong(), storedBytes = stat?.size ?: 0L)
        }
        return putEtag ?: stat?.etag ?: runCatching { fetchBackupEtag(account, folder) }.getOrNull()
    }

    /**
     * Uploads the contacts to `<backup folder>/kachat-contacts.json`, creating the folder first
     * (MKCOL answers 405 when it already exists — fine; a user-picked folder always already
     * exists since it was chosen through the folder browser). Overwrites in place, only the
     * version [condition] names (a 412 throws [BackupChangedOnServerException], iOS 46bde0ad R7):
     * every caller goes through [runBackup] and the body is a merge, not a replacement.
     * Returns the new file's ETag when the server sends one on the PUT response, else null:
     * `OC-ETag` first - Nextcloud's canonical header - then `ETag` (NEXTCLOUD_SYNC.md §4.5, same
     * order as iOS).
     */
    private suspend fun uploadBackup(archiveBytes: ByteArray, account: NextcloudAccount, folder: String, condition: UploadCondition): String? = withContext(Dispatchers.IO) {
        val folderUrl = davUrl(account, folder)

        val mkcol = Request.Builder()
            .url(folderUrl)
            .method("MKCOL", null)
            .header("Authorization", basicAuth(account))
            .build()
        client.newCall(mkcol).execute().use { response ->
            if (response.code == 401) throw badCredentials()
            if (!response.isSuccessful && response.code != 405) {
                throw IOException("Nextcloud returned HTTP ${response.code}.")
            }
        }

        val putBuilder = Request.Builder()
            .url(folderUrl.newBuilder().addPathSegment(BACKUP_FILE_NAME).build())
            .put(archiveBytes.toRequestBody("application/json".toMediaType()))
            .header("Authorization", basicAuth(account))
        uploadConditionHeader(condition)?.let { (name, value) -> putBuilder.header(name, value) }
        val put = putBuilder.build()
        var attempt = 0
        while (true) {
            val outcome = backupWriteClient.newCall(put).execute().use { response ->
                if (response.code == 401) throw badCredentials()
                // the file isn't the one this pass read: [runBackupPasses] merges again (R7)
                if (response.code == 412) throw BackupChangedOnServerException()
                // 423 Locked: another device, or this one's own sync, is reading or writing the
                // archive. The lock clears in seconds, so wait it out rather than failing the
                // backup - only a lock that never clears is worth telling the user about.
                if (response.code == 423) return@use null
                if (!response.isSuccessful) throw IOException("Nextcloud returned HTTP ${response.code}.")
                normalizeEtag(response.header("OC-ETag") ?: response.header("ETag")) to true
            }
            if (outcome != null) return@withContext outcome.first
            if (attempt >= LOCK_RETRY_DELAYS_SECONDS.size) {
                throw IOException(
                    "Nextcloud has the backup file locked (HTTP 423): another device or sync is reading " +
                        "or writing it right now. Try again in a minute. If it keeps happening, the lock is " +
                        "stale on the server - clear it with occ (maintenance mode on, empty the file locks, off).",
                )
            }
            android.util.Log.i(TAG, "Backup file locked (HTTP 423), retrying in ${LOCK_RETRY_DELAYS_SECONDS[attempt]}s")
            kotlinx.coroutines.delay(LOCK_RETRY_DELAYS_SECONDS[attempt] * 1000L)
            attempt++
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    /**
     * The backup file's current WebDAV ETag via a Depth-0 PROPFIND asking for `getetag` only —
     * headers and a tiny multistatus body, never the file itself. This is the change watcher's
     * ~10s poll ([NextcloudSyncService]), so it must stay this cheap. Null means no backup file
     * exists yet (404 on the file or its folder); any other failure throws so the watcher can
     * back off instead of mistaking an outage for "no change".
     */
    suspend fun fetchBackupEtag(): String? {
        val account = requireAccount()
        return fetchBackupEtag(account, backupFolderPath)
    }

    private suspend fun fetchBackupEtag(account: NextcloudAccount, folder: String): String? = withContext(Dispatchers.IO) {
        val body = """
            <?xml version="1.0"?>
            <d:propfind xmlns:d="DAV:"><d:prop><d:getetag/></d:prop></d:propfind>
        """.trimIndent().toRequestBody("application/xml".toMediaType())
        val request = Request.Builder()
            .url(davUrl(account, "$folder/$BACKUP_FILE_NAME"))
            .method("PROPFIND", body)
            .header("Depth", "0")
            .header("Authorization", basicAuth(account))
            .build()
        client.newCall(request).execute().use { response ->
            when {
                response.code == 404 -> null
                response.code == 401 -> throw badCredentials()
                response.code != 207 -> throw IOException("Nextcloud returned HTTP ${response.code}.")
                else -> {
                    val xml = response.body?.string() ?: throw IOException("Unexpected response from the Nextcloud server.")
                    parseEtagFromMultistatus(xml)
                        ?: throw IOException("Unexpected response from the Nextcloud server.")
                }
            }
        }
    }

    /** The backup file's ETag and stored byte count, as one Depth-0 PROPFIND reports them. */
    private data class BackupStat(val etag: String?, val size: Long?)

    /**
     * The verify step's read-back (NEXTCLOUD_SYNC.md §4.6): one Depth-0 PROPFIND asking for
     * `getetag` and `getcontentlength` together, so the size and the ETag that says whose write
     * it is describe the same version of the file. Null on 404; any other failure throws.
     */
    private suspend fun statBackup(account: NextcloudAccount, folder: String): BackupStat? = withContext(Dispatchers.IO) {
        val body = """
            <?xml version="1.0"?>
            <d:propfind xmlns:d="DAV:"><d:prop><d:getetag/><d:getcontentlength/></d:prop></d:propfind>
        """.trimIndent().toRequestBody("application/xml".toMediaType())
        val request = Request.Builder()
            .url(davUrl(account, "$folder/$BACKUP_FILE_NAME"))
            .method("PROPFIND", body)
            .header("Depth", "0")
            .header("Authorization", basicAuth(account))
            .build()
        client.newCall(request).execute().use { response ->
            when {
                response.code == 404 -> null
                response.code == 401 -> throw badCredentials()
                response.code != 207 -> throw IOException("Nextcloud returned HTTP ${response.code}.")
                else -> parseBackupStat(
                    response.body?.string() ?: throw IOException("Unexpected response from the Nextcloud server.")
                )
            }
        }
    }

    /** Pulls the first `getetag` value out of a PROPFIND multistatus (namespace-agnostic). */
    private fun parseEtagFromMultistatus(xml: String): String? = parseBackupStat(xml).etag

    /** The first `getetag` and `getcontentlength` values in a PROPFIND multistatus
     *  (namespace-agnostic; either is null when absent or unparseable). */
    private fun parseBackupStat(xml: String): BackupStat {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(xml.reader())
        }
        var etag: String? = null
        var size: Long? = null
        var current: String? = null
        val text = StringBuilder()
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> if (parser.name == "getetag" || parser.name == "getcontentlength") {
                    current = parser.name
                    text.setLength(0)
                }
                XmlPullParser.TEXT -> if (current != null) text.append(parser.text)
                XmlPullParser.END_TAG -> if (parser.name == current) {
                    if (current == "getetag" && etag == null) etag = normalizeEtag(text.toString())
                    if (current == "getcontentlength" && size == null) size = text.toString().trim().toLongOrNull()
                    current = null
                }
            }
            event = parser.next()
        }
        return BackupStat(etag, size)
    }

    /** Strips the weak-validator prefix and surrounding quotes so PUT-header and PROPFIND forms
     *  of the same ETag compare equal. */
    private fun normalizeEtag(raw: String?): String? =
        raw?.trim()?.removePrefix("W/")?.trim('"')?.takeIf { it.isNotEmpty() }

    /** The backup file's server-side metadata (null = no backup yet, or the look failed). A missing folder lists
     *  as a 404, which also just means "no backup yet"; any other failure is kept in [backupLookup] with why
     *  (iOS 1c54aa68 `checkBackup`, audit 2026-12-10-5 L6). */
    suspend fun fetchBackupInfo(): NextcloudFile? {
        _backupLookup.value = null
        migrateLegacyFolderIfNeeded()
        val lookup = try {
            val listing = listFolder(backupFolderPath)
            listing.firstOrNull { it.name == BACKUP_FILE_NAME && !it.isDirectory }?.let { BackupLookup.Found(it) } ?: BackupLookup.Missing
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isHttp404(e)) BackupLookup.Missing
            else BackupLookup.Failed(com.kachat.app.util.UserFacingError.message(e, "Unexpected response from the Nextcloud server."))
        }
        // nothing to say once disconnected or switched meanwhile
        _backupLookup.value = if (_account.value == null) null else lookup
        return (lookup as? BackupLookup.Found)?.file
    }

    private fun isHttp404(e: Exception): Boolean = e.message?.trim() == "Nextcloud returned HTTP 404."

    /**
     * Downloads the contacts file. 404 -> "no backup was found". [onProgress] (optional) streams
     * (receivedBytes, totalBytes) as the body downloads — totalBytes is null when the server sends
     * no Content-Length. The change watcher reads through here.
     */
    suspend fun downloadBackup(onProgress: ((receivedBytes: Long, totalBytes: Long?) -> Unit)? = null): String {
        val account = requireAccount()
        val body = readBackupBody(account, backupFolderPath, onProgress)
            ?: throw IOException("No K backup was found on this Nextcloud server.")
        return body.takeIf { it.isNotEmpty() } ?: throw IOException("Unexpected response from the Nextcloud server.")
    }

    /**
     * GETs `<folder>/kachat-contacts.json`: null on 404 (file or folder - no backup yet), the body
     * otherwise (possibly empty, when the file on the server is). The one download every reader
     * shares - the sync's read step ([runBackup]) and the change watcher - so they
     * all treat a bad transfer the same way: every failure here is an [IOException] that
     * aborts the caller BEFORE any PUT (NEXTCLOUD_SYNC.md §4.3, §7). In particular:
     *   * a 2xx HTML body is a reverse-proxy, login, or maintenance page standing in for the
     *     server, never the backup - rejected so it retries as a transient error instead of
     *     reaching the merge, which would now take it for a damaged file and replace it;
     *   * a download that stopped early (fewer bytes than Content-Length) is a transfer problem,
     *     not a damaged file: the file on the server may be fine, so it must never be
     *     overwritten on the strength of half of it (§7, iOS d57019a).
     */
    private suspend fun readBackupBody(
        account: NextcloudAccount,
        folder: String,
        onProgress: ((receivedBytes: Long, totalBytes: Long?) -> Unit)?
    ): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(davUrl(account, "$folder/$BACKUP_FILE_NAME"))
            .header("Authorization", basicAuth(account))
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 404) return@withContext null
            if (response.code == 401) throw badCredentials()
            if (!response.isSuccessful) throw IOException("Nextcloud returned HTTP ${response.code}.")
            val contentType = response.header("Content-Type")?.lowercase() ?: ""
            if ("html" in contentType) throw IOException("Unexpected response from the Nextcloud server.")
            val body = response.body ?: throw IOException("Unexpected response from the Nextcloud server.")
            val totalBytes = body.contentLength().takeIf { it > 0 }
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                    onProgress?.invoke(out.size().toLong(), totalBytes)
                }
            }
            // A stream that ends early does not always throw - a connection closed gracefully
            // mid-body just returns -1 from read() - so short of the advertised length has to be
            // caught here. Silently accepting it would hand half an archive to the merge, which
            // reads it as this wallet's damaged file and replaces it in place: a transfer
            // problem must never cost the server copy.
            if (totalBytes != null && out.size().toLong() < totalBytes) {
                throw IOException(
                    "The backup download stopped early (${out.size()} of $totalBytes bytes). " +
                        "Nothing on the server was changed, so trying again is safe."
                )
            }
            out.toString("UTF-8")
        }
    }
}
