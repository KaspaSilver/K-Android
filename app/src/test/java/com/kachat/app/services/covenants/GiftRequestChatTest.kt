package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A gift request as a message in a chat (iOS cbf88b2d `GiftRequestChat`): its row ids, kept per account, and its card. */
class GiftRequestChatTest {
    private val me = "kaspa:qme"
    private val owner = "kaspa:qyou"

    private fun request(id: String, address: String, at: Long, answer: GiftRequestManager.Request.Answer = GiftRequestManager.Request.Answer.Waiting) =
        GiftRequestManager.Request(id = id, address = address, message = "hi", mark = "m", at = at, answer = answer)

    private fun card(
        txId: String,
        isOutgoing: Boolean,
        ids: Set<String>,
        phase: GiftRequestCountdown.Phase? = null,
        countdownAccount: String? = null,
        countdownRowId: String? = null,
        failures: Map<String, String> = emptyMap(),
        requests: List<GiftRequestManager.Request> = emptyList(),
        laterRow: String? = null,
    ) = GiftRequestChat.card(txId, isOutgoing, ids, me, phase, countdownAccount, countdownRowId, failures, requests, laterRow)

    @Test
    fun `the asker's row id is the iPhone's`() {
        // SHA-256 of "kachat-giftask-row:<account>:<owner>:<message>", addresses lowercase, the message as it is
        val id = GiftRequestChat.askId(account = "KASPA:QME", owner = "kaspa:QYOU", message = "hi 👋")
        assertEquals("a492de499dcbdeee2119e2d0722a99fed9973a0818c5343ffcb0ceff33bf2218", id)
        assertEquals(id, GiftRequestChat.askId(me, owner, "hi 👋"))
        assertTrue(id != GiftRequestChat.askId(me, owner, "hi"))
    }

    @Test
    fun `rows are kept per account, as the iPhone keys them`() {
        assertEquals("kachat_gift_request_rows_v1_kaspa:qme", GiftRequestChat.key("KASPA:QME"))
        assertEquals("kachat_gift_request_rows_failed_v1_kaspa:qme", GiftRequestChat.failedKey("Kaspa:QMe"))
        val ids = listOf("bb", "aa", "cc")
        assertEquals(ids, GiftRequestChat.decodeIds(GiftRequestChat.encodeIds(ids)).toList())
        assertEquals(setOf("ab"), GiftRequestChat.decodeIds("[\"AB\"]"))
        assertEquals(emptySet<String>(), GiftRequestChat.decodeIds("broken"))
        assertEquals(emptySet<String>(), GiftRequestChat.decodeIds(null))
        val failures = mapOf("aa" to "This link isn't accepting requests right now.", "bb" to "\"quoted\"")
        assertEquals(failures, GiftRequestChat.decodeFailures(GiftRequestChat.encodeFailures(failures)))
        assertEquals(emptyMap<String, String>(), GiftRequestChat.decodeFailures("[]"))
    }

    @Test
    fun `any other message has no card`() {
        assertNull(card("aa", isOutgoing = false, ids = setOf("bb")))
        assertNull(card("aa", isOutgoing = true, ids = emptySet()))
    }

    @Test
    fun `your own counts down to its turn, then reads as asked or says why not`() {
        val row = GiftRequestChat.askId(me, owner, "hi")
        val ids = setOf(row)
        assertEquals(GiftRequestChat.Card.Sending(5_000L), card(row, true, ids, GiftRequestCountdown.Phase.Waiting(5_000L), me, row))
        assertEquals(GiftRequestChat.Card.Sending(null), card(row.uppercase(), true, ids, GiftRequestCountdown.Phase.Waiting(null), me, row))
        assertEquals(GiftRequestChat.Card.Asked, card(row, true, ids, GiftRequestCountdown.Phase.Sent, me, row))
        assertEquals(GiftRequestChat.Card.Later, card(row, true, ids, GiftRequestCountdown.Phase.Later, me, row))
        assertEquals(GiftRequestChat.Card.Failed("no"), card(row, true, ids, GiftRequestCountdown.Phase.Failed("no"), me, row))
        // another account's countdown, or another row's: this one's own record
        assertEquals(GiftRequestChat.Card.Asked, card(row, true, ids, GiftRequestCountdown.Phase.Waiting(5_000L), "kaspa:qother", row))
        assertEquals(GiftRequestChat.Card.Asked, card(row, true, ids, GiftRequestCountdown.Phase.Waiting(5_000L), me, "other"))
        assertEquals(GiftRequestChat.Card.Failed("closed"), card(row, true, ids, null, null, null, failures = mapOf(row to "closed")))
        assertEquals(GiftRequestChat.Card.Asked, card(row, true, ids))
        // kept for the next time K opens: never "Sent" before it went (iOS bf7867f7, audit 2026-12-07 M6)
        assertEquals(GiftRequestChat.Card.Later, card(row, true, ids, laterRow = row.uppercase()))
        assertEquals(GiftRequestChat.Card.Asked, card(row, true, ids, laterRow = "other"))
        // why it can't go comes first
        assertEquals(GiftRequestChat.Card.Failed("closed"), card(row, true, ids, failures = mapOf(row to "closed"), laterRow = row))
        // the countdown on its way, before either
        assertEquals(GiftRequestChat.Card.Sending(5L), card(row, true, ids, GiftRequestCountdown.Phase.Waiting(5L), me, row, laterRow = row))
    }

