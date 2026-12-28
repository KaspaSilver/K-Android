package com.kachat.app.services

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Chats' search through every message on this phone (iOS 0cfb9cd4, 03fbc59c `MessageSearch`). */
class MessageSearchTest {
    private val friend = MessagePlace.Chat("kaspa:friend")
    private val group = MessagePlace.Group("g1")

    @Before
    fun clearRoute() {
        MessageJumpRoute.take { true }
    }

    private fun message(text: String, id: String = text, place: MessagePlace = friend, at: Long = 0L) =
        SearchableMessage(place, id, "kaspa:friend", isOutgoing = false, dateMs = at, text = text)

    private fun find(query: String, vararg messages: SearchableMessage, shown: Set<MessagePlace> = setOf(friend, group)) =
        MessageSearch.find(MessageSearch.wordsOf(query), messages.toList(), shown).map { it.txId }

    @Test
    fun `every word has to be there, anywhere`() {
        assertEquals(listOf("lunch at noon"), find("  noon  lun ", message("lunch at noon"), message("lunch at one")))
        assertEquals(emptyList<String>(), find("   ", message("lunch")))
    }

    @Test
    fun `case and accents don't matter, either way`() {
        assertEquals(listOf("Café CRÈME"), find("cafe crème", message("Café CRÈME")))
        assertEquals(listOf("cafe"), find("CAFÉ", message("cafe")))
        // written as a letter and its accent apart
        assertEquals(listOf("x"), find("café", message("cafe\u0301", id = "x")))
        assertEquals(listOf("Привет"), find("привет", message("Привет")))
        assertEquals(listOf("안녕하세요"), find("안녕", message("안녕하세요")))
    }

    @Test
    fun `only in the places shown, never one deleted, once each`() {
        assertEquals(listOf("b"), find("hi", message("hi", "a", group), message("hi", "b"), shown = setOf(friend)))
        // two places can share a transaction, one place can't
        assertEquals(listOf("a", "a"), find("hi", message("hi", "a", group), message("hi", "a"), message("hi", "a")))
        val left = MessageSearch.find(listOf("hi"), listOf(message("hi", "a"), message("hi", "b")), setOf(friend), deleted = setOf("a"))
        assertEquals(listOf("b"), left.map { it.txId })
    }

    @Test
    fun `at most 300, in the order read`() {
        val hits = MessageSearch.find(listOf("hi"), (0 until 400).map { message("hi", "m$it") }, setOf(friend))
        assertEquals(MessageSearch.MAX_HITS, hits.size)
        assertEquals("m0", hits.first().txId)
        assertTrue(MessageSearch.find(listOf("hi"), listOf(message("hi")), setOf(friend)) { true }.isEmpty())
    }

    @Test
    fun `what counts as words`() {
        val words = { content: String? -> SearchableMessage.words(content) { null } }
        assertEquals("hello", words("  hello "))
        assertNull(words(null))
        assertNull(words("   "))
        assertNull(words("""{"type":"image","data":"abc"}"""))
        // braces without a type are what someone typed
        assertEquals("{hello}", words("{hello}"))
        assertNull(words("a".repeat(MessageSearch.MAX_STORED_BYTES + 1)))
        assertEquals(MessageSearch.MAX_STORED_BYTES, words("a".repeat(MessageSearch.MAX_STORED_BYTES))?.length)
        // counted in bytes, not letters
        assertNull(words("я".repeat(MessageSearch.MAX_STORED_BYTES / 2 + 1)))
    }

    @Test
    fun `a gift or invite link is never spelled out`() {
        assertEquals("Sent a gift", SearchableMessage.words("https://example.com/gift#secret") { "Sent a gift" })
    }

    @Test
    fun `the snippet marks every match`() {
        val snippet = MessageSearch.snippet("Lunch at noon, lunch again", listOf("lunch"))
        assertEquals("Lunch at noon, lunch again", snippet.text)
        assertEquals(listOf(0..4, 15..19), snippet.marks)
    }

    @Test
    fun `a match far in starts at a word near it, on one line`() {
        val text = "word ".repeat(20) + "\n\ntarget " + "tail ".repeat(60)
        val snippet = MessageSearch.snippet(text, listOf("target"))
        assertTrue(snippet.text.startsWith("…word "))
        assertTrue(snippet.text.endsWith("…"))
        assertFalse(snippet.text.contains("\n"))
        val mark = snippet.marks.single()
        assertEquals("target", snippet.text.substring(mark))
    }

    @Test
    fun `an accent written apart is marked with its letter`() {
        val snippet = MessageSearch.snippet("cafe\u0301 now", listOf("cafe"))
        assertEquals("cafe\u0301", snippet.text.substring(snippet.marks.single()))
    }

    @Test
    fun `an emoji is never cut in half`() {
        val snippet = MessageSearch.snippet("\uD83D\uDE00".repeat(200) + "end", listOf("end"))
        val shown = snippet.text.removePrefix("…").removeSuffix("…")
        assertFalse(shown.first().isLowSurrogate())
        assertFalse(shown.last().isHighSurrogate())
    }

    @Test
    fun `a jump is taken once, by its own chat, for ten seconds`() {
        val hit = MessageHit(friend, "tx", null, false, 0L, MessageSnippet("hi", emptyList()))
        MessageJumpRoute.set(hit, nowMs = 1_000)
        assertNull(MessageJumpRoute.take(nowMs = 1_100) { it == group })
        assertEquals("tx", MessageJumpRoute.take(nowMs = 1_200) { it == friend })
        assertNull(MessageJumpRoute.take(nowMs = 1_300) { it == friend })
        MessageJumpRoute.set(hit, nowMs = 1_000)
        assertNull(MessageJumpRoute.take(nowMs = 1_000 + MessageJumpRoute.VALID_FOR_MS) { it == friend })
    }

    @Test
    fun `waiting ends when it's ready, or in time`() = runBlocking {
        var asked = 0
        assertTrue(MessageJumpRoute.wait(1_000) { ++asked == 3 })
        assertFalse(MessageJumpRoute.wait(0) { false })
    }
}
