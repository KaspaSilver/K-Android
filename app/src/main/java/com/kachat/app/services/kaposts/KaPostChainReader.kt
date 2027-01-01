package com.kachat.app.services

import android.util.Log
import com.kachat.app.util.KaPostsProtocol
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads a KaPost straight off the transaction it was published as. Mirrors iOS's
 * `KaPostChainReader`.
 *
 * The K indexer has no single-post lookup (`get-post?id=` is still a NEEDED item in
 * KAPOSTS_INDEXER.md), so any post outside the feed window is unanswerable by the API - which is
 * why opening a shared or notified post used to fail with "Post not found - it may be older than
 * the feed window" once the search through feed, own profile and the notification author's posts
 * came up empty. The chain has every post that ever existed: the post id IS the transaction id.
 */
@Singleton
class KaPostChainReader @Inject constructor(
    private val networkService: NetworkService,
    /** An address's transactions, read only as a KaPost needs them. */
    private val kaPostApiProvider: KaPostApiProvider,
) {
    data class Record(
        val txId: String,
        val action: String,
        val authorPubkey: String,
        val message: String,
        /** Parent for a reply, quoted post for a quote. */
        val referencedId: String?,
        val blockTimeMillis: Long?,
    ) {
        /** Minutes old, or not in a block yet: the indexer may not have read it, so its "no such post" isn't a delete (iOS
         *  02665da9). */
        fun isNew(now: Long = System.currentTimeMillis()): Boolean =
            blockTimeMillis == null || now - blockTimeMillis < NEW_FOR_MS
    }

    /** [fetch], but null for one the indexer says isn't there ([lookUp], [KaPostsService.fetchPost]): deleted by its author,
     *  which the chain never shows (iOS 02665da9 `fetchUnlessDeleted`, audit 2027-01-01). */
    suspend fun fetchUnlessDeleted(txId: String, lookUp: suspend (String) -> Any?): Record? {
        val isMissing = try {
            lookUp(txId)
            false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            (e as? KaPostsApiException)?.isNotFound == true
        }
        return fetch(txId)?.takeIf { !isMissing || it.isNew() }
    }

    /**
     * Null when the REST API has no such transaction, when it carries no payload, or when the
     * payload is not a KaPosts message (a vote, a follow, or another app's transaction).
     */
    suspend fun fetch(txId: String): Record? {
        if (txId.isEmpty()) return null
        // NetworkService builds its clients from a settings Flow, so a cold start can reach here
        // before one exists.
        val api = networkService.kaspaRestApi.value
            ?: withTimeoutOrNull(5_000) { networkService.kaspaRestApi.filterNotNull().first() }
            ?: return null
        val tx = try {
            api.getTransactionPayload(txId)
        } catch (e: Exception) {
            Log.w(TAG, "No transaction for post ${txId.take(12)}: ${e.message}")
            return null
        }
        val payload = tx.payload?.takeIf { it.isNotBlank() }?.let { hexToString(it) } ?: return null
        val parsed = KaPostsProtocol.parseChainPayload(payload) ?: return null
        return Record(
            txId = txId,
            action = parsed.action,
            authorPubkey = parsed.authorPubkey,
            message = parsed.message,
            referencedId = parsed.referencedId,
            blockTimeMillis = tx.blockTime,
        )
    }

    /** One page of [address]'s transactions from Kaspa REST, or null when it didn't answer
     *  (iOS ee5ec98 `KaPostsChainPosts.posts(ofPubkey:)`). */
    suspend fun addressPayloads(address: String, limit: Int, offset: Int): List<AddressPayloadRow>? {
        val api = kaPostApiProvider.restPayloadApi.value
            ?: withTimeoutOrNull(5_000) { kaPostApiProvider.restPayloadApi.filterNotNull().first() }
            ?: return null
        return try {
            withTimeoutOrNull(20_000) { api.getAddressPayloads(address, limit, offset) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "No transactions for an address: ${e.message}")
            null
        }
    }

    private fun hexToString(hex: String): String? = try {
        val clean = hex.trim()
        if (clean.length % 2 != 0) null
        else String(ByteArray(clean.length / 2) {
            clean.substring(it * 2, it * 2 + 2).toInt(16).toByte()
        }, Charsets.UTF_8)
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TAG = "KaPostChainReader"
        const val NEW_FOR_MS = 10 * 60_000L
    }
}
