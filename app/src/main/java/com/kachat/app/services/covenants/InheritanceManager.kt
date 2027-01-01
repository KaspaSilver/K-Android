package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.kachat.app.R
import com.kachat.app.models.displayName
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.ColdStorageManager
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.MultisigManager
import com.kachat.app.services.NodePoolManager
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaExtendedPublicKey
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random

/**
 * What Inheritance Vaults need of Timed Vaults (iOS `WaitingPeriodManager`, the VaultPlan / VaultPayment machinery): one
 * action at a time, the coins a vault action spent, the temporary paying address, where backup coins come back to, and
 * which addresses are a Timed Vault's. Timed Vaults' manager provides it ([InheritanceManager.host]).
 */
interface InheritanceVaultHost {
    /** A vault action is going out now (`WaitingPeriodManager.isActing`). */
    val isActing: Boolean get() = false

    /** A coin a vault action on this phone spent a moment ago (`isSpentHere`, by [coinName]). */
    fun isSpentHere(coinName: String): Boolean = false

    /** Sends one signed transaction as a vault step: its coins marked spent first, kept quiet when [quiet] (`step(...).send`). */
    suspend fun send(transaction: RawTransaction, owner: String, leaves: Boolean, quiet: Boolean): String =
        throw IllegalStateException("Timed Vaults aren't wired")

    /**
     * Coins of exact amounts paid from a temporary address, filled first by one ordinary send from the payer: the steps of
     * [plan], what they cost, and who pays (`WaitingPeriodManager.pay`).
     */
    suspend fun pay(sends: List<InheritancePayment>, fund: InheritancePlace, plan: InheritancePlan, payerIndex: Int?, owner: String): Unit =
        throw IllegalStateException("Timed Vaults aren't wired")

    /** Where backup coins come back to: a fresh quantum-resistant address (`homeForReturns`). Null when none can be had now. */
    suspend fun homeForReturns(payer: Int?): String? = null

    /** A payment to this temporary address went out and hasn't landed (`isFundingComing`). */
    suspend fun isFundingComing(address: String): Boolean = false

    /** Kaspa went to [address]: the next take-out address is another (`usedTakeOutAddress`). */
    fun usedTakeOutAddress(address: String) {}

    /** Any address of a Timed Vault's on this phone: its own, on hold, or a Safe Address (`isOwnPlace`). */
    fun isOwnPlace(address: String, script: ByteArray): Boolean = false

    /** A Timed Vault's withdrawal still on its way to one of these places (`isExpected(at:)`). Throws when no node answered. */
    suspend fun isExpected(isPlace: (String) -> Boolean): Boolean = false

    /** Of a Timed Vault deleted for good (`WaitingPeriodManager.isGone`). */
    fun isGone(address: String): Boolean = false

    /** Raised or lowered around a [InheritancePlan]'s sends (`beginAction` / `endAction`). */
    fun beginAction() {}
    fun endAction() {}

    /** What the network asks of a transaction that shouldn't wait, sompi a gram; 0, the least, when none says. */
    suspend fun urgentRate(): Double = 0.0

    companion object {
        /** Until Timed Vaults' manager is wired: nothing is a Timed Vault's, and nothing that pays can go out. */
        val UNWIRED = object : InheritanceVaultHost {}
    }
}

/** One transaction of a backup: coins of exact amounts, paid from its temporary address (iOS `VaultPayment`). */
class InheritancePayment(val outputs: List<Pair<String, Long>>) {
    constructor(address: String, amount: Long) : this(listOf(address to amount))

    val sompi: Long get() = outputs.fold(0L) { a, b -> ContractSpend.plus(a, b.second) }

    /** What it pays at [feeRate] (0: the least), worked out on [trial], a coin with plenty on it. */
    fun fee(fund: InheritancePlace, trial: UtxoEntry, feeRate: Double): Long {
        val made = transaction(fund, listOf(trial))
        val least = ContractSpend.total(listOf(trial)) - made.outputs.fold(0L) { a, b -> a + b.amount }
        val storage = com.kachat.app.util.KaspaMass.storageMass(listOf(trial.utxoEntry.amount), made.outputs.map { it.amount })
        return Inheritance.priced(least, feeRate, storage, moving = Long.MAX_VALUE, cap = maxOf(least, MOST_FEE_SOMPI * outputs.size))
    }

    /** Its change, when there's enough to be a coin of its own, is the last output. [planned]: at least this fee. */
    fun transaction(fund: InheritancePlace, utxos: List<UtxoEntry>, planned: Long = 0L): RawTransaction {
        val fundScript = ContractSpend.script(fund.address)
        val paid = outputs.map { (address, amount) -> ContractOutput(amount, ContractSpend.script(address)) }
        // the largest first, as many as it takes
        val coins = ArrayList<UtxoEntry>()
        for (coin in utxos.sortedByDescending { it.utxoEntry.amount }) {
            if (ContractSpend.total(coins) < ContractSpend.plus(sompi, maxOf(2_000_000L, planned))) coins.add(coin)
        }
        val total = ContractSpend.total(coins)
        return ContractSpend.build(
            pieces = coins.map { ContractSpend.Piece(it, fund.redeem, KachatNames.Codec.p2shScript(fund.redeem)) },
            arguments = ByteArray(0), tag = ByteArray(0), sigOps = 1, lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = fund.key,
        ) { least ->
            if (total < ContractSpend.plus(sompi, least)) return@build null
            val fee = if (least == 0L) 0L else minOf(maxOf(least, planned), total - sompi)
            val rest = total - sompi - fee
            // a change too small for the network to keep goes to its fee
            val keeps = rest >= 20_000_000L && com.kachat.app.util.KaspaMass.fitsStorageMass(coins.map { it.utxoEntry.amount }, paid.map { it.value } + rest)
            if (keeps) paid + ContractOutput(rest, fundScript) else paid
        }
    }

    companion object {
        /** On a busy network one can pay ten times the usual, and no more. */
        const val MOST_FEE_SOMPI = 10_000_000L
        const val USUAL_FEE_SOMPI = 300_000L
    }
}

/**
 * What a vault action puts on chain, worked out before anything goes (iOS `VaultPlan`): its Review shows who pays what to
 * whom, and a swipe sends exactly these, one after another ([send]).
 */
class InheritancePlan(var headline: String, var note: String, var to: Party) {
    class Party(val name: String, val address: String?, val icon: String, val detail: String? = null)
    class Step(val group: Int, val send: suspend () -> String)

    var from: List<Party> = emptyList()
    /** What arrives, and what the network is paid, over all of them. */
    var sompi = 0L
    var fee = 0L
    var groups: List<String> = emptyList()
    val steps = ArrayList<Step>()
    /** A temporary address of the account's own the Kaspa passes through. */
    var through: String? = null
    /** Each needs the one before it: the first that fails stops the rest. */
    var isChained = false
    var paidBy: String? = null
    /** Paid by one of the account's addresses: the Review says the total leaving it. */
    var leavesYou = false
    var fromCanChange = false
    /** Looked at again at the swipe, before anything goes. Throws: nothing is sent. */
    var recheck: (suspend () -> Unit)? = null
    /** Right before the first goes out (at once with none to send). */
    var onFirst: (() -> Unit)? = null
    /** Once the first is out (at once with none to send). */
    var afterFirst: (() -> Unit)? = null
    var onEnd: ((allSent: Boolean) -> String?)? = null
    var madeInheritance: InheritanceID? = null

    fun add(transaction: RawTransaction, fee: Long) {
        sompi = ContractSpend.plus(sompi, transaction.outputs.firstOrNull()?.amount ?: 0L)
        this.fee = ContractSpend.plus(this.fee, fee)
    }

    /** What one swipe did. */
    class Outcome(val sent: List<String?>, val error: Throwable?, val allSent: Boolean, val succeeded: Boolean, val message: String?)

    /**
     * Every step, in order, as Timed Vaults' Review sends them (iOS `VaultActionView.Run.start`): [recheck] first, then
     * [onFirst], each step ([isChained]: the first failure stops the rest), [afterFirst] once one went, [onEnd] last.
     */
    suspend fun send(host: InheritanceVaultHost, onStep: (index: Int, txId: String?, error: Throwable?) -> Unit = { _, _, _ -> }): Outcome {
        try {
            recheck?.invoke()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Outcome(emptyList(), e, allSent = false, succeeded = false, message = null)
        }
        host.beginAction()
        try {
            var sent = 0
            var error: Throwable? = null
            val ids = MutableList<String?>(steps.size) { null }
            onFirst?.invoke()
            if (steps.isEmpty()) afterFirst?.invoke()
            for ((index, step) in steps.withIndex()) {
                try {
                    val txId = step.send()
                    ids[index] = txId
                    onStep(index, txId, null)
                    if (sent == 0) afterFirst?.invoke()
                    sent += 1
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e
                    onStep(index, null, e)
                    if (isChained) break
                }
            }
            val allSent = sent == steps.size
            val message = if (sent > 0 || steps.isEmpty()) onEnd?.invoke(allSent) else null
            return Outcome(ids, error, allSent, allSent || (sent > 0 && !isChained), message)
        } finally {
            host.endAction()
        }
    }
}

/** Why a vault action can't go (iOS `InheritanceManager.Failure`, `LeftFailure`). [message] is in the app's language. */
class InheritanceException(val failure: Failure, val clock: InheritanceClock = InheritanceClock.DAYS) : Exception() {
    enum class Failure {
        NOTHING, UP_TO_DATE, NOT_OVER, HOLDS_KASPA, NO_NODE, TOO_MANY, CLOCK, GIVEN_UP, RETURNING, UNSURE, ENDED, SAME_ADDRESS,
        VAULT_ADDRESS, BACKING_UP, NOT_BACKED_UP, SIGNED_OUT, NOT_AN_ADDRESS, NOTHING_LEFT, OWN, FOUND_EARLIER, DELETED_VAULT,
        EXPECTED, NOT_ENOUGH,
    }

    override val message: String get() = text(failure, clock)

    companion object {
        fun text(failure: Failure, clock: InheritanceClock = InheritanceClock.DAYS): String = when (failure) {
            Failure.BACKING_UP -> covenantText(R.string.inh56_backing_up, "")
            Failure.NOT_BACKED_UP -> covenantText(R.string.inh56_not_backed_up, "")
            Failure.ENDED -> covenantText(R.string.inh56_ended_address, "This vault address has ended")
            Failure.SAME_ADDRESS -> covenantText(R.string.inh56_same_address, "")
            Failure.VAULT_ADDRESS -> covenantText(R.string.inh56_vault_address, "")
            Failure.NOTHING -> covenantText(R.string.inh56_nothing_to_move, "")
            Failure.UP_TO_DATE -> InheritanceText.nextCheckIn(clock)
            Failure.NOT_OVER -> covenantText(R.string.inh56_not_over, "")
            Failure.HOLDS_KASPA -> covenantText(R.string.inh56_holds_kaspa, "")
            Failure.NO_NODE -> covenantText(R.string.inh56_no_node, "")
            Failure.TOO_MANY -> covenantText(R.string.inh56_too_many, "")
            Failure.CLOCK -> covenantText(R.string.inh56_clock, "")
            Failure.GIVEN_UP -> covenantText(R.string.inh56_given_up, "")
            Failure.RETURNING -> covenantText(R.string.inh56_returning, "")
            Failure.UNSURE -> covenantText(R.string.inh56_unsure, "")
            Failure.SIGNED_OUT -> covenantText(R.string.inh56_signed_out, "")
            Failure.NOT_AN_ADDRESS -> covenantText(R.string.inh56_not_an_address, "")
            Failure.OWN -> covenantText(R.string.inh56_own_trusted, "")
            Failure.NOTHING_LEFT -> covenantText(R.string.inh56_nothing_left, "")
            Failure.FOUND_EARLIER -> covenantText(R.string.inh56_found_earlier, "")
            Failure.DELETED_VAULT -> covenantText(R.string.inh56_deleted_vault, "")
            Failure.EXPECTED -> covenantText(R.string.inh56_expected, "")
            Failure.NOT_ENOUGH -> covenantText(R.string.inh56_not_enough, "")
        }
    }
}

/** What a scan for past vaults found (iOS `VaultScanResult`). */
enum class InheritanceScanResult { FOUND, RETURNING, RECENT_DAY, NOTHING }

/**
 * Inheritance vaults (owner, 2026-12-16; Wallet > Covenants, testnet first; iOS 8004db51..0c5a227d `InheritanceManager`):
 * Kaspa kept until a date, which Check In moves on, and which goes to the Trusted Address if nobody does. End Early sends
 * it to the Reset Address, the only other place.
 *
 * No server and no history has any part, and nothing is handed over: the owner's K finds everything from the account's
 * words, and the one it's left to finds it from the Trusted Address ([InheritanceBeacon]), both in any full node's UTXO
 * set. A vault's address changes with the day it ends, always a whole day, so each is looked for.
 *
 * Its state is changed on the main thread only, as the iPhone's `@MainActor`; work that takes a while runs elsewhere.
 */
