package com.kachat.app.ui.screens.tokens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS TokenSupport and MessageBubbleView.paymentCardParts (iOS cf8b57dd: kUSDT left; old bubbles still read). */
class TokenSupportTest {

    @Test
    fun `an all upper-case address is lowercased`() {
        assertEquals("kaspa:qrabc123", lowercasedKaspaAddress("KASPA:QRABC123"))
        assertEquals("kaspatest:qrabc", lowercasedKaspaAddress("KASPATEST:QRABC"))
        assertEquals("kaspa:qrabc123", lowercasedKaspaAddress("kaspa:qrabc123"))
    }

    @Test
    fun `mixed case, names and links stay as typed`() {
        assertEquals("kaspa:qrAbc", lowercasedKaspaAddress("kaspa:qrAbc"))
        assertEquals("Alice.kachat", lowercasedKaspaAddress("Alice.kachat"))
        assertEquals("KASPA:QR?amount=1", lowercasedKaspaAddress("KASPA:QR?amount=1"))
    }

    @Test
    fun `an old token payment bubble still names its token, a Kaspa one doesn't`() {
        assertEquals("kUSDT", paymentCardTokenSymbol("Sent 12.50 kUSDT"))
        assertEquals("kUSDT", paymentCardTokenSymbol("Received 0.25 kUSDT"))
        assertNull(paymentCardTokenSymbol("Sent 2.5 KAS"))
        assertNull(paymentCardTokenSymbol("Received 1 KAS — kUSDT is nice"))
    }
}
