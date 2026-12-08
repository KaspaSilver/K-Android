package com.kachat.app.services.invites

import org.junit.Assert.assertEquals
import org.junit.Test

/** iOS 7d3fc478, audit 2026-12-08-3 L24: the invite links tried are kept as the newest 50, in the order tried. */
class InviteTriedOrder7d3fTest {
    @Test
    fun newLinkGoesLast() {
        assertEquals(listOf("a", "b", "c"), InviteManager.newestTried(listOf("a", "b"), "c"))
    }

    @Test
    fun linkTriedAgainMovesToTheEnd() {
        assertEquals(listOf("b", "c", "a"), InviteManager.newestTried(listOf("a", "b", "c"), "a"))
    }

    @Test
    fun onlyTheNewestFiftyAreKept() {
        val saved = (1..50).map { "link$it" }
        val kept = InviteManager.newestTried(saved, "new")
        assertEquals(50, kept.size)
        assertEquals("link2", kept.first())
        assertEquals("new", kept.last())
    }

    @Test
    fun anOldLinkTriedAgainIsNeverDroppedAsOld() {
        val saved = (1..50).map { "link$it" }
        val kept = InviteManager.newestTried(saved, "link1")
        assertEquals(50, kept.size)
        assertEquals("link1", kept.last())
        assertEquals("link2", kept.first())
    }
}
