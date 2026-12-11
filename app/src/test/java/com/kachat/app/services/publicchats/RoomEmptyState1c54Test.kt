package com.kachat.app.services.publicchats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68 rooms: a failed first page is never an empty room; one Delete for Everyone at a time. */
class RoomEmptyState1c54Test {

    @Test
    fun `a room with no indexer is just empty`() {
        assertEquals(RoomEmptyState.EMPTY, RoomEmptyState.of(indexed = false, unreachable = false, answered = false, shownForMs = 60_000))
    }

    @Test
    fun `an indexed room waits for its first answer`() {
        assertEquals(RoomEmptyState.LOADING, RoomEmptyState.of(indexed = true, unreachable = false, answered = false, shownForMs = 1_000))
    }

    @Test
    fun `an indexer that isn't answering shows the error with Try Again`() {
        assertEquals(RoomEmptyState.FAILED, RoomEmptyState.of(indexed = true, unreachable = true, answered = true, shownForMs = 0))
        assertEquals(RoomEmptyState.FAILED, RoomEmptyState.of(indexed = true, unreachable = false, answered = false, shownForMs = 31_000))
    }

    @Test
    fun `an answered empty room says No messages yet`() {
        assertEquals(RoomEmptyState.EMPTY, RoomEmptyState.of(indexed = true, unreachable = false, answered = true, shownForMs = 60_000))
    }

    @Test
    fun `one delete per message at a time`() {
        val guard = RoomDeleteGuard()
        assertTrue(guard.begin("ABC"))
        assertFalse(guard.begin("abc"))
        guard.end("abc")
        assertTrue(guard.begin("abc"))
    }

    @Test
    fun `a delete whose outcome is unknown holds the message for ten minutes`() {
        val guard = RoomDeleteGuard()
        guard.noteUnknownOutcome("abc", "deltx", nowMs = 0)
        assertEquals("deltx", guard.heldBy("ABC", nowMs = 599_000))
        assertNull(guard.heldBy("abc", nowMs = 600_000))
    }
}
