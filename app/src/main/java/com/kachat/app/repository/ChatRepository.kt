package com.kachat.app.repository

import com.kachat.app.services.quantumsafe.QuantumSafeAccount
import com.kachat.app.services.quantumsafe.QuantumSafeCatchUp
import com.kachat.app.services.quantumsafe.QuantumSafeChatKeyStore
import com.kachat.app.services.quantumsafe.QuantumSafeCipher
import com.kachat.app.services.quantumsafe.QuantumSafeLedger
import com.kachat.app.services.quantumsafe.QuantumSafeReader

import android.util.Log
import com.google.gson.Gson
import com.kachat.app.models.ContactEntity
import com.kachat.app.models.ContactNotificationMode
import com.kachat.app.models.DeletedContactEntity
import com.kachat.app.models.HandshakePayload
import com.kachat.app.models.MessageEntity
import com.kachat.app.models.MessageSyncCursorEntity
import com.kachat.app.models.ReactionEntity
import com.kachat.app.models.UnreadCount
import com.kachat.app.models.displayName
import com.kachat.app.services.ContextualMessageIndexerResponse
import com.kachat.app.services.HandshakeIndexerResponse
import com.kachat.app.services.KasiaIndexerApi
import com.kachat.app.services.KaspaRestApi
import com.kachat.app.services.MeteredNetwork
import com.kachat.app.services.NetworkService
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.PushState
import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.WalletManager
import com.kachat.app.services.database.KaChatDatabase
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.MessageProtocol
import com.kachat.app.util.newestBlockTime
import com.kachat.app.util.MessageReaction
import com.kachat.app.util.MessageReply
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import com.kachat.app.util.PaymentNoticeProof.Verdict as NoticeCheck
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

private fun String.hexToBytes(): ByteArray {
    if (isEmpty()) return ByteArray(0)
    return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

@OptIn(ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
@Singleton
class ChatRepository @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    private val database: KaChatDatabase,
    private val networkService: NetworkService,
    private val walletManager: WalletManager,
    private val settingsRepository: AppSettingsRepository,
    private val notificationHelper: NotificationHelper,
    // Consulted at the notification-posting sites below AND by the poll-loop gate in init:
    // while native FCM push is active AND the app is backgrounded, the server is the
    // notification source for 1:1 handshakes/messages/payments (the iOS repo's PUSH_EXTENSIONS.md §4) and the
    // 2s sync loop pauses entirely (see the gate in init). While the app is foregrounded the
    // local poll posts its own banners (only the open thread is suppressed, inside
    // NotificationHelper) — txId dedupe there collapses a racing push for the same message.
    private val pushState: PushState,
    // Drives the poll loop's metered cadence tiers (see the loop in init) — cellular polls
    // slower than WiFi, in-chat and idle alike.
    private val meteredNetwork: MeteredNetwork,
    // Lazy: ContactNoteService sends through WalletService, which itself depends on this.
    private val contactNotesLazy: dagger.Lazy<com.kachat.app.services.ContactNoteService>,
    private val peerAliasStore: com.kachat.app.services.PeerAliasStore,
    /** Message Requests state - accepted, private, blocked (NO_HANDSHAKE_MESSAGING.md). */
    private val chatRequestStore: ChatRequestStore,
    /** Reactions to your messages, counted as unread (iOS 5455cd09). */
    private val unreadReactions: com.kachat.app.services.UnreadReactions,
    /** 1:1 messages a push told us about, until they are stored (iOS 60c9fd0). */
    private val pushedMessageQueue: com.kachat.app.services.PushedMessageQueue,
    /** Txids of the payment bubbles received payment_notices filed - only the notice's own chain
     *  check may confirm, move or remove them (IOS-083 run 11, [fileNoticeBubble]). */
    private val noticeBubbleStore: com.kachat.app.services.NoticeBubbleStore,
    /** The node a received payment the REST answer can't settle is confirmed with
     *  ([nodeConfirmsIncomingPayment]). Lazy like the services above. */
    private val nodePoolManagerLazy: dagger.Lazy<com.kachat.app.services.NodePoolManager>,
    /** Quantum-safe chats' published keys: this account's own, published once, and others' (iOS QuantumSafeKeyDirectory). */
    private val quantumSafeKeysLazy: dagger.Lazy<com.kachat.app.services.quantumsafe.QuantumSafeKeyService>,
    /** When each contact's incoming photos start to show ([photosUnlockAt]). */
    private val photoUnlockStore: com.kachat.app.services.PhotoUnlockStore,
    /** Typed drafts, which go with the account ([wipeAllLocalDataForAddress]). */
    private val draftStore: com.kachat.app.services.DraftStore,
    /** Kaspa Gifts' notes to oneself are read here ([KaspaGiftNote]). Lazy: it sends through
     *  WalletService, which itself depends on this. */
    private val kaspaGiftsLazy: dagger.Lazy<com.kachat.app.services.covenants.KaspaGiftManager>,
    /** Someone asking through this account's referral link joins Chats: its pot is read on the sweep's beat (iOS cbf88b2d
     *  `GiftRequestManager.checkWhileOpen`). Lazy: it files its rows here. */
    private val giftRequestsLazy: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestManager>,
    /** The group backstop on the sweep's beat (iOS `lastForegroundGroupCatchUpAt`, 1c54aa68 `sweepGroupCatchUpIsDue`).
     *  Lazy: it reaches groups, which reach back here. */
    private val groupScanningLazy: dagger.Lazy<com.kachat.app.services.GroupScanningService>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()

    /** One sync at a time - see [syncMessages]. Declared before the poll loop in init uses it. */
    private val syncMutex = kotlinx.coroutines.sync.Mutex()

    /** Goes up with every sign-in, sign-out and change of account. A sync belongs to the one it
     *  started under: the account that was left must not use up the next one's first sync (iOS
     *  345a03c3, audit 2026-12-03 M16). 0 until the signed-in account is known. */
    private val signInEpoch = kotlinx.coroutines.flow.MutableStateFlow(0)

    /** The [signInEpoch] the full sync running now is for; -1 with none running. */
    @Volatile
    private var fullSyncEpoch = -1

    /** Payments being, or that were, looked for this run, as "account|txid" ([followReceivedPayment]). */
    private val lookedForPayments = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Where each account's history ends and live traffic begins ([loadLiveBaseline]). */
    private val liveBaselines = LiveBaselines()

    /** Side transactions (reactions, edits, notes) handled already: skipped before any decrypt (iOS 1c54aa68). */
    private val handledSideTxIds = HandledSideTxIds()

    /** Bumped whenever a message is added to or removed from the open chat, and when one is opened; when it last was. */
    private val openChatMoves = kotlinx.coroutines.flow.MutableStateFlow(0)
    @Volatile private var openChatActivityAt = 0L

    init {
        scope.launch {
            walletManager.signedInAddressFlow.collect { address ->
                signInEpoch.value = signInEpoch.value + 1
                // quantum-safe chat keys follow the same account (none for a wallet-only one): a send or payment right after
                // launch or a switch is sealed with a chat's key before anything was read (iOS GroupChatService 5.6)
                QuantumSafeChatKeyStore.setAccount(address?.takeIf { !com.kachat.app.services.WalletOnly.isOn })
            }
        }
    }

    init {
        // A quantum-safe message read before its chat's setup was: that chat is fetched again once the key is known
        // (iOS `.quantumSafeChatKeyLearned`, `refetchAfterQuantumSafeKey`).
        scope.launch {
            QuantumSafeChatKeyStore.learned.collect { refetchAfterQuantumSafeKey(it.peer, it.account) }
        }
    }

    /** Their quantum-safe key, ahead of the next text (which then carries the setup without waiting on a read). */
    fun prefetchQuantumSafeKey(contactId: String) {
        runCatching { quantumSafeKeysLazy.get().prefetch(contactId) }
    }

    /** What sealing a text to [contactId] adds to its size now ([com.kachat.app.services.quantumsafe.QuantumSafeKeyService.sealOverhead]). */
    fun quantumSafeSealOverhead(contactId: String): Int =
        runCatching { quantumSafeKeysLazy.get().sealOverhead(contactId) }.getOrDefault(MessageProtocol.ECIES_OVERHEAD)

    private fun noteQuantumSafeWaiting(myAddress: String, contactId: String, blockTime: Long) =
        QuantumSafeCatchUp.noteWaiting(myAddress, contactId, blockTime)

    /** Chats whose re-read after a key came in is on its way: "account|contact". */
    private val quantumSafeRefetching = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * A chat key that messages had waited for came in (its setup read after them, as on a restored phone, where a chat's
     * two directions are fetched apart): that chat's cursors go back to its earliest message that waited, and it's fetched
     * again, so the readable copies come in. At most a few times a session per chat ([mayRewindForRecovery]). Saved until it
     * ran: one that can't run now (offline, a Message Request, K closed) is tried again by each full read.
     */
    private fun refetchAfterQuantumSafeKey(peer: String, account: String) {
        if (QuantumSafeCatchUp.waitingSince(account, peer) == null) return
        QuantumSafeCatchUp.noteReady(account, peer)
        val key = "${account.lowercase()}|${peer.lowercase()}"
        if (!quantumSafeRefetching.add(key)) return
        scope.launch {
            var ran = false
            try {
                // not while a sync is running: its fetches read the cursors this moves
                var waited = 0
                while (syncMutex.isLocked && waited < 60) { delay(1_000); waited++ }
                if (!isActiveWalletAddress(account)) return@launch
                val contact = database.contactDao().getContact(peer, account)
                    ?: database.contactDao().getContact(peer.lowercase(), account) ?: return@launch
                val api = networkService.indexerApi.value ?: return@launch
                if (!mayRewindForRecovery(account, contact.id)) return@launch
                val earliest = QuantumSafeCatchUp.waitingSince(account, peer) ?: return@launch
                Log.i("ChatRepository", "A quantum-safe chat key came in for ${contact.id.takeLast(10)} - fetching it again")
                val floor = (earliest - 60_000).coerceAtLeast(0L)
                database.messageDao().rewindMessageSyncCursors(contact.id, account, floor)
                // back there for good now: whatever interrupts the fetch, the next one starts from it
                QuantumSafeCatchUp.clearWaiting(account, peer, earliest)
                outgoingSyncedAt.remove("$account|${contact.id}")
                syncContextualMessages(account, api, onlyContactIds = setOf(contact.id))
                recheckPaymentMemos(account, floor, onlyContactId = contact.id)
                ran = true
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatRepository", "Re-fetching a quantum-safe chat failed", e)
            } finally {
                quantumSafeRefetching.remove(key)
                // another of the chat's keys came in while this ran
                if (ran && peer.lowercase() in QuantumSafeCatchUp.owedRereads(account)) refetchAfterQuantumSafeKey(peer, account)
            }
        }
    }

    /**
     * Quantum-safe messages this account read past without being able to open them (K Desktop 5.6 (26), owner 2026-12-21):
     * a K from before 5.6, or this account without its words here, took them for someone else's and moved every cursor on,
     * the setup with the chat's key included, so what this account's other device sent and got that way never showed here.
     * Once per account all of it goes back to the day before the first one could be sent: chats both ways, handshakes, the
     * inbox (groups: `GroupRepository`). What's here already is skipped by its txid, and what was read past comes in read
     * and silent ([isBackfill]). True while the account is being caught up; [runSync] marks it done once every chat was read to its end.
     */
    private suspend fun rewindForQuantumSafeCatchUp(myAddress: String): Boolean {
        if (!canReadQuantumSafe(myAddress)) return false
        if (!QuantumSafeCatchUp.isDue(myAddress, QuantumSafeCatchUp.Part.CHATS)) return false
        // taken back before: the cursors moved on from there as their messages were saved
        if (!QuantumSafeCatchUp.isDue(myAddress, QuantumSafeCatchUp.Part.CHATS_REWOUND)) return true
        val floor = QuantumSafeCatchUp.BEGAN_MS
        // saved before anything moves: a run cut short here starts over, and never lowers it
        QuantumSafeCatchUp.noteReadTo(
            myAddress, database.messageDao().getIncomingReadTo(myAddress, floor).associate { it.contactId to it.lastBlockTime }
        )
        settingsRepository.handshakeSyncCursor(myAddress).first()?.takeIf { it > floor }?.let {
            settingsRepository.setHandshakeSyncCursor(myAddress, floor)
        }
        settingsRepository.handshakeOutSyncCursor(myAddress).first()?.takeIf { it > floor }?.let {
            settingsRepository.setHandshakeOutSyncCursor(myAddress, floor)
        }
        // not under an inbox read running now (a handshake push starts one of its own), which would write its place back
        inboxSyncMutex.withLock { chatRequestStore.rewindInboxCursor(myAddress, floor) }
        val rewound = database.messageDao().rewindMessageSyncCursorsForWallet(myAddress, floor)
        // own sends too, whatever lane they're in, with this read
        outgoingSyncedAt.keys.removeAll { it.startsWith("$myAddress|") }
        legacyOutgoingAliasPolledAt.keys.removeAll { it.startsWith("$myAddress|") }
        QuantumSafeCatchUp.noteDone(myAddress, QuantumSafeCatchUp.Part.CHATS_REWOUND)
        Log.i("ChatRepository", "Quantum-safe chats: $rewound stream(s) read again from December 18, for messages an older K couldn't open")
        return true
    }

    /** Whether this account's quantum-safe messages can be opened now. With no words here it reads them blind: it's caught
     *  up (again) once they're back. */
    private suspend fun canReadQuantumSafe(myAddress: String): Boolean {
        val account = walletManager.getActiveAccount() ?: return false
        if (!account.address.equals(myAddress, ignoreCase = true)) return false
        if (account.mnemonic.isBlank()) {
            QuantumSafeCatchUp.forgetDone(myAddress)
            return false
        }
        // the words take a moment to work the keys out of (PBKDF2)
        val keys = kotlinx.coroutines.withContext(Dispatchers.Default) {
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager) }.getOrNull()
        } ?: return false
        return keys.account == myAddress.lowercase() && !QuantumSafeChatKeyStore.cannotReadNow
    }

    /**
     * Payments since [floor] that were filed with no memo, read once more for one sealed the quantum-safe way: only the
     * memo is added to the payment already here. A received one's payload counts only when its signatures check out, as
     * [processPayment]'s does. False when one couldn't be read just now.
     */
    private suspend fun recheckPaymentMemos(myAddress: String, floor: Long, onlyContactId: String? = null): Boolean {
        val restApi = networkService.kaspaRestApi.value ?: return false
        val rows = database.messageDao().getPaymentsWithoutMemo(myAddress, floor, PAYMENT_MEMO_RECHECKS)
            .filter { onlyContactId == null || it.contactId == onlyContactId }
        var complete = true
        for (row in rows) {
            if (noticeBubbleStore.isNoticeBubble(myAddress, row.id)) continue
            val body = row.plaintextBody ?: continue
            delay(PAYMENT_MEMO_RECHECK_SPACING_MS)
            if (!isActiveWalletAddress(myAddress)) return false
            try {
                val tx = restApi.getTransactionWithInputAddresses(row.id)
                val payload = tx.payload?.takeIf { it.isNotEmpty() }?.let { runCatching { it.hexToBytes() }.getOrNull() } ?: continue
                if (MessageProtocol.quantumSafePaymentRecord(payload) == null) continue
                val key = accountKey(myAddress) ?: return false
                val memo = if (row.direction == "received") {
                    val verdict = com.kachat.app.util.KaspaSignatureVerifier.checkReceivedTransaction(tx, myAddress) { previousTxId, index ->
                        com.kachat.app.util.KaspaSignatureVerifier.outputAt(restApi.getTransaction(previousTxId), index)
                    }
                    if (paymentSignatureCheck(verdict) != com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck.Valid ||
                        !verdict.sender.equals(row.contactId, ignoreCase = true)
                    ) continue
                    MessageProtocol.decryptPaymentPayload(payload, key, quantumSafeContext(key, row.contactId))
                } else {
                    val recipientKey = runCatching { KaspaAddress.decode(row.contactId).second }.getOrNull() ?: continue
                    MessageProtocol.decryptSentPayment(payload, key, recipientKey, quantumSafeContext(key, row.contactId))
                }
                if (memo == null) {
                    notePaymentMemoWaiting(myAddress, row.contactId, payload, row.blockTimestamp)
                    continue
                }
                QuantumSafeLedger.noteIfSealed(row.id, tx.payload)
                val text = memo.message.trim()
                if (text.isNotEmpty()) database.messageDao().addPaymentMemo(row.id, myAddress, was = body, body = "$body — $text")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // one the REST API doesn't have isn't asked for again; anything else is
                if ((e as? retrofit2.HttpException)?.code() != 404) complete = false
            }
        }
        return complete
    }

    /** A payment whose memo is sealed with a chat key not learned here yet: read again once it is ([refetchAfterQuantumSafeKey]). */
    private fun notePaymentMemoWaiting(myAddress: String, peer: String, payload: ByteArray, blockTime: Long) {
        val convId = MessageProtocol.quantumSafePaymentRecord(payload)?.let { QuantumSafeCipher.messageConvId(it) } ?: return
        if (QuantumSafeChatKeyStore.key(convId) == null) noteQuantumSafeWaiting(myAddress, peer, blockTime)
    }

    private val storedSetupsTried = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * A message already here (an archive brought it, its chat's key it didn't): when it's a setup whose key isn't known,
     * it's opened for the key all the same, or every quantum-safe message after it would wait for good (K Desktop 5.6 (26)).
     */
    private fun learnKeyFromStoredSetup(myAddress: String, contactId: String, payloadHex: String, privateKey: ByteArray) {
        // a setup is over 1,230 bytes, base64, then hex: anything shorter is passed over undecoded (iOS audit 2026-12-21 B2)
        if (contactId == myAddress || payloadHex.length <= 3_200 || !payloadHex.startsWith(SETUP_PAYLOAD_START, ignoreCase = true)) return
        val sealed = runCatching { decodeContextualMessagePayload(payloadHex) }.getOrNull() ?: return
        val setup = QuantumSafeCipher.parseSetup(sealed) ?: return
        if (QuantumSafeChatKeyStore.key(setup.convId) != null) return
        // once a run: the rewind window serves the same rows on every pass, and one that isn't ours never opens
        if (!storedSetupsTried.add("$myAddress|${QuantumSafeCipher.hex(setup.convId)}")) return
        runCatching { QuantumSafeReader.open(sealed, quantumSafeContext(privateKey, contactId)) }
    }

    init {
        // payments are read once more a little after K opens
        scope.launch {
            var secondLook: kotlinx.coroutines.Job? = null
            notificationHelper.appForegroundFlow.collect { inFront ->
                if (inFront && secondLook?.isActive != true) secondLook = scope.launch { readPaymentsOnceMore() }
            }
        }
        // A hidden request rings once its sender's name is known (Who Can Message You?, audit
        // 2026-11-24 #13): asked again when names land (2 s, as iOS), when chats arrive (1 s) and
        // when the choice changes.
        scope.launch {
            kotlinx.coroutines.flow.merge(
                com.kachat.app.services.kachatnames.KachatNamesRegistry.identityRevision.debounce(2_000).map { },
                getContacts().debounce(1_000).map { },
                com.kachat.app.services.WhoCanMessage.flow(appContext).map { },
            ).collect {
                try {
                    announceNamedHiddenRequests()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ChatRepository", "Announcing hidden requests failed", e)
                }
            }
        }
    }

    init {
        // The live 1:1 receive path while the app is open, and the no-push fallback behind it
        // (audit 2026-11-25 A1/B1/S1, A3/S2/B4/N7). Android has no live UTXO subscription for 1:1
        // chats, so the indexer poll is the live path, shaped like iPhone's (K-iPhone CLAUDE.md
        // "Foreground contact sweep", [ChatPollSchedule]):
        //  - the open 1:1 chat, and only it, on a 2 s tick (5 s metered);
        //  - a contact sweep - 12 contacts: the 4 most recent plus a rotating slice of the rest,
        //    with incoming handshakes, the inbox and payments - on the shared ForegroundBeat
        //    (30 s Wi-Fi / 60 s metered, twice that with push active), counted from the end of
        //    the last sweep;
        //  - a catch-up sweep of the 40 most recent chats, outgoing handshakes too, at process
        //    start and on coming back after five minutes or more.
        // In the background: nothing while push delivers, or while nothing could be shown (signed
        // out, notifications off in K or in Android); otherwise (no push) a light pass every five
        // minutes - incoming reads only. Signed out: nothing at all until someone signs in.
        // Message retention, once a launch, matching iOS's on-launch prune: never on a launch Android made in the background
        // (a push), but once K is on screen, with the setting as it is then (iOS 8e1c3500 `AppActiveGate`). A store that
        // refuses only skips it until next time.
        scope.launch {
            try {
                com.kachat.app.util.AppActiveGate.awaitActive()
                pruneOldMessages()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("ChatRepository", "Retention skipped, the store refused: ${e.message}")
            }
        }
        // when anything in the open chat last moved: opening it, a send, a message in (iOS 75f61141 `openChatActivityMark`)
        scope.launch {
            combine(notificationHelper.currentContactIdFlow, signInEpoch) { open, _ -> open }.collectLatest { open ->
                if (open == null) return@collectLatest
                val wallet = walletManager.getActiveAccount()?.address ?: return@collectLatest
                try {
                    database.messageDao().getChatActivityMark(open, wallet).distinctUntilChanged().collect {
                        openChatActivityAt = System.currentTimeMillis()
                        openChatMoves.value++
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ChatRepository", "Watching the open chat: ${e.message}")
                }
            }
        }
        scope.launch {
            // Consecutive passes in which the indexer errored (see noteIndexerError): backs the
            // tick and the sweep off so a dead indexer isn't asked at the fast cadence forever.
            var consecutiveIndexerFailures = 0
            var nextSweepAt = 0L
            var lastCatchUpAt = 0L
            var lastPassEndAt = 0L
            var returnedToFront = false
            // The sign-in all of the above is about.
            var passesFor = signInEpoch.first { it > 0 }
            while (true) {
                // Guarded: this loop runs for the whole process lifetime, and one uncaught throw
                // (a DataStore read, a Room call outside the per-item guards) would kill it and
                // silently stop all live chat refresh until the process is restarted.
                try {
                    if (walletManager.isLoggedOut) {
                        walletManager.loggedOutFlow.first { !it }
                        nextSweepAt = 0L
                        lastCatchUpAt = 0L
                        continue
                    }
                    // Another account, even when its sign-out went by unseen between two looks (the
                    // account menu signs out and in within a frame): its own catch-up first (M16).
                    val epoch = signInEpoch.value
                    if (epoch != passesFor) {
                        passesFor = epoch
                        nextSweepAt = 0L
                        lastCatchUpAt = 0L
                        consecutiveIndexerFailures = 0
                    }
                    if (!notificationHelper.isAppInForeground) {
                        val mode = backgroundPollMode()
                        if (mode == ChatPollSchedule.Background.PAUSE) {
                            // Payments made while paused are never pushed (a plain KAS payment
                            // gets no push): the first sync back fetches them from here on (iOS
                            // 20155aa). Suspends (no polling) until the front or no push.
                            requestPaymentCatchUp(lookBackMs = 2 * 60 * 1000L)
                            awaitBackgroundPollWanted()
                        } else {
                            val sinceLast = System.currentTimeMillis() - lastPassEndAt
                            if (sinceLast < ChatPollSchedule.BACKGROUND_LIGHT_INTERVAL_MS) {
                                // Coming back to the front ends the wait at once.
                                kotlinx.coroutines.withTimeoutOrNull(ChatPollSchedule.BACKGROUND_LIGHT_INTERVAL_MS - sinceLast) {
                                    notificationHelper.appForegroundFlow.first { it }
                                }
                            } else {
                                runPollPass(PollPass.BACKGROUND)
                                lastPassEndAt = System.currentTimeMillis()
                            }
                        }
                        if (notificationHelper.isAppInForeground) {
                            returnedToFront = true
                            nextSweepAt = 0L
                        }
                        continue
                    }
                    val startedAt = System.currentTimeMillis()
                    val pass = when {
                        lastCatchUpAt == 0L ||
                            (returnedToFront && startedAt - lastCatchUpAt >= ChatPollSchedule.CATCH_UP_MIN_GAP_MS) -> PollPass.CATCH_UP
                        startedAt >= nextSweepAt -> PollPass.SWEEP
                        else -> PollPass.OPEN_CHAT
                    }
                    returnedToFront = false
                    sawIndexerErrorThisCycle = false
                    var ran = true
                    try {
                        ran = runPollPass(pass)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        sawIndexerErrorThisCycle = true
                        Log.w("ChatRepository", "Poll-loop sync cycle failed", e)
                    }
                    consecutiveIndexerFailures =
                        if (sawIndexerErrorThisCycle) consecutiveIndexerFailures + 1 else 0
                    // Only a note on the wipe-and-resync sheet: a failed read's cursor stays put
                    // and this loop keeps retrying, and the next clean cycle clears it (iOS 76aec44f).
                    _syncTrouble.value = consecutiveIndexerFailures >= SYNC_TROUBLE_AFTER_FAILED_CYCLES
                    val endedAt = System.currentTimeMillis()
                    lastPassEndAt = endedAt
                    if (pass != PollPass.OPEN_CHAT && !ran) {
                        // It read nothing for this account (the last one's sync still held the
                        // turn, or no indexer yet), so it isn't done: again in a moment.
                        nextSweepAt = endedAt + ChatPollSchedule.SKIPPED_PASS_RETRY_MS
                        if (networkService.indexerApi.value == null) {
                            // No indexer configured: nothing to read until there is one, never a pass
                            // every 3 s for as long as K is open. Leaving the app or the account ends
                            // the wait too (audit 2026-12-07 L20).
                            combine(networkService.indexerApi, notificationHelper.appForegroundFlow, signInEpoch) { api, foreground, signIn ->
                                ChatPollSchedule.noIndexerWaitEnds(api != null, foreground, signIn != epoch)
                            }.first { it }
                            continue
                        }
                    } else if (pass != PollPass.OPEN_CHAT) {
                        // someone asking through this account's referral link joins Chats (iOS cbf88b2d, owner 2026-12-06);
                        // never on a wallet-only account (iOS 8004db51)
                        if (!com.kachat.app.services.WalletOnly.isOn) {
                            runCatching { giftRequestsLazy.get().checkWhileOpen() }
                            // missed group messages and invites, while K sits open (iOS sweep; skipped while the live pass keeps up)
                            runCatching { groupScanningLazy.get().sweepCatchUpIfDue() }
                        }
                        // what the indexer listed late, beside the loop
                        scope.launch { lookBackIfDue() }
                        if (pass == PollPass.CATCH_UP) lastCatchUpAt = endedAt
                        val interval = ChatPollSchedule.sweepIntervalMs(
                            com.kachat.app.services.ForegroundBeat.intervalMs, pushState.isActive, consecutiveIndexerFailures
                        )
                        nextSweepAt = ChatPollSchedule.nextSweepAt(endedAt, interval)
                    }
                    // Until the next sweep, or the open chat's next tick; opening a chat, leaving
                    // the app or a change of account ends the wait early.
                    val moved = openChatMoves.value
                    val tickAt = if (notificationHelper.currentContactId != null) {
                        endedAt + ChatPollSchedule.openChatTickMs(
                            meteredNetwork.isMetered, consecutiveIndexerFailures,
                            liveDelivery = pushState.isActive, sinceActivityMs = endedAt - openChatActivityAt,
                        )
                    } else Long.MAX_VALUE
                    val waitMs = minOf(tickAt, nextSweepAt) - System.currentTimeMillis()
                    if (waitMs > 0) {
                        kotlinx.coroutines.withTimeoutOrNull(waitMs) {
                            combine(notificationHelper.currentContactIdFlow, notificationHelper.appForegroundFlow, signInEpoch, openChatMoves) { open, foreground, signIn, moves ->
                                !foreground || signIn != epoch || (open != null && tickAt == Long.MAX_VALUE) || (open != null && moves != moved)
                            }.first { it }
                        }
                        // something in the open chat moved: the fast pace at once, never sooner than a tick after the last read
                        if (openChatMoves.value != moved && consecutiveIndexerFailures == 0) {
                            val soonest = endedAt + ChatPollSchedule.OPEN_CHAT_TICK_MS - System.currentTimeMillis()
                            if (soonest > 0) delay(soonest)
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ChatRepository", "Poll loop iteration failed", e)
                    delay(ChatPollSchedule.TICK_BACKOFF_CAP_MS)
                }
            }
        }
    }

    /** What one poll-loop pass reads - see the loop in init and [syncContextualMessages]. */
    internal enum class PollPass {
        /** The open 1:1 chat only (its incoming and own sends). */
        OPEN_CHAT,

        /** The open chat plus a window of 12 contacts, incoming handshakes, the inbox, payments. */
        SWEEP,

        /** [SWEEP] over the 40 most recent chats, outgoing handshakes too: at start and on return. */
        CATCH_UP,

        /** In the background without push: [SWEEP]'s reads minus own sends and alias discovery. */
        BACKGROUND,
    }

    /** One pass of the poll loop. Skipped while a full sync runs: that one reads everything. False
     *  when this account still needs the pass: the full sync running was started for another
     *  sign-in, or [runSync] stopped before its end. */
    private suspend fun runPollPass(pass: PollPass): Boolean {
        if (!syncMutex.tryLock()) return fullSyncEpoch == signInEpoch.value
        return try {
            runSync(pass)
        } finally {
            syncMutex.unlock()
        }
    }

    /** Whether notifications from K can show at all: K's own switch and Android's. */
    private suspend fun notificationsCanShow(): Boolean =
        settingsRepository.notificationsEnabled.first() &&
            androidx.core.app.NotificationManagerCompat.from(appContext).areNotificationsEnabled()

    private suspend fun backgroundPollMode(): ChatPollSchedule.Background = ChatPollSchedule.background(
        pushActive = pushState.isActive,
        signedIn = !walletManager.isLoggedOut,
        notificationsOn = notificationsCanShow(),
    )

    /** Suspends until K is in front, or the background needs the no-push fallback after all. */
    private suspend fun awaitBackgroundPollWanted() {
        combine(
            notificationHelper.appForegroundFlow,
            pushState.pushActive,
            walletManager.loggedOutFlow,
            settingsRepository.notificationsEnabled,
        ) { foreground, pushActive, loggedOut, notificationsOn ->
            foreground || ChatPollSchedule.background(
                pushActive = pushActive,
                signedIn = !loggedOut,
                notificationsOn = notificationsOn &&
                    androidx.core.app.NotificationManagerCompat.from(appContext).areNotificationsEnabled(),
            ) == ChatPollSchedule.Background.LIGHT
        }.first { it }
    }

    /** Sync has been failing for a while right now, as opposed to one bad cycle. */
    private val _syncTrouble = kotlinx.coroutines.flow.MutableStateFlow(false)
    val syncTrouble: kotlinx.coroutines.flow.StateFlow<Boolean> = _syncTrouble

    /** Set by the fetch-failure catch blocks each cycle — the poll loop's backoff signal. */
    @Volatile
    private var sawIndexerErrorThisCycle = false

    /** Every indexer read failure this process, from any sync: a sync compares it before and
     *  after to learn whether all its phases succeeded (see [syncMessages]). */
    private val indexerErrorCount = java.util.concurrent.atomic.AtomicLong(0)

    private fun noteIndexerError() {
        sawIndexerErrorThisCycle = true
        indexerErrorCount.incrementAndGet()
    }

    /**
     * Re-scopes to whichever account is active right now, and automatically re-emits if the
     * user switches accounts — every read below is built on top of this so no caller (nor any
     * ViewModel built once at construction time) needs its own account-switch handling.
     */
    private fun <T> scopedToActiveAccount(query: (walletAddress: String) -> Flow<T>, whenNoAccount: T): Flow<T> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(whenNoAccount) else query(address)
        }
    }

    fun getMessages(contactId: String): Flow<List<MessageEntity>> {
        return scopedToActiveAccount({ address -> database.messageDao().getMessagesForContact(contactId, address) }, emptyList())
            .survivingCursorWindowErrors("messages of a chat")
    }

    /** A whole conversation for the chess board: without the payloads of messages already read (see the DAO). */
    fun getChessMessages(contactId: String): Flow<List<MessageEntity>> {
        return scopedToActiveAccount({ address -> database.messageDao().getChessMessagesForContact(contactId, address) }, emptyList())
            .survivingCursorWindowErrors("chess board's messages")
    }

    /**
     * The newest [limit] messages of a conversation plus its sticky rows - see the DAO. A few rows
     * past the window are read too: a multi-part photo or voice note the window cuts keeps its
     * older parts, or it read "Receiving… 10 of 12" until history was paged in (iOS 1e8a5e22
     * `fetchConversationWindows`, audit 2026-12-06 H1).
     */
    fun getMessageWindow(contactId: String, limit: Int, unsentLimit: Int): Flow<List<MessageEntity>> {
        return scopedToActiveAccount(
            { address ->
                database.messageDao()
                    .getMessageWindowForContact(contactId, address, limit + PartGroupCut.STORE_WINDOW_REACH, unsentLimit)
                    .map { rows -> PartGroupCut.windowKeepingPartGroups(rows, limit, unsentLimit) }
            },
            emptyList(),
        ).survivingCursorWindowErrors("chat window")
    }

    /** See [com.kachat.app.repository.survivingCursorWindowErrors]: re-read until it can be, never ended. */
    private fun <T> Flow<T>.survivingCursorWindowErrors(what: String): Flow<T> =
        survivingCursorWindowErrors(changed = ::messagesChanged) { attempt, waitsForChange, cause ->
            if (waitsForChange) {
                Log.e("ChatRepository", "The $what still can't be read; keeping what is shown until the messages change", cause)
            } else {
                Log.w("ChatRepository", "Re-reading the $what after a CursorWindow error (attempt ${attempt + 1})", cause)
            }
        }

    /** Each change to the messages table, from when it is collected (Room's own invalidation). */
    private fun messagesChanged(): Flow<Unit> = kotlinx.coroutines.flow.callbackFlow {
        val observer = object : androidx.room.InvalidationTracker.Observer("messages") {
            override fun onInvalidated(tables: Set<String>) {
                trySend(Unit)
            }
        }
        database.invalidationTracker.addObserver(observer)
        awaitClose { database.invalidationTracker.removeObserver(observer) }
    }

    /** One page of a conversation's history older than [before], newest first. */
    suspend fun getOlderMessagesPage(contactId: String, before: MessageEntity, limit: Int): List<MessageEntity> {
        val address = try { walletManager.getAddress() } catch (_: Exception) { return emptyList() }
        return database.messageDao().getMessagesForContactBefore(contactId, address, before.blockTimestamp, before.id, limit)
    }

    /** Per contact: first message time and whether you ever sent anything (Message Requests). */
    fun getContactMessageStats(): Flow<List<com.kachat.app.services.database.ContactMessageStats>> = contactMessageStatsShared

    /** Each chat's newest message time in [walletAddress], for the push registration's order. */
    suspend fun latestMessageTimes(walletAddress: String): Map<String, Long> =
        database.messageDao().getLatestMessagePerContact(walletAddress, MessageEntity.HIDDEN_PLACEHOLDERS)
            .first().associate { it.contactId to it.blockTimestamp }

    /** The active wallet's Message Requests state; re-emits on any change. */
    fun chatRequestStateFlow(): Flow<ChatRequestState> = chatRequestStore.stateFlow()

    fun getLatestMessages(): Flow<List<MessageEntity>> = latestMessagesShared

    // The chat-list reads, one live query each however many view models collect them (the shell's
    // dock badge, the Chats tab and an open thread each hold a ChatViewModel): Room re-runs every
    // subscribed copy on each write to `messages`. Stopped 5 s after the last collector leaves,
    // with the cached value dropped then, so a later collector never starts from a stale list.
    private val latestMessagesShared: Flow<List<MessageEntity>> by lazy {
        scopedToActiveAccount({ address -> database.messageDao().getLatestMessagePerContact(address, MessageEntity.HIDDEN_PLACEHOLDERS) }, emptyList())
            .shareIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000, 0), replay = 1)
    }
    private val unreadCountsShared: Flow<List<UnreadCount>> by lazy {
        scopedToActiveAccount({ address ->
            kotlinx.coroutines.flow.combine(
                database.messageDao().getUnreadCounts(address, MessageEntity.HIDDEN_PLACEHOLDERS),
                // a reaction to a message of yours counts as one there does (iOS 5455cd09, owner 2026-12-28)
                unreadReactions.chatCounts(address),
            ) { messages, reactions -> withReactions(messages, reactions) }
        }, emptyList())
            .shareIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000, 0), replay = 1)
    }
    private val contactMessageStatsShared: Flow<List<com.kachat.app.services.database.ContactMessageStats>> by lazy {
        scopedToActiveAccount({ address -> database.messageDao().getContactMessageStats(address) }, emptyList())
            .shareIn(scope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000, 0), replay = 1)
    }

    /**
     * The words of every message in the private chats and the bots', for the Chats search (iOS 0cfb9cd4
     * `searchableMessages`): an edited message with its newest words, a payment as it's shown. Which of the chats are
     * looked through (no requests, blocked or deleted ones) is the list's to say
     * ([com.kachat.app.services.MessageSearch.find]).
     */
    suspend fun searchableMessages(): List<com.kachat.app.services.SearchableMessage> = kotlinx.coroutines.withContext(Dispatchers.Default) {
        val address = runCatching { walletManager.getAddress() }.getOrNull()
        if (address.isNullOrEmpty()) return@withContext emptyList()
        val edits = database.messageEditDao().getAllEditsOnce(address).filter { it.contactId != null && it.deliveryStatus != "failed" }.associate { it.targetTxId to it.text }
        database.messageDao().getSearchableMessages(address, com.kachat.app.services.MessageSearch.MAX_STORED_BYTES).mapNotNull { row ->
            var content = row.plaintextBody ?: return@mapNotNull null
            edits[row.id]?.let { content = com.kachat.app.util.MessageEdit.apply(it, content) }
            content = com.kachat.app.util.PaymentDisplayText.readableBody(row.type, content)
            val words = com.kachat.app.services.SearchableMessage.words(content) ?: return@mapNotNull null
            val isOutgoing = row.direction == "sent"
            com.kachat.app.services.SearchableMessage(
                place = if (com.kachat.app.models.KaChatBot.isBot(row.contactId)) com.kachat.app.services.MessagePlace.Bot(row.contactId)
                else com.kachat.app.services.MessagePlace.Chat(row.contactId),
                txId = row.id, senderAddress = if (isOutgoing) address else row.contactId, isOutgoing = isOutgoing,
                dateMs = row.blockTimestamp, text = words,
            )
        }
    }

    /** Every message for the active wallet, across all contacts — for chat-history export, not the live UI. */
    suspend fun getAllMessages(): List<MessageEntity> {
        return database.messageDao().getAllMessagesForWallet(walletManager.getAddress())
    }

    /** Every private chat's edits and reactions, for a chat archive (iOS 02665da9 `fetchArchiveSides`). */
    suspend fun archiveEdits(wallet: String): List<com.kachat.app.models.MessageEditEntity> =
        database.messageEditDao().getAllEditsOnce(wallet).filter { it.contactId != null }

    suspend fun archiveReactions(wallet: String): List<ReactionEntity> = database.reactionDao().getAllContactReactionsOnce(wallet)

    /** An archive's edits and reactions for one chat. An edit this phone has already, as new or newer, stays. */
    suspend fun importArchiveSides(
        contactId: String, wallet: String,
        edits: List<com.kachat.app.models.ChatHistoryArchiveEdit>, reactions: List<com.kachat.app.models.ChatHistoryArchiveReaction>,
    ) {
        for (edit in edits) {
            val target = getMessage(edit.targetTxId, wallet) ?: continue
            if (!com.kachat.app.models.ChatArchiveSides.isNewer(edit, database.messageEditDao().getEdit(edit.targetTxId, wallet))) continue
            database.messageEditDao().upsertEdit(
                com.kachat.app.models.MessageEditEntity(
                    targetTxId = edit.targetTxId, walletAddress = wallet, editorAddress = if (target.direction == "sent") wallet else contactId,
                    text = com.kachat.app.util.MessageEdit.clip(edit.text), editTxId = edit.editTxId, blockTimestamp = edit.blockTime, contactId = contactId,
                )
            )
        }
        for (reaction in reactions) {
            if (database.reactionDao().getReaction(reaction.targetTxId, wallet, reaction.reactorAddress) != null) continue
            database.reactionDao().upsertReaction(
                ReactionEntity(
                    targetTxId = reaction.targetTxId, walletAddress = wallet, reactorAddress = reaction.reactorAddress, emoji = reaction.emoji,
                    reactionTxId = reaction.reactionTxId, blockTimestamp = reaction.blockTime, contactId = contactId,
                )
            )
        }
    }

    fun getUnreadCounts(): Flow<List<UnreadCount>> = unreadCountsShared

    /** One row per contact - their newest reaction across every message in that conversation,
     *  joined to the target message's direction. Backs the chat list's "Reacted to your/their
     *  message" preview. */
    fun getLatestReactions(): Flow<List<com.kachat.app.services.database.LatestReactionRow>> {
        return scopedToActiveAccount({ address -> database.reactionDao().getLatestReactionPerContact(address) }, emptyList())
    }

    suspend fun markAsRead(contactId: String) {
        val owner = walletManager.getAddress()
        val chat = com.kachat.app.services.UnreadReactions.Place.chat(contactId)
        // one that comes in during the write wasn't seen: it stays unread
        val seen = unreadReactions.txIds(owner, chat)
        database.messageDao().markAllAsRead(contactId, owner)
        unreadReactions.read(owner, chat, only = seen)
    }

    /** [messages] with each chat's unread reactions on top, one with nothing else unread too. */
    private fun withReactions(messages: List<UnreadCount>, reactions: Map<String, Int>): List<UnreadCount> {
        if (reactions.isEmpty()) return messages
        val counted = messages.map { it.copy(count = it.count + (reactions[it.contactId.lowercase()] ?: 0)) }
        val listed = messages.mapTo(HashSet()) { it.contactId.lowercase() }
        return counted + reactions.filterKeys { it !in listed }.map { UnreadCount(it.key, it.value) }
    }

    /** Counts someone's reaction in a 1:1 chat as unread when it's on a message of yours (iOS 5455cd09 `countReaction`). */
    private suspend fun countReaction(owner: String, contactId: String, target: String, txId: String, at: Long, isAdded: Boolean) {
        if (contactId.equals(owner, ignoreCase = true)) return
        val time = if (at > 0) at else System.currentTimeMillis()
        if (!unreadReactions.isNew(owner, txId, time)) return
        if (database.messageDao().getById(target, owner)?.direction != "sent") return
        unreadReactions.note(
            owner, com.kachat.app.services.UnreadReactions.Place.chat(contactId), target, contactId, txId, time,
            isAdded = isAdded, isOnScreen = notificationHelper.isViewingContact(contactId),
        )
    }

    /** Chat-list swipe/bulk "Mark as Unread" — see [MessageDao.markLatestAsUnread]. */
    suspend fun markAsUnread(contactId: String) {
        database.messageDao().markLatestAsUnread(contactId, walletManager.getAddress())
    }

    fun getContacts(): Flow<List<ContactEntity>> {
        return scopedToActiveAccount({ address -> database.contactDao().getContacts(address) }, emptyList())
    }

    // MARK: - Message Requests (NO_HANDSHAKE_MESSAGING.md, iOS 9fbcfd7)

    private val inboxSyncMutex = kotlinx.coroutines.sync.Mutex()

    /** Whether each indexer answers inbox lookups, by URL. */
    private val inboxSupportByIndexer = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /**
     * Whether the configured indexer answers inbox lookups - probed once per indexer URL; an
     * unreachable indexer is asked again next time. An indexer without it would drop a `dm`
     * transaction from its index altogether, so nothing is ever sent tagged to one.
     */
    suspend fun inboxSupported(): Boolean {
        val base = runCatching { settingsRepository.indexerUrl.first() }.getOrNull().orEmpty()
        // No indexer at all (testnet): no handshakes there either, and a first message carries its tag, for whoever reads
        // the chain (iOS 47463893, owner 2026-12-17).
        if (base.isBlank()) return true
        inboxSupportByIndexer[base]?.let { return it }
        val api = networkService.indexerApi.value ?: return false
        val answer = try {
            val response = api.probeContextualMessagesByInbox(tag = "0".repeat(32))
            response.body()?.close()
            response.errorBody()?.close()
            when {
                response.isSuccessful -> true
                response.code() == 404 -> false
                else -> null
            }
        } catch (e: Exception) {
            null
        }
            // Not reachable: the default indexer files inbox tags, and a first message sent
            // untagged would never reach someone who has no chat with us yet (iOS 4f8e14bb).
            ?: return base.trimEnd('/') == AppSettingsRepository.DEFAULT_INDEXER_URL
        inboxSupportByIndexer[base] = answer
        return answer
    }

    /**
     * The inbox tag for a message to [address], or null to send it untagged. Only the FIRST
     * message carries it - one tagged message tells the recipient who wrote, and their app
     * fetches everything after it by sender and alias, unlinked. So: not once a tagged message
     * has gone out to them ([ChatRequestState.inboxTagged], set on a successful submit), not once
     * they have written to us, never in a Private chat, and only when the indexer files `dm`.
     *
     * Only a MESSAGE from them counts as "written to us" - a payment does not (iOS 1eb4708).
     * Someone who just sent KAS (a wallet send, or a chat payment) may have no chat with us at
     * all, so an untagged reply would never reach them. Tagging costs nothing there: the payment
     * already links the two addresses on chain.
     */
    suspend fun firstContactInboxTag(address: String, me: String? = null): String? {
        @Suppress("NAME_SHADOWING")
        val me = me ?: runCatching { walletManager.getAddress() }.getOrNull() ?: return null
        return firstContactInboxTagFor(
            address = address,
            me = me,
            state = chatRequestStore.state(me),
            hasReceivedFrom = { lowered -> database.messageDao().hasMessageFromContactIgnoringCase(lowered, me) },
            inboxSupported = { inboxSupported() },
        )
    }

    /** The one tagged first message to [address] is out - nothing after it is tagged. */
    /** [wallet]: the sending account (iOS 7d3fc478, audit 2026-12-08-3 L8); null for the signed-in one. */
    fun noteInboxTagged(address: String, wallet: String? = null) =
        if (wallet != null) chatRequestStore.markInboxTagged(address, wallet) else chatRequestStore.markInboxTagged(address)

    /**
     * Finds people who wrote to this wallet first: asks the indexer for our inbox tag, then pulls
     * each new sender's whole history the normal way (sender + alias). Blocked senders are
     * skipped. Their chat lands in Message Requests ([isMessageRequest]).
     *
     * [lookingBack]: how long before the last one read to look again (ms), for a pull to refresh: one the indexer listed late,
     * dated before it, was never asked for. Every look goes back an hour all the same (iOS e0b9b90f, audit 2027-01-02 M1).
     * False when it couldn't all be read.
     */
    suspend fun syncInbox(
        myAddress: String = runCatching { walletManager.getAddress() }.getOrDefault(""),
        api: KasiaIndexerApi? = networkService.indexerApi.value,
        lookingBack: Long = 0L,
    ): Boolean {
        if (myAddress.isEmpty() || api == null) return false
        // Called straight from a handshake push too (a process the poll loop never synced in):
        // the baseline must be this account's before anything is filed (audit C2).
        if (!liveBaselines.isKnown(myAddress)) loadLiveBaseline(myAddress)
        // Only the indexer can look a tag up: while it's down the block stream finds them instead
        // ([runInboxBlockScan]), and that isn't a failed read.
        if (com.kachat.app.services.IndexerHealth.isDown.value) return false
        // an indexer that never files them has nothing left to read: done, not failed
        if (!inboxSupported()) return isInboxKnownUnsupported()
        // a pull waits its turn, a minute at most: the look under way reads only what's new
        var waits = if (lookingBack > 0) 240 else 0
        while (!inboxSyncMutex.tryLock()) {
            if (waits-- <= 0) return false
            delay(250)
        }
        try {
            if (!isActiveWalletAddress(myAddress)) return false
            val readThrough = chatRequestStore.state(myAddress).inboxCursor
            val tag = com.kachat.app.util.InboxTag.compute(myAddress)
            // to the end, whatever came in between (audit 2027-01-02 M2)
            val read = try {
                PagedRead.read<ContextualMessageIndexerResponse>(
                    limit = InboxLook.PAGE_LIMIT, maxPages = InboxLook.PAGES * InboxLook.READS,
                    from = InboxLook.since(readThrough, lookingBack).takeIf { it > 0 }, idOf = { it.txId }, timeOf = { it.blockTime },
                ) { limit, from -> api.getContextualMessagesByInbox(tag = tag, limit = limit, blockTime = from) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                noteIndexerError()
                Log.w("ChatRepository", "Inbox lookup failed", e)
                return false
            }
            val found = read.items
            if (!isActiveWalletAddress(myAddress)) return false
            // Gson can leave the field null, hence the nullable reads.
            val resolved = found.filterNot { (it.sender as String?).isNullOrBlank() }
            val senders = resolved.map { it.sender }
                .filter { !it.equals(myAddress, ignoreCase = true) && KaspaAddress.isValid(it) }
                .filterNot { chatRequestStore.isBlocked(it) }
                .distinct()
            // Someone already known is fetched by the ordinary sweep (it has their aliases); only
            // a new sender needs their whole history pulled once.
            val unfetchedTimes = mutableListOf<Long>()
            val known = ArrayList<String>()
            for (sender in senders) {
                if (!isActiveWalletAddress(myAddress)) return false
                val rows = resolved.filter { it.sender == sender }
                val deleted = database.contactDao().getDeletedContact(sender, myAddress)
                val wasDeleted = deleted != null && !deleted.lifted
                if (wasDeleted) {
                    // deleted: only something sent since brings them back, and a bot only through Add Bot (iOS 03fbc59c,
                    // audit 2026-12-26 M2)
                    if (com.kachat.app.models.KaChatBot.isBot(sender)) continue
                    if (rows.none { !isTombstoned(deleted, it.txId, it.blockTime) }) continue
                    liftDeletion(sender, myAddress)
                }
                // known with nothing held too: K was closed before their first messages were saved. Only for something new:
                // looking back, a chat Message Retention emptied stays empty
                val isNew = database.contactDao().getContact(sender, myAddress) == null
                if (!isNew && (rows.none { it.blockTime >= readThrough } || database.messageDao().getFirstMessageForContact(sender, myAddress) != null)) {
                    known += sender
                    continue
                }
                val made = ensureInboxContact(sender, myAddress)
                if (pullWholeHistory(sender, myAddress, api)) {
                    rows.forEach { noteInboxRowSeen(myAddress, it.txId) }
                } else {
                    if (wasDeleted && deleted != null) keepDeletedIfNothingCame(deleted, myAddress, made)
                    unfetchedTimes += rows.map { it.blockTime }
                }
            }
            // One from somebody already known that isn't here: listed late, behind something newer of theirs, where their own
            // chat's reads don't go back to (audit 2027-01-02 M4).
            var lateAreIn = true
            for ((sender, start) in lateFirstMessages(resolved, known.toSet(), myAddress)) {
                if (!isActiveWalletAddress(myAddress)) return false
                if (readFromExactly(sender, (start - 1).coerceAtLeast(0L), myAddress, api)) {
                    resolved.filter { it.sender == sender }.forEach { noteInboxRowSeen(myAddress, it.txId) }
                } else {
                    lateAreIn = false
                }
            }
            if (!isActiveWalletAddress(myAddress)) return false
            // Moved only now, after the fetches, and not when it was rewound meanwhile: what the rewind is for is still to be read.
            val nextCursor = InboxLook.nextCursor(
                found.map { InboxLook.Row(it.txId, (it.sender as String?).orEmpty(), it.blockTime) },
                read.reachedEnd, unfetchedTimes, System.currentTimeMillis(),
            )
            if (nextCursor != null && nextCursor > readThrough && chatRequestStore.state(myAddress).inboxCursor == readThrough) {
                chatRequestStore.setInboxCursor(myAddress, nextCursor)
            }
            return read.reachedEnd && unfetchedTimes.isEmpty() && lateAreIn
        } finally {
            inboxSyncMutex.unlock()
        }
    }

    /** The configured indexer answered that it files no inbox tags ([inboxSupported]). */
    private suspend fun isInboxKnownUnsupported(): Boolean =
        inboxSupportByIndexer[runCatching { settingsRepository.indexerUrl.first() }.getOrNull().orEmpty()] == false

    /** First messages the inbox listed that are dealt with, as "account|txid", this run: one listed late is told from them. */
    private val inboxRowsSeen = java.util.Collections.synchronizedSet(HashSet<String>())

    private fun noteInboxRowSeen(myAddress: String, txId: String) {
        if (inboxRowsSeen.size > 20_000) inboxRowsSeen.clear()
        inboxRowsSeen += "$myAddress|$txId"
    }

    /** A contact for somebody who wrote first; true when it was made now. */
    private suspend fun ensureInboxContact(sender: String, myAddress: String): Boolean {
        if (database.contactDao().getContact(sender, myAddress) != null) return false
        val senderPubKeyHex = runCatching {
            KaspaAddress.decode(sender).second.joinToString("") { "%02x".format(it) }
        }.getOrNull()
        database.contactDao().insert(
            ContactEntity(
                id = sender, walletAddress = myAddress, alias = null, knsName = null,
                publicKeyHex = senderPubKeyHex,
                // Not accepted yet: out of the push watch list until the user says so.
                conversationStatus = "pending",
            )
        )
        return true
    }

    /** First messages in the inbox from somebody already [known] that aren't held here, by sender, the earliest of each. One
     *  Message Retention or a deletion took away isn't late (iOS `lateFirstMessages`). */
    private suspend fun lateFirstMessages(
        found: List<ContextualMessageIndexerResponse>, known: Set<String>, myAddress: String,
    ): Map<String, Long> {
        if (known.isEmpty()) return emptyMap()
        val cutoff = settingsRepository.backupRetention.first().cutoffMillis(System.currentTimeMillis()) ?: 0L
        val blockedUntil = chatRequestStore.state(myAddress).blockedUntil
        val late = LinkedHashMap<String, Long>()
        for (message in found) {
            val sender = message.sender
            if (sender !in known || "$myAddress|${message.txId}" in inboxRowsSeen) continue
            val isLate = message.blockTime >= cutoff && message.blockTime >= (blockedUntil[sender.lowercase()] ?: 0L) &&
                !com.kachat.app.services.DeletedMessageLog.contains(
                    appContext, message.txId, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, myAddress,
                ) &&
                !isTombstoned(database.contactDao().getDeletedContact(sender, myAddress), message.txId, message.blockTime) &&
                !database.messageDao().exists(message.txId, myAddress)
            if (isLate) late[sender] = minOf(late[sender] ?: message.blockTime, message.blockTime) else noteInboxRowSeen(myAddress, message.txId)
        }
        return late
    }

    // MARK: - Reading a chat again (iOS e0b9b90f, audit 2027-01-02)

    /** How one chat is read when it isn't from its stored places on ([syncContextualMessages]). */
    private class HistoryRead(
        /** From exactly here, keeping no place. */
        val exactFrom: Long? = null,
        /** From its first message, whatever its places say: an ordinary sync meanwhile may have moved them to today. */
        val fromStart: Boolean = false,
        /** Whether everything asked for was read, once a chat is done. */
        val onRead: suspend (contactId: String, whole: Boolean) -> Unit,
    )

    /** [contactId]'s whole history. False when it didn't all come in. */
    private suspend fun pullWholeHistory(contactId: String, myAddress: String, api: KasiaIndexerApi): Boolean {
        var isWhole = false
        syncContextualMessages(myAddress, api, onlyContactIds = setOf(contactId), reading = HistoryRead(fromStart = true) { _, whole -> isWhole = whole })
        return isWhole
    }

    /** [contactId]'s chat from exactly [from] on. False when it couldn't all be read. */
    private suspend fun readFromExactly(contactId: String, from: Long, myAddress: String, api: KasiaIndexerApi): Boolean {
        var isWhole = false
        syncContextualMessages(myAddress, api, onlyContactIds = setOf(contactId), reading = HistoryRead(exactFrom = from) { _, whole -> isWhole = whole })
        return isWhole
    }

    /** [read] for each of [ids], [limit] at a time. False when one couldn't be read; none keeps the others from being. */
    private suspend fun readEach(ids: List<String>, limit: Int, read: suspend (String) -> Boolean): Boolean = kotlinx.coroutines.coroutineScope {
        val turns = kotlinx.coroutines.sync.Semaphore(limit)
        ids.map { id ->
            async {
                turns.acquire()
                try {
                    read(id)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ChatRepository", "Reading ${id.takeLast(8)} again failed", e)
                    false
                } finally {
                    turns.release()
                }
            }
        }.awaitAll().all { it }
    }

    /** The account whose chats may be read now, or null. */
    private fun readingAccount(): String? =
        runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() && isReadingAccount(it) }

    /** When each deleted person was last asked about, this run, as "account|address". */
    private val deletedSendersAskedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** People whose chat was deleted and who aren't blocked, the latest first: what they wrote since is a new request, and
     *  their app marks only the first message it ever sends somebody, so nothing else would find it. */
    suspend fun deletedPeopleToHear(wallet: String): List<DeletedContactEntity> =
        database.contactDao().getDeletedPeople(wallet).filter {
            !com.kachat.app.models.KaChatBot.isBot(it.contactId) && !isOwnAccountAddress(it.contactId) &&
                !chatRequestStore.isBlocked(it.contactId) && com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(it.contactId)
        }

    /** The alias [address] writes to this account on, or null for an address none can be worked out for. */
    fun deletedSenderAlias(address: String): String? {
        val wallet = runCatching { walletManager.getAddress() }.getOrNull() ?: return null
        val privateKey = accountKey(wallet) ?: return null
        return runCatching {
            com.kachat.app.util.DeterministicAliasMemo.myAlias(address, privateKey, wallet) {
                walletManager.myDeterministicAlias(address, privateKey, wallet)
            }
        }.getOrNull()
    }

    /**
     * What people whose chat was deleted wrote since (iOS `lookForDeletedSenders`, audit 2027-01-02 H1). [everyone] on a pull
     * and in the look back. Else four a look, each at most every ten minutes, and only where push doesn't tell of them and the
     * connection and battery can take it. False when somebody's couldn't be read.
     */
    suspend fun lookForDeletedSenders(everyone: Boolean = false): Boolean {
        val wallet = readingAccount() ?: return false
        val api = networkService.indexerApi.value ?: return false
        if (!everyone && (pushState.isActive || savesPower)) return true
        val people = deletedPeopleToHear(wallet)
        if (people.isEmpty()) return true
        if (com.kachat.app.services.IndexerHealth.isDown.value) return false
        val now = System.currentTimeMillis()
        fun askedAt(person: DeletedContactEntity) = deletedSendersAskedAt["$wallet|${person.contactId}"]
        val due = people.filter { person -> everyone || askedAt(person).let { it == null || now - it !in 0 until 600_000L } }
            .sortedBy { askedAt(it) ?: 0L }.take(if (everyone) 200 else 4)
        val byId = due.associateBy { it.contactId }
        return readEach(due.map { it.contactId }, limit = 4) { id -> lookForMessagesFromDeleted(byId.getValue(id), wallet, api) }
    }

    private suspend fun lookForMessagesFromDeleted(person: DeletedContactEntity, wallet: String, api: KasiaIndexerApi): Boolean {
        val address = person.contactId
        if (!isActiveWalletAddress(wallet)) return false
        val privateKey = accountKey(wallet) ?: return false
        val alias = deletedSenderAlias(address) ?: return true
        // (nothing older than Message Retention keeps)
        val cutoff = settingsRepository.backupRetention.first().cutoffMillis(System.currentTimeMillis()) ?: 0L
        val rows = try {
            PagedRead.read<ContextualMessageIndexerResponse>(
                limit = CONTEXTUAL_PAGE_LIMIT, maxPages = CONTEXTUAL_MAX_PAGES_PER_SWEEP,
                from = maxOf(person.deletedAt, cutoff).takeIf { it > 0 }, idOf = { it.txId }, timeOf = { it.blockTime },
            ) { limit, from -> api.getContextualMessagesBySender(address, hexEncodeAscii(alias), limit = limit, blockTime = from) }.items
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        if (!isActiveWalletAddress(wallet)) return false
        deletedSendersAskedAt["$wallet|$address"] = System.currentTimeMillis()
        val wrote = rows.any { row ->
            if (isTombstoned(person, row.txId, row.blockTime)) return@any false
            val text = runCatching {
                KasiaCipher.EncryptedMessage.fromBytes(decodeContextualMessagePayload(row.messagePayload))
                    ?.let { MessageProtocol.decrypt(it, privateKey, quantumSafeContext(privateKey, address)) }
            }.getOrNull().orEmpty()
            isMessageOfItsOwn(text)
        }
        // the mark as it is now: they may have been written to, blocked or deleted again meanwhile
        val row = database.contactDao().getDeletedContact(address, wallet)
        if (!wrote || row == null || row.lifted || chatRequestStore.isBlocked(address)) return true
        liftDeletion(address, wallet)
        val made = ensureInboxContact(address, wallet)
        val isWhole = pullWholeHistory(address, wallet, api)
        keepDeletedIfNothingCame(row, wallet, made)
        return isWhole
    }

    /** Still no chat with them: deleted as before, so they go on being asked for (iOS `keepDeletedIfNothingCame`). */
    private suspend fun keepDeletedIfNothingCame(row: DeletedContactEntity, wallet: String, madeContact: Boolean) {
        if (!isActiveWalletAddress(wallet) || database.messageDao().getFirstMessageForContact(row.contactId, wallet) != null) return
        database.contactDao().markContactDeleted(row)
        if (!madeContact) return
        database.messageDao().deleteSyncCursorsForContact(row.contactId, wallet)
        database.contactDao().deleteContact(row.contactId, wallet)
    }

    /** A metered network, or Battery Saver: what can wait does. */
    private val savesPower: Boolean
        get() = meteredNetwork.isMetered ||
            runCatching { appContext.getSystemService(android.os.PowerManager::class.java)?.isPowerSaveMode == true }.getOrDefault(false)

    private val lookBackPrefs by lazy { appContext.getSharedPreferences("kachat_look_back", android.content.Context.MODE_PRIVATE) }

    private fun lookedBackKey(account: String) = "kachat_looked_back_${account.lowercase()}"
    private fun resyncOwedKey(account: String) = "kachat_resync_owed_${account.lowercase()}"

    private class LookedBack(val account: String, val at: Long, val failures: Int)
    @Volatile private var lookedBack: LookedBack? = null
    private val lookingBackNow = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Soon after K opens, and now and then while it's open, what's recent is asked for again ([LookBack]). */
    private suspend fun lookBackIfDue() {
        if (!lookingBackNow.compareAndSet(false, true)) return
        try {
            val wallet = readingAccount() ?: return
            val now = System.currentTimeMillis()
            val tried = lookedBack?.takeIf { it.account == wallet }
            if (LookBack.isTooSoon(tried?.at, tried?.failures ?: 0, now)) return
            val last = lookBackPrefs.getLong(lookedBackKey(wallet), 0L).takeIf { it > 0 }
            val isDue = LookBack.isDue(last, savesPower, now)
            if (!isDue && resyncOwed(wallet).isEmpty()) return
            if (com.kachat.app.services.IndexerHealth.isDown.value) return
            lookedBack = LookedBack(wallet, now, (tried?.failures ?: 0) + 1)
            finishOwedResync(wallet)
            if (!isDue) {
                lookedBack = LookedBack(wallet, now, tried?.failures ?: 0)
                return
            }
            val days = LookBack.days(last, now)
            val back = days * LookBack.DAY_MS
            val isWhole = readRecentMessagesAgain(days, limit = 2)
            if (!isActiveWalletAddress(wallet)) return
            val isInboxWhole = syncInbox(wallet, lookingBack = back)
            val areDeletedWhole = lookForDeletedSenders(everyone = true)
            if (!isActiveWalletAddress(wallet)) return
            val areGroupsWhole = groupScanningLazy.get().lookForInvitesAgain(days)
            if (giftRequestsLazy.get().registeredPots().isNotEmpty()) {
                giftRequestsLazy.get().refresh(force = true, scansGifts = false, lookingBack = back)
            }
            if (!isActiveWalletAddress(wallet)) return
            if (isWhole && isInboxWhole && areDeletedWhole && areGroupsWhole) {
                lookedBack = LookedBack(wallet, now, 0)
                lookBackPrefs.edit().putLong(lookedBackKey(wallet), now).apply()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ChatRepository", "Looking back failed", e)
        } finally {
            lookingBackNow.set(false)
        }
    }

    /** Every chat something moved in during the last [days], read again over them: a message the indexer listed late stands
     *  before a newer one of the same person, where no other read goes back to (audit 2027-01-02 M4). */
    private suspend fun readRecentMessagesAgain(days: Int, limit: Int = 4): Boolean {
        val wallet = readingAccount() ?: return false
        val api = networkService.indexerApi.value ?: return false
        if (com.kachat.app.services.IndexerHealth.isDown.value) return false
        if (!liveBaselines.isKnown(wallet)) loadLiveBaseline(wallet)
        val now = System.currentTimeMillis()
        val since = maxOf(now - days * LookBack.DAY_MS, settingsRepository.backupRetention.first().cutoffMillis(now) ?: 0L)
        val chats = database.messageDao().getLatestMessagePerContact(wallet, MessageEntity.HIDDEN_PLACEHOLDERS).first()
            .filter { it.blockTimestamp >= since }.map { it.contactId }
        val read = syncableContacts(wallet).mapTo(HashSet()) { it.id }
        // the reactions and edits of those days are applied again too, all of them in their order: one remembered as done among
        // others that aren't any more left an older one standing
        handledSideTxIds.clear()
        ownSendsHandled.clear()
        val blockedUntil = chatRequestStore.state(wallet).blockedUntil
        return readEach(chats.filter { it in read }, limit) { id ->
            isActiveWalletAddress(wallet) && readFromExactly(id, maxOf(since, blockedUntil[id.lowercase()] ?: 0L), wallet, api)
        }
    }

    @Volatile private var lookedForRequestsAt = 0L

    /**
     * Pull to refresh on Message & Gift Requests, and part of the one on Chats (iOS `lookForRequests`, owner 2027-01-02):
     * everything that can put someone there, asked for at once. First messages from the last 30 days again, people whose chat
     * was deleted, the gift request pot, group invites that were passed over, and with [everything] new messages, payments and
     * new group invites too, which Chats' own pull reads itself. Chats' pull reads the last two days of its chats again. In
     * this repository's own scope: leaving the screen doesn't end it. Pulled again within a minute, only what's new is read.
     */
    suspend fun lookForRequests(everything: Boolean) {
        if (readingAccount() == null) return
        val now = System.currentTimeMillis()
        val isAgain = now - lookedForRequestsAt in 0 until 60_000L
        if (!isAgain) lookedForRequestsAt = now
        if (!everything && isAgain) return
        suspend fun part(what: suspend () -> Unit) = try {
            what()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ChatRepository", "Looking for requests: ${e.message}")
        }
        scope.launch {
            val gifts = giftRequestsLazy.get()
            val groups = groupScanningLazy.get()
            // a pot that never held Kaspa can't have been asked; on the requests screen it's read all the same
            launch { part { if (everything || gifts.registeredPots().isNotEmpty()) gifts.refresh(force = true, scansGifts = false, lookingBack = 7 * LookBack.DAY_MS) } }
            if (everything) {
                val invites = launch { part { groups.catchUpNow() } }
                part { syncMessages() }
                invites.join()
            } else {
                part { readRecentMessagesAgain(days = 2) }
            }
            if (isAgain) {
                part { syncInbox() }
                return@launch
            }
            part { syncInbox(lookingBack = 30 * LookBack.DAY_MS) }
            part { lookForDeletedSenders(everyone = true) }
            part { groups.lookForInvitesAgain(days = 7) }
        }.join()
    }

    /** Chats a Wipe and re-sync emptied that weren't read from their start yet. */
    private fun resyncOwed(account: String): Set<String> = lookBackPrefs.getStringSet(resyncOwedKey(account), emptySet()).orEmpty()

    private fun changeResyncOwed(account: String, change: (Set<String>) -> Set<String>) = synchronized(lookingBackNow) {
        val owed = change(resyncOwed(account)).toSet()
        lookBackPrefs.edit().apply { if (owed.isEmpty()) remove(resyncOwedKey(account)) else putStringSet(resyncOwedKey(account), owed) }.commit()
        Unit
    }

    /** They're read now, quietly (iOS `finishOwedResync`, audit 2027-01-02 M5). */
    private suspend fun finishOwedResync(account: String) {
        if (resyncRunning) return
        val api = networkService.indexerApi.value ?: return
        for (id in resyncOwed(account).sorted()) {
            if (!isActiveWalletAddress(account) || com.kachat.app.services.IndexerHealth.isDown.value) return
            // (its chat was deleted since: nothing is owed)
            val isGone = syncableContacts(account).none { it.id == id }
            if (isGone || pullWholeHistory(id, account, api)) changeResyncOwed(account) { it - id }
        }
    }

    /** A Wipe and re-sync is under way: what it owes is its own to read. */
    @Volatile private var resyncRunning = false

    /** Whether [text] is a message: a reaction, an edit, a payment's notice, a gift's note or a call signal brings nobody back. */
    private fun isMessageOfItsOwn(text: String): Boolean =
        MessageReaction.parseOrNull(text) == null && com.kachat.app.util.MessageEdit.parseOrNull(text) == null &&
            com.kachat.app.util.PaymentPoolProtocol.parse(text) == null &&
            !com.kachat.app.services.covenants.KaspaGiftNote.isNote(text) && !com.kachat.app.util.CallSignal.isCallSignal(text)

    /**
     * A conversation someone else started that the user hasn't accepted - see
     * [ChatRequestStore.isMessageRequest]. Read straight from the database, for the sync and push
     * paths; the chat list derives the same answer from its flows.
     */
    suspend fun isMessageRequest(contact: ContactEntity, myAddress: String = walletManager.getAddress()): Boolean {
        val first = database.messageDao().getFirstMessageForContact(contact.id, myAddress) ?: return false
        val state = chatRequestStore.state(myAddress)
        val anySent = database.messageDao().hasSentToContact(contact.id, myAddress)
        fun rule(onlyLocalRows: Boolean, firstAt: Long?) = ChatRequestStore.isMessageRequest(
            contactId = contact.id,
            contactAddedAt = contact.addedAt,
            myAddress = myAddress,
            state = state,
            firstMessageAt = firstAt,
            anySent = anySent,
            onlyLocalRows = onlyLocalRows,
        )
        // dated by what came from them, never K's own rows, which a restore files with their old dates (iOS 7d3fc478,
        // audit 2026-12-07-3 M4)
        val local = com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, myAddress)
        val firstOwnAt = if (first.id.lowercase() !in local) first.blockTimestamp else earliestNotLocalAt(contact.id, myAddress, local)
        if (rule(onlyLocalRows = false, firstAt = firstOwnAt)) return true
        // a chat of only K's own rows (gift requests, gift and invite notes) is a request whatever their dates (iOS
        // 7d3fc478, audit 2026-12-07-2 M2)
        return rule(onlyLocalRows = true, firstAt = first.blockTimestamp) && onlyLocalRowChats(listOf(contact.id), myAddress).isNotEmpty()
    }

    /** Which of [ids] (lowercase) are rows a chat of [wallet] still holds; null when the store couldn't be read, which says
     *  nothing about which are gone (iOS 7d3fc478 `existingTxIds`, audit 2026-12-07-4 L8). */
    suspend fun storedMessageIds(ids: Collection<String>, wallet: String): Set<String>? = try {
        ids.toList().chunked(500).flatMapTo(HashSet()) { chunk ->
            database.messageDao().existingIds(wallet, chunk).map { it.lowercase() }
        }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("ChatRepository", "Couldn't read which rows are stored", e)
        null
    }

    /** When [contactId]'s chat really began: its earliest message that isn't one of K's own rows ([local]), null for none
     *  (iOS 7d3fc478 `earliestMessageDate(excluding:)`, audits 2026-12-07-3 M4, 2026-12-07-4 L12). */
    suspend fun earliestNotLocalAt(contactId: String, myAddress: String, local: Set<String>): Long? =
        LocalRowDates.earliestNotLocal(local) { limit, offset ->
            database.messageDao().earliestIdsForContact(contactId, myAddress, limit, offset).map { it.id to it.blockTimestamp }
        }

    /**
     * Of [contactIds], the chats whose messages from them are only rows K made (gift requests, gift and invite notes): a
     * Message Request whatever their dates, never kept as a chat from before Message Requests (iOS 7d3fc478
     * `GiftRequestChat.isOnlyLocalRows`, audit 2026-12-07-2 M2: a restore or a second phone files them with their old
     * dates). Empty when this account has no such rows.
     */
    suspend fun onlyLocalRowChats(contactIds: Collection<String>, myAddress: String): Set<String> {
        if (contactIds.isEmpty()) return emptySet()
        val local = com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, myAddress)
        if (local.isEmpty()) return emptySet()
        return contactIds.filterTo(HashSet()) { id ->
            com.kachat.app.services.covenants.GiftRequestChat.isOnlyLocalRows(
                database.messageDao().receivedIdsForContact(id, myAddress, local.size + 1), local,
            )
        }
    }

    /**
     * Whether a push from [contact] is an ordinary chat, not a would-be Message Request (iOS
     * 5d9bb760 `SharedDataManager.isAcceptedForExtension`, audit 2026-12-01 M6): a contact made only
     * by looking at someone (a room member's User Info, a name typed there) isn't, so their first
     * message goes through Who Can Message You? like a stranger's. See
     * [ChatRequestStore.isAcceptedForPush].
     */
    suspend fun isAcceptedChat(contact: ContactEntity, myAddress: String = walletManager.getAddress()): Boolean {
        val first = database.messageDao().getFirstMessageForContact(contact.id, myAddress)
        return ChatRequestStore.isAcceptedForPush(
            contactId = contact.id,
            contactAddedAt = contact.addedAt,
            myAddress = myAddress,
            state = chatRequestStore.state(myAddress),
            firstMessageAt = first?.blockTimestamp,
            anySent = database.messageDao().hasSentToContact(contact.id, myAddress),
        )
    }

    /** Blocked, wherever it was done: a rejected request, a post, a room or User Info. */
    fun isChatBlocked(address: String): Boolean = chatRequestStore.isBlocked(address)

    /** Settings' and User Info's Unblock: whichever list has them. What they wrote while blocked stays out; a group they
     *  invited you to meanwhile is looked for (iOS e0b9b90f). */
    fun unblock(address: String) {
        chatRequestStore.unblock(address)
        scope.launch {
            try {
                val wallet = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return@launch
                val row = database.contactDao().getDeletedContact(KaspaAddress.normalizedCase(address.trim()), wallet)
                row?.let { DeletionMark.hearingFromNow(it, System.currentTimeMillis()) }?.let { database.contactDao().markContactDeleted(it) }
                groupScanningLazy.get().readPassedOverInvites()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatRepository", "After an unblock: ${e.message}")
            }
        }
    }

    /** [address]'s chat holds a gift request of theirs: shown in Message Requests whatever Who Can Message says (iOS
     *  65001a63 `isHiddenRequest`, owner 2026-12-07: the referral link invites exactly them). Only while the chat is just
     *  that request or note, and it wasn't ignored: a later message from them is any message (iOS 7d3fc478, audit
     *  2026-12-07-2 L10). */
    /** The gift requests as they change (an Ignore or a gift among them), so Message Requests reads [isGiftRequestChat]
     *  again (iOS 7d3fc478 `GiftRequestCards.revision` in the count's memo, audit 2026-12-07-3 L9). */
    fun giftRequestChanges(): Flow<List<com.kachat.app.services.covenants.GiftRequestManager.Request>> =
        giftRequestsLazy.get().requests

    suspend fun isGiftRequestChat(address: String): Boolean {
        // and while it holds a request still waiting, whatever else they wrote (iOS 7d3fc478 `holdsWaitingRequest`, audit
        // 2026-12-07-4 M2)
        if (runCatching { giftRequestsLazy.get().hasWaitingRequestFrom(address) }.getOrDefault(false)) return true
        if (!runCatching { giftRequestsLazy.get().hasRequestRowFrom(address) }.getOrDefault(false)) return false
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        return try {
            onlyLocalRowChats(listOf(address), myAddress).isNotEmpty()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** Everyone [wallet] blocked, for the push registration (`blocked_senders`, iOS e0b9b90f). */
    fun blockedSendersForPush(wallet: String): List<String> = quietSenders(chatRequestStore.state(wallet).blocked)

    /**
     * Whose messages a push would keep quiet (`silent_senders`, iOS e0b9b90f `collectSilentSenders`): people waiting in
     * Message Requests, contacts whose notifications are off, and bots that were deleted. Somebody new is on it only once K
     * has them as a request, which has rung by then.
     */
    suspend fun silentSendersForPush(wallet: String): List<String> {
        val contacts = database.contactDao().getContacts(wallet).first()
        val silent = contacts.filter {
            it.notificationOverride == com.kachat.app.models.ContactNotificationMode.OFF.name ||
                (isMessageRequest(it, wallet) && database.messageDao().hasMessageFromContactIgnoringCase(it.id.lowercase(), wallet))
        }.map { it.id } + com.kachat.app.models.KaChatBot.all.map { it.address }.filter { bot ->
            bot.isNotEmpty() && contacts.none { it.id == bot } && database.contactDao().getDeletedContact(bot, wallet)?.lifted == false
        }
        return quietSenders(silent)
    }

    /** Push: records [address] as rung with "New message request"; false when it already was. */
    fun markRequestNotified(address: String): Boolean = chatRequestStore.markRequestNotified(address)

    /**
     * Banners from the sync path (a device with no push): a Message Request rings once, "New
     * message request", then stays silent until accepted. True when [contact] is a request, so
     * the caller's ordinary banner is skipped.
     */
    private suspend fun notifyAsMessageRequest(contact: ContactEntity, myAddress: String, txId: String, isPayment: Boolean = false): Boolean {
        if (!isMessageRequest(contact, myAddress)) return false
        // a payment isn't their first message: what they write next still rings (iOS e0b9b90f `hasWritten`, audit 2027-01-02 L3)
        if (isPayment) return true
        val label = requestSenderLabel(contact.id)
        if (com.kachat.app.services.WhoCanMessage.hidesRequest(com.kachat.app.services.WhoCanMessage.current(appContext), label)) {
            // Who Can Message You? = usernames: hidden and silent until their name is known, then
            // rung once ([announceNamedHiddenRequests]).
            com.kachat.app.services.HiddenRequestSenders.add(appContext, myAddress, contact.id)
            return true
        }
        if (chatRequestStore.markRequestNotified(contact.id, myAddress)) {
            com.kachat.app.services.HiddenRequestSenders.remove(appContext, myAddress, contact.id)
            notificationHelper.showMessageRequest(contact.id, dedupeTxId = txId, displayName = label?.let(com.kachat.app.models.KachatNameLabel::display))
        }
        return true
    }

    /** The request sender's known `.kachat` name, or null (asking for it when it isn't known). */
    private fun requestSenderLabel(address: String): String? =
        com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(address)?.label?.takeIf { it.isNotEmpty() }

    /**
     * With Who Can Message You? set to usernames, the push handler (and the sync path above)
     * silence a request from someone with no known name and file them
     * ([com.kachat.app.services.HiddenRequestSenders]). Once the app knows their name, the request
     * rings here, once, as it would have rung then (iOS `ChatService.announceNamedHiddenRequests`,
     * audit 2026-11-24 #13). Run when names land and when chats change.
     */
    suspend fun announceNamedHiddenRequests() {
        // switched back to Anyone, whoever was kept quiet rings once too: three at most, the rest wait in the list (iOS e0b9b90f,
        // audit 2027-01-02 L28)
        val takesAnyone = com.kachat.app.services.WhoCanMessage.current(appContext) != com.kachat.app.services.WhoCanMessage.USERNAMES
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        val wallet = myAddress.lowercase()
        if (!com.kachat.app.services.HiddenRequestSenders.hasAny(appContext, wallet)) return
        val blocked = chatRequestStore.state(wallet).blocked
        val entries = com.kachat.app.services.HiddenRequestSenders.all(appContext)
        // Each filed address's answer, read from the database before the pure plan runs.
        val prefix = "$wallet|"
        val isRequest = HashMap<String, Boolean?>()
        for (entry in entries) {
            if (!entry.startsWith(prefix)) continue
            val address = entry.removePrefix(prefix)
            val contact = database.contactDao().getContact(address, myAddress)
            isRequest[address] = when {
                address in blocked -> false
                // its chat (or its first message) not stored yet: asked again on the next change
                contact == null || database.messageDao().getFirstMessageForContact(contact.id, myAddress) == null -> null
                else -> isMessageRequest(contact, myAddress)
            }
        }
        val (remaining, ring) = com.kachat.app.services.HiddenRequestSenders.plan(
            entries = entries,
            wallet = wallet,
            isRequest = { isRequest[it] },
            label = { requestSenderLabel(it) },
            takesAnyone = takesAnyone,
        )
        if (remaining == entries) return
        com.kachat.app.services.HiddenRequestSenders.removeEntries(appContext, entries - remaining.toSet())
        var rung = 0
        for ((address, label) in ring) {
            if (!chatRequestStore.markRequestNotified(address, wallet)) continue
            if (takesAnyone) {
                // one kept quiet long ago waits in the list without a sound
                val contactId = database.contactDao().getContact(address, myAddress)?.id ?: address
                val lastAt = database.messageDao().getMaxBlockTimestampForContact(contactId, myAddress) ?: 0L
                if (rung >= 3 || lastAt < System.currentTimeMillis() - LookBack.DAY_MS) continue
                rung++
            }
            notificationHelper.showMessageRequest(address, displayName = label?.let(com.kachat.app.models.KachatNameLabel::display))
        }
    }

    /**
     * Accept: the chat joins the chat list. Nothing is sent on chain. Also what writing to or
     * paying someone does - and it lifts a block, since messaging them is consent.
     */
    suspend fun acceptChat(address: String) {
        chatRequestStore.accept(address)
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull() ?: return
        // Writing to someone whose chat was deleted (reopened from Contacts, a post, a group) makes it a chat again, or
        // syncs and the next launch go on skipping it. What was deleted stays deleted (iOS 03fbc59c, audit 2026-12-26 M2).
        liftDeletion(address, myAddress, startingNow = com.kachat.app.models.KaChatBot.isBot(address))
        val existing = database.contactDao().getContact(address, myAddress) ?: return
        if (existing.conversationStatus != "active") {
            val activated = existing.copy(conversationStatus = "active")
            database.contactDao().insert(activated)
            noteConversationActivated(existing, activated)
        }
    }

    /** [address]'s chat is no longer deleted ([DeletionMark.lifted]); the row stays as its history floor. Nothing for one
     *  that isn't deleted. */
    suspend fun liftDeletion(address: String, wallet: String? = null, startingNow: Boolean = false) {
        val owner = wallet ?: runCatching { walletManager.getAddress() }.getOrNull() ?: return
        val dao = database.contactDao()
        val row = dao.getDeletedContact(KaspaAddress.normalizedCase(address.trim()), owner) ?: return
        val lifted = DeletionMark.lifted(row, startingNow, System.currentTimeMillis()) ?: return
        dao.markContactDeleted(lifted)
    }

    /**
     * Whether a row about to be filed may be, its chat's deletion mark taken off when it's something new (iOS 03fbc59c
     * `addMessageToConversation`, audit 2026-12-26 M2). False for what was there before the deletion, and for anything of a
     * deleted bot (iOS 1e5ef6ca).
     */
    private suspend fun admitsRow(contactId: String, walletAddress: String, rowId: String, blockTime: Long): Boolean {
        val deleted = database.contactDao().getDeletedContact(contactId, walletAddress)
        return when (
            DeletionMark.forNewRow(
                deleted, rowId, isBot = com.kachat.app.models.KaChatBot.isBot(contactId),
                isOldNews = isTombstoned(deleted, rowId, blockTime),
            )
        ) {
            DeletionMark.Answer.FILE -> true
            DeletionMark.Answer.DROP -> false
            DeletionMark.Answer.LIFT_AND_FILE -> {
                Log.i("ChatRepository", "Something new in a deleted chat - reopening ${contactId.takeLast(10)}")
                liftDeletion(contactId, walletAddress)
                true
            }
        }
    }

    /** The account's bots in Chats, seeded the first time from the ones pinned (iOS 1e5ef6ca [com.kachat.app.services.AddedBots]). */
    suspend fun seedAddedBots(wallet: String) {
        if (com.kachat.app.services.AddedBots.saved(appContext, wallet) != null) return
        com.kachat.app.services.AddedBots.seed(appContext, wallet, settingsRepository.chatCirclePins(wallet).first())
    }

    /**
     * Paying someone watches for their messages (iOS 1eb4708, the routing state
     * `addMessageToConversation` gives the destination of any outgoing payment): the payment
     * opened a chat with them, and their reply must be found even when their app didn't tag it
     * for our inbox (an older client, or Kasia). A contact row is what every sync and sweep
     * covers ([syncContextualMessages]), so one is made when the destination has none yet. The
     * account in use is never one, nor is one of its own spending addresses (iOS skips a move
     * within your own wallet before any routing); another of your own accounts is refused as any
     * auto-add is.
     */
    suspend fun watchPaymentDestination(address: String) {
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        if (address.isBlank() || address.equals(myAddress, ignoreCase = true)) return
        if (isOwnSpendingAddress(address)) return
        if (database.contactDao().getContact(address, myAddress) != null) return
        addContact(ContactEntity(id = address, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null))
    }

    /** Every address this wallet spends from, lowercased: the chatting address and every
     *  revealed spending address, the quantum chain included - the memoized set
     *  ([WalletManager.ownAddressSetLowercased], iOS d80c497). Off the main thread: a miss
     *  costs a seed derivation. */
    private suspend fun ownAddressSet(): Set<String> =
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            runCatching { walletManager.ownAddressSetLowercased() }.getOrDefault(emptySet())
        }

    /** One of the active account's own spending addresses (any revealed index), the chatting
     *  address excluded as before. Off the main thread, like [ownAddressSet]. */
    private suspend fun isOwnSpendingAddress(address: String): Boolean {
        val normalized = address.trim().lowercase()
        if (normalized.isEmpty()) return false
        val chatting = runCatching { walletManager.getActiveAccount()?.address }.getOrNull()?.trim()?.lowercase()
        return normalized != chatting && normalized in ownAddressSet()
    }

    /** An internal move within the own wallet: [sender] is one of the own spending addresses
     *  (the memoized set, iOS d80c497) - but never the chatting address [myAddress] itself, which
     *  keeps its own self-chat handling exactly as before. */
    private fun isOwnMoveSender(sender: String, myAddress: String): Boolean {
        val target = sender.trim().lowercase()
        if (target.isEmpty() || target == myAddress.trim().lowercase()) return false
        return target in runCatching { walletManager.ownAddressSetLowercased() }.getOrDefault(emptySet())
    }

    /**
     * A plain send from the chatting address (Send Kaspa - Chats > + > Send Kaspa, Profile, the
     * Address Book, a payment request without `chat=1` - From: Chatting Address) is a
     * payment we sent like any other: iOS's payment sync files every outgoing transfer of the
     * chatting address in a chat with its destination ("Sent X KAS"), and `addMessageToConversation`
     * gives that destination routing state (iOS 1eb4708, `isPaymentWeSent`;
     * NO_HANDSHAKE_MESSAGING.md section 4, "We paid B"). So B is watched from now on - their reply
     * arrives even when their app didn't tag it for our inbox - and the send shows in the chat
     * with B. Android's payment sync skips our own outgoing transfers, so it is recorded here, at
     * send time, as a chat payment is.
     *
     * Never for one of your own addresses: the account in use, another account on this device,
     * or one of its spending addresses - moving your own money is not a conversation. A send From
     * a spending address does not come here: iOS's payment sync only sees the chatting address's
     * transfers, so a plain send from a spending address opens no chat and watches no one.
     */
    suspend fun recordPlainSendFromChattingAddress(toAddress: String, txId: String, amountSompi: Long, owner: String? = null) {
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        // Made by another account than the one now signed in (audit A2): not filed here, where it
        // would add that account's payee as a contact and show a payment this one never made.
        // The owner's payment sync reads it from its own history once it is back.
        if (owner != null && !owner.equals(myAddress, ignoreCase = true)) return
        val destination = toAddress.trim()
        if (destination.isBlank() || txId.isBlank()) return
        if (isOwnAccountAddress(destination) || isOwnSpendingAddress(destination)) return
        // A script address (a Kaspa Gift's, a covenant's): a contract, never a chat, as the payment sync
        // has it ([isKachatContractTransaction], iOS `isScriptAddress`).
        if (com.kachat.app.services.ColdStorageManager.isScriptHashAddress(destination)) return
        if (!isActiveWalletAddress(myAddress)) return
        watchPaymentDestination(destination)
        // Refused (or not added) - no chat to file the send in.
        if (database.contactDao().getContact(destination, myAddress) == null) return
        insertMessage(
            MessageEntity(
                id = txId,
                contactId = destination,
                walletAddress = myAddress,
                type = "pay",
                direction = "sent",
                plaintextBody = "Sent ${KaspaUnit.plain(amountSompi)} ${KaspaUnit.symbol}",
                encryptedPayload = "",
                amountSompi = amountSompi,
                blockTimestamp = System.currentTimeMillis(),
                deliveryStatus = "sent"
            )
        )
        // a payment to someone with a gift request waiting: Gifted at once (iOS 25ffbd54); one Send a Gift marked already
        // is never counted twice
        runCatching { giftRequestsLazy.get().noteGift(destination, txId, amountSompi, System.currentTimeMillis()) }
    }

    /**
     * Opens (or starts) the 1:1 chat with a KaChat bot, the way Kaspa Hub > KaChat Bots does it
     * (iOS `KaChatBotCard.open`, 82ab31d / 5fcf755). Starting it accepts it, so the bot's replies
     * land in the chat, not in Message Requests; [name] (the bot's) is the contact's name, always
     * (iOS 7e0a520b). It's in Chats from then on ([com.kachat.app.services.AddedBots]). One deleted
     * before starts again empty: what it said before, and what it sent while it was deleted, stay
     * out (iOS 1e5ef6ca `clearDeletionTombstone(startingNow:)`), unlike a deliberate [addContact],
     * which drops the tombstone.
     * @return false when there is no wallet, or the contact was refused.
     */
    suspend fun openBotChat(address: String, name: String): Boolean {
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull() ?: return false
        liftDeletion(address, myAddress, startingNow = true)
        val existing = database.contactDao().getContact(address, myAddress)
        if (existing == null) {
            val created = ContactEntity(id = address, walletAddress = myAddress, alias = name, knsName = null, publicKeyHex = null)
            if (!addContact(created)) return false
        } else if (existing.alias != name) {
            addContact(existing.copy(alias = name))
        }
        acceptChat(address)
        seedAddedBots(myAddress)
        com.kachat.app.services.AddedBots.add(appContext, myAddress, address)
        return true
    }

    /**
     * Reject: their messages are deleted from this device and the address is blocked - ignored
     * by discovery, fetching and notifications until the user writes to them.
     */
    suspend fun rejectChat(address: String) {
        chatRequestStore.block(address)
        deleteChat(address)
    }

    /**
     * Starting a chat as Private: it never carries the inbox tag, so nothing on chain links the
     * two people. The other side isn't notified; they see it once they start a private chat with
     * this address too (NO_HANDSHAKE_MESSAGING.md §3.1). Starting any chat accepts it.
     */
    fun setPrivateChat(address: String, isPrivate: Boolean) = chatRequestStore.setPrivate(address, isPrivate)

    fun isPrivateChat(address: String): Boolean = chatRequestStore.isPrivate(address)

    /**
     * Permanently deletes [contactId] and every local message with them — replaces the old
     * reversible "archive". Talking to them again requires a fresh handshake, same as a stranger.
     * Records a tombstone first so a future re-handshake's full-history re-sync can't silently
     * resurrect the deleted conversation (see [DeletedContactEntity]'s doc comment).
     *
     * The tombstone row outlives a reopening: a handshake from them that post-dates the deletion
     * lifts it ([DeletedContactEntity.lifted]) and the row stays as its history floor, so what
     * came BEFORE the deletion stays deleted - your own old messages included, which would
     * otherwise make the new request read as a chat you had already accepted (iOS 4b00a5f
     * isDeletedAsOf). So does writing to them, or anything new from them ([DeletionMark], iOS
     * 03fbc59c). An automatic add (chess, names) does not lift it: the chat still counts as
     * deleted for backups. Only a deliberate add ([addContact] with `deliberate`) drops the row
     * and restores everything. A bot leaves the ones in Chats too, and comes back only through
     * Add Bot, its link, or by being written to (iOS 1e5ef6ca).
     */
    suspend fun deleteChat(contactId: String) {
        val myAddress = walletManager.getAddress()
        // Your chat with yourself cannot be deleted (iOS ef4f183). A backstop behind the UI,
        // which never offers it.
        if (contactId.equals(myAddress, ignoreCase = true)) return
        clearChatFetchState(contactId)
        // In blockTime clock domain, not wall-clock — see DeletedContactEntity's doc comment for
        // why mixing clocks here previously caused a genuinely new re-handshake to get dropped.
        // (one dated more than a day ahead of this phone's clock would keep out everything until that day)
        val lastKnownBlockTime = database.messageDao()
            .getMaxBlockTimestampUpTo(contactId, myAddress, System.currentTimeMillis() + com.kachat.app.util.BlockTimes.FUTURE_MARGIN_MS)
        // Tie-breaker ids for isTombstoned — see DeletedContactEntity.deletedAtTxIds's doc comment.
        val lastKnownTxIds = lastKnownBlockTime
            ?.let { database.messageDao().getMessageIdsAtBlockTimestamp(contactId, myAddress, it) }
            ?: emptyList()
        database.contactDao().markContactDeleted(
            DeletedContactEntity(
                contactId = contactId,
                walletAddress = myAddress,
                deletedAt = lastKnownBlockTime ?: System.currentTimeMillis(),
                deletedAtTxIds = lastKnownTxIds.joinToString(",")
            )
        )
        // A deleted chat is no longer one you accepted: if they start a new one, it's a Message
        // Request like any stranger's. A block stays (iOS 4b00a5f).
        chatRequestStore.forgetChatAcceptance(contactId, myAddress)
        // and its first message rings (iOS e0b9b90f)
        chatRequestStore.forgetRequestRang(contactId, myAddress)
        database.messageDao().deleteAllForContact(contactId, myAddress)
        database.reactionDao().deleteAllForContact(contactId, myAddress)
        database.messageEditDao().deleteAllForContact(contactId, myAddress)
        // So a later re-handshake with this same address starts its indexer sync clean instead of
        // resuming from a stale per-contact cursor left over from before the deletion.
        database.messageDao().deleteSyncCursorsForContact(contactId, myAddress)
        database.contactDao().deleteContact(contactId, myAddress)
        unreadReactions.read(myAddress, com.kachat.app.services.UnreadReactions.Place.chat(contactId))
        // The date went with the contact on iOS: a chat started again counts from its own messages.
        photoUnlockStore.remove(myAddress, contactId)
        if (com.kachat.app.models.KaChatBot.isBot(contactId)) {
            seedAddedBots(myAddress)
            com.kachat.app.services.AddedBots.remove(appContext, myAddress, contactId)
        }
    }

    /**
     * True if [txId]/[blockTime] is the tombstoned pre-deletion transaction (or predates it) and
     * should be filtered out of a re-sync, rather than a genuinely new interaction that happens to
     * land at the same block_time — see [DeletedContactEntity.deletedAtTxIds]'s doc comment for why
     * a plain `blockTime <= deletedAt` check isn't safe on its own against Kaspa's non-strictly-
     * monotonic per-sender block_time.
     *
     * Mirrors iOS `ContactsManager.isDeletedAsOf` (4b00a5f): a lifted row is still a floor; a
     * [blockTime] of 0 (no time in hand) is suppressed only while the chat is still deleted; and
     * at the deletion instant itself a blank [txId], or a tombstone that recorded no ids, is
     * suppressed.
     */
    private fun isTombstoned(deleted: DeletedContactEntity?, txId: String, blockTime: Long): Boolean {
        if (deleted == null) return false
        if (blockTime <= 0L) return !deleted.lifted
        if (blockTime < deleted.deletedAt) return true
        if (blockTime == deleted.deletedAt) {
            if (txId.isBlank()) return true
            val ids = deleted.deletedAtTxIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
            if (ids.isEmpty()) return true
            return txId in ids
        }
        return false
    }

    /** [contactId]'s deletion tombstone - for a chat reopened after a delete, its history floor
     *  (see [deleteChat]) - or null when it was never deleted. */
    suspend fun deletionFloor(contactId: String): DeletedContactEntity? =
        database.contactDao().getDeletedContact(contactId, walletManager.getAddress())

    /**
     * Whether a backed-up message of a chat that is live again predates its deletion and must
     * stay deleted (iOS 4b00a5f, `isDeletedAsOf` in the Nextcloud import). The same test as
     * [isTombstoned]: the import only gets here for a chat that is not still deleted, so a
     * message with no time in hand is kept, as on iOS.
     */
    fun isBelowDeletionFloor(floor: DeletedContactEntity?, txId: String, blockTime: Long): Boolean =
        isTombstoned(floor, txId, blockTime)

    /**
     * Never one of the user's OWN accounts on the auto-add paths (see [deliberate]). Nothing
     * stopped this before: the row is keyed by
     * (id, walletAddress), so a second account of the user's own could sit in the first's contact
     * list reading as a stranger. The auto-add paths make it easy to hit without noticing -
     * tipping or opening a KaPost written from your own other account adds its author silently.
     *
     * Refused at the repository rather than at each caller, because this is the one place every
     * add goes through. Silent: a caller adding a contact it should not is not an error worth
     * interrupting anyone over, and the address is already reachable through the account switcher.
     *
     * @param deliberate the user chose to add this address themselves - Create Chat, Open Chat on
     *   Chat Info / User Info for someone not yet a contact, a new group's members - where iOS
     *   calls `addContact` with `isAutoAdded: false`. Another of the
     *   user's OWN accounts is refused only for the auto-add paths: tipping or opening a KaPost
     *   written from your second account would otherwise add its author silently. A deliberate
     *   add is different - chatting between your own accounts is a real thing to do (moving
     *   funds, trying the app from a fresh account), and the person typing the address knows
     *   whose it is. The account in use is refused either way: there is no one to talk to.
     * @param keepDeletionFloor with [deliberate]: a prior delete's tombstone row and the cursors
     *   stay (the caller lifts it), so only what came after the deletion shows - a gift request
     *   from someone whose chat you deleted (audit 2026-12-07 L4).
     * @return false when the add was refused.
     */
    suspend fun addContact(contact: ContactEntity, deliberate: Boolean = false, keepDeletionFloor: Boolean = false): Boolean {
        // One chat per person (iOS c86b75ca): the row's key is the address as text, so the same one
        // in capitals (a compact QR code's, an archive's) would be a second person in the list.
        val address = KaspaAddress.normalizedCase(contact.id.trim())
        if (address != contact.id) return addContact(contact.copy(id = address), deliberate, keepDeletionFloor)
        // A bot's name is its own, whatever it's set to (iOS 7e0a520b `Contact.alias` didSet).
        val botName = com.kachat.app.models.KaChatBot.name(address)
        if (botName != null && contact.alias != botName) return addContact(contact.copy(alias = botName), deliberate, keepDeletionFloor)
        val refused = if (deliberate) isActiveWalletAddress(contact.id) else isOwnAccountAddress(contact.id)
        if (refused) {
            Log.w("ChatRepository", "Refusing to add one of the user's own accounts as a contact")
            return false
        }
        // A deliberate add explicitly un-does a prior delete's tombstone, floor included: the
        // tombstone only stops silent resurrection from incoming activity, not the user choosing
        // to message this address again (iOS ContactsManager.addContact). Its cursors go too, so
        // the history the floor kept out is read again on the next sync.
        if (deliberate && !keepDeletionFloor && database.contactDao().getDeletedContact(contact.id, contact.walletAddress) != null) {
            database.contactDao().deleteDeletedContact(contact.id, contact.walletAddress)
            database.messageDao().deleteSyncCursorsForContact(contact.id, contact.walletAddress)
        }
        val previous = database.contactDao().getContact(contact.id, contact.walletAddress)
        database.contactDao().insert(contact)
        noteConversationActivated(previous, contact)
        return true
    }

    /**
     * The active account's private key, only while it is [address]'s own (iOS dfaba68
     * isCurrentAccountKey) - null once the account has switched. A sync holds its account's
     * address from the start; the key is re-read at the point of use, so without this a sync
     * that spanned a switch derived aliases from, and decrypted with, the NEW account's key and
     * filed the result under the old address. Read it once and use that same key throughout.
     */
    private fun accountKey(address: String): ByteArray? {
        val key = runCatching { walletManager.getPrivateKeyBytes() }.getOrNull() ?: return null
        return key.takeIf { com.kachat.app.util.AccountKey.belongsTo(it, address) }
    }

    /**
     * What the quantum-safe reader needs (iOS `quantumSafeContext`): this account's keys from its words and the other side
     * of the chat. Null for a wallet-only account or with no words here (only today's encryption is read then).
     */
    private fun quantumSafeContext(privateKey: ByteArray, counterpart: String?): QuantumSafeReader.Context? =
        QuantumSafeAccount.readerContext(walletManager, privateKey, counterpart)

    /** The other side of a chat from a message's sender: null when it's this account (iOS `quantumSafeCounterpart`). */
    private fun quantumSafeCounterpart(sender: String?): String? =
        sender?.takeIf { !isActiveWalletAddress(it) }

    /** The account in use right now - the one address that can never be a contact of itself. */
    private fun isActiveWalletAddress(address: String): Boolean {
        val normalized = address.trim().lowercase()
        if (normalized.isEmpty()) return false
        return runCatching { walletManager.getAddress() }.getOrNull()?.trim()?.lowercase() == normalized
    }

    /**
     * True when this address belongs to the user themselves: the wallet in use, or any account
     * saved on this device.
     *
     * Both halves matter. The active wallet is the obvious one; the saved list is the one that
     * leaks - a second account is still "you", and adding it as a contact both clutters the list
     * and invites messaging yourself by a route the app does not otherwise offer.
     */
    private fun isOwnAccountAddress(address: String): Boolean {
        val normalized = address.trim().lowercase()
        if (normalized.isEmpty()) return false
        if (runCatching { walletManager.getAddress() }.getOrNull()?.trim()?.lowercase() == normalized) return true
        return runCatching { walletManager.getAllAccounts() }.getOrDefault(emptyList())
            .any { it.address.trim().lowercase() == normalized }
    }

    /**
     * The moment a conversation becomes mutual, re-read the peer's history from scratch.
     *
     * A contact only exists locally once we have some reason to create one, and
     * [syncContextualMessages] only ever asks the indexer for messages by-sender for addresses
     * that already have a contact row. So everything a peer sent BEFORE that row existed was
     * never requested — not dropped, not undecryptable (incoming messages are ECIES-sealed to our
     * own key with the ephemeral pubkey carried in the message, so our private key alone always
     * opens them; see KasiaCipher.decrypt), just never asked for. Their whole earlier window is
     * still sitting on the indexer.
     *
     * Activation is the trigger because it is the point where that changes:
     *  - accepting their request (`WalletService.acceptHandshake` -> `sendHandshake(isResponse =
     *    true)` -> [addContact] with "active"),
     *  - sending them a handshake yourself,
     *  - their response handshake landing (see [processHandshake]),
     *  - the restore-parity pass finding your own past acceptance (see [syncOutgoingHandshakes]).
     *
     * Dropping the per-(contact, alias) cursors is what makes the re-read possible at all: without
     * it the next fetch resumes from wherever the pending-state sync got to and asks only for
     * what is newer. Re-reading is safe and idempotent - every insert is txId-deduped
     * ([MessageDao.exists]) and a deleted conversation is still protected by [isTombstoned].
     *
     * Only a real transition re-scans. A brand-new contact needs nothing (its cursors are empty,
     * so its first ordinary sync already asks for full history), and the many cosmetic
     * [addContact] calls (renames, avatar/KNS refresh, notification overrides) never move the
     * status and so never trigger this.
     */
    private suspend fun noteConversationActivated(previous: ContactEntity?, updated: ContactEntity) {
        if (updated.conversationStatus != "active") return
        if (previous == null || previous.conversationStatus == "active") return
        rescanContactHistory(updated.id, updated.walletAddress)
    }

    /** Contacts with a [rescanContactHistory] pass in flight, so repeat activations can't stack. */
    private val historyRescansInFlight = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Resets [contactId]'s message sync cursors and immediately re-syncs that one conversation,
     * so the peer's pre-activation history lands without waiting for a sweep. Fire-and-forget on
     * the repository scope: callers are UI actions (accepting a request, sending a handshake) that
     * must not block on a full-history fetch.
     */
    private fun rescanContactHistory(contactId: String, walletAddress: String) {
        val key = "$walletAddress|$contactId"
        if (!historyRescansInFlight.add(key)) return
        scope.launch {
            try {
                database.messageDao().deleteSyncCursorsForContact(contactId, walletAddress)
                // Pinned to the wallet the activation happened under. If the user switched accounts
                // in the meantime, stop: the cursors are already cleared, so the next sweep under
                // that account finishes the job.
                val active = try { walletManager.getAddress() } catch (e: Exception) { null }
                if (active != walletAddress) return@launch
                val api = networkService.indexerApi.value ?: return@launch
                loadLiveBaseline(walletAddress)
                syncContextualMessages(walletAddress, api, onlyContactIds = setOf(contactId))
            } catch (e: Exception) {
                Log.w("ChatRepository", "History re-scan for ${contactId.takeLast(8)} failed", e)
            } finally {
                historyRescansInFlight.remove(key)
            }
        }
    }

    // MARK: - Reply-original recovery

    /** Originals this session has already tried to recover, so one that is genuinely gone does
     *  not rewind the contact's cursors on every re-fetch of its reply. */
    private val replyRecoveryAttempted = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * A reply names the txId of the message it answers. When that message is not in the store,
     * the device KNOWS it missed one - the only positive signal of a delivery gap the protocol
     * offers - so it rewinds the contact's cursors to a day before the reply and refetches that
     * one conversation; txId dedupe makes the overlap free. Run on ingest for every new reply,
     * and on demand when a quote is tapped ([force], which retries a known miss). A day rather
     * than genesis because the paged fetch stops at twenty pages; from zero on a long thread it
     * would halt hundreds of messages short of the gap. Mirrors iOS recoverMissingReplyOriginal.
     */
    fun recoverMissingReplyOriginal(contactId: String, replyToId: String, replyBlockTime: Long, force: Boolean) {
        // An older K named it before it was sent: no chain has it (iOS 0cfb9cd4, audit 2026-12-26).
        if (MessageEntity.isProvisionalId(replyToId)) return
        if (!force && replyRecoveryAttempted.contains(replyToId)) return
        // bounded, as iOS 65001a63
        synchronized(replyRecoveryAttempted) {
            if (replyRecoveryAttempted.size > PartGroupRecheck.MAX_REPLY_RECOVERY_TRACKED) replyRecoveryAttempted.clear()
        }
        replyRecoveryAttempted.add(replyToId)
        scope.launch {
            try {
                val walletAddress = try { walletManager.getAddress() } catch (e: Exception) { return@launch }
                // Deleted on this device, or a gift request row only this phone has: not missing, and a rewind can't bring
                // it (iOS 65001a63, Desktop's audit 2026-12-07 M10).
                if (isReplyTargetNotMissing(replyToId, walletAddress)) return@launch
                // In the store is not missing (the thread's memory window is a subset of it).
                if (database.messageDao().exists(replyToId, walletAddress)) return@launch
                // Never for a Message Request, at most a few rewinds per contact a session, shared with the multi-part
                // recheck; a tapped quote (force) still goes (iOS 65001a63 `mayRewindForRecovery`).
                if (!force && !mayRewindForRecovery(walletAddress, contactId)) return@launch
                val floor = (replyBlockTime - REPLY_RECOVERY_REWIND_MS).coerceAtLeast(0L)
                val rewound = database.messageDao().rewindMessageSyncCursors(contactId, walletAddress, floor)
                Log.i(
                    "ChatRepository",
                    "A reply quotes ${replyToId.take(16)}, which this device never received - " +
                        "rewound $rewound cursor(s) for ${contactId.takeLast(10)} to recover it",
                )
                val api = networkService.indexerApi.value ?: return@launch
                syncContextualMessages(walletAddress, api, onlyContactIds = setOf(contactId))
            } catch (e: Exception) {
                Log.w("ChatRepository", "Reply-original recovery for $replyToId failed", e)
            }
        }
    }

    /** A quoted id that is deleted on this device or is a gift request row only this phone has (iOS 65001a63): a reply to
     *  it never rewinds a chat, and a tapped quote says it's not available. */
    suspend fun isReplyTargetNotMissing(replyToId: String, walletAddress: String = walletManager.getAddress()): Boolean =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            if (com.kachat.app.services.DeletedMessageLog.contains(
                    appContext, replyToId, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, walletAddress
                )
            ) return@withContext true
            // GiftRequestChat's own row ids, read from its store (it files its rows through this repository)
            val rows = com.kachat.app.services.covenants.CovenantStore.prefs(appContext)
                .getString(com.kachat.app.services.covenants.GiftRequestChat.key(walletAddress), null)
            replyToId.lowercase() in com.kachat.app.services.covenants.GiftRequestChat.decodeIds(rows)
        }

    /**
     * Whether a recovery (missing parts, a missing reply original) may rewind [contactId]'s cursors: never for a Message
     * Request, at most [PartGroupRecheck.MAX_REWINDS_PER_CONTACT] times per contact a session, so made-up part tags or
     * reply targets can't make K re-read a chat again and again. Counts the rewind when it says yes (iOS 65001a63
     * `mayRewindForRecovery`).
     */
    private suspend fun mayRewindForRecovery(myAddress: String, contactId: String): Boolean {
        val contact = database.contactDao().getContact(contactId, myAddress)
        if (contact != null && isMessageRequest(contact, myAddress)) return false
        val key = "$myAddress|${contactId.lowercase()}"
        val rewinds = partGroupRewinds.merge(key, 1) { a, b -> a + b } ?: 1
        return PartGroupRecheck.mayRewind(rewinds - 1)
    }

    /**
     * Every chat of the active wallet that is still deleted — carried in backups so restores skip
     * deleted chats. A chat whose tombstone was lifted ([DeletedContactEntity.lifted], iOS
     * 4b00a5f) is live again: its row stays only as the history floor (see [deleteChat]), so it
     * is backed up like any other chat instead. A contact an automatic add recreated does not
     * lift it: that chat still counts as deleted, as on iOS.
     */
    suspend fun getAllDeletedContactIds(): List<String> =
        database.contactDao().getAllDeletedContactIds(walletManager.getAddress())

    /** Whether the chat with [contactId] is still deleted (iOS `isAddressDeleted`) — restores
     *  must never resurrect it. A lifted one is not (its tombstone is only a floor now). */
    suspend fun hasDeletionTombstone(contactId: String): Boolean {
        val deleted = database.contactDao().getDeletedContact(contactId, walletManager.getAddress())
        return deleted != null && !deleted.lifted
    }

    /**
     * 5.2 (iOS 509c0fe): a contact whose name is just a .kas domain goes back to unnamed, and
     * stored .kas names are dropped, so everyone without a .kachat name shows as their address
     * (iOS ContactsManager.clearKasDomainAliases, kept with KNS gone). A name linked from the phone's Contacts app is
     * left alone. Every load, not once (iOS ce0b636): a .kas name can come back later - from an
     * old backup or an older build - and it must not stay
     * (a removed one kept reappearing). The person is then shown by their .kachat name or address
     * until named.
     */
    suspend fun clearKasDomainNames(walletAddress: String) {
        for (contact in database.contactDao().getContacts(walletAddress).first()) {
            val aliasIsDomain = com.kachat.app.models.isKasDomainName(contact.alias) &&
                !(contact.systemContactId != null && contact.alias == contact.systemContactName)
            if (!aliasIsDomain && contact.knsName == null) continue
            database.contactDao().insert(
                contact.copy(alias = if (aliasIsDomain) null else contact.alias, knsName = null)
            )
        }
    }

    /** See ContactDao.clearKnsAvatars. */
    suspend fun clearStoredKnsAvatars(): Int = database.contactDao().clearKnsAvatars()

    /** [walletAddress]: the account a send or sync captured (audit C4/C5); null = the active one. */
    suspend fun getContact(id: String, walletAddress: String? = null): ContactEntity? {
        return database.contactDao().getContact(KaspaAddress.normalizedCase(id.trim()), walletAddress ?: walletManager.getAddress())
    }

    suspend fun insertMessage(row: MessageEntity) {
        // Every delivery path ends here: a message from the other network's address (a mainnet
        // push arriving on testnet - the same key decrypts it) is never filed (iOS df52425).
        if (!com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(row.contactId)) {
            Log.i("ChatRepository", "Dropped a message from the other network")
            return
        }
        // a wallet-only account has no chats: nothing is filed, and nothing rings (iOS 8004db51 `addMessageToConversation`)
        if (com.kachat.app.services.WalletOnly.isOn) return
        val message = filedAsTip(row)
        // Deleted on this device: the chain still serves it, so syncs, the open chat's poll and
        // an archive import keep offering it (iOS d7c56280 DeletedMessageLog).
        if (isDeletedOnThisDevice(message)) return
        if (!admitsRow(message.contactId, message.walletAddress, message.id, message.blockTimestamp)) return
        database.messageDao().insert(message)
        if (settlesFailedTwins(message)) dropFailedTwins(message.contactId, message.walletAddress)
    }

    /**
     * A Posts tip, received or sent, is never a row in a chat with the other person (iOS c0c4ee64
     * `addMessageToConversation`, owner 2026-12-14): it's filed in Your Address, read, its card naming who it's from or to
     * ([com.kachat.app.util.OwnChatPayments]), so a tip never starts a chat. Known by [com.kachat.app.services.KaPostTipLedger]
     * (its payload, its push, or the send). Anything else is returned as it is.
     */
    private suspend fun filedAsTip(message: MessageEntity): MessageEntity {
        if (!com.kachat.app.util.OwnChatPayments.isPaymentWithOther(message)) return message
        if (message.id.startsWith("pending_")) return message
        if (com.kachat.app.services.KaPostTipLedger.postId(appContext, message.id) == null) return message
        val me = message.walletAddress
        if (database.contactDao().getContact(me, me) == null) {
            database.contactDao().insert(ContactEntity(id = me, walletAddress = me, alias = null, knsName = null, publicKeyHex = null))
        }
        return com.kachat.app.util.OwnChatPayments.tipRow(message)
    }

    /**
     * A tip just sent left the chat with the poster for Your Address ([filedAsTip]): that chat goes too when the tip was
     * all it held and nobody saved them (iOS c0c4ee64 `moveSentTipToOwnChat`): no name given, no phone contact.
     */
    private suspend fun dropChatEmptiedByTip(contactId: String, walletAddress: String) {
        if (contactId.equals(walletAddress, ignoreCase = true)) return
        if (database.messageDao().getMaxBlockTimestampForContact(contactId, walletAddress) != null) return
        val contact = database.contactDao().getContact(contactId, walletAddress) ?: return
        if (!contact.alias.isNullOrBlank() || contact.systemContactId != null) return
        database.contactDao().deleteContact(contactId, walletAddress)
    }

    /** Off the main thread: the log is a small SQLite database now (audit 2026-11-25 S17). */
    private suspend fun isDeletedOnThisDevice(message: MessageEntity): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        com.kachat.app.services.DeletedMessageLog.contains(
            appContext, message.id, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, message.walletAddress
        )
    }

    /** [insertMessage] that never replaces a stored row ([MessageDao.insertIfAbsent]): false when
     *  nothing was filed - the id is stored already, or the row is from the other network. */
    private suspend fun insertMessageIfAbsent(row: MessageEntity, local: Boolean = false): Boolean {
        if (!com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(row.contactId)) {
            Log.i("ChatRepository", "Dropped a message from the other network")
            return false
        }
        // a wallet-only account has no chats (iOS 8004db51 `addMessageToConversation`)
        if (com.kachat.app.services.WalletOnly.isOn) return false
        val message = filedAsTip(row)
        if (isDeletedOnThisDevice(message)) return false
        // stored already: nothing new, so no deletion mark comes off for it
        if (database.messageDao().exists(message.id, message.walletAddress)) return false
        // K's own rows (a gift request's) lift no mark: whoever files them has checked it ([fileGiftRequestRow])
        if (!local && !admitsRow(message.contactId, message.walletAddress, message.id, message.blockTimestamp)) return false
        if (database.messageDao().insertIfAbsent(message) == -1L) return false
        if (!local && settlesFailedTwins(message)) dropFailedTwins(message.contactId, message.walletAddress)
        return true
    }

    /**
     * A gift request as a message in [address]'s chat (iOS cbf88b2d `GiftRequestChat.post`, owner 2026-12-06: "it is them
     * chatting with you already"), filed under the request's own id ([txId]; the asker's own is
     * [com.kachat.app.services.covenants.GiftRequestChat.askId]). Nothing is sent for it, and only this phone knows the row
     * is one. The asker's side is the chat they chose to ask in: added and accepted, as New Chat adds someone. The owner's
     * side isn't accepted (iOS bf7867f7, 65001a63, audit 2026-12-07 M1): an ask costs the asker nothing, so the asker is an
     * automatic contact, out of the push registration's list ("pending"), and the request lands in Message Requests; Send a
     * Gift, a reply or Accept moves it to Chats. A request in Message Requests rings no banner of its own here (iOS
     * `postInAppBanner` skips requests; the push rings it). No tombstone is ever lifted and no history read from the start
     * for it (iOS: no genesis sync). [account] is the one it was made for: nothing once another is signed in. Blocked and
     * deleted chats are [com.kachat.app.services.covenants.GiftRequestChat.post]'s to leave alone. False when there's no row
     * for it: another account signed in, the add refused, the other network.
     */
    /** The chat holding the row [txId] in the signed-in account, null for none (iOS 46d49917: a gift or invite opened opens
     *  the chat with its row). */
    /** The message a reply in [contactId]'s chat points at, from the store: one from another chat, or a hidden
     *  placeholder, doesn't count (iOS 1c54aa68 `loadStoredOriginal`, audit 2026-12-10-3 M2). */
    suspend fun storedReplyOriginal(replyToId: String, contactId: String): MessageEntity? {
        if (replyToId.isBlank() || replyToId.startsWith("pending_")) return null
        val me = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val row = database.messageDao().getById(replyToId, me) ?: return null
        return row.takeIf { it.contactId.equals(contactId, ignoreCase = true) && !it.isHiddenPlaceholder }
    }

    suspend fun chatHoldingRow(txId: String): String? {
        val me = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return database.messageDao().getById(txId.lowercase(), me)?.contactId
    }

    /** [giftOpenersChat]'s answer. */
    sealed class OpenersChat {
        data class Found(val contactId: String) : OpenersChat()
        /** Not there yet: the reads that file its row may still be going. */
        data object NotYet : OpenersChat()
        /** The opener's chat was deleted or blocked: nothing to wait for. */
        data object Gone : OpenersChat()
    }

    /**
     * A tapped "opened your gift / invite" (iOS 7d3fc478 `openOpenersChat`, audit 2026-12-07-2 M1): the chat holding the
     * opening's row ([txId]); known only by the push's outputs ([opener]), their chat once it holds anything.
     */
    suspend fun giftOpenersChat(txId: String?, opener: String?): OpenersChat {
        val me = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return OpenersChat.NotYet
        val who = opener?.trim()?.takeIf { it.isNotEmpty() }?.let { KaspaAddress.normalizedCase(it) }
        if (who != null && (isChatBlocked(who) || hasDeletionTombstone(who))) return OpenersChat.Gone
        if (txId != null) {
            database.messageDao().getById(txId.lowercase(), me)?.contactId?.let { return OpenersChat.Found(it) }
            return OpenersChat.NotYet
        }
        if (who != null && database.messageDao().getFirstMessageForContact(who, me) != null) return OpenersChat.Found(who)
        return OpenersChat.NotYet
    }

    suspend fun fileGiftRequestRow(
        txId: String, address: String, content: String, atMs: Long, isOutgoing: Boolean, account: String,
        /** The chat joins Chats: the asker's side, and whoever opened a gift or invite (iOS 0e2946a6). */
        accepted: Boolean = isOutgoing,
        /** Filed read, with no banner: the opener's own gift or invite note (iOS 7d3fc478, audit 2026-12-07-2 L2). */
        quiet: Boolean = false,
        /** Someone asking this account for a gift: rings as its push words it (iOS 5.7, owner 2026-12-30). */
        isAsk: Boolean = false,
    ): Boolean {
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.equals(account, ignoreCase = true) } ?: return false
        val contactId = KaspaAddress.normalizedCase(address.trim())
        if (contactId.equals(myAddress, ignoreCase = true)) return false
        val existed = getContact(contactId, myAddress) != null
        if (!existed) {
            val added = if (accepted) {
                addContact(
                    ContactEntity(id = contactId, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null),
                    deliberate = true,
                    keepDeletionFloor = true,
                )
            } else {
                // an automatic add, not accepted: out of the push watch list until the owner answers (iOS bf7867f7
                // `isAutoAdded: true`)
                addContact(
                    ContactEntity(
                        id = contactId, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null,
                        conversationStatus = "pending",
                    ),
                )
            }
            if (!added) return false
        }
        // the asker's side, and whoever opened a gift or invite, joins Chats (iOS 0e2946a6)
        if (accepted) acceptChat(contactId)
        val backfill = isBackfill(atMs, myAddress)
        val row = MessageEntity(
            id = txId,
            contactId = contactId,
            walletAddress = myAddress,
            type = MessageProtocol.TYPE_COMM,
            direction = if (isOutgoing) "sent" else "received",
            plaintextBody = content,
            encryptedPayload = "",
            amountSompi = null,
            blockTimestamp = atMs,
            isRead = isOutgoing || quiet || backfill || notificationHelper.isViewingContact(contactId),
            deliveryStatus = "sent",
        )
        val filed = insertMessageIfAbsent(row, local = true)
        // no history read from the start for a request's row (iOS bf7867f7, audit 2026-12-07 M1: free requests would each
        // set one off)
        val contact = if (filed && !row.isRead) getContact(contactId, myAddress) else null
        if (isAsk) {
            // the pot is read every two minutes or so, so it's news for longer than a message is
            if (contact != null && System.currentTimeMillis() - atMs < com.kachat.app.services.covenants.GiftRequestChat.NEWS_FOR_MS) {
                notificationHelper.showGiftRequestFromApp(
                    asker = contactId,
                    text = if (content == com.kachat.app.services.covenants.GiftRequestChat.bareText(isOutgoing = false)) content else "\u201C$content\u201D",
                    notificationOverride = ContactNotificationMode.fromName(contact.notificationOverride),
                    txId = txId,
                    pushActive = pushState.isActive,
                )
            }
        } else if (contact != null && !isMessageRequest(contact, myAddress) && notificationHelper.mayBannerLocally(pushState.isActive, atMs)) {
            notificationHelper.show(
                contactId = contactId,
                title = contact.displayName ?: KaspaAddress.shortDisplay(contactId),
                text = content,
                notificationOverride = ContactNotificationMode.fromName(contact.notificationOverride),
                dedupeTxId = txId,
            )
        }
        // A row stored already, or deleted on this device, is this request's too: true, so [post] keeps it as one and
        // doesn't file it again on every read (audit 2026-12-07 L3).
        return filed || database.messageDao().exists(txId, myAddress) || isDeletedOnThisDevice(row)
    }

    /**
     * [account]'s local rows [ids] (gift and invite notes) dated before K existed, a note given the REST API's 0 block time
     * by an earlier build: dated now, and saved so (iOS 68c27b0d `redateEpochRows`). The chats sort by the stored time.
     * True once it ran for [account] (iOS 7d3fc478: the caller then never runs it again, audit 2026-12-07-2 L4).
     */
    suspend fun redateEpochRows(ids: Set<String>, account: String): Boolean {
        if (ids.isEmpty()) return true
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()
            ?.takeIf { it.isNotBlank() && it.equals(account, ignoreCase = true) } ?: return false
        val now = System.currentTimeMillis()
        // under SQLite's limit on bound values
        for (chunk in ids.map { it.lowercase() }.chunked(500)) {
            // one already read is dated where reading left off in its chat: it stays read, and its chat doesn't jump to the top
            // (iOS 7d3fc478, audit 2026-12-07-4 L11)
            database.messageDao().redateReadBefore(myAddress, chunk, com.kachat.app.services.covenants.GiftRequestChat.EPOCH_FLOOR_MS, now)
            database.messageDao().redateBefore(myAddress, chunk, com.kachat.app.services.covenants.GiftRequestChat.EPOCH_FLOOR_MS, now)
        }
        return true
    }

    /**
     * Message retention pruning — permanently deletes messages older than the configured window
     * for the active account, whenever retention isn't FOREVER. A device-level rule, as the
     * Storage hub presents it, and as iOS's `MessageStore.applyRetention` prunes regardless of
     * cloud sync state.
     */
    suspend fun pruneOldMessages() {
        val retention = settingsRepository.backupRetention.first()
        val cutoff = retention.cutoffMillis(System.currentTimeMillis()) ?: return
        val myAddress = try { walletManager.getAddress() } catch (e: Exception) { return }
        // Before trimming: a chat from before Message Requests must not turn into one because
        // its early messages are gone (iOS 60c9fd0).
        grandfatherPreexistingChats(myAddress)
        database.messageDao().deleteOlderThan(myAddress, cutoff)
        // edits and reactions as old: an edited text outlived its message (iOS 5.7, audit 2026-12-31)
        database.messageEditDao().deleteOlderThan(myAddress, cutoff)
        database.reactionDao().deleteOlderThan(myAddress, cutoff)
    }

    // -------------------------------------------------------------------------
    // Provisional-send reconciliation
    //
    // The optimistic send flow inserts a placeholder row under a local id
    // ("pending_<uuid>") BEFORE the broadcast returns, then swaps it for the real
    // txId row. If the process dies (or the send coroutine is cancelled, or the
    // broadcast times out locally but lands on-chain) between those two steps, the
    // placeholder is orphaned — and when the same message later arrives under its
    // real txId via a backup mirror import (another device saw it on-chain and
    // uploaded it), the plain txId-exists dedupe can't connect the two: the user
    // sees the delivered bubble AND a stuck "sending…" twin. These three helpers
    // close every side of that hole:
    //   * findProvisionalOutgoingMatch + upgradeProvisionalMessage — import side;
    //   * finalizeProvisionalMessage — send-completion side;
    //   * repairStuckProvisionalMessages — one-time sweep healing pairs that
    //     already exist from before the fix.
    // -------------------------------------------------------------------------

    /**
     * Chat payments waiting on the retry timer for confirmed coins
     * ([com.kachat.app.services.ChatPaymentSender]). Not sent, whatever else arrives: an earlier
     * payment of the same amount must not read as this one and take its placeholder away, which
     * would stop it going out.
     */
    private val deferredPaymentIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    fun holdDeferredPayment(pendingId: String) {
        deferredPaymentIds.add(pendingId)
    }

    fun releaseDeferredPayment(pendingId: String) {
        deferredPaymentIds.remove(pendingId)
    }

    /** One message row by id, or null. [walletAddress]: the account a send captured at its start
     *  (audit C4), so a send that outlasted an account switch still finds its own row; null =
     *  the active account. */
    suspend fun getMessage(id: String, walletAddress: String? = null): MessageEntity? =
        database.messageDao().getById(id, walletAddress ?: walletManager.getAddress())

    /** See [DefiniteSendFailures] (audit C3). */
    private val definiteSendFailures by lazy { DefiniteSendFailures(appContext) }

    /** Outcome of matching an incoming outgoing-direction archive row against local in-flight placeholders. */
    sealed class ProvisionalMatch {
        /** A placeholder with identical (whitespace-trimmed) content — certainly the same message. */
        data class Exact(val row: MessageEntity) : ProvisionalMatch()

        /** No content match, but exactly ONE placeholder is in the window and the archive row is
         *  not older than it — treated as the same message with drifted content. */
        data class Sole(val row: MessageEntity) : ProvisionalMatch()

        /** Several placeholders could be it and none matches by content — do NOT collapse. */
        object Ambiguous : ProvisionalMatch()

        /** No placeholder in the window at all. */
        object None : ProvisionalMatch()
    }

    /**
     * Matches an outgoing archive row (real txId, [plaintextBody]/[nearTimestamp] from the
     * archive) against this conversation's still-provisional ("pending_<uuid>"-id, pending or
     * failed) outgoing rows, within [PROVISIONAL_MATCH_WINDOW_MS] of [nearTimestamp]
     * (0/negative skips the window check). Preference order per the dedupe rules:
     * exact trimmed-content equality first (oldest such row), then the sole-candidate fallback
     * ([ProvisionalMatch.Sole]) which additionally requires the archive row to be no older than
     * the placeholder (minus [PROVISIONAL_CLOCK_SKEW_MS] of clock skew). Multiple candidates
     * with no content match report [ProvisionalMatch.Ambiguous] so the caller inserts normally
     * and logs rather than guessing — two genuinely different messages must never collapse.
     */
    suspend fun matchProvisionalOutgoing(contactId: String, plaintextBody: String?, nearTimestamp: Long): ProvisionalMatch {
        val candidates = database.messageDao()
            .getProvisionalOutgoingForContact(contactId, walletManager.getAddress())
            .filter { it.id !in deferredPaymentIds }
            // A Not confirmed row is settled only by its own copy (iOS d23e6f7a
            // `updateOutgoingPendingMessageIfMatch`), never taken by another message's.
            .filter { it.deliveryStatus != "warning" }
            .filter { nearTimestamp <= 0L || kotlin.math.abs(it.blockTimestamp - nearTimestamp) <= PROVISIONAL_MATCH_WINDOW_MS }
        return matchProvisionalCandidates(candidates, plaintextBody, nearTimestamp, definiteSendFailures.ids(), triedAt = outgoingTriedAt)
    }

    /** A Failed send goes back to pending for its Retry, or false when there is nothing left to
     *  retry: a second tap finds it already taken, where it used to stay Failed and post twice
     *  (iOS 4f8e14bb). */
    suspend fun claimFailedSendForRetry(id: String, walletAddress: String? = null): Boolean =
        (database.messageDao().claimFailedForRetry(id, walletAddress ?: walletManager.getAddress()) > 0)
            // Being sent again: a copy of it may now land (audit C3).
            .also { claimed ->
                if (claimed) {
                    definiteSendFailures.remove(id)
                    outgoingTriedAt[id] = System.currentTimeMillis()
                }
            }

    /** When a Failed send was last tried again this run, by its `pending_` id (iOS f4e704f4 `outgoingTriedAt`): a copy that
     *  goes out after a late Retry is still that message's. */
    private val outgoingTriedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _droppedFailedTwins = kotlinx.coroutines.flow.MutableSharedFlow<Set<String>>(extraBufferCapacity = 64)

    /** Failed rows dropped because the message went out after all, for a chat holding older pages of its own. */
    val droppedFailedTwins: kotlinx.coroutines.flow.SharedFlow<Set<String>> = _droppedFailedTwins

    /** A delivered text of ours: a Failed copy of it may be beside it. */
    private fun settlesFailedTwins(row: MessageEntity): Boolean =
        row.direction == "sent" && row.type == MessageProtocol.TYPE_COMM && row.deliveryStatus == "sent" &&
            !MessageEntity.isProvisionalId(row.id)

    /** The Failed messages of [contactId]'s chat that went out after all are dropped ([FailedTwins], iOS f4e704f4
     *  `dropFailedTwins`): as a message goes out, a delivered copy comes in, or one fails whose copy is already here. */
    private suspend fun dropFailedTwins(contactId: String, walletAddress: String) {
        dropFailedTwinsAmong(database.messageDao().getProvisionalOutgoingForContact(contactId, walletAddress), walletAddress)
    }

    private suspend fun dropFailedTwinsAmong(placeholders: List<MessageEntity>, walletAddress: String) {
        val dropped = HashSet<String>()
        for (row in placeholders) {
            if (!FailedTwins.isCandidate(row)) continue
            val sent = database.messageDao().getSentCopy(
                row.contactId, walletAddress, row.plaintextBody.orEmpty(), row.blockTimestamp, FailedTwins.until(row, outgoingTriedAt)
            ) ?: continue
            if (FailedTwins.settled(listOf(row), listOf(sent), outgoingTriedAt).isEmpty()) continue
            if (database.messageDao().deleteIfFailed(row.id, walletAddress) == 0) continue
            definiteSendFailures.remove(row.id)
            outgoingTriedAt.remove(row.id)
            dropped += row.id
            Log.i("ChatRepository", "Dropped a failed copy of a message that went out: ${row.id.take(24)}")
        }
        if (dropped.isNotEmpty()) _droppedFailedTwins.tryEmit(dropped)
    }

    /**
     * Import-side collapse: the archive carries the confirmed copy ([imported], id = real txId)
     * of a message this device still holds as [provisional]. The placeholder is upgraded in
     * place — its own richer fields (amountSompi for a payment, the exact local body) survive,
     * the id becomes the real txId, the timestamp becomes the chain's, and the status becomes
     * "sent" — and the placeholder row is removed. Insert-then-delete on purpose: a crash
     * between the two leaves both rows, which [repairStuckProvisionalMessages] heals, whereas
     * the reverse order could lose the message entirely.
     */
    suspend fun upgradeProvisionalMessage(provisional: MessageEntity, imported: MessageEntity) {
        // deleted here: its copy never comes back, and neither does the row it had while going out (iOS f4e704f4)
        if (isDeletedOnThisDevice(imported)) {
            database.messageDao().deleteById(provisional.id, provisional.walletAddress)
            return
        }
        database.messageDao().insert(
            provisional.copy(
                id = imported.id,
                deliveryStatus = "sent",
                blockTimestamp = if (imported.blockTimestamp > 0) imported.blockTimestamp else provisional.blockTimestamp,
                encryptedPayload = provisional.encryptedPayload.ifEmpty { imported.encryptedPayload },
                isRead = true
            )
        )
        database.messageDao().deleteById(provisional.id, provisional.walletAddress)
        Log.i("ChatRepository", "Upgraded provisional ${provisional.id.take(24)} to txId=${imported.id.take(16)} (exact content match)")
        outgoingTriedAt.remove(provisional.id)
        if (provisional.type == MessageProtocol.TYPE_COMM) dropFailedTwins(provisional.contactId, provisional.walletAddress)
    }

    /**
     * Sole-candidate collapse (see [ProvisionalMatch.Sole]): the archive's delivered row wins as
     * written (its content is the confirmed on-chain form), the lone in-flight placeholder is
     * removed. If the placeholder was actually a different in-flight send, its own finalize
     * re-inserts the real row when the broadcast returns, so no message can be lost.
     */
    suspend fun collapseProvisionalInto(provisional: MessageEntity, imported: MessageEntity) {
        database.messageDao().insert(imported)
        database.messageDao().deleteById(provisional.id, provisional.walletAddress)
        Log.i("ChatRepository", "Collapsed sole provisional ${provisional.id.take(24)} into imported txId=${imported.id.take(16)}")
    }

    /**
     * Send-completion side: swaps the optimistic placeholder for the confirmed row. If a mirror
     * import already inserted the txId row (the import won the race), the two are MERGED — the
     * imported row's chain blockTimestamp is kept, the local row's richer fields (plaintext
     * body, encrypted payload, payment amount) win — instead of blindly overwriting, and the
     * placeholder is deleted either way so a pending twin can never linger. Insert-then-delete
     * for the same crash-safety reason as [upgradeProvisionalMessage].
     */
    suspend fun finalizeProvisionalMessage(provisionalId: String, sentRow: MessageEntity) {
        // a tip goes to Your Address, never the chat with the poster (iOS c0c4ee64, owner 2026-12-14)
        val final = filedAsTip(sentRow)
        val existing = database.messageDao().getById(final.id, final.walletAddress)
        // read back and deleted here before its send finished: it stays deleted (iOS f4e704f4)
        if (existing == null && isDeletedOnThisDevice(final)) {
            database.messageDao().deleteById(provisionalId, final.walletAddress)
            outgoingTriedAt.remove(provisionalId)
            return
        }
        val merged = if (existing == null) final else existing.copy(
            // a tip read back into the poster's chat first moves with it
            contactId = final.contactId,
            plaintextBody = final.plaintextBody ?: existing.plaintextBody,
            encryptedPayload = final.encryptedPayload.ifEmpty { existing.encryptedPayload },
            amountSompi = final.amountSompi ?: existing.amountSompi,
            deliveryStatus = "sent"
        )
        database.messageDao().insert(merged)
        database.messageDao().deleteById(provisionalId, final.walletAddress)
        outgoingTriedAt.remove(provisionalId)
        if (settlesFailedTwins(merged)) dropFailedTwins(merged.contactId, merged.walletAddress)
        if (final.contactId != sentRow.contactId) dropChatEmptiedByTip(sentRow.contactId, sentRow.walletAddress)
        // Delivered in a chat with no handshake: leave a note a fresh import can find it by. A Not
        // confirmed row ("warning") leaves it once it settles ([settleUnconfirmedSend]).
        if (merged.direction == "sent" && merged.deliveryStatus == "sent") contactNotesLazy.get().onMessageDelivered(merged.contactId)
        if (existing != null) {
            Log.i("ChatRepository", "Finalize merged into import-inserted row txId=${final.id.take(16)} (import won the race)")
        }
    }

    /**
     * A Not confirmed row - a send whose outcome was unknown ([com.kachat.app.services.SendOutcomeUnknownException]),
     * stored under its transaction's own id as "warning" with no Retry - whose transaction has now
     * been read back from the network becomes sent. Its own content stays: the copy read back may
     * be a placeholder (iOS d23e6f7a `settleUnconfirmedSend`). [walletAddress] is the account a
     * sync captured; null means the active one. Whether a row was settled.
     */
    suspend fun settleUnconfirmedSend(txId: String, walletAddress: String? = null): Boolean {
        val wallet = walletAddress ?: walletManager.getAddress()
        val dao = database.messageDao()
        val row = dao.getById(txId, wallet) ?: return false
        if (row.direction != "sent" || row.deliveryStatus != "warning") return false
        dao.updateStatus(txId, wallet, "sent")
        Log.i("ChatRepository", "Settled not-confirmed send ${txId.take(12)}: its copy was read back")
        contactNotesLazy.get().onMessageDelivered(row.contactId)
        if (row.type == MessageProtocol.TYPE_COMM) dropFailedTwins(row.contactId, wallet)
        // A payment From a spending address whose send got no answer owes its payment_notice
        // until now (ChatPaymentSender, iOS `sendOwedSpendingNoticeIfAny`, audit 2026-11-27 C5).
        _settledSends.tryEmit(SettledSend(txId = txId.lowercase(), contactId = row.contactId, walletAddress = wallet))
        return true
    }

    /** A Not confirmed send that was just read back from the network ([settleUnconfirmedSend]). */
    data class SettledSend(val txId: String, val contactId: String, val walletAddress: String)

    private val _settledSends = kotlinx.coroutines.flow.MutableSharedFlow<SettledSend>(extraBufferCapacity = 64)

    /** Each Not confirmed send as it settles, for whoever owes something once it has landed. */
    val settledSends: kotlinx.coroutines.flow.SharedFlow<SettledSend> = _settledSends

    /**
     * Repair sweep for stuck pairs that already exist: an orphaned provisional outgoing row
     * whose delivered sibling — same conversation, same trimmed content, real txId, status
     * "sent", within [PROVISIONAL_MATCH_WINDOW_MS] — is also present. The placeholder is
     * deleted; the delivered row is the message. Runs once per account per process and again a
     * while after a send failed ([runSync], audit 2026-11-25 S5): its query walks every message of
     * the wallet, and running it on every poll tick cost that every 2 s. A pair created later - an
     * import that raced a send - is also healed where the delivered copy is filed
     * ([matchProvisionalOutgoing]). Placeholders younger than [PROVISIONAL_REPAIR_MIN_AGE_MS] are never touched:
     * a genuinely in-flight send must not be swept while its broadcast is still returning.
     *
     * Deliberately NOT widened to the sole-candidate rule the importer uses: the importer holds
     * the delivered archive row in hand, so collapsing keeps the content either way, while this
     * sweep would be deleting a stuck row that may hold content that never made it on-chain —
     * without a content-equal delivered sibling there is no proof the message survives, so it
     * stays and keeps its Retry affordance.
     */
    private suspend fun repairStuckProvisionalMessages(myAddress: String) {
        try {
            val now = System.currentTimeMillis()
            val placeholders = database.messageDao().getProvisionalOutgoingForWallet(myAddress)
            // the Failed ones that went out after all, definite failures included (iOS f4e704f4 `dedupeMessages`)
            dropFailedTwinsAmong(placeholders, myAddress)
            val definite = definiteSendFailures.ids()
            for (row in placeholders) {
                if (row.id in deferredPaymentIds) continue
                if (now - row.syncedAt < PROVISIONAL_REPAIR_MIN_AGE_MS) continue
                if (!mayLookForOwnCopy(row, placeholders, definite)) continue
                val body = row.plaintextBody?.trim().takeUnless { it.isNullOrEmpty() }
                val hasDelivered = body != null && database.messageDao().hasDeliveredDuplicate(
                    row.contactId, myAddress, body, row.blockTimestamp, PROVISIONAL_OWN_COPY_WINDOW_MS
                )
                if (hasDelivered) {
                    database.messageDao().deleteById(row.id, myAddress)
                    Log.i("ChatRepository", "Sweep collapsed stuck provisional ${row.id.take(24)} (delivered sibling with same content exists)")
                }
            }
        } catch (e: Exception) {
            Log.w("ChatRepository", "Stuck-provisional repair sweep failed", e)
        }
    }

    private val processStartedAtMs = System.currentTimeMillis()
    private val lastRunPendingsChecked: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * A send still pending from before this process started stays on Sending for good: the send
     * and any retry timer died with the last run. Once per account, after its first successful
     * full sync has brought in any copy that did get delivered, what's left is marked failed so
     * Retry appears (iOS `failPendingSendsFromBeforeThisRun`, called only when a full fetch
     * succeeded). Never from the top of a sync, or offline: that marked rows failed before the
     * fetch that would have found them delivered. A copy delivered later still collapses the
     * failed row in [repairStuckProvisionalMessages].
     */
    private suspend fun failPendingSendsFromBeforeThisRun(myAddress: String) {
        if (!lastRunPendingsChecked.add(myAddress)) return
        try {
            val placeholders = database.messageDao().getProvisionalOutgoingForWallet(myAddress)
            val definite = definiteSendFailures.ids()
            for (row in placeholders) {
                if (row.deliveryStatus != "pending" || row.blockTimestamp >= processStartedAtMs) continue
                if (row.id in deferredPaymentIds) continue
                val body = row.plaintextBody?.trim().takeUnless { it.isNullOrEmpty() }
                // Only its own copy, sent within minutes of it, collapses it - never an earlier
                // message with the same text (audit C3); otherwise it is marked failed, as on iOS.
                val hasDelivered = body != null && mayLookForOwnCopy(row, placeholders, definite) &&
                    database.messageDao().hasDeliveredDuplicate(
                        row.contactId, myAddress, body, row.blockTimestamp, PROVISIONAL_OWN_COPY_WINDOW_MS
                    )
                if (hasDelivered) {
                    database.messageDao().deleteById(row.id, myAddress)
                    Log.i("ChatRepository", "Collapsed leftover provisional ${row.id.take(24)} (delivered sibling with same content exists)")
                } else {
                    database.messageDao().updateStatus(row.id, myAddress, "failed")
                    Log.i("ChatRepository", "Marked ${row.id.take(24)} failed: the last run ended before it was sent")
                }
            }
        } catch (e: Exception) {
            // Not checked after all: the next successful full sync tries again.
            lastRunPendingsChecked.remove(myAddress)
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w("ChatRepository", "Marking leftover sends failed did not finish", e)
        }
    }

    /** [walletAddress]: the account the send was started under (audit C4) - a send refused or
     *  failing after an account switch still marks its own row; null = the active account.
     *  "failed" here is always a definite failure (an unknown outcome becomes "warning"), which
     *  keeps the row from ever being collapsed into another message ([DefiniteSendFailures]). */
    suspend fun updateMessageStatus(id: String, status: String, walletAddress: String? = null) {
        database.messageDao().updateStatus(id, walletAddress ?: walletManager.getAddress(), status)
        if (id.startsWith("pending_")) {
            if (status == "failed") definiteSendFailures.add(id) else definiteSendFailures.remove(id)
        }
        // A failed send may have landed after all: the stuck-pair repair runs again once the row
        // is old enough for it to touch (audit 2026-11-25 S5, [runSync]).
        if (status == "failed") {
            provisionalRepairDueAt = minOf(provisionalRepairDueAt, System.currentTimeMillis() + PROVISIONAL_REPAIR_MIN_AGE_MS + 1_000L)
            // its copy may already be here (iOS f4e704f4)
            val wallet = walletAddress ?: walletManager.getAddress()
            database.messageDao().getById(id, wallet)?.takeIf { FailedTwins.isCandidate(it) }?.let { dropFailedTwins(it.contactId, wallet) }
        }
    }

    /** [walletAddress]: the account the row belongs to; null = the active one. */
    suspend fun deleteMessage(id: String, walletAddress: String? = null) {
        // A store that can't be written to is logged, never a crash (iOS 47463893 `guardedBatchDelete`, audit 2026-12-17-2:
        // also reached from a send's own paths).
        try {
            database.messageDao().deleteById(id, walletAddress ?: walletManager.getAddress())
        } catch (e: android.database.SQLException) {
            Log.w("ChatRepository", "Couldn't delete a message: ${e.message}")
        }
    }

    /**
     * Select, then Delete: [ids] go from this device only, never on chain. Remembered first
     * ([com.kachat.app.services.DeletedMessageLog], iOS d7c56280): the chain still holds them, and
     * the next sync or the open chat's poll would fetch them again and put them back.
     */
    suspend fun deleteMessagesOnThisDevice(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val wallet = walletManager.getAddress()
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            com.kachat.app.services.DeletedMessageLog.add(appContext, ids, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, wallet)
        }
        try {
            deleteLeftoversOf(ids, wallet)
            ids.forEach {
                database.messageDao().deleteById(it, wallet)
                // its edited text and reactions too: they stayed in the file (iOS 5.7, audit 2026-12-31)
                database.messageEditDao().deleteEdit(it, wallet)
                database.reactionDao().deleteAllForMessage(it, wallet)
            }
        } catch (e: android.database.SQLException) {
            // logged, never a crash (iOS 47463893 `guardedBatchDelete`, audit 2026-12-17-2)
            Log.w("ChatRepository", "Couldn't delete messages: ${e.message}")
        }
    }

    /**
     * The `pending_` row each of these sent messages had while it was going out goes with it (iOS f4e704f4
     * `deleteMessage(txId:leftoverOf:)`): left behind by a run that ended between the two writes, it came back in its
     * message's place. Android's rows don't share an id, so a leftover is known as the repair sweep knows one
     * ([mayLookForOwnCopy], [isOwnCopyTime]): never one that failed for sure, nor one of two that could be it.
     */
    private suspend fun deleteLeftoversOf(ids: Collection<String>, wallet: String) {
        val dao = database.messageDao()
        val sent = ids.filterNot { MessageEntity.isProvisionalId(it) }.mapNotNull { dao.getById(it, wallet) }
            .filter { it.direction == "sent" && !it.plaintextBody.isNullOrBlank() }
        val now = System.currentTimeMillis()
        val definite = definiteSendFailures.ids()
        for ((contactId, rows) in sent.groupBy { it.contactId }) {
            val placeholders = dao.getProvisionalOutgoingForContact(contactId, wallet)
            for (row in placeholders) {
                if (row.id in deferredPaymentIds || now - row.syncedAt < PROVISIONAL_REPAIR_MIN_AGE_MS) continue
                if (!mayLookForOwnCopy(row, placeholders, definite)) continue
                val body = row.plaintextBody?.trim()
                if (rows.any { it.type == row.type && it.plaintextBody?.trim() == body && isOwnCopyTime(row.blockTimestamp, it.blockTimestamp) }) {
                    dao.deleteById(row.id, wallet)
                }
            }
        }
    }

    /** Replaces any previous reaction [reactorAddress] left on [targetTxId] with [emoji] - one reaction per (message, reactor).
     *  [walletAddress] pins which account's row this writes - sync paths MUST pass the address the
     *  sync cycle captured (see processContextualMessage's doc comment on mid-switch stamping);
     *  null (UI send paths) means the currently active account. */
    suspend fun upsertReaction(targetTxId: String, reactorAddress: String, contactId: String, emoji: String, reactionTxId: String?, blockTimestamp: Long, deliveryStatus: String = "sent", failedAction: String? = null, walletAddress: String? = null) {
        database.reactionDao().upsertReaction(
            ReactionEntity(
                targetTxId = targetTxId,
                walletAddress = walletAddress ?: walletManager.getAddress(),
                reactorAddress = reactorAddress,
                emoji = emoji,
                reactionTxId = reactionTxId,
                blockTimestamp = blockTimestamp,
                contactId = contactId,
                deliveryStatus = deliveryStatus,
                failedAction = failedAction
            )
        )
    }

    /**
     * [txId] is one of K's own rows for [walletAddress] (gift requests, gift and invite notes; [com.kachat.app.services
     * .covenants.GiftRequestChat]'s ids, read from its store): it takes no edit or reaction from the chain (iOS 7d3fc478
     * `GiftRequestChat.contains`, audit 2026-12-07-4 M1).
     */
    fun isLocalRow(txId: String, walletAddress: String): Boolean =
        runCatching {
            txId.lowercase() in com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, walletAddress)
        }.getOrDefault(false)

    /** See [upsertReaction]'s [walletAddress] doc — sync paths pass the captured address, UI paths pass null. */
    suspend fun removeReaction(targetTxId: String, reactorAddress: String, walletAddress: String? = null) {
        database.reactionDao().deleteReaction(targetTxId, walletAddress ?: walletManager.getAddress(), reactorAddress)
    }

    fun getReactionsForContact(contactId: String): Flow<List<ReactionEntity>> {
        val myAddress = walletManager.getAddress()
        // a stored one naming K's own rows isn't applied (iOS 7d3fc478, audit 2026-12-07-4 M1)
        return database.reactionDao().getReactionsForContact(contactId, myAddress)
            .map { rows -> withoutLocalRowTargets(rows, myAddress) { it.targetTxId } }
    }

    /** [rows] less those naming one of K's own rows of [walletAddress] (iOS 7d3fc478, audit 2026-12-07-4 M1). */
    private fun <T> withoutLocalRowTargets(rows: List<T>, walletAddress: String, target: (T) -> String): List<T> {
        if (rows.isEmpty()) return rows
        val ids = runCatching { com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, walletAddress) }
            .getOrDefault(emptySet())
        return if (ids.isEmpty()) rows else rows.filter { target(it).lowercase() !in ids }
    }

    // -------------------------------------------------------------------------
    // Message edits — see MessageEdit / MessageEditEntity. An edit never touches the message row:
    // it is stored here and applied when the bubble is drawn, so the original transaction's
    // plaintext stays exactly what went on chain.
    // -------------------------------------------------------------------------

    fun getEditsForContact(contactId: String): Flow<List<com.kachat.app.models.MessageEditEntity>> {
        return scopedToActiveAccount(
            { address ->
                // a stored one naming K's own rows isn't applied (iOS 7d3fc478, audit 2026-12-07-4 M1)
                database.messageEditDao().getEditsForContact(contactId, address)
                    .map { rows -> withoutLocalRowTargets(rows, address) { it.targetTxId } }
                    .combine(com.kachat.app.services.OutgoingEdits.shared.state) { rows, going ->
                        rows.mapNotNull { com.kachat.app.services.OutgoingEdits.asRead(it, going) }
                    }
            },
            emptyList(),
        )
    }

    /**
     * The newest edit's text of each of these messages (the chats' last messages), by txid: the
     * Chats list previews an edited message with its newest text, as the thread shows it (iOS
     * 961fc05a `previewEditsByTxId`; the edits are kept newest-wins per message, so an older edit
     * arriving later never replaces the preview, audit 2026-11-25 C10). Scoped to the signed-in
     * account, so nothing of the last account shows after a Log Out (M9).
     */
    fun lastMessageEditTexts(targetTxIds: List<String>): Flow<Map<String, String>> {
        if (targetTxIds.isEmpty()) return kotlinx.coroutines.flow.flowOf(emptyMap())
        return scopedToActiveAccount(
            { address ->
                database.messageEditDao().getContactEditsForTargets(targetTxIds.take(900), address)
                    // none under K's own rows (iOS 7d3fc478, audit 2026-12-07-4 M1)
                    .map { rows -> withoutLocalRowTargets(rows, address) { it.targetTxId } }
                    .combine(com.kachat.app.services.OutgoingEdits.shared.state) { rows, going ->
                        rows.mapNotNull { com.kachat.app.services.OutgoingEdits.asRead(it, going) }.associate { it.targetTxId to it.text }
                    }
            },
            emptyMap(),
        )
    }

    /** The local user's own edit is about to go: what the message reads now is kept, to go back to if it never leaves. */
    suspend fun beginOwnEdit(targetTxId: String, time: Long) {
        val outgoing = com.kachat.app.services.OutgoingEdits.shared
        val stored = database.messageEditDao().getEdit(targetTxId, walletManager.getAddress())
        outgoing.begin(targetTxId, time, stored?.let { com.kachat.app.services.OutgoingEdits.asRead(it, outgoing.state.value) })
    }

    /** It never left: the message goes back to what it read, and [text] waits for Retry (iOS 5.7, audit 2026-12-31 M1). */
    suspend fun ownEditNeverLeft(targetTxId: String, text: String, time: Long, owner: String) {
        val before = com.kachat.app.services.OutgoingEdits.shared.neverLeft(targetTxId, text, time) ?: return
        database.messageEditDao().restoreEdit(targetTxId, owner, time, before.edit)
    }

    /** The local user's own edit, applied at once (pending) and updated with its outcome — the
     *  sibling of [upsertReaction]'s optimistic path. */
    suspend fun upsertOwnEdit(
        targetTxId: String,
        contactId: String,
        text: String,
        editTxId: String?,
        blockTimestamp: Long,
        deliveryStatus: String
    ) {
        val myAddress = walletManager.getAddress()
        val edit = com.kachat.app.models.MessageEditEntity(
            targetTxId = targetTxId,
            walletAddress = myAddress,
            editorAddress = myAddress,
            text = com.kachat.app.util.MessageEdit.clip(text),
            editTxId = editTxId,
            blockTimestamp = blockTimestamp,
            contactId = contactId,
            deliveryStatus = deliveryStatus
        )
        database.messageEditDao().upsertEdit(edit)
        if (deliveryStatus != "pending") com.kachat.app.services.OutgoingEdits.shared.went(edit, blockTimestamp)
    }

    /**
     * An edit envelope that arrived as a message (the contact's, or our own echoed back). It
     * counts only if the editor sent the message it names: the contact may edit the contact's
     * messages, this wallet its own — never the other way round, and never someone else's: a
     * transaction id is public, so naming a message proves nothing about who sent it (iOS
     * bfe9f022). Newest by block time wins, except that the local user's own in-flight edit is
     * always replaced by its own outcome.
     */
    suspend fun applyIncomingEdit(
        edit: com.kachat.app.util.MessageEditContent,
        editorIsMe: Boolean,
        contactId: String,
        editTxId: String,
        blockTime: Long,
        walletAddress: String? = null
    ) {
        val myAddress = walletAddress ?: walletManager.getAddress()
        // K's own rows (gift requests, gift and invite notes) are this phone's words, never the sender's: an edit naming
        // one would rewrite a gift note's amount or put a link in it (iOS 7d3fc478, audit 2026-12-07-4 M1)
        if (isLocalRow(edit.targetTxId, myAddress)) return
        val target = database.messageDao().getById(edit.targetTxId, myAddress) ?: return
        if ((target.direction == "sent") != editorIsMe) return
        if (!editorIsMe && !target.contactId.equals(contactId, ignoreCase = true)) return
        if (!com.kachat.app.util.MessageEdit.isEditable(target.plaintextBody)) return
        val existing = database.messageEditDao().getEdit(edit.targetTxId, myAddress)
        if (existing != null && existing.deliveryStatus == "sent" &&
            existing.blockTimestamp > blockTime && existing.editTxId != editTxId) return
        // This very edit, applied already (audit 2026-11-25 S11): the rewind window serves it again
        // on every fetch, and each write re-ran the edits queries of the thread and the chat list.
        val text = com.kachat.app.util.MessageEdit.clip(edit.text)
        if (existing != null && existing.editTxId == editTxId && existing.deliveryStatus == "sent" &&
            existing.text == text && existing.blockTimestamp == blockTime
        ) return
        database.messageEditDao().upsertEdit(
            com.kachat.app.models.MessageEditEntity(
                targetTxId = edit.targetTxId,
                walletAddress = myAddress,
                editorAddress = if (editorIsMe) myAddress else contactId,
                text = text,
                editTxId = editTxId,
                blockTimestamp = blockTime,
                contactId = contactId,
                deliveryStatus = "sent"
            )
        )
    }

    /** Chats re-fetched + how many received messages exist for the scope once the resync lands — the success summary of a wipe-and-resync. */
    data class IncomingResyncResult(val chatCount: Int, val messageCount: Int)

    /**
     * The account this destructive flow was started for must still be the active one — a
     * mid-flow account switch would otherwise wipe/decrypt with the NEW account's keys while
     * writing rows pinned to the old address. Thrown as a plain failure the caller surfaces.
     */
    private fun ensureStillActive(address: String) {
        val current = try { walletManager.getAddress() } catch (e: Exception) { null }
        if (current != address) {
            throw IllegalStateException(appContext.getString(com.kachat.app.R.string.the_active_account_changed_switch_back_to))
        }
    }

    /**
     * Wipe half of "Wipe and re-sync incoming messages" — deletes received messages for
     * [address] (sent messages, contacts, and the wallet itself are untouched) and resets the
     * sync cursors so [resyncIncomingMessages] re-fetches full history instead of picking up
     * where the now-deleted local cache left off. Matches iOS's `wipeIncomingMessagesAndResync`.
     *
     * [contactIds] scopes it: null wipes every 1:1 conversation and resets every cursor
     * (the payment-history scan, handshake block_time cursor, and every per-contact-per-alias
     * message cursor — see [MessageSyncCursorEntity]); a list wipes only those conversations'
     * received messages and resets only their per-contact cursors. The handshake cursor is
     * wallet-global (no per-contact variant exists), so a scoped wipe rewinds it too — the
     * re-scan is purely additive for unselected chats because their handshake rows still exist
     * and every insert is txId-deduped. The re-sync reads the whole payment history either way
     * (iOS `wipeAndResyncIncomingMessages` phase 3, from the retention cutoff), which is just as
     * additive for unselected chats.
     */
    suspend fun wipeIncomingMessages(address: String, contactIds: List<String>?) {
        ensureStillActive(address)
        requireIndexerAnswers(address)
        resyncRunning = true
        // everything is read again, edits and reactions too (iOS 1c54aa68, audit 2026-12-10 H2)
        handledSideTxIds.clear()
        // K's own rows (gift request cards, gift and invite notes) come from nowhere else: nothing would file them again, so
        // they're written back after the wipe (iOS 7d3fc478, audit 2026-12-07-2 M3)
        val ownRows = com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, address).toList()
            .chunked(500).flatMap { database.messageDao().receivedWithIds(address, it) }
            .filter { contactIds == null || it.contactId in contactIds }
        // still this account after that read, before anything is cleared (iOS 7d3fc478, audit 2026-12-07-4 L13; the rows
        // written back carry their own account, so the write-back stays right whoever is signed in by then)
        ensureStillActive(address)
        // owed until each is read from its start, whatever fails or closes K from here on (audit 2027-01-02 M5)
        val wiped = syncableContacts(address).map { it.id }.filter { contactIds == null || it in contactIds }
        changeResyncOwed(address) { it + wiped }
        try {
            wipeIncomingOnly(address, contactIds)
        } finally {
            if (ownRows.isNotEmpty()) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                database.messageDao().insertAll(ownRows)
            }
        }
    }

    /** Nothing is deleted before the indexer answers itself: with it down the chain answers, which can't bring a long chat
     *  back (iOS e0b9b90f, audit 2027-01-02 M5). */
    private suspend fun requireIndexerAnswers(address: String) {
        val api = networkService.indexerApi.value
        fun isDown() = com.kachat.app.services.IndexerHealth.isDown.value
        val answers = api != null && !isDown() && try {
            api.getHandshakesByReceiver(address, blockTime = System.currentTimeMillis())
            !isDown()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!answers) throw IllegalStateException(appContext.getString(com.kachat.app.R.string.chats46_resync_indexer_unavailable))
        ensureStillActive(address)
    }

    /** The wipe and re-sync is over, finished or not. */
    fun endResync() { resyncRunning = false }

    private suspend fun wipeIncomingOnly(address: String, contactIds: List<String>?) {
        // the payments go too: owed from now until they're read whole, whatever fails or closes K before (iOS 38e3570e,
        // audit 2026-12-28)
        paymentHistoryReads.forget()
        if (contactIds == null || contactIds.isNotEmpty()) settingsRepository.setPaymentHistoryScanned(address, false)
        if (contactIds == null) {
            database.messageDao().deleteReceivedForWallet(address)
            database.messageDao().deleteSyncCursorsForWallet(address)
            unreadReactions.readChats(address)
        } else {
            if (contactIds.isEmpty()) return
            database.messageDao().deleteReceivedForContacts(address, contactIds)
            contactIds.forEach { unreadReactions.read(address, com.kachat.app.services.UnreadReactions.Place.chat(it)) }
            database.messageDao().deleteSyncCursorsForContacts(address, contactIds)
        }
        settingsRepository.setHandshakeSyncCursor(address, 0L)
    }

    /**
     * Re-fetch half of "Wipe and re-sync incoming messages" — the same passes as [syncMessages]
     * (handshakes in/out, contextual messages, payments) but pinned to the [address] the flow
     * started with, scoped to [contactIds] (null = all), and reporting per-chat progress for
     * the blocking modal. Aborts (throws) if the active account changes mid-flow — every write
     * so far is pinned to [address] and the poll loop finishes the job when that account is
     * active again, so stopping is always safe.
     */
    suspend fun resyncIncomingMessages(
        address: String,
        contactIds: List<String>?,
        onChatProgress: suspend (done: Int, total: Int) -> Unit
    ): IncomingResyncResult {
        ensureStillActive(address)
        // shown on the re-sync sheet, so in the app's language (iOS 46bde0ad `notConfigured`,
        // audit 2026-12-01-2 M9)
        val api = networkService.indexerApi.value
            ?: throw IllegalStateException(appContext.getString(com.kachat.app.R.string.chats46_resync_indexer_unavailable))
        loadLiveBaseline(address)

        syncHandshakes(address, api)
        syncOutgoingHandshakes(address, api)
        val chatCount = syncContextualMessages(
            address, api,
            onlyContactIds = contactIds?.toSet(),
            reading = HistoryRead(fromStart = true) { id, whole -> if (whole) changeResyncOwed(address) { it - id } },
        ) { done, total ->
            ensureStillActive(address)
            onChatProgress(done, total)
        }
        ensureStillActive(address)
        // and whoever wrote first in the last month (iOS e0b9b90f)
        syncInbox(address, api, lookingBack = 30 * LookBack.DAY_MS)
        ensureStillActive(address)
        // The whole payment history, back to the retention cutoff (iOS wipeAndResyncIncomingMessages
        // phase 3, `fetchIncomingPayments(blockTime: historyStart)`): the wiped payment bubbles are
        // incoming messages too.
        val paymentsComplete = networkService.kaspaRestApi.value?.let { syncPayments(address, it, fullHistory = true) } ?: true
        // the rest were wiped: they're read as the server allows, and the sheet says so (iOS 38e3570e, audit 2026-12-28 M1)
        if (!paymentsComplete) {
            ensureStillActive(address)
            paymentRetryAt[address] = System.currentTimeMillis() + PAYMENT_RETRY_MS
            throw IllegalStateException(appContext.getString(com.kachat.app.R.string.s561_resync_payments_failed))
        }

        val messageCount = if (contactIds == null) {
            database.messageDao().countReceivedForWallet(address)
        } else {
            database.messageDao().countReceivedForContacts(address, contactIds)
        }
        return IncomingResyncResult(chatCount = chatCount, messageCount = messageCount)
    }

    /** Erases [address]'s unsent drafts - Log Out (iOS 83806b3d: drafts are per account and
     *  cleared on Log Out and Delete Account). Delete Account clears them in
     *  [wipeAllLocalDataForAddress]. */
    fun discardDrafts(address: String) = draftStore.discardDrafts(address)

    /** Edits under way end: what was typed before each is its chat's draft again. */
    fun endEdits() = draftStore.endEdits()

    /** Deletes every local message and contact for [address] — used when wiping an account entirely. Does not touch the wallet's keys (see WalletManager.deleteAccount) or any cloud backup. */
    suspend fun wipeAllLocalDataForAddress(address: String) {
        // Its drafts are its own store (iOS 83806b3d, per-account drafts), gone with it.
        draftStore.discardDrafts(address)
        database.messageDao().deleteAllForWallet(address)
        database.reactionDao().deleteAllForWallet(address)
        database.messageEditDao().deleteAllForWallet(address)
        database.messageDao().deleteSyncCursorsForWallet(address)
        database.contactDao().deleteAllForWallet(address)
        database.contactDao().deleteTombstonesForWallet(address)
        // Groups too. They are keyed by walletAddress like everything above, and leaving them
        // meant a deleted account's group threads and their messages stayed on the device and
        // came back the moment that account was re-imported (iOS 78152d3).
        database.groupDao().deleteAllGroupMessagesForWallet(address)
        database.groupDao().deleteAllGroupsForWallet(address)
        // The DataStore sync cursors MUST reset with the data: they survived account deletion,
        // so re-importing an account previously held on this device resumed the handshake scan
        // at the old cursor — ZERO historical handshakes came back and no contacts were
        // recreated ("the account doesn't sync anymore"). The live baseline resets too so the
        // re-import runs as a silent read backfill, not a notification storm.
        settingsRepository.setPaymentHistoryScanned(address, false)
        settingsRepository.setHandshakeSyncCursor(address, 0L)
        settingsRepository.setHandshakeOutSyncCursor(address, 0L)
        settingsRepository.clearLiveNotificationBaseline(address)
        liveBaselines.forget(address)
        // Everything else this device keeps per account (iOS bfe9f022, Delete Account removes all
        // local data): Message Requests, learned aliases, pushes not stored yet, notice bubbles,
        // when photos unlock, contact notes, pins and held payments.
        chatRequestStore.removeAllData(address)
        peerAliasStore.removeAllData(address)
        pushedMessageQueue.removeAllData(address)
        noticeBubbleStore.removeAllData(address)
        com.kachat.app.services.LostPaymentTries.removeAllData(appContext, address)
        photoUnlockStore.removeAllData(address)
        // Notices owed for its spending-address payments, memos included (audit A1).
        com.kachat.app.services.ChatPaymentSender.OwedSpendingNotices.removeAllData(appContext, address)
        // The messages deleted on this device, 1:1 and group (iOS d7c56280 DeletedMessageLog.forget).
        kotlinx.coroutines.withContext(Dispatchers.IO) { com.kachat.app.services.DeletedMessageLog.forget(appContext, address) }
        contactNotesLazy.get().removeAllData(address)
        settingsRepository.removeWalletData(address)
        forgetAliasDeepReads(address)
        lookBackPrefs.edit().remove(lookedBackKey(address)).remove(resyncOwedKey(address)).apply()
        lookedBack = null
        deletedSendersAskedAt.clear()
        inboxRowsSeen.clear()
        // What this process remembers of it too: a re-import in this same run reads it all again.
        ownSendsHandled.clear()
        handledSideTxIds.clear()
        seenPaymentTxIds.clear()
        setPaymentCatchUpSince(address, null)
        paymentRetryAt.remove(address)
        paymentHistoryReads.forget()
        noticeChains.clear()
        selfConversationEnsured.remove(address.lowercase())
        provisionalRepairDone.remove(address.lowercase())
    }

    /**
     * See [AppSettingsRepository.liveNotificationBaseline]: anything on-chain older than this
     * is history being backfilled (e.g. right after an account import) — inserted as read and
     * never notified. Until an account's is loaded everything counts as history, so nothing
     * can slip a notification out before it is known. One per account ([LiveBaselines]): a single
     * one let a sync still running across an account switch judge the old account's messages by
     * the new one's, and its past messages came back unread (iOS 345a03c3 `historyFloorMs`).
     */
    private suspend fun loadLiveBaseline(address: String) {
        liveBaselines.set(address, settingsRepository.liveNotificationBaseline(address))
    }

    /**
     * One conversation's new messages, now - run when a 1:1 chat is entered. The poll loop's
     * next tick could be the idle one, so a chat opened from a tapped notification showed its
     * stored history and nothing newer for up to its interval (iOS 360e5d2).
     */
    suspend fun syncConversationNow(contactId: String) {
        val myAddress = try { walletManager.getAddress() } catch (e: Exception) { return }
        val api = networkService.indexerApi.value ?: return
        loadLiveBaseline(myAddress)
        // An opened chat spins from the start, whatever the fetch brings back (iOS
        // fetchNewMessages(forActiveOnly:)).
        setChatFetchState(ChatFetchState.LOADING, contactId)
        try {
            syncContextualMessages(myAddress, api, onlyContactIds = setOf(contactId))
        } finally {
            settleChatFetchState(contactId)
        }
    }

    /** What a chat's row shows about its own fetch (iOS `ChatService.ChatFetchState`). */
    enum class ChatFetchState { LOADING, FAILED }

    private val _chatFetchStates = kotlinx.coroutines.flow.MutableStateFlow<Map<String, ChatFetchState>>(emptyMap())
    val chatFetchStates: kotlinx.coroutines.flow.StateFlow<Map<String, ChatFetchState>> = _chatFetchStates

    /** Fetches running per contact, and the contacts one of them failed for. Guards the state too. */
    private val chatFetchCounts = HashMap<String, Int>()
    private val chatFetchFailed = HashSet<String>()

    /** Another account: none of the last one's marks - a bot's "failed" showed on the next
     *  account (iOS f5def5c8 `ChatFetchStates.reset`, audit 2026-12-05 L15). A fetch still
     *  running settles its own chat when it ends. */
    fun resetChatFetchStates(): Unit = synchronized(chatFetchCounts) {
        chatFetchFailed.clear()
        if (_chatFetchStates.value.isNotEmpty()) _chatFetchStates.value = emptyMap()
    }

    /** Publishes only a real change: every chat list row reads this map. */
    private fun setChatFetchState(state: ChatFetchState?, address: String): Unit = synchronized(chatFetchCounts) {
        val current = _chatFetchStates.value
        if (current[address] != state) {
            _chatFetchStates.value = if (state != null) current + (address to state) else current - address
        }
    }

    private fun beginChatFetch(address: String): Unit = synchronized(chatFetchCounts) {
        val count = (chatFetchCounts[address] ?: 0) + 1
        chatFetchCounts[address] = count
        if (count == 1) chatFetchFailed.remove(address)
    }

    /** Spinner only when there is actual payload work to parse and add (iOS markChatFetchLoading). */
    private fun markChatFetchLoading(address: String): Unit = synchronized(chatFetchCounts) {
        if (address in chatFetchCounts) setChatFetchState(ChatFetchState.LOADING, address)
    }

    /** A cancelled fetch (a switch of account, the app going away) says nothing about the chat. */
    private fun noteChatFetchFailed(address: String, cause: Exception) {
        if (cause is kotlinx.coroutines.CancellationException) return
        synchronized(chatFetchCounts) { chatFetchFailed.add(address) }
    }

    private fun endChatFetch(address: String): Unit = synchronized(chatFetchCounts) {
        val next = (chatFetchCounts[address] ?: 1) - 1
        if (next <= 0) {
            chatFetchCounts.remove(address)
            settleChatFetchState(address)
        } else {
            chatFetchCounts[address] = next
        }
    }

    /** The outcome, unless another fetch of this chat is still running and will settle it. */
    private fun settleChatFetchState(address: String): Unit = synchronized(chatFetchCounts) {
        if (address !in chatFetchCounts) {
            setChatFetchState(if (address in chatFetchFailed) ChatFetchState.FAILED else null, address)
        }
    }

    /** A deleted chat leaves no fetch state behind (iOS removeConversation). */
    private fun clearChatFetchState(address: String): Unit = synchronized(chatFetchCounts) {
        chatFetchCounts.remove(address)
        chatFetchFailed.remove(address)
        setChatFetchState(null, address)
    }

    /**
     * Chats of the other network already filed under this account are removed, messages and all
     * (iOS dropOtherNetworkConversations / ContactsManager load filter, df52425).
     */
    suspend fun dropOtherNetworkChats(myAddress: String) {
        val all = database.contactDao().getContacts(myAddress).first()
        for (contact in all) {
            if (com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(contact.id)) continue
            database.messageDao().deleteAllForContact(contact.id, myAddress)
            database.reactionDao().deleteAllForContact(contact.id, myAddress)
            database.messageEditDao().deleteAllForContact(contact.id, myAddress)
            database.messageDao().deleteSyncCursorsForContact(contact.id, myAddress)
            database.contactDao().deleteContact(contact.id, myAddress)
        }
    }

    /**
     * Your chat with yourself - notes to self, and where messages from unknown senders land -
     * exists for every account from the start and cannot be deleted (iOS ef4f183): created here
     * if missing, before any sync has anything to show, and any earlier deletion of it is undone.
     * The chat list pins it first.
     *
     * Your chat with yourself exists for every account and cannot be deleted: any earlier
     * deletion of it is lifted - kept as its history floor, as iOS `ensureSelfConversation`
     * does through `clearDeletionTombstone` (4b00a5f) - and the contact is created if missing.
     */
    suspend fun ensureSelfConversation(myAddress: String? = runCatching { walletManager.getAddress() }.getOrNull()) {
        val address = myAddress?.takeIf { it.isNotEmpty() } ?: return
        database.contactDao().liftDeletedContact(address, address)
        if (database.contactDao().getContact(address, address) != null) return
        database.contactDao().insert(ContactEntity(id = address, walletAddress = address, alias = null, knsName = null, publicKeyHex = null))
    }

    /**
     * Real receive pipeline: fetches incoming handshakes (creating pending
     * conversations) and contextual messages from already-active contacts,
     * decrypting both with the same KasiaCipher/MessageProtocol code already
     * built for sending — no separate crypto path for receiving.
     *
     * A full sync (pull-to-refresh, the post-wizard initial sync, the indexer-outage catch-up):
     * every chat, unthrottled. Serialized with the poll loop's passes (audit 2026-11-25 S12): two
     * runs side by side decrypted and filed the same messages twice. A pass that finds a full
     * sync running is skipped; a full sync waits for the pass in flight.
     */
    suspend fun syncMessages() {
        syncMutex.withLock {
            fullSyncEpoch = signInEpoch.value
            try {
                runSync(pass = null)
            } finally {
                fullSyncEpoch = -1
            }
        }
    }

    /** Where the sweep's rotating slice resumes ([ChatPollSchedule.window]). */
    @Volatile
    private var sweepRotation = 0

    /** Accounts whose self-chat [ensureSelfConversation] has made sure of, this process (S15). */
    private val selfConversationEnsured = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Accounts the stuck-send repair has run for this process, and when it is due again after a
     *  send failed ([repairStuckProvisionalMessages], audit S5). */
    private val provisionalRepairDone = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile
    private var provisionalRepairDueAt = Long.MAX_VALUE

    /** [pass] is a poll-loop pass ([PollPass]); null is a full sync. False when it did not get to
     *  its end for the account it started under: nothing to read from, or the account was left,
     *  which is checked after every phase (iOS 345a03c3, audit 2026-12-03 M16). */
    private suspend fun runSync(pass: PollPass?): Boolean {
        val epoch = signInEpoch.first { it > 0 }
        // Every other caller (pull-to-refresh, the sync worker, push handling) is held too - the
        // wizard is exclusive. The post-wizard initial sync releases the gate before running.
        // Signed out: the account stays on the device for signing back in, but nothing is fetched
        // or announced for it until then (iOS logout stops the sync; bfe9f022).
        if (walletManager.isLoggedOut) return false
        // A wallet-only account has no chats: nothing is read or filed (iOS 8004db51 `fetchNewMessages`, the sweep).
        // Done, not skipped, so the loop doesn't ask again every few seconds.
        if (com.kachat.app.services.WalletOnly.isOn) return true
        val myAddress = try { walletManager.getAddress() } catch (e: Exception) { return false }
        fun isStillWanted() = signInEpoch.value == epoch && !walletManager.isLoggedOut && isActiveWalletAddress(myAddress)
        val full = pass == null
        // A sweep of any kind, as opposed to the open chat's tick.
        val sweeping = pass != PollPass.OPEN_CHAT
        // Before the indexer gate on purpose: healing stuck send-placeholders needs no network.
        // Once per account per process, and again a while after a send failed (audit S5): its
        // query walks every message of the wallet, and it used to run on every 2 s tick.
        val now = System.currentTimeMillis()
        if (provisionalRepairDone.add(myAddress.lowercase()) || now >= provisionalRepairDueAt) {
            provisionalRepairDueAt = Long.MAX_VALUE
            repairStuckProvisionalMessages(myAddress)
        }
        // this account's quantum-safe key record, once; not waited for. With no indexer too (testnet): whether one is
        // already there is read from the chain then (iOS `fetchNewMessages`)
        if (sweeping && com.kachat.app.services.quantumsafe.QuantumSafe.sends) {
            quantumSafeKeysLazy.get().publishIfNeededInBackground()
            scope.launch { runCatching { quantumSafeKeysLazy.get().checkSetups(myAddress) } }
        }
        val api = networkService.indexerApi.value ?: return false
        // Any phase below that fails to read the indexer bumps this (see [noteIndexerError]).
        val indexerErrorsBefore = indexerErrorCount.get()
        loadLiveBaseline(myAddress)

        // Once per account per process (audit S15): it is a write transaction every time.
        if (full || selfConversationEnsured.add(myAddress.lowercase())) ensureSelfConversation(myAddress)
        if (full) dropOtherNetworkChats(myAddress)
        // quantum-safe messages an older K read past, once per account: this read starts from before them
        if (full || pass == PollPass.CATCH_UP) rewindForQuantumSafeCatchUp(myAddress)
        if (!isStillWanted()) return false

        // Handshakes and the inbox once per sweep, not on the open chat's tick (audit S1).
        if (sweeping) syncHandshakes(myAddress, api)
        if (!isStillWanted()) return false
        // Outgoing handshakes are a bootstrap read (iOS fetchHandshakesOnly): full syncs and the
        // catch-up sweep at start and on return only.
        if (full || pass == PollPass.CATCH_UP) syncOutgoingHandshakes(myAddress, api)
        if (!isStillWanted()) return false
        // People writing to us for the first time, without a handshake (Message Requests) - its
        // own cursor, its own phase.
        if (sweeping) syncInbox(myAddress, api)
        if (!isStillWanted()) return false
        // somebody whose chat was deleted may have written since (iOS e0b9b90f)
        if (sweeping && pass != PollPass.BACKGROUND) lookForDeletedSenders()
        if (!isStillWanted()) return false
        // Messages a push told us about that are not stored yet (iOS 60c9fd0).
        ingestPushedMessages(myAddress, api)
        if (!isStillWanted()) return false
        // Saved-handshake notes: re-create chats that never had a handshake after a fresh
        // import, and write the notes still missing (iOS fe45704). Full syncs only.
        if (full) contactNotesLazy.get().syncNotesInBackground()
        syncContextualMessages(myAddress, api, pollPass = pass)
        if (!isStillWanted()) return false
        // Payments once per sweep on the poll path, with a small page: the endpoint is
        // full-transactions (inputs + outputs + payloads resolved server-side — by far the
        // heaviest GET in the cycle) and has no cursor.
        // A payment that may have been missed (the poll paused in the background, a sender not
        // resolved yet - [paymentCatchUpSince]) is fetched now, back to when the gap opened,
        // even on the open chat's tick (iOS 20155aa).
        // One the server cut short is read on once its allowance has had time to fill up, or by the next full fetch
        // (iOS 38e3570e `owePayments`, audit 2026-12-28 M1).
        readPayments(myAddress, full = full, catchUp = pass == PollPass.CATCH_UP, sweeping = sweeping)
        // A full fetch read every chat: a full sync, or the catch-up sweep over the most recent
        // chats. Only one in which every phase read the indexer, for the account it started
        // under, settles last run's sends (iOS: `syncSucceeded && isFullFetch`).
        val fullFetch = full || pass == PollPass.CATCH_UP
        if (!isStillWanted()) return false
        if (fullFetch && indexerErrorCount.get() == indexerErrorsBefore) {
            // nor while one sent waits for the network: its row would say Failed, and be paid again by hand (iOS 5.7)
            if (settingsRepository.heldPayments(heldSentKey(myAddress)).isEmpty()) failPendingSendsFromBeforeThisRun(myAddress)
        }
        // Every chat read to its end from the rewound places, however many passes it took: one with more than a read's pages, or
        // past the catch-up's 40, keeps the rest waiting, or its key was never looked for (iOS 02665da9, audit 2027-01-01).
        if (sweeping && pass != PollPass.BACKGROUND && QuantumSafeCatchUp.isReadingChats(myAddress) &&
            indexerErrorCount.get() == indexerErrorsBefore && canReadQuantumSafe(myAddress) &&
            syncableContacts(myAddress).all { QuantumSafeCatchUp.hasReadChat(myAddress, it.id) }
        ) QuantumSafeCatchUp.noteDone(myAddress, QuantumSafeCatchUp.Part.CHATS)
        if (fullFetch) {
            // chats whose key came in while they couldn't be read again
            for (peer in QuantumSafeCatchUp.owedRereads(myAddress)) refetchAfterQuantumSafeKey(peer, myAddress)
            // the memos, now that the chats' keys were read; beside the sync, one request at a time
            if (QuantumSafeCatchUp.isDue(myAddress, QuantumSafeCatchUp.Part.PAYMENT_MEMOS) &&
                !QuantumSafeCatchUp.isDue(myAddress, QuantumSafeCatchUp.Part.CHATS) && paymentMemoRecheckRunning.compareAndSet(false, true)
            ) scope.launch {
                try {
                    if (recheckPaymentMemos(myAddress, QuantumSafeCatchUp.BEGAN_MS)) QuantumSafeCatchUp.noteDone(myAddress, QuantumSafeCatchUp.Part.PAYMENT_MEMOS)
                } finally {
                    paymentMemoRecheckRunning.set(false)
                }
            }
        }
        // After this launch's first sync: old chats whose first messages are no longer stored
        // stay ordinary chats (iOS 60c9fd0).
        if (grandfatheredWallets.add(myAddress.lowercase())) grandfatherPreexistingChats(myAddress)
        return true
    }

    /** A sync's payment read, and what's owed between syncs ([readOwedPayments]). Under [syncMutex]. */
    private suspend fun readPayments(myAddress: String, full: Boolean, catchUp: Boolean, sweeping: Boolean) {
        val owedAgainAt = paymentRetryAt[myAddress]
        val retryDue = owedAgainAt != null && System.currentTimeMillis() >= owedAgainAt
        val catchUpSince = paymentCatchUpSince(myAddress).takeIf { owedAgainAt == null || retryDue || full || catchUp }
        if (!sweeping && catchUpSince == null && !retryDue) return
        val restApi = networkService.kaspaRestApi.value ?: return
        paymentRetryAt.remove(myAddress)
        paymentCatchUpAsked.remove(myAddress)
        val caughtUp = syncPayments(
            myAddress, restApi,
            limit = if (!full && catchUpSince == null) PAYMENT_POLL_LIMIT else 50,
            since = catchUpSince,
            // The one-time whole-history read ([syncPayments]) belongs to a full sync -
            // the post-import initial sync, launch, pull-to-refresh - never to the
            // poll, which would otherwise retry a failing 200-page read every sweep.
            allowHistoryScan = full || retryDue
        )
        when {
            // what was asked for while it was read is still owed
            caughtUp && catchUpSince != null -> setPaymentCatchUpSince(myAddress, paymentCatchUpAsked[myAddress])
            !caughtUp && (catchUpSince != null || !settingsRepository.paymentHistoryScanned(myAddress).first()) ->
                paymentRetryAt[myAddress] = System.currentTimeMillis() + PAYMENT_RETRY_MS
            // a poll's own read waits for the one that's owed
            owedAgainAt != null && !retryDue -> paymentRetryAt[myAddress] = owedAgainAt
        }
    }

    private fun isReadingAccount(address: String): Boolean =
        !walletManager.isLoggedOut && !com.kachat.app.services.WalletOnly.isOn && isActiveWalletAddress(address)

    /** The payments asked for with [requestPaymentCatchUp], now rather than at the next sweep (iOS
     *  `fetchMissedPaymentsIfNeeded`). */
    private suspend fun readOwedPayments(address: String) {
        // not before the signed-in account is known, as every sync
        signInEpoch.first { it > 0 }
        syncMutex.withLock {
            if (!isReadingAccount(address)) return@withLock
            // as every sync does first: what it files is new, not history
            loadLiveBaseline(address)
            readPayments(address, full = false, catchUp = false, sweeping = false)
        }
    }

    /**
     * The Kaspa REST API lists a payment some seconds after it happened, so the read made as K opens (from a tip's own
     * notification, say) can be ahead of it: one more look, 20 seconds on (iOS 12f86a71 `readPaymentsOnceMoreSoon`, owner
     * 2027-01-01: a tip came into Your Address much later).
     */
    private suspend fun readPaymentsOnceMore() {
        val before = walletManager.activeAddressFlow.value
        delay(com.kachat.app.services.PaymentFollow.SECOND_LOOK_MS)
        notificationHelper.appForegroundFlow.first { it }
        // (the account may still have been loading as K opened)
        val address = walletManager.activeAddressFlow.value ?: return
        if ((before != null && !before.equals(address, ignoreCase = true)) || !isReadingAccount(address)) return
        try {
            requestPaymentCatchUp(lookBackMs = com.kachat.app.services.PaymentFollow.MARGIN_MS, address = address)
            readOwedPayments(address)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ChatRepository", "The second look at payments failed", e)
        }
    }

    /**
     * A payment K was told of (a tip's or a payment's push, or the Posts notifications): read until it's in its chat (a tip's
     * is Your Address), so the notice and the chat agree. Each once per run of K, and only while K is in front (iOS 12f86a71
     * `followReceivedTip`, and its retry of a payment push that couldn't be read).
     */
    fun followReceivedPayment(txId: String, atMs: Long = System.currentTimeMillis()) {
        val follow = com.kachat.app.services.PaymentFollow
        val key = follow.key(txId, atMs, System.currentTimeMillis()) ?: return
        val address = walletManager.activeAddressFlow.value ?: return
        if (!isReadingAccount(address) || !lookedForPayments.add("${address.lowercase()}|$key")) return
        scope.launch {
            try {
                if (com.kachat.app.services.DeletedMessageLog.contains(
                        appContext, key, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, address)) return@launch
                for (wait in follow.WAITS_MS) {
                    delay(wait)
                    notificationHelper.appForegroundFlow.first { it }
                    if (!isReadingAccount(address) || database.messageDao().exists(key, address)) return@launch
                    requestPaymentCatchUp(lookBackMs = follow.lookBackMs(atMs, System.currentTimeMillis()), address = address)
                    readOwedPayments(address)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatRepository", "Looking for a payment failed", e)
            }
        }
    }

    private val paymentMemoRecheckRunning = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Wallets [grandfatherPreexistingChats] has run for after a sync, this launch. */
    private val grandfatheredWallets = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Chats that existed before Message Requests arrived stay ordinary chats for good (iOS
     * 60c9fd0 grandfatherPreexistingChats). Decided from the oldest STORED message and recorded
     * as accepted: [isMessageRequest] reads the first message still in the database, so an old
     * chat whose early messages were removed by retention could otherwise turn into a request -
     * leaving the chat list and the push watch list. Runs after the first sync of a launch and
     * before every retention prune.
     */
    private suspend fun grandfatherPreexistingChats(myAddress: String) {
        try {
            val state = chatRequestStore.state(myAddress)
            val me = myAddress.lowercase()
            val preexisting = database.messageDao().getContactMessageStats(myAddress).first()
                .filter { stats ->
                    val address = stats.contactId.lowercase()
                    val first = stats.firstAt
                    address != me && stats.anySent == 0 && first != null && first < state.startedAt &&
                        address !in state.accepted && address !in state.privateChats && address !in state.blocked
                }
                .map { it.contactId }
                .toSet()
                // a gift request or note is never a chat from before Message Requests: a restore files them with their
                // old dates (iOS 7d3fc478, audit 2026-12-07-2 M2)
                .let { all -> all - onlyLocalRowChats(all, myAddress) }
                // K's own rows (requests, gift and invite notes) never make a chat one from before: dated by what came
                // from them (iOS 7d3fc478, audit 2026-12-07-3 M4)
                .let { all ->
                    val local = com.kachat.app.services.covenants.GiftRequestChat.storedIds(appContext, myAddress)
                    if (local.isEmpty()) all
                    else all.filterTo(HashSet()) { id -> earliestNotLocalAt(id, myAddress, local)?.let { it < state.startedAt } == true }
                }
                .mapTo(HashSet()) { it.lowercase() }
            if (preexisting.isEmpty()) return
            // a switch while it read: the next account's accepted set never gets this one's strangers (iOS 7d3fc478, audit
            // 2026-12-07-4 L12)
            if (runCatching { walletManager.getAddress() }.getOrNull()?.equals(myAddress, ignoreCase = true) != true) return
            Log.i("ChatRepository", "${preexisting.size} chat(s) from before Message Requests kept as ordinary chats")
            chatRequestStore.update(myAddress) { it.copy(accepted = it.accepted + preexisting) }
        } catch (e: Exception) {
            Log.w("ChatRepository", "Keeping pre-Message-Requests chats failed", e)
        }
    }

    // MARK: - Pushed 1:1 messages (iOS 60c9fd0)

    private val pushedIngestMutex = kotlinx.coroutines.sync.Mutex()
    /** Per queued tx id: how often its sender was fetched for it, and when last (this launch). */
    private val pushedAttempts = java.util.concurrent.ConcurrentHashMap<String, Pair<Int, Long>>()

    /**
     * A 1:1 push about [txId] from [sender]: always handed to the ingest - not only when the
     * banner could not be previewed - and stored now, in the background. A photo, voice or long
     * message (a payload-less push) otherwise waited for a sync to stumble on it: missing from
     * the chat list until that chat was opened. Queued first, so a process frozen right after
     * the push still stores it on its next sync.
     */
    fun notePushedMessage(txId: String, sender: String) {
        val me = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        if (txId.isBlank() || sender.isBlank() || sender.equals(me, ignoreCase = true)) return
        pushedMessageQueue.add(me, txId, sender)
        scope.launch {
            try {
                ingestPushedMessages(me, networkService.indexerApi.value)
                // The push often comes before the indexer has the message: read again shortly, not only at
                // the next sweep (up to a minute away with push on), so the chat and its row show it on their
                // own instead of after a pull (iOS PushNotificationManager `scheduleRetryFetchIfActive`, 5 / 15
                // / 30 s; owner 2026-12-08).
                for (wait in PUSHED_FOLLOW_UP_MS) {
                    delay(wait)
                    if (pushedMessageQueue.entries(me).none { it.txId == txId }) break
                    ingestPushedMessages(me, networkService.indexerApi.value, followUp = true)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatRepository", "Storing a pushed message failed", e)
            }
        }
    }

    /**
     * Stores the queued pushed messages: each sender's conversation is fetched the normal way
     * (sender + alias) until the tx is in the database. A sender with no chat yet is looked up in
     * the inbox (Message Requests); if that does not bring them in, they get a chat anyway - a
     * pending one, so it lands in Message Requests - once the message is confirmed to be for us.
     * That contact row is their routing state: every sync and sweep covers them from then on
     * (iOS 60c9fd0 gives anyone first seen through a push routing state on their first message).
     * An entry not stored after a few spaced tries (an edit, reaction or pool envelope never
     * becomes a row of its own) or a day is dropped; the regular sync keeps covering the chat.
     */
    suspend fun ingestPushedMessages(
        myAddress: String = runCatching { walletManager.getAddress() }.getOrDefault(""),
        api: KasiaIndexerApi? = networkService.indexerApi.value,
        /** A push's own follow-up read ([PUSHED_FOLLOW_UP_MS]): not held back by the sweep's spacing. */
        followUp: Boolean = false,
    ) {
        if (myAddress.isEmpty() || api == null) return
        if (pushedMessageQueue.entries(myAddress).isEmpty()) return
        if (!pushedIngestMutex.tryLock()) return
        try {
            // Queued under another account than the one now signed in: it waits in that account's
            // queue for its next sign-in (the baseline below is process-wide, the active account's).
            val active = runCatching { walletManager.getAddress() }.getOrNull()
            if (active == null || !active.equals(myAddress, ignoreCase = true)) return
            // A process FCM started in the background never ran the poll loop's sync, so the
            // baseline was still "unknown" (Long.MAX_VALUE) and every pushed message was filed as
            // read backfill: no unread badge (audit C2). Load it as every sync entry point does.
            loadLiveBaseline(myAddress)
            val now = System.currentTimeMillis()
            val pending = pushedMessageQueue.entries(myAddress)
            val done = mutableSetOf<String>()
            for ((_, entries) in pending.groupBy { it.sender.lowercase() }) {
                // Every fetch below suspends: an account switch meanwhile stops the pass, and
                // what's left stays queued for this account, never fetched while another is
                // signed in (iOS 46bde0ad, audit 2026-12-01-3 N7).
                val stillActive = runCatching { walletManager.getAddress() }.getOrNull()
                if (walletManager.isLoggedOut || stillActive == null || !stillActive.equals(myAddress, ignoreCase = true)) break
                val sender = entries.first().sender
                val open = entries.filter { entry ->
                    when {
                        database.messageDao().exists(entry.txId, myAddress) -> false
                        now - entry.queuedAt > com.kachat.app.services.PushedMessageQueue.MAX_AGE_MS -> false
                        (pushedAttempts[entry.txId]?.first ?: 0) >= PUSHED_MAX_ATTEMPTS -> false
                        else -> true
                    }
                }
                done += entries.filterNot { it in open }.map { it.txId }
                if (open.isEmpty()) continue
                // Spaced tries: a sender fetched moments ago is left for the next pass.
                if (!followUp && open.all { now - (pushedAttempts[it.txId]?.second ?: 0L) < PUSHED_RETRY_SPACING_MS }) continue
                if (sender.equals(myAddress, ignoreCase = true) || chatRequestStore.isBlocked(sender) ||
                    !KaspaAddress.isValid(sender) || !com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(sender)
                ) {
                    done += open.map { it.txId }
                    continue
                }
                // A deleted bot's messages are dropped until it's added back (iOS 1e5ef6ca).
                if (com.kachat.app.models.KaChatBot.isBot(sender) && hasDeletionTombstone(sender)) {
                    done += open.map { it.txId }
                    continue
                }
                if (database.contactDao().getContact(sender, myAddress) == null) {
                    // First contact: the inbox brings in a tagged first message with its history.
                    syncInbox(myAddress, api)
                }
                if (database.contactDao().getContact(sender, myAddress) == null) {
                    // Not in the inbox (yet): a chat for them anyway, once a queued message is
                    // confirmed to open with our key - so the sync below, and every sync after
                    // it, looks for their messages.
                    val forUs = open.any { decryptChainMessage(it.txId, sender) != null }
                    if (!forUs) {
                        open.forEach { pushedAttempts.merge(it.txId, 1 to now) { old, _ -> (old.first + 1) to now } }
                        continue
                    }
                    if (database.contactDao().getContact(sender, myAddress) == null) {
                        val senderPubKeyHex = runCatching {
                            KaspaAddress.decode(sender).second.joinToString("") { "%02x".format(it) }
                        }.getOrNull()
                        database.contactDao().insert(
                            ContactEntity(
                                id = sender, walletAddress = myAddress, alias = null, knsName = null,
                                publicKeyHex = senderPubKeyHex,
                                // Not accepted yet: a Message Request, out of the push watch list.
                                conversationStatus = "pending",
                            )
                        )
                    }
                }
                open.forEach { pushedAttempts.merge(it.txId, 1 to now) { old, _ -> (old.first + 1) to now } }
                // Something new from someone whose chat was deleted makes it a chat again, or the sync below skips it
                // (iOS 03fbc59c, audit 2026-12-26 M2).
                if (hasDeletionTombstone(sender) && open.any { bringsBackDeletedChat(it.txId, sender, myAddress) }) {
                    liftDeletion(sender, myAddress)
                }
                syncContextualMessages(myAddress, api, onlyContactIds = setOf(sender))
                done += open.filter { database.messageDao().exists(it.txId, myAddress) }.map { it.txId }
            }
            pushedMessageQueue.remove(myAddress, done)
            done.forEach { pushedAttempts.remove(it) }
        } finally {
            pushedIngestMutex.unlock()
        }
    }

    /** Whether the pushed [txId] is a message for us, sent since [sender]'s chat was deleted: an edit or a reaction makes no
     *  chat, and one with no time yet waits for the next try. */
    private suspend fun bringsBackDeletedChat(txId: String, sender: String, myAddress: String): Boolean {
        val deleted = database.contactDao().getDeletedContact(sender, myAddress) ?: return false
        val blockTime = runCatching { networkService.kaspaRestApi.value?.getTransactionPayload(txId)?.blockTime }
            .onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .getOrNull() ?: return false
        if (isTombstoned(deleted, txId, blockTime)) return false
        val text = decryptChainMessage(txId, sender) ?: return false
        return com.kachat.app.util.MessageEdit.parseOrNull(text) == null && MessageReaction.parseOrNull(text) == null
    }

    /**
     * Payments may have been missed from this block time (ms) on (iOS 20155aa
     * `paymentCatchUpSince`): the next sync fetches them - right away, past the poll path's
     * slower cadence and small page, back to this time - and clears it once caught up. Set by
     * [requestPaymentCatchUp]; null = nothing missed.
     */
    private val paymentCatchUpPrefs by lazy { appContext.getSharedPreferences(PAYMENT_CATCH_UP_PREFS, android.content.Context.MODE_PRIVATE) }

    private fun paymentCatchUpSince(address: String): Long? =
        paymentCatchUpPrefs.getLong(address.lowercase(), -1L).takeIf { it >= 0L }

    private fun setPaymentCatchUpSince(address: String, since: Long?): Unit = synchronized(paymentCatchUpAsked) {
        paymentCatchUpPrefs.edit().apply { if (since == null) remove(address.lowercase()) else putLong(address.lowercase(), since) }.apply()
    }

    /** The earliest catch-up asked for since an account's last payment read began: it outlives that read. */
    private val paymentCatchUpAsked = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** When a payment read the server cut short goes on, by account, while K runs. */
    private val paymentRetryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val paymentHistoryReads = PaymentHistoryReads<TransactionResponse>(
        idOf = { it.transactionId.lowercase() }, timeOf = { it.blockTime },
        pageSize = PAYMENT_HISTORY_PAGE_SIZE, maxTransactions = PAYMENT_HISTORY_MAX_TRANSACTIONS,
    )

    /** Payments whose unresolved sender already asked for a catch-up ([syncPayments]). */
    private val unresolvedPaymentCatchUps = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Payments may have been missed: the next sync fetches them from [lookBackMs] ago (the
     *  earliest such moment wins). */
    private fun requestPaymentCatchUp(lookBackMs: Long, address: String? = walletManager.activeAddressFlow.value) {
        if (address == null) return
        val since = (System.currentTimeMillis() - lookBackMs).coerceAtLeast(0L)
        synchronized(paymentCatchUpAsked) {
            setPaymentCatchUpSince(address, minOf(paymentCatchUpSince(address) ?: since, since))
            paymentCatchUpAsked[address] = minOf(paymentCatchUpAsked[address] ?: since, since)
        }
    }

    /**
     * Payment tx ids already fetched and handled this process — cheap early diff so the
     * cursorless payments endpoint's repeated window doesn't re-run the DB-exists check and
     * payload decode for the same transactions on every poll. Keys include the wallet so an
     * account switch can't cross-match. Bounded: cleared when it grows past a few thousand
     * (worst case is one round of re-checks through the DB path, which is what happened on
     * every cycle before this set existed).
     */
    private val seenPaymentTxIds = java.util.Collections.synchronizedSet(HashSet<String>())
    private val contractPaymentsPurged = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * Restore-parity pass (matches iOS): handshakes YOU sent — requests you initiated AND your
     * acceptances of others' requests. After a fresh import these are the only on-chain proof a
     * conversation was mutual: your acceptance never appears in handshakes/by-receiver, so
     * without this pass every peer-initiated conversation you'd accepted re-surfaced as a
     * stranger request. Creates/promotes the contact to active+handshakeComplete and inserts a
     * "[Handshake sent]" row (the payload is encrypted for the recipient — undecryptable by us).
     */
    private suspend fun syncOutgoingHandshakes(myAddress: String, api: KasiaIndexerApi) {
        val cursor = settingsRepository.handshakeOutSyncCursor(myAddress).first()
        val handshakes = try {
            // Same rewind behind the cursor as the incoming stream (see syncHandshakes).
            api.getHandshakesBySender(myAddress, blockTime = cursor?.let { (it - SYNC_REORG_REWIND_MS).coerceAtLeast(0L) })
        } catch (e: Exception) {
            noteIndexerError()
            Log.w("ChatRepository", "Failed to fetch outgoing handshakes", e)
            return
        }

        for (handshake in handshakes) {
            try {
                val peer = handshake.receiver
                if (peer.isBlank() || peer == myAddress || !KaspaAddress.isValid(peer)) continue
                val deleted = database.contactDao().getDeletedContact(peer, myAddress)
                if (isTombstoned(deleted, handshake.txId, handshake.blockTime)) continue
                if (deleted != null && !deleted.lifted) {
                    // a deleted bot comes back only from Add Bot; anyone else, by being written to since (iOS 03fbc59c)
                    if (com.kachat.app.models.KaChatBot.isBot(peer)) continue
                    liftDeletion(peer, myAddress)
                }

                val existing = database.contactDao().getContact(peer, myAddress)
                if (existing == null) {
                    database.contactDao().insert(
                        ContactEntity(
                            id = peer, walletAddress = myAddress, alias = null, knsName = null,
                            publicKeyHex = null, conversationStatus = "active", handshakeComplete = true
                        )
                    )
                } else if (existing.conversationStatus != "active" || !existing.handshakeComplete) {
                    val activated = existing.copy(conversationStatus = "active", handshakeComplete = true)
                    database.contactDao().insert(activated)
                    // Your own past acceptance, rediscovered after a restore — see
                    // [noteConversationActivated]: re-read the peer's history from zero, since the
                    // pending-state cursors only ever asked for what was newer than the pending sync.
                    noteConversationActivated(existing, activated)
                }

                if (database.messageDao().exists(handshake.txId, myAddress)) {
                    // A handshake whose outcome was unknown, now read back: it went out.
                    settleUnconfirmedSend(handshake.txId, myAddress)
                } else {
                    insertMessage(
                        MessageEntity(
                            id = handshake.txId,
                            contactId = peer,
                            walletAddress = myAddress,
                            type = MessageProtocol.TYPE_HANDSHAKE,
                            direction = "sent",
                            plaintextBody = "[Handshake sent]",
                            encryptedPayload = handshake.messagePayload,
                            amountSompi = null,
                            blockTimestamp = handshake.blockTime,
                            isRead = true
                        )
                    )
                }
            } catch (e: Exception) {
                Log.w("ChatRepository", "Failed to process outgoing handshake ${handshake.txId.take(12)}…", e)
            }
        }

        val maxBlockTime = handshakes.map { it.blockTime }.newestBlockTime()
        if (maxBlockTime != null && maxBlockTime > (cursor ?: 0L)) {
            settingsRepository.setHandshakeOutSyncCursor(myAddress, maxBlockTime)
        }
    }

    /** Moves one stream's cursor on after a page. One taken back meanwhile stays where it was taken back to: a fetch
     *  running then (an opened chat, a push) would otherwise write its place over the rewind, and skip what it was for. */
    private suspend fun advanceMessageSyncCursor(contactId: String, myAddress: String, aliasHex: String, from: Long, to: Long) {
        val dao = database.messageDao()
        if (from <= 0L && dao.insertMessageSyncCursor(MessageSyncCursorEntity(contactId, myAddress, aliasHex, to)) != -1L) return
        dao.moveMessageSyncCursor(contactId, myAddress, aliasHex, from = from, to = to)
    }

    /** True when [blockTime] predates [wallet]'s first sync on this device — backfilled history, not live traffic. */
    private fun isBackfill(blockTime: Long?, wallet: String): Boolean = liveBaselines.isHistory(blockTime, wallet)

    /** [isBackfill], or one of [contactId]'s an older K read past ([rewindForQuantumSafeCatchUp]). */
    private fun isBackfill(blockTime: Long?, wallet: String, contactId: String): Boolean =
        isBackfill(blockTime, wallet) || QuantumSafeCatchUp.wasReadPast(wallet, contactId, blockTime ?: 0L)

    private suspend fun syncHandshakes(myAddress: String, api: KasiaIndexerApi) {
        // block_time cursor — see AppSettingsRepository.handshakeSyncCursor's doc comment. Only
        // fetches what's genuinely new since the last successful sync instead of the same recent
        // window every cycle. Started a rewind window BEHIND the cursor, like every other stream:
        // the indexer does not surface handshakes in block-time order, and a handshake served
        // late would otherwise sit below the cursor forever (iOS syncStartBlockTime).
        val cursor = settingsRepository.handshakeSyncCursor(myAddress).first()
        val handshakes = try {
            api.getHandshakesByReceiver(myAddress, blockTime = cursor?.let { (it - SYNC_REORG_REWIND_MS).coerceAtLeast(0L) })
        } catch (e: Exception) {
            noteIndexerError()
            Log.w("ChatRepository", "Failed to fetch handshakes", e)
            return
        }

        // A handshake whose sender could not be resolved yet (see [resolveHandshakeSender]) must
        // stay inside the next fetch's window: the cursor is held at its block time - the query
        // is inclusive - rather than advancing past it and losing the request for good.
        var unresolvedFloor: Long? = null
        for (handshake in handshakes) {
            try {
                if (database.messageDao().exists(handshake.txId, myAddress)) continue
                if (!processHandshake(myAddress, handshake)) {
                    unresolvedFloor = minOf(unresolvedFloor ?: Long.MAX_VALUE, handshake.blockTime)
                }
            } catch (e: Exception) {
                Log.w("ChatRepository", "Failed to process handshake ${handshake.txId.take(12)}…", e)
            }
        }

        val maxBlockTime = handshakes.map { it.blockTime }.newestBlockTime()
        val nextCursor = listOfNotNull(maxBlockTime, unresolvedFloor).minOrNull()
        if (nextCursor != null && nextCursor > (cursor ?: 0L)) {
            settingsRepository.setHandshakeSyncCursor(myAddress, nextCursor)
        }
    }

    /**
     * The handshake's sender, resolved. The KaChat indexer serves a handshake it has not yet
     * seen ACCEPTED with an empty `sender` (the field is filled from the spent input once the
     * transaction has an accepting block) - and that is exactly the window a live poll hits
     * first. Dropping it there, as this used to, lost the request: the cursor moved past it and
     * nothing ever asked again. So the sender is read straight off the transaction on the Kaspa
     * REST API instead - any input whose previous outpoint is not our own address (iOS
     * resolveSenderAddress / fetchAnyInputAddress). Null when neither source knows yet.
     */
    private suspend fun resolveHandshakeSender(myAddress: String, handshake: HandshakeIndexerResponse): String? {
        if (KaspaAddress.isValid(handshake.sender)) return handshake.sender
        val restApi = networkService.kaspaRestApi.value ?: return null
        return try {
            restApi.getTransactionWithInputAddresses(handshake.txId).inputs
                .firstNotNullOfOrNull { input ->
                    input.previousOutpointAddress?.takeIf { it.isNotBlank() && it != myAddress && KaspaAddress.isValid(it) }
                }
        } catch (e: Exception) {
            Log.w("ChatRepository", "Could not resolve sender of handshake ${handshake.txId.take(16)} from chain", e)
            null
        }
    }

    /** Returns false only when the handshake's sender is not knowable yet, so the caller keeps it
     *  inside the next fetch window; true when it was handled (or is permanently irrelevant). */
    private suspend fun processHandshake(myAddress: String, handshake: HandshakeIndexerResponse): Boolean {
        val sender = resolveHandshakeSender(myAddress, handshake)
        if (sender == null) {
            Log.i("ChatRepository", "Handshake ${handshake.txId.take(16)} has no resolvable sender yet - will retry")
            return false
        }
        // A deleted contact's tombstone outlives the contact row itself. This still matters even
        // with the block_time sync cursor above: the very first sync for a *newly re-created*
        // contact (e.g. a fresh handshake after deletion) has no cursor yet, so that one fetch can
        // still surface the old pre-deletion handshake transaction if the indexer hasn't pruned it.
        // Only a handshake sent *after* the deletion creates a real contact/conversation.
        val deleted = database.contactDao().getDeletedContact(sender, myAddress)
        if (isTombstoned(deleted, handshake.txId, handshake.blockTime)) return true
        // Past the gate on a post-deletion handshake: they have re-initiated and we let it
        // through, so the chat is live again - the tombstone is lifted, kept only as the history
        // floor (iOS 4b00a5f clearDeletionTombstone, which runs before the block check too).
        if (deleted != null && !deleted.lifted) {
            // a deleted bot comes back only from Add Bot (iOS 1e5ef6ca)
            if (com.kachat.app.models.KaChatBot.isBot(sender)) return true
            Log.i("ChatRepository", "New handshake from a deleted contact - reopening ${sender.takeLast(10)}")
            database.contactDao().liftDeletedContact(sender, myAddress)
        }

        // A rejected (blocked) address stays blocked: a handshake from them is ignored, not a way
        // back in. Only the user writing to them lifts it (acceptChat).
        if (chatRequestStore.isBlocked(sender)) return true

        val encryptedBytes = handshake.messagePayload.hexToBytes()
        val encryptedMessage = KasiaCipher.EncryptedMessage.fromBytes(encryptedBytes)
        if (encryptedMessage == null) {
            Log.w("ChatRepository", "Handshake ${handshake.txId.take(16)} payload is not a sealed message - skipped")
            return true
        }
        // The sender lookup above may have spanned an account switch: this account's handshake
        // is never opened with, nor its alias filed by, the next one's key. Kept inside the next
        // fetch window (false) so it is handled when this account syncs again.
        val privateKey = accountKey(myAddress) ?: return false
        val decryptedJson = MessageProtocol.decrypt(encryptedMessage, privateKey)
        val payload = try { gson.fromJson(decryptedJson, HandshakePayload::class.java) } catch (e: Exception) { null }
        // Audit 2026-12-05 M3: only a plausible alias (up to 32 letters, digits, '-' or '_', as iOS
        // f5def5c8) is taken; any other is ignored, so it is never queried, stored or shown.
        val theirAlias = payload?.alias?.trim()?.takeIf { com.kachat.app.services.PeerAliasPolicy.isValid(it) }

        val senderPubKeyHex = KaspaAddress.decode(sender).second.joinToString("") { "%02x".format(it) }
        val existing = database.contactDao().getContact(sender, myAddress)
        val newStatus = deriveIncomingHandshakeStatus(existing?.conversationStatus, existing?.handshakeComplete ?: false, payload?.isResponse ?: false)
        // Every alias they announce is kept, not just this latest one - see PeerAliasStore. Only
        // the newest 16 per chat, accepted or not (audit 2026-12-05 M3, iOS f5def5c8).
        theirAlias?.let { peerAliasStore.add(myAddress, sender, it) }

        val updatedContact =
            (existing ?: ContactEntity(id = sender, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null))
                .copy(
                    publicKeyHex = senderPubKeyHex,
                    conversationStatus = newStatus,
                    theirAlias = theirAlias ?: existing?.theirAlias
                )
        database.contactDao().insert(updatedContact)
        // Their response handshake ("I am chatting with you too") flipping a pending/never-
        // handshaked conversation active — the mirror of accepting their request, and the same
        // reason to re-read their earlier window. See [noteConversationActivated].
        noteConversationActivated(existing, updatedContact)

        val backfill = isBackfill(handshake.blockTime, myAddress)
        insertMessage(
            MessageEntity(
                id = handshake.txId,
                contactId = sender,
                walletAddress = myAddress,
                type = MessageProtocol.TYPE_HANDSHAKE,
                direction = "received",
                plaintextBody = "${theirAlias ?: com.kachat.app.util.KaspaAddress.shortDisplay(sender)} wants to connect",
                encryptedPayload = handshake.messagePayload,
                amountSompi = null,
                blockTimestamp = handshake.blockTime,
                isRead = backfill || notificationHelper.isViewingContact(sender)
            )
        )

        // The remote push is the only banner source while push is active, foreground or
        // background - see PushState. The sync still lands the handshake; it just no longer
        // announces it. Only a device with no push at all banners from here.
        // While the app is open it banners what it finds itself (iOS 428a797b `InAppBanner`).
        if (!backfill && notificationHelper.mayBannerLocally(pushState.isActive, handshake.blockTime) &&
            !notifyAsMessageRequest(updatedContact, myAddress, handshake.txId)
        ) {
            notificationHelper.show(
                contactId = sender,
                // Named as the push names them (`displayName`, not the alias they sent), the
                // body as iOS's in-app banner says it (iOS 5d9bb760 postInAppBanner, audit
                // 2026-12-01 L11).
                title = updatedContact.displayName,
                text = com.kachat.app.util.tr(
                    if (newStatus == "pending") com.kachat.app.R.string.msg_started_a_conversation
                    else com.kachat.app.R.string.msg_accepted_your_request
                ),
                notificationOverride = ContactNotificationMode.fromName(existing?.notificationOverride),
                dedupeTxId = handshake.txId
            )
        }
        return true
    }

    /** When each contact's transactions were last read for aliases - see [discoverPeerAliases]. */
    private val aliasDiscoveryAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** When each contact's last [ALIAS_DISCOVERY_TX_LIMIT]-transaction alias read was, kept across
     *  restarts so a cold start doesn't repeat it for every contact (audit S4). Keys `wallet|contact`. */
    private val aliasDeepReads by lazy {
        appContext.getSharedPreferences(ALIAS_DISCOVERY_PREFS, android.content.Context.MODE_PRIVATE)
    }

    private fun aliasDeepReadAt(key: String): Long = runCatching { aliasDeepReads.getLong(key, 0L) }.getOrDefault(0L)

    private fun noteAliasDeepRead(key: String, at: Long) {
        runCatching { aliasDeepReads.edit().putLong(key, at).apply() }
    }

    /** Delete Account: the account's alias-read times go with it. */
    private fun forgetAliasDeepReads(wallet: String) {
        runCatching {
            val prefix = "$wallet|"
            val editor = aliasDeepReads.edit()
            aliasDeepReads.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    /** Contacts whose stored handshakes have been read for aliases this process. */
    private val aliasBackfilled = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<String, Boolean>())

    /**
     * Learns the aliases [contact] sends to us under, without having to be told.
     *
     * A 1:1 message is a self-stash: the sender pays to their own address with the payload
     * `kchat:1:comm:<alias>:<sealed>`, alias in the clear. So their recent transactions show
     * every alias they are using, and the ones whose sealed part opens with OUR key are the ones
     * meant for us - the same decrypt-first rule iOS applies to a contact's transactions. Any new
     * alias found goes into [PeerAliasStore], and the sync that follows fetches its whole history.
     *
     * Also reads, once per contact per process, every handshake of theirs already stored here:
     * those name aliases the single contact field has since forgotten.
     *
     * Throttled (audit 2026-11-25 S4): the conversation on screen at most every 2 minutes, anyone
     * else every 5. Only one read a day per contact - kept across restarts - asks for the last
     * [ALIAS_DISCOVERY_TX_LIMIT] transactions, payloads and all; the others ask for the last
     * [ALIAS_DISCOVERY_SHALLOW_TX_LIMIT], enough to catch a new alias in use since.
     */
    private suspend fun discoverPeerAliases(myAddress: String, contact: ContactEntity, onScreen: Boolean, privateKey: ByteArray) {
        if (contact.id == myAddress) return
        val key = "$myAddress|${contact.id}"

        if (aliasBackfilled.add(key)) {
            for (row in database.messageDao().getReceivedHandshakes(contact.id, myAddress)) {
                val sealed = row.encryptedPayload?.let { runCatching { KasiaCipher.EncryptedMessage.fromBytes(it.hexToBytes()) }.getOrNull() } ?: continue
                val alias = runCatching {
                    gson.fromJson(MessageProtocol.decrypt(sealed, privateKey), HandshakePayload::class.java)?.alias
                }.getOrNull() ?: continue
                peerAliasStore.add(myAddress, contact.id, alias)
            }
        }

        val now = System.currentTimeMillis()
        val interval = if (onScreen) ALIAS_DISCOVERY_ON_SCREEN_MS else ALIAS_DISCOVERY_INTERVAL_MS
        if (now - (aliasDiscoveryAt[key] ?: 0L) < interval) return
        val restApi = networkService.kaspaRestApi.value ?: return
        aliasDiscoveryAt[key] = now

        val known = peerAliasStore.aliases(myAddress, contact.id) + listOfNotNull(contact.theirAlias)
        val deep = now - aliasDeepReadAt(key) !in 0 until ALIAS_DISCOVERY_DEEP_INTERVAL_MS
        val limit = if (deep) ALIAS_DISCOVERY_TX_LIMIT else ALIAS_DISCOVERY_SHALLOW_TX_LIMIT
        val transactions = restApi.getTransactions(contact.id, limit = limit, resolvePreviousOutpoints = "no")
        if (deep) noteAliasDeepRead(key, now)
        val tried = mutableSetOf<String>()
        for (tx in transactions) {
            val bytes = tx.payload?.takeIf { it.isNotEmpty() }?.let { runCatching { it.hexToBytes() }.getOrNull() } ?: continue
            val (alias, sealed) = MessageProtocol.parseCommPayload(bytes) ?: continue
            if (alias in known || !tried.add(alias)) continue
            // Opens with our key: this alias carries messages to us.
            if (runCatching { MessageProtocol.decrypt(sealed, privateKey, quantumSafeContext(privateKey, contact.id)) }.isSuccess) {
                if (peerAliasStore.add(myAddress, contact.id, alias)) {
                    Log.i("ChatRepository", "Learned a new alias for ${contact.id.takeLast(8)} from their transactions")
                }
            }
        }
    }

    private suspend fun chatsToSync(myAddress: String): List<ContactEntity> =
        database.contactDao().getContactsByStatus("active", myAddress) + database.contactDao().getContactsByStatus("pending", myAddress)

    /** The chats a sync reads: every one but those still deleted. */
    private suspend fun syncableContacts(myAddress: String): List<ContactEntity> {
        val stillDeleted = database.contactDao().getAllDeletedContactIds(myAddress).toSet()
        return chatsToSync(myAddress).filter { it.id !in stillDeleted }
    }

    /**
     * [onlyContactIds] (a wipe-and-resync scope) restricts the fetch to just those contacts;
     * null (every normal sync) syncs them all. [onContactDone] fires after each contact's
     * streams finish — the per-chat progress feed for the blocking resync modal (it may throw
     * to abort the loop, e.g. on an account switch). Returns how many contacts were synced.
     *
     * [pollPass] (the poll loop only, see [PollPass]) applies the iOS-shaped traffic model
     * (audit 2026-11-25 A1): the conversation on screen is fetched on every tick (that's what
     * makes an open chat feel live), and the fan-out over every other contact - the expensive
     * part - only on a sweep: a window of [ChatPollSchedule.SWEEP_WINDOW] (the most recent few
     * plus a rotating slice), or the [ChatPollSchedule.CATCH_UP_CAP] most recent on a catch-up,
     * with [CONTACT_SWEEP_SPACING_MS] between contacts so a sweep is a drizzle, not a burst.
     * Mirrors iOS ChatService's startForegroundContactSweep. Manual refresh/resync flows never
     * pass this.
     */
    private suspend fun syncContextualMessages(
        myAddress: String,
        api: KasiaIndexerApi,
        onlyContactIds: Set<String>? = null,
        pollPass: PollPass? = null,
        reading: HistoryRead? = null,
        onContactDone: (suspend (done: Int, total: Int) -> Unit)? = null
    ): Int {
        // Safety net for an entry point that didn't load it (audit C2): "unknown" would file
        // every live message as read backfill.
        if (!liveBaselines.isKnown(myAddress)) loadLiveBaseline(myAddress)
        val pollShaped = pollPass != null
        // In the background without push: incoming only - no own sends, no alias discovery (A3).
        val incomingOnly = pollPass == PollPass.BACKGROUND
        // Fetch for BOTH active and pending contacts. Gating the FETCH on "active" made a
        // mis-classified conversation unrecoverable: after a fresh import every peer-initiated
        // conversation derives "pending" (the local evidence that you accepted it was wiped),
        // and its history was then never requested at all — the thread stayed empty forever.
        // "Pending" still gates DISPLAY (the stranger banner hides messages until accepted);
        // rejected contacts stay excluded.
        var syncableContacts = chatsToSync(myAddress)
        // Chats read for the catch-up's sake count as read only where what's in them could be opened.
        val catchingUp = QuantumSafeCatchUp.isReadingChats(myAddress) && canReadQuantumSafe(myAddress)
        // Old-style aliases of ours that more than one chat holds: see [fileOwnSend].
        val sharedLegacyAliases = syncableContacts.mapNotNull { it.myAlias?.trim()?.takeIf { alias -> alias.isNotEmpty() } }
            .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        onlyContactIds?.let { ids -> syncableContacts = syncableContacts.filter { it.id in ids } }
        // A chat that is still deleted (its tombstone not lifted) gets nothing fetched at all,
        // even when an automatic add (a KaPosts tip, chess, names, an inbox sender) has
        // recreated its contact row - iOS returns early from its contextual fetches for
        // `isAddressDeleted`. Only a handshake from them that post-dates the deletion lifts it
        // (processHandshake, a phase that runs before this one), and from then on the chat is
        // fetched again; the per-message floor below still keeps what came before the deletion
        // out. A deliberate add drops the row altogether.
        val stillDeleted = database.contactDao().getAllDeletedContactIds(myAddress).toSet()
        if (stillDeleted.isNotEmpty()) syncableContacts = syncableContacts.filter { it.id !in stillDeleted }

        var sweepSpacing = false
        if (pollPass != null) {
            // The open chat (on screen, in front) is always read; a background pass has none.
            val openContactId = notificationHelper.currentContactId.takeIf { pollPass != PollPass.BACKGROUND }
            val open = syncableContacts.filter { it.id == openContactId }
            if (pollPass == PollPass.OPEN_CHAT) {
                syncableContacts = open
            } else {
                sweepSpacing = true
                // Most recent message activity first; the open conversation goes first anyway.
                val latestByContact = database.messageDao().getLatestMessagePerContact(myAddress, MessageEntity.HIDDEN_PLACEHOLDERS)
                    .first().associate { it.contactId to it.blockTimestamp }
                val others = syncableContacts.filter { it.id != openContactId }
                    .sortedByDescending { latestByContact[it.id] ?: 0L }
                val window = if (pollPass == PollPass.CATCH_UP) {
                    others.take(ChatPollSchedule.CATCH_UP_CAP)
                } else {
                    val (window, nextRotation) = ChatPollSchedule.window(others, sweepRotation)
                    sweepRotation = nextRotation
                    window
                }
                syncableContacts = open + window
            }
        }

        for ((index, contact) in syncableContacts.withIndex()) {
            if (sweepSpacing && index > 0) delay(CONTACT_SWEEP_SPACING_MS)
            // This account's own key for everything below - aliases, alias discovery, decrypting
            // - or nothing: once the account has switched, the rest is the next sync's (iOS
            // dfaba68). Cursors stay where they are, so nothing is skipped for this account.
            val privateKey = accountKey(myAddress) ?: break
            // See processHandshake's identical tombstone check — still needed even with the
            // block_time cursor below, since a newly re-created contact's first-ever sync has no
            // cursor yet and could otherwise surface old pre-deletion messages.
            val deleted = database.contactDao().getDeletedContact(contact.id, myAddress)

            beginChatFetch(contact.id)
            try {
                // Legacy: the alias they told us in their handshake reply, if any. Deterministic:
                // derivable purely from both addresses, so it's always tryable even with no
                // handshake at all — see WalletManager.myDeterministicAlias.
                val legacyAliasHex = contact.theirAlias?.let { hexEncodeAscii(it) }
                val deterministicAliasHex = try {
                    // Remembered per account key and contact: it never changes, and each sweep
                    // asked again for every contact (an ECDH multiply each).
                    hexEncodeAscii(com.kachat.app.util.DeterministicAliasMemo.myAlias(contact.id, privateKey, myAddress) {
                        walletManager.myDeterministicAlias(contact.id, privateKey, myAddress)
                    })
                } catch (e: Exception) {
                    null // Non-Schnorr/invalid address — skip the deterministic candidate for this contact.
                }

                // Every other alias they have been seen sending to us under - older handshakes, and
                // any found on their own transactions. iOS sends under the first of ALL its legacy
                // aliases, which need not be the one its last handshake named; missing it meant not
                // one of their messages ever arrived here, while ours reached them fine.
                val knownAliasHexes = try {
                    if (!incomingOnly) {
                        discoverPeerAliases(myAddress, contact, onScreen = contact.id == notificationHelper.currentContactId, privateKey = privateKey)
                    }
                    peerAliasStore.aliases(myAddress, contact.id).map { hexEncodeAscii(it) }
                } catch (e: Exception) {
                    Log.w("ChatRepository", "Alias discovery failed for ${contact.id.takeLast(8)}", e)
                    emptyList()
                }

                var readToEnd = true
                for (aliasHex in (listOfNotNull(legacyAliasHex, deterministicAliasHex) + knownAliasHexes).distinct()) {
                    var aliasEnded = false
                    // Every alias here is one the contact sends to us on, and every one is queried on
                    // every sync: anyone in the chat list must always be found, whichever alias their
                    // app sends on (an old client, or a reinstall that started over on an old-style
                    // alias). The once-a-day lane for old-style aliases (iOS 00d4919) kept such a
                    // contact's messages off the list until the chat was opened or a day passed; iOS
                    // 60c9fd0 keeps that lane for its OUTGOING copies only (see
                    // [syncOutgoingContextualMessages]).
                    // block_time cursor, tracked per (contact, alias) since each is its own independent
                    // stream on the indexer — see MessageSyncCursorEntity's doc comment.
                    //
                    // PAGINATED. The single un-paged fetch this replaced asked for one page and then
                    // advanced the cursor to that page's newest block_time, so anything the indexer
                    // could not fit in one page was left permanently BELOW the cursor and could never
                    // be requested again. That is invisible for a live conversation (a page easily
                    // covers one poll interval) and fatal for the case this method exists to serve:
                    // the first fetch after a contact row finally appears, which is meant to pull the
                    // peer's WHOLE history — including everything they sent before any handshake
                    // existed, which nothing had ever asked the indexer for.
                    // The stored cursor is the newest block_time the indexer has RETURNED for this
                    // stream - and the indexer does not surface messages in block-time order:
                    // acceptance in the DAG is not monotonic, and an indexer catching up serves what
                    // it has. A reply can be returned before the message it replied to; a fetch that
                    // then started strictly at the cursor would never request the original again.
                    // One message missing from a thread for good, with everything after it delivered
                    // - which is exactly what a user saw, tapping a quote whose original their device
                    // never received. So every fetch starts a rewind window BEHIND the cursor (90s on
                    // the fast open-chat tick, ten minutes on a catch-up sweep); the txId dedupe below
                    // makes the overlap free. The window bounds how late the indexer may be;
                    // recoverMissingReplyOriginal covers anything later than that. Mirrors iOS
                    // syncStartBlockTime after its unconditional-rewind fix.
                    val storedCursor = database.messageDao().getMessageSyncCursor(contact.id, myAddress, aliasHex)
                    val rewindMs = if (pollShaped) LIVE_TAIL_REORG_REWIND_MS else SYNC_REORG_REWIND_MS
                    val exactFrom = reading?.exactFrom
                    var fetchFrom: Long? = when {
                        exactFrom != null -> exactFrom.takeIf { it > 0 }
                        reading?.fromStart == true -> null
                        else -> storedCursor?.let { (it - rewindMs).coerceAtLeast(0L) }
                    }
                    var newest = storedCursor ?: 0L
                    var page = 0
                    // Grown when a full page can't move the cursor (audit 2026-12-06 M6, below).
                    var pageLimit = CONTEXTUAL_PAGE_LIMIT
                    var stalledRetries = 0
                    while (page < (if (reading != null) CONTEXTUAL_MAX_PAGES_OF_A_CHAT else CONTEXTUAL_MAX_PAGES_PER_SWEEP)) {
                        page++
                        val messages = try {
                            api.getContextualMessagesBySender(
                                contact.id, aliasHex,
                                limit = pageLimit,
                                blockTime = fetchFrom,
                            )
                        } catch (e: Exception) {
                            noteIndexerError()
                            noteChatFetchFailed(contact.id, e)
                            Log.w("ChatRepository", "Failed to fetch messages for ${contact.id.takeLast(8)}", e)
                            break
                        }
                        if (messages.isEmpty()) {
                            aliasEnded = true
                            break
                        }

                        for (message in messages) {
                            // A switch of account mid-fetch: the rest is the next sync's, and the
                            // cursors below stay where they are (iOS 4f8e14bb).
                            if (!isActiveWalletAddress(myAddress)) return index
                            try {
                                // A stored "[Encrypted message]" doesn't count as had: a successful
                                // decrypt now replaces it and the message appears (iOS c130dc1).
                                if (database.messageDao().existsShown(message.txId, myAddress, MessageEntity.HIDDEN_PLACEHOLDERS)) {
                                    learnKeyFromStoredSetup(myAddress, contact.id, message.messagePayload, privateKey)
                                    continue
                                }
                                // a reaction, edit or note handled already, before any decrypt (iOS 1c54aa68, audit 2026-12-10 H2)
                                if (handledSideTxIds.contains(myAddress, message.txId)) continue
                                if (isTombstoned(deleted, message.txId, message.blockTime)) continue
                                // The spinner only for a row that is new (audit S15): the rewind
                                // window serves the same rows again on every sweep.
                                markChatFetchLoading(contact.id)
                                processContextualMessage(myAddress, contact, message, privateKey)
                            } catch (e: Exception) {
                                Log.w("ChatRepository", "Failed to process message ${message.txId.take(12)}…", e)
                            }
                        }

                        aliasEnded = messages.size < pageLimit
                        val maxBlockTime = messages.map { it.blockTime }.newestBlockTime() ?: break
                        // The stored cursor only ever advances on its own (the recovery path is the
                        // one thing that moves it back).
                        if (maxBlockTime > newest && exactFrom == null) {
                            advanceMessageSyncCursor(contact.id, myAddress, aliasHex, from = newest, to = maxBlockTime)
                            newest = maxBlockTime
                        }
                        // Paging walks on the PAGE's newest block_time, separately from the stored
                        // cursor: with a rewound start, a full page can sit entirely at or below the
                        // stored cursor (a chatty contact inside the window) and still have newer rows
                        // behind it. Short page = caught up. The page cap keeps one sweep bounded; a
                        // deep backlog simply finishes on the following sweeps.
                        val moved = fetchFrom == null || maxBlockTime > fetchFrom
                        if (messages.size < pageLimit) break
                        if (!moved) {
                            // A full page that all shares one block_time (the query is inclusive):
                            // asked the same way it would come back the same forever, and ending
                            // here as caught up left the rows past the page unread for good - a
                            // photo's last parts in one block, "10 of 12". Asked again with a bigger
                            // page; if that can't get past it either, the read is incomplete (iOS
                            // 1e8a5e22 `getPaginated`, audit 2026-12-06 M6).
                            val grown = ContextualPaging.grownLimitAfterStall(pageLimit, CONTEXTUAL_PAGE_LIMIT, stalledRetries)
                            if (grown == null) {
                                Log.w("ChatRepository", "Paging stuck at $maxBlockTime for ${contact.id.takeLast(8)} with limit $pageLimit, read incomplete")
                                noteChatFetchFailed(contact.id, java.io.IOException("Indexer paging stuck at one block time"))
                                break
                            }
                            stalledRetries++
                            pageLimit = grown
                            continue
                        }
                        fetchFrom = maxBlockTime
                    }
                    if (!aliasEnded) readToEnd = false
                }
                if (catchingUp && readToEnd && reading?.exactFrom == null) QuantumSafeCatchUp.noteChatRead(myAddress, contact.id, incoming = true)
                var ownReadToEnd = true
                // Phase isolation, as iOS: a failed incoming pass must not starve the outgoing one -
                // each alias moves only its own cursor.
                if (!incomingOnly) try {
                    val ended = syncOutgoingContextualMessages(myAddress, contact, api, privateKey, pollShaped, sharedLegacyAliases, deleted, catchingUp, exactFrom = reading?.exactFrom)
                    ownReadToEnd = ended
                    if (catchingUp && ended && reading?.exactFrom == null) QuantumSafeCatchUp.noteChatRead(myAddress, contact.id, incoming = false)
                } catch (e: Exception) {
                    ownReadToEnd = false
                    noteChatFetchFailed(contact.id, e)
                    Log.w("ChatRepository", "Outgoing sync failed for ${contact.id.takeLast(8)}", e)
                }
                // (with its place kept, what's left of our own sends comes with the next sync)
                reading?.onRead?.invoke(contact.id, readToEnd && (ownReadToEnd || reading.exactFrom == null))
            } finally {
                endChatFetch(contact.id)
            }
            onContactDone?.invoke(index + 1, syncableContacts.size)
        }
        return syncableContacts.size
    }

    /**
     * Reads a 1:1 message straight off the chain and returns its plaintext, or null.
     *
     * A push only carries its encrypted payload when that payload is small enough for FCM;
     * anything larger arrives as a bare txId. Photos compress to tens of kilobytes, so the one
     * case where a preview matters most is exactly the case with nothing to preview. The message
     * is public on the blockDAG and this device already holds the key that opens it.
     */
    suspend fun decryptChainMessage(txId: String, sender: String? = null): String? =
        (readChainMessage(txId, sender) as? ContextualRead.Message)?.text

    /**
     * [decryptChainMessage], saying why there is no text (iOS `readContextualMessage`, bfe9f022):
     * a well-formed `kchat:1:comm:` message whose seal our key fails to open was sealed to someone
     * else; no key, no network or anything that doesn't parse says nothing about who it's for.
     */
    suspend fun readChainMessage(txId: String, sender: String? = null): ContextualRead {
        val api = networkService.kaspaRestApi.value ?: return ContextualRead.Unreadable
        return try {
            val payloadHex = api.getTransactionPayload(txId).payload?.takeIf { it.isNotEmpty() } ?: return ContextualRead.Unreadable
            val sealed = decodeOnChainContextualPayload(payloadHex) ?: return ContextualRead.Unreadable
            val encrypted = KasiaCipher.EncryptedMessage.fromBytes(sealed) ?: return ContextualRead.Unreadable
            val key = walletManager.getPrivateKeyBytes()
            if (encrypted.quantumSafe != null) {
                // quantum-safe first, and never an ECIES try on one of its blobs, whose failure would read as "not for
                // this account" (iOS NotificationService.readContextualMessage)
                val text = runCatching { MessageProtocol.decrypt(encrypted, key, quantumSafeContext(key, quantumSafeCounterpart(sender))) }.getOrNull()
                if (text != null) {
                    QuantumSafeLedger.noteIfSealed(txId, payloadHex)
                    return ContextualRead.Message(text)
                }
                return quantumSafeUnreadable(payloadHex, sender)
            }
            ContextualRead.Message(MessageProtocol.decrypt(encrypted, key))
        } catch (e: org.bouncycastle.crypto.InvalidCipherTextException) {
            ContextualRead.NotForThisAccount
        } catch (e: Exception) {
            Log.d("ChatRepository", "Off-chain read failed for ${txId.take(12)}: ${e.message}")
            ContextualRead.Unreadable
        }
    }

    /**
     * A quantum-safe message that can't be opened here yet (iOS audit 2026-12-19): a contact's message reaches every phone
     * that watches them, to whoever it's for. Today's way tells by not opening; one waiting for its key can't, so its alias
     * does: not one of the aliases their messages to this account come on, it's someone else's and stays silent. With none
     * known (a stranger), it rings as it did.
     */
    suspend fun quantumSafeUnreadable(payloadHex: String, sender: String?): ContextualRead {
        val from = sender ?: return ContextualRead.Unreadable
        val alias = contextualAliasOf(payloadHex) ?: return ContextualRead.Unreadable
        val me = runCatching { walletManager.getAddress() }.getOrNull() ?: return ContextualRead.Unreadable
        val mine = (peerAliasStore.aliases(me, from) + listOfNotNull(database.contactDao().getContact(from, me)?.theirAlias))
            .map { it.lowercase() }.toSet()
        if (mine.isNotEmpty() && alias.lowercase() !in mine) return ContextualRead.NotForThisAccount
        return ContextualRead.Unreadable
    }

    /** The alias of a contextual payload (`kchat:1:comm:<alias>:<sealed>`, a first contact's read as one), or null. */
    private fun contextualAliasOf(payloadHex: String): String? {
        val text = runCatching { MessageProtocol.normalizeFirstContact(String(payloadHex.hexToBytes(), Charsets.US_ASCII)) }.getOrNull() ?: return null
        if (!text.startsWith("kchat:1:comm:") && !text.startsWith("ciph_msg:1:comm:")) return null
        return text.split(":", limit = 5).getOrNull(3)?.takeIf { it.isNotEmpty() }
    }

    /** What reading a contextual payload came to - see [readChainMessage]. */
    sealed class ContextualRead {
        data class Message(val text: String) : ContextualRead()
        object NotForThisAccount : ContextualRead()
        object Unreadable : ContextualRead()
    }

    // MARK: - Reading back our own sends (iOS bfe9f022, MESSAGING.md "Reading back your own sends")

    /** When each chat's own sends were last read on the poll path - see [syncOutgoingContextualMessages]. */
    private val outgoingSyncedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** When each old-style alias of ours was last read, this launch (iOS `legacyAliasPolledAtMs`). */
    private val legacyOutgoingAliasPolledAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Own sends already settled this process: an envelope is applied once, not again on every
     * tick its transaction stays inside the rewind window (a reaction changed meanwhile would flip
     * back), and what can't be read back isn't tried again. Keys include the wallet.
     */
    private val ownSendsHandled = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * This wallet's own sends to [contact], from any device (iOS `fetchOutgoingContextualMessages`):
     * everything the indexer holds under (sender = us, alias = ours for them). The seed reads each
     * one back ([fileOwnSend]), so a chat's history comes back on a new device with no archive.
     * Self-chat notes come back on the incoming scan already, with their text.
     *
     * Every alias moves its own cursor, kept beside the incoming ones under [OUTGOING_CURSOR_PREFIX].
     * Old-style aliases ride iOS's slow lane (`shouldPollAlias`): once per launch, then daily,
     * except the one this chat still sends on. On the poll path the chat on screen is read every
     * tick and the others every [OUTGOING_SWEEP_INTERVAL_MS]: Android has no live UTXO subscription
     * to hear a send from another device (the own-send push is the other way, [noteOwnSentPush]),
     * and two more GETs per contact per sweep would double the poll's traffic.
     *
     * True when every alias was read to its end. While [catchingUp], a chat not read to its end yet is read whatever its lane.
     */
    private suspend fun syncOutgoingContextualMessages(
        myAddress: String,
        contact: ContactEntity,
        api: KasiaIndexerApi,
        privateKey: ByteArray,
        pollShaped: Boolean,
        sharedLegacyAliases: Set<String>,
        deleted: DeletedContactEntity?,
        catchingUp: Boolean,
        /** From exactly here, keeping no place ([HistoryRead.exactFrom]). */
        exactFrom: Long? = null,
    ): Boolean {
        // A script address holds no key anything could have been sealed to (iOS KaspaAddress.publicKey).
        if (contact.id == myAddress || isScriptAddress(contact.id)) return true
        val now = System.currentTimeMillis()
        val readAgain = catchingUp && !QuantumSafeCatchUp.hasReadChat(myAddress, contact.id)
        if (pollShaped && contact.id != notificationHelper.currentContactId) {
            val key = "$myAddress|${contact.id}"
            if (now - (outgoingSyncedAt[key] ?: 0L) < OUTGOING_SWEEP_INTERVAL_MS) return false
            outgoingSyncedAt[key] = now
        }
        val recipientKey = runCatching { KaspaAddress.decode(contact.id).second }.getOrNull() ?: return true
        val deterministicAlias = runCatching {
            KasiaCipher.deriveDeterministicAlias(privateKey, recipientKey, contextXOnlyPubKey = recipientKey)
        }.getOrNull() ?: return true
        val currentAlias = com.kachat.app.util.HandshakeAliasPolicy.messageAlias(contact.handshakeComplete, contact.myAlias, deterministicAlias)
        val aliases = listOfNotNull(deterministicAlias, contact.myAlias?.trim()?.takeIf { it.isNotEmpty() }).distinct()
        // The once-per-account look for chat keys goes back to its floor whatever Message Retention says: a chat's key is in
        // one message, and an import with 30 days kept never read an older one (iOS 38e3570e `contextualSince`).
        val retentionCutoff = settingsRepository.backupRetention.first().cutoffMillis(now)?.let {
            if (QuantumSafeCatchUp.isDue(myAddress, QuantumSafeCatchUp.Part.CHATS)) minOf(it, QuantumSafeCatchUp.BEGAN_MS) else it
        }

        var readToEnd = true
        for (alias in aliases) {
            var aliasEnded = false
            val aliasHex = hexEncodeAscii(alias)
            val cursorKey = OUTGOING_CURSOR_PREFIX + aliasHex
            val laneKey = "$myAddress|${contact.id}|$alias"
            if (!readAgain && exactFrom == null && alias != deterministicAlias && alias != currentAlias) {
                val polledAt = legacyOutgoingAliasPolledAt[laneKey]
                if (polledAt != null && now - polledAt in 0 until LEGACY_OUTGOING_ALIAS_POLL_INTERVAL_MS) continue
            }
            val storedCursor = database.messageDao().getMessageSyncCursor(contact.id, myAddress, cursorKey)
            val rewindMs = if (pollShaped) LIVE_TAIL_REORG_REWIND_MS else SYNC_REORG_REWIND_MS
            // Nothing older than the retention window: it would be pruned again (iOS applyMessageRetention).
            var fetchFrom: Long? = listOfNotNull(
                if (exactFrom != null) exactFrom.takeIf { it > 0 } else storedCursor?.let { (it - rewindMs).coerceAtLeast(0L) }, retentionCutoff,
            ).maxOrNull()
            var newest = storedCursor ?: 0L
            var page = 0
            var pageLimit = CONTEXTUAL_PAGE_LIMIT
            var stalledRetries = 0
            while (page < (if (exactFrom != null) CONTEXTUAL_MAX_PAGES_OF_A_CHAT else CONTEXTUAL_MAX_PAGES_PER_SWEEP)) {
                page++
                val messages = try {
                    api.getContextualMessagesBySender(myAddress, aliasHex, limit = pageLimit, blockTime = fetchFrom)
                } catch (e: Exception) {
                    noteIndexerError()
                    noteChatFetchFailed(contact.id, e)
                    Log.w("ChatRepository", "Failed to fetch own sends to ${contact.id.takeLast(8)}", e)
                    break
                }
                legacyOutgoingAliasPolledAt[laneKey] = now
                if (messages.isEmpty()) {
                    aliasEnded = true
                    break
                }
                // The spinner only for an own send not settled yet (audit S15).
                if (messages.any { "$myAddress|${it.txId}" !in ownSendsHandled }) markChatFetchLoading(contact.id)
                for (message in messages.sortedWith(compareBy({ it.blockTime }, { it.txId }))) {
                    try {
                        // A switch of account mid-fetch: the rest is the next sync's.
                        if (!isActiveWalletAddress(myAddress)) return false
                        fileOwnSend(myAddress, contact, message.txId, message.blockTime, message.messagePayload, recipientKey, privateKey, alias in sharedLegacyAliases, deleted)
                    } catch (e: Exception) {
                        Log.w("ChatRepository", "Failed to process own send ${message.txId.take(12)}…", e)
                    }
                }
                aliasEnded = messages.size < pageLimit
                val maxBlockTime = messages.map { it.blockTime }.newestBlockTime() ?: break
                if (maxBlockTime > newest && exactFrom == null) {
                    advanceMessageSyncCursor(contact.id, myAddress, cursorKey, from = newest, to = maxBlockTime)
                    newest = maxBlockTime
                }
                // The same paging rules as the incoming fetch above: a full page stuck on one
                // block time grows the page, else the read is incomplete (audit 2026-12-06 M6).
                val moved = fetchFrom == null || maxBlockTime > fetchFrom
                if (messages.size < pageLimit) break
                if (!moved) {
                    val grown = ContextualPaging.grownLimitAfterStall(pageLimit, CONTEXTUAL_PAGE_LIMIT, stalledRetries)
                    if (grown == null) {
                        Log.w("ChatRepository", "Own-send paging stuck at $maxBlockTime for ${contact.id.takeLast(8)} with limit $pageLimit, read incomplete")
                        noteChatFetchFailed(contact.id, java.io.IOException("Indexer paging stuck at one block time"))
                        break
                    }
                    stalledRetries++
                    pageLimit = grown
                    continue
                }
                fetchFrom = maxBlockTime
            }
            if (!aliasEnded) readToEnd = false
        }
        return readToEnd
    }

    /**
     * One of our own sends read off the chain. Held here with its text, it's left alone. Read back
     * with the seed, it goes through what `addMessageToConversation` does with an outgoing message:
     * an edit, reaction or payment_notice is never a bubble, and a send still in flight here
     * becomes this row. What can't be read back - a send from before that existed, which used a
     * random key that's gone - stays the hidden [MessageEntity.SENT_VIA_OTHER_DEVICE_PLACEHOLDER]
     * until an archive has its text; except when [aliasIsShared], where the alias can't say whose
     * chat it belongs in: writing a message sent to one person into the thread of another is
     * worse than no record of it (iOS `outgoingAliasBelongsToAnotherContact`).
     */
    private suspend fun fileOwnSend(
        myAddress: String,
        contact: ContactEntity,
        txId: String,
        blockTime: Long,
        payloadHex: String,
        recipientKey: ByteArray,
        privateKey: ByteArray,
        aliasIsShared: Boolean,
        deleted: DeletedContactEntity?,
    ) {
        val handledKey = "$myAddress|$txId"
        if (handledKey in ownSendsHandled) return
        if (ownSendsHandled.size > 5_000) ownSendsHandled.clear()
        val dao = database.messageDao()
        val existing = dao.getById(txId, myAddress)
        if (existing != null && !existing.isHiddenPlaceholder) {
            // A Not confirmed send of ours, now read back: it went out.
            settleUnconfirmedSend(txId, myAddress)
            learnKeyFromStoredSetup(myAddress, contact.id, payloadHex, privateKey)
            ownSendsHandled.add(handledKey)
            return
        }
        if (isTombstoned(deleted, txId, blockTime)) return
        // A reaction's own transaction never has a row of its own (iOS isKnownReaction).
        if (existing == null && database.reactionDao().countByReactionTxId(txId, myAddress) > 0) {
            ownSendsHandled.add(handledKey)
            return
        }

        val plaintext = MessageProtocol.decryptSentMessage(payloadHex, privateKey, recipientKey, quantumSafeContext(privateKey, contact.id))
        if (plaintext != null) QuantumSafeLedger.noteIfSealed(txId, payloadHex)
        // a quantum-safe send whose chat key isn't learned here yet: left unsettled, read again once it is
        val waitsForKey = plaintext == null && QuantumSafeLedger.isSealedHex(payloadHex)
        if (waitsForKey) noteQuantumSafeWaiting(myAddress, contact.id, blockTime)
        if (plaintext == null) {
            // Not settled while the alias is shared: another chat may be the one that can open it.
            if (aliasIsShared) return
            if (!waitsForKey) ownSendsHandled.add(handledKey)
            if (existing != null) return
            insertMessageIfAbsent(
                MessageEntity(
                    id = txId,
                    contactId = contact.id,
                    walletAddress = myAddress,
                    type = MessageProtocol.TYPE_COMM,
                    direction = "sent",
                    plaintextBody = MessageEntity.SENT_VIA_OTHER_DEVICE_PLACEHOLDER,
                    encryptedPayload = payloadHex,
                    amountSompi = null,
                    blockTimestamp = blockTime,
                    isRead = true,
                    deliveryStatus = "sent",
                )
            )
            return
        }
        ownSendsHandled.add(handledKey)
        // A call message an older build sent: dropped like anyone else's (iOS 7c5c22e3).
        if (com.kachat.app.util.CallSignal.isCallSignal(plaintext)) return
        // Nor is a gift's note a message, to whoever it went (iOS bbb15042).
        if (com.kachat.app.services.covenants.KaspaGiftNote.isNote(plaintext)) return

        val edit = com.kachat.app.util.MessageEdit.parseOrNull(plaintext)
        val reaction = if (edit == null) MessageReaction.parseOrNull(plaintext) else null
        val poolEnvelope = if (edit == null && reaction == null) com.kachat.app.util.PaymentPoolProtocol.parse(plaintext) else null
        if (edit != null || reaction != null || poolEnvelope != null) {
            if (existing != null) dao.deleteById(txId, myAddress)
            when {
                edit != null -> applyIncomingEdit(edit, editorIsMe = true, contactId = contact.id, editTxId = txId, blockTime = blockTime, walletAddress = myAddress)
                // one read again never undoes what came after it (iOS e0b9b90f)
                reaction != null && ReactionOrder.isOutdated(
                    database.reactionDao().getReaction(reaction.targetTxId, myAddress, myAddress), ReactionOrder.timeOf(blockTime),
                ) -> Unit
                reaction != null && reaction.action == "add" -> upsertReaction(reaction.targetTxId, myAddress, contact.id, reaction.emoji, txId, blockTime, walletAddress = myAddress)
                reaction != null -> removeReaction(reaction.targetTxId, myAddress, walletAddress = myAddress)
                poolEnvelope is com.kachat.app.util.PaymentPoolProtocol.Envelope.Notice -> handlePaymentNotice(
                    myAddress = myAddress,
                    contact = contact,
                    notice = poolEnvelope.content,
                    noticeTxId = txId,
                    blockTime = blockTime,
                    isOutgoing = true,
                    plaintext = plaintext,
                )
                // our own Send Dollars notice, read back: the bubble this device doesn't have
                poolEnvelope is com.kachat.app.util.PaymentPoolProtocol.Envelope.TokenNotice -> handleTokenPaymentNotice(
                    myAddress = myAddress,
                    contact = contact,
                    notice = poolEnvelope.content,
                    noticeTxId = txId,
                    blockTime = blockTime,
                    isOutgoing = true,
                )
            }
            return
        }

        val row = MessageEntity(
            id = txId,
            contactId = contact.id,
            walletAddress = myAddress,
            type = MessageProtocol.TYPE_COMM,
            direction = "sent",
            plaintextBody = plaintext,
            encryptedPayload = payloadHex,
            amountSompi = null,
            blockTimestamp = blockTime,
            isRead = true,
            deliveryStatus = "sent",
        )
        // A send still in flight on this device: same text, so it is this one (iOS
        // updateOutgoingPendingMessageIfMatch). Otherwise its own finalize merges into this row.
        val provisional = (matchProvisionalOutgoing(contact.id, plaintext, blockTime) as? ProvisionalMatch.Exact)
            // a pending row only when it went out within 10 minutes of this copy (iOS 1c54aa68, audit 2026-12-10-3 M4)
            ?.takeIf { it.row.deliveryStatus != "pending" || PendingTakeover.isNear(it.row.blockTimestamp, blockTime) }
        if (provisional != null) upgradeProvisionalMessage(provisional.row, row) else insertMessage(row)
        // Went out in a chat with no handshake: a fresh import can find it again
        // (iOS addMessageToConversation -> ensureContactStash).
        contactNotesLazy.get().onMessageDelivered(contact.id)
    }

    /**
     * A push about one of our own sends, from another device of this seed (iOS
     * `addOutgoingMessageFromPush`): stored now, in the background. Its banner stays silent (see
     * the FCM service). A send made on this device is already stored by the time this looks.
     */
    fun noteOwnSentPush(txId: String) {
        val me = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        if (txId.isBlank()) return
        scope.launch {
            try {
                // A moment first: this device's own send may still be recording its txId (iOS).
                delay(OWN_SEND_PUSH_DELAY_MS)
                ingestOwnSentPush(me, txId)
            } catch (e: Exception) {
                Log.d("ChatRepository", "Own send ${txId.take(12)} not read from its push: ${e.message}")
            }
        }
    }

    private suspend fun ingestOwnSentPush(myAddress: String, txId: String) {
        if (walletManager.isLoggedOut) return
        if (database.messageDao().existsShown(txId, myAddress, MessageEntity.HIDDEN_PLACEHOLDERS)) return
        val privateKey = accountKey(myAddress) ?: return
        val restApi = networkService.kaspaRestApi.value ?: return
        val read = restApi.getTransactionPayload(txId)
        val payloadHex = read.payload?.takeIf { it.isNotEmpty() } ?: return
        val alias = MessageProtocol.parseCommPayload(payloadHex.hexToBytes())?.first ?: return
        val contacts = database.contactDao().getContactsByStatus("active", myAddress) +
            database.contactDao().getContactsByStatus("pending", myAddress)
        val owners = contacts.filter { contact ->
            if (contact.id == myAddress) return@filter false
            if (contact.myAlias?.trim() == alias) return@filter true
            val key = runCatching { KaspaAddress.decode(contact.id).second }.getOrNull() ?: return@filter false
            runCatching { KasiaCipher.deriveDeterministicAlias(privateKey, key, contextXOnlyPubKey = key) }.getOrNull() == alias
        }
        for (contact in owners) {
            val key = runCatching { KaspaAddress.decode(contact.id).second }.getOrNull() ?: continue
            fileOwnSend(
                myAddress, contact, txId, read.blockTime ?: System.currentTimeMillis(), payloadHex, key, privateKey,
                aliasIsShared = owners.size > 1,
                deleted = database.contactDao().getDeletedContact(contact.id, myAddress),
            )
        }
    }

    /** A pushed message that turned out not to be for this account is not looked for again. */
    fun forgetPushedMessage(txId: String) {
        val me = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() } ?: return
        pushedMessageQueue.remove(me, setOf(txId))
    }

    // MARK: - Incoming 1:1 photos (iOS d1844582, ContactsManager.photosUnlockDate)

    /**
     * The one rule for photos from someone, with no setting to change it and no way to reveal one
     * early: hidden until you have both sent a message and 10 minutes have passed. Null until both
     * of you have. Kept once known, so trimming old messages can't hide their photos again.
     */
    fun photosUnlockAt(contactId: String): Flow<Long?> = scopedToActiveAccount(
        { address ->
            database.messageDao().getPhotoUnlockTimes(contactId, address).map { times ->
                photoUnlockStore.unlockAt(address, contactId)
                    ?: photosUnlockTime(times.firstSent, times.firstReceived)?.also { photoUnlockStore.store(address, contactId, it) }
            }
        },
        null,
    )

    /**
     * [myAddress] is passed down from [syncContextualMessages] rather than re-read here via
     * `walletManager.getAddress()` — if the user switched the active account mid-sync, a fresh
     * read here would stamp this message under the NEW account even though [contact] belongs
     * to the account the sync actually started with. [privateKey] is that account's own key
     * (checked by the caller, [accountKey]) for the same reason.
     */
    private suspend fun processContextualMessage(
        myAddress: String, contact: ContactEntity, message: ContextualMessageIndexerResponse, privateKey: ByteArray,
        /** The input's signature already proved the sender (the inbox block scan). */
        @Suppress("UNUSED_PARAMETER") senderProven: Boolean = false,
    ) {
        // Rejected in Message Requests: nothing they send is kept, until the user writes to them.
        if (contact.id != myAddress && chatRequestStore.isBlocked(contact.id)) return
        val encryptedBytes = decodeContextualMessagePayload(message.messagePayload)
        val encryptedMessage = KasiaCipher.EncryptedMessage.fromBytes(encryptedBytes) ?: return
        // Decryption only needs our own private key + the ephemeral key embedded in the
        // message itself (ECDH) — the sender's static pubkey is never required here. A quantum-safe one is opened
        // first, with the chat's key (iOS `decryptContextualMessage(counterpart:)`).
        val plaintext = try {
            MessageProtocol.decrypt(encryptedMessage, privateKey, quantumSafeContext(privateKey, contact.id.takeIf { it != myAddress }))
        } catch (e: MessageProtocol.WaitingForKeyException) {
            // its chat's setup isn't read here yet: read again once it is (refetchAfterQuantumSafeKey)
            noteQuantumSafeWaiting(myAddress, contact.id, message.blockTime)
            throw e
        }
        QuantumSafeLedger.noteIfSealed(message.txId, message.messagePayload)
        // they wrote: a "no quantum-safe key" answer about them is asked again next time (they may have just updated)
        if (contact.id != myAddress) runCatching { quantumSafeKeysLazy.get().forgetNone(contact.id) }

        // An edit is never a bubble either: it changes the message it names (if the editor sent
        // that message) and is otherwise dropped - see [applyIncomingEdit]. Checked before the
        // reaction intercept, exactly like iOS's addMessageToConversation.
        val edit = com.kachat.app.util.MessageEdit.parseOrNull(plaintext)
        if (edit != null) {
            applyIncomingEdit(
                edit = edit,
                // Self-chat aside, an edit arriving on this stream was sent by the contact.
                editorIsMe = contact.id == myAddress,
                contactId = contact.id,
                editTxId = message.txId,
                blockTime = message.blockTime,
                walletAddress = myAddress
            )
            // counts as handled only once its target is here (iOS 1c54aa68)
            if (database.messageDao().exists(edit.targetTxId, myAddress)) handledSideTxIds.note(myAddress, message.txId)
            return
        }

        // Reactions are never shown as their own chat bubble - just attached to the message they
        // target - so intercept and route to the reactions table before a MessageEntity is ever
        // created for this tx. The sender of an incoming reaction is always this contact.
        val reaction = MessageReaction.parseOrNull(plaintext)
        if (reaction != null) {
            // none on K's own rows (iOS 7d3fc478, audit 2026-12-07-4 M1)
            if (isLocalRow(reaction.targetTxId, myAddress)) {
                handledSideTxIds.note(myAddress, message.txId)
                return
            }
            // Only a change is written (audit 2026-11-25 S11): a reaction never becomes a message
            // row, so every fetch whose rewind window covers it reads it again, and each write
            // re-ran the open thread's and the chat list's reaction queries.
            val stored = database.reactionDao().getReaction(reaction.targetTxId, myAddress, contact.id)
            // one read again never undoes what came after it (iOS e0b9b90f, audit 2027-01-02)
            if (ReactionOrder.isOutdated(stored, ReactionOrder.timeOf(message.blockTime))) {
                handledSideTxIds.note(myAddress, message.txId)
                return
            }
            if (reaction.action == "add") {
                val same = stored != null && stored.reactionTxId == message.txId && stored.emoji == reaction.emoji &&
                    stored.deliveryStatus == "sent" && stored.contactId == contact.id
                if (!same) {
                    upsertReaction(reaction.targetTxId, contact.id, contact.id, reaction.emoji, message.txId, message.blockTime, walletAddress = myAddress)
                }
            } else if (stored != null) {
                removeReaction(reaction.targetTxId, contact.id, walletAddress = myAddress)
            }
            countReaction(myAddress, contact.id, reaction.targetTxId, message.txId, message.blockTime, isAdded = reaction.action == "add")
            // noted only once it's dealt with (iOS 1c54aa68)
            handledSideTxIds.note(myAddress, message.txId)
            return
        }

        // Payment-pool envelopes are never bubbles. A payment_notice may file the payment it
        // names in this chat (a chat payment sent From a spending address - iOS 927322b);
        // addr_pool and addr_pool_request are retired and dropped (iOS 6333dd3).
        val poolEnvelope = com.kachat.app.util.PaymentPoolProtocol.parse(plaintext)
        if (poolEnvelope != null) {
            if (poolEnvelope is com.kachat.app.util.PaymentPoolProtocol.Envelope.Notice) {
                handlePaymentNotice(
                    myAddress = myAddress,
                    contact = contact,
                    notice = poolEnvelope.content,
                    noticeTxId = message.txId,
                    blockTime = message.blockTime,
                    // Self-chat aside, a notice arriving on this stream was sent by the contact.
                    isOutgoing = contact.id == myAddress,
                    plaintext = plaintext
                )
            } else if (poolEnvelope is com.kachat.app.util.PaymentPoolProtocol.Envelope.TokenNotice) {
                // a contact's Send Dollars (iOS 5b7c772c, MESSAGING.md "Token Payments in a Chat")
                handleTokenPaymentNotice(
                    myAddress = myAddress,
                    contact = contact,
                    notice = poolEnvelope.content,
                    noticeTxId = message.txId,
                    blockTime = message.blockTime,
                    isOutgoing = contact.id == myAddress,
                )
            }
            return
        }

        // A gift's note to oneself is never a bubble (iOS bbb15042, MESSAGING.md "Kaspa Gifts"). One of
        // ours, given from another phone or before the words were typed in here, can then come back from
        // here; from anyone else it's a forgery, dropped too.
        if (com.kachat.app.services.covenants.KaspaGiftNote.isNote(plaintext)) {
            handledSideTxIds.note(myAddress, message.txId)
            if (contact.id == myAddress) {
                com.kachat.app.services.covenants.KaspaGiftNote.parse(plaintext)?.let { kaspaGiftsLazy.get().noteOwn(it, message.blockTime) }
            }
            return
        }

        // KaChat has no calls (iOS 7c5c22e3): another client's call messages (call_invite,
        // call_request, call_response, call_end) are dropped here, before they can become a
        // bubble, an unread or a notification.
        if (com.kachat.app.util.CallSignal.isCallSignal(plaintext)) {
            handledSideTxIds.note(myAddress, message.txId)
            return
        }

        // Older than Message Retention keeps: opened (it may carry the chat's key), never filed again to be pruned again, as
        // our own sends are read (iOS applyMessageRetention). Only a rewind reads this far back.
        val retentionCutoff = settingsRepository.backupRetention.first().cutoffMillis(System.currentTimeMillis())
        if (retentionCutoff != null && message.blockTime in 1 until retentionCutoff) return

        val backfill = isBackfill(message.blockTime, myAddress, contact.id)
        // A later-arriving part of a long voice note or multi-part photo (iOS 7c5c22e3): the
        // note is one message, so only its first part to arrive counts as unread and notifies.
        val laterPart = contact.id != myAddress && isLaterMediaPart(contact.id, myAddress, message.txId, plaintext, message.blockTime)
        val row = MessageEntity(
            id = message.txId,
            contactId = contact.id,
            walletAddress = myAddress,
            type = MessageProtocol.TYPE_COMM,
            // Self-chat: a note you sent to yourself is outgoing on every device (decryption
            // already scopes the by-sender(self) query to your own self->self messages).
            direction = if (contact.id == myAddress) "sent" else "received",
            plaintextBody = plaintext,
            encryptedPayload = message.messagePayload,
            amountSompi = null,
            blockTimestamp = message.blockTime,
            // Read when it's backfilled history OR the user is looking at this thread
            // right now - watching a message arrive must not leave an unread badge.
            isRead = backfill || laterPart || notificationHelper.isViewingContact(contact.id)
        )
        // Never over a row another fetch filed meanwhile (audit 2026-11-25 S12): a pull-to-refresh,
        // an opened chat or a push's fetch racing this one wrote it back unread after the chat had
        // been opened. Only a hidden placeholder ("[Encrypted message]") is replaced, keeping a
        // read mark it had (iOS c130dc1).
        if (!insertMessageIfAbsent(row)) {
            val stored = database.messageDao().getById(row.id, myAddress) ?: return
            if (!stored.isHiddenPlaceholder) return
            insertMessage(row.copy(isRead = row.isRead || stored.isRead))
        }
        // Nothing about a sender being checked shows (iOS 47463893, owner 2026-12-17: the background
        // sender check and its "Sender not verified" are gone).

        val replyContent = MessageReply.parseOrNull(plaintext)
        // A reply to a message this device never received is the one signal that a message was
        // missed; act on it rather than leave a quote that opens onto nothing.
        if (replyContent != null && replyContent.replyToId.isNotEmpty()) {
            recoverMissingReplyOriginal(contact.id, replyContent.replyToId, message.blockTime, force = false)
        }
        // A part of a photo or voice note: if the rest still hasn't come in a minute, it's
        // fetched again once (iOS 1e8a5e22, audit 2026-12-06 L20).
        if (contact.id != myAddress) {
            scheduleIncompletePartGroupRecheck(myAddress, contact, message.txId, plaintext, message.blockTime)
        }
        // Title above is already the contact's name, so the body doesn't repeat it. One rule with
        // the FCM handler (dmNotificationText): a video or other file is "Sent a video" / "Sent a
        // file", never its JSON (audit AND-007).
        val notificationText = com.kachat.app.util.dmNotificationText(plaintext, notificationHelper.dmNotificationLabels())
        // The remote push is the only banner source while push is active, foreground or
        // background - see PushState. Only a device with no push at all banners from here.
        // Nor a banner for one the chat won't show (a hidden placeholder, iOS c130dc1).
        // While the app is open it banners what it finds itself (iOS 428a797b `InAppBanner`).
        if (!backfill && notificationHelper.mayBannerLocally(pushState.isActive, message.blockTime) &&
            !MessageEntity.isHiddenPlaceholder(plaintext) && !laterPart &&
            !notifyAsMessageRequest(contact, myAddress, message.txId)
        ) {
            notificationHelper.show(
                contactId = contact.id,
                title = contact.displayName,
                text = notificationText,
                notificationOverride = ContactNotificationMode.fromName(contact.notificationOverride),
                dedupeTxId = message.txId
            )
        } else if (laterPart) {
            // Claimed, so a racing push for it can't ring either.
            notificationHelper.claimWithoutNotifying(message.txId)
        }
    }

    // MARK: - Incomplete multi-part recovery (iOS 1e8a5e22, audit 2026-12-06 L20)

    /** Multi-part photos and voice notes this session has already scheduled a re-check for; at
     *  most [PartGroupRecheck.MAX_TRACKED] (audit 2026-12-07 L1). */
    private val partGroupRecheckScheduled = java.util.Collections.synchronizedSet(HashSet<String>())

    /** Cursor rewinds this session per "account|contact", capped at
     *  [PartGroupRecheck.MAX_REWINDS_PER_CONTACT] (audit 2026-12-07 L1); shared with reply-original
     *  recovery ([mayRewindForRecovery], iOS 65001a63 `recoveryRewinds`). */
    private val partGroupRewinds = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * A part of a multi-part photo or voice note from [contact] just came in. A minute later, if
     * the store still lacks some of its parts, the contact's cursors go back to a few minutes before
     * its earliest part and that one chat is fetched again, so a part a read skipped comes again
     * (txId dedupe makes the overlap free). Once per note per session, and only for parts mined
     * within a week ([PartGroupRecheck]). Mirrors iOS `scheduleIncompletePartGroupRecheck`.
     *
     * Any sender could make one rewind and re-sync per distinct part tag, and the tags were kept
     * without bound (audit 2026-12-07 L1): now a few rewinds per contact per session, none for a
     * Message Request, and a bounded set.
     */
    private fun scheduleIncompletePartGroupRecheck(myAddress: String, contact: ContactEntity, txId: String, plaintext: String, blockTime: Long) {
        val contactId = contact.id
        val tag = com.kachat.app.util.VoicePartTag.sniff(plaintext) ?: return
        if (!PartGroupRecheck.isRecent(blockTime, System.currentTimeMillis())) return
        val contactKey = "$myAddress|${contactId.lowercase()}"
        if (!PartGroupRecheck.mayRewind(partGroupRewinds[contactKey] ?: 0)) return
        val added = synchronized(partGroupRecheckScheduled) {
            partGroupRecheckScheduled.size < PartGroupRecheck.MAX_TRACKED &&
                partGroupRecheckScheduled.add("$contactKey|${tag.id}|${tag.count}")
        }
        if (!added) return
        scope.launch {
            try {
                delay(PartGroupRecheck.DELAY_MS)
                if (!isActiveWalletAddress(myAddress)) return@launch
                // Not for someone who wrote first and isn't accepted (audit 2026-12-07 L1).
                if (isMessageRequest(contact, myAddress)) return@launch
                val others = database.messageDao().findReceivedMatching(
                    contactId, myAddress, txId, "%\"id\":\"${tag.id}\"%",
                    fromBlockTime = blockTime - MEDIA_PART_WINDOW_MS, toBlockTime = blockTime + MEDIA_PART_WINDOW_MS,
                )
                val otherTags = others.mapNotNull { com.kachat.app.util.VoicePartTag.sniff(it.plaintextBody) }
                val missing = PartGroupRecheck.missingParts(tag, otherTags)
                if (missing == 0) return@launch
                val earliest = others
                    .filter { row -> com.kachat.app.util.VoicePartTag.sniff(row.plaintextBody)?.let { it.id == tag.id && it.count == tag.count } == true }
                    .map { it.blockTimestamp }
                    .filter { it > 0 }
                    .fold(blockTime) { a, b -> minOf(a, b) }
                // Not while a sync is running: its fetches read the cursors this is about to move.
                var waited = 0
                while (syncMutex.isLocked && waited < PartGroupRecheck.SYNC_WAIT_STEPS) {
                    delay(PartGroupRecheck.SYNC_WAIT_STEP_MS)
                    waited++
                }
                if (!isActiveWalletAddress(myAddress)) return@launch
                val api = networkService.indexerApi.value ?: return@launch
                // Counted when it happens: the contact's few rewinds this session (audit 2026-12-07 L1).
                val rewinds = partGroupRewinds.merge(contactKey, 1) { a, b -> a + b } ?: 1
                if (!PartGroupRecheck.mayRewind(rewinds - 1)) return@launch
                Log.i("ChatRepository", "A multi-part message from ${contactId.takeLast(10)} is still missing $missing part(s) - rewinding to fetch them")
                database.messageDao().rewindMessageSyncCursors(contactId, myAddress, PartGroupRecheck.rewindFloor(earliest))
                syncContextualMessages(myAddress, api, onlyContactIds = setOf(contactId))
            } catch (e: Exception) {
                Log.w("ChatRepository", "Re-fetching a multi-part message from ${contactId.takeLast(8)} failed", e)
            }
        }
    }

    /** True when [plaintext] is a part of a long voice note or multi-part photo from [contactId]
     *  and another part of it is already here (iOS 7c5c22e3 `VoicePartGrouping.isLaterPart`). */
    private suspend fun isLaterMediaPart(contactId: String, myAddress: String, txId: String, plaintext: String, blockTime: Long): Boolean {
        val tag = com.kachat.app.util.VoicePartTag.sniff(plaintext) ?: return false
        // The parts of one note go out together: only that day's received rows are searched, not
        // every earlier photo and voice note of the chat (audit 2026-11-25 S16).
        val others = database.messageDao().findReceivedMatching(
            contactId, myAddress, txId, "%\"id\":\"${tag.id}\"%",
            fromBlockTime = blockTime - MEDIA_PART_WINDOW_MS, toBlockTime = blockTime + MEDIA_PART_WINDOW_MS,
        )
        if (others.isEmpty()) return false
        val probe = MessageEntity(
            id = txId, contactId = contactId, walletAddress = myAddress, type = MessageProtocol.TYPE_COMM,
            direction = "received", plaintextBody = plaintext, encryptedPayload = "", amountSompi = null, blockTimestamp = 0,
        )
        return com.kachat.app.util.VoicePartGrouping.isLaterPart(probe, others, ChatMessagePartAccessors)
    }

    /**
     * A `payment_notice` in a 1:1 chat (iOS `handlePaymentNotice`, MESSAGING.md "Chat Payments
     * From a Spending Address") - theirs (they paid us From a spending address, a plain transfer
     * we can't place on its own) or our own read back on another device. It names a payment to
     * the receiving side's chatting address; anything else (an old app's payment to one of our
     * former pool addresses) is dropped silently (XP-023). The payment becomes a payment bubble
     * in this chat, with its memo. Deduped by the payment's txId, so a later payment sync finds
     * it present and does nothing.
     *
     * Any contact can send a notice naming any public txid (IOS-083), so a received one is
     * checked on chain BEFORE anything is filed ([checkNoticeOnChain]): the tx must pay our
     * chatting address exactly the amount, carry no payload (a plain transfer) and be paid by
     * none of our own addresses ([ownAddressesForNotices]) and nobody we know as another contact.
     * Only a plain transfer from an unknown address that is none of ours and that landed in the
     * self-chat may move into the chat ([isClaimableSelfChatPayment]); another
     * chat's payment, a message, or anything sent by us is never touched - the filing itself
     * can only add a row ([MessageDao.insertIfAbsent]) or move a self-chat payment
     * ([MessageDao.claimSelfChatPayment]), never replace one.
     */
    private suspend fun handlePaymentNotice(
        myAddress: String,
        contact: ContactEntity,
        notice: com.kachat.app.util.PaymentPoolProtocol.PaymentNoticeContent,
        noticeTxId: String,
        blockTime: Long,
        isOutgoing: Boolean,
        plaintext: String,
    ) {
        val txId = com.kachat.app.util.PaymentPoolProtocol.noticeTxId(notice.txId) ?: return
        // never more than all the Kaspa there is (iOS 3404f8b7, audit 2026-12-29)
        if (!com.kachat.app.util.PaymentNoticeProof.isRealAmount(notice.amountSompi)) return
        val paidAddress = if (isOutgoing) contact.id else myAddress
        if (!notice.address.trim().equals(paidAddress, ignoreCase = true)) {
            Log.i("ChatRepository", "Dropped payment_notice ${txId.take(12)} - not a payment to the chatting address")
            return
        }
        val memo = com.kachat.app.util.PaymentPoolProtocol.noticeMemo(notice.memo)
        // A raised fee's notice names the try it took the place of: that one never lands (iOS 75f61141, audit 2026-12-20 M1). A
        // received notice's word holds only for that person's own notices: a contact naming someone else's payment can't hide it.
        val lostScope = if (isOutgoing) null else contact.id
        val replaced = notice.replaces?.let { com.kachat.app.util.PaymentPoolProtocol.noticeTxId(it) }?.takeIf { it != txId }
        if (com.kachat.app.services.LostPaymentTries.noted(appContext, myAddress, txId, replaced, lostScope, blockTime)) {
            Log.i("ChatRepository", "Dropped payment_notice ${txId.take(12)} - a try whose fee was raised")
            return
        }
        if (replaced != null) scope.launch { dropReplacedTryBubble(replaced, isOutgoing, contact.id, myAddress) }
        // The chain check is a network round trip - in the background, so a sync is never held
        // up by it (iOS runs the whole filing in a Task). One chain per payment at a time
        // ([noticeChains], audit 2026-11-25 S3): the notice is read again on every fetch whose
        // rewind window still covers it.
        launchNoticeChain(myAddress, txId) {
            try {
                fileCheckedPaymentNotice(myAddress, contact, notice, txId, memo, noticeTxId, blockTime, isOutgoing, plaintext)
            } catch (e: Exception) {
                Log.d("ChatRepository", "payment_notice ${txId.take(12)} not filed: ${e.message}")
            }
        }
    }

    /** The bubble a replaced try's notice filed in this chat goes: on the payee's side only one a notice from this same person
     *  filed, on the payer's only their own payment row in this chat (iOS 75f61141 `dropReplacedTryBubble`). */
    private suspend fun dropReplacedTryBubble(replaced: String, isOutgoing: Boolean, contactId: String, myAddress: String) {
        if (!isActiveWalletAddress(myAddress)) return
        val row = database.messageDao().getById(replaced, myAddress) ?: return
        if (row.type != "pay" || (row.direction == "sent") != isOutgoing || !row.contactId.equals(contactId, ignoreCase = true)) return
        if (!isOutgoing && !noticeBubbleStore.isNoticeBubble(myAddress, replaced)) return
        noticeBubbleStore.unmark(myAddress, replaced)
        noticeBubbleStore.forgetClaim(myAddress, replaced)
        deleteMessage(replaced, walletAddress = myAddress)
        Log.i("ChatRepository", "Removed payment bubble ${replaced.take(12)} - its fee was raised")
    }

    /** The payment notices whose chain check runs, or is done - see [launchNoticeChain]. */
    private val noticeChains = NoticeChainGate()

    /**
     * Runs [chain] for the payment [paymentTxId] names unless one runs already, or one settled it
     * (audit S3). A chain that leaves only this notice's unverified bubble may run again a minute
     * on, when the notice is read again.
     */
    private fun launchNoticeChain(myAddress: String, paymentTxId: String, chain: suspend () -> Unit) {
        val key = "${myAddress.lowercase()}|$paymentTxId"
        if (!noticeChains.tryStart(key)) return
        scope.launch {
            var settled = false
            try {
                chain()
                val row = database.messageDao().getById(paymentTxId, myAddress)
                settled = !(row != null && row.type == "pay" && row.direction == "received" && row.deliveryStatus == "warning")
            } finally {
                noticeChains.finish(key, settled)
            }
        }
    }

    private suspend fun fileCheckedPaymentNotice(
        myAddress: String,
        contact: ContactEntity,
        notice: com.kachat.app.util.PaymentPoolProtocol.PaymentNoticeContent,
        txId: String,
        memo: String?,
        noticeTxId: String,
        blockTime: Long,
        isOutgoing: Boolean,
        plaintext: String,
    ) {
        if (!isActiveWalletAddress(myAddress)) return
        val dao = database.messageDao()
        val existing = dao.getById(txId, myAddress)
        if (existing != null) {
            if ((existing.direction == "sent") == isOutgoing && existing.contactId.equals(contact.id, ignoreCase = true)) {
                // already in this chat; one filed unverified gets its chain check again
                if (isOutgoing || existing.type != "pay" || existing.deliveryStatus != "warning") return
                val check = checkNoticeOnChain(myAddress, txId, notice.amountSompi, contact.id, blockTime)
                // still unknown to the explorer, or never accepted, a day on: it won't be (M2)
                val giveUp = check is NoticeCheck.Invalid ||
                    com.kachat.app.util.PaymentNoticeProof.shouldGiveUp(check, existing.blockTimestamp, System.currentTimeMillis())
                if (check is NoticeCheck.Valid) {
                    if (isActiveWalletAddress(myAddress)) {
                        dao.confirmUnverifiedPayment(
                            id = txId, walletAddress = myAddress, contactId = existing.contactId,
                            body = noticeBubbleText(notice.amountSompi, memo, isOutgoing = false),
                            amountSompi = notice.amountSompi
                        )
                    }
                } else if (giveUp && isActiveWalletAddress(myAddress)) {
                    // the claim was false: its unverified bubble goes (a real payment under
                    // that txid is filed where it belongs by the next payment fetch; iOS 566b4ef)
                    // - only while it is still this notice's unverified bubble after the await
                    // (iOS df1ecfb), and it stops being a notice bubble
                    val again = dao.getById(txId, myAddress)
                    if (again != null && again.contactId.equals(existing.contactId, ignoreCase = true) &&
                        again.type == "pay" && again.direction == "received" && again.deliveryStatus == "warning" &&
                        dao.deleteUnverifiedPayment(txId, myAddress, again.contactId) > 0
                    ) {
                        noticeBubbleStore.unmark(myAddress, txId)
                        val reason = (check as? NoticeCheck.Invalid)?.reason ?: "still not on chain"
                        Log.i("ChatRepository", "Removed unverified payment_notice bubble ${txId.take(12)} - $reason")
                    }
                }
                return
            }
            if (isOutgoing || !isClaimableSelfChatPayment(existing, myAddress)) {
                Log.i("ChatRepository", "Dropped payment_notice ${txId.take(12)} - it names a message that isn't an unclaimed self-chat payment")
                return
            }
        }
        // A chat deleted since stays deleted for anything sent before the deletion - the same
        // check every other path makes for this chat (1bf5e4b3), keyed by the payment's txId.
        if (isTombstoned(database.contactDao().getDeletedContact(contact.id, myAddress), txId, blockTime)) return

        if (isOutgoing) {
            // our own notice on another device: the outgoing bubble, if this device has none
            fileNoticeBubble(myAddress, contact, notice, txId, memo, noticeTxId, blockTime, isOutgoing = true,
                status = "sent", moving = null, plaintext = plaintext)
            return
        }
        // A genuine notice can outrun the explorer (its payment not indexed, or not accepted yet):
        // asked again a few times before it is filed unverified (M1, M2).
        var check = checkNoticeOnChain(myAddress, txId, notice.amountSompi, contact.id, blockTime)
        for (wait in com.kachat.app.util.PaymentNoticeProof.RECHECK_DELAYS_MS) {
            if (check !is NoticeCheck.Unknown) break
            kotlinx.coroutines.delay(wait)
            if (!isActiveWalletAddress(myAddress)) return
            check = checkNoticeOnChain(myAddress, txId, notice.amountSompi, contact.id, blockTime)
        }
        when (check) {
            is NoticeCheck.Valid -> {
                // Placement again, after the await (iOS fca61dc): another notice for the same txid
                // may have claimed it meanwhile (first notice wins), or the record may have appeared.
                if (!isActiveWalletAddress(myAddress)) return
                val current = dao.getById(txId, myAddress)
                if (current != null && !isClaimableSelfChatPayment(current, myAddress)) {
                    Log.i("ChatRepository", "Dropped payment_notice ${txId.take(12)} - claimed or filed while it was checked")
                    return
                }
                fileNoticeBubble(myAddress, contact, notice, txId, memo, noticeTxId, blockTime, isOutgoing = false,
                    status = "sent", moving = current, plaintext = plaintext)
            }
            is NoticeCheck.Invalid ->
                Log.i("ChatRepository", "Dropped payment_notice ${txId.take(12)} - ${check.reason}")
            is NoticeCheck.Unknown -> {
                // no chain answer: never move a record on an unchecked claim; with nothing stored
                // yet, show it marked unverified (checked again when the notice is read again).
                // After the await: still this wallet, and still nothing stored under that txid
                // (iOS 364e680, IOS-090).
                if (existing != null || !isActiveWalletAddress(myAddress)) return
                if (dao.getById(txId, myAddress) != null) return
                fileNoticeBubble(myAddress, contact, notice, txId, memo, noticeTxId, blockTime, isOutgoing = false,
                    status = "warning", moving = null, plaintext = plaintext)
            }
        }
    }

    /**
     * A stored row a received notice may claim (iOS `isClaimableSelfChatPayment`): an incoming
     * payment that sits in the self-chat - a plain transfer from an address that is no contact of
     * ours ([processPayment]'s "From: <address>" row) - and none of our own
     * ([ownAddressesForNotices]).
     */
    private suspend fun isClaimableSelfChatPayment(row: MessageEntity, myAddress: String): Boolean {
        if (row.type != "pay" || row.direction != "received") return false
        if (!row.contactId.equals(myAddress, ignoreCase = true)) return false
        val sender = row.plaintextBody?.substringAfterLast("\nFrom: ", "")?.trim().orEmpty()
        if (sender.isEmpty() || sender.lowercase() in ownAddressesForNotices(myAddress)) return false
        return !isKnownContact(sender, myAddress)
    }

    /**
     * Every address this phone knows as the person's own, lowercased (iOS
     * `ownAddressesForNotices`): the chatting address, every revealed spending address and every
     * saved account's chatting address. A transfer from any of them is the person moving their own
     * money, which no contact's notice may ever claim (IOS-083). Off the main thread: a spending
     * index not derived yet costs a seed derivation.
     */
    private suspend fun ownAddressesForNotices(myAddress: String): Set<String> =
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            val own = HashSet<String>()
            runCatching { walletManager.allSpendingAddresses() }.getOrDefault(emptyList())
                .forEach { own.add(it.trim().lowercase()) }
            own.add(myAddress.trim().lowercase())
            runCatching { walletManager.getAllAccounts() }.getOrDefault(emptyList())
                .forEach { own.add(it.address.trim().lowercase()) }
            // every spending address this phone derived for any of its accounts, saved ones
            // included (run 10: B's Address #2 topping up A's chatting address is ours too; iOS 566b4ef)
            runCatching { walletManager.allCachedSpendingAddresses() }.getOrDefault(emptyList())
                .forEach { own.add(it.trim().lowercase()) }
            own.remove("")
            own
        }

    /** A contact of this wallet (any status), matched like iOS `getContact(byAddress:)`. */
    private suspend fun isKnownContact(address: String, myAddress: String): Boolean {
        val dao = database.contactDao()
        return dao.getContact(address, myAddress) != null ||
            dao.getContact(address.trim().lowercase(), myAddress) != null
    }

    /** Files a notice's payment bubble (iOS `fileNoticeBubble`): a new row only - an existing one
     *  is never replaced - or, with [moving], that self-chat payment moved into this chat. */
    private suspend fun fileNoticeBubble(
        myAddress: String,
        contact: ContactEntity,
        notice: com.kachat.app.util.PaymentPoolProtocol.PaymentNoticeContent,
        txId: String,
        memo: String?,
        noticeTxId: String,
        blockTime: Long,
        isOutgoing: Boolean,
        status: String,
        moving: MessageEntity?,
        plaintext: String,
    ) {
        if (!com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(contact.id)) {
            Log.i("ChatRepository", "Dropped a message from the other network")
            return
        }
        // Deleted on this device stays deleted when the notice is read again (iOS d7c56280
        // DeletedMessageLog; filed here, not through insertMessage).
        if (com.kachat.app.services.DeletedMessageLog.contains(appContext, txId, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, myAddress)) return
        // its fee was raised while its chain was asked: the newer try's notice came meanwhile
        if (com.kachat.app.services.LostPaymentTries.isLost(appContext, myAddress, txId, if (isOutgoing) null else contact.id)) return
        if (!admitsRow(contact.id, myAddress, txId, blockTime)) return
        // A received claim the chain hasn't confirmed shows WITHOUT its amount, as an unverified
        // token notice does (audit M2): anyone can name a made-up txid and any amount.
        val unverified = !isOutgoing && status == "warning"
        val text = if (unverified) com.kachat.app.util.PaymentPoolProtocol.tokenUnverifiedText(KaspaUnit.symbol)
            else noticeBubbleText(notice.amountSompi, memo, isOutgoing)
        val backfill = isBackfill(blockTime, myAddress, contact.id)
        val isRead = isOutgoing || backfill || moving?.isRead == true || notificationHelper.isViewingContact(contact.id)
        val dao = database.messageDao()
        // A received notice's bubble is that notice's to confirm (its chain check): the generic
        // payment sync leaves it alone ([processPayment]; iOS df1ecfb, IOS-083 run 11).
        if (!isOutgoing) noticeBubbleStore.mark(myAddress, txId)
        if (moving != null) {
            val moved = dao.claimSelfChatPayment(
                id = txId, walletAddress = myAddress, selfChatId = moving.contactId, contactId = contact.id,
                body = text, amountSompi = notice.amountSompi, blockTimestamp = blockTime, isRead = isRead
            )
            if (moved == 0) {
                Log.i("ChatRepository", "Dropped payment_notice ${txId.take(12)} - the payment was claimed already")
                return
            }
            Log.i("ChatRepository", "Moved payment ${txId.take(12)} from the self-chat into its chat")
        } else {
            val inserted = dao.insertIfAbsent(
                MessageEntity(
                    id = txId,
                    contactId = contact.id,
                    walletAddress = myAddress,
                    type = "pay",
                    direction = if (isOutgoing) "sent" else "received",
                    plaintextBody = text,
                    encryptedPayload = "",
                    amountSompi = if (unverified) null else notice.amountSompi,
                    blockTimestamp = blockTime,
                    isRead = isRead,
                    deliveryStatus = status
                )
            )
            if (inserted == -1L) return
            // what it claimed, for the payment sync to check again (iOS 47463893 `noteNoticeClaim`, audit 2026-12-17-2 M4)
            if (unverified) noticeBubbleStore.noteClaim(myAddress, txId, notice.amountSompi, memo, blockTime)
        }
        Log.i("ChatRepository", "Payment ${txId.take(12)} filed in its chat from a payment_notice ($status)")
        if (isOutgoing) {
            // our payment to someone with a gift request waiting: Gifted at once (iOS 25ffbd54)
            if (status == "sent") runCatching { giftRequestsLazy.get().noteGift(contact.id, txId, notice.amountSompi, blockTime) }
            return
        }

        // Only a payment newly shown counts: one the payment sync already put in the self-chat
        // rang then. "Received payment" without the claimed amount, the push's wording (IOS-080);
        // the remote push is the only banner source while push is active (see PushState). An
        // unverified claim never rings (audit M2).
        if (!unverified && moving == null && !backfill && notificationHelper.mayBannerLocally(pushState.isActive, blockTime) &&
            !notifyAsMessageRequest(contact, myAddress, noticeTxId, isPayment = true)
        ) {
            notificationHelper.show(
                contactId = contact.id,
                title = contact.displayName,
                text = com.kachat.app.util.dmNotificationText(plaintext, notificationHelper.dmNotificationLabels()),
                notificationOverride = ContactNotificationMode.fromName(contact.notificationOverride),
                dedupeTxId = noticeTxId,
                received = receivedNotice(notice.amountSompi, contact.displayName, contact.id),
            )
        }
    }

    /** A chat payment in K's own banner (iOS f4e704f4 `InAppBanner.post(received:)`): checked by K, so its sender is named. */
    private fun receivedNotice(sompi: Long, name: String, person: String): com.kachat.app.services.ReceivedNotice =
        com.kachat.app.services.ReceivedWording.chatPayment(
            formatKas(sompi), KaspaUnit.symbol, name, person, isNamed = true,
            received = { com.kachat.app.util.tr(com.kachat.app.R.string.s561_received, it) },
        )

    private fun noticeBubbleText(amountSompi: Long, memo: String?, isOutgoing: Boolean): String {
        val formatted = formatKas(amountSompi)
        return if (isOutgoing) {
            com.kachat.app.util.PaymentPoolProtocol.sentNoticeText(formatted, KaspaUnit.symbol, memo)
        } else {
            com.kachat.app.util.PaymentPoolProtocol.receivedNoticeText(formatted, KaspaUnit.symbol, memo)
        }
    }

    /** The explorer's answer for [txId]: the transaction, or the verdict when there is none (a
     *  404 is a settled Unknown: the explorer has never seen it; audit M2). */
    private suspend fun fetchNoticeTransaction(txId: String): Pair<com.kachat.app.services.TransactionResponse?, NoticeCheck?> {
        val api = networkService.kaspaRestApi.value ?: return null to NoticeCheck.Unknown()
        return try {
            api.getTransactionWithInputAddresses(txId) to null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            null to NoticeCheck.Unknown(settled = e.code() == 404)
        } catch (e: Exception) {
            null to NoticeCheck.Unknown()
        }
    }

    /**
     * What the chain says about a received notice (iOS `checkNoticeOnChain`, plus Android's
     * payer rules, [com.kachat.app.util.PaymentNoticeProof.checkKas]): the tx is accepted, pays
     * our chatting address ([myAddress]) exactly [claimedSompi], carries no payload (a chat
     * payment or a message is never a notice's payment), none of its inputs is ours (any of
     * [ownAddressesForNotices]) or another contact's than [payer], and either an input is
     * [payer]'s or the notice (block time [noticeBlockTime]) came right after the payment.
     */
    private suspend fun checkNoticeOnChain(myAddress: String, txId: String, claimedSompi: Long, payer: String, noticeBlockTime: Long): NoticeCheck {
        val (tx, failed) = fetchNoticeTransaction(txId)
        if (tx == null) return failed ?: NoticeCheck.Unknown()
        // REST's amounts: a sum that isn't one can't equal the claim (iOS R6: no wrap-around
        // into a matching number)
        val paid = com.kachat.app.util.UtxoMath.restTotalOrNull(
            tx.outputs
                .filter { it.scriptPublicKeyAddress?.equals(myAddress, ignoreCase = true) == true }
                .map { it.amount }
        ) ?: return NoticeCheck.Invalid("its amounts don't add up")
        val inputs = tx.inputs.map { it.previousOutpointAddress }
        val payerAddress = payer.trim().lowercase()
        val otherContacts = inputs.mapNotNull { it?.trim()?.lowercase()?.takeIf { a -> a.isNotEmpty() && a != payerAddress } }
            .toSet()
            .filter { isKnownContact(it, myAddress) }
            .toSet()
        return com.kachat.app.util.PaymentNoticeProof.checkKas(
            paidSompi = paid,
            claimedSompi = claimedSompi,
            payload = tx.payload,
            isAccepted = tx.isAccepted,
            inputAddresses = inputs,
            own = ownAddressesForNotices(myAddress),
            otherContacts = otherContacts,
            payer = payer,
            paymentBlockTime = tx.blockTime,
            noticeBlockTime = noticeBlockTime,
        )
    }

    // MARK: - Token payments in a chat (Send Dollars, iOS 5b7c772c)
    //
    // A token transfer (kUSDT) is a covenant transaction with no chat payload, so the payee can't
    // tell which chat it belongs to. Right after it goes out, the payer's chatting address sends a
    // `token_payment_notice` in the 1:1 chat; the payer's bubble is made by the send flow
    // (TokenChatPayments.recordTokenPayment -> [insertOwnTokenBubble]), the payee's once the
    // notice checks out on chain (MESSAGING.md, "Token Payments in a Chat").

    /**
     * Our own token payment bubble ("Sent 12.50 kUSDT"), straight into the chat (iOS
     * `insertOwnTokenBubble`): a new row only, never one replacing another. A message deleted
     * here stays deleted when our own notice is read back (audit #8), and so does anything from
     * before a chat deletion. False when a row with [txId] was already stored (the payment was
     * recorded once already: no second notice); true otherwise, even when it stays deleted.
     */
    suspend fun insertOwnTokenBubble(myAddress: String, contactId: String, txId: String, text: String, blockTime: Long): Boolean {
        val dao = database.messageDao()
        if (dao.getById(txId, myAddress) != null) return false
        // deleted stays deleted, when our own notice is read back
        if (com.kachat.app.services.DeletedMessageLog.contains(appContext, txId, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, myAddress)) return true
        if (!admitsRow(contactId, myAddress, txId, blockTime)) return true
        val inserted = dao.insertIfAbsent(
            MessageEntity(
                id = txId,
                contactId = contactId,
                walletAddress = myAddress,
                type = "pay",
                direction = "sent",
                plaintextBody = text,
                encryptedPayload = "",
                // a token amount, never sompi: the bubble reads it from the text
                amountSompi = null,
                blockTimestamp = blockTime,
                isRead = true,
                deliveryStatus = "sent",
            )
        )
        return inserted != -1L
    }

    /**
     * Android only, once per install: KaChat 5.3 b1 knew no `token_payment_notice` (kUSDT came
     * after it), so one it read was stored as a bubble showing its JSON. Every payment-pool
     * envelope still stored as a row is removed and handled now as it would be today: a token
     * notice files its payment in the chat, the retired pool messages are dropped. iOS never had
     * such rows (it shipped the notice and its parsing together).
     */
    suspend fun repairStoredPoolEnvelopes() {
        val dao = database.messageDao()
        for (row in dao.getPossiblePoolEnvelopeRows()) {
            val envelope = com.kachat.app.util.PaymentPoolProtocol.parse(row.plaintextBody) ?: continue
            dao.deleteById(row.id, row.walletAddress)
            val contact = database.contactDao().getContact(row.contactId, row.walletAddress) ?: continue
            val isOutgoing = row.direction == "sent"
            when (envelope) {
                is com.kachat.app.util.PaymentPoolProtocol.Envelope.Notice -> handlePaymentNotice(
                    myAddress = row.walletAddress, contact = contact, notice = envelope.content,
                    noticeTxId = row.id, blockTime = row.blockTimestamp, isOutgoing = isOutgoing,
                    plaintext = row.plaintextBody ?: "",
                )
                is com.kachat.app.util.PaymentPoolProtocol.Envelope.TokenNotice -> handleTokenPaymentNotice(
                    myAddress = row.walletAddress, contact = contact, notice = envelope.content,
                    noticeTxId = row.id, blockTime = row.blockTimestamp, isOutgoing = isOutgoing,
                )
                else -> Unit
            }
        }
    }

    /**
     * A `token_payment_notice` in a 1:1 chat (iOS `handleTokenPaymentNotice`): theirs (they sent
     * us dollars) or our own read back on another device. Like [handlePaymentNotice]: it must name
     * the receiving side's chatting address, a received one is checked on chain before it shows
     * ([checkTokenNoticeOnChain]), an unchecked one shows marked unverified and without its amount
     * (audit #3), and nothing already stored under that txid is moved or overwritten. The chain
     * check runs in the background.
     */
    private fun handleTokenPaymentNotice(
        myAddress: String,
        contact: ContactEntity,
        notice: com.kachat.app.util.PaymentPoolProtocol.TokenPaymentNoticeContent,
        noticeTxId: String,
        blockTime: Long,
        isOutgoing: Boolean,
    ) {
        val token = com.kachat.app.services.tokens.WalletToken.byId(notice.token) ?: return
        val txId = com.kachat.app.util.PaymentPoolProtocol.noticeTxId(notice.txId) ?: return
        if (notice.amount <= 0 || notice.index < 0) return
        val paidAddress = if (isOutgoing) contact.id else myAddress
        if (!notice.address.trim().equals(paidAddress, ignoreCase = true)) {
            Log.i("ChatRepository", "Dropped token_payment_notice ${txId.take(12)} - not a payment to the chatting address")
            return
        }
        // One chain per payment at a time, as for a KAS notice (audit S3).
        launchNoticeChain(myAddress, txId) {
            try {
                fileCheckedTokenNotice(myAddress, contact, notice, token, txId, noticeTxId, blockTime, isOutgoing)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d("ChatRepository", "token_payment_notice ${txId.take(12)} not filed: ${e.message}")
            }
        }
    }

    private suspend fun fileCheckedTokenNotice(
        myAddress: String,
        contact: ContactEntity,
        notice: com.kachat.app.util.PaymentPoolProtocol.TokenPaymentNoticeContent,
        token: com.kachat.app.services.tokens.WalletToken,
        txId: String,
        noticeTxId: String,
        blockTime: Long,
        isOutgoing: Boolean,
    ) {
        if (!isActiveWalletAddress(myAddress)) return
        val dao = database.messageDao()
        val text = com.kachat.app.util.PaymentPoolProtocol.tokenPaymentText(token.plainAmount(notice.amount), token.symbol, isOutgoing)
        // this notice's own unverified bubble, still as it was filed
        suspend fun ownUnverified(): MessageEntity? = dao.getById(txId, myAddress)?.takeIf {
            it.type == "pay" && it.direction == "received" && it.deliveryStatus == "warning" &&
                it.contactId.equals(contact.id, ignoreCase = true)
        }
        val existing = dao.getById(txId, myAddress)
        if (existing != null) {
            // only this notice's own unverified bubble is checked again; anything else stays
            if (isOutgoing || ownUnverified() == null) return
            val check = checkTokenNoticeOnChain(notice, token, txId, paidAddress = myAddress, payer = contact.id, noticeBlockTime = blockTime)
            // still unknown to the explorer, or never accepted, a day on: it won't be (M2)
            val giveUp = check is NoticeCheck.Invalid ||
                com.kachat.app.util.PaymentNoticeProof.shouldGiveUp(check, existing.blockTimestamp, System.currentTimeMillis())
            if (check is NoticeCheck.Valid) {
                if (isActiveWalletAddress(myAddress)) {
                    // confirmed: the amount shows now (the unverified bubble had none)
                    val current = ownUnverified()
                    if (current != null && dao.deleteUnverifiedPayment(txId, myAddress, current.contactId) > 0) {
                        dao.insertIfAbsent(current.copy(plaintextBody = text, deliveryStatus = "sent", amountSompi = null))
                    }
                }
            } else if (giveUp && isActiveWalletAddress(myAddress)) {
                // still this notice's unverified bubble after the await? (audit #11)
                val current = ownUnverified()
                if (current != null && dao.deleteUnverifiedPayment(txId, myAddress, current.contactId) > 0) {
                    noticeBubbleStore.unmark(myAddress, txId)
                    val reason = (check as? NoticeCheck.Invalid)?.reason ?: "still not on chain"
                    Log.i("ChatRepository", "Removed unverified token_payment_notice bubble ${txId.take(12)} - $reason")
                }
            }
            return
        }
        // A chat deleted since stays deleted for anything sent before the deletion.
        if (isTombstoned(database.contactDao().getDeletedContact(contact.id, myAddress), txId, blockTime)) return
        if (isOutgoing) {
            // our own notice on another device: the bubble this device doesn't have
            insertOwnTokenBubble(myAddress, contact.id, txId, text, blockTime)
            return
        }
        // a genuine notice can outrun the explorer: asked again a few times first (M1, M2)
        var check = checkTokenNoticeOnChain(notice, token, txId, paidAddress = myAddress, payer = contact.id, noticeBlockTime = blockTime)
        for (wait in com.kachat.app.util.PaymentNoticeProof.RECHECK_DELAYS_MS) {
            if (check !is NoticeCheck.Unknown) break
            kotlinx.coroutines.delay(wait)
            if (!isActiveWalletAddress(myAddress)) return
            check = checkTokenNoticeOnChain(notice, token, txId, paidAddress = myAddress, payer = contact.id, noticeBlockTime = blockTime)
        }
        // after the await: still this wallet, and still nothing stored under that txid
        if (!isActiveWalletAddress(myAddress) || dao.getById(txId, myAddress) != null) return
        val status = when (check) {
            is NoticeCheck.Valid -> "sent"
            is NoticeCheck.Unknown -> "warning"
            is NoticeCheck.Invalid -> {
                Log.i("ChatRepository", "Dropped token_payment_notice ${txId.take(12)} - ${check.reason}")
                return
            }
        }
        if (com.kachat.app.services.DeletedMessageLog.contains(appContext, txId, com.kachat.app.services.DeletedMessageLog.Kind.CHAT, myAddress)) return
        if (!com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(contact.id)) return
        val backfill = isBackfill(blockTime, myAddress, contact.id)
        if (!admitsRow(contact.id, myAddress, txId, blockTime)) return
        // the generic payment code leaves it to this notice to confirm
        noticeBubbleStore.mark(myAddress, txId)
        val inserted = dao.insertIfAbsent(
            MessageEntity(
                id = txId,
                contactId = contact.id,
                walletAddress = myAddress,
                type = "pay",
                direction = "received",
                // An unchecked claim shows without its amount: anyone can make a look-alike coin,
                // and only the token's covenant id (checked once the chain answers) tells them apart.
                plaintextBody = if (status == "warning") com.kachat.app.util.PaymentPoolProtocol.tokenUnverifiedText(token.symbol) else text,
                encryptedPayload = "",
                amountSompi = null,
                blockTimestamp = blockTime,
                isRead = backfill || notificationHelper.isViewingContact(contact.id),
                deliveryStatus = status,
            )
        )
        if (inserted == -1L) return
        Log.i("ChatRepository", "Token payment ${txId.take(12)} filed in its chat from a token_payment_notice ($status)")
        // A contact's dollar payment in a chat pings under their name like a Kaspa payment (iOS
        // postTokenPaymentBanner, owner 2026-11-22): "Sent you 1.00 kUSDT" once the coin checks
        // out, "Sent you kUSDT" (no amount: only the sender's claim) while it can't be checked yet.
        // One banner, keyed by the notice message's txid like its push; the wallet's own
        // "Received kUSDT" skips a coin a notice filed (TokenWallet.announceNewCoins).
        if (!backfill && notificationHelper.mayBannerLocally(pushState.isActive, blockTime) &&
            !notifyAsMessageRequest(contact, myAddress, noticeTxId, isPayment = true)
        ) {
            val what = if (status == "sent") com.kachat.app.services.tokens.TokenAmount.amount(notice.amount, token) else token.symbol
            notificationHelper.show(
                contactId = contact.id,
                title = contact.displayName,
                text = com.kachat.app.util.tr(com.kachat.app.R.string.push_sent_you_token, what),
                notificationOverride = ContactNotificationMode.fromName(contact.notificationOverride),
                dedupeTxId = noticeTxId
            )
        }
    }

    /**
     * What the chain says about a received token notice (iOS `checkTokenNoticeOnChain`):
     * - output `index` of the transaction is the coin of exactly `amount` owned by [paidAddress]
     *   (its script worked out here from the pinned template), carrying the token's covenant id
     *   (from the explorer, else from the node while the coin is unspent; audit #3);
     * - no input is ours or another contact's: by address, and for a token coin being spent, by
     *   the owner key in its state (a coin's input address is its P2SH, which matches nobody, so a
     *   contact could otherwise claim our own Combine Coins or another contact's whole send; audit #1).
     * - the transaction is accepted (M1), and its payer is provably the contact - an input from
     *   their chatting address, or a coin of theirs spent - or the notice (block time
     *   [noticeBlockTime]) came right after it ([com.kachat.app.util.PaymentNoticeProof], H1).
     * A coin spent since still shows in the transaction, so this works for history too.
     */
    private suspend fun checkTokenNoticeOnChain(
        notice: com.kachat.app.util.PaymentPoolProtocol.TokenPaymentNoticeContent,
        token: com.kachat.app.services.tokens.WalletToken,
        txId: String,
        paidAddress: String,
        payer: String,
        noticeBlockTime: Long,
    ): NoticeCheck {
        val kusdt = com.kachat.app.services.tokens.Kusdt
        if (token != com.kachat.app.services.tokens.WalletToken.KUSDT) return NoticeCheck.Invalid("not a token this app can check")
        val template = kusdt.template(appContext) ?: return NoticeCheck.Unknown()
        val owner = kusdt.schnorrOwner(paidAddress) ?: return NoticeCheck.Invalid("the chatting address can't hold tokens")
        val script = kusdt.lockingScript(com.kachat.app.services.tokens.Kusdt.State.plain(owner, notice.amount), template)
        val coinAddress = kusdt.address(script) ?: return NoticeCheck.Unknown()
        val (tx, failed) = fetchNoticeTransaction(txId)
        if (tx == null) return failed ?: NoticeCheck.Unknown()
        val position = notice.index
        val output = tx.outputs.firstOrNull { it.index == position }
            ?: tx.outputs.getOrNull(position)?.takeIf { it.index == null }
            ?: return NoticeCheck.Invalid("it has no output $position")
        if (!output.scriptPublicKeyAddress.orEmpty().equals(coinAddress, ignoreCase = true)) {
            return NoticeCheck.Invalid("output $position isn't a coin of that amount for this address")
        }
        // not (yet) applied by the chain: a send just made is accepted within seconds, a
        // double-spent one never (M1)
        if (tx.isAccepted != true) return NoticeCheck.Unknown(settled = true)

        // who paid
        val rawInputs = tx.inputs
        if (rawInputs.isEmpty() || rawInputs.any { it.previousOutpointAddress.isNullOrBlank() }) return NoticeCheck.Unknown()
        var provenPayer = false
        val own = ownAddressesForNotices(paidAddress)
        val payerAddress = payer.trim().lowercase()
        val ownKeys = own.mapNotNull { kusdt.schnorrOwner(it)?.let(kusdt::hex) }.toSet()
        val payerKey = kusdt.schnorrOwner(payer)?.let(kusdt::hex)
        val otherContactKeys = database.contactDao().getContacts(paidAddress).first()
            .filter { !it.id.trim().equals(payerAddress, ignoreCase = true) }
            .mapNotNull { kusdt.schnorrOwner(it.id)?.let(kusdt::hex) }
            .toSet()
        val prefixHex = kusdt.hex(template.prefix)
        for (input in rawInputs) {
            val address = input.previousOutpointAddress?.trim()?.lowercase() ?: return NoticeCheck.Unknown()
            if (address in own) return NoticeCheck.Invalid("paid by one of our own addresses")
            if (address != payerAddress && isKnownContact(address, paidAddress)) return NoticeCheck.Invalid("paid by another contact")
            // a script input: if it spends a token coin, its owner is in the coin's state
            if (kusdt.schnorrOwner(address) != null) {
                if (address == payerAddress) provenPayer = true
                continue
            }
            val signatureScript = (input.signatureScript as String?)?.lowercase()?.takeIf { it.isNotEmpty() } ?: return NoticeCheck.Unknown()
            val coinOwner = kusdt.tokenCoinOwner(signatureScript, prefixHex)?.let(kusdt::hex) ?: continue
            if (coinOwner in ownKeys) return NoticeCheck.Invalid("it spends one of our own coins")
            if (coinOwner != payerKey && coinOwner in otherContactKeys) return NoticeCheck.Invalid("it spends another contact's coin")
            if (payerKey != null && coinOwner == payerKey) provenPayer = true
        }
        // a payer we can't prove only counts right after the payment (H1)
        val payerCheck = com.kachat.app.util.PaymentNoticeProof.payerVerdict(provenPayer, tx.blockTime, noticeBlockTime)
        if (payerCheck !is NoticeCheck.Valid) return payerCheck

        // The real token: its covenant id. The node decides while the coin is unspent; the REST
        // API's id is only a hint (audit 2026-11-27 C7: a user-set REST server could name kUSDT's
        // id on a look-alike). A REST id that isn't kUSDT's is refused at once.
        val covenantHex = kusdt.current.covenantIdHex
        val restCovenant = output.covenantId
        if (com.kachat.app.util.PaymentNoticeProof.restCovenantRefuses(restCovenant, covenantHex)) {
            return NoticeCheck.Invalid("the coin isn't ${token.symbol}")
        }
        // Two nodes must agree (M6: one gossip-discovered node over plaintext gRPC is no proof).
        val unspent = try {
            nodePoolManagerLazy.get().getUtxosByAddressesAgreed(listOf(coinAddress))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // no node answer: asked again later
            return NoticeCheck.Unknown()
        }
        val coin = unspent.firstOrNull { it.outpoint.transactionId.lowercase() == txId && it.outpoint.index == position }
        return com.kachat.app.util.PaymentNoticeProof.tokenCoinVerdict(
            restCovenant = restCovenant,
            expectedCovenant = covenantHex,
            coinOnNode = coin != null,
            coinMatches = coin != null &&
                coin.utxoEntry.scriptPublicKey.scriptPublicKey.equals(kusdt.hex(script), ignoreCase = true) &&
                coin.utxoEntry.covenantId?.lowercase() == covenantHex,
            symbol = token.symbol,
        )
    }

    /**
     * The payment sync (iOS `fetchPaymentsFromKaspaAPI` + `processPayments`): reads the chatting
     * address's transactions from the REST API's full-transactions endpoint and files every
     * payment in a chat - one we SENT in a chat with its destination ("Sent X KAS"), one we
     * RECEIVED in the payer's chat, or, from an address we have no contact for, in the self-chat
     * with the payer noted ("Received X KAS\nFrom: <address>"). Messages and handshakes
     * (kchat:1: payloads other than a payment) are the other syncs' job. See [processPayment].
     *
     * The first full sync of an address on this device ([allowHistoryScan], until
     * [AppSettingsRepository.paymentHistoryScanned]) reads its WHOLE history, as iOS's first
     * payment phase after an import does (`lastPollTime == 0`, so `fetchFullTransactionsPaginated`
     * from block time 0, clamped to the message-retention cutoff): a fresh import gets back the
     * same payment chats iOS shows. History older than this device's first sync lands read and
     * silent ([isBackfill], iOS `walletImportBaselineMs`). [fullHistory] forces that read (the
     * wipe-and-re-sync).
     *
     * Otherwise [since] (a payment catch-up, iOS 20155aa) pages further back - up to
     * [PAYMENT_CATCH_UP_MAX_PAGES] pages - until the transactions are older than it, and without
     * it one page of [limit] is read. Returns whether every page needed was fetched.
     */
    /** When [recheckUnverifiedNoticeBubbles] last ran, and when each claim was first found nowhere. Memory only. */
    @Volatile private var lastNoticeRecheckAt = 0L
    private val noticeAbsentSince = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Every unverified notice bubble's claim, checked on chain again from the payment sync (iOS 47463893
     * `recheckUnverifiedNoticeBubbles`, audit 2026-12-17-2 M4): confirmed, removed when false, and removed when a day on no
     * node holds it and the explorer has never had it (a try that never landed: its fee was raised, say). At most every
     * five minutes; in the background, so the sync isn't held up by it.
     */
    private fun recheckUnverifiedNoticeBubbles(myAddress: String) {
        val now = System.currentTimeMillis()
        if (now - lastNoticeRecheckAt < com.kachat.app.util.PaymentNoticeProof.RECHECK_INTERVAL_MS) return
        lastNoticeRecheckAt = now
        scope.launch {
            val dao = database.messageDao()
            for (claim in noticeBubbleStore.claims(myAddress)) {
                if (!isActiveWalletAddress(myAddress)) return@launch
                val row = dao.getById(claim.txId, myAddress)
                if (row == null || row.type != "pay" || row.direction != "received" || row.deliveryStatus != "warning" ||
                    !noticeBubbleStore.isNoticeBubble(myAddress, claim.txId)
                ) {
                    noticeBubbleStore.forgetClaim(myAddress, claim.txId)
                    continue
                }
                // one a build before this check saved: no payment is that large, so its unverified bubble goes with it
                // (iOS 3404f8b7, audit 2026-12-29)
                if (!com.kachat.app.util.PaymentNoticeProof.isRealAmount(claim.sompi)) {
                    if (dao.deleteUnverifiedPayment(claim.txId, myAddress, row.contactId) > 0) noticeBubbleStore.unmark(myAddress, claim.txId)
                    noticeBubbleStore.forgetClaim(myAddress, claim.txId)
                    continue
                }
                val check = runCatching { checkNoticeOnChain(myAddress, claim.txId, claim.sompi, row.contactId, claim.noticeBlockTime) }
                    .getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else NoticeCheck.Unknown() }
                if (!isActiveWalletAddress(myAddress)) return@launch
                val current = dao.getById(claim.txId, myAddress)
                if (current == null || current.deliveryStatus != "warning" || !current.contactId.equals(row.contactId, ignoreCase = true)) continue
                when (check) {
                    is NoticeCheck.Valid -> {
                        dao.confirmUnverifiedPayment(
                            id = claim.txId, walletAddress = myAddress, contactId = current.contactId,
                            body = noticeBubbleText(claim.sompi, claim.memo, isOutgoing = false), amountSompi = claim.sompi,
                        )
                        noticeBubbleStore.forgetClaim(myAddress, claim.txId)
                    }
                    is NoticeCheck.Invalid -> {
                        if (dao.deleteUnverifiedPayment(claim.txId, myAddress, current.contactId) > 0) noticeBubbleStore.unmark(myAddress, claim.txId)
                        noticeBubbleStore.forgetClaim(myAddress, claim.txId)
                        Log.i("ChatRepository", "Removed unverified payment_notice bubble ${claim.txId.take(12)} - ${check.reason}")
                    }
                    is NoticeCheck.Unknown -> {
                        val inMempool = check.settled && runCatching { nodePoolManagerLazy.get().isInMempool(claim.txId) }.getOrDefault(true)
                        val key = "${myAddress.lowercase()}|${claim.txId}"
                        when (com.kachat.app.util.PaymentNoticeProof.neverLanded(claim.at, check.settled, inMempool, noticeAbsentSince[key], System.currentTimeMillis())) {
                            com.kachat.app.util.PaymentNoticeProof.NeverLanded.KEEP -> if (!check.settled || inMempool) noticeAbsentSince.remove(key)
                            com.kachat.app.util.PaymentNoticeProof.NeverLanded.FIRST_LOOK -> noticeAbsentSince[key] = System.currentTimeMillis()
                            com.kachat.app.util.PaymentNoticeProof.NeverLanded.REMOVE -> {
                                noticeAbsentSince.remove(key)
                                if (isActiveWalletAddress(myAddress) && dao.deleteUnverifiedPayment(claim.txId, myAddress, current.contactId) > 0) {
                                    noticeBubbleStore.unmark(myAddress, claim.txId)
                                }
                                noticeBubbleStore.forgetClaim(myAddress, claim.txId)
                                Log.i("ChatRepository", "Unverified payment_notice bubble ${claim.txId.take(12)} never landed, removed")
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun syncPayments(
        myAddress: String,
        restApi: KaspaRestApi,
        limit: Int = 50,
        since: Long? = null,
        allowHistoryScan: Boolean = true,
        fullHistory: Boolean = false,
    ): Boolean {
        // a notice's unverified bubbles have their own look (iOS 47463893, audit 2026-12-17-2 M4)
        recheckUnverifiedNoticeBubbles(myAddress)
        val historyScan = fullHistory ||
            (allowHistoryScan && !settingsRepository.paymentHistoryScanned(myAddress).first())
        if (!historyScan) return syncPaymentPages(myAddress, restApi, limit, since, history = false, waitsForLimit = false)
        // One whole-history read at a time: a second sync arriving meanwhile leaves it to the one
        // already reading (txid dedupe would make the overlap harmless, but not free).
        if (!paymentHistoryScanMutex.tryLock()) return false
        return try {
            val complete = syncPaymentPages(
                // a sync doesn't wait out a spent allowance, which held its messages up for minutes (iOS 38e3570e)
                myAddress, restApi, PAYMENT_HISTORY_PAGE_SIZE, since = null, history = true, waitsForLimit = fullHistory)
            // Only a read that got every page counts: a failed page leaves the flag unset, so the
            // next full sync reads the history again rather than keeping a partial one for good.
            if (complete) settingsRepository.setPaymentHistoryScanned(myAddress, true)
            Log.i("ChatRepository", "Payment history read for …${myAddress.takeLast(8)}: complete=$complete")
            complete
        } finally {
            paymentHistoryScanMutex.unlock()
        }
    }

    /** Held while [syncPayments] reads a whole payment history. */
    private val paymentHistoryScanMutex = kotlinx.coroutines.sync.Mutex()

    private suspend fun syncPaymentPages(
        myAddress: String,
        restApi: KaspaRestApi,
        limit: Int,
        since: Long?,
        history: Boolean,
        /** Each page waits as long as the server says ([com.kachat.app.services.HistoryPages]). */
        waitsForLimit: Boolean,
    ): Boolean {
        // A history read stops at the message-retention cutoff (iOS applyMessageRetention(to: 0)):
        // anything older would be pruned again right away.
        val retentionCutoff = if (history) {
            settingsRepository.backupRetention.first().cutoffMillis(System.currentTimeMillis())
        } else null

        val transactions = mutableListOf<TransactionResponse>()
        var complete = true
        // back to a point in time: every page of it, going on from where the server cut the last one short
        val readKey = when {
            history -> "$myAddress|history"
            since != null -> "$myAddress|$since"
            else -> null
        }
        if (readKey != null) {
            val read = paymentHistoryReads.read(readKey, stopAt = if (history) retentionCutoff ?: 0L else since ?: 0L) { offset ->
                networkService.historyPage(waitsForLimit) { it.getTransactions(myAddress, limit = PAYMENT_HISTORY_PAGE_SIZE, offset = offset) }
            }
            transactions += read.transactions
            complete = read.complete
            if (!complete) {
                noteIndexerError()
                Log.w("ChatRepository", "Payment history cut short after ${transactions.size} transaction(s), read on later")
            }
        } else {
            transactions += try {
                restApi.getTransactions(myAddress, limit = limit, offset = 0)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                noteIndexerError()
                Log.w("ChatRepository", "Failed to fetch transactions", e)
                return false
            }
        }
        val unsettled = ArrayList<TransactionResponse>()

        // Payments held because their signatures couldn't be checked yet are read again by id -
        // the pages above may already be past them - and checked again below, past the time
        // filter (iOS 5806362 fetchPaymentsFromKaspaAPI). A read that fails just leaves the
        // payment held; it never makes this sync incomplete. Every held txid is due, whether it is
        // on these pages or read by id (iOS 8116ab9, IOS-091).
        val heldTxIds = HashSet<String>()
        val present = transactions.mapTo(HashSet()) { it.transactionId.lowercase() }
        // sent ones are held too, while the network hasn't accepted them, and received ones apart from those waiting on a
        // signature, which they'd crowd out (iOS 5.7, audit 2026-12-31-2 M1)
        val waiting = (heldPaymentTxIds(heldWaitingKey(myAddress)) + heldPaymentTxIds(heldSentKey(myAddress))).toSet()
        for (txId in (heldPaymentTxIds(myAddress) + waiting).distinct()) {
            if (txId in waiting && !lookAtWaitingPayment(txId)) continue
            if (txId in present) {
                heldTxIds += txId
                continue
            }
            val held = try {
                restApi.getTransactionWithInputAddresses(txId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: continue
            transactions += held
            heldTxIds += txId
        }

        // Once per process per wallet: drop the payment bubbles older builds made from .kachat
        // contract transactions (iOS 32fdaa4). processPayment no longer files them.
        if (contractPaymentsPurged.add(myAddress.lowercase())) {
            runCatching { database.messageDao().deleteContractAddressPayments(myAddress) }
                .onSuccess { if (it > 0) Log.i("ChatRepository", "Removed $it contract-address payment bubble(s)") }
        }

        if (seenPaymentTxIds.size > 5_000) seenPaymentTxIds.clear()
        for (tx in transactions) {
            // Stop if the user switched/imported a different wallet mid-read (iOS processPayments
            // isActiveWallet): the rest belong to [myAddress], and the checks below read the
            // ACTIVE wallet's own addresses and key.
            if (!isActiveWalletAddress(myAddress)) {
                paymentHistoryReads.forget()
                return false
            }
            try {
                // Early id diff against what this process already handled — the endpoint has no
                // cursor, so most of every page is transactions seen on the previous poll. Not
                // for a history read: after a wipe, ids handled earlier this process are exactly
                // the bubbles that must come back (the stored-txid check below still dedupes).
                val seenKey = "$myAddress|${tx.transactionId}"
                // a held payment is due whatever this process has seen and however old it is
                val isHeld = tx.transactionId.lowercase() in heldTxIds
                if (!history && !isHeld && seenKey in seenPaymentTxIds) continue
                if (isHeld && tx.isAccepted != false) releaseWaitingPayment(myAddress, tx.transactionId)
                if (!isHeld && retentionCutoff != null && (tx.blockTime ?: 0L) in 1 until retentionCutoff) {
                    seenPaymentTxIds.add(seenKey)
                    continue
                }
                // A KNS reveal (a domain inscription) is never a payment (iOS
                // fetchPaymentsFromKaspaAPI -> handleKNSOperationTransactionIfNeeded, before its
                // payment loop); since 2026-11-23 a domain transfer files no chat line either. A
                // payment bubble an older build made from it goes, but a payment_notice's bubble
                // is the notice's alone (IOS-083 run 11).
                if (isKnsRevealTransaction(tx)) {
                    if (!(noticeBubbleStore.isNoticeBubble(myAddress, tx.transactionId) &&
                            database.messageDao().exists(tx.transactionId, myAddress))
                    ) handleKnsRevealTransaction(myAddress, tx)
                    seenPaymentTxIds.add(seenKey)
                    continue
                }
                // A stored txid is never touched again - above all a payment_notice's bubble,
                // which only that notice's own chain check may confirm or move (IOS-083 run 11).
                if (database.messageDao().exists(tx.transactionId, myAddress)) {
                    if (isHeld) releaseHeldPayment(myAddress, tx.transactionId)
                    // Only a payment of ours stored as Not confirmed changes: it went out, once the network accepted it.
                    if (!waitsForNetwork(myAddress, tx)) settleUnconfirmedSend(tx.transactionId, myAddress)
                    seenPaymentTxIds.add(seenKey)
                    continue
                }
                // Only a FINAL outcome marks the id seen — a transient input-resolution gap
                // (processPayment returns false) must stay retryable on the next poll, exactly
                // as it was before the seen-set existed.
                if (processPayment(myAddress, tx, restApi)) {
                    seenPaymentTxIds.add(seenKey)
                    continue
                }
                unsettled += tx
                if (unresolvedPaymentCatchUps.add(seenKey)) {
                    // Sender not resolved yet: the next sync fetches payments from a little
                    // before, past the poll path's small page (iOS 20155aa) - once per payment,
                    // so one that never resolves can't keep the catch-up open.
                    requestPaymentCatchUp(lookBackMs = 10 * 60 * 1000L, address = myAddress)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // stopped part way: the rest of these pages weren't filed, so they're read again
                paymentHistoryReads.forget()
                throw e
            } catch (e: Exception) {
                unsettled += tx
                Log.w("ChatRepository", "Failed to process transaction ${tx.transactionId.take(12)}…", e)
            }
        }
        if (readKey != null && !complete) paymentHistoryReads.leaveUnsettled(readKey, unsettled)
        if (since != null) Log.i("ChatRepository", "Payment catch-up: ${transactions.size} transaction(s), complete=$complete")
        return complete
    }

    /** Returns true when the outcome is FINAL (recorded, or permanently irrelevant) — false only
     *  for the transient no-input-address-resolved gap, which the next poll must retry.
     *  Both directions, as iOS `processPayments`: a payment we sent goes to [processOutgoingPayment]. */
    private suspend fun processPayment(myAddress: String, tx: TransactionResponse, restApi: KaspaRestApi): Boolean {
        // var: a payment only the node confirmed is filed without its payload (see the check below)
        var payloadBytes = tx.payload?.hexToBytes() ?: ByteArray(0)
        // A KaChat payment carries `kchat:1:pay:` with its memo encrypted to us (iOS always
        // writes one; Android writes one when there is a memo, iOS 8d208b2). It is still a
        // payment - only messages and handshakes are someone else's job.
        var isPaymentPayload = MessageProtocol.isPaymentPayload(payloadBytes)
        if (!isPaymentPayload && MessageProtocol.isKaChatPayload(payloadBytes)) return true // real message/handshake, not a plain payment
        // A .kachat registry or offer transaction (its kchat:1:name: / offer: payload is caught
        // above) moves a covenant's P2SH coin - the commit, the name's 1 KAS bond, an offer's
        // locked KAS and their refunds - and is never a payment chat; it shows in the wallet
        // history (iOS 32fdaa4). A quantum (KIP-22) address is P2SH too, so see
        // [isKachatContractTransaction] for what still counts (iOS 0b4e27e). The own set is the
        // memoized one, and only read when the transaction has a P2SH output (iOS d80c497).
        if (isKachatContractTransaction(tx) { walletManager.ownAddressSetLowercased() }) return true

        // A transaction with no inputs (a block reward) is never a chat payment, and nothing in it
        // can be signature-checked - a lying REST server could otherwise file a made-up payment,
        // memo included, "from" anyone (iOS 5a78d06, IOS-094). Final, not a retry: rewards stay in
        // the address history and the balance; the reward bot's pings are messages of their own.
        if (tx.inputs.isEmpty()) return true

        // Which way the money went (iOS fetchPaymentsFromKaspaAPI's input/output analysis) - see
        // [classifyPaymentTx]. Every input is checked for a resolved address, not just the first:
        // the REST API's resolve_previous_outpoints=light can leave an individual input's address
        // unresolved (e.g. transient lookup gap) even when a later input in the same tx resolved
        // fine. Bailing out on inputs[0] being unresolved used to silently drop an otherwise-valid
        // received payment with no message, no contact, and no notification.
        // Whether an output pays us is read from its script - the signed data the signature check
        // rebuilds - not from the unsigned address label, which a lying API could set to ours on
        // someone else's payment (iOS 5a78d06, IOS-098 / AND-045).
        val direction = classifyPaymentTx(myAddress, tx)
        var sender: String
        val receivedSompi: Long
        // Not accepted by the network, or not yet: never filed as a payment (iOS 5.7, audit 2026-12-31-2 M1). Done with for
        // this read: the held list brings it back.
        if (direction !is PaymentTxDirection.None && waitsForNetwork(myAddress, tx)) return true
        when (direction) {
            PaymentTxDirection.Unresolved -> {
                Log.w("ChatRepository", "Dropping payment ${tx.transactionId.take(12)}…: no input address resolved")
                return false // transient — the next poll retries this tx
            }
            PaymentTxDirection.None -> return true
            // A payment we sent from the chatting address. It used to be skipped here as
            // "already recorded locally at send time" - true only on the phone that sent it, so a
            // fresh import never got back a chat it had paid into (iOS restores them).
            is PaymentTxDirection.Outgoing ->
                return processOutgoingPayment(myAddress, tx, direction.recipient, direction.amountSompi)
            is PaymentTxDirection.Incoming -> {
                sender = direction.sender
                receivedSompi = direction.amountSompi
            }
        }
        // A received payment read from the REST API is filed only if its signatures verify (iOS
        // fetchPaymentsFromKaspaAPI, 5806362): the API is a third party, and a fabricated
        // "payment" must not create or change a chat. Versions 0 and 1; an input the API didn't
        // resolve is looked up through its previous transaction. Invalid drops it; a payment that
        // still can't be checked is held and checked again on later syncs - never dropped on the
        // first miss, never shown unverified. See [com.kachat.app.util.KaspaSignatureVerifier].
        val verdict = com.kachat.app.util.KaspaSignatureVerifier.checkReceivedTransaction(tx, myAddress) { previousTxId, index ->
            val previous = try {
                restApi.getTransaction(previousTxId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            previous?.let { com.kachat.app.util.KaspaSignatureVerifier.outputAt(it, index) }
        }
        // Valid but no verified input names a sender: the REST label is all there is, so it goes
        // the Unknown way (node + indexer), never filed under the label (iOS 2343e84, IOS-094).
        when (val check = paymentSignatureCheck(verdict)) {
            com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck.Valid -> {
                releaseHeldPayment(myAddress, tx.transactionId)
                // the sender from the very inputs whose signatures were just verified - never from
                // a second, unchecked read (iOS 5a78d06 / 2343e84, IOS-094)
                verdict.sender?.let { sender = it }
            }
            is com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck.Invalid -> {
                releaseHeldPayment(myAddress, tx.transactionId)
                Log.w("ChatRepository", "Schnorr signature INVALID for input ${check.inputIndex} of a v${tx.version?.trim()?.toIntOrNull() ?: 0} tx")
                Log.w("ChatRepository", "WARNING: Skipping payment ${tx.transactionId.take(16)} - Schnorr signature verification FAILED")
                return true
            }
            com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck.Unknown -> {
                // The REST answer can't settle it (a field the signature covers is missing). Our
                // node can prove the coins: a coin from this txid paying this address the amount
                // means the payment is real (iOS 8116ab9, XP-033). It can't prove WHO paid, so the
                // sender must come from a second source the REST server doesn't speak for - the
                // KaChat indexer, which reads it from its own node (owner's call for IOS-096 /
                // AND-044, iOS 5a78d06). Until both agree the payment stays held. Filed this way
                // it can never replace a message of ours: [insertMessageIfAbsent] never writes
                // over a stored row, and the sync skips any stored txid before it gets here.
                val confirmedSender = if (nodeConfirmsIncomingPayment(tx.transactionId, myAddress, receivedSompi)) {
                    nodeOnlyPaymentSender(sender, indexerPaymentSender(tx.transactionId, myAddress, tx.blockTime ?: 0L))
                } else null
                if (confirmedSender != null) {
                    releaseHeldPayment(myAddress, tx.transactionId)
                    sender = confirmedSender
                    Log.i("ChatRepository", "Payment ${tx.transactionId.take(16)} confirmed by the node, sender by the indexer")
                    // the amount is proven, a memo from the REST answer is not (the payload is
                    // part of what could not be checked): filed as a plain payment
                    payloadBytes = ByteArray(0)
                    isPaymentPayload = false
                } else {
                    holdPayment(myAddress, tx.transactionId)
                    Log.i("ChatRepository", "Payment ${tx.transactionId.take(16)} held - its signatures can't be checked yet")
                    // Final for this read: the held list brings it back on every sync.
                    return true
                }
            }
        }
        // Moving your own money between your own addresses is not a conversation (iOS
        // processPayments). Checked before the contact lookup, as iOS does: an own address CAN
        // also be a saved contact, and it is still not a conversation.
        // Checking the signatures can outlast the account: everything from here files it (iOS 02665da9, audit 2027-01-01).
        if (!isActiveWalletAddress(myAddress)) return false
        if (isOwnMoveSender(sender, myAddress)) return true

        // Same tombstone check as processHandshake/syncContextualMessages — an auto-detected
        // payment can just as easily resurrect a deleted contact as a message can. This one
        // matters especially here: syncPayments has no per-contact cursor, so it re-fetches the
        // same recent transactions from the REST API on every ~2s poll — isTombstoned's txId
        // tie-breaker is what stops a just-deleted payment contact from reappearing on the very
        // next cycle, while still letting a genuinely new payment (that happens to land at the
        // exact same block_time as the deleted one — Kaspa's DAG-based block_time isn't strictly
        // monotonic per sender) through instead of being silently dropped forever.
        val blockTime = tx.blockTime ?: System.currentTimeMillis()
        val deleted = database.contactDao().getDeletedContact(sender, myAddress)
        if (isTombstoned(deleted, tx.transactionId, blockTime)) return true
        // Nothing of a deleted bot's brings it back, only Add Bot does (iOS 1e5ef6ca).
        if (deleted != null && !deleted.lifted && com.kachat.app.models.KaChatBot.isBot(sender)) return true

        val existingContact = database.contactDao().getContact(sender, myAddress)
        var conversationId = sender
        // The memo, in the "Received X KAS — memo" form the payment card splits on (iOS
        // paymentContent). A payload that can't be opened just leaves the memo out.
        val memo = if (isPaymentPayload) {
            runCatching {
                val key = accountKey(myAddress) ?: return false
                MessageProtocol.decryptPaymentPayload(payloadBytes, key, quantumSafeContext(key, sender))
                    ?.also { QuantumSafeLedger.noteIfSealed(tx.transactionId, tx.payload) }?.message
            }
                .getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
        } else null
        if (!isActiveWalletAddress(myAddress)) return false
        if (memo == null && isPaymentPayload) notePaymentMemoWaiting(myAddress, sender, payloadBytes, blockTime)
        var displayText = "Received ${formatKas(receivedSompi)} ${KaspaUnit.symbol}" + (memo?.let { " — $it" } ?: "")
        // A KaPost tip (`kchat:1:tip:` naming the post), known from its payload or the ledger: filed in Your Address, never
        // a chat with the tipper, read and quiet (iOS c0c4ee64 `noteTipReceived`, owner 2026-12-14); [insertMessageIfAbsent]
        // moves it there. Profile's bell and the Posts notice announce it.
        val tipPostId = com.kachat.app.services.KaPostTipLedger.tipPostIdFromPayload(payloadBytes)
            ?.also { com.kachat.app.services.KaPostTipLedger.record(appContext, tx.transactionId, it) }
            ?: com.kachat.app.services.KaPostTipLedger.postId(appContext, tx.transactionId)
        if (tipPostId != null) {
            // no chat, no contact: the row goes to Your Address
        } else if (existingContact == null && isPaymentPayload) {
            // A CHAT payment (one carrying a KaChat payment payload) from someone we have no
            // contact for is different from a plain one (iOS 1eb4708): the sender paid us from a
            // chat with us, so it opens their own chat - a Message Request until accepted - and
            // from then on their messages are fetched like anyone else's (the contact row is
            // their routing state). Internal moves from our own spending chain still surface
            // nowhere in chats, and a sender rejected in Message Requests is kept out. Since iOS
            // 927322b a chat payment From a spending address is a plain transfer plus a
            // payment_notice ([handlePaymentNotice]), so this is an older app's payment.
            if (isOwnMoveSender(sender, myAddress)) return true
            if (chatRequestStore.isBlocked(sender)) return true
            // A chat you deleted stays deleted for anything sent before the deletion.
            if (isTombstoned(database.contactDao().getDeletedContact(sender, myAddress), tx.transactionId, blockTime)) return true
            val senderPubKeyHex = runCatching {
                KaspaAddress.decode(sender).second.joinToString("") { "%02x".format(it) }
            }.getOrNull()
            database.contactDao().insert(
                ContactEntity(
                    id = sender, walletAddress = myAddress, alias = null, knsName = null,
                    publicKeyHex = senderPubKeyHex,
                    // Not accepted yet: a Message Request, out of the push watch list.
                    conversationStatus = "pending",
                )
            )
        } else if (existingContact == null) {
            // A plain payment from an address we have NO contact for must not open a chat
            // with the stranger. Internal moves from our own spending chain surface nowhere
            // in chats; genuinely unknown senders collect in the SELF-chat (the conversation
            // with our own chatting address) with the sender noted in the bubble. The wallet
            // notification below still fires either way. A payment_notice naming it later moves
            // it into the payer's chat ([handlePaymentNotice]).
            if (isOwnMoveSender(sender, myAddress)) return true
            val selfDeleted = database.contactDao().getDeletedContact(myAddress, myAddress)
            if (isTombstoned(selfDeleted, tx.transactionId, blockTime)) return true
            conversationId = myAddress
            displayText += "\nFrom: $sender"
            if (database.contactDao().getContact(myAddress, myAddress) == null) {
                database.contactDao().insert(ContactEntity(id = myAddress, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null))
            }
        }

        val backfill = isBackfill(blockTime, myAddress)
        // A payment_notice's bubble is that notice's to confirm (iOS df1ecfb, IOS-083 run 11): one
        // filed while this ran (the sync's exists check is behind the awaits above) stays as it is.
        if (noticeBubbleStore.isNoticeBubble(myAddress, tx.transactionId) &&
            database.messageDao().exists(tx.transactionId, myAddress)
        ) return true
        // Never over a stored row: a REPLACE would refile it in this conversation as "sent".
        val filed = insertMessageIfAbsent(
            MessageEntity(
                id = tx.transactionId,
                contactId = conversationId,
                walletAddress = myAddress,
                type = "pay",
                direction = "received",
                plaintextBody = displayText,
                encryptedPayload = "",
                amountSompi = receivedSompi,
                blockTimestamp = blockTime,
                isRead = backfill || notificationHelper.isViewingContact(conversationId)
            )
        )
        if (!filed) return true

        // The remote push is the only banner source while push is active, foreground or
        // background - see PushState. Only a device with no push at all banners from here. A tip
        // is quiet here: the bell and the Posts notice announce it (iOS c0c4ee64).
        if (!backfill && tipPostId == null && notificationHelper.mayBannerLocally(pushState.isActive, blockTime)) {
            // Under the sender's name, as the push titles it (iOS 5d9bb760 postInAppBanner
            // `displayName`, audit 2026-12-01 L11); an unknown sender's lands in your own
            // chat, named as that chat is.
            val title = database.contactDao().getContact(conversationId, myAddress)?.displayName
                ?: com.kachat.app.models.addressDisplayName(conversationId)
            notificationHelper.show(
                contactId = conversationId,
                title = title,
                text = com.kachat.app.util.PaymentDisplayText.paymentDisplayText(displayText),
                notificationOverride = ContactNotificationMode.fromName(existingContact?.notificationOverride),
                dedupeTxId = tx.transactionId,
                received = receivedNotice(receivedSompi, title, conversationId),
            )
        }
        return true
    }

    /**
     * A payment the chatting address SENT, read back from its history (iOS `processPayments` with
     * `isOutgoing: true`): filed as "Sent X KAS" in a chat with its destination - the chat is
     * created when missing, since you chose that address (iOS `getOrCreateContact`; never a
     * Message Request, a sent payment is in it). It is what brings back, after a fresh import, a
     * chat you only ever paid into. The send path files the same row under the same txid when it
     * happens on this phone ([com.kachat.app.viewmodels.ChatViewModel.sendPayment],
     * [recordPlainSendFromChattingAddress]), so the stored-txid check makes this a no-op there;
     * a send still in flight is merged by [finalizeProvisionalMessage].
     *
     * Never a chat with yourself: the chatting address, one of its spending addresses (iOS
     * `allSpendingAddresses`), or another account saved on this phone (which [addContact]
     * refuses as a contact anyway). A deleted chat stays deleted for anything sent before the
     * deletion. Outgoing, so read, and never notified.
     */
    private suspend fun processOutgoingPayment(
        myAddress: String,
        tx: TransactionResponse,
        recipient: String,
        amountSompi: Long,
    ): Boolean {
        if (amountSompi <= 0 || !KaspaAddress.isValid(recipient)) return true
        if (!isActiveWalletAddress(myAddress)) return false
        if (isOwnAccountAddress(recipient) || isOwnSpendingAddress(recipient)) return true
        if (!com.kachat.app.util.KaspaNetwork.isOnActiveNetwork(recipient)) return true
        val blockTime = tx.blockTime ?: System.currentTimeMillis()
        val deleted = database.contactDao().getDeletedContact(recipient, myAddress)
        if (isTombstoned(deleted, tx.transactionId, blockTime)) return true
        if (deleted != null && !deleted.lifted && com.kachat.app.models.KaChatBot.isBot(recipient)) return true
        // A payment_notice's bubble is that notice's alone (IOS-083 run 11), whatever its direction.
        if (noticeBubbleStore.isNoticeBubble(myAddress, tx.transactionId) &&
            database.messageDao().exists(tx.transactionId, myAddress)
        ) return true

        // A payment sent from another device: its memo is sealed to the recipient, and the seed
        // reads it back (iOS bfe9f022 decryptSentPayment).
        val payloadBytes = runCatching { tx.payload?.hexToBytes() }.getOrNull()
        val memo = if (payloadBytes != null && MessageProtocol.isPaymentPayload(payloadBytes)) {
            val key = accountKey(myAddress)
            val recipientKey = runCatching { KaspaAddress.decode(recipient).second }.getOrNull()
            if (key != null && recipientKey != null) {
                MessageProtocol.decryptSentPayment(payloadBytes, key, recipientKey, quantumSafeContext(key, recipient))
                    ?.also { QuantumSafeLedger.noteIfSealed(tx.transactionId, tx.payload) }
                    ?.message?.trim()?.takeIf { it.isNotEmpty() }
            } else null
        } else null
        if (!isActiveWalletAddress(myAddress)) return false
        if (memo == null && payloadBytes != null) notePaymentMemoWaiting(myAddress, recipient, payloadBytes, blockTime)

        // A tip sent from another device: filed in Your Address, never a chat with the poster (iOS c0c4ee64
        // `noteTipReceived` on every payment read back, owner 2026-12-14); [insertMessageIfAbsent] moves it there.
        val isTip = (payloadBytes?.let { com.kachat.app.services.KaPostTipLedger.tipPostIdFromPayload(it) }
            ?.also { com.kachat.app.services.KaPostTipLedger.record(appContext, tx.transactionId, it) }
            ?: com.kachat.app.services.KaPostTipLedger.postId(appContext, tx.transactionId)) != null
        if (!isTip && database.contactDao().getContact(recipient, myAddress) == null) {
            // Active: a chat you paid into, and from now on watched for their reply like any
            // contact (iOS addMessageToConversation's `isPaymentWeSent` routing state).
            database.contactDao().insert(
                ContactEntity(id = recipient, walletAddress = myAddress, alias = null, knsName = null, publicKeyHex = null)
            )
        }
        val filed = insertMessageIfAbsent(
            MessageEntity(
                id = tx.transactionId,
                contactId = recipient,
                walletAddress = myAddress,
                type = "pay",
                direction = "sent",
                // The send path's own wording, so its row and this one read the same.
                plaintextBody = if (memo == null) {
                    KaspaUnit.label(appContext.getString(com.kachat.app.R.string.sent_amount_kas)).format(KaspaUnit.plain(amountSompi))
                } else {
                    KaspaUnit.label(appContext.getString(com.kachat.app.R.string.sent_amount_kas_memo)).format(KaspaUnit.plain(amountSompi), memo)
                },
                encryptedPayload = "",
                amountSompi = amountSompi,
                blockTimestamp = blockTime,
                isRead = true,
                deliveryStatus = "sent"
            )
        )
        if (!filed) {
            // Already stored: one whose outcome was unknown went out after all.
            settleUnconfirmedSend(tx.transactionId, myAddress)
            return true
        }
        Log.i("ChatRepository", "Restored sent payment ${tx.transactionId.take(12)} in its chat")
        // our payment to someone with a gift request waiting (made on another device, read back): Gifted at once (iOS
        // 25ffbd54, as K Desktop 14055b4)
        runCatching { giftRequestsLazy.get().noteGift(recipient, tx.transactionId, amountSompi, blockTime) }
        // A chat with no handshake gets its contact note, so the next import finds it again
        // (iOS addMessageToConversation -> ensureContactStash for a sent message).
        contactNotesLazy.get().onMessageDelivered(recipient)
        return true
    }

    // MARK: Received payments held for their signature check (iOS 5806362)

    /** Whether our node lists coins created by [txId] that pay [address] exactly [amount] (the
     *  payment's outputs to us, still unspent - iOS `nodeConfirmsIncomingPayment`). The node is a
     *  second source the REST API can't speak for; a coin already spent can't be seen this way,
     *  so such a payment stays held. */
    private suspend fun nodeConfirmsIncomingPayment(txId: String, address: String, amount: Long): Boolean {
        if (amount <= 0) return false
        val utxos = nodePoolManagerLazy.get().getUtxosByAddress(address) ?: return false
        // a nonsense total never confirms anything (iOS f5def5c8 `addingSaturated`, audit 2026-12-05 L19)
        val paid = com.kachat.app.util.UtxoMath.checkedTotal(utxos
            .filter { it.outpoint.transactionId.equals(txId, ignoreCase = true) }
            .map { it.utxoEntry.amount }) ?: return false
        return paid == amount
    }

    /** The sender the KaChat indexer recorded for [txId] paid to [receiver], lowercased (iOS
     *  `indexerSender`) - read by the indexer from its own node, so it is a source the REST server
     *  can't speak for. Null when the indexer has no such row (it indexes payments that carry a
     *  KaChat payload), names no sender, or can't be read. Second source for a node-confirmed
     *  payment (iOS 5a78d06, IOS-096 / AND-044). */
    private suspend fun indexerPaymentSender(txId: String, receiver: String, blockTime: Long): String? {
        val api = networkService.indexerApi.value ?: return null
        // its rows are read forward from block_time: start a little before the payment
        val from = if (blockTime > 600_000L) blockTime - 600_000L else 0L
        val rows = try {
            api.getPaymentsByReceiver(address = receiver, limit = 50, blockTime = from)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        return indexedPaymentSender(rows, txId)
    }

    /** Where this account's own sends wait for the network, apart from what it received (iOS `heldSentKey`). */
    private fun heldSentKey(wallet: String) = "$wallet|sent"

    /** Received payments the network hasn't accepted yet (iOS `heldWaitingKey`). */
    private fun heldWaitingKey(wallet: String) = "$wallet|waiting"

    /** When each waiting payment may be looked at again, and how often it was: 20 seconds, then less and less often, 5
     *  minutes at most (iOS `lookAgainForHeldPayments`). */
    private val waitingLooks = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Int>>()

    private fun lookAtWaitingPayment(txId: String): Boolean {
        val now = System.currentTimeMillis()
        val (dueAt, looks) = waitingLooks[txId] ?: (0L to 0)
        if (now < dueAt) return false
        if (waitingLooks.size > 500) waitingLooks.clear()
        waitingLooks[txId] = (now + waitingLookDelayMs(looks)) to looks + 1
        return true
    }

    private suspend fun releaseWaitingPayment(wallet: String, txId: String) {
        waitingLooks.remove(txId.lowercase())
        releaseHeldPayment(heldWaitingKey(wallet), txId)
        releaseHeldPayment(heldSentKey(wallet), txId)
    }

    /**
     * Whether [tx] hasn't been accepted by the network, and no coin of it is seen landed: then it isn't a payment yet. The
     * server can be a few seconds behind, so a coin our node already lists settles it for one to us; else a fresh one is held
     * and read again, and one still not accepted after a day never will be (iOS 5.7 `fetchPayments`, audit 2026-12-31-2 M1).
     */
    private suspend fun waitsForNetwork(myAddress: String, tx: TransactionResponse): Boolean {
        if (tx.isAccepted != false) return false
        val direction = classifyPaymentTx(myAddress, tx)
        val sent = tx.inputs.any { it.previousOutpointAddress?.equals(myAddress, ignoreCase = true) == true }
        if (direction is PaymentTxDirection.Incoming &&
            nodeConfirmsIncomingPayment(tx.transactionId, myAddress, direction.amountSompi)
        ) return false
        val key = if (sent) heldSentKey(myAddress) else heldWaitingKey(myAddress)
        if (mayStillLand(tx.blockTime, System.currentTimeMillis())) {
            holdPayment(key, tx.transactionId)
        } else {
            releaseWaitingPayment(myAddress, tx.transactionId)
        }
        // one already in a chat is watched, and goes if it never lands
        if (!sent) followUnacceptedPayment(tx.transactionId, myAddress)
        return true
    }

    private val followedPayments = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /**
     * A received payment in a chat that the network may never accept (a double spend, or dropped): looked at again over about a
     * day. Kept as soon as it's accepted, or while the server can't say or a node still holds it; removed only once neither
     * knows it on two looks in a row, 20 minutes on (iOS `followMempoolFiledPayment`). Not added to the deleted ones, so if it
     * was real after all, the next read files it again.
     */
    private suspend fun followUnacceptedPayment(txId: String, myAddress: String) {
        val row = database.messageDao().getById(txId, myAddress) ?: return
        if (row.type != "pay" || row.direction != "received" || !followedPayments.add(txId)) return
        scope.launch {
            try {
                var absentBefore = false
                for ((index, seconds) in FOLLOW_PAYMENT_WAITS_S.withIndex()) {
                    kotlinx.coroutines.delay(seconds * 1_000L)
                    if (!isActiveWalletAddress(myAddress)) return@launch
                    val known = networkKnowsTransaction(txId)
                    if (known == null) { absentBefore = false; continue }
                    if (known) return@launch
                    if (index < 3) continue
                    if (runCatching { nodePoolManagerLazy.get().isInMempool(txId) }.getOrDefault(true)) { absentBefore = false; continue }
                    // one failed read says nothing
                    if (!absentBefore) { absentBefore = true; continue }
                    if (!isActiveWalletAddress(myAddress) || noticeBubbleStore.isNoticeBubble(myAddress, txId)) return@launch
                    Log.i("ChatRepository", "Payment ${txId.take(12)} was never accepted, removed")
                    deleteMessage(txId, myAddress)
                    return@launch
                }
            } finally {
                followedPayments.remove(txId)
            }
        }
    }

    /** Whether the network has accepted [txId]: false for a definite no (or never heard of it), null when the server can't say. */
    private suspend fun networkKnowsTransaction(txId: String): Boolean? {
        val api = networkService.kaspaRestApi.value ?: return null
        return try {
            api.getTransactionWithInputAddresses(txId).isAccepted != false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 404) false else null
        } catch (e: Exception) {
            null
        }
    }

    /** Serializes the read-modify-write of the held list (two syncs can run at once). */
    private val heldPaymentsMutex = kotlinx.coroutines.sync.Mutex()

    /** The held txids due this sync - at most [HELD_PAYMENTS_PER_SYNC], expired ones dropped
     *  with a log line (iOS `heldPaymentTxIds`). */
    private suspend fun heldPaymentTxIds(wallet: String): List<String> = heldPaymentsMutex.withLock {
        val held = settingsRepository.heldPayments(wallet)
        if (held.isEmpty()) return@withLock emptyList()
        // one the network hasn't accepted in a day never will be
        val (due, expired) = heldPaymentsDue(
            held, System.currentTimeMillis(), maxAgeMs = if ('|' in wallet) WAITING_PAYMENT_MAX_AGE_MS else HELD_PAYMENT_MAX_AGE_MS)
        if (expired.isNotEmpty()) {
            expired.forEach {
                Log.i("ChatRepository", "Gave up on held payment ${it.take(16)} - still unsettled")
            }
            settingsRepository.setHeldPayments(wallet, held - expired.toSet())
        }
        due
    }

    /** iOS `holdPayment`: the first hold's time is kept. */
    private suspend fun holdPayment(wallet: String, txId: String) = heldPaymentsMutex.withLock {
        val key = txId.lowercase()
        val held = settingsRepository.heldPayments(wallet)
        if (key !in held) settingsRepository.setHeldPayments(wallet, held + (key to System.currentTimeMillis()))
    }

    /** iOS `releaseHeldPayment`. */
    private suspend fun releaseHeldPayment(wallet: String, txId: String) = heldPaymentsMutex.withLock {
        val key = txId.lowercase()
        val held = settingsRepository.heldPayments(wallet)
        if (key in held) settingsRepository.setHeldPayments(wallet, held - key)
    }

    // MARK: KNS reveals (iOS ChatService+Fetching.swift `handleKNSOperationTransactionIfNeeded`)

    /**
     * A KNS reveal is kept out of the chats as a payment, and nothing else: K reads no .kas names
     * since 2026-11-23 (iOS 518fdc8c), so a domain transfer files no "Sent/Received domain"
     * message any more. A payment bubble an older build made from it goes; a text line an older
     * build filed ("Sent alice.kas domain") stays and still draws.
     */
    private suspend fun handleKnsRevealTransaction(myAddress: String, tx: TransactionResponse) {
        val txId = tx.transactionId.trim()
        if (txId.isEmpty()) return
        database.messageDao().getById(txId, myAddress)?.let { existing ->
            if (existing.type == MessageProtocol.TYPE_PAY) database.messageDao().deleteById(txId, myAddress)
        }
    }

    // MARK: - With the indexer down (iOS 4f8e14bb)

    /** First-contact transactions being checked right now, so a block seen twice is handled once. */
    private val inboxScanInFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    init {
        scope.launch {
            com.kachat.app.services.IndexerHealth.recovered.collect { downSinceMs ->
                try {
                    catchUpAfterIndexerOutage(downSinceMs)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("ChatRepository", "Catch-up after the indexer came back failed", e)
                }
            }
        }
        // While the indexer is down, for the active account, with the app in front: every block
        // from the node is checked for a first-contact message tagged for this wallet.
        scope.launch {
            combine(
                com.kachat.app.services.IndexerHealth.isDown,
                walletManager.activeAddressFlow,
                notificationHelper.appForegroundFlow,
                com.kachat.app.services.WalletOnly.on,
            ) { down, address, foreground, walletOnly ->
                // never on a wallet-only account: it has no chats (iOS 8004db51 `refreshInboxBlockScan`)
                if (down && foreground && !walletOnly) address?.takeIf { it.isNotEmpty() } else null
            }
                .distinctUntilChanged()
                .collectLatest { wallet ->
                    if (wallet != null) runInboxBlockScan(wallet)
                }
        }
    }

    /**
     * The indexer is back: it serves the outage window again, so anything the chain's history
     * didn't have comes in now. Messages already here are dropped by txId (iOS
     * `catchUpAfterIndexerOutage`). The wallet's own payment read is the REST API's either way.
     */
    private suspend fun catchUpAfterIndexerOutage(downSinceMs: Long) {
        val floor = (downSinceMs - OUTAGE_REWIND_MARGIN_MS).coerceAtLeast(0L)
        database.messageDao().rewindAllMessageSyncCursors(floor)
        val myAddress = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (myAddress != null) {
            settingsRepository.handshakeSyncCursor(myAddress).first()?.takeIf { it > floor }?.let {
                settingsRepository.setHandshakeSyncCursor(myAddress, floor)
            }
            settingsRepository.handshakeOutSyncCursor(myAddress).first()?.takeIf { it > floor }?.let {
                settingsRepository.setHandshakeOutSyncCursor(myAddress, floor)
            }
            // first messages too: what the indexer missed is listed dated before where they were read to (audit 2027-01-02 M1)
            chatRequestStore.rewindInboxCursor(myAddress, floor)
        }
        syncMessages()
    }

    /**
     * With the indexer down nothing can look an inbox tag up, so someone writing for the first
     * time would go unseen: their address isn't subscribed to. Until it's back, every block from
     * the node is checked for a first-contact message tagged for [wallet] (iOS
     * `refreshInboxBlockScan`). Ends when the caller's `collectLatest` moves on.
     */
    private suspend fun runInboxBlockScan(wallet: String) {
        val tagged = com.kachat.app.services.ChainHistoryRows.hex(
            MessageProtocol.DM_PREFIX + com.kachat.app.util.InboxTag.compute(wallet) + ":"
        )
        // Doubling from 5 s while it keeps failing, and offline it waits for the network (audit
        // 2026-11-25 N1).
        val retry = nodePoolManagerLazy.get().blockStreamRetry()
        while (true) {
            var conn: com.kachat.app.services.grpc.KaspadConnection? = null
            var subscribed = false
            try {
                val connection = nodePoolManagerLazy.get().getBroadcastConnection()
                conn = connection
                // Captured before subscribing: a death racing the NOTIFY_START reads as moved.
                val subscribedGeneration = connection.connectionGeneration.value
                val blocks = connection.subscribeToBlockAdded(owner = INBOX_SCAN_OWNER)
                subscribed = true
                kotlinx.coroutines.coroutineScope {
                    val collector = launch {
                        blocks.collect { block ->
                            val blockTime = if (block.hasHeader()) block.header.timestamp else System.currentTimeMillis()
                            for (tx in block.transactionsList) {
                                if (tx.payload.startsWith(tagged) && tx.hasVerboseData()) {
                                    scope.launch { ingestInboxBlockHit(tx, blockTime, wallet) }
                                }
                            }
                        }
                    }
                    connection.connectionGeneration.first { it != subscribedGeneration }
                    collector.cancel()
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("ChatRepository", "Inbox block scan interrupted, retrying", e)
            } finally {
                if (subscribed) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        try {
                            conn?.unsubscribeFromBlockAdded(owner = INBOX_SCAN_OWNER)
                        } catch (e: Exception) {
                            Log.d("ChatRepository", "Inbox block scan stop failed: ${e.message}")
                        }
                    }
                }
            }
            retry.pause()
        }
    }

    /**
     * The first output only claims who wrote it; the input's signature has to prove it before a
     * contact and a Message Request exist for them (iOS `ingestInboxBlockHit`). A guard around
     * the whole of it: one transaction that can't be handled costs nothing else.
     */
    private suspend fun ingestInboxBlockHit(tx: protowire.Rpc.RpcTransaction, blockTime: Long, wallet: String) {
        val txId = tx.verboseData.transactionId
        if (walletManager.isLoggedOut) return
        if (txId.isBlank() || !isActiveWalletAddress(wallet) || !inboxScanInFlight.add(txId)) return
        try {
            if (database.messageDao().exists(txId, wallet)) return
            if (!liveBaselines.isKnown(wallet)) loadLiveBaseline(wallet)
            val sender = tx.outputsList.firstOrNull()?.let { output ->
                KaspaAddress.addressFromScriptPublicKey(output.scriptPublicKey.scriptPublicKey)
            } ?: return
            if (sender.equals(wallet, ignoreCase = true) || chatRequestStore.isBlocked(sender)) return
            val deleted = database.contactDao().getDeletedContact(sender, wallet)
            if (isTombstoned(deleted, txId, blockTime)) return
            // a deleted bot's messages are dropped until it's added back (iOS 1e5ef6ca)
            if (deleted != null && !deleted.lifted && com.kachat.app.models.KaChatBot.isBot(sender)) return
            // UNKNOWN is the REST server not listing the new transaction yet, not a bad signature:
            // asked again a few times, or a first message from someone new would be lost for good.
            val chainHistory = networkService.chainHistory
            var proof = chainHistory.provenSender(txId, sender, wallet)
            var attempt = 0
            while (proof == com.kachat.app.services.SenderProof.UNKNOWN && attempt < INBOX_PROOF_RETRIES && isActiveWalletAddress(wallet)) {
                attempt++
                delay(attempt * INBOX_PROOF_RETRY_STEP_MS)
                proof = chainHistory.provenSender(txId, sender, wallet)
            }
            if (proof != com.kachat.app.services.SenderProof.PROVEN || !isActiveWalletAddress(wallet)) return
            val privateKey = accountKey(wallet) ?: return
            val isNewSender = database.contactDao().getContact(sender, wallet) == null
            if (isNewSender) {
                val senderPubKeyHex = runCatching {
                    KaspaAddress.decode(sender).second.joinToString("") { "%02x".format(it) }
                }.getOrNull()
                database.contactDao().insert(
                    ContactEntity(
                        id = sender, walletAddress = wallet, alias = null, knsName = null,
                        publicKeyHex = senderPubKeyHex,
                        // Not accepted yet: a Message Request, out of the push watch list.
                        conversationStatus = "pending",
                    )
                )
            }
            val contact = database.contactDao().getContact(sender, wallet) ?: return
            val normalized = MessageProtocol.normalizeFirstContact(String(tx.payload.hexToBytes(), Charsets.UTF_8))
            val parts = normalized.split(":", limit = 5)
            if (parts.size == 5 && parts[4].isNotEmpty()) {
                processContextualMessage(
                    wallet,
                    contact,
                    ContextualMessageIndexerResponse(
                        txId = txId,
                        sender = sender,
                        alias = com.kachat.app.services.ChainHistoryRows.hex(parts[3]),
                        blockTime = blockTime,
                        messagePayload = com.kachat.app.services.ChainHistoryRows.hex(parts[4]),
                    ),
                    privateKey,
                    senderProven = true,
                )
            }
            if (isNewSender) {
                networkService.indexerApi.value?.let { syncContextualMessages(wallet, it, onlyContactIds = setOf(sender)) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("ChatRepository", "First-contact block hit ${txId.take(12)} failed", e)
        } finally {
            inboxScanInFlight.remove(txId)
        }
    }

    companion object {
        /** The subscriber name of the first-contact block scan on the node connection. */
        private const val INBOX_SCAN_OWNER = "inbox-scan"
        private const val INBOX_SCAN_RETRY_MS = 5_000L
        /** The most payments one [recheckPaymentMemos] asks for, and the pause between them (a shared, rate-limited API). */
        private const val PAYMENT_MEMO_RECHECKS = 300
        private const val PAYMENT_MEMO_RECHECK_SPACING_MS = 250L
        /** How the indexer serves a quantum-safe setup: hex of "/0tRA", the base64 of FF 'K' 'Q' 01 (any type under 4). */
        internal const val SETUP_PAYLOAD_START = "2f30745241"
        private const val INBOX_PROOF_RETRIES = 3
        private const val INBOX_PROOF_RETRY_STEP_MS = 3_000L
        /** How far behind an outage's start the cursors rewind when the indexer is back. */
        private const val OUTAGE_REWIND_MARGIN_MS = 10 * 60_000L

        /**
         * [matchProvisionalOutgoing]'s decision. Pending rows only for the sole-candidate
         * fallback: a Failed row is settled by its content, never by being the only one left,
         * which used to turn it into Sent on another message's transaction (iOS 4f8e14bb). A live
         * send of the same text is the likelier source and goes first.
         */
        internal fun matchProvisionalCandidates(
            candidates: List<MessageEntity>,
            plaintextBody: String?,
            nearTimestamp: Long,
            /** Placeholders whose send failed with a definite error ([DefiniteSendFailures]). */
            definitelyFailed: Set<String> = emptySet(),
            nowMs: Long = System.currentTimeMillis(),
            /** When a row was last tried again, by its id: a copy read back after a late Retry is still that message's
             *  (iOS f4e704f4 `outgoingTriedAt`). */
            triedAt: Map<String, Long> = emptyMap(),
        ): ProvisionalMatch {
            if (candidates.isEmpty()) return ProvisionalMatch.None
            val body = plaintextBody?.trim()
            if (!body.isNullOrEmpty()) {
                val sameText = candidates.filter { it.plaintextBody?.trim() == body }
                // A Failed row is taken over only by what can be its own copy (audit C3): never
                // one that failed for sure, and only a copy sent within 5 minutes of it - not an
                // own send of the same text from another device hours later. A copy with no time
                // yet (the mempool) is new: now (iOS e0ecf6ec `sentNear`).
                val copyMs = if (nearTimestamp > 0L) nearTimestamp else nowMs
                (sameText.firstOrNull { it.deliveryStatus == "pending" }
                    ?: sameText.firstOrNull {
                        it.deliveryStatus == "failed" && it.id !in definitelyFailed &&
                            (isOwnCopyTime(it.blockTimestamp, copyMs) || triedAt[it.id]?.let { at -> isOwnCopyTime(at, copyMs) } == true)
                    })
                    ?.let { return ProvisionalMatch.Exact(it) }
            }
            val pending = candidates.filter { it.deliveryStatus == "pending" }
            if (pending.isEmpty()) return ProvisionalMatch.None
            val sole = pending.singleOrNull() ?: return ProvisionalMatch.Ambiguous
            val archiveIsNewer = nearTimestamp <= 0L || nearTimestamp >= sole.blockTimestamp - PROVISIONAL_CLOCK_SKEW_MS
            return if (archiveIsNewer) ProvisionalMatch.Sole(sole) else ProvisionalMatch.None
        }

        /**
         * [firstContactInboxTag]'s decision. Every address check is case-insensitive, the
         * "have they written to us" lookup included: it used to match the stored conversation
         * exactly, so an address typed or scanned in upper case sent an established contact a
         * tagged first-contact message, landing in their Message Requests (iOS 1e07e72, audit
         * IOS-008). [hasReceivedFrom] is handed the lowercased address, and answers whether they
         * sent us a message - a payment from them is not one (iOS 1eb4708).
         */
        internal suspend fun firstContactInboxTagFor(
            address: String,
            me: String,
            state: ChatRequestState,
            hasReceivedFrom: suspend (lowercasedAddress: String) -> Boolean,
            inboxSupported: suspend () -> Boolean,
        ): String? {
            if (address.equals(me, ignoreCase = true)) return null
            val key = address.lowercase()
            if (key in state.privateChats || key in state.inboxTagged) return null
            if (hasReceivedFrom(key)) return null
            if (!inboxSupported()) return null
            return com.kachat.app.util.InboxTag.compute(address)
        }

        /**
         * The payment sync's direction analysis (iOS `fetchPaymentsFromKaspaAPI`): [inputs] are the
         * spent outpoints' addresses (null = not resolved), [outputs] each output's address and
         * amount, [outputScripts] each output's script hex. An output pays us when its script is
         * [myScriptHex]; only an output without a script (or without [myScriptHex]) falls back to
         * its address label, and one labelled ours whose script isn't counts for nobody (IOS-098).
         *  - Outgoing: one of the inputs is ours and something goes to another address. The
         *    destination is the smallest output to an address that is neither ours nor the
         *    first foreign input's (the larger one is usually change); a foreign input's own
         *    output is the fallback.
         *  - Incoming: none of the resolved inputs is ours and something comes to us; the payer is
         *    the first foreign input.
         *  - Unresolved: no input address resolved at all - the next poll retries.
         * Addresses compare case-insensitively.
         */
        internal fun classifyPaymentTx(
            myAddress: String,
            inputs: List<String?>,
            outputs: List<Pair<String?, Long>>,
            outputScripts: List<String?> = emptyList(),
            myScriptHex: String? = null,
        ): PaymentTxDirection {
            val resolved = inputs.mapNotNull { it?.trim()?.takeIf { a -> a.isNotEmpty() } }
            if (resolved.isEmpty()) return PaymentTxDirection.Unresolved
            val weAreSender = resolved.any { it.equals(myAddress, ignoreCase = true) }
            val foreignSender = resolved.firstOrNull { !it.equals(myAddress, ignoreCase = true) }

            var toUs = 0L
            var toOthers = 0L
            var recipient: String? = null
            var recipientAmount = 0L
            for ((i, output) in outputs.withIndex()) {
                val (rawAddress, amount) = output
                // paid to us: by the output's script when there is one (the signed data), else
                // by its label (IOS-098 / AND-045)
                val script = outputScripts.getOrNull(i)?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
                val paysUs = if (script != null && myScriptHex != null) {
                    script == myScriptHex
                } else {
                    rawAddress?.trim()?.equals(myAddress, ignoreCase = true) == true
                }
                // The amounts are the REST API's (a user-set server): a sum that isn't one is a
                // made-up transaction, skipped (iOS audit 2026-11-27 R6).
                if (paysUs) {
                    toUs = com.kachat.app.util.UtxoMath.restSumOrNull(toUs, amount) ?: return PaymentTxDirection.None
                    continue
                }
                val address = rawAddress?.trim()?.takeIf { it.isNotEmpty() } ?: continue
                // labelled ours, but the script says otherwise: not ours, and not anyone's we can
                // name either
                if (address.equals(myAddress, ignoreCase = true)) continue
                toOthers = com.kachat.app.util.UtxoMath.restSumOrNull(toOthers, amount) ?: return PaymentTxDirection.None
                if (foreignSender == null || !address.equals(foreignSender, ignoreCase = true)) {
                    // the actual destination, not change back to a co-signing sender: prefer the
                    // smaller amount (the larger is usually change)
                    if (recipient == null || amount < recipientAmount) {
                        recipient = address
                        recipientAmount = amount
                    }
                } else if (recipient == null) {
                    recipient = address
                    recipientAmount = amount
                }
            }

            if (weAreSender) {
                if (toOthers <= 0 || recipient == null) return PaymentTxDirection.None
                return PaymentTxDirection.Outgoing(recipient, recipientAmount)
            }
            if (toUs <= 0 || foreignSender == null) return PaymentTxDirection.None
            return PaymentTxDirection.Incoming(foreignSender, toUs)
        }

        /** [classifyPaymentTx] over a REST transaction as the payment sync reads it: "paid to
         *  [myAddress]" from each output's script hex compared with [myAddress]'s own script - the
         *  signed data - with the address label only when there is no script (iOS 5a78d06,
         *  IOS-098 / AND-045). */
        internal fun classifyPaymentTx(myAddress: String, tx: TransactionResponse): PaymentTxDirection {
            val myScriptHex = runCatching { KaspaAddress.getScriptPublicKey(myAddress).lowercase() }.getOrNull()
            // Gson leaves a field the JSON lacks null whatever its Kotlin type
            val outputs = (tx.outputs as List<com.kachat.app.services.TransactionOutput>?).orEmpty()
            return classifyPaymentTx(
                myAddress,
                tx.inputs.map { it.previousOutpointAddress },
                outputs.map { it.scriptPublicKeyAddress to it.amount },
                outputScripts = outputs.map { it.scriptPublicKey as String? },
                myScriptHex = myScriptHex,
            )
        }

        /** The indexer's sender for [txId] among its `payments/by-receiver` [rows], trimmed and
         *  lowercased; null when no row names it (iOS `indexerSender`). */
        internal fun indexedPaymentSender(rows: List<com.kachat.app.services.PaymentIndexerResponse>, txId: String): String? {
            val row = rows.firstOrNull { it.txId?.equals(txId, ignoreCase = true) == true } ?: return null
            return row.sender?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        }

        /** Who a node-confirmed payment is filed from (iOS 5a78d06, IOS-096 / AND-044): only when
         *  the indexer names a sender and it agrees with the REST one (or REST named none) - else
         *  null, and the payment stays held. */
        internal fun nodeOnlyPaymentSender(restSender: String?, indexedSender: String?): String? {
            if (indexedSender == null) return null
            if (restSender != null && restSender.lowercase() != indexedSender) return null
            return restSender ?: indexedSender
        }

        /** The verdict a received payment is filed by (iOS 2343e84, IOS-094): a Valid check with no
         *  verified input that isn't ours names no sender - the REST label is all there is - so it
         *  goes the Unknown way (node + indexer cross-check), never filed under the label. */
        internal fun paymentSignatureCheck(
            verdict: com.kachat.app.util.KaspaSignatureVerifier.ReceivedCheck,
        ): com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck =
            if (verdict.check == com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck.Valid && verdict.sender == null) {
                com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck.Unknown
            } else {
                verdict.check
            }

        /** How many held payments one sync re-reads at most, and how long one is kept (iOS 5806362). */
        internal const val HELD_PAYMENTS_PER_SYNC = 25
        internal const val HELD_PAYMENT_MAX_AGE_MS = 7L * 86_400_000
        internal const val WAITING_PAYMENT_MAX_AGE_MS = 86_400_000L

        /** Seconds before each look at a received payment that isn't accepted (iOS `followMempoolFiledPayment`). */
        internal val FOLLOW_PAYMENT_WAITS_S = listOf(60L, 240, 300, 600, 1_800, 3_600, 3_600, 7_200, 14_400, 28_800, 28_800)

        /** Whether a payment made at [blockTime] that isn't accepted at [now] may still be: for a day. */
        internal fun mayStillLand(blockTime: Long?, now: Long): Boolean =
            (blockTime ?: 0L) <= 0L || now - (blockTime ?: 0L) < WAITING_PAYMENT_MAX_AGE_MS

        /** 20 seconds before the next look at a waiting payment, doubling up to 5 minutes. */
        internal fun waitingLookDelayMs(looks: Int): Long = minOf(300_000L, 20_000L shl looks.coerceIn(0, 4))

        /** iOS `heldPaymentTxIds`: (due, expired) of [held] (txid -> first held ms) at [now] - an
         *  entry is given up once more than 7 days old; the rest are due, sorted, at most 25. */
        internal fun heldPaymentsDue(
            held: Map<String, Long>, now: Long, maxAgeMs: Long = HELD_PAYMENT_MAX_AGE_MS,
        ): Pair<List<String>, List<String>> {
            val expired = held.filter { (_, at) -> now > at + maxAgeMs }.keys.toList()
            val due = (held.keys - expired.toSet()).sorted().take(HELD_PAYMENTS_PER_SYNC)
            return due to expired
        }

        /** iOS `isKNSRevealSignatureScript`: the signature script of a KNS reveal input - it
         *  pushes "kns" and carries a known operation ("addProfile", "create", "transfer") and a
         *  KNS field ("p":"domain", "key": or "id":), all matched as hex. */
        internal fun isKnsRevealSignatureScript(signatureScriptHex: String): Boolean {
            val lowered = signatureScriptHex.lowercase()
            if (!lowered.contains("036b6e73")) return false // push "kns"
            val hasKnownOp = lowered.contains("226f70223a2261646450726f66696c6522") || // "op":"addProfile"
                lowered.contains("226f70223a2263726561746522") || // "op":"create"
                lowered.contains("226f70223a227472616e7366657222") // "op":"transfer"
            if (!hasKnownOp) return false
            return lowered.contains("2270223a22646f6d61696e22") || // "p":"domain"
                lowered.contains("226b6579223a") || // "key":
                lowered.contains("226964223a") // "id":
        }

        /** iOS `isKNSRevealTransaction`: any input's signature script is a KNS reveal's. */
        internal fun isKnsRevealTransaction(tx: TransactionResponse): Boolean =
            (tx.inputs as List<com.kachat.app.services.TransactionInput>?).orEmpty().any { input ->
                val script = input.signatureScript as String?
                !script.isNullOrEmpty() && isKnsRevealSignatureScript(script)
            }

        /**
         * A `.kachat` registry or offer transaction (register and its commit, buy, list, extend,
         * renew, transfer, offers, release, reclaim) - never a payment chat (iOS 0b4e27e
         * `isKachatContractTransaction`). [ownAddresses]: the chatting address and every revealed
         * spending address, lowercased - read only when the transaction has a P2SH output, since
         * without one the output rule can never say "contract" (iOS d80c497).
         *
         * Since quantum (KIP-22) addresses, "P2SH" alone no longer means "contract": every
         * spending-address send carries P2SH change, and a payment can be PAID from a P2SH
         * address. So:
         * - a `kchat:1:name:` / `kchat:1:offer:` payload is a contract;
         * - a P2SH input is a covenant spend UNLESS it is a KIP-22 spend of its own address
         *   ([isKip22Spend]);
         * - a P2SH output by itself proves nothing on a received payment (it is the payer's
         *   change). The one contract transaction without a payload is the commit, and it pays
         *   only the contract and the committer's own change - so only on this wallet's OWN
         *   sends does "every outside output is P2SH" still mean the commit, never a chat (keeps
         *   commits out of "sent 0.2" payment chats, iOS 32fdaa4).
         */
        internal fun isKachatContractTransaction(tx: TransactionResponse, ownAddresses: () -> Set<String>): Boolean {
            val payload = tx.payload?.takeIf { it.isNotEmpty() }?.let { runCatching { it.hexToBytes() }.getOrNull() }
            if (payload != null) {
                val text = String(payload, Charsets.UTF_8)
                if (text.startsWith("kchat:1:name:") || text.startsWith("kchat:1:offer:")) return true
            }
            for (input in tx.inputs) {
                if (isScriptAddress(input.previousOutpointAddress) && !isKip22Spend(input)) return true
            }
            // Without a P2SH output the output rule below can never say "contract" - and the own
            // set, memoized as it is, is not worth touching for the common all-key transaction.
            if (tx.outputs.none { isScriptAddress(it.scriptPublicKeyAddress) }) return false
            val own = ownAddresses()
            val paidByUs = tx.inputs.any { input ->
                val address = input.previousOutpointAddress?.lowercase() ?: return@any false
                address in own
            }
            if (!paidByUs) return false
            val outside = tx.outputs.filter { output ->
                val address = output.scriptPublicKeyAddress?.lowercase() ?: return@filter true
                address !in own
            }
            return outside.isNotEmpty() && outside.all { isScriptAddress(it.scriptPublicKeyAddress) }
        }

        /**
         * A KIP-22 (quantum address) spend of a P2SH input (iOS `isKip22Spend`): the signature
         * script is exactly `0x41 <64-byte sig> <sighash byte>` then the canonical push of the
         * 34-byte redeem `0x20 <x-only key> 0xac` (101 bytes in all), and the redeem hashes to the
         * input's own P2SH address. Anything else spending P2SH (the registry's reveal, bond, gap
         * and offer covenants) is a contract.
         */
        internal fun isKip22Spend(input: TransactionInput): Boolean {
            val hex = input.signatureScript as String?
            if (hex == null || hex.length != 202) return false
            val b = runCatching { hex.hexToBytes() }.getOrNull() ?: return false
            if (b.size != 101 || b[0] != 0x41.toByte() || b[66] != 0x22.toByte() || b[67] != 0x20.toByte() ||
                b[100] != 0xac.toByte()
            ) return false
            val redeem = b.copyOfRange(67, 101)
            val address = input.previousOutpointAddress?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
            val expected = com.kachat.app.services.kachatnames.KachatNamesService.p2shAddress(
                com.kachat.app.services.kachatnames.KachatNames.Codec.p2shScript(redeem)
            ) ?: return false
            return expected.lowercase() == address
        }

        /** A pay-to-script-hash address (`kaspa:p...` / `kaspatest:p...`, version byte 0x08):
         *  a contract, never a chat partner (iOS 32fdaa4, isScriptAddress). */
        internal fun isScriptAddress(address: String?): Boolean {
            if (address.isNullOrBlank()) return false
            return runCatching { KaspaAddress.decode(address.trim().lowercase()).first == 0x08.toByte() }.getOrDefault(false)
        }

        /** "1", "3.98962" — trimmed decimal KAS amount, matching the reference apps' payment bubble style. */
        internal fun formatKas(sompi: Long): String {
            val kas = sompi.toDouble() / 100_000_000.0
            return String.format(java.util.Locale.US, "%.8f", kas).trimEnd('0').trimEnd('.')
        }

        /**
         * Decides the conversation status for a freshly-received handshake, given the
         * existing contact's prior state (null if this is a never-seen-before sender).
         * If we already sent them a handshake (or the conversation is already active),
         * this incoming one is their reply — auto-activate. Also auto-activates if THEY
         * marked this handshake as a response ([HandshakePayload.isResponse]) — that's them
         * confirming the connection, which needs to clear our own pending/request-to-connect
         * state even if we ourselves never sent a handshake (e.g. they're replying to a plain
         * message we sent to a contact we added manually, not via a handshake at all).
         * Otherwise it's a fresh incoming request that needs an explicit Accept/Decline from
         * the user.
         */
        internal fun deriveIncomingHandshakeStatus(existingStatus: String?, existingHandshakeComplete: Boolean, incomingIsResponse: Boolean = false): String {
            return when {
                existingStatus == "active" -> "active"
                existingHandshakeComplete -> "active"
                incomingIsResponse -> "active"
                else -> "pending"
            }
        }

        /** [photosUnlockAt]'s date: 10 minutes after whichever of you wrote first came second. */
        internal fun photosUnlockTime(firstSent: Long?, firstReceived: Long?): Long? {
            if (firstSent == null || firstReceived == null) return null
            return maxOf(firstSent, firstReceived) + PHOTO_UNLOCK_DELAY_MS
        }

        private const val PHOTO_UNLOCK_DELAY_MS = 600_000L

        /**
         * The sealed bytes of a contextual message read straight OFF CHAIN, where the payload is
         * the whole "kchat:1:comm:<alias>:<base64>" string rather than the indexer's already
         * stripped `message_payload`. Null when it is not a contextual message at all.
         */
        internal fun decodeOnChainContextualPayload(hexPayload: String): ByteArray? {
            val text = try {
                // A first-contact `dm` message reads as `comm` (NO_HANDSHAKE_MESSAGING.md).
                MessageProtocol.normalizeFirstContact(String(hexPayload.hexToBytes(), Charsets.US_ASCII))
            } catch (e: Exception) {
                return null
            }
            val prefix = listOf("kchat:1:comm:", "ciph_msg:1:comm:").firstOrNull { text.startsWith(it) }
                ?: return null
            // "<alias>:<base64>" - the alias is plaintext and colon-delimited, so the sealed part
            // is everything after the FIRST colon that follows the prefix.
            val rest = text.removePrefix(prefix)
            val base64 = rest.substringAfter(':', missingDelimiterValue = "")
            if (base64.isEmpty()) return null
            return try { Base64.getDecoder().decode(base64) } catch (e: Exception) { null }
        }

        /**
         * Unlike handshake payloads (raw binary on-chain), comm payloads are base64 text
         * on-chain ("kchat:1:comm:<alias>:<base64>", or the legacy `ciph_msg:1:` root) — the indexer's message_payload
         * for a contextual message is hex(base64 ascii text), not hex(raw bytes) like a
         * handshake's. Decode both layers to get back to the actual encrypted bytes.
         */
        internal fun decodeContextualMessagePayload(hexPayload: String): ByteArray {
            val base64Text = String(hexPayload.hexToBytes(), Charsets.US_ASCII)
            return Base64.getDecoder().decode(base64Text)
        }

        /** The indexer's alias query param is hex-of-the-ASCII-bytes of the 12-char alias string, not hex-of-the-raw-6-bytes. */
        internal fun hexEncodeAscii(s: String): String =
            s.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

        /** The poll loop's cadences live in [ChatPollSchedule]. */
        private const val SYNC_TROUBLE_AFTER_FAILED_CYCLES = 3

        /** How often a contact's own transactions are read for aliases - see [discoverPeerAliases]. */
        private const val ALIAS_DISCOVERY_ON_SCREEN_MS = 2 * 60_000L
        private const val ALIAS_DISCOVERY_INTERVAL_MS = 5 * 60_000L
        private const val ALIAS_DISCOVERY_TX_LIMIT = 25
        private const val ALIAS_DISCOVERY_SHALLOW_TX_LIMIT = 5
        private const val ALIAS_DISCOVERY_DEEP_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val ALIAS_DISCOVERY_PREFS = "kachat_alias_discovery"

        /** Poll-path payments page (once per sweep) — see [runSync]; manual refresh keeps limit 50. */
        private const val PAYMENT_POLL_LIMIT = 10
        /** When payments the server cut short are read on (iOS 38e3570e `owePayments`). */
        private const val PAYMENT_RETRY_MS = 600_000L
        private const val PAYMENT_CATCH_UP_PREFS = "kachat_payment_catch_up"
        /** A whole-history payment read ([syncPayments]): iOS fetchFullTransactionsPaginated's
         *  page size and its 10,000-transaction cap. */
        private const val PAYMENT_HISTORY_PAGE_SIZE = 50
        private const val PAYMENT_HISTORY_MAX_TRANSACTIONS = 10_000

        /** Tries per pushed message before the ingest leaves it to the regular sync, and the
         *  least time between two of them. */
        private const val PUSHED_MAX_ATTEMPTS = 9

        /** A pushed message not stored yet is read again after these waits, one after another: 3, 8, 18 and
         *  38 s after its push (iOS retries at 5, 15 and 30 s). */
        internal val PUSHED_FOLLOW_UP_MS = longArrayOf(3_000L, 5_000L, 10_000L, 20_000L)
        private const val PUSHED_RETRY_SPACING_MS = 10_000L
        /** Between contacts in a sweep (iOS 120 ms) - see [syncContextualMessages]. */
        private const val CONTACT_SWEEP_SPACING_MS = 110L

        /**
         * Page size and per-sweep page cap for the paginated contextual-message fetch in
         * [syncContextualMessages]. A caught-up conversation always ends on its first, short page,
         * so the cap only bites while a genuine backlog is draining (the first fetch of a peer's
         * whole pre-handshake history) - and that simply continues on the next sweep from the
         * cursor this one left behind.
         */
        private const val CONTEXTUAL_PAGE_LIMIT = 50
        private const val CONTEXTUAL_MAX_PAGES_PER_SWEEP = 20
        /** One chat read from its start, or again ([HistoryRead]): up to 10,000 messages of each alias, as iOS. */
        private const val CONTEXTUAL_MAX_PAGES_OF_A_CHAT = 200

        /** Own sends' cursors sit beside the incoming ones, per (contact, alias) - see
         *  [syncOutgoingContextualMessages]. */
        private const val OUTGOING_CURSOR_PREFIX = "out|"
        /** How often the poll path reads the own sends of a chat that isn't on screen (audit
         *  2026-11-25 B1: 60 s made every sweep read them; another device's send also pushes). */
        private const val OUTGOING_SWEEP_INTERVAL_MS = 5 * 60_000L
        /** iOS `legacyAliasPollIntervalMs`: quiet old-style aliases, once per launch, then daily. */
        private const val LEGACY_OUTGOING_ALIAS_POLL_INTERVAL_MS = 24L * 60 * 60 * 1000
        /** iOS's wait before it trusts that an own transaction isn't this device's send in flight. */
        private const val OWN_SEND_PUSH_DELAY_MS = 3_000L

        /** How far behind a contact's cursor a catch-up sweep starts - iOS syncReorgBufferMs. */
        private const val SYNC_REORG_REWIND_MS = 10L * 60 * 1000

        /** The same for the fast open-chat tick - iOS liveTailReorgBufferMs. Small, so the tick
         *  does not re-download a ten-minute window every two seconds. */
        private const val LIVE_TAIL_REORG_REWIND_MS = 90L * 1000

        /** How far apart in block time the parts of one voice note or photo are looked for. */
        private const val MEDIA_PART_WINDOW_MS = 24L * 60 * 60 * 1000

        /** How far behind a reply to look for the message it replied to - iOS replyRecoveryRewindMs. */
        private const val REPLY_RECOVERY_REWIND_MS = 24L * 60 * 60 * 1000

        /**
         * How far apart a provisional placeholder's wall-clock timestamp and its confirmed
         * sibling's chain blockTime may sit and still count as the same logical message. The
         * real pair is minutes apart at most (both are epoch ms around the moment of sending;
         * only the IMPORT may happen days later, and import time doesn't enter the comparison),
         * so 48 hours is generous headroom for clock skew while keeping an old identical text
         * ("ok", a repeated payment amount) from being mistaken for the twin.
         */
        internal const val PROVISIONAL_MATCH_WINDOW_MS = 48L * 60 * 60 * 1000

        /** Tolerated device-clock vs chain-clock skew when deciding "the archive row is not older
         *  than the placeholder" in [matchProvisionalOutgoing]'s sole-candidate rule. */
        internal const val PROVISIONAL_CLOCK_SKEW_MS = 10L * 60 * 1000

        /** Minimum placeholder age before the repair sweep may touch it — anything younger could
         *  be a live in-flight send whose finalize is about to run. */
        internal const val PROVISIONAL_REPAIR_MIN_AGE_MS = 2L * 60 * 1000

        /**
         * How far from a placeholder a delivered message with the same text may sit and still be
         * that send's own copy, for the repair sweep and a Failed row (audit 2026-11-27 C3). The
         * real pair is seconds apart; 48 hours let an earlier "ok" delete a later Failed "ok".
         * 5 minutes, as iOS e0ecf6ec `failedRowTakeoverWindowMs` (audit 2026-11-29 C3; it was 10).
         */
        internal const val PROVISIONAL_OWN_COPY_WINDOW_MS = 5L * 60 * 1000

        /** Whether a copy at [copyTimestamp] can belong to a send placed at [placeholderTimestamp]. */
        internal fun isOwnCopyTime(placeholderTimestamp: Long, copyTimestamp: Long): Boolean =
            kotlin.math.abs(copyTimestamp - placeholderTimestamp) <= PROVISIONAL_OWN_COPY_WINDOW_MS

        /**
         * Whether the repair may look for [row]'s delivered copy at all (audit C3): never for a send
         * that failed for sure (it never went out), and not while another placeholder with the
         * same text sits near it - one delivered copy can't tell the two apart, so neither goes.
         */
        internal fun mayLookForOwnCopy(row: MessageEntity, placeholders: List<MessageEntity>, definitelyFailed: Set<String>): Boolean {
            if (row.id in definitelyFailed) return false
            val body = row.plaintextBody?.trim().takeUnless { it.isNullOrEmpty() } ?: return false
            return placeholders.none { other ->
                other.id != row.id && other.contactId == row.contactId && other.walletAddress == row.walletAddress &&
                    other.plaintextBody?.trim() == body &&
                    kotlin.math.abs(other.blockTimestamp - row.blockTimestamp) <= 2 * PROVISIONAL_OWN_COPY_WINDOW_MS
            }
        }
    }
}

/** Which way a transaction moved money for the payment sync - see [ChatRepository.classifyPaymentTx]. */
internal sealed class PaymentTxDirection {
    /** No input address resolved yet. */
    object Unresolved : PaymentTxDirection()
    /** Neither a payment we sent nor one we received (e.g. a move back to ourselves). */
    object None : PaymentTxDirection()
    data class Incoming(val sender: String, val amountSompi: Long) : PaymentTxDirection()
    data class Outgoing(val recipient: String, val amountSompi: Long) : PaymentTxDirection()
}

/** The push service keeps the first 1,000 of each list of people kept quiet (iOS e0b9b90f `maxQuietSenders`). */
internal const val MAX_QUIET_SENDERS = 1_000

/** [addresses] as the push registration lists them: lowercased, each once, in order, the first [MAX_QUIET_SENDERS]. */
internal fun quietSenders(addresses: Collection<String>): List<String> =
    addresses.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct().sorted().take(MAX_QUIET_SENDERS)
