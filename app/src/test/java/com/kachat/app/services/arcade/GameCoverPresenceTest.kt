package com.kachat.app.services.arcade

import com.kachat.app.services.explorer.ExplorerDeepLink
import com.kachat.app.services.explorer.ExplorerRoute
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Explorer links wait while a game is on screen (iOS 5d9bb760, audit 2026-12-01 L17). */
class GameCoverPresenceTest {
    private val later = ArrayList<() -> Unit>()
    private val original = GameCoverPresence.runLater

    @Before
    fun setUp() {
        GameCoverPresence.runLater = { _, action -> later += action }
    }

    @After
    fun tearDown() {
        for (id in listOf("arcade", "chess-1v1", "chess-waiting", "chess-arena-t|g1", "chess-arena-t|g2")) GameCoverPresence.set(id, up = false)
        later.toList().forEach { it() }
        GameCoverPresence.runLater = original
        ExplorerDeepLink.take()
    }

    private fun flush() {
        val run = later.toList()
        later.clear()
        run.forEach { it() }
    }

    @Test
    fun anActionRunsAtOnceWithNoGameUp() {
        var ran = 0
        GameCoverPresence.afterGames { ran += 1 }
        assertEquals(1, ran)
        assertFalse(GameCoverPresence.isUp)
    }

    @Test
    fun anActionWaitsForEveryGameToClose() {
        var ran = 0
        GameCoverPresence.set("chess-waiting", up = true)
        GameCoverPresence.afterGames { ran += 1 }
        GameCoverPresence.set("chess-1v1", up = true)
        GameCoverPresence.set("chess-waiting", up = false)
        assertTrue(GameCoverPresence.isUp)
        assertEquals(0, ran)
        GameCoverPresence.set("chess-1v1", up = false)
        // after the screen's own closing
        assertEquals(0, ran)
        flush()
        assertEquals(1, ran)
    }

    @Test
    fun aGameOpenedDuringTheDelayHoldsItAgain() {
        var ran = 0
        GameCoverPresence.set("arcade", up = true)
        GameCoverPresence.afterGames { ran += 1 }
        GameCoverPresence.set("arcade", up = false)
        GameCoverPresence.set("arcade", up = true)
        flush()
        assertEquals(0, ran)
        GameCoverPresence.set("arcade", up = false)
        flush()
        assertEquals(1, ran)
    }

    @Test
    fun anExplorerLinkWaitsForTheGameAndOpensTheLatestPage() {
        val a = ExplorerRoute.Transaction("a".repeat(64))
        val b = ExplorerRoute.Transaction("b".repeat(64))
        GameCoverPresence.set("arcade", up = true)
        ExplorerDeepLink.open(a, fromOutside = true)
        ExplorerDeepLink.open(b, fromOutside = true)
        // the page waits; a later link only replaces it
        assertEquals(b, ExplorerDeepLink.pending.value)
        GameCoverPresence.set("arcade", up = false)
        flush()
        assertEquals(b, ExplorerDeepLink.pending.value)
        assertTrue(later.isEmpty())
    }

    // iOS 46bde0ad `set(_:up:holding:)`, audit 2026-12-01-2 L27
    @Test
    fun aHeldReleaseGoesDownOnlyAfterItsDelay() {
        var ran = 0
        GameCoverPresence.set("chess-waiting", up = true)
        GameCoverPresence.afterGames { ran += 1 }
        GameCoverPresence.set("chess-waiting", up = false, holdingMs = 2_000L)
        assertTrue(GameCoverPresence.isUp)
        flush() // the hold ends
        assertFalse(GameCoverPresence.isUp)
        assertEquals(0, ran)
        flush() // after the screen's own closing
        assertEquals(1, ran)
    }

    @Test
    fun settingTheIdAgainCancelsAHeldRelease() {
        GameCoverPresence.set("chess-waiting", up = true)
        GameCoverPresence.set("chess-waiting", up = false, holdingMs = 2_000L)
        GameCoverPresence.set("chess-waiting", up = true)
        flush()
        assertTrue(GameCoverPresence.isUp)
    }

    @Test
    fun aHeldReleaseOfAnIdNotUpIsImmediate() {
        GameCoverPresence.set("chess-waiting", up = false, holdingMs = 2_000L)
        assertFalse(GameCoverPresence.isUp)
        assertTrue(later.isEmpty())
    }

    // audit 2026-12-01-3 P3: a board whose game changes under it releases the old id by name
    @Test
    fun aHoldWhoseIdChangesReleasesTheOldOne() {
        val hold = GameCoverPresence.Hold()
        hold.update("chess-arena-t|g1", up = true)
        hold.update("chess-arena-t|g2", up = true)
        assertTrue(GameCoverPresence.isUp)
        hold.release()
        assertTrue(GameCoverPresence.isUp) // held a beat
        flush()
        assertFalse(GameCoverPresence.isUp)
    }
}
