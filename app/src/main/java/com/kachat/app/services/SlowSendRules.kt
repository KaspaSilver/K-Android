package com.kachat.app.services

import com.kachat.app.util.KaspaMass
import com.kachat.app.util.MessageFeeLimit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// The pure parts of slow sends and Raise the Fee (iOS 47463893 `SlowSends`, `RaiseFeeView`; audit 2026-12-17-2): what a
// waiting payment is, what a raised fee pays, whether a node takes it in the first one's place, when it is said to be
// waiting or dropped, and which mining rewards are ripe. Unit-tested in SlowSendRulesTest.

/** One coin a waiting payment spends (iOS `SlowSends.Coin`). [spendingIndex] null: the Chatting Address. */
data class SlowSendCoin(
    val txId: String,
    val index: Int,
    val sompi: Long,
    val address: String,
    val spendingIndex: Int? = null,
)

/** One output of a waiting payment (iOS `SlowSends.Out`): [script] the script public key's hex. */
data class SlowSendOut(val sompi: Long, val script: String)

/** A chat's payment: its message follows the payment's id (iOS `SlowSends.Chat`). [tells]: paid from another address than
 *  the chatting one, which tells the chat about it with a notice. */
data class SlowSendChat(
    val contact: String,
    val memo: String,
    val tipPostId: String? = null,
    val tells: Boolean = false,
)

/**
 * A payment that went out and isn't in a block yet (iOS `SlowSends.Pending`). [id] is the first try's; [txIds] every
 * try's, the newest last, any of which may be the one that lands; [amounts] what each pays, as [txIds].
 */
data class SlowSendPending(
    val id: String,
    val txIds: List<String>,
    val amounts: List<Long> = emptyList(),
    val owner: String,
    val coins: List<SlowSendCoin>,
    /** The payment first, then what's left over, if anything. */
    val outputs: List<SlowSendOut>,
    /** Hex; empty for none. */
    val payload: String,
    val recipient: String,
    /** The least the network takes for one this size. */
    val least: Long,
    val startedAtMs: Long,
    val chat: SlowSendChat? = null,
    /** The owner was told it's waiting. */
    val isTold: Boolean = false,
    /** Something sent since spends what's left over from it: that would go with it. */
    val isSpentOn: Boolean = false,
    /** The try the chat's row, the notice and a gift name now: null, the newest. A raise whose answer was lost leaves it
     *  on the try before. */
    val follows: String? = null,
    /** What it pays can't change (a swap's deposit): a fee is only raised out of what's left over. */
    val keepsAmount: Boolean = false,
) {
    val shownId: String get() = follows ?: txIds.lastOrNull() ?: id

    val sompi: Long get() = outputs.firstOrNull()?.sompi ?: 0L

    val fee: Long
        get() {
            val paid = SlowSendRules.sum(outputs.map { it.sompi })
            val spent = SlowSendRules.sum(coins.map { it.sompi })
            return if (spent > paid) spent - paid else 0L
        }

    /** The larger of its two masses, which is what a node divides its fee by. */
    fun mass(outputs: List<SlowSendOut>): Long =
        max(least / KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, KaspaMass.storageMass(coins.map { it.sompi }, outputs.map { it.sompi }))

    fun rate(outputs: List<SlowSendOut>, fee: Long): Double = fee.toDouble() / max(mass(outputs), 1L).toDouble()

    /** The same payment at [wanted] fee: out of what's left over, or of the amount when nothing is. Null when there isn't
     *  enough, or what pays can't change. */
    fun outputsAt(wanted: Long): List<SlowSendOut>? {
        if (wanted <= fee) return null
        val extra = wanted - fee
        val made = outputs.toMutableList()
        val from = if (made.size > 1) 1 else 0
        // a payload (a chat payment's note, a tip) seals the amount: it can't change under it (iOS 75f61141, audit 2026-12-20)
        if (from == 0 && (keepsAmount || payload.isNotEmpty())) return null
        if (from !in made.indices || made[from].sompi <= extra) return null
        made[from] = made[from].copy(sompi = made[from].sompi - extra)
        return if (KaspaMass.fitsStorageMass(coins.map { it.sompi }, made.map { it.sompi })) made else null
    }

    /** Nothing left over, and the amount can't pay the extra: a Max chat payment or tip (its note seals the amount). */
    val amountIsFixed: Boolean get() = outputs.size < 2 && (keepsAmount || payload.isNotEmpty())

    /** Whether a node would take it in the first one's place: its rate has to be higher. */
    fun replaces(wanted: Long): Boolean {
        val made = outputsAt(wanted) ?: return false
        return rate(made, wanted) > rate(outputs, fee) * 1.01
    }

    /** What the try [txId] pays (less when its raised fee came out of the amount). */
    fun amountOf(txId: String): Long =
        txIds.indexOf(txId).takeIf { it >= 0 && it < amounts.size }?.let { amounts[it] } ?: sompi
}

