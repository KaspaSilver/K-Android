package com.kachat.app.services.tokens

import com.kachat.app.services.Outpoint
import com.kachat.app.services.OutpointReservations

/**
 * Coins a "Not confirmed" send spent (iOS `ChatService.unknownOutcomeOutpoints`,
 * `markUnknownOutcome`, `unknownOutcomeKeys`; KaPay's audit, 2026-11-20): "txid:index" -> until
 * when. A submit whose answer was lost gives its coins back to every pick (so a resend picks the
 * same ones), and a kUSDT send built after it spends one of these FIRST ([KusdtTransfer.prepare]),
 * so the two conflict and at most one can land - never paid twice. KAS sends too, since iOS
 * 5d9bb760 (audit 2026-12-01 M1): every submit marks its coins, and every automatic KAS pick leads
 * with one ([leading], [com.kachat.app.util.KaspaUtxoSelector]). Kept as long as a hold lasts
 * ([OutpointReservations.TTL_MS]). Process-wide, like iOS's `ChatService.shared`.
 */
internal class UnknownOutcomeOutpoints(
    private val ttlMs: Long = OutpointReservations.TTL_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val until = HashMap<String, Long>()

    /** A submit's answer was lost: its coins are remembered. Called by
     *  [com.kachat.app.services.NodePoolManager.submitConfirmingKnown]. */
    @Synchronized
    fun mark(outpoints: List<Outpoint>) {
        if (outpoints.isEmpty()) return
        val current = now()
        until.entries.removeAll { it.value <= current }
        val expiry = current + ttlMs
        for (o in outpoints) until[key(o.transactionId, o.index)] = expiry
    }

    /** The largest of [utxos] a "Not confirmed" send spent, as "txid:index" (its own spelling),
     *  null when none: every automatic KAS pick leads with it, so a resend conflicts with the
     *  earlier send and at most one of the two lands (iOS 5d9bb760
     *  `KasiaTransactionBuilder.UnknownOutcomeCoins.leading(in:)`, audit 2026-12-01 M1). */
    fun leading(utxos: List<com.kachat.app.services.UtxoEntry>): String? {
        val marked = keys()
        if (marked.isEmpty()) return null
        return utxos
            .filter { key(it.outpoint.transactionId, it.outpoint.index) in marked }
            .maxByOrNull { it.utxoEntry.amount }
            ?.let { "${it.outpoint.transactionId}:${it.outpoint.index}" }
    }

    /** Every "txid:index" (lowercase) a "Not confirmed" send spent and that may still land. */
    @Synchronized
    fun keys(): Set<String> {
        val current = now()
        return until.filterValues { it > current }.keys.toSet()
    }

    companion object {
        /** The app's one store. */
        val shared = UnknownOutcomeOutpoints()

        fun key(transactionId: String, index: Int): String = "${transactionId.lowercase()}:$index"

        /** Whether a send from this app holds this coin right now (iOS `heldOutpointKeys`): it's
         *  spent, even while the node and Trestly still list it. */
        fun isHeld(transactionId: String, index: Int): Boolean =
            OutpointReservations.shared.isReserved(Outpoint(transactionId = transactionId, index = index))
    }
}
