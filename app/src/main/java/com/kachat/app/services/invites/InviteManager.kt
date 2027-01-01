package com.kachat.app.services.invites

import android.content.Context
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.services.AddressActivityNotifier
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.covenants.ContractSpend
import com.kachat.app.services.covenants.CovenantKeys
import com.kachat.app.services.covenants.CovenantNetwork
import com.kachat.app.services.covenants.CovenantOwners
import com.kachat.app.services.covenants.CovenantStore
import com.kachat.app.services.covenants.GiftLinkWatch
import com.kachat.app.services.covenants.GiftLinkWatchRules
import com.kachat.app.services.covenants.KaspaGiftState
import com.kachat.app.services.covenants.KaspaGiftStorage
import com.kachat.app.services.covenants.OwnCovenants
import com.kachat.app.services.covenants.WaitingPeriodStorage
import com.kachat.app.services.covenants.coinName
import com.kachat.app.services.covenants.covenantText
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatExpiredNamesModel
import com.kachat.app.services.kachatnames.KachatNamesActions
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.services.kachatnames.NameFields
import com.kachat.app.services.kachatnames.NameRecord
import com.kachat.app.services.kachatnames.Outpoint
import com.kachat.app.services.kachatnames.Utxo
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Invites for the signed-in account: how many are free, making one, opening one, and sending back the ones nobody
 * opened (iOS 7e0a520b `InviteManager`). Everything shown is what the network says; what's saved here only remembers
 * which links were made.
 *
 * The iPhone's is on the main actor; this one runs everything on one thread of its own ([serial]), so its state is only
 * ever changed by one thing at a time and the code reads as the iPhone's does. The flows follow the signed-in account by
 * themselves. [make], [keep], [open], [cancel] and [run] go on to their end whatever happens to the screen that asked.
 */
