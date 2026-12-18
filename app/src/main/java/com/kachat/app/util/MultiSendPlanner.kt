package com.kachat.app.util

import com.kachat.app.services.RawInput
import com.kachat.app.services.RawOutputWithVersion
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.ScriptPublicKeyWithVersion
import com.kachat.app.services.UtxoEntry

// MARK: - Multi Send (iOS 01fb2214, owner 2026-12-15): several of your own addresses to one place, in one transaction

/** One of the addresses a Multi Send may spend from, with the coins it can spend now (iOS `MultiSendSource`). */
data class MultiSendSource(
    val address: String,
    val isQuantum: Boolean,
    val isChatting: Boolean,
    val coins: List<UtxoEntry>,
    /** Coins on it this send can't take (unripe mining rewards): they'd stay behind a quantum key it reveals. */
    val unspendable: Int = 0,
    /** Its own script's length, for pricing change that comes back to it. */
    val scriptLen: Int = SendFeeModel.STANDARD_SCRIPT_LEN,
)

/** A coin a Multi Send spends, with the address it leaves from. */
data class MultiSendCoin(val utxo: UtxoEntry, val address: String)

/**
 * What a Multi Send spends and where the rest goes, decided once: the Review prices it and the swipe builds it (iOS
 * `MultiSendPlan`).
 */
data class MultiSendPlan(
    val amount: Long,
    val coins: List<MultiSendCoin>,
    val change: Long,
    /** Whose Kaspa comes back: that address. [changeGoesToFresh]: not onto it but to a new quantum-protected one, since
     *  this send puts its key on chain. */
    val changeOwner: String?,
    val changeGoesToFresh: Boolean,
    val estimate: SendFeeModel.SendFeeEstimate,
    /** Max left out coins one transaction can't carry. */
    val isCapped: Boolean,
) {
    /** What leaves each address, fee included, in the order they're spent: adds up to the amount plus the fee. */
    val leaving: List<Pair<String, Long>>
        get() {
            val order = mutableListOf<String>()
            val sums = LinkedHashMap<String, Long>()
            for (coin in coins) {
                if (coin.address !in sums) order.add(coin.address)
                sums[coin.address] = UtxoMath.addingSaturated(sums[coin.address] ?: 0L, coin.utxo.utxoEntry.amount)
            }
            return order.map { address ->
                val sum = sums[address] ?: 0L
                address to if (address == changeOwner) sum - minOf(sum, change) else sum
            }
        }

    /** What the send pays the network: its fee and any change too small to keep. */
    val feeSompi: Long get() = estimate.networkFeeSompi + estimate.foldedChangeSompi
}

/** Why a Multi Send can't be planned; the screens say it in K's words ([MultiSendPlanner.Refusal]). */
class MultiSendRefusedException(val refusal: MultiSendPlanner.Refusal, val limit: Int = KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION) :
    IllegalStateException(refusal.english.replace("%d", limit.toString()))

/**
 * Multi Send's plan and its transaction (iOS 01fb2214 `KasiaTransactionBuilder.planMultiSend` / `buildMultiSendTx`).
 * Pure: checked by `MultiSendPlannerTest`, as iOS's `MultiSendSelfTest`.
 */
object MultiSendPlanner {
    /** A fresh quantum slot's script length, for pricing before one is claimed (iOS `freshSlotScript`). */
    const val FRESH_SLOT_SCRIPT_LEN = 35

    enum class Refusal(val english: String) {
        NO_COINS("No spendable UTXOs available"),
        BALANCE_TOO_LOW("Balance too low to cover fee"),
        STORAGE_MASS(KaspaUtxoSelector.SMALL_SEND_MASS_MESSAGE),
        TOO_MANY_COINS("One transaction can carry %d coins, and this needs more. Send a smaller amount, then send again for the rest."),
        NOT_ENOUGH_FOR_FEE("The addresses you picked don't hold enough for this and its network fee."),
        MORE_THAN_HELD("This is more than the addresses you picked hold."),
    }

    private class Unit(val source: MultiSendSource, val coins: List<UtxoEntry>)

    private fun sum(coins: List<UtxoEntry>): Long = coins.fold(0L) { acc, c -> UtxoMath.addingSaturated(acc, c.utxoEntry.amount) }
    private fun key(utxo: UtxoEntry) = "${utxo.outpoint.transactionId}:${utxo.outpoint.index}"

