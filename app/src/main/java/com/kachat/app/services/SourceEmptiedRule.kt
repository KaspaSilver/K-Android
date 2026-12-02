package com.kachat.app.services

/**
 * Whether a send leaves its source with nothing (iOS 46bde0ad `ChatService.sendEmptiesSource`):
 * every coin the node lists there ([listed], unfiltered) is one of its inputs ([spentOutpoints],
 * "txid:index") or one a send from this app already spent ([isReserved]). A coin it doesn't spend
 * (an unripe mining reward, a kUSDT coin, one a scheduled KaPost holds, one not yet in a block)
 * stays, so the source isn't empty. An empty listing knows nothing.
 *
 * Owner, 2026-12-01 ("It should only add an address to my list if I explicitly added one"): a
 * regular address's change goes to a new address only when the send empties it, and an emptied
 * address is replaced by the one its change went to ([SpendingChangeSettler]).
 */
object SourceEmptiedRule {
    fun emptiesSource(listed: List<UtxoEntry>, spentOutpoints: Set<String>, isReserved: (UtxoEntry) -> Boolean): Boolean {
        if (listed.isEmpty()) return false
        val spent = spentOutpoints.map { it.lowercase() }.toSet()
        return listed.all { utxo ->
            "${utxo.outpoint.transactionId}:${utxo.outpoint.index}".lowercase() in spent || isReserved(utxo)
        }
    }
}
