package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** An @name inside a web address is part of the link, not a mention (iOS 1e8a5e22, audit 2026-12-06 L19). */
class UsernameMentionLinksTest {

    private fun names(text: String) = UsernameMention.tokens(text).map { it.name }

    @Test
    fun `an @name inside a link is not a mention, one beside it is`() {
        assertEquals(listOf("alice"), names("see https://example.com/'@bob @alice"))
        assertEquals(listOf("alice"), names("@alice https://example.com/x?(@bob)"))
    }

    @Test
    fun `a bare domain after an @name makes it part of that link`() {
        // "kaspa.io" is linked as a web address, so "@kaspa" before ".io" is not a mention
        assertEquals(emptyList<String>(), names("ask @kaspa.io about it"))
        // the .kachat ending is no web address: still a mention
        assertEquals(listOf("kaspa"), names("ask @kaspa.kachat about it"))
    }

    @Test
    fun `a kachat link doesn't swallow a mention`() {
        // only http(s) links count, as on iOS
        assertEquals(listOf("alice"), names("kachat://chat/'@alice"))
    }

    @Test
    fun `text with no link keeps every mention`() {
        assertEquals(listOf("alice", "bob"), names("hi @alice and @bob"))
    }
}