    /**
     * Picks what to spend. [amount] null is Max.
     *
     * Only as many of the addresses as the amount needs: quantum-protected ones first, each whole (its first spend puts its
     * key on chain), then regular ones coin by coin, the Chatting Address last so it stays funded. So the change is what's
     * left of the last address, and goes back to it; a quantum one's goes to a fresh slot. A coin of an earlier send whose
     * outcome is unknown ([leadingOutpoint], "txid:index") goes in first, so at most one of the two lands (M1).
     */
    fun plan(
        sources: List<MultiSendSource>,
        amount: Long?,
        recipientScriptLen: Int,
        extraFeeSompi: Long = 0L,
        leadingOutpoint: String? = null,
    ): MultiSendPlan {
        val funded = sources.filter { it.coins.isNotEmpty() }
        if (funded.isEmpty()) throw MultiSendRefusedException(Refusal.NO_COINS)
        val quantum = funded.filter { it.isQuantum }.sortedByDescending { sum(it.coins) }
        val regular = funded.filter { !it.isQuantum }
            .sortedWith(compareBy<MultiSendSource>({ if (it.isChatting) 1 else 0 }, { -sum(it.coins) }))
        val units = quantum.map { Unit(it, KaspaUtxoSelector.quantumSourceCoins(it.coins, leadingOutpoint = null)) }.toMutableList()
        for (source in regular) {
            units += source.coins.sortedByDescending { it.utxoEntry.amount }.map { Unit(source, listOf(it)) }
        }
        if (leadingOutpoint != null) {
            val at = units.indexOfFirst { unit -> unit.coins.any { key(it).equals(leadingOutpoint, ignoreCase = true) } }
            if (at > 0) units.add(0, units.removeAt(at))
        }

        val used = mutableListOf<Unit>()
        var coinCount = 0
        var total = 0L
        var leftOut = false

        fun feeFor(amount: Long, changeScriptLen: Int?): Long {
            val outputs = listOfNotNull(recipientScriptLen, changeScriptLen)
            val sizes = used.flatMap { unit ->
                unit.coins.map {
                    (if (unit.source.isQuantum) KaspaMass.KIP22_SIGNATURE_SCRIPT_LEN else KaspaMass.SCHNORR_SIGNATURE_SCRIPT_LEN).toLong()
                }
            }
            val mass = KaspaMass.calculateMass(numInputs = sizes.size, outputScriptLens = outputs, payloadSize = 0, sigScriptLens = sizes)
            return KaspaMass.calculateFee(mass, KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM) + KaspaUtxoSelector.FEE_BUFFER_SOMPI + extraFeeSompi
        }

        /** Whose the change is: the last address spent from, or, when the change is more than that one put in, one that
         *  put in enough. */
        fun owner(change: Long): MultiSendSource? {
            val spent = HashMap<String, Long>()
            for (unit in used) spent[unit.source.address] = UtxoMath.addingSaturated(spent[unit.source.address] ?: 0L, sum(unit.coins))
            val covers = { source: MultiSendSource -> (spent[source.address] ?: 0L) >= change }
            return used.lastOrNull()?.source?.takeIf(covers)
                ?: used.map { it.source }.lastOrNull { !it.isQuantum && covers(it) }
                ?: used.map { it.source }.lastOrNull(covers)
        }

        fun plan(amount: Long, change: Long, owner: MultiSendSource?, networkFee: Long, folded: Long): MultiSendPlan {
            val quantumSources = used.filter { it.source.isQuantum }.associate { it.source.address to it.source }
            val quantumSpent = used.filter { it.source.isQuantum }.sumOf { it.coins.size }
            val behind = quantumSources.values.sumOf { it.coins.size + it.unspendable } - quantumSpent
            val estimate = SendFeeModel.SendFeeEstimate(
                networkFeeSompi = networkFee,
                foldedChangeSompi = folded,
                coinsLeftBehind = maxOf(0, behind),
                spentOutpoints = used.flatMap { unit -> unit.coins.map(::key) }.toSet(),
            )
            return MultiSendPlan(
                amount = amount,
                coins = used.flatMap { unit -> unit.coins.map { MultiSendCoin(it, unit.source.address) } },
                change = change,
                changeOwner = if (change > 0) owner?.address else null,
                changeGoesToFresh = change > 0 && owner?.isQuantum != false,
                estimate = estimate,
                isCapped = leftOut,
            )
        }

        fun changeScriptLen(source: MultiSendSource?): Int =
            if (source == null || source.isQuantum) FRESH_SLOT_SCRIPT_LEN else source.scriptLen

        var folded: MultiSendPlan? = null
        var blockedByStorageMass = false
        for (unit in units) {
            // enough already but for a little dust: never another quantum key on chain just to keep that
            if (folded != null && unit.source.isQuantum) continue
            if (coinCount + unit.coins.size > KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION) {
                leftOut = true
                continue
            }
            used.add(unit)
            coinCount += unit.coins.size
            for (coin in unit.coins) total = UtxoMath.add(total, coin.utxoEntry.amount)
            if (amount == null || total <= amount) continue
            val inputs = used.flatMap { u -> u.coins.map { it.utxoEntry.amount } }

            // the change kept, whenever the network allows it (as `selectUtxosForPayment`)
            val payer = owner(total - amount) ?: used.lastOrNull()?.source
            val feeWithChange = feeFor(amount, changeScriptLen(payer))
            if (total - amount >= feeWithChange) {
                val change = total - amount - feeWithChange
                if (KaspaMass.fitsStorageMass(inputs, listOf(amount, change))) {
                    folded?.let { if (it.estimate.networkFeeSompi + it.estimate.foldedChangeSompi <= feeWithChange) return it }
                    return plan(amount, change, payer, feeWithChange, 0L)
                }
            }
            // else only dust goes to the fee: another coin is tried first
            val feeNoChange = feeFor(amount, null)
            if (total - amount >= feeNoChange) {
                val rest = total - amount - feeNoChange
                if (rest <= KaspaUtxoSelector.MAX_FOLDED_CHANGE_SOMPI && KaspaMass.fitsStorageMass(inputs, listOf(amount))) {
                    if (folded == null) folded = plan(amount, 0L, null, feeNoChange, rest)
                } else {
                    blockedByStorageMass = true
                }
            }
        }

        if (amount == null) {
            val fee = feeFor(0L, null)
            if (total <= fee) throw MultiSendRefusedException(Refusal.BALANCE_TOO_LOW)
            return plan(total - fee, 0L, null, fee, 0L)
        }
        folded?.let { return it }
        if (blockedByStorageMass) throw MultiSendRefusedException(Refusal.STORAGE_MASS)
        if (leftOut) throw MultiSendRefusedException(Refusal.TOO_MANY_COINS)
        if (total > amount) throw MultiSendRefusedException(Refusal.NOT_ENOUGH_FOR_FEE)
        throw MultiSendRefusedException(Refusal.MORE_THAN_HELD)
    }

