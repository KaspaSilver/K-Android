package com.kachat.app.services

import kotlinx.coroutines.sync.withLock
import android.content.Context
import android.util.Log
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton

/**
 * A post scheduled for later (KAPOSTS_INDEXER.md section 5.10): built and signed when the author
 * picked the time, submitted by the indexer at that time - or by this phone, if the indexer could
 * not be reached, the next time the app runs after it.
 *
 * [txId] is the id the transaction will have on chain, computed before it is submitted (see
 * [com.kachat.app.util.KaspaTransactionId]) - the indexer keys its entry, its status and its
 * cancellation on it.
 */
data class KaPostScheduledEntry(
    val txId: String,
    val text: String,
    val notBeforeMs: Long,
    val createdAtMs: Long,
    /** "txid:index" of every coin this transaction spends - kept out of every other send until
     *  the post is on chain, or it would be invalid by the time its moment came. */
    val spentOutpoints: List<String>,
    /** The signed transaction itself, for the phone's own fallback submission. Dropped once the post leaves
     *  `scheduled` (iOS 47463893, audit 2026-12-17-2): nothing sends a settled one again. Null in entries saved since. */
    val transaction: RawTransaction?,
    /** Whether the indexer took it. False means this phone is the only thing that will send it. */
    val onServer: Boolean = false,
    val status: String = STATUS_SCHEDULED,
    val error: String? = null,
    val submittedAtMs: Long? = null,
    /**
     * The ids of every earlier version of this post, oldest first (an edit cancels one and signs
     * the next on the same coins, owner 2026-12-01). Signatures are deterministic, so the same
     * text on the same coins builds the same id again, and the indexer answers "scheduled" for an
     * id it already has as cancelled: no new version may reuse any of these (iOS 5d9bb760, audit
     * 2026-12-01 H1). Nullable, so entries saved before it read.
     */
    val previousIds: List<String>? = null,
) {
    /** This version's id and every earlier one's. */
    val allIds: Set<String> get() = setOf(txId) + previousIds.orEmpty()

    companion object {
        const val STATUS_SCHEDULED = "scheduled"
        const val STATUS_SUBMITTED = "submitted"
        const val STATUS_FAILED = "failed"
        const val STATUS_CANCELLED = "cancelled"
    }
}

/**
 * This wallet's scheduled posts, and the keeper of the coins they will spend.
 *
 * [reservedOutpoints] is read before inputs are chosen - by the wallet engine, and by `.kachat`
 * through `KachatNamesService.fundingUtxos` and the profile record - so a coin a scheduled post
 * depends on is never spent underneath it. The reservation lasts exactly as long as the entry is
 * `scheduled`; it's loaded for each wallet as the wallet loads (iOS 58a0b22, IOS-064). Mirrors
 * iOS's `KaPostsScheduledStore`.
 */
