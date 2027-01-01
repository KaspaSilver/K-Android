package com.kachat.app.services

import android.content.Context
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.kachat.app.R
import com.kachat.app.models.WalletSourceFamily
import com.kachat.app.services.covenants.CovenantNetwork
import com.kachat.app.services.covenants.QuietReceives
import com.kachat.app.services.covenants.UtxosByAddress
import com.kachat.app.services.covenants.VaultException
import com.kachat.app.services.covenants.VaultPlan
import com.kachat.app.services.covenants.WaitingPeriod
import com.kachat.app.services.covenants.WaitingPeriodManager
import com.kachat.app.services.covenants.coinName
import com.kachat.app.services.covenants.covenantText
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.KaspaUtxoSelector
import com.kachat.app.util.MultiSendPlan
import com.kachat.app.util.MultiSendPlanner
import com.kachat.app.util.MultiSendSource
import com.kachat.app.util.UtxoMath
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.DeterministicKey
import org.bitcoinj.crypto.HDKeyDerivation
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

// The Kaspa another wallet left on this seed's other addresses (iOS 79dc29e8 OtherWalletFunds.swift, 2026-12-28). K opens one
// address of m/44'/111111'/0'/0; Kaspium and others spread one seed over many of them and put every send's change on
// m/44'/111111'/0'/1, which K never looked at, so an import showed part of the balance or none of it. K finds that Kaspa once
// and offers to move it in. It's never part of the account: nothing watches those addresses, and none is offered as the
// Chatting Address.

/** What a seed holds on addresses that aren't K's (iOS `OtherWalletFunds`). */
data class OtherWalletFunds(
    @SerializedName("places") val places: List<Place>,
    /** The server that knows which addresses were used didn't answer, so there may be more than this: never taken for everything
     *  there is (iOS 38e3570e, audit 2026-12-28 M9). Not saved. */
    @Transient val isPartial: Boolean = false,
    /** Nobody could say about the ECDSA addresses: ones found before stay. Not saved. */
    @Transient val missedEcdsa: Boolean = false,
) {
    enum class Chain {
        @SerializedName("receive") RECEIVE,
        @SerializedName("change") CHANGE,

        /** KDX's older scheme: m/44'/972/0'/<chain>'/<i>'. */
        @SerializedName("legacyReceive") LEGACY_RECEIVE,
        @SerializedName("legacyChange") LEGACY_CHANGE,

        /** Kaspium's ECDSA wallets: the standard paths with the other kind of address. K can't sign for them, only say so. */
        @SerializedName("ecdsaReceive") ECDSA_RECEIVE,
        @SerializedName("ecdsaChange") ECDSA_CHANGE;

        val isEcdsa: Boolean get() = this == ECDSA_RECEIVE || this == ECDSA_CHANGE
        val isChange: Boolean get() = this == CHANGE || this == LEGACY_CHANGE || this == ECDSA_CHANGE
        val isLegacy: Boolean get() = this == LEGACY_RECEIVE || this == LEGACY_CHANGE
    }

    data class Place(
        @SerializedName("chain") val chain: Chain,
        @SerializedName("index") val index: Int,
        @SerializedName("address") val address: String,
        @SerializedName("sompi") val sompi: Long,
    )

    /** What K can move in; empty when it isn't worth it. */
    val movable: List<Place> get() = places.filter { !it.chain.isEcdsa }.takeIf { sum(it) > LEAST_SOMPI }.orEmpty()

    /** What only the other wallet can move; empty when it isn't worth saying. */
    val ecdsa: List<Place> get() = places.filter { it.chain.isEcdsa }.takeIf { sum(it) > LEAST_SOMPI }.orEmpty()

    /** Nothing in it to say anything about. */
    val isNothing: Boolean get() = movable.isEmpty() && ecdsa.isEmpty()

    fun without(address: String?): OtherWalletFunds =
        if (address == null) this else OtherWalletFunds(places.filterNot { KaspaNetwork.isSameAccount(it.address, address) })

    /** What to keep with [before], an earlier look's: only part of an answer never forgets what was found. */
    fun keeping(before: OtherWalletFunds?): OtherWalletFunds {
        if (!isPartial && !missedEcdsa) return this
        val seen = places.mapTo(HashSet()) { it.address }
        return OtherWalletFunds(places + before?.places.orEmpty().filter { it.address !in seen && (isPartial || it.chain.isEcdsa) })
    }

    companion object {
        /** Less than this isn't worth asking about: anyone can send a speck to an old address. */
        const val LEAST_SOMPI = 5_000_000L

        fun sum(places: List<Place>): Long = places.fold(0L) { total, place -> UtxoMath.addingSaturated(total, place.sompi) }

        fun amount(sompi: Long): String = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"
    }
}