/** What a send that is watched says about itself (iOS `SlowSends.watch`'s arguments): whose it is, a chat's payment,
 *  whether its amount may change, and the spending address its coins are on (null: the Chatting Address). */
data class SlowSendWatch(
    val owner: String,
    val chat: SlowSendChat? = null,
    val keepsAmount: Boolean = false,
    val sourceIndex: Int? = null,
)

/** Raise the Fee's numbers (iOS `SlowSends.Quote`). */
data class SlowSendQuote(
    /** What gets it in within seconds at what the network asks now. */
    val suggested: Long,
    /** The least a node takes in its place. */
    val least: Long,
    /** How long what it pays now may take; null when nobody can say. */
    val seconds: Double?,
    /** The most it can pay: what's left over, or the amount, has to cover it. */
    val most: Long,
)

object SlowSendRules {
    /** A payment that waited this long since it went out rings (iOS `lookAll`: 25 s). */
    const val TELL_AFTER_MS = 25_000L
    /** Called dropped only an hour after it went out (iOS 3_600 s), ... */
    const val DROP_AFTER_MS = 3_600_000L
    /** ... found nowhere for more than 15 minutes (iOS 900 s), ... */
    const val UNKNOWN_FOR_MS = 900_000L
    /** ... over at least this many looks in a row (audit 2026-12-17-2 H1). */
    const val UNKNOWN_LOOKS = 4
    /** At most this many are kept (iOS `watch`). */
    const val MAX_WATCHED = 20
    /** The REST API is asked whether one landed only once it's this old (iOS `look`: 30 s). */
    const val REST_LOOK_AFTER_MS = 30_000L

    fun sum(values: List<Long>): Long = values.fold(0L) { acc, v -> if (Long.MAX_VALUE - acc < v) Long.MAX_VALUE else acc + v }

    private fun addSat(a: Long, b: Long): Long = if (Long.MAX_VALUE - a < b) Long.MAX_VALUE else a + b

    /** Where a waiting payment is, as far as a node can say (iOS `SlowSends.Landing`). */
    sealed class Landing {
        data class Landed(val txId: String) : Landing()
        data object Waiting : Landing()
        data object Unknown : Landing()
    }

    /**
     * Raise the Fee's numbers for [item] (iOS `SlowSends.quote`): the least a node takes in its place (a fifth more,
     * then more until it replaces), the market's at [marketRate] sompi a gram, and the most what's left over (or the
     * amount) can pay, found by halving towards it. Null when no fee replaces it.
     */
    fun quote(item: SlowSendPending, marketRate: Double, seconds: Double?): SlowSendQuote? {
        var least = addSat(addSat(item.fee, item.fee / 5), 1)
        var tries = 0
        while (!item.replaces(least) && tries < 30) {
            least = addSat(least, least / 5 + 1)
            tries++
        }
        if (!item.replaces(least)) return null
        val market = priced(item.least, marketRate, storage = item.mass(item.outputs), moving = Long.MAX_VALUE, cap = MessageFeeLimit.MAX_SOMPI)
        var most = least
        var step = max(item.sompi, item.outputs.lastOrNull()?.sompi ?: 0L)
        // the largest that still fits, halving towards it
        while (step > 1_000) {
            if (item.replaces(addSat(most, step))) most = addSat(most, step) else step /= 2
        }
        val suggested = min(maxOf(least, market, addSat(item.fee, item.fee)), most)
        return SlowSendQuote(suggested = suggested, least = least, seconds = seconds, most = most)
    }

    /**
     * What a transaction that takes at least [least] costs at [feeRate] sompi a gram, judged by the larger of its two
     * masses ([storage]); at most a tenth of [moving] and [cap] (iOS `WaitingPeriod.priced`).
     */
    fun priced(least: Long, feeRate: Double, storage: Long = 0L, moving: Long, cap: Long): Long {
        if (least <= 0 || !feeRate.isFinite() || feeRate <= 0) return least
        val wanted = max(least.toDouble() / KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, storage.toDouble()) * feeRate
        return max(least, min(wanted, min(cap, moving / 10).toDouble()).toLong())
    }

