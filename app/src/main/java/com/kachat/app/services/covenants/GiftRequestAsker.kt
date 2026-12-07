package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.models.ContactEntity
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.util.AccountKey
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.StartupSafety
import com.kachat.app.util.UserFacingError
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Someone new asking (iOS b4ca4a7b `GiftRequestAsker`): what the link's pot can do, and the request itself. A pot takes one
 * request every ten minutes from each coin, so a request may wait its turn: [GiftRequestCountdown] counts it down on its
 * message in the link owner's chat (iOS cbf88b2d), and one K couldn't finish (K closed) goes out the next time K is open
 * ([resumePending]).
 */
@Singleton
class GiftRequestAsker @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val chatRepository: dagger.Lazy<ChatRepository>,
    private val countdown: dagger.Lazy<GiftRequestCountdown>,
    /** What was asked, as a message in the owner's chat (iOS cbf88b2d `GiftRequestChat`). */
    private val giftRequestChat: dagger.Lazy<GiftRequestChat>,
) {
    enum class Status { CHECKING, OPEN, CLOSED, UNKNOWN }

    enum class Failure { CLOSED, BUSY, SIGNED_OUT, OWN_LINK, ALREADY_ASKED, PHONE_RECORDS, ANOTHER_WAITING }

    /** [status]'s answer: whether the pot can pay for a request, and when its next turn is (epoch ms) if not now. */
    data class StatusAnswer(val status: Status, val readyAt: Long?)

    /**
     * A request waiting for its turn, kept so it goes out even if K closes: per account, one at a time. [sentId]: the
     * transaction last handed to the network for it, asked about before it's sent again (audit 2026-12-07 L9).
     */
    data class Pending(val account: String, val owner: String, val message: String, val since: Long, val sentId: String? = null)

    /**
     * A request checked and sealed, ready to go ([prepare]): the screen closes only once this is made, so what's wrong is
     * said there (iOS 1e8a5e22 `Prepared`, audit 2026-12-06 M2).
     */
    class Prepared internal constructor(
        val link: GiftAskLink,
        val message: String,
        internal val pot: GiftRequestPot,
        val potAddress: String,
        val account: String,
        internal val payload: ByteArray,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val running = AtomicBoolean(false)
    private val prefs by lazy { CovenantStore.prefs(context) }

    /** A request is going out from this phone right now (the screen joins it when it's opened again). */
    val isRunning: Boolean get() = running.get()

    /**
     * The waiting request of [account]. One key for every account before (audit 2026-12-06 L8: B's request took A's
     * place): read once, then moved to its account's own key (iOS 1e8a5e22 `pending(for:)`).
     */
    fun pending(account: String): Pending? {
        synchronized(prefs) {
            prefs.getString(LEGACY_PENDING_KEY, null)?.let { old ->
                val editor = prefs.edit().remove(LEGACY_PENDING_KEY)
                decodePending(old)?.let { saved ->
                    if (prefs.getString(pendingKey(saved.account), null) == null) editor.putString(pendingKey(saved.account), old)
                }
                editor.commit()
            }
            return decodePending(prefs.getString(pendingKey(account), null))
        }
    }

    fun setPending(value: Pending?, account: String) {
        synchronized(prefs) {
            val editor = prefs.edit()
            if (value == null) editor.remove(pendingKey(account)) else editor.putString(pendingKey(account), encodePending(value))
            editor.commit()
        }
        // the asker's row reads "goes out later" from this, never "Sent" before it went (iOS bf7867f7, audit 2026-12-07 M6)
        runCatching { giftRequestChat.get().pendingChanged(value, account) }
    }

    /** The signed-in account's waiting request, saved across launches; set to null, it's that account's that goes. */
    var pending: Pending?
        get() = signedIn()?.let { pending(it) }
        set(value) {
            if (value != null) setPending(value, value.account) else signedIn()?.let { setPending(null, it) }
        }

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()

    /** Whether the pot behind a link can pay for a request, and when its next turn is if not now. */
    suspend fun status(link: GiftAskLink): StatusAnswer = withContext(Dispatchers.Default) {
        val pot = GiftRequestPot.fromOwnerAddress(link.address) ?: return@withContext StatusAnswer(Status.UNKNOWN, null)
        val coins = try {
            network.coins(listOf(pot.address))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext StatusAnswer(Status.UNKNOWN, null)
        }
        val usable = coins.filter { GiftRequestPot.takesRequests(it) }
        if (usable.isEmpty()) return@withContext StatusAnswer(Status.CLOSED, null)
        val daa = network.virtualDaaScore() ?: return@withContext StatusAnswer(Status.OPEN, null)
        StatusAnswer(Status.OPEN, readyAt(usable, daa))
    }

    /**
     * Whether an address has never received or sent anything: only those can ask (null: couldn't tell). Its history from the
     * Kaspa REST API; when that can't be read (a slow or blocked connection), the node: an address holding nothing counts as
     * new, as the owner's K still tags it by its history (iOS b5b43d9f).
     */
    suspend fun isUnused(address: String): Boolean? {
        network.history(address, 5)?.let { return it.isEmpty() }
        val coins = try {
            network.coins(listOf(address), allowRestFallback = false)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return coins.isEmpty()
    }

    /**
     * Everything that can be told before anything waits: whose link, which account, asked before, another waiting, the note
     * sealed (iOS 1e8a5e22 `prepare`, audit 2026-12-06 M2, M3). Throws [GiftRequestException] or [GiftRequestNoteException].
     */
    suspend fun prepare(link: GiftAskLink, message: String): Prepared = withContext(Dispatchers.Default) {
        val pot = GiftRequestPot.fromOwnerAddress(link.address) ?: throw GiftRequestException(Failure.CLOSED)
        val potAddress = pot.address
        val me = signedIn() ?: throw GiftRequestException(Failure.SIGNED_OUT)
        val key = runCatching { walletManager.getPrivateKeyBytes() }.getOrNull()?.takeIf { AccountKey.belongsTo(it, me) }
            ?: throw GiftRequestException(Failure.SIGNED_OUT)
        if (me == pot.ownerAddress.lowercase()) throw GiftRequestException(Failure.OWN_LINK)
        if (GiftRequestPhone.hasAsked(context, potAddress)) throw GiftRequestException(Failure.ALREADY_ASKED)
        // one at a time: a second one while another waits was dropped, or took its place (audit 2026-12-06 M3)
        if (running.get()) throw GiftRequestException(Failure.ANOTHER_WAITING)
        if (blocksAnother(pending(me), link.address, System.currentTimeMillis())) throw GiftRequestException(Failure.ANOTHER_WAITING)
        val mark = GiftRequestPhone.mark(context, potAddress) ?: throw GiftRequestException(Failure.PHONE_RECORDS)
        val note = GiftRequestNote.make(pot = potAddress, address = me, message = message, mark = mark, key = key)
        val payload = note.sealed(to = pot.owner, senderKey = key)
        Prepared(link = link, message = message, pot = pot, potAddress = potAddress, account = me, payload = payload)
    }

    /**
     * The request goes out, waiting for the pot's turn ([onWait] hears when it's expected, as epoch ms, null for now; from
     * any thread), on this service's scope, so closing a screen doesn't stop it: null when one is already going. Marked as
     * going before this returns, so two started at once can't both go (iOS 1e8a5e22 `start`, audit 2026-12-06 L5).
     */
    fun start(request: Prepared, onWait: (Long?) -> Unit = {}): Deferred<String>? {
        if (!running.compareAndSet(false, true)) return null
        return scope.async {
            try {
                send(request, onWait)
            } finally {
                running.set(false)
            }
        }
    }

    /**
     * The request, from this account's Chatting Address, waiting for the pot's turn for up to about twelve minutes; past
     * that it stays [pending]. The transaction id once sent. Throws [GiftRequestException] or what the network said.
     */
    private suspend fun send(request: Prepared, onWait: (Long?) -> Unit): String {
        val pot = request.pot
        val potAddress = request.potAddress
        val me = request.account
        val payload = request.payload
        val saved = pending(me)?.takeIf { it.owner == request.link.address }
        // the first time it was asked stays: a resume doesn't start its day over (audit 2026-12-06 L10)
        val since = saved?.since ?: System.currentTimeMillis()
        // Killed after it was handed to the network and before it was marked sent, it went out maybe: the pot's coins and
        // history say, and a request that went is finished, not sent again for another fee (audit 2026-12-07 L9).
        val ours = LinkedHashSet<String>()
        saved?.sentId?.let { sentId ->
            ours += sentId
            when (wentOut(potAddress, sentId, since)) {
                true -> return finish(request, sentId)
                null -> throw GiftRequestException(Failure.BUSY) // unknown: it stays, and is looked at again next time
                false -> Unit
            }
        }
        setPending(Pending(account = me, owner = request.link.address, message = request.message, since = since, sentId = saved?.sentId), me)
        val lost = HashSet<String>()
        // the node's refusals of each transaction: a few, then it stops (audit 2026-12-07 L11)
        val refusals = HashMap<String, Int>()
        // the coin tried last: tried again first, so a retry after a lost answer can't pick an equal coin and send a second
        // request (iOS 65001a63, Desktop's audit 2026-12-07 L5)
        var lastCoin: String? = null
        val deadline = System.currentTimeMillis() + 12 * 60_000L
        while (System.currentTimeMillis() < deadline) {
            // first, before any `continue`: Log Out or a switch ends it (audit 2026-12-07 L11)
            if (signedIn() != me) throw GiftRequestException(Failure.SIGNED_OUT)
            // A failed read waits and asks again: leaving K closes its connections, and that ended the wait with an error
            // (iOS 1e8a5e22, owner's tester 2026-12-06).
            val read = try {
                network.coins(listOf(potAddress))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                delay(3_000L)
                continue
            }
            // one of ours went in after all (an earlier try's answer lost, or the one before K closed)
            sentAmong(read.map { it.outpoint.transactionId }, ours)?.let { return finish(request, it) }
            val coins = read.filter { GiftRequestPot.takesRequests(it) }
            if (coins.isEmpty()) {
                setPending(null, me)
                throw GiftRequestException(Failure.CLOSED)
            }
            // no DAA score: no countdown worked out from 0, which read "500000:00" (audit 2026-12-06 L9)
            val daa = network.virtualDaaScore()
            if (daa == null) {
                onWait(null)
                delay(3_000L)
                continue
            }
            val fresh = coins.filter { coinName(it) !in lost }
            // the largest coin old enough for the network: the contract asks GAP, the sequence lock the same; no later, so
            // a bot asking at exactly GAP doesn't always get there first (audit 2026-12-05-2 M7); equal coins (a split makes
            // them) in a fixed order, and the one tried last first (iOS 65001a63)
            val coin = pickCoin(fresh.filter { isReady(it, daa) }, lastCoin)
            if (coin == null) {
                val next = readyAt(fresh.ifEmpty { coins }, daa)
                onWait(next)
                delay(waitMs(next, System.currentTimeMillis()))
                continue
            }
            onWait(null)
            val transaction = pot.ask(coin, payload)
            val id = KaspaTransactionId.compute(transaction)
            ours += id
            lastCoin = coinName(coin)
            // its id kept before it goes: a resume asks the pot about it first (audit 2026-12-07 L9)
            setPending(Pending(account = me, owner = request.link.address, message = request.message, since = since, sentId = id), me)
            try {
                // an answer the network already has counts as sent (iOS `acceptedTransactionId(from:)`, in CovenantNetwork.submit)
                network.submit(transaction, escalateOrphan = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A lost answer isn't a lost race (audit 2026-12-05-2 M5): the pot says whether ours went in.
                delay(2_000L)
                // unreadable says nothing: look again, and never count the coin as someone else's (iOS 1e8a5e22)
                val after = try {
                    network.coins(listOf(potAddress))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    delay(3_000L)
                    continue
                }
                val went = sentAmong(after.map { it.outpoint.transactionId }, ours)
                if (went != null) return finish(request, went)
                // the coin is still there: try it again, a few times at most; gone to someone else: the next one
                if (after.none { coinName(it) == coinName(coin) }) {
                    lost += coinName(coin)
                    lastCoin = null
                } else {
                    val times = (refusals[id] ?: 0) + 1
                    refusals[id] = times
                    if (times >= MAX_REFUSALS) {
                        // it waits for the next time K opens (iOS 65001a63 `Failure.busy`)
                        Log.w(TAG, "A request was refused $times times: ${e.message}")
                        throw GiftRequestException(Failure.BUSY)
                    }
                }
                Log.w(TAG, "A request didn't go: ${e.message}")
                delay(3_000L)
                continue
            }
            return finish(request, id)
        }
        throw GiftRequestException(Failure.BUSY)
    }

    /** A request that went out as [id]: noted, no longer pending, and in the owner's chat. */
    private suspend fun finish(request: Prepared, id: String): String {
        val me = request.account
        GiftRequestPhone.noteAsked(context, request.potAddress)
        setPending(null, me)
        addOwnersChat(request.link.address, me)
        val row = GiftRequestChat.askId(account = me, owner = request.link.address, message = request.message)
        // an old failure on the same row goes: this one went (iOS bf7867f7, audit 2026-12-07 M7)
        giftRequestChat.get().clearFailure(row, me)
        // what you asked, in their chat (iOS cbf88b2d, owner 2026-12-06); once, so not again when the countdown put it there
        if (signedIn() == me) {
            giftRequestChat.get().post(row, request.link.address, request.message, System.currentTimeMillis(), isOutgoing = true)
        }
        return id
    }

    /**
     * Whether the request sent as [sentId] went in (audit 2026-12-07 L9): its coin back in the pot, or the transaction in
     * the pot's history since it was asked ([since]); null when neither could be read.
     */
    private suspend fun wentOut(potAddress: String, sentId: String, since: Long): Boolean? {
        val coins = try {
            network.coins(listOf(potAddress))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (coins != null && sentAmong(coins.map { it.outpoint.transactionId }, setOf(sentId)) != null) return true
        val history = network.history(potAddress, HISTORY_LOOKED_AT, stopAtBlockTime = since - 10 * 60_000L)
        return wentOutFrom(coins?.map { it.outpoint.transactionId }, history?.map { it.transactionId }, sentId)
    }

    /**
     * Whoever's link it was joins the chat list, accepted, as New Chat adds someone (iOS 1e8a5e22 `addOwnersChat`, owner
     * 2026-12-06): once Kaspa comes, the asker can write to them at once, and what they send isn't held as a stranger's.
     */
    private suspend fun addOwnersChat(owner: String, account: String) {
        try {
            if (signedIn() != account) return
            val chats = chatRepository.get()
            // someone blocked, or a chat deleted, stays that way (audit 2026-12-06 L11)
            if (chats.isChatBlocked(owner) || chats.hasDeletionTombstone(owner)) return
            val existed = chats.getContact(owner, account) != null
            if (!existed) {
                val added = chats.addContact(
                    ContactEntity(id = owner, walletAddress = account, alias = null, knsName = null, publicKeyHex = null),
                    deliberate = true,
                    // a lifted floor (the countdown's row reopened it) stays: the deleted history doesn't sync back
                    // (audit 2026-12-07 L4)
                    keepDeletionFloor = true,
                )
                if (!added) return
            }
            chats.acceptChat(owner)
            // iOS `syncContactHistoryFromGenesis`: a new chat reads what they already sent
            if (!existed) scope.launch { chats.syncConversationNow(owner) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Adding the link owner's chat: ${e.message}")
        }
    }

    /**
     * A request that was waiting its turn when K closed: on with it now, counted down on its message in the owner's chat, as
     * when it was asked (on every activation; iOS 1e8a5e22 `resumePending`, cbf88b2d).
     */
    fun resumePending() {
        if (running.get()) return
        val me = signedIn() ?: return
        val saved = pending(me) ?: return
        // the asker's row in the owner's chat says it didn't go, never "Sent" (iOS bf7867f7, audit 2026-12-07 M6)
        val row = GiftRequestChat.askId(account = me, owner = saved.owner, message = saved.message)
        if (System.currentTimeMillis() - saved.since >= DAY_MS) {
            setPending(null, me)
            giftRequestChat.get().markFailed(
                row, covenantText(R.string.g65_request_couldnt_go, "This request couldn't go out. Ask again from the link."), me,
            )
            return
        }
        scope.launch {
            val request = try {
                prepare(GiftAskLink.of(saved.owner), saved.message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // signed out, another going, or the phone's records locked: it waits for the next time; anything else (asked
                // already, its own link, a message that can't go) has nothing left to send
                if (!keepsPending(e)) {
                    setPending(null, me)
                    giftRequestChat.get().markFailed(
                        row, UserFacingError.message(e, covenantText(R.string.something_went_wrong, "Something went wrong")), me,
                    )
                }
                return@launch
            }
            countdown.get().start(request)
        }
    }

    /** Delete Account: a request of [wallet]'s still waiting its turn goes with it (iOS b4ca4a7b WalletManager). */
    fun removeAllData(wallet: String) {
        setPending(null, wallet)
    }

    companion object {
        private const val TAG = "GiftRequestAsker"
        /** One key for every account, before audit 2026-12-06 L8: moved to [pendingKey] when it's first read. */
        internal const val LEGACY_PENDING_KEY = "kachat_gift_request_pending_v1"
        private const val DAY_MS = 86_400_000L

        /** An account's waiting request (iOS 1e8a5e22 `kachat_gift_request_pending_v2_<account>`). */
        internal fun pendingKey(account: String): String = "kachat_gift_request_pending_v2_${account.lowercase()}"

        /** Another request of this account waits for another link, within its day: this one can't go yet (audit
         *  2026-12-06 M3). The same link's is this one again. */
        internal fun blocksAnother(waiting: Pending?, owner: String, now: Long): Boolean =
            waiting != null && waiting.owner != owner && now - waiting.since < DAY_MS

        /** A resumed request that couldn't be prepared stays only for what can pass (iOS `[.signedOut, .anotherWaiting,
         *  .phoneRecords]`). */
        internal fun keepsPending(error: Throwable): Boolean = when ((error as? GiftRequestException)?.failure) {
            Failure.SIGNED_OUT, Failure.ANOTHER_WAITING, Failure.PHONE_RECORDS -> true
            else -> false
        }

        /** Old enough for the contract's GAP and the sequence lock. */
        internal fun isReady(coin: UtxoEntry, daa: Long): Boolean = daa >= coin.utxoEntry.blockDaaScore + GiftRequestPot.GAP + 1

        /** When the first of these coins can be asked with (epoch ms; ten DAA a second): null for now. */
        internal fun readyAt(coins: List<UtxoEntry>, daa: Long, now: Long = System.currentTimeMillis()): Long? {
            val wait = coins.minOfOrNull { coin ->
                val ready = coin.utxoEntry.blockDaaScore + GiftRequestPot.GAP + 1
                if (ready > daa) ready - daa else 0L
            } ?: 0L
            return if (wait == 0L) null else now + wait * 100L
        }

        /** How long to wait before looking again: until the next turn, between 2 and 20 seconds (3 when unknown). */
        internal fun waitMs(next: Long?, now: Long): Long = (next?.let { it - now } ?: 3_000L).coerceIn(2_000L, 20_000L)

        internal fun encodePending(pending: Pending): String = JsonObject().apply {
            addProperty("account", pending.account)
            addProperty("owner", pending.owner)
            addProperty("message", pending.message)
            addProperty("since", pending.since)
            pending.sentId?.let { addProperty("sentId", it) }
        }.toString()

        internal fun decodePending(text: String?): Pending? {
            if (text.isNullOrEmpty()) return null
            return runCatching {
                val o = JsonParser.parseString(text).asJsonObject
                val sentId = o.get("sentId")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                Pending(o.get("account").asString, o.get("owner").asString, o.get("message").asString, o.get("since").asLong, sentId)
            }.getOrNull()
        }

        /** The node's refusals of one request's transaction before it stops (audit 2026-12-07 L11). */
        internal const val MAX_REFUSALS = 3

        /** How many of the pot's transactions a resume looks through for its own (audit 2026-12-07 L9). */
        private const val HISTORY_LOOKED_AT = 1_000

        /**
         * The coin a request asks with (iOS 65001a63): of [ready], the one tried last ([lastCoin], a [coinName]) if it's
         * still there, else the largest, equal ones in a fixed order (by outpoint), so a retry can't pick an equal coin and
         * send a second request.
         */
        internal fun pickCoin(ready: List<UtxoEntry>, lastCoin: String?): UtxoEntry? {
            if (lastCoin != null) ready.firstOrNull { coinName(it) == lastCoin }?.let { return it }
            return ready.sortedWith(compareByDescending<UtxoEntry> { it.utxoEntry.amount }.thenBy { coinName(it) }).firstOrNull()
        }

        /** Which of [ours] is among [txIds] (a pot's coins' transactions, or its history), lowercased; null for none. */
        internal fun sentAmong(txIds: List<String>, ours: Set<String>): String? {
            if (ours.isEmpty()) return null
            val wanted = ours.mapTo(HashSet()) { it.lowercase() }
            return txIds.firstOrNull { it.lowercase() in wanted }?.lowercase()
        }

        /**
         * Whether [sentId] went in, from the pot's coins' transactions and its history (audit 2026-12-07 L9): in either,
         * yes; read and in neither, no; history unreadable and not among the coins, unknown (null).
         */
        internal fun wentOutFrom(coinTxIds: List<String>?, historyTxIds: List<String>?, sentId: String): Boolean? {
            if (coinTxIds != null && sentAmong(coinTxIds, setOf(sentId)) != null) return true
            if (historyTxIds == null) return null
            return sentAmong(historyTxIds, setOf(sentId)) != null
        }
    }
}

/** What stopped a gift request; [message] is the localized reason (iOS `GiftRequestAsker.Failure.errorDescription`). */
class GiftRequestException(val failure: GiftRequestAsker.Failure) : IllegalStateException() {
    override val message: String
        get() = when (failure) {
            GiftRequestAsker.Failure.CLOSED -> covenantText(R.string.grui_b4_not_accepting, "This link isn't accepting requests right now.")
            GiftRequestAsker.Failure.BUSY -> covenantText(R.string.grcoreb4_busy, "Lots of people are asking right now. Try again in a minute.")
            GiftRequestAsker.Failure.SIGNED_OUT -> covenantText(R.string.covcorebb_sign_in_again, "Sign in again to do this.")
            GiftRequestAsker.Failure.OWN_LINK -> covenantText(R.string.grcoreb4_own_link, "This is your own gift request link.")
            GiftRequestAsker.Failure.ALREADY_ASKED ->
                covenantText(R.string.grcoreb4_already_asked, "You've already asked for a gift with this link.")
            GiftRequestAsker.Failure.PHONE_RECORDS ->
                covenantText(R.string.grcoreb4_phone_records, "K couldn't read this phone's records. Unlock your phone and try again.")
            // iOS 1e8a5e22 `anotherWaiting` (audit 2026-12-06 M3)
            GiftRequestAsker.Failure.ANOTHER_WAITING -> covenantText(
                R.string.g1e8_another_waiting, "Your other gift request is still waiting for its turn. Try again once it's sent.",
            )
        }
}
