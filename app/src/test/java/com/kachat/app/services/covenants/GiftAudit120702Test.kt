package com.kachat.app.services.covenants

import com.kachat.app.repository.ChatRequestState
import com.kachat.app.repository.ChatRequestStore
import com.kachat.app.services.PushRegistrationManager
import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionOutput
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.publicchats.PublicChatLink
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.DockLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478, the second audit of 2026-12-07 (gift requests, gift and invite notes, Message Requests, routes). */
class GiftAudit120702Test {
    private val t = 1_700_000_000_000L

    private fun hex(text: String) = text.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    @Test
    fun `M5 a 0 block time is now, never 1970`() {
        assertEquals(t, GiftRequestGifts.whenMs(t, null, now = 5L))
        assertEquals(t, GiftRequestGifts.whenMs(0L, t, now = 5L))
        assertEquals(t + 1, GiftRequestGifts.whenMs(0L, 0L, now = t + 1))
        assertEquals(t + 1, GiftRequestGifts.whenMs(null, null, now = t + 1))
    }

    @Test
    fun `M8 only a plain payment or K's own payment answers a request`() {
        assertTrue(GiftRequestGifts.isPlainPayment(null))
        assertTrue(GiftRequestGifts.isPlainPayment(""))
        assertTrue(GiftRequestGifts.isPlainPayment(hex("kchat:1:pay:abcdef0123456789")))
        assertTrue(GiftRequestGifts.isPlainPayment(hex("ciph_msg:1:pay:xyz")))
        assertTrue(GiftRequestGifts.isPlainPayment(hex("ciph_msg:pay:xyz")))
        assertFalse(GiftRequestGifts.isPlainPayment(hex("kchat:1:comm:hello there")))
        assertFalse(GiftRequestGifts.isPlainPayment(hex("ciph_msg:1:handshake:x")))
        assertFalse(GiftRequestGifts.isPlainPayment("zz"))
        val asker = "kaspa:asker"
        fun tx(id: String, payload: String?) = TransactionResponse(
            transactionId = id,
            inputsOrNull = listOf(TransactionInput("00", 0, "kaspa:mine", 2_000L, "")),
            outputs = listOf(TransactionOutput(amount = 1_000L, scriptPublicKey = "", scriptPublicKeyAddress = asker)),
            blockTime = t,
            payload = payload,
            isAccepted = true,
        )
        val payments = GiftRequestGifts.payments(
            listOf(tx("plain", null), tx("message", hex("kchat:1:comm:hi")), tx("pay", hex("kchat:1:pay:note"))),
            asker, setOf("kaspa:mine"), emptySet(),
        )
        assertEquals(setOf("plain", "pay"), payments.map { it.txId }.toSet())
    }

    @Test
    fun `L9 askers with a username first, the rest in turn`() {
        fun request(id: String, address: String, username: String? = null) =
            GiftRequestManager.Request(id = id, address = address, message = "", mark = "", at = t, username = username)
        val requests = (1..12).map { request("s$it", "kaspa:spam$it") } + request("n", "kaspa:named", "alice")
        val first = GiftRequestGifts.peopleToCheck(requests, t + 1, turn = 0)
        assertEquals("kaspa:named", first.first())
        assertEquals(GiftRequestGifts.MOST_PEOPLE, first.size)
        assertEquals("kaspa:spam1", first[1])
        // the next scan starts further on, and wraps round
        val next = GiftRequestGifts.peopleToCheck(requests, t + 1, turn = 10)
        assertEquals("kaspa:named", next.first())
        assertEquals("kaspa:spam11", next[1])
        assertEquals("kaspa:spam12", next[2])
        assertEquals("kaspa:spam1", next[3])
    }

