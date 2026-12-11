package com.kachat.app.services

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.util.MultisigGroup
import com.kachat.app.util.MultisigPlace
import com.kachat.app.util.MultisigTransaction
import com.kachat.app.util.MultisigTransactionException
import com.kachat.app.util.multisigText
import java.util.Base64
import java.util.UUID

/**
 * A multisig wallet K watches (Cold Storage, owner 2026-12-03, iOS 345a03c3 `MultisigWallet`): a
 * KasSigner group, with what this phone calls it. Kept per account on this phone, like the other Cold
 * Storage accounts; its descriptor is what brings it back anywhere. Immutable: change one through
 * [MultisigManager.update].
 */
data class MultisigWallet(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val group: MultisigGroup,
    /** Which of its keys is this person's: their own family of addresses is the one K hands out. */
    val ownPosition: Int? = null,
    /** What each cosigner is called here, by position. */
    val names: Map<Int, String> = emptyMap(),
    /** Receive addresses shown on the person's own branch (0 to this one). */
    val lastReceive: Int = 0,
    /** The next change address on it: one is never used twice by this phone. */
    val nextChange: Int = 0,
    /** The highest address ever used on each branch, by [MultisigPlace.branchKey]: by the chain's
     *  history, not only by what it holds now (change moves on with every send, leaving the ones before
     *  it empty). */
    val highest: Map<Int, Int> = emptyMap(),
    /** Its history has been read once, so an empty balance is known to be empty. */
    val historyWasRead: Boolean = false,
    val addedAt: Long = System.currentTimeMillis(),
    val notifyOnReceive: Boolean = true,
    /** Every key is this person's (usually several seeds on one KasSigner): nobody else to copy anything to
     *  (iOS e36493c5). */
    val isAllMine: Boolean = false,
    /** What each address is called here, and those taken off the list, by [MultisigPlace.key]. */
    val addressNames: Map<String, String> = emptyMap(),
    val hiddenAddresses: Set<String> = emptySet(),
    /** How far the branches that aren't this person's now were handed out. */
    val otherBranches: Map<Int, HandedOut> = emptyMap(),
) {
    /** The branch addresses are handed out on. */
    val branch: Int get() = ownPosition ?: 0

    /** A branch's own counts: [MultisigWallet.lastReceive] and [MultisigWallet.nextChange]. */
    data class HandedOut(val lastReceive: Int, val nextChange: Int)

    /** Whose key is this person's. Each branch has its own count: the old one's on a new branch listed
     *  addresses the other signers' K never looks at (iOS 7d1617b9, audit 2026-12-04 M15). */
    fun withOwn(position: Int?): MultisigWallet {
        if (position == ownPosition) return this
        val named = copy(ownPosition = position)
        if (named.branch == branch) return named
        val now = otherBranches[named.branch]
        val moved = named.copy(
            nextChange = now?.nextChange ?: 0,
            otherBranches = otherBranches - named.branch + (branch to HandedOut(lastReceive, nextChange)),
        )
        return moved.copy(lastReceive = minOf(now?.lastReceive ?: 0, moved.lastReachable))
    }

    private fun receive(index: Int) = MultisigPlace(branch, MultisigPlace.RECEIVE, index)

    /** The receive addresses of the own branch on the list: those handed out and not hidden. */
    val shownReceives: List<MultisigPlace> get() = (0..lastReceive).map(::receive).filterNot(::isHidden)

    fun isHidden(place: MultisigPlace): Boolean = place.key in hiddenAddresses

    fun withHidden(hidden: Boolean, place: MultisigPlace): MultisigWallet =
        copy(hiddenAddresses = if (hidden) hiddenAddresses + place.key else hiddenAddresses - place.key)

    /** With a receive address of the own branch on the list, and only that one. */
    fun revealing(index: Int): MultisigWallet {
        val between = if (index > lastReceive) (lastReceive + 1 until index).map { receive(it).key } else emptyList()
        return copy(lastReceive = maxOf(lastReceive, index), hiddenAddresses = hiddenAddresses + between - receive(index).key)
    }

    /** The highest receive address of the own branch every signer's K finds. */
    val lastReachable: Int get() = firstUnused(branch, MultisigPlace.RECEIVE) + GAP - 1

    /** The next receive address for the list: one taken off it and never used first. Null once there are as
     *  many unused ones in a row as the other signers' K (and a restore) looks at. */
    val nextReceive: Int?
        get() {
            val first = firstUnused(branch, MultisigPlace.RECEIVE)
            val hidden = (first..lastReceive).firstOrNull { isHidden(receive(it)) }
            return (hidden ?: maxOf(lastReceive + 1, first)).takeIf { it <= lastReachable }
        }

    fun cosignerName(position: Int): String {
        names[position]?.takeIf { it.isNotEmpty() }?.let { return it }
        if (position == ownPosition) return multisigText(R.string.msig345_your_kassigner, "Your KasSigner")
        // from 0, as a KasSigner numbers them
        return multisigText(R.string.msig345_cosigner_n, "Cosigner $position", position)
    }

    /** "Address #2", or "Cosigner 1 · Change #4" on another signer's branch. */
    fun defaultName(place: MultisigPlace): String {
        val label = if (place.chain == MultisigPlace.RECEIVE) {
            multisigText(R.string.address_number, "Address #${place.index}", place.index)
        } else {
            multisigText(R.string.mview345_change_number, "Change #${place.index}", place.index)
        }
        return if (place.cosigner == branch) label else "${cosignerName(place.cosigner)} · $label"
    }

    fun name(place: MultisigPlace): String = addressNames[place.key] ?: defaultName(place)

    /** With an address called something else; an empty name goes back to the default. */
    fun renaming(place: MultisigPlace, name: String): MultisigWallet {
        val trimmed = name.trim()
        return copy(addressNames = if (trimmed.isEmpty()) addressNames - place.key else addressNames + (place.key to trimmed))
    }

    /** How many addresses are watched on one branch and chain, from 0: the gap past the last used. */
    fun watched(cosigner: Int, chain: Int): IntRange {
        var last = highest[cosigner * 2 + chain] ?: 0
        if (cosigner == branch) last = maxOf(last, if (chain == MultisigPlace.RECEIVE) lastReceive else nextChange)
        return 0..(last + GAP)
    }

    /** Every address watched, every cosigner's branch, receive and change. */
    val places: List<MultisigPlace>
        get() = (0 until group.total).flatMap { cosigner ->
            listOf(MultisigPlace.RECEIVE, MultisigPlace.CHANGE).flatMap { chain ->
                watched(cosigner, chain).map { MultisigPlace(cosigner, chain, it) }
            }
        }

    /** Receives that are announced: the addresses handed out here and, on every branch, up to five past
     *  the last one used (the push service watches each, so not the whole gap). */
    fun notifies(place: MultisigPlace): Boolean {
        var last = highest[place.branchKey]?.let { it + 5 } ?: 4
        if (place.cosigner == branch) last = maxOf(last, lastReceive)
        return place.index <= last
    }

    /** The first address never used on a branch and chain. */
    internal fun firstUnused(cosigner: Int, chain: Int): Int = highest[cosigner * 2 + chain]?.let { it + 1 } ?: 0

    /** The next change address on a branch: past the last used, and past any in a spend made here, but
     *  never further than the other signers' K (and a restore) looks. */
    val changeIndex: Int
        get() {
            val first = firstUnused(branch, MultisigPlace.CHANGE)
            return if (nextChange <= first + GAP - 1) maxOf(first, nextChange) else first
        }

    /** Whether every signer's K finds an address of this wallet: no further than the gap past the last used. */
    fun isWithinReach(place: MultisigPlace): Boolean = place.index <= firstUnused(place.cosigner, place.chain) + GAP - 1

    /** This wallet with the highest address used moved on by [used]. */
    internal fun withUsed(used: Iterable<MultisigPlace>): MultisigWallet {
        val next = highest.toMutableMap()
        for (place in used) next[place.branchKey] = maxOf(next[place.branchKey] ?: 0, place.index)
        return if (next == highest) this else copy(highest = next)
    }

    companion object {
        /** Past the last address seen used on a branch, how many more are watched: another cosigner may
         *  have handed one out. */
        const val GAP = 20
    }
}

