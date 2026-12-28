package com.kachat.app.services

import android.content.Context
import android.util.Log
import androidx.annotation.StringRes
import com.kachat.app.R
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.tokens.UnknownOutcomeOutpoints
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUtxoSelector
import com.kachat.app.util.KsptCodec
import com.kachat.app.util.MultisigGroup
import com.kachat.app.util.MultisigPlace
import com.kachat.app.util.MultisigTransaction
import com.kachat.app.util.StartupSafety
import com.kachat.app.util.UtxoMath
import com.kachat.app.util.multisigText
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The multisig wallets K watches and the spends waiting for signatures, per account (iOS 345a03c3
 * `MultisigManager`). It holds public keys only: every signature is made on a KasSigner, and everything a
 * reply says is checked by [MultisigTransaction] before it's used.
 *
 * The flows follow the signed-in account by themselves. Plain functions are quick enough for a click, but
 * the first time a wallet's addresses or a request are worked through takes a moment: call the suspend
 * ones from a coroutine, [keep] / [drop] / [replace] / [transaction] best off the main thread.
 */
@Singleton
class MultisigManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val networkService: NetworkService,
    private val nodePoolManager: NodePoolManager,
    private val addressActivityService: AddressActivityService,
    private val namesRegistry: dagger.Lazy<KachatNamesRegistry>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    /** Lazy: it asks here whether a key is a multisig one. */
    private val coldStorageManager: dagger.Lazy<ColdStorageManager>,
) {
    enum class Failure(@StringRes internal val text: Int) {
        UNREADABLE(R.string.msig345_unreadable),
        NO_COINS(R.string.msig345_no_coins),
        NOT_ENOUGH(R.string.rel_wallet_insufficient_plus_fee),

        /** The amount needs more coins than one transaction can carry. */
        TOO_MANY_COINS(R.string.msig345_too_many_coins),
        COINS_GONE(R.string.msig345_coins_gone),

        /** Its change goes where the other signers' K wouldn't look. */
        CHANGE_OUT_OF_REACH(R.string.msig345_change_out_of_reach),
    }

    /** What became of a transaction: still can be sent, has been (by any cosigner), or lost its coins to
     *  another one. */
    enum class Fate { OPEN, SENT, SPENT }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()
    /** Entries of this account's lists this build couldn't read, by list key, kept for the next save. */
    private val unreadableEntries = HashMap<String, List<com.google.gson.JsonElement>>()

    /** One change to a waiting spend's signatures at a time, so none overwrites another's. Taken before
     *  [lock], never inside it; works through signatures, so never on the main thread for long. */
    private val merging = Any()

    private val prefs by lazy { StartupSafety.encryptedPrefsOrInMemory(context, SECURE_PREFS_NAME, TAG) }

    private val _wallets = MutableStateFlow<List<MultisigWallet>>(emptyList())
    val wallets: StateFlow<List<MultisigWallet>> = _wallets.asStateFlow()

    private val _spends = MutableStateFlow<List<MultisigSpend>>(emptyList())
    val spends: StateFlow<List<MultisigSpend>> = _spends.asStateFlow()

    private val _balances = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** What each wallet (by id) holds, in sompi: the last known at once, then read live. None: not known. */
    val balances: StateFlow<Map<String, Long>> = _balances.asStateFlow()

    private val _gone = MutableStateFlow<Set<String>>(emptySet())

    /** Waiting spends (by id) whose coins the last read didn't find: a cosigner has sent it. Never deleted
     *  by itself: a node that's behind can miss a coin, and the signatures would go with it. */
    val gone: StateFlow<Set<String>> = _gone.asStateFlow()

    private val _draft = MutableStateFlow<MultisigDraft?>(null)

    /** The wallet still being put together, if there is one (iOS e36493c5). */
    val draft: StateFlow<MultisigDraft?> = _draft.asStateFlow()

    /** Each wallet's coins, from the last read. */
    private val coins = HashMap<String, List<MultisigTransaction.Coin>>()
    private var account: String? = null
    private var isLoaded = false
    private val refreshes = HashMap<String, Deferred<Boolean>>()

    /** When each wallet's history was last read, for new addresses used by other signers. */
    private val historyReadAt = HashMap<String, Long>()
    private val fates = HashMap<String, Pair<Fate, Long>>()
    private val fateTasks = HashMap<String, Deferred<Fate>>()

    /** Every address the loaded wallets watch, to the id of the first watching it, with the wallets it was
     *  worked out for: [walletWatching] reads it on the main thread (audit 2026-12-07 L14). */
    @Volatile
    private var watched: Pair<List<MultisigWallet>, Map<String, String>>? = null

    init {
        scope.launch { walletManager.signedInAddressFlow.collect { syncAccount() } }
        // worked out again, off the main thread, each time the wallets change
        scope.launch {
            _wallets.collectLatest { wallets ->
                val context = currentCoroutineContext()
                keepWatched(wallets, addressOwners(wallets) { context.ensureActive() })
            }
        }
    }

    // The account they belong to

    private fun signedInAccount(): String? =
        if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()

    /** The signed-in account, its wallets loaded first when it's another than the last one (iOS
     *  `setCurrentWallet`). */
    private fun syncAccount(): String? {
        val next = synchronized(lock) {
            // read inside the lock: one read before a switch must not load the account left again after it
            val next = signedInAccount()
            if (isLoaded && next == account) return next
            load(next)
            isLoaded = true
            next
        }
        watchedChanged()
        return next
    }

    private fun load(next: String?) {
        account = next
        val running = refreshes.values.toList()
        refreshes.clear()
        running.forEach { it.cancel() }
        coins.clear()
        historyReadAt.clear()
        fates.clear()
        fateTasks.clear()
        _gone.value = emptySet()
        unreadableEntries.clear()
        _wallets.value = loadList(WALLETS_KEY, MultisigStorage::decodeWallet)
        _spends.value = loadList(SPENDS_KEY, MultisigStorage::decodeSpend)
        _balances.value = MultisigStorage.decodeBalances(saved(BALANCES_KEY))
        _draft.value = MultisigStorage.decodeDraft(saved(DRAFT_KEY))
    }

    /** An entry that can't be decrypted reads as none: the account before's lists must never stay in its
     *  place, to be saved under this one. */
    private fun saved(key: String): String? {
        val name = key + (account ?: return null)
        for (attempt in 1..3) {
            try {
                return prefs.getString(name, null)
            } catch (e: Exception) {
                Log.e(TAG, "Couldn't read saved multisig data (try $attempt): ${e.javaClass.simpleName}")
            }
        }
        return null
    }

    private fun save(key: String, json: String) {
        account?.let { prefs.edit().putString(key + it, json).apply() }
    }

    // Saved lists, one entry at a time (iOS 1c54aa68 `SavedList`, audit 2026-12-10-2 M4): one entry this build couldn't
    // read was left out, and the next save wrote the list without it. Now it's kept as its raw JSON and written back
    // unchanged; a saved text that isn't a list is copied aside (`<key>_unreadable`) before anything can overwrite it.

    private fun <T : Any> loadList(key: String, row: (com.google.gson.JsonObject) -> T?): List<T> {
        val json = saved(key)
        val read = com.kachat.app.util.SavedJsonList.read(json) { row(it.asJsonObject) }
        if (read.notAList && json != null) {
            account?.let { owner ->
                val aside = com.kachat.app.util.SavedJsonList.asideKey(key + owner)
                runCatching { if (!prefs.contains(aside)) prefs.edit().putString(aside, json).apply() }
            }
            Log.w(TAG, "A saved multisig list was unreadable: kept aside")
        }
        if (read.unreadable.isNotEmpty()) {
            unreadableEntries[key] = read.unreadable
            Log.w(TAG, "${read.unreadable.size} saved multisig entries unreadable: kept as they were")
        }
        return read.items
    }

    private fun saveList(key: String, encoded: String) =
        save(key, com.kachat.app.util.SavedJsonList.keeping(encoded, unreadableEntries[key].orEmpty()))

    private fun saveWallets() = saveList(WALLETS_KEY, MultisigStorage.encodeWallets(_wallets.value))
    private fun saveSpends() = saveList(SPENDS_KEY, MultisigStorage.encodeSpends(_spends.value))
    private fun saveBalances() = save(BALANCES_KEY, MultisigStorage.encodeBalances(_balances.value))

    /** The addresses that are watched and announced may be others now (iOS `coldStorageAccountsChanged`):
     *  the push registration follows, and the notifier works them out again on its next pass. */
    private fun watchedChanged() {
        AddressActivityNotifier.watchOnlyChanges.value += 1
    }

    /** Delete Account: everything of one account's (any case, one network's address at a time). */
    fun removeAllData(walletAddress: String) {
        val address = walletAddress.lowercase()
        val removed = synchronized(lock) {
            val held = MultisigStorage.decodeWallets(runCatching { prefs.getString(WALLETS_KEY + address, null) }.getOrNull())
            val editor = prefs.edit()
            for (key in listOf(WALLETS_KEY, SPENDS_KEY, BALANCES_KEY, OWN_KEYS_KEY, DRAFT_KEY)) editor.remove(key + address)
            // what `loadList` set aside (iOS 1c54aa68)
            for (key in listOf(WALLETS_KEY, SPENDS_KEY)) editor.remove(com.kachat.app.util.SavedJsonList.asideKey(key + address))
            editor.apply()
            if (account == address) load(address)
            held
        }
        watchedChanged()
        removed.forEach(::forgetLabels)
    }

    // Wallets

    /** The signed-in account's wallets, loaded if it just changed. */
    fun currentWallets(): List<MultisigWallet> {
        syncAccount()
        return _wallets.value
    }

    fun wallet(id: String): MultisigWallet? = currentWallets().firstOrNull { it.id == id }
    fun wallet(group: MultisigGroup): MultisigWallet? = currentWallets().firstOrNull { it.group == group }

    /** The one watching an address, if any does. Read from the addresses worked out in the background
     *  for these very wallets ([prepareWatched]); only before that is done are they worked through here
     *  (audit 2026-12-07 L14). */
    fun walletWatching(address: String): MultisigWallet? {
        val lowered = address.trim().lowercase()
        val wallets = currentWallets()
        watched?.takeIf { it.first == wallets }?.let { (_, owners) ->
            return owners[lowered]?.let { id -> wallets.firstOrNull { it.id == id } }
        }
        // worked out once here and kept until the wallets change, not derived again on every call (iOS 1c54aa68
        // `watchingIndex`, audit 2026-12-10-2 L11)
        val owners = addressOwners(wallets)
        keepWatched(wallets, owners)
        return owners[lowered]?.let { id -> wallets.firstOrNull { it.id == id } }
    }

    /** Works out the addresses [walletWatching] reads, off the main thread, if they aren't yet: call it
     *  when a screen that checks scanned addresses opens. */
    suspend fun prepareWatched() {
        withContext(Dispatchers.Default) {
            val wallets = currentWallets()
            if (watched?.first != wallets) {
                val context = currentCoroutineContext()
                keepWatched(wallets, addressOwners(wallets) { context.ensureActive() })
            }
        }
    }

    /** Never over one worked out meanwhile for wallets changed since. */
    private fun keepWatched(wallets: List<MultisigWallet>, owners: Map<String, String>) {
        synchronized(lock) {
            if (_wallets.value == wallets) watched = wallets to owners
        }
    }

    /** A key seen as a multisig one: in a wallet, in the one being put together, or copied for someone
     *  making one (iOS 7d1617b9, audit 2026-12-04 M18). */
    fun knows(kpub: String): Boolean =
        isOwnKey(kpub) || currentWallets().any { kpub in it.group.kpubs } || _draft.value?.let { it.mine == kpub || kpub in it.others } == true

    /** Coin labels are filed by address, for every account on this phone: gone with the last one watching it
     *  (iOS 7d1617b9, audit 2026-12-04 L12). */
    private fun forgetLabels(wallet: MultisigWallet) {
        scope.launch {
            // one that can't be read may be watching it
            val others = prefs.all.filterKeys { it.startsWith(WALLETS_KEY) }.values.flatMap { MultisigStorage.decodeWallets(it as? String) }
            if (others.any { it.group == wallet.group }) return@launch
            coldStorageManager.get().forgetUtxoLabels(addresses(wallet.places, wallet.group).keys)
        }
    }

    val nextLabel: String
        get() = (currentWallets().size + 1).let { multisigText(R.string.msig345_multisig_n, "Multisig $it", it) }

    /** The same keys and signatures needed are the same wallet: adding it again only names it. */
    fun add(group: MultisigGroup, label: String, ownPosition: Int?, isAllMine: Boolean = false): MultisigWallet {
        syncAccount()
        val name = label.trim()
        val fallback = nextLabel
        val wallet = synchronized(lock) {
            val held = _wallets.value.firstOrNull { it.group == group }
            val next = (held ?: MultisigWallet(label = fallback, group = group, ownPosition = ownPosition)).let { wallet ->
                val named = if (name.isEmpty()) wallet else wallet.copy(label = name)
                when {
                    isAllMine -> named.withOwn(null).copy(isAllMine = true)
                    // as one signer now (iOS 7d1617b9, audit 2026-12-04 L16)
                    ownPosition != null -> named.withOwn(ownPosition).copy(isAllMine = false)
                    else -> named
                }
            }
            _wallets.value = if (held == null) _wallets.value + next else _wallets.value.map { if (it.id == held.id) next else it }
            saveWallets()
            next
        }
        watchedChanged()
        return wallet
    }

    /** Changes one wallet and saves it. [watchChanged] false when its watched addresses, its name and its
     *  alerts stay the same. */
    fun update(id: String, watchChanged: Boolean = true, change: (MultisigWallet) -> MultisigWallet) {
        syncAccount()
        val didChange = synchronized(lock) {
            val held = _wallets.value.firstOrNull { it.id == id } ?: return
            val next = change(held)
            if (next == held) return
            _wallets.value = _wallets.value.map { if (it.id == id) next else it }
            saveWallets()
            true
        }
        if (didChange && watchChanged) watchedChanged()
    }

    /** Stops watching it and drops its waiting spends. The Kaspa stays where it is, with its cosigners. */
    fun remove(id: String) {
        val removed = wallet(id)
        synchronized(lock) {
            refreshes.remove(id)?.cancel()
            _wallets.value = _wallets.value.filterNot { it.id == id }
            _spends.value = _spends.value.filterNot { it.walletId == id }
            _balances.value = _balances.value - id
            coins.remove(id)
            saveWallets()
            saveSpends()
            saveBalances()
        }
        watchedChanged()
        removed?.let(::forgetLabels)
    }

    /** Keys of this person's, copied for whoever is making a wallet: when that wallet comes back, K knows
     *  which of its keys is theirs. The last one is the newest. */
    fun rememberOwnKey(kpub: String) {
        syncAccount()
        synchronized(lock) {
            val keys = MultisigStorage.decodeStrings(saved(OWN_KEYS_KEY))
            save(OWN_KEYS_KEY, MultisigStorage.encodeStrings(keys - kpub + kpub))
        }
    }

    val newestOwnKey: String? get() = ownKeys().lastOrNull()

    fun ownKey(group: MultisigGroup): String? = ownKeys().let { own -> group.kpubs.firstOrNull { it in own } }
    fun isOwnKey(kpub: String): Boolean = kpub in ownKeys()

    private fun ownKeys(): List<String> {
        syncAccount()
        return synchronized(lock) { MultisigStorage.decodeStrings(saved(OWN_KEYS_KEY)) }
    }

    /** Keeps the wallet being put together; null once it's made or started over. */
    fun setDraft(draft: MultisigDraft?) {
        syncAccount()
        synchronized(lock) {
            val owner = account ?: return
            if (draft == _draft.value) return
            _draft.value = draft
            if (draft != null) save(DRAFT_KEY, MultisigStorage.encodeDraft(draft)) else prefs.edit().remove(DRAFT_KEY + owner).apply()
        }
    }

    // What became of one

    /**
     * Whether a transaction still can be sent, has been (by any cosigner), or lost its coins to another
     * one. [Fate.OPEN] when nothing could be asked: it's checked again before anything is sent. One check
     * at a time for each.
     */
    suspend fun fate(transaction: MultisigTransaction): Fate {
        val owner = syncAccount()
        val txId = transaction.txId
        val task = synchronized(lock) {
            val known = fates[txId]
            if (known != null) {
                val holdsFor = when (known.first) {
                    Fate.SENT -> Long.MAX_VALUE
                    // the REST API can be behind for a little while; after that it's settled enough to ask rarely
                    Fate.SPENT -> 600_000L
                    Fate.OPEN -> 20_000L
                }
                if (System.currentTimeMillis() - known.second < holdsFor) return known.first
            }
            fateTasks[txId] ?: scope.async(start = CoroutineStart.LAZY) {
                val fate = readFate(transaction, txId)
                synchronized(lock) {
                    if (account == owner) {
                        fateTasks.remove(txId)
                        fates[txId] = fate to System.currentTimeMillis()
                    }
                }
                fate
            }.also { fateTasks[txId] = it }
        }
        return try {
            task.await()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Fate.OPEN
        } catch (e: Exception) {
            synchronized(lock) { if (fateTasks[txId] === task) fateTasks.remove(txId) }
            Fate.OPEN
        }
    }

    private suspend fun readFate(transaction: MultisigTransaction, txId: String): Fate = try {
        coinsAreThere(transaction)
        Fate.OPEN
    } catch (e: MultisigException) {
        if (e.failure != Failure.COINS_GONE) Fate.OPEN else {
            // its coins go a few seconds before the REST API has it
            var fate = Fate.SPENT
            for (attempt in 0 until 6) {
                if (attempt > 0) delay(2_000L)
                if (namesRegistry.get().isAccepted(txId)) {
                    fate = Fate.SENT
                    break
                }
            }
            fate
        }
    }

    /** One a cosigner has sent: nothing more to wait for. */
    fun drop(transaction: MultisigTransaction, id: String) {
        syncAccount()
        val same = spends(id).filter { readSpend(it, transaction.group)?.isSameTransaction(transaction) == true }.map { it.id }.toSet()
        if (same.isEmpty()) return
        synchronized(lock) {
            _spends.value = _spends.value.filterNot { it.id in same }
            saveSpends()
        }
    }

    // What it holds

    /** A wallet's coins from the last read; null before it. */
    fun coins(id: String): List<MultisigTransaction.Coin>? = synchronized(lock) { coins[id] }

    /**
     * Reads every watched address's coins. Every ten minutes, and whenever [deep], each branch's history is
     * read first until 20 in a row were never used, so what other signers used (and all a wallet brought
     * back from its descriptor holds) is found (audit 2026-12-03 H2). False when that couldn't be read.
     */
    suspend fun refresh(id: String, deep: Boolean = false): Boolean {
        syncAccount()
        synchronized(lock) { refreshes[id] }?.let { running ->
            val answered = answer(running)
            // a deep one may have been asked for while a quick one ran
            val readAt = synchronized(lock) { historyReadAt[id] }
            if (!deep || (readAt != null && System.currentTimeMillis() - readAt <= 5_000L)) return answered
        }
        val task = synchronized(lock) {
            if (deep) historyReadAt.remove(id)
            refreshes[id] ?: scope.async(start = CoroutineStart.LAZY) { readCoins(id) }.also { made ->
                refreshes[id] = made
                made.invokeOnCompletion { synchronized(lock) { if (refreshes[id] === made) refreshes.remove(id) } }
            }
        }
        return answer(task)
    }

    private suspend fun answer(task: Deferred<Boolean>): Boolean = try {
        task.await()
    } catch (e: CancellationException) {
        // the read was stopped (another account), not the one asking
        currentCoroutineContext().ensureActive()
        false
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read a multisig wallet: ${e.message}")
        false
    }

    private suspend fun readCoins(id: String): Boolean {
        val owner = syncAccount()
        val readAt = synchronized(lock) { historyReadAt[id] }
        if (readAt == null || System.currentTimeMillis() - readAt > 600_000L) readHistory(id)
        currentCoroutineContext().ensureActive()
        if (syncAccount() != owner) return false
        // Coins past the last address used are read and counted, but a node's word alone never moves an
        // address on: change sent that far ahead wouldn't be found by the other signers, or after a restore.
        var seen = emptyList<MultisigPlace>()
        // each pass can only widen a branch
        repeat(10) {
            val wallet = wallet(id) ?: return false
            val reading = wallet.withUsed(seen)
            val places = reading.places
            val byAddress = addresses(places, wallet.group)
            // a node may leave the address off a coin (iOS 03fbc59c, audit 2026-12-26)
            val utxos = com.kachat.app.services.covenants.UtxosByAddress.filled(
                utxosOf(byAddress.keys.toList()) ?: return false, asked = byAddress.keys,
            )
            currentCoroutineContext().ensureActive()
            if (syncAccount() != owner) return false
            val found = utxos.mapNotNull { utxo ->
                byAddress[utxo.address.lowercase()]?.let { MultisigTransaction.Coin(utxo, it) }
            }
            // nothing found and its history never read: not known to be empty
            if (found.isEmpty() && !wallet.historyWasRead) return false
            val stillHere = synchronized(lock) {
                if (account != owner || _wallets.value.none { it.id == id }) return@synchronized false
                coins[id] = found
                _balances.value = _balances.value + (id to MultisigTransaction.sum(found) { it.utxo.utxoEntry.amount })
                saveBalances()
                true
            }
            if (!stillHere) return false
            for (coin in found) runCatching { wallet.group.address(coin.place) }.getOrNull()?.let(walletManager::markAddressUsed)
            val used = found.map { it.place }.distinct()
            noteUsed(id, wallet, used)
            currentCoroutineContext().ensureActive()
            if (syncAccount() != owner) return false
            if (reading.withUsed(used).highest == reading.highest) {
                noteGone(id, places.toSet(), found.mapTo(HashSet()) { MultisigTransaction.outpointKey(it.utxo) })
                return true
            }
            seen = seen + used
        }
        return true
    }

    /** Moves the last address used on to those of [used] the chain's history has too. Unread, they're asked
     *  about again with the next read. */
    private suspend fun noteUsed(id: String, wallet: MultisigWallet, used: List<MultisigPlace>) {
        val new = used.filter { it.index > (wallet.highest[it.branchKey] ?: -1) }
        if (new.isEmpty()) return
        val owner = syncAccount()
        val byAddress = addresses(new, wallet.group)
        val active = addressActivityService.lastActivity(byAddress.keys.toList()) ?: return
        if (syncAccount() != owner) return
        update(id) { it.withUsed(active.keys.mapNotNull { address -> byAddress[address.lowercase()] }) }
    }

    private suspend fun addresses(places: List<MultisigPlace>, group: MultisigGroup): Map<String, MultisigPlace> = withContext(Dispatchers.Default) {
        val result = HashMap<String, MultisigPlace>(places.size * 2)
        for (place in places) {
            ensureActive()
            runCatching { group.address(place) }.getOrNull()?.let { result[it] = place }
        }
        result
    }

    /** Widens every branch to 20 past the last address the chain has ever seen used. */
    private suspend fun readHistory(id: String) {
        val owner = syncAccount()
        val asked = HashSet<MultisigPlace>()
        for (pass in 0 until 50) {
            val wallet = wallet(id) ?: return
            // those at or below the last used say nothing new
            val places = wallet.places.filter { place -> place !in asked && (wallet.highest[place.branchKey]?.let { place.index > it } ?: true) }
            if (places.isEmpty()) break
            val byAddress = addresses(places, wallet.group)
            val used = addressActivityService.lastActivity(byAddress.keys.toList()) ?: return
            currentCoroutineContext().ensureActive()
            if (syncAccount() != owner || wallet(id) == null) return
            asked += places
            // an address can receive and be sent from again between two looks (iOS 7d1617b9, audit 2026-12-04 M17)
            used.keys.forEach { walletManager.markAddressUsed(it.lowercase()) }
            update(id) { it.withUsed(used.keys.mapNotNull { address -> byAddress[address.lowercase()] }) }
        }
        synchronized(lock) { if (account == owner) historyReadAt[id] = System.currentTimeMillis() }
        update(id, watchChanged = false) { it.copy(historyWasRead = true) }
    }

    /** Every coin at [addresses]: a node, asked twice. Null when none answers: the REST API alone can't say what's there,
     *  so nothing is stored from it, nor any spend called sent or its coins gone (iOS 7d3fc478 `readCoins`,
     *  `coinsAreThere`, audit 2026-12-08-4 L23, 2026-12-08-5 L29). */
    private suspend fun utxosOf(addresses: List<String>): List<UtxoEntry>? = withContext(Dispatchers.IO) {
        if (addresses.isEmpty()) return@withContext emptyList()
        repeat(2) {
            try {
                return@withContext nodePoolManager.getUtxosByAddressesFromNode(addresses)
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "Node coin read timed out")
                // the second time on a fresh connection: this one may have died silently
                nodePoolManager.refreshBroadcastConnection()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Node coin read failed: ${e.message}")
                if (nodePoolManager.isTransportFailure(e)) nodePoolManager.refreshBroadcastConnection()
            }
        }
        null
    }

    /**
     * A request made somewhere else: refused ([Failure.CHANGE_OUT_OF_REACH]) when it sends this wallet's own
     * Kaspa further ahead than every signer's K looks, once this phone has read how far the wallet really
     * is (audit 2026-12-03 H3).
     */
    suspend fun checkReach(transaction: MultisigTransaction, id: String) {
        val own = transaction.outputs.mapNotNull { it.place }
        fun isFine(): Boolean = wallet(id)?.let { wallet -> own.all { wallet.isWithinReach(it) } } ?: true
        if (isFine()) return
        if (!refresh(id, deep = true)) throw MultisigException(Failure.UNREADABLE)
        if (isFine()) return
        // coins without the history behind them don't say how far it really is
        if (synchronized(lock) { historyReadAt[id] } == null) throw MultisigException(Failure.UNREADABLE)
        if (!isFine()) throw MultisigException(Failure.CHANGE_OUT_OF_REACH)
    }

    private fun noteGone(id: String, watched: Set<MultisigPlace>, held: Set<String>) {
        val group = wallet(id)?.group ?: return
        val states = spends(id).associate { spend ->
            spend.id to readSpend(spend, group)?.inputs.orEmpty().any { it.place in watched && it.outpoint !in held }
        }
        synchronized(lock) {
            val now = (_gone.value - states.filterValues { !it }.keys) + states.filterValues { it }.keys
            if (now != _gone.value) _gone.value = now
        }
    }

    /** What one address of a wallet holds, in sompi, from the last read. */
    fun balance(place: MultisigPlace, id: String): Long =
        MultisigTransaction.sum(coins(id).orEmpty().filter { it.place == place }) { it.utxo.utxoEntry.amount }

    /** Its history has been read since K opened: an address handed out before that could have been used
     *  already (iOS 7d1617b9, audit 2026-12-04 M19). */
    suspend fun isReadyToAdd(id: String): Boolean {
        fun wasRead() = synchronized(lock) { historyReadAt[id] != null }
        if (wasRead()) return true
        refresh(id, deep = true)
        return wasRead()
    }

    /** Puts the next receive address on the list ([MultisigWallet.nextReceive]); null when there's none. */
    fun addAddress(id: String): MultisigPlace? {
        var added: MultisigPlace? = null
        update(id) { wallet ->
            val index = wallet.nextReceive ?: return@update wallet
            added = MultisigPlace(wallet.branch, MultisigPlace.RECEIVE, index)
            wallet.revealing(index)
        }
        return added
    }

    /** Every address watched: what stays inside the wallet in an address's history. */
    suspend fun ownAddresses(id: String): Set<String> = wallet(id)?.let { addresses(it.places, it.group).keys }.orEmpty()

    /** "Multisig 1 · Address #2" when one address pays it all, else just the wallet. */
    fun sourceName(transaction: MultisigTransaction, id: String): String {
        val wallet = wallet(id) ?: return ""
        val place = transaction.inputs.map { it.place }.distinct().singleOrNull() ?: return wallet.label
        return "${wallet.label} · ${wallet.name(place)}"
    }

    // Sending

    /** Coins a spend may use: none a send has just spent, no mining reward too young, none carrying a token. */
    private suspend fun spendable(id: String, from: MultisigPlace?): List<MultisigTransaction.Coin> {
        val never = synchronized(lock) { historyReadAt[id] == null }
        if (!refresh(id, deep = never)) throw MultisigException(Failure.UNREADABLE)
        val all = synchronized(lock) { coins[id] } ?: throw MultisigException(Failure.UNREADABLE)
        val free = all.filter {
            (from == null || it.place == from) && it.utxo.utxoEntry.coldPlainSpendable && !OutpointReservations.shared.isReserved(it.utxo.outpoint)
        }
        if (free.none { it.utxo.utxoEntry.isCoinbase }) return free
        // without the score no mining reward, as Cold Storage's sends: a KSPT signed with one the node then refuses costs
        // a signing round (iOS 1c54aa68, audit 2026-12-10 L10)
        val score = virtualDaaScore()
        val kept = ColdStorageSendEngine.matureForSigning(free.map { it.utxo }, score).toSet()
        return free.filter { it.utxo in kept }
    }

    private suspend fun virtualDaaScore(): Long? = try {
        withContext(Dispatchers.IO) { nodePoolManager.getBroadcastConnection().getBlockDagInfo().virtualDaaScore }
    } catch (e: TimeoutCancellationException) {
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Couldn't read the virtual DAA score: ${e.message}")
        null
    }

    /** The coins of this wallet's spends still waiting for signatures. */
    private fun coinsWaiting(id: String): Set<String> {
        val group = wallet(id)?.group ?: return emptySet()
        return spends(id).filter { it.id !in _gone.value }.flatMapTo(HashSet()) { spend ->
            readSpend(spend, group)?.inputs.orEmpty().map { it.outpoint }
        }
    }

    /** It uses a coin of a spend still waiting: once one of the two is sent, the other can't be. */
    fun replacesWaiting(transaction: MultisigTransaction, id: String): Boolean {
        val waiting = coinsWaiting(id)
        return transaction.inputs.any { it.outpoint in waiting }
    }

    private fun ordered(coins: List<MultisigTransaction.Coin>, id: String): List<MultisigTransaction.Coin> = orderedCoins(
        coins, waiting = coinsWaiting(id),
        lead = UnknownOutcomeOutpoints.shared.leading(coins.map { it.utxo }),
    )

    /** The most one spend can send to [address], in sompi, at [rate] sompi per gram, [from] one of its
     *  addresses or from them all. Throws [MultisigException]. */
    suspend fun maxAmount(id: String, from: MultisigPlace?, address: String, rate: Long): Long = withContext(Dispatchers.Default) {
        val wallet = wallet(id) ?: return@withContext 0L
        val taken = ordered(spendable(id, from), id).take(maxCoins(wallet.group))
        if (taken.isEmpty()) throw MultisigException(Failure.NO_COINS)
        val total = MultisigTransaction.sum(taken) { it.utxo.utxoEntry.amount }
        val script = runCatching { KaspaAddress.getScriptPublicKey(address).length / 2 }.getOrDefault(35)
        val computeFee = fee(wallet.group, coins = taken.size, outputs = listOf(script), rate = rate)
        if (total <= computeFee) return@withContext 0L
        // priced on storage mass too, as a node judges it (iOS 953af3a1, audit 2026-12-21 L-Cold)
        val fee = fee(
            wallet.group, coins = taken.size, outputs = listOf(script), rate = rate,
            storageMass = KaspaMass.storageMass(taken.map { it.utxo.utxoEntry.amount }, listOf(total - computeFee)),
        )
        if (total > fee) total - fee else 0L
    }

    /**
     * Builds a spend to [address], [from] one of its addresses or from them all, its change to a fresh
     * address of the wallet. Nothing is signed or sent, and nothing is used up: the change address is taken
     * when the spend is kept ([keep]). Throws [MultisigException], or an IllegalArgument/IllegalState exception for `UserFacingError`.
     */
    suspend fun build(id: String, from: MultisigPlace?, address: String, amount: Long, rate: Long): MultisigTransaction = withContext(Dispatchers.Default) {
        if (wallet(id) == null || amount <= 0L) throw MultisigException(Failure.UNREADABLE)
        val recipient = address.trim().lowercase()
        if (!KaspaAddress.isValidOnActiveNetwork(address.trim())) throw IllegalArgumentException(MultisigTransaction.INVALID_ADDRESS_MESSAGE)
        val script = KaspaAddress.getScriptPublicKey(recipient).length / 2
        val available = ordered(spendable(id, from), id)
        if (available.isEmpty()) throw MultisigException(Failure.NO_COINS)
        // after the read: it may have moved the addresses on
        val wallet = wallet(id) ?: throw MultisigException(Failure.UNREADABLE)
        val group = wallet.group
        val choice = chooseCoinsPriced(available.map { it.utxo.utxoEntry.amount }, amount, maxCoins(group)) { count, withChange, storageMass ->
            fee(group, coins = count, outputs = if (withChange) listOf(script, 35) else listOf(script), rate = rate, storageMass = storageMass)
        }
        val outputs = ArrayList<MultisigTransaction.NewOutput>()
        // a recipient that is this wallet's own address (moving coins inside it) is marked for KasSigner as change is
        outputs += MultisigTransaction.NewOutput(
            recipient, amount, wallet.places.firstOrNull { place -> runCatching { group.address(place) }.getOrNull() == recipient },
        )
        if (choice.change > 0L) {
            val place = MultisigPlace(wallet.branch, MultisigPlace.CHANGE, wallet.changeIndex)
            outputs += MultisigTransaction.NewOutput(group.address(place), choice.change, place)
        }
        MultisigTransaction.build(group, available.take(choice.count), outputs)
    }

    /** Whether every coin of a transaction is still there, at the amount it says: one made on another
     *  phone, or signed days later. Throws [Failure.UNREADABLE] or [Failure.COINS_GONE]. */
    suspend fun coinsAreThere(transaction: MultisigTransaction) {
        val utxos = utxosOf(transaction.inputs.map { it.address }.distinct()) ?: throw MultisigException(Failure.UNREADABLE)
        val amounts = utxos.associate { MultisigTransaction.outpointKey(it) to it.utxoEntry.amount }
        if (transaction.inputs.any { amounts[it.outpoint] != it.amount }) throw MultisigException(Failure.COINS_GONE)
    }

    // Waiting for signatures

    /** A wallet's waiting spends, the newest first. */
    fun spends(id: String): List<MultisigSpend> = _spends.value.filter { it.walletId == id }.sortedByDescending { it.createdAt }

    /** A waiting spend read against its wallet, worked through once; null when it can't be. */
    fun transaction(spend: MultisigSpend): MultisigTransaction? = wallet(spend.walletId)?.let { readSpend(spend, it.group) }

    private fun readSpend(spend: MultisigSpend, group: MultisigGroup): MultisigTransaction? = MultisigSpendReader.read(spend, group)

    private fun base64(transaction: MultisigTransaction): String = Base64.getEncoder().encodeToString(transaction.kspt())

    /** Keeps a spend, or adds to the one already here for the same transaction. */
    fun keep(transaction: MultisigTransaction, id: String, recipientName: String? = null): MultisigSpend =
        synchronized(merging) { keepNow(transaction, id, recipientName) }

    private fun keepNow(transaction: MultisigTransaction, id: String, recipientName: String?): MultisigSpend {
        syncAccount()
        for (spend in spends(id)) {
            val held = readSpend(spend, transaction.group) ?: continue
            if (!held.isSameTransaction(transaction)) continue
            val merged = runCatching { held.adding(transaction) }.getOrDefault(held)
            return replaced(spend, merged) ?: spend
        }
        val spend = MultisigSpend(walletId = id, ksptBase64 = base64(transaction), recipientName = recipientName)
        synchronized(lock) {
            // never into another account's list
            if (_wallets.value.none { it.id == id }) throw MultisigException(Failure.UNREADABLE)
            _spends.value = _spends.value + spend
            saveSpends()
        }
        // its change address is taken now (audit 2026-12-03 H3): a Review opened and closed uses up nothing
        update(id) { wallet ->
            val taken = transaction.outputs.mapNotNull { it.place }
                .filter { it.cosigner == wallet.branch && it.chain == MultisigPlace.CHANGE && wallet.isWithinReach(it) }
                .maxOfOrNull { it.index + 1 } ?: return@update wallet
            wallet.copy(nextChange = maxOf(wallet.nextChange, taken))
        }
        return spend
    }

    /** A waiting spend with a reply's signatures in it (`held.adding(reply)`). */
    fun replace(spend: MultisigSpend, transaction: MultisigTransaction) {
        syncAccount()
        synchronized(merging) {
            // with any signature that landed since [spend] was read
            val held = _spends.value.firstOrNull { it.id == spend.id } ?: return
            val now = if (held.ksptBase64 == spend.ksptBase64) null else readSpend(held, transaction.group)
            replaced(held, if (now == null) transaction else runCatching { transaction.adding(now) }.getOrDefault(transaction))
        }
    }

    private fun replaced(spend: MultisigSpend, transaction: MultisigTransaction): MultisigSpend? {
        val kspt = base64(transaction)
        return synchronized(lock) {
            val held = _spends.value.firstOrNull { it.id == spend.id } ?: return null
            val next = held.copy(ksptBase64 = kspt)
            _spends.value = _spends.value.map { if (it.id == spend.id) next else it }
            saveSpends()
            next
        }
    }

    fun delete(spend: MultisigSpend) {
        syncAccount()
        synchronized(lock) {
            _spends.value = _spends.value.filterNot { it.id == spend.id }
            saveSpends()
        }
    }

    /**
     * Sends a spend with all its signatures and returns its transaction id. It stays in the list unless the
     * network took it. Runs to its end whatever happens to the screen that asked. Throws [MultisigException],
     * [com.kachat.app.util.MultisigTransactionException] or what the submit threw (for `UserFacingError`).
     */
    suspend fun send(spend: MultisigSpend): String = scope.async { sendNow(spend) }.await()

    private suspend fun sendNow(spend: MultisigSpend): String {
        // the account whose list the spend is in, whatever is active when the answer comes (audit 2026-12-07 L16)
        val owner = syncAccount()
        val wallet = wallet(spend.walletId) ?: throw MultisigException(Failure.UNREADABLE)
        // read from the signed bytes, never a copy a screen holds: the read is kept by those bytes (iOS 1c54aa68
        // `transaction(of:group:)`, audit 2026-12-10-2 L11); one that doesn't read is read again here for its reason
        val transaction = readSpend(spend, wallet.group) ?: MultisigTransaction.read(spend.kspt, wallet.group)
        val finished = transaction.finished()
        try {
            coinsAreThere(transaction)
        } catch (e: MultisigException) {
            if (e.failure != Failure.COINS_GONE) throw e
            // another signer, or an earlier try that said it didn't know, may have sent this very transaction
            // (audit 2026-12-03 M1)
            synchronized(lock) { fates.remove(transaction.txId) }
            if (fate(transaction) != Fate.SENT) throw e
            return finishSent(spend, transaction.txId, owner)
        }
        val txId = withContext(Dispatchers.IO) {
            nodePoolManager.submitConfirmingKnown(
                transaction = finished,
                rest = networkService.kaspaRestApi.value,
                // only a send that moves money out
                rememberUnknownOutcome = transaction.payments.isNotEmpty(),
            ) {
                // never left in a node's orphan pool
                nodePoolManager.submitReconnectingOnce(finished, escalateOrphan = false)
            }
        }
        finishSent(spend, transaction.txId, owner)
        return txId
    }

    /** Takes a sent spend off [owner]'s list: the loaded one when that account is still active, else its
     *  saved list, so it never stays "waiting" there until the fate poll (audit 2026-12-07 L16). */
    private fun finishSent(spend: MultisigSpend, txId: String, owner: String?): String {
        syncAccount()
        if (owner == null) return txId
        val isActive = synchronized(lock) {
            if (owner == account) {
                _spends.value = _spends.value.filterNot { it.id == spend.id }
                saveSpends()
                fates[txId] = Fate.SENT to System.currentTimeMillis()
                true
            } else {
                // an account switched to meanwhile has its own list: never touched
                val saved = try {
                    prefs.getString(SPENDS_KEY + owner, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Couldn't read another account's multisig spends: ${e.javaClass.simpleName}")
                    null
                }
                withoutSpend(saved, spend.id)?.let { prefs.edit().putString(SPENDS_KEY + owner, it).apply() }
                false
            }
        }
        // the notifier marks into the active account's list
        if (isActive) addressActivityNotifier.get().markOwnTransaction(txId)
        return txId
    }

    companion object {
        private const val TAG = "MultisigManager"
        private const val SECURE_PREFS_NAME = "multisig_secure_prefs"
        private const val WALLETS_KEY = "kachat_multisig_wallets_"
        private const val SPENDS_KEY = "kachat_multisig_spends_"
        private const val BALANCES_KEY = "kachat_multisig_balances_"
        private const val OWN_KEYS_KEY = "kachat_multisig_own_keys_"
        private const val DRAFT_KEY = "kachat_multisig_draft_"

        /** A KasSigner signs for mainnet alone. */
        val isAvailable: Boolean get() = !KaspaNetwork.isTestnet

        /** The most coins one spend takes: KasSigner's own limit, and a request that fits 64 of K's codes
         *  (the most a unit reads) with every cosigner's signature in it. */
        internal fun maxCoins(group: MultisigGroup): Int {
            val signedInput = 94 + group.redeemLength + 66 * group.total + 14
            return minOf(KsptCodec.MAX_INPUTS_V6, 7_500 / signedInput)
        }

        /** What a spend of [coins] to [outputs] pays at [rate]: a gram over its worked-out mass, priced, so a
         *  gram the estimate misses never makes the node refuse a fully signed spend (audit 2026-12-07 L13; one
         *  gram at the rate as iOS 65001a63, not the hot wallet's flat 3 sompi). Max and build both price with this.
         *  [storageMass]: the spend's storage mass when known; the fee is for the larger of the two masses, as a node
         *  judges it (iOS 953af3a1, audit 2026-12-21 L-Cold: on compute mass alone a small send from a big coin waited hours). */
        internal fun fee(group: MultisigGroup, coins: Int, outputs: List<Int>, rate: Long, storageMass: Long = 0L): Long {
            val compute = KaspaMass.calculateMass(
                numInputs = coins, outputScriptLens = outputs, payloadSize = 0,
                sigOpCountPerInput = group.total, sigScriptLens = List(coins) { group.signatureScriptLength.toLong() },
            )
            return KaspaMass.calculateFee(maxOf(compute, storageMass) + 1, rate)
        }

        /** Every address [wallets] watch, to the id of the first of them watching it (what [walletWatching]
         *  finds). [check] runs between addresses, to stop a stale pass. */
        internal fun addressOwners(wallets: List<MultisigWallet>, check: () -> Unit = {}): Map<String, String> {
            val owners = HashMap<String, String>()
            for (wallet in wallets) {
                for (place in wallet.places) {
                    check()
                    runCatching { wallet.group.address(place) }.getOrNull()?.let { owners.putIfAbsent(it, wallet.id) }
                }
            }
            return owners
        }

        /** A saved spends list without the spend [id]; null when there's nothing to write: none saved, one
         *  that can't be read, or [id] not in it (so an unreadable list is never written over). */
        internal fun withoutSpend(saved: String?, id: String): String? {
            // entry by entry, unreadable ones kept as they were (iOS 1c54aa68, audit 2026-12-10-2 M4)
            val read = com.kachat.app.util.SavedJsonList.read(saved ?: return null) { MultisigStorage.decodeSpend(it.asJsonObject) }
            if (read.notAList || read.items.none { it.id == id }) return null
            return com.kachat.app.util.SavedJsonList.keeping(MultisigStorage.encodeSpends(read.items.filterNot { it.id == id }), read.unreadable)
        }

        /** Largest first, those of waiting spends last (audit 2026-12-03 L1); before all, a coin of a send
         *  that may still land (so at most one of the two can). */
        internal fun orderedCoins(coins: List<MultisigTransaction.Coin>, waiting: Set<String>, lead: String?): List<MultisigTransaction.Coin> {
            fun key(coin: MultisigTransaction.Coin) = MultisigTransaction.outpointKey(coin.utxo)
            val largest = coins.sortedByDescending { it.utxo.utxoEntry.amount }
            val sorted = largest.filter { key(it) !in waiting } + largest.filter { key(it) in waiting }
            val first = lead?.let { l -> sorted.firstOrNull { key(it) == l.lowercase() } } ?: return sorted
            return listOf(first) + sorted.filter { it !== first }
        }

        /** The first [count] coins, and what comes back to the wallet (0: no change output). */
        internal data class Choice(val count: Int, val change: Long)

        /** How many of [amounts] (in the order they're spent) a send of [amount] takes; throws when no set
         *  can send it. [fee] prices a count of coins, with a change output or without. */
        internal fun chooseCoins(amounts: List<Long>, amount: Long, limit: Int, fee: (count: Int, withChange: Boolean) -> Long): Choice =
            chooseCoinsPriced(amounts, amount, limit) { count, withChange, _ -> fee(count, withChange) }

        /** [chooseCoins] with [fee] priced on a storage mass too (0: compute mass alone), as the build prices it (iOS
         *  953af3a1, audit 2026-12-21 L-Cold). */
        internal fun chooseCoinsPriced(
            amounts: List<Long>,
            amount: Long,
            limit: Int,
            fee: (count: Int, withChange: Boolean, storageMass: Long) -> Long,
        ): Choice {
            val taken = ArrayList<Long>()
            var total = 0L
            for (coin in amounts.take(limit)) {
                taken += coin
                total = UtxoMath.add(total, coin)
                if (total < amount) continue
                val bare = fee(taken.size, false, KaspaMass.storageMass(taken, listOf(amount)))
                var withChange = fee(taken.size, true, 0L)
                if (total - amount < bare) continue
                val left = total - amount
                // priced on storage mass too, the change being what's left after the fee (iOS 953af3a1, audit 2026-12-21 L-Cold)
                for (pass in 0 until 4) {
                    if (left <= withChange) break
                    val priced = fee(taken.size, true, KaspaMass.storageMass(taken, listOf(amount, left - withChange)))
                    if (priced <= withChange) break
                    withChange = priced
                }
                // Change that can stand as an output of its own stays in the wallet; a remainder too small
                // for one goes to the fee, up to the amount other sends allow. In between, another coin is
                // added. And the fee covers the change it ends with, or the loop stopped short: then another
                // coin (iOS 953af3a1 review).
                val covers = left > withChange &&
                    fee(taken.size, true, KaspaMass.storageMass(taken, listOf(amount, left - withChange))) <= withChange
                if (covers && KaspaMass.fitsStorageMass(taken, listOf(amount, left - withChange))) {
                    return Choice(taken.size, left - withChange)
                }
                if (left - bare <= KaspaUtxoSelector.MAX_FOLDED_CHANGE_SOMPI && KaspaMass.fitsStorageMass(taken, listOf(amount))) {
                    return Choice(taken.size, 0L)
                }
            }
            val needed = fee(taken.size, false, 0L)
            if (total >= amount && total - amount >= needed) throw IllegalStateException(KaspaUtxoSelector.SMALL_SEND_MASS_MESSAGE)
            val everything = MultisigTransaction.sum(amounts) { it }
            throw MultisigException(if (amounts.size > limit && everything > amount) Failure.TOO_MANY_COINS else Failure.NOT_ENOUGH)
        }
    }
}

/** What stopped a multisig wallet's read or send; [message] is the localized reason. */
class MultisigException(val failure: MultisigManager.Failure) : IllegalStateException() {
    override val message: String get() = multisigText(failure.text, failure.name)
}
