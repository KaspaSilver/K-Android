package com.kachat.app.services

import com.kachat.app.services.AddedBots.Rules
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which bots an account has in Chats (iOS 1e5ef6ca `AddedBots`). */
class AddedBotsTest {
    @Test
    fun `the first time, the ones pinned were wanted`() {
        assertEquals(emptyMap<String, Long>(), Rules.firstTime(emptyList()))
        assertEquals(mapOf("kaspa:bot" to 0L), Rules.firstTime(listOf("c:kaspa:friend", "b:kaspa:BOT", "b:", "g:group")))
    }

    @Test
    fun `adding keeps when it was first added, removing takes any case`() {
        val added = Rules.added(emptyMap(), "kaspa:BOT", 5L)
        assertEquals(mapOf("kaspa:bot" to 5L), added)
        assertEquals(added, Rules.added(added, "kaspa:bot", 9L))
        assertEquals(emptyMap<String, Long>(), Rules.removed(added, "KASPA:bot"))
    }

    @Test
    fun `a bot with messages counts as added, never one deleted`() {
        assertEquals(
            listOf("b2"),
            Rules.missing(mapOf("b1" to 0L), withMessages = listOf("B1", "B2", "b2", "b3"), isDeleted = setOf("b3")),
        )
    }

    @Test
    fun `an empty list stays an empty list, not a first time`() {
        val bots = mapOf("kaspa:a" to 0L, "kaspa:b" to 1_700_000_000_000L)
        assertEquals(bots, Rules.decode(Rules.encode(bots)))
        assertEquals("", Rules.encode(emptyMap()))
        assertEquals(emptyMap<String, Long>(), Rules.decode(""))
    }

    @Test
    fun `each account has its own`() {
        assertEquals("kachat_added_bots_v1_kaspa:me", AddedBots.key("kaspa:ME"))
    }
}
