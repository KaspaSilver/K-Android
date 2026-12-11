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
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.OutpointReservations
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.SendFeeChangedException
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.covenants.WaitingPeriodDecisions.Fate
import com.kachat.app.services.covenants.WaitingPeriodDecisions.Step
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This account's waiting periods (Kaspa Hub > Covenants): what each holds, and the sends on hold. Each is a chain of
 * addresses, one for every spend, and its Kaspa moves along it ([WaitingPeriod]). Everything comes back from the words:
 * the addresses are worked out from them, and a send's own transaction says who it's for (iOS bbb15042
 * `WaitingPeriodManager`).
 *
 * The flows follow the signed-in account by themselves. Plain functions are quick enough for a click; the suspend ones
 * can be called from any dispatcher. [start] and [cancel] run to their end whatever happens to the screen that asked.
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
) {
    enum class Failure { SIGNED_OUT, GONE }

    /** Where Kaspa can be put under a rule now ([depositAddress]). */
    sealed class Deposit {
        data class Address(val address: String) : Deposit()
        object SignedOut : Deposit()

        /** How far along the rule is couldn't be found out: no address is better than one whose key has been shown. */
        object Unreachable : Deposit()
    }

    /** The transaction a send would be, and what it pays the network. */
    data class Quote(val amount: Long, val fee: Long)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()

    /** One spend is picked, built and written down at a time, so no two pick the same coins. */
    private val spending = Mutex()

    private val _waits = MutableStateFlow<List<Int>>(emptyList())

    /** The waits set up here, or found with Kaspa under them, in seconds. */
    val waits: StateFlow<List<Int>> = _waits.asStateFlow()

    private val _balances = MutableStateFlow<Map<Int, Long>>(emptyMap())

    /** What each holds, on hold left out; none until read. */
    val balances: StateFlow<Map<Int, Long>> = _balances.asStateFlow()

    private val _holds = MutableStateFlow<List<WaitingPeriodHold>>(emptyList())

    /** Every send, waiting or over: [waiting] and [past] sort them. */
    val holds: StateFlow<List<WaitingPeriodHold>> = _holds.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())

    /** Being cancelled or pushed through, by their [WaitingPeriodHold.txId]. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    /** Everything under a rule, on hold or not. */
    val totalSompi: StateFlow<Long> = combine(_balances, _holds) { balances, holds -> total(balances, holds) }
        .stateIn(scope, SharingStarted.Eagerly, 0L)

    private val _titles = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Who each send is for, by its address, as K names them now; [title] shows one. */
    val titles: StateFlow<Map<String, String>> = _titles.asStateFlow()

    private val prefs by lazy { CovenantStore.prefs(context) }
    private val reminders = WaitingPeriodReminders(context)

    private var account: String? = null
    private var isLoaded = false

    /** The signed-in account's data was just deleted: nothing of it is written back while it leaves. */
    private var isDeleted = false

    /** Worked out once, off the main thread: a chain is a thousand addresses. */
    private val chains = HashMap<Int, List<WaitingPeriod>>()
    private val chainTasks = HashMap<Int, Deferred<List<WaitingPeriod>>>()

    /** The first rule of each wait whose key hasn't been shown: where Kaspa is added. */
    private var current: Map<String, Long> = emptyMap()

    /** The rules' coins as last seen ("txid:index" and the rule they're under), and those spent from here: one gone any
     *  other way was spent by someone else with the words. */
    private var seenCoins: Map<String, String> = emptyMap()
    private val spentHere = HashSet<String>()

    /** Every address Kaspa was ever put on, for histories ([OwnCovenants]). */
    private var ruleAddresses: Set<String> = emptySet()
        set(value) {
            field = value
            OwnCovenants.setRules(value)
        }

    /** When coins were moved on from here: still listed minutes later, they weren't. */
    private val movedAt = HashMap<String, Long>()

    /** Coins spent by someone else, kept until the spend is found ("wait:index:txid:n", since when), and rules still to be
     *  read ("wait:index"). A thief's send must never go unseen because one read was early or failed (iOS audit 2026-12-04 H4). */
    private val lookUp = LinkedHashMap<String, Long>()
    private val followedAt = HashMap<Int, Long>()
    private val reminded = HashSet<String>()

    /** Their wake-up is running now: it isn't cancelled or replaced from inside itself. */
    private val wakingUp = HashSet<String>()
    private var runningFor: String? = null
    private var loop: Job? = null

    init {
        // Log Out, a switch and Delete Account: nothing of the account left stays in memory (iOS audit 2026-12-04 M23)
        scope.launch {
            walletManager.signedInAddressFlow.collect { load() }
        }
        scope.launch {
            _holds.collect { holds -> nameAll(holds) }
        }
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
        loop?.cancel()
        loop = null
        chainTasks.values.forEach { it.cancel() }
        chains.clear()
        chainTasks.clear()
        spentHere.clear()
        movedAt.clear()
        followedAt.clear()
        reminded.clear()
        lookUp.clear()
        seenCoins = emptyMap()
        ruleAddresses = emptySet()
        current = emptyMap()
        runningFor = null
        _balances.value = emptyMap()
        _busy.value = emptySet()
        _waits.value = emptyList()
        _holds.value = emptyList()
        unreadableHolds = emptyList()
        _titles.value = emptyMap()
    }

    /** Saved holds this build couldn't read, written back unchanged on every save (iOS 1c54aa68, audit 2026-12-10-3 M1). */
    private var unreadableHolds: List<com.google.gson.JsonElement> = emptyList()

    /** The signed-in account, its own read again after a switch. */
    private fun load(): String? = synchronized(lock) {
        val now = signedIn()
        if (isLoaded && now == account) return@synchronized now
        clear()
        account = now
        isLoaded = true
        isDeleted = false
        if (now == null) return@synchronized null
        _waits.value = WaitingPeriodStorage.decodeWaits(prefs.getString(CovenantStore.waits(now), null))
        // entry by entry: one hold this build can't read no longer empties the list for the next save (iOS 1c54aa68,
        // audit 2026-12-10-3 M1)
        val holdsText = prefs.getString(CovenantStore.holds(now), null)
        val read = WaitingPeriodStorage.readHolds(holdsText)
        if (read.notAList && holdsText != null) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(CovenantStore.holds(now))
            if (!prefs.contains(aside)) prefs.edit().putString(aside, holdsText).apply()
        }
        unreadableHolds = read.unreadable
        val holds = read.items
        _holds.value = holds
        ruleAddresses = KaspaGiftStorage.decodeNames(prefs.getString(CovenantStore.addresses(now), null)).toSet()
        seenCoins = WaitingPeriodStorage.decodeTexts(prefs.getString(CovenantStore.coins(now), null))
        current = WaitingPeriodStorage.decodeNumbers(prefs.getString(CovenantStore.current(now), null))
        lookUp.putAll(WaitingPeriodStorage.decodeNumbers(prefs.getString(CovenantStore.lookUp(now), null)))
        holds.filter { it.end == null }.forEach { spentHere.addAll(it.spent.orEmpty()) }
        now
    }

    private fun isStill(owner: String): Boolean = load() == owner

    /** Runs [block] on [owner]'s own, or not at all once another account is here. */
    private inline fun <T : Any> ifStill(owner: String, block: () -> T): T? = synchronized(lock) { if (load() == owner) block() else null }

    /** [now]: on disk before it returns (a send is written down before it goes). */
    private fun save(now: Boolean = false) {
        val owner = account ?: return
        if (isDeleted) return
        val editor = prefs.edit()
            .putString(CovenantStore.waits(owner), WaitingPeriodStorage.encodeWaits(_waits.value))
            .putString(CovenantStore.holds(owner), com.kachat.app.util.SavedJsonList.keeping(WaitingPeriodStorage.encodeHolds(_holds.value), unreadableHolds))
            .putString(CovenantStore.coins(owner), WaitingPeriodStorage.encodeTexts(seenCoins))
            .putString(CovenantStore.current(owner), WaitingPeriodStorage.encodeNumbers(current))
            .putString(CovenantStore.lookUp(owner), WaitingPeriodStorage.encodeNumbers(lookUp))
            .putString(CovenantStore.addresses(owner), KaspaGiftStorage.encodeNames(ruleAddresses))
        if (now) editor.commit() else editor.apply()
    }

    /** Delete Account: everything saved of [walletAddress], its reminders with it. */
    fun removeAllData(walletAddress: String) {
        synchronized(lock) {
            for (hold in WaitingPeriodStorage.decodeHolds(prefs.getString(CovenantStore.holds(walletAddress), null))) {
                reminders.cancel(hold.txId)
                notificationHelper.cancelMoneyRules(WaitingPeriodReminders.id(hold.txId))
                notificationHelper.cancelMoneyRules(foreignId(hold.txId))
            }
            if (account.equals(walletAddress, ignoreCase = true)) {
                clear()
                isDeleted = true
            }
            prefs.edit().apply { CovenantStore.waitingKeys(walletAddress).forEach { remove(it) } }.commit()
        }
    }

    // Names

    private suspend fun nameAll(holds: List<WaitingPeriodHold>) {
        val owner = load() ?: return
        val made = HashMap<String, String>()
        for (to in holds.map { it.to }.distinct()) nameOf(to, owner)?.let { made[to] = it }
        ifStill(owner) { _titles.value = made }
    }

    /** One's own address by its label, a contact by theirs; null for anyone else. */
    private suspend fun nameOf(address: String, owner: String): String? = try {
        walletManager.ownAddressLabel(address) ?: chatRepository.get().getContact(address, walletAddress = owner)?.displayName
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun titleNow(hold: WaitingPeriodHold, owner: String): String =
        title(hold, nameOf(hold.to, owner)?.let { mapOf(hold.to to it) }.orEmpty())

    /** The names again: a contact may have been renamed since. */
    suspend fun refreshTitles() = nameAll(_holds.value)

    // The chains

    /** One wait's rules; empty without the words. */
    private suspend fun chain(wait: Int): List<WaitingPeriod> {
        val owner = load() ?: return emptyList()
        if (wait !in WaitingPeriod.CHOICES) return emptyList()
        val task = synchronized(lock) {
            if (account != owner) return emptyList()
            chains[wait]?.let { return it }
            chainTasks[wait] ?: scope.async<List<WaitingPeriod>>(start = CoroutineStart.LAZY) {
                val root = CovenantKeys.root(walletManager, owner) ?: return@async emptyList()
                WaitingPeriod.chain(root, wait)
            }.also { chainTasks[wait] = it }
        }
        val made: List<WaitingPeriod> = try {
            task.await()
        } catch (e: CancellationException) {
            // the account left, not the one asking
            currentCoroutineContext().ensureActive()
            emptyList()
        } catch (e: Exception) {
            Log.w(TAG, "A chain couldn't be made: ${e.javaClass.simpleName}")
            emptyList()
        }
        return synchronized(lock) {
            if (account != owner) return@synchronized emptyList()
            if (chainTasks[wait] === task) chainTasks.remove(wait)
            if (made.isNotEmpty()) chains[wait] = made
            made
        }
    }

    /** Called with the lock held, or for a value that may be a moment old. */
    private fun currentIndex(wait: Int): Int = synchronized(lock) { minOf(current["$wait"] ?: 0L, WaitingPeriod.CHAIN_LENGTH - 1L).toInt() }

    private fun advance(wait: Int, index: Int) {
        synchronized(lock) {
            if (index <= currentIndex(wait)) return
            current = current + ("$wait" to index.toLong())
            save()
        }
    }

    /** Where Kaspa goes under the rule now: an address whose key nobody has seen. */
    suspend fun depositAddress(wait: Int): Deposit = withContext(Dispatchers.Default) { depositAddressNow(wait) }

    private suspend fun depositAddressNow(wait: Int): Deposit {
        val owner = load() ?: return Deposit.SignedOut
        // how far along it is: just after the words were typed in, or with another phone using it too
        awaitRun(owner)
        synchronized(lock) { followedAt.remove(wait) }
        run()
        val rules = chain(wait)
        if (!isStill(owner) || rules.isEmpty()) return Deposit.SignedOut
        // one this phone doesn't follow yet: another phone may have (iOS audit 2026-12-04 M6)
        if (wait !in _waits.value && !discover(wait, adds = false)) return if (isStill(owner)) Deposit.Unreachable else Deposit.SignedOut
        return ifStill(owner) {
            val address = rules[currentIndex(wait)].address
            // known before anything goes there: its send is never just "Sent"
            if (address.lowercase() !in ruleAddresses) {
                ruleAddresses = ruleAddresses + address.lowercase()
                save()
            }
            Deposit.Address(address)
        } ?: Deposit.SignedOut
    }

    /** Up to fifteen seconds for a look already running. */
    private suspend fun awaitRun(owner: String) {
        repeat(60) {
            if (synchronized(lock) { runningFor } != owner) return
            delay(250)
        }
    }

    /** On the list, and saved: before Kaspa first leaves for it, so K closed in the middle of that still shows where it
     *  went (iOS audit 2026-12-04 M5). */
    fun add(wait: Int) {
        val owner = load() ?: return
        ifStill(owner) {
            if (wait in WaitingPeriod.CHOICES && wait !in _waits.value) {
                _waits.value = (_waits.value + wait).sorted()
                save(now = true)
            }
        }
    }

    /** Off the list; only with nothing under it. */
    fun remove(wait: Int) {
        val owner = load() ?: return
        ifStill(owner) {
            val isFree = _balances.value[wait] == 0L && _holds.value.none { it.wait == wait && it.end == null } && lookUp.keys.none { it.startsWith("$wait:") }
            if (isFree) {
                _waits.value = _waits.value - wait
                save()
            }
        }
    }

    // Starting a send

    /** Spent from here, as far as is known. */
    private fun isSpentHere(name: String, now: Long = System.currentTimeMillis()): Boolean = synchronized(lock) {
        name in spentHere && (movedAt[name]?.let { now - it < 180_000L } ?: true)
    }

    private class Source(val rule: WaitingPeriod, val coins: List<UtxoEntry>)

    /**
     * The rule to spend from and its coins, without those just spent or the specks anyone can send there. Kaspa is under
     * one rule at a time but for a moment after a spend; then the one holding the most.
     */
    private suspend fun source(wait: Int): Source? {
        val rules = chain(wait)
        if (rules.isEmpty()) throw WaitingPeriodManagerException(Failure.SIGNED_OUT)
        // keyed lowercased, as [UtxosByAddress.group] names them (iOS 1c54aa68, audit 2026-12-10-6 MO7)
        val byAddress = rules.take(currentIndex(wait) + 2).associateBy { it.address.lowercase() }
        val read = network.coins(byAddress.keys.toList())
        // only the REST API answered: say so, never "not enough" (iOS 7d3fc478, audit 2026-12-08-2 L21)
        if (read.isNotEmpty() && read.all { it.utxoEntry.fromRest }) throw java.io.IOException(com.kachat.app.services.NO_NODE_ANSWERED)
        val coins = read.filter { isFree(it) && it.utxoEntry.amount >= WaitingPeriodDecisions.SPECK_SOMPI && !isSpentHere(coinName(it)) }
        // by the address each was read for: the node pool can leave a coin's own address empty
        val most = UtxosByAddress.group(coins, byAddress.keys).maxByOrNull { ContractSpend.total(it.value) } ?: return null
        return byAddress[most.key]?.let { Source(it, most.value) }
    }

    /** Not one a transaction from this app is spending or has just spent, nor bound to a covenant of its own. */
    // not a REST-read coin either (iOS 7d3fc478 `isPlainSpendable`, audit 2026-12-07-4 L2)
    private fun isFree(coin: UtxoEntry): Boolean = coin.utxoEntry.isPlainSpendable && !OutpointReservations.shared.isReserved(coin.outpoint)

    private fun root(owner: String): ByteArray = CovenantKeys.root(walletManager, owner) ?: throw WaitingPeriodManagerException(Failure.SIGNED_OUT)

    private fun checkRecipient(address: String) {
        // the script is built from the payload alone: the other network's address would pay the same key on this one
        if (!KaspaAddress.isValidOnActiveNetwork(address)) throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
    }

    /**
     * What a send of [amount] from under [wait] to [address] would be; [amount] null is everything one send can carry
     * (Max). Throws [WaitingPeriodException] when the rule can't make it, or [WaitingPeriodManagerException], or what the
     * network said: `UserFacingError` words them all.
     */
    suspend fun quote(wait: Int, amount: Long?, address: String): Quote = withContext(Dispatchers.Default) {
        val owner = load() ?: throw WaitingPeriodManagerException(Failure.SIGNED_OUT)
        checkRecipient(address)
        val root = root(owner)
        val source = source(wait) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_ENOUGH)
        val transaction = source.rule.start(amount, address, source.coins, root)
        Quote(transaction.outputs[0].amount, fee(transaction, source.coins))
    }

    /**
     * Puts [amount] on hold for [address]. Saved before it goes: whatever happens next, K knows where the Kaspa is.
     * [name]: what they're called on screen. [expectedFee]: what the Review showed; a higher one sends nothing and throws
     * [SendFeeChangedException]. [SendOutcomeUnknownException]: it may be on hold; it's on the list either way, and K finds out.
     */
    suspend fun start(wait: Int, amount: Long, address: String, name: String?, expectedFee: Long?): WaitingPeriodHold =
        scope.async { startNow(wait, amount, address, name, expectedFee) }.await()

    private suspend fun startNow(wait: Int, amount: Long, address: String, name: String?, expectedFee: Long?): WaitingPeriodHold {
        val owner = load() ?: throw WaitingPeriodManagerException(Failure.SIGNED_OUT)
        checkRecipient(address)
        val root = root(owner)
        val made = spending.withLock {
            val source = source(wait) ?: throw WaitingPeriodException(WaitingPeriod.Failure.NOT_ENOUGH)
            val rule = source.rule
            val holdAddress = rule.holdAddress(address) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val transaction = rule.start(amount, address, source.coins, root)
            val fee = fee(transaction, source.coins)
            // what the Review showed, or the Review again
            if (expectedFee != null && fee > expectedFee) throw SendFeeChangedException(fee)
            val txId = KaspaTransactionId.compute(transaction).lowercase()
            val spent = spentCoins(transaction)
            // unsure until the node has answered: K closed in between can't tell
            val hold = WaitingPeriodHold(
                txId = txId, wait = wait, index = rule.index, address = holdAddress, to = address.lowercase(), name = name,
                sompi = transaction.outputs[0].amount, startedAt = System.currentTimeMillis(), isUnsure = true, spent = spent,
            )
            ifStill(owner) {
                _holds.value = _holds.value.filter { it.txId != txId } + hold
                spentHere.addAll(spent)
                // its key is about to be seen: nothing goes there any more, whatever becomes of this
                if (rule.index + 1 > currentIndex(wait)) current = current + ("$wait" to (rule.index + 1).toLong())
                save(now = true)
            } ?: throw WaitingPeriodManagerException(Failure.SIGNED_OUT)
            Started(transaction, hold, fee)
        }
        val hold = made.hold
        try {
            // never into a node's orphan pool, and an unknown outcome remembers its coins: Kaspa leaves here (iOS 1c54aa68,
            // audit 2026-12-10-2 L7)
            network.submit(made.transaction, marksUnknownOutcome = true)
        } catch (e: SendOutcomeUnknownException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ifStill(owner) {
                _holds.value = _holds.value.filter { it.txId != hold.txId }
                spentHere.removeAll(hold.spent.orEmpty().toSet())
                save(now = true)
            }
            throw e
        }
        val sure = hold.copy(isUnsure = false)
        ifStill(owner) {
            update(hold.txId) { it.copy(isUnsure = false) }
            changeBalance(wait) { held -> maxOf(0L, held - ContractSpend.plus(made.fee, hold.sompi)) }
        } ?: return sure
        remind(sure, owner)
        startLoop()
        return sure
    }

    private class Started(val transaction: RawTransaction, val hold: WaitingPeriodHold, val fee: Long)

    /** Until it's read again; one not read yet stays unknown. Called with the lock held. */
    private fun changeBalance(wait: Int, change: (Long) -> Long) {
        val held = _balances.value[wait] ?: return
        _balances.value = _balances.value + (wait to change(held))
    }

    /** Called with the lock held. */
    private fun update(txId: String, change: (WaitingPeriodHold) -> WaitingPeriodHold) {
        val held = _holds.value.firstOrNull { it.txId == txId } ?: return
        val next = change(held)
        if (next == held) return
        _holds.value = _holds.value.map { if (it.txId == txId) next else it }
        save()
    }

    // Cancelling, and letting one through

    private suspend fun coin(hold: WaitingPeriodHold): UtxoEntry? {
        val read = network.coins(listOf(hold.address))
        // no node answered: said so, never "it has already left", and a REST-read coin is never spent (iOS 7d3fc478,
        // audit 2026-12-07-4 L2)
        if (read.isNotEmpty() && read.all { it.utxoEntry.fromRest }) throw java.io.IOException(com.kachat.app.services.NO_NODE_ANSWERED)
        return WaitingPeriodDecisions.coinOf(hold, read.filter { it.utxoEntry.isPlainSpendable })
    }

    private suspend fun rule(hold: WaitingPeriodHold): WaitingPeriod? = chain(hold.wait).getOrNull(hold.index)

    /** False when it's being worked on already. */
    private fun take(txId: String, owner: String): Boolean = ifStill(owner) {
        if (txId in _busy.value) false else {
            _busy.value = _busy.value + txId
            true
        }
    } ?: false

    private fun letGo(txId: String) {
        synchronized(lock) { _busy.value = _busy.value - txId }
    }

    /** Back under the rule, at any time until it has left. Throws [Failure.GONE] when it has already left or come back. */
    suspend fun cancel(hold: WaitingPeriodHold): Unit = scope.async { cancelNow(hold) }.await()

    private suspend fun cancelNow(hold: WaitingPeriodHold) {
        val owner = load() ?: throw WaitingPeriodManagerException(Failure.SIGNED_OUT)
        val root = root(owner)
        val rule = rule(hold) ?: throw WaitingPeriodManagerException(Failure.SIGNED_OUT)
        if (!take(hold.txId, owner)) return
        try {
            val coin = coin(hold)
            if (coin == null || !isStill(owner)) {
                refresh()
                throw WaitingPeriodManagerException(Failure.GONE)
            }
            val txId = network.submit(rule.cancel(coin, hold.to, root)).lowercase()
            ifStill(owner) {
                close(hold.txId, WaitingPeriodHold.End.CANCELLED, txId)
                changeBalance(hold.wait) { ContractSpend.plus(it, hold.sompi) }
            } ?: return
        } finally {
            letGo(hold.txId)
        }
        forgetReminder(hold.txId)
        noteActivity(hold.to)
    }

    /**
     * Taken by one node: over as far as this phone knows. The chain has the last word: another phone may have let it
     * through at the same moment, or the node may drop it (iOS audit 2026-12-04 H5). Called with the lock held.
     */
    private fun close(txId: String, end: WaitingPeriodHold.End, endTxId: String) {
        update(txId) { it.copy(pending = end, pendingAt = System.currentTimeMillis(), endTxId = endTxId, isUnsure = false) }
    }

    /** What its accepted spend says. */
    private suspend fun finish(hold: WaitingPeriodHold, fate: Fate.Ended, owner: String) {
        ifStill(owner) {
            update(hold.txId) {
                it.copy(end = fate.end, endTxId = fate.txId, endedAt = fate.at, pending = null, pendingAt = null, isUnsure = false, spent = null)
            }
        } ?: return
        forgetReminder(hold.txId)
        if (fate.end == WaitingPeriodHold.End.SENT && System.currentTimeMillis() - fate.at < WaitingPeriodDecisions.DAY) {
            val title = titleNow(hold, owner)
            if (!isStill(owner)) return
            val amount = amount(hold.sompi)
            notificationCenter.get().record(
                id = "waiting-sent-${hold.txId}", source = "wallet",
                title = covenantText(R.string.covcorebb_your_send_left, "Your send left"),
                body = covenantText(R.string.covcorebb_on_its_way_to, "$amount is on its way to $title.", amount, title),
                timestampMs = fate.at, targetId = null,
            )
        }
        noteActivity(hold.to)
    }

    /** It never landed: its coins are under the rule again (iOS audit 2026-12-04 M4). */
    private fun drop(hold: WaitingPeriodHold, owner: String) {
        ifStill(owner) {
            _holds.value = _holds.value.filter { it.txId != hold.txId }
            spentHere.removeAll(hold.spent.orEmpty().toSet())
            save()
        } ?: return
        forgetReminder(hold.txId)
    }

    private fun noteActivity(address: String) {
        addressActivityNotifier.get().noteOwnActivity(setOf(address), settling = true)
        scope.launch { walletService.get().refreshBalance() }
    }

    /** The ones whose wait is over by the network's count. */
    private suspend fun letThrough() {
        val owner = load() ?: return
        val due = waiting(_holds.value).filter { it.leavesAt - System.currentTimeMillis() < 60_000L }
        if (due.isEmpty()) return
        val score = network.virtualDaaScore() ?: return
        for (hold in due) {
            val rule = rule(hold) ?: continue
            if (!isStill(owner)) return
            val coin = quietly { coin(hold) } ?: continue
            if (!isStill(owner)) return
            if (!WaitingPeriodDecisions.isOver(coin.utxoEntry.blockDaaScore, rule.waitScore, score)) continue
            if (!take(hold.txId, owner)) continue
            try {
                // a send let through: the Kaspa leaves the account (iOS 1c54aa68 `leaves: true`)
                val txId = network.submit(rule.send(coin, hold.to), marksUnknownOutcome = true).lowercase()
                ifStill(owner) { close(hold.txId, WaitingPeriodHold.End.SENT, txId) } ?: return
                forgetReminder(hold.txId)
                noteActivity(hold.to)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Letting one through: ${e.message}")
            } finally {
                letGo(hold.txId)
            }
        }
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

    // Reading

    /** What the network says: what each rule holds, and what became of each send. */
    suspend fun refresh(): Unit = withContext(Dispatchers.Default) { refreshNow() }

    private suspend fun refreshNow() {
        val owner = load() ?: return
        val waits = _waits.value
        val open = _holds.value.filter { it.end == null }
        if (waits.isEmpty() && open.isEmpty()) return
        // every rule up to the current one, and a few past it: another phone may have gone on
        val ruleAt = HashMap<String, WaitingPeriod>()
        val nearest = HashSet<String>()
        val used = HashSet<String>()
        for (wait in waits) {
            val rules = chain(wait)
            if (!isStill(owner) || rules.isEmpty()) return
            val index = currentIndex(wait)
            for (rule in rules.take(index + 6)) {
                ruleAt[rule.address] = rule
                if (rule.index <= index) used += rule.address.lowercase()
                if (rule.index >= index && rule.index < index + 2) nearest += rule.address
            }
        }
        ifStill(owner) {
            if (!ruleAddresses.containsAll(used)) {
                ruleAddresses = ruleAddresses + used
                save()
            }
        } ?: return
        val holdAddresses = open.map { it.address }.toSet()
        var asked: Set<String> = ruleAt.keys + holdAddresses
        if (asked.isEmpty()) return
        var found = quietly { network.coins(asked.toList(), allowRestFallback = false) }
        // only some addresses read (the fallback below): a wait none of whose coins were seen is unknown, never 0 (iOS
        // 1c54aa68, audit 2026-12-10-2 L6)
        val partial = found == null
        if (found == null) {
            // the REST API takes one request an address: only what matters now (iOS audit 2026-12-04 L6)
            asked = nearest + holdAddresses
            if (!isStill(owner)) return
            // told by the read itself (iOS 7d3fc478 `getUtxosByAddressesSourced`, audit 2026-12-08-4 L13)
            val sourced = quietly { network.coinsSourced(asked.toList()) } ?: return
            // the REST API alone: an empty answer is no "nothing held", and its coins can't be spent anyway; nothing
            // changes until a node answers (iOS 7d3fc478, audit 2026-12-08-4 L9). The holds waiting to be told cancelled
            // or sent need only the REST history, which still answers (audit 2026-12-08-5 L25).
            if (sourced.fromRest && sourced.coins.isEmpty()) {
                for (hold in open) {
                    if (hold.pending == null) continue
                    if (!isStill(owner)) return
                    settle(hold, owner)
                }
                return
            }
            found = sourced.coins
        }
        val all = found ?: return
        val now = System.currentTimeMillis()
        val askedPlaces = ruleAt.filterKeys { it in asked }.values.mapTo(HashSet()) { WaitingPeriodDecisions.place(it.wait, it.index) }
        val reading = ifStill(owner) {
            val made = WaitingPeriodDecisions.balances(all, ruleAt, waits, partial, _balances.value) { isSpentHere(it, now) }
            for ((rule, _) in made.holding) if (rule.index > currentIndex(rule.wait)) advance(rule.wait, rule.index)
            if (_balances.value != made.held) _balances.value = made.held
            // gone, and not by a spend from here: looked up until the spend is found
            WaitingPeriodDecisions.gone(seenCoins, made.coins, askedPlaces, spentHere).forEach { note(it, now) }
            val seen = WaitingPeriodDecisions.seen(seenCoins, made.coins, askedPlaces)
            if (seen != seenCoins || lookUp.isNotEmpty()) {
                seenCoins = seen
                save()
            }
            made
        } ?: return
        for (hold in open) {
            when (val step = WaitingPeriodDecisions.step(hold, all, reading.coins, now)) {
                // what changed meanwhile (a cancel taken just now) stays: only what this look says is put on it
                is Step.StillThere -> ifStill(owner) {
                    update(hold.txId) { held -> if (held == hold) step.hold else held.copy(score = step.hold.score, sompi = step.hold.sompi, isUnsure = false) }
                }
                Step.Drop -> drop(hold, owner)
                Step.Settle -> settle(hold, owner)
                Step.Wait -> Unit
            }
            if (!isStill(owner)) return
        }
        // spent by another phone, or by someone else who has the words: what it started shows here too, and whatever came
        // after it
        lookUpSpent(reading.coins)
        if (!isStill(owner)) return
        // nothing where Kaspa should be: another phone may be further along than the few rules looked at
        for (wait in waits) {
            if (reading.held[wait] != 0L) continue
            val at = System.currentTimeMillis()
            val isDue = synchronized(lock) {
                val last = followedAt[wait]
                (last == null || at - last > 600_000L).also { if (it) followedAt[wait] = at }
            }
            if (!isDue) continue
            follow(wait, currentIndex(wait), reading.coins)
            if (!isStill(owner)) return
        }
        for ((rule, coins) in reading.holding) if (rule.index < currentIndex(rule.wait)) moveOn(rule, coins)
    }

    /** Called with the lock held. */
    private fun note(key: String, now: Long = System.currentTimeMillis()) {
        if (key !in lookUp) lookUp[key] = now
    }

    private suspend fun lookUpSpent(coins: Map<String, String>) {
        val owner = load() ?: return
        val todo = ifStill(owner) {
            WaitingPeriodDecisions.lookUps(lookUp.keys.toSet(), coins).also { lookUp.keys.removeAll(it.done) }
        } ?: return
        for ((place, entries) in todo.at) {
            val (wait, index) = place
            val reading = read(wait, index, isNews = true)
            if (!isStill(owner)) return
            if (reading == null) continue
            val (done, isNew) = synchronized(lock) {
                WaitingPeriodDecisions.lookedUp(entries, reading.spent, since = { lookUp[it] ?: System.currentTimeMillis() }, now = System.currentTimeMillis())
            }
            ifStill(owner) {
                lookUp.keys.removeAll(done)
            } ?: return
            if (isNew && reading.spent.isNotEmpty()) follow(wait, index + 1, coins)
            ifStill(owner) { save() } ?: return
        }
    }

    /**
     * Along the chain for as long as each rule has been spent from. Something received and not spent that the node doesn't
     * have was spent a moment ago: looked up again.
     */
    private suspend fun follow(wait: Int, start: Int, coins: Map<String, String>) {
        val owner = load() ?: return
        for (index in start until WaitingPeriod.CHAIN_LENGTH) {
            val reading = read(wait, index, isNews = true)
            if (!isStill(owner)) return
            if (reading == null) {
                if (index > start) ifStill(owner) { note(WaitingPeriodDecisions.place(wait, index)) }
                return
            }
            ifStill(owner) {
                for (name in WaitingPeriodDecisions.notThere(reading, spentHere, coins)) note("${WaitingPeriodDecisions.place(wait, index)}:$name")
            }
            if (reading.spent.isEmpty()) return
        }
    }

    /**
     * Kaspa on an address whose key has been shown (more coins than one send could take, a cancelled send that came back
     * after another had gone, something added late) goes along to the next, with no wait.
     */
    private suspend fun moveOn(rule: WaitingPeriod, coins: List<UtxoEntry>) {
        val owner = load() ?: return
        val root = CovenantKeys.root(walletManager, owner) ?: return
        // A failure takes back only the marks this call added: an overlapping refresh's move of the same coins failed
        // as a double spend and cleared the one that went out (iOS bf7867f7, audit 2026-12-07 L20).
        var added: Set<String> = emptySet()
        val transaction = spending.withLock {
            // never a coin another refresh or a send is already spending from here (iOS bf7867f7, L20)
            val free = coins.filter { isFree(it) && !isSpentHere(coinName(it)) }
            // down to what a cancelled hold comes back as (iOS bf7867f7, L21)
            if (!WaitingPeriodDecisions.worthMovingOn(ContractSpend.total(free))) return
            val made = runCatching { rule.move(free, root) }.getOrNull() ?: return
            ifStill(owner) {
                val now = System.currentTimeMillis()
                val names = spentCoins(made)
                added = names.filterNot { it in spentHere }.toSet()
                for (name in names) {
                    spentHere.add(name)
                    movedAt[name] = now
                }
            } ?: return
            made
        }
        val spent = spentCoins(transaction).toSet()
        try {
            network.submit(transaction)
            Log.i(TAG, "Moved ${spent.size} coins on from rule ${rule.index}")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e !is SendOutcomeUnknownException) ifStill(owner) { spentHere.removeAll(added) }
            Log.w(TAG, "Moving on: ${e.message}")
        }
    }

    /** Its Kaspa isn't there any more: where it went. */
    private suspend fun settle(hold: WaitingPeriodHold, owner: String) {
        val history = network.history(hold.address, WaitingPeriodDecisions.SETTLE_TRANSACTIONS) ?: return
        if (!isStill(owner)) return
        when (val fate = WaitingPeriodDecisions.settle(hold, history, System.currentTimeMillis())) {
            is Fate.Ended -> finish(hold, fate, owner)
            Fate.NeverThere -> drop(hold, owner)
            Fate.Unknown -> Unit
        }
    }

    /** One rule's history ([WaitingPeriodDecisions.read]). The sends it started that this phone didn't are put on the list.
     *  Null when it couldn't be read. */
    private suspend fun read(wait: Int, index: Int, isNews: Boolean): WaitingPeriodDecisions.Reading? {
        val owner = load() ?: return null
        val rule = chain(wait).getOrNull(index) ?: return null
        val history = network.history(rule.address, WaitingPeriodDecisions.RULE_TRANSACTIONS) ?: return null
        val now = System.currentTimeMillis()
        val reading = ifStill(owner) {
            val made = WaitingPeriodDecisions.read(rule, history, _holds.value.mapTo(HashSet()) { it.txId }, now)
            if (made.holds.isNotEmpty()) {
                _holds.value = _holds.value + made.holds
                save()
            }
            if (made.spent.isNotEmpty()) advance(wait, index + 1)
            made
        } ?: return null
        for (hold in reading.holds) {
            if (hold.leavesAt <= now) continue
            remind(hold, owner)
            if (isNews) warn(hold, owner)
        }
        return reading
    }

    /** Once per account on this phone: which waits were ever used, how far along each is, and the sends they started. */
    private suspend fun discover() {
        val owner = load() ?: return
        for (wait in WaitingPeriod.CHOICES) {
            if (!discover(wait, adds = true) || !isStill(owner)) return
        }
        ifStill(owner) {
            if (!isDeleted) prefs.edit().putBoolean(CovenantStore.looked(owner), true).apply()
            // a wait never used holds nothing: its 1,000 rules leave memory, made again by [chain] if it's ever asked for
            // (iOS 1c54aa68, audit 2026-12-10 L9)
            val kept = _waits.value.toSet() + _holds.value.filter { it.end == null }.map { it.wait }
            chains.keys.retainAll(kept)
        }
    }

    /** False when it couldn't be read to the end. */
    private suspend fun discover(wait: Int, adds: Boolean): Boolean {
        val owner = load() ?: return false
        val rules = chain(wait)
        if (!isStill(owner) || rules.isEmpty()) return false
        var from = 0
        // a hundred at a time, on while the last of them still show something
        while (from < rules.size) {
            val window = rules.subList(from, minOf(from + 100, rules.size))
            val indexOf = window.associate { it.address to it.index }
            val active = network.everUsed(indexOf.keys.toList())
            if (active == null || !isStill(owner)) return false
            val used = active.mapNotNull { indexOf[it] }.sorted()
            for (index in used) {
                if (read(wait, index, isNews = false) == null || !isStill(owner)) return false
                advance(wait, index)
            }
            ifStill(owner) {
                if (used.isNotEmpty() && wait !in _waits.value && (adds || _holds.value.any { it.wait == wait && it.end == null })) {
                    _waits.value = (_waits.value + wait).sorted()
                    save()
                }
            }
            val last = used.lastOrNull() ?: break
            if (last < from + window.size - 20) break
            from += window.size
        }
        return true
    }

    /** On opening K, coming back to it, and while it's open. Runs to its end whatever happens to the one asking. */
    suspend fun run(): Unit = scope.async { runNow() }.await()

    private suspend fun runNow() {
        val owner = load() ?: return
        synchronized(lock) {
            // one left running for the account before never holds this one up
            if (account != owner || isDeleted || runningFor == owner) return
            runningFor = owner
        }
        try {
            if (!prefs.getBoolean(CovenantStore.looked(owner), false)) discover()
            if (!isStill(owner) || (_waits.value.isEmpty() && _holds.value.none { it.end == null })) return
            refresh()
            letThrough()
            if (!isStill(owner)) return
            remindAll()
            startLoop()
        } finally {
            synchronized(lock) { if (runningFor == owner) runningFor = null }
        }
    }

    /** With anything under a rule, the network is asked on the shared beat while K is open, every minute or so. */
    private fun startLoop() {
        val owner = load() ?: return
        synchronized(lock) {
            if (account != owner || loop?.isActive == true || _waits.value.isEmpty()) return
            loop = scope.launch {
                while (isActive) {
                    // nothing is asked in the background: a wake-up of its own is set for a send's end
                    notificationHelper.appForegroundFlow.first { it }
                    ForegroundBeat.sleepUntilNextBeat(offsetMs = 3_000L)
                    if (!isStill(owner)) break
                    if (!notificationHelper.isAppInForeground) continue
                    val now = System.currentTimeMillis()
                    val isSoon = synchronized(lock) { lookUp.isNotEmpty() } || _holds.value.any { it.pending != null } ||
                        waiting(_holds.value).any { it.leavesAt - now < 90_000L || now - it.startedAt < 180_000L }
                    if (!isSoon && (now / 60_000L) % 2L == 1L) continue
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
    }

    // Telling

    /**
     * Every send on hold has its reminder, which is also what wakes K to let it through, whatever was switched on or off
     * since it was started (iOS audit 2026-12-04 M2, M3). [again]: as K goes to the background, where nothing can put one
     * right any more.
     */
    suspend fun remindAll(again: Boolean = false) {
        val owner = load() ?: return
        val open = ifStill(owner) {
            if (again) reminded.clear()
            waiting(_holds.value).filter { it.txId !in reminded }
        } ?: return
        for (hold in open) remind(hold, owner)
    }

    /**
     * The network lets it through, but something has to ask it to: K, when it's open, or when Android gives it a moment
     * then. The job says when to open it if that didn't do ([WaitingPeriodWorker]).
     */
    private suspend fun remind(hold: WaitingPeriodHold, owner: String) {
        val title = titleNow(hold, owner)
        // it may come while another account is signed in
        val accountName = if (walletManager.getAllAccounts().size > 1) walletManager.getAccountName() else null
        ifStill(owner) {
            if (hold.txId !in wakingUp && !isDeleted) {
                reminded.add(hold.txId)
                reminders.schedule(owner, hold, title, accountName, System.currentTimeMillis())
            }
        }
    }

    private fun forgetReminder(txId: String) {
        synchronized(lock) {
            reminded.remove(txId)
            if (txId !in wakingUp) reminders.cancel(txId)
        }
        notificationHelper.cancelMoneyRules(WaitingPeriodReminders.id(txId))
    }

    /** A send nobody started here: there's time to stop it. */
    private suspend fun warn(hold: WaitingPeriodHold, owner: String) {
        val who = titleNow(hold, owner)
        if (!isStill(owner)) return
        val amount = amount(hold.sompi)
        val title = covenantText(R.string.covcorebb_a_send_was_started, "A send was started")
        // where it's cancelled now: Kaspa Hub > Covenants, and its bell row opens it (iOS 7d3fc478, audit 2026-12-07-2 M7:
        // it said Wallet, which has had no Covenants since 52d9b709)
        val body = covenantText(
            R.string.a7db72_not_started_on_this_phone,
            "$amount is on hold for $who, and it wasn't started on this phone. Not you? Cancel it in Kaspa Hub > Covenants.", amount, who,
        )
        notificationCenter.get().record(
            id = foreignId(hold.txId), source = "wallet", title = title, body = body, timestampMs = System.currentTimeMillis(),
            targetId = BELL_TARGET,
        )
        if (settings.notificationsEnabled.first()) notificationHelper.showMoneyRules(foreignId(hold.txId), title, body)
    }

    /** A send's wake-up in the background: lets through what's due. The send as it is after that; null when it's gone. */
    internal suspend fun wakeUp(owner: String, txId: String, hasNetwork: Boolean): WaitingPeriodHold? {
        synchronized(lock) { wakingUp.add(txId) }
        try {
            if (hasNetwork && isStill(owner)) {
                awaitRun(owner)
                run()
            }
        } finally {
            synchronized(lock) { wakingUp.remove(txId) }
        }
        return saved(owner, txId)
    }

    /** A send as it's saved, of any account on this phone. */
    internal fun saved(owner: String, txId: String): WaitingPeriodHold? =
        WaitingPeriodStorage.decodeHolds(prefs.getString(CovenantStore.holds(owner), null)).firstOrNull { it.txId == txId }

    internal fun isSignedIn(owner: String): Boolean = signedIn() == owner

    companion object {
        private const val TAG = "WaitingPeriods"

        /** A bell row's target that opens Kaspa Hub > Covenants (iOS 7d3fc478 `Covenants.bellTarget`, audit 2026-12-07-2 M7). */
        const val BELL_TARGET = "route:covenants"

        /** Covenants aren't out yet (iOS 66c47099, owner 2026-12-04: gifts first): Wallet's square says Coming soon, and
         *  nothing new goes under one. */
        const val IS_COMING_SOON = true

        /** Someone who tried one before still has Kaspa in it, or may have: it's shown to them, to send or take out. */
        fun hasKaspaUnderRules(waits: List<Int>, balances: Map<Int, Long>, holds: List<WaitingPeriodHold>): Boolean =
            waiting(holds).isNotEmpty() || waits.any { balances[it] != 0L }

        private fun foreignId(txId: String) = "waiting-foreign-$txId"

        internal fun amount(sompi: Long): String = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"

        /** The ones still waiting, the next to leave first. */
        fun waiting(holds: List<WaitingPeriodHold>): List<WaitingPeriodHold> = holds.filter { it.outcome == null }.sortedBy { it.leavesAt }

        /** The ones over, the newest first. */
        fun past(holds: List<WaitingPeriodHold>): List<WaitingPeriodHold> = holds.filter { it.outcome != null }.sortedByDescending { it.endedAt ?: it.startedAt }

        /** Everything under a rule, on hold or not. */
        fun total(balances: Map<Int, Long>, holds: List<WaitingPeriodHold>): Long =
            (balances.values + waiting(holds).map { it.sompi }).fold(0L) { sum, sompi -> ContractSpend.plus(sum, sompi) }

        /** Who a send is for: the name it was started with, else [titles]' ([WaitingPeriodManager.titles]), else the address, short. */
        fun title(hold: WaitingPeriodHold, titles: Map<String, String>): String =
            hold.name?.takeIf { it.isNotEmpty() } ?: titles[hold.to] ?: "${hold.to.take(12)}...${hold.to.takeLast(6)}"

        internal fun fee(transaction: RawTransaction, coins: List<UtxoEntry>): Long {
            val spent = spentCoins(transaction).toSet()
            val total = ContractSpend.total(coins.filter { coinName(it) in spent })
            val paid = transaction.outputs.fold(0L) { sum, output -> ContractSpend.plus(sum, output.amount) }
            return maxOf(0L, total - paid)
        }
    }
}

/** What stopped one of [WaitingPeriodManager]'s; [message] is the localized reason. */
class WaitingPeriodManagerException(val failure: WaitingPeriodManager.Failure) : IllegalStateException() {
    override val message: String
        get() = when (failure) {
            WaitingPeriodManager.Failure.SIGNED_OUT -> covenantText(R.string.covcorebb_sign_in_again, "Sign in again to do this.")
            WaitingPeriodManager.Failure.GONE -> covenantText(R.string.covcorebb_already_left_or_back, "It has already left, or come back.")
        }
}
