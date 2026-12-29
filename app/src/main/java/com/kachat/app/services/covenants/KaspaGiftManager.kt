package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.kachat.app.R
import com.kachat.app.services.AddressActivityNotifier
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.util.AccountKey
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.AppActiveGate
import com.kachat.app.util.SavedJsonList
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Kaspa Gifts this account gave, and opening the ones it's sent (iOS bbb15042 `KaspaGiftManager`).
 *
 * The flows follow the signed-in account by themselves. Plain functions are quick enough for a click; the suspend ones can
 * be called from any dispatcher. [open] and [run] go on to their end whatever happens to the screen that asked.
 */
@Singleton
class KaspaGiftManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    private val walletService: dagger.Lazy<WalletService>,
    /** Opened notices (iOS d866f750 `GiftLinkWatch`). */
    private val giftLinkWatch: dagger.Lazy<GiftLinkWatch>,
    /** The gift in the giver's chat (iOS 0e2946a6). */
    private val giftRequestChat: dagger.Lazy<GiftRequestChat>,
) {
    /** [NETWORK]: a gift's address couldn't be checked for history; [NO_ADDRESS]: every one made for it had one (iOS
     *  1e8a5e22, audit 2026-12-06 L13). */
    enum class Failure { GONE, SIGNED_OUT, NETWORK, NO_ADDRESS }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()

    private val _states = MutableStateFlow<Map<String, KaspaGiftState>>(emptyMap())

    /** What's known of each gift, by its address; one that isn't there is [KaspaGiftState.Unknown] ([state]). */
    val states: StateFlow<Map<String, KaspaGiftState>> = _states.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())

    /** Addresses being opened or taken back. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    private val _given = MutableStateFlow<List<KaspaGiftGiven>>(emptyList())

    /** Every gift given, ones whose Kaspa never left among them: [sent] is what to list. */
    val given: StateFlow<List<KaspaGiftGiven>> = _given.asStateFlow()

    private val _openedHere = MutableStateFlow<Set<String>>(emptySet())

    /** Opened by this account, on this phone, by address: whose a spent link was, when it's tapped again. */
    val openedHere: StateFlow<Set<String>> = _openedHere.asStateFlow()

    private val prefs by lazy { CovenantStore.prefs(context) }

    private var account: String? = null
    private var isLoaded = false

    /** The signed-in account's data was just deleted: nothing of it is written back while it leaves. */
    private var isDeleted = false

    /** Remembered: screens ask as they're drawn. By the giver's address and the ending (audit 2026-12-05 M2). */
    private val links = HashMap<Pair<String, Long>, KaspaGiftLink>()

    /** What became of gifts that are over, by address: the chain's word, which nothing changes. */
    private var over: Map<String, String> = emptyMap()

    private class JustSent(val state: KaspaGiftState, val at: Long)

    /** What this phone has just sent, until the chain shows it: the coins stay listed a few seconds, and someone opening
     *  one at the very moment it goes back settles who got it. */
    private val justSent = HashMap<String, JustSent>()
    private var runningFor: String? = null

    /** Gifts whose Kaspa was seen gone before the history showed the spend, followed once (iOS 68c27b0d `followedGone`).
     *  Under [lock]. */
    private val followedGone = HashSet<String>()

    /** Until the next gift ends, while K is open. */
    private var wake: Job? = null

    init {
        // Log Out, a switch and Delete Account: nothing of the account left stays in memory (iOS audit 2026-12-04 M23)
        scope.launch { walletManager.signedInAddressFlow.collect { load() } }
        // histories and the Explorer call a send to one by its name
        scope.launch { _given.collect { given -> OwnCovenants.setGifts(given.mapTo(HashSet()) { it.address.lowercase() }) } }
    }

    // The account they belong to

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value

    /** The account left, or was deleted: nothing of it stays to be written back. */
    fun reset() {
        synchronized(lock) {
            account = null
            isLoaded = false
            clear()
        }
    }

    private fun clear() {
        wake?.cancel()
        wake = null
        links.clear()
        justSent.clear()
        over = emptyMap()
        runningFor = null
        _states.value = emptyMap()
        _busy.value = emptySet()
        _given.value = emptyList()
        unreadableGiven = emptyList()
        _openedHere.value = emptySet()
        // the next account follows its own (iOS 7d3fc478, audit 2026-12-07-2 L3)
        followedGone.clear()
        discovery = null
    }

    /** Saved gifts of this account's own key this build couldn't read, written back unchanged on every save (iOS 1c54aa68). */
    private var unreadableGiven: List<com.google.gson.JsonElement> = emptyList()

    /** A saved list that isn't a list at all: copied aside once, so a later save can't lose it (iOS `SavedList.setAside`). */
    private fun setAside(key: String, text: String) {
        val aside = SavedJsonList.asideKey(key)
        if (!prefs.contains(aside)) prefs.edit().putString(aside, text).apply()
        Log.w(TAG, "A saved list was unreadable: kept aside")
    }

    /** How far [discover] read one giver's gift addresses, kept while K runs, so a failed read resumes where it stopped
     *  (iOS 1c54aa68 `Discovery`, audits 2026-12-10 M10, 2026-12-10-3 R7). The end reaches 2 days past the longest gift,
     *  so a day-old range still covers anything given since. */
    private class Discovery(val key: String, val madeAt: Long, val end: Long, val now: Long, var next: Int)
    private var discovery: Discovery? = null

    /** The signed-in account, its own read again after a switch. */
    private fun load(): String? = synchronized(lock) {
        val now = signedIn()
        if (isLoaded && now == account) return@synchronized now
        clear()
        account = now
        isLoaded = true
        isDeleted = false
        if (now == null) return@synchronized null
        // Audit 2026-12-05 M2: the gifts of this account's earlier Chatting Addresses too, each still under its own address
        val owners = givers(now)
        // entry by entry: one gift this build can't read no longer empties the list, losing the gifts to take back; its
        // own (this account's key) are written back unchanged (iOS 1c54aa68, audit 2026-12-10-3 M1)
        val ownText = prefs.getString(CovenantStore.giftsGiven(now), null)
        val ownRead = KaspaGiftStorage.readGiven(ownText)
        if (ownRead.notAList && ownText != null) setAside(CovenantStore.giftsGiven(now), ownText)
        unreadableGiven = ownRead.unreadable
        _given.value = CovenantOwners.mergeGiven(owners.map {
            it to if (it == now) ownRead.items else KaspaGiftStorage.decodeGiven(prefs.getString(CovenantStore.giftsGiven(it), null))
        })
        _openedHere.value = owners.flatMap { KaspaGiftStorage.decodeNames(prefs.getString(CovenantStore.giftsOpened(it), null)) }.toSet()
        over = CovenantOwners.mergeTexts(owners.map { WaitingPeriodStorage.decodeTexts(prefs.getString(CovenantStore.giftsOver(it), null)) })
        _states.value = over.mapValues { KaspaGiftState.fromSaved(it.value) }
        now
    }

    private fun isStill(owner: String): Boolean = load() == owner

    /** [owner], then the Chatting Addresses it had before (audit 2026-12-05 M2). */
    private fun givers(owner: String): List<String> =
        CovenantOwners.addresses(owner, runCatching { walletManager.previousChattingAddressesOnNetwork(owner) }.getOrDefault(emptyList()))

    /** One of this account's Chatting Addresses, now or before. */
    private fun isOwnGiver(address: String, owner: String): Boolean = givers(owner).any { it.equals(address, ignoreCase = true) }

    /** Runs [block] on [owner]'s own, or not at all once another account is here. */
    private inline fun <T : Any> ifStill(owner: String, block: () -> T): T? = synchronized(lock) { if (load() == owner) block() else null }

    /** [now]: on disk before it returns (a gift is written down before its Kaspa moves). Called with the lock held. */
    private fun save(now: Boolean = false) {
        val owner = account ?: return
        if (isDeleted) return
        val editor = prefs.edit()
            .putString(CovenantStore.giftsGiven(owner), SavedJsonList.keeping(KaspaGiftStorage.encodeGiven(_given.value), unreadableGiven))
            .putString(CovenantStore.giftsOver(owner), WaitingPeriodStorage.encodeTexts(over))
            .putString(CovenantStore.giftsOpened(owner), KaspaGiftStorage.encodeNames(_openedHere.value))
        if (now) editor.commit() else editor.apply()
        giftLinkWatch.get().changed()
    }

    /** Given and sent, not yet opened or back: the push service watches these ([GiftLinkWatch], iOS d866f750). Every
     *  Chatting Address's gifts of this account's (audit 2026-12-05 M2). Newest first: the push registration keeps the
     *  newest 100 (audit 2026-12-05-2 L10). */
    val waitingAddresses: List<String>
        get() = synchronized(lock) {
            if (load() == null) return@synchronized emptyList()
            _given.value.filter { (it.txId != null || it.isUnsure) && it.address !in over }
                .sortedByDescending { it.createdAt }
                .map { it.address.lowercase() }
        }

    /** Delete Account: everything saved of [walletAddress]. */
    fun removeAllData(walletAddress: String) {
        synchronized(lock) {
            if (account.equals(walletAddress, ignoreCase = true)) {
                clear()
                isDeleted = true
            }
            prefs.edit().apply { CovenantStore.giftKeys(walletAddress).forEach { remove(it) } }.commit()
        }
    }

    /** Called with the lock held. */
    private fun update(address: String, now: Boolean = false, change: (KaspaGiftGiven) -> KaspaGiftGiven) {
        if (_given.value.none { it.address == address }) return
        _given.value = _given.value.map { if (it.address == address) change(it) else it }
        save(now)
    }

    /** What's over stays over. Called with the lock held. */
    private fun setState(address: String, state: KaspaGiftState) {
        if (address !in over) _states.value = _states.value + (address to state)
    }

    // One's own links

    /** The chatting address's key, as the scripts have it. */
    private fun ownKey(owner: String): ByteArray? =
        runCatching { KaspaAddress.decode(owner.lowercase()) }.getOrNull()?.takeIf { (version, key) -> version.toInt() == 0 && key.size == 32 }?.second

    /** The link of a gift given, worked out from the words; null signed out. [address]: the gift's own, which says which of
     *  this account's Chatting Addresses made it (audit 2026-12-05 M2). */
    suspend fun ownLink(expiresAt: Long, address: String? = null): KaspaGiftLink? = withContext(Dispatchers.Default) {
        val owner = load() ?: return@withContext null
        link(expiresAt, owner, CovenantOwners.giverOf(_given.value, expiresAt, address, owner))
    }

    /** The words take a moment the first time: off the main thread. [giver]: the Chatting Address that made it. */
    private fun link(expiresAt: Long, owner: String, giver: String = owner): KaspaGiftLink? {
        val cacheKey = giver.lowercase() to expiresAt
        synchronized(lock) { if (account == owner) links[cacheKey]?.let { return it } }
        val root = CovenantKeys.root(walletManager, owner) ?: return null
        val sender = ownKey(giver) ?: return null
        var made = KaspaGiftLink.own(root, sender, expiresAt) ?: return null
        // a testnet one given before testnet's links had their own (iOS f5def5c8, audit 2026-12-05 M1)
        if (com.kachat.app.util.KaspaNetwork.isTestnet) {
            val givenThen = synchronized(lock) {
                if (account == owner) _given.value.filter { it.expiresAt == expiresAt }.map { it.address } else emptyList()
            }
            if (givenThen.isNotEmpty() && givenThen.none { it.equals(made.gift.address, ignoreCase = true) }) {
                KaspaGiftLink.of(CovenantKeys.derive(root, KaspaGiftLink.secretName(expiresAt, testnet = false), 16), sender, expiresAt)
                    ?.takeIf { older -> givenThen.any { it.equals(older.gift.address, ignoreCase = true) } }
                    ?.let { made = it }
            }
        }
        ifStill(owner) { links[cacheKey] = made }
        return made
    }

    /**
     * A gift to send, that can be opened until [untilMs] (rounded up, [KaspaGiftSlots]); null signed out.
     * Make it again as the Review opens: its time counts from then.
     */
    suspend fun draft(untilMs: Long, excluding: Set<Long> = emptySet()): KaspaGiftDraft? = withContext(Dispatchers.Default) {
        val owner = load() ?: return@withContext null
        val expiresAt = KaspaGiftSlots.free(untilMs, _given.value.mapTo(HashSet()) { it.expiresAt } + excluding) ?: return@withContext null
        val link = link(expiresAt, owner) ?: return@withContext null
        if (isStill(owner)) KaspaGiftDraft(link, owner) else null
    }

    /**
     * [first], or one for another slot when its address has any history (iOS f5def5c8, audit 2026-12-05 M1, L1): another
     * phone of this account, or a reinstall, may have given one for the same moment. Right before the send. A read that
     * fails (asked twice) is never "unused", and the last draft made is checked too: either stops the send with its
     * reason ([Failure.NETWORK], [Failure.NO_ADDRESS]; iOS 1e8a5e22, audit 2026-12-06 L13).
     */
    suspend fun withoutHistory(first: KaspaGiftDraft, untilMs: Long): KaspaGiftDraft = pickWithoutHistory(
        first,
        addressOf = { it.address },
        slotOf = { it.link.expiresAt },
        usedState = { address -> walletService.get().spendingAddressUsedState(address, skipSessionCache = true) },
        next = { skipped -> this.draft(untilMs, skipped) },
    )

    /** When a gift given until [untilMs] would end; null with nothing free. */
    fun freeExpiry(untilMs: Long): Long? = KaspaGiftSlots.free(untilMs, _given.value.mapTo(HashSet()) { it.expiresAt })

    /**
     * Once per account on this phone: gifts still waiting that only the words know of (iOS audit 2026-12-04 M1, L11).
     * Notes bring them back too, with the ones that are over, but a note needs Kaspa on the Chatting Address.
     */
    private suspend fun discover(owner: String) {
        // Audit 2026-12-05 M2: with each Chatting Address's key this account had, each once
        for (giver in givers(owner)) {
            discover(owner, giver)
            if (!isStill(owner)) return
        }
    }

    private suspend fun discover(owner: String, giver: String) {
        // Every two weeks per giver on this phone, on Wi-Fi (iOS 75f61141, audit 2026-12-20 M8: once ever missed a gift given on
        // another device after it): a look costs nearly a full discovery (the range reaches the longest gift's end), so not more
        // often; a gift found late is still taken back. Holds when the last look finished.
        val lookedKey = CovenantStore.giftsLooked(giver)
        val expensive = runCatching { com.kachat.app.services.ForegroundBeat.isExpensivePath() }.getOrDefault(false)
        val lookedAt = when (val saved = prefs.all[lookedKey]) {
            is Long -> saved
            // `true` from older builds is a look at an unknown time: one full look from the first moment, on Wi-Fi, never
            // "looked just now", which left the gap before the update unlooked at (iOS 953af3a1, audit 2026-12-21 L-Gifts)
            true -> if (expensive) return else 0L
            else -> 0L
        }
        if (lookedAt > 0L && (System.currentTimeMillis() - lookedAt < REDISCOVER_EVERY_MS || expensive)) return
        // a look again starts a day before the last one finished: a gift given since ends after it
        val firstMoment = if (lookedAt > 0L) maxOf(KaspaGiftSlots.FIRST, KaspaGiftSlots.quarterFrom(lookedAt - 86_400_000L)) else KaspaGiftSlots.FIRST
        val root = CovenantKeys.root(walletManager, owner) ?: return
        val sender = ownKey(giver) ?: return
        val key = "$owner|$giver".lowercase()
        val cached = synchronized(lock) {
            discovery?.takeIf { it.key == key && System.currentTimeMillis() - it.madeAt < 86_400_000L }
        }
        val d = cached ?: run {
            val now = System.currentTimeMillis()
            Discovery(key, now, now + KaspaGift.LONGEST_MS + 2 * 86_400_000L, now, 0).also { synchronized(lock) { discovery = it } }
        }
        // the very same moments as when it started, read from the first chunk not read yet (iOS 1c54aa68, audit 2026-12-10 M10)
        // a look again covers every minute since a day before the last one (90 days at most), not only the last 30 days: a short
        // gift given after a look ends on a minute the next look could miss (iOS 953af3a1, audit 2026-12-21 L-Gifts)
        val minutesFrom = if (lookedAt > 0L) maxOf(lookedAt - 86_400_000L, d.now - 90 * 86_400_000L) else null
        val chunks = KaspaGiftSlots.endings(firstMoment, d.end, d.now, minutesFrom).chunked(1_000)
        for ((index, endings) in chunks.withIndex()) {
            if (index < d.next) continue
            val all = HashMap<String, Long>()
            for (some in endings.chunked(50)) {
                coroutineContext.ensureActive()
                all.putAll(KaspaGiftSlots.addresses(root, sender, some))
            }
            if (!isStill(owner)) return
            val coins = try {
                network.coins(all.keys.toList(), allowRestFallback = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // not looked at to the end: again the next time
                Log.w(TAG, "Looking for gifts: ${e.message}")
                return
            }
            // by the asked address, also when the pool left a coin's address empty (iOS 1c54aa68, audit 2026-12-10-3 R4)
            for ((address, found) in UtxosByAddress.group(coins.filter { isReal(it) }, all.keys)) {
                val expiresAt = all[address] ?: all.entries.firstOrNull { it.key.equals(address, ignoreCase = true) }?.value ?: continue
                val coin = found.maxByOrNull { it.utxoEntry.amount } ?: continue
                ifStill(owner) {
                    if (_given.value.none { it.address == address }) {
                        _given.value = _given.value + KaspaGiftGiven(
                            address = address, expiresAt = expiresAt, amountSompi = ContractSpend.total(found),
                            txId = coin.outpoint.transactionId.lowercase(), createdAt = System.currentTimeMillis(), giver = giver,
                        )
                        save()
                    }
                } ?: return
            }
            synchronized(lock) { if (discovery?.key == key) discovery?.next = index + 1 }
        }
        ifStill(owner) { if (!isDeleted) prefs.edit().remove(lookedKey).putLong(lookedKey, System.currentTimeMillis()).apply() }
        synchronized(lock) { if (discovery?.key == key) discovery = null }
    }

    // Giving

    /**
     * Right before the Kaspa leaves: whatever happens next, K knows where it went. Returns once it's on disk; throws
     * [KaspaGiftException] when the account it was made for has left, and then nothing may be sent.
     */
    suspend fun willSend(draft: KaspaGiftDraft, amountSompi: Long) {
        withContext(Dispatchers.IO) {
            ifStill(draft.owner) {
                _given.value = _given.value.filter { it.address != draft.address } + KaspaGiftGiven(
                    address = draft.address, expiresAt = draft.link.expiresAt, amountSompi = amountSompi, createdAt = System.currentTimeMillis(),
                    giver = draft.owner,
                )
                save(now = true)
            }
        } ?: throw KaspaGiftException(Failure.SIGNED_OUT)
    }

    /** It's on its way: the note goes after it. */
    fun didSend(draft: KaspaGiftDraft, txId: String) {
        ifStill(draft.owner) { update(draft.address) { it.copy(txId = txId.lowercase()) } } ?: return
        lookSoon(draft.owner)
    }

    /** Its fee was raised while it waited ([com.kachat.app.services.SlowSends], iOS 47463893 `sendReplaced`): the gift names
     *  the try that counts, and what it puts on the gift ([sompi]) when the raised fee came out of the amount. */
    fun sendReplaced(owner: String, old: String, new: String, sompi: Long? = null) {
        ifStill(owner) {
            val item = _given.value.firstOrNull { it.txId == old.lowercase() } ?: return@ifStill Unit
            update(item.address) { given ->
                given.copy(txId = new.lowercase(), amountSompi = sompi?.takeIf { it > 0 } ?: given.amountSompi)
            }
        }
    }

    /** A send whose answer was lost: its address says whether it went. */
    fun didLose(draft: KaspaGiftDraft) {
        ifStill(draft.owner) { update(draft.address) { it.copy(isUnsure = true) } } ?: return
        lookSoon(draft.owner)
    }

    /** Once, to one's own address. It waits for Kaspa on the Chatting Address: the gift doesn't need it to be opened. */
    private suspend fun sendNote(address: String, owner: String) {
        val item = _given.value.firstOrNull { it.address == address } ?: return
        val txId = item.txId ?: return
        if (item.isNoted || !isStill(owner)) return
        val text = KaspaGiftNote(address = item.address, amountSompi = item.amountSompi, expiresAt = item.expiresAt, txId = txId).text
        try {
            // never the first-contact tag: it isn't a message, and it's to oneself
            walletService.get().sendKasiaMessage(owner, text, firstContactTag = false, owner = owner)
            ifStill(owner) { update(address) { it.copy(isNoted = true) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "A gift's note didn't go: ${e.message}")
        }
    }

    /** One of ours read back on another phone, or after typing the words in: it can come back from here too. */
    fun noteOwn(note: KaspaGiftNote, atMs: Long) {
        scope.launch {
            val owner = load() ?: return@launch
            val address = note.address.lowercase()
            if (_given.value.any { it.address == address }) return@launch
            // only the day is used: the link is made again from it and the words, and has to be the one named; by any of this
            // account's Chatting Addresses (audit 2026-12-05 M2)
            val giver = givers(owner).firstOrNull { link(note.expiresAt, owner, it)?.gift?.address == address } ?: return@launch
            ifStill(owner) {
                if (_given.value.none { it.address == address }) {
                    _given.value = _given.value + KaspaGiftGiven(
                        address = address, expiresAt = note.expiresAt, amountSompi = note.amountSompi, txId = note.txId, createdAt = atMs, isNoted = true,
                        giver = giver,
                    )
                    save()
                }
            }
        }
    }

    // What became of one

    fun state(address: String): KaspaGiftState = _states.value[address] ?: KaspaGiftState.Unknown

    /** A gift this account's Chatting Address gave (iOS 217f59ed `KaPostGiftCard.isOwn`). */
    fun isOwn(link: KaspaGiftLink): Boolean = signedIn()?.equals(link.gift.senderAddress, ignoreCase = true) == true

    /** Called with the lock held. */
    private fun recentlySent(address: String): KaspaGiftState? = justSent[address]?.takeIf { System.currentTimeMillis() - it.at < 90_000L }?.state

    /** Asks the network. */
    suspend fun refresh(gift: KaspaGift): KaspaGiftState = withContext(Dispatchers.Default) { refreshNow(gift) }

    /** [prefetched]: this address's coins from [runNow]'s one read for all of them (iOS 1c54aa68, audit 2026-12-10-2 L10). */
    private suspend fun refreshNow(gift: KaspaGift, prefetched: List<UtxoEntry>? = null): KaspaGiftState {
        val owner = load() ?: return KaspaGiftState.Unknown
        val address = gift.address
        val known = state(address)
        if (synchronized(lock) { address in over }) return known
        val coins = try {
            prefetched ?: coins(address)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return known
        }
        // a speck sent to a gift that was opened isn't the gift waiting again (iOS f5def5c8, audit 2026-12-05 L2): less
        // than it was, or than a gift's least, the history says
        val held = ContractSpend.total(coins)
        val least = synchronized(lock) { _given.value.firstOrNull { it.address == address }?.amountSompi?.div(2) } ?: 10_000_000L
        if (coins.isNotEmpty() && (held >= least || synchronized(lock) { recentlySent(address) } != null)) {
            val waiting = KaspaGiftState.Waiting(held)
            return ifStill(owner) { recentlySent(address) ?: waiting.also { setState(address, it) } } ?: known
        }
        // nothing there: not landed yet, or already spent, by one of the two
        val history = network.history(address, 1_000) ?: return known
        if (!isStill(owner)) return known
        val outcome = KaspaGiftHistory.outcome(gift, history, owner) { GiftLinkWatch.wasTakenBackHere(context, it) }
        if (outcome == null) {
            // its Kaspa left, and the history doesn't say how yet: read again over the next minutes, once per gift (a funded
            // one: what's known of it is nothing yet right after K opens) (iOS 68c27b0d)
            // never one funded minutes ago, whose coin may not be read yet (iOS 7d3fc478, audit 2026-12-07-2 L3)
            val now = System.currentTimeMillis()
            val follow = synchronized(lock) {
                GiftLinkWatchRules.followsGone(
                    held = coins.isNotEmpty(),
                    funded = _given.value.any { it.address == address && it.txId != null && GiftLinkWatchRules.fundedLongEnough(it.createdAt, now) },
                    followedBefore = address in followedGone,
                ).also { if (it) followedGone.add(address) }
            }
            if (follow) giftLinkWatch.get().followOpened(restart = false)
            return ifStill(owner) {
                if (recentlySent(address) == null && known == KaspaGiftState.Unknown) setState(address, KaspaGiftState.Empty)
                state(address)
            } ?: known
        }
        // one of ours paid to this account went home, whichever Chatting Address made it (audit 2026-12-05 M2)
        val wentHome = outcome.wentHome || (outcome.isOurs && isOwnGiver(gift.senderAddress, owner))
        val state = if (wentHome) KaspaGiftState.Returned(outcome.sompi) else KaspaGiftState.Opened(outcome.sompi)
        val isOwnGift = ifStill(owner) {
            // two people can open one at the same moment: whose it is, the chain says (iOS audit 2026-12-04 M7)
            noteOpened(address, outcome.isOurs && !wentHome)
            // other people's gifts (cards in chats) are kept too, so a read one isn't asked again, but no more than a few hundred of
            // them (iOS 75f61141, audit 2026-12-20: never trimmed); one's own always stay
            over = CovenantOwners.trimOthers(over + (address to (state.saved ?: "")), _given.value.map { it.address }.toSet() + address)
            _states.value = _states.value + (address to state)
            save()
            _given.value.any { it.address == address }
        } ?: return known
        // a spend not in a block yet reads 0: now, so "Your gift has returned" isn't lost to a 1970 date (iOS 7d3fc478, audit
        // 2026-12-07-2 L1)
        val at = outcome.openedAt(gift.expiresAt, justSentHere = synchronized(lock) { recentlySent(address) } != null)
        // whoever gave it joins Chats, with the gift in it, so a thank-you is one tap away (iOS 0e2946a6, owner 2026-12-07):
        // filed once the chain says this account got it, so a lost answer still files it and a lost race never does; read,
        // with no banner, since the opener did it (iOS 7d3fc478, audit 2026-12-07-2 L2). The giver is in the gift's own script.
        // the note owed for it is filed now, or never: someone else's spend (iOS 7d3fc478, audit 2026-12-07-3 M8)
        forgetUnnoted(gift, owner)
        if (outcome.isOurs && !wentHome && !isOwnGiver(gift.senderAddress, owner)) {
            val amount = "${KaspaUnit.plain(outcome.sompi)} ${KaspaUnit.symbol}"
            giftRequestChat.get().postNote(
                id = outcome.txId?.takeIf { it.isNotBlank() } ?: GiftRequestChat.noteId("gift:$address"), address = gift.senderAddress,
                text = covenantText(R.string.gn0e_sent_you_gift, "Sent you a gift: $amount", amount),
                icon = GiftRequestChat.NOTE_GIFT, atMs = at, accepted = true, quiet = true,
            )
        }
        // someone else opened one this account gave (owner, 2026-12-05; iOS d866f750): who, in the bell and as a banner, unless
        // its push (`gift_opened`) already said so (once: a gift already over never gets here)
        if (!wentHome && !outcome.isOurs && isOwnGift) {
            giftLinkWatch.get().announceOpened(
                GiftLinkWatch.GIFT, outcome.txId.orEmpty(), outcome.opener, outcome.sompi, at, owner = owner,
            )
        }
        // its time ran out and it came home (owner, 2026-12-05; iOS e15d1503): in the bell, and as a banner while it's news,
        // unless its push (`gift_opened`) already said so. One taken back by hand says it was returned, never opened (iOS
        // 5f571d4d, owner 2026-12-25)
        if (wentHome && isOwnGift) {
            giftLinkWatch.get().announceReturned(
                address, outcome.txId, outcome.sompi, at, owner, byHand = outcome.entry != KaspaGift.Entry.TAKE_BACK,
            )
        }
        return state
    }

    /** [gift], opened here, owes its giver a note until a read sees the spend ([UnnotedGifts]; iOS 7d3fc478 `rememberUnnoted`,
     *  audit 2026-12-07-3 M8). Kept under [owner] whoever is signed in by then. */
    private fun rememberUnnoted(gift: KaspaGift, owner: String) {
        val key = CovenantStore.giftsUnnoted(owner)
        synchronized(lock) {
            if (isDeleted) return
            val list = KaspaGiftStorage.decodeNames(prefs.getString(key, null))
            val next = UnnotedGifts.adding(list, UnnotedGifts.entry(gift))
            if (next != list) prefs.edit().putString(key, KaspaGiftStorage.encodeNames(next)).apply()
        }
    }

    private fun forgetUnnoted(gift: KaspaGift, owner: String) {
        val key = CovenantStore.giftsUnnoted(owner)
        synchronized(lock) {
            val list = KaspaGiftStorage.decodeNames(prefs.getString(key, null))
            val entry = UnnotedGifts.entry(gift)
            if (entry in list) prefs.edit().putString(key, KaspaGiftStorage.encodeNames(list - entry)).apply()
        }
    }

    /** The gifts opened here whose note isn't filed yet, read again ([refreshNow] files it, or drops it for someone else's
     *  spend); one gone two days past its end is dropped (iOS 7d3fc478 `refreshUnnoted`, audit 2026-12-07-3 M8). */
    private suspend fun refreshUnnoted(owner: String) {
        val entries = synchronized(lock) { KaspaGiftStorage.decodeNames(prefs.getString(CovenantStore.giftsUnnoted(owner), null)) }
        for (entry in entries) {
            val gift = UnnotedGifts.gift(entry) ?: continue
            if (!isStill(owner)) return
            if (UnnotedGifts.givenUp(gift.expiresAt, System.currentTimeMillis())) {
                forgetUnnoted(gift, owner)
                continue
            }
            try {
                refreshNow(gift)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "A gift's owed note wasn't read: ${e.message}")
            }
        }
    }

    /** Called with the lock held. */
    private fun noteOpened(address: String, isOurs: Boolean) {
        if (isOurs == (address in _openedHere.value)) return
        _openedHere.value = if (isOurs) (_openedHere.value + address).toList().takeLast(200).toSet() else _openedHere.value - address
        save()
    }

    /** Without the specks anyone can send there to get in the way. */
    private fun isReal(coin: UtxoEntry): Boolean = coin.utxoEntry.amount >= 1_000_000L && coin.utxoEntry.covenantId.isNullOrEmpty()

    /** What's on a gift's address; the largest first, as many as one transaction carries easily. */
    private suspend fun coins(address: String): List<UtxoEntry> {
        // only the REST API answered, its empty answer too: no node answered is said, never "this gift isn't there any
        // more", and its coins are never spent (iOS 7d3fc478 `nodeAnsweredUtxos`, audits 2026-12-07-4 L2, 2026-12-08 L21,
        // 2026-12-08-4 L13)
        val sourced = network.coinsSourced(listOf(address))
        if (sourced.fromRest) throw java.io.IOException(com.kachat.app.services.NO_NODE_ANSWERED)
        return usable(sourced.coins)
    }

    /** One address's coins as [coins] keeps them. */
    private fun usable(read: List<UtxoEntry>): List<UtxoEntry> =
        read.filter { isReal(it) && it.utxoEntry.isPlainSpendable }.sortedByDescending { it.utxoEntry.amount }.take(20)

    // Opening, and taking back

    /**
     * Its Kaspa to the Chatting Address, with the link's key. The network fee comes out of it, so an empty wallet can open
     * one. For the one who made it, that's taking it back before its day. Throws [KaspaGiftException], or what the network
     * said (`UserFacingError` words both): look again with [refresh] after one.
     */
    suspend fun open(link: KaspaGiftLink) {
        scope.async { spend(link.gift, KaspaGift.Entry.OPEN, link.claimKey) }.await()
    }

    /** The spend's transaction id once it's out; null when there was nothing to do (iOS e15d1503). */
    private suspend fun spend(gift: KaspaGift, entry: KaspaGift.Entry, linkKey: ByteArray? = null): String? {
        val owner = load() ?: throw KaspaGiftException(Failure.SIGNED_OUT)
        val address = gift.address
        // taking back needs the key of the Chatting Address that made it, now or before (audit 2026-12-05 M2)
        val key = linkKey ?: ownPrivateKey(owner, gift.senderAddress) ?: throw KaspaGiftException(Failure.SIGNED_OUT)
        val isFree = ifStill(owner) {
            if (address in _busy.value) false else {
                _busy.value = _busy.value + address
                true
            }
        } ?: throw KaspaGiftException(Failure.SIGNED_OUT)
        if (!isFree) return null
        var txId: String? = null
        try {
            val coins = coins(address)
            if (!isStill(owner)) throw KaspaGiftException(Failure.SIGNED_OUT)
            if (coins.isEmpty()) {
                refreshNow(gift)
                throw KaspaGiftException(Failure.GONE)
            }
            val transaction = gift.spend(entry, coins, to = owner, privateKey = key)
            // known before the network says so: never "Received Kaspa" of its own
            txId = KaspaTransactionId.compute(transaction)
            addressActivityNotifier.get().markOwnTransaction(txId)
            // one's own gift taken back by hand: its push (`gift_opened`) says it was returned, never "Nobody opened your gift
            // link" (iOS 1e8a5e22, audit 2026-12-06 M11; iOS 5f571d4d)
            if (entry == KaspaGift.Entry.OPEN && isOwnGiver(gift.senderAddress, owner)) GiftLinkWatch.noteTakenBack(context, owner, txId)
            // someone else's gift: its note to the giver is owed until a read sees the spend, kept whatever the submit says
            // ([run] asks the chain whether this went or someone else's did; iOS 7d3fc478, audit 2026-12-07-3 M8)
            if (entry == KaspaGift.Entry.OPEN && !isOwnGiver(gift.senderAddress, owner)) rememberUnnoted(gift, owner)
            // an answer that was lost is thrown too: the gift's address says what happened, and a second try spends the
            // same coins
            network.submit(transaction)
            val sompi = ContractSpend.total(coins)
            val state = if (entry == KaspaGift.Entry.OPEN && !isOwnGiver(gift.senderAddress, owner)) KaspaGiftState.Opened(sompi) else KaspaGiftState.Returned(sompi)
            ifStill(owner) {
                justSent[address] = JustSent(state, System.currentTimeMillis())
                if (state is KaspaGiftState.Opened) noteOpened(address, isOurs = true)
                setState(address, state)
            } ?: return txId
            // (the giver's chat and its note come from what the chain says of it, [refreshNow]: iOS 7d3fc478, audit
            // 2026-12-07-2 L2)
        } finally {
            synchronized(lock) { _busy.value = _busy.value - address }
        }
        addressActivityNotifier.get().noteOwnActivity(setOf(owner), settling = true)
        scope.launch { walletService.get().refreshBalanceSettling() }
        // what the chain says of it, once it's there: read at 6, 20 and 60 s, so the giver's note comes soon (iOS 7d3fc478,
        // audit 2026-12-07-2 L2; once at 95 s before)
        scope.launch {
            for (wait in GiftLinkWatchRules.AFTER_SPEND_READS_S) {
                delay(wait * 1_000L)
                if (!isStill(owner)) return@launch
                // [refreshNow] reads a gift already over no more: once it's settled, nothing to wait for
                if (synchronized(lock) { address in over }) return@launch
                refreshNow(gift)
            }
        }
        return txId
    }

    /** [giver]'s key, when it's [owner] or one of its earlier Chatting Addresses (audit 2026-12-05 M2). */
    private fun ownPrivateKey(owner: String, giver: String = owner): ByteArray? =
        runCatching { walletManager.chattingPrivateKey(owner, giver) }.getOrNull()?.takeIf { AccountKey.belongsTo(it, giver) }

    /**
     * On opening K and coming back to it: notes still owed, sends whose outcome was lost, what became of the ones out
     * there, and gifts nobody opened, which come home by themselves.
     */
    suspend fun run(): Unit = scope.async { runNow() }.await()

    private suspend fun runNow() {
        val owner = load() ?: return
        synchronized(lock) {
            if (account != owner || isDeleted || runningFor == owner) return
            runningFor = owner
        }
        try {
            // gift notes an earlier build dated 1969 (a spend's 0 block time): now (iOS 68c27b0d `redateEpochNotes`)
            giftRequestChat.get().redateEpochNotes()
            discover(owner)
            if (!isStill(owner)) return
            // gifts opened here whose note to the giver isn't filed yet (iOS 7d3fc478, audit 2026-12-07-3 M8)
            refreshUnnoted(owner)
            if (!isStill(owner)) return
            // One node read for every gift still out, not one an address (iOS 1c54aa68, audit 2026-12-10-2 L10); a failed
            // one, or one only the REST API answered, leaves each to read its own, as before.
            val out = synchronized(lock) { _given.value.filter { it.address !in over }.map { it.address } }
            val batch: Map<String, List<UtxoEntry>>? = if (out.isEmpty()) null else try {
                val sourced = network.coinsSourced(out)
                if (sourced.fromRest) null else UtxosByAddress.group(sourced.coins, out).mapValues { usable(it.value) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (!isStill(owner)) return
            // the note waits for Kaspa on the Chatting Address: not tried while it's known to hold none (L10)
            val canPayNote = runCatching { walletService.get().let { !it.balanceKnown.value || it.balance.value != 0L } }.getOrDefault(true)
            for (item in _given.value) {
                if (!isStill(owner)) return
                if (synchronized(lock) { item.address in over }) continue
                val gift = link(item.expiresAt, owner, item.giver ?: owner)?.gift ?: continue
                if (gift.address != item.address) continue
                if (item.txId == null) findLost(item, owner)
                if (canPayNote) sendNote(item.address, owner)
                if (!isStill(owner) || _given.value.none { it.address == item.address }) continue
                val state = refreshNow(gift, batch?.let { it[item.address.lowercase()].orEmpty() })
                if (isExpired(item.expiresAt) && state is KaspaGiftState.Waiting && synchronized(lock) { recentlySent(item.address) } == null) takeBack(gift)
            }
            wakeForNext(owner)
            giftLinkWatch.get().changed()
        } finally {
            synchronized(lock) { if (runningFor == owner) runningFor = null }
        }
    }

    /** One given for a few minutes ends with K still open: it comes back then, not on the next opening (iOS ecf192bc). */
    private fun wakeForNext(owner: String) {
        ifStill(owner) {
            wake?.cancel()
            wake = null
            val next = nextLook(_given.value, over.keys, System.currentTimeMillis()) ?: return@ifStill Unit
            wake = scope.launch {
                delay(next)
                // not in the background, but waited for, not dropped (iOS 1c54aa68, audits 2026-12-10-2 L10, 2026-12-10-3 R3)
                AppActiveGate.awaitActive()
                // not from inside the job it would cancel
                scope.launch {
                    try {
                        if (isStill(owner)) runNow()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Looking again at a gift's end: ${e.message}")
                    }
                }
            }
            Unit
        }
    }

    /** The moments after a send: the payment's own change can pay for the note only once it's in a block. */
    private fun lookSoon(owner: String) {
        scope.launch {
            for (wait in listOf(3L, 12L, 30L, 60L, 120L)) {
                delay(wait * 1_000L)
                // never in the background, and waited for rather than skipped (iOS 1c54aa68, audit 2026-12-10-5 M12)
                AppActiveGate.awaitActive()
                if (!isStill(owner)) return@launch
                try {
                    runNow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Looking again after a send: ${e.message}")
                }
            }
        }
    }

    /** A send with no answer, or K closed in the middle of it: kept if the Kaspa is there, dropped a day later if not. */
    private suspend fun findLost(item: KaspaGiftGiven, owner: String) {
        val coins = try {
            coins(item.address)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        val coin = coins.firstOrNull()
        ifStill(owner) {
            if (coin != null) {
                update(item.address) { it.copy(txId = coin.outpoint.transactionId.lowercase(), amountSompi = ContractSpend.total(coins)) }
            } else if (System.currentTimeMillis() - item.createdAt > 86_400_000L) {
                // two looks: one lagging node isn't the last word on someone's Kaspa
                if (item.checks >= 1) {
                    _given.value = _given.value.filter { it.address != item.address }
                    save()
                } else {
                    update(item.address) { it.copy(checks = it.checks + 1) }
                }
            }
        }
    }

    private suspend fun takeBack(gift: KaspaGift) {
        try {
            // nobody opened it in time, and it goes home: "Your gift has returned" only once the chain says it did
            // ([refreshNow], keyed by its address, and its push's transaction): the one it was given to can still open it
            // at that very moment (iOS 1e8a5e22, audit 2026-12-06 M13)
            spend(gift, KaspaGift.Entry.TAKE_BACK)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Taking a gift back: ${e.message}")
        }
    }

    companion object {
        /** Well under the 30 days of minutes a look covers (iOS 953af3a1, audit 2026-12-21 L-Gifts), and a look again reaches
         *  back to the last one anyway (`minutesFrom`). */
        private const val REDISCOVER_EVERY_MS = 14L * 86_400_000L
        private const val TAG = "KaspaGifts"

        /** The network's own clock runs a little behind. */
        fun isExpired(expiresAt: Long, now: Long = System.currentTimeMillis()): Boolean = now > expiresAt + 180_000L

        /**
         * [first], or the next draft ([next], given the slots skipped) whose address has no history, up to five checked
         * (iOS 1e8a5e22 `send()`'s check, audit 2026-12-06 L13). A read that fails is asked again after [pause]; failing
         * twice it throws [Failure.NETWORK], never "unused". Every one used, or no other to make: [Failure.NO_ADDRESS].
         */
        internal suspend fun <D> pickWithoutHistory(
            first: D,
            addressOf: (D) -> String,
            slotOf: (D) -> Long,
            usedState: suspend (String) -> Boolean?,
            next: suspend (Set<Long>) -> D?,
            pause: suspend () -> Unit = { kotlinx.coroutines.delay(1_500L) },
        ): D {
            var current = first
            val skipped = HashSet<Long>()
            for (attempt in 0 until 5) {
                var used = usedState(addressOf(current))
                if (used == null) {
                    pause()
                    used = usedState(addressOf(current))
                }
                if (used == null) throw KaspaGiftException(Failure.NETWORK)
                if (!used) return current
                skipped += slotOf(current)
                current = (if (attempt < 4) next(skipped) else null) ?: throw KaspaGiftException(Failure.NO_ADDRESS)
            }
            throw KaspaGiftException(Failure.NO_ADDRESS)
        }

        /** How long until the next gift ends and can come back, in milliseconds; null for none in the next half day. One the
         *  network wouldn't give back yet (its clock runs behind) is tried again each minute for half an hour. */
        internal fun nextLook(given: List<KaspaGiftGiven>, over: Set<String>, now: Long): Long? = given.mapNotNull { item ->
            if (item.address in over || (item.txId == null && !item.isUnsure)) return@mapNotNull null
            val left = item.expiresAt + 185_000L - now
            when {
                left > 0L -> left.takeIf { it < 43_200_000L }
                left > -1_800_000L -> 60_000L
                else -> null
            }
        }.minOrNull()

        /** What Wallet's Gifts lists, the newest first: not one whose Kaspa never left. */
        fun sent(given: List<KaspaGiftGiven>, states: Map<String, KaspaGiftState>): List<KaspaGiftGiven> =
            given.filter { it.txId != null || it.isUnsure || states[it.address] is KaspaGiftState.Waiting }.sortedByDescending { it.createdAt }

        /** One of them hasn't been read yet, so what's still waiting in all isn't known (iOS 9eb1c52b). */
        fun isChecking(given: List<KaspaGiftGiven>, states: Map<String, KaspaGiftState>): Boolean =
            sent(given, states).any { (states[it.address] ?: KaspaGiftState.Unknown) == KaspaGiftState.Unknown }

        /** Still on their addresses, waiting to be opened or to come back. */
        fun lockedSompi(given: List<KaspaGiftGiven>, states: Map<String, KaspaGiftState>): Long = sent(given, states).fold(0L) { sum, item ->
            when (val state = states[item.address] ?: KaspaGiftState.Unknown) {
                is KaspaGiftState.Waiting -> ContractSpend.plus(sum, state.amount)
                KaspaGiftState.Unknown, KaspaGiftState.Empty -> ContractSpend.plus(sum, item.amountSompi)
                is KaspaGiftState.Opened, is KaspaGiftState.Returned -> sum
            }
        }
    }
}

/** What stopped a gift from being opened or sent; [message] is the localized reason. */
class KaspaGiftException(val failure: KaspaGiftManager.Failure) : IllegalStateException() {
    override val message: String
        get() = when (failure) {
            KaspaGiftManager.Failure.GONE ->
                covenantText(R.string.covcorebb_gift_gone, "This gift isn't there any more. It may have been opened or gone back.")
            KaspaGiftManager.Failure.SIGNED_OUT -> covenantText(R.string.covcorebb_sign_in_again, "Sign in again to do this.")
            KaspaGiftManager.Failure.NETWORK -> covenantText(R.string.covuibb_couldnt_reach, "Couldn't reach the network. Try again in a moment.")
            KaspaGiftManager.Failure.NO_ADDRESS -> covenantText(
                R.string.w1e8_gift_no_new_address,
                "K couldn't make a new address for this gift, so nothing was sent. Pick another time.",
            )
        }
}
