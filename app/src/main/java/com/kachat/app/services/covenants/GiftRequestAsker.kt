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
    /** The owner's published quantum-safe key: which of a link's two pots to ask (iOS 5.6). */
    private val quantumSafeKeys: dagger.Lazy<com.kachat.app.services.quantumsafe.QuantumSafeKeyService>,
) {
    enum class Status { CHECKING, OPEN, CLOSED, UNKNOWN }

    enum class Failure { CLOSED, BUSY, SIGNED_OUT, OWN_LINK, ALREADY_ASKED, PHONE_RECORDS, ANOTHER_WAITING, UNCHECKED }

    /** [status]'s answer: whether the pot can pay for a request, and when its next turn is (epoch ms) if not now. */
    data class StatusAnswer(val status: Status, val readyAt: Long?)

    /**
     * A request waiting for its turn, kept so it goes out even if K closes: per account, one at a time. [sentId]: the
     * transaction last handed to the network for it, asked about before it's sent again (audit 2026-12-07 L9).
     */
    data class Pending(
        val account: String,
        val owner: String,
        val message: String,
        val since: Long,
        val sentId: String? = null,
        /** Every transaction tried for it, so a later try doesn't hide an earlier one that landed (iOS 7d3fc478
         *  `triedTxIds`, audit 2026-12-07-2 L12). */
        val tried: List<String> = emptyList(),
        /** The pot it was asked of (null: version 1, from before there were two): a resume keeps to it, so one request
         *  never goes to both (iOS 5.6 `potVersion`). */
        val potVersion: Int? = null,
    ) {
        /** [tried] and [sentId], lowercased, each once. */
        val allTried: List<String> get() = (tried + listOfNotNull(sentId)).map { it.lowercase() }.distinct()

        /** The pot a resume keeps to: none while nothing was ever tried on version 1, so a request whose owner moved the pot to
         *  version 2 mid-wait asks there, never reading as closed (iOS 75f61141, audit 2026-12-20). Once tried, kept. */
        val keptVersion: Int? get() = if ((potVersion ?: 1) == 1 && allTried.isEmpty()) null else potVersion ?: 1
    }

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
    /** When a request past a day was last looked for on its pot ([resumePending]), per account (iOS 7d3fc478). */
    private val lastLateCheck = java.util.concurrent.ConcurrentHashMap<String, Long>()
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

    /** The pot each link was found to use this run ([pot]): what [prepare] seals for. */
    private val chosen = java.util.concurrent.ConcurrentHashMap<String, GiftRequestPot>()

    /**
     * Which of a link's two pots to ask (iOS 5.6, owner 2026-12-19): version 2, the note sealed to the owner's quantum-safe
     * key, once they have published one; version 1 when a read says they haven't (they can't open a box). Null when that
     * couldn't be read: nothing goes the old way by mistake. A request already started keeps to its pot ([keeping]).
     */
    suspend fun pot(link: GiftAskLink, keeping: Int? = null): GiftRequestPot? {
        val owner = link.address.lowercase()
        val sends = com.kachat.app.services.quantumsafe.QuantumSafe.sends
        val found: GiftRequestPot? = when {
            keeping != null && (keeping == 1 || !sends) -> GiftRequestPot.fromOwnerAddress(owner, keeping)
            !sends -> GiftRequestPot.fromOwnerAddress(owner)
            else -> when (quantumSafeKeys.get().lookup(owner)) {
                is com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Key -> GiftRequestPot.fromOwnerAddress(owner, 2)
                com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.None -> if (keeping == 2) null else GiftRequestPot.fromOwnerAddress(owner)
                com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Unknown -> null
            }
        }
        found?.let { chosen[owner] = it }
        return found
    }

    /** A link's version 1 pot and its coins, when a node says it still takes requests; null otherwise (iOS 953af3a1, audit 2026-12-21 M6). */
    private suspend fun openVersionOne(link: GiftAskLink): Pair<GiftRequestPot, List<UtxoEntry>>? {
        val old = GiftRequestPot.fromOwnerAddress(link.address, 1) ?: return null
        val oldCoins = try {
            network.coins(listOf(old.address))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (!nodeAnswered(oldCoins) || oldCoins.none { old.takesRequests(it) }) return null
        return old to oldCoins
    }

    /** Whether the pot behind a link can pay for a request, and when its next turn is if not now. */
    suspend fun status(link: GiftAskLink): StatusAnswer = withContext(Dispatchers.Default) {
        val keeping = signedIn()?.let { pending(it) }?.takeIf { it.owner.equals(link.address, ignoreCase = true) }?.keptVersion
        var pot = pot(link, keeping) ?: return@withContext StatusAnswer(Status.UNKNOWN, null)
        var coins = try {
            network.coins(listOf(pot.address))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext StatusAnswer(Status.UNKNOWN, null)
        }
        // the REST API alone can't say: its coins never take a request, which isn't the link closing (iOS 7d3fc478
        // `isPlainSpendable`, audit 2026-12-07-4 L2)
        if (!nodeAnswered(coins)) return@withContext StatusAnswer(Status.UNKNOWN, null)
        // version 2 closed while version 1 still takes requests: the owner's K hasn't moved its Kaspa over yet (or they use
        // only K Desktop or K Android), so version 1 is asked, sealed today's way (iOS 953af3a1, audit 2026-12-21 M6)
        if (pot.version == 2 && keeping == null && coins.none { pot.takesRequests(it) }) {
            openVersionOne(link)?.let { (old, oldCoins) ->
                chosen[link.address.lowercase()] = old
                pot = old
                coins = oldCoins
            }
        }
        // version 1 closed while no key was known: the owner may have published one since, and moved the pot to version 2
        // (iOS audit 2026-12-19)
        if (pot.version == 1 && keeping == null && com.kachat.app.services.quantumsafe.QuantumSafe.sends && coins.none { pot.takesRequests(it) } &&
            quantumSafeKeys.get().lookup(link.address, refresh = true) is com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Key
        ) {
            val fresh = GiftRequestPot.fromOwnerAddress(link.address, 2)
            val freshCoins = fresh?.let { runCatching { network.coins(listOf(it.address)) }.getOrNull() }
            if (fresh != null && freshCoins != null && nodeAnswered(freshCoins)) {
                chosen[link.address.lowercase()] = fresh
                pot = fresh
                coins = freshCoins
            }
        }
        val usable = coins.filter { pot.takesRequests(it) }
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
        network.history(address, 5, waitsForLimit = false)?.let { return it.isEmpty() }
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
    suspend fun prepare(link: GiftAskLink, message: String): Prepared = prepare(link, message, resealing = false)

    private suspend fun prepare(link: GiftAskLink, message: String, resealing: Boolean): Prepared = withContext(Dispatchers.Default) {
        // the pot [pot] found this run (the screen's check, or a resume): not read yet, it says so
        val pot = chosen[link.address.lowercase()] ?: throw GiftRequestException(Failure.UNCHECKED)
        val potAddress = pot.address
        val linkKey = pot.linkKey
        val me = signedIn() ?: throw GiftRequestException(Failure.SIGNED_OUT)
        val key = runCatching { walletManager.getPrivateKeyBytes() }.getOrNull()?.takeIf { AccountKey.belongsTo(it, me) }
            ?: throw GiftRequestException(Failure.SIGNED_OUT)
        if (me == pot.ownerAddress.lowercase()) throw GiftRequestException(Failure.OWN_LINK)
        if (GiftRequestPhone.hasAsked(context, linkKey)) throw GiftRequestException(Failure.ALREADY_ASKED)
        // one at a time: a second one while another waits was dropped, or took its place (audit 2026-12-06 M3)
        if (running.get() && !resealing) throw GiftRequestException(Failure.ANOTHER_WAITING)
        if (blocksAnother(pending(me), link.address, System.currentTimeMillis(), message)) throw GiftRequestException(Failure.ANOTHER_WAITING)
        val mark = GiftRequestPhone.mark(context, linkKey) ?: throw GiftRequestException(Failure.PHONE_RECORDS)
        val note = GiftRequestNote.make(pot = potAddress, address = me, message = message, mark = mark, key = key)
        val ownerKey = if (pot.version == 2) quantumSafeKeys.get().pinned(link.address) else null
        if (pot.version == 2 && ownerKey == null) throw GiftRequestException(Failure.UNCHECKED)
        val payload = note.sealed(pot, ownerKey, key)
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
     * [fellBack]: this is already the other pot's try, so a closed one doesn't go back to the first (iOS 953af3a1).
     */
    private suspend fun send(request: Prepared, onWait: (Long?) -> Unit, fellBack: Boolean = false): String {
        val pot = request.pot
        val potAddress = request.potAddress
        val me = request.account
        val payload = request.payload
        // a request to another link still kept (a day or more old) is let go for this one: its row says it's not known,
        // never read as gone (iOS 7d3fc478, audit 2026-12-08-5 L19)
        pending(me)?.takeIf { it.owner != request.link.address }?.let { other ->
            val otherRow = GiftRequestChat.askId(account = me, owner = other.owner, message = other.message)
            giftRequestChat.get().markFailed(otherRow, couldntTell(), me)
        }
        val saved = pending(me)?.takeIf { it.owner == request.link.address }
        // the first time it was asked stays: a resume doesn't start its day over (audit 2026-12-06 L10)
        val since = saved?.since ?: System.currentTimeMillis()
        // Killed after it was handed to the network and before it was marked sent, it went out maybe: the pot's coins and
        // history say, and a request that went is finished, not sent again for another fee (audit 2026-12-07 L9).
        // Every try counts, not only the last: a later one's id overwrote an earlier one that landed (iOS 7d3fc478
        // `triedTxIds`, audit 2026-12-07-2 L12); one still in a node's mempool went too.
        val ours = LinkedHashSet<String>()
        val tried = saved?.allTried.orEmpty()
        if (tried.isNotEmpty()) {
            ours += tried
            when (val went = wentOut(potAddress, tried.toSet(), since)) {
                is WentOut.Went -> return finish(request, went.id)
                WentOut.Unknown -> throw GiftRequestException(Failure.BUSY) // it stays, and is looked at again next time
                WentOut.NotOut -> Unit
            }
        }
        setPending(Pending(account = me, owner = request.link.address, message = request.message, since = since, sentId = saved?.sentId, tried = tried,
            potVersion = request.pot.version), me)
        val lost = HashSet<String>()
        // the node's refusals of each transaction: a few, then it stops (audit 2026-12-07 L11)
        val refusals = HashMap<String, Int>()
        // the coin tried last: tried again first, so a retry after a lost answer can't pick an equal coin and send a second
        // request (iOS 65001a63, Desktop's audit 2026-12-07 L5)
        var lastCoin: String? = null
        // reads in a row that found the pot taking no requests: one alone may be a node that hasn't caught up, or the REST
        // API's empty answer (iOS 7d3fc478, audit 2026-12-08-2 L22)
        var closedReads = 0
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
            // no node answered (the REST API alone): it waits and reads again, as for a failed read, still waiting on its row;
            // the request isn't dropped as if the link had closed (iOS 7d3fc478, audit 2026-12-08 M12, 2026-12-08-2 L22)
            if (!nodeAnswered(read)) {
                onWait(null)
                delay(3_000L)
                continue
            }
            val coins = read.filter { pot.takesRequests(it) }
            if (coins.isEmpty()) {
                // closed only when it reads so twice: an empty REST answer or one lagging node never ends the request (L22)
                closedReads += 1
                if (closedReads < 2) {
                    delay(3_000L)
                    continue
                }
                // version 1 closed with nothing tried on it: the owner may have moved the pot to version 2 meanwhile, so it asks
                // there, sealed again for it (iOS 75f61141, audit 2026-12-20)
                if (pot.version == 1 && tried.isEmpty() && ours.isEmpty() && !fellBack && com.kachat.app.services.quantumsafe.QuantumSafe.sends &&
                    this.pot(request.link)?.version == 2
                ) {
                    val again = try {
                        prepare(request.link, request.message, resealing = true)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    if (again != null) return send(again, onWait, fellBack = true)
                }
                // version 2 closed with nothing tried on it while version 1 still takes requests (the owner's K hasn't moved
                // it over): asked there, sealed today's way (iOS 953af3a1, audit 2026-12-21 M6)
                if (pot.version == 2 && tried.isEmpty() && ours.isEmpty() && !fellBack) {
                    val old = openVersionOne(request.link)?.first
                    if (old != null) {
                        chosen[request.link.address.lowercase()] = old
                        val again = try {
                            prepare(request.link, request.message, resealing = true)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                        if (again != null) return send(again, onWait, fellBack = true)
                    }
                }
                setPending(null, me)
                throw GiftRequestException(Failure.CLOSED)
            }
            closedReads = 0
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
            // its id kept before it goes: a resume asks the pot about it first (audit 2026-12-07 L9), with every one before it
            // (audit 2026-12-07-2 L12)
            setPending(
                Pending(
                    account = me, owner = request.link.address, message = request.message, since = since, sentId = id,
                    tried = ours.map { it.lowercase() }.distinct(),
                    potVersion = pot.version,
                ),
                me,
            )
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
                // the REST API alone says nothing of whether the coin is gone: look again (iOS 7d3fc478, audits 2026-12-08
                // M12, 2026-12-08-4 L7)
                if (!nodeAnswered(after)) {
                    delay(3_000L)
                    continue
                }
                // the coin is still there: try it again, a few times at most; gone to someone else: the next one
                if (after.none { coinName(it) == coinName(coin) }) {
                    // the coin is gone: maybe ours, already rebuilt by the owner's K, so the mempool and the pot's recent
                    // history say first; unreadable, it may be ours, so no second request this run (iOS 7d3fc478, audit
                    // 2026-12-08-3 L19)
                    if (network.inMempool(id)) return finish(request, id.lowercase())
                    val recent = network.history(
                        potAddress, RECENT_LOOKED_AT, stopAtBlockTime = (System.currentTimeMillis() - 15 * 60_000L).coerceAtLeast(0L),
                    ) ?: throw GiftRequestException(Failure.BUSY)
                    sentAmong(recent.map { it.transactionId }, setOf(id))?.let { return finish(request, it) }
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
        GiftRequestPhone.noteAsked(context, request.pot.linkKey)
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

    /** Whether one of a request's tries reached the pot ([wentOut]). */
    sealed class WentOut {
        data class Went(val id: String) : WentOut()
        data object NotOut : WentOut()
        data object Unknown : WentOut()
    }

    /**
     * Whether one of the request's [tried] transactions went in (audit 2026-12-07 L9; every try since iOS 7d3fc478, audit
     * 2026-12-07-2 L12): its coin back in the pot, the transaction in a node's mempool, or in the pot's history since it was
     * asked ([since]); [WentOut.Unknown] when that couldn't be read.
     */
    private suspend fun wentOut(potAddress: String, tried: Set<String>, since: Long): WentOut {
        val coins = try {
            network.coins(listOf(potAddress))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (coins != null) sentAmong(coins.map { it.outpoint.transactionId }, tried)?.let { return WentOut.Went(it) }
        // the mempool's "nothing" means something only from a node that's there: with none (the pot unread, or read from
        // the REST API alone) it waits for the next time, never asks again while one may still be on its way (iOS 7d3fc478,
        // audit 2026-12-08-2 L22)
        if (!GiftRequestAsker.nodeAnswered(coins)) return WentOut.Unknown
        // still waiting in a node's mempool: it went, never asked again (iOS 7d3fc478 `getMempoolEntry`)
        for (id in tried) if (network.inMempool(id)) return WentOut.Went(id.lowercase())
        // read back to a quarter of an hour before it was first asked, however busy the pot (iOS 7d3fc478 `stopAtBlockTime`,
        // audit 2026-12-07-3 M3): a read that stopped at its cap short of that says nothing of what's older
        val stop = since - 15 * 60_000L
        val history = network.history(potAddress, HISTORY_LOOKED_AT, stopAtBlockTime = stop)
        val historyIds = history?.map { it.transactionId }
        if (historyIds != null) sentAmong(historyIds, tried)?.let { return WentOut.Went(it) }
        val complete = history != null && historyReachedStop(history.size, history.mapNotNull { it.blockTime }.minOrNull(), stop, HISTORY_LOOKED_AT)
        return wentOutAmong(coins?.map { it.outpoint.transactionId }, historyIds?.takeIf { complete }, tried)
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
            // one sent before K closed may have gone: the pot says so first, never failed and asked again (iOS 7d3fc478,
            // audit 2026-12-08-3 L18)
            val tried = saved.allTried
            val savedPot = GiftRequestPot.fromOwnerAddress(saved.owner, saved.potVersion ?: 1)
            val potAddress = savedPot?.address
            if (tried.isEmpty() || potAddress == null) {
                setPending(null, me)
                giftRequestChat.get().markFailed(
                    row, covenantText(R.string.g65_request_couldnt_go, "This request couldn't go out. Ask again from the link."), me,
                )
                return
            }
            // a week on, unreadable all that time: let go, so it never holds a new request back or re-reads a busy pot
            // forever (iOS 7d3fc478, audit 2026-12-08-4 L6); its row says it's not known (2026-12-08-5 L19)
            if (isPastLetGo(saved.since, System.currentTimeMillis())) {
                setPending(null, me)
                countdown.get().settled(row)
                giftRequestChat.get().markFailed(row, couldntTell(), me)
                return
            }
            // looked for at most every six hours per account, not on every return to K (iOS 7d3fc478 `lastLateCheck`)
            val now = System.currentTimeMillis()
            if (!lateCheckDue(lastLateCheck[me], now)) return
            if (!running.compareAndSet(false, true)) return
            lastLateCheck[me] = now
            scope.launch {
                try {
                    val went = wentOut(potAddress, tried.toSet(), saved.since)
                    if (signedIn() != me) return@launch
                    when (went) {
                        is WentOut.Went -> {
                            // settled: the countdown no longer speaks for its row (iOS 7d3fc478, audit 2026-12-08-5 L19)
                            countdown.get().settled(row)
                            GiftRequestPhone.noteAsked(context, savedPot?.linkKey ?: potAddress)
                            setPending(null, me)
                            addOwnersChat(saved.owner, me)
                            giftRequestChat.get().clearFailure(row, me)
                            giftRequestChat.get().post(row, saved.owner, saved.message, System.currentTimeMillis(), isOutgoing = true)
                            Log.i(TAG, "A request from before K closed went: ${went.id.take(12)}")
                        }
                        WentOut.NotOut -> {
                            countdown.get().settled(row)
                            setPending(null, me)
                            giftRequestChat.get().markFailed(
                                row, covenantText(R.string.g65_request_couldnt_go, "This request couldn't go out. Ask again from the link."), me,
                            )
                        }
                        // nothing could be read: a later return to K looks again
                        WentOut.Unknown -> Unit
                    }
                } finally {
                    running.set(false)
                }
            }
            return
        }
        scope.launch {
            // the pot it was asked of (a request from before two pots is version 1's); not readable now, the next time
            val link = GiftAskLink.of(saved.owner)
            if (pot(link, saved.keptVersion) == null || running.get() || signedIn() != me) return@launch
            val request = try {
                prepare(link, saved.message)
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

        /** How often a request past its day is looked for on its pot (iOS 7d3fc478 `lastLateCheck`: six hours). */
        internal const val LATE_CHECK_GAP_MS = 6 * 3_600_000L

        /** Whether a request past its day is looked for on its pot now, last looked for at [lastMs] (iOS 7d3fc478, audit
         *  2026-12-08-3 L18). */
        internal fun lateCheckDue(lastMs: Long?, nowMs: Long): Boolean = lastMs == null || nowMs - lastMs >= LATE_CHECK_GAP_MS

        /** A request past its day is let go after a week unreadable (iOS 7d3fc478, audit 2026-12-08-4 L6). */
        internal const val LET_GO_MS = 7 * DAY_MS

        /** Whether a request first asked at [sinceMs] is let go now: no longer held, its row "not known" (iOS 7d3fc478,
         *  audit 2026-12-08-4 L6, 2026-12-08-5 L19). */
        internal fun isPastLetGo(sinceMs: Long, nowMs: Long): Boolean = nowMs - sinceMs > LET_GO_MS

        /** A request's row when K can't tell whether it went out (iOS 7d3fc478, audit 2026-12-08-5 L19). */
        internal fun couldntTell(): String =
            covenantText(R.string.a7da845_couldnt_tell_request, "K couldn't tell whether this request went out.")

        /** An account's waiting request (iOS 1e8a5e22 `kachat_gift_request_pending_v2_<account>`). */
        internal fun pendingKey(account: String): String = "kachat_gift_request_pending_v2_${account.lowercase()}"

        /** Another request of this account waits for another link, within its day: this one can't go yet (audit
         *  2026-12-06 M3). The same link's is this one again. */
        internal fun blocksAnother(waiting: Pending?, owner: String, now: Long, message: String? = null): Boolean =
            waiting != null && now - waiting.since < DAY_MS &&
                // the same link asked again with other words while the first waits: the first goes (or went) as it was,
                // never shown as this one (iOS 7612c310, audit 2026-12-08-6 L26)
                (waiting.owner != owner || (message != null && waiting.message != message))

        /** A resumed request that couldn't be prepared stays only for what can pass (iOS `[.signedOut, .anotherWaiting,
         *  .phoneRecords]`). */
        internal fun keepsPending(error: Throwable): Boolean = when ((error as? GiftRequestException)?.failure) {
            Failure.SIGNED_OUT, Failure.ANOTHER_WAITING, Failure.PHONE_RECORDS, Failure.UNCHECKED -> true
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
            // every try (iOS 7d3fc478 `triedTxIds`, audit 2026-12-07-2 L12)
            if (pending.tried.isNotEmpty()) add("tried", com.google.gson.JsonArray().apply { pending.tried.forEach { add(it) } })
            pending.potVersion?.let { addProperty("potVersion", it) }
        }.toString()

        internal fun decodePending(text: String?): Pending? {
            if (text.isNullOrEmpty()) return null
            return runCatching {
                val o = JsonParser.parseString(text).asJsonObject
                val sentId = o.get("sentId")?.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() }
                val tried = o.get("tried")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.mapNotNull { element -> element.takeIf { it.isJsonPrimitive }?.asString?.takeIf { it.isNotBlank() } }
                    .orEmpty()
                val potVersion = o.get("potVersion")?.takeIf { it.isJsonPrimitive }?.asInt?.takeIf { it == 1 || it == 2 }
                Pending(o.get("account").asString, o.get("owner").asString, o.get("message").asString, o.get("since").asLong, sentId, tried, potVersion)
            }.getOrNull()
        }

        /**
         * Which of [tried] went in, from the pot's coins' transactions and its history (audit 2026-12-07-2 L12): in either,
         * that one; read and in neither, [WentOut.NotOut]; history unreadable and none among the coins, [WentOut.Unknown].
         */
        internal fun wentOutAmong(coinTxIds: List<String>?, historyTxIds: List<String>?, tried: Set<String>): WentOut {
            if (coinTxIds != null) sentAmong(coinTxIds, tried)?.let { return WentOut.Went(it) }
            if (historyTxIds == null) return WentOut.Unknown
            return sentAmong(historyTxIds, tried)?.let { WentOut.Went(it) } ?: WentOut.NotOut
        }

        /** Whether a node answered the pot's read [coins] (iOS 7d3fc478 `!fromRest`, audit 2026-12-08-2 L22): false when it
         *  couldn't be read (null) or every coin came from the REST API alone. An empty answer counts as a node's. */
        internal fun nodeAnswered(coins: List<UtxoEntry>?): Boolean =
            coins != null && (coins.isEmpty() || coins.any { !it.utxoEntry.fromRest })

        /** The node's refusals of one request's transaction before it stops (audit 2026-12-07 L11). */
        internal const val MAX_REFUSALS = 3

        /** How many of the pot's transactions a resume looks through for its own (audit 2026-12-07 L9), back to a quarter of
         *  an hour before it was asked: 5,000, so a busy pot still reads that far (iOS 7d3fc478, audit 2026-12-07-3 M3). */
        private const val HISTORY_LOOKED_AT = 5_000

        /**
         * A history read of [count] transactions, the oldest at [oldestAt] (null for none dated), reached [stop] or the
         * pot's whole history: fewer than [cap] read (it ended), or one from before [stop]. A read that stopped at [cap] short
         * of it says nothing of older ones (iOS 7d3fc478 `complete && !hitCap`, audit 2026-12-07-3 M3).
         */
        internal fun historyReachedStop(count: Int, oldestAt: Long?, stop: Long, cap: Int): Boolean =
            count < cap || (oldestAt != null && oldestAt < stop)

        /** How many of the pot's latest transactions a lost answer's gone coin is looked for in (iOS 7d3fc478, audit
         *  2026-12-08-3 L19). */
        private const val RECENT_LOOKED_AT = 500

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
            // iOS 5.6 `unchecked`: the owner's quantum-safe key couldn't be read
            GiftRequestAsker.Failure.UNCHECKED -> covenantText(R.string.qs56_link_check_failed, "K couldn't check this link just now. Try again in a moment.")
        }
}
