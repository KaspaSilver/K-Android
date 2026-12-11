package com.kachat.app.ui

import com.kachat.app.ui.screens.HubPages
import com.kachat.app.ui.screens.StarterTipsRules
import com.kachat.app.ui.screens.chess.KaPlayRoutes
import com.kachat.app.ui.theme.IosSymbols
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The shell closing the last gaps with iPhone (round 3): a page a Hub section pushed is kept with it while Kaspa Hub's page
 * shows (iOS 63daa3ed `hubTapped`, `KaspaHubView.keptAlive`), the starter tips' "nothing over the tabs" (iOS
 * `StarterTips.screenIsFree`) and `KACHAT_SHOW_TIPS`, and the Welcome Guide's own symbols.
 */
class ShellParity1c54cTest {
    private var clock = 9_000_000L

    @Before
    fun setUp() {
        HubRouter.now = { clock }
        HubRouter.reset()
        HubRouter.noteEntered()
    }

    @After
    fun tearDown() {
        HubRouter.reset()
        HubRouter.noteEntered()
        HubRouter.now = { android.os.SystemClock.elapsedRealtime() }
    }

    @Test
    fun `a kept section's pages are parked, any other section's go`() {
        assertEquals(HubPages.Leave.NONE, HubPages.leave(AppTab.GAMES, emptyList(), inHub = true))
        assertEquals(HubPages.Leave.PARK, HubPages.leave(AppTab.GAMES, listOf(11, 12), inHub = true))
        assertEquals(HubPages.Leave.PARK, HubPages.leave(AppTab.EXPLORER, listOf(11), inHub = true))
        // Kasshi and Kaspa Websites close when left, on iOS too
        assertEquals(HubPages.Leave.DROP, HubPages.leave(AppTab.KASSHI, listOf(11), inHub = true))
        assertEquals(HubPages.Leave.DROP, HubPages.leave(AppTab.APPS, listOf(11), inHub = true))
        // no section open (forgotten), or one no longer in Kaspa Hub
        assertEquals(HubPages.Leave.DROP, HubPages.leave(null, listOf(11), inHub = false))
        assertEquals(HubPages.Leave.DROP, HubPages.leave(AppTab.GAMES, listOf(11), inHub = false))
        // the lowest page met again higher up can't be kept under its destination
        assertEquals(HubPages.Leave.DROP, HubPages.leave(AppTab.GAMES, listOf(11, 12, 11), inHub = true))
    }

    @Test
    fun `parked pages are taken once, and go when the section is forgotten or dropped`() {
        HubRouter.parkPages(AppTab.GAMES, 42)
        assertTrue(HubRouter.hasParkedPages(AppTab.GAMES))
        assertTrue(HubRouter.isParked(42))
        assertEquals(42, HubRouter.takeParkedPages(AppTab.GAMES))
        assertNull(HubRouter.takeParkedPages(AppTab.GAMES))
        assertFalse(HubRouter.isParked(42))

        HubRouter.parkPages(AppTab.GAMES, 42)
        HubRouter.dropParkedPages(listOf(AppTab.GAMES))
        assertFalse(HubRouter.hasParkedPages(AppTab.GAMES))

        // a section left on Kaspa Hub over a minute ago is forgotten, the parked pages with it (iOS `forgetCount`)
        HubRouter.parkPages(AppTab.GAMES, 42)
        HubRouter.open(AppTab.EXPLORER)
        HubRouter.noteLeft()
        clock += HubRouter.REMEMBER_FOR_MS + 1
        assertTrue(HubRouter.forgetIfStale())
        assertFalse(HubRouter.hasParkedPages(AppTab.GAMES))

        // within the minute nothing is forgotten
        HubRouter.noteEntered()
        HubRouter.parkPages(AppTab.GAMES, 42)
        HubRouter.open(AppTab.EXPLORER)
        HubRouter.noteLeft()
        clock += 30_000
        assertFalse(HubRouter.forgetIfStale())
        assertTrue(HubRouter.hasParkedPages(AppTab.GAMES))

        // a sign-out keeps nothing
        HubRouter.reset()
        assertFalse(HubRouter.hasParkedPages(AppTab.GAMES))
    }

