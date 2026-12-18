package com.kachat.app.ui.screens.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kaspa Hub > Covenants' rows (iOS 52d9b709 `MoneyRulesView`). */
class CovenantsRowsTest {

    @Test
    fun `while Coming Soon only Kaspa Gifts shows, unless Kaspa is under a waiting period`() {
        assertFalse(CovenantsRows.showsWaitingPeriod(isComingSoon = true, hasKaspaUnderRules = false))
        assertTrue(CovenantsRows.showsWaitingPeriod(isComingSoon = true, hasKaspaUnderRules = true))
        assertTrue(CovenantsRows.showsWaitingPeriod(isComingSoon = false, hasKaspaUnderRules = false))
        assertTrue(CovenantsRows.showsWaitingPeriod(isComingSoon = false, hasKaspaUnderRules = true))
    }

    @Test
    fun `Kaspa Gifts says what's waiting to be opened, else how many were given, else nothing`() {
        assertEquals(CovenantsRows.GiftsDetail.Waiting(5_000L), CovenantsRows.giftsDetail(lockedSompi = 5_000L, givenCount = 3))
        assertEquals(CovenantsRows.GiftsDetail.Given(3), CovenantsRows.giftsDetail(lockedSompi = 0L, givenCount = 3))
        assertNull(CovenantsRows.giftsDetail(lockedSompi = 0L, givenCount = 0))
    }

    @Test
    fun `its pages are Kaspa Gifts, Timed Vaults and Inheritance Vaults, apart from Wallet's`() {
        assertEquals(setOf("covenants_gifts", "covenants_waiting_periods", "covenants_inheritance"), CovenantsRoutes.ALL)
        assertFalse(com.kachat.app.ui.screens.WalletRoutes.GIFTS in CovenantsRoutes.ALL)
    }
}
