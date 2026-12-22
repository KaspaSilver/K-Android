package com.kachat.app.repository

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen

/** Android's "Couldn't read row N, col M from CursorWindow", which a live chat query can hit. */
internal fun Throwable.isCursorWindowError(): Boolean =
    this is IllegalStateException && message?.contains("CursorWindow") == true

/**
 * A live chat query that hits a CursorWindow error runs again (the rows a send was rewriting
 * meanwhile have settled), [quickTries] times at once, and then on the next change to the
 * messages ([changed]), keeping what was shown meanwhile rather than closing the app: the
 * exception came out of the open thread's collector and crashed K beta 5 while sending. It never
 * gives up: once it did, the flow ended, and the chess board stood still - neither your move nor
 * theirs showed - until it was opened again. [log] hears of each failure: its try, and whether it
 * now waits for a change.
 */
internal fun <T> Flow<T>.survivingCursorWindowErrors(
    changed: () -> Flow<Unit>,
    quickTries: Int = 3,
    log: (attempt: Long, waitsForChange: Boolean, cause: Throwable) -> Unit = { _, _, _ -> },
): Flow<T> =
    retryWhen { cause, attempt ->
        if (!cause.isCursorWindowError()) return@retryWhen false
        if (attempt < quickTries) {
            log(attempt, false, cause)
            delay(150L * (attempt + 1))
        } else {
            log(attempt, true, cause)
            changed().first()
        }
        true
    }