/** Every key another wallet of the same words could have used. Private keys: kept for one search or one move, never longer. */
class OtherWalletKeys(seed: ByteArray) {
    private val nodes: Map<OtherWalletFunds.Chain, DeterministicKey>

    init {
        val purpose = child(HDKeyDerivation.createMasterPrivateKey(seed), 44, true)
        val standard = child(child(purpose, 111111, true), 0, true)
        // 972 isn't hardened, its chains and indexes are (as WalletManager's `identityBaseNode`)
        val legacy = child(child(purpose, 972, false), 0, true)
        val receive = child(standard, 0, false)
        val change = child(standard, 1, false)
        nodes = mapOf(
            OtherWalletFunds.Chain.RECEIVE to receive, OtherWalletFunds.Chain.CHANGE to change,
            OtherWalletFunds.Chain.ECDSA_RECEIVE to receive, OtherWalletFunds.Chain.ECDSA_CHANGE to change,
            OtherWalletFunds.Chain.LEGACY_RECEIVE to child(legacy, 0, true),
            OtherWalletFunds.Chain.LEGACY_CHANGE to child(legacy, 1, true),
        )
    }

    private fun child(parent: DeterministicKey, index: Int, hardened: Boolean) = HDKeyDerivation.deriveChildKey(parent, ChildNumber(index, hardened))

    private fun node(chain: OtherWalletFunds.Chain, index: Int): DeterministicKey? {
        if (index !in 0 until OtherWalletSearch.LIMIT) return null
        return child(nodes.getValue(chain), index, chain.isLegacy)
    }

    fun privateKey(chain: OtherWalletFunds.Chain, index: Int): ByteArray? = node(chain, index)?.privKeyBytes

    fun address(chain: OtherWalletFunds.Chain, index: Int, hrp: String = KaspaNetwork.hrp): String? {
        // 33 bytes, 02 or 03 first: ECDSA's address holds all of them, a regular one the last 32
        val publicKey = node(chain, index)?.pubKey?.takeIf { it.size == 33 } ?: return null
        return if (chain.isEcdsa) KaspaAddress.encode(hrp, 1, publicKey) else KaspaAddress.encode(hrp, 0, publicKey.copyOfRange(1, 33))
    }
}

/** Looks along every chain another wallet could have used (iOS `findOtherWalletFunds`' walk). Pure: checked by
 *  `OtherWalletFundsTest`. */
object OtherWalletSearch {
    /** Kaspium stops after 30 unused addresses in a row, so nothing of its can sit past that. */
    const val GAP = 30

    /** However a server answers, a chain ends here. */
    const val LIMIT = 1_000

    /** K's own import looks 100 deep on the receive chain, whatever the gaps. */
    val RECEIVE_FIRST: Int = WalletSourceFamily.KASPA_STANDARD.importSearchDepth.last + 1

    /** Which of some addresses were ever used; not [isWhole] when only a node said, which can't see one that's empty now. */
    data class Said(val used: Set<String>, val isWhole: Boolean = true)

    /** What a walk came to; [isPartial] and [missedEcdsa] as [OtherWalletFunds]'. */
    data class Found(val used: List<Used>, val isPartial: Boolean, val missedEcdsa: Boolean)

    data class Used(val chain: OtherWalletFunds.Chain, val index: Int, val address: String)

