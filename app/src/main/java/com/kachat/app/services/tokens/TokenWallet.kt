package com.kachat.app.services.tokens

import android.content.Context
import android.util.Log
import com.kachat.app.R
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.NetworkService
import com.kachat.app.services.NoticeBubbleStore
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.WalletManager
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The account's tokens: balances by address, activity, and what can be done with them (iOS
 * `TokenWallet` in `Views/Tokens/WalletTokens.swift`, 5b7c772c). Tokens live on the Chatting
 * Address and on the regular spending addresses (owner's call, 2026-11-19: privacy from the start),
 * so a payment can go to an address that isn't tied to your name.
 *
 * Balances come from Trestly's API, every coin checked on the node ([KusdtBalances]).
 *
 * Threading: every suspend function is safe from any dispatcher (the work runs on this object's
 * own scope). The plain functions read state and are safe from any thread; those marked "derives"
 * may run the seed derivation on a cache miss, so call them off the main thread. A lookup
 * ([refresh], [discoverHoldings]) is ONE lookup for every caller: a caller that is cancelled (a
 * screen left) stops waiting, but the lookup itself runs on (audit #17).
 *
 * Errors: a failed lookup never throws; it sets [lastError] (the screens keep the last good
 * balances and show it). Discover skips an address that doesn't answer.
 */
@Singleton
class TokenWallet @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val balances: KusdtBalances,
    private val networkService: NetworkService,
    private val settings: AppSettingsRepository,
    private val notificationHelper: NotificationHelper,
    private val notificationCenter: GlobalNotificationCenterStore,
    private val noticeBubbles: NoticeBubbleStore,
    private val storeRelay: dagger.Lazy<KusdtStoreRelay>,
    /** The per-address bell and ping switches, shared with Received KAS (iOS 46bde0ad S5, N6). */
    private val addressActivity: dagger.Lazy<com.kachat.app.services.AddressActivityNotifier>,
    /** A fresh hand-out's on-chain check (iOS 7d3fc478 `ChatService.spendingAddressUsedState`, audit 2026-12-08 L16). */
    private val walletService: dagger.Lazy<com.kachat.app.services.WalletService>,
) {
    /** The tokens KaChat shows, in order. */
    val tokens: List<WalletToken> = listOf(WalletToken.KUSDT)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()


    // MARK: Published state

    private val _holdings = MutableStateFlow<Map<String, List<TokenHolding>>>(emptyMap())
    /** Where each token is held, by token id; a token is missing until its first lookup answers.
     *  Read it through [holdings] / [listedHoldings] / [balance], which never show another
     *  account's; collect this flow to redraw. */
    val holdingsFlow: StateFlow<Map<String, List<TokenHolding>>> = _holdings.asStateFlow()

    private val _activity = MutableStateFlow<Map<String, List<TokenActivity>>>(emptyMap())
    /** Each token's history, newest first ([activity]). */
    val activityFlow: StateFlow<Map<String, List<TokenActivity>>> = _activity.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isDiscovering = MutableStateFlow(false)
    /** A Discover is looking (Send Dollars runs one as it opens, so a From step with no kUSDT
     *  says it's still checking rather than "none"). */
    val isDiscovering: StateFlow<Boolean> = _isDiscovering.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    /** Why the last lookup failed (text to show); null after one that worked. */
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _lookupRevision = MutableStateFlow(0)
    /** Bumped each time a lookup answers, so a screen reading [holdingsKnown] redraws even when the
     *  balances it got are the ones it had. */
    val lookupRevision: StateFlow<Int> = _lookupRevision.asStateFlow()

    private val _visibilityRevision = MutableStateFlow(0)
    /** Bumped when Address Visibility changes, so the screens that read it redraw. */
    val visibilityRevision: StateFlow<Int> = _visibilityRevision.asStateFlow()

    // MARK: Private state (under [lock])

    /** Each address's verified coins, by holding id (what a send spends). */
    private var coins: Map<String, List<KusdtBalances.Coin>> = emptyMap()
    /** Sends already noted ([noteSent]), so a resend of the same transaction isn't counted twice. */
    private val notedSentTxids = HashSet<String>()
    @Volatile private var lastRefreshed: Long? = null
    /** The account the balances belong to: another account's are dropped at once. */
    @Volatile private var loadedAccount: String? = null

    /** Balances have been looked up for the signed-in account (iOS 4ada9c85 `holdingsKnown`): Buy
     *  Kaspa with kUSDT tells "none" from "not known yet" with it. */
    val holdingsKnown: Boolean get() = holdingsKnown(lastRefreshed, loadedAccount, currentAccount())
    @Volatile private var lastDiscovered: Long? = null
    /** Addresses the last tolerant lookup couldn't read. */
    @Volatile private var lastLookupFailures = 0
    /** Addresses a receive screen showed lately ([noteReceiveAddressShown]): the regular poll looks
     *  at them too, so kUSDT sent there is noticed without asking about every address. */
    private val recentReceiveAddresses = HashMap<String, Long>()
    private var activityAccount: String? = null

    /**
     * A coin of yours that a send from this phone just made (its change, or kUSDT sent to another
     * of your addresses). Trestly's list can take a while to show it, and a balance built from
     * that list alone dropped to 0 after a send. So it's checked on the node with the listed coins
     * ([KusdtBalances.Expected]) until Trestly lists it, for up to 30 minutes.
     */
    private class PendingCoin(val holdingId: String, val address: String, val expected: KusdtBalances.Expected, val since: Long) {
        val key: String get() = expected.outpointKey
    }
    private var pendingCoins: List<PendingCoin> = emptyList()
    /** A refresh is due again shortly: a pending coin wasn't on the node yet. */
    @Volatile private var followUpScheduled = false

    /** The one lookup running (a refresh or a Discover). Every caller waits on it rather than
     *  starting its own, and it runs on this object's scope, so leaving a screen doesn't cut it off. */
    @Volatile private var runningLookup: Deferred<*>? = null
    private val lookupGate = Mutex()

    /** The signed-in account's chatting address (iOS `WalletManager.currentWallet?.publicAddress`). */
    private fun currentAccount(): String? =
        if (walletManager.isLoggedOut) null else walletManager.activeAddressFlow.value

    private fun maxSpendingIndex(): Int =
        walletManager.getActiveAccount()?.let { WalletManager.legacyMaxSpendingIndex(it) } ?: -1

    // MARK: Lookups

    /** Refreshes unless the balances are under [maxAgeMs] old (and for this account).
     *  [everyAddress]: every revealed address (Manage kUSDT, Send's From); otherwise only the ones
     *  that matter ([pollTargets], audit #14). */
    /** [background]: the regular poll, which doesn't publish [isRefreshing] (nothing on screen
     *  asked, and a dozen views observe it; iOS 961fc05a, audit 2026-11-25 B13). */
    suspend fun refreshIfStale(maxAgeMs: Long = 60_000L, everyAddress: Boolean = false, background: Boolean = false) {
        val last = lastRefreshed
        if (currentAccount() == loadedAccount && last != null && System.currentTimeMillis() - last < maxAgeMs) return
        refresh(everyAddress, background)
    }

    /** Looks the balances up again. One at a time: a call while another lookup runs waits for it,
     *  then runs only if that one was for another account (or a narrower look than asked for). */
    suspend fun refresh(everyAddress: Boolean = false, background: Boolean = false) {
        val running = runningLookup
        if (running != null) {
            running.join()
            val last = lastRefreshed
            if (loadedAccount == currentAccount() && last != null && System.currentTimeMillis() - last < 5_000L && !everyAddress) return
        }
        runLookup { performRefresh(everyAddress, background) }
    }

    /** Runs [work] as the one lookup, after any other one finishes. */
    private suspend fun <T> runLookup(work: suspend () -> T): T {
        val deferred = scope.async { lookupGate.withLock { work() } }
        runningLookup = deferred
        deferred.invokeOnCompletion { if (runningLookup === deferred) runningLookup = null }
        return deferred.await()
    }

    /** A new account: the old one's balances go at once. */
    private fun adoptAccount(account: String) {
        synchronized(lock) {
            if (account == loadedAccount) return
            coins = emptyMap()
            pendingCoins = emptyList()
            loadedAccount = account
            // The old account's lookup times don't describe this one: its first refresh must be
            // the full lookup, or coins outside the narrow poll read as missing (too low a
            // balance) and come back later as "Received".
            lastRefreshed = null
            lastDiscovered = null
        }
        _holdings.value = emptyMap()
    }

    private suspend fun performRefresh(everyAddress: Boolean, background: Boolean = false) {
        val account = currentAccount() ?: return
        adoptAccount(account)
        loadActivityIfNeeded(account)
        if (!background) _isRefreshing.value = true
        try {
            // the first lookup after a launch asks about every address only for an account that holds or held kUSDT as far
            // as this phone knows; otherwise only the poll's few (iOS 1c54aa68, audit 2026-12-10-6 privacy)
            val targets = if (everyAddress || (lastRefreshed == null && mayHold(WalletToken.KUSDT))) allRevealedTargets(account)
                else pollTargets(account)
            val results = lookUp(targets)
            // the account may have changed while the lookups ran
            if (currentAccount() != account) return
            val previous = synchronized(lock) { coins }
            applyResults(results, WalletToken.KUSDT, merging = true)
            loadActivityIfNeeded(account)
            announceNewCoins(previous, account, WalletToken.KUSDT)
            _lastError.value = null
            lastRefreshed = System.currentTimeMillis()
            _lookupRevision.value += 1
            scheduleFollowUpIfPending()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _lastError.value = describe(e)
            Log.w(TAG, "lookup failed: ${e.message}")
        } finally {
            _isRefreshing.value = false
        }
    }

    /** What a failed lookup says: the app's own words, never a raw exception (iOS 5d9bb760
     *  `UserFacingError`, audit 2026-12-01 M11). Trestly's own failures keep their sentence. */
    private fun describe(e: Exception): String =
        (e as? KusdtBalances.Failure)?.message
            ?: com.kachat.app.util.UserFacingError.message(e, context.getString(R.string.trestly_no_answer))

    private class Target(val spendingIndex: Int?, val address: String)

    /** The Chatting Address and every revealed regular address. Derives. */
    private fun allRevealedTargets(account: String): List<Target> {
        val targets = arrayListOf(Target(null, account))
        val revealed = walletManager.deriveSpendingAddresses(0..maxOf(0, maxSpendingIndex()))
        for (index in revealed.keys.sorted()) revealed[index]?.let { targets += Target(index, it) }
        return targets
    }

    /**
     * What the regular refresh asks Trestly about: the Chatting Address, the addresses holding or
     * listed for kUSDT, ones with kUSDT history here, ones a send is waiting on, and any a receive
     * screen showed or a swap paid to in the last week. Not every address every time: Trestly
     * would see them all together, from one IP, every 30 seconds, and could link them (audit #14).
     * No longer the newest few revealed: for an account with no kUSDT that was three lookups a
     * beat for nothing (iOS 961fc05a, audit 2026-11-25 B13); the first lookup after a launch still
     * asks about every revealed address. Derives.
     */
    private fun pollTargets(account: String): List<Target> {
        val maxIndex = maxSpendingIndex()
        val indices = HashSet<Int>()
        _holdings.value[WalletToken.KUSDT.id].orEmpty().mapNotNullTo(indices) { it.spendingIndex }
        indices += shownEmptyIndices(WalletToken.KUSDT)
        _activity.value[WalletToken.KUSDT.id].orEmpty().forEach { row ->
            if (row.holdingId.startsWith("s")) row.holdingId.drop(1).toIntOrNull()?.let { indices += it }
        }
        loadReceiveWatchIfNeeded(account)
        val now = System.currentTimeMillis()
        val watched = synchronized(lock) {
            pendingCoins.map { it.address.lowercase() }.toSet() +
                recentReceiveAddresses.filterValues { now - it < WEEK_MS }.keys
        }
        val revealed = walletManager.deriveSpendingAddresses(0..maxOf(0, maxIndex))
        val targets = arrayListOf(Target(null, account))
        for (index in revealed.keys.sorted()) {
            val address = revealed[index] ?: continue
            if (index in indices || address.lowercase() in watched) targets += Target(index, address)
        }
        return targets
    }

    /**
     * A receive screen showed this address, or it was handed out another way (Manage Addresses'
     * Copy and Generate Non-Quantum Address, a regular address picked for Request Payment), or a
     * swap paid to it: the regular refresh watches it for a week (iOS AddressReceiveView calls
     * this as it draws the address). Kept on the phone per account
     * (`token_receivewatch_kusdt_<account>`), so a Receive shown before a relaunch is still
     * watched (iOS 961fc05a, audit 2026-11-25 B13). Never called for quantum addresses.
     */
    fun noteReceiveAddressShown(address: String) {
        val account = currentAccount() ?: return
        loadReceiveWatchIfNeeded(account)
        val now = System.currentTimeMillis()
        val saved = synchronized(lock) {
            recentReceiveAddresses[address.lowercase()] = now
            recentReceiveAddresses.entries.removeAll { now - it.value >= WEEK_MS }
            recentReceiveAddresses.toMap()
        }
        prefs.edit().putString(receiveWatchKey(account), encodeReceiveWatch(saved)).apply()
    }

    /** A regular address given out by hand (copied, its QR on screen a second, picked for a request): never handed out
     *  again as fresh, even once hidden (iOS 7d3fc478 `WalletManager.noteAddressHandedOut`, audit 2026-12-08-3 M14). */
    fun noteAddressHandedOut(address: String) = walletManager.noteAddressHandedOut(address)

    private var recentReceiveAccount: String? = null

    private fun receiveWatchKey(account: String) = "token_receivewatch_${WalletToken.KUSDT.id}_$account"

    /** The account's watched receive addresses, read once per account. */
    private fun loadReceiveWatchIfNeeded(account: String) {
        synchronized(lock) {
            if (recentReceiveAccount == account) return
            recentReceiveAccount = account
            recentReceiveAddresses.clear()
            recentReceiveAddresses.putAll(decodeReceiveWatch(prefs.getString(receiveWatchKey(account), null)))
        }
    }

    @Volatile private var tradeFollowJob: Job? = null

    /**
     * A swap from this phone went out ([TrestlyTrade]). The coins it made for you (the kUSDT
     * bought, or a sell's kUSDT change) show only once Trestly lists them, which takes longer than
     * the one look 4 s later that used to be all a swap got: with Address Activity notifications
     * off nothing else looked again, so the balance stayed old until a pull to refresh. Looks
     * again on a widening schedule (3 s to about 1.5 minutes) until a coin from the swap shows
     * (iOS 961fc05a `followTrade`).
     */
    fun followTrade(txid: String, address: String) {
        // the regular look covers this address from now on, whatever it held before
        noteReceiveAddressShown(address)
        tradeFollowJob?.cancel()
        tradeFollowJob = scope.launch {
            for (seconds in TRADE_FOLLOW_SECONDS) {
                delay(seconds * 1_000L)
                refresh()
                val landed = synchronized(lock) { coins.values.any { list -> list.any { it.transactionId == txid } } }
                if (landed) return@launch
            }
        }
    }

    private class LookupResult(val spendingIndex: Int?, val result: KusdtBalances.AddressResult)

    /**
     * The lookups, four at a time. Any one failing fails the refresh, so a partial answer is never
     * shown as the whole balance. [tolerant] (Discover): an address whose lookup fails is left out
     * of the answer (it keeps what was known about it) instead of failing the whole sweep;
     * [lastLookupFailures] counts them.
     */
    private suspend fun lookUp(
        targets: List<Target>,
        tolerant: Boolean = false,
        progress: ((checkedThrough: Int?, found: Int) -> Unit)? = null,
    ): List<LookupResult> {
        val out = ArrayList<LookupResult>()
        val expectedByAddress = synchronized(lock) { pendingCoins.groupBy({ it.address }, { it.expected }) }
        var failures = 0
        try {
            for (batch in targets.chunked(4)) {
                val answers = coroutineScope {
                    batch.map { target ->
                        async {
                            try {
                                LookupResult(target.spendingIndex, balances.fetch(target.address, expectedByAddress[target.address].orEmpty()))
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                if (!tolerant) throw e
                                null
                            }
                        }
                    }.awaitAll()
                }
                for (answer in answers) if (answer != null) out += answer else failures += 1
                progress?.invoke(batch.last().spendingIndex, out.count { it.result.coins.isNotEmpty() })
            }
        } finally {
            lastLookupFailures = failures
        }
        return out
    }

    /** [merging]: the addresses not looked up this time keep what was known about them. */
    private fun applyResults(results: List<LookupResult>, token: WalletToken, merging: Boolean = false) {
        val now = System.currentTimeMillis()
        val list: MutableList<TokenHolding>
        synchronized(lock) {
            // pending coins: let go once Trestly lists them, or after 30 minutes
            val listed = results.flatMapTo(HashSet()) { it.result.listedByApi }
            pendingCoins = pendingCoins.filterNot { it.key in listed || now - it.since > 30 * 60_000L }
            val verified = results.flatMap { it.result.coins }.mapTo(HashSet()) { it.outpointKey }
            // one sent in the last 2 minutes that the node doesn't show yet still counts in the
            // balance (not in what a send can spend), so the balance doesn't dip while the network
            // catches up
            val landing = pendingCoins.filter { it.key !in verified && now - it.since < 120_000L }
            val lookedUp = results.mapTo(HashSet()) { it.result.address.lowercase() }
            list = if (merging) _holdings.value[token.id].orEmpty().filter { it.address.lowercase() !in lookedUp }.toMutableList()
            else ArrayList()
            val byHolding = HashMap<String, List<KusdtBalances.Coin>>()
            if (merging) for (h in list) coins[h.id]?.let { byHolding[h.id] = it }
            for (r in results) {
                // a coin a send from here is holding is spent, even while the node and Trestly still list it
                val live = r.result.coins.filterNot { UnknownOutcomeOutpoints.isHeld(it.transactionId, it.index) }
                val extra = landing.filter { it.address == r.result.address }
                if (live.isEmpty() && extra.isEmpty()) continue
                val units = live.sumOf { it.state.amount } + extra.sumOf { it.expected.state.amount }
                val holding = TokenHolding(r.spendingIndex, r.result.address, units, live.size + extra.size)
                list += holding
                byHolding[holding.id] = live
            }
            list.sortBy { it.spendingIndex ?: -1 }
            coins = byHolding
        }
        _holdings.value = _holdings.value + (token.id to list.toList())
    }

    // MARK: Reading the balances

    /** Every address holding [token], hidden ones included (the total, Send's From). Never another
     *  account's. */
    fun holdings(token: WalletToken = WalletToken.KUSDT): List<TokenHolding> = allHoldings(token).orEmpty().filter { it.units > 0 }

    /** Every address together; null until the first lookup answers for this account. */
    fun balance(token: WalletToken = WalletToken.KUSDT): Long? =
        // saturating: a shown total never wraps on a server's amounts (iOS 1c54aa68, audit 2026-12-10 L7)
        allHoldings(token)?.fold(0L) { total, holding -> com.kachat.app.util.UtxoMath.addingSaturated(total, holding.units) }

    private fun allHoldings(token: WalletToken): List<TokenHolding>? {
        // another account's balances are never shown, even for the moment before they're replaced
        // (audit #9)
        if (loadedAccount == null || loadedAccount != currentAccount()) return null
        return _holdings.value[token.id]
    }

    /** The verified coins of one address (what a send from it can spend); none while the
     *  balances are another account's (audit #9). */
    fun coins(holding: TokenHolding): List<KusdtBalances.Coin> {
        if (loadedAccount == null || loadedAccount != currentAccount()) return emptyList()
        return synchronized(lock) { coins[holding.id].orEmpty() }
    }

    /** "Chatting Address", or the address's name as Manage Addresses shows it: the one you gave it,
     *  else "Address #3". Derives. */
    fun label(holding: TokenHolding): String {
        val index = holding.spendingIndex ?: return context.getString(com.kachat.app.services.WalletOnly.word(R.string.chatting_address))
        return runCatching { walletManager.ownAddressLabel(holding.address) }.getOrNull()
            ?: WalletManager.spendingAddressTitle(index)
    }

    /**
     * The addresses Manage kUSDT lists, as Kaspa's Address Visibility decides for Manage Addresses:
     * the Chatting Address always, then each regular address holding the token unless it's hidden,
     * and any address without it that's checked on, in address order. Derives.
     */
    fun listedHoldings(token: WalletToken = WalletToken.KUSDT): List<TokenHolding> {
        val held = holdings(token).associateBy { it.id }
        val hidden = hiddenHoldingIds(token)
        val shown = shownEmptyIndices(token)
        val out = ArrayList<TokenHolding>()
        val chatting = held[TokenHolding.CHATTING_ID]
        if (chatting != null) out += chatting
        else currentAccount()?.let { out += TokenHolding(null, it, 0, 0) }
        val indices = held.values.mapNotNull { it.spendingIndex }.filter { "s$it" !in hidden }.toMutableSet()
        indices += shown
        val missing = indices.filter { held["s$it"] == null }
        val derived = if (missing.isEmpty()) emptyMap() else walletManager.deriveSpendingAddresses(missing)
        for (index in indices.sorted()) {
            val holding = held["s$index"]
            if (holding != null) out += holding
            else derived[index]?.let { out += TokenHolding(index, it, 0, 0) }
        }
        return out
    }

    /** The regular spending slots Manage kUSDT lists. Manage Addresses always shows these too
     *  (owner's call, 2026-11-20, as KaPay has it): an address on the kUSDT list is never hidden
     *  from the Kaspa one. One way only, never a two-way sync. Derives. */
    fun listedSpendingIndices(token: WalletToken = WalletToken.KUSDT): Set<Int> =
        listedHoldings(token).mapNotNull { it.spendingIndex }.toSet()

    /** Hide All's look (iOS e0ecf6ec `freshHoldingIndices`, audit 2026-11-29): the regular slots
     *  holding [token], from a lookup of every revealed address made now for the signed-in
     *  account. Null when that lookup didn't answer (failed, cut short, or the account changed):
     *  then nothing about the balances is known. */
    suspend fun freshHoldingIndices(token: WalletToken = WalletToken.KUSDT): Set<Int>? {
        val account = currentAccount() ?: return null
        val asked = System.currentTimeMillis()
        refresh(everyAddress = true)
        val last = lastRefreshed
        if (currentAccount() != account || loadedAccount != account || last == null || last < asked || _lastError.value != null) return null
        val held = allHoldings(token) ?: return null
        return held.filter { it.units > 0 }.mapNotNull { it.spendingIndex }.toSet()
    }

    /** The regular slots that may hold [token], for when balances can't be read (iOS e0ecf6ec
     *  `possibleHoldingIndices`): on Manage kUSDT's list now, holding it at the last lookup, or
     *  with token history on this phone. Derives. */
    fun possibleHoldingIndices(token: WalletToken = WalletToken.KUSDT): Set<Int> {
        val account = currentAccount() ?: return emptySet()
        val out = listedSpendingIndices(token).toMutableSet()
        holdings(token).mapNotNullTo(out) { it.spendingIndex }
        loadActivityIfNeeded(account)
        _activity.value[token.id].orEmpty().forEach { row ->
            if (row.holdingId.startsWith("s")) row.holdingId.drop(1).toIntOrNull()?.let { out += it }
        }
        return out
    }

    /** Whether Address Visibility has this address on Manage kUSDT's list. */
    fun isListed(holding: TokenHolding, token: WalletToken = WalletToken.KUSDT): Boolean {
        val index = holding.spendingIndex ?: return true
        if (holding.units > 0) return holding.id !in hiddenHoldingIds(token)
        return index in shownEmptyIndices(token)
    }

    /** Address Visibility's checkmark, tapped: an address holding the token is hidden or shown,
     *  one without it is put on the list or taken off. The Chatting Address always stays. */
    fun toggleListed(holding: TokenHolding, token: WalletToken = WalletToken.KUSDT) {
        val index = holding.spendingIndex ?: return
        if (holding.units > 0) {
            val hidden = hiddenHoldingIds(token).toMutableSet()
            if (!hidden.remove(holding.id)) hidden += holding.id
            setHiddenHoldingIds(hidden, token)
        } else {
            val shown = shownEmptyIndices(token).toMutableSet()
            if (!shown.remove(index)) shown += index
            setShownEmptyIndices(shown, token)
        }
    }

    /** Hide All: the list starts over with only the Chatting Address. Nothing is lost: the hidden
     *  addresses still count in the total. */
    fun hideAllListed(token: WalletToken = WalletToken.KUSDT) {
        setHiddenHoldingIds(holdings(token).filter { !it.isChatting }.map { it.id }.toSet(), token)
        setShownEmptyIndices(emptySet(), token)
    }

    // MARK: Address Visibility (kept per account and token)

    /** Addresses holding the token that are hidden from Manage kUSDT. */
    fun hiddenHoldingIds(token: WalletToken = WalletToken.KUSDT): Set<String> {
        val key = visibilityKey("hidden", token) ?: return emptySet()
        return prefs.getStringSet(key, null)?.toSet() ?: emptySet()
    }

    fun setHiddenHoldingIds(ids: Set<String>, token: WalletToken = WalletToken.KUSDT) {
        val key = visibilityKey("hidden", token) ?: return
        prefs.edit().putStringSet(key, ids.toSet()).apply()
        _visibilityRevision.value += 1
    }

    /** Spending indices without the token that are checked on, so Manage kUSDT lists them. */
    fun shownEmptyIndices(token: WalletToken = WalletToken.KUSDT): Set<Int> {
        val key = visibilityKey("shown", token) ?: return emptySet()
        return prefs.getStringSet(key, null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet()
    }

    fun setShownEmptyIndices(indices: Set<Int>, token: WalletToken = WalletToken.KUSDT) {
        val key = visibilityKey("shown", token) ?: return
        prefs.edit().putStringSet(key, indices.map { it.toString() }.toSet()).apply()
        _visibilityRevision.value += 1
    }

    private fun visibilityKey(kind: String, token: WalletToken): String? =
        currentAccount()?.let { "token_${kind}_${token.id}_$it" }

    // MARK: Sends

    /**
     * A kUSDT send went out ([KusdtTransfer.send]): its coins are gone from the balances at once,
     * every output it made is known (so your own change is never announced as received), and the
     * balances are looked up again shortly, once the node has it. Once per transaction: Try Again
     * after an unknown outcome notes the same one again, which counted its change coin twice
     * (audit #10).
     */
    fun noteSent(prepared: KusdtTransfer.Prepared) {
        // the account whose key signed it (iOS bf7867f7, audit 2026-12-07 L17)
        val account = historyAccount(prepared.account) ?: return
        val token = WalletToken.KUSDT
        val now = System.currentTimeMillis()
        // A send that outlived an account switch: its rows go in its own account's saved history,
        // and the coins and balances shown, the other account's, are left alone (iOS bf7867f7, L17).
        if (!isShownAccount(account)) {
            synchronized(lock) { if (!notedSentTxids.add(prepared.txid)) return }
            recordSent(prepared, null, account, now)
            markSentOutputsSeen(prepared, account, now)
            return
        }
        val ownRecipient = ownTokenAddress(prepared.recipient)
        val spent = prepared.spentCoins.mapTo(HashSet()) { it.outpointKey }
        synchronized(lock) {
            if (!notedSentTxids.add(prepared.txid)) return
            coins = coins.mapValues { (_, list) -> list.filterNot { it.outpointKey in spent } }
            val pending = pendingCoins.filterNot { it.key in spent }.toMutableList()
            // the coins this send made that are yours: checked on the node until Trestly lists them
            val spentUnits = prepared.spentCoins.sumOf { it.state.amount }
            val senderKey = Kusdt.schnorrOwner(prepared.holding.address)
            if (prepared.changeIndex != null && spentUnits > prepared.amount && senderKey != null) {
                pending += PendingCoin(prepared.holding.id, prepared.holding.address,
                    KusdtBalances.Expected(prepared.txid, prepared.changeIndex, Kusdt.State.plain(senderKey, spentUnits - prepared.amount)), now)
            }
            val ownerKey = ownRecipient?.let { Kusdt.schnorrOwner(it.address) }
            if (ownRecipient != null && ownerKey != null) {
                pending += PendingCoin(ownRecipient.id, ownRecipient.address,
                    KusdtBalances.Expected(prepared.txid, 0, Kusdt.State.plain(ownerKey, prepared.amount)), now)
            }
            pendingCoins = pending
        }

        recordSent(prepared, ownRecipient, account, now)

        val list = _holdings.value[token.id].orEmpty().toMutableList()
        val i = list.indexOfFirst { it.id == prepared.holding.id }
        if (i >= 0) {
            val old = list[i]
            val units = if (old.units > prepared.amount) old.units - prepared.amount else 0L
            list[i] = old.copy(units = units,
                coins = maxOf(0, old.coins - prepared.spentCoins.size + (if (prepared.changeIndex == null) 0 else 1)))
        }
        if (ownRecipient != null) {
            val j = list.indexOfFirst { it.id == ownRecipient.id }
            if (j >= 0) {
                val old = list[j]
                list[j] = old.copy(units = old.units + prepared.amount, coins = old.coins + 1)
            } else {
                list += TokenHolding(ownRecipient.spendingIndex, ownRecipient.address, prepared.amount, 1)
                list.sortBy { it.spendingIndex ?: -1 }
            }
        }
        _holdings.value = _holdings.value + (token.id to list.filter { it.units > 0 || it.coins > 0 })
        markSentOutputsSeen(prepared, account, now)
        scope.launch {
            delay(4_000)
            refresh()
        }
    }

    /** A send's history rows: a combine, or a send (and its arrival, when it went to another of yours). */
    private fun recordSent(prepared: KusdtTransfer.Prepared, ownRecipient: OwnAddress?, account: String, now: Long) {
        val token = WalletToken.KUSDT
        if (prepared.recipient.equals(prepared.holding.address, ignoreCase = true)) {
            record(TokenActivity("${prepared.txid}:${prepared.holding.id}:combined", TokenActivity.Kind.COMBINED.raw, prepared.amount,
                prepared.spentCoins.size.toString(), now, holdingId = prepared.holding.id, fee = prepared.fee), token, account)
        } else {
            val to = ownRecipient?.let { label(TokenHolding(it.spendingIndex, it.address, 0, 0)) }
                ?: prepared.recipientLabel ?: prepared.recipient
            record(TokenActivity("${prepared.txid}:${prepared.holding.id}:sent", TokenActivity.Kind.SENT.raw, prepared.amount,
                to, now, holdingId = prepared.holding.id, fee = prepared.fee), token, account)
            if (ownRecipient != null) {
                record(TokenActivity("${prepared.txid}:${ownRecipient.id}:received", TokenActivity.Kind.RECEIVED.raw, prepared.amount,
                    label(prepared.holding), now, holdingId = ownRecipient.id), token, account)
            }
        }
    }

    /** Every output of the send: it can only be yours if it's change, or a send to yourself.
     *  Saved as outpoint -> last seen, and only once the account has had its first look: creating a
     *  known set before it would skip that look (iOS 46bde0ad, audit 2026-12-01-3 N3). */
    private fun markSentOutputsSeen(prepared: KusdtTransfer.Prepared, account: String, now: Long) {
        val token = WalletToken.KUSDT
        seenMap(account, token)?.let { known ->
            val seen = known.toMutableMap()
            for (index in 0 until prepared.rpc.outputsCount) seen["${prepared.txid}:$index"] = now
            saveSeenMap(seen, account, token)
        }
    }

    /** The account a trade's or send's rows go in: the one it started on, else the one signed in
     *  (iOS bf7867f7 `historyAccount`, audit 2026-12-07 L17). */
    private fun historyAccount(startAccount: String?): String? =
        historyAccountFor(startAccount, currentAccount())

    private fun isShownAccount(account: String): Boolean =
        currentAccount()?.equals(account, ignoreCase = true) == true

    /**
     * A swap made on Trestly's site from KaChat ([TrestlyProvider], iOS 148a5331 `noteSwap`): the
     * kUSDT side, on that address's history ([TrestlyProvider] then refreshes once the pool's new
     * coins can be listed). iOS also stores whether it sold kUSDT (`outgoing`), which nothing reads.
     * [startAccount]: the account the trade started on, whose history it goes in (iOS bf7867f7, L17).
     */
    fun noteSwap(
        token: WalletToken, spendingIndex: Int?, txid: String, units: Long, @Suppress("UNUSED_PARAMETER") sold: Boolean, fee: Long?,
        startAccount: String? = null,
    ) {
        val account = historyAccount(startAccount) ?: return
        val holdingId = spendingIndex?.let { "s$it" } ?: TokenHolding.CHATTING_ID
        record(TokenActivity("$txid:$holdingId:swapped", TokenActivity.Kind.SWAPPED.raw, units, "Trestly",
            System.currentTimeMillis(), holdingId = holdingId, fee = fee), token, account)
    }

    private class OwnAddress(val id: String, val spendingIndex: Int?, val address: String)

    /** The address a send went to, if it's one of yours that can hold tokens: the Chatting Address
     *  or a revealed regular spending address. Derives. */
    private fun ownTokenAddress(address: String): OwnAddress? {
        val target = address.trim().lowercase()
        val account = currentAccount() ?: return null
        if (account.lowercase() == target) return OwnAddress(TokenHolding.CHATTING_ID, null, account)
        val revealed = walletManager.deriveSpendingAddresses(0..maxOf(0, maxSpendingIndex()))
        val match = revealed.entries.firstOrNull { it.value.lowercase() == target } ?: return null
        return OwnAddress("s${match.key}", match.key, match.value)
    }

    /** A pending coin the node didn't show yet: look again in 5 seconds (the 2-minute window ends it). */
    private fun scheduleFollowUpIfPending() {
        val now = System.currentTimeMillis()
        val waiting = synchronized(lock) {
            val verified = coins.values.flatten().mapTo(HashSet()) { it.outpointKey }
            pendingCoins.any { it.key !in verified && now - it.since < 120_000L }
        }
        if (!waiting || followUpScheduled) return
        followUpScheduled = true
        scope.launch {
            delay(5_000)
            followUpScheduled = false
            refresh()
        }
    }

    // MARK: Received notifications

    /**
     * A token coin doesn't land on your address (it sits at its own contract address), so the
     * Kaspa watch never sees it arrive. Instead each refresh compares the coins it found with the
     * ones known before (kept per account on this phone) and announces the new ones as Received,
     * like Kaspa: the Notifications list always, and a local notification behind Settings >
     * Notifications > Address Activity. Never announced: the first look on this phone (it only learns what's
     * there), what Discover finds, and coins from your own transfers (the transaction spent a coin
     * of yours, or paid from one of your addresses). A contact's Send Dollars the chat already
     * showed (a token_payment_notice's bubble) is recorded but not bannered again, and a new coin
     * on the Chatting Address waits up to [NOTICE_WAIT_MS] for that notice ([awaitingNotice]), so
     * the chat's "Sent you 1.00 kUSDT" is the only ping (iOS, owner 2026-11-22). A coin waiting
     * stays unseen, so a later refresh looks at it again.
     */
    private suspend fun announceNewCoins(previous: Map<String, List<KusdtBalances.Coin>>, account: String, token: WalletToken) {
        val byHolding = synchronized(lock) { coins }
        val current = byHolding.values.flatten()
        val known = seenOutpoints(account, token)
        // Each holding's own address, read now, before any await (iOS 46bde0ad, audit
        // 2026-12-01-3 S5: the bell's and the ping's switches are looked up by this, never by
        // whatever account is active later).
        val holdingAddresses = holdingAddressMap(account, token, byHolding.keys)
        // coins waiting for their chat notice stay "new", so a later refresh looks at them again
        val held = HashSet<String>()
        // the account changed during the REST reads: nothing is filed or remembered for it, so
        // its next refresh looks at these coins again (iOS 46bde0ad, audit 2026-12-01-3 N4)
        var abandoned = false
        try {
            if (known == null) return // first look: learn, don't announce
            val fresh = current.filter { it.outpointKey !in known }
            if (fresh.isEmpty()) return
            val freshKeys = fresh.mapTo(HashSet()) { it.outpointKey }
            // a coin we knew that's gone now: something of ours was spent in this window
            val previousKeys = previous.values.flatten().mapTo(HashSet()) { it.outpointKey }
            val currentKeys = current.mapTo(HashSet()) { it.outpointKey }
            val ownCoinSpent = (previousKeys - currentKeys).isNotEmpty()
            val ownAddresses = (runCatching { walletManager.allSpendingAddresses() }.getOrDefault(emptyList()) + account)
                .mapTo(HashSet()) { it.lowercase() }

            val received = ArrayList<Pair<String, Long>>()
            val receivedOutpoints = ArrayList<String>()
            val checked = HashMap<String, Pair<Boolean, Long?>>()
            // Whether any coin announced now came in the last few minutes: only those ring. Coins
            // that came while K was closed or this account was signed out go to the bell quietly,
            // dated when they came (owner, 2026-11-25: switching accounts pinged old receives).
            var anyCurrent = false
            var newest: Long? = null
            for ((holdingId, list) in byHolding) {
                for (coin in list) {
                    if (coin.outpointKey !in freshKeys) continue
                    val cached = checked[coin.transactionId]
                    val (own, at) = if (cached != null) cached else {
                        val read = isOwnTransfer(coin.transactionId, known, ownAddresses, fallback = ownCoinSpent)
                        checked[coin.transactionId] = read
                        // Each read is an await: an account switch meanwhile would file this coin
                        // in the next account's bell and history (iOS 46bde0ad, audit 2026-12-01-3 N4).
                        if (currentAccount() != account) {
                            abandoned = true
                            return
                        }
                        read
                    }
                    if (own || coin.state.amount <= 0) continue
                    val key = coin.outpointKey
                    val filedByChat = noticeBubbles.isNoticeBubble(account, coin.transactionId)
                    // On the Chatting Address it may be a contact's Send Dollars whose chat notice
                    // comes a little after the coin: wait for it (up to NOTICE_WAIT_MS), so the
                    // chat's "Sent you 1.00 kUSDT" is the only ping (iOS, owner 2026-11-22).
                    val now = System.currentTimeMillis()
                    // (a wallet-only account has no chat to wait for, iOS 5.6)
                    val firstSeen = if (!filedByChat && holdingId == TokenHolding.CHATTING_ID && !com.kachat.app.services.WalletOnly.isOn) {
                        synchronized(awaitingNotice) { awaitingNotice.getOrPut(key) { now } }
                    } else null
                    if (shouldHoldForNotice(firstSeen, now)) {
                        held += key
                        continue
                    }
                    synchronized(awaitingNotice) { awaitingNotice.remove(key) }
                    val address = holdingAddresses[holdingId]
                    // a contact's Send Dollars the chat already showed and announced: no second
                    // banner; an address whose notifications are off stays out of the bell too
                    // (iOS 46bde0ad, owner 2026-12-01). Still recorded below, so its history and
                    // switching back on are right.
                    if (!filedByChat && listsInBell(address)) {
                        received += holdingId to coin.state.amount
                        receivedOutpoints += key
                        // An unknown time counts as now, as the chats' banners have it (C10). Only
                        // a holding whose address rings counts: Settings' spending-address switch
                        // holds for kUSDT as for Kaspa (iOS 46bde0ad, audit 2026-12-01-3 N6); the
                        // bell still gets the row.
                        if (ringsOnReceive(address, isChatting = holdingId == TokenHolding.CHATTING_ID) &&
                            isWithinRingWindow(at, now)) anyCurrent = true
                        if (at != null) newest = maxOf(newest ?: at, at)
                    }
                    record(TokenActivity("${coin.transactionId}:$holdingId:received", TokenActivity.Kind.RECEIVED.raw,
                        coin.state.amount, "", at ?: System.currentTimeMillis(), holdingId = holdingId), token, account)
                }
            }
            // The bell gets it unless its address's notifications are off (iOS 46bde0ad, owner
            // 2026-12-01); the app-wide switches only decide the ping (iOS 01f71184, owner 2026-11-27).
            if (received.isEmpty()) return
            // still the account these coins were read for (iOS 46bde0ad, audit 2026-12-01-3 N4)
            if (currentAccount() != account) {
                abandoned = true
                return
            }
            postReceived(received, receivedOutpoints, token, ring = anyCurrent && notificationsEnabled(), happenedAtMs = newest)
        } finally {
            if (!abandoned) rememberSeen(current.filter { it.outpointKey !in held }, account, token)
        }
    }

    /**
     * Each holding id's address for [account], from the holdings this refresh found; a holding not
     * listed there falls back to its derived address while [account] is still the active one (iOS
     * 46bde0ad `holdingAddressMap`, audit 2026-12-01-3 S5). Derives on a miss.
     */
    private fun holdingAddressMap(account: String, token: WalletToken, holdingIds: Set<String>): Map<String, String> {
        val map = HashMap<String, String>()
        map[TokenHolding.CHATTING_ID] = account
        for (holding in _holdings.value[token.id].orEmpty()) map[holding.id] = holding.address
        if (currentAccount() != account) return map
        val missing = holdingIds.filter { it !in map }.mapNotNull { holdingIndex(it) }
        if (missing.isEmpty()) return map
        val derived = runCatching { walletManager.deriveSpendingAddresses(missing) }.getOrDefault(emptyMap())
        for ((index, address) in derived) map["s$index"] = address
        return map
    }

    /** Whether a received coin on this holding goes in the bell: its address's own notification
     *  switch (Manage Addresses' ⋮, shared with Received KAS). Off, it's left out entirely. The
     *  address is the holding's own (iOS 46bde0ad, audit 2026-12-01-3 S5); unknown, it's listed. */
    private fun listsInBell(address: String?): Boolean {
        if (address == null) return true
        return runCatching { addressActivity.get().listsInBell(address) }.getOrDefault(true)
    }

    /** Whether a received coin on this holding pings, as Kaspa's: the address's own switch, and
     *  Settings' spending-address switch for a spending address (iOS 46bde0ad, audit 2026-12-01-3
     *  N6). An unknown address follows the Chatting Address's rule only when it is the chatting
     *  holding. */
    private suspend fun ringsOnReceive(address: String?, isChatting: Boolean): Boolean {
        if (address == null) return isChatting
        return runCatching { addressActivity.get().ringsOnReceiveNow(address, isChatting) }.getOrDefault(isChatting)
    }

    /** Coins on the Chatting Address waiting for a chat notice, by outpoint, with when first seen. */
    private val awaitingNotice = HashMap<String, Long>()

    /** Whether the transaction that made a coin was your own: it spent a coin of yours, or an
     *  input came from one of your addresses. When the REST API can't say, [fallback]. Also when
     *  it happened (its block time, ms), null when unknown (iOS 961fc05a). */
    private suspend fun isOwnTransfer(txid: String, known: Set<String>, ownAddresses: Set<String>, fallback: Boolean): Pair<Boolean, Long?> {
        val api = networkService.kaspaRestApi.value ?: return fallback to null
        val tx = try { api.getTransactionWithInputAddresses(txid) } catch (e: CancellationException) { throw e } catch (e: Exception) { return fallback to null }
        val at = tx.blockTime?.takeIf { it > 0L }
        val inputs = tx.inputs
        if (inputs.isEmpty()) return fallback to at
        for (input in inputs) {
            val hash = (input.previousOutpointHash as String?)?.lowercase()
            if (hash != null && "$hash:${input.previousOutpointIndex}" in known) return true to at
            val address = input.previousOutpointAddress?.lowercase()
            if (address != null && address in ownAddresses) return true to at
        }
        return false to at
    }

    /** [ring] false: the bell only, no notification (none of the coins is from the last few
     *  minutes); [happenedAtMs] dates the bell's row. */
    private suspend fun postReceived(received: List<Pair<String, Long>>, outpoints: List<String>, token: WalletToken, ring: Boolean, happenedAtMs: Long?) {
        val total = received.sumOf { it.second }
        // Just "Received 1.00 kUSDT" (iOS, owner 2026-11-22): no "On your Chatting Address" line,
        // in the notification or the bell.
        val title = context.getString(R.string.token_received_title, TokenAmount.amount(total, token))
        val body = ""
        // The same coins always make the same id, so a coin announced again (it dropped out of a
        // refresh and came back) is refused by the bell's dedupe and replaces, not adds, the
        // notification (iOS 46bde0ad, audit 2026-12-01-3 N3: this was a random UUID).
        val id = receivedNoticeId(token.id, outpoints)
        if (ring) notificationHelper.showAddressActivity(title = title, text = body, dedupeKey = id, kind = NOTIFICATION_KIND)
        notificationCenter.record(id, NOTIFICATION_SOURCE, title, body, happenedAtMs ?: System.currentTimeMillis(), token.id)
    }

    /** Settings > Notifications > Address Activity, and notifications on at all (as for Kaspa). */
    private suspend fun notificationsEnabled(): Boolean =
        settings.addressActivityNotificationsEnabled.first() && settings.notificationsEnabled.first()

    private fun seenKey(account: String, token: WalletToken) = "token_seen_${token.id}_$account"

    /** Outpoint -> when it was last seen (ms), as JSON (iOS 46bde0ad, audit 2026-12-01-3 N3). It
     *  replaces the plain set under [seenKey], which is read once as all seen now and then removed. */
    private fun seenMapKey(account: String, token: WalletToken) = "token_seenmap_${token.id}_$account"

    /** The coins known on this phone for the account; null before its first look. */
    private fun seenOutpoints(account: String, token: WalletToken): Set<String>? =
        seenMap(account, token)?.keys

    /** Outpoint -> last seen (ms); null before the account's first look. A set saved by an older
     *  build reads as all seen now (iOS 46bde0ad `seenMap`). */
    private fun seenMap(account: String, token: WalletToken): Map<String, Long>? {
        prefs.getString(seenMapKey(account, token), null)?.let { raw ->
            decodeSeenMap(raw)?.let { return it }
        }
        val legacy = runCatching { prefs.getStringSet(seenKey(account, token), null) }.getOrNull() ?: return null
        val now = System.currentTimeMillis()
        return legacy.associateWith { now }
    }

    /** Drops what wasn't seen within [SEEN_TTL_MS], keeps the newest [SEEN_CAP], and saves. */
    private fun saveSeenMap(map: Map<String, Long>, account: String, token: WalletToken) {
        val kept = trimSeenMap(map, System.currentTimeMillis())
        prefs.edit().putString(seenMapKey(account, token), encodeSeenMap(kept)).remove(seenKey(account, token)).apply()
    }

    private fun rememberSeen(list: List<KusdtBalances.Coin>, account: String, token: WalletToken) {
        val present = synchronized(lock) { coins.values.flatten().map { it.outpointKey } }
        // Known coins still there now are seen again; known coins missing now are kept until
        // [SEEN_TTL_MS] (iOS 46bde0ad, audit 2026-12-01-3 N3: trimming to the coins present now
        // announced a coin again when it came back). Coins not known yet are added only from
        // [list] (a coin waiting for its chat notice stays unknown).
        val next = rememberedSeen(seenMap(account, token).orEmpty(), present, list.map { it.outpointKey }, System.currentTimeMillis())
        saveSeenMap(next, account, token)
    }

    // MARK: Checking while the app is open

    @Volatile private var pollJob: Job? = null

    /** While the app is open and signed in, the balances are checked on every foreground beat
     *  ([com.kachat.app.services.ForegroundBeat]: 30 s on Wi-Fi, 60 s on a metered path, 1.5 s
     *  after the room sweep, so the radio wakes once per beat; iOS 961fc05a, audit 2026-11-25 B4),
     *  so a token that arrives is announced. With Address Activity notifications off, every 5
     *  minutes, so the bell still gets Received kUSDT (iOS 01f71184, owner 2026-11-27); the
     *  screens refresh themselves either way. Started on foreground by KaChatApplication. */
    fun startPolling() {
        // a chat-only account has no kUSDT to show (iOS 5.7)
        if (com.kachat.app.services.ChatOnly.isOn) return
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 1_500L)
                // Signed out: the loop ends rather than waking every beat for nothing; the next
                // foreground starts it again (iOS 961fc05a, audit 2026-11-25 B19).
                if (currentAccount() == null || com.kachat.app.services.ChatOnly.isOn) {
                    pollJob = null
                    return@launch
                }
                if (!notificationHelper.isAppInForeground) continue
                // an account that never held kUSDT, with nothing on its way, is looked at every 5 minutes, not every beat (iOS
                // 75f61141, audit 2026-12-20 B3)
                val mayMove = synchronized(lock) { pendingCoins.isNotEmpty() } || mayHold(WalletToken.KUSDT)
                refreshIfStale(maxAgeMs = pollMaxAgeMs(notificationsEnabled(), mayMove), background = true)
            }
        }
    }

    /** Backgrounded: the poll stops (its lookups need the app open, as on iOS). */
    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    // MARK: Discover

    /**
     * Finds the addresses holding the token: the Chatting Address and the regular spending
     * addresses from the first through 20 past the last one revealed, each looked up (and checked
     * on the node). The furthest one it finds past the revealed ones is revealed, so it stays on
     * the list. Reports each batch as it goes through [progress] (address number checked through,
     * how many hold some so far; called on a background thread). Returns how many hold some.
     */
    suspend fun discoverHoldings(
        token: WalletToken = WalletToken.KUSDT,
        /** Manage kUSDT's Discover: every address and 20 past the last. Otherwise (Wallet's pull, Send Dollars) nothing
         *  goes to Trestly for an account with no kUSDT history on this phone, and only the addresses on the list are
         *  asked about (iOS 1c54aa68 `userAsked`, audit 2026-12-10-6, privacy). */
        userAsked: Boolean = false,
        /** Wallet's pull: for an account with no kUSDT history, the regular addresses holding Kaspa that nothing
         *  watches for kUSDT are asked about once (a kUSDT coin carries Kaspa), and again only when their Kaspa
         *  changed, so new holdings are found without a relaunch; also after the Kaspa Discover running beside it
         *  reveals any (iOS 1c54aa68 `checksKaspaHolders`, audit 2026-12-10-7). */
        checksKaspaHolders: Boolean = true,
        progress: (checking: Int, found: Int) -> Unit = { _, _ -> },
    ): Int {
        if (!userAsked && !mayHold(token)) {
            if (!checksKaspaHolders || token.id != WalletToken.KUSDT.id) return 0
            watchKaspaDiscoverOnce()
            return lookUpUnwatchedKaspaHolders()
        }
        return runLookup { performDiscover(token, if (userAsked) 20 else 0, progress) }
    }

    /** Regular addresses holding Kaspa that the regular look doesn't ask about, by the Kaspa balance they were last
     *  asked about at (this account, this run only; iOS `kaspaHoldersAsked`). Under [lock]. */
    private val kaspaHoldersAsked = HashMap<String, Long>()
    private var kaspaHoldersAccount: String? = null
    /** Until when a Kaspa Discover that finds addresses asks about them too ([kaspaDiscoverFoundAddresses]). */
    @Volatile private var kaspaDiscoverWatchUntil = 0L

    /** Asks Trestly about only the regular addresses holding Kaspa that [pollTargets] leaves out and that weren't
     *  asked about at this balance (iOS 1c54aa68 `lookUpUnwatchedKaspaHolders`). Returns how many hold kUSDT. */
    private suspend fun lookUpUnwatchedKaspaHolders(): Int {
        val account = currentAccount() ?: return 0
        synchronized(lock) {
            if (kaspaHoldersAccount != account) {
                kaspaHoldersAsked.clear()
                kaspaHoldersAccount = account
            }
        }
        val entries = try {
            // balances only: no address is asked about its history here (iOS getSpendingAddressList)
            walletService.get().getSpendingAddressList(probeUsed = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return 0
        }
        if (currentAccount() != account) return 0
        val watched = pollTargets(account).mapTo(HashSet()) { it.address.lowercase() }
        val asked = synchronized(lock) { kaspaHoldersAsked.toMap() }
        val fresh = unwatchedKaspaHolders(
            entries.map { KaspaHolder(it.index, it.address, it.balanceSompi, it.isQuantum, it.balanceUnknown) },
            watched, asked,
        )
        if (fresh.isEmpty()) return 0
        val targets = fresh.map { Target(it.index, it.address) }
        return runLookup {
            // balances not loaded for this account yet: its own first refresh comes first
            if (currentAccount() != account || loadedAccount != account) return@runLookup 0
            val results = try {
                lookUp(targets, tolerant = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return@runLookup 0
            }
            if (currentAccount() != account || loadedAccount != account) return@runLookup 0
            synchronized(lock) {
                if (kaspaHoldersAccount != account) return@runLookup 0
                val answered = results.mapTo(HashSet()) { it.result.address.lowercase() }
                for (holder in fresh) if (holder.address.lowercase() in answered) kaspaHoldersAsked[holder.address.lowercase()] = holder.balanceSompi
            }
            val found = results.filter { it.result.coins.isNotEmpty() }
            if (found.isEmpty()) return@runLookup 0
            // history found, not news: kept quietly, and the regular look covers these addresses from now on
            applyResults(found, WalletToken.KUSDT, merging = true)
            rememberSeen(found.flatMap { it.result.coins }, account, WalletToken.KUSDT)
            _lookupRevision.value += 1
            found.size
        }
    }

    /** The Kaspa Discover a pull runs beside this one may reveal addresses: its "found some" within three minutes
     *  asks about those too, once (iOS 1c54aa68 `watchKaspaDiscoverOnce`). */
    private fun watchKaspaDiscoverOnce() {
        kaspaDiscoverWatchUntil = System.currentTimeMillis() + KASPA_DISCOVER_WATCH_MS
    }

    /** A Kaspa Discover found addresses (WalletViewModel's `discoverSpendingAddresses`, iOS's
     *  `.ownAddressUtxoActivity` with no user info): within the watch a pull armed, they're asked about, once. */
    fun kaspaDiscoverFoundAddresses() {
        val until = kaspaDiscoverWatchUntil
        if (until == 0L) return
        kaspaDiscoverWatchUntil = 0L
        if (System.currentTimeMillis() >= until) return
        scope.launch { runCatching { lookUpUnwatchedKaspaHolders() } }
    }

    /** The signed-in account holds or held [token] as far as this phone knows: balances seen, history, known coins,
     *  addresses Manage kUSDT lists or kUSDT receive addresses handed out (iOS 1c54aa68 `mayHold`). */
    fun mayHold(token: WalletToken = WalletToken.KUSDT): Boolean {
        val account = currentAccount() ?: return false
        if (loadedAccount == account && holdings(token).isNotEmpty()) return true
        if (loadedAccount == account && _activity.value[token.id].orEmpty().isNotEmpty()) return true
        if (!seenOutpoints(account, token).isNullOrEmpty()) return true
        if (listedSpendingIndices(token).isNotEmpty()) return true
        loadReceiveWatchIfNeeded(account)
        return synchronized(lock) { recentReceiveAddresses.isNotEmpty() }
    }

    /** Discover, unless one ran in the last [maxAgeMs] for this account (Send Dollars opens it
     *  every time; once in a while is enough; audit #21). */
    suspend fun discoverIfStale(token: WalletToken = WalletToken.KUSDT, maxAgeMs: Long = 300_000L) {
        val last = lastDiscovered
        if (loadedAccount == currentAccount() && last != null && System.currentTimeMillis() - last < maxAgeMs) return
        // Send Dollars: no Kaspa-holder check (iOS 1c54aa68 `checksKaspaHolders: false`)
        discoverHoldings(token, checksKaspaHolders = false)
    }

    private suspend fun performDiscover(token: WalletToken, lookahead: Int, progress: (Int, Int) -> Unit): Int {
        val account = currentAccount() ?: return 0
        adoptAccount(account)
        _isDiscovering.value = true
        try {
            // the addresses on the list before this sweep: what lands there is news, past them it's history found again
            // (iOS 7612c310, audit 2026-12-08-6 M4)
            val revealedBefore = maxSpendingIndex()
            // 20 unused addresses past the list only when asked from Manage kUSDT (iOS 1c54aa68, audit 2026-12-10-6)
            val last = revealedBefore + lookahead
            val derived = walletManager.deriveSpendingAddresses(0..maxOf(last, 0))
            val targets = arrayListOf(Target(null, account))
            for (index in derived.keys.sorted()) derived[index]?.let { targets += Target(index, it) }
            val results = try {
                // four at a time, like a refresh, reporting as each batch answers; an address that
                // doesn't answer is skipped, not the whole sweep
                lookUp(targets, tolerant = true) { checkedThrough, soFar ->
                    progress(checkedThrough?.let { WalletManager.addressNumber(it) } ?: 0, soFar)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _lastError.value = describe(e)
                return 0
            }
            val failures = lastLookupFailures
            if (failures > 0) Log.i(TAG, "Discover: $failures addresses didn't answer, kept as they were")
            val found = results.count { it.result.coins.isNotEmpty() }
            if (currentAccount() != account) return found
            // Discover runs on every chat's + and Wallet's pull: what landed on an address already on the list is news,
            // announced as a refresh would. Quiet: the account's first look on this phone, and coins past the list
            // (history found again) (iOS 7612c310, audit 2026-12-08-6 M4).
            val knownBefore = seenOutpoints(account, token)
            val quiet = results.filter { discoverIsQuiet(knownBefore != null, it.spendingIndex, revealedBefore) }
            rememberSeen(quiet.flatMap { it.result.coins }, account, token)
            val previous = synchronized(lock) { coins }
            // the furthest address holding some goes on the list: exactly that slot, for the account
            // the sweep was for (the ones between stay hidden), and the account checked again after
            val furthest = results.filter { it.result.coins.isNotEmpty() }.mapNotNull { it.spendingIndex }.maxOrNull()
            if (furthest != null && furthest > maxSpendingIndex()) walletManager.revealSpendingAddress(account, furthest)
            if (currentAccount() != account) return found
            applyResults(results, token, merging = true)
            if (knownBefore != null) {
                announceNewCoins(previous, account, token)
                if (currentAccount() != account) return found
            } else {
                rememberSeen(results.flatMap { it.result.coins }, account, token)
            }
            _lastError.value = null
            _lookupRevision.value += 1
            // an address that didn't answer leaves the sweep incomplete: balances aren't "known", and the next look asks
            // again (iOS 7612c310, audit 2026-12-08-6 M5)
            if (failures > 0) return found
            lastRefreshed = System.currentTimeMillis()
            lastDiscovered = System.currentTimeMillis()
            return found
        } finally {
            _isDiscovering.value = false
        }
    }

    /**
     * An account removed from this phone (Delete Account and the other removals): its token
     * history, known coins and Address Visibility choices go, and so do the balances in memory if
     * they're that account's (iOS `forgetLocalData(account:)`, called from
     * `WalletManager.removeLocalData`).
     */
    fun forgetLocalData(account: String) {
        val editor = prefs.edit()
        for (token in tokens) for (kind in listOf("activity", "seen", "seenmap", "hidden", "shown", "receivewatch")) editor.remove("token_${kind}_${token.id}_$account")
        // a history set aside as unreadable goes with the account too (iOS 47463893)
        for (token in tokens) editor.remove(com.kachat.app.util.SavedJsonList.asideKey(activityKey(account, token)))
        editor.apply()
        // What Trestly's code kept for each spending address's key (liquidity positions, followed
        // trades): read now, while the account's derived-address cache still exists (iOS
        // `removeLocalData`; the chatting address's key goes in AccountFeatureCleanup).
        try {
            val owners = walletManager.cachedSpendingAddresses(account)
                .mapNotNull { address -> Kusdt.schnorrOwner(address)?.let { Kusdt.hex(it) } }
            if (owners.isNotEmpty()) storeRelay.get().forget(owners)
        } catch (e: Exception) {
            Log.w(TAG, "Trestly store not cleared for the spending addresses: ${e.javaClass.simpleName}")
        }
        var clearHoldings = false
        var clearActivity = false
        synchronized(lock) {
            if (loadedAccount == account) {
                coins = emptyMap()
                pendingCoins = emptyList()
                loadedAccount = null
                lastRefreshed = null
                clearHoldings = true
            }
            if (activityAccount == account) {
                activityAccount = null
                activityUnreadable = emptyMap()
                clearActivity = true
            }
            if (recentReceiveAccount == account) {
                recentReceiveAddresses.clear()
                recentReceiveAccount = null
            }
        }
        if (clearHoldings) _holdings.value = emptyMap()
        if (clearActivity) _activity.value = emptyMap()
    }

    /** Whether [account] ever had [token] on this phone, by what's saved here (iOS 3404f8b7 `hasEverHeld`): nothing is
     *  asked, so a signed-out account's answer works too. */
    fun hasEverHeld(account: String, token: WalletToken): Boolean =
        com.kachat.app.util.KaspaNetwork.accountAddressVariants(account).any { address ->
            // "[]" and "{}" are none
            runCatching { prefs.getString(activityKey(address, token), null) }.getOrNull().orEmpty().length > 2 ||
                runCatching { prefs.getString(seenMapKey(address, token), null) }.getOrNull().orEmpty().length > 2 ||
                runCatching { prefs.getStringSet(seenKey(address, token), null) }.getOrNull().orEmpty().isNotEmpty()
        }

    // MARK: History (kept on this phone)

    /** Trestly's API keeps no history and a token coin never sits at your own address, so the
     *  history is what this phone saw: its sends and Combine Coins ([noteSent]), and kUSDT received
     *  from others ([announceNewCoins]), newest first, per account and token, 300 at most. */
    fun activity(token: WalletToken = WalletToken.KUSDT): List<TokenActivity> {
        currentAccount()?.let { loadActivityIfNeeded(it) }
        return _activity.value[token.id].orEmpty()
    }

    /** One address's activity: its page's history. */
    fun activity(token: WalletToken, holding: TokenHolding): List<TokenActivity> =
        activity(token).filter { it.holdingId == holding.id }

    private fun activityKey(account: String, token: WalletToken) = "token_activity_${token.id}_$account"

    /** The signed-in account's history entries this build couldn't read, by token id, written back as they were. */
    @Volatile private var activityUnreadable: Map<String, List<com.google.gson.JsonElement>> = emptyMap()

    /** One token's saved history, one entry at a time (iOS 47463893 `SavedList`, audit 2026-12-17-2): an entry this
     *  build can't read is kept for the next save, never written over, and a saved text that isn't a list is copied
     *  aside once (`<key>_unreadable`) and reads as empty. */
    private fun readActivity(key: String): com.kachat.app.util.SavedJsonList.Read<TokenActivity> {
        val raw = runCatching { prefs.getString(key, null) }.getOrNull()
        val read = parseActivity(raw)
        if (read.notAList) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(key)
            if (!prefs.contains(aside)) prefs.edit().putString(aside, raw).apply()
            Log.w(TAG, "Token history unreadable: kept aside")
        }
        return read
    }

    /** The account's saved history, read once per account. */
    private fun loadActivityIfNeeded(account: String) {
        // whose it is and what it is change together: a row recorded in between would go on the last account's list
        synchronized(lock) {
            if (activityAccount == account) return
            val loaded = HashMap<String, List<TokenActivity>>()
            val unreadable = HashMap<String, List<com.google.gson.JsonElement>>()
            for (token in tokens) {
                val read = readActivity(activityKey(account, token))
                if (read.items.isNotEmpty()) loaded[token.id] = read.items
                if (read.unreadable.isNotEmpty()) unreadable[token.id] = read.unreadable
            }
            activityAccount = account
            activityUnreadable = unreadable
            _activity.value = loaded
        }
    }

    private fun record(row: TokenActivity, token: WalletToken, account: String) {
        // Another account's row (a trade or send that outlived a switch) goes only in its saved
        // history: loading it here showed it on the account signed in (iOS bf7867f7, audit 2026-12-07 L17).
        if (!isShownAccount(account)) {
            synchronized(lock) {
                val key = activityKey(account, token)
                val saved = readActivity(key)
                prefs.edit().putString(key, com.kachat.app.util.SavedJsonList.keeping(encodeActivity(insertedActivity(saved.items, row)), saved.unreadable)).apply()
            }
            return
        }
        loadActivityIfNeeded(account)
        val rows = synchronized(lock) {
            val capped = insertedActivity(_activity.value[token.id].orEmpty(), row)
            _activity.value = _activity.value + (token.id to capped)
            capped
        }
        prefs.edit().putString(
            activityKey(account, token),
            com.kachat.app.util.SavedJsonList.keeping(encodeActivity(rows), activityUnreadable[token.id].orEmpty()),
        ).apply()
    }

    /** Runs [block] on this object's scope: work that must outlive the screen that started it
     *  (TokenViewModel's wait for a "Not confirmed" send to land). */
    fun launchDetached(block: suspend () -> Unit): Job = scope.launch { block() }

    // MARK: Fresh receive addresses

    /** A brand-new regular address to receive on: the next legacy slot, never revealed, funded or
     *  handed out. Derived only; [revealFreshReceiveAddress] puts it on the list once it's copied
     *  or shared. Derives.
     *
     *  Held for [purpose] (iOS e0ecf6ec, audit 2026-11-29): the Receive QR, a swap's payout,
     *  Generate and the other screens showing a fresh address skip it, so two of them never give
     *  out the same address. The same screen opened again gets the same one while it's still
     *  unrevealed. [releaseFreshReceiveAddress] lets it go when the screen closes without handing
     *  it out. */
    fun freshReceiveAddress(purpose: WalletManager.FreshSlotPurpose): Pair<Int, String>? {
        // past every revealed slot, and never one already holding a token (it isn't fresh)
        val taken = tokens.flatMap { holdings(it) }.mapNotNull { it.spendingIndex }.toMutableSet()
        // one this session already knows was used elsewhere is passed over; the one held is checked on chain in the
        // background, and passed over for next time if it was (iOS 7d3fc478, audit 2026-12-08 L16)
        repeat(20) {
            val index = walletManager.holdFreshRegularIndex(purpose, excluding = taken) ?: return null
            val address = walletManager.deriveSpendingAddresses(listOf(index))[index] ?: return null
            if (walletService.get().cachedSpendingAddressUsedState(address) == true) {
                taken += index
                return@repeat
            }
            val owner = currentAccount()
            scope.launch {
                if (walletService.get().spendingAddressUsedState(address) != true) return@launch
                walletManager.passOverUsedFreshSlot(index, owner)
                // the screen showing it asks again, unless it already gave it out (audit 2026-12-08-2 L13)
                if (currentAccount() != owner) return@launch
                _freshSlotPassedOver.tryEmit(purpose to index)
            }
            return index to address
        }
        return null
    }

    private val _freshSlotPassedOver = kotlinx.coroutines.flow.MutableSharedFlow<Pair<WalletManager.FreshSlotPurpose, Int>>(extraBufferCapacity = 8)
    /** A fresh address a screen shows ([freshReceiveAddress]) was found used on chain: that screen asks again
     *  (iOS 7d3fc478 `.freshSlotPassedOver`, audit 2026-12-08-2 L13). */
    val freshSlotPassedOver: kotlinx.coroutines.flow.SharedFlow<Pair<WalletManager.FreshSlotPurpose, Int>> = _freshSlotPassedOver

    /** The screen showing [purpose]'s fresh address closed without handing it out. */
    fun releaseFreshReceiveAddress(purpose: WalletManager.FreshSlotPurpose) = walletManager.releaseFreshRegularIndex(purpose)

    /** Generate New Address (kUSDT Actions): the next unused regular address, revealed (so it's on
     *  Manage Addresses' list and watched) and checked on in Manage kUSDT's list, though it holds
     *  nothing yet. Answers its number ("#5"), or null if no address could be derived. */
    suspend fun generateFreshAddress(token: WalletToken = WalletToken.KUSDT): Int? {
        // past every slot handed out elsewhere (a Receive QR, a card buy shown), never revealed
        // (iOS e0ecf6ec); checked on chain, as every fresh hand-out is: one used elsewhere is passed over, and held
        // while it's checked, so nothing else hands it out meanwhile (iOS 7d3fc478, audit 2026-12-08 L16, 2026-12-08-2
        // L16)
        val owner = currentAccount() ?: return null
        val taken = kotlinx.coroutines.withContext(Dispatchers.Default) {
            tokens.flatMap { holdings(it) }.mapNotNull { it.spendingIndex }.toSet()
        }
        val index = walletManager.checkedFreshRegularIndex(WalletManager.FreshSlotPurpose.KUSDT_GENERATE, excluding = taken) {
            walletService.get().freshAddressUsedState(it) // iOS f4e704f4
        } ?: return null
        if (currentAccount() != owner) return null
        kotlinx.coroutines.withContext(Dispatchers.Default) {
            walletManager.deriveSpendingAddresses(listOf(index))[index]
        } ?: return null
        // made on purpose: on both lists at once, empty as it is (iOS 09c9e601), and given out (iOS 7d3fc478, audit
        // 2026-12-08-3 M14)
        walletManager.noteIndexHandedOut(index, owner)
        revealFreshReceiveAddress(index, shown = true)
        setShownEmptyIndices(shownEmptyIndices(token) + index, token)
        return WalletManager.addressNumber(index)
    }

    /**
     * The fresh receive address is revealed (so it's watched) once it's handed out: up to that slot
     * (a fresh address can skip one already holding a token, or one handed out elsewhere, which
     * stays hidden as a waiting receive address; iOS e0ecf6ec `extendRegularChain`). While it waits
     * for its first payment it stays off Manage Addresses (iOS 09c9e601, owner 2026-11-28): it
     * shows there once it holds Kaspa, or kUSDT (then it's on Manage kUSDT's list, which Manage
     * Addresses always shows). [shown]: made on purpose (Generate New Address), listed at once.
     * Only a slot handed out now is hidden: one picked from the list (a card buy's Choose an
     * Address) stays as it was (audit 2026-11-28 M4).
     */
    suspend fun revealFreshReceiveAddress(index: Int, shown: Boolean = false) {
        val account = currentAccount() ?: return
        val newlyRevealed = index > maxSpendingIndex()
        walletManager.extendRegularChain(index, owner = account)
        if (currentAccount() != account) return
        // given out: never handed out as fresh again, however Discover or a hide left it (iOS 7d3fc478, audit
        // 2026-12-08-3 L13)
        walletManager.noteIndexHandedOut(index, account)
        val hide = hidesFreshReceiveAddress(
            shown = shown,
            newlyRevealed = newlyRevealed,
            revealed = index <= maxSpendingIndex(),
            holdsKusdt = holdings(WalletToken.KUSDT).any { it.spendingIndex == index },
            sameAccount = currentAccount() == account,
        )
        if (hide) walletManager.hideWaitingReceiveAddress(account, index)
    }


    // Last in the class: every property above is initialised before the collector can run.
    init {
        // The poll ends when the account signs out (B19); the next sign-in while the app is open
        // starts it again, as iOS's MainTabView does.
        scope.launch {
            walletManager.signedInAddressFlow.collect { address ->
                // signed out it stops now: the account may come back as chat only (iOS 5.7 `changeKind`)
                if (address == null) stopPolling() else if (notificationHelper.isAppInForeground) startPolling()
            }
        }
    }

    companion object {
        private const val TAG = "kUSDT"
        private const val PREFS_NAME = "kachat_tokens"
        private const val ACTIVITY_CAP = 300
        /** How long a pull's Kaspa Discover may still ask about what it finds (iOS: three minutes). */
        private const val KASPA_DISCOVER_WATCH_MS = 180_000L

        /** A regular address and its Kaspa, as Manage Addresses read it. */
        internal data class KaspaHolder(
            val index: Int,
            val address: String,
            val balanceSompi: Long,
            val isQuantum: Boolean = false,
            val balanceUnknown: Boolean = false,
        )

        /** The addresses an account with no kUSDT history asks Trestly about (iOS 1c54aa68
         *  `lookUpUnwatchedKaspaHolders`): regular (not quantum) ones known to hold Kaspa, that the regular look
         *  ([watched], lowercase) leaves out, and not already asked about at this balance ([asked], lowercase). */
        internal fun unwatchedKaspaHolders(entries: List<KaspaHolder>, watched: Set<String>, asked: Map<String, Long>): List<KaspaHolder> =
            entries.filter { entry ->
                val key = entry.address.lowercase()
                !entry.isQuantum && !entry.balanceUnknown && entry.balanceSompi > 0 && key !in watched && asked[key] != entry.balanceSompi
            }

        /** [row] into [rows]: the same id replaced, newest first, at most [ACTIVITY_CAP] (iOS bf7867f7 `insert`). */
        internal fun insertedActivity(rows: List<TokenActivity>, row: TokenActivity): List<TokenActivity> {
            val list = rows.filterNot { it.id == row.id }.toMutableList()
            list.add(0, row)
            list.sortByDescending { it.date }
            return list.take(ACTIVITY_CAP)
        }

        /** The account a trade's or send's rows go in: [startAccount] (the one it started on), in the signed-in
         *  account's own spelling when it's that one; [current] when not known (iOS bf7867f7 `historyAccount`). */
        internal fun historyAccountFor(startAccount: String?, current: String?): String? {
            if (startAccount == null) return current
            if (current != null && current.equals(startAccount, ignoreCase = true)) return current
            return startAccount
        }

        internal const val POLL_INTERVAL_MS = 30_000L
        /** The poll's refreshIfStale(maxAge: 25) on iOS. */
        internal const val POLL_MAX_AGE_MS = 25_000L
        /** With Address Activity off: iOS 01f71184 `refreshIfStale(maxAge: 290)`, about every 5 minutes. */
        internal const val QUIET_POLL_MAX_AGE_MS = 290_000L

        /** [holdingsKnown]: refreshed at least once, and for the account signed in now (iOS
         *  4ada9c85: `lastRefreshed != nil && loadedAccount == currentWallet?.publicAddress`). */
        internal fun holdingsKnown(lastRefreshed: Long?, loadedAccount: String?, currentAccount: String?): Boolean =
            lastRefreshed != null && loadedAccount == currentAccount

        /** How stale the balances may be before the poll looks again. */
        internal fun pollMaxAgeMs(notificationsOn: Boolean, mayMove: Boolean = true): Long =
            if (notificationsOn && mayMove) POLL_MAX_AGE_MS else QUIET_POLL_MAX_AGE_MS

        /** How long a new coin on the Chatting Address waits for its chat notice before the
         *  wallet announces it itself (iOS `TokenWallet.noticeWait`, 120 s). */
        internal const val NOTICE_WAIT_MS = 120_000L

        /** Whether [revealFreshReceiveAddress] hides the address it handed out while it waits for
         *  its first payment (iOS 09c9e601, audit 2026-11-28 M4; release audit 2026-11-29 R6-L5):
         *  not made on purpose ([shown]), revealed just now ([newlyRevealed]) and actually reached
         *  ([revealed]), no kUSDT on it, and still the account it was revealed on. */
        internal fun hidesFreshReceiveAddress(
            shown: Boolean,
            newlyRevealed: Boolean,
            revealed: Boolean,
            holdsKusdt: Boolean,
            sameAccount: Boolean,
        ): Boolean = !shown && newlyRevealed && revealed && !holdsKusdt && sameAccount

        /** Whether a coin first seen at [firstSeenMs] (null: not one that waits) is still held for
         *  its chat notice at [nowMs]. */
        internal fun shouldHoldForNotice(firstSeenMs: Long?, nowMs: Long): Boolean =
            firstSeenMs != null && nowMs - firstSeenMs < NOTICE_WAIT_MS
        private const val WEEK_MS = 7 * 86_400_000L

        /** How old a received coin may be and still ring: Trestly lists new coins late, and a coin
         *  on the Chatting Address waits up to [NOTICE_WAIT_MS] for its chat notice, so wider than
         *  the chats' 3 minutes (iOS 961fc05a `ringWindow`). */
        internal const val RING_WINDOW_MS = 6 * 60_000L

        /** Whether a coin made at [atMs] (null: unknown, so now) still rings at [nowMs]. */
        internal fun isWithinRingWindow(atMs: Long?, nowMs: Long): Boolean =
            atMs == null || nowMs - atMs <= RING_WINDOW_MS

        /** How long a known coin is remembered after it was last seen (iOS 46bde0ad `seenTTL`,
         *  audit 2026-12-01-3 N3): a coin that drops out of one refresh (a lagging node, Trestly
         *  listing late) and comes back isn't new. Kept that long, and at most [SEEN_CAP]. */
        internal const val SEEN_TTL_MS = 4 * 86_400_000L
        internal const val SEEN_CAP = 2000

        /** A holding id's spending index ("s3" -> 3); null for the Chatting Address. */
        internal fun holdingIndex(id: String): Int? =
            if (id.startsWith("s")) id.drop(1).toIntOrNull() else null

        /** Whether Discover learns an address's coins quietly, never announcing them (iOS 7612c310, audit 2026-12-08-6
         *  M4): on the account's first look on this phone ([lookedBefore] false), or on an address past the ones on the
         *  list before the sweep ([revealedBefore]; history found again). The Chatting Address ([spendingIndex] null) and
         *  the listed ones announce what's new. Pure, for tests. */
        internal fun discoverIsQuiet(lookedBefore: Boolean, spendingIndex: Int?, revealedBefore: Int): Boolean =
            !lookedBefore || (spendingIndex ?: -1) > revealedBefore

        /** [map] without what wasn't seen within [SEEN_TTL_MS] of [nowMs], cut to the newest
         *  [SEEN_CAP] (iOS 46bde0ad `saveSeenMap`). Pure, for tests. */
        internal fun trimSeenMap(map: Map<String, Long>, nowMs: Long, cap: Int = SEEN_CAP): Map<String, Long> {
            val cutoff = nowMs - SEEN_TTL_MS
            val kept = map.filterValues { it >= cutoff }
            if (kept.size <= cap) return kept
            return kept.entries.sortedByDescending { it.value }.take(cap).associate { it.key to it.value }
        }

        /** The known coins after a look (iOS 46bde0ad `rememberSeen`): known ones in [present] are
         *  seen again at [nowMs], known ones missing are kept as they were (until the TTL), and
         *  [added] become known. A coin present but not known and not in [added] stays unknown.
         *  Pure, for tests. */
        internal fun rememberedSeen(known: Map<String, Long>, present: Collection<String>, added: Collection<String>, nowMs: Long): Map<String, Long> {
            val next = HashMap(known)
            for (outpoint in present) if (outpoint in next) next[outpoint] = nowMs
            for (outpoint in added) next[outpoint] = nowMs
            return next
        }

        internal fun encodeSeenMap(map: Map<String, Long>): String {
            val json = JSONObject()
            for ((outpoint, at) in map) json.put(outpoint, at)
            return json.toString()
        }

        /** Null when it can't be read: treated as no first look yet (it only learns). */
        internal fun decodeSeenMap(raw: String): Map<String, Long>? = try {
            val json = JSONObject(raw)
            val out = HashMap<String, Long>()
            for (outpoint in json.keys()) out[outpoint] = json.optLong(outpoint, 0L)
            out
        } catch (e: Exception) {
            null
        }

        /** A short, stable hash (FNV-1a, 64-bit) for notification ids (iOS 46bde0ad `stableHash`). */
        internal fun stableHash(text: String): String {
            var hash = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
            for (byte in text.toByteArray(Charsets.UTF_8)) {
                hash = hash xor (byte.toLong() and 0xffL)
                hash *= 0x100000001b3L
            }
            return java.lang.Long.toUnsignedString(hash, 16)
        }

        /** A received notice's id: the same coins always make the same id (iOS 46bde0ad, audit
         *  2026-12-01-3 N3). */
        internal fun receivedNoticeId(tokenId: String, outpoints: List<String>): String =
            "token-received-$tokenId-${stableHash(outpoints.sorted().joinToString(","))}"

        /** When a swap's coins are looked for again, seconds apart (iOS `followTrade`). */
        private val TRADE_FOLLOW_SECONDS = listOf(3L, 4L, 6L, 8L, 10L, 15L, 20L, 30L)

        internal fun encodeReceiveWatch(map: Map<String, Long>): String =
            map.entries.joinToString(",") { "${it.key}=${it.value}" }

        internal fun decodeReceiveWatch(raw: String?): Map<String, Long> =
            raw.orEmpty().split(',').mapNotNull { entry ->
                val at = entry.indexOf('=')
                if (at <= 0) null else entry.substring(0, at) to (entry.substring(at + 1).toLongOrNull() ?: return@mapNotNull null)
            }.toMap()

        /** [NotificationHelper.showAddressActivity]'s `kind` for a "Received kUSDT" notification:
         *  its tap opens Manage kUSDT on the Wallet tab (iOS `TokenWallet.notificationThread`). */
        const val NOTIFICATION_KIND = "token"

        /** The Notifications list's source for a token received (iOS `Entry.Source.token`); the
         *  row's targetId is the token's id. */
        const val NOTIFICATION_SOURCE = "token"

        internal fun encodeActivity(rows: List<TokenActivity>): String {
            val array = JSONArray()
            for (r in rows) {
                val o = JSONObject().put("id", r.id).put("kind", r.kind).put("units", r.units)
                    .put("counterparty", r.counterparty).put("date", r.date).put("pending", r.pending)
                    .put("holdingId", r.holdingId)
                r.fee?.let { o.put("fee", it) }
                array.put(o)
            }
            return array.toString()
        }

        /** The saved text entry by entry; one without an id or kind is unreadable. Pure, for the tests. */
        internal fun parseActivity(raw: String?): com.kachat.app.util.SavedJsonList.Read<TokenActivity> =
            com.kachat.app.util.SavedJsonList.read(raw) { element ->
                val o = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@read null
                fun str(name: String): String? = o.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                fun num(name: String): Long? = o.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asLong
                val id = str("id")?.takeIf { it.isNotEmpty() } ?: return@read null
                val kind = str("kind")?.takeIf { it.isNotEmpty() } ?: return@read null
                TokenActivity(
                    id = id, kind = kind, units = num("units") ?: 0L, counterparty = str("counterparty").orEmpty(),
                    date = num("date") ?: 0L,
                    pending = o.get("pending")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isBoolean }?.asBoolean ?: false,
                    holdingId = str("holdingId") ?: TokenHolding.CHATTING_ID,
                    fee = num("fee"),
                )
            }

        internal fun decodeActivity(json: String): List<TokenActivity> {
            val array = try { JSONArray(json) } catch (e: Exception) { return emptyList() }
            val out = ArrayList<TokenActivity>()
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("id").takeIf { it.isNotEmpty() } ?: continue
                val kind = o.optString("kind").takeIf { it.isNotEmpty() } ?: continue
                out += TokenActivity(
                    id = id, kind = kind, units = o.optLong("units"), counterparty = o.optString("counterparty"),
                    date = o.optLong("date"), pending = o.optBoolean("pending"),
                    holdingId = o.optString("holdingId", TokenHolding.CHATTING_ID),
                    fee = if (o.has("fee")) o.optLong("fee") else null,
                )
            }
            return out
        }
    }
}
