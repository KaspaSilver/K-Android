package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames

/** A send, from the moment it's put on hold, and for good after that (iOS bbb15042 `WaitingPeriodManager.Hold`). */
data class WaitingPeriodHold(
    /** The transaction that put it on hold; the Kaspa is its first output. */
    val txId: String,
    val wait: Int,
    /** The rule it was started from. */
    val index: Int,
    /** Where it waits. */
    val address: String,
    val to: String,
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
) {
    enum class End(internal val saved: String) { SENT("sent"), CANCELLED("cancelled") }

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
                addProperty("index", hold.index)
                addProperty("address", hold.address)
                addProperty("to", hold.to)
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
            txId = text("txId")!!, wait = number("wait")!!.toInt(), index = number("index")!!.toInt(), address = text("address")!!, to = text("to")!!,
            name = text("name"), sompi = number("sompi")!!, startedAt = number("startedAt")!!, score = number("score"),
            end = end("end"), endTxId = text("endTxId"), endedAt = number("endedAt"), isUnsure = o.get("isUnsure")?.asBoolean ?: false,
            pending = end("pending"), pendingAt = number("pendingAt"),
            spent = o.get("spent")?.takeIf { it.isJsonArray }?.asJsonArray?.map { it.asString },
        )
    }

    fun encodeWaits(waits: List<Int>): String = JsonArray().apply { waits.forEach { add(it) } }.toString()
    fun decodeWaits(json: String?): List<Int> =
        rows(json).mapNotNull { runCatching { it.asInt }.getOrNull() }.filter { it in WaitingPeriod.CHOICES }.distinct().sorted()

    fun encodeNumbers(map: Map<String, Long>): String = JsonObject().apply { map.forEach { (key, value) -> addProperty(key, value) } }.toString()
    fun decodeNumbers(json: String?): Map<String, Long> = fields(json).mapNotNull { (key, value) -> runCatching { key to value.asLong }.getOrNull() }.toMap()

    fun encodeTexts(map: Map<String, String>): String = JsonObject().apply { map.forEach { (key, value) -> addProperty(key, value) } }.toString()
    fun decodeTexts(json: String?): Map<String, String> = fields(json).mapNotNull { (key, value) -> runCatching { key to value.asString }.getOrNull() }.toMap()

    private fun rows(json: String?): List<JsonElement> =
        json?.let { runCatching { JsonParser.parseString(it).asJsonArray.toList() }.getOrNull() }.orEmpty()

    private fun fields(json: String?): List<Pair<String, JsonElement>> =
        json?.let { runCatching { JsonParser.parseString(it).asJsonObject.entrySet().map { e -> e.key to e.value } }.getOrNull() }.orEmpty()
}

/**
 * What the coins and histories the network gave say, apart from asking for them (iOS bbb15042 WaitingPeriodManager.swift,
 * where it's inside `refresh`, `settle`, `read`, `lookUpSpent` and `follow`). Pure.
 */
internal object WaitingPeriodDecisions {
    /** Specks anyone can send to get in the way are left out of everything but what's watched. */
    const val SPECK_SOMPI = 1_000_000L
    const val MINUTE = 60_000L
    const val DAY = 24 * 60 * MINUTE

    /** A rule's place in what's saved: "wait:index". */
    fun place(wait: Int, index: Int): String = "$wait:$index"

    /**
     * Whether coins left on a rule (a cancelled hold, something sent late) are worth moving on to the next: down to the
     * least a cancelled hold comes back as (a hold is at least the minimum, its cancel leaves at most the most fee to the
     * miners). Twice the minimum left cancelled holds under 0.4 KAS behind a shown key; the move itself still refuses
     * when the coins can't pay its fee or storage mass (iOS bf7867f7, audit 2026-12-07 L21).
     */
    fun worthMovingOn(totalSompi: Long): Boolean = totalSompi >= WaitingPeriod.MINIMUM_SOMPI - WaitingPeriod.MAX_FEE_SOMPI

    /** What one look at the rules' addresses says. */
    class Balances(
        /** Every coin under a rule, specks too, and the place it's under. */
        val coins: Map<String, String>,
        /** What each wait holds, what was spent from here left out. */
        val held: Map<Int, Long>,
        /** The rules that hold something, with their coins. */
        val holding: List<Pair<WaitingPeriod, List<UtxoEntry>>>,
    )

