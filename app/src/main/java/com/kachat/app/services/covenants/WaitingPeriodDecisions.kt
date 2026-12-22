package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** A send, from the moment it's put on hold, and for good after that (iOS 0c5a227d `WaitingPeriodManager.Hold`). */
data class WaitingPeriodHold(
    /** The transaction that put it on hold; the Kaspa is its first output. */
    val txId: String,
    val wait: Int,
    /** Which vault, beside its wait; null for one from before vaults had their own keys: only history. */
    val vaultRaw: Long? = null,
    /** The rule it was started from. */
    val index: Int,
    /** Where it waits. */
    val address: String,
    /** Empty when only the node's coin is known: found with no history to say who it was for (owner, 2026-12-16). It can
     *  still be put back, cancelled or sent to the Trusted Address. */
    val to: String,
    /** What shows the contract who it's for ([WaitingPeriod.proof]), hex. */
    val proof: String? = null,
    /** What they were called when it was started. */
    val name: String? = null,
    val sompi: Long,
    /** Milliseconds since 1970, as every time here. */
    val startedAt: Long,
    /** When the network counts its wait from, once it's in a block. */
    val score: Long? = null,
    val end: End? = null,
    val endTxId: String? = null,
    val endedAt: Long? = null,
    /** The network gave no answer: it may not be there. */
    val isUnsure: Boolean = false,
    /** Cancelled or let through from here, until the chain says which one it was. */
    val pending: End? = null,
    val pendingAt: Long? = null,
    /** The rule's coins it used: given back if it never lands. */
    val spent: List<String>? = null,
    /** Started on this phone: the only ones K lets through by itself. Null for one saved before 2026-12-17. */
    val startedHere: Boolean? = null,
    /** A Put Back, Cancel or Escape was tried on it (iOS 75f61141, audit 2026-12-20 M10): whatever the answer, K never lets it
     *  through by itself after that, so a refused or unanswered stop can't end with it sent to the person it was stopped from.
     *  Send It still sends it. */
    val stopTriedAt: Long? = null,
    /** Since when a node no longer has it: it has left, and it's being found out where to (2026-12-17: it still offered Cancel). */
    val goneAt: Long? = null,
    /** Its warning was given, or isn't news (a vault found again): one that left before anyone saw it is told once. */
    val warned: Boolean? = null,
    /** A stranger's coin at a hold address, never a withdrawal (iOS 953af3a1, audit 2026-12-21 M2): listed so Put Back or Send to
     *  Safe Address can take it, with no red dot, banner or alarm, and it holds up no delete or reset. */
    val stray: Boolean? = null,
) {
    /** `ESCAPED`: to the Trusted Address, for a lost Recovery Phrase (owner, 2026-12-15). `BACK`: into the vault again. */
    enum class End(internal val saved: String) { SENT("sent"), CANCELLED("cancelled"), ESCAPED("escaped"), BACK("back") }

    val vault: VaultID? get() = vaultRaw?.let { VaultID(it) }
    val isKnown: Boolean get() = to.isNotEmpty()
    val wasStartedHere: Boolean get() = startedHere ?: (spent != null)
    val letsThroughBySelf: Boolean get() = wasStartedHere && stopTriedAt == null

    /** What became of it, as far as is known. */
    val outcome: End? get() = end ?: pending

    /** By the clock: what's shown. The network's own count decides. */
    val leavesAt: Long get() = startedAt + wait * 1_000L
}

