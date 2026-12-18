package com.kachat.app.services

import android.content.Context
import java.util.concurrent.ConcurrentHashMap

/**
 * A send's leftover going to a fresh quantum-protected address of this account (iOS 63daa3ed
 * `OwnChangeLedger`, owner 2026-12-10). The push service announces it as "Funds received" with the
 * address, which read like money from someone else. Every send K submits
 * ([NodePoolManager.submitWaitingForParent], iOS `NodePoolService.submitTransaction`) is checked here
 * first: an output to a change slot a send holds (the hot wallet's in-flight quantum change picks,
 * Cold Storage's reserved change) is noted, and the Received push for it reads "Leftover Kaspa Moved"
 * ([ReceivedPushWording]). `shared_own_change_v1`: "<txid>|<address>" -> when, 2 hours, the newest 200.
 */
object OwnChangeLedger {
    const val KEY = "shared_own_change_v1"
    private const val PREFS = "kachat_own_change"
    internal const val KEEP_MS = 2 * 60 * 60 * 1000L
    internal const val MAX_ENTRIES = 200

    /** Who holds change slots now, by name (re-registering one replaces it): each answers with the
     *  addresses its sends hold right now, lowercased. */
    private val sources = ConcurrentHashMap<String, () -> Set<String>>()

    fun setSource(name: String, source: () -> Set<String>) {
        sources[name] = source
    }

    /** The change slots sends hold right now (lowercased). */
    fun changeSlotsHeld(): Set<String> =
        sources.values.flatMapTo(HashSet()) { source -> runCatching { source() }.getOrDefault(emptySet()).map { it.lowercase() } }

    /** Notes [transaction]'s outputs to a held change slot, before it goes out. Never throws. */
    fun note(context: Context, transaction: RawTransaction) {
        runCatching {
            val candidates = changeSlotsHeld()
            if (candidates.isEmpty()) return
            val change = candidates.filterTo(HashSet()) { transaction.pays(it) }
            if (change.isEmpty()) return
            val txId = com.kachat.app.util.KaspaTransactionId.compute(transaction).lowercase()
            synchronized(this) {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val ledger = decode(prefs.getString(KEY, null))
                prefs.edit().putString(KEY, encode(updated(ledger, txId, change, System.currentTimeMillis()))).apply()
            }
        }
    }

    /** A raised payment's new try pays its leftover where the first did ([SlowSends], iOS 47463893 `carry`): what was
     *  noted for the earlier tries is noted for [newTxId] too. Never throws. */
    fun carry(context: Context, oldTxIds: List<String>, newTxId: String) {
        runCatching {
            synchronized(this) {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val ledger = decode(prefs.getString(KEY, null))
                val carried = carried(ledger, oldTxIds, newTxId, System.currentTimeMillis())
                if (carried != ledger) prefs.edit().putString(KEY, encode(carried)).apply()
            }
        }
    }

    /** [ledger] with each entry of [oldTxIds] noted again under [newTxId], at [nowMs]. */
    internal fun carried(ledger: Map<String, Long>, oldTxIds: List<String>, newTxId: String, nowMs: Long): Map<String, Long> {
        val prefixes = oldTxIds.map { it.lowercase() + "|" }
        val added = ledger.keys.mapNotNull { entry ->
            prefixes.firstOrNull { entry.startsWith(it) }?.let { "${newTxId.lowercase()}|${entry.removePrefix(it)}" }
        }
        if (added.isEmpty()) return ledger
        return ledger + added.associateWith { nowMs }
    }

    /** Whether K noted [txId]'s output to [address] as a send's own leftover. */
    fun isOwnChange(context: Context, txId: String?, address: String?): Boolean {
        val tx = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        val to = address?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        val stored = runCatching {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        }.getOrNull()
        return key(tx, to) in decode(stored)
    }

    internal fun key(txId: String, address: String) = "$txId|$address"

    /** [ledger] with [change] noted for [txId] at [nowMs]: entries older than two hours gone, the
     *  newest [MAX_ENTRIES] kept. */
    internal fun updated(ledger: Map<String, Long>, txId: String, change: Set<String>, nowMs: Long): Map<String, Long> {
        val kept = ledger.filterValues { nowMs - it < KEEP_MS }.toMutableMap()
        for (address in change) kept[key(txId.lowercase(), address.lowercase())] = nowMs
        if (kept.size <= MAX_ENTRIES) return kept
        return kept.entries.sortedByDescending { it.value }.take(MAX_ENTRIES).associate { it.key to it.value }
    }

    /** One "<key>\t<ms>" per line (a key holds no tab or newline). */
    internal fun encode(ledger: Map<String, Long>): String =
        ledger.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    internal fun decode(raw: String?): Map<String, Long> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return raw.lineSequence().mapNotNull { line ->
            val tab = line.lastIndexOf('\t')
            if (tab <= 0) return@mapNotNull null
            val at = line.substring(tab + 1).toLongOrNull() ?: return@mapNotNull null
            line.substring(0, tab) to at
        }.toMap()
    }
}

/**
 * A Received KAS push (`address_activity`) in K's words (iOS 63daa3ed NotificationService
 * `describeOwnChange`): "Received 50 KAS on kaspa:qq…", the address it landed on, nothing else (the
 * service sends "Funds received" with the address and the amount apart). The sentence is the body,
 * with no title (iOS b5ca77e2, owner 2026-12-18): a title is one line, which cut the address off; the
 * body wraps. A send's own leftover
 * noted by [OwnChangeLedger] as what happened, "Leftover Kaspa Moved". Anything it can't read shows
 * as the push service sent it.
 */
object ReceivedPushWording {
    data class Text(val title: String, val body: String)

    /** iOS's short form: the first 14 characters, "...", the last 6. */
    fun shortAddress(address: String): String =
        if (address.length > 20) address.take(14) + "..." + address.takeLast(6) else address

    /**
     * [received] formats "Received %1$s on %2$s" (the amount with " KAS", the short address);
     * [leftoverTitle] is "Leftover Kaspa Moved"; [leftoverBody] formats "%1$s KAS went to …".
     */
    fun rewrite(
        sentTitle: String,
        sentBody: String,
        amountKas: String?,
        address: String?,
        isOwnChange: Boolean,
        received: (amount: String, place: String) -> String,
        leftoverTitle: () -> String,
        leftoverBody: (amount: String) -> String,
    ): Text {
        var title = sentTitle
        var body = sentBody
        val amount = amountKas?.trim().orEmpty()
        val landed = address?.trim().orEmpty()
        if (amount.isNotEmpty() && landed.isNotEmpty()) {
            title = ""
            body = received("$amount KAS", shortAddress(landed))
        }
        if (isOwnChange) {
            title = leftoverTitle()
            if (amount.isNotEmpty()) body = leftoverBody(amount)
        }
        return Text(title, body)
    }
}
