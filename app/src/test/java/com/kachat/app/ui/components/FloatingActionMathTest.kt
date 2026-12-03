package com.kachat.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The choice under a sliding finger (iOS db9dc228 `FloatingActionMenu.item(at:)`). */
class FloatingActionMathTest {
    private val rows = mapOf(0 to 6f..54f, 1 to 56f..104f, 2 to 106f..154f)
    private val panel = Rect(100f, 500f, 320f, 660f)

    private fun at(x: Float, y: Float) = SlidePanelMath.rowAt(Offset(x, y), panel, rows, slack = 24f)

    @Test
    fun `the row under the finger`() {
        assertEquals(0, at(200f, 530f))
        assertEquals(1, at(200f, 580f))
        assertEquals(2, at(200f, 630f))
    }

    @Test
    fun `above or below the panel nothing is picked`() {
        assertNull(at(200f, 480f))
        assertNull(at(200f, 700f))
    }

    @Test
    fun `a little wide of the panel still counts, further doesn't`() {
        assertEquals(1, at(80f, 580f))
        assertEquals(1, at(340f, 580f))
        assertNull(at(70f, 580f))
        assertNull(at(350f, 580f))
    }

    @Test
    fun `a scrolled panel counts from what shows`() {
        assertEquals(1, SlidePanelMath.rowAt(Offset(200f, 530f), panel, rows, 24f, scrolled = 50f))
    }

    @Test
    fun `a panel not measured yet has no rows`() = assertNull(SlidePanelMath.rowAt(Offset(1f, 1f), Rect.Zero, rows, 24f))
}
