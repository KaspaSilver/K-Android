package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** iOS 46bde0ad `SendReviewAddress.wrappable` (owner 2026-12-01): the full address, breakable anywhere. */
class SendReviewAddressTextTest {

    @Test
    fun everyCharacterKeptWithABreakBetweenEach() {
        val address = "kaspatest:qr4x7k"
        val shown = SendReviewAddressText.wrappable(address)
        assertEquals(address.length * 2 - 1, shown.length)
        assertEquals(address, shown.replace("​", ""))
        assertEquals("k​a​s", SendReviewAddressText.wrappable("kas"))
    }

    @Test
    fun shortAndEmptyAddresses() {
        assertEquals("", SendReviewAddressText.wrappable(""))
        assertEquals("q", SendReviewAddressText.wrappable("q"))
    }
}