    @Test
    fun `L12 every try is kept, and any of them found counts`() {
        val pending = GiftRequestAsker.Pending("kaspa:me", "kaspa:you", "hi", since = 1_000L, sentId = "BBB", tried = listOf("aaa"))
        val back = GiftRequestAsker.decodePending(GiftRequestAsker.encodePending(pending))
        assertEquals(pending, back)
        assertEquals(listOf("aaa", "bbb"), back?.allTried)
        // saved before tries were kept: the last one alone
        val old = """{"account":"kaspa:me","owner":"kaspa:you","message":"hi","since":1000,"sentId":"ccc"}"""
        assertEquals(listOf("ccc"), GiftRequestAsker.decodePending(old)?.allTried)
        val tried = setOf("aaa", "bbb")
        assertEquals(GiftRequestAsker.WentOut.Went("aaa"), GiftRequestAsker.wentOutAmong(listOf("AAA"), null, tried))
        assertEquals(GiftRequestAsker.WentOut.Went("bbb"), GiftRequestAsker.wentOutAmong(null, listOf("x", "bbb"), tried))
        assertEquals(GiftRequestAsker.WentOut.Unknown, GiftRequestAsker.wentOutAmong(listOf("x"), null, tried))
        assertEquals(GiftRequestAsker.WentOut.NotOut, GiftRequestAsker.wentOutAmong(listOf("x"), listOf("y"), tried))
    }

    @Test
    fun `M2 a chat of only K's own rows is a request whatever its date`() {
        val ids = setOf("r1", "n1")
        assertTrue(GiftRequestChat.isOnlyLocalRows(listOf("R1"), ids))
        assertTrue(GiftRequestChat.isOnlyLocalRows(listOf("r1", "n1"), ids))
        assertFalse(GiftRequestChat.isOnlyLocalRows(listOf("r1", "theirs"), ids))
        assertFalse(GiftRequestChat.isOnlyLocalRows(emptyList(), ids))
        assertFalse(GiftRequestChat.isOnlyLocalRows(listOf("r1"), emptySet()))
        val state = ChatRequestState(startedAt = t)
        // dated before this phone's start (a restore): an ordinary chat by its dates, a request as only K's rows
        assertFalse(ChatRequestStore.isMessageRequest("kaspa:them", t - 10, "kaspa:me", state, t - 5, anySent = false))
        assertTrue(ChatRequestStore.isMessageRequest("kaspa:them", t - 10, "kaspa:me", state, t - 5, anySent = false, onlyLocalRows = true))
        // accepted, written to or blocked still aren't
        assertFalse(ChatRequestStore.isMessageRequest("kaspa:them", t - 10, "kaspa:me", state.copy(accepted = setOf("kaspa:them")), t - 5, false, onlyLocalRows = true))
        assertFalse(ChatRequestStore.isMessageRequest("kaspa:them", t - 10, "kaspa:me", state, t - 5, anySent = true, onlyLocalRows = true))
        assertFalse(ChatRequestStore.isMessageRequest("kaspa:them", t - 10, "kaspa:me", state.copy(blocked = setOf("kaspa:them")), t - 5, false, onlyLocalRows = true))
    }

    @Test
    fun `M2 opener notes only for openings of the last week`() {
        val week = 7 * 86_400_000L
        assertTrue(GiftLinkWatchRules.notesOpener(t, t + week - 1))
        assertFalse(GiftLinkWatchRules.notesOpener(t, t + week))
    }

    @Test
    fun `M1 the opener is the largest output going neither back nor home`() {
        val paid = listOf("kaspa:link" to 9_000L, "kaspa:me" to 8_000L, "kaspa:opener" to 5_000L, "kaspa:dust" to 10L)
        assertEquals("kaspa:opener", GiftLinkWatchRules.openerInPush(paid, "KASPA:LINK", setOf("kaspa:me")))
        assertNull(GiftLinkWatchRules.openerInPush(listOf("kaspa:link" to 1L), "kaspa:link", emptySet()))
        assertEquals(30, GiftLinkWatchRules.OPENER_CHAT_TRIES)
        assertNull(GiftOpenedChatRoute.target(null, null))
        assertEquals(GiftOpenedChatRoute.Target("a".repeat(64), null), GiftOpenedChatRoute.target("a".repeat(64), null))
        assertNull(GiftOpenedChatRoute.opener("not an address"))
    }

