package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.kachat.app.services.Outpoint
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.ScriptPublicKey
import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionOutput
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoData
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaTransactionId

/** What the gift and waiting period tests share: made-up coins and transactions, never real ones. */
internal object CovenantFixtures {
    const val KAS = 100_000_000L

    fun bytes(value: Int, count: Int = 32) = ByteArray(count) { value.toByte() }
    fun txId(n: Int): String = "%02x".format(n).repeat(32)

    fun coin(txId: String, index: Int, amount: Long, script: ByteArray, address: String = "", score: Long = 1L) = UtxoEntry(
        address = address,
        outpoint = Outpoint(txId, index),
        utxoEntry = UtxoData(amount = amount, scriptPublicKey = ScriptPublicKey(KachatNames.hex(script)), blockDaaScore = score, isCoinbase = false),
    )

    class Spent(val txId: String, val index: Int, val address: String, val amount: Long = 0L, val signatureScript: String = "")

    fun transaction(
        id: String, spends: List<Spent> = emptyList(), pays: List<Pair<String, Long>> = emptyList(),
        at: Long? = 1_000L, payload: String? = null, isAccepted: Boolean? = true,
    ) = TransactionResponse(
        transactionId = id,
        inputsOrNull = spends.map {
            TransactionInput(
                previousOutpointHash = it.txId, previousOutpointIndex = it.index, previousOutpointAddress = it.address,
                previousOutpointAmount = it.amount, signatureScript = it.signatureScript,
            )
        },
        outputs = pays.mapIndexed { i, (address, amount) -> TransactionOutput(amount = amount, scriptPublicKey = "", scriptPublicKeyAddress = address, index = i) },
        blockTime = at,
        payload = payload?.let { KachatNames.hex(it.toByteArray()) },
        isAccepted = isAccepted,
    )

    /** One transaction as the Rust checkers in the iPhone repository read it. */
    fun json(name: String, transaction: RawTransaction, coins: List<UtxoEntry>): JsonObject {
        val byName = coins.associateBy { coinName(it) }
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("id", KaspaTransactionId.compute(transaction))
            addProperty("payload", transaction.payload.orEmpty())
            addProperty("lockTime", transaction.lockTime)
            add("outputs", JsonArray().apply {
                transaction.outputs.forEach { output ->
                    add(JsonObject().apply {
                        addProperty("value", output.amount)
                        addProperty("script", output.scriptPublicKey.scriptPublicKey)
                    })
                }
            })
            add("inputs", JsonArray().apply {
                transaction.inputs.forEach { input ->
                    val coin = byName.getValue(coinName(input.previousOutpoint.transactionId, input.previousOutpoint.index))
                    add(JsonObject().apply {
                        addProperty("txId", input.previousOutpoint.transactionId)
                        addProperty("index", input.previousOutpoint.index)
                        addProperty("sequence", input.sequence)
                        addProperty("sigOps", input.sigOpCount)
                        addProperty("signatureScript", input.signatureScript)
                        addProperty("amount", coin.utxoEntry.amount)
                        addProperty("script", coin.utxoEntry.scriptPublicKey.scriptPublicKey)
                    })
                }
            })
        }
    }
}
