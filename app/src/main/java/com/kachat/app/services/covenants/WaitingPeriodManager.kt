package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.kachat.app.R
import com.kachat.app.models.displayName
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.AddressActivityNotifier
import com.kachat.app.services.ForegroundBeat
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.NetworkService
import com.kachat.app.services.NodePoolManager
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.OutpointReservations
import com.kachat.app.services.PushVaultHooks
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.SendFeeChangedException
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.ui.screens.covenants.WaitingPeriodText
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaUnit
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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.pow

/**
 * What Timed Vaults asks of an Inheritance Vault (iOS 0c5a227d `InheritanceManager.shared`): set by the Inheritance Vaults' own
 * code. Until it is, nothing is refused for it and no note is shown.
 * - [isVaultAddress]: one of the account's Inheritance Vault addresses (a Timed Vault never sends to one).
 * - [refusal]: why no send in K may go to this address (an ended or deleted Inheritance Vault's), or null.
 * - [depositNote]: what the Review of a send to one of its addresses says (its own date), or null.
 * - [isExpected]: a Timed Vault withdrawal is on its way to one of them (neither kind is deleted meanwhile).
 */
object VaultInheritanceHooks {
    @Volatile var isVaultAddress: (String) -> Boolean = { false }
    @Volatile var refusal: (String) -> String? = { null }
    @Volatile var depositNote: (String) -> String? = { null }
}

/** One line of Vault Addresses (iOS `VaultAddressLine`): Timed Vaults' and Inheritance Vaults'. */
data class VaultAddressLine(
    /** Lowercased. */
    val address: String,
    val title: String,
    /** Null: nothing to say about it. */
    val state: State?,
) {
    enum class State { USED, CURRENT, UNUSED, ON_HOLD, SAFE }
}

/**
 * This account's Timed Vaults (Wallet > Covenants; iOS 0c5a227d `WaitingPeriodManager`, the type keeps Waiting Period's name):
 * what each holds, and the withdrawals on hold. Each vault is a chain of addresses, one for every spend, and its Kaspa moves
 * along it ([WaitingPeriod]). Everything comes back from the words and any full node's UTXO set: the addresses are worked out
 * from them, and the vaults are found by their backup coins ([VaultData], [VaultMarker]).
 *
 * Everything here runs one at a time on its own dispatcher (iOS's `@MainActor`); the flows can be read anywhere. The suspend
 * functions can be called from any dispatcher.
 */
