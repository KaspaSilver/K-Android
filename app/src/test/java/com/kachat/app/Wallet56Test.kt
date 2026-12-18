package com.kachat.app

import com.kachat.app.models.PaymentRequest
import com.kachat.app.ui.screens.chattingAddressCopiedShort
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K 5.6's Wallet pieces (iPhone 0c5a227d): Any Amount requests and the balance's copy toast. */
class Wallet56Test {
    @Test
    fun `an Any Amount request leaves the amount out of its link`() {
        val any = PaymentRequest.create("kaspa:qqabc", 0L, "", false)
        assertTrue(any.isAnyAmount)
        assertEquals("qqabc", any.linkTail)
        assertEquals("Any Amount", any.amountLabel("Any Amount"))
        val withMemo = PaymentRequest.create("kaspa:qqabc", 0L, "Lunch", true)
        assertEquals("qqabc?memo=Lunch&chat=1", withMemo.linkTail)
        val exact = PaymentRequest.create("kaspa:qqabc", 150_000_000L, "", false)
        assertFalse(exact.isAnyAmount)
        assertEquals("qqabc?amount=1.5", exact.linkTail)
        assertEquals("1.5 KAS", exact.amountLabel("Any Amount"))
    }

    @Test
    fun `the copy toast names the address by its ends`() {
        assertEquals("kaspa:qz3x...m2aj", chattingAddressCopiedShort("kaspa:qz3xabcdefghijklmnopqrstuvwxyzm2aj"))
        assertEquals("kaspa:short", chattingAddressCopiedShort("kaspa:short"))
        assertEquals("noprefix", chattingAddressCopiedShort("noprefix"))
    }
}
