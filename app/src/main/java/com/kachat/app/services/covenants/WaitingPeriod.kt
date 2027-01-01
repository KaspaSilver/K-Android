package com.kachat.app.services.covenants

import com.kachat.app.R
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

// Covenants' first rule (owner, 2026-12-04): Kaspa that can't be sent straight away. A send is put on hold first, for as long
// as the rule says, and can be cancelled until it leaves. The network holds the rule (contracts/vault.sil, vault_hold.sil and
// vault_safe.sil in the iPhone repository), whoever has the key: K only starts sends, pushes them through once their time is
// over, and cancels them. No indexer has a part in it. MESSAGING.md, "Covenants" (iOS 0c5a227d WaitingPeriod.swift).
//
// Quantum resistant (owner, 2026-12-04): every rule address hides its key, and a spend, which shows it, leaves nothing behind:
// what isn't sent goes to the next rule, whose key nobody has seen. The rules of one wait are a chain made beforehand, each
// naming the one after it. Their keys come from the words, not from the Chatting Address's key, which is on chain for all to see.

/**
 * Which vault (owner, 2026-12-15: every vault has its own keys, whatever its wait): the setup it belongs to (its Recovery
 * Phrase and Trusted Address, [VaultRecovery]), its marker coin's slot, a number picked at random when it's made, and its wait,
 * in one whole number. All of it is in the marker coin, so the account's words find it again. A slot freed by a deleted vault
 * can be used again: the random number keeps its keys new.
 */
@JvmInline
value class VaultID(val raw: Long) : Comparable<VaultID> {
    constructor(generation: Int, slot: Int, nonce: Int, wait: Int) :
        this((((generation.toLong() * 32 + slot) * NONCES + nonce) shl 16) or (wait / 60).toLong())

    /** Seconds. */
    val wait: Int get() = (raw and 0xffff).toInt() * 60
    val nonce: Int get() = ((raw shr 16) and 0x7f).toInt()
    val slot: Int get() = ((raw shr 23) and 0x1f).toInt()
    val generation: Int get() = (raw shr 28).toInt()
    val isValid: Boolean get() = raw > 0 && generation < VaultData.GENERATIONS && WaitingPeriod.isValid(wait)

    /** What its keys are made from, beside the words. Never changed: every address depends on it. */
    val seed: String get() = "$generation:$slot:$nonce:$wait"

    override fun compareTo(other: VaultID): Int = if (wait == other.wait) raw.compareTo(other.raw) else wait.compareTo(other.wait)

    companion object {
        const val NONCES = 128
    }
}

/**
 * One vault rule's contract (owner, 2026-12-14: the Vault replaced Waiting Period, which nobody had used): its script, its
 * address, and what it puts a withdrawal in. contracts/vault.sil and vault_hold.sil. The account's words start withdrawals;
 * only the Recovery Phrase's key ([VaultRecovery]) cancels them or sweeps the vault, and only to the Safe Address, that key's
 * own address. The type keeps Waiting Period's name in code, as iOS's does.
 */
