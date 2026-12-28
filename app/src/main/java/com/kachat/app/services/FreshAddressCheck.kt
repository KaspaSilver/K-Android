package com.kachat.app.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether an address about to be handed out as a fresh one was ever used (iOS f4e704f4 `freshAddressUsedState`): its
 * history says whether it ever was, and a node whether it holds anything now. The history alone can be behind, or not go
 * back far enough, and another phone with the same words may have used it.
 *
 * One slow or refused answer used to be the end of it: "Couldn't reach the network" on a Fresh Address. So it's asked
 * again, of a second server too. Plain, for tests: [WalletService.freshAddressUsedState] is the app's.
 */
internal object FreshAddressCheck {
    /** Between two asks of the history. */
    const val GAP_MS = 300L

    /** One ask of an address's history: true when it has any, null when the server didn't answer. */
    class History(val timeoutMs: Long, val ask: suspend () -> Boolean?)

    /**
     * True: used. False: fresh. Null: nobody could say, which is never "unused".
     *
     * [known] is what this session already knows; "used" stands for good, "unused" only unless [skipSessionCache].
     * [holdsCoins] is a node's word, null when none answered. [nodeIsEnough]: with no history to be had, a node saying the
     * address is empty counts as fresh.
     */
    suspend fun usedState(
        known: Boolean?,
        skipSessionCache: Boolean,
        nodeIsEnough: Boolean,
        histories: List<History>,
        holdsCoins: suspend () -> Boolean?,
        pause: suspend (Long) -> Unit = { delay(it) },
    ): Boolean? {
        var used: Boolean? = null
        if (known != null && (known || !skipSessionCache)) {
            used = known
        } else {
            for (history in histories) {
                used = withTimeoutOrNull(history.timeoutMs) { answer(history.ask) }
                if (used != null) break
                pause(GAP_MS)
            }
        }
        if (used == true) return true
        val holds = answer(holdsCoins) ?: return used
        if (holds) return true
        return used ?: if (nodeIsEnough) false else null
    }

    /** A failure is no answer; only this coroutine being stopped stops the check. */
    private suspend fun answer(ask: suspend () -> Boolean?): Boolean? = try {
        ask()
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Exception) {
        null
    }
}
