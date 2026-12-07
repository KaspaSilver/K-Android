package com.kachat.app.ui.screens.tokens

import com.kachat.app.services.WalletManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Address #n" localized with an English fallback (iOS 5d9bb760 M11). kUSDT Address Visibility's
 *  rules, tested here before, left with kUSDT (iOS cf8b57dd). */
class TokenVisibilityTagsTest {
    @Test
    fun addressTitleFallsBackToEnglishWithoutAppContext() {
        // no AppText in a unit test: the English words, numbered as the card shows them
        assertEquals("Address #1", WalletManager.spendingAddressTitle(0))
        assertTrue(WalletManager.spendingAddressTitle(WalletManager.QUANTUM_INDEX_BASE + 2).endsWith("#2"))
    }
}
