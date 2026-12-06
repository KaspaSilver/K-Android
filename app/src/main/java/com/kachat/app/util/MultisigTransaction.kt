package com.kachat.app.util

import androidx.annotation.StringRes
import com.kachat.app.R
import com.kachat.app.services.Outpoint
import com.kachat.app.services.RawInput
import com.kachat.app.services.RawOutputWithVersion
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.ScriptPublicKeyWithVersion
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames

/**
 * A multisig spend as it goes round its cosigners (iOS 345a03c3 `MultisigTransaction.swift`): a KSPT whose
 * every input is this group's, with the signatures collected so far. One read from a code or pasted text
 * is trusted for nothing: each input's script is rebuilt from the group's own keys, each output marked as
 * the group's is too, and every signature is checked against its key over the transaction itself. Nothing
 * here can sign.
 *
 * Immutable: [adding] gives a new one. Scripts and signatures are kept as lowercase hex. [read] and
 * [build] work through keys and signatures: call them off the main thread.
 */
class MultisigTransaction private constructor(
    val group: MultisigGroup,
    val inputs: List<Input>,
    val outputs: List<Output>,
) {
    data class Input(
        val txId: String,
        /** A u32's bits, as everywhere in the app. */
        val index: Int,
        val amount: Long,
        val place: MultisigPlace,
        val address: String,
        val scriptHex: String,
        val redeemHex: String,
        /** By key position (cosigner number): a 64-byte signature, in hex, that has been checked. */
        val signatures: Map<Int, String> = emptyMap(),
    ) {
        val outpoint: String get() = outpointKey(txId, index)
    }

    data class Output(
        val amount: Long,
        val scriptHex: String,
        val address: String,
        /** Set when the group's own keys make this address: change. */
        val place: MultisigPlace?,
    )

    /** A coin to spend, with where its address is in the group. */
    class Coin(val utxo: UtxoEntry, val place: MultisigPlace)

    /** An output to build; [place] when it's the group's own. */
    class NewOutput(val address: String, val amount: Long, val place: MultisigPlace?)

    enum class Failure(@StringRes internal val text: Int) {
        /** Not a multisig request, or one with terms K doesn't send (a lock time, a payload, a covenant). */
        NOT_A_REQUEST(R.string.msig345_not_a_request),

        /** Its coins aren't this wallet's. */
        OTHER_WALLET(R.string.msig345_other_wallet),

        /** A signature that doesn't check out. */
        BAD_SIGNATURE(R.string.msig345_bad_signature),

        /** The reply is for another transaction than the one shown. */
        OTHER_TRANSACTION(R.string.msig345_other_transaction),

        /** The reply adds no signature that wasn't there. */
        NOTHING_NEW(R.string.msig345_nothing_new),
        NOT_COMPLETE(R.string.msig345_not_complete),
    }

    // What it does

    val totalIn: Long get() = sum(inputs) { it.amount }
    val totalOut: Long get() = sum(outputs) { it.amount }
    val fee: Long get() = totalIn - totalOut

    /** Outputs that leave the wallet. */
    val payments: List<Output> get() = outputs.filter { it.place == null }

    /** All of it: one made elsewhere can have several. */
    val change: Long get() = sum(outputs.filter { it.place != null }) { it.amount }

    /** The cosigners (by number) who have signed every input. */
    val signers: Set<Int> by lazy {
        inputs.drop(1).fold(inputs.firstOrNull()?.signatures?.keys.orEmpty().toSet()) { held, input -> held intersect input.signatures.keys }
    }
    val isComplete: Boolean get() = signers.size >= group.required

    /** The request, with every signature collected: a KasSigner checks the ones already in. */
    fun kspt(): ByteArray = KsptCodec.encodeGroup(
        inputs = inputs.map { input ->
            KsptCodec.GroupInput(
                input = KsptCodec.UnsignedInput(
                    prevTxId = input.txId, prevIndex = input.index, amountSompi = input.amount, sequence = 0L,
                    sigOpCount = group.total, spkVersion = 0, spkScriptHex = input.scriptHex,
                ),
                redeem = bytesFromHex(input.redeemHex) ?: ByteArray(0),
                hint = KsptCodec.GroupHint(input.place.cosigner.toLong(), input.place.chain.toLong(), input.place.index.toLong()),
                signatures = input.signatures.map { (position, signature) ->
                    KsptCodec.DecodedSignature(pubkeyPos = position, sighashType = SIGHASH_ALL, signatureHex = signature)
                },
            )
        },
        outputs = outputs.map { KsptCodec.UnsignedOutput(valueSompi = it.amount, spkVersion = 0, spkScriptHex = it.scriptHex) },
        outputHints = outputs.map { output ->
            output.place?.let { KsptCodec.GroupHint(it.cosigner.toLong(), it.chain.toLong(), it.index.toLong()) }
        },
    )

    // Collecting signatures

    /** The same transaction, whoever has signed it. */
    fun isSameTransaction(other: MultisigTransaction): Boolean {
        if (group != other.group || outputs.size != other.outputs.size || inputs.size != other.inputs.size) return false
        return inputs.zip(other.inputs).all { (a, b) -> a.outpoint == b.outpoint && a.amount == b.amount && a.scriptHex == b.scriptHex } &&
            outputs.zip(other.outputs).all { (a, b) -> a.amount == b.amount && a.scriptHex == b.scriptHex }
    }

    /** This one with a reply's signatures too. The reply has been read by [read], so each is checked
     *  already. Throws [MultisigTransactionException] for another transaction, or one adding nothing. */
    fun adding(reply: MultisigTransaction): MultisigTransaction {
        if (!isSameTransaction(reply)) throw MultisigTransactionException(Failure.OTHER_TRANSACTION)
        val merged = MultisigTransaction(
            group,
            // the one already held stays: the same cosigner signing twice is no conflict
            inputs.mapIndexed { i, input -> input.copy(signatures = reply.inputs[i].signatures + input.signatures) },
            outputs,
        )
        if (merged.signers.size <= signers.size) throw MultisigTransactionException(Failure.NOTHING_NEW)
        return merged
    }

    /** The same for every copy of it, signed or not: a transaction's id leaves the signatures out. */
    val txId: String by lazy { KaspaTransactionId.compute(rpc(null)) }

    // Sending it

    /** Ready for the network: the lowest M signatures in key order, then the redeem script. Throws
     *  [Failure.NOT_COMPLETE]. */
    fun finished(): RawTransaction {
        val signing = signers.sorted().take(group.required)
        if (signing.size != group.required) throw MultisigTransactionException(Failure.NOT_COMPLETE)
        return rpc(inputs.map { input ->
            val script = StringBuilder()
            for (position in signing) {
                val signature = input.signatures[position] ?: throw MultisigTransactionException(Failure.NOT_COMPLETE)
                script.append("41").append(signature).append("01")
            }
            val redeemLength = input.redeemHex.length / 2
            // OP_PUSHDATA1 past 75: at most 168 bytes for five keys
            if (redeemLength > 75) script.append("4c")
            script.append(byteArrayOf(redeemLength.toByte()).toHex()).append(input.redeemHex)
            script.toString()
        })
    }

    private fun rpc(scripts: List<String>?): RawTransaction = raw(group, inputs, outputs, scripts)

    override fun equals(other: Any?): Boolean =
        this === other || (other is MultisigTransaction && group == other.group && inputs == other.inputs && outputs == other.outputs)

    override fun hashCode(): Int = 31 * (31 * group.hashCode() + inputs.hashCode()) + outputs.hashCode()

    companion object {
        private const val SIGHASH_ALL = 0x01

        /** "txid:index", the key every coin goes by here. */
        fun outpointKey(txId: String, index: Int): String = "${txId.lowercase()}:${index.toUInt()}"
        fun outpointKey(utxo: UtxoEntry): String = outpointKey(utxo.outpoint.transactionId, utxo.outpoint.index)

        /** Never past Long.MAX (iOS `addingSaturated`). */
        internal fun <T> sum(items: Iterable<T>, amount: (T) -> Long): Long {
            var total = 0L
            for (item in items) {
                val value = amount(item).coerceAtLeast(0L)
                total = if (total > Long.MAX_VALUE - value) Long.MAX_VALUE else total + value
            }
            return total
        }

        private fun fail(failure: Failure): Nothing = throw MultisigTransactionException(failure)

        /** Builds one. Throws [MultisigTransactionException], or IllegalArgumentException for an address
         *  that isn't one. */
        fun build(group: MultisigGroup, coins: List<Coin>, outputs: List<NewOutput>): MultisigTransaction {
            val ins = coins.map { coin ->
                val script = group.lockingScript(coin.place).toHex()
                if (script != coin.utxo.utxoEntry.scriptPublicKey.scriptPublicKey.lowercase()) fail(Failure.OTHER_WALLET)
                Input(
                    txId = coin.utxo.outpoint.transactionId.lowercase(), index = coin.utxo.outpoint.index,
                    amount = coin.utxo.utxoEntry.amount, place = coin.place, address = group.address(coin.place),
                    scriptHex = script, redeemHex = group.redeem(coin.place).toHex(),
                )
            }
            val outs = outputs.map { output ->
                val script = runCatching { KaspaAddress.getScriptPublicKey(output.address) }.getOrNull()
                    ?: throw IllegalArgumentException(INVALID_ADDRESS_MESSAGE)
                if (output.place != null && group.lockingScript(output.place).toHex() != script) fail(Failure.OTHER_WALLET)
                Output(amount = output.amount, scriptHex = script, address = output.address, place = output.place)
            }
            val transaction = MultisigTransaction(group, ins, outs)
            if (ins.isEmpty() || outs.isEmpty() || outs.any { it.amount <= 0L } || ins.any { it.amount <= 0L } ||
                transaction.totalIn < transaction.totalOut
            ) fail(Failure.NOT_A_REQUEST)
            return transaction
        }

        internal const val INVALID_ADDRESS_MESSAGE = "Invalid Kaspa address format."

        /** Reads a KSPT against [group]: everything in it rebuilt or verified. Throws
         *  [MultisigTransactionException]. */
        fun read(kspt: ByteArray, group: MultisigGroup): MultisigTransaction {
            val decoded = KsptCodec.decode(kspt).getOrNull() ?: fail(Failure.NOT_A_REQUEST)
            if (decoded.version != KsptCodec.VERSION_V6 || decoded.txVersion != 0 || decoded.lockTime != 0L || decoded.gas != 0L ||
                decoded.payloadHex.isNotEmpty() || !decoded.subnetworkIdHex.all { it == '0' }
            ) fail(Failure.NOT_A_REQUEST)
            val inputPlaces = HashMap<Int, KsptCodec.GroupHint>()
            val outputPlaces = HashMap<Int, KsptCodec.GroupHint>()
            for (record in decoded.records) {
                when (record) {
                    is KsptCodec.Record.InputHintRecord -> inputPlaces[record.index] = KsptCodec.GroupHint(record.cosigner, record.chain, record.addrIndex)
                    is KsptCodec.Record.OutputHint -> outputPlaces[record.index] = KsptCodec.GroupHint(record.cosigner, record.chain, record.addrIndex)
                    // covenants, or another kind of wallet's inputs
                    else -> fail(Failure.NOT_A_REQUEST)
                }
            }

            val seen = HashSet<String>()
            val inputs = decoded.inputs.mapIndexed { i, input ->
                val hint = inputPlaces[i] ?: fail(Failure.NOT_A_REQUEST)
                val place = placeOf(hint, group) ?: fail(Failure.OTHER_WALLET)
                val redeem = runCatching { group.redeem(place) }.getOrNull() ?: fail(Failure.OTHER_WALLET)
                val redeemHex = redeem.toHex()
                if (input.spkVersion != 0 || input.redeemScriptHex != redeemHex ||
                    KachatNames.Codec.p2shScript(redeem).toHex() != input.spkScriptHex
                ) fail(Failure.OTHER_WALLET)
                // Exactly what a spend of this group commits: one signature operation a key, no relative lock.
                if (input.sigOpCount != group.total || input.sequence != 0L ||
                    !seen.add(outpointKey(input.prevTxId, input.prevIndex))
                ) fail(Failure.NOT_A_REQUEST)
                Input(
                    txId = input.prevTxId, index = input.prevIndex, amount = input.amountSompi, place = place,
                    address = group.address(place), scriptHex = input.spkScriptHex, redeemHex = redeemHex,
                )
            }
            val outputs = decoded.outputs.mapIndexed { i, output ->
                if (output.spkVersion != 0 || output.valueSompi <= 0L) fail(Failure.NOT_A_REQUEST)
                val address = addressPaidBy(output.spkScriptHex) ?: fail(Failure.NOT_A_REQUEST)
                val place = outputPlaces[i]?.let { hint ->
                    val own = placeOf(hint, group) ?: fail(Failure.OTHER_WALLET)
                    if (runCatching { group.lockingScript(own).toHex() }.getOrNull() != output.spkScriptHex) fail(Failure.OTHER_WALLET)
                    own
                }
                Output(amount = output.valueSompi, scriptHex = output.spkScriptHex, address = address, place = place)
            }
            if (sum(inputs) { it.amount } < sum(outputs) { it.amount }) fail(Failure.NOT_A_REQUEST)

            // last: the hashes are over everything above
            val unsigned = raw(group, inputs, outputs, null)
            val signed = inputs.mapIndexed { i, input ->
                val found = decoded.inputs[i].signatures
                if (found.isEmpty()) return@mapIndexed input
                val hash = KaspaTransactionSigner.calculateSighash(unsigned, i, input.amount, input.scriptHex)
                val keys = group.keys(input.place)
                input.copy(signatures = found.associate { signature ->
                    val bytes = bytesFromHex(signature.signatureHex)
                    if (signature.sighashType != SIGHASH_ALL || bytes == null || bytes.size != 64 || signature.pubkeyPos !in keys.indices ||
                        !Schnorr.verify(hash, bytes, keys[signature.pubkeyPos])
                    ) fail(Failure.BAD_SIGNATURE)
                    signature.pubkeyPos to signature.signatureHex
                })
            }
            return MultisigTransaction(group, signed, outputs)
        }

        /** A hint as a place of [group]'s; null when it can't be one. */
        private fun placeOf(hint: KsptCodec.GroupHint, group: MultisigGroup): MultisigPlace? =
            if (hint.cosigner in 0 until group.total.toLong() && hint.chain in 0L..1L && hint.addrIndex in 0 until 0x8000_0000L) {
                MultisigPlace(hint.cosigner.toInt(), hint.chain.toInt(), hint.addrIndex.toInt())
            } else null

        private fun raw(group: MultisigGroup, inputs: List<Input>, outputs: List<Output>, scripts: List<String>?): RawTransaction =
            RawTransaction(
                version = 0,
                inputs = inputs.mapIndexed { i, input ->
                    RawInput(
                        previousOutpoint = Outpoint(transactionId = input.txId, index = input.index),
                        signatureScript = scripts?.get(i) ?: "", sequence = 0L, sigOpCount = group.total,
                    )
                },
                outputs = outputs.map { RawOutputWithVersion(amount = it.amount, scriptPublicKey = ScriptPublicKeyWithVersion(it.scriptHex, 0)) },
            )

        /** The mainnet address a key's or a script hash's output pays. */
        internal fun addressPaidBy(scriptHex: String): String? {
            val bytes = bytesFromHex(scriptHex) ?: return null
            fun at(i: Int): Int = bytes[i].toInt() and 0xFF
            val hrp = KaspaNetwork.Type.MAINNET.hrp
            if (bytes.size == 34 && at(0) == 0x20 && at(33) == 0xAC) return KaspaAddress.encode(hrp, 0x00, bytes.copyOfRange(1, 33))
            if (bytes.size == 35 && at(0) == 0x21 && at(34) == 0xAB) return KaspaAddress.encode(hrp, 0x01, bytes.copyOfRange(1, 34))
            if (bytes.size == 35 && at(0) == 0xAA && at(1) == 0x20 && at(34) == 0x87) return KaspaAddress.encode(hrp, 0x08, bytes.copyOfRange(2, 34))
            return null
        }
    }
}

/** A multisig transaction K won't use; [message] is the localized reason. */
class MultisigTransactionException(val failure: MultisigTransaction.Failure) : IllegalArgumentException() {
    override val message: String get() = multisigText(failure.text, failure.name)
}
