package com.kachat.app.services.tokens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Buy with Debit Card's Stripe page (iOS e99cde40): which links K opens, and when it's done. */
class StripePaymentPageTest {
    private val session = "cos_1Abc-23"
    private fun parse(url: String) = StripePaymentPage.parse(url, session)

    @Test fun stripesHttpsPagesAreTaken() {
        val url = "https://crypto.link.com?session_hash=CCoQARoXChVhY2N0#x"
        assertEquals(StripePaymentPage(url, session), parse(url))
        assertEquals("https://checkout.stripe.com/a", parse("https://checkout.stripe.com/a")?.url)
        assertEquals("HTTPS://Crypto.Link.com/a", parse("HTTPS://Crypto.Link.com/a")?.url)
    }

    @Test fun anythingElseIsRefused() {
        for (url in listOf(
            "http://crypto.link.com/a", "https://evil.com/crypto.link.com", "https://evillink.com/", "https://link.com.evil.com/",
            "https://stripe.com@evil.com/", "https://me:pw@stripe.com/", "https://stripe.com:8443/", "javascript:alert(1)",
            "intent://stripe.com/#Intent;scheme=https;end", "https://evil.com\\@stripe.com/", "", "stripe.com",
            "https://stripe.com/" + "a".repeat(2048),
        )) assertNull(url, parse(url))
    }

    @Test fun onlyItsOwnPaidOrderEndsIt() {
        val page = StripePaymentPage("https://crypto.link.com/a", session)
        fun buy(session: String, paid: Boolean?) =
            CardBuy(session = session, address = "kaspa:q", label = "Address #3", spendingIndex = 2, startedAtMs = 1, paidSeen = paid)
        assertTrue(StripePaymentPage.isPaid(page, buy(session, true), "kaspa:q"))
        assertFalse(StripePaymentPage.isPaid(page, buy(session, null), "kaspa:q"))
        assertFalse(StripePaymentPage.isPaid(page, buy("cos_other", true), "kaspa:q"))
        assertFalse(StripePaymentPage.isPaid(page, buy(session, true), "kaspa:p"))
        assertFalse(StripePaymentPage.isPaid(null, buy(session, true), "kaspa:q"))
        assertFalse(StripePaymentPage.isPaid(page, null, "kaspa:q"))
    }

    @Test fun theOrderIsFollowedOffScreenOnlyUnderStripesPage() {
        assertTrue(CardBuyTracker.mayPoll(inForeground = true, stripePageUntilMs = 0, nowMs = 10))
        assertTrue(CardBuyTracker.mayPoll(inForeground = false, stripePageUntilMs = 11, nowMs = 10))
        assertFalse(CardBuyTracker.mayPoll(inForeground = false, stripePageUntilMs = 10, nowMs = 10))
        assertFalse(CardBuyTracker.mayPoll(inForeground = false, stripePageUntilMs = 0, nowMs = 10))
    }
}
