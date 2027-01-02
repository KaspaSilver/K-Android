package com.kachat.app.services

import android.content.Context
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.google.firebase.messaging.FirebaseMessaging
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.ChatRepository
import com.kachat.app.repository.GroupRepository
import com.kachat.app.util.GroupCipher
import com.kachat.app.util.KaspaMessageSigner
import com.kachat.app.util.Schnorr
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Registers this device's FCM token with the KaChat indexer's `/v1/push` API so the server can
 * deliver native push notifications (DMs and group chats) while the app is backgrounded
 * or killed.
 *
 * The registration is authenticated exactly like the iOS client: a BIP-340 Schnorr signature over
 * a canonical, newline-joined preimage. With no groups we emit the **LegacyV1** auth shape; once
 * the device has group memberships we register their blinded group ids and switch to the
 * **TransitionalGroups** shape (extra `watched_group_ids_hash` line, forced `group_v1` capability),
 * both matched by the Rust server (`kasia-indexer`) in `build_auth_preimage`.
 *
 * Idempotent and safe to call repeatedly — the server upserts by device token, and an unchanged
 * registration snapshot (see [lastRegisteredFingerprint]) short-circuits before any network I/O.
 * The accepted fingerprint is kept across launches too (audit 2026-11-25 N3): a new process - a
 * push or a periodic job waking K included - re-registers only when something changed, the app
 * was updated, or the last registration is a day old ([registrationStillFresh]).
 *
 * Beyond the explicit [registerAsync]/[onTokenRefreshed] entry points, the init block observes
 * everything the registration payload is built from — active account, active-contact set, held
 * groups and their rosters, muted members, silenced groups and the notifications setting — and
 * re-registers (debounced 2s, so an edit
 * burst is one round-trip) whenever any of it changes, mirroring iOS's updateWatchedAddresses
 * triggers (PUSH_NOTIFICATIONS.md). The same observer unregisters when notifications are switched
 * off or the last account disappears.
 *
 * Public Chats and KaPosts are back (iOS 148a5331): the registration carries the rooms whose bell
 * is on (the ones the indexer tracks, service rooms never) with the senders hidden in them, and
 * this account's KaPost key with its per-kind switches and watched authors, as KaPost registered
 * them (PUSH_EXTENSIONS.md 2, 3, 3a). A change to any of them re-registers.
 *
 * K takes every push (iOS 428a797b, kachat-indexer docs/K_ALL_IN_ONE_PUSH.md): the registration
 * says `"app": "k"`, lists the Received KAS addresses (`watch_only_addresses`: spending and
 * notifying Cold Storage addresses, none with Address Activity off) and everyone blocked or muted
 * on KaPost (`kaposts_blocked_pubkeys`, audit 2026-11-21 #16). All three are in the fingerprint.
 *
 * Every notification switch the service knows is in the registration and its fingerprint, so a
 * change re-sends it (iOS 8cb4c88e `buildWatchedSignature`, audit 2026-11-24 notifications): the
 * rooms, KaPost's kinds with Mentions (`kaposts_notify_mentions`), Play sound (`notify_sound`),
 * silenced groups, and the quiet members (muted and hidden) left out of the group ids. The
 * chatting address is always watched, so a device with no chats still registers for Received
 * KAS and .kachat pushes.
 *
 * [PushState.setActive] is flipped true only after a registration round-trip succeeds while
 * system notifications are deliverable, and false on failure/unregister — the pollers consult it
 * to suppress their duplicate local banners for push-covered types (the iOS repo's PUSH_EXTENSIONS.md §4).
 */
@OptIn(FlowPreview::class)
@Singleton
class PushRegistrationManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val networkService: NetworkService,
    private val chatRepository: ChatRepository,
    private val groupRepository: GroupRepository,
    private val groupSecretStore: GroupSecretStore,
    private val settings: AppSettingsRepository,
    private val pushState: PushState,
    private val peerAliasStore: PeerAliasStore,
    // Public Chats' rooms and KaPost's watched authors (iOS 148a5331). Lazy: both are reached
    // only from this manager's own coroutines.
    private val broadcastRepository: dagger.Lazy<com.kachat.app.repository.BroadcastRepository>,
    private val kaPostsWatchStore: dagger.Lazy<KaPostsWatchStore>,
    /** The Received KAS addresses (`watch_only_addresses`, iOS 428a797b
     *  `AddressActivityNotifier.pushWatchOnlyAddresses`). Lazy: reached only from this manager's
     *  own coroutines. */
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    /** The gift and invite links waiting to be opened (`gift_addresses`, iOS d866f750 `collectGiftAddresses`). Lazy: reached
     *  only from this manager's own coroutines. */
    private val giftLinkWatch: dagger.Lazy<com.kachat.app.services.covenants.GiftLinkWatch>,
    /** This account's gift request pot (`gift_request_pots`, iOS b4ca4a7b `collectGiftRequestPots`). Lazy, likewise. */
    private val giftRequestManager: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestManager>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kachat.app.util.StartupSafety.logOnlyHandler("PushRegistrationManager"))
    // Serialize registrations so an account switch + a token refresh can't race.
    private val mutex = Mutex()

    /**
     * SHA-256 of the last payload the server ACCEPTED (token + wallet + watched sets). A register
     * whose snapshot hashes identically is skipped entirely — this is what lets the startup
     * trigger from WalletViewModel and the init observer's initial emission coalesce into a
     * single network round-trip. Cleared on failure and on unregister so the next trigger, even
     * with unchanged inputs, genuinely re-registers (e.g. notifications toggled off then on).
     */
    @Volatile
    private var lastRegisteredFingerprint: String? = null

    /** Bumped by every unregister (Log Out, Delete Account, push off): a registration begun before
     *  it belongs to the account left and is never applied (iOS 1e8a5e22 `accountEpoch`, audit
     *  2026-12-06 M10). */
    @Volatile
    private var accountEpoch = 0

    /** The account [lastRegisteredFingerprint] was registered for - see [registerAsyncUnlessRegistered]. */
    @Volatile
    private var lastRegisteredAddress: String? = null

    /** After a refused or failed registration, not again before [registrationRetryAfterMs]: every
     *  screen that opened asked again (iOS 345a03c3, audit 2026-12-03 M14). The Settings switch, a
     *  new token and the next account don't wait ([resetRegistrationBackoff]). */
    @Volatile
    private var registrationRetryAfterMs = 0L
    @Volatile
    private var registrationFailures = 0
    /** The account those failures were for. */
    @Volatile
    private var registrationRetryAddress: String? = null
    /** The push service URL those failures were earned on (the network is in the account's address): one fixed in
     *  Connection Settings is tried at once (iOS 7d3fc478 `registrationBackoffTarget`, audit 2026-12-07-4 L23). */
    @Volatile
    private var registrationRetryTarget: String? = null
    /** The last of those failures was for want of a connection, not the service's answer (audit
     *  2026-12-07 L19): only then does the network coming back end the wait. */
    @Volatile
    private var lastFailureWasNetwork = false

    private fun resetRegistrationBackoff() {
        registrationFailures = 0
        registrationRetryAfterMs = 0L
        lastFailureWasNetwork = false
    }

    /**
     * Everything the registration payload is derived from, observed as one combined flow.
     * [notificationsEnabled] rides along so flipping the setting re-triggers [onSnapshot]
     * (where it decides register vs unregister) — it is NOT part of the fingerprint.
     */
    private data class Snapshot(
        val activeAddress: String?,
        val notificationsEnabled: Boolean,
        val activeContacts: Set<String>,
        /** Groups silenced on this device. They are dropped from the watched ids, so silencing
         *  one has to reach the service the moment the switch flips. */
        val silentGroups: Set<String>,
        /** The groups held here, with their rosters, and the members muted in them: what the
         *  watched blinded ids are derived from (iOS observes `$groups` and `$groupMutedMembers`).
         *  Accepting an invite, deleting a group, a member joining or leaving one, or a group's lost
         *  keys coming back re-registers through this, or the next push for it only comes after a
         *  launch or account switch. */
        val watchedGroupKeys: Pair<Set<String>, Set<String>>,
        /** The rooms and KaPost fields the registration carries (iOS 148a5331). */
        val features: FeatureInputs = FeatureInputs(),
    )

    /** What the Public Chats and KaPost fields are built from: the rooms with their bell on, the
     *  hidden senders, which rooms the indexer tracks, KaPost's five push switches and whose new
     *  posts this account watches. */
    private data class FeatureInputs(
        val rooms: Set<String> = emptySet(),
        val hiddenSenders: Set<String> = emptySet(),
        val trackedRoomsVersion: Long = 0L,
        val kaPostsKinds: List<Boolean> = emptyList(),
        val kaPostsWatching: Set<String> = emptySet(),
        /** Everyone blocked or muted on KaPost (iOS 428a797b `observeKaPostsModeration`, audit #16). */
        val kaPostsHidden: Set<String> = emptySet(),
        /** What the Received KAS addresses are made of: the Address Activity and spending
         *  switches, and [AddressActivityNotifier.watchOnlyChanges] (spending and Cold Storage). */
        val watchOnlyInputs: Triple<Boolean, Boolean, Long> = Triple(false, false, 0L),
        /** Posts switched on (Settings > Customization > Kaspa Hub, iOS 09c9e601): off, the
         *  registration carries no KaPost key and every KaPost kind off. */
        val kaPostsOn: Boolean = true,
        /** The gift and invite links waiting to be opened (iOS d866f750 `GiftLinkWatch.changed`). */
        val giftAddresses: List<String> = emptyList(),
        /** Who was accepted, rejected or blocked, and whose notifications are off: it decides who the service leaves out
         *  (iOS e0b9b90f `blocked_senders`, `silent_senders`). */
        val quietInputs: Pair<com.kachat.app.repository.ChatRequestState?, Set<String>> = null to emptySet(),
        /** The account is wallet only (iOS 5.6): no chats, groups, rooms, pots or primary address; its Main Address
         *  among the Received KAS ones. Made one or back, it re-registers. */
        val kind: AccountKind = AccountKind.SOCIAL,
    )

    /** The switches the push service filters on, in the request's order: KaPost's likes,
     *  dislikes, comments, reposts, follows and mentions, then Settings > Notifications > Play
     *  sound (`notify_sound`). Mentions and Play sound since iOS 8cb4c88e (audit 2026-11-24
     *  notifications): a change to either re-registers, as the other five always did. */
    private val kaPostsKindsFlow = combine(
        combine(
            settings.kaPostsNotifyLikes,
            settings.kaPostsNotifyDislikes,
            settings.kaPostsNotifyComments,
            settings.kaPostsNotifyReposts,
            settings.kaPostsNotifyFollows,
        ) { likes, dislikes, comments, reposts, follows -> listOf(likes, dislikes, comments, reposts, follows) },
        settings.kaPostsNotifyMentions,
        settings.notificationSoundEnabled,
    ) { five, mentions, sound -> five + mentions + sound }

    /** The active account's KaPost mutes and blocks, together (addresses). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val kaPostsHiddenFlow = walletManager.activeAddressFlow.flatMapLatest { address ->
        if (address == null) {
            kotlinx.coroutines.flow.flowOf(emptySet())
        } else {
            combine(settings.kapostsMuted(address), settings.kapostsBlocked(address)) { muted, blocked -> muted + blocked }
        }
    }

    private val watchOnlyInputsFlow = combine(
        settings.addressActivityNotificationsEnabled,
        settings.spendingReceiveNotifications,
        AddressActivityNotifier.watchOnlyChanges,
    ) { activity, spending, version -> Triple(activity, spending, version) }

    private fun featureInputsFlow() = combine(
        broadcastRepository.get().getNotifyEnabledChannelNames(),
        broadcastRepository.get().getHiddenSenders().map { rows -> rows.map { "${it.channelName}|${it.senderAddress}" }.toSet() },
        IndexerTrackedRooms.changes,
        kaPostsKindsFlow,
        kaPostsWatchStore.get().watching,
    ) { rooms, hidden, tracked, kinds, watching -> FeatureInputs(rooms, hidden, tracked, kinds, watching) }
        // KaPost Block and Mute, and the Received KAS addresses, re-register too (iOS 428a797b).
        .combine(kaPostsHiddenFlow) { inputs, hidden -> inputs.copy(kaPostsHidden = hidden) }
        .combine(watchOnlyInputsFlow) { inputs, watchOnly -> inputs.copy(watchOnlyInputs = watchOnly) }
        // Posts switched on or off re-registers at once (iOS 09c9e601 `KaPostsFeature.didChange`).
        .combine(com.kachat.app.ui.KaPostsFeature.enabled) { inputs, on -> inputs.copy(kaPostsOn = on) }
        // A gift or invite given, opened or back updates `gift_addresses` (iOS d866f750).
        .combine(com.kachat.app.services.covenants.GiftLinkWatch.pushed) { inputs, gifts -> inputs.copy(giftAddresses = gifts) }
        // An accept, a reject, a block or a chat's Notifications (iOS e0b9b90f): not the inbox's own place, which moves
        // with every look.
        .combine(
            combine(chatRepository.chatRequestStateFlow(), chatRepository.getContacts()) { state, contacts ->
                com.kachat.app.repository.ChatRequestState(accepted = state.accepted, blocked = state.blocked) to
                    contacts.filter { it.notificationOverride == com.kachat.app.models.ContactNotificationMode.OFF.name }.map { it.id }.toSet()
            }.distinctUntilChanged()
        ) { inputs, quiet -> inputs.copy(quietInputs = quiet) }
        // An account made another kind re-registers at once (iOS 5.7 `AccountKind.set`).
        .combine(AccountKind.flow) { inputs, kind -> inputs.copy(kind = kind) }

    init {
        // The background gate's "could anything be shown?" half (audit 2026-11-25 N7): signed in
        // with K's Notifications on. Android's own switch is read here too, off the main thread.
        scope.launch {
            pushState.refreshSystemNotifications()
            combine(walletManager.signedInAddressFlow, settings.notificationsEnabled) { address, enabled ->
                address != null && enabled
            }.distinctUntilChanged().collect { pushState.setLocalBannersWanted(it) }
        }
        // What failed without a connection doesn't wait out its backoff once there is one again; one
        // the service refused (a 4xx) does, never resent at every Wi-Fi/cellular flip (audit 2026-12-07 L19).
        scope.launch {
            NetworkReturn.returns.collect {
                // a failure for want of a connection isn't counted (audit 2026-12-07-2 L17): the flag alone says so
                if (lastFailureWasNetwork) {
                    resetRegistrationBackoff()
                    registerAsyncUnlessRegistered()
                }
            }
        }
        scope.launch {
            combine(
                walletManager.activeAddressFlow,
                settings.notificationsEnabled,
                chatRepository.getContacts().map { contacts ->
                    contacts.filter { it.conversationStatus == "active" }.map { it.id }.toSet()
                },
                settings.groupSilent,
                // Hidden members too (iOS 8cb4c88e): hiding or unhiding one changes the watched ids.
                combine(groupRepository.getGroups(), settings.groupMutedMembers, settings.groupHiddenMembers, groupRepository.groupKeysRestored, groupRepository.getRemovedGroups()) { groups, muted, hidden, keysRestored, removed ->
                    (groups.filter { it.groupId !in removed }.map { "${it.groupId}|${it.membersJson}" } + "keysRestored|$keysRestored").toSet() to (muted + hidden.map { "hidden|$it" })
                },
            ) { activeAddress, notificationsEnabled, activeContacts, silentGroups, watchedGroupKeys ->
                Snapshot(
                    activeAddress = activeAddress,
                    notificationsEnabled = notificationsEnabled,
                    activeContacts = activeContacts,
                    silentGroups = silentGroups,
                    watchedGroupKeys = watchedGroupKeys,
                )
            }
                .combine(featureInputsFlow()) { snapshot, features -> snapshot.copy(features = features) }
                .distinctUntilChanged()
                // Coalesce bursts (accepting a handshake touches contacts repeatedly, etc.) into
                // one challenge/register round-trip.
                .debounce(2_000)
                .collect { snapshot ->
                    // not while a message is on its way in the chat (iOS fb6829bf `SendFlight.rest`)
                    com.kachat.app.ui.components.SendFlight.rest()
                    runCatching { onSnapshot(snapshot) }
                        .onFailure { Log.w(TAG, "push (re)registration failed: ${it.message}") }
                }
        }
    }

    private suspend fun onSnapshot(snapshot: Snapshot) {
        when {
            // Last account deleted/wiped: the signing key is already gone, so the best we can do
            // is an unsigned unregister (the same fallback iOS uses when auth can't be built).
            // The signed path for a deliberate deletion is WalletViewModel calling
            // [unregisterAsync] BEFORE the wallet is removed.
            snapshot.activeAddress == null -> unregister(signed = false)
            // Notifications switched off in Settings: mirror iOS's disablePushNotifications(),
            // which unregisters the device outright rather than letting the server keep pushing.
            !snapshot.notificationsEnabled -> unregister(signed = true)
            else -> {
                register(null)
                retryPendingUnregisterIfNeeded()
            }
        }
    }

    /**
     * Fire-and-forget (re)registration. Call on wallet unlock, account switch, app foreground, or
     * when the watched set changes. No-ops when there's no wallet, notifications are off, or FCM
     * is unavailable (e.g. no google-services.json / no Play services).
     */
    fun registerAsync() {
        scope.launch {
            runCatching { register(null) }
                .onFailure { Log.w(TAG, "push registration failed: ${it.message}") }
            // Signed out or switched off: an unregister the service never confirmed goes again.
            runCatching { retryPendingUnregisterIfNeeded() }
                .onFailure { Log.w(TAG, "push unregister retry failed: ${it.message}") }
        }
    }

    /**
     * [registerAsync], unless the active account's registration already went through in this
     * process and nothing has invalidated it since (a failure or an unregister clears
     * [lastRegisteredFingerprint]). What a wallet view model asks for as each screen opens: a
     * registration that failed is still retried then, but a registered device no longer re-reads
     * every contact and group to find out it has nothing to send. Changes to what is watched
     * reach the registration through the observer in init.
     */
    fun registerAsyncUnlessRegistered() {
        val address = walletManager.activeAddressFlow.value
        if (address != null && lastRegisteredFingerprint != null &&
            lastRegisteredAddress.equals(address.trim(), ignoreCase = true)
        ) return
        registerAsync()
    }

    /** K leaving the screen: what changed in the last seconds (somebody accepted, a bell) goes out now, not when K next opens
     *  (iOS e0b9b90f `sendWatchedChangesBeforeLeaving`, audit 2027-01-02 L8). Nothing is sent when nothing changed. */
    fun sendWatchedChangesBeforeLeaving() {
        if (lastRegisteredFingerprint != null) registerAsync()
    }

    /** False on a network with no push service, or a phone without Google Play services. */
    suspend fun canRegister(): Boolean =
        settings.pushIndexerUrl.first().isNotBlank() &&
            com.google.android.gms.common.GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) ==
            com.google.android.gms.common.ConnectionResult.SUCCESS

    /**
     * For the Push Notifications switch turning on (iOS requestPermissionAndRegisterAndWaitForIndexer):
     * registers now and waits for the service's answer, up to iOS's 30 seconds. Throws when it
     * failed, when it timed out, or when this network has no push service (iOS noPushService).
     */
    suspend fun registerAndWait() {
        check(settings.pushIndexerUrl.first().isNotBlank()) { "no push service on this network" }
        val finished = kotlinx.coroutines.withTimeoutOrNull(30_000) {
            withContext(Dispatchers.IO) { register(null, force = true) }
            true
        }
        check(finished == true) { "push registration timed out" }
    }

    /** Called from [KaChatFirebaseMessagingService.onNewToken] when FCM rotates the token. */
    fun onTokenRefreshed(token: String) {
        scope.launch {
            runCatching { register(token, force = true) }
                .onFailure { Log.w(TAG, "push re-registration failed: ${it.message}") }
        }
    }

    /**
     * Fire-and-forget unregister that snapshots the signing material SYNCHRONOUSLY, so callers
     * about to destroy the wallet (account deletion, logout) can invoke it first and the
     * challenge/sign round-trip still has the key even though the wallet is gone by the time the
     * coroutine runs — the same ordering iOS uses (unregister BEFORE clearing the wallet).
     */
    fun unregisterAsync() {
        val material = try { signingMaterial() } catch (_: Exception) { null }
        // Owed from now on, until the service confirms it or a registration replaces it, so one
        // that fails (no network at Log Out, a server error) is sent again later (iOS 83806b3d).
        markUnregisterPending()
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            runCatching { unregisterInternal(material) }
                .onFailure { Log.w(TAG, "push unregister failed: ${it.message}") }
        }
        // The next registration waits for this one: a DELETE that landed after the next account
        // registered would wipe that account's registration (iOS 83806b3d `unregisterTask`).
        pendingUnregister = job
        job.start()
    }

    /** The unregister [unregisterAsync] started, until it ends. [register] joins it first. */
    @Volatile
    private var pendingUnregister: kotlinx.coroutines.Job? = null

    private suspend fun unregister(signed: Boolean) {
        val material = if (signed) {
            try { signingMaterial() } catch (_: Exception) { null }
        } else null
        markUnregisterPending()
        unregisterInternal(material)
    }

    private fun markUnregisterPending() {
        // a registration still in flight belongs to the account being left (iOS 1e8a5e22, audit 2026-12-06 M10)
        accountEpoch++
        forgetRegistration()
        resetRegistrationBackoff()
        pushPrefs.edit().putBoolean(KEY_PENDING_UNREGISTER, true).apply()
    }

    private fun clearUnregisterPending() {
        pushPrefs.edit().remove(KEY_PENDING_UNREGISTER).apply()
    }

    /**
     * An unregister the service never confirmed, sent again while nothing newer is registered:
     * signed out, notifications off, or no account (iOS 83806b3d `retryPendingUnregisterIfNeeded`).
     * Signed in with notifications on, the next registration replaces it instead.
     */
    private suspend fun retryPendingUnregisterIfNeeded() {
        if (!pushPrefs.getBoolean(KEY_PENDING_UNREGISTER, false)) return
        if (pendingUnregister?.isActive == true) return
        val hasWallet = walletManager.hasWallet()
        if (hasWallet && !walletManager.isLoggedOut && settings.notificationsEnabled.first()) return
        Log.i(TAG, "Retrying an unregister the service never confirmed")
        val material = if (hasWallet) {
            try { signingMaterial() } catch (_: Exception) { null }
        } else null
        unregisterInternal(material, onlyIfPending = true)
    }

    private data class SigningMaterial(val privateKey: ByteArray, val walletAddress: String)

    private fun signingMaterial(): SigningMaterial =
        SigningMaterial(walletManager.getPrivateKeyBytes(), walletManager.getAddress().trim())

    /** [onlyIfPending]: a retry, which a registration since it was queued has made moot. */
    private suspend fun unregisterInternal(material: SigningMaterial?, onlyIfPending: Boolean = false) = mutex.withLock {
        if (onlyIfPending && !pushPrefs.getBoolean(KEY_PENDING_UNREGISTER, false)) return@withLock
        // Whatever happens below, this device is no longer in remote-push mode: the pollers must
        // resume posting notifications, and the next register must not be fingerprint-skipped.
        setPushActive(false)
        forgetRegistration()

        // No push service on this network: nothing left to retry here.
        val api = pushApiOrNull() ?: run { clearUnregisterPending(); return@withLock }
        val token = try { FirebaseMessaging.getInstance().token.await().trim() } catch (e: Exception) {
            pushState.recordAttempt("unregister", succeeded = false, error = "FCM token unavailable: ${e.message}", fcmTokenPresent = false)
            return@withLock
        }
        if (token.isEmpty()) { clearUnregisterPending(); return@withLock }

        val auth = material?.let {
            runCatching { buildAuth(it, "DELETE", "/v1/push/unregister", token, watchedAddresses = emptyList(), primaryAddress = "") }
                // Best-effort unsigned fallback, same as iOS's unregister when auth can't be built.
                .getOrNull()
        }
        try {
            api.unregister(PushUnregisterRequest(deviceToken = token, auth = auth))
            clearUnregisterPending()
            pushState.recordAttempt("unregister", succeeded = true, error = null, fcmTokenPresent = true)
            Log.i(TAG, "push unregistered")
        } catch (e: HttpException) {
            // A signed attempt the server rejects (e.g. token bound to a wallet we no longer
            // hold the key for) still deserves the unsigned best-effort try before giving up.
            val recovered = auth != null && runCatching {
                api.unregister(PushUnregisterRequest(deviceToken = token, auth = null))
            }.isSuccess
            if (recovered) {
                clearUnregisterPending()
                pushState.recordAttempt("unregister", succeeded = true, error = null, fcmTokenPresent = true)
                Log.i(TAG, "push unregistered (unsigned fallback)")
            } else {
                // The token or its state is stale for this service: nothing to retry. A server
                // error or no network (thrown on) keeps it owed for a later refresh.
                if (e.code() in 400..499) clearUnregisterPending()
                pushState.recordAttempt("unregister", succeeded = false, error = describeError(e), fcmTokenPresent = true)
                Log.w(TAG, "push unregister rejected: ${describeError(e)}")
            }
        }
    }

    // MARK: - No push service on this network (testnet) - iOS df52425

    private val gson = com.google.gson.Gson()
    private val pushPrefs by lazy { context.getSharedPreferences(PushState.PREFS_NAME, Context.MODE_PRIVATE) }

    // A process woken to handle a push or a periodic sync catches up long before its first
    // registration answers, and with the flag still false that catch-up bannered what the push is
    // the source for. The last known answer stands until this launch's registration replaces it:
    // PushState reads it back itself as it is built (audit 2026-11-25 S7).

    /** [PushState.setActive], remembered for the next process. */
    private fun setPushActive(active: Boolean) {
        pushState.setActive(active)
        pushPrefs.edit().putBoolean(PushState.KEY_PUSH_ACTIVE, active).apply()
    }

    /** The registration the service accepted, remembered for this process and the next ones
     *  (audit 2026-11-25 N3). */
    private fun rememberRegistration(fingerprint: String, walletAddress: String) {
        resetRegistrationBackoff()
        lastRegisteredFingerprint = fingerprint
        lastRegisteredAddress = walletAddress
        pushPrefs.edit()
            .putString(KEY_FINGERPRINT, fingerprint)
            .putLong(KEY_FINGERPRINT_AT, System.currentTimeMillis())
            .putLong(KEY_FINGERPRINT_BUILD, com.kachat.app.BuildConfig.VERSION_CODE.toLong())
            .apply()
    }

    /** Nothing is known to be registered any more: the next trigger registers for real. */
    private fun forgetRegistration() {
        lastRegisteredFingerprint = null
        pushPrefs.edit().remove(KEY_FINGERPRINT).remove(KEY_FINGERPRINT_AT).remove(KEY_FINGERPRINT_BUILD).apply()
    }

    /** Whether an earlier process registered exactly [fingerprint] recently, with this build. */
    private fun registeredInEarlierProcess(fingerprint: String): Boolean = registrationStillFresh(
        storedFingerprint = pushPrefs.getString(KEY_FINGERPRINT, null),
        storedAtMs = pushPrefs.getLong(KEY_FINGERPRINT_AT, 0L),
        storedBuild = pushPrefs.getLong(KEY_FINGERPRINT_BUILD, -1L),
        fingerprint = fingerprint,
        nowMs = System.currentTimeMillis(),
        build = com.kachat.app.BuildConfig.VERSION_CODE.toLong(),
    )

    /** The push API, or null when this network has no push service (a blank URL - testnet). It
     *  used to wait for a client that a blank URL never builds. */
    private suspend fun pushApiOrNull(): PushApi? {
        if (settings.pushIndexerUrl.first().isBlank()) return null
        return networkService.pushApi.first { it != null }
    }

    /**
     * No push service on this network: the registration made on mainnet is withdrawn with one
     * unsigned DELETE to the service the device last registered with (unsigned because the signed
     * form binds the address of the network being left), and this device counts as unregistered -
     * otherwise the mainnet service kept pushing mainnet messages into the testnet account.
     */
    private suspend fun leavePushServiceOfOtherNetworkIfNeeded() {
        setPushActive(false)
        forgetRegistration()
        // Registrations made before this was recorded went to the default service of the time,
        // kachat.duckdns.org (indexer.kachat.app since).
        val registeredBase = pushPrefs.getString(KEY_REGISTERED_BASE_URL, null)?.takeIf { it.isNotBlank() }
            ?: com.kachat.app.repository.AppSettingsRepository.LEGACY_DEFAULT_INDEXER_URL_DUCKDNS.takeIf { !pushPrefs.getBoolean(KEY_LEFT, false) }
            ?: return
        pushPrefs.edit().remove(KEY_REGISTERED_BASE_URL).putBoolean(KEY_LEFT, true).apply()
        val token = try { FirebaseMessaging.getInstance().token.await().trim() } catch (e: Exception) { return }
        if (token.isEmpty()) return
        if (sendUnsignedUnregister(registeredBase, token)) {
            Log.i(TAG, "No push service on this network; sent unregister to $registeredBase")
        }
    }

    /**
     * The push URL changed since this device last registered - most often the Testnet switch
     * taking effect at launch, since each network has its own push service (e6339ff) - and the
     * OLD service still holds this token with the old network's address, contacts, groups and
     * rooms, and keeps pushing them (audit AND-006). Port of iOS
     * `unregisterFromSupersededServiceIfNeeded`: the stored base is forgotten first (one attempt
     * per supersession - a dead old host must not be retried forever), then one unsigned DELETE
     * goes to it (unsigned: the signed form binds the address of the network being left), errors
     * ignored. Runs before every registration, ahead of the fingerprint skip.
     */
    private fun unregisterFromSupersededServiceIfNeeded(token: String, currentBase: String) {
        val oldBase = supersededBase(pushPrefs.getString(KEY_REGISTERED_BASE_URL, null), currentBase) ?: return
        pushPrefs.edit().remove(KEY_REGISTERED_BASE_URL).apply()
        if (sendUnsignedUnregister(oldBase, token)) {
            Log.i(TAG, "Sent unregister to the superseded push service $oldBase")
        }
    }

    /** One unsigned `DELETE <base>/v1/push/unregister` for [token]. False on any failure, which
     *  callers only log - both uses are best effort. */
    private fun sendUnsignedUnregister(base: String, token: String): Boolean = try {
        val body = gson.toJson(PushUnregisterRequest(deviceToken = token, auth = null))
            .toRequestBody("application/json".toMediaType())
        val request = okhttp3.Request.Builder()
            .url(base.trim().trimEnd('/') + "/v1/push/unregister")
            .delete(body)
            .build()
        leaveClient.newCall(request).execute().close()
        true
    } catch (e: Exception) {
        Log.w(TAG, "Unregister from $base failed: ${e.message}")
        false
    }

    private val leaveClient by lazy {
        okhttp3.OkHttpClient.Builder().callTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    }

    /** [force]: a token rotation or the Settings switch - sent even when nothing changed. */
    private suspend fun register(tokenOverride: String?, force: Boolean = false) {
        // Whose registration this is, before the first wait: Log Out, Delete Account, push off or a
        // switch while it waits or runs makes it stale (iOS 1e8a5e22, audit 2026-12-06 M10).
        val epoch = accountEpoch
        val owner = walletManager.activeAddressFlow.value
        val isStale = {
            accountEpoch != epoch || !walletManager.activeAddressFlow.value.equals(owner, ignoreCase = true)
        }
        // An unregister still running (Log Out a moment ago) goes first, so its DELETE can't land
        // after this registration and wipe it (iOS 83806b3d).
        pendingUnregister?.join()
        registerLocked(tokenOverride, force, isStale)
    }

    private suspend fun registerLocked(tokenOverride: String?, force: Boolean, isStale: () -> Boolean) = mutex.withLock {
        // The account changed while this waited: the one signed in now registers itself.
        if (isStale()) return@withLock
        if (!walletManager.hasWallet()) return@withLock
        // Signed out stays unregistered, a cold start on the sign-in screen included (iOS has no
        // current wallet then); login() registers.
        if (walletManager.isLoggedOut) return@withLock
        if (!settings.notificationsEnabled.first()) return@withLock
        val pushUrl = settings.pushIndexerUrl.first().trim()
        if (pushUrl.isBlank()) {
            withContext(Dispatchers.IO) { leavePushServiceOfOtherNetworkIfNeeded() }
            return@withLock
        }

        // held back only by failures on this same push service (iOS 7d3fc478, audit 2026-12-07-4 L23)
        if (!force && registrationRetryAddress == walletManager.getAddress().trim() && registrationRetryTarget == pushUrl &&
            registrationHeldBack(registrationRetryAfterMs, System.currentTimeMillis())
        ) return@withLock

        val api = pushApiOrNull() ?: return@withLock
        var token = try {
            (tokenOverride ?: FirebaseMessaging.getInstance().token.await()).trim()
        } catch (e: Exception) {
            // No google-services.json / no Play services / Firebase not initialized.
            pushState.recordAttempt("register", succeeded = false, error = "FCM token unavailable: ${e.message}", fcmTokenPresent = false)
            throw e
        }
        if (token.isEmpty()) {
            pushState.recordAttempt("register", succeeded = false, error = "FCM returned an empty token", fcmTokenPresent = false)
            return@withLock
        }
        withContext(Dispatchers.IO) { unregisterFromSupersededServiceIfNeeded(token, settings.pushIndexerUrl.first()) }

        val privateKey = walletManager.getPrivateKeyBytes()
        // Kaspa addresses are canonical lowercase bech32, so this already matches the server's
        // RpcAddress round-trip (normalize_wallet_address / derive_wallet_address).
        val walletAddress = walletManager.getAddress().trim()

        // Own address included alongside active contacts, matching iOS's collectWatchedAddresses
        // — the server routes by SENDER (find_devices_watching), so without it a handshake from a
        // not-yet-known sender could never be pushed.
        // A wallet-only account registers no chats, no groups and no primary address: strangers' messages are pushed
        // to it (iOS 8004db51 `collectWatchedAddresses` / `collectPrimaryAddress` / `groupIdsToSend`).
        val walletOnly = WalletOnly.isOn
        val activeContacts = if (walletOnly) emptyList() else chatRepository.getContacts().first()
            .filter { it.conversationStatus == "active" }
        // At most what the service takes, the most recent chats first: past it, it refuses the whole
        // registration and nothing is pushed at all (iOS 345a03c3, audit 2026-12-03 M14).
        val aliasesByContact = activeContacts.associate { it.id to collectIncomingAliases(it, privateKey) }
        val allFit = activeContacts.size < MAX_WATCHED && aliasesByContact.values.flatten().toSet().size <= MAX_WATCHED
        val contactsByLatest = if (allFit) activeContacts else {
            val latest = chatRepository.latestMessageTimes(walletAddress)
            mostRecentFirst(activeContacts, { latest[it.id] ?: 0L }, { it.id })
        }
        // then people whose chat was deleted: a message from one is a new request (iOS e0b9b90f, audit 2027-01-02 H1)
        val deletedPeople = if (walletOnly) emptyList() else chatRepository.deletedPeopleToHear(walletAddress).map { it.contactId }
        val watchedAddresses = if (walletOnly) emptyList() else
            cappedWatchedAddresses(walletAddress, contactsByLatest.map { it.id } + deletedPeople)
        val watchedSet = watchedAddresses.toSet()
        // The aliases INCOMING messages from these contacts carry (same aliases the message sync
        // fetches with). Registering them narrows the server's alias filter to OUR conversations,
        // so a contact's messages to OTHER people don't match us (iOS: knownIncomingAliases).
        val aliases = wholeChatAliases(
            contactsByLatest.filter { it.id in watchedSet }.map { aliasesByContact[it.id].orEmpty() },
            deleted = deletedPeople.filter { it in watchedSet }.mapNotNull { chatRepository.deletedSenderAlias(it) },
        )
        // Blinded group ids to be pushed for (per group, per other non-muted member) — iOS parity.
        // Non-empty flips the registration to the TransitionalGroups auth shape.
        val watchedGroupIds = if (walletOnly) emptyList() else collectWatchedGroupIds(walletAddress)
        // Public Chats and KaPost (iOS 148a5331): the rooms whose bell is on with who is hidden in
        // them, and this account's KaPost key, switches and watched authors.
        val features = collectFeatureFields(privateKey, walletAddress)

        // Skip the network round-trip entirely when the server-accepted snapshot is unchanged —
        // this is what collapses the startup trigger + init-observer + foreground triggers into
        // one actual registration.
        fun fingerprintOf(token: String) =
            registrationFingerprint(token, walletAddress + if (walletOnly) "|wallet-only" else "", watchedAddresses, aliases, watchedGroupIds, features)
        var fingerprint = fingerprintOf(token)
        if (!force && fingerprint == lastRegisteredFingerprint) return@withLock
        // The same registration an earlier process sent, under a day ago with this build: a cold
        // start (a push or a periodic job waking K included) no longer sends it again (N3).
        if (!force && registeredInEarlierProcess(fingerprint)) {
            lastRegisteredFingerprint = fingerprint
            lastRegisteredAddress = walletAddress
            // Android's notification switch may have changed since; the rest stands.
            setPushActive(NotificationManagerCompat.from(context).areNotificationsEnabled())
            pushState.recordAttempt("register (unchanged since an earlier launch)", succeeded = true, error = null, fcmTokenPresent = true)
            Log.i(TAG, "push registration unchanged since an earlier launch, not sent again (active=${pushState.isActive})")
            return@withLock
        }

        try {
            submitRegistration(api, token, privateKey, walletAddress, watchedAddresses, aliases, watchedGroupIds, features)
        } catch (e: HttpException) {
            // Wallet-binding conflict: this token is still bound to a previously active wallet
            // (server keys registrations by token but binds them to a wallet). Mirror iOS's
            // recovery: unregister the stale binding, then retry the registration ONCE with a
            // fresh challenge.
            if (!isWalletBindingConflict(e)) throw e
            Log.i(TAG, "push register hit wallet-binding conflict, attempting recovery unregister")
            unregisterForRecovery(api, token, privateKey, walletAddress)
            try {
                submitRegistration(api, token, privateKey, walletAddress, watchedAddresses, aliases, watchedGroupIds, features)
            } catch (again: HttpException) {
                // Only the account it belongs to can let go of it (its own unregister never got through: no connection at the
                // switch). This phone asks for a new token then; the old one reaches nobody any more.
                if (!isWalletBindingConflict(again) || isStale()) throw again
                FirebaseMessaging.getInstance().deleteToken().await()
                token = FirebaseMessaging.getInstance().token.await().trim()
                if (token.isEmpty()) throw again
                fingerprint = fingerprintOf(token)
                submitRegistration(api, token, privateKey, walletAddress, watchedAddresses, aliases, watchedGroupIds, features)
            }
        }

        if (isStale()) {
            // The account this was for has gone (Log Out, a switch) while it was answered: nothing
            // of its answer is kept - no fingerprint, no push mode, and the unregister owed stays
            // owed. The account signed in now registers itself; its call waits on [mutex] rather
            // than being skipped (iOS 1e8a5e22, audit 2026-12-06 M10).
            Log.i(TAG, "push registration answered after the account changed; not applied")
            return@withLock
        }

        rememberRegistration(fingerprint, walletAddress)
        // This registration replaced anything an earlier unregister still owed the service.
        clearUnregisterPending()
        // Remote-push mode is only real if the system will actually show what FCM delivers;
        // with POST_NOTIFICATIONS denied the pollers' (equally invisible) banners are moot
        // anyway, but keeping the flag honest costs nothing.
        setPushActive(NotificationManagerCompat.from(context).areNotificationsEnabled())
        pushState.recordAttempt("register", succeeded = true, error = null, fcmTokenPresent = true)
        // The service this device is registered with - withdrawn from on a network without one.
        pushPrefs.edit().putString(KEY_REGISTERED_BASE_URL, settings.pushIndexerUrl.first()).putBoolean(KEY_LEFT, false).apply()
        Log.i(
            TAG,
            "push registered (watched=${watchedAddresses.size}, aliases=${aliases.size}, groups=${watchedGroupIds.size}, " +
                "rooms=${features.rooms.size}, active=${pushState.isActive})"
        )
    }

    private suspend fun submitRegistration(
        api: PushApi,
        token: String,
        privateKey: ByteArray,
        walletAddress: String,
        watchedAddresses: List<String>,
        aliases: List<String>,
        watchedGroupIds: List<String>,
        features: FeatureFields,
    ) {
        try {
            val auth = buildAuth(
                SigningMaterial(privateKey, walletAddress),
                method = "POST",
                path = "/v1/push/register",
                deviceToken = token,
                watchedAddresses = watchedAddresses,
                aliases = aliases,
                watchedGroupIds = watchedGroupIds,
                primaryAddress = if (WalletOnly.isOn) "" else walletAddress,
            )
            api.register(
                PushRegistrationRequest(
                    deviceToken = token,
                    platform = "android",
                    watchedAddresses = watchedAddresses,
                    // Non-null (even empty) would force TransitionalGroups; send null when there
                    // are no groups so DM-only devices stay on the simpler LegacyV1 shape.
                    watchedGroupIds = watchedGroupIds.ifEmpty { null },
                    // none for a wallet-only account (iOS 8004db51 `collectPrimaryAddress`)
                    primaryAddress = walletAddress.takeUnless { WalletOnly.isOn },
                    aliases = aliases,
                    // Public Chats and KaPosts (back since iOS 148a5331): the rooms whose bell is
                    // on, and this account's KaPosts key with its per-kind switches, as KaPost
                    // registers them.
                    watchedBroadcastChannels = features.rooms,
                    hiddenBroadcastSenders = features.hiddenSenders,
                    kaPostsPubkey = features.kaPostsPubkey,
                    kaPostsNotifyLikes = features.kinds.getOrElse(0) { true },
                    kaPostsNotifyDislikes = features.kinds.getOrElse(1) { true },
                    kaPostsNotifyComments = features.kinds.getOrElse(2) { true },
                    kaPostsNotifyReposts = features.kinds.getOrElse(3) { true },
                    kaPostsNotifyFollows = features.kinds.getOrElse(4) { true },
                    // Mentions and Play sound (iOS 8cb4c88e, audit 2026-11-24 notifications): the
                    // service skips mention pushes while Mentions is off, and sends silent pushes
                    // while Play sound is off - Received KAS and .kachat ones too, which the
                    // system draws itself while the app is away.
                    kaPostsNotifyMentions = features.kinds.getOrElse(5) { true },
                    notifySound = features.kinds.getOrElse(6) { true },
                    kaPostsWatchAuthors = features.watchAuthors,
                    // KaPost Block and Mute stop pushes too (iOS 428a797b, audit #16).
                    kaPostsBlockedPubkeys = if (features.kaPostsPubkey == null) emptyList() else features.blockedPubkeys,
                    // K takes every kind of push, and the Received KAS addresses (iOS 428a797b,
                    // kachat-indexer docs/K_ALL_IN_ONE_PUSH.md).
                    app = APP_MARKER,
                    watchOnlyAddresses = features.watchOnly,
                    // the gift and invite links waiting to be opened: a `gift_opened` push when one is (iOS d866f750)
                    giftAddresses = features.giftAddresses,
                    // this account's gift request pot: a `gift_request` push for each request (iOS b4ca4a7b)
                    giftRequestPots = features.giftRequestPots,
                    // this account's vault addresses: a `vault_spent` push when one is spent (iOS 8004db51)
                    vaultAddresses = features.vaultAddresses,
                    // whoever is blocked, and whose messages ring nothing (iOS e0b9b90f)
                    blockedSenders = features.blockedSenders,
                    silentSenders = features.silentSenders,
                    auth = auth,
                )
            )
        } catch (e: Exception) {
            // Any failed attempt drops us out of remote-push mode so the pollers keep notifying,
            // and forgets the fingerprint so the next trigger retries for real.
            setPushActive(false)
            forgetRegistration()
            // the backoff belongs to the push service it was earned on: another one is tried at once (iOS 7d3fc478,
            // audit 2026-12-07-4 L23)
            val target = runCatching { settings.pushIndexerUrl.first().trim() }.getOrNull()
            if (registrationRetryAddress != walletAddress || registrationRetryTarget != target) registrationFailures = 0
            registrationRetryAddress = walletAddress
            registrationRetryTarget = target
            // Only the push service's answer counts toward the backoff: no connection or a timeout says nothing about the
            // next try, which then waited up to ~16 minutes (iOS 7d3fc478 `backOffRegistration`, audit 2026-12-07-2 L17).
            val forWantOfNetwork = failedForWantOfNetwork(e)
            if (backsOff(forWantOfNetwork)) {
                registrationFailures++
                registrationRetryAfterMs = System.currentTimeMillis() + registrationRetryDelayMs(registrationFailures)
            }
            lastFailureWasNetwork = forWantOfNetwork
            pushState.recordAttempt(
                "register",
                succeeded = false,
                error = describeError(e),
                fcmTokenPresent = true,
            )
            Log.w(TAG, "register attempt failed: ${describeError(e)}")
            throw e
        }
    }

    /** HTTP failures with status + server error body when available; else the exception message. */
    private fun describeError(e: Exception): String = when (e) {
        is HttpException -> {
            val body = errorText(e)?.take(200)
            "HTTP ${e.code()}${if (body.isNullOrBlank()) "" else ": $body"}"
        }
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Server contract (iOS parity): 401 + "bound to another wallet" in the error body. */
    private fun isWalletBindingConflict(e: HttpException): Boolean {
        return isWalletBindingConflict(e.code(), errorText(e))
    }

    /** The answer's text, left in place: `string()` empties it for whoever asks next. */
    private fun errorText(e: HttpException): String? = pushErrorText(e)

    /** Signed unregister (unsigned fallback) used only inside the binding-conflict recovery path — deliberately does NOT touch pushState/fingerprint like [unregisterInternal] does, since the caller immediately re-registers. */
    private suspend fun unregisterForRecovery(
        api: PushApi,
        token: String,
        privateKey: ByteArray,
        walletAddress: String,
    ) {
        val auth = runCatching {
            buildAuth(
                SigningMaterial(privateKey, walletAddress),
                "DELETE", "/v1/push/unregister", token,
                watchedAddresses = emptyList(), primaryAddress = "",
            )
        }.getOrNull()
        try {
            api.unregister(PushUnregisterRequest(deviceToken = token, auth = auth))
        } catch (_: HttpException) {
            // The binding belongs to a wallet we can't sign for — try the unsigned form; if the
            // server refuses that too, let the retried register surface the real error.
            runCatching { api.unregister(PushUnregisterRequest(deviceToken = token, auth = null)) }
        }
    }

    private fun registrationFingerprint(
        token: String,
        walletAddress: String,
        watchedAddresses: List<String>,
        aliases: List<String>,
        watchedGroupIds: List<String>,
        features: FeatureFields,
    ): String = sha256Hex(
        listOf(
            token,
            walletAddress,
            canonicalizeAddresses(watchedAddresses).joinToString(","),
            canonicalizeAliases(aliases).joinToString(","),
            canonicalizeAddresses(watchedGroupIds).joinToString(","),
            // The rooms and KaPosts' key, switches and watched authors are part of what the
            // service holds for this device, so a change is a change worth an update (iOS 148a5331).
            features.rooms.joinToString(","),
            features.hiddenSenders.entries.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value.joinToString("+")}" },
            features.kaPostsPubkey.orEmpty(),
            features.kinds.joinToString("") { if (it) "1" else "0" },
            features.watchAuthors.sorted().joinToString("+"),
            features.blockedPubkeys.joinToString("+"),
            // The K marker and the Received KAS addresses too: a build that starts sending them
            // updates the registration once, and a new spending address is watched at once (iOS
            // 428a797b).
            APP_MARKER,
            features.watchOnly.joinToString("+"),
            // the waiting gift and invite links (iOS d866f750)
            features.giftAddresses.joinToString("+"),
            // the gift request pot (iOS b4ca4a7b)
            features.giftRequestPots.joinToString("+"),
            // the vault addresses (iOS 8004db51 `buildWatchedSignature`'s vaults)
            features.vaultAddresses.joinToString("+"),
            // who is blocked or kept quiet (iOS e0b9b90f)
            features.blockedSenders.joinToString("+"),
            features.silentSenders.joinToString("+"),
        ).joinToString("\n")
    )

    /** The Public Chats and KaPosts fields of one registration (iOS 148a5331), and K's (iOS 428a797b). */
    private class FeatureFields(
        val rooms: List<String>,
        val hiddenSenders: Map<String, List<String>>,
        val kaPostsPubkey: String?,
        val kinds: List<Boolean>,
        val watchAuthors: List<String>,
        /** Everyone blocked or muted on KaPost, 66-hex compressed, sorted. */
        val blockedPubkeys: List<String>,
        /** The Received KAS addresses, sorted. */
        val watchOnly: List<String>,
        /** The gift and invite links waiting to be opened, the newest 100 (iOS d866f750, audit 2026-12-05-2 L10). */
        val giftAddresses: List<String> = emptyList(),
        /** This account's gift request pot, once it has held Kaspa (iOS b4ca4a7b `collectGiftRequestPots`). */
        val giftRequestPots: List<String> = emptyList(),
        /** This account's vault addresses a withdrawal would be spent from (iOS 8004db51 `collectVaultAddresses`). */
        val vaultAddresses: List<String> = emptyList(),
        /** Everyone this account blocked, and whose messages ring nothing (iOS e0b9b90f). */
        val blockedSenders: List<String> = emptyList(),
        val silentSenders: List<String> = emptyList(),
    )

    /**
     * iOS 148a5331 `collectWatchedPublicChatChannels` / `collectHiddenPublicChatSenders` /
     * `collectKaPostsPubkey` / `collectKaPostsWatchAuthors`: the indexer-tracked rooms whose bell
     * is on (the push service sends room pushes for these while the app is closed; the chess
     * arena never); the senders hidden in each, and in rooms whose bell is off (every-room hides
     * included; rooms with none left out); the account's KaPosts identity, the compressed public key of its key; and
     * the authors it asked to hear about when they post.
     */
    private suspend fun collectFeatureFields(privateKey: ByteArray, walletAddress: String): FeatureFields {
        val repository = broadcastRepository.get()
        // no rooms on a wallet-only account (iOS 8004db51: PublicChatService is given no wallet)
        val rooms = if (WalletOnly.isOn) emptyList() else repository.getNotifyEnabledChannelNames().first()
            .filter {
                it !in com.kachat.app.models.FeaturedBroadcastChannels.SERVICE_CHANNELS &&
                    com.kachat.app.models.FeaturedBroadcastChannels.isIndexerTracked(it)
            }
            .sorted()
        val hiddenSenders = com.kachat.app.repository.BroadcastRepository.hiddenSendersByRoom(rooms, repository.getHiddenSenders().first())
        // Posts switched off: no KaPost key, so the service sends no KaPost pushes, and every
        // KaPost kind false too, not only the key left out (iOS 09c9e601, audit 2026-11-28 M3).
        val postsOn = com.kachat.app.ui.KaPostsFeature.isEnabled
        val pubkey = if (!postsOn) null else runCatching {
            com.kachat.app.util.Secp256k1.G.multiply(java.math.BigInteger(1, privateKey)).normalize()
                .getEncoded(true).joinToString("") { "%02x".format(it) }
        }.getOrNull()
        val kinds = kaPostsKindsGated(kaPostsKindsFlow.first(), postsOn)
        val watchAuthors = if (pubkey == null) emptyList() else kaPostsWatchStore.get().watchedPubkeys()
        val hiddenAddresses = runCatching {
            settings.kapostsMuted(walletAddress).first() + settings.kapostsBlocked(walletAddress).first()
        }.getOrDefault(emptySet())
        val blocked = kaPostsPubkeys(hiddenAddresses)
        val watchOnly = runCatching { addressActivityNotifier.get().pushWatchOnlyAddresses() }
            .getOrDefault(emptySet()).sorted()
        // every Chatting Address's gifts and invites of this account's (audit 2026-12-05 M2)
        val gifts = runCatching { giftLinkWatch.get().pushAddresses() }.getOrDefault(emptyList())
        // this account's gift request pot, once it has held Kaspa (iOS b4ca4a7b `collectGiftRequestPots`)
        val pots = if (WalletOnly.isOn) emptyList()
            // both pots once one was used (iOS 5.6 `registeredPots`): requests still come to version 1 from older K
            else runCatching { giftRequestManager.get().registeredPots() }.getOrDefault(emptyList())
        // the vault addresses a withdrawal would be spent from (iOS 8004db51 `collectVaultAddresses`)
        val vaults = PushVaultHooks.currentAddresses()
        val blockedSenders = if (WalletOnly.isOn) emptyList() else chatRepository.blockedSendersForPush(walletAddress)
        val silentSenders = if (WalletOnly.isOn) emptyList() else chatRepository.silentSendersForPush(walletAddress)
        return FeatureFields(rooms, hiddenSenders, pubkey, kinds, watchAuthors, blocked, watchOnly, gifts, pots, vaults,
            blockedSenders, silentSenders)
    }

    /**
     * The aliases INCOMING messages from this contact carry — the same set the message sync
     * queries with (contact.theirAlias + the deterministic alias derivable from both addresses).
     * Registering them makes the server's alias filter match only OUR conversations, not the
     * contact's messages to third parties. Mirrors iOS's knownIncomingAliases. Case-preserved.
     */
    private fun collectIncomingAliases(contact: com.kachat.app.models.ContactEntity, privateKey: ByteArray): Set<String> {
        val aliases = mutableSetOf<String>()
        contact.theirAlias?.trim()?.takeIf { it.isNotEmpty() }?.let { aliases += it }
        // Only from the key of the account this contact belongs to: a registration that
        // spanned an account switch derives none from the other account's key (iOS dfaba68).
        runCatching {
            com.kachat.app.util.DeterministicAliasMemo.myAlias(contact.id, privateKey, contact.walletAddress) {
                walletManager.myDeterministicAlias(contact.id, privateKey, contact.walletAddress)
            }
        }
            .getOrNull()?.trim()?.takeIf { it.isNotEmpty() }?.let { aliases += it }
        // Every alias they have been seen sending to us under (PeerAliasStore), so a push is
        // sent for those messages too.
        aliases += peerAliasStore.aliases(contact.walletAddress, contact.id)
        return aliases
    }

    /**
     * Blinded group ids to receive group-message push for — one per (group, other non-muted member),
     * matching iOS's collectWatchedGroupIds. `deriveBlindedGroupId(blindingKey, memberXOnlyPubKey)`
     * is a byte-for-byte port of the sender's on-chain derivation, so the resulting hex equals the
     * `blinded_group_id` the indexer puts on the push event. Lowercase 64-hex, deduped.
     */
    private suspend fun collectWatchedGroupIds(walletAddress: String): List<String> {
        // Muted ("never notify you") and hidden ("stop seeing their messages") members alike:
        // someone whose messages you stopped seeing has no business ringing your phone with them
        // (iOS 8cb4c88e `quietMemberAddresses`, audit 2026-11-24 notifications).
        val muted = runCatching { settings.groupMutedMembers.first() + settings.groupHiddenMembers.first() }.getOrDefault(emptySet())
        val silent = runCatching { settings.groupSilent.first() }.getOrDefault(emptySet())
        val held = runCatching { groupRepository.getGroups().first() }.getOrDefault(emptyList())
        // Latest activity first: what doesn't fit is the quietest groups', which the app still reads
        // itself (iOS 345a03c3, audit 2026-12-03 M14).
        val activity = held.associate { it.groupId to runCatching { groupRepository.latestActivityAt(it) }.getOrDefault(it.createdAt) }
        val groups = mostRecentFirst(held, { activity[it.groupId] ?: it.createdAt }, { it.groupId })
        val ids = mutableSetOf<String>()
        for (group in groups) {
            if (ids.size >= MAX_WATCHED) break
            // A silenced group is not watched at all, so no push is ever sent for it. It used to
            // stay on the list and rely on this app to swallow the push on arrival, which leaves
            // a generic banner behind whenever the message cannot be read - no payload, keys not
            // reachable, group secrets not yet resynced after an update (iOS 62664af).
            if (group.groupId in silent) continue
            // the admin took this account out: nothing there can be opened (iOS 38e3570e, audit 2026-12-28 M10)
            if (groupRepository.isRemoved(group)) continue
            val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
            val blindingKey = runCatching { bag.blindingKey.hexToBytes() }.getOrNull() ?: continue
            for (member in groupRepository.membersOf(group)) {
                if (member.address == walletAddress) continue                     // exclude self
                if ("${group.groupId}|${member.address}" in muted) continue       // exclude muted and hidden
                val pub = runCatching { member.xOnlyPubKeyHex.hexToBytes() }.getOrNull() ?: continue
                if (ids.size >= MAX_WATCHED) break
                ids += GroupCipher.deriveBlindedGroupId(blindingKey, pub).toHex()
            }
        }
        return ids.toList()
    }

    private fun String.hexToBytes(): ByteArray = strictHexToBytes(trim())

    /**
     * Fetches a fresh single-use challenge and signs the canonical preimage for [method]/[path]
     * with [material]'s key. Works from the captured [SigningMaterial] alone (never re-reads the
     * wallet), so [unregisterAsync]'s snapshot stays signable after the wallet is deleted.
     */
    private suspend fun buildAuth(
        material: SigningMaterial,
        method: String,
        path: String,
        deviceToken: String,
        watchedAddresses: List<String>,
        aliases: List<String> = emptyList(),
        watchedGroupIds: List<String> = emptyList(),
        primaryAddress: String,
    ): PushAuthRequest {
        val api = pushApiOrNull()
            ?: throw IllegalStateException("push API unavailable")
        val walletPubkey = Schnorr.publicKeyXOnly(material.privateKey).toHex()
        val challenge = api.challenge()
        // The signed request's validity window must sit inside [issued_at_ms, expires_at_ms].
        val timestampMs = System.currentTimeMillis()
            .coerceIn(challenge.issuedAtMs, challenge.expiresAtMs)
        val preimage = PushAuthPreimage.build(
            method = method,
            path = path,
            deviceToken = deviceToken,
            watchedAddresses = watchedAddresses,
            watchedGroupIds = watchedGroupIds,
            primaryAddress = primaryAddress,
            aliases = aliases,
            walletPubkey = walletPubkey,
            walletAddress = material.walletAddress,
            nonce = challenge.nonce,
            timestampMs = timestampMs,
            expiresAtMs = challenge.expiresAtMs,
        )
        val signature = KaspaMessageSigner.sign(
            preimage,
            material.privateKey,
            KaspaMessageSigner.SigningMode.SHA256_DIGEST,
        )
        return PushAuthRequest(
            authVersion = 1,
            walletPubkey = walletPubkey,
            walletAddress = material.walletAddress,
            nonce = challenge.nonce,
            timestampMs = timestampMs,
            expiresAtMs = challenge.expiresAtMs,
            signature = signature,
        )
    }

    private fun sha256Hex(value: String): String = PushAuthPreimage.sha256Hex(value)

    private fun canonicalizeAddresses(values: List<String>): List<String> = PushAuthPreimage.canonicalizeAddresses(values)

    private fun canonicalizeAliases(values: List<String>): List<String> = PushAuthPreimage.canonicalizeAliases(values)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    companion object {
        /**
         * The push service this device must leave before registering at [currentBase]: the base
         * it last registered with ([storedBase]), when there is one and it is a different
         * service. Trailing slashes and letter case don't make a different service. Null with no
         * current base - the no-service path (leavePushServiceOfOtherNetworkIfNeeded) owns that.
         */
        internal fun strictHexToBytes(hex: String): ByteArray {
            // Hex digits only, an even number of them: toInt(16) alone takes a sign ("+a" reads
            // as 0x0a), so a copy of an id could pass as a different string (iOS 83806b3d).
            require(hex.length % 2 == 0) { "odd-length hex" }
            return ByteArray(hex.length / 2) { i ->
                val high = Character.digit(hex[i * 2], 16)
                val low = Character.digit(hex[i * 2 + 1], 16)
                require(high >= 0 && low >= 0 && hex[i * 2].code < 128 && hex[i * 2 + 1].code < 128) { "not hex" }
                ((high shl 4) or low).toByte()
            }
        }

        /** The registration's `app` field: K takes every kind of push (iOS 428a797b
         *  `PushNotificationManager.appMarker`, kachat-indexer docs/K_ALL_IN_ONE_PUSH.md). */
        internal const val APP_MARKER = "k"

        /** KaPost's six kinds turned off while Posts is off; Play sound (the seventh) is every
         *  push's and stays (iOS 09c9e601 `postsOn && kinds.kaPostsNotify*`). Pure. */
        internal fun kaPostsKindsGated(kinds: List<Boolean>, postsOn: Boolean): List<Boolean> =
            if (postsOn) kinds else kinds.mapIndexed { index, on -> if (index < 6) false else on }

        /**
         * KaPost addresses as the push service's pubkeys (iOS 428a797b `collectKaPostsHiddenPubkeys`):
         * a Schnorr address's 32-byte key, "02" in front (66-hex compressed; the service compares
         * the x-only part), lowercased and sorted. Anything else is left out.
         */
        internal fun kaPostsPubkeys(addresses: Collection<String>): List<String> =
            addresses.map { it.trim().lowercase() }.toSortedSet().mapNotNull { address ->
                val (version, payload) = runCatching { com.kachat.app.util.KaspaAddress.decode(address) }.getOrNull()
                    ?: return@mapNotNull null
                if (version.toInt() != 0 || payload.size != 32) return@mapNotNull null
                "02" + payload.joinToString("") { "%02x".format(it) }
            }

        /** The most chats, group ids or aliases the push service takes (kasia-indexer push.rs): it
         *  refuses a registration over any of them, so K sends the most recent instead (iOS 345a03c3
         *  `maxWatched`, audit 2026-12-03 M14). */
        internal const val MAX_WATCHED = 256

        /** How long after the [failures]th failed registration in a row before the next: 30 s,
         *  doubled each time, up to 16 minutes (iOS 345a03c3 `registrationRetryAfter`). */
        internal fun registrationRetryDelayMs(failures: Int): Long =
            minOf(1_800_000L, 30_000L shl (failures.coerceIn(1, 6) - 1))

        /** Whether a failed registration waits a backoff before the next: only a refusal (any answer from the service), never
         *  one for want of a connection or a timeout (iOS 7d3fc478 `backOffRegistration`, audit 2026-12-07-2 L17). */
        internal fun backsOff(failedForWantOfNetwork: Boolean): Boolean = !failedForWantOfNetwork

        /** Still waiting out a failed registration. A clock set back meanwhile ends the wait. */
        internal fun registrationHeldBack(retryAfterMs: Long, nowMs: Long): Boolean =
            retryAfterMs > nowMs && retryAfterMs - nowMs <= registrationRetryDelayMs(Int.MAX_VALUE)

        /** Whether a failed registration failed for want of a connection (an I/O error anywhere on
         *  its cause chain, never an answer from the service): only that one is tried again, its
         *  backoff dropped, when the network comes back. A refusal (HTTP 4xx, or any answer) waits
         *  its backoff out (audit 2026-12-07 L19). */
        internal fun failedForWantOfNetwork(e: Throwable): Boolean {
            var current: Throwable? = e
            var depth = 0
            while (current != null && depth < 16) {
                if (current is HttpException) return false
                if (current is java.io.IOException) return true
                if (current.cause === current) break
                current = current.cause
                depth++
            }
            return false
        }

        /** [items] by [time], newest first; the same time by [id], so the order stays put. */
        internal fun <T> mostRecentFirst(items: List<T>, time: (T) -> Long, id: (T) -> String): List<T> =
            items.sortedWith(compareByDescending<T> { time(it) }.thenBy { id(it) })

        /** Your own address first, always, and the first of [contactsByLatest] that fit beside it. */
        internal fun cappedWatchedAddresses(ownAddress: String, contactsByLatest: List<String>, max: Int = MAX_WATCHED): List<String> =
            listOf(ownAddress) + contactsByLatest.filter { it != ownAddress }.distinct().take(max - 1)

        /** Every chat's aliases, or past [max] those of the first chats, whole chats only: half a
         *  chat's aliases would push some of its messages and not others. Then [deleted] people's that fit (iOS e0b9b90f). */
        internal fun wholeChatAliases(byChat: List<Set<String>>, max: Int = MAX_WATCHED, deleted: List<String> = emptyList()): List<String> {
            val kept = LinkedHashSet<String>()
            for (aliases in byChat) {
                val more = kept + aliases
                if (more.size > max) return kept.toList()
                kept += aliases
            }
            return kept.toList() + deleted.filter { it !in kept }.distinct().sorted().take(max - kept.size)
        }

        /** How long an accepted registration stands for a new process before it is sent again
         *  anyway, in case the service lost it (iOS re-registers once per build for the same reason). */
        internal const val REGISTRATION_RENEW_MS = 24L * 60 * 60 * 1000

        /**
         * Whether a new process may skip sending [fingerprint] (audit 2026-11-25 N3): an earlier
         * one registered exactly it, with this [build], under [REGISTRATION_RENEW_MS] ago (a clock
         * set back counts as stale).
         */
        internal fun registrationStillFresh(
            storedFingerprint: String?,
            storedAtMs: Long,
            storedBuild: Long,
            fingerprint: String,
            nowMs: Long,
            build: Long,
        ): Boolean =
            storedFingerprint != null && storedFingerprint == fingerprint && storedBuild == build &&
                storedAtMs > 0L && nowMs >= storedAtMs && nowMs - storedAtMs < REGISTRATION_RENEW_MS

        internal fun supersededBase(storedBase: String?, currentBase: String): String? {
            val old = storedBase?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val current = currentBase.trim().takeIf { it.isNotEmpty() } ?: return null
            return if (old.trimEnd('/').equals(current.trimEnd('/'), ignoreCase = true)) null else old
        }

        private const val KEY_REGISTERED_BASE_URL = "registered_base_url"
        private const val KEY_LEFT = "left_push_service"
        /** The fingerprint the service last accepted, when, and with which build (N3). */
        private const val KEY_FINGERPRINT = "registered_fingerprint"
        private const val KEY_FINGERPRINT_AT = "registered_fingerprint_at"
        private const val KEY_FINGERPRINT_BUILD = "registered_fingerprint_build"
        /** Set while an unregister the service hasn't confirmed is owed (iOS `push_pending_unregister`). */
        private const val KEY_PENDING_UNREGISTER = "push_pending_unregister"
        // Shared with KaChatFirebaseMessagingService so `adb logcat -s KaChatPush` shows the
        // whole story: registration attempts, their outcomes, token rotations, and every
        // received push.
        internal const val TAG = "KaChatPush"
    }
}

/** An HTTP failure's body, readable again and again. */
internal fun pushErrorText(e: HttpException): String? =
    runCatching { e.response()?.errorBody()?.source()?.peek()?.readUtf8() }.getOrNull()

/** The push service's "this token is bound to another wallet". */
internal fun isWalletBindingConflict(code: Int, body: String?): Boolean =
    code == 401 && body != null && body.lowercase().contains("bound to another wallet")