@Singleton
class WaitingPeriodManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val settings: AppSettingsRepository,
    private val notificationHelper: NotificationHelper,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    private val walletService: dagger.Lazy<WalletService>,
    private val chatRepository: dagger.Lazy<ChatRepository>,
    private val nodePoolManager: dagger.Lazy<NodePoolManager>,
    private val networkService: dagger.Lazy<NetworkService>,
    private val pushRegistration: dagger.Lazy<com.kachat.app.services.PushRegistrationManager>,
    private val walletEngine: dagger.Lazy<com.kachat.app.services.KaspaWalletEngine>,
) {
    /** One thing at a time, as iOS's main actor: a suspension lets another in, as there. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val actor = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + actor + StartupSafety.logOnlyHandler(TAG))

    private val prefs by lazy { CovenantStore.prefs(context) }
    /** What this phone did with a vault ([VaultSpends]). */
    private val spends by lazy { VaultSpends.prefs(context) }
    private val reminders = WaitingPeriodReminders(context)

    // What the screens draw

    private val _vaults = MutableStateFlow<List<VaultID>>(emptyList())

    /** The vaults, shortest wait first: one list (owner, 2026-12-16; Open and Closed for a day before). */
    val vaultsFlow: StateFlow<List<VaultID>> = _vaults.asStateFlow()
    private var vaults: List<VaultID>
        get() = _vaults.value
        set(value) { _vaults.value = value }

    private val _balances = MutableStateFlow<Map<VaultID, Long>>(emptyMap())

    /** What each holds, on hold left out; none until read. */
    val balancesFlow: StateFlow<Map<VaultID, Long>> = _balances.asStateFlow()
    private var balances: Map<VaultID, Long>
        get() = _balances.value
        set(value) { _balances.value = value }

    private val _holds = MutableStateFlow<List<WaitingPeriodHold>>(emptyList())
    val holdsFlow: StateFlow<List<WaitingPeriodHold>> = _holds.asStateFlow()
    private var holds: List<WaitingPeriodHold>
        get() = _holds.value
        set(value) { _holds.value = value }

    private val _onSafe = MutableStateFlow(0L)

    /** What the Safe Addresses hold, kept across launches: after a sweep the vault reads 0, and where it went has to show
     *  (audit 2026-12-17). */
    val onSafeFlow: StateFlow<Long> = _onSafe.asStateFlow()
    private var onSafe: Long
        get() = _onSafe.value
        set(value) { _onSafe.value = value }
    private var isSafeRead = false

    /** Timed Vaults is on screen: the Kaspa Is on Hold banner has nothing to add, and covered its Back button. */
    val isListShown = MutableStateFlow(false)

    private var unreadableHolds: List<com.google.gson.JsonElement> = emptyList()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())

    /** Being cancelled or pushed through, by their txId. */
    val busyFlow: StateFlow<Set<String>> = _busy.asStateFlow()
    private var busy: Set<String>
        get() = _busy.value
        set(value) { _busy.value = value }

    private val _needsBackup = MutableStateFlow(false)

    /** Part of the backup (a marker or a data coin) isn't on chain: the account's words alone wouldn't bring every vault back.
     *  Never paid for by itself (owner, 2026-12-15): Back Up Again asks. */
    val needsBackupFlow: StateFlow<Boolean> = _needsBackup.asStateFlow()
    private var needsBackup: Boolean
        get() = _needsBackup.value
        set(value) { _needsBackup.value = value }

    private val _isBackupGone = MutableStateFlow(false)

    /** None of a setup's data coins is on chain any more: reset on another phone, or spent by someone with the words. It says
     *  to reset here too (audit 2026-12-16 VA-3). */
    val isBackupGoneFlow: StateFlow<Boolean> = _isBackupGone.asStateFlow()
    private var isBackupGone: Boolean
        get() = _isBackupGone.value
        set(value) { _isBackupGone.value = value }

    private val _retiredSafe = MutableStateFlow<Map<VaultID, Long>>(emptyMap())

    /** What the Safe Addresses of vaults of an earlier setup hold: only their own card can send it on (audit 2026-12-16 VR-7). */
    val retiredSafeFlow: StateFlow<Map<VaultID, Long>> = _retiredSafe.asStateFlow()

    private val _hasLooked = MutableStateFlow(false)

    /** Whether this account's vaults have been looked for on chain: until then an empty list may only be unfound. */
    val hasLookedFlow: StateFlow<Boolean> = _hasLooked.asStateFlow()
    private var hasLooked: Boolean
        get() = _hasLooked.value
        set(value) { _hasLooked.value = value }

    /** How far along each vault's chain is (the rule Kaspa goes to now). Past the last rule once that one has spent. */
    private val _current = MutableStateFlow<Map<String, Int>>(emptyMap())
    private var current: Map<String, Int>
        get() = _current.value
        set(value) { _current.value = value }

    /** Moves whenever a setup is kept or let go of, so whatever reads [hasSetup] or a Trusted Address is drawn again. */
    private val _setupChanges = MutableStateFlow(0)
    val changesFlow: StateFlow<Int> = _setupChanges.asStateFlow()

    private val _titles = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Who each withdrawal is for, by its address, as K names them now ([title]). */
    val titlesFlow: StateFlow<Map<String, String>> = _titles.asStateFlow()

    // What it keeps track of

    /** Deleted for good here: their marker slots are used last, and the ones whose marker isn't back yet ([settleReturns]). */
    private var deleted: MutableSet<Long> = HashSet()
    private var owedMarkers: MutableSet<Long> = HashSet()

    /** Setups with no vault left whose coins aren't all back, and those waiting for their Safe Address to be emptied. */
    private var owedSetups: MutableSet<Int> = HashSet()
    private var safeFirst: MutableSet<Int> = HashSet()

    /** Found by their marker coins, their sends not read from the history yet: how far along they are isn't certain. */
    private var unread: MutableSet<Long> = HashSet()

    /** Marker coins sent or moved and not yet seen on chain, by vault: never twice (owner, 2026-12-15). Kept through a relaunch
     *  ([keepSentAt]), so coins still on their way aren't paid for again (audit 2026-12-17-2). */
    private var markerSentAt: MutableMap<VaultID, Long> = HashMap()
    private var missingMarkers: MutableSet<VaultID> = HashSet()

    /** Data coins sent and not yet seen, by setup * 100 + coin. */
    private var dataSentAt: MutableMap<Int, Long> = HashMap()

    /** What each setup's backup looked like last time. [since]: when a piece was first seen missing, as a moment is only the
     *  network catching up. */
    private class BackupLook(var at: Long = System.currentTimeMillis(), var since: Long? = null, var isGone: Boolean = false, var isSettling: Boolean = false) {
        val isSure: Boolean get() = since?.let { at - it > 60_000L } ?: false
    }

    private var backupLooks: MutableMap<Int, BackupLook> = HashMap()

    /** Setups begun and not finished, since when (seconds): what went out is found again, or comes back (audit 2026-12-16 VA-4). */
    private var unfinished: MutableMap<String, Double> = HashMap()

    /** Of [owedSetups], the ones never finished: their notice says so. */
    private var stopped: MutableSet<Int> = HashSet()

    /** The setup's screen is up: an unfinished one isn't taken back under it. */
    @Volatile var isSettingUp = false
    private var isLookingThrough = false

    /** Marker coins that read as vaults and weren't, and when that was seen: a stranger's. */
    private val notVaults = HashMap<Long, Long>()

    /** The account's vault read back from its data coins, at most every few minutes while there's none on this phone. */
    private var restoreLook = VaultLook()

    /** Being settled, marked: one pass at a time, or two would pay for the same coin. */
    private var isSettling = false
    private var isMarking = false

    /** An action's Review was swiped and its transactions are going out: nothing else touches its coins meanwhile. */
    @Volatile var isActing = false
        private set

    /** The last histories read, by vault, for drawing at once. */
    private val histories = HashMap<VaultID, List<VaultMove>>()

    private var account: String? = null

    /** Worked out once, off this thread: a chain is a thousand addresses. */
    private val chains = java.util.concurrent.ConcurrentHashMap<VaultID, List<WaitingPeriod>>()

    /** Each vault's own and hold scripts ([isOwn]). */
    private val ownScripts = java.util.concurrent.ConcurrentHashMap<VaultID, Set<String>>()
    private val chainTasks = HashMap<VaultID, Deferred<List<WaitingPeriod>>>()

    /** The rules' coins as last seen ("txid:index" and the rule they're under). */
    private var seenCoins: Map<String, String> = emptyMap()

    /** Every address Kaspa was ever put on, for histories ([OwnCovenants]). */
    private var ruleAddresses: Set<String> = emptySet()
        set(value) {
            field = value
            OwnCovenants.setRules(value)
        }
    private val spentHere = HashSet<String>()

    /** Coins at a hold address that didn't come from the vault: a stranger's, never a withdrawal (iOS 75f61141, audit 2026-12-20). */
    private val notHolds = HashSet<String>()
    private val originRead = HashSet<String>()

    /** Put Backs and moves made here: what they left at an older address walks on to the current one with no bell row. */
    private val ownWalks = HashSet<String>()

    /** When coins were moved on from here: still listed minutes later, they weren't. */
    private val movedAt = HashMap<String, Long>()
    /** When each vault's Kaspa was last said to be moving from elsewhere ([warnMoving]). */
    private val movingToldAt = HashMap<VaultID, Long>()

    /** Coins spent by someone else, kept until the spend is found ("vault:index:txid:n", since when), and rules still to be read
     *  ("vault:index"). A thief's send must never go unseen because one read was early or failed (audit 2026-12-04 H4). */
    private val lookUp = LinkedHashMap<String, Long>()

    /** When each was last asked about, so one that can't be answered isn't asked on every beat (audit 2026-12-16 BAT-5). */
    private val lookUpTriedAt = HashMap<String, Long>()

    /** Holds whose coin a node's answer didn't have, by txid, and since when (audit 2026-12-17-2). */
    private val absentSince = HashMap<String, Long>()

    /** The last address [discover] read for each vault: it goes on from there. */
    private val discovered = HashMap<VaultID, Int>()
    private val followedAt = HashMap<VaultID, Long>()

    /** When the transaction that started a hold was last looked for. */
    private val startReadAt = HashMap<String, Long>()

    /** When a vault that reads as empty was last looked through, all 1,000 addresses. */
    private val lookedThroughAt = HashMap<VaultID, Long>()
    private var fundsCheckedAt: Long? = null

    /** How long a fee waits, as a node last said it ([networkRate]). */
    private var market: Pair<Double, Long>? = null

    /** Vaults whose whole backup has been seen on chain: the only ones that take Kaspa in (2026-12-17). */
    private val backedUp = HashSet<Long>()
    private val reminded = HashSet<String>()
    private var runningFor: String? = null

    /** When [runNow] last began ([dueOnBeat]). */
    private var lastRunAt: Long? = null
    private var loop: Job? = null

    /** Their wake-up is running now: its reminder isn't cancelled or replaced from inside itself. */
    private val wakingUp = HashSet<String>()

    /** A payment to a temporary address that went out and isn't there yet. [txId] null when the network gave no answer. */
    private class Funding(var txId: String?, val sompi: Long, val at: Long)

    /** By temporary address, Inheritance Vaults' too ([pay]): a busy network can take minutes, and a try again must wait for the
     *  same payment, never make a second one (audit 2026-12-17 T-A). */
    private val fundings = HashMap<String, Funding>()

    /** Every address of a deleted vault that was ever handed out: nothing finds Kaspa sent there again (audit 2026-12-17 V3). */
    private val goneAddresses: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    init {
        // Log Out, a switch and Delete Account: nothing of the account left stays in memory
        scope.launch { walletManager.signedInAddressFlow.collect { load() } }
        scope.launch { _holds.collect { nameAll(it) } }
        PushVaultHooks.addresses = { pushAddresses() }
        PushVaultHooks.isQuietReceive = { QuietReceives.contains(context, it) }
    }

    private suspend fun <T> onActor(block: suspend () -> T): T = withContext(actor) { block() }

    private fun now(): Long = System.currentTimeMillis()

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value

    // The account they belong to

    /** The account left, or was deleted: nothing of it stays to be written back. */
    fun reset() {
        scope.launch {
            account = null
            loop?.cancel()
            loop = null
            clear()
        }
    }

    private fun clear() {
        chainTasks.values.forEach { it.cancel() }
        chains.clear()
        ownScripts.clear()
        chainTasks.clear()
        balances = emptyMap()
        onSafe = 0L
        isSafeRead = false
        busy = emptySet()
        spentHere.clear()
        movedAt.clear()
        movingToldAt.clear()
        followedAt.clear()
        startReadAt.clear()
        reminded.clear()
        vaults = emptyList()
        deleted = HashSet()
        owedMarkers = HashSet()
        owedSetups = HashSet()
        safeFirst = HashSet()
        unread = HashSet()
        histories.clear()
        markerSentAt = HashMap()
        backupLooks = HashMap()
        dataSentAt = HashMap()
        needsBackup = false
        isBackupGone = false
        _retiredSafe.value = emptyMap()
        missingMarkers = HashSet()
        unfinished = HashMap()
        stopped = HashSet()
        fundings.clear()
        goneAddresses.clear()
        lookedThroughAt.clear()
        fundsCheckedAt = null
        lastRunAt = null
        market = null
        backedUp.clear()
        notVaults.clear()
        lookUpTriedAt.clear()
        absentSince.clear()
        discovered.clear()
        // signed in again, it looks at once
        restoreLook = VaultLook()
        hasLooked = false
        isActing = false
        holds = emptyList()
        unreadableHolds = emptyList()
        seenCoins = emptyMap()
        ruleAddresses = emptySet()
        lookUp.clear()
        current = emptyMap()
        _titles.value = emptyMap()
    }

    /** This account's own, read again after a switch. Called on the actor. */
    private fun load() {
        val now = signedIn()
        if (now == account) return
        clear()
        loop?.cancel()
        loop = null
        account = now
        if (now == null) return
        val blob = prefs.getString(CovenantStore.vaults(now), null)
        val saved = blob?.let { runCatching { JSONObject(it) }.getOrNull() }
        // one that can't be read is kept aside, never lost to the next save; the vaults are found again by their marker coins
        // ([checkBackup], audit 2026-12-16 VA-7)
        if (blob != null && saved == null) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(CovenantStore.vaults(now))
            if (!prefs.contains(aside)) prefs.edit().putString(aside, blob).apply()
        }
        if (saved != null) {
            // field by field: one a later or earlier K doesn't write never loses the list of vaults (audit 2026-12-16 VA-7)
            fun longs(name: String): List<Long> = saved.optJSONArray(name)?.let { a -> (0 until a.length()).mapNotNull { a.optLong(it).takeIf { _ -> !a.isNull(it) } } }.orEmpty()
            fun ints(name: String): List<Int> = longs(name).map { it.toInt() }
            vaults = (longs("open") + longs("closed")).toSet().map { VaultID(it) }.filter { it.isValid }.sorted()
            deleted = longs("deleted").toHashSet()
            owedMarkers = longs("owedMarkers").toHashSet()
            owedSetups = ints("owedSetups").toHashSet()
            safeFirst = ints("safeFirst").toHashSet()
            unread = longs("unread").toHashSet()
            saved.optJSONObject("unfinished")?.let { o -> o.keys().forEach { unfinished[it] = o.optDouble(it) } }
            stopped = ints("stopped").toHashSet()
            saved.optJSONObject("fundings")?.let { o ->
                o.keys().forEach { key ->
                    val f = o.optJSONObject(key) ?: return@forEach
                    fundings[key] = Funding(f.optString("txId").takeIf { f.has("txId") && !f.isNull("txId") && it.isNotEmpty() }, f.optLong("sompi"), f.optLong("at"))
                }
            }
            saved.optJSONArray("gone")?.let { a -> (0 until a.length()).forEach { goneAddresses += a.optString(it) } }
        }
        // entry by entry: one hold this build can't read no longer empties the list for the next save (audit 2026-12-10-3 M1)
        val read = WaitingPeriodStorage.readHolds(prefs.getString(CovenantStore.holds(now), null))
        holds = read.items
        unreadableHolds = read.unreadable
        onSafe = prefs.getString(CovenantStore.onSafe(now), null)?.toLongOrNull() ?: 0L
        ruleAddresses = KaspaGiftStorage.decodeNames(prefs.getString(CovenantStore.addresses(now), null)).toSet()
        seenCoins = WaitingPeriodStorage.decodeTexts(prefs.getString(CovenantStore.coins(now), null))
        current = WaitingPeriodStorage.decodeNumbers(prefs.getString(CovenantStore.current(now), null)).mapValues { it.value.toInt() }
        lookUp.putAll(WaitingPeriodStorage.decodeNumbers(prefs.getString(CovenantStore.lookUp(now), null)))
        WaitingPeriodStorage.decodeNumbers(prefs.getString(CovenantStore.sentAt(now), null)).forEach { (key, at) ->
            if (now() - at >= DAY) return@forEach
            if (key.startsWith("m")) key.drop(1).toLongOrNull()?.let { markerSentAt[VaultID(it)] = at }
            else if (key.startsWith("d")) key.drop(1).toIntOrNull()?.let { dataSentAt[it] = at }
        }
        // a vault of earlier contracts: not read any more. And every send still refuses their deleted
        // vaults' addresses and every address their vaults used, read before the old record goes (iOS 953af3a1, audit 2026-12-21
        // L-Vaults)
        if (!prefs.getBoolean(CovenantStore.retired(now), false)) {
            val oldRecords = listOf("vaults_v5_", "vaults_v4_").mapNotNull { prefs.getString(it + now.lowercase(), null) }
            if (oldRecords.isNotEmpty()) {
                for (record in oldRecords) runCatching { JSONObject(record).optJSONArray("gone") }.getOrNull()?.let { a ->
                    (0 until a.length()).forEach { i -> a.optString(i).takeIf { it.isNotEmpty() }?.let { goneAddresses += it.lowercase() } }
                }
                // nothing of the 2026-12-31 contracts has run here yet: every rule address kept is the old ones'
                goneAddresses += ruleAddresses
                prefs.edit().putBoolean(CovenantStore.retired(now), true).apply()
                save()
            } else {
                scope.launch { retireOldRuleAddresses(now) }
            }
        }
        // nor "Your send can leave now" for a withdrawal K has no contract for any more (iOS 734f65fe, audit 2026-12-31)
        for (key in listOf("vault_holds_v5_", "vault_holds_v4_")) {
            val saved = prefs.getString(key + now.lowercase(), null) ?: continue
            WaitingPeriodStorage.readHolds(saved).items.forEach { forgetReminder(it.txId) }
        }
        val old = CovenantStore.oldWaitingKeys(now).filter { prefs.contains(it) }
        if (old.isNotEmpty()) prefs.edit().apply { old.forEach { remove(it) } }.apply()
        VaultRecovery.dropOld(prefs, now)
        if (holds.any { it.vault == null && it.outcome == null }) {
            holds.filter { it.vault == null && it.outcome == null }.forEach { forgetReminder(it.txId) }
            holds = holds.filterNot { it.vault == null && it.outcome == null }
            save()
        }
        spentHere.addAll(holds.filter { it.end == null }.flatMap { it.spent.orEmpty() })
    }

    /** An earlier build already dropped the old record: the rule addresses kept that none of this phone's vaults has are
     *  the old contracts' (iOS 953af3a1, audit 2026-12-21 L-Vaults). Their deleted vaults' list went with that record. */
    private suspend fun retireOldRuleAddresses(owner: String) {
        // what was kept before anything is waited for: a vault added from another phone meanwhile never has its addresses refused
        val kept = ruleAddresses
        val own = HashSet<String>()
        for (vault in vaults) {
            val rules = chain(vault)
            // a chain that can't be worked out now: tried again at the next load, never a live vault's address refused
            if (owner != account || rules.isEmpty()) return
            for (rule in rules) own += listOf(rule.address, rule.holdAddress, rule.safeAddress).map { it.lowercase() }
        }
        if (owner != account) return
        goneAddresses += kept - own
        prefs.edit().putBoolean(CovenantStore.retired(owner), true).apply()
        save()
    }

    private val all: List<VaultID> get() = vaults

    /** The setup in use (its Recovery Phrase and Trusted Address): 0 for the first, one more after every reset. */
    val generation: Int get() = account?.let { VaultRecovery.generation(prefs, it) } ?: 0
    private fun keys(generation: Int): VaultRecovery.Keys? = account?.let { VaultRecovery.setups(prefs, it)[generation] }

    /** Of a setup before the one in use: its Recovery Phrase was let go of, so only its Trusted Address is offered. */
    fun isRetired(vault: VaultID): Boolean = vault.generation != generation

    /** One vault's rules; empty without the words. On the actor. */
    private suspend fun chain(vault: VaultID): List<WaitingPeriod> {
        load()
        chains[vault]?.let { return it }
        // a vault is made with the Recovery Phrase's public key ([VaultRecovery]): none, no vault
        val owner = account ?: return emptyList()
        if (!vault.isValid) return emptyList()
        val keys = keys(vault.generation) ?: return emptyList()
        val task = chainTasks[vault] ?: scope.async(Dispatchers.Default) {
            val root = CovenantKeys.root(walletManager, owner) ?: return@async emptyList<WaitingPeriod>()
            WaitingPeriod.chain(root, vault, keys.recovery, keys.safe, keys.trusted)
        }.also { chainTasks[vault] = it }
        val made = try {
            task.await()
        } catch (e: CancellationException) {
            kotlinx.coroutines.currentCoroutineContext().let { if (!it.isActive) throw e }
            emptyList()
        }
        if (owner != account || made.isEmpty()) return emptyList()
        chains[vault] = made
        chainTasks.remove(vault)
        // the push service can be told its addresses only now (audit 2026-12-16 BAT-3)
        if (vault in vaults) pushRegistration.get().registerAsync()
        return made
    }

    private fun currentIndex(vault: VaultID): Int = minOf(current["${vault.raw}"] ?: 0, WaitingPeriod.CHAIN_LENGTH - 1)

    /** The addresses a vault's chain has left, the one Kaspa goes to now included (owner, 2026-12-14): 0 once its last has sent
     *  something, which put that one's key on chain. Nothing more can go in then; what's there is swept. */
    fun addressesLeft(vault: VaultID): Int = maxOf(0, WaitingPeriod.CHAIN_LENGTH - (current["${vault.raw}"] ?: 0))

    /** [addressesLeft] for every vault, as a flow, for the screens. */
    val currentFlow: StateFlow<Map<String, Int>> = _current.asStateFlow()

    private fun advance(vault: VaultID, index: Int) {
        if (index <= currentIndex(vault)) return
        current = current + ("${vault.raw}" to index)
        save()
        // the push service watches the vault's current rule (`vault_addresses`): it moved on
        pushRegistration.get().registerAsync()
    }

    /** Where Kaspa can be put in a vault now ([depositAddress]). */
    sealed class Deposit {
        data class Address(val address: String) : Deposit()
        object SignedOut : Deposit()

        /** How far along the rule is couldn't be found out: no address is better than one whose key has been shown. */
        object Unreachable : Deposit()

        /** Every address of its chain has sent: the last one's key has been shown, and there's none after it. */
        object UsedUp : Deposit()

        /** Its backup isn't on chain, so the words alone wouldn't find what's put in (audit 2026-12-16 VA-14). */
        object NotBackedUp : Deposit()

        /** Paid for, and not all of it in a block yet: nothing goes in before it is (2026-12-17). */
        object BackingUp : Deposit()
    }

    /** The address a vault is on now, for its history's card (owner, 2026-12-15): to look at, never handed out from here
     *  ([depositAddress] checks first). Null while a vault found again hasn't had its sends read: it may be further along. */
    fun knownAddress(vault: VaultID): String? {
        if (!isPlaceKnown(vault)) return null
        return chains[vault]?.getOrNull(currentIndex(vault))?.address
    }

    suspend fun currentAddress(vault: VaultID): String? = onActor {
        chain(vault)
        knownAddress(vault)
    }

    /** Whether how far along a vault is can be told: its history read, or Kaspa on it, which sits on the address it's on. */
    private fun isPlaceKnown(vault: VaultID): Boolean = vault.raw !in unread || (balances[vault] ?: 0L) > 0L

    /** Where Kaspa goes under the rule now: an address whose key nobody has seen. */
    suspend fun depositAddress(vault: VaultID): Deposit = onActor {
        load()
        val owner = account ?: return@onActor Deposit.SignedOut
        // how far along it is: just after the words were typed in, or with another phone using it too
        repeat(60) { if (runningFor == owner) delay(250) }
        followedAt.remove(vault)
        runNow()
        val rules = chain(vault)
        if (owner != account || rules.isEmpty()) return@onActor Deposit.SignedOut
        // found again from its marker, its sends not read yet: an address whose key was shown is never handed out
        if (!isPlaceKnown(vault)) return@onActor Deposit.Unreachable
        // the last address's key is on chain and nothing follows it: never handed out again (owner, 2026-12-14)
        if (addressesLeft(vault) == 0) return@onActor Deposit.UsedUp
        // part of its backup seen missing: looked for again now, and nothing is put in until it's there; looked at again after a
        // minute: another phone may have deleted it since (2026-12-17)
        fun isFresh(): Boolean = now() - (backupLooks[vault.generation]?.at ?: 0L) < 60_000L
        if (isUnsafe(vault) || vault.raw !in backedUp || !isFresh()) {
            // a look already under way ([run]'s) is waited for, not taken for none
            repeat(40) { if (isMarking) delay(250) }
            if (owner != account) return@onActor Deposit.SignedOut
            backupLooks[vault.generation]?.at = 0L
            checkBackupNow()
            if (owner != account) return@onActor Deposit.SignedOut
            // still missing, or nobody answered just now
            if (isUnsafe(vault) || backupLooks[vault.generation]?.since != null) return@onActor Deposit.NotBackedUp
            // no look could be had just now (no node answered): said so, never "on its way" (audit 2026-12-17-2)
            if (vault.raw !in backedUp || !isFresh()) return@onActor if (isFresh()) Deposit.BackingUp else Deposit.Unreachable
        }
        val address = rules[currentIndex(vault)].address
        // known before anything goes there: its send is never just "Sent"
        if (address.lowercase() !in ruleAddresses) {
            ruleAddresses = ruleAddresses + address.lowercase()
            save()
        }
        Deposit.Address(address)
    }

    private fun isUnsafe(vault: VaultID): Boolean =
        vault in missingMarkers || backupLooks[vault.generation]?.let { it.isGone || it.isSure } ?: false

    /** The "just sent" graces, by account, a day at most (audit 2026-12-17-2). Never while an account is being left. */
    private fun keepSentAt() {
        val owner = account ?: return
        if (owner != signedIn()) return
        val now = now()
        val all = HashMap<String, Long>()
        for ((vault, at) in markerSentAt) if (now - at < DAY) all["m${vault.raw}"] = at
        for ((index, at) in dataSentAt) if (now - at < DAY) all["d$index"] = at
        prefs.edit().putString(CovenantStore.sentAt(owner), WaitingPeriodStorage.encodeNumbers(all)).apply()
    }

    private fun save() {
        val owner = account ?: return
        val saved = JSONObject().apply {
            put("open", JSONArray(vaults.map { it.raw }))
            put("closed", JSONArray())
            put("deleted", JSONArray(deleted.toList()))
            put("owedMarkers", JSONArray(owedMarkers.toList()))
            put("owedSetups", JSONArray(owedSetups.toList()))
            put("safeFirst", JSONArray(safeFirst.toList()))
            put("unread", JSONArray(unread.toList()))
            put("unfinished", JSONObject().apply { unfinished.forEach { (k, v) -> put(k, v) } })
            put("stopped", JSONArray(stopped.toList()))
            put("fundings", JSONObject().apply {
                fundings.forEach { (k, f) -> put(k, JSONObject().apply { f.txId?.let { put("txId", it) }; put("sompi", f.sompi); put("at", f.at) }) }
            })
            put("gone", JSONArray(goneAddresses.toList()))
        }
        prefs.edit()
            .putString(CovenantStore.vaults(owner), saved.toString())
            .putString(CovenantStore.holds(owner), com.kachat.app.util.SavedJsonList.keeping(WaitingPeriodStorage.encodeHolds(holds), unreadableHolds))
            .putString(CovenantStore.coins(owner), WaitingPeriodStorage.encodeTexts(seenCoins))
            .putString(CovenantStore.current(owner), WaitingPeriodStorage.encodeNumbers(current.mapValues { it.value.toLong() }))
            .putString(CovenantStore.lookUp(owner), WaitingPeriodStorage.encodeNumbers(lookUp))
            .putString(CovenantStore.addresses(owner), KaspaGiftStorage.encodeNames(ruleAddresses))
            .commit()
    }

    /** Delete Account: everything saved of [walletAddress], its reminders with it. */
    fun removeAllData(walletAddress: String) {
        for (hold in WaitingPeriodStorage.decodeHolds(prefs.getString(CovenantStore.holds(walletAddress), null))) {
            reminders.cancel(hold.txId)
            notificationHelper.cancelMoneyRules(WaitingPeriodReminders.id(hold.txId))
            notificationHelper.cancelMoneyRules(foreignId(hold.txId))
        }
        VaultRecovery.removeAllData(prefs, walletAddress)
        prefs.edit().apply { CovenantStore.waitingKeys(walletAddress).forEach { remove(it) } }.commit()
        if (account.equals(walletAddress, ignoreCase = true)) reset()
    }

    /** The ones still waiting, the next to leave first. */
    val waiting: List<WaitingPeriodHold> get() = waiting(holds)

    /** Strangers' coins at hold addresses ([WaitingPeriodHold.stray]): shown with the withdrawals on the vault's screen only. */
    val strays: List<WaitingPeriodHold> get() = strays(holds)

    /** Left, and not known yet where to. */
    val left: List<WaitingPeriodHold> get() = left(holds)
    val past: List<WaitingPeriodHold> get() = past(holds)

    /** Someone who tried one before still has Kaspa in it, or may have: it's shown to them, to send or take out. */
    val hasKaspaUnderRules: Boolean get() = waiting.isNotEmpty() || vaults.any { balances[it] != 0L }

    /** Everything under a rule, on hold or not, and on the Safe Addresses. */
    val totalSompi: Long get() = total(balances, holds, onSafe)

    /** [totalSompi] as a flow, for Wallet's Covenants square and Covenants' row. */
    val totalSompiFlow: StateFlow<Long> by lazy {
        kotlinx.coroutines.flow.combine(_balances, _holds, _onSafe) { b, h, s -> total(b, h, s) }
            .stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, 0L)
    }

    // What a vault holds (audit 2026-12-16 VA-1, VA-2)

    /** A node's coins at addresses of K's own contracts. One bound to a covenant id is as good as any there: the contracts don't
     *  ask for one, and whoever has the words can bind it (audit 2026-12-16 V4). Throws when no node answered. */
    private suspend fun ownCoins(addresses: List<String>): List<UtxoEntry> = unbound(nodeCoins(addresses))

    /** Only a node's answer: the REST API's can't say whether a coin is still there. */
    private suspend fun nodeCoins(addresses: List<String>): List<UtxoEntry> =
        if (addresses.isEmpty()) emptyList() else network.coins(addresses, allowRestFallback = false)

    /** Without mined coins too young to spend: one would stop the whole transaction (audit 2026-12-17 V9). */
    private suspend fun ripe(coins: List<UtxoEntry>): List<UtxoEntry> {
        if (coins.none { it.utxoEntry.isCoinbase }) return coins
        val score = network.virtualDaaScore()
        return coins.filter { !it.utxoEntry.isCoinbase || (score != null && com.kachat.app.util.UtxoMath.isMatureCoinbase(it.utxoEntry.blockDaaScore, COINBASE_MATURITY, score)) }
    }

    private class Contents {
        /** On the vault's own addresses, on hold, and on its Safe Addresses, specks left out. */
        var held = 0L
        var onHold = 0L
        var onSafe = 0L

        /** The furthest rule any of it points to. */
        var last = 0

        /** What each address has, lowercased. */
        val at = HashMap<String, Long>()
        val isEmpty: Boolean get() = held == 0L && onHold == 0L && onSafe == 0L
    }

    private enum class PlaceKind { OWN, HOLD, SAFE }

    /** What a node has at the first [count] rules of a vault. Throws when none answered. */
    private suspend fun contents(rules: List<WaitingPeriod>, count: Int = Int.MAX_VALUE): Contents {
        val found = Contents()
        val end = minOf(count, rules.size)
        // a stranger's coin at a hold address is no withdrawal: it never holds up a delete or reset (iOS 953af3a1, audit 2026-12-21 M2)
        val strays = HashSet(notHolds).apply { addAll(holds.filter { it.stray == true }.map { it.txId }) }
        for (start in 0 until end step 100) {
            val placeOf = HashMap<String, Pair<PlaceKind, Int>>()
            for (rule in rules.subList(start, minOf(start + 100, end))) {
                placeOf[rule.address.lowercase()] = PlaceKind.OWN to rule.index
                placeOf[rule.holdAddress.lowercase()] = PlaceKind.HOLD to rule.index
                placeOf[rule.safeAddress.lowercase()] = PlaceKind.SAFE to rule.index
            }
            val asked = placeOf.keys.toList()
            for ((address, coins) in UtxosByAddress.group(ownCoins(asked), asked)) {
                val (kind, index) = placeOf[address] ?: continue
                if (coins.isEmpty()) continue
                // on hold from a rule, or on its Safe Address: the vault had gone past it
                found.last = maxOf(found.last, if (kind == PlaceKind.OWN) index else minOf(index + 1, rules.size - 1))
                // a withdrawal is always its transaction's first output; a coin under 0.01 KAS is left out of every spend
                val real = coins.filter {
                    if (kind == PlaceKind.HOLD) {
                        it.outpoint.index == 0 && it.utxoEntry.amount >= LEAST_HOLD_SOMPI && it.outpoint.transactionId.lowercase() !in strays
                    } else {
                        it.utxoEntry.amount >= 1_000_000L
                    }
                }
                if (!isWorthMoving(real)) continue
                val sum = ContractSpend.total(real)
                found.at[address] = sum
                when (kind) {
                    PlaceKind.OWN -> found.held = ContractSpend.plus(found.held, sum)
                    PlaceKind.HOLD -> found.onHold = ContractSpend.plus(found.onHold, sum)
                    PlaceKind.SAFE -> found.onSafe = ContractSpend.plus(found.onSafe, sum)
                }
            }
        }
        return found
    }

    /** A withdrawal of it hasn't ended, or was started, cancelled or sent a moment ago: a node may not show where it went yet. One
     *  whose end nobody can tell holds nothing up for more than a day. */
    private fun isLeaving(vault: VaultID): Boolean = holds.any { hold ->
        // a stray holds nothing up, unless a Put Back or Send to Safe Address of it is on its way (iOS 953af3a1)
        if (hold.vault != vault || hold.end != null || (hold.stray == true && hold.pending == null)) return@any false
        if (now() - (hold.pendingAt ?: hold.startedAt) < 60_000L) return@any true
        hold.pending == null && hold.leavesAt - now() > -DAY
    }

    /** All 1,000 of a vault's addresses, holds and Safe Addresses as a node has them, and K goes on from the furthest of them:
     *  another phone may be further along, and finding Kaspa never depends on a history (audit 2026-12-16 VR-5). */
    private suspend fun lookThrough(vault: VaultID, owner: String, count: Int = Int.MAX_VALUE): Contents {
        val rules = chain(vault)
        if (owner != account || rules.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
        var found = try {
            contents(rules, count)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw VaultException(VaultException.Kind.NO_NODE)
        }
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val isFurther = found.last > currentIndex(vault)
        if (isFurther) advance(vault, found.last)
        // what's on hold there is put on the list, to be cancelled or sent back
        if (isFurther || (found.onHold > 0 && waiting.none { it.vault == vault })) {
            // nothing is moved along meanwhile: it would be on its way and missing from what's being worked out
            isLookingThrough = true
            try {
                val straysBefore = strays.size
                refreshNow()
                // what that found to be a stranger's no longer counts as on hold (iOS 953af3a1, audit 2026-12-21 M2)
                if (found.onHold > 0 && strays.size != straysBefore && owner == account) quietly { contents(rules, count) }?.let { found = it }
            } finally {
                isLookingThrough = false
            }
        }
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        return found
    }

    /** Nothing in a vault, on its way out of it, or on its Safe Addresses, as a node has it now: what a delete or a reset needs.
     *  [whole]: all 1,000 of its addresses, as another phone may be further along. */
    private suspend fun checkEmpty(vault: VaultID, owner: String, whole: Boolean) {
        val now = lookThrough(vault, owner, if (whole) Int.MAX_VALUE else currentIndex(vault) + 6)
        if (now.held != 0L || now.onHold != 0L || isLeaving(vault)) throw VaultException(VaultException.Kind.HOLDS_KASPA)
        if (now.onSafe != 0L) throw VaultException(VaultException.Kind.SAFE_HOLDS_KASPA)
        if (isExpectedNow { isOwn(it, vault) }) throw VaultException(VaultException.Kind.EXPECTED)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // it held some the last time, and this node says it doesn't: where it went is found first, as the node may be behind
        if ((balances[vault] ?: 0L) > SPECK_SOMPI) refreshNow()
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        if ((balances[vault] ?: 0L) > SPECK_SOMPI) throw VaultException(VaultException.Kind.HOLDS_KASPA)
        if (isMissingKaspa(vault)) throw VaultException(VaultException.Kind.NOT_SEEN_LEAVING)
    }

    /** Vault Addresses (owner, 2026-12-16): all 1,000 of them, in order, and where a vault is on them. Never through here to put
     *  Kaspa in: that's [depositAddress]. */
    suspend fun addressLines(vault: VaultID): List<VaultAddressLine> = onActor {
        val rules = chain(vault)
        val at = if (isPlaceKnown(vault)) currentIndex(vault) else null
        val isUsedUp = addressesLeft(vault) == 0
        rules.map { rule ->
            VaultAddressLine(
                rule.address.lowercase(), "#${rule.index + 1}",
                at?.let { now -> if (rule.index < now || isUsedUp) VaultAddressLine.State.USED else if (rule.index == now) VaultAddressLine.State.CURRENT else VaultAddressLine.State.UNUSED },
            )
        }
    }

    /** What each holds, with what's on hold and on its Safe Addresses, as a node has it now. Anything found is the vault's again:
     *  K goes on from the furthest, and what's on one already used moves along. */
    suspend fun addressBalances(vault: VaultID): Pair<List<VaultAddressLine>, Map<String, Long>> = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val found = lookThrough(vault, owner)
        val lines = ArrayList<VaultAddressLine>()
        for (rule in chain(vault)) {
            for ((address, state) in listOf(rule.holdAddress to VaultAddressLine.State.ON_HOLD, rule.safeAddress to VaultAddressLine.State.SAFE)) {
                val lower = address.lowercase()
                if (found.at[lower] != null) lines += VaultAddressLine(lower, "#${rule.index + 1}", state)
            }
        }
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        scope.launch { refreshNow() }
        lines to HashMap(found.at)
    }

    private suspend fun checkSetupEmpty(setup: Int, owner: String, whole: Boolean) {
        for (vault in all.filter { it.generation == setup }) {
            try {
                checkEmpty(vault, owner, whole)
            } catch (e: VaultException) {
                if (e.kind == VaultException.Kind.HOLDS_KASPA || e.kind == VaultException.Kind.SAFE_HOLDS_KASPA) throw VaultException(VaultException.Kind.NOT_EMPTY)
                throw e
            }
        }
    }

    /** A vault off this phone for good: its marker coin is owed back, and the last of its setup takes the setup with it (its
     *  Recovery Phrase, Trusted Address and data coins) unless its Safe Address still holds Kaspa. */
    private fun forgetVault(vault: VaultID, isLast: Boolean, safeHolds: Long) {
        // Receive, its Safe Addresses: whoever still has one is told it's gone
        for (rule in chains[vault].orEmpty().take(currentIndex(vault) + 2)) {
            goneAddresses += listOf(rule.address, rule.holdAddress, rule.safeAddress).map { it.lowercase() }
        }
        vaults = vaults - vault
        // a stranger's coin it was offered to take in stays where the stranger put it (iOS 953af3a1, audit 2026-12-21 M2)
        holds = holds.filterNot { it.vault == vault && it.stray == true && it.end == null }
        balances = balances - vault
        _retiredSafe.value = _retiredSafe.value - vault
        chains.remove(vault)
        ownScripts.remove(vault)
        histories.remove(vault)
        current = current - "${vault.raw}"
        lookUp.keys.removeAll { it.startsWith("${vault.raw}:") }
        seenCoins = seenCoins.filterValues { !it.startsWith("${vault.raw}:") }
        unread.remove(vault.raw)
        missingMarkers.remove(vault)
        deleted += vault.raw
        owedMarkers += vault.raw
        if (isLast) {
            if (safeHolds > 0) safeFirst += vault.generation else release(vault.generation)
        }
        save()
    }

    // Safe Addresses (owner, 2026-12-16: a new one for every withdrawal, all from the one Recovery Phrase)

    private class SafeCoins(val place: WaitingPeriod.Place, val address: String, val coins: List<UtxoEntry>)

    /** Every Safe Address of a setup that can hold Kaspa, with its coins, largest first: one for each address its vaults have been
     *  on and a few past them. [only]: one vault's. Throws when no node answered. */
    private suspend fun safeCoins(setup: Int, only: VaultID? = null): List<SafeCoins> {
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        if (keys(setup) == null) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val placeOf = HashMap<String, WaitingPeriod.Place>()
        val order = ArrayList<String>()
        for (vault in all.filter { it.generation == setup && (only == null || it == only) }) {
            val rules = chain(vault)
            if (owner != account || rules.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
            for (rule in rules.take(currentIndex(vault) + 6)) {
                val address = rule.safeAddress.lowercase()
                if (placeOf.put(address, WaitingPeriod.Place(vault, rule.index)) == null) order += address
            }
        }
        val held = HashMap<String, List<UtxoEntry>>()
        for (start in order.indices step 100) {
            val asked = order.subList(start, minOf(start + 100, order.size)).toList()
            val read = ownCoins(asked)
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
            for ((address, coins) in UtxosByAddress.group(read, asked)) {
                held[address] = coins.filter { it.utxoEntry.isPlainSpendable && it.utxoEntry.amount >= 1_000_000L && !isSpentHere(coinName(it)) }
            }
        }
        return order.mapNotNull { address ->
            val place = placeOf[address] ?: return@mapNotNull null
            val coins = held[address] ?: return@mapNotNull null
            if (!isWorthMoving(coins)) return@mapNotNull null
            SafeCoins(place, address, coins.sortedByDescending { it.utxoEntry.amount })
        }
    }

    private fun sum(places: List<SafeCoins>): Long = ContractSpend.total(places.flatMap { it.coins })

    /** What a setup's Safe Addresses hold; null when no node answered. */
    private suspend fun safeHeld(setup: Int): Long? {
        if (keys(setup) == null) return 0L
        return quietly { sum(safeCoins(setup)) }
    }

    /** The Safe Addresses holding Kaspa, for Timed Vault Details. Null when no node answered. */
    suspend fun safeHoldings(): List<Pair<String, Long>>? = onActor { safeHoldingsNow() }

    private suspend fun safeHoldingsNow(): List<Pair<String, Long>>? {
        load()
        val owner = account ?: return emptyList()
        if (keys(generation) == null) return emptyList()
        val places = quietly { safeCoins(generation) } ?: return null
        val total = sum(places)
        if (owner == account && total != onSafe) {
            onSafe = total
            prefs.edit().putString(CovenantStore.onSafe(owner), total.toString()).apply()
        }
        return places.map { it.address to sum(listOf(it)) }
    }

    /** A setup let go of: its keys go from this phone and its coins come back ([settleReturns]). The next vault begins another
     *  setup, with new addresses and streams: nothing links the two. */
    private fun release(setup: Int) {
        val owner = account ?: return
        owedSetups += setup
        safeFirst.remove(setup)
        owedMarkers.removeAll { VaultID(it).generation == setup }
        VaultRecovery.forget(prefs, owner, setup)
        if (setup == generation) {
            VaultRecovery.setGeneration(prefs, setup + 1, owner)
            needsBackup = false
            isBackupGone = false
            dataSentAt.clear()
            keepSentAt()
            // let go of only once it's empty, and with its keys gone nothing reads it again
            onSafe = 0L
            prefs.edit().remove(CovenantStore.onSafe(owner)).apply()
        }
        backupLooks.remove(setup)
        _setupChanges.value++
        save()
    }

    // Starting a send

    /** Spent from here, as far as is known. */
    fun isSpentHere(name: String): Boolean {
        if (name !in spentHere) return false
        return movedAt[name]?.let { now() - it < 180_000L } ?: true
    }

    private class Source(val rule: WaitingPeriod, val coins: List<UtxoEntry>, val isAll: Boolean)

    /** The rule to spend from and its coins, without those just spent or the specks anyone can send there. Kaspa is under one
     *  rule at a time but for a moment after a spend; then the one holding the most. */
    private suspend fun source(vault: VaultID): Source? {
        val rules = chain(vault)
        if (rules.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // keyed lowercased, as [UtxosByAddress.group] names them (audit 2026-12-10-6 MO7)
        val byAddress = rules.take(currentIndex(vault) + 2).associateBy { it.address.lowercase() }
        val read = ripe(ownCoins(byAddress.keys.toList()))
        val coins = read.filter {
            !OutpointReservations.shared.isReserved(it.outpoint) && it.utxoEntry.amount >= 1_000_000L && it.utxoEntry.isPlainSpendable && !isSpentHere(coinName(it))
        }
        // by the address each was read for: the node pool can leave a coin's own address empty
        val groups = UtxosByAddress.group(coins, byAddress.keys)
        val most = groups.maxByOrNull { ContractSpend.total(it.value) } ?: return null
        return byAddress[most.key]?.let { Source(it, most.value, groups.size == 1) }
    }

    /** Whether an address is this vault's own, used or not, or one its withdrawals wait at: nothing is sent from it to itself.
     *  Another vault's is fine. Read from what's made already ([source] makes it), so false before that. */
    fun isOwn(address: String, vault: VaultID): Boolean {
        val rules = chains[vault] ?: return false
        val script = runCatching { KachatNames.hex(ContractSpend.script(address.trim())) }.getOrNull() ?: return false
        ownScripts[vault]?.let { return script in it }
        val made = rules.flatMap { listOf(KachatNames.hex(it.lockingScript), KachatNames.hex(it.holdScript)) }.toHashSet()
        ownScripts[vault] = made
        return script in made
    }

    /** Where a withdrawal can't go: refused before anything is built. */
    private fun checkRecipient(address: String, vault: VaultID) {
        if (isOwn(address, vault)) throw VaultException(VaultException.Kind.OWN_ADDRESS)
        if (isGoneNow(address)) throw VaultException(VaultException.Kind.DELETED_VAULT)
        if (VaultInheritanceHooks.isVaultAddress(address)) throw VaultException(VaultException.Kind.INHERITANCE)
        // a deleted Inheritance Vault's address too (audit 2026-12-17-2)
        VaultInheritanceHooks.refusal(address)?.let { throw VaultException(VaultException.Kind.REFUSED, it) }
    }

    /** Whether a withdrawal still on hold, or sent a moment ago, is for one of these places: a vault isn't deleted before it's
     *  in. Throws when no node answered. Inheritance Vaults ask it too (iOS `isExpected`). */
    suspend fun isExpected(isPlace: (String) -> Boolean): Boolean = onActor {
        load()
        isExpectedNow(isPlace)
    }

    private suspend fun isExpectedNow(isPlace: (String) -> Boolean): Boolean {
        for (hold in holds.filter { it.isKnown && isPlace(it.to) }) {
            val end = hold.end
            if (end != null) {
                // a node may not show it there yet
                if (end == WaitingPeriodHold.End.SENT && now() - (hold.endedAt ?: 0L) < 120_000L) return true
                continue
            }
            if (hold.leavesAt - now() > -DAY) return true
            // long over, and where it went was never found out: only while it's still there
            if (coin(hold) != null) return true
        }
        return false
    }

    /** The transaction a send would be, and what it pays the network. [amount] null is everything one send can carry. */
    data class Quote(val amount: Long, val fee: Long, val feeRate: Double)

    suspend fun quote(vault: VaultID, amount: Long?, address: String): Quote = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        val source = source(vault) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_ENOUGH)
        checkRecipient(address, vault)
        val rate = networkRateNow()
        val transaction = withContext(Dispatchers.Default) { source.rule.start(amount, address, source.coins, root, rate) }
        Quote(transaction.outputs[0].amount, fee(transaction, source.coins), rate)
    }

    private fun root(owner: String): ByteArray = CovenantKeys.root(walletManager, owner) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)

    /** Puts it on hold. Saved before it goes: whatever happens next, K knows where the Kaspa is. [expectedFee]: what the Review
     *  showed; a higher one sends nothing and throws [SendFeeChangedException]. */
    suspend fun start(vault: VaultID, amount: Long, address: String, name: String?, expectedFee: Long?, feeRate: Double?): WaitingPeriodHold = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        val source = source(vault) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_ENOUGH)
        checkRecipient(address, vault)
        val rule = source.rule
        val coins = source.coins
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // the Review's own rate, so the same transaction
        val rate = feeRate ?: networkRateNow()
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val transaction = withContext(Dispatchers.Default) { rule.start(amount, address, coins, root, rate) }
        // what the Review showed, or the Review again
        val paid = fee(transaction, coins)
        if (expectedFee != null && paid > expectedFee) throw SendFeeChangedException(paid)
        val txId = KaspaTransactionId.compute(transaction).lowercase()
        val spent = spentCoins(transaction)
        // unsure until the node has answered: K closed in between can't tell
        var hold = WaitingPeriodHold(
            txId = txId, wait = vault.wait, vaultRaw = vault.raw, index = rule.index, address = rule.holdAddress.lowercase(), to = address.lowercase(),
            proof = WaitingPeriod.proof(transaction)?.let { KachatNames.hex(it) }, name = name, sompi = transaction.outputs[0].amount,
            startedAt = now(), isUnsure = true, spent = spent, startedHere = true,
        )
        holds = holds.filter { it.txId != txId } + hold
        spentHere.addAll(spent)
        save()
        // its key is about to be seen: nothing goes there any more, whatever becomes of this
        advance(vault, rule.index + 1)
        // this phone's own, before its push can be here
        VaultSpends.note(spends, listOf(txId) + spent)
        try {
            // never into a node's orphan pool, and an unknown outcome remembers its coins: Kaspa leaves here (audit 2026-12-10-2 L7)
            network.submit(transaction, marksUnknownOutcome = true)
        } catch (e: SendOutcomeUnknownException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (owner == account) {
                holds = holds.filter { it.txId != txId }
                spentHere.removeAll(spent.toSet())
                // refused: its Kaspa stays where it is, so the vault does too. Moving on would only spend it to the next address with
                // the same key (iOS 75f61141, audit 2026-12-20). Kaspa that lands further on moves it up again (`refresh`).
                if (current["${vault.raw}"] == rule.index + 1) {
                    current = current + ("${vault.raw}" to rule.index)
                    pushRegistration.get().registerAsync()
                }
                save()
            }
            throw e
        }
        if (owner != account) return@onActor hold
        hold = hold.copy(isUnsure = false)
        update(txId) { it.copy(isUnsure = false) }
        balances[vault]?.let { held ->
            val gone = ContractSpend.plus(paid, hold.sompi)
            balances = balances + (vault to if (held > gone) held - gone else 0L)
        }
        remind(hold)
        startLoop()
        hold
    }

    private fun update(txId: String, change: (WaitingPeriodHold) -> WaitingPeriodHold) {
        val held = holds.firstOrNull { it.txId == txId } ?: return
        val next = change(held)
        if (next == held) return
        holds = holds.map { if (it.txId == txId) next else it }
        save()
    }

    // Cancelling, and letting one through

    /** No node answered: said so, never "it has already left" (audit 2026-12-08-3 L16). */
    private suspend fun coin(hold: WaitingPeriodHold): UtxoEntry? =
        ownCoins(listOf(hold.address)).firstOrNull { it.outpoint.transactionId.lowercase() == hold.txId && it.outpoint.index == 0 && it.utxoEntry.isPlainSpendable }

    private suspend fun rule(hold: WaitingPeriodHold): WaitingPeriod? {
        val vault = hold.vault ?: return null
        return chain(vault).getOrNull(hold.index)
    }

    /** This account has a Recovery Phrase and a Trusted Address for its vaults. */
    val hasSetup: Boolean get() = VaultRecovery.keys(prefs, account ?: signedIn()) != null

    /** One vault's Trusted Address: its setup's. */
    fun trustedAddress(vault: VaultID?): String? =
        vault?.let { keys(it.generation) }?.let { ContractSpend.addressOf(it.trusted) }

    /** Where I Lost My Recovery Phrase takes everything (owner, 2026-12-15). */
    val trustedAddress: String?
        get() = VaultRecovery.keys(prefs, account ?: signedIn())?.let { ContractSpend.addressOf(it.trusted) }

    /** The addresses a withdrawal would be spent from (each vault's current rule and the one after it), for the push service's
     *  `vault_addresses`: a push the moment one is spent (kachat-indexer docs/VAULT_SPENT_PUSH.md). Any thread. */
    fun pushAddresses(): List<String> {
        val owner = account ?: return emptyList()
        if (owner != signedIn()) return emptyList()
        val addresses = ArrayList<String>()
        // the service takes so many: the ones with the most in them first
        val held = balances
        for (vault in vaults.sortedByDescending { held[it] ?: 0L }) {
            val rules = chains[vault] ?: continue
            val at = currentIndex(vault)
            for (rule in rules.subList(minOf(at, rules.size), minOf(at + 2, rules.size))) addresses += rule.address.lowercase()
        }
        return addresses.take(24)
    }

    /** [leaves]: the Kaspa goes out of the account (a send let through), so an unknown outcome remembers its coins. Never into a
     *  node's orphan pool (audit 2026-12-10-2 L7). */
    suspend fun submit(transaction: RawTransaction, leaves: Boolean): String {
        // before it goes: its push can be here first (iOS 2d31512f)
        VaultSpends.note(spends, listOf(KaspaTransactionId.compute(transaction)) + spentCoins(transaction))
        return network.submit(transaction, marksUnknownOutcome = leaves).lowercase()
    }

    /** Taken by one node: over as far as this phone knows. The chain has the last word: another phone may have let it through at
     *  the same moment, or the node may drop it (audit 2026-12-04 H5). */
    private fun close(txId: String, end: WaitingPeriodHold.End, endTxId: String) {
        update(txId) { it.copy(pending = end, pendingAt = now(), endTxId = endTxId, isUnsure = false) }
        forgetReminder(txId)
        noteActivity()
    }

    /** What its accepted spend says. */
    private suspend fun finish(txId: String, end: WaitingPeriodHold.End, endTxId: String, at: Long) {
        update(txId) { it.copy(end = end, endTxId = endTxId, endedAt = at, pending = null, pendingAt = null, isUnsure = false, spent = null) }
        forgetReminder(txId)
        val hold = holds.firstOrNull { it.txId == txId }
        // one this phone didn't start and never told of is said however long ago it left (owner, 2026-12-31)
        if (end == WaitingPeriodHold.End.SENT && hold != null &&
            (now() - at < DAY || (!hold.wasStartedHere && hold.warned != true && VaultSpends.covers(spends, at)))
        ) {
            val amount = WaitingPeriodText.amount(hold.sompi)
            val who = title(hold)
            val title = if (hold.wasStartedHere) covenantText(R.string.covcorebb_your_send_left, "Your send left")
                else covenantText(R.string.vault56_send_left_vault, "A send left your vault")
            val body = if (hold.wasStartedHere) covenantText(R.string.covcorebb_on_its_way_to, "%1\$@ is on its way to %2\$@.", amount, who)
                else covenantText(R.string.vault56_went_not_started_here, "%1\$@ went to %2\$@. It wasn't started on this phone.", amount, who)
            notificationCenter.get().record(id = "waiting-sent-$txId", source = "wallet", title = title, body = body, timestampMs = at, targetId = BELL_TARGET)
            // gone before this phone ever saw it on hold: told now (audit 2026-12-17 V1)
            if (!hold.wasStartedHere && hold.warned != true) ring(title, body, foreignId(txId))
        }
        noteActivity()
    }

    /** It never landed: its coins are under the rule again. */
    private fun drop(hold: WaitingPeriodHold) {
        holds = holds.filter { it.txId != hold.txId }
        spentHere.removeAll(hold.spent.orEmpty().toSet())
        forgetReminder(hold.txId)
        save()
    }

    private fun forgetReminder(txId: String) {
        reminded.remove(txId)
        if (txId !in wakingUp) reminders.cancel(txId)
        notificationHelper.cancelMoneyRules(WaitingPeriodReminders.id(txId))
    }

    private fun noteActivity() {
        scope.launch {
            runCatching { addressActivityNotifier.get().noteOwnActivity(emptySet(), settling = true) }
            runCatching { walletService.get().refreshBalance() }
        }
    }

    /** The ones whose wait is over by the network's count. */
    private suspend fun letThrough() {
        if (isActing) return
        val owner = account ?: return
        // one nobody knows the recipient of can't leave: it's never due (audit 2026-12-16 BAT-7); and one nobody started on this
        // phone waits for its Send It: it could be a thief's (audit 2026-12-17 V1); and one a stop was tried on waits for Send It
        // too (iOS 75f61141, audit 2026-12-20 M10)
        val due = waiting.filter { it.letsThroughBySelf && it.isKnown && it.proof != null && it.leavesAt - now() < 60_000L }
        if (due.isEmpty()) return
        val score = network.virtualDaaScore() ?: return
        for (hold in due) {
            if (owner != account) return
            try {
                send(hold, owner, score)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Letting one through: ${e.message}")
            }
        }
    }

    /** False when the network doesn't count its wait as over yet, or another pass is at it. */
    private suspend fun send(hold: WaitingPeriodHold, owner: String, score: Long): Boolean {
        val proof = hold.proof?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }
        if (proof == null || !hold.isKnown) throw VaultException(VaultException.Kind.UNKNOWN_RECIPIENT)
        val rule = rule(hold)
        if (rule == null || owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        if (hold.txId in busy) return false
        val coin = coin(hold) ?: throw VaultException(VaultException.Kind.GONE)
        val rate = networkRateNow()
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        if (coin.utxoEntry.blockDaaScore <= 0 || score <= ContractSpend.plus(ContractSpend.plus(coin.utxoEntry.blockDaaScore, rule.waitScore), 5L)) return false
        if (holds.none { it.txId == hold.txId && it.outcome == null } || hold.txId in busy) return false
        busy = busy + hold.txId
        try {
            val txId = submit(rule.send(coin, hold.to, proof, rate), leaves = true)
            if (owner == account) close(hold.txId, WaitingPeriodHold.End.SENT, txId)
        } finally {
            busy = busy - hold.txId
        }
        return true
    }

    /** Send It, on one whose wait is over that this phone didn't start: what to say when it can't go yet. */
    suspend fun sendNow(hold: WaitingPeriodHold): String? = onActor {
        load()
        // null is "sent": never for one that didn't go (iOS 75f61141, audit 2026-12-20)
        val owner = account ?: return@onActor errorText(VaultException(VaultException.Kind.SIGNED_OUT))
        if (isActing) return@onActor covenantText(R.string.a20_vault_busy, "K is busy with another vault action. Try again in a moment.")
        val score = network.virtualDaaScore() ?: return@onActor VaultException(VaultException.Kind.NO_NODE).message
        try {
            if (send(hold, owner, score)) null
            else covenantText(R.string.vault56_not_done_counting, "The network isn't done counting its wait yet. Try again in a minute.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            scope.launch { refreshNow() }
            errorText(e)
        }
    }

    /** Who a withdrawal is for: the name it was started with, else K's name for them now, else the address, short. */
    fun title(hold: WaitingPeriodHold): String = title(hold, _titles.value)

    // Reading

    /** What the network says: what each rule holds, and what became of each send. */
    suspend fun refresh(): Unit = onActor { refreshNow() }

    private suspend fun refreshNow(again: Boolean = false) {
        load()
        val owner = account ?: return
        if (all.isEmpty() && holds.none { it.end == null }) return
        // every rule up to the current one, and a few past it: another phone may have gone on
        val ruleAt = HashMap<String, WaitingPeriod>()
        val nearest = HashSet<String>()
        val used = HashSet(ruleAddresses)
        for (vault in vaults) {
            val rules = chain(vault)
            if (owner != account || rules.isEmpty()) return
            for (rule in rules.take(currentIndex(vault) + 6)) {
                ruleAt[rule.address] = rule
                if (rule.index <= currentIndex(vault)) used += rule.address.lowercase()
                if (rule.index >= currentIndex(vault) && rule.index < currentIndex(vault) + 2) nearest += rule.address
            }
        }
        if (used != ruleAddresses) {
            ruleAddresses = used
            save()
        }
        val open = holds.filter { it.end == null }
        val holdAddresses = open.map { it.address }.toSet()
        // where each of those rules puts a withdrawal: one another phone, or someone else, started shows on the node by itself
        // (owner, 2026-12-16: never by history alone)
        val holdRuleAt = HashMap<String, WaitingPeriod>()
        for (rule in ruleAt.values) holdRuleAt.putIfAbsent(rule.holdAddress.lowercase(), rule)
        var asked: Set<String> = ruleAt.keys + holdAddresses + holdRuleAt.keys
        if (asked.isEmpty()) return
        // only some addresses read (the fallback below): a vault none of whose coins were seen is unknown, never 0 (audit
        // 2026-12-10-2 L6)
        var partial = false
        val all: List<UtxoEntry>
        val found = quietly { nodeCoins(asked.toList()) }
        if (found != null) {
            all = unbound(found)
        } else {
            partial = true
            // the REST API takes one request an address: only what matters now
            asked = nearest + holdAddresses
            if (owner != account) return
            val sourced = quietly { network.coinsSourced(asked.toList()) } ?: return
            // the REST API alone: an empty answer is no "nothing held", and its coins can't be spent anyway; nothing changes until
            // a node answers (audit 2026-12-08-4 L9). The holds waiting to be told cancelled or sent need only the REST history
            if (sourced.fromRest && sourced.coins.isEmpty()) {
                for (hold in holds.filter { it.end == null && it.pending != null }) {
                    if (owner != account) return
                    settle(hold)
                }
                return
            }
            all = unbound(sourced.coins)
        }
        if (owner != account) return
        val askedLower = asked.map { it.lowercase() }.toSet()
        val askedPlaces = ruleAt.filterKeys { it in asked || it.lowercase() in askedLower }.values.map { "${it.vault.raw}:${it.index}" }.toSet()
        val held = HashMap<VaultID, Long>()
        val coins = HashMap<String, String>()
        val stale = ArrayList<Pair<WaitingPeriod, List<UtxoEntry>>>()
        // by the address each coin was read for: the node pool can leave a coin's own address empty (audit 2026-12-10-6 MO7)
        val ruleAtLowered = ruleAt.mapKeys { it.key.lowercase() }
        for ((address, coinsThere) in UtxosByAddress.group(all, asked)) {
            val rule = ruleAtLowered[address] ?: continue
            for (coin in coinsThere) coins[coinName(coin)] = "${rule.vault.raw}:${rule.index}"
            val real = coinsThere.filter { it.utxoEntry.amount >= 1_000_000L && !isSpentHere(coinName(it)) }
            // specks anyone can send there are nothing: no transaction can move them (audit 2026-12-16 VA-1)
            if (!isWorthMoving(real)) continue
            held[rule.vault] = ContractSpend.plus(held[rule.vault] ?: 0L, ContractSpend.total(real))
            if (rule.index > currentIndex(rule.vault)) advance(rule.vault, rule.index)
            stale += rule to real
        }
        for (vault in vaults) {
            if (held[vault] != null) continue
            if (partial) balances[vault]?.let { held[vault] = it } else held[vault] = 0L
        }
        if (held != balances) balances = held
        // gone, and not by a spend from here: looked up until the spend is found
        for ((name, place) in seenCoins) {
            if (coins[name] == null && place in askedPlaces && name !in spentHere) note("$place:$name")
        }
        val seen = HashMap(seenCoins.filterValues { it !in askedPlaces })
        seen.putAll(coins)
        if (seen != seenCoins || lookUp.isNotEmpty()) {
            seenCoins = seen
            save()
        }
        val gone = ArrayList<WaitingPeriodHold>()
        for (hold in open) {
            val coin = all.firstOrNull { it.outpoint.transactionId.lowercase() == hold.txId && it.outpoint.index == 0 }
            if (coin == null) {
                gone += hold
                continue
            }
            // a stranger's speck an earlier build took for one (audit 2026-12-16 VA-1)
            if (!hold.isKnown && coin.utxoEntry.amount < LEAST_HOLD_SOMPI) {
                drop(hold)
                continue
            }
            update(hold.txId) { h ->
                var next = h.copy(score = coin.utxoEntry.blockDaaScore, sompi = coin.utxoEntry.amount, isUnsure = false, goneAt = null)
                // still there two minutes after it was cancelled or let through: it wasn't
                val at = next.pendingAt
                if (at != null && now() - at > 120_000L) next = next.copy(pending = null, pendingAt = null, endTxId = null)
                next
            }
        }
        // the ones whose wait is over go now, before anything slow is read (audit 2026-12-16 BAT-2)
        letThrough()
        if (owner != account) return
        for (hold in gone) {
            // a stranger's coin taken by a Put Back or a cancel: nothing to tell or settle. Seen again, it's listed again
            // (iOS 953af3a1, audit 2026-12-21 M2)
            if (hold.stray == true) {
                if (!partial) drop(hold)
                continue
            }
            // a node had it and doesn't any more: no history is needed to say it has left
            if (!partial && hold.score != null && hold.pending == null && hold.goneAt == null) update(hold.txId) { it.copy(goneAt = now()) }
            if (hold.pending != null || now() - hold.startedAt > 60_000L) {
                // ten minutes on, with every coin it used still under the rule: it never went
                val usedCoins = hold.spent.orEmpty()
                if (hold.score == null && hold.pending == null && usedCoins.isNotEmpty() && now() - hold.startedAt > 600_000L && usedCoins.all { coins[it] != null }) {
                    drop(hold)
                } else {
                    settle(hold)
                }
            }
            if (owner != account) return
        }
        // spent by another phone, or by someone else who has the words: what it started shows here too, and whatever came after
        lookUpSpent(coins)
        if (owner != account) return
        noteHolds(UtxosByAddress.group(all, holdRuleAt.keys.filter { it in askedLower || it in asked }), holdRuleAt)
        if (owner != account) return
        // nothing where Kaspa should be: another phone may be further along than the few rules looked at (one found again is read
        // from its start instead, [discover]: what it sent isn't news)
        for (vault in vaults) {
            if (held[vault] != 0L || vault.raw in unread || now() - (followedAt[vault] ?: 0L) <= 600_000L) continue
            followedAt[vault] = now()
            follow(vault, currentIndex(vault), coins)
            if (owner != account) return
        }
        // and on any full node, with no history to say: every one of its addresses. Soon when Kaspa that was there is gone and
        // where to isn't known, else once an hour (audit 2026-12-17 V2)
        var isFurther = false
        for (vault in vaults) {
            if (again || partial || held[vault] != 0L || isLookingThrough || isActing) continue
            if (now() - (lookedThroughAt[vault] ?: 0L) <= if (isMissingKaspa(vault)) 60_000L else 3_600_000L) continue
            lookedThroughAt[vault] = now()
            val rules = chain(vault)
            val there = quietly { contents(rules) } ?: continue
            if (owner != account) continue
            if (there.last > currentIndex(vault)) {
                advance(vault, there.last)
                isFurther = true
            }
        }
        if (owner != account) return
        if (isFurther) return refreshNow(again = true)
        for ((rule, coinsThere) in stale) if (rule.index < currentIndex(rule.vault)) moveOn(rule, coinsThere)
    }

    /** Kaspa that was in it is gone, not by anything done here, and where it went hasn't been found. */
    fun isMissingKaspa(vault: VaultID): Boolean = lookUp.keys.any { it.startsWith("${vault.raw}:") && it.split(":").size == 4 }

    /** Withdrawals on hold the node shows: one K doesn't know is looked up (who it's for is only in the transaction that started
     *  it) and goes on the list either way. One whose recipient isn't known is looked up again now and then. */
    private suspend fun noteHolds(found: Map<String, List<UtxoEntry>>, rules: Map<String, WaitingPeriod>) {
        val owner = account
        for ((address, coinsThere) in found) {
            val rule = rules[address] ?: continue
            // a withdrawal is never this small: a stranger's specks aren't one (audit 2026-12-16 VA-1)
            for (coin in coinsThere.filter { it.outpoint.index == 0 && it.utxoEntry.amount >= LEAST_HOLD_SOMPI && it.utxoEntry.isPlainSpendable }) {
                val txId = coin.outpoint.transactionId.lowercase()
                val known = holds.firstOrNull { it.txId == txId }
                if (known != null && (known.end != null || known.stray == true || (known.isKnown && known.proof != null))) continue
                // anyone can send Kaspa to an address that's been on chain: what didn't come from the vault is no withdrawal, and
                // never a permanent "on hold" with the red dot (iOS 75f61141, audit 2026-12-20). Asked once a launch; a history that
                // can't say keeps it, as before
                var isStray = txId in notHolds
                if (!isStray && txId !in originRead) {
                    val tx = network.transaction(txId)
                    if (owner != account) return
                    if (tx != null) {
                        originRead += txId
                        val from = tx.inputs.mapNotNull { it.previousOutpointAddress?.lowercase() }
                        if (from.isNotEmpty() && from.size == tx.inputs.size && rule.address.lowercase() !in from) {
                            notHolds += txId
                            isStray = true
                        }
                    }
                }
                // but not left where nothing can move it either: listed quietly, for Put Back or Send to Safe Address (iOS 953af3a1,
                // audit 2026-12-21 M2). One an earlier build listed as a withdrawal turns into one
                if (isStray) {
                    val listed = holds.firstOrNull { it.txId == txId && it.end == null && !it.wasStartedHere }
                    if (listed != null) {
                        update(listed.txId) { it.copy(stray = true, warned = true) }
                    } else if (holds.none { it.txId == txId }) {
                        holds = holds + WaitingPeriodHold(
                            txId = txId, wait = rule.wait, vaultRaw = rule.vault.raw, index = rule.index, address = address, to = "", sompi = coin.utxoEntry.amount,
                            startedAt = now(), score = coin.utxoEntry.blockDaaScore, startedHere = false, warned = true, stray = true,
                        )
                        save()
                    }
                    continue
                }
                val isOld = rule.vault.raw in unread
                if (now() - (startReadAt[txId] ?: 0L) > 600_000L) {
                    startReadAt[txId] = now()
                    read(rule.vault, rule.index, isNews = !isOld)
                    if (owner != account) return
                }
                if (holds.any { it.txId == txId }) continue
                // its age by the network's own count, ten a second
                val score = network.virtualDaaScore()
                if (owner != account || holds.any { it.txId == txId }) return
                val age = score?.let { if (it > coin.utxoEntry.blockDaaScore) (it - coin.utxoEntry.blockDaaScore) / WaitingPeriod.SCORE_PER_SECOND * 1000L else 0L } ?: 0L
                val hold = WaitingPeriodHold(
                    txId = txId, wait = rule.wait, vaultRaw = rule.vault.raw, index = rule.index, address = address, to = "", sompi = coin.utxoEntry.amount,
                    startedAt = now() - age, score = coin.utxoEntry.blockDaaScore, startedHere = false, warned = if (isOld) true else null,
                )
                holds = holds + hold
                advance(rule.vault, rule.index + 1)
                save()
                if (isOld) continue
                // not from the vault was left out above (audit 2026-12-17 V4): the alarm
                warn(hold)
            }
        }
    }

    private fun note(key: String) {
        if (key !in lookUp) lookUp[key] = now()
    }

    /** On every look for its first five minutes, as a history is a moment behind, then every ten. */
    private fun isDue(key: String): Boolean {
        val tried = lookUpTriedAt[key] ?: return true
        return now() - (lookUp[key] ?: 0L) < 300_000L || now() - tried > 600_000L
    }

    /** Pulled down: everything is asked for again at once, whenever it last was. */
    suspend fun lookAgain(): Unit = onActor {
        lookUpTriedAt.clear()
        followedAt.clear()
        startReadAt.clear()
        lookedThroughAt.clear()
        fundsCheckedAt = null
        backupLooks.values.forEach { it.at = 0L }
        runNow()
    }

    private suspend fun lookUpSpent(coins: Map<String, String>) {
        val owner = account
        data class Spot(val vault: VaultID, val index: Int)
        val namesAt = LinkedHashMap<Spot, MutableList<Pair<String, String>>>()
        for (key in lookUp.keys.toList()) {
            val parts = key.split(":")
            val raw = parts.getOrNull(0)?.toLongOrNull()
            val index = parts.getOrNull(1)?.toIntOrNull()
            if (parts.size < 2 || raw == null || index == null || VaultID(raw) !in all) {
                lookUp.remove(key)
                continue
            }
            val name = if (parts.size == 4) "${parts[2]}:${parts[3]}" else ""
            // back on the node: the one asked before was behind
            if (name.isNotEmpty() && coins[name] != null) lookUp.remove(key)
            else if (isDue(key)) namesAt.getOrPut(Spot(VaultID(raw), index)) { ArrayList() } += key to name
        }
        lookUpTriedAt.keys.retainAll(lookUp.keys)
        for ((place, entries) in namesAt) {
            val found = read(place.vault, place.index, isNews = true)
            if (owner != account) return
            var isNew = false
            for ((key, name) in entries) {
                lookUpTriedAt[key] = now()
                if (found != null && (name.isEmpty() || name in found.second)) {
                    lookUp.remove(key)
                    isNew = true
                } else if (name.isNotEmpty() && !VaultSpends.isKnown(spends, name) && now() - (lookUp[key] ?: now()) > 180_000L &&
                    holds.none { it.vault == place.vault && !it.wasStartedHere && now() - it.startedAt < 3_600_000L }
                ) {
                    // three minutes gone from the node, and no history says where to: said all the same
                    VaultSpends.note(spends, listOf(name))
                    warnMoving(place.vault, name, now())
                } else if (now() - (lookUp[key] ?: now()) > DAY) {
                    // a day, and no spend or no answer: the coin was never really there, or nobody can say
                    lookUp.remove(key)
                }
            }
            if (isNew && found != null && found.second.isNotEmpty()) follow(place.vault, place.index + 1, coins)
            if (owner != account) return
            save()
        }
    }

    /** Along the chain for as long as each rule has been spent from. Something received and not spent that the node doesn't have
     *  was spent a moment ago: looked up again. */
    private suspend fun follow(vault: VaultID, start: Int, coins: Map<String, String>) {
        val owner = account
        for (index in start until maxOf(start, WaitingPeriod.CHAIN_LENGTH)) {
            val found = read(vault, index, isNews = true)
            if (owner != account) return
            if (found == null) {
                if (index > start) note("${vault.raw}:$index")
                return
            }
            for (name in found.first - found.second - spentHere) if (coins[name] == null) note("${vault.raw}:$index:$name")
            if (found.second.isEmpty()) return
        }
    }

    /** Kaspa on an address whose key has been shown (more coins than one send could take, a cancelled send that came back after
     *  another had gone, something added late) goes along to the next, with no wait. */
    private suspend fun moveOn(rule: WaitingPeriod, coins: List<UtxoEntry>) {
        if (isActing || isLookingThrough) return
        val owner = account ?: return
        val root = CovenantKeys.root(walletManager, owner) ?: return
        val rate = networkRateNow()
        if (owner != account || isActing || isLookingThrough) return
        // never a coin another refresh or a send is already spending from here (audit 2026-12-07 L20); never coins only the REST
        // API listed (audit 2026-12-08-2 L21)
        val free = coins.filter {
            !OutpointReservations.shared.isReserved(it.outpoint) && it.utxoEntry.isPlainSpendable && !it.utxoEntry.isCoinbase && !isSpentHere(coinName(it))
        }
        // down to the least a cancelled send comes back as (audit 2026-12-07 L21)
        if (ContractSpend.total(free) < WaitingPeriod.MINIMUM_SOMPI - WaitingPeriod.MAX_FEE_SOMPI) return
        val transaction = runCatching { rule.move(free, root, rate) }.getOrNull() ?: return
        val spent = spentCoins(transaction)
        // a failure takes back only the marks this call added (L20)
        val added = spent.filterNot { it in spentHere }.toSet()
        try {
            spentHere.addAll(spent)
            spent.forEach { movedAt[it] = now() }
            submit(transaction, leaves = false)
            Log.i(TAG, "Moved ${spent.size} coins on from rule ${rule.index}")
            val txId = KaspaTransactionId.compute(transaction).lowercase()
            // Kaspa K itself put there (a Put Back from an older address, or the move before) walks on quietly: it didn't "arrive"
            // (iOS 75f61141, audit 2026-12-20)
            val isOwnWalk = free.all { it.outpoint.transactionId.lowercase() in ownWalks }
            ownWalks += txId
            if (isOwnWalk) return
            val amount = WaitingPeriodText.amount(transaction.outputs.firstOrNull()?.amount ?: 0L)
            val paid = WaitingPeriodText.amount(fee(transaction, free))
            notificationCenter.get().record(
                id = "vault-moved-$txId", source = "wallet", title = covenantText(R.string.vault56_moved_within, "Moved Within Your Timed Vault"),
                body = covenantText(
                    R.string.vault56_moved_within_body,
                    "%1\$@ arrived at an address your vault had already used, so K moved it to the vault's next one. The network fee was %2\$@.",
                    amount, paid,
                ),
                timestampMs = now(), targetId = BELL_TARGET,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (owner == account && e !is SendOutcomeUnknownException) spentHere.removeAll(added)
            Log.w(TAG, "Moving on: ${e.message}")
        }
    }

    private fun blockTimeOf(tx: TransactionResponse): Long = tx.blockTime?.takeIf { it > 0 } ?: now()

    /** Its Kaspa isn't there any more: where it went. */
    private suspend fun settle(hold: WaitingPeriodHold) {
        val owner = account
        val history = network.history(hold.address, 1_000)
        if (owner != account) return
        if (history == null) {
            settleByNode(hold, 3_600_000L)
            return
        }
        val rule = rule(hold)
        if (owner != account) return
        fun spendsIt(input: com.kachat.app.services.TransactionInput) = input.previousOutpointHash.lowercase() == hold.txId && input.previousOutpointIndex == 0
        val spend = history.firstOrNull { tx -> tx.isAccepted != false && tx.inputs.any(::spendsIt) }
        if (spend != null) {
            // each one spent with others pays at its own place (audit 2026-12-17 V7)
            val place = spend.inputs.indexOfFirst(::spendsIt).coerceAtLeast(0)
            val went = (spend.outputs.firstOrNull { it.index == place } ?: spend.outputs.firstOrNull())?.scriptPublicKeyAddress?.lowercase()
            // a Put Back goes to any later rule of the vault (iOS 75f61141, owner 2026-12-21)
            val wentBack = went != null && hold.vault?.let { vault -> chain(vault).any { it.index > hold.index && it.address.lowercase() == went } } == true
            val end = when {
                went == rule?.safeAddress?.lowercase() -> WaitingPeriodHold.End.CANCELLED
                wentBack -> WaitingPeriodHold.End.BACK
                went != hold.to && went == trustedAddress(hold.vault)?.lowercase() -> WaitingPeriodHold.End.ESCAPED
                else -> {
                    if (!hold.isKnown && went != null) update(hold.txId) { it.copy(to = went) }
                    WaitingPeriodHold.End.SENT
                }
            }
            finish(hold.txId, end, spend.transactionId.lowercase(), blockTimeOf(spend))
        } else if (hold.score == null && history.size < 1_000 && history.none { it.transactionId.lowercase() == hold.txId } && now() - hold.startedAt > 30 * 60_000L) {
            // it never got there: no node ever showed it either (one that did, and a history that's behind, is still a send)
            drop(hold)
        } else {
            settleByNode(hold, 600_000L)
        }
    }

    /** No history says where one that left went (2026-12-17): its Kaspa, less a fee, is looked for at the places the contract lets
     *  it go, on a node. Found at none of them after a while, it left for somebody else: said, never left offering a Cancel that
     *  can't work. */
    private suspend fun settleByNode(hold: WaitingPeriodHold, wait: Long) {
        // what was done here an hour ago, gone from the node since, was done
        val pending = hold.pending
        val pendingAt = hold.pendingAt
        val endTxId = hold.endTxId
        if (pending != null && pendingAt != null && endTxId != null && now() - pendingAt > 3_600_000L) return finish(hold.txId, pending, endTxId, pendingAt)
        val goneAt = holds.firstOrNull { it.txId == hold.txId }?.goneAt ?: return
        val score = hold.score ?: return
        if (hold.pending != null || now() - goneAt <= 60_000L) return
        val rule = rule(hold) ?: return
        val owner = account
        // a Put Back goes to any later rule (owner, 2026-12-21): another phone's to where it has the vault, so every later one up to a
        // few past where this phone has it (iOS 953af3a1, audit 2026-12-21 L-Vaults)
        val reach = maxOf(currentIndex(rule.vault), rule.index + 1) + 5
        val later = chain(rule.vault).filter { it.index > rule.index && it.index <= reach }
        if (owner != account) return
        // who it's for first: that can be the Trusted Address too, and a send to it is a send. Each by what its contract lets the
        // fee be: a Put Back or a send pays up to MAX_FEE_SOMPI; the Safe and Trusted Addresses keep the old 0.05 KAS, as either
        // may be a busy wallet, and a wide window there would file someone else's coin as this one
        val places = ArrayList<Triple<String?, WaitingPeriodHold.End, Long>>()
        places += Triple(if (hold.isKnown) hold.to else null, WaitingPeriodHold.End.SENT, WaitingPeriod.MAX_FEE_SOMPI)
        places += Triple(rule.safeAddress, WaitingPeriodHold.End.CANCELLED, 5_000_000L)
        for (next in later) places += Triple(next.address, WaitingPeriodHold.End.BACK, WaitingPeriod.MAX_FEE_SOMPI)
        places += Triple(trustedAddress(hold.vault), WaitingPeriodHold.End.ESCAPED, 5_000_000L)
        val asked = places.mapNotNull { it.first?.lowercase() } + hold.address.lowercase()
        val coins = quietly { nodeCoins(asked) } ?: return
        if (owner != account || holds.none { it.txId == hold.txId && it.outcome == null && it.goneAt != null }) return
        val found = UtxosByAddress.group(coins, asked)
        if (found[hold.address.lowercase()].orEmpty().any { it.outpoint.transactionId.lowercase() == hold.txId && it.outpoint.index == 0 }) {
            absentSince.remove(hold.txId)
            return
        }
        for ((address, end, most) in places) {
            val lower = address?.lowercase() ?: continue
            // less than it was by a fee: never a deposit of the same amount, nor what the withdrawal itself left in the vault
            val coin = found[lower].orEmpty().firstOrNull {
                it.outpoint.transactionId.lowercase() != hold.txId && it.utxoEntry.blockDaaScore >= score && it.utxoEntry.amount < hold.sompi &&
                    ContractSpend.plus(it.utxoEntry.amount, most) >= hold.sompi
            }
            if (coin != null) {
                Log.i(TAG, "One that left was found by a node alone: ${end.saved}")
                return finish(hold.txId, end, coin.outpoint.transactionId.lowercase(), goneAt)
            }
        }
        if (now() - goneAt <= wait) return
        // one node's answer alone never closes it for good: the coin's absence seen again by a read minutes later
        val firstAbsent = absentSince[hold.txId]
        if (firstAbsent == null) {
            absentSince[hold.txId] = now()
            return
        }
        if (now() - firstAbsent <= 180_000L) return
        absentSince.remove(hold.txId)
        Log.i(TAG, "One left, and nothing says where to")
        finish(hold.txId, WaitingPeriodHold.End.SENT, hold.txId, goneAt)
    }

    /** One rule's history: the coins it received and the ones spent from it. The sends it started that this phone didn't are put
     *  on the list. Null when it couldn't be read. */
    private suspend fun read(vault: VaultID, index: Int, isNews: Boolean): Pair<Set<String>, Set<String>>? {
        val owner = account ?: return null
        val rules = chain(vault)
        val rule = rules.getOrNull(index) ?: return null
        val address = rule.address.lowercase()
        val history = network.history(rule.address, 2_000) ?: return null
        if (owner != account) return null
        val received = HashSet<String>()
        val spent = HashSet<String>()
        for (tx in history) {
            if (tx.isAccepted == false) continue
            for ((i, output) in tx.outputs.withIndex()) {
                if (output.scriptPublicKeyAddress?.lowercase() == address) received += coinName(tx.transactionId, output.index ?: i)
            }
            val usedHere = tx.inputs.filter { it.previousOutpointAddress?.lowercase() == address }
            if (usedHere.isEmpty()) continue
            for (input in usedHere) spent += coinName(input.previousOutpointHash, input.previousOutpointIndex)
            val txId = tx.transactionId.lowercase()
            val known = holds.firstOrNull { it.txId == txId }
            if (known != null && known.isKnown && known.proof != null) continue
            val output = tx.outputs.firstOrNull()
            if (output == null || output.scriptPublicKeyAddress?.lowercase() != rule.holdAddress.lowercase()) {
                // moved on, swept or sent to the Trusted Address: no withdrawal to warn about, and nothing done here either
                // (owner, 2026-12-31)
                if (isNews && !VaultSpends.isKnown(spends, txId)) {
                    VaultSpends.note(spends, listOf(txId))
                    warnMoving(vault, txId, blockTimeOf(tx))
                }
                continue
            }
            // who it's for, believed only when the transaction told here has that very id: the contract checks the same
            val start = startOf(tx)
            val to = start?.payload?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }?.let { WaitingPeriod.recipient(it) } ?: continue
            val proof = start?.let { WaitingPeriod.proof(it) }?.let { KachatNames.hex(it) }
            if (known != null) {
                update(txId) { it.copy(to = to, proof = proof) }
                holds.firstOrNull { it.txId == txId }?.let { if (it.outcome == null && it.letsThroughBySelf) remind(it) }
                continue
            }
            // a 0 block time is now, never 1970 (audit 2026-12-08-6 M8)
            var hold = WaitingPeriodHold(
                txId = txId, wait = vault.wait, vaultRaw = vault.raw, index = index, address = rule.holdAddress.lowercase(), to = to, proof = proof,
                sompi = output.amount, startedAt = blockTimeOf(tx), startedHere = false, warned = if (isNews) null else true,
            )
            // a history says it began, not whether it's still there (2026-12-17). No answer: taken as there
            val isThere = quietly { coin(hold) != null } ?: true
            if (owner != account) return null
            if (holds.any { it.txId == txId }) continue
            if (!isThere) hold = hold.copy(pending = WaitingPeriodHold.End.SENT, pendingAt = now())
            holds = holds + hold
            save()
            // its wait may be over and the Kaspa still there: there's time to stop it (audit 2026-12-17 V1)
            if (!isThere) settle(hold) else if (isNews) warn(hold)
            if (owner != account) return null
            // started and taken back again before this phone saw it: only one that left is told by [finish]
            if (!isThere && isNews && !VaultSpends.isKnown(spends, txId) && holds.firstOrNull { it.txId == txId }?.end != WaitingPeriodHold.End.SENT) {
                VaultSpends.note(spends, listOf(txId))
                warnMoving(vault, txId, hold.startedAt)
            }
        }
        if (spent.isNotEmpty()) advance(vault, index + 1)
        return received to spent
    }

    /** A transaction as the history tells it, built again and hashed: null unless its id is the one it's listed under. */
    private fun startOf(tx: TransactionResponse): RawTransaction? {
        val payload = tx.payload?.let { runCatching { KachatNames.unhex(it) }.getOrNull() } ?: return null
        if (!WaitingPeriod.starts(payload, WaitingPeriod.PAYLOAD_PREFIX)) return null
        val inputs = tx.inputs.map { input ->
            com.kachat.app.services.RawInput(
                previousOutpoint = com.kachat.app.services.Outpoint(input.previousOutpointHash.lowercase(), input.previousOutpointIndex),
                signatureScript = "", sequence = input.sequence?.toLongOrNull() ?: 0L, sigOpCount = 1,
            )
        }
        val outputs = tx.outputs.map { output ->
            val script = output.scriptPublicKeyAddress?.let { runCatching { ContractSpend.script(it) }.getOrNull() } ?: return null
            com.kachat.app.services.RawOutputWithVersion(output.amount, com.kachat.app.services.ScriptPublicKeyWithVersion(KachatNames.hex(script), 0))
        }
        val made = RawTransaction(version = 0, inputs = inputs, outputs = outputs, lockTime = 0L, payload = tx.payload?.lowercase())
        return if (KaspaTransactionId.compute(made).lowercase() == tx.transactionId.lowercase()) made else null
    }

    /** How far along a vault found again is, and the sends it started, from its addresses' histories. False when they couldn't be
     *  read to the end. */
    private suspend fun discover(vault: VaultID): Boolean {
        val owner = account ?: return false
        val rules = chain(vault)
        if (owner != account || rules.isEmpty()) return false
        // on from where it stopped the last time (audit 2026-12-16 BAT-5)
        val done = discovered[vault] ?: -1
        var from = maxOf(0, done) / 100 * 100
        // a hundred at a time, on while the last of them still show something
        while (from < rules.size) {
            val window = rules.subList(from, minOf(from + 100, rules.size))
            val indexOf = window.associate { it.address.lowercase() to it.index }
            val active = network.everUsed(indexOf.keys.toList())
            if (active == null || owner != account) return false
            val used = active.mapNotNull { indexOf[it.lowercase()] }.sorted()
            for (index in used.filter { it > done }) {
                if (read(vault, index, isNews = false) == null || owner != account) return false
                advance(vault, index)
                discovered[vault] = index
            }
            val last = used.lastOrNull() ?: break
            if (last < from + window.size - 20) break
            from += window.size
        }
        discovered.remove(vault)
        return true
    }

    /** On opening K, coming back to it, and while it's open. Runs to its end whatever happens to the one asking. */
    suspend fun run(): Unit = scope.async { runNow() }.await()

    /** Timed Vaults opened: with no setup on this phone, its look on chain is due now, never an hour on (vault test 2026-12-20: one
     *  made on another phone with the same words showed only after Scan for Past Vaults). */
    suspend fun opened(): Unit = onActor {
        load()
        val owner = account ?: return@onActor
        if (VaultRecovery.setups(prefs, owner).isEmpty()) restoreLook = VaultLook()
    }

    private suspend fun runNow() {
        load()
        // one left running for the account before never holds this one up
        val owner = account ?: return
        if (runningFor == owner || isActing) return
        runningFor = owner
        VaultSpends.begin(spends)
        lastRunAt = now()
        try {
            if (unfinished.isNotEmpty()) settleUnfinished()
            if (owner != account) return
            checkFunds()
            if (owner != account) return
            if (owedMarkers.isNotEmpty() || owedSetups.isNotEmpty() || safeFirst.isNotEmpty()) settleReturnsNow()
            if (owner != account) return
            // no setup on this phone: the account's data coins bring every vault back from the UTXO set alone (owner, 2026-12-15)
            if (VaultRecovery.setups(prefs, owner).isEmpty()) {
                if (IS_COMING_SOON || !restoreLook.isDue) return
                restoreLook.began()
                try {
                    val found = restoreFromDataNow()
                    if (owner != account) return
                    if (!found) restoreLook.foundNone()
                    hasLooked = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Restore: ${e.message}")
                    if (owner != account) return
                    // answered, and it can't be read: said when asked for ([scanForPast]), and looked at again later
                    if (e is VaultException && e.isBackupFailure) {
                        hasLooked = true
                        restoreLook.foundNone()
                        return
                    }
                    // no answer says nothing: again by itself, with no screen of its open
                    if (restoreLook.triesAgain()) scope.launch {
                        delay(20_000L)
                        if (account == owner) runNow()
                    }
                    return
                }
            } else if (!hasLooked) {
                hasLooked = true
            }
            if (owner != account) return
            // with no vault here too: one made on another phone shows up by its marker. One missing is said, never paid for by itself
            checkBackupNow()
            if (owner != account || (all.isEmpty() && holds.none { it.end == null })) return
            refreshNow()
            // once a launch: Covenants counts it with no screen of its open
            if (!isSafeRead && owner == account && safeHoldingsNow() != null) isSafeRead = true
            for (vault in all.filter { isRetired(it) }) {
                val places = quietly { safeCoins(vault.generation, vault) } ?: break
                if (owner != account) break
                val sompi = sum(places)
                if (_retiredSafe.value[vault] != sompi) _retiredSafe.value = _retiredSafe.value + (vault to sompi)
            }
            if (owner != account) return
            // the histories last: what a node knows is dealt with whether or not any server has them
            for (vault in all.filter { it.raw in unread }) {
                if (!discover(vault) || owner != account) break
                unread.remove(vault.raw)
                save()
            }
            if (owner != account) return
            remindAllNow()
            startLoop()
        } finally {
            if (runningFor == owner) runningFor = null
        }
    }

    /** On a beat (the loop's, and the Timed Vaults screen's): what's about to matter every beat, else about once a minute counted
     *  from the last run, whatever ran it (iOS 953af3a1, audit 2026-12-21 B8: an odd-minute rule ran every other 60 s beat, and the
     *  screen every beat). On the actor. */
    private val dueOnBeat: Boolean
        get() {
            val isSoon = lookUp.keys.any { isDue(it) } || holds.any { it.pending != null } ||
                waiting.any { (it.isKnown && it.letsThroughBySelf && it.leavesAt - now() < 90_000L) || now() - it.startedAt < 180_000L }
            return isSoon || now() - (lastRunAt ?: 0L) > 55_000L
        }

    /** [dueOnBeat], for the Timed Vaults screen's own beat. */
    suspend fun isDueOnBeat(): Boolean = onActor { dueOnBeat }

    /** With anything under a rule, the network is asked on the shared beat while K is open, every minute or so. */
    private fun startLoop() {
        if (loop?.isActive == true || all.isEmpty()) return
        val owner = account ?: return
        loop = scope.launch {
            while (isActive) {
                // nothing is asked in the background: a wake-up of its own is set for a send's end
                notificationHelper.appForegroundFlow.first { it }
                ForegroundBeat.sleepUntilNextBeat(offsetMs = 3_000L)
                if (account != owner || signedIn() != owner) break
                if (!notificationHelper.isAppInForeground || !dueOnBeat) continue
                try {
                    runNow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "A look failed: ${e.message}")
                }
            }
        }
    }

    // Telling

    /** Every send on hold has its reminder, whatever was switched on or off since it was started. [again]: as K goes to the
     *  background, where nothing can put one right any more. */
    suspend fun remindAll(again: Boolean = false): Unit = onActor {
        load()
        if (again) reminded.clear()
        remindAllNow()
    }

    private suspend fun remindAllNow() {
        val open = waiting.filter { !it.isUnsure && it.isKnown && it.letsThroughBySelf }
        if (!settings.notificationsEnabled.first()) {
            // the wake-up stays: with notifications off it only lets the withdrawal through
            for (hold in open.filter { it.txId !in reminded }) remind(hold)
            return
        }
        for (hold in open) if (hold.txId !in reminded && hold.leavesAt + 60_000L > now()) remind(hold)
    }

    /** The network lets it through, but something has to ask it to: K, when it's open, or when Android gives it a moment then.
     *  The job says when to open it if that didn't do ([WaitingPeriodWorker]). */
    private suspend fun remind(hold: WaitingPeriodHold) {
        // one K can't send has nothing to open it for
        if (!hold.isKnown || !hold.letsThroughBySelf) return
        val owner = account ?: return
        val who = title(hold)
        // it may come while another account is signed in
        val accountName = if (walletManager.getAllAccounts().size > 1) walletManager.getAccountName() else null
        if (hold.txId in wakingUp) return
        reminded += hold.txId
        reminders.schedule(owner, hold, who, accountName, now())
    }

    /** A send nobody started here: there's time to stop it. */
    private suspend fun warn(hold: WaitingPeriodHold) {
        update(hold.txId) { it.copy(warned = true) }
        val title = covenantText(R.string.covcorebb_a_send_was_started, "A send was started")
        val body = covenantText(
            R.string.vault56_not_started_here_cancel,
            "%1\$@ is on hold for %2\$@, and it wasn't started on this phone. Not you? Cancel it in Wallet > Covenants.",
            WaitingPeriodText.amount(hold.sompi), title(hold),
        )
        notificationCenter.get().record(id = foreignId(hold.txId), source = "wallet", title = title, body = body, timestampMs = now(), targetId = BELL_TARGET)
        VaultSpends.note(spends, listOf(hold.txId))
        // its push already rang
        if (notificationHelper.pushArrived(hold.txId)) return
        ring(title, body, foreignId(hold.txId))
    }

    /** Kaspa left one of a vault's addresses, and not by anything done on this phone: whoever has the account's words can do that
     *  (owner, 2026-12-31). In the bell, and it rings unless its push did; at most once in ten minutes a vault, however many
     *  transactions there are. */
    private suspend fun warnMoving(vault: VaultID, id: String, at: Long) {
        val told = movingToldAt[vault] ?: 0L
        // however long ago, K closed and no push having come (owner, 2026-12-31)
        if (!VaultSpends.covers(spends, at) || at <= told || now() - told <= 600_000L) return
        movingToldAt[vault] = now()
        val title = covenantText(R.string.s57_moving_title, "Kaspa Is Moving in Your Timed Vault")
        val body = covenantText(
            R.string.s57_moving_body,
            "It wasn't done on this phone. Not you? Use Sweep to Safe Address with your Recovery Phrase, in Wallet > Covenants.",
        )
        notificationCenter.get().record(id = "vault-moving-$id", source = "wallet", title = title, body = body, timestampMs = at, targetId = BELL_TARGET)
        if (notificationHelper.pushArrived(id)) return
        ring(title, body, "vault-moving-$id")
    }

    private fun ring(title: String, body: String, id: String) {
        scope.launch {
            if (settings.notificationsEnabled.first()) notificationHelper.showMoneyRules(id, title, body)
        }
    }

    /** A send's wake-up in the background: lets through what's due. The send as it is after that; null when it's gone. */
    internal suspend fun wakeUp(owner: String, txId: String, hasNetwork: Boolean): WaitingPeriodHold? {
        onActor { wakingUp += txId }
        try {
            if (hasNetwork && signedIn() == owner) run()
        } finally {
            onActor { wakingUp -= txId }
        }
        return saved(owner, txId)
    }

    /** A send as it's saved, of any account on this phone. */
    internal fun saved(owner: String, txId: String): WaitingPeriodHold? =
        WaitingPeriodStorage.decodeHolds(prefs.getString(CovenantStore.holds(owner), null)).firstOrNull { it.txId == txId }

    internal fun isSignedIn(owner: String): Boolean = signedIn() == owner

    // Names

    private suspend fun nameAll(holds: List<WaitingPeriodHold>) {
        val owner = account ?: return
        val made = HashMap<String, String>()
        for (to in holds.filter { it.isKnown }.map { it.to }.distinct()) {
            val name = try {
                walletManager.ownAddressLabel(to) ?: chatRepository.get().getContact(to, walletAddress = owner)?.displayName
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            name?.let { made[to] = it }
        }
        if (owner == account) _titles.value = made
    }

    /** The names again: a contact may have been renamed since. */
    suspend fun refreshTitles(): Unit = onActor { nameAll(holds) }

    /** One of this account's vault addresses: Wallet's Send leaves the Chatting Address out for it. */
    fun isVaultAddress(address: String): Boolean = address.trim().lowercase() in ruleAddresses

    /** Of a vault deleted for good: Kaspa sent there is lost, so no send goes to it (audit 2026-12-17 V3). */
    fun isGone(address: String): Boolean = isGoneNow(address)

    private fun isGoneNow(address: String): Boolean {
        val typed = address.trim().lowercase()
        if (typed !in goneAddresses) return false
        // found again since: it's a vault's once more
        return vaults.none { isOwn(typed, it) }
    }

    /** Any address of a vault's on this phone: its own, on hold, or a Safe Address. */
    fun isOwnPlace(address: String, script: ByteArray): Boolean =
        isVaultAddress(address) || chains.values.any { rules ->
            rules.any { it.lockingScript.contentEquals(script) || it.holdScript.contentEquals(script) || it.safe.contentEquals(script) }
        }

    /** A Trusted Address typed or scanned: its script, or why it won't do (iOS `VaultRecovery.trustedScript(for:account:)`). */
    fun trustedScript(address: String): VaultRecovery.Trusted {
        val owner = account ?: signedIn() ?: return VaultRecovery.Trusted(null, covenantText(R.string.vault56_sign_in_again, "Sign in again to do this."))
        // the chatting addresses used before this one, and the vaults' own, are the words' too (audit 2026-12-16 S9)
        val own = runCatching { walletManager.addressesHoldingLocalData(owner) }.getOrDefault(listOf(owner)).map { it.lowercase() }.toSet()
        return VaultRecovery.trustedScript(address) { typed, script ->
            typed in own || runCatching { walletManager.isOwnHotAddress(typed) }.getOrDefault(false) || isOwnPlace(typed, script) ||
                VaultInheritanceHooks.isVaultAddress(typed)
        }
    }

    // One vault's history (owner, 2026-12-15: all its transactions, like any address's)

    /** What one transaction did to a vault. */
    data class VaultMove(val tx: TransactionResponse, val kind: Kind, val sompi: Long, val to: String? = null) {
        enum class Kind { RECEIVED, STARTED, SENT, CANCELLED, SWEPT, ESCAPED, BACK, MOVED }
        val id: String get() = tx.transactionId
    }

    /** The last one read while K runs. */
    fun knownHistory(vault: VaultID): List<VaultMove>? = histories[vault]

    /** Every transaction of one vault, newest first: across all the addresses its chain has used and its withdrawals on hold.
     *  The second is false when some couldn't be read. */
    suspend fun history(vault: VaultID): Pair<List<VaultMove>, Boolean> = onActor {
        load()
        val owner = account ?: return@onActor emptyList<VaultMove>() to false
        val rules = chain(vault)
        if (owner != account || rules.isEmpty()) return@onActor emptyList<VaultMove>() to false
        val placeOf = rules.take(currentIndex(vault) + 2).associateBy { it.address.lowercase() }
        var complete = true
        val active = network.lastActivity(placeOf.keys.toList())
        var asked: List<String> = active?.entries?.sortedByDescending { it.value }?.map { it.key.lowercase() }
            // which were used isn't known: the newest of them
            ?: placeOf.values.sortedByDescending { it.index }.map { it.address.lowercase() }
        if (asked.size > 100) {
            asked = asked.take(100)
            complete = false
        }
        val onHold = holds.filter { it.vault == vault }.map { it.address.lowercase() }.toMutableSet()
        val byId = HashMap<String, TransactionResponse>()
        suspend fun read(addresses: List<String>) {
            for (some in addresses.chunked(4)) {
                if (owner != account) return
                val results = coroutineScope { some.map { address -> async { network.history(address, 200) } }.awaitAll() }
                for (result in results) {
                    if (result == null) {
                        complete = false
                        continue
                    }
                    for (tx in result) if (tx.belongsInHistory && tx.isAccepted != false) byId[tx.transactionId.lowercase()] = tx
                }
            }
        }
        read(asked + onHold.filter { it !in asked })
        // withdrawals this phone doesn't know of: what each waits at, from its start
        val more = HashSet<String>()
        for (tx in byId.values) {
            if (recipientOf(tx) == null) continue
            val from = tx.inputs.mapNotNull { it.previousOutpointAddress?.lowercase() }.firstOrNull { placeOf[it] != null } ?: continue
            val address = placeOf[from]?.holdAddress?.lowercase() ?: continue
            if (address !in onHold) more += address
        }
        onHold.addAll(more)
        read(more.toList())
        if (owner != account) return@onActor emptyList<VaultMove>() to false
        val own = placeOf.keys + onHold
        val moves = byId.values.map { move(it, own, onHold) }.sortedByDescending { it.tx.blockTime ?: Long.MAX_VALUE }
        if (complete || histories[vault] == null) histories[vault] = moves
        moves to complete
    }

    private fun recipientOf(tx: TransactionResponse): String? =
        tx.payload?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }?.let { WaitingPeriod.recipient(it) }

    private fun move(tx: TransactionResponse, own: Set<String>, onHold: Set<String>): VaultMove {
        val from = tx.inputs.mapNotNull { it.previousOutpointAddress?.lowercase() }.filter { it in own }
        val landed = tx.outputs.filter { (it.scriptPublicKeyAddress?.lowercase() ?: "") in own }.fold(0L) { s, o -> ContractSpend.plus(s, o.amount) }
        if (from.isEmpty()) return VaultMove(tx, VaultMove.Kind.RECEIVED, landed)
        val first = tx.outputs.firstOrNull()?.amount ?: 0L
        val kind = CovenantReader.kind(tx.inputs.map { it.signatureScript }, tx.outputs.mapNotNull { it.scriptPublicKeyAddress }, tx.payload ?: "")
        return when (kind) {
            com.kachat.app.services.explorer.ExplorerTxKind.WAITING_HELD -> VaultMove(tx, VaultMove.Kind.STARTED, first, recipientOf(tx))
            com.kachat.app.services.explorer.ExplorerTxKind.WAITING_SENT -> VaultMove(tx, VaultMove.Kind.SENT, first, tx.outputs.firstOrNull()?.scriptPublicKeyAddress?.lowercase())
            com.kachat.app.services.explorer.ExplorerTxKind.WAITING_CANCELLED ->
                VaultMove(tx, if (from.any { it in onHold }) VaultMove.Kind.CANCELLED else VaultMove.Kind.SWEPT, first)
            com.kachat.app.services.explorer.ExplorerTxKind.WAITING_ESCAPED -> VaultMove(tx, VaultMove.Kind.ESCAPED, first)
            com.kachat.app.services.explorer.ExplorerTxKind.WAITING_BACK -> VaultMove(tx, VaultMove.Kind.BACK, first)
            else -> if (landed > 0) VaultMove(tx, VaultMove.Kind.MOVED, landed)
                else VaultMove(tx, VaultMove.Kind.SENT, first, tx.outputs.firstOrNull()?.scriptPublicKeyAddress?.lowercase())
        }
    }

    // Which setup, and who pays (owner, 2026-12-15)

    /** Where Take Out and the Safe Address's shortcut send Kaspa (owner, 2026-12-15: never the Chatting Address, which would tie
     *  it to the vault): a fresh quantum-protected address reserved for this alone, as a payment request's is. The one reserved
     *  last is given again until a withdrawal uses it. Null when none could be checked on chain. */
    suspend fun freshTakeOutAddress(): String? = onActor { freshTakeOutAddressNow() }

    private suspend fun freshTakeOutAddressNow(forReturns: Boolean = false): String? {
        load()
        val owner = account ?: return null
        val key = if (forReturns) CovenantStore.returns(owner) else CovenantStore.takeOut(owner)
        val saved = prefs.getString(key, null)
        if (saved != null && KaspaAddress.isValidOnActiveNetwork(saved) && holds.none { it.to.equals(saved, ignoreCase = true) } &&
            walletService.get().cachedSpendingAddressUsedState(saved) != true
        ) {
            // coins that came back there by themselves leave no trace on this phone: a node says (audit 2026-12-17); a failed read
            // says nothing: never handed out again on it (audit 2026-12-17-2)
            val sompi = quietly { heldOn(saved) }
            if (owner != account) return null
            if (sompi == 0L) return saved
        }
        val fresh = reserveFresh() ?: return null
        if (owner != account) return null
        prefs.edit().putString(key, fresh).apply()
        return fresh
    }

    /** Request Payment's Fresh Address's way (iOS `reserveFreshSpendingAddresses(count: 1)`): a quantum slot never revealed,
     *  checked on chain, reserved now. */
    private suspend fun reserveFresh(): String? = withContext(Dispatchers.IO) {
        try {
            val sweep = walletManager.spendingSweepAccount() ?: return@withContext null
            var reserved: String? = null
            for (attempt in 0 until WalletManager.MAX_USED_FRESH_QUANTUM_SKIPS) {
                val probed = walletManager.verifyFreshQuantumIndexForRequest(sweep) { walletService.get().freshAddressUsedState(it) } ?: break
                val slot = walletManager.allocateFreshQuantumIndices(1, sweep).firstOrNull() ?: break
                if (slot.first == probed) { reserved = slot.second; break }
                val used = walletService.get().freshAddressUsedState(slot.second) ?: break
                if (!used) { reserved = slot.second; break }
            }
            reserved
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Kaspa went to it: the next one is another. */
    fun usedTakeOutAddress(address: String) {
        val owner = account ?: return
        for (key in listOf(CovenantStore.takeOut(owner), CovenantStore.returns(owner))) {
            if (prefs.getString(key, null)?.equals(address, ignoreCase = true) == true) prefs.edit().remove(key).apply()
        }
    }

    /** The address picked to pay the backup: later vaults' markers are paid from it too while it holds enough. */
    fun rememberPayer(index: Int) {
        val owner = account ?: return
        prefs.edit().putInt(CovenantStore.payer(owner), index).apply()
    }

    private fun rememberedPayer(): Int? = account?.let { if (prefs.contains(CovenantStore.payer(it))) prefs.getInt(CovenantStore.payer(it), 0) else null }

    /** What pays a marker or a repair: never the Chatting Address, so nothing ties it to a vault (owner, 2026-12-15). The address
     *  picked in setup when it holds at least [needed], else the one holding the most, quantum or regular. */
    private suspend fun payerIndex(needed: Long): Int? {
        val chatting = account?.lowercase()
        val list = walletService.get().getSpendingAddressList(probeUsed = false)
            .filter { it.address.lowercase() != chatting && !it.balanceUnknown && it.balanceSompi >= needed }
        val picked = rememberedPayer()
        return (list.firstOrNull { it.index == picked } ?: list.maxByOrNull { it.balanceSompi })?.index
    }

    /** The addresses that can pay a vault's coins in setup (owner, 2026-12-15): quantum-protected and regular, fullest first;
     *  never the Chatting Address. */
    suspend fun backupPayers(): List<WalletService.SpendingAddressEntry> = withContext(Dispatchers.IO) {
        val chatting = signedIn()?.lowercase()
        walletService.get().getSpendingAddressList(probeUsed = false).filter { it.address.lowercase() != chatting }.sortedByDescending { it.balanceSompi }
    }

    /** The setup's keys kept on this phone, once its backup is on chain. */
    private fun keep(keys: VaultRecovery.Keys, setup: Int) {
        val owner = account ?: return
        VaultRecovery.setKeys(prefs, keys, owner, setup)
        unfinished.remove("$setup")
        save()
        _setupChanges.value++
    }

    /** Where a vault's coins go back to (never the Chatting Address): a fresh quantum-protected address when one paid, else the
     *  regular address that paid. Ask once per batch, so all of it lands together. */
    suspend fun homeForReturns(payer: Int? = null): String? = onActor { homeForReturnsNow(payer) }

    private suspend fun homeForReturnsNow(payer: Int? = null): String? {
        val picked = payer ?: rememberedPayer()
        val chatting = account?.lowercase()
        val regular = walletService.get().getSpendingAddressList(probeUsed = false).filter { !it.isQuantum && it.address.lowercase() != chatting }
        if (picked != null && !WalletManager.isQuantumIndex(picked)) regular.firstOrNull { it.index == picked }?.let { return it.address }
        // a payer nobody remembers (K was reinstalled) too: never the fullest regular address, which tied it all together (audit
        // 2026-12-17)
        if ((picked?.let { WalletManager.isQuantumIndex(it) } ?: true) || regular.isEmpty()) {
            freshTakeOutAddressNow(forReturns = true)?.let { return it }
            // none could be checked right now: tried again later, never a regular one instead
            if (runCatching { walletManager.deriveSpendingAddress(WalletManager.QUANTUM_INDEX_BASE) }.isSuccess) return null
        }
        return regular.maxByOrNull { it.balanceSompi }?.address ?: runCatching { walletManager.deriveSpendingAddress(0) }.getOrNull()
    }

    // The temporary paying address (owner, 2026-12-15: a quantum address can pay too)

    /** The data coins go out as 35 transactions, each showing its payer's key, so they're paid from one temporary KIP-22 address
     *  made from the words (per setup), funded by a single payment from the address picked. What's left on it comes back after. */
    private fun fund(root: ByteArray, generation: Int): VaultFund? {
        val key = CovenantKeys.derive(root, "vault:fund:$generation", 32)
        val shown = WaitingPeriod.publicKey(key) ?: return null
        val redeem = byteArrayOf(0x20) + shown + byteArrayOf(0xac.toByte())
        return VaultFund(ContractSpend.address(KachatNames.Codec.p2shScript(redeem)), key, redeem)
    }

    /** What a node says is on [address]. Throws when no node answered. */
    suspend fun held(address: String): Long = heldOn(address)

    private suspend fun heldOn(address: String): Long = ContractSpend.total(nodeCoins(listOf(address)).filter { it.utxoEntry.isPlainSpendable })

    /** What's left on the temporary address back home, quietly. */
    private suspend fun emptyFund(root: ByteArray, generation: Int, home: String? = null, payer: Int? = null): Long {
        val fund = fund(root, generation) ?: return 0L
        val coins = quietly { nodeCoins(listOf(fund.address)).filter { it.utxoEntry.isPlainSpendable && !isSpentHere(coinName(it)) } } ?: return 0L
        if (ContractSpend.total(coins) <= 3_000_000L) return 0L
        val target = home ?: homeForReturnsNow(payer) ?: return 0L
        return giveBack(coins, fund.key, fund.redeem, fund.address, target)
    }

    /** Coins on one of the vault's own KIP-22 addresses back to [home], all of them less the fee, and what comes back. */
    fun returnTransaction(coins: List<UtxoEntry>, key: ByteArray, redeem: ByteArray, home: String): Pair<RawTransaction, Long> {
        val destination = ContractSpend.script(home)
        val total = ContractSpend.total(coins)
        val transaction = ContractSpend.build(
            coins.map { ContractSpend.Piece(it, redeem, KachatNames.Codec.p2shScript(redeem)) }, arguments = ByteArray(0), tag = ByteArray(0), sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = key,
        ) { fee -> if (total > fee) listOf(ContractOutput(total - fee, destination)) else null }
        return transaction to (transaction.outputs.firstOrNull()?.amount ?: 0L)
    }

    /** Before one of those goes: neither K's Received check nor the push announces it (owner, 2026-12-15: one notice says what a
     *  deleted vault gave back). */
    private fun keepQuiet(transaction: RawTransaction) {
        val txId = KaspaTransactionId.compute(transaction).lowercase()
        runCatching { addressActivityNotifier.get().markOwnTransaction(txId) }
        QuietReceives.note(context, txId)
    }

    /** Sent by itself: what a delete couldn't finish. Returns what came back, in sompi. */
    private suspend fun giveBack(coins: List<UtxoEntry>, key: ByteArray, redeem: ByteArray, from: String, home: String): Long = try {
        val (transaction, sompi) = returnTransaction(coins, key, redeem, home)
        keepQuiet(transaction)
        submit(transaction, leaves = false)
        // listed until the network takes it: not sent again meanwhile
        markSpent(transaction)
        sompi
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Coin not given back from $from: ${e.message}")
        0L
    }

    /** A coin spent here, until the network stops listing it. */
    private fun markSpent(transaction: RawTransaction) {
        for (name in spentCoins(transaction)) {
            spentHere += name
            movedAt[name] = now()
        }
    }

    /** One notice for everything a deleted vault gave back (owner, 2026-12-15), in the bell and as a notification. [rings]: not
     *  when the person just watched it happen. [neverMade]: it was a setup that stopped halfway. */
    private fun announceReturned(sompi: Long, rings: Boolean = true, neverMade: Boolean = false) {
        if (sompi <= 0L) return
        val amount = WaitingPeriodText.amount(sompi)
        val title = if (neverMade) covenantText(R.string.vault56_vault_backup, "Vault Backup") else covenantText(R.string.vault56_vault_deleted, "Timed Vault Deleted")
        val body = if (neverMade) covenantText(R.string.vault56_came_back_unfinished, "%@ came back from a Timed Vault you didn't finish making.", amount)
            else covenantText(R.string.vault56_came_back_deleted, "%@ came back from your deleted Timed Vault.", amount)
        val id = "vault-returned-${java.util.UUID.randomUUID()}"
        notificationCenter.get().record(id = id, source = "wallet", title = title, body = body, timestampMs = now(), targetId = BELL_TARGET)
        if (rings) ring(title, body, id)
    }

    // Marker coins

    private class Marker(val slot: Int, val closed: Boolean, val coin: UtxoEntry, val vault: VaultID?)

    /** Every coin on one setup's marker addresses, open and closed. */
    private suspend fun readMarkers(root: ByteArray, generation: Int): List<Marker> {
        val placeOf = HashMap<String, Pair<Int, Boolean>>()
        for (slot in 0 until VaultMarker.SLOTS) for (closed in listOf(false, true)) {
            VaultMarker.address(root, generation, slot, closed)?.let { placeOf[it.lowercase()] = slot to closed }
        }
        val read = nodeCoins(placeOf.keys.toList())
        val found = ArrayList<Marker>()
        for ((address, coins) in UtxosByAddress.group(read, placeOf.keys)) {
            val (slot, closed) = placeOf[address] ?: continue
            for (coin in coins.filter { it.utxoEntry.isPlainSpendable }) {
                found += Marker(slot, closed, coin, VaultMarker.vault(coin.utxoEntry.amount, root, generation, slot, closed))
            }
        }
        return found
    }

    /** The vaults a setup's marker coins name, the oldest at each place first, a few of each: a stranger's coin there can read as
     *  one too (audit 2026-12-16 V1). */
    private fun candidates(markers: List<Marker>): List<Pair<VaultID, Boolean>> {
        val found = ArrayList<Pair<VaultID, Boolean>>()
        val count = HashMap<String, Int>()
        for (marker in markers.sortedBy { it.coin.utxoEntry.blockDaaScore }) {
            val vault = marker.vault ?: continue
            val place = "${marker.slot}:${marker.closed}"
            val before = count[place] ?: 0
            count[place] = before + 1
            if (before < 8 && found.none { it.first == vault }) found += vault to (before == 0)
        }
        return found
    }

    private suspend fun rules(vault: VaultID, keys: VaultRecovery.Keys, root: ByteArray): List<WaitingPeriod> =
        WaitingPeriod.chain(root, vault, keys.recovery, keys.safe, keys.trusted)

    /** Vaults of a setup this phone has that it doesn't know: made on another phone, or missed by a node that was behind when they
     *  were looked for. On the list, where their coins are (audit 2026-12-16 VA-3). True when there was one. */
    private suspend fun adopt(markers: List<Marker>, setup: Int, root: ByteArray): Boolean {
        val owner = account ?: return false
        val keys = keys(setup) ?: return false
        var isNew = false
        // one deleted here is left out while its coin is on its way back; after that another phone put it there again, and it
        // counts once it holds Kaspa (audit 2026-12-16 VR-4)
        for ((vault, isFirst) in candidates(markers)) {
            if (vault in vaults || vault.raw in owedMarkers) continue
            val seenAt = notVaults[vault.raw]
            if (seenAt != null && now() - seenAt < 3_600_000L) continue
            val made = rules(vault, keys, root)
            if (owner != account || made.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
            val found = contents(made)
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
            if (vault in vaults) continue
            // beside a vault already here, only one with Kaspa in it is believed
            if (found.isEmpty && !(isFirst && vault.raw !in deleted && vaults.none { it.generation == setup && it.slot == vault.slot })) {
                notVaults[vault.raw] = now()
                continue
            }
            deleted.remove(vault.raw)
            chains[vault] = made
            current = current + ("${vault.raw}" to found.last)
            unread += vault.raw
            vaults = (vaults + vault).sorted()
            save()
            isNew = true
            Log.i(TAG, "Found one made elsewhere, at ${found.last}")
            pushRegistration.get().registerAsync()
        }
        return isNew
    }

    /** Whether the account's words would bring every vault back: each has its marker coin on chain, and every setup its data
     *  coins. Anything missing is said ([needsBackupFlow]), never paid for by itself. */
    suspend fun checkBackup(): Unit = onActor { checkBackupNow() }

    private suspend fun checkBackupNow() {
        if (isMarking || isActing) return
        val owner = account ?: return
        val root = CovenantKeys.root(walletManager, owner) ?: return
        isMarking = true
        try {
            val older = ArrayList<Triple<Int, Int, List<UtxoEntry>>>()
            for (setup in VaultRecovery.setups(prefs, owner).keys.sorted()) {
                val last = backupLooks[setup]
                if (last != null && now() - last.at < pause(last, setup == generation)) continue
                val coins = quietly { readMarkers(root, setup) } ?: return
                val keys = keys(setup) ?: return
                val data = quietly { readData(root, setup) } ?: return
                if (owner != account || isActing) return
                quietly { adopt(coins, setup, root) }
                if (owner != account || isActing) return
                val look = BackupLook()
                var missing = false
                for (vault in all.filter { it.generation == setup }) {
                    if (coins.any { it.vault == vault }) {
                        missingMarkers.remove(vault)
                    } else if (now() - (markerSentAt[vault] ?: 0L) > 600_000L) {
                        missing = true
                        missingMarkers += vault
                    } else {
                        look.isSettling = true
                    }
                }
                val expected = VaultData.encode(keys, root, setup).orEmpty()
                for (index in expected.indices) {
                    val heldThere = data[index].orEmpty().filter { VaultData.isInRange(it) }
                    val own = heldThere.filter { it.utxoEntry.amount == expected[index] }.minOfOrNull { it.utxoEntry.blockDaaScore }
                    if (own == null) {
                        if (now() - (dataSentAt[setup * 100 + index] ?: 0L) > 600_000L) missing = true else look.isSettling = true
                        continue
                    }
                    // a stranger's coin there before ours, where a restore looks first: out of the way (audit 2026-12-16 V1)
                    val before = heldThere.filter { it.utxoEntry.amount != expected[index] && it.utxoEntry.blockDaaScore <= own && !isSpentHere(coinName(it)) }
                    if (before.isNotEmpty()) older += Triple(index, setup, before)
                }
                val these = all.filter { it.generation == setup }.map { it.raw }
                if (!missing && !look.isSettling) backedUp.addAll(these) else if (missing) backedUp.removeAll(these.toSet())
                look.isGone = data.isEmpty() && missing
                if (missing) look.since = backupLooks[setup]?.since ?: now()
                backupLooks[setup] = look
            }
            val needs = backupLooks.values.any { it.isSure && !it.isGone }
            // its button resets the setup in use
            val gone = backupLooks[generation]?.let { it.isSure && it.isGone } ?: false
            if (needsBackup != needs) needsBackup = needs
            if (isBackupGone != gone) isBackupGone = gone
            if (older.isEmpty()) return
            val home = homeForReturnsNow() ?: return
            if (owner != account || isActing) return
            for ((index, setup, coins) in older) {
                val redeem = VaultData.redeem(root, setup, index) ?: continue
                val address = VaultData.address(root, setup, index) ?: continue
                giveBack(coins, VaultData.key(root, setup, index), redeem, address, home)
                if (owner != account || isActing) return
            }
        } finally {
            isMarking = false
        }
    }

    /** How long a look at the backup holds. */
    private fun pause(look: BackupLook, isInUse: Boolean): Long {
        if (look.since != null) return if (look.isSure) 600_000L else 0L
        return if (look.isSettling) 0L else if (isInUse) 600_000L else 3_600_000L
    }

    // A setup that stopped halfway (audit 2026-12-16 VA-4)

    /** Its coins found all there after all, or on their way back once nobody is at it any more. */
    private suspend fun settleUnfinished() {
        if (isActing || isSettingUp) return
        val owner = account ?: return
        val root = CovenantKeys.root(walletManager, owner) ?: return
        for ((key, since) in unfinished.toMap()) {
            val setup = key.toIntOrNull()
            if (setup == null || VaultRecovery.setups(prefs, owner)[setup] != null) {
                unfinished.remove(key)
                save()
                continue
            }
            val data = quietly { readData(root, setup) } ?: continue
            val reading = reading(data, root, setup)
            if (owner != account || isActing || isSettingUp) return
            if (reading is VaultData.Reading.Found) {
                VaultRecovery.setKeys(prefs, reading.keys, owner, setup)
                unfinished.remove(key)
                save()
                _setupChanges.value++
            } else if (now() / 1000.0 - since > 600) {
                // what it was paid with isn't there yet
                val fund = fund(root, setup)
                if (fund != null && isFundingComingNow(fund.address)) continue
                if (owner != account || isActing || isSettingUp) return
                giveUp(setup)
            }
        }
    }

    /** Kaspa on the temporary address of a setup that's over: a payment a busy network let in long after the try was given up
     *  (2026-12-17). Once an hour, one question to a node, and it comes back. */
    private suspend fun checkFunds() {
        if (isActing || isSettingUp || generation <= 0 || now() - (fundsCheckedAt ?: 0L) <= 3_600_000L) return
        val owner = account ?: return
        val root = CovenantKeys.root(walletManager, owner) ?: return
        val kept = VaultRecovery.setups(prefs, owner)
        val setupOf = HashMap<String, Int>()
        for (setup in 0 until minOf(generation, VaultData.GENERATIONS)) {
            if (kept[setup] != null || setup in owedSetups || unfinished["$setup"] != null) continue
            fund(root, setup)?.let { setupOf[it.address.lowercase()] = setup }
        }
        if (setupOf.isEmpty()) return
        val coins = quietly { nodeCoins(setupOf.keys.toList()) } ?: return
        val score = network.virtualDaaScore() ?: return
        if (owner != account || isActing || isSettingUp) return
        fundsCheckedAt = now()
        for ((address, heldThere) in UtxosByAddress.group(coins, setupOf.keys)) {
            val setup = setupOf[address] ?: continue
            if (ContractSpend.total(heldThere.filter { it.utxoEntry.isPlainSpendable }) <= 3_000_000L) continue
            // half an hour old: another phone with the same words may be making its backup there right now
            if (!heldThere.all { it.utxoEntry.blockDaaScore > 0 && ContractSpend.plus(it.utxoEntry.blockDaaScore, 18_000L) < score }) continue
            owedSetups += setup
            stopped += setup
            save()
        }
    }

    /** No vault was ever made with it: its coins come back ([settleReturns]), and the next one is another. */
    private fun giveUp(setup: Int) {
        val owner = account ?: return
        unfinished.remove("$setup")
        owedSetups += setup
        stopped += setup
        if (setup == generation) VaultRecovery.setGeneration(prefs, setup + 1, owner)
        dataSentAt.clear()
        keepSentAt()
        save()
    }

    /** What the paying address must hold for a setup to go on: less what a try that stopped left on the temporary address. */
    suspend fun backupNeeds(): Long = onActor { ContractSpend.plus(leastNeeded(), busyExtraNow(VaultData.COINS + 1)) }

    private suspend fun leastNeeded(): Long {
        load()
        val setup = generation
        val owner = account ?: return BACKUP_MOST_SOMPI
        val root = CovenantKeys.root(walletManager, owner) ?: return BACKUP_MOST_SOMPI
        if (unfinished["$setup"] == null) return BACKUP_MOST_SOMPI
        val data = quietly { readData(root, setup) } ?: return BACKUP_MOST_SOMPI
        if (owner != account) return BACKUP_MOST_SOMPI
        if (data.isNotEmpty()) {
            val reading = reading(data, root, setup)
            if (owner != account || unfinished["$setup"] == null || isActing) return BACKUP_MOST_SOMPI
            if (reading is VaultData.Reading.Found) return BACKUP_MOST_SOMPI
            giveUp(setup)
            scope.launch { runNow() }
            return BACKUP_MOST_SOMPI
        }
        val fund = fund(root, setup) ?: return BACKUP_MOST_SOMPI
        val coming = quietly { onItsWayNow(fund.address) } ?: return BACKUP_MOST_SOMPI
        val left = quietly { ContractSpend.plus(heldOn(fund.address), coming) } ?: return BACKUP_MOST_SOMPI
        return maxOf(if (BACKUP_MOST_SOMPI > left) BACKUP_MOST_SOMPI - left else 0L, MARKER_PAYER_SOMPI)
    }

    /** Deleted vaults' marker coins, and everything of the setups let go of (data coins, markers, the temporary address), back to
     *  one address: tried again on every [run] until none is left on chain. One notice a pass. */
    suspend fun settleReturns(): Unit = onActor { settleReturnsNow() }

    private suspend fun settleReturnsNow() {
        if (isSettling || isActing) return
        val owner = account ?: return
        val root = CovenantKeys.root(walletManager, owner) ?: return
        isSettling = true
        try {
            // no vault left but Kaspa on the Safe Address: once it's out, the setup goes
            for (setup in safeFirst.toList()) {
                // the setup in use stays until its reset (owner, 2026-12-16)
                if (setup == generation || all.any { it.generation == setup }) safeFirst.remove(setup)
                // only once a node said its Safe Addresses are empty: with its keys not read (yet), `safeHeld` says 0 without asking,
                // and a release would give back the backup of Kaspa still there (iOS 75f61141, audit 2026-12-20)
                else if (keys(setup) != null && safeHeld(setup) == 0L && owner == account) release(setup)
                if (owner != account) return
            }
            var home: String? = null
            var returned = 0L
            var fromStopped = 0L
            suspend fun giveBackMarker(marker: Marker, setup: Int) {
                if (home == null) home = homeForReturnsNow()
                val target = home ?: return
                if (owner != account || isSpentHere(coinName(marker.coin)) || marker.coin.utxoEntry.amount <= 3_000_000L) return
                val redeem = VaultMarker.redeem(root, setup, marker.slot, marker.closed) ?: return
                val address = VaultMarker.address(root, setup, marker.slot, marker.closed) ?: return
                returned = ContractSpend.plus(returned, giveBack(listOf(marker.coin), VaultMarker.key(root, setup, marker.slot, marker.closed), redeem, address, target))
            }
            for (setup in owedMarkers.map { VaultID(it).generation }.toSet()) {
                val coins = quietly { readMarkers(root, setup) } ?: continue
                if (owner != account) continue
                for (raw in owedMarkers.filter { VaultID(it).generation == setup }) {
                    val own = coins.filter { it.vault?.raw == raw }
                    // none: back already, unless it was sent or moved a moment ago
                    if (own.isEmpty() && now() - (markerSentAt[VaultID(raw)] ?: 0L) > 600_000L) owedMarkers.remove(raw)
                    for (marker in own) giveBackMarker(marker, setup)
                    if (owner != account) return
                }
            }
            for (setup in owedSetups.toList()) {
                val coins = quietly { readMarkers(root, setup) } ?: continue
                val data = quietly { readData(root, setup) } ?: continue
                val fund = fund(root, setup) ?: continue
                val onFund = quietly { heldOn(fund.address) } ?: continue
                if (owner != account) continue
                // finished after all, on another phone: it's a vault's backup, not a try to give back (audit 2026-12-17 V6)
                if (setup in stopped) {
                    var isWhole = isMostlyThere(data) && coins.any { it.vault != null }
                    if (!isWhole && reading(data, root, setup) is VaultData.Reading.Found) isWhole = true
                    if (owner != account) return
                    if (isWhole) {
                        owedSetups.remove(setup)
                        stopped.remove(setup)
                        restoreLook = VaultLook()
                        save()
                        continue
                    }
                }
                val isComing = isFundingComingNow(fund.address)
                if (owner != account) return
                val markers = coins.filter { it.coin.utxoEntry.amount > 3_000_000L }
                // a stranger's speck that can't be moved never keeps it open
                val dataLeft = data.filter { ContractSpend.total(it.value) > 3_000_000L }
                val before = returned
                try {
                    if (markers.isEmpty() && dataLeft.isEmpty() && onFund <= 3_000_000L && !isComing) {
                        owedSetups.remove(setup)
                        deleted.removeAll { VaultID(it).generation == setup }
                        continue
                    }
                    for (marker in markers) giveBackMarker(marker, setup)
                    if (home == null) home = homeForReturnsNow()
                    val target = home
                    if (owner != account || target == null) return
                    returned = ContractSpend.plus(returned, emptyFund(root, setup, target))
                    for ((index, heldThere) in dataLeft) {
                        val leftThere = heldThere.filter { !isSpentHere(coinName(it)) }
                        if (owner != account || leftThere.isEmpty()) continue
                        val redeem = VaultData.redeem(root, setup, index) ?: continue
                        val address = VaultData.address(root, setup, index) ?: continue
                        returned = ContractSpend.plus(returned, giveBack(leftThere, VaultData.key(root, setup, index), redeem, address, target))
                    }
                } finally {
                    if (setup in stopped) {
                        fromStopped = ContractSpend.plus(fromStopped, returned - before)
                        returned = before
                    }
                }
            }
            if (owner != account) return
            stopped.retainAll(owedSetups)
            save()
            announceReturned(returned)
            announceReturned(fromStopped, neverMade = true)
        } finally {
            isSettling = false
        }
    }

    // Restoring (owner, 2026-12-15): from the account's words and the UTXO set alone

    /** Scan for Past Vaults (owner, 2026-12-16): looks now, whenever it last did. Throws when no node answered. */
    suspend fun scanForPast(): VaultScanResult = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        if (VaultRecovery.setups(prefs, owner).isNotEmpty()) return@onActor if (vaults.isEmpty()) VaultScanResult.NOTHING else VaultScanResult.FOUND
        val found = restoreFromDataNow()
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        hasLooked = true
        val result = if (found) VaultScanResult.FOUND else noteUnfinishedSetups()
        if (result == VaultScanResult.FOUND || result == VaultScanResult.RETURNING) scope.launch { runNow() }
        result
    }

    /** A backup another phone, or K before it was deleted here, stopped paying for halfway (owner, 2026-12-17): its coins and what
     *  its temporary address holds come back. Only when asked to scan, and half an hour after the last of it. */
    private suspend fun noteUnfinishedSetups(): VaultScanResult {
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = CovenantKeys.root(walletManager, owner) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val setupOf = HashMap<String, Int>()
        for (setup in 0 until VaultData.GENERATIONS) {
            if (setup in owedSetups || unfinished["$setup"] != null) continue
            for (coin in 0 until 3) VaultData.address(root, setup, coin)?.let { setupOf[it.lowercase()] = setup }
            fund(root, setup)?.let { setupOf[it.address.lowercase()] = setup }
        }
        val first = nodeCoins(setupOf.keys.toList())
        val there = UtxosByAddress.group(first, setupOf.keys).mapNotNull { (address, coins) -> if (coins.any { it.utxoEntry.isPlainSpendable }) setupOf[address] else null }.toSet()
        var isRecent = false
        if (there.isNotEmpty()) {
            val score = network.virtualDaaScore() ?: throw VaultException(VaultException.Kind.NO_NODE)
            for (setup in there.sorted()) {
                val data = readData(root, setup)
                val markers = readMarkers(root, setup)
                val fund = fund(root, setup) ?: continue
                val onFund = nodeCoins(listOf(fund.address)).filter { it.utxoEntry.isPlainSpendable }
                val coins = data.values.flatten() + onFund
                // a stranger's speck isn't a backup
                if (ContractSpend.total(coins) <= 3_000_000L) continue
                // a vault is only made once all 35 are out: with a marker that names one, or with all of them there, it's never this
                if (markers.any { it.vault != null }) continue
                if (data.isNotEmpty() && reading(data, root, setup) != VaultData.Reading.Incomplete) continue
                // most of it there could be a finished one that lost a piece: only when no marker was ever sent, and the history says so
                if (isMostlyThere(data)) {
                    val places = (0 until VaultMarker.SLOTS).flatMap { slot -> listOf(false, true).mapNotNull { VaultMarker.address(root, setup, slot, it) } }
                    val activity = network.lastActivity(places) ?: throw VaultException(VaultException.Kind.NO_NODE)
                    if (activity.isNotEmpty()) continue
                }
                if (owner != account || isActing || isSettingUp) throw VaultException(VaultException.Kind.SIGNED_OUT)
                if (!coins.all { it.utxoEntry.blockDaaScore > 0 && ContractSpend.plus(it.utxoEntry.blockDaaScore, 18_000L) < score }) {
                    isRecent = true
                    continue
                }
                Log.i(TAG, "Scan: setup $setup was never finished (${data.size} data coins), given back")
                giveUp(setup)
            }
        }
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        if (stopped.isNotEmpty() || unfinished.isNotEmpty()) return VaultScanResult.RETURNING
        return if (isRecent) VaultScanResult.RECENT else VaultScanResult.NOTHING
    }

    /** Every setup whose data coins are all there: its keys and Trusted Address, then the vaults its markers name, each put where
     *  its coins are. The newest is the one in use. Nothing is kept unless all of it could be read. False when this account has
     *  none; throws when it has some K can't read. */
    private suspend fun restoreFromDataNow(): Boolean {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = CovenantKeys.root(walletManager, owner) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        // one read says which setups there are: their first coins (three, as one may be gone)
        val setupOf = HashMap<String, Int>()
        for (setup in 0 until VaultData.GENERATIONS) {
            if (setup in owedSetups) continue
            for (coin in 0 until 3) VaultData.address(root, setup, coin)?.let { setupOf[it.lowercase()] = setup }
        }
        val first = nodeCoins(setupOf.keys.toList())
        val there = UtxosByAddress.group(first, setupOf.keys).mapNotNull { (address, coins) -> if (coins.isEmpty()) null else setupOf[address] }.toSortedSet()
        if (owner != account || there.isEmpty()) return false
        val setups = HashMap<Int, VaultRecovery.Keys>()
        val open = HashSet<VaultID>()
        val places = HashMap<VaultID, Int>()
        val made = HashMap<VaultID, List<WaitingPeriod>>()
        var isUnreadable = false
        for (setup in there) {
            val data = readData(root, setup)
            val reading = reading(data, root, setup)
            if (owner != account) return false
            val markers = readMarkers(root, setup)
            if (owner != account) return false
            val keys = when (reading) {
                is VaultData.Reading.Found -> reading.keys
                VaultData.Reading.Newer -> throw VaultException(VaultException.Kind.MADE_WITH_NEWER)
                // of contracts K doesn't have any more (testnet)
                VaultData.Reading.Older -> continue
                VaultData.Reading.Incomplete, VaultData.Reading.Unreadable -> {
                    // a vault is only made once all of them are out: with one, it's no try given up
                    if (isMostlyThere(data) && markers.any { it.vault != null }) isUnreadable = true
                    Log.i(TAG, "Restore: setup $setup has ${data.size} of ${VaultData.COINS} data coins, unread")
                    continue
                }
            }
            setups[setup] = keys
            // every one of them: a stranger's may be listed, empty, but none of the account's own is ever left out
            for ((vault, _) in candidates(markers)) {
                if (vault.raw in owedMarkers) continue
                val rules = rules(vault, keys, root)
                if (owner != account || rules.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
                val found = contents(rules)
                if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
                if (found.isEmpty && vault.raw in deleted) continue
                open += vault
                places[vault] = found.last
                made[vault] = rules
            }
        }
        val newest = setups.keys.maxOrNull()
        if (newest == null) {
            if (isUnreadable) throw VaultException(VaultException.Kind.UNREADABLE)
            return false
        }
        // the ones that could be read are kept; that others are there is said, never left out in silence (iOS 734f65fe, audit 2026-12-31)
        if (isUnreadable) notificationCenter.get().record(
            id = "vault-unread-backup", source = "wallet", title = covenantText(R.string.s57_unread_title, "Some Timed Vaults Couldn't Be Read"),
            body = covenantText(
                R.string.s57_unread_body,
                "K found the backup of more Timed Vaults than it could bring back: part of it is missing on the network. If another phone still has them, use them from there.",
            ),
            timestampMs = now(), targetId = BELL_TARGET,
        )
        for ((setup, keys) in setups) {
            VaultRecovery.setKeys(prefs, keys, owner, setup)
            unfinished.remove("$setup")
        }
        VaultRecovery.setGeneration(prefs, newest, owner)
        vaults = open.sorted()
        deleted.removeAll(open.map { it.raw }.toSet())
        chains.putAll(made)
        current = current + places.mapKeys { "${it.key.raw}" }
        // what holds Kaspa is all found now, from any full node; who a withdrawal was for, and how far an empty vault had got,
        // come from the histories, if there still are any
        unread.addAll(open.map { it.raw })
        save()
        _setupChanges.value++
        pushRegistration.get().registerAsync()
        return true
    }

    // Data coins (owner, 2026-12-15)

    /** More than half of a setup's places hold a coin that could be its own. Anyone can send a few to the addresses of one long
     *  gone, which must never stand in the way of a new one (audit 2026-12-16 VR-2). */
    private fun isMostlyThere(data: Map<Int, List<UtxoEntry>>): Boolean =
        data.values.count { coins -> coins.any { VaultData.isInRange(it) } } > VaultData.COINS / 2

    /** One generation's data coins on chain, by their place, strangers' coins there too. */
    private suspend fun readData(root: ByteArray, generation: Int): Map<Int, List<UtxoEntry>> {
        val indexOf = HashMap<String, Int>()
        for (index in 0 until VaultData.COINS) VaultData.address(root, generation, index)?.let { indexOf[it.lowercase()] = index }
        val read = nodeCoins(indexOf.keys.toList())
        val found = HashMap<Int, List<UtxoEntry>>()
        for ((address, heldThere) in UtxosByAddress.group(read, indexOf.keys)) {
            val index = indexOf[address] ?: continue
            val usable = heldThere.filter { it.utxoEntry.isPlainSpendable }
            if (usable.isNotEmpty()) found[index] = usable
        }
        return found
    }

    /** What they say: each place's coins oldest first, and the others tried when those say nothing, as anyone can send one there
     *  (audit 2026-12-16 V1). */
    private suspend fun reading(coins: Map<Int, List<UtxoEntry>>, root: ByteArray, generation: Int): VaultData.Reading {
        val amounts = (0 until VaultData.COINS).map { index ->
            coins[index].orEmpty().filter { VaultData.isInRange(it) }.sortedBy { it.utxoEntry.blockDaaScore }.take(16).map { it.utxoEntry.amount }
        }
        return withContext(Dispatchers.Default) { VaultData.read(amounts, root, generation) }
    }

    // Actions (owner, 2026-12-15): everything that goes on chain has its Review first, then shows each transaction

    /** From the swipe to the last transaction: the loop, the repairs and the returns keep away. */
    fun beginAction() {
        isActing = true
    }

    fun endAction() {
        isActing = false
        scope.launch {
            backupLooks.values.forEach { it.at = 0L }
            save()
            noteActivity()
            pushRegistration.get().registerAsync()
            runNow()
        }
    }

    /** One transaction already signed: exactly the one the Review showed. */
    internal fun step(group: Int, transaction: RawTransaction, owner: String, leaves: Boolean, quiet: Boolean = false, stops: String? = null, then: (String) -> Unit = {}): VaultPlan.Step =
        VaultPlan.Step(group) {
            onActor {
                if (account != owner) throw VaultException(VaultException.Kind.SIGNED_OUT)
                if (quiet) keepQuiet(transaction)
                // stamped and saved before it goes: refused or unanswered, the hold still never leaves by itself (iOS 75f61141, audit
                // 2026-12-20 M10)
                if (stops != null) {
                    update(stops) { it.copy(stopTriedAt = now()) }
                    forgetReminder(stops)
                }
                val before = HashSet(spentHere)
                markSpent(transaction)
                try {
                    val txId = submit(transaction, leaves)
                    if (account == owner) then(txId)
                    txId
                } catch (e: Exception) {
                    if (account == owner && e !is SendOutcomeUnknownException && e !is CancellationException) {
                        spentHere.clear()
                        spentHere.addAll(before)
                    }
                    throw e
                }
            }
        }

    private fun short(vault: VaultID): String = WaitingPeriodText.title(vault.wait)

    /** What the network asks of a transaction that shouldn't wait, sompi a gram, as a node says: 0, the least, when none does. In a
     *  rush, a cancel at the least could still be waiting when the withdrawal leaves (audit 2026-12-16 VA-8). */
    internal suspend fun urgentRate(): Double {
        val rate = quietly { nodePoolManager.get().feeEstimate().first.feerate } ?: return 0.0
        if (!rate.isFinite() || rate < 0) return 0.0
        // the contracts cap what it comes to (audit 2026-12-17 V5: one above this read as the least)
        return minOf(rate, KachatNames.MAX_FEERATE)
    }

    /** What gets a transaction in within about [seconds], sompi for each gram of its larger mass: 0, the least, when the network is
     *  quiet or no node says. A node's estimate is a curve, the wait falling with the cube of the rate (rusty-kaspa's feerate
     *  estimator): two points of it give the rest. Asked for once a minute (audit 2026-12-17 T-A, V5). */
    suspend fun networkRate(seconds: Double = 15.0): Double = onActor { networkRateNow(seconds) }

    private suspend fun networkRateNow(seconds: Double = 15.0): Double {
        val known = market
        if (known == null || now() - known.second > 60_000L) {
            val found = quietly { nodePoolManager.get().feeEstimate() } ?: return 0.0
            val (fast, slow) = found
            if (!listOf(fast.feerate, fast.seconds, slow.feerate, slow.seconds).all { it.isFinite() && it >= 0 }) return 0.0
            // the same rate for both: nothing waits (one curve for vaults and Raise the Fee, [com.kachat.app.services.SlowSendRules])
            market = com.kachat.app.services.SlowSendRules.curveScale(fast.feerate, fast.seconds, slow.feerate, slow.seconds) to now()
        }
        val scale = market?.first ?: return 0.0
        return com.kachat.app.services.SlowSendRules.rateWithin(scale, seconds, KachatNames.MAX_FEERATE)
    }

    /** About how long one paying [rate] a gram waits, by the same curve; null when the network is quiet or no node says. */
    suspend fun networkWait(rate: Double): Double? = onActor {
        networkRateNow()
        val scale = market?.first ?: return@onActor null
        com.kachat.app.services.SlowSendRules.waitAt(scale, rate)
    }

    /** What coins of a backup can cost over the usual while the network is busy. */
    suspend fun busyExtra(payments: Int): Long = onActor { busyExtraNow(payments) }

    private suspend fun busyExtraNow(payments: Int): Long {
        val rate = networkRateNow(CHAINED_SECONDS)
        // a coin at its smallest
        val each = minOf(VaultPayment.MOST_FEE_SOMPI, (50_000 * rate).toLong())
        return if (each > VaultPayment.USUAL_FEE_SOMPI) payments * (each - VaultPayment.USUAL_FEE_SOMPI) else 0L
    }

    // The backup, listed (owner, 2026-12-15: its addresses could be found nowhere)

    /** One line of the vault backup on chain: a vault's own coin, or a setup's data coins. [vault] null: the Recovery Phrase's
     *  public keys and the Trusted Address. */
    class BackupEntry(val id: String, val vault: VaultID?, val coins: List<Pair<String, Long>>) {
        val sompi: Long get() = coins.fold(0L) { s, c -> ContractSpend.plus(s, c.second) }
    }

    /** Everything of it a node holds now. Null when none answered. */
    suspend fun backupEntries(): List<BackupEntry>? = onActor {
        load()
        val owner = account ?: return@onActor null
        val root = CovenantKeys.root(walletManager, owner) ?: return@onActor null
        val entries = ArrayList<BackupEntry>()
        val data = ArrayList<BackupEntry>()
        for (setup in VaultRecovery.setups(prefs, owner).keys.sortedDescending()) {
            val markers = quietly { readMarkers(root, setup) } ?: return@onActor null
            val held = quietly { readData(root, setup) } ?: return@onActor null
            if (owner != account) return@onActor null
            for (vault in all.filter { it.generation == setup }) {
                val own = markers.filter { it.vault == vault }.mapNotNull { marker ->
                    VaultMarker.address(root, setup, marker.slot, marker.closed)?.let { it to marker.coin.utxoEntry.amount }
                }
                if (own.isNotEmpty()) entries += BackupEntry("${vault.raw}", vault, own)
            }
            val coins = (0 until VaultData.COINS).flatMap { index ->
                val address = VaultData.address(root, setup, index) ?: return@flatMap emptyList()
                held[index].orEmpty().map { address to it.utxoEntry.amount }
            }
            if (coins.isNotEmpty()) data += BackupEntry("data$setup", null, coins)
        }
        entries + data
    }

    private fun homeParty(home: String): VaultPlan.Party =
        VaultPlan.Party(walletManager.ownAddressLabel(home) ?: covenantText(R.string.vault56_fresh_quantum, "Fresh Quantum-Resistant Address"), home, VaultPlan.Icon.WALLET)

    /** An empty vault for good: its own backup coin comes back, and nothing K has finds it again. The Recovery Phrase, the Trusted
     *  Address and the main backup stay for the other waits, the last vault's delete too (owner, 2026-12-16): only a reset gives
     *  those back. The last of an older setup (an earlier build's Start Over) takes its data coins with it. */
    suspend fun planDelete(vault: VaultID): VaultPlan = onActor {
        load()
        val setup = vault.generation
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        if (vault !in vaults) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // its Safe Addresses go with it: nothing of it is left behind where K no longer looks
        checkEmpty(vault, owner, whole = true)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val isLast = setup != generation && all.none { it != vault && it.generation == setup }
        var safeHolds = 0L
        if (isLast) {
            safeHolds = safeHeld(setup) ?: throw VaultException(VaultException.Kind.NO_NODE)
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        }
        val releases = isLast && safeHolds == 0L
        val markers = readMarkers(root, setup).filter { (releases || it.vault == vault) && it.coin.utxoEntry.amount > 3_000_000L && !isSpentHere(coinName(it.coin)) }
        val data = if (releases) readData(root, setup) else emptyMap()
        val home = homeForReturnsNow() ?: throw VaultException(VaultException.Kind.NO_NODE)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        var note = covenantText(R.string.vault56_delete_note, "K can't find it again after this, so Kaspa sent to it later is lost. Its backup coin comes back to you.")
        if (isLast) {
            note += "\n\n" + if (safeHolds > 0) covenantText(R.string.vault56_phrase_stays, "Your Recovery Phrase stays, since your Safe Address still holds %@.", WaitingPeriodText.amount(safeHolds))
                else covenantText(R.string.vault56_backup_comes_back, "Its backup of about 10 KAS comes back too.")
        }
        val plan = VaultPlan(VaultPlan.Headline.DELETE_FOR_GOOD, note, homeParty(home))
        plan.groups = listOf(
            covenantText(R.string.vault56_group_own_coin_back, "This vault's backup coin back to you"),
            covenantText(R.string.vault56_group_backup_back, "Your vault backup back to you"),
        )
        // Kaspa that arrived while the Review was up: its vault isn't deleted under it (audit 2026-12-16 VA-2)
        plan.recheck = { onActor { checkEmpty(vault, owner, whole = false) } }
        plan.afterFirst = { scope.launch { if (account == owner) forgetVault(vault, isLast, safeHolds) } }
        addReturns(plan, setup, vault, markers, data, releases, home, owner, root)
        val total = plan.sompi
        plan.onEnd = { allSent ->
            usedTakeOutAddress(home)
            if (allSent) announceReturned(total, rings = false)
            null
        }
        plan
    }

    /** What comes back to [home], as a plan's steps: the markers (group 0 for [vault]'s own, else 1), the data coins and, when the
     *  setup goes, what's left on its temporary address. */
    private suspend fun addReturns(
        plan: VaultPlan, setup: Int, vault: VaultID?, markers: List<Marker>, data: Map<Int, List<UtxoEntry>>, releases: Boolean, home: String,
        owner: String, root: ByteArray,
    ) {
        fun add(group: Int, coins: List<UtxoEntry>, key: ByteArray, redeem: ByteArray) {
            // a stranger's coin too small to move never stops the rest
            val (transaction, _) = runCatching { returnTransaction(coins, key, redeem, home) }.getOrNull() ?: return
            plan.add(transaction, fee(transaction, coins))
            plan.steps += step(group, transaction, owner, leaves = false, quiet = true)
        }
        for (marker in markers) {
            val redeem = VaultMarker.redeem(root, setup, marker.slot, marker.closed) ?: continue
            val address = VaultMarker.address(root, setup, marker.slot, marker.closed) ?: continue
            val isOwn = vault != null && marker.vault == vault
            add(if (isOwn) 0 else 1, listOf(marker.coin), VaultMarker.key(root, setup, marker.slot, marker.closed), redeem)
            if (isOwn && vault != null) {
                plan.from.clear()
                plan.from += VaultPlan.Party(covenantText(R.string.vault56_vault_backup_of, "%@: Vault Backup", short(vault)), address, VaultPlan.Icon.VAULT)
            }
        }
        for ((index, heldThere) in data.toSortedMap()) {
            val leftThere = heldThere.filter { !isSpentHere(coinName(it)) && it.utxoEntry.amount > 3_000_000L }
            if (leftThere.isEmpty()) continue
            val redeem = VaultData.redeem(root, setup, index) ?: continue
            add(1, leftThere, VaultData.key(root, setup, index), redeem)
        }
        if (releases) {
            fund(root, setup)?.let { fund ->
                val leftThere = nodeCoins(listOf(fund.address)).filter { it.utxoEntry.isPlainSpendable && !isSpentHere(coinName(it)) }
                if (ContractSpend.total(leftThere) > 3_000_000L) add(1, leftThere, fund.key, fund.redeem)
            }
        }
        // many addresses: named, not listed
        if (plan.steps.size > 1 || (vault == null && plan.steps.isNotEmpty())) {
            plan.from.clear()
            plan.from += VaultPlan.Party(covenantText(R.string.vault56_vault_backup, "Vault Backup"), null, VaultPlan.Icon.VAULT)
        }
        if (plan.steps.isNotEmpty()) {
            plan.paidBy = covenantText(
                R.string.vault56_paid_by_backup,
                "When you made your vaults, %1\$@ of your Kaspa was put on chain as their backup. %2\$@ of it pays the network fee, and the rest comes back to you.",
                WaitingPeriodText.amount(ContractSpend.plus(plan.sompi, plan.fee)), WaitingPeriodText.amount(plan.fee),
            )
        }
    }

    // Reset (owner, 2026-12-16): a new Recovery Phrase and Trusted Address, once nothing holds Kaspa

    /** One place that may still hold Kaspa, for the Reset screen. [isWaiting]: a withdrawal of it is waiting to leave. */
    data class ResetPlace(val id: String, val isSafe: Boolean, val title: String, val sompi: Long, val isWaiting: Boolean) {
        val isClear: Boolean get() = sompi == 0L && !isWaiting
    }

    /** Every vault of the setup in use, and its Safe Addresses together, as a node has them now. Null when none answered. */
    suspend fun resetPlaces(): List<ResetPlace>? = onActor {
        load()
        val setup = generation
        val owner = account ?: return@onActor null
        if (keys(setup) == null) return@onActor null
        val places = ArrayList<ResetPlace>()
        var safe = 0L
        for (vault in all.filter { it.generation == setup }) {
            val rules = chain(vault)
            if (rules.isEmpty()) return@onActor null
            val there = quietly { contents(rules, currentIndex(vault) + 6) } ?: return@onActor null
            if (owner != account) return@onActor null
            places += ResetPlace("${vault.raw}", false, short(vault), ContractSpend.plus(there.held, there.onHold), there.onHold > 0 || isLeaving(vault))
            safe = ContractSpend.plus(safe, there.onSafe)
        }
        if (setup != generation) return@onActor null
        places += ResetPlace("safe", true, covenantText(R.string.vault56_safe_address, "Safe Address"), safe, false)
        places
    }

    /** The setup in use let go of: its vaults deleted for good, its whole backup back, and the next vault starts with a new
     *  Recovery Phrase and Trusted Address. Only with nothing in any vault, waiting to leave one, or on the Safe Address. */
    suspend fun planReset(): VaultPlan = onActor {
        load()
        val setup = generation
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        if (keys(setup) == null) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val found = readMarkers(root, setup)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // one made on another phone is never let go of unseen (audit 2026-12-16 VA-3)
        adopt(found, setup, root)
        checkSetupEmpty(setup, owner, whole = true)
        val markers = found.filter { it.coin.utxoEntry.amount > 3_000_000L && !isSpentHere(coinName(it.coin)) }
        val data = readData(root, setup)
        val home = homeForReturnsNow() ?: throw VaultException(VaultException.Kind.NO_NODE)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val plan = VaultPlan(
            VaultPlan.Headline.RESET,
            covenantText(R.string.vault56_cant_recover_title, "You Can't Recover These Vaults After This") + "\n" +
                covenantText(R.string.vault56_cant_recover_body, "K and your account's words can't find them again. Kaspa sent to one of their addresses later can be lost for good."),
            homeParty(home),
        )
        plan.groups = listOf("", covenantText(R.string.vault56_group_backup_back, "Your vault backup back to you"))
        addReturns(plan, setup, null, markers, data, releases = true, home = home, owner = owner, root = root)
        if (owner != account || setup != generation) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val total = plan.sompi
        // Kaspa that arrived since: its vault isn't deleted under it
        plan.recheck = {
            onActor {
                adopt(readMarkers(root, setup), setup, root)
                checkSetupEmpty(setup, owner, whole = false)
            }
        }
        plan.afterFirst = { scope.launch { if (account == owner) forgetSetup(setup) } }
        plan.onEnd = { allSent ->
            usedTakeOutAddress(home)
            if (allSent) announceReturned(total, rings = false)
            covenantText(R.string.vault56_reset_done, "Deleted. Your Recovery Phrase and Trusted Address were reset too: a new vault starts with new ones.")
        }
        plan
    }

    /** Every vault of a setup off this phone, and the setup with them; what didn't come back yet does later ([settleReturns]). */
    private fun forgetSetup(setup: Int) {
        if (account == null || keys(setup) == null) return
        for (vault in all.filter { it.generation == setup }) forgetVault(vault, isLast = false, safeHolds = 0L)
        release(setup)
        // one made on another phone since is looked for at once
        restoreLook = VaultLook()
    }

    /** What a payment from one of the account's addresses costs, [extra] included, as its Review prices it (iOS
     *  `estimateSpendingAddressWithdrawalFee(...).total(extra: 0)`): built as [payFrom]'s send builds it. */
    private suspend fun leastFee(index: Int, to: String, amount: Long, extra: Long = 0L): Long = withContext(Dispatchers.IO) {
        val address = walletManager.deriveSpendingAddress(index)
        val engine = walletEngine.get()
        val quantum = WalletManager.isQuantumIndex(index)
        // a regular source's send leaves its mining rewards out, as [KaspaWalletEngine.sendSpendingPayment] does
        val coins = engine.fetchUtxosOrThrow(address).filter { quantum || !it.utxoEntry.isCoinbase }
        payerFee(
            coins, quantum, ContractSpend.script(to).size, WalletManager.signatureScriptSize(index), amount, extra,
            listed = { if (quantum) emptyList() else engine.fetchListedUtxosOrThrow(address) },
        ) { engine.isReserved(it.outpoint) }
    }

    /** A payment from one of the account's addresses (never the Chatting Address): iOS `sendFromSpendingAddress`. */
    private suspend fun payFrom(index: Int, to: String, amount: Long, extra: Long, expectedFee: Long): String =
        walletService.get().payInKaspa(toAddress = to, amountSompi = amount, sourceSpendingIndex = index, extraFeeSompi = extra, expectedFeeSompi = expectedFee).lowercase()

    /** A new vault, with keys of its own whatever its wait: its backup coin, paid by the address picked for it (owner, 2026-12-16),
     *  so it's restorable the moment it's on the list. */
    suspend fun planCreate(wait: Int, payerIndex: Int): VaultPlan = onActor {
        load()
        val setup = generation
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        if (!WaitingPeriod.isValid(wait) || keys(setup) == null || IS_COMING_SOON) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val coins = readMarkers(root, setup)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // a slot never used here first; one a deleted vault left is as good, its number is new
        val taken = coins.map { it.slot }.toSet() + all.filter { it.generation == setup }.map { it.slot }
        val before = deleted.map { VaultID(it) }.filter { it.generation == setup }.map { it.slot }.toSet()
        val free = (0 until VaultMarker.SLOTS).filter { it !in taken }
        // the one whose coin got no answer, tried again: the same, never a second beside it (audit 2026-12-16 VA-14)
        val again = all.firstOrNull { it.generation == setup && it.wait == wait && it in missingMarkers }
        var made = again
        while (made == null) {
            val slot = free.firstOrNull { it !in before } ?: free.firstOrNull() ?: throw VaultException(VaultException.Kind.TOO_MANY)
            val picked = VaultID(setup, slot, java.security.SecureRandom().nextInt(VaultID.NONCES), wait)
            if (picked.raw !in deleted) made = picked
        }
        val vault: VaultID = made
        val address = VaultMarker.address(root, setup, vault.slot, false) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val backupName = covenantText(R.string.vault56_vault_backup_of, "%@: Vault Backup", short(vault))
        if (coins.any { it.vault == vault }) {
            // it went after all: nothing to pay
            missingMarkers.remove(vault)
            return@onActor VaultPlan(VaultPlan.Headline.CREATE, "", VaultPlan.Party(backupName, address, VaultPlan.Icon.VAULT)).also { it.made = vault }
        }
        val amount = VaultMarker.amount(vault, root, false)
        val payer = runCatching { walletManager.deriveSpendingAddress(payerIndex) }.getOrNull()
        if (payer == null || payer.equals(owner, ignoreCase = true)) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val paying = heldOn(payer)
        if (paying <= ContractSpend.plus(amount, 2_000_000L)) throw VaultException(VaultException.Kind.NOT_ENOUGH)
        val rate = networkRateNow(5.0)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val least = leastFee(payerIndex, address, amount)
        // enough left to be a coin of its own after it too
        val extra = if (paying - amount > 30_000_000L) extraFee(least, rate, amount, paying - amount) else 0L
        // priced again with the extra: it can take another coin
        val fee = if (extra > 0L) leastFee(payerIndex, address, amount, extra) else least
        val plan = VaultPlan(
            VaultPlan.Headline.CREATE,
            covenantText(R.string.vault56_marker_note, "This small coin stays on chain so your account's words can always find this vault. It comes back when you delete the vault."),
            VaultPlan.Party(backupName, address, VaultPlan.Icon.VAULT),
        )
        plan.from += VaultPlan.Party(walletManager.ownAddressLabel(payer) ?: "", payer, VaultPlan.Icon.WALLET)
        plan.fromCanChange = true
        plan.groups = listOf(covenantText(R.string.vault56_group_own_coin, "This vault's backup coin"))
        plan.sompi = amount
        plan.fee = fee
        plan.leavesYou = true
        plan.made = vault
        plan.steps += VaultPlan.Step(0) {
            onActor {
                if (account != owner) throw VaultException(VaultException.Kind.SIGNED_OUT)
                // on the list before it's paid: K closed in between, [checkBackup] looks whether it went
                if (again == null) vaults = (vaults + vault).sorted()
                safeFirst.remove(setup)
                markerSentAt[vault] = now()
                keepSentAt()
                save()
                try {
                    payFrom(payerIndex, address, amount, extra, fee)
                } catch (e: Exception) {
                    if (account == owner) {
                        markerSentAt.remove(vault)
                        keepSentAt()
                        if (e is SendOutcomeUnknownException) {
                            // no answer: it may be there, so the vault stays and is looked at again, and takes nothing in until it's seen
                            // (audit 2026-12-16 VA-14)
                            missingMarkers += vault
                        } else if (again == null) {
                            vaults = vaults - vault
                            save()
                        }
                    }
                    throw e
                }
            }
        }
        plan.onEnd = {
            scope.launch { chain(vault) }
            null
        }
        plan
    }

    /** The setup's backup (owner, 2026-12-15: a vault is always restorable): every data coin of these keys, paid by the address
     *  picked through the temporary paying address, before the first vault can be made. Coins already there for these keys are
     *  kept (a try that stopped halfway), and so is what the temporary address still holds. */
    suspend fun planBackup(keys: VaultRecovery.Keys, payerIndex: Int): VaultPlan = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        if (IS_COMING_SOON) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // none on this phone: never before knowing there are none on chain. Taken for a try given up, the backup of vaults not found
        // yet would be sent back, and they'd be lost (2026-12-16)
        if (VaultRecovery.setups(prefs, owner).isEmpty() && restoreFromDataNow()) {
            hasLooked = true
            // these very keys: the last try got all of it out, and there's nothing more to pay (audit 2026-12-16 VR-8)
            if (VaultRecovery.keys(prefs, owner) != keys) throw VaultException(VaultException.Kind.FOUND_EARLIER)
        }
        // The first setup free: never one stream over two contents, and nothing linked to what was there
        var setup = generation
        var open: Pair<List<Long>, Map<Int, List<UtxoEntry>>>? = null
        while (open == null) {
            if (setup >= VaultData.GENERATIONS) throw VaultException(VaultException.Kind.NO_SETUPS_LEFT)
            val expected = VaultData.encode(keys, root, setup) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_THIS_VAULT)
            val read = readData(root, setup)
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
            var isTaken = setup in owedSetups
            var next = setup + 1
            if (!isTaken && read.isNotEmpty()) {
                // any of it exactly these keys': a try that stopped goes on, whatever a stranger sent there
                val isOurs = (0 until VaultData.COINS).any { index -> read[index].orEmpty().any { it.utxoEntry.amount == expected[index] } }
                if (!isOurs) {
                    isTaken = true
                    if (isGivenUp(setup, read, root)) giveUp(setup)
                    if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
                }
            } else if (!isTaken && dataSentAt.isEmpty() && unfinished["$setup"] == null) {
                val first = VaultData.address(root, setup, 0)
                if (first != null) {
                    val activity = network.lastActivity(listOf(first))
                    if (activity != null) {
                        isTaken = activity.isNotEmpty()
                    } else if (!VaultRecovery.hasGeneration(prefs, owner)) {
                        // no history to say, and nothing on this phone either: somewhere an earlier one wouldn't be, as a restore looks
                        // at every setup. Never a reason to stop (audit 2026-12-16 V8)
                        isTaken = true
                        next = 8 + java.security.SecureRandom().nextInt(16)
                    }
                    if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
                }
            }
            if (isTaken) {
                setup = next
                dataSentAt.clear()
                keepSentAt()
                VaultRecovery.setGeneration(prefs, setup, owner)
                save()
            } else {
                open = expected to read
            }
        }
        val chosen = setup
        val plan = backupPlan(listOf(Triple(chosen, open.first, open.second)), emptyList(), payerIndex, owner, root)
        plan.headline = VaultPlan.Headline.BACK_UP
        // before any of it is paid: whatever this stops at is found again, or comes back (audit 2026-12-16 VA-4)
        plan.onFirst = {
            scope.launch {
                if (account == owner) {
                    unfinished["$chosen"] = now() / 1000.0
                    save()
                }
            }
        }
        plan.onEnd = { allSent ->
            if (allSent) scope.launch {
                if (account == owner) {
                    rememberPayer(payerIndex)
                    // kept on this phone; on chain as data coins, so the account's words alone bring it back anywhere
                    keep(keys, chosen)
                }
            }
            null
        }
        plan
    }

    /** Whether what's on a setup's data addresses is a try nobody finished, whose coins can come back (audit 2026-12-16 VA-6). */
    private suspend fun isGivenUp(setup: Int, data: Map<Int, List<UtxoEntry>>, root: ByteArray): Boolean {
        val reading = reading(data, root, setup)
        val markers = readMarkers(root, setup)
        return when (reading) {
            VaultData.Reading.Newer -> throw VaultException(VaultException.Kind.MADE_WITH_NEWER)
            is VaultData.Reading.Found -> throw VaultException(VaultException.Kind.FOUND_EARLIER)
            VaultData.Reading.Older -> true
            VaultData.Reading.Incomplete, VaultData.Reading.Unreadable -> {
                if (markers.any { it.vault != null }) {
                    if (isMostlyThere(data)) throw VaultException(VaultException.Kind.UNREADABLE)
                    // strangers' coins on an old setup's addresses, most likely: left alone, and the next setup is used
                    return false
                }
                if (reading != VaultData.Reading.Incomplete) return false
                // another phone may be at it this minute (audit 2026-12-17 V6): then the next setup is used, and this one left alone
                val score = network.virtualDaaScore() ?: throw VaultException(VaultException.Kind.NO_NODE)
                data.values.all { coins -> coins.all { it.utxoEntry.blockDaaScore > 0 && ContractSpend.plus(it.utxoEntry.blockDaaScore, 18_000L) < score } }
            }
        }
    }

    /** What's missing of the backup, sent again: the data coins and markers [checkBackup] didn't find. */
    suspend fun planRepair(): VaultPlan = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        val setups = ArrayList<Triple<Int, List<Long>, Map<Int, List<UtxoEntry>>>>()
        val markers = ArrayList<VaultID>()
        // none of it there any more: reset elsewhere, and never paid for again ([isBackupGoneFlow])
        for (setup in VaultRecovery.setups(prefs, owner).keys.sorted()) {
            if (backupLooks[setup]?.isGone == true) continue
            val keys = keys(setup) ?: continue
            val expected = VaultData.encode(keys, root, setup) ?: continue
            setups += Triple(setup, expected, readData(root, setup))
            val there = readMarkers(root, setup).mapNotNull { it.vault }.toSet()
            markers += all.filter { it.generation == setup && it !in there }
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        }
        val plan = backupPlan(setups, markers, null, owner, root)
        plan.headline = VaultPlan.Headline.BACK_UP_AGAIN
        plan.onEnd = { allSent ->
            if (allSent) needsBackup = false
            null
        }
        plan
    }

    /** Data coins and markers paid from the temporary address, filled first by one ordinary send from the payer: exactly what they
     *  and their fees take, worked out by building every one of them. */
    private suspend fun backupPlan(
        setups: List<Triple<Int, List<Long>, Map<Int, List<UtxoEntry>>>>, markers: List<VaultID>, picked: Int?, owner: String, root: ByteArray,
    ): VaultPlan {
        val sends = ArrayList<VaultPayment>()
        for ((setup, expected, there) in setups) {
            for (index in 0 until VaultData.COINS) {
                if (there[index].orEmpty().any { it.utxoEntry.amount == expected[index] }) continue
                val address = VaultData.address(root, setup, index) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
                sends += VaultPayment(address, expected[index]) { scope.launch { dataSentAt[setup * 100 + index] = now(); keepSentAt() } }
            }
        }
        for (vault in markers) {
            val address = VaultMarker.address(root, vault.generation, vault.slot, false) ?: continue
            sends += VaultPayment(address, VaultMarker.amount(vault, root, false)) { scope.launch { markerSentAt[vault] = now(); keepSentAt() } }
        }
        val plan = VaultPlan(
            VaultPlan.Headline.BACK_UP,
            covenantText(R.string.vault56_backup_note, "About 10 KAS is kept on chain as a backup, so your account's words alone restore your vaults. It comes back when you reset."),
            VaultPlan.Party(covenantText(R.string.vault56_vault_backup, "Vault Backup"), null, VaultPlan.Icon.VAULT),
        )
        plan.groups = listOf(covenantText(R.string.vault56_group_payment, "Payment for the backup"), covenantText(R.string.vault56_group_backup_coins, "Backup coins"))
        plan.isChained = true
        plan.leavesYou = true
        if (sends.isEmpty()) return plan
        val fund = fund(root, setups.lastOrNull()?.first ?: generation) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        payNow(sends, fund, plan, picked, owner)
        return plan
    }

    /** Coins of exact amounts paid from a temporary KIP-22 address, filled first by one ordinary send from the payer (group 0): the
     *  steps of [plan], what they cost, and who pays. Inheritance's backup goes out this way too (iOS `pay`). */
    suspend fun pay(sends: List<VaultPayment>, fund: VaultFund, plan: VaultPlan, payerIndex: Int?, owner: String): Unit = onActor { payNow(sends, fund, plan, payerIndex, owner) }

    private suspend fun payNow(sends: List<VaultPayment>, fund: VaultFund, plan: VaultPlan, picked: Int?, owner: String) {
        val rate = networkRateNow(CHAINED_SECONDS)
        // what each of them pays the network
        val trial = UtxoEntry(
            fund.address, com.kachat.app.services.Outpoint("00".repeat(32), 0),
            com.kachat.app.services.UtxoData(10_000_000_000L, com.kachat.app.services.ScriptPublicKey(KachatNames.hex(fund.script)), 0L, false),
        )
        val each = withContext(Dispatchers.Default) { sends.map { it.fee(fund, trial, rate) } }
        val fees = each.fold(0L) { s, f -> ContractSpend.plus(s, f) }
        val coins = sends.fold(0L) { s, p -> ContractSpend.plus(s, p.sompi) }
        val needed = ContractSpend.plus(coins, fees)
        // a payment for it that went out and isn't there yet counts: never paid twice (audit 2026-12-17 T-A)
        val coming = onItsWayNow(fund.address)
        val onFund = heldOn(fund.address)
        val have = ContractSpend.plus(onFund, coming)
        // never one on top of a payment still coming: the two could land apart. Short once it's there (fees went up meanwhile), the
        // next try pays the rest
        val short = if (needed > have && coming == 0L) maxOf(needed - have, 20_000_000L) else 0L
        plan.sompi = coins
        plan.fee = fees
        plan.through = fund.address
        if (fees > 50_000_000L) {
            val busy = covenantText(R.string.vault56_busy_note, "The network is busy right now, so the fee is higher than usual. You can wait for a quieter time and pay much less.")
            plan.note = busy + if (plan.note.isEmpty()) "" else "\n\n" + plan.note
        }
        if (short > 0) {
            val index = picked ?: payerIndex(ContractSpend.plus(short, 5_000_000L))
            val payer = index?.let { runCatching { walletManager.deriveSpendingAddress(it) }.getOrNull() }
            if (index == null || payer == null || owner != account) throw VaultException(VaultException.Kind.NOT_ENOUGH)
            val paying = heldOn(payer)
            if (paying <= short) throw VaultException(VaultException.Kind.NOT_ENOUGH)
            val least = leastFee(index, fund.address, short)
            val extra = extraFee(least, rate, short, paying - short)
            // priced again with the extra: it can take another coin
            val fee = if (extra > 0L) leastFee(index, fund.address, short, extra) else least
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
            plan.fee = ContractSpend.plus(plan.fee, fee)
            plan.from.clear()
            plan.from += VaultPlan.Party(walletManager.ownAddressLabel(payer) ?: "", payer, VaultPlan.Icon.WALLET)
            plan.fromCanChange = true
            plan.steps += VaultPlan.Step(0) {
                onActor {
                    if (account != owner) throw VaultException(VaultException.Kind.SIGNED_OUT)
                    val key = fund.address.lowercase()
                    val before = fundings[key]
                    // kept before it goes: K closed in between still knows there's one
                    fundings[key] = Funding(null, ContractSpend.plus(short, coming), now())
                    save()
                    val txId = try {
                        payFrom(index, fund.address, short, extra, fee)
                    } catch (e: Exception) {
                        if (account == owner) {
                            // no answer: followed by its id, so another address never pays for the same again
                            if (e is SendOutcomeUnknownException) fundings[key]?.txId = e.txId.lowercase()
                            else if (before != null) fundings[key] = before else fundings.remove(key)
                            save()
                        }
                        throw e
                    }
                    if (account == owner) {
                        fundings[key]?.txId = txId
                        save()
                    }
                    // the rest is paid from it
                    waitForFunding(fund.address, needed, owner)
                    txId
                }
            }
        } else if (coming > 0) {
            val wanted = minOf(needed, have)
            val txId = fundings[fund.address.lowercase()]?.txId ?: ""
            plan.from.clear()
            plan.from += VaultPlan.Party(covenantText(R.string.vault56_payment_on_way, "Your payment, already on its way"), fund.address, VaultPlan.Icon.VAULT)
            plan.leavesYou = false
            plan.steps += VaultPlan.Step(0) {
                onActor {
                    if (account != owner) throw VaultException(VaultException.Kind.SIGNED_OUT)
                    waitForFunding(fund.address, wanted, owner)
                    txId
                }
            }
        } else {
            plan.from.clear()
            plan.from += VaultPlan.Party(covenantText(R.string.vault56_left_of_last_try, "What's left of your last try"), fund.address, VaultPlan.Icon.VAULT)
        }
        val change = ArrayList<UtxoEntry>()
        for ((send, fee) in sends.zip(each)) {
            plan.steps += VaultPlan.Step(1) {
                onActor {
                    if (account != owner) throw VaultException(VaultException.Kind.SIGNED_OUT)
                    // a node that hasn't seen the one before it yet refuses this one: a moment, then again
                    var tries = 0
                    while (true) {
                        try {
                            val node = nodeCoins(listOf(fund.address)).filter {
                                !OutpointReservations.shared.isReserved(it.outpoint) && it.utxoEntry.isPlainSpendable && !isSpentHere(coinName(it))
                            }
                            val known = node.map { coinName(it) }.toSet()
                            val utxos = node + change.filter { coinName(it) !in known && !isSpentHere(coinName(it)) }
                            val transaction = withContext(Dispatchers.Default) { send.transaction(fund, utxos, fee) }
                            val txId = submit(transaction, leaves = false)
                            markSpent(transaction)
                            // its change pays for the next one before any node lists it
                            if (transaction.outputs.size > send.outputs.size) {
                                val rest = transaction.outputs.last()
                                change += UtxoEntry(
                                    fund.address, com.kachat.app.services.Outpoint(txId, send.outputs.size),
                                    com.kachat.app.services.UtxoData(rest.amount, com.kachat.app.services.ScriptPublicKey(rest.scriptPublicKey.scriptPublicKey), 0L, false),
                                )
                            }
                            send.sent()
                            return@onActor txId
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            tries += 1
                            // no answer says nothing: never a second one beside it
                            if (tries >= 8 || e is SendOutcomeUnknownException || account != owner) throw e
                            delay(1_500L)
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    ""
                }
            }
        }
    }

    /** What an ordinary send pays over the least to go in at the network's rate: at most 0.1 KAS, and only when its address has
     *  that left. */
    private fun extraFee(least: Long, rate: Double, sompi: Long, left: Long): Long {
        val storage = KaspaMass.storageMass(listOf(ContractSpend.plus(sompi, left)), if (left > least) listOf(sompi, left - least) else listOf(sompi))
        val extra = WaitingPeriod.priced(least, rate, storage, Long.MAX_VALUE, maxOf(least, VaultPayment.MOST_FEE_SOMPI)) - least
        return if (left > ContractSpend.plus(least, extra)) extra else 0L
    }

    /** What was paid to a temporary address and isn't there yet. 0 once it landed, or when the network doesn't have it any more.
     *  Throws when no node answered. */
    suspend fun onItsWay(address: String): Long = onActor { onItsWayNow(address) }

    private suspend fun onItsWayNow(address: String): Long {
        load()
        val key = address.lowercase()
        val owner = account ?: return 0L
        val funding = fundings[key] ?: return 0L
        suspend fun hasLanded(): Boolean = nodeCoins(listOf(address)).any { coin ->
            funding.txId?.let { coin.outpoint.transactionId.lowercase() == it } ?: (coin.utxoEntry.amount == funding.sompi)
        }
        fun forget() {
            if (owner != account || fundings[key]?.txId != funding.txId) return
            fundings.remove(key)
            save()
        }
        if (hasLanded()) { forget(); return 0L }
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val age = now() - funding.at
        val txId = funding.txId
        if (txId == null) {
            // no answer, or K closed before it came: still coming for ten minutes (audit 2026-12-17-2)
            if (age > 600_000L) { forget(); return 0L }
            return funding.sompi
        }
        if (age < 120_000L) return funding.sompi
        if (network.inMempool(txId)) return funding.sompi
        // into a block between the two looks
        if (hasLanded()) { forget(); return 0L }
        if (age <= 900_000L) return funding.sompi
        forget()
        return 0L
    }

    /** Whether one is, as far as anybody can tell: nothing is let go of before it's there. */
    suspend fun isFundingComing(address: String): Boolean = onActor { isFundingComingNow(address) }

    private suspend fun isFundingComingNow(address: String): Boolean {
        if (fundings[address.lowercase()] == null) return false
        val sompi = quietly { onItsWayNow(address) } ?: return true
        return sompi > 0 || fundings[address.lowercase()] != null
    }

    /** Until the payment is in a block, however busy the network is: ten minutes, then it's said, and a try again goes on waiting. */
    private suspend fun waitForFunding(address: String, needed: Long, owner: String) {
        repeat(300) {
            if (account != owner) throw VaultException(VaultException.Kind.SIGNED_OUT)
            val now = quietly { heldOn(address) }
            if (now != null && now >= needed) {
                fundings.remove(address.lowercase())
                save()
                return
            }
            delay(2_000L)
        }
        throw VaultException(VaultException.Kind.STILL_WAITING)
    }

    /** Everything on a vault's addresses handed out so far, as spends of at most eight coins of one address. */
    private suspend fun batches(vault: VaultID): List<Pair<WaitingPeriod, List<UtxoEntry>>> {
        val rules = chain(vault)
        if (rules.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // what isn't held at the current one (more coins than a spend takes, something added late) is on one before it
        val byAddress = rules.take(currentIndex(vault) + 2).associateBy { it.address.lowercase() }
        val coins = ripe(ownCoins(byAddress.keys.toList())).filter { it.utxoEntry.isPlainSpendable && it.utxoEntry.amount >= 1_000_000L && !isSpentHere(coinName(it)) }
        val found = ArrayList<Pair<WaitingPeriod, List<UtxoEntry>>>()
        for ((address, heldThere) in UtxosByAddress.group(coins, byAddress.keys)) {
            val rule = byAddress[address] ?: continue
            for (batch in split(heldThere)) found += rule to batch
        }
        return found.sortedBy { it.first.index }
    }

    private fun party(vault: VaultID, spends: List<Pair<WaitingPeriod, List<UtxoEntry>>>): VaultPlan.Party {
        val addresses = spends.map { it.first.address }.toSet()
        return VaultPlan.Party(short(vault), if (addresses.size == 1) addresses.first() else null, VaultPlan.Icon.VAULT)
    }

    private fun onHoldParty(address: String?): VaultPlan.Party = VaultPlan.Party(covenantText(R.string.vault56_on_hold, "On Hold"), address, VaultPlan.Icon.HOURGLASS)

    private suspend fun coinOrGone(hold: WaitingPeriodHold, owner: String): UtxoEntry {
        val coin = coin(hold)
        if (coin == null || owner != account) {
            refreshNow()
            throw VaultException(VaultException.Kind.GONE)
        }
        return coin
    }

    /** One withdrawal to the Safe Address, signed by the Recovery Phrase typed in (never kept): the account's words can't cancel. */
    suspend fun planCancel(hold: WaitingPeriodHold, recoveryWords: List<String>): VaultPlan = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val rule = rule(hold) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val keys = hold.vault?.let { keys(it.generation) } ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val key = VaultRecovery.recoveryKey(recoveryWords, keys) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_THIS_VAULT)
        val coin = coinOrGone(hold, owner)
        val transaction = withContext(Dispatchers.Default) { rule.cancel(coin, key, urgentRate()) }
        val plan = VaultPlan(
            VaultPlan.Headline.CANCEL_SEND, covenantText(R.string.vault56_cancel_note, "It never reaches %@. It goes to your Safe Address, not back into the vault.", title(hold)),
            VaultPlan.Party(covenantText(R.string.vault56_safe_address, "Safe Address"), rule.safeAddress, VaultPlan.Icon.VAULT),
        )
        plan.from += onHoldParty(hold.address)
        plan.groups = listOf(covenantText(R.string.vault56_group_cancel, "Cancel the withdrawal"))
        plan.add(transaction, fee(transaction, listOf(coin)))
        plan.steps += step(0, transaction, owner, leaves = true, stops = hold.txId) { close(hold.txId, WaitingPeriodHold.End.CANCELLED, it) }
        plan
    }

    /** Speed Up (owner, 2026-12-16): one withdrawal to who it was started for, now, signed by the Recovery Phrase typed in. */
    suspend fun planHurry(hold: WaitingPeriodHold, recoveryWords: List<String>): VaultPlan = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val rule = rule(hold) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val keys = hold.vault?.let { keys(it.generation) } ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val proof = hold.proof?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }
        if (proof == null || !hold.isKnown) throw VaultException(VaultException.Kind.UNKNOWN_RECIPIENT)
        val key = VaultRecovery.recoveryKey(recoveryWords, keys) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_THIS_VAULT)
        val coin = coinOrGone(hold, owner)
        val rate = urgentRate()
        val transaction = withContext(Dispatchers.Default) { rule.hurry(coin, hold.to, proof, key, rate) }
        val plan = VaultPlan(
            VaultPlan.Headline.SPEED_UP, covenantText(R.string.vault56_hurry_note, "It goes out now instead of waiting, and can't be cancelled after that."),
            VaultPlan.Party(title(hold), hold.to, VaultPlan.Icon.PERSON),
        )
        plan.from += onHoldParty(hold.address)
        plan.groups = listOf(covenantText(R.string.vault56_group_send_now, "Send it now"))
        plan.add(transaction, fee(transaction, listOf(coin)))
        plan.steps += step(0, transaction, owner, leaves = true) { close(hold.txId, WaitingPeriodHold.End.SENT, it) }
        plan
    }

    /** Put Back in Vault (owner, 2026-12-16): one withdrawal back into the vault, signed by the account's words. Straight to the
     *  address the vault is on now (iOS 75f61141, owner 2026-12-21), never one it already used. Nothing but the words and a node is
     *  needed, so it works for one found with no history. */
    suspend fun planBack(hold: WaitingPeriodHold): VaultPlan = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        val vault = hold.vault ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val rule = rule(hold) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        // the last rule has none after it: Send to Safe Address is its way back (iOS 953af3a1, audit 2026-12-21 L-Vaults)
        if (rule.isLast) throw WaitingPeriodException(WaitingPeriod.Failure.LAST_ADDRESS)
        val rules = chain(vault)
        if (owner != account || rules.isEmpty()) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val coin = coinOrGone(hold, owner)
        // how far along the vault is as a node has it, all 1,000 addresses: another phone may have moved it on, and a Put Back to an
        // address already used lands where its key is on chain (iOS 953af3a1, audit 2026-12-21 L-Vaults). A read that fails falls
        // back to where this phone has it: Kaspa landing on a used rule is walked on
        try {
            lookThrough(vault, owner)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        // where the vault is now, or the one after the hold's if this phone hasn't seen it move that far
        val target = rules.getOrNull(maxOf(currentIndex(vault), rule.index + 1)) ?: throw WaitingPeriodException(WaitingPeriod.Failure.LAST_ADDRESS)
        val rate = urgentRate()
        val transaction = withContext(Dispatchers.Default) { rule.back(coin, target, rules, root, rate) }
        val plan = VaultPlan(
            VaultPlan.Headline.PUT_BACK, covenantText(R.string.vault56_back_note, "It goes back into your vault. Sending it again starts a new wait."),
            VaultPlan.Party(short(vault), target.address, VaultPlan.Icon.VAULT),
        )
        plan.from += onHoldParty(hold.address)
        plan.groups = listOf(covenantText(R.string.vault56_group_back, "Back into the vault"))
        plan.add(transaction, fee(transaction, listOf(coin)))
        plan.steps += step(0, transaction, owner, leaves = false, stops = hold.txId) {
            ownWalks += it.lowercase()
            close(hold.txId, WaitingPeriodHold.End.BACK, it)
        }
        plan
    }

    /** Everything in the vault to the Safe Address, signed by the Recovery Phrase typed in: what to do the moment a withdrawal you
     *  didn't start shows up, or the account's words may have leaked. Withdrawals on hold are cancelled first. */
    suspend fun planSweep(vault: VaultID, recoveryWords: List<String>): VaultPlan = onActor {
        load()
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val keys = keys(vault.generation) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val key = VaultRecovery.recoveryKey(recoveryWords, keys) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_THIS_VAULT)
        val plan = VaultPlan(
            VaultPlan.Headline.SWEEP,
            covenantText(R.string.vault56_sweep_note, "Every withdrawal on hold is cancelled and everything in the vault goes to your Safe Address. Do this if your account's words may have leaked."),
            VaultPlan.Party(covenantText(R.string.vault56_safe_address, "Safe Address"), null, VaultPlan.Icon.VAULT),
        )
        val landing = ArrayList<String>()
        plan.groups = listOf(covenantText(R.string.vault56_group_cancel, "Cancel the withdrawal"), covenantText(R.string.vault56_group_everything, "Everything in the vault"))
        lookThrough(vault, owner)
        val rate = urgentRate()
        // a stranger's coin there too: nothing is left where only these words could move it (iOS 953af3a1, audit 2026-12-21 M2)
        for (hold in (waiting + strays).filter { it.vault == vault }) {
            val rule = rule(hold) ?: continue
            val coin = coin(hold) ?: continue
            if (owner != account) continue
            // too small to move: the rest still goes
            val transaction = runCatching { rule.cancel(coin, key, rate) }.getOrNull() ?: continue
            landing += rule.safeAddress
            plan.add(transaction, fee(transaction, listOf(coin)))
            plan.steps += step(0, transaction, owner, leaves = true, stops = hold.txId) { close(hold.txId, WaitingPeriodHold.End.CANCELLED, it) }
        }
        if (plan.steps.isNotEmpty()) plan.from += onHoldParty(null)
        val spends = batches(vault)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        for ((rule, coins) in spends) {
            val transaction = runCatching { rule.recover(coins, key, rate) }.getOrNull() ?: continue
            landing += rule.safeAddress
            plan.add(transaction, fee(transaction, coins))
            // on to the next address, so the next sweep has a Safe Address of its own
            plan.steps += step(1, transaction, owner, leaves = true) { advance(vault, rule.index + 1) }
        }
        // each has its own: one is shown, several are named
        if (landing.toSet().size == 1) plan.to.address = landing.first()
        if (spends.isNotEmpty()) plan.from.add(0, party(vault, spends))
        if (plan.steps.isEmpty()) throw VaultException(VaultException.Kind.NOTHING_TO_MOVE)
        plan
    }

    /** Vaults' Kaspa to their Trusted Address, at once, signed by the account's words: withdrawals on hold first, then every rule up
     *  to just past the current one. The contracts allow the Trusted Address only. [only] null: every vault of the setup in use and
     *  its Safe Address (I Lost My Recovery Phrase). One: a vault whose Recovery Phrase was let go of. */
    suspend fun planEscape(only: VaultID?): VaultPlan = onActor {
        load()
        val setup = only?.generation ?: generation
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        val keys = keys(setup) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        // everything means the ones made on another phone too, with what they have on hold (audit 2026-12-16 VA-3)
        if (only == null && adopt(readMarkers(root, setup), setup, root)) refreshNow()
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        val ids = only?.let { listOf(it) } ?: all.filter { it.generation == setup }
        for (vault in ids) lookThrough(vault, owner)
        val rate = urgentRate()
        val plan = VaultPlan(
            if (only == null) VaultPlan.Headline.SEND_ALL_TO_TRUSTED else VaultPlan.Headline.SEND_TO_TRUSTED,
            if (only == null) covenantText(
                R.string.vault56_escape_all_note,
                "Everything in your Timed Vaults goes to your Trusted Address now, with no wait: Kaspa in them, withdrawals waiting to leave, and your Safe Address. Then you can make a new vault.",
            ) else covenantText(R.string.vault56_escape_one_note, "Everything in this vault goes to its Trusted Address now, with no wait."),
            VaultPlan.Party(covenantText(R.string.vault56_trusted_address, "Trusted Address"), ContractSpend.addressOf(keys.trusted), VaultPlan.Icon.TRUSTED),
        )
        plan.groups = listOf(
            covenantText(R.string.vault56_group_holds, "Withdrawals on hold"), covenantText(R.string.vault56_group_everything, "Everything in the vault"),
            covenantText(R.string.vault56_safe_address, "Safe Address"),
        )
        for (hold in (waiting + strays).filter { h -> h.vault?.let { it in ids } ?: false }) {
            val rule = rule(hold) ?: continue
            val coin = coin(hold) ?: continue
            if (owner != account) continue
            val transaction = runCatching { rule.escapeHold(coin, root, rate) }.getOrNull() ?: continue
            plan.add(transaction, fee(transaction, listOf(coin)))
            plan.steps += step(0, transaction, owner, leaves = true, stops = hold.txId) { close(hold.txId, WaitingPeriodHold.End.ESCAPED, it) }
        }
        if (plan.steps.isNotEmpty()) plan.from += onHoldParty(null)
        for (vault in ids) {
            val spends = batches(vault)
            if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
            for ((rule, coins) in spends) {
                val transaction = runCatching { rule.escape(coins, root, rate) }.getOrNull() ?: continue
                plan.add(transaction, fee(transaction, coins))
                // this rule's key is on chain then: what arrives next goes to the one after it
                plan.steps += step(1, transaction, owner, leaves = true) { advance(vault, rule.index + 1) }
            }
            if (spends.isNotEmpty()) plan.from += party(vault, spends)
        }
        // one vault's too: nothing else could take Kaspa from a Safe Address whose phrase was let go of (audit 2026-12-16 VR-7)
        for (place in safeCoins(setup, only)) {
            for (batch in place.coins.chunked(WaitingPeriod.MAX_COINS)) {
                if (!isWorthMoving(batch)) continue
                val transaction = runCatching { WaitingPeriod.escapeSafe(batch, place.place, keys.safe, keys.trusted, root, rate) }.getOrNull() ?: continue
                plan.add(transaction, fee(transaction, batch))
                plan.steps += step(2, transaction, owner, leaves = true)
            }
            plan.from += VaultPlan.Party(covenantText(R.string.vault56_safe_address, "Safe Address"), place.address, VaultPlan.Icon.VAULT)
        }
        if (only != null && plan.steps.isEmpty()) throw VaultException(VaultException.Kind.NOTHING_TO_MOVE)
        plan
    }

    /** Everything on every Safe Address to [destination], signed with the Recovery Phrase's Safe Address key (typed in, never
     *  kept): each emptied whole, eight coins a spend, so no address whose key this shows still holds anything. */
    suspend fun planMoveFromSafe(destination: String, recoveryWords: List<String>): VaultPlan = onActor {
        load()
        val setup = generation
        val owner = account ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val keys = keys(setup) ?: throw VaultException(VaultException.Kind.SIGNED_OUT)
        val root = root(owner)
        val key = VaultRecovery.safeKey(recoveryWords, keys) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_THIS_VAULT)
        if (!KaspaAddress.isValidOnActiveNetwork(destination)) throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
        val to = ContractSpend.script(destination)
        VaultInheritanceHooks.refusal(destination)?.let { throw VaultException(VaultException.Kind.REFUSED, it) }
        // what another phone moved further along too, and vaults made there, as an escape does (iOS 734f65fe, audit 2026-12-31)
        if (adopt(readMarkers(root, setup), setup, root)) refreshNow()
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        for (vault in all.filter { it.generation == setup }) lookThrough(vault, owner)
        val places = safeCoins(setup)
        if (owner != account) throw VaultException(VaultException.Kind.SIGNED_OUT)
        if (places.isEmpty()) throw VaultException(VaultException.Kind.NOTHING_TO_MOVE)
        val rate = networkRateNow()
        val plan = VaultPlan(
            VaultPlan.Headline.MOVE_FROM_SAFE, VaultInheritanceHooks.depositNote(destination) ?: "",
            VaultPlan.Party(walletManager.ownAddressLabel(destination) ?: "", destination, VaultPlan.Icon.WALLET),
        )
        plan.groups = listOf(covenantText(R.string.vault56_safe_address, "Safe Address"))
        for (place in places) {
            for (batch in place.coins.chunked(WaitingPeriod.MAX_COINS)) {
                if (!isWorthMoving(batch)) continue
                val transaction = withContext(Dispatchers.Default) { WaitingPeriod.spendSafe(batch, place.place, to, key, keys.trusted, root, rate) }
                plan.add(transaction, fee(transaction, batch))
                plan.steps += step(0, transaction, owner, leaves = true)
            }
            plan.from += VaultPlan.Party(covenantText(R.string.vault56_safe_address, "Safe Address"), place.address, VaultPlan.Icon.VAULT)
        }
        plan.onEnd = {
            usedTakeOutAddress(destination)
            null
        }
        plan
    }

    /** Null when the network couldn't be asked, or there's nothing. */
    private suspend inline fun <T> quietly(block: () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't be read: ${e.message}")
        null
    }

    companion object {
        /** [leastFee]'s pricing, pure: a payment of [amount] from [coins] with [extra] on top, what it spends less what it pays out
         *  (its fee, the extra in it, and change too small to keep). A regular source the payment empties ([listed]: the coins a node
         *  lists on it) has its change moved to a fresh quantum address, a byte longer, 11 grams: priced so, or the send pays more
         *  than the Review showed and is refused (2026-12-20). */
        internal suspend fun payerFee(
            coins: List<UtxoEntry>, quantum: Boolean, recipientScriptLen: Int, signatureScriptSize: Int, amount: Long, extra: Long,
            listed: suspend () -> List<UtxoEntry>, isReserved: (UtxoEntry) -> Boolean,
        ): Long {
            fun priced(changeScriptLen: Int) = com.kachat.app.util.SendFeeModel.estimate(
                utxos = coins, manual = if (quantum) com.kachat.app.util.KaspaUtxoSelector.quantumSourceCoins(coins) else null, amountSompi = amount,
                recipientScriptLen = recipientScriptLen,
                changeScriptLen = changeScriptLen,
                signatureScriptSize = signatureScriptSize,
                extraFeeSompi = extra,
            )
            var estimate = priced(if (quantum) com.kachat.app.util.SendFeeModel.P2SH_SCRIPT_LEN else com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN)
            if (!quantum && com.kachat.app.services.SourceEmptiedRule.emptiesSource(listed(), estimate.spentOutpoints, isReserved)) {
                estimate = priced(com.kachat.app.util.SendFeeModel.P2SH_SCRIPT_LEN)
            }
            return estimate.networkFeeSompi + estimate.foldedChangeSompi
        }

        private const val TAG = "TimedVaults"
        private const val DAY = 86_400_000L
        private const val COINBASE_MATURITY = 1_000L

        /** A bell row's target that opens Covenants (iOS `Covenants.bellTarget`). */
        const val BELL_TARGET = "route:covenants"

        /** The Vault (owner, 2026-12-14; Waiting Period was Coming Soon and nobody used it): on testnet first, while it's tested
         *  there; mainnet stays Coming Soon until the owner says so (iOS `isComingSoon`). */
        val IS_COMING_SOON: Boolean get() = !com.kachat.app.util.KaspaNetwork.isTestnet

        /** Anyone can send specks to an address that's been on chain, and no transaction can move them: up to this much on an
         *  address is nothing. */
        const val SPECK_SOMPI = 5_000_000L

        /** The least that's believed to be a withdrawal K didn't start. */
        const val LEAST_HOLD_SOMPI = 10_000_000L

        /** From this many left, the vault's card says it's nearly used up. */
        const val FEW_ADDRESSES_LEFT = 10

        /** Each of a chain of payments waits for the one before it, so each has to be quick. */
        const val CHAINED_SECONDS = 4.0

        /** The most a first vault's backup can cost (owner, 2026-12-15): 35 data coins at their largest, their fees, the payment
         *  that fills the temporary address, and the first vault's marker. Up to the next tenth of a Kaspa. */
        val BACKUP_MOST_SOMPI: Long = run {
            val most = VaultData.COINS * (VaultData.BASE + (1L shl 24) - 1 + VaultPayment.USUAL_FEE_SOMPI) + VaultMarker.BASE + (1L shl 24) - 1 + 2_000_000L + 5_000_000L
            (most + 9_999_999L) / 10_000_000L * 10_000_000L
        }

        /** What the payer of one more vault's backup coin must hold. */
        const val MARKER_PAYER_SOMPI = 100_000_000L

        internal fun foreignId(txId: String) = "waiting-foreign-$txId"

        internal fun amount(sompi: Long): String = WaitingPeriodText.amount(sompi)

        /** The ones still waiting, the next to leave first. */
        fun waiting(holds: List<WaitingPeriodHold>): List<WaitingPeriodHold> =
            holds.filter { it.outcome == null && it.goneAt == null && it.stray != true }.sortedBy { it.leavesAt }

        /** Strangers' coins at hold addresses ([WaitingPeriodHold.stray], iOS 953af3a1): on the vault's screen only. */
        fun strays(holds: List<WaitingPeriodHold>): List<WaitingPeriodHold> = holds.filter { it.outcome == null && it.goneAt == null && it.stray == true }

        /** Left, and not known yet where to. */
        fun left(holds: List<WaitingPeriodHold>): List<WaitingPeriodHold> =
            holds.filter { it.outcome == null && it.goneAt != null && it.stray != true }.sortedBy { it.leavesAt }

        /** The ones over, the newest first. */
        fun past(holds: List<WaitingPeriodHold>): List<WaitingPeriodHold> = holds.filter { it.outcome != null }.sortedByDescending { it.endedAt ?: it.startedAt }

        /** Everything under a rule, on hold or not, and on the Safe Addresses. */
        fun total(balances: Map<VaultID, Long>, holds: List<WaitingPeriodHold>, onSafe: Long): Long =
            (balances.values + waiting(holds).map { it.sompi }).fold(onSafe) { sum, sompi -> ContractSpend.plus(sum, sompi) }

        /** Who a send is for: "Unknown Recipient" when nobody knows, the name it was started with, else [titles]', else the address. */
        fun title(hold: WaitingPeriodHold, titles: Map<String, String>): String {
            if (!hold.isKnown) return covenantText(R.string.vault56_unknown_recipient, "Unknown Recipient")
            return hold.name?.takeIf { it.isNotEmpty() } ?: titles[hold.to] ?: "${hold.to.take(12)}...${hold.to.takeLast(6)}"
        }

        fun fee(transaction: RawTransaction, coins: List<UtxoEntry>): Long {
            val spent = spentCoins(transaction).toSet()
            val total = ContractSpend.total(coins.filter { coinName(it) in spent })
            val paid = transaction.outputs.fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
            return if (total > paid) total - paid else 0L
        }

        /** Specks anyone can send there don't stop the rest from moving. */
        fun isWorthMoving(coins: List<UtxoEntry>): Boolean = ContractSpend.total(coins) > SPECK_SOMPI

        /** One address's coins as spends of at most eight, the largest first. Specks no transaction can move by themselves are left
         *  out: they never stop the rest (audit 2026-12-16 VA-1). */
        fun split(coins: List<UtxoEntry>): List<List<UtxoEntry>> =
            coins.sortedByDescending { it.utxoEntry.amount }.chunked(WaitingPeriod.MAX_COINS).filter { isWorthMoving(it) }

        private fun unbound(coins: List<UtxoEntry>): List<UtxoEntry> = coins.map { if (it.utxoEntry.covenantId == null) it else it.copy(utxoEntry = it.utxoEntry.copy(covenantId = null)) }

        internal fun errorText(e: Throwable): String = com.kachat.app.util.UserFacingError.message(e, "Something went wrong. Try again.")
    }
}

