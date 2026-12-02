package com.kachat.app.ui.screens.tokens

import com.kachat.app.services.WalletManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** kUSDT Address Visibility laid out as Kaspa's (iOS 5d9bb760, owner 2026-12-01): Used from what K
 *  knows, KAS never a guessed 0; and "Address #n" localized with an English fallback (M11). */
class TokenVisibilityTagsTest {
    @Test
    fun anythingKnownMarksUsed() {
        assertEquals(true, tokenVisibilityKnownUsed(units = 5, coins = 0, everUsed = false, kasSompi = 0, hasActivity = false))
        assertEquals(true, tokenVisibilityKnownUsed(units = 0, coins = 1, everUsed = false, kasSompi = 0, hasActivity = false))
        assertEquals(true, tokenVisibilityKnownUsed(units = 0, coins = 0, everUsed = true, kasSompi = 0, hasActivity = false))
        assertEquals(true, tokenVisibilityKnownUsed(units = 0, coins = 0, everUsed = false, kasSompi = 1, hasActivity = false))
        assertEquals(true, tokenVisibilityKnownUsed(units = 0, coins = 0, everUsed = false, kasSompi = 0, hasActivity = true))
    }

    @Test
    fun nothingKnownIsUndecidedNotUnused() {
        // a history probe answers; never a possibly-wrong "Unused"
        assertNull(tokenVisibilityKnownUsed(units = 0, coins = 0, everUsed = false, kasSompi = 0, hasActivity = false))
    }

    @Test
    fun unknownKasIsBlankNeverZero() {
        assertNull(tokenVisibilityKas(balanceSompi = 0, balanceUnknown = true))
        assertNull(tokenVisibilityKas(balanceSompi = null, balanceUnknown = false))
        assertEquals(250_000_000L, tokenVisibilityKas(balanceSompi = 250_000_000, balanceUnknown = false))
    }

    @Test
    fun addressTitleFallsBackToEnglishWithoutAppContext() {
        // no AppText in a unit test: the English words, numbered as the card shows them
        assertEquals("Address #1", WalletManager.spendingAddressTitle(0))
        assertTrue(WalletManager.spendingAddressTitle(WalletManager.QUANTUM_INDEX_BASE + 2).endsWith("#2"))
    }
}
