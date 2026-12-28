package com.kachat.app.services.covenants

import android.content.Context
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaMass
import org.json.JSONObject
import java.security.MessageDigest

// The vault's backup on chain, its plans and their Review (iOS 0c5a227d WaitingPeriodManager.swift, the types after the
// manager): marker coins, data coins, the payments that make them, and what a vault action puts on chain.

/**
 * What Scan for Past Vaults found, of either kind (iOS `VaultScanResult`).
 */
enum class VaultScanResult {
    FOUND, NOTHING,

    /** A backup that was never finished: its Kaspa is on its way back. */
    RETURNING,

    /** One too new to take back: another phone may still be making it. Half an hour for a Timed Vault's, a day for an
     *  Inheritance Vault's. */
    RECENT, RECENT_DAY,
}

/**
 * A small coin per vault at one of 32 addresses made from the account's words: 0.2 KAS plus the vault's wait in minutes and its
 * random number, XORed with a mask from the words, so nobody else reads them. Every node keeps the UTXO set, so the account's
 * words find which vaults there are with no history. A vault could be closed for a day (2026-12-15); for a few hours of it its
 * coin moved to its slot's closed address, 0.01 KAS smaller: `closed` still reads those, and nothing makes one. Each address is
 * quantum resistant (KIP-22: a key behind its hash) until its coin moves. Every setup is a generation of its own: new addresses
 * and new masks, so nothing links one setup to the next.
 */
object VaultMarker {
    const val SLOTS = VaultRecovery.MAX_VAULTS
    const val BASE = 20_000_000L
    const val CLOSE_COST = 1_000_000L

    fun key(root: ByteArray, generation: Int, slot: Int, closed: Boolean): ByteArray =
        CovenantKeys.derive(root, "vault:${if (closed) "closed-mark" else "mark"}:$generation:$slot", 32)

    fun redeem(root: ByteArray, generation: Int, slot: Int, closed: Boolean): ByteArray? =
        WaitingPeriod.publicKey(key(root, generation, slot, closed))?.let { byteArrayOf(0x20) + it + byteArrayOf(0xac.toByte()) }

    fun address(root: ByteArray, generation: Int, slot: Int, closed: Boolean): String? =
        redeem(root, generation, slot, closed)?.let { ContractSpend.address(KachatNames.Codec.p2shScript(it)) }

    private fun mask(root: ByteArray, generation: Int, slot: Int): Long =
        CovenantKeys.derive(root, "vault:mark-mask:$generation:$slot", 3).fold(0L) { sum, byte -> (sum shl 8) or (byte.toLong() and 0xff) }

    fun amount(vault: VaultID, root: ByteArray, closed: Boolean): Long {
        val plain = (vault.nonce.toLong() shl 16) or (vault.wait / 60).toLong()
        return BASE + (plain xor mask(root, vault.generation, vault.slot)) - if (closed) CLOSE_COST else 0L
    }

    /** The vault a coin of this amount at this slot names; null when it names none. */
    fun vault(amount: Long, root: ByteArray, generation: Int, slot: Int, closed: Boolean): VaultID? {
        val full = ContractSpend.plus(amount, if (closed) CLOSE_COST else 0L)
        if (full < BASE || full - BASE >= (1L shl 24)) return null
        val plain = ((full - BASE) xor mask(root, generation, slot)).toInt()
        if (plain >= (1 shl 23)) return null
        val vault = VaultID(generation, slot, plain shr 16, (plain and 0xffff) * 60)
        return if (vault.isValid) vault else null
    }
}

/**
 * The account's vault keys and Trusted Address on chain as 35 coins (owner, 2026-12-15), so its words alone bring the vaults
 * back from the UTXO set, which every node keeps. Each coin is 0.2 KAS plus three bytes in the last digits of its amount (about
 * 10 KAS in all), at one of 35 KIP-22 addresses made from the words, new ones for every vault setup. The 105 bytes: a version (1),
 * the Recovery Phrase's recovery key (32) and Safe Address key (32), the Trusted Address's script with its length (1 + 35,
 * zero-padded), the first four bytes of the SHA-256 of all that; XORed with a stream made from the words, so nobody else reads the
 * Trusted Address from them. Public keys only: they find the vaults, never move them.
 */
