package com.kachat.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One banner at a time, and how a finger moves it (iOS f4e704f4 `ReceivedBanner`). */
class ReceivedBanner561Test {
    @Test
    fun `one at a time, in the order they came`() {
        val queue = ReceivedBannerQueue<String>()
        queue.show("a")
        queue.show("b")
        queue.show("c")
        assertEquals("a", queue.up)
        queue.gone("a")
        assertEquals("b", queue.up)
        // a second word from one already gone changes nothing
        queue.gone("a")
        assertEquals("b", queue.up)
        queue.gone("b")
        queue.gone("c")
        assertNull(queue.up)
        queue.show("d")
        assertEquals("d", queue.up)
    }

    @Test
    fun `a sign-out leaves none waiting`() {
        val queue = ReceivedBannerQueue<String>()
        queue.show("a")
        queue.show("b")
        queue.clear()
        assertNull(queue.up)
        queue.gone("a")
        assertNull(queue.up)
    }

    @Test
    fun `swiped up it goes, pulled down it barely gives`() {
        assertEquals(-40f + -10f, ReceivedBannerRules.offset(-40f), 0.001f)
        assertEquals(5f, ReceivedBannerRules.offset(20f), 0.001f)
        assertEquals(8f, ReceivedBannerRules.offset(400f), 0.001f)
        assertTrue(ReceivedBannerRules.dismisses(-21f, 0f))
        assertFalse(ReceivedBannerRules.dismisses(-20f, 0f))
        // a short flick
        assertTrue(ReceivedBannerRules.dismisses(-10f, -400f))
        assertFalse(ReceivedBannerRules.dismisses(30f, 0f))
    }

    @Test
    fun `it stays longer with a screen reader`() {
        assertEquals(5_000L, ReceivedBannerRules.staysMs(withScreenReader = false))
        assertEquals(9_000L, ReceivedBannerRules.staysMs(withScreenReader = true))
    }
}
