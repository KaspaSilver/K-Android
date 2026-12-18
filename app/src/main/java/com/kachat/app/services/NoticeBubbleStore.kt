package com.kachat.app.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONArray
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bubbles a received payment_notice filed (iOS `isNoticeBubble` / `markNoticeBubble` /
 * `unmarkNoticeBubble`, IOS-083 run 11).
 *
 * A received payment a payment_notice filed in its sender's chat is that notice's to confirm (its
 * chain check, with the own-address and other-contact rules). The generic incoming-payment code
 * (the REST payment sync) knows nothing of notices, and confirming or moving such a bubble would
 * confirm a claim nobody checked - so it leaves the txids listed here alone. Per wallet (its
 * chatting address), lowercased, the newest [MAX_ENTRIES].
 */
@Singleton
class NoticeBubbleStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("kachat_notice_bubbles", Context.MODE_PRIVATE)

    private fun key(wallet: String) = "bubbles." + wallet.trim().lowercase()

    @Synchronized
    fun isNoticeBubble(wallet: String, txId: String): Boolean = txId.trim().lowercase() in ids(wallet)

    @Synchronized
    fun mark(wallet: String, txId: String) {
        val id = txId.trim().lowercase()
        if (id.isEmpty()) return
        val ids = ids(wallet)
        if (id in ids) return
        save(wallet, (ids + id).takeLast(MAX_ENTRIES))
    }

    @Synchronized
    fun unmark(wallet: String, txId: String) {
        val id = txId.trim().lowercase()
        val ids = ids(wallet)
        if (id !in ids) return
        save(wallet, ids.filter { it != id })
    }

    /** Everything kept for [wallet]: it's going off this device (iOS bfe9f022). */
    @Synchronized
    fun removeAllData(wallet: String) {
        prefs.edit().remove(key(wallet)).remove(claimsKey(wallet)).apply()
    }

    // MARK: Unverified notice bubbles, checked again (iOS 47463893, audit 2026-12-17-2 M4)
    //
    // A notice can come before its payment is in a block: its bubble is filed unverified. Its notice is read again only
    // within the cursor's rewind, so a slow payment stayed unverified for good, and a try whose fee was raised (it never
    // lands) stayed beside the new one. What each claimed is kept, and the payment sync looks at them again.

    /** What an unverified notice bubble claimed: its amount, its memo, the notice's block time and when it was filed. */
    data class Claim(val txId: String, val sompi: Long, val memo: String?, val noticeBlockTime: Long, val at: Long)

    private fun claimsKey(wallet: String) = "claims." + wallet.trim().lowercase()

    @Synchronized
    fun noteClaim(wallet: String, txId: String, sompi: Long, memo: String?, noticeBlockTime: Long, nowMs: Long = System.currentTimeMillis()) {
        val id = txId.trim().lowercase()
        if (id.isEmpty()) return
        val all = claims(wallet).associateBy { it.txId }.toMutableMap()
        all[id] = Claim(id, sompi, memo, noticeBlockTime, nowMs)
        saveClaims(wallet, all.values.sortedByDescending { it.at }.take(MAX_CLAIMS))
    }

    @Synchronized
    fun forgetClaim(wallet: String, txId: String) {
        val id = txId.trim().lowercase()
        val all = claims(wallet)
        if (all.none { it.txId == id }) return
        saveClaims(wallet, all.filter { it.txId != id })
    }

    @Synchronized
    fun claims(wallet: String): List<Claim> {
        val raw = prefs.getString(claimsKey(wallet), null) ?: return emptyList()
        return try {
            val obj = org.json.JSONObject(raw)
            obj.keys().asSequence().mapNotNull { id ->
                val entry = obj.optJSONObject(id) ?: return@mapNotNull null
                val sompi = entry.optLong("sompi", 0L).takeIf { it > 0 } ?: return@mapNotNull null
                Claim(id, sompi, entry.optString("memo", "").takeIf { it.isNotEmpty() }, entry.optLong("notice", 0L), entry.optLong("at", 0L))
            }.toList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun saveClaims(wallet: String, claims: List<Claim>) {
        if (claims.isEmpty()) {
            prefs.edit().remove(claimsKey(wallet)).apply()
            return
        }
        val obj = org.json.JSONObject()
        for (claim in claims) {
            obj.put(claim.txId, org.json.JSONObject().apply {
                put("sompi", claim.sompi)
                claim.memo?.let { put("memo", it) }
                put("notice", claim.noticeBlockTime)
                put("at", claim.at)
            })
        }
        prefs.edit().putString(claimsKey(wallet), obj.toString()).apply()
    }

    private fun ids(wallet: String): List<String> {
        val raw = prefs.getString(key(wallet), null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optString(it).takeIf { s -> s.isNotBlank() } }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(wallet: String, ids: List<String>) {
        if (ids.isEmpty()) {
            prefs.edit().remove(key(wallet)).apply()
            return
        }
        val array = JSONArray()
        ids.forEach { array.put(it) }
        prefs.edit().putString(key(wallet), array.toString()).apply()
    }

    companion object {
        private const val MAX_ENTRIES = 2_000
        /** Unverified claims kept per wallet, the newest (iOS: 200). */
        private const val MAX_CLAIMS = 200
    }
}
