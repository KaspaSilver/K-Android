package com.kachat.app.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * How a read goes round the node pool, as iPhone 1c54aa68's `NodePoolService` does it, kept apart from the pool so each
 * rule is tested on its own. [NodePoolManager] picks the nodes and asks them.
 */
internal object NodeAsks {
    /** A coin read asks at most this many nodes, within [UTXO_READ_DEADLINE_MS] in all (iOS `utxoReadMaxNodes`, audit
     *  2026-12-10-3 M14). */
    const val UTXO_READ_MAX_NODES = 3
    const val UTXO_READ_DEADLINE_MS = 20_000L
    /** A node not yet connected is only dialled with more than this much of the deadline left (iOS
     *  `utxoReadConnectReserve`: its connect takes up to 5 s). */
    const val UTXO_READ_CONNECT_RESERVE_MS = 6_000L
    /** One node's coin read, at most (iOS `OperationClass.getUtxosByAddress.timeout`). */
    const val UTXO_REQUEST_TIMEOUT_MS = 15_000L

    /**
     * iOS `readUtxos`'s node half: [nodes] one after another, at most [UTXO_READ_MAX_NODES], the first answer kept.
     * Stops once a second or less of the 20 s is left; skips a node not yet connected when no more than
     * [UTXO_READ_CONNECT_RESERVE_MS] is left (a connected one further down may still answer). Each ask gets the
     * request limit or what's left of the 20 s, whichever is less. Null: no node answered (iOS then asks the REST API,
     * whose answer a node-only check counts as none). A failure is the next node's turn; a cancel goes on.
     */
    suspend fun <T : Any> readFromNodes(
        nodes: List<String>,
        isConnected: (String) -> Boolean,
        nowMs: () -> Long,
        ask: suspend (node: String, timeoutMs: Long) -> T,
    ): T? {
        val deadline = nowMs() + UTXO_READ_DEADLINE_MS
        for (node in nodes.distinct().take(UTXO_READ_MAX_NODES)) {
            val remaining = deadline - nowMs()
            if (remaining <= 1_000L) break
            // too little time left to dial this one
            if (!isConnected(node) && remaining <= UTXO_READ_CONNECT_RESERVE_MS) continue
            val timeout = minOf(UTXO_REQUEST_TIMEOUT_MS, deadline - nowMs())
            if (timeout <= 1_000L) break
            try {
                return ask(node, timeout)
            } catch (e: TimeoutCancellationException) {
                // this node's time ran out: the next one
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // this node failed: the next one
            }
        }
        return null
    }

    /**
     * iOS `getMempoolEntry`'s task group: every ask at once, the first to answer with something wins and the others are
     * cancelled; null when none does. A failed ask counts as no answer.
     */
    suspend fun <T : Any> firstAnswer(asks: List<suspend () -> T?>): T? {
        if (asks.isEmpty()) return null
        return coroutineScope {
            val answers = Channel<T?>(asks.size)
            val jobs = asks.map { ask ->
                launch {
                    val answer = try {
                        ask()
                    } catch (e: TimeoutCancellationException) {
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    answers.send(answer)
                }
            }
            var found: T? = null
            for (i in asks.indices) {
                found = answers.receive()
                if (found != null) break
            }
            jobs.forEach { it.cancel() }
            found
        }
    }
}