    /**
     * The fee Raise the Fee offers at a speed (iOS `RaiseFeeView.fee`): a typed one as typed; else the suggestion times
     * the speed's [multiplier], never below the least or above the most (audit 2026-12-17-2: a speed scales what the
     * network asks now, never the stuck fee, which can't replace itself); else, with no quote yet, the stuck fee times it.
     */
    fun offeredFee(typed: Long?, quote: SlowSendQuote?, item: SlowSendPending?, multiplier: Long): Long? {
        if (typed != null) return typed
        if (quote != null) {
            val scaled = if (multiplier > 0 && quote.suggested > Long.MAX_VALUE / multiplier) quote.most else quote.suggested * multiplier
            return min(max(scaled, quote.least), quote.most)
        }
        return item?.let { if (multiplier > 0 && it.fee > Long.MAX_VALUE / multiplier) Long.MAX_VALUE else it.fee * multiplier }
    }

    /** Raise the Fee's refusal for [fee] (iOS `RaiseFeeView.problem`), null when it can go. */
    sealed class Problem {
        data object DependedOn : Problem()
        data object NotEnough : Problem()
        data class TooLow(val paysNow: Long) : Problem()
    }

    fun problem(item: SlowSendPending, fee: Long, hasQuote: Boolean): Problem? {
        if (item.isSpentOn) return Problem.DependedOn
        if ((!hasQuote || item.outputsAt(fee) == null) && fee > item.fee) return Problem.NotEnough
        return if (item.replaces(fee)) null else Problem.TooLow(item.fee)
    }

    /** What the screen shows it sends: less than the payment when nothing was left over and the extra comes out of it. */
    fun shownAmount(item: SlowSendPending, fee: Long?): Long {
        if (item.outputs.size >= 2 || fee == null) return item.sompi
        return item.outputsAt(fee)?.firstOrNull()?.sompi ?: item.sompi
    }

    /** Whether a payment still waiting rings now (iOS `lookAll`): a node holds it, nobody was told, it's been 25 s, and
     *  no screen shows it. */
    fun tellsNow(landing: Landing, isTold: Boolean, ageMs: Long, onScreen: Boolean): Boolean =
        landing == Landing.Waiting && !isTold && ageMs > TELL_AFTER_MS && !onScreen

    /** Whether one found nowhere is called dropped (iOS `lookAll`, audit 2026-12-17-2 H1): an hour after it went out, more
     *  than 15 minutes since it was first found nowhere, and [looks] (this one counted) at least four. */
    fun isDropped(ageMs: Long, unknownForMs: Long, looks: Int): Boolean =
        ageMs > DROP_AFTER_MS && unknownForMs > UNKNOWN_FOR_MS && looks >= UNKNOWN_LOOKS

    /** One that waited in the background: quick at first (iOS `start`: 5 s for six rounds), then with the beat. */
    fun quickRound(round: Int): Boolean = round < 6

    /**
     * About how long a payment paying [seconds]'s rate waits, for "At its fee that could take about %@." (iOS
     * `waitingText`): one unit only, days, hours or minutes; null under a minute, from a week on, or unknown.
     */
    enum class WaitUnit { DAY, HOUR, MINUTE }

    fun waitParts(seconds: Double?): Pair<WaitUnit, Int>? {
        if (seconds == null || !seconds.isFinite() || seconds < 60 || seconds >= 7 * 86_400) return null
        return when {
            seconds >= 86_400 -> WaitUnit.DAY to (seconds / 86_400).toInt()
            seconds >= 3_600 -> WaitUnit.HOUR to (seconds / 3_600).toInt()
            else -> WaitUnit.MINUTE to (seconds / 60).toInt()
        }
    }

    // MARK: The network's curve (iOS `WaitingPeriodManager.networkRate` / `networkWait`)

    /** The scale of the network's wait curve (seconds = scale / rate^3) from a node's priority and normal buckets; 0 when
     *  the network is quiet (the same rate for both) or the numbers are no good. */
    fun curveScale(fastRate: Double, fastSeconds: Double, slowRate: Double, slowSeconds: Double): Double {
        if (listOf(fastRate, fastSeconds, slowRate, slowSeconds).any { !it.isFinite() || it < 0 }) return 0.0
        if (slowRate > 1 && fastRate > slowRate * 1.001 && slowSeconds > fastSeconds) {
            return (slowSeconds - fastSeconds) / (slowRate.pow(-3) - fastRate.pow(-3))
        }
        return 0.0
    }

