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
 * iOS drives this from live utxosChanged subscription events plus a foreground catch-up diff.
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
    /** Whether the push service is this device's notice source ([activeSinceMs]). */
    private val pushState: PushState,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kachat.app.util.StartupSafety.logOnlyHandler("AddressActivityNotifier"))
    private val runMutex = Mutex()
    private val prefs: SharedPreferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()
    private var pollJob: Job? = null

    /** Always-emitted UI refresh event: the set of watched own addresses whose balance changed
     *  in the last diff pass. NOT gated by the Address Activity setting - consumers (Available
     *  pill, Manage Addresses, Cold Storage screens) refresh regardless of notification prefs. */
    private val _utxoActivityEvents = MutableSharedFlow<Set<String>>(extraBufferCapacity = 8)
    val utxoActivityEvents: SharedFlow<Set<String>> = _utxoActivityEvents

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

    /** Re-derives the cold address sets only when the wallet, network or an account's bound or
     *  switch changed - EC math per address, so never on every pass. */
    @Synchronized
    private fun refreshColdAddresses(walletAddress: String) {
        val accounts = try { coldStorageManager.getAccounts() } catch (e: Exception) { emptyList() }
        val hiddenByAccount = accounts.associate { account ->
            account.id to (runCatching { coldStorageManager.getHiddenIndices(account.id) }.getOrNull() ?: emptySet())
        }
        val fingerprint = walletAddress + "|" + com.kachat.app.util.KaspaNetwork.hrp + "|" +
            accounts.joinToString(",") {
                "${it.id}:${it.maxDerivedIndex}:${it.notifyOnReceive}:${hiddenByAccount[it.id].orEmpty().sorted().joinToString("+")}" +
                    ":${it.quantumList.joinToString("+") { q -> q.address }}"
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
     * Derives Cold Storage addresses, so off the main thread.
     */
    suspend fun pushWatchOnlyAddresses(): Set<String> {
        if (!settingsRepository.addressActivityNotificationsEnabled.first()) return emptySet()
        if (walletManager.isLoggedOut) return emptySet()
        val walletAddress = walletAddressOrNull() ?: return emptySet()
        refreshColdAddresses(walletAddress)
        val spending = walletManager.allSpendingAddresses().toSet()
        val set = HashSet<String>()
        if (settingsRepository.spendingReceiveNotifications.first()) set += spending
        set += coldNotifyAddresses
        set -= walletAddress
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
        if (walletManager.isLoggedOut) return@withLock
        val walletAddress = walletAddressOrNull() ?: return@withLock
        val api = networkService.kaspaRestApi.value ?: return@withLock

        val spending = walletManager.allSpendingAddresses().toSet()
        // The chatting address is watched like the others (iOS 56b75c8), for plain transfers only.
        // Cold Storage is back (KasSigner accounts): their receive addresses are watched too, so
        // a move from cold storage to a spending address is a self-send, and a receipt on a cold
        // address notifies per its account's switch (iOS ba352a2).
        refreshColdAddresses(walletAddress)
        noteWatchOnlyMaybeChanged(walletAddress, spending)
        val cold = coldLabelByAddress.keys - spending - walletAddress
        val watched = spending + walletAddress + cold

        // NOTIFIABLE = watched, the chatting address included (only its plain transfers count -
        // see attributeAndMaybeNotifyIncrease). Notifiable decides what rings; every own address
        // is attributed and goes in the bell (iOS 01f71184).
        // The spending chain has a switch of its own, and each cold account its own. Switched off
        // it is still ours - still watched, still counted for the self-send test - just quiet
        // (iOS ba352a2).
        val spendingMuted = if (settingsRepository.spendingReceiveNotifications.first()) emptySet() else spending
        // and each address's own switch (iOS b2d6775c): quiet, still in the bell
        val notifiable = withoutMuted(watched - spendingMuted - coldMutedAddresses, mutedForCurrentWallet())
        // "Ours" for the self-send input test includes the chatting address too.
        val ownAll = watched

        // Balances - one batch request per 100 addresses (spending and chatting first, then
        // cold), not one request per address (audit 2026-11-25 B7); any failure keeps every
        // baseline untouched.
        val currentBalances = mutableMapOf<String, Long>()
        // read before the fetch: a pass that runs after skipped ones rings for nothing (its
        // receives still go in the bell)
        val silent = baselinesStale
        for (chunk in ((spending + walletAddress).toList() + cold).chunked(100)) {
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
                // The UI refresh signal stays about the spending addresses, as before:
                // the chatting address's balance moves with every message sent. Its first funds
                // (0 -> more) do count: they end the zero-balance funding gate (audit 2026-11-25 R2).
                if (address != walletAddress || previous == 0L) changedAddresses.add(address)
            }
            if (balance > previous && !isFirstRun) {
                if (floorsSeeded) { persistFloors(walletAddress); floorsSeeded = false }
                attributeAndMaybeNotifyIncrease(
                    address = address,
                    delta = balance - previous,
                    walletAddress = walletAddress,
                    ownAll = ownAll,
                    rings = ringsAllowed && address in notifiable,
                    api = api
                )
                // Switched account meanwhile: stop, and save nothing more for this one now; the
                // next catch-up for it starts from the saved baseline (iOS 83806b3d).
                if (!isStillCurrent(walletAddress)) return@withLock
            }
            baselines[address] = balance
        }
        if (floorsSeeded) persistFloors(walletAddress)

        if (changed) {
            saveBaselines(baselines, walletAddress)
            if (changedAddresses.isNotEmpty()) {
                _utxoActivityEvents.tryEmit(changedAddresses)
            }
        }
    }

    /**
     * Attributes a balance increase to its transaction(s) via recent history for the address:
     * per unhandled tx paying this address, resolve the inputs - any own address among them
     * means self-transfer, suppressed silently; otherwise a bell row for the tx's summed outputs
     * to this address, and a banner when [rings]. If history can't attribute the delta at all, a
     * neutral "Balance increased" row goes in the bell instead (never silently missing real funds).
     */
    private suspend fun attributeAndMaybeNotifyIncrease(
        address: String,
        delta: Long,
        walletAddress: String,
        ownAll: Set<String>,
        rings: Boolean,
        api: KaspaRestApi
    ) {
        ensureHandledLoaded(walletAddress)
        val isChatting = address == walletAddress
        // Three: a catch-up runs every foreground, and the chatting address's newest are mostly
        // your own photos and voice notes, each a large read (iOS audit 2026-11-27 B6).
        val transactions = try {
            api.getTransactions(address, limit = CATCH_UP_TX_LIMIT)
        } catch (e: Exception) {
            emptyList()
        }
        // That read can take a while: if the account changed meanwhile, this receive isn't the
        // current account's news. Left unmarked, so the catch-up finds it on the way back (iOS
        // 4f8e14bb).
        if (walletAddressOrNull() != walletAddress) return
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
        setCatchUpFloor(nextChattingFloor(transactions, floor, nowMs), address, walletAddress)
        // the first look only sets where it starts (the chatting address's always; another's
        // while it's quiet)
        if (isFirstLookOnly(storedFloor, isChatting, rings)) return
        if (transactions.isEmpty()) {
            // The history read failed: the coins themselves say what came (not for the chatting
            // address, whose balance moves with every chat payment too; iOS 46bde0ad).
            if (!isChatting) announceUnattributedCoins(address, delta, floor, ownAll, rings, walletAddress, api)
            return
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
            val inputAddresses = tx.inputs.mapNotNull { it.previousOutpointAddress }.filter { it.isNotEmpty() }
            val isSelfSend = inputAddresses.isNotEmpty() && inputAddresses.any { it in ownAll }
            markHandled(tx.transactionId, walletAddress)
            attributedAny = true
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
        if (!attributedAny && !isChatting) {
            // Balance grew but none of the fetched recent txs pays this address (deep history
            // page or indexer lag): the coins themselves say what came (iOS 46bde0ad).
            announceUnattributedCoins(address, delta, floor, ownAll, rings, walletAddress, api)
        }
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
            if (inputAddresses.any { it in ownAll }) continue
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
    ) {
        if (totalSompi <= 0) return
        // an address whose notifications are off is left out entirely, bell included (iOS
        // 46bde0ad, owner 2026-12-01); the caller has already marked it handled
        if (!listsInBell(address)) return
        // The chatting address: the payment sync may have bannered this payment already.
        // One notice per transaction (iOS 428a797b `InAppBanner.claim`): the payment sync, or this
        // transaction's Received push (`address_activity`, same tx_id) already showing, means none.
        // in the app's language (iOS audit 2026-11-27 M10)
        val title = notice(com.kachat.app.R.string.notice_received, "${com.kachat.app.repository.ChatRepository.formatKas(totalSompi)} ${KaspaUnit.symbol}")
        val pushShowing = notificationHelper.isReceivedPushShowing(dedupeKey, totalSompi)
        // A Cold Storage address has no history sheet of its own here: the tap opens Wallet (iOS
        // 428a797b).
        val opensAddress = !isColdOnly(address, walletAddressOrNull(), walletManager.allSpendingAddresses().toSet())
        // Nor when its Received push already came, even one tapped and gone from the shade (iOS
        // `InAppBanner.pushArrived`, 2026-11-22).
        if (banner && !notificationHelper.pushArrived(dedupeKey) && notificationHelper.claimForBanner(dedupeKey) && !pushShowing) {
            notificationHelper.showAddressActivity(
                title = title,
                text = describe(address),
                dedupeKey = dedupeKey,
                kind = kindOf(address),
                // One address per notification here (each receipt is posted per address), so the
                // tap opens that address's History (iOS 13046ad).
                address = address.takeIf { opensAddress }
            )
        }
        // Also list it in the Profile notifications bell; the row opens the same address's
        // History (iOS 95e2cba).
        notificationCenter.record("wallet-$dedupeKey", "wallet", title, describe(address), happenedAtMs ?: System.currentTimeMillis(), address.takeIf { opensAddress })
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
        notificationCenter.record("wallet-$dedupeKey", "wallet", notice(com.kachat.app.R.string.notice_balance_increased, "${com.kachat.app.repository.ChatRepository.formatKas(delta)} ${KaspaUnit.symbol}"), describe(address), System.currentTimeMillis(), address.takeIf { opensAddress })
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

    private fun describe(address: String): String {
        if (address == walletAddressOrNull()) return notice(com.kachat.app.R.string.notice_chatting_address, shortAddress(address))
        // e.g. "Cold storage address kaspa:qq... (Savings)" (iOS)
        coldLabelByAddress[address]?.let { return notice(com.kachat.app.R.string.notice_cold_storage_address, shortAddress(address), it) }
        return notice(com.kachat.app.R.string.notice_spending_address, shortAddress(address))
    }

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
        if (address == walletAddress) return prefs.getLong(chattingFloorKey(walletAddress), 0L).takeIf { it > 0L }
        ensureFloorsLoaded(walletAddress)
        return floors[address]?.takeIf { it > 0L }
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

    /** A transaction with no payload: plain KAS, not a KaChat chat payment, message or handshake. */
    private fun isPlainTransfer(tx: TransactionResponse): Boolean = tx.payload.isNullOrEmpty()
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
        internal fun isFirstLookOnly(storedFloor: Long?, isChatting: Boolean, rings: Boolean): Boolean =
            storedFloor == null && (isChatting || !rings)

        /** A transaction at or below the floor was already looked at (or is from before the
         *  address was watched): it explains the balance without being filed again (iOS R2). An
         *  unknown block time is now. */
        internal fun isAtOrBelowFloor(blockTimeMs: Long?, floor: Long, nowMs: Long): Boolean =
            (blockTimeMs ?: nowMs) <= floor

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
        internal fun nextChattingFloor(transactions: List<TransactionResponse>, floor: Long, nowMs: Long): Long {
            val held = transactions
                .filter { !it.belongsInHistory }
                .mapNotNull { it.blockTime }
                .filter { it > floor && nowMs - minOf(nowMs, it) < 10 * 60 * 1000L }
                .minOrNull()
            var newest = transactions.mapNotNull { it.blockTime }.maxOrNull() ?: (if (floor == 0L) nowMs else floor)
            if (held != null) newest = minOf(newest, held - 1)
            return maxOf(newest, floor)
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
        fun ringsOnReceive(featureOn: Boolean, addressSwitchOn: Boolean, isChatting: Boolean, spendingOn: Boolean): Boolean =
            featureOn && addressSwitchOn && (isChatting || spendingOn)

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
