package com.kachat.app.ui.screens.portfolio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Portfolio's range is a cycle button, kept by position (iOS 7d3fc478, audit 2026-12-08-4 L29, 2026-12-08-5 L32). */
class PortfolioRangeCycleTest {
    // 1D, 1W, 1M, 3M, YTD (7 on the 7th of January), 1Y, All
    private val days = listOf(1, 7, 30, 90, 7, 365, 0)

    @Test
    fun ytdEqualToAWeekStaysWherePicked() {
        assertEquals(1, PortfolioRangeCycle.shownIndex(picked = 1, days = days, selectedDays = 7))
        assertEquals(4, PortfolioRangeCycle.shownIndex(picked = 4, days = days, selectedDays = 7))
    }

    @Test
    fun noPickShowsTheLastMatchingRange() {
        assertEquals(4, PortfolioRangeCycle.shownIndex(picked = null, days = days, selectedDays = 7))
        assertEquals(2, PortfolioRangeCycle.shownIndex(picked = null, days = days, selectedDays = 30))
    }

    @Test
    fun aPickNoLongerShownNeverShowsOverAnotherRange() {
        // picked All, then the range changed elsewhere to 1M: 1M shows, never All
        assertEquals(2, PortfolioRangeCycle.shownIndex(picked = 6, days = days, selectedDays = 30))
    }

    @Test
    fun unknownDaysFallBackToTheLast() {
        assertEquals(6, PortfolioRangeCycle.shownIndex(picked = null, days = days, selectedDays = 12))
        assertEquals(6, PortfolioRangeCycle.shownIndex(picked = 99, days = days, selectedDays = 12))
    }
}
