package com.kachat.app.ui

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** iOS 7612c310 `TabSheets.whenFree` (audit 2026-12-08-6 M7, M9, M10, M11, L32): a route that finds a send under way waits
 *  for it; any later route or tab switch cancels the wait. */
class TabSheetsTest {

    @Before
    fun setUp() = TabSheets.resetForTest()

    @After
    fun tearDown() = TabSheets.resetForTest()

    @Test
    fun `nothing sending runs the route at once`() = runBlocking {
        var ran = 0
        TabSheets.route("openChat", this) { ran++ }
        assertEquals(1, ran)
    }

    @Test
    fun `a send under way holds the route until it is over`() = runBlocking {
        TabSheets.hold()
        assertFalse(TabSheets.canClose)
        var ran = 0
        TabSheets.route("openChat", this) { ran++ }
        delay(TabSheets.SETTLE_MS + 200)
        assertEquals(0, ran)
        TabSheets.release()
        assertTrue(TabSheets.canClose)
        delay(TabSheets.SETTLE_MS + 300)
        assertEquals(1, ran)
    }

    @Test
    fun `a later route cancels the wait and is the one that runs`() = runBlocking {
        TabSheets.hold()
        val ran = mutableListOf<String>()
        TabSheets.route("openChat", this) { ran += "chat" }
        TabSheets.route("bellRoute", this) { ran += "bell" }
        TabSheets.release()
        delay(TabSheets.SETTLE_MS + 300)
        assertEquals(listOf("bell"), ran)
    }

    @Test
    fun `a tab switch while waiting drops the route`() = runBlocking {
        TabSheets.hold()
        var ran = 0
        TabSheets.route("hubSection", this) { ran++ }
        TabSheets.noteRoute()
        TabSheets.release()
        delay(TabSheets.SETTLE_MS + 300)
        assertEquals(0, ran)
    }

    @Test
    fun `holds count every send and never go below none`() {
        TabSheets.hold()
        TabSheets.hold()
        TabSheets.release()
        assertFalse(TabSheets.canClose)
        TabSheets.release()
        TabSheets.release()
        assertTrue(TabSheets.canClose)
        TabSheets.hold()
        assertFalse(TabSheets.canClose)
    }

    @Test
    fun `a wait runs only when no route came since it started`() {
        assertTrue(TabSheets.runsAfterWait(4, 4))
        assertFalse(TabSheets.runsAfterWait(4, 5))
    }

    @Test
    fun `awaitFree gives up after its limit`() = runBlocking {
        TabSheets.hold()
        assertFalse(TabSheets.awaitFree(limitMs = 100))
        TabSheets.release()
        assertTrue(TabSheets.awaitFree(limitMs = 2_000))
    }
}