    @Test
    fun `Kaspa Hub's tab is in front with a section's page over it, not with another tab's`() {
        assertTrue(hubInFront(listOf(null, AppTab.CHATS.route, AppTab.HUB.route)))
        assertTrue(hubInFront(listOf(null, AppTab.CHATS.route, AppTab.HUB.route, KaPlayRoutes.HOME, KaPlayRoutes.BOT_GAME)))
        assertFalse(hubInFront(listOf(null, AppTab.CHATS.route)))
        assertFalse(hubInFront(listOf(null, AppTab.CHATS.route, AppTab.WALLET.route)))
        // Kaspa Hub as the start, another tab over it
        assertFalse(hubInFront(listOf(null, AppTab.HUB.route, AppTab.WALLET.route)))
    }

    @Test
    fun `a tip shows only with nothing over the tabs`() {
        assertTrue(StarterTipsRules.screenIsFree(windowFocused = true, panelUp = false, accountMenuUp = false, presentedRoute = false, presentedCover = false))
        assertFalse(StarterTipsRules.screenIsFree(windowFocused = false, panelUp = false, accountMenuUp = false, presentedRoute = false, presentedCover = false))
        assertFalse(StarterTipsRules.screenIsFree(windowFocused = true, panelUp = true, accountMenuUp = false, presentedRoute = false, presentedCover = false))
        assertFalse(StarterTipsRules.screenIsFree(windowFocused = true, panelUp = false, accountMenuUp = true, presentedRoute = false, presentedCover = false))
        assertFalse(StarterTipsRules.screenIsFree(windowFocused = true, panelUp = false, accountMenuUp = false, presentedRoute = true, presentedCover = false))
        assertFalse(StarterTipsRules.screenIsFree(windowFocused = true, panelUp = false, accountMenuUp = false, presentedRoute = false, presentedCover = true))
    }

    @Test
    fun `pages iOS presents are covers, pages it pushes are not`() {
        for (route in listOf("seed_phrase", "chat_info/{contactId}", "message_requests", "chess_game/{contactId}/{gameId}", KaPlayRoutes.PLAYER)) {
            assertTrue(route, route in iosPresentedRoutes)
        }
        for (route in listOf("chat/{contactId}?paymentMode={paymentMode}", KaPlayRoutes.BOT_GAME, AppTab.HUB.route, AppTab.WALLET.route, "manage_addresses")) {
            assertFalse(route, route in iosPresentedRoutes)
        }
    }

    @Test
    fun `KACHAT_SHOW_TIPS reads as iOS's 1`() {
        assertTrue(StarterTipsRules.showTipsSwitch("1"))
        assertTrue(StarterTipsRules.showTipsSwitch("true"))
        assertTrue(StarterTipsRules.showTipsSwitch(1))
        assertTrue(StarterTipsRules.showTipsSwitch(true))
        assertFalse(StarterTipsRules.showTipsSwitch("0"))
        assertFalse(StarterTipsRules.showTipsSwitch(null))
        assertFalse(StarterTipsRules.showTipsSwitch(false))
    }

    @Test
    fun `the Welcome Guide's symbols are drawn on the 24 grid`() {
        val symbols = listOf(
            IosSymbols.Globe, IosSymbols.Network, IosSymbols.DollarsignCircle, IosSymbols.PaperplaneFill,
            IosSymbols.ShieldLefthalfFilled, IosSymbols.PersonTextRectangleFill, IosSymbols.PersonTextRectangle,
            IosSymbols.BubbleLeftAndBubbleRightFill, IosSymbols.SquareAndArrowUp, IosSymbols.Link,
        )
        for (symbol in symbols) {
            assertEquals(symbol.name, 24f, symbol.viewportWidth)
            assertEquals(symbol.name, 24f, symbol.viewportHeight)
            assertTrue(symbol.name, symbol.root.size > 0)
        }
    }
}
