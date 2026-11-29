package com.kachat.app.ui

import com.kachat.app.services.PushRegistrationManager
import com.kachat.app.ui.screens.HubSectionsDraft
import com.kachat.app.ui.screens.KaPostsDeepLink
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings > Customization > Kaspa Hub (iOS 09c9e601, owner 2026-11-28): sections switched on or
 * off and reordered, applied on Save; none on takes Kaspa Hub off the dock; Posts off turns the
 * feature off (audit 2026-11-28 M2, M3).
 */
class KaspaHubSectionsTest {

    @After
    fun restore() {
        KaPostsFeature.noteHidden(emptySet())
    }

    @Test
    fun `the hidden sections are saved as sorted keys and read back, unknown keys dropped`() {
        val hidden = setOf(AppTab.KAPOSTS, AppTab.EXPLORER, AppTab.APPS)
        val raw = DockLayout.hiddenRaw(hidden)
        assertEquals("apps,explorer,kaposts", raw)
        assertEquals(hidden, DockLayout.hiddenSet(raw))
        assertEquals(setOf(AppTab.GAMES), DockLayout.hiddenSet("games,leaderboard, ,kachatStats"))
        assertEquals(emptySet<AppTab>(), DockLayout.hiddenSet(""))
    }

    @Test
    fun `the menu lists only the sections switched on`() {
        val hub = listOf(AppTab.PORTFOLIO, AppTab.KAPOSTS, AppTab.GAMES)
        assertEquals(listOf(AppTab.PORTFOLIO, AppTab.GAMES), DockLayout.visible(hub, setOf(AppTab.KAPOSTS)))
    }

    @Test
    fun `with every section off Kaspa Hub leaves the dock, with one on it stays`() {
        val (_, hub) = DockLayout.arrangement(emptyList())
        val allOff = hub.toSet()
        assertEquals(listOf(AppTab.WALLET, AppTab.CHATS, AppTab.PROFILE, AppTab.SETTINGS), DockLayout.dockFor(AppTab.DEFAULT_DOCK, hub, allOff))
        val oneOn = allOff - AppTab.GAMES
        assertEquals(AppTab.DEFAULT_DOCK, DockLayout.dockFor(AppTab.DEFAULT_DOCK, hub, oneOn))
        assertEquals(AppTab.DEFAULT_DOCK, DockLayout.dockFor(AppTab.DEFAULT_DOCK, hub, emptySet()))
    }

    @Test
    fun `the menu is alphabetical until reordered, then the saved order with new sections after`() {
        val alphabetical = listOf(AppTab.EXPLORER, AppTab.GAMES, AppTab.KAPOSTS, AppTab.PORTFOLIO)
        assertEquals(alphabetical, DockLayout.ordered(alphabetical, null))
        // a section added in an update (Portfolio here) lands after the saved ones, alphabetically
        val saved = listOf(AppTab.KAPOSTS, AppTab.EXPLORER, AppTab.CHATS, AppTab.GAMES)
        assertEquals(
            listOf(AppTab.KAPOSTS, AppTab.EXPLORER, AppTab.GAMES, AppTab.PORTFOLIO),
            DockLayout.ordered(alphabetical, saved),
        )
    }

    @Test
    fun `the settings page's drafts switch and move sections`() {
        val hidden = setOf(AppTab.GAMES)
        assertEquals(setOf(AppTab.GAMES, AppTab.KAPOSTS), HubSectionsDraft.toggled(hidden, AppTab.KAPOSTS, on = false))
        assertEquals(emptySet<AppTab>(), HubSectionsDraft.toggled(hidden, AppTab.GAMES, on = true))
        val order = listOf(AppTab.EXPLORER, AppTab.GAMES, AppTab.KAPOSTS)
        assertEquals(listOf(AppTab.GAMES, AppTab.EXPLORER, AppTab.KAPOSTS), HubSectionsDraft.moved(order, 0, 1))
        assertEquals(listOf(AppTab.KAPOSTS, AppTab.EXPLORER, AppTab.GAMES), HubSectionsDraft.moved(order, 2, 0))
        assertEquals(order, HubSectionsDraft.moved(order, 0, 3))
    }

    @Test
    fun `Posts off sends every KaPost kind false and keeps Play sound`() {
        val kinds = listOf(true, true, false, true, true, true, true)
        assertEquals(kinds, PushRegistrationManager.kaPostsKindsGated(kinds, postsOn = true))
        assertEquals(
            listOf(false, false, false, false, false, false, true),
            PushRegistrationManager.kaPostsKindsGated(kinds, postsOn = false),
        )
        assertEquals(
            listOf(false, false, false, false, false, false, false),
            PushRegistrationManager.kaPostsKindsGated(kinds.dropLast(1) + false, postsOn = false),
        )
    }

    @Test
    fun `Posts off turns the feature off and drops every Posts target left waiting`() {
        KaPostsDeepLink.pendingPostTxId.value = "a".repeat(64)
        KaPostsDeepLink.pendingProfileAddress.value = "kaspa:qtest"
        KaPostsDeepLink.pendingComposeText.value = "hello"
        KaPostsDeepLink.pendingOpenScheduled.value = true
        KaPostsFeature.noteHidden(setOf(AppTab.GAMES))
        assertTrue(KaPostsFeature.isEnabled)
        assertEquals("kaspa:qtest", KaPostsDeepLink.pendingProfileAddress.value)
        KaPostsFeature.noteHidden(setOf(AppTab.GAMES, AppTab.KAPOSTS))
        assertFalse(KaPostsFeature.isEnabled)
        assertFalse(KaPostsFeature.enabled.value)
        assertNull(KaPostsDeepLink.pendingPostTxId.value)
        assertNull(KaPostsDeepLink.pendingProfileAddress.value)
        assertNull(KaPostsDeepLink.pendingComposeText.value)
        assertFalse(KaPostsDeepLink.pendingOpenScheduled.value)
        KaPostsFeature.noteHidden(emptySet())
        assertTrue(KaPostsFeature.isEnabled)
    }
}