object VaultData {
    const val COINS = 35
    const val BASE = 20_000_000L
    const val LENGTH = COINS * 3
    const val VERSION: Int = 3

    /** The most vault setups an account looks through: each reset is the next one. */
    const val GENERATIONS = 32

    fun key(root: ByteArray, generation: Int, coin: Int): ByteArray = CovenantKeys.derive(root, "vault:data:$generation:$coin", 32)
    fun redeem(root: ByteArray, generation: Int, coin: Int): ByteArray? =
        WaitingPeriod.publicKey(key(root, generation, coin))?.let { byteArrayOf(0x20) + it + byteArrayOf(0xac.toByte()) }
    fun address(root: ByteArray, generation: Int, coin: Int): String? =
        redeem(root, generation, coin)?.let { ContractSpend.address(KachatNames.Codec.p2shScript(it)) }

    /** Its own stream for every generation: never one stream over two different contents. */
    private fun stream(root: ByteArray, generation: Int): ByteArray = CovenantKeys.derive(root, "vault:data-stream:$generation", LENGTH)

    private fun sha4(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes).copyOfRange(0, 4)

    /** The 35 amounts, in order. */
    fun encode(keys: VaultRecovery.Keys, root: ByteArray, generation: Int): List<Long>? {
        if (keys.recovery.size != 32 || keys.safe.size != 32 || keys.trusted.size !in 1..35) return null
        // 3: the contracts of 2026-12-16 (`Place`, the hold with nobody's name in it); 1 and 2 were testnet's before
        var plain = byteArrayOf(VERSION.toByte()) + keys.recovery + keys.safe + byteArrayOf(keys.trusted.size.toByte()) + keys.trusted +
            ByteArray(35 - keys.trusted.size)
        // four bytes of it: a restore may try many combinations ([read])
        plain += sha4(plain)
        val pad = stream(root, generation)
        val sealed = ByteArray(LENGTH) { (plain[it].toInt() xor pad[it].toInt()).toByte() }
        return (0 until COINS).map { j ->
            val high = (sealed[3 * j].toLong() and 0xff) shl 16
            val middle = (sealed[3 * j + 1].toLong() and 0xff) shl 8
            val low = sealed[3 * j + 2].toLong() and 0xff
            BASE + (high or middle or low)
        }
    }

    fun isInRange(amount: Long): Boolean = amount >= BASE && amount - BASE < (1L shl 24)
    fun isInRange(coin: UtxoEntry): Boolean = isInRange(coin.utxoEntry.amount)

    /** What a setup's data coins say. */
    sealed class Reading {
        data class Found(val keys: VaultRecovery.Keys) : Reading()

        /** Whole, and written by a later K, or by one before 2026-12-16 (testnet). */
        object Newer : Reading()
        object Older : Reading()

        /** One of them isn't there. */
        object Incomplete : Reading()

        /** All there, and they say nothing. */
        object Unreadable : Reading()
    }