    /** [ruleAt]: the rules asked about, by their addresses. [waits]: every one of them gets a number. */
    /**
     * [partial]: only some addresses were read (the REST fallback): a wait none of whose coins were seen keeps what was
     * [known] of it, or stays unknown, never 0, since 0 is what allows Remove (iOS 1c54aa68, audit 2026-12-10-2 L6).
     */
    fun balances(
        all: List<UtxoEntry>, ruleAt: Map<String, WaitingPeriod>, waits: List<Int>,
        partial: Boolean = false, known: Map<Int, Long> = emptyMap(), isSpentHere: (String) -> Boolean,
    ): Balances {
        val coins = LinkedHashMap<String, String>()
        val held = HashMap<Int, Long>()
        val holding = ArrayList<Pair<WaitingPeriod, List<UtxoEntry>>>()
        // by the address each coin was read for: the node pool can leave a coin's own address empty (iOS 1c54aa68, audit
        // 2026-12-10-6 MO7)
        val ruleAtLowered = HashMap<String, WaitingPeriod>()
        for ((address, rule) in ruleAt) ruleAtLowered.putIfAbsent(address.lowercase(), rule)
        for ((address, found) in UtxosByAddress.group(all.filter { it.utxoEntry.covenantId.isNullOrEmpty() }, ruleAtLowered.keys)) {
            val rule = ruleAtLowered[address] ?: continue
            for (coin in found) coins[coinName(coin)] = place(rule.wait, rule.index)
            val real = found.filter { it.utxoEntry.amount >= SPECK_SOMPI && !isSpentHere(coinName(it)) }
            if (real.isEmpty()) continue
            held[rule.wait] = ContractSpend.plus(held[rule.wait] ?: 0L, ContractSpend.total(real))
            holding += rule to real
        }
        for (wait in waits) {
            if (wait in held) continue
            if (!partial) held[wait] = 0L else known[wait]?.let { held[wait] = it }
        }
        return Balances(coins, held, holding)
    }

    /** Coins gone from the rules that were asked about, and not by a spend from here: to be looked up ("wait:index:txid:n")
     *  until the spend is found. A thief's send must never go unseen because one read was early or failed
     *  (iOS audit 2026-12-04 H4). */
    fun gone(seen: Map<String, String>, coins: Map<String, String>, askedPlaces: Set<String>, spentHere: Set<String>): List<String> =
        seen.filter { (name, place) -> name !in coins && place in askedPlaces && name !in spentHere }.map { (name, place) -> "$place:$name" }

    /** What's remembered as seen: what's there now, and what wasn't asked about. */
    fun seen(before: Map<String, String>, coins: Map<String, String>, askedPlaces: Set<String>): Map<String, String> =
        before.filterValues { it !in askedPlaces } + coins

    /** What to do about a send whose end isn't known. */
    sealed class Step {
        /** Its coin is on its address: what's known of it now. */
        data class StillThere(val hold: WaitingPeriodHold) : Step()

        /** It never went: its coins are under the rule again. */
        object Drop : Step()

        /** Gone, or never there: its address's history says. */
        object Settle : Step()

        /** Too early to say anything. */
        object Wait : Step()
    }

    /** [all]: every coin on the addresses asked about. [coins]: those under the rules, by name. */
    fun step(hold: WaitingPeriodHold, all: List<UtxoEntry>, coins: Map<String, String>, now: Long): Step {
        val coin = coinOf(hold, all)
        if (coin != null) {
            // still there two minutes after it was cancelled or let through: it wasn't (iOS audit 2026-12-04 H5)
            val failed = hold.pendingAt != null && now - hold.pendingAt > 120_000L
            return Step.StillThere(
                hold.copy(
                    score = coin.utxoEntry.blockDaaScore, sompi = coin.utxoEntry.amount, isUnsure = false,
                    pending = if (failed) null else hold.pending,
                    pendingAt = if (failed) null else hold.pendingAt,
                    endTxId = if (failed) null else hold.endTxId,
                ),
            )
        }
        if (hold.pending == null && now - hold.startedAt <= MINUTE) return Step.Wait
        // ten minutes on, with every coin it used still under the rule: it never went
        val used = hold.spent.orEmpty()
        if (hold.score == null && hold.pending == null && used.isNotEmpty() && now - hold.startedAt > 10 * MINUTE && used.all { it in coins }) return Step.Drop
        return Step.Settle
    }

    fun coinOf(hold: WaitingPeriodHold, coins: List<UtxoEntry>): UtxoEntry? =
        coins.firstOrNull { it.outpoint.transactionId.equals(hold.txId, ignoreCase = true) && it.outpoint.index == 0 }

    /** Where a send's Kaspa went. */
    sealed class Fate {
        data class Ended(val end: WaitingPeriodHold.End, val txId: String, val at: Long) : Fate()

        /** It never got there. */
        object NeverThere : Fate()
        object Unknown : Fate()
    }

    const val SETTLE_TRANSACTIONS = 1_000

    /** Decided only by the accepted spend, never by a node having taken one (iOS audit 2026-12-04 H5). */
    fun settle(hold: WaitingPeriodHold, history: List<TransactionResponse>, now: Long): Fate {
        val spend = history.firstOrNull { tx ->
            tx.isAccepted != false && tx.inputs.any { it.previousOutpointHash.equals(hold.txId, ignoreCase = true) && it.previousOutpointIndex == 0 }
        }
        if (spend != null) {
            val went = spend.outputs.firstOrNull()?.scriptPublicKeyAddress?.lowercase()
            val end = if (went == hold.to) WaitingPeriodHold.End.SENT else WaitingPeriodHold.End.CANCELLED
            // a 0 block time is now, never 1970 (iOS 7612c310, audit 2026-12-08-6 M8)
            return Fate.Ended(end, spend.transactionId.lowercase(), GiftRequestGifts.whenMs(spend.blockTime, spend.acceptingBlockTime, now))
        }
        // nor did any node ever show it (one that did, and a history that's behind, is still a send: iOS 77cb89a5)
        val neverThere = hold.score == null && history.size < SETTLE_TRANSACTIONS && history.none { it.transactionId.equals(hold.txId, ignoreCase = true) } &&
            now - hold.startedAt > 30 * MINUTE
        return if (neverThere) Fate.NeverThere else Fate.Unknown
    }