    private class Walk(var next: Int = 0, var lastUsed: Int = -1, var isOver: Boolean = false)

    /**
     * Every address ever used, each chain until 30 in a row never were. [usedOf]: which of some addresses were, null when nobody
     * says. Null when it couldn't be checked, which is never "nothing"; ECDSA's not answering ends only its chains.
     */
    suspend fun walk(addressOf: (OtherWalletFunds.Chain, Int) -> String?, usedOf: suspend (List<String>) -> Said?): Found? {
        val chains = OtherWalletFunds.Chain.entries
        val walks = chains.associateWith { Walk() }
        val used = ArrayList<Used>()
        var isPartial = false
        var missedEcdsa = false
        while (walks.values.any { !it.isOver }) {
            val window = ArrayList<Used>()
            for (chain in chains) {
                val walk = walks.getValue(chain)
                if (walk.isOver) continue
                val first = if (chain == OtherWalletFunds.Chain.RECEIVE) RECEIVE_FIRST else GAP
                val end = minOf(LIMIT, maxOf(first, walk.lastUsed + 1 + GAP))
                if (walk.next >= end) {
                    walk.isOver = true
                    continue
                }
                for (index in walk.next until end) window += Used(chain, index, addressOf(chain, index) ?: return null)
                walk.next = end
                coroutineContext.ensureActive()
            }
            if (window.isEmpty()) break
            // apart: a server that doesn't know ECDSA addresses mustn't lose the rest
            val (plain, ecdsa) = coroutineScope {
                val plain = async { usedOf(window.filter { !it.chain.isEcdsa }.map { it.address }) }
                val ecdsa = async { usedOf(window.filter { it.chain.isEcdsa }.map { it.address }) }
                plain.await() to ecdsa.await()
            }
            if (plain == null) return null
            if (!plain.isWhole || ecdsa?.isWhole == false) isPartial = true
            if (ecdsa == null && window.any { it.chain.isEcdsa }) missedEcdsa = true
            if (ecdsa == null) walks.forEach { (chain, walk) -> if (chain.isEcdsa) walk.isOver = true }
            for (one in window) {
                if (one.address !in (if (one.chain.isEcdsa) ecdsa?.used.orEmpty() else plain.used)) continue
                used += one
                // each chain's window is in order: the last one seen is the highest
                walks.getValue(one.chain).lastUsed = one.index
            }
        }
        return Found(used, isPartial, missedEcdsa)
    }
}

/** The transactions of a move, decided before the Review shows them (iOS `planOtherWalletMove`'s loop). Pure. */
object OtherWalletMove {
    data class Held(val address: String, val coin: UtxoEntry)

    /** A coin that costs more to spend than it holds stays (an input weighs about 1,118 grams). */
    fun coinCost(rate: Double): Long = (1_200 * maxOf(rate, KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM.toDouble())).toLong()

    /** The largest first, so whatever can't pay for a transaction of its own is the smallest of them. */
    fun worthMoving(grouped: Map<String, List<UtxoEntry>>, rate: Double): List<Held> {
        val cost = coinCost(rate)
        return grouped.flatMap { (address, held) -> held.filter { it.utxoEntry.amount > cost }.map { Held(address, it) } }
            .sortedWith(
                compareByDescending<Held> { it.coin.utxoEntry.amount }
                    .thenByDescending { it.coin.outpoint.transactionId }
                    .thenByDescending { it.coin.outpoint.index },
            )
    }

    /** As many sends as it takes, all to one address, each with at most as many coins as a transaction can carry. */
    fun sends(coins: List<Held>, recipientScriptLen: Int, rate: Double): List<MultiSendPlan> {
        val out = ArrayList<MultiSendPlan>()
        for (batch in coins.chunked(KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION)) {
            val sources = batch.groupBy { it.address }.map { (address, held) ->
                MultiSendSource(address = address, isQuantum = false, isChatting = false, coins = held.map { it.coin })
            }
            fun send(extra: Long): MultiSendPlan? =
                runCatching { MultiSendPlanner.plan(sources, amount = null, recipientScriptLen = recipientScriptLen, extraFeeSompi = extra) }.getOrNull()
            // too little to pay its own way: it stays, and so does all that's smaller
            val least = send(0L) ?: break
            val paid = least.estimate.networkFeeSompi
            val priced = WaitingPeriod.priced(paid, feeRate = rate, moving = UtxoMath.addingSaturated(least.amount, paid))
            out += if (priced > paid) send(priced - paid) ?: least else least
        }
        return out
    }
}

