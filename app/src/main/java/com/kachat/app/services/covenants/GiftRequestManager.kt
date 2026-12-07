package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.AddressActivityNotifier
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.PushRegistrationManager
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.util.AccountKey
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The owner's pot and the requests it paid for, read from the network (iOS b4ca4a7b `GiftRequestManager`): the pot's coins
 * from the node, its history from the Kaspa REST API (a node keeps no history by address), each note opened with the
 * owner's key. The flows follow the signed-in account by themselves: Log Out and a switch empty them.
 */
@Singleton
class GiftRequestManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val chatRepository: dagger.Lazy<ChatRepository>,
    private val namesRegistry: dagger.Lazy<KachatNamesRegistry>,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val notificationHelper: dagger.Lazy<NotificationHelper>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    private val pushRegistration: dagger.Lazy<PushRegistrationManager>,
    /** Each request waiting is a message in the asker's chat (iOS cbf88b2d `GiftRequestChat`). */
    private val giftRequestChat: dagger.Lazy<GiftRequestChat>,
) {
    data class Request(
        /** The request's transaction. */
        val id: String,
        val address: String,
        val message: String,
        val mark: String,
        /** Epoch ms. */
        val at: Long,
        val answer: Answer = Answer.Waiting,
        val username: String? = null,
        /** Nothing received or sent before asking; null until checked. */
        val isNewAccount: Boolean? = null,
        /** The same phone or address asked this pot before. */
        val askedBefore: Boolean = false,
        /** Its username and history were looked up (a request without a username is never looked up again, audit
         *  2026-12-05-2 M6). */
        val factsChecked: Boolean? = null,
    ) {
        sealed class Answer {
            data object Waiting : Answer()
            data class Gifted(val sompi: Long, val txId: String?) : Answer()
            data object Ignored : Answer()
        }

        val isWaiting: Boolean get() = answer == Answer.Waiting
        val isIgnored: Boolean get() = answer == Answer.Ignored
        val isGifted: Boolean get() = answer is Answer.Gifted
    }

    /** What's saved per account: the requests, and the deleted ids, oldest first (audit 2026-12-05-2 L4: a set's order is
     *  arbitrary), and how far the pot's history has been read ([readThrough], block time ms; iOS bf7867f7, audit
     *  2026-12-07 L8). */
    internal data class Saved(
        val requests: List<Request> = emptyList(),
        val deleted: List<String> = emptyList(),
        val readThrough: Long? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val prefs by lazy { CovenantStore.prefs(context) }

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()

    private val _requests = MutableStateFlow<List<Request>>(emptyList())
    val requests: StateFlow<List<Request>> = _requests.asStateFlow()

    private val _potSompi = MutableStateFlow<Long?>(null)

    /** What the pot holds; null until the node has said. */
    val potSompi: StateFlow<Long?> = _potSompi.asStateFlow()

    private val _isTaking = MutableStateFlow(false)
    val isTaking: StateFlow<Boolean> = _isTaking.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isTakingOut = MutableStateFlow(false)
    val isTakingOut: StateFlow<Boolean> = _isTakingOut.asStateFlow()

    private var account: String? = null
    private var isLoaded = false

    /** The signed-in account's data was just deleted: nothing of it is written back while it leaves. */
    private var isDeleted = false
    private var deleted: List<String> = emptyList()
    private var deletedSet: Set<String> = emptySet()
    private var lastRefresh: Long? = null

    /** How far the pot's history has been read (block time, ms): a read starts there, not from the beginning while no
     *  request is stored (iOS bf7867f7 `readThrough`, audit 2026-12-07 L8). */
    private var readThrough: Long? = null

    /** The account a refresh is running for (audit 2026-12-05-2 L25: another account's doesn't hold this one's back). */
    private var refreshingFor: String? = null
    private val isMerging = AtomicBoolean(false)

    /** One spend of the pot's coins at a time: the re-split ([keepCoins]) and Take Out (audit 2026-12-07 L6). */
    private val spendGate = PotSpendGate(isMerging)

    init {
        // Log Out, a switch and Delete Account: nothing of the account left stays in memory (iOS `reset` on Log Out)
        scope.launch { walletManager.signedInAddressFlow.collect { load() } }
    }

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()

    // The account they belong to

    /** The signed-in account, its own read again after a switch. */
    private fun load(): String? {
        synchronized(lock) {
            val now = signedIn()
            if (isLoaded && now == account) return now
            clear()
            account = now
            isLoaded = true
            isDeleted = false
            if (now == null) return null
            val saved = decode(prefs.getString(key(now), null))
            _requests.value = saved.requests
            deleted = saved.deleted
            deletedSet = saved.deleted.toHashSet()
            readThrough = saved.readThrough
            registeredPotFlow.value = prefs.getString(potKey(now), null)
            return now
        }
    }

    /** Called with the lock held. */
    private fun clear() {
        _requests.value = emptyList()
        deleted = emptyList()
        deletedSet = emptySet()
        _potSompi.value = null
        _isTaking.value = false
        lastRefresh = null
        readThrough = null
        refreshingFor = null
        _isRefreshing.value = false
        // the next account its own first check (iOS bf7867f7 `reset`, audit 2026-12-07 L9)
        lastBackgroundCheck = 0L
        lastGiftScan = 0L
        registeredPotFlow.value = null
    }

    /** The account left (iOS `reset`, on Log Out): nothing of it stays to be written back. */
    fun reset() {
        synchronized(lock) {
            account = null
            isLoaded = false
            clear()
        }
    }

    private fun isStill(owner: String): Boolean = load() == owner

    /** Runs [block] on [owner]'s own, or not at all once another account is here. */
    private inline fun <T : Any> ifStill(owner: String, block: () -> T): T? = synchronized(lock) { if (load() == owner) block() else null }

    /** Called with the lock held. */
    private fun save() {
        val owner = account ?: return
        if (isDeleted) return
        // the newest kept, the waiting ones first: spam can't grow the record without end (iOS bf7867f7, audit 2026-12-07 M5)
        val kept = kept(_requests.value)
        if (kept != _requests.value) _requests.value = kept
        prefs.edit().putString(key(owner), encode(Saved(kept, deleted.takeLast(DELETED_KEPT), readThrough))).apply()
    }

    /** Delete Account: everything saved of [wallet] (iOS b4ca4a7b WalletManager: both keys; bf7867f7: when its pot last
     *  split). */
    fun removeAllData(wallet: String) {
        synchronized(lock) {
            if (account.equals(wallet, ignoreCase = true)) {
                clear()
                isDeleted = true
            }
            prefs.edit().remove(key(wallet)).remove(potKey(wallet)).remove(splitAtKey(wallet)).commit()
        }
    }

    // What the screens read

    val pot: GiftRequestPot? get() = signedIn()?.let { GiftRequestPot.fromOwnerAddress(it) }
    val link: GiftAskLink? get() = signedIn()?.let { GiftAskLink(it) }
    val waiting: List<Request> get() = _requests.value.filter { it.isWaiting }
    val gifted: List<Request> get() = _requests.value.filter { it.isGifted }
    val ignored: List<Request> get() = _requests.value.filter { it.isIgnored }
    val giftedSompi: Long get() = giftedSompi(_requests.value)

    /**
     * [address]'s chat holds a request of theirs (iOS 65001a63 `isHiddenRequest`): someone asking through your referral
     * link is new, with no username yet, so it's shown in Message Requests whatever Who Can Message says, as the link
     * invites exactly them (owner, 2026-12-07).
     */
    fun hasRequestRowFrom(address: String): Boolean {
        val rows = runCatching { giftRequestChat.get().ids.value }.getOrDefault(emptySet())
        if (rows.isEmpty()) return false
        return _requests.value.any { it.address.equals(address, ignoreCase = true) && it.id.lowercase() in rows }
    }

    /** This account's pot for the push service (`gift_request_pots`), if it ever held Kaspa. */
    fun registeredPot(): String? {
        val owner = signedIn() ?: return null
        return prefs.getString(potKey(owner), null)
    }

    // Reading the network

    /** When [checkWhileOpen] last read (ms); 0 for never. */
    @Volatile private var lastBackgroundCheck = 0L

    /** Accounts checked once since K opened, whether or not their link has held Kaspa on this phone: a new install, a
     *  restore or a second device finds its requests without Referral Link opened first (iOS bf7867f7, audit 2026-12-07
     *  L10). */
    private val checkedOnce = java.util.Collections.synchronizedSet(HashSet<String>())

    /**
     * With K open, every two minutes or so, while this account's link has ever held Kaspa (once per launch otherwise; iOS
     * cbf88b2d `checkWhileOpen`, on the chat sweep's beat): new requests come into Chats without the Referral Link screen
     * open (the push asks at once when it comes). An empty pot is read every half hour, and a read waits for a message on
     * its way (iOS bf7867f7, audit 2026-12-07 L7, L8).
     */
    fun checkWhileOpen() {
        if (!notificationHelper.get().isAppInForeground) return
        val me = signedIn() ?: return
        val firstTime = checkedOnce.add(me)
        if (!firstTime && registeredPot() == null) return
        val now = System.currentTimeMillis()
        val gap = if (_potSompi.value == 0L && account == me) 1_800_000L else 110_000L
        if (!firstTime && lastBackgroundCheck != 0L && now - lastBackgroundCheck < gap) return
        lastBackgroundCheck = now
        scope.launch {
            com.kachat.app.ui.components.SendFlight.rest()
            refreshNow(force = false)
        }
    }

    /** The pot's coins, then any request not read yet. [force] reads again within the half minute. */
    suspend fun refresh(force: Boolean = false): Unit = withContext(Dispatchers.Default) { refreshNow(force) }

    private suspend fun refreshNow(force: Boolean) {
        val owner = load() ?: return
        val pot = GiftRequestPot.fromOwnerAddress(owner) ?: return
        val address = pot.address
        synchronized(lock) {
            if (account != owner || refreshingFor == owner) return
            val last = lastRefresh
            if (!force && last != null && System.currentTimeMillis() - last < 30_000L) return
            refreshingFor = owner
            _isRefreshing.value = true
        }
        try {
            readPot(owner, pot, address)
            readRequests(owner, address, force)
        } finally {
            synchronized(lock) {
                if (refreshingFor == owner) {
                    refreshingFor = null
                    _isRefreshing.value = false
                }
            }
        }
    }

    private suspend fun readPot(owner: String, pot: GiftRequestPot, address: String) {
        val coins = try {
            network.coins(listOf(address))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        val ordinary = coins.filter { it.utxoEntry.covenantId.isNullOrEmpty() }
        val held = ContractSpend.total(ordinary)
        val firstSaved = ifStill(owner) {
            _potSompi.value = held
            _isTaking.value = coins.any { GiftRequestPot.takesRequests(it) }
            if (held > 0 && !isDeleted && prefs.getString(potKey(owner), null) != address) {
                prefs.edit().putString(potKey(owner), address).apply()
                registeredPotFlow.value = address
                true
            } else {
                false
            }
        } ?: return
        // the push service watches it from now on (iOS `updateWatchedAddresses`)
        if (firstSaved) pushRegistration.get().registerAsync()
        // Kept as up to five coins ([GiftRequestPot.MOST_COINS]): each takes a request every ten minutes and can lose MAX_FEE
        // to spam each time, so five cap spam at about 1.8 KAS a day (iOS cbf88b2d, owner 2026-12-06; one coin before, audit
        // 2026-12-05-2 H1). Specks someone sends aren't worth their fee.
        val worth = ordinary.filter { it.utxoEntry.amount >= 1_000_000L }
        val daa = try {
            network.virtualDaaScore()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (daa != null && isStill(owner)) keepCoins(worth, daa, owner, pot)
    }

    private suspend fun readRequests(owner: String, address: String, force: Boolean = false) {
        // only what's newer than the newest request known (with room for late blocks), after the first read (audit
        // 2026-12-05-2 M6: never the whole history again each time)
        // and from how far it was read before, so a pot with no request stored isn't read whole each time (iOS bf7867f7,
        // audit 2026-12-07 L8)
        val stop = readFrom(_requests.value.maxOfOrNull { it.at }, synchronized(lock) { readThrough })
        // null: a page couldn't be read (iOS `history.complete` false)
        val history = network.history(address, 1_000, stopAtBlockTime = stop)
        if (!isStill(owner)) return
        val key = ownKey(owner) ?: return
        // a read that failed part way adds nothing and isn't counted: a request in the part it missed would be older than
        // the newest one added, and never read again (iOS 1e8a5e22, audit 2026-12-06 M5)
        if (history != null) {
            ifStill(owner) {
                lastRefresh = System.currentTimeMillis()
                val latest = history.mapNotNull { it.blockTime }.maxOrNull()
                if (latest != null && latest > (readThrough ?: 0L)) readThrough = latest
                Unit
            }
        }
        val known = _requests.value.mapTo(HashSet()) { it.id }
        val gone = synchronized(lock) { deletedSet }
        val found = requestsIn(history, address, owner, known, gone) { payload -> GiftRequestNote.open(payload, key, address) }.orEmpty()
        fillGiftAmounts(owner)
        // anything slow before rows are added re-checks the account (audit 2026-12-05-2 M8)
        if (!isStill(owner)) return
        if (found.isNotEmpty()) {
            // someone you blocked: set aside, and nothing rings (audit 2026-12-05-2 L12)
            val blocked = found.mapNotNull { request ->
                request.address.takeIf { runCatching { chatRepository.get().isChatBlocked(it) }.getOrDefault(false) }
            }.toSet()
            // no row in Profile's bell: it's a message in their chat, and rings like one (iOS cbf88b2d, owner 2026-12-06)
            ifStill(owner) {
                _requests.value = add(_requests.value, found, blocked).first
                save()
            } ?: return
        } else if (history != null) {
            // how far it was read, kept
            ifStill(owner) { save() } ?: return
        }
        // rows an older build put in the bell go (iOS cbf88b2d, owner 2026-12-06: a request is a chat, not a notification)
        val bell = notificationCenter.get()
        val bellRows = bell.entries.value.map { it.id }.filter { it.startsWith(BELL_PREFIX) }
        if (bellRows.isNotEmpty()) bell.remove(bellRows)
        // each one waiting is a message in the asker's chat (iOS cbf88b2d, owner 2026-12-06), which also rings like one; a
        // request from before this goes in on the next read
        val now = System.currentTimeMillis()
        val chat = giftRequestChat.get()
        for (request in _requests.value.reversed()) {
            if (!request.isWaiting || now - request.at >= 30 * DAY_MS) continue
            if (!isStill(owner)) return
            chat.post(request.id, request.address, request.message, request.at, isOutgoing = false)
        }
        lookUpFacts(owner)
        // up to 10 reads of people's histories: every 10 minutes at most, on a pot read every 2 (a forced read, as the
        // Referral Link screen or a push, looks at once; iOS bcd0ca51)
        val now2 = System.currentTimeMillis()
        if (force || lastGiftScan == 0L || now2 - lastGiftScan > GIFT_SCAN_GAP_MS) {
            lastGiftScan = now2
            findGifts(owner)
        }
    }

    @Volatile private var lastGiftScan = 0L

    /**
     * A payment of this account's to [person] was just filed in their chat (a gift from another device, read back, or
     * one sent here): their waiting request reads Gifted at once rather than at the next scan (iOS 25ffbd54, as K Desktop
     * 14055b4). Its amount, when not known, comes from their history ([fillGiftAmounts]). Off the caller's thread.
     */
    fun noteGift(person: String, txId: String, sompi: Long = 0L, atMs: Long) {
        if (!GiftRequestGifts.isTxId(txId)) return
        scope.launch {
            val owner = load() ?: return@launch
            if (!giftRequestChat.get().hasAny) return@launch
            val who = person.lowercase()
            val marked = ifStill(owner) {
                if (_requests.value.none { it.isWaiting && it.address.lowercase() == who }) return@ifStill false
                val (list, marked) = GiftRequestGifts.answer(_requests.value, who, listOf(GiftRequestGifts.Payment(txId.lowercase(), sompi, atMs)))
                if (marked) {
                    _requests.value = list
                    save()
                }
                marked
            } ?: return@launch
            if (marked && isStill(owner)) runCatching { chatRepository.get().acceptChat(who) }
        }
    }

    /**
     * Gifted on another device (K Desktop, another phone): read from the chain, so every device's card says so (iOS
     * bcd0ca51, owner 2026-12-07 "on both", as K Desktop d8f1b44). For requests still waiting and under 30 days old, at
     * most 10 people a read: their newest 20 transactions, and a payment is one spending any of this account's addresses
     * with something paid to them. Oldest first, each payment answers the newest still-waiting request of theirs made
     * before it, once. Ignored stays per device: nothing on the network says it.
     */
    private suspend fun findGifts(owner: String) {
        val now = System.currentTimeMillis()
        val known = _requests.value
        val used = known.mapNotNull { (it.answer as? Request.Answer.Gifted)?.txId?.lowercase() }.toSet()
        val people = GiftRequestGifts.peopleToCheck(known, now)
        if (people.isEmpty()) return
        val mine = runCatching { walletManager.ownAddressSetLowercased() }.getOrDefault(emptySet())
        if (mine.isEmpty()) return
        val gifted = LinkedHashSet<String>()
        for (person in people) {
            val history = network.history(person, 20) ?: continue
            if (!isStill(owner)) return
            val payments = GiftRequestGifts.payments(history, person, mine, used)
            ifStill(owner) {
                val (list, marked) = GiftRequestGifts.answer(_requests.value, person, payments)
                if (marked) {
                    _requests.value = list
                    gifted += person
                }
            } ?: return
        }
        if (gifted.isEmpty()) return
        ifStill(owner) { save() } ?: return
        // gifted: their chat leaves Message & Gift Requests, as a gift from this device does
        for (person in gifted) {
            if (!isStill(owner)) return
            runCatching { chatRepository.get().acceptChat(person) }
        }
    }

    /**
     * The pot as [GiftRequestPot.coinCount] coins, back to the pot with the owner's key (iOS cbf88b2d `keepCoins`; one coin,
     * `merge`, before): what to remake is [GiftRequestPot.keepPlan]'s, and fewer parts if the network's limit on small
     * outputs won't take that many.
     */
    private suspend fun keepCoins(coins: List<UtxoEntry>, daa: Long, owner: String, pot: GiftRequestPot) {
        // not while Take Out spends the same coins (audit 2026-12-07 L6)
        if (isMerging.get() || spendGate.isTakingOut || coins.isEmpty()) return
        // a split at most once in six hours per pot (iOS bf7867f7, audit 2026-12-07 M3)
        val splitAt = prefs.getLong(splitAtKey(owner), 0L)
        val plan = GiftRequestPot.keepPlan(coins, daa, splitRecently = GiftRequestPot.splitRecently(splitAt, System.currentTimeMillis()))
            ?: return
        val key = ownKey(owner) ?: return
        if (!spendGate.tryKeep()) return
        try {
            val redo = plan.redo.take(MAX_COINS)
            var parts = plan.parts
            var transaction: com.kachat.app.services.RawTransaction? = null
            while (transaction == null && parts >= 1) {
                transaction = try {
                    pot.rebuild(redo, parts, key)
                } catch (e: Exception) {
                    null
                }
                if (transaction == null) parts -= 1
            }
            // and never a lone coin into one coin, whatever the steps down above left (iOS bf7867f7, audit 2026-12-07 M2)
            if (transaction == null || !isStill(owner) || (plan.redo.size == 1 && parts == 1)) return
            addressActivityNotifier.get().markOwnTransaction(KaspaTransactionId.compute(transaction))
            try {
                network.submit(transaction, escalateOrphan = false)
                if (parts > 1) prefs.edit().putLong(splitAtKey(owner), System.currentTimeMillis()).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "The pot's coins weren't remade: ${e.message}")
            }
        } finally {
            spendGate.endKeep()
        }
    }

    /** Who asked: a username confirmed on chain, and whether the address had anything before asking. Once per request. */
    private suspend fun lookUpFacts(owner: String) {
        var changed = false
        for (request in _requests.value) {
            if (!request.isWaiting || request.factsChecked == true) continue
            val name = if (!KachatNamesService.isEnabled) null else try {
                namesRegistry.get().verifiedUsername(request.address)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            val history = network.history(request.address, FACTS_READ)
            val done = ifStill(owner) {
                val at = _requests.value.indexOfFirst { it.id == request.id }
                if (at < 0) return@ifStill false
                // nothing before asking counts only when the read reached their oldest (iOS 65001a63 `hitCap`)
                val hitCap = (history?.size ?: 0) >= FACTS_READ
                _requests.value = _requests.value.toMutableList().also { it[at] = withFacts(it[at], name, history?.map { tx -> tx.blockTime }, hitCap) }
                changed = true
                true
            }
            if (done != true) return
        }
        if (changed) ifStill(owner) { save() }
    }

    /** A gift sent through Send Kaspa is known by its transaction: how much it gave, once the network has it. */
    private suspend fun fillGiftAmounts(owner: String) {
        var changed = false
        val now = System.currentTimeMillis()
        for (request in _requests.value) {
            // a week at most: a gift that never shows in their newest 20 isn't read again every two minutes for good (iOS
            // bf7867f7, audit 2026-12-07 L8)
            if (now - request.at >= 7 * DAY_MS) continue
            val answer = request.answer as? Request.Answer.Gifted ?: continue
            val txId = answer.txId ?: continue
            if (answer.sompi != 0L) continue
            val history = network.history(request.address, 20) ?: continue
            val tx = history.firstOrNull { it.transactionId.equals(txId, ignoreCase = true) } ?: continue
            val given = tx.outputs.filter { it.scriptPublicKeyAddress?.lowercase() == request.address }
                .fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
            if (given <= 0L) continue
            ifStill(owner) {
                val at = _requests.value.indexOfFirst { it.id == request.id }
                if (at >= 0) {
                    _requests.value = _requests.value.toMutableList().also { it[at] = it[at].copy(answer = Request.Answer.Gifted(given, txId)) }
                    changed = true
                }
            }
        }
        if (changed) ifStill(owner) { save() }
    }

    /** The signed-in account's key, only while it's [owner]'s. */
    private fun ownKey(owner: String): ByteArray? =
        runCatching { walletManager.getPrivateKeyBytes() }.getOrNull()?.takeIf { AccountKey.belongsTo(it, owner) }

    // The owner's answers

    fun answer(id: String, answer: Request.Answer) {
        synchronized(lock) {
            // a chat row's id is lowercased (`GiftRequestChat.post`)
            val at = _requests.value.indexOfFirst { it.id.equals(id, ignoreCase = true) }
            if (at < 0) return
            _requests.value = _requests.value.toMutableList().also { it[at] = it[at].copy(answer = answer) }
            save()
        }
    }

    fun delete(id: String) {
        synchronized(lock) {
            _requests.value = _requests.value.filter { it.id != id }
            if (id !in deletedSet) {
                deletedSet = deletedSet + id
                deleted = deleted + id
            }
            save()
        }
    }

    fun clearIgnored() {
        synchronized(lock) {
            for (request in _requests.value.filter { it.isIgnored }) {
                if (request.id !in deletedSet) {
                    deletedSet = deletedSet + request.id
                    deleted = deleted + request.id
                }
            }
            _requests.value = _requests.value.filter { !it.isIgnored }
            save()
        }
    }

    /**
     * Everything in the pot to the Chatting Address, 40 coins a transaction (audit 2026-12-05-2 L3): the link stops taking
     * requests. What's left is read again after, never assumed. Throws [GiftRequestException] signed out, or what the
     * network said.
     */
    suspend fun takeOut(): Unit = withContext(Dispatchers.Default) {
        val owner = load() ?: throw GiftRequestException(GiftRequestAsker.Failure.SIGNED_OUT)
        val pot = GiftRequestPot.fromOwnerAddress(owner) ?: throw GiftRequestException(GiftRequestAsker.Failure.SIGNED_OUT)
        val key = ownKey(owner) ?: throw GiftRequestException(GiftRequestAsker.Failure.SIGNED_OUT)
        val address = pot.address
        // One at a time, and never beside the re-split, which spends the same coins (audit 2026-12-07 L6): a second tap
        // joins nothing; a re-split going out is waited for, and its coins read again after it.
        if (!spendGate.beginTakeOut()) return@withContext
        _isTakingOut.value = true
        try {
            var waited = false
            val waitUntil = System.currentTimeMillis() + TAKE_OUT_WAIT_MS
            while (!spendGate.tryHoldForTakeOut()) {
                if (System.currentTimeMillis() >= waitUntil) throw GiftRequestException(GiftRequestAsker.Failure.BUSY)
                waited = true
                delay(250L)
            }
            if (waited) delay(2_000L)
            val spent = HashSet<String>()
            for (round in 0 until 5) {
                val coins = network.coins(listOf(address))
                    .filter { it.utxoEntry.covenantId.isNullOrEmpty() && coinName(it) !in spent }
                    .sortedByDescending { it.utxoEntry.amount }
                    .take(MAX_COINS)
                if (coins.isEmpty() || !isStill(owner)) break
                val transaction = pot.takeOut(coins, owner, key)
                addressActivityNotifier.get().markOwnTransaction(KaspaTransactionId.compute(transaction))
                // an answer the network already has counts as sent (in CovenantNetwork.submit)
                network.submit(transaction, escalateOrphan = false)
                coins.forEach { spent += coinName(it) }
            }
            if (!isStill(owner)) return@withContext
            synchronized(lock) { lastRefresh = null }
            delay(2_000L)
            refreshNow(force = true)
        } finally {
            spendGate.endTakeOut()
            _isTakingOut.value = false
        }
    }

    /**
     * A gift request's notification tapped (iOS bf7867f7 `didReceive`, audit 2026-12-07 L11): the asker (named, or from the
     * push's sealed note opened with this account's key), the pot read so their request is in its chat, then the chat to
     * open: theirs once it's there, else null (Chats).
     */
    suspend fun chatForPush(target: GiftRequestChatRoute.Target): String? = withContext(Dispatchers.Default) {
        val owner = load() ?: return@withContext null
        val asker = target.asker ?: run {
            val payload = target.payloadHex ?: return@run null
            val pot = target.pot ?: return@run null
            val key = ownKey(owner) ?: return@run null
            runCatching { GiftRequestNote.open(payload, key, pot) }.getOrNull()?.a?.lowercase()
        }
        try {
            refreshNow(force = true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Reading gift requests after their push was tapped: ${e.message}")
        }
        if (asker == null || !isStill(owner)) return@withContext null
        asker.takeIf { runCatching { chatRepository.get().getContact(it, owner) }.getOrNull() != null }
    }

    /** A send into the pot just went out: its balance again shortly (and its coins kept as up to five, iOS cbf88b2d). */
    fun addedToPot() {
        synchronized(lock) { lastRefresh = null }
        scope.launch {
            delay(3_000L)
            refreshNow(force = true)
        }
    }

    companion object {
        private const val TAG = "GiftRequests"
        private const val DAY_MS = 86_400_000L
        /** How often waiting requests are checked for a gift made elsewhere (iOS bcd0ca51: every 10 minutes at most). */
        private const val GIFT_SCAN_GAP_MS = 600_000L
        private const val DELETED_KEPT = 2_000

        /** What one transaction takes out of the pot (audit 2026-12-05-2 L3). */
        const val MAX_COINS = 40

        /** How long Take Out waits for a re-split going out before it says to try again (audit 2026-12-07 L6). */
        private const val TAKE_OUT_WAIT_MS = 30_000L

        /** Notifications of requests: the push's, and K's own. */
        const val THREAD_ID = "gift-requests"

        /** A bell row's target that opens Gift Requests (rows older builds filed; iOS cbf88b2d files none). */
        const val BELL_TARGET = "route:giftRequests"

        /** The ids of those rows, removed on every read (iOS cbf88b2d). */
        internal const val BELL_PREFIX = "giftask-"

        /** This account's pot once it has held Kaspa, as the push registration sends it (`gift_request_pots`); null for none
         *  or signed out. Changes as it's first saved and as accounts change. */
        val registeredPotFlow = MutableStateFlow<String?>(null)

        fun key(wallet: String): String = "kachat_gift_requests_v1_${wallet.lowercase()}"

        /** The pot, once it has held Kaspa: what the push registration sends. */
        fun potKey(wallet: String): String = "kachat_gift_request_pot_${wallet.lowercase()}"

        /** When [wallet]'s pot last split (epoch ms; iOS bf7867f7 `kachat_gift_request_pot_split_at_<owner>`, audit
         *  2026-12-07 M3). */
        fun splitAtKey(wallet: String): String = "kachat_gift_request_pot_split_at_${wallet.lowercase()}"

        /** The newest requests kept, the waiting ones first (iOS bf7867f7 `mostKept`, audit 2026-12-07 M5). */
        const val MOST_KEPT = 500

        /** How many of an asker's transactions "New Account" reads (iOS `maxTransactions: 20`). */
        internal const val FACTS_READ = 20

        /** At most [MOST_KEPT] of [requests], the waiting ones first, newest first (iOS bf7867f7 `save`). */
        internal fun kept(requests: List<Request>, most: Int = MOST_KEPT): List<Request> {
            if (requests.size <= most) return requests
            val (waiting, rest) = requests.partition { it.isWaiting }
            return (waiting + rest).take(most).sortedByDescending { it.at }
        }

        /** Where a read of the pot's history stops: 15 minutes (late blocks) before the newest request known or how far it
         *  was read before, whichever is later; 0 for the whole of it (iOS bf7867f7, audit 2026-12-07 L8). */
        internal fun readFrom(newestRequest: Long?, readThrough: Long?): Long {
            val from = listOfNotNull(newestRequest, readThrough).maxOrNull() ?: return 0L
            return if (from > 900_000L) from - 900_000L else 0L
        }

        fun giftedSompi(requests: List<Request>): Long = requests.fold(0L) { sum, request ->
            val answer = request.answer
            if (answer is Request.Answer.Gifted) ContractSpend.plus(sum, answer.sompi) else sum
        }

        /**
         * [found] added to [requests], oldest first so "Asked Before" marks the later ones; one from an address in
         * [blocked] goes straight to Ignored. Returns the list, newest first, and the ones that ring.
         */
        internal fun add(requests: List<Request>, found: List<Request>, blocked: Set<String>): Pair<List<Request>, List<Request>> {
            val list = requests.toMutableList()
            val ring = ArrayList<Request>()
            for (new in found.sortedBy { it.at }) {
                if (list.any { it.id == new.id }) continue
                val request = new.copy(askedBefore = list.any { it.at < new.at && (it.address == new.address || it.mark == new.mark) })
                if (request.address in blocked) {
                    list += request.copy(answer = Request.Answer.Ignored)
                    continue
                }
                list += request
                ring += request
            }
            return list.sortedByDescending { it.at } to ring
        }

        /**
         * The requests in a read of the pot's [history] not [known] or deleted ([gone]), each note opened with [open]; null
         * when the read failed part way ([history] null): nothing from it is added, and it isn't counted as read (iOS
         * 1e8a5e22, audit 2026-12-06 M5).
         */
        internal fun requestsIn(
            history: List<TransactionResponse>?,
            pot: String,
            owner: String,
            known: Set<String>,
            gone: Set<String>,
            open: (payloadHex: String) -> GiftRequestNote?,
        ): List<Request>? {
            history ?: return null
            val seen = HashSet(known)
            val found = ArrayList<Request>()
            for (tx in history) {
                if (tx.isAccepted == false || tx.transactionId in seen || tx.transactionId in gone) continue
                val input = tx.inputs.firstOrNull { it.previousOutpointAddress?.lowercase() == pot } ?: continue
                // REST may leave it out, whatever the type says
                @Suppress("USELESS_CAST")
                val script = (input.signatureScript as String?).orEmpty()
                if (GiftRequestPot.entry(script) != GiftRequestPot.Entry.ASK) continue
                val note = open(tx.payload.orEmpty()) ?: continue
                if (note.a == owner) continue
                val at = tx.blockTime ?: tx.acceptingBlockTime ?: System.currentTimeMillis()
                found += Request(id = tx.transactionId, address = note.a, message = note.m, mark = note.d, at = at)
                seen += tx.transactionId
            }
            return found
        }

        /** What its history says of who asked: [blockTimes] are their transactions' (null for one not in a block, or
         *  null when it couldn't be read). Settled once it says something (audit 2026-12-05-2 M6). New only when the read
         *  reached their oldest: not [hitCap] (iOS 65001a63, Desktop's audit 2026-12-07 M13). */
        internal fun withFacts(request: Request, username: String?, blockTimes: List<Long?>?, hitCap: Boolean = false): Request {
            val before = blockTimes.orEmpty().count { (it ?: Long.MAX_VALUE) < request.at }
            val isNew = when {
                before > 0 -> false
                blockTimes != null && !hitCap -> true
                else -> request.isNewAccount
            }
            return request.copy(username = username, isNewAccount = isNew, factsChecked = blockTimes != null || before > 0)
        }

        internal fun encode(saved: Saved): String = JsonObject().apply {
            add("requests", JsonArray().apply {
                saved.requests.forEach { r ->
                    add(JsonObject().apply {
                        addProperty("id", r.id)
                        addProperty("address", r.address)
                        addProperty("message", r.message)
                        addProperty("mark", r.mark)
                        addProperty("at", r.at)
                        add("answer", JsonObject().apply {
                            when (val answer = r.answer) {
                                Request.Answer.Waiting -> addProperty("kind", "waiting")
                                Request.Answer.Ignored -> addProperty("kind", "ignored")
                                is Request.Answer.Gifted -> {
                                    addProperty("kind", "gifted")
                                    addProperty("sompi", answer.sompi)
                                    if (answer.txId != null) addProperty("txId", answer.txId)
                                }
                            }
                        })
                        r.username?.let { addProperty("username", it) }
                        r.isNewAccount?.let { addProperty("isNewAccount", it) }
                        addProperty("askedBefore", r.askedBefore)
                        r.factsChecked?.let { addProperty("factsChecked", it) }
                    })
                }
            })
            add("deleted", JsonArray().apply { saved.deleted.forEach { add(it) } })
            saved.readThrough?.let { addProperty("readThrough", it) }
        }.toString()

        /** Nothing saved, or nothing readable: empty. */
        internal fun decode(text: String?): Saved {
            if (text.isNullOrEmpty()) return Saved()
            return runCatching {
                val json = JsonParser.parseString(text).asJsonObject
                fun JsonObject.text(name: String): String? = get(name)?.takeIf { it !is JsonNull && it.isJsonPrimitive }?.asString
                fun JsonObject.flag(name: String): Boolean? = get(name)?.takeIf { it !is JsonNull && it.isJsonPrimitive }?.asBoolean
                val requests = json.getAsJsonArray("requests")?.mapNotNull { element ->
                    runCatching {
                        val o = element.asJsonObject
                        val answer = o.getAsJsonObject("answer")
                        Request(
                            id = o.text("id")!!, address = o.text("address")!!, message = o.text("message")!!, mark = o.text("mark")!!,
                            at = o.get("at").asLong,
                            answer = when (answer?.text("kind")) {
                                "gifted" -> Request.Answer.Gifted(answer.get("sompi")?.asLong ?: 0L, answer.text("txId"))
                                "ignored" -> Request.Answer.Ignored
                                else -> Request.Answer.Waiting
                            },
                            username = o.text("username"),
                            isNewAccount = o.flag("isNewAccount"),
                            askedBefore = o.flag("askedBefore") ?: false,
                            factsChecked = o.flag("factsChecked"),
                        )
                    }.getOrNull()
                }.orEmpty()
                val readThrough = json.get("readThrough")?.takeIf { it !is JsonNull && it.isJsonPrimitive }?.let { runCatching { it.asLong }.getOrNull() }
                Saved(requests, json.getAsJsonArray("deleted")?.map { it.asString }.orEmpty(), readThrough)
            }.getOrDefault(Saved())
        }
    }
}

/**
 * One spend of a gift request pot's coins at a time (audit 2026-12-07 L6): the automatic re-split and Take Out spent the same
 * coins, and a double tap ran Take Out twice. [spending] is held by whichever spends; while Take Out is going, the re-split
 * doesn't start.
 */
internal class PotSpendGate(private val spending: AtomicBoolean = AtomicBoolean(false)) {
    private val takingOut = AtomicBoolean(false)

    val isTakingOut: Boolean get() = takingOut.get()

    /** The re-split may spend: no Take Out going, and nothing else spending. Ends with [endKeep]. */
    fun tryKeep(): Boolean {
        if (takingOut.get()) return false
        if (!spending.compareAndSet(false, true)) return false
        // a Take Out that began in between goes first
        if (takingOut.get()) {
            spending.set(false)
            return false
        }
        return true
    }

    fun endKeep() = spending.set(false)

    /** False while another Take Out is going (a second tap). Ends with [endTakeOut], whatever came after. */
    fun beginTakeOut(): Boolean = takingOut.compareAndSet(false, true)

    /** After [beginTakeOut]: Take Out may spend, once a re-split going out has finished. */
    fun tryHoldForTakeOut(): Boolean {
        if (!takingOut.get()) return false
        if (!spending.compareAndSet(false, true)) return false
        holding = true
        return true
    }

    @Volatile private var holding = false

    fun endTakeOut() {
        if (holding) {
            holding = false
            spending.set(false)
        }
        takingOut.set(false)
    }
}

/**
 * The pure part of reading Gifted from the chain (iOS bcd0ca51 `findGifts`): who to look at, what counts as a payment
 * from this account, and which request a payment answers.
 */
internal object GiftRequestGifts {
    const val MOST_PEOPLE = 10
    private const val DAY_MS = 86_400_000L

    data class Payment(val txId: String, val sompi: Long, val atMs: Long)

    /** The askers of requests still waiting and under 30 days old, newest list order kept, at most [MOST_PEOPLE]. */
    fun peopleToCheck(requests: List<GiftRequestManager.Request>, now: Long): List<String> {
        val people = ArrayList<String>()
        for (request in requests) {
            if (!request.isWaiting || now - request.at >= 30 * DAY_MS) continue
            val address = request.address.lowercase()
            if (address !in people) people += address
            if (people.size == MOST_PEOPLE) break
        }
        return people
    }

    /** [person]'s transactions that spend any of [mine] and pay them something, not already counted ([used]), oldest
     *  first. One not accepted, or with no block time, isn't one. */
    fun payments(history: List<com.kachat.app.services.TransactionResponse>, person: String, mine: Set<String>, used: Set<String>): List<Payment> =
        history.mapNotNull { tx ->
            val id = tx.transactionId.lowercase()
            if (tx.isAccepted == false || id in used) return@mapNotNull null
            if (tx.inputs.none { (it.previousOutpointAddress?.lowercase() ?: "") in mine }) return@mapNotNull null
            val sompi = tx.outputs.filter { it.scriptPublicKeyAddress?.lowercase() == person }
                .fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
            val at = tx.blockTime ?: return@mapNotNull null
            if (sompi <= 0L) null else Payment(id, sompi, at)
        }.sortedBy { it.atMs }

    /** A transaction id as the chain writes one: 64 hex digits (a provisional row's id is never one). */
    fun isTxId(txId: String): Boolean = txId.length == 64 && txId.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }

    /**
     * Payments to [person], oldest first: each answers the newest still-waiting request of theirs made before it, and a
     * transaction already answering one is never used again (iOS 25ffbd54 `answer(_:with:)`). The list, and whether
     * anything was marked.
     */
    fun answer(
        requests: List<GiftRequestManager.Request>,
        person: String,
        payments: List<Payment>,
    ): Pair<List<GiftRequestManager.Request>, Boolean> {
        val who = person.lowercase()
        val used = requests.mapNotNull { (it.answer as? GiftRequestManager.Request.Answer.Gifted)?.txId?.lowercase() }.toHashSet()
        var list = requests
        var marked = false
        for (payment in payments.sortedBy { it.atMs }) {
            if (!used.add(payment.txId.lowercase())) continue
            val at = requestAnswered(list, who, payment.atMs) ?: continue
            list = list.toMutableList().also {
                it[at] = it[at].copy(answer = GiftRequestManager.Request.Answer.Gifted(payment.sompi, payment.txId.lowercase()))
            }
            marked = true
        }
        return list to marked
    }

    /** The newest still-waiting request of [person]'s made before [paidAtMs]; null for none. */
    fun requestAnswered(requests: List<GiftRequestManager.Request>, person: String, paidAtMs: Long): Int? =
        requests.indices
            .filter { requests[it].isWaiting && requests[it].address.lowercase() == person && requests[it].at <= paidAtMs }
            .maxByOrNull { requests[it].at }
}