    /** The same from everything at each place, the likeliest first: the first of each, then the others a stranger's coin hid
     *  (audit 2026-12-16 V1). At most 65,536 tries. */
    fun read(amounts: List<List<Long>>, root: ByteArray, generation: Int): Reading {
        if (amounts.size != COINS || !amounts.all { it.isNotEmpty() && it.all(::isInRange) }) return Reading.Incomplete
        val pad = stream(root, generation)
        val plain = ByteArray(LENGTH)
        fun put(index: Int, amount: Long) {
            val value = amount - BASE
            plain[3 * index] = (((value shr 16) and 0xff).toInt() xor pad[3 * index].toInt()).toByte()
            plain[3 * index + 1] = (((value shr 8) and 0xff).toInt() xor pad[3 * index + 1].toInt()).toByte()
            plain[3 * index + 2] = ((value and 0xff).toInt() xor pad[3 * index + 2].toInt()).toByte()
        }
        fun isWhole(): Boolean = sha4(plain.copyOfRange(0, 101)).contentEquals(plain.copyOfRange(101, 105))
        fun keys(): VaultRecovery.Keys? {
            val count = plain[65].toInt() and 0xff
            if ((plain[0].toInt() and 0xff) != VERSION || count !in 1..35 || !isWhole()) return null
            return VaultRecovery.Keys(plain.copyOfRange(1, 33), plain.copyOfRange(33, 65), plain.copyOfRange(66, 66 + count))
        }
        for (index in 0 until COINS) put(index, amounts[index][0])
        keys()?.let { return Reading.Found(it) }
        val version = plain[0].toInt() and 0xff
        if (version != VERSION && isWhole()) return if (version > VERSION) Reading.Newer else Reading.Older
        val several = (0 until COINS).filter { amounts[it].size > 1 }
        if (several.isEmpty()) return Reading.Unreadable
        val picks = IntArray(several.size)
        for (attempt in 1 until 65_536) {
            // the next combination, as a number goes up by one
            var at = 0
            while (at < several.size) {
                val index = several[at]
                picks[at] = (picks[at] + 1) % amounts[index].size
                put(index, amounts[index][picks[at]])
                if (picks[at] != 0) break
                at += 1
            }
            if (at == several.size) break
            keys()?.let { return Reading.Found(it) }
        }
        return Reading.Unreadable
    }

    /** The keys back from the 35 amounts in order; null when any is off, or they were made from other words. */
    fun decode(amounts: List<Long>, root: ByteArray, generation: Int): VaultRecovery.Keys? {
        if (amounts.size != COINS || !amounts.all(::isInRange)) return null
        val pad = stream(root, generation)
        val plain = ByteArray(LENGTH)
        amounts.forEachIndexed { j, amount ->
            val value = amount - BASE
            plain[3 * j] = (((value shr 16) and 0xff).toInt() xor pad[3 * j].toInt()).toByte()
            plain[3 * j + 1] = (((value shr 8) and 0xff).toInt() xor pad[3 * j + 1].toInt()).toByte()
            plain[3 * j + 2] = ((value and 0xff).toInt() xor pad[3 * j + 2].toInt()).toByte()
        }
        val count = plain[65].toInt() and 0xff
        if ((plain[0].toInt() and 0xff) != VERSION || count !in 1..35 || !sha4(plain.copyOfRange(0, 101)).contentEquals(plain.copyOfRange(101, 105))) return null
        return VaultRecovery.Keys(plain.copyOfRange(1, 33), plain.copyOfRange(33, 65), plain.copyOfRange(66, 66 + count))
    }
}

/**
 * When a phone with none of an account's vaults looks for them on chain again: soon after no answer, once more a minute after
 * finding none, then once an hour. Started over at every sign-in: an hour's wait kept an account deleted and brought back from
 * finding its own (2026-12-16).
 */
class VaultLook {
    private var next = 0L
    private var empties = 0
    private var failures = 0

    val isDue: Boolean get() = System.currentTimeMillis() >= next
    fun began() { next = System.currentTimeMillis() + 15_000L }
    fun foundNone() {
        empties += 1
        next = System.currentTimeMillis() + if (empties == 1) 60_000L else 3_600_000L
    }

    /** After no answer: whether to look again without being asked to. */
    fun triesAgain(): Boolean {
        failures += 1
        return failures <= 6
    }
}

/** A temporary KIP-22 address of the account's own a backup is paid through (iOS `fund`): its address, key and redeem script. */
class VaultFund(val address: String, val key: ByteArray, val redeem: ByteArray) {
    val script: ByteArray get() = KachatNames.Codec.p2shScript(redeem)
}

