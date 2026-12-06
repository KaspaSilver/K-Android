package com.kachat.app.services.covenants

import com.kachat.app.R
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Covenants' first rule (owner, 2026-12-04, iOS bbb15042 WaitingPeriod.swift): Kaspa that can't be sent straight away.
// A send is put on hold first, for as long as the rule says, and can be cancelled until it leaves. The network holds
// the rule (contracts/waiting_period.sil and waiting_period_hold.sil in the iPhone repository), whoever has the key: K
// only starts sends, pushes them through once their time is over, and cancels them. No indexer has a part in it.
// MESSAGING.md, "Covenants".
//
// Quantum resistant (owner, 2026-12-04): every rule address hides its key, and a spend, which shows it, leaves nothing
// behind: what isn't sent goes to the next rule, whose key nobody has seen. The rules of one wait are a chain made
// beforehand, each naming the one after it. Their keys come from the words, not from the Chatting Address's key, which
// is on chain for all to see.

/** One rule's contract: its script, its address, and what it puts a send in. */
class WaitingPeriod internal constructor(
    /** Seconds. */
    val wait: Int,
    /** Its place in the chain. */
    val index: Int,
    /** X-only, shown by the first spend. */
    private val owner: ByteArray,
    /** Of the key that cancels this rule's sends: only its hash is ever shown before it's used. */
    private val cancelHash: ByteArray,
    /** The script of the rule after this one, where everything that isn't sent goes. */
    internal val next: ByteArray,
) {
    internal val waitScore: Long get() = wait.toLong() * SCORE_PER_SECOND

    // The scripts, as silverc makes them (`WaitingPeriodTest`)

    /** OnHold's script around who it's for. */
    internal val holdHead: ByteArray get() = joined(Piece.headStart, pushed(waitScore), Piece.headEnd)
    internal val holdTail: ByteArray get() = joined(Piece.tailStart, cancelHash, Piece.tailMiddle, versioned(next), Piece.tailEnd)

    internal val redeem: ByteArray
        get() = joined(
            Piece.ruleStart, owner, Piece.ruleHold, pushed(holdHead), Piece.rulePay, pushed(holdTail),
            Piece.ruleFirst, versioned(next), Piece.ruleSecond, versioned(next), Piece.ruleEnd,
        )

    internal val lockingScript: ByteArray by lazy { KachatNames.Codec.p2shScript(redeem) }

    /** Where Kaspa under this rule is. */
    val address: String by lazy { ContractSpend.address(lockingScript) }

    /** The script a send waits in. */
    internal class Hold(val redeem: ByteArray, val lockingScript: ByteArray)

    /** What a send for this address waits in. */
    internal fun hold(recipient: ByteArray): Hold {
        val redeem = joined(holdHead, recipientHash(recipient), holdTail)
        return Hold(redeem, KachatNames.Codec.p2shScript(redeem))
    }

    /** Null for what isn't an address. */
    fun holdAddress(recipientAddress: String): String? =
        runCatching { ContractSpend.address(hold(ContractSpend.script(recipientAddress)).lockingScript) }.getOrNull()

    // Spending

    enum class Failure { TOO_SMALL, LEAVES_TOO_LITTLE, NOT_ENOUGH, TOO_MANY_COINS }

    private fun fail(failure: Failure, most: Long = 0L): Nothing = throw WaitingPeriodException(failure, most)

    private fun spend(
        coins: List<UtxoEntry>, recipientHash: ByteArray, payload: ByteArray, root: ByteArray, outputs: (fee: Long) -> List<ContractOutput>?,
    ): RawTransaction = ContractSpend.build(
        coins = coins, redeem = redeem, lockingScript = lockingScript, arguments = pushed(recipientHash), tag = spendTag, sigOps = 1,
        lockTime = 0L, sequence = 0L, payload = payload, privateKey = spendKey(root, wait, index), outputs = outputs,
    )

    /**
     * Puts [amount] on hold for [recipientAddress]; the rest goes to the next rule. Null sends everything one
     * transaction can carry.
     */
    fun start(amount: Long?, recipientAddress: String, coins: List<UtxoEntry>, root: ByteArray): RawTransaction {
        val recipient = ContractSpend.script(recipientAddress)
        val hold = hold(recipient).lockingScript
        val hash = recipientHash(recipient)
        val payload = (PAYLOAD_PREFIX + recipientAddress.lowercase()).toByteArray(Charsets.UTF_8)
        // every coin that fits, even when fewer would do: this spend shows the key, so nothing should stay behind it
        val used = usable(coins)
        val total = ContractSpend.total(used)
        fun everything(): RawTransaction = spend(used, hash, payload, root) { fee -> if (fee < total) listOf(ContractOutput(total - fee, hold)) else null }
        if (amount == null) return everything()
        if (ContractSpend.total(coins) <= amount) fail(Failure.NOT_ENOUGH)
        if (total <= amount) fail(Failure.TOO_MANY_COINS, total)
        if (next.contentEquals(NOWHERE)) fail(Failure.LEAVES_TOO_LITTLE)
        // the fee is worked out on what's left before it
        if (total - amount < ContractSpend.plus(MINIMUM_SOMPI, MAX_FEE_SOMPI / 2)) {
            val whole = everything()
            // a hundredth of a Kaspa more or less than everything is everything, however little that is
            val sent = whole.outputs[0].amount
            if (sent < amount || sent - amount >= minOf(1_000_000L, maxOf(1L, amount / 10))) {
                fail(if (amount < MINIMUM_SOMPI) Failure.TOO_SMALL else Failure.LEAVES_TOO_LITTLE)
            }
            return whole
        }
        if (amount < MINIMUM_SOMPI) fail(Failure.TOO_SMALL)
        return spend(used, hash, payload, root) { fee ->
            if (total > ContractSpend.plus(amount, fee)) listOf(ContractOutput(amount, hold), ContractOutput(total - amount - fee, next)) else null
        }
    }

    /** Everything to the next rule, with no wait: for Kaspa on an address whose key has been shown. */
    fun move(coins: List<UtxoEntry>, root: ByteArray): RawTransaction {
        if (next.contentEquals(NOWHERE)) fail(Failure.NOT_ENOUGH)
        val used = usable(coins)
        val total = ContractSpend.total(used)
        return spend(used, ByteArray(32), ByteArray(0), root) { fee -> if (fee < total) listOf(ContractOutput(total - fee, next)) else null }
    }

    /** Past its wait: to whoever it's for. Nobody's signature is needed. */
    fun send(coin: UtxoEntry, recipientAddress: String): RawTransaction {
        val recipient = ContractSpend.script(recipientAddress)
        val hold = hold(recipient)
        val amount = coin.utxoEntry.amount
        return ContractSpend.build(
            coins = listOf(coin), redeem = hold.redeem, lockingScript = hold.lockingScript, arguments = ByteArray(0), tag = sendTag, sigOps = 1,
            lockTime = 0L, sequence = waitScore, payload = ByteArray(0), privateKey = null,
        ) { fee -> if (fee < amount) listOf(ContractOutput(amount - fee, recipient)) else null }
    }

    /** To the next rule, at any time until it has left. */
    fun cancel(coin: UtxoEntry, recipientAddress: String, root: ByteArray): RawTransaction {
        val hold = hold(ContractSpend.script(recipientAddress))
        val key = cancelKey(root, wait, index)
        val shown = CovenantKeys.xOnly(key) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
        val amount = coin.utxoEntry.amount
        return ContractSpend.build(
            coins = listOf(coin), redeem = hold.redeem, lockingScript = hold.lockingScript, arguments = pushed(shown), tag = cancelTag, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = key,
        ) { fee -> if (fee < amount) listOf(ContractOutput(amount - fee, next)) else null }
    }

    override fun equals(other: Any?): Boolean = this === other ||
        (other is WaitingPeriod && wait == other.wait && index == other.index && owner.contentEquals(other.owner) &&
            cancelHash.contentEquals(other.cancelHash) && next.contentEquals(other.next))

    override fun hashCode(): Int = 31 * (31 * wait + index) + owner.contentHashCode()

    internal fun ownerHexForTest(): String = KachatNames.hex(owner)
    internal fun cancelHashHexForTest(): String = KachatNames.hex(cancelHash)

    private object Piece {
        val headStart = KachatNames.unhex("7604151a4c95876375")
        val headEnd = KachatNames.unhex("7600050000000001a569b1b3519c69b4519c6900c3aa20")
        val tailStart = KachatNames.unhex("876900c200be048096980094a269516776047668511c876375788201209d75768201419d7578aa20")
        val tailMiddle = KachatNames.unhex("8769765279ac69b3519c69b4519c6900c325")
        val tailEnd = KachatNames.unhex("876900c200be048096980094a269757551676a6868")
        val ruleStart = KachatNames.unhex("7604bbdd094a876375788201209d75768201419d757620")
        val ruleHold = KachatNames.unhex("ac69")
        val rulePay = KachatNames.unhex("52797e")
        val ruleFirst = KachatNames.unhex("7e00c3765279aa02000001aa7e01207e7c7e01877e877825")
        val ruleSecond = KachatNames.unhex("879b6900c2b452a169b4529c6351c325")
        val ruleEnd = KachatNames.unhex(
            "87697651c293776800b358a16900b3787853799458a169" +
                "7652799f6376547978be93557a75785193537a757b75727b68".repeat(MAX_COINS) +
                "54795479048096980094a26975757575757575757551676a68",
        )
    }

    companion object {
        /** Seconds. What's offered: the words bring a rule back because there are only these. Add to them; never
         *  change or drop one. */
        val CHOICES: List<Int> = listOf(600, 3600, 43_200, 86_400, 259_200, 604_800)

        /** How many rules one wait's chain has, one for every spend. Never changed: every address depends on it. */
        const val CHAIN_LENGTH = 1_000

        /** Kaspa counts ten a second. */
        const val SCORE_PER_SECOND = 10L

        /** As many coins as one spend can use, and the most it can pay the network, as the contracts have them. */
        const val MAX_COINS = 8
        const val MAX_FEE_SOMPI = 10_000_000L

        /** The least that can be sent, or left behind: a smaller coin costs too much to keep on the network. */
        const val MINIMUM_SOMPI = 20_000_000L

        /** The least put under one: enough to send some and leave some. */
        const val MINIMUM_DEPOSIT_SOMPI = 50_000_000L

        private const val SPEND_TAG = "bbdd094a"
        private const val SEND_TAG = "151a4c95"
        private const val CANCEL_TAG = "7668511c"
        internal val spendTag: ByteArray get() = KachatNames.unhex(SPEND_TAG)
        internal val sendTag: ByteArray get() = KachatNames.unhex(SEND_TAG)
        internal val cancelTag: ByteArray get() = KachatNames.unhex(CANCEL_TAG)

        const val PAYLOAD_PREFIX = "kmr:1:hold:"
        private val payloadPrefixHex by lazy { KachatNames.hex(PAYLOAD_PREFIX.toByteArray(Charsets.UTF_8)) }

        /** What a spend of one of these scripts did, by its tag; null when it isn't one of them (iOS 77cb89a5 `move`). */
        internal fun kind(redeem: ByteArray, tag: ByteArray, payloadHex: String): ExplorerTxKind? {
            val how = KachatNames.hex(tag)
            if (how == SPEND_TAG && starts(redeem, Piece.ruleStart) && ends(redeem, Piece.ruleEnd)) {
                return if (payloadHex.startsWith(payloadPrefixHex, ignoreCase = true)) ExplorerTxKind.WAITING_HELD else ExplorerTxKind.WAITING_ADDED
            }
            if ((how != SEND_TAG && how != CANCEL_TAG) || !starts(redeem, Piece.headStart) || !ends(redeem, Piece.tailEnd)) return null
            return if (how == SEND_TAG) ExplorerTxKind.WAITING_SENT else ExplorerTxKind.WAITING_CANCELLED
        }

        private fun starts(bytes: ByteArray, with: ByteArray): Boolean =
            bytes.size >= with.size && with.indices.all { bytes[it] == with[it] }

        private fun ends(bytes: ByteArray, with: ByteArray): Boolean =
            bytes.size >= with.size && with.indices.all { bytes[bytes.size - with.size + it] == with[it] }

        /** After the last rule there is none: nothing can be spent to this. */
        internal val NOWHERE: ByteArray = ByteArray(35)

        internal fun spendKey(root: ByteArray, wait: Int, index: Int): ByteArray = CovenantKeys.derive(root, "waiting:$wait:$index:spend", 32)
        internal fun cancelKey(root: ByteArray, wait: Int, index: Int): ByteArray = CovenantKeys.derive(root, "waiting:$wait:$index:cancel", 32)

        /** The two public keys of one rule: who owns it, and who cancels its sends. */
        private class Keys(val owner: ByteArray, val cancel: ByteArray)

        private fun keys(root: ByteArray, wait: Int, index: Int): Keys? {
            val owner = CovenantKeys.xOnly(spendKey(root, wait, index)) ?: return null
            val cancel = CovenantKeys.xOnly(cancelKey(root, wait, index)) ?: return null
            return Keys(owner, cancel)
        }

        /**
         * The chain of one wait, from its last rule back: each has the script of the one after it. Empty when a key
         * can't be made. The keys, which are the work (two thousand of them), are made side by side.
         */
        suspend fun chain(root: ByteArray, wait: Int, length: Int = CHAIN_LENGTH): List<WaitingPeriod> = withContext(Dispatchers.Default) {
            val parts = coroutineScope {
                (0 until length).chunked(50).map { some -> async { some.map { ensureActive(); keys(root, wait, it) } } }.awaitAll().flatten()
            }
            if (parts.any { it == null }) return@withContext emptyList()
            val rules = ArrayList<WaitingPeriod>(length)
            var next = NOWHERE
            for (index in length - 1 downTo 0) {
                ensureActive()
                val made = parts[index] ?: return@withContext emptyList()
                val rule = WaitingPeriod(wait, index, made.owner, KachatNames.blake2b256(made.cancel), next)
                rules += rule
                next = rule.lockingScript
            }
            rules.asReversed().toList()
        }

        private fun joined(vararg parts: ByteArray): ByteArray {
            val out = ByteArray(parts.sumOf { it.size })
            var at = 0
            for (part in parts) {
                part.copyInto(out, at)
                at += part.size
            }
            return out
        }

        /** A script number, pushed: little-endian, with a zero on top when the last byte would read as a minus. */
        private fun pushed(number: Long): ByteArray {
            val bytes = ArrayList<Byte>()
            var rest = number
            while (rest > 0) {
                bytes += (rest and 0xff).toByte()
                rest = rest ushr 8
            }
            if (bytes.isNotEmpty() && bytes.last() < 0) bytes += 0.toByte()
            return byteArrayOf(bytes.size.toByte()) + bytes.toByteArray()
        }

        private fun pushed(data: ByteArray): ByteArray {
            require(data.size <= 255)
            return if (data.size <= 75) byteArrayOf(data.size.toByte()) + data else byteArrayOf(0x4c, data.size.toByte()) + data
        }

        /** A script as the contracts see it on an output: its version first. */
        private fun versioned(script: ByteArray): ByteArray = byteArrayOf(0, 0) + script

        private fun recipientHash(script: ByteArray): ByteArray = KachatNames.blake2b256(versioned(script))

        /** The largest first, as many as one spend can use. */
        fun usable(coins: List<UtxoEntry>): List<UtxoEntry> = coins.sortedByDescending { it.utxoEntry.amount }.take(MAX_COINS)
    }
}

/** A send a rule can't make; [message] is the localized reason. [most]: what one send can carry. */
class WaitingPeriodException(val failure: WaitingPeriod.Failure, val most: Long = 0L) : IllegalStateException() {
    override val message: String
        get() {
            val minimum = "${KaspaUnit.plain(WaitingPeriod.MINIMUM_SOMPI)} ${KaspaUnit.symbol}"
            return when (failure) {
                WaitingPeriod.Failure.TOO_SMALL -> covenantText(R.string.covcorebb_send_at_least, "Send at least $minimum.", minimum)
                WaitingPeriod.Failure.LEAVES_TOO_LITTLE ->
                    covenantText(R.string.covcorebb_leave_at_least, "Leave at least $minimum, or send everything.", minimum)
                WaitingPeriod.Failure.NOT_ENOUGH -> covenantText(R.string.covcorebb_more_than_rule_holds, "This is more than this rule holds.")
                WaitingPeriod.Failure.TOO_MANY_COINS -> "${KaspaUnit.plain(most)} ${KaspaUnit.symbol}".let {
                    covenantText(R.string.covcorebb_one_send_can_carry, "One send can carry $it from here. Send the rest after it.", it)
                }
            }
        }
}
