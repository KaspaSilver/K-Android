package com.kachat.app.services

import com.kachat.app.services.kachatnames.KachatNamesActions
import com.kachat.app.util.KaspaNetwork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Whether the network is busy enough for the fee speeds to matter (iOS f4e704f4 / 03fbc59c
 * `NetworkCongestion`), by the usernames' own rule ([KachatNamesActions.FeeEstimate.isBusy]): Normal costs clearly
 * more than the least, or is a wait. Unknown is not busy.
 */
class NetworkCongestion internal constructor(
    private val scope: CoroutineScope,
    private val network: () -> KaspaNetwork.Type,
    private val nowMs: () -> Long,
    private val pause: suspend (Long) -> Unit,
    /** Whether a node's estimate reads as busy; null when none answered. */
    private val readsBusy: suspend () -> Boolean?,
) {
    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private var readAt: Long? = null
    private var readFor: KaspaNetwork.Type? = null
    private var look: Job? = null
    private val lock = Any()

    /**
     * Asks a node, at most every 20 seconds. Busy only when a second look, 2 seconds on, says so too: a node's estimate
     * jumps for a second at a time on a quiet network.
     *
     * The look goes on when the screen that asked closes: cut short between its two reads it counted as a quiet network
     * for the next 20 seconds (iOS 03fbc59c, audit 2026-12-26).
     */
    suspend fun refresh() {
        val running = synchronized(lock) {
            look?.takeIf { it.isActive } ?: scope.launch { read() }.also { look = it }
        }
        running.join()
    }

    private suspend fun read() {
        val asked = network()
        if (readFor != asked) {
            _isBusy.value = false
            readAt = null
        }
        val now = nowMs()
        if (readAt?.let { now - it <= MIN_GAP_MS } == true) return
        readFor = asked
        readAt = now
        var busy = answer()
        if (busy == null) {
            // nobody answered: the next ask looks again
            if (readFor == asked) readAt = null
            return
        }
        if (busy && !_isBusy.value) {
            pause(SECOND_LOOK_MS)
            busy = answer() ?: false
        }
        if (readFor == asked) _isBusy.value = busy
    }

    private suspend fun answer(): Boolean? = try {
        readsBusy()
    } catch (e: CancellationException) {
        // a node's own timeout is no answer; only this look being stopped is a stop
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    }

    companion object {
        internal const val MIN_GAP_MS = 20_000L
        internal const val SECOND_LOOK_MS = 2_000L

        /** A node's fee estimate, (priority, normal): set by [NodePoolManager]. */
        @Volatile
        var nodeFeeEstimate: (suspend () -> Pair<NodePoolManager.NodeFeeBucket, NodePoolManager.NodeFeeBucket>)? = null

        val shared: NetworkCongestion by lazy {
            NetworkCongestion(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                network = { KaspaNetwork.launch },
                nowMs = { android.os.SystemClock.elapsedRealtime() },
                pause = { delay(it) },
                readsBusy = {
                    nodeFeeEstimate?.invoke()?.let { (priority, normal) ->
                        KachatNamesActions.FeeEstimate(normal.feerate, normal.seconds, priority.feerate, priority.seconds).isBusy
                    }
                },
            )
        }
    }
}
