package com.kachat.app.ui.screens

import com.kachat.app.models.ContactEntity
import com.kachat.app.models.Conversation
import com.kachat.app.models.KaChatBot
import com.kachat.app.models.MessageEntity
import com.kachat.app.services.publicchats.PublicChatLink
import com.kachat.app.viewmodels.ChatViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

/** Chats' one filtered list, its pins and bots, and the room invite (iOS db9dc228, d05a5386). */
class ChatsListFilterTest {
    private fun entry(bot: KaChatBot, lastAt: Long?) = ChatViewModel.BotEntry(
        bot,
        lastAt?.let { at ->
            Conversation(
                contact = ContactEntity(id = bot.address, walletAddress = "kaspa:me", alias = bot.id, knsName = null, publicKeyHex = null),
                lastMessage = MessageEntity(
                    id = "m-${bot.id}", contactId = bot.address, walletAddress = "kaspa:me", type = "msg",
                    direction = "received", plaintextBody = "hi", encryptedPayload = "", amountSompi = 0, blockTimestamp = at,
                ),
                unreadCount = 0,
            )
        },
    )

    private val bots = KaChatBot.all

    @Test
    fun `each filter shows its own kinds, and All everything`() {
        fun shows(f: ChatsListFilter) = listOf(f.showsChats, f.showsGroups, f.showsRooms, f.showsBots)
        assertEquals(listOf(true, true, true, true), shows(ChatsListFilter.ALL))
        assertEquals(listOf(true, false, false, false), shows(ChatsListFilter.CHATS))
        assertEquals(listOf(false, true, false, false), shows(ChatsListFilter.GROUPS))
        assertEquals(listOf(false, false, true, false), shows(ChatsListFilter.PUBLIC_CHATS))
        assertEquals(listOf(false, false, false, true), shows(ChatsListFilter.BOTS))
    }

    @Test
    fun `message requests show above chats and above groups (iOS e36493c5)`() {
        assertEquals(
            listOf(ChatsListFilter.ALL, ChatsListFilter.CHATS, ChatsListFilter.GROUPS),
            ChatsListFilter.entries.filter { it.showsMessageRequests },
        )
    }

    @Test
    fun `at most eight pins, groups then rooms then chats and bots`() {
        val groups = (1..3).map { "group$it" }
        val rooms = listOf("kaspa", "gone", "report-bugs")
        val threads = listOf("c:a", "c:deleted", botPinId(bots[0]), "c:b", "c:c", "c:d")
        val pins = resolveChatPins(
            groupPins = groups, roomPins = rooms, threadPins = threads,
            groups = groups.toSet(), rooms = setOf("kaspa", "report-bugs"),
            threads = setOf("c:a", "c:b", "c:c", "c:d", botPinId(bots[0])),
        )
        assertEquals(groups, pins.groups)
        // a pin whose room or chat is gone takes no place
        assertEquals(listOf("kaspa", "report-bugs"), pins.rooms)
        assertEquals(listOf("c:a", botPinId(bots[0]), "c:b"), pins.threadIds)
        assertEquals(MAX_CHAT_PINS, pins.count)
    }

    @Test
    fun `Delete takes chats and groups, never your own chat or a bot`() {
        val picked = setOf("c:kaspa:me", "c:kaspa:friend", "g:group", "r:kaspa", botPinId(bots[0]))
        assertEquals(2, deletableThreadCount(picked, "kaspa:me"))
    }

    @Test
    fun `every bot is listed, latest activity first, the rest in their order`() {
        val entries = listOf(entry(bots[0], null), entry(bots[1], 10), entry(bots[2], null), entry(bots[3], 20))
        assertEquals(
            listOf(bots[3].id, bots[1].id, bots[0].id, bots[2].id),
            displayedBots(entries, "") { it.id }.map { it.bot.id },
        )
    }

    @Test
    fun `search matches the bot's name in any case`() {
        val entries = bots.map { entry(it, null) }
        assertEquals(listOf("price"), displayedBots(entries, " PRI ") { it.id }.map { it.bot.id })
        assertEquals(emptyList<String>(), displayedBots(entries, "nobody") { it.id }.map { it.bot.id })
    }

    @Test
    // iOS cbf88b2d: the room's link alone; its preview says "Join #room on K"
    fun `a room's share is its link alone`() {
        assertEquals("https://share.kdigitalfreedom.app/broadcast/kaspa", PublicChatLink.shareText("#kaspa"))
        assertEquals("https://share.kdigitalfreedom.app/broadcast/kaspa", PublicChatLink.shareText("kaspa"))
    }
}
