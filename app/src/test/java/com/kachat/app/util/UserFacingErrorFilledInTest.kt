package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 5d9bb760 (audit 2026-12-01 M11): error sentences with numbers in them are rebuilt from a
 *  format string, so they can be translated. No app resources in a unit test: the English. */
class UserFacingErrorFilledInTest {

    @Test
    fun insufficientFundsInBothWordingsSaysKas() {
        val expected = "Not enough Kaspa: you have 1.5 KAS and this needs 2.5 KAS."
        assertEquals(expected, UserFacingError.filledIn("Insufficient funds. Have 150000000, need 250000000"))
        // The media parts' check names the need first.
        assertEquals(expected, UserFacingError.filledIn("Insufficient funds: Needed 250000000, have 150000000"))
    }

    @Test
    fun inputLimitsKeepTheirNumbers() {
        assertEquals(
            "This send needs more than 84 inputs. Compound (consolidate) this address's UTXOs first, then try again.",
            UserFacingError.filledIn("This send needs more than 84 inputs. Compound (consolidate) this address's UTXOs first, then try again."),
        )
        assertEquals(
            "Too many inputs selected (90). Kaspa transactions are limited to about 84 inputs - select fewer, or compound this address first.",
            UserFacingError.filledIn("Too many inputs selected (90). Kaspa transactions are limited to about 84 inputs - select fewer, or compound this address first."),
        )
    }

    @Test
    fun groupSentencesAreRebuilt() {
        assertEquals(
            "The group key changed, but 2 member(s) may not have received it yet.",
            UserFacingError.filledIn("Epoch rotated, but 2 member(s) may not have received the update yet."),
        )
        assertEquals(
            "Renamed, but 3 member(s) may not have received the update yet.",
            UserFacingError.filledIn("Renamed, but 3 member(s) may not have received the update yet."),
        )
        assertEquals("1 invite(s) still could not be sent.", UserFacingError.filledIn("1 invite(s) still could not be sent."))
    }

    @Test
    fun otherTextIsLeftAlone() {
        assertNull(UserFacingError.filledIn("Insufficient funds for payment"))
        assertNull(UserFacingError.filledIn("Renamed, but some member(s) may not have received the update yet."))
        assertEquals("Insufficient funds for payment", UserFacingError.translated("Insufficient funds for payment"))
    }

    @Test
    fun thrownSentencesReachTheReader() {
        assertEquals(
            "The group key changed, but 4 member(s) may not have received it yet.",
            UserFacingError.message(IllegalStateException("Epoch rotated, but 4 member(s) may not have received the update yet."), "Failed"),
        )
        assertEquals("Amount must be greater than zero", UserFacingError.message(IllegalArgumentException("Amount must be greater than zero"), "Failed"))
        // The app's own IO sentence says which; any other IO failure is a network error.
        assertEquals("The indexer isn't answering", UserFacingError.message(java.io.IOException("The indexer isn't answering"), "Failed"))
        assertEquals(
            "A network error occurred. Check your connection and try again.",
            UserFacingError.message(java.io.IOException("unexpected end of stream on https://x"), "Failed"),
        )
    }
}