/** What stopped one of [WaitingPeriodManager]'s (iOS `Failure`, `ActionFailure`, `BackupFailure`); [message] is the localized reason. */
class VaultException(val kind: Kind, private val text: String? = null) : IllegalStateException() {
    enum class Kind {
        SIGNED_OUT, GONE, OWN_ADDRESS, INHERITANCE, DELETED_VAULT, REFUSED,
        HOLDS_KASPA, NO_NODE, NOTHING_TO_MOVE, NOT_EMPTY, SAFE_HOLDS_KASPA, UNKNOWN_RECIPIENT, NOT_SEEN_LEAVING, EXPECTED,
        NOT_ENOUGH, NOT_ALL_SENT, STILL_WAITING, TOO_MANY, FOUND_EARLIER, UNREADABLE, MADE_WITH_NEWER, NO_SETUPS_LEFT,
    }

    /** One of iOS's `BackupFailure`s: answered, and it can't be read. */
    val isBackupFailure: Boolean get() = kind in setOf(Kind.NOT_ENOUGH, Kind.NOT_ALL_SENT, Kind.STILL_WAITING, Kind.TOO_MANY, Kind.FOUND_EARLIER, Kind.UNREADABLE, Kind.MADE_WITH_NEWER, Kind.NO_SETUPS_LEFT)

