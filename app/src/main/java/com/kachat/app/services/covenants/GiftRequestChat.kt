package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.WalletManager
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A gift request as a message in a 1:1 chat (iOS cbf88b2d `GiftRequestChat`, owner 2026-12-06: "it is them chatting with you
 * already"). On the owner's side the asker's message comes in with a Send a Gift button; on the asker's side the owner's chat
 * shows what they asked. Nothing is sent for it: the row's txid is the request's own, and only this phone knows the row is
 * one (`kachat_gift_request_rows_v1_<wallet>`). A gift is the chat's own Send KAS (any From address; the payment notice
 * shows it to them either way).
 *
 * The owner's side isn't accepted (iOS bf7867f7, 65001a63, audit 2026-12-07 M1): an ask costs the asker nothing, so the
 * asker is added as an automatic contact and the request lands in Message Requests (owner, 2026-12-07), shown even with Who
 * Can Message on usernames only ([GiftRequestManager.hasRequestRowFrom]); Send a Gift, a reply or Accept moves it to Chats.
 * Until then it's a stranger to the push handler and the push registration. A deleted or blocked chat never comes back for
 * a request.
 */
@Singleton
class GiftRequestChat @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val chatRepository: dagger.Lazy<ChatRepository>,
) {
    sealed class Card {
        /** Yours, as the asker, gone out. */
        data object Asked : Card()

        /** Yours, waiting for the pot's turn (when, epoch ms; null while it's being sent): the countdown is in the chat, not
         *  a toast (owner, 2026-12-06). */
        data class Sending(val at: Long?) : Card()

        /** Yours, kept: it goes the next time K opens. */
        data object Later : Card()

        /** Yours, and it can't go: why. */
        data class Failed(val why: String) : Card()

        /** The owner's, unanswered: what K knows of who asked (iOS bf7867f7, audit 2026-12-07 M5). */
        data class Waiting(val facts: Facts = Facts()) : Card()
        data class Gifted(val sompi: Long) : Card()
        data object Ignored : Card()

        /** A gift or invite between two people, on either side (iOS 0e2946a6, owner 2026-12-07): "Sent you a gift: 5 KAS",
         *  "Opened your gift: 5 KAS", "Invited you to K.", "Joined K with your invite." Its symbol ([NOTE_GIFT] or
         *  [NOTE_INVITE]); the row's text says it. */
        data class Note(val icon: String) : Card()
    }

    /** What K knows of who asked, shown on the owner's card (iOS bf7867f7 `Facts`). */
    data class Facts(val username: String? = null, val isNewAccount: Boolean? = null, val askedBefore: Boolean = false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val prefs by lazy { CovenantStore.prefs(context) }

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()
    private var isLoaded = false
    private var loadedFor: String? = null

    private val _ids = MutableStateFlow<Set<String>>(emptySet())

    /** The rows of the signed-in account's chats that are gift requests, lowercase, oldest first. */
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Asked requests that can't go, by row: why ([markFailed]). */
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    private val _laterRow = MutableStateFlow<String?>(null)

    /** The asker's row whose request waits for the next time K opens (iOS bf7867f7 `laterRow`, audit 2026-12-07 M6):
     *  "goes out later" comes from the saved request, not only from this launch's countdown. */
    val laterRow: StateFlow<String?> = _laterRow.asStateFlow()

    private val _notes = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Gift and invite rows ([postNote]): their symbol, by row id (iOS 0e2946a6 `notes`). */
    val notes: StateFlow<Map<String, String>> = _notes.asStateFlow()

    init {
        // Log Out and a switch: the next account's own rows
        scope.launch { walletManager.signedInAddressFlow.collect { load() } }
    }

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()

    /** The signed-in account's rows, read again after a switch (iOS bf7867f7 `reset` on Log Out and Delete Account). */
    private fun load(): String? {
        synchronized(lock) {
            val wallet = signedIn()
            if (isLoaded && wallet == loadedFor) return wallet
            isLoaded = true
            loadedFor = wallet
            trimFoundNothingAt = null
            _ids.value = if (wallet == null) emptySet() else decodeIds(prefs.getString(key(wallet), null))
            _failures.value = if (wallet == null) emptyMap() else decodeFailures(prefs.getString(failedKey(wallet), null))
            _notes.value = if (wallet == null) emptyMap() else decodeFailures(prefs.getString(notesKey(wallet), null))
            _laterRow.value = wallet?.let { me ->
                GiftRequestAsker.decodePending(prefs.getString(GiftRequestAsker.pendingKey(me), null))
                    ?.let { askId(account = me, owner = it.owner, message = it.message) }
            }
            return wallet
        }
    }

    /** Some chat of this account holds one. */
    val hasAny: Boolean get() = load() != null && _ids.value.isNotEmpty()

    fun contains(txId: String): Boolean {
        load()
        return txId.lowercase() in _ids.value
    }

    /**
     * An asked request that can't go: its row says why from now on. Filed under the [account] that asked, whoever is signed
     * in when it fails (iOS bf7867f7, audit 2026-12-07 M7).
     */
    fun markFailed(txId: String, why: String, account: String) {
        val signedIn = load()
        val owner = account.lowercase()
        val id = txId.lowercase()
        synchronized(lock) {
            val saved = if (owner == loadedFor) _failures.value else decodeFailures(prefs.getString(failedKey(owner), null))
            val next = saved + (id to why)
            prefs.edit().putString(failedKey(owner), encodeFailures(next)).apply()
            if (owner == loadedFor && owner == signedIn) _failures.value = next
        }
    }

    /** The request went out after all: an old failure on its row goes (iOS bf7867f7 `clearFailure`, audit 2026-12-07 M7). */
    fun clearFailure(txId: String, account: String) {
        val signedIn = load()
        val owner = account.lowercase()
        val id = txId.lowercase()
        synchronized(lock) {
            val saved = if (owner == loadedFor) _failures.value else decodeFailures(prefs.getString(failedKey(owner), null))
            if (id !in saved) return
            val next = saved - id
            prefs.edit().putString(failedKey(owner), encodeFailures(next)).apply()
            if (owner == loadedFor && owner == signedIn) _failures.value = next
        }
    }

    /** The signed-in account's waiting request changed ([GiftRequestAsker.setPending]; iOS bf7867f7 `pendingChanged`). */
    fun pendingChanged(pending: GiftRequestAsker.Pending?, account: String) {
        load()
        synchronized(lock) {
            if (account.lowercase() != loadedFor) return
            _laterRow.value = pending?.let { askId(account = account, owner = it.owner, message = it.message) }
        }
    }

    /**
     * The request in [address]'s chat, once. Someone blocked, or a chat deleted (and not opened again since: a request never
     * brings one back, iOS bf7867f7, audit 2026-12-07 M1), stays that way. Never throws.
     */
    /**
     * A gift or invite in the chat with whoever gave it or opened it (iOS 0e2946a6, owner 2026-12-07): [accepted] for the one
     * who opened it (they chose to: the giver's chat joins Chats), not for the giver (whoever opened it lands in Message &
     * Gift Requests, as a request does). [id] is the opening's transaction, or [noteId] of something stable. Rows are this
     * phone's only; a deleted or blocked chat never comes back for one. Never throws.
     */
    /** [quiet]: filed read, with no banner (the opener's own note: they just did it; iOS 7d3fc478, audit 2026-12-07-2 L2). */
    suspend fun postNote(id: String, address: String, text: String, icon: String, atMs: Long, accepted: Boolean, quiet: Boolean = false) {
        // a wallet-only account has no chats (iOS 8004db51)
        if (com.kachat.app.services.WalletOnly.isOn) return
        val account = load() ?: return
        val rowId = id.lowercase()
        synchronized(lock) {
            if (account != loadedFor || rowId in _ids.value) return
            setNotes(account, _notes.value + (rowId to icon))
        }
        post(rowId, address, text, atMs, isOutgoing = false, accepted = accepted, quiet = quiet)
        // not posted after all (a deleted or blocked chat): no stray symbol kept
        synchronized(lock) {
            if (account == loadedFor && rowId !in _ids.value && rowId in _notes.value) setNotes(account, _notes.value - rowId)
        }
    }

    /** Notes filed at the epoch by an earlier build (a spend's 0 block time): dated now, once K has the chats (iOS 68c27b0d
     *  `redateEpochNotes`), once per account (iOS 7d3fc478, audit 2026-12-07-2 L4: every run read every note again). Never
     *  throws. */
    suspend fun redateEpochNotes() {
        val account = load() ?: return
        val ids = synchronized(lock) { if (account == loadedFor) _notes.value.keys else emptySet() }
        if (ids.isEmpty() || prefs.getBoolean(redatedKey(account), false)) return
        try {
            // done only once it ran for this account (a switch in between tries again next time)
            if (chatRepository.get().redateEpochRows(ids, account)) prefs.edit().putBoolean(redatedKey(account), true).apply()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Gift notes weren't dated again: ${e.message}")
        }
    }

    /** Under [lock]. */
    private fun setNotes(account: String, next: Map<String, String>) {
        _notes.value = next
        prefs.edit().putString(notesKey(account), encodeFailures(next)).apply()
    }

    /** [accepted]: the chat joins Chats (iOS 0e2946a6); null is the request's own rule, accepted only for the asker. */
    suspend fun post(
        txId: String, address: String, message: String, atMs: Long, isOutgoing: Boolean, accepted: Boolean? = null,
        /** Filed read, with no banner (iOS 7d3fc478, audit 2026-12-07-2 L2). */
        quiet: Boolean = false,
    ) {
        // a time from before K existed is a missing one (the REST API's 0): now, never Dec 31, 1969 (iOS 68c27b0d)
        val at = datedOrNow(atMs)
        try {
            val account = load() ?: return
            val id = txId.lowercase()
            val with = address.trim().lowercase()
            synchronized(lock) {
                if (account != loadedFor || id in _ids.value || with == account) return
            }
            val chats = chatRepository.get()
            if (chats.isChatBlocked(with)) return
            if (chats.hasDeletionTombstone(with)) return
            if (chats.isBelowDeletionFloor(chats.deletionFloor(with), id, at)) return
            // Recorded before the row is filed, so the row comes in as its card and a second post of it waits; taken back
            // when nothing was filed (a switch, a refused add), or the request was skipped for good (audit 2026-12-07 L3).
            synchronized(lock) {
                if (account != loadedFor || id in _ids.value) return
                // never dropped here: past the cap only ids no chat holds go ([trimIfLarge]; iOS 7d3fc478, audit 2026-12-07-4
                // L8: a dropped id left its row answerable, dating chats and lost to a wipe)
                setIds(account, withId(_ids.value, id, kept = Int.MAX_VALUE))
            }
            trimIfLarge(account)
            val trimmed = message.trim()
            // a gift or invite note is announced by whoever filed it
            val isAsk = !isOutgoing && synchronized(lock) { id !in _notes.value }
            val filed = try {
                chats.fileGiftRequestRow(
                    txId = id, address = with, content = trimmed.ifEmpty { bareText(isOutgoing) }, atMs = at, isOutgoing = isOutgoing,
                    account = account, accepted = accepted ?: isOutgoing, quiet = quiet, isAsk = isAsk,
                )
            } catch (e: Exception) {
                // a cancellation too: the id goes back either way
                forget(account, id)
                throw e
            }
            if (!filed) forget(account, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "A gift request's row wasn't filed: ${e.message}")
        }
    }

    /** [account]'s rows are [next] from now on. Under [lock]. */
    private fun setIds(account: String, next: Set<String>) {
        _ids.value = next
        prefs.edit().putString(key(account), encodeIds(next.toList())).apply()
    }

    /** A trim is running. Under [lock]. */
    private var trimming = false

    /** How many ids there were when a trim last found nothing it could drop: the next waits for [TRIM_EVERY] more, never one
     *  per new row. Under [lock]. */
    private var trimFoundNothingAt: Int? = null

    /**
     * Past [MOST] ids, those no chat holds any more go, the oldest first, down toward [TRIM_TO] (iOS 7d3fc478 `remember`,
     * audit 2026-12-07-4 L8). A store that can't be read drops nothing.
     */
    private fun trimIfLarge(account: String) {
        val candidates = synchronized(lock) {
            val ids = _ids.value
            if (account != loadedFor || trimming || !shouldTrim(ids.size, trimFoundNothingAt)) return
            trimming = true
            ids.toList().take(ids.size - TRIM_TO)
        }
        scope.launch {
            try {
                val stored = chatRepository.get().storedMessageIds(candidates, account)
                synchronized(lock) {
                    if (account != loadedFor) return@synchronized
                    val drop = if (stored == null) emptySet() else candidates.filterTo(HashSet()) { it !in stored }
                    if (drop.isEmpty()) {
                        trimFoundNothingAt = _ids.value.size
                    } else {
                        trimFoundNothingAt = null
                        setIds(account, _ids.value - drop)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Trimming the rows' ids failed: ${e.message}")
            } finally {
                synchronized(lock) { trimming = false }
            }
        }
    }

    /** A row [post] recorded but didn't file: not a request's (audit 2026-12-07 L3). */
    private fun forget(account: String, id: String) {
        synchronized(lock) {
            if (account != loadedFor || id !in _ids.value) return
            setIds(account, _ids.value - id)
        }
    }

    /**
     * Delete Account: which of [wallet]'s rows were requests, and why asked ones couldn't go (iOS bf7867f7
     * `removeLocalData`, audit 2026-12-07 M4; Android's L5): the same words again find their requests again.
     */
    fun removeAllData(wallet: String) {
        val account = wallet.lowercase()
        synchronized(lock) {
            // and the notes' one-time redating (iOS 7d3fc478, audit 2026-12-07-2 L4)
            prefs.edit().remove(key(account)).remove(failedKey(account)).remove(notesKey(account)).remove(redatedKey(account)).apply()
            if (loadedFor == account) {
                _ids.value = emptySet()
                _failures.value = emptyMap()
                _notes.value = emptyMap()
                _laterRow.value = null
            }
        }
    }

    companion object {
        /** How long a gift request is news. */
        const val NEWS_FOR_MS = 10 * 60_000L

        private const val TAG = "GiftRequestChat"
        private const val KEPT = 2_000

        /** Past this many ids a trim drops those no chat holds, toward [TRIM_TO] (iOS 7d3fc478, audit 2026-12-07-4 L8). */
        internal const val MOST = 5_000
        internal const val TRIM_TO = 4_500

        /** After a trim found nothing to drop, the next waits for this many more ids. */
        internal const val TRIM_EVERY = 200

        /** Whether [count] ids call for a trim, given the count a last one found nothing at ([foundNothingAt]). */
        internal fun shouldTrim(count: Int, foundNothingAt: Int?): Boolean =
            count > MOST && (foundNothingAt == null || count >= foundNothingAt + TRIM_EVERY)

        /** Which rows of [wallet]'s chats are gift requests (iOS `kachat_gift_request_rows_v1_<wallet>`). */
        fun key(wallet: String): String = "kachat_gift_request_rows_v1_${wallet.lowercase()}"

        /** Asked ones that can't go, and why (iOS `kachat_gift_request_rows_failed_v1_<wallet>`). */
        fun failedKey(wallet: String): String = "kachat_gift_request_rows_failed_v1_${wallet.lowercase()}"

        /** Gift and invite rows' symbols (iOS 0e2946a6 `kachat_gift_rows_notes_v1_<wallet>`). */
        fun notesKey(wallet: String): String = "kachat_gift_rows_notes_v1_${wallet.lowercase()}"

        /** The notes' epoch redating ran for [wallet] (iOS 7d3fc478 `kachat_gift_notes_redated_v1_`, audit 2026-12-07-2 L4). */
        fun redatedKey(wallet: String): String = "kachat_gift_notes_redated_v1_${wallet.lowercase()}"

        /** [wallet]'s rows as saved, lowercase, read without the signed-in account's memory: Wipe and Re-sync keeps them
         *  (iOS 7d3fc478, audit 2026-12-07-2 M3) and Message Requests asks which chats hold only them (M2). */
        fun storedIds(context: Context, wallet: String): Set<String> =
            runCatching { decodeIds(CovenantStore.prefs(context).getString(key(wallet), null)) }.getOrDefault(emptySet())

        /**
         * A chat whose messages from them ([incomingIds]) are all rows K made ([ids]: gift requests, gift and invite notes),
         * and at least one (iOS 7d3fc478 `isOnlyLocalRows`, audit 2026-12-07-2 M2): a request whatever its date, as a restore
         * or a second phone files them with their old dates.
         */
        fun isOnlyLocalRows(incomingIds: Collection<String>, ids: Set<String>): Boolean =
            ids.isNotEmpty() && incomingIds.isNotEmpty() && incomingIds.all { it.lowercase() in ids }

        const val NOTE_GIFT = "gift"
        const val NOTE_INVITE = "invite"

        /** 2010-01-01 UTC, epoch ms: a time before it is a missing one, never a date to show (iOS 68c27b0d: 1_262_304_000). */
        const val EPOCH_FLOOR_MS = 1_262_304_000_000L

        /** [atMs], or [nowMs] for a time from before K existed (the REST API's 0 block time; iOS 68c27b0d): never 1969. */
        fun datedOrNow(atMs: Long, nowMs: Long = System.currentTimeMillis()): Long = if (atMs > EPOCH_FLOOR_MS) atMs else nowMs

        /**
         * A gift or invite note's line split into what happened and the amount (iOS 68c27b0d `giftNoteCard`): "Opened your
         * gift: 1 KAS" -> ("Opened your gift", "1 KAS"), at the last ":" (or "：" in Chinese and Japanese). Null when there's
         * no amount in [symbol] after it, or nothing before it.
         */
        fun noteSplit(text: String, symbol: String): Pair<String, String>? {
            val cut = text.indexOfLast { it == ':' || it == '：' }
            if (cut < 0) return null
            val amount = text.substring(cut + 1).trim()
            val head = text.substring(0, cut).trim()
            if (!amount.contains(symbol) || head.isEmpty()) return null
            return head to amount
        }

        /** A stable row id for something with no transaction of its own here (an invite opened on this phone; iOS 0e2946a6
         *  `noteId`): SHA-256 hex of "kachat-gift-note:<text lowercased>". */
        fun noteId(text: String): String {
            val data = "kachat-gift-note:${text.lowercase()}".toByteArray(Charsets.UTF_8)
            return MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        /**
         * The asker's row for a request (iOS `askId`): made when it's asked, before it goes out (its transaction isn't known
         * until then), the same for a request resumed later. SHA-256 hex of "kachat-giftask-row:<account>:<owner>:<message>".
         */
        fun askId(account: String, owner: String, message: String): String {
            val data = "kachat-giftask-row:${account.lowercase()}:${owner.lowercase()}:$message".toByteArray(Charsets.UTF_8)
            return MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        /** The text a request with no message of its own reads as (the chat list's preview and the banner too). */
        fun bareText(isOutgoing: Boolean): String = if (isOutgoing) {
            covenantText(R.string.rq8_you_asked_bare, "You asked for a gift.")
        } else {
            covenantText(R.string.rq8_asked_you_bare, "Asked you for a gift.")
        }

        /**
         * What a row shows, null for any other message (iOS `card(for:)`). [txId] is the row's; your own reads the countdown
         * while it's this account's request on its way ([countdownAccount], [countdownRowId], [phase]), else why it can't
         * go, else "goes out later" while it's the saved request ([laterRow], iOS bf7867f7, audit 2026-12-07 M6: never
         * "Sent" before it went), else Asked; theirs reads its answer in [requests], and what's known of who asked.
         */
        fun card(
            txId: String,
            isOutgoing: Boolean,
            ids: Set<String>,
            account: String?,
            phase: GiftRequestCountdown.Phase?,
            countdownAccount: String?,
            countdownRowId: String?,
            failures: Map<String, String>,
            requests: List<GiftRequestManager.Request>,
            laterRow: String? = null,
            notes: Map<String, String> = emptyMap(),
            /** [GiftRequestManager.droppedAnswers]: requests trimmed from the record once answered (iOS 7612c310, audit
             *  2026-12-08-6 L27). */
            dropped: Map<String, Long> = emptyMap(),
        ): Card? {
            val id = txId.lowercase()
            if (id !in ids) return null
            notes[id]?.let { return Card.Note(it) }
            if (isOutgoing) {
                if (countdownRowId == id && countdownAccount == account?.lowercase() && phase != null) {
                    return when (phase) {
                        is GiftRequestCountdown.Phase.Waiting -> Card.Sending(phase.at)
                        GiftRequestCountdown.Phase.Sent -> Card.Asked
                        GiftRequestCountdown.Phase.Later -> Card.Later
                        is GiftRequestCountdown.Phase.Failed -> Card.Failed(phase.why)
                    }
                }
                failures[id]?.let { return Card.Failed(it) }
                if (laterRow?.lowercase() == id) return Card.Later
                return Card.Asked
            }
            val request = requests.firstOrNull { it.id.lowercase() == id }
            // answered, then trimmed from the record: still drawn as it was answered, never as waiting (L27)
            if (request == null) dropped[id]?.let { return if (it == 0L) Card.Ignored else Card.Gifted(it) }
            return when (val answer = request?.answer) {
                is GiftRequestManager.Request.Answer.Gifted -> Card.Gifted(answer.sompi)
                GiftRequestManager.Request.Answer.Ignored -> Card.Ignored
                else -> Card.Waiting(Facts(request?.username, request?.isNewAccount, request?.askedBefore ?: false))
            }
        }

        /**
         * The request a payment from the chat marks Gifted (iOS bf7867f7, audit 2026-12-07 M8): only the one Send a Gift
         * opened the sheet for ([giftFor], captured as the send started), still waiting, from the person it was paid to
         * ([paidTo]), once a transaction went out ([txId]); never any payment to them, nor a deferred one that may still fail.
         */
        fun giftedRequest(
            requests: List<GiftRequestManager.Request>,
            giftFor: String?,
            paidTo: String,
            txId: String?,
        ): GiftRequestManager.Request? {
            if (giftFor == null || txId.isNullOrEmpty()) return null
            return requests.firstOrNull { it.isWaiting && it.id.equals(giftFor, ignoreCase = true) && it.address.equals(paidTo, ignoreCase = true) }
        }

        /** [ids] with [id] last, the oldest dropped past [kept]. */
        internal fun withId(ids: Set<String>, id: String, kept: Int = KEPT): Set<String> =
            LinkedHashSet(ids).apply { remove(id); add(id) }.toList().takeLast(kept).toCollection(LinkedHashSet())

        internal fun encodeIds(ids: List<String>): String = JsonArray().apply { ids.forEach { add(it) } }.toString()

        internal fun decodeIds(text: String?): Set<String> {
            if (text.isNullOrEmpty()) return emptySet()
            return runCatching { JsonParser.parseString(text).asJsonArray.mapTo(LinkedHashSet()) { it.asString.lowercase() } }
                .getOrDefault(emptySet())
        }

        internal fun encodeFailures(failures: Map<String, String>): String =
            JsonObject().apply { failures.forEach { (id, why) -> addProperty(id, why) } }.toString()

        internal fun decodeFailures(text: String?): Map<String, String> {
            if (text.isNullOrEmpty()) return emptyMap()
            return runCatching {
                JsonParser.parseString(text).asJsonObject.entrySet().associate { (id, why) -> id.lowercase() to why.asString }
            }.getOrDefault(emptyMap())
        }

        /** "New Account · @alice · Asked Before", what's known of whoever asked (iOS bf7867f7 `giftFacts`): the words come
         *  from the caller, the name already as it shows. */
        fun factsLine(facts: Facts, newAccount: String, askedBefore: String, displayName: (String) -> String): String =
            buildList {
                if (facts.isNewAccount == true) add(newAccount)
                facts.username?.takeIf { it.isNotEmpty() }?.let { add("@${displayName(it)}") }
                if (facts.askedBefore) add(askedBefore)
            }.joinToString(" · ")
    }
}
