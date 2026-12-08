package com.kachat.app.ui.screens.portfolio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The range shown is asked for again when its picker comes on screen (iOS 7612c310, audit 2026-12-08-6 L38). */
class PortfolioRangeRetry7612Test {

    @Test
    fun `a range whose chart never loaded is fetched again`() {
        assertTrue(PortfolioRangeCycle.refetchesShownRange(cached = false, fetching = false))
    }

    @Test
    fun `a loaded range or one still fetching is left alone`() {
        assertFalse(PortfolioRangeCycle.refetchesShownRange(cached = true, fetching = false))
        assertFalse(PortfolioRangeCycle.refetchesShownRange(cached = false, fetching = true))
        assertFalse(PortfolioRangeCycle.refetchesShownRange(cached = true, fetching = true))
    }
}
