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
 * with one ([leading], [com.kachat.app.util.KaspaUtxoSelector]). Process-wide, like iOS's `ChatService.shared`.
 *
 * Kept a day, saved per account (iOS 1c54aa68 `kachat_unknown_outcome_coins_<account>`, audit 2026-12-10-6 MO5): a
 * relaunch or a mark ten minutes old could let a resend take other coins while the first send may still land. A mark
 * only orders a pick (it never holds a coin back), so a coin already spent just never shows up again. Once [install]ed,
 * the marks in memory are always the signed-in account's.
 */
internal class UnknownOutcomeOutpoints(
    private val ttlMs: Long = LIFETIME_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val until = HashMap<String, Long>()

    /** Where an account's marks are saved: "txid:index" -> when marked (epoch ms). */
    interface Storage {
        fun read(account: String): Map<String, Long>
        fun write(account: String, markedAt: Map<String, Long>)
    }

    private var storage: Storage? = null
    private var account: () -> String? = { null }
    /** Whose marks are in [until] (lowercase), once [install]ed. */
    private var loadedFor: String? = null

    /** Saves the marks under [account]'s address, and keeps the signed-in account's in memory. */
    @Synchronized
    fun install(storage: Storage, account: () -> String?) {
        this.storage = storage
        this.account = account
        loadedFor = null
        until.clear()
        follow()
    }

    /** The signed-in account's saved marks in place of the last account's. */
    private fun follow() {
        val store = storage ?: return
        val current = runCatching { account() }.getOrNull()?.lowercase()
        if (current == loadedFor) return
        until.clear()
        loadedFor = current
        if (current == null) return
        val time = now()
        runCatching { store.read(current) }.getOrNull()?.forEach { (key, markedAt) ->
            val expiry = markedAt + ttlMs
            if (expiry > time) until[key] = expiry
        }
    }

    /** A submit whose answer was lost: its coins are remembered. Called by
     *  [com.kachat.app.services.NodePoolManager.submitConfirmingKnown]. [owner]: the account that sent it, captured before
     *  its awaits; another account now, only that account's saved marks get them (iOS `markUnknownOutcome(_:owner:)`,
     *  audit 2026-12-21 L-Sends). */
    @Synchronized
    fun mark(outpoints: List<Outpoint>, owner: String? = null) {
        if (outpoints.isEmpty()) return
        follow()
        val sender = owner?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (sender != null && sender != loadedFor) {
            val store = storage ?: return
            val time = now()
            val saved = (runCatching { store.read(sender) }.getOrNull() ?: emptyMap()).toMutableMap()
            for (o in outpoints) saved[key(o.transactionId, o.index)] = time
            val live = saved.filterValues { time - it < ttlMs }
            val kept = if (live.size > MARK_CAP) {
                live.entries.sortedByDescending { it.value }.take(MARK_CAP).associate { it.key to it.value }
            } else live
            runCatching { store.write(sender, kept) }
            return
        }
        val current = now()
        until.entries.removeAll { it.value <= current }
        val expiry = current + ttlMs
        for (o in outpoints) until[key(o.transactionId, o.index)] = expiry
        save()
    }

    /** The live marks under the signed-in account, the newest [MARK_CAP], as when each was marked. */
    private fun save() {
        val store = storage ?: return
        val owner = loadedFor ?: return
        runCatching { store.write(owner, savedMarks(until, now(), ttlMs)) }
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
        follow()
        val current = now()
        return until.filterValues { it > current }.keys.toSet()
    }

    companion object {
        /** The app's one store. */
        val shared = UnknownOutcomeOutpoints()

        /** How long a "Not confirmed" send's coins lead every pick: a day (iOS 1c54aa68 `unknownOutcomeMarkLifetime`). */
        const val LIFETIME_MS: Long = 86_400_000L
        /** At most this many marks are kept, the newest (iOS `unknownOutcomeMarkCap`). */
        const val MARK_CAP = 200

        /** Where an account's marks are saved (iOS `unknownOutcomeKey(wallet:)`). */
        fun storageKey(account: String): String = "kachat_unknown_outcome_coins_${account.lowercase()}"

        /** [expiries] ("txid:index" -> until when) still live at [now], the newest [MARK_CAP], as when each was marked. */
        fun savedMarks(expiries: Map<String, Long>, now: Long, ttlMs: Long): Map<String, Long> =
            expiries.entries.filter { it.value > now }
                .sortedByDescending { it.value }
                .take(MARK_CAP)
                .associate { it.key to it.value - ttlMs }

        /** Marks kept in a SharedPreferences file, one JSON object per account. */
        fun prefsStorage(prefs: android.content.SharedPreferences): Storage = object : Storage {
            override fun read(account: String): Map<String, Long> {
                val text = prefs.getString(storageKey(account), null) ?: return emptyMap()
                val json = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return emptyMap()
                return json.keys().asSequence().mapNotNull { k -> json.optLong(k, -1L).takeIf { it > 0 }?.let { k to it } }.toMap()
            }

            override fun write(account: String, markedAt: Map<String, Long>) {
                val key = storageKey(account)
                if (markedAt.isEmpty()) {
                    prefs.edit().remove(key).apply()
                } else {
                    prefs.edit().putString(key, org.json.JSONObject(markedAt as Map<*, *>).toString()).apply()
                }
            }
        }

        fun key(transactionId: String, index: Int): String = "${transactionId.lowercase()}:$index"

        /** Whether a send from this app holds this coin right now (iOS `heldOutpointKeys`): it's
         *  spent, even while the node and Trestly still list it. */
        fun isHeld(transactionId: String, index: Int): Boolean =
            OutpointReservations.shared.isReserved(Outpoint(transactionId = transactionId, index = index))
    }
}