@Singleton
class InviteManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val namesService: dagger.Lazy<KachatNamesService>,
    private val namesRegistry: dagger.Lazy<KachatNamesRegistry>,
    private val namesActions: dagger.Lazy<KachatNamesActions>,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    private val walletService: dagger.Lazy<WalletService>,
    private val expiredNames: dagger.Lazy<KachatExpiredNamesModel>,
    /** Opened notices (iOS d866f750 `GiftLinkWatch`). */
    private val giftLinkWatch: dagger.Lazy<GiftLinkWatch>,
    /** The invite in the inviter's chat (iOS 0e2946a6). */
    private val giftRequestChat: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestChat>,
) {
    /** A link this account made. Times in milliseconds since 1970. */
    data class Made(
        /** The saved coin it was made from, "txid:index": with the words, all it takes to make the link again. */
        val coin: String,
        val address: String,
        val createdAt: Long = System.currentTimeMillis(),
        val txId: String? = null,
        val checks: Int = 0,
    ) {
        val id: String get() = address
    }

    /** A username of this account's and how many invites it has earned. */
    data class Earner(
        val record: NameRecord,
        val count: Int,
        /** When it earns the next one, in milliseconds since 1970; null at five, and for one that can't. */
        val next: Long?,
    ) {
        val id: String get() = record.name
    }

    enum class Failure { SIGNED_OUT, NONE_READY, POT_LOW, SLOW, GONE, OWN, OPENED_ONE, NOT_NEW }

    /** What a link's history says took its Kaspa (iOS f5def5c8 `LinkSpend`). */
    sealed class LinkSpend {
        data class Found(val spend: TransactionResponse) : LinkSpend()

        /** Read to its start: nothing took its Kaspa. */
        data object NoSpend : LinkSpend()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serial: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + serial + StartupSafety.logOnlyHandler(TAG))

    private val _potSompi = MutableStateFlow<Long?>(null)

    /** In the pot; null until the network said. */
    val potSompi: StateFlow<Long?> = _potSompi.asStateFlow()

    private val _earners = MutableStateFlow<List<Earner>>(emptyList())
    val earners: StateFlow<List<Earner>> = _earners.asStateFlow()

    private val _savedCount = MutableStateFlow(0)

    /** Taken out of the pot and not given away yet. */
    val savedCount: StateFlow<Int> = _savedCount.asStateFlow()

    private val _made = MutableStateFlow<List<Made>>(emptyList())
    val made: StateFlow<List<Made>> = _made.asStateFlow()

    private val _states = MutableStateFlow<Map<String, KaspaGiftState>>(emptyMap())

    /** What's known of each link, by its address (iOS `KaspaGiftManager.State`, here [KaspaGiftState]); [state] reads it. */
    val states: StateFlow<Map<String, KaspaGiftState>> = _states.asStateFlow()

    private val _isLoaded = MutableStateFlow(false)

    /** Everything above has been read at least once for this account. */
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _isMaking = MutableStateFlow(false)
    val isMaking: StateFlow<Boolean> = _isMaking.asStateFlow()

    private val _working = MutableStateFlow<Set<String>>(emptySet())

    /** Link addresses being opened or sent back. */
    val working: StateFlow<Set<String>> = _working.asStateFlow()

    private val _openedHere = MutableStateFlow<Set<String>>(emptySet())

    /** Opened by this account on this phone. */
    val openedHere: StateFlow<Set<String>> = _openedHere.asStateFlow()

    /** Opened, or tried, on this phone by this account (iOS f5def5c8 `tried`). */
    private var triedLinks: Set<String> = emptySet()

    /** The link being opened on this phone right now, by any account: claimed before [openNow] first waits and given up
     *  when it fails, so two quick opens (two taps, two screens) can't both pass the one-per-phone check. Never reset
     *  (iOS f5def5c8 `openingLink`). */
    private var openingLink: String? = null

    /** Why Keep Them didn't (`InviteKeepNote`): the screens set it, as on the iPhone. */
    val keepProblem = MutableStateFlow<String?>(null)

    private val prefs by lazy { CovenantStore.prefs(context) }

    @Volatile private var account: String? = null
    @Volatile private var over: Map<String, String> = emptyMap()

    /** What this phone just spent or sent, until every node shows it. */
    private val spent = HashMap<String, Long>()

    private class JustSent(val state: KaspaGiftState, val at: Long)

    private val justSent = HashMap<String, JustSent>()
    private var runningFor: String? = null
    private var loadingFor: String? = null

    /** Links whose Kaspa was seen gone before the history showed the spend, followed once (iOS 68c27b0d `followedGone`).
     *  Guarded by itself. */
    private val followedGone = HashSet<String>()

    /** Links whose opening spend reached the node in this open (iOS 7d3fc478 `submitted`, audit 2026-12-08-2 M10): a gone
     *  after that keeps the mark, a gone before it is someone else's. */
    private val submitted: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** This account's usernames: they rarely change, only their coins' age does. */
    private var names: Pair<Long, List<NameFields>>? = null
    private var savedLookedAt: Long? = null

    /** What the book holds once what was just sent is in a block: a look at the nodes before that finds less. */
    private var expectedSaved: Pair<Int, Long>? = null
    @Volatile private var ownsUsername = false

    /** The signed-in account's data was just deleted: nothing of it is written back while it leaves. */
    @Volatile private var isDeleted = false

    /** Ready to give: the ones saved, and what usernames have earned since. */
    val readyCount: Int get() = _savedCount.value + _earners.value.sumOf { it.count }

    /** When the next one comes, in milliseconds since 1970. */
    val nextDate: Long? get() = _earners.value.mapNotNull { it.next }.minOrNull()
    val hasUsername: Boolean get() = ownsUsername || _earners.value.isNotEmpty()

    /** The links that still exist, the newest first. */
    val sent: List<Made> get() = _made.value.filter { it.txId != null }.sortedByDescending { it.createdAt }

    // This account's own

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value

    /** Log Out or a switch: nothing of the last account stays. */
    fun reset() {
        scope.launch { resetNow() }
    }

    /** Saved invites this build couldn't read, written back unchanged on every save (iOS 1c54aa68, audit 2026-12-10-3 M1). */
    private var unreadableMade: List<com.google.gson.JsonElement> = emptyList()

    private fun resetNow() {
        account = null
        unreadableMade = emptyList()
        namesSeen = null
        discoveryOwed = null
        owedLook?.cancel()
        owedLook = null
        _potSompi.value = null
        _earners.value = emptyList()
        _savedCount.value = 0
        _made.value = emptyList()
        _states.value = emptyMap()
        _isLoaded.value = false
        _isMaking.value = false
        _working.value = emptySet()
        _openedHere.value = emptySet()
        triedLinks = emptySet()
        over = emptyMap()
        spent.clear()
        justSent.clear()
        names = null
        savedLookedAt = null
        expectedSaved = null
        // the last account's forced look and running discovery (iOS 7612c310, audit 2026-12-08-6 L25)
        forcedLookAt = null
        discoveringFor = null
        ownsUsername = false
        _isOwner.value = null
        ownerCheck = null
        refreshedAt = null
    }

    /** The signed-in account's own, read again after a switch. */
    fun load() {
        scope.launch { loadNow() }
    }

    private fun loadNow() {
        val current = signedIn()
        if (current == account) return
        resetNow()
        isDeleted = false
        account = current
        if (current == null) return
        // Audit 2026-12-05 M2: invites made from this account's earlier Chatting Addresses too, each still under its own
        val owners = owners(current)
        // entry by entry: one invite this build can't read no longer empties the list for the next save; this account's
        // own are written back unchanged (iOS 1c54aa68, audit 2026-12-10-3 M1)
        val ownText = prefs.getString(madeKey(current), null)
        val ownRead = readMade(ownText)
        if (ownRead.notAList && ownText != null) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(madeKey(current))
            if (!prefs.contains(aside)) prefs.edit().putString(aside, ownText).apply()
        }
        unreadableMade = ownRead.unreadable
        _made.value = CovenantOwners.mergeMade(owners.map { if (it == current) ownRead.items else decodeMade(prefs.getString(madeKey(it), null)) })
        over = CovenantOwners.mergeTexts(owners.map { WaitingPeriodStorage.decodeTexts(prefs.getString(overKey(it), null)) })
        _openedHere.value = owners.flatMap { KaspaGiftStorage.decodeNames(prefs.getString(openedKey(it), null)) }.toSet()
        triedLinks = KaspaGiftStorage.decodeNames(prefs.getString(triedKey(current), null)).toSet() + _openedHere.value
        OwnCovenants.setInvites(potAddress)
        // this account's waiting links to the push service (iOS d866f750: its registration reads them on a switch)
        giftLinkWatch.get().changed()
    }

    /** [now]: on disk before it returns (a link is written down before its Kaspa moves). */
    private fun save(now: Boolean = false) {
        val account = account ?: return
        if (isDeleted) return
        val editor = prefs.edit()
            .putString(madeKey(account), com.kachat.app.util.SavedJsonList.keeping(encodeMade(_made.value), unreadableMade))
            .putString(overKey(account), WaitingPeriodStorage.encodeTexts(over))
        if (now) editor.commit() else editor.apply()
        giftLinkWatch.get().changed()
    }

    /** Made and not yet opened or back: the push service watches these ([GiftLinkWatch], iOS d866f750). Every Chatting
     *  Address's invites of this account's (audit 2026-12-05 M2). Loaded first, and newest first (audit 2026-12-05-2 L10):
     *  before this account's are read, none (another account's never), and its load sends them once it has them. */
    val waitingAddresses: List<String>
        get() {
            if (account == null || account != signedIn()) {
                load()
                return emptyList()
            }
            val ended = over
            return _made.value.filter { ended[it.address] == null }.sortedByDescending { it.createdAt }.map { it.address.lowercase() }
        }

    /** When each link goes back to the pot by itself (address -> epoch ms), for the push handler's words: canceled before then,
     *  "Nobody opened your invite" after (iOS 03fbc59c). None while another account's are loaded, as [waitingAddresses]. */
    val linkEnds: Map<String, Long>
        get() {
            if (account == null || account != signedIn()) {
                load()
                return emptyMap()
            }
            val life = contracts.linkBack
            // the first of two at one address counts, as on iPhone
            return _made.value.asReversed().associate {
                it.address.lowercase() to com.kachat.app.services.covenants.GiftLinkWatchRules.inviteEndsAt(it.createdAt, life)
            }
        }

    /** Delete Account: everything saved of [walletAddress] (iOS `WalletManager.removeLocalData`). */
    fun removeAllData(walletAddress: String) {
        // nothing is written back from here on, then gone before this returns
        if (account.equals(walletAddress, ignoreCase = true)) isDeleted = true
        prefs.edit().apply { keys(walletAddress).forEach { remove(it) } }.commit()
        scope.launch {
            if (account.equals(walletAddress, ignoreCase = true)) {
                val left = account
                resetNow()
                account = left
                isDeleted = true
            }
        }
    }

    private val contracts: InviteContracts get() = InviteContracts.current
    val potAddress: String? get() = KachatNamesService.p2shAddress(contracts.potScript)

    /** The key the saved invites are for, and its x-only key. From the words, and used for nothing else. */
    private fun keeper(): Pair<ByteArray, ByteArray>? {
        val owner = account ?: return null
        val root = CovenantKeys.root(walletManager, owner) ?: return null
        val key = CovenantKeys.derive(root, "invite:keeper", 32)
        return CovenantKeys.xOnly(key)?.let { key to it }
    }

    private fun root(): ByteArray? = account?.let { CovenantKeys.root(walletManager, it) }

    /** The chatting address's key, as the scripts have it (iOS `KaspaGiftManager.ownKey`). */
    private fun ownKey(): ByteArray? = account?.let { keyOf(it) }

    private fun keyOf(address: String): ByteArray? =
        runCatching { KaspaAddress.decode(address.lowercase()) }.getOrNull()?.takeIf { (version, key) -> version.toInt() == 0 && key.size == 32 }?.second

    /** [owner], then the Chatting Addresses it had before (audit 2026-12-05 M2). */
    private fun owners(owner: String): List<String> =
        CovenantOwners.addresses(owner, runCatching { walletManager.previousChattingAddressesOnNetwork(owner) }.getOrDefault(emptyList()))

    /** The keys of this account's Chatting Addresses, now and before: a link names the one that made it. */
    private fun ownKeys(): List<ByteArray> = account?.let { owner -> owners(owner).mapNotNull { keyOf(it) } }.orEmpty()

    /** The link of one made, from the words (the first time takes a moment); null signed out. */
    suspend fun link(item: Made): InviteLink? = withContext(serial) { linkNow(item) }

    private fun linkNow(item: Made): InviteLink? {
        val root = root() ?: return null
        // made from this Chatting Address, or an earlier one (audit 2026-12-05 M2)
        for (own in ownKeys()) {
            val link = InviteLink.of(root, item.coin, own) ?: continue
            if (link.address == item.address) return link
        }
        return null
    }

    /** A script's coins, without those just spent: nodes list them a few seconds longer. */
    private suspend fun coins(script: ByteArray): List<UtxoEntry> {
        val address = KachatNamesService.p2shAddress(script) ?: return emptyList()
        // no node answered (the REST API alone, its empty answer too): said so, never "gone" (iOS 7d3fc478
        // `nodeAnsweredUtxos`, audits 2026-12-08 L21, 2026-12-08-4 L13)
        val sourced = network.coinsSourced(listOf(address))
        if (sourced.fromRest) throw java.io.IOException(com.kachat.app.services.NO_NODE_ANSWERED)
        val found = sourced.coins
        val now = System.currentTimeMillis()
        spent.entries.removeAll { now - it.value >= 120_000L }
        val hex = KachatNames.hex(script)
        return found.filter {
            // not a REST-read coin either (iOS 7d3fc478 `isPlainSpendable`, audit 2026-12-07-4 L2)
            it.utxoEntry.isPlainSpendable && it.utxoEntry.scriptPublicKey.scriptPublicKey.equals(hex, ignoreCase = true) &&
                spent[id(it)] == null
        }
    }

    private suspend fun savedCoins(keeper: ByteArray): List<UtxoEntry> =
        coins(contracts.bookScript(keeper)).filter { it.utxoEntry.amount >= InviteContracts.AMOUNT }

    // How many there are

    /** Reads it all: the pot, the saved ones, and every username's age. */
    suspend fun refresh(): Unit = withContext(serial) { refreshAll() }

    private suspend fun refreshAll() {
        loadNow()
        val owner = account ?: return
        if (loadingFor == owner) return
        loadingFor = owner
        try {
            val keeper = keeper()?.second ?: return
            val (potCoins, bookCoins, found) = coroutineScope {
                val pot = async { attempt { coins(contracts.potScript) } }
                val book = async { attempt { savedCoins(keeper) } }
                val names = async { attempt { readEarners() } }
                Triple(pot.await(), book.await(), names.await())
            }
            if (owner != account) return
            if (potCoins != null) _potSompi.value = ContractSpend.total(potCoins)
            if (bookCoins != null) {
                noteBook(bookCoins, owner)
                val count = count(bookCoins)
                val expected = expectedSaved
                if (expected != null && count < expected.first && expected.second > System.currentTimeMillis()) {
                    _savedCount.value = expected.first
                } else {
                    expectedSaved = null
                    _savedCount.value = count
                }
            }
            if (found != null) {
                _earners.value = found
                noteNames(found, owner)
            }
            if (potCoins != null && bookCoins != null && found != null) {
                _isLoaded.value = true
                refreshedAt = System.currentTimeMillis()
            }
        } finally {
            if (loadingFor == owner) loadingFor = null
        }
    }

    /**
     * Pull to refresh on Invites: everything read again, and the links made on any device looked for now, whatever the
     * book or the usernames show (iOS 1c54aa68 `rescan`, owner 2026-12-10: one made on Desktop didn't show on the iPhone).
     */
    suspend fun rescan(): Unit = withContext(serial) {
        refreshAll()
        if (account == null) return@withContext
        discover(force = true, userAsked = true)
    }

    /** When everything was last read in full, for this account ([resetNow] clears it; iOS cbf88b2d `refreshedAt`). */
    private var refreshedAt: Long? = null

    /**
     * Read ahead, from the Invite button on Chats (iOS cbf88b2d `refreshIfStale`, owner 2026-12-06): the usernames and their
     * ages take a while, so Invites opens ready instead of on "…". At most every two minutes ([isStale]); the screen itself
     * still reads on opening.
     */
    suspend fun refreshIfStale(): Unit = withContext(serial) {
        loadNow()
        if (!isStale(refreshedAt, System.currentTimeMillis())) return@withContext
        refreshAll()
    }

    /**
     * This account's usernames, and how old each one's coin is, from the node. Looked up by the username's own script: it
     * stays the same when invites are made, whatever the registry's copy says about where it is.
     */
    private suspend fun readEarners(isFresh: Boolean = false): List<Earner> {
        val manifest = namesRegistry.get().prepare()
        if (KachatNames.hex(manifest.registryCovenantId) != contracts.registryCovenantId) return emptyList()
        val owner = account
        val cached = names
        val fields: List<NameFields>
        if (!isFresh && cached != null && System.currentTimeMillis() - cached.first < 300_000L) {
            fields = cached.second
        } else {
            fields = namesActions.get().ownNamesAndOffers(heldOnly = true).first.mapNotNull { it.fields }
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            names = System.currentTimeMillis() to fields
            ownsUsername = fields.isNotEmpty()
        }
        if (fields.isEmpty()) return emptyList()
        val now = network.virtualDaaScore() ?: throw InviteException(Failure.SLOW)
        val scripts = fields.map { manifest.name.script(it.encoded) }
        // nodes only: the REST API leaves out whose covenant a coin is
        val found = namesService.get().utxosByAddresses(scripts.mapNotNull { KachatNamesService.p2shAddress(it) }, allowRestFallback = false)
        if (owner != account) throw InviteException(Failure.SIGNED_OUT)
        // one that was renewed or listed since has another script: asked for again next time
        if (!scripts.all { script -> found.any { it.entry.script.contentEquals(script) } }) names = null
        return fields.zip(scripts).mapNotNull { (f, script) ->
            val coin = found.firstOrNull {
                it.entry.script.contentEquals(script) && it.entry.covenantId?.let { id -> KachatNames.hex(id) } == contracts.registryCovenantId
            } ?: return@mapNotNull null
            val daa = coin.entry.blockDaaScore
            // nodes list the coin it was a few seconds longer
            val count = if (spent[id(coin)] != null) 0 else contracts.earned(daa, now, f.price, f.expiresAt)
            var next: Long? = null
            if (count < InviteContracts.MOST && f.price == 0L && contracts.isPaid(daa, f.expiresAt)) {
                val at = daa + (count + 1).toLong() * contracts.week
                next = System.currentTimeMillis() + (if (at > now) (at - now) * 100 else 0L)
            }
            Earner(record = NameRecord(f, coin.entry.amount, coin), count = count, next = next)
        }
    }

    // Making one

    /** A link to give away: one of the saved ones, or taken out of the pot first. Throws [InviteException], or what the
     *  network said. */
    suspend fun make(): Made = scope.async { makeNow() }.await()

    private suspend fun makeNow(): Made {
        loadNow()
        val owner = account
        val keeper = keeper()
        val root = root()
        val own = ownKey()
        if (owner == null || keeper == null || root == null || own == null) throw InviteException(Failure.SIGNED_OUT)
        if (_isMaking.value) throw InviteException(Failure.SLOW)
        _isMaking.value = true
        try {
            // any of them: two phones of one account taking the same one would give out one link twice (iOS f5def5c8,
            // audit 2026-12-05 L1)
            var coin = savedCoins(keeper.second).randomOrNull()
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            if (coin == null && _savedCount.value > 0) {
                // the rest of the last one is still on its way into a block
                coin = waitForSaved(keeper.second, owner)
            }
            if (coin == null) {
                take(keeper.second, owner)
                coin = waitForSaved(keeper.second, owner)
            }
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            if (coin == null) throw InviteException(Failure.SLOW)
            val name = id(coin)
            val link = InviteLink.of(root, name, own) ?: throw InviteException(Failure.SIGNED_OUT)
            val address = link.address ?: throw InviteException(Failure.SIGNED_OUT)
            val transaction = try {
                contracts.make(coin, link.key, keeper.first)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // the network asks more than the book lets go of: busy (iOS f5def5c8, audit 2026-12-05 L5)
                throw InviteException(Failure.SLOW)
            }
            // known before it leaves: whatever happens next, K can find it
            _made.value = _made.value.filter { it.address != address } + Made(coin = name, address = address)
            save(now = true)
            try {
                // an answer the network already has counts as sent (iOS `acceptedTransactionId(from:)`, in CovenantNetwork.submit)
                network.submit(transaction, escalateOrphan = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SendOutcomeUnknownException) {
                    // it may have gone all the same: it shows once its Kaspa is there
                    lookAgain(address)
                } else if (owner == account) {
                    _made.value = _made.value.filter { it.address != address }
                    save()
                }
                throw e
            }
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            val now = System.currentTimeMillis()
            spent[name] = now
            _savedCount.value = maxOf(0, _savedCount.value - 1)
            expectedSaved = _savedCount.value to now + 60_000L
            val txId = KaspaTransactionId.compute(transaction)
            val at = _made.value.indexOfFirst { it.address == address }
            if (at >= 0) _made.value = _made.value.toMutableList().also { it[at] = it[at].copy(txId = txId) }
            _states.value = _states.value + (address to KaspaGiftState.Waiting(InviteContracts.LINK_AMOUNT))
            justSent[address] = JustSent(KaspaGiftState.Waiting(InviteContracts.LINK_AMOUNT), now)
            save()
            return _made.value.firstOrNull { it.address == address } ?: Made(coin = name, address = address, txId = txId)
        } finally {
            if (owner == account) _isMaking.value = false
        }
    }

    /** A send with no answer: its address says, once nodes agree. */
    private fun lookAgain(address: String) {
        scope.launch {
            for (wait in listOf(5L, 15L, 40L)) {
                delay(wait * 1_000L)
                // never in the background, and waited for rather than skipped (iOS 1c54aa68, audit 2026-12-10-5 M12)
                com.kachat.app.util.AppActiveGate.awaitActive()
                val item = _made.value.firstOrNull { it.address == address } ?: return@launch
                if (item.txId != null) return@launch
                val link = linkNow(item) ?: return@launch
                refreshNow(link)
            }
        }
    }

    private suspend fun waitForSaved(keeper: ByteArray, owner: String): UtxoEntry? {
        repeat(40) {
            attempt { savedCoins(keeper).minByOrNull { it.utxoEntry.amount } }?.let { return it }
            delay(1_000L)
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
        }
        return null
    }

    /** Everything the username that has saved the most has earned, out of the pot and into the book. Taking starts its
     *  count over, so never less than that. */
    private suspend fun take(keeper: ByteArray, owner: String, from: String? = null) {
        _earners.value = readEarners(isFresh = true)
        if (owner != account) throw InviteException(Failure.SIGNED_OUT)
        val earner = _earners.value.filter { from == null || it.id == from }.maxByOrNull { it.count }
        if (earner == null || earner.count <= 0) throw InviteException(Failure.NONE_READY)
        val need = need(earner.count)
        val actions = namesActions.get()
        val signer = actions.ownerSigner(earner.record.fields.owner)
        val service = namesService.get()
        val tried = HashSet<String>()
        var last: Exception = InviteException(Failure.SLOW)
        // what was saved before: only one that wasn't there says this worked
        val before = savedCoins(keeper).map { id(it) }.toSet()
        if (owner != account) throw InviteException(Failure.SIGNED_OUT)
        for (round in 0 until 5) {
            val pot = coins(contracts.potScript).sortedByDescending { it.utxoEntry.amount }
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            _potSompi.value = ContractSpend.total(pot)
            val enough = pot.filter { it.utxoEntry.amount >= need }
            if (enough.isEmpty()) {
                mergePot(pot, need)
                delay(3_000L)
                if (owner != account) throw InviteException(Failure.SIGNED_OUT)
                continue
            }
            // not the one everybody would pick: two people inviting at once should miss each other
            val coin = enough.take(12).filter { id(it) !in tried }.randomOrNull() ?: enough.randomOrNull() ?: throw InviteException(Failure.POT_LOW)
            tried += id(coin)
            val env = service.environment(signer.privateKey, actions.feerate())
            val plan = service.builder().invite(
                env = env, name = earner.record, pot = namesUtxo(coin), count = earner.count, keeper = keeper, contracts = contracts,
            )
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            try {
                val txId = service.signAndSubmit(plan, signer.privateKey, env)
                if (owner != account) throw InviteException(Failure.SIGNED_OUT)
                val now = System.currentTimeMillis()
                spent[id(coin)] = now
                spent[coinName(KachatNames.hex(earner.record.utxo.outpoint.txid), earner.record.utxo.outpoint.index)] = now
                _savedCount.value = _savedCount.value + earner.count
                expectedSaved = _savedCount.value to now + 60_000L
                _earners.value = _earners.value.map {
                    if (it.id == earner.id) Earner(record = it.record, count = 0, next = now + contracts.week * 100) else it
                }
                actions.follow(txId, plan)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is InviteException && e.failure == Failure.SIGNED_OUT) throw e
                last = e
                Log.w(TAG, "taking ${earner.count}, try ${round + 1}: ${e.message}")
                // someone else was faster to that coin, or this one did go: the book says
                delay(1_500L)
                if (owner != account) throw InviteException(Failure.SIGNED_OUT)
                val saved = attempt { savedCoins(keeper) }
                if (saved != null && saved.any { id(it) !in before }) {
                    _savedCount.value = count(saved)
                    expectedSaved = _savedCount.value to System.currentTimeMillis() + 60_000L
                    names = null
                    return
                }
            }
        }
        throw if (last is InviteException) last else InviteException(Failure.SLOW)
    }

    /** The pot couldn't cover what the next invite would take out of it. */
    val potIsLow: Boolean
        get() {
            if (_savedCount.value != 0) return false
            val pot = _potSompi.value ?: return false
            return pot < need(maxOf(1, _earners.value.maxOfOrNull { it.count } ?: 1))
        }

    /** What a username has earned, into the book before something starts its count over (renewing, listing, moving it). */
    suspend fun keep(from: String): Unit = scope.async { keepNow(from) }.await()

    private suspend fun keepNow(name: String) {
        loadNow()
        val owner = account
        val keeper = keeper()
        if (owner == null || keeper == null) throw InviteException(Failure.SIGNED_OUT)
        if (_isMaking.value) throw InviteException(Failure.SLOW)
        _isMaking.value = true
        try {
            take(keeper.second, owner, from = name)
        } finally {
            if (owner == account) _isMaking.value = false
        }
    }

    /** None of the pot's coins is big enough alone: the biggest of them into one. Very small ones take more than one go. */
    private suspend fun mergePot(pot: List<UtxoEntry>, need: Long) {
        val small = pot.filter { it.utxoEntry.amount in InviteContracts.MERGEABLE }
        val some = small.take(InviteContracts.MAX_POT_COINS)
        val total = ContractSpend.total(small)
        if (some.size < 2 || total < need + small.size.toLong() * InviteContracts.MERGE_FEE_PER_COIN) throw InviteException(Failure.POT_LOW)
        try {
            network.submit(contracts.merge(some), escalateOrphan = false)
            val now = System.currentTimeMillis()
            for (coin in some) spent[id(coin)] = now
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // someone else is at it: the next look finds what they made
            Log.w(TAG, "putting pot coins together: ${e.message}")
        }
    }

    // What became of one

    fun state(address: String): KaspaGiftState {
        over[address]?.let { known ->
            val parts = known.split(':').filter { it.isNotEmpty() }
            val sompi = if (parts.size > 1) parts[1].toLongOrNull()?.takeIf { it > 0L } else null
            return if (parts.firstOrNull() == "opened") KaspaGiftState.Opened(sompi) else KaspaGiftState.Returned(sompi)
        }
        return _states.value[address] ?: KaspaGiftState.Unknown
    }

    private fun settle(address: String, state: KaspaGiftState) {
        _states.value = _states.value + (address to state)
        over = when (state) {
            is KaspaGiftState.Opened -> over + (address to "opened:${state.amount ?: 0L}")
            is KaspaGiftState.Returned -> over + (address to "returned:${state.amount ?: 0L}")
            else -> return
        }
        // other people's invites (cards in chats) are kept too, but no more than a few hundred of them (iOS 75f61141, audit
        // 2026-12-20: never trimmed); one's own always stay
        over = CovenantOwners.trimOthers(over, _made.value.map { it.address }.toSet() + address)
        save()
    }

    /** Asks the network what became of [link]. */
    suspend fun refresh(link: InviteLink): KaspaGiftState = scope.async { refreshNow(link) }.await()

    /** [prefetched]: the link address's coins from [runNow]'s one read for all of them (iOS 1c54aa68, audit 2026-12-10-2 L10). */
    private suspend fun refreshNow(link: InviteLink, prefetched: List<UtxoEntry>? = null): KaspaGiftState {
        loadNow()
        val address = link.address
        val owner = account
        if (address == null || owner == null) {
            checkLog("no account signed in")
            return KaspaGiftState.Unknown
        }
        val known = state(address)
        if (over[address] != null) return known
        // the log says why a check came to nothing (iOS e15d1503)
        val coins = try {
            val script = contracts.linkScript(link.key)
            if (prefetched != null) {
                val now = System.currentTimeMillis()
                spent.entries.removeAll { now - it.value >= 120_000L }
                val hex = KachatNames.hex(script)
                prefetched.filter {
                    it.utxoEntry.isPlainSpendable && it.utxoEntry.scriptPublicKey.scriptPublicKey.equals(hex, ignoreCase = true) &&
                        spent[id(it)] == null
                }
            } else {
                coins(script)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            checkLog("couldn't read the link's coins: ${e.message}")
            return known
        }
        if (owner != account) return known
        justSent[address]?.let { recent ->
            if (System.currentTimeMillis() - recent.at < 90_000L) {
                if (coins.isNotEmpty() || recent.state.isOver) return recent.state
            }
        }
        // less than an invite isn't one waiting: a speck sent to one that was opened (iOS f5def5c8, audit 2026-12-05 L2)
        val held = coins.filter { it.utxoEntry.amount >= 1_000_000L }
        // Kaspa sent to one this phone opened, after it was opened, isn't the invite back: only a link with no spend
        // reads as waiting then (iOS f5def5c8, K's sister apps)
        var earlier: LinkSpend? = null
        if (address in _openedHere.value || address in triedLinks) {
            earlier = linkSpend(address)
            // unreadable says nothing: what was opened here stays opened until the chain can say
            if (owner != account || earlier == null) {
                if (earlier == null) checkLog("couldn't read the link's history (opened or tried here)")
                return known
            }
        }
        if (earlier !is LinkSpend.Found && holdsInvite(held)) {
            val state = KaspaGiftState.Waiting(ContractSpend.total(held))
            _states.value = _states.value + (address to state)
            // opened here, and the network dropped it
            if (address in _openedHere.value) setOpened(address, false)
            val at = _made.value.indexOfFirst { it.address == address }
            if (at >= 0 && _made.value[at].txId == null) {
                _made.value = _made.value.toMutableList().also { it[at] = it[at].copy(txId = held[0].outpoint.transactionId.lowercase()) }
                save()
            }
            return state
        }
        val read = earlier ?: linkSpend(address)
        if (owner != account || read == null) {
            if (read == null) checkLog("couldn't read the link's history")
            return known
        }
        // the one that took the most: specks can be sent to its address after it
        val spend = (read as? LinkSpend.Found)?.spend
        if (spend == null) {
            // its Kaspa left, and the history doesn't say how yet: read again over the next minutes, once per link (a funded
            // one: what's known of it is nothing yet right after K opens) (iOS 68c27b0d)
            val follow = synchronized(followedGone) {
                GiftLinkWatchRules.followsGone(
                    held = held.isNotEmpty(),
                    funded = _made.value.any { it.address == address && it.txId != null },
                    followedBefore = address in followedGone,
                ).also { if (it) followedGone.add(address) }
            }
            if (follow) giftLinkWatch.get().followOpened(restart = false)
            if (justSent[address] == null && known == KaspaGiftState.Unknown) _states.value = _states.value + (address to KaspaGiftState.Empty)
            return state(address)
        }
        val pot = potAddress
        val wentBack = spend.outputs.any { it.scriptPublicKeyAddress?.lowercase() == pot }
        // two people can open one at the same moment: whose it is, the chain says
        val isOurs = !wentBack && spend.outputs.any { it.scriptPublicKeyAddress?.lowercase() == owner.lowercase() }
        val triedHere = address in triedLinks
        if (isOurs != (address in _openedHere.value)) setOpened(address, isOurs)
        // one whose answer was lost counts too, when this phone opened it: not one opened elsewhere and looked at here
        // (iOS f5def5c8, audit 2026-12-05 L3)
        if (isOurs && triedHere && InviteOpenedHere.mark(context) == null) {
            // with whose invite it was, so [settleMark] files "Invited you to K." (iOS 7d3fc478, audit 2026-12-07-4 L3)
            InviteOpenedHere.setMark(
                context, InviteOpenedHere.Mark(link = address, opener = owner.lowercase(), isSure = true, inviter = link.inviterAddress),
            )
        }
        val landed = spend.outputs.fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
        val madeHere = _made.value.firstOrNull { it.address == address }
        if (!wentBack && !isOurs && madeHere != null) {
            // who opened it, in the bell and as a banner, unless its push (`gift_opened`) already said so (owner, 2026-12-05;
            // iOS d866f750)
            val at = spend.blockTime ?: openedAt(madeHere.createdAt, known, System.currentTimeMillis())
            val opener = GiftLinkWatchRules.opener(spend.outputs.map { it.scriptPublicKeyAddress to it.amount }, address)
            giftLinkWatch.get().announceOpened(GiftLinkWatch.INVITE, spend.transactionId, opener, null, at, owner = owner)
        }
        settle(address, if (wentBack) KaspaGiftState.Returned(landed) else KaspaGiftState.Opened(landed))
        return state(address)
    }

    private fun setOpened(address: String, isOpened: Boolean) {
        val account = account ?: return
        _openedHere.value = if (isOpened) _openedHere.value + address else _openedHere.value - address
        if (isDeleted) return
        prefs.edit().putString(openedKey(account), KaspaGiftStorage.encodeNames(_openedHere.value.toList().takeLast(200))).apply()
    }

    // Opening one

    private val _isOwner = MutableStateFlow<Boolean?>(null)

    /** This account holds a username, on any of its addresses, so it isn't new (iOS fb6829bf). Null while that isn't known. */
    val isOwner: StateFlow<Boolean?> = _isOwner.asStateFlow()
    private var ownerCheck: Job? = null
    val isNotNew: Boolean get() = _isOwner.value ?: expiredNames.get().ownsAny.value

    /** Asked as an invite's screen opens, so Open needn't wait for it (iOS fb6829bf `checkIsNew`). */
    fun checkIsNew() {
        scope.launch { checkIsNewNow() }
    }

    private fun checkIsNewNow() {
        loadNow()
        val owner = account ?: return
        if (ownerCheck != null) return
        _isOwner.value = null
        ownerCheck = scope.launch {
            var answer: Boolean? = false
            val keys = try {
                namesActions.get().ownNameKeysChecked().keys
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            if (keys.isEmpty()) answer = null
            for (key in keys) {
                val names = try {
                    namesRegistry.get().heldNames(key)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (names == null) {
                    answer = null
                    continue
                }
                if (names.isNotEmpty()) {
                    answer = true
                    break
                }
            }
            if (owner != account) return@launch
            _isOwner.value = answer
            ownerCheck = null
        }
    }

    fun isOwn(link: InviteLink): Boolean {
        val current = signedIn() ?: return false
        // from this Chatting Address, or an earlier one of this account (audit 2026-12-05 M2)
        return owners(current).any { it.equals(link.inviterAddress, ignoreCase = true) }
    }

    /** Its Kaspa to the Chatting Address. The network's fee comes out of it, so an empty wallet can. Throws
     *  [InviteException], or what the network said: look again with [refresh] after one. */
    suspend fun open(link: InviteLink): Unit = scope.async { openNow(link) }.await()

    private suspend fun openNow(link: InviteLink) {
        loadNow()
        val owner = account ?: throw InviteException(Failure.SIGNED_OUT)
        if (isOwn(link) || _made.value.any { it.address == link.address }) throw InviteException(Failure.OWN)
        settleMark()
        val address = link.address
        if (owner != account || address == null) throw InviteException(Failure.SIGNED_OUT)
        // the same one again: the network dropped it the first time
        val mark = InviteOpenedHere.mark(context)
        if (mark != null && mark.link != address) throw InviteException(Failure.OPENED_ONE)
        // another link being opened right now counts as opened, until it fails (iOS f5def5c8, K's sister apps)
        openingLink?.let { if (it != address) throw InviteException(Failure.OPENED_ONE) }
        val claimed = openingLink == null
        if (claimed) openingLink = address
        try {
            // usernames that can't be looked up never keep someone new waiting, or out (iOS fb6829bf)
            if (_isOwner.value == null) checkIsNewNow()
            val limit = System.currentTimeMillis() + 8_000L
            while (owner == account && ownerCheck != null && System.currentTimeMillis() < limit) delay(100L)
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            if (isNotNew) throw InviteException(Failure.NOT_NEW)
            triedLinks = triedLinks + address
            // the newest 50, in the order tried: one tried again moves to the end, never dropped as old (iOS 7d3fc478,
            // audit 2026-12-08-3 L24)
            if (!isDeleted) {
                val saved = KaspaGiftStorage.decodeNames(prefs.getString(triedKey(owner), null))
                prefs.edit().putString(triedKey(owner), KaspaGiftStorage.encodeNames(newestTried(saved, address))).apply()
            }
            // marked, not sure, before it goes, with whose invite it was: K killed between the submit and the mark, or a
            // submit that threw but landed, still files "Invited you to K." once the chain shows it (iOS 7d3fc478, audit
            // 2026-12-07-4 L3); taken back when the spend is refused
            val markedNow = InviteOpenedHere.mark(context) == null
            if (markedNow) {
                InviteOpenedHere.setMark(
                    context, InviteOpenedHere.Mark(link = address, opener = owner.lowercase(), inviter = link.inviterAddress),
                )
            }
            fun unmark() {
                if (!markedNow) return
                val now = InviteOpenedHere.mark(context)
                if (now != null && now.link == address && !now.isSure) InviteOpenedHere.setMark(context, null)
            }
            submitted.remove(address)
            val went = try {
                spend(link, to = owner, state = KaspaGiftState.Opened(null))
            } catch (e: SendOutcomeUnknownException) {
                // it may have gone: the mark stays, so [settleMark] asks the chain once it can say, and whose it was files the
                // note to them once the chain says it came (iOS 7d3fc478, audit 2026-12-07-2 L2)
                throw e
            } catch (e: kotlinx.coroutines.CancellationException) {
                // cancelled mid-send: it may have gone, the mark stays
                throw e
            } catch (e: InviteException) {
                // gone after its send reached the node: maybe this phone's own send that threw but landed, so the mark, with
                // whose invite it was, stays until the chain says whose spend it was ([settleMark] clears it when it wasn't
                // ours). Gone before anything was sent: someone else's, and another invite may be opened (iOS 7d3fc478,
                // audits 2026-12-08 L22, 2026-12-08-2 M10)
                if (!keepsMarkAfterFailure(e.failure, submitted.contains(address))) unmark()
                throw e
            } catch (e: Exception) {
                // refused: it didn't go
                unmark()
                throw e
            }
            if (!went) {
                unmark()
                return
            }
            val noted = owner == account
            InviteOpenedHere.setMark(
                context,
                InviteOpenedHere.Mark(link = address, opener = owner.lowercase(), inviter = link.inviterAddress, noted = noted),
            )
            if (noted) {
                setOpened(address, true)
                postInvitedNote(address, link.inviterAddress, System.currentTimeMillis())
            }
            // iOS posts `.ownAddressActivity`: the balance shows it
            addressActivityNotifier.get().noteOwnActivity(setOf(owner), settling = true)
            scope.launch { walletService.get().refreshBalanceSettling() }
        } finally {
            submitted.remove(address)
            if (claimed) openingLink = null
        }
    }

    /**
     * Whoever invited them joins Chats, with the invite in it (iOS 0e2946a6, owner 2026-12-07): read, with no banner, since
     * the opener did it (iOS 7d3fc478 `postInvitedNote`, audit 2026-12-07-2 L2). One per link.
     */
    private fun postInvitedNote(link: String, inviter: String, atMs: Long) {
        scope.launch {
            giftRequestChat.get().postNote(
                id = com.kachat.app.services.covenants.GiftRequestChat.noteId("invite:$link"), address = inviter,
                text = com.kachat.app.services.covenants.covenantText(R.string.gn0e_invited_you, "Invited you to K."),
                icon = com.kachat.app.services.covenants.GiftRequestChat.NOTE_INVITE,
                atMs = atMs, accepted = true, quiet = true,
            )
        }
    }

    /** Whether the invite this phone opened really came to it, once the chain can say. Not only for the account that did. */
    private suspend fun settleMark() {
        val mark = InviteOpenedHere.mark(context) ?: return
        if (System.currentTimeMillis() - mark.at <= 90_000L) return
        // a sure one still owing its note waits for the opener's account to be signed in, then files it dated by the spend
        // (iOS 7d3fc478, audit 2026-12-07-3 L4: it was lost to a switch before it settled)
        val owesNote = mark.inviter != null && !mark.noted
        if (mark.isSure && (!owesNote || mark.opener != account?.lowercase())) return
        // what took the link's Kaspa decides first: Kaspa sent to its address after it was opened (even an invite's
        // worth) never makes it read dropped (iOS f5def5c8)
        val found = linkSpend(mark.link) ?: return
        if (found is LinkSpend.Found) {
            val isSure = found.spend.outputs.any { it.scriptPublicKeyAddress?.lowercase() == mark.opener }
            // a send whose answer was lost files its note once the chain shows it came, dated by the spend, for the
            // account that opened it (iOS 7d3fc478, audit 2026-12-07-2 L2)
            val inviter = mark.inviter
            val notes = isSure && inviter != null && !mark.noted && mark.opener == account?.lowercase()
            if (notes && inviter != null) {
                postInvitedNote(mark.link, inviter, com.kachat.app.services.covenants.GiftRequestGifts.whenMs(found.spend.blockTime, found.spend.acceptingBlockTime))
            }
            // someone else was faster
            InviteOpenedHere.setMark(context, if (isSure) mark.copy(isSure = true, noted = mark.noted || notes) else null)
            return
        }
        // nothing took it: the network dropped it, if its Kaspa is still there (specks aside)
        val coins = attempt { network.coins(listOf(mark.link)) } ?: return
        if (holdsInvite(coins.filter { it.utxoEntry.covenantId.isNullOrEmpty() && it.utxoEntry.amount >= 1_000_000L })) {
            InviteOpenedHere.setMark(context, null)
        }
    }

    /** What took the Kaspa off a link's address: the one that took the most, since specks can be sent there after it.
     *  Null when the history couldn't be read to its start (a failed page, or more than [LINK_HISTORY_DEPTH]
     *  transactions): never read as "nothing took it" (iOS f5def5c8 `linkSpend`). */
    private suspend fun linkSpend(address: String): LinkSpend? =
        spendIn(network.history(address, LINK_HISTORY_DEPTH), address)

    /** One's own link, not to be opened any more: back to the pot, for everyone. */
    suspend fun cancel(link: InviteLink): Unit = scope.async { cancelNow(link) }.await()

    private suspend fun cancelNow(link: InviteLink) {
        loadNow()
        val pot = potAddress
        if (!isOwn(link) || pot == null) throw InviteException(Failure.SIGNED_OUT)
        spend(link, to = pot, state = KaspaGiftState.Returned(null))
    }

    /** False when it's already on its way. */
    private suspend fun spend(link: InviteLink, to: String, state: KaspaGiftState): Boolean {
        val address = link.address
        val owner = account
        if (address == null || owner == null) throw InviteException(Failure.SIGNED_OUT)
        if (address in _working.value) return false
        _working.value = _working.value + address
        try {
            val held = coins(contracts.linkScript(link.key)).filter { it.utxoEntry.amount >= 1_000_000L }.sortedByDescending { it.utxoEntry.amount }
            if (owner != account) throw InviteException(Failure.SIGNED_OUT)
            if (held.isEmpty()) {
                refreshNow(link)
                throw InviteException(Failure.GONE)
            }
            val transaction = contracts.open(held.take(10), link.claimKey, to)
            val txId = KaspaTransactionId.compute(transaction)
            // known before the network says so: never "Received Kaspa" of its own
            addressActivityNotifier.get().markOwnTransaction(txId)
            // cancelled back to the shared pot by this phone: its push (`gift_opened`) is no news, never "opened"
            // (iOS cf8b57dd, owner 2026-12-07). Recorded before it's sent: the push can come first.
            if (to == potAddress) GiftLinkWatch.noteTakenBack(context, owner, txId)
            // from here a gone may be this phone's own send (iOS 7d3fc478, audit 2026-12-08-2 M10)
            submitted.add(address)
            try {
                network.submit(transaction, escalateOrphan = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SendOutcomeUnknownException) throw e
                // someone was faster to it, or the network won't have it: what's there says which
                val left = attempt { coins(contracts.linkScript(link.key)) }
                if (left != null && left.isEmpty()) {
                    refreshNow(link)
                    throw InviteException(Failure.GONE)
                }
                throw e
            }
            if (owner != account) return true
            val landed = transaction.outputs.fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
            val now: KaspaGiftState = if (state is KaspaGiftState.Returned) KaspaGiftState.Returned(landed) else KaspaGiftState.Opened(landed)
            justSent[address] = JustSent(now, System.currentTimeMillis())
            _states.value = _states.value + (address to now)
            // what the chain says of it, once it's there
            scope.launch {
                delay(95_000L)
                settleMark()
                if (owner != account) return@launch
                refreshNow(link)
            }
            return true
        } finally {
            _working.value = _working.value - address
        }
    }

    // On opening K, and coming back to it

    /** What became of the links out there; the ones nobody opened in time go back to the pot, and so do saved ones left
     *  for half a year. */
    suspend fun run(): Unit = scope.async { runNow() }.await()

    private suspend fun runNow() {
        loadNow()
        val owner = account ?: return
        if (runningFor == owner) return
        runningFor = owner
        try {
            settleMark()
            discover()
            val isDue = savedLookedAt?.let { System.currentTimeMillis() - it > 43_200_000L } ?: true
            if (owner != account || !(isDue || _made.value.any { over[it.address] == null })) return
            val now = network.virtualDaaScore() ?: return
            if (owner != account) return
            // One node read for every link still out, not one an address (iOS 1c54aa68, audit 2026-12-10-2 L10); a failed
            // one, or one only the REST API answered, leaves each to read its own.
            val out = _made.value.filter { over[it.address] == null }.mapNotNull { linkNow(it)?.address }
            val batch = if (out.isEmpty()) null else attempt { network.coinsSourced(out) }?.takeIf { !it.fromRest }?.let {
                com.kachat.app.services.covenants.UtxosByAddress.group(it.coins, out)
            }
            if (owner != account) return
            for (item in _made.value) {
                if (over[item.address] != null) continue
                if (owner != account) return
                val link = linkNow(item) ?: continue
                val state = refreshNow(link, batch?.let { b -> b[item.address.lowercase()].orEmpty() })
                if (owner != account) return
                if (state is KaspaGiftState.Waiting) {
                    sendBack(link, now)
                } else if (state == KaspaGiftState.Empty && item.txId == null && System.currentTimeMillis() - item.createdAt > 3_600_000L) {
                    val at = _made.value.indexOfFirst { it.address == item.address }
                    if (at < 0) continue
                    // it never left. Two looks: one lagging node isn't the last word
                    val list = _made.value.toMutableList()
                    list[at] = list[at].copy(checks = list[at].checks + 1)
                    if (list[at].checks > 2) {
                        list.removeAt(at)
                        _states.value = _states.value - item.address
                    }
                    _made.value = list
                    save()
                }
            }
            if (!isDue || owner != account) return
            savedLookedAt = System.currentTimeMillis()
            sendSavedBack(now)
        } finally {
            if (runningFor == owner) runningFor = null
        }
    }

    private suspend fun sendBack(link: InviteLink, now: Long) {
        val old = attempt { coins(contracts.linkScript(link.key)) }
            ?.firstOrNull { it.utxoEntry.amount >= InviteContracts.GIVEN_SOMPI && it.utxoEntry.blockDaaScore + contracts.linkBack < now } ?: return
        val address = link.address ?: return
        try {
            val back = contracts.linkGoesBack(old, link.key)
            // gone back to the pot on its own: no "opened" for it (iOS cf8b57dd, owner 2026-12-07), recorded before
            // it's sent
            account?.let { GiftLinkWatch.noteTakenBack(context, it, KaspaTransactionId.compute(back)) }
            network.submit(back, escalateOrphan = false)
            val at = System.currentTimeMillis()
            spent[id(old)] = at
            justSent[address] = JustSent(KaspaGiftState.Returned(old.utxoEntry.amount), at)
            _states.value = _states.value + (address to KaspaGiftState.Returned(old.utxoEntry.amount))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "sending one back: ${e.message}")
        }
    }

    private suspend fun sendSavedBack(now: Long) {
        val keeper = keeper() ?: return
        val saved = attempt { savedCoins(keeper.second) } ?: return
        for (coin in saved) {
            if (coin.utxoEntry.blockDaaScore + contracts.bookBack >= now) continue
            val transaction = runCatching { contracts.bookGoesBack(coin, keeper.second) }.getOrNull() ?: continue
            if (attempt { network.submit(transaction, escalateOrphan = false) } != null) spent[id(coin)] = System.currentTimeMillis()
        }
    }

    /**
     * A saved invite this phone didn't spend was made into a link on another device (K Desktop, another phone): look
     * through the book's history now, not only once a day, so the link shows here too (iOS 7d3fc478 `noteBook`, owner
     * 2026-12-08: one made on Desktop didn't show on the iPhone). Also the first time this phone reads the book.
     */
    private fun noteBook(coins: List<UtxoEntry>, owner: String) {
        val key = bookSeenKey(owner)
        val now = coins.map { id(it) }.toSet()
        val before = if (prefs.contains(key)) prefs.getStringSet(key, null)?.toSet() else null
        val mine = _made.value.map { it.coin }.toSet()
        if (!bookNeedsLook(before, now, mine)) {
            if (before != now && !isDeleted) prefs.edit().putStringSet(key, now).apply()
            return
        }
        // saved as seen only once the history shows every vanished coin spent: a history that hasn't caught up yet is
        // asked again on the next read, not taken as "nothing there" (iOS 7612c310, audit 2026-12-08-6 M6)
        val vanished = before?.let { it - now - mine }.orEmpty()
        scope.launch {
            if (!discover(force = true, expecting = vanished) || owner != account || isDeleted) return@launch
            prefs.edit().putStringSet(key, now).apply()
        }
    }

    /** When a forced look last started, so a book that keeps changing doesn't read its history over and over. Both are
     *  this account's: [resetNow] clears them (iOS 7612c310, audit 2026-12-08-6 L25). */
    private var forcedLookAt: Long? = null
    private var discoveringFor: String? = null

    /** The usernames' coins as last read this session. Making invites elsewhere starts with taking them out of the pot,
     *  which spends a username's coin; with no saved invite in the book, only this says another device made one (iOS
     *  1c54aa68 `noteNames`, owner 2026-12-10). The first read of a session looks too. */
    private var namesSeen: Set<String>? = null

    private fun noteNames(found: List<Earner>, owner: String) {
        val now = found.map { id(it.record.utxo) }.toSet()
        val before = namesSeen
        namesSeen = now
        if (!namesNeedLook(before, now, spent.keys)) return
        scope.launch { if (owner == account) discover(force = true) }
    }

    /** A forced look asked for while one ran, or within the minute after the last: owed to this account, and run once the
     *  minute is up, so a change [noteNames] marked seen is never left unlooked at (iOS 1c54aa68, audit 2026-12-10-5 L1). */
    private var discoveryOwed: String? = null
    private var owedLook: kotlinx.coroutines.Job? = null

    // After everything it sets: properties are made in the order they stand.
    init {
        // Log Out, a switch and Delete Account: nothing of the account left stays in memory (iOS `InviteManager.reset`)
        scope.launch { walletManager.signedInAddressFlow.collect { loadNow() } }
    }

    private fun oweDiscovery(owner: String) {
        discoveryOwed = owner
        if (owedLook?.isActive == true) return
        owedLook = scope.launch {
            while (true) {
                val since = forcedLookAt?.let { System.currentTimeMillis() - it } ?: 60_000L
                delay(maxOf(0L, 60_000L - since) + 1_000L)
                com.kachat.app.util.AppActiveGate.awaitActive()
                if (discoveryOwed != owner || account != owner) break
                // a look still running: wait for it to end, then look again
                if (discoveringFor == owner) continue
                // a look that starts clears the debt; one refused again owes it again and this waits on
                discover(force = true)
                if (discoveryOwed != owner) break
            }
        }
    }

    /**
     * Finds the links made from this account's saved invites on any device, from the book's history and the words.
     * Once a day by itself; [force] when the book shows a spend this phone doesn't know of (iOS 7d3fc478). Whether the
     * history was read in full and shows every coin [expecting] names spent (iOS 7612c310, audit 2026-12-08-6 M6).
     */
    private suspend fun discover(force: Boolean = false, userAsked: Boolean = false, expecting: Set<String> = emptySet()): Boolean {
        val owner = account ?: return false
        if (discoveringFor == owner) {
            // the look running may have read the history before the change that asked for this one (iOS 1c54aa68)
            if (force) oweDiscovery(owner)
            return false
        }
        if (force) {
            // a pull to refresh waits 10 s between looks, anything else a minute; a look refused for it is owed, not
            // dropped (iOS 1c54aa68, audit 2026-12-10-5 L1)
            val last = forcedLookAt
            if (last != null && System.currentTimeMillis() - last < (if (userAsked) 10_000L else 60_000L)) {
                oweDiscovery(owner)
                return false
            }
            forcedLookAt = System.currentTimeMillis()
            if (discoveryOwed == owner) discoveryOwed = null
        } else if (System.currentTimeMillis() - prefs.getLong(lookedKey(owner), 0L) <= 86_400_000L) {
            return false
        }
        val keeper = keeper() ?: return false
        val root = root() ?: return false
        val keys = ownKeys().takeIf { it.isNotEmpty() } ?: return false
        val book = KachatNamesService.p2shAddress(contracts.bookScript(keeper.second)) ?: return false
        discoveringFor = owner
        try {
            return discoverIn(owner, root, keys, book, force, expecting)
        } finally {
            if (discoveringFor == owner) discoveringFor = null
        }
    }

    private suspend fun discoverIn(
        owner: String, root: ByteArray, keys: List<ByteArray>, book: String, force: Boolean, expecting: Set<String>,
    ): Boolean {
        val history = network.history(book, 1_000)
        if (owner != account || history == null) return false
        val found = mutableListOf<Made>()
        val spentSeen = HashSet<String>()
        for (spend in history) {
            if (spend.isAccepted == false) continue
            for (input in spend.inputs) {
                if (input.previousOutpointAddress?.lowercase() != book) continue
                val coin = previousOutpointId(input) ?: continue
                spentSeen += coin
                // whichever of this account's Chatting Addresses made it (audit 2026-12-05 M2)
                val address = keys.firstNotNullOfOrNull { own ->
                    InviteLink.of(root, coin, own)?.address?.takeIf { made -> spend.outputs.any { it.scriptPublicKeyAddress?.lowercase() == made } }
                } ?: continue
                if (_made.value.any { it.address == address }) continue
                // a 0 block time is now, never 1970 (iOS 7612c310, audit 2026-12-08-6 L23)
                val createdAt = com.kachat.app.services.covenants.GiftRequestGifts.whenMs(spend.blockTime, spend.acceptingBlockTime)
                val item = Made(coin = coin, address = address, createdAt = createdAt, txId = spend.transactionId)
                _made.value = _made.value + item
                found += item
            }
        }
        save()
        // the daily look's clock moves only for the daily look (iOS 7612c310, audit 2026-12-08-6 M6)
        if (!force && !isDeleted) prefs.edit().putLong(lookedKey(owner), System.currentTimeMillis()).apply()
        // what became of each one found, so its row says so at once (iOS 7d3fc478)
        for (item in found) {
            if (owner != account) break
            if (over[item.address] != null) continue
            val link = linkNow(item) ?: continue
            attempt { refreshNow(link) }
        }
        return historyShowsSpent(expecting, spentSeen)
    }

    /** `try?`: what can't be read is null, and a cancellation stays one. */
    /** Why an invite's check came to nothing (iOS e15d1503 `[Invites] check:`). */
    private fun checkLog(why: String) {
        runCatching { Log.i(TAG, "check: $why") }
    }

    private inline fun <T> attempt(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    companion object {
        /** When an invite opened at a time nobody knows is said to have been: now, or, for an old one this phone knew nothing
         *  of yet (K just reopened), the day it was made (iOS 3404f8b7). Pure. */
        internal fun openedAt(createdAt: Long, known: KaspaGiftState, nowMs: Long): Long =
            if (known == KaspaGiftState.Unknown && nowMs - createdAt > 3 * 86_400_000L) createdAt else nowMs

        private const val TAG = "Invites"

        fun madeKey(wallet: String): String = "invites_made_${wallet.lowercase()}"
        fun overKey(wallet: String): String = "invites_over_${wallet.lowercase()}"
        fun openedKey(wallet: String): String = "invites_opened_${wallet.lowercase()}"
        fun lookedKey(wallet: String): String = "invites_looked_${wallet.lowercase()}"
        fun triedKey(wallet: String): String = "invites_tried_${wallet.lowercase()}"

        /** The links tried, as saved ([saved], oldest first) with [address] tried now: at the end, and the newest 50 kept
         *  (iOS 7d3fc478, audit 2026-12-08-3 L24: a Set's last 50 were any 50). */
        internal fun newestTried(saved: List<String>, address: String, most: Int = 50): List<String> =
            (saved.filter { it != address } + address).takeLast(most)

        /** Whether an open that failed with [failure] keeps the opened-here mark: only a gone after its spend reached the
         *  node ([submitted]), which may be this phone's own send that threw but landed; [settleMark] decides it later
         *  (iOS 7d3fc478, audits 2026-12-08 L22, 2026-12-08-2 M10). */
        internal fun keepsMarkAfterFailure(failure: Failure, submitted: Boolean): Boolean = failure == Failure.GONE && submitted

        /** The saved invites' coins as last read: one gone that this phone didn't spend was made into a link elsewhere
         *  (iOS 7d3fc478 `bookSeenKey`). */
        fun bookSeenKey(wallet: String): String = "invites_book_seen_${wallet.lowercase()}"
        fun keys(wallet: String): List<String> =
            listOf(
                madeKey(wallet), com.kachat.app.util.SavedJsonList.asideKey(madeKey(wallet)), overKey(wallet), openedKey(wallet),
                lookedKey(wallet), triedKey(wallet), bookSeenKey(wallet),
            )

        /** Whether the book's coins call for a look through its history now (iOS 7d3fc478 `noteBook`): never read on this
         *  phone, or a coin gone that no link made here spent. */
        internal fun bookNeedsLook(before: Set<String>?, now: Set<String>, mine: Set<String>): Boolean =
            before == null || (before - now - mine).isNotEmpty()

        /** Whether a full read of the book's history shows each coin that vanished from it ([expecting]) spent, in
         *  [spentSeen]: only then is the book's coin set saved as seen (iOS 7612c310, audit 2026-12-08-6 M6). */
        /** Whether the usernames' coins say another device made invites: one gone that this phone didn't spend, or the
         *  session's first read with any (iOS 1c54aa68 `noteNames`). */
        internal fun namesNeedLook(before: Set<String>?, now: Set<String>, spentHere: Set<String>): Boolean {
            if (before == null) return now.isNotEmpty()
            return (before - now).any { it !in spentHere }
        }

        internal fun historyShowsSpent(expecting: Set<String>, spentSeen: Set<String>): Boolean = spentSeen.containsAll(expecting)

        /** How long a full read stays fresh for the Invite button's read ahead (iOS cbf88b2d: two minutes). */
        internal const val READ_AHEAD_MS = 120_000L

        /** Whether the Invite button reads it all again: never read in full for this account, or two minutes since. */
        internal fun isStale(refreshedAt: Long?, now: Long): Boolean = refreshedAt == null || now - refreshedAt >= READ_AHEAD_MS

        /** How deep a link's history is read: specks sent to its address come after the spend that matters, newest first
         *  (iOS f5def5c8 `linkHistoryDepth`). */
        internal const val LINK_HISTORY_DEPTH = 1_000

        /** What took a link's Kaspa, from a history read up to [LINK_HISTORY_DEPTH] deep ([history] null: a page failed).
         *  Null when it couldn't be read to its start: never "nothing took it" (iOS f5def5c8 `linkSpend`). */
        internal fun spendIn(history: List<TransactionResponse>?, address: String): LinkSpend? {
            if (history == null || history.size >= LINK_HISTORY_DEPTH) return null
            return biggestSpend(history, address)?.let { LinkSpend.Found(it) } ?: LinkSpend.NoSpend
        }

        /** Whether a link's coins hold a whole invite: less is a speck sent to one already opened (iOS f5def5c8, audit
         *  2026-12-05 L2). */
        internal fun holdsInvite(held: List<UtxoEntry>): Boolean = ContractSpend.total(held) >= InviteContracts.GIVEN_SOMPI

        /** "txid:index", lowercase. */
        private fun id(coin: UtxoEntry): String = coinName(coin)
        private fun id(coin: Utxo): String = coinName(KachatNames.hex(coin.outpoint.txid), coin.outpoint.index)

        private fun count(coins: List<UtxoEntry>): Int = coins.sumOf { minOf(it.utxoEntry.amount / InviteContracts.AMOUNT, 100L).toInt() }

        /** The smallest pot coin that many can come out of. */
        internal fun need(count: Int): Long = count.toLong() * InviteContracts.AMOUNT + InviteContracts.LEAST_POT_COIN + InviteContracts.MAX_INVITE_FEE

        /** A pot coin as the username builders take it (iOS `KachatNamesService.convert`). */
        internal fun namesUtxo(coin: UtxoEntry): Utxo = Utxo(
            Outpoint(KachatNames.unhex32(coin.outpoint.transactionId.lowercase()), coin.outpoint.index),
            com.kachat.app.services.kachatnames.UtxoEntry(
                amount = coin.utxoEntry.amount,
                script = KachatNames.unhex(coin.utxoEntry.scriptPublicKey.scriptPublicKey),
                blockDaaScore = coin.utxoEntry.blockDaaScore,
                isCoinbase = coin.utxoEntry.isCoinbase,
                covenantId = coin.utxoEntry.covenantId?.takeIf { it.isNotEmpty() }?.let { KachatNames.unhex32(it.lowercase()) },
            ),
        )

        /** The accepted spend that took the most from [address]. */
        private fun biggestSpend(history: List<TransactionResponse>, address: String): TransactionResponse? {
            fun taken(tx: TransactionResponse): Long = tx.inputs
                .filter { it.previousOutpointAddress?.lowercase() == address }
                .fold(0L) { sum, input -> ContractSpend.plus(sum, input.previousOutpointAmount ?: 0L) }
            return history.filter { it.isAccepted != false && taken(it) > 0L }.maxByOrNull { taken(it) }
        }

        /** "txid:index" of the coin an input spends. */
        private fun previousOutpointId(input: TransactionInput): String? {
            // REST may leave it out, whatever the type says
            @Suppress("USELESS_CAST")
            val hash = (input.previousOutpointHash as String?) ?: return null
            return "${hash.lowercase()}:${input.previousOutpointIndex}"
        }

        internal fun encodeMade(made: List<Made>): String {
            val array = JsonArray()
            for (item in made) {
                array.add(JsonObject().apply {
                    addProperty("coin", item.coin)
                    addProperty("address", item.address)
                    addProperty("createdAt", item.createdAt)
                    item.txId?.let { addProperty("txId", it) }
                    addProperty("checks", item.checks)
                })
            }
            return array.toString()
        }

        /** One row that can't be read costs that row, not the list. */
        internal fun decodeMade(json: String?): List<Made> = readMade(json).items

        /** Row by row, with the raw JSON of each invite that can't be read, kept to be written back (iOS 1c54aa68
         *  `SavedList`, audit 2026-12-10-3 M1). */
        internal fun readMade(json: String?): com.kachat.app.util.SavedJsonList.Read<Made> =
            com.kachat.app.util.SavedJsonList.read(json) { row ->
                val o = row.asJsonObject
                Made(
                    coin = o.get("coin").asString, address = o.get("address").asString, createdAt = o.get("createdAt").asLong,
                    txId = o.get("txId")?.takeIf { !it.isJsonNull }?.asString, checks = o.get("checks")?.asInt ?: 0,
                )
            }
    }
}

/** What stopped an invite from being made, opened or sent back; [message] is the localized reason (iOS `InviteManager.Failure`). */
class InviteException(val failure: InviteManager.Failure) : IllegalStateException() {
    override val message: String
        get() = when (failure) {
            InviteManager.Failure.SIGNED_OUT -> covenantText(R.string.covcorebb_sign_in_again, "Sign in again to do this.")
            InviteManager.Failure.NONE_READY -> covenantText(R.string.inv7e_no_invite_ready, "No invite is ready yet.")
            InviteManager.Failure.POT_LOW ->
                covenantText(R.string.inv7e_pot_too_low, "The shared pot is too low right now. Your invites stay saved.")
            InviteManager.Failure.SLOW ->
                covenantText(R.string.inv7e_network_busy, "The network is busy. Your invites are safe. Try again in a moment.")
            InviteManager.Failure.GONE ->
                covenantText(R.string.inv7e_invite_gone, "This invite isn't there any more. It may have been opened or gone back.")
            InviteManager.Failure.OWN -> covenantText(R.string.inv7e_own_invite, "This is your own invite. Send it to someone new.")
            InviteManager.Failure.NOT_NEW ->
                covenantText(R.string.inv7e_not_new, "Invites are for people who are new. You already have a username.")
            InviteManager.Failure.OPENED_ONE ->
                covenantText(R.string.inv7e_opened_one, "An invite was already opened on this phone. They're for people who are new.")
        }
}