    @Test
    fun `L3 a running follow starts over, never cancelled, and a fresh gift starts none`() {
        val count = GiftLinkWatchRules.FOLLOW_WAITS_S.size
        assertEquals(1, GiftLinkWatchRules.nextFollowStep(0, restarted = false, count = count, bumpedDuringRead = false))
        assertEquals(1, GiftLinkWatchRules.nextFollowStep(5, restarted = true, count = count, bumpedDuringRead = false))
        assertEquals(count, GiftLinkWatchRules.nextFollowStep(count - 1, restarted = false, count = count, bumpedDuringRead = false))
        assertEquals(1, GiftLinkWatchRules.nextFollowStep(count - 1, restarted = false, count = count, bumpedDuringRead = true))
        assertFalse(GiftLinkWatchRules.fundedLongEnough(t, t + 179_999L))
        assertTrue(GiftLinkWatchRules.fundedLongEnough(t, t + 180_000L))
        assertEquals(listOf(6L, 20L, 60L), GiftLinkWatchRules.AFTER_SPEND_READS_S)
    }

    @Test
    fun `L4 the notes' redating runs once per account`() {
        assertEquals("kachat_gift_notes_redated_v1_kaspa:qabc", GiftRequestChat.redatedKey("kaspa:QABC"))
    }

    @Test
    fun `L15 a new section stays off for someone with at most one old section on`() {
        val hub = listOf(AppTab.PORTFOLIO, AppTab.GAMES, AppTab.EXPLORER, AppTab.COVENANTS)
        val known = setOf(AppTab.PORTFOLIO, AppTab.GAMES, AppTab.EXPLORER)
        // one old section on: the new one waits, off
        assertEquals(
            setOf(AppTab.GAMES, AppTab.EXPLORER, AppTab.COVENANTS),
            DockLayout.withNewSectionsOff(hub, setOf(AppTab.GAMES, AppTab.EXPLORER), known),
        )
        // two on, or nothing switched off: it lands in the Hub
        assertEquals(setOf(AppTab.EXPLORER), DockLayout.withNewSectionsOff(hub, setOf(AppTab.EXPLORER), known))
        assertEquals(emptySet<AppTab>(), DockLayout.withNewSectionsOff(hub, emptySet(), known))
        // every old one off: the new one stays on, so Kaspa Hub isn't left with nothing
        val allOff = setOf(AppTab.PORTFOLIO, AppTab.GAMES, AppTab.EXPLORER)
        assertEquals(allOff, DockLayout.withNewSectionsOff(hub, allOff, known))
        // nothing new
        assertEquals(setOf(AppTab.GAMES), DockLayout.withNewSectionsOff(hub, setOf(AppTab.GAMES), hub.toSet()))
    }

    @Test
    fun `L17 only a refusal backs the push registration off`() {
        assertTrue(PushRegistrationManager.backsOff(failedForWantOfNetwork = false))
        assertFalse(PushRegistrationManager.backsOff(failedForWantOfNetwork = true))
    }

    @Test
    fun `L24 the machinery rooms are never joined by name or link`() {
        for (room in listOf("chess-arena", "chess-bots", "kplay-arcade")) {
            assertTrue(room, PublicChatLink.isReservedRoom(room))
            assertNull(room, PublicChatLink.normalizeAndValidateChannel(room))
            assertNull(room, PublicChatLink.normalizeAndValidateChannel("#$room"))
        }
        assertFalse(PublicChatLink.isReservedRoom("kaspa"))
        assertEquals("kaspa", PublicChatLink.normalizeAndValidateChannel("kaspa"))
    }
}
