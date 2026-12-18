package com.kachat.app.services

/**
 * Every coin a transaction from this app spent, or is spending right now, from any address and
 * any send path - chat sends, payments, KNS inscriptions, `.kachat` names - keyed by lowercased
 * outpoint, with when it may be picked again. Every coin pick leaves these out until then
 * (iOS `ChatService.reservedMessageOutpoints`, `unreservedUtxos`).
 *
 * Shared by [KaspaWalletEngine] (its picks and its record of what a send spent) and
 * [NodePoolManager] (which holds a transaction's coins from before its submit, iOS 83806b3d
 * `holdOutpointsForSubmit`). One store for the whole process, as iOS's ChatService is.
 *
 * A spent coin stays out for [ttlMs] (10 minutes, iOS 83806b3d `reservedOutpointTTL`): a
 * transaction can wait in the mempool for minutes, and offering its coin again makes the next
 * send a rejected double spend.
 */
internal class OutpointReservations(
    private val ttlMs: Long = TTL_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Lowercased outpoint key -> until when (epoch millis) it stays out of every pick. */
    private val until = HashMap<String, Long>()

    /** What a [hold] changed: each key and what it held before (null: nothing), for [release]. */
    class Hold internal constructor(internal val entries: List<Pair<String, Long?>>)

    /** Whether [outpoint] was spent, or may have been, by a transaction from this app and is
     *  still kept out of picks. */
    @Synchronized
    fun isReserved(outpoint: Outpoint): Boolean {
        val expiry = until[key(outpoint)] ?: return false
        return expiry > now()
    }

    /** Keeps [outpoints] out of every pick for [ttlMs] from now: the inputs of a transaction that
     *  was sent. A coin already held for longer keeps its own time. Saved with [owner]'s account
     *  (the signed-in one when null), so a relaunch still keeps them out (iOS 47463893
     *  `saveSpentOutpoints`: reopened on a busy network, K offered a coin one of its own waiting
     *  sends had already spent). */
    @Synchronized
    fun reserve(outpoints: List<Outpoint>, owner: String? = null) {
        if (outpoints.isEmpty()) return
        val current = now()
        until.entries.removeAll { it.value <= current }
        val expiry = current + ttlMs
        outpoints.forEach { outpoint ->
            val k = key(outpoint)
            val existing = until[k]
            if (existing == null || existing < expiry) until[k] = expiry
        }
        save(outpoints.map(::key), expiry, owner)
    }

    // MARK: Saved with the account (iOS 47463893 `spentOutpointsKey`, `loadSpentOutpoints`, `releaseSpentOutpoints`)

    /** Where an account's held coins are saved: "txid:index" -> until when (epoch ms). */
    interface Storage {
        fun read(account: String): Map<String, Long>
        fun write(account: String, until: Map<String, Long>)
    }

    private var storage: Storage? = null
    private var account: () -> String? = { null }

    /** Saves held coins under the signed-in account ([account]). */
    @Synchronized
    fun install(storage: Storage, account: () -> String?) {
        this.storage = storage
        this.account = account
    }

    private fun save(keys: List<String>, until: Long, owner: String?) {
        val store = storage ?: return
        val wallet = (owner ?: runCatching { account() }.getOrNull())?.lowercase() ?: return
        if (keys.isEmpty()) return
        runCatching {
            val time = now()
            val saved = store.read(wallet).filterValues { it > time }.toMutableMap()
            keys.forEach { saved[it] = until }
            store.write(wallet, savedSpent(saved))
        }
    }

    /** [wallet]'s saved held coins back in memory, once it's signed in: never one [unknownOutcome] marks, which has to
     *  lead the next pick, and none that expired. */
    @Synchronized
    fun loadSaved(wallet: String, unknownOutcome: Set<String> = emptySet()) {
        val store = storage ?: return
        val time = now()
        runCatching { store.read(wallet.lowercase()) }.getOrNull()?.forEach { (k, expiry) ->
            if (expiry > time && k !in unknownOutcome && (until[k] ?: 0L) < expiry) until[k] = expiry
        }
    }

    /** A waiting send said not to have gone through: its coins go back into the pick at once, in memory and saved, where
     *  the unknown-outcome mark puts them first (audit 2026-12-17-2 H1). */
    @Synchronized
    fun releaseSpent(outpoints: List<Outpoint>, owner: String) {
        val keys = outpoints.map(::key).toSet()
        keys.forEach { until.remove(it) }
        val store = storage ?: return
        runCatching {
            val saved = store.read(owner.lowercase()).toMutableMap()
            if (keys.any { saved.remove(it) != null }) store.write(owner.lowercase(), saved)
        }
    }

    /**
     * Called just BEFORE a submit: the transaction's coins leave every pick while its submit runs,
     * so a send running beside it (a name action, a payment) can't build on the same coins. A coin
     * already held at least as long is left as it is. [release] undoes it.
     */
    @Synchronized
    fun hold(outpoints: List<Outpoint>): Hold {
        val expiry = now() + ttlMs
        val held = ArrayList<Pair<String, Long?>>()
        val seen = HashSet<String>()
        for (outpoint in outpoints) {
            val k = key(outpoint)
            if (!seen.add(k)) continue
            val previous = until[k]
            if (previous != null && previous >= expiry) continue
            held += k to previous
            until[k] = expiry
        }
        return Hold(held)
    }

    /** A submit that failed, or whose outcome is unknown: its coins go back to what they were, so
     *  a resend picks the same ones and at most one of the two can land (iOS `releaseSubmitHold`). */
    @Synchronized
    fun release(hold: Hold) {
        for ((k, previous) in hold.entries) {
            if (previous != null) until[k] = previous else until.remove(k)
        }
    }

    companion object {
        /** iOS `reservedOutpointTTL`: 600 s. */
        const val TTL_MS = 10 * 60 * 1000L

        /** The app's one store (iOS's `ChatService.shared`). */
        val shared = OutpointReservations()

        /** The node and REST spell a transaction id in either case. */
        private fun key(outpoint: Outpoint) = "${outpoint.transactionId}:${outpoint.index}".lowercase()

        /** At most this many held coins are saved per account, the latest held (iOS 300). */
        const val SAVED_CAP = 300

        /** [until] capped at [SAVED_CAP], the latest first. */
        fun savedSpent(until: Map<String, Long>): Map<String, Long> =
            if (until.size <= SAVED_CAP) until else until.entries.sortedByDescending { it.value }.take(SAVED_CAP).associate { it.key to it.value }

        /** Where an account's held coins are saved (iOS `kachat_spent_outpoints_v1_<wallet>`). */
        fun storageKey(account: String): String = "kachat_spent_outpoints_v1_${account.lowercase()}"

        /** Held coins in a SharedPreferences file, one JSON object per account. */
        fun prefsStorage(prefs: android.content.SharedPreferences): Storage = object : Storage {
            override fun read(account: String): Map<String, Long> {
                val text = prefs.getString(storageKey(account), null) ?: return emptyMap()
                val json = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return emptyMap()
                return json.keys().asSequence().mapNotNull { k -> json.optLong(k, -1L).takeIf { it > 0 }?.let { k to it } }.toMap()
            }

            override fun write(account: String, until: Map<String, Long>) {
                val key = storageKey(account)
                if (until.isEmpty()) prefs.edit().remove(key).apply()
                else prefs.edit().putString(key, org.json.JSONObject(until as Map<*, *>).toString()).apply()
            }
        }

        /** The file [prefsStorage] is given. */
        const val PREFS = "kachat_spent_outpoints"
    }
}