@Singleton
class InheritanceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val network: CovenantNetwork,
    private val settings: AppSettingsRepository,
    private val names: dagger.Lazy<KachatNamesService>,
    private val nodePool: dagger.Lazy<NodePoolManager>,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val chatRepository: dagger.Lazy<ChatRepository>,
    private val coldStorage: dagger.Lazy<ColdStorageManager>,
    private val multisig: dagger.Lazy<MultisigManager>,
    private val notificationHelper: dagger.Lazy<com.kachat.app.services.NotificationHelper>,
    private val timedVaults: dagger.Lazy<WaitingPeriodManager>,
) {
    /** Timed Vaults' manager (iOS `vaultManager`, `WaitingPeriodManager.shared`; see [InheritanceVaultHost]). */
    @Volatile var host: InheritanceVaultHost = TimedVaultHost { timedVaults.get() }

    /** A vault left to an address of someone here, followed until it can be claimed. */
    data class Left(
        /** The Trusted Address's script and the seal, hex. */
        val trusted: String = "",
        val seal: String = "",
        /** Its limit, day and number. */
        val raw: Long = 0L,
        /** The days it was last seen to end. */
        val days: List<Int> = emptyList(),
    ) {
        val id: String get() = "$trusted:$seal:$raw"
        val vault: InheritanceID get() = InheritanceID(raw)
        val contract: Inheritance?
            get() {
                val trusted = runCatching { KachatNames.unhex(trusted) }.getOrNull() ?: return null
                val seal = runCatching { KachatNames.unhex(seal) }.getOrNull()?.takeIf { it.size == 24 } ?: return null
                return Inheritance(seal, vault.mark, vault.limitDays, trusted, vault.clock)
            }
    }

    /** One transaction of a vault's, as its history shows it. */
    data class Move(
        val txId: String,
        /** [InheritanceID.raw]: its limit names it, deleted or not. */
        val vault: Long,
        val kind: Kind,
        val sompi: Long,
        /** Milliseconds; null until the network has taken it. */
        val at: Long? = null,
        /** A check-in's new end. */
        val day: Int? = null,
    ) {
        enum class Kind { RECEIVED, CHECKED_IN, CLAIMED, ENDED }

        val id: String get() = "$vault:$txId"
        val name: String get() = InheritanceText.title(InheritanceID(vault))
    }

    /** Everything kept, by account (iOS `Saved`); replaced whole on every change, as the iPhone's struct is. */
    private data class Saved(
        /** Each setup's Reset Address: one for all of its vaults. Scripts, hex, here and below. */
        val setups: Map<String, String> = emptyMap(),
        val generation: Int = 0,
        val vaults: List<Long> = emptyList(),
        /** Each vault's own Trusted Address, until none of its backup is left on chain. */
        val trusted: Map<String, String> = emptyMap(),
        /** Vaults being made, and since when (seconds): a backup that stopped halfway. */
        val unfinished: Map<String, Double> = emptyMap(),
        /** Every place given to a vault: an unused one is taken first. */
        val used: List<Int> = emptyList(),
        /** The days each vault's Kaspa may end. */
        val days: Map<String, List<Int>> = emptyMap(),
        /** Deleted, or given up while being made: their backup is still on its way back. Temporary addresses too. */
        val owedVaults: List<Long> = emptyList(),
        val owedFunds: List<Int> = emptyList(),
        val owedSetups: List<Int> = emptyList(),
        /** The Reset Address of a setup begun or let go of. */
        val tried: Map<String, String> = emptyMap(),
        val left: List<Left> = emptyList(),
        /** Trusted Addresses that aren't in K, looked up by hand. */
        val watched: List<String> = emptyList(),
        /** What's known of every vault's history, deleted ones' too: only ever shown. */
        val moves: List<Move> = emptyList(),
        /** Deleted here, and when (seconds) (audit 2026-12-16 I2). */
        val goneAt: Map<String, Double> = emptyMap(),
        /** Since when each vault has been seen holding Kaspa, and since when empty after that (audit 2026-12-16 I3). */
        val holding: Map<String, Double> = emptyMap(),
        val emptySince: Map<String, Double> = emptyMap(),
        /** Seen empty, and the owner not told yet where it went (`tellClaimed`). */
        val untold: List<Long> = emptyList(),
        /** The addresses deleted vaults were at, or handed out (audit 2026-12-17 V3). */
        val gone: List<String> = emptyList(),
        /** The ones left to someone here that they were told can be claimed. */
        val told: List<String> = emptyList(),
        /** Every temporary address there could be was looked at once on this phone. */
        val fundsLooked: Boolean = false,
        /** Vaults whose own marker coin this phone has seen on chain at least once (audit 2026-12-17-2 #9). */
        val markerSeen: List<Long> = emptyList(),
        /** When parts of the backup were just sent, by name, seconds (audit 2026-12-17-2). */
        val sentAt: Map<String, Double> = emptyMap(),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + StartupSafety.logOnlyHandler(TAG))
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val gson = Gson()

    private val _saved = MutableStateFlow(Saved())
    private var saved: Saved
        get() = _saved.value
        set(value) { _saved.value = value }

    private val _held = MutableStateFlow<Map<InheritanceID, Map<Int, Long>>>(emptyMap())
    /** What each vault holds, by the day it ends; absent until read. */
    val held: StateFlow<Map<InheritanceID, Map<Int, Long>>> = _held.asStateFlow()

    private val _leftHeld = MutableStateFlow<Map<String, Map<Int, Long>>>(emptyMap())
    val leftHeld: StateFlow<Map<String, Map<Int, Long>>> = _leftHeld.asStateFlow()

    private val _needsBackup = MutableStateFlow(false)
    /** Part of the backup isn't on chain: said, never paid for by itself. */
    val needsBackup: StateFlow<Boolean> = _needsBackup.asStateFlow()

    private val _missingSompi = MutableStateFlow(0L)
    /** What sending it again takes, fees too. */
    val missingSompi: StateFlow<Long> = _missingSompi.asStateFlow()

    private val _hasLooked = MutableStateFlow(false)
    /** Whether this account's vaults have been looked for on chain: until then an empty list may only be unfound. */
    val hasLooked: StateFlow<Boolean> = _hasLooked.asStateFlow()

    /** Moves with every change to what's kept, for screens to follow. */
    val changes: StateFlow<Any> get() = _saved

    @Volatile private var account: String? = null
    private var runningFor: String? = null
    private var loop: Job? = null
    private var restoreLook = Look()
    private val scannedAt = HashMap<String, Long>()
    private var backupCheckedAt = 0L
    private val deletedSince = HashMap<String, Long>()
    private var forgotAt = 0L
    private var missingSince: Long? = null
    private val untoldLookedAt = HashMap<Long, Long>()
    private val checkingIn = HashMap<InheritanceID, Long>()
    private val contracts = HashMap<InheritanceID, Inheritance>()
    private class EveryDay(val through: Int, val dayOf: Map<String, Int>)
    private val everyDay = HashMap<InheritanceID, EveryDay>()
    private val seals = HashMap<Int, InheritanceSeal>()
    private var leftLookedAt = 0L
    private var leftOffset = 0
    private var mergedAt = 0L
    private var fundsCheckedAt = 0L
    private val tails = HashMap<Inheritance, HashMap<Int, String>>()
    private var remindedFor: String? = null
    private val telling = HashSet<Long>()
    private val lock = Any()

    init {
        // what Timed Vaults asks of these (iOS `InheritanceManager.shared` in `WaitingPeriodManager`): never to send to one of
        // their addresses, nor to an ended or deleted one, and the Review's note on a move from the Safe Address
        VaultInheritanceHooks.isVaultAddress = { runCatching { isVaultAddress(it) }.getOrDefault(false) }
        VaultInheritanceHooks.refusal = { runCatching { refusal(it)?.message }.getOrNull() }
        VaultInheritanceHooks.depositNote = { runCatching { depositNote(it) }.getOrNull() }
        // Log Out, a switch, Delete Account (iOS `WalletManager.resetCovenants`): nothing of the account left stays in memory, the
        // loop with it
        scope.launch {
            walletManager.signedInAddressFlow.collect { address ->
                if (account != null && !address.equals(account, ignoreCase = true)) reset()
            }
        }
    }

    /** When a phone with none of an account's vaults looks for them on chain again (iOS `VaultLook`). */
    private class Look {
        private var next = 0L
        private var empties = 0
        private var failures = 0
        val isDue: Boolean get() = System.currentTimeMillis() >= next
        fun began() { next = System.currentTimeMillis() + 15_000L }
        fun foundNone() {
            empties += 1
            next = System.currentTimeMillis() + if (empties == 1) 60_000L else 3_600_000L
        }
        fun triesAgain(): Boolean {
            failures += 1
            return failures <= 6
        }
    }

    // State

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value

    /** The signed-in account's, read once per account. */
    fun load() {
        val current = signedIn()
        if (current == account) return
        synchronized(lock) {
            if (current == account) return
            clear()
            account = current
            if (current == null) return
            val text = prefs.getString(key(current), null) ?: return
            // one that can't be read is kept aside, never lost to the next save; the vaults are found again on chain (audit 2026-12-17 I8)
            val found = runCatching { gson.fromJson(text, Saved::class.java) }.getOrNull()
            if (found != null) saved = found else prefs.edit().putString(key(current) + "_unreadable", text).apply()
        }
    }


    /** Log Out, a switch, Delete Account. */
    fun reset() {
        synchronized(lock) {
            account = null
            loop?.cancel()
            loop = null
            clear()
        }
    }

    private fun clear() {
        saved = Saved()
        contracts.clear()
        everyDay.clear()
        seals.clear()
        tails.clear()
        _held.value = emptyMap()
        _leftHeld.value = emptyMap()
        leftLookedAt = 0L
        leftOffset = 0
        mergedAt = 0L
        fundsCheckedAt = 0L
        _needsBackup.value = false
        _missingSompi.value = 0L
        scannedAt.clear()
        backupCheckedAt = 0L
        deletedSince.clear()
        missingSince = null
        untoldLookedAt.clear()
        checkingIn.clear()
        remindedFor = null
        // signed in again, it looks at once
        restoreLook = Look()
        _hasLooked.value = false
    }


    private fun save() {
        val account = account ?: return
        prefs.edit().putString(key(account), gson.toJson(saved)).apply()
    }

    private inline fun change(block: Saved.() -> Saved) {
        saved = saved.block()
    }

    val vaults: List<InheritanceID>
        get() {
            load()
            return saved.vaults.map { InheritanceID(it) }.filter { it.isValid }.sorted()
        }

    /** Only what holds Kaspa: an empty one, or one claimed, has nothing for anyone here. */
    val left: List<Left> get() = saved.left.filter { _leftHeld.value[it.id]?.isEmpty() != true }
    fun isWatched(left: Left): Boolean = left.trusted in saved.watched
    val generation: Int get() = saved.generation

    private fun resetScript(generation: Int): ByteArray? =
        (saved.setups["$generation"] ?: saved.tried["$generation"])?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }

    private fun trustedScript(id: InheritanceID): ByteArray? = saved.trusted["${id.raw}"]?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }

    /** The words' root, worked out once (PBKDF2): the first time off the main thread ([warm]). */
    private fun root(): ByteArray? = account?.let { CovenantKeys.root(walletManager, it) }

    private suspend fun warm(): ByteArray? = withContext(Dispatchers.Default) { root() }

    /** What a vault hides, and what takes its backup back; null when its Reset Address isn't known. */
    private fun seal(id: InheritanceID): InheritanceSeal? {
        seals[id.place]?.let { return it }
        val reset = resetScript(id.generation) ?: return null
        val root = root() ?: return null
        val made = InheritanceSeal.of(root, id.place, reset) ?: return null
        seals[id.place] = made
        return made
    }

    val hasSetup: Boolean get() = saved.setups["$generation"] != null
    val resetAddress: String? get() = saved.setups["$generation"]?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }?.let { InheritanceScripts.address(it) }

    /** Who a vault is left to. */
    fun trustedAddress(id: InheritanceID): String? = trustedScript(id)?.let { InheritanceScripts.address(it) }

    fun contract(id: InheritanceID): Inheritance? {
        synchronized(lock) { contracts[id] }?.let { return it }
        val trusted = trustedScript(id) ?: return null
        val seal = synchronized(lock) { seal(id) } ?: return null
        val made = Inheritance(seal.bytes, id.mark, id.limitDays, trusted, id.clock)
        synchronized(lock) { contracts[id] = made }
        return made
    }

    private fun address(contract: Inheritance, day: Int): String? {
        synchronized(lock) { tails[contract]?.get(day) }?.let { return it }
        val made = contract.address(day)?.lowercase() ?: return null
        synchronized(lock) { tails.getOrPut(contract) { HashMap() }[day] = made }
        return made
    }

    private fun days(id: InheritanceID): List<Int> = saved.days["${id.raw}"].orEmpty()

    private fun note(day: Int, id: InheritanceID) {
        if (day in days(id)) return
        change { copy(days = days + ("${id.raw}" to (days["${id.raw}"].orEmpty() + day))) }
        save()
    }

    fun balance(id: InheritanceID): Long? = _held.value[id]?.values?.fold(0L) { a, b -> ContractSpend.plus(a, b) }

    /** What runs, what has ended and when; null with none in it. */
    fun standing(id: InheritanceID): InheritanceStanding? = standing(_held.value[id], id)
    fun standing(left: Left): InheritanceStanding? = standing(_leftHeld.value[left.id], left.vault)
    private fun standing(held: Map<Int, Long>?, id: InheritanceID): InheritanceStanding? =
        if (held.isNullOrEmpty()) null else InheritanceStanding(held, id.clock::isOver)

    /** The day its Kaspa can first be claimed; null with none in it. */
    fun endDay(id: InheritanceID): Int? = standing(id)?.day

    /** Everything in this account's vaults (Covenants' total, Delete Account's warning). */
    val totalSompi: Long get() = _held.value.values.flatMap { it.values }.fold(0L) { a, b -> ContractSpend.plus(a, b) }

    /** Some of it ends before a check-in today would have it end. */
    fun canCheckIn(id: InheritanceID): Boolean = _held.value[id]?.keys?.any { it < id.clock.now() + id.limitDays } ?: false

    /** One of theirs has ended, or one left to them: the row in Covenants has a dot. */
    val needsLook: Boolean
        get() = vaults.any { (standing(it)?.ended ?: 0L) > 0L } || saved.left.any { (standing(it)?.ended ?: 0L) > 0L }

    /** The same for the dock's Wallet and the Covenants square: not for a little anyone could have left there (audit 2026-12-17 I2). */
    val readyCount: Int
        get() = vaults.count { (standing(it)?.ended ?: 0L) > LEAST_TO_TELL } + saved.left.count { (standing(it)?.ended ?: 0L) > LEAST_TO_TELL }

    /** One left to them is over: in the bell, and it rings, once (audit 2026-12-17 I2). */
    private suspend fun tellReady() {
        val account = account ?: return
        for (left in saved.left) {
            if (left.id in saved.told) continue
            val ended = standing(left)?.ended ?: continue
            if (ended <= LEAST_TO_TELL) continue
            change { copy(told = (told + left.id).takeLast(200)) }
            save()
            val title = covenantText(R.string.inh56_inheritance_ready, "An Inheritance Is Ready")
            val body = covenantText(R.string.inh56_inheritance_ready_body, "", InheritanceText.amount(ended))
            val id = "inheritance-ready-${left.id.takeLast(24)}"
            notificationCenter.get().record(id = id, source = "wallet", title = title, body = body, timestampMs = System.currentTimeMillis(), targetId = BELL_TARGET)
            // in place of the reminder for that moment, which could only say it may be
            val reminder = reminderPrefix(account) + "claim-" + left.id.takeLast(24)
            InheritanceReminders.cancel(context, reminder)
            notificationHelper.get().cancelMoneyRules(reminder)
            notificationHelper.get().showMoneyRules(id, title, body, accountName(), opensInheritance = true)
        }
    }

    /** It may come while another account is signed in (audit 2026-12-17 I5). */
    private fun accountName(): String? =
        if (walletManager.getAllAccounts().size > 1) walletManager.getActiveAccount()?.name else null

    /** One of this account's inheritance vault addresses: Wallet's Send leaves the Chatting Address out for it. */
    fun isVaultAddress(text: String): Boolean = place(text) != null

    /** Its date has passed, by the phone's clock: never mind the few minutes the network's is behind. */
    fun hasEnded(text: String): Boolean = place(text)?.let { (id, day) -> id.clock.date(day) <= System.currentTimeMillis() } ?: false

    /** Why nothing can be sent there, from anywhere in K: an address whose date has passed, or of a vault deleted for good. */
    fun refusal(text: String): InheritanceException? {
        if (hasEnded(text)) return InheritanceException(InheritanceException.Failure.ENDED)
        val typed = text.trim().lowercase()
        if (host.isGone(typed) || (typed in saved.gone && place(typed) == null)) return InheritanceException(InheritanceException.Failure.DELETED_VAULT)
        return null
    }

    /** What the Review of a send there says: that address's own date, which a check-in since may have left behind. */
    fun depositNote(text: String): String? = place(text)?.let { (id, day) ->
        covenantText(R.string.inh56_arrives_ends_on, "", InheritanceText.day(day, id.clock))
    }

    private fun place(text: String): Pair<InheritanceID, Int>? {
        load()
        val typed = text.trim().lowercase()
        if (typed.isEmpty()) return null
        for (id in vaults) {
            synchronized(lock) { everyDay[id]?.dayOf?.get(typed) }?.let { return id to it }
            val contract = contract(id) ?: continue
            days(id).firstOrNull { address(contract, it) == typed }?.let { return id to it }
        }
        return null
    }

    /** Every address a vault may have had, worked out away from the screen. Of one counted in minutes, the last day's. */
    private suspend fun learnAddresses(id: InheritanceID, contract: Inheritance) {
        val range = id.ends
        val known = synchronized(lock) { everyDay[id] }
        val first = known?.let { it.through + 1 }
            ?: if (id.clock == InheritanceClock.MINUTES) maxOf(range.first, id.clock.now() - 1_440) else range.first
        if (first > range.last) return
        val owner = account
        val made = withContext(Dispatchers.Default) { contract.addresses(first..range.last) }
        if (owner != account || contract(id) != contract) return
        synchronized(lock) { everyDay[id] = EveryDay(range.last, (everyDay[id]?.dayOf.orEmpty()) + made) }
    }

    /** One line of Vault Addresses (iOS `VaultAddressLine`): [isCurrent] where its Kaspa ends now. */
    class AddressLine(val address: String, val title: String, val isCurrent: Boolean)

    /** Vault Addresses (owner, 2026-12-16): one for each date it could have ended, the newest first. */
    suspend fun addressLines(id: InheritanceID): List<AddressLine> {
        load()
        warm()
        val contract = contract(id) ?: return emptyList()
        val range = id.ends
        val dayOf = withContext(Dispatchers.Default) { contract.addresses(range) }
        // only those it can really have been at: up to the whole limit from now, as a check-in has it
        val known = days(id).filter { it !in range }.mapNotNull { day -> address(contract, day)?.let { it to day } }
        val now = endDay(id)
        return (dayOf.filter { it.value <= id.clock.now() + id.limitDays }.map { it.key to it.value } + known).sortedByDescending { it.second }
            .map { (address, day) ->
                val title = if (id.clock.isOver(day)) covenantText(R.string.inh56_ended_on, "", InheritanceText.day(day, id.clock))
                else covenantText(R.string.inh56_ends_on, "", InheritanceText.day(day, id.clock))
                AddressLine(address, title, day == now)
            }
    }

    /** What each holds, on every date, as a node has it now. Anything found is the vault's again. */
    suspend fun addressBalances(id: InheritanceID): Map<String, Long> = withContext(Dispatchers.Main.immediate) {
        load()
        warm()
        val owner = account ?: throw signedOut()
        val contract = contract(id) ?: throw signedOut()
        val sums = sums(scan(contract, id, days(id), all = true))
        if (owner != account) throw signedOut()
        for (day in sums.keys) note(day, id)
        noteHolding(id, sums.isNotEmpty())
        setHeld(id, sums)
        sums.mapNotNull { (day, sompi) -> address(contract, day)?.let { it to sompi } }.toMap()
    }

    private fun setHeld(id: InheritanceID, sums: Map<Int, Long>?) {
        val now = _held.value
        if (now[id] == sums) return
        _held.value = if (sums == null) now - id else now + (id to sums)
    }

    /** Where Kaspa goes in now: the day what's in it ends, or the whole limit from today for an empty one. Kept before it's shown. */
    suspend fun depositAddress(id: InheritanceID): Pair<String, Int> = withContext(Dispatchers.Main.immediate) {
        load()
        checkClock(needsAnswer = true)
        refresh()
        // one found with no node answering could be anywhere: nothing is shown
        val contract = contract(id) ?: throw failure(InheritanceException.Failure.NO_NODE)
        val now = _held.value[id] ?: throw failure(InheritanceException.Failure.NO_NODE)
        // nothing goes in before the words, and whoever it's left to, can find it; looked at every time (2026-12-17)
        val owner = account ?: throw signedOut()
        val root = warm() ?: throw signedOut()
        val reset = resetScript(id.generation) ?: throw signedOut()
        val left = payments(readBackup(id), root) + missing(readData(root, InheritanceData.Item.Reset(id.generation)), reset, root, InheritanceData.Item.Reset(id.generation))
        if (owner != account) throw signedOut()
        if (left.isNotEmpty()) {
            val recent = System.currentTimeMillis() - (sentAt("${id.raw}") ?: 0L) < 900_000L
            throw failure(if (recent) InheritanceException.Failure.BACKING_UP else InheritanceException.Failure.NOT_BACKED_UP)
        }
        val day = depositDay(now, id.clock.now(), InheritanceID.firstDays(id.months), id.isTest)
        val address = address(contract, day) ?: throw failure(InheritanceException.Failure.NO_NODE)
        note(day, id)
        address to day
    }

    private fun sentAt(name: String): Long? = saved.sentAt[name]?.let { (it * 1000).toLong() }

    private fun noteSent(name: String) {
        val now = System.currentTimeMillis() / 1000.0
        change { copy(sentAt = (sentAt + (name to now)).filter { now - it.value < 86_400 }) }
    }

    /**
     * The end is a date, worked out by this phone's clock: far off from the network's, Kaspa could end at once, or on a day
     * nobody looks at (audit 2026-12-16 I6). [needsAnswer]: before Kaspa goes where a wrong date can't be put right.
     */
    private suspend fun checkClock(needsAnswer: Boolean = false) {
        val seconds = networkTime()
        if (seconds == null) {
            if (needsAnswer) throw failure(InheritanceException.Failure.NO_NODE)
            return
        }
        if (kotlin.math.abs(System.currentTimeMillis() / 1000.0 - seconds) > 3_600) throw failure(InheritanceException.Failure.CLOCK)
    }

    /** The network's clock, seconds since 1970, a few minutes behind; null when no node answered. */
    private suspend fun networkTime(): Double? = try {
        names.get().currentDagPoint().pastMedianTimeMs.takeIf { it > 0 }?.let { it / 1000.0 }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    // History: read from the Kaspa REST API, only to show it

    fun moves(id: InheritanceID): List<Move> = saved.moves.filter { it.vault == id.raw }

    /** Every vault's, the newest first. */
    val allMoves: List<Move> get() = saved.moves

    private fun keep(moves: List<Move>) {
        val all = saved.moves.toMutableList()
        for (move in moves) {
            val at = all.indexOfFirst { it.id == move.id }
            if (at >= 0) all[at] = move else all.add(move)
        }
        val sorted = all.sortedByDescending { it.at ?: Long.MAX_VALUE }.take(500)
        if (sorted != saved.moves) {
            change { copy(moves = sorted) }
            save()
        }
    }

    /** Every transaction of one vault, across each day's address it has been at. False when some couldn't be read. */
    suspend fun readHistory(id: InheritanceID, knownOnly: Boolean = false): Boolean = withContext(Dispatchers.Main.immediate) {
        load()
        warm()
        val owner = account ?: return@withContext false
        val contract = contract(id) ?: return@withContext false
        val range = id.ends
        val dayOf = withContext(Dispatchers.Default) { contract.addresses(range) }
        var complete = true
        // the ones this phone knows of first: which of all the others were used can take the server half a minute (2026-12-17)
        val known = days(id).toSet()
        val first = dayOf.filter { it.value in known }.entries.sortedByDescending { it.value }.map { it.key }
        val firstMoves = readMoves(first.take(100), id, dayOf)
        if (owner != account || !isActive) return@withContext false
        if (!firstMoves.second) complete = false
        keep(firstMoves.first)
        if (knownOnly) return@withContext complete
        val rest = dayOf.keys.filter { it !in first }
        // remembered between looks: a long limit is thousands of addresses, each counted by the server (iOS 38e3570e)
        val used = network.everUsedRemembered(rest, owner)
        var asked = if (used == null) {
            complete = false
            emptyList()
        } else rest.filter { it.lowercase() in used }.sortedByDescending { dayOf[it] ?: 0 }
        if (asked.size > 100) {
            asked = asked.take(100)
            complete = false
        }
        val others = readMoves(asked, id, dayOf)
        if (owner != account || !isActive) return@withContext false
        if (!others.second) complete = false
        keep(others.first)
        complete
    }

    private suspend fun readMoves(asked: List<String>, id: InheritanceID, dayOf: Map<String, Int>): Pair<List<Move>, Boolean> {
        val owner = account
        var complete = true
        val byId = LinkedHashMap<String, com.kachat.app.services.TransactionResponse>()
        for (address in asked) {
            if (owner != account) return emptyList<Move>() to false
            val history = network.history(address, maxTransactions = 200)
            if (history == null) {
                complete = false
                continue
            }
            for (tx in history) if (tx.isAccepted != false) byId[tx.transactionId.lowercase()] = tx
        }
        return byId.values.map { move(it, id, dayOf) } to complete
    }

    private fun move(tx: com.kachat.app.services.TransactionResponse, id: InheritanceID, dayOf: Map<String, Int>): Move {
        val isOut = tx.inputsOrNull.orEmpty().any { dayOf[it.previousOutpointAddress?.lowercase().orEmpty()] != null }
        val landed = tx.outputs.orEmpty().filter { dayOf[it.scriptPublicKeyAddress?.lowercase().orEmpty()] != null }
        val back = landed.fold(0L) { a, b -> ContractSpend.plus(a, b.amount) }
        val at = tx.blockTime?.takeIf { it > 0 }
        val txId = tx.transactionId.lowercase()
        if (!isOut) return Move(txId, id.raw, Move.Kind.RECEIVED, back, at)
        if (back > 0) return Move(txId, id.raw, Move.Kind.CHECKED_IN, back, at, landed.mapNotNull { dayOf[it.scriptPublicKeyAddress?.lowercase().orEmpty()] }.maxOrNull())
        // what the explorer reads it as (iOS `tx.kind == .inheritanceClaimed`)
        val claimed = CovenantReader.kind(tx.inputsOrNull.orEmpty().map { it.signatureScript.orEmpty() }, emptyList(), "") ==
            com.kachat.app.services.explorer.ExplorerTxKind.INHERITANCE_CLAIMED
        return Move(txId, id.raw, if (claimed) Move.Kind.CLAIMED else Move.Kind.ENDED, tx.outputs.orEmpty().firstOrNull()?.amount ?: 0L, at)
    }

    // Reading

    /**
     * On opening K, on its screens, and while they're up. [look]: for vaults left to someone here too, now; else once an
     * hour.
     */
    suspend fun run(look: Boolean = false): Unit = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: return@withContext
        if (runningFor == owner || host.isActing) return@withContext
        runningFor = owner
        try {
            if (warm() == null) return@withContext
            if (saved.unfinished.isNotEmpty()) settleUnfinished()
            if (!isComingSoon) checkFunds()
            if (owner != account) return@withContext
            if (saved.owedVaults.isNotEmpty() || saved.owedFunds.isNotEmpty() || saved.owedSetups.isNotEmpty()) settleReturns()
            if (owner != account) return@withContext
            if (saved.setups.isNotEmpty() || saved.unfinished.isNotEmpty()) {
                _hasLooked.value = true
                // any made on another phone with the same words (audit 2026-12-16 I2)
                if (!isComingSoon && (look || System.currentTimeMillis() - mergedAt > 3_600_000L)) {
                    mergedAt = System.currentTimeMillis()
                    try {
                        restore()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "merge: ${e.message}")
                        if (owner != account) return@withContext
                        mergedAt = System.currentTimeMillis() - 3_000_000L
                    }
                }
            } else if (!isComingSoon && (look || restoreLook.isDue)) {
                restoreLook.began()
                try {
                    val found = restore()
                    if (owner != account) return@withContext
                    if (!found) restoreLook.foundNone()
                    _hasLooked.value = true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "restore: ${e.message}")
                    if (owner != account) return@withContext
                    // no answer says nothing: again by itself, with no screen of its open
                    if (restoreLook.triesAgain()) scope.launch {
                        delay(20_000L)
                        if (account == owner) run()
                    }
                }
            }
            if (owner != account) return@withContext
            refresh()
            if (owner != account) return@withContext
            // before what others left here is looked at: nothing there may hold up the owner's own (audit 2026-12-16 S3)
            remind()
            startLoop()
            refreshLeft(look)
            if (owner != account) return@withContext
            tellReady()
            tellUntold()
            if (!isComingSoon && (look || System.currentTimeMillis() - forgotAt > (if (deletedSince.isEmpty()) 600_000L else 50_000L))) {
                forgotAt = System.currentTimeMillis()
                forgetDeleted()
                if (owner != account) return@withContext
            }
            checkBackup()
            if (owner != account) return@withContext
            remind()
            startLoop()
        } finally {
            if (runningFor == owner) runningFor = null
        }
    }

    /** Pull to refresh: everything, on every day, and any vault made on another phone. */
    suspend fun lookAgain(): Unit = withContext(Dispatchers.Main.immediate) {
        load()
        warm()
        if (!isComingSoon) runCatching { restore() }.onFailure { if (it is CancellationException) throw it }
        refresh(all = true)
        refreshLeft(look = true, all = true)
        // what each one found holds, read now: a find alone left a new one off the list until the screen was opened again (iOS,
        // vault test 2026-12-20)
        refreshLeft()
        tellReady()
        remind()
    }

    /** Inheritance Vaults opened: its look on chain (and for ones another phone made) is due now, even when the [run] it asked for
     *  found one already under way and returned (vault test 2026-12-20). */
    suspend fun opened(): Unit = withContext(Dispatchers.Main.immediate) {
        restoreLook = Look()
        mergedAt = 0L
    }

    /** Coins of a setup that stopped, or of a deleted vault, still on chain. */
    private val isComingBack: Boolean
        get() = saved.unfinished.isNotEmpty() || saved.owedVaults.isNotEmpty() || saved.owedFunds.isNotEmpty() || saved.owedSetups.isNotEmpty()

    /** Whether K is in front: the loop only looks while it is. */
    @Volatile var isForeground: () -> Boolean = { true }

    private fun startLoop() {
        if (loop != null || (saved.vaults.isEmpty() && saved.left.isEmpty() && !isComingBack)) return
        loop = scope.launch {
            while (isActive) {
                // dates move in days: every quarter of an hour is plenty. A backup that stopped halfway comes back with K just left
                // open too (audit 2026-12-17). Counted in the shared beats, so the radio wakes once (iOS 953af3a1, audit 2026-12-21 B8)
                val slept = System.currentTimeMillis()
                do {
                    com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 6_000L)
                } while (isActive && System.currentTimeMillis() - slept < (if (isComingBack) 118_000L else 898_000L))
                if (!isActive || account != signedIn()) break
                if (!isForeground()) continue
                run()
            }
            if (isActive) loop = null
        }
    }

    /** Coins on these days' addresses, by day. Throws when no node answered. */
    private suspend fun coins(contract: Inheritance, days: Collection<Int>): Map<Int, List<UtxoEntry>> {
        val dayOf = HashMap<String, Int>()
        for (day in days) address(contract, day)?.let { dayOf[it] = day }
        return read(dayOf)
    }

    /** [evenSpent]: a coin this phone just spent too, until the network stops listing it. */
    private suspend fun read(dayOf: Map<String, Int>, evenSpent: Boolean = false): Map<Int, List<UtxoEntry>> {
        val asked = dayOf.keys.toList()
        val found = HashMap<Int, List<UtxoEntry>>()
        for (some in asked.chunked(300)) {
            val coins = network.coins(some, allowRestFallback = false)
            for ((address, held) in UtxosByAddress.group(coins, some)) {
                val real = held.filter { it.utxoEntry.amount >= 1_000_000L && it.utxoEntry.isPlainSpendable && (evenSpent || !host.isSpentHere(coinName(it))) }
                val day = dayOf[address] ?: continue
                if (real.isNotEmpty()) found[day] = real
            }
        }
        return found
    }

    /**
     * Every day one could end: where its Kaspa is, on any full node, with nothing else known. One counted in minutes
     * (testnet) has 1,440 a day: unless [all], only the [known] ones, the last hour's and those still to come (audit
     * 2026-12-16 BAT-4).
     */
    private suspend fun scan(contract: Inheritance, id: InheritanceID, known: List<Int> = emptyList(), all: Boolean = false, evenSpent: Boolean = false): Map<Int, List<UtxoEntry>> {
        val range = id.ends
        if (id.clock == InheritanceClock.MINUTES && !all) {
            val dayOf = HashMap<String, Int>()
            for (day in known + (maxOf(range.first, id.clock.now() - 60)..range.last)) address(contract, day)?.let { dayOf[it] = day }
            return read(dayOf, evenSpent)
        }
        val dayOf = HashMap(withContext(Dispatchers.Default) { contract.addresses(range) })
        // one handed out while a clock was wrong can be outside of it (audit 2026-12-16 R3)
        for (day in known) if (day !in range) address(contract, day)?.let { dayOf[it] = day }
        return read(dayOf, evenSpent)
    }

    /** [all]: looks at every day, as after a check-in on another phone. */
    suspend fun refresh(all: Boolean = false): Unit = withContext(Dispatchers.Main.immediate) {
        load()
        warm()
        val owner = account
        for (id in vaults) {
            val contract = contract(id) ?: continue
            learnAddresses(id, contract)
            if (owner != account) return@withContext
            val found = quietly { coins(contract, (days(id) + newest(id)).toSet()) } ?: continue
            if (owner != account) return@withContext
            var sums = sums(found)
            for (day in sums.keys) note(day, id)
            // less where it should be than last time: checked in on another phone, ended or claimed. Every day is looked at
            // (audit 2026-12-16 I11); one already empty, or never filled, now and then
            val seen = scannedAt["${id.raw}"] ?: 0L
            val since = System.currentTimeMillis() - seen
            if (all || total(sums) < (balance(id) ?: 1L) || (sums.isEmpty() && since > (if (id.clock == InheritanceClock.MINUTES) 20_000L else 600_000L))) {
                val everywhere = quietly { scan(contract, id, days(id), all) } ?: continue
                if (owner != account) return@withContext
                scannedAt["${id.raw}"] = System.currentTimeMillis()
                sums = sums(everywhere)
                for (day in sums.keys) note(day, id)
            }
            val at = checkingIn[id]
            if (sums.isEmpty() && _held.value[id]?.isNotEmpty() == true && at != null && System.currentTimeMillis() - at < 180_000L) continue
            noteHolding(id, sums.isNotEmpty())
            setHeld(id, sums)
        }
    }

    private fun noteHolding(id: InheritanceID, holds: Boolean) {
        val name = "${id.raw}"
        val now = System.currentTimeMillis() / 1000.0
        if (holds) {
            if (saved.holding[name] != null && saved.emptySince[name] == null) return
            change { copy(holding = holding + (name to now), emptySince = emptySince - name) }
        } else {
            if (saved.holding[name] == null || saved.emptySince[name] != null) return
            change { copy(emptySince = emptySince + (name to now), untold = untold.filter { it != id.raw } + id.raw) }
            scope.launch { tellClaimed(id) }
        }
        save()
    }

    /** Its Kaspa is gone: claimed by whoever it was left to, and the owner is told once (2026-12-17). */
    private suspend fun tellClaimed(id: InheritanceID) {
        val owner = account
        if (!telling.add(id.raw)) return
        try {
            for (wait in listOf(5L, 20L, 60L)) {
                delay(wait * 1000)
                if (owner != account || owner == null) return
                // where its Kaspa was is one this phone knows
                readHistory(id, knownOnly = true)
                if (owner != account) return
                val last = moves(id).firstOrNull { it.kind != Move.Kind.RECEIVED } ?: continue
                if (last.kind == Move.Kind.CHECKED_IN) continue
                if (last.kind == Move.Kind.CLAIMED) {
                    // more than one when it held many coins
                    val since = saved.holding["${id.raw}"] ?: 0.0
                    val all = moves(id).filter { it.kind == Move.Kind.CLAIMED && (it.at ?: Long.MAX_VALUE) / 1000.0 > since - 3_600 }
                    val sompi = maxOf(last.sompi, all.fold(0L) { a, b -> ContractSpend.plus(a, b.sompi) })
                    notificationCenter.get().record(
                        id = "inheritance-claimed-${last.txId}", source = "wallet",
                        title = covenantText(R.string.inh56_vault_was_claimed, "Your Inheritance Vault Was Claimed"),
                        body = covenantText(R.string.inh56_vault_was_claimed_body, "", InheritanceText.amount(sompi)),
                        timestampMs = last.at ?: System.currentTimeMillis(), targetId = BELL_TARGET,
                    )
                }
                change { copy(untold = untold.filter { it != id.raw }) }
                save()
                return
            }
        } finally {
            telling.remove(id.raw)
        }
    }

    /** What K was closed on, or no server could say: for a week after it was seen empty. */
    private fun tellUntold() {
        for (raw in saved.untold) {
            val now = System.currentTimeMillis()
            if (now / 1000.0 - (saved.emptySince["$raw"] ?: 0.0) > 7 * 86_400) {
                change { copy(untold = untold.filter { it != raw }) }
                save()
            } else if (now - (untoldLookedAt[raw] ?: 0L) > 3_600_000L) {
                untoldLookedAt[raw] = now
                scope.launch { tellClaimed(InheritanceID(raw)) }
            }
        }
    }

    /**
     * Before a vault is let go of for good (audit 2026-12-16 I3): nothing on any day, a coin this phone just tried to spend
     * counted until the network has it gone; and one last seen holding Kaspa needs to show where that went, or to have
     * been empty for an hour, when no history can say.
     */
    private suspend fun confirmEmpty(id: InheritanceID) {
        val owner = account ?: throw signedOut()
        val contract = contract(id) ?: throw signedOut()
        // a clock that's behind would look at too few days
        checkClock()
        val found = sums(scan(contract, id, days(id), all = true, evenSpent = true))
        if (owner != account) throw signedOut()
        if (found.isNotEmpty()) throw failure(InheritanceException.Failure.HOLDS_KASPA)
        // a Timed Vault's withdrawal for it, started before K refused them or by another phone (owner, 2026-12-16)
        val range = id.ends
        val own = withContext(Dispatchers.Default) { contract.addresses(range) }.keys + days(id).mapNotNull { address(contract, it) }
        if (host.isExpected { it.lowercase() in own }) throw failure(InheritanceException.Failure.EXPECTED)
        if (owner != account) throw signedOut()
        noteHolding(id, false)
        val since = saved.holding["${id.raw}"] ?: return
        fun hasLeft() = moves(id).any { (it.kind == Move.Kind.ENDED || it.kind == Move.Kind.CLAIMED) && (it.at ?: 0L) / 1000.0 > since - 3_600 }
        if (hasLeft()) return
        readHistory(id)
        if (owner != account) throw signedOut()
        if (hasLeft()) return
        val empty = saved.emptySince["${id.raw}"]
        if (empty == null || System.currentTimeMillis() / 1000.0 - empty <= 3_600) throw failure(InheritanceException.Failure.UNSURE)
    }

    // Inheritances left to someone here: found from their own address, on any full node

    /** A Trusted Address that isn't in K (another wallet's): followed only when something is left to it. */
    suspend fun lookUp(text: String): Unit = withContext(Dispatchers.Main.immediate) {
        load()
        val typed = text.trim().lowercase()
        val script = if (KaspaAddress.isValidOnActiveNetwork(typed)) InheritanceScripts.script(typed) else null
        if (script == null) throw failure(InheritanceException.Failure.NOT_AN_ADDRESS)
        val owner = account
        val look = find(listOf(script), all = true)
        if (owner != account) throw signedOut()
        // some of it couldn't be read: not the same as nothing there
        if (look.found.isEmpty() && !look.isComplete) throw failure(InheritanceException.Failure.NO_NODE)
        if (look.found.isEmpty()) {
            throw failure(if (vaults.any { trustedScript(it)?.contentEquals(script) == true }) InheritanceException.Failure.OWN else InheritanceException.Failure.NOTHING_LEFT)
        }
        val hex = KachatNames.hex(script)
        change {
            copy(
                watched = if (hex in watched) watched else watched + hex,
                left = left.filterNot { it.trusted == hex && it.id in look.checked } + look.found.map { it.first },
            )
        }
        _leftHeld.value = _leftHeld.value + look.found.associate { it.first.id to it.second }
        save()
        remind()
        startLoop()
    }

    fun stopFollowing(left: Left) {
        _leftHeld.value = _leftHeld.value - saved.left.filter { it.trusted == left.trusted }.map { it.id }.toSet()
        change { copy(watched = watched.filter { it != left.trusted }, left = this.left.filter { it.trusted != left.trusted }) }
        save()
        scope.launch { remind() }
    }

    /** Every address this account could be left something on: its own, its Cold Storage's, its multisig wallets' and the ones looked up. */
    private suspend fun ownScripts(): List<ByteArray> {
        val account = account ?: return emptyList()
        val texts = ArrayList<String>()
        texts += account
        withContext(Dispatchers.Default) {
            val active = walletManager.getActiveAccount()
            if (active != null) {
                texts += walletManager.deriveSpendingAddresses(0..WalletManager.legacyMaxSpendingIndex(active)).values
                val quantumMax = WalletManager.maxQuantumIndex(active)
                if (quantumMax >= 0) {
                    texts += walletManager.deriveSpendingAddresses(WalletManager.QUANTUM_INDEX_BASE until WalletManager.QUANTUM_INDEX_BASE + quantumMax + 1).values
                }
            }
            // its Cold Storage's: an account's first 300 addresses, or as many as it has
            for (cold in runCatching { coldStorage.get().getAccounts() }.getOrDefault(emptyList())) {
                texts += cold.quantumList.map { it.address }
                val root = KaspaExtendedPublicKey.parse(cold.kpub).getOrNull()?.let { runCatching { KaspaExtendedPublicKey.toDeterministicKey(it) }.getOrNull() }
                if (root != null) {
                    for (index in 0..minOf(299, maxOf(cold.maxDerivedIndex, 0))) {
                        runCatching { KaspaExtendedPublicKey.deriveChildAddress(root, chain = 0, index = index) }.getOrNull()?.let { texts += it }
                    }
                }
            }
        }
        // its multisig wallets' too (audit 2026-12-16 I9)
        for (wallet in runCatching { multisig.get().wallets.value }.getOrDefault(emptyList())) {
            texts += runCatching { multisig.get().ownAddresses(wallet.id) }.getOrDefault(emptySet())
        }
        val seen = HashSet<String>()
        return (texts.filter { KaspaAddress.isValidOnActiveNetwork(it) }.mapNotNull { InheritanceScripts.script(it) } + saved.watched.mapNotNull { runCatching { KachatNames.unhex(it) }.getOrNull() })
            .filter { seen.add(KachatNames.hex(it)) }
    }

    /** Coins at these addresses a node holds, by address (lowercased). Throws when no node answered. */
    private suspend fun plain(addresses: List<String>): Map<String, List<UtxoEntry>> {
        val found = HashMap<String, List<UtxoEntry>>()
        for (some in addresses.chunked(300)) {
            for ((address, coins) in UtxosByAddress.group(network.coins(some, allowRestFallback = false), some)) {
                val real = coins.filter { it.utxoEntry.isPlainSpendable }
                if (real.isNotEmpty()) found[address] = real
            }
        }
        return found
    }

    private class Found(val found: List<Pair<Left, Map<Int, Long>>>, val checked: Set<String>, val isComplete: Boolean)

    /**
     * Every vault with Kaspa in it that's left to one of these. Anyone can leave coins at these addresses: what they say is
     * believed only once the vault it names is there (audit 2026-12-16 S3).
     */
    private suspend fun find(scripts: List<ByteArray>, all: Boolean = false): Found {
        val beacons = withContext(Dispatchers.Default) {
            val out = LinkedHashMap<String, ByteArray>()
            for (script in scripts) InheritanceBeacon.address(script)?.lowercase()?.let { out.putIfAbsent(it, script) }
            out
        }
        val said = plain(beacons.keys.toList())
        val own = vaults.mapNotNull { seal(it)?.bytes?.let(KachatNames::hex) }.toSet()
        val pairs = said.flatMap { (address, coins) ->
            val trusted = beacons[address] ?: return@flatMap emptyList()
            InheritanceBeacon.seals(coins).filter { KachatNames.hex(it) !in own }.map { trusted to it }
        }
        // the ones already followed are looked at whatever their coins say (audit 2026-12-16 R6)
        val asked = scripts.map(KachatNames::hex).toSet()
        val known = saved.left.filter { it.trusted in asked }
        if (pairs.isEmpty() && known.isEmpty()) return Found(emptyList(), emptySet(), true)
        val markers = withContext(Dispatchers.Default) {
            val out = LinkedHashMap<String, MutableList<Pair<ByteArray, ByteArray>>>()
            for (pair in pairs) InheritanceMarker.address(pair.second)?.lowercase()?.let { out.getOrPut(it) { ArrayList() }.add(pair) }
            out
        }
        val others = ArrayList<Left>()
        val named = known.map { it.id }.toMutableSet()
        for ((address, coins) in plain(markers.keys.toList())) {
            for (pair in markers[address].orEmpty()) {
                for (id in InheritanceMarker.ids(coins, generation = 0, slot = 0)) {
                    val left = Left(KachatNames.hex(pair.first), KachatNames.hex(pair.second), id.raw)
                    if (named.add(left.id)) others.add(left)
                }
            }
        }
        // a few of the rest, the next few the next time
        others.sortBy { it.id }
        val from = if (others.size > LEFT_EACH && leftOffset < others.size) leftOffset else 0
        val some = others.drop(from).take(LEFT_EACH)
        leftOffset = from + some.size
        var isComplete = some.size == others.size
        val checked = HashSet<String>()
        val found = ArrayList<Pair<Left, Map<Int, Long>>>()
        for (item in known + some) {
            if (item.id in checked) continue
            val contract = item.contract ?: continue
            val coins = quietly { scan(contract, item.vault, item.days, all) }
            if (coins == null) {
                isComplete = false
                continue
            }
            checked.add(item.id)
            val held = sums(coins)
            if (held.isEmpty()) continue
            found.add(item.copy(days = held.keys.sorted()) to held)
        }
        return Found(found, checked, isComplete)
    }

    suspend fun refreshLeft(look: Boolean = false, all: Boolean = false): Unit = withContext(Dispatchers.Main.immediate) {
        if (isComingSoon) return@withContext
        load()
        val owner = account
        if (look || System.currentTimeMillis() - leftLookedAt > 3_600_000L) {
            val watched = saved.watched
            val asked = ownScripts()
            val looked = quietly { find(asked, all) } ?: return@withContext
            if (owner != account) return@withContext
            // what's left to look at: again in ten minutes
            leftLookedAt = if (looked.isComplete) System.currentTimeMillis() else System.currentTimeMillis() - 3_000_000L
            val before = asked.map(KachatNames::hex).toSet()
            val found = looked.found.toMutableList()
            // one looked up by hand, or let go of, while this was reading: neither undone by it
            found.removeAll { it.first.trusted in watched && it.first.trusted !in saved.watched }
            found += saved.left.filter { it.trusted !in before || it.id !in looked.checked }.map { it to (_leftHeld.value[it.id] ?: emptyMap()) }
            // one this account made itself, seen here before it was found on its own list: it's on that one
            val own = vaults.mapNotNull { seal(it)?.bytes?.let(KachatNames::hex) }.toSet()
            found.removeAll { it.first.seal in own }
            val left = found.map { it.first }.sortedBy { it.id }
            val held = HashMap<String, Map<Int, Long>>()
            for ((item, sums) in found) held.putIfAbsent(item.id, sums)
            // one never read yet isn't an empty one: its reminder stays
            for (item in left) if (_leftHeld.value[item.id] == null && item.id !in looked.checked) held.remove(item.id)
            if (_leftHeld.value != held) _leftHeld.value = held
            if (saved.left != left) {
                change { copy(left = left) }
                save()
            }
            return@withContext
        }
        for (left in saved.left) {
            val contract = left.contract ?: continue
            val found = quietly { coins(contract, left.days) } ?: continue
            if (owner != account) return@withContext
            var sums = sums(found)
            // its owner checked in: it ends another day now
            val isLess = total(sums) < (_leftHeld.value[left.id]?.let(::total) ?: 1L)
            val wait = if (left.vault.clock == InheritanceClock.MINUTES) 20_000L else 600_000L
            if ((isLess || left.vault.clock == InheritanceClock.MINUTES) && System.currentTimeMillis() - (scannedAt[left.id] ?: 0L) > wait) {
                val everywhere = quietly { scan(contract, left.vault, left.days) } ?: continue
                if (owner != account) return@withContext
                scannedAt[left.id] = System.currentTimeMillis()
                sums = sums(everywhere)
                val at = saved.left.indexOfFirst { it.id == left.id }
                if (at >= 0 && saved.left[at].days.toSet() != sums.keys) {
                    val updated = saved.left.toMutableList().also { it[at] = it[at].copy(days = sums.keys.sorted()) }
                    change { copy(left = updated) }
                    save()
                }
            }
            if (_leftHeld.value[left.id] != sums) _leftHeld.value = _leftHeld.value + (left.id to sums)
        }
    }

    // What each button does, as a plan its Review shows

    private class Everything(val owner: String, val contract: Inheritance, val seal: InheritanceSeal, val key: ByteArray, val coins: List<Inheritance.Coin>)

    /** What it's signed with and every coin it holds now, on whatever day. */
    private suspend fun everything(id: InheritanceID): Everything {
        load()
        val root = warm() ?: throw signedOut()
        val owner = account ?: throw signedOut()
        val contract = contract(id) ?: throw signedOut()
        val seal = seal(id) ?: throw signedOut()
        // every day, whatever is on the known ones: some may have come in from another phone (audit 2026-12-16 I2)
        val found = scan(contract, id, days(id))
        if (owner != account) throw signedOut()
        for (day in sums(found).keys) note(day, id)
        val all = found.flatMap { (day, coins) -> coins.map { Inheritance.Coin(it, day) } }.sortedByDescending { it.utxo.utxoEntry.amount }
        return Everything(owner, contract, seal, InheritanceSeal.ownerKey(root, id.place), all)
    }

    /** Check In: the whole limit again from today. */
    suspend fun planCheckIn(id: InheritanceID): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        val all = everything(id)
        // the network's day, whatever the phone's clock says: the contract takes none that hasn't come (audit 2026-12-16 R3)
        val networkDay = networkTime()?.let { (it * 1000 / id.clock.millis).toInt() }
        val today = networkDay ?: id.clock.now()
        val until = today + all.contract.limitDays
        val coins = all.coins.filter { it.day < until }
        if (all.coins.isEmpty()) throw failure(InheritanceException.Failure.NOTHING)
        if (coins.isEmpty()) throw InheritanceException(InheritanceException.Failure.UP_TO_DATE, id.clock)
        val plan = InheritancePlan(
            headline = covenantText(R.string.inh56_check_in, "Check In"),
            note = covenantText(R.string.inh56_will_end_instead, "", InheritanceText.day(until, id.clock)) + " " +
                covenantText(R.string.inh56_stays_in_vault, ""),
            to = InheritancePlan.Party(partyName(all.contract, id, until), all.contract.address(until), "hourglass", covenantText(R.string.inh56_same_vault_new_end, "")),
        )
        plan.from = parties(all.contract, id, coins, covenantText(R.string.inh56_vault_address_now, ""))
        plan.groups = listOf(covenantText(R.string.inh56_move_end_date, ""))
        val rate = host.urgentRate()
        for (batch in batches(coins)) {
            val transaction = all.contract.checkIn(batch, today, all.seal, all.key, rate)
            plan.add(transaction, fee(transaction, batch.map { it.utxo }))
            plan.steps.add(step(0, transaction, all.owner, leaves = false, move = Triple(id, Move.Kind.CHECKED_IN, until)) { note(until, id) })
        }
        if (plan.steps.isEmpty()) throw failure(InheritanceException.Failure.NOTHING)
        val moved = plan.sompi
        val owner = all.owner
        plan.onEnd = { allSent ->
            if (allSent && account == owner) {
                // its reminders move now, not when a node shows it: K may be closed right after (audit 2026-12-17 I6)
                setHeld(id, (_held.value[id].orEmpty()).filter { it.key > until } + (until to moved))
                scope.launch { remind() }
            }
            scope.launch { run() }
            if (allSent) covenantText(R.string.inh56_checked_in_now, "", InheritanceText.day(until, id.clock)) else null
        }
        plan
    }

    /** End Early: everything to the Reset Address. */
    suspend fun planEnd(id: InheritanceID): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        val all = everything(id)
        if (all.coins.isEmpty()) throw failure(InheritanceException.Failure.NOTHING)
        val plan = InheritancePlan(
            headline = covenantText(R.string.inh56_end_early, "End Early"),
            note = covenantText(R.string.inh56_end_early_note, ""),
            to = InheritancePlan.Party(covenantText(R.string.inh56_reset_address, "Reset Address"), InheritanceScripts.address(all.seal.reset), "arrow.uturn.backward"),
        )
        plan.from = parties(all.contract, id, all.coins)
        plan.groups = listOf(covenantText(R.string.inh56_everything_in_vault, ""))
        val rate = host.urgentRate()
        for (batch in batches(all.coins)) {
            val transaction = all.contract.end(batch, all.seal, all.key, rate)
            plan.add(transaction, fee(transaction, batch.map { it.utxo }))
            plan.steps.add(step(0, transaction, all.owner, leaves = true, move = Triple(id, Move.Kind.ENDED, null)))
        }
        if (plan.steps.isEmpty()) throw failure(InheritanceException.Failure.NOTHING)
        plan.onEnd = { _ -> scope.launch { run() }; null }
        plan
    }

    /** Its day has come: to the Trusted Address. By the one it's left to, or by its owner ([id]). */
    suspend fun planClaim(contract: Inheritance, vault: InheritanceID, id: InheritanceID? = null): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: throw signedOut()
        val known = id?.let { days(it) } ?: saved.left.firstOrNull { it.contract == contract }?.days.orEmpty()
        val found = scan(contract, vault, known)
        if (owner != account) throw signedOut()
        if (found.isEmpty()) throw failure(InheritanceException.Failure.NOTHING)
        val coins = found.flatMap { (day, coins) -> coins.map { Inheritance.Coin(it, day) } }
            .filter { vault.clock.isOver(it.day) && it.utxo.utxoEntry.amount > Inheritance.SPECK_SOMPI }
            .sortedByDescending { it.utxo.utxoEntry.amount }
        if (coins.isEmpty()) throw failure(InheritanceException.Failure.NOT_OVER)
        val plan = InheritancePlan(
            headline = covenantText(R.string.inh56_claim, "Claim"),
            note = covenantText(R.string.inh56_claim_note, ""),
            to = InheritancePlan.Party(covenantText(R.string.inh56_trusted_address, "Trusted Address"), contract.trustedAddress, "person.badge.shield.checkmark.fill"),
        )
        plan.from = parties(contract, id, coins)
        plan.groups = listOf(covenantText(R.string.inh56_everything_in_vault, ""))
        val rate = host.urgentRate()
        for (coin in coins) {
            val transaction = contract.claim(coin, rate)
            plan.add(transaction, fee(transaction, listOf(coin.utxo)))
            plan.steps.add(step(0, transaction, owner, leaves = true, move = id?.let { Triple(it, Move.Kind.CLAIMED, null) }))
        }
        plan.onEnd = { _ -> scope.launch { run() }; null }
        plan
    }

    /** One transaction already signed: exactly what the Review showed. [before]: kept before it goes. */
    private fun step(
        group: Int, transaction: RawTransaction, owner: String, leaves: Boolean, move: Triple<InheritanceID, Move.Kind, Int?>? = null,
        before: () -> Unit = {},
    ): InheritancePlan.Step = InheritancePlan.Step(group) {
        withContext(Dispatchers.Main.immediate) {
            before()
            if (move != null) {
                if (move.second == Move.Kind.CHECKED_IN) checkingIn[move.first] = System.currentTimeMillis() else checkingIn.remove(move.first)
            }
            val txId = host.send(transaction, owner, leaves, quiet = false)
            // in its history at once, whenever the REST API lists it
            if (account == owner && move != null) {
                keep(listOf(Move(txId.lowercase(), move.first.raw, move.second, transaction.outputs.firstOrNull()?.amount ?: 0L, System.currentTimeMillis(), move.third)))
            }
            txId
        }
    }

    // The backup: a setup's Reset Address for its owner, and for each vault its Trusted Address for its owner, what tells
    // that address, and which vault it is

    private class DataCoin(val place: InheritancePlace, val coins: List<UtxoEntry>)

    private suspend fun readData(root: ByteArray, item: InheritanceData.Item): List<DataCoin> {
        val places = withContext(Dispatchers.Default) { InheritanceData.places(root, item) }
        if (places.size != InheritanceData.COINS) throw signedOut()
        val held = plain(places.map { it.address.lowercase() })
        return places.map { DataCoin(it, held[it.address.lowercase()].orEmpty()) }
    }

    /** The address they say, the oldest at each place first, then the others (audit 2026-12-17 I1). */
    private fun said(data: List<DataCoin>, root: ByteArray, item: InheritanceData.Item): ByteArray? =
        InheritanceData.read(data.map { place ->
            place.coins.filter { InheritanceData.isInRange(it.utxoEntry.amount) }.sortedBy { it.utxoEntry.blockDaaScore }.take(16).map { it.utxoEntry.amount }
        }, root, item)

    /** One vault's part of the backup as a node has it. */
    private class Backup(
        val id: InheritanceID, val trusted: ByteArray, val seal: InheritanceSeal, val markerAddress: String,
        /** Its own coin only: anyone can send another there. */
        val marker: List<UtxoEntry>, val data: List<DataCoin>, val beacon: List<UtxoEntry>,
    )

    private suspend fun readBackup(id: InheritanceID, trusted: ByteArray, seal: InheritanceSeal): Backup {
        val root = warm() ?: throw signedOut()
        val marker = InheritanceMarker.address(seal.bytes) ?: throw signedOut()
        val beacon = InheritanceBeacon.address(trusted)?.lowercase() ?: throw signedOut()
        val owner = account
        val data = readData(root, InheritanceData.Item.Trusted(id))
        val held = plain(listOf(marker.lowercase(), beacon))
        val backup = Backup(id, trusted, seal, marker, held[marker.lowercase()].orEmpty().filter { it.utxoEntry.amount == InheritanceMarker.amount(id) }, data, held[beacon].orEmpty())
        // its marker on chain once: from then on, nothing of its backup there means it was taken back (`forgetDeleted`)
        if (backup.marker.isNotEmpty() && owner != null && owner == account && id.raw in saved.vaults && id.raw !in saved.markerSeen) {
            change { copy(markerSeen = markerSeen + id.raw) }
            save()
        }
        return backup
    }

    private suspend fun readBackup(id: InheritanceID): Backup {
        val trusted = trustedScript(id) ?: throw signedOut()
        val seal = seal(id) ?: throw signedOut()
        return readBackup(id, trusted, seal)
    }

    /** One line of the backup on chain, for its screen. [vault] null: the Reset Address's part. */
    class BackupLine(val id: String, val vault: InheritanceID?, val coins: List<Pair<String, Long>>) {
        val sompi: Long get() = coins.fold(0L) { a, b -> ContractSpend.plus(a, b.second) }
    }

    /** Everything of it a node holds now. Null when none answered. */
    suspend fun backupLines(): List<BackupLine>? = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: return@withContext null
        val root = warm() ?: return@withContext null
        fun held(data: List<DataCoin>) = data.flatMap { item -> item.coins.map { item.place.address to it.utxoEntry.amount } }
        val lines = ArrayList<BackupLine>()
        if (hasSetup) {
            val data = quietly { readData(root, InheritanceData.Item.Reset(generation)) } ?: return@withContext null
            if (owner != account) return@withContext null
            lines.add(BackupLine("reset", null, held(data)))
        }
        for (id in vaults) {
            val backup = quietly { readBackup(id) } ?: return@withContext null
            if (owner != account) return@withContext null
            val coins = backup.marker.map { backup.markerAddress to it.utxoEntry.amount }.toMutableList()
            coins += held(backup.data)
            val own = InheritanceBeacon.own(backup.beacon, backup.seal.bytes)
            val address = InheritanceBeacon.address(backup.trusted)
            if (own != null && address != null) coins.add(address to ContractSpend.total(own))
            lines.add(BackupLine("${id.raw}", id, coins))
        }
        lines.filter { it.coins.isNotEmpty() }
    }

    /**
     * A new vault left to [trusted]: its whole backup, the Reset Address's too the first time, paid by the address picked.
     * On the list once every coin went.
     */
    suspend fun planCreate(trusted: ByteArray, newReset: ByteArray?, months: Int, payerIndex: Int): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: throw signedOut()
        val root = warm() ?: throw signedOut()
        if (isComingSoon) throw signedOut()
        checkClock(needsAnswer = true)
        // none on this phone: never before knowing there are none on chain (2026-12-16). And any made on another phone since,
        // so this one isn't put in a place that's taken (audit 2026-12-16 I2)
        restore()
        if (owner != account) throw signedOut()
        if (newReset != null && hasSetup) {
            _hasLooked.value = true
            throw failure(InheritanceException.Failure.FOUND_EARLIER)
        }
        var setup = generation
        // the first one ever here
        if (!hasSetup && setup == 0 && newReset != null) setup = InheritanceData.firstSetup(newReset)
        val known = saved.setups["$setup"]?.let { runCatching { KachatNames.unhex(it) }.getOrNull() }
        val reset = known ?: newReset ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
        if (reset.contentEquals(trusted)) throw failure(InheritanceException.Failure.SAME_ADDRESS)
        if (known == null && isVault(reset)) throw failure(InheritanceException.Failure.VAULT_ADDRESS)
        while (known == null && setup < InheritanceData.GENERATIONS - 1 && setup in saved.owedSetups) setup += 1
        var setupData = readData(root, InheritanceData.Item.Reset(setup))
        if (known == null) {
            // another address's coins there (a try given up): the next setup, never one stream over two contents
            while (setup < InheritanceData.GENERATIONS - 1) {
                val expected = InheritanceData.encode(reset, root, InheritanceData.Item.Reset(setup)) ?: break
                val pairs = setupData.zip(expected)
                if (!pairs.any { (data, amount) -> data.coins.any { InheritanceData.isInRange(it.utxoEntry.amount) && it.utxoEntry.amount != amount } }) break
                // any of it exactly this address's: a try that goes on, whatever a stranger sent there
                if (pairs.any { (data, amount) -> data.coins.any { it.utxoEntry.amount == amount } }) break
                // one that can't be read and wasn't begun here may be a vault's: left alone, never sent back (audit 2026-12-17 I1)
                val isTry = saved.tried["$setup"] != null || !isMostlyThere(setupData)
                if (isTry && setup !in saved.owedSetups) {
                    val s = setup
                    change { copy(owedSetups = owedSetups + s) }
                    save()
                }
                setup += 1
                setupData = readData(root, InheritanceData.Item.Reset(setup))
            }
        }
        if (owner != account) throw signedOut()

        // the same one again after a try that stopped goes on where that did
        val trustedHex = KachatNames.hex(trusted)
        val again = saved.unfinished.keys.mapNotNull { it.toLongOrNull() }.map { InheritanceID(it) }.firstOrNull {
            it.generation == setup && it.months == months && saved.trusted["${it.raw}"] == trustedHex &&
                (known != null || saved.tried["$setup"] == KachatNames.hex(reset))
        }
        val id: InheritanceID = if (again != null) again else {
            val taken = (saved.vaults + saved.owedVaults + saved.unfinished.keys.mapNotNull { it.toLongOrNull() }).map { InheritanceID(it).place }.toSet()
            val free = (0 until InheritanceID.SLOTS).map { setup * InheritanceID.SLOTS + it }.filter { it !in taken }.toMutableList()
            // nor one where a coin says there's a vault already: two in one place have one seal
            val placeOf = withContext(Dispatchers.Default) {
                val out = HashMap<String, Int>()
                for (place in free) {
                    val seal = InheritanceSeal.of(root, place, reset) ?: continue
                    InheritanceMarker.address(seal.bytes)?.lowercase()?.let { out[it] = place }
                }
                out
            }
            val full = plain(placeOf.keys.toList()).keys.mapNotNull { placeOf[it] }.toSet()
            if (owner != account) throw signedOut()
            free.removeAll { it in full }
            if (InheritanceClock.DAYS.now() > InheritanceID.LAST_DAY) throw failure(InheritanceException.Failure.CLOCK)
            // any of them, not the first: after a reinstall nothing says which were used
            var pick = free.filter { it !in saved.used }.randomOrNull() ?: free.randomOrNull()
            // nor, after a reinstall, a deleted vault's place: its funding address has been on chain, and paying from it again ties the
            // two together (iOS 75f61141, audit 2026-12-20). Asked of a node and the history; one that can't be checked keeps the pick
            val foundUsed = HashSet<Int>()
            for (candidate in free.filter { it !in saved.used }.shuffled().take(8)) {
                val address = InheritanceData.fund(root, candidate)?.address ?: continue
                var used = network.history(address, 1)?.isNotEmpty()
                if (used != true) {
                    // the history can be behind: a node says whether it holds anything now (iOS f4e704f4 `freshAddressUsedState`)
                    val holds = try {
                        network.coins(listOf(address), allowRestFallback = false).isNotEmpty()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        false
                    }
                    if (holds) used = true
                }
                if (owner != account) throw signedOut()
                if (used == false) { pick = candidate; break }
                if (used == null) break
                foundUsed += candidate
            }
            // never one just found used: only one not checked, or proven unused (iOS 953af3a1, audit 2026-12-21 L-Vaults). Every free
            // one found used: the pick stands rather than no vault at all
            val chosen = pick
            if (chosen != null && chosen in foundUsed) {
                val rest = free.filter { it !in foundUsed }
                (rest.filter { it !in saved.used }.randomOrNull() ?: rest.randomOrNull())?.let { pick = it }
            }
            val place = pick ?: throw failure(InheritanceException.Failure.TOO_MANY)
            InheritanceID(setup, place % InheritanceID.SLOTS, months, maxOf(InheritanceID.FIRST_DAY, InheritanceClock.DAYS.now()), Random.nextInt(InheritanceID.NONCES))
        }
        if (!id.isValid) throw signedOut()
        val seal = InheritanceSeal.of(root, id.place, reset) ?: throw signedOut()
        val backup = readBackup(id, trusted, seal)
        // a setup in use has its Reset Address's coins; any gone missing aren't this vault's to pay for (`planRepair`)
        val sends = (if (known == null) missing(setupData, reset, root, InheritanceData.Item.Reset(setup)) else emptyList()) + payments(backup, root)
        if (owner != account) throw signedOut()
        val fund = InheritanceData.fund(root, id.place) ?: throw signedOut()
        val plan = InheritancePlan(
            headline = covenantText(R.string.inh56_create_vault, "Create an Inheritance Vault"),
            note = covenantText(R.string.inh56_create_note, ""),
            to = InheritancePlan.Party(covenantText(R.string.inh56_vault_backup_of, "", InheritanceText.title(id)), null, "lock.shield.fill"),
        )
        plan.groups = listOf(covenantText(R.string.inh56_payment_for_backup, ""), covenantText(R.string.inh56_backup_coins, ""))
        plan.isChained = true
        plan.leavesYou = true
        plan.madeInheritance = id
        if (sends.isNotEmpty()) host.pay(sends, fund, plan, payerIndex, owner)
        // given up while the Review was up, and some of it on its way back: worked out again (audit 2026-12-16 I8)
        val planned = setup
        val isAgain = again != null
        plan.recheck = {
            withContext(Dispatchers.Main.immediate) {
                if (account != owner) throw signedOut()
                if (id.raw in saved.owedVaults || planned in saved.owedSetups || (isAgain && saved.unfinished["${id.raw}"] == null)) {
                    throw failure(InheritanceException.Failure.GIVEN_UP)
                }
            }
        }
        plan.onFirst = {
            if (account == owner) {
                // before any of it is on chain: whatever this stops at can be finished, or taken back
                val now = System.currentTimeMillis() / 1000.0
                change {
                    copy(
                        tried = if (known == null) tried + ("$planned" to KachatNames.hex(reset)) else tried,
                        trusted = this.trusted + ("${id.raw}" to trustedHex),
                        unfinished = unfinished + ("${id.raw}" to now),
                        used = if (id.place in used) used else used + id.place,
                    )
                }
                synchronized(lock) {
                    seals[id.place] = seal
                    contracts.remove(id)
                }
                isWanted(id)
                save()
            }
        }
        plan.onEnd = { allSent ->
            if (allSent && account == owner) made(id)
            null
        }
        plan
    }

    /** Nothing of its backup is owed back any more. */
    private fun isWanted(id: InheritanceID) {
        change {
            copy(owedVaults = owedVaults.filter { it != id.raw }, owedSetups = owedSetups.filter { it != id.generation }, owedFunds = owedFunds.filter { it != id.place })
        }
    }

    /** Its whole backup is out: on the list. */
    private fun made(id: InheritanceID) {
        val setup = "${id.generation}"
        isWanted(id)
        val reset = saved.tried[setup]
        change {
            var next = this
            if (reset != null) next = next.copy(setups = setups + (setup to reset), tried = tried - setup, generation = maxOf(generation, id.generation))
            next.copy(unfinished = next.unfinished - "${id.raw}", vaults = if (id.raw in next.vaults) next.vaults else next.vaults + id.raw)
        }
        noteSent("${id.raw}")
        if (_held.value[id] == null) setHeld(id, emptyMap())
        save()
    }

    /** One that stopped halfway (K closed, no answer): all of it there after all is a vault; else, after a while, it comes back. */
    private suspend fun settleUnfinished() {
        val owner = account ?: return
        val root = warm() ?: return
        for (raw in saved.unfinished.keys.sorted()) {
            val number = raw.toLongOrNull()
            if (number == null) {
                change { copy(unfinished = unfinished - raw) }
                continue
            }
            val id = InheritanceID(number)
            val backup = quietly { readBackup(id) } ?: continue
            val left = runCatching { payments(backup, root) }.getOrNull() ?: continue
            val reset = resetScript(id.generation) ?: continue
            val data = quietly { readData(root, InheritanceData.Item.Reset(id.generation)) } ?: continue
            val missing = runCatching { missing(data, reset, root, InheritanceData.Item.Reset(id.generation)) }.getOrNull() ?: continue
            if (owner != account) continue
            // being made this very moment, or tried again since
            if (host.isActing) continue
            val since = saved.unfinished[raw] ?: continue
            if (left.isEmpty() && (missing.isEmpty() || saved.setups["${id.generation}"] != null)) {
                made(id)
            } else if (System.currentTimeMillis() / 1000.0 - since > 600) {
                // what it was paid with isn't there yet (audit 2026-12-17 T-A)
                val fund = InheritanceData.fund(root, id.place)
                if (fund != null && host.isFundingComing(fund.address)) continue
                if (owner != account || host.isActing || saved.unfinished[raw] == null) continue
                change {
                    copy(
                        unfinished = unfinished - raw, owedVaults = owedVaults + id.raw,
                        owedFunds = if (id.place in owedFunds) owedFunds else owedFunds + id.place,
                        // its setup never came to be
                        owedSetups = if (setups["${id.generation}"] == null && id.generation !in owedSetups) owedSetups + id.generation else owedSetups,
                    )
                }
                save()
            }
        }
    }

    /** An empty vault for good: its backup back. */
    suspend fun planDelete(id: InheritanceID): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        load()
        warm()
        val owner = account ?: throw signedOut()
        if (contract(id) == null) throw if (saved.goneAt["${id.raw}"] != null) failure(InheritanceException.Failure.RETURNING) else signedOut()
        // another phone's in the same place keeps what they share
        restore()
        confirmEmpty(id)
        if (owner != account) throw signedOut()
        // its history stays in Details: whatever of it isn't on this phone yet, while its addresses are still known
        scope.launch { readHistory(id) }
        val plan = returns(
            covenantText(R.string.inh56_delete_for_good, "Delete for Good"), covenantText(R.string.inh56_delete_note, ""), owner, listOf(id), emptyList(),
        )
        // Kaspa that arrived while the Review was up (audit 2026-12-16 I3)
        plan.recheck = { withContext(Dispatchers.Main.immediate) { confirmEmpty(id) } }
        plan
    }

    /** Everything this setup has on chain back, for a new Reset Address: only with every vault empty. */
    suspend fun planReset(): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        load()
        warm()
        val owner = account ?: throw signedOut()
        if (!hasSetup) throw if (saved.owedSetups.isEmpty()) signedOut() else failure(InheritanceException.Failure.RETURNING)
        // another phone's vaults go with it, so they're looked at too (audit 2026-12-16 I2)
        restore()
        val gone = vaults
        val setups = saved.setups.keys.mapNotNull { it.toIntOrNull() }.sorted()
        for (id in gone) confirmEmpty(id)
        if (owner != account) throw signedOut()
        scope.launch { for (id in gone) readHistory(id) }
        val plan = returns(
            covenantText(R.string.inh56_reset_vaults, "Reset Inheritance Vaults"),
            covenantText(R.string.inh56_cant_recover, "") + "\n" + covenantText(R.string.inh56_cant_recover_note, ""),
            owner, gone, setups,
        )
        // Kaspa that arrived while the Review was up: its vault isn't deleted under it
        plan.recheck = {
            withContext(Dispatchers.Main.immediate) {
                restore()
                if (vaults.toSet() != gone.toSet()) throw failure(InheritanceException.Failure.FOUND_EARLIER)
                for (id in gone) confirmEmpty(id)
            }
        }
        plan
    }

    /** Coins of the backup that one transaction takes back. [isWhole]: all of them or none. */
    private class Back(val coins: List<UtxoEntry>, val isWhole: Boolean = false, val make: (List<UtxoEntry>, String) -> RawTransaction)

    private fun plainBack(place: InheritancePlace, coins: List<UtxoEntry>): Back? {
        if (isEmpty(coins)) return null
        return Back(coins) { some, home -> returnTransaction(some, place, home) }
    }

    /** A vault's part, what was sent last first: while the rest is there, the words alone can take it back. */
    private suspend fun onChain(id: InheritanceID): List<Back> {
        val root = warm() ?: throw signedOut()
        val seal = seal(id) ?: throw signedOut()
        val backupKey = InheritanceSeal.backupKey(root, id.place)
        val back = ArrayList<Back>()
        // another vault in the same place (made on another phone) may be told by the same coins
        val trusted = trustedScript(id)
        val isShared = vaults.any { it != id && it.place == id.place && trustedScript(it)?.contentEquals(trusted ?: ByteArray(0)) == true }
        if (!isShared && trusted != null) {
            val address = InheritanceBeacon.address(trusted)?.lowercase()
            val own = address?.let { InheritanceBeacon.own(plain(listOf(it))[it].orEmpty(), seal.bytes) }
            if (own != null) back.add(Back(own, isWhole = true) { coins, home -> InheritanceBeacon.take(coins, trusted, seal, backupKey, ContractSpend.script(home)) })
        }
        back += readData(root, InheritanceData.Item.Trusted(id)).mapNotNull { plainBack(it.place, it.coins) }
        InheritanceMarker.address(seal.bytes)?.lowercase()?.let { address ->
            val coins = plain(listOf(address))[address].orEmpty().filter { it.utxoEntry.amount == InheritanceMarker.amount(id) }
            if (!isEmpty(coins)) back.add(Back(coins.take(20)) { some, home -> InheritanceMarker.take(some, seal, backupKey, ContractSpend.script(home)) })
        }
        return back
    }

    private suspend fun fundOnChain(number: Int): List<Back> {
        val root = warm() ?: throw signedOut()
        val fund = InheritanceData.fund(root, number) ?: throw signedOut()
        return listOfNotNull(plainBack(fund, plain(listOf(fund.address.lowercase()))[fund.address.lowercase()].orEmpty()))
    }

    private suspend fun setupOnChain(setup: Int): List<Back> {
        val root = warm() ?: throw signedOut()
        return readData(root, InheritanceData.Item.Reset(setup)).mapNotNull { plainBack(it.place, it.coins) }
    }

    /** Off the list, with what of them is still on chain on its way back. */
    private fun letGo(gone: List<InheritanceID>, setups: List<Int>) {
        for (id in gone) {
            val contract = contract(id)
            val addresses = if (contract == null) emptyList() else days(id).mapNotNull { address(contract, it) }
            val now = System.currentTimeMillis() / 1000.0
            change {
                copy(
                    vaults = vaults.filter { it != id.raw },
                    // its Trusted Address is kept until it's all back: it takes it
                    owedVaults = if (id.raw in owedVaults) owedVaults else owedVaults + id.raw,
                    owedFunds = if (id.place in owedFunds) owedFunds else owedFunds + id.place,
                    gone = this.gone + addresses,
                    days = days - "${id.raw}",
                    holding = holding - "${id.raw}",
                    emptySince = emptySince - "${id.raw}",
                    markerSeen = markerSeen.filter { it != id.raw },
                    goneAt = goneAt.filter { now - it.value < 86_400 } + ("${id.raw}" to now),
                )
            }
            setHeld(id, null)
        }
        for (setup in setups) {
            val fund = InheritanceData.RESET_FUNDS + setup
            change {
                copy(
                    tried = this.setups["$setup"]?.let { tried + ("$setup" to it) } ?: (tried - "$setup"),
                    setups = this.setups - "$setup",
                    owedSetups = if (setup in owedSetups) owedSetups else owedSetups + setup,
                    owedFunds = if (fund in owedFunds) owedFunds else owedFunds + fund,
                    generation = minOf(maxOf(generation, setup + 1), InheritanceData.GENERATIONS - 1),
                )
            }
            _needsBackup.value = false
        }
        save()
    }

    /**
     * Deleted, or reset, on another phone with the same words: nothing of its backup is left, and it holds nothing. It
     * leaves the list here too (2026-12-17). Seen twice, a minute apart beside the rest of its setup, an hour when the
     * whole setup is gone, and never one being made.
     */
    private suspend fun forgetDeleted() {
        val owner = account ?: return
        val root = warm() ?: return
        if (!hasSetup) return
        fun isSettled(name: String, wait: Long): Boolean {
            val since = deletedSince.getOrPut(name) { System.currentTimeMillis() }
            return System.currentTimeMillis() - since >= wait
        }
        val now = System.currentTimeMillis()
        for (setup in (vaults.map { it.generation } + saved.setups.keys.mapNotNull { it.toIntOrNull() }).toSortedSet()) {
            val mine = vaults.filter { it.generation == setup }
            if (mine.any { saved.unfinished["${it.raw}"] != null || now - (sentAt("${it.raw}") ?: 0L) < 900_000L }) continue
            if (now - (sentAt("reset$setup") ?: 0L) < 900_000L) continue
            val reset = quietly { readData(root, InheritanceData.Item.Reset(setup)) } ?: continue
            if (owner != account) continue
            val isSetupThere = reset.any { it.coins.isNotEmpty() }
            val without = ArrayList<InheritanceID>()
            for (id in mine) {
                val backup = quietly { readBackup(id) } ?: return
                if (owner != account) return
                // its own coins at the beacon: anybody can send others there
                val beacon = InheritanceBeacon.missing(backup.beacon, backup.seal.bytes).size
                // only one whose marker this phone has seen on chain (audit 2026-12-17-2 #9)
                if (id.raw in saved.markerSeen && backup.marker.isEmpty() && backup.data.all { it.coins.isEmpty() } &&
                    beacon * InheritanceBeacon.EACH >= InheritanceBeacon.amounts(backup.seal.bytes).size
                ) {
                    without.add(id)
                } else {
                    deletedSince.remove("${id.raw}")
                }
            }
            if (isSetupThere) {
                deletedSince.remove("s$setup")
                for (id in without) {
                    if (!isSettled("${id.raw}", 50_000L)) continue
                    if (quietly { confirmEmpty(id) } == null || owner != account) continue
                    Log.i(TAG, "one deleted on another phone left the list")
                    letGo(listOf(id), emptyList())
                }
            } else if (without.size == mine.size && isSettled("s$setup", 3_600_000L)) {
                for (id in mine) if (quietly { confirmEmpty(id) } == null || owner != account) return
                Log.i(TAG, "setup $setup was reset on another phone")
                letGo(mine, listOf(setup))
            }
        }
    }

    private suspend fun returns(headline: String, note: String, owner: String, gone: List<InheritanceID>, setups: List<Int>): InheritancePlan {
        val back = ArrayList<Back>()
        for (id in gone) back += onChain(id) + fundOnChain(id.place)
        for (setup in setups) back += fundOnChain(InheritanceData.RESET_FUNDS + setup) + setupOnChain(setup)
        // a fresh quantum-protected address, always (audit 2026-12-17)
        val home = host.homeForReturns(WalletManager.QUANTUM_INDEX_BASE)
        if (home == null || owner != account) throw failure(InheritanceException.Failure.NO_NODE)
        val plan = InheritancePlan(
            headline, note,
            InheritancePlan.Party(walletManager.ownAddressLabel(home) ?: covenantText(R.string.inh56_fresh_quantum, "Fresh Quantum-Resistant Address"), home, "wallet.pass.fill"),
        )
        plan.from = listOf(InheritancePlan.Party(covenantText(R.string.inh56_vault_backup, "Vault Backup"), null, "lock.shield.fill"))
        plan.groups = listOf(covenantText(R.string.inh56_backup_back_to_you, ""))
        for (item in back) {
            val coins = item.coins.filter { !host.isSpentHere(coinName(it)) }
            if ((coins.size != item.coins.size && item.isWhole) || isEmpty(coins)) continue
            val transaction = item.make(coins, home)
            plan.add(transaction, fee(transaction, coins))
            plan.steps.add(InheritancePlan.Step(0) { host.send(transaction, owner, leaves = false, quiet = true) })
        }
        // once the first coin is on its way back: one that couldn't go forgets nothing
        plan.afterFirst = { if (account == owner) letGo(gone, setups) }
        plan.onEnd = { _ ->
            host.usedTakeOutAddress(home)
            scope.launch { remind() }
            null
        }
        return plan
    }

    /**
     * Kaspa left on a temporary address: a try that ended before anything of it was kept, or K removed halfway (audit
     * 2026-12-16 I7). Only what's been there an hour. True when there's one too new to take back.
     */
    private suspend fun checkFunds(all: Boolean = false): Boolean {
        val owner = account ?: return false
        val root = warm() ?: return false
        if (!all && System.currentTimeMillis() - fundsCheckedAt <= 3_600_000L) return false
        val isWide = all || !saved.fundsLooked
        val numbers = HashSet(saved.unfinished.keys.mapNotNull { it.toLongOrNull() }.map { InheritanceID(it).place })
        if (isWide) {
            numbers.addAll(0 until InheritanceData.RESET_FUNDS + InheritanceData.GENERATIONS)
        } else {
            for (setup in (saved.setups.keys + saved.tried.keys).mapNotNull { it.toIntOrNull() }.toSet()) {
                numbers.addAll(setup * InheritanceID.SLOTS until (setup + 1) * InheritanceID.SLOTS)
                numbers.add(InheritanceData.RESET_FUNDS + setup)
            }
        }
        val numberOf = withContext(Dispatchers.Default) {
            val out = HashMap<String, Int>()
            for (number in numbers) InheritanceData.fund(root, number)?.let { out.putIfAbsent(it.address.lowercase(), number) }
            out
        }
        if (owner != account) return false
        val held = quietly { plain(numberOf.keys.toList()) } ?: return false
        if (owner != account) return false
        // a little is what a payment leaves over
        val some = held.filter { ContractSpend.total(it.value) > 25_000_000L }
        var isYoung = false
        if (some.isNotEmpty()) {
            val score = network.virtualDaaScore()
            if (score == null || score <= 36_000L || owner != account) return false
            for ((address, coins) in some) {
                val number = numberOf[address] ?: continue
                if (number in saved.owedFunds) continue
                if (!coins.all { it.utxoEntry.blockDaaScore < score - 36_000L }) {
                    isYoung = true
                    continue
                }
                change { copy(owedFunds = owedFunds + number) }
                save()
            }
        }
        fundsCheckedAt = System.currentTimeMillis()
        // one that's still young is looked for again
        if (isWide && !isYoung && !saved.fundsLooked) {
            change { copy(fundsLooked = true) }
            save()
        }
        return isYoung
    }

    /** What a delete, a reset or a given-up vault couldn't finish, until none of it is left on chain. */
    private suspend fun settleReturns() {
        val owner = account ?: return
        val root = warm() ?: return
        var home: String? = null
        suspend fun send(all: List<Back>) {
            for (item in all) {
                // an action began meanwhile: what it just paid in isn't left over
                if (host.isActing) return
                val coins = item.coins.filter { !host.isSpentHere(coinName(it)) }
                if ((coins.size != item.coins.size && item.isWhole) || isEmpty(coins)) continue
                if (home == null) home = host.homeForReturns(WalletManager.QUANTUM_INDEX_BASE)
                val to = home
                if (owner != account || to == null) continue
                val transaction = runCatching { item.make(coins, to) }.getOrNull() ?: continue
                try {
                    host.send(transaction, owner, leaves = false, quiet = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "coin not given back: ${e.message}")
                }
                if (owner != account) return
            }
        }
        for (raw in saved.owedVaults) {
            val id = InheritanceID(raw)
            // half of what tells the one it's left to can't be taken back alone (a backup that stopped there): what was to pay
            // for the other half is still on the temporary address
            val backup = quietly { readBackup(id) }
            val halves = backup?.let { runCatching { beaconPayments(it) }.getOrNull() }
            val fund = InheritanceData.fund(root, id.place)
            if (halves != null && halves.size == 1 && fund != null) {
                val coins = quietly { plain(listOf(fund.address.lowercase()))[fund.address.lowercase()] }
                val transaction = if (coins == null || owner != account) null
                else runCatching { halves[0].transaction(fund, coins.filter { !host.isSpentHere(coinName(it)) }) }.getOrNull()
                if (transaction != null) {
                    runCatching { host.send(transaction, owner, leaves = false, quiet = true) }.onFailure { if (it is CancellationException) throw it }
                    if (owner != account) return
                    continue
                }
            }
            val all = quietly { onChain(id) } ?: continue
            if (owner != account) continue
            if (all.isEmpty()) {
                change { copy(owedVaults = owedVaults.filter { it != raw }, trusted = trusted - "$raw") }
                synchronized(lock) { contracts.remove(id) }
                save()
            } else {
                send(all)
                // two vaults' coins never on one address
                val used = home
                if (saved.owedVaults.size > 1 && owner == account && used != null) {
                    host.usedTakeOutAddress(used)
                    home = null
                }
            }
            if (owner != account) return
        }
        fun isDone(setup: Int) = (saved.owedVaults + saved.unfinished.keys.mapNotNull { it.toLongOrNull() }).none { InheritanceID(it).generation == setup }
        for (number in saved.owedFunds) {
            if ((saved.owedVaults + saved.unfinished.keys.mapNotNull { it.toLongOrNull() }).any { InheritanceID(it).place == number }) continue
            val all = quietly { fundOnChain(number) } ?: continue
            if (owner != account) continue
            if (all.isEmpty()) {
                val fund = InheritanceData.fund(root, number)
                if (fund != null && host.isFundingComing(fund.address)) continue
                if (owner != account) return
                change { copy(owedFunds = owedFunds.filter { it != number }) }
                save()
            } else {
                send(all)
            }
            if (owner != account) return
        }
        for (setup in saved.owedSetups) {
            if (!isDone(setup)) continue
            // another phone finished one with the same words and Reset Address: the coins that say it are its backup too, and this
            // setup is one with a vault in it (iOS 734f65fe, audit 2026-12-31). No answer: nothing is taken back, and it's asked again
            val reset = saved.tried["$setup"]
            if (reset != null) {
                val hasOther = quietly { hasAnotherVault(setup) }
                if (owner != account) return
                if (hasOther == null) continue
                if (hasOther) {
                    change {
                        copy(
                            owedSetups = owedSetups.filter { it != setup }, setups = setups + ("$setup" to reset), tried = tried - "$setup",
                            generation = maxOf(generation, setup),
                        )
                    }
                    save()
                    Log.i(TAG, "setup $setup has a vault made on another phone, kept")
                    quietly { restore() }
                    if (owner != account) return
                    continue
                }
            }
            val all = quietly { setupOnChain(setup) } ?: continue
            if (owner != account) continue
            if (all.isEmpty()) {
                change { copy(owedSetups = owedSetups.filter { it != setup }, tried = tried - "$setup") }
                save()
            } else {
                send(all)
            }
            if (owner != account) return
        }
    }

    /** Whether a setup holds a vault this phone didn't make: a marker at one of its places, with that vault's own coins there,
     *  scrambled with these words (anyone it's left to can send a marker). */
    private suspend fun hasAnotherVault(setup: Int): Boolean {
        val root = warm() ?: return false
        val reset = (saved.setups["$setup"] ?: saved.tried["$setup"])?.let { runCatching { KachatNames.unhex(it) }.getOrNull() } ?: return false
        val slotOf = withContext(Dispatchers.Default) {
            val out = HashMap<String, Int>()
            for (slot in 0 until InheritanceID.SLOTS) {
                val seal = InheritanceSeal.of(root, setup * InheritanceID.SLOTS + slot, reset) ?: continue
                InheritanceMarker.address(seal.bytes)?.lowercase()?.let { out[it] = slot }
            }
            out
        }
        val own = (saved.owedVaults + (saved.unfinished.keys + saved.goneAt.keys).mapNotNull { it.toLongOrNull() }).toSet()
        val named = plain(slotOf.keys.toList()).flatMap { (address, coins) ->
            slotOf[address]?.let { InheritanceMarker.ids(coins, setup, it, most = 16) }.orEmpty()
        }.filter { it.raw !in own }
        for (id in named) {
            // all of it: one nobody can finish or read would bring a setup the owner reset back, every time
            if (said(readData(root, InheritanceData.Item.Trusted(id)), root, InheritanceData.Item.Trusted(id)) != null) return true
        }
        return false
    }

    private class Part(val id: InheritanceID?, val name: String, val fund: Int, val sends: List<InheritancePayment>)

    /** Everything of the backup that isn't on chain: the Reset Address's part, then each vault's. Without what was only just sent. */
    private suspend fun missingParts(): List<Part> {
        val root = warm() ?: throw signedOut()
        if (!hasSetup) throw signedOut()
        val now = System.currentTimeMillis()
        fun isRecent(name: String) = now - (sentAt(name) ?: 0L) < 600_000L
        val mine = vaults
        val parts = ArrayList<Part>()
        // an older setup's too, while a vault of it is on the list
        for (setup in (mine.map { it.generation } + generation).toSortedSet()) {
            val reset = resetScript(setup) ?: continue
            if (isRecent("reset$setup") || mine.any { it.generation == setup && isRecent("${it.raw}") }) continue
            parts.add(Part(null, "reset$setup", InheritanceData.RESET_FUNDS + setup, missing(readData(root, InheritanceData.Item.Reset(setup)), reset, root, InheritanceData.Item.Reset(setup))))
        }
        for (id in mine) {
            if (isRecent("${id.raw}")) continue
            parts.add(Part(id, "${id.raw}", id.place, payments(readBackup(id), root)))
        }
        return parts.filter { it.sends.isNotEmpty() }
    }

    /** Whether the account's words would bring everything back: looked at every hour, said once it's been missing a while. */
    private suspend fun checkBackup() {
        val owner = account ?: return
        if (!hasSetup || System.currentTimeMillis() - backupCheckedAt <= 3_600_000L) return
        val missing = quietly { missingParts() } ?: return
        if (owner != account) return
        val first = missing.firstOrNull()
        if (first != null) {
            val since = missingSince ?: System.currentTimeMillis()
            missingSince = since
            // the next part's, with what its transactions and the one that pays for them can take
            _missingSompi.value = first.sends.fold(25_000_000L) { a, b -> ContractSpend.plus(ContractSpend.plus(a, b.sompi), 1_000_000L) }
            _needsBackup.value = System.currentTimeMillis() - since > 60_000L
        } else {
            missingSince = null
            _needsBackup.value = false
            backupCheckedAt = System.currentTimeMillis()
        }
    }

    /** What's missing of the backup, sent again: one part at a time, each with a payment and an address of its own. */
    suspend fun planRepair(payerIndex: Int): InheritancePlan = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: throw signedOut()
        val root = warm() ?: throw signedOut()
        val part = missingParts().firstOrNull()
        if (owner != account) throw signedOut()
        val name = part?.id?.let { covenantText(R.string.inh56_vault_backup_of, "", InheritanceText.title(it)) } ?: covenantText(R.string.inh56_vault_backup, "Vault Backup")
        val plan = InheritancePlan(covenantText(R.string.inh56_back_up_again, "Back Up Again"), "", InheritancePlan.Party(name, null, "lock.shield.fill"))
        plan.groups = listOf(covenantText(R.string.inh56_payment_for_backup, ""), covenantText(R.string.inh56_backup_coins, ""))
        plan.isChained = true
        plan.leavesYou = true
        if (part != null) {
            val fund = InheritanceData.fund(root, part.fund) ?: throw signedOut()
            host.pay(part.sends, fund, plan, payerIndex, owner)
        }
        plan.onEnd = { allSent ->
            if (allSent && account == owner) {
                if (part != null) {
                    noteSent(part.name)
                    save()
                }
                _needsBackup.value = false
                // and whatever else is missing
                backupCheckedAt = 0L
            }
            null
        }
        plan
    }

    // Restoring: the account's words and the UTXO set alone

    /** Scan for Past Vaults (owner, 2026-12-16): this account's, and any left to it, now. Throws when no node answered. */
    suspend fun scanForPast(): InheritanceScanResult = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: throw signedOut()
        restore()
        val found = vaults.isNotEmpty() || hasSetup
        if (owner != account) throw signedOut()
        _hasLooked.value = true
        refreshLeft(look = true)
        if (owner != account) throw signedOut()
        tellReady()
        val isFundYoung = checkFunds(all = true)
        val isSetupYoung = noteBrokenSetups()
        if (owner != account) throw signedOut()
        val isOwed = saved.owedFunds.isNotEmpty() || saved.owedSetups.isNotEmpty() || saved.owedVaults.isNotEmpty()
        if (found || isOwed) scope.launch { run() }
        when {
            found || left.isNotEmpty() -> InheritanceScanResult.FOUND
            isOwed || saved.unfinished.isNotEmpty() -> InheritanceScanResult.RETURNING
            isFundYoung || isSetupYoung -> InheritanceScanResult.RECENT_DAY
            else -> InheritanceScanResult.NOTHING
        }
    }

    /**
     * What's left of a first vault that was never finished (K removed halfway): Reset Address coins that don't read as a
     * whole, a day old or more, with no vault known under them. They come back (audit 2026-12-16 R7). True when there's
     * one too new to take back.
     */
    private suspend fun noteBrokenSetups(): Boolean {
        val owner = account ?: return false
        val root = warm() ?: return false
        var isYoung = false
        val setupOf = withContext(Dispatchers.Default) {
            val out = HashMap<String, Int>()
            for (setup in 0 until InheritanceData.GENERATIONS) for (place in InheritanceData.places(root, InheritanceData.Item.Reset(setup))) out.putIfAbsent(place.address.lowercase(), setup)
            out
        }
        val held = quietly { plain(setupOf.keys.toList()) } ?: return false
        if (held.isEmpty()) return false
        val score = network.virtualDaaScore() ?: return false
        if (score <= 864_000L) return false
        for (setup in held.keys.mapNotNull { setupOf[it] }.toSortedSet()) {
            // again by itself: one answer of one node, for the whole of it
            val data = quietly { readData(root, InheritanceData.Item.Reset(setup)) } ?: return isYoung
            if (owner != account) return isYoung
            val coins = data.flatMap { it.coins }.filter { InheritanceData.isInRange(it.utxoEntry.amount) }
            // most of it there: a vault whose backup lost a piece, never one that wasn't finished. Left alone
            if (data.count { it.coins.isNotEmpty() } * 2 > data.size) continue
            if (coins.isEmpty() || said(data, root, InheritanceData.Item.Reset(setup)) != null) continue
            val hasVault = (saved.vaults + saved.owedVaults + saved.unfinished.keys.mapNotNull { it.toLongOrNull() }).any { InheritanceID(it).generation == setup }
            if (hasVault || saved.setups["$setup"] != null || saved.tried["$setup"] != null || setup in saved.owedSetups) continue
            if (!coins.all { it.utxoEntry.blockDaaScore < score - 864_000L }) {
                isYoung = true
                continue
            }
            change { copy(owedSetups = owedSetups + setup) }
            save()
        }
        return isYoung
    }

    /**
     * Every setup whose Reset Address is all there, each of its vaults by the coins at its place, that vault's Trusted
     * Address, and where its Kaspa is. What isn't on this phone is put on the list, beside what is: vaults made on another
     * phone with the same words too (audit 2026-12-16 I2). True when there was any.
     */
    suspend fun restore(): Boolean = withContext(Dispatchers.Main.immediate) {
        load()
        val owner = account ?: throw signedOut()
        val root = warm() ?: throw signedOut()
        val mine = saved.setups
        val setupOf = withContext(Dispatchers.Default) {
            val out = HashMap<String, Int>()
            // one being made or given back here isn't one to find
            for (setup in 0 until InheritanceData.GENERATIONS) {
                if (mine["$setup"] != null || saved.tried["$setup"] != null || setup in saved.owedSetups) continue
                InheritanceData.place(InheritanceData.key(root, InheritanceData.Item.Reset(setup), 0))?.let { out[it.address.lowercase()] = setup }
            }
            out
        }
        val there = plain(setupOf.keys.toList()).keys.mapNotNull { setupOf[it] }.sorted()
        if (there.isNotEmpty()) Log.i(TAG, "restore: setups with coins ${there.joinToString(",")}")
        val resets = HashMap<Int, ByteArray>()
        for ((setup, reset) in mine) {
            val number = setup.toIntOrNull() ?: continue
            runCatching { KachatNames.unhex(reset) }.getOrNull()?.let { resets[number] = it }
        }
        for (setup in there) {
            val data = readData(root, InheritanceData.Item.Reset(setup))
            val reset = said(data, root, InheritanceData.Item.Reset(setup))
            if (reset == null) {
                Log.i(TAG, "restore: setup $setup has ${data.count { it.coins.isNotEmpty() }} of ${InheritanceData.COINS} coins, unread")
                continue
            }
            resets[setup] = reset
        }
        fun isKnown(id: InheritanceID): Boolean {
            val name = "${id.raw}"
            val at = saved.goneAt[name]
            if (at != null && System.currentTimeMillis() / 1000.0 - at < 86_400) return true
            return id.raw in saved.vaults || id.raw in saved.owedVaults || saved.unfinished[name] != null
        }
        val trusted = HashMap<InheritanceID, ByteArray>()
        for ((setup, reset) in resets) {
            val places = withContext(Dispatchers.Default) {
                val out = HashMap<String, Int>()
                for (slot in 0 until InheritanceID.SLOTS) {
                    val seal = InheritanceSeal.of(root, setup * InheritanceID.SLOTS + slot, reset) ?: continue
                    InheritanceMarker.address(seal.bytes)?.lowercase()?.let { out[it] = slot }
                }
                out
            }
            // anyone it's left to can send a coin there too: only one whose Trusted Address is there, scrambled with these
            // words. All of them: two phones may have made one each in the same place
            val named = plain(places.keys.toList()).flatMap { (address, coins) ->
                places[address]?.let { InheritanceMarker.ids(coins, setup, it, most = 16) }.orEmpty()
            }.filter { !isKnown(it) }
            if (owner != account) return@withContext false
            val asked = named.map { it to withContext(Dispatchers.Default) { InheritanceData.places(root, InheritanceData.Item.Trusted(it)) } }
            val held = plain(asked.flatMap { (_, places) -> places.map { it.address.lowercase() } })
            for ((id, places) in asked) {
                val data = places.map { DataCoin(it, held[it.address.lowercase()].orEmpty()) }
                val script = said(data, root, InheritanceData.Item.Trusted(id))
                if (script == null) {
                    Log.i(TAG, "restore: place ${id.place} has ${data.count { it.coins.isNotEmpty() }} of ${InheritanceData.COINS} coins, unread")
                    continue
                }
                trusted[id] = script
            }
            if (owner != account) return@withContext false
        }
        // as it is now: another look, or a vault made, may have come first
        val found = trusted.filter { !isKnown(it.key) }
        // one before the setup in use, with nothing in it, is one that was reset
        val fresh = resets.filter { (setup, _) ->
            saved.setups["$setup"] == null && saved.tried["$setup"] == null && setup !in saved.owedSetups &&
                (setup >= saved.generation || found.keys.any { it.generation == setup })
        }
        if (fresh.isEmpty() && found.isEmpty()) return@withContext false
        Log.i(TAG, "restore: ${found.size} vaults")
        change {
            var next = copy(setups = setups + fresh.map { "${it.key}" to KachatNames.hex(it.value) }, generation = maxOf(fresh.keys.maxOrNull() ?: 0, generation))
            for ((id, script) in found) {
                next = next.copy(
                    trusted = next.trusted + ("${id.raw}" to KachatNames.hex(script)), vaults = next.vaults + id.raw,
                    used = if (id.place in next.used) next.used else next.used + id.place,
                )
            }
            next
        }
        save()
        if (found.isNotEmpty()) refresh(all = true)
        true
    }

    // Reminders

    /**
     * A month, a week and a day before a vault ends, and the day it does; for one left to someone here, the day it ends.
     * The nearest few. They stay through Log Out: forgetting to check in is what this is about.
     */
    suspend fun remind() {
        val account = account ?: return
        // not known yet: an empty list says nothing
        if (saved.vaults.isEmpty() && saved.left.isEmpty() && !_hasLooked.value) return
        class Reminder(val id: String, val at: Long, val title: String, val body: String)
        val all = ArrayList<Reminder>()
        val others = ArrayList<Reminder>()
        // not read yet, or no node answered: theirs stay as they are (audit 2026-12-16 I11)
        val unread = ArrayList<String>()
        // as read for [account]: [vaults] looks again at who is signed in
        for (id in saved.vaults.map { InheritanceID(it) }.filter { it.isValid }.sorted()) {
            val now = _held.value[id]
            if (now == null) {
                unread.add("${id.raw}-")
                continue
            }
            val main = endDay(id) ?: continue
            if (id.clock.isOver(main)) continue
            val sompi = now[main] ?: continue
            fun add(day: Int, sompi: Long, name: String) {
                val amount = InheritanceText.amount(sompi)
                // three months before too with a limit of six or more (owner, 2026-12-30)
                for (before in listOf(90, 30, 7, 1)) {
                    if (before >= id.limitDays || (before >= 90 && id.limitDays < 180)) continue
                    all.add(
                        Reminder(
                            "${id.raw}-$name$before", id.clock.date(day - before), covenantText(R.string.inh56_check_in_reminder, "Check In to Your Inheritance Vault"),
                            covenantText(R.string.inh56_check_in_reminder_body, "", amount, InheritanceText.day(day, id.clock)),
                        ),
                    )
                }
                all.add(
                    Reminder(
                        "${id.raw}-${name}0", id.clock.date(day), covenantText(R.string.inh56_vault_has_ended, "Your Inheritance Vault Has Ended"),
                        covenantText(R.string.inh56_vault_has_ended_body, "", amount),
                    ),
                )
            }
            add(main, sompi, "")
            // a smaller part that ends first has its own, unless it's next to nothing (audit 2026-12-16 R2)
            now.filter { it.key < main && !id.clock.isOver(it.key) && it.value > 100_000_000L }.minByOrNull { it.key }?.let { add(it.key, it.value, "sooner-") }
        }
        for (left in saved.left) {
            val name = "claim-" + left.id.takeLast(24)
            if (_leftHeld.value[left.id] == null) {
                unread.add(name)
                continue
            }
            val day = standing(left)?.day ?: continue
            others.add(
                Reminder(
                    name, left.vault.clock.claimable(day) + if (left.vault.clock == InheritanceClock.DAYS) 3_600_000L else 10_000L,
                    covenantText(R.string.inh56_may_be_ready, "An Inheritance May Be Ready"), covenantText(R.string.inh56_may_be_ready_body, ""),
                ),
            )
        }
        val isOn = settings.notificationsEnabled.first()
        val soon = System.currentTimeMillis() + 60_000L
        // theirs never push out the owner's own: anyone can leave somebody vaults (audit 2026-12-17 I3)
        fun nearest(some: List<Reminder>, most: Int) = some.filter { it.at > soon }.sortedBy { it.at }.take(most)
        val next = if (isOn) nearest(all, 12) + nearest(others, 4) else emptyList()
        // another account since: theirs to stay as they are
        if (this.account != account) return
        val name = accountName()
        val signature = (listOf(name.orEmpty()) + next.map { "${it.id}@${it.at / 1000}${it.body}" } + (if (isOn) unread else emptyList())).joinToString("|")
        if (signature == remindedFor) return
        remindedFor = signature
        val prefix = reminderPrefix(account)
        val kept = if (isOn) unread.map { prefix + it } else emptyList()
        InheritanceReminders.replace(context, prefix, kept, next.map { InheritanceReminders.Reminder(prefix + it.id, it.at, it.title, it.body, name) })
    }

    // Helpers

    private suspend inline fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun signedOut() = InheritanceException(InheritanceException.Failure.SIGNED_OUT)
    private fun failure(failure: InheritanceException.Failure) = InheritanceException(failure)

    private fun fee(transaction: RawTransaction, coins: List<UtxoEntry>): Long {
        val spent = spentCoins(transaction).toSet()
        val total = ContractSpend.total(coins.filter { coinName(it) in spent })
        val paid = transaction.outputs.fold(0L) { a, b -> ContractSpend.plus(a, b.amount) }
        return if (total > paid) total - paid else 0L
    }

    /** Coins on one of the account's own KIP-22 addresses back to [home], all of them less the fee (iOS `returnTransaction`). */
    private fun returnTransaction(coins: List<UtxoEntry>, place: InheritancePlace, home: String): RawTransaction {
        val to = ContractSpend.script(home)
        val total = ContractSpend.total(coins)
        val locking = KachatNames.Codec.p2shScript(place.redeem)
        return ContractSpend.build(
            pieces = coins.map { ContractSpend.Piece(it, place.redeem, locking) }, arguments = ByteArray(0), tag = ByteArray(0), sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = place.key,
        ) { fee -> if (fee < total) listOf(ContractOutput(total - fee, to)) else null }
    }

    /** Each of the backup's payments still to go, in the order they have to (iOS `payments`, `missing`, `beaconPayments`). */
    private fun payments(backup: Backup, root: ByteArray): List<InheritancePayment> = Companion.payments(
        backup.id, backup.trusted, backup.seal, backup.markerAddress, backup.marker, backup.data.map { it.coins }, backup.beacon, root,
    )

    private fun missing(data: List<DataCoin>, script: ByteArray, root: ByteArray, item: InheritanceData.Item): List<InheritancePayment> =
        Companion.missing(data.map { it.place.address to it.coins }, script, root, item)

    private fun beaconPayments(backup: Backup): List<InheritancePayment> = Companion.beaconPayments(backup.trusted, backup.seal, backup.beacon)

    companion object {
        private const val TAG = "Inheritance"
        private const val PREFS = "kachat_covenants"

        /** Profile's bell row target that opens Covenants (iOS `Covenants.bellTarget`). */
        const val BELL_TARGET = "route:covenants"

        /** Testnet only until the owner says mainnet (iOS `isComingSoon`, Timed Vaults' `AppSettings.activeNetwork == .mainnet`). */
        val isComingSoon: Boolean get() = !KaspaNetwork.isTestnet

        private const val LEAST_TO_TELL = 100_000_000L
        private const val LEFT_EACH = 40

        fun key(wallet: String) = "inheritance_v4_${wallet.lowercase()}"

        /** Anything saved for an account that isn't signed in (Delete Account's warning, audit 2026-12-16 MON-2). */
        fun hasSavedVaults(context: Context, walletAddress: String): Boolean {
            val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key(walletAddress), null) ?: return false
            return runCatching {
                com.google.gson.JsonParser.parseString(text).asJsonObject.getAsJsonArray("vaults")?.size()?.let { it > 0 } ?: false
            }.getOrDefault(false)
        }

        /** Delete Account. Its reminders go too. */
        fun removeAllData(context: Context, walletAddress: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(key(walletAddress)).remove(key(walletAddress) + "_unreadable").apply()
            CoroutineScope(Dispatchers.IO).launch { InheritanceReminders.replace(context, reminderPrefix(walletAddress), emptyList(), emptyList()) }
        }

        const val REMINDER_PREFIX = "inheritance-"
        fun reminderPrefix(wallet: String): String =
            REMINDER_PREFIX + InheritanceScripts.sha256(wallet.lowercase().toByteArray()).copyOf(4).joinToString("") { "%02x".format(it) } + "-"

        /** Where an empty one starts. Where one that goes in today ends: another phone's deposit or check-in lands there (2026-12-17). */
        internal fun newest(id: InheritanceID): List<Int> {
            if (id.clock != InheritanceClock.DAYS) return emptyList()
            val day = id.clock.now() + InheritanceID.firstDays(id.months)
            return listOf(day - 1, day, day + 1)
        }

        /** What's on each day, specks left out: they're nobody's vault (audit 2026-12-16 I10). */
        internal fun sums(coins: Map<Int, List<UtxoEntry>>): Map<Int, Long> =
            coins.mapValues { ContractSpend.total(it.value) }.filter { it.value > Inheritance.SPECK_SOMPI }

        internal fun total(held: Map<Int, Long>): Long = held.values.fold(0L) { a, b -> ContractSpend.plus(a, b) }

        /**
         * The day what goes in now ends, beside what it holds (by day). A test one always takes Kaspa that a check-in can still
         * put off; nor one that holds next to nothing (audit 2026-12-17 I4); nor a day with less than half the limit left.
         */
        fun depositDay(held: Map<Int, Long>, today: Int, whole: Int, isTest: Boolean): Int {
            val sum = total(held)
            val day = if (isTest || sum < LEAST_TO_TELL) null else held.filter { it.value >= LEAST_TO_TELL / 2 }.keys.maxOrNull()
            return day?.takeIf { (it - today) * 2 >= whole } ?: (today + whole)
        }

        /** The most making one can cost, the first with the Reset Address's part too: what its payer must hold. */
        fun mostSompi(first: Boolean): Long {
            val part = (1L shl 24) - 1
            val address = InheritanceData.COINS * (InheritanceData.BASE + part + InheritancePayment.USUAL_FEE_SOMPI)
            val beacon = InheritanceBeacon.PARTS * (InheritanceBeacon.BASE + part) + 1_000_000L
            val most = address * (if (first) 2 else 1) + beacon + InheritanceMarker.BASE + part + 2_000_000L + 5_000_000L
            return (most + 9_999_999L) / 10_000_000L * 10_000_000L
        }

        private fun isEmpty(coins: List<UtxoEntry>): Boolean = ContractSpend.total(coins) <= 3_000_000L

        /** More than half of its places hold a coin that could be its own. */
        private fun isMostlyThere(data: List<DataCoin>): Boolean = data.count { place -> place.coins.any { InheritanceData.isInRange(it.utxoEntry.amount) } } * 2 > data.size

        internal fun missing(data: List<Pair<String, List<UtxoEntry>>>, script: ByteArray, root: ByteArray, item: InheritanceData.Item): List<InheritancePayment> {
            val expected = InheritanceData.encode(script, root, item) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            return data.zip(expected).filter { (place, amount) -> place.second.none { it.utxoEntry.amount == amount } }.map { (place, amount) -> InheritancePayment(place.first, amount) }
        }

        /** What tells the one it's left to: whichever of its two transactions isn't there. */
        internal fun beaconPayments(trusted: ByteArray, seal: InheritanceSeal, beacon: List<UtxoEntry>): List<InheritancePayment> {
            val address = InheritanceBeacon.address(trusted) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val amounts = InheritanceBeacon.amounts(seal.bytes)
            return InheritanceBeacon.missing(beacon, seal.bytes).map { half ->
                InheritancePayment(amounts.subList(half * InheritanceBeacon.EACH, (half + 1) * InheritanceBeacon.EACH).map { address to it })
            }
        }

        /**
         * Everything of a vault's backup that isn't on chain, in the order it has to go: the words find the coin that says
         * which vault it is, from that the Trusted Address, and from that the rest. So whatever it stops at can be taken back.
         */
        internal fun payments(
            id: InheritanceID, trusted: ByteArray, seal: InheritanceSeal, markerAddress: String, marker: List<UtxoEntry>,
            data: List<List<UtxoEntry>>, beacon: List<UtxoEntry>, root: ByteArray,
        ): List<InheritancePayment> {
            val places = InheritanceData.places(root, InheritanceData.Item.Trusted(id))
            return (if (marker.isEmpty()) listOf(InheritancePayment(markerAddress, InheritanceMarker.amount(id))) else emptyList()) +
                missing(places.map { it.address }.zip(data), trusted, root, InheritanceData.Item.Trusted(id)) + beaconPayments(trusted, seal, beacon)
        }

        /** An address of one of this account's vaults, of either kind: no Reset Address (owner, 2026-12-16). */
        fun isVault(manager: InheritanceManager, script: ByteArray): Boolean {
            val address = InheritanceScripts.address(script) ?: return false
            return manager.host.isOwnPlace(address, script) || manager.isVaultAddress(address)
        }

        /** One spend's inheritance move, from its signature script (for histories). */
        private fun batches(coins: List<Inheritance.Coin>): List<List<Inheritance.Coin>> =
            coins.chunked(Inheritance.MAX_COINS)
                // specks anyone can send there don't stop the rest
                .filter { batch -> ContractSpend.total(batch.map { it.utxo }) > Inheritance.SPECK_SOMPI }

        /** One line for each end date it has Kaspa on, the soonest first: every date is another address of the same vault. */
        private fun parties(contract: Inheritance, id: InheritanceID?, coins: List<Inheritance.Coin>, detail: String? = null): List<InheritancePlan.Party> =
            coins.map { it.day }.toSortedSet().map { day -> InheritancePlan.Party(partyName(contract, id, day), contract.address(day), "hourglass", detail) }

        /** "1 Year · Ends Dec 18, 2027". */
        private fun partyName(contract: Inheritance, id: InheritanceID?, day: Int): String =
            (id?.let { InheritanceText.title(it) } ?: covenantText(R.string.inh56_inheritance_vaults, "Inheritance Vaults")) + " · " +
                (if (contract.clock.isOver(day)) covenantText(R.string.inh56_ended_on, "", InheritanceText.day(day, contract.clock))
                else covenantText(R.string.inh56_ends_on, "", InheritanceText.day(day, contract.clock)))
    }

    /** An address of one of this account's vaults, of either kind (iOS `InheritanceManager.isVault`). */
    fun isVault(script: ByteArray): Boolean = isVault(this, script)

    /** Who an address is, as this account knows them (iOS `InheritanceText.who`): its own label, or a contact's name. */
    suspend fun who(address: String): String? = withContext(Dispatchers.Default) {
        runCatching { walletManager.ownAddressLabel(address) }.getOrNull()
            ?: runCatching { chatRepository.get().getContact(address, walletAddress = account)?.displayName }.getOrNull()
    }
}

