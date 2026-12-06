package com.kachat.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A choice that asks one more thing in the same panel: Play Chess' time controls (iOS 345a03c3). */
class PanelMenuStepTest {
    private val picked = mutableListOf<String>()

    /** One panel at a time, app-wide (iOS b4ca4a7b): another test's menu left open isn't this one's. */
    @Before
    fun noPanelUp() = PanelPresence.reset()
    private fun item(title: String, next: List<FloatingActionItem>? = null, note: String = "") =
        FloatingActionItem(title, Icons.Default.Add, next = next, nextNote = note) { picked.add(title) }

    private fun opened(): PanelMenu = PanelMenu().apply {
        open(
            listOf(item("Photo"), item("Play Chess", next = listOf(item("Blitz"), item("Casual")), note = "Timed games")),
            selected = null, frame = Rect.Zero, placement = PanelMenu.Placement.ABOVE,
        )
    }

    @Test
    fun `its choices take the rows' place under its name`() {
        val menu = opened()
        assertTrue(menu.pick(menu.items[1], nowMs = 1_000))
        assertTrue(menu.isOpen)
        assertEquals(listOf("Play Chess", "Blitz", "Casual"), menu.items.map { it.title })
        assertTrue(menu.items[0].isBack)
        assertEquals("Timed games", menu.items[0].hint)
        assertTrue(menu.items[0].showsHint)
        assertTrue(picked.isEmpty())
    }

    @Test
    fun `its name goes back, and so does Back once`() {
        val menu = opened()
        menu.pick(menu.items[1], nowMs = 1_000)
        assertTrue(menu.pick(menu.items[0], nowMs = 2_000))
        assertEquals(listOf("Photo", "Play Chess"), menu.items.map { it.title })
        assertFalse(menu.back(nowMs = 3_000))
        assertTrue(menu.isOpen)
    }

    @Test
    fun `the second tap of a double tap picks nothing`() {
        val menu = opened()
        menu.pick(menu.items[1], nowMs = 1_000)
        assertFalse(menu.pick(menu.items[1], nowMs = 1_200))
        assertTrue(picked.isEmpty())
        assertTrue(menu.pick(menu.items[1], nowMs = 1_500))
        assertEquals(listOf("Blitz"), picked)
        assertFalse(menu.isOpen)
    }

    @Test
    fun `opened again it starts from its first rows`() {
        val menu = opened()
        menu.pick(menu.items[1], nowMs = 1_000)
        menu.close()
        menu.open(listOf(item("Photo")), selected = null, frame = Rect.Zero, placement = PanelMenu.Placement.ABOVE)
        assertFalse(menu.back(nowMs = 2_000))
        assertTrue(menu.pick(menu.items[0], nowMs = 1_100))
        assertEquals(listOf("Photo"), picked)
    }
}
