package com.kachat.app.services.invites

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478 `noteBook`: a saved invite spent on another device makes K look through the book's history at once. */
class InviteBookLook7d3fTest {
    @Test
    fun firstReadOnThisPhoneLooks() {
        assertTrue(InviteManager.bookNeedsLook(before = null, now = setOf("a:0"), mine = emptySet()))
    }

    @Test
    fun unchangedBookDoesNotLook() {
        assertFalse(InviteManager.bookNeedsLook(before = setOf("a:0", "b:1"), now = setOf("a:0", "b:1"), mine = emptySet()))
    }

    @Test
    fun newCoinAloneDoesNotLook() {
        // a new invite saved: nothing spent
        assertFalse(InviteManager.bookNeedsLook(before = setOf("a:0"), now = setOf("a:0", "b:1"), mine = emptySet()))
    }

    @Test
    fun coinSpentHereDoesNotLook() {
        assertFalse(InviteManager.bookNeedsLook(before = setOf("a:0", "b:1"), now = setOf("b:1"), mine = setOf("a:0")))
    }

    @Test
    fun coinSpentElsewhereLooks() {
        assertTrue(InviteManager.bookNeedsLook(before = setOf("a:0", "b:1"), now = setOf("b:1"), mine = emptySet()))
    }
}
