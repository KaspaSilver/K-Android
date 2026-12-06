package com.kachat.app.repository

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit 2026-12-05 L9 (iOS f5def5c8 `NotSealedError`): a group message that wasn't sealed says
 *  what stopped it, and the composer can tell it apart to take the text back. */
class GroupNotSealedExceptionTest {

    @Test
    fun `it says what stopped the seal`() {
        val cause = IllegalStateException("Missing group secrets - try rejoining this group.")
        val e = GroupNotSealedException(cause)
        assertEquals("Missing group secrets - try rejoining this group.", e.message)
        assertSame(cause, e.cause)
    }

    @Test
    fun `it is an IllegalStateException, so the send paths show its text`() {
        assertTrue(GroupNotSealedException(IllegalArgumentException("x")) is IllegalStateException)
    }
}