    /** One rule's history: the coins it received, the ones spent from it, and the sends it started that aren't [known]. */
    class Reading(val received: Set<String>, val spent: Set<String>, val holds: List<WaitingPeriodHold>)

    const val RULE_TRANSACTIONS = 2_000

    fun read(rule: WaitingPeriod, history: List<TransactionResponse>, known: Set<String>, now: Long): Reading {
        val received = LinkedHashSet<String>()
        val spent = LinkedHashSet<String>()
        val holds = ArrayList<WaitingPeriodHold>()
        for (tx in history) {
            if (tx.isAccepted == false) continue
            val txId = tx.transactionId.lowercase()
            tx.outputs.forEachIndexed { at, output ->
                if (output.scriptPublicKeyAddress.equals(rule.address, ignoreCase = true)) received += coinName(txId, output.index ?: at)
            }
            val used = tx.inputs.filter { it.previousOutpointAddress.equals(rule.address, ignoreCase = true) }
            if (used.isEmpty()) continue
            for (input in used) spent += coinName(input.previousOutpointHash, input.previousOutpointIndex)
            if (txId in known || holds.any { it.txId == txId }) continue
            val payload = tx.payload?.let { hex -> runCatching { String(KachatNames.unhex(hex), Charsets.UTF_8) }.getOrNull() } ?: continue
            if (!payload.startsWith(WaitingPeriod.PAYLOAD_PREFIX)) continue
            val to = payload.removePrefix(WaitingPeriod.PAYLOAD_PREFIX).lowercase()
            // the payload only says who; the script has to agree
            val output = tx.outputs.firstOrNull() ?: continue
            val holdAddress = rule.holdAddress(to) ?: continue
            if (!output.scriptPublicKeyAddress.equals(holdAddress, ignoreCase = true)) continue
            holds += WaitingPeriodHold(
                txId = txId, wait = rule.wait, index = rule.index, address = holdAddress, to = to, sompi = output.amount,
                // when it was really started, not when it's found (iOS audit 2026-12-04 L3); a 0 block time is now, never
                // 1970: dated 1970 it read as already over and never warned (iOS 7612c310, audit 2026-12-08-6 M8)
                startedAt = GiftRequestGifts.whenMs(tx.blockTime, tx.acceptingBlockTime, now),
            )
        }
        return Reading(received, spent, holds)
    }

    /** Something to look up at one rule: a coin that went, or, with no [name], the rule itself. */
    class LookUp(val key: String, val name: String)

    /** [lookUp]'s keys by the rule to read ("wait to index"); those to forget at once are in [done]. */
    class LookUps(val done: Set<String>, val at: Map<Pair<Int, Int>, List<LookUp>>)

    fun lookUps(lookUp: Set<String>, coins: Map<String, String>): LookUps {
        val done = HashSet<String>()
        val at = LinkedHashMap<Pair<Int, Int>, MutableList<LookUp>>()
        for (key in lookUp) {
            val parts = key.split(":")
            val wait = parts.getOrNull(0)?.toIntOrNull()
            val index = parts.getOrNull(1)?.toIntOrNull()
            if (wait == null || index == null) {
                done += key
                continue
            }
            val name = if (parts.size == 4) "${parts[2]}:${parts[3]}" else ""
            // back on the node: the one asked before was behind
            if (name.isNotEmpty() && name in coins) done += key else at.getOrPut(wait to index) { ArrayList() } += LookUp(key, name)
        }
        return LookUps(done, at)
    }

    /** What a rule's history settles of what was looked up there: the keys to forget, and whether a spend was found. */
    fun lookedUp(entries: List<LookUp>, spent: Set<String>, since: (String) -> Long, now: Long): Pair<Set<String>, Boolean> {
        val done = HashSet<String>()
        var isNew = false
        for (entry in entries) {
            if (entry.name.isEmpty() || entry.name in spent) {
                done += entry.key
                isNew = true
            } else if (now - since(entry.key) > DAY) {
                // read well for a day, and no spend: the coin was never really there
                done += entry.key
            }
        }
        return done to isNew
    }

    /** Received and not spent, and not on the node either: spent a moment ago, so looked up again. */
    fun notThere(reading: Reading, spentHere: Set<String>, coins: Map<String, String>): List<String> =
        reading.received.filter { it !in reading.spent && it !in spentHere && it !in coins }

    /** Whether a send on hold can leave by the network's own count (a few past it: nodes differ by a moment). */
    fun isOver(coinScore: Long, waitScore: Long, networkScore: Long): Boolean = coinScore > 0L && networkScore > coinScore + waitScore + 5L
}