/** One transaction of a backup: coins of exact amounts, paid from its temporary address. */
class VaultPayment(val outputs: List<Pair<String, Long>>, val sent: () -> Unit = {}) {
    constructor(address: String, amount: Long, sent: () -> Unit = {}) : this(listOf(address to amount), sent)

    val sompi: Long get() = outputs.fold(0L) { sum, output -> ContractSpend.plus(sum, output.second) }

    /** What it pays at the network's own rate (0: the least), worked out on [trial], a coin with plenty on it: the same is paid
     *  when its turn comes, or the last of them would find too little left. */
    fun fee(fund: VaultFund, trial: UtxoEntry, feeRate: Double): Long {
        val made = transaction(fund, listOf(trial))
        val least = WaitingPeriodManager.fee(made, listOf(trial))
        val storage = KaspaMass.storageMass(listOf(trial.utxoEntry.amount), made.outputs.map { it.amount })
        return WaitingPeriod.priced(least, feeRate, storage, Long.MAX_VALUE, maxOf(least, MOST_FEE_SOMPI * outputs.size))
    }

    /** [planned]: what [fee] said, at least (0: the least). Its change, when there's enough to be a coin of its own, is the last
     *  output. */
    fun transaction(fund: VaultFund, utxos: List<UtxoEntry>, planned: Long = 0L): RawTransaction {
        val paid = outputs.map { (address, amount) -> ContractOutput(amount, ContractSpend.script(address)) }
        val want = sompi
        // the largest first, as many as it takes
        val coins = ArrayList<UtxoEntry>()
        for (coin in utxos.sortedByDescending { it.utxoEntry.amount }) {
            if (ContractSpend.total(coins) >= ContractSpend.plus(want, maxOf(2_000_000L, planned))) break
            coins += coin
        }
        val total = ContractSpend.total(coins)
        val script = fund.script
        return ContractSpend.build(
            coins.map { ContractSpend.Piece(it, fund.redeem, script) }, arguments = ByteArray(0), tag = ByteArray(0), sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = fund.key,
        ) { least ->
            if (total < ContractSpend.plus(want, least)) return@build null
            val fee = if (least == 0L) 0L else minOf(maxOf(least, planned), total - want)
            val rest = total - want - fee
            // a change too small for the network to keep goes to its fee
            val keeps = rest >= 20_000_000L && KaspaMass.fitsStorageMass(coins.map { it.utxoEntry.amount }, paid.map { it.value } + rest)
            if (keeps) paid + ContractOutput(rest, script) else paid
        }
    }

    companion object {
        /** On a busy network one can pay ten times the usual, and no more. */
        const val MOST_FEE_SOMPI = 10_000_000L
        const val USUAL_FEE_SOMPI = 300_000L
    }
}

/**
 * What a vault action puts on chain, worked out before anything goes (owner, 2026-12-15): its Review ([VaultActionScreen])
 * shows who pays what to whom, and a swipe sends exactly these, one after another.
 */
