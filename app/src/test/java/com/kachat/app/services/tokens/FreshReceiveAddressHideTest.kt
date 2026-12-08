package com.kachat.app.services.tokens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Release audit 2026-11-29 R6-L5: the rule [TokenWallet.revealFreshReceiveAddress] uses to hide a
 * receive address handed out for a card buy or a kUSDT receive while it waits for its first
 * payment (iOS 09c9e601, audit 2026-11-28 M4).
 */
class FreshReceiveAddressHideTest {

    private fun hides(
        shown: Boolean = false,
        newlyRevealed: Boolean = true,
        revealed: Boolean = true,
        holdsKusdt: Boolean = false,
        sameAccount: Boolean = true,
    ) = TokenWallet.hidesFreshReceiveAddress(shown, newlyRevealed, revealed, holdsKusdt, sameAccount)

    @Test
    fun `a slot handed out now, with nothing on it, waits hidden`() {
        assertTrue(hides())
    }

    @Test
    fun `Generate New Address lists it at once`() {
        assertFalse(hides(shown = true))
    }

    @Test
    fun `a slot picked from the list stays as it was`() {
        assertFalse(hides(newlyRevealed = false))
    }

    @Test
    fun `a slot the chain couldn't reach isn't touched`() {
        assertFalse(hides(revealed = false))
    }

    @Test
    fun `kUSDT already on it keeps it listed`() {
        assertFalse(hides(holdsKusdt = true))
    }

    @Test
    fun `an account switch while it was revealed leaves the other account alone`() {
        assertFalse(hides(sameAccount = false))
    }
}
