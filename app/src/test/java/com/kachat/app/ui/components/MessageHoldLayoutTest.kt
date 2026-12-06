package com.kachat.app.ui.components

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a held message and its menu go (iOS 345a03c3 `MessageHoldOverlay`). */
class MessageHoldLayoutTest {
    private fun place(bubble: Rect, bottom: Float = 900f, panelHeight: Float = 300f) = MessageHoldLayout.place(
        bubble = bubble, areaWidth = 400f, top = 50f, bottom = bottom,
        panelWidth = 236f, panelHeight = panelHeight, gap = 10f, edge = 16f, smallest = 40f,
    )

    @Test
    fun `with room it only grows a little, its menu under it`() {
        val place = place(Rect(56f, 200f, 256f, 260f))
        assertEquals(1.04f, place.scale, 0.001f)
        assertEquals(56f, place.left, 0.01f)
        assertEquals(230f - 31.2f, place.top, 0.01f)
        assertEquals(place.top + 62.4f + 10f, place.panelTop, 0.01f)
        assertEquals(56f, place.panelLeft, 0.01f)
        assertFalse(place.fromRight)
    }

    @Test
    fun `your own grows from the right`() {
        val place = place(Rect(144f, 200f, 344f, 260f))
        assertTrue(place.fromRight)
        assertEquals(344f - 208f, place.left, 0.01f)
        assertEquals(344f - 236f, place.panelLeft, 0.01f)
    }

    @Test
    fun `near the bottom, or over the keyboard, it moves up for its menu`() {
        for (bottom in listOf(900f, 600f)) {
            val place = place(Rect(56f, 540f, 256f, 600f), bottom = bottom)
            assertTrue(place.panelTop + 300f <= bottom + 0.01f)
        }
        assertEquals(600f - 300f - 10f - 62.4f, place(Rect(56f, 540f, 256f, 600f), bottom = 600f).top, 0.01f)
    }

    @Test
    fun `too tall for both, it shrinks`() {
        val place = place(Rect(56f, 50f, 256f, 850f))
        assertEquals((900f - 50f - 10f - 300f) / 800f, place.scale, 0.001f)
        assertEquals(50f, place.top, 0.01f)
        assertEquals(600f, place.panelTop, 0.01f)
    }

    @Test
    fun `its menu stays on screen`() {
        assertEquals(16f, place(Rect(2f, 200f, 80f, 260f)).panelLeft, 0.01f)
        assertEquals(400f - 236f - 16f, place(Rect(330f, 200f, 398f, 260f)).panelLeft, 0.01f)
    }
}