class WaitingPeriod(
    val vault: VaultID,
    /** Its place in the chain. */
    val index: Int,
    /** X-only, shown by the first spend. */
    internal val owner: ByteArray,
    /** The recovery key's BLAKE2b-256: only its hash is in the script. */
    internal val recoveryHash: ByteArray,
    /** The Safe Address's script, where a cancel or a sweep goes: a quantum-resistant script address of the Recovery
     *  Phrase's second key. */
    internal val safe: ByteArray,
    /** The script of the rule after this one, where everything that isn't sent goes. The last rule's is its own Safe Address:
     *  its end was an address nobody has, and someone with the words could have walked the vault there (owner, 2026-12-16). */
    internal val next: ByteArray,
    /** The root of the tree of every later rule's script ([Ahead]), where Put Back in Vault may go (iOS 75f61141, owner 2026-12-21). */
    internal val ahead: ByteArray,
    /** The Trusted Address's script (owner, 2026-12-15): where `escape` takes everything when the Recovery Phrase is lost,
     *  from the rule, its holds and the Safe Address, and nowhere else. Picked when the vault was made; never changed. */
    internal val trusted: ByteArray,
    /** The contracts hold only a hash of this and the Trusted Address, so a spend doesn't show it to everyone (owner, 2026-12-16). */
    internal val trustedSecret: ByteArray,
) {
    val wait: Int get() = vault.wait
    val isLast: Boolean get() = next.contentEquals(safe)
    val waitScore: Long get() = wait.toLong() * SCORE_PER_SECOND

    /** Worked out once, with the chain: asked for on every look (audit 2026-12-16 BAT-6). */
    internal val holdScript: ByteArray = KachatNames.Codec.p2shScript(holdRedeem)
    internal val lockingScript: ByteArray = KachatNames.Codec.p2shScript(redeem)
    val address: String = ContractSpend.address(lockingScript)

    /** What every withdrawal this rule starts waits in ([holdRedeem]). */
    val holdAddress: String = ContractSpend.address(holdScript)

    val safeAddress: String get() = ContractSpend.address(safe)

    /** The rule after this one; null for the last. */
    val nextAddress: String? get() = if (isLast) null else ContractSpend.address(next)

    /**
     * What every withdrawal this rule starts waits in, whoever it's for (owner, 2026-12-16): known from the account's words and
     * the vault's backup alone, so any full node shows what's on hold.
     */
    internal val holdRedeem: ByteArray
        get() = joined(
            Piece.holdStart, pushed(waitScore), Piece.holdSend, recoveryHash, Piece.holdHurry, recoveryHash, Piece.holdCancel,
            pushed(versioned(safe)), Piece.holdEscape, owner, Piece.holdEscapeMiddle, trustedHash(trusted, trustedSecret),
            Piece.holdBack, owner, Piece.holdBackMiddle, ahead, Piece.holdEnd,
        )

    internal val redeem: ByteArray
        get() = joined(
            Piece.ruleStart, owner, Piece.ruleHold, pushed(versioned(holdScript)),
            Piece.ruleFirst, pushed(versioned(next)), Piece.ruleSecond, pushed(versioned(next)), Piece.ruleMiddle,
            recoveryHash, Piece.recoverMiddle, pushed(versioned(safe)), Piece.recoverEnd, owner, Piece.escapeMiddle,
            trustedHash(trusted, trustedSecret), Piece.ruleEnd,
        )

    // Spending

    enum class Failure { TOO_SMALL, LEAVES_TOO_LITTLE, NOT_ENOUGH, TOO_MANY_COINS, NOT_THIS_VAULT, LAST_ADDRESS }

    private fun fail(failure: Failure, most: Long = 0L): Nothing = throw WaitingPeriodException(failure, most)

    private fun spend(coins: List<UtxoEntry>, payload: ByteArray, root: ByteArray, feeRate: Double, outputs: (Long) -> List<ContractOutput>?): RawTransaction {
        val total = ContractSpend.total(coins)
        return ContractSpend.build(
            coins = coins, redeem = redeem, lockingScript = lockingScript, arguments = ByteArray(0), tag = SPEND_TAG, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = payload, privateKey = spendKey(root, vault, index),
        ) { least ->
            val storage = outputs(least)?.let { made -> KaspaMass.storageMass(coins.map { it.utxoEntry.amount }, made.map { it.value }) } ?: 0L
            outputs(priced(least, feeRate, storage, total, MAX_FEE_SOMPI))
        }
    }

    /**
     * Puts [amount] on hold for [recipientAddress]; the rest goes to the next rule. Null sends everything one transaction can
     * carry.
     */
    fun start(amount: Long?, recipientAddress: String, coins: List<UtxoEntry>, root: ByteArray, feeRate: Double = 0.0): RawTransaction {
        val recipient = ContractSpend.script(recipientAddress)
        val hold = holdScript
        val payload = PAYLOAD_PREFIX + versioned(recipient)
        // every coin that fits, even when fewer would do: this spend shows the key, so nothing should stay behind it
        val used = usable(coins)
        val total = ContractSpend.total(used)
        fun everything(): RawTransaction = spend(used, payload, root, feeRate) { fee -> if (fee < total) listOf(ContractOutput(total - fee, hold)) else null }
        if (amount == null) return everything()
        if (ContractSpend.total(coins) <= amount) fail(Failure.NOT_ENOUGH)
        if (total <= amount) fail(Failure.TOO_MANY_COINS, total)
        // the fee is worked out on what's left before it; the chain's last address can leave nothing behind, only send everything
        val room = ContractSpend.plus(MINIMUM_SOMPI, if (feeRate > 0) MAX_FEE_SOMPI else MAX_FEE_SOMPI / 2)
        if (isLast || total - amount < room) {
            val whole = everything()
            val sent = whole.outputs[0].amount
            // Max, quoted at one rate and built at a higher one: within the most a fee can be of everything is everything
            // (audit 2026-12-17-2)
            if (sent < amount && ContractSpend.plus(amount, MAX_FEE_SOMPI) >= total) return whole
            // a hundredth of a Kaspa more or less than everything is everything, however little that is
            if (sent < amount || sent - amount >= minOf(1_000_000L, maxOf(1L, amount / 10))) {
                fail(if (isLast) Failure.LAST_ADDRESS else if (amount < MINIMUM_SOMPI) Failure.TOO_SMALL else Failure.LEAVES_TOO_LITTLE)
            }
            return whole
        }
        if (amount < MINIMUM_SOMPI) fail(Failure.TOO_SMALL)
        return spend(used, payload, root, feeRate) { fee ->
            if (total > ContractSpend.plus(amount, fee)) listOf(ContractOutput(amount, hold), ContractOutput(total - amount - fee, next)) else null
        }
    }

    /** Everything to the next rule, with no wait: for Kaspa on an address whose key has been shown. */
    fun move(coins: List<UtxoEntry>, root: ByteArray, feeRate: Double = 0.0): RawTransaction {
        if (isLast) fail(Failure.NOT_ENOUGH)
        val used = usable(coins)
        val total = ContractSpend.total(used)
        return spend(used, ByteArray(0), root, feeRate) { fee -> if (fee < total) listOf(ContractOutput(total - fee, next)) else null }
    }

    /** One coin on hold: [arguments], then the signature unless there's no key. */
    private fun spendHold(
        coin: UtxoEntry, tag: ByteArray, arguments: ByteArray = ByteArray(0), sequence: Long = 0L, privateKey: ByteArray?, destination: ByteArray,
        feeRate: Double = 0.0, cap: Long = MAX_FEE_SOMPI, sigOps: Int = 1,
    ): RawTransaction {
        val amount = coin.utxoEntry.amount
        return ContractSpend.build(
            coins = listOf(coin), redeem = holdRedeem, lockingScript = holdScript, arguments = arguments, tag = tag, sigOps = sigOps,
            lockTime = 0L, sequence = sequence, payload = ByteArray(0), privateKey = privateKey,
        ) { least ->
            val fee = priced(least, feeRate, 0L, amount, cap)
            if (fee < amount) listOf(ContractOutput(amount - fee, destination)) else null
        }
    }

    /** Past its wait: to whoever it's for, as [proof] shows. Nobody's signature is needed. */
    fun send(coin: UtxoEntry, recipientAddress: String, proof: ByteArray, feeRate: Double = 0.0): RawTransaction =
        spendHold(coin, SEND_TAG, pushed(proof), waitScore, null, ContractSpend.script(recipientAddress), feeRate)

    /** Speed Up: the same, at once, by the Recovery Phrase. */
    fun hurry(coin: UtxoEntry, recipientAddress: String, proof: ByteArray, recoveryKey: ByteArray, feeRate: Double = 0.0): RawTransaction {
        val recipient = ContractSpend.script(recipientAddress)
        val (key, shown) = own(recoveryKey)
        return spendHold(coin, HURRY_TAG, pushed(proof) + pushed(shown), privateKey = key, destination = recipient, feeRate = feeRate)
    }

    /** This rule's recovery key from the phrase's, checked against this vault, or [Failure.NOT_THIS_VAULT]. */
    private fun own(recoveryKey: ByteArray): Pair<ByteArray, ByteArray> {
        val key = placePrivateKey(recoveryKey, PhraseKey.RECOVERY, Place(vault, index)) ?: fail(Failure.NOT_THIS_VAULT)
        val shown = publicKey(key) ?: fail(Failure.NOT_THIS_VAULT)
        if (!KachatNames.blake2b256(shown).contentEquals(recoveryHash)) fail(Failure.NOT_THIS_VAULT)
        return key to shown
    }

    /** To the Safe Address, at any time until it has left: the Recovery Phrase only. */
    fun cancel(coin: UtxoEntry, recoveryKey: ByteArray, feeRate: Double = 0.0): RawTransaction {
        val (key, shown) = own(recoveryKey)
        return spendHold(coin, CANCEL_TAG, pushed(shown), privateKey = key, destination = safe, feeRate = feeRate, cap = MAX_EXIT_FEE_SOMPI)
    }

    /**
     * Put Back in Vault, at any time until it has left: the account's words. Straight to [target], a later rule of the same vault
     * (the one it's on now: iOS 75f61141, owner 2026-12-21), where everything waits again. [chain] is the vault's, for the path.
     */
    fun back(coin: UtxoEntry, target: WaitingPeriod, chain: List<WaitingPeriod>, root: ByteArray, feeRate: Double = 0.0): RawTransaction {
        // another vault's chain, or a target not on it, isn't "the last address" (iOS 953af3a1, audit 2026-12-21 L-Vaults)
        if (target.vault != vault || chain.getOrNull(target.index) != target) fail(Failure.NOT_THIS_VAULT)
        if (target.index <= index) fail(Failure.LAST_ADDRESS)
        val path = Ahead.of(chain, index).path(target.index)
        // what the contract will work out, checked here first
        if (Ahead.climb(target.lockingScript, target.index, path)?.contentEquals(ahead) != true) fail(Failure.NOT_THIS_VAULT)
        return spendHold(
            coin, BACK_TAG, pushedSmall(target.index) + pushed(path), privateKey = spendKey(root, vault, index), destination = target.lockingScript, feeRate = feeRate,
            // its ten hashes run past what one signature operation's worth of script units covers (Kaspa's engine)
            sigOps = 2,
        )
    }

    /** Everything one spend can carry from this rule to the Safe Address, at any time: the recovery key only. */
    fun recover(coins: List<UtxoEntry>, recoveryKey: ByteArray, feeRate: Double = 0.0): RawTransaction {
        val (key, shown) = own(recoveryKey)
        val used = usable(coins)
        val total = ContractSpend.total(used)
        return ContractSpend.build(
            coins = used, redeem = redeem, lockingScript = lockingScript, arguments = pushed(shown), tag = RECOVER_TAG, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = key,
        ) { least ->
            val fee = priced(least, feeRate, 0L, total)
            if (fee < total) listOf(ContractOutput(total - fee, safe)) else null
        }
    }

    // The Trusted Address (owner, 2026-12-15: a lost Recovery Phrase)

    /** Everything one spend can carry from this rule to the Trusted Address, at once: the rule's own key, from the words. */
    fun escape(coins: List<UtxoEntry>, root: ByteArray, feeRate: Double = 0.0): RawTransaction {
        val used = usable(coins)
        val total = ContractSpend.total(used)
        return ContractSpend.build(
            coins = used, redeem = redeem, lockingScript = lockingScript, arguments = pushed(trustedSecret), tag = ESCAPE_TAG, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = spendKey(root, vault, index),
        ) { least ->
            val fee = priced(least, feeRate, 0L, total, maxEscapeFeeSompi(total))
            if (fee < total) listOf(ContractOutput(total - fee, trusted)) else null
        }
    }

    /** A withdrawal on hold to the Trusted Address instead, before it leaves: the key of the rule that started it. */
    fun escapeHold(coin: UtxoEntry, root: ByteArray, feeRate: Double = 0.0): RawTransaction =
        spendHold(coin, ESCAPE_TAG, pushed(trustedSecret), privateKey = spendKey(root, vault, index), destination = trusted, feeRate = feeRate,
            cap = maxEscapeFeeSompi(coin.utxoEntry.amount))

    override fun equals(other: Any?): Boolean = this === other ||
        (other is WaitingPeriod && vault == other.vault && index == other.index && owner.contentEquals(other.owner) &&
            recoveryHash.contentEquals(other.recoveryHash) && safe.contentEquals(other.safe) && next.contentEquals(other.next) && ahead.contentEquals(other.ahead) &&
            trusted.contentEquals(other.trusted) && trustedSecret.contentEquals(other.trustedSecret))

    override fun hashCode(): Int = 31 * (31 * vault.raw.hashCode() + index) + owner.contentHashCode()

    /**
     * One rule of one vault: what its own keys from the Recovery Phrase are made for (owner, 2026-12-16: a new Safe Address every
     * time, and a recovery key of its own, all from the one phrase). The vault moves to its next rule with every spend, so a key
     * shown on chain never guards or moves anything again.
     */
    data class Place(val vault: VaultID, val index: Int) {
        /** Added to one of the phrase's two keys. Made from that key's public half, which never goes on chain itself: someone who
         *  works out one place's key can't get from it to another's, or to the phrase's. */
        internal fun tweak(base: ByteArray, what: PhraseKey): ByteArray =
            CovenantKeys.derive(base, "vault:${what.raw}:${vault.seed}:$index", 32)
    }

    /** The phrase's two keys: the one that cancels, sweeps and speeds up, and the Safe Addresses'. */
    enum class PhraseKey(val raw: String) { RECOVERY("recovery"), SAFE("safe") }

    /**
     * The tree a hold's `back` checks its output against (contracts/vault_hold.sil; iOS 75f61141 `WaitingPeriod.Ahead`): 1,024
     * leaves, leaf i the BLAKE2b of rule i's script (version and all) when i comes after the hold's rule, 32 zero bytes
     * otherwise; a node is the BLAKE2b of its two children, left first.
     */
    internal class Ahead {
        /** levels[0] the leaves, levels[DEPTH] the root */
        private val levels: List<Array<ByteArray>>

        init {
            var empty = ByteArray(32)
            levels = (0..DEPTH).map { level ->
                val same = empty
                empty = KachatNames.blake2b256(empty + empty)
                Array(WIDTH shr level) { same }
            }
        }

        val root: ByteArray get() = levels[DEPTH][0]

        fun set(place: Int, script: ByteArray) {
            if (place !in 0 until WIDTH) return
            levels[0][place] = leaf(script)
            var at = place
            for (level in 1..DEPTH) {
                at /= 2
                levels[level][at] = KachatNames.blake2b256(levels[level - 1][at * 2] + levels[level - 1][at * 2 + 1])
            }
        }

        /** The ten siblings from leaf [place] up. */
        fun path(place: Int): ByteArray {
            var at = place
            return joined(*Array(DEPTH) { level -> levels[level][at xor 1].also { at /= 2 } })
        }

        companion object {
            const val DEPTH = 10
            const val WIDTH = 1 shl DEPTH

            fun leaf(script: ByteArray): ByteArray = KachatNames.blake2b256(versioned(script))

            /** The root [path] climbs to from [script] at [place], as the contract works it out. */
            fun climb(script: ByteArray, place: Int, path: ByteArray): ByteArray? {
                if (place !in 0 until WIDTH || path.size != DEPTH * 32) return null
                var node = leaf(script)
                var at = place
                for (level in 0 until DEPTH) {
                    val sibling = path.copyOfRange(level * 32, (level + 1) * 32)
                    node = KachatNames.blake2b256(if (at % 2 == 0) node + sibling else sibling + node)
                    at /= 2
                }
                return node
            }

            /** The tree a rule's holds were made with, from its vault's whole chain. */
            fun of(chain: List<WaitingPeriod>, after: Int): Ahead =
                Ahead().apply { for (rule in chain) if (rule.index > after) set(rule.index, rule.lockingScript) }
        }
    }

    internal object Piece {
        private fun hex(text: String) = KachatNames.unhex(text)

        /** What it pays is tied to no contract: an id on it, and wallets wouldn't spend it (audit 2026-12-16 VR-1). */
        val free = hex("d520" + "00".repeat(32) + "87")
        val loop = hex("7652799f6376547978be93557a75785193537a757b75727b68".repeat(MAX_COINS))

        /** The most an escape may pay the network ([maxEscapeFeeSompi]), worked out from the total on top of the stack. */
        val escapeMost = hex("016496007804809698009f63048096980077670052790400e1f505a0630400e1f505776752797768767b757768")

        /** The end of the rule's escape and the Safe Address's: its one output is all of it but that. */
        val escapePays = hex("5379") + escapeMost + hex("7600c25779527994a26975757575757575757551676a")

        /** The payload's prefix and the output's script after what was shown, hashed as a transaction's id is, against the outpoint. */
        val provesWho = byteArrayOf(PAYLOAD_PREFIX.size.toByte()) + PAYLOAD_PREFIX + hex("7e78c37e760d") + "TransactionID".toByteArray(Charsets.UTF_8) +
            hex("a75279ba8769")

        // the hold
        val holdStart = hex("7604") + SEND_TAG + hex("87637576825197009d75")
        val holdSend = hex("7600050000000001a569b1b2009cb4519c9b69b976") + free + hex("6978") + provesWho +
            hex("78c25279be048096980094a26975757551677604") + HURRY_TAG + hex("8763755279825197009d75788201209d75768201419d7578aa20")
        val holdHurry = hex("8769765279ac69b2009cb4519c9b69b976") + free + hex("695379") + provesWho +
            hex("78c25279be048096980094a269757575757551677604") + CANCEL_TAG + hex("876375788201209d75768201419d7578aa20")
        val holdCancel = hex("8769765279ac69b3519c69b4519c6900") + free + hex("6900c3")
        val holdEscape = hex("876900c200be0400e1f50594a269757551677604") + ESCAPE_TAG + hex("876375788201209d75768201419d757620")
        val holdEscapeMiddle = hex("ac69b3519c69b4519c6900") + free + hex("697800c37eaa20")
        val holdBack = hex("876900be") + escapeMost + hex("7600c200be527994a269757575757551677604") + BACK_TAG + hex("876375527982599f697578825197009d75768201419d757620")

        /** The output's script, hashed, climbs the ten siblings `path` holds to `ahead` (the loop, unrolled ten times). */
        val holdBackMiddle = hex("ac69b2009c69b3519c69b4519c6900c200be048096980094a269527900a253790200049f9a6978827c7551960240019c6900c3aa5379") +
            // the loop's counter as silverc pushes it: 0 for the first, then OP_1 to OP_9
            joined(*Array(10) { level ->
                byteArrayOf(if (level == 0) 0 else (0x50 + level).toByte()) +
                    hex("54797801209552790120950120937f0053795297009c63547952797e77677855797e776876aa557a7554795296557a757b757b757b75")
            }) + hex("7820")
        val holdEnd = hex("8769757575757551676a6868686868")

        // the rule
        val ruleStart = hex("7604") + SPEND_TAG + hex("876375768201419d757620")
        val ruleHold = hex("ac69b2009c6900c376")
        val ruleFirst = hex("8778")
        val ruleSecond = hex("879b6900c2b452a169b4529c6351c3")
        val ruleMiddle = hex("87697651c293776800b358a16900b3787853799458a169") + loop +
            hex("54795479048096980094a2697575757575757551677604") + RECOVER_TAG + hex("876375788201209d75768201419d7578aa20")
        val recoverMiddle = hex("8769765279ac69b4519c6900") + free + hex("6900c3")
        val recoverEnd = hex("876900b358a16900b3787853799458a169") + loop + hex("00c254790400e1f50594a2697575757575755167") +
            hex("7604") + ESCAPE_TAG + hex("876375788201209d75768201419d757620")
        val escapeMiddle = hex("ac69b4519c6900") + free + hex("697800c37eaa20")
        val ruleEnd = hex("876900b358a16900b3787853799458a169") + loop + escapePays + hex("686868")

        // the Safe Address
        val safeStart = hex("7604") + SAFE_SPEND_TAG + hex("876375768201419d757620")
        val safeMiddle = hex("ac697551677604") + ESCAPE_TAG + hex("876375788201209d75768201419d757620")
        val safeEscape = hex("ac69b4519c6900") + free + hex("697800c37eaa20")
        val safeEnd = hex("876900b358a16900b3787853799458a169") + loop + escapePays + hex("6868")
    }

    companion object {
        /** Seconds. What's offered: the words bring a vault back because there are only these. Add to them; never change or
         *  drop one. */
        val CHOICES: List<Int> = listOf(600, 3600, 43_200, 86_400, 259_200, 604_800)

        /** Any other wait picked on the wheel (owner, 2026-12-14): whole minutes, 10 minutes to 30 days. A vault's marker coin
         *  ([VaultMarker]) carries its wait. */
        const val MINIMUM_WAIT = 600
        const val MAXIMUM_WAIT = 30 * 86_400
        fun isValid(wait: Int): Boolean = wait in CHOICES || (wait % 60 == 0 && wait in MINIMUM_WAIT..MAXIMUM_WAIT)

        /** More waits a self-test checks against silverc: numbers whose top byte reads as a minus, and the longest. */
        val TEST_WAITS: List<Int> = listOf(5_400, 9_000, 864_000, MAXIMUM_WAIT)

        /** How many rules one vault's chain has, one for every spend. Never changed: every address depends on it. */
        const val CHAIN_LENGTH = 1_000

        /** Kaspa counts ten a second. */
        const val SCORE_PER_SECOND = 10L

        /** As many coins as one spend can use, and the most it can pay the network, as the contracts have them. */
        const val MAX_COINS = 8
        const val MAX_FEE_SOMPI = 10_000_000L

        /** The same for what leaves the vault for good (a sweep, a cancel, an escape): however far the network's fees rise, the
         *  way out stays open (owner, 2026-12-16). */
        const val MAX_EXIT_FEE_SOMPI = 100_000_000L

        /** An escape's, which the account's words alone can send: a hundredth of what moves, never under [MAX_FEE_SOMPI] nor over
         *  [MAX_EXIT_FEE_SOMPI] (owner, 2026-12-31). */
        fun maxEscapeFeeSompi(moving: Long): Long = minOf(MAX_EXIT_FEE_SOMPI, maxOf(MAX_FEE_SOMPI, moving / 100))

        /** The least that can be sent, or left behind: a smaller coin costs too much to keep on the network. */
        const val MINIMUM_SOMPI = 20_000_000L

        /** The least put in one: enough to send some and leave some. */
        const val MINIMUM_DEPOSIT_SOMPI = 50_000_000L

        internal val SPEND_TAG = byteArrayOf(0xb5.toByte(), 0xdb.toByte(), 0x27, 0x31)
        internal val RECOVER_TAG = byteArrayOf(0x0f, 0x92.toByte(), 0x75, 0xc2.toByte())
        internal val SEND_TAG = byteArrayOf(0xe4.toByte(), 0x45, 0xfe.toByte(), 0x19)

        /** Speed Up (owner, 2026-12-16): at once, by the Recovery Phrase. */
        internal val HURRY_TAG = byteArrayOf(0x3d, 0x12, 0xc8.toByte(), 0x2f)
        internal val CANCEL_TAG = byteArrayOf(0x76, 0x68, 0x51, 0x1c)

        /** The same tag in the rule, the hold and the Safe Address: silverc's for `escape`. */
        internal val ESCAPE_TAG = byteArrayOf(0x5c, 0x36, 0x47, 0x51)

        /** Put Back in Vault: by the account's words. */
        internal val BACK_TAG = byteArrayOf(0x8a.toByte(), 0x3a, 0xe8.toByte(), 0x21)
        internal val SAFE_SPEND_TAG = byteArrayOf(0xbf.toByte(), 0x4a, 0x16, 0x60)

        /** A start's payload: this, then the script (its version first) of who it's for, last. The hold's contract reads it there. */
        val PAYLOAD_PREFIX: ByteArray = "kvt:2:hold:".toByteArray(Charsets.UTF_8)

        internal val tagsForTest: Map<String, ByteArray>
            get() = mapOf(
                "start" to SPEND_TAG, "recover" to RECOVER_TAG, "send" to SEND_TAG, "hurry" to HURRY_TAG, "cancel" to CANCEL_TAG,
                "escape" to ESCAPE_TAG, "back" to BACK_TAG, "safeSpend" to SAFE_SPEND_TAG,
            )

        fun spendKey(root: ByteArray, vault: VaultID, index: Int): ByteArray = CovenantKeys.derive(root, "vault:${vault.seed}:$index:spend", 32)

        fun publicKey(key: ByteArray): ByteArray? = CovenantKeys.xOnly(key)

        /** A place's public key from the phrase's (x-only): K works every one out without the phrase. */
        fun placePublicKey(base: ByteArray, what: PhraseKey, place: Place): ByteArray? = CovenantKeys.xOnlyAdd(base, place.tweak(base, what))

        /** And its private key, from the phrase's. */
        fun placePrivateKey(key: ByteArray, what: PhraseKey, place: Place): ByteArray? {
            val base = publicKey(key) ?: return null
            return CovenantKeys.privateXOnlyAdd(key, place.tweak(base, what))
        }

        /** The account's key that sends a Safe Address to the Trusted Address (contracts/vault_safe.sil `escape`), from the words
         *  like every vault key. Using it shows it, so each place has its own. */
        fun safeEscapeKey(root: ByteArray, place: Place): ByteArray = CovenantKeys.derive(root, "vault:safe-escape:${place.vault.seed}:${place.index}", 32)

        /** What hides a place's Trusted Address in its contracts; shown only when the words send everything there. */
        fun trustedSecret(root: ByteArray, place: Place): ByteArray = CovenantKeys.derive(root, "vault:trusted:${place.vault.seed}:${place.index}", 32)
        fun trustedHash(trusted: ByteArray, secret: ByteArray): ByteArray = KachatNames.blake2b256(secret + versioned(trusted))

        /** A place's Safe Address, as a script public key: what a cancel or a sweep pays. */
        fun safeScript(base: ByteArray, place: Place, trusted: ByteArray, root: ByteArray): ByteArray? {
            val safeKey = placePublicKey(base, PhraseKey.SAFE, place) ?: return null
            val escape = publicKey(safeEscapeKey(root, place)) ?: return null
            return safeScript(safeKey, escape, trustedHash(trusted, trustedSecret(root, place)))
        }

        /** The Safe Address's redeem script (contracts/vault_safe.sil, owner 2026-12-15): the Recovery Phrase's second key moves it
         *  anywhere; the account's escape key only to the Trusted Address. Its script is the hash of that. */
        fun safeRedeem(safeKey: ByteArray, escapeKey: ByteArray, trustedHash: ByteArray): ByteArray =
            joined(Piece.safeStart, safeKey, Piece.safeMiddle, escapeKey, Piece.safeEscape, trustedHash, Piece.safeEnd)
        fun safeScript(safeKey: ByteArray, escapeKey: ByteArray, trustedHash: ByteArray): ByteArray =
            KachatNames.Codec.p2shScript(safeRedeem(safeKey, escapeKey, trustedHash))

        private fun rule(root: ByteArray, vault: VaultID, index: Int, recoveryKey: ByteArray, safeKey: ByteArray, trusted: ByteArray, next: ByteArray?): WaitingPeriod? {
            val place = Place(vault, index)
            val owner = publicKey(spendKey(root, vault, index)) ?: return null
            val recovery = placePublicKey(recoveryKey, PhraseKey.RECOVERY, place) ?: return null
            val safe = safeScript(safeKey, place, trusted, root) ?: return null
            return WaitingPeriod(vault, index, owner, KachatNames.blake2b256(recovery), safe, next ?: safe, Ahead().root, trusted, trustedSecret(root, place))
        }

        /** The parts of one rule that don't depend on the next one: worked out side by side, they're the work. */
        private class Parts(val owner: ByteArray, val recoveryHash: ByteArray, val safe: ByteArray, val secret: ByteArray)

        private fun parts(root: ByteArray, vault: VaultID, index: Int, recoveryKey: ByteArray, safeKey: ByteArray, trusted: ByteArray): Parts? {
            val place = Place(vault, index)
            val owner = publicKey(spendKey(root, vault, index)) ?: return null
            val recovery = placePublicKey(recoveryKey, PhraseKey.RECOVERY, place) ?: return null
            val safe = safeScript(safeKey, place, trusted, root) ?: return null
            return Parts(owner, KachatNames.blake2b256(recovery), safe, trustedSecret(root, place))
        }

        /**
         * The chain of one vault, from its last rule back: each has the script of the one after it. [recoveryKey] and [safeKey] are
         * the phrase's public ones; every rule has its own of each. Empty when a key can't be made. The keys, which are the work,
         * are made side by side.
         */
        suspend fun chain(
            root: ByteArray, vault: VaultID, recoveryKey: ByteArray, safeKey: ByteArray, trusted: ByteArray, length: Int = CHAIN_LENGTH,
        ): List<WaitingPeriod> = withContext(Dispatchers.Default) {
            if (recoveryKey.size != 32 || safeKey.size != 32 || trusted.isEmpty()) return@withContext emptyList()
            val made = coroutineScope {
                (0 until length).chunked(50).map { some ->
                    async { some.map { ensureActive(); parts(root, vault, it, recoveryKey, safeKey, trusted) } }
                }.awaitAll().flatten()
            }
            if (made.any { it == null }) return@withContext emptyList()
            val rules = ArrayList<WaitingPeriod>(length)
            var next: ByteArray? = null
            // what each rule's holds may put back into: the rules after it, so a rule's leaf goes in once it's made
            val ahead = Ahead()
            for (index in length - 1 downTo 0) {
                ensureActive()
                val part = made[index] ?: return@withContext emptyList()
                val rule = WaitingPeriod(vault, index, part.owner, part.recoveryHash, part.safe, next ?: part.safe, ahead.root, trusted, part.secret)
                rules += rule
                next = rule.lockingScript
                ahead.set(index, rule.lockingScript)
            }
            rules.asReversed().toList()
        }

        /** One rule alone, for a test. */
        internal fun ruleForTest(root: ByteArray, vault: VaultID, index: Int, recoveryKey: ByteArray, safeKey: ByteArray, trusted: ByteArray): WaitingPeriod? =
            rule(root, vault, index, recoveryKey, safeKey, trusted, null)

        internal fun joined(vararg parts: ByteArray): ByteArray {
            val out = ByteArray(parts.sumOf { it.size })
            var at = 0
            for (part in parts) {
                part.copyInto(out, at)
                at += part.size
            }
            return out
        }

        /** A script number, pushed: little-endian, with a zero on top when the last byte would read as a minus. */
        internal fun pushed(number: Long): ByteArray {
            val bytes = ArrayList<Byte>()
            var rest = number
            while (rest > 0) {
                bytes += (rest and 0xff).toByte()
                rest = rest ushr 8
            }
            if (bytes.isNotEmpty() && bytes.last() < 0) bytes += 0.toByte()
            return byteArrayOf(bytes.size.toByte()) + bytes.toByteArray()
        }

        /** A small script number as a signature script must push it: the fewest bytes (OP_0, OP_1 to OP_16, else its bytes). */
        private fun pushedSmall(number: Int): ByteArray = when (number) {
            0 -> byteArrayOf(0)
            in 1..16 -> byteArrayOf((0x50 + number).toByte())
            else -> pushed(number.toLong())
        }

        internal fun pushed(data: ByteArray): ByteArray = when {
            data.size <= 75 -> byteArrayOf(data.size.toByte()) + data
            data.size <= 255 -> byteArrayOf(0x4c, data.size.toByte()) + data
            // the hold's tail with the escape is longer than 255 (owner, 2026-12-15)
            else -> byteArrayOf(0x4d, (data.size and 0xff).toByte(), (data.size shr 8).toByte()) + data
        }

        /** A script as the contracts see it on an output: its version first. */
        internal fun versioned(script: ByteArray): ByteArray = byteArrayOf(0, 0) + script

        /** The largest first, as many as one spend can use. */
        fun usable(coins: List<UtxoEntry>): List<UtxoEntry> = coins.sortedByDescending { it.utxoEntry.amount }.take(MAX_COINS)

        /**
         * What a spend that shouldn't wait pays: its least fee at the node's own rate, [feeRate] in sompi a gram (0: the least),
         * never more than the contracts allow or a tenth of what moves (audit 2026-12-16 VA-8). [storage]: its storage mass. A
         * node ranks what waits by the fee over whichever of the two masses is larger, and a coin of 0.2 KAS carved out of a
         * larger one is fifteen times the size its bytes say: at the least fee it waited for hours (2026-12-17).
         */
        fun priced(least: Long, feeRate: Double, storage: Long = 0L, moving: Long, cap: Long = MAX_EXIT_FEE_SOMPI): Long {
            if (least <= 0 || !feeRate.isFinite() || feeRate <= 0) return least
            val wanted = maxOf(least.toDouble() / KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, storage.toDouble()) * feeRate
            val most = minOf(cap, if (moving == Long.MAX_VALUE) Long.MAX_VALUE else moving / 10).toDouble()
            return maxOf(least, minOf(wanted, most).toLong())
        }

        /** Up to eight of one Safe Address's coins to the Trusted Address: the account's escape key. [safeKey] is the phrase's
         *  public one. */
        fun escapeSafe(coins: List<UtxoEntry>, place: Place, safeKey: ByteArray, trusted: ByteArray, root: ByteArray, feeRate: Double = 0.0): RawTransaction {
            val escapeKey = safeEscapeKey(root, place)
            val escape = publicKey(escapeKey) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val key = placePublicKey(safeKey, PhraseKey.SAFE, place) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val secret = trustedSecret(root, place)
            val redeem = safeRedeem(key, escape, trustedHash(trusted, secret))
            val used = usable(coins)
            val total = ContractSpend.total(used)
            return ContractSpend.build(
                coins = used, redeem = redeem, lockingScript = KachatNames.Codec.p2shScript(redeem), arguments = pushed(secret), tag = ESCAPE_TAG,
                sigOps = 1, lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = escapeKey,
            ) { least ->
                val fee = priced(least, feeRate, 0L, total, maxEscapeFeeSompi(total))
                if (fee < total) listOf(ContractOutput(total - fee, trusted)) else null
            }
        }

        /** Up to eight of one Safe Address's coins anywhere: the Recovery Phrase's Safe Address key (`spend`). */
        fun spendSafe(
            coins: List<UtxoEntry>, place: Place, destination: ByteArray, safePrivateKey: ByteArray, trusted: ByteArray, root: ByteArray, feeRate: Double = 0.0,
        ): RawTransaction {
            val key = placePrivateKey(safePrivateKey, PhraseKey.SAFE, place) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val shown = publicKey(key) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val escape = publicKey(safeEscapeKey(root, place)) ?: throw IllegalArgumentException(ContractSpend.INVALID_ADDRESS)
            val secret = trustedSecret(root, place)
            val redeem = safeRedeem(shown, escape, trustedHash(trusted, secret))
            val used = usable(coins)
            val total = ContractSpend.total(used)
            return ContractSpend.build(
                coins = used, redeem = redeem, lockingScript = KachatNames.Codec.p2shScript(redeem), arguments = ByteArray(0), tag = SAFE_SPEND_TAG,
                sigOps = 1, lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = key,
            ) { least ->
                val fee = priced(least, feeRate, 0L, total, MAX_FEE_SOMPI)
                if (fee < total) listOf(ContractOutput(total - fee, destination)) else null
            }
        }

        /** Who a start was for, as its payload says it; null when it isn't one. */
        fun recipient(payload: ByteArray): String? {
            if (!starts(payload, PAYLOAD_PREFIX)) return null
            val script = payload.copyOfRange(PAYLOAD_PREFIX.size, payload.size)
            if (script.size <= 2 || script[0] != 0.toByte() || script[1] != 0.toByte()) return null
            return ContractSpend.addressOf(script.copyOfRange(2, script.size))?.lowercase()
        }

        /** What shows the hold's contract who a start was for: that transaction as its id hashes it, up to its payload's end before
         *  who it's for. Kept with the hold; null when the transaction isn't a start. */
        fun proof(start: RawTransaction): ByteArray? {
            val payload = start.payload?.let { runCatching { KachatNames.unhex(it) }.getOrNull() } ?: return null
            if (start.version != 0 || !starts(payload, PAYLOAD_PREFIX) || payload.size <= PAYLOAD_PREFIX.size) return null
            val whole = KaspaTransactionId.preimage(start)
            return whole.copyOfRange(0, whole.size - payload.size)
        }

        /** What a spend of one of these scripts did, by its tag; null when it isn't one of them. */
        internal fun kind(redeem: ByteArray, tag: ByteArray, payloadHex: String): ExplorerTxKind? {
            if (starts(redeem, Piece.safeStart) && ends(redeem, Piece.safeEnd)) {
                return if (tag.contentEquals(ESCAPE_TAG)) ExplorerTxKind.WAITING_ESCAPED else null
            }
            if (starts(redeem, Piece.ruleStart) && ends(redeem, Piece.ruleEnd)) {
                if (tag.contentEquals(RECOVER_TAG)) return ExplorerTxKind.WAITING_CANCELLED
                if (tag.contentEquals(ESCAPE_TAG)) return ExplorerTxKind.WAITING_ESCAPED
                if (!tag.contentEquals(SPEND_TAG)) return null
                return if (payloadHex.lowercase().startsWith(KachatNames.hex(PAYLOAD_PREFIX))) ExplorerTxKind.WAITING_HELD else ExplorerTxKind.WAITING_ADDED
            }
            if (!starts(redeem, Piece.holdStart) || !ends(redeem, Piece.holdEnd)) return null
            return when {
                tag.contentEquals(SEND_TAG) || tag.contentEquals(HURRY_TAG) -> ExplorerTxKind.WAITING_SENT
                tag.contentEquals(CANCEL_TAG) -> ExplorerTxKind.WAITING_CANCELLED
                tag.contentEquals(ESCAPE_TAG) -> ExplorerTxKind.WAITING_ESCAPED
                tag.contentEquals(BACK_TAG) -> ExplorerTxKind.WAITING_BACK
                else -> null
            }
        }

        internal fun starts(bytes: ByteArray, with: ByteArray): Boolean =
            bytes.size >= with.size && with.indices.all { bytes[it] == with[it] }

        private fun ends(bytes: ByteArray, with: ByteArray): Boolean =
            bytes.size >= with.size && with.indices.all { bytes[bytes.size - with.size + it] == with[it] }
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
                WaitingPeriod.Failure.NOT_THIS_VAULT -> covenantText(R.string.vault56_not_this_vault, "That Recovery Phrase isn't this vault's.")
                WaitingPeriod.Failure.LAST_ADDRESS -> covenantText(
                    R.string.vault56_last_address, "This is the vault's last address: send everything, or sweep it to your Safe Address.",
                )
            }
        }
}