/** How the waiting periods of one account are written down. Pure. */
internal object WaitingPeriodStorage {
    fun encodeHolds(holds: List<WaitingPeriodHold>): String {
        val array = JsonArray()
        for (hold in holds) {
            array.add(JsonObject().apply {
                addProperty("txId", hold.txId)
                addProperty("wait", hold.wait)
                hold.vaultRaw?.let { addProperty("vaultRaw", it) }
                addProperty("index", hold.index)
                addProperty("address", hold.address)
                addProperty("to", hold.to)
                hold.proof?.let { addProperty("proof", it) }
                hold.name?.let { addProperty("name", it) }
                addProperty("sompi", hold.sompi)
                addProperty("startedAt", hold.startedAt)
                hold.score?.let { addProperty("score", it) }
                hold.end?.let { addProperty("end", it.saved) }
                hold.endTxId?.let { addProperty("endTxId", it) }
                hold.endedAt?.let { addProperty("endedAt", it) }
                if (hold.isUnsure) addProperty("isUnsure", true)
                hold.pending?.let { addProperty("pending", it.saved) }
                hold.pendingAt?.let { addProperty("pendingAt", it) }
                hold.spent?.let { names -> add("spent", JsonArray().apply { names.forEach { add(it) } }) }
                hold.startedHere?.let { addProperty("startedHere", it) }
                hold.stopTriedAt?.let { addProperty("stopTriedAt", it) }
                hold.goneAt?.let { addProperty("goneAt", it) }
                hold.warned?.let { addProperty("warned", it) }
                hold.stray?.let { addProperty("stray", it) }
            })
        }
        return array.toString()
    }

    /** One row that can't be read costs that row, not the list. */
    fun decodeHolds(json: String?): List<WaitingPeriodHold> = readHolds(json).items

    /** Row by row, with the raw JSON of each hold that can't be read, kept to be written back (iOS 1c54aa68 `SavedList`,
     *  audit 2026-12-10-3 M1). */
    fun readHolds(json: String?): com.kachat.app.util.SavedJsonList.Read<WaitingPeriodHold> =
        com.kachat.app.util.SavedJsonList.read(json) { row -> decodeHold(row) }

    private fun decodeHold(row: com.google.gson.JsonElement): WaitingPeriodHold {
        val o = row.asJsonObject
        fun text(name: String): String? = o.get(name)?.takeIf { !it.isJsonNull }?.asString
        fun number(name: String): Long? = o.get(name)?.takeIf { !it.isJsonNull }?.asLong
        fun end(name: String): WaitingPeriodHold.End? = text(name)?.let { saved -> WaitingPeriodHold.End.entries.firstOrNull { it.saved == saved } }
        return WaitingPeriodHold(
            txId = text("txId")!!, wait = number("wait")!!.toInt(), vaultRaw = number("vaultRaw"), index = number("index")!!.toInt(),
            address = text("address")!!, to = text("to")!!, proof = text("proof"), name = text("name"), sompi = number("sompi")!!, startedAt = number("startedAt")!!, score = number("score"),
            end = end("end"), endTxId = text("endTxId"), endedAt = number("endedAt"), isUnsure = o.get("isUnsure")?.asBoolean ?: false,
            pending = end("pending"), pendingAt = number("pendingAt"),
            spent = o.get("spent")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString },
            startedHere = o.get("startedHere")?.takeIf { !it.isJsonNull }?.asBoolean, goneAt = number("goneAt"),
            stopTriedAt = number("stopTriedAt"),
            warned = o.get("warned")?.takeIf { !it.isJsonNull }?.asBoolean,
            stray = o.get("stray")?.takeIf { !it.isJsonNull }?.asBoolean,
        )
    }

    fun encodeNumbers(map: Map<String, Long>): String = JsonObject().apply { map.forEach { (key, value) -> addProperty(key, value) } }.toString()
    fun decodeNumbers(json: String?): Map<String, Long> = fields(json).mapNotNull { (key, value) -> runCatching { key to value.asLong }.getOrNull() }.toMap()

    fun encodeTexts(map: Map<String, String>): String = JsonObject().apply { map.forEach { (key, value) -> addProperty(key, value) } }.toString()
    fun decodeTexts(json: String?): Map<String, String> = fields(json).mapNotNull { (key, value) -> runCatching { key to value.asString }.getOrNull() }.toMap()

    private fun rows(json: String?): List<JsonElement> =
        json?.let { runCatching { JsonParser.parseString(it).asJsonArray.toList() }.getOrNull() }.orEmpty()

    private fun fields(json: String?): List<Pair<String, JsonElement>> =
        json?.let { runCatching { JsonParser.parseString(it).asJsonObject.entrySet().map { e -> e.key to e.value } }.getOrNull() }.orEmpty()
}

