package com.kachat.app.ui.screens

import com.kachat.app.ui.AppTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Audit 2026-11-29 Smoothness U1 (one-pass fit text) and U3 (Hub reorder swap step). */
class Fix29SmoothnessTest {
    private val eps = 1e-4f

    // U1: KachatFitText's scale

    @Test
    fun fittingTextKeepsItsFullSize() {
        assertEquals(1f, FitTextScale.first(natural = 200f, maxWidth = 240, minScale = 0.75f), eps)
        assertEquals(1f, FitTextScale.first(natural = 240f, maxWidth = 240, minScale = 0.75f), eps)
        assertEquals(1f, FitTextScale.first(natural = 0f, maxWidth = 0, minScale = 0.75f), eps)
    }

    @Test
    fun overflowingTextGoesStraightToTheScaleThatFits() {
        // 212 wide in 180: one step to 180/212, not ~5 frames of 6% steps
        assertEquals(180f / 212f, FitTextScale.first(natural = 212f, maxWidth = 180, minScale = 0.75f), eps)
    }

    @Test
    fun scaleNeverGoesBelowTheFloor() {
        // French at 13sp, ~320 in 180: the floor (75%), then "…"
        assertEquals(0.75f, FitTextScale.first(natural = 320f, maxWidth = 180, minScale = 0.75f), eps)
        assertEquals(0.75f, FitTextScale.first(natural = 320f, maxWidth = 0, minScale = 0.75f), eps)
    }

    @Test
    fun furtherTriesStepDownAndStopAtTheFloor() {
        assertEquals(0.97f * 0.9f, FitTextScale.next(0.9f, 0.6f), eps)
        assertEquals(0.6f, FitTextScale.next(0.61f, 0.6f), eps)
        // the loop ends: from 1 it reaches any floor >= 0.5 within MAX_TRIES or is then set to it
        var s = 1f
        var tries = 0
        while (s > 0.5f && tries++ < FitTextScale.MAX_TRIES) s = FitTextScale.next(s, 0.5f)
        assertTrue(s >= 0.5f)
    }

    // U3: drag to reorder

    private val order = listOf(AppTab.PORTFOLIO, AppTab.COLD_STORAGE, AppTab.KACHAT_NAMES, AppTab.KAPOSTS, AppTab.GAMES)

    @Test
    fun underHalfANeighbourStaysPut() {
        val d = HubSectionsDraft.dragged(order, AppTab.PORTFOLIO, 40f, { 100 }, 1)
        assertEquals(order, d.order)
        assertEquals(40f, d.offset, eps)
        assertEquals(0, d.swaps)
    }

    @Test
    fun swapStepIsTheNeighboursOwnHeightPlusTheDivider() {
        // the row below is a tall, wrapped one (180): passing it takes 181 off, not the lifted row's 100
        val heights = mapOf(AppTab.PORTFOLIO to 100, AppTab.COLD_STORAGE to 180)
        val d = HubSectionsDraft.dragged(order, AppTab.PORTFOLIO, 95f, { heights[it] }, 1)
        assertEquals(listOf(AppTab.COLD_STORAGE, AppTab.PORTFOLIO, AppTab.KACHAT_NAMES, AppTab.KAPOSTS, AppTab.GAMES), d.order)
        assertEquals(95f - 181f, d.offset, eps)
        assertEquals(1, d.swaps)
    }

    @Test
    fun oneFastMovePassesEveryRowItCrosses() {
        // 260 down over rows of 100 + 1: past two whole rows and half of the third
        val d = HubSectionsDraft.dragged(order, AppTab.PORTFOLIO, 260f, { 100 }, 1)
        assertEquals(listOf(AppTab.COLD_STORAGE, AppTab.KACHAT_NAMES, AppTab.KAPOSTS, AppTab.PORTFOLIO, AppTab.GAMES), d.order)
        assertEquals(260f - 3 * 101f, d.offset, eps)
        assertEquals(3, d.swaps)
    }

    @Test
    fun upwardsToo_andStopsAtTheEnds() {
        val d = HubSectionsDraft.dragged(order, AppTab.KACHAT_NAMES, -1000f, { 100 }, 1)
        assertEquals(AppTab.KACHAT_NAMES, d.order.first())
        assertEquals(2, d.swaps)
        assertEquals(-1000f + 2 * 101f, d.offset, eps)
        val last = HubSectionsDraft.dragged(order, AppTab.GAMES, 500f, { 100 }, 1)
        assertEquals(order, last.order)
        assertEquals(0, last.swaps)
    }

    @Test
    fun anUnmeasuredNeighbourStopsTheSwap() {
        val d = HubSectionsDraft.dragged(order, AppTab.PORTFOLIO, 300f, { if (it == AppTab.COLD_STORAGE) 100 else null }, 1)
        assertEquals(1, d.swaps)
        assertEquals(AppTab.PORTFOLIO, d.order[1])
    }
}
