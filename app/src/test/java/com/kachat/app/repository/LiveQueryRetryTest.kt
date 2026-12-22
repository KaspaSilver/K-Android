package com.kachat.app.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * The chess board stood still - neither your move nor theirs showed - until it was opened again:
 * a live chat query that kept hitting CursorWindow errors gave up after three tries and ended. It
 * now re-reads on the next change to the messages, for as long as it is collected.
 */
class LiveQueryRetryTest {

    private fun cursorWindowError() = IllegalStateException("Couldn't read row 412, col 5 from CursorWindow.")

    /** A Room-like live query: reads [rows] on each collection, failing the first [failures] reads. */
    private fun liveQuery(rows: () -> List<String>, failures: Int, reads: AtomicInteger, changes: Flow<Unit>): Flow<List<String>> = flow {
        val read = reads.incrementAndGet()
        if (read <= failures) throw cursorWindowError()
        emit(rows())
        changes.collect {
            emit(rows())
        }
    }

    @Test
    fun `a read that keeps failing waits for the next change and shows it, never ending`() = runBlocking {
        val rows = mutableListOf("invite", "e2e4")
        val reads = AtomicInteger(0)
        val tableChanges = Channel<Unit>(Channel.UNLIMITED)
        val retryWaits = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
        val waits = AtomicInteger(0)
        val query = liveQuery({ rows.toList() }, failures = 5, reads = reads, changes = tableChanges.receiveAsFlow())
            .survivingCursorWindowErrors(changed = { retryWaits }) { _, waitsForChange, _ -> if (waitsForChange) waits.incrementAndGet() }

        val shown = async { query.take(2).toList() }
        // three quick tries, then it waits for the messages to change: the opponent's move lands
        withTimeout(5_000) { while (waits.get() < 1) yield() }
        rows += "e7e5"
        retryWaits.emit(Unit)
        // the fifth read fails too: it waits again, and my own move lands
        withTimeout(5_000) { while (waits.get() < 2) yield() }
        rows += "g1f3"
        retryWaits.emit(Unit)
        // the sixth read works, and the next change after it is shown as well
        withTimeout(5_000) { while (reads.get() < 6) yield() }
        rows += "b8c6"
        tableChanges.send(Unit)

        val result = withTimeout(5_000) { shown.await() }
        assertEquals(listOf("invite", "e2e4", "e7e5", "g1f3"), result[0])
        assertEquals(listOf("invite", "e2e4", "e7e5", "g1f3", "b8c6"), result[1])
        assertEquals(2, waits.get())
    }

    @Test
    fun `a read that fails once is read again at once`() = runBlocking {
        val reads = AtomicInteger(0)
        val result = withTimeout(5_000) {
            liveQuery({ listOf("invite") }, failures = 1, reads = reads, changes = flow { })
                .survivingCursorWindowErrors(changed = { flow { } })
                .take(1).toList()
        }
        assertEquals(listOf(listOf("invite")), result)
        assertEquals(2, reads.get())
    }

    @Test
    fun `any other error is not swallowed`() = runBlocking {
        val failure = runCatching {
            flow<List<String>> { throw IllegalArgumentException("not a cursor") }
                .survivingCursorWindowErrors(changed = { flow { } })
                .toList()
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