/** For screens and senders with no injection of their own (the send flows' checks). */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface InheritanceEntryPoint {
    fun inheritanceManager(): InheritanceManager
}

/** The app's [InheritanceManager] (iOS `InheritanceManager.shared`). */
fun inheritanceManager(context: Context): InheritanceManager =
    dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, InheritanceEntryPoint::class.java).inheritanceManager()

/** A limit and a date, in the app's language (iOS `InheritanceText`). */
object InheritanceText {
    private val isEnglish: Boolean get() = com.kachat.app.util.AppText.locale.language == "en"

    fun amount(sompi: Long): String = "${com.kachat.app.util.KaspaUnit.plain(sompi)} ${com.kachat.app.util.KaspaUnit.symbol}"

    private fun measures(vararg parts: Pair<android.icu.util.MeasureUnit, Long>, width: android.icu.text.MeasureFormat.FormatWidth): String {
        val some = parts.filter { it.second > 0 }.ifEmpty { listOf(parts.last()) }
        return android.icu.text.MeasureFormat.getInstance(com.kachat.app.util.AppText.locale, width)
            .formatMeasures(*some.map { android.icu.util.Measure(it.second, it.first) }.toTypedArray())
    }

    private fun capitalized(text: String) = if (isEnglish) text.split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } } else text

    /** "1 Year, 6 Months". */
    fun length(months: Int): String = runCatching {
        when (months) {
            InheritanceID.TEST_DAY -> capitalized(measures(android.icu.util.MeasureUnit.DAY to 1L, width = android.icu.text.MeasureFormat.FormatWidth.WIDE))
            InheritanceID.TEST_MINUTES -> capitalized(measures(android.icu.util.MeasureUnit.MINUTE to 5L, width = android.icu.text.MeasureFormat.FormatWidth.WIDE))
            else -> capitalized(measures(android.icu.util.MeasureUnit.YEAR to (months / 12).toLong(), android.icu.util.MeasureUnit.MONTH to (months % 12).toLong(), width = android.icu.text.MeasureFormat.FormatWidth.WIDE))
        }
    }.getOrDefault("$months")

    fun title(id: InheritanceID): String = length(id.months)

    private fun formatted(ms: Long, skeleton: String): String = runCatching {
        val locale = com.kachat.app.util.AppText.locale
        val is24 = runCatching { android.text.format.DateFormat.is24HourFormat(com.kachat.app.util.AppText.context()) }.getOrDefault(false)
        // the date and the time joined as iOS joins them ("Dec 19, 2027 at 7:00 PM")
        com.kachat.app.util.IosDateText.format(ms, skeleton, withTime = true, locale = locale, is24 = is24)
    }.getOrDefault(java.util.Date(ms).toString())

    /**
     * The moment a day begins for the contract, which is when it ends (00:00 UTC), by this phone's clock: the evening before
     * in America (audit 2026-12-16 I5).
     */
    fun day(day: Int, clock: InheritanceClock): String = if (clock != InheritanceClock.DAYS) moment(clock.date(day)) else formatted(clock.date(day), "yMMMd")

    fun moment(ms: Long): String = formatted(ms, "MMMd")

    /** Why there's nothing to check in: it has its whole limit, until the day changes. */
    fun nextCheckIn(clock: InheritanceClock): String = covenantText(R.string.inh56_full_limit, "", moment(clock.claimable(clock.now() + 1)))

    /** "1 year, 5 months"; null once it's over. */
    fun left(day: Int, clock: InheritanceClock, now: Long = System.currentTimeMillis()): String? = span(now, clock.date(day), clock)

    /** How long until the network has it over; null once it does. */
    fun wait(day: Int, clock: InheritanceClock, now: Long = System.currentTimeMillis()): String? =
        if (clock.isOver(day)) null else span(now, clock.claimable(day), InheritanceClock.MINUTES)

    private fun span(now: Long, date: Long, clock: InheritanceClock): String? {
        if (date <= now) return null
        val gap = date - now
        val wide = android.icu.text.MeasureFormat.FormatWidth.WIDE
        return runCatching {
            val start = java.util.Calendar.getInstance().apply { timeInMillis = now }
            val end = java.util.Calendar.getInstance().apply { timeInMillis = date }
            when {
                gap > 60 * 86_400_000L -> {
                    var months = (end.get(java.util.Calendar.YEAR) - start.get(java.util.Calendar.YEAR)) * 12 + end.get(java.util.Calendar.MONTH) - start.get(java.util.Calendar.MONTH)
                    if ((start.clone() as java.util.Calendar).apply { add(java.util.Calendar.MONTH, months) }.after(end)) months -= 1
                    measures(android.icu.util.MeasureUnit.YEAR to (months / 12).toLong(), android.icu.util.MeasureUnit.MONTH to (months % 12).toLong(), width = wide)
                }
                gap > 86_400_000L -> {
                    var months = (end.get(java.util.Calendar.YEAR) - start.get(java.util.Calendar.YEAR)) * 12 + end.get(java.util.Calendar.MONTH) - start.get(java.util.Calendar.MONTH)
                    if ((start.clone() as java.util.Calendar).apply { add(java.util.Calendar.MONTH, months) }.after(end)) months -= 1
                    val after = (start.clone() as java.util.Calendar).apply { add(java.util.Calendar.MONTH, months) }
                    val days = (date - after.timeInMillis) / 86_400_000L
                    measures(android.icu.util.MeasureUnit.MONTH to months.toLong(), android.icu.util.MeasureUnit.DAY to days, width = wide)
                }
                clock == InheritanceClock.DAYS -> measures(android.icu.util.MeasureUnit.HOUR to gap / 3_600_000L, width = wide)
                gap > 3_600_000L -> measures(android.icu.util.MeasureUnit.HOUR to gap / 3_600_000L, android.icu.util.MeasureUnit.MINUTE to gap % 3_600_000L / 60_000L, width = wide)
                else -> measures(android.icu.util.MeasureUnit.MINUTE to gap / 60_000L, android.icu.util.MeasureUnit.SECOND to gap % 60_000L / 1000L, width = wide)
            }
        }.getOrNull()
    }
}
