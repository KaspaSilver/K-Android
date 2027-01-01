package com.kachat.app.services

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.kachat.app.MainActivity
import com.kachat.app.R
import com.kachat.app.models.ContactNotificationMode
import com.kachat.app.repository.AppSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every notification K posts: the FCM handler's (KaChatFirebaseMessagingService) and the app's
 * own, from its syncs, scans and polls ([mayBannerLocally], [PushState]), one per message (the
 * txId ledger). Settings > Notifications controls whether these fire at all, and whether they
 * carry sound/vibration (one channel per combination, [channelFor]).
 */
@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: AppSettingsRepository,
    private val walletManager: WalletManager,
    private val senderPictures: SenderPictures,
) {
    /** The localized words a 1:1 banner body uses (dmNotificationText), in the app's language. */
    /** Banner text in the language picked in K, not the phone's: below Android 13 this
     *  singleton's application context follows the phone (iOS 5d9bb760 `localizedPushString`,
     *  audit 2026-12-01 M11). The app's own resources when that isn't set up yet. */
    private fun appText(): Context = runCatching { com.kachat.app.util.AppText.context() }.getOrDefault(context)

    fun dmNotificationLabels(): com.kachat.app.util.DmNotificationLabels =
        // Settings > Language's choice (AppText), as iOS's AppLocalization; the app's own resources
        // when that isn't set up yet
        com.kachat.app.util.DmNotificationLabels.from(runCatching { com.kachat.app.util.AppText.context() }.getOrDefault(context))

    // Suppresses a notification for whichever contact's thread is currently on screen —
    // set by ChatViewModel as ChatThreadScreen opens/closes.
    private val activeContactId = MutableStateFlow<String?>(null)

    // Same idea for group chats — set by GroupChatViewModel as GroupChatThreadScreen opens/closes.
    private val activeGroupId = MutableStateFlow<String?>(null)

    // Whether any conversation thread (1:1 or group) is on screen right now — kept in lockstep
    // with the two flows above by their setters, so the existing screen open/close calls feed it
    // without any screen changes.
    private val openChat = MutableStateFlow(false)

    // Whether the app is on screen right now — set by KaChatApplication's process lifecycle
    // observer. Foreground notification policy: banners DO fire while the user is elsewhere in
    // the app (chat list, another thread, Settings); only the conversation currently open on
    // screen is suppressed, via the activeContactId/activeGroupId checks above.
    private val appForeground = MutableStateFlow(false)

    // Recently-notified transaction ids, so the same message reaching two delivery paths at once
    // (in-app poll/scan AND an FCM push, both live while the app is foregrounded) posts exactly
    // one banner. LRU-capped; access is synchronized because the claimants run on IO coroutines
    // and the FCM service thread.
    private val notifiedTxIds = object : LinkedHashMap<String, Boolean>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 200
    }

    /** When an account was last signed in to in this process (audit C6), for [pushMayBeForPreviousAccount]. */
    @Volatile private var accountSignedInAtMs = 0L

    init {
        // A sign-in to another account than the one signed in before: an account switch is Log
        // Out, then a sign-in. Signing back in to the same account is no switch.
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            var lastSignedIn: String? = null
            walletManager.signedInAddressFlow.collect { address ->
                if (address == null) return@collect
                if (lastSignedIn != null && !lastSignedIn.equals(address, ignoreCase = true)) {
                    accountSignedInAtMs = System.currentTimeMillis()
                }
                lastSignedIn = address
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // A channel's sound/vibration is fixed by the OS once created — the app can't
            // flip it later, only the user can (in system notification settings). The only
            // way an in-app Sound/Vibration toggle can actually do anything on API 26+ is
            // to pre-create one channel per combination and post through whichever one
            // matches the current settings.
            val manager = context.getSystemService(NotificationManager::class.java)
            // Each its own name (audit 2026-11-25 P5): four channels all called "Messages" left the
            // system settings guessing which one a change applied to. Re-created on every start,
            // which only updates the name (in the app's language) and keeps the user's choices.
            CHANNELS.forEach { (channelId, soundOn, vibrationOn) ->
                val channel = NotificationChannel(channelId, context.getString(channelNameRes(soundOn, vibrationOn)), NotificationManager.IMPORTANCE_HIGH).apply {
                    description = context.getString(R.string.new_messages_connection_requests_and_payments)
                    enableVibration(vibrationOn)
                    if (!soundOn) setSound(null, null)
                }
                manager?.createNotificationChannel(channel)
            }
            // The pre-4.0 background-sync foreground service ("KaChat - Checking for new
            // messages") is gone — remote push is the closed-app delivery path now. Deleting its
            // channel removes the stale "Background sync" entry from the system's notification
            // settings on devices that upgraded, and guarantees nothing can post through it.
            manager?.deleteNotificationChannel("kachat_sync_service")
        }
    }

    /**
     * Whether a payment or handshake push may be meant for the account signed in before this one
     * (audit C6). Those pushes don't say whom they are for, and moving the push registration from
     * the old account to the new one takes network calls, so one for the old account can still
     * arrive: shown, it rang "<sender> - Sent you X KAS" under the new account. One naming its
     * [recipient] is checked against [activeAddress]; one that doesn't is held back for
     * [AccountPushGuard.SWITCH_GRACE_MS] after a sign-in. The sync still files whatever is real.
     */
    fun pushMayBeForPreviousAccount(recipient: String?, activeAddress: String?): Boolean =
        AccountPushGuard.mayBeForPreviousAccount(recipient, activeAddress, accountSignedInAtMs, System.currentTimeMillis())

    /** See [appForeground] — driven by KaChatApplication's ProcessLifecycleOwner observer. */
    fun setAppForeground(foreground: Boolean) {
        appForeground.value = foreground
    }

    /** Whether the app is on screen. While push is active the app banners what it finds itself
     *  only while it is ([mayBannerLocally], iOS 428a797b `InAppBanner`); the txId ledger in
     *  [claimTxId] keeps that and the push to one banner per message. */
    val isAppInForeground: Boolean get() = appForeground.value

    /** Reactive form of [isAppInForeground] — drives lifecycle-scoped loops that must start on
     *  foreground and stop on background (e.g. NextcloudSyncService's remote change watcher). */
    val appForegroundFlow: StateFlow<Boolean> = appForeground.asStateFlow()

    /** Whether a conversation thread is open on screen, for one-shot reads (e.g. picking a debounce tier). */
    val isChatOpen: Boolean get() = openChat.value

    /**
     * Claims [txId] for notification purposes. Returns true when this caller is the first to
     * claim it (post the banner); false when another path already did (skip — it's a duplicate).
     * A null/blank id always claims successfully (nothing to dedupe on).
     */
    @Synchronized
    private fun claimTxId(txId: String?): Boolean {
        if (txId.isNullOrBlank()) return true
        return notifiedTxIds.put(txId, true) == null
    }

    /**
     * Records [txId] as notified WITHOUT posting a banner. Called by a local delivery path that
     * decrypted the tx and deliberately chose silence (mentions-only group without a mention,
     * muted member, reaction to someone else's message in a mentions-only group): the silence is
     * a final decision, so claiming here guarantees a racing FCM push for the same tx can never
     * post the banner the local path just suppressed.
     */
    @Synchronized
    fun claimWithoutNotifying(txId: String?) {
        if (!txId.isNullOrBlank()) notifiedTxIds[txId] = true
    }

    /** Claims [txId] for a banner another path posts itself: false when one was already shown
     *  for it. A plain payment to the chatting address can banner from the payment sync and from
     *  [AddressActivityNotifier] (iOS 56b75c8) - whichever comes first is the only one. */
    fun claimForBanner(txId: String): Boolean = claimTxId(txId)

    /**
     * Whether a push for [key] already reached this phone (iOS `InAppBanner.pushArrived`, owner
     * 2026-11-22): its txid, a room push's collapse id, or `kaposts:` + a KaPost key
     * ([PushArrivalRecord]). Every banner the app posts itself checks this first, so opening the
     * app from a push - which has left the shade by then - never banners it a second time.
     */
    fun pushArrived(key: String?): Boolean = PushArrivalRecord.arrived(context, key)

    /** Group pushes the FCM handler could not read while the app was open and left to the app's
     *  own banner (audit 2026-11-25 P2). LRU-capped, like [notifiedTxIds]. */
    private val deferredToApp = object : LinkedHashMap<String, Boolean>(16, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 100
    }

    /**
     * The push for [txId] reached the phone but posted nothing: the app, which is open, banners
     * the message when it ingests it. [pushArrived] alone would stop that banner, so the push
     * hands it over here (audit 2026-11-25 P2).
     */
    @Synchronized
    fun deferToApp(txId: String?) {
        if (!txId.isNullOrBlank()) deferredToApp[txId.lowercase()] = true
    }

    @Synchronized
    private fun isDeferredToApp(txId: String?): Boolean =
        !txId.isNullOrBlank() && deferredToApp.containsKey(txId.lowercase())

    /**
     * Whether a message the app found itself (its sync, scans, sweeps and polls) may banner now
     * (iOS 428a797b `InAppBanner`, owner 2026-11-22): while the app is open it banners new 1:1,
     * group and room messages itself, one per message, so nothing waits on the push service -
     * but only a message still news ([IN_APP_BANNER_MAX_AGE_MS] old at most; 0 = not in a block
     * yet). In the background and when closed the pushes alone banner. A device with no push at
     * all banners from here as before ([PushState]): there the app is the only source there is.
     */
    fun mayBannerLocally(pushActive: Boolean, blockTimeMs: Long): Boolean {
        if (!pushActive) return true
        if (!appForeground.value) return false
        return blockTimeMs <= 0L || System.currentTimeMillis() - blockTimeMs <= IN_APP_BANNER_MAX_AGE_MS
    }

    /**
     * Whether a notification for [txId] is already in the shade (iOS 428a797b `InAppBanner.post`
     * checks the delivered notifications): one the system drew from a push carries the push's
     * collapse id, the transaction id, as its tag, and the app's own carry it in their extras.
     * The app's banner is then skipped: one banner per message.
     */
    fun isShowing(txId: String?): Boolean {
        val id = txId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return activeNotifications().any { sbn ->
            sbn.tag.equals(id, ignoreCase = true) ||
                sbn.notification.extras?.getString(EXTRA_TX_ID).equals(id, ignoreCase = true)
        }
    }

    /**
     * Whether this transaction's Received push (`address_activity`) is already in the shade, so
     * the app's own "Received" notice is skipped (iOS 428a797b). The push carries no collapse id:
     * the one the system drew is matched by its title ("Funds received") and the amount in its
     * text ("Received 1.5 KAS"); one this app drew carries the transaction id.
     */
    fun isReceivedPushShowing(txId: String, amountSompi: Long): Boolean {
        if (isShowing(txId)) return true
        val kas = java.math.BigDecimal.valueOf(amountSompi).movePointLeft(8)
        return activeNotifications().any { sbn ->
            val extras = sbn.notification.extras ?: return@any false
            val title = extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            if (title != RECEIVED_PUSH_TITLE) return@any false
            val text = extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
            val number = RECEIVED_AMOUNT.find(text)?.groupValues?.get(1)?.replace(",", "")
                ?.toBigDecimalOrNull() ?: return@any false
            number.compareTo(kas) == 0
        }
    }

    private fun activeNotifications(): List<android.service.notification.StatusBarNotification> =
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.activeNotifications?.toList()
        }.getOrNull().orEmpty()

    /**
     * True for the first part of a long voice note or multi-part photo to reach this device - it
     * may ring - and false for every later one (iOS 7c5c22e3 NotificationService
     * `claimVoicePartBanner`). [key] is "owner|id|count" ([com.kachat.app.util.VoicePartGrouping.partKey]);
     * the part that claimed it stays first however many paths ask about it ([txId]). Kept in
     * preferences, since a push may start a fresh process; the newest 50 notes.
     */
    @Synchronized
    fun claimPartBanner(key: String, txId: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_PART_BANNERS, Context.MODE_PRIVATE)
        val ledger = decodeLedger(prefs.getString(KEY_LEDGER, null))
        ledger[key]?.let { return it == txId }
        ledger[key] = txId
        while (ledger.size > PART_BANNER_LIMIT) ledger.remove(ledger.keys.first())
        prefs.edit().putString(KEY_LEDGER, encodeLedger(ledger)).apply()
        return true
    }

    /**
     * True for the first payload-less push from [owner] ("dm:<address>" or "group:<blinded
     * id>") in a while, false for one that follows another within a minute (iOS ca013fc8
     * `claimPartBurstBanner`): parts whose chain read failed carry no tag to match, so this is
     * what keeps a photo's or voice note's parts to one ring. Two separate large messages sent
     * within the minute ring once too; the app still shows both.
     */
    @Synchronized
    fun claimPartBurst(owner: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.getSharedPreferences(PREFS_PART_BANNERS, Context.MODE_PRIVATE)
        val bursts = decodeLedger(prefs.getString(KEY_BURSTS, null))
        bursts.entries.removeAll { nowMs - (it.value.toLongOrNull() ?: 0L) >= PART_BURST_WINDOW_MS }
        val first = !bursts.containsKey(owner.lowercase())
        bursts.remove(owner.lowercase())
        bursts[owner.lowercase()] = nowMs.toString()
        prefs.edit().putString(KEY_BURSTS, encodeLedger(bursts)).apply()
        return first
    }

    private fun decodeLedger(json: String?): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        if (json.isNullOrEmpty()) return out
        runCatching {
            val obj = org.json.JSONObject(json)
            val names = obj.optJSONArray("k") ?: return out
            val values = obj.optJSONArray("v") ?: return out
            for (i in 0 until minOf(names.length(), values.length())) out[names.getString(i)] = values.getString(i)
        }
        return out
    }

    private fun encodeLedger(ledger: Map<String, String>): String =
        org.json.JSONObject()
            .put("k", org.json.JSONArray(ledger.keys.toList()))
            .put("v", org.json.JSONArray(ledger.values.toList()))
            .toString()

    /** Screens showing a 1:1 conversation, newest last. The chat thread and the chess board over
     *  it both hold the contact, and Compose Navigation disposes the thread only after the board
     *  has entered - a plain "set null on dispose" then cleared the board's hold, which stopped
     *  the open-chat fast poll while a game was on screen (iOS c1ee033). */
    private val contactHolds = mutableListOf<String>()

    fun enterContact(contactId: String) {
        synchronized(contactHolds) {
            contactHolds.add(contactId)
            activeContactId.value = contactId
        }
        refreshOpenChat()
    }

    fun leaveContact(contactId: String) {
        synchronized(contactHolds) {
            val index = contactHolds.lastIndexOf(contactId)
            if (index >= 0) contactHolds.removeAt(index)
            activeContactId.value = contactHolds.lastOrNull()
        }
        refreshOpenChat()
    }

    /** Group threads on screen, newest last, as [contactHolds]. */
    private val groupHolds = mutableListOf<String>()

    fun setActiveGroup(groupId: String?) {
        synchronized(groupHolds) {
            if (groupId == null) groupHolds.clear() else groupHolds.add(groupId)
            activeGroupId.value = groupId
        }
        refreshOpenChat()
    }

    /** [groupId]'s thread is leaving: only its own mark goes (iOS 46bde0ad `exitGroup(_:)`, audit
     *  2026-12-01-3 C3). Group B's thread enters before group A's disposes, and A's leave cleared
     *  B's mark, so B counted unread while on screen. The same group opened again (a notification)
     *  as its old thread closes keeps its mark too (iOS 345a03c3 `activeGroupViewer`). */
    fun leaveGroup(groupId: String) {
        synchronized(groupHolds) {
            val index = groupHolds.lastIndexOf(groupId)
            if (index >= 0) groupHolds.removeAt(index)
            activeGroupId.value = groupHolds.lastOrNull()
        }
        refreshOpenChat()
    }

    private fun refreshOpenChat() {
        openChat.value = activeContactId.value != null || activeGroupId.value != null
    }

    /** Lets `GroupRepository` check this without needing its own copy of the state - used to keep
     *  a group marked read in real time while its thread is on screen, not just once on open. */
    fun isViewingGroup(groupId: String): Boolean = OpenChatHold.isViewing(activeGroupId.value, groupId, appForeground.value)

    /** The group whose thread is on screen, if any - the live group poll reads it every few
     *  seconds (see GroupScanningService). */
    val viewingGroupId: String? get() = activeGroupId.value

    /** [viewingGroupId] as it changes: opening a group wakes the live poll's beat sleep. */
    val viewingGroupIdFlow: kotlinx.coroutines.flow.StateFlow<String?> get() = activeGroupId

    /** Same for 1:1 threads: a message that lands WHILE its conversation is on screen inserts as
     *  already-read, so leaving the chat doesn't show an unread badge for messages you watched arrive. */
    fun isViewingContact(contactId: String): Boolean = OpenChatHold.isViewing(activeContactId.value, contactId, appForeground.value)

    /** The contact whose 1:1 thread is on screen right now (null when none) — lets
     *  ChatRepository's poll loop keep just the open conversation on the fast tick while the
     *  full contact sweep is throttled. */
    val currentContactId: String? get() = activeContactId.value

    /** [currentContactId] as it changes: opening a 1:1 chat wakes the poll loop's beat sleep. */
    val currentContactIdFlow: kotlinx.coroutines.flow.StateFlow<String?> get() = activeContactId

    /** The one notification a new Message Request gets: "New message request - <address> wants
     *  to chat with you." (NO_HANDSHAKE_MESSAGING.md §4). The caller decides it is the first. Its
     *  tap opens Message Requests, where it is answered (iOS 4f8e14bb, the "message_requests"
     *  thread). */
    suspend fun showMessageRequest(
        contactId: String,
        dedupeTxId: String? = null,
        fromPush: Boolean = false,
        /** Their `.kachat` name when it is known (a request Who Can Message You? held until then). */
        displayName: String? = null,
    ) {
        show(
            fromPush = fromPush,
            contactId = contactId,
            title = appText().getString(com.kachat.app.R.string.new_message_request),
            text = appText().getString(
                com.kachat.app.R.string.wants_to_chat_with_you,
                displayName?.takeIf { it.isNotBlank() } ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId)
            ),
            dedupeTxId = dedupeTxId,
            opensMessageRequests = true,
            sender = null,
        )
    }

    /** The same from K itself, as it reads the pot: a gift request came with K open and nothing rang, as only the push service
     *  said so (iOS 5.7 `postRequestBanner`, owner 2026-12-30). One its push brought already isn't said twice. */
    suspend fun showGiftRequestFromApp(
        asker: String, text: String, notificationOverride: ContactNotificationMode?, txId: String, pushActive: Boolean,
    ) {
        if (pushActive && !isAppInForeground) return
        if (pushArrived(txId) || isShowing(txId)) return
        showGiftRequest(
            title = appText().getString(com.kachat.app.R.string.ntfb4_gift_request), text = text, key = txId, asker = asker, txId = txId,
            notificationOverride = notificationOverride,
        )
    }

    suspend fun show(
        contactId: String,
        title: String,
        text: String,
        notificationOverride: ContactNotificationMode? = null,
        dedupeTxId: String? = null,
        opensMessageRequests: Boolean = false,
        /** A later part of a photo or voice note (iOS 7c5c22e3/ca013fc8): it updates the chat's
         *  notification without sound, vibration or a heads-up - the note rang once already. */
        quiet: Boolean = false,
        /** The push's own banner (KaChatFirebaseMessagingService); else the app's, which never
         *  banners what a push already brought ([pushArrived]). */
        fromPush: Boolean = false,
        /** Whose picture it shows ([SenderPictures], iOS bbb15042): null for a Message Request. */
        sender: String? = contactId,
        /** Kaspa received, in full words: with K open its own banner shows it, never the system's (iOS f4e704f4). */
        received: ReceivedNotice? = null,
    ) {
        if (walletManager.isLoggedOut) return // signed out: no message text on this phone (iOS bfe9f022)
        // whose banner it is: stamped on its tap, and never shown once another account is signed in (iOS 7612c310
        // `k_account`, audit 2026-12-08-6 L28)
        val account = walletManager.activeAddressFlow.value?.lowercase()
        // already looking at this conversation - only while K is on screen: a chat left open behind
        // Home or the lock screen is not being looked at, so its messages ring (audit C1)
        if (isViewingContact(contactId)) return
        if (!settings.notificationsEnabled.first()) return
        if (notificationOverride == ContactNotificationMode.OFF) return
        if (!fromPush && pushArrived(dedupeTxId)) return // its push came already (iOS `InAppBanner.pushArrived`)
        if (!claimTxId(dedupeTxId)) return // the other delivery path (poll vs push) got here first
        if (isShowing(dedupeTxId)) return // its push is in the shade already (iOS 428a797b)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (opensMessageRequests) {
                putExtra(EXTRA_OPEN_GROUPS, true)
                putExtra(EXTRA_OPEN_MESSAGE_REQUESTS, true)
            } else {
                putExtra(EXTRA_CONTACT_ID, contactId)
            }
            account?.let { putExtra(EXTRA_ACCOUNT, it) }
        }
        // Stable per-contact request code so a burst of updates for the same
        // conversation replaces the pending intent instead of leaking a new one each time.
        // Namespaced ("chat:"), like every other family below: the request code doubles as the
        // PendingIntent key, so two families sharing one raw hash would have made a tap on one
        // notification open the other one's destination.
        val notificationId = "chat:$contactId".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Off/No Sound/Sound override wins over the global sound setting; vibration always
        // follows the global setting regardless — the override is specifically about sound.
        val soundEnabled = when (notificationOverride) {
            ContactNotificationMode.SOUND -> true
            ContactNotificationMode.NO_SOUND -> false
            else -> settings.notificationSoundEnabled.first()
        }
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val channelId = channelFor(soundEnabled, vibrationEnabled)
        if (received != null && bannerStillFor(account, walletManager.activeAddressFlow.value, walletManager.isLoggedOut) &&
            ReceivedNotices.takesOver(context, received, intent, channelId)
        ) return
        // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy, owner 2026-12-19)
        val shown = NotificationPrivacy.applied(context, title, text, isMessage = true)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .setContentTitle(withoutBidiControls(shown.title))
            .setContentText(withoutBidiControls(shown.text))
            .setLargeIcon(sender?.takeIf { shown.showsSender }?.let { senderPictures.picture(it) })
            .addExtras(txIdExtras(dedupeTxId))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            // Below API 26 there are no channels — these are what actually apply there.
            .setSilent(quiet || (!soundEnabled && !vibrationEnabled))
            .setOnlyAlertOnce(quiet)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()

        // built late, after a Log Out or switch: never shown for the account now signed in (L28)
        if (!bannerStillFor(account, walletManager.activeAddressFlow.value, walletManager.isLoggedOut)) return
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted — skip rather than crash.
        }
    }

    /** Wallet address-activity notification ("Received X KAS" on a spending or the chatting
     *  address) — see [AddressActivityNotifier]. Gated only by the global notifications toggle
     *  here; the Address Activity setting itself is checked by the notifier before calling.
     *
     *  [kind] is [KIND_SPENDING] or [KIND_CHATTING] (iOS sends the same string in the
     *  notification's `userInfo["kind"]`): a tap with no one address opens Profile, which shows
     *  the wallet's addresses (iOS d54ea87).
     *
     *  [address] names the one address the Kaspa landed on (iOS 13046ad, `userInfo["address"]`):
     *  the tap then opens that address's own History, in a sheet over the current tab, and
     *  [kind] is only the fallback for a receipt that spans several addresses. */
    suspend fun showAddressActivity(
        title: String,
        text: String,
        dedupeKey: String,
        kind: String = KIND_SPENDING,
        address: String? = null,
        /** Kaspa received, in full words: with K open its own banner shows it, never the system's (iOS f4e704f4). Null for a
         *  token's. */
        received: ReceivedNotice? = null,
    ) {
        if (walletManager.isLoggedOut) return
        if (!settings.notificationsEnabled.first()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_WALLET_ACTIVITY_KIND, kind)
            if (!address.isNullOrEmpty()) putExtra(EXTRA_WALLET_ACTIVITY_ADDRESS, address)
        }
        val notificationId = "addr_activity_$dedupeKey".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val soundEnabled = settings.notificationSoundEnabled.first()
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        if (received != null && !walletManager.isLoggedOut &&
            ReceivedNotices.takesOver(context, received, intent, channelFor(soundEnabled, vibrationEnabled))
        ) return
        // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy.inApp)
        val shown = NotificationPrivacy.applied(context, title, text, isMessage = false)
        val body = withoutBidiControls(shown.text)
        val notification = NotificationCompat.Builder(context, channelFor(soundEnabled, vibrationEnabled))
            .setSmallIcon(R.drawable.ic_kachat_logo)
            // no title for a Received notice: its sentence is the body, which wraps (iOS b5ca77e2)
            .setContentTitle(withoutBidiControls(shown.title).ifBlank { null })
            .setContentText(body)
            .apply {
                if (shown.title.isBlank() && body.isNotBlank()) {
                    // Android draws a body on one line in the banner and the collapsed row; iOS wraps it. Two lines there
                    // fit "Received 50 KAS on kaspa:qq…" whole (owner, 2026-12-18: the address was cut off), all of it
                    // when expanded.
                    setStyle(NotificationCompat.DecoratedCustomViewStyle())
                    setCustomContentView(bodyView(R.layout.notification_body_wrapped, body))
                    setCustomHeadsUpContentView(bodyView(R.layout.notification_body_wrapped, body))
                    setCustomBigContentView(bodyView(R.layout.notification_body_expanded, body))
                } else {
                    setStyle(NotificationCompat.BigTextStyle().bigText(body))
                }
            }
            // the transaction, so its Received push and the app's notice show once (iOS 428a797b)
            .addExtras(txIdExtras(dedupeKey))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {}
    }

    private fun bodyView(layout: Int, text: String) =
        android.widget.RemoteViews(context.packageName, layout).apply { setTextViewText(R.id.notification_body, text) }

    /**
     * A `.kachat` name push (an offer, a sale, a renewal reminder; `name_event`) while the app is
     * open: shown as the push service worded it, since the market came back (iOS 428a797b
     * NotificationService shows it while signed in). Its tap opens .kachat at [name].
     */
    suspend fun showNameEvent(title: String, text: String, name: String?, dedupeKey: String?) {
        if (walletManager.isLoggedOut) return
        if (!settings.notificationsEnabled.first()) return
        if (title.isBlank() && text.isBlank()) return
        if (!claimTxId(dedupeKey)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_KACHAT_NAME, name?.takeIf { it.isNotBlank() } ?: "")
            putExtra(EXTRA_OPEN_KACHAT, true)
        }
        val notificationId = "kachat_name:${dedupeKey ?: "$title|$text"}".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val soundEnabled = settings.notificationSoundEnabled.first()
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val notification = NotificationCompat.Builder(context, channelFor(soundEnabled, vibrationEnabled))
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy.inApp)
                val shown = NotificationPrivacy.applied(context, title, text, isMessage = false)
                setContentTitle(withoutBidiControls(shown.title))
                setContentText(withoutBidiControls(shown.text))
                setStyle(NotificationCompat.BigTextStyle().bigText(withoutBidiControls(shown.text)))
                if (!shown.keepsSubText) setSubText(null)
            }
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {}
    }

    /**
     * A gift or invite this account gave was opened (iOS d866f750, thread `gifts`): "alice opened your gift: 5 KAS". From its
     * push ([fromPush]), or K's own once it sees it opened, which shows only while K is open and never what the push already
     * showed (iOS `InAppBanner.post`). One per transaction ([txId]). The tap opens K.
     */
    suspend fun showGiftOpened(
        title: String, text: String, txId: String, fromPush: Boolean, opener: String? = null,
        /** What it's about: [com.kachat.app.services.covenants.GiftOpenedChatRoute.EVENT_RETURNED], `EVENT_INVITE_OPENED` or `EVENT_INVITE_RETURNED`;
         *  null for a gift opened (iOS 7d3fc478 `gift_event`, audits 2026-12-07-3 M1, 2026-12-07-4 L4). */
        event: String? = null,
    ) {
        if (walletManager.isLoggedOut) return
        if (!settings.notificationsEnabled.first()) return
        val key = txId.trim().lowercase()
        if (!fromPush && (!appForeground.value || pushArrived(key))) return
        if (!claimTxId(key)) return
        if (!fromPush && isShowing(key)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // the push's own type and thread, as a tap on one the system drew carries them (iOS b4ca4a7b, thread `gifts`)
            putExtra(EXTRA_PUSH_TYPE, TYPE_GIFT_OPENED)
            putExtra(EXTRA_THREAD_ID, THREAD_GIFTS)
            // the opening's transaction: its tap opens the opener's chat (iOS 46d49917)
            com.kachat.app.services.covenants.GiftOpenedChatRoute.txId(key)?.let {
                putExtra(com.kachat.app.services.covenants.GiftOpenedChatRoute.EXTRA_TX, it)
            }
            // and whoever opened it, from the push's outputs: their chat is found even before the opening's row is in
            // (iOS 7d3fc478, audit 2026-12-07-2 M1)
            com.kachat.app.services.covenants.GiftOpenedChatRoute.opener(opener)?.let {
                putExtra(com.kachat.app.services.covenants.GiftOpenedChatRoute.EXTRA_OPENER, it)
            }
            // a gift come home goes to Kaspa Gifts at once; an invite falls back to Chats' Invites (iOS 7d3fc478)
            event?.let { putExtra(com.kachat.app.services.covenants.GiftOpenedChatRoute.EXTRA_EVENT, it) }
        }
        val notificationId = "gift_opened:$key".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val soundEnabled = settings.notificationSoundEnabled.first()
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val notification = NotificationCompat.Builder(context, channelFor(soundEnabled, vibrationEnabled))
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy.inApp)
                val shown = NotificationPrivacy.applied(context, title, text, isMessage = false)
                setContentTitle(withoutBidiControls(shown.title))
                setContentText(withoutBidiControls(shown.text))
                setStyle(NotificationCompat.BigTextStyle().bigText(withoutBidiControls(shown.text)))
                if (!shown.keepsSubText) setSubText(null)
            }
            .addExtras(txIdExtras(key))
            .setGroup("gifts")
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {}
    }

    /**
     * Someone new asked this account for a gift through its request pot (iOS b4ca4a7b NotificationService `gift_request`,
     * thread [com.kachat.app.services.covenants.GiftRequestManager.THREAD_ID]): "Gift Request", their message or "Someone
     * new asked you for a gift." One per request ([key], its transaction). The tap opens [asker]'s chat once the pot is
     * read, else Chats (iOS bf7867f7, audit 2026-12-07 L11).
     */
    suspend fun showGiftRequest(
        title: String, text: String, key: String, asker: String? = null, txId: String? = null,
        notificationOverride: ContactNotificationMode? = null,
    ) {
        if (walletManager.isLoggedOut) return
        if (!settings.notificationsEnabled.first()) return
        if (notificationOverride == ContactNotificationMode.OFF) return
        val id = key.trim().lowercase()
        if (!claimTxId(id)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_PUSH_TYPE, TYPE_GIFT_REQUEST)
            putExtra(EXTRA_THREAD_ID, com.kachat.app.services.covenants.GiftRequestManager.THREAD_ID)
            asker?.let { putExtra(com.kachat.app.services.covenants.GiftRequestChatRoute.EXTRA_ASKER, it) }
            // the tap reads the pot until this request is in (iOS deca63f2)
            txId?.let { putExtra(com.kachat.app.services.covenants.GiftRequestChatRoute.EXTRA_TX, it) }
        }
        val notificationId = "gift_request:$id".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val soundEnabled = when (notificationOverride) {
            ContactNotificationMode.SOUND -> true
            ContactNotificationMode.NO_SOUND -> false
            else -> settings.notificationSoundEnabled.first()
        }
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val notification = NotificationCompat.Builder(context, channelFor(soundEnabled, vibrationEnabled))
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy.inApp)
                val shown = NotificationPrivacy.applied(context, title, text, isMessage = true)
                setContentTitle(withoutBidiControls(shown.title))
                setContentText(withoutBidiControls(shown.text))
                setStyle(NotificationCompat.BigTextStyle().bigText(withoutBidiControls(shown.text)))
                if (!shown.keepsSubText) setSubText(null)
            }
            .addExtras(txIdExtras(id))
            .setGroup(com.kachat.app.services.covenants.GiftRequestManager.THREAD_ID)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {}
    }

    /**
     * A send on hold that can leave now, or one nobody started here (iOS bbb15042, thread `money-rules`): the tap opens
     * Kaspa Hub > Covenants (iOS 7d3fc478, audit 2026-12-07-3 L19). Shown signed out too: the send still leaves only once K is open. [id] names it for
     * [cancelMoneyRules]; [accountName] with more than one account on the phone.
     */
    suspend fun showMoneyRules(id: String, title: String, text: String, accountName: String? = null, opensInheritance: Boolean = false) {
        if (!settings.notificationsEnabled.first()) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            // an Inheritance Vault about to end, or one that can be claimed (iOS 0c5a227d thread `inheritance`,
            // `InheritanceRoute.open()`): Inheritance Vaults themselves; the rest Wallet > Covenants
            putExtra(if (opensInheritance) EXTRA_OPEN_INHERITANCE else EXTRA_OPEN_MONEY_RULES, true)
        }
        val notificationId = id.hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context, notificationId, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val soundEnabled = settings.notificationSoundEnabled.first()
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val notification = NotificationCompat.Builder(context, channelFor(soundEnabled, vibrationEnabled))
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy.inApp)
                val shown = NotificationPrivacy.applied(context, title, text, isMessage = false)
                setContentTitle(withoutBidiControls(shown.title))
                setContentText(withoutBidiControls(shown.text))
                setStyle(NotificationCompat.BigTextStyle().bigText(withoutBidiControls(shown.text)))
                if (!shown.keepsSubText) setSubText(null)
            }
            .apply {
                if (NotificationPrivacy.current(context) != NotificationPrivacy.Preview.NOTHING) {
                    accountName?.takeIf { it.isNotBlank() }?.let { setSubText(withoutBidiControls(it)) }
                }
            }
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {}
    }

    /** Takes [showMoneyRules]' notification down: the send has left, or come back. */
    fun cancelMoneyRules(id: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(id.hashCode()) }
    }

    /** The extras that name a notification's transaction ([isShowing]). */
    private fun txIdExtras(txId: String?): android.os.Bundle =
        android.os.Bundle().apply { txId?.takeIf { it.isNotBlank() }?.let { putString(EXTRA_TX_ID, it) } }

    /**
     * Per-group opt-in notification for a new `gcomm` message — see [EXTRA_GROUP_ID]/GroupRepository.
     * Being added to a group has its own, [showGroupInvite].
     *
     * [groupId] is the notification's identity (dedupe + open-thread suppression + request code).
     * [targetGroupId] is what the TAP opens, and defaults to the same thing. A remote push whose
     * only group handle is a blinded id or a tx id (see KaChatFirebaseMessagingService's
     * `group_control` / un-ingested `group_message` fallbacks) must pass null instead: those
     * strings are not local group ids, and routing `group_chat/<blinded id>` landed the user on a
     * permanently empty thread with no title and a composer that could not send. Null routes the
     * tap to the Chats list, whose circles row is the closest destination that actually exists.
     */
    suspend fun showGroup(
        groupId: String,
        title: String,
        text: String,
        dedupeTxId: String? = null,
        targetGroupId: String? = groupId,
        /** Who wrote it, and what K calls them: the title then, with their picture, and the group's
         *  name ([title]) beside K's own (iOS bbb15042 `MessageNotification.dressed`). Null for a
         *  push that doesn't say. */
        sender: String? = null,
        senderName: String? = null,
        /** A later part of a photo or voice note: no sound, vibration or heads-up (see [show]). */
        quiet: Boolean = false,
        /** The push's own banner; else the app's, skipped when the push came already (see [show]). */
        fromPush: Boolean = false,
    ) {
        if (walletManager.isLoggedOut) return
        // whose banner it is (iOS 7612c310 `k_account`, audit 2026-12-08-6 L28)
        val account = walletManager.activeAddressFlow.value?.lowercase()
        if (isViewingGroup(groupId)) return // already looking at this group's thread, K on screen (audit C1)
        if (!settings.notificationsEnabled.first()) return
        // its push came already (iOS `InAppBanner.pushArrived`) - unless that push left it to us (P2)
        if (!fromPush && pushArrived(dedupeTxId) && !isDeferredToApp(dedupeTxId)) return
        if (!claimTxId(dedupeTxId)) return // the other delivery path (scan/sync vs push) got here first
        if (isShowing(dedupeTxId)) return // its push is in the shade already (iOS 428a797b)

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (targetGroupId != null) {
                putExtra(EXTRA_GROUP_ID, targetGroupId)
            } else {
                putExtra(EXTRA_OPEN_GROUPS, true)
            }
            account?.let { putExtra(EXTRA_ACCOUNT, it) }
        }
        // Stable per-group request code, same reasoning as the per-contact one above.
        val notificationId = "group:$groupId".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundEnabled = settings.notificationSoundEnabled.first()
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val channelId = channelFor(soundEnabled, vibrationEnabled)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy): the title is who, the
                // sub-text the group, never what it says unless Name and Message
                val shown = NotificationPrivacy.applied(context, senderName?.takeIf { it.isNotBlank() } ?: title, text, isMessage = true)
                setContentTitle(withoutBidiControls(shown.title))
                setContentText(withoutBidiControls(shown.text))
                setSubText(senderName?.takeIf { it.isNotBlank() && shown.keepsSubText }?.let { withoutBidiControls(title) })
                setLargeIcon(sender?.takeIf { shown.showsSender }?.let { senderPictures.picture(it) })
            }
            .addExtras(txIdExtras(dedupeTxId))
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(quiet || (!soundEnabled && !vibrationEnabled))
            .setOnlyAlertOnce(quiet)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()

        // built late, after a Log Out or switch: never shown for the account now signed in (L28)
        if (!bannerStillFor(account, walletManager.activeAddressFlow.value, walletManager.isLoggedOut)) return
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted — skip rather than crash.
        }
    }

    /**
     * The one notification being added to a group gets (iOS bfe9f022): "New message request - You
     * were invited to "<name>"". There is no group to open yet, so the tap lands on the Chats list
     * and opens Message Requests from there ([EXTRA_OPEN_MESSAGE_REQUESTS]). The caller decides it
     * is the first.
     */
    suspend fun showGroupInvite(inviteKey: String, groupName: String, dedupeTxId: String? = null) {
        if (walletManager.isLoggedOut) return
        if (!settings.notificationsEnabled.first()) return
        if (!claimTxId(dedupeTxId)) return // the other delivery path (scan/sync vs push) got here first
        if (!claimGroupInviteAnnouncement(inviteKey)) return // this invite has had its one banner
        // One admin can't fill the lock screen by inviting you to many groups (iOS 4f8e14bb).
        if (!claimGroupInviteBannerSlot(inviteKey.substringAfterLast(':'))) return

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_GROUPS, true)
            putExtra(EXTRA_OPEN_MESSAGE_REQUESTS, true)
        }
        val notificationId = "group_requests:$inviteKey".hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundEnabled = settings.notificationSoundEnabled.first()
        val vibrationEnabled = settings.notificationVibrationEnabled.first()
        val channelId = channelFor(soundEnabled, vibrationEnabled)
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                val shown = NotificationPrivacy.applied(
                    context, appText().getString(R.string.new_message_request),
                    appText().getString(R.string.group_invite_notification, inviteBannerGroupName(groupName)), isMessage = true,
                )
                setContentTitle(shown.title)
                setContentText(withoutBidiControls(shown.text))
            }
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .setVibrate(if (vibrationEnabled) longArrayOf(0, 250, 250, 250) else longArrayOf(0))
            .apply { if (!soundEnabled) setSound(null) }
            .build()

        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted — skip rather than crash.
        }
    }

    /** Invites that have had their one banner, per wallet. Kept across launches: the push that
     *  announces an invite may land in a later process than the poll that held it, and an invite
     *  later roots keep arriving for must not ring again (iOS NotificationService's
     *  `handled_group_invites`, which has only "already waiting" to go on). */
    private val announcedInvites by lazy { context.getSharedPreferences(PREFS_ANNOUNCED_INVITES, Context.MODE_PRIVATE) }

    private fun announcedInviteId(inviteKey: String): String =
        "${walletManager.getActiveAccount()?.address.orEmpty()}|$inviteKey"

    /** True for the first caller per invite. */
    @Synchronized
    private fun claimGroupInviteAnnouncement(inviteKey: String): Boolean {
        val id = announcedInviteId(inviteKey)
        if (announcedInvites.getBoolean(id, false)) return false
        announcedInvites.edit().putBoolean(id, true).apply()
        return true
    }

    /** When each admin last rang each wallet (iOS `group_invite_banner_admins`). */
    private val inviteBannerAdmins by lazy { context.getSharedPreferences(PREFS_INVITE_BANNER_ADMINS, Context.MODE_PRIVATE) }

    /** True the first time an admin may ring this account today. Per wallet, like the invites
     *  above, so another account on this phone still gets its own first banner. */
    @Synchronized
    private fun claimGroupInviteBannerSlot(adminSigningPub: String): Boolean {
        val wallet = walletManager.getActiveAccount()?.address ?: return true
        val entry = "${wallet.lowercase()}|$adminSigningPub"
        val rung = inviteBannerAdmins.all.mapNotNull { (key, value) -> (value as? Long)?.let { key to it } }.toMap()
        val updated = claimInviteBannerSlot(rung, entry, System.currentTimeMillis()) ?: return false
        inviteBannerAdmins.edit().clear().apply { updated.forEach { (key, value) -> putLong(key, value) } }.apply()
        return true
    }

    /** History an import walks through waits in Message Requests without a banner, then or later. */
    @Synchronized
    fun markGroupInviteAnnounced(inviteKey: String) {
        announcedInvites.edit().putBoolean(announcedInviteId(inviteKey), true).apply()
    }

    /** The invite was taken back: being invited again is news again. */
    @Synchronized
    fun forgetGroupInviteAnnouncement(inviteKey: String) {
        announcedInvites.edit().remove(announcedInviteId(inviteKey)).apply()
    }

    companion object {
        private const val PREFS_PART_BANNERS = "kachat_part_banners"
        private const val KEY_LEDGER = "voice_part_banners"
        private const val KEY_BURSTS = "part_push_bursts"
        private const val PART_BANNER_LIMIT = 50
        /** How long after one payload-less push from an owner the next still counts as the same
         *  burst - parts go out one after another, a few seconds apart (iOS ca013fc8). */
        private const val PART_BURST_WINDOW_MS = 60_000L
        private const val PREFS_ANNOUNCED_INVITES = "kachat_announced_group_invites"
        private const val PREFS_INVITE_BANNER_ADMINS = "kachat_group_invite_banner_admins"
        private const val MAX_GROUP_INVITE_NAME_LENGTH = 60
        /** How long one admin's invite banner holds off their next, and how many admins are
         *  remembered (iOS 4f8e14bb `groupInviteBannerInterval` / `groupInviteBannerAdminLimit`). */
        internal const val GROUP_INVITE_BANNER_INTERVAL_MS = 24 * 60 * 60 * 1000L
        internal const val GROUP_INVITE_BANNER_ADMIN_LIMIT = 500

        /** The group's name as an invite banner shows it: it is the inviter's, unbounded and
         *  signed by nobody who has to care (iOS 4f8e14bb). Counted in code points, so a cut can't
         *  land inside an emoji. */
        internal fun inviteBannerGroupName(name: String): String =
            if (name.codePointCount(0, name.length) > MAX_GROUP_INVITE_NAME_LENGTH) {
                name.substring(0, name.offsetByCodePoints(0, MAX_GROUP_INVITE_NAME_LENGTH)) + "…"
            } else {
                name
            }

        /** [rung] with [entry] stamped [nowMs] and the oldest past the limit gone, or null when
         *  [entry] rang within the interval. */
        internal fun claimInviteBannerSlot(rung: Map<String, Long>, entry: String, nowMs: Long): Map<String, Long>? {
            val last = rung[entry]
            if (last != null && nowMs - last < GROUP_INVITE_BANNER_INTERVAL_MS) return null
            val updated = rung + (entry to nowMs)
            val excess = updated.size - GROUP_INVITE_BANNER_ADMIN_LIMIT
            if (excess <= 0) return updated
            return updated - updated.entries.sortedBy { it.value }.take(excess).map { it.key }.toSet()
        }

        /** How old a message the app finds itself may be and still get a banner while the app is
         *  open: older is catch-up, not news (iOS 428a797b `InAppBanner.maxAgeMs`). */
        const val IN_APP_BANNER_MAX_AGE_MS = 3 * 60 * 1000L

        /** The transaction a notification this app drew is about ([isShowing]). */
        const val EXTRA_TX_ID = "kachat_tx_id"

        /** What the push service titles a Received KAS push, and how its text gives the amount
         *  (kasia-indexer `handle_funds_event`: "Funds received", "Received 1.5 KAS"). */
        private const val RECEIVED_PUSH_TITLE = "Funds received"
        private val RECEIVED_AMOUNT = Regex("""Received\s+([0-9][0-9,]*(?:\.[0-9]+)?)\s""")

        /** A banner's text without bidi embeddings, overrides and isolates (iOS 428a797b
         *  NotificationService `withoutBidiControls`): a sender's name or text can't reorder what
         *  the lock screen shows. The plain marks stay. */
        internal fun withoutBidiControls(text: String): String =
            com.kachat.app.util.KaPostsMarkdown.strippingBidiControls(text)

        const val EXTRA_CONTACT_ID = "contact_id"
        const val EXTRA_GROUP_ID = "group_id"
        /** Whose 1:1 or group banner it is, lowercased, as the push extension stamps its own (iOS 7612c310 `k_account`,
         *  audit 2026-12-08-6 L28): its tap never opens a chat under another account. */
        const val EXTRA_ACCOUNT = "k_account"

        /** A banner made for [stamped] still shows (and its tap still opens): the same account is signed in. One with no
         *  stamp (made before this) is taken as it was. */
        internal fun bannerStillFor(stamped: String?, active: String?, loggedOut: Boolean): Boolean {
            if (loggedOut) return false
            if (stamped == null) return true
            return active != null && active.equals(stamped, ignoreCase = true)
        }
        /** A `.kachat` name notification (a local renewal reminder, or a `name_event` push): its
         *  tap opens that name on .kachat. */
        const val EXTRA_KACHAT_NAME = "kachat_name"
        /** With [EXTRA_KACHAT_NAME] on a name push: .kachat opens even when the push names no
         *  name (iOS 428a797b: a tapped name push opens .kachat). */
        const val EXTRA_OPEN_KACHAT = "open_kachat"
        /** On a covenant's notification ([showMoneyRules]): Kaspa Hub > Covenants opens (iOS 52d9b709; Wallet's before). */
        const val EXTRA_OPEN_MONEY_RULES = "open_money_rules"
        const val EXTRA_OPEN_INHERITANCE = "open_inheritance"

        /** On K's own gift notifications ([showGiftOpened], [showGiftRequest]): the push's `type` and `thread_id`, the
         *  same keys a push the system drew carries, so one tap route serves both (iOS b4ca4a7b). */
        const val EXTRA_PUSH_TYPE = "type"
        const val EXTRA_THREAD_ID = "thread_id"
        const val TYPE_GIFT_OPENED = "gift_opened"
        const val TYPE_GIFT_REQUEST = "gift_request"
        /** A gift or invite opened: its tap opens Kaspa Gifts (iOS d866f750 thread `gifts`). */
        const val THREAD_GIFTS = "gifts"

        /** Set instead of [EXTRA_GROUP_ID] when the notification has no resolvable local group —
         *  the tap opens the Chats list rather than a `group_chat/<id>` route that would resolve
         *  to nothing. See [showGroup]'s `targetGroupId`. */
        const val EXTRA_OPEN_GROUPS = "open_groups"

        /** Set with [EXTRA_OPEN_GROUPS] on a group invite's notification: the Chats list opens
         *  Message Requests once it is up (iOS `pendingMessageRequestsOpen`). */
        const val EXTRA_OPEN_MESSAGE_REQUESTS = "open_message_requests"

        /** [KIND_SPENDING] / [KIND_CHATTING] — what an address-activity notification is about. */
        const val EXTRA_WALLET_ACTIVITY_KIND = "wallet_activity_kind"
        const val KIND_SPENDING = "spending"
        /** The chatting address (iOS 56b75c8): its receipt always names the address, so the tap
         *  opens its History; as a fallback it lands where a spending receipt does. */
        const val KIND_CHATTING = "chatting"
        /** A Cold Storage address (iOS 428a797b `kindKey` "cold"): it has no history here, so the
         *  tap opens Wallet. */
        const val KIND_COLD = "cold"
        /** The single own address an address-activity notification is about; its tap opens
         *  that address's History (iOS 13046ad). Absent for a receipt across several addresses. */
        const val EXTRA_WALLET_ACTIVITY_ADDRESS = "wallet_activity_address"

        // (channelId, soundEnabled, vibrationEnabled)
        private val CHANNELS = listOf(
            Triple("kachat_messages_sound_vibrate", true, true),
            Triple("kachat_messages_sound_only", true, false),
            Triple("kachat_messages_vibrate_only", false, true),
            Triple("kachat_messages_silent", false, false)
        )

        internal fun channelFor(soundEnabled: Boolean, vibrationEnabled: Boolean) =
            CHANNELS.first { it.second == soundEnabled && it.third == vibrationEnabled }.first

        /** The name system settings show for each channel (P5): the usual one keeps "Messages". */
        internal fun channelNameRes(soundEnabled: Boolean, vibrationEnabled: Boolean): Int = when {
            soundEnabled && vibrationEnabled -> R.string.messages
            soundEnabled -> R.string.notification_channel_no_vibration
            vibrationEnabled -> R.string.notification_channel_vibrate_only
            else -> R.string.notification_channel_silent
        }
    }
}

/** Whether a conversation counts as looked at (audit C1): it is the one open on screen AND K is in
 *  the foreground. A chat left open behind Home or the lock screen keeps its hold (the activity is
 *  only stopped), but nobody is looking at it: its messages must ring and stay unread. */
internal object OpenChatHold {
    fun isViewing(openId: String?, id: String, appForeground: Boolean): Boolean =
        appForeground && openId != null && openId == id
}

/** See [NotificationHelper.pushMayBeForPreviousAccount] (audit C6). */
internal object AccountPushGuard {
    /** How long after a sign-in a payment or handshake push that names no recipient is held back. */
    const val SWITCH_GRACE_MS = 30_000L

    fun mayBeForPreviousAccount(recipient: String?, activeAddress: String?, signedInAtMs: Long, nowMs: Long): Boolean {
        val named = recipient?.trim()?.takeIf { it.isNotEmpty() }
        if (named != null) return activeAddress == null || !named.equals(activeAddress.trim(), ignoreCase = true)
        return signedInAtMs > 0L && nowMs - signedInAtMs in 0 until SWITCH_GRACE_MS
    }
}

