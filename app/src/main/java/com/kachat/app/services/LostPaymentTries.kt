package com.kachat.app.services

import android.content.Context
import org.json.JSONObject

/**
 * Tries that lost to a raised fee (iOS 75f61141, audit 2026-12-20 M1; MESSAGING.md "Raise the Fee").
 *
 * A payment whose fee was raised has two ids; only one lands. The notice for the other one never stands for a payment: per
 * account, the newest [MAX_ENTRIES], noted when the payer's K moves the row ([ChatPaymentSender.movePaymentRow]) and when a
 * notice names the try it `replaces`.
 *
 * An entry is the bare txid when this account's own K said so (its own move, or its own notice read back), else
 * "<contact>|<txid>": a contact's notice speaks only for the notices that contact sends. Each keeps when it was marked (ms), so
 * a later word wins, whatever order the notices are read in.
 */
internal object LostPaymentTries {
    const val MAX_ENTRIES = 500

    private fun key(wallet: String) = "tries." + wallet.trim().lowercase()
    private fun prefs(context: Context) = context.getSharedPreferences("kachat_lost_payment_tries_v2", Context.MODE_PRIVATE)

    fun entry(txId: String, scope: String?): String = (scope?.let { it.trim().lowercase() + "|" } ?: "") + txId.trim().lowercase()

    /** [tries] with [txId] marked lost at [atMs], unless a later word marked it already. Pure. */
    fun marked(tries: Map<String, Long>, txId: String, scope: String?, atMs: Long): Map<String, Long> {
        val entry = entry(txId, scope)
        if ((tries[entry] ?: Long.MIN_VALUE) >= atMs) return tries
        val next = tries + (entry to atMs)
        // the newest 500
        return if (next.size > MAX_ENTRIES) next.entries.sortedByDescending { it.value }.take(MAX_ENTRIES).associate { it.key to it.value } else next
    }

    /** When [txId] was last marked lost, by this account's own word or (with [scope]) by that contact's; null when it isn't. Pure. */
    fun markOf(tries: Map<String, Long>, txId: String, scope: String?): Long? =
        listOfNotNull(tries[entry(txId, null)], scope?.let { tries[entry(txId, it)] }).maxOrNull()

    /**
     * What a notice for [txId], sent at [noticeAt] by [scope] (null: this account's own), leaves behind: [tries] with the try it
     * [replaces] marked lost. The newer word wins: an earlier try that landed after all is sent again naming the raised one, and
     * reading that before the raise's own notice mustn't let the raise's undo it. Pure.
     */
    fun afterNotice(tries: Map<String, Long>, txId: String, replaces: String?, scope: String?, noticeAt: Long): Map<String, Long> {
        if (replaces == null || (markOf(tries, txId, scope) ?: Long.MIN_VALUE) > noticeAt) return tries
        // the try it names is the one that counts now, even one an earlier notice had replaced (it landed after all)
        return marked(tries - entry(txId, scope), replaces, scope, noticeAt)
    }

    @Synchronized
    fun load(context: Context, wallet: String): Map<String, Long> {
        val text = prefs(context).getString(key(wallet), null) ?: return emptyMap()
        return runCatching {
            val json = JSONObject(text)
            json.keys().asSequence().associateWith { json.getLong(it) }
        }.getOrDefault(emptyMap())
    }

    @Synchronized
    private fun change(context: Context, wallet: String, how: (Map<String, Long>) -> Map<String, Long>) {
        val before = load(context, wallet)
        val after = how(before)
        if (after == before) return
        prefs(context).edit().putString(key(wallet), JSONObject(after).toString()).apply()
    }

    /** This account's own K moved the payment from [old] to [new]: [new] is the one that counts. */
    fun moved(context: Context, wallet: String, old: String, new: String) =
        change(context, wallet) { marked(it, old, null, System.currentTimeMillis()) - entry(new, null) }

    /** No try of a payment can land any more ([SlowSends] `dropped`, iOS 953af3a1 `noteLostPaymentTry`, audit 2026-12-21
     *  M7): [txId]'s notice, read back or still on its way, never files a bubble again. */
    fun lost(context: Context, wallet: String, txId: String) =
        change(context, wallet) { marked(it, txId, null, System.currentTimeMillis()) }

    /** See [afterNotice]. True when the notice names a try that lost: it files nothing. */
    fun noted(context: Context, wallet: String, txId: String, replaces: String?, scope: String?, noticeAt: Long): Boolean {
        change(context, wallet) { afterNotice(it, txId, replaces, scope, noticeAt) }
        return isLost(context, wallet, txId, scope)
    }

    fun isLost(context: Context, wallet: String, txId: String, scope: String?): Boolean = markOf(load(context, wallet), txId, scope) != null

    /** Delete Account. */
    @Synchronized
    fun removeAllData(context: Context, wallet: String) {
        prefs(context).edit().remove(key(wallet)).apply()
    }
}
