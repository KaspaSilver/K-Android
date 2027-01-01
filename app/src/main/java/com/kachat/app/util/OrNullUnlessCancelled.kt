package com.kachat.app.util

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** [block]'s answer, or null when it failed, a timeout of its own included; a cancelled caller stays cancelled. */
suspend fun <T> orNullUnlessCancelled(block: suspend () -> T?): T? = try {
    block()
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    null
}

/** [block], its own timeout thrown as an ordinary failure to reach the node; a cancelled caller stays cancelled. */
suspend fun <T> timeoutAsFailure(block: suspend () -> T): T = try {
    block()
} catch (e: kotlinx.coroutines.TimeoutCancellationException) {
    currentCoroutineContext().ensureActive()
    throw java.io.IOException("The node didn't answer in time", e)
}
