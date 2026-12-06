package com.kachat.app.services.covenants

import com.kachat.app.services.RawInput
import com.kachat.app.services.RawOutputWithVersion
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.ScriptPublicKeyWithVersion
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.Schnorr

/** One output of a contract's spend. */
class ContractOutput(val value: Long, val script: ByteArray)

/**
 * Spends coins on K's own contract addresses (iOS bbb15042 `KasiaTransactionBuilder.buildContractSpend`).
 * Pure: nothing here reads a key from the wallet or reaches the network.
 */
object ContractSpend {
    /** No coins, or not enough for the network fee. The English sentences `UserFacingError` translates. */
    const val NO_COINS = "No coins to spend"
    const val TOO_SMALL = "Amount is too small to cover the network fee"

    /** The whole amount of some coins, never past Long.MAX (iOS `addingSaturated`). */
    internal fun total(coins: Iterable<UtxoEntry>): Long = coins.fold(0L) { sum, coin -> plus(sum, coin.utxoEntry.amount) }

    internal fun plus(a: Long, b: Long): Long {
        val more = b.coerceAtLeast(0L)
        return if (a > Long.MAX_VALUE - more) Long.MAX_VALUE else a + more
    }

    /** A P2SH script's address on the network the app runs on. */
    internal fun address(lockingScript: ByteArray): String =
        KaspaAddress.encode(com.kachat.app.util.KaspaNetwork.hrp, 0x08, lockingScript.copyOfRange(2, 34))

    /** An address's script public key; throws the app's "Invalid Kaspa address format." for anything else. */
    internal fun script(address: String): ByteArray =
        runCatching { KachatNames.unhex(KaspaAddress.getScriptPublicKey(address)) }.getOrNull()
            ?: throw IllegalArgumentException(INVALID_ADDRESS)

    internal const val INVALID_ADDRESS = "Invalid Kaspa address format."

    /**
     * Spends everything on one of K's own contract addresses to one output, the fee out of it: each input is
     * signed, then the contract's dispatch tag, then its script. [sigOps] is what the script holds, not what runs.
     */
    fun build(
        coins: List<UtxoEntry>, redeem: ByteArray, lockingScript: ByteArray, tag: ByteArray, sigOps: Int,
        lockTime: Long, to: String, privateKey: ByteArray,
    ): RawTransaction {
        val target = script(to)
        val total = total(coins)
        return build(
            coins, redeem, lockingScript, arguments = ByteArray(0), tag = tag, sigOps = sigOps,
            lockTime = lockTime, sequence = 0L, payload = ByteArray(0), privateKey = privateKey,
        ) { fee -> if (total > fee) listOf(ContractOutput(total - fee, target)) else null }
    }

    /**
     * Spends coins of one contract. Each signature script is [arguments] (already pushed), the signature unless
     * [privateKey] is null, [tag], then the script itself. [outputs] is asked with the network fee, and answers
     * null when there isn't enough for it.
     */
    fun build(
        coins: List<UtxoEntry>, redeem: ByteArray, lockingScript: ByteArray, arguments: ByteArray, tag: ByteArray, sigOps: Int,
        lockTime: Long, sequence: Long, payload: ByteArray, privateKey: ByteArray?,
        outputs: (fee: Long) -> List<ContractOutput>?,
    ): RawTransaction {
        if (coins.isEmpty()) throw IllegalStateException(NO_COINS)
        // any length: the network took the 520-byte limit on one piece of a script away with covenants
        val tail = byteArrayOf(tag.size.toByte()) + tag + KachatNames.Codec.pushData(redeem)
        val payloadHex = if (payload.isEmpty()) null else KachatNames.hex(payload)
        fun transaction(made: List<ContractOutput>, scripts: List<ByteArray>) = RawTransaction(
            version = 0,
            inputs = coins.mapIndexed { i, coin ->
                RawInput(previousOutpoint = coin.outpoint, signatureScript = KachatNames.hex(scripts[i]), sequence = sequence, sigOpCount = sigOps)
            },
            outputs = made.map { RawOutputWithVersion(it.value, ScriptPublicKeyWithVersion(KachatNames.hex(it.script), 0)) },
            lockTime = lockTime,
            payload = payloadHex,
        )
        val free = outputs(0L) ?: throw IllegalStateException(TOO_SMALL)
        val scriptLength = arguments.size + (if (privateKey == null) 0 else SIGNATURE_LENGTH) + tail.size
        // iOS `computeComputeMass` / `estimateTransactionByteCount` at the network's minimum
        val fee = KaspaMass.calculateFee(
            KaspaMass.calculateMass(
                numInputs = coins.size, outputScriptLens = free.map { it.script.size }, payloadSize = payload.size,
                sigOpCountPerInput = sigOps, sigScriptLens = List(coins.size) { scriptLength.toLong() },
            ),
            KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM,
        )
        val paid = outputs(fee)
        if (paid == null || !KaspaMass.fitsStorageMass(coins.map { it.utxoEntry.amount }, paid.map { it.value })) {
            throw IllegalStateException(TOO_SMALL)
        }
        if (privateKey == null) return transaction(paid, coins.map { arguments + tail })
        val unsigned = transaction(paid, coins.map { ByteArray(0) })
        val lockingHex = KachatNames.hex(lockingScript)
        return transaction(paid, coins.mapIndexed { index, coin ->
            val sighash = KaspaTransactionSigner.calculateSighash(unsigned, index, coin.utxoEntry.amount, lockingHex)
            val signature = Schnorr.sign(sighash, privateKey)
            sighash.fill(0)
            arguments + byteArrayOf(0x41) + signature + byteArrayOf(0x01) + tail
        })
    }

    /** `0x41`, a 64-byte signature and the sighash type. */
    private const val SIGNATURE_LENGTH = 66
}
