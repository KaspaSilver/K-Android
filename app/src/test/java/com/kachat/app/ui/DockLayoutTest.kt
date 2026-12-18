package com.kachat.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The fixed dock (iOS 518fdc8c: no Customize Dock). */
class DockLayoutTest {

    @Test
    fun `the dock is Kaspa Hub, Wallet, Chats, Posts, Profile`() {
        val (dock, _) = DockLayout.arrangement(emptyList())
        assertEquals(listOf(AppTab.HUB, AppTab.WALLET, AppTab.CHATS, AppTab.KAPOSTS, AppTab.PROFILE), dock)
        // a Hub order saved before can't put anything into the dock
        val (dockAgain, _) = DockLayout.arrangement(listOf(AppTab.GAMES, AppTab.PORTFOLIO))
        assertEquals(AppTab.DEFAULT_DOCK, dockAgain)
    }

    @Test
    fun `the Hub keeps a saved order and lists every other tab once`() {
        val (dock, hub) = DockLayout.arrangement(listOf(AppTab.GAMES, AppTab.WALLET, AppTab.PORTFOLIO, AppTab.KASSHI, AppTab.GAMES))
        // its own order first; a dock tab named in it (Customize Dock had moved it) is left out, and so
        // is a screen that moved inside a tab
        assertEquals(listOf(AppTab.GAMES, AppTab.KASSHI), hub.take(2))
        assertTrue(dock.none { it in hub })
        assertEquals(hub.size, hub.toSet().size)
        assertEquals(AppTab.entries.toSet(), (dock + hub).toSet() + AppTab.INSIDE_TABS.keys)
    }

    @Test
    fun `Portfolio, Cold Storage and Covenants live on Wallet, Contacts on Chats, Settings on Profile`() {
        val (dock, hub) = DockLayout.arrangement(emptyList())
        // Notifications too, Profile's bell (iOS 5.6; a tab of its own on a wallet-only account's dock)
        assertEquals(setOf(AppTab.PORTFOLIO, AppTab.COLD_STORAGE, AppTab.COVENANTS, AppTab.ADDRESS_BOOK, AppTab.SETTINGS, AppTab.NOTIFICATIONS), AppTab.INSIDE_TABS.keys)
        for ((tab, home) in AppTab.INSIDE_TABS) {
            assertTrue(tab !in dock && tab !in hub)
            assertEquals(home, tab.home)
            assertTrue(home in dock)
            // the bell is a sheet over Profile, opened by NotificationsRoute, not a pushed page
            assertTrue(tab == AppTab.NOTIFICATIONS || tab.insideRoute != null)
        }
        assertEquals(AppTab.HUB, AppTab.EXPLORER.home)
        assertEquals(null, AppTab.EXPLORER.insideRoute)
        // a dock tab is its own home, and its link's card says K above the name
        assertEquals(AppTab.KAPOSTS, AppTab.KAPOSTS.home)
        assertEquals(com.kachat.app.R.string.app_name, AppTab.KAPOSTS.homeNameRes)
        assertEquals(AppTab.WALLET.labelRes, AppTab.PORTFOLIO.homeNameRes)
        assertEquals(AppTab.HUB.labelRes, AppTab.EXPLORER.homeNameRes)
    }

    @Test
    fun `a tab added in an update lands at the end of the Hub`() {
        val (_, hub) = DockLayout.arrangement(listOf(AppTab.EXPLORER))
        assertEquals(AppTab.EXPLORER, hub.first())
        assertEquals(AppTab.entries.size - AppTab.DEFAULT_DOCK.size - AppTab.INSIDE_TABS.size, hub.size)
    }

    @Test
    fun `a Posts switched off before is back on`() {
        // Posts can't be turned off (iOS 345a03c3, owner 2026-12-03); the other sections keep theirs
        assertEquals(emptySet<AppTab>(), DockLayout.hiddenSet("kaposts"))
        val hidden = DockLayout.hiddenSet("games,kaposts")
        assertEquals(setOf(AppTab.GAMES), hidden)
        val (dock, hub) = DockLayout.arrangement(emptyList())
        assertEquals(AppTab.DEFAULT_DOCK, DockLayout.dockFor(dock, hub, hidden))
        assertTrue(KaPostsFeature.isEnabled)
        assertTrue(KaPostsFeature.enabled.value)
    }
}