    @Test
    fun `theirs follows its answer`() {
        val ids = setOf("aa", "bb", "cc", "dd")
        val requests = listOf(
            request("AA", "kaspa:qa", 1L),
            request("bb", "kaspa:qa", 2L, GiftRequestManager.Request.Answer.Gifted(5L, "t")),
            request("cc", "kaspa:qa", 3L, GiftRequestManager.Request.Answer.Ignored),
        )
        assertEquals(GiftRequestChat.Card.Waiting(GiftRequestChat.Facts()), card("aa", false, ids, requests = requests))
        assertEquals(GiftRequestChat.Card.Gifted(5L), card("bb", false, ids, requests = requests))
        assertEquals(GiftRequestChat.Card.Ignored, card("cc", false, ids, requests = requests))
        // deleted from the list: still waiting, as the iPhone shows it
        assertEquals(GiftRequestChat.Card.Waiting(GiftRequestChat.Facts()), card("dd", false, ids, requests = requests))
        // what's known of who asked, on the card (iOS bf7867f7, audit 2026-12-07 M5)
        val known = listOf(request("aa", "kaspa:qa", 1L).copy(username = "al", isNewAccount = true, askedBefore = true))
        assertEquals(GiftRequestChat.Card.Waiting(GiftRequestChat.Facts("al", true, true)), card("aa", false, ids, requests = known))
    }

    @Test
    fun `the card's line says what's known of who asked`() {
        fun line(facts: GiftRequestChat.Facts) = GiftRequestChat.factsLine(facts, "New Account", "Asked Before") { it }
        assertEquals("New Account · @al · Asked Before", line(GiftRequestChat.Facts("al", true, true)))
        assertEquals("@al", line(GiftRequestChat.Facts("al", false, false)))
        assertEquals("", line(GiftRequestChat.Facts(null, null, false)))
        assertEquals("", line(GiftRequestChat.Facts("", null, false)))
        assertEquals("New Account", line(GiftRequestChat.Facts(null, true, false)))
    }

    @Test
    fun `gifted only for the request send a gift opened, from that person, once a transaction went out`() {
        val requests = listOf(
            request("a", "kaspa:qa", 1L),
            request("b", "kaspa:qa", 3L),
            request("c", "kaspa:qa", 5L, GiftRequestManager.Request.Answer.Ignored),
            request("d", "kaspa:qb", 9L),
        )
        // iOS bf7867f7, audit 2026-12-07 M8: not any payment to them, and not a deferred one
        assertEquals("a", GiftRequestChat.giftedRequest(requests, "A", "KASPA:QA", "tx")?.id)
        assertNull(GiftRequestChat.giftedRequest(requests, null, "kaspa:qa", "tx"))
        assertNull(GiftRequestChat.giftedRequest(requests, "a", "kaspa:qa", null))
        assertNull(GiftRequestChat.giftedRequest(requests, "a", "kaspa:qa", ""))
        // paid to someone else (a chat swapped in place)
        assertNull(GiftRequestChat.giftedRequest(requests, "a", "kaspa:qb", "tx"))
        // answered already
        assertNull(GiftRequestChat.giftedRequest(requests, "c", "kaspa:qa", "tx"))
    }

    @Test
    fun `the row's clock`() {
        assertEquals("1:42", GiftRequestCountdown.clock(102_000L, 0L))
        assertNull(GiftRequestCountdown.clock(null, 0L))
        assertEquals(GiftRequestManager.BELL_PREFIX + "x", "giftask-x")
    }
}
