package com.kachat.app.ui.screens

import com.kachat.app.ui.screens.tokens.SwapStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Wallet tab's saved Buy / Sell. FORM (the prepared kUSDT sell, kept only within its process)
 *  left with Trestly (iOS cf8b57dd): every start now opens from nothing. */
class SwapStartRestoreTest {
    @Test
    fun everyStartComesBackInTheSameProcess() {
        for (start in SwapStart.entries) {
            assertEquals(start, restoredSwapStart(savedSwapStart(start, "p1"), "p1"))
        }
    }

    @Test
    fun everyStartOpensFromNothingInANewProcess() {
        for (start in SwapStart.entries) {
            assertEquals(start, restoredSwapStart(savedSwapStart(start, "p1"), "p2"))
        }
    }

    @Test
    fun closedOrUnknownStaysClosed() {
        assertNull(restoredSwapStart(savedSwapStart(null, "p1"), "p1"))
        assertNull(restoredSwapStart("", "p1"))
        assertNull(restoredSwapStart("NOPE@p1", "p1"))
        // saved before iOS cf8b57dd: the kUSDT starts are gone, so they stay closed
        assertNull(restoredSwapStart("FORM@p1", "p1"))
        assertNull(restoredSwapStart("SWAP_KUSDT@p1", "p1"))
        assertEquals(SwapStart.BUY, restoredSwapStart("BUY", "p1"))
    }
}
