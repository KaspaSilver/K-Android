package com.kachat.app.viewmodels

import kotlinx.coroutines.flow.flowOn
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.ConversationOwnership
import com.kachat.app.util.coalesced
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.models.BackupRetention
import com.kachat.app.models.ContactEntity
import com.kachat.app.models.Conversation
import com.kachat.app.models.MessageEntity
import com.kachat.app.models.ReactionEntity
import com.kachat.app.models.displayName
import com.kachat.app.R
import com.kachat.app.models.GroupActionProgress
import com.kachat.app.models.GroupActionStep
import com.kachat.app.repository.GroupConversation
import com.kachat.app.services.ChatHistoryExportImportService
import com.kachat.app.services.NextcloudFile
import com.kachat.app.services.NextcloudService
import com.kachat.app.services.VoiceRecorderService
import com.kachat.app.util.ImageMessage
import com.kachat.app.util.ImagePrep
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.MessageProtocol
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okio.source
import com.kachat.app.util.MessageReaction
import com.kachat.app.util.MessageReply
import com.kachat.app.util.VoiceMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import com.kachat.app.repository.isExpiredSystemMessage
import kotlinx.coroutines.flow.flow

@HiltViewModel
class ChatViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val draftStore: com.kachat.app.services.DraftStore,
    private val chatRepository: com.kachat.app.repository.ChatRepository,
    private val networkService: com.kachat.app.services.NetworkService,
    private val walletManager: com.kachat.app.services.WalletManager,
    private val settings: com.kachat.app.repository.AppSettingsRepository,
    private val walletService: com.kachat.app.services.WalletService,
    private val notificationHelper: com.kachat.app.services.NotificationHelper,
    private val chatHistoryExportImportService: ChatHistoryExportImportService,
    private val diagnosticsExportService: com.kachat.app.services.DiagnosticsExportService,
    private val voiceRecorderService: VoiceRecorderService,
    private val nextcloudService: NextcloudService,
    private val nextcloudSyncService: com.kachat.app.services.NextcloudSyncService,
    private val backupRestoreCoordinator: com.kachat.app.services.BackupRestoreCoordinator,
    private val groupRepository: com.kachat.app.repository.GroupRepository,
    private val shareShortcutsManager: com.kachat.app.services.ShareShortcutsManager,
    private val addressActivityNotifier: com.kachat.app.services.AddressActivityNotifier,
    private val onboardingGate: com.kachat.app.services.OnboardingGate,
    private val nameServices: com.kachat.app.services.NameServicesClient,
    /** Sends a chat payment and owns its retry timer (iOS `ChatService.sendPayment`). */
    private val chatPaymentSender: com.kachat.app.services.ChatPaymentSender,
    /** Reads the payment source's coins fresh and reconciled ([refreshSpendingUtxos]). */
    private val walletEngine: com.kachat.app.services.KaspaWalletEngine,
) : ViewModel() {

    // ---------------------------------------------------------------------
    // Onboarding sync hold
    // ---------------------------------------------------------------------

    /**
     * The Welcome Guide finished. The first sync already ran during it (iOS 824a30bb, owner
     * 2026-11-26: no sync hold, and no progress screen or "You're all set" after it): the app is
     * usable at once and chats and history fill in as they sync. A hold an older path left is
     * lifted.
     */
    fun finishOnboardingGuide() {
        onboardingGate.wizardDone()
        if (onboardingGate.isHeld) onboardingGate.release()
    }

    /** Lifts a hold with no wizard behind it, so the account can never be stranded unsynced. */
    fun releaseOnboardingHoldIfIdle() {
        onboardingGate.wizardDone()
        if (onboardingGate.isHeld) onboardingGate.release()
    }

    /** Own-address balance-change events (see AddressActivityNotifier.utxoActivityEvents) — the
     *  payment composer's Available pill refreshes off these when the current spending address
     *  is involved, e.g. when a rotation change lands after a private-mode send. */
    val ownAddressUtxoActivityEvents = addressActivityNotifier.utxoActivityEvents

    /** Suppresses a notification for whichever contact's thread is currently open. */
    fun enterContact(contactId: String) {
        notificationHelper.enterContact(contactId)
        claimContactComposer(contactId)
        // Opening a chat is one of the two moments the recency order the share sheet shows can
        // change — keep the direct-share conversation shortcuts current. refresh() diffs against
        // what's already published, so this is free when nothing changed.
        shareShortcutsManager.refresh(conversations.value)
        // What arrived while the app was away, straight away rather than on the poll's next
        // tick (iOS 360e5d2).
        viewModelScope.launch {
            try {
                chatRepository.syncConversationNow(contactId)
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Sync on opening chat failed", e)
            }
        }
    }

    /** Releases [enterContact]'s hold; another screen still showing this chat keeps it open. */
    fun leaveContact(contactId: String) = notificationHelper.leaveContact(contactId)

    /** Suppresses a notification for whichever group's thread is currently open, and (via
     *  `GroupRepository`'s `isViewingGroup` check) keeps it marked read in real time so a message
     *  arriving while you're actively looking at it doesn't tick the unread badge up. */
    fun setActiveGroup(groupId: String?) {
        notificationHelper.setActiveGroup(groupId)
        if (groupId != null) claimGroupComposer(groupId)
        // What arrived while the app was away, now - through the coalesced catch-up, so a
        // tapped push and this open never run two full syncs at once (iOS 360e5d2).
        if (groupId != null) {
            viewModelScope.launch {
                try {
                    groupRepository.runGroupCatchUp()
                } catch (e: Exception) {
                    Log.w("ChatViewModel", "Group catch-up on opening failed", e)
                }
            }
        }
    }

    /** [groupId]'s thread is leaving: clears the open group only if it is still that one (iOS
     *  46bde0ad `exitGroup(_:)`, audit 2026-12-01-3 C3). */
    fun leaveActiveGroup(groupId: String) = notificationHelper.leaveGroup(groupId)

    /** True only when the chatting (identity) address balance is a *confirmed* 0 KAS — never
     *  while it's still unknown/loading. `WalletService.balanceKnown` gates the balance flow's
     *  0L initial placeholder, so a cold launch can't flash the gate before the first fetch
     *  lands. Drives ChatThreadScreen's 1:1 zero-balance funding gate (dimmed composer +
     *  "fund your chatting address" card); group chats and broadcasts don't read it. */
    val chattingBalanceGateActive: StateFlow<Boolean> =
        combine(walletService.balance, walletService.balanceKnown) { balanceSompi, known ->
            known && balanceSompi == 0L
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Re-fetches the chatting-address balance backing [chattingBalanceGateActive] — fired when
     *  a 1:1 thread opens, and polled while the funding gate is showing so an
     *  external deposit dismisses the gate without leaving the screen (nothing else pushes a
     *  balance update into WalletService while the user just sits on the thread). */
    fun refreshChattingBalance() {
        viewModelScope.launch { walletService.refreshBalance() }
    }

    val kaspaExplorer: StateFlow<com.kachat.app.models.KaspaExplorer> = settings.kaspaExplorer
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), com.kachat.app.models.KaspaExplorer.default)

    fun updateKaspaExplorer(explorer: com.kachat.app.models.KaspaExplorer) {
        viewModelScope.launch { settings.setKaspaExplorer(explorer) }
    }

    /** When this contact's incoming photos start to show (ChatRepository.photosUnlockAt); null
     *  until you have both sent a message. */
    fun photosUnlockAt(contactId: String): Flow<Long?> = chatRepository.photosUnlockAt(contactId)

    /** Per-contact override for the "Incoming Notifications" picker in Chat Info — null clears back to Default. */
    /** [onResult] gets false when the write was refused: [contactId] is one of your own accounts,
     *  which is never added as a contact (iOS 5d9bb760 ChatInfoView `saveContact`, audit
     *  2026-12-01 M6), so User Info can say so. */
    fun updateContactNotificationOverride(
        contactId: String,
        override: com.kachat.app.models.ContactNotificationMode?,
        onResult: (Boolean) -> Unit = {},
    ) {
        viewModelScope.launch {
            val existing = getOrCreateContact(contactId)
            onResult(chatRepository.addContact(existing.copy(notificationOverride = override?.name)))
        }
    }

    // -------------------------------------------------------------------------
    // Chat history export/import — matches iOS's plaintext JSON archive, scoped to whichever
    // account is active. Export hands a file off to the share sheet; import always merges,
    // never wipes existing local data.
    // -------------------------------------------------------------------------

    enum class ChatHistoryOpStatus { IDLE, IN_PROGRESS, SUCCESS, FAILED }
    data class ChatHistoryOpState(val status: ChatHistoryOpStatus = ChatHistoryOpStatus.IDLE, val message: String? = null)

    private val _exportState = MutableStateFlow(ChatHistoryOpState())
    val exportState: StateFlow<ChatHistoryOpState> = _exportState.asStateFlow()

    private val _importState = MutableStateFlow(ChatHistoryOpState())
    val importState: StateFlow<ChatHistoryOpState> = _importState.asStateFlow()

    /** Builds the export file, then hands its content:// URI to [onReady] (the caller launches the share sheet — that's a UI concern, not this ViewModel's). */
    fun exportChatHistory(onReady: (Uri) -> Unit) {
        if (_exportState.value.status == ChatHistoryOpStatus.IN_PROGRESS) return
        viewModelScope.launch {
            _exportState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.IN_PROGRESS)
            try {
                // Off the main thread: building the archive serializes + AES-encrypts the entire
                // chat history (megabytes for long histories) and writes the file — viewModelScope
                // alone would run all of that on Main and freeze the UI for the duration.
                val uri = withContext(Dispatchers.IO) { chatHistoryExportImportService.exportChatHistory() }
                _exportState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.SUCCESS)
                onReady(uri)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Chat history export failed", e)
                _exportState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.FAILED, message = UserFacingError.message(e, "Export failed"))
            }
        }
    }

    private val _diagnosticsExportState = MutableStateFlow(ChatHistoryOpState())
    val diagnosticsExportState: StateFlow<ChatHistoryOpState> = _diagnosticsExportState.asStateFlow()

    /** Builds the diagnostics zip, then hands its content:// URI to [onReady] — see DiagnosticsExportService. */
    fun exportDiagnostics(onReady: (Uri) -> Unit) {
        if (_diagnosticsExportState.value.status == ChatHistoryOpStatus.IN_PROGRESS) return
        viewModelScope.launch {
            _diagnosticsExportState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.IN_PROGRESS)
            try {
                // Zip assembly is file I/O — keep it off Main (same reasoning as exportChatHistory).
                val uri = withContext(Dispatchers.IO) { diagnosticsExportService.exportDiagnostics() }
                _diagnosticsExportState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.SUCCESS)
                onReady(uri)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Diagnostics export failed", e)
                _diagnosticsExportState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.FAILED, message = UserFacingError.message(e, "Export failed"))
            }
        }
    }

    fun importChatHistory(uri: Uri) {
        if (_importState.value.status == ChatHistoryOpStatus.IN_PROGRESS) return
        viewModelScope.launch {
            _importState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.IN_PROGRESS)
            try {
                // Decrypt + full-archive Gson parse are CPU-heavy; keep them off Main. The Room
                // inserts inside are suspend and safe either way.
                val result = withContext(Dispatchers.IO) { chatHistoryExportImportService.importChatHistory(uri) }
                _importState.value = ChatHistoryOpState(
                    status = ChatHistoryOpStatus.SUCCESS,
                    message = com.kachat.app.util.tr(R.string.rel5_restored_messages, result.importedMessageCount, result.conversationCount)
                )
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Chat history import failed", e)
                _importState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.FAILED, message = UserFacingError.message(e, "Import failed"))
            }
        }
    }

    // -------------------------------------------------------------------------
    // Cloud backup — Nextcloud only. Message retention is a device-level setting (see the
    // Storage hub), and the restore coordinator owns cloud restores end to end.
    // -------------------------------------------------------------------------

    val backupRetention: StateFlow<BackupRetention> = settings.backupRetention
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), BackupRetention.FOREVER)

    /**
     * The singleton that owns cloud restores (Nextcloud) end to end — exposed so the storage
     * screens can observe its phase/progress and render the blocking full-screen modal. The
     * restore job lives on the coordinator's own scope, NOT viewModelScope: this viewmodel is
     * nav-entry scoped on the storage pages, and popping the screen must never cancel a
     * half-written import.
     */
    val restoreCoordinator: com.kachat.app.services.BackupRestoreCoordinator get() = backupRestoreCoordinator

    fun setBackupRetention(retention: BackupRetention) {
        viewModelScope.launch { settings.setBackupRetention(retention) }
    }

    // -------------------------------------------------------------------------
    // Nextcloud — the same JSON archive + merge logic as local export/import, with the user's
    // own Nextcloud server (WebDAV) as the transport. The service itself is exposed so the
    // settings section and picker composables can read account state / list folders / mint
    // share links directly; the archive-touching operations stay here.
    // -------------------------------------------------------------------------

    val nextcloud: NextcloudService get() = nextcloudService

    /** When the active wallet's archive last synced to Nextcloud automatically, null = never. */
    val nextcloudLastAutoSyncMs: StateFlow<Long?> = nextcloudSyncService.lastAutoSyncMs

    /** The Automatic Sync toggle (the pre-existing per-account auto-backup switch, upgraded).
     *  Routed through the sync service so turning it on marks the archive dirty and prompts the
     *  first sync, and turning it off drops any pending debounced upload. */
    fun setNextcloudAutoSyncEnabled(enabled: Boolean) {
        nextcloudSyncService.setAutoSyncEnabled(enabled)
    }

    private val _nextcloudConnectState = MutableStateFlow(ChatHistoryOpState())
    val nextcloudConnectState: StateFlow<ChatHistoryOpState> = _nextcloudConnectState.asStateFlow()

    fun connectNextcloud(server: String, username: String, appPassword: String) {
        if (_nextcloudConnectState.value.status == ChatHistoryOpStatus.IN_PROGRESS) return
        viewModelScope.launch {
            _nextcloudConnectState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.IN_PROGRESS)
            try {
                nextcloudService.connect(server, username, appPassword)
                _nextcloudConnectState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.SUCCESS)
                refreshNextcloudBackupInfo()
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Nextcloud connect failed", e)
                _nextcloudConnectState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.FAILED, message = UserFacingError.message(e, "Could not connect"))
            }
        }
    }

    fun disconnectNextcloud() {
        // Its sync state goes with it: a different server is a new start (iOS `disconnect`).
        walletManager.activeAddressFlow.value?.let { nextcloudSyncService.purgeStoredState(it) }
        nextcloudService.disconnect()
        _nextcloudConnectState.value = ChatHistoryOpState()
        _nextcloudBackupState.value = ChatHistoryOpState()
        _nextcloudBackupInfo.value = null
    }

    private val _nextcloudBackupState = MutableStateFlow(ChatHistoryOpState())
    val nextcloudBackupState: StateFlow<ChatHistoryOpState> = _nextcloudBackupState.asStateFlow()

    /** Mirrors [backupNow], with the user's own Nextcloud server as the destination. */
    fun nextcloudBackupNow() {
        if (_nextcloudBackupState.value.status == ChatHistoryOpStatus.IN_PROGRESS) return
        viewModelScope.launch {
            _nextcloudBackupState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.IN_PROGRESS)
            try {
                // Merge-on-upload: reads the server's copy first, so a manual backup can never undo
                // another device's newer change, and it brings those changes in here.
                nextcloudSyncService.backUpContactsNow()
                _nextcloudBackupState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.SUCCESS, message = com.kachat.app.util.tr(R.string.rel5_backed_up_just_now))
                refreshNextcloudBackupInfo()
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Nextcloud backup failed", e)
                _nextcloudBackupState.value = ChatHistoryOpState(status = ChatHistoryOpStatus.FAILED, message = UserFacingError.message(e, "Backup failed"))
            }
        }
    }

    private val _nextcloudBackupInfo = MutableStateFlow<NextcloudFile?>(null)
    val nextcloudBackupInfo: StateFlow<NextcloudFile?> = _nextcloudBackupInfo.asStateFlow()

    /** The backup file's server-side date + size for the settings "last backup" line — null means none found (or not connected). */
    fun refreshNextcloudBackupInfo() {
        viewModelScope.launch {
            _nextcloudBackupInfo.value = if (nextcloudService.isConnected) nextcloudService.fetchBackupInfo() else null
        }
    }

    // -------------------------------------------------------------------------
    // Storage — mirrors iOS's "Local storage used" readout in Settings.
    // -------------------------------------------------------------------------

    private val _localStorageSizeBytes = MutableStateFlow<Long?>(null)
    val localStorageSizeBytes: StateFlow<Long?> = _localStorageSizeBytes.asStateFlow()

    /** Room's `kachat.db` file (+ `-wal`/`-shm` sidecars in WAL mode) on local disk — free, no network. */
    fun refreshLocalStorageSize() {
        val dbFile = appContext.getDatabasePath("kachat.db")
        var total = dbFile.length()
        for (suffix in listOf("-wal", "-shm")) {
            val sidecar = java.io.File(dbFile.parentFile, dbFile.name + suffix)
            if (sidecar.exists()) total += sidecar.length()
        }
        _localStorageSizeBytes.value = total
    }

    // -------------------------------------------------------------------------
    // Danger Zone — matches iOS's three destructive settings actions exactly in scope
    // (SettingsView.swift:216-295): all three act on the currently active account only, never
    // other saved accounts on the device.
    // -------------------------------------------------------------------------

    /** Sync keeps failing right now: only a note on the wipe-and-resync sheet (iOS 76aec44f). */
    val syncTrouble: StateFlow<Boolean> = chatRepository.syncTrouble

    /** What each chat's row shows about its own fetch; a chat with no entry shows nothing. */
    val chatFetchStates: StateFlow<Map<String, com.kachat.app.repository.ChatRepository.ChatFetchState>> =
        chatRepository.chatFetchStates

    /**
     * "Wipe and Re-sync Incoming Messages" — deletes received messages (all chats when
     * [contactIds] is null, otherwise just the selected 1:1 conversations), then re-fetches
     * their history from the blockchain. The whole flow is handed to [restoreCoordinator],
     * which owns the job in its own scope and drives the same blocking progress modal as a
     * backup restore — sent messages, contacts, and the wallet's keys are untouched.
     */
    fun wipeAndResyncIncomingMessages(contactIds: List<String>?) {
        backupRestoreCoordinator.startIncomingResync(contactIds)
    }

    // Auto-created payment chats are always shown — no toggle to hide them.
    val conversations: StateFlow<List<Conversation>> = combine(
        chatRepository.getContacts(),
        chatRepository.getLatestMessages(),
        chatRepository.getUnreadCounts()
    ) { contacts, latestMessages, unreadCounts -> Triple(contacts, latestMessages, unreadCounts) }
        // Coalesced (180 ms, never held past a second): a sync files messages one by one, and
        // rebuilding the list for each one stalled scrolling while it ran (iOS ChatListView,
        // audit 2026-11-24 #27). An unchanged list isn't written back (the StateFlow compares).
        .coalesced()
        .map { (contacts, latestMessages, unreadCounts) ->
        val latestByContact = latestMessages.associateBy { it.contactId }
        val unreadByContact = unreadCounts.associateBy({ it.contactId }, { it.count })
        contacts
            .map { contact ->
                Conversation(contact, latestByContact[contact.id], unreadByContact[contact.id] ?: 0)
            }
            // The auto-seeded self-chat contact (ChatRepository.syncMessages creates one for your
            // own address on every sync so self-notes have a sweep target) only earns a chat-list
            // row once it actually holds a message. Without this, every brand-new account showed
            // one mystery conversation for its own (unrecognizable) address within seconds of
            // creation. iOS behaves this way already: it seeds the self CONTACT but only lists
            // conversations that have messages.
            .sortedByDescending { it.lastMessage?.blockTimestamp ?: 0L }
            // Your chat with yourself always sits first, empty or not: notes to self, and where
            // unknown senders land - never something to scroll for (iOS 195f228, ef4f183).
            .sortedByDescending { it.contact.id.equals(it.contact.walletAddress, ignoreCase = true) }
    // Built off the main thread, and kept alive for a few seconds after the Chats tab goes away,
    // so switching tabs and back does not tear the list down and rebuild it from the database.
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // MARK: - Message Requests (NO_HANDSHAKE_MESSAGING.md, iOS f7ca401)

    /** The active wallet's Message Requests state - accepted, private, blocked. */
    val chatRequestState: StateFlow<com.kachat.app.repository.ChatRequestState> = chatRepository.chatRequestStateFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.kachat.app.repository.ChatRequestState())

    /** Contacts whose chat is a Message Request: someone else started it and you haven't
     *  accepted (ChatRequestStore.isMessageRequest). */
    val messageRequestIds: StateFlow<Set<String>> = combine(
        chatRepository.getContacts(),
        chatRepository.getContactMessageStats(),
        chatRepository.chatRequestStateFlow(),
    ) { contacts, stats, state ->
        val statsByContact = stats.associateBy { it.contactId }
        fun rule(contact: ContactEntity, onlyLocalRows: Boolean): Boolean {
            val s = statsByContact[contact.id]
            return com.kachat.app.repository.ChatRequestStore.isMessageRequest(
                contactId = contact.id,
                contactAddedAt = contact.addedAt,
                myAddress = contact.walletAddress,
                state = state,
                firstMessageAt = s?.firstAt,
                anySent = (s?.anySent ?: 0) > 0,
                onlyLocalRows = onlyLocalRows,
            )
        }
        val byDate = contacts.filter { rule(it, onlyLocalRows = false) }.map { it.id }.toSet()
        // a chat of only K's own rows (gift requests, gift and invite notes) is a request whatever their dates (iOS
        // 7d3fc478, audit 2026-12-07-2 M2): asked of the store only for chats the dates alone don't make one
        val maybe = contacts.filter { it.id !in byDate && rule(it, onlyLocalRows = true) }
        val localOnly = maybe.groupBy { it.walletAddress }.flatMap { (wallet, list) ->
            runCatching { chatRepository.onlyLocalRowChats(list.map { it.id }, wallet) }
                .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                .getOrDefault(emptySet())
        }
        // the rest dated by what came from them, never K's own rows, which a restore files with their old dates: a request
        // followed by "did you get it?" is still a request (iOS 7d3fc478, audit 2026-12-07-3 M4). Leaving K's rows out can
        // only make a chat's start later, so only these can change.
        val rest = maybe.filter { it.id !in localOnly }
        val byOwnDate = rest.groupBy { it.walletAddress }.flatMap { (wallet, list) ->
            val local = com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, wallet)
            if (local.isEmpty()) return@flatMap emptyList<String>()
            list.filter { contact ->
                val firstOwnAt = runCatching { chatRepository.earliestNotLocalAt(contact.id, wallet, local) }
                    .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                    .getOrNull() ?: return@filter false
                val s = statsByContact[contact.id]
                com.kachat.app.repository.ChatRequestStore.isMessageRequest(
                    contactId = contact.id,
                    contactAddedAt = contact.addedAt,
                    myAddress = contact.walletAddress,
                    state = state,
                    firstMessageAt = firstOwnAt,
                    anySent = (s?.anySent ?: 0) > 0,
                )
            }.map { it.id }
        }
        byDate + localOnly + byOwnDate
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** The chat list: not blocked, and not a Message Request (those sit behind the list's
     *  Message Requests row). */
    val chatListConversations: StateFlow<List<Conversation>> = combine(
        conversations, messageRequestIds, chatRequestState,
    ) { all, requests, state ->
        all.filter { it.contact.id !in requests && it.contact.id.lowercase() !in state.blocked }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Unread messages across the chats the Chats list shows - not Message Requests or blocked
     *  chats: an unaccepted sender must not be able to keep ringing the badge (iOS 64d63846
     *  `chatListUnreadCount`). The Chats dock tab's count. */
    val chatListUnreadCount: StateFlow<Int> = chatListConversations.map { list -> list.sumOf { it.unreadCount.coerceAtLeast(0) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /**
     * Every bot that can be messaged on this network, always, with its chat when there is one
     * (iOS 709ab132 `botEntries`): the bots' rows in the Chats list (one list since iOS db9dc228). A
     * bot is its own row, never one of the chats.
     */
    val botEntries: StateFlow<List<BotEntry>> = conversations.map { all ->
        com.kachat.app.models.KaChatBot.available.map { bot ->
            val key = bot.address.lowercase()
            BotEntry(bot, all.firstOrNull { it.contact.id.lowercase() == key })
        }
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000),
        com.kachat.app.models.KaChatBot.available.map { BotEntry(it, null) },
    )

    /** One bot in the Chats list, with its chat when there is one (iOS `BotEntry`). */
    data class BotEntry(val bot: com.kachat.app.models.KaChatBot, val conversation: Conversation?)

    /** Opens (or starts) the chat with [bot] - accepted, named [name] - then [onReady] with its
     *  address, for the caller to navigate to (iOS `KaChatBot.startChat`). */
    fun openBotChat(bot: com.kachat.app.models.KaChatBot, name: String, onReady: (String) -> Unit) {
        if (bot.unavailableReasonRes != null) return
        viewModelScope.launch {
            if (chatRepository.openBotChat(bot.address, name)) onReady(bot.address)
        }
    }

    // MARK: - Payment requests (iOS c6851d6, 6594936)

    /**
     * A request to someone's chatting address is paid as a chat payment, so it needs their
     * contact: the existing one, else one added automatically (iOS `addContact(isAutoAdded:
     * true)`). False when there can't be one (one of your own accounts) - the request is then
     * paid as a plain send.
     */
    suspend fun ensurePaymentRequestContact(address: String): Boolean {
        if (chatRepository.getContact(address) != null) return true
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull() ?: return false
        return runCatching {
            chatRepository.addContact(ContactEntity(id = address, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null))
        }.getOrDefault(false)
    }

    /** Message Requests, newest first, without the ones Who Can Message You? hides (iOS
     *  `messageRequests`): with Only Users with a Username, a sender with no known .kachat name
     *  waits unseen (not deleted) until a name lands or Anyone is chosen again. */
    val messageRequests: StateFlow<List<Conversation>> = combine(
        conversations,
        messageRequestIds,
        com.kachat.app.services.WhoCanMessage.flow(appContext),
        com.kachat.app.services.kachatnames.KachatNamesRegistry.identityRevision,
        // a request ignored or gifted changes which are shown (iOS 7d3fc478, audit 2026-12-07-3 L9)
        chatRepository.giftRequestChanges(),
    ) { all, requests, choice, _, _ ->
        val who = choice ?: com.kachat.app.services.WhoCanMessage.ANYONE
        all.filter { convo ->
            convo.contact.id in requests && (!com.kachat.app.services.WhoCanMessage.hidesRequest(
                who,
                if (who == com.kachat.app.services.WhoCanMessage.USERNAMES) {
                    com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(convo.contact.id)?.label
                } else null,
            ) ||
                // a gift request through your referral link: shown whatever this says (iOS 65001a63 `isHiddenRequest`)
                chatRepository.isGiftRequestChat(convo.contact.id))
        }.sortedByDescending { it.lastMessage?.blockTimestamp ?: 0L }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Accept: the chat joins the chat list. Nothing is sent on chain. */
    /** The chat holding the row [txId], null for none (iOS 46d49917). */
    suspend fun chatHoldingRow(txId: String): String? = chatRepository.chatHoldingRow(txId)

    /** A reply's original from the store, when it isn't in the loaded window (iOS 1c54aa68 `loadStoredOriginal`). */
    suspend fun storedReplyOriginal(replyToId: String, contactId: String): MessageEntity? =
        chatRepository.storedReplyOriginal(replyToId, contactId)

    /** Whoever opened a gift or invite: their chat once its row is in (iOS 7d3fc478, audit 2026-12-07-2 M1). */
    suspend fun giftOpenersChat(txId: String?, opener: String?): com.kachat.app.repository.ChatRepository.OpenersChat =
        chatRepository.giftOpenersChat(txId, opener)

    fun acceptChat(contactId: String) {
        viewModelScope.launch { chatRepository.acceptChat(contactId) }
    }

    /** Reject: deleted from this device, and the address blocked until you write to them. */
    fun rejectChat(contactId: String) {
        viewModelScope.launch { chatRepository.rejectChat(contactId) }
    }

    /** Starting a chat - Private or not - accepts it; Private also never tags it. */
    fun startChat(contactId: String, isPrivate: Boolean) {
        viewModelScope.launch {
            if (isPrivate) chatRepository.setPrivateChat(contactId, true) else chatRepository.acceptChat(contactId)
        }
    }

    /** Whether the indexer files first-contact messages - if not, the handshake banner and
     *  "Send Handshake" stay as the way to reach a stranger. */
    private val _inboxSupported = MutableStateFlow(false)
    val inboxSupported: StateFlow<Boolean> = _inboxSupported.asStateFlow()

    fun refreshInboxSupport() {
        viewModelScope.launch { _inboxSupported.value = chatRepository.inboxSupported() }
    }

    /**
     * address -> cached KNS avatar URL, for group chat's per-sender avatars - group members are
     * always saved contacts (created automatically when added to a group), so this reuses the
     * same [com.kachat.app.models.ContactEntity.knsAvatarUrl] caching 1:1 chat avatars already
     * rely on, rather than broadcast's separate anonymous-sender KNS lookup path.
     */
    val contactAvatarsByAddress: StateFlow<Map<String, String?>> = chatRepository.getContacts()
        .map { contacts -> contacts.associateBy({ it.id }, { it.knsAvatarUrl }) }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** Contacts you have accepted (an active conversation) - whose links in a group may load
     *  their preview without a tap, the same rule as a 1:1 chat (iOS 680cff3). */
    val acceptedContactAddresses: StateFlow<Set<String>> = chatRepository.getContacts()
        .map { contacts -> contacts.filter { it.conversationStatus == "active" }.map { it.id }.toSet() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    /** address -> live contact alias (KNS-resolved name or custom nickname), for group chat's sender labels - see [contactAvatarsByAddress]. */
    val contactAliasesByAddress: StateFlow<Map<String, String>> = chatRepository.getContacts()
        .map { contacts -> contacts.mapNotNull { c -> c.alias?.takeIf { it.isNotBlank() }?.let { c.id to it } }.toMap() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** contactId -> that conversation's newest reaction, for the chat list's "Reacted to your/
     *  their message" preview when it's more recent than the last real message - a separate flow
     *  (not folded into [Conversation]) since reactions never become messages, mirroring how
     *  [contactAvatarsByAddress]/[contactAliasesByAddress] are already kept alongside
     *  [conversations] rather than inside it. */
    val latestReactionByContact: StateFlow<Map<String, com.kachat.app.services.database.LatestReactionRow>> =
        chatRepository.getLatestReactions()
            .map { rows -> rows.associateBy { it.contactId } }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** Group sibling of [latestReactionByContact]: groupId -> that group's newest reaction, for
     *  the Group Chats tab's "Alice reacted to a message" card preview when it's more recent than
     *  the last real message. */
    val latestReactionByGroup: StateFlow<Map<String, com.kachat.app.services.database.LatestGroupReactionRow>> =
        groupRepository.getLatestGroupReactions()
            .map { rows -> rows.associateBy { it.groupId } }
            .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    fun markAsRead(contactId: String) {
        viewModelScope.launch { chatRepository.markAsRead(contactId) }
    }

    fun markAsUnread(contactId: String) {
        viewModelScope.launch { chatRepository.markAsUnread(contactId) }
    }

    /** Chat-list multi-select bulk actions. */
    fun markContactsAsRead(contactIds: Collection<String>) {
        viewModelScope.launch { contactIds.forEach { chatRepository.markAsRead(it) } }
    }

    fun markContactsAsUnread(contactIds: Collection<String>) {
        viewModelScope.launch { contactIds.forEach { chatRepository.markAsUnread(it) } }
    }

    /** Permanently deletes the chat (contact + all local messages) — see ChatRepository.deleteChat. */
    fun deleteChat(contactId: String) {
        viewModelScope.launch { chatRepository.deleteChat(contactId) }
    }

    /** Multi-select bulk delete — mirrors markContactsAsRead/markContactsAsUnread's Collection shape. */
    fun deleteChats(contactIds: Collection<String>) {
        // deleteChat itself skips your own chat, even when it was part of a Select All.
        viewModelScope.launch { contactIds.forEach { chatRepository.deleteChat(it) } }
    }

    /** Deletes individual messages from this device only - local-only, never on-chain (the
     *  recipient still has their own copy, and the underlying transaction is still permanently on
     *  the blockchain). Used by ChatThreadScreen's message multi-select "Delete". */
    fun deleteMessages(messageIds: Collection<String>) {
        // Remembered, so a sync or the open chat's poll doesn't bring them back (iOS d7c56280).
        viewModelScope.launch {
            chatRepository.deleteMessagesOnThisDevice(messageIds)
            // Past the newest window they sat in the older pages, on screen until the chat was left
            // (audit 2026-12-07 M2).
            dropFromOlderPages(messageIds)
        }
    }

    /**
     * Contacts whose Accept is currently building/submitting, and the last failure per contact.
     *
     * Accepting is an ON-CHAIN transaction and it can fail - most often on a brand new account
     * where the 0.2 KAS the handshake itself delivered has not been seen as a spendable UTXO yet.
     * This used to catch every exception into a log line and change nothing on screen, so a
     * failure was indistinguishable from a dead button: the reported "I click accept and nothing
     * happens". Decline is local-only, which is why it always appeared to work.
     */
    private val _handshakeAcceptInFlight = MutableStateFlow<Set<String>>(emptySet())
    val handshakeAcceptInFlight: StateFlow<Set<String>> = _handshakeAcceptInFlight.asStateFlow()

    private val _handshakeAcceptError = MutableStateFlow<Map<String, String>>(emptyMap())
    val handshakeAcceptError: StateFlow<Map<String, String>> = _handshakeAcceptError.asStateFlow()

    fun clearHandshakeAcceptError(contactId: String) {
        _handshakeAcceptError.value = _handshakeAcceptError.value - contactId
    }

    /**
     * iOS ChatDetailView's "Failed to Send" alert, per chat: why a send, an edit, a retry, a
     * handshake or a photo/voice/video send failed. Kept here, not in the screen, because the
     * send finishes in the background and the reason must still be waiting when it does.
     */
    private val _sendFailureAlert = MutableStateFlow<Map<String, String>>(emptyMap())
    val sendFailureAlert: StateFlow<Map<String, String>> = _sendFailureAlert.asStateFlow()

    fun reportSendFailure(contactId: String, message: String) {
        _sendFailureAlert.value = _sendFailureAlert.value + (contactId to message)
    }

    fun clearSendFailure(contactId: String) {
        _sendFailureAlert.value = _sendFailureAlert.value - contactId
    }

    /** The reporter a 1:1 send path hands its failure to - the chat's "Failed to Send" alert. */
    private fun sendFailureAlert(contactId: String): (String) -> Unit = { reportSendFailure(contactId, it) }

    /** Sends a real reciprocal handshake and activates the conversation. */
    fun acceptHandshake(contactId: String) {
        if (contactId in _handshakeAcceptInFlight.value) return
        viewModelScope.launch {
            _handshakeAcceptInFlight.value = _handshakeAcceptInFlight.value + contactId
            _handshakeAcceptError.value = _handshakeAcceptError.value - contactId
            try {
                // The KAS that arrived WITH the handshake is what pays for the reply, and on a
                // fresh account it landed seconds ago - refresh before building so the send is
                // not rejected over a UTXO set the app simply had not caught up with.
                runCatching { walletService.refreshBalance() }
                walletService.acceptHandshake(contactId)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error accepting handshake", e)
                _handshakeAcceptError.value = _handshakeAcceptError.value +
                    (contactId to (e.message?.takeIf { it.isNotBlank() } ?: "Could not accept. Try again."))
            } finally {
                _handshakeAcceptInFlight.value = _handshakeAcceptInFlight.value - contactId
            }
        }
    }

    private val _handshakeSendInFlight = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Contact addresses with an outbound handshake currently being built/submitted. Lets every
     * entry point into [sendHandshake] (the composer menu's "Send Handshake" row and the new-chat
     * banner's button) show progress and refuse a double-tap without either of them owning the
     * send itself — the transaction still goes out through the one path below.
     */
    val handshakeSendInFlight: StateFlow<Set<String>> = _handshakeSendInFlight.asStateFlow()

    /** Manually starts a conversation by sending an initial handshake — the hand icon in a fresh chat. */
    fun sendHandshake(contactId: String) {
        if (contactId in _handshakeSendInFlight.value) return
        viewModelScope.launch {
            _handshakeSendInFlight.value = _handshakeSendInFlight.value + contactId
            try {
                walletService.sendHandshakeToNewContact(contactId)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error sending handshake", e)
                reportSendFailure(contactId, UserFacingError.message(e, "Failed to send"))
            } finally {
                _handshakeSendInFlight.value = _handshakeSendInFlight.value - contactId
            }
        }
    }

    /**
     * Makes sure a contact row exists for [contactId] before opening their thread - a broadcast
     * sender or a group member viewed through User Info may never have been one. A deliberate
     * add, as iOS ChatInfoView's openChatWithContact (`addContact` without isAutoAdded): it also
     * undoes an earlier deletion of that chat. Nothing changes when the contact already exists.
     */
    fun ensureContactExists(contactId: String) {
        viewModelScope.launch {
            if (chatRepository.getContact(contactId) != null) return@launch
            // A deliberate add is of the network the app runs on (see addContact).
            if (!com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(contactId.trim())) return@launch
            chatRepository.addContact(getOrCreateContact(contactId), deliberate = true)
        }
    }

    /** A saved contact (a chat here): a `?chat=1` profile link may open their chat straight away.
     *  A stranger's link opens User Info and saves nothing, since a saved contact's first message
     *  rings as an ordinary chat, skipping Message Requests and Who Can Message You? (iOS audit
     *  2026-11-24 #20 `isKnownChatPartner`). */
    suspend fun isKnownChatPartner(address: String): Boolean =
        runCatching { chatRepository.getContact(address) != null }.getOrDefault(false)

    /** A profile link's person: their contact, auto-added when there is none yet, so the name and
     *  settings saved on User Info - or the chat a `chat=1` link opens - stick (iOS 81df734). */
    fun openProfile(address: String, onReady: (String) -> Unit) {
        viewModelScope.launch {
            if (chatRepository.getContact(address) == null) {
                chatRepository.addContact(
                    ContactEntity(id = address, walletAddress = walletManager.getAddress(), alias = null, knsName = null, publicKeyHex = null)
                )
            }
            onReady(address)
        }
    }

    private suspend fun getOrCreateContact(contactId: String): ContactEntity {
        return chatRepository.getContact(contactId) ?: ContactEntity(
            id = contactId,
            walletAddress = walletManager.getAddress(),
            alias = null,
            knsName = null,
            publicKeyHex = null
        )
    }

    /** [onResult] as in [updateContactNotificationOverride]: false when refused (your own account). */
    fun updateContactName(contactId: String, newName: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val existing = getOrCreateContact(contactId)
            val updated = existing.copy(alias = if (newName.isBlank()) null else newName)
            onResult(chatRepository.addContact(updated))
        }
    }

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    /**
     * Pull-to-refresh on the Chats list: the 1:1 fetch, as iOS's `.refreshable` awaits
     * `fetchNewMessages()`. Group chats refresh on their own tab ([refreshGroups], iOS a53d343).
     * The balance refreshes alongside without holding the wheel.
     *
     * The wheel stops after [REFRESH_SPINNER_CAP_MS] whatever happens: the fetch keeps going and
     * its rows still land, but a slow node or indexer cannot pin the control on screen.
     */
    fun refreshChats() {
        if (_isRefreshing.value) return
        viewModelScope.launch {
            _isRefreshing.value = true
            val fetch = launch {
                try {
                    chatRepository.syncMessages()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error refreshing chats", e)
                }
            }
            launch { runCatching { walletService.refreshBalance() } }
            kotlinx.coroutines.withTimeoutOrNull(REFRESH_SPINNER_CAP_MS) { fetch.join() }
            _isRefreshing.value = false
        }
    }

    private val _isRefreshingGroups = MutableStateFlow(false)
    val isRefreshingGroups: StateFlow<Boolean> = _isRefreshingGroups.asStateFlow()

    /**
     * Pull-to-refresh on Group Chats: the group catch-up, as iOS's `.refreshable` awaits
     * `performCatchUpSync()` (a53d343). It goes through runGroupCatchUp, so repeated pulls queue
     * rather than pile up full syncs side by side, and group invites (gctl_root) surface on a pull
     * instead of only via the 15-min SyncWorker or the live delivery. The wheel stops after
     * [REFRESH_SPINNER_CAP_MS]: the group sync is every member of every group, up to 40 pages each.
     */
    fun refreshGroups() {
        if (_isRefreshingGroups.value) return
        viewModelScope.launch {
            _isRefreshingGroups.value = true
            val groups = launch {
                try {
                    groupRepository.runGroupCatchUp()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ChatViewModel", "Group catch-up after a pull failed", e)
                }
            }
            launch { runCatching { walletService.refreshBalance() } }
            kotlinx.coroutines.withTimeoutOrNull(REFRESH_SPINNER_CAP_MS) { groups.join() }
            _isRefreshingGroups.value = false
        }
    }

    // Messages/photos/voice notes are identity-address self-stashes; "Pay in Kaspa" sources
    // from the spending address instead (see WalletManager's spending-address doc comment) —
    // kept as two separate UTXO sets so the live fee preview below prices each correctly rather
    // than one silently reusing the other's (possibly empty, possibly wrong-balance) UTXOs.
    private val _currentUtxos = MutableStateFlow<List<com.kachat.app.services.UtxoEntry>>(emptyList())
    private val _spendingUtxos = MutableStateFlow<List<com.kachat.app.services.UtxoEntry>>(emptyList())

    private val _paymentAmount = MutableStateFlow("")
    val paymentAmount: StateFlow<String> = _paymentAmount.asStateFlow()

    /** The Send KAS sheet's memo (iOS 8d208b2): rides encrypted in the payment's `kchat:1:pay:`
     *  payload, so the fee preview below prices it in. Empty outside the sheet. */
    private val _paymentNote = MutableStateFlow("")

    /** The Send KAS sheet's coin control: the payment spends exactly these coins of its source
     *  address; null = automatic (iOS 62c2773). The fee preview prices this set. */
    private val _paymentManualUtxos = MutableStateFlow<List<com.kachat.app.services.UtxoEntry>?>(null)

    fun setPaymentManualUtxos(utxos: List<com.kachat.app.services.UtxoEntry>?) {
        _paymentManualUtxos.value = utxos?.takeIf { it.isNotEmpty() }
    }

    private val _messageText = MutableStateFlow("")
    val messageText: StateFlow<String> = _messageText.asStateFlow()

    // Sompi per mass-gram: the network minimum, what every send pays (iOS KaspaFeePolicy).
    private val _networkFeeRate = MutableStateFlow(com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM.toDouble())
    val networkFeeRate: StateFlow<Double> = _networkFeeRate.asStateFlow()

    // User-adjustable override for a busy fee market — set via the composer's clickable fee pill.
    // Applies to whatever's sent next (message/photo/voice/payment) and clears itself afterward so
    // a stale manual bump doesn't silently carry over to an unrelated later send.
    private val _feeRateOverride = MutableStateFlow<Long?>(null)
    val feeRateOverride: StateFlow<Long?> = _feeRateOverride.asStateFlow()
    /** The thread whose fee pill set [_feeRateOverride] ([ConversationOwnership] key): only a send
     *  there spends it, and opening another thread drops it. */
    private var feeRateOverrideOwner: String? = null

    fun setFeeRateOverride(rate: Long?, conversation: String? = null) {
        feeRateOverrideOwner = if (rate == null) null else conversation
        _feeRateOverride.value = rate
    }

    /** The custom fee a text send in [conversation] pays, used up by it; another thread's stays. */
    private fun takeFeeRateOverride(conversation: String): Long? {
        val rate = ConversationOwnership.ownedBy(_feeRateOverride.value, feeRateOverrideOwner, conversation) ?: return null
        setFeeRateOverride(null)
        return rate
    }

    // The 1:1 composer's staged photo belongs to the chat it was staged in (null: staged outside
    // a thread, e.g. by the share sheet, which then opens its chat). The group composer's belongs
    // to the group thread on screen when it was staged.
    private var pendingPhotoContactId: String? = null
    private var groupPendingPhotoGroupId: String? = null
    private var shownGroupId: String? = null

    /** The 1:1 reply/edit and the staged photo, when they were set in [contactId]'s chat. */
    private fun replyFor(contactId: String): MessageEntity? = _replyingTo.value?.takeIf { it.contactId == contactId }

    /** For the message the composer is sending: the next one is no reply, however soon it follows
     *  (iOS 7d1617b9 `takeReply(in:)`, audit 2026-12-04 H1). Nothing but a composer takes one. */
    private fun takeReply(contactId: String): MessageEntity? {
        val reply = replyFor(contactId) ?: return null
        _replyingTo.value = null
        return reply
    }

    /** [takeReply] for the group [groupId]. */
    private fun takeGroupReply(groupId: String): com.kachat.app.repository.GroupMessage? {
        val reply = _groupReplyingTo.value?.takeIf { it.groupId == groupId } ?: return null
        _groupReplyingTo.value = null
        return reply
    }

    /** The account a send starts in. Making a photo smaller or an upload can outlast it, and nothing
     *  one account was sending goes out from another (iOS 7d1617b9 `owner:`, audit 2026-12-04 M9). */
    private fun sendingAccount(): String? = runCatching { walletManager.getAddress() }.getOrNull()
    private fun ownsPendingPhoto(contactId: String): Boolean =
        ConversationOwnership.belongsTo(pendingPhotoContactId?.let(ConversationOwnership::contact), ConversationOwnership.contact(contactId))

    /**
     * Opening [contactId]'s chat: the one-slot composer state another chat left (its reply, edit,
     * staged photo) and another thread's custom fee are dropped, so this chat neither shows, prices
     * nor sends them. What was staged in this chat stays.
     */
    private fun claimContactComposer(contactId: String) {
        val key = ConversationOwnership.contact(contactId)
        if (!ConversationOwnership.belongsTo(feeRateOverrideOwner, key)) setFeeRateOverride(null)
        if (_replyingTo.value.let { it != null && it.contactId != contactId }) _replyingTo.value = null
        if (_editingMessage.value.let { it != null && it.contactId != contactId }) _editingMessage.value = null
        if (_pendingPhotoUri.value != null && !ownsPendingPhoto(contactId)) cancelPendingPhoto()
    }

    /** [claimContactComposer] for the group thread [groupId]. */
    private fun claimGroupComposer(groupId: String) {
        shownGroupId = groupId
        if (!ConversationOwnership.belongsTo(feeRateOverrideOwner, ConversationOwnership.group(groupId))) setFeeRateOverride(null)
        if (_groupReplyingTo.value.let { it != null && it.groupId != groupId }) _groupReplyingTo.value = null
        if (_groupEditingMessage.value.let { it != null && it.groupId != groupId }) _groupEditingMessage.value = null
        if (_groupPendingPhotoUri.value != null && groupPendingPhotoGroupId != groupId) cancelGroupPendingPhoto()
    }

    /** The 1:1 thread with [contactId] was left for good (popped, not just covered by a screen on
     *  top of it): what was staged in it goes with it. */
    fun clearContactComposer(contactId: String) {
        if (_replyingTo.value?.contactId == contactId) _replyingTo.value = null
        if (_editingMessage.value?.contactId == contactId) _editingMessage.value = null
        if (_pendingPhotoUri.value != null && ownsPendingPhoto(contactId)) cancelPendingPhoto()
        if (feeRateOverrideOwner == ConversationOwnership.contact(contactId)) setFeeRateOverride(null)
        // its kUSDT card goes with it, as the iPhone's chat screen takes it along (iOS 7d3fc478)
        _stagedTokens.update { it - contactId.lowercase() }
        // a gift link still held for it goes after its draft (iOS 7d3fc478)
        pendingGiftLink?.let { (chat, url) ->
            if (chat == contactId) {
                pendingGiftLink = null
                appendToDraft(chat, url)
            }
        }
    }

    /** kUSDT built in a 1:1 chat's Send > kUSDT, waiting in that chat's composer as a card; the
     *  Send arrow sends it (iOS 7d3fc478 `stagedToken`, owner 2026-12-08). One per chat, by its
     *  address lowercased: staging in one chat never replaces another's, a lost answer's above all
     *  (iOS 7612c310 `stagedTokens`, audit 2026-12-08-6 L2). */
    private val _stagedTokens = MutableStateFlow<Map<String, com.kachat.app.util.StagedTokenSend>>(emptyMap())
    val stagedTokens: StateFlow<Map<String, com.kachat.app.util.StagedTokenSend>> = _stagedTokens.asStateFlow()

    /** [staged] in its chat's place; false (nothing staged) when that chat's card waits to be
     *  resent (its answer was lost). */
    fun stageToken(staged: com.kachat.app.util.StagedTokenSend): Boolean {
        var placed = false
        _stagedTokens.update { all ->
            com.kachat.app.util.ChatStaging.staging(all, staged)?.also { placed = true } ?: all.also { placed = false }
        }
        return placed
    }

    /** Changes the staged kUSDT that is still the transaction [txid] (a newer card is never
     *  touched by an older send's answer); a null change takes it away. */
    fun updateStagedToken(txid: String, change: (com.kachat.app.util.StagedTokenSend) -> com.kachat.app.util.StagedTokenSend?) {
        _stagedTokens.update { com.kachat.app.util.ChatStaging.updating(it, txid, change) }
    }

    /** The card's X, or [txid] sent: that staged kUSDT goes. */
    fun clearStagedToken(txid: String) {
        updateStagedToken(txid) { null }
    }

    /** The composer's text is a staged payment's memo, not a message: it isn't saved as the chat's
     *  draft while so (iOS 7d3fc478, audit 2026-12-08 M9). */
    @Volatile
    var composerTextIsMemo = false

    /** [clearContactComposer] for the group thread [groupId]. */
    fun clearGroupComposer(groupId: String) {
        if (shownGroupId == groupId) shownGroupId = null
        if (_groupReplyingTo.value?.groupId == groupId) _groupReplyingTo.value = null
        if (_groupEditingMessage.value?.groupId == groupId) _groupEditingMessage.value = null
        if (_groupPendingPhotoUri.value != null && groupPendingPhotoGroupId == groupId) cancelGroupPendingPhoto()
        if (feeRateOverrideOwner == ConversationOwnership.group(groupId)) setFeeRateOverride(null)
    }

    /** Another account: nothing staged in the last one's threads carries over. */
    private fun clearAllComposerState() {
        _replyingTo.value = null
        _editingMessage.value = null
        _groupReplyingTo.value = null
        _groupEditingMessage.value = null
        if (_pendingPhotoUri.value != null) cancelPendingPhoto()
        if (_groupPendingPhotoUri.value != null) cancelGroupPendingPhoto()
        setFeeRateOverride(null)
        // the last account's kUSDT cards (iOS 7d3fc478)
        _stagedTokens.value = emptyMap()
    }

    /** Recording, then "Encoding…", then "Audio ready" with a preview until Send or the trash
     *  (iOS ca013fc8, [VoiceNoteComposer]). */
    enum class VoiceRecordingStatus { IDLE, RECORDING, ENCODING, READY }
    data class VoiceRecordingState(
        val status: VoiceRecordingStatus = VoiceRecordingStatus.IDLE,
        val elapsedMs: Long = 0L,
        /** The note's length limit: 2:50 / 1:50 on chain, 5:00 via Nextcloud - the ring fills to it. */
        val maxMs: Long = 0L,
        val viaNextcloud: Boolean = false,
        /** A ready note's preview: playing, where it is, and how long the note is. */
        val previewPlaying: Boolean = false,
        val previewPositionMs: Long = 0L,
        val previewDurationMs: Long = 0L,
        /** A ready on-chain note's part sizes (WebM bytes), for its exact fee. */
        val readyPartSizes: List<Int>? = null,
        /** A call or another app took the microphone: "Recording stopped" (iOS f5def5c8 L11; groups and rooms). */
        val interrupted: Boolean = false,
        /** A "via Nextcloud" note uploading while it stays in the composer (iOS 1c54aa68 `isUploadingVoice`). */
        val uploading: Boolean = false,
        /** Its upload failed: the error, with Retry Upload and "Send the first 0:14 on chain" (iOS 1c54aa68,
         *  audit 2026-12-10-5 M10). */
        val uploadFailure: String? = null,
        /** How much of a "via Nextcloud" note that on-chain choice sends. */
        val onChainPartMs: Long = 0L,
    ) {
        /** Anything is staged in the voice row: recording, encoding or ready. */
        val isActive: Boolean get() = status != VoiceRecordingStatus.IDLE
    }

    private val _voiceRecordingState = MutableStateFlow(VoiceRecordingState())
    val voiceRecordingState: StateFlow<VoiceRecordingState> = _voiceRecordingState.asStateFlow()

    private val _pendingPhotoUri = MutableStateFlow<Uri?>(null)
    /** A picked-but-not-yet-sent chat photo, staged for preview (thumbnail + fee) before the user confirms send. */
    val pendingPhotoUri: StateFlow<Uri?> = _pendingPhotoUri.asStateFlow()

    /** The pending photo when it is an animation going on chain (a GIF, or an animated WebP, PNG
     *  or HEIF sequence, [com.kachat.app.util.GifPrep.isAnimated]): its tiers are GIFs, not JPEGs,
     *  and it goes as `image/gif` (iOS d7c56280 `pendingPhotoIsGIF`). Via Nextcloud it uploads as
     *  it is. Only counts while it is still the pending photo. */
    private val _pendingGifUri = MutableStateFlow<Uri?>(null)
    val pendingPhotoIsGif: StateFlow<Boolean> = combine(_pendingPhotoUri, _pendingGifUri) { photo, gif -> photo != null && photo == gif }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val isPendingPhotoGif: Boolean get() = _pendingPhotoUri.value.let { it != null && it == _pendingGifUri.value }

    /**
     * The photo or voice note being composed was sent "via Nextcloud" from the "+" sheet's
     * second step (ComposerMediaRouteSheet). Everything else - the on-chain choice, a camera shot
     * or library pick with no server connected, a shared photo - goes on chain. This replaced the
     * "Send Media via Nextcloud" setting (iOS 8b13460): the route is chosen per send now. Cleared
     * when the attachment is sent or discarded. StateFlows, so the live fee preview prices the
     * ~100-byte share link while one is staged.
     */
    private val _nextcloudPhotoRequested = MutableStateFlow(false)
    private val _nextcloudVoiceRequested = MutableStateFlow(false)
    private val _groupNextcloudPhotoRequested = MutableStateFlow(false)
    private val _groupNextcloudVoiceRequested = MutableStateFlow(false)

    /** Via Nextcloud only while the server is still connected - a disconnect in between sends
     *  on chain, as iOS's `photoViaNextcloud` / `voiceViaNextcloud` do. */
    private val photoViaNextcloud: Boolean get() = _nextcloudPhotoRequested.value && nextcloudService.isConnected
    private val voiceViaNextcloud: Boolean get() = _nextcloudVoiceRequested.value && nextcloudService.isConnected
    val groupPhotoViaNextcloud: Boolean get() = _groupNextcloudPhotoRequested.value && nextcloudService.isConnected
    val groupVoiceViaNextcloud: Boolean get() = _groupNextcloudVoiceRequested.value && nextcloudService.isConnected

    /**
     * A photo or video picked "via Nextcloud", waiting in the composer (iOS 7abc06e
     * `NextcloudStagedMedia`). Its upload starts the moment it is staged, not when send is tapped,
     * and the send button spins until the share link is back - then a tap sends the link. Shared
     * by 1:1 and group chats.
     */
    data class NextcloudStagedMedia(val id: Long, val isVideo: Boolean, val phase: Phase) {
        sealed interface Phase {
            data object Uploading : Phase
            data class Ready(val url: String) : Phase
            /** Photos only: send then puts the photo on chain. A video that fails is dropped
             *  from the composer instead, since no on-chain path fits one. */
            data object Failed : Phase
        }

        val isUploading: Boolean get() = phase == Phase.Uploading
    }

    /** One composer's staged Nextcloud upload ([NextcloudStagedMedia]), with the composer's own
     *  pending media and route state, which a failed video upload clears. */
    private inner class NextcloudStager(
        private val pendingUri: MutableStateFlow<Uri?>,
        private val requested: MutableStateFlow<Boolean>,
        /** 1:1 stores the sender's card from what it uploaded (iOS `seedNextcloudPreview`); a group's bubble looks it up. */
        private val seedsPreview: Boolean,
    ) {
        val staged = MutableStateFlow<NextcloudStagedMedia?>(null)
        private var job: kotlinx.coroutines.Job? = null

        /** Starts uploading [uri] as the staged media; [onVideoFailed] shows why a video left. */
        fun start(uri: Uri, isVideo: Boolean, onVideoFailed: (String) -> Unit) {
            job?.cancel()
            val media = NextcloudStagedMedia(System.nanoTime(), isVideo, NextcloudStagedMedia.Phase.Uploading)
            staged.value = media
            job = viewModelScope.launch {
                try {
                    val upload = uploadMediaToNextcloud(uri, isVideo)
                    val url = upload.url
                    // the sender's own bubble shows the card at once, with no round trip (iOS `seedNextcloudPreview`)
                    if (seedsPreview) com.kachat.app.services.LinkPreviewService.seedNextcloudShare(url, if (isVideo) "video" else "image", upload.filename, upload.byteSize)
                    if (staged.value?.id == media.id) staged.value = media.copy(phase = NextcloudStagedMedia.Phase.Ready(url))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (staged.value?.id != media.id) return@launch
                    Log.w("ChatViewModel", "Nextcloud ${if (isVideo) "video" else "photo"} upload failed", e)
                    if (isVideo) {
                        discard()
                        onVideoFailed(e.message ?: appContext.getString(com.kachat.app.R.string.media_video_load_failed))
                    } else {
                        staged.value = media.copy(phase = NextcloudStagedMedia.Phase.Failed)
                        requested.value = false
                        com.kachat.app.ui.screens.IosToasts.error(appContext.getString(com.kachat.app.R.string.nc_photo_upload_failed_toast))
                    }
                }
            }
        }

        /** Stops the upload; the composer's pending media stays. */
        fun cancel() {
            job?.cancel()
            job = null
            staged.value = null
        }

        /** Removing the pending media cancels its upload. */
        fun discard() {
            cancel()
            requested.value = false
            pendingUri.value = null
        }
    }

    private val nextcloudStager = NextcloudStager(_pendingPhotoUri, _nextcloudPhotoRequested, seedsPreview = true)
    /** The 1:1 composer's staged Nextcloud upload, if any. */
    val nextcloudStaged: StateFlow<NextcloudStagedMedia?> = nextcloudStager.staged.asStateFlow()

    /** [contactId]: the chat it is staged in - it shows and sends only there (null: staged
     *  outside a thread, e.g. by the share sheet, for the chat it then opens). */
    fun setPendingPhoto(uri: Uri?, viaNextcloud: Boolean = false, contactId: String? = null) {
        nextcloudStager.cancel()
        _nextcloudPhotoRequested.value = viaNextcloud && uri != null
        pendingPhotoContactId = if (uri == null) null else contactId
        _pendingPhotoUri.value = uri
        if (uri != null && photoViaNextcloud) nextcloudStager.start(uri, isVideo = false) {}
        // An animation (picked with Photo, shared or pasted) goes on chain as a GIF (iOS d7c56280).
        markIfAnimatedGif(uri, onChain = !photoViaNextcloud, _pendingPhotoUri, _pendingGifUri)
    }

    /** The "+" sheet's GIF (iOS d7c56280): always on chain, as a GIF. A pick that isn't animated
     *  (a GIF, WebP, PNG or HEIF sequence of more than one frame) is turned away with "That isn't
     *  an animated GIF. Please pick another." */
    fun setPendingGif(contactId: String, uri: Uri) {
        val owner = sendingAccount()
        viewModelScope.launch {
            val animated = readAnimatedGif(uri)
            // it stays with the person it was picked for (iOS 7d1617b9, audit 2026-12-04 M10)
            if (activeDraftKey != contactId || sendingAccount() != owner) return@launch
            when (animated) {
                null -> reportSendFailure(contactId, "Couldn't load that photo. Please try another.")
                false -> reportSendFailure(contactId, appContext.getString(com.kachat.app.R.string.that_isnt_an_animated_gif))
                true -> {
                    setPendingPhoto(uri, contactId = contactId)
                    _pendingGifUri.value = uri
                }
            }
        }
    }

    /** Whether [uri] is an animation that goes on chain as a GIF ([com.kachat.app.util.GifPrep.isAnimated]);
     *  null when it can't be read. Only a file that starts like a GIF, WebP, PNG or HEIF is read whole. */
    private suspend fun readAnimatedGif(uri: Uri): Boolean? = withContext(Dispatchers.IO) {
        try {
            val resolver = appContext.contentResolver
            val head = ByteArray(com.kachat.app.util.GifPrep.SNIFF_BYTES)
            var headLength = 0
            resolver.openInputStream(uri)?.use { stream ->
                while (headLength < head.size) {
                    val read = stream.read(head, headLength, head.size - headLength)
                    if (read < 0) break
                    headLength += read
                }
            } ?: return@withContext null
            if (!com.kachat.app.util.GifPrep.mayBeAnimated(head.copyOf(headLength))) return@withContext false
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
            com.kachat.app.util.GifPrep.isAnimated(bytes)
        } catch (e: Exception) {
            null
        }
    }

    /** Marks [uri] in [gifUri] once it reads as an animation, while it is still [pending]. */
    private fun markIfAnimatedGif(uri: Uri?, onChain: Boolean, pending: MutableStateFlow<Uri?>, gifUri: MutableStateFlow<Uri?>) {
        gifUri.value = null
        if (uri == null || !onChain) return
        viewModelScope.launch {
            if (readAnimatedGif(uri) == true && pending.value == uri) gifUri.value = uri
        }
    }

    /** A video picked "via Nextcloud" waits in the composer like a photo and starts uploading
     *  right away (iOS 7abc06e). It used to send on its own the moment it was picked. */
    fun setPendingNextcloudVideo(contactId: String, uri: Uri) {
        nextcloudStager.cancel()
        _nextcloudPhotoRequested.value = true
        _pendingGifUri.value = null
        pendingPhotoContactId = contactId
        _pendingPhotoUri.value = uri
        nextcloudStager.start(uri, isVideo = true) { reportSendFailure(contactId, it) }
    }

    /** Whether the staged 1:1 photo was staged in [contactId]'s chat - another chat's isn't shown there. */
    fun pendingPhotoBelongsTo(contactId: String): Boolean = ownsPendingPhoto(contactId)

    fun cancelPendingPhoto() {
        pendingPhotoContactId = null
        nextcloudStager.discard()
        _pendingGifUri.value = null
        photoTierPrep.clear()
    }

    // Group chat's own photo-staging/voice-recording state - kept separate from the 1:1 fields
    // above (rather than reused) since both screens share this same ViewModel instance and a
    // photo staged on one screen bleeding into the other on a quick navigation would be a real bug.
    private val _groupVoiceRecordingState = MutableStateFlow(VoiceRecordingState())
    val groupVoiceRecordingState: StateFlow<VoiceRecordingState> = _groupVoiceRecordingState.asStateFlow()

    private val _groupPendingPhotoUri = MutableStateFlow<Uri?>(null)
    val groupPendingPhotoUri: StateFlow<Uri?> = _groupPendingPhotoUri.asStateFlow()

    /** The group's [pendingPhotoIsGif]. */
    private val _groupPendingGifUri = MutableStateFlow<Uri?>(null)
    val groupPendingPhotoIsGif: StateFlow<Boolean> = combine(_groupPendingPhotoUri, _groupPendingGifUri) { photo, gif -> photo != null && photo == gif }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    private val isGroupPendingPhotoGif: Boolean get() = _groupPendingPhotoUri.value.let { it != null && it == _groupPendingGifUri.value }

    private val groupNextcloudStager = NextcloudStager(_groupPendingPhotoUri, _groupNextcloudPhotoRequested, seedsPreview = false)
    /** The group composer's staged Nextcloud upload, if any. */
    val groupNextcloudStaged: StateFlow<NextcloudStagedMedia?> = groupNextcloudStager.staged.asStateFlow()

    /** [groupId]: the group thread it is staged in. */
    fun setGroupPendingPhoto(groupId: String, uri: Uri?, viaNextcloud: Boolean = false) {
        groupNextcloudStager.cancel()
        _groupNextcloudPhotoRequested.value = viaNextcloud && uri != null
        groupPendingPhotoGroupId = if (uri == null) null else groupId
        _groupPendingPhotoUri.value = uri
        if (uri != null && groupPhotoViaNextcloud) groupNextcloudStager.start(uri, isVideo = false) {}
        markIfAnimatedGif(uri, onChain = !groupPhotoViaNextcloud, _groupPendingPhotoUri, _groupPendingGifUri)
    }

    /** The group "+" sheet's GIF, as [setPendingGif]; [onError] shows why a pick was turned away. */
    fun setGroupPendingGif(groupId: String, uri: Uri, onError: (String) -> Unit) {
        val owner = sendingAccount()
        viewModelScope.launch {
            val animated = readAnimatedGif(uri)
            // as in 1:1: not in the next group (audit 2026-12-04 M10)
            if (shownGroupId != groupId || sendingAccount() != owner) return@launch
            when (animated) {
                null -> onError("Couldn't load that photo. Please try another.")
                false -> onError(appContext.getString(com.kachat.app.R.string.that_isnt_an_animated_gif))
                true -> {
                    setGroupPendingPhoto(groupId, uri)
                    _groupPendingGifUri.value = uri
                }
            }
        }
    }

    /** The group composer's [setPendingNextcloudVideo]; [onError] shows a failed upload above the
     *  composer, as iOS's group chat shows it. */
    fun setGroupPendingNextcloudVideo(groupId: String, uri: Uri, onError: (String) -> Unit) {
        groupNextcloudStager.cancel()
        _groupNextcloudPhotoRequested.value = true
        _groupPendingGifUri.value = null
        groupPendingPhotoGroupId = groupId
        _groupPendingPhotoUri.value = uri
        groupNextcloudStager.start(uri, isVideo = true, onError)
    }

    /** Whether the staged group photo was staged in [groupId]'s thread. */
    fun groupPendingPhotoBelongsTo(groupId: String): Boolean = groupPendingPhotoGroupId == null || groupPendingPhotoGroupId == groupId

    fun cancelGroupPendingPhoto() {
        groupPendingPhotoGroupId = null
        groupNextcloudStager.discard()
        _groupPendingGifUri.value = null
        groupPhotoTierPrep.clear()
    }

    /** Bumped when code (not a keystroke) sets the 1:1 composer's text, or the fee editor opens:
     *  the fee preview then prices the text at once instead of waiting for a pause. */
    private val _feePreviewForce = MutableStateFlow(0L)

    /**
     * The 1:1 composer's text bytes as the fee preview prices them: while typing, only after a
     * 0.6 s pause and not while within 24 bytes of the size already priced (iOS 0977a5b, see
     * [com.kachat.app.util.TypingFeeGate]) - so a keystroke doesn't re-price, and redraw, the
     * fee pill. A reply, fee override, staged photo, recording, Nextcloud route or payment
     * change re-prices at once. `replyingTo` is declared further down, so it's read lazily.
     */
    private val typedTextPreview: SharedFlow<com.kachat.app.util.TypingFeeGate.Preview> = com.kachat.app.util.TypingFeeGate.preview(
        combine(
            combine(_messageText, _feePreviewForce, flow { emitAll(replyingTo) }) { text, force, reply -> Triple(text, force, reply?.id) },
            combine(_feeRateOverride, voiceRecordingState.map { it.status }.distinctUntilChanged(), pendingPhotoUri) { override, recording, photoUri -> Triple(override, recording, photoUri) },
            combine(_nextcloudPhotoRequested, _nextcloudVoiceRequested) { photoNextcloud, voiceNextcloud -> photoNextcloud to voiceNextcloud },
            combine(paymentAmount, _paymentNote) { amount, note -> amount to note },
        ) { (text, force, replyId), media, nextcloud, payment ->
            com.kachat.app.util.TypingFeeGate.Input(text, listOf(force, replyId, media, nextcloud, payment))
        }
    ).shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

    private val typedTextPreviewBytes: Flow<Int> = com.kachat.app.util.TypingFeeGate.payloadBytes(typedTextPreview)

    /** The 1:1 fee pill shows iOS's shimmering placeholder while a re-price waits for its pause. */
    val isEstimatingFee: StateFlow<Boolean> = com.kachat.app.util.TypingFeeGate.estimating(typedTextPreview)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    /**
     * The payload byte count to price the live fee preview off of: the typed text's payload
     * while composing, or the ~100-byte share link for media going via Nextcloud. An on-chain
     * voice note is priced part by part ([voiceNoteFeeSompi]), and an on-chain photo has no fee
     * until the quality sheet shows each tier's (iOS 7c5c22e3).
     */
    private val previewPayloadSize: Flow<Int> = combine(
        combine(typedTextPreviewBytes, voiceRecordingState, pendingPhotoUri, flow { emitAll(replyingTo) }) { textBytes, recording, photoUri, reply -> PreviewInput(textBytes, recording, photoUri, reply) },
        _nextcloudPhotoRequested,
        _nextcloudVoiceRequested,
    ) { (textBytes, recording, photoUri, reply), photoNextcloud, voiceNextcloud ->
        // Via Nextcloud (chosen in the "+" sheet), the chain only carries the ~100-byte share
        // link regardless of media size — mirrors groupPreviewPayloadSize's identical branch.
        val connected = nextcloudService.isConnected
        if (recording.isActive) {
            if (recording.viaNextcloud && connected) NEXTCLOUD_LINK_PREVIEW_BYTES else 0
        } else if (photoUri != null) {
            if (photoNextcloud && connected) NEXTCLOUD_LINK_PREVIEW_BYTES else 0
        } else if (textBytes == 0) {
            0
        } else {
            // The whole payload a send carries, reply envelope included, so the pill shows what
            // the send costs (iOS estimateMessageFee builds this payload to price it).
            MessageProtocol.estimatedCommPayloadSize(textBytes + replyEnvelopeBytes(reply))
        }
    }

    private data class PreviewInput(
        val textBytes: Int,
        val recording: VoiceRecordingState,
        val photoUri: android.net.Uri?,
        val reply: MessageEntity?,
    )

    /**
     * The fee of the on-chain voice note being recorded or ready to send (iOS 7c5c22e3
     * `updateRecordingFee`): the sum over the parts it goes as - while recording, the part sizes
     * the layout gives for the length so far ([com.kachat.app.util.VoiceNoteLayout]); once
     * encoded, the real parts. Null when there is no on-chain note.
     */
    private fun voiceNoteFeeFlow(state: StateFlow<VoiceRecordingState>, path: com.kachat.app.util.VoiceNotePolicy.Path, forGroup: Boolean): StateFlow<Long?> =
        // At the network's rate: the pill's custom fee is for text only (iOS 83806b3d), and the
        // parts are sent without it.
        combine(state, _networkFeeRate) { recording, networkRate ->
            if (!recording.isActive || recording.viaNextcloud) return@combine null
            val sizes = recording.readyPartSizes ?: com.kachat.app.util.VoiceNoteLayout.partSizes(
                durationSeconds = recording.elapsedMs / 1000.0,
                partSeconds = path.partSeconds,
                maxBytes = path.maxBytes,
            )
            if (sizes.isEmpty()) null
            else com.kachat.app.util.MediaPartPayload.feeSompi(sizes, forGroup, networkRate.toLong())
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** The 1:1 composer's on-chain voice note fee. */
    val voiceNoteFeeSompi: StateFlow<Long?> by lazy { voiceNoteFeeFlow(voiceRecordingState, com.kachat.app.util.VoiceNotePolicy.ONE_TO_ONE, forGroup = false) }

    /** The group composer's on-chain voice note fee. */
    val groupVoiceNoteFeeSompi: StateFlow<Long?> by lazy { voiceNoteFeeFlow(groupVoiceRecordingState, com.kachat.app.util.VoiceNotePolicy.GROUP, forGroup = true) }

    /** What replying to [reply] adds to the text's bytes; built as [sendMessage] builds it. */
    private fun replyEnvelopeBytes(reply: MessageEntity?): Int {
        if (reply == null) return 0
        val preview = MessageReply.previewText(reply.plaintextBody)
        val sender = if (reply.direction == "sent") runCatching { walletManager.getAddress() }.getOrDefault("") else reply.contactId
        return MessageReply.encode(replyToId = reply.id, replyToSender = sender, replyToPreview = preview, text = "").toByteArray(Charsets.UTF_8).size
    }

    /** Where the open Send KAS sheet pays from - its From (iOS 6333dd3
     *  `SendSource`): null = the chatting address (the default), else that spending address.
     *  The sheet resets it each time it opens and closes. [refreshSpendingUtxos] reads this
     *  source's UTXOs, so the fee preview and Max price what the send will actually spend.
     *  Declared before the fee preview below, which reads it. */
    private val _paymentSourceIndex = MutableStateFlow<Int?>(null)

    /** What the fee preview prices: the message coins, the payment's coins (its From - the
     *  chatting address or a spending address, selected the same way either way) and the
     *  payment's coin control pick. */
    private data class FeeEstimateCoins(
        val identity: List<com.kachat.app.services.UtxoEntry>,
        val payment: List<com.kachat.app.services.UtxoEntry>,
        val manual: List<com.kachat.app.services.UtxoEntry>?,
        /** The payment From's per-input signature-script size: a quantum-safe (KIP-22) spending
         *  address's inputs carry its redeem script too (iOS estimatePaymentFee(signatureScriptSize:)). */
        val paymentSignatureScriptSize: Int,
        /** The payment From is a spending address: its change goes to a fresh quantum-safe slot
         *  (P2SH, a byte longer; KaspaWalletEngine.sendSpendingPayment) and it carries no payload
         *  (ChatPaymentSender: only the chatting address seals a memo to the payee). */
        val paymentFromSpending: Boolean,
        /** The payment From is a quantum (KIP-22) spending address: it spends every coin, up to
         *  the input cap, coin control aside (iOS 5d9bb760, audit 2026-12-01 M2). */
        val paymentFromQuantum: Boolean = false,
    )

    private val utxosForFeeEstimate: Flow<FeeEstimateCoins> =
        combine(_currentUtxos, _spendingUtxos, _paymentManualUtxos, _paymentSourceIndex) { identity, spending, manual, source ->
            FeeEstimateCoins(
                identity, spending, manual, com.kachat.app.services.WalletManager.signatureScriptSize(source), source != null,
                paymentFromQuantum = source != null && com.kachat.app.services.WalletManager.isQuantumIndex(source),
            )
        }

    /** [paymentFeeEstimateOrThrow], null when it can't go or can't be worked out. */
    private fun paymentFeeEstimate(
        coins: FeeEstimateCoins,
        amountSompi: Long,
        note: String,
        overrideRate: Long?,
        extraFeeSompi: Long = 0L,
    ): com.kachat.app.util.SendFeeModel.SendFeeEstimate? {
        if (amountSompi <= 0) return null
        return try {
            paymentFeeEstimateOrThrow(coins, amountSompi, note, overrideRate, extraFeeSompi)
        } catch (e: IllegalStateException) {
            null
        }
    }

    /**
     * What the chat payment being priced costs (iOS `estimatePaymentFee`): the From's non-coinbase
     * coins, or coin control's pick among them. With no [extraFeeSompi] it is the Normal base; with
     * one, the shape the send builds at that speed (its network fee holds the extra). Throws why it
     * can't go - too little for the amount and fee, real change storage mass won't let stand, more
     * inputs than one transaction holds, no spendable coins, or every picked coin gone (never a
     * silent fall back to automatic selection, iOS d23e6f7a `resolveReviewSelection`) - and the
     * sheet shows it with Try Again ([paymentFeeError]).
     */
    private fun paymentFeeEstimateOrThrow(
        coins: FeeEstimateCoins,
        amountSompi: Long,
        note: String,
        overrideRate: Long?,
        extraFeeSompi: Long = 0L,
    ): com.kachat.app.util.SendFeeModel.SendFeeEstimate {
        // a quantum From's mature mining rewards too (iOS 46bde0ad, audit 2026-12-01-2 L2)
        val candidates = if (coins.paymentFromQuantum) coins.payment else coins.payment.filterNot { it.utxoEntry.isCoinbase }
        // A quantum From spends every coin, up to the cap, whatever coin control picked (iOS
        // 5d9bb760, audit 2026-12-01 M2): priced on that set, the coins past the cap named.
        val quantumCoins = if (coins.paymentFromQuantum) com.kachat.app.util.KaspaUtxoSelector.quantumSourceCoins(candidates) else null
        val manual = if (quantumCoins != null) null else resolvePaymentSelection(coins.manual, candidates)
        if ((manual ?: candidates).isEmpty()) {
            throw IllegalStateException(appContext.getString(com.kachat.app.R.string.no_spendable_utxos))
        }
        fun priced(changeScriptLen: Int) = com.kachat.app.util.SendFeeModel.estimate(
            // Picked greedily among coin control's coins, as the send does.
            utxos = manual ?: candidates,
            manual = quantumCoins,
            amountSompi = amountSompi,
            feeRateSompiPerGram = overrideRate?.coerceAtLeast(com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM)
                ?: com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM,
            // A chat payment always carries its sealed `kchat:1:pay:` payload, memo or not (see
            // sendPayment), so the fee prices it - as iOS estimatePaymentFee(note:) always does.
            payloadSize = if (coins.paymentFromSpending) 0 else MessageProtocol.estimatedPaymentPayloadSize(note.trim(), amountSompi),
            // Priced on the script the change will land on, as the send builds it: the Review's
            // fee is held at the swipe (expectedFeeSompi), so a lower price here would refuse it.
            changeScriptLen = changeScriptLen,
            signatureScriptSize = coins.paymentSignatureScriptSize,
            extraFeeSompi = extraFeeSompi,
        )
        // A quantum From's change goes to a fresh quantum slot; a regular spending From keeps its
        // change unless the payment empties it, then it goes to a fresh quantum slot, a byte
        // longer (owner, 2026-12-01, iOS 46bde0ad `estimatePaymentFee`): the send's own choice.
        // These coins leave out mining rewards and coins not yet in a block, so "empties" can
        // only over-price (the send then pays less), never under-price.
        val standard = com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN
        val p2sh = com.kachat.app.util.SendFeeModel.P2SH_SCRIPT_LEN
        return when {
            coins.paymentFromQuantum -> priced(p2sh)
            !coins.paymentFromSpending -> priced(standard)
            else -> priced(standard).let { own ->
                if (com.kachat.app.services.SourceEmptiedRule.emptiesSource(coins.payment, own.spentOutpoints) { false }) {
                    try { priced(p2sh) } catch (e: IllegalStateException) { own }
                } else own
            }
        }.let { estimate ->
            if (quantumCoins == null) estimate else estimate.copy(coinsLeftBehind = candidates.size - quantumCoins.size)
        }
    }

    /** Coin control for the payment's fee or Max: the picked coins still among [candidates], null
     *  for automatic. When none of the picked coins are left it throws the send's own error
     *  rather than pricing automatic selection (iOS d23e6f7a `resolveReviewSelection`). */
    private fun resolvePaymentSelection(
        manual: List<com.kachat.app.services.UtxoEntry>?,
        candidates: List<com.kachat.app.services.UtxoEntry>,
    ): List<com.kachat.app.services.UtxoEntry>? = com.kachat.app.util.SendFeeModel.resolveReviewSelection(
        manual, candidates, appContext.getString(com.kachat.app.R.string.selected_utxos_are_no_longer_available_please)
    )

    val estimatedFeeSompi: StateFlow<Long?> = combine(
        combine(paymentAmount, _paymentNote) { amount, note -> amount to note },
        previewPayloadSize, utxosForFeeEstimate, _networkFeeRate,
        // The pill's custom fee is for text only (iOS 83806b3d `feeIsAdjustable`): a voice note or
        // photo staged (a Nextcloud link's fee here) shows the fee it is sent with, the network's.
        combine(_feeRateOverride, voiceRecordingState, pendingPhotoUri) { override, recording, photoUri ->
            override.takeIf { !recording.isActive && photoUri == null }
        }
    ) { (amount, paymentNote), textPayloadSize, coins, networkRate, overrideRate ->
        val rate = overrideRate?.toDouble() ?: networkRate
        if (amount.isEmpty() && textPayloadSize == 0) return@combine null

        if (amount.isNotEmpty()) {
            return@combine paymentFeeEstimate(coins, KaspaUnit.sompiFromUserText(amount) ?: 0L, paymentNote, overrideRate)?.networkFeeSompi
        }

        var count = 0
        var total = 0L
        for (utxo in coins.identity) {
            total += utxo.utxoEntry.amount
            count++
            if (total >= 1000) break // Buffer for fee
        }

        // Preview only. A message is a zero-amount self-stash send, and KaspaWalletEngine
        // skips the zero-value recipient output for those (a 0-value output is non-standard and
        // gets rejected) — matches iOS's estimateContextualMessageFee, which also prices a
        // message off a single output. Assuming 2 outputs here previously overpriced every
        // message/voice/photo preview by a phantom output (~412 mass, ~0.0004 KAS at min rate).
        val mass = com.kachat.app.util.KaspaMass.calculateMass(
            numInputs = count.coerceAtLeast(1),
            outputScriptLens = listOf(34),
            payloadSize = textPayloadSize,
        )
        com.kachat.app.util.KaspaMass.calculateFee(mass, rate.toLong())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** The Send KAS sheet's speed (its multiplier) and custom extra, which the fee it shows is
     *  worked out with ([paymentBuiltFeeSompi]). Set by the sheet. */
    private val _paymentFeeSpeed = MutableStateFlow<Pair<Long, Long?>>(1L to null)

    fun setPaymentFeeSpeed(feeMultiplier: Long, customExtraFeeSompi: Long?) {
        _paymentFeeSpeed.value = feeMultiplier to customExtraFeeSompi
    }

    /** The payment source's coins as [refreshSpendingUtxos] last read them: still being read, or
     *  why they couldn't be. Declared before the fee quote below, which reads it. */
    private data class PaymentCoinsStatus(val loading: Boolean = false, val error: String? = null)

    private val _paymentCoinsStatus = MutableStateFlow(PaymentCoinsStatus())

    /** The payment's fee at the chosen speed, or why it couldn't be worked out. */
    private data class PaymentFeeQuote(val builtFeeSompi: Long? = null, val error: String? = null, val coinsLeftBehind: Int = 0)

    /**
     * The fee the payment being priced pays at the chosen speed: network fee, extra and any change
     * too small to keep (iOS `paymentBuiltFeeSompi`). The Normal base is priced first (the speeds
     * multiply it), then the payment again with the extra in: a bigger extra can take another coin
     * or leave no change worth keeping, so it is not just added on top. Either failing holds the
     * swipe with the error: never a silent fall back to a fee nobody saw (iOS d23e6f7a
     * `paymentFeeError`). While the coins are being read there is no fee and no error.
     */
    private val paymentFeeQuote: StateFlow<PaymentFeeQuote> = combine(
        combine(paymentAmount, _paymentNote) { amount, note -> amount to note },
        utxosForFeeEstimate, _paymentFeeSpeed, _paymentCoinsStatus
    ) { (amount, paymentNote), coins, (multiplier, customExtra), coinsStatus ->
        // A payment never takes the message fee pill's custom fee: its own fee is the Review's
        // speed and extra (iOS sendPayment has no feeOverride).
        val overrideRate: Long? = null
        val amountSompi = KaspaUnit.sompiFromUserText(amount) ?: 0L
        if (amountSompi <= 0L || coinsStatus.loading) return@combine PaymentFeeQuote()
        coinsStatus.error?.let { return@combine PaymentFeeQuote(error = it) }
        try {
            val base = paymentFeeEstimateOrThrow(coins, amountSompi, paymentNote, overrideRate)
            val extra = com.kachat.app.util.SendFeeModel.extraFee(base.networkFeeSompi, multiplier, customExtra)
            val paid = if (extra > 0L) paymentFeeEstimateOrThrow(coins, amountSompi, paymentNote, overrideRate, extra) else base
            PaymentFeeQuote(builtFeeSompi = paid.networkFeeSompi + paid.foldedChangeSompi, coinsLeftBehind = paid.coinsLeftBehind)
        } catch (e: IllegalStateException) {
            PaymentFeeQuote(error = UserFacingError.message(e, appContext.getString(com.kachat.app.R.string.could_not_work_out_the_network_fee)))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), PaymentFeeQuote())

    /** [paymentFeeQuote]'s fee; null while unknown or when it can't go. */
    val paymentBuiltFeeSompi: StateFlow<Long?> = paymentFeeQuote.map { it.builtFeeSompi }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** A quantum From's coins one transaction can't carry: the Review says they stay behind the
     *  key this payment reveals (iOS 5d9bb760 `paymentCoinsLeftBehind`, audit 2026-12-01 M2). */
    val paymentCoinsLeftBehind: StateFlow<Int> = paymentFeeQuote.map { it.coinsLeftBehind }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), 0)

    /** Why the payment's fee couldn't be worked out: the Review shows it with Try Again
     *  ([refreshSpendingUtxos]) and the swipe waits. */
    val paymentFeeError: StateFlow<String?> = paymentFeeQuote.map { it.error }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /**
     * What the chat notice after a payment From a spending address costs the chatting address
     * (iOS 83806b3d `estimatePaymentNoticeFee`): a second transaction (ChatPaymentSender's
     * `sendSpendingPaymentNotice`), so the Review shows it beside the payment's own fee. Priced
     * on the chatting address's coins at the network's rate, with a real txId's length (the
     * notice's size doesn't depend on which). Null when it can't be priced: no amount, or an empty
     * chatting address (the notice then waits until it has KAS).
     */
    fun paymentNoticeFeeSompi(contactId: String, amountSompi: Long, memo: String): Long? {
        if (amountSompi <= 0L) return null
        val payload = com.kachat.app.util.PaymentPoolProtocol.encode(
            com.kachat.app.util.PaymentPoolProtocol.PaymentNoticeContent(
                txId = "0".repeat(64),
                amountSompi = amountSompi,
                address = contactId,
                memo = com.kachat.app.util.PaymentPoolProtocol.noticeMemo(memo),
            )
        )
        var count = 0
        var total = 0L
        for (utxo in _currentUtxos.value) {
            total += utxo.utxoEntry.amount
            count++
            if (total >= 1000) break
        }
        if (count == 0) return null
        // A message: one output, as [estimatedFeeSompi] prices one.
        val mass = com.kachat.app.util.KaspaMass.calculateMass(
            numInputs = count,
            outputScriptLens = listOf(34),
            payloadSize = MessageProtocol.estimatedCommPayloadSize(payload.toByteArray(Charsets.UTF_8).size),
        )
        return com.kachat.app.util.KaspaMass.calculateFee(mass, _networkFeeRate.value.toLong())
    }

    /**
     * The Send KAS sheet's Max: what the payment's source can send after the base fee and the
     * Fast / Priority / custom extra (iOS 62c2773 estimateMaxPaymentAmount leaves room for the
     * extra). With coin control on, only the picked coins count. Every coin counted is an input,
     * as a send of everything spends them all (coin control's exact set, or the source's coins -
     * the chatting address or a spending address alike, iOS estimateMaxPaymentAmount). The
     * payment's `kchat:1:pay:` payload (memo or not) is priced in, so a Max payment still covers its
     * fee.
     *
     * The extra is worked out here, from the base this prices ([feeMultiplier] - 1 times it, or
     * [customExtraFeeSompi]) - not taken from the sheet, whose extra comes from the fee estimate
     * and is 0 while the amount is empty. Max with Fast or Priority then filled in balance - base,
     * and the send needed base + extra on top of it (audit AND-010).
     *
     * Only what one transaction can spend counts: the 80 largest coins when there are more (see
     * [paymentMaxCoins]) - a busy address holding more was refused at send (AND-012).
     *
     * The speed's base is the fee preview's own for the max send (iOS df4aba6): the coins and
     * payload [estimatedFeeSompi] would price for that amount.
     */
    fun paymentMaxSompi(feeMultiplier: Long, customExtraFeeSompi: Long?): PaymentMax {
        val spending = _spendingUtxos.value
        // Coin control's pick still among the coins; every picked coin gone gives no Max (iOS
        // d23e6f7a: the fee estimate says to reselect), never a Max of automatic selection.
        val manual = try {
            resolvePaymentSelection(_paymentManualUtxos.value, spending.filterNot { it.utxoEntry.isCoinbase })
        } catch (e: IllegalStateException) {
            return PaymentMax(0L, cappedAtInputLimit = false)
        }
        // A quantum From's Max is over every coin its payment spends, coin control aside (iOS
        // 5d9bb760, audit 2026-12-01 M2).
        val quantumCoins = _paymentSourceIndex.value
            ?.takeIf { com.kachat.app.services.WalletManager.isQuantumIndex(it) }
            // its mature mining rewards too (iOS 46bde0ad, audit 2026-12-01-2 L2: refreshSpendingUtxos keeps them)
            ?.let { com.kachat.app.util.KaspaUtxoSelector.quantumSourceCoins(spending) }
        val (balance, inputs, capped) = if (quantumCoins != null) {
            PaymentMaxCoins(
                com.kachat.app.util.UtxoMath.checkedTotal(quantumCoins.map { it.utxoEntry.amount }) ?: 0L,
                quantumCoins.size,
                cappedAtInputLimit = quantumCoins.size < spending.size,
            )
        } else {
            paymentMaxCoins(spending, manual)
        }
        val note = _paymentNote.value
        // A spending-address payment carries no payload (see FeeEstimateCoins.paymentFromSpending).
        val fromSpending = _paymentSourceIndex.value != null
        val maxSompi = computePaymentMaxSompi(
            balanceSompi = balance,
            inputCount = inputs,
            note = note,
            payloadSize = if (fromSpending) 0 else null,
            // Payments ignore the message fee pill's custom fee (iOS sendPayment).
            feeRate = com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM.toDouble(),
            feeMultiplier = feeMultiplier,
            customExtraFeeSompi = customExtraFeeSompi,
            signatureScriptSize = com.kachat.app.services.WalletManager.signatureScriptSize(_paymentSourceIndex.value),
            provisionalShape = { provisional ->
                (quantumCoins?.size ?: paymentFeeInputs(spending, manual, provisional).second) to
                    (if (fromSpending) 0 else MessageProtocol.estimatedPaymentPayloadSize(note.trim(), provisional))
            },
        )
        return PaymentMax(maxSompi, cappedAtInputLimit = capped)
    }

    /** A chat payment's Max: the amount, and whether it is what one transaction's largest coins
     *  can carry rather than all of them (iOS d23e6f7a `cappedAtInputLimit`) - the Review then
     *  says so while the amount is still that Max. */
    data class PaymentMax(val amountSompi: Long, val cappedAtInputLimit: Boolean)

    /** What a chat payment's Max spends ([paymentMaxCoins]): the coins' total, how many inputs
     *  that is, and whether it is only the largest ones one transaction can carry. */
    data class PaymentMaxCoins(val balanceSompi: Long, val inputCount: Int, val cappedAtInputLimit: Boolean)

    // -------------------------------------------------------------------------
    // Group chat's own live fee preview - same KaspaMass calc as [estimatedFeeSompi] above, but
    // sized for gcomm's wire format (see estimatedGroupWirePayloadSize) instead of 1:1's plain
    // ECIES envelope. The composer's text field is local Compose state (unlike 1:1's ViewModel-
    // owned messageText), so setGroupMessageText bridges it in via LaunchedEffect.
    // -------------------------------------------------------------------------

    private val _groupMessageText = MutableStateFlow("")

    /** Bumped when code (not a keystroke) sets the group composer's text, or the fee editor
     *  opens - priced at once, like 1:1's [_feePreviewForce]. */
    private val _groupFeePreviewForce = MutableStateFlow(0L)

    /** [fromTyping]: a keystroke in the composer, whose fee preview waits for a pause (see
     *  [groupTypedTextPreviewBytes]); any other set is priced at once. */
    fun setGroupMessageText(text: String, fromTyping: Boolean = false) {
        _groupMessageText.value = text
        if (!fromTyping) _groupFeePreviewForce.value++
    }

    /** Re-prices the group fee preview off the composer's exact text now (the fee editor opening). */
    fun refreshGroupFeePreview() {
        _groupFeePreviewForce.value++
    }

    /**
     * Raw bytes -> gcomm wire size: for media (photo/audio), raw bytes -> base64 (+33%) in the
     * JSON envelope (+150 bytes overhead) first; either way, that content is then ChaCha20-Poly1305
     * encrypted (+16 byte tag) and the whole ciphertext is hex-encoded (2x) for the wire, plus a
     * fixed ~370 bytes of hex-encoded overhead (blinded_group_id/sender_id/sender_pub/msg_id/
     * signature) that 1:1's plain-ECIES envelope doesn't carry. Matches iOS's
     * GroupChatService.estimatedGroupWirePayloadSize. Preview only - the real send measures exactly.
     */
    private fun estimatedGroupWirePayloadSize(rawBytes: Int, isMediaEnvelope: Boolean): Int {
        val innerBytes = if (isMediaEnvelope) (rawBytes * 1.33).toInt() + 150 else rawBytes
        val ciphertextHexBytes = (innerBytes + 16) * 2
        return ciphertextHexBytes + 370
    }

    /** The group composer's text bytes as the fee preview prices them - the same typing gate as
     *  1:1's [typedTextPreviewBytes] (iOS 0977a5b). `groupReplyingTo` is declared further down,
     *  so it's read lazily. */
    private val groupTypedTextPreview: SharedFlow<com.kachat.app.util.TypingFeeGate.Preview> = com.kachat.app.util.TypingFeeGate.preview(
        combine(
            combine(_groupMessageText, _groupFeePreviewForce, flow { emitAll(groupReplyingTo) }) { text, force, reply -> Triple(text, force, reply?.txId) },
            combine(_feeRateOverride, groupVoiceRecordingState.map { it.status }.distinctUntilChanged(), groupPendingPhotoUri) { override, recording, photoUri -> Triple(override, recording, photoUri) },
            combine(_groupNextcloudPhotoRequested, _groupNextcloudVoiceRequested, nextcloudService.account) { photoNextcloud, voiceNextcloud, account -> Triple(photoNextcloud, voiceNextcloud, account != null) },
        ) { (text, force, replyId), media, nextcloud ->
            com.kachat.app.util.TypingFeeGate.Input(text, listOf(force, replyId, media, nextcloud))
        }
    ).shareIn(viewModelScope, SharingStarted.WhileSubscribed(), replay = 1)

    private val groupTypedTextPreviewBytes: Flow<Int> = com.kachat.app.util.TypingFeeGate.payloadBytes(groupTypedTextPreview)

    /** The group fee pill's placeholder state - see [isEstimatingFee]. */
    val groupIsEstimatingFee: StateFlow<Boolean> = com.kachat.app.util.TypingFeeGate.estimating(groupTypedTextPreview)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), false)

    private val groupPreviewPayloadSize: Flow<Int> = combine(
        combine(groupTypedTextPreviewBytes, groupVoiceRecordingState, groupPendingPhotoUri) { textBytes, recording, photoUri -> Triple(textBytes, recording, photoUri) },
        _groupNextcloudPhotoRequested,
        _groupNextcloudVoiceRequested,
        nextcloudService.account,
    ) { (textBytes, recording, photoUri), photoNextcloud, voiceNextcloud, account ->
        // Media sent "via Nextcloud" from the "+" sheet goes out as just a short share-link text
        // message (see sendPendingGroupPhoto/sendRecordedGroupVoice), so the fee pill
        // prices a link-sized payload instead of the embedded media envelope.
        val connected = account != null
        // An on-chain voice note is priced part by part ([groupVoiceNoteFeeSompi]) and an
        // on-chain photo in the quality sheet (iOS 7c5c22e3): 0 here, no pill.
        when {
            recording.isActive && recording.viaNextcloud && connected -> estimatedGroupWirePayloadSize(NEXTCLOUD_LINK_PREVIEW_BYTES, isMediaEnvelope = false)
            recording.isActive -> 0
            photoUri != null && photoNextcloud && connected -> estimatedGroupWirePayloadSize(NEXTCLOUD_LINK_PREVIEW_BYTES, isMediaEnvelope = false)
            photoUri != null -> 0
            else -> estimatedGroupWirePayloadSize(textBytes, isMediaEnvelope = false)
        }
    }

    val groupEstimatedFeeSompi: StateFlow<Long?> = combine(groupPreviewPayloadSize, _currentUtxos, _networkFeeRate, _feeRateOverride) { payloadSize, utxos, networkRate, overrideRate ->
        val rate = overrideRate?.toDouble() ?: networkRate
        if (payloadSize <= 372) return@combine null // 370 fixed overhead + 2 for an empty ciphertext -> nothing actually staged/typed yet

        var total = 0L
        var count = 0
        for (utxo in utxos) {
            total += utxo.utxoEntry.amount
            count++
            if (total >= 1000) break
        }

        val mass = com.kachat.app.util.KaspaMass.calculateMass(
            numInputs = count.coerceAtLeast(1),
            outputScriptLens = listOf(34),
            payloadSize = payloadSize
        )
        com.kachat.app.util.KaspaMass.calculateFee(mass, rate.toLong())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** Synchronous mass-based fee estimate (sompi) for ONE group control tx of the given payload
     *  size, using the current network fee rate — mirrors [groupEstimatedFeeSompi]'s math. Lets the
     *  group-info confirmations show the on-chain cost of an action before committing. */
    fun estimateGroupControlTxFeeSompi(payloadBytes: Int): Long {
        val rate = _feeRateOverride.value?.toDouble() ?: _networkFeeRate.value
        var total = 0L; var count = 0
        for (u in _currentUtxos.value) { total += u.utxoEntry.amount; count++; if (total >= 1000) break }
        val mass = com.kachat.app.util.KaspaMass.calculateMass(
            numInputs = count.coerceAtLeast(1), outputScriptLens = listOf(34), payloadSize = payloadBytes
        )
        return com.kachat.app.util.KaspaMass.calculateFee(mass, rate.toLong())
    }

    /** [fromTyping]: a keystroke in the composer, whose fee preview waits for a pause (see
     *  [typedTextPreviewBytes]); any other set is priced at once. */
    fun setMessageText(text: String, fromTyping: Boolean = false) {
        _messageText.value = text
        if (!fromTyping) _feePreviewForce.value++
        // a staged payment's memo is never the chat's draft (iOS 7d3fc478, audit 2026-12-08 M9)
        if (composerTextIsMemo) return
        activeDraftKey?.let { key ->
            // An unfinished edit's text isn't a message to send: never kept as a draft (iOS 7d1617b9,
            // audit 2026-12-04 H2).
            draftStore.setDraft(key, if (_editingMessage.value?.contactId == key) "" else text)
        }
    }

    /** Re-prices the 1:1 fee preview off the composer's exact text now - the fee editor opening,
     *  so the rate it derives from the shown fee isn't off by a pending keystroke or two. */
    fun refreshFeePreview() {
        _feePreviewForce.value++
    }

    /** The conversation whose draft the 1:1 composer is editing - see [openDraft]. */
    @Volatile
    private var activeDraftKey: String? = null

    /**
     * A 1:1 chat was entered: the composer shows what was typed there last time, and from now on
     * keeps it as it changes (iOS: ChatService drafts keyed by the contact's address). Every chat
     * shares this one composer, so it is always REPLACED - text left from another chat never
     * carries over.
     */
    fun openDraft(contactId: String) {
        activeDraftKey = contactId
        // Back from a screen over this chat with an edit still open: its text is still here.
        if (_editingMessage.value?.contactId != contactId) _messageText.value = draftStore.draft(contactId)
        _feePreviewForce.value++
    }

    /** The chat was left. Its draft stays saved; a different chat already opened is untouched. */
    fun closeDraft(contactId: String) {
        if (activeDraftKey == contactId) activeDraftKey = null
    }

    /** Puts [text] in [contactId]'s composer for when the chat opens - the share sheet's fallback. */
    fun stageDraft(contactId: String, text: String) {
        draftStore.setDraft(contactId, text)
        if (activeDraftKey == contactId) {
            _messageText.value = text
            _feePreviewForce.value++
        }
    }

    /** A gift's link for [contactId] (iOS 7d3fc478 `placeGiftLink`): after its saved draft, on a
     *  line of its own - for a chat that isn't the one on screen any more. */
    fun appendToDraft(contactId: String, link: String) {
        val draft = draftStore.draft(contactId)
        // once (iOS 7612c310 `ChatGiftLinkHold.appendToDraft`)
        if (draft.contains(link)) return
        draftStore.setDraft(contactId, com.kachat.app.util.ChatStaging.appendLink(draft, link))
    }

    /** A gift's link that came while its chat's composer held something else (a staged payment, a kUSDT card, an edit):
     *  added once it's free, never as a memo or into an edit (iOS 7d3fc478, audit 2026-12-08-5 M3). */
    private var pendingGiftLink: Pair<String, String>? = null

    /**
     * A chat's Send > Kaspa Gift went (iOS 7d3fc478 `placeGiftLink`): its link into [contactId]'s message field when that
     * chat is the one on screen and its composer is free, held until it is ([placePendingGiftLink]) when it isn't, or
     * after the chat's saved draft when another chat (or none) shows.
     */
    fun placeGiftLink(contactId: String, url: String): Boolean {
        if (activeDraftKey != contactId) {
            // another chat on screen: the toast says where the link went (iOS 7612c310, audit 2026-12-08-6 L5)
            val says = com.kachat.app.util.ChatStaging.saysLinkWentToItsChat(activeDraftKey, contactId)
            appendToDraft(contactId, url)
            return says
        }
        if (composerHoldsGiftLink(contactId)) {
            pendingGiftLink = contactId to url
            return false
        }
        setMessageText(com.kachat.app.util.ChatStaging.appendLink(_messageText.value, url))
        return false
    }

    /** The 1:1 composer on screen has a Send waiting for its speed's estimate, with the text it was tapped with: a gift
     *  link waits for it (iOS 7612c310, audit 2026-12-08-6 L9). Set by the chat screen. */
    @Volatile
    var composerSendWaitsForEstimate = false

    /** Whether [contactId]'s composer is busy for a gift link (a staged payment's memo, a kUSDT card, an edit, a waiting
     *  Send). */
    private fun composerHoldsGiftLink(contactId: String): Boolean =
        com.kachat.app.util.ChatStaging.holdsGiftLink(
            isMemo = composerTextIsMemo,
            editing = _editingMessage.value?.contactId == contactId,
            cardHere = com.kachat.app.util.ChatStaging.here(_stagedTokens.value, contactId) != null,
            sendWaitsForEstimate = composerSendWaitsForEstimate,
        )

    /** A held gift link, once [contactId]'s composer is free; another chat's goes after that chat's draft. */
    fun placePendingGiftLink(contactId: String) {
        val (chat, url) = pendingGiftLink ?: return
        if (chat != contactId) {
            if (activeDraftKey != chat) {
                pendingGiftLink = null
                appendToDraft(chat, url)
            }
            return
        }
        if (composerHoldsGiftLink(contactId)) return
        pendingGiftLink = null
        placeGiftLink(chat, url)
    }

    /** Saves [text] as [contactId]'s draft (a staged payment's memo turned back into a message,
     *  iOS audit 2026-12-08-2 L10), or clears it. */
    fun saveContactDraft(contactId: String, text: String) {
        draftStore.setDraft(contactId, text)
    }

    /** A group's saved draft, and saving it - see [com.kachat.app.services.DraftStore]. An unfinished
     *  edit's text is no draft (audit 2026-12-04 H2): it comes back only with the edit itself. */
    fun groupDraft(groupId: String): String =
        if (_groupEditingMessage.value?.groupId == groupId) _groupMessageText.value
        else draftStore.draft(com.kachat.app.services.DraftStore.groupKey(groupId))

    /** The open account's address, lowercased; null while there is none. */
    fun currentAccountAddress(): String? =
        runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() }?.lowercase()

    fun saveGroupDraft(groupId: String, text: String) =
        draftStore.setDraft(
            com.kachat.app.services.DraftStore.groupKey(groupId),
            if (_groupEditingMessage.value?.groupId == groupId) "" else text,
        )

    fun setPaymentAmount(amount: String) {
        _paymentAmount.value = amount
    }

    fun setPaymentNote(note: String) {
        _paymentNote.value = note
    }

    fun refreshUtxos() {
        viewModelScope.launch {
            try {
                val address = walletManager.getAddress()
                val api = networkService.kaspaRestApi.value ?: return@launch

                _currentUtxos.value = api.getUtxos(address)
            } catch (e: Exception) {
                Log.w("ChatViewModel", "UTXO refresh failed", e)
            }
        }
    }

    /** The account in use - never offered as a group member from the Address Book. */
    val activeAddress: String? get() = walletManager.activeAddressFlow.value

    fun setPaymentSource(index: Int?) {
        if (_paymentSourceIndex.value == index) return
        _paymentSourceIndex.value = index
        refreshSpendingUtxos()
    }

    /** Re-reads the payment source's coins into [spendingUtxos] (iOS
     *  `paymentFundingSourceAddress`: the chatting address, or the chosen spending address); the
     *  returned job completes when the read is done. Read fresh and reconciled, as the send reads
     *  them: coins a send or message from this app just spent stay out until that is in a block,
     *  and only confirmed, non-coinbase coins count (iOS d23e6f7a `withdrawalSpendableUtxos`). A
     *  read that fails is the fee's error, with Try Again (this again). */
    fun refreshSpendingUtxos(): kotlinx.coroutines.Job {
        val source = _paymentSourceIndex.value
        _paymentCoinsStatus.value = PaymentCoinsStatus(loading = true)
        return viewModelScope.launch {
            try {
                val address = if (source != null) walletManager.deriveSpendingAddress(source) else walletManager.getAddress()
                // A quantum source spends its mature mining rewards too (iOS 46bde0ad
                // `quantumSendSet`, audit 2026-12-01-2 L2); fetchUtxosOrThrow drops unripe ones.
                val quantumSource = source != null && com.kachat.app.services.WalletManager.isQuantumIndex(source)
                val utxos = walletEngine.fetchUtxosOrThrow(address)
                    .filter { (quantumSource || !it.utxoEntry.isCoinbase) && it.utxoEntry.blockDaaScore > 0 }
                // A refresh for a source that has since changed would price the wrong address.
                if (_paymentSourceIndex.value == source) {
                    _spendingUtxos.value = utxos
                    _paymentCoinsStatus.value = PaymentCoinsStatus()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Spending UTXO refresh failed", e)
                if (_paymentSourceIndex.value == source) {
                    _paymentCoinsStatus.value = PaymentCoinsStatus(
                        error = UserFacingError.message(e, appContext.getString(com.kachat.app.R.string.could_not_work_out_the_network_fee))
                    )
                }
            }
        }
    }

    /**
     * @param address Must always be a real kaspa: address — never a raw KNS domain
     * string, since it's used as the contact's primary key everywhere (sends,
     * encryption, etc.). Resolve a domain to its owning address first (see
     * [onCreateChatAddressChanged]) and pass the result here.
     * @param knsName The domain name to display, if this contact was added via KNS.
     *
     * [deliberate]: the user typed the address in (Create Chat) - their own other accounts are
     * allowed, only the account in use is refused (see ChatRepository.addContact). [onResult]
     * gets the refusal reason, or null when the contact was stored, so the caller can say why
     * where the user can see it instead of a tap that does nothing.
     */
    fun addContact(rawAddress: String, name: String?, knsName: String? = null, deliberate: Boolean = false, onResult: (String?) -> Unit = {}) {
        // The contact id is the lowercase address: an all-caps one (a compact QR code's
        // "KASPA:QR...", valid since iOS 83806b3d) is stored as the address it is.
        val address = if (com.kachat.app.util.KaspaAddress.hasAddressPrefix(rawAddress.trim()))
            com.kachat.app.util.KaspaAddress.normalizedCase(rawAddress.trim()) else rawAddress
        viewModelScope.launch {
            // A deliberate add is of the network the app runs on: a chat with the other network's
            // address is never read and is dropped on the next launch (iOS 218dc42, IOS-063).
            if (deliberate && !com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(address.trim())) {
                onResult(com.kachat.app.util.KaspaAddress.otherNetworkReason(address) ?: com.kachat.app.util.tr(R.string.rel5_invalid_address_format))
                return@launch
            }
            val existing = chatRepository.getContact(address)
            val stored = if (existing != null) {
                // If contact exists, update name if provided
                val updated = existing.copy(
                    alias = if (name.isNullOrBlank()) existing.alias else name,
                    knsName = knsName ?: existing.knsName
                )
                chatRepository.addContact(updated, deliberate = deliberate)
            } else {
                val newContact = ContactEntity(
                    id = address,
                    walletAddress = walletManager.getAddress(),
                    alias = if (name.isNullOrBlank()) null else name,
                    knsName = knsName,
                    publicKeyHex = null
                )
                chatRepository.addContact(newContact, deliberate = deliberate)
            }
            if (!stored) {
                onResult(
                    if (deliberate) "That is the account you are using - there is no one to talk to."
                    // in the reader's language (iOS 01f71184)
                    else com.kachat.app.util.tr(com.kachat.app.R.string.rs_own_account_not_contact)
                )
                return@launch
            }
            onResult(null)
        }
    }

    // -------------------------------------------------------------------------
    // Group chats
    // -------------------------------------------------------------------------

    val groups = groupRepository.getGroups()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Groups with their latest message, for the Group Chats tab's list (mirrors [conversations]'
     * shape for 1:1 chats). Group messages are stored encrypted, so this used to subscribe to
     * every group's full message flow and decrypt all of it just to find the newest one and
     * count unread - per group, on every database emission, on the main thread. It now reads
     * [GroupRepository.getGroupSummary]: the count comes from SQL over the plaintext
     * `isOutgoing`/`blockTimestamp` columns, and exactly one message is decrypted per group.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val groupConversations: StateFlow<List<GroupConversation>> = groups.flatMapLatest { groupList ->
        if (groupList.isEmpty()) {
            flowOf(emptyList())
        } else {
            combine(groupList.map { group ->
                groupRepository.getGroupSummary(group.groupId, group.lastReadAt, group.isAdmin).map { summary ->
                    GroupConversation(group, summary.latestMessage, summary.unreadCount)
                }
            }) { conversations -> conversations.sortedByDescending { it.lastMessage?.blockTimestamp ?: 0L } }
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Unread messages across every group (iOS `totalGroupUnreadCount`): the Groups dock tab's
     *  count (iOS 64d63846). */
    val groupsUnreadCount: StateFlow<Int> = groupConversations.map { list -> list.sumOf { it.unreadCount.coerceAtLeast(0) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    /** The newest edit's text of each group's last message, by txid: the Chats list's group rows
     *  preview an edited message with its newest text (iOS 961fc05a `GroupChatRow.previewText`). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val groupPreviewEdits: StateFlow<Map<String, String>> = groupConversations
        .map { list -> list.mapNotNull { it.lastMessage?.txId?.takeIf { id -> id.isNotEmpty() } }.sorted() }
        .distinctUntilChanged()
        .flatMapLatest { ids -> groupRepository.lastMessageEditTexts(ids) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** The newest edit's text of each 1:1 chat's last message, by txid: the Chats list's rows
     *  preview an edited message with its newest text (iOS 961fc05a `previewEditsByTxId`). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val chatPreviewEdits: StateFlow<Map<String, String>> = conversations
        .map { list -> list.mapNotNull { it.lastMessage?.id?.takeIf { id -> id.isNotEmpty() } }.sorted() }
        .distinctUntilChanged()
        .flatMapLatest { ids -> chatRepository.lastMessageEditTexts(ids) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** The 1:1 chats one of whose messages matches the Chats search (iOS ChatListView). */
    suspend fun contactIdsWithMessageMatching(query: String): Set<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptySet()
        return runCatching { chatRepository.contactIdsWithMessageContaining(q) }
            .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptySet() }
    }

    /**
     * The groups a chat-list search matches, as iOS's Select All counts them
     * (ChatListView.displayedGroups): the group's name, any member's name you gave them or their
     * address, or any of its messages (up to 4 KB each). Broader than the circles row, which
     * matches the name alone - so Select All while searching picks the same groups on both.
     */
    suspend fun groupIdsMatchingSearch(groups: List<com.kachat.app.models.GroupEntity>, query: String): Set<String> {
        val q = query.trim()
        if (q.isEmpty()) return groups.map { it.groupId }.toSet()
        val aliases = chatRepository.getContacts().first().associate { it.id to it.alias }
        return groups.filter { group ->
            group.name.contains(q, ignoreCase = true) ||
                groupRepository.membersOf(group).any { member ->
                    aliases[member.address]?.contains(q, ignoreCase = true) == true ||
                        member.address.contains(q, ignoreCase = true)
                } ||
                groupRepository.anyMessageContains(group.groupId, q)
        }.map { it.groupId }.toSet()
    }

    /** What a typed name points to on every service, .kachat first - the primary answer and the
     *  "Other domains" (iOS 6ac48a7). */
    suspend fun resolveEverywhere(input: String): List<com.kachat.app.services.NameResolution> =
        runCatching { nameServices.resolveEverywhere(input) }.getOrDefault(emptyList())

    private val _isCreatingGroup = MutableStateFlow(false)
    val isCreatingGroup: StateFlow<Boolean> = _isCreatingGroup.asStateFlow()

    private val _createGroupError = MutableStateFlow<String?>(null)
    val createGroupError: StateFlow<String?> = _createGroupError.asStateFlow()

    /** Any address not already a contact is auto-added, matching [addContact]'s own-or-create behavior. */
    fun createGroupChat(
        name: String,
        addresses: List<String>,
        /** Compressed JPEG hex picked during creation - pushed once the group has an id. */
        photoHex: String? = null,
        /** The steps of creating it, for the progress sheet - given once, before the first one. */
        onProgress: (GroupActionProgress) -> Unit = {},
        /** Called once every step is over; the screen opens the group when Done is tapped. */
        onCreated: (String) -> Unit,
    ) {
        val trimmedName = name.trim()
        // An all-caps address (a compact QR code's) is the lowercase address (iOS 83806b3d).
        val trimmedAddresses = addresses.map { it.trim().let { a -> if (com.kachat.app.util.KaspaAddress.hasAddressPrefix(a)) com.kachat.app.util.KaspaAddress.normalizedCase(a) else a } }.filter { it.isNotEmpty() }
        if (trimmedName.isEmpty()) {
            _createGroupError.value = com.kachat.app.util.tr(R.string.rel5_enter_group_name)
            return
        }
        if (trimmedAddresses.isEmpty()) {
            _createGroupError.value = com.kachat.app.util.tr(R.string.rel5_add_one_member)
            return
        }
        val invalid = trimmedAddresses.firstOrNull { !com.kachat.app.util.KaspaAddress.isValid(it) }
        if (invalid != null) {
            // iOS AddContactView.createGroupChat: KasiaError.invalidAddress's text.
            _createGroupError.value = com.kachat.app.util.tr(R.string.rel5_invalid_address_format)
            return
        }
        // A member is added deliberately, and a deliberate add is of the network the app runs on:
        // the other network's address is the same key on another chain, its chat is never read
        // and is dropped on the next launch (iOS ContactsManager.addContact, IOS-063 - creating
        // the group fails there).
        trimmedAddresses.firstOrNull { !com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(it) }?.let { other ->
            _createGroupError.value = com.kachat.app.util.KaspaAddress.otherNetworkMessageRes(other)
                ?.let { appContext.getString(it) } ?: com.kachat.app.util.tr(R.string.rel5_invalid_address_format)
            return
        }

        _isCreatingGroup.value = true
        _createGroupError.value = null
        viewModelScope.launch {
            // The steps the progress sheet shows: setting up, each invite, the recovery copy, the
            // photo (iOS AddContactView.createGroupChat, owner 2026-11-24).
            val progress = run {
                val steps = mutableListOf(GroupActionProgress.Step(GroupActionStep.SET_UP, appContext.getString(R.string.ga54_setting_up_group)))
                for (address in trimmedAddresses) {
                    steps += GroupActionProgress.Step(address, appContext.getString(R.string.ga54_inviting, groupActionName(address)))
                }
                steps += GroupActionProgress.Step(GroupActionStep.RECOVERY_COPY, appContext.getString(R.string.ga54_saving_recovery_copy))
                if (!photoHex.isNullOrEmpty()) {
                    steps += GroupActionProgress.Step(GroupActionStep.PHOTO, appContext.getString(R.string.ga54_adding_group_photo))
                }
                GroupActionProgress(appContext.getString(R.string.ga54_creating, trimmedName), steps)
            }
            onProgress(progress)
            try {
                // A member who is not a contact yet is added deliberately: the user typed them
                // in, as iOS's group creation does (addContact without isAutoAdded).
                val contacts = trimmedAddresses.map { address ->
                    chatRepository.getContact(address) ?: ContactEntity(
                        id = address,
                        walletAddress = walletManager.getAddress(),
                        alias = null,
                        knsName = null,
                        publicKeyHex = null
                    ).also { chatRepository.addContact(it, deliberate = true) }
                }
                val group = groupRepository.createGroup(trimmedName, contacts) { key, phase ->
                    withContext(Dispatchers.Main) { progress.apply(key, phase, ::groupActionError) }
                }
                // Best effort: a failed photo send must not undo a group that was created
                // successfully - the admin can set it again from Group Info.
                if (!photoHex.isNullOrEmpty()) {
                    progress.set(GroupActionStep.PHOTO, GroupActionProgress.State.Working)
                    runCatching { groupRepository.setGroupPhoto(group.groupId, photoHex) }
                        .onSuccess { progress.set(GroupActionStep.PHOTO, GroupActionProgress.State.Done) }
                        .onFailure { progress.set(GroupActionStep.PHOTO, GroupActionProgress.State.Failed(groupActionError(it))) }
                }
                _isCreatingGroup.value = false
                progress.finish(appContext.getString(R.string.ga54_not_sent))
                onCreated(group.groupId)
            } catch (e: Exception) {
                _isCreatingGroup.value = false
                val message = UserFacingError.message(e, "Failed to create group")
                progress.finish(message)
                _createGroupError.value = message
            }
        }
    }

    /** A person in a group action's steps: their name, else the short address (iOS
     *  `contactsManager.displayName` ?? `Contact.generateDefaultAlias`). */
    private suspend fun groupActionName(address: String): String =
        chatRepository.getContact(address)?.displayName ?: com.kachat.app.models.addressDisplayName(address)

    /** A failed step's line (iOS `error.localizedDescription`). */
    private fun groupActionError(error: Throwable): String =
        UserFacingError.message(error, appContext.getString(R.string.ga54_not_sent))

    /**
     * Ticks once a minute so expiring system lines drop out of an open thread on their own,
     * rather than on the next unrelated emission.
     */
    private val systemLineClock = flow {
        while (true) {
            emit(System.currentTimeMillis())
            kotlinx.coroutines.delay(60_000)
        }
    }

    fun getGroupMessages(groupId: String) = groupRepository.getMessages(groupId)
        .combine(groupHiddenMembers) { messages, hidden ->
            messages.filter { it.senderAddress == null || "$groupId|${it.senderAddress}" !in hidden }
        }
        .combine(systemLineClock) { messages, now ->
            // Membership/rename/photo lines are news only while they are recent.
            messages.filterNot { it.isExpiredSystemMessage(now) }
        }
        // The filters walk the whole group history on every change and every minute: off the
        // main thread, and the minute tick's unchanged list never reaches it (audit 2026-11-27
        // Smoothness S1).
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)

    /** Drops expired system lines from the database for one group - called when it is opened. */
    fun pruneExpiredGroupSystemMessages(groupId: String) {
        viewModelScope.launch {
            runCatching { groupRepository.pruneExpiredSystemMessages(groupId) }
        }
    }

    // The group message currently being replied to (long-press menu on its bubble to set this),
    // shown as a banner above the compose field — taken as the reply sends ([takeGroupReply]).
    // Mirrors [_replyingTo]'s shape for 1:1 chats.
    private val _groupReplyingTo = MutableStateFlow<com.kachat.app.repository.GroupMessage?>(null)
    val groupReplyingTo: StateFlow<com.kachat.app.repository.GroupMessage?> = _groupReplyingTo.asStateFlow()

    fun startGroupReplyTo(message: com.kachat.app.repository.GroupMessage) {
        _groupReplyingTo.value = message
    }

    fun cancelGroupReply() {
        _groupReplyingTo.value = null
    }

    fun getGroupReactions(groupId: String) = groupRepository.getReactions(groupId)

    fun getGroupEdits(groupId: String) = groupRepository.getEdits(groupId)

    // The group message whose text the composer is editing (one of your own), shown as a banner
    // above the compose field. Mutually exclusive with [_groupReplyingTo], as on iOS.
    private val _groupEditingMessage = MutableStateFlow<com.kachat.app.repository.GroupMessage?>(null)
    val groupEditingMessage: StateFlow<com.kachat.app.repository.GroupMessage?> = _groupEditingMessage.asStateFlow()

    fun startGroupEditing(message: com.kachat.app.repository.GroupMessage) {
        _groupReplyingTo.value = null
        _groupEditingMessage.value = message
    }

    fun cancelGroupEditing() {
        _groupEditingMessage.value = null
    }

    /** Edits one of this wallet's own group messages - see [GroupRepository.sendGroupEdit]. */
    fun sendGroupEdit(groupId: String, targetTxId: String, text: String, onError: (String) -> Unit = {}) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (_groupEditingMessage.value.let { it != null && it.groupId == groupId && it.txId == targetTxId }) _groupEditingMessage.value = null
        viewModelScope.launch {
            try {
                groupRepository.sendGroupEdit(targetTxId, groupId, clean)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error sending group edit", e)
                onError(UserFacingError.message(e, "Edit failed"))
            }
        }
    }

    /**
     * Reacts to [targetTxId] with [emoji] ("add"), or removes this wallet's existing reaction on
     * it ("remove"). Mirrors [sendReaction] for 1:1 chats - see [GroupRepository.sendGroupReaction].
     */
    fun sendGroupReaction(groupId: String, targetTxId: String, emoji: String, action: String) {
        viewModelScope.launch {
            try {
                groupRepository.sendGroupReaction(targetTxId, groupId, emoji, action)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error sending group reaction", e)
            }
        }
    }

    /** Retries a group reaction whose send previously failed - re-attempts the stored add/remove. */
    fun retryGroupReaction(groupId: String, targetTxId: String, emoji: String, action: String) {
        sendGroupReaction(groupId, targetTxId, emoji, action)
    }

    // -------------------------------------------------------------------------
    // Group hide/mute/mentions-only - mirrors iOS's GroupChatService equivalents.
    // -------------------------------------------------------------------------

    val groupHiddenMembers: StateFlow<Set<String>> = settings.groupHiddenMembers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val groupMutedMembers: StateFlow<Set<String>> = settings.groupMutedMembers
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val groupMentionsOnly: StateFlow<Set<String>> = settings.groupMentionsOnly
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val groupSilent: StateFlow<Set<String>> = settings.groupSilent
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    fun isGroupMemberMuted(groupId: String, address: String) = "$groupId|$address" in groupMutedMembers.value
    fun isGroupMentionsOnly(groupId: String) = com.kachat.app.util.MentionsFeature.ENABLED && groupId in groupMentionsOnly.value

    /** Groups currently being force-refreshed, so the button can show progress and refuse a second tap. */
    private val _refreshingGroupIds = MutableStateFlow<Set<String>>(emptySet())
    val refreshingGroupIds: StateFlow<Set<String>> = _refreshingGroupIds.asStateFlow()

    /**
     * Live state for [refreshGroup]'s progress sheet: which group, what it is doing, and - once
     * finished - how many messages the rebuild recovered. Null while idle.
     */
    data class GroupRefreshState(
        val groupId: String,
        val phase: com.kachat.app.repository.GroupRepository.GroupRefreshPhase?,
        val recovered: Int? = null,
        val rejections: com.kachat.app.repository.GroupRepository.GroupRefreshRejections? = null,
    ) {
        /** What it is doing, in the reader's language (iOS 01f71184: the phase labels and
         *  "Starting" were English in every language). */
        fun label(context: android.content.Context): String = when (val p = phase) {
            is com.kachat.app.repository.GroupRepository.GroupRefreshPhase.Invites -> context.getString(com.kachat.app.R.string.rs_group_refresh_invites)
            is com.kachat.app.repository.GroupRepository.GroupRefreshPhase.Control -> context.getString(com.kachat.app.R.string.rs_group_refresh_control)
            is com.kachat.app.repository.GroupRepository.GroupRefreshPhase.Messages -> context.getString(com.kachat.app.R.string.rs_group_refresh_messages, p.done, p.total)
            is com.kachat.app.repository.GroupRepository.GroupRefreshPhase.Rebuilding -> context.getString(com.kachat.app.R.string.rs_group_refresh_decrypting)
            null -> context.getString(com.kachat.app.R.string.initial_sync_starting)
        }
    }

    private val _groupRefreshState = MutableStateFlow<GroupRefreshState?>(null)
    val groupRefreshState: StateFlow<GroupRefreshState?> = _groupRefreshState.asStateFlow()

    fun clearGroupRefreshState() { _groupRefreshState.value = null }

    /** Re-fetches one group from the start - see GroupRepository.forceRefreshGroup. */
    fun refreshGroup(groupId: String) {
        if (groupId in _refreshingGroupIds.value) return
        viewModelScope.launch {
            _refreshingGroupIds.value = _refreshingGroupIds.value + groupId
            _groupRefreshState.value = GroupRefreshState(groupId, null)
            try {
                val recovered = groupRepository.forceRefreshGroup(groupId) { phase ->
                    _groupRefreshState.value = GroupRefreshState(groupId, phase)
                }
                _groupRefreshState.value = GroupRefreshState(
                    groupId, null, recovered = maxOf(0, recovered),
                    rejections = groupRepository.lastRefreshRejections,
                )
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Group refresh failed", e)
                _groupRefreshState.value = GroupRefreshState(groupId, null, recovered = 0)
            } finally {
                _refreshingGroupIds.value = _refreshingGroupIds.value - groupId
            }
        }
    }

    fun setGroupSilent(groupId: String, enabled: Boolean) {
        viewModelScope.launch { settings.setGroupSilent(groupId, enabled) }
    }

    /**
     * Group Chats' pins for [walletAddress], newest first (iOS a53d343 `loadPins`). The first
     * time, the groups pinned in the old Chats circles row carry over, in the same order.
     */
    fun groupPins(walletAddress: String): Flow<List<String>> =
        settings.groupPins(walletAddress).map { saved ->
            saved ?: settings.chatCirclePins(walletAddress).first()
                .filter { it.startsWith("g:") }
                .map { it.removePrefix("g:") }
                .also { settings.setGroupPins(walletAddress, it) }
        }

    /** Pins a group (newest pin first) or unpins it; returns whether it is pinned now, for the
     *  toast (iOS a53d343 `togglePin`). */
    suspend fun toggleGroupPin(walletAddress: String, groupId: String): Boolean {
        val pins = groupPins(walletAddress).first()
        val pinned = groupId !in pins
        settings.setGroupPins(walletAddress, if (pinned) listOf(groupId) + pins else pins - groupId)
        return pinned
    }

    /** Deleted groups leave the pins with them (iOS a53d343 `deleteGroups`). */
    suspend fun unpinGroups(walletAddress: String, groupIds: Collection<String>) {
        val pins = groupPins(walletAddress).first()
        if (pins.any { it in groupIds }) settings.setGroupPins(walletAddress, pins.filterNot { it in groupIds })
    }

    /** The public rooms pinned up into the Chats circles row (room names), newest pin first, per
     *  wallet (iOS 2026-11-23 `kachat_room_pins_<wallet>`). */
    fun roomPins(walletAddress: String): Flow<List<String>> = settings.roomPins(walletAddress)

    /** Pins a room up into the row (newest pin first) or unpins it; returns whether it is pinned
     *  now, for the toast (iOS `toggleRoomPin`). */
    suspend fun toggleRoomPin(walletAddress: String, channelName: String): Boolean {
        val pins = settings.roomPins(walletAddress).first()
        val pinned = channelName !in pins
        settings.setRoomPins(walletAddress, if (pinned) listOf(channelName) + pins else pins - channelName)
        return pinned
    }

    /** A room switched off or deleted loses its pin, so it comes back in the list, not the row
     *  (iOS `dropRoomPin`). */
    fun dropRoomPin(walletAddress: String, channelName: String) {
        viewModelScope.launch {
            val pins = settings.roomPins(walletAddress).first()
            if (channelName in pins) settings.setRoomPins(walletAddress, pins - channelName)
        }
    }

    /** Takes deleted chats' pins ("c:<address>") out of the Chats circles row (iOS 7abc06e). */
    suspend fun unpinChatCircles(walletAddress: String, ids: Collection<String>) {
        val pins = settings.chatCirclePins(walletAddress).first()
        if (pins.any { it in ids }) settings.setChatCirclePins(walletAddress, pins.filterNot { it in ids })
    }

    /** The Chats circles row's pins for [walletAddress], in order (iOS a062577 `circlePins`). */
    fun chatCirclePins(walletAddress: String): Flow<List<String>> = settings.chatCirclePins(walletAddress)

    /**
     * Pins a circle ("b:<bot>" / "c:<chat>") - newest pin first - or unpins it.
     * Returns whether it is pinned now, for the toast (iOS a062577 `toggleCirclePin`).
     */
    suspend fun toggleChatCirclePin(walletAddress: String, id: String): Boolean {
        val pins = settings.chatCirclePins(walletAddress).first()
        val pinned = id !in pins
        settings.setChatCirclePins(walletAddress, if (pinned) listOf(id) + pins else pins - id)
        return pinned
    }

    fun hideGroupMember(groupId: String, address: String) {
        viewModelScope.launch { settings.hideGroupMember(groupId, address) }
    }

    fun unhideGroupMember(groupId: String, address: String) {
        viewModelScope.launch { settings.unhideGroupMember(groupId, address) }
    }

    fun muteGroupMember(groupId: String, address: String) {
        viewModelScope.launch { settings.muteGroupMember(groupId, address) }
    }

    fun unmuteGroupMember(groupId: String, address: String) {
        viewModelScope.launch { settings.unmuteGroupMember(groupId, address) }
    }

    fun setGroupMentionsOnly(groupId: String, enabled: Boolean) {
        viewModelScope.launch { settings.setGroupMentionsOnly(groupId, enabled) }
    }

    fun markGroupRead(groupId: String) {
        viewModelScope.launch { groupRepository.markGroupRead(groupId) }
    }

    /** Bulk "Mark as Read" for multi-selected groups in the Group Chats tab — mirrors [markContactsAsRead]'s shape. */
    fun markGroupsAsRead(groupIds: Collection<String>) {
        viewModelScope.launch { groupIds.forEach { groupRepository.markGroupRead(it) } }
    }

    /** Bulk "Mark as Unread" for multi-selected groups in the Group Chats tab — mirrors [markContactsAsUnread]'s shape. */
    fun markGroupsAsUnread(groupIds: Collection<String>) {
        viewModelScope.launch { groupIds.forEach { groupRepository.markGroupUnread(it) } }
    }

    /** [reply] in the shared envelope around [text], so the quote survives even if the original
     *  message is later pruned; [text] itself when it's no reply. */
    private fun groupPayload(text: String, reply: com.kachat.app.repository.GroupMessage?): String =
        if (reply == null) text
        // iOS MessageReplyCodec.previewText: never raw JSON or a share URL in the quote
        else MessageReply.encode(
            replyToId = reply.txId, replyToSender = reply.senderAddress ?: "",
            replyToPreview = MessageReply.previewText(reply.content), text = text,
        )

    /** [groupPayload] for a photo or voice note of [bytes]: without the quote when both wouldn't fit. */
    private fun groupMediaPayload(json: String, reply: com.kachat.app.repository.GroupMessage?, bytes: ByteArray): String =
        groupPayload(json, reply?.takeIf { MessageReply.carriesMedia(bytes.size, forGroup = true) })

    /** The group composer's send. [onNotSealed]: it was never sealed, so never sent or kept - the
     *  composer can have the text back (iOS f5def5c8 `NotSealedError`, audit 2026-12-05 L9). */
    fun sendGroupMessage(text: String, groupId: String, onNotSealed: () -> Unit = {}, onError: (String) -> Unit = {}, feeScale: Double = 1.0) {
        // Only a reply started in this group: another group's never wraps this text.
        val reply = takeGroupReply(groupId)
        // The fee pill's custom fee pays for this text and is used up by it, as in 1:1 (iOS
        // GroupChatDetailView `sendGroupMessage(feeOverride:)`), capped when it was set
        // (MessageFeeLimit). Only this group's. Else its speed, priced from the sealed message
        // when it goes (iOS 7d3fc478 `feeScale`, audit 2026-12-08 M6).
        val feeRate = takeFeeRateOverride(ConversationOwnership.group(groupId)) ?: com.kachat.app.util.FeeSpeed.rate(feeScale)
        viewModelScope.launch {
            try {
                groupRepository.sendGroupMessage(groupPayload(text, reply), groupId, feeRateOverride = feeRate)
            } catch (e: Exception) {
                val notSealed = e as? com.kachat.app.repository.GroupNotSealedException
                onError(UserFacingError.message(notSealed?.cause ?: e, "Failed to send"))
                if (notSealed != null) onNotSealed()
            }
        }
    }

    /**
     * Adds several members one at a time - each [GroupRepository.addMember] rotates the epoch and
     * redistributes the new root, so they MUST run sequentially (a concurrent pair would both read
     * the same current epoch and collide). Mirrors iOS's serial add loop. Reports how many were
     * added and how many failed once the whole batch is done.
     *
     * Takes addresses rather than contacts so someone who is not in the address book can still be
     * invited: a group invite is encrypted to a public key decoded from the address itself, so
     * there is no handshake or prior chat to require. Mints the contact on the way through,
     * exactly as [createGroupChat] does for a brand-new group.
     */
    fun addGroupMembers(
        addresses: List<String>,
        groupId: String,
        /**
         * Fires as each member lands, so the UI can say which one it is on.
         *
         * Every added member rotates the epoch and sends two control transactions to EVERY
         * member, so adding three people to a group of twelve is around eighty transactions,
         * serialised, each waiting for the previous one's change to settle. That is minutes of
         * real work behind what used to be a dialog with no progress and no way out - reported
         * as the screen being stuck, and force-quitting mid-distribution is exactly how a group
         * ends up with some members holding the new root and some the old.
         */
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        /** The steps of adding, for the progress sheet (iOS AddGroupMembersView.addSelected,
         *  owner 2026-11-24): who is being added and which member the new key is going to. Given
         *  once, before the first add; finished when the last one is over. */
        onSteps: (GroupActionProgress) -> Unit = {},
        onResult: (added: Int, failed: Int) -> Unit,
    ) {
        viewModelScope.launch {
            var added = 0
            var failed = 0
            val steps = addresses.map { address ->
                GroupActionProgress.Step(address, appContext.getString(R.string.ga54_adding, groupActionName(address)))
            }
            val progress = GroupActionProgress(
                if (addresses.size == 1) appContext.getString(R.string.ga54_adding_one_member)
                else appContext.getString(R.string.ga54_adding_n_members, addresses.size),
                steps,
            )
            onSteps(progress)
            onProgress(0, addresses.size)
            for (address in addresses) {
                progress.set(address, GroupActionProgress.State.Working)
                // the members the new key goes to, counted as it goes
                val myAddress = walletManager.getAddress()
                val roster = runCatching {
                    groupRepository.getGroups().first().firstOrNull { it.groupId == groupId }?.let { groupRepository.membersOf(it) }
                }.getOrNull().orEmpty()
                val keyTotal = roster.count { it.address != myAddress } + 1
                var sent = 0
                val report: com.kachat.app.models.GroupActionReport = { _, phase ->
                    if (phase == com.kachat.app.models.GroupActionPhase.Started) {
                        sent++
                        val detail = appContext.getString(R.string.ga54_sending_group_key, minOf(sent, keyTotal), keyTotal)
                        withContext(Dispatchers.Main) { progress.setDetail(address, detail) }
                    }
                }
                try {
                    val contact = chatRepository.getContact(address) ?: ContactEntity(
                        id = address,
                        walletAddress = walletManager.getAddress(),
                        alias = null,
                        knsName = null,
                        publicKeyHex = null
                    ).also { chatRepository.addContact(it) }
                    groupRepository.addMember(contact, groupId, report)
                    added++
                    progress.set(address, GroupActionProgress.State.Done)
                } catch (e: com.kachat.app.repository.GroupPhotoNotDeliveredException) {
                    // added, and the key went out: only the photo missed some members (iOS 1c54aa68, audit 2026-12-10-5 L5)
                    added++
                    progress.set(address, GroupActionProgress.State.Done, detail = e.message)
                } catch (e: Exception) {
                    failed++
                    progress.set(address, GroupActionProgress.State.Failed(groupActionError(e)))
                }
                onProgress(added + failed, addresses.size)
            }
            progress.finish(appContext.getString(R.string.ga54_not_sent))
            onResult(added, failed)
        }
    }

    fun removeGroupMember(member: com.kachat.app.models.GroupMember, groupId: String, onResult: (Boolean, String?) -> Unit) {
        viewModelScope.launch {
            try {
                groupRepository.removeMember(member, groupId)
                onResult(true, null)
            } catch (e: Exception) {
                onResult(false, e.message)
            }
        }
    }

    fun deleteGroupChat(groupId: String) {
        viewModelScope.launch {
            groupRepository.deleteGroup(groupId)
        }
    }

    /** Multi-select bulk delete — mirrors markGroupsAsRead/markGroupsAsUnread's Collection shape. */
    fun deleteGroupChats(groupIds: Collection<String>) {
        viewModelScope.launch {
            groupIds.forEach { groupRepository.deleteGroup(it) }
        }
    }

    /** Groups this wallet was added to and hasn't answered, newest first - they wait in Message
     *  Requests (iOS `pendingGroupInvites`, bfe9f022). */
    val pendingGroupInvites: StateFlow<List<com.kachat.app.models.PendingGroupInvite>> =
        groupRepository.getPendingGroupInvites()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Joins now; the answer and the group's history follow. A send that can't go yet is retried
     *  at the next catch-up. */
    /** [onDone] (main thread) once the group is stored, true, or the accept failed, false: Accept then opens the group
     *  in Chats, as a 1:1 request's does (iOS 1c54aa68, audit 2026-12-10-4 M7). */
    fun acceptGroupInvite(invite: com.kachat.app.models.PendingGroupInvite, onDone: ((joined: Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            var told = false
            fun tell(joined: Boolean) {
                if (told) return
                told = true
                onDone?.let { done -> viewModelScope.launch(Dispatchers.Main) { done(joined) } }
            }
            try {
                groupRepository.acceptGroupInvite(invite) { tell(true) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w("ChatViewModel", "Accepting a group invite failed", e)
            }
            tell(false)
        }
    }

    /** Never offered again; the group hears you declined. Retried like an accept. */
    fun rejectGroupInvite(invite: com.kachat.app.models.PendingGroupInvite) {
        viewModelScope.launch {
            try { groupRepository.rejectGroupInvite(invite) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Log.w("ChatViewModel", "Rejecting a group invite failed", e)
            }
        }
    }

    /** Member address -> "invited" or "declined", for a group's member rows. */
    fun groupInviteStatuses(groupId: String) = groupRepository.getGroupInviteStatuses(groupId)

    /** The message a group reply quotes, from the store (iOS 1c54aa68 `loadStoredOriginal`); null when not held. */
    suspend fun groupStoredOriginal(groupId: String, txId: String) = groupRepository.storedOriginal(groupId, txId)

    /** Members a membership change still owes the group's key, for Group Info's "Not delivered" (iOS 1c54aa68). */
    fun groupUndeliveredMembers(groupId: String) = groupRepository.undeliveredMembers(groupId)

    /** Deletes individual messages from a group, this device only - local-only, never on-chain.
     *  Used by GroupChatThreadScreen's message multi-select "Delete". [groupId] isn't needed by
     *  the delete itself (txId + wallet address alone identify a group message row) but is kept
     *  in the signature to mirror deleteMessages(contactId:)'s 1:1 shape and leave room for a
     *  future per-group scoping need without another signature change. */
    fun deleteGroupMessages(groupId: String, messageIds: Collection<String>) {
        viewModelScope.launch { groupRepository.deleteMessages(messageIds) }
    }

    fun renameGroup(groupId: String, newName: String, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            try {
                groupRepository.renameGroup(groupId, newName)
            } catch (e: Exception) {
                onError(UserFacingError.message(e, "Failed to rename group"))
            }
        }
    }

    /** Re-broadcast the group invite to every member (admin) - retries invites that failed to send. */
    fun resendGroupInvites(groupId: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            try { groupRepository.resendInvites(groupId); onResult(appContext.getString(com.kachat.app.R.string.c54_invites_resent_all)) }
            catch (e: Exception) { onResult(UserFacingError.message(e, "Failed to resend invites")) }
        }
    }

    /** Admin: set (photoHex = compressed-JPEG hex) or clear (photoHex = "") the group photo. */
    fun setGroupPhoto(groupId: String, photoHex: String, onResult: (String?) -> Unit = {}) {
        viewModelScope.launch {
            try { groupRepository.setGroupPhoto(groupId, photoHex); onResult(null) }
            catch (e: Exception) { onResult(UserFacingError.message(e, "Failed to update group photo")) }
        }
    }

    /** Re-broadcast the group invite to ONE member (admin) - a targeted retry. */
    fun resendGroupInviteToMember(groupId: String, address: String, onResult: (String) -> Unit = {}) {
        viewModelScope.launch {
            try { groupRepository.resendInviteToMember(groupId, address); onResult(appContext.getString(com.kachat.app.R.string.c54_invite_resent)) }
            catch (e: Exception) { onResult(UserFacingError.message(e, "Failed to resend invite")) }
        }
    }

    /** Re-sends a failed group message IN PLACE (text, photo and audio alike): the failed row is
     *  reused as the pending placeholder and swapped for the real row, rather than a second bubble
     *  appearing next to the failed one. The repository re-reads the live row, marks it Sending at
     *  once and ignores a second tap while a retry runs, so a double tap can't pay twice (iOS
     *  83806b3d, see GroupRepository.retryGroupMessages). */
    fun retryGroupMessage(groupId: String, content: String, failedTxId: String? = null) {
        viewModelScope.launch {
            try {
                if (failedTxId != null) {
                    groupRepository.retryGroupMessages(groupId, listOf(failedTxId to content))
                } else {
                    groupRepository.sendGroupMessage(content, groupId)
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error retrying group message", e)
            }
        }
    }

    /** Retry on a group's long voice note or multi-part photo: only its failed parts, in index
     *  order, one after another, stopping at the first that fails again; the parts after it stay
     *  failed (iOS 83806b3d `retryGroupVoiceNoteParts`). The rows are read live and all go
     *  Sending first, and a second tap while it runs does nothing. */
    fun retryGroupFailedParts(groupId: String, failedParts: List<com.kachat.app.repository.GroupMessage>) {
        val parts = failedParts.filter { it.isOutgoing }.map { it.txId to it.content }
        if (parts.isEmpty()) return
        viewModelScope.launch {
            try {
                groupRepository.retryGroupMessages(groupId, parts)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error retrying a group media part", e)
                com.kachat.app.ui.screens.IosToasts.error(UserFacingError.message(e, "Failed to send"))
            }
        }
    }

    /**
     * address -> avatar URL for GROUP members: the contact-cached avatar. KNS profiles left with
     * KNS (2026-11-23, iOS 518fdc8c); a member's .kachat picture is drawn by the screens.
     */
    val groupMemberAvatarsByAddress: StateFlow<Map<String, String?>> get() = contactAvatarsByAddress

    /**
     * address -> display name for GROUP members: the contact alias. The screens add each member's
     * .kachat name when they read this map (liveNameFor; iOS e52357d) - on a network with no
     * launched registry, that is the short address. A blank result falls through to the roster
     * displayName / shortened address at the call site.
     */
    val groupMemberNamesByAddress: StateFlow<Map<String, String>> get() = contactAliasesByAddress

    private val _knsResolvedAddress = MutableStateFlow<String?>(null)
    val knsResolvedAddress: StateFlow<String?> = _knsResolvedAddress.asStateFlow()

    /** The domain that resolved, as the lookup asked for it ("kaspasilver" typed bare becomes
     *  "kaspasilver.kas") - what the Create Chat screen says it resolved, matching iOS. */
    private val _knsResolvedDomain = MutableStateFlow<String?>(null)
    val knsResolvedDomain: StateFlow<String?> = _knsResolvedDomain.asStateFlow()

    private val _isResolvingKns = MutableStateFlow(false)
    val isResolvingKns: StateFlow<Boolean> = _isResolvingKns.asStateFlow()

    private val _knsError = MutableStateFlow<String?>(null)
    val knsError: StateFlow<String?> = _knsError.asStateFlow()

    private var knsResolveJob: Job? = null

    /** What the typed name points to on every name service (.kachat first), and which one the
     *  chat will use - the priority answer until a different one is picked under "Other
     *  domains" (iOS a0dbc15). */
    private val _nameResolutions = MutableStateFlow<List<com.kachat.app.services.NameResolution>>(emptyList())
    val nameResolutions: StateFlow<List<com.kachat.app.services.NameResolution>> = _nameResolutions.asStateFlow()
    private val _selectedResolutionTld = MutableStateFlow<com.kachat.app.services.NameServiceTLD?>(null)
    val selectedResolutionTld: StateFlow<com.kachat.app.services.NameServiceTLD?> = _selectedResolutionTld.asStateFlow()

    /** Call on every keystroke in the Create Chat address field - debounces, then looks a name
     *  (with or without its ending) up on every service at once. The chat goes to the priority
     *  answer - the ending typed, else .kachat, then .kas, .k, .kaspa - and the others are listed
     *  under "Other domains" to pick instead. */
    fun onCreateChatAddressChanged(input: String) {
        knsResolveJob?.cancel()
        _knsResolvedAddress.value = null
        _knsResolvedDomain.value = null
        _knsError.value = null
        _nameResolutions.value = emptyList()
        _selectedResolutionTld.value = null

        val typed = input.trim()
        if (!com.kachat.app.services.NameServicesClient.looksLikeName(typed)) {
            _isResolvingKns.value = false
            return
        }

        _isResolvingKns.value = true
        knsResolveJob = viewModelScope.launch {
            // Same 300ms debounce iOS types against.
            delay(300)
            val results = nameServices.resolveEverywhere(typed)
            _nameResolutions.value = results
            _isResolvingKns.value = false
            val primary = com.kachat.app.services.NameServicesClient.primary(results, typed)
            if (primary?.address != null) {
                selectNameResolution(primary)
            } else {
                // Deliberately does NOT set a name. A contact is only ever named when the user
                // types one; display falls through to the domain on its own.
                _knsError.value = com.kachat.app.services.NameServicesClient.notFoundMessage(appContext, typed, results)
            }
        }
    }

    /** Points the chat at [resolution] - the priority answer, or one picked under "Other domains". */
    fun selectNameResolution(resolution: com.kachat.app.services.NameResolution) {
        val address = resolution.address ?: return
        _selectedResolutionTld.value = resolution.tld
        _knsResolvedAddress.value = address
        _knsResolvedDomain.value = resolution.display
        _knsError.value = null
    }

    /**
     * Sends an on-chain message via WalletService. Inserts a "pending" placeholder
     * immediately (before the network call) so it shows up in the thread right away;
     * on success that placeholder is swapped for the real message (real tx id), on
     * failure it flips to "failed" in place and stays visible with a Retry option —
     * matches iOS ChatService+Conversations' optimistic send flow.
     */
    // The message currently being replied to (double-tap on its bubble to set this), shown as a
    // banner above the compose field — taken as the reply sends ([takeReply]).
    private val _replyingTo = MutableStateFlow<MessageEntity?>(null)
    val replyingTo: StateFlow<MessageEntity?> = _replyingTo.asStateFlow()

    /** The reply belongs to [message]'s chat (its contactId): only that chat shows and sends it. */
    fun startReplyTo(message: MessageEntity) {
        _replyingTo.value = message
    }

    fun cancelReply() {
        _replyingTo.value = null
    }

    // The message currently being edited (long-press > Edit on one of your own text bubbles),
    // shown as a banner above the compose field with the message's current text already in it.
    // Mirrors [_replyingTo]'s shape; the two are mutually exclusive, exactly like iOS's inputBar.
    private val _editingMessage = MutableStateFlow<MessageEntity?>(null)
    val editingMessage: StateFlow<MessageEntity?> = _editingMessage.asStateFlow()

    fun startEditing(message: MessageEntity) {
        _replyingTo.value = null
        _editingMessage.value = message
    }

    fun cancelEditing() {
        _editingMessage.value = null
    }

    /**
     * Edits one of this wallet's own text messages: applied locally at once (pending), then sent
     * as an edit envelope through the same [WalletService.sendKasiaMessage] pipeline a reaction
     * uses - never a visible bubble of its own. Sent (green check) or failed (red) follow, and
     * [onError] gets the failure's reason for the same toast a failed send shows.
     */
    fun sendEdit(contactId: String, target: MessageEntity, text: String, onError: (String) -> Unit = {}) {
        val clean = text.trim()
        if (clean.isEmpty() || target.direction != "sent" ||
            !com.kachat.app.util.MessageEdit.isEditable(target.plaintextBody) || target.contactId != contactId) return
        if (_editingMessage.value?.id == target.id) _editingMessage.value = null
        viewModelScope.launch {
            val owner = walletManager.getAddress()
            val now = System.currentTimeMillis()
            chatRepository.upsertOwnEdit(target.id, contactId, clean, null, now, deliveryStatus = "pending")
            try {
                val payload = com.kachat.app.util.MessageEdit.encode(target.id, clean)
                val result = walletService.sendKasiaMessage(contactId, payload, owner = owner)
                // The send can outlast the account; its results don't go in the next one (iOS 4f8e14bb).
                if (walletManager.getAddress() != owner) return@launch
                chatRepository.upsertOwnEdit(target.id, contactId, clean, result.txId, now, deliveryStatus = "sent")
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Edit of ${target.id.take(12)} failed: ${e.message}", e)
                if (walletManager.getAddress() != owner) return@launch
                chatRepository.upsertOwnEdit(target.id, contactId, clean, null, now, deliveryStatus = "failed")
                onError(UserFacingError.message(e, "Edit failed"))
            }
        }
    }

    /** [onError] gets the failure's reason; chess moves keep their own failed-move handling. Never a
     *  reply, and at the network's fee: those are the composer's ([sendComposerMessage]). */
    fun sendMessage(contactId: String, text: String, onError: ((String) -> Unit)? = null) {
        if (text.isEmpty()) return
        viewModelScope.launch { sendMessageAwait(contactId, text, onError) }
    }

    /** The composer's send: with the reply started in this chat and the fee pill's custom fee. A
     *  failure raises the chat's "Failed to Send" alert, as on iOS. */
    fun sendComposerMessage(contactId: String, text: String, feeScale: Double = 1.0) {
        if (text.isEmpty()) return
        val reply = takeReply(contactId)
        // a typed fee, else the text's speed: the network's rate times it, priced from the message it builds (iOS 7d3fc478
        // `sendShownMessage(feeScale:)`, audit 2026-12-08 M6)
        val feeRate = takeFeeRateOverride(ConversationOwnership.contact(contactId)) ?: com.kachat.app.util.FeeSpeed.rate(feeScale)
        // texts go out in the order sent: each one's submit waits for the one before it in this chat (iOS 7d3fc478, audit
        // 2026-12-08-3 M4); its bubble shows at once
        val key = contactId.lowercase()
        val before = composerSendChains[key]
        val job = viewModelScope.launch {
            sendMessageAwait(contactId, text, sendFailureAlert(contactId), replyTo = reply, feeRate = feeRate, after = before)
        }
        composerSendChains[key] = job
        job.invokeOnCompletion { composerSendChains.remove(key, job) }
    }

    /** Each chat's last composer text send, for [sendComposerMessage]'s order (audit 2026-12-08-3 M4). */
    private val composerSendChains = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** The fee rate (typed, or a speed's) each 1:1 send's first try went with, by its pending row, so
     *  Retry and a part's retry go with it (iOS 7d3fc478 `OutgoingMessageFees`, audit 2026-12-08-2 M2,
     *  -3 L2/L3). Forgotten once it went. */
    private val retryFeeRates = com.kachat.app.util.RetryFeeMemory()

    /**
     * The actual 1:1 send, awaitable and reporting success — [sendMessage] and [sendComposerMessage]
     * are its fire-and-forget wrappers, while the share-sheet compose sheet needs the outcome so it can
     * show progress/success and fall back to staging a draft when the send fails.
     */
    suspend fun sendMessageAwait(
        contactId: String,
        text: String,
        onError: ((String) -> Unit)? = null,
        /** What the composer is replying to ([takeReply]). Every other send (chess, a share) has
         *  none: never read [_replyingTo] here (iOS 7d1617b9, audit 2026-12-04 H1). */
        replyTo: MessageEntity? = null,
        /** The fee pill's custom fee, for the composer's text only: photos and voice notes don't pay
         *  it (iOS 83806b3d `feeIsAdjustable`). */
        feeRate: Long? = null,
        /** The account it was sent from, where something slow came first ([sendingAccount]). */
        owner: String? = null,
        /** The send before it in this chat: this one's submit waits for it, so texts land in the order sent (iOS
         *  7d3fc478, audit 2026-12-08-3 M4). */
        after: Job? = null,
    ): Boolean {
        if (text.isEmpty()) return false
        if (wasSentFromOtherAccount(owner, onError)) return false
        // Sending bumps this conversation to the top of the recency order the system share sheet
        // mirrors — promote it explicitly since the conversations flow only reorders after the
        // pending insert lands. Diffed inside refresh(), so repeat sends to the same top chat are free.
        shareShortcutsManager.refresh(conversations.value, promoteContactId = contactId)
        run {
            val pendingId = "pending_${java.util.UUID.randomUUID()}"
            // The account this send belongs to, for its row's every later write (audit C4).
            var rowOwner: String? = null
            try {
                val myAddress = walletManager.getAddress()
                rowOwner = myAddress
                val payload = if (replyTo != null) {
                    // iOS MessageReplyCodec.previewText: never raw JSON or a share URL in the quote
                    val preview = MessageReply.previewText(replyTo.plaintextBody)
                    val replyToSender = if (replyTo.direction == "sent") myAddress else contactId
                    MessageReply.encode(replyToId = replyTo.id, replyToSender = replyToSender, replyToPreview = preview, text = text)
                } else {
                    text
                }
                chatRepository.insertMessage(
                    MessageEntity(
                        id = pendingId,
                        contactId = contactId,
                        walletAddress = myAddress,
                        type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                        direction = "sent",
                        plaintextBody = payload,
                        encryptedPayload = "",
                        amountSompi = 0,
                        blockTimestamp = System.currentTimeMillis(),
                        deliveryStatus = "pending"
                    )
                )
                // its fee or speed kept by its row before it queues, for Retry (iOS 7d3fc478 `OutgoingMessageFees`, audit
                // 2026-12-08-2 M2, -4 L14)
                retryFeeRates.remember(feeRate, pendingId)

                // Encrypt + self-stash the message. Sending a message NEVER sends a handshake —
                // handshakes are only ever sent by an explicit user tap (sendHandshakeToNewContact).
                // The text before it first, sent or failed (audit 2026-12-08-3 M4).
                after?.join()
                refuseIfAccountChanged(myAddress)
                val result = walletService.sendKasiaMessage(contactId, payload, feeRateOverride = feeRate, owner = myAddress)
                retryFeeRates.forget(pendingId)

                // Merge-aware finalize: if a backup mirror import inserted the txId row first,
                // this merges into it (never a second copy) and always removes the placeholder.
                finalizeProvisional(
                    pendingId,
                    MessageEntity(
                        id = result.txId,
                        contactId = contactId,
                        walletAddress = myAddress,
                        type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                        direction = "sent",
                        plaintextBody = payload,
                        encryptedPayload = result.payloadHex,
                        amountSompi = 0,
                        blockTimestamp = System.currentTimeMillis(),
                        deliveryStatus = "sent"
                    )
                )
                return true
            } catch (unknown: com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed: never Retry (that could post it twice). The row takes the
                // transaction's own id and shows Not confirmed until its delivered copy arrives
                // (iOS d23e6f7a markSendUnconfirmed).
                Log.w("ChatViewModel", "Message send outcome unknown: marked not confirmed")
                retryFeeRates.forget(pendingId)
                finalizeUnconfirmedSend(pendingId, unknown.txId, rowOwner)
                onError?.invoke(UserFacingError.message(unknown, "Failed to send"))
                return false
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error sending message", e)
                rowOwner?.let { runCatching { chatRepository.updateMessageStatus(pendingId, "failed", walletAddress = it) } }
                onError?.invoke(UserFacingError.message(e, "Failed to send"))
                return false
            }
        }
    }

    /**
     * The share-sheet compose sheet's direct send: the (possibly edited) text first, then every
     * shared image, each as its own message through the exact same 1:1 pipeline the composer uses
     * (so Nextcloud media-send, photo quality presets, pending bubbles and delivery status all
     * behave identically). Returns true only when every part went out — the sheet stages the text
     * as a draft in that chat otherwise.
     */
    suspend fun sendSharedContent(contactId: String, text: String, imageUris: List<Uri>): Boolean {
        var allOk = true
        val owner = sendingAccount()
        if (text.isNotBlank() && !sendMessageAwait(contactId, text, owner = owner)) allOk = false
        for (uri in imageUris) {
            val bytes = prepareSharedImage(uri)
            if (bytes == null || !sendImageAwait(contactId, bytes, onError = null, owner = owner)) allOk = false
        }
        return allOk
    }

    /** One shared image as it goes when sent straight away: on chain at Low (iOS 7c5c22e3 - a
     *  share opened in the composer asks for a quality at Send instead). Shared, pasted and
     *  dropped photos go on chain - the on-chain-or-Nextcloud choice is only asked from the "+"
     *  sheet now that the "Send Media via Nextcloud" setting is gone (iOS 8b13460). */
    private suspend fun prepareSharedImage(uri: Uri): ByteArray? {
        return try {
            withContext(Dispatchers.Default) {
                ImagePrep.prepareForTier(appContext, uri, com.kachat.app.util.PhotoTier.LOW, forGroup = false).bytes
            }
        } catch (e: Exception) {
            Log.e("ChatViewModel", "Error preparing shared photo", e)
            null
        }
    }

    /**
     * Reacts to [targetTxId] with [emoji] ("add"), or removes the caller's existing reaction on
     * it ("remove"). Unlike [sendMessage], this never creates a visible pending bubble - the
     * reaction is applied to the local reactions table immediately (optimistic UI) and the actual
     * send happens in the background via the same [WalletService.sendKasiaMessage] pipeline any
     * other message uses.
     *
     * [onError] gets the failure's reason. The pill already turns red with a Retry, but the
     * error itself was only logged, so a reaction failing instantly on every attempt gave
     * nothing to go on - the thread shows it in the same toast a failed send uses (iOS).
     */
    fun sendReaction(contactId: String, targetTxId: String, emoji: String, action: String, onError: (String) -> Unit = {}) {
        viewModelScope.launch {
            val myAddress = walletManager.getAddress()
            if (action == "add") {
                // Optimistically pending (no icon) - flips to sent (green checkmark) once the send
                // succeeds below, or failed (red error + Retry) in the catch.
                chatRepository.upsertReaction(targetTxId, myAddress, contactId, emoji, null, System.currentTimeMillis(), deliveryStatus = "pending")
            } else {
                chatRepository.removeReaction(targetTxId, myAddress)
            }
            try {
                val payload = MessageReaction.encode(targetTxId, emoji, action)
                val result = walletService.sendKasiaMessage(contactId, payload, owner = myAddress)
                // The send can outlast the account; its results don't go in the next one (iOS 4f8e14bb).
                if (walletManager.getAddress() != myAddress) return@launch
                if (action == "add") {
                    chatRepository.upsertReaction(targetTxId, myAddress, contactId, emoji, result.txId, System.currentTimeMillis())
                }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Reaction $action $emoji on ${targetTxId.take(12)} failed: ${e.message}", e)
                if (walletManager.getAddress() != myAddress) return@launch
                // Flag failed so the pill shows the red error icon and a Retry appears under the
                // message. A failed "remove" restores the optimistically-deleted reaction (marked
                // failed) so it isn't silently lost; Retry re-attempts the change.
                chatRepository.upsertReaction(targetTxId, myAddress, contactId, emoji, null, System.currentTimeMillis(), deliveryStatus = "failed", failedAction = action)
                onError(UserFacingError.message(e, "Reaction failed"))
            }
        }
    }

    /** Retries a 1:1 reaction whose send previously failed - re-attempts the stored add/remove. */
    fun retryReaction(contactId: String, targetTxId: String, emoji: String, action: String, onError: (String) -> Unit = {}) {
        sendReaction(contactId, targetTxId, emoji, action, onError)
    }

    // -------------------------------------------------------------------------
    // Chess — "Play Chess" 1:1 feature. Each action is just a JSON envelope (see ChessMessage.kt)
    // sent through the exact same sendMessage() pipeline as text, the same way VoiceMessage/
    // ImageMessage don't have their own send path either. Never a reply: only the composer's are.
    // -------------------------------------------------------------------------

    /** Starting a new game always supersedes whichever one is currently active against this
     *  contact - only one active chess game per contact is allowed, so an existing in-progress/
     *  pending-response game is auto-resigned first rather than left orphaned alongside a second
     *  one. Looks up the contact's messages fresh (rather than relying on a UI-side cache) so this
     *  check is correct even right after the very latest message. */
    fun startChessGame(contactId: String, tcMinutes: Int? = null, tcIncSeconds: Int? = null) {
        viewModelScope.launch {
            val myAddress = walletManager.getAddress()
            val messages = chatRepository.getMessages(contactId).first().map { entity ->
                com.kachat.app.util.ChessGameEngine.SimpleChessSourceMessage(
                    id = entity.id,
                    plaintextBody = entity.plaintextBody,
                    isOutgoing = entity.direction == "sent",
                    blockTimestamp = entity.blockTimestamp,
                    sendFailed = entity.direction == "sent" && entity.deliveryStatus == "failed"
                )
            }
            val existing = com.kachat.app.util.ChessGameEngine.activeGame(messages, myAddress, contactId)
            if (existing != null) {
                resignChessGame(contactId, existing.gameId)
            }
            val content = com.kachat.app.util.ChessInviteContent(
                gameId = java.util.UUID.randomUUID().toString(),
                inviterColor = if (kotlin.random.Random.nextBoolean()) com.kachat.app.util.ChessInviteColor.WHITE else com.kachat.app.util.ChessInviteColor.BLACK,
                tcMinutes = tcMinutes,
                tcIncSeconds = tcIncSeconds
            )
            sendMessage(contactId, com.kachat.app.util.ChessMessage.encode(content))
        }
    }

    fun respondToChessInvite(contactId: String, gameId: String, accepted: Boolean) {
        val content = com.kachat.app.util.ChessResponseContent(gameId = gameId, accepted = accepted)
        sendMessage(contactId, com.kachat.app.util.ChessMessage.encode(content))
    }

    /** `clockMs`: timed games only - the mover's remaining time in ms after this move, increment
     *  already added (computed by ChessGameScreen from its local thinking-time accumulator). */
    fun sendChessMove(contactId: String, gameId: String, move: com.kachat.app.util.ChessMove, clockMs: Long? = null) {
        val content = com.kachat.app.util.ChessMoveContent(
            gameId = gameId,
            from = move.from.algebraic,
            to = move.to.algebraic,
            promotion = move.promotion?.promotionLetter,
            clockMs = clockMs
        )
        sendMessage(contactId, com.kachat.app.util.ChessMessage.encode(content))
    }

    // The timeout resign being sent for each game id, and the one resign row each game's tries
    // reuse. Only ever touched on the main thread (the view model's scope and the board screen).
    private val timeoutResigns = mutableMapOf<String, kotlinx.coroutines.Deferred<Boolean>>()
    private val timeoutResignRows = mutableMapOf<String, String>()
    // iOS's tries; then a minute before the next cycle, where iOS starts one on the next tick.
    private val timeoutResignRetryDelaysSeconds = listOf(0L, 3L, 10L, 30L)
    private val timeoutResignPauseMs = 60_000L

    /**
     * Flagging: my clock hit zero on my turn, so the game is resigned with reason "timeout". A send
     * that fails is tried again, a little later each time: dropped once, the opponent waited on a
     * move that could never come. Runs on the view model's scope, so leaving the screen doesn't
     * stop it (iOS `sendTimeoutResign`).
     *
     * One send per game: a second call while one is running (the board reopened, the clock
     * re-firing) gets the same one. Every try reuses one resign row, so failed tries leave one
     * failed bubble, not one each, and the composer's reply and fee are left alone. It is sent
     * from the account that flagged and stops if another becomes active. A send whose outcome is
     * unknown may have landed, so it counts as sent: resigning twice is worse than once.
     *
     * Completes with true once sent. After a full cycle fails it waits [timeoutResignPauseMs]
     * before completing with false, so the board, while it still shows the clock at zero, starts
     * the next cycle no sooner than that (iOS: the next clock tick after a cycle gives up).
     */
    fun sendTimeoutResign(contactId: String, gameId: String, onSent: () -> Unit): kotlinx.coroutines.Deferred<Boolean> {
        timeoutResigns[gameId]?.takeIf { it.isActive }?.let { return it }
        val resign = viewModelScope.async {
            val account = walletManager.activeAddressFlow.value
            if (account != null) {
                for (delaySeconds in timeoutResignRetryDelaysSeconds) {
                    if (delaySeconds > 0) delay(delaySeconds * 1_000L)
                    if (walletManager.activeAddressFlow.value != account) {
                        Log.w("ChatViewModel", "[Chess] Timeout resign dropped: another account is active")
                        break
                    }
                    if (attemptTimeoutResign(contactId, gameId, account)) {
                        timeoutResignRows.remove(gameId)
                        onSent()
                        return@async true
                    }
                    Log.w("ChatViewModel", "[Chess] Timeout resign didn't send")
                }
            }
            delay(timeoutResignPauseMs)
            false
        }
        timeoutResigns[gameId] = resign
        return resign
    }

    /** One try of [sendTimeoutResign]: the game's resign row goes (back) to pending and is sent. */
    private suspend fun attemptTimeoutResign(contactId: String, gameId: String, account: String): Boolean {
        val payload = com.kachat.app.util.ChessMessage.encode(
            com.kachat.app.util.ChessResignContent(gameId = gameId, reason = "timeout")
        )
        var rowId: String? = null
        return try {
            // The row a previous try left, unless it has gone since (deleted, or sent by Retry).
            val previous = timeoutResignRows[gameId]?.takeIf { chatRepository.getMessage(it, walletAddress = account) != null }
            val id = previous ?: "pending_${java.util.UUID.randomUUID()}"
            rowId = id
            if (previous != null) {
                chatRepository.updateMessageStatus(id, "pending", walletAddress = account)
            } else {
                chatRepository.insertMessage(
                    MessageEntity(
                        id = id,
                        contactId = contactId,
                        walletAddress = account,
                        type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                        direction = "sent",
                        plaintextBody = payload,
                        encryptedPayload = "",
                        amountSompi = 0,
                        blockTimestamp = System.currentTimeMillis(),
                        deliveryStatus = "pending"
                    )
                )
                timeoutResignRows[gameId] = id
            }
            var outcomeUnknown = false
            val (txId, payloadHex) = try {
                walletService.sendKasiaMessage(contactId, payload, owner = account).let { it.txId to it.payloadHex }
            } catch (unknown: com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed (audit IOS-014): counted as sent, so no second resign goes
                // after it, but its row says Not confirmed rather than Sent (iOS d23e6f7a).
                Log.w("ChatViewModel", "[Chess] Timeout resign outcome unknown, counted as sent")
                outcomeUnknown = true
                unknown.txId to ""
            }
            finalizeProvisional(
                id,
                MessageEntity(
                    id = txId,
                    contactId = contactId,
                    walletAddress = account,
                    type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                    direction = "sent",
                    plaintextBody = payload,
                    encryptedPayload = payloadHex,
                    amountSompi = 0,
                    blockTimestamp = System.currentTimeMillis(),
                    deliveryStatus = if (outcomeUnknown) "warning" else "sent"
                )
            )
            true
        } catch (e: Exception) {
            Log.e("ChatViewModel", "[Chess] Error sending timeout resign", e)
            rowId?.let { runCatching { chatRepository.updateMessageStatus(it, "failed", walletAddress = account) } }
            false
        }
    }

    /** `reason`: "timeout" when the local player flagged, null for a manual resign.
     *  [onResult] is (sent, errorMessage): the board leaves only once the resignation is out (iOS
     *  d23e6f7a `resign()`); a failed one keeps the player there with the error, and its row offers
     *  Retry. */
    fun resignChessGame(
        contactId: String,
        gameId: String,
        reason: String? = null,
        onResult: ((Boolean, String?) -> Unit)? = null,
    ) {
        val content = com.kachat.app.util.ChessResignContent(gameId = gameId, reason = reason)
        viewModelScope.launch {
            var error: String? = null
            val sent = sendMessageAwait(contactId, com.kachat.app.util.ChessMessage.encode(content), onError = { error = it })
            onResult?.invoke(sent, error)
        }
    }

    // -------------------------------------------------------------------------
    // Voice messages — recorded as Opus-in-WebM, then sent through the exact same
    // sendMessage() pipeline as text: the entire encoded audio is embedded as base64 in the
    // message content JSON, encrypted, and put on-chain like any other message. No separate
    // upload/transport, matching iOS.
    // -------------------------------------------------------------------------

    /** Recording (not playback) needs Android 10+ — the mic button should be disabled below that. */
    val voiceRecordingSupported: Boolean get() = voiceRecorderService.isSupported

    /** The chat the 1:1 voice note is being recorded in: where a failure is reported. */
    private var voiceContactId: String? = null

    /** The 1:1 composer's voice note (iOS 7c5c22e3 / ca013fc8): on chain up to 2:50 as parts of
     *  at most 14.5 s ([VoiceNotePolicy.ONE_TO_ONE]), via Nextcloud up to 5:00. */
    private val voiceComposer by lazy {
        VoiceNoteComposer(
            scope = viewModelScope,
            recorder = voiceRecorderService,
            context = appContext,
            cacheDir = appContext.cacheDir,
            path = com.kachat.app.util.VoiceNotePolicy.ONE_TO_ONE,
            state = _voiceRecordingState,
            onFailure = { message -> voiceContactId?.let { reportSendFailure(it, message) } },
            // via Nextcloud: the full-length original, uploaded as an .m4a (iOS `exportRecordingAsM4A`)
            nextcloudOriginal = true,
        )
    }

    fun startVoiceRecording(contactId: String, viaNextcloud: Boolean = false) {
        if (_voiceRecordingState.value.isActive) return
        _nextcloudVoiceRequested.value = viaNextcloud
        voiceContactId = contactId
        // On chain: up to 2:50 (iOS 7c5c22e3 VoiceNotePolicy); a "Record via Nextcloud" note only
        // needs to fit the server, so it runs to the app-wide Nextcloud ceiling (5 minutes).
        if (!voiceComposer.start(viaNextcloud = voiceViaNextcloud)) _nextcloudVoiceRequested.value = false
    }

    /** The composer's stop button, and the length limit: stops and encodes the note, which is
     *  then ready to preview and send (iOS ca013fc8). */
    fun stopVoiceRecording() = voiceComposer.stop()

    /** Play or pause the ready note's preview. */
    fun toggleVoicePreview() = voiceComposer.togglePreview()

    /** Sends the ready note: its parts on chain, or its upload's link via Nextcloud. [feeScale]: the
     *  speed picked in the fee panel (iOS 7d3fc478 `voiceFeeScale`): every part pays its own fee
     *  times it. */
    fun sendRecordedVoice(contactId: String, feeScale: Double = 1.0) {
        // Only a note recorded in this chat: one started in another never goes here.
        if (voiceContactId != contactId) {
            if (_voiceRecordingState.value.isActive) cancelVoiceRecording()
            return
        }
        val viaNextcloud = _voiceRecordingState.value.viaNextcloud
        val feeRate = com.kachat.app.util.FeeSpeed.rate(feeScale)
        if (voiceComposer.readyNextcloudFile() != null) {
            val owner = sendingAccount()
            uploadReadyVoice(voiceComposer, _voiceRecordingState, seedsPreview = true) { url ->
                _nextcloudVoiceRequested.value = false
                // taken only now that it goes: a failed upload left it in place
                val reply = takeReply(contactId)
                sendMessageAwait(contactId, url, sendFailureAlert(contactId), replyTo = reply, feeRate = feeRate, owner = owner)
            }
            return
        }
        val ready = voiceComposer.take() ?: return
        _nextcloudVoiceRequested.value = false
        sendVoiceMessage(contactId, ready, viaNextcloud, feeRate)
    }

    /** After a failed Nextcloud upload: "Send the first 0:14 on chain" - the note's first part, at Normal (its speed was
     *  checked against the link's fee, audit 2026-12-08-2 L1) (iOS 1c54aa68, audit 2026-12-10-5 M10). */
    fun sendVoiceFirstPartOnChain(contactId: String) {
        if (voiceContactId != contactId) return
        val owner = sendingAccount()
        takeVoiceOnChainPart(voiceComposer, _voiceRecordingState, com.kachat.app.util.VoiceNotePolicy.ONE_TO_ONE) { bytes ->
            _nextcloudVoiceRequested.value = false
            val reply = takeReply(contactId)
            val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
            val json = VoiceMessage.encode(fileName = "voice.webm", sizeBytes = bytes.size.toLong(), base64Audio = base64)
            val quoted = reply?.takeIf { MessageReply.carriesMedia(bytes.size, forGroup = false) }
            sendMessageAwait(contactId, json, sendFailureAlert(contactId), replyTo = quoted, owner = owner)
        }
    }

    /**
     * A ready "via Nextcloud" note (1:1 or group): its full-length original, as an .m4a, uploads while the note
     * stays in the composer, and it's taken, and [sendLink] sends the share link, only once the upload worked. A failed
     * upload keeps the note with the error, Retry Upload and "Send the first 0:14 on chain"; it never goes on chain
     * by itself (iOS 1c54aa68, audit 2026-12-10-5 M10: it went on chain cut short, without asking).
     */
    private fun uploadReadyVoice(
        composer: VoiceNoteComposer,
        state: StateFlow<VoiceRecordingState>,
        /** 1:1 stores the sender's card from the upload (iOS `seedNextcloudPreview`); a group's bubble looks it up. */
        seedsPreview: Boolean,
        sendLink: suspend (url: String) -> Unit,
    ) {
        val file = composer.readyNextcloudFile() ?: return
        if (state.value.uploading) return
        composer.setUpload(uploading = true)
        viewModelScope.launch {
            val url = try {
                // an AAC .m4a of the full-length original, "voice_<yyyyMMdd-HHmmss>.m4a", "audio/mp4" (iOS
                // `exportRecordingAsM4A`): what iPhone uploads, and what its players can play
                val m4a = java.io.File(appContext.cacheDir, "kachat-voice-${java.util.UUID.randomUUID()}.m4a")
                val bytes = try {
                    withContext(Dispatchers.Default) {
                        com.kachat.app.services.VoiceNoteM4a.export(file, m4a, appContext.cacheDir)
                        m4a.readBytes()
                    }
                } finally {
                    m4a.delete()
                }
                val filename = com.kachat.app.util.NextcloudMediaNames.voiceFilename(System.currentTimeMillis())
                nextcloudService.uploadMediaAndShare(bytes, filename, com.kachat.app.util.NextcloudMediaNames.VOICE.contentType).also { shared ->
                    if (seedsPreview) com.kachat.app.services.LinkPreviewService.seedNextcloudShare(shared, "audio", filename, bytes.size.toLong())
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatViewModel", "Nextcloud voice upload failed", e)
                // still the note in the composer: kept, with the choices
                if (composer.readyNextcloudFile() == file) {
                    composer.setUpload(uploading = false, failure = UserFacingError.message(e, appContext.getString(com.kachat.app.R.string.a1c54_chats_nextcloud_upload_failed)))
                }
                return@launch
            }
            // the note is gone (thrown away): nothing to send it for
            if (composer.readyNextcloudFile() != file) return@launch
            composer.take()
            try {
                sendLink(url)
            } finally {
                file.delete()
            }
        }
    }

    /** Takes the ready "via Nextcloud" note and hands [send] its first part, encoded for the chain ([path]). */
    private fun takeVoiceOnChainPart(
        composer: VoiceNoteComposer,
        state: StateFlow<VoiceRecordingState>,
        path: com.kachat.app.util.VoiceNotePolicy.Path,
        send: suspend (ByteArray) -> Unit,
    ) {
        if (composer.readyNextcloudFile() == null || state.value.uploading) return
        val taken = composer.take() as? VoiceNoteComposer.Ready.Nextcloud ?: return
        viewModelScope.launch {
            try {
                val part = withContext(Dispatchers.Default) {
                    com.kachat.app.services.VoiceNoteCodec.firstOnChainPart(taken.file, path)
                }
                send(part)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Couldn't send the voice note's first part on chain", e)
                com.kachat.app.ui.screens.IosToasts.error(appContext.getString(com.kachat.app.R.string.c54_failed_prepare_audio, UserFacingError.message(e, appContext.getString(com.kachat.app.R.string.recording_failed_please_try_again))))
            } finally {
                taken.file.delete()
            }
        }
    }

    /** The trash: throws the note away at any stage. */
    fun cancelVoiceRecording() {
        _nextcloudVoiceRequested.value = false
        voiceComposer.cancel()
    }

    override fun onCleared() {
        super.onCleared()
        // Avoid leaking a live recorder, an encode or a preview player if the screen/ViewModel is
        // torn down mid-note.
        if (_voiceRecordingState.value.isActive) voiceComposer.release()
        if (_groupVoiceRecordingState.value.isActive) groupVoiceComposer.release()
    }

    // -------------------------------------------------------------------------
    // Group chat photo/voice - same recording/compression pipeline as 1:1 above, routed through
    // GroupRepository's sendGroupImage/sendGroupAudio (gcomm payload) instead of sendMessage.
    // -------------------------------------------------------------------------

    /** The group composer's voice note, recorded like 1:1's (iOS ca013fc8): on chain up to 1:50
     *  as parts of at most 9.8 s ([VoiceNotePolicy.GROUP]), via Nextcloud up to 5:00. */
    private val groupVoiceComposer by lazy {
        VoiceNoteComposer(
            scope = viewModelScope,
            recorder = voiceRecorderService,
            context = appContext,
            cacheDir = appContext.cacheDir,
            path = com.kachat.app.util.VoiceNotePolicy.GROUP,
            state = _groupVoiceRecordingState,
            onFailure = { message -> com.kachat.app.ui.screens.IosToasts.error(message) },
            // "Recording stopped" while a call has the microphone (iOS f5def5c8 L11)
            showsInterruption = true,
            // via Nextcloud: the full-length original, uploaded as an .m4a (iOS `exportRecordingAsM4A`)
            nextcloudOriginal = true,
        )
    }

    fun startGroupVoiceRecording(groupId: String, viaNextcloud: Boolean = false) {
        if (_groupVoiceRecordingState.value.isActive) return
        _groupNextcloudVoiceRequested.value = viaNextcloud
        if (!groupVoiceComposer.start(viaNextcloud = groupVoiceViaNextcloud)) _groupNextcloudVoiceRequested.value = false
    }

    /** The group composer's stop button, and the length limit: stops and encodes the note. */
    fun stopGroupVoiceRecording() = groupVoiceComposer.stop()

    fun toggleGroupVoicePreview() = groupVoiceComposer.togglePreview()

    /** Group twin of the 1:1 [sendRecordedVoice] (iOS ca013fc8 `takeRecording`): on chain, the
     *  ready note's parts - one untagged message when it is one part, else every part tagged
     *  `voicePart`, in the binary media frame inside gcomm (iOS 7c5c22e3). A note
     *  recorded "via Nextcloud" uploads from the composer and the message is its link ([uploadReadyVoice]). */
    fun sendRecordedGroupVoice(groupId: String, feeScale: Double = 1.0) {
        if (groupVoiceComposer.readyNextcloudFile() != null) {
            val owner = sendingAccount()
            val feeRate = com.kachat.app.util.FeeSpeed.rate(feeScale)
            uploadReadyVoice(groupVoiceComposer, _groupVoiceRecordingState, seedsPreview = false) { url ->
                _groupNextcloudVoiceRequested.value = false
                // taken only now that it goes: a failed upload left it in place
                val reply = takeGroupReply(groupId)
                try {
                    groupRepository.sendGroupMessage(groupPayload(url, reply), groupId, feeRateOverride = feeRate, owner = owner)
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error sending group voice link", e)
                    // iOS `uploadNextcloudRecording`: "Failed to send voice message: %@"
                    com.kachat.app.ui.screens.IosToasts.error(appContext.getString(com.kachat.app.R.string.pc_rooms54_failed_to_send_voice, UserFacingError.message(e, "Failed to send")))
                }
            }
            return
        }
        val ready = groupVoiceComposer.take() ?: return
        _groupNextcloudVoiceRequested.value = false
        val owner = sendingAccount()
        val reply = takeGroupReply(groupId)
        // the speed picked in the fee panel (iOS 7d3fc478 `voiceFeeScale`)
        val feeRate = com.kachat.app.util.FeeSpeed.rate(feeScale)
        if (ready is VoiceNoteComposer.Ready.OnChain) {
            viewModelScope.launch {
                try {
                    if (ready.parts.size > 1) {
                        groupRepository.sendGroupMediaParts(ready.parts, groupId, mimeType = "audio/webm", owner = owner, feeRateOverride = feeRate)
                    } else {
                        val only = ready.parts.first()
                        groupRepository.sendGroupAudio(only, groupId, owner = owner, feeRateOverride = feeRate) { groupMediaPayload(it, reply, only) }
                    }
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error sending group voice message", e)
                    com.kachat.app.ui.screens.IosToasts.error(UserFacingError.message(e, "Failed to send"))
                }
            }
            return
        }
        // a "via Nextcloud" note uploads from the composer ([uploadReadyVoice]) and never comes here
        (ready as? VoiceNoteComposer.Ready.Nextcloud)?.file?.delete()
    }

    /** After a failed Nextcloud upload: "Send the first 0:09 on chain" - the group note's first part, at Normal
     *  (iOS 1c54aa68, audit 2026-12-10-5 M10). */
    fun sendGroupVoiceFirstPartOnChain(groupId: String) {
        val owner = sendingAccount()
        takeVoiceOnChainPart(groupVoiceComposer, _groupVoiceRecordingState, com.kachat.app.util.VoiceNotePolicy.GROUP) { bytes ->
            _groupNextcloudVoiceRequested.value = false
            val reply = takeGroupReply(groupId)
            groupRepository.sendGroupAudio(bytes, groupId, fileName = "voice.webm", owner = owner) { groupMediaPayload(it, reply, bytes) }
        }
    }

    /** The trash: throws the group note away at any stage. */
    fun cancelGroupVoiceRecording() {
        _groupNextcloudVoiceRequested.value = false
        groupVoiceComposer.cancel()
    }

    /** The 1:1 and group composers' pending photos compressed for the quality sheet (iOS
     *  7c5c22e3 `preparePhotoTiers`), at each path's byte budgets. */
    private val photoTierPrep by lazy { PhotoTierPrep(viewModelScope, appContext, forGroup = false) }
    private val groupPhotoTierPrep by lazy { PhotoTierPrep(viewModelScope, appContext, forGroup = true) }

    /** Each tier's fee for the 1:1 pending photo, once compressed - the quality sheet's numbers. */
    val photoTierFees: StateFlow<Map<com.kachat.app.util.PhotoTier, Long>> get() = photoTierPrep.fees
    val groupPhotoTierFees: StateFlow<Map<com.kachat.app.util.PhotoTier, Long>> get() = groupPhotoTierPrep.fees
    /** The pending photo that couldn't be prepared for any quality: "Couldn't prepare this photo." (iOS 1c54aa68 B8). */
    val photoTierFailed: StateFlow<Uri?> get() = photoTierPrep.failedPhoto
    val groupPhotoTierFailed: StateFlow<Uri?> get() = groupPhotoTierPrep.failedPhoto

    /** The 1:1 pending photo goes on chain - no Nextcloud upload for it, or the upload failed -
     *  so Send asks for a quality first (iOS 7c5c22e3 `pendingPhotoGoesOnChain`). */
    val pendingPhotoGoesOnChain: Boolean
        get() = nextcloudStager.staged.value.let { it == null || it.phase is NextcloudStagedMedia.Phase.Failed }
    val groupPendingPhotoGoesOnChain: Boolean
        get() = groupNextcloudStager.staged.value.let { it == null || it.phase is NextcloudStagedMedia.Phase.Failed }

    /** Starts compressing the 1:1 pending photo for every tier as the quality sheet opens. */
    fun preparePhotoTiers() {
        _pendingPhotoUri.value?.let { photoTierPrep.prepare(it, gif = isPendingPhotoGif) }
    }

    fun prepareGroupPhotoTiers() {
        _groupPendingPhotoUri.value?.let { groupPhotoTierPrep.prepare(it, gif = isGroupPendingPhotoGif) }
    }

    /** Mirrors [sendPendingPhoto] for the group's own staged photo, at the group tier budgets
     *  (iOS 7c5c22e3: the `gcomm` payload carries the photo's frame as hex).
     *
     *  Same Nextcloud route as 1:1's [sendPendingPhoto]: a photo or video staged "via Nextcloud"
     *  has been uploading since it was staged, and the group message is its share link once that
     *  is back; a photo whose upload failed goes on chain at [tier]. */
    fun sendPendingGroupPhoto(
        groupId: String,
        tier: com.kachat.app.util.PhotoTier = com.kachat.app.util.PhotoTier.LOW,
        onError: (String) -> Unit = { com.kachat.app.ui.screens.IosToasts.error(it) },
        /** On chain, the speed its fee pill shows (iOS 7d3fc478 `photoFeeScale`); a Nextcloud link goes at Normal. */
        feeScale: Double = 1.0,
    ) {
        val uri = _groupPendingPhotoUri.value?.takeIf { groupPendingPhotoBelongsTo(groupId) } ?: return
        val photoFeeRate = com.kachat.app.util.FeeSpeed.rate(feeScale)
        val staged = groupNextcloudStager.staged.value
        // The send button spins until the share link is back.
        if (staged?.isUploading == true) return
        val shareUrl = (staged?.phase as? NextcloudStagedMedia.Phase.Ready)?.url
        val owner = sendingAccount()
        // An animated GIF on chain (iOS d7c56280): fitted to the tier first, and kept in the
        // composer when no size of it fits ("This GIF is too long for that quality...").
        if (shareUrl == null && isGroupPendingPhotoGif) {
            viewModelScope.launch {
                val bytes = try {
                    groupPhotoTierPrep.dataFor(uri, tier, gif = true)
                } catch (e: com.kachat.app.util.GifPrep.TooLongException) {
                    onError(appContext.getString(com.kachat.app.R.string.gif_too_long_for_that_quality))
                    return@launch
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error preparing a group GIF", e)
                    onError("Couldn't load that photo. Please try another.")
                    return@launch
                }
                if (_groupPendingPhotoUri.value != uri) return@launch
                groupNextcloudStager.cancel()
                _groupPendingPhotoUri.value = null
                _groupPendingGifUri.value = null
                _groupNextcloudPhotoRequested.value = false
                groupPhotoTierPrep.clear()
                val reply = takeGroupReply(groupId)
                try {
                    groupRepository.sendGroupImage(
                        bytes, groupId, fileName = com.kachat.app.util.GifPrep.FILE_NAME, mimeType = com.kachat.app.util.GifPrep.MIME_TYPE,
                        owner = owner, feeRateOverride = photoFeeRate,
                    ) { groupMediaPayload(it, reply, bytes) }
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error sending a group GIF", e)
                    onError(UserFacingError.message(e, "Failed to send"))
                }
            }
            return
        }
        groupNextcloudStager.cancel()
        _groupPendingPhotoUri.value = null
        _groupNextcloudPhotoRequested.value = false
        val reply = takeGroupReply(groupId)
        viewModelScope.launch {
            if (shareUrl != null) {
                try {
                    groupRepository.sendGroupMessage(groupPayload(shareUrl, reply), groupId, owner = owner)
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error sending a Nextcloud link to a group", e)
                }
                return@launch
            }
            try {
                // The chosen tier's photo; bigger than one transaction, it goes as a multi-part
                // photo (GroupRepository.sendGroupImage).
                val bytes = groupPhotoTierPrep.dataFor(uri, tier)
                groupPhotoTierPrep.clear()
                groupRepository.sendGroupImage(bytes, groupId, fileName = "photo.jpg", mimeType = "image/jpeg", owner = owner, feeRateOverride = photoFeeRate) { groupMediaPayload(it, reply, bytes) }
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error sending group photo message", e)
                onError(UserFacingError.message(e, "Failed to send"))
            }
        }
    }

    /** Compresses and sends the currently staged [pendingPhotoUri] — clears the staged photo either way, matching the picker-cancel UX (a failed compression just drops back to the empty input bar, same as [sendVoiceMessage] logging and moving on rather than surfacing a dedicated error).
     *
     *  A photo or video staged "via Nextcloud" from the "+" sheet has been uploading at full
     *  quality since it was staged ([nextcloudStaged], iOS 7abc06e); once the share link is back
     *  the chat message is just that link - the recipient's link preview renders it as a photo or
     *  video bubble. A photo whose upload failed goes on chain at [tier] (iOS 7c5c22e3: the quality
     *  sheet asks first), as several tagged parts when it is bigger than one transaction. */
    fun sendPendingPhoto(
        contactId: String,
        tier: com.kachat.app.util.PhotoTier = com.kachat.app.util.PhotoTier.LOW,
        /** On chain, the speed its fee pill shows (iOS 7d3fc478 `photoFeeScale`); a Nextcloud link goes at Normal. */
        feeScale: Double = 1.0,
    ) {
        // Only a photo staged in this chat: another chat's is never sent here.
        val uri = _pendingPhotoUri.value?.takeIf { ownsPendingPhoto(contactId) } ?: return
        val photoFeeRate = com.kachat.app.util.FeeSpeed.rate(feeScale)
        val staged = nextcloudStager.staged.value
        // The send button spins until the share link is back.
        if (staged?.isUploading == true) return
        val shareUrl = (staged?.phase as? NextcloudStagedMedia.Phase.Ready)?.url
        val owner = sendingAccount()
        // An animated GIF on chain (iOS d7c56280): fitted to the tier first, and kept in the
        // composer when no size of it fits ("This GIF is too long for that quality...").
        if (shareUrl == null && isPendingPhotoGif) {
            viewModelScope.launch {
                val bytes = try {
                    photoTierPrep.dataFor(uri, tier, gif = true)
                } catch (e: com.kachat.app.util.GifPrep.TooLongException) {
                    reportSendFailure(contactId, appContext.getString(com.kachat.app.R.string.gif_too_long_for_that_quality))
                    return@launch
                } catch (e: Exception) {
                    Log.e("ChatViewModel", "Error preparing a GIF", e)
                    reportSendFailure(contactId, "Couldn't load that photo. Please try another.")
                    return@launch
                }
                if (_pendingPhotoUri.value != uri) return@launch
                nextcloudStager.cancel()
                _pendingPhotoUri.value = null
                _pendingGifUri.value = null
                _nextcloudPhotoRequested.value = false
                photoTierPrep.clear()
                sendImageAwait(contactId, bytes, sendFailureAlert(contactId), gif = true, replyTo = takeReply(contactId), owner = owner, feeRate = photoFeeRate)
            }
            return
        }
        nextcloudStager.cancel()
        _pendingPhotoUri.value = null
        _nextcloudPhotoRequested.value = false
        val reply = takeReply(contactId)
        viewModelScope.launch {
            if (shareUrl != null) {
                sendMessageAwait(contactId, shareUrl, sendFailureAlert(contactId), replyTo = reply, owner = owner)
                return@launch
            }
            try {
                // On chain, the chosen tier's photo: compressed already for the sheet, else now.
                val bytes = photoTierPrep.dataFor(uri, tier)
                photoTierPrep.clear()
                sendImageAwait(contactId, bytes, sendFailureAlert(contactId), replyTo = reply, owner = owner, feeRate = photoFeeRate)
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error preparing photo message", e)
                reportSendFailure(contactId, "Couldn't load that photo. Please try another.")
            }
        }
    }

    /**
     * Uploads a picked photo or video to the Nextcloud media folder and returns its share link,
     * which the recipient's link preview renders as a photo or video (iOS a890102). A photo goes
     * up as the ORIGINAL picked image, at full quality; a video is copied without its metadata
     * ([com.kachat.app.util.MediaLocationStrip.videoWithoutLocation]) to a temp file streamed into
     * the PUT - a phone video can be far larger than is sensible to hold in memory.
     */
    private suspend fun uploadMediaToNextcloud(uri: Uri, isVideo: Boolean): NextcloudService.MediaUpload = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        if (!isVideo) {
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw java.io.IOException("Could not read the selected photo.")
            // named and typed by what its bytes are, "photo_<yyyyMMdd-HHmmss>.<ext>" (iOS `nextcloudPhotoUpload`, `sniffImageFormat`)
            val kind = com.kachat.app.util.NextcloudMediaNames.sniffImage(bytes)
            val filename = com.kachat.app.util.NextcloudMediaNames.photoFilename(kind, System.currentTimeMillis())
            return@withContext nextcloudService.uploadMediaAndShareDetailed(bytes, filename, kind.contentType)
        }
        // its location and other metadata out first: the share link is public (iOS 1c54aa68, audit 2026-12-10-4 M5);
        // the name and type of the file as cleaned, not as picked (audit 2026-12-10-5 L1). One that can't be cleaned isn't uploaded.
        val clean = com.kachat.app.util.MediaLocationStrip.videoWithoutLocation(appContext, uri, resolver.getType(uri))
            ?: throw java.io.IOException(appContext.getString(com.kachat.app.R.string.media_video_load_failed))
        try {
            val body = object : okhttp3.RequestBody() {
                override fun contentType() = clean.contentType.toMediaTypeOrNull()
                override fun contentLength(): Long = clean.file.length()
                override fun writeTo(sink: okio.BufferedSink) {
                    clean.file.inputStream().use { stream -> sink.writeAll(stream.source()) }
                }
            }
            // "video_<yyyyMMdd-HHmmss>.<ext>" (iOS `stageNextcloudVideo`)
            val filename = com.kachat.app.util.NextcloudMediaNames.videoFilename(clean.ext, System.currentTimeMillis())
            NextcloudService.MediaUpload(nextcloudService.uploadMediaAndShare(body, filename), filename, clean.file.length())
        } finally {
            clean.file.delete()
        }
    }

    /** A ready 1:1 voice note. On chain: one ordinary message when it is one part, else every
     *  part tagged `voicePart` ([sendMediaPartsAwait], iOS 7c5c22e3 `sendVoiceNoteParts`).
     *  A note recorded "via Nextcloud" goes through [uploadReadyVoice] instead. */
    private fun sendVoiceMessage(contactId: String, ready: VoiceNoteComposer.Ready, viaNextcloud: Boolean, feeRate: Long? = null) {
        val owner = sendingAccount()
        val reply = takeReply(contactId)
        if (ready is VoiceNoteComposer.Ready.OnChain) {
            viewModelScope.launch {
                if (ready.parts.size > 1) {
                    sendMediaPartsAwait(contactId, ready.parts, "audio/webm", sendFailureAlert(contactId), owner, feeRate)
                } else {
                    val bytes = ready.parts.first()
                    val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                    val json = VoiceMessage.encode(fileName = "voice.webm", sizeBytes = bytes.size.toLong(), base64Audio = base64)
                    val quoted = reply?.takeIf { MessageReply.carriesMedia(bytes.size, forGroup = false) }
                    sendMessageAwait(contactId, json, sendFailureAlert(contactId), replyTo = quoted, feeRate = feeRate, owner = owner)
                }
            }
            return
        }
        // a "via Nextcloud" note uploads from the composer ([uploadReadyVoice]) and never comes here
        (ready as? VoiceNoteComposer.Ready.Nextcloud)?.file?.delete()
    }

    /** A JPEG on chain (iOS 7c5c22e3 `sendImage`): one ordinary photo message when it fits one
     *  transaction, else its chunks as one multi-part photo ([sendMediaPartsAwait]). A [gif] goes
     *  the same way as `image/gif`, "animation.gif" (iOS d7c56280, MESSAGING.md "GIFs"). */
    private suspend fun sendImageAwait(
        contactId: String,
        bytes: ByteArray,
        onError: ((String) -> Unit)?,
        gif: Boolean = false,
        replyTo: MessageEntity? = null,
        owner: String? = null,
        /** The photo's speed as a fee rate ([com.kachat.app.util.FeeSpeed.rate]); null at Normal. */
        feeRate: Long? = null,
    ): Boolean {
        val mimeType = if (gif) com.kachat.app.util.GifPrep.MIME_TYPE else "image/jpeg"
        val chunks = com.kachat.app.util.PhotoPolicy.chunks(bytes, forGroup = false)
        if (chunks.size > 1) return sendMediaPartsAwait(contactId, chunks, mimeType, onError, owner, feeRate)
        val base64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val fileName = if (gif) com.kachat.app.util.GifPrep.FILE_NAME else "photo.jpg"
        val json = ImageMessage.encode(fileName = fileName, sizeBytes = bytes.size.toLong(), base64Image = base64, mimeType = mimeType)
        val quoted = replyTo?.takeIf { MessageReply.carriesMedia(bytes.size, forGroup = false) }
        // decoded first, so the photo flies in and not its placeholder (iOS fb6829bf `MediaFile.prime`)
        com.kachat.app.ui.screens.primeSentPhoto(json, bytes)
        return sendMessageAwait(contactId, json, onError, replyTo = quoted, feeRate = feeRate, owner = owner)
    }

    /**
     * The parts of one long voice note or one multi-part photo (iOS 7c5c22e3 `sendMediaParts`,
     * MESSAGING.md "Long voice notes (multi-part)" / "Photos: quality tiers and multi-part
     * photos"): each part its own ordinary message tagged `voicePart` (audio) or `mediaPart`
     * (image) {id, index, count}, so older clients show the parts in order and this app one.
     *
     * - The balance is checked for ALL parts before anything goes out.
     * - Every part's row is created up front (the one bubble shows Sending), then the parts go
     *   out in index order, one after another, so each spends the previous one's change.
     * - A part that fails stops the rest: they are marked failed too, and Retry on the bubble
     *   resends only the failed parts ([retryFailedParts]).
     * - Parts carry no reply envelope (it would take them off the binary media frame and past
     *   what one transaction carries); the composer's reply is dropped, as after any send.
     */
    private suspend fun sendMediaPartsAwait(
        contactId: String,
        parts: List<ByteArray>,
        mimeType: String,
        onError: ((String) -> Unit)?,
        sentFrom: String?,
        /** The note's or photo's speed as a fee rate (iOS 7d3fc478 `feeScale`): every part pays its
         *  own fee times it, and the whole-note balance check counts it (audit 2026-12-08 M5). The
         *  fee pill's typed text fee is never this; it stays set for the next text. */
        feeRate: Long? = null,
    ): Boolean {
        if (parts.size !in 2..com.kachat.app.util.VoicePartTag.MAX_PARTS || parts.any { it.isEmpty() }) {
            onError?.invoke(com.kachat.app.util.tr(R.string.rel5_audio_file_empty))
            return false
        }
        if (wasSentFromOtherAccount(sentFrom, onError)) return false
        val owner = sendingAccount() ?: return false
        shareShortcutsManager.refresh(conversations.value, promoteContactId = contactId)
        val isPhoto = mimeType.lowercase().startsWith("image/")
        val noteId = com.kachat.app.util.VoicePartTag.newGroupId()
        val contents = parts.mapIndexed { offset, data ->
            val tag = com.kachat.app.util.VoicePartTag.of(noteId, offset + 1, parts.size)!!
            com.kachat.app.util.ContextualMediaFrame.mediaFileJson(
                name = if (isPhoto) com.kachat.app.util.MediaPartName.photo(tag.index, tag.count, mimeType) else tag.fileName,
                size = data.size,
                mimeType = mimeType,
                dataUrlContent = "data:$mimeType;base64,${android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP)}",
                voicePart = tag.takeUnless { isPhoto },
                mediaPart = tag.takeIf { isPhoto },
            )
        }
        // The whole note first, before a single part goes out.
        try {
            ensureBalanceForParts(contents.map { content ->
                com.kachat.app.util.MessageProtocol.estimatedCommPayloadSize(
                    com.kachat.app.util.ContextualMediaFrame.frameForEnvelope(content)?.size ?: content.toByteArray(Charsets.UTF_8).size
                )
            }, feeRate)
        } catch (e: Exception) {
            onError?.invoke(UserFacingError.message(e, "Failed to send"))
            return false
        }
        // the check took a while: never this account's parts in another's chats (iOS f5def5c8, audit 2026-12-05 M5)
        if (wasSentFromOtherAccount(owner, onError)) return false
        // Every part's row now, a millisecond apart so they keep their order.
        val start = System.currentTimeMillis()
        val pendingIds = contents.mapIndexed { offset, content ->
            val pendingId = "pending_${java.util.UUID.randomUUID()}"
            chatRepository.insertMessage(
                MessageEntity(
                    id = pendingId,
                    contactId = contactId,
                    walletAddress = owner,
                    type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                    direction = "sent",
                    plaintextBody = content,
                    encryptedPayload = "",
                    amountSompi = 0,
                    blockTimestamp = start + offset,
                    deliveryStatus = "pending"
                )
            )
            pendingId
        }
        // every part's speed kept by its row before the first goes: a Retry after part 3 failed sends the rest at it too
        // (iOS 7d3fc478, audit 2026-12-08-3 L3)
        for (pendingId in pendingIds) retryFeeRates.remember(feeRate, pendingId)
        for ((offset, content) in contents.withIndex()) {
            val pendingId = pendingIds[offset]
            try {
                refuseIfAccountChanged(owner)
                val result = walletService.sendKasiaMessage(contactId, content, feeRateOverride = feeRate, owner = owner)
                retryFeeRates.forget(pendingId)
                finalizeProvisional(
                    pendingId,
                    MessageEntity(
                        id = result.txId,
                        contactId = contactId,
                        walletAddress = owner,
                        type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                        direction = "sent",
                        plaintextBody = content,
                        encryptedPayload = result.payloadHex,
                        amountSompi = 0,
                        blockTimestamp = maxOf(System.currentTimeMillis(), start + offset),
                        deliveryStatus = "sent"
                    )
                )
            } catch (e: Exception) {
                if (e is com.kachat.app.services.SendOutcomeUnknownException) {
                    Log.w("ChatViewModel", "Media part send outcome unknown: marked not confirmed")
                    retryFeeRates.forget(pendingId)
                    finalizeUnconfirmedSend(pendingId, e.txId, owner)
                } else {
                    Log.e("ChatViewModel", "Error sending media part ${offset + 1} of ${contents.size}", e)
                    chatRepository.updateMessageStatus(pendingId, "failed", walletAddress = owner)
                }
                // The rest never went: failed too, so one Retry resends them in order.
                for (rest in pendingIds.drop(offset + 1)) chatRepository.updateMessageStatus(rest, "failed", walletAddress = owner)
                // The note is in the chat now, its unsent parts with Retry: the composer is
                // already clear, so the alert points to Retry rather than sending (and paying
                // for) the whole note again (iOS 83806b3d `MediaPartsSendError`).
                val retryHint = appContext.getString(
                    if (isPhoto) com.kachat.app.R.string.tap_retry_on_the_photo_to_send_the_rest
                    else com.kachat.app.R.string.tap_retry_on_the_voice_message_to_send_the_rest
                )
                onError?.invoke(UserFacingError.message(e, "Failed to send") + "\n\n" + retryHint)
                return false
            }
        }
        return true
    }

    /**
     * What all of a note's parts cost together (each a self-send paying only its fee), against
     * the identity address's balance, leaving the dust threshold over so the last part still has
     * a change output to stand on (iOS `ensureSufficientBalanceForVoiceParts`). Skipped while the
     * balance isn't known yet; the sends themselves still refuse what can't be paid.
     */
    private fun ensureBalanceForParts(payloadSizes: List<Int>, feeRate: Long?) {
        if (!walletService.balanceKnown.value) return
        val rate = feeRate ?: _networkFeeRate.value.toLong()
        var total = 0L
        for (size in payloadSizes) {
            val mass = com.kachat.app.util.KaspaMass.calculateMass(numInputs = 1, outputScriptLens = listOf(34), payloadSize = size)
            total += com.kachat.app.util.KaspaMass.calculateFee(mass, rate)
        }
        val required = total + MEDIA_PARTS_DUST_SOMPI
        val available = walletService.balance.value
        if (available < required) throw IllegalStateException("Insufficient funds: Needed $required, have $available")
    }

    /** Retry on a long voice note's or multi-part photo's bubble: only its failed parts, in index
     *  order, one after another, stopping at the first that fails again (iOS
     *  `retryVoiceNoteParts`). Each keeps its row and its place. */
    fun retryFailedParts(failedParts: List<MessageEntity>, onError: ((String) -> Unit)? = null) {
        // A second tap while a Retry runs does nothing: the parts it hasn't reached yet still read
        // Failed, and a second run would send them ahead of the first's, out of order (iOS
        // 83806b3d `retryingVoicePartIds`).
        val ids = failedParts.map { it.id }.toSet()
        synchronized(retryingPartIds) {
            if (ids.isEmpty() || retryingPartIds.any { it in ids }) return
            retryingPartIds.addAll(ids)
        }
        viewModelScope.launch {
            try {
                retryFailedPartsInOrder(failedParts, onError)
            } finally {
                synchronized(retryingPartIds) { retryingPartIds.removeAll(ids) }
            }
        }
    }

    /** The parts of a 1:1 long voice note or multi-part photo whose Retry is running. */
    private val retryingPartIds = HashSet<String>()

    private suspend fun retryFailedPartsInOrder(failedParts: List<MessageEntity>, onError: ((String) -> Unit)?) {
        val owner = runCatching { walletManager.getAddress() }.getOrNull() ?: return
        for (part in failedParts) {
            if (part.deliveryStatus != "failed" || part.direction != "sent") continue
            val text = part.plaintextBody ?: continue
            try {
                if (!chatRepository.claimFailedSendForRetry(part.id, walletAddress = owner)) continue
                refuseIfAccountChanged(owner)
                // at the speed its note went with (iOS 7d3fc478, audit 2026-12-08-2 M2, -3 L3)
                val result = walletService.sendKasiaMessage(part.contactId, text, feeRateOverride = retryFeeRates.feeFor(part.id), owner = owner)
                retryFeeRates.forget(part.id)
                finalizeProvisional(
                    part.id,
                    part.copy(id = result.txId, walletAddress = owner, encryptedPayload = result.payloadHex, deliveryStatus = "sent")
                )
            } catch (e: Exception) {
                if (e is com.kachat.app.services.SendOutcomeUnknownException) {
                    finalizeUnconfirmedSend(part.id, e.txId, owner)
                } else {
                    Log.e("ChatViewModel", "Error retrying a media part", e)
                    chatRepository.updateMessageStatus(part.id, "failed", walletAddress = owner)
                }
                onError?.invoke(UserFacingError.message(e, "Failed to send"))
                return
            }
        }
    }

    /** Re-attempts a failed message, reusing its same id/content — the same placeholder resurrected, not a new message.
     *  Never a Not confirmed one ("warning"): it may have landed, and a second send could post it
     *  twice (iOS d23e6f7a `retryOutgoingMessage`). */
    fun retrySendMessage(message: MessageEntity, onError: ((String) -> Unit)? = null) {
        if (message.deliveryStatus == "warning") return
        val text = message.plaintextBody ?: return
        viewModelScope.launch {
            val owner = runCatching { walletManager.getAddress() }.getOrNull() ?: return@launch
            try {
                // Pending from this moment: a second tap finds nothing left to retry, where the
                // row used to stay Failed and post twice (iOS 4f8e14bb).
                if (!chatRepository.claimFailedSendForRetry(message.id, walletAddress = owner)) return@launch
                refuseIfAccountChanged(owner)
                // with the fee or speed its first try had, priced again from the transaction built now (iOS 7d3fc478
                // `OutgoingMessageFees`, audit 2026-12-08-2 M2, -5 L8)
                val result = walletService.sendKasiaMessage(message.contactId, text, feeRateOverride = retryFeeRates.feeFor(message.id), owner = owner)
                retryFeeRates.forget(message.id)
                finalizeProvisional(
                    message.id,
                    MessageEntity(
                        id = result.txId,
                        contactId = message.contactId,
                        walletAddress = owner,
                        type = com.kachat.app.util.MessageProtocol.TYPE_COMM,
                        direction = "sent",
                        plaintextBody = text,
                        encryptedPayload = result.payloadHex,
                        amountSompi = 0,
                        blockTimestamp = System.currentTimeMillis(),
                        deliveryStatus = "sent"
                    )
                )
            } catch (unknown: com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed: Not confirmed under its own id, never Failed with Retry.
                Log.w("ChatViewModel", "Retried message outcome unknown: marked not confirmed")
                finalizeUnconfirmedSend(message.id, unknown.txId, owner)
                onError?.invoke(UserFacingError.message(unknown, "Failed to send"))
            } catch (e: Exception) {
                Log.e("ChatViewModel", "Error retrying message", e)
                chatRepository.updateMessageStatus(message.id, "failed", walletAddress = owner)
                onError?.invoke(UserFacingError.message(e, "Failed to send"))
            }
        }
    }

    /** A send runs when its turn comes, and the person may have switched accounts since: refused
     *  rather than signed with the new account's key (iOS 4f8e14bb `refuseIfAccountChanged`). */
    private fun refuseIfAccountChanged(owner: String) {
        if (walletManager.getAddress() != owner) {
            throw IllegalStateException(appContext.getString(com.kachat.app.R.string.not_sent_you_switched_accounts))
        }
    }

    /** The same before anything of a send is written: [owner] is the account it was started in, null
     *  where nothing slow came first. */
    private fun wasSentFromOtherAccount(owner: String?, onError: ((String) -> Unit)?): Boolean {
        if (owner == null || sendingAccount() == owner) return false
        Log.w("ChatViewModel", "A send outlasted its account: not sent")
        onError?.invoke(appContext.getString(com.kachat.app.R.string.not_sent_you_switched_accounts))
        return true
    }

    /**
     * A send whose outcome is unknown ([com.kachat.app.services.SendOutcomeUnknownException]):
     * its pending row [provisionalId] takes the transaction's own id and "warning" - Not confirmed,
     * with no Retry - until the delivered copy is read back and settles it to sent (iOS d23e6f7a
     * `markSendUnconfirmed`). A row already gone (deleted meanwhile) stays gone.
     */
    private suspend fun finalizeUnconfirmedSend(provisionalId: String, txId: String, owner: String?) {
        // The send's own account (audit C4): after a switch the active one holds no such row,
        // and the send was left pending - with a Retry after the next start that could post it twice.
        try {
            val row = chatRepository.getMessage(provisionalId, walletAddress = owner) ?: return
            finalizeProvisional(
                provisionalId,
                row.copy(id = txId, blockTimestamp = System.currentTimeMillis(), deliveryStatus = "warning")
            )
        } catch (e: Exception) {
            Log.e("ChatViewModel", "Couldn't mark a send not confirmed", e)
            runCatching { chatRepository.updateMessageStatus(provisionalId, "warning", walletAddress = owner) }
        }
    }

    /**
     * Sends a Kaspa payment via WalletService. Same optimistic pending/failed pattern
     * as [sendMessage], but with no retry entry point — matches iOS explicitly excluding
     * payment retry, since blindly re-sending a payment risks paying twice.
     *
     * [onResult] is (succeeded, errorMessage, txId). A 1:1 chat payment has no sent-confirmation
     * sheet - its bubble is the confirmation (iOS 80a6aae); the txId is null on failure.
     *
     * [note] is the Send KAS sheet's memo (iOS 8d208b2): sealed to the recipient in a
     * `kchat:1:pay:` payload, which the seed also reads back on another device (iOS bfe9f022).
     * The sender's own bubble keeps it from send time ("Sent X KAS — memo", iOS 2be75ed). A payment
     * from the chatting address carries that payload even with no memo (iOS buildPaymentTx);
     * one from a spending address carries none (see below).
     *
     * [sourceSpendingIndex] is the payment's From (iOS 6333dd3 `sendPayment(sourceSpendingIndex:)`):
     * null = the chatting address (the default) - signed with the identity key, change back to
     * it; else that spending address - signed with its own key, change to a never-used address,
     * which is revealed in Manage Addresses (no primary moves) - see
     * [com.kachat.app.services.KaspaWalletEngine.sendSpendingPayment]. Either way it is paid to
     * the contact's chatting address.
     */
    fun sendPayment(
        contactId: String,
        amount: String,
        note: String = "",
        sourceSpendingIndex: Int? = null,
        /** The Send KAS sheet's Fast / Priority / custom extra over the base fee, and its coin
         *  control pick (null = automatic) - both paid / spent exactly (iOS 62c2773). */
        extraFeeSompi: Long = 0L,
        manualUtxos: List<com.kachat.app.services.UtxoEntry>? = null,
        /** The fee the Send KAS sheet's Review showed (iOS 4f8e14bb): a build that would pay
         *  more sends nothing. Null holds it to nothing. */
        expectedFeeSompi: Long? = null,
        onResult: ((Boolean, String?, String?) -> Unit)? = null,
    ) {
        // Exact (iOS 16b64bc, AND-013): "2.3" pays 230,000,000 sompi - a Double multiply and
        // toLong() paid 229,999,999. Comma or dot, at most 8 decimals, nothing above the supply.
        val sompi = KaspaUnit.sompiFromUserText(amount)?.takeIf { it > 0 }
            ?: run { onResult?.invoke(false, com.kachat.app.util.tr(R.string.rel5_enter_valid_amount), null); return }
        // The other network's address is the same key on another chain: never paid (iOS ce20e87).
        com.kachat.app.util.KaspaAddress.otherNetworkMessageRes(contactId)?.let {
            onResult?.invoke(false, appContext.getString(it), null)
            return
        }
        // The message fee pill's custom fee is for messages: a payment neither pays nor clears it
        // (iOS sendPayment has no feeOverride).
        val feeRate: Long? = null
        val memo = note.trim()
        viewModelScope.launch {
            // Paying someone is reaching out to them, like writing to them - and watches for
            // their messages from now on, so a reply their app didn't tag for our inbox still
            // arrives (iOS 1eb4708).
            if (!contactId.equals(walletManager.getAddress(), ignoreCase = true)) {
                chatRepository.acceptChat(contactId)
                chatRepository.watchPaymentDestination(contactId)
            }
            val outcome = chatPaymentSender.send(
                com.kachat.app.services.ChatPaymentSender.Request(
                    contactId = contactId,
                    amountSompi = sompi,
                    memo = memo,
                    sourceSpendingIndex = sourceSpendingIndex,
                    feeRateOverride = feeRate,
                    extraFeeSompi = extraFeeSompi,
                    manualUtxos = manualUtxos,
                    expectedFeeSompi = expectedFeeSompi,
                )
            )
            when (outcome) {
                is com.kachat.app.services.ChatPaymentSender.Outcome.Sent -> {
                    // The From's coins lag the send, as its balance does (~1.5s and ~4s).
                    launch {
                        delay(1_500)
                        refreshSpendingUtxos()
                        delay(2_500)
                        refreshSpendingUtxos()
                    }
                    onResult?.invoke(true, null, outcome.txId)
                }
                // No confirmed coins yet: the bubble is in the chat and the sender's retry timer
                // owns it, so there is no transaction to show (iOS sendPayment returning nil).
                com.kachat.app.services.ChatPaymentSender.Outcome.Deferred -> onResult?.invoke(true, null, null)
                // Not ok with a transaction id: it may have gone (outcome unknown), so the
                // screen shows Not confirmed with Done, never Try Again.
                is com.kachat.app.services.ChatPaymentSender.Outcome.Failed -> onResult?.invoke(false, outcome.message, outcome.unknownTxId)
            }
        }
    }

    /** The deterministic alias on messages THIS CONTACT sends me (what my sync watches) — Chat
     *  Info's "Receiving alias". Derived on demand only; null when derivation fails. */
    fun deriveReceivingAlias(contactId: String): String? =
        try { walletManager.myDeterministicAlias(contactId) } catch (e: Exception) { null }

    /** The deterministic alias on messages I send this contact — Chat Info's "Sending alias". */
    fun deriveSendingAlias(contactId: String): String? =
        try { walletManager.theirDeterministicAlias(contactId) } catch (e: Exception) { null }

    fun getConversation(contactId: String): Conversation? {
        return conversations.value.find { it.contact.id == contactId }
    }

    /** Just [contactId]'s row of [conversations], re-emitting only when that row changes - what an
     *  open thread or board collects, so another chat's new message or unread count doesn't
     *  recompose it. */
    fun conversationFlow(contactId: String): Flow<Conversation?> =
        conversations.map { list -> list.find { it.contact.id == contactId } }.distinctUntilChanged()
    
    fun getMessages(contactId: String): Flow<List<MessageEntity>> {
        return chatRepository.getMessages(contactId)
    }

    // MARK: - Thread history window + load-older paging (iOS inMemoryConversationWindowSize /
    // loadOlderMessagesPageAsync)

    /**
     * Older pages the thread has walked back into, per contact, oldest first. The live window
     * from the store is the newest [THREAD_WINDOW_SIZE] rows; everything before that arrives
     * here a page at a time as the reader scrolls up, and stays for the life of the view model
     * so a re-opened thread does not have to re-page what was already read.
     */
    private val _olderThreadPages = MutableStateFlow<Map<String, List<MessageEntity>>>(emptyMap())
    private val _olderHistoryExhausted = MutableStateFlow<Set<String>>(emptySet())
    private val _loadingOlderContacts = MutableStateFlow<Set<String>>(emptySet())
    private val olderPageJobs = mutableMapOf<String, kotlinx.coroutines.Deferred<Int>>()
    /** The newest window per contact as last emitted, so a page cursor can be taken without a
     *  round trip to the flow. */
    private val latestThreadWindows = java.util.concurrent.ConcurrentHashMap<String, List<MessageEntity>>()

    /** Whether the thread for [contactId] is fetching older history right now. */
    fun isLoadingOlderMessages(contactId: String): Flow<Boolean> =
        _loadingOlderContacts.map { contactId in it }.distinctUntilChanged()

    /** False once a page came back short: there is nothing older to fetch. */
    fun hasOlderMessages(contactId: String): Flow<Boolean> =
        _olderHistoryExhausted.map { contactId !in it }.distinctUntilChanged()

    /**
     * What the open thread renders: the store's live window (newest rows plus sticky handshakes
     * and unsent sends) with the older pages the reader has scrolled into prepended. Deduped by
     * id - a row can sit in both once the window slides - and kept in chain order.
     */
    fun threadMessages(contactId: String): Flow<List<MessageEntity>> = combine(
        chatRepository.getMessageWindow(contactId, THREAD_WINDOW_SIZE, THREAD_UNSENT_STICKY_LIMIT)
            .onEach { window ->
                val previous = latestThreadWindows.put(contactId, window)
                if (previous != null) keepRowsSlidOutOfWindow(contactId, previous, window)
            },
        _olderThreadPages.map { it[contactId].orEmpty() }.distinctUntilChanged(),
    ) { window, _ ->
        // Read here rather than from the flow: [keepRowsSlidOutOfWindow] has just added the rows
        // this window let go of, and the flow may not have brought them yet.
        val older = _olderThreadPages.value[contactId].orEmpty()
        if (older.isEmpty()) return@combine window
        val seen = HashSet<String>(window.size + older.size)
        (older + window)
            .filter { seen.add(it.id) }
            .sortedWith(compareBy<MessageEntity> { it.blockTimestamp }.thenBy { it.id })
    }
        // The merge and sort run over the whole loaded history: never on the collector's (main)
        // thread (audit 2026-11-27 Smoothness S1).
        .flowOn(Dispatchers.Default)

    /**
     * [threadMessages] made ready to draw - placeholders hidden, voice note and photo parts
     * grouped, chess rows picked out - all on [Dispatchers.Default], and only when the rows
     * actually changed (a read flag or another chat's write re-runs the query with the same
     * result). Audit 2026-11-27 Smoothness S1.
     */
    fun threadModel(contactId: String): Flow<com.kachat.app.ui.screens.ChatThreadModel> = flow {
        var previous: com.kachat.app.ui.screens.ChatThreadModel? = null
        threadMessages(contactId).distinctUntilChanged().collect { rows ->
            val model = com.kachat.app.ui.screens.ChatThreadModel.build(rows, previous)
            previous = model
            emit(model)
        }
    }.flowOn(Dispatchers.Default)

    /**
     * While older pages are held, the rows the live window lets go of at its old end (newer
     * messages arrived) go into them: they fell into a gap between the two before, out of the open
     * thread until it was left - a photo's oldest parts among them, "Receiving… 10 of 12" (audit
     * 2026-12-06 H1, Android side; iOS keeps every row of an open chat in memory). With no older
     * pages the window is the whole thread and its old end just moves, as iOS trims on leaving.
     */
    private fun keepRowsSlidOutOfWindow(contactId: String, previous: List<MessageEntity>, window: List<MessageEntity>) {
        val older = _olderThreadPages.value[contactId]
        if (older.isNullOrEmpty()) return
        val slid = com.kachat.app.repository.ThreadWindowSlide.slidOut(previous, window)
        if (slid.isEmpty()) return
        val known = older.mapTo(HashSet()) { it.id }
        val fresh = slid.filter { it.id !in known }
        if (fresh.isEmpty()) return
        // Oldest first, as the pages are kept.
        val merged = (older + fresh).sortedWith(compareBy<MessageEntity> { it.blockTimestamp }.thenBy { it.id })
        _olderThreadPages.update { pages -> if (pages[contactId] == null) pages else pages + (contactId to merged) }
    }

    /** Where the next page starts: the oldest held row, leaving out the window's sticky handshakes
     *  and unsent sends, which stay however old (audit 2026-12-07 H1, see ThreadWindowSlide.pageCursor). */
    private fun oldestLoadedMessage(contactId: String): MessageEntity? =
        com.kachat.app.repository.ThreadWindowSlide.pageCursor(
            _olderThreadPages.value[contactId].orEmpty(),
            latestThreadWindows[contactId].orEmpty(),
        )

    /**
     * Rows gone from the store - deleted on this device, or a pending/failed send replaced by its
     * sent copy under the transaction's id - leave the held older pages too: the window drops them
     * by itself, the pages kept them on screen until the chat was left (audit 2026-12-07 M2).
     */
    private fun dropFromOlderPages(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val gone = ids.toHashSet()
        _olderThreadPages.update { pages ->
            if (pages.values.none { page -> page.any { it.id in gone } }) pages
            else pages.mapValues { (_, page) -> page.filter { it.id !in gone } }
        }
    }

    /** [ChatRepository.finalizeProvisionalMessage], with the replaced row let go of by the older
     *  pages as well (audit 2026-12-07 M2). */
    private suspend fun finalizeProvisional(provisionalId: String, final: MessageEntity) {
        chatRepository.finalizeProvisionalMessage(provisionalId, final)
        if (provisionalId != final.id) dropFromOlderPages(listOf(provisionalId))
    }

    /**
     * Pages one batch of older history into the thread. Returns how many rows were added; zero
     * means the beginning of the conversation has been reached. One fetch per contact at a time:
     * a second caller joins the in-flight one rather than fetching the same page twice.
     */
    suspend fun loadOlderMessages(contactId: String, pageSize: Int = THREAD_OLDER_PAGE_SIZE): Int {
        if (contactId in _olderHistoryExhausted.value) return 0
        olderPageJobs[contactId]?.let { return it.await() }
        val job = viewModelScope.async {
            _loadingOlderContacts.value = _loadingOlderContacts.value + contactId
            try {
                val cursor = oldestLoadedMessage(contactId)
                if (cursor == null) {
                    _olderHistoryExhausted.value = _olderHistoryExhausted.value + contactId
                    return@async 0
                }
                val page = try {
                    chatRepository.getOlderMessagesPage(contactId, cursor, pageSize)
                } catch (e: Exception) {
                    Log.w("ChatViewModel", "Older history page failed", e)
                    emptyList()
                }
                if (page.size < pageSize) {
                    _olderHistoryExhausted.value = _olderHistoryExhausted.value + contactId
                }
                if (page.isEmpty()) return@async 0
                val existing = _olderThreadPages.value[contactId].orEmpty()
                val known = existing.mapTo(HashSet()) { it.id }
                val fresh = page.asReversed().filter { it.id !in known }
                _olderThreadPages.value = _olderThreadPages.value + (contactId to fresh + existing)
                fresh.size
            } finally {
                _loadingOlderContacts.value = _loadingOlderContacts.value - contactId
            }
        }
        olderPageJobs[contactId] = job
        return try { job.await() } finally { olderPageJobs.remove(contactId) }
    }

    private val historyPreloadJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    /**
     * The chat was entered: its stored history comes into memory in the background, 500 rows at
     * a time with a beat between, up to [com.kachat.app.ui.screens.ThreadHistoryPreload]'s cap,
     * so scrolling up moves over messages already loaded instead of waiting on a store read at
     * each trigger and visibly filling in as it goes (iOS d30cc0a). Scrolling's own page loads
     * join an in-flight page, never double it.
     */
    fun preloadThreadHistory(contactId: String) {
        if (historyPreloadJobs[contactId]?.isActive == true) return
        historyPreloadJobs[contactId] = viewModelScope.launch {
            // Let the thread's first frame land before the backlog starts.
            delay(HISTORY_PRELOAD_START_DELAY_MS)
            while (true) {
                if (loadOlderMessages(contactId, pageSize = HISTORY_PRELOAD_PAGE_SIZE) == 0) break
                // Bounded (audit 2026-11-27 Battery R3): a long photo or voice chat stops at the
                // newest few thousand rows / ~16 MB; older rows still page in on scroll.
                val held = _olderThreadPages.value[contactId].orEmpty()
                val stop = withContext(Dispatchers.Default) {
                    !com.kachat.app.ui.screens.ThreadHistoryPreload.mayContinue(held)
                }
                if (stop) break
                delay(HISTORY_PRELOAD_PAGE_GAP_MS)
            }
        }
    }

    /**
     * The thread screen that holds each 1:1 chat now, by a token of its own (audit 2026-12-07 M4,
     * iOS `leaveConversation(viewer:)`). Accept in Message Requests closes that chat's screen and
     * opens a new one for the same contact, and the old one's leaving can come after the new one's
     * entering: it closed the new screen's draft and dropped its history preload. Only the screen
     * that holds a chat lets go of it.
     */
    private val threadViewers = java.util.concurrent.ConcurrentHashMap<String, Any>()

    /** The thread screen [viewer] shows [contactId]: its draft and stored history, held by it. */
    fun openThread(contactId: String, viewer: Any) {
        threadViewers[contactId] = viewer
        openDraft(contactId)
        preloadThreadHistory(contactId)
    }

    /** [viewer] left [contactId]'s thread: the draft is closed and the history let go, unless a
     *  newer screen of the same chat holds them now. */
    fun closeThread(contactId: String, viewer: Any) {
        if (!threadViewers.remove(contactId, viewer)) return
        closeDraft(contactId)
        releaseThreadHistory(contactId)
    }

    /** Another thread screen than [viewer] holds [contactId] now: what is staged in it is that
     *  screen's, not [viewer]'s to clear. */
    fun threadHeldByAnother(contactId: String, viewer: Any): Boolean =
        threadViewers[contactId].let { it != null && it !== viewer }

    /** The chat was left: the load stops and its older history is let go, as iOS lets the normal
     *  memory trim apply again. Re-entering loads it again in the background. */
    fun releaseThreadHistory(contactId: String) {
        historyPreloadJobs.remove(contactId)?.cancel()
        _olderThreadPages.value = _olderThreadPages.value - contactId
        _olderHistoryExhausted.value = _olderHistoryExhausted.value - contactId
    }

    /**
     * Pulls every remaining page in, for "jump to the first message": scrolling first would land
     * on whatever the oldest LOADED row happened to be (iOS jumpToChatStart). Bounded so a store
     * that keeps answering can never spin here forever.
     */
    suspend fun loadAllOlderMessages(contactId: String) {
        var pagesLeft = 200
        while (pagesLeft-- > 0) {
            if (loadOlderMessages(contactId, pageSize = 500) == 0) break
        }
    }

    /**
     * Pages older history in until the thread holds [messageId], for tapping a reply quote whose
     * original is not loaded yet (iOS jumpToReplyOriginal grows the window to the target).
     * Returns false when the conversation ran out without finding it.
     */
    suspend fun loadOlderMessagesUntil(contactId: String, messageId: String): Boolean {
        var pagesLeft = 200
        while (pagesLeft-- > 0) {
            if (_olderThreadPages.value[contactId].orEmpty().any { it.id == messageId }) return true
            if (latestThreadWindows[contactId].orEmpty().any { it.id == messageId }) return true
            if (loadOlderMessages(contactId) == 0) break
        }
        return _olderThreadPages.value[contactId].orEmpty().any { it.id == messageId }
    }

    /**
     * A tapped quote whose original is on neither the thread nor the store: the reply names it,
     * so the repository can go and get it rather than just say no (see
     * ChatRepository.recoverMissingReplyOriginal). Forced: a quote tap retries a known miss.
     */
    fun recoverMissingReplyOriginal(contactId: String, replyToId: String, replyBlockTime: Long) {
        chatRepository.recoverMissingReplyOriginal(contactId, replyToId, replyBlockTime, force = true)
    }

    /** A quoted original deleted on this device, or a gift request row: "not available", never fetched (iOS 65001a63). */
    suspend fun isReplyTargetNotMissing(replyToId: String): Boolean =
        try { chatRepository.isReplyTargetNotMissing(replyToId) } catch (e: Exception) { false }

    /** Older pages belong to the account that read them. */
    private fun resetThreadHistoryForAccountSwitch() {
        // the chat rows' fetch marks are the last account's (iOS f5def5c8, audit 2026-12-05 L15)
        chatRepository.resetChatFetchStates()
        clearAllComposerState()
        _olderThreadPages.value = emptyMap()
        _olderHistoryExhausted.value = emptySet()
        latestThreadWindows.clear()
    }

    init {
        // Avatars stored from .kas profiles before 5.2 stop showing with the profiles themselves
        // (iOS d6ded9d strips its cached profiles on load the same way).
        viewModelScope.launch(Dispatchers.IO) { runCatching { chatRepository.clearStoredKnsAvatars() } }
        // Every account opens with its chat with yourself already there, first in the list -
        // a new or just-imported account included, before any sync (iOS ef4f183).
        viewModelScope.launch {
            walletManager.activeAddressFlow.collect { address ->
                if (address != null) runCatching { chatRepository.ensureSelfConversation(address) }
                // .kas names stop being people's names (iOS 509c0fe) - on every load, not once
                // (iOS ce0b636): one can come back later (a Nextcloud backup another platform or
                // an older build wrote) and it must not stay (iOS ContactsManager.clearKasDomainAliases).
                if (address != null) {
                    runCatching { chatRepository.clearKasDomainNames(address) }
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            walletManager.activeAddressFlow.drop(1).collect { resetThreadHistoryForAccountSwitch() }
        }
    }

    init {
        // Back in front with a chat still open (audit C1): what came in while K was behind Home
        // arrived unread and rang (the hold counts only in the foreground); the person now sees it
        // on screen, so it is read, as on opening the chat.
        viewModelScope.launch {
            notificationHelper.appForegroundFlow.drop(1).collect { foreground ->
                if (!foreground || walletManager.isLoggedOut) return@collect
                notificationHelper.currentContactId?.let { contactId ->
                    runCatching { chatRepository.markAsRead(contactId) }
                }
                notificationHelper.viewingGroupId?.let { groupId ->
                    runCatching { groupRepository.markGroupRead(groupId) }
                }
            }
        }
    }

    fun getReactions(contactId: String): Flow<List<ReactionEntity>> {
        return chatRepository.getReactionsForContact(contactId)
    }

    /** The newest edit per message in this conversation - applied when the bubble is drawn. */
    fun getEdits(contactId: String): Flow<List<com.kachat.app.models.MessageEditEntity>> {
        return chatRepository.getEditsForContact(contactId)
    }

    companion object {
        /**
         * The balance and input count the Send KAS sheet's Max prices (iOS d23e6f7a
         * estimateMaxPaymentAmount): coin control's pick (already resolved against the source's
         * coins), else the source's coins (fresh, confirmed - [refreshSpendingUtxos]) - leaving out
         * coinbase coins, as iOS's candidates do. With no pick and more coins than one transaction
         * can spend, it is what the largest [com.kachat.app.util.KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION]
         * carry, and [PaymentMaxCoins.cappedAtInputLimit] says so; a pick is never cut.
         */
        fun paymentMaxCoins(
            sourceCoins: List<com.kachat.app.services.UtxoEntry>,
            manual: List<com.kachat.app.services.UtxoEntry>?,
        ): PaymentMaxCoins {
            // Node-supplied amounts that are not real values count as nothing (IOS-020).
            fun sum(c: List<com.kachat.app.services.UtxoEntry>) =
                com.kachat.app.util.UtxoMath.checkedTotal(c.map { it.utxoEntry.amount }) ?: 0L
            if (manual != null) {
                val picked = manual.filterNot { it.utxoEntry.isCoinbase }
                return PaymentMaxCoins(sum(picked), picked.size, cappedAtInputLimit = false)
            }
            val coins = sourceCoins.filterNot { it.utxoEntry.isCoinbase }
            val limit = com.kachat.app.util.KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION
            // After a "Not confirmed" send the selector leads with one of its coins, wherever it
            // ranks, so the chunk does too: else Max was the 80 largest, a sum the lead plus 79
            // others can't reach (iOS 46bde0ad `oneTransactionChunk`, audit 2026-12-01-2 L1).
            val spent = if (coins.size > limit) {
                com.kachat.app.util.KaspaUtxoSelector.leadingWith(
                    com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.leading(coins),
                    coins.sortedByDescending { it.utxoEntry.amount },
                ).take(limit)
            } else coins
            return PaymentMaxCoins(sum(spent), spent.size, cappedAtInputLimit = spent.size < coins.size)
        }

        /**
         * The coins a payment's fee preview prices, as (their total, how many): the largest of
         * coin control's pick, or of the source's coins, one by one, until the amount and a little
         * fee are covered (iOS estimatePaymentFee(manualUtxos:)) - the engine's own largest-first
         * selection, also stopping at 80 inputs. The same for either From: a
         * spending-address payment selects its coins exactly as a chatting-address one does
         * (iOS 6333dd3, KaspaWalletEngine.sendSpendingPayment). A busy address used to be priced
         * on every coin it held, in fetch order, past what one send can spend.
         */
        fun paymentFeeInputs(
            paymentCoins: List<com.kachat.app.services.UtxoEntry>,
            manual: List<com.kachat.app.services.UtxoEntry>?,
            sompiNeeded: Long,
        ): Pair<Long, Int> {
            // Node-supplied amounts that are not real values count as nothing (IOS-020).
            var total = 0L
            var count = 0
            for (utxo in (manual ?: paymentCoins).sortedByDescending { it.utxoEntry.amount }.take(com.kachat.app.util.KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION)) {
                total = com.kachat.app.util.UtxoMath.checkedTotal(listOf(total, utxo.utxoEntry.amount)) ?: return 0L to 0
                count++
                if (total >= sompiNeeded + 1000) break // Buffer for fee
            }
            return total to count
        }

        /**
         * [paymentMaxSompi]'s arithmetic: [balanceSompi] over [inputCount] inputs, less the base
         * fee at [feeRate] (rounded up, never under the network minimum - the rate the send pays)
         * with the memo's payload priced in, less the extra. [payloadSize] prices a payload other
         * than the chat payment's own.
         *
         * The extra is the custom one when set. Otherwise a speed above Normal multiplies the
         * base fee of the max send itself, worked out as iOS df4aba6 does: the Normal max first
         * (provisional), then the fee preview's base for sending that much - [provisionalShape]
         * gives its (input count, payload size); by default [inputCount] and the memo's payload
         * for that amount - and extra = base x (multiplier - 1). That base is never under what the
         * preview charges once Max fills the amount in, so the send is always covered (AND-010).
         */
        fun computePaymentMaxSompi(
            balanceSompi: Long,
            inputCount: Int,
            note: String,
            feeRate: Double,
            feeMultiplier: Long,
            customExtraFeeSompi: Long?,
            payloadSize: Int? = null,
            /** The source's per-input signature-script size (a quantum-safe source's is bigger). */
            signatureScriptSize: Int = com.kachat.app.util.KaspaMass.SCHNORR_SIGNATURE_SCRIPT_LEN,
            provisionalShape: ((provisionalSompi: Long) -> Pair<Int, Int>)? = null,
        ): Long {
            // Every chat payment carries its payload, an empty memo too (iOS estimateMaxPaymentAmount).
            val pricedPayloadSize = payloadSize ?: MessageProtocol.estimatedPaymentPayloadSize(note.trim(), balanceSompi)
            val rate = kotlin.math.ceil(feeRate).toLong().coerceAtLeast(com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM)
            fun max(extra: Long?) = com.kachat.app.util.SendFeeModel.maxAfterFees(
                totalSompi = balanceSompi,
                inputCount = inputCount,
                feeRateSompiPerGram = rate,
                customExtraFeeSompi = extra,
                payloadSize = pricedPayloadSize,
                signatureScriptSize = signatureScriptSize,
            )
            if (customExtraFeeSompi != null || feeMultiplier <= 1) {
                return max(customExtraFeeSompi?.coerceAtLeast(0L) ?: 0L)
            }
            val provisional = max(0L)
            if (provisional <= 0L) return 0L
            val (provisionalInputs, provisionalPayload) = provisionalShape?.invoke(provisional)
                ?: (inputCount to (payloadSize ?: MessageProtocol.estimatedPaymentPayloadSize(note.trim(), provisional)))
            val base = com.kachat.app.util.SendFeeModel.baseFee(
                provisionalInputs, rate, provisionalPayload, signatureScriptSize = signatureScriptSize
            )
            return max(com.kachat.app.util.SendFeeModel.extraFee(base, feeMultiplier, null))
        }

        /** The longest a pull-to-refresh wheel stays up; the work itself keeps going. */
        private const val REFRESH_SPINNER_CAP_MS = 15_000L
        /** Newest rows the open thread keeps live from the store - iOS
         *  ChatService.inMemoryConversationWindowSize. Older history pages in on scroll. */
        const val THREAD_WINDOW_SIZE = 160

        /** One scroll-up batch of older history - iOS olderHistoryBatchSize (three ~40-row pages). */
        const val THREAD_OLDER_PAGE_SIZE = 120

        /** Unsent (pending/failed) rows kept sticky in the window - iOS inMemoryUnsentStickyLimit. */
        const val THREAD_UNSENT_STICKY_LIMIT = 50

        /** Whole-history load on entering a chat - iOS d30cc0a (500-row pages, a beat apart). */
        const val HISTORY_PRELOAD_PAGE_SIZE = 500
        const val HISTORY_PRELOAD_PAGE_GAP_MS = 150L
        const val HISTORY_PRELOAD_START_DELAY_MS = 300L

        /** How close to the top of the loaded history counts as "nearing it", in rows - iOS
         *  nearTopPrefetchThresholdIndex. */
        const val THREAD_OLDER_PREFETCH_ROWS = 12


        /** What a long voice note's or multi-part photo's balance check leaves over, so the last
         *  part still has a change output (iOS `KasiaTransactionBuilder.dustThreshold`, 0.2 KAS). */
        private const val MEDIA_PARTS_DUST_SOMPI = 20_000_000L

        /** Rough byte length of a Nextcloud public share link ("https://<host>/s/<token>") for the
         *  live fee preview while media is staged in Nextcloud mode — the real send measures the
         *  actual link exactly, same preview-only contract as [estimatedGroupWirePayloadSize]. */
        private const val NEXTCLOUD_LINK_PREVIEW_BYTES = 100

        /**
         * A handshake we sent that they have not answered - no handshake back, no genuine message
         * back. Their answer of either kind makes the action available again.
         *
         * A handshake costs 0.2 KAS, and the notice banner deliberately stays up until they
         * reply, so the screen looks identical before and after a send: tapping again
         * (reasonably, since nothing appeared to happen) simply spent another 0.2 KAS. Matches
         * iOS's `hasUnansweredOutgoingHandshake`.
         */
        internal fun hasUnansweredOutgoingHandshake(messages: List<MessageEntity>): Boolean {
            val handshake = com.kachat.app.util.MessageProtocol.TYPE_HANDSHAKE
            // Any of ours that didn't fail: a Not confirmed one ("warning", outcome unknown) may
            // have landed, so it counts as out (iOS `hasOutgoingHandshakeMessage`: deliveryStatus
            // != .failed).
            val sentHandshake = messages.any { it.direction == "sent" && it.type == handshake && it.deliveryStatus != "failed" }
            if (!sentHandshake) return false
            val answered = messages.any {
                it.direction == "received" &&
                    (it.type == handshake || !it.plaintextBody.isNullOrBlank())
            }
            return !answered
        }

        /**
         * Whether the "the recipient won't see your messages yet" banner belongs in a 1:1 chat.
         *
         * Cross-platform corrected semantics (desktop's `relationshipState === "established"`,
         * which this is the Android equivalent of):
         *  - Visible from the moment the chat opens. It is NOT gated on having already sent
         *    something, and NOT gated on the composer having text — the whole point is to warn
         *    *before* the user types into the void.
         *  - Hidden only once the relationship is genuinely reciprocated: at least one real
         *    non-handshake message in EACH direction. Evidence in one direction only isn't
         *    enough, and a handshake on its own isn't evidence of communication at all.
         *
         * "Genuine" excludes handshakes (protocol traffic, not conversation) and empty-bodied
         * messages, but counts a payment either way — an actual KAS transfer is real two-way
         * contact even when it carries no note.
         */
        internal fun shouldShowUnnotifiedWarning(messages: List<MessageEntity>): Boolean {
            fun isGenuine(m: MessageEntity): Boolean =
                m.type != com.kachat.app.util.MessageProtocol.TYPE_HANDSHAKE &&
                    (m.type == com.kachat.app.util.MessageProtocol.TYPE_PAY || !m.plaintextBody.isNullOrBlank())

            val hasGenuineOutgoing = messages.any { it.direction == "sent" && isGenuine(it) }
            val hasGenuineIncoming = messages.any { it.direction == "received" && isGenuine(it) }
            // A handshake FROM them also ends the warning: whether it's their acceptance of our
            // handshake or their own initiation, their side provably has the conversation and
            // can see what we send - waiting for a genuine reply made the banner outlive a
            // completed handshake. A sent-but-unanswered handshake keeps it up. Matches iOS.
            val hasIncomingHandshake = messages.any {
                it.direction == "received" && it.type == com.kachat.app.util.MessageProtocol.TYPE_HANDSHAKE
            }

            return !hasIncomingHandshake && !(hasGenuineOutgoing && hasGenuineIncoming)
        }

        /** Matches iOS's `shouldShowRetry` — only failed outgoing non-payment messages can be retried. */
        internal fun shouldShowRetryOption(message: MessageEntity): Boolean =
            message.direction == "sent" && message.deliveryStatus == "failed" && message.type != com.kachat.app.util.MessageProtocol.TYPE_PAY
    }
}