/**
 * What was found for the account signed in, kept on the phone so Manage Addresses shows it until it's moved, and whether to ask
 * about it: once after an import, and on every pull down of Wallet while there's any (iOS `OtherWalletFinder`).
 */
@Singleton
class OtherWalletFinder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val addressActivityService: AddressActivityService,
    private val nodePoolManager: NodePoolManager,
    private val network: CovenantNetwork,
    private val walletEngine: KaspaWalletEngine,
    private val vaults: dagger.Lazy<WaitingPeriodManager>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs by lazy { prefs(context) }
    private val gson = Gson()

    private val _found = MutableStateFlow<OtherWalletFunds?>(null)
    val found: StateFlow<OtherWalletFunds?> = _found.asStateFlow()

    private val _shouldAsk = MutableStateFlow(false)
    /** The question is wanted ([com.kachat.app.ui.screens.OtherWalletHost]). */
    val shouldAsk: StateFlow<Boolean> = _shouldAsk.asStateFlow()

    private var account: String? = null
    private var running: Pair<String, Deferred<OtherWalletFunds?>>? = null

    init {
        scope.launch { walletManager.signedInAddressFlow.collect { changedTo(signedIn()) } }
    }

    private fun signedIn(): String? = if (walletManager.isLoggedOut) null else walletManager.getActiveAccount()?.address

    private fun changedTo(owner: String?) {
        if (owner == account) return
        account = owner
        _shouldAsk.value = false
        _found.value = owner?.let { prefs.getString(foundKey(it), null) }
            ?.let { runCatching { gson.fromJson(it, OtherWalletFunds::class.java) }.getOrNull() }
            // a record this build can't read is as good as none
            ?.takeIf { funds -> @Suppress("SENSELESS_COMPARISON") (funds.places != null && funds.places.all { it != null && it.chain != null && it.address != null }) }
    }

    private fun note(said: OtherWalletFunds, owner: String) {
        if (account != owner) return
        // only part of the answer: what an earlier look found stays
        val funds = said.keeping(_found.value)
        prefs.edit().apply {
            if (funds.places.isEmpty()) remove(foundKey(owner)) else putString(foundKey(owner), gson.toJson(funds))
        }.apply()
        _found.value = funds.takeIf { it.places.isNotEmpty() }
        if (_found.value == null) _shouldAsk.value = false
    }

    /** Words were just imported: looked through now, or the next time K opens when this doesn't get through. */
    fun imported(owner: String) {
        prefs.edit().putBoolean(owedKey(owner), true).apply()
        scope.launch { look(asks = true) }
    }

    /** Owed until the account is another kind: nowhere to move it on a chat-only account (iOS 5.7 `owe`). */
    fun owe(owner: String) {
        prefs.edit().putBoolean(owedKey(owner), true).apply()
    }

    fun resumeOwedLook() {
        if (com.kachat.app.services.ChatOnly.isOn) return
        scope.launch {
            changedTo(signedIn())
            val owner = account ?: return@launch
            if (prefs.getBoolean(owedKey(owner), false)) look(asks = true)
        }
    }

    /** False when it couldn't be checked. [asks]: the question comes up for as long as there's anything there, on every pull down
     *  of Wallet, Not Now or not (owner, 2026-12-28). */
    suspend fun look(asks: Boolean): Boolean = withContext(Dispatchers.Main.immediate) {
        changedTo(signedIn())
        val owner = account ?: return@withContext false
        val task = running?.takeIf { it.first == owner }?.second ?: scope.async {
            val funds = try {
                val seed = seed() ?: return@async null
                find(seed)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "Couldn't look through the other addresses", e)
                null
            } ?: return@async null
            if (account != owner) return@async null
            note(funds, owner)
            funds
        }.also { running = owner to it }
        val went = task.await()
        if (running?.second === task) running = null
        if (went == null || account != owner) return@withContext false
        if (asks) {
            // part of an answer is still owed the rest
            if (!went.isPartial) prefs.edit().remove(owedKey(owner)).apply()
            if (_found.value?.isNothing == false) _shouldAsk.value = true
        }
        true
    }

    /** The question was answered: not again until the next look that asks. */
    fun asked() { _shouldAsk.value = false }

    private suspend fun seed(): ByteArray? = withContext(Dispatchers.Default) {
        val record = (if (walletManager.isLoggedOut) null else walletManager.getActiveAccount()) ?: return@withContext null
        WalletManager.seedFor(record.mnemonic.split(" "), record.passphrase ?: "", WalletManager.passphraseFormOf(record))
    }

    /** What words about to be imported hold, for the import screen (iOS `PassphraseAddressPreview.otherFunds`). */
    suspend fun find(words: List<String>, passphrase: String): OtherWalletFunds? = try {
        find(withContext(Dispatchers.Default) { WalletManager.seedFor(words, passphrase) })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Which of these were ever used: any the REST API's history knows, and any a node shows coins on. Null when nobody says. */
    private suspend fun usedOf(addresses: List<String>, owner: String?): OtherWalletSearch.Said? = coroutineScope {
        if (addresses.isEmpty()) return@coroutineScope OtherWalletSearch.Said(emptySet())
        // both, side by side: the server's history can have holes where a node shows the coins (seen on testnet 2026-12-28)
        val history = async(Dispatchers.IO) { addressActivityService.everUsed(addresses, owner) }
        val coins = async(Dispatchers.IO) { nodeCoins(addresses) }
        val activity = history.await()
        val read = coins.await()
        if (activity == null && read == null) return@coroutineScope null
        OtherWalletSearch.Said(
            activity?.used.orEmpty().mapTo(HashSet()) { it.lowercase() } +
                read?.let { UtxosByAddress.group(it, addresses).filterValues { held -> held.isNotEmpty() }.keys }.orEmpty(),
            isWhole = activity != null,
        )
    }

    private suspend fun nodeCoins(addresses: List<String>): List<UtxoEntry>? = try {
        nodePoolManager.getUtxosByAddressesFromNodes(addresses)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Leaves out the accounts on this phone: their Kaspa is theirs. Null when it couldn't be checked, never "nothing". */
    private suspend fun find(seed: ByteArray): OtherWalletFunds? = withContext(Dispatchers.Default) {
        val keys = OtherWalletKeys(seed)
        // none yet during an import; the look right after it remembers for the account
        val owner = signedIn()
        val walked = OtherWalletSearch.walk({ chain, index -> keys.address(chain, index) }, { usedOf(it, owner) }) ?: return@withContext null
        val saved = walletManager.getAllAccounts().map { it.address }
        val used = walked.used.filterNot { one -> saved.any { KaspaNetwork.isSameAccount(it, one.address) } }
        if (used.isEmpty()) return@withContext if (walked.isPartial) null else OtherWalletFunds(emptyList(), missedEcdsa = walked.missedEcdsa)
        val addresses = used.map { it.address }
        val read = nodeCoins(addresses) ?: runCatching { network.coinsSourced(addresses) }
            .onFailure { if (it is CancellationException) throw it }.getOrNull()
            // an empty answer that isn't a node's says nothing
            ?.takeIf { !(it.fromRest && it.coins.isEmpty()) }?.coins
            ?: return@withContext null
        // a coin a covenant holds (kUSDT, a username) isn't Kaspa to move
        val coins = UtxosByAddress.group(read.filter { it.utxoEntry.covenantId.isNullOrEmpty() }, addresses)
        val places = used.mapNotNull { one ->
            val sompi = coins[one.address.lowercase()].orEmpty().fold(0L) { sum, coin -> UtxoMath.addingSaturated(sum, coin.utxoEntry.amount) }
            if (sompi > 0) OtherWalletFunds.Place(one.chain, one.index, one.address, sompi) else null
        }
        if (walked.isPartial && places.isEmpty()) return@withContext null
        OtherWalletFunds(places, walked.isPartial, walked.missedEcdsa)
    }

    private fun failure(id: Int, english: String) = VaultException(VaultException.Kind.REFUSED, covenantText(id, english))
    private fun signedOut() = failure(R.string.s561_account_changed, "The account changed, so nothing was sent.")
    private fun nothingLeft() = failure(R.string.s561_nothing_left, "There's no Kaspa left to move on those addresses.")

    /**
     * Everything on those addresses to a fresh quantum-protected address of this account, in as many transactions as it takes
     * (iOS `planOtherWalletMove`). Looked for again each time: the other wallet may have moved it since. Signed here, so no key
     * outlives this. [freshAddress]: Send Kaspa's Fresh Address; [usedAddress]: one went to it.
     */
    suspend fun planMove(freshAddress: suspend () -> String?, usedAddress: (String) -> Unit): VaultPlan = withContext(Dispatchers.Default) {
        val owner = signedIn() ?: throw signedOut()
        fun sameOwner() { if (signedIn() != owner) throw signedOut() }
        val seed = seed() ?: throw signedOut()

        val found = find(seed) ?: throw VaultException(VaultException.Kind.NO_NODE)
        sameOwner()
        withContext(Dispatchers.Main.immediate) {
            changedTo(owner)
            note(found, owner)
        }
        val places = found.movable
        if (places.isEmpty()) throw nothingLeft()

        val addresses = places.map { it.address }
        val read = nodeCoins(addresses) ?: throw VaultException(VaultException.Kind.NO_NODE)
        val score = nodePoolManager.virtualDaaScore()
        val rate = vaults.get().networkRate()
        sameOwner()
        val spendable = walletEngine.unreservedUtxos(SlowSendRules.ripened(read, score)).filter { !it.utxoEntry.isCoinbase }
        val coins = OtherWalletMove.worthMoving(UtxosByAddress.group(spendable, addresses), rate)
        if (coins.isEmpty()) throw nothingLeft()

        val home = freshAddress() ?: throw failure(R.string.s561_no_fresh, "Couldn't get a fresh address. Try again in a moment.")
        val homeScript = KaspaAddress.getScriptPublicKey(home)
        sameOwner()

        val plan = VaultPlan(
            VaultPlan.Headline.MOVE_FROM_OTHER_WALLET, "",
            VaultPlan.Party(covenantText(R.string.vault56_fresh_quantum, "Fresh Quantum-Resistant Address"), home, VaultPlan.Icon.SHIELD),
        )
        plan.groups = listOf(covenantText(R.string.s561_move, "Move to This Account"))
        val leaving = HashMap<String, Long>()
        val outpoints = HashSet<String>()
        val keys = OtherWalletKeys(seed)
        // the planner and the coins go by lowercase addresses
        val placeOf = places.associateBy { it.address.lowercase() }
        val signers = HashMap<String, MultiSendPlanner.Signer>()
        try {
            for (address in coins.map { it.address }.toSet()) {
                val key = placeOf[address]?.let { keys.privateKey(it.chain, it.index) } ?: throw nothingLeft()
                signers[address] = MultiSendPlanner.Signer(key, null)
            }
            for (send in OtherWalletMove.sends(coins, homeScript.length / 2, rate)) {
                val transaction = MultiSendPlanner.build(send, home, changeAddress = null, signers = signers)
                plan.add(transaction, send.estimate.networkFeeSompi)
                for (coin in send.coins) {
                    outpoints += coinName(coin.utxo)
                    leaving[coin.address] = UtxoMath.addingSaturated(leaving[coin.address] ?: 0L, coin.utxo.utxoEntry.amount)
                }
                plan.steps += VaultPlan.Step(0) {
                    sameOwner()
                    val txId = KaspaTransactionId.compute(transaction).lowercase()
                    // the account's own Kaspa coming in: neither K's Received check nor the push announces it
                    addressActivityNotifier.get().markOwnTransaction(txId)
                    QuietReceives.note(context, txId)
                    network.submit(transaction)
                }
            }
        } finally {
            signers.values.forEach { it.privateKey.fill(0) }
        }
        if (plan.steps.isEmpty()) throw nothingLeft()

        plan.from += parties(places.filter { it.address.lowercase() in leaving }, leaving)
        val notes = ArrayList<String>()
        if (leaving.size > 1) {
            notes += covenantText(R.string.s561_ties, "Moving it ties these addresses to each other on chain, where anyone can see it.")
        }
        val moved = leaving.values.fold(0L) { sum, sompi -> UtxoMath.addingSaturated(sum, sompi) }
        val all = OtherWalletFunds.sum(places)
        if (all > moved) {
            notes += covenantText(
                R.string.s561_stays, "It stays where it is: it costs more to move than it's worth, or can't be spent yet.", OtherWalletFunds.amount(all - moved),
            )
        }
        plan.note = notes.joinToString("\n\n")
        plan.recheck = {
            sameOwner()
            val now = nodeCoins(addresses)?.mapTo(HashSet()) { coinName(it) } ?: throw VaultException(VaultException.Kind.NO_NODE)
            sameOwner()
            if (!now.containsAll(outpoints)) {
                throw failure(R.string.s561_changed, "The Kaspa on those addresses changed. Nothing was sent. Try again to see what's there now.")
            }
        }
        plan.afterFirst = { usedAddress(home) }
        plan.onEnd = { allSent ->
            if (signedIn() != owner) null else {
                if (allSent) {
                    // what was found before and isn't in this move stays on the card
                    val moved = places.mapTo(HashSet()) { it.address }
                    note(OtherWalletFunds((_found.value?.places ?: found.places).filter { it.address !in moved }), owner)
                }
                addressActivityNotifier.get().noteOwnActivity(setOf(home), settling = true)
                covenantText(R.string.s561_lands, "It shows in Manage Addresses once it lands.")
            }
        }
        plan
    }

    companion object {
        private const val TAG = "OtherWallet"

        /** The Review's From rows at most. */
        internal const val MOST_ROWS = 12

        private fun prefs(context: Context) = context.getSharedPreferences("kachat_other_wallet", Context.MODE_PRIVATE)
        private fun foundKey(owner: String) = "found_$owner"
        private fun owedKey(owner: String) = "owed_$owner"

        /** Gone with the account (iOS `removeSpendingData`). */
        fun removeAll(context: Context, owner: String) = prefs(context).edit().remove(foundKey(owner)).remove(owedKey(owner)).apply()

        /** The Review's From rows: each address with what leaves it, a long list's tail as one row. */
        internal fun parties(places: List<OtherWalletFunds.Place>, leaving: Map<String, Long>): List<VaultPlan.Party> {
            fun leaves(place: OtherWalletFunds.Place) = leaving[place.address.lowercase()] ?: 0L
            val shown = if (places.size > MOST_ROWS) places.take(MOST_ROWS - 1) else places
            val rows = shown.mapTo(ArrayList()) { place ->
                VaultPlan.Party(
                    if (place.chain.isChange) covenantText(R.string.s561_change_address, "Change Address #${place.index}", place.index)
                    else covenantText(R.string.s561_receive_address, "Receive Address #${place.index}", place.index),
                    place.address, VaultPlan.Icon.WALLET, OtherWalletFunds.amount(leaves(place)),
                )
            }
            val rest = places.drop(shown.size)
            if (rest.isNotEmpty()) {
                rows += VaultPlan.Party(
                    covenantText(R.string.s561_more_addresses, "${rest.size} more addresses", rest.size), null, VaultPlan.Icon.MORE,
                    OtherWalletFunds.amount(rest.fold(0L) { sum, place -> UtxoMath.addingSaturated(sum, leaves(place)) }),
                )
            }
            return rows
        }
    }
}
