package com.kachat.app.services.covenants

import android.util.Log
import androidx.annotation.StringRes
import com.kachat.app.services.AddressActivityService
import com.kachat.app.services.NetworkService
import com.kachat.app.services.NodePoolManager
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.coldUtxosOfAddress
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.UtxoMath
import com.kachat.app.util.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** A string in the app's language; where there's no app (a unit test), [fallback]. */
internal fun covenantText(@StringRes id: Int, fallback: String, vararg args: Any?): String =
    runCatching { tr(id, *args) }.getOrDefault(fallback)

/** "txid:index", lowercase: the name every coin goes by here. */
internal fun coinName(coin: UtxoEntry): String = coinName(coin.outpoint.transactionId, coin.outpoint.index)
internal fun coinName(txId: String, index: Int): String = "${txId.lowercase()}:${index.toUInt()}"

/** The coins a transaction spends, by name. */
internal fun spentCoins(transaction: RawTransaction): List<String> =
    transaction.inputs.map { coinName(it.previousOutpoint.transactionId, it.previousOutpoint.index) }

/**
 * What Kaspa Gifts and Covenants ask of the network, and nothing more: coins, the DAA score and sending from the node
 * pool, histories from the REST API (iOS bbb15042 uses `NodePoolService` and `ChatService.fetchFullTransactionsResult`).
 * No indexer and no server of K's has a part in either.
 */
@Singleton
class CovenantNetwork @Inject constructor(
    private val nodePoolManager: NodePoolManager,
    private val networkService: NetworkService,
    private val addressActivityService: AddressActivityService,
) {
    /**
     * Every coin at [addresses]: a node, asked twice, then the REST API, one request an address, unless
     * [allowRestFallback] is off. Throws when nothing answers: no answer is never "no coins".
     */
    suspend fun coins(addresses: List<String>, allowRestFallback: Boolean = true): List<UtxoEntry> = withContext(Dispatchers.IO) {
        if (addresses.isEmpty()) return@withContext emptyList()
        var failure: Exception? = null
        repeat(2) {
            // the second time on a fresh connection, if nothing answered: the first may have died silently
            if (failure?.let(::gotNoAnswer) == true) nodePoolManager.refreshBroadcastConnection()
            try {
                return@withContext nodePoolManager.getUtxosByAddressesFromNode(addresses).map { placed(it) }
            } catch (e: TimeoutCancellationException) {
                // never a cancellation to whoever asked
                failure = IllegalStateException(UNREACHABLE, e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e
            }
            Log.w(TAG, "Node coin read failed: ${failure?.message}")
        }
        val api = if (allowRestFallback) networkService.kaspaRestApi.value else null
        if (api == null) throw failure ?: IllegalStateException(UNREACHABLE)
        val all = addresses.chunked(4).flatMap { few ->
            coroutineScope { few.map { async { api.coldUtxosOfAddress(it) } }.awaitAll().flatten() }
        }
        UtxoMath.checkedFromNetwork(all) { it.utxoEntry.amount }
    }

    private fun gotNoAnswer(e: Exception): Boolean = e.cause is TimeoutCancellationException || nodePoolManager.isTransportFailure(e)

    /** A node may leave a coin's address out: it's in the script. Only script addresses are ever asked about here. */
    private fun placed(coin: UtxoEntry): UtxoEntry {
        if (coin.address.isNotEmpty()) return coin
        val script = runCatching { KachatNames.unhex(coin.utxoEntry.scriptPublicKey.scriptPublicKey) }.getOrNull()
        return if (script?.size == 35) coin.copy(address = ContractSpend.address(script)) else coin
    }

    /** The network's own count, ten a second; null when no node answers. */
    suspend fun virtualDaaScore(): Long? = withContext(Dispatchers.IO) {
        repeat(2) {
            try {
                return@withContext nodePoolManager.getBroadcastConnection().getBlockDagInfo().virtualDaaScore.takeIf { it > 0L }
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "The virtual DAA score timed out")
                nodePoolManager.refreshBroadcastConnection()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read the virtual DAA score: ${e.message}")
                if (nodePoolManager.isTransportFailure(e)) nodePoolManager.refreshBroadcastConnection()
            }
        }
        null
    }

    /**
     * An address's transactions, the newest first, up to [maxTransactions] (and no page past one reaching back before
     * [stopAtBlockTime], epoch ms, when it's set); null when a page couldn't be read
     * after its retries: part of a history never decides where someone's Kaspa went.
     */
    suspend fun history(address: String, maxTransactions: Int, stopAtBlockTime: Long = 0L): List<TransactionResponse>? = withContext(Dispatchers.IO) {
        val all = ArrayList<TransactionResponse>()
        var offset = 0
        while (all.size < maxTransactions) {
            val page = page(address, offset) ?: return@withContext null
            if (page.isEmpty()) break
            all += page
            if (page.size < PAGE_SIZE) break
            // nothing older than [stopAtBlockTime] is wanted (iOS `fetchFullTransactionsResult(stopAtBlockTime:)`, b4ca4a7b
            // gift requests; audit 2026-12-05-2 M6)
            if (stopAtBlockTime > 0L && page.any { (it.blockTime ?: Long.MAX_VALUE) < stopAtBlockTime }) break
            offset += PAGE_SIZE
        }
        all
    }

    private suspend fun page(address: String, offset: Int): List<TransactionResponse>? {
        for ((attempt, wait) in RETRY_DELAYS_MS.withIndex()) {
            if (wait > 0L) delay(wait)
            val page = networkService.historyPageApi(attempt) ?: continue
            try {
                return page.api.getTransactions(address, limit = PAGE_SIZE, offset = offset)
            } catch (e: TimeoutCancellationException) {
                Log.w(TAG, "History page timed out")
            } catch (e: CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                // 4xx other than 429 will not improve by asking again
                if (e.code() != 429 && e.code() < 500) return null
            } catch (e: Exception) {
                Log.w(TAG, "History page failed: ${e.javaClass.simpleName}")
            } finally {
                page.close()
            }
        }
        return null
    }

    /** Which of [addresses] the chain has ever seen, lowercase; null when that couldn't be asked. */
    suspend fun everUsed(addresses: List<String>): Set<String>? =
        addressActivityService.lastActivity(addresses)?.keys?.mapTo(HashSet()) { it.lowercase() }

    /**
     * Sends [transaction] and returns its id. Its coins are out of every other pick from before the submit. An answer
     * that was lost throws [com.kachat.app.services.SendOutcomeUnknownException]; a transaction the network already has
     * is one that went. Invites pass [escalateOrphan] false, as the iPhone does (iOS 7e0a520b).
     */
    suspend fun submit(transaction: RawTransaction, escalateOrphan: Boolean = true): String = withContext(Dispatchers.IO) {
        val txId = KaspaTransactionId.compute(transaction)
        try {
            nodePoolManager.submitConfirmingKnown(transaction, networkService.kaspaRestApi.value) {
                nodePoolManager.submitReconnectingOnce(transaction, escalateOrphan = escalateOrphan)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // iOS `acceptedTransactionId(from:)`
            if (e.message?.lowercase()?.contains("already accepted by the consensus") != true) throw e
        }
        txId
    }

    private companion object {
        const val TAG = "CovenantNetwork"
        const val PAGE_SIZE = 50
        const val UNREACHABLE = "Couldn't reach the server. Check the address in Settings and your connection."

        /** iOS `historyPageRetryDelaysSeconds`. */
        val RETRY_DELAYS_MS = listOf(0L, 600L, 2_000L, 5_000L)
    }
}
