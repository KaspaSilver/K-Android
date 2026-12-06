package com.kachat.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the message + panel fits its choices over the composer (iOS 1de489f0). */
class PanelFitTest {
    @Test
    fun `a few choices keep their full rows`() {
        assertEquals(PanelFit.Fit(7f, scrolls = false), PanelFit.of(rows = 4, dividers = 0, content = 34f, room = 600f))
    }

    @Test
    fun `too many for the room close up, then scroll`() {
        val full = PanelFit.height(11, 0, 34f, 7f)
        val close = PanelFit.height(11, 0, 34f, 2f)
        assertTrue(close < full)
        assertEquals(7f, PanelFit.of(11, 0, 34f, full).rowPadding, 0f)
        val fitted = PanelFit.of(11, 0, 34f, full - 1f)
        assertEquals(2f, fitted.rowPadding, 0f)
        assertFalse(fitted.scrolls)
        assertTrue(PanelFit.of(11, 0, 34f, close - 1f).scrolls)
    }

    @Test
    fun `lines under the names take room too`() {
        val full = PanelFit.height(5, 1, 34f, 7f)
        assertEquals(7f, PanelFit.of(5, 1, 34f, full + 40f, hints = 40f).rowPadding, 0f)
        assertEquals(2f, PanelFit.of(5, 1, 34f, full, hints = 40f).rowPadding, 0f)
    }

    @Test
    fun `dividers take room too`() {
        assertTrue(PanelFit.height(4, 1, 34f, 7f) > PanelFit.height(4, 0, 34f, 7f))
    }
}
