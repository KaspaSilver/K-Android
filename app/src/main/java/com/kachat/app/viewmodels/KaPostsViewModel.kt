package com.kachat.app.viewmodels

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.redactedForLog
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.sync.withPermit
import com.kachat.app.R
import com.kachat.app.models.KaPostDraft
import com.kachat.app.models.findPostByRemoteIdIn
import com.kachat.app.models.findPostIn
import com.kachat.app.models.mutatePostIn
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.KPost
import com.kachat.app.services.KaPostsService
import com.kachat.app.services.PostTranslationService
import com.kachat.app.services.WalletManager
import com.kachat.app.services.ScheduledPostEdits
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/**
 * KaPosts state machine - the Android port of iOS KaPostsView's logic. Feeds come from the K
 * indexer (KaChat-marker-filtered); every action (post, reply, vote, quote, follow) is an
 * on-chain self-send transaction. Post/quote/like/dislike submits are held behind a 5-second
 * undo countdown; undo cancels before anything touches the network.
 */
@HiltViewModel
class KaPostsViewModel @Inject constructor(
    private val kaPostsService: KaPostsService,
    private val walletManager: WalletManager,
    private val chainReader: com.kachat.app.services.KaPostChainReader,
    private val chatRepository: ChatRepository,
    private val settings: AppSettingsRepository,
    private val translationService: PostTranslationService,
    private val unseenStore: com.kachat.app.services.KaPostsUnseenStore,
    /** The foreground ping poller: the Notifications screen tells it what has been seen. */
    private val notificationPoller: com.kachat.app.services.KaPostsNotificationPoller,
    /** Which posts were already probed for being thread roots, across launches. */
    private val threadProbeStore: com.kachat.app.services.KaPostsThreadProbeStore,
    /** Posts signed now and waiting for their time - see [com.kachat.app.services.KaPostsScheduledStore]. */
    private val scheduledStore: com.kachat.app.services.KaPostsScheduledStore,
    /** Every name service, .kachat first - @mentions resolve through it (iOS d0c5b09). */
    private val nameServices: com.kachat.app.services.NameServicesClient,
    /** KaPosts' bell beside Follow: whose new posts this account is notified about (iOS a6bd60a). */
    private val watchStore: com.kachat.app.services.KaPostsWatchStore,
    /** The words of posts not on chain yet (iOS ee5ec98): a kill can't lose them. */
    private val heldPosts: com.kachat.app.services.KaPostsHeldPostStore,
    private val indexerHealth: com.kachat.app.services.KaPostsIndexerHealth,
    private val liveChainFeed: com.kachat.app.services.KaPostsLiveChainFeed,
    /** The follow list the last full chain read gave, and follows waiting for a key (iOS 369794e). */
    private val followSync: com.kachat.app.services.KaPostsFollowSyncStore,
    /** Popular's background sweep pages on Feed only off a metered network (iOS b78fdb0). */
    private val meteredNetwork: com.kachat.app.services.MeteredNetwork,
    /** Bookmarks, per account and kept on the phone (iOS f954738 `KaPostsBookmarkStore`). */
    private val bookmarkStore: com.kachat.app.services.KaPostsBookmarkStore,
    /** Reposts made here, per account: the indexer doesn't say who reposted (iOS f954738). */
    private val repostStore: com.kachat.app.services.KaPostsRepostStore,
    /** kUSDT balances for the tip chooser (iOS f954738 `KaPostTipFlow`). */
    private val tokenWallet: com.kachat.app.services.tokens.TokenWallet,
    /** Tips go through the chat payment path (iOS 148a5331 `ChatService.sendPayment(tip:)`). */
    private val tipSender: com.kachat.app.services.KaPostTipSender,
    /** A self-follow checked on chain before an unfollow of it is paid for (audit L9). */
    private val chainPosts: com.kachat.app.services.KaPostsChainPosts,
    /** What a plain repost reposted, for a repost of a repost's card (iOS 01f71184). */
    private val repostOrigins: com.kachat.app.services.KaPostRepostOrigins,
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
) : ViewModel() {

    // MARK: - Repost of a repost (iOS 01f71184 `KaPostQuotedEmbed`)

    /** The original a plain repost card shows, when already found (no lookup). */
    fun cachedRepostOrigin(quoted: KaPostDraft.QuotedRef): KaPostDraft.QuotedRef? = repostOrigins.cached(quoted)

    /** Looks up the post a plain repost reposted (following reposts of reposts), or null. */
    suspend fun repostOrigin(quoted: KaPostDraft.QuotedRef): KaPostDraft.QuotedRef? = repostOrigins.original(quoted)

    // MARK: - Tips (iOS 148a5331: through `ChatService.sendPayment(tip:)`)

    /** Sends a tip as a chat payment to [address] ([com.kachat.app.services.KaPostTipSender]);
     *  [onResult] on the main thread. The send itself outlives this view model. */
    fun sendTip(
        address: String,
        amountSompi: Long,
        sourceSpendingIndex: Int?,
        tip: com.kachat.app.models.KaPostTip?,
        memo: String = "",
        extraFeeSompi: Long = 0L,
        manualUtxos: List<com.kachat.app.services.UtxoEntry>? = null,
        expectedFeeSompi: Long? = null,
        isInstant: Boolean = false,
        onResult: (com.kachat.app.services.KaPostTipSender.Outcome) -> Unit,
    ) {
        viewModelScope.launch {
            val outcome = try {
                tipSender.send(address, amountSompi, sourceSpendingIndex, tip, memo, extraFeeSompi, manualUtxos, expectedFeeSompi, isInstant)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Worded for the reader, as an instant tip's failure is (audit L6).
                com.kachat.app.services.KaPostTipSender.Outcome.Failed(
                    com.kachat.app.util.UserFacingError.message(e, appContext.getString(R.string.something_went_wrong))
                )
            }
            onResult(outcome)
        }
    }

    /** A kUSDT tip on a post: [onResult] true once [address] is checked to be the post's author,
     *  as a KAS tip is (audit 2026-11-27 B1); false shows the KAS path's refusal. */
    fun verifyTipAuthor(address: String, tip: com.kachat.app.models.KaPostTip, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = try {
                tipSender.verifyAuthor(address, tip)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (!ok) _actionError.value = tipSender.authorMismatchMessage()
            onResult(ok)
        }
    }

    /** What a tip's own payload adds to a chat payment's fee (see [com.kachat.app.services.KaPostTipSender]). */
    fun tipPayloadExtraFeeSompi(address: String, amountSompi: Long, tip: com.kachat.app.models.KaPostTip?, sourceSpendingIndex: Int?): Long =
        tipSender.tipPayloadExtraFeeSompi(address, amountSompi, tip, sourceSpendingIndex)

    // MARK: - The bell (PUSH_EXTENSIONS.md section 3a)

    /** The authors (lowercased addresses) this account asked to hear about when they post. */
    val watchedAuthors: kotlinx.coroutines.flow.StateFlow<Set<String>> = watchStore.watching

    /** Turns the bell on or off for [address]; returns whether it is now on. The push
     *  registration follows by itself (PushRegistrationManager observes the store). */
    fun toggleWatch(address: String): Boolean = watchStore.toggle(address)

    // MARK: - Tips (KAPOSTS_INDEXER.md section 5.11)

    /** One page of who tipped [postId], newest first: the tips, the next cursor and whether there
     *  is more (iOS fetchTippers). */
    suspend fun fetchTippers(postId: String, before: String? = null): com.kachat.app.services.KPage<com.kachat.app.services.KTip> =
        kaPostsService.fetchTippersPage(postId, before = before)

    /** Tip In's chooser shows the kUSDT balance: refreshed when it's old (iOS f954738
     *  `KaPostTipFlow` runs `tokens.refreshIfStale()`). */
    suspend fun refreshKusdtIfStale() {
        try {
            tokenWallet.refreshIfStale()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "kUSDT balance refresh failed", e)
        }
    }

    /** "125.50 kUSDT" across this account's addresses, or null while it isn't known. */
    fun kusdtBalanceText(): String? =
        tokenWallet.balance(com.kachat.app.services.tokens.WalletToken.KUSDT)?.let {
            com.kachat.app.services.tokens.TokenAmount.amount(it, com.kachat.app.services.tokens.WalletToken.KUSDT)
        }

    // MARK: - Scheduled posts (KAPOSTS_INDEXER.md section 5.10)

    /** What this wallet has waiting, and how the ones that have gone out went. */
    val scheduledPosts: kotlinx.coroutines.flow.StateFlow<List<com.kachat.app.services.KaPostScheduledEntry>> =
        scheduledStore.entries

    /**
     * Signs [text] now and hands it to the indexer to post at [notBeforeMs]. The coins it spends
     * are reserved until it goes out; if the indexer cannot be reached, this phone sends it the
     * next time KaPosts opens after that time.
     *
     * The outcome shows in the action toast, as iOS's scheduleDelayedPost shows it: [scheduled]
     * ("Scheduled for Sep 24, 2026, 2:30 PM") or [scheduledOnPhone] when the indexer could not
     * take it, with no View link (nothing is on chain until its time comes), or [couldNotSchedule]
     * (a "%1$s" format) with what went wrong.
     */
    fun schedulePostForLater(
        text: String,
        notBeforeMs: Long,
        scheduled: String,
        scheduledOnPhone: String,
        couldNotSchedule: String,
        /** The draft it was written in, deleted once it's scheduled. */
        draftId: String? = null,
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        // The account it's scheduled as: the mention lookup waits on the network, and an account
        // switched meanwhile must not sign it (iOS audit 2026-11-29).
        val owner = myAddress()
        // In Drafts until it's scheduled: a failure, or K closing meanwhile, loses nothing (iOS 5.7, audit 2026-12-31-2 M3).
        val kept = draftId ?: owner?.let { com.kachat.app.ui.screens.KaPostDraftStore.save(appContext, it, null, text, emptyList()) }
        // an opened draft still has its words from before they were changed in the composer
        val isChanged = draftId != null && owner != null &&
            com.kachat.app.ui.screens.KaPostDraftStore.load(appContext, owner).firstOrNull { it.id == draftId }?.text?.trim() != clean
        if (kept != null && draftId == null) _draftsRevision.value = _draftsRevision.value + 1
        viewModelScope.launch {
            try {
                if (owner == null) throw IllegalStateException("No wallet")
                val mentions = mentionedPubkeys(clean)
                val built = kaPostsService.buildScheduledPost(clean, mentions, expectedOwner = owner)
                // Filed under the account that signed it ([KaPostsScheduledStore.add] files under
                // the one loaded).
                kaPostsService.checkOwner(owner)
                // Null while Posts is off: nothing is scheduled (iOS 5d9bb760, audit 2026-12-01 L13).
                val entry = scheduledStore.add(built, clean, notBeforeMs)
                    ?: throw com.kachat.app.services.KaPostsOffException(appContext.getString(R.string.posts_turned_off))
                if (kept != null) {
                    com.kachat.app.ui.screens.KaPostDraftStore.delete(appContext, owner, kept)
                    _draftsRevision.value = _draftsRevision.value + 1
                }
                showActionToast(if (entry.onServer) scheduled else scheduledOnPhone, txId = "")
            } catch (e: Exception) {
                Log.w(TAG, "Could not schedule a post", e)
                var message = couldNotSchedule.format(UserFacingError.message(e, "Could not schedule this post"))
                if (isChanged && owner != null) rescueScheduledEdit(owner, text)
                if (kept != null) message += "\n" + appContext.getString(R.string.s57_text_in_drafts)
                showActionToast(message, txId = "", isFailure = true)
            }
        }
    }

    /** Why the Scheduled screen's Cancel didn't, with the post still scheduled (iOS ee5ec98). */
    private val _scheduledCancelError = MutableStateFlow<Int?>(null)
    val scheduledCancelError: StateFlow<Int?> = _scheduledCancelError.asStateFlow()
    fun clearScheduledCancelError() { _scheduledCancelError.value = null }

    /** Cancels a scheduled post and releases the coins it was holding. */
    fun cancelScheduledPost(entry: com.kachat.app.services.KaPostScheduledEntry) {
        viewModelScope.launch {
            try {
                _scheduledCancelError.value = scheduledStore.cancel(entry)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Cancelling a scheduled post failed", e)
            }
        }
    }

    /** Forgets a scheduled post that has already gone out, or failed. */
    fun dismissScheduledPost(entry: com.kachat.app.services.KaPostScheduledEntry) {
        scheduledStore.remove(entry)
    }

    // MARK: - Editing a scheduled post (owner 2026-12-01; iOS 5d9bb760)

    /** Posts whose edit is being saved right now: their row is busy (audit 2026-12-01 M5). */
    val scheduledEditing: StateFlow<Set<String>> = scheduledStore.editing

    /** What an edit of a scheduled post has to say, on the Scheduled screen's own alert (the
     *  feed's toasts sit behind it). Already worded, in the app's language. */
    private val _scheduledEditMessage = MutableStateFlow<String?>(null)
    val scheduledEditMessage: StateFlow<String?> = _scheduledEditMessage.asStateFlow()
    fun clearScheduledEditMessage() { _scheduledEditMessage.value = null }

    /** Whether [entry] can still be edited at [nowMs]: waiting, more than 2 minutes out, and not
     *  being saved already (iOS `canEditScheduled`). */
    fun canEditScheduled(entry: com.kachat.app.services.KaPostScheduledEntry, nowMs: Long = System.currentTimeMillis()): Boolean =
        // On the indexer's clock when it runs ahead of the phone's (iOS 46bde0ad, audit 2026-12-01-2 L15).
        ScheduledPostEdits.canEdit(entry.status, entry.notBeforeMs, com.kachat.app.services.KaPostsIndexerClock.now(nowMs), entry.txId in scheduledStore.editing.value)

    /**
     * Saves an edited scheduled post (iOS 5d9bb760 `saveScheduledEdit`): a new version signed on
     * the original's own coins (so the two can never both go out), the original cancelled, then
     * the new one scheduled. If the original can't be cancelled it stays as it was; if the new one
     * can't be scheduled after that, its text is kept as a draft of the account it belonged to.
     *
     * Audit 2026-12-01 M5: the original is held busy for the whole edit (no submit, cancel, remove
     * or second edit meanwhile); the store reads it afresh and checks the margin again right
     * before the cancel, and treats NOT_FOUND for one the indexer held as "maybe sent". H1: the new
     * version's id is one no earlier version had, and the list of them goes on.
     */
    fun saveScheduledEdit(entry: com.kachat.app.services.KaPostScheduledEntry, text: String, notBeforeMs: Long, whenText: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (clean == entry.text && notBeforeMs == entry.notBeforeMs) return
        val owner = myAddress()
        // Every refusal keeps the edited words in the owner's Drafts and says so (iOS 46bde0ad,
        // audit 2026-12-01-2 L12): the composer has closed, so they'd be gone otherwise.
        fun refuse(message: String) {
            _scheduledEditMessage.value = scheduledEditRefusal(message, clean, entry.text, owner)
        }
        if (!scheduledStore.beginEditing(entry.txId)) {
            refuse(appContext.getString(R.string.posts_busy_right_now))
            return
        }
        viewModelScope.launch {
            var cancelled = false
            try {
                if (owner == null) throw IllegalStateException("No active wallet")
                if (!com.kachat.app.ui.KaPostsFeature.isEnabled) {
                    throw com.kachat.app.services.KaPostsOffException(appContext.getString(R.string.posts_turned_off))
                }
                // The stored copy: it carries every earlier version's id.
                val current = scheduledStore.entries.value.firstOrNull { it.txId == entry.txId }
                if (current == null || current.status != com.kachat.app.services.KaPostScheduledEntry.STATUS_SCHEDULED) {
                    refuse(appContext.getString(R.string.posts_changed_while_editing))
                    return@launch
                }
                // On the indexer's clock when it runs ahead (iOS 46bde0ad, audit 2026-12-01-2 L15).
                if (current.notBeforeMs - com.kachat.app.services.KaPostsIndexerClock.now() <= ScheduledPostEdits.EDIT_MARGIN_MS) {
                    refuse(appContext.getString(R.string.posts_about_to_go_out))
                    return@launch
                }
                val mentions = mentionedPubkeys(clean)
                // Built (and its mass checked) before anything is cancelled.
                val built = kaPostsService.buildScheduledPost(
                    clean, mentions, expectedOwner = owner,
                    reusing = current.spentOutpoints, avoidingIds = current.allIds,
                )
                kaPostsService.checkOwner(owner)
                val previousIds = when (val outcome = scheduledStore.cancelForEdit(entry.txId, ScheduledPostEdits.EDIT_MARGIN_MS)) {
                    is com.kachat.app.services.KaPostsScheduledStore.EditCancelOutcome.Refused -> {
                        refuse(appContext.getString(outcome.message))
                        return@launch
                    }
                    is com.kachat.app.services.KaPostsScheduledStore.EditCancelOutcome.Cancelled ->
                        ScheduledPostEdits.previousIdsAfter(outcome.original.txId, outcome.original.previousIds)
                }
                cancelled = true
                kaPostsService.checkOwner(owner)
                val added = scheduledStore.add(built, clean, notBeforeMs, previousIds = previousIds)
                    ?: throw com.kachat.app.services.KaPostsOffException(appContext.getString(R.string.posts_turned_off))
                // Nobody was told when the new version stays on the phone only (audit M5).
                if (!added.onServer) {
                    _scheduledEditMessage.value = appContext.getString(R.string.kaposts_scheduled_for_on_phone_toast, whenText)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // The screen closed mid-save: the words are kept all the same once the original
                // is gone.
                if (cancelled && owner != null) rescueScheduledEdit(owner, clean)
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Editing a scheduled post failed", e)
                val failure = failureText(appContext.getString(R.string.posts_couldnt_save_changes), e)
                _scheduledEditMessage.value = if (cancelled && owner != null) {
                    // The original is gone and the new version isn't scheduled: keep the words,
                    // under the account the post belonged to.
                    when (rescueScheduledEdit(owner, clean)) {
                        true -> appContext.getString(
                            if (owner == myAddress()) R.string.posts_edit_saved_in_drafts else R.string.posts_edit_saved_in_other_drafts
                        )
                        false -> failure
                    }
                } else {
                    scheduledEditRefusal(failure, clean, entry.text, owner)
                }
            } finally {
                scheduledStore.endEditing(entry.txId)
            }
        }
    }

    /**
     * [message], and when the edit changed the words, those words kept in [owner]'s Drafts with a
     * line saying so (iOS 46bde0ad `saveScheduledEdit.refuse`, audit 2026-12-01-2 L12). Just
     * [message] when only the time changed or they couldn't be kept.
     */
    private fun scheduledEditRefusal(message: String, text: String, originalText: String, owner: String?): String {
        if (text == originalText || owner == null || !rescueScheduledEdit(owner, text)) return message
        val kept = appContext.getString(
            if (owner == myAddress()) R.string.posts46_changes_in_drafts else R.string.posts46_changes_in_account_drafts
        )
        return "$message $kept"
    }

    /** Saves [text] as a new draft of [owner], whichever account is open now (iOS 5d9bb760
     *  `saveRescued`, audit 2026-12-01 M5). False, nothing written, when there's no text or that
     *  account is no longer on this phone. */
    private fun rescueScheduledEdit(owner: String, text: String): Boolean {
        if (text.isBlank() || owner.isEmpty()) return false
        val stillHere = owner == myAddress() || walletManager.getAllAccounts().any {
            com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, owner)
        }
        if (!stillHere) return false
        com.kachat.app.ui.screens.KaPostDraftStore.save(appContext, owner, null, text, emptyList())
        _draftsRevision.value = _draftsRevision.value + 1
        return true
    }

    /** Bumped when a draft is written from here, so an open Drafts list reloads. */
    private val _draftsRevision = MutableStateFlow(0)
    val draftsRevision: StateFlow<Int> = _draftsRevision.asStateFlow()

    /**
     * On opening KaPosts: load this wallet's scheduled posts, send any the indexer never took
     * whose time has passed, and take the indexer's word on the rest.
     */
    fun refreshScheduledPosts() {
        viewModelScope.launch {
            scheduledStore.reloadIfNeeded()
            refreshScheduledPostsNow()
        }
    }

    /** Pull to refresh on the Scheduled list: send what is due from this phone, then take the
     *  indexer's word on the rest - awaited, so the spinner ends when both have (iOS `.refreshable`). */
    suspend fun refreshScheduledPostsNow() {
        // Not runCatching: it swallows the cancel of a list closed mid-refresh, and the next
        // step would run in a coroutine that is already gone.
        try {
            scheduledStore.sendDueLocally()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sending due scheduled posts failed", e)
        }
        try {
            scheduledStore.refreshFromServer()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Refreshing scheduled posts failed", e)
        }
    }

    /** How many KaPosts notifications have arrived since the bell was last opened. */
    val unseenNotifications: kotlinx.coroutines.flow.StateFlow<Int> = unseenStore.unseenCount

    /** The user has opened the notifications list; nothing is unseen any more. */
    fun markNotificationsSeen() {
        unseenStore.markAllSeen()
    }

    companion object {
        /**
         * What Repost acts on for a row: its post id and author key (iOS 217f59ed `repostSubject`, owner 2026-12-09:
         * two reposts of one post by the same person showed as two rows). A plain repost (no words, no poll) stands
         * for the post it reposted, followed past reposts of reposts as far as [cached] knows: reposting it reposts
         * that post, and undoing undoes yours of it. Any other row is itself.
         */
        fun repostSubject(
            post: KaPostDraft,
            cached: (KaPostDraft.QuotedRef) -> KaPostDraft.QuotedRef?,
        ): Pair<String, String?>? {
            val quoted = post.quoted
            val quotedId = quoted?.remoteId
            if (post.text.isNotBlank() || post.poll != null || quoted == null || quotedId.isNullOrEmpty()) {
                return post.remoteId?.let { it to post.posterPubkey }
            }
            val origin = cached(quoted) ?: quoted
            val originId = origin.remoteId
            if (originId.isNullOrEmpty()) return quotedId to quoted.posterPubkey
            return originId to (origin.posterPubkey ?: if (originId == quotedId) quoted.posterPubkey else null)
        }

        /** A row with no words and no poll that quotes a post: a repost (iOS 1d15c7e6 `isPlainRepost`). */
        fun isPlainRepost(post: KaPostDraft): Boolean =
            post.repostedBy == null && post.poll == null && !post.quoted?.remoteId.isNullOrEmpty() && post.text.isBlank()

        /**
         * Reposts as X draws them (iOS 1d15c7e6 `presentingReposts`, owner 2026-12-09: "It should do what X does"). A
         * plain repost's row becomes the post it reposted (followed past reposts of reposts as far as [cached] knows):
         * its author, words, counts and time, every action acting on it, with "Alice reposted" above
         * ([KaPostDraft.repostedBy]). Its full copy is the list's own when the list holds it, else the one fetched for
         * it ([originals]), else one built from the repost's quote until that lands. Each post shows once, where its
         * newest appearance is (the list is in the order it's shown): the post itself further down, or anyone's other
         * repost of it, goes. A repost of a repost whose post isn't known yet stays as it is until it is found.
         */
        fun presentingReposts(
            list: List<KaPostDraft>,
            originals: Map<String, KaPostDraft>,
            cached: (KaPostDraft.QuotedRef) -> KaPostDraft.QuotedRef?,
            isHidden: (String) -> Boolean,
            repostedByMe: (String) -> Boolean = { false },
            bookmarkedByMe: (String) -> Boolean = { false },
        ): List<KaPostDraft> {
            val byRemoteId = HashMap<String, KaPostDraft>()
            for (post in list) {
                if (isPlainRepost(post)) continue
                post.remoteId?.let { byRemoteId.putIfAbsent(it, post) }
            }
            val seen = HashSet<String>()
            val result = ArrayList<KaPostDraft>(list.size)
            for (post in list) {
                val quoted = post.quoted
                if (!isPlainRepost(post) || quoted == null) {
                    val id = post.remoteId
                    if (id != null && !seen.add(id)) continue
                    result.add(post)
                    continue
                }
                val origin = cached(quoted) ?: quoted
                val originId = origin.remoteId
                if (originId.isNullOrEmpty() || origin.text.isBlank()) {
                    // a repost of a repost not followed yet: drawn as before, folded once its post is known
                    result.add(post)
                    continue
                }
                if (!seen.add(originId)) continue
                val shown = byRemoteId[originId] ?: originals[originId] ?: KaPostDraft(
                    id = KaPostDraft.stableId(originId),
                    text = origin.text,
                    timestamp = origin.timestamp ?: post.timestamp,
                    posterAddress = origin.posterAddress,
                    remoteId = originId,
                    posterPubkey = origin.posterPubkey,
                    repostedByMe = repostedByMe(originId),
                    bookmarkedByMe = bookmarkedByMe(originId),
                )
                // someone muted or blocked wrote it: gone, as their own posts are
                if (isHidden(shown.posterAddress)) continue
                result.add(
                    shown.copy(
                        repostedBy = KaPostDraft.RepostContext(
                            address = post.posterAddress, pubkey = post.posterPubkey, repostId = post.remoteId, at = post.timestamp,
                        ),
                    ),
                )
            }
            return result
        }

        /** Most reposted posts' full copies kept at once (iOS 1d15c7e6 `repostOriginalsLimit`). */
        internal const val REPOST_ORIGINALS_LIMIT = 600

        private const val TAG = "KaPostsViewModel"
        const val UNDO_DELAY_MS = 5_000L

        /** A live edit put on [post] when it may be (not a poll, inside the edit window, newer than the text shown);
         *  null when it changes nothing (iOS 65001a63 `applyLiveEdit`, Desktop's audit 2026-12-07 M12). Pure. */
        internal fun applyLiveEdit(edit: com.kachat.app.services.KaPostsLiveChainFeed.LiveEdit, post: KaPostDraft): KaPostDraft? {
            if (post.poll != null) return null
            val sinceOriginal = edit.timestampMs - post.timestamp
            if (sinceOriginal < 0 || sinceOriginal > KaPostsService.EDIT_WINDOW_MS) return null
            if (edit.timestampMs <= (post.editedAt ?: Long.MIN_VALUE)) return null
            val text = com.kachat.app.util.KaPostsProtocol.decodeB64(edit.b64) ?: return null
            return post.copy(
                text = com.kachat.app.util.KaPostsProtocol.stripMarker(text),
                editedAt = edit.timestampMs,
                mentionedPubkeys = edit.mentions,
            )
        }

        /** [held] with what the reloaded copies say now ([refreshedPin]); null when nothing changed (iOS 38e3570e
         *  `refreshed(_:from:)`). Pure. */
        internal fun refreshedFrom(
            reloaded: List<KaPostDraft>,
            held: List<KaPostDraft>,
            isVoting: (String?) -> Boolean,
        ): List<KaPostDraft>? {
            if (held.isEmpty()) return null
            val byRemoteId = HashMap<String, KaPostDraft>()
            for (post in reloaded) post.remoteId?.let { byRemoteId.putIfAbsent(it, post) }
            var changed = false
            val updated = held.map { pin ->
                val fresh = pin.remoteId?.let { byRemoteId[it] } ?: return@map pin
                val refreshed = refreshedPin(pin, fresh, isVoting(pin.remoteId))
                if (refreshed != pin) changed = true
                refreshed
            }
            return updated.takeIf { changed }
        }

        /** A post whose reply was deleted counts one less, when the count had that one in it (iOS 38e3570e, audit
         *  2026-12-28). Pure. */
        internal fun withoutOneReply(parent: KaPostDraft): KaPostDraft =
            if (parent.remoteReplyCount >= maxOf(parent.comments.size, 1)) parent.copy(remoteReplyCount = parent.remoteReplyCount - 1)
            else parent

        /**
         * The pin of an open post with a reload's copy of the same transaction carried over: its counts, `*ByMe`
         * flags and a newer edit. Only those: its loaded replies and its thread are its own. A vote still going out
         * ([voting]) keeps its counts. Nothing for a pin not sent or being deleted (iOS 65001a63 `refreshPins`,
         * Desktop's audit 2026-12-07 M12). Pure.
         */
        internal fun refreshedPin(pin: KaPostDraft, fresh: KaPostDraft, voting: Boolean): KaPostDraft {
            if (pin.deliveryStatus != KaPostDraft.Delivery.SENT || pin.pendingDeletion) return pin
            var updated = pin
            if (!voting) {
                updated = updated.copy(
                    likes = fresh.likes,
                    dislikes = fresh.dislikes,
                    likedByMe = fresh.likedByMe,
                    dislikedByMe = fresh.dislikedByMe,
                )
            }
            updated = updated.copy(
                reposts = fresh.reposts,
                tips = fresh.tips,
                remoteReplyCount = fresh.remoteReplyCount,
                repostedByMe = fresh.repostedByMe,
                bookmarkedByMe = fresh.bookmarkedByMe,
            )
            if ((fresh.editedAt ?: Long.MIN_VALUE) > (pin.editedAt ?: Long.MIN_VALUE)) {
                updated = updated.copy(text = fresh.text, editedAt = fresh.editedAt, mentionedPubkeys = fresh.mentionedPubkeys)
            }
            return updated
        }

        /** Clear All's Posts cut-off: the newest loaded row's time, or null (no cut-off set)
         *  when no Posts rows were loaded or Posts is switched off (audit 2026-11-29 N3). Pure. */
        internal fun clearAllCutOff(loadedTimestampsMs: List<Long>, postsOn: Boolean): Long? =
            if (!postsOn) null else loadedTimestampsMs.maxOrNull()

        /** Mentioned people's real keys, by x-only key, for this run: a key never changes parity
         *  (iOS 369794e `mentionKeyCache`). Capped (iOS audit 2026-11-29): past the cap it starts
         *  over; a dropped key is looked up again. */
        private val mentionKeyCache = java.util.concurrent.ConcurrentHashMap<String, String>()
        internal const val MENTION_KEY_CACHE_LIMIT = 1_000

        /** [cache] with [key] -> [value] added, emptied first once it holds [limit] (iOS
         *  `mentionKeyCache`'s cap). */
        internal fun <V> putCappedStartingOver(cache: MutableMap<String, V>, key: String, value: V, limit: Int) {
            if (!cache.containsKey(key) && cache.size >= limit) cache.clear()
            cache[key] = value
        }

        /** A feed surface whose page one never came in (a refresh that failed, or one still
         *  going): its posts and their time are an earlier load's, so coming back reloads it
         *  rather than counting it fresh, and Load More never fetches page one again onto the
         *  bottom (iOS audit 2026-11-29 `pageOneDelivered`). One still loading delivers page one
         *  itself, so it isn't started over. */
        internal fun pageOneMissing(state: PagingState): Boolean =
            !state.isLoadingMore && state.cursor == null && state.hasMore

        /** Whether a mapped post has anything of its own to show: words, a poll, or the post it quotes. */
        internal fun hasSomethingToShow(post: KaPostDraft): Boolean =
            post.quoted != null || post.poll != null || post.text.isNotBlank()

        /** [actionError] for a reply to a post not on chain yet; the alert shows it translated
         *  (`R.string.kaposts_reply_not_on_network`, iOS 33095ac). */
        const val REPLY_NOT_ON_NETWORK =
            "This post isn't on the network yet, so it can't be replied to. Try again once it has posted."

        /** [key] lowercased when it is a K pubkey ("02"/"03" + 64 hex) whose x-only half is
         *  [xOnly] (lowercase) - the address's own key in either parity - else null (iOS
         *  `resolveKaPostsPubkey`'s `named`, 0a0c914 / IOS-099). */
        internal fun kaPostsKeyNamed(key: String?, xOnly: String): String? {
            val lowered = key?.lowercase() ?: return null
            if (lowered.length != 66) return null
            if (!lowered.startsWith("02") && !lowered.startsWith("03")) return null
            return lowered.takeIf { it.drop(2) == xOnly }
        }

        /**
         * Who a poster is, everywhere in KaPosts (feed, quotes, engagement, follow lists,
         * notifications, search - iOS 3d6fb7c): the alias YOU set for a saved contact, else
         * their `.kachat` name ([kachatName], `KachatLive.identityName`), else the short
         * address (`KaspaAddress.shortDisplay`, iOS a80d271). .kachat is the only name service K
         * reads (iOS 518fdc8c): no KNS domain is ever a poster's name. No address gives
         * [unknown] (the caller passes the translated "Unknown", iOS 518fdc8c #31).
         */
        fun posterName(
            address: String,
            alias: String?,
            kachatName: String?,
            unknown: String = "Unknown",
        ): String {
            if (address.isEmpty()) return unknown
            alias?.takeIf { it.isNotBlank() }?.let { return it.trim() }
            kachatName?.takeIf { it.isNotBlank() }?.let { return it }
            return com.kachat.app.util.KaspaAddress.shortDisplay(address)
        }

        /** @mention token: @domain at start / after whitespace or opening punctuation (never
         *  inside an email). Same pattern as desktop/iOS and the indexer contract. */
        val MENTION_TOKEN_REGEX = Regex("(^|[\\s(\\[{<\"'])@([a-z0-9-]+(?:\\.[a-z0-9-]+)*)", RegexOption.IGNORE_CASE)

        /**
         * The key the author signed for a post's only @token: one token in the text and one signed key besides a
         * reply's parent author (whom K signs on every reply). Null when that isn't plain (a reply whose parent
         * author isn't known, several tokens or keys), so a tapped mention never opens someone it wasn't signed for
         * (iOS 47463893 `keySignedForOnlyMention`, audit 2026-12-17-2).
         */
        fun keySignedForOnlyMention(post: KaPostDraft): String? {
            if (post.parentRemoteId != null && post.parentPosterPubkey == null) return null
            val rendered = com.kachat.app.util.KaPostsMarkdown.render(post.text).text
            val tokens = MENTION_TOKEN_REGEX.findAll(rendered).map { it.groupValues[2].lowercase() }.filter { it.isNotEmpty() }.toSet()
            if (tokens.size != 1) return null
            val parent = post.parentPosterPubkey?.let { com.kachat.app.services.KaPostsChainPosts.xOnly(it) }
            val own = post.mentionedPubkeys.map { com.kachat.app.services.KaPostsChainPosts.xOnly(it) }.toSet() - setOfNotNull(parent)
            if (own.size != 1) return null
            return post.mentionedPubkeys.firstOrNull { com.kachat.app.services.KaPostsChainPosts.xOnly(it) == own.first() }
        }

        /** Rows requested per HTTP page. Matches iOS's KaPostsAPIClient.pageSize: big enough that
         *  the KaChat-marker filter usually still leaves something behind. */
        private const val PAGE_LIMIT = 50

        /** A thread's replies page. iOS reads a hundred at a time: a conversation is read top to
         *  bottom, so fewer round trips beat smaller pages here. */
        private const val THREAD_REPLIES_PAGE_LIMIT = 100

        /** Follow lists and the follow-set chain sync read a hundred accounts per page (iOS). */
        private const val FOLLOW_PAGE_LIMIT = 100

        /** How many NEW VISIBLE rows one load-more trigger tries to accumulate. */
        private const val TARGET_NEW_ROWS = 18

        /** Hard cap on HTTP requests per trigger, so a feed that is 99% non-KaChat content can
         *  never turn one flick of the thumb into an unbounded crawl of the whole index. */
        private const val MAX_REQUESTS_PER_TRIGGER = 5

        /**
         * How many ranked posts the Popular tab wants under it before its top row means anything.
         *
         * The indexer has no popularity endpoint - every feed comes back reverse-chronological -
         * so Popular can only rank what the client has actually pulled. Ranking one page made
         * "most popular" mean "the most-liked of the last couple of dozen posts", and a genuinely
         * big post from last week never appeared. Popular sweeps this far back before it trusts
         * its own order.
         */
        private const val POPULAR_RANKING_DEPTH = 300

        /** Request budget for one sweep pass (see [KaPostsViewModel.deepenPopularRanking]). */
        private const val POPULAR_SWEEP_REQUESTS_PER_PASS = 6

        /**
         * Hard ceiling on sweep passes. Heavily-filtered stretches of history (a run of non-KaChat
         * posts, a muted author) can return two visible rows for a whole pass, so depth alone is
         * not a bound - without this, one tab tap could spend dozens of requests on cellular.
         */
        private const val POPULAR_SWEEP_MAX_PASSES = 4

        /** How close to the end of a list counts as "nearing the end" (in rows). */
        const val LOAD_MORE_THRESHOLD = 5

        // Paging keys. Everything that scrolls endlessly owns one, and surfaces that exist per
        // post/per account derive theirs so a different post or account is a different surface.
        const val PAGE_GLOBAL_FEED = "feed:global"
        const val PAGE_FOLLOWING_FEED = "feed:following"
        const val PAGE_NOTIFICATIONS = "notifications"
        fun pageProfile(pubkey: String, isMine: Boolean, replies: Boolean): String =
            "profile:${if (isMine) "me" else "them"}:$pubkey:${if (replies) "replies" else "posts"}"
        fun pageThread(remoteId: String): String = "thread:$remoteId"
        fun pageEngagement(postId: String): String = "engagement:$postId"
        fun pageFollowList(followers: Boolean): String =
            "follows:${if (followers) "followers" else "following"}"
    }

    enum class FeedTab { FOLLOWING, FEED, POPULAR }

    // MARK: - Endless-scroll paging engine

    /**
     * Paging state for ONE endless-scrolling surface.
     *
     * [cursor] is the server's opaque `before` value for the next page - never offset math.
     * [hasMore] is sticky-false: once a surface reaches the end it stops asking until it is reset.
     */
    data class PagingState(
        val cursor: String? = null,
        val hasMore: Boolean = true,
        val isLoadingMore: Boolean = false,
        /** Set when a load-more failed. The list is KEPT and the UI offers a retry row. */
        val error: String? = null,
        /**
         * A whole request budget produced zero visible rows while the server still has pages.
         * Auto-loading stops here and the footer turns into an explicit "Load more" button, so a
         * stretch of history that is all filtered away cannot turn one scroll into an unattended
         * crawl of the index. A manual tap clears it. Mirrors iOS's KaPostsPageState.stalled.
         */
        val stalled: Boolean = false,
    )

    private val _paging = MutableStateFlow<Map<String, PagingState>>(emptyMap())
    val paging: StateFlow<Map<String, PagingState>> = _paging.asStateFlow()

    fun pagingState(key: String): PagingState = _paging.value[key] ?: PagingState()

    private fun updatePaging(key: String, transform: (PagingState) -> PagingState) {
        _paging.value = _paging.value + (key to transform(_paging.value[key] ?: PagingState()))
    }

    /**
     * Generation per surface, bumped on every reset (refresh, account switch, a different post's
     * thread). An in-flight load that finishes after its generation moved on is DROPPED rather
     * than appended, so stale pages can never land in a list they no longer belong to.
     */
    private val generations = mutableMapOf<String, Int>()
    /** Where generations are drawn from: never reused, so a surface forgotten on an account
     *  switch and loaded again can't hand an old in-flight page a number that matches. */
    private var generationSeq = 0
    private val loadMoreJobs = mutableMapOf<String, Job>()

    /** Replies written in this session, by local id. They sit at the top of their thread until
     *  the indexer returns them; a thread reload that does not yet include one keeps it there
     *  rather than dropping it for the seconds indexing takes. */
    private val sessionReplyIds = mutableSetOf<String>()

    /** What an edit replaced, kept for the five seconds Undo can put it back. */
    private val pendingEditOriginals = mutableMapOf<String, Pair<String, Long?>>()

    /** The Popular tab's deep ranking sweep (see [deepenPopularRanking]); at most one at a time. */
    private var popularSweepJob: Job? = null
    /** A sweep is running (from its start until its finally, a cancelled one too). */
    private var popularSweepRunning = false
    /** A sweep was asked for while one ran; it runs once that one stops (iOS b78fdb0
     *  `PopularSweepState.rearmed`). */
    private var popularSweepRearmed = false
    /** This view model's feed (the Feed tab's, not the Profile's) is on screen (iOS
     *  `PopularSweepState.feedOnScreen`): set by [setFeedOnScreen]. */
    private var popularFeedOnScreen = false
    /** The dock has the Feed tab selected (iOS `PopularSweepState.dockOnFeed`). */
    private var popularDockOnFeed = true

    /** True while Popular's sweep pulls older pages: Popular keeps its row order meanwhile
     *  ([popularPosts]). */
    private val _isDeepeningPopular = MutableStateFlow(false)

    /** True once this surface has been loaded at least once in this session. */
    private fun surfaceLoaded(key: String): Boolean = generations.containsKey(key)

    private fun resetSurface(key: String): Int {
        generationSeq += 1
        val generation = generationSeq
        generations[key] = generation
        loadMoreJobs.remove(key)?.cancel()
        // A refresh or account change invalidates the window the sweep was extending; letting it
        // continue would append pages from the old cursor onto a list that just started over.
        if (key == PAGE_GLOBAL_FEED) popularSweepJob?.cancel()
        _paging.value = _paging.value + (key to PagingState())
        return generation
    }

    /** What one fetch loop produced: new rows (hidden ones included), where to resume, and why it stopped. */
    private data class Accumulation<R>(
        val items: List<R>,
        val cursor: String?,
        val hasMore: Boolean,
        val error: String? = null,
        /** The budget ran out with nothing visible to show for it - see [PagingState.stalled]. */
        val stalled: Boolean = false,
    )

    /**
     * THE filter-shrinkage loop.
     *
     * Server pages are filtered twice on the way in - to KaChat-marked content in the service, and
     * to non-muted/non-blocked authors here - so a page of 25 can yield two visible rows. Loading
     * exactly one page per trigger therefore stalls a feed that still has plenty to show. This
     * keeps requesting further pages until [target] NEW VISIBLE rows have accumulated, the server
     * reports no more pages, or [MAX_REQUESTS_PER_TRIGGER] requests have been spent.
     *
     * [map] returns null for rows that must not enter the list at all (unmappable, wrong kind);
     * [isVisible] marks rows the UI would currently render - only those count toward [target],
     * while everything mapped is still appended, so unmuting an author brings their posts back
     * without a refetch. [seenIds] are the ids already held, which is where dedup happens.
     */
    private suspend fun <T, R> accumulate(
        startCursor: String?,
        target: Int,
        seenIds: Set<String>,
        maxRequests: Int = MAX_REQUESTS_PER_TRIGGER,
        idOf: (T) -> String,
        map: (T) -> R?,
        isVisible: (R) -> Boolean,
        fetch: suspend (before: String?) -> com.kachat.app.services.KPage<T>,
    ): Accumulation<R> {
        val collected = mutableListOf<R>()
        val seen = seenIds.toMutableSet()
        var cursor = startCursor
        var hasMore = true
        var visibleCount = 0
        var requests = 0
        var error: String? = null
        while (requests < maxRequests && visibleCount < target && hasMore) {
            requests++
            val page = try {
                fetch(cursor)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Page fetch failed", e)
                error = UserFacingError.message(e, "Could not load more")
                break
            }
            val fresh = page.rawIds.filterNot { it in seen }.toSet()
            val taken = HashSet<String>()
            for (item in page.items) {
                // the same row twice in one page is one row: lists are keyed by it
                if (idOf(item) !in fresh || idOf(item) in taken) continue
                val mapped = map(item) ?: continue
                taken += idOf(item)
                collected += mapped
                if (isVisible(mapped)) visibleCount++
            }
            seen += page.rawIds
            val next = page.cursor
            // End of the line when the server says so, when the page was empty, when a
            // deployment ignored `before` and replayed rows we already hold, or when the cursor
            // refuses to advance - anything else would spin.
            if (!page.hasMore || page.rawIds.isEmpty() || fresh.isEmpty() || next == null || next == cursor) {
                hasMore = false
            } else {
                cursor = next
            }
        }
        val stalled = error == null && hasMore && requests >= maxRequests && visibleCount == 0
        return Accumulation(collected, cursor, hasMore, error, stalled)
    }

    // MARK: - Feed state

    private val _selectedFeed = MutableStateFlow(FeedTab.FEED)
    val selectedFeed: StateFlow<FeedTab> = _selectedFeed.asStateFlow()

    /** Local session posts (composer output) - overlaid on top of remote posts until indexed. */
    private val _localPosts = MutableStateFlow<List<KaPostDraft>>(emptyList())
    val localPosts: StateFlow<List<KaPostDraft>> = _localPosts.asStateFlow()

    /**
     * Posts fetched from the K indexer (already KaChat-marker-filtered by the service), split by
     * the endpoint that produced them: the global "watching" stream feeds both Feed and Popular
     * (Popular is that same set re-sorted), while Following comes from get-contents-following and
     * so must accumulate its own pages behind its own cursor.
     */
    private val _globalPosts = MutableStateFlow<List<KaPostDraft>>(emptyList())
    private val _followingPosts = MutableStateFlow<List<KaPostDraft>>(emptyList())

    /** Full copies of reposted posts the lists don't hold themselves, by transaction id (iOS 1d15c7e6 `repostOriginals`):
     *  fetched once each ([fetchRepostOriginals]), kept current by [mutateWhere] and [mutateEverywhere], at most
     *  [REPOST_ORIGINALS_LIMIT]. */
    private val _repostOriginals = MutableStateFlow<Map<String, KaPostDraft>>(emptyMap())
    val repostOriginals: StateFlow<Map<String, KaPostDraft>> = _repostOriginals.asStateFlow()
    private val repostOriginalsFetching: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Goes up when a repost of a repost is followed to its post: a profile's Posts are drawn again. */
    val repostOriginsFound: StateFlow<Int> get() = repostOrigins.originsFound

    /** What reposts are drawn from: the fetched copies, again whenever a repost of a repost names its post. */
    private val repostPresentationInputs = combine(_repostOriginals, repostOrigins.originsFound) { originals, _ -> originals }

    /** [list] with its reposts drawn as X draws them (iOS 1d15c7e6 `presentingReposts`). */
    private fun presentReposts(list: List<KaPostDraft>, originals: Map<String, KaPostDraft>, hiddenSet: Set<String>) =
        presentingReposts(
            list, originals, repostOrigins::cached,
            isHidden = { it in hiddenSet },
            repostedByMe = { repostStore.contains(it) },
            bookmarkedByMe = { bookmarkStore.contains(it) },
        )

    /** A profile's Posts with its reposts drawn as X draws them (iOS 1d15c7e6 `presentedProfilePosts`). */
    fun presentingProfilePosts(list: List<KaPostDraft>): List<KaPostDraft> =
        presentReposts(list, _repostOriginals.value, muted.value + blocked.value)

    /**
     * Fetches the full copy of each post [list]'s reposts reposted that isn't held yet ([_repostOriginals]), four at a
     * time, so their rows show its own counts, poll and time (iOS 1d15c7e6 `fetchRepostOriginals`). A repost of a repost
     * is followed first; its post is fetched when [KaPostRepostOrigins.originsFound] goes up. A post that can't be read
     * keeps the copy built from the repost's quote, and is asked for again with the next change to the list.
     */
    private fun fetchRepostOriginals(list: List<KaPostDraft>) {
        val inList = HashSet<String>()
        for (post in list) if (!isPlainRepost(post)) post.remoteId?.let { inList.add(it) }
        val held = _repostOriginals.value
        val wanted = ArrayList<String>()
        for (post in list) {
            if (!isPlainRepost(post)) continue
            val quoted = post.quoted ?: continue
            val origin = repostOrigins.cached(quoted) ?: if (com.kachat.app.services.KaPostRepostOrigins.isPlainRepost(quoted)) {
                viewModelScope.launch { repostOrigins.original(quoted) }
                continue
            } else quoted
            val id = origin.remoteId
            if (id.isNullOrEmpty() || id in inList || id in held || id in repostOriginalsFetching || id in wanted) continue
            wanted.add(id)
        }
        if (wanted.isEmpty()) return
        repostOriginalsFetching.addAll(wanted)
        val account = myAddress()
        viewModelScope.launch {
            try {
                for (chunk in wanted.chunked(4)) {
                    val fetched = chunk.map { id ->
                        async {
                            id to try { kaPostsService.fetchPost(id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
                        }
                    }.awaitAll()
                    // the account changed under the fetch: its answers belonged to the old one
                    if (myAddress() != account) return@launch
                    val updated = LinkedHashMap(_repostOriginals.value)
                    for ((id, remote) in fetched) {
                        repostOriginalsFetching.remove(id)
                        if (remote == null || remote.id != id) continue
                        val mapped = mapRemotePost(remote) ?: continue
                        updated[id] = mapped
                    }
                    if (updated.size > REPOST_ORIGINALS_LIMIT) {
                        val drop = updated.keys.filter { it !in chunk }.take(updated.size - REPOST_ORIGINALS_LIMIT)
                        drop.forEach { updated.remove(it) }
                    }
                    if (updated != _repostOriginals.value) _repostOriginals.value = updated
                }
            } finally {
                repostOriginalsFetching.removeAll(wanted.toSet())
            }
        }
    }

    private val _isLoadingFeed = MutableStateFlow(false)
    val isLoadingFeed: StateFlow<Boolean> = _isLoadingFeed.asStateFlow()

    private val _feedError = MutableStateFlow<String?>(null)
    val feedError: StateFlow<String?> = _feedError.asStateFlow()
    /** A KaPosts action that failed after its countdown (delete, edit), shown as an alert (iOS
     *  fae6686 `actionError`). These used to go into feedError, which shows only on an empty
     *  feed, so they were silent. */
    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()
    fun clearActionError() { _actionError.value = null }

    // MARK: - Local stores (follow/mute/block survive relaunch; on-chain follow txs mirror them)

    /**
     * The ACTIVE account's follow set, re-keyed on every account switch. The persisted key is
     * scoped by wallet address (see AppSettingsRepository) and flatMapLatest swaps to the new
     * account's key the moment activeAddressFlow moves, so no in-memory follow state can
     * survive a switch - the old global key made every account on the device (fresh ones
     * included) share one follow set.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val following: StateFlow<Set<String>> = walletManager.activeAddressFlow
        .flatMapLatest { address ->
            if (address == null) flowOf(emptySet<String>()) else settings.kapostsFollowing(address)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    // Mutes and blocks are per account too, swapped with the active address exactly like the
    // follow set; the pre-scoping lists are adopted by a device's only account (see
    // AppSettingsRepository.migrateLegacyKapostsModeration).
    @OptIn(ExperimentalCoroutinesApi::class)
    val muted: StateFlow<Set<String>> = walletManager.activeAddressFlow
        .flatMapLatest { address ->
            if (address == null) flowOf(emptySet<String>()) else {
                settings.migrateLegacyKapostsModeration(address, singleAccount = walletManager.getAllAccounts().size <= 1)
                settings.kapostsMuted(address)
            }
        }
        // Eagerly: screens that never collect it (the Notifications tab) still filter by it
        // (iOS `moderationStore.isHidden`), where a lazy flow sat at its empty start.
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    @OptIn(ExperimentalCoroutinesApi::class)
    val blocked: StateFlow<Set<String>> = walletManager.activeAddressFlow
        .flatMapLatest { address ->
            if (address == null) flowOf(emptySet<String>()) else {
                settings.migrateLegacyKapostsModeration(address, singleAccount = walletManager.getAllAccounts().size <= 1)
                settings.kapostsBlocked(address)
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    fun isHidden(address: String, mutedSet: Set<String> = muted.value, blockedSet: Set<String> = blocked.value): Boolean =
        address in mutedSet || address in blockedSet

    /** Session posts merged into the remote feed by time (deduped by remote id), muted/blocked
     *  authors dropped. They used to be stacked on top of the whole feed, which pinned a just-sent
     *  post above everything posted after it until the session ended (iOS 77c2a89). */
    private fun overlayLocal(
        local: List<KaPostDraft>,
        remote: List<KaPostDraft>,
        hiddenSet: Set<String>,
    ): List<KaPostDraft> {
        // A poll posted this session takes the server's counts, or other people's votes never
        // show on it (iOS merges `remote.poll` into the local card).
        val remotePolls = remote.mapNotNull { r -> r.remoteId?.let { id -> r.poll?.let { id to it } } }.toMap()
        val localWithPolls = if (remotePolls.isEmpty()) local else local.map { l ->
            val serverPoll = l.remoteId?.let(remotePolls::get)
            if (l.poll != null && serverPoll != null) l.copy(poll = serverPoll) else l
        }
        val combined = mergeNewestFirst(localWithPolls, remote.filter { r ->
            local.none { it.remoteId != null && it.remoteId == r.remoteId }
        })
        return combined.filter { it.posterAddress !in hiddenSet }
    }

    /**
     * Interleaves session posts into the remote feed, newest first. The remote list keeps the
     * server's order exactly (it is already reverse-chronological, and re-sorting it could shuffle
     * rows the server ordered by block); each local post goes in just above the first remote post
     * older than it. A local post older than the whole loaded window goes last (iOS 77c2a89).
     */
    internal fun mergeNewestFirst(local: List<KaPostDraft>, remote: List<KaPostDraft>): List<KaPostDraft> {
        if (local.isEmpty()) return remote
        val localSorted = local.sortedByDescending { it.timestamp }
        val merged = ArrayList<KaPostDraft>(localSorted.size + remote.size)
        var li = 0
        for (post in remote) {
            while (li < localSorted.size && localSorted[li].timestamp >= post.timestamp) {
                merged.add(localSorted[li])
                li++
            }
            merged.add(post)
        }
        while (li < localSorted.size) merged.add(localSorted[li++])
        return merged
    }

    /** The global stream as rendered: backs the Feed and Popular tabs. */
    val visiblePosts: StateFlow<List<KaPostDraft>> = combine(
        _localPosts, _globalPosts, combine(muted, blocked) { m, b -> m + b }, repostPresentationInputs,
    ) { local, remote, hiddenSet, originals ->
        // reposts drawn as the posts they reposted (iOS 1d15c7e6 `presentingReposts`)
        presentReposts(overlayLocal(local, remote, hiddenSet), originals, hiddenSet)
    }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * The Following stream as rendered. get-contents-following is already scoped to the on-chain
     * follow graph; the local follow set is applied on top (it is what the Follow buttons write,
     * and the indexer lags behind it), which is exactly the shrinkage the fetch loop measures.
     */
    val visibleFollowingPosts: StateFlow<List<KaPostDraft>> = combine(
        _localPosts, _followingPosts, combine(muted, blocked) { m, b -> m + b }, following, repostPresentationInputs,
    ) { local, remote, hiddenSet, followingSet, originals ->
        // reposts drawn as the posts they reposted, after the filter: here the reposter is who you follow
        // (iOS 1d15c7e6 `presentingReposts`)
        presentReposts(overlayLocal(local, remote, hiddenSet).filter { it.posterAddress in followingSet }, originals, hiddenSet)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * One tab's rows. Pure, so the pager can render the neighbouring pages without them having to
     * be the selected tab. Popular re-sorts the global set rather than reading its own endpoint.
     */
    fun feedFor(
        tab: FeedTab,
        globalVisible: List<KaPostDraft>,
        followingVisible: List<KaPostDraft>,
    ): List<KaPostDraft> = when (tab) {
        FeedTab.FOLLOWING -> followingVisible
        FeedTab.FEED -> globalVisible
        // Every interaction counts - a post people argue with is popular in the same sense a post
        // people like is - including comments, which the cell already shows but the old ordering
        // ignored entirely. Ties break by recency so the many equal-scoring posts deep in the
        // window keep a stable order instead of the sort's whim.
        //
        // Scored once per post rather than once per comparison: the ranking window is 300 posts
        // deep, so a comparator that recomputes the score would call it a couple of thousand
        // times, and a tab tap composes this page mid-animation.
        FeedTab.POPULAR -> globalVisible
            .map { it to popularityScore(it) }
            .sortedWith(
                compareByDescending<Pair<KaPostDraft, Int>> { it.second }
                    .thenByDescending { it.first.timestamp }
            )
            .map { it.first }
    }

    /** Popular's row order while its sweep runs (post ids, as on screen when it started). Read
     *  and written only inside [popularPosts]' combine. */
    @Volatile private var popularFrozenOrder: List<String>? = null
    /** What [popularPosts] last produced: the order a sweep starting now freezes. */
    @Volatile private var lastPopularResult: List<KaPostDraft> = emptyList()

    /** The Popular tab's rows: [visiblePosts] re-scored and re-sorted off the main thread, so a
     *  tab tap or a stream tick never ranks 300 posts during composition. */
    //
    // While the sweep pulls older pages, Popular keeps the order it has: re-ranking after each
    // page reshuffled the list under the reader, which looked like the tab reloading. It re-ranks
    // once when the sweep ends. Only the ORDER is kept, never the posts themselves: each pass
    // maps the frozen ids through the current posts, so a like or delete acts on the live post
    // and a muted or blocked author still leaves (iOS b78fdb0 `FeedMemo.frozenOrder`).
    val popularPosts: StateFlow<List<KaPostDraft>> = combine(visiblePosts, _isDeepeningPopular) { posts, sweeping ->
        val ranked = feedFor(FeedTab.POPULAR, posts, emptyList())
        val result = if (sweeping) {
            val order = popularFrozenOrder
                ?: lastPopularResult.takeIf { it.isNotEmpty() }?.map { it.id }?.also { popularFrozenOrder = it }
            if (order != null) inFrozenOrder(order, ranked) else ranked
        } else {
            popularFrozenOrder = null
            ranked
        }
        lastPopularResult = result
        result
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())


    /** [current] (the live, filtered posts) laid out in [order]: posts that have gone (deleted,
     *  muted, blocked) drop out, and any not in [order] follow at the end in their own order
     *  (iOS `inFrozenOrder`). */
    private fun inFrozenOrder(order: List<String>, current: List<KaPostDraft>): List<KaPostDraft> {
        val byId = HashMap<String, KaPostDraft>(current.size)
        for (post in current) byId.putIfAbsent(post.id, post)
        val placed = HashSet<String>(current.size)
        val result = ArrayList<KaPostDraft>(current.size)
        for (id in order) {
            val post = byId[id] ?: continue
            if (placed.add(id)) result.add(post)
        }
        for (post in current) if (post.id !in placed) result.add(post)
        return result
    }

    // MARK: - New posts waiting

    /**
     * Posts that arrived since the feed was last loaded, held back rather than inserted.
     *
     * Splicing new rows in under a reader moves everything they were looking at. Holding them and
     * offering them is better: nothing shifts until the reader asks, and the count tells them
     * whether it is worth asking.
     */
    private val _pendingNewPosts = MutableStateFlow<List<KaPostDraft>>(emptyList())
    val pendingNewPosts: StateFlow<List<KaPostDraft>> = _pendingNewPosts.asStateFlow()

    /** More than a page arrived, so splicing the pending posts in would leave a hole below them:
     *  the pill refreshes the feed instead (iOS ee5ec98). */
    private var pendingNewPostsHaveGap = false

    /** The feed source not on screen's new-posts pill, as it was left, by [feedKey]: switching
     *  Following <-> Feed brings it back with its posts and paging (iOS 01f71184 P1
     *  `stashedFeeds`). Posts and paging are already kept per source here. */
    private val stashedPendingNewPosts = HashMap<String, Pair<List<KaPostDraft>, Boolean>>()

    private var checkingForNewPosts = false

    /**
     * How often the visible feed asks whether anything newer exists. One page, and only while the
     * feed is on screen - the same cadence as the app's other fallback polls, chosen so a social
     * feed still feels current without becoming a background data drain on cellular.
     */
    val newPostsCheckIntervalMs = 60_000L

    /**
     * Asks whether anything newer than the loaded feed exists, without touching what is on screen.
     *
     * Deliberately page ONE only: this answers "is there anything new", not "fetch everything I
     * missed" - pulling the gap in full would be a lot of requests for a yes/no question, and
     * showing the posts refreshes properly anyway.
     */
    fun checkForNewPosts(tab: FeedTab = _selectedFeed.value) {
        if (checkingForNewPosts) return
        // The feed's poll loop survives backgrounding (the screen is still composed), so this is
        // the foreground half of the promise: no network from a feed nobody is looking at. The
        // next tick after resume picks it up (iOS gates on applicationState).
        val lifecycle = androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle
        if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return
        val key = feedKey(tab)
        if (pagingState(key).isLoadingMore || _isLoadingFeed.value) return
        val known = feedFlow(tab).value.mapNotNull { it.remoteId }.toSet()
        if (known.isEmpty()) return
        // The feed the answer is compared against: an account switch or a refresh during the
        // fetch replaces it, and the whole old page would then read as new (iOS
        // KaPostsView.swift `source == loadedFeedSource, !feedPage.isLoading`).
        val generation = generations[key]
        // An account change while this is out: what it found belongs to a feed that is gone
        // (iOS f954738 `feedPage.epoch`).
        val account = myAddress()

        checkingForNewPosts = true
        viewModelScope.launch {
            try {
                val page = fetchFeedPage(tab, null)
                if (tab != _selectedFeed.value) return@launch
                if (generations[key] != generation || myAddress() != account) return@launch
                if (_isLoadingFeed.value || pagingState(key).isLoadingMore) return@launch
                val hidden = muted.value + blocked.value
                val fresh = page.items
                    .filterNot { it.id in known }
                    .mapNotNull { mapRemotePost(it) }
                    .filterNot { it.posterAddress in hidden }
                if (fresh.isNotEmpty()) {
                    pendingNewPostsHaveGap = page.hasMore && page.items.none { it.id in known }
                    _pendingNewPosts.value = fresh
                }
            } catch (e: Exception) {
                // Silent: it is a background question, and the feed on screen is still usable.
                Log.w(TAG, "New-post check failed", e)
            } finally {
                checkingForNewPosts = false
            }
        }
    }

    /** Splices the held posts in at the top, on request. */
    fun showPendingNewPosts(tab: FeedTab = _selectedFeed.value) {
        val pending = _pendingNewPosts.value
        if (pending.isEmpty()) return
        // The whole page was new: posts between it and the feed were never fetched (iOS ee5ec98).
        if (pendingNewPostsHaveGap) {
            pendingNewPostsHaveGap = false
            viewModelScope.launch { loadFeed(tab) }
            return
        }
        val flow = feedFlow(tab)
        val known = flow.value.mapNotNull { it.remoteId }.toSet()
        val additions = pending.filter { it.remoteId == null || it.remoteId !in known }
        flow.value = additions + flow.value
        _pendingNewPosts.value = emptyList()
    }

    private fun clearPendingNewPosts() {
        _pendingNewPosts.value = emptyList()
        pendingNewPostsHaveGap = false
    }

    // MARK: - On-device post translation

    /**
     * Per-post translation state, keyed by the post's remote id (its txid) so a translation
     * survives the feed being re-sorted or re-paged; local session posts key by their local id.
     */
    private val _translations = MutableStateFlow<Map<String, PostTranslationService.TranslationState>>(emptyMap())
    val translations: StateFlow<Map<String, PostTranslationService.TranslationState>> = _translations.asStateFlow()

    /** Posts the reader flipped back to the original. Separate from [_translations] so toggling
     *  back and forth never re-runs the translation. */
    private val _showingOriginal = MutableStateFlow<Set<String>>(emptySet())
    val showingOriginal: StateFlow<Set<String>> = _showingOriginal.asStateFlow()

    /**
     * Posts we have decided ARE worth offering a Translate link for. Language identification is
     * async, so the cell cannot ask the question inline while rendering; it calls
     * [considerTranslation] once per post and this set drives the affordance when the answer
     * arrives. Posts already in the reader's language simply never appear here.
     */
    private val _translatable = MutableStateFlow<Map<String, String>>(emptyMap())
    val translatable: StateFlow<Map<String, String>> = _translatable.asStateFlow()

    private val considered = mutableSetOf<String>()

    /** The reader language every entry in [considered] and [_translatable] was decided under.
     *  Settings > Language recreates the Activity but not this ViewModel, so without this a reader
     *  who switches language keeps the previous language's offers for the rest of the session. */
    private var consideredLanguage: String? = null

    /**
     * Stable per-post key: the txid where there is one, else the local id. An edited post adds a
     * hash of its current text: keyed by txid alone, a translation made before the edit kept
     * showing over the new text. The text rather than the edit time, since this phone's own copy
     * and the indexer's carry different times for the same edit. (States live in memory only, so
     * a per-run hash is enough; iOS 369794e.)
     */
    fun translationKey(post: KaPostDraft): String {
        val base = post.remoteId ?: post.id
        if (post.editedAt == null) return base
        return base + "#" + post.text.hashCode().toString(36)
    }

    /** Identifies the post's language once, and records it if it is worth offering to translate. */
    fun considerTranslation(post: KaPostDraft) {
        val language = translationService.targetLanguage()
        if (language != consideredLanguage) {
            // what was translated into the old language goes too (iOS 75f61141, audit 2026-12-20: a post read before stayed in it)
            if (consideredLanguage != null) resetTranslations()
            consideredLanguage = language
            considered.clear()
            _translatable.value = emptyMap()
        }
        val key = translationKey(post)
        if (!considered.add(key)) return
        // Off the main thread: the URL and mention passes over the whole post and the language
        // check ran on it for every row (audit M11).
        viewModelScope.launch(Dispatchers.Default) {
            val source = translationService.detectLanguage(post.text) ?: return@launch
            // Pass the source we already have: canOfferTranslation would otherwise identify the
            // same text a second time.
            if (!translationService.canOfferTranslation(post.text, source)) return@launch
            // the language may have changed meanwhile: that cleared what was considered for it
            if (translationService.targetLanguage() != language) return@launch
            _translatable.update { it + (key to source) }
        }
    }

    fun translatePost(post: KaPostDraft) {
        val key = translationKey(post)
        val source = _translatable.value[key] ?: return
        _showingOriginal.value = _showingOriginal.value - key
        // A second tap while one is in flight must not start a second request.
        if (_translations.value[key] == PostTranslationService.TranslationState.Translating) return
        _translations.value = _translations.value + (key to PostTranslationService.TranslationState.Translating)
        viewModelScope.launch {
            val next = try {
                // An edited post's key isn't its bare txid. The server caches by txid for good, so
                // it would answer with the text before the edit: sent with no id, it is translated
                // fresh, uncached, until the server keys its cache by edit too (iOS 369794e).
                val result = translationService.translate(post.text, post.remoteId?.takeIf { it == key })
                PostTranslationService.TranslationState.Translated(
                    text = result.text,
                    // The server's detection is what the line reports; our local guess only
                    // decides whether to offer the link at all. No source from the server reads
                    // as "another language" rather than a guess stated as fact (iOS).
                    sourceName = result.sourceLanguage?.let { translationService.displayName(it) }
                        ?: com.kachat.app.util.tr(com.kachat.app.R.string.s57_another_language),
                )
            } catch (e: PostTranslationService.TranslationException) {
                Log.w(TAG, "Translation failed", e)
                // A terminal answer is stated, not offered as a retry: tapping again gets it back.
                if (e.terminal) PostTranslationService.TranslationState.Unavailable(e.readerMessage)
                else PostTranslationService.TranslationState.Failed
            } catch (e: Exception) {
                Log.w(TAG, "Translation failed", e)
                PostTranslationService.TranslationState.Failed
            }
            _translations.value = _translations.value + (key to next)
        }
    }

    fun showOriginal(post: KaPostDraft) {
        _showingOriginal.value = _showingOriginal.value + translationKey(post)
    }

    fun showTranslation(post: KaPostDraft) {
        _showingOriginal.value = _showingOriginal.value - translationKey(post)
    }

    /** The text a cell should render: the translation unless there is none yet, it failed, or the
     *  reader asked for the original back. */
    fun displayText(
        post: KaPostDraft,
        state: PostTranslationService.TranslationState?,
        showingOriginal: Boolean,
    ): String = if (state is PostTranslationService.TranslationState.Translated && !showingOriginal) {
        state.text
    } else {
        post.text
    }

    private fun resetTranslations() {
        _translations.value = emptyMap()
        _showingOriginal.value = emptySet()
        _translatable.value = emptyMap()
        considered.clear()
    }

    /** KaPosts came on screen: re-read what the translation service can serve (iOS onAppear). */
    fun refreshTranslationLanguages() {
        viewModelScope.launch { translationService.refreshSupportedLanguages() }
    }

    // MARK: - Composer fee estimate (Settings > Show Fee Estimate)

    val showFeeEstimate: StateFlow<Boolean> = settings.showFeeEstimate
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * What a post of [text] would cost, in sompi, for the composer's "Est. fee" line. Sized off
     * the real payload shape (dummy pubkey and signature of the real fixed lengths, marker
     * included, no mentions) with the typical single input and the single self output a
     * zero-amount self-send actually has - mirrors iOS's KaPostsAPIClient.estimatePostFee.
     */
    fun estimatePostFeeSompi(text: String): Long? {
        val b64 = com.kachat.app.util.KaPostsProtocol.b64(com.kachat.app.util.KaPostsProtocol.KACHAT_MARKER + text)
        val payload = com.kachat.app.util.KaPostsProtocol.postPayload(
            pubkey = "0".repeat(66), signature = "0".repeat(128), b64Message = b64, mentionsJson = "[]",
        )
        // No fee for a post no node would take (iOS 369794e).
        if (!KaPostsService.payloadFitsOneTransaction(payload)) return null
        val mass = com.kachat.app.util.KaspaMass.calculateMass(
            numInputs = 1,
            outputScriptLens = listOf(34),
            payloadSize = payload.toByteArray(Charsets.UTF_8).size,
        )
        return com.kachat.app.util.KaspaMass.calculateFee(mass, null)
    }

    // MARK: - Toasts + undo scheduler

    /** Transient confirmation that an on-chain action landed, with a link to the tx. */
    data class ActionToast(
        val id: String = UUID.randomUUID().toString(),
        val message: String,
        val txId: String,
        /** Something didn't go through: the warning mark instead of the check (iOS ee5ec98). */
        val isFailure: Boolean = false,
    )

    private val _actionToast = MutableStateFlow<ActionToast?>(null)
    val actionToast: StateFlow<ActionToast?> = _actionToast.asStateFlow()

    /** 5-second undo window for a just-composed post/quote. */
    data class UndoToast(
        val key: String,
        val postId: String,
        val deadlineMs: Long,
        val label: String,
        /**
         * What was typed, so Undo can hand it back rather than throw it away.
         *
         * The five seconds exist for the moment you spot a typo as the toast appears. Undoing
         * and losing the text means retyping it, which is a worse outcome than the mistake.
         * Null for the reactions (like / dislike / repost) - nothing was composed.
         */
        val draftText: String? = null,
        /** The post a quote was aimed at, so Undo reopens the quote composer still on it. Kept
         *  whole (iOS `quoteTarget`): looked up by id it may have left memory, and the composer
         *  would reopen as a plain post. */
        val quoteTarget: KaPostDraft? = null,
        /**
         * Every segment of a thread, in order, so Undo rebuilds the whole chain and not just
         * its first post. The composer submits `threadSegments + [current text]`, so restoring
         * splits it back that way.
         */
        val draftSegments: List<String>? = null,
        /** The post a reply answers, so Undo reopens the composer still pointed at it. Kept
         *  whole (iOS ee5ec98): the reply has already left its tree by then. */
        val replyParent: KaPostDraft? = null,
        /** An undone new poll's options, so its composer reopens as the poll it was (iOS
         *  2c9e1ec). */
        val pollOptions: List<String>? = null,
    )

    /** A draft handed back by Undo, for whichever composer is about to reopen. */
    data class RestoredDraft(
        val text: String,
        val quoteTarget: KaPostDraft?,
        val isComment: Boolean,
        /** Segments to stack ABOVE [text] in the composer; empty for a single post. */
        val threadSegments: List<String> = emptyList(),
        /** For a comment: the post it was answering. */
        val commentParent: KaPostDraft? = null,
        /** An undone poll's options: the composer reopens with Poll on and these filled in. */
        val pollOptions: List<String> = emptyList(),
    )

    private val _restoredDraft = MutableStateFlow<RestoredDraft?>(null)
    val restoredDraft: StateFlow<RestoredDraft?> = _restoredDraft.asStateFlow()

    /** Consumed by the UI once it has reopened the composer with it. */
    fun clearRestoredDraft() { _restoredDraft.value = null }

    /** One per held action, each with its own Undo, oldest first (iOS ee5ec98). */
    private val _undoToasts = MutableStateFlow<List<UndoToast>>(emptyList())
    val undoToasts: StateFlow<List<UndoToast>> = _undoToasts.asStateFlow()

    /** No cool down: the action goes at once, so there is nothing to undo. */
    private fun showUndoToast(toast: UndoToast) {
        if (!cooldownEnabled.value) return
        _undoToasts.value = _undoToasts.value.filterNot { it.key == toast.key } + toast
    }

    /** Fire deadline (epoch ms) per pending action key - cells read this to render countdowns. */
    private val _undoDeadlines = MutableStateFlow<Map<String, Long>>(emptyMap())
    val undoDeadlines: StateFlow<Map<String, Long>> = _undoDeadlines.asStateFlow()

    private val undoJobs = mutableMapOf<String, Job>()

    /** KaPost Settings > Cool down before post: off, [scheduleUndoable] runs the action at once
     *  and no Undo toast shows (iOS KaPosts 4c0d5a8 `KaPostsActionScheduler.cooldownEnabled`). */
    private val cooldownEnabled = settings.kaPostsCooldownEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private fun scheduleUndoable(key: String, action: suspend () -> Unit) {
        cancelUndoable(key)
        if (!cooldownEnabled.value) {
            viewModelScope.launch { action() }
            return
        }
        _undoDeadlines.value = _undoDeadlines.value + (key to System.currentTimeMillis() + UNDO_DELAY_MS)
        // The account it was armed under: a switch inside the five seconds must never let it
        // submit (and sign) as the new account. The switch collector in init cancels it too.
        val armedFor = walletManager.activeAddressFlow.value
        undoJobs[key] = viewModelScope.launch {
            delay(UNDO_DELAY_MS)
            _undoDeadlines.value = _undoDeadlines.value - key
            undoJobs.remove(key)
            if (walletManager.activeAddressFlow.value != armedFor) return@launch
            // Posts switched off during the countdown: nothing of it goes on chain (iOS audit
            // 2026-11-29). The feature collector in init drops it too; this covers a race with it.
            if (!com.kachat.app.ui.KaPostsFeature.isEnabled) {
                heldPosts.abandon(key.substringAfter(':'))
                return@launch
            }
            action()
        }
    }

    /**
     * Posts switched off (Settings > Customization > Kaspa Hub): every like, repost, post or edit
     * still in its 5 s countdown is dropped unsent, as Undo would drop it (iOS audit 2026-11-29
     * `KaPostsActionScheduler.cancelAll` on `KaPostsFeature.didChange`). A post or reply keeps
     * its words as a draft rather than in a composer nobody is looking at.
     */
    private fun dropCountdownsForPostsOff() {
        val toasts = _undoToasts.value
        for (toast in toasts) {
            undoJobs.remove(toast.key)?.cancel()
            when {
                toast.key.startsWith("post:") -> _localPosts.value = _localPosts.value.filterNot { it.id == toast.postId }
                toast.key.startsWith("comment:") -> removeReplyEverywhere(toast.postId)
                toast.key.startsWith("delete:") -> mutateEverywhere(toast.postId) { it.copy(pendingDeletion = false) }
                toast.key.startsWith("edit:") -> pendingEditOriginals.remove(toast.postId)?.let { (text, editedAt) ->
                    mutateEverywhere(toast.postId) { it.copy(text = text, editedAt = editedAt, deliveryStatus = KaPostDraft.Delivery.SENT) }
                }
            }
            if (toast.key.startsWith("post:") || toast.key.startsWith("comment:")) heldPosts.saveAsDraft(toast.postId)
        }
        // Held actions with no toast of their own (a like, a repost) simply never happen.
        abandonCountdowns()
        undoJobs.values.forEach { it.cancel() }
        undoJobs.clear()
        _undoDeadlines.value = emptyMap()
        _undoToasts.value = emptyList()
    }

    /** Tapping the in-icon countdown (or Undo on the toast) cancels before submit. */
    fun cancelUndoable(key: String) {
        undoJobs.remove(key)?.cancel()
        _undoDeadlines.value = _undoDeadlines.value - key
    }

    /** The same capsule the in-app actions use, for a tip that went out without a sheet. */
    fun showTipToast(message: String, txId: String, isFailure: Boolean = false) = showActionToast(message, txId, isFailure)

    /** The on-chain confirmation for ~4 s, or what didn't go through for ~6 s (a reason takes
     *  longer to read, iOS b78fdb0). [message] is shown as given, so callers pass it already
     *  localized. */
    private fun showActionToast(message: String, txId: String, isFailure: Boolean = false) {
        val toast = ActionToast(message = message, txId = txId, isFailure = isFailure)
        _actionToast.value = toast
        viewModelScope.launch {
            delay(if (isFailure) 6_000 else 4_000)
            if (_actionToast.value?.id == toast.id) _actionToast.value = null
        }
    }

    /** "<what failed>: <why>", for a failure toast. [action] is already localized; the colon and
     *  its spacing come from the translation (iOS b78fdb0 `failureText`, "%@: %@"). */
    private fun failureText(action: String, e: Exception): String =
        appContext.getString(R.string.feed54_failure_format, action, UserFacingError.message(e, "Something went wrong"))

    /** A shared/linked post that nothing could resolve: the same capsule, with the explorer link
     *  so the reader can at least see the transaction (iOS). */
    fun showPostNotFound(txId: String, isGone: Boolean = false) {
        showActionToast(appContext.getString(if (isGone) R.string.s57_post_gone else R.string.feed54_post_not_found), txId)
    }

    /** Memory, then the indexer, then the chain - the order every reopened draft resolves its
     *  reply or quote target in (iOS draftComposer). */
    suspend fun resolveAnyPost(txId: String): KaPostDraft? =
        findPostByRemoteId(txId) ?: lookUpPost(txId).post

    /** Coming back to the tab keeps the pages already scrolled in, and the reader's place with
     *  them: page one of the selected feed is pulled only when nothing is loaded or it is over
     *  five minutes old, otherwise just the newer posts are looked for (iOS c18fb77). */
    fun loadFeedIfNeeded() {
        val tab = _selectedFeed.value
        val key = feedKey(tab)
        if (!surfaceLoaded(key) || feedFlow(tab).value.isEmpty() || !isLoadFresh(pageOneLoadedAt[key] ?: 0L) ||
            pageOneMissing(pagingState(key))
        ) {
            // A load from page one starts Popular's sweep itself once it is in.
            viewModelScope.launch { loadFeed(tab) }
        } else {
            checkForNewPosts(tab)
            // Popular ranked in the background (on Wi-Fi, or with Popular open), so switching to
            // it shows the finished order (iOS b78fdb0).
            deepenPopularRanking()
        }
    }

    // MARK: - Identity chain (contact alias > .kachat name > shortened address)

    /** Address -> locally-set contact alias; always wins over the .kachat name. */
    val contactAliases: StateFlow<Map<String, String>> = chatRepository.getContacts()
        .map { contacts -> contacts.mapNotNull { c -> c.alias?.takeIf { it.isNotBlank() }?.let { c.id to it } }.toMap() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** A saved contact's photo carried in the backup, the avatar fallback after the .kachat
     *  avatar - iOS `KNSAvatarView(contactAddress:)`. */
    data class ContactPhoto(val backupPhotoBase64: String?)

    val contactPhotos: StateFlow<Map<String, ContactPhoto>> = chatRepository.getContacts()
        .map { contacts ->
            contacts.mapNotNull { c ->
                if (c.backupPhotoBase64.isNullOrBlank()) null
                else c.id to ContactPhoto(c.backupPhotoBase64)
            }.toMap()
        }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    // ------------------------------------------------------------------
    // Search
    //
    // CLIENT-SIDE, because the K indexer has no search endpoint - every route it has is a feed
    // or a lookup by id (see KAPOSTS_INDEXER.md). So this pages the global feed and filters what
    // comes back, which has one honest consequence the UI states rather than hides: it searches
    // as far back as it has paged, not the whole chain.
    //
    // People are derived from the AUTHORS of the posts it scans, which is what makes "only
    // people who have posted at least once" true by construction rather than by a filter that
    // could be wrong: an address is only ever offered because a post of theirs was read.
    // ------------------------------------------------------------------

    /** One person in the People results, with how many of their scanned posts matched. */
    data class SearchPerson(val address: String, val postCount: Int)

    /** An author's K pubkey, from any of their scanned posts (iOS 2da301f): the profile needs it
     *  to load their posts, replies and follower counts, and to follow on chain. */
    fun searchAuthorPubkey(address: String): String? =
        _searchScanned.value.firstOrNull { it.posterAddress == address && !it.posterPubkey.isNullOrEmpty() }?.posterPubkey

    private val _searchScanned = MutableStateFlow<List<KaPostDraft>>(emptyList())
    /** How many posts the search has read so far - shown so "nothing found" is honest. */
    val searchScannedCount: StateFlow<Int> =
        _searchScanned.map { it.size }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private var searchCursor: String? = null
    private val _searchHasMore = MutableStateFlow(true)
    val searchHasMore: StateFlow<Boolean> = _searchHasMore.asStateFlow()
    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()
    /** The last read of older posts failed (iOS loadFailed): the footer says so. */
    private val _searchLoadFailed = MutableStateFlow(false)
    val searchLoadFailed: StateFlow<Boolean> = _searchLoadFailed.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    fun setSearchQuery(value: String) { _searchQuery.value = value }

    /** Posts matching the query, by their text OR their author's name - so searching a person
     *  finds their posts without having to switch tabs to find them first. */
    val searchPostResults: StateFlow<List<KaPostDraft>> =
        combine(_searchScanned, _searchQuery, combine(muted, blocked) { m, b -> m + b }) { scanned, query, hidden ->
            val needle = query.trim().lowercase()
            if (needle.isEmpty()) return@combine emptyList()
            // One pass: each author's name is looked up once, not once per post (iOS f954738
            // `recomputeResults`), and each post's text was lowercased once, when it was read.
            val nameHits = HashMap<String, Boolean>()
            val lowered = searchLowercasedText
            scanned.filter { post ->
                post.posterAddress !in hidden &&
                    ((lowered[post.id] ?: post.text.lowercase()).contains(needle) ||
                        nameHits.getOrPut(post.posterAddress) { searchNameMatches(post.posterAddress, needle) })
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Each scanned post's text, lowercased once when it is read rather than on every search
     *  (iOS f954738 `lowercasedText`). Replaced whole, never mutated, so a search pass reads one
     *  consistent map. */
    @Volatile
    private var searchLowercasedText: Map<String, String> = emptyMap()

    /** Authors of scanned posts whose name or address matches, busiest on this term first. */
    val searchPeopleResults: StateFlow<List<SearchPerson>> =
        combine(_searchScanned, _searchQuery, combine(muted, blocked) { m, b -> m + b }) { scanned, query, hidden ->
            val needle = query.trim().lowercase()
            if (needle.isEmpty()) return@combine emptyList()
            // Each author's name is looked up once, not again inside the sort (iOS f954738).
            val names = HashMap<String, String>()
            fun name(address: String) = names.getOrPut(address) { posterDisplayName(address) }
            scanned.asSequence()
                .filter { it.posterAddress.isNotEmpty() && it.posterAddress !in hidden }
                .groupingBy { it.posterAddress }
                .eachCount()
                .filter { (address, _) ->
                    searchNameMatches(address, needle) || address.lowercase().contains(needle)
                }
                .map { (address, count) -> SearchPerson(address, count) }
                .sortedWith(compareByDescending<SearchPerson> { it.postCount }
                    .thenBy { name(it.address) })
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * Whether the search [needle] finds this author by name. A `.kachat` name matches in either
     * form: its label ("alice", as shown) or written out
     * ("alice.kachat"). The ending on its own doesn't count, or "kachat" would find every named
     * author (iOS 369794e `nameMatches`).
     */
    private fun searchNameMatches(address: String, needle: String): Boolean {
        val shown = posterDisplayName(address)
        val rawLabel = com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(address)?.label
            ?.takeIf { it.isNotEmpty() }
            ?: return shown.lowercase().contains(needle)
        val label = rawLabel.lowercase()
        if (label.contains(needle)) return true
        if (needle.contains('.') && "$label.kachat".contains(needle)) return true
        // A name given to the contact on this device is shown in its place, and searched too.
        if (shown == com.kachat.app.models.KachatNameLabel.display(rawLabel)) return false
        return shown.lowercase().contains(needle)
    }

    /** Bumped by an account switch ([resetSearch]): a page the old account asked for lands nowhere. */
    private var searchGeneration = 0

    /** Search belongs to the account that ran it: a switch starts it over (audit L9). */
    private fun resetSearch() {
        searchGeneration++
        searchLowercasedText = emptyMap()
        _searchScanned.value = emptyList()
        searchCursor = null
        _searchHasMore.value = true
        _searchLoadFailed.value = false
        _isSearching.value = false
    }

    /** Reads another stretch of the global feed into the searchable set. */
    fun searchLoadMore() {
        if (_isSearching.value || !_searchHasMore.value) return
        _isSearching.value = true
        val generation = searchGeneration
        viewModelScope.launch {
            try {
                val result = accumulate(
                    startCursor = searchCursor,
                    target = TARGET_NEW_ROWS,
                    seenIds = _searchScanned.value.mapNotNull { it.remoteId }.toSet(),
                    idOf = KPost::id,
                    map = { mapRemotePost(it) },
                    isVisible = { true },
                    fetch = { before -> kaPostsService.fetchGlobalFeedPage(PAGE_LIMIT, before) },
                )
                if (generation != searchGeneration) return@launch
                searchLowercasedText = searchLowercasedText + result.items.associate { it.id to it.text.lowercase() }
                _searchScanned.value = _searchScanned.value + result.items
                searchCursor = result.cursor
                _searchLoadFailed.value = result.error != null && result.items.isEmpty()
                _searchHasMore.value = if (result.error != null) true else result.hasMore
            } finally {
                if (generation == searchGeneration) _isSearching.value = false
            }
        }
    }

    fun posterDisplayName(address: String): String = posterName(
        address = address,
        alias = contactAliases.value[address],
        kachatName = if (address.isEmpty()) null else com.kachat.app.services.kachatnames.KachatNamesRegistry.kachatName(address),
        unknown = appContext.getString(R.string.unknown),
    )

    fun myAddress(): String? = try { walletManager.getAddress() } catch (_: Exception) { null }

    /** The open account, as it changes (Log Out, sign-in, import, a switch): drafts follow it
     *  (iOS f954738 `KaPostsDraftStore` follows `$currentWallet`). */
    val activeAddress: StateFlow<String?> = walletManager.activeAddressFlow

    // MARK: - Feed loading

    /** Feed and Popular share the global stream (and therefore one cursor); Following owns its own. */
    private fun feedKey(tab: FeedTab): String =
        if (tab == FeedTab.FOLLOWING) PAGE_FOLLOWING_FEED else PAGE_GLOBAL_FEED

    private fun feedFlow(tab: FeedTab): MutableStateFlow<List<KaPostDraft>> =
        if (tab == FeedTab.FOLLOWING) _followingPosts else _globalPosts

    private suspend fun fetchFeedPage(tab: FeedTab, before: String?) =
        if (tab == FeedTab.FOLLOWING) {
            kaPostsService.fetchFollowingFeedPage(PAGE_LIMIT, before)
        } else {
            kaPostsService.fetchGlobalFeedPage(PAGE_LIMIT, before)
        }

    /** Would this row actually render in [tab]? Mirrors the visible-feed flows exactly. */
    private fun isFeedRowVisible(tab: FeedTab, post: KaPostDraft): Boolean {
        if (isHidden(post.posterAddress)) return false
        return tab != FeedTab.FOLLOWING || post.posterAddress in following.value
    }

    /** A post's popularity score. See the ordering in [feedFor]. */
    private fun popularityScore(post: KaPostDraft): Int =
        post.likes + post.reposts + post.dislikes + commentCount(post)

    /**
     * Pulls the global feed until Popular has [POPULAR_RANKING_DEPTH] posts to rank, so its top
     * row is the most popular post in a real window of history rather than the most popular of
     * whatever page one happened to contain.
     *
     * Runs with Popular open, and in the background on Feed (both show the global feed) only on
     * an unmetered network ([popularSweepAllowed]), so on Wi-Fi Popular is usually ranked before
     * it is opened. Following, leaving the Feed tab or this screen, a refresh or an account change
     * stops it (checked between passes); a refresh starts it again. Feed is newest first, so the
     * older pages this adds land below the reader (iOS b78fdb0).
     */
    // MARK: - Load gates (iOS FeedLoadGates)
    //
    // Session bookkeeping for the loads that are worth NOT repeating. Anything loaded from page
    // one within this window is current enough to search in place of re-fetching it - a reader's
    // scrolled pages survive a shared link - and Popular's deep sweep runs at most once per
    // window unless the feed was refreshed from page one in between.
    private val loadGateStaleAfterMs = 5 * 60_000L
    private var feedLoadedAt = 0L
    /** When each feed surface's page one last loaded (Feed/Popular share one; Following its own):
     *  coming back to the tab reloads only a stale one ([loadFeedIfNeeded]). */
    private val pageOneLoadedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var popularSweptAt = 0L
    private var myProfileLoadedAt = 0L
    /** When the Notifications tab last loaded on appearing ([loadNotificationsOnAppear]). */
    private var notificationsAppearedAt = 0L
    private var posterProfileLoaded: Pair<String, Long>? = null

    private fun isLoadFresh(at: Long): Boolean = at > 0L && System.currentTimeMillis() - at < loadGateStaleAfterMs

    /** Your profile's pages are recent, and from after your last post, delete or edit (iOS 33095ac). */
    private fun isMyProfileFresh(): Boolean =
        isLoadFresh(myProfileLoadedAt) && KaPostsService.ownActivityAt < myProfileLoadedAt

    private fun deepenPopularRanking() {
        if (!popularSweepAllowed()) return
        // One sweep at a time. A call that lands while one runs (a refresh mid-sweep) is kept and
        // run once that sweep stops, since the refresh threw away the window it was ranking.
        if (popularSweepRunning) {
            popularSweepRearmed = true
            return
        }
        // A heavily-filtered stretch of history never reaches the ranking depth, and without
        // this every return to the tab re-spent the full request budget chasing it.
        if (isLoadFresh(popularSweptAt)) return
        popularSweptAt = System.currentTimeMillis()
        popularSweepRunning = true
        _isDeepeningPopular.value = true
        popularSweepJob = viewModelScope.launch {
            try {
                // Stopped because the reader left (or Feed went onto a metered network): the
                // window isn't done, so the next visit carries on from the pages already in,
                // without waiting out the gate.
                if (runPopularSweep()) popularSweptAt = 0L
            } finally {
                popularSweepRunning = false
                _isDeepeningPopular.value = false
                if (popularSweepRearmed) {
                    popularSweepRearmed = false
                    viewModelScope.launch { deepenPopularRanking() }
                }
            }
        }
    }

    /** The sweep's passes. True when it stopped because it may no longer page
     *  ([popularSweepAllowed]) rather than because it finished. */
    private suspend fun runPopularSweep(): Boolean {
        val key = PAGE_GLOBAL_FEED
        var passes = 0
        while (_globalPosts.value.size < POPULAR_RANKING_DEPTH && passes < POPULAR_SWEEP_MAX_PASSES) {
            passes++
            // Following, the Feed tab or this screen left, or Feed on a metered network: stop.
            if (!popularSweepAllowed()) return true
            val generation = generations[key] ?: 0
            val state = pagingState(key)
            if (state.isLoadingMore || !state.hasMore || state.stalled || state.error != null || _isLoadingFeed.value) return false
            updatePaging(key) { it.copy(isLoadingMore = true, error = null) }
            val result = accumulate(
                startCursor = state.cursor,
                target = POPULAR_RANKING_DEPTH,
                seenIds = _globalPosts.value.mapNotNull { it.remoteId }.toSet(),
                maxRequests = POPULAR_SWEEP_REQUESTS_PER_PASS,
                idOf = KPost::id,
                map = { mapRemotePost(it) },
                isVisible = { isFeedRowVisible(FeedTab.POPULAR, it) },
                fetch = { before -> fetchFeedPage(FeedTab.POPULAR, before) },
            )
            // Tab switch, refresh or account change landed mid-pass: continuing would page a
            // feed the user has left.
            if (generations[key] != generation) return false
            if (result.items.isNotEmpty()) {
                _globalPosts.value = appendUnique(_globalPosts.value, result.items)
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    hasMore = if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                )
            }
            // A pass that added nothing (everything filtered out, or the fetch failed) would
            // otherwise spin against the same cursor.
            if (result.items.isEmpty() || result.error != null || !result.hasMore) return false
        }
        return false
    }

    /**
     * Whether Popular's sweep may page now: only while this view model's feed is on screen in the
     * Feed tab and showing the global feed. With Popular open it always may; on Feed (the same
     * posts, ranked in the background) only on Wi-Fi or another unmetered network, so opening
     * Feed on cellular never spends a sweep (iOS b78fdb0 `popularSweepAllowed`).
     */
    private fun popularSweepAllowed(): Boolean {
        if (!popularFeedOnScreen || !popularDockOnFeed) return false
        val tab = _selectedFeed.value
        if (tab == FeedTab.FOLLOWING) return false
        return tab == FeedTab.POPULAR || !meteredNetwork.isMetered
    }

    /** The Feed tab's feed came on screen or left it (iOS onAppear / onDisappear). Only the Feed
     *  tab's screen calls this, so the Profile's view model never sweeps. */
    fun setFeedOnScreen(onScreen: Boolean) {
        popularFeedOnScreen = onScreen
    }

    /** The dock's selected tab is (or isn't) Feed (iOS `KaPostsDockRouter.selectedTab`). */
    fun setDockOnFeed(onFeed: Boolean) {
        popularDockOnFeed = onFeed
    }

    /**
     * Selecting a tab no longer refetches it: pages already accumulated (and the scroll position
     * riding on them) must survive a swipe away and back. Only a never-loaded tab loads here; the
     * Refresh control is what resets to page one.
     */
    fun selectFeed(tab: FeedTab) {
        // The new-posts pill belongs to the source it was found for: Feed and Popular share the
        // global feed and keep it; Following <-> Feed sets it aside with its source and brings
        // back the other's, as it was left (iOS 01f71184 P1 `switchFeedSource`).
        val previousKey = feedKey(_selectedFeed.value)
        val key = feedKey(tab)
        val sourceChanged = key != previousKey
        if (sourceChanged) {
            stashedPendingNewPosts[previousKey] = _pendingNewPosts.value to pendingNewPostsHaveGap
            val saved = stashedPendingNewPosts.remove(key)
            _pendingNewPosts.value = saved?.first ?: emptyList()
            pendingNewPostsHaveGap = saved?.second ?: false
        }
        _selectedFeed.value = tab
        // Popular still needs its window deepened before its order is meaningful, and Feed ranks
        // it in the background on an unmetered network ([popularSweepAllowed] decides).
        when {
            !surfaceLoaded(key) -> viewModelScope.launch {
                loadFeed(tab)
                deepenPopularRanking()
            }
            // Back to a source left a moment ago: only the newer posts are looked for, as coming
            // back to the tab does. Gone stale (or empty): page one (iOS `FeedLoadGates.isFresh`).
            // A source whose page one never came in (a failed refresh) isn't fresh either: its
            // posts are an earlier load's (iOS audit 2026-11-29).
            sourceChanged && (feedFlow(tab).value.isEmpty() || !isLoadFresh(pageOneLoadedAt[key] ?: 0L) ||
                pageOneMissing(pagingState(key))) ->
                viewModelScope.launch {
                    loadFeed(tab)
                    deepenPopularRanking()
                }
            sourceChanged -> {
                checkForNewPosts(tab)
                deepenPopularRanking()
            }
            else -> deepenPopularRanking()
        }
    }

    /**
     * One-shot per session: rebuild the LOCAL follow set from the on-chain follow graph.
     * The local set is what every Follow button and the Following feed filter read, and it
     * lives only in DataStore — so an upgrade/reinstall that clears app data left users
     * "following 0 friends" with Follow buttons beside people they already follow on-chain.
     * A follow is removed only when a full read stops listing what the previous one listed, and
     * this session's own taps always win, so a just-tapped follow or unfollow the indexer hasn't
     * caught up on holds (iOS 369794e).
     */
    private var followingChainSyncStarted = false

    /** Addresses followed or unfollowed here this session, for the current account: their state
     *  here wins over a chain read that may not list the transaction yet (iOS 369794e). */
    private val followsToggledThisSession = java.util.Collections.synchronizedSet(HashSet<String>())

    /** The keys the chain's follow list named, by address (from the last sync): an unfollow
     *  signs the key the follow named. */
    @Volatile
    private var followChainKeys: Map<String, String> = emptyMap()

    fun syncFollowingFromChain() {
        if (followingChainSyncStarted) return
        followingChainSyncStarted = true
        // Capture the account being synced NOW. The whole sync stays pinned to it: pubkey is
        // verified against it and the merge writes into ITS scoped key, so an account switch
        // mid-flight can never import the old account's on-chain follows into the new one.
        val walletAddress = myAddress() ?: run { followingChainSyncStarted = false; return }
        viewModelScope.launch {
            try {
                val pubkey = kaPostsService.requesterPubkey()
                if (KaPostsService.kaspaAddressFromPubkey(pubkey) != walletAddress) {
                    // Wallet switched between capture and derivation - the switch collector in
                    // init re-arms the sync for the new account.
                    followingChainSyncStarted = false
                    return@launch
                }
                val chain = mutableSetOf<String>()
                val keys = mutableMapOf<String, String>()
                var complete = false
                var cursor: String? = null
                var pagesLeft = 10 // up to 10 pages of 100 — far beyond any real follow list (iOS)
                while (pagesLeft-- > 0) {
                    val page = kaPostsService.fetchFollowListPage(pubkey, followers = false, FOLLOW_PAGE_LIMIT, cursor)
                    page.items.forEach { user ->
                        KaPostsService.kaspaAddressFromPubkey(user.userPublicKey)?.let {
                            chain += it
                            keys[it] = user.userPublicKey
                        }
                    }
                    cursor = page.cursor
                    if (!page.hasMore || cursor == null) {
                        complete = true
                        break
                    }
                }
                // The account may have switched while the pages loaded; this graph belongs to the
                // one that asked for it (iOS).
                if (myAddress() != walletAddress) return@launch
                followChainKeys = keys
                // Read + write the CAPTURED account's scoped set (not following.value, which
                // tracks whatever account is active by the time the fetch loop finishes).
                // Only adding left an unfollow made on another device or in KaChat as
                // "Following" here for good. What the last full read listed and this one doesn't
                // was unfollowed elsewhere; a follow only ever on this phone was never listed,
                // so it stays. Only from a full read: a cut-off list proves nothing (iOS 369794e).
                val unfollowedElsewhere = if (complete) {
                    (followSync.lastChainList(walletAddress)?.let { last -> last - chain } ?: emptySet())
                        .also { followSync.setLastChainList(walletAddress, chain) }
                } else emptySet()
                // Merged inside one read-and-write, so a follow tapped while this ran isn't lost
                // (audit L8).
                settings.updateKapostsFollowing(walletAddress) { local ->
                    val merged = (local + chain).toMutableSet()
                    merged -= unfollowedElsewhere
                    // This session's own taps win: the chain may not list them yet.
                    for (address in followsToggledThisSession.toList()) {
                        if (address in local) merged += address else merged -= address
                    }
                    merged -= walletAddress
                    merged
                }
                submitPendingFollows(walletAddress, listedOnChain = chain)
            } catch (e: kotlinx.coroutines.CancellationException) {
                followingChainSyncStarted = false
                throw e
            } catch (e: Exception) {
                followingChainSyncStarted = false // network miss — retry on the next feed load
                Log.w(TAG, "Follow-set chain sync failed", e)
            }
        }
    }

    /** Puts waiting follows on chain once the person's key can be read from their posts (iOS
     *  369794e `submitPendingFollows`). */
    private suspend fun submitPendingFollows(walletAddress: String, listedOnChain: Set<String>) {
        for (address in followSync.pendingFollows(walletAddress).sorted()) {
            if (myAddress() != walletAddress) return
            // Unfollowed since, or on chain already (made elsewhere): nothing to send.
            if (address !in settings.kapostsFollowing(walletAddress).first() || address in listedOnChain) {
                followSync.setAwaitingKey(walletAddress, address, following = false)
                continue
            }
            val key = resolveKaPostsPubkey(address) ?: continue
            if (myAddress() != walletAddress || address !in settings.kapostsFollowing(walletAddress).first()) continue
            try {
                kaPostsService.submitFollow(true, key, expectedOwner = walletAddress)
                followSync.setAwaitingKey(walletAddress, address, following = false)
            } catch (e: com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed: never sent twice.
                followSync.setAwaitingKey(walletAddress, address, following = false)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Waiting follow submit failed", e)
            }
        }
    }

    /** Set once [startFeedWork] has run: this view model shows a feed. */
    @Volatile
    private var feedWorkStarted = false

    /** The @mentions of a post the scheduled store signs again (iOS 46bde0ad
     *  `rescheduleAfterLostCancel`, audit 2026-12-01-2 M5). */
    private val scheduledMentionResolver: suspend (String) -> List<String> = { mentionedPubkeys(it) }

    init {
        scheduledStore.mentionResolver = scheduledMentionResolver
        // Bookmarks and reposts are shared by every KaPostsViewModel (Feed and Profile): a change
        // made in one shows on every copy of the post in the others (iOS f954738).
        viewModelScope.launch {
            bookmarkStore.changes.collect { change ->
                mutateByRemoteId(change.postId) { it.copy(bookmarkedByMe = change.isOn) }
            }
        }
        viewModelScope.launch {
            repostStore.changes.collect { change ->
                // a plain repost's row stands for the post it reposted (iOS 217f59ed `repostSubject`)
                mutateWhere({ repostSubject(it, repostOrigins::cached)?.first == change.postId }) { post ->
                    if (post.repostedByMe == change.isOn) post
                    else post.copy(
                        repostedByMe = change.isOn,
                        reposts = (post.reposts + if (change.isOn) 1 else -1).coerceAtLeast(0),
                    )
                }
            }
        }
        viewModelScope.launch {
            // Posts switched off: nothing held in its countdown goes out (iOS audit 2026-11-29).
            com.kachat.app.ui.KaPostsFeature.enabled.collect { on -> if (!on) dropCountdownsForPostsOff() }
        }
        viewModelScope.launch {
            // Strictly per-account follow state, part 2: on an account switch, re-arm the
            // one-shot chain sync so the NEW account's on-chain follow graph is imported into
            // ITS scoped key on the next feed load (`following` above already swaps the
            // persisted key itself via flatMapLatest).
            walletManager.activeAddressFlow.drop(1).collect {
                followingChainSyncStarted = false
                followsToggledThisSession.clear()
                followChainKeys = emptyMap()
                // One account's reading history must not linger on screen under another's feed.
                resetTranslations()
                // Account switch: nothing loaded belongs to the new identity.
                resetLoadGates()
                resetSearch()
                // Nothing armed under the old account goes out as the new one: a pending
                // 5-second post, like or edit is dropped with its countdown and toast.
                // A post dropped in its countdown comes back as a draft when its account is
                // open again, not only after a cold start (audit L7).
                abandonCountdowns()
                // So are the failed, Not confirmed and still-going-out posts and threads: their
                // cards leave the screen below, so nothing this run can Retry them now, and kept
                // "active" they were skipped by recover until a cold start.
                abandonUnsentLocalPosts()
                undoJobs.values.forEach { it.cancel() }
                undoJobs.clear()
                _undoDeadlines.value = emptyMap()
                _undoToasts.value = emptyList()
                // Posts an earlier session of this account left unfinished are drafts now -
                // by a feed's view model only, not the Notifications tab's (iOS).
                if (feedWorkStarted) heldPosts.recover()
                pendingEditOriginals.clear()
                // Every list and cursor belongs to the old identity (K responses are decorated per
                // requester): drop them all and start over (iOS KaPostsView.swift onChange of the
                // wallet's address). In-flight pages are dropped too - their surface's generation
                // is gone, and a new one never reuses a number.
                loadMoreJobs.values.forEach { it.cancel() }
                loadMoreJobs.clear()
                popularSweepRearmed = false
                popularSweepJob?.cancel()
                generations.clear()
                // The old account's load no longer clears the spinner (its generation is gone),
                // so it ends here; the new account's first load turns it back on.
                _isLoadingFeed.value = false
                _paging.value = emptyMap()
                _localPosts.value = emptyList()
                _globalPosts.value = emptyList()
                _followingPosts.value = emptyList()
                _pendingNewPosts.value = emptyList()
                stashedPendingNewPosts.clear()
                _chainPosts.value = emptyList()
                pinnedOpenedIds.clear()
                _myProfilePosts.value = emptyList()
                _myProfileReplies.value = emptyList()
                _posterProfilePosts.value = emptyList()
                _posterProfileReplies.value = emptyList()
                posterProfilesBelow = emptyList()
                _repostOriginals.value = emptyMap()
                repostOriginalsFetching.clear()
                _notifications.value = emptyList()
            }
        }
        // One-time cleanup of the legacy GLOBAL follow set, which leaked one account's follows
        // into every other account on this device (fresh accounts started with them).
        viewModelScope.launch { settings.clearLegacyKapostsFollowing() }
    }

    override fun onCleared() {
        // The countdowns die with this view model: what they held becomes a draft at that
        // account's next recover rather than only after a cold start (audit L7).
        abandonCountdowns()
        if (scheduledStore.mentionResolver === scheduledMentionResolver) scheduledStore.mentionResolver = null
        super.onCleared()
    }

    /** Every post held behind a countdown that won't run now ([KaPostsHeldPostStore.abandon];
     *  a no-op for ids it doesn't hold, such as a like's). */
    private fun abandonCountdowns() {
        val ids = undoJobs.keys.map { it.substringAfter(':') } + _undoToasts.value.map { it.postId }
        ids.toSet().forEach { heldPosts.abandon(it) }
    }

    /** Every local post not on chain yet, in every list and comment tree, and every thread with
     *  segments left ([KaPostsHeldPostStore.abandon]; a no-op for ids it doesn't hold). */
    private fun abandonUnsentLocalPosts() {
        val ids = unsentPostIds(allPostLists().map { it.value } + _threadChains.value.values) + threadRemainders.keys
        ids.forEach { heldPosts.abandon(it) }
    }

    /**
     * The work only a view model that shows a feed does: the Feed and Profile tabs'
     * `KaPostsScreen` call it, the Notifications tab's own instance doesn't, so it never reloads
     * a feed or merges the chain feed nobody sees (iOS does this only in the Feed and Profile
     * `KaPostsView`). Runs once per view model.
     */
    fun startFeedWork() {
        if (feedWorkStarted) return
        feedWorkStarted = true
        // New posts off the block stream while the indexer is down (iOS ee5ec98).
        viewModelScope.launch { liveChainFeed.posts.collect { mergeLivePosts(it) } }
        viewModelScope.launch { liveChainFeed.amendments.collect { applyLiveAmendments(it) } }
        // The indexer's back: the real feed, with counts and everything it missed.
        viewModelScope.launch {
            indexerHealth.availabilityChanged.collect {
                if (indexerHealth.isDown.value) return@collect
                // Everything loaded during the outage counts as stale, so each screen asks again.
                resetLoadGates()
                loadFeed(_selectedFeed.value)
                val other = if (_selectedFeed.value == FeedTab.FOLLOWING) FeedTab.FEED else FeedTab.FOLLOWING
                if (surfaceLoaded(feedKey(other))) loadFeed(other)
                if (_myProfilePosts.value.isNotEmpty()) reloadMyProfileIfStale()
            }
        }
    }

    /** The indexer is what lists posts: while it's away the feed says why it isn't complete. */
    val indexerIsDown: StateFlow<Boolean> = indexerHealth.isDown

    /** The feed's pages come from the phone, not the indexer: "Offline: showing saved posts" (iOS 1c54aa68). */
    val servingSavedPages: StateFlow<Boolean> = kaPostsService.servingSavedPages

    /** [indexerIsDown] changed - the notifications list takes the real one when it's back. */
    val indexerAvailabilityChanged: kotlinx.coroutines.flow.SharedFlow<Unit> = indexerHealth.availabilityChanged

    /** Posts a kill left unfinished are drafts now (iOS ee5ec98). */
    fun recoverHeldPosts() = heldPosts.recover()

    private fun resetLoadGates() {
        feedLoadedAt = 0L
        pageOneLoadedAt.clear()
        popularSweptAt = 0L
        myProfileLoadedAt = 0L
        notificationsAppearedAt = 0L
        posterProfileLoaded = null
    }

    /** New posts off the block stream while the indexer is down, into the feeds on hand. */
    private fun mergeLivePosts(live: List<KPost>) {
        val hidden = muted.value + blocked.value
        val mapped = live.filter { it.parentPostId == null }
            .mapNotNull { mapRemotePost(it) }
            .filterNot { it.posterAddress in hidden }
        fun into(flow: MutableStateFlow<List<KaPostDraft>>, wanted: (KaPostDraft) -> Boolean) {
            val known = flow.value.mapNotNullTo(HashSet()) { it.remoteId }
            val fresh = mapped.filter { it.remoteId !in known && wanted(it) }
            if (fresh.isNotEmpty()) flow.value = fresh.sortedByDescending { it.timestamp } + flow.value
        }
        into(_globalPosts) { true }
        val followingSet = following.value
        into(_followingPosts) { it.posterAddress in followingSet }
    }

    /**
     * Deletes and edits the block stream saw while the indexer is down, applied to the feeds on
     * screen (a saved page): without this a post deleted during the outage stayed until the
     * indexer came back. Same rule as [com.kachat.app.services.KaPostsLiveChainFeed.amended]:
     * only the post's own key counts, and an edit only inside the edit window and never on a poll
     * (iOS 369794e).
     *
     * Everywhere a copy of the post is held, not only the feeds: the open post's pin, comment trees, profile lists
     * and the thread chains, through [removePostEverywhere] and [mutateByRemoteId]. One read walk finds what changes;
     * only those posts are written (iOS 65001a63, Desktop's audit 2026-12-07 M12).
     */
    private fun applyLiveAmendments(amendments: Map<String, com.kachat.app.services.KaPostsLiveChainFeed.LiveAmendment>) {
        if (amendments.isEmpty()) return
        fun amendmentOf(post: KaPostDraft): com.kachat.app.services.KaPostsLiveChainFeed.LiveAmendment? {
            val id = post.remoteId ?: return null
            val pubkey = post.posterPubkey ?: return null
            return amendments[com.kachat.app.services.KaPostsLiveChainFeed.amendmentKey(id, pubkey)]
        }
        val deleted = LinkedHashMap<String, String>()   // remoteId -> local id
        val edited = LinkedHashSet<String>()
        fun walk(list: List<KaPostDraft>) {
            for (post in list) {
                val remoteId = post.remoteId
                val found = amendmentOf(post)
                if (remoteId != null && found != null) {
                    val edit = found.edit
                    if (edit != null) {
                        if (applyLiveEdit(edit, post) != null) edited.add(remoteId)
                    } else if (remoteId !in deleted) {
                        deleted[remoteId] = post.id
                    }
                }
                walk(post.comments)
            }
        }
        for (flow in allPostLists()) walk(flow.value)
        for (chain in _threadChains.value.values) walk(chain)
        for ((remoteId, id) in deleted) removePostEverywhere(id, remoteId)
        for (remoteId in edited) {
            if (remoteId in deleted) continue
            mutateByRemoteId(remoteId) { post ->
                val edit = amendmentOf(post)?.edit ?: return@mutateByRemoteId post
                applyLiveEdit(edit, post) ?: post
            }
        }
    }

    /**
     * A feed or profile reload, carried to the pins with the same transaction id: the open post reads its pin first
     * ([findPost]), so without this its counts, `*ByMe` flags and an edit made on another device stayed as they were
     * when it was opened ([refreshedPin]). Once per reload, top-level pins only (iOS 65001a63 `refreshPins`, Desktop's
     * audit 2026-12-07 M12).
     */
    private fun refreshPins(reloaded: List<KaPostDraft>) {
        if (reloaded.isEmpty()) return
        refreshedFrom(reloaded, _chainPosts.value, KaPostsActionHolds::isVoting)?.let { _chainPosts.value = it }
        // a post made since K opened keeps its own card: its likes, reposts and replies stood still until K was closed
        // (iOS 38e3570e, audit 2026-12-28 M13)
        refreshedFrom(reloaded, _localPosts.value, KaPostsActionHolds::isVoting)?.let { _localPosts.value = it }
    }

    /**
     * A page-one reset replaces its rows, whose comment trees only this device has: this carries
     * over the replies that aren't on chain yet, pending or failed, with the replies above them
     * (iOS ee5ec98).
     */
    private fun carryingUnsentComments(old: List<KaPostDraft>, fresh: List<KaPostDraft>): List<KaPostDraft> {
        if (old.isEmpty()) return fresh
        val previous = old.associateBy { it.id }
        return fresh.map { post ->
            val prior = previous[post.id] ?: return@map post
            val unsent = unsentComments(prior)
            if (unsent.isEmpty()) post else post.copy(comments = unsent + post.comments)
        }
    }

    private fun unsentComments(post: KaPostDraft): List<KaPostDraft> =
        post.comments.mapNotNull { comment ->
            if (comment.remoteId == null) return@mapNotNull comment
            val below = unsentComments(comment)
            if (below.isEmpty()) null else comment.copy(comments = below)
        }

    /**
     * Page one for [tab]: clears the accumulated pages, the cursor and the end-reached flag.
     *
     * The in-flight guard is PER TAB (the surface's own flag), not the shared header spinner -
     * swiping to Following while the global feed is still loading has to be able to load
     * Following, and the two write to different lists anyway.
     */
    suspend fun loadFeed(tab: FeedTab = _selectedFeed.value) {
        syncFollowingFromChain()
        val key = feedKey(tab)
        // A refresh starts over even while a page is loading: switching feeds mid-load must load
        // the new feed, and the old load's answer is dropped by its generation (iOS 33095ac).
        val generation = resetSurface(key)
        updatePaging(key) { it.copy(isLoadingMore = true) }
        val isSelected = tab == _selectedFeed.value
        if (isSelected) {
            _isLoadingFeed.value = true
            _feedError.value = null
        }
        var restartPopularSweep = false
        try {
            val result = accumulate(
                startCursor = null,
                target = TARGET_NEW_ROWS,
                seenIds = emptySet(),
                idOf = KPost::id,
                map = { mapRemotePost(it) },
                isVisible = { isFeedRowVisible(tab, it) },
                fetch = { before -> fetchFeedPage(tab, before) },
            )
            if (generations[key] != generation) return
            if (result.error != null && result.items.isEmpty()) {
                if (isSelected) _feedError.value = result.error
            } else {
                feedFlow(tab).value = carryingUnsentComments(feedFlow(tab).value, result.items)
                refreshPins(result.items)   // iOS 65001a63, Desktop's audit 2026-12-07 M12
                pageOneLoadedAt[key] = System.currentTimeMillis()
                // A refresh just delivered whatever was being offered; leaving the pill up would
                // promise posts that are already on screen. The pill of the source set aside is
                // its own.
                if (key == feedKey(_selectedFeed.value)) clearPendingNewPosts() else stashedPendingNewPosts.remove(key)
                if (key == PAGE_GLOBAL_FEED) {
                    // Page one is fresh again, and a refresh re-arms Popular's deep sweep: the
                    // window it ranked was just thrown away.
                    feedLoadedAt = System.currentTimeMillis()
                    popularSweptAt = 0L
                    // ...and starts it again once this load is done (after the one running, if
                    // any - see [deepenPopularRanking]; iOS b78fdb0).
                    restartPopularSweep = true
                }
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor, hasMore = result.hasMore, isLoadingMore = false,
                    error = null, stalled = result.stalled,
                )
            }
        } finally {
            // Only this load's own spinner: an old account's load ending late must not clear
            // the one the new account's load just started.
            if (isSelected && generations[key] == generation) _isLoadingFeed.value = false
            if (pagingState(key).isLoadingMore && generations[key] == generation) {
                updatePaging(key) { it.copy(isLoadingMore = false) }
            }
        }
        if (restartPopularSweep && generations[key] == generation) deepenPopularRanking()
    }

    /**
     * Endless scroll for a feed tab. Safe to call on every scroll frame - it is a no-op while a
     * load is in flight, while page one is loading, and once the end has been reached.
     */
    fun loadMoreFeed(tab: FeedTab, manual: Boolean = false) {
        val key = feedKey(tab)
        val state = pagingState(key)
        if (state.isLoadingMore || !state.hasMore || _isLoadingFeed.value) return
        if (state.stalled && !manual) return
        if (!surfaceLoaded(key)) return
        val generation = generations[key] ?: 0
        updatePaging(key) { it.copy(isLoadingMore = true, error = null, stalled = false) }
        loadMoreJobs[key] = viewModelScope.launch {
            val flow = feedFlow(tab)
            val result = accumulate(
                startCursor = state.cursor,
                target = TARGET_NEW_ROWS,
                seenIds = flow.value.mapNotNull { it.remoteId }.toSet(),
                idOf = KPost::id,
                map = { mapRemotePost(it) },
                isVisible = { isFeedRowVisible(tab, it) },
                fetch = { before -> fetchFeedPage(tab, before) },
            )
            if (generations[key] != generation) return@launch
            if (result.items.isNotEmpty()) flow.value = appendUnique(flow.value, result.items)
            refreshPins(result.items)   // iOS 65001a63, Desktop's audit 2026-12-07 M12
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    // A failed load-more keeps the list and stays "has more" so retry can resume.
                    hasMore = if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                    stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    /** Append guard: ids are stable (stableId of the txid), so a row the list already holds
     *  arriving again - any page-one/load-more interleave - must drop rather than duplicate,
     *  or LazyColumn's unique-key contract crashes the app. */
    private fun appendUnique(held: List<KaPostDraft>, incoming: List<KaPostDraft>): List<KaPostDraft> {
        if (incoming.isEmpty()) return held
        val ids = held.mapTo(HashSet()) { it.id }
        return held + incoming.filterNot { it.id in ids }
    }

    fun refresh() {
        viewModelScope.launch { loadFeed() }
    }

    /** K wire post -> UI model. Content arrives base64-decoded with the marker stripped. */
    fun mapRemotePost(post: KPost): KaPostDraft? {
        val content = post.decodedContent ?: return null
        val address = KaPostsService.kaspaAddressFromPubkey(post.userPublicKey) ?: return null
        // a poster seen lately is offered by the @ (iOS 157790b0), this account's only (iOS 1c54aa68)
        com.kachat.app.util.KaPostMentionSources.notePoster(address, owner = activeAddress.value)
        val quoted = post.quote?.let { q ->
            val quotedText = q.decodedMessage
            val quotedAddress = q.referencedSenderPubkey?.let { KaPostsService.kaspaAddressFromPubkey(it) }
            if (quotedText != null && quotedAddress != null) {
                KaPostDraft.QuotedRef(
                    remoteId = q.referencedContentId,
                    text = com.kachat.app.util.KaPostsProtocol.stripMarker(quotedText),
                    posterAddress = quotedAddress,
                    timestamp = null,
                    // a repost on a repost's row reposts this post, which needs its author's key (iOS 217f59ed)
                    posterPubkey = q.referencedSenderPubkey,
                )
            } else null
        }
        val mapped = KaPostDraft(
            id = KaPostDraft.stableId(post.id),
            text = com.kachat.app.util.KaPostsProtocol.stripMarker(content),
            timestamp = post.timestamp,
            posterAddress = address,
            remoteId = post.id,
            posterPubkey = post.userPublicKey,
            mentionedPubkeys = post.mentionedPubkeys ?: emptyList(),
            likes = post.upVotesCount ?: 0,
            dislikes = post.downVotesCount ?: 0,
            reposts = post.quotesCount ?: 0,
            tips = post.tipsCount ?: 0,
            likedByMe = post.isUpvoted ?: false,
            dislikedByMe = post.isDownvoted ?: false,
            // The indexer says nothing about our own reposts, and bookmarks never leave the
            // phone: both come from this account's stores, so a refresh doesn't forget them
            // (iOS f954738). Reposts are set below, from the post a row stands for.
            bookmarkedByMe = bookmarkStore.contains(post.id),
            remoteReplyCount = post.repliesCount ?: 0,
            quoted = quoted,
            parentRemoteId = post.parentPostId,
            editedAt = post.editedAt,
            poll = post.poll?.let { remote ->
                val options = remote.decodedOptions
                if (options.isEmpty()) null else KaPostDraft.KaPostPoll(
                    options = options,
                    counts = List(options.size) { index ->
                        KaPostDraft.KaPostPoll.clampedCount(remote.counts?.getOrNull(index) ?: 0)
                    },
                    closesAtMs = remote.closesAt ?: 0L,
                    // An index the options don't have is no vote (iOS audit 2026-11-21 #20).
                    myVote = remote.myVote?.takeIf { it in options.indices },
                )
            },
        )
        // Nothing left to show: a repost of a post that was deleted (iOS 02665da9, audit 2027-01-01).
        if (!hasSomethingToShow(mapped)) return null
        // A plain repost's row shows whether you reposted the post it reposted (iOS 217f59ed `repostSubject`).
        return mapped.copy(repostedByMe = repostSubject(mapped, repostOrigins::cached)?.let { repostStore.contains(it.first) } ?: false)
    }

    // MARK: - Post tree mutation (local + remote lists; profile lists arrive in Phase B)

    /**
     * Posts read off the chain because the indexer could not answer for them (see [chainPost]).
     *
     * They belong to no feed and are never rendered as one - they live here only so the thread
     * opened onto them can FIND them. The overlay is handed an id, not a post, and resolves it
     * against these lists; a post in none of them made the overlay close itself on the spot, so
     * the tap looked like it had done nothing.
     */
    private val _chainPosts = MutableStateFlow<List<KaPostDraft>>(emptyList())

    /** Every list a post can live in, in iOS mutatePost's search order. */
    private fun allPostLists(): List<MutableStateFlow<List<KaPostDraft>>> = listOf(
        _localPosts, _globalPosts, _followingPosts, _posterProfilePosts, _posterProfileReplies,
        _myProfilePosts, _myProfileReplies, _chainPosts,
    ) + posterProfilesBelow.flatMap { listOf(it.posts, it.replies) }

    /** A tip just sent counts on its post at once; the indexer's own count takes over on the
     *  next refresh (iOS 0f241ce `countTip`). */
    fun countTip(tip: com.kachat.app.models.KaPostTip?) {
        val postId = tip?.postId ?: return
        mutateEverywhere(KaPostDraft.stableId(postId)) { it.copy(tips = it.tips + 1) }
    }

    /**
     * Applies [transform] to EVERY copy of the post, in every list AND the self-thread chains.
     *
     * It used to stop at the first list that held the id, but the same post (stable txid ids)
     * lives in several lists at once - the global feed and a profile tab, a standalone reply row
     * and the same reply nested under its parent's comments - and the copy an open thread
     * renders is resolved through its ROOT's tree, which is not necessarily where a first-hit
     * search by the comment's own id lands. A like inside an open thread then mutated some other
     * copy and the thread never repainted. Mutating every copy keeps all surfaces consistent;
     * lists without an occurrence keep their instance (mutatePostIn returns them reference-
     * equal) so their flows never tick.
     */
    private fun mutateEverywhere(id: String, transform: (KaPostDraft) -> KaPostDraft) {
        for (flow in allPostLists()) {
            val (updated, hit) = mutatePostIn(flow.value, id, transform)
            if (hit) flow.value = updated
        }
        // The X-style self-thread chain renders its segments inside open threads, but lives in
        // its own map OUTSIDE the post lists - without this, liking a chain segment applied to
        // nothing at all and only showed up after a reopen refetched the chain from the indexer.
        val chains = _threadChains.value
        var chainsChanged = false
        val updatedChains = chains.mapValues { (_, segments) ->
            val (updated, hit) = mutatePostIn(segments, id, transform)
            if (hit) chainsChanged = true
            updated
        }
        if (chainsChanged) _threadChains.value = updatedChains
        // reposted posts drawn from their fetched copies (iOS 1d15c7e6)
        mutateRepostOriginals({ it.id == id }, transform)
    }

    /** The fetched copies of reposted posts [matches] picks, kept in step with the lists (iOS 1d15c7e6 `mutatePosts`). */
    private fun mutateRepostOriginals(matches: (KaPostDraft) -> Boolean, transform: (KaPostDraft) -> KaPostDraft) {
        val originals = _repostOriginals.value
        if (originals.isEmpty()) return
        var changed = false
        val updated = LinkedHashMap<String, KaPostDraft>(originals.size)
        for ((key, post) in originals) {
            val next = if (matches(post)) transform(post) else post
            if (next != post) changed = true
            updated[key] = next
        }
        if (changed) _repostOriginals.value = updated
    }

    /** Every node carrying this transaction id, local cards included (they keep their own ids),
     *  in every list, comment tree and thread chain (iOS f954738 `mutatePosts(remoteId:)`). */
    private fun mutateByRemoteId(remoteId: String, transform: (KaPostDraft) -> KaPostDraft) =
        mutateWhere({ it.remoteId == remoteId }, transform)

    /** Every copy of every post [matches] picks, in every list and thread. */
    private fun mutateWhere(matches: (KaPostDraft) -> Boolean, transform: (KaPostDraft) -> KaPostDraft) {
        fun walk(items: List<KaPostDraft>): List<KaPostDraft> {
            var changed = false
            val out = items.map { post ->
                val comments = walk(post.comments)
                val withComments = if (comments !== post.comments) post.copy(comments = comments) else post
                val result = if (matches(post)) transform(withComments) else withComments
                if (result !== post) changed = true
                result
            }
            return if (changed) out else items
        }
        for (flow in allPostLists()) {
            val updated = walk(flow.value)
            if (updated !== flow.value) flow.value = updated
        }
        val chains = _threadChains.value
        val updatedChains = chains.mapValues { (_, segments) -> walk(segments) }
        if (updatedChains.any { (key, value) -> value !== chains[key] }) _threadChains.value = updatedChains
        val pending = walk(_pendingNewPosts.value)
        if (pending !== _pendingNewPosts.value) _pendingNewPosts.value = pending
        mutateRepostOriginals(matches, transform)
    }

    fun findPost(id: String): KaPostDraft? {
        // A post on screen in a thread is read from its pinned copy, which holds the replies fetched for it: a feed reload
        // puts a copy with none in front of it, and the notified reply and its scroll target went with it (iOS 1e8a5e22,
        // audit 2026-12-06 M15).
        if (threadStacks.values.any { id in it }) _chainPosts.value.firstOrNull { it.id == id }?.let { return it }
        return allPostLists().firstNotNullOfOrNull { findPostIn(it.value, id) }
            ?: _repostOriginals.value.values.firstOrNull { it.id == id }
    }

    /** Each screen's thread stack (the Posts tab's, the Profile tab's), kept by [setThreadStack]: what [findPost] reads
     *  pinned copies for and what [releaseClosedPins] keeps (iOS 1e8a5e22 `threadStack` + `profileThreadStack`). */
    private val threadStacks = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** Ids in [_chainPosts] only because a thread was opened on them ([pinOpenedPost]), iOS 1e8a5e22 `pinnedOpenedIds`. */
    private val pinnedOpenedIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** The thread stack [owner]'s screen shows now; an empty one (or a screen gone) holds nothing. */
    fun setThreadStack(owner: String, ids: List<String>) {
        if (ids.isEmpty()) threadStacks.remove(owner) else threadStacks[owner] = ids
    }

    /**
     * The pins [pinOpenedPost] added, let go once their post is off every thread stack, so [_chainPosts] doesn't keep
     * every post opened this session (iOS 1e8a5e22 `releaseClosedPins`, audit 2026-12-06 L22). The screen calls it a
     * beat after its stack changed, so a post opened again meanwhile is on a stack and stays. A bookmarked one may be
     * all the Bookmarks screen has of it.
     */
    fun releaseClosedPins() {
        if (pinnedOpenedIds.isEmpty()) return
        val shown = threadStacks.values.flatten().toSet()
        val bookmarked = _chainPosts.value.filter { it.bookmarkedByMe }.map { it.id }.toSet()
        val released = pinnedOpenedIds.filter { it !in shown && it !in bookmarked }.toSet()
        if (released.isEmpty()) return
        pinnedOpenedIds.removeAll(released)
        _chainPosts.value = _chainPosts.value.filterNot { it.id in released }
    }

    /**
     * The post a thread is opened on stays findable while it shows (iOS e15d1503 `pinOpenedPost`). It was found in a feed
     * or profile list, and the feed's reload as the Posts tab came up replaced that list, so the thread read "This post
     * could not be loaded" (or closed) on the first tap of a notification. [_chainPosts] is emptied only on an account
     * switch, and [mutatePosts] keeps every copy current; the feed's own copy is still found first.
     */
    fun pinOpenedPost(opened: KaPostDraft) {
        // A repost's row opens the post it reposted, as X does, without the repost line (iOS 1d15c7e6).
        val post = if (opened.repostedBy != null) opened.copy(repostedBy = null) else opened
        // Opened again while pinned (a bookmark, an ancestor kept, one opened earlier), the copy handed in replaces the
        // pin, which could be minutes old; the replies the pin already loaded stay when the new copy has none (iOS
        // 65001a63, Desktop's audit 2026-12-07 M12).
        val pins = _chainPosts.value
        val index = pins.indexOfFirst { it.id == post.id }
        if (index >= 0) {
            val fresh = if (post.comments.isEmpty()) post.copy(comments = pins[index].comments) else post
            if (fresh != pins[index]) _chainPosts.value = pins.toMutableList().also { it[index] = fresh }
            return
        }
        _chainPosts.value = pins + post
        // let go when it closes (iOS 1e8a5e22, audit 2026-12-06 L22)
        pinnedOpenedIds.add(post.id)
    }

    fun findPostByRemoteId(remoteId: String): KaPostDraft? =
        allPostLists().firstNotNullOfOrNull { findPostByRemoteIdIn(it.value, remoteId) }
            ?: _repostOriginals.value[remoteId]

    /** Recursive parent lookup: who owns this comment, at any nesting depth. */
    fun findParent(ofCommentId: String): KaPostDraft? {
        fun search(list: List<KaPostDraft>): KaPostDraft? {
            for (post in list) {
                if (post.comments.any { it.id == ofCommentId }) return post
                search(post.comments)?.let { return it }
            }
            return null
        }
        // Thread chains too, whose segments live outside the post lists (iOS ee5ec98).
        return allPostLists().firstNotNullOfOrNull { search(it.value) }
            ?: _threadChains.value.values.firstNotNullOfOrNull { search(it) }
    }

    // MARK: - Posting (optimistic insert + 5s undo, then on-chain submit)

    /** The speed the post composer's fee panel picked (owner, 2026-12-08, iOS 7d3fc478 `postFeeScale`), taken by the
     *  next post, thread, poll, quote or reply it sends; the composer puts it back to Normal when it closes. */
    @Volatile
    var composerFeeScale: Double = 1.0

    private fun takeComposerFeeScale(): Double {
        val scale = composerFeeScale
        composerFeeScale = 1.0
        return scale
    }

    /** The speed of each text about to go (Normal too), kept by account and text until it went
     *  ([com.kachat.app.util.KaPostFeeChoice], audit 2026-12-08 L2, -3 L5). */
    private fun pickFeeScale(scale: Double, texts: List<String>, owner: String) {
        for (text in texts) com.kachat.app.util.KaPostFeeChoice.set(scale, text, owner)
    }

    /** A Retry's text: its speed when one is still kept for it, else Normal (null). */
    private fun keptFeeScaleFor(text: String, owner: String): String? =
        text.takeIf { com.kachat.app.util.KaPostFeeChoice.has(it, owner) }

    fun schedulePost(text: String) {
        val feeScale = takeComposerFeeScale()
        val myAddress = myAddress() ?: return
        val newPost = KaPostDraft(
            text = text,
            timestamp = System.currentTimeMillis(),
            posterAddress = myAddress,
            posterPubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { null },
            deliveryStatus = KaPostDraft.Delivery.PENDING,
        )
        _localPosts.value = listOf(newPost) + _localPosts.value
        heldPosts.hold(newPost.id, text)
        val key = "post:${newPost.id}"
        showUndoToast(UndoToast(key, newPost.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_posting), draftText = text))
        scheduleUndoable(key) {
            clearUndoToast(key)
            // its speed, once the undo countdown is over (iOS 7d3fc478)
            pickFeeScale(feeScale, listOf(text), myAddress)
            submitScheduledPost(newPost.id, text, myAddress)
        }
    }

    private fun clearUndoToast(key: String) {
        if (_undoToasts.value.any { it.key == key }) _undoToasts.value = _undoToasts.value.filterNot { it.key == key }
    }

    fun undoPendingPost(toast: UndoToast) {
        cancelUndoable(toast.key)
        // Only compose-style actions have an optimistic CARD to remove; a cancelled
        // like/dislike/repost simply never happens (their mutation fires post-countdown),
        // and a cancelled comment removes its optimistic reply from the thread.
        when {
            toast.key.startsWith("post:") ->
                _localPosts.value = _localPosts.value.filterNot { it.id == toast.postId }
            toast.key.startsWith("comment:") -> removeReplyEverywhere(toast.postId)
            // An undone delete simply lifts the dimming; nothing was sent.
            toast.key.startsWith("delete:") ->
                mutateEverywhere(toast.postId) { it.copy(pendingDeletion = false) }
            // An undone edit puts the previous text back exactly as it was.
            toast.key.startsWith("edit:") -> pendingEditOriginals.remove(toast.postId)?.let { (text, editedAt) ->
                mutateEverywhere(toast.postId) { it.copy(text = text, editedAt = editedAt, deliveryStatus = KaPostDraft.Delivery.SENT) }
            }
        }
        clearUndoToast(toast.key)
        // A composed post taken back: its text is the composer's again.
        if (toast.key.startsWith("post:") || toast.key.startsWith("comment:")) {
            heldPosts.release(toast.postId)
        }
        // Hand the words back so the five seconds are a chance to fix something rather than a
        // chance to lose it. Carried on the toast rather than read off the optimistic card,
        // which was removed in the same breath.
        toast.draftText?.takeIf { it.isNotEmpty() }?.let { text ->
            // Split a thread back the way the composer holds it: every segment but the last is
            // a stacked segment, the last is what was in the editor when Post All was pressed.
            val segments = toast.draftSegments.orEmpty()
            _restoredDraft.value = RestoredDraft(
                text = text,
                quoteTarget = toast.quoteTarget,
                isComment = toast.key.startsWith("comment:"),
                threadSegments = if (segments.size > 1) segments.dropLast(1) else emptyList(),
                commentParent = toast.replyParent,
                // an undone poll reopens the composer as the poll: question and options
                pollOptions = toast.pollOptions.orEmpty(),
            )
        }
    }

    /**
     * Replaces the text of one of our own posts, replies or quotes. The new words show at once,
     * behind the same five-second countdown as every other action, and then go on chain. Undo
     * puts the old text back, and so does a transaction that fails.
     *
     * Only inside the edit window, only our own on-chain content: the indexer enforces the same
     * rules, so anything else would be written to the chain and then ignored.
     */
    fun editPost(post: KaPostDraft, newText: String) {
        val trimmed = newText.trim()
        // the two hours ended while it was being written: said, and its words kept (iOS 5.7, audit 2026-12-31)
        if (trimmed.isNotEmpty() && trimmed != post.text && post.editTimeRemainingMs == null) {
            rescueScheduledEdit(post.posterAddress, trimmed)
            _actionError.value = appContext.getString(R.string.s57_edit_time_over)
            return
        }
        val remoteId = post.remoteId ?: return
        if (trimmed.isEmpty() || trimmed == post.text) return
        if (post.editTimeRemainingMs == null) return
        if (post.posterAddress != myAddress()) return

        val key = "edit:${post.id}"
        // A second edit while the first is still held replaces it unsent (same key). Undo or a
        // failure must then go back to the text before the first edit, the one on chain, not to
        // the first edit's text, which never left the phone (iOS 369794e).
        if (!_undoDeadlines.value.containsKey(key) || !pendingEditOriginals.containsKey(post.id)) {
            pendingEditOriginals[post.id] = post.text to post.editedAt
        }
        mutateEverywhere(post.id) {
            it.copy(text = trimmed, editedAt = System.currentTimeMillis(), deliveryStatus = KaPostDraft.Delivery.PENDING)
        }
        showUndoToast(UndoToast(key, post.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_saving_edit)))
        scheduleUndoable(key) {
            clearUndoToast(key)
            val original = pendingEditOriginals.remove(post.id)
            try {
                kaPostsService.submitEdit(trimmed, remoteId, mentionedPubkeys(trimmed), expectedOwner = post.posterAddress)
                mutateEverywhere(post.id) {
                    it.copy(deliveryStatus = KaPostDraft.Delivery.SENT, sentAt = System.currentTimeMillis())
                }
            } catch (e: com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed, so the new text stays up, marked as unconfirmed (iOS ee5ec98).
                mutateEverywhere(post.id) { it.copy(deliveryStatus = KaPostDraft.Delivery.UNCONFIRMED) }
                _actionError.value = appContext.getString(R.string.l53_send_outcome_unknown)
                Log.w(TAG, "Edit outcome unknown", e)
            } catch (e: Exception) {
                mutateEverywhere(post.id) {
                    it.copy(
                        text = original?.first ?: it.text,
                        editedAt = original?.second,
                        deliveryStatus = KaPostDraft.Delivery.SENT,
                    )
                }
                // the words typed aren't lost with it (iOS 5.7, audit 2026-12-31-2 L)
                val isKept = rescueScheduledEdit(post.posterAddress, trimmed)
                _actionError.value = appContext.getString(R.string.kaposts_couldnt_save_edit, UserFacingError.message(e, "Something went wrong")) +
                    if (isKept) "\n" + appContext.getString(R.string.s57_text_in_drafts) else ""
                Log.w(TAG, "Edit submit failed", e)
            }
        }
    }

    /** Strips an optimistic comment out of every post tree that holds it —
     *  the same collections mutateEverywhere() searches. */
    private fun removeReplyEverywhere(commentId: String) {
        // Undone before it was ever posted: nothing left to hold at the top of the thread.
        sessionReplyIds.remove(commentId)
        // Every tree holding a copy of its parent: a reply is inserted into each twin, thread
        // chains included (iOS ee5ec98).
        removePostEverywhere(commentId)
    }

    /**
     * Deletes one of our own posts, replies or quotes, at any age. The card dims behind the same
     * five-second countdown as every other action - Undo simply lifts it - and after that the
     * delete goes on chain and the post leaves every list and every comment tree.
     */
    fun deletePost(post: KaPostDraft) {
        val remoteId = post.remoteId ?: return
        if (post.deliveryStatus != KaPostDraft.Delivery.SENT || post.pendingDeletion) return
        if (post.posterAddress != myAddress()) return
        // A second Delete while this post's delete is going out would send a second one (iOS
        // b78fdb0 `KaPostsActionHolds`).
        if (KaPostsActionHolds.isDeleting(remoteId)) return

        mutateEverywhere(post.id) { it.copy(pendingDeletion = true) }
        val key = "delete:${post.id}"
        showUndoToast(UndoToast(key, post.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_deleting_post)))
        scheduleUndoable(key) {
            clearUndoToast(key)
            if (KaPostsActionHolds.isDeleting(remoteId)) return@scheduleUndoable
            KaPostsActionHolds.beginDelete(remoteId)
            try {
                kaPostsService.submitDelete(remoteId, expectedOwner = post.posterAddress)
                post.parentRemoteId?.let { parentId -> mutateByRemoteId(parentId) { withoutOneReply(it) } }
                removePostEverywhere(post.id, remoteId)
            } catch (e: com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed: the card stays dimmed, with no second Delete on offer.
                mutateEverywhere(post.id) { it.copy(deliveryStatus = KaPostDraft.Delivery.UNCONFIRMED) }
                _actionError.value = appContext.getString(R.string.l53_send_outcome_unknown)
                Log.w(TAG, "Delete outcome unknown", e)
            } catch (e: Exception) {
                mutateEverywhere(post.id) { it.copy(pendingDeletion = false) }
                _actionError.value = appContext.getString(R.string.kaposts_couldnt_delete_post, UserFacingError.message(e, "Something went wrong"))
                Log.w(TAG, "Delete submit failed", e)
            } finally {
                KaPostsActionHolds.endDelete(remoteId)
            }
        }
    }

    /** Drops every node with this id from every list and every comment tree - a post can be a
     *  feed card and a comment at once. With [remoteId], every copy of that transaction too: a
     *  local card was hiding its feed twin, which has an id of its own (iOS ee5ec98). */
    private fun removePostEverywhere(id: String, remoteId: String? = null) {
        val twinId = remoteId?.let { KaPostDraft.stableId(it) }
        fun strip(list: List<KaPostDraft>): List<KaPostDraft> =
            list.filterNot { it.id == id || it.id == twinId || (remoteId != null && it.remoteId == remoteId) }
                .map { it.copy(comments = strip(it.comments)) }
        for (flow in allPostLists()) flow.value = strip(flow.value)
        // And from thread chains and the new-posts pill, or "Show N new posts" brought a
        // deleted post back (iOS removes it from `threadChains` and `pendingNewPosts` too).
        val chains = _threadChains.value.mapValues { (_, chain) -> strip(chain) }
        if (chains != _threadChains.value) _threadChains.value = chains
        val pending = strip(_pendingNewPosts.value)
        if (pending != _pendingNewPosts.value) _pendingNewPosts.value = pending
    }

    private suspend fun submitScheduledPost(localId: String, text: String, owner: String) {
        try {
            // Sent as the account that wrote it, never one signed in meanwhile (iOS f954738).
            val txId = kaPostsService.submitPost(text, mentionedPubkeys(text), expectedOwner = owner, feeScaleFor = text)
            heldPosts.release(localId)
            mutateEverywhere(localId) { it.copy(remoteId = txId, deliveryStatus = KaPostDraft.Delivery.SENT) }
        } catch (e: Exception) {
            failPost(localId, text, owner, e)
            Log.w(TAG, "Post submit failed", e)
        }
    }

    // MARK: - Polls (KAPOSTS_INDEXER.md section 5.9)

    /**
     * Posts a poll: the question is the post itself, the options and the closing time ride
     * alongside it. Optimistic card first, behind the same five-second undo every other compose
     * action gets, then one transaction.
     */
    fun createPoll(question: String, options: List<String>, closesAtMs: Long) {
        val feeScale = takeComposerFeeScale()
        val myAddress = myAddress() ?: return
        val clean = options.map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.size < KaPostsService.POLL_MIN_OPTIONS || clean.size > KaPostsService.POLL_MAX_OPTIONS) return
        val now = System.currentTimeMillis()
        val newPost = KaPostDraft(
            text = question,
            timestamp = now,
            posterAddress = myAddress,
            posterPubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { null },
            deliveryStatus = KaPostDraft.Delivery.PENDING,
            poll = KaPostDraft.KaPostPoll(
                options = clean,
                counts = List(clean.size) { 0 },
                closesAtMs = closesAtMs,
                myVote = null,
                lengthMs = closesAtMs - now,
            ),
        )
        _localPosts.value = listOf(newPost) + _localPosts.value
        // A draft has no poll, so the options are kept as lines of its text.
        heldPosts.hold(newPost.id, (listOf(question) + clean.map { "- $it" }).joinToString("\n"))
        val key = "post:${newPost.id}"
        showUndoToast(UndoToast(key, newPost.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_posting_poll), draftText = question, pollOptions = clean))
        scheduleUndoable(key) {
            clearUndoToast(key)
            // its speed, once the undo countdown is over (iOS 7d3fc478)
            pickFeeScale(feeScale, listOf(question), myAddress)
            try {
                val txId = kaPostsService.submitPoll(question, clean, closesAtMs, mentionedPubkeys(question), expectedOwner = myAddress, feeScaleFor = question)
                heldPosts.release(newPost.id)
                mutateEverywhere(newPost.id) { it.copy(remoteId = txId, deliveryStatus = KaPostDraft.Delivery.SENT) }
            } catch (e: Exception) {
                failPost(newPost.id, question, myAddress, e)
                Log.w(TAG, "Poll submit failed", e)
            }
        }
    }

    /**
     * Votes in a poll behind the same five-second Undo as every other action; the vote is one
     * transaction (KAPOSTS_INDEXER.md section 5.9). The card shows a clock while the countdown
     * runs and takes the new numbers only once the vote has gone out (iOS `votePoll`). A switch
     * of account inside the five seconds stops it in [scheduleUndoable].
     */
    fun votePoll(post: KaPostDraft, optionIndex: Int) {
        val poll = post.poll ?: return
        val remoteId = post.remoteId ?: return
        if (poll.isClosed || optionIndex !in poll.options.indices) return
        // one still going out: a second tap would pay for a second vote
        if (KaPostsActionHolds.isPollVoting(remoteId)) return
        val key = "pollvote:${post.id}"
        // The account the vote is made as: never signed by one signed in meanwhile (iOS f954738).
        val owner = myAddress() ?: return
        showUndoToast(UndoToast(key, post.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_voting)))
        // Every copy, the indexer's included: your own new poll is drawn with that one's numbers.
        val showVote = {
            mutateWhere({ it.id == post.id || it.remoteId == remoteId }) { current ->
                current.poll?.let { current.copy(poll = it.votedFor(optionIndex)) } ?: current
            }
        }
        scheduleUndoable(key) {
            clearUndoToast(key)
            if (KaPostsActionHolds.isPollVoting(remoteId)) return@scheduleUndoable
            KaPostsActionHolds.beginPollVote(remoteId)
            try {
                val txId = kaPostsService.submitPollVote(remoteId, optionIndex, expectedOwner = owner)
                showVote()
                showActionToast(appContext.getString(R.string.feed54_vote_posted), txId)
            } catch (e: Exception) {
                // The card only moves once the vote has gone out, so there's nothing to undo.
                Log.w(TAG, "Poll vote failed", e)
                // it may have gone out: shown, as a like is, or the live buttons ask for a second one (iOS 712ac6ae)
                if (e is com.kachat.app.services.SendOutcomeUnknownException) {
                    showVote()
                    return@scheduleUndoable
                }
                showActionToast(failureText(appContext.getString(R.string.kaposts_couldnt_post_vote), e), txId = "", isFailure = true)
            } finally {
                KaPostsActionHolds.endPollVote(remoteId)
            }
        }
    }

    // MARK: - @mentions (client-resolved: @domain -> contact address -> compressed pubkey; the
    // indexer turns each pubkey in mentioned_pubkeys into a "mention" notification)

    /**
     * The @ suggestions for [query] ("" matches all), as names show in K (bare, iOS 522fd9f4):
     * people you follow, people whose posts you've seen lately, then your
     * contacts, only those with a username and never you, plus [extra] (the typed name looked up
     * live, [resolveMentionQuery]) first (iOS `KaPostMentionSources.handles`, 157790b0; it offered
     * contacts only before). Reads each person's cached name, so a composable calling it redraws
     * as names land.
     */
    fun kachatMentionCandidates(query: String, extra: String?): List<String> =
        com.kachat.app.util.KaPostMentionSources.handles(
            query = query,
            extra = extra?.let {
                com.kachat.app.models.KachatNameLabel.display(com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(it))
            },
            me = myAddress(),
            following = following.value,
            recentPosters = com.kachat.app.util.KaPostMentionSources.recentPosters(owner = activeAddress.value),
            contacts = mentionContactAddresses.value,
            handleOf = com.kachat.app.util.UsernameMention::handle,
        )

    /** Every contact's address, for the @ suggestions (iOS `ContactsManager.activeContacts`). */
    private val mentionContactAddresses: StateFlow<List<String>> = chatRepository.getContacts()
        .map { contacts -> contacts.map { it.id } }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * The owner address of an @mention token. Mentions have their own rule (iOS e493c97,
     * IOS-068/069), not the address fields' .kachat-only one:
     * - with the post's signed mentions ([signed]), the answer whose owner the author signed -
     *   who the token meant when it was written, whoever holds the name today;
     * - otherwise its .kachat owner (the only name service K reads since iOS 518fdc8c).
     */
    private suspend fun mentionAddress(token: String, signed: List<String> = emptyList(), signedForToken: String? = null): String? {
        val results = nameServices.resolveEverywhere(token)
        if (signed.isNotEmpty()) {
            // On the x-only key: an address gives only x, and the signed key may start 03.
            val keys = signed.mapTo(HashSet()) { com.kachat.app.services.KaPostsChainPosts.xOnly(it) }
            val typed = com.kachat.app.services.NameServiceTLD.splitTypedName(token).second
            val ordered = results.filter { it.tld == typed } + results.filter { it.tld != typed }
            val match = ordered.firstOrNull { r ->
                val pk = r.address?.let { KaPostsService.kapostPubkeyFromAddress(it) } ?: return@firstOrNull false
                com.kachat.app.services.KaPostsChainPosts.xOnly(pk) in keys
            }
            if (match != null) return match.address
            // None is today's holder: the name changed hands since it was written. Who the author
            // signed is opened, never today's holder (iOS 47463893, audit 2026-12-17-2): the key
            // signed for this token when the post makes that plain ([signedForToken]), else nothing.
            return signedForToken?.let { KaPostsService.kaspaAddressFromPubkey(it) }
        }
        return com.kachat.app.services.NameServicesClient.primary(results, token)?.address
    }

    /** The @mention tokens in `text`, each with the ending it was typed with, in order, deduped. */
    private fun mentionTokens(text: String): List<String> {
        val out = linkedSetOf<String>()
        for (match in MENTION_TOKEN_REGEX.findAll(text)) {
            val token = match.groupValues[2].lowercase()
            if (token.isNotEmpty()) out.add(token)
        }
        return out.toList()
    }

    /**
     * Resolves every @name in `text` to a compressed pubkey for mentioned_pubkeys: the token's
     * .kachat owner, resolved live (owner address -> pubkey). Unresolvable tokens stay plain text.
     */
    private suspend fun mentionedPubkeys(text: String): List<String> {
        // Off until mentions are rebuilt on .kachat (MentionsFeature): posts carry none.
        if (!com.kachat.app.util.MentionsFeature.ENABLED) return emptyList()
        // Scanned on the RENDERED text, not the source. The @ token has to start a word, so
        // "**@alice.kas**" hides the mention behind the bold markers: the reader would see a
        // highlighted, tappable mention (the cell renders the same rendered text) while the
        // signed mentions array went out empty and @alice was never notified.
        val tokens = mentionTokens(com.kachat.app.util.KaPostsMarkdown.render(text).text)
        if (tokens.isEmpty()) return emptyList()
        // x-only key -> the key signed, one per person (iOS 369794e)
        val found = linkedMapOf<String, String>()
        for (token in tokens) {
            // the token's .kachat owner (iOS 518fdc8c)
            val owner = mentionAddress(token) ?: continue
            KaPostsService.kapostPubkeyFromAddress(owner)?.let { guessed ->
                val real = mentionPubkey(guessed)
                found.putIfAbsent(com.kachat.app.services.KaPostsChainPosts.xOnly(real), real)
            }
        }
        return found.values.toList()
    }

    /**
     * The key a mention signs: the person's real "02"/"03" key, worked out the way Follow does
     * ([resolveKaPostsPubkey]), since an address gives only x and about half of keys start 03.
     * Someone who has never posted keeps the "02" guess, which only an indexer matching on the
     * x-only key can notify (iOS 369794e).
     */
    private suspend fun mentionPubkey(guessed: String): String {
        val xOnly = com.kachat.app.services.KaPostsChainPosts.xOnly(guessed)
        mentionKeyCache[xOnly]?.let { return it }
        val address = KaPostsService.kaspaAddressFromPubkey(guessed) ?: return guessed
        val real = resolveKaPostsPubkey(address) ?: return guessed
        putCappedStartingOver(mentionKeyCache, xOnly, real, MENTION_KEY_CACHE_LIMIT)
        return real
    }

    /** Composer autocomplete: live-resolve the typed @query - anyone with a .kachat name (iOS
     *  518fdc8c); its name when it resolves, as names show in K - the ending only with Show
     *  .kachat Endings on (iOS 2026-11-24: "@bob" and "@bob.kachat" are the same mention). */
    suspend fun resolveMentionQuery(query: String): String? {
        if (query.length < 2) return null
        val results = nameServices.resolveEverywhere(query)
        val resolution = com.kachat.app.services.NameServicesClient.primary(results, query)
        return resolution?.fullName?.let {
            com.kachat.app.models.KachatNameLabel.display(com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(it))
        }
    }

    /** The keys a post's @mentions sign, for a post made outside the feed (the quick composer;
     *  iOS `KaPostsView.mentionedPubkeys(in:)`). */
    suspend fun mentionedPubkeysFor(text: String): List<String> = mentionedPubkeys(text)

    /** Tapped @mention: resolve the token by the mention rule - the owner the post's author
     *  signed ([signed], the post's mentioned pubkeys) when one answers, else its .kachat owner
     *  (iOS 518fdc8c) - and open that user's profile. No key is handed
     *  over: the address gives only the x-only key, and a K key starts with 02 or 03 - the
     *  profile resolves which (XP-034), so Follow never posts for a guessed key (iOS 474388a). */
    fun openMentionProfile(domain: String, signed: List<String> = emptyList(), signedForToken: String? = null) {
        viewModelScope.launch {
            val owner = mentionAddress(domain, signed, signedForToken) ?: return@launch
            // your own @: the dock's Profile tab, not a visitor's copy (iOS d089011f)
            val me = myAddress()
            if (com.kachat.app.ui.screens.KaPostsDeepLink.isOwnAddress(owner, me)) {
                com.kachat.app.ui.screens.KaPostsDeepLink.openProfile(owner, me)
                return@launch
            }
            _mentionProfileOpened.tryEmit(Unit)
            // already whose profile is on screen (iOS 5.7)
            if (!_posterProfileHidden.value && _posterProfile.value?.address.equals(owner, ignoreCase = true)) return@launch
            openPosterProfile(owner, null)
        }
    }

    /** A tapped @mention is opening a profile: Bookmarks and Search, windows over the feed, close for it (iOS 3404f8b7). */
    private val _mentionProfileOpened = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val mentionProfileOpened: kotlinx.coroutines.flow.SharedFlow<Unit> = _mentionProfileOpened

    // MARK: - X-style threads (posting)

    /**
     * Unposted work per in-flight/failed thread, keyed by the root's LOCAL id: rootText until
     * the root posts, remaining segments, last landed txid. Kept until every segment lands so
     * Retry RESUMES from the first unposted segment (never duplicates).
     */
    private data class ThreadRemainder(val rootText: String?, val segments: List<String>, val parentTxId: String?)
    private val threadRemainders = mutableMapOf<String, ThreadRemainder>()

    /** Local ids of thread roots posted this session - drives the instant "View thread" link. */
    private val _localThreadRoots = MutableStateFlow<Set<String>>(emptySet())
    val localThreadRoots: StateFlow<Set<String>> = _localThreadRoots.asStateFlow()

    /**
     * First segment = top-level post, each following segment = a reply to the PREVIOUS one.
     * Threads submit sequentially right away (each segment needs the previous txid) - no 5s
     * undo; the optimistic root carries pending/sent/failed for the whole chain.
     */
    fun scheduleThread(segments: List<String>) {
        val first = segments.firstOrNull() ?: return
        if (segments.size == 1) { schedulePost(first); return }
        val feeScale = takeComposerFeeScale()
        val myAddress = myAddress() ?: return
        val newPost = KaPostDraft(
            text = first,
            timestamp = System.currentTimeMillis(),
            posterAddress = myAddress,
            posterPubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { null },
            deliveryStatus = KaPostDraft.Delivery.PENDING,
        )
        _localPosts.value = listOf(newPost) + _localPosts.value
        _localThreadRoots.value = _localThreadRoots.value + newPost.id
        heldPosts.holdThread(newPost.id, segments)
        // A thread used to submit the instant it was composed - the one compose action with no
        // undo window at all, and the one where a mistake costs the most to fix, since every
        // segment is its own transaction. Same 5s hold as a single post now.
        //
        // threadRemainders is written INSIDE the scheduled block on purpose: it is the resume
        // ledger, and an undone thread must leave nothing behind for a later retry to pick up.
        val key = "post:${newPost.id}"
        showUndoToast(UndoToast(
            key, newPost.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_posting_thread),
            draftText = segments.last(), draftSegments = segments,
        ))
        scheduleUndoable(key) {
            clearUndoToast(key)
            // every post of the thread at its speed, each kept until it went (iOS 7d3fc478, audit 2026-12-08-2 L5)
            pickFeeScale(feeScale, segments, myAddress)
            threadRemainders[newPost.id] = ThreadRemainder(first, segments.drop(1), null)
            continueThread(newPost.id)
        }
    }

    private fun continueThread(localId: String) {
        if (threadRemainders[localId] == null) return
        mutateEverywhere(localId) { it.copy(deliveryStatus = KaPostDraft.Delivery.PENDING) }
        // The account that wrote the thread (its root card's author, so a Retry after a switch
        // can't sign it as the next account): after a switch, the rest would be signed by another
        // (iOS 33095ac, f954738).
        val owner = findPost(localId)?.posterAddress ?: myAddress() ?: ""
        viewModelScope.launch {
            try {
                var state = threadRemainders[localId] ?: return@launch
                val rootText = state.rootText
                if (rootText != null) {
                    val txId = submitWithUtxoRetry(owner) {
                        kaPostsService.submitPost(rootText, mentionedPubkeys(rootText), expectedOwner = owner, feeScaleFor = keptFeeScaleFor(rootText, owner))
                    }
                    mutateEverywhere(localId) { it.copy(remoteId = txId) }
                    state = state.copy(rootText = null, parentTxId = txId)
                    threadRemainders[localId] = state
                    holdThreadRemainder(localId)
                }
                val myPubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { null }
                while (true) {
                    val current = threadRemainders[localId] ?: break
                    val segment = current.segments.firstOrNull() ?: break
                    val parent = current.parentTxId ?: break
                    kotlinx.coroutines.delay(1_500) // let the previous change settle (~1s blocks)
                    if (myAddress() != owner) {
                        Log.i(TAG, "Thread stopped: the account changed mid-chain")
                        // What's left is a draft at the owner's next recover, not held as
                        // "active" until a cold start.
                        heldPosts.abandon(localId)
                        return@launch
                    }
                    val segmentMentions = mentionedPubkeys(segment)
                    val txId = submitWithUtxoRetry(owner) {
                        kaPostsService.submitReply(segment, parent, myPubkey, segmentMentions, expectedOwner = owner, feeScaleFor = keptFeeScaleFor(segment, owner))
                    }
                    threadRemainders[localId] = current.copy(segments = current.segments.drop(1), parentTxId = txId)
                    holdThreadRemainder(localId)
                }
                threadRemainders.remove(localId)
                heldPosts.release(localId)
                mutateEverywhere(localId) { it.copy(deliveryStatus = KaPostDraft.Delivery.SENT) }
            } catch (e: Exception) {
                val status = failureStatus(e)
                mutateEverywhere(localId) { it.copy(deliveryStatus = status) }
                Log.w(TAG, "Thread submit failed (resumable)", e)
                // Not confirmed has no Retry, so nothing would ever send the rest (iOS ee5ec98).
                if (status == KaPostDraft.Delivery.UNCONFIRMED && threadRemainders.containsKey(localId)) {
                    _unconfirmedThreadId.value = localId
                }
            }
        }
    }

    /** What's left of a thread going out: all a kill would lose. A single reply left keeps its
     *  link to the post before it; several go back as a thread of their own (iOS ee5ec98). */
    private fun holdThreadRemainder(localId: String) {
        val remainder = threadRemainders[localId] ?: return
        val rest = listOfNotNull(remainder.rootText) + remainder.segments
        if (rest.isEmpty()) return
        heldPosts.holdThread(localId, rest, replyRemoteId = if (rest.size == 1) remainder.parentTxId else null)
    }

    /** The thread behind the alert offering what's left of it as a draft. */
    private val _unconfirmedThreadId = MutableStateFlow<String?>(null)
    val unconfirmedThreadId: StateFlow<String?> = _unconfirmedThreadId.asStateFlow()

    fun settleUnconfirmedThread(saveDraft: Boolean) {
        _unconfirmedThreadId.value?.let { id ->
            if (saveDraft) heldPosts.saveAsDraft(id) else heldPosts.release(id)
        }
        _unconfirmedThreadId.value = null
    }

    /** How a post that didn't go through is shown: failed with Retry, or not confirmed with none
     *  (iOS e5a9b11 `failureStatus`). */
    private fun failureStatus(e: Throwable): KaPostDraft.Delivery =
        if (e is com.kachat.app.services.SendOutcomeUnknownException) KaPostDraft.Delivery.UNCONFIRMED else KaPostDraft.Delivery.FAILED

    /** A post that failed: its status, and unless it may have gone, its speed taken out of the queue
     *  and kept with it for its Retry (iOS 7612c310 `failPost`, audit 2026-12-08-6 M3). */
    private fun failPost(id: String, text: String, owner: String, e: Throwable) {
        val status = failureStatus(e)
        val scale = if (status == KaPostDraft.Delivery.UNCONFIRMED) null else com.kachat.app.util.KaPostFeeChoice.failed(text, owner)
        mutateEverywhere(id) { it.copy(deliveryStatus = status, feeScale = scale ?: it.feeScale) }
    }

    /**
     * Rapid sequential sends spend change the node hasn't indexed yet - retry with settle gaps.
     *
     * Never once the account that made the action ([owner]) isn't the open one: the retry would
     * be signed by another (iOS f954738).
     */
    private suspend fun submitWithUtxoRetry(owner: String, op: suspend () -> String): String {
        var attempt = 0
        while (true) {
            kaPostsService.checkOwner(owner)
            try { return op() } catch (e: Exception) {
                // Never after an unknown outcome: the first one may have landed (iOS e5a9b11).
                if (e is com.kachat.app.services.SendOutcomeUnknownException) throw e
                // The same text never fits on a later try (iOS 369794e).
                if (e is com.kachat.app.services.KaPostTooLongException) throw e
                // Another account is open: never retried as it (iOS f954738).
                if (e is com.kachat.app.services.KaPostAccountChangedException) throw e
                attempt += 1
                if (attempt > 4) throw e
                Log.w(TAG, "Thread segment retry $attempt", e)
                kotlinx.coroutines.delay(1_500)
            }
        }
    }

    // MARK: - X-style thread reading

    /** remoteId -> "its replies include one by the author" (false is cached: one probe per post). */
    // Seeded with the thread roots found in earlier sessions: a probe answers a question about
    // history that does not change (see KaPostsThreadProbeStore).
    private val _threadRootFlags = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val threadRootFlags: StateFlow<Map<String, Boolean>> = _threadRootFlags.asStateFlow()

    init {
        // Read off the main thread: about 2,048 ids of JSON, once for each KaPost view model
        // (audit L12). What this run found meanwhile is kept.
        viewModelScope.launch(Dispatchers.IO) {
            val roots = threadProbeStore.persistedRoots().associateWith { true }
            _threadRootFlags.update { roots + it }
        }
    }

    /** root LOCAL id -> the author's continuation segments, in order. */
    private val _threadChains = MutableStateFlow<Map<String, List<KaPostDraft>>>(emptyMap())
    val threadChains: StateFlow<Map<String, List<KaPostDraft>>> = _threadChains.asStateFlow()

    fun isThreadRoot(post: KaPostDraft): Boolean =
        post.id in _localThreadRoots.value ||
            (post.remoteId != null && _threadRootFlags.value[post.remoteId] == true)

    /**
     * How many probes may be on the wire at once. One flick through a fresh feed reveals dozens
     * of rows, and each used to fire its request immediately (iOS maxInFlight = 4).
     */
    private val threadProbeLimit = kotlinx.coroutines.sync.Semaphore(4)

    /**
     * Cheap once-per-post probe: first reply page, any self-authored reply = thread root.
     *
     * Claims live in [threadProbeStore], persisted across launches, so a post is never probed
     * twice - and the claim is a PLAIN store, not compose state: the flags map only ticks when a
     * post actually IS a thread root, so composing each commented row does not recompose the tab.
     *
     * Runs in the row's own effect (iOS: the row's `.task`): a row scrolled away cancels its
     * wait for a slot and gives the claim back, so a fling doesn't queue every row it passed.
     */
    suspend fun probeThreadRoot(post: KaPostDraft) {
        val remoteId = post.remoteId ?: return
        if (_threadRootFlags.value.containsKey(remoteId)) return
        if (commentCount(post) <= 0) return
        // claim, so one post isn't probed twice while its answer holds (iOS 369794e)
        if (!threadProbeStore.claim(
                remoteId,
                com.kachat.app.services.KaPostsThreadProbeStore.noThreadAnswerLifetimeMs(System.currentTimeMillis() - post.timestamp),
            )
        ) return
        run {
            val page = try {
                threadProbeLimit.withPermit { kaPostsService.fetchRepliesPage(remoteId, 10, null, keepPage = false) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Never got to ask: give the claim back so the next appearance asks the question.
                threadProbeStore.unclaim(remoteId)
                throw e
            } catch (_: Exception) {
                // Failed: no answer, so the claim, which persists, mustn't stop the next
                // appearance from asking (iOS 33095ac).
                threadProbeStore.unclaim(remoteId)
                return
            }
            val isThread = page.items.any { KaPostsService.kaspaAddressFromPubkey(it.userPublicKey) == post.posterAddress }
            if (isThread) {
                _threadRootFlags.value = _threadRootFlags.value + (remoteId to true)
                threadProbeStore.markRoot(remoteId)
            }
        }
    }

    /** Parent post id -> its author, for "Replying to" (iOS 961fc05a `ReplyParentAuthors`). */
    private val replyParentAuthors = ReplyParentAuthors()

    /**
     * Who [post] answers, as an address, for "Replying to <name>" on a reply shown outside its
     * conversation (a profile's Replies, Bookmarks; iOS 961fc05a `replyingToLabel`, audit
     * 2026-11-25 L5). Cheap enough for a row drawn while scrolling: the parent search is
     * remembered ([ReplyParentAuthors]) and the pubkey mapping cached
     * ([KaPostsService.kaspaAddressFromPubkey]). Null for a post.
     */
    fun replyingToAddress(post: KaPostDraft): String? = KaPostsConversation.replyingToAddress(
        post,
        addressOf = { KaPostsService.kaspaAddressFromPubkey(it) },
        parentAuthor = { parentId -> replyParentAuthors.author(parentId) { findPostByRemoteId(it) } },
    )

    /** Ancestor chains from get-thread, keyed by the post's txid and held root first. */
    private val _fetchedAncestors = MutableStateFlow<Map<String, List<KaPostDraft>>>(emptyMap())
    val fetchedAncestors: StateFlow<Map<String, List<KaPostDraft>>> = _fetchedAncestors.asStateFlow()

    /** One post from the indexer by txid. */
    suspend fun indexerPost(txId: String): KaPostDraft? =
        try { kaPostsService.fetchPost(txId)?.let { mapRemotePost(it) } }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }

    /** [post], or [isGone]: its author deleted it. */
    data class LookedUpPost(val post: KaPostDraft?, val isGone: Boolean)

    /**
     * A post by its id: the indexer's, else the chain's own. A post its author deleted stays on chain, so once the indexer has
     * said there's no such post, only one minutes old (it may not have read it yet) is taken from there; any other is gone
     * (iOS 02665da9 `lookUpPost`, audit 2027-01-01).
     */
    suspend fun lookUpPost(txId: String): LookedUpPost {
        var isMissing = false
        try {
            kaPostsService.fetchPost(txId)?.let { remote ->
                val post = mapRemotePost(remote)
                return LookedUpPost(post, isGone = post == null)
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            isMissing = (e as? com.kachat.app.services.KaPostsApiException)?.isNotFound == true
        }
        val post = chainPost(txId, onlyIfNew = isMissing)
        return LookedUpPost(post, isGone = isMissing && post == null)
    }

    /**
     * The real chain above a post, fetched once per post.
     *
     * The context used to be the navigation stack - only the levels you had tapped through - so a
     * reply opened from a profile, a link or a notification had nothing above it and no way back
     * to the post it answered.
     */
    fun loadAncestors(post: KaPostDraft) {
        val remoteId = post.remoteId ?: return
        if (post.parentRemoteId.isNullOrEmpty()) return
        if (_fetchedAncestors.value.containsKey(remoteId)) return
        // Claimed before the fetch: the overlay recomposes while this is in flight, and each pass
        // would otherwise start its own request for the same chain.
        _fetchedAncestors.value = _fetchedAncestors.value + (remoteId to emptyList())
        viewModelScope.launch {
            try {
                val mapped = kaPostsService.fetchThread(remoteId).mapNotNull { mapRemotePost(it) }
                if (mapped.isNotEmpty()) {
                    _fetchedAncestors.value = _fetchedAncestors.value + (remoteId to mapped)
                }
            } catch (e: Exception) {
                // Unclaimed, so reopening the post retries rather than showing no context forever.
                _fetchedAncestors.value = _fetchedAncestors.value - remoteId
                Log.w(TAG, "Ancestor chain fetch failed", e)
            }
        }
    }

    /**
     * Walks the author's self-reply chain from an opened root (root <- seg2 <- seg3 ... by the
     * same author), fetching each link. Self-sufficient (fetches the first page itself), so it
     * doesn't race loadReplies. Capped defensively.
     */
    fun loadSelfThreadChain(post: KaPostDraft) {
        val rootRemote = post.remoteId ?: return
        viewModelScope.launch {
            val chain = mutableListOf<KaPostDraft>()
            var currentRemote = rootRemote
            var hops = 0
            // The root's own first page answered: only then can "no reply of the poster's" unmark
            // a root (a failed fetch says nothing about it).
            var rootPageAnswered = false
            while (hops < 25) {
                val page = try { kaPostsService.fetchRepliesPage(currentRemote, 25, null) } catch (_: Exception) { break }
                if (hops == 0) rootPageAnswered = true
                val replies = page.items.mapNotNull { mapRemotePost(it) }.filter { it.remoteId != null && !isHidden(it.posterAddress) }
                // A thread is the poster's own posts, each under their previous one, as on X (iOS
                // 961fc05a, owner 2026-11-25): someone else's reply is a comment, never part of
                // the thread, even when it's the only reply. Following any lone reply made a post
                // with one comment from someone else show "View thread" and put that comment in
                // the Thread section.
                val next = KaPostsConversation.selfThreadNext(replies, post.posterAddress) ?: break
                chain.add(next)
                hops += 1
                currentRemote = next.remoteId ?: break
            }
            _threadChains.value = _threadChains.value + (post.id to chain)
            if (chain.isNotEmpty()) {
                // Walking the chain answered the probe's question for this post, so it is claimed
                // and recorded as a root the same way a positive probe result is.
                threadProbeStore.claim(rootRemote)
                threadProbeStore.markRoot(rootRemote)
                _threadRootFlags.value = _threadRootFlags.value + (rootRemote to true)
            } else if (rootPageAnswered && (_threadRootFlags.value[rootRemote] == true || rootRemote in threadProbeStore.persistedRoots())) {
                // Marked as a root, but the indexer's first page has no reply of the poster's: it
                // would show "View thread" for good (iOS audit 2026-11-25 L6: a mark from before
                // the poster-only rule, or a deleted reply). Back to "no thread", held as long as
                // a fresh probe's answer.
                _threadRootFlags.value = _threadRootFlags.value - rootRemote
                threadProbeStore.unmarkRoot(
                    rootRemote,
                    com.kachat.app.services.KaPostsThreadProbeStore.noThreadAnswerLifetimeMs(System.currentTimeMillis() - post.timestamp),
                )
            }
        }
    }

    /** Re-submits a failed post or reply (replies resolve their parent for the payload); a quote
     *  goes again as the quote, a poll as the poll (iOS f28f1dc). */
    fun retryPost(post: KaPostDraft) {
        // Only a post that is still failed: a second tap on Retry before the row redraws finds it
        // already PENDING and would otherwise send it (and pay for it) twice. Follows and tips
        // have the same guard.
        val current = findPost(post.id) ?: post
        if (current.deliveryStatus != KaPostDraft.Delivery.FAILED) return
        // A failed THREAD resumes its remaining chain instead of re-posting just the root.
        if (threadRemainders.containsKey(post.id)) {
            continueThread(post.id)
            return
        }
        // Sent as the account that wrote it, never whichever is signed in now (iOS f954738).
        val owner = post.posterAddress
        if (owner != myAddress()) {
            _actionError.value = appContext.getString(R.string.kp5_account_changed_not_sent)
            return
        }
        mutateEverywhere(post.id) { it.copy(deliveryStatus = KaPostDraft.Delivery.PENDING, feeScale = null) }
        // its own speed, back in line for this try (iOS 7612c310, audit 2026-12-08-6 M3)
        (current.feeScale ?: post.feeScale)?.let { com.kachat.app.util.KaPostFeeChoice.set(it, post.text, owner) }
        viewModelScope.launch {
            try {
                val quoted = post.quoted
                val poll = post.poll
                val parent = findParent(post.id)
                val txId = if (quoted != null) {
                    // a failed quote is retried as the quote it was, never as plain text
                    val contentId = quoted.remoteId ?: error("Quoted post is not on-chain yet")
                    val author = quoted.posterPubkey ?: error("Quoted post has no author key")
                    // its speed still kept through the failed try (iOS 7d3fc478, audit 2026-12-08-5 M8)
                    kaPostsService.submitQuote(post.text, contentId, author, expectedOwner = owner, feeScaleFor = keptFeeScaleFor(post.text, owner))
                } else if (poll != null) {
                    // and a failed poll as the poll - its full length again from now, so a late
                    // retry never puts an already-closed poll on chain (iOS 1d4b895, IOS-093)
                    val length = poll.retryLengthMs(post.timestamp)
                    val closesAtMs = System.currentTimeMillis() + length
                    mutateEverywhere(post.id) { it.copy(poll = it.poll?.copy(closesAtMs = closesAtMs)) }
                    kaPostsService.submitPoll(post.text, poll.options, closesAtMs, mentionedPubkeys(post.text), expectedOwner = owner, feeScaleFor = keptFeeScaleFor(post.text, owner))
                } else if (parent != null) {
                    val parentRemoteId = parent.remoteId ?: error("Parent post is not on-chain yet")
                    kaPostsService.submitReply(post.text, parentRemoteId, parent.posterPubkey, mentionedPubkeys(post.text), expectedOwner = owner, feeScaleFor = keptFeeScaleFor(post.text, owner))
                } else if (post.parentRemoteId != null) {
                    // A comment whose parent has left memory is still a comment (iOS ee5ec98).
                    kaPostsService.submitReply(post.text, post.parentRemoteId, post.parentPosterPubkey, mentionedPubkeys(post.text), expectedOwner = owner, feeScaleFor = keptFeeScaleFor(post.text, owner))
                } else if (post.id in sessionReplyIds) {
                    error(com.kachat.app.util.tr(com.kachat.app.R.string.s561_bad_indexer_response))
                } else {
                    kaPostsService.submitPost(post.text, mentionedPubkeys(post.text), expectedOwner = owner, feeScaleFor = keptFeeScaleFor(post.text, owner))
                }
                heldPosts.release(post.id)
                mutateEverywhere(post.id) { it.copy(remoteId = txId, deliveryStatus = KaPostDraft.Delivery.SENT) }
            } catch (e: Exception) {
                failPost(post.id, post.text, owner, e)
                Log.w(TAG, "Retry failed", e)
            }
        }
    }

    // MARK: - Replies (submit directly with pending state - no undo window, matching iOS)

    /** Page one of a post's replies. Re-entrant: the thread overlay calls it whenever it opens.
     *  [force] reloads page one even when pages are already held (jumping to an ancestor, a
     *  manual retry after a failed first page). */
    fun loadReplies(post: KaPostDraft, force: Boolean = false) {
        val remoteId = post.remoteId ?: return
        val key = pageThread(remoteId)
        // Already loaded and still holding its pages - don't wipe them (and the reader's place in
        // them) just because the overlay recomposed.
        if (!force && surfaceLoaded(key) && !pagingState(key).isLoadingMore) {
            if (findPost(post.id)?.comments?.isNotEmpty() == true) return
        }
        val generation = resetSurface(key)
        updatePaging(key) { it.copy(isLoadingMore = true) }
        loadMoreJobs[key] = viewModelScope.launch {
            val result = accumulate(
                startCursor = null,
                target = TARGET_NEW_ROWS,
                seenIds = emptySet(),
                idOf = KPost::id,
                map = { mapRemotePost(it) },
                isVisible = { !isHidden(it.posterAddress) },
                fetch = { before -> kaPostsService.fetchRepliesPage(remoteId, THREAD_REPLIES_PAGE_LIMIT, before) },
            )
            if (generations[key] != generation) return@launch
            if (result.error == null || result.items.isNotEmpty()) {
                mutateEverywhere(post.id) { target ->
                    // This session's replies stay on top, newest first, until the indexer
                    // returns them - then the server's copy takes over. A reply whose
                    // transaction is already sent has a txid and would otherwise look like an
                    // ordinary server comment, and vanish for the seconds indexing takes.
                    val indexed = result.items.mapNotNull { it.remoteId }.toSet()
                    val mine = target.comments.filter { c ->
                        c.id in sessionReplyIds && (c.remoteId == null || c.remoteId !in indexed)
                    }
                    val otherLocal = target.comments.filter { c ->
                        c.id !in sessionReplyIds && (c.remoteId == null || c.remoteId !in indexed)
                    }
                    target.copy(comments = mine + result.items + otherLocal)
                }
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor, hasMore = result.hasMore, isLoadingMore = false,
                    error = result.error, stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    /** Page one of a post's replies has been asked for at least once (loading, failed or done). */
    fun repliesRequested(post: KaPostDraft): Boolean =
        post.remoteId?.let { surfaceLoaded(pageThread(it)) } ?: false

    /**
     * Everything a thread level needs, from scratch: page one of its replies and the author's
     * continuation. What jumping to an ancestor that was never navigated to runs (iOS
     * jumpToAncestor), since nothing was loaded for that level on the way down.
     */
    fun reloadThread(post: KaPostDraft) {
        loadReplies(post, force = true)
        loadSelfThreadChain(post)
    }

    /** Endless scroll for a thread's replies (and for a nested comment's "Show more replies"). */
    fun loadMoreReplies(post: KaPostDraft, manual: Boolean = false) {
        val remoteId = post.remoteId ?: return
        val key = pageThread(remoteId)
        val state = pagingState(key)
        if (state.isLoadingMore || !state.hasMore || !surfaceLoaded(key)) return
        if (state.stalled && !manual) return
        val generation = generations[key] ?: 0
        updatePaging(key) { it.copy(isLoadingMore = true, error = null, stalled = false) }
        loadMoreJobs[key] = viewModelScope.launch {
            val existing = findPost(post.id)?.comments.orEmpty()
            val result = accumulate(
                startCursor = state.cursor,
                target = TARGET_NEW_ROWS,
                seenIds = existing.mapNotNull { it.remoteId }.toSet(),
                idOf = KPost::id,
                map = { mapRemotePost(it) },
                isVisible = { !isHidden(it.posterAddress) },
                fetch = { before -> kaPostsService.fetchRepliesPage(remoteId, THREAD_REPLIES_PAGE_LIMIT, before) },
            )
            if (generations[key] != generation) return@launch
            if (result.items.isNotEmpty()) {
                mutateEverywhere(post.id) { target ->
                    val known = target.comments.mapNotNull { it.remoteId }.toSet()
                    target.copy(comments = target.comments + result.items.filter { it.remoteId !in known })
                }
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    hasMore = if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                    stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    /**
     * The post or comment just replied to (its id). An open thread that shows it as one of its
     * replies opens that reply's replies, so yours shows right under it instead of behind "View 1
     * reply" (iOS KaPosts da3e953). The reload that comes with it keeps this session's reply.
     */
    private val _repliedTo = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
    val repliedTo: kotlinx.coroutines.flow.SharedFlow<String> = _repliedTo

    /**
     * A post still sending, failed or not confirmed has nothing on chain to reply to: a comment kept on this phone only,
     * shown as sent, would never reach anyone (iOS 33095ac). Says so, before the composer opens: asked only at Post, the
     * words were lost (iOS 712ac6ae `canReply`).
     */
    fun canReply(post: KaPostDraft): Boolean {
        if (post.remoteId != null) return true
        _actionError.value = REPLY_NOT_ON_NETWORK
        return false
    }

    /** False when it was refused before anything was kept of it: the words stay where they were typed. */
    fun submitReply(parent: KaPostDraft, text: String): Boolean {
        // the composer's speed for its reply; a thread's reply bar has none, so Normal (iOS 7d3fc478, audit
        // 2026-12-08-3 L4)
        val feeScale = takeComposerFeeScale()
        if (!canReply(parent)) return false
        val myAddress = myAddress() ?: return false
        _repliedTo.tryEmit(parent.id)
        // Newest first, the order the indexer returns replies in - so a new comment appears
        // right under the post instead of at the far end of a long thread.
        val comment = KaPostDraft(
            text = text,
            timestamp = System.currentTimeMillis(),
            posterAddress = myAddress,
            posterPubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { null },
            deliveryStatus = KaPostDraft.Delivery.PENDING,
            parentRemoteId = parent.remoteId,
            parentPosterPubkey = parent.posterPubkey,
        )
        sessionReplyIds.add(comment.id)
        heldPosts.hold(comment.id, text, replyRemoteId = parent.remoteId)
        mutateEverywhere(parent.id) { it.copy(comments = listOf(comment) + it.comments) }
        // Same 5s undo TOAST as every other interaction: the optimistic comment shows
        // immediately, the on-chain submit fires when the countdown ends, and Undo removes
        // the comment before anything hits the network.
        val key = "comment:${comment.id}"
        showUndoToast(UndoToast(
            key, comment.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_posting_comment),
            draftText = text, replyParent = parent,
        ))
        scheduleUndoable(key) {
            clearUndoToast(key)
            pickFeeScale(feeScale, listOf(text), myAddress)
            try {
                val parentRemoteId = parent.remoteId ?: error("Post is not on-chain yet")
                // @mentions work in comments exactly like in posts: resolved client-side to pubkeys.
                val txId = kaPostsService.submitReply(text, parentRemoteId, parent.posterPubkey, mentionedPubkeys(text), expectedOwner = myAddress, feeScaleFor = text)
                heldPosts.release(comment.id)
                mutateEverywhere(comment.id) { it.copy(remoteId = txId, deliveryStatus = KaPostDraft.Delivery.SENT) }
                if (parent.posterAddress == myAddress) extendSelfThreadChain(parent.id, comment.id)
            } catch (e: Exception) {
                failPost(comment.id, text, myAddress, e)
                Log.w(TAG, "Reply submit failed", e)
            }
        }
        return true
    }

    /**
     * Your reply to your own post, once sent, joins the post's thread as an indexed self-reply
     * does (iOS 01f71184, release audit T4): the chain was walked only when the post opened, so
     * the reply showed as a comment with no thread line until the post was opened again. It
     * continues the chain when it answers the root with no chain yet, or the chain's last post.
     */
    private fun extendSelfThreadChain(parentId: String, replyId: String) {
        val reply = findPost(replyId)?.takeIf { it.remoteId != null } ?: return
        val chains = _threadChains.value
        val rootId = KaPostsConversation.selfThreadChainRoot(chains.mapValues { (_, chain) -> chain.map { it.id } }, parentId) ?: return
        val root = findPost(rootId) ?: return
        val rootRemote = root.remoteId ?: return
        if (root.posterAddress != reply.posterAddress) return
        val chain = chains[rootId].orEmpty()
        if (chain.any { it.id == reply.id }) return
        _threadChains.value = chains + (rootId to chain + reply)
        // a root now, as when walking the chain finds one
        threadProbeStore.claim(rootRemote)
        threadProbeStore.markRoot(rootRemote)
        _threadRootFlags.value = _threadRootFlags.value + (rootRemote to true)
    }

    // MARK: - Votes (5s in-icon countdown, then on-chain; un-like submits the fork's unvote)

    fun toggleLike(post: KaPostDraft) {
        // A vote on this post is still going out: a second one now could land before it (iOS
        // b78fdb0 `KaPostsActionHolds`).
        if (KaPostsActionHolds.isVoting(post.remoteId)) return
        if (post.likedByMe && post.remoteId == null) {
            performLike(post)   // local-only unlike, instant
            return
        }
        // Every interaction raises the always-visible undo TOAST (the in-icon countdown
        // alone can scroll out of view).
        val key = "like:${post.id}"
        showUndoToast(UndoToast(key, post.id, System.currentTimeMillis() + UNDO_DELAY_MS, if (post.likedByMe) "Removing like" else "Liking"))
        scheduleUndoable(key) {
            clearUndoToast(key)
            performLike(post)
        }
    }

    private fun performLike(post: KaPostDraft) {
        val remoteId = post.remoteId
        val author = post.posterPubkey
        // Held through a cool-down, and another vote went out meanwhile: this one would race it.
        if (remoteId != null && author != null && KaPostsActionHolds.isVoting(remoteId)) return
        if (remoteId != null && author != null) {
            // The account the vote is made as: never signed by one signed in meanwhile (iOS f954738).
            val owner = myAddress().orEmpty()
            KaPostsActionHolds.beginVote(remoteId)
            viewModelScope.launch {
                try {
                    val txId = if (!post.likedByMe) {
                        kaPostsService.submitVote(remoteId, upvote = true, authorPubkey = author, expectedOwner = owner)
                    } else {
                        kaPostsService.submitUnvote(remoteId, authorPubkey = author, expectedOwner = owner)
                    }
                    showActionToast(appContext.getString(if (!post.likedByMe) R.string.feed54_like_posted else R.string.feed54_like_removed), txId)
                } catch (e: Exception) {
                    voteFailed(post, e, appContext.getString(if (!post.likedByMe) R.string.kaposts_couldnt_post_like else R.string.kaposts_couldnt_remove_like))
                } finally {
                    KaPostsActionHolds.endVote(remoteId)
                }
            }
        }
        mutateEverywhere(post.id) { target ->
            if (target.likedByMe) {
                target.copy(likedByMe = false, likes = target.likes - 1)
            } else {
                target.copy(
                    likedByMe = true,
                    likes = target.likes + 1,
                    dislikedByMe = false,
                    dislikes = if (target.dislikedByMe) target.dislikes - 1 else target.dislikes,
                )
            }
        }
    }

    /** A vote that didn't go through: [before] (the post as it was when tapped) comes back, and
     *  the person is told. Not after an unknown outcome, which may have landed (iOS ee5ec98). */
    private fun voteFailed(before: KaPostDraft, e: Exception, message: String) {
        Log.w(TAG, "Vote submit failed", e)
        if (e is com.kachat.app.services.SendOutcomeUnknownException) return
        mutateEverywhere(before.id) { target ->
            var restored = target
            if (restored.likedByMe != before.likedByMe) {
                restored = restored.copy(
                    likes = restored.likes + (if (before.likedByMe) 1 else -1),
                    likedByMe = before.likedByMe,
                )
            }
            if (restored.dislikedByMe != before.dislikedByMe) {
                restored = restored.copy(
                    dislikes = restored.dislikes + (if (before.dislikedByMe) 1 else -1),
                    dislikedByMe = before.dislikedByMe,
                )
            }
            restored
        }
        showActionToast(failureText(message, e), txId = "", isFailure = true)
    }

    fun toggleDislike(post: KaPostDraft) {
        if (KaPostsActionHolds.isVoting(post.remoteId)) return
        if (post.dislikedByMe && post.remoteId == null) {
            performDislike(post)
            return
        }
        val key = "dislike:${post.id}"
        showUndoToast(UndoToast(key, post.id, System.currentTimeMillis() + UNDO_DELAY_MS, if (post.dislikedByMe) "Removing dislike" else "Disliking"))
        scheduleUndoable(key) {
            clearUndoToast(key)
            performDislike(post)
        }
    }

    private fun performDislike(post: KaPostDraft) {
        val remoteId = post.remoteId
        val author = post.posterPubkey
        // Held through a cool-down, and another vote went out meanwhile: this one would race it.
        if (remoteId != null && author != null && KaPostsActionHolds.isVoting(remoteId)) return
        if (remoteId != null && author != null) {
            // The account the vote is made as: never signed by one signed in meanwhile (iOS f954738).
            val owner = myAddress().orEmpty()
            KaPostsActionHolds.beginVote(remoteId)
            viewModelScope.launch {
                try {
                    val txId = if (!post.dislikedByMe) {
                        kaPostsService.submitVote(remoteId, upvote = false, authorPubkey = author, expectedOwner = owner)
                    } else {
                        kaPostsService.submitUnvote(remoteId, authorPubkey = author, expectedOwner = owner)
                    }
                    showActionToast(appContext.getString(if (!post.dislikedByMe) R.string.feed54_dislike_posted else R.string.feed54_dislike_removed), txId)
                } catch (e: Exception) {
                    voteFailed(post, e, appContext.getString(if (!post.dislikedByMe) R.string.kaposts_couldnt_post_dislike else R.string.kaposts_couldnt_remove_dislike))
                } finally {
                    KaPostsActionHolds.endVote(remoteId)
                }
            }
        }
        mutateEverywhere(post.id) { target ->
            if (target.dislikedByMe) {
                target.copy(dislikedByMe = false, dislikes = target.dislikes - 1)
            } else {
                target.copy(
                    dislikedByMe = true,
                    dislikes = target.dislikes + 1,
                    likedByMe = false,
                    likes = if (target.likedByMe) target.likes - 1 else target.likes,
                )
            }
        }
    }

    // MARK: - Reposts/quotes (K's repost mechanism IS the quote action)

    /** The X-style repost menu's Quote choice, raised from any cell — the main KaPosts screen
     *  collects this and opens its quote composer for the post. */
    private val _quoteRequest = MutableStateFlow<KaPostDraft?>(null)
    val quoteRequest: StateFlow<KaPostDraft?> = _quoteRequest.asStateFlow()

    fun requestQuote(post: KaPostDraft) { _quoteRequest.value = post }

    fun consumeQuoteRequest() { _quoteRequest.value = null }

    /** Plain repost: no optimistic card, 5s undo on the target's repost icon. */
    fun scheduleRepost(target: KaPostDraft) {
        // A post that is not on chain yet has nothing to quote: the flag just flips locally, the
        // way iOS's toggleRepost treats a local session post.
        if (target.remoteId == null) {
            toggleLocalRepost(target)
            return
        }
        // A repost or removal still going out on this post: more taps are ignored, so rapid taps
        // can't send (and pay for) several (iOS f954738 `KaPostsActionHolds`).
        if (KaPostsActionHolds.isReposting(target.remoteId)) return
        val key = "repost:${target.id}"
        showUndoToast(UndoToast(key, target.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_reposting)))
        scheduleUndoable(key) {
            clearUndoToast(key)
            performRepost(target, text = null, localQuoteId = null)
        }
    }

    /** "Undo Repost": the same 5-second hold, then the fork's unquote counter-action. */
    fun scheduleUnrepost(target: KaPostDraft) {
        if (target.remoteId == null) {
            toggleLocalRepost(target)
            return
        }
        if (KaPostsActionHolds.isReposting(target.remoteId)) return
        val key = "repost:${target.id}"
        showUndoToast(UndoToast(key, target.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_removing_repost)))
        scheduleUndoable(key) {
            clearUndoToast(key)
            performUnrepost(target)
        }
    }

    private fun toggleLocalRepost(target: KaPostDraft) {
        mutateEverywhere(target.id) { post ->
            if (post.repostedByMe) post.copy(repostedByMe = false, reposts = (post.reposts - 1).coerceAtLeast(0))
            else post.copy(repostedByMe = true, reposts = post.reposts + 1)
        }
    }

    private suspend fun performUnrepost(target: KaPostDraft) {
        // a plain repost's row undoes yours of the post it reposted (iOS 217f59ed `repostSubject`)
        val contentId = repostSubject(target, repostOrigins::cached)?.first ?: return
        if (KaPostsActionHolds.isReposting(contentId)) return
        KaPostsActionHolds.beginRepost(contentId)
        val owner = myAddress().orEmpty()
        mutateEverywhere(target.id) { post ->
            if (post.repostedByMe) post.copy(repostedByMe = false, reposts = (post.reposts - 1).coerceAtLeast(0)) else post
        }
        try {
            val txId = kaPostsService.submitUnquote(contentId, expectedOwner = owner)
            if (myAddress() == owner) repostStore.set(contentId, false)
            showActionToast(appContext.getString(R.string.feed54_repost_removed), txId)
        } catch (e: Exception) {
            Log.w(TAG, "Unquote submit failed", e)
            if (e is com.kachat.app.services.SendOutcomeUnknownException) {
                // Shown as removed (the card already is), the same as on screen (iOS f954738).
                if (myAddress() == owner) repostStore.set(contentId, false)
                return
            }
            if (target.repostedByMe) {
                mutateEverywhere(target.id) { post ->
                    if (!post.repostedByMe) post.copy(repostedByMe = true, reposts = post.reposts + 1) else post
                }
            }
            showActionToast(failureText(appContext.getString(R.string.kaposts_couldnt_remove_repost), e), txId = "", isFailure = true)
        } finally {
            KaPostsActionHolds.endRepost(contentId)
        }
    }

    /** Quote with commentary: optimistic quote card in the feed + undo toast, like posting. */
    fun scheduleQuote(target: KaPostDraft, text: String) {
        val feeScale = takeComposerFeeScale()
        val myAddress = myAddress() ?: return
        val quotePost = KaPostDraft(
            text = text,
            timestamp = System.currentTimeMillis(),
            posterAddress = myAddress,
            posterPubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { null },
            deliveryStatus = KaPostDraft.Delivery.PENDING,
            quoted = KaPostDraft.QuotedRef(
                remoteId = target.remoteId,
                text = target.text,
                posterAddress = target.posterAddress,
                timestamp = target.timestamp,
                posterPubkey = target.posterPubkey,
            ),
        )
        _localPosts.value = listOf(quotePost) + _localPosts.value
        heldPosts.hold(quotePost.id, text, quotedRemoteId = target.remoteId)
        val key = "post:${quotePost.id}"
        showUndoToast(UndoToast(key, quotePost.id, System.currentTimeMillis() + UNDO_DELAY_MS, appContext.getString(R.string.l53_undo_posting_quote), draftText = text, quoteTarget = target))
        scheduleUndoable(key) {
            clearUndoToast(key)
            // its speed, once the undo countdown is over (iOS 7d3fc478)
            pickFeeScale(feeScale, listOf(text), myAddress)
            performRepost(target, text, quotePost.id)
        }
    }

    private suspend fun performRepost(target: KaPostDraft, text: String?, localQuoteId: String?) {
        // A plain repost is held per post until it ends (`KaPostsActionHolds`); a quote is a post
        // of its own and isn't (iOS f954738).
        val isPlainRepost = text == null && localQuoteId == null
        // a plain repost of a repost's row reposts the post it reposted (iOS 217f59ed `repostSubject`)
        val subject = if (isPlainRepost) repostSubject(target, repostOrigins::cached) else target.remoteId?.let { it to target.posterPubkey }
        val contentId = subject?.first ?: return
        val author = subject.second ?: return
        if (isPlainRepost) {
            if (KaPostsActionHolds.isReposting(contentId)) return
            KaPostsActionHolds.beginRepost(contentId)
        }
        val owner = myAddress().orEmpty()
        mutateEverywhere(target.id) { post ->
            if (!post.repostedByMe) post.copy(repostedByMe = true, reposts = post.reposts + 1) else post
        }
        try {
            // a quote with words of its own at the composer's speed; a plain repost at Normal
            val txId = kaPostsService.submitQuote(
                text, contentId, author, expectedOwner = owner,
                feeScaleFor = text?.takeIf { localQuoteId != null }?.let { keptFeeScaleFor(it, owner) },
            )
            // Remembered for this account, so a refresh doesn't offer Repost (and a second
            // payment) again: the indexer doesn't say who reposted.
            if (myAddress() == owner) repostStore.set(contentId, true)
            showActionToast(
                appContext.getString(if (!text.isNullOrEmpty()) R.string.feed54_quote_posted else R.string.feed54_repost_posted),
                txId,
            )
            if (localQuoteId != null) {
                heldPosts.release(localQuoteId)
                mutateEverywhere(localQuoteId) { it.copy(remoteId = txId, deliveryStatus = KaPostDraft.Delivery.SENT) }
            }
        } catch (e: Exception) {
            if (localQuoteId != null) {
                failPost(localQuoteId, text.orEmpty(), owner, e)
            }
            Log.w(TAG, "Quote submit failed", e)
            if (e is com.kachat.app.services.SendOutcomeUnknownException) {
                // It may have landed: kept as reposted, so it is never offered (and paid) twice.
                if (myAddress() == owner) repostStore.set(contentId, true)
                return
            }
            if (!target.repostedByMe) {
                mutateEverywhere(target.id) { post ->
                    if (post.repostedByMe) post.copy(repostedByMe = false, reposts = (post.reposts - 1).coerceAtLeast(0)) else post
                }
            }
            // A failed quote says so on its own card, with Retry.
            if (localQuoteId == null) {
                showActionToast(failureText(appContext.getString(R.string.kaposts_couldnt_repost), e), txId = "", isFailure = true)
            }
        } finally {
            if (isPlainRepost) KaPostsActionHolds.endRepost(contentId)
        }
    }

    // MARK: - Follows (local set drives UI instantly; on-chain tx mirrors when pubkey known)

    /**
     * Local follow toggle + on-chain K follow/unfollow. The key comes from post data, else the
     * chain's follow list, else the person's own posts ([resolveKaPostsPubkey]); never a guessed
     * 02/03 (IOS-099). With none of those (no post names their key yet) the follow waits on this
     * phone and goes on chain at a later sync, once one does ([submitPendingFollows], iOS 369794e).
     */
    fun toggleFollow(address: String, pubkey: String?) {
        val walletAddress = myAddress() ?: return
        if (address.isEmpty() || address == walletAddress) return
        // A follow or unfollow of this person still going out: more taps are ignored, so rapid
        // taps can't send several transactions (iOS f954738 `KaPostsActionHolds`).
        if (KaPostsActionHolds.isFollowSubmitting(address)) return
        KaPostsActionHolds.beginFollow(address)
        val willFollow = address !in following.value
        followsToggledThisSession += address
        viewModelScope.launch {
            try {
                // Scoped to the account that tapped the button, read fresh from its own key.
                settings.updateKapostsFollowing(walletAddress) { current -> if (willFollow) current + address else current - address }
                var key = pubkey ?: followChainKeys[address]
                if (key == null) {
                    key = resolveKaPostsPubkey(address)
                    // Tapped again while the key was looked up: that tap sends its own.
                    if ((address in settings.kapostsFollowing(walletAddress).first()) != willFollow) return@launch
                }
                if (key == null) {
                    followSync.setAwaitingKey(walletAddress, address, following = willFollow)
                    return@launch
                }
                // Signed in as someone else meanwhile: this follow must not be signed by them.
                if (myAddress() != walletAddress) return@launch
                followSync.setAwaitingKey(walletAddress, address, following = false)
                val followKey: String = key
                try {
                    val txId = kaPostsService.submitFollow(willFollow, followKey, expectedOwner = walletAddress)
                    showActionToast(appContext.getString(if (willFollow) R.string.feed54_follow_posted else R.string.feed54_unfollow_posted), txId)
                } catch (e: Exception) {
                    Log.w(TAG, "Follow submit failed", e)
                    if (e is com.kachat.app.services.SendOutcomeUnknownException) return@launch
                    // Back as it was, in the account that tapped the button (iOS ee5ec98).
                    settings.updateKapostsFollowing(walletAddress) { now ->
                        if ((address in now) != willFollow) now else if (willFollow) now - address else now + address
                    }
                    // Another account is open now: the toast isn't theirs (iOS f954738).
                    if (myAddress() != walletAddress) return@launch
                    val action = appContext.getString(if (willFollow) R.string.kaposts_couldnt_follow else R.string.kaposts_couldnt_unfollow)
                    showActionToast(failureText(action, e), txId = "", isFailure = true)
                }
            } finally {
                KaPostsActionHolds.endFollow(address)
            }
        }
    }

    // MARK: - Moderation + bookmarks

    fun mute(address: String) {
        if (address.isEmpty()) return
        val wallet = walletManager.activeAddressFlow.value ?: return
        // Read from the store, not [muted]: a screen's copy may not have loaded yet, and writing
        // it back would replace the whole saved list with one entry.
        // One read-and-write: two quick changes can't lose one (audit L8).
        viewModelScope.launch { settings.updateKapostsModeration(wallet) { muted, blocked -> (muted + address) to blocked } }
    }

    fun unmute(address: String) {
        val wallet = walletManager.activeAddressFlow.value ?: return
        viewModelScope.launch { settings.updateKapostsModeration(wallet) { muted, blocked -> (muted - address) to blocked } }
    }

    fun block(address: String) {
        if (address.isEmpty()) return
        val wallet = walletManager.activeAddressFlow.value ?: return
        viewModelScope.launch {
            // Block supersedes mute - no need to track both.
            settings.updateKapostsModeration(wallet) { muted, blocked -> (muted - address) to (blocked + address) }
        }
        // Their bell goes too: the push service sends every new post by a watched author, and a
        // background push never passes the block list. Turning it off re-registers without them
        // ([com.kachat.app.services.KaPostsWatchStore.watchedPubkeys] leaves out anyone blocked
        // before this, at the next update; iOS 369794e).
        if (watchStore.isWatching(address)) watchStore.toggle(address)
    }

    fun unblock(address: String) = chatRepository.unblock(address)

    /** Everyone blocked, private chats' Rejects among them: Settings' Blocked (iOS 38e3570e `blockedAddresses`). */
    val blockedEverywhere: StateFlow<Set<String>> = chatRepository.chatRequestStateFlow().map { it.blocked }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** On chain, the bookmark is kept per account ([bookmarkStore]); its change flow sets the
     *  flag on every copy, in every KaPostsViewModel. A post not on chain yet has no id to keep,
     *  so its bookmark is in memory only (iOS f954738). */
    fun toggleBookmark(post: KaPostDraft) {
        val remoteId = post.remoteId
        if (remoteId.isNullOrEmpty()) {
            mutateEverywhere(post.id) { it.copy(bookmarkedByMe = !it.bookmarkedByMe) }
            return
        }
        bookmarkStore.set(remoteId, !bookmarkStore.contains(remoteId))
    }

    /** Comment count for a cell: the indexer's count until replies actually load. */
    fun commentCount(post: KaPostDraft): Int {
        val hidden = muted.value + blocked.value
        return maxOf(post.remoteReplyCount, post.comments.count { it.posterAddress !in hidden })
    }

    // MARK: - Explorer link + share

    val kaspaExplorer: StateFlow<com.kachat.app.models.KaspaExplorer> = settings.kaspaExplorer
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.kachat.app.models.KaspaExplorer.default)

    /**
     * The post's link, and nothing else. It used to come with a quoted snippet of the post in
     * front, which made copying hand over a paragraph rather than a link. The link is the whole
     * story anyway: it unfurls a preview of the post in every chat app, opens KaChat when it is
     * installed, and shows the post with download buttons when it is not.
     */
    fun shareText(post: KaPostDraft): String? {
        val remoteId = post.remoteId ?: return null
        return com.kachat.app.ui.screens.KaChatLink.kaPostWebUrl(remoteId)
    }

    // MARK: - Profiles (mine + tapped poster): banner/counts + on-chain Posts|Replies feeds

    private val _myProfilePosts = MutableStateFlow<List<KaPostDraft>>(emptyList())
    val myProfilePosts: StateFlow<List<KaPostDraft>> = _myProfilePosts.asStateFlow()
    private val _myProfileReplies = MutableStateFlow<List<KaPostDraft>>(emptyList())
    val myProfileReplies: StateFlow<List<KaPostDraft>> = _myProfileReplies.asStateFlow()
    private val _myFollowersCount = MutableStateFlow<Int?>(null)
    val myFollowersCount: StateFlow<Int?> = _myFollowersCount.asStateFlow()
    private val _isLoadingMyProfile = MutableStateFlow(false)
    val isLoadingMyProfile: StateFlow<Boolean> = _isLoadingMyProfile.asStateFlow()

    /** One self-unfollow scrub per session at most (indexer lag would otherwise resubmit). */
    private var selfUnfollowScrubbed = false

    /** My session posts that the indexer hasn't returned yet, merged above remote history. */
    fun myCombinedPosts(): List<KaPostDraft> {
        val my = myAddress() ?: return _myProfilePosts.value
        val remoteIds = _myProfilePosts.value.mapNotNull { it.remoteId }.toSet()
        val localOnly = _localPosts.value.filter { post ->
            post.posterAddress == my && (post.remoteId == null || post.remoteId !in remoteIds)
        }
        return (_myProfilePosts.value + localOnly).sortedByDescending { it.timestamp }
    }

    /**
     * Page one of a profile tab. Both profile screens (mine and a tapped poster's) and both tabs
     * (Posts and Replies) route through here, so each of the four is its own paging surface with
     * its own cursor - switching tabs never disturbs the other one's accumulated pages.
     *
     * Posts come from get-posts (which the deployed indexer serves without replies) and replies
     * from get-replies?user=, hence the two different fetchers.
     */
    private suspend fun loadProfileTab(pubkey: String, isMine: Boolean, replies: Boolean) {
        val key = pageProfile(pubkey, isMine, replies)
        val generation = resetSurface(key)
        // Same page-one guard loadFeed and loadReplies carry: without it, the endless-scroll
        // trigger can fire against the stale list still on screen and run a second cursor=null
        // fetch whose append then duplicates page one (LazyColumn key crash) - resetSurface
        // makes surfaceLoaded true before any rows have actually landed.
        updatePaging(key) { it.copy(isLoadingMore = true) }
        val result = accumulate(
            startCursor = null,
            target = TARGET_NEW_ROWS,
            seenIds = emptySet(),
            idOf = KPost::id,
            // The Posts tab is top-level content only; replies live under the Replies tab.
            map = { post -> mapRemotePost(post)?.takeIf { replies || it.parentRemoteId == null } },
            isVisible = { true },
            fetch = { before ->
                if (replies) kaPostsService.fetchUserRepliesPage(pubkey, PAGE_LIMIT, before)
                else kaPostsService.fetchUserPostsPage(pubkey, PAGE_LIMIT, before)
            },
        )
        if (generations[key] != generation) return
        if (result.error == null || result.items.isNotEmpty()) {
            profileFlow(isMine, replies).value = carryingUnsentComments(profileFlow(isMine, replies).value, result.items)
            refreshPins(result.items)   // iOS 65001a63, Desktop's audit 2026-12-07 M12
            if (isMine) myProfileLoadedAt = System.currentTimeMillis()
            else posterProfileLoaded = pubkey to System.currentTimeMillis()
        }
        updatePaging(key) {
            it.copy(cursor = result.cursor, hasMore = result.hasMore, isLoadingMore = false, error = result.error)
        }
    }

    private fun profileFlow(isMine: Boolean, replies: Boolean): MutableStateFlow<List<KaPostDraft>> =
        when {
            isMine && replies -> _myProfileReplies
            isMine -> _myProfilePosts
            replies -> _posterProfileReplies
            else -> _posterProfilePosts
        }

    /** The pubkey a profile screen is showing - mine derives from the wallet, theirs is carried. */
    fun profilePubkey(isMine: Boolean): String? =
        if (isMine) try { kaPostsService.requesterPubkey() } catch (_: Exception) { null }
        else _posterProfile.value?.pubkey

    /** Endless scroll for a profile's Posts or Replies tab. */
    fun loadMoreProfile(isMine: Boolean, replies: Boolean, manual: Boolean = false) {
        val pubkey = profilePubkey(isMine) ?: return
        val key = pageProfile(pubkey, isMine, replies)
        val state = pagingState(key)
        if (state.isLoadingMore || !state.hasMore || !surfaceLoaded(key)) return
        if (state.stalled && !manual) return
        val generation = generations[key] ?: 0
        updatePaging(key) { it.copy(isLoadingMore = true, error = null, stalled = false) }
        loadMoreJobs[key] = viewModelScope.launch {
            val flow = profileFlow(isMine, replies)
            val result = accumulate(
                startCursor = state.cursor,
                target = TARGET_NEW_ROWS,
                seenIds = flow.value.mapNotNull { it.remoteId }.toSet(),
                idOf = KPost::id,
                map = { post -> mapRemotePost(post)?.takeIf { replies || it.parentRemoteId == null } },
                isVisible = { true },
                fetch = { before ->
                    if (replies) kaPostsService.fetchUserRepliesPage(pubkey, PAGE_LIMIT, before)
                    else kaPostsService.fetchUserPostsPage(pubkey, PAGE_LIMIT, before)
                },
            )
            if (generations[key] != generation) return@launch
            if (result.items.isNotEmpty()) flow.value = appendUnique(flow.value, result.items)
            refreshPins(result.items)   // iOS 65001a63, Desktop's audit 2026-12-07 M12
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    hasMore = if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                    stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    /** Pull-to-refresh on a profile: page one of the tab being looked at (iOS profileFeedPage). */
    suspend fun refreshProfileTab(isMine: Boolean, replies: Boolean) {
        val pubkey = profilePubkey(isMine) ?: return
        loadProfileTab(pubkey, isMine, replies)
    }

    fun loadMyProfile() {
        viewModelScope.launch {
            val pubkey = try { kaPostsService.requesterPubkey() } catch (_: Exception) { return@launch }
            val owner = myAddress().orEmpty()
            _isLoadingMyProfile.value = _myProfilePosts.value.isEmpty()
            try {
                val details = try { kaPostsService.fetchUserDetails(pubkey) } catch (_: Exception) { null }
                if (details != null) {
                    // Never count yourself as your own follower - followedUser with both sides
                    // being us means a stale on-chain self-follow from before the rule. Display
                    // without it and submit a one-time unfollow scrub.
                    if (details.followedUser == true) {
                        _myFollowersCount.value = ((details.followersCount ?: 0) - 1).coerceAtLeast(0)
                        if (!selfUnfollowScrubbed) {
                            selfUnfollowScrubbed = true
                            launch {
                                // Only when the chain itself shows the self-follow: the indexer's
                                // word alone never spends a fee (audit L9).
                                if (chainPosts.followsSelfOnChain(pubkey) != true) return@launch
                                try { kaPostsService.submitFollow(false, pubkey, expectedOwner = owner) } catch (_: Exception) {}
                            }
                        }
                    } else {
                        _myFollowersCount.value = details.followersCount
                    }
                }
                // Replies come from get-replies?user= - the indexer's get-posts never returns them.
                val postsDeferred = async { loadProfileTab(pubkey, isMine = true, replies = false) }
                val repliesDeferred = async { loadProfileTab(pubkey, isMine = true, replies = true) }
                postsDeferred.await()
                repliesDeferred.await()
            } catch (e: Exception) {
                Log.w(TAG, "My profile load failed", e)
            } finally {
                _isLoadingMyProfile.value = false
            }
        }
    }

    data class PosterProfile(
        val address: String,
        val pubkey: String?,
        val followersCount: Int? = null,
        val followingCount: Int? = null,
        val isLoading: Boolean = true,
        /** New each time one is opened: its page's tab and place belong to that opening. */
        val openedId: Long = 0L,
    )

    /** The open profile waits, loaded, under a post opened from it: Back shows it where it was (iOS 3404f8b7, audit
     *  2026-12-29: it loaded again from the top). */
    private val _posterProfileHidden = MutableStateFlow(false)
    val posterProfileHidden: StateFlow<Boolean> = _posterProfileHidden.asStateFlow()
    private var posterProfilesOpened = 0L

    fun hidePosterProfile() {
        if (_posterProfile.value != null) _posterProfileHidden.value = true
    }

    /**
     * A profile with a post of it open, and another profile opened from that post over it: kept as it was, so Back goes to
     * the post, then to the profile (iOS 5.7 `ProfileLevel`, audit 2026-12-31 M2). Its lists stay among [allPostLists], so
     * a like or an edit meanwhile lands in them too.
     */
    private class PosterProfileLevel(
        val profile: PosterProfile,
        val posts: MutableStateFlow<List<KaPostDraft>>,
        val replies: MutableStateFlow<List<KaPostDraft>>,
        val postsPage: PagingState,
        val repliesPage: PagingState,
        val loaded: Pair<String, Long>?,
    )

    /** The profiles under the one on screen, lowest first. */
    @Volatile
    private var posterProfilesBelow: List<PosterProfileLevel> = emptyList()

    /** The openings kept: their pages' tab and place are kept with them. */
    fun posterProfilesKept(): Set<Long> =
        (posterProfilesBelow.map { it.profile.openedId } + listOfNotNull(_posterProfile.value?.openedId)).toSet()

    /** Back from the post: the same profile, as it was left ([openedId]); loaded again only when its load failed or was cut
     *  short. */
    fun returnToPosterProfile(address: String, pubkey: String?, openedId: Long) {
        fun isWhole(profile: PosterProfile) = profile.followersCount != null
        val waiting = _posterProfile.value
        if (_posterProfileHidden.value && waiting?.openedId == openedId && (waiting.isLoading || isWhole(waiting))) {
            _posterProfileHidden.value = false
            return
        }
        val at = posterProfilesBelow.indexOfLast { it.profile.openedId == openedId }
        val level = posterProfilesBelow.getOrNull(at)
        if (at >= 0) posterProfilesBelow = posterProfilesBelow.take(at)
        // what's still on screen is another's: never kept under the one coming back
        _posterProfileHidden.value = false
        if (level == null || level.profile.isLoading || !isWhole(level.profile)) {
            openPosterProfile(address, pubkey)
            return
        }
        posterProfileJob?.cancel()
        posterProfileJob = null
        retirePosterProfileSurfaces()
        _posterProfile.value = level.profile
        _posterProfilePosts.value = level.posts.value
        _posterProfileReplies.value = level.replies.value
        posterProfileLoaded = level.loaded
        level.profile.pubkey?.let { key ->
            // past the generations of the one that closed, so nothing of its late answers lands here
            for ((replies, page) in listOf(false to level.postsPage, true to level.repliesPage)) {
                val surface = pageProfile(key, isMine = false, replies = replies)
                resetSurface(surface)
                updatePaging(surface) { page.copy(isLoadingMore = false) }
            }
        }
    }

    private val _posterProfile = MutableStateFlow<PosterProfile?>(null)
    val posterProfile: StateFlow<PosterProfile?> = _posterProfile.asStateFlow()
    private val _posterProfilePosts = MutableStateFlow<List<KaPostDraft>>(emptyList())
    val posterProfilePosts: StateFlow<List<KaPostDraft>> = _posterProfilePosts.asStateFlow()

    init {
        // After the profile lists exist (declared above this): the posts reposted in each list, fetched whole as the
        // list changes or a repost of a repost names its post (iOS 1d15c7e6 `fetchRepostOriginals`).
        viewModelScope.launch {
            combine(
                combine(_localPosts, _globalPosts, _followingPosts) { a, b, c -> a + b + c },
                combine(_myProfilePosts, _posterProfilePosts) { a, b -> a + b },
                repostOrigins.originsFound,
            ) { feeds, profiles, _ -> feeds + profiles }
                .conflate()
                .collect { fetchRepostOriginals(it) }
        }
    }
    private val _posterProfileReplies = MutableStateFlow<List<KaPostDraft>>(emptyList())
    val posterProfileReplies: StateFlow<List<KaPostDraft>> = _posterProfileReplies.asStateFlow()

    /**
     * A snapshot of EVERY list a post can live in, re-emitted whenever any of them changes.
     *
     * [findPost]/[findParent] read plain `StateFlow.value`, which Compose cannot observe - a view
     * that resolves a post by id (the thread overlay) would otherwise keep rendering the object it
     * captured when it first opened, so fetched replies, expanded sub-threads and just-submitted
     * replies would never appear. Collecting this in the composable makes those resolutions
     * recompose. Declared after every backing flow above so property init order is satisfied.
     */
    val postTree: StateFlow<List<List<KaPostDraft>>> = combine(
        listOf(
            _localPosts, _globalPosts, _followingPosts, _posterProfilePosts, _posterProfileReplies,
            _myProfilePosts, _myProfileReplies, _chainPosts,
        )
    ) { lists -> lists.toList() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The load for the profile now on screen; cancelled when another opens or it closes. */
    private var posterProfileJob: Job? = null

    /**
     * Writes into the poster profile only while it is still [address] (and, once resolved,
     * [pubkey]) - a slow load for a profile that has since been replaced never lands in the next
     * one (iOS ties the load to the profile with `.task(id: target.id)`).
     */
    private fun updatePosterProfileIf(address: String, pubkey: String?, change: (PosterProfile) -> PosterProfile) {
        val current = _posterProfile.value ?: return
        if (current.address != address) return
        if (pubkey != null && current.pubkey != null && current.pubkey != pubkey) return
        _posterProfile.value = change(current)
    }

    fun openPosterProfile(address: String, handedPubkey: String?) {
        // The previous profile's load stops here: its follower counts and loading state belong
        // to that profile, not the one opening now.
        posterProfileJob?.cancel()
        // opened from a post of the one that waits under it: that one stays as it was (iOS 5.7)
        _posterProfile.value?.takeIf { _posterProfileHidden.value }?.let { waiting ->
            fun page(replies: Boolean) = waiting.pubkey?.let { pagingState(pageProfile(it, isMine = false, replies = replies)) } ?: PagingState()
            posterProfilesBelow = posterProfilesBelow + PosterProfileLevel(
                waiting, MutableStateFlow(_posterProfilePosts.value), MutableStateFlow(_posterProfileReplies.value),
                page(false), page(true), posterProfileLoaded,
            )
        }
        // The two poster lists are shared by every profile that opens in them, so retire the
        // outgoing profile's paging surfaces: an in-flight load-more for the previous account
        // must not append its rows into the account now on screen.
        retirePosterProfileSurfaces()
        posterProfilesOpened++
        _posterProfileHidden.value = false
        _posterProfile.value = PosterProfile(address = address, pubkey = handedPubkey, openedId = posterProfilesOpened)
        _posterProfilePosts.value = emptyList()
        _posterProfileReplies.value = emptyList()
        posterProfileJob = viewModelScope.launch {
            // No pubkey handed over: the address gives the x-only key, but a K key starts with 02
            // or 03 (about half of all users post with 03) - the key is the one the indexer's
            // DATA names (iOS 9fe4dd3 / 0a0c914, XP-034, IOS-099 / AND-047). The profile's pubkey
            // is what Follow uses, so it is a handed or resolved one, never a guess.
            val pubkey = handedPubkey ?: resolveKaPostsPubkey(address)
            // another profile opened meanwhile: this one is no longer on screen
            if (_posterProfile.value?.address != address) return@launch
            if (pubkey == null) {
                updatePosterProfileIf(address, null) { it.copy(isLoading = false) }
                return@launch
            }
            if (handedPubkey == null) updatePosterProfileIf(address, null) { it.copy(pubkey = pubkey) }
            try {
                val details = try {
                    kaPostsService.fetchUserDetails(pubkey)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                // Replies come from get-replies?user= - the indexer's get-posts never returns them.
                val postsDeferred = async { loadProfileTab(pubkey, isMine = false, replies = false) }
                val repliesDeferred = async { loadProfileTab(pubkey, isMine = false, replies = true) }
                postsDeferred.await()
                repliesDeferred.await()
                updatePosterProfileIf(address, pubkey) {
                    it.copy(
                        followersCount = details?.followersCount,
                        followingCount = details?.followingCount,
                        isLoading = false,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Poster profile load failed", e)
                updatePosterProfileIf(address, pubkey) { it.copy(isLoading = false) }
            }
        }
    }

    /**
     * The K pubkey behind an address: "02" or "03" + its x-only key, as the indexer's DATA names
     * it - the stored key on the person's posts, else replies - checked against the address ([kaPostsKeyNamed])
     * (iOS `resolveKaPostsPubkey`, 0a0c914). Never the probe: the indexer answers a probe in
     * either parity form, so returning whichever probe "had data" handed back the 02 guess for an
     * 03 user, and Follow posted it on chain (IOS-099 / AND-047). Not get-user-details either: it
     * ECHOES the key it was asked with (iOS 21e1c5d, verified live: asked with 02 it answers 02
     * for an 03 user). Null when no post names the key; Follow then stays local-only.
     */
    private suspend fun resolveKaPostsPubkey(address: String): String? {
        val even = KaPostsService.kapostPubkeyFromAddress(address) ?: return null
        val xOnly = even.drop(2).lowercase()
        val candidates = listOf(even.lowercase(), "03$xOnly")
        for (candidate in candidates) {
            val posts = try {
                kaPostsService.fetchUserPostsPage(candidate, limit = 1).items
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            posts?.firstNotNullOfOrNull { kaPostsKeyNamed(it.userPublicKey as String?, xOnly) }?.let { return it }
        }
        // The deployed get-posts ignores includeReplies, so someone who has only ever replied is
        // read from get-replies - which, like get-posts, carries the STORED key (iOS 80f514e,
        // verified live).
        for (candidate in candidates) {
            val replies = try {
                kaPostsService.fetchUserRepliesPage(candidate, limit = 1).items
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            replies?.firstNotNullOfOrNull { kaPostsKeyNamed(it.userPublicKey as String?, xOnly) }?.let { return it }
        }
        return null
    }

    /** Every one of them, with what's under a post too. */
    fun closeAllPosterProfiles() {
        posterProfilesBelow = emptyList()
        closePosterProfile()
    }

    /** The one on screen: what it was opened over comes back. */
    fun closePosterProfile() {
        posterProfileJob?.cancel()
        posterProfileJob = null
        retirePosterProfileSurfaces()
        _posterProfileHidden.value = false
        _posterProfile.value = null
    }

    private fun retirePosterProfileSurfaces() {
        val previous = _posterProfile.value?.pubkey ?: return
        resetSurface(pageProfile(previous, isMine = false, replies = false))
        resetSurface(pageProfile(previous, isMine = false, replies = true))
        // resetSurface marks a surface as "loaded"; a closed profile has not been.
        generations.remove(pageProfile(previous, isMine = false, replies = false))
        generations.remove(pageProfile(previous, isMine = false, replies = true))
    }

    // MARK: - Notifications (actions on MY content)

    data class NotificationItem(
        val id: String,          // the ACTION's txid
        val actorAddress: String,
        val kind: Kind,
        val snippet: String?,
        val timestampMs: Long,
        /** Post to open in-app on row tap; null for follows. */
        val targetTxId: String?,
        /** Tips only: what the tip paid, in sompi (iOS 09f6ae0). */
        val tipAmountSompi: Long? = null,
    ) {
        enum class Kind { LIKE, DISLIKE, REPLY, QUOTE, REPOST, FOLLOW, MENTION, TIP, OTHER }
    }

    private val _notifications = MutableStateFlow<List<NotificationItem>>(emptyList())
    val notifications: StateFlow<List<NotificationItem>> = _notifications.asStateFlow()
    private val _isLoadingNotifications = MutableStateFlow(false)
    val isLoadingNotifications: StateFlow<Boolean> = _isLoadingNotifications.asStateFlow()

    /**
     * Which KaPosts activity the user wants to hear about, as a snapshot readable without
     * suspending - [mapNotification] runs inside a mapping lambda and cannot await DataStore.
     */
    private data class KaPostsNotifyPrefs(
        val likes: Boolean = true,
        val dislikes: Boolean = true,
        val comments: Boolean = true,
        val reposts: Boolean = true,
        val follows: Boolean = true,
        val mentions: Boolean = true,
    ) {
        /** Mirrors AppSettingsRepository.shouldNotifyKaPostsAction exactly. */
        fun allows(contentType: String?, voteType: String?): Boolean = when (contentType) {
            "vote" -> if (voteType == "downvote") dislikes else likes
            "reply" -> comments
            "quote" -> reposts
            "follow" -> follows
            "mention" -> mentions
            else -> true
        }
    }

    private val notifyPrefs: kotlinx.coroutines.flow.StateFlow<KaPostsNotifyPrefs> =
        combine(
            settings.kaPostsNotifyLikes,
            settings.kaPostsNotifyDislikes,
            settings.kaPostsNotifyComments,
            settings.kaPostsNotifyReposts,
            settings.kaPostsNotifyFollows,
        ) { likes, dislikes, comments, reposts, follows ->
            KaPostsNotifyPrefs(likes, dislikes, comments, reposts, follows)
        }.combine(settings.kaPostsNotifyMentions) { prefs, mentions ->
            prefs.copy(mentions = mentions)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, KaPostsNotifyPrefs())

    /** Muted and blocked accounts read from the store as a load starts, so the first page can't
     *  slip past [muted]/[blocked] before they have loaded (iOS drops hidden actors). */
    @Volatile private var notificationsHidden: Set<String> = emptySet()

    private suspend fun refreshNotificationsHidden() {
        val wallet = myAddress() ?: return
        notificationsHidden = settings.kapostsMuted(wallet).first() + settings.kapostsBlocked(wallet).first()
    }

    /**
     * Wire notification -> row. Null drops it entirely (our own actions, muted/blocked actors),
     * which is the notification stream's own filter-shrinkage - the fetch loop keeps paging until
     * enough rows survive it.
     */
    private fun mapNotification(n: com.kachat.app.services.KNotification): NotificationItem? {
        // deleted or cleared from the bell (iOS a0271930, owner 2026-11-28)
        if (unseenStore.isRemoved(n.id, n.timestamp)) return null
        val my = myAddress()
        val address = KaPostsService.kaspaAddressFromPubkey(n.userPublicKey) ?: return null
        if (address == my || isHidden(address) || address in notificationsHidden) return null
        // A kind switched off in Settings does not belong in this list either. The switch reads
        // "do not tell me about this", and a list full of the thing you muted is the switch not
        // working.
        if (!notifyPrefs.value.allows(n.contentType, n.voteType)) return null
        val text = com.kachat.app.util.KaPostsProtocol.stripMarker(n.decodedContent ?: "").trim()
        val kind: NotificationItem.Kind
        val target: String?
        when (n.contentType) {
            "vote" -> {
                kind = if (n.voteType == "downvote") NotificationItem.Kind.DISLIKE else NotificationItem.Kind.LIKE
                target = n.contentId
            }
            // A tip names the post it paid for (KAPOSTS_INDEXER.md 5.11); the row opens it.
            "tip" -> { kind = NotificationItem.Kind.TIP; target = n.contentId }
            // The row targets the REPLY itself (iOS). Landing on it goes through the same
            // reply rule as a shared link: the parent's thread opens with this reply spliced
            // into the comments and scrolled into view - see [openSharedPost].
            "reply" -> { kind = NotificationItem.Kind.REPLY; target = n.id }
            "quote" -> {
                kind = if (text.isEmpty()) NotificationItem.Kind.REPOST else NotificationItem.Kind.QUOTE
                target = if (text.isEmpty()) n.contentId else n.id
            }
            "follow" -> { kind = NotificationItem.Kind.FOLLOW; target = null }
            // A mention's acting content IS the post/comment mentioning you — fall back to
            // the notification's own txid when contentId is empty, else the row has no target.
            "mention" -> { kind = NotificationItem.Kind.MENTION; target = n.contentId?.takeIf { it.isNotEmpty() } ?: n.id }
            else -> { kind = NotificationItem.Kind.OTHER; target = n.contentId }
        }
        return NotificationItem(
            id = n.id, actorAddress = address, kind = kind,
            snippet = text.ifEmpty { null }, timestampMs = n.timestamp, targetTxId = target,
            tipAmountSompi = if (kind == NotificationItem.Kind.TIP) n.tipAmountSompi else null,
        )
    }

    /** The Notifications screen is on screen: the poller drops its banners meanwhile (iOS). */
    fun setNotificationsScreenVisible(visible: Boolean) {
        notificationPoller.isNotificationsScreenVisible = visible
    }

    /** Coming back to the Notifications tab keeps what was scrolled in for two minutes, unless
     *  something arrived since; pull to refresh still reloads ([loadNotifications], iOS e5a9b11).
     *  Stamped only once a load worked (iOS 33095ac). */
    suspend fun loadNotificationsOnAppear() {
        val at = notificationsAppearedAt
        if (at > 0L && System.currentTimeMillis() - at < 120_000L && unseenStore.lastArrivalAt < at) return
        if (loadNotifications()) notificationsAppearedAt = System.currentTimeMillis()
    }

    /** The indexer answered again: the real list, stamped like any load that worked (iOS ee5ec98). */
    suspend fun reloadNotificationsAfterOutage() {
        if (loadNotifications()) notificationsAppearedAt = System.currentTimeMillis()
    }

    /** Page one of the notifications. Returns whether it loaded (iOS 33095ac). */
    suspend fun loadNotifications(): Boolean {
        refreshNotificationsHidden()
        val key = PAGE_NOTIFICATIONS
        val generation = resetSurface(key)
        _isLoadingNotifications.value = true
        try {
            var newestSeen = 0L
            val stop = ClearedPagingStop(unseenStore)
            val result = accumulate(
                startCursor = null,
                target = TARGET_NEW_ROWS,
                seenIds = emptySet(),
                idOf = com.kachat.app.services.KNotification::id,
                map = { n ->
                    newestSeen = maxOf(newestSeen, n.timestamp)
                    mapNotification(n)
                },
                isVisible = { true },
                // a reply listed as a reply and as a mention reads "replied" (iOS 5372bdbf `oneRowPerAction`)
                fetch = { before ->
                    stop.fetch { kaPostsService.fetchNotificationsPage(PAGE_LIMIT, before) }
                        .let { it.copy(items = KaPostsService.oneRowPerAction(it.items)) }
                },
            )
            if (generations[key] != generation) return false
            if (result.error == null || result.items.isNotEmpty()) {
                _notifications.value = result.items
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor, hasMore = result.hasMore && !stop.reached, isLoadingMore = false,
                    error = result.error, stalled = result.stalled && !stop.reached,
                )
            }
            // What was just displayed should not ping later: advance the poller's watermark
            // and take down any KaPosts banners still in the shade (iOS markSeen).
            myAddress()?.let { address -> notificationPoller.markSeen(address, newestSeen) }
            return result.error == null
        } finally {
            _isLoadingNotifications.value = false
        }
    }

    fun loadMoreNotifications(manual: Boolean = false) {
        val key = PAGE_NOTIFICATIONS
        val state = pagingState(key)
        if (state.isLoadingMore || !state.hasMore || !surfaceLoaded(key)) return
        if (state.stalled && !manual) return
        if (_isLoadingNotifications.value) return
        val generation = generations[key] ?: 0
        updatePaging(key) { it.copy(isLoadingMore = true, error = null, stalled = false) }
        loadMoreJobs[key] = viewModelScope.launch {
            val stop = ClearedPagingStop(unseenStore)
            val result = accumulate(
                startCursor = state.cursor,
                target = TARGET_NEW_ROWS,
                seenIds = _notifications.value.map { it.id }.toSet(),
                idOf = com.kachat.app.services.KNotification::id,
                map = { mapNotification(it) },
                isVisible = { true },
                // a reply listed as a reply and as a mention reads "replied" (iOS 5372bdbf `oneRowPerAction`)
                fetch = { before ->
                    stop.fetch { kaPostsService.fetchNotificationsPage(PAGE_LIMIT, before) }
                        .let { it.copy(items = KaPostsService.oneRowPerAction(it.items)) }
                },
            )
            if (generations[key] != generation) return@launch
            // Same duplicate-drop as appendUnique: notification ids key their LazyColumn rows.
            if (result.items.isNotEmpty()) {
                val ids = _notifications.value.mapTo(HashSet()) { it.id }
                _notifications.value = _notifications.value + result.items.filterNot { it.id in ids }
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    hasMore = if (stop.reached) false else if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                    stalled = result.stalled && !stop.reached,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    /** Swipe to delete a KaPost row in the bell (iOS a0271930): gone for good on this phone. */
    fun dismissNotification(id: String) {
        unseenStore.dismiss(id)
        _notifications.value = _notifications.value.filterNot { it.id == id }
    }

    /**
     * The bell's Clear All, KaPost's half (iOS a0271930 `clearAll`): everything up to the newest
     * row loaded stays out, since the indexer serves it again, and paging stops.
     *
     * Only rows actually loaded set the cut-off (audit 2026-11-28 M9): with none yet (still
     * loading, the indexer down) nothing unseen is hidden for good. The page starts over, so a
     * load still in flight can't put cleared rows back.
     *
     * Posts switched off (audit 2026-11-29 N3): its rows aren't listed, so none of them is
     * cleared, and Posts' cut-off stays where it was (iOS `loadPage` keeps `items = []` while
     * Posts is off, so `newestLoaded` is nil).
     */
    fun clearAllNotifications(postsOn: Boolean = com.kachat.app.ui.KaPostsFeature.isEnabled) {
        clearAllCutOff(_notifications.value.map { it.timestampMs }, postsOn)?.let { unseenStore.clearAll(it) }
        resetSurface(PAGE_NOTIFICATIONS)
        _notifications.value = emptyList()
        // the page dropped with it doesn't end the spinner (iOS 5.7, audit 2026-12-31)
        _isLoadingNotifications.value = false
        updatePaging(PAGE_NOTIFICATIONS) { it.copy(hasMore = false, isLoadingMore = false, error = null, stalled = false) }
    }

    // One notifications load's stop at Clear All's cut-off: [ClearedPagingStop] (its own file).

    // MARK: - Engagement (who liked/disliked/reposted/quoted a post)

    data class EngagementEntry(val actionTxId: String, val actorAddress: String, val timestampMs: Long)
    data class EngagementLists(
        val likes: List<EngagementEntry> = emptyList(),
        val dislikes: List<EngagementEntry> = emptyList(),
        val reposts: List<EngagementEntry> = emptyList(),
        val quotes: List<EngagementEntry> = emptyList(),
    )

    /** One actor row paired with the bucket it belongs in, so paging can count per-kind. */
    private data class KindedEntry(val kind: String, val entry: EngagementEntry)

    private val _engagementLists = MutableStateFlow<EngagementLists?>(null)
    val engagementLists: StateFlow<EngagementLists?> = _engagementLists.asStateFlow()
    private val _engagementLoaded = MutableStateFlow(false)
    val engagementLoaded: StateFlow<Boolean> = _engagementLoaded.asStateFlow()

    /** The read failed with nothing to show: it says nothing about how many (iOS 5.7, audit 2026-12-31-2 L). */
    private val _engagementFailed = MutableStateFlow(false)
    val engagementFailed: StateFlow<Boolean> = _engagementFailed.asStateFlow()

    /** The wire `kind` behind each Post Activity tab, in tab order. */
    fun engagementKindFor(tab: Int): String = when (tab) {
        0 -> "upvote"
        1 -> "downvote"
        2 -> "repost"
        else -> "quote"
    }

    private fun appendEngagement(base: EngagementLists, rows: List<KindedEntry>): EngagementLists {
        val likes = base.likes.toMutableList()
        val dislikes = base.dislikes.toMutableList()
        val reposts = base.reposts.toMutableList()
        val quotes = base.quotes.toMutableList()
        for (row in rows) {
            when (row.kind) {
                "upvote" -> likes.add(row.entry)
                "downvote" -> dislikes.add(row.entry)
                "repost" -> reposts.add(row.entry)
                "quote" -> quotes.add(row.entry)
            }
        }
        return EngagementLists(likes, dislikes, reposts, quotes)
    }

    private fun EngagementLists.allTxIds(): Set<String> =
        (likes + dislikes + reposts + quotes).map { it.actionTxId }.toSet()

    private fun mapEngagement(row: com.kachat.app.services.KEngagementEntry): KindedEntry? {
        val address = KaPostsService.kaspaAddressFromPubkey(row.actorPubkey) ?: return null
        if (row.kind !in setOf("upvote", "downvote", "repost", "quote")) return null
        return KindedEntry(row.kind, EngagementEntry(row.actionTxId, address, row.timestamp))
    }

    /**
     * Actor lists from the fork's get-post-engagement (works for ANY post), falling back to the
     * notification-stream derivation for OWN posts on older deployments. The fallback is a single
     * shot with no cursor, so it ends the surface immediately.
     */
    fun loadEngagement(post: KaPostDraft) {
        val postId = post.remoteId ?: run {
            _engagementLists.value = null
            _engagementLoaded.value = true
            _engagementFailed.value = false
            return
        }
        val key = pageEngagement(postId)
        val generation = resetSurface(key)
        _engagementLists.value = null
        _engagementLoaded.value = false
        _engagementFailed.value = false
        loadMoreJobs[key] = viewModelScope.launch {
            val result = accumulate(
                startCursor = null,
                target = TARGET_NEW_ROWS,
                seenIds = emptySet(),
                idOf = com.kachat.app.services.KEngagementEntry::actionTxId,
                map = { mapEngagement(it) },
                isVisible = { true },
                fetch = { before -> kaPostsService.fetchPostEngagementPage(postId, "all", PAGE_LIMIT, before) },
            )
            if (generations[key] != generation) return@launch
            if (result.error != null && result.items.isEmpty()) {
                val fallback = engagementFromNotifications(post, postId)
                _engagementLists.value = fallback
                _engagementFailed.value = fallback == null
                updatePaging(key) { it.copy(hasMore = false, isLoadingMore = false) }
            } else {
                _engagementLists.value = appendEngagement(EngagementLists(), result.items)
                updatePaging(key) {
                    it.copy(cursor = result.cursor, hasMore = result.hasMore, isLoadingMore = false, error = null)
                }
            }
            _engagementLoaded.value = true
            loadMoreJobs.remove(key)
        }
    }

    /** Endless scroll for Post Activity, targeting the tab the reader is actually on. */
    fun loadMoreEngagement(post: KaPostDraft, tab: Int, manual: Boolean = false) {
        val postId = post.remoteId ?: return
        val key = pageEngagement(postId)
        val state = pagingState(key)
        if (state.isLoadingMore || !state.hasMore || !surfaceLoaded(key)) return
        if (state.stalled && !manual) return
        val wantedKind = engagementKindFor(tab)
        val generation = generations[key] ?: 0
        updatePaging(key) { it.copy(isLoadingMore = true, error = null, stalled = false) }
        loadMoreJobs[key] = viewModelScope.launch {
            val base = _engagementLists.value ?: EngagementLists()
            val result = accumulate(
                startCursor = state.cursor,
                target = TARGET_NEW_ROWS,
                seenIds = base.allTxIds(),
                idOf = com.kachat.app.services.KEngagementEntry::actionTxId,
                map = { mapEngagement(it) },
                // The stream carries all four kinds; only rows for the open tab move it forward.
                isVisible = { it.kind == wantedKind },
                fetch = { before -> kaPostsService.fetchPostEngagementPage(postId, "all", PAGE_LIMIT, before) },
            )
            if (generations[key] != generation) return@launch
            if (result.items.isNotEmpty()) {
                _engagementLists.value = appendEngagement(_engagementLists.value ?: EngagementLists(), result.items)
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    hasMore = if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                    stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    private suspend fun engagementFromNotifications(post: KaPostDraft, postId: String): EngagementLists? {
        if (post.posterAddress != myAddress()) return null
        return try {
            val raw = kaPostsService.fetchNotifications(limit = 100)
            val rows = mutableListOf<KindedEntry>()
            for (n in raw) {
                if (n.contentId != postId) continue
                val address = KaPostsService.kaspaAddressFromPubkey(n.userPublicKey) ?: continue
                val entry = EngagementEntry(n.id, address, n.timestamp)
                when (n.contentType) {
                    "vote" -> when (n.voteType) {
                        "upvote" -> rows.add(KindedEntry("upvote", entry))
                        "downvote" -> rows.add(KindedEntry("downvote", entry))
                    }
                    "quote" -> {
                        val text = com.kachat.app.util.KaPostsProtocol.stripMarker(n.decodedContent ?: "").trim()
                        rows.add(KindedEntry(if (text.isEmpty()) "repost" else "quote", entry))
                    }
                }
            }
            appendEngagement(EngagementLists(), rows)
        } catch (e: Exception) {
            Log.w(TAG, "Engagement fallback failed", e)
            null
        }
    }

    // MARK: - Follow lists (Following / Followers with quick toggle)

    data class FollowEntry(val address: String, val pubkey: String?, val timestampMs: Long?)

    /** Null until the open follow list has loaded once. */
    private val _followEntries = MutableStateFlow<List<FollowEntry>?>(null)
    val followEntries: StateFlow<List<FollowEntry>?> = _followEntries.asStateFlow()

    private fun mapFollowUser(user: com.kachat.app.services.KFollowUser): FollowEntry? {
        val address = KaPostsService.kaspaAddressFromPubkey(user.userPublicKey) ?: return null
        if (address == myAddress()) return null   // never list yourself
        return FollowEntry(address, user.userPublicKey, user.timestamp)
    }

    /**
     * Locally-stored follows the indexer hasn't caught up on, for the tail of the OWN following
     * list. Recomputed against the server rows on every page (iOS): they always sit after
     * whatever the server has returned so far, and a row the server then delivers drops out of
     * the tail rather than appearing twice.
     */
    private fun localOnlyFollows(existing: List<FollowEntry>): List<FollowEntry> {
        val my = myAddress()
        val seen = existing.map { it.address }.toSet()
        return following.value.filter { it !in seen && it != my }.sorted()
            .map { FollowEntry(it, null, null) }
    }

    /**
     * Page one of a follow list. Server order (newest first) is kept as delivered, page after
     * page, so appending can never reshuffle what is already on screen (iOS).
     */
    /// targetPubkey null = the signed-in user's own list (loaded via requesterPubkey, with
    /// locally-stored follows merged in); non-null = another profile's list, server rows only.
    fun loadFollowList(followers: Boolean, targetPubkey: String? = null) {
        val key = pageFollowList(followers)
        // Followers and Following share one list holder (only one is ever open), so retire the
        // other kind's surface - its in-flight page must not land in the list now on screen.
        resetSurface(pageFollowList(!followers))
        generations.remove(pageFollowList(!followers))
        val generation = resetSurface(key)
        val isOwnList = targetPubkey == null
        _followEntries.value = null
        loadMoreJobs[key] = viewModelScope.launch {
            val pubkey = targetPubkey ?: try { kaPostsService.requesterPubkey() } catch (e: Exception) {
                Log.w(TAG, "Follow list load failed", e)
                _followEntries.value = emptyList()
                updatePaging(key) { it.copy(hasMore = false) }
                return@launch
            }
            val result = accumulate(
                startCursor = null,
                target = TARGET_NEW_ROWS,
                seenIds = emptySet(),
                idOf = com.kachat.app.services.KFollowUser::userPublicKey,
                map = { mapFollowUser(it) },
                isVisible = { true },
                fetch = { before -> kaPostsService.fetchFollowListPage(pubkey, followers, FOLLOW_PAGE_LIMIT, before) },
            )
            if (generations[key] != generation) return@launch
            val rows = result.items
            _followEntries.value = if (isOwnList && !followers) rows + localOnlyFollows(rows) else rows
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor, hasMore = result.hasMore, isLoadingMore = false,
                    error = result.error, stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    fun loadMoreFollowList(followers: Boolean, targetPubkey: String? = null, manual: Boolean = false) {
        val key = pageFollowList(followers)
        val state = pagingState(key)
        if (state.isLoadingMore || !state.hasMore || !surfaceLoaded(key)) return
        if (state.stalled && !manual) return
        val generation = generations[key] ?: 0
        val isOwnList = targetPubkey == null
        updatePaging(key) { it.copy(isLoadingMore = true, error = null, stalled = false) }
        loadMoreJobs[key] = viewModelScope.launch {
            val existing = _followEntries.value.orEmpty()
            val pubkey = targetPubkey ?: try { kaPostsService.requesterPubkey() } catch (_: Exception) {
                updatePaging(key) { it.copy(isLoadingMore = false, hasMore = false) }
                return@launch
            }
            val result = accumulate(
                startCursor = state.cursor,
                target = TARGET_NEW_ROWS,
                seenIds = existing.mapNotNull { it.pubkey }.toSet(),
                idOf = com.kachat.app.services.KFollowUser::userPublicKey,
                map = { mapFollowUser(it) },
                isVisible = { true },
                fetch = { before -> kaPostsService.fetchFollowListPage(pubkey, followers, FOLLOW_PAGE_LIMIT, before) },
            )
            if (generations[key] != generation) return@launch
            if (result.items.isNotEmpty()) {
                // Drop the local-only tail before re-appending, so the server rows that just
                // arrived always sit above it.
                val serverRows = existing.filter { it.pubkey != null } + result.items
                _followEntries.value =
                    if (isOwnList && !followers) serverRows + localOnlyFollows(serverRows) else serverRows
            }
            updatePaging(key) {
                it.copy(
                    cursor = result.cursor,
                    hasMore = if (result.error != null) it.hasMore else result.hasMore,
                    isLoadingMore = false,
                    error = result.error,
                    stalled = result.stalled,
                )
            }
            loadMoreJobs.remove(key)
        }
    }

    // MARK: - Chat handoff + bookmarks

    /**
     * Posters usually aren't saved contacts yet - creates a minimal one first (same as
     * broadcasts' sender profiles) so the chat screen has something to load.
     */
    fun ensureContactExists(address: String, onReady: (String) -> Unit) {
        viewModelScope.launch {
            if (chatRepository.getContact(address) == null) {
                chatRepository.addContact(
                    com.kachat.app.models.ContactEntity(
                        id = address,
                        walletAddress = walletManager.getAddress(),
                        alias = null,
                        knsName = null,
                        publicKeyHex = null,
                    )
                )
            }
            onReady(address)
        }
    }

    /** Bookmarks change (a tap, an account switch): the Bookmarks screen reads it to redraw. */
    val bookmarksRevision: StateFlow<Int> = bookmarkStore.revision

    /**
     * Everything bookmarked, posts and comments alike, newest first (iOS f954738). Saved
     * bookmarks come from wherever the post is loaded; ones that aren't are fetched by id when
     * the screen opens ([loadMissingBookmarks]). A post not on chain yet keeps its bookmark in
     * memory only.
     */
    fun bookmarkedPosts(): List<KaPostDraft> {
        val hidden = muted.value + blocked.value
        val ids = bookmarkStore.ids()
        val loaded = loadedPosts(ids.toSet())
        val saved = ids.mapNotNull { id -> loaded[id]?.copy(bookmarkedByMe = true) }
        fun collect(list: List<KaPostDraft>): List<KaPostDraft> =
            list.flatMap { listOf(it) + collect(it.comments) }
        val unsent = collect(_localPosts.value).filter { it.remoteId == null && it.bookmarkedByMe }
        return (saved + unsent)
            .filter { it.posterAddress !in hidden }
            .distinctBy { it.id }
            .sortedByDescending { it.timestamp }
    }

    /** The first loaded copy of each post in [ids], from every list, comment tree and thread
     *  chain, in one walk (iOS f954738 `loadedPosts(withRemoteIds:)`). */
    private fun loadedPosts(ids: Set<String>): Map<String, KaPostDraft> {
        if (ids.isEmpty()) return emptyMap()
        val found = HashMap<String, KaPostDraft>()
        fun walk(list: List<KaPostDraft>) {
            for (post in list) {
                val id = post.remoteId
                if (id != null && id in ids && id !in found) found[id] = post
                walk(post.comments)
            }
        }
        for (flow in allPostLists()) walk(flow.value)
        for (chain in _threadChains.value.values) walk(chain)
        return found
    }

    private val _isLoadingBookmarks = MutableStateFlow(false)
    val isLoadingBookmarks: StateFlow<Boolean> = _isLoadingBookmarks.asStateFlow()

    /**
     * Bookmarked posts no list has loaded: each fetched by id (indexer, then chain), newest
     * bookmark first, at most 60, into the chain-resolved list, where [bookmarkedPosts] finds
     * them (iOS f954738 `loadMissingBookmarks`). Called when the Bookmarks screen opens.
     */
    suspend fun loadMissingBookmarks() {
        if (_isLoadingBookmarks.value) return
        val ids = bookmarkStore.ids()
        val loaded = loadedPosts(ids.toSet())
        val missing = ids.filter { it !in loaded }.take(60)
        if (missing.isEmpty()) return
        _isLoadingBookmarks.value = true
        try {
            val wallet = myAddress()
            val fetched = mutableListOf<KaPostDraft>()
            for (id in missing) {
                if (myAddress() != wallet) break
                if (findPostByRemoteId(id) != null) continue
                val post = lookUpPost(id).post?.also { found ->
                    _chainPosts.value = _chainPosts.value.filterNot { it.remoteId == id } + found
                    // held for good, a pinned copy too (iOS 1e8a5e22, audit 2026-12-06 L22)
                    pinnedOpenedIds.remove(found.id)
                }
                if (post != null) fetched += post
            }
        } finally {
            _isLoadingBookmarks.value = false
        }
    }

    // MARK: - Nested threads + shared-post resolution

    /** Loads a comment's own replies into its comments (inline X-style thread expansion). */
    fun expandReplies(comment: KaPostDraft) = loadReplies(comment)

    /**
     * Where a resolved post lands: the thread to open, and - when the post was a reply - the
     * reply to scroll to once that thread is on screen.
     */
    data class ThreadLanding(val post: KaPostDraft, val scrollToRemoteId: String? = null)

    /**
     * Shared-link/notification/search landing: resolve a txid to a loaded post, refreshing the
     * feed and then own content (notification targets are usually YOUR posts, which live outside
     * the feed window). No landing when unresolvable; [SharedPost.isGone] when its author deleted it.
     *
     * A resolved target that is itself a REPLY lands on its PARENT's thread - the post that was
     * replied to on top, the reply spliced into the comments below and scrolled into view -
     * instead of presenting the bare reply as a context-free thread root (iOS openResolvedPost).
     */
    suspend fun openSharedPost(txId: String): SharedPost {
        val found = resolveSharedPost(txId)
        return SharedPost(found.post?.let { landingFor(it, includeOwnContent = true) }, found.isGone)
    }

    /** What [openSharedPost] found. */
    data class SharedPost(val landing: ThreadLanding?, val isGone: Boolean)

    /**
     * The landing for a post already in hand - a profile row, a search hit. Same reply rule as
     * [openSharedPost]: a reply opens the post it answers (iOS openProfileDetail).
     */
    suspend fun landingFor(tapped: KaPostDraft, includeOwnContent: Boolean = false): ThreadLanding {
        // a repost's row opens the post it reposted, without the repost line (iOS 1d15c7e6 `openProfileDetail`)
        val post = if (tapped.repostedBy != null) tapped.copy(repostedBy = null) else tapped
        val parentId = post.parentRemoteId?.takeIf { it.isNotEmpty() && it != post.remoteId }
        if (parentId != null) {
            var parent = findPostByRemoteId(parentId)
            if (parent == null && includeOwnContent) {
                // A reply notification always targets YOUR content: own posts and replies live
                // outside the feed window, so pull them (unless fresh) before asking the indexer
                // for one id.
                if (reloadMyProfileIfStale()) parent = findPostByRemoteId(parentId)
            }
            if (parent == null) parent = lookUpPost(parentId).post
            if (parent != null) {
                prepareThreadLanding(parent, ensureComment = post)
                return ThreadLanding(parent, scrollToRemoteId = post.remoteId)
            }
        }
        prepareThreadLanding(post, ensureComment = null)
        return ThreadLanding(post)
    }

    /**
     * A landing must show a FRESH thread: if this thread was already opened earlier in the
     * session, its cached reply page predates the very action that brought the user here
     * (loadReplies keeps existing pages by design). Retiring the surface makes the overlay's
     * loadReplies run a real page-one reload. [ensureComment] is spliced into the comments right
     * now rather than waiting for the indexer: get-replies can lag a push by seconds, so the
     * scroll target exists even before the page that contains it has loaded (iOS ensureComment).
     */
    private fun prepareThreadLanding(thread: KaPostDraft, ensureComment: KaPostDraft?) {
        thread.remoteId?.let { remoteId ->
            val key = pageThread(remoteId)
            resetSurface(key)
            generations.remove(key) // resetSurface marks "loaded"; this thread needs a reload
        }
        val ensuredId = ensureComment?.remoteId?.takeIf { it.isNotEmpty() } ?: return
        // The parent read off the chain lives only in _chainPosts, and a comment can only be
        // spliced into a post that some list holds - so make sure the thread post is held.
        if (findPost(thread.id) == null) {
            _chainPosts.value = _chainPosts.value.filterNot { it.remoteId == thread.remoteId } + thread
            pinnedOpenedIds.remove(thread.id)
        }
        mutateEverywhere(thread.id) { target ->
            if (target.comments.any { it.remoteId == ensuredId }) target
            else target.copy(comments = target.comments + ensureComment)
        }
    }

    /**
     * Own posts+replies from page one, unless they were loaded that way within the last
     * [loadGateStaleAfterMs] - findPost has already searched a fresh set, and resetting would
     * discard whatever the profile screen has scrolled in. Returns whether it fetched.
     */
    private suspend fun reloadMyProfileIfStale(): Boolean {
        val pubkey = try { kaPostsService.requesterPubkey() } catch (e: Exception) {
            Log.w(TAG, "Own-content reload skipped: no requester pubkey", e)
            return false
        }
        val hasContent = _myProfilePosts.value.isNotEmpty() || _myProfileReplies.value.isNotEmpty()
        if (hasContent && isMyProfileFresh()) return false
        // Replies come from get-replies?user= - the indexer's get-posts never returns them.
        loadProfileTab(pubkey, isMine = true, replies = false)
        loadProfileTab(pubkey, isMine = true, replies = true)
        return true
    }

    /** Same for a poster's posts+replies: skipped only when what is loaded is THIS poster's and
     *  still fresh - a different poster's pages are no help in finding their post. */
    private suspend fun reloadPosterProfileIfStale(pubkey: String) {
        val loaded = posterProfileLoaded
        val hasContent = _posterProfilePosts.value.isNotEmpty() || _posterProfileReplies.value.isNotEmpty()
        if (loaded != null && loaded.first == pubkey && isLoadFresh(loaded.second) && hasContent) return
        loadProfileTab(pubkey, isMine = false, replies = false)
        loadProfileTab(pubkey, isMine = false, replies = true)
    }

    private suspend fun resolveSharedPost(txId: String): LookedUpPost {
        fun here(post: KaPostDraft) = LookedUpPost(post, isGone = false)
        // Cheapest first (iOS f954738 `openSharedPost`): what is already loaded, then the
        // indexer's single-post lookup (one request, with this viewer's vote flags), then the
        // post's own transaction. The feed is never reset for this - that threw away every page
        // the reader had scrolled in.
        findPostByRemoteId(txId)?.let { return here(it) }
        // The chain has every post that ever existed: this covers the window where a post is on
        // chain but the indexer has not caught up, and the indexer being down.
        val looked = lookUpPost(txId)
        if (looked.post != null) return looked
        // Later fallbacks, for push targets the lookups above missed. Notification targets are
        // usually YOUR OWN content: pull own posts+replies (only when stale) and look again.
        if (reloadMyProfileIfStale()) {
            findPostByRemoteId(txId)?.let { return here(it) }
        }
        // The txid may be a notification's ACTING content - someone else's reply/quote/mention.
        // The stream knows who wrote it: pull that author's posts+replies, or fall back to the
        // parent conversation when the acting content itself still can't be loaded.
        try {
            val n = kaPostsService.fetchNotifications(limit = 100).find { it.id == txId }
            if (n != null) {
                reloadPosterProfileIfStale(n.userPublicKey)
                findPostByRemoteId(txId)?.let { return here(it) }
                n.contentId?.takeIf { it.isNotEmpty() }?.let { parentId ->
                    (findPostByRemoteId(parentId) ?: indexerPost(parentId))?.let { return here(it) }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Shared-post actor-content fetch failed", e)
        }
        return looked
    }

    /**
     * Builds a post from its own transaction, for the cases the indexer cannot answer.
     *
     * The payload carries the text, the author and (for a reply or a quote) what it points at;
     * the transaction carries the time. Engagement is then filled from get-post-engagement,
     * which works for ANY post id, so a post opened this way shows real like/dislike/repost
     * numbers and your own vote state rather than a row of zeros.
     */
    private suspend fun chainPost(txId: String, onlyIfNew: Boolean): KaPostDraft? {
        val record = chainReader.fetch(txId)?.takeIf { !onlyIfNew || it.isNew() } ?: return null
        val address = KaPostsService.kaspaAddressFromPubkey(record.authorPubkey) ?: return null
        // The quoted post's own text is a second chain read - a quoted card with no text is
        // worse than resolving it properly.
        val quoted = if (record.action == "quote" && record.referencedId != null) {
            chainReader.fetchUnlessDeleted(record.referencedId, kaPostsService::fetchPost)?.let { q ->
                KaPostsService.kaspaAddressFromPubkey(q.authorPubkey)?.let { quotedAddress ->
                    KaPostDraft.QuotedRef(
                        remoteId = record.referencedId,
                        text = q.message,
                        posterAddress = quotedAddress,
                        timestamp = q.blockTimeMillis,
                    )
                }
            }
        } else null
        val engagement = chainEngagement(txId)
        val post = KaPostDraft(
            id = KaPostDraft.stableId(txId),
            text = record.message,
            timestamp = record.blockTimeMillis ?: System.currentTimeMillis(),
            posterAddress = address,
            remoteId = txId,
            posterPubkey = record.authorPubkey,
            likes = engagement?.likes ?: 0,
            dislikes = engagement?.dislikes ?: 0,
            reposts = engagement?.reposts ?: 0,
            likedByMe = engagement?.likedByMe ?: false,
            dislikedByMe = engagement?.dislikedByMe ?: false,
            // A repost made here the indexer hasn't counted yet still counts (iOS f954738).
            repostedByMe = (engagement?.repostedByMe ?: false) || repostStore.contains(txId),
            bookmarkedByMe = bookmarkStore.contains(txId),
            quoted = quoted,
            // A quote's referenced id is the post it quotes, NOT a parent - only a reply has one.
            parentRemoteId = if (record.action == "reply") record.referencedId else null,
        )
        // Held so the thread overlay can resolve the id it is about to be handed - see
        // [_chainPosts]. Replacing an existing copy keeps the stable id pointing at one node, so
        // a like made in the thread does not land on a stale twin.
        _chainPosts.value = _chainPosts.value.filterNot { it.remoteId == txId } + post
        // held for good, a pinned copy too (iOS 1e8a5e22, audit 2026-12-06 L22)
        pinnedOpenedIds.remove(post.id)
        return post
    }

    private data class ChainEngagement(
        val likes: Int,
        val dislikes: Int,
        val reposts: Int,
        val likedByMe: Boolean,
        val dislikedByMe: Boolean,
        val repostedByMe: Boolean,
    )

    /** Counts the actor rows get-post-engagement returns, and spots our own among them. */
    private suspend fun chainEngagement(txId: String): ChainEngagement? {
        val entries = try {
            kaPostsService.fetchPostEngagementPage(txId, limit = 100).items
        } catch (e: Exception) {
            Log.w(TAG, "Chain-post engagement fetch failed", e)
            return null
        }
        val me = try { kaPostsService.requesterPubkey().lowercase() } catch (e: Exception) { null }
        // A quote counts as a repost, matching how the feed's own counts are built.
        fun isRepost(kind: String) = kind == "repost" || kind == "quote"
        return ChainEngagement(
            likes = entries.count { it.kind == "upvote" },
            dislikes = entries.count { it.kind == "downvote" },
            reposts = entries.count { isRepost(it.kind) },
            likedByMe = me != null && entries.any { it.kind == "upvote" && it.actorPubkey.lowercase() == me },
            dislikedByMe = me != null && entries.any { it.kind == "downvote" && it.actorPubkey.lowercase() == me },
            repostedByMe = me != null && entries.any { isRepost(it.kind) && it.actorPubkey.lowercase() == me },
        )
    }
}

/**
 * Posts with a like, dislike or delete on its way to the network, by the post's transaction id
 * (a local card and its feed twin are one post on chain). Shared like `KaPostsTipHolds`: with no
 * cool-down, a second tap while the first is still submitting would send a second transaction,
 * and votes landing out of order could leave the opposite of what was tapped last. While one is
 * out, more taps on that post are ignored (iOS b78fdb0 `KaPostsActionHolds`).
 */
internal object KaPostsActionHolds {
    private val voting = mutableSetOf<String>()
    private val deleting = mutableSetOf<String>()

    @Synchronized fun isVoting(remoteId: String?): Boolean = remoteId != null && remoteId in voting
    @Synchronized fun beginVote(remoteId: String) { voting.add(remoteId) }
    @Synchronized fun endVote(remoteId: String) { voting.remove(remoteId) }

    @Synchronized fun isDeleting(remoteId: String?): Boolean = remoteId != null && remoteId in deleting
    @Synchronized fun beginDelete(remoteId: String) { deleting.add(remoteId) }
    @Synchronized fun endDelete(remoteId: String) { deleting.remove(remoteId) }

    /** A follow or unfollow going out, by the followed address: more Follow taps on that person
     *  are ignored until it ends, so rapid taps can't send several transactions (iOS f954738). */
    private val following = mutableSetOf<String>()
    @Synchronized fun isFollowSubmitting(address: String): Boolean = address.lowercase() in following
    @Synchronized fun beginFollow(address: String) { following.add(address.lowercase()) }
    @Synchronized fun endFollow(address: String) { following.remove(address.lowercase()) }

    /** A plain repost or Remove repost going out, by post id: same rule (iOS f954738). */
    private val reposting = mutableSetOf<String>()
    @Synchronized fun isReposting(remoteId: String?): Boolean = remoteId != null && remoteId in reposting
    @Synchronized fun beginRepost(remoteId: String) { reposting.add(remoteId) }
    @Synchronized fun endRepost(remoteId: String) { reposting.remove(remoteId) }

    /** A poll vote going out, by post id: same rule. */
    private val pollVoting = mutableSetOf<String>()
    @Synchronized fun isPollVoting(remoteId: String?): Boolean = remoteId != null && remoteId in pollVoting
    @Synchronized fun beginPollVote(remoteId: String) { pollVoting.add(remoteId) }
    @Synchronized fun endPollVote(remoteId: String) { pollVoting.remove(remoteId) }
}

/** Ids of every post in [lists] (comments included, at any depth) not on chain yet: pending,
 *  failed or Not confirmed - what an account switch takes off screen unsent. */
internal fun unsentPostIds(lists: Collection<List<KaPostDraft>>): Set<String> {
    val ids = mutableSetOf<String>()
    fun walk(items: List<KaPostDraft>) {
        for (post in items) {
            if (post.deliveryStatus != KaPostDraft.Delivery.SENT) ids += post.id
            walk(post.comments)
        }
    }
    lists.forEach(::walk)
    return ids
}
