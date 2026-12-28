package com.kachat.app.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One panel at a time (iOS b4ca4a7b `PanelPresence`, audit 2026-12-05-2 M11), a panel's rows drawn again
 *  (M10) and a dimmed choice (L20). */
class PanelPresenceTest {
    private val picked = mutableListOf<String>()
    private fun item(title: String, hint: String = "", next: List<FloatingActionItem>? = null, disabled: Boolean = false) =
        FloatingActionItem(title, Icons.Default.Add, hint, next = next, isDisabled = disabled) { picked.add(title) }

    private fun PanelMenu.openWith(vararg rows: FloatingActionItem, takesTurn: Boolean = true) =
        open(rows.toList(), selected = null, frame = Rect.Zero, placement = PanelMenu.Placement.BELOW, takesTurn = takesTurn)

    @Before
    fun noPanelUp() = PanelPresence.reset()

    @Test
    fun `a second panel can't open over one that's up`() {
        val first = PanelMenu()
        val second = PanelMenu()
        first.openWith(item("A"))
        second.openWith(item("B"))
        assertTrue(first.isOpen)
        assertFalse(second.isOpen)
    }

    @Test
    fun `once the first closes the second opens`() {
        val first = PanelMenu()
        val second = PanelMenu()
        first.openWith(item("A"))
        first.close()
        second.openWith(item("B"))
        assertTrue(second.isOpen)
    }

    @Test
    fun `a slot that went down holds nothing up, even unreleased`() {
        val slot = PanelSlot()
        assertTrue(PanelPresence.claim(slot))
        slot.isUp = true
        val other = PanelSlot()
        assertFalse(PanelPresence.claim(other))
        slot.isUp = false
        assertTrue(PanelPresence.claim(other))
    }

    @Test
    fun `its own panel may claim again`() {
        val slot = PanelSlot()
        assertTrue(PanelPresence.claim(slot))
        slot.isUp = true
        assertTrue(PanelPresence.claim(slot))
    }

    @Test
    fun `a panel outside the turns opens anyway and blocks nothing`() {
        val app = PanelMenu()
        val post = PanelMenu()
        app.openWith(item("A"))
        post.openWith(item("B"), takesTurn = false)
        assertTrue(post.isOpen)
        post.close()
        assertTrue(app.isOpen)
        val other = PanelMenu()
        app.close()
        post.openWith(item("B"), takesTurn = false)
        other.openWith(item("C"))
        assertTrue(other.isOpen)
    }

    @Test
    fun `new balances redraw the rows on show`() {
        val menu = PanelMenu()
        menu.openWith(item("Send Dollars", next = listOf(item("kUSDT", hint = "--"))))
        menu.pick(menu.items[0], nowMs = 1_000)
        assertEquals("--", menu.items[1].hint)
        menu.refresh(listOf(item("Send Dollars", next = listOf(item("kUSDT", hint = "12.50")))))
        assertEquals(listOf("Send Dollars", "kUSDT"), menu.items.map { it.title })
        assertTrue(menu.items[0].isBack)
        assertEquals("12.50", menu.items[1].hint)
        // and Back goes to the new top rows
        assertTrue(menu.back(nowMs = 2_000))
        assertEquals("12.50", menu.items[0].next!![0].hint)
    }

    @Test
    fun `a closed panel isn't redrawn`() {
        val menu = PanelMenu()
        menu.refresh(listOf(item("A")))
        assertFalse(menu.isOpen)
        assertTrue(menu.items.isEmpty())
    }

    @Test
    fun `a dimmed choice can't be picked`() {
        val menu = PanelMenu()
        menu.openWith(item("Renew", disabled = true), item("Cancel"))
        assertFalse(menu.pick(menu.items[0], nowMs = 1_000))
        assertTrue(menu.isOpen)
        assertTrue(picked.isEmpty())
    }

    @Test
    fun `a question that has to be answered closes only from a choice`() {
        val menu = PanelMenu()
        menu.open(
            listOf(item("Remove"), item("Cancel")), selected = null, frame = Rect.Zero, placement = PanelMenu.Placement.CARD,
            question = PanelMenu.Question("Remove?", "", mustAnswer = true),
        )
        assertTrue(PanelPresence.mustAnswer)
        assertFalse(menu.closeFromOutside())
        assertTrue(menu.isOpen)
        assertTrue(menu.pick(menu.items[1], nowMs = 1_000))
        assertFalse(menu.isOpen)
        assertFalse(PanelPresence.mustAnswer)
        assertEquals(listOf("Cancel"), picked)
    }

    @Test
    fun `a menu, with a note or without, still closes on a tap outside`() {
        val plain = PanelMenu()
        plain.openWith(item("A"))
        assertFalse(PanelPresence.mustAnswer)
        assertTrue(plain.closeFromOutside())
        assertFalse(plain.isOpen)
        val noted = PanelMenu()
        noted.open(
            listOf(item("Renew")), selected = null, frame = Rect.Zero, placement = PanelMenu.Placement.CARD,
            question = PanelMenu.Question("alice.kachat", "Expires soon"),
        )
        assertTrue(noted.closeFromOutside())
        assertFalse(noted.isOpen)
    }
}