    /** The rate that gets a payment in within [seconds] on [scale]'s curve, at most the names' cap; 0 when quiet. */
    fun rateWithin(scale: Double, seconds: Double, maxRate: Double = com.kachat.app.services.kachatnames.KachatNames.MAX_FEERATE): Double {
        if (!scale.isFinite() || scale <= 0) return 0.0
        return min((scale / max(seconds, 0.5)).pow(1.0 / 3.0), maxRate)
    }

    /** About how long one paying [rate] a gram waits on [scale]'s curve; null when quiet or unknown. */
    fun waitAt(scale: Double, rate: Double): Double? {
        if (!scale.isFinite() || scale <= 0 || rate <= 0) return null
        return scale / rate.pow(3)
    }

    // MARK: Ripe mining rewards (iOS `KasiaTransactionBuilder.isYoungReward`, `ChatService.ripened`)

    /** Kaspa's coinbase maturity, in DAA score. */
    const val COINBASE_MATURITY = 1000L

    /** A mining reward the network doesn't let anyone spend yet, or one nobody can say about ([virtualDaaScore] null). A
     *  DAA score that overflows (a nonsense value from a node) counts as not yet mature. */
    fun isYoungReward(isCoinbase: Boolean, blockDaaScore: Long, virtualDaaScore: Long?): Boolean {
        if (!isCoinbase) return false
        if (virtualDaaScore == null) return true
        if (blockDaaScore < 0 || blockDaaScore > Long.MAX_VALUE - COINBASE_MATURITY) return true
        return blockDaaScore + COINBASE_MATURITY >= virtualDaaScore
    }

    /** [utxos] with every mining reward old enough to spend unmarked (a coin like any other, the Chatting Address's too);
     *  younger ones, and all of them with no score, stay marked (iOS 47463893 `ripened`). */
    fun ripened(utxos: List<UtxoEntry>, virtualDaaScore: Long?): List<UtxoEntry> = utxos.map { coin ->
        if (!coin.utxoEntry.isCoinbase || isYoungReward(true, coin.utxoEntry.blockDaaScore, virtualDaaScore)) coin
        else coin.copy(utxoEntry = coin.utxoEntry.copy(isCoinbase = false))
    }

    /** The least a node relays a signed [tx] for (iOS `KasiaTransactionBuilder.leastFee(of:)`): its mass, by its own
     *  signature scripts, at the network's floor. */
    fun leastFee(tx: RawTransaction): Long {
        val mass = KaspaMass.calculateMass(
            numInputs = tx.inputs.size,
            outputScriptLens = tx.outputs.map { it.scriptPublicKey.scriptPublicKey.length / 2 },
            payloadSize = (tx.payload?.length ?: 0) / 2,
            sigScriptLens = tx.inputs.map { (it.signatureScript.length / 2).toLong() },
        )
        return mass * KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM
    }

    /** Whether [tx] is one this rebuilds (iOS `watch`): a plain version-0 one, one or two outputs, every coin known. */
    fun isWatchable(tx: RawTransaction, knownCoins: Int): Boolean =
        knownCoins == tx.inputs.size && tx.outputs.isNotEmpty() && tx.outputs.size <= 2 && tx.version == 0
}

/**
 * What the nodes asked to replace a waiting payment said (iOS 47463893 `ReplacementVerdicts`, audit 2026-12-17-2 M2):
 * a refusal from any node is the answer, even when another timed out; it goes as a new one only when every node that
 * answered held no first try and no answer was lost; and it's "unknown" only when no node gave a verdict.
 */
class ReplacementVerdicts {
    private var firstRefusal: String? = null
    private var noFirst = false
    private var lost = false

    val refusal: String? @Synchronized get() = firstRefusal
    val heldNoFirst: Boolean @Synchronized get() = noFirst
    val answerLost: Boolean @Synchronized get() = lost

    /** A node's error answer: "no double spending transaction" means it holds no first try. */
    @Synchronized
    fun noteError(message: String) {
        if (message.lowercase().contains("no double spending transaction")) noFirst = true
        else if (firstRefusal == null) firstRefusal = message
    }

    @Synchronized
    fun noteLost() { lost = true }

    enum class Outcome { TAKEN, REFUSED, AS_NEW, UNKNOWN, FAILED }

    /** What a replacement that didn't get a clean yes comes to, [known] whether the network has it anyway. */
    @Synchronized
    fun outcome(known: Boolean): Outcome = when {
        known -> Outcome.TAKEN
        firstRefusal != null -> Outcome.REFUSED
        noFirst && !lost -> Outcome.AS_NEW
        lost -> Outcome.UNKNOWN
        else -> Outcome.FAILED
    }
}
