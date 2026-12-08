package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478: a chat's staged payment memo and the gift link put into the message field. */
class ChatStaging7d3fChatTest {
    @Test
    fun giftLinkAloneWhenNothingTyped() {
        assertEquals("https://k/g#1", ChatStaging.appendLink("", "https://k/g#1"))
        assertEquals("https://k/g#1", ChatStaging.appendLink("  \n ", "https://k/g#1"))
    }

    @Test
    fun giftLinkGoesOnItsOwnLineAfterWhatsTyped() {
        assertEquals("For you!\nhttps://k/g#1", ChatStaging.appendLink("  For you! \n", "https://k/g#1"))
    }

    @Test
    fun memoIsTrimmedAndCapped() {
        assertEquals("thanks", ChatStaging.memo("  thanks \n", 140))
        assertEquals("abc", ChatStaging.memo("abcdef", 3))
    }

    @Test
    fun composerClearsOnlyWhenItStillHoldsTheMemoThatWent() {
        // audit 2026-12-08-2 L9: text typed while the payment sent stays
        assertTrue(ChatStaging.clearsComposerAfterSend(" lunch ", "lunch"))
        assertFalse(ChatStaging.clearsComposerAfterSend("lunch and more", "lunch"))
        assertTrue(ChatStaging.clearsComposerAfterSend("", ""))
    }

    @Test
    fun nothingStagedIsNothingHere() {
        assertNull(ChatStaging.here(null, "kaspa:qabc"))
    }
}