class VaultPlan(
    /** One of [Headline]'s, shown in the app's language. */
    var headline: Headline,
    var note: String,
    var to: Party,
) {
    /** The titles a plan can have (iOS's `LocalizedStringKey`s). */
    enum class Headline {
        DELETE_FOR_GOOD, RESET, CREATE, BACK_UP, BACK_UP_AGAIN, CANCEL_SEND, SPEED_UP, PUT_BACK, SWEEP, SEND_ALL_TO_TRUSTED, SEND_TO_TRUSTED,
        MOVE_FROM_SAFE,

        /** Kaspa another wallet left on the same words ([com.kachat.app.services.OtherWalletFinder], iOS 79dc29e8). */
        MOVE_FROM_OTHER_WALLET,
    }

    /** [RESET]: an Inheritance Vault's Reset Address (iOS `arrow.uturn.backward`). [SHIELD]: a quantum-protected address (iOS
     *  `shield.fill`). [MORE]: a long list's tail (iOS `ellipsis`). */
    enum class Icon { WALLET, VAULT, HOURGLASS, PERSON, TRUSTED, RESET, SHIELD, MORE }

    data class Party(var name: String, var address: String?, val icon: Icon, var detail: String? = null) {
        val id: String = java.util.UUID.randomUUID().toString()
    }

    /** [group]: which line of [groups] it's shown under. [send]: sends it; its transaction's id. */
    class Step(val group: Int, val send: suspend () -> String)

    val from: MutableList<Party> = ArrayList()

    /** What arrives, and what the network is paid, over all of them. */
    var sompi: Long = 0L
    var fee: Long = 0L
    var groups: List<String> = emptyList()
    val steps: MutableList<Step> = ArrayList()

    /** A temporary address of the account's own the Kaspa passes through. */
    var through: String? = null

    /** Each needs the one before it: the first that fails stops the rest. */
    var isChained = false

    /** What pays when it isn't one of the account's addresses, and how it came to hold Kaspa. */
    var paidBy: String? = null

    /** Paid by one of the account's addresses: the Review says the total leaving it. */
    var leavesYou = false

    /** Its From is an address another could pay in place of (not what's left of an earlier try). */
    var fromCanChange = false

    /** Looked at again at the swipe, before anything goes: the Review may have been up a while. Throws: nothing is sent. */
    var recheck: (suspend () -> Unit)? = null

    /** Right before the first goes out (at once with none to send): what's kept so nothing that stops halfway is lost. */
    var onFirst: (() -> Unit)? = null

    /** Once the first is out (at once with none to send): what's only done when something went. */
    var afterFirst: (() -> Unit)? = null

    /** After the last, with what else to say. */
    var onEnd: ((allSent: Boolean) -> String?)? = null

    /** The vault it makes. */
    var made: VaultID? = null

    /** Its title in words, in place of [headline]: an Inheritance Vault's, which says its own (iOS's `LocalizedStringKey`). */
    var title: String? = null

    /** The Inheritance Vault it makes (another kind's id, kept as it is by its own code). */
    var madeInheritance: Any? = null

    fun add(transaction: RawTransaction, fee: Long) {
        sompi = ContractSpend.plus(sompi, transaction.outputs.firstOrNull()?.amount ?: 0L)
        this.fee = ContractSpend.plus(this.fee, fee)
    }
}

/**
 * Transactions of K's own whose Received notice is silenced (owner, 2026-12-15: a deleted vault's returning coins, announced
 * once together instead; iOS `QuietReceives`, `shared_quiet_receives_v1`): txid -> when, 2 hours, the newest 200. Noted before
 * the transaction goes out. The push service's Received KAS reads it ([com.kachat.app.services.PushVaultHooks]).
 */
object QuietReceives {
    private const val PREFS = "kachat_shared_quiet_receives"
    private const val KEY = "shared_quiet_receives_v1"
    private const val KEEP_MS = 2 * 60 * 60 * 1000L

    private fun ledger(context: Context): JSONObject =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    @Synchronized
    fun note(context: Context, txId: String) {
        val now = System.currentTimeMillis()
        val old = ledger(context)
        val kept = old.keys().asSequence().map { it to old.optLong(it) }.filter { now - it.second < KEEP_MS }.toMutableList()
        kept.removeAll { it.first == txId.lowercase() }
        kept += txId.lowercase() to now
        val newest = kept.sortedByDescending { it.second }.take(200)
        val out = JSONObject().apply { newest.forEach { put(it.first, it.second) } }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, out.toString()).commit()
    }

    fun contains(context: Context, txId: String): Boolean {
        val at = ledger(context).optLong(txId.lowercase(), 0L)
        return at > 0L && System.currentTimeMillis() - at < KEEP_MS
    }
}
