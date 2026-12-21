package com.kachat.app.services.covenants

import com.kachat.app.services.invites.InviteManager

/**
 * Audit 2026-12-05 M2: gifts and invites made from an earlier Chatting Address of the same account. Each address keeps its
 * own store, as before; the account reads them all, the current one first, so nothing made before "Set as Chatting
 * Address" drops out of the lists or out of the take-back. Nothing saved is moved or deleted. Pure.
 */
internal object CovenantOwners {
    /** [current] first, then each earlier Chatting Address once (case ignored). */
    fun addresses(current: String, previous: List<String>): List<String> =
        (listOf(current) + previous).filter { it.isNotBlank() }.distinctBy { it.lowercase() }

    /**
     * Each store's gifts, the current address's store first. A gift with no giver was made by the address whose store holds
     * it (every gift saved before this field). The same gift in two stores is listed once: the first store's, with what the
     * others knew of it added (its txId, its note).
     */
    fun mergeGiven(stores: List<Pair<String, List<KaspaGiftGiven>>>): List<KaspaGiftGiven> {
        val byAddress = LinkedHashMap<String, KaspaGiftGiven>()
        for ((store, given) in stores) {
            for (gift in given) {
                val named = if (gift.giver.isNullOrBlank()) gift.copy(giver = store) else gift
                val known = byAddress[named.address]
                byAddress[named.address] = if (known == null) named else known.copy(
                    txId = known.txId ?: named.txId,
                    isNoted = known.isNoted || named.isNoted,
                )
            }
        }
        return byAddress.values.toList()
    }

    /** How many other people's gifts' or invites' outcomes are kept (iOS 75f61141 `othersKept`). */
    private const val OTHERS_KEPT = 300

    /** [over] with no more than [OTHERS_KEPT] rows that aren't one of [mine]: the oldest others go. */
    fun trimOthers(over: Map<String, String>, mine: Set<String>): Map<String, String> {
        val others = over.keys.filter { it !in mine }
        if (others.size <= OTHERS_KEPT) return over
        return over - others.take(others.size - OTHERS_KEPT).toSet()
    }

    /** What's over, by address: the first store that knows says it. */
    fun mergeTexts(stores: List<Map<String, String>>): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        for (store in stores) for ((key, value) in store) merged.putIfAbsent(key, value)
        return merged
    }

    /** Invites made, the current address's store first: each listed once, with a txId any store knew. */
    fun mergeMade(stores: List<List<InviteManager.Made>>): List<InviteManager.Made> {
        val byAddress = LinkedHashMap<String, InviteManager.Made>()
        for (made in stores) {
            for (item in made) {
                val known = byAddress[item.address]
                byAddress[item.address] = if (known == null) item else known.copy(txId = known.txId ?: item.txId)
            }
        }
        return byAddress.values.toList()
    }

    /**
     * Which of the account's addresses made the gift that ends at [expiresAt] (and sits at [address], when that's known).
     * Two addresses can have one ending each at the same moment: without [address], the current one's is shown, as before.
     */
    fun giverOf(given: List<KaspaGiftGiven>, expiresAt: Long, address: String?, current: String): String {
        val ending = given.filter { it.expiresAt == expiresAt }
        val match = address?.let { wanted -> ending.firstOrNull { it.address.equals(wanted, ignoreCase = true) } }
            ?: ending.firstOrNull { it.giver.isNullOrBlank() || it.giver.equals(current, ignoreCase = true) }
            ?: ending.firstOrNull()
        return match?.giver?.takeIf { it.isNotBlank() } ?: current
    }
}
