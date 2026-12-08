package com.kachat.app.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478, audit 2026-12-08-3 L27: a room link asks to join only in the account it was tapped under. */
class RoomJoinOwner7d3fTest {
    private val a = "kaspa:qqaaaa"
    private val b = "kaspa:qqbbbb"

    @Test
    fun sameAccountAsks() {
        assertTrue(PublicChatLinkRouter.joinAskStillWanted(owner = a, current = a, loggedOut = false))
        assertTrue(PublicChatLinkRouter.joinAskStillWanted(owner = a, current = a.uppercase(), loggedOut = false))
    }

    @Test
    fun coldStartWithNoOwnerYetAsksOnceSignedIn() {
        assertTrue(PublicChatLinkRouter.joinAskStillWanted(owner = null, current = a, loggedOut = false))
    }

    @Test
    fun anotherAccountNeverAsks() {
        assertFalse(PublicChatLinkRouter.joinAskStillWanted(owner = a, current = b, loggedOut = false))
    }

    @Test
    fun nobodySignedInNeverAsks() {
        assertFalse(PublicChatLinkRouter.joinAskStillWanted(owner = a, current = null, loggedOut = false))
        assertFalse(PublicChatLinkRouter.joinAskStillWanted(owner = null, current = null, loggedOut = false))
        assertFalse(PublicChatLinkRouter.joinAskStillWanted(owner = a, current = a, loggedOut = true))
    }
}