@Singleton
class KaPostsScheduledStore @Inject constructor(
    @ApplicationContext context: Context,
    private val walletManager: WalletManager,
    /** Lazy: the service is what talks to the indexer, and it must not need this store to exist. */
    private val kaPostsService: Provider<KaPostsService>,
    /** The local notification for a post only this phone holds (iOS `scheduleReminder`). */
    private val reminder: KaPostsScheduledReminder,
    /** Whether a post the node turned down is on chain already (iOS 369794e). */
    private val chainReader: KaPostChainReader,
    /** Holds the scheduled coins out of KaChat's own coin picks (see [holdReservedCoins]). */
    private val walletEngine: KaspaWalletEngine,
    /** Whether an edited post's original has gone out (iOS 5d9bb760 `hasGoneOut`). */
    private val nodePoolManager: NodePoolManager,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val appContext: Context = context.applicationContext

    private val _entries = MutableStateFlow<List<KaPostScheduledEntry>>(emptyList())
    val entries: StateFlow<List<KaPostScheduledEntry>> = _entries.asStateFlow()

    @Volatile
    private var loadedWallet: String? = null

    /** Posts being handed to the indexer, submitted or cancelled right now. Whichever started
     *  first decides, so a cancel can't race a submit and a second pass can't submit again (iOS
     *  ee5ec98). */
    private val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Posts whose edit is being saved right now (iOS 5d9bb760, audit 2026-12-01 M5): held from
     *  Save until the new version is scheduled or the edit gives up. Nothing submits, cancels or
     *  removes them meanwhile, and their row can't be tapped. Observed, so the row shows it. */
    private val _editing = MutableStateFlow<Set<String>>(emptySet())
    val editing: StateFlow<Set<String>> = _editing.asStateFlow()

    /** A post's @mentions as the keys they sign, for a post signed again here
     *  ([rescheduleAfterLostCancel]; iOS `KaPostsView.mentionedPubkeys(in:)`). Set by the Posts
     *  screen's view model while it lives; none without it. */
    @Volatile
    var mentionResolver: (suspend (String) -> List<String>)? = null

    private val purgeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)

    init {
        instance = this
        // Posts off (owner, 2026-12-01; iOS 5d9bb760 `KaPostsFeature.didChange`, audit L13): every
        // scheduled post is cancelled and deleted.
        purgeScope.launch {
            com.kachat.app.ui.KaPostsFeature.enabled.collect { on -> if (!on) runCatching { purgeForPostsOff() } }
        }
        // The coins scheduled KaPosts hold, for every builder from the moment a wallet loads -
        // not first when the KaPosts page renders, and never the previous wallet's (iOS 58a0b22, IOS-064).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            walletManager.activeAddressFlow.collect { runCatching { reloadIfNeeded() } }
        }
        // KaChat's wallet engine keeps a spent coin out of its picks for 10 minutes
        // ([OutpointReservations]); a scheduled post's coins are held again well inside that, for
        // as long as the post waits, so no send, message or name action spends them meanwhile.
        // Only while a post waits, or coins just sent are still held: it used to wake every four
        // minutes for the life of the process, scheduled posts or not (audit L13).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            _entries.map { list -> list.any { it.status == KaPostScheduledEntry.STATUS_SCHEDULED } }
                .distinctUntilChanged()
                .collectLatest { waiting ->
                    while (true) {
                        runCatching { holdReservedCoins() }
                        if (!waiting && reservedOutpoints.isEmpty()) break
                        kotlinx.coroutines.delay(HOLD_REFRESH_MS)
                    }
                }
        }
    }

    /** [reservedOutpoints] held out of the wallet engine's coin picks for the next 10 minutes. */
    private fun holdReservedCoins() {
        val outpoints = reservedOutpoints.mapNotNull { key ->
            val txId = key.substringBeforeLast(':', "")
            val index = key.substringAfterLast(':', "").toIntOrNull()
            if (txId.isEmpty() || index == null) null else Outpoint(transactionId = txId, index = index)
        }
        if (outpoints.isNotEmpty()) walletEngine.reserveSpentOutpoints(outpoints)
    }

    private fun walletAddressOrNull(): String? =
        try { walletManager.getAddress() } catch (_: Exception) { null }

    /** Loads the active wallet's entries; call before reading and on account switches. */
    @Synchronized
    fun reloadIfNeeded() {
        val wallet = walletAddressOrNull()
        if (wallet == null) {
            _entries.value = emptyList()
            unreadableEntries = emptyList()
            unreadableReserved = emptySet()
            loadedWallet = null
            publishReserved()
            return
        }
        if (loadedWallet == wallet) return
        loadedWallet = wallet
        // One entry at a time: an entry this build can't read is kept and written back, and its coins stay reserved;
        // a saved text that isn't a list is set aside, never written over (iOS 1c54aa68 `SavedList`, audit 2026-12-10-4 M1).
        val saved = readSaved(wallet)
        _entries.value = saved.items
        unreadableEntries = saved.unreadable
        unreadableReserved = reservedOutpoints(inUnreadable = saved.unreadable)
        publishReserved()
        // Posts off (owner, 2026-12-01): an account signed in with Posts off has its scheduled
        // posts cancelled and deleted too (iOS 5d9bb760).
        if (!sendsScheduled && _entries.value.isNotEmpty()) {
            purgeScope.launch { runCatching { purgeForPostsOff() } }
        } else if (!com.kachat.app.services.AccountKind.isWhole && _entries.value.any { it.status == KaPostScheduledEntry.STATUS_SCHEDULED }) {
            // nothing on a wallet-only or chat-only account's screens sends them, so the store does (iOS 953af3a1, audit 2026-12-21 M5)
            purgeScope.launch { runCatching { sendDueLocally() } }
        }
    }

    /** Whether scheduled posts go out: with Posts on, and on a wallet-only or chat-only account, which has no Posts but whose
     *  words' scheduled posts still go out (iOS 953af3a1, audit 2026-12-21 M5: they stayed held, their coins reserved, for good). */
    private val sendsScheduled: Boolean
        get() = com.kachat.app.ui.KaPostsFeature.isEnabled || !com.kachat.app.services.AccountKind.isWhole

    private fun read(wallet: String): List<KaPostScheduledEntry> = readEntries(prefs, wallet)

    private fun readSaved(wallet: String): com.kachat.app.util.SavedJsonList.Read<KaPostScheduledEntry> = readSavedEntries(prefs, wallet)

    /** Saved entries of the loaded wallet this build couldn't read, written back unchanged (iOS 1c54aa68, audit 2026-12-10-4 M1). */
    @Volatile private var unreadableEntries: List<com.google.gson.JsonElement> = emptyList()
    /** The coins those entries hold, kept out of other spends while they read as scheduled. */
    @Volatile private var unreadableReserved: Set<String> = emptySet()

    /** Writes [entries] as the loaded wallet's - the wallet they were read for, not whichever
     *  one is active by now (an account switch lands in [reloadIfNeeded] a moment later). */
    @Synchronized
    private fun persist(entries: List<KaPostScheduledEntry>) {
        val wallet = loadedWallet ?: return
        // A settled post (sent, failed or cancelled) keeps no signed transaction (iOS 47463893, audit 2026-12-17-2).
        val sorted = entries.sortedBy { it.notBeforeMs }.map {
            if (it.status != KaPostScheduledEntry.STATUS_SCHEDULED && it.transaction != null) it.copy(transaction = null) else it
        }
        _entries.value = sorted
        // what this build can't read is written back as it was (audit 2026-12-10-4 M1)
        prefs.edit().putString(key(wallet), com.kachat.app.util.SavedJsonList.keeping(gson.toJson(sorted), unreadableEntries)).apply()
        publishReserved()
    }

    private fun publishReserved() {
        reservedOutpoints = _entries.value
            .filter { it.status == KaPostScheduledEntry.STATUS_SCHEDULED }
            .flatMap { it.spentOutpoints }
            .toSet() + unreadableReserved
        runCatching { holdReservedCoins() }
    }

    // MARK: - Scheduling

    /**
     * Records a signed post for [notBeforeMs], hands it to the indexer, and - when the indexer
     * cannot be reached - keeps it here for this phone to submit once the time has passed.
     * [previousIds]: an edit's earlier versions ([KaPostScheduledEntry.previousIds]). Null, and
     * nothing recorded, while Posts is off: nothing is scheduled then (iOS 5d9bb760, audit
     * 2026-12-01 L13).
     */
    suspend fun add(
        scheduled: KaPostsService.ScheduledTransaction,
        text: String,
        notBeforeMs: Long,
        previousIds: List<String>? = null,
    ): KaPostScheduledEntry? {
        if (!com.kachat.app.ui.KaPostsFeature.isEnabled) return null
        reloadIfNeeded()
        val wallet = loadedWallet
        var entry = KaPostScheduledEntry(
            txId = scheduled.txId,
            text = text,
            notBeforeMs = notBeforeMs,
            createdAtMs = System.currentTimeMillis(),
            spentOutpoints = scheduled.spentOutpoints,
            transaction = scheduled.transaction,
            previousIds = previousIds?.takeIf { it.isNotEmpty() },
        )
        persist(_entries.value.filterNot { it.txId == entry.txId } + entry)
        inFlight.add(entry.txId)
        try {
            kaPostsService.get().scheduleOnServer(entry.txId, scheduled.transaction, notBeforeMs)
            entry = entry.copy(onServer = true)
            // Posts turned off while the indexer was asked: the purge may have missed this one on
            // the indexer, so its cancel is owed too (audit 2026-12-01 L13).
            if (!com.kachat.app.ui.KaPostsFeature.isEnabled) {
                rememberCancel(entry.txId, wallet)
                purgeScope.launch { runCatching { flushPendingCancels() } }
                return entry
            }
            update(entry, wallet)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Scheduling on the indexer failed, keeping it on the phone", e)
            if (com.kachat.app.ui.KaPostsFeature.isEnabled) reminder.schedule(entry)
        } finally {
            inFlight.remove(entry.txId)
        }
        return entry
    }

    /**
     * Replaces [entry] in [wallet]'s list - the wallet it was read from, captured before the
     * network call. An account switch during that call must not write it into the wallet now
     * loaded; it goes to its own wallet's key instead. An entry that is gone by now (cancelled,
     * or its account deleted) stays gone.
     */
    @Synchronized
    private fun update(entry: KaPostScheduledEntry, wallet: String? = loadedWallet) {
        if (wallet == null) return
        if (wallet != loadedWallet) {
            val saved = readSaved(wallet)
            val stored = saved.items
            if (saved.notAList || stored.none { it.txId == entry.txId }) return
            val sorted = (stored.filterNot { it.txId == entry.txId } + entry).sortedBy { it.notBeforeMs }
            prefs.edit().putString(key(wallet), com.kachat.app.util.SavedJsonList.keeping(gson.toJson(sorted), saved.unreadable)).apply()
            return
        }
        if (_entries.value.none { it.txId == entry.txId }) return
        val without = _entries.value.filterNot { it.txId == entry.txId }
        persist(without + entry)
    }

    /** Cancels a post that has not gone out: told to the indexer if it holds it, then dropped
     *  here and its coins released. Returns what to tell the person when it couldn't be, with
     *  the post still scheduled: an indexer that didn't answer will still send it (iOS ee5ec98). */
    @androidx.annotation.StringRes
    suspend fun cancel(entry: KaPostScheduledEntry): Int? {
        // Its edit is being saved (iOS 5d9bb760, audit 2026-12-01 M5).
        if (entry.txId in _editing.value) return com.kachat.app.R.string.posts_changes_being_saved
        if (!inFlight.add(entry.txId)) return com.kachat.app.R.string.kaposts_scheduled_on_its_way
        try {
            // The account the post belongs to, whatever is loaded once the indexer answers: after
            // a switch during the call, the post was dropped from the other account's list and
            // stayed scheduled in its own, where this phone then sent it (audit 2026-11-27 D4).
            val wallet = loadedWallet
            // The indexer's cancel is signed by the account signed in, so it must still be the
            // one these entries were loaded for (iOS audit 2026-11-29 `stillLoaded`).
            if (!stillLoaded(wallet)) return com.kachat.app.R.string.kp5_account_changed_not_sent
            val current = _entries.value.firstOrNull { it.txId == entry.txId } ?: entry
            if (current.status == KaPostScheduledEntry.STATUS_SCHEDULED) {
                var failure: Exception? = null
                try {
                    kaPostsService.get().cancelScheduledOnServer(entry.txId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: KaPostsApiException) {
                    // The indexer said it holds no such scheduled post. For one it held, that may
                    // mean it just sent it: the node is asked, as an edit's cancel does (iOS
                    // 47463893, audit 2026-12-17-2 M6). Any other answer (rate limit, bad
                    // signature, a 5xx with a body) leaves it able to send the post, so it is
                    // handled as below (iOS b78fdb0 `isNotFound`).
                    if (!e.isNotFound) {
                        failure = e
                    } else if (current.onServer && wallet != null) {
                        when (hasGoneOut(current, wallet)) {
                            true -> {
                                if (stillLoaded(wallet)) {
                                    _entries.value.firstOrNull { it.txId == entry.txId }
                                        ?.takeIf { it.status == KaPostScheduledEntry.STATUS_SCHEDULED }
                                        ?.let { found ->
                                            holdAfterServerSubmit(found.spentOutpoints)
                                            update(found.copy(status = KaPostScheduledEntry.STATUS_SUBMITTED, submittedAtMs = System.currentTimeMillis()), wallet)
                                        }
                                    reminder.cancel(entry.txId)
                                }
                                return com.kachat.app.R.string.posts56_already_gone_out_cancel
                            }
                            false -> Unit
                            null -> return com.kachat.app.R.string.posts_couldnt_check_gone_out
                        }
                    }
                } catch (e: Exception) {
                    failure = e
                }
                if (failure != null) {
                    Log.w(TAG, "Cancelling a scheduled post failed", failure)
                    if (current.onServer) {
                        // The cancel may have landed with only its answer lost: asked once, and
                        // carried on when the indexer lists it cancelled (iOS 46bde0ad, audit
                        // 2026-12-01-2 M5). Only an edit's lost cancel is rescheduled.
                        if (isCancelledOnServer(entry.txId, wallet) != true) {
                            return com.kachat.app.R.string.kaposts_scheduled_cancel_unreachable
                        }
                    } else {
                        // Kept only here, but the indexer may have it anyway: a schedule whose
                        // answer was lost reached it all the same. Cancelled here now, and told to
                        // the indexer whenever it can be reached again, before the post's time if
                        // possible (iOS 369794e).
                        rememberCancel(entry.txId, wallet)
                    }
                }
            }
            forgetLostCancel(entry.txId, wallet)
            removeEntry(entry.txId, wallet)
            reminder.cancel(entry.txId)
            return null
        } finally {
            inFlight.remove(entry.txId)
        }
    }

    // MARK: - Cancels still owed to the indexer (iOS 369794e)

    private fun pendingCancelsKey(wallet: String? = loadedWallet): String? = wallet?.let { pendingCancelsKeyFor(it) }

    /** True while [wallet] is both the one loaded here and the one signed in: the indexer's
     *  cancel is signed by the account signed in (iOS `stillLoaded`). */
    private fun stillLoaded(wallet: String?): Boolean =
        wallet != null && wallet == loadedWallet && walletAddressOrNull() == wallet

    /** Drops [txId] from [wallet]'s list: the wallet it was read from, as [update] does. One that
     *  is gone from there by now (Delete Account) writes nothing. */
    @Synchronized
    private fun removeEntry(txId: String, wallet: String?) {
        if (wallet == null) return
        if (wallet != loadedWallet) {
            val saved = readSaved(wallet)
            val stored = saved.items
            if (saved.notAList || stored.none { it.txId == txId }) return
            // unreadable entries are written back as they were (audit 2026-12-10-4 M1)
            prefs.edit().putString(key(wallet), com.kachat.app.util.SavedJsonList.keeping(gson.toJson(entriesWithout(stored, txId)), saved.unreadable)).apply()
            return
        }
        persist(entriesWithout(_entries.value, txId))
    }

    /** Filed under [wallet]'s key, the account the post belongs to (audit 2026-11-27 D4). */
    @Synchronized
    private fun rememberCancel(txId: String, wallet: String?) {
        val key = pendingCancelsKey(wallet) ?: return
        val ids = prefs.getStringSet(key, null)?.toMutableSet() ?: mutableSetOf()
        if (ids.add(txId)) prefs.edit().putStringSet(key, ids).apply()
    }

    private fun isPendingCancel(txId: String, wallet: String): Boolean =
        prefs.getStringSet(pendingCancelsKeyFor(wallet), null)?.contains(txId) == true

    /** Tells the indexer about cancels it missed. An id leaves the list once the indexer has
     *  cancelled it or said it doesn't hold it; any other answer keeps it for next time (iOS
     *  b78fdb0). */
    private suspend fun flushPendingCancels() {
        val wallet = loadedWallet
        val key = pendingCancelsKey(wallet) ?: return
        val ids = prefs.getStringSet(key, null)?.toSet().orEmpty()
        if (ids.isEmpty()) return
        val answered = mutableSetOf<String>()
        for (id in ids) {
            // The cancel is signed by the account signed in: after a switch, the rest wait for
            // their own account to come back, rather than being refused on every run (iOS).
            if (!stillLoaded(wallet)) break
            try {
                kaPostsService.get().cancelScheduledOnServer(id)
                answered += id
            } catch (e: CancellationException) {
                throw e
            } catch (e: KaPostsApiException) {
                // Answered that it doesn't hold it; any other answer keeps it for next time.
                if (e.isNotFound) answered += id
            } catch (_: Exception) {
                // kept for next time
            }
        }
        dropAnsweredCancels(key, answered)
    }

    /** Read again before writing: a cancel recorded during the waits stays owed (iOS 46bde0ad,
     *  audit 2026-12-01-2 L11). Not written back when Delete Account removed the list meanwhile. */
    @Synchronized
    private fun dropAnsweredCancels(key: String, answered: Set<String>) {
        if (answered.isEmpty()) return
        val current = prefs.getStringSet(key, null) ?: return
        prefs.edit().putStringSet(key, current - answered).apply()
    }

    // MARK: - Cancels whose answer was lost (iOS 46bde0ad, audit 2026-12-01-2 M5)

    /** Posts the indexer held whose edit's cancel got no answer, while the person was told
     *  they're still scheduled. If the indexer turns out to have cancelled one after all,
     *  [pullServerOutcomes] signs it again and reschedules it: it's meant to go out. */
    private fun lostCancels(wallet: String?): Set<String> =
        wallet?.let { prefs.getStringSet(lostCancelsKeyFor(it), null)?.toSet() }.orEmpty()

    @Synchronized
    private fun rememberLostCancel(txId: String, wallet: String?) {
        val key = wallet?.let { lostCancelsKeyFor(it) } ?: return
        val ids = prefs.getStringSet(key, null)?.toMutableSet() ?: mutableSetOf()
        if (ids.add(txId)) prefs.edit().putStringSet(key, ids).apply()
    }

    @Synchronized
    private fun forgetLostCancel(txId: String, wallet: String?) {
        val key = wallet?.let { lostCancelsKeyFor(it) } ?: return
        val ids = prefs.getStringSet(key, null) ?: return
        if (txId !in ids) return
        prefs.edit().putStringSet(key, ids - txId).apply()
    }

    /** Whether the indexer lists [txId] as cancelled: true or false from its answer, null when it
     *  couldn't be asked as [wallet]. */
    private suspend fun isCancelledOnServer(txId: String, wallet: String?): Boolean? {
        if (!stillLoaded(wallet)) return null
        val remote = try {
            kaPostsService.get().fetchScheduledPosts()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (!stillLoaded(wallet)) return null
        return remote.firstOrNull { it.txId == txId }?.status == KaPostScheduledEntry.STATUS_CANCELLED
    }

    /**
     * Signs a post the indexer cancelled after a lost answer again, on the same coins with an id
     * no version had, and schedules it as it was: the person was told it's still going out (iOS
     * 46bde0ad `rescheduleAfterLostCancel`, audit 2026-12-01-2 M5).
     */
    private suspend fun rescheduleAfterLostCancel(txId: String, wallet: String) {
        if (!com.kachat.app.ui.KaPostsFeature.isEnabled || !stillLoaded(wallet)) return
        val entry = _entries.value.firstOrNull { it.txId == txId } ?: return
        if (entry.status != KaPostScheduledEntry.STATUS_SCHEDULED || txId in _editing.value) return
        if (!inFlight.add(txId)) return
        try {
            val mentions = mentionResolver?.invoke(entry.text).orEmpty()
            val built = kaPostsService.get().buildScheduledPost(
                entry.text, mentions, expectedOwner = wallet,
                reusing = entry.spentOutpoints, avoidingIds = entry.allIds,
            )
            if (!com.kachat.app.ui.KaPostsFeature.isEnabled || !stillLoaded(wallet)) return
            if (_entries.value.none { it.txId == txId && it.status == KaPostScheduledEntry.STATUS_SCHEDULED }) return
            removeEntry(txId, wallet)
            forgetLostCancel(txId, wallet)
            reminder.cancel(txId)
            Log.i(TAG, "Rescheduling a post the indexer cancelled after a lost answer: ${txId.take(12)}")
            if (add(built, entry.text, entry.notBeforeMs, previousIds = entry.previousIds.orEmpty() + entry.txId) == null) {
                // Posts went off meanwhile: the words go to Drafts, as the purge's do.
                saveToDrafts(wallet, entry.text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: KaPostScheduledAlreadySentException) {
            // A version is in a mempool or on chain: nothing to reschedule.
            if (!stillLoaded(wallet)) return
            _entries.value.firstOrNull { it.txId == txId }?.let { found ->
                update(found.copy(
                    status = KaPostScheduledEntry.STATUS_CANCELLED,
                    error = appContext.getString(com.kachat.app.R.string.posts46_cancelled_on_server),
                ), wallet)
            }
            forgetLostCancel(txId, wallet)
        } catch (e: Exception) {
            // Tried again on the next look at the indexer.
            Log.w(TAG, "Rescheduling after a lost cancel failed", e)
        } finally {
            inFlight.remove(txId)
        }
    }

    /** [text] as a new draft of [wallet] (iOS `KaPostsDraftStore.saveRescued`). */
    private fun saveToDrafts(wallet: String, text: String) {
        if (text.isBlank()) return
        com.kachat.app.ui.screens.KaPostDraftStore.save(appContext, wallet, null, text, emptyList())
    }

    /** Forgets a submitted/failed row - nothing is reserved by it any more. */
    fun remove(entry: KaPostScheduledEntry) {
        // Not one being submitted or edited right now (iOS 5d9bb760, audit 2026-12-01 M5).
        if (entry.txId in inFlight || entry.txId in _editing.value) return
        persist(_entries.value.filterNot { it.txId == entry.txId })
    }

    // MARK: - Editing (owner 2026-12-01; iOS 5d9bb760, audit 2026-12-01 M5)

    /** Holds [txId] busy for a whole edit. False when it's being submitted, cancelled or edited. */
    @Synchronized
    fun beginEditing(txId: String): Boolean {
        if (txId in inFlight || txId in _editing.value) return false
        _editing.value = _editing.value + txId
        return true
    }

    @Synchronized
    fun endEditing(txId: String) {
        _editing.value = _editing.value - txId
    }

    /** The cancel step of an edit ([cancelForEdit]). */
    sealed class EditCancelOutcome {
        /** The original is cancelled and gone from the list: this is it, as it was. */
        data class Cancelled(val original: KaPostScheduledEntry) : EditCancelOutcome()
        /** Not cancelled, the original as it was (or already sent): what to tell the person. */
        data class Refused(@androidx.annotation.StringRes val message: Int) : EditCancelOutcome()
    }

    /**
     * The cancel step of an edit, for an id held with [beginEditing]. The original is read afresh
     * and the margin checked again right before the indexer is asked, since the new version took
     * a while to build. For an original the indexer held, NOT_FOUND may mean it just sent it: the
     * node is asked, and if any of its coins are gone (or it's in the mempool) the edit stops there.
     */
    suspend fun cancelForEdit(txId: String, marginMs: Long): EditCancelOutcome {
        val wallet = loadedWallet
        if (wallet == null || !stillLoaded(wallet)) return EditCancelOutcome.Refused(com.kachat.app.R.string.kp5_account_changed_not_sent)
        val current = _entries.value.firstOrNull { it.txId == txId }
            ?: return EditCancelOutcome.Refused(com.kachat.app.R.string.posts_changed_while_editing)
        if (current.status != KaPostScheduledEntry.STATUS_SCHEDULED) {
            return EditCancelOutcome.Refused(
                if (current.status == KaPostScheduledEntry.STATUS_SUBMITTED) com.kachat.app.R.string.posts_already_gone_out
                else com.kachat.app.R.string.posts_changed_while_editing
            )
        }
        // On the indexer's clock when it runs ahead of the phone's (iOS 46bde0ad, audit 2026-12-01-2 L15).
        if (current.notBeforeMs - KaPostsIndexerClock.now() <= marginMs) {
            return EditCancelOutcome.Refused(com.kachat.app.R.string.posts_about_to_go_out)
        }
        if (isPendingCancel(txId, wallet)) return EditCancelOutcome.Refused(com.kachat.app.R.string.posts_changed_while_editing)
        if (!inFlight.add(txId)) return EditCancelOutcome.Refused(com.kachat.app.R.string.kaposts_scheduled_on_its_way)
        try {
            try {
                kaPostsService.get().cancelScheduledOnServer(txId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: KaPostsApiException) {
                if (e.isNotFound) {
                    if (current.onServer) {
                        // The indexer held it and now doesn't: maybe it just sent it.
                        when (hasGoneOut(current, wallet)) {
                            true -> {
                                if (stillLoaded(wallet)) {
                                    _entries.value.firstOrNull { it.txId == txId }
                                        ?.takeIf { it.status == KaPostScheduledEntry.STATUS_SCHEDULED }
                                        ?.let { found ->
                                            holdAfterServerSubmit(found.spentOutpoints)
                                            update(found.copy(status = KaPostScheduledEntry.STATUS_SUBMITTED, submittedAtMs = System.currentTimeMillis()), wallet)
                                        }
                                }
                                return EditCancelOutcome.Refused(com.kachat.app.R.string.posts_already_gone_out)
                            }
                            false -> Unit
                            null -> return EditCancelOutcome.Refused(com.kachat.app.R.string.posts_couldnt_check_gone_out)
                        }
                    }
                } else {
                    Log.w(TAG, "Cancelling a scheduled post for an edit failed", e)
                    editCancelFailed(txId, current, wallet)?.let { return it }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Cancelling a scheduled post for an edit failed", e)
                editCancelFailed(txId, current, wallet)?.let { return it }
            }
            forgetLostCancel(txId, wallet)
            removeEntry(txId, wallet)
            reminder.cancel(txId)
            return EditCancelOutcome.Cancelled(current)
        } finally {
            inFlight.remove(txId)
        }
    }

    /**
     * An edit's cancel got no answer other than NOT_FOUND. For an original the indexer held, the
     * cancel may have landed with only its answer lost: the indexer is asked once, and the edit
     * carries on (null) when it lists the original cancelled. Otherwise the original stays, and if
     * the indexer did cancel it, [pullServerOutcomes] reschedules it (iOS 46bde0ad, audit
     * 2026-12-01-2 M5). One only here is told again later, as [cancel] does: the new version
     * spends the same coins, so only one can go out.
     */
    private suspend fun editCancelFailed(txId: String, current: KaPostScheduledEntry, wallet: String): EditCancelOutcome? {
        if (current.onServer) {
            if (isCancelledOnServer(txId, wallet) != true) {
                rememberLostCancel(txId, wallet)
                return EditCancelOutcome.Refused(com.kachat.app.R.string.kaposts_scheduled_cancel_unreachable)
            }
        } else {
            rememberCancel(txId, wallet)
        }
        return null
    }

    /**
     * Whether [entry]'s transaction (this version or an earlier one: they spend the same coins)
     * has left: in a node's mempool, or on chain. False only when every coin it spends is still on
     * the address. Null when that can't be settled: the node couldn't be asked, or a coin is
     * missing but no version is found in the mempool or on chain. A coin missing from one read
     * alone (a lagging node) used to count as gone out, so the edit was refused, the post marked
     * submitted, and it never posted (iOS 46bde0ad, audit 2026-12-01-3 P4).
     */
    private suspend fun hasGoneOut(entry: KaPostScheduledEntry, address: String): Boolean? {
        val ids = entry.allIds
        for (id in ids) if (inAnyMempool(id)) return true
        val listed = try {
            nodePoolManager.getUtxosByAddressesFromNode(listOf(address))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (coinsStillUnspent(entry.spentOutpoints, listed)) return false
        // A coin is missing: only a version seen in the mempool or on chain says it went out.
        for (id in ids) {
            if (inAnyMempool(id)) return true
            val onChain = try {
                chainReader.fetch(id) != null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (onChain) return true
        }
        return null
    }

    private suspend fun inAnyMempool(txId: String): Boolean = try {
        nodePoolManager.isInMempool(txId)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    // MARK: - Posts off (owner, 2026-12-01; iOS 5d9bb760, audit 2026-12-01 L13)

    /**
     * Posts turned off: every scheduled post of the loaded account is cancelled and deleted. Each
     * still scheduled becomes an owed cancel and the list is emptied at once, so this phone never
     * sends one; its coins and reminder go with it. The owed cancels then go to the indexer (the
     * one last call); any that fail stay owed, and owed cancels are the only Posts indexer calls
     * made while Posts is off ([sendDueLocally], [refreshFromServer]).
     */
    suspend fun purgeForPostsOff() {
        // a wallet-only account has no Posts, but what its words scheduled as a social one still goes out (iOS 5.6)
        if (!com.kachat.app.services.AccountKind.isWhole) return
        val wallet = loadedWallet ?: return
        if (!stillLoaded(wallet)) return
        val ids = synchronized(this) {
            val current = _entries.value
            if (current.isEmpty()) return@synchronized emptyList<String>()
            current.filter { it.status == KaPostScheduledEntry.STATUS_SCHEDULED }
                .forEach {
                    rememberCancel(it.txId, wallet)
                    // The words are kept in the account's Drafts (iOS 46bde0ad, audit 2026-12-01-2
                    // M6, D4: an edit's new version still being scheduled is in the list too).
                    saveToDrafts(wallet, it.text)
                }
            prefs.edit().remove(lostCancelsKeyFor(wallet)).apply()
            persist(emptyList())
            current.map { it.txId }
        }
        ids.forEach { reminder.cancel(it) }
        flushPendingCancels()
    }

    /**
     * Submits, from this phone, every post whose time has come and that the indexer isn't going
     * to send, and tries the indexer again for the ones still in the future. Called when the app
     * comes to the front, and from the background (the reminder's job, [SyncWorker]).
     *
     * [runningReminderTxId] is the post whose reminder job is making this call: cancelling that
     * job's unique work would cancel this very run, so its reminder is left to finish by itself.
     */
    suspend fun sendDueLocally(runningReminderTxId: String? = null) = sendDueMutex.withLock {
        // nothing goes out for an account behind the sign-in screen
        if (walletManager.isLoggedOut) return@withLock
        reloadIfNeeded()
        // Posts off: nothing is sent or scheduled, only owed cancels told (iOS 5d9bb760, audit
        // 2026-12-01 L13).
        if (!sendsScheduled) {
            purgeForPostsOff()
            return@withLock
        }
        flushPendingCancels()
        // What the indexer did with posts past their time comes first; with no answer from it,
        // the phone sends them (iOS ee5ec98).
        val now = System.currentTimeMillis()
        // Also while an edit's cancel got no answer: if the indexer did cancel it, it's
        // rescheduled before its time (iOS 46bde0ad, audit 2026-12-01-2 M5).
        val lost = lostCancels(loadedWallet)
        if (_entries.value.any { it.onServer && it.status == KaPostScheduledEntry.STATUS_SCHEDULED && (it.notBeforeMs <= now || it.txId in lost) }) {
            pullServerOutcomes()
        }
        submitDue(runningReminderTxId)
    }

    /** Runs under [sendDueMutex]. */
    private suspend fun submitDue(runningReminderTxId: String?) {
        // The wallet these entries belong to: every outcome is written back to it, even if the
        // account changes while a submission is out.
        val wallet = loadedWallet ?: return
        val now = System.currentTimeMillis()
        // Each entry read fresh: a run that waited on the lock must not submit what the run
        // before it already sent.
        for (snapshot in _entries.value) {
            // A cancelled run stops between posts; the next run sends the rest.
            currentCoroutineContext().ensureActive()
            val entry = (if (wallet == loadedWallet) _entries.value else read(wallet))
                .firstOrNull { it.txId == snapshot.txId } ?: continue
            if (entry.status != KaPostScheduledEntry.STATUS_SCHEDULED) continue
            // Its edit is being saved (iOS 5d9bb760, audit 2026-12-01 M5).
            if (entry.txId in _editing.value) continue
            // Turned off during an earlier turn's wait: nothing more goes out (audit L13).
            if (!sendsScheduled) return
            // Cancelled by the person, with the indexer not told yet: never sent from here (iOS
            // audit 2026-11-29). Read each turn, since a cancel can land during a wait.
            if (isPendingCancel(entry.txId, wallet)) continue
            // The indexer's to send until it has had its tick. After that an indexer that's
            // down would strand the post, so the phone sends the same signed transaction.
            if (entry.onServer && entry.notBeforeMs + INDEXER_GRACE_MS > now) continue
            // A scheduled post always has its signed transaction (it's dropped only once settled).
            val signed = entry.transaction ?: continue
            if (!inFlight.add(entry.txId)) continue
            try {
                if (entry.notBeforeMs <= now) {
                    submitNow(entry, wallet, runningReminderTxId)
                } else {
                    // Still in the future and still only here: offer it to the indexer again.
                    try {
                        kaPostsService.get().scheduleOnServer(entry.txId, signed, entry.notBeforeMs)
                        update(entry.copy(onServer = true), wallet)
                        // The indexer sends it now; no reminder to open the app.
                        if (entry.txId != runningReminderTxId) reminder.cancel(entry.txId)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Still unreachable; this phone remains the fallback.
                    }
                }
            } finally {
                inFlight.remove(entry.txId)
            }
        }
    }

    /**
     * A submission that started always records how it ended: cancelled halfway, the post would
     * stay "scheduled" with its coins held, or - caught as a failure - be marked failed with its
     * coins released after it had already reached the node.
     */
    private suspend fun submitNow(entry: KaPostScheduledEntry, wallet: String, runningReminderTxId: String?) {
        withContext(NonCancellable) {
            try {
                val txId = kaPostsService.get().submitScheduledLocally(entry.transaction ?: return@withContext)
                Log.i(TAG, "Scheduled post submitted from the phone: ${txId.take(12)}")
                update(entry.copy(status = KaPostScheduledEntry.STATUS_SUBMITTED, submittedAtMs = System.currentTimeMillis()), wallet)
            } catch (e: CancellationException) {
                // Not a failure (a timeout inside the submission): it stays scheduled,
                // coins held, for the next run.
                throw e
            } catch (e: Exception) {
                if (!KaPostSubmitErrors.isNodeVerdict(e)) {
                    // Offline, still connecting, or no answer: it stays scheduled, its coins held,
                    // and goes again next time. The same signed transaction can't pay twice.
                    Log.w(TAG, "Scheduled post not sent yet", e)
                    return@withContext
                }
                // Rejected because it is already on chain (the indexer sent it after all, and its
                // answer never reached the phone): that's a post that went out (iOS 369794e).
                // Just sent, it's in a mempool or a coin of its is gone before the chain can show it (iOS 38e3570e, audit
                // 2026-12-28: marked Failed): not known yet, so it's looked at again, for an hour.
                var goneOut = hasGoneOut(entry, wallet)
                if (goneOut != true && chainReader.fetch(entry.txId) != null) goneOut = true
                if (looksAgain(goneOut, entry.notBeforeMs, System.currentTimeMillis())) {
                    Log.i(TAG, "Scheduled post rejected, not settled yet: looked at again")
                    return@withContext
                }
                if (goneOut == true) {
                    update(entry.copy(status = KaPostScheduledEntry.STATUS_SUBMITTED, submittedAtMs = System.currentTimeMillis()), wallet)
                } else {
                    Log.w(TAG, "Scheduled post rejected", e)
                    // The node's own words ("rpc error: code = ...") mean nothing to the reader;
                    // the post's row says it failed in the app's language (audit L5).
                    update(entry.copy(status = KaPostScheduledEntry.STATUS_FAILED, error = appContext.getString(com.kachat.app.R.string.failed_to_send)), wallet)
                }
            }
            // Sent or rejected, it no longer waits on the phone (iOS KaPostsScheduledStore.swift).
            if (entry.txId != runningReminderTxId) reminder.cancel(entry.txId)
        }
    }

    /** One pass at a time: two at once (opening the list from the menu ran it twice) could
     *  submit an entry twice, or mark a just-submitted one failed. */
    private val sendDueMutex = kotlinx.coroutines.sync.Mutex()

    /** The indexer's view of this wallet's scheduled posts, then whatever is left for the phone. */
    suspend fun refreshFromServer(): Unit = sendDueMutex.withLock {
        reloadIfNeeded()
        if (!sendsScheduled) {
            purgeForPostsOff()
            return@withLock
        }
        flushPendingCancels()
        pullServerOutcomes()
        if (!walletManager.isLoggedOut) submitDue(null)
    }

    /**
     * Submitted and failed outcomes land here. A post past its time that the indexer no longer
     * knows turns local, so [submitDue] settles it: on chain, or rejected and its coins freed.
     */
    private suspend fun pullServerOutcomes() {
        // Only posts the server holds have anything to learn from it (iOS e5a9b11); none with
        // Posts off (iOS 5d9bb760, audit 2026-12-01 L13).
        if (!sendsScheduled || _entries.value.none { it.onServer }) return
        val wallet = loadedWallet
        val remote = try {
            kaPostsService.get().fetchScheduledPosts()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        // An account switch during the fetch: this answer is the old wallet's.
        if (wallet != loadedWallet) return
        val byId = remote.associateBy { it.txId }
        val now = System.currentTimeMillis()
        var changed = false
        val lost = lostCancels(wallet)
        val owed = wallet?.let { prefs.getStringSet(pendingCancelsKeyFor(it), null)?.toSet() }.orEmpty()
        val toReschedule = mutableListOf<String>()
        val editingNow = _editing.value
        val updated = _entries.value.map { entry ->
            if (!entry.onServer || entry.txId in inFlight || entry.txId in editingNow) return@map entry
            val server = byId[entry.txId]
            if (server == null) {
                if (entry.status == KaPostScheduledEntry.STATUS_SCHEDULED && entry.notBeforeMs <= now) {
                    changed = true
                    return@map entry.copy(onServer = false)
                }
                return@map entry
            }
            val status = server.status?.takeIf { it in KNOWN_STATUSES } ?: entry.status
            // Cancelled on the indexer while this phone still holds it as scheduled (iOS
            // 46bde0ad, audit 2026-12-01-2 M5). After an edit's cancel whose answer was lost, the
            // person was told it's still scheduled: it's signed again and rescheduled. Any other
            // (another device holding the same words, say) is marked, and the row says so.
            when (serverCancelOutcome(status, entry.status, entry.txId in owed, entry.txId in lost)) {
                ServerCancelOutcome.RESCHEDULE -> {
                    toReschedule += entry.txId
                    return@map entry
                }
                ServerCancelOutcome.MARK_CANCELLED -> {
                    changed = true
                    return@map entry.copy(
                        status = KaPostScheduledEntry.STATUS_CANCELLED,
                        error = appContext.getString(com.kachat.app.R.string.posts46_cancelled_on_server),
                    )
                }
                ServerCancelOutcome.NONE -> Unit
            }
            if (status == entry.status && server.error == entry.error) return@map entry
            // Sent by the indexer: this store stops holding its coins now, but the node lists them
            // until the spend is in a block, so they stay held a while longer (iOS 369794e
            // `reserveOutpointKeys`).
            if (status == KaPostScheduledEntry.STATUS_SUBMITTED && entry.status == KaPostScheduledEntry.STATUS_SCHEDULED) {
                holdAfterServerSubmit(entry.spentOutpoints)
            }
            changed = true
            entry.copy(status = status, error = server.error, submittedAtMs = server.submittedAt ?: entry.submittedAtMs)
        }
        if (changed) persist(updated)
        if (wallet != null) {
            for (id in toReschedule) {
                if (!stillLoaded(wallet)) return
                rescheduleAfterLostCancel(id, wallet)
            }
        }
    }

    /** What a scheduled post's indexer status says to do here ([serverCancelOutcome]). */
    internal enum class ServerCancelOutcome { NONE, RESCHEDULE, MARK_CANCELLED }

    /** Drops [wallet]'s list from memory when it is the loaded one (its account was deleted). */
    @Synchronized
    private fun forget(wallet: String) {
        if (loadedWallet != wallet) return
        _entries.value = emptyList()
        unreadableEntries = emptyList()
        unreadableReserved = emptySet()
        publishReserved()
    }

    companion object {
        private const val TAG = "KaPostsScheduled"
        /** How often the scheduled coins are held again: well inside the 10-minute hold. */
        private const val HOLD_REFRESH_MS = 4 * 60 * 1000L
        private const val PREFS_NAME = "kaposts_scheduled"
        /** How long past its time a post is left to the indexer (it ticks once a minute, section
         *  5.10) before this phone sends it (iOS ee5ec98). */
        private const val INDEXER_GRACE_MS = 150_000L
        private val KNOWN_STATUSES = setOf(
            KaPostScheduledEntry.STATUS_SCHEDULED, KaPostScheduledEntry.STATUS_SUBMITTED,
            KaPostScheduledEntry.STATUS_FAILED, KaPostScheduledEntry.STATUS_CANCELLED,
        )
        private val gson = Gson()

        /** The store this process made, for [deleteAccount]'s in-memory half. */
        @Volatile
        private var instance: KaPostsScheduledStore? = null

        private const val KEY_PREFIX = "scheduled_"

        private fun key(wallet: String) = "$KEY_PREFIX${wallet.replace(":", "_")}"

        /** Whether a rejected post nothing is known about ([hasGoneOut] null) is looked at again rather than failed: for an
         *  hour from its time (iOS 38e3570e). Pure. */
        internal fun looksAgain(goneOut: Boolean?, notBeforeMs: Long, nowMs: Long): Boolean =
            goneOut == null && nowMs - notBeforeMs < 3_600_000L

        /** Whether every coin of [spentOutpoints] is still in [listed] (iOS 5d9bb760 `hasGoneOut`). */
        internal fun coinsStillUnspent(spentOutpoints: List<String>, listed: List<UtxoEntry>): Boolean {
            val unspent = listed.mapTo(HashSet()) { "${it.outpoint.transactionId}:${it.outpoint.index}" }
            return spentOutpoints.all { it in unspent }
        }

        /** [entries] without [txId], in time order, as they are stored. */
        internal fun entriesWithout(entries: List<KaPostScheduledEntry>, txId: String): List<KaPostScheduledEntry> =
            entries.filterNot { it.txId == txId }.sortedBy { it.notBeforeMs }

        /** The pending-cancels key of [wallet]'s list (audit 2026-11-27 D4: never another's). */
        internal fun pendingCancelsKeyFor(wallet: String): String = "${key(wallet)}_pending_cancels"

        /** The key of [wallet]'s edits whose cancel got no answer (iOS 46bde0ad `lostCancelsKey`). */
        internal fun lostCancelsKeyFor(wallet: String): String = "${key(wallet)}_lost_cancels"

        /**
         * A post this phone holds as [localStatus] that the indexer lists as [serverStatus] (iOS
         * 46bde0ad `pullServerOutcomes`, audit 2026-12-01-2 M5): cancelled there but scheduled
         * here, and no cancel of ours owed ([owed]), it's rescheduled when an edit's cancel lost
         * its answer ([lostCancel]), else marked cancelled.
         */
        internal fun serverCancelOutcome(serverStatus: String, localStatus: String, owed: Boolean, lostCancel: Boolean): ServerCancelOutcome {
            if (serverStatus != KaPostScheduledEntry.STATUS_CANCELLED || localStatus != KaPostScheduledEntry.STATUS_SCHEDULED || owed) {
                return ServerCancelOutcome.NONE
            }
            return if (lostCancel) ServerCancelOutcome.RESCHEDULE else ServerCancelOutcome.MARK_CANCELLED
        }

        private fun readEntries(prefs: android.content.SharedPreferences, wallet: String): List<KaPostScheduledEntry> =
            readSavedEntries(prefs, wallet).items

        /**
         * [wallet]'s list one entry at a time (iOS 1c54aa68 `SavedList.read`, audit 2026-12-10-4 M1): an entry this
         * build can't read is kept as it was, and a saved text that isn't a list is copied aside (once) and reads as
         * empty. Items in time order.
         */
        private fun readSavedEntries(prefs: android.content.SharedPreferences, wallet: String): com.kachat.app.util.SavedJsonList.Read<KaPostScheduledEntry> {
            val storeKey = key(wallet)
            val raw = runCatching { prefs.getString(storeKey, null) }.getOrNull()
            val read = parseEntries(raw)
            if (read.notAList) {
                val aside = com.kachat.app.util.SavedJsonList.asideKey(storeKey)
                if (!prefs.contains(aside)) prefs.edit().putString(aside, raw).apply()
                Log.w(TAG, "Saved scheduled posts unreadable: kept aside")
            } else if (read.unreadable.isNotEmpty()) {
                Log.w(TAG, "${read.unreadable.size} scheduled posts unreadable: kept as they were")
            }
            return com.kachat.app.util.SavedJsonList.Read(read.items.sortedBy { it.notBeforeMs }, read.unreadable, read.notAList)
        }

        /** The saved text entry by entry; an entry missing what every entry has is unreadable. Pure, for the tests. */
        internal fun parseEntries(raw: String?): com.kachat.app.util.SavedJsonList.Read<KaPostScheduledEntry> =
            com.kachat.app.util.SavedJsonList.read(raw) { element ->
                if (!element.isJsonObject) return@read null
                val entry = gson.fromJson(element, KaPostScheduledEntry::class.java) ?: return@read null
                // Gson leaves a missing field null whatever Kotlin says
                @Suppress("USELESS_CAST")
                if ((entry.txId as String?) == null || (entry.text as String?) == null || (entry.status as String?) == null ||
                    (entry.spentOutpoints as List<String>?) == null ||
                    // only a scheduled one needs its signed transaction (a settled one drops it, audit 2026-12-17-2)
                    (entry.status == KaPostScheduledEntry.STATUS_SCHEDULED && entry.transaction == null)
                ) null else entry
            }

        /**
         * "txid:index" of every coin an unreadable entry still holds: its `spentOutpoints` while its status is
         * scheduled (or missing), read from the raw JSON (iOS 1c54aa68 `reservedOutpoints(inUnreadable:)`).
         */
        internal fun reservedOutpoints(inUnreadable: List<com.google.gson.JsonElement>): Set<String> {
            val out = HashSet<String>()
            for (element in inUnreadable) {
                val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val status = obj.get("status")?.takeIf { it.isJsonPrimitive }?.asString
                if (status != null && status != KaPostScheduledEntry.STATUS_SCHEDULED) continue
                val outpoints = obj.get("spentOutpoints")?.takeIf { it.isJsonArray }?.asJsonArray ?: continue
                for (o in outpoints) if (o.isJsonPrimitive && o.asJsonPrimitive.isString) out += o.asString
            }
            return out
        }

        /**
         * The entry for [txId] in whichever account's stored list holds it, read straight from
         * disk: a reminder for another saved account's post still has to fire (iOS's local
         * notification does, whatever account is open). A deleted account's list is gone.
         */
        fun storedEntry(context: Context, txId: String): KaPostScheduledEntry? {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            for (storedKey in prefs.all.keys) {
                if (!storedKey.startsWith(KEY_PREFIX)) continue
                // entry by entry: one this build can't read doesn't hide the others (audit 2026-12-10-4 M1)
                val entries = try {
                    val raw = prefs.getString(storedKey, null) ?: continue
                    parseEntries(raw).items
                } catch (_: Exception) {
                    continue
                }
                entries.firstOrNull { it.txId == txId }?.let { return it }
            }
            return null
        }

        /**
         * Log Out: the leaving account's reminders still waiting come down (iOS 428a797b
         * `clearNotificationsForSignedOutAccount` removes every pending request but the .kachat
         * reminders). Its posts stay, and opening the app as it again sends what is due.
         */
        fun cancelReminders(context: Context, address: String) {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val reminder = KaPostsScheduledReminder(appContext)
            for (wallet in com.kachat.app.util.KaspaNetwork.accountAddressVariants(address)) {
                readEntries(prefs, wallet).forEach { reminder.cancel(it.txId) }
            }
        }

        /**
         * Delete Account: every scheduled post [address] holds on this phone, under each
         * network's form of the address, goes - its reminder taken down and its entry removed.
         */
        fun deleteAccount(context: Context, address: String) {
            val appContext = context.applicationContext
            val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val reminder = KaPostsScheduledReminder(appContext)
            for (wallet in com.kachat.app.util.KaspaNetwork.accountAddressVariants(address)) {
                readEntries(prefs, wallet).forEach { reminder.cancel(it.txId) }
                // and the copy set aside unreadable (iOS 1c54aa68, audit 2026-12-10-5 L3)
                prefs.edit().remove(key(wallet)).remove(com.kachat.app.util.SavedJsonList.asideKey(key(wallet)))
                    .remove(lostCancelsKeyFor(wallet)).apply()
                instance?.forget(wallet)
            }
        }

        @Volatile
        private var scheduledOutpoints: Set<String> = emptySet()

        /** Coins of posts the indexer just sent, by when the hold ends (epoch ms). */
        private val heldAfterSubmit = java.util.concurrent.ConcurrentHashMap<String, Long>()

        /** How long a post the indexer sent keeps its coins held: as long as the send queue holds
         *  any send's (iOS `reservedOutpointTTL`, 10 min). */
        private const val HOLD_AFTER_SUBMIT_MS = 10 * 60_000L

        private fun holdAfterServerSubmit(outpoints: List<String>) {
            val until = System.currentTimeMillis() + HOLD_AFTER_SUBMIT_MS
            outpoints.forEach { heldAfterSubmit[it] = until }
        }

        /**
         * The coins no other transaction may spend right now - every scheduled post's inputs, and
         * for a while those of a post the indexer just sent. Read by [KaspaWalletEngine] before it
         * selects inputs; written only here.
         */
        var reservedOutpoints: Set<String>
            get() {
                val now = System.currentTimeMillis()
                heldAfterSubmit.entries.removeIf { it.value <= now }
                val scheduled = scheduledOutpoints
                return if (heldAfterSubmit.isEmpty()) scheduled else scheduled + heldAfterSubmit.keys
            }
            private set(value) { scheduledOutpoints = value }

        /** Drops every coin a scheduled post is waiting to spend. */
        fun filterReserved(utxos: List<UtxoEntry>): List<UtxoEntry> {
            val reserved = reservedOutpoints
            if (reserved.isEmpty()) return utxos
            return utxos.filterNot { "${it.outpoint.transactionId}:${it.outpoint.index}" in reserved }
        }
    }
}