/** A spend waiting for signatures: the request with those collected so far, kept until it's sent or
 *  deleted. [MultisigManager.transaction] reads it. */
data class MultisigSpend(
    val id: String = UUID.randomUUID().toString(),
    val walletId: String,
    val createdAt: Long = System.currentTimeMillis(),
    /** The KSPT, in base64. */
    val ksptBase64: String,
    /** The recipient's username, when it was typed. */
    val recipientName: String? = null,
) {
    val kspt: ByteArray get() = Base64.getDecoder().decode(ksptBase64)
}

/** A wallet waiting for other people's keys, which can take days: kept until it's made or started over
 *  (iOS e36493c5 `MultisigManager.Draft`). */
data class MultisigDraft(val required: Int, val total: Int, val mine: String?, val others: List<String>) {
    val count: Int get() = (if (mine == null) 0 else 1) + others.size
}

/** Waiting spends read against their wallet, each worked through once. */
internal object MultisigSpendReader {
    /** Null when it isn't one of the wallet's. Works through keys and signatures: off the main thread. */
    fun read(spend: MultisigSpend, group: MultisigGroup): MultisigTransaction? {
        val key = "${spend.walletId}|${spend.ksptBase64}"
        synchronized(known) { known[key] }?.let { if (it.group == group) return it.transaction }
        // one that's refused is remembered too: checking a bad signature again on every look is slow
        val read = try { MultisigTransaction.read(spend.kspt, group) } catch (e: MultisigTransactionException) { null }
        synchronized(known) { known[key] = Read(group, read) }
        return read
    }

