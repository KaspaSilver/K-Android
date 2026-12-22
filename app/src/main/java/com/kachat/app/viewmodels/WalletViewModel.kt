package com.kachat.app.viewmodels

import com.kachat.app.R
import com.kachat.app.util.UserFacingError
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.models.WalletSourceFamily
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.services.AddressHistoryLoad
import com.kachat.app.services.AddressHistoryMemory
import com.kachat.app.services.AddressHistoryService
import com.kachat.app.services.pays
import com.kachat.app.services.KaspaWalletEngine
import com.kachat.app.services.SpendingAddressDiscovery
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaUtxoSelector
import com.kachat.app.util.SendFeeModel
import com.kachat.app.util.UtxoMath
import com.kachat.app.util.ImagePrep
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaUnit
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import javax.inject.Inject

/** How many identity-chain indices one "Change Chatting Address" scan pass covers (matches iOS). */
const val CHATTING_ADDRESS_SCAN_BATCH = 50

/** A balance read this recently is not fetched again when another screen's view model opens. */
private const val OPEN_BALANCE_FRESH_MS = 10_000L

@HiltViewModel
class WalletViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val walletManager: WalletManager,
    private val walletService: WalletService,
    private val walletEngine: KaspaWalletEngine,
    private val settings: AppSettingsRepository,
    private val spendingAddressDiscovery: SpendingAddressDiscovery,
    /** Reused purely for its address-string-keyed REST fetchers (`getTransactionHistory`/
     *  `getUtxos`) - it has no Cold-Storage-account/kpub state, so it's just as valid a data
     *  source here as it is for Cold Storage's own tx-history screen. */
    private val addressHistoryService: AddressHistoryService,
    private val pushRegistrationManager: com.kachat.app.services.PushRegistrationManager,
    private val onboardingGate: com.kachat.app.services.OnboardingGate,
    private val chatRepository: com.kachat.app.repository.ChatRepository,
    /** Typed-name resolution (.kachat only) - iOS NameServicesClient. */
    private val nameServices: com.kachat.app.services.NameServicesClient,
    /** .kachat owners count toward the "Contains username" tag (iOS 881ada6). Lazy, and only asked
     *  where the registry is launched, so mainnet never builds it (iOS 7227d69). */
    private val kachatRegistry: dagger.Lazy<com.kachat.app.services.kachatnames.KachatNamesRegistry>,
    /** Which accounts still owe the backup steps, and when Backup Hygiene is due (iOS d063b897). */
    val accountBackupStatus: com.kachat.app.services.AccountBackupStatus,
    // What deleting an account also removes (iOS d063b897). Lazy: nothing else here reaches them.
    private val addressBookManager: dagger.Lazy<com.kachat.app.services.AddressBookManager>,
    private val notificationFeed: dagger.Lazy<com.kachat.app.services.GlobalNotificationCenterStore>,
    private val groupRepository: dagger.Lazy<com.kachat.app.repository.GroupRepository>,
    private val paymentNoticeOutbox: dagger.Lazy<com.kachat.app.services.PaymentNoticeOutbox>,
    private val addressActivityNotifier: dagger.Lazy<com.kachat.app.services.AddressActivityNotifier>,
    private val notificationHelper: dagger.Lazy<com.kachat.app.services.NotificationHelper>,
    /** Delete Account empties the profile image and record caches too (iOS 5b7c772c). */
    private val cacheManager: dagger.Lazy<com.kachat.app.services.CacheManager>,
    /** Delete Account forgets the account's kUSDT too (iOS 5b7c772c `TokenWallet.forgetLocalData`). */
    private val tokenWallet: dagger.Lazy<com.kachat.app.services.tokens.TokenWallet>,
    /** Delete Account removes KaPost's, Public Chats', KaPlay's, Cold Storage's, the Portfolio's
     *  and Trestly's data too (iOS 148a5331 `removeLocalData`). */
    private val accountFeatureCleanup: dagger.Lazy<com.kachat.app.services.AccountFeatureCleanup>,
    /** Manage Addresses after a spending address's send (iOS 46bde0ad `settleSpendingChange`). */
    private val changeSettler: com.kachat.app.services.SpendingChangeSettler,
) : ViewModel() {

    /**
     * The send screens' sends ([onSendClicked], [withdrawFromSpendingAddress]), each kept to the
     * presentation that started it - see [com.kachat.app.util.PresentationSends]. A send screen
     * closed mid-send (iOS lets Cancel close it at any time) leaves its send running here, and
     * its outcome never reaches the next send screen.
     */
    val sends = com.kachat.app.util.PresentationSends<String>()

    // Fires when the user taps a bottom tab that's already selected — lets that tab's screen
    // dismiss its own transient UI (e.g. a full-screen QR overlay) instead of the tap being a
    // dead no-op, since re-navigating to an already-selected destination doesn't recompose it.
    // The counter makes every tap distinct even when re-tapping the same route repeatedly.
    private val _tabReselectSignal = MutableStateFlow(0 to "")
    val tabReselectSignal: StateFlow<Pair<Int, String>> = _tabReselectSignal.asStateFlow()

    fun notifyTabReselected(route: String) {
        _tabReselectSignal.value = (_tabReselectSignal.value.first + 1) to route
    }

    // A tab route's own screen can toggle an internal full-screen state (e.g. Cold Storage's QR
    // scanner) without navigating to a new route — the floating bottom nav bar's visibility is
    // otherwise purely route-based, so it would stay overlaid on top of a full-screen camera view.
    // Screens raising this must always clear it again on dismiss (including back-press).
    private val _hideBottomBar = MutableStateFlow(false)
    val hideBottomBar: StateFlow<Boolean> = _hideBottomBar.asStateFlow()

    private val _hasWallet = MutableStateFlow(walletManager.hasWallet())
    val hasWallet: StateFlow<Boolean> = _hasWallet

    // Armed whenever an account is added — both the create-a-new-wallet flow
    // ([finishCreatingAccount]) and the import flow (`ImportWalletScreen`'s `onImported`)
    // — so the main app shows the Welcome Guide automatically. The guide always appears on
    // create/import regardless of the "show setup guides" setting (that toggle only gates the
    // replayable guide entries in Settings). Also re-armed by the guide's own language step to
    // restart it in the newly-picked language. Transient/in-memory only — the first composable to
    // notice it is expected to call `consumePendingWelcomeGuide()` right after presenting the
    // guide, so this is a one-shot signal, not a persisted flag.
    private val _pendingWelcomeGuide = MutableStateFlow(false)
    val pendingWelcomeGuide: StateFlow<Boolean> = _pendingWelcomeGuide

    fun markPendingWelcomeGuide() {
        _pendingWelcomeGuide.value = true
        // The sync isn't held for the guide (iOS 824a30bb, owner 2026-11-26): the guide has no
        // text field to slow down any more, so the first sync runs during it and sets up live
        // updates and push from the start. Only what mustn't cover the guide waits for it.
        onboardingGate.wizardShown()
    }

    fun consumePendingWelcomeGuide() {
        _pendingWelcomeGuide.value = false
    }

    private val _address = MutableStateFlow<String?>(null)
    val address: StateFlow<String?> = _address

    private val _accountName = MutableStateFlow<String?>(null)
    val accountName: StateFlow<String?> = _accountName

    private val _accounts = MutableStateFlow(walletManager.getAllAccounts())
    val accounts: StateFlow<List<WalletManager.Account>> = _accounts

    val balance: StateFlow<String> = walletService.balance.map { 
        val kAs = it.toDouble() / 100_000_000.0
        "%.2f %s".format(kAs, KaspaUnit.symbol)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "0.00 ${KaspaUnit.symbol}")

    /** The toolbar balance: "--" until a fetch has answered, never a "0" that isn't known
     *  (iOS 83806b3d BalanceToolbarLabel). */
    val fullBalance: StateFlow<String> = combine(walletService.balance, walletService.balanceKnown) { balance, known ->
        if (!known) "-- ${KaspaUnit.symbol}"
        // The plain KAS figure, never a padded "12.50000000" (iOS 5d9bb760, audit 2026-12-01 L31).
        else "${KaspaUnit.plain(balance)} ${KaspaUnit.symbol}"
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "-- ${KaspaUnit.symbol}")

    val balanceSompi: StateFlow<Long> = walletService.balance

    // --- Spending address (separate from the identity address above) --------------------
    private val _spendingAddress = MutableStateFlow<String?>(null)
    val spendingAddress: StateFlow<String?> = _spendingAddress

    /** Every revealed spending address together (iOS bfe9f022 WalletView `spendingTotalSompi`):
     *  Wallet's Spending line. Null until it is known. */
    val spendingTotalSompi: StateFlow<Long?> = walletService.spendingTotalBalance

    /** Whether [address] was ever used; null when it couldn't be read (a wallet-only account's Main Address, iOS 5.6). */
    suspend fun addressEverUsed(address: String): Boolean? = walletService.addressEverUsed(address)

    /** The chatting address's balance for Wallet's Chatting line and total (iOS
     *  `wallet.balanceSompi`): null until a fetch has answered, which shows as a dash, never as 0. */
    val knownChattingSompi: StateFlow<Long?> =
        combine(walletService.balance, walletService.balanceKnown) { balance, known ->
            balance.takeIf { known }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** For which account and when the chat's + panel last read the account's Kaspa. */
    private var plusPanelKaspaReadAt: Pair<String?, Long>? = null

    /** True (and stamped) when the chat's + panel may read the account's Kaspa again: at most every 30 s for the same
     *  account (iOS 7d3fc478 `lookUpKaspaTotal`, audit 2026-12-08 L17). */
    fun claimPlusPanelKaspaRead(): Boolean {
        val now = System.currentTimeMillis()
        val account = walletManager.activeAddressFlow.value
        val last = plusPanelKaspaReadAt
        if (last != null && last.first == account && now - last.second < 30_000L) return false
        plusPanelKaspaReadAt = account to now
        return true
    }

    /** For which account and when (unix ms) Wallet's appear last ran its balance requests. */
    private var walletAppearRefreshed: Pair<String?, Long>? = null

    /** True (and stamped) when Wallet's appear may run its balance requests again: at most every
     *  30 s for the same account, as tab switches otherwise started them each time (iOS bfe9f022
     *  `appearRefreshedAt`). */
    fun claimWalletAppearRefresh(): Boolean {
        val now = System.currentTimeMillis()
        val account = walletManager.activeAddressFlow.value
        val last = walletAppearRefreshed
        if (last != null && last.first == account && now - last.second < 30_000L) return false
        walletAppearRefreshed = account to now
        return true
    }

    fun refreshSpendingAddress() {
        _spendingAddress.value = try { walletManager.currentSpendingAddress() } catch (e: Exception) { null }
        viewModelScope.launch {
            warmSpendingAddressCache()
            walletService.refreshSpendingBalance()
        }
    }

    /**
     * Every revealed address of the active account in the derivation cache, worked out off the
     * main thread with one seed read per chain for whatever is missing (iOS 5b7c772c
     * `cachedOrDerivedChainAddresses`, audit #20). The full address lists after it - the spending
     * total, Manage Addresses - then read the cache and decrypt nothing on the main thread.
     */
    private suspend fun warmSpendingAddressCache() = withContext(Dispatchers.Default) {
        val account = walletManager.getActiveAccount() ?: return@withContext
        val base = WalletManager.QUANTUM_INDEX_BASE
        val indices = (0..WalletManager.legacyMaxSpendingIndex(account)) +
            (base until base + WalletManager.maxQuantumIndex(account) + 1)
        runCatching { walletManager.deriveSpendingAddresses(indices) }
        Unit
    }

    /** Suspend variant of [refreshSpendingAddress]'s balance refresh - awaits the actual fetch
     *  instead of firing it into [viewModelScope], for callers (the Profile screen's pull-to-
     *  refresh) that need to know when it's actually done before dismissing a refresh spinner. */
    suspend fun refreshSpendingBalanceAndAwait() {
        warmSpendingAddressCache()
        walletService.refreshSpendingBalance()
    }

    // -------------------------------------------------------------------------
    // Manage Addresses screen — every spending-chain address derived so far, so the user can
    // find/copy an old one that might still hold a stray balance.
    // -------------------------------------------------------------------------

    // Raw rows as loaded/edited. NEVER exposed directly: their isCurrent (and a hidden flag that
    // wrongly caught the primary) can be stale — built from a pre-rotation read, painted from a
    // persisted snapshot, or overwritten by an in-flight load that started before a send rotated
    // the primary. The public [manageAddresses] below re-derives those flags on every emission.
    private val _manageAddressesRaw = MutableStateFlow<List<WalletService.SpendingAddressEntry>>(emptyList())

    /**
     * THE isCurrent SINGLE-SOURCE RULE: the flag is DERIVED, never stored. Rendered rows stamp
     * isCurrent purely from [WalletManager.primarySpendingIndexFlow] (the authoritative live
     * index) at combine time — so no persisted or captured isCurrent is ever trusted. Any row
     * may be hidden, the current one too (iOS 245a5d2).
     */
    val manageAddresses: StateFlow<List<WalletService.SpendingAddressEntry>> =
        combine(_manageAddressesRaw, walletManager.primarySpendingIndexFlow) { rows, primary ->
            rows.map { entry ->
                val isCurrent = primary != null && entry.index == primary
                if (entry.isCurrent == isCurrent) entry else entry.copy(isCurrent = isCurrent)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _manageAddressesLoading = MutableStateFlow(false)
    val manageAddressesLoading: StateFlow<Boolean> = _manageAddressesLoading.asStateFlow()

    /** Quantum-safe (KIP-22) rows whose key is on chain (they spent once), lowercased: the shield
     *  is off for good. Seeded from the local marks, confirmed per row by the on-chain probe
     *  (iOS ManageAddressesView.quantumSpentAddresses). */
    private val _quantumSpentAddresses = MutableStateFlow<Set<String>>(emptySet())
    val quantumSpentAddresses: StateFlow<Set<String>> = _quantumSpentAddresses.asStateFlow()

    /** The running per-row shield probe; a newer load replaces it. */
    private var quantumShieldJob: kotlinx.coroutines.Job? = null

    /**
     * Quantum shields for [rows] (iOS loadEntries): local spend marks at once, then the chain's
     * word per row, one at a time, for spends made on another device or before a restore. A
     * spent mark is permanent - a revealed key cannot be unrevealed.
     */
    private fun refreshQuantumShields(rows: List<WalletService.SpendingAddressEntry>) {
        val quantum = rows.filter { it.isQuantum }
        _quantumSpentAddresses.value = quantum.map { it.address.lowercase() }
            .filter { walletManager.isQuantumAddressSpentLocally(it) }.toSet()
        val candidates = quantum.filter { it.address.lowercase() !in _quantumSpentAddresses.value }
        quantumShieldJob?.cancel()
        if (candidates.isEmpty()) return
        quantumShieldJob = viewModelScope.launch {
            for (entry in candidates) {
                if (walletService.quantumAddressSpentState(entry.address) == true) {
                    _quantumSpentAddresses.value = _quantumSpentAddresses.value + entry.address.lowercase()
                }
            }
        }
    }

    // Monotonic ticket for loadManageAddresses commits: only the NEWEST in-flight live load may
    // write its result, so a slow load that started before a rotation/newer refresh can never
    // overwrite fresher rows with pre-rotation balances.
    private var manageAddressesLoadGeneration = 0

    /** The account [_manageAddressesRaw] was loaded for, lowercased (release audit 2026-11-29 S1):
     *  rows of any other account are never shown, seeded from or kept on a failed live load. */
    private var manageAddressesOwner: String? = null

    private fun activeAccountKey(): String? = walletManager.getActiveAccount()?.address?.lowercase()

    /**
     * Another account, or none (switch, Log Out, Delete Account; release audit 2026-11-29 S1):
     * the address list and everything worked out from it are emptied, a load started for the last
     * account can't commit ([manageAddressesLoadGeneration]), and the 20 s list reuse is
     * forgotten, so no address step or Manage Addresses shows the previous account's rows.
     */
    private fun clearManageAddresses() {
        manageAddressesLoadGeneration++
        manageAddressesOwner = null
        _manageAddressesRaw.value = emptyList()
        _manageAddressesLoading.value = false
        quantumShieldJob?.cancel()
        quantumShieldJob = null
        _quantumSpentAddresses.value = emptySet()
        _domainOwningAddresses.value = emptySet()
        com.kachat.app.ui.screens.RecentAddressListLoad.clear()
    }

    /** Rows listed for an account other than [owner] go (release audit 2026-11-29 S1). */
    private fun dropOtherAccountRows(owner: String?) {
        val listed = manageAddressesOwner ?: return
        if (listed != owner) clearManageAddresses()
    }

    /**
     * The saved list at once, before a step's first default pick (iOS `cachedSpendingAddressList()`
     * in SwapSellFromStep, release audit 2026-11-29 N1): only when nothing is listed yet, and only
     * the signed-in account's. The live load replaces it.
     */
    fun seedManageAddressesFromSnapshot() {
        val owner = activeAccountKey() ?: return
        dropOtherAccountRows(owner)
        if (_manageAddressesRaw.value.isNotEmpty()) return
        val cached = try { walletService.cachedSpendingAddressList() } catch (e: Exception) { emptyList() }
        if (cached.isNotEmpty() && activeAccountKey() == owner) {
            manageAddressesOwner = owner
            _manageAddressesRaw.value = cached
        }
    }

    init {
        // Current-index freshness: a send from the current spending address (Send Kaspa with that
        // address as its From, withdrawFromSpendingAddress) moves the index onto its fresh change
        // address. This collector refreshes the displayed spending address, moves the old row's
        // balance to the new one optimistically, and kicks a reconciling reload.
        viewModelScope.launch {
            var lastPrimary: Int? = null
            walletManager.primarySpendingIndexFlow.collect { primary ->
                _spendingAddress.value = try { walletManager.currentSpendingAddress() } catch (e: Exception) { null }
                val previous = lastPrimary
                lastPrimary = primary
                if (primary == null || previous == null || previous == primary) return@collect
                val current = _manageAddressesRaw.value
                if (current.isEmpty()) return@collect
                // The send's change moved the old row's balance to the new index.
                val sweptFromOldPrimary = current.firstOrNull { it.index == previous }?.balanceSompi ?: 0L
                _manageAddressesRaw.value = current.map { entry ->
                    when (entry.index) {
                        primary -> entry.copy(hidden = false, balanceSompi = entry.balanceSompi + sweptFromOldPrimary)
                        previous -> entry.copy(balanceSompi = 0L)
                        else -> entry
                    }
                }
                // Background reconcile with real on-chain state (also adds the new primary row
                // when it was a freshly derived index the list has never shown).
                loadManageAddresses()
            }
        }
    }

    fun loadManageAddresses() {
        viewModelScope.launch { loadManageAddressesInternal() }
    }

    /**
     * Awaited variant for the Manage Addresses pull-to-refresh: the screen keeps its refresh
     * spinner up exactly as long as THIS call runs and dismisses it when the call returns —
     * never by watching [manageAddressesLoading], which background reloads (the rotation
     * collector, Generate, Activate, Withdraw) also drive and which never even flips on a warm
     * refresh (it only signals the empty-list initial load). The load itself still runs in
     * [viewModelScope], so backing out of the screen mid-refresh cancels only the wait, not the
     * load. Returning is always safe even when a newer load superseded this one and the
     * generation fence dropped its commit: the fresher rows are already on their way.
     */
    suspend fun loadManageAddressesAndAwait() {
        viewModelScope.launch { loadManageAddressesInternal() }.join()
    }

    private suspend fun loadManageAddressesInternal() {
        // rows of another account never stay, even when this load fails (audit 2026-11-29 S1)
        val owner = activeAccountKey()
        dropOtherAccountRows(owner)
        val generation = ++manageAddressesLoadGeneration
        try {
            if (owner == null) return
            // Instant paint from the persisted snapshot of the last full load (balances may be
            // a refresh stale — the live load below replaces them). Only seeds when the screen
            // has nothing yet, so a live list never regresses to older data.
            if (_manageAddressesRaw.value.isEmpty()) {
                val cached = try { walletService.cachedSpendingAddressList() } catch (e: Exception) { emptyList() }
                if (cached.isNotEmpty()) {
                    manageAddressesOwner = owner
                    _manageAddressesRaw.value = cached
                }
            }
            _manageAddressesLoading.value = _manageAddressesRaw.value.isEmpty()
            val live = try { warmSpendingAddressCache(); walletService.getSpendingAddressList() } catch (e: Exception) { emptyList() }
            // Stale-load fence: a newer load (or the post-rotation reconcile, or an account
            // switch) superseded this one while its network round trip ran — its rows are
            // pre-rotation or the other account's, drop them.
            if (generation == manageAddressesLoadGeneration && activeAccountKey() == owner &&
                manageAddressesCommitsLive(live.isNotEmpty(), _manageAddressesRaw.value.isEmpty(), manageAddressesOwner, owner)
            ) {
                manageAddressesOwner = owner
                _manageAddressesRaw.value = live
            }
            if (generation != manageAddressesLoadGeneration) return
            refreshQuantumShields(_manageAddressesRaw.value)
            // "Contains domain" tags: batched cached KNS lookups after the rows are visible. The
            // chatting address first: it can hold a domain as much as any spending address
            // (iOS 428a797b).
            refreshDomainOwningAddresses(
                (listOfNotNull(address.value) + _manageAddressesRaw.value.map { it.address }).distinct()
            )
        } finally {
            // try/finally so no exit — success, a throw, or cancellation — can strand the
            // initial-load spinner.
            _manageAddressesLoading.value = false
        }
    }

    /**
     * Hiding is purely a display preference — the address and its label are untouched; it's just
     * filtered out of the main Manage Addresses list. Any address can be hidden or shown, funded
     * ones and the current one too (iOS 245a5d2): Address Visibility brings any back, and
     * Profile's Manage Addresses total still counts it. Commits and flips the row instantly - no
     * network. [onResult] reports whether it was persisted.
     */
    fun setManageAddressHidden(index: Int, hidden: Boolean, onResult: (Boolean) -> Unit = {}) {
        val account = walletManager.getActiveAccount()
        if (account == null) {
            onResult(false)
            return
        }
        // by hand either way: no longer one K hid while it waited for a payment (iOS 09c9e601)
        walletManager.forgetWaitingReceive(account.address, index)
        walletManager.setSpendingAddressHidden(account.address, index, hidden)
        _manageAddressesRaw.value = _manageAddressesRaw.value.map {
            if (it.index == index) it.copy(hidden = hidden) else it
        }
        onResult(true)
    }

    /** Each address's own Received switch (iOS b2d6775c, Manage Addresses' ⋮): the addresses
     *  switched off, lowercased, for the signed-in wallet. */
    val receiveMutedAddresses: kotlinx.coroutines.flow.StateFlow<Set<String>>
        get() = addressActivityNotifier.get().mutedAddresses

    /** Loads the switches above for the signed-in wallet (a screen that shows them appeared). */
    fun reloadReceiveSwitches() = addressActivityNotifier.get().reloadMutedForCurrentWallet()

    /** Coins moved on watched addresses (the addresses named), for Manage Addresses' reload while it's on screen (iOS
     *  1c54aa68 `.ownAddressUtxoActivity`, audit 2026-12-10-2 M7). */
    val ownAddressUtxoActivity: kotlinx.coroutines.flow.SharedFlow<Set<String>>
        get() = addressActivityNotifier.get().utxoActivityEvents

    /** Own-address balances changed, no addresses named (iOS `.ownAddressActivity`): Manage Addresses reloads on it,
     *  unfiltered, beside [ownAddressUtxoActivity] (iOS 1c54aa68 `ManageAddressesView`). */
    val ownAddressActivity: kotlinx.coroutines.flow.SharedFlow<Unit>
        get() = addressActivityNotifier.get().ownAddressActivityEvents

    /** The signed-in account's chatting address or one of its derived spending addresses (iOS `isOwnHotAddress`). */
    fun isOwnHotAddress(address: String): Boolean = walletManager.isOwnHotAddress(address)

    /** Turns one address's Received notification on or off; the push registration follows. */
    fun setAddressReceiveNotify(address: String, on: Boolean) = addressActivityNotifier.get().setAddressSwitch(on, address)

    /** Address Visibility > Hide All (iOS 245a5d2): every revealed spending address hidden, so
     *  Manage Addresses starts over with only the chatting address. */
    fun hideAllSpendingAddresses() {
        walletService.hideAllSpendingAddresses()
        _manageAddressesRaw.value = _manageAddressesRaw.value.map { it.copy(hidden = true) }
    }

    /** A From address's balance (the sum of the address's UTXOs as the node sees it), the REST
     *  gateway's coins when no node answers. Null when neither can: a failed read says nothing
     *  about the balance, so it stays unknown rather than showing as 0 (iOS bfe9f022). */
    suspend fun addressBalanceSompi(address: String): Long? =
        walletEngine.nodeBalance(address)
            // the listed coins, REST-read ones included: a balance shows them (iOS 7d3fc478, audit 2026-12-07-3 M6)
            ?: runCatching { com.kachat.app.util.UtxoMath.checkedTotal(walletEngine.fetchListedUtxosOrThrow(address).map { it.utxoEntry.amount }) }.getOrNull()
                // an empty answer from the REST API alone is unknown, never an Available of 0 (iOS 7d3fc478, audit 2026-12-08-5 L37)
                ?.takeUnless { com.kachat.app.services.RestOnlyBalance.saysNothing(null, it) }

    /** Sets or clears (blank/null) a nickname for one spending-chain address, shown in place of "Address #N". */
    fun setManageAddressLabel(index: Int, label: String?) {
        walletService.setSpendingAddressLabel(index, label)
        _manageAddressesRaw.value = _manageAddressesRaw.value.map {
            if (it.index == index) it.copy(label = label?.trim()?.takeIf { l -> l.isNotBlank() }) else it
        }
    }

    /**
     * The address to show on the Receive QR: one that has never been used, on the regular chain
     * (iOS 5b7c772c: a regular address takes kUSDT as well as Kaspa).
     *
     * Reusing an address across payments links them to each other and to you, so the QR must
     * never hand out one that has already appeared on chain. Two rules, in order:
     *
     * 1. The address it handed out last time, while that is still unused - and regular. It does
     *    NOT mint a new address per tap - an unused address is still unused the second time you
     *    open it, and minting one per tap would balloon the address list and lengthen every
     *    future gap-limit scan for no privacy gained.
     * 2. Otherwise the lowest regular slot never used: the lowest hidden, live-confirmed unused
     *    one (recycling it), else a brand-new slot past the regular chain's end - remembered as
     *    the receive pointer for next time.
     *
     * Picking has no side effects (iOS 24c2094): nothing is un-hidden or revealed, and the chain
     * is not extended. With [revealing] - the Receive QR is actually being shown - the address goes
     * on the Manage Addresses list, the chain extended to it if needed so its payment is watched
     * ([revealSpendingAddress]). Without it (Profile or the New sheet warming the QR ahead of the
     * tap) nothing about the list changes: an address appearing after Hide All with nobody having
     * done anything was exactly that.
     *
     * The primary is never changed. Receiving and spending are separate jobs: which address a
     * payment comes out of is not the QR's business.
     *
     * [onResult] receives the address to draw, or null when nothing can be derived. A live check
     * that FAILS keeps the current answer rather than rotating on a guess: rotating whenever the
     * network hiccups is how an address list fills with empty slots.
     *
     * Matches iOS's WalletManager.freshReceiveAddress(revealing:).
     */
    fun resolveFreshReceiveAddress(revealing: Boolean = false, onResult: (String?) -> Unit) {
        // One resolve at a time: Wallet's warm-up and the sheet's each took a fresh slot when the pointer was paid, and
        // the QR flipped between them; queued, the second keeps the first's pointer (Rule 1) (iOS 7d3fc478 `receiveResolve`,
        // audit 2026-12-07-3 L14, 2026-12-07-4 L16).
        viewModelScope.launch { receiveResolveLock.withLock {
            val walletAddress = try { walletManager.getAddress() } catch (e: Exception) { null }
            val current = try { walletManager.currentSpendingAddress() } catch (e: Exception) { null }
            val account = walletManager.getActiveAccount()
            if (walletAddress == null || current == null || account == null) {
                onResult(null)
                return@launch
            }
            // The QR is for the account active now: an answer that comes back after a switch
            // belongs to the other account and is dropped, nothing written (iOS fb2323e, IOS-109
            // / AND-056 follow-up).
            fun switched() = walletManager.getActiveAccount()?.address != walletAddress
            val entries = try { warmSpendingAddressCache(); walletService.getSpendingAddressList() } catch (e: Exception) { emptyList() }
            // Kept unless it's known used: an answer the busy API couldn't give moved it on, under a
            // camera pointed at it, and the one copied was later handed out again (iOS f5def5c8,
            // audit 2026-12-05 M2, undoing 1756bbed). Unknown (list failed, or the row was not
            // live-checked) counts as "not used" here. A slot the list doesn't hold yet (a pointer
            // never revealed) asks the chain, as iOS's spendingAddressUsedState does.
            // Shown now: asked of the network, never this session's "unused" (iOS 7d3fc478, audit 2026-12-07-2 M4);
            // warming the QR answers from what's known (2026-12-07-3 L15).
            suspend fun confirmedUsed(address: String): Boolean {
                if (walletService.cachedSpendingAddressUsedState(address) == true) return true
                val entry = entries.firstOrNull { it.address == address }
                    ?: return walletService.spendingAddressUsedState(address, skipSessionCache = revealing) == true
                return entry.liveChecked && (entry.everUsed || entry.balanceSompi > 0L)
            }
            // kUSDT lands at the covenant's address, never this one's history: an address that may hold it is used
            // (iOS 7d3fc478, audit 2026-12-08 M3). Derives, so off the main thread.
            val tokens = tokenWallet.get()
            val mayHoldKusdt = withContext(Dispatchers.Default) { runCatching { tokens.possibleHoldingIndices() }.getOrDefault(emptySet()) }

            val storedIndex = walletManager.getReceiveAddressIndex(walletAddress)
            val stored = storedIndex?.let { try { walletManager.deriveSpendingAddress(it) } catch (e: Exception) { null } }
            // Receive hands out REGULAR addresses again (iOS 7d3fc478, owner 2026-12-08, with kUSDT back; quantum-
            // protected ones in builds 10 and 11): a regular address takes kUSDT as well as Kaspa, and a quantum-resistant
            // one can't trade it, so nobody ends up with tokens on one by mistake. Quantum-resistant addresses are made on
            // purpose, in Manage Addresses' Address Actions. Change only ever goes to quantum slots, so a regular one is
            // never a send's change.
            val chosen: Pair<Int, String> = if (storedIndex != null && stored != null &&
                !WalletManager.isQuantumIndex(storedIndex) && storedIndex !in mayHoldKusdt && !confirmedUsed(stored)
            ) {
                // Rule 1: the pointer from last time, while it is still untouched - and regular.
                storedIndex to stored
            } else {
                // Rule 2: the lowest regular slot never used (iOS lowestUnusedRegularAddress): a
                // hidden, live-confirmed unused regular row (recycling it), else a brand-new slot
                // past the regular chain's end.
                // A receive address still waiting for its first payment is hidden too (iOS
                // 09c9e601) but already handed out: never offered again (release audit
                // 2026-11-29 M1; iOS needs the same in lowestUnusedRegularAddress).
                // Nor any slot handed out elsewhere (waiting or handed-out receive addresses, a
                // fresh one a screen holds) or one whose balance is unknown; the fresh path goes
                // past all of them (iOS e0ecf6ec `lowestUnusedRegularAddress`, audit 2026-11-29).
                // The builds 10 and 11 quantum pointer is kept as handed out first (iOS 7d3fc478
                // `retireQuantumReceivePointer`).
                walletManager.retireQuantumReceivePointer(walletAddress)
                // No hidden slot is recycled until kUSDT is known for this account, and never one that may hold it
                // (iOS 7d3fc478, audit 2026-12-08-4 L27, 2026-12-08 M3); one Generate un-hid meanwhile is passed over
                // (2026-12-08-3 L15).
                // Address #1 of an account made here, never seen, goes out first (iOS 5.6 `isUnseenFirst`)
                val recycled = receiveRecyclePick(
                    entries, takenRegularIndices(entries, walletAddress) + mayHoldKusdt,
                    unseenFirst = walletManager.isUnseenFirst(0, walletAddress), mayRecycle = tokens.holdingsKnown,
                )
                    ?.takeUnless { walletManager.isFreshRegularIndexTaken(it, walletAddress) || it !in walletManager.getHiddenSpendingIndices(walletAddress) }
                // Past the chain's end: held while it's checked on chain, so no swap payout, kUSDT Receive, card buy
                // or Generate takes it meanwhile, and a slot another device used is passed over (iOS 7d3fc478, audit
                // 2026-12-08 M2).
                val index = recycled ?: walletManager.checkedFreshRegularIndex(
                    WalletManager.FreshSlotPurpose.RECEIVE,
                    excluding = mayHoldKusdt,
                ) { walletService.spendingAddressUsedState(it) }
                if (index == null || switched()) {
                    onResult(null)
                    return@launch
                }
                val address = try { walletManager.deriveSpendingAddress(index) } catch (e: Exception) { null }
                if (address == null) {
                    onResult(current)
                    return@launch
                }
                walletManager.setReceiveAddressIndex(walletAddress, index)
                index to address
            }
            if (switched()) {
                onResult(null)
                return@launch
            }
            // Shown now: revealed, so it's watched for payments, for the account the QR was
            // resolved for (iOS ca09dd0, IOS-109 / AND-056) - but kept off Manage Addresses while
            // it's empty: it shows the moment something lands (iOS 09c9e601, owner 2026-11-28).
            if (revealing) revealSpendingAddress(chosen.first, owner = walletAddress, shown = false)
            onResult(chosen.second)
        } }
    }

    /** Receive > Kaspa's address (iOS 4ae506da `freshQuantumReceiveSlot`): a fresh quantum-resistant slot, the one
     *  handed out last time while unused; nothing written. Null when none could be worked out or checked. */
    suspend fun freshQuantumReceiveSlot(): com.kachat.app.services.QuantumReceiveSlot? = withContext(Dispatchers.IO) {
        try {
            walletManager.freshQuantumReceiveSlot(
                isUsed = { walletService.spendingAddressUsedState(it) },
                cachedUsed = { walletService.cachedSpendingAddressUsedState(it) },
            )
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** The Receive > Kaspa address shown, handed out (iOS 4ae506da `handOutQuantumReceive`); Manage Addresses is read
     *  again when it was. */
    suspend fun handOutQuantumReceive(slot: com.kachat.app.services.QuantumReceiveSlot): com.kachat.app.services.QuantumHandOut {
        val result = withContext(Dispatchers.IO) {
            try {
                walletManager.handOutQuantumReceive(
                    slot,
                    cachedUsed = { walletService.cachedSpendingAddressUsedState(it) },
                    isUsedFresh = { walletService.spendingAddressUsedState(it, skipSessionCache = true) },
                    isUsed = { walletService.spendingAddressUsedState(it) },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.kachat.app.services.QuantumHandOut.NotNow
            }
        }
        if (result is com.kachat.app.services.QuantumHandOut.HandedOut) loadManageAddresses()
        return result
    }

    /** Serializes [resolveFreshReceiveAddress] (iOS 7d3fc478 `receiveResolve`). */
    private val receiveResolveLock = kotlinx.coroutines.sync.Mutex()

    /**
     * iOS parity (lowestUnusedSpendingAddress): Generate recycles the LOWEST truly-unused
     * index — skipping the primary and anything holding a balance or with on-chain history —
     * unhiding it so it shows on the main list. Falls back to deriving maxIndex+1 when every existing index is
     * spoken for. [onResult] receives the index that is now ready, or null when the live check
     * failed and Generate refused (never derive or recycle blind — a wrongly re-offered index
     * could already be funded).
     *
     * [quantum]: Manage Addresses' Generate makes quantum-safe (KIP-22) slots from now on (iOS
     * ManageAddressesView.generateNew): recycling considers only hidden unused QUANTUM rows, and
     * the fresh path extends the quantum chain - the legacy chain is never grown again from
     * there. Swap's picker keeps the legacy chain, as iOS SwapView's generateNextSpendingAddress.
     */
    fun generateNewSpendingAddress(quantum: Boolean = true, onResult: (Int?) -> Unit = {}) {
        viewModelScope.launch {
            val walletAddress = try { walletManager.getAddress() } catch (e: Exception) { null }
            if (walletAddress == null) {
                onResult(null)
                return@launch
            }
            // LIVE list only, never the cached rows in _manageAddressesRaw: the instant-paint
            // snapshot carries stale balance/used/isCurrent flags (the primary rotates after
            // every send), which is exactly how a used, funded, or even the primary index could
            // be re-offered as "fresh".
            val primaryIndex = walletManager.getActiveAccount()?.spendingAddressIndex
            val entries = try { warmSpendingAddressCache(); walletService.getSpendingAddressList() } catch (e: Exception) { emptyList() }
            // A real wallet always lists at least index 0, so an empty live list means the check
            // FAILED (offline, unreachable or throttled API), never a wallet with no addresses.
            // Refuse instead of deriving from nothing.
            if (entries.isEmpty()) {
                onResult(null)
                return@launch
            }
            // Generate is a SEQUENCE: each press must land a NEW row on the list, forever. So a
            // recycle pick is the lowest truly-unused index that is still HIDDEN — un-hiding it
            // adds a row the user can see. A visible unused row is already on screen; re-picking
            // it made press two a silent no-op (the stall this replaces). Only rows whose balance
            // and used-ness were both live-confirmed this load are recyclable; unconfirmed rows
            // are skipped rather than trusted. A slot a send still in flight picked for its change
            // is taken, never recycled (Android's own guarantee; iOS tracks no in-flight picks).
            // A receive address still waiting for its first payment (hidden until paid, iOS
            // 09c9e601) was already handed out: never recycled as "ready" (release audit
            // 2026-11-29 M1; iOS needs the same in ManageAddressesView.generateNew).
            // A regular address may hold only kUSDT, which its own balance doesn't show: none is recycled until kUSDT is
            // known, and never one that may hold it (iOS 7d3fc478, audit 2026-12-08-5 L34). Slots handed out on either
            // chain are taken (iOS 7d3fc478 `isFreshIndexTaken`).
            val tokens = tokenWallet.get()
            val kusdtKnown = quantum || tokens.holdingsKnown
            val mayHoldKusdt = if (quantum) emptySet() else withContext(Dispatchers.Default) {
                runCatching { tokens.possibleHoldingIndices() }.getOrDefault(emptySet())
            }
            // Address #1 of an account made here, never seen, is the first one added, even while only Receive's warm-up
            // has it set aside (iOS 5.6 `isUnseenFirst`, `isTakenForAdding`)
            val unseenFirst = !quantum && walletManager.isUnseenFirst(0, walletAddress)
            val pick = generateRecyclePick(
                entries, quantum, primaryIndex,
                inFlight = walletManager.inFlightQuantumChange(),
                taken = entries.filter { walletManager.isTakenForAdding(it.index, walletAddress) }.map { it.index }.toSet() + mayHoldKusdt,
                unseenFirst = unseenFirst,
                mayRecycle = kusdtKnown,
            )?.takeUnless { walletManager.isTakenForAdding(it.index, walletAddress) }
            val readyIndex = if (pick != null) {
                // Receive's warm-up starts over without it (iOS 5.6 `takeForAdding`)
                walletManager.takeForAdding(pick.index, walletAddress)
                walletService.setSpendingAddressHidden(pick.index, false)
                // given out: never handed out as fresh again, even once hidden (iOS 7d3fc478, audit 2026-12-08-3 M14)
                if (!quantum) walletManager.noteIndexHandedOut(pick.index, walletAddress)
                pick.index
            } else if (quantum) {
                // A brand-new quantum slot, un-hidden: always extends the chain (iOS
                // generateNextQuantumAddress) - never revealed, funded, or offered, and checked
                // on chain first (iOS 2343e84, IOS-101): a slot already used is skipped. Probed
                // and revealed on the account this press started for (IOS-109 / AND-056).
                walletService.generateNextQuantumAddress(owner = walletAddress)
            } else {
                // Every listed index is spoken for (or unconfirmed): extend the chain. A brand-new
                // index past the all-time max has never been revealed, funded, or offered, so it
                // is always safe to hand out — and this branch only runs off a LOADED live list.
                // Past every slot handed out elsewhere too (iOS e0ecf6ec `generateFreshRegularAddress`), held while it's
                // checked on chain and recorded as given out (iOS 7d3fc478, audit 2026-12-08-2 L16, 2026-12-08-3 M14).
                val newIndex = walletManager.generateFreshRegularAddress { walletService.spendingAddressUsedState(it) } ?: run {
                    onResult(null)
                    return@launch
                }
                // iOS parity (lowestUnusedSpendingAddress's tail): explicitly clear any hidden
                // flag on the new slot so it can never arrive pre-hidden. Instant, no network.
                walletManager.setSpendingAddressHidden(walletAddress, newIndex, false)
                newIndex
            }
            // iOS parity (ManageAddressesView.generateNew awaits its reload before toasting): the
            // ready row must be ON SCREEN when the toast names it. We just fetched the live list,
            // so commit it now with the ready row unhidden — recycled picks flip visible in place,
            // a newly derived index is appended as a fresh row (its address derives locally) — and
            // let the background reload only reconcile flags afterwards.
            // the account the press started for only (release audit 2026-11-29 S1)
            if (activeAccountKey() != walletAddress.lowercase()) {
                onResult(null)
                return@launch
            }
            manageAddressesLoadGeneration++
            manageAddressesOwner = walletAddress.lowercase()
            val fresh = entries.map { if (it.index == readyIndex) it.copy(hidden = false) else it }
            _manageAddressesRaw.value = if (fresh.any { it.index == readyIndex }) fresh else {
                fresh + com.kachat.app.services.WalletService.SpendingAddressEntry(
                    index = readyIndex,
                    address = spendingAddressAt(readyIndex) ?: "",
                    balanceSompi = 0L,
                    everUsed = false,
                    isCurrent = false,
                    hidden = false,
                    label = null,
                    // Past the all-time max index, so provably never revealed or funded
                    // — unused by construction, no network needed. Marking it
                    // live-confirmed lets the row show "Unused" (not the neutral unverified
                    // state) and hide instantly; the reload below still reconciles.
                    liveChecked = true
                )
            }
            loadManageAddresses()
            onResult(readyIndex)
        }
    }

    /** The listed regular slots handed out elsewhere (iOS e0ecf6ec `isFreshRegularIndexTaken`):
     *  never recycled as fresh. */
    private fun takenRegularIndices(entries: List<WalletService.SpendingAddressEntry>, owner: String): Set<Int> =
        entries.filter { !it.isQuantum && walletManager.isFreshRegularIndexTaken(it.index, owner) }.map { it.index }.toSet()

    /** The listed slots handed out elsewhere, on either chain (iOS 7d3fc478 `isFreshIndexTaken`: a request's quantum
     *  address waiting for its payment, the retired Receive pointer): never recycled by Generate. */
    private fun takenFreshIndices(entries: List<WalletService.SpendingAddressEntry>, owner: String): Set<Int> =
        entries.filter { walletManager.isFreshIndexTaken(it.index, owner) }.map { it.index }.toSet()

    /** [resolveOwnSpendingAddress]'s answer for one of this wallet's spending addresses. */
    sealed interface OwnSpendingAddress {
        data class Found(val entry: WalletService.SpendingAddressEntry) : OwnSpendingAddress

        /** Its balance couldn't be read: shown as 0 it said the address was empty and turned its
         *  Send off (iOS `Resolved.balanceUnavailable`), so the sheet offers Try Again instead. */
        data object BalanceUnavailable : OwnSpendingAddress
    }

    /**
     * Which revealed spending-chain slot [address] is, as its row with a live balance - for the
     * History sheet a tapped "Received" notification opens (iOS 13046ad,
     * `OwnAddressHistorySheet.resolve`). Null when it isn't one of this wallet's spending
     * addresses. Its balance is read fresh so the header shows the Kaspa that just arrived, not a
     * snapshot's; a failed read is [OwnSpendingAddress.BalanceUnavailable], never 0. The list is
     * reloaded for the row's name; if that load fails the row still opens, from the snapshot or
     * bare.
     */
    suspend fun resolveOwnSpendingAddress(address: String): OwnSpendingAddress? {
        // Both chains (iOS OwnAddressHistorySheet.resolve): the legacy range and the quantum one.
        val account = walletManager.getActiveAccount() ?: return null
        val base = WalletManager.QUANTUM_INDEX_BASE
        val indices = (0..maxOf(0, WalletManager.legacyMaxSpendingIndex(account))) +
            (base until base + WalletManager.maxQuantumIndex(account) + 1)
        val all = withContext(Dispatchers.IO) { walletManager.deriveSpendingAddresses(indices) }
        val (index, ownAddress) = all.entries.firstOrNull { it.value.equals(address, ignoreCase = true) }
            ?.let { it.key to it.value } ?: return null
        // A failed read says nothing about the balance: left unknown, never shown as 0.
        val balance = addressBalanceSompi(ownAddress) ?: return OwnSpendingAddress.BalanceUnavailable
        loadManageAddressesAndAwait()
        val isCurrent = walletManager.primarySpendingIndexFlow.value == index
        return OwnSpendingAddress.Found(
            _manageAddressesRaw.value.firstOrNull { it.index == index }?.copy(isCurrent = isCurrent, balanceSompi = balance)
                ?: WalletService.SpendingAddressEntry(
                    index = index,
                    address = ownAddress,
                    balanceSompi = balance,
                    everUsed = true,
                    isCurrent = isCurrent,
                    liveChecked = false,
                )
        )
    }

    /**
     * Request Payment's Fresh Address (iOS `reserveFreshSpendingAddresses(count: 1)`, 86dfd2d /
     * 6dee531): a quantum-safe (KIP-22) address never revealed, used or handed out, reserved now -
     * the quantum bound moves past it in the same step ([WalletManager.allocateFreshQuantumIndices],
     * shared with payment change), so no later request or change output can ever get the same
     * one. Null when it can't be derived. The address-activity poll watches every revealed
     * address, so its payment shows the moment it lands. The slot is checked on chain first: one
     * that already has history is skipped (iOS da2c8e2 `verifiedFreshQuantumIndex`, IOS-101 /
     * AND-049). Probe, address and the raised bound all belong to the account active when this
     * starts; nothing is reserved if it was removed meanwhile (iOS fb2323e, IOS-109 / AND-056
     * follow-up).
     */
    suspend fun reserveFreshSpendingAddress(): String? = withContext(Dispatchers.IO) {
        try {
            val account = walletManager.spendingSweepAccount() ?: return@withContext null
            // A send's change may take the probed slot while the probe awaits (iOS 5d9bb760,
            // audit 2026-12-01 L2): the reservation then lands past it, and that slot is checked
            // too; one with history is passed (it's behind the chain's end now) for the next.
            var reserved: String? = null
            for (attempt in 0 until WalletManager.MAX_USED_FRESH_QUANTUM_SKIPS) {
                // a slot that couldn't be checked is never handed out (iOS 1c54aa68, audit 2026-12-10-4 L5)
                val probed = walletManager.verifyFreshQuantumIndexForRequest(account) { walletService.spendingAddressUsedState(it) }
                    ?: break
                val slot = walletManager.allocateFreshQuantumIndices(1, account).firstOrNull() ?: break
                if (slot.first == probed) { reserved = slot.second; break }
                val used = walletService.spendingAddressUsedState(slot.second) ?: break
                if (!used) { reserved = slot.second; break }
            }
            reserved
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** The address [reserveFreshSpendingAddress] would hand out next, derived but NOT reserved
     *  (iOS 3f5f79c) - see [WalletManager.nextFreshSpendingAddress]. Checked on chain first (iOS
     *  2343e84 `verifiedFreshQuantumIndex`, IOS-101), so the preview never shows a slot already
     *  used: a used one is skipped (the chain's end raised past it), as the reservation does.
     *  Slot and address from the same account, the one active when this starts (iOS fb2323e
     *  `verifiedFreshQuantumSlot()?.address`, IOS-109 / AND-056 follow-up). */
    suspend fun nextFreshSpendingAddress(): String? = withContext(Dispatchers.IO) {
        val account = walletManager.spendingSweepAccount() ?: return@withContext null
        // a slot whose check couldn't be read is never shown for a request (iOS 1c54aa68 `unknownIsTaken`, audit
        // 2026-12-10-4 L5)
        try {
            walletManager.verifyFreshQuantumIndexForRequest(account) { walletService.spendingAddressUsedState(it) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return@withContext null
        walletManager.nextFreshSpendingAddress(account)
    }

    /** See [WalletService.cachedSpendingAddressUsedState]. */
    fun cachedSpendingAddressUsedState(address: String): Boolean? = walletService.cachedSpendingAddressUsedState(address)

    /** This phone's spend mark for a quantum address (iOS `isQuantumAddressSpentLocally`): a
     *  quantum address that spent has its key on chain. */
    fun isQuantumAddressSpentLocally(address: String): Boolean = walletManager.isQuantumAddressSpentLocally(address)

    /** See [WalletService.spendingAddressUsedState]. */
    suspend fun spendingAddressUsedState(address: String): Boolean? = walletService.spendingAddressUsedState(address)

    /** Address at [index] on the spending chain, derived on demand — Address Visibility pager
     *  rows beyond the revealed bound. */
    fun spendingAddressAt(index: Int): String? =
        try { walletManager.deriveSpendingAddress(index) } catch (e: Exception) { null }

    /** Addresses for a whole range, paying the BIP-39 seed derivation once rather than once per
     *  index - see [WalletManager.deriveSpendingAddresses]. Call it off the main thread. */
    fun spendingAddressesAt(indices: Iterable<Int>): Map<Int, String> =
        try { walletManager.deriveSpendingAddresses(indices) } catch (e: Exception) { emptyMap() }

    /**
     * iOS parity (WalletManager.revealSpendingAddress): raises the revealed bound to [index],
     * keeping the intermediate indices hidden so revealing a far-out address doesn't flood the
     * main Manage Addresses list - on its own chain (the quantum chain has its own bound).
     *
     * [owner]: the account a caller started on before an await (iOS ca09dd0 `owner`, IOS-109 /
     * AND-056) - its list gets the address even if another account is active by now, and the
     * active account's Manage Addresses is then left alone; nothing is written once [owner] has
     * been removed. Null = the active account.
     *
     * [shown] false: a receive address handed out, revealed (so it's watched) but hidden until it's
     * paid - only a slot this call newly reveals, or one hidden already (iOS 09c9e601 `shown:`).
     */
    fun revealSpendingAddress(index: Int, owner: String? = null, shown: Boolean = true) {
        val active = walletManager.getActiveAccount()?.address
        val target = owner ?: active ?: return
        if (!walletManager.revealSpendingAddress(target, index, shown)) return
        if (target == active) loadManageAddresses()
    }

    /** Used-check for Address Visibility rows derived beyond the loaded list. */
    suspend fun hasSpendingAddressBeenUsed(address: String): Boolean =
        walletService.hasSpendingAddressBeenUsed(address)

    /**
     * Sends KAS out of one specific spending-chain address (not necessarily the currently
     * active one) to [toAddress] — unlike [WalletService.sendKaspa]/`onSendClicked` (identity)
     * or a chat payment from a spending address (KaspaWalletEngine.sendSpendingPayment), this targets a single address by
     * [index]. Its progress and outcome are [sends]' under [sendId], the send screen's own.
     *
     * For a NON-primary legacy index the change stays on the same address: that is a scoped,
     * explicit single-address operation, and the row's own balance is what the user is managing.
     * The primary is different. A send from it puts its change on a fresh index and rotates the
     * primary to that index - exactly what a chat payment does - so the address you spend from
     * and hand out next has never been used before. This path used to leave the primary sitting
     * on the address it had just spent from. The old primary keeps whatever it still holds,
     * listed in Manage Addresses like any other revealed slot. A quantum-safe (KIP-22) source
     * always rotates the same way: the spend reveals its key, and change back to it would park
     * funds on a revealed address. The fresh change slot is quantum either way.
     */
    fun withdrawFromSpendingAddress(
        sendId: String,
        index: Int,
        toAddress: String,
        amountSompi: Long,
        feeRateOverride: Long? = null,
        manualUtxos: List<UtxoEntry>? = null,
        /** Fast / Priority / custom fee as a flat extra over the base fee, paid exactly - see
         *  [com.kachat.app.util.SendFeeModel]. */
        extraFeeSompi: Long = 0L,
        /** The fee the Review showed: a send rebuilt at the swipe that would pay more (its coins
         *  changed since the Review) fails with [com.kachat.app.services.SendFeeChangedException]
         *  and sends nothing (iOS d23e6f7a `expectedFeeSompi`). */
        expectedFeeSompi: Long? = null,
        /** The address the screen shows for [index]. The send is acted on by index, so it refuses
         *  when that index is now another address (an account switched under the screen; iOS
         *  5d9bb760 `expectedAddress`, audit 2026-11-28 L7, 2026-12-01 L1). Null skips the check. */
        expectedAddress: String? = null,
    ) {
        sends.start(sendId)
        // Off the main thread: the key derivation and signing would freeze the screen.
        viewModelScope.launch(Dispatchers.Default) {
            // The account the source is derived from: the fresh change slot is probed and picked
            // there too (iOS fb2323e, IOS-109 / AND-056 follow-up).
            val owner = walletManager.getActiveAccount()?.address
            // A key that can't be derived ends the send as failed; thrown into viewModelScope it
            // would crash the app and leave the send in flight.
            val fromAddress = try {
                walletManager.deriveSpendingAddress(index)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                sends.finish(sendId, Result.failure(e))
                return@launch
            }
            if (expectedAddress != null && !expectedAddress.equals(fromAddress, ignoreCase = true)) {
                sends.finish(sendId, Result.failure(IllegalStateException(appContext.getString(R.string.swap09c_not_this_account))))
                return@launch
            }
            // Fresh change index for the primary (and a quantum source, its key being revealed by
            // the spend): past the all-time max, so it has never been revealed, funded or offered
            // (the rule KaspaWalletEngine.sendSpendingPayment uses). Decided up front and applied only after the node accepts the transaction,
            // so a failed send moves nothing. If the fresh address cannot be derived, change
            // stays put and the primary stays put with it - rotating onto an address the change
            // did not reach would strand the funds behind a pointer. A self-send (the Compound
            // action) moves nothing out of the address, so it neither splits its consolidation
            // onto a fresh address nor rotates.
            val isSelfSend = toAddress.equals(fromAddress, ignoreCase = true)
            val activeIndex = walletManager.getActiveAccount()?.spendingAddressIndex
            val isQuantumSource = WalletManager.isQuantumIndex(index)
            // A quantum-safe source spends with its redeem script pushed after the signature.
            val redeemScript = if (isQuantumSource) {
                try { walletManager.quantumRedeemScript(index) } catch (e: Exception) { null }
            } else null
            if (isQuantumSource && redeemScript == null) {
                sends.finish(sendId, Result.failure(IllegalStateException(appContext.getString(R.string.could_not_derive_the_quantum_addresss_key))))
                return@launch
            }
            // A legacy self-send (Compound) still consolidates into the address itself; a quantum
            // one moves to a fresh quantum slot: the spend puts its key on chain (iOS 5d9bb760,
            // audit 2026-12-01 M2, as Cold Storage's compound). Same script length, so the
            // Review's fee holds.
            // Picked, not revealed: held as in flight so nothing else gets the same slot, and
            // given back if the send fails ([WalletManager.pickFreshQuantumChange]). Checked on
            // chain first: a slot that already has history is skipped (iOS da2c8e2
            // `verifiedFreshQuantumIndex`, IOS-101 / AND-049). Slot and address from the source's
            // account, whichever is active once the probe returns (iOS fb2323e
            // `verifiedFreshQuantumSlot`, IOS-109 / AND-056 follow-up).
            // A quantum source always takes one; a legacy primary only when the send empties it
            // (owner, 2026-12-01, iOS 46bde0ad: Manage Addresses only grows when you add an
            // address), decided once the coins are known ([emptiedPick] below); otherwise the
            // change stays on the address, and so does the primary.
            val fresh = if (owner != null && isQuantumSource) {
                // a slot that can't be derived is no slot: handled just below, never a crash
                try {
                    walletManager.verifiedFreshQuantumChange(owner = owner) { walletService.spendingAddressUsedState(it) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            } else null
            // Never change back onto the key this spend reveals: a quantum source whose fresh
            // slot can't be derived stops here (iOS da2c8e2, IOS-104 / AND-052). A legacy source
            // keeps its fallback - change and primary stay put.
            if (fresh == null && isQuantumSource) {
                sends.finish(sendId, Result.failure(IllegalStateException(appContext.getString(com.kachat.app.R.string.quantum_next_address_failed))))
                return@launch
            }
            // The key below is derived from the account active now; the source and its change
            // slot were taken before the probe's await. A switch meanwhile would mix the two:
            // refused, nothing sent (iOS 5d9bb760, audit 2026-12-01 L1).
            val stillSameAccount = walletManager.getActiveAccount()?.address == owner
            val stillSameAddress = stillSameAccount && try {
                walletManager.deriveSpendingAddress(index).equals(fromAddress, ignoreCase = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                fresh?.let { walletManager.finishQuantumChangePick(it, reveal = false) }
                throw e
            } catch (e: Exception) {
                false
            }
            if (!stillSameAccount || !stillSameAddress) {
                fresh?.let { walletManager.finishQuantumChangePick(it, reveal = false) }
                sends.finish(sendId, Result.failure(IllegalStateException(appContext.getString(
                    if (!stillSameAccount) R.string.not_sent_you_switched_accounts else R.string.swap09c_not_this_account
                ))))
                return@launch
            }
            // a quantum Compound's coins go to the fresh slot, never back onto the revealed key
            val target = if (isSelfSend && isQuantumSource && fresh != null) fresh.address else toAddress
            // A send with no change (Max) leaves the fresh slot unrevealed and the primary where
            // it is: no empty quantum address appears (iOS 9e6d97bf). Set once the transaction is built.
            var noChangeOnFresh = false
            // A legacy primary's fresh slot, claimed only once the send turned out to empty it
            // (iOS 46bde0ad); and whether it did, with the coins it spent.
            var emptiedPick: WalletManager.QuantumChangePick? = null
            var sourceEmptied = false
            var spentOutpoints: Set<String> = emptySet()
            val result = try {
                walletEngine.sendKaspa(
                    toAddress = target,
                    amountSompi = amountSompi,
                    fromAddress = fromAddress,
                    signingPrivateKey = walletManager.getSpendingPrivateKeyBytes(index),
                    changeAddress = fresh?.address ?: fromAddress,
                    feeRateOverride = feeRateOverride,
                    // A quantum source spends every coin, up to the cap, whatever coin control
                    // picked (iOS 5d9bb760, audit 2026-12-01 M2); the Review priced that set.
                    manualUtxos = manualUtxos.takeUnless { isQuantumSource },
                    extraFeeSompi = extraFeeSompi,
                    senderRedeemScript = redeemScript,
                    expectedFeeSompi = expectedFeeSompi,
                    onBuilt = { tx ->
                        val changeSlot = fresh ?: emptiedPick
                        noChangeOnFresh = changeSlot != null && !tx.pays(changeSlot.address)
                        spentOutpoints = tx.inputs.map { "${it.previousOutpoint.transactionId}:${it.previousOutpoint.index}" }.toSet()
                    },
                    spendEveryCoin = isQuantumSource,
                    // a self-send (Compound) moves nothing out, so its coins don't steer the next
                    // pick (iOS 46bde0ad, audit 2026-12-01-2 L3)
                    marksUnknownOutcome = !isSelfSend,
                    // The claim comes after the coin reads: for [owner], the account whose key
                    // signs, refused (nothing sent) when another is active by now (iOS 46bde0ad
                    // `claimFreshChangeSlot(owner:)`, audit 2026-12-01-3 S1).
                    freshChangeIfEmptied = if (isSelfSend || isQuantumSource || index != activeIndex || owner == null) null else suspend {
                        if (walletManager.getActiveAccount()?.address != owner) {
                            throw IllegalStateException(appContext.getString(R.string.not_sent_you_switched_accounts))
                        }
                        walletManager.verifiedFreshQuantumChange(owner = owner) { walletService.spendingAddressUsedState(it) }
                            ?.also { emptiedPick = it }?.address
                    },
                    onSourceEmptied = { emptied, _ -> sourceEmptied = emptied },
                    // watched until it's in a block (iOS 47463893 `sendFromSpendingAddress` -> `SlowSends.watch`)
                    slowSend = owner?.let { com.kachat.app.services.SlowSendWatch(owner = it, sourceIndex = index) },
                )
            } catch (e: Throwable) {
                // Outcome unknown: watched but hidden until it holds Kaspa, nothing replaced on an
                // outcome nobody knows (iOS 46bde0ad `shown: false`).
                (fresh ?: emptiedPick)?.let {
                    if (!noChangeOnFresh) walletManager.revealSpendingAddress(it.walletAddress, it.index, shown = false)
                    walletManager.finishQuantumChangePick(it, reveal = false)
                }
                if (e is kotlinx.coroutines.CancellationException) {
                    // Cancelled mid-submit: it may have gone, as an unknown outcome - the source's
                    // key may be on chain, and the send reads Not confirmed, not failed (audit
                    // 2026-11-25 P3). Non-suspending writes only, then the cancellation goes on.
                    if (isQuantumSource) walletManager.markQuantumAddressSpent(fromAddress, owner = owner)
                    sends.finish(sendId, Result.failure(com.kachat.app.services.SendOutcomeUnknownException("", e)))
                    throw e
                }
                if (e !is Exception) throw e
                // e.g. the source's key couldn't be derived: the send failed, said on its screen
                // rather than thrown into viewModelScope, which would crash the app and leave it
                // in flight.
                sends.finish(sendId, Result.failure(e))
                return@launch
            }
            // Every write below goes to the account this send started on ([owner], the pick's
            // own), even if another is active by now; nothing once it was removed (iOS ca09dd0,
            // IOS-109 / AND-056).
            // An unknown outcome counts as sent here: the change may be on that slot, and the key on chain.
            val mayHaveGone = result.isSuccess || result.exceptionOrNull() is com.kachat.app.services.SendOutcomeUnknownException
            if (mayHaveGone && isQuantumSource) {
                // the spend put this address's key on chain for good (self-sends included)
                walletManager.markQuantumAddressSpent(fromAddress, owner = owner)
            }
            val changeSlot = fresh ?: emptiedPick
            if (changeSlot != null) {
                if (result.isSuccess && !noChangeOnFresh) {
                    // The primary follows its change onto the fresh address (Manage Addresses
                    // reloads below and moves its star); an emptied source is replaced by it,
                    // named after it and hidden as waiting (iOS 46bde0ad `settleSpendingChange`).
                    // Settled before the in-flight hold goes.
                    try {
                        changeSettler.settle(
                            sourceIndex = index, changeIndex = changeSlot.index, sourceEmptied = sourceEmptied,
                            owner = changeSlot.walletAddress, primaryFollows = index == activeIndex,
                            sourceAddress = fromAddress, spentOutpoints = spentOutpoints,
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        walletManager.finishQuantumChangePick(changeSlot, reveal = true)
                        throw e
                    } catch (e: Exception) {
                        walletManager.revealSpendingAddress(changeSlot.walletAddress, changeSlot.index)
                    }
                    walletManager.finishQuantumChangePick(changeSlot, reveal = false)
                } else {
                    // an unknown outcome: watched but hidden until it holds Kaspa (iOS 46bde0ad)
                    if (mayHaveGone && !noChangeOnFresh) {
                        walletManager.revealSpendingAddress(changeSlot.walletAddress, changeSlot.index, shown = false)
                    }
                    walletManager.finishQuantumChangePick(changeSlot, reveal = false)
                }
                // Tips From follows the change in [SpendingChangeSettler.settle] (iOS 46bde0ad
                // `followChange`, audit 2026-12-01-2 M4), only for an accepted send.
            }
            sends.finish(sendId, result)
            // Another account's primary moves without touching what is on screen now (iOS
            // ca09dd0: no notification for another account).
            if (result.isSuccess && walletManager.getActiveAccount()?.address == owner) {
                refreshSpendingAddress()
                loadManageAddresses()
            }
        }
    }

    // MARK: - Multi Send (iOS 01fb2214, owner 2026-12-15): several of your own addresses to one place, in one transaction

    /**
     * Send Kaspa's Your Other Addresses > Fresh Address (iOS 47463893 `freshSelfSendAddress`, owner 2026-12-17): a
     * quantum-protected address reserved for a send to yourself, off Manage Addresses until the Kaspa lands. The one
     * reserved last is given again until a send uses it, so picking it and leaving uses nothing up. Null when none could be
     * checked on chain.
     */
    suspend fun freshSelfSendAddress(): String? {
        val owner = walletManager.getActiveAccount()?.address ?: return null
        val prefs = appContext.getSharedPreferences(SELF_SEND_PREFS, android.content.Context.MODE_PRIVATE)
        val key = owner.lowercase()
        prefs.getString(key, null)?.let { saved -> if (walletService.cachedSpendingAddressUsedState(saved) != true) return saved }
        val fresh = reserveFreshSpendingAddress() ?: return null
        if (walletManager.getActiveAccount()?.address != owner) return null
        prefs.edit().putString(key, fresh).apply()
        return fresh
    }

    /** A send is going to [address]: when it's the reserved fresh one, the next one is another (iOS `usedSelfSendAddress`). */
    fun usedSelfSendAddress(address: String) {
        val owner = walletManager.getActiveAccount()?.address ?: return
        val prefs = appContext.getSharedPreferences(SELF_SEND_PREFS, android.content.Context.MODE_PRIVATE)
        if (prefs.getString(owner.lowercase(), null).equals(address.trim(), ignoreCase = true)) prefs.edit().remove(owner.lowercase()).apply()
    }

    /** Max of a Multi Send at a speed (iOS `setMaxAmount`'s multi branch): the extra derived from Max's own base. */
    suspend fun maxMultiSend(
        picks: List<com.kachat.app.ui.screens.SendSource>,
        toAddress: String,
        feeMultiplier: Long,
        customExtraFeeSompi: Long?,
    ): MaxSendable {
        var plan = planMultiSend(picks, toAddress, null, customExtraFeeSompi ?: 0L)
        if (customExtraFeeSompi == null && feeMultiplier > 1L) {
            val base = planMultiSend(picks, toAddress, plan.amount).estimate
            val extra = com.kachat.app.util.SendFeeModel.extraFee(base.networkFeeSompi, feeMultiplier, null)
            plan = planMultiSend(picks, toAddress, null, extra)
        }
        return MaxSendable(plan.amount, plan.isCapped)
    }

    /** [picks] as the engine names them: the Chatting Address, or a spending address with its index. */
    private fun multiPicks(picks: List<com.kachat.app.ui.screens.SendSource>): List<KaspaWalletEngine.MultiSendPick> {
        val chatting = address.value
        return picks.map { pick ->
            when (pick) {
                com.kachat.app.ui.screens.SendSource.Chatting -> KaspaWalletEngine.MultiSendPick(chatting ?: throw IllegalStateException("No account"), null)
                is com.kachat.app.ui.screens.SendSource.Spending -> KaspaWalletEngine.MultiSendPick(pick.address, pick.index)
            }
        }
    }

    /** The planner's refusal in K's words. */
    private fun multiSendError(e: com.kachat.app.util.MultiSendRefusedException): Exception = IllegalStateException(
        when (e.refusal) {
            com.kachat.app.util.MultiSendPlanner.Refusal.NO_COINS -> appContext.getString(R.string.rel_wallet_err_no_spendable_available)
            com.kachat.app.util.MultiSendPlanner.Refusal.BALANCE_TOO_LOW -> appContext.getString(R.string.balance_too_low_to_cover_fee)
            com.kachat.app.util.MultiSendPlanner.Refusal.STORAGE_MASS -> e.message ?: ""
            com.kachat.app.util.MultiSendPlanner.Refusal.TOO_MANY_COINS -> appContext.getString(R.string.w56_one_tx_carries, e.limit)
            com.kachat.app.util.MultiSendPlanner.Refusal.NOT_ENOUGH_FOR_FEE -> appContext.getString(R.string.w56_picked_not_enough_fee)
            com.kachat.app.util.MultiSendPlanner.Refusal.MORE_THAN_HELD -> appContext.getString(R.string.w56_more_than_picked_hold)
        },
        e,
    )

    /** What a Multi Send can spend now, all the picked addresses together (iOS `multiSendBalance`). Null when no node
     *  answered. */
    suspend fun multiSendBalance(picks: List<com.kachat.app.ui.screens.SendSource>): Long? = withContext(Dispatchers.Default) {
        try {
            walletEngine.multiSendSources(multiPicks(picks)).sources
                .flatMap { it.coins }.fold(0L) { acc, c -> com.kachat.app.util.UtxoMath.addingSaturated(acc, c.utxoEntry.amount) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** The plan for the Review (iOS `planMultiSend`). [amountSompi] null is Max. Throws why it can't go, in K's words. */
    suspend fun planMultiSend(
        picks: List<com.kachat.app.ui.screens.SendSource>,
        toAddress: String,
        amountSompi: Long?,
        extraFeeSompi: Long = 0L,
    ): com.kachat.app.util.MultiSendPlan = withContext(Dispatchers.Default) {
        val read = walletEngine.multiSendSources(multiPicks(picks))
        try {
            com.kachat.app.util.MultiSendPlanner.plan(
                read.sources, amountSompi, KaspaAddress.getScriptPublicKey(toAddress.trim()).length / 2, extraFeeSompi,
                leadingOutpoint = com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.leading(read.sources.flatMap { it.coins }),
            )
        } catch (e: com.kachat.app.util.MultiSendRefusedException) {
            throw multiSendError(e)
        }
    }

    /**
     * Sends a Multi Send (iOS `ChatService.sendMulti`): the same rules as a send from one spending address - queued,
     * refused after an account switch, never change back onto a quantum-protected address this send reveals, and that
     * address replaced by the one its change went to. [expectedFrom]: the addresses the Review listed.
     */
    fun sendMulti(
        sendId: String,
        picks: List<com.kachat.app.ui.screens.SendSource>,
        toAddress: String,
        amountSompi: Long,
        extraFeeSompi: Long,
        expectedFeeSompi: Long?,
        expectedFrom: Set<String>?,
    ) {
        sends.start(sendId)
        viewModelScope.launch(Dispatchers.Default) {
            val owner = walletManager.getActiveAccount()?.address
            if (owner == null || amountSompi <= 0L) {
                sends.finish(sendId, Result.failure(IllegalStateException(appContext.getString(R.string.not_sent_you_switched_accounts))))
                return@launch
            }
            val activeIndex = walletManager.getActiveAccount()?.spendingAddressIndex
            var fresh: WalletManager.QuantumChangePick? = null
            var revealed: List<KaspaWalletEngine.MultiSendPick> = emptyList()
            val enginePicks = try {
                multiPicks(picks)
            } catch (e: Exception) {
                sends.finish(sendId, Result.failure(e))
                return@launch
            }
            val result = try {
                Result.success(walletEngine.sendMulti(
                    picks = enginePicks,
                    toAddress = toAddress.trim(),
                    amountSompi = amountSompi,
                    extraFeeSompi = extraFeeSompi,
                    expectedFeeSompi = expectedFeeSompi,
                    expectedFrom = expectedFrom,
                    signers = {
                        // each address's key, taken together for this account; an index that's another address now is refused
                        enginePicks.associate { pick ->
                            val index = pick.spendingIndex
                            pick.address to if (index == null) {
                                com.kachat.app.util.MultiSendPlanner.Signer(walletManager.getPrivateKeyBytes(), null)
                            } else {
                                if (!walletManager.deriveSpendingAddress(index).equals(pick.address, ignoreCase = true)) {
                                    throw IllegalStateException(appContext.getString(R.string.swap09c_not_this_account))
                                }
                                val redeem = if (pick.isQuantum) {
                                    walletManager.quantumRedeemScript(index)
                                        ?: throw IllegalStateException(appContext.getString(R.string.could_not_derive_the_quantum_addresss_key))
                                } else null
                                com.kachat.app.util.MultiSendPlanner.Signer(walletManager.getSpendingPrivateKeyBytes(index), redeem)
                            }
                        }
                    },
                    claimFreshChange = {
                        walletManager.verifiedFreshQuantumChange(owner = owner) { walletService.spendingAddressUsedState(it) }
                            .also { fresh = it }
                    },
                    stillOwner = { walletManager.getActiveAccount()?.address == owner },
                    onBuilt = { plan, _ ->
                        val used = plan.coins.map { it.address }.toSet()
                        revealed = enginePicks.filter { it.isQuantum && it.address in used }
                    },
                    // watched until it's in a block (iOS `ChatService.sendMulti` -> `SlowSends.watch`)
                    slowSendOwner = owner,
                ))
            } catch (e: com.kachat.app.util.MultiSendRefusedException) {
                Result.failure(multiSendError(e))
            } catch (e: kotlinx.coroutines.CancellationException) {
                // cancelled mid-submit: it may have gone, its keys on chain and the change on the fresh slot
                revealed.forEach { walletManager.markQuantumAddressSpent(it.address, owner = owner) }
                fresh?.let { walletManager.finishQuantumChangePick(it, reveal = false) }
                sends.finish(sendId, Result.failure(com.kachat.app.services.SendOutcomeUnknownException("", e)))
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            val sent = result.getOrNull()
            val unknown = result.exceptionOrNull() is com.kachat.app.services.SendOutcomeUnknownException
            if (sent != null || unknown) {
                // it may have landed: the keys on chain
                revealed.forEach { walletManager.markQuantumAddressSpent(it.address, owner = owner) }
            }
            val pick = fresh
            if (pick != null) {
                val from = sent?.plan?.changeOwner?.let { changeOwner -> enginePicks.firstOrNull { it.address == changeOwner } }
                val fromIndex = from?.spendingIndex
                if (sent != null && fromIndex != null) {
                    // the address whose key went on chain is replaced by the one its change went to (iOS `settleSpendingChange`)
                    try {
                        changeSettler.settle(
                            sourceIndex = fromIndex, changeIndex = pick.index, sourceEmptied = sent.changeOwnerEmptied,
                            owner = pick.walletAddress, primaryFollows = fromIndex == activeIndex,
                            sourceAddress = from.address, spentOutpoints = sent.plan.estimate.spentOutpoints,
                        )
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        walletManager.finishQuantumChangePick(pick, reveal = true)
                        throw e
                    } catch (e: Exception) {
                        walletManager.revealSpendingAddress(pick.walletAddress, pick.index)
                    }
                    // the other quantum picks it emptied: the primary and Tips From go to the change's new address too, never stay on
                    // an empty address whose key is now on chain (iOS 75f61141, audit 2026-12-20)
                    for (other in revealed) {
                        val index = other.spendingIndex ?: continue
                        if (other.address == sent.plan.changeOwner) continue
                        if (index == activeIndex) walletManager.setSpendingAddressIndex(pick.walletAddress, pick.index)
                        com.kachat.app.services.KaPostsTipSourceFollow.followQuantumChange(appContext, pick.walletAddress, index, pick.index)
                    }
                } else if (sent != null || unknown) {
                    // watched but hidden until it holds Kaspa
                    walletManager.revealSpendingAddress(pick.walletAddress, pick.index, shown = sent != null)
                }
                walletManager.finishQuantumChangePick(pick, reveal = false)
            } else if (sent != null) {
                // no fresh slot: the change went back to a regular address (or there was none), so the primary and Tips
                // From go there, Tips From to the Chatting Address when that's where, or nothing came back (iOS 953af3a1,
                // audit 2026-12-21 L-Sends)
                val changeOwner = sent.plan.changeOwner
                val target = changeOwner?.let { owned -> enginePicks.firstOrNull { it.address == owned } }?.spendingIndex
                for (other in revealed) {
                    val index = other.spendingIndex ?: continue
                    if (index == activeIndex && target != null) walletManager.setSpendingAddressIndex(owner, target)
                    if (walletManager.getActiveAccount()?.address == owner) {
                        try {
                            settings.moveKaPostsTipSource(owner, index, target)
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("WalletViewModel", "Tips From couldn't follow the change: ${e.message}")
                        }
                    }
                }
            }
            sends.finish(sendId, result.map { it.txId })
            if (sent != null && walletManager.getActiveAccount()?.address == owner) {
                refreshBalance()
                refreshSpendingAddress()
                loadManageAddresses()
            }
        }
    }

    /**
     * Coin control's data source for a spending address - see `SpendingAddressSendFlow`. Never
     * [addressHistoryService]/[spendingAddressUtxos] - those return a display-only DTO
     * with no scriptPublicKey, which signing needs.
     *
     * Throws when the coins could not be fetched, so coin control can say so.
     */
    suspend fun fetchUtxosForCoinControl(address: String): List<UtxoEntry> = walletEngine.fetchUtxosOrThrow(address)

    /** The coins a send's estimate and Max price (iOS estimateWithdrawalFee /
     *  estimateSpendingAddressWithdrawalFee): the node's, reconciled, immature coinbase dropped -
     *  and from the chatting address ([sourceIndex] null) every coinbase coin and every coin not
     *  yet in a block, the filter its send builds with (`confirmedOnly`, iOS
     *  `withdrawalSpendableUtxos`), so the estimate and the send agree. Throws, in iOS's words,
     *  when there are none, and when the node could not be asked. */
    private suspend fun spendableForEstimate(address: String, sourceIndex: Int?, chatPayment: Boolean = false): List<UtxoEntry> {
        val fetched = walletEngine.fetchUtxosOrThrow(address)
        // A chat payment spends confirmed, non-coinbase coins from any From (audit A5,
        // KaspaWalletEngine.sendSpendingPayment), so it is priced on those.
        // A quantum source's chat payment spends its mature mining rewards too (iOS 46bde0ad
        // `quantumSendSet`, audit 2026-12-01-2 L2); [fetchUtxosOrThrow] drops unripe ones.
        val quantumPayment = chatPayment && sourceIndex != null && WalletManager.isQuantumIndex(sourceIndex)
        val spendable = if (sourceIndex == null || chatPayment) {
            fetched.filter { (quantumPayment || !it.utxoEntry.isCoinbase) && it.utxoEntry.blockDaaScore > 0 }
        } else {
            fetched
        }
        if (spendable.isEmpty()) {
            // all of it is on its way somewhere (a send's change not in a block yet, coins a send holds): that passes by
            // itself, so Max and the fee say so rather than doing nothing (iOS 0c5a227d `withdrawalSpendableUtxos`, 2026-12-17)
            val quantumSource = sourceIndex != null && WalletManager.isQuantumIndex(sourceIndex)
            if (!quantumSource && (fetched.any { it.utxoEntry.isPlainSpendable && !it.utxoEntry.isCoinbase } || walletEngine.listsCoinOnItsWay(address))) {
                throw IllegalStateException(appContext.getString(R.string.pc_room_no_spendable_funds_yet))
            }
            throw IllegalStateException(appContext.getString(R.string.no_spendable_utxos))
        }
        return spendable
    }

    /** Coin control for a Review's fee or Max: the picks still spendable, null for automatic;
     *  every pick gone throws the send's own error, never a fall back to automatic selection
     *  (iOS d23e6f7a `resolveReviewSelection`, [SendFeeModel.resolveReviewSelection]). */
    private fun resolveReviewSelection(manualUtxos: List<UtxoEntry>?, spendable: List<UtxoEntry>): List<UtxoEntry>? =
        SendFeeModel.resolveReviewSelection(
            manualUtxos, spendable, appContext.getString(R.string.selected_utxos_are_no_longer_available_please)
        )

    /**
     * What a send of [amountSompi] from [address] costs - see [SendFeeModel.estimate]. With no
     * [extraFeeSompi] it is the Normal base; with one, the shape the send builds at that speed (its
     * network fee holds the extra). Throws when it can't go
     * ([KaspaUtxoSelector.SendRefusedException]) or can't be worked out, and the Review shows why.
     */
    suspend fun estimateSendFee(
        address: String,
        /** [address]'s spending index; null for the chatting address. */
        sourceIndex: Int?,
        amountSompi: Long,
        manualUtxos: List<UtxoEntry>? = null,
        recipientScriptLen: Int = SendFeeModel.STANDARD_SCRIPT_LEN,
        extraFeeSompi: Long = 0L,
        /** Who the send goes to, when known: a send to [address] itself (Compound) keeps its
         *  change there. */
        toAddress: String? = null,
        /** A chat payment's sealed payload, when that is what this send goes out as. */
        payloadSize: Int = 0,
        /** It goes out as a chat payment (a `chat=1` request): priced as ChatPaymentSender sends
         *  it (audit A5) - the payload only from the chatting address, confirmed non-coinbase
         *  coins, and from a spending address its change on a fresh quantum-safe (P2SH) slot. */
        chatPayment: Boolean = false,
    ): SendFeeModel.SendFeeEstimate {
        val spendable = spendableForEstimate(address, sourceIndex, chatPayment)
        // A quantum source spends every coin it can, whatever coin control says (iOS 5d9bb760,
        // audit 2026-12-01 M2): priced on that set, and the coins it leaves (past the cap, or
        // unripe mining rewards: iOS 46bde0ad `quantumSendSet`, audit 2026-12-01-2 L2) are named
        // on the Review.
        val isQuantumSource = sourceIndex != null && WalletManager.isQuantumIndex(sourceIndex)
        val quantumCoins = if (isQuantumSource) KaspaUtxoSelector.quantumSourceCoins(spendable) else null
        val manual = quantumCoins ?: resolveReviewSelection(manualUtxos, spendable)
        // Change is priced at the script the send puts it on: a quantum source's goes to a fresh
        // quantum slot (the same script length as its own); a regular source keeps its change
        // unless the send empties it, then it goes to a fresh quantum slot, a byte longer (owner,
        // 2026-12-01, iOS 46bde0ad `estimatePaymentFee` / `estimateSpendingAddressWithdrawalFee`):
        // the same choice the send makes, so the fee matches.
        fun priced(changeScriptLen: Int) = SendFeeModel.estimate(
            utxos = spendable,
            manual = manual,
            amountSompi = amountSompi,
            payloadSize = ChatPaymentPricing.payloadSize(chatPayment, sourceIndex, payloadSize),
            recipientScriptLen = recipientScriptLen,
            changeScriptLen = changeScriptLen,
            signatureScriptSize = WalletManager.signatureScriptSize(sourceIndex),
            extraFeeSompi = extraFeeSompi,
        )
        var estimate = priced(scriptLen(address))
        val mayMoveChange = sourceIndex != null && !isQuantumSource && !toAddress.equals(address, ignoreCase = true) &&
            (chatPayment || sourceIndex == walletManager.getActiveAccount()?.spendingAddressIndex)
        if (mayMoveChange) {
            val listed = try {
                walletEngine.fetchListedUtxosOrThrow(address)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (listed != null && com.kachat.app.services.SourceEmptiedRule.emptiesSource(listed, estimate.spentOutpoints) { walletEngine.isReserved(it.outpoint) }) {
                estimate = try { priced(SendFeeModel.P2SH_SCRIPT_LEN) } catch (e: Exception) { estimate }
            }
        }
        if (quantumCoins == null) return estimate
        val listed = try {
            walletEngine.fetchListedUtxosOrThrow(address)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            spendable
        }
        val listedCount = listed.count { !chatPayment || it.utxoEntry.blockDaaScore > 0L }
        return estimate.copy(coinsLeftBehind = maxOf(spendable.size, listedCount) - quantumCoins.size)
    }

    /** A Max: the amount, and whether it is what one transaction's largest coins can carry rather
     *  than the whole balance (iOS `cappedAtInputLimit`). */
    data class MaxSendable(val amountSompi: Long, val cappedAtInputLimit: Boolean)

    /**
     * Maximum sendable amount from [address] (iOS estimateMaxWithdrawalAmount /
     * estimateMaxSpendingAddressAmount): all of its spendable coins - with coin control on, just
     * the picked ones, resolved fresh by outpoint - less the send-all fee. With no pick and more
     * coins than one transaction can spend, it is what the largest
     * [KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION] carry (the coins the send adds first), and
     * [MaxSendable.cappedAtInputLimit] says so. Throws what to show under the amount: nothing
     * spendable, the node could not be asked, or the fee eats the balance.
     *
     * Leaves room for the Fast / Priority / custom extra ([feeMultiplier], [customExtraFeeSompi])
     * as a flat amount, the extra derived from this same base - see [SendFeeModel.maxAfterFees].
     */
    suspend fun estimateMaxSendableAmount(
        address: String,
        /** [address]'s spending index; null for the chatting address. */
        sourceIndex: Int?,
        manualUtxos: List<UtxoEntry>? = null,
        feeMultiplier: Long = 1L,
        customExtraFeeSompi: Long? = null,
        recipientScriptLen: Int = SendFeeModel.STANDARD_SCRIPT_LEN,
        /** See [estimateSendFee]: a chat payment's Max is priced with its payload (audit A5). */
        payloadSize: Int = 0,
        chatPayment: Boolean = false,
    ): MaxSendable {
        val spendable = spendableForEstimate(address, sourceIndex, chatPayment)
        // a quantum source's Max is over the coins its send spends, coin control aside (iOS
        // 5d9bb760, audit 2026-12-01 M2)
        val quantumCoins = if (sourceIndex != null && WalletManager.isQuantumIndex(sourceIndex)) {
            KaspaUtxoSelector.quantumSourceCoins(spendable)
        } else null
        val picked = if (quantumCoins != null) null else resolveReviewSelection(manualUtxos, spendable)
        val chunk = if (quantumCoins == null && picked == null) oneTransactionChunk(spendable) else null
        val coins = quantumCoins ?: picked ?: chunk ?: spendable
        return MaxSendable(
            maxOrThrow(
                coins, address, sourceIndex, feeMultiplier, customExtraFeeSompi, recipientScriptLen,
                payloadSize = ChatPaymentPricing.payloadSize(chatPayment, sourceIndex, payloadSize),
                changeScriptLen = if (chatPayment && sourceIndex != null) SendFeeModel.P2SH_SCRIPT_LEN else null,
            ),
            // a quantum source's Max also leaves unripe mining rewards behind (iOS 46bde0ad
            // `quantumSendSet`, audit 2026-12-01-2 L2)
            cappedAtInputLimit = chunk != null || (quantumCoins != null && quantumCoins.size < maxOf(spendable.size,
                try {
                    walletEngine.fetchListedUtxosOrThrow(address).count { !chatPayment || it.utxoEntry.blockDaaScore > 0L }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    spendable.size
                })),
        )
    }

    /** The largest [KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION] coins when there are more than
     *  one transaction can spend; null when every coin fits (iOS `oneTransactionChunk`). Largest
     *  first, the order the selector adds them in, so a Max from it is what the send builds. */
    private fun oneTransactionChunk(spendable: List<UtxoEntry>): List<UtxoEntry>? {
        if (spendable.size <= KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION) return null
        // After a "Not confirmed" send the selector leads with one of its coins, wherever it
        // ranks, so the chunk does too (iOS 46bde0ad, audit 2026-12-01-2 L1, as Cold Storage's
        // Max): without it Max was the 80 largest, a sum the lead plus 79 others can't reach.
        val lead = com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.leading(spendable)
        return KaspaUtxoSelector.leadingWith(lead, spendable.sortedByDescending { it.utxoEntry.amount })
            .take(KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION)
    }

    /** [coins]' total less the send-all fee, priced on two outputs as the first selection tries
     *  (iOS `estimateSendAllFee`); refused when the fee eats it all (iOS `totalBalance > fee`).
     *  Node-supplied amounts that are not real values give no Max (IOS-020). */
    private fun maxOrThrow(
        coins: List<UtxoEntry>,
        address: String,
        sourceIndex: Int?,
        feeMultiplier: Long,
        customExtraFeeSompi: Long?,
        recipientScriptLen: Int,
        payloadSize: Int = 0,
        changeScriptLen: Int? = null,
    ): Long {
        val totalBalance = UtxoMath.total(coins.map { it.utxoEntry.amount })
        val max = SendFeeModel.maxAfterFees(
            totalBalance, coins.size, KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, feeMultiplier, customExtraFeeSompi,
            payloadSize = payloadSize,
            signatureScriptSize = WalletManager.signatureScriptSize(sourceIndex),
            recipientScriptLen = recipientScriptLen,
            changeScriptLen = changeScriptLen ?: scriptLen(address),
        )
        if (max <= 0L) throw IllegalStateException(appContext.getString(R.string.balance_too_low_to_cover_fee))
        return max
    }

    /** [address]'s scriptPublicKey length: a quantum-safe (P2SH) address's is a byte longer. */
    private fun scriptLen(address: String): Int =
        runCatching { KaspaAddress.getScriptPublicKey(address).length / 2 }.getOrDefault(SendFeeModel.STANDARD_SCRIPT_LEN)

    /**
     * The largest set of UTXOs that fit in a single mass-safe transaction (up to
     * [KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION], largest-first), plus the max self-send amount
     * for exactly that set. Kaspa caps a transaction's mass (~89 inputs), so a spending address's
     * Compound reflects *one transaction's worth* of consolidatable value instead of the whole
     * (over-mass) balance — the user consolidates that chunk, then repeats to reduce further.
     * Returns the chunk so the send pins exactly those inputs. Mirrors iOS's
     * ChatService.maxConsolidatableChunk: matured coinbase + non-coinbase, and it throws what to
     * show when nothing is spendable or the fee eats the chunk. The chatting address's Compound
     * is a Max like any other (iOS WithdrawKaspaView), capped the same way by
     * [estimateMaxSendableAmount]. The Fast / Priority /
     * custom extra comes off flat, as in [estimateMaxSendableAmount].
     */
    suspend fun maxConsolidatableChunk(
        address: String,
        index: Int,
        feeMultiplier: Long = 1L,
        customExtraFeeSompi: Long? = null,
    ): Pair<Long, List<UtxoEntry>> {
        val coins = walletEngine.fetchCompoundUtxosOrThrow(address)
        // A quantum source's chunk is the set its send spends (iOS 5d9bb760 `quantumSourceCoins`,
        // audit 2026-12-01 M2), so the two agree.
        val chunk = if (WalletManager.isQuantumIndex(index)) {
            KaspaUtxoSelector.quantumSourceCoins(coins)
        } else {
            coins.sortedByDescending { it.utxoEntry.amount }.take(KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION)
        }
        return maxOrThrow(chunk, address, index, feeMultiplier, customExtraFeeSompi, scriptLen(address)) to chunk
    }

    private val _spendingAddressTxHistory = MutableStateFlow<List<AddressHistoryService.AddressTransaction>>(emptyList())
    val spendingAddressTxHistory: StateFlow<List<AddressHistoryService.AddressTransaction>> = _spendingAddressTxHistory.asStateFlow()
    /** The last history fetch gave up. Kept separate from an empty list because the two mean
     *  opposite things and used to render identically. */
    private val _spendingAddressTxHistoryFailed = MutableStateFlow(false)
    val spendingAddressTxHistoryFailed: StateFlow<Boolean> = _spendingAddressTxHistoryFailed.asStateFlow()
    private val _loadingSpendingAddressTxHistory = MutableStateFlow(false)
    val loadingSpendingAddressTxHistory: StateFlow<Boolean> = _loadingSpendingAddressTxHistory.asStateFlow()

    private val _spendingAddressUtxos = MutableStateFlow<List<AddressHistoryService.AddressUtxo>>(emptyList())
    val spendingAddressUtxos: StateFlow<List<AddressHistoryService.AddressUtxo>> = _spendingAddressUtxos.asStateFlow()
    private val _loadingSpendingAddressUtxos = MutableStateFlow(false)
    val loadingSpendingAddressUtxos: StateFlow<Boolean> = _loadingSpendingAddressUtxos.asStateFlow()
    /** Why the last UTXO fetch could not ask the node - iOS's utxoLoadError, shown as the
     *  failure row in place of "No UTXOs.". Null after a fetch that answered. */
    private val _spendingAddressUtxosError = MutableStateFlow<String?>(null)
    val spendingAddressUtxosError: StateFlow<String?> = _spendingAddressUtxosError.asStateFlow()

    /** Transaction history for a single spending address - see `SpendingAddressTxHistoryScreen`.
     *  Uses [AddressHistoryService]'s address-string-keyed REST fetch. */
    fun loadSpendingAddressTxHistory(address: String) {
        spendingAddressTxHistoryOf = address
        viewModelScope.launch {
            _loadingSpendingAddressTxHistory.value = true
            val result = addressHistoryService.getTransactionHistoryResult(address, limit = AddressHistoryService.HISTORY_PAGE_SIZE)
            _spendingAddressTxHistory.value = result.transactions
            _spendingAddressTxHistoryFailed.value = !result.complete
            _loadingSpendingAddressTxHistory.value = false
        }
    }

    /** The address [spendingAddressTxHistory] holds the list of. */
    private var spendingAddressTxHistoryOf: String? = null

    /**
     * A spending address's history page (iOS 9e6d97bf `SpendingAddressTransactionHistoryView
     * .loadTransactions`): it opens on the last list read for the address while K runs
     * ([AddressHistoryMemory]); with nothing to show, the newest 25 first, then up to 200. A read
     * that failed with nothing keeps what's shown, and only a complete read is remembered.
     */
    fun loadSpendingAddressHistoryPage(address: String) {
        val account = walletManager.activeAddressFlow.value
        if (spendingAddressTxHistoryOf != address) {
            // another address's list (or none): this one's last list read, drawn at once
            spendingAddressTxHistoryOf = address
            _spendingAddressTxHistory.value = AddressHistoryMemory.spending(address, account) ?: emptyList()
            _spendingAddressTxHistoryFailed.value = false
        }
        viewModelScope.launch {
            _loadingSpendingAddressTxHistory.value = true
            try {
                if (AddressHistoryLoad.readsFirstPage(_spendingAddressTxHistory.value.size)) {
                    val first = addressHistoryService.getTransactionHistoryResult(address, limit = AddressHistoryLoad.FIRST_PAGE)
                    if (spendingAddressTxHistoryOf != address) return@launch
                    if (_spendingAddressTxHistory.value.isEmpty() && first.fetchedCount > 0) {
                        _spendingAddressTxHistory.value = first.transactions
                    }
                    if (AddressHistoryLoad.firstPageIsWhole(first.complete, first.fetchedCount)) {
                        AddressHistoryMemory.storeSpending(_spendingAddressTxHistory.value, address, account)
                        _spendingAddressTxHistoryFailed.value = false
                        return@launch
                    }
                    // It failed with nothing: say so now, not after the long read's own retries
                    // too (iOS ad477625). Try Again and pulling down read again.
                    if (AddressHistoryLoad.firstPageFailedEmpty(first.complete, first.fetchedCount)) {
                        _spendingAddressTxHistoryFailed.value = true
                        return@launch
                    }
                }
                val result = addressHistoryService.getTransactionHistoryResult(address, limit = AddressHistoryService.HISTORY_PAGE_SIZE)
                if (spendingAddressTxHistoryOf != address) return@launch
                // A read that failed with nothing keeps what's shown (the last list, or the first 25).
                if (AddressHistoryLoad.replacesShown(result.complete, result.fetchedCount)) {
                    _spendingAddressTxHistory.value = result.transactions
                    if (result.complete) AddressHistoryMemory.storeSpending(result.transactions, address, account)
                }
                _spendingAddressTxHistoryFailed.value = !result.complete
            } finally {
                _loadingSpendingAddressTxHistory.value = false
            }
        }
    }

    /** Live UTXOs for a single spending address - see `SpendingAddressTxHistoryScreen`. */
    fun loadSpendingAddressUtxos(address: String) {
        viewModelScope.launch {
            _loadingSpendingAddressUtxos.value = true
            _spendingAddressUtxosError.value = null
            try {
                _spendingAddressUtxos.value = addressHistoryService.getUtxosOrThrow(address)
                _spendingAddressUtxosError.value = null
            } catch (e: Exception) {
                // The list keeps what it had; an outage is not an empty address.
                _spendingAddressUtxosError.value = UserFacingError.message(e, appContext.getString(R.string.couldnt_load_the_coins))
            } finally {
                _loadingSpendingAddressUtxos.value = false
            }
        }
    }

    private val _discoveringAddresses = MutableStateFlow(false)
    val discoveringAddresses: StateFlow<Boolean> = _discoveringAddresses.asStateFlow()

    /** Live scan position, so Manage Addresses' actions sheet can count up during a discovery
     *  rather than sit on a spinner - same readout Cold Storage's sheet gives. */
    private val _spendingDiscoveryProgress = MutableStateFlow<SpendingAddressDiscovery.DiscoveryProgress?>(null)
    val spendingDiscoveryProgress: StateFlow<SpendingAddressDiscovery.DiscoveryProgress?> = _spendingDiscoveryProgress.asStateFlow()

    /**
     * Re-runs the same gap-limit on-chain scan used on wallet import, to pick up any spending
     * address with real history beyond what's currently shown (e.g. KAS sent to one directly,
     * before the Manage Addresses screen ever generated it locally). [onResult] receives how many
     * addresses HOLD something (a balance or a KNS domain), not a recovered index - see
     * [SpendingAddressDiscovery.discoverFunded] - or [SpendingAddressDiscovery.BALANCES_UNAVAILABLE]
     * when a balance read failed (iOS f5def5c8).
     *
     * The sweep belongs to the account it started for - [owner], or the active account when
     * the sweep starts (iOS e571f45, IOS-107, owner's choice): that account's address and chain
     * material are taken at the start ([WalletManager.spendingSweepAccount]), and every
     * derivation and write (legacy bound, hidden set, quantum bound, address cache) goes to that
     * account even if another one is active by the time an await returns. Its results are
     * dropped only if the account was removed meanwhile.
     */
    fun discoverSpendingAddresses(owner: String? = null, onResult: (Int) -> Unit) {
        if (_discoveringAddresses.value) return
        viewModelScope.launch {
            _discoveringAddresses.value = true
            _spendingDiscoveryProgress.value = SpendingAddressDiscovery.DiscoveryProgress(0, 0)
            try {
                val sweepAccount = walletManager.spendingSweepAccount(owner)
                if (sweepAccount == null) {
                    onResult(0)
                    return@launch
                }
                val walletAddress = sweepAccount.owner
                // At most four updates a second (and every new find): each one re-sorted the
                // list (iOS 01f71184, smoothness audit L4).
                var lastProgressMs = 0L
                // A balance read failed: the scan stopped short, so "nothing found" would be untrue
                // (iOS f5def5c8).
                var balancesUnavailable = false
                val matched = spendingAddressDiscovery.discoverFunded(
                    sweepAccount,
                    onBalancesUnavailable = { balancesUnavailable = true },
                ) { progress ->
                    val now = System.currentTimeMillis()
                    if (discoveryProgressShows(progress.foundCount, _spendingDiscoveryProgress.value?.foundCount, now, lastProgressMs)) {
                        lastProgressMs = now
                        _spendingDiscoveryProgress.value = progress
                    }
                }
                // IOS-107: the writes below go to the swept account whichever one is active now;
                // they are dropped only if it was removed. Nothing between here and the quantum
                // sweep suspends.
                val sweptRecord = walletManager.sweepAccountRecord(sweepAccount)
                if (sweptRecord == null) {
                    android.util.Log.i("WalletViewModel", "Discovery dropped: its account was removed during the sweep")
                    onResult(0)
                    return@launch
                }
                // The stored bound has to cover the highest MATCH so those rows can be derived
                // and shown. It only ever grows: an address that held funds last month and is
                // empty now should not vanish from the list.
                matched.maxOrNull()?.let { highest ->
                    val previousMax = WalletManager.legacyMaxSpendingIndex(sweptRecord)
                    // Hide the empty indices the new bound sweeps in, exactly as
                    // revealSpendingAddress does. The scan now reaches a thousand addresses deep,
                    // so a match at index 291 would otherwise raise the bound and flood Manage
                    // Addresses with 290 empty rows - and make its next load fetch a balance for
                    // every one of them.
                    // Hidden by the scan, not the person: one handed out elsewhere waits for its payment, the rest come
                    // back once paid (iOS 7d3fc478, audit 2026-12-08-5 L31).
                    walletManager.hideCoveredSlots(walletAddress, ((previousMax + 1) until highest).filter { it !in matched })
                    walletManager.ensureMaxSpendingAddressIndexAtLeast(walletAddress, highest)
                }
                // Anything the scan matched gets un-hidden. A previously-hidden address that now
                // holds a balance or a domain would otherwise be found and then dropped straight
                // back out of the list, which reads as the scan not finding it at all - and
                // hiding is a tidying choice about empty addresses, not a decision that should
                // outrank a balance.
                matched.forEach { walletManager.setSpendingAddressHidden(walletAddress, it, false) }
                // The quantum-safe (KIP-22) chain's half (iOS discoverQuantumAddresses): funded
                // quantum slots extend its own bound and are un-hidden the same way.
                // Tied to the same account: it writes there even after a switch, and nothing
                // (counting 0) once that account has been removed.
                val quantumMatched = spendingAddressDiscovery.discoverQuantumAddresses(sweepAccount) { balancesUnavailable = true }
                // Addresses found: the Wallet screen's Spending total was read without them
                // (iOS 4f8e14bb), and Manage Addresses' rows too (iOS `.ownAddressUtxoActivity`,
                // which only the open screen reloads on). Not waited for: the Discover ends with
                // its own sweep, as iPhone's does - the list's Used / Unused probes are an address
                // at a time and kept Wallet's pull "Scanning" for as long as they took.
                if (matched.isNotEmpty() || quantumMatched > 0) {
                    loadManageAddresses()
                    refreshBalance()
                    // a pull's kUSDT check asks about what this found too (iOS 1c54aa68 `.ownAddressUtxoActivity`)
                    tokenWallet.get().kaspaDiscoverFoundAddresses()
                }
                onResult(if (balancesUnavailable) SpendingAddressDiscovery.BALANCES_UNAVAILABLE else matched.size + quantumMatched)
            } finally {
                _discoveringAddresses.value = false
                _spendingDiscoveryProgress.value = null
            }
        }
    }

    // MARK: - Wallet tab (iOS 5b7c772c)

    private val _isScanningAddresses = MutableStateFlow(false)
    /** Wallet's pull sweep is still going: it runs on after the pull's spinner ends, shown as
     *  "Scanning your addresses for balances…" under the balance card (iOS 5b7c772c
     *  `WalletView.isScanningAddresses`). Kept here so leaving the tab mid-sweep keeps the line. */
    val isScanningAddresses: StateFlow<Boolean> = _isScanningAddresses.asStateFlow()

    /**
     * The sweep half of pulling Wallet (iOS 5b7c772c `WalletView.scanAndRefresh`, audit #18): the
     * caller reads the balances first and ends the spinner; then this runs Kaspa's Discover (the
     * spending chain swept for balances and domains, any found put on Manage Addresses) and
     * kUSDT's Discover side by side, and reads the balances again when both finish - if the
     * account is still the one it started for. A sweep already going is left to finish.
     */
    fun scanAddressesForBalances() {
        if (_isScanningAddresses.value) return
        _isScanningAddresses.value = true
        val account = walletManager.getActiveAccount()?.address
        viewModelScope.launch {
            try {
                kotlinx.coroutines.coroutineScope {
                    launch {
                        // One already going (Manage Addresses' Discover) is waited for instead.
                        if (!_discoveringAddresses.value) {
                            val done = kotlinx.coroutines.CompletableDeferred<Unit>()
                            discoverSpendingAddresses { done.complete(Unit) }
                            // until it has started (or already answered; at most 2 s), then
                            // until it has ended
                            var waits = 0
                            while (!done.isCompleted && !_discoveringAddresses.value && waits++ < 40) delay(50L)
                        }
                        discoveringAddresses.first { !it }
                    }
                    launch {
                        // An address that doesn't answer is skipped, not the whole sweep (#18).
                        val tokens = tokenWallet.get()
                        for (token in tokens.tokens) {
                            runCatching { tokens.discoverHoldings(token) }
                        }
                    }
                }
                if (walletManager.getActiveAccount()?.address == account) {
                    refreshBalanceAndAwait()
                    refreshSpendingBalanceAndAwait()
                }
            } finally {
                _isScanningAddresses.value = false
            }
        }
    }

    private val _pendingTokenRoute = MutableStateFlow<String?>(null)
    /** The token a tapped "Received kUSDT" notification or Notifications row asked to open: its
     *  Manage screen, on the Wallet tab (iOS 5b7c772c `TokenRoute.pending`). */
    val pendingTokenRoute: StateFlow<String?> = _pendingTokenRoute.asStateFlow()

    fun openTokenRoute(tokenId: String) {
        _pendingTokenRoute.value = tokenId
    }

    /** The pending token route, taken once (iOS `WalletView.takeTokenRoute`). */
    fun takeTokenRoute(): String? = _pendingTokenRoute.value.also { _pendingTokenRoute.value = null }

    /** The spending slots Manage kUSDT lists (iOS 5b7c772c `TokenWallet.listedSpendingIndices`):
     *  Manage Addresses always shows them. Derives addresses, so off the main thread. */
    suspend fun kusdtListedSpendingIndices(): Set<Int> = withContext(Dispatchers.Default) {
        runCatching { tokenWallet.get().listedSpendingIndices() }.getOrDefault(emptySet())
    }

    /**
     * Every address Manage kUSDT lists is shown in Manage Addresses too (iOS 5b7c772c
     * `ManageAddressesView.showKusdtListedAddresses`): one hidden there (Hide, Hide All, an older
     * choice) is shown again. Its own coroutine, started after the list's load, so the Used /
     * Unused probes never wait on Trestly (audit #19).
     */
    fun showKusdtListedAddresses() {
        val owner = walletManager.getActiveAccount()?.address ?: return
        viewModelScope.launch {
            runCatching { tokenWallet.get().refreshIfStale() }
            val listed = kusdtListedSpendingIndices()
            if (listed.isEmpty() || walletManager.getActiveAccount()?.address != owner) return@launch
            val hidden = walletManager.getHiddenSpendingIndices(owner)
            val toShow = listed.filter { it in hidden }.toSet()
            if (toShow.isEmpty()) return@launch
            toShow.forEach { walletManager.setSpendingAddressHidden(owner, it, false) }
            _manageAddressesRaw.value = _manageAddressesRaw.value.map {
                if (it.index in toShow) it.copy(hidden = false) else it
            }
        }
    }

    /** Address Visibility > Hide All (iOS 5b7c772c `hideAll`): every revealed address hidden,
     *  except what Manage kUSDT lists ([listed]), which stays shown. */
    fun hideAllSpendingAddressesKeeping(listed: Set<Int>) {
        hideAllSpendingAddresses()
        val owner = walletManager.getActiveAccount()?.address ?: return
        listed.forEach { walletManager.setSpendingAddressHidden(owner, it, false) }
        _manageAddressesRaw.value = _manageAddressesRaw.value.map { it.copy(hidden = it.index !in listed) }
    }

    /** Address Visibility > Hide All (iOS 09c9e601 `hideAll`): an empty address on Manage kUSDT's
     *  list comes off it too (owner 2026-11-28: Hide All left an address with nothing on it); only
     *  one holding kUSDT stays, shown here as well, since an address Manage kUSDT lists always
     *  shows here.
     *
     *  Only once kUSDT balances are known for this account (iOS e0ecf6ec, audit 2026-11-29): an
     *  address holding kUSDT always shows here, and with the balances not loaded (or the lookup
     *  failing) the listed set was empty, so every kUSDT address was hidden. Hide All now reads
     *  them first; when that can't be done, every address that may hold kUSDT (on its list,
     *  holding it at the last lookup, with kUSDT history) stays shown. True: done with the
     *  balances read; false: done without them (the screen says so); null: the account changed. */
    suspend fun hideAllSpendingAddressesKeepingKusdt(): Boolean? {
        val owner = walletManager.getActiveAccount()?.address ?: return null
        val tokens = tokenWallet.get()
        val held = runCatching { tokens.freshHoldingIndices() }.getOrNull()
        // the account may have changed while the balances were read
        if (walletManager.getActiveAccount()?.address != owner) return null
        val keep = withContext(Dispatchers.Default) {
            if (held != null) {
                runCatching { tokens.setShownEmptyIndices(emptySet()) }
                runCatching { tokens.listedSpendingIndices() }.getOrDefault(emptySet())
            } else {
                runCatching { tokens.possibleHoldingIndices() }.getOrDefault(emptySet())
            }
        }
        if (walletManager.getActiveAccount()?.address != owner) return null
        hideAllSpendingAddressesKeeping(keep)
        return held != null
    }

    /** "Address #4", its name, or "Chatting Address" for one of this wallet's own addresses, else
     *  null (iOS `walletManager.ownAddressLabel(for:)`): Receive Kaspa's address name (iOS
     *  5b7c772c). Off the main thread: a first call may derive the spending addresses. */
    suspend fun ownAddressLabel(address: String): String? = withContext(Dispatchers.Default) {
        runCatching { walletManager.ownAddressLabel(address) }.getOrNull()
    }

    private val _isLoggedIn = MutableStateFlow(false)
    val isLoggedIn: StateFlow<Boolean> = _isLoggedIn

    /**
     * False until the cold-start routing decision is known: with a wallet present, the auto-login
     * gate below has to read the (async, DataStore-backed) biometrics-for-login setting before
     * `isLoggedIn` reflects where startup should land. KaChatApp holds off composing either the
     * accounts/Welcome screen or the main shell until this flips true — otherwise every cold
     * start briefly flashed the saved-accounts list before jumping into the last-used account.
     * With no wallet at all, onboarding is the right destination immediately.
     */
    private val _startupResolved = MutableStateFlow(false)
    val startupResolved: StateFlow<Boolean> = _startupResolved

    /** Sentinel for "no activeAddressFlow emission observed yet" — distinct from null, which is a
     *  real state (logged out / no wallet). See the account-change collector in [init]. */
    private object NoAddressYet

    /**
     * Clears every per-account StateFlow this activity-scoped ViewModel holds, called the moment
     * the active account changes. Without this, a freshly created account inherits the previous
     * account's state on screen until a network fetch happens to overwrite it.
     */
    private fun resetPerAccountUiState() {
        _domainOwningAddresses.value = emptySet()
        _quantumSpentAddresses.value = emptySet()
        clearManageAddresses()
        walletService.resetBalancesForAccountSwitch()
    }

    init {
        resumePendingAccountWipes()
        // Mirror the active account's address into DataStore so the per-account keys always
        // resolve against the right account, including immediately after an account switch.
        viewModelScope.launch {
            // Sentinel distinct from any real address (including null = logged out), so the very
            // first emission after process start never counts as an account CHANGE — resetting
            // there would race the init-block refreshes below for no benefit.
            var lastSeenAddress: Any? = NoAddressYet
            walletManager.activeAddressFlow.collect { address ->
                if (lastSeenAddress != NoAddressYet && lastSeenAddress != address) {
                    // Account switched (create/import/switch/logout): this ViewModel outlives the
                    // account (it's activity-scoped), so every per-account StateFlow must reset
                    // NOW rather than showing the previous account's data until some screen-entry
                    // fetch happens to overwrite it. Same disease ColdStorageViewModel had with
                    // its shared _addresses (fixed by resetAddressesIfAccountChanged).
                    resetPerAccountUiState()
                }
                lastSeenAddress = address
                if (address != null) {
                    settings.setActiveAddress(address)
                    // Register (or re-register on account switch) this device's FCM token with
                    // the indexer so native push works while backgrounded. No-ops without FCM, and
                    // when this account is already registered: every screen's view model runs this.
                    pushRegistrationManager.registerAsyncUnlessRegistered()
                    // Address #1 off the list until it holds something, and a Discover owed (iOS 5.6 `loadWallet`)
                    viewModelScope.launch { firstAddressAndOwedDiscover(address) }
                    // A KNS commit an earlier run left without its reveal (iOS 4f8e14bb).
                    viewModelScope.launch {
                        try {
                            walletService.resumePendingKnsReveal()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            android.util.Log.w("WalletViewModel", "KNS reveal resume failed: ${e.javaClass.simpleName}")
                        }
                    }
                }
            }
        }
        if (walletManager.hasWallet()) {
            _address.value = walletManager.getAddress()
            _accountName.value = walletManager.getAccountName()
            _accounts.value = walletManager.getAllAccounts()
            // Most pushed screens build their own WalletViewModel: one opened right after another
            // shows the balances just read instead of fetching them from the node again. The
            // balances are shared (WalletService), so nothing on screen changes.
            if (!walletService.balanceReadWithin(OPEN_BALANCE_FRESH_MS)) refreshBalance()
            if (walletService.spendingBalanceReadWithin(OPEN_BALANCE_FRESH_MS)) {
                _spendingAddress.value = try { walletManager.currentSpendingAddress() } catch (e: Exception) { null }
            } else {
                refreshSpendingAddress()
            }

            // A cold start lands back in whichever account was already active, not the Welcome
            // screen's saved-accounts list, unless Log Out was the last thing done. Biometrics for
            // account login are asked when signing back in to a saved account (OnboardingScreen's
            // SavedAccountCard), not on every app open (iOS d063b897).
            if (!walletManager.isLoggedOut) _isLoggedIn.value = true
            _startupResolved.value = true
        } else {
            // No wallet: onboarding is the correct first screen, nothing async to wait for.
            _startupResolved.value = true
        }
    }

    fun refreshBalance() {
        viewModelScope.launch {
            walletService.refreshBalance()
        }
    }

    /**
     * As an account is signed in (iOS 5.6 `loadWallet`): nothing of its other addresses saved here owes a Discover
     * ([WalletManager.owesDiscover]); Address #1 is hidden once until it holds something
     * ([WalletManager.hideFirstAddressOnce]); an owed Discover runs, and stays owed until one gets through.
     */
    private suspend fun firstAddressAndOwedDiscover(owner: String) {
        if (walletManager.isLoggedOut) return
        if (walletManager.hasNoSpendingState(owner)) walletManager.setOwesDiscover(owner, true)
        val tipSource = runCatching { settings.kaPostsTipSourceIndex(owner).first() }.getOrNull()
        val firstUsed = withContext(Dispatchers.Default) {
            val cached = walletService.cachedSpendingAddressList().firstOrNull { it.index == 0 }
            (cached != null && (cached.everUsed || cached.balanceSompi > 0L)) ||
                spendingAddressAt(0)?.let { walletManager.isAddressKnownUsed(it) } == true
        }
        if (walletManager.getActiveAccount()?.address != owner) return
        walletManager.hideFirstAddressOnce(owner, tipSource, firstUsed)
        if (!walletManager.owesDiscover(owner) || _discoveringAddresses.value) return
        if (!owedDiscoverRunning.compareAndSet(false, true)) return
        var started = false
        try {
            discoverSpendingAddresses(owner) { found ->
                owedDiscoverRunning.set(false)
                if (found != SpendingAddressDiscovery.BALANCES_UNAVAILABLE && walletManager.getActiveAccount()?.address == owner) {
                    walletManager.setOwesDiscover(owner, false)
                }
            }
            started = true
        } finally {
            if (!started) owedDiscoverRunning.set(false)
        }
    }

    /** Suspend variant of [refreshBalance] - awaits the actual balance fetch instead of firing it
     *  into [viewModelScope] and returning immediately, for callers (pull to refresh) that need
     *  to know the balance is current before going on. */
    suspend fun refreshBalanceAndAwait() {
        walletService.refreshBalance()
    }

    fun login(address: String? = null) {
        // One account action at a time (iOS `isAccountActionRunning`): a create or a removal still
        // running would land on top of this sign-in. Checked here, after any lock prompt the
        // screen asked first. A bare login() is the create's own last step.
        if (address != null && accountActionRunning()) return
        if (address != null) {
            walletManager.setActiveAccount(address)
            _address.value = walletManager.getAddress()
            _accountName.value = walletManager.getAccountName()
            refreshBalance()
            refreshSpendingAddress()
        }
        if (walletManager.hasWallet()) {
            walletManager.isLoggedOut = false
            _isLoggedIn.value = true
            // Logging back into the SAME account re-registers push explicitly — logout()
            // unregistered, and activeAddressFlow won't re-emit for an unchanged address, so the
            // observer inside PushRegistrationManager can't see this transition on its own.
            // (Switching accounts is covered either way; the register is fingerprint-deduped.)
            pushRegistrationManager.registerAsync()
        }
    }

    fun logout() {
        // Mirrors iOS's WalletManager.logout(): a logged-out device must stop receiving pushes
        // for the account, even though the wallet data stays on the device. Signing material is
        // captured synchronously, before the sign-out below: a signed-out account has no key
        // (WalletManager.getPrivateKeyBytes, iOS 83806b3d), so the unregister goes first, as on iOS.
        pushRegistrationManager.unregisterAsync()
        walletManager.isLoggedOut = true
        // Its banners go with it: the next account to sign in must not find them, and a banner's
        // Reply would send from that account (iOS 83806b3d).
        walletManager.clearNotificationsForSignedOutAccount()
        // Routes still waiting for a screen are this account's too (iOS 1e8a5e22, audit 2026-12-06 L23).
        com.kachat.app.ui.PendingRoutes.clearForSignOut()
        _pendingTokenRoute.value = null
        // Its own pending reminders too (scheduled KaPosts); the .kachat renewal and expiry
        // reminders stay, each wallet's on purpose (iOS 428a797b, audit 2026-11-21 #11).
        walletManager.getActiveAccount()?.address?.let { active ->
            runCatching { com.kachat.app.services.KaPostsScheduledStore.cancelReminders(appContext, active) }
        }
        // Drafts are per account and go with a Log Out too (iOS 83806b3d `clearMessageDrafts`).
        walletManager.getActiveAccount()?.address?.let { active ->
            com.kachat.app.util.KaspaNetwork.accountAddressVariants(active).forEach { chatRepository.discardDrafts(it) }
        }
        // The in-app browser's cookies and site storage (Kasshi's session among them): none
        // carries to the next account (iOS `.nonPersistent()`, security audit 2026-11-27 S1).
        com.kachat.app.services.InAppBrowserData.clearAll()
        // its addresses go off every list (release audit 2026-11-29 S1): the next account to
        // sign in, or a switch, never finds them
        clearManageAddresses()
        _isLoggedIn.value = false
    }

    /** The saved account a switch signs in to, once the sign-in screen has replaced the old
     *  account's tabs ([finishPendingAccountSwitch]). */
    private val _pendingAccountSwitch = MutableStateFlow<String?>(null)
    val pendingAccountSwitch: StateFlow<String?> = _pendingAccountSwitch.asStateFlow()

    /** Whether this phone holds [address]'s keys (iOS 8cb4c88e `hasKeysOnThisPhone`). */
    fun hasKeysOnThisPhone(address: String): Boolean = walletManager.hasKeysOnThisPhone(address)

    /**
     * The account switcher (Profile's account chip, iOS 8cb4c88e `switchToSavedAccount`): Log Out,
     * then sign in to [address], the same two steps as going through the sign-in screen, so
     * everything Log Out puts away (push registration, drafts, banners, reminders) is put away.
     * The sign-in waits for the sign-in screen to be on screen ([finishPendingAccountSwitch]), so
     * the new account gets new tabs, as every sign-in does. Call on the activity's view model.
     */
    fun switchToSavedAccount(address: String) {
        if (accountActionRunning() || _pendingAccountSwitch.value != null) return
        val current = walletManager.getActiveAccount()?.address
        if (!walletManager.isLoggedOut && current != null && com.kachat.app.util.KaspaNetwork.isSameAccount(current, address)) return
        _pendingAccountSwitch.value = address
        logout()
    }

    /** The sign-in screen is showing: the switch [switchToSavedAccount] started signs in now. */
    fun finishPendingAccountSwitch() {
        val address = _pendingAccountSwitch.value ?: return
        _pendingAccountSwitch.value = null
        login(address)
    }

    /**
     * Renames any saved account by address — edited from the Welcome screen's saved-accounts
     * list, not just the currently active one, since you can rename an account you're not
     * logged into.
     */
    fun renameAccount(address: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        walletManager.renameAccount(address, trimmed)
        _accounts.value = walletManager.getAllAccounts()
        if (_address.value == address) {
            _accountName.value = trimmed
        }
    }

    // Name + words captured during the seed step, carried to the passphrase step where the wallet
    // is actually committed (create) or imported. In-memory only, like the onboarding flow itself.
    private var pendingAccountName: String = ""
    private var pendingMnemonicWords: List<String> = emptyList()

    private val _isCreatingAccount = MutableStateFlow(false)
    val isCreatingAccount: StateFlow<Boolean> = _isCreatingAccount.asStateFlow()

    /** A removal ([deleteWallet]) is still wiping the account's data (iOS `isRemovingAccount`). */
    private val _isRemovingAccount = MutableStateFlow(false)

    /** Creating or removing an account: one at a time, since each replaces the account in the
     *  active slot (iOS `isAccountActionRunning`). A sign-in here is synchronous, so it needs no
     *  flag of its own. */
    val isAccountActionRunning: StateFlow<Boolean> = combine(_isCreatingAccount, _isRemovingAccount) { creating, removing ->
        creating || removing
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private fun accountActionRunning(): Boolean = _isCreatingAccount.value || _isRemovingAccount.value

    /** Why Create New Account's one tap failed, for its "Couldn't Create Account" alert. */
    private val _createAccountError = MutableStateFlow<String?>(null)
    val createAccountError: StateFlow<String?> = _createAccountError.asStateFlow()

    fun clearCreateAccountError() {
        _createAccountError.value = null
    }

    /** A new account in one tap: 24 words, no passphrase, the next free default name. The seed
     *  phrase comes later, through Profile's backup card (iOS d063b897). */
    fun createAccountInOneTap(
        /** Advanced > Create a Wallet-Only Account (iOS 5.6 `createAccount(kind:)`). */
        kind: com.kachat.app.services.AccountKind = com.kachat.app.services.AccountKind.SOCIAL,
    ) {
        if (accountActionRunning()) return
        _isCreatingAccount.value = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    walletManager.commitCreatedWallet(
                        walletManager.nextDefaultAccountName(),
                        walletManager.generateMnemonic(),
                        "",
                        // nobody has seen these words yet: the backup is owed before the keys are saved
                        onBeforeSave = accountBackupStatus::markPending,
                        onSaveFailed = accountBackupStatus::markDone,
                        kind = kind,
                    )
                }
                finishCreatingAccount()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.e("WalletViewModel", "createAccountInOneTap failed", e)
                // Through the one user-facing mapper, never the raw message (iOS 5d9bb760, audit
                // 2026-12-01 M11).
                _createAccountError.value = UserFacingError.message(e, appContext.getString(R.string.something_went_wrong))
            } finally {
                _isCreatingAccount.value = false
            }
        }
    }

    /** "Advanced: Create with a Passphrase": a new 24-word seed for the passphrase screens, which
     *  commit it. In memory only, and never shown (audit AND-031, iOS d063b897). */
    fun beginCreateWithPassphrase() {
        pendingImportChoice = com.kachat.app.models.ImportAccountChoice()
        pendingAccountName = ""
        pendingMnemonicWords = walletManager.generateMnemonic()
    }

    /** The passphrase step came back after the process was recreated: its words are gone. */
    fun ensureCreateWithPassphrase() {
        if (pendingMnemonicWords.isEmpty()) beginCreateWithPassphrase()
    }

    /** Create with a Passphrase was left: forget the uncommitted words. */
    fun abandonCreatedWallet() {
        pendingAccountName = ""
        pendingMnemonicWords = emptyList()
    }

    /** Commits the pending new wallet with the chosen passphrase ("" = none), then logs in. The
     *  save happens before login() so the main shell sees a fully-persisted active account. */
    fun commitCreatedWallet(passphrase: String) {
        // The words are dropped once committed or abandoned (AND-031): a second tap has nothing
        // to commit.
        val words = pendingMnemonicWords
        if (words.isEmpty()) return
        // an account action, like the one-tap create (iOS isAccountActionRunning)
        if (accountActionRunning()) return
        _isCreatingAccount.value = true
        viewModelScope.launch {
            try {
                try {
                    // Off the main thread, as the one-tap create: the passphrase's PBKDF2 and the
                    // Keystore save are slow.
                    withContext(Dispatchers.Default) {
                        walletManager.commitCreatedWallet(
                            walletManager.nextDefaultAccountName(), words, passphrase,
                            // nobody has seen these words yet: the backup is owed before the keys are saved
                            onBeforeSave = accountBackupStatus::markPending,
                            onSaveFailed = accountBackupStatus::markDone,
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: WalletManager.AccountsNotKeptException) {
                    // The accounts already on this device couldn't be kept: nothing was changed.
                    android.util.Log.e("WalletViewModel", "commitCreatedWallet stopped", e)
                    _createWalletError.value = e.message
                    return@launch
                } catch (e: Exception) {
                    // A failed Keystore save (or any other failure) is said on the passphrase
                    // step, not thrown into viewModelScope, which would crash the app.
                    android.util.Log.e("WalletViewModel", "commitCreatedWallet failed", e)
                    _createWalletError.value = UserFacingError.message(e, appContext.getString(R.string.something_went_wrong))
                    return@launch
                }
                _createWalletError.value = null
                abandonCreatedWallet()
                finishCreatingAccount()
            } finally {
                _isCreatingAccount.value = false
            }
        }
    }

    private fun finishCreatingAccount() {
        _hasWallet.value = true
        _address.value = walletManager.getAddress()
        _accountName.value = walletManager.getAccountName()
        _accounts.value = walletManager.getAllAccounts()
        markPendingWelcomeGuide()
        login()
        refreshBalance()
    }

    /** The backup steps were finished or Backup Hygiene passed: the six months start over. */
    fun markAccountBackupConfirmed() {
        _address.value?.let { accountBackupStatus.markConfirmed(it) }
    }

    /**
     * A deleted account's local data, for each of its addresses (on both networks: the same key is
     * the same account as kaspa: and kaspatest:, and each kept its own chats, iOS 741c005). Each
     * address leaves [WalletManager.pendingAccountWipes] once it is done.
     */
    private suspend fun wipeDeletedAccountData(addresses: Collection<String>) {
        for (variant in addresses) {
            // Groups first: their Keystore bags are found through the rows the other wipe deletes.
            runCatching { groupRepository.get().clearAllLocalData(variant) }
                .onFailure { android.util.Log.w("WalletViewModel", "Group data wipe failed for a deleted account", it) }
            runCatching { chatRepository.wipeAllLocalDataForAddress(variant) }
                .onFailure { android.util.Log.w("WalletViewModel", "Local data wipe failed for a deleted account", it) }
            runCatching { removeUnownedAccountKeys(variant) }
                .onFailure { android.util.Log.w("WalletViewModel", "Per-account settings wipe failed for a deleted account", it) }
            // KaPost, Public Chats, KaPlay, Cold Storage, Portfolio, Trestly (iOS 148a5331).
            runCatching { accountFeatureCleanup.get().removeAccount(variant, addresses) }
                .onFailure { android.util.Log.w("WalletViewModel", "Feature data wipe failed for a deleted account", it) }
            walletManager.removePendingAccountWipe(variant)
        }
        // Profile images, profile records and the web responses hold who this account looked at.
        // Only caches (other accounts fetch theirs again), so all of it goes (iOS 5b7c772c
        // CacheManager.clearAll in removeLocalData).
        runCatching { cacheManager.get().clearAll() }
            .onFailure { android.util.Log.w("WalletViewModel", "Cache clear failed for a deleted account", it) }
    }

    /**
     * What a deleted account leaves in stores that have no remover of their own, in their exact
     * formats (iOS 5b7c772c `removeLocalData`, audit #15): when its contacts' profiles were last
     * rescanned, its Address Book migration mark, when each group's photo was last applied, and
     * its testnet faucet claim. Re-importing the seed then starts these over.
     */
    private fun removeUnownedAccountKeys(variant: String) {
        appContext.getSharedPreferences("kachat_profile_rescan", Context.MODE_PRIVATE)
            .edit().remove(variant).apply()
        appContext.getSharedPreferences("kachat_address_book", Context.MODE_PRIVATE).edit()
            .remove("kachat_address_book_migrated_v1_wallet_" + com.kachat.app.services.AddressBookManager.normalize(variant))
            .apply()
        val groupPhotos = appContext.getSharedPreferences("kachat_group_photo_applied_at", Context.MODE_PRIVATE)
        val photoKeys = groupPhotos.all.keys.filter { it.startsWith("$variant|") }
        if (photoKeys.isNotEmpty()) groupPhotos.edit().apply { photoKeys.forEach { remove(it) } }.apply()
        appContext.getSharedPreferences("kachat_tn10_faucet", Context.MODE_PRIVATE)
            .edit().remove("claimed_${variant.lowercase()}").apply()
    }

    /** A deleted account's wipe the app was closed in the middle of, finished now - unless that
     *  account was added back since (its data is its own again). */
    private fun resumePendingAccountWipes() {
        val pending = walletManager.pendingAccountWipes()
        if (pending.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val live = walletManager.getAllAccounts().flatMap { walletManager.addressesHoldingLocalData(it.address) }
            val (readded, orphaned) = pending.partition { address ->
                live.any { com.kachat.app.util.KaspaNetwork.isSameAccount(it, address) }
            }
            readded.forEach { walletManager.removePendingAccountWipe(it) }
            if (orphaned.isNotEmpty()) wipeDeletedAccountData(orphaned)
        }
    }

    /** Settings > Delete Account: the signed-in account, removed the way the sign-in screen's
     *  Delete removes it - the one local-data removal every path shares (iOS d23e6f7a). */
    fun deleteCurrentAccount() {
        val address = walletManager.getActiveAccount()?.address ?: return
        deleteWallet(address)
    }

    /**
     * Always returns to the Welcome/saved-accounts screen after deleting an account, even if
     * other saved accounts remain — silently falling through to whichever account happens to be
     * "next" would leave the user unsure which account they're now using, right after a
     * destructive action. An explicit re-login/account tap is clearer.
     */
    fun deleteWallet(address: String) {
        // one create, sign-in or removal at a time (iOS isAccountActionRunning)
        if (accountActionRunning()) return
        // Unregister push BEFORE the keys are destroyed (iOS's deleteWallet does the same) — a
        // signed unregister needs the wallet's key, and unregisterAsync snapshots it
        // synchronously right here. Only when deleting the account push is registered FOR:
        // deleting some other saved account from the Welcome list must not kill this one's push.
        if (address == walletManager.getActiveAccount()?.address) {
            pushRegistrationManager.unregisterAsync()
            // Decrypted banners would outlive the account, and Reply on one sends from whichever
            // account signs in next (iOS 83806b3d).
            walletManager.clearNotificationsForSignedOutAccount()
            // and the routes waiting for a screen (iOS 1e8a5e22, audit 2026-12-06 L23)
            com.kachat.app.ui.PendingRoutes.clearForSignOut()
            _pendingTokenRoute.value = null
        }
        // Everything this account held locally goes with it. wipeAllLocalDataForAddress has been
        // here the whole time and nothing called it on deletion, so a deleted account's messages,
        // contacts, reactions, edits, groups and sync cursors all stayed on the device - and came
        // back the moment the account was re-imported (iOS 78152d3). Runs before the record is
        // removed so the address is still resolvable, and on IO because it is a pile of DELETEs.
        // Its saved contacts and the bell's notifications go too (iOS d063b897), with everything
        // else kept per account: unsent notices, the receipts' baselines, the banners up now
        // (iOS bfe9f022, Delete Account removes all local data). For each chatting address the
        // account used before this one too (iOS 4f8e14bb).
        val localDataAddresses = walletManager.addressesHoldingLocalData(address)
        for (variant in localDataAddresses) {
            addressBookManager.get().removeAllData(variant)
            notificationFeed.get().removeAllData(variant)
            paymentNoticeOutbox.get().removeAllData(variant)
            addressActivityNotifier.get().removeAllData(variant)
            // its kUSDT balances, history and Address Visibility (iOS 5b7c772c)
            tokenWallet.get().forgetLocalData(variant)
        }
        accountBackupStatus.forget(address)
        // its site sessions and storage in the in-app browser (security audit 2026-11-27 S1)
        com.kachat.app.services.InAppBrowserData.clearAll()
        // Marked before the record goes: if the process dies before the wipe below is done, the
        // next launch finishes it (resumePendingAccountWipes) - otherwise the deleted account's
        // messages stayed on the device and came back with the seed.
        walletManager.addPendingAccountWipes(localDataAddresses)
        // until the wipe below is done
        _isRemovingAccount.value = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                wipeDeletedAccountData(localDataAddresses)
            } finally {
                _isRemovingAccount.value = false
            }
        }
        // Deleting the signed-in account leaves no account signed in (iOS `currentWallet = nil`):
        // another saved account stays on the sign-in screen, signed out, so it gets no push, no
        // banners and no loops, and a cold start doesn't open it past its biometric prompt. Set
        // before the record goes, so the fallback account never reads as signed in (audit
        // 2026-11-25 P1).
        val activeBefore = walletManager.getActiveAccount()?.address
        if (activeBefore != null && com.kachat.app.util.KaspaNetwork.isSameAccount(activeBefore, address)) {
            walletManager.isLoggedOut = true
        }
        walletManager.deleteAccount(address)
        // its addresses go off every list (release audit 2026-11-29 S1)
        if (activeBefore != null && com.kachat.app.util.KaspaNetwork.isSameAccount(activeBefore, address)) clearManageAddresses()
        // nothing to sign back in to: a next account starts clean
        if (!walletManager.hasWallet()) walletManager.isLoggedOut = false
        _accounts.value = walletManager.getAllAccounts()
        _hasWallet.value = walletManager.hasWallet()
        _isLoggedIn.value = false
        _address.value = null
        _accountName.value = null
    }

    enum class ImportWalletStatus { IDLE, IMPORTING, SUCCESS, FAILED }

    data class ImportWalletUiState(val status: ImportWalletStatus = ImportWalletStatus.IDLE, val errorMessage: String? = null)

    private val _importWalletState = MutableStateFlow(ImportWalletUiState())
    val importWalletState: StateFlow<ImportWalletUiState> = _importWalletState.asStateFlow()

    /**
     * The wallet type and address the import's passphrase step found or the user picked there
     * (iOS da467165 `importChoice`), persisted on the account by [commitImport]. Standard #0 until
     * the search says otherwise, and whenever a fresh import run starts ([prepareImport]).
     */
    private var pendingImportChoice = com.kachat.app.models.ImportAccountChoice()

    fun setPendingImportChoice(choice: com.kachat.app.models.ImportAccountChoice) {
        pendingImportChoice = choice
    }

    /** Every wallet type's likeliest accounts for the pending import with [passphrase] (iOS
     *  da467165). See [WalletService.findImportAccounts]. */
    suspend fun findPendingImportAccounts(passphrase: String): List<com.kachat.app.models.ImportAccountCandidate>? {
        if (pendingMnemonicWords.isEmpty()) return null
        return walletService.findImportAccounts(pendingMnemonicWords, passphrase)
    }

    /** Address #0 of every wallet type for the pending import with [passphrase], for "See Every
     *  Wallet Type" (iOS da467165). */
    fun pendingImportAddressesAtZero(passphrase: String): List<com.kachat.app.models.ImportAccountCandidate> =
        if (pendingMnemonicWords.isEmpty()) emptyList()
        else walletManager.importAddressesAtZero(pendingMnemonicWords, passphrase)

    /** True while the CURRENT onboarding run is an import (not a create) — gates the wizard's
     *  "Change Chatting Address" option, which must never appear on Help replays or after a
     *  freshly created wallet (whose index 0 is the only address that can exist). Mirrors iOS's
     *  `WalletManager.justImportedWallet`. */
    private val _justImportedWallet = MutableStateFlow(false)
    val justImportedWallet: StateFlow<Boolean> = _justImportedWallet.asStateFlow()

    fun clearJustImportedWallet() {
        _justImportedWallet.value = false
    }

    /**
     * Validates the seed phrase up front (so a typo surfaces on the import screen, not after the
     * passphrase step) and stashes it for [commitImport]. Returns false and surfaces the error if
     * the mnemonic is invalid. The passphrase itself can't be validated — a wrong one just derives
     * a different, empty account — so it's only collected on the next screen.
     */
    /** What the words being imported become on this phone (iOS 5.6 `ImportKindStep`); null: as it was. */
    private var pendingAccountKind: com.kachat.app.services.AccountKind? = null

    fun prepareImport(
        name: String,
        words: List<String>,
        kind: com.kachat.app.services.AccountKind? = com.kachat.app.services.AccountKind.SOCIAL,
    ): Boolean {
        if (!walletManager.isValidMnemonic(words)) {
            _importWalletState.value = ImportWalletUiState(
                status = ImportWalletStatus.FAILED,
                // iOS ImportWalletView.advanceToPassphrase.
                errorMessage = appContext.getString(R.string.these_words_are_invalid_double_check_the)
            )
            return false
        }
        pendingAccountName = name
        pendingMnemonicWords = words
        pendingAccountKind = kind
        pendingImportChoice = com.kachat.app.models.ImportAccountChoice()
        _importWalletState.value = ImportWalletUiState() // clear any prior FAILED before advancing
        return true
    }

    /** The chatting address the pending seed would produce with [passphrase] - drives the live
     *  preview on the passphrase entry screen. Always the standard wallet's #0: import's search
     *  then moves it to the account it finds (iOS da467165). See
     *  [WalletManager.previewIdentityAddress]. */
    fun previewChattingAddress(passphrase: String): String? =
        if (pendingMnemonicWords.isEmpty()) null
        else walletManager.previewIdentityAddress(pendingMnemonicWords, passphrase, WalletSourceFamily.KASPA_STANDARD)

    /** What [address] holds for the passphrase entry screen's Balance, or null when neither a node
     *  nor the REST gateway answered (iOS d063b897). */
    suspend fun previewAddressBalanceSompi(address: String): Long? =
        walletEngine.nodeBalance(address)
            // the listed coins, REST-read ones included: a balance shows them (iOS 7d3fc478, audit 2026-12-07-3 M6)
            ?: runCatching { com.kachat.app.util.UtxoMath.checkedTotal(walletEngine.fetchListedUtxosOrThrow(address).map { it.utxoEntry.amount }) }.getOrNull()

    /** Imports the prepared wallet with the chosen passphrase ("" = none), then logs in. */
    fun commitImport(passphrase: String) {
        if (_importWalletState.value.status == ImportWalletStatus.IMPORTING) return
        viewModelScope.launch {
            _importWalletState.value = ImportWalletUiState(status = ImportWalletStatus.IMPORTING)
            try {
                walletManager.importWallet(
                    pendingMnemonicWords,
                    pendingAccountName,
                    passphrase,
                    // what the search found, with or without a passphrase (iOS da467165)
                    family = pendingImportChoice.family,
                    chattingAddressIndex = pendingImportChoice.index,
                    kind = pendingAccountKind,
                )
                _justImportedWallet.value = true
                pendingMnemonicWords = emptyList()
                // whoever imported it has the seed, and the six months start now
                accountBackupStatus.markConfirmed(walletManager.getAddress())
                _hasWallet.value = true
                _address.value = walletManager.getAddress()
                _accountName.value = walletManager.getAccountName()
                _accounts.value = walletManager.getAllAccounts()
                refreshBalance()
                _importWalletState.value = ImportWalletUiState(status = ImportWalletStatus.SUCCESS)
                markPendingWelcomeGuide()
                login()

                // The account's profile (avatar, banner, bio, Linktree), saved from any device,
                // comes with it: the indexer's record is adopted at once (iOS 5d4ce87).
                walletManager.getActiveAccount()?.address?.let { chatting ->
                    if (com.kachat.app.services.kachatnames.KachatNamesService.profilesEnabled) {
                        launch {
                            try {
                                kachatRegistry.get().syncOwnProfile(chatting)
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.util.Log.w("WalletViewModel", "own profile sync failed", e)
                            }
                        }
                    }
                }

                // Recovers this mnemonic's real spending-address index if it was already used
                // with this feature before (a different install, or after a wipe) — runs after
                // reporting import success so it doesn't add scan latency to that UX; a fresh
                // mnemonic just confirms index 0, which is already the default.
                val importedAddress = walletManager.getAddress()
                launch {
                    try {
                        // The restored account's own (IOS-107, as the sweep below, iOS e571f45):
                        // the scan derives that account's chain and the index and visibility go
                        // to it even if another account is active by then; dropped only if it
                        // was removed meanwhile.
                        val restored = walletManager.spendingSweepAccount(importedAddress)
                        if (restored != null) {
                            val recoveredIndex = spendingAddressDiscovery.discoverIndex(restored)
                            if (walletManager.sweepAccountStillSaved(restored)) {
                                walletManager.setSpendingAddressIndex(restored.owner, recoveredIndex)
                                // Initial visibility: only the primary and funded addresses paint
                                // on Manage Addresses after a rebuild; every other recovered index
                                // starts hidden (see seedImportedSpendingVisibility's doc for the
                                // full rule).
                                walletService.seedImportedSpendingVisibility(restored)
                            }
                        }
                    } catch (e: Exception) {
                        android.util.Log.w("WalletViewModel", "Spending address discovery failed", e)
                    }
                    // A restored seed finds its spending addresses by itself - legacy and quantum,
                    // the same sweep as Manage Addresses' Discover Addresses - so balances and
                    // change rotation are right without anyone knowing to tap it (owner's call,
                    // iOS da2c8e2). Only this path: a typed-in recovery phrase; creating or
                    // switching accounts doesn't scan. Tied to the restored account: it writes
                    // there even if another account is active by then (iOS e571f45, IOS-107).
                    discoverSpendingAddresses(owner = importedAddress) { }
                }
            } catch (e: Exception) {
                android.util.Log.e("WalletViewModel", "importWallet failed", e)
                _importWalletState.value = ImportWalletUiState(
                    status = ImportWalletStatus.FAILED,
                    // The saved accounts couldn't be kept (IOS-016): say so, nothing was changed.
                    errorMessage = (e as? WalletManager.AccountsNotKeptException)?.message
                        // iOS KasiaError.invalidSeedPhrase, what its import throws at this step.
                        ?: appContext.getString(R.string.invalid_words_please_enter_12_or_24)
                )
            }
        }
    }

    /** Why committing a new wallet stopped (the saved accounts couldn't be kept - IOS-016), or
     *  null. Shown on the create flow's passphrase step. */
    private val _createWalletError = MutableStateFlow<String?>(null)
    val createWalletError: StateFlow<String?> = _createWalletError.asStateFlow()

    fun clearCreateWalletError() {
        _createWalletError.value = null
    }

    fun resetImportWalletState() {
        // Not the import choice: this also dismisses a failed import's error, and the pick on
        // screen must still be what Import uses. [prepareImport] starts each run on Standard #0.
        _importWalletState.value = ImportWalletUiState()
    }

    // --- Chatting-address picker (import onboarding runs only) --------------------------------

    /** Progressive scan state for the wizard's "Change Chatting Address" picker: candidates found
     *  so far, how many indices have been covered, and whether a pass is running/failed. */
    data class ChattingAddressScanState(
        val candidates: List<WalletService.ChattingAddressCandidate> = emptyList(),
        val scannedCount: Int = 0,
        val isScanning: Boolean = false,
        val failed: Boolean = false,
        /** No node answered the balance read: the batch isn't counted, and Try Again reads it again (iOS 1c54aa68,
         *  audit 2026-12-10-3 M18). */
        val readFailed: Boolean = false,
    )

    private val _chattingAddressScan = MutableStateFlow(ChattingAddressScanState())
    val chattingAddressScan: StateFlow<ChattingAddressScanState> = _chattingAddressScan.asStateFlow()

    /** The identity-chain index the active account currently chats from (0 = the default identity). */
    fun currentChattingAddressIndex(): Int = walletManager.activeChattingAddressIndex()

    /** Scans the next [batchSize] identity-chain indices; "Scan Further" simply calls this again. */
    fun scanNextChattingAddressBatch(batchSize: Int = CHATTING_ADDRESS_SCAN_BATCH) {
        if (_chattingAddressScan.value.isScanning) return
        val from = _chattingAddressScan.value.scannedCount
        _chattingAddressScan.value = _chattingAddressScan.value.copy(isScanning = true, failed = false, readFailed = false)
        viewModelScope.launch {
            val batch = try {
                walletService.scanChattingAddressCandidates(from until (from + batchSize))
            } catch (e: com.kachat.app.services.ChattingAddressBalanceReadFailed) {
                // nothing counted as scanned: Try Again reads the same batch (iOS 1c54aa68, audit 2026-12-10-3 M18)
                _chattingAddressScan.value = _chattingAddressScan.value.copy(isScanning = false, readFailed = true)
                return@launch
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("WalletViewModel", "Chatting-address scan failed", e)
                null
            }
            _chattingAddressScan.value = if (batch == null) {
                _chattingAddressScan.value.copy(isScanning = false, failed = true)
            } else {
                _chattingAddressScan.value.copy(
                    candidates = _chattingAddressScan.value.candidates + batch,
                    scannedCount = from + batchSize,
                    isScanning = false,
                    failed = false
                )
            }
        }
    }

    /** False for a wallet type with a single address: the picker has nothing further to scan. */
    fun activeSourceSupportsIndexScan(): Boolean = walletManager.activeSourceFamily().supportsIndexScan

    fun resetChattingAddressScan() {
        _chattingAddressScan.value = ChattingAddressScanState()
    }

    /**
     * Makes the scanned address at [index] this account's chatting identity. Routes through the
     * normal account-switch machinery (see [WalletManager.switchChattingAddress]) and then
     * refreshes every piece of derived state a real account switch would: address, name, saved
     * accounts, balance, spending address, and push registration for the new identity.
     */
    fun switchChattingAddress(index: Int, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            try {
                val previousAddress = walletManager.getAddress()
                val newAddress = walletService.switchChattingAddress(index)
                // the same account, at a new address: what it owes moves with it
                if (newAddress != previousAddress) accountBackupStatus.moveStatus(previousAddress, newAddress)
                _address.value = newAddress
                _accountName.value = walletManager.getAccountName()
                _accounts.value = walletManager.getAllAccounts()
                refreshBalance()
                refreshSpendingAddress()
                pushRegistrationManager.registerAsync()
                resetChattingAddressScan()
                // the carried spending chain is swept again in the background (iOS 1c54aa68, audit 2026-12-10-2 M3)
                if (newAddress != previousAddress) discoverSpendingAddresses(newAddress) {}
                onResult(true)
            } catch (e: Exception) {
                android.util.Log.e("WalletViewModel", "Chatting-address switch failed", e)
                onResult(false)
            }
        }
    }

    /** BIP39 English wordlist (2048 words) for the in-app import keyboard's autocomplete. */
    val bip39Words: List<String> by lazy { walletManager.bip39WordList() }

    /**
     * Sends Kaspa to a given address (from the identity address). [manualUtxos] threads through
     * coin control the same way [withdrawFromSpendingAddress] already does for spending-chain
     * addresses - see [SpendingAddressSendFlow]'s shared coin-control UI.
     */
    fun onSendClicked(
        sendId: String,
        address: String,
        amountSompi: Long,
        feeRateOverride: Long? = null,
        manualUtxos: List<UtxoEntry>? = null,
        /** Flat extra over the base fee, as in [withdrawFromSpendingAddress]. */
        extraFeeSompi: Long = 0L,
        /** The fee the Review showed, as in [withdrawFromSpendingAddress]. */
        expectedFeeSompi: Long? = null,
    ) {
        sends.start(sendId)
        // The account this send is made from, taken at the tap (audit A2): it pays, signs and
        // files the send, whichever account is active when the submit returns.
        val owner = runCatching { walletManager.getAddress() }.getOrNull()
        // Off the main thread: the key derivation and signing would freeze the screen.
        viewModelScope.launch(Dispatchers.Default) {
            // No coinbase and no unconfirmed coins from the chatting address (iOS sendWithdrawal).
            // The key is read inside the try: a failure there ends the send as failed instead of
            // crashing the app with it left in flight.
            val result = try {
                if (owner == null) throw IllegalStateException("No active account")
                val key = walletManager.getPrivateKeyBytes()
                if (!com.kachat.app.util.AccountKey.belongsTo(key, owner)) throw com.kachat.app.services.SendAccountChangedException()
                walletEngine.sendKaspa(
                    address, amountSompi, feeRateOverride = feeRateOverride, manualUtxos = manualUtxos, extraFeeSompi = extraFeeSompi,
                    excludeCoinbase = true, confirmedOnly = true, expectedFeeSompi = expectedFeeSompi,
                    fromAddress = owner, signingPrivateKey = key,
                    // watched until it's in a block (iOS 47463893 `sendWithdrawal` -> `SlowSends.watch`)
                    slowSend = com.kachat.app.services.SlowSendWatch(owner = owner),
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            // Paying B from the chatting address watches B from now on and files the send in the
            // chat with B, as iOS's payment sync does for any outgoing transfer (iOS 1eb4708,
            // NO_HANDSHAKE_MESSAGING.md section 4). Before the send is reported done, so the
            // chat is there when the sheet closes.
            result.getOrNull()?.let { txId ->
                runCatching { chatRepository.recordPlainSendFromChattingAddress(address, txId, amountSompi, owner = owner) }
                    .onFailure { android.util.Log.w("WalletViewModel", "Could not record the send in a chat", it) }
            }
            sends.finish(sendId, result)

            if (result.isSuccess) {
                refreshBalance()
            }
        }
    }

    fun getActiveMnemonic(): String? = walletManager.getActiveMnemonic()
    fun getActivePassphrase(): String? = walletManager.getActivePassphrase()
    fun getPrivateKeyHex(): String = walletManager.getPrivateKeyHex()

    /** Hex-encoded private key for one spending-chain address — powers the per-address "Export" screen. */
    fun getSpendingPrivateKeyHex(index: Int): String = walletManager.getSpendingPrivateKeyHex(index)

    fun getSpendingUtxoLabels(address: String): Map<String, String> = walletManager.getSpendingUtxoLabels(address)

    fun setSpendingUtxoLabel(address: String, outpointKey: String, label: String?) {
        walletManager.setSpendingUtxoLabel(address, outpointKey, label)
    }

    /** What a typed name points to on every service, .kachat first - the primary answer and the
     *  "Other domains" (iOS 6ac48a7). */
    suspend fun resolveEverywhere(input: String): List<com.kachat.app.services.NameResolution> =
        runCatching { nameServices.resolveEverywhere(input) }.getOrDefault(emptyList())

    /** Epoch millis this account was first added to this device, or null for one added before
     *  that started being recorded. See [WalletManager.accountAddedAt]. */
    fun accountAddedAt(address: String): Long? = walletManager.accountAddedAt(address)

    // -------------------------------------------------------------------------
    // The "Contains username" tags on the Manage Addresses list.
    // -------------------------------------------------------------------------

    /** The registry's revision where it's live, so Profile's Your Domains count reloads when a
     *  registration, sale or transfer lands; a flat 0 where it isn't launched (iOS 10e4a1a). */
    val kachatRegistryRevision: StateFlow<Int> =
        if (com.kachat.app.services.kachatnames.KachatNamesService.isLaunched) kachatRegistry.get().revision
        else MutableStateFlow(0)

    /**
     * The account's .kachat names for Profile's Your Domains count - the same set its .kachat tab
     * lists (active and in grace, registry heldNames; a lapsed one isn't yours any more). [update]
     * gets the count, then again whenever one of them lapses while Profile is open. 0 where the
     * registry isn't launched; nothing when the lookup failed, so the caller keeps what it had
     * (iOS 10e4a1a, aa36d2a loadKachatOwnedCount).
     */
    suspend fun watchKachatOwnedCount(address: String, update: (Int) -> Unit) {
        if (!com.kachat.app.services.kachatnames.KachatNamesService.isLaunched) { update(0); return }
        val key = com.kachat.app.services.kachatnames.KachatNamesRegistry.keyOf(address) ?: run { update(0); return }
        val registry = kachatRegistry.get()
        val names = try {
            registry.refreshIfStale(maxAgeMs = 300_000)
            registry.heldNames(key)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        update(names.size)
        // and one that lapses while Profile is open comes off the count right then
        registry.dropLapsed(names) { update(it.size) }
    }

    private val _domainOwningAddresses = MutableStateFlow<Set<String>>(emptySet())
    val domainOwningAddresses: StateFlow<Set<String>> = _domainOwningAddresses.asStateFlow()

    /** Addresses in the Manage Addresses list that hold a .kachat name (where the registry is
     *  launched - iOS 881ada6; .kachat only since 2026-11-23) — batched lookups fired AFTER the
     *  rows are already visible, so tags fill in without blocking. */
    private fun refreshDomainOwningAddresses(addresses: List<String>) {
        if (addresses.isEmpty()) return
        val owner = walletManager.getActiveAccount()?.address ?: return
        val launched = com.kachat.app.services.kachatnames.KachatNamesService.isLaunched
        if (!launched) _domainOwningAddresses.value = emptySet()
        viewModelScope.launch {
            // a names read that didn't complete says nothing about which addresses hold a name
            // (iOS 46bde0ad `readOwnersOfNames`, audit 2026-12-01-3 S2)
            val read = if (!launched) {
                com.kachat.app.services.kachatnames.KachatNamesRegistry.NameOwnersRead(emptySet(), complete = true)
            } else try {
                kachatRegistry.get().readOwnersOfNames(addresses)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                com.kachat.app.services.kachatnames.KachatNamesRegistry.NameOwnersRead(emptySet(), complete = false)
            }
            if (walletManager.getActiveAccount()?.address != owner) return@launch
            if (launched) _domainOwningAddresses.value = read.owners
            // one K hid by itself that holds a username now is back on the list, as Kaspa landing on it does (iOS 47463893)
            val ownersLower = read.owners.map { it.lowercase() }.toSet()
            val auto = walletManager.autoHiddenIndices(owner)
            val back = _manageAddressesRaw.value.filter { it.hidden && it.index in auto && it.address.lowercase() in ownersLower }
            for (entry in back) {
                walletService.setSpendingAddressHidden(entry.index, false)
                if (walletManager.getActiveAccount()?.address != owner) return@launch
            }
            if (back.isNotEmpty() && manageAddressesOwner == owner.lowercase()) {
                val indices = back.map { it.index }.toSet()
                _manageAddressesRaw.value = _manageAddressesRaw.value.map { if (it.index in indices) it.copy(hidden = false) else it }
            }
            // The one-time tidy, once balances, uses and names are known (owner, 2026-12-01).
            // An incomplete names read leaves it for a later load, not marked done (S2).
            if (read.complete && walletManager.needsEmptyUsedAddressCleanup(owner)) {
                hideEmptyUsedAddressesOnce(owner, read.owners.map { it.lowercase() }.toSet())
            }
        }
    }

    /**
     * Once per account (iOS 46bde0ad ManageAddressesView `hideEmptyUsedAddressesOnce`, owner
     * 2026-12-01: "It should only add an address to my list if I explicitly added one"): the shown
     * addresses K had added by itself (old send change, old requests) that are used and now empty
     * are hidden. Kept: the primary, Tips From, anything holding or listed for kUSDT and an address
     * holding a .kachat name. It waits for a load where every shown row's use and balance is known
     * live, and reads the candidates' coins live once more first: when that fails it runs on a
     * later load. Address Visibility brings any back.
     */
    /** What Manage Addresses' Hide Empty Used Addresses did (iOS 01fb2214 `hideEmptyUsed`). */
    sealed class HideEmptyUsed {
        /** No node answered: nothing hidden. */
        data object Unreachable : HideEmptyUsed()
        /** [count] hidden; [checking]: some rows' use or balance wasn't known yet, so they were left. */
        data class Done(val count: Int, val checking: Boolean) : HideEmptyUsed()
    }

    /**
     * Manage Addresses' Address Actions > Hide Empty Used Addresses (iOS 01fb2214, owner 2026-12-15): every used address
     * on the list that holds nothing, at once. Kept: one holding Kaspa, kUSDT or a username, and one whose use or balance
     * isn't known. An empty one on Manage kUSDT's list comes off that list too, as with Hide All. Hidden by K, so Kaspa
     * landing on one later brings it back by itself; Address Visibility brings any back.
     */
    suspend fun hideEmptyUsedAddresses(): HideEmptyUsed? {
        val owner = walletManager.getActiveAccount()?.address ?: return null
        fun stillOwner() = walletManager.getActiveAccount()?.address == owner
        val shown = _manageAddressesRaw.value.filter { !it.hidden && it.balanceSompi == 0L }
        fun isUnknown(entry: WalletService.SpendingAddressEntry) = entry.balanceUnknown || (!entry.everUsed && !entry.liveChecked)
        val checking = shown.any(::isUnknown)
        var targets = shown.filter { it.everUsed && !isUnknown(it) }
        if (targets.isNotEmpty()) {
            // a node's answer now: the rows may be the saved list's
            val funded = mutableSetOf<String>()
            for (entry in targets) {
                val listed = try {
                    walletEngine.fetchListedUtxosOrThrow(entry.address, nodeOnly = true)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return if (stillOwner()) HideEmptyUsed.Unreachable else null
                }
                if (listed.isNotEmpty()) funded += entry.address.lowercase()
            }
            val named = mutableSetOf<String>()
            named += _domainOwningAddresses.value.map { it.lowercase() }
            if (com.kachat.app.services.kachatnames.KachatNamesService.isLaunched) {
                // a names read that failed for any of them hides nothing: one holding a username could go (iOS 953af3a1,
                // audit 2026-12-21 L-Sends)
                val names = try {
                    kachatRegistry.get().readOwnersOfNames(targets.map { it.address })
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (names == null || !names.complete) return if (stillOwner()) HideEmptyUsed.Unreachable else null
                named += names.owners.map { it.lowercase() }
            }
            val tokens = tokenWallet.get()
            val held = if (targets.any { !it.isQuantum }) try {
                tokens.freshHoldingIndices()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } else emptySet()
            if (!stillOwner()) return null
            val keep = held ?: tokens.possibleHoldingIndices()
            targets = targets.filterNot { it.address.lowercase() in funded || it.address.lowercase() in named || it.index in keep }
            val hiding = targets.map { it.index }.toSet()
            if (hiding.isNotEmpty()) {
                val onKusdtList = tokens.shownEmptyIndices()
                if (onKusdtList.any { it in hiding }) tokens.setShownEmptyIndices(onKusdtList - hiding)
                val waiting = walletManager.waitingReceiveIndices(owner)
                if (waiting.any { it in hiding }) walletManager.setWaitingReceiveIndices(owner, waiting - hiding)
                walletManager.setSpendingAddressesHidden(owner, walletManager.getHiddenSpendingIndices(owner) + hiding)
                walletManager.setAutoHiddenIndices(owner, walletManager.autoHiddenIndices(owner) + hiding)
                if (manageAddressesOwner == owner.lowercase()) {
                    _manageAddressesRaw.value = _manageAddressesRaw.value.map { if (it.index in hiding) it.copy(hidden = true) else it }
                }
            }
        }
        return HideEmptyUsed.Done(targets.size, checking)
    }

    private suspend fun hideEmptyUsedAddressesOnce(owner: String, nameOwners: Set<String>) {
        fun stillOwner() = walletManager.getActiveAccount()?.address == owner
        if (manageAddressesOwner != owner.lowercase()) return
        val shown = _manageAddressesRaw.value.filter { !it.hidden }
        // every shown row's use and balance known, else a later load does it (offline, a probe
        // that failed, the saved list)
        if (shown.isEmpty() || shown.any { !it.liveChecked || it.balanceUnknown }) return
        val candidates = shown.filter { it.everUsed && it.balanceSompi == 0L && it.address.lowercase() !in nameOwners }
        if (candidates.isEmpty()) {
            walletManager.hideEmptyUsedAddressesOnce(owner, emptySet(), emptySet())
            return
        }
        // a live read: the rows' balances may lag what just arrived. A node's answer: the REST API alone can lag a new
        // coin, and this hides for good (iOS 7612c310, audit 2026-12-08-6 L16)
        val funded = mutableSetOf<Int>()
        for (entry in candidates) {
            val listed = try {
                walletEngine.fetchListedUtxosOrThrow(entry.address, nodeOnly = true)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                return
            }
            if (listed.isNotEmpty()) funded += entry.index
        }
        if (!stillOwner()) return
        val tokens = tokenWallet.get()
        val held = try {
            tokens.freshHoldingIndices()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (!stillOwner()) return
        val keep = tokens.listedSpendingIndices().toMutableSet()
        keep += held ?: tokens.possibleHoldingIndices()
        try {
            settings.kaPostsTipSourceIndex(owner).first()?.let { keep += it }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (!stillOwner()) return
        val empty = candidates.map { it.index }.filterNot { it in funded }.toSet()
        val hidden = walletManager.hideEmptyUsedAddressesOnce(owner, empty, keep)
        if (hidden.isEmpty() || !stillOwner() || manageAddressesOwner != owner.lowercase()) return
        _manageAddressesRaw.value = _manageAddressesRaw.value.map { if (it.index in hidden) it.copy(hidden = true) else it }
    }

    val kaspaExplorer: StateFlow<com.kachat.app.models.KaspaExplorer> = settings.kaspaExplorer
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), com.kachat.app.models.KaspaExplorer.default)

    /** Settings > Customization > Currency — lowercase ISO 4217 code (e.g. "usd", "eur"). Global,
     *  not per-account (see [AppSettingsRepository.currency]). */
    val currency: StateFlow<String> = settings.currency
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "usd")

    fun setCurrency(code: String) {
        viewModelScope.launch { settings.setCurrency(code) }
    }

    /** Settings > Appearance > Theme (iOS 63daa3ed `AppAppearance`): System by default. Eagerly, so
     *  the theme never waits on a screen subscribing to it. */
    val appearance: StateFlow<com.kachat.app.models.AppAppearance> = settings.appearance
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.kachat.app.models.AppAppearance.SYSTEM)

    fun setAppearance(appearance: com.kachat.app.models.AppAppearance) {
        viewModelScope.launch { settings.setAppearance(appearance) }
    }

    /** Settings > Security — whether viewing the seed phrase requires device authentication first. */
    val biometricSeedPhraseEnabled: StateFlow<Boolean> = settings.biometricSeedPhraseEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), true)

    fun setBiometricSeedPhraseEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBiometricSeedPhraseEnabled(enabled) }
    }

    /** Settings > Security — whether unlocking a saved account after logout requires device authentication first. */
    // Starts true until the setting is read, so a lock that is on can't be skipped by a quick tap.
    val biometricAccountLoginEnabled: StateFlow<Boolean> = settings.biometricAccountLoginEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), true)

    fun setBiometricAccountLoginEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBiometricAccountLoginEnabled(enabled) }
    }

    /** Settings > Security — whether the "Export" button on a spending address's own screen requires device authentication first. */
    val biometricSpendingKeyEnabled: StateFlow<Boolean> = settings.biometricSpendingKeyEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), true)

    fun setBiometricSpendingKeyEnabled(enabled: Boolean) {
        viewModelScope.launch { settings.setBiometricSpendingKeyEnabled(enabled) }
    }

    /** True while an auto-presented onboarding run (create or import) hasn't reached the wizard's
     *  Finish — MainShell re-presents the FULL guide at next launch until it does. null while
     *  DataStore loads (don't re-present on an unknown value). */
    val onboardingWizardPending: StateFlow<Boolean?> = settings.onboardingWizardPending
        .map { it as Boolean? }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    /** Stamped when the guide auto-presents for an onboarding run. */
    fun markOnboardingWizardPending() {
        viewModelScope.launch { settings.markOnboardingWizardPending() }
    }

    /** Only the wizard's Finish button clears the marker. */
    fun clearOnboardingWizardPending() {
        viewModelScope.launch { settings.clearOnboardingWizardPending() }
    }

    /**
     * Settings > Customization — whether the "Setup Guide" re-entry points (the Profile screen's
     * "Welcome Guide" row, the "Edit KNS Profile" screen's "Setup Guide" section) are shown.
     * Scoped to the currently active account's address (see [AppSettingsRepository.showSetupGuides]),
     * so it re-derives whenever [address] changes rather than sticking to whichever account was
     * active when this StateFlow was first collected.
     */
    val showSetupGuides: StateFlow<Boolean> = address
        .flatMapLatest { addr -> if (addr != null) settings.showSetupGuides(addr) else flowOf(true) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), true)

    fun setShowSetupGuides(enabled: Boolean) {
        val addr = _address.value ?: return
        viewModelScope.launch { settings.setShowSetupGuides(addr, enabled) }
    }
}

/** Whether Discover's progress shows now (iOS 01f71184, smoothness audit L4): every new find, else
 *  at most four times a second. */
/**
 * Manage Addresses' Generate recycle pick (iOS `generateNew`): the lowest hidden, live-confirmed,
 * never-used, empty slot of the asked chain, not the primary, not a send's in-flight change, not
 * one whose balance is unknown, and not a slot [taken] elsewhere: a receive address waiting for
 * its first payment or ever handed out, the Receive QR's, a fresh one a screen holds (release
 * audit 2026-11-29 M1, iOS e0ecf6ec). Null: extend the chain. Pure, for tests.
 */
internal fun generateRecyclePick(
    entries: List<com.kachat.app.services.WalletService.SpendingAddressEntry>,
    quantum: Boolean,
    primaryIndex: Int?,
    inFlight: Set<Int>,
    taken: Set<Int>,
    /** Address #1 of an account made here, hidden by K and never seen ([WalletManager.isUnseenFirst], iOS 5.6): the
     *  first one Add Address gives out, kUSDT known or not. Any other first slot, or the primary, never is. */
    unseenFirst: Boolean = false,
    /** kUSDT known for the account: before it, only an unseen Address #1 is recycled (iOS 5.6). */
    mayRecycle: Boolean = true,
): com.kachat.app.services.WalletService.SpendingAddressEntry? =
    entries.sortedBy { it.index }.firstOrNull { entry ->
        val isUnseenFirst = unseenFirst && entry.index == 0
        entry.isQuantum == quantum && (quantum || mayRecycle || isUnseenFirst) &&
            entry.hidden && entry.liveChecked &&
            ((entry.index != primaryIndex && !entry.isCurrent && entry.index != 0) || isUnseenFirst) &&
            entry.balanceSompi == 0L && !entry.balanceUnknown && !entry.everUsed &&
            entry.index !in inFlight && entry.index !in taken
    }

/**
 * Receive's Rule 2 (iOS `lowestUnusedRegularAddress`): the lowest hidden, live-confirmed,
 * never-used, empty regular slot, not the current one, not one whose balance is unknown, and not
 * a slot [taken] elsewhere (release audit 2026-11-29 M1, iOS e0ecf6ec: it was handed out
 * already). Null: a brand-new slot. Pure, for tests.
 */
internal fun receiveRecyclePick(
    entries: List<com.kachat.app.services.WalletService.SpendingAddressEntry>,
    taken: Set<Int>,
    /** Address #1 of an account made here, hidden by K and never seen (iOS 5.6 `isUnseenFirst`): given out first, kUSDT
     *  known or not. Any other first slot, or the current one, never is (iOS `lowestUnusedRegularAddress`). */
    unseenFirst: Boolean = false,
    /** kUSDT known for the account: before it, only an unseen Address #1 is recycled. */
    mayRecycle: Boolean = true,
): Int? =
    entries.sortedBy { it.index }.firstOrNull { entry ->
        val isUnseenFirst = unseenFirst && entry.index == 0
        (mayRecycle || isUnseenFirst) &&
            !entry.isQuantum && entry.hidden && entry.liveChecked && ((!entry.isCurrent && entry.index != 0) || isUnseenFirst) &&
            entry.balanceSompi == 0L && !entry.balanceUnknown && !entry.everUsed && entry.index !in taken
    }?.index

/**
 * Every spending address's Kaspa, hidden ones too, summed without overflowing; null while any of
 * them is unknown (iOS e0ecf6ec `spendingBalanceSompi`, audit 2026-11-29): Manage Addresses' Total
 * and Spending, and Address Visibility's cards, read "--" then, never a partial sum. Pure, for tests.
 */
internal fun knownSpendingSompi(entries: List<com.kachat.app.services.WalletService.SpendingAddressEntry>): Long? {
    if (entries.any { it.balanceUnknown }) return null
    return entries.fold(0L) { sum, entry -> com.kachat.app.services.explorer.ExplorerMath.add(sum, maxOf(0L, entry.balanceSompi)) }
}

/**
 * Whether a live load's answer replaces the address list (release audit 2026-11-29 S1): a list
 * that loaded, or nothing to keep. A failed load ([liveLoaded] false) keeps the rows only when
 * they are the same account's ([listOwner] == [loadOwner]); another account's are never left on
 * screen. Pure, for tests.
 */
internal fun manageAddressesCommitsLive(liveLoaded: Boolean, listEmpty: Boolean, listOwner: String?, loadOwner: String?): Boolean =
    liveLoaded || listEmpty || listOwner == null || !listOwner.equals(loadOwner, ignoreCase = true)

internal fun discoveryProgressShows(foundCount: Int, shownFoundCount: Int?, nowMs: Long, lastShownMs: Long): Boolean =
    foundCount != shownFoundCount || nowMs - lastShownMs >= 250L

/** How a `chat=1` request's send is priced (audit 2026-11-27 A5), as ChatPaymentSender sends it. */
internal object ChatPaymentPricing {
    /** The sealed payload goes only on a payment from the chatting address ([sourceIndex] null):
     *  one From a spending address is a plain transfer, its memo in a separate notice. */
    fun payloadSize(chatPayment: Boolean, sourceIndex: Int?, payloadSize: Int): Int =
        if (chatPayment && sourceIndex != null) 0 else payloadSize
}

/** Where Send Kaspa's reserved Fresh Address is kept, per account (iOS 47463893 `selfSendFresh`). */
private const val SELF_SEND_PREFS = "kachat_self_send_fresh"

/** An owed Discover is running (iOS 5.6 `owesDiscover`): every screen's WalletViewModel signs the account in, one runs it. */
private val owedDiscoverRunning = java.util.concurrent.atomic.AtomicBoolean(false)