    /** One address's key, and a quantum one's redeem script. */
    class Signer(val privateKey: ByteArray, val redeemScript: ByteArray?)

    /**
     * The transaction of a plan (iOS `buildMultiSendTx`). [signers]: each address's key, and a quantum one's redeem
     * script. A coin is only ever signed as the address it sits on.
     */
    fun build(
        plan: MultiSendPlan,
        recipientAddress: String,
        changeAddress: String?,
        signers: Map<String, Signer>,
    ): RawTransaction {
        val recipientScript = KaspaAddress.getScriptPublicKey(recipientAddress)
        val outputs = mutableListOf(RawOutputWithVersion(plan.amount, ScriptPublicKeyWithVersion(recipientScript, 0)))
        if (plan.change > 0) {
            requireNotNull(changeAddress) { "Invalid change address" }
            outputs.add(RawOutputWithVersion(plan.change, ScriptPublicKeyWithVersion(KaspaAddress.getScriptPublicKey(changeAddress), 0)))
        }
        val inputSigners = plan.coins.map { coin ->
            val signer = signers[coin.address]
            val ownScript = runCatching { KaspaAddress.getScriptPublicKey(coin.address) }.getOrNull()
            if (signer == null || ownScript == null || !ownScript.equals(coin.utxo.utxoEntry.scriptPublicKey.scriptPublicKey, ignoreCase = true)) {
                throw IllegalStateException("Could not derive this spending address")
            }
            signer
        }
        val unsigned = RawTransaction(
            inputs = plan.coins.map { RawInput(previousOutpoint = it.utxo.outpoint, signatureScript = "") },
            outputs = outputs,
            gas = 0,
            payload = null,
        )
        val utxos = plan.coins.map { it.utxo }
        val signed = unsigned.inputs.mapIndexed { index, input ->
            val signer = inputSigners[index]
            val utxo = utxos[index]
            val hash = KaspaTransactionSigner.calculateSighash(unsigned, index, utxo.utxoEntry.amount, utxo.utxoEntry.scriptPublicKey.scriptPublicKey)
            val signature = Schnorr.sign(hash, signer.privateKey)
            val redeemPush = signer.redeemScript?.let { KnsInscriptionScript.canonicalPush(it) } ?: ByteArray(0)
            val script = ByteArray(66 + redeemPush.size)
            script[0] = 0x41
            signature.copyInto(script, 1)
            script[65] = 0x01
            redeemPush.copyInto(script, 66)
            input.copy(signatureScript = script.joinToString("") { "%02x".format(it) })
        }
        return unsigned.copy(inputs = signed)
    }
}
