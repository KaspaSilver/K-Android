package com.kachat.app.services

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.stringOrFormat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local notifications for external receipts on any of the wallet's own SPENDING or COLD STORAGE
 * addresses, and plain transfers to the CHATTING address (iOS 56b75c8). Android port of iOS's
 * `AddressActivityNotifier.swift`.
 *
 * iOS drives this from live utxosChanged subscription events plus a foreground catch-up diff; so
 * does this ([watchLive]), with the poll left as the safety net while no node answers.
 * Android has no UTXO push subscription (chat delivery is poll/FCM based), so this runs the same
 * per-wallet BASELINE + DIFF algorithm on a foreground poll on the shared [ForegroundBeat] plus an
 * immediate pass on app-foreground ([onAppForeground]) - the catch-up half of the iOS design is
 * the whole engine here:
 *
 * - Per-wallet balance baselines persist across launches; the very first run for a wallet seeds
 *   them silently (no dredging up history as "new" receipts).
 * - A balance increase is attributed to recent transactions for that address; a tx whose inputs
 *   include ANY of our own addresses (chatting or spending) is a self-transfer and is
 *   suppressed. Unresolvable transactions notify anyway - missing real funds is worse than a
 *   rare duplicate. One notification per tx, outputs to our addresses summed.
 * - Handled txIds are persisted per wallet (cap 500) so live/catch-up passes never double-notify.
 * - [utxoActivityEvents] ALWAYS emits when watched balances change - a UI-refresh signal
 *   (payment composer's Available pill, Manage Addresses) deliberately separate
 *   from the notification decision and NOT gated by the Address Activity setting.
 * - The notification itself is gated by Settings > Notifications > Wallet > "Address Activity"
 *   (default ON) plus the global notifications toggle. The gates decide only what rings:
 *   baselines, handled marks and the catch-up floors follow every own address whatever they say,
 *   so turning a switch back on never announces what came while it was off (iOS 8cb4c88e, audit
 *   2026-11-24 notifications). Every receive goes in the bell, with the app-wide switches off too
 *   (iOS 01f71184, owner 2026-11-27: "the switches are the pings, not the record"), except on an
 *   address whose own switch is off or a Cold Storage account with Alerts Off, which stays out of
 *   the bell entirely, still marked handled (iOS 46bde0ad, owner 2026-12-01: [listsInBell]).
 *
 * The chatting address notifies too, for plain transfers only (no payload, iOS 56b75c8): a
 * KaChat chat payment or a handshake is the chat's own news and stays quiet. Its catch-up only
 * counts plain transfers newer than its last look ([chattingFloorKey]) - never a burst of old
 * payments - and it has no "Balance increased" fallback (its balance moves with every chat
 * payment too).
 */
@Singleton
class AddressActivityNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val networkService: NetworkService,
    private val settingsRepository: AppSettingsRepository,
    private val notificationHelper: NotificationHelper,
    private val notificationCenter: GlobalNotificationCenterStore,
    private val coldStorageManager: ColdStorageManager,
    /** KasSigner multisig wallets (iOS 345a03c3). Lazy: it marks its own sends here. */
    private val multisigManager: dagger.Lazy<MultisigManager>,
    /** Whether the push service is this device's notice source ([activeSinceMs]). */
    private val pushState: PushState,
    /** The balance on screen, read again when the Chatting Address's Kaspa moves. Lazy: it reaches this one through chats. */
    private val walletService: dagger.Lazy<WalletService>,
    /** Says at once when coins of ours move ([watchLive]). */
    private val nodePool: dagger.Lazy<NodePoolManager>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kachat.app.util.StartupSafety.logOnlyHandler("AddressActivityNotifier"))
    private val runMutex = Mutex()
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private var pollJob: Job? = null
    /** [watchLive]; it pauses itself in the background. */
    private var liveJob: Job? = null
    /** The addresses the node is asked to watch, as the last pass read them; none signed out. */
    private val liveWatched = MutableStateFlow<Set<String>>(emptySet())

    /** Always-emitted UI refresh event: the set of watched own addresses whose balance changed
     *  in the last diff pass. NOT gated by the Address Activity setting - consumers (Available
     *  pill, Manage Addresses, Cold Storage screens) refresh regardless of notification prefs. */
    private val _utxoActivityEvents = MutableSharedFlow<Set<String>>(extraBufferCapacity = 8)
    val utxoActivityEvents: SharedFlow<Set<String>> = _utxoActivityEvents

    /** The other, unfiltered event (iOS `.ownAddressActivity`): own-address balances changed - a catch-up pass that
     *  moved a baseline, or Kaspa K itself just moved ([noteOwnActivity]) - with no addresses named. An open Manage
     *  Addresses reloads on it as well as on the filtered [utxoActivityEvents] (iOS 1c54aa68 `ManageAddressesView`). */
    private val _ownAddressActivityEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val ownAddressActivityEvents: SharedFlow<Unit> = _ownAddressActivityEvents

    /** Kaspa of one's own has just moved by K's own hand (a gift opened, a send on hold over): the
     *  screens showing a balance read it again (iOS bbb15042 posts `.ownAddressActivity`). */
    fun noteOwnActivity(addresses: Set<String>, settling: Boolean = false) {
        _utxoActivityEvents.tryEmit(addresses)
        _ownAddressActivityEvents.tryEmit(Unit)
        // [settling]: the Kaspa it moves was only just sent, so a read right now can miss it (a node counts a coin
        // once a block holds it). Said again over the next seconds, so a balance on screen catches up on its own
        // instead of on the next screen (owner 2026-12-08: the balance stayed put after opening a gift).
        if (settling) {
            scope.launch {
                for (wait in SETTLING_REPEATS_MS) {
                    kotlinx.coroutines.delay(wait)
                    _utxoActivityEvents.tryEmit(addresses)
                }
            }
        }
    }

    init {
        WalletManager.freshAddressesHandedOut = { owner, indices -> noteFreshAddressesHandedOut(owner, indices) }
    }

    /**
     * A fresh, never-used address just handed out (Receive, Request Payment's Fresh Address, a card
     * buy, a swap payout): its baseline starts at 0 and its floor now, so the first payment counts
     * even when it lands before the catch-up's first look. Without this, that first look took the
     * paid balance as the baseline and the receive was never filed (K Android's audit; iOS f5def5c8
     * `noteFreshAddressesHandedOut`). Only for addresses with no baseline yet; one already tracked
     * keeps its own. Called from [WalletManager.hideWaitingReceiveAddresses].
     */
    private fun noteFreshAddressesHandedOut(owner: String, indices: List<Int>) {
        if (indices.isEmpty()) return
        scope.launch {
            val addresses = runCatching { walletManager.deriveSpendingAddresses(indices).values.toList() }.getOrDefault(emptyList())
            if (addresses.isEmpty()) return@launch
            runMutex.withLock {
                if (!isStillCurrent(owner)) return@withLock
                val baselines = loadBaselines(owner).toMutableMap()
                // a wallet's very first catch-up seeds everything silently anyway
                if (baselines.isEmpty()) return@withLock
                val nowMs = System.currentTimeMillis()
                var changed = false
                for (address in addresses) {
                    if (address.isEmpty() || address == owner || baselines[address] != null) continue
                    baselines[address] = 0L
                    if (catchUpFloor(address, owner) == null) setCatchUpFloor(nowMs, address, owner, persist = false)
                    changed = true
                }
                if (changed) {
                    persistFloors(owner)
                    saveBaselines(baselines, owner)
                }
            }
        }
    }

    // --- Lifecycle --------------------------------------------------------------------

    /**
     * When the app last came to the foreground (or this notifier started, on a cold launch). A
     * receive in a block before it came while the app was away: for an address the push service
     * watches, its `address_activity` push was the notice, and the catch-up only lists it in the
     * bell ("In the background and when closed, pushes alone"). The push ledger
     * ([NotificationHelper.pushArrived]) keeps only 30 minutes, so after a longer absence the
     * catch-up announced every receive again (iOS 8cb4c88e `activeSince`, audit 2026-11-24
     * notifications).
     */
    @Volatile private var activeSinceMs = System.currentTimeMillis()

    /** Called from the process lifecycle observer on foreground: immediate catch-up pass, then a
     *  foreground-only poll loop approximating iOS's live subscription events. The catch-up runs
     *  whatever the switches say, as iOS's `runCatchUpIfNeeded`: every receive goes in the bell
     *  (iOS 01f71184); only the beat's polls are skipped when no one needs them. */
    fun onAppForeground() {
        activeSinceMs = System.currentTimeMillis()
        scope.launch {
            try {
                runDiffPass()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Address activity catch-up failed", e)
            }
        }
        if (liveJob?.isActive != true) liveJob = scope.launch { watchLive() }
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (true) {
                // On the shared beat, so the radio wakes once per beat (audit 2026-11-25 B7, B3).
                ForegroundBeat.sleepUntilNextBeat(BEAT_OFFSET_MS)
                try {
                    runDiffPassIfWanted()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Address activity poll failed", e)
                }
            }
        }
    }

    /**
     * Baselines a skipped pass left behind: the next pass that runs files what came meanwhile in
     * the bell without ringing, so it is never announced late (a switch turned back on never
     * announces what came while it was off, iOS 8cb4c88e), yet still listed (iOS 01f71184).
     */
    @Volatile private var baselinesStale = false

    /**
     * A pass when someone needs it (audit 2026-11-25 B7): with Address Activity notifications on,
     * always; with them off, only while a screen that shows balances listens for
     * [utxoActivityEvents] (Wallet, Cold Storage, a funding gate). Otherwise skipped, and the
     * baselines are marked stale.
     */
    private suspend fun runDiffPassIfWanted() {
        val featureOn = settingsRepository.addressActivityNotificationsEnabled.first() &&
            settingsRepository.notificationsEnabled.first()
        if (!shouldPoll(featureOn, balanceScreenListening = _utxoActivityEvents.subscriptionCount.value > 0)) {
            baselinesStale = true
            return
        }
        runDiffPass()
    }

    /**
     * The node's own word that coins of ours moved (iOS `handleUtxoChangeNotification`): the balance
     * is read again at once, the screens showing an address that moved reload, and each transaction
     * that paid one of ours is looked up by its id and announced ([resolveAndNotifyLive]). The poll
     * stays as the safety net: what a look here couldn't settle is left for it, unmarked.
     */
    private suspend fun watchLive() {
        nodePool.get().liveUtxoChanges(liveWatched).collect { change ->
            val wallet = walletAddressOrNull()
            if (wallet == null || walletManager.isLoggedOut) return@collect
            val touched = change.added + change.removed
            if (wallet in touched) scope.launch { walletService.get().refreshBalance() }
            // the Chatting Address moves with every message sent, as in [runDiffPass]
            (touched - wallet).takeIf { it.isNotEmpty() }?.let { _utxoActivityEvents.tryEmit(it) }
            for ((txId, addresses) in livePayments(change, liveWatched.value)) {
                if (!inFlight.add(txId)) continue
                scope.launch {
                    try {
                        resolveAndNotifyLive(txId, addresses, wallet)
                    } finally {
                        inFlight.remove(txId)
                    }
                }
            }
        }
    }

    /** The payments [watchLive] is looking up right now: a coin named twice is looked up once. */
    private val inFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * One payment the node named (iOS `resolveAndNotifyLive`): its transaction is read by id, never
     * the address's history, which lists it a moment after the balance has already moved. Left
     * unmarked for the poll when REST can't read it, or still can't name who paid.
     */
    private suspend fun resolveAndNotifyLive(txId: String, paid: Set<String>, walletAddress: String) {
        val api = networkService.kaspaRestApi.value ?: return
        suspend fun read(): TransactionResponse? = try {
            api.getTransactionWithInputAddresses(txId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        var tx = read()
        var tries = 0
        while (tx == null && tries++ < LIVE_READ_RETRIES) {
            kotlinx.coroutines.delay(LIVE_READ_WAIT_MS)
            if (!isStillCurrent(walletAddress)) return
            tx = read()
        }
        if (tx == null) {
            Log.i(TAG, "Couldn't read ${txId.take(12)}, leaving it to the catch-up")
            return
        }
        // Seconds old, its senders often aren't named yet, and one of them may be you.
        tries = 0
        while (hasUnresolvedInputs(tx!!) && tries++ < LIVE_INPUT_RETRIES) {
            kotlinx.coroutines.delay(LIVE_INPUT_WAIT_MS)
            if (!isStillCurrent(walletAddress)) return
            read()?.let { tx = it }
        }
        val full = tx!!
        val inputs = full.inputs.mapNotNull { it.previousOutpointAddress }.filter { it.isNotEmpty() }
        val ownAll = liveWatched.value + multisigWalletOf.keys
        // The amounts are the transaction's own. The chatting address's only for a plain transfer.
        val hits = paid.filter { it != walletAddress || isPlainTransfer(full) }.associateWith { address ->
            saturatingSum(full.outputs.filter { it.scriptPublicKeyAddress == address }.map { it.amount })
        }.filterValues { it > 0L }
        val outside = hits.filterKeys { !isOwnTransfer(inputs, it, ownAll, multisigWalletOf) }
        if (outside.isNotEmpty() && hasUnresolvedInputs(full)) {
            Log.i(TAG, "Inputs of ${txId.take(12)} not resolved yet, leaving it to the catch-up")
            return
        }
        // a Cold Storage account rings by its own switch, whatever the spending one says (as [runDiffPass])
        val featureOn = settingsRepository.addressActivityNotificationsEnabled.first() && settingsRepository.notificationsEnabled.first()
        val rings = featureOn && outside.keys.any {
            (it in coldNotifyAddresses && isAddressSwitchOn(it)) || ringsOnReceiveNow(it, it == walletAddress)
        }
        runMutex.withLock {
            if (!isStillCurrent(walletAddress) || isHandled(txId, walletAddress)) return@withLock
            markHandled(txId, walletAddress)
            val listed = outside.filterKeys { listsInBell(it) }
            // with several, the tap opens the one that got the most (iOS `postReceiveNotification`)
            val opened = listed.maxByOrNull { it.value }?.key ?: return@withLock
            postReceive(saturatingSum(listed.values.toList()), opened, txId, banner = rings, landedOn = listed.size)
        }
        _ownAddressActivityEvents.tryEmit(Unit)
    }

    /** Called on background - the loop freezes with the process, matching the app's
     *  foreground-only sync design. Next foreground runs the catch-up diff. */
    fun onAppBackground() {
        pollJob?.cancel()
        pollJob = null
        // the debounced handled list is written before Android may end the process (iOS 01f71184)
        scope.launch { runMutex.withLock { flushHandledSave() } }
    }

    /** One immediate pass - used by the payment composer's post-send refresh path. */
    fun requestRefresh() {
        scope.launch {
            try {
                runDiffPass()
            } catch (e: Exception) {
                Log.w(TAG, "Address activity refresh failed", e)
            }
        }
    }

    // --- Watched sets -----------------------------------------------------------------

    private fun walletAddressOrNull(): String? = try { walletManager.getAddress() } catch (e: Exception) { null }

    /** Cold-storage receive address -> owning account's name (notification wording, iOS ba352a2
     *  `coldLabelByAddress`), for the current wallet's KasSigner accounts, 0..maxDerivedIndex. */
    @Volatile private var coldLabelByAddress: Map<String, String> = emptyMap()
    /** Cold addresses whose account has receive notifications switched off: still ours for the
     *  self-send check, never notified (iOS ba352a2 `coldMutedAddresses`). */
    @Volatile private var coldMutedAddresses: Set<String> = emptySet()
    /** The cold addresses whose receives the push service watches (`watch_only_addresses`, iOS
     *  428a797b `coldNotifySet`): accounts with Receive Notifications on, hidden slots left out. */
    @Volatile private var coldNotifyAddresses: Set<String> = emptySet()
    @Volatile private var coldFingerprint: String = ""
    /** Which multisig wallet (by id) each of its addresses belongs to, every one it watches: ours for
     *  the self-send check ([isOwnTransfer]). Only those whose receives are announced are in
     *  [coldNotifyAddresses], and only those have their balances read here (iOS 345a03c3). */
    @Volatile private var multisigWalletOf: Map<String, String> = emptyMap()

    /** Re-derives the cold address sets only when the wallet, network or an account's bound or
     *  switch changed - EC math per address, so never on every pass. */
    @Synchronized
    private fun refreshColdAddresses(walletAddress: String) {
        val accounts = try { coldStorageManager.getAccounts() } catch (e: Exception) { emptyList() }
        val hiddenByAccount = accounts.associate { account ->
            account.id to (runCatching { coldStorageManager.getHiddenIndices(account.id) }.getOrNull() ?: emptySet())
        }
        // KasSigner multisig wallets, mainnet only
        val multisig = if (MultisigManager.isAvailable) runCatching { multisigManager.get().currentWallets() }.getOrDefault(emptyList()) else emptyList()
        val fingerprint = walletAddress + "|" + com.kachat.app.util.KaspaNetwork.hrp + "|" +
            accounts.joinToString(",") {
                "${it.id}:${it.maxDerivedIndex}:${it.notifyOnReceive}:${hiddenByAccount[it.id].orEmpty().sorted().joinToString("+")}" +
                    ":${it.quantumList.joinToString("+") { q -> q.address }}"
            } + "|" + multisig.joinToString(",") {
                "${it.group.descriptor}:${it.notifyOnReceive}:${it.label}:${it.branch}:${it.lastReceive}:${it.nextChange}:" +
                    it.highest.entries.sortedBy { e -> e.key }.joinToString("+") { e -> "${e.key}=${e.value}" }
            }
        if (fingerprint == coldFingerprint) return
        val labels = HashMap<String, String>()
        val muted = HashSet<String>()
        val notify = HashSet<String>()
        for (account in accounts) {
            val root = com.kachat.app.util.KaspaExtendedPublicKey.parse(account.kpub).getOrNull()
                ?.let { runCatching { com.kachat.app.util.KaspaExtendedPublicKey.toDeterministicKey(it) }.getOrNull() }
                ?: continue
            val hidden = hiddenByAccount[account.id].orEmpty()
            for (index in 0..maxOf(0, account.maxDerivedIndex)) {
                val address = runCatching {
                    com.kachat.app.util.KaspaExtendedPublicKey.deriveChildAddress(root, chain = 0, index = index)
                }.getOrNull() ?: continue
                labels[address] = account.name
                if (!account.notifyOnReceive) muted.add(address)
                else if (index !in hidden) notify.add(address)
            }
            // the KasSigner quantum addresses added by scan, after the derived ones (iOS 961fc05a)
            account.quantumList.forEachIndexed { position, quantum ->
                val address = quantum.address.takeIf { it.isNotEmpty() } ?: return@forEachIndexed
                labels[address] = account.name
                if (!account.notifyOnReceive) muted.add(address)
                else if (ColdStorageManager.QUANTUM_INDEX_BASE + position !in hidden) notify.add(address)
            }
        }
        val walletOf = HashMap<String, String>()
        for (wallet in multisig) {
            for (place in wallet.places) {
                val address = runCatching { wallet.group.address(place) }.getOrNull() ?: continue
                walletOf[address] = wallet.id
                labels[address] = wallet.label
                // any cosigner's receive addresses, a few past the last one seen; change never rings
                if (wallet.notifyOnReceive && place.chain == com.kachat.app.util.MultisigPlace.RECEIVE && wallet.notifies(place)) notify.add(address)
                else muted.add(address)
            }
        }
        multisigWalletOf = walletOf
        coldLabelByAddress = labels
        coldMutedAddresses = muted
        coldNotifyAddresses = notify
        coldFingerprint = fingerprint
    }

    /**
     * The addresses the push service watches for Received KAS while the app is closed
     * (`watch_only_addresses`, iOS 428a797b `pushWatchOnlyAddresses`): the spending ones while
     * their switch is on and the Cold Storage ones whose account notifies; none with Address
     * Activity off or signed out. Not the chatting address: its receives come as chat pushes.
     * At most [MAX_PUSH_WATCHED], K's own pick ([pickPushWatched]).
     * Derives Cold Storage addresses, so off the main thread.
     */
    suspend fun pushWatchOnlyAddresses(): Set<String> {
        val all = notifyingWatchOnlyAddresses()
        if (all.size <= MAX_PUSH_WATCHED) return all
        val walletAddress = walletAddressOrNull() ?: return emptySet()
        return pickPushWatched(
            all, walletManager.allSpendingAddresses(), loadBaselines(walletAddress), multisig = multisigWalletOf.keys,
        )
    }

    /** Every address [pushWatchOnlyAddresses] picks from: those whose switches are on. What a push
     *  that arrived is checked against - the pick moves with the balances. */
    suspend fun notifyingWatchOnlyAddresses(): Set<String> {
        if (!settingsRepository.addressActivityNotificationsEnabled.first()) return emptySet()
        if (walletManager.isLoggedOut) return emptySet()
        val walletAddress = walletAddressOrNull() ?: return emptySet()
        // a chat-only account shows none of its words' other addresses, so nothing is said about them (iOS 5.7
        // `othersAreQuiet`)
        if (ChatOnly.isOn) return emptySet()
        refreshColdAddresses(walletAddress)
        val spending = walletManager.allSpendingAddresses().toSet()
        val set = HashSet<String>()
        if (settingsRepository.spendingReceiveNotifications.first()) set += spending
        set += coldNotifyAddresses
        set -= walletAddress
        // no chat push tells of a wallet-only account's Main Address; there the spending switch reads "When one of
        // your addresses receives Kaspa", so it covers the Main Address too (iOS 5.6, audit 2026-12-17-2)
        if (WalletOnly.isOn && settingsRepository.spendingReceiveNotifications.first()) set += walletAddress
        // an address whose own switch is off leaves it too (iOS b2d6775c `withoutMuted`)
        return withoutMuted(set, mutedForCurrentWallet())
    }

    // --- Per-address switch -----------------------------------------------------------

    /**
     * Addresses whose Received notification is off (iOS b2d6775c, owner 2026-11-28: Manage
     * Addresses' ⋮ turns one address off or on), for the current wallet, lowercased. Off keeps the
     * address out of the bell too (iOS 46bde0ad, owner 2026-12-01: [listsInBell]), not only the
     * ping. Kept out of the push registration too ([pushWatchOnlyAddresses]).
     */
    private val _mutedAddresses = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    val mutedAddresses: kotlinx.coroutines.flow.StateFlow<Set<String>> = _mutedAddresses
    @Volatile private var mutedLoadedForWallet: String? = null

    /** Guards the per-address switches only. Not the notifier's own monitor: that one is held
     *  by [refreshColdAddresses] while it derives every Cold Storage address, and Manage
     *  Addresses calls these on the main thread (audit 2026-11-29 B6). */
    private val mutedLock = Any()

    /** Loads the switches for the signed-in wallet when it isn't the one loaded (iOS
     *  `loadMutedIfNeeded`). Call when a screen that shows them appears. */
    fun reloadMutedForCurrentWallet() {
        val wallet = walletAddressOrNull() ?: return
        synchronized(mutedLock) {
            if (mutedLoadedForWallet == wallet) return
            mutedLoadedForWallet = wallet
            val stored = prefs.getStringSet(mutedKey(wallet), null)?.toSet() ?: emptySet()
            if (stored != _mutedAddresses.value) _mutedAddresses.value = stored
        }
    }

    private fun mutedForCurrentWallet(): Set<String> {
        reloadMutedForCurrentWallet()
        return _mutedAddresses.value
    }

    /** Turns one address's Received notification on or off (iOS b2d6775c `setAddressSwitch`); the
     *  push registration follows ([watchOnlyChanges]). */
    fun setAddressSwitch(on: Boolean, address: String) {
        reloadMutedForCurrentWallet()
        val wallet = walletAddressOrNull() ?: return
        synchronized(mutedLock) {
            val current = _mutedAddresses.value
            val next = toggledMuted(current, address, on)
            if (next == current) return
            _mutedAddresses.value = next
            prefs.edit().putStringSet(mutedKey(wallet), HashSet(next)).apply()
            watchOnlyChanges.value = watchOnlyChanges.value + 1
        }
    }

    /** Whether this address's own switch is on, whatever the app-wide switches say (iOS
     *  `isAddressSwitchOn`). */
    fun isAddressSwitchOn(address: String): Boolean = address.lowercase() !in mutedForCurrentWallet()

    /**
     * Whether a receive on this address goes in the bell at all (iOS 46bde0ad `listsInBell`, owner
     * 2026-12-01: "If you have notifications off for an address it should stay out entirely of the
     * bell"): its own switch, and for a Cold Storage address its account's Alerts. The app-wide
     * switches (notifications, Address Activity, the spending switch) still only decide the ping.
     * What's left out is still marked handled and folded into the baseline, so switching back on
     * never files it late.
     */
    fun listsInBell(address: String): Boolean {
        if (!isAddressSwitchOn(address)) return false
        val walletAddress = walletAddressOrNull()
        return listsInBell(
            switchOn = true,
            isColdOwn = address in coldLabelByAddress,
            coldNotifies = address in coldNotifyAddresses,
            isSpendingOrChatting = address == walletAddress || address in walletManager.allSpendingAddresses(),
        )
    }

    /** Whether a receive on this address rings right now (iOS `ringsOnReceive(_:isChatting:)`):
     *  notifications and Address Activity on, the spending switch for a spending address, and the
     *  address's own switch. kUSDT's ping reads it too (iOS 46bde0ad, audit 2026-12-01-3 N6). */
    suspend fun ringsOnReceiveNow(address: String, isChatting: Boolean): Boolean {
        val featureOn = settingsRepository.addressActivityNotificationsEnabled.first() &&
            settingsRepository.notificationsEnabled.first()
        return ringsOnReceive(
            featureOn = featureOn,
            addressSwitchOn = isAddressSwitchOn(address),
            isChatting = isChatting,
            spendingOn = settingsRepository.spendingReceiveNotifications.first(),
        )
    }

    /** What [pushWatchOnlyAddresses] was last made of, so a change re-registers once. */
    @Volatile private var lastWatchOnlySignature: Int? = null

    /** The push registration follows the Received KAS addresses (iOS 428a797b
     *  `pushAddressesMayHaveChanged`): a new spending address, a Cold Storage account added,
     *  switched or with more addresses. The switches themselves reach it through settings. */
    private fun noteWatchOnlyMaybeChanged(walletAddress: String, spending: Set<String>) {
        val signature = listOf(walletAddress, spending.sorted().joinToString("+"), coldNotifyAddresses.sorted().joinToString("+")).hashCode()
        if (signature == lastWatchOnlySignature) return
        val first = lastWatchOnlySignature == null
        lastWatchOnlySignature = signature
        if (!first) watchOnlyChanges.value = watchOnlyChanges.value + 1
    }

    /** A Cold Storage address that isn't also one of the wallet's own (iOS 428a797b `isColdOnly`). */
    private fun isColdOnly(address: String, walletAddress: String?, spending: Set<String>): Boolean =
        address in coldLabelByAddress && address !in spending && address != walletAddress

    /**
     * Whether a tapped Received notice for [address] opens its history (iOS 428a797b
     * `opensHistory(for:)`): a Cold Storage address has none here, so its tap opens Wallet.
     */
    suspend fun opensHistory(address: String): Boolean = kotlinx.coroutines.withContext(Dispatchers.IO) {
        if (address.isEmpty()) return@withContext false
        val walletAddress = walletAddressOrNull()
        walletAddress?.let { refreshColdAddresses(it) }
        !isColdOnly(address, walletAddress, walletManager.allSpendingAddresses().toSet())
    }

    /** [walletAddress] is still the signed-in account's. */
    private fun isStillCurrent(walletAddress: String): Boolean =
        !walletManager.isLoggedOut && walletAddressOrNull() == walletAddress

    // --- Core diff pass ---------------------------------------------------------------

    private suspend fun runDiffPass() = runMutex.withLock {
        // Signed out: the baselines stay put, or what arrives meanwhile would never get its banner
        // once signed back in (iOS runCatchUpIfNeeded guards on the current wallet).
        if (walletManager.isLoggedOut) { liveWatched.value = emptySet(); return@withLock }
        val walletAddress = walletAddressOrNull() ?: return@withLock
        val api = networkService.kaspaRestApi.value ?: return@withLock

        val spending = walletManager.allSpendingAddresses().toSet()
        // The chatting address is watched like the others (iOS 56b75c8), for plain transfers only.
        // Cold Storage is back (KasSigner accounts): their receive addresses are watched too, so
        // a move from cold storage to a spending address is a self-send, and a receipt on a cold
        // address notifies per its account's switch (iOS ba352a2).
        refreshColdAddresses(walletAddress)
        noteWatchOnlyMaybeChanged(walletAddress, spending)
        // A multisig wallet watches a hundred addresses and more (every signer's, 20 ahead): only those
        // whose receives are announced are read here; the rest still count as ours (iOS 345a03c3).
        val multisig = multisigWalletOf
        val cold = coldLabelByAddress.keys.filterTo(HashSet()) { it !in multisig || it in coldNotifyAddresses } - spending - walletAddress
        // a chat-only account shows none of its words' other addresses: they're not watched, and still count as its own
        // (iOS 5.7 `othersAreQuiet`)
        val watched = if (ChatOnly.isOn) setOf(walletAddress) else spending + walletAddress + cold
        liveWatched.value = watched

        // NOTIFIABLE = watched, the chatting address included (only its plain transfers count -
        // see attributeAndMaybeNotifyIncrease). Notifiable decides what rings; every own address
        // is attributed and goes in the bell (iOS 01f71184).
        // The spending chain has a switch of its own, and each cold account its own. Switched off
        // it is still ours - still watched, still counted for the self-send test - just quiet
        // (iOS ba352a2).
        // A wallet-only account's Main Address follows the spending switch ("When one of your addresses receives
        // Kaspa"); still ours for the self-send test, just quiet (iOS 5.6 `notifiableAddressSet`, audit 2026-12-17-2).
        val spendingMuted = if (settingsRepository.spendingReceiveNotifications.first()) emptySet()
            else if (WalletOnly.isOn) spending + walletAddress else spending
        // and each address's own switch (iOS b2d6775c): quiet, still in the bell
        val notifiable = withoutMuted(watched - spendingMuted - coldMutedAddresses, mutedForCurrentWallet())
        // "Ours" for the self-send input test includes the chatting address too.
        val ownAll = watched + spending + cold + multisig.keys

        // Balances - one batch request per 100 addresses (spending and chatting first, then
        // cold), not one request per address (audit 2026-11-25 B7); any failure keeps every
        // baseline untouched.
        val currentBalances = mutableMapOf<String, Long>()
        // read before the fetch: a pass that runs after skipped ones rings for nothing (its
        // receives still go in the bell)
        val silent = baselinesStale
        for (chunk in ((spending + walletAddress).toList() + cold).filter { it in watched }.chunked(100)) {
            val rows = try { api.getBalances(BalancesRequest(chunk)) } catch (e: Exception) { return@withLock }
            val byAddress = rows.associate { it.address to it.balance }
            // an address the answer left out: not read, so its baseline stays as it was
            for (address in chunk) byAddress[address]?.let { currentBalances[address] = it }
        }
        // Signed out or switched while fetching: these balances aren't the current account's
        // (iOS 83806b3d).
        if (!isStillCurrent(walletAddress)) return@withLock

        val baselines = loadBaselines(walletAddress).toMutableMap()
        val isFirstRun = baselines.isEmpty()
        // What may ring; the bell gets every receive whatever this says (iOS 01f71184).
        val ringsAllowed = !silent && settingsRepository.addressActivityNotificationsEnabled.first() &&
            settingsRepository.notificationsEnabled.first()
        if (silent) baselinesStale = false
        ensureFloorsLoaded(walletAddress)
        var floorsSeeded = false

        var changed = false
        val changedAddresses = mutableSetOf<String>()
        for ((address, balance) in currentBalances) {
            val previous = baselines[address]
            if (previous == null) {
                // First sighting of this address (feature install, newly revealed slot) - seed
                // silently.
                baselines[address] = balance
                // its receives count from now on (every address, as the chatting one's did; iOS
                // audit 2026-11-27 R2), written once for the pass
                setCatchUpFloor(System.currentTimeMillis(), address, walletAddress, persist = false)
                floorsSeeded = true
                changed = true
                continue
            }
            if (balance != previous) {
                changed = true
                // The balance on screen is the Chatting Address's: read again at once (iOS `touchesOwnBalance`), before
                // the slower look at who paid. It stayed at the old figure until another page read it.
                if (address == walletAddress) scope.launch { walletService.get().refreshBalance() }
                // The UI refresh signal stays about the spending addresses, as before:
                // the chatting address's balance moves with every message sent. Its first funds
                // (0 -> more) do count: they end the zero-balance funding gate (audit 2026-11-25 R2).
                if (address != walletAddress || previous == 0L) changedAddresses.add(address)
            }
            // A drop is looked at too, but for the chatting address (every message moves it): a
            // receive followed by sends that took more than it brought left the balance lower, and
            // was never filed (K Android's audit; iOS f5def5c8). The floor keeps old receives out.
            if (balance != previous && !isFirstRun && (balance > previous || address != walletAddress)) {
                if (floorsSeeded) { persistFloors(walletAddress); floorsSeeded = false }
                val settled = attributeAndMaybeNotifyIncrease(
                    address = address,
                    delta = if (balance > previous) balance - previous else 0L,
                    walletAddress = walletAddress,
                    ownAll = ownAll,
                    rings = ringsAllowed && address in notifiable,
                    api = api
                )
                // Switched account meanwhile: stop, and save nothing more for this one now; the
                // next catch-up for it starts from the saved baseline (iOS 83806b3d).
                if (!isStillCurrent(walletAddress)) return@withLock
                // A transaction whose senders REST hasn't named yet: the baseline stays, so the
                // next catch-up looks again (iOS f5def5c8).
                if (!settled) continue
            }
            baselines[address] = balance
        }
        if (floorsSeeded) persistFloors(walletAddress)

        if (changed) {
            saveBaselines(baselines, walletAddress)
            if (changedAddresses.isNotEmpty()) {
                _utxoActivityEvents.tryEmit(changedAddresses)
            }
            // iOS posts `.ownAddressActivity` whenever a pass changed a baseline
            _ownAddressActivityEvents.tryEmit(Unit)
        }
    }

    /**
     * Attributes a balance increase to its transaction(s) via recent history for the address:
     * per unhandled tx paying this address, resolve the inputs - any own address among them
     * means self-transfer, suppressed silently; otherwise a bell row for the tx's summed outputs
     * to this address, and a banner when [rings]. If history can't attribute the delta at all, a
     * neutral "Balance increased" row goes in the bell instead (never silently missing real funds).
     *
     * [delta] is the rise in balance, 0 when it fell (a spending or Cold Storage address only).
     * False when a recent transaction paying the address still has inputs REST hasn't named: the
     * caller keeps the old baseline so the next catch-up looks again (iOS f5def5c8).
     */
    private suspend fun attributeAndMaybeNotifyIncrease(
        address: String,
        delta: Long,
        walletAddress: String,
        ownAll: Set<String>,
        rings: Boolean,
        api: KaspaRestApi
    ): Boolean {
        ensureHandledLoaded(walletAddress)
        val isChatting = address == walletAddress
        // Three: a catch-up runs every foreground, and the chatting address's newest are mostly
        // your own photos and voice notes, each a large read (iOS audit 2026-11-27 B6).
        var transactions = try {
            api.getTransactions(address, limit = CATCH_UP_TX_LIMIT)
        } catch (e: Exception) {
            emptyList()
        }
        // That read can take a while: if the account changed meanwhile, this receive isn't the
        // current account's news. Left unmarked, so the catch-up finds it on the way back (iOS
        // 4f8e14bb).
        if (walletAddressOrNull() != walletAddress) return true
        // Three all newer than the floor may not be all that's new: a receive followed by three
        // sends whose change came back here was never seen, and the change "explained" the rise
        // (K Android's audit; iOS f5def5c8). Another address looks deeper, up to ten.
        if (needsDeeperLook(transactions, isChatting, catchUpFloor(address, walletAddress) ?: 0L)) {
            val deeper = try {
                api.getTransactions(address, limit = CATCH_UP_DEEP_TX_LIMIT)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            if (walletAddressOrNull() != walletAddress) return true
            if (deeper.size > transactions.size) transactions = deeper
        }
        // Every address has a floor: only transactions newer than what was already looked at
        // count. The chatting address has had one all along. Any other address gets its own the
        // first time it's attributed (iOS audit 2026-11-27 R2): since every own address is
        // attributed, quiet ones too, a Cold Storage account with receive notifications off or
        // switched-off spending addresses would otherwise file months-old receives once. A quiet
        // address's first look only sets it; one that rings looks as it did before floors (it was
        // attributed then too, and what it announced is marked handled).
        val storedFloor = catchUpFloor(address, walletAddress)
        val floor = storedFloor ?: 0L
        val nowMs = System.currentTimeMillis()
        // A recent payment here whose inputs REST hasn't named, with none of them yours: whether
        // it's your own change can't be told yet, so it waits (not filed, not marked handled) and
        // the floor stays below it. Older than ten minutes it's judged on what is named, as before
        // (iOS f5def5c8).
        transactions = transactions.filter { isPlausibleTime(it.blockTime, nowMs) }
        val undecided = undecidedTransactions(
            transactions, address, isChatting && !WalletOnly.isOn, floor, nowMs,
            isHandled = { isHandled(it, walletAddress) },
            isOwn = { named -> isOwnTransfer(named, address, ownAll, multisigWalletOf) },
        )
        setCatchUpFloor(nextChattingFloor(transactions, floor, nowMs, undecided), address, walletAddress)
        // the first look only sets where it starts (the chatting address's always; another's
        // while it's quiet, or when its balance fell: never old receives)
        if (isFirstLookOnly(storedFloor, isChatting, rings, fell = delta == 0L)) return true
        if (transactions.isEmpty()) {
            // The history read failed: the coins themselves say what came (not for the chatting
            // address, whose balance moves with every chat payment too; iOS 46bde0ad).
            if (!isChatting && delta > 0L) announceUnattributedCoins(address, delta, floor, ownAll, rings, walletAddress, api)
            return true
        }
        // Receives the push service announced while the app was away (see [activeSinceMs]).
        val pushWatched = !isChatting && pushState.isActive &&
            runCatching { address in pushWatchOnlyAddresses() }.getOrDefault(false)
        val awayBeforeMs = activeSinceMs
        var attributedAny = false
        for (tx in transactions) {
            // No block reward the network didn't accept. A block a miner finds is merged by many
            // later blocks, and each carries a coinbase paying them; only the chain block's is
            // accepted, so announcing them all pinged once per merging block for one block found
            // (owner, 2026-11-25). Any other transaction counts: a payment just sent is briefly
            // unaccepted too, and skipping it lost it for good (iOS 961fc05a, audit 2026-11-25 C1).
            if (!tx.belongsInHistory) continue
            // An unknown block time is now (it's that new).
            if (isChatting && (!isPlainTransfer(tx) || (tx.blockTime ?: nowMs) <= floor)) continue
            val toAddress = saturatingSum(tx.outputs.filter { it.scriptPublicKeyAddress == address }.map { it.amount })
            if (toAddress <= 0) continue
            // At or below the floor: already looked at (or from before it was watched), so it
            // explains the balance without being filed again (iOS R2).
            if (isHandled(tx.transactionId, walletAddress) || isAtOrBelowFloor(tx.blockTime, floor, nowMs)) {
                attributedAny = true
                continue
            }
            attributedAny = true
            // its senders aren't named yet: the next catch-up decides (iOS f5def5c8)
            if (tx.transactionId in undecided) continue
            val inputAddresses = tx.inputs.mapNotNull { it.previousOutpointAddress }.filter { it.isNotEmpty() }
            val isSelfSend = isOwnTransfer(inputAddresses, address, ownAll, multisigWalletOf)
            markHandled(tx.transactionId, walletAddress)
            if (isSelfSend) {
                Log.i(TAG, "Suppressed self-send ${tx.transactionId.take(12)}")
                continue
            }
            run {
                val blockTime = tx.blockTime ?: 0L
                val pushWasTheNotice = pushWatched && blockTime > 0L && blockTime < awayBeforeMs
                // Only a receive from the last few minutes rings. The catch-up finds what came
                // while K was closed or this account was signed out (switching accounts announced
                // a week of receives as if they had just come): those go to the bell, quietly,
                // dated when they happened (owner, 2026-11-25). An unknown block time counts as
                // now: it's that new (iOS 961fc05a, audit 2026-11-25 C10).
                val isCurrent = isRecent(blockTime, nowMs)
                postReceive(
                    totalSompi = toAddress,
                    address = address,
                    dedupeKey = tx.transactionId,
                    banner = rings && isCurrent && !pushWasTheNotice,
                    happenedAtMs = blockTime.takeIf { it > 0L },
                )
            }
        }
        if (!attributedAny && !isChatting && delta > 0L) {
            // Balance grew but none of the fetched recent txs pays this address (deep history
            // page or indexer lag): the coins themselves say what came (iOS 46bde0ad).
            announceUnattributedCoins(address, delta, floor, ownAll, rings, walletAddress, api)
        }
        return undecided.isEmpty()
    }

    /**
     * An increase the address's newest history doesn't explain, checked against the coins it holds
     * now (iOS 46bde0ad `announceUnattributedCoins`, owner 2026-12-01: the same "Balance increased
     * by 1.94454365 KAS" was filed twice, hours apart, for a quantum address whose notifications
     * were off):
     * - Coins whose transactions were all handled before: nothing came. The balance only read low
     *   once (a lagging node, a send in flight) and is back, so nothing is filed again.
     * - Each new coin's transaction is read: one from your own addresses (change, a move) is never
     *   news; anything else is a Received row, dated when it happened, ringing as a receive does.
     *   At or below the catch-up floor it is skipped, marked handled: the handled list keeps only
     *   the newest 500, so it can't be what says "seen" (audit 2026-12-01-3 N1).
     * - Only a transaction that can't be read leaves the neutral "Balance increased", once, for what
     *   the rows didn't cover (N2): its coins are marked handled with it.
     * iOS has the coins from its balance read; Android reads them here, only on this rare path. A
     * coin read that fails falls back to "Balance increased" as before.
     */
    private suspend fun announceUnattributedCoins(
        address: String,
        delta: Long,
        floor: Long,
        ownAll: Set<String>,
        rings: Boolean,
        walletAddress: String,
        api: KaspaRestApi,
    ) {
        // the transactions behind the address's coins now (not block rewards)
        val coinTxIds = try {
            api.getUtxos(address).filter { !it.utxoEntry.isCoinbase }.mapTo(HashSet()) { it.outpoint.transactionId.lowercase() }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (!isStillCurrent(walletAddress)) return
        if (coinTxIds == null) {
            postBalanceIncreased(address, delta)
            return
        }
        val fresh = freshCoinTransactions(coinTxIds) { isHandled(it, walletAddress) }
        if (fresh.isEmpty()) {
            Log.i(TAG, "Balance of ${shortAddress(address)} is back to coins already seen; nothing filed")
            return
        }
        // As the history path: a receive the push service announced while the app was away is
        // listed quietly (audit 2026-12-01-3 N5).
        val pushWatched = pushState.isActive &&
            runCatching { address in pushWatchOnlyAddresses() }.getOrDefault(false)
        val awayBeforeMs = activeSinceMs
        val nowMs = System.currentTimeMillis()
        val unread = ArrayList<String>()
        var filed = 0L
        // at most a handful of reads per address per catch-up; the rest are named by the fallback
        for ((position, txId) in fresh.withIndex()) {
            if (position >= UNATTRIBUTED_READ_LIMIT) { unread += txId; continue }
            val tx = readTransactionOnce(api, txId)
            if (tx == null) { unread += txId; continue }
            if (!isStillCurrent(walletAddress)) return
            if (isHandled(txId, walletAddress)) continue
            markHandled(txId, walletAddress)
            val blockTime = tx.blockTime ?: 0L
            // at or below the floor: already looked at, or from before the address was watched (N1)
            if (floor > 0L && blockTime > 0L && blockTime <= floor) continue
            val inputAddresses = tx.inputs.mapNotNull { it.previousOutpointAddress }.filter { it.isNotEmpty() }
            if (isOwnTransfer(inputAddresses, address, ownAll, multisigWalletOf)) continue
            val toAddress = saturatingSum(tx.outputs.filter { it.scriptPublicKeyAddress == address }.map { it.amount })
            if (toAddress <= 0L) continue
            val pushWasTheNotice = pushWatched && blockTime > 0L && blockTime < awayBeforeMs
            filed = saturatingSum(listOf(filed, toAddress))
            postReceive(
                totalSompi = toAddress,
                address = address,
                dedupeKey = txId,
                banner = rings && isRecent(blockTime, nowMs) && !pushWasTheNotice,
                happenedAtMs = blockTime.takeIf { it > 0L },
            )
        }
        if (unread.isEmpty()) return
        for (txId in unread) markHandled(txId, walletAddress)
        // only what the rows above didn't already cover (audit 2026-12-01-3 N2)
        val rest = uncoveredDelta(delta, filed)
        if (rest > 0L) postBalanceIncreased(address, rest)
    }

    /** One transaction with its inputs' owners, one retry a second later (iOS
     *  `fetchKaspaFullTransaction(retries: 1)`); null when it can't be read. */
    private suspend fun readTransactionOnce(api: KaspaRestApi, txId: String): TransactionResponse? {
        repeat(2) { attempt ->
            try {
                return api.getTransactionWithInputAddresses(txId)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempt == 0) kotlinx.coroutines.delay(1_000L)
            }
        }
        return null
    }

    // --- Notifications ----------------------------------------------------------------

    /** [banner] false: the bell only (the push already told them, [activeSinceMs], it isn't from
     *  the last few minutes, or its address's switches are off). The bell always gets it, with
     *  notifications off too (iOS 01f71184, owner 2026-11-27). [happenedAtMs] dates the bell's
     *  row (the block's time). The sound and the vibration go with the banner only - they're the
     *  posted notification's own - so a bell-only row never buzzes (iOS audit 2026-11-27 R1). */
    private suspend fun postReceive(
        totalSompi: Long,
        address: String,
        dedupeKey: String,
        banner: Boolean = true,
        happenedAtMs: Long? = null,
        /** How many of your addresses it paid: more than one says how many, not which (iOS `place(of:)`). */
        landedOn: Int = 1,
    ) {
        if (totalSompi <= 0) return
        // an address whose notifications are off is left out entirely, bell included (iOS
        // 46bde0ad, owner 2026-12-01); the caller has already marked it handled
        if (!listsInBell(address)) return
        // The chatting address: the payment sync may have bannered this payment already.
        // One notice per transaction (iOS 428a797b `InAppBanner.claim`): the payment sync, or this
        // transaction's Received push (`address_activity`, same tx_id) already showing, means none.
        // in the app's language (iOS audit 2026-11-27 M10). "Received 50 KAS on kaspa:qq…" (iOS 63daa3ed, owner
        // 2026-12-10): the address it landed on, nothing under it - no "Chatting address" label, which read like where it
        // came from. In the notification's body, not its title (iOS b5ca77e2, owner 2026-12-18): a title is one line, so
        // the address was cut off; the body wraps. The bell's row keeps it as its title.
        val sentence = notice(com.kachat.app.R.string.recv63_received_on, "${com.kachat.app.repository.ChatRepository.formatKas(totalSompi)} ${KaspaUnit.symbol}",
            if (landedOn > 1) notice(com.kachat.app.R.string.s561_of_your_addresses, landedOn) else shortAddress(address))
        val pushShowing = notificationHelper.isReceivedPushShowing(dedupeKey, totalSompi)
        // A Cold Storage address has no history sheet of its own here: the tap opens Wallet (iOS
        // 428a797b).
        val opensAddress = !isColdOnly(address, walletAddressOrNull(), walletManager.allSpendingAddresses().toSet())
        // Nor when its Received push already came, even one tapped and gone from the shade (iOS
        // `InAppBanner.pushArrived`, 2026-11-22).
        if (banner && !notificationHelper.pushArrived(dedupeKey) && notificationHelper.claimForBanner(dedupeKey) && !pushShowing) {
            notificationHelper.showAddressActivity(
                title = "",
                text = sentence,
                dedupeKey = dedupeKey,
                kind = kindOf(address),
                // One address per notification here (each receipt is posted per address), so the
                // tap opens that address's History (iOS 13046ad).
                address = address.takeIf { opensAddress },
                received = ReceivedNotice(null, sentence),
            )
        }
        // Also list it in the Profile notifications bell; the row opens the same address's
        // History (iOS 95e2cba).
        notificationCenter.record("wallet-$dedupeKey", "wallet", sentence, "", happenedAtMs ?: System.currentTimeMillis(), address.takeIf { opensAddress })
        Log.i(TAG, "Notified external receive $dedupeKey")
    }

    private suspend fun postBalanceIncreased(address: String, delta: Long) {
        if (delta <= 0) return
        // notifications off for this address: not even the bell (iOS 46bde0ad, owner 2026-12-01)
        if (!listsInBell(address)) return
        val dedupeKey = "bal-${address.takeLast(12)}-${System.currentTimeMillis()}"
        // a Cold Storage address's tap opens Wallet (iOS 428a797b)
        val opensAddress = !isColdOnly(address, walletAddressOrNull(), walletManager.allSpendingAddresses().toSet())
        // Bell only, so no sound or vibration either (iOS audit 2026-11-27 R1): this is the
        // catch-up's fallback when it can't find the transaction, so when the Kaspa came is
        // unknown and it may be long ago (owner, 2026-11-25: no ping for the past; iOS 961fc05a).
        // the bell's row opens the same address's History (iOS 95e2cba)
        // "Balance increased by 50 KAS on kaspa:qq…" (iOS 63daa3ed): the address in the title, nothing under it
        notificationCenter.record("wallet-$dedupeKey", "wallet", notice(com.kachat.app.R.string.recv63_balance_increased_on, "${com.kachat.app.repository.ChatRepository.formatKas(delta)} ${KaspaUnit.symbol}", shortAddress(address)), "", System.currentTimeMillis(), address.takeIf { opensAddress })
    }

    /** Which wallet screen the notification's tap should open - mirrors iOS's `kindKey(for:)`,
     *  which puts the same string in the notification's `userInfo["kind"]`. */
    private fun kindOf(address: String): String = when {
        address == walletAddressOrNull() -> NotificationHelper.KIND_CHATTING
        isColdOnly(address, walletAddressOrNull(), walletManager.allSpendingAddresses().toSet()) -> NotificationHelper.KIND_COLD
        else -> NotificationHelper.KIND_SPENDING
    }

    /** A notice's text in the app's language (Settings > Language), as iOS `AppLocalization`. */
    private fun notice(res: Int, vararg args: Any): String =
        runCatching { com.kachat.app.util.tr(res, *args) }.getOrElse { context.stringOrFormat(res, *args) }

    // --- Persistence (per wallet) -----------------------------------------------------

    /** Everything kept for [walletAddress]: it's going off this device (iOS bfe9f022). */
    fun removeAllData(walletAddress: String) {
        prefs.edit()
            .remove(baselinesKey(walletAddress))
            .remove(chattingFloorKey(walletAddress))
            .remove(addressFloorsKey(walletAddress))
            .remove(handledKey(walletAddress))
            .remove(mutedKey(walletAddress))
            .apply()
        // the per-address switches in memory (iOS b2d6775c)
        synchronized(mutedLock) {
            if (mutedLoadedForWallet == walletAddress) {
                mutedLoadedForWallet = null
                _mutedAddresses.value = emptySet()
            }
        }
        // and the copy in memory (iOS 5b7c772c `removeAllData(forWallet:)`)
        scope.launch {
            runMutex.withLock {
                if (handledDirtyWallet == walletAddress) handledDirtyWallet = null
                if (floorsLoadedFor == walletAddress) {
                    floorsLoadedFor = null
                    floors = mutableMapOf()
                }
                if (handledLoadedFor == walletAddress) {
                    handledLoadedFor = null
                    handledOrder = mutableListOf()
                    handledSet = mutableSetOf()
                }
            }
        }
    }

    private fun baselinesKey(walletAddress: String) = "baselines_$walletAddress"

    /** The newest block time (ms) the chatting address's catch-up has already looked at, per
     *  wallet: older receives were before it was watched, or already notified - never a burst of
     *  old payments (iOS 56b75c8 `chattingCatchUpFloorKey`). */
    private fun chattingFloorKey(walletAddress: String) = "addr_activity_chat_floor_${walletAddress.lowercase()}"

    /** The same floor for every other own address (iOS audit 2026-11-27 R2), one map per wallet:
     *  address -> ms (iOS `addressFloorsKey`). */
    private fun addressFloorsKey(walletAddress: String) = "addr_activity_floors_${walletAddress.lowercase()}"

    private var floors: MutableMap<String, Long> = mutableMapOf()
    private var floorsLoadedFor: String? = null

    private fun ensureFloorsLoaded(walletAddress: String) {
        if (floorsLoadedFor == walletAddress) return
        val json = prefs.getString(addressFloorsKey(walletAddress), null)
        floors = if (json == null) mutableMapOf() else try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            gson.fromJson<Map<String, Long>>(json, type).toMutableMap()
        } catch (e: Exception) {
            mutableMapOf()
        }
        floorsLoadedFor = walletAddress
    }

    /** Null until the address's first look (or its baseline being seeded) sets it. */
    private fun catchUpFloor(address: String, walletAddress: String): Long? {
        if (address == walletAddress) return floorValue(prefs.getLong(chattingFloorKey(walletAddress), 0L))
        ensureFloorsLoaded(walletAddress)
        return floors[address]?.let { floorValue(it) }
    }

    private fun setCatchUpFloor(ms: Long, address: String, walletAddress: String, persist: Boolean = true) {
        if (address == walletAddress) {
            prefs.edit().putLong(chattingFloorKey(walletAddress), ms).apply()
            return
        }
        ensureFloorsLoaded(walletAddress)
        floors[address] = ms
        if (persist) persistFloors(walletAddress)
    }

    private fun persistFloors(walletAddress: String) {
        if (floorsLoadedFor != walletAddress) return
        prefs.edit().putString(addressFloorsKey(walletAddress), gson.toJson(floors)).apply()
    }

    /** A transaction with no payload: plain KAS, not a KaChat chat payment, message or handshake. A wallet-only
     *  account has no chat to tell it: every payment is news (iOS 5.6). */
    private fun isPlainTransfer(tx: TransactionResponse): Boolean = tx.payload.isNullOrEmpty() || WalletOnly.isOn
    private fun handledKey(walletAddress: String) = "handled_txids_$walletAddress"

    private fun loadBaselines(walletAddress: String): Map<String, Long> {
        val json = prefs.getString(baselinesKey(walletAddress), null) ?: return emptyMap()
        return try {
            val type = object : TypeToken<Map<String, Long>>() {}.type
            gson.fromJson(json, type)
        } catch (e: Exception) {
            emptyMap()
        }
    }

    private fun saveBaselines(baselines: Map<String, Long>, walletAddress: String) {
        prefs.edit().putString(baselinesKey(walletAddress), gson.toJson(baselines)).apply()
    }

    private var handledOrder: MutableList<String> = mutableListOf()
    private var handledSet: MutableSet<String> = mutableSetOf()
    private var handledLoadedFor: String? = null

    private fun ensureHandledLoaded(walletAddress: String) {
        if (handledLoadedFor == walletAddress) return
        // the last wallet's marks are written before its list leaves memory
        flushHandledSave()
        val json = prefs.getString(handledKey(walletAddress), null)
        val list: List<String> = if (json == null) emptyList() else try {
            gson.fromJson(json, Array<String>::class.java).toList()
        } catch (e: Exception) {
            emptyList()
        }
        handledOrder = list.toMutableList()
        handledSet = list.toMutableSet()
        handledLoadedFor = walletAddress
    }

    private fun isHandled(txId: String, walletAddress: String): Boolean {
        if (txId.lowercase() in ownTransactions) return true
        ensureHandledLoaded(walletAddress)
        return txId in handledSet
    }

    /** Transactions this phone sent itself ([markOwnTransaction]), lowercased: read by the diff
     *  pass from the moment they're marked, before the persisted mark below lands. */
    private val ownTransactions: MutableSet<String> = java.util.Collections.synchronizedSet(LinkedHashSet())

    /**
     * A transaction this phone sends whose KAS change lands on one of your addresses with no input
     * from one of them (a kUSDT send or Combine Coins: its inputs are token coins at their own
     * contract addresses), so the own-funds check can't tell it's yours: never "Received" (iOS
     * 5b7c772c `markOwnTransaction`). Call it before the submit.
     */
    fun markOwnTransaction(txId: String) {
        val id = txId.trim().lowercase()
        if (id.isEmpty()) return
        val walletAddress = walletAddressOrNull() ?: return
        synchronized(ownTransactions) {
            ownTransactions += id
            // a session's worth, the persisted list below keeps them for good
            while (ownTransactions.size > HANDLED_TX_ID_CAP) ownTransactions.remove(ownTransactions.first())
        }
        scope.launch { runMutex.withLock { markHandled(id, walletAddress) } }
    }

    private fun markHandled(txId: String, walletAddress: String) {
        ensureHandledLoaded(walletAddress)
        if (!handledSet.add(txId)) return
        handledOrder.add(txId)
        while (handledOrder.size > HANDLED_TX_ID_CAP) {
            handledSet.remove(handledOrder.removeAt(0))
        }
        scheduleHandledSave(walletAddress)
    }

    /** The wallet whose handled list has marks not written yet, and the debounced write. */
    private var handledDirtyWallet: String? = null
    private var handledSaveJob: Job? = null

    /** The handled list (up to 500 ids) is written a couple of seconds after the last mark, not
     *  on every mark (iOS audit 2026-11-27 B7); going to the background writes it at once.
     *  Called under [runMutex]. */
    private fun scheduleHandledSave(walletAddress: String) {
        handledDirtyWallet = walletAddress
        if (handledSaveJob?.isActive == true) return
        handledSaveJob = scope.launch {
            kotlinx.coroutines.delay(HANDLED_SAVE_DELAY_MS)
            runMutex.withLock {
                handledSaveJob = null
                flushHandledSave()
            }
        }
    }

    /** Called under [runMutex]. */
    private fun flushHandledSave() {
        val wallet = handledDirtyWallet ?: return
        handledDirtyWallet = null
        if (handledLoadedFor != wallet) return
        prefs.edit().putString(handledKey(wallet), gson.toJson(handledOrder)).apply()
    }

    companion object {
        /** A payment the node named is read again while REST doesn't have it, then while its senders
         *  aren't named (iOS `resolveAndNotifyLive`). */
        private const val LIVE_READ_RETRIES = 4
        private const val LIVE_READ_WAIT_MS = 1_500L
        private const val LIVE_INPUT_RETRIES = 3
        private const val LIVE_INPUT_WAIT_MS = 3_000L

        /** The transactions in [change] that paid addresses of [ours], but for an address coins also left
         *  in the same change: mostly your own send's change, which the poll looks at. */
        internal fun livePayments(change: com.kachat.app.services.grpc.UtxoChange, ours: Set<String>): Map<String, Set<String>> =
            change.payments.mapValues { (_, paid) -> paid.filterTo(HashSet()) { it in ours && it !in change.removed } }
                .filterValues { it.isNotEmpty() }

        /** When [noteOwnActivity] with `settling` says it again: 2, 5, 12 and 25 s after the first. */
        internal val SETTLING_REPEATS_MS = longArrayOf(2_000L, 3_000L, 7_000L, 13_000L)

        private const val TAG = "AddressActivity"
        private const val PREFS_NAME = "kachat_address_activity"
        private const val HANDLED_TX_ID_CAP = 500
        /** How many of an address's newest transactions a catch-up reads (iOS audit 2026-11-27
         *  B6: 3, not 10). */
        internal const val CATCH_UP_TX_LIMIT = 3
        /** How long after the last handled mark the list is written (iOS B7: 2 s). */
        private const val HANDLED_SAVE_DELAY_MS = 2_000L

        /**
         * Whether an address's look only sets where its floor starts (iOS audit 2026-11-27 R2):
         * the chatting address's first look always; another's while it's quiet. One that rings
         * looks as it did before floors.
         */
        internal fun isFirstLookOnly(storedFloor: Long?, isChatting: Boolean, rings: Boolean, fell: Boolean = false): Boolean =
            storedFloor == null && (isChatting || !rings || fell)

        /** How deep a catch-up looks when the first [CATCH_UP_TX_LIMIT] are all new (iOS f5def5c8). */
        internal const val CATCH_UP_DEEP_TX_LIMIT = 10

        /** Whether REST left any of a transaction's inputs without an address (not resolved yet;
         *  iOS f5def5c8 `hasUnresolvedInputs`). */
        internal fun hasUnresolvedInputs(tx: TransactionResponse): Boolean =
            tx.inputs.any { it.previousOutpointAddress.isNullOrEmpty() }

        /** Whether an address other than the chatting one reads up to [CATCH_UP_DEEP_TX_LIMIT]: the
         *  newest [CATCH_UP_TX_LIMIT] are all newer than its floor, so more may be new (iOS f5def5c8). */
        internal fun needsDeeperLook(transactions: List<TransactionResponse>, isChatting: Boolean, knownFloor: Long): Boolean =
            !isChatting && knownFloor > 0L && transactions.size >= CATCH_UP_TX_LIMIT &&
                transactions.all { (it.blockTime ?: Long.MAX_VALUE) > knownFloor }

        /**
         * The recent payments to [address] that can't be judged yet (iOS f5def5c8 `undecided`): from
         * the last ten minutes, newer than [floor], not handled, with inputs REST hasn't named, and
         * none of those named [isOwn]. For the chatting address, plain transfers only.
         */
        internal fun undecidedTransactions(
            transactions: List<TransactionResponse>,
            address: String,
            isChatting: Boolean,
            floor: Long,
            nowMs: Long,
            isHandled: (String) -> Boolean,
            isOwn: (List<String>) -> Boolean,
        ): Set<String> = transactions.filter { tx ->
            val time = tx.blockTime
            tx.belongsInHistory && (!isChatting || tx.payload.isNullOrEmpty()) && hasUnresolvedInputs(tx) &&
                (time == null || nowMs - minOf(nowMs, time) < 10 * 60 * 1000L) &&
                !isHandled(tx.transactionId) &&
                (time ?: nowMs) > floor &&
                tx.outputs.any { it.scriptPublicKeyAddress == address } &&
                !isOwn(tx.inputs.mapNotNull { it.previousOutpointAddress }.filter { it.isNotEmpty() })
        }.mapTo(HashSet()) { it.transactionId }

        /** A transaction at or below the floor was already looked at (or is from before the
         *  address was watched): it explains the balance without being filed again (iOS R2). An
         *  unknown block time is now. */
        internal fun isAtOrBelowFloor(blockTimeMs: Long?, floor: Long, nowMs: Long): Boolean =
            (blockTimeMs ?: nowMs) <= floor

        /** A server's time over a day ahead is no time: nothing newer would ever count (iOS 5.7, audit 2026-12-31). */
        internal fun isPlausibleTime(blockTimeMs: Long?, nowMs: Long): Boolean = (blockTimeMs ?: 0L) <= nowMs + 86_400_000L

        /** One further ahead than a day was no time at all, from before such times were left out: as if never set, so it starts
         *  again. */
        internal fun floorValue(stored: Long, nowMs: Long = System.currentTimeMillis()): Long? =
            stored.takeIf { it > 0L && isPlausibleTime(it, nowMs) }

        /** A sum of REST amounts (a user-set server) that stops at Long.MAX_VALUE instead of
         *  wrapping negative (iOS audit 2026-11-27 R6 `saturatingAdd`). */
        internal fun saturatingSum(amounts: List<Long>): Long {
            var total = 0L
            for (amount in amounts) {
                if (amount <= 0L) continue
                total = if (total > Long.MAX_VALUE - amount) Long.MAX_VALUE else total + amount
            }
            return total
        }

        /** Where in the shared [ForegroundBeat] the poll runs (rooms 0, KaPost 0.8 s, kUSDT 1.5 s). */
        private const val BEAT_OFFSET_MS = 400L

        /** Whether a beat polls the balances (audit 2026-11-25 B7): always with Address Activity
         *  notifications on; with them off only while a balance screen listens. */
        internal fun shouldPoll(featureOn: Boolean, balanceScreenListening: Boolean): Boolean =
            featureOn || balanceScreenListening

        /** Bumped when the Received KAS addresses may have changed: the push registration
         *  follows ([PushRegistrationManager], iOS 428a797b `pushAddressesMayHaveChanged`). */
        val watchOnlyChanges = kotlinx.coroutines.flow.MutableStateFlow(0L)

        /** How old a receive the catch-up finds may be and still ring (iOS `InAppBanner.isRecent`). */
        private const val RECEIVE_RING_WINDOW_MS = NotificationHelper.IN_APP_BANNER_MAX_AGE_MS

        /** Whether a receive from [blockTimeMs] is news (0 = not in a block yet: it's that new). */
        internal fun isRecent(blockTimeMs: Long, nowMs: Long): Boolean =
            blockTimeMs <= 0L || nowMs - blockTimeMs <= RECEIVE_RING_WINDOW_MS

        /**
         * Where an address's catch-up floor goes after a look at [transactions] (iOS 961fc05a,
         * audit 2026-11-25 C1; every own address has one since iOS audit 2026-11-27 R2): the newest block time seen, but never past a transaction
         * this look skipped - a block reward not accepted yet, from the last 10 minutes, may still
         * be, so the next look sees it again. An empty answer (the read failed) moves it only on
         * the first look.
         */
        internal fun nextChattingFloor(
            transactions: List<TransactionResponse>,
            floor: Long,
            nowMs: Long,
            // payments waiting for REST to name their senders ([undecidedTransactions]): held like
            // a reward, an unknown block time as now (iOS f5def5c8)
            undecided: Set<String> = emptySet(),
        ): Long {
            val held = transactions
                .filter { !it.belongsInHistory || it.transactionId in undecided }
                .mapNotNull { it.blockTime ?: if (it.transactionId in undecided) nowMs else null }
                .filter { it > floor && nowMs - minOf(nowMs, it) < 10 * 60 * 1000L }
                .minOrNull()
            var newest = transactions.mapNotNull { it.blockTime }.maxOrNull() ?: (if (floor == 0L) nowMs else floor)
            if (held != null) newest = minOf(newest, held - 1)
            return maxOf(newest, floor)
        }

        /** The most Received KAS addresses the push service watches: it keeps the first this many
         *  it's given. */
        internal const val MAX_PUSH_WATCHED = 200

        /**
         * Which of [all] the push service watches when there are more than [max] (iOS 345a03c3
         * `pushWatchOnlyAddresses`, audit 2026-12-03 M15): what holds Kaspa, then each kind's newest
         * in turn - everyday, quantum-safe, Cold Storage, multisig. Sorted by address, the everyday
         * ones were the ones dropped. [spending] is the wallet's own, oldest first; [multisig] the
         * multisig wallets' addresses, the rest of [all] is Cold Storage.
         */
        internal fun pickPushWatched(
            all: Set<String>,
            spending: List<String>,
            balances: Map<String, Long>,
            multisig: Set<String> = emptySet(),
            max: Int = MAX_PUSH_WATCHED,
        ): Set<String> {
            if (all.size <= max) return all
            val (quantum, everyday) = spending.asReversed().filter { it in all }.partition { it.substringAfter(':').startsWith("p") }
            val (shared, cold) = (all - spending.toSet()).sorted().partition { it in multisig }
            val lanes = listOf(everyday, quantum, cold, shared)
            val picked = LinkedHashSet(all.filter { (balances[it] ?: 0L) > 0L }.sorted().take(max))
            var at = 0
            while (picked.size < max && lanes.any { at < it.size }) {
                for (lane in lanes) if (at < lane.size && picked.size < max) picked.add(lane[at])
                at++
            }
            return picked
        }

        /**
         * Whether what [address] got comes from the same person: anything spent from an address of
         * theirs ([ownAll]). A multisig wallet is shared, so what it sends is only its own when it stays
         * inside it (what this phone sends from one is marked handled by [markOwnTransaction]): a
         * cosigner paying you from it is a receive (iOS 345a03c3 `isOwnTransfer`, audit 2026-12-03 M7).
         * [multisigWalletOf]: each multisig address's wallet.
         */
        internal fun isOwnTransfer(inputs: List<String>, address: String, ownAll: Set<String>, multisigWalletOf: Map<String, String>): Boolean =
            inputs.any { input ->
                if (input !in ownAll) return@any false
                val wallet = multisigWalletOf[input] ?: return@any true
                multisigWalletOf[address] == wallet
            }

        /** Where an address's own switches are kept, per wallet (iOS b2d6775c `mutedKey`). */
        internal fun mutedKey(wallet: String): String = "kachat_receive_notify_muted_${wallet.replace(":", "_")}"

        /** [muted] with [address] switched [on] (left out) or off (added), lowercased. */
        internal fun toggledMuted(muted: Set<String>, address: String, on: Boolean): Set<String> =
            if (on) muted - address.lowercase() else muted + address.lowercase()

        /** [set] without the addresses whose own switch is off (iOS b2d6775c `withoutMuted`). */
        internal fun withoutMuted(set: Set<String>, muted: Set<String>): Set<String> =
            if (muted.isEmpty()) set else set.filterTo(HashSet()) { it.lowercase() !in muted }

        /**
         * Whether a receive on an address rings right now (iOS b2d6775c `ringsOnReceive`):
         * notifications and Address Activity on ([featureOn]), the spending switch for a spending
         * address, and the address's own switch. Drawn as the Notifies / Silent tag on Manage
         * Addresses' cards.
         */
        fun ringsOnReceive(
            featureOn: Boolean, addressSwitchOn: Boolean, isChatting: Boolean, spendingOn: Boolean,
            walletOnly: Boolean = WalletOnly.isOn,
        ): Boolean =
            // a wallet-only account's Main Address follows the spending switch (iOS 5.6 `ringsOnReceive`)
            featureOn && addressSwitchOn && ((isChatting && !walletOnly) || spendingOn)

        /**
         * Whether a receive goes in the bell (iOS 46bde0ad `listsInBell`, owner 2026-12-01): the
         * address's own switch on, and not a Cold Storage address whose account has Alerts Off (or
         * a hidden slot), unless it is also the chatting or a spending address. Pure, for tests.
         */
        internal fun listsInBell(switchOn: Boolean, isColdOwn: Boolean, coldNotifies: Boolean, isSpendingOrChatting: Boolean): Boolean =
            switchOn && !(isColdOwn && !coldNotifies && !isSpendingOrChatting)

        /** The coin transactions an unexplained increase still has to look at: those not handled
         *  yet, sorted (iOS 46bde0ad `announceUnattributedCoins`). Pure, for tests. */
        internal fun freshCoinTransactions(coinTxIds: Set<String>, isHandled: (String) -> Boolean): List<String> =
            coinTxIds.filterNot(isHandled).sorted()

        /** How many of an unexplained increase's coin transactions are read per catch-up; the rest
         *  are named by the "Balance increased" fallback (iOS 46bde0ad: 5). */
        internal const val UNATTRIBUTED_READ_LIMIT = 5

        /** What the "Balance increased" fallback still names after the Received rows filed
         *  [filed] of [delta] (iOS 46bde0ad, audit 2026-12-01-3 N2); 0 for nothing. */
        internal fun uncoveredDelta(delta: Long, filed: Long): Long = if (delta > filed) delta - filed else 0L

        internal fun shortAddress(a: String): String =
            if (a.length <= 20) a else a.take(14) + "..." + a.takeLast(6)
    }
}
