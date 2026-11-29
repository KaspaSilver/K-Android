package com.kachat.app.services

import com.kachat.app.ui.screens.typingBackActive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 09c9e601, audit 2026-11-28: L8 (bell mentions), L10 (language detection), M8 (typing back). */
class Audit09cChatsTest {

    // L10: Hangul jamo alone offers nothing

    @Test fun laughterAndCryingJamoAreNotKorean() {
        assertTrue(PostTranslationService.isHangulJamoOnly("ㅋㅋ"))
        assertTrue(PostTranslationService.isHangulJamoOnly("ㅠㅠ!!"))
        assertTrue(PostTranslationService.isHangulJamoOnly("ㅋㅋㅋㅋㅋㅋ"))
    }

    @Test fun realKoreanIsNotJamoOnly() {
        assertFalse(PostTranslationService.isHangulJamoOnly("안녕"))
        assertFalse(PostTranslationService.isHangulJamoOnly("ㅋㅋ 안녕하세요"))
        assertFalse(PostTranslationService.isHangulJamoOnly("🙂"))
        assertFalse(PostTranslationService.isHangulJamoOnly(""))
    }

    // L10: two or three non-Latin letters need 0.5 for their language, variants summed

    @Test fun variantsAreSummedForShortText() {
        // "大家好": zh-Hant 0.46 + zh-Hans 0.45 still offers
        assertTrue(PostTranslationService.shortNonLatinSureEnough("zh-Hant", listOf("zh-Hant" to 0.46f, "zh-Hans" to 0.45f)))
    }

    @Test fun unsureShortTextOffersNothing() {
        assertFalse(PostTranslationService.shortNonLatinSureEnough("ja", listOf("zh" to 0.55f, "ja" to 0.3f)))
        assertTrue(PostTranslationService.shortNonLatinSureEnough("ja", listOf("ja" to 0.5f)))
    }

    // L10: a few Kanji don't offer Chinese to a Japanese reader

    @Test fun shortHanOnly() {
        assertTrue(PostTranslationService.isShortHanOnly("大家好"))
        assertTrue(PostTranslationService.isShortHanOnly("日本"))
        assertTrue(PostTranslationService.isShortHanOnly("日本! https://example.com/abcdef"))
    }

    @Test fun notShortHanOnly() {
        assertFalse(PostTranslationService.isShortHanOnly("大家好吗"))
        assertFalse(PostTranslationService.isShortHanOnly("日本です"))
        assertFalse(PostTranslationService.isShortHanOnly("こんに"))
        assertFalse(PostTranslationService.isShortHanOnly("gm"))
        assertFalse(PostTranslationService.isShortHanOnly(""))
    }

    // L8: Clear All remembers the newest mention it removed

    private fun entry(id: String, source: String, at: Long) =
        GlobalNotificationCenterStore.Entry(id, source, "t", "b", at, null)

    @Test fun clearAllRemembersNewestMention() {
        val entries = listOf(
            entry("w1", "wallet", 900),
            entry("m1", GlobalNotificationCenterStore.SOURCE_MENTION, 500),
            entry("m2", GlobalNotificationCenterStore.SOURCE_MENTION, 700),
        )
        assertEquals(700L, GlobalNotificationCenterStore.mentionsClearedThroughAfterClear(entries, 0L))
        // never moves back
        assertEquals(800L, GlobalNotificationCenterStore.mentionsClearedThroughAfterClear(entries, 800L))
        // no mention cleared: unchanged
        assertEquals(42L, GlobalNotificationCenterStore.mentionsClearedThroughAfterClear(listOf(entry("w", "wallet", 900)), 42L))
    }

    @Test fun olderMentionsDontRefillTheBell() {
        val mention = GlobalNotificationCenterStore.SOURCE_MENTION
        assertTrue(GlobalNotificationCenterStore.isClearedMention(mention, 700, 700))
        assertTrue(GlobalNotificationCenterStore.isClearedMention(mention, 100, 700))
        assertFalse(GlobalNotificationCenterStore.isClearedMention(mention, 701, 700))
        // a receive found late is still news
        assertFalse(GlobalNotificationCenterStore.isClearedMention("wallet", 100, 700))
        assertFalse(GlobalNotificationCenterStore.isClearedMention(mention, 100, 0))
    }

    // M8: back passes the keyboard only on the resumed screen

    @Test fun typingBackOnlyWhileResumed() {
        assertTrue(typingBackActive(typing = true, screenResumed = true))
        assertFalse(typingBackActive(typing = true, screenResumed = false))
        assertFalse(typingBackActive(typing = false, screenResumed = true))
    }
}
