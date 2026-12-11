package com.kachat.app.repository

/**
 * A page of incoming group messages stored in one write at its end, not two or more per message (iOS 1c54aa68
 * `GroupStore.performBatch`, audit 2026-12-10 M7). Each row is checked, decrypted and claimed as before, then
 * [collect]ed; [flush] writes the page's claims and rows together and only then runs each row's follow-up
 * (unread, mentions, banners) with whether its row went in. Nothing but the writes runs inside the write, so the
 * database is never held while settings or notifications are waited for.
 *
 * A claim made during the page is answered from here until it's written ([claimedTxId]), the way iOS's view
 * context answers from rows not saved yet, so a replay inside the same page is still caught. Rows that aren't
 * plain messages (an edit, a reaction, a member's answer) read other rows: the handler flushes before those.
 * Dropped unwritten (a cancel), nothing is lost: the claims weren't written either, so the next pass takes the
 * rows again.
 */
class GroupPageBatch<R>(
    /** Writes the claims, then the rows whose claim held, in one transaction; true for each row that went in. */
    private val write: suspend (claims: List<Claim>, rows: List<R>) -> List<Boolean>,
    /** A follow-up that failed: logged, and the rest still run (each row was its own try before). */
    private val onFollowUpError: (Throwable) -> Unit = {},
) {
    data class Claim(val walletAddress: String, val messageKey: String, val groupId: String, val txId: String, val blockTime: Long)

    private class Pending<R>(val row: R, val after: suspend (inserted: Boolean) -> Unit)

    private val claims = LinkedHashMap<String, Claim>()
    private val pending = ArrayList<Pending<R>>()

    val isEmpty: Boolean @Synchronized get() = claims.isEmpty() && pending.isEmpty()

    /** The transaction this page claimed [messageKey] for, if it did. */
    @Synchronized
    fun claimedTxId(walletAddress: String, messageKey: String): String? = claims["$walletAddress|$messageKey"]?.txId

    /** Claims [messageKey] for [txId] in this page. False when the page already gave it to another transaction. */
    @Synchronized
    fun claim(walletAddress: String, messageKey: String, groupId: String, txId: String, blockTime: Long): Boolean {
        val key = "$walletAddress|$messageKey"
        claims[key]?.let { return it.txId == txId }
        claims[key] = Claim(walletAddress, messageKey, groupId, txId, blockTime)
        return true
    }

    /** A row to store at the page's end, and what to do once it's known whether it went in. */
    @Synchronized
    fun collect(row: R, after: suspend (inserted: Boolean) -> Unit) {
        pending += Pending(row, after)
    }

    /** Writes everything collected in one go, then runs the follow-ups in arrival order. */
    suspend fun flush() {
        val takenClaims: List<Claim>
        val taken: List<Pending<R>>
        synchronized(this) {
            if (claims.isEmpty() && pending.isEmpty()) return
            takenClaims = claims.values.toList()
            taken = pending.toList()
            claims.clear()
            pending.clear()
        }
        val inserted = write(takenClaims, taken.map { it.row })
        taken.forEachIndexed { i, p ->
            try {
                p.after(inserted.getOrElse(i) { false })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                onFollowUpError(e)
            }
        }
    }

    companion object {
        /** The "wallet|messageKey" of each claim another transaction holds after the write: [held] are the
         *  indices of [claims] that are still this page's. A row under one of them is a replay and isn't stored. */
        fun lostClaimKeys(claims: List<Claim>, held: Set<Int>): Set<String> =
            claims.filterIndexed { i, _ -> i !in held }.mapTo(HashSet()) { "${it.walletAddress}|${it.messageKey}" }
    }
}

/** A plain group message waiting for its page's write, under the claim key ("wallet|group|sender|epoch|msgId")
 *  it was claimed with. */
data class GroupBatchRow(val entity: com.kachat.app.models.GroupMessageEntity, val claimKey: String)
