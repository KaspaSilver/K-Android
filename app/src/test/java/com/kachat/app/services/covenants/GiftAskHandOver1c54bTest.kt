package com.kachat.app.services.covenants

import com.kachat.app.ui.screens.covenants.GiftRequestHandOver
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ask screen hands a wait found after the tap to the chat's countdown (iOS 1c54aa68, audit 2026-12-10-4 L5). */
class GiftAskHandOver1c54bTest {
    @Test
    fun `only a wait more than 5 s off is handed over`() {
        val now = 1_000_000L
        assertFalse(GiftRequestHandOver.handsOver(null, now))
        assertFalse(GiftRequestHandOver.handsOver(now + 5_000L, now))
        assertTrue(GiftRequestHandOver.handsOver(now + 5_001L, now))
    }

    @Test
    fun `a hand-over happens once`() {
        val handOver = GiftRequestHandOver()
        assertTrue(handOver.done.compareAndSet(false, true))
        assertFalse(handOver.done.compareAndSet(false, true))
    }
}
