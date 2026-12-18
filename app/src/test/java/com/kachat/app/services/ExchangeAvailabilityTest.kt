package com.kachat.app.services

import com.kachat.app.ui.AppTab
import com.kachat.app.ui.screens.HubCardLinks
import com.kachat.app.ui.screens.tokens.SwapStart
import com.kachat.app.ui.screens.tokens.neededAgreements
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exchange features by country (iOS 5d764661, 62f2b6ae `ExchangeAvailability`, App Review 3.1.5(iii)). */
class ExchangeAvailabilityTest {
    private val f = ExchangeAvailability.Feature.entries

    @Test
    fun `no exchange of K's own anywhere, Trestly's site where its terms let it operate`() {
        assertFalse(ExchangeAvailability.NATIVE_EXCHANGES)
        for (country in listOf("USA", "DEU", "FRA", "JPN", "GBR", "RUS", "BLR", "IND")) {
            assertFalse(ExchangeAvailability.allows(ExchangeAvailability.Feature.CHANGE_NOW, country))
            assertFalse(ExchangeAvailability.allows(ExchangeAvailability.Feature.CARD_BUY, country))
            assertFalse(ExchangeAvailability.allows(ExchangeAvailability.Feature.KUSDT_POOL, country))
        }
        assertTrue(ExchangeAvailability.allows(ExchangeAvailability.Feature.TRESTLY_SITE, "USA"))
        assertTrue(ExchangeAvailability.allows(ExchangeAvailability.Feature.TRESTLY_SITE, "IND"))
        for (country in listOf("GBR", "RUS", "BLR")) assertFalse(ExchangeAvailability.allows(ExchangeAvailability.Feature.TRESTLY_SITE, country))
    }

    @Test
    fun `no answer offers nothing`() {
        for (feature in f) assertFalse(ExchangeAvailability.allows(feature, null))
    }

    @Test
    fun `the phone's two-letter country reads as StoreKit's three`() {
        assertEquals("USA", ExchangeAvailability.alpha3("us"))
        assertEquals("GBR", ExchangeAvailability.alpha3(" GB "))
        assertEquals("BLR", ExchangeAvailability.alpha3("by"))
    }

    @Test
    fun `Before You Swap asks only for the providers offered, the history for none`() {
        // nothing is offered since iOS 62f2b6ae
        for (start in SwapStart.entries) assertTrue(neededAgreements(start).isEmpty())
    }

    @Test
    fun `Trestly is a Kaspa Hub card with its own link`() {
        assertEquals(AppTab.HUB, AppTab.TRESTLY.home)
        assertEquals("trestly", HubCardLinks.slug(AppTab.TRESTLY))
        assertEquals(AppTab.TRESTLY, HubCardLinks.tab("trestly"))
        assertEquals(com.kachat.app.R.string.appreview_trestly_blurb, HubCardLinks.blurbRes(AppTab.TRESTLY))
    }
}
