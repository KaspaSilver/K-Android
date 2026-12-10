package com.kachat.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 63daa3ed: the starter tips' rules (`StarterTips`, `StarterTipsPresenter`). */
class StarterTipsRulesTest {
    private val hour = 60L * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test
    fun dueOncePerTwentyHours() {
        // never shown
        assertTrue(StarterTipsRules.isDue(neverAgain = false, lastShownMs = 0L, nowMs = now))
        // shown 19 h ago: not yet; just over 20 h: again
        assertFalse(StarterTipsRules.isDue(false, now - 19 * hour, now))
        assertFalse(StarterTipsRules.isDue(false, now - 20 * hour, now))
        assertTrue(StarterTipsRules.isDue(false, now - 20 * hour - 1, now))
    }

    @Test
    fun dontShowAgainWins() {
        assertFalse(StarterTipsRules.isDue(neverAgain = true, lastShownMs = 0L, nowMs = now))
        // the debug switch shows it anyway
        assertTrue(StarterTipsRules.isDue(neverAgain = true, lastShownMs = now, nowMs = now, alwaysShow = true))
    }

    @Test
    fun keysArePerAccountAndTip() {
        assertEquals("kachat_tip_never_username_kaspa:abc", StarterTipsRules.neverKey(StarterTip.USERNAME, "kaspa:ABC"))
        assertEquals("kachat_tip_shown_public_chats_kaspa:abc", StarterTipsRules.shownKey(StarterTip.PUBLIC_CHATS, "kaspa:abc"))
        assertTrue(StarterTipsRules.neverKey(StarterTip.USERNAME, "kaspa:a") != StarterTipsRules.neverKey(StarterTip.USERNAME, "kaspa:b"))
    }

    @Test
    fun neverInTheGuidesLaunchOrWhileHeld() {
        assertTrue(StarterTipsRules.mayStart(isHeld = false, heldThisLaunch = false, running = false))
        assertFalse(StarterTipsRules.mayStart(isHeld = true, heldThisLaunch = false, running = false))
        assertFalse(StarterTipsRules.mayStart(isHeld = false, heldThisLaunch = true, running = false))
        // one look at a time
        assertFalse(StarterTipsRules.mayStart(isHeld = false, heldThisLaunch = false, running = true))
    }

    @Test
    fun usernameOnlyOnceAReadForThisAccountSaysSo() {
        // nothing read yet, or the last account's read: unknown
        assertNull(StarterTipsRules.lacksUsername(null, "kaspa:me", ownsAny = false))
        assertNull(StarterTipsRules.lacksUsername("kaspa:other", "kaspa:me", ownsAny = false))
        assertEquals(true, StarterTipsRules.lacksUsername("kaspa:me", "kaspa:ME", ownsAny = false))
        assertEquals(false, StarterTipsRules.lacksUsername("kaspa:me", "kaspa:me", ownsAny = true))
    }

    @Test
    fun machineryRoomsDontCountAsJoined() {
        val reserved = setOf("chess-arena", "kachat-bots")
        assertTrue(StarterTipsRules.lacksPublicChat(emptyList()) { it in reserved })
        assertTrue(StarterTipsRules.lacksPublicChat(listOf("chess-arena", "kachat-bots")) { it in reserved })
        assertFalse(StarterTipsRules.lacksPublicChat(listOf("chess-arena", "general")) { it in reserved })
    }

    @Test
    fun usernameFirstThenPublicChats() {
        assertEquals(StarterTip.USERNAME, StarterTipsRules.pick(usernameDue = true, lacksUsername = true, roomsDue = true, lacksRoom = true))
        assertEquals(StarterTip.PUBLIC_CHATS, StarterTipsRules.pick(usernameDue = true, lacksUsername = false, roomsDue = true, lacksRoom = true))
        assertEquals(StarterTip.PUBLIC_CHATS, StarterTipsRules.pick(usernameDue = false, lacksUsername = false, roomsDue = true, lacksRoom = true))
        assertNull(StarterTipsRules.pick(usernameDue = false, lacksUsername = false, roomsDue = false, lacksRoom = true))
        assertNull(StarterTipsRules.pick(usernameDue = true, lacksUsername = false, roomsDue = true, lacksRoom = false))
    }
}
