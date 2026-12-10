package com.kachat.app.ui.screens

import com.kachat.app.ui.AppTab
import com.kachat.app.ui.HubRouter
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Kaspa Hub is its own page again (iOS 63daa3ed `KaspaHubHomePage`, `hubTapped`, owner 2026-12-10). */
class KaspaHubPageTest {
    private var clock = 5_000_000L

    @Before
    fun setUp() {
        HubRouter.now = { clock }
        HubRouter.close()
        HubRouter.noteEntered()
    }

    @After
    fun tearDown() {
        HubRouter.close()
        HubRouter.noteEntered()
        HubRouter.now = { android.os.SystemClock.elapsedRealtime() }
    }

    private fun tap(
        visible: Int = 4,
        onlyOpen: Boolean = false,
        menuUp: Boolean = false,
        onHub: Boolean,
        sectionOpen: Boolean = HubRouter.openSection.value != null,
        canClose: Boolean = true,
    ) = HubTap.action(visible, onlyOpen, menuUp, onHub, sectionOpen, canClose)

    @Test
    fun `from another tab, Kaspa Hub goes to the section you were in within a minute, else its page`() {
        HubRouter.open(AppTab.GAMES)
        HubRouter.noteLeft()
        clock += 30_000
        assertEquals(HubTap.Action.GO_TO_HUB, tap(onHub = false))
        HubRouter.forgetIfStale()
        assertEquals(AppTab.GAMES, HubRouter.openSection.value)

        // back on the Hub, then away over a minute: the page
        HubRouter.noteEntered()
        HubRouter.noteLeft()
        clock += HubRouter.REMEMBER_FOR_MS + 1
        assertEquals(HubTap.Action.GO_TO_HUB, tap(onHub = false))
        HubRouter.forgetIfStale()
        assertNull(HubRouter.openSection.value)
    }

    @Test
    fun `on Kaspa Hub in a section, a tap goes back to the page, unless a send holds it`() {
        HubRouter.open(AppTab.EXPLORER)
        assertEquals(HubTap.Action.BACK_TO_PAGE, tap(onHub = true))
        assertEquals(HubTap.Action.STAY, tap(onHub = true, canClose = false))
        HubRouter.close()
        // already on the page: nothing changes, no menu
        assertEquals(HubTap.Action.STAY, tap(onHub = true))
    }

    @Test
    fun `the held menu closes, one section opens at once, none is nothing`() {
        assertEquals(HubTap.Action.CLOSE_MENU, tap(menuUp = true, onHub = true))
        assertEquals(HubTap.Action.CLOSE_MENU, tap(menuUp = true, onHub = false))
        assertEquals(HubTap.Action.OPEN_ONLY, tap(visible = 1, onHub = false))
        assertEquals(HubTap.Action.STAY, tap(visible = 1, onlyOpen = true, onHub = true))
        assertEquals(HubTap.Action.NOTHING, tap(visible = 0, onHub = false))
    }

    @Test
    fun `Usernames and Websites say what they hold, without the kachat suffix`() {
        assertEquals(com.kachat.app.R.string.hub63_blurb_usernames, HubCardLinks.blurbRes(AppTab.KACHAT_NAMES))
        assertEquals(com.kachat.app.R.string.hub63_blurb_websites, HubCardLinks.blurbRes(AppTab.APPS))
    }

    @Test
    fun `Covenants' square adds what gifts and any waiting period hold, never past a Long`() {
        assertEquals(0L, CovenantsHeld.sompi(0L, 0L))
        assertEquals(350_000_000L, CovenantsHeld.sompi(100_000_000L, 250_000_000L))
        assertEquals(Long.MAX_VALUE, CovenantsHeld.sompi(Long.MAX_VALUE, 1L))
        assertEquals(5L, CovenantsHeld.sompi(-3L, 5L))
    }
}