    override val message: String
        get() = text ?: when (kind) {
            Kind.SIGNED_OUT -> covenantText(R.string.vault56_sign_in_again, "Sign in again to do this.")
            Kind.GONE -> covenantText(R.string.covcorebb_already_left_or_back, "It has already left, or come back.")
            Kind.OWN_ADDRESS -> covenantText(R.string.vault56_own_address, "That's one of this vault's own addresses. Pick an address outside it.")
            Kind.INHERITANCE -> covenantText(
                R.string.vault56_to_inheritance,
                "A Timed Vault can't send to an Inheritance Vault, because that address could end before the wait is over. Take the Kaspa out first, then add it there.",
            )
            Kind.DELETED_VAULT -> covenantText(R.string.vault56_deleted_vault, "This address belongs to a vault you deleted. Kaspa sent there can't be found again.")
            Kind.REFUSED -> ""
            Kind.HOLDS_KASPA -> covenantText(R.string.vault56_holds_kaspa, "This vault holds Kaspa or has a withdrawal waiting. Move it out first.")
            Kind.NO_NODE -> covenantText(R.string.vault56_no_node, "No Kaspa node answered. Try again in a moment.")
            Kind.NOTHING_TO_MOVE -> covenantText(R.string.vault56_nothing_to_move, "There's no Kaspa here to move.")
            Kind.NOT_EMPTY -> covenantText(R.string.vault56_not_empty, "Your vaults or your Safe Address still hold Kaspa. Move it all out first.")
            Kind.SAFE_HOLDS_KASPA -> covenantText(R.string.vault56_safe_holds, "This vault's Safe Address still holds Kaspa. Move it out first.")
            Kind.UNKNOWN_RECIPIENT -> covenantText(R.string.vault56_unknown_recipient_long, "K can't find who this was for. Put it back in the vault, then send it again.")
            Kind.NOT_SEEN_LEAVING -> covenantText(
                R.string.vault56_not_seen_leaving,
                "Kaspa that was in this vault is gone, and K hasn't found where it went yet. Pull down to refresh, then try again.",
            )
            Kind.EXPECTED -> covenantText(R.string.vault56_expected, "A withdrawal from a Timed Vault is on its way to this vault. Wait until it arrives, or cancel it first.")
            Kind.FOUND_EARLIER -> covenantText(R.string.vault56_found_earlier, "K just found your earlier vaults on the Kaspa network. Close this to see them.")
            Kind.UNREADABLE -> covenantText(R.string.vault56_unreadable, "K found your vaults' backup but couldn't read it. Try again in a moment.")
            Kind.MADE_WITH_NEWER -> covenantText(R.string.vault56_made_with_newer, "This backup can't be read. It may have been made by a newer version of K.")
            Kind.NO_SETUPS_LEFT -> covenantText(R.string.vault56_no_setups_left, "This account has used every vault setup it can have. Use another account for new Timed Vaults.")
            Kind.NOT_ENOUGH -> covenantText(R.string.vault56_not_enough, "That address doesn't hold enough. Pick another, or add Kaspa to it.")
            Kind.STILL_WAITING -> covenantText(
                R.string.vault56_still_waiting,
                "The network is busy, and your payment isn't in yet. It isn't lost: try again and K keeps waiting for it, with nothing more to pay.",
            )
            Kind.NOT_ALL_SENT -> covenantText(R.string.vault56_not_all_sent, "Not every part of the backup went out. Try again: what went is kept.")
            Kind.TOO_MANY -> covenantText(R.string.vault56_too_many, "You have as many vaults as K can keep. Delete an empty one first.")
        }
}
