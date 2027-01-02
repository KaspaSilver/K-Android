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
import com.kachat.app.util.newestBlockTime
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.async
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
    /** Whether this account's quantum-safe key is on chain: only then does its link turn to version 2 (iOS 5.6). */
    private val quantumSafeKeys: dagger.Lazy<com.kachat.app.services.quantumsafe.QuantumSafeKeyService>,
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
        /** Answered requests trimmed past [MOST_KEPT]: id (lowercase) -> sompi gifted, 0 for ignored. Their chat rows still
         *  say how they were answered, never come back as waiting (iOS 7612c310, audit 2026-12-08-6 L27). */
        val droppedAnswers: Map<String, Long> = emptyMap(),
        /** The sealed notes read so far ([GiftRequestSeals]), oldest first; null until the pot's history was read for the ones
         *  from before this was kept (iOS 02665da9, audit 2027-01-01). */
        val seals: List<String>? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val prefs by lazy { CovenantStore.prefs(context) }

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()

    private val _requests = MutableStateFlow<List<Request>>(emptyList())
    val requests: StateFlow<List<Request>> = _requests.asStateFlow()

    private val _droppedAnswers = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** How requests trimmed from the record were answered: id (lowercase) -> sompi gifted, 0 for ignored (iOS 7612c310
     *  `droppedAnswer`, audit 2026-12-08-6 L27). */
    val droppedAnswers: StateFlow<Map<String, Long>> = _droppedAnswers.asStateFlow()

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

    /** The sealed notes read so far ([GiftRequestSeals]). Anyone can send a request on the chain again: each asker seals theirs
     *  afresh, so the same one a second time isn't them asking (iOS 02665da9, audit 2027-01-01). Guarded by [lock]. */
    private var seals: List<String> = emptyList()
    private var sealsOwed = true

    /** The account a refresh is running for (audit 2026-12-05-2 L25: another account's doesn't hold this one's back). */
    private var refreshingFor: String? = null
    private val isMerging = AtomicBoolean(false)

    /** One spend of the pot's coins at a time: the re-split ([keepCoins]) and Take Out (audit 2026-12-07 L6). */
    private val spendGate = PotSpendGate(isMerging)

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
            // read by an earlier build from a transaction not in a block yet, and dated 1970: dated now, so it's shown (iOS
            // 7d3fc478, audit 2026-12-07-3 L2: never read again, and the 30-day filter skipped it)
            _requests.value = redatedEpochRequests(saved.requests, System.currentTimeMillis())
            deleted = saved.deleted
            deletedSet = saved.deleted.toHashSet()
            readThrough = saved.readThrough
            _droppedAnswers.value = saved.droppedAnswers
            seals = saved.seals.orEmpty()
            sealsOwed = saved.seals == null
            if (_requests.value != saved.requests) save()
            registeredPotFlow.value = prefs.getString(potKey(now), null)
            return now
        }
    }

    /** Pot transactions this account's key didn't open, the newest 2,000 (iOS 1c54aa68, audit 2026-12-10-2 L11). Guarded by
     *  [lock]; insertion order is age. */
    private var unopenableOwner: String? = null
    private val unopenable = LinkedHashSet<String>()

    // After everything it sets: properties are made in the order they stand.
    init {
        // Log Out, a switch and Delete Account: nothing of the account left stays in memory (iOS `reset` on Log Out)
        scope.launch { walletManager.signedInAddressFlow.collect { load() } }
    }

    /** Called with the lock held. */
    private fun noteUnopenable(id: String) {
        if (!unopenable.add(id)) return
        if (unopenable.size > 2_000) unopenable.remove(unopenable.first())
    }

    /** Called with the lock held. */
    private fun clear() {
        unopenableOwner = null
        unopenable.clear()
        _requests.value = emptyList()
        _droppedAnswers.value = emptyMap()
        deleted = emptyList()
        deletedSet = emptySet()
        seals = emptyList()
        sealsOwed = true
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
        val all = _requests.value
        val kept = kept(all)
        if (kept != all) {
            // how the trimmed ones were answered stays (iOS 7612c310, audit 2026-12-08-6 L27)
            _droppedAnswers.value = droppedAfterTrim(all, kept, _droppedAnswers.value)
            _requests.value = kept
        }
        val keptSeals = if (sealsOwed) null else seals.takeLast(GiftRequestSeals.KEPT)
        prefs.edit().putString(key(owner), encode(Saved(kept, deleted.takeLast(DELETED_KEPT), readThrough, _droppedAnswers.value, keptSeals))).apply()
        if (keptSeals != null) runCatching { GiftRequestSeals.share(context, keptSeals) }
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

    /** The pot this account's link takes requests in now: version 2 once its quantum-safe key is on chain, else version 1
     *  (iOS 5.6 `pot`). */
    val pot: GiftRequestPot? get() = signedIn()?.let { potOf(it) }

    private fun potOf(owner: String): GiftRequestPot? {
        val version = if (com.kachat.app.services.quantumsafe.QuantumSafe.sends && owner.lowercase() in quantumSafeConfirmed) 2 else 1
        return GiftRequestPot.fromOwnerAddress(owner, version)
    }

    /**
     * Accounts whose own quantum-safe key a read found on chain: only then does their link turn to version 2 and the old
     * pot's Kaspa move over, so nobody asking meets an empty pot while the record is still on its way to the indexer.
     */
    private val quantumSafeConfirmed = java.util.Collections.synchronizedSet(HashSet<String>())
    private val quantumSafeConfirmTried = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Whether this account's own key record is on chain, read once a run after it was published (iOS `confirmQuantumSafe`). */
    private suspend fun confirmQuantumSafe(owner: String) {
        val account = owner.lowercase()
        if (!com.kachat.app.services.quantumsafe.QuantumSafe.sends || account in quantumSafeConfirmed) return
        val service = quantumSafeKeys.get()
        if (!service.isPublished(account)) return
        val keys = com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager)?.takeIf { it.account == account } ?: return
        // read fresh (the publish's own read may have left a "no key" behind), at most every five minutes until it's there
        val now = System.currentTimeMillis()
        quantumSafeConfirmTried[account]?.let { if (now - it < 300_000L) return }
        quantumSafeConfirmTried[account] = now
        val record = (service.lookup(account, refresh = true) as? com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Key)?.record ?: return
        // the key these words make, never someone's forgery
        if (runCatching { com.kachat.app.services.quantumsafe.QuantumSafeKEM.publicKey(keys.kemSeed(record.kid)) }.getOrNull()
                ?.contentEquals(record.kemPublicKey) == true) quantumSafeConfirmed.add(account)
    }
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
        val theirs = _requests.value.filter { it.address.equals(address, ignoreCase = true) && it.id.lowercase() in rows }
        // none of them ignored: an Ignored request leaves the exemption (iOS 7d3fc478 `isIgnoredRequest`, audit 2026-12-07-2
        // L10)
        return theirs.isNotEmpty() && theirs.none { it.isIgnored }
    }

    /**
     * [address]'s chat holds a request of theirs nobody gifted or ignored yet: shown whatever Who Can Message says, whatever
     * else they wrote; their other messages stay as quiet as any stranger's (iOS 7d3fc478 `holdsWaitingRequest`, audit
     * 2026-12-07-4 M2: the asker writing "did you get it?" hid the request for good).
     */
    fun hasWaitingRequestFrom(address: String): Boolean {
        val rows = runCatching { giftRequestChat.get().ids.value }.getOrDefault(emptySet())
        if (rows.isEmpty()) return false
        val notes = runCatching { giftRequestChat.get().notes.value }.getOrDefault(emptyMap())
        return _requests.value.any {
            it.isWaiting && it.address.equals(address, ignoreCase = true) && it.id.lowercase().let { id -> id in rows && id !in notes }
        }
    }

    /** This account's pot for the push service (`gift_request_pots`), if it ever held Kaspa. */
    fun registeredPot(): String? {
        val owner = signedIn() ?: return null
        return prefs.getString(potKey(owner), null)
    }

    /** This account's pots for the push service, once one was ever used: both versions, since requests can still come to
     *  version 1 from K before 5.6, K Desktop and older K Android (iOS 5.6 `registeredPots`). */
    fun registeredPots(): List<String> {
        val owner = signedIn() ?: return emptyList()
        if (prefs.getString(potKey(owner), null) == null) return emptyList()
        return listOf(1, 2).mapNotNull { GiftRequestPot.fromOwnerAddress(owner, it)?.address }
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
    /** [scansGifts]: a forced read also looks for gifts at once; the Referral Link screen's beat reads the pot without it, so
     *  the 10-minute rule for people's histories holds (iOS 7d3fc478, audit 2026-12-08-3 L20). */
    /** [lookingBack]: how long before where it was read to (ms) it reads again. A request listed late, dated before that, was
     *  never asked for (iOS e0b9b90f, audit 2027-01-02). */
    suspend fun refresh(force: Boolean = false, scansGifts: Boolean = true, lookingBack: Long = LATE_BLOCKS_MS): Unit =
        withContext(Dispatchers.Default) { refreshNow(force, scansGifts, lookingBack) }

    private suspend fun refreshNow(force: Boolean, scansGifts: Boolean = true, lookingBack: Long = LATE_BLOCKS_MS) {
        val owner = load() ?: return
        confirmQuantumSafe(owner)
        if (!isStill(owner)) return
        val pot = potOf(owner) ?: return
        val address = pot.address
        // a forced read (a push tapped) waits for one already running, then reads, never dropped: the asker's chat it opens
        // needs what's new (iOS 7d3fc478, audit 2026-12-08-5 L23). Up to 20 s.
        if (force) {
            var waits = 0
            while (waits < 80 && synchronized(lock) { refreshingFor == owner }) {
                delay(250L)
                waits++
            }
        }
        synchronized(lock) {
            if (account != owner || refreshingFor == owner) return
            val last = lastRefresh
            if (!force && last != null && System.currentTimeMillis() - last < 30_000L) return
            refreshingFor = owner
            _isRefreshing.value = true
        }
        try {
            readPot(owner, pot, address)
            // both pots' histories: a request to either is one (version 1's from K before 5.6, K Desktop, older K Android)
            readRequests(owner, address, force && scansGifts, otherAddress = pot.other.address, lookingBack = lookingBack)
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
        val otherAddress = pot.other.address
        // both pots: the one the link uses now and the other (version 1's Kaspa moves to version 2, [moveOver])
        val read = try {
            network.coinsSourced(listOf(address, otherAddress))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        // the REST API alone is no read of the pot: nothing it says is stored, an empty answer included, which the coins
        // alone can't tell (iOS 7d3fc478, audit 2026-12-08-4 L7, L13)
        if (read.fromRest) return
        val coins = read.coins.filter { it.address.equals(address, ignoreCase = true) }
        val otherCoins = read.coins.filter { it.address.equals(otherAddress, ignoreCase = true) }
        val ordinary = coins.filter { it.utxoEntry.covenantId.isNullOrEmpty() }
        val otherOrdinary = otherCoins.filter { it.utxoEntry.covenantId.isNullOrEmpty() }
        val held = ContractSpend.total(ordinary + otherOrdinary)
        val firstSaved = ifStill(owner) {
            _potSompi.value = held
            // the REST API alone can't say: the last answer stands (iOS 7d3fc478, audit 2026-12-07-4 L2)
            if (coins.isEmpty() || !coins.all { it.utxoEntry.fromRest }) _isTaking.value = coins.any { pot.takesRequests(it) }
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
        // the old pot's Kaspa, once the link is version 2's (iOS 5.6, owner 2026-12-19): moved over whole, with the owner's key
        val otherWorth = otherOrdinary.filter { it.utxoEntry.amount >= 1_000_000L }
        if (pot.version == 2 && otherWorth.isNotEmpty() && otherCoins.none { it.utxoEntry.fromRest }) {
            moveOver(otherWorth, pot.other, address, owner)
        }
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
        // read from the REST API alone: nothing is spent on it (iOS 7d3fc478, audit 2026-12-07-4 L2)
        if (daa != null && isStill(owner) && coins.none { it.utxoEntry.fromRest }) keepCoins(worth, daa, owner, pot)
    }

    private suspend fun readRequests(
        owner: String, address: String, force: Boolean = false, otherAddress: String? = null, lookingBack: Long = LATE_BLOCKS_MS,
    ) {
        // only what's newer than the newest request known (with room for late blocks), after the first read (audit
        // 2026-12-05-2 M6: never the whole history again each time)
        // and from how far it was read before, so a pot with no request stored isn't read whole each time (iOS bf7867f7,
        // audit 2026-12-07 L8)
        val stop = readFrom(_requests.value.maxOfOrNull { it.at }, synchronized(lock) { readThrough }, lookingBack)
        // null: a page couldn't be read (iOS `history.complete` false)
        // up to 5,000 back: a spammed pot takes about 720 asks a day, so a week away reads in full (iOS 7d3fc478, audit
        // 2026-12-08-3 M10: 1,000 lost every request older than the newest thousand); a read that stops there is logged
        // the first time, all of it: the notes of requests from before copies were told apart are only noted (iOS 02665da9,
        // audit 2027-01-01)
        val isFirst = synchronized(lock) { sealsOwed }
        val since = if (isFirst) 0L else stop
        val current = network.history(address, HISTORY_READ, stopAtBlockTime = since)
        val older = otherAddress?.let { network.history(it, HISTORY_READ, stopAtBlockTime = since) } ?: emptyList()
        // a request to either pot is one; a part that couldn't be read leaves the whole read unread
        val history = if (current == null || (otherAddress != null && older == null)) null else current + older.orEmpty()
        if ((history?.size ?: 0) >= HISTORY_READ) {
            android.util.Log.w("GiftRequests", "pot history read stopped at $HISTORY_READ transactions; older requests unread")
        }
        if (!isStill(owner)) return
        val key = ownKey(owner) ?: return
        // a read that failed part way adds nothing and isn't counted: a request in the part it missed would be older than
        // the newest one added, and never read again (iOS 1e8a5e22, audit 2026-12-06 M5)
        if (history != null) {
            ifStill(owner) {
                lastRefresh = System.currentTimeMillis()
                val latest = history.mapNotNull { it.blockTime }.newestBlockTime()
                if (latest != null && latest > (readThrough ?: 0L)) readThrough = latest
                Unit
            }
        }
        val known = _requests.value.mapTo(HashSet()) { it.id }
        // what didn't open before (spam, another network) isn't opened again (iOS 1c54aa68, audit 2026-12-10-2 L11)
        val gone = synchronized(lock) {
            if (unopenableOwner != owner) {
                unopenableOwner = owner
                unopenable.clear()
            }
            deletedSet + unopenable
        }
        // a version 2 note is a box to the owner's quantum-safe key
        val quantumSafe = com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager)
            ?.takeIf { it.account == owner.lowercase() }
            ?.let { com.kachat.app.services.quantumsafe.QuantumSafeReader.Context(it.account, it, key, null) }
        val held = ifStill(owner) {
            if (history != null && sealsOwed) {
                seals = seals + olderSeals(history, known + deletedSet, stop, seals)
                sealsOwed = false
            }
            seals
        } ?: return
        val newSeals = ArrayList<String>()
        val found = requestsIn(
            history, setOfNotNull(address.lowercase(), otherAddress?.lowercase()), owner, known, gone,
            open = { payload, potAddress -> GiftRequestNote.open(payload, key, potAddress, quantumSafe) },
            onUnopenable = { id -> synchronized(lock) { if (unopenableOwner == owner) noteUnopenable(id) } },
            from = if (isFirst) stop else 0L,
            sealsRead = held.mapTo(HashSet()) { GiftRequestSeals.endOf(it) },
            onSeal = { newSeals += it },
        ).orEmpty()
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
                seals = seals + newSeals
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
        // a request in a chat that was deleted or blocked is set aside, and its history isn't read for a gift again (iOS
        // 7d3fc478, audit 2026-12-07-2 L8)
        val setAside = HashSet<String>()
        for (asker in _requests.value.filter { it.isWaiting }.mapTo(LinkedHashSet()) { it.address.lowercase() }) {
            // only when it's known: a read that failed sets nothing aside
            if (deletedOrBlocked(asker) == true) setAside += asker
        }
        if (setAside.isNotEmpty()) {
            ifStill(owner) {
                _requests.value = _requests.value.map { if (it.isWaiting && it.address.lowercase() in setAside) it.copy(answer = Request.Answer.Ignored) else it }
                save()
            } ?: return
        }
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
            // never a Posts tip, which pays them too: read to know only when they have a request waiting (the cheap test
            // first), for this account, and asked again when it couldn't be read (iOS 7d3fc478, audits 2026-12-07-3 L5,
            // 2026-12-07-4 L6)
            if (synchronized(lock) { _requests.value.none { it.isWaiting && it.address.lowercase() == who } }) return@launch
            if (!isNotTip(owner, txId)) return@launch
            val marked = ifStill(owner) {
                if (_requests.value.none { it.isWaiting && it.address.lowercase() == who }) return@ifStill false
                val (list, marked) = GiftRequestGifts.answer(_requests.value, who, listOf(GiftRequestGifts.Payment(txId.lowercase(), sompi, atMs)))
                if (marked) {
                    _requests.value = list
                    save()
                }
                marked
            } ?: return@launch
            // never a chat deleted or blocked, which accepting would bring back (iOS 7d3fc478, audit 2026-12-07-2 L8)
            if (marked && isStill(owner) && mayAccept(who)) runCatching { chatRepository.get().acceptChat(who) }
        }
    }

    /** [txId] is known not to be a Posts tip, asked up to four times 20 s apart while it can't be read; false for a tip, a
     *  switch, or no answer (iOS 7d3fc478 `tipAnswer`, audits 2026-12-07-3 L5, 2026-12-07-4 L6). */
    private suspend fun isNotTip(owner: String, txId: String): Boolean {
        for (attempt in 0 until 4) {
            if (attempt > 0) delay(20_000L)
            if (!isStill(owner)) return false
            val answer = com.kachat.app.services.KaPostTipLedger.tipAnswer(context, txId)
            if (!isStill(owner)) return false
            when (answer) {
                is com.kachat.app.services.KaPostTipLedger.TipAnswer.Tip -> return false
                com.kachat.app.services.KaPostTipLedger.TipAnswer.NotTip -> return true
                com.kachat.app.services.KaPostTipLedger.TipAnswer.Unknown -> Unit
            }
        }
        return false
    }

    /** Neither blocked nor deleted: accepting lifts both (iOS 7d3fc478 `mayAccept`, audit 2026-12-07-2 L8). False when it
     *  can't be told. */
    private suspend fun mayAccept(person: String): Boolean = deletedOrBlocked(person) == false

    /** [person]'s chat was deleted or blocked; null when that couldn't be read. */
    private suspend fun deletedOrBlocked(person: String): Boolean? = try {
        val chats = chatRepository.get()
        chats.isChatBlocked(person) || chats.hasDeletionTombstone(person)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Where the next gift scan starts among askers with no username ([findGifts]; iOS 7d3fc478 `giftScanTurn`). */
    @Volatile private var giftScanTurn = 0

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
        // askers with a username first, then the rest in turn (iOS 7d3fc478, audit 2026-12-07-2 L9)
        val people = GiftRequestGifts.peopleToCheck(known, now, giftScanTurn)
        giftScanTurn += GiftRequestGifts.MOST_PEOPLE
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
        // gifted: their chat leaves Message & Gift Requests, as a gift from this device does; never one deleted or blocked,
        // which accepting would bring back (iOS 7d3fc478, audit 2026-12-07-2 L8)
        for (person in gifted) {
            if (!isStill(owner)) return
            if (mayAccept(person)) runCatching { chatRepository.get().acceptChat(person) }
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
        val plan = GiftRequestPot.keepPlan(coins, daa, splitRecently = GiftRequestPot.splitRecently(splitAt, System.currentTimeMillis()),
            maxFee = pot.maxFee)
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

    /**
     * Version 1's Kaspa into version 2 (iOS 5.6 `moveOver`, owner 2026-12-19): taken out whole with the owner's key, to the
     * new pot, where [keepCoins] splits it. Never beside a rebuild or Take Out; a try that fails is tried again on the next read.
     */
    private suspend fun moveOver(coins: List<UtxoEntry>, old: GiftRequestPot, to: String, owner: String) {
        if (isMerging.get() || spendGate.isTakingOut || coins.any { it.utxoEntry.fromRest }) return
        val key = ownKey(owner) ?: return
        if (!spendGate.tryKeep()) return
        try {
            val transaction = runCatching { old.takeOut(coins.take(MAX_COINS), to, key) }.getOrNull() ?: return
            if (!isStill(owner)) return
            val id = KaspaTransactionId.compute(transaction)
            addressActivityNotifier.get().markOwnTransaction(id)
            try {
                network.submit(transaction, escalateOrphan = false)
                Log.i(TAG, "the old pot's Kaspa moved to the quantum-safe one: ${id.take(12)}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "The old pot's Kaspa wasn't moved yet: ${e.message}")
            }
        } finally {
            spendGate.endKeep()
        }
    }

    /** Who asked: a username confirmed on chain, and whether the address had anything before asking. Once per request. */
    private suspend fun lookUpFacts(owner: String) {
        var changed = false
        // at most 10 a pass, the newest first: under spam every refresh walked them all, holding the next one back (iOS
        // 7d3fc478, audit 2026-12-08-5 L24)
        // one whose read came back incomplete waits half an hour before its next (iOS 953af3a1, audit 2026-12-21 L-Gifts)
        for (request in factsToCheck(_requests.value) { mayReadHistory("facts:" + it.id) }) {
            historyReadAt["facts:" + request.id] = System.currentTimeMillis()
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

    /** When each request's history was last read for its facts or its gift's amount (in memory): at most every half hour,
     *  not on every pot read (iOS 953af3a1, audit 2026-12-21 L-Gifts). */
    private val historyReadAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun mayReadHistory(key: String): Boolean =
        historyReadAt[key]?.let { System.currentTimeMillis() - it > 30 * 60_000L } ?: true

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
            if (!mayReadHistory("gift:" + request.id)) continue
            historyReadAt["gift:" + request.id] = System.currentTimeMillis()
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

    /** Raise the Fee replaced a gift's payment ([com.kachat.app.services.SlowSends] `follow`): the request it answered
     *  names the try that counts, at its amount (iOS 953af3a1 `sendReplaced`, audit 2026-12-21 L-Gifts). */
    fun sendReplaced(owner: String, old: String, new: String, sompi: Long) {
        synchronized(lock) {
            if (load()?.equals(owner, ignoreCase = true) != true) return
            var changed = false
            _requests.value = _requests.value.map { request ->
                val gifted = request.answer as? Request.Answer.Gifted
                if (gifted?.txId?.equals(old, ignoreCase = true) == true) {
                    changed = true
                    request.copy(answer = Request.Answer.Gifted(sompi, new.lowercase()))
                } else request
            }
            if (changed) save()
        }
    }

    /** A gift's payment the network dropped ([com.kachat.app.services.SlowSends] `dropped`): the request it answered waits
     *  again (iOS 953af3a1 `sendDropped`, audit 2026-12-21 review). */
    fun sendDropped(owner: String, txIds: List<String>) {
        val dropped = txIds.map { it.lowercase() }.toSet()
        synchronized(lock) {
            if (load()?.equals(owner, ignoreCase = true) != true) return
            var changed = false
            _requests.value = _requests.value.map { request ->
                val gifted = request.answer as? Request.Answer.Gifted
                val paidBy = gifted?.txId?.lowercase()
                if (paidBy != null && paidBy in dropped) {
                    changed = true
                    request.copy(answer = Request.Answer.Waiting)
                } else request
            }
            if (changed) save()
        }
    }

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
        val current = potOf(owner) ?: throw GiftRequestException(GiftRequestAsker.Failure.SIGNED_OUT)
        val key = ownKey(owner) ?: throw GiftRequestException(GiftRequestAsker.Failure.SIGNED_OUT)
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
            // both pots: what's left in version 1 comes out too (iOS 5.6)
            for (pot in listOf(current, current.other)) {
            val address = pot.address
            for (round in 0 until 5) {
                // told by the read itself, an empty REST answer included (iOS 7d3fc478 `getUtxosByAddressesSourced`, audit
                // 2026-12-08-4 L13)
                val sourced = network.coinsSourced(listOf(address))
                // no node answered: said so, never a Take Out that moved nothing and reported success; once something
                // went, a REST-only read just ends it, never a failure for what succeeded (iOS 7d3fc478, audit 2026-12-07-4
                // L2, 2026-12-08-4 L8)
                if (sourced.fromRest) {
                    if (spent.isEmpty()) throw java.io.IOException(com.kachat.app.services.NO_NODE_ANSWERED)
                    break
                }
                val read = sourced.coins.filter { it.address.equals(address, ignoreCase = true) }
                val coins = read
                    .filter { it.utxoEntry.isPlainSpendable && coinName(it) !in spent }
                    .sortedByDescending { it.utxoEntry.amount }
                    .take(MAX_COINS)
                if (coins.isEmpty() || !isStill(owner)) break
                val transaction = pot.takeOut(coins, owner, key)
                addressActivityNotifier.get().markOwnTransaction(KaspaTransactionId.compute(transaction))
                // an answer the network already has counts as sent (in CovenantNetwork.submit). Take Out: Kaspa leaves the
                // pot, so an unknown outcome remembers its coins; never an orphan (iOS 1c54aa68, audit 2026-12-10-2 L7)
                network.submit(transaction, escalateOrphan = false, marksUnknownOutcome = true)
                coins.forEach { spent += coinName(it) }
            }
            }
            if (!isStill(owner)) return@withContext
            // what went is gone from it: unknown until a node reads it again, never the figure from before (iOS 7d3fc478,
            // audit 2026-12-08-5 L21)
            if (spent.isNotEmpty()) {
                ifStill(owner) {
                    _potSompi.value = null
                    _isTaking.value = false
                }
            }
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
    /** Requests pushes named that aren't read yet, and who waits for each: one shared loop reads the pot for all of them,
     *  never one per request (iOS 1c54aa68, audit 2026-12-10-6 B7). Guarded by [lock]. */
    private val followPending = LinkedHashSet<String>()
    private val followWaiters = HashMap<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()
    private var followLoop: kotlinx.coroutines.Job? = null
    private var followStep = 0
    /** When each pushed request joined the reads. */
    private val followAdded = HashMap<String, Long>()
    private var followAccount: String? = null

    /** Whether the request [txId] is read (listed, or deleted here; iOS deca63f2 `knows`). */
    fun knows(txId: String): Boolean {
        val id = txId.lowercase()
        if (synchronized(lock) { id in deletedSet }) return true
        return _requests.value.any { it.id.equals(id, ignoreCase = true) }
    }

    /**
     * A request a `gift_request` push named, read until the pot's history has it (iOS deca63f2 `follow`, owner 2026-12-09:
     * the push came, tapping it did nothing, and the request showed only after K was restarted). The push comes once the
     * request is accepted, and the Kaspa REST API often lists it seconds later, so a single read right then found nothing
     * and the next one was two minutes off. Reads again after 3, 5, 8, 15, 30, 60 and 120 seconds, stopping once it's in. A
     * push while the reads run joins them (iOS 75f61141, audit 2026-12-20).
     */
    suspend fun follow(txId: String?): Boolean {
        val id = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: run {
            refresh(force = true, scansGifts = false)
            return false
        }
        if (knows(id)) return true
        val waiter = synchronized(lock) {
            val account = signedIn()
            if (followAccount != account) {
                finishAllFollows(false)
                followAccount = account
                followStep = 0
            }
            // a push while the reads run joins them, never starting them over (iOS 75f61141, audit 2026-12-20: a push every two
            // minutes kept them reading every few seconds); it's read for the whole schedule's length from when it came
            if (followPending.add(id)) followAdded[id] = System.currentTimeMillis()
            if (followLoop?.isActive != true) followStep = 0
            val waiter = followWaiters.getOrPut(id) { kotlinx.coroutines.CompletableDeferred() }
            if (followLoop?.isActive != true) followLoop = scope.launch { runFollowLoop() }
            waiter
        }
        return waiter.await()
    }

    private suspend fun runFollowLoop() {
        val self = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        // every way out lets go of the loop under the lock, so a follow arriving then starts a new one
        fun end(finishing: Boolean) {
            if (finishing) finishAllFollows(false)
            if (followLoop === self) followLoop = null
        }
        try {
            while (true) {
                val step = synchronized(lock) {
                    if (followPending.isEmpty()) {
                        end(finishing = false)
                        return
                    }
                    followStep
                }
                if (step >= FOLLOW_WAITS_S.size) {
                    // the ones that came late get their last reads at the schedule's slowest pace
                    val goesOn = synchronized(lock) {
                        val given = givenUpFollows(followPending, followAdded, System.currentTimeMillis())
                        if (given.isNotEmpty()) {
                            Log.i(TAG, "${given.size} pushed requests were never found in the pot's history")
                            for (id in given) finishFollow(id, false)
                        }
                        followStep = FOLLOW_WAITS_S.size - 1
                        if (followPending.isEmpty()) end(finishing = false)
                        followPending.isNotEmpty()
                    }
                    if (!goesOn) return
                    continue
                }
                val wait = FOLLOW_WAITS_S[step]
                if (wait > 0) delay(wait * 1_000L)
                if (signedIn() != synchronized(lock) { followAccount }) {
                    synchronized(lock) { end(finishing = true) }
                    return
                }
                try {
                    refreshNow(force = true, scansGifts = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Reading a pushed gift request: ${e.message}")
                }
                synchronized(lock) {
                    for (id in followPending.toList()) if (knows(id)) finishFollow(id, true)
                    followStep = step + 1
                }
            }
        } finally {
            synchronized(lock) { if (followLoop === self) followLoop = null }
        }
    }

    /** Called with [lock] held. */
    private fun finishFollow(id: String, found: Boolean) {
        followPending.remove(id)
        followAdded.remove(id)
        followWaiters.remove(id)?.complete(found)
    }

    /** Called with [lock] held. */
    private fun finishAllFollows(found: Boolean) {
        for (id in followPending.toList() + followWaiters.keys.toList()) finishFollow(id, found)
    }

    /** A tapped request's notification: waits for [follow] to find it, at most [upToMs], so its chat can open. The reads go
     *  on past that (iOS deca63f2 `waitForRequest`). */
    suspend fun waitForRequest(txId: String?, upToMs: Long) {
        val id = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: run {
            refreshNow(force = true, scansGifts = false)
            return
        }
        scope.launch { follow(id) }
        val deadline = System.currentTimeMillis() + upToMs
        while (!knows(id) && System.currentTimeMillis() < deadline) delay(500L)
    }

    suspend fun chatForPush(target: GiftRequestChatRoute.Target): String? = withContext(Dispatchers.Default) {
        val owner = load() ?: return@withContext null
        val asker = target.asker ?: run {
            val payload = target.payloadHex ?: return@run null
            val pot = target.pot ?: return@run null
            val key = ownKey(owner) ?: return@run null
            // a version 2 pot's note is a box to this account's quantum-safe key
            val quantumSafe = com.kachat.app.services.quantumsafe.QuantumSafeAccount.readerContext(walletManager, key, null)
            runCatching { GiftRequestNote.open(payload, key, pot, quantumSafe) }.getOrNull()?.a?.lowercase()
        }
        try {
            // the pot now, and again until the REST API lists the request (it often does seconds after the push), up to 25
            // seconds here; people's histories keep their 10-minute rule (iOS deca63f2, audit 2026-12-08-4 L10)
            waitForRequest(target.txId, upToMs = 25_000L)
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
        /** When a pushed request's pot is read again, in seconds from the push, until it's in (iOS deca63f2 `follow`). */
        val FOLLOW_WAITS_S: List<Long> = listOf(0, 3, 5, 8, 15, 30, 60, 120)

        /** The ones of [pending] read for the whole schedule's length since they were [added]: given up on (iOS 75f61141). */
        internal fun givenUpFollows(pending: Collection<String>, added: Map<String, Long>, now: Long): List<String> {
            val whole = FOLLOW_WAITS_S.sum() * 1_000L
            return pending.filter { now - (added[it] ?: 0L) >= whole }
        }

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

        /** How far back a read of the pot's history goes: a week at the spam maximum (iOS 7d3fc478, audit 2026-12-08-3 M10). */
        internal const val HISTORY_READ = 5_000

        /** How many of an asker's transactions "New Account" reads (iOS `maxTransactions: 20`). */
        internal const val FACTS_READ = 20

        /** How many waiting requests' facts one refresh looks up (iOS 7d3fc478, audit 2026-12-08-5 L24). */
        internal const val FACTS_PER_PASS = 10

        /** The waiting requests whose facts aren't known yet, the newest first, at most [FACTS_PER_PASS] (iOS 7d3fc478
         *  `lookUpFacts`, audit 2026-12-08-5 L24: under spam every refresh walked them all). */
        internal fun factsToCheck(requests: List<Request>, mayRead: (Request) -> Boolean = { true }): List<Request> =
            requests.filter { it.isWaiting && it.factsChecked != true && mayRead(it) }.sortedByDescending { it.at }.take(FACTS_PER_PASS)

        /** At most [MOST_KEPT] of [requests], the waiting ones first, newest first (iOS bf7867f7 `save`). */
        internal fun kept(requests: List<Request>, most: Int = MOST_KEPT): List<Request> {
            if (requests.size <= most) return requests
            val (waiting, rest) = requests.partition { it.isWaiting }
            return (waiting + rest).take(most).sortedByDescending { it.at }
        }

        /** How many trimmed requests' answers are kept (iOS 7612c310: 2,000). */
        internal const val DROPPED_KEPT = 2_000

        /** [dropped] with the answer of each request of [all] not in [kept] (sompi gifted, at least 1; 0 for ignored; a
         *  waiting one isn't recorded), at most [most], the oldest recorded first to go (iOS 7612c310, audit 2026-12-08-6
         *  L27). */
        internal fun droppedAfterTrim(
            all: List<Request>, kept: List<Request>, dropped: Map<String, Long>, most: Int = DROPPED_KEPT,
        ): Map<String, Long> {
            val keptIds = kept.mapTo(HashSet()) { it.id }
            val next = LinkedHashMap(dropped)
            for (request in all) {
                if (request.id in keptIds) continue
                when (val answer = request.answer) {
                    is Request.Answer.Gifted -> next[request.id.lowercase()] = maxOf(answer.sompi, 1L)
                    Request.Answer.Ignored -> next[request.id.lowercase()] = 0L
                    Request.Answer.Waiting -> Unit
                }
            }
            if (next.size <= most) return next
            return next.entries.toList().takeLast(most).associateTo(LinkedHashMap<String, Long>()) { it.key to it.value }
        }

        /** [requests] with any dated before K existed (the REST API's 0 for a transaction not in a block yet, read by an earlier
         *  build) dated [nowMs] (iOS 7d3fc478, audit 2026-12-07-3 L2); the same list when there's none. */
        internal fun redatedEpochRequests(requests: List<Request>, nowMs: Long): List<Request> =
            if (requests.none { it.at <= GiftRequestChat.EPOCH_FLOOR_MS }) requests
            else requests.map { if (it.at <= GiftRequestChat.EPOCH_FLOOR_MS) it.copy(at = nowMs) else it }

        /** Where a read of the pot's history stops: 15 minutes (late blocks) before how far it was read before, else the
         *  newest request known; 0 for the whole of it (iOS bf7867f7, audit 2026-12-07 L8). The block time actually read wins
         *  over a request's date: one dated by this phone's clock (a spend not in a block yet) could sit ahead of the chain
         *  and skip requests (iOS 7d3fc478 `readThrough ?? newest`, audit 2026-12-07-3 L3). */
        internal fun readFrom(newestRequest: Long?, readThrough: Long?, lookingBack: Long = LATE_BLOCKS_MS): Long {
            val from = readThrough ?: newestRequest ?: return 0L
            return (from - maxOf(lookingBack, LATE_BLOCKS_MS)).coerceAtLeast(0L)
        }

        /** Room for blocks the REST API lists late. */
        internal const val LATE_BLOCKS_MS = 900_000L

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
        ): List<Request>? = requestsIn(history, setOf(pot.lowercase()), owner, known, gone, onUnopenable = {}, open = { payload, _ -> open(payload) })

        /** [onUnopenable]: a request this account's key couldn't open (spam, another network), remembered and not opened
         *  again (iOS 1c54aa68, audit 2026-12-10-2 L11). */
        internal fun requestsIn(
            history: List<TransactionResponse>?,
            /** Both pots' addresses, lowercase: a request to either is one, each note signed for the pot it went to. */
            pots: Set<String>,
            owner: String,
            known: Set<String>,
            gone: Set<String>,
            onUnopenable: (txId: String) -> Unit,
            /** Nothing older (block time, ms): a first read of the whole history only notes those ([olderSeals]). */
            from: Long = 0L,
            /** The ends of the sealed notes read before: another request with one of them is a copy of it, no one asking (iOS
             *  02665da9, audit 2027-01-01). [onSeal] gets each new one. */
            sealsRead: MutableSet<String> = HashSet(),
            onSeal: (String) -> Unit = {},
            open: (payloadHex: String, pot: String) -> GiftRequestNote?,
        ): List<Request>? {
            history ?: return null
            val seen = HashSet(known)
            val found = ArrayList<Request>()
            // oldest first: of two with the same note, the first is the one that was asked
            for (tx in history.sortedBy { it.blockTime ?: Long.MAX_VALUE }) {
                if (tx.isAccepted == false || tx.transactionId in seen || tx.transactionId in gone) continue
                if (from > 0L && (tx.blockTime ?: Long.MAX_VALUE) < from) continue
                val input = tx.inputs.firstOrNull { it.previousOutpointAddress?.lowercase() in pots } ?: continue
                val pot = input.previousOutpointAddress?.lowercase() ?: continue
                // REST may leave it out, whatever the type says
                @Suppress("USELESS_CAST")
                val script = (input.signatureScript as String?).orEmpty()
                if (GiftRequestPot.entry(script) != GiftRequestPot.Entry.ASK) continue
                val note = open(tx.payload.orEmpty(), pot)
                if (note == null) {
                    onUnopenable(tx.transactionId)
                    continue
                }
                if (note.a == owner) continue
                val seal = GiftRequestSeals.end(tx.payload.orEmpty())
                if (!sealsRead.add(seal)) {
                    onUnopenable(tx.transactionId)
                    continue
                }
                onSeal(GiftRequestSeals.entry(seal, tx.transactionId))
                // a 0 block time (not in a block yet) is now, never 1970: dated then, it was never shown (iOS 7d3fc478
                // `when`, audit 2026-12-07-2 M5)
                val at = GiftRequestGifts.whenMs(tx.blockTime, tx.acceptingBlockTime)
                found += Request(id = tx.transactionId, address = note.a, message = note.m, mark = note.d, at = at)
                seen += tx.transactionId
            }
            return found
        }

        /** The sealed notes in the pot's whole [history] that were read before they were kept: of requests in [known], and of
         *  any from before [before] (block time, ms). Those not [held] yet, oldest first (iOS 02665da9, audit 2027-01-01). */
        internal fun olderSeals(history: List<TransactionResponse>, known: Set<String>, before: Long, held: List<String>): List<String> {
            val read = held.mapTo(HashSet()) { GiftRequestSeals.endOf(it) }
            return history.sortedBy { it.blockTime ?: Long.MAX_VALUE }.mapNotNull { tx ->
                if (tx.isAccepted == false) return@mapNotNull null
                if (tx.transactionId !in known && (tx.blockTime ?: Long.MAX_VALUE) >= before) return@mapNotNull null
                val end = GiftRequestSeals.end(tx.payload.orEmpty())
                if (GiftRequestSeals.isWhole(end) && read.add(end)) GiftRequestSeals.entry(end, tx.transactionId) else null
            }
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
            // trimmed requests' answers (iOS 7612c310, audit 2026-12-08-6 L27)
            if (saved.droppedAnswers.isNotEmpty()) {
                add("droppedAnswers", JsonObject().apply { saved.droppedAnswers.forEach { (id, sompi) -> addProperty(id, sompi) } })
            }
            saved.seals?.let { list -> add("seals", JsonArray().apply { list.forEach { add(it) } }) }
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
                val dropped = json.get("droppedAnswers")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()
                    ?.mapNotNull { (id, sompi) -> runCatching { id to sompi.asLong }.getOrNull() }
                    ?.toMap(LinkedHashMap<String, Long>()).orEmpty()
                val seals = json.get("seals")?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { runCatching { it.asString }.getOrNull() }
                Saved(requests, json.getAsJsonArray("deleted")?.map { it.asString }.orEmpty(), readThrough, dropped, seals)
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

    /**
     * The askers of requests still waiting and under 30 days old, at most [MOST_PEOPLE]: those with a username first, then
     * the rest in turn from [turn] (iOS 7d3fc478, audit 2026-12-07-2 L9: a burst of requests from throwaway accounts never
     * keeps the real ones from being checked). Each asker once.
     */
    fun peopleToCheck(requests: List<GiftRequestManager.Request>, now: Long, turn: Int = 0): List<String> {
        val named = ArrayList<String>()
        val others = ArrayList<String>()
        for (request in requests) {
            if (!request.isWaiting || now - request.at >= 30 * DAY_MS) continue
            val address = request.address.lowercase()
            if (address in named || address in others) continue
            if (request.username != null) named += address else others += address
        }
        val rotated = if (others.isEmpty()) others else {
            val start = Math.floorMod(turn, others.size)
            others.subList(start, others.size) + others.subList(0, start)
        }
        return (named + rotated).take(MOST_PEOPLE)
    }

    /**
     * [person]'s transactions that spend any of [mine] and pay them something, not already counted ([used]), oldest
     * first. One not accepted isn't one; nor one carrying K's payload other than a payment's (a message, handshake or tip
     * that also pays them: iOS 7d3fc478 `isPlainPayment`, audit 2026-12-07-2 M8). One not in a block yet is dated now
     * (M5).
     */
    fun payments(
        history: List<com.kachat.app.services.TransactionResponse>,
        person: String,
        mine: Set<String>,
        used: Set<String>,
        now: Long = System.currentTimeMillis(),
    ): List<Payment> =
        history.mapNotNull { tx ->
            val id = tx.transactionId.lowercase()
            if (tx.isAccepted == false || id in used) return@mapNotNull null
            if (!isPlainPayment(tx.payload)) return@mapNotNull null
            if (tx.inputs.none { (it.previousOutpointAddress?.lowercase() ?: "") in mine }) return@mapNotNull null
            val sompi = tx.outputs.filter { it.scriptPublicKeyAddress?.lowercase() == person }
                .fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
            if (sompi <= 0L) null else Payment(id, sompi, whenMs(tx.blockTime, tx.acceptingBlockTime, now))
        }.sortedBy { it.atMs }

    /** No payload, or a K payment's (`kchat:1:pay:`, `ciph_msg:1:pay:`, `ciph_msg:pay:`; iOS 7d3fc478 `isPlainPayment`). */
    fun isPlainPayment(payloadHex: String?): Boolean {
        if (payloadHex.isNullOrEmpty()) return true
        val head = payloadHex.take(32)
        if (head.length % 2 != 0 || !head.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return false
        val text = String(ByteArray(head.length / 2) { head.substring(it * 2, it * 2 + 2).toInt(16).toByte() }, Charsets.UTF_8)
        return PLAIN_PAYMENT_PREFIXES.any { text.startsWith(it) }
    }

    private val PLAIN_PAYMENT_PREFIXES = listOf("kchat:1:pay:", "ciph_msg:1:pay:", "ciph_msg:pay:")

    /**
     * A transaction's time (epoch ms): its block's, else its accepting block's, else [now]. The REST API reads 0 for one not
     * in a block yet, and a request dated 1970 was never shown (iOS 7d3fc478 `GiftRequestManager.when`, audit 2026-12-07-2
     * M5).
     */
    fun whenMs(blockTime: Long?, acceptingBlockTime: Long?, now: Long = System.currentTimeMillis()): Long =
        listOfNotNull(blockTime, acceptingBlockTime).firstOrNull { it > GiftRequestChat.EPOCH_FLOOR_MS } ?: now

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
