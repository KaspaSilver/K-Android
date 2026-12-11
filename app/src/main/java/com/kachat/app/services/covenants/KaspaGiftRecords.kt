package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** What became of a gift, as far as is known (iOS bbb15042 `KaspaGiftManager.State`). */
sealed class KaspaGiftState {
    /** Not looked at yet, or the network couldn't be asked. */
    object Unknown : KaspaGiftState()

    /** The Kaspa isn't on its address (yet). */
    object Empty : KaspaGiftState()
    data class Waiting(val amount: Long) : KaspaGiftState()

    /** What was in it, when known. */
    data class Opened(val amount: Long?) : KaspaGiftState()
    data class Returned(val amount: Long?) : KaspaGiftState()

    val isOver: Boolean get() = this is Opened || this is Returned

    /** What's in it, or was, when known. */
    val sompi: Long?
        get() = when (this) {
            is Waiting -> amount
            is Opened -> amount
            is Returned -> amount
            Unknown, Empty -> null
        }

    /** "opened:500000000" or "returned:500000000", for those that are over: how they're kept. */
    internal val saved: String?
        get() = when (this) {
            is Opened -> "opened:${amount ?: 0L}"
            is Returned -> "returned:${amount ?: 0L}"
            else -> null
        }

    companion object {
        internal fun fromSaved(text: String): KaspaGiftState {
            val amount = text.substringAfter(':', "").toLongOrNull()?.takeIf { it > 0L }
            return if (text.substringBefore(':') == "opened") Opened(amount) else Returned(amount)
        }
    }
}

/** A gift this person gave, kept from before its Kaspa moves, and for good after that: Wallet's Gifts lists them
 *  (iOS bbb15042 `KaspaGiftManager.Given`). Times in milliseconds since 1970. */
data class KaspaGiftGiven(
    val address: String,
    val expiresAt: Long,
    val amountSompi: Long,
    val txId: String? = null,
    val createdAt: Long,
    /** The note that brings it back from the words is on chain. */
    val isNoted: Boolean = false,
    val checks: Int = 0,
    /** The send gave no answer: it may be there. */
    val isUnsure: Boolean = false,
    /** Audit 2026-12-05 M2: the Chatting Address whose key made it, and takes it back; null (saved before) is the address
     *  whose store holds it ([CovenantOwners.mergeGiven]). */
    val giver: String? = null,
)

/** How the gifts of one account are written down. Pure. */
internal object KaspaGiftStorage {
    fun encodeGiven(given: List<KaspaGiftGiven>): String {
        val array = JsonArray()
        for (gift in given) {
            array.add(JsonObject().apply {
                addProperty("address", gift.address)
                addProperty("expiresAt", gift.expiresAt)
                addProperty("amountSompi", gift.amountSompi)
                gift.txId?.let { addProperty("txId", it) }
                addProperty("createdAt", gift.createdAt)
                addProperty("isNoted", gift.isNoted)
                addProperty("checks", gift.checks)
                addProperty("isUnsure", gift.isUnsure)
                gift.giver?.let { addProperty("giver", it) }
            })
        }
        return array.toString()
    }

    /** One row that can't be read costs that row, not the list. */
    fun decodeGiven(json: String?): List<KaspaGiftGiven> = readGiven(json).items

    /** Row by row, with the raw JSON of each one that can't be read, kept to be written back (iOS 1c54aa68 `SavedList`). */
    fun readGiven(json: String?): com.kachat.app.util.SavedJsonList.Read<KaspaGiftGiven> =
        com.kachat.app.util.SavedJsonList.read(json) { row ->
            val o = row.asJsonObject
            KaspaGiftGiven(
                address = o.get("address").asString, expiresAt = o.get("expiresAt").asLong, amountSompi = o.get("amountSompi").asLong,
                txId = o.get("txId")?.takeIf { !it.isJsonNull }?.asString, createdAt = o.get("createdAt").asLong,
                isNoted = o.get("isNoted")?.asBoolean ?: false, checks = o.get("checks")?.asInt ?: 0, isUnsure = o.get("isUnsure")?.asBoolean ?: false,
                giver = o.get("giver")?.takeIf { !it.isJsonNull }?.asString,
            )
        }

    fun encodeNames(names: Collection<String>): String = JsonArray().apply { names.forEach { add(it) } }.toString()
    fun decodeNames(json: String?): List<String> =
        json?.let { runCatching { JsonParser.parseString(it).asJsonArray.map { e -> e.asString } }.getOrNull() }.orEmpty()
}
