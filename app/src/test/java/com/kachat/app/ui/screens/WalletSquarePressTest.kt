package com.kachat.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** A Wallet square pressed (iOS 52d9b709 `WalletSquarePressStyle`): it sinks to 0.96 on a 0.3 s, 0.7 spring. */
class WalletSquarePressTest {

    @Test
    fun `the spring is iOS's response turned into stiffness`() {
        // (2π / 0.3)² ≈ 438.6
        assertEquals(438.6f, WalletSquarePress.STIFFNESS, 0.5f)
        assertEquals(0.7f, WalletSquarePress.DAMPING, 0f)
        assertEquals(0.96f, WalletSquarePress.PRESSED_SCALE, 0f)
    }

    @Test
    fun `every square is K's green for now`() {
        val green = com.kachat.app.ui.theme.KaspaTeal
        assertEquals(green, WalletSquareTint.PORTFOLIO)
        assertEquals(green, WalletSquareTint.COLD_STORAGE)
        assertEquals(green, WalletSquareTint.USERNAMES)
        assertEquals(green, WalletSquareTint.HISTORY)
    }
}
