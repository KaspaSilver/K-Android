package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS b2d6775c: non-Latin scripts need 2 letters to be detected, Latin still 4. */
class TranslateShortNonLatinTest {

    @Test
    fun floorIsTwoForNonLatinAndFourForLatin() {
        assertEquals(2, PostTranslationService.lettersNeededToDetect("Hani"))
        assertEquals(2, PostTranslationService.lettersNeededToDetect("Cyrl"))
        assertEquals(4, PostTranslationService.lettersNeededToDetect("Latn"))
        // mixed text (no dominant script) keeps the Latin floor
        assertEquals(4, PostTranslationService.lettersNeededToDetect(null))
    }

    @Test
    fun shortChineseOffersDetection() {
        assertEquals("Hani", PostTranslationService.dominantScript("大家好"))
        assertTrue(PostTranslationService.hasEnoughLettersToDetect("大家好"))
        assertTrue(PostTranslationService.hasEnoughLettersToDetect("你好"))
        assertTrue(PostTranslationService.hasEnoughLettersToDetect("привет"))
        assertTrue(PostTranslationService.hasEnoughLettersToDetect("مرحبا"))
    }

    @Test
    fun oneNonLatinLetterIsStillTooShort() {
        assertFalse(PostTranslationService.hasEnoughLettersToDetect("好"))
        assertFalse(PostTranslationService.hasEnoughLettersToDetect("好 🎉"))
    }

    @Test
    fun shortLatinStillNeedsFour() {
        assertFalse(PostTranslationService.hasEnoughLettersToDetect("gm"))
        assertFalse(PostTranslationService.hasEnoughLettersToDetect("gm!"))
        assertFalse(PostTranslationService.hasEnoughLettersToDetect("🚀🚀🚀"))
        assertTrue(PostTranslationService.hasEnoughLettersToDetect("hola"))
    }

    @Test
    fun mentionsAndLinksDoNotCount() {
        assertFalse(PostTranslationService.hasEnoughLettersToDetect("@alice https://kaspa.org"))
        assertTrue(PostTranslationService.hasEnoughLettersToDetect("@alice 大家好"))
    }
}
