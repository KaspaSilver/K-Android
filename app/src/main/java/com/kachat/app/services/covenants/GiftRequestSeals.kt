package com.kachat.app.services.covenants

import android.content.Context

/**
 * The sealed notes of requests already read, each by its end and the request it came in, "end txid" (iOS 02665da9, audit
 * 2027-01-01). Each asker seals theirs afresh, so the same one a second time isn't them asking. [GiftRequestManager] keeps each
 * account's; the list here is the push handler's, which rings nothing for a copy of one it has seen.
 */
internal object GiftRequestSeals {
    /** How many an account keeps, and how many the push handler does. */
    const val KEPT = 5_000
    const val PUSH_KEPT = 2_000

    /** How many of the account's newest the push handler is given. */
    private const val SHARED = 1_000
    private const val END_LENGTH = 64
    private const val PREFS = "kachat_gift_request_push"
    private const val KEY = "gift_request_seals_v1"

    fun end(payloadHex: String): String = payloadHex.lowercase().takeLast(END_LENGTH)

    fun isWhole(end: String): Boolean = end.length == END_LENGTH

    fun entry(end: String, txId: String): String = "$end $txId"

    fun endOf(entry: String): String = entry.take(END_LENGTH)

    enum class Seen { NEW, SAME_REQUEST, COPY }

    /** What a push's [payloadHex] is beside those [held]. */
    fun seen(held: List<String>, payloadHex: String, txId: String): Seen {
        val end = end(payloadHex)
        if (!isWhole(end)) return Seen.NEW
        val first = held.firstOrNull { it.startsWith(end) } ?: return Seen.NEW
        return if (first.lowercase().endsWith(txId.lowercase())) Seen.SAME_REQUEST else Seen.COPY
    }

    /** A push's request was already read in another transaction: nothing rings, as K doesn't list it. A new one is noted. */
    @Synchronized
    fun isCopy(context: Context, payloadHex: String?, txId: String?): Boolean {
        if (payloadHex.isNullOrEmpty() || txId.isNullOrEmpty()) return false
        val held = read(context)
        return when (seen(held, payloadHex, txId)) {
            Seen.COPY -> true
            Seen.SAME_REQUEST -> false
            Seen.NEW -> {
                val end = end(payloadHex)
                if (isWhole(end)) write(context, held + entry(end, txId.lowercase()))
                false
            }
        }
    }

    /** The account's newest, for the push handler. */
    @Synchronized
    fun share(context: Context, seals: List<String>) {
        val held = read(context)
        val heldSet = held.toHashSet()
        val new = seals.takeLast(SHARED).filter { it !in heldSet }
        if (new.isNotEmpty()) write(context, held + new)
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context): List<String> =
        prefs(context).getString(KEY, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()

    private fun write(context: Context, seals: List<String>) {
        prefs(context).edit().putString(KEY, seals.takeLast(PUSH_KEPT).joinToString("\n")).apply()
    }
}
