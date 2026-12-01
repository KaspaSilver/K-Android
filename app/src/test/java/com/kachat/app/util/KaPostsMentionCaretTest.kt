package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** KaPost @suggestions follow the caret, so editing a post or typing mid-post offers names
 *  (iOS 9e6d97bf). */
class KaPostsMentionCaretTest {
    @Test
    fun queryIsTheTokenUpToTheCaret() {
        val text = "hi @ali and more"
        // caret after "@ali"
        assertEquals("ali", KaPostsMentionToken.query(text, 7, 7))
        // caret right after "@"
        assertEquals("", KaPostsMentionToken.query(text, 4, 4))
        // caret mid-word: what's typed so far
        assertEquals("al", KaPostsMentionToken.query(text, 6, 6))
        // caret in a plain word
        assertNull(KaPostsMentionToken.query(text, 10, 10))
        // a highlighted range offers nothing
        assertNull(KaPostsMentionToken.query(text, 4, 7))
        // an email doesn't trigger it
        assertNull(KaPostsMentionToken.query("mail me@host", 12, 12))
        // the end-of-text form still works
        assertEquals("bo", KaPostsMentionToken.query("yo @bo"))
    }

    @Test
    fun completeReplacesTheWholeWordAndPlacesTheCaret() {
        // at the end: a space is added and the caret goes after it
        assertEquals("hi @alice " to 10, KaPostsMentionToken.complete("alice", "hi @al", 6, 6))
        // mid-post, before a space: no doubled space, the caret goes past it
        assertEquals("hi @alice and more" to 10, KaPostsMentionToken.complete("alice", "hi @al and more", 6, 6))
        // caret inside the word: the rest of the word is replaced too
        assertEquals("hi @alice and" to 10, KaPostsMentionToken.complete("alice", "hi @alxyz and", 6, 6))
        // before a line break: no space, and the caret stays before the break (iOS 61527107)
        assertEquals("hi @alice\nnext" to 9, KaPostsMentionToken.complete("alice", "hi @al\nnext", 6, 6))
        // before punctuation: no space before the comma
        assertEquals("hi @alice, ok" to 9, KaPostsMentionToken.complete("alice", "hi @al, ok", 6, 6))
        // no token at the caret: nothing changes
        assertNull(KaPostsMentionToken.complete("alice", "hi there", 8, 8))
    }
}