    private class Read(val group: MultisigGroup, val transaction: MultisigTransaction?)

    private val known = object : LinkedHashMap<String, Read>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Read>?): Boolean = size > 200
    }
}

/** How the wallets and the waiting spends are saved: plain JSON, read field by field, so a wallet saved by
 *  an older version (with its signers' chat) still opens. A saved group is checked again as it's read. */
internal object MultisigStorage {
    private fun numberedJson(map: Map<Int, String>): JsonObject = JsonObject().apply { map.forEach { (k, v) -> addProperty(k.toString(), v) } }

    private fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString
    private fun JsonObject.int(key: String): Int? = get(key)?.takeIf { it.isJsonPrimitive }?.asInt
    private fun JsonObject.long(key: String): Long? = get(key)?.takeIf { it.isJsonPrimitive }?.asLong
    private fun JsonObject.bool(key: String): Boolean? = get(key)?.takeIf { it.isJsonPrimitive }?.asBoolean
    private fun JsonObject.numbered(key: String): Map<Int, String> = get(key)?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet().orEmpty()
        .mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v.asString } }.toMap()

    fun encodeWallets(wallets: List<MultisigWallet>): String = JsonArray().apply {
        for (wallet in wallets) add(JsonObject().apply {
            addProperty("id", wallet.id)
            addProperty("label", wallet.label)
            addProperty("required", wallet.group.required)
            add("kpubs", JsonArray().apply { wallet.group.kpubs.forEach { add(it) } })
            wallet.ownPosition?.let { addProperty("ownPosition", it) }
            add("names", numberedJson(wallet.names))
            addProperty("lastReceive", wallet.lastReceive)
            addProperty("nextChange", wallet.nextChange)
            add("highest", JsonObject().apply { wallet.highest.forEach { (k, v) -> addProperty(k.toString(), v) } })
            addProperty("historyWasRead", wallet.historyWasRead)
            addProperty("addedAt", wallet.addedAt)
            addProperty("notifyOnReceive", wallet.notifyOnReceive)
            if (wallet.isAllMine) addProperty("isAllMine", true)
            if (wallet.addressNames.isNotEmpty()) {
                add("addressNames", JsonObject().apply { wallet.addressNames.forEach { (k, v) -> addProperty(k, v) } })
            }
            if (wallet.hiddenAddresses.isNotEmpty()) {
                add("hiddenAddresses", JsonArray().apply { wallet.hiddenAddresses.sorted().forEach { add(it) } })
            }
            if (wallet.otherBranches.isNotEmpty()) {
                add("otherBranches", JsonObject().apply {
                    wallet.otherBranches.forEach { (branch, handedOut) ->
                        add(branch.toString(), JsonArray().apply { add(handedOut.lastReceive); add(handedOut.nextChange) })
                    }
                })
            }
        })
    }.toString()

    fun decodeWallets(json: String?): List<MultisigWallet> = objects(json, ::decodeWallet)

    /** One saved wallet; null (or a throw) when this build can't read it. */
    fun decodeWallet(o: JsonObject): MultisigWallet? {
        val group = MultisigGroup(o.int("required") ?: return null, o.getAsJsonArray("kpubs").map { it.asString })
        return MultisigWallet(
            id = o.string("id")?.takeIf { it.isNotEmpty() } ?: return null,
            label = o.string("label").orEmpty(),
            group = group,
            ownPosition = o.int("ownPosition")?.takeIf { it in 0 until group.total },
            names = o.numbered("names"),
            lastReceive = o.int("lastReceive") ?: 0,
            nextChange = o.int("nextChange") ?: 0,
            highest = o.getAsJsonObject("highest")?.entrySet().orEmpty().mapNotNull { (k, v) -> k.toIntOrNull()?.let { it to v.asInt } }.toMap(),
            historyWasRead = o.bool("historyWasRead") ?: false,
            addedAt = o.long("addedAt") ?: 0L,
            notifyOnReceive = o.bool("notifyOnReceive") ?: true,
            isAllMine = o.bool("isAllMine") ?: false,
            addressNames = o.getAsJsonObject("addressNames")?.entrySet().orEmpty().associate { (k, v) -> k to v.asString },
            hiddenAddresses = o.getAsJsonArray("hiddenAddresses")?.map { it.asString }.orEmpty().toSet(),
            otherBranches = o.getAsJsonObject("otherBranches")?.entrySet().orEmpty().mapNotNull { (k, v) ->
                val counts = v.asJsonArray.map { it.asInt }
                k.toIntOrNull()?.takeIf { counts.size == 2 }?.let { it to MultisigWallet.HandedOut(counts[0], counts[1]) }
            }.toMap(),
        )
    }

    fun encodeSpends(spends: List<MultisigSpend>): String = JsonArray().apply {
        for (spend in spends) add(JsonObject().apply {
            addProperty("id", spend.id)
            addProperty("walletId", spend.walletId)
            addProperty("createdAt", spend.createdAt)
            addProperty("kspt", spend.ksptBase64)
            spend.recipientName?.let { addProperty("recipientName", it) }
        })
    }.toString()

    fun decodeSpends(json: String?): List<MultisigSpend> = objects(json, ::decodeSpend)

    /** One saved spend; null (or a throw) when this build can't read it. */
    fun decodeSpend(o: JsonObject): MultisigSpend? {
        val kspt = o.string("kspt") ?: return null
        Base64.getDecoder().decode(kspt)
        return MultisigSpend(
            id = o.string("id")?.takeIf { it.isNotEmpty() } ?: return null,
            walletId = o.string("walletId") ?: return null,
            createdAt = o.long("createdAt") ?: 0L,
            ksptBase64 = kspt,
            recipientName = o.string("recipientName"),
        )
    }

    fun encodeBalances(balances: Map<String, Long>): String =
        JsonObject().apply { balances.forEach { (k, v) -> addProperty(k, v) } }.toString()

    fun decodeBalances(json: String?): Map<String, Long> = runCatching {
        JsonParser.parseString(json ?: return emptyMap()).asJsonObject.entrySet().associate { it.key to it.value.asLong }
    }.getOrDefault(emptyMap())

    fun encodeDraft(draft: MultisigDraft): String = JsonObject().apply {
        addProperty("required", draft.required)
        addProperty("total", draft.total)
        draft.mine?.let { addProperty("mine", it) }
        add("others", JsonArray().apply { draft.others.forEach { add(it) } })
    }.toString()

    fun decodeDraft(json: String?): MultisigDraft? = runCatching {
        val o = JsonParser.parseString(json ?: return null).asJsonObject
        val draft = MultisigDraft(o.int("required") ?: 0, o.int("total") ?: 0, o.string("mine"), o.getAsJsonArray("others").map { it.asString })
        draft.takeIf { it.total in 2..MultisigGroup.MAX_KEYS && it.required in 1..it.total && it.others.size < it.total }
    }.getOrNull()

    fun encodeStrings(list: List<String>): String = JsonArray().apply { list.forEach { add(it) } }.toString()

    fun decodeStrings(json: String?): List<String> = runCatching {
        JsonParser.parseString(json ?: return emptyList()).asJsonArray.map { it.asString }
    }.getOrDefault(emptyList())

    /** One that can't be read is left out; the others stay. */
    private fun <T : Any> objects(json: String?, read: (JsonObject) -> T?): List<T> {
        val array = runCatching { JsonParser.parseString(json ?: return emptyList()).asJsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element -> runCatching { read(element.asJsonObject) }.getOrNull() }
    }
}
