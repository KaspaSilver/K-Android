package com.kachat.app.services.covenants

import com.kachat.app.services.UtxoEntry
import com.kachat.app.util.KaspaAddress

/**
 * Coins from one batched read, by the asked address they sit on (lowercased). The node pool can leave a coin's address
 * empty, so such a coin is matched by its script to the address that was asked (iOS 1c54aa68 `UTXOsByAddress`, audit
 * 2026-12-10-3 R4). Coins on no asked address are left out.
 */
internal object UtxosByAddress {
    fun group(coins: List<UtxoEntry>, asked: Collection<String>): Map<String, List<UtxoEntry>> {
        val askedSet = asked.mapTo(HashSet()) { it.lowercase() }
        var byScript: Map<String, String>? = null
        val out = LinkedHashMap<String, MutableList<UtxoEntry>>()
        for (coin in coins) {
            val address = coin.address.lowercase()
            if (address in askedSet) {
                out.getOrPut(address) { ArrayList() } += coin
                continue
            }
            val scripts = byScript ?: askedSet.mapNotNull { a ->
                runCatching { KaspaAddress.getScriptPublicKey(a).lowercase() }.getOrNull()?.let { it to a }
            }.toMap().also { byScript = it }
            val match = scripts[coin.utxoEntry.scriptPublicKey.scriptPublicKey.lowercase()] ?: continue
            out.getOrPut(match) { ArrayList() } += coin
        }
        return out
    }

    /** The same coins, each with its address filled in; one that's on none of those asked is left out (iOS 03fbc59c
     *  `filled`). When every coin names its address they are returned as they came. */
    fun filled(coins: List<UtxoEntry>, asked: Collection<String>): List<UtxoEntry> {
        if (coins.none { it.address.isEmpty() }) return coins
        return group(coins, asked).flatMap { (address, held) -> held.map { if (it.address.isEmpty()) it.copy(address = address) else it } }
    }
}
