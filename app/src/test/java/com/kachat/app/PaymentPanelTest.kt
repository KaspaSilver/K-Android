package com.kachat.app

import com.kachat.app.services.PaymentFollow
import com.kachat.app.ui.screens.PaymentChoice
import com.kachat.app.ui.screens.PaymentChoice.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 12f86a71: a tapped payment's pop-up, and following a payment K was told of. */
class PaymentPanelTest {
    private fun choices(
        isTip: Boolean = false, isOnChain: Boolean = true, isSlow: Boolean = false, hasPosts: Boolean = true, hasOtherSide: Boolean = true,
    ) = PaymentChoice.of(isTip, isOnChain, isSlow, hasPosts, hasOtherSide)

    @Test
    fun `a tip has its post and a message, a payment doesn't`() {
        assertEquals(listOf(VIEW_POST, EXPLORER, SEND_MESSAGE, COPY_ID, CLOSE), choices(isTip = true))
        assertEquals(listOf(EXPLORER, COPY_ID, CLOSE), choices())
    }

    @Test
    fun `no post on a chat-only account, no message when nobody's named`() {
        assertEquals(listOf(EXPLORER, SEND_MESSAGE, COPY_ID, CLOSE), choices(isTip = true, hasPosts = false))
        assertEquals(listOf(VIEW_POST, EXPLORER, COPY_ID, CLOSE), choices(isTip = true, hasOtherSide = false))
    }

    @Test
    fun `one that isn't on chain has nothing to look up, and a slow one its fee first`() {
        assertEquals(listOf(CLOSE), choices(isOnChain = false))
        assertEquals(listOf(RAISE_FEE, EXPLORER, COPY_ID, CLOSE), choices(isSlow = true))
    }

    @Test
    fun `a payment is followed by its id, for a day`() {
        val now = 1_800_000_000_000L
        val id = "AB".repeat(32)
        assertEquals("ab".repeat(32), PaymentFollow.key(" $id", now, now))
        assertEquals("a clock that's behind", "ab".repeat(32), PaymentFollow.key(id, now + 5_000, now))
        assertNull(PaymentFollow.key(id, now - 86_400_000L, now))
        assertNull(PaymentFollow.key("", now, now))
        assertNull(PaymentFollow.key("zz".repeat(32), now, now))
    }

    @Test
    fun `each look reads from two minutes before the payment was announced`() {
        assertEquals(120_000L, PaymentFollow.lookBackMs(atMs = 1_000_000L, nowMs = 1_000_000L))
        assertEquals(160_000L, PaymentFollow.lookBackMs(atMs = 1_000_000L, nowMs = 1_040_000L))
        assertEquals(120_000L, PaymentFollow.lookBackMs(atMs = 1_000_000L, nowMs = 900_000L))
        assertEquals("looked for over about 3 minutes", 160_000L, PaymentFollow.WAITS_MS.sum())
    }
}
