package com.kachat.app.services.covenants

import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionResponse
import com.kachat.app.ui.screens.covenants.SendFixedRecipient
import com.kachat.app.ui.screens.covenants.sendFixedRecipientLeast
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1e8a5e22: the gift request countdown, the waiting request per account, the pot's history read, the take-back ledger
 *  and the request pot's least (audit 2026-12-06 M3, M5, M11, L3, L8). */
class GiftRequest1e8aTest {
    private val pot = "kaspatest:pot"
    private val owner = "kaspatest:owner"

    @Test
    fun `the countdown reads minutes and seconds, rounded up, and nothing once it's being sent`() {
        assertNull(GiftRequestCountdown.clock(null, 1_000L))
        assertNull(GiftRequestCountdown.clock(1_000L, 1_000L))
        assertNull(GiftRequestCountdown.clock(500L, 1_000L))
        assertEquals("1:42", GiftRequestCountdown.clock(102_000L, 0L))
        assertEquals("0:01", GiftRequestCountdown.clock(1L, 0L))
        assertEquals("1:02", GiftRequestCountdown.clock(61_500L, 0L))
        assertEquals("10:00", GiftRequestCountdown.clock(600_000L, 0L))
    }

    @Test
    fun `a waiting request is kept per account, and another link's blocks a second within its day`() {
        assertEquals("kachat_gift_request_pending_v2_kaspa:qabc", GiftRequestAsker.pendingKey("kaspa:QABC"))
        assertEquals("kachat_gift_request_pending_v1", GiftRequestAsker.LEGACY_PENDING_KEY)
        val waiting = GiftRequestAsker.Pending("kaspa:qme", "kaspa:qyou", "hi", since = 1_000L)
        assertFalse(GiftRequestAsker.blocksAnother(null, "kaspa:qother", 2_000L))
        // the same link's is this one again
        assertFalse(GiftRequestAsker.blocksAnother(waiting, "kaspa:qyou", 2_000L))
        assertTrue(GiftRequestAsker.blocksAnother(waiting, "kaspa:qother", 2_000L))
        // past its day it no longer counts
        assertFalse(GiftRequestAsker.blocksAnother(waiting, "kaspa:qother", 1_000L + 86_400_000L))
    }

    @Test
    fun `a resumed request that can't be prepared stays only for what can pass`() {
        assertTrue(GiftRequestAsker.keepsPending(GiftRequestException(GiftRequestAsker.Failure.SIGNED_OUT)))
        assertTrue(GiftRequestAsker.keepsPending(GiftRequestException(GiftRequestAsker.Failure.ANOTHER_WAITING)))
        assertTrue(GiftRequestAsker.keepsPending(GiftRequestException(GiftRequestAsker.Failure.PHONE_RECORDS)))
        assertFalse(GiftRequestAsker.keepsPending(GiftRequestException(GiftRequestAsker.Failure.ALREADY_ASKED)))
        assertFalse(GiftRequestAsker.keepsPending(GiftRequestException(GiftRequestAsker.Failure.OWN_LINK)))
        assertFalse(GiftRequestAsker.keepsPending(IllegalStateException("too long")))
    }

    private fun ask(id: String, from: String = pot, accepted: Boolean? = null, script: String = "04030e3147aa") = TransactionResponse(
        transactionId = id,
        inputsOrNull = listOf(TransactionInput("p", 0, from, 10_000L, script)),
        outputs = emptyList(),
        // past 2010: an earlier one reads as not in a block yet, dated now (iOS 7d3fc478, audit 2026-12-07-2 M5)
        blockTime = 1_700_000_005_000L,
        payload = id,
        isAccepted = accepted,
    )

    @Test
    fun `a pot history read that failed part way adds nothing and isn't counted`() {
        val open: (String) -> GiftRequestNote? = { payload -> GiftRequestNote(a = "kaspatest:asker-$payload", m = "hi", d = "mark") }
        assertNull(GiftRequestManager.requestsIn(null, pot, owner, emptySet(), emptySet(), open))
        assertEquals(emptyList<GiftRequestManager.Request>(), GiftRequestManager.requestsIn(emptyList(), pot, owner, emptySet(), emptySet(), open))
        val found = GiftRequestManager.requestsIn(
            listOf(
                ask("a"),
                ask("known"),
                ask("deleted"),
                ask("rejected", accepted = false),
                ask("elsewhere", from = "kaspatest:other"),
                ask("takeout", script = "00"),
                ask("a"),
            ),
            pot, owner, known = setOf("known"), gone = setOf("deleted"), open = open,
        )
        assertEquals(listOf("a"), found?.map { it.id })
        assertEquals("kaspatest:asker-a", found?.single()?.address)
        assertEquals(1_700_000_005_000L, found?.single()?.at)
        // the owner's own note is never a request
        val own = GiftRequestManager.requestsIn(listOf(ask("b")), pot, owner, emptySet(), emptySet()) { GiftRequestNote(a = owner, m = "", d = "") }
        assertEquals(emptyList<GiftRequestManager.Request>(), own)
    }

    @Test
    fun `a take-back made here, or before the gift's end, is silent`() {
        var ledger = GiftLinkWatchRules.takenBackAdding(emptyList(), "ABC")
        assertEquals(listOf("abc"), ledger)
        assertEquals(ledger, GiftLinkWatchRules.takenBackAdding(ledger, "abc"))
        for (i in 0 until 150) ledger = GiftLinkWatchRules.takenBackAdding(ledger, "t$i")
        assertEquals(GiftLinkWatchRules.MAX_TAKEN_BACK, ledger.size)
        assertEquals("t149", ledger.last())
        assertTrue(GiftLinkWatchRules.takenBackByHand(listOf("abc"), "ABC", null, 0L))
        // before its end (with the clock's room): by hand
        assertTrue(GiftLinkWatchRules.takenBackByHand(emptyList(), "x", 1_000_000L, 1_000_000L - GiftLinkWatchRules.END_SLACK_MS - 1))
        // from its end on, the network brought it back: "Your gift has returned"
        assertFalse(GiftLinkWatchRules.takenBackByHand(emptyList(), "x", 1_000_000L, 1_000_000L - GiftLinkWatchRules.END_SLACK_MS))
        assertFalse(GiftLinkWatchRules.takenBackByHand(emptyList(), "x", null, 0L))
        assertFalse(GiftLinkWatchRules.takenBackByHand(emptyList(), null, null, 0L))
    }

    @Test
    fun `the push handler knows when each of its gifts ends`() {
        val ends = GiftLinkWatchRules.expiries(
            before = mapOf("kaspa:old" to 1L, "kaspa:gone" to 2L),
            given = listOf("KASPA:NEW" to 30L, "kaspa:unknown" to 40L),
            known = setOf("kaspa:old", "kaspa:new"),
        )
        assertEquals(mapOf("kaspa:old" to 1L, "kaspa:new" to 30L), ends)
    }

    @Test
    fun `only a waiting period and the request pot have a least, and the pot's takes requests`() {
        assertEquals(GiftRequestPot.LEAST + GiftRequestPot.MAX_FEE, sendFixedRecipientLeast(false, SendFixedRecipient.GIFT_REQUEST_POT))
        assertEquals(10_250_000L, sendFixedRecipientLeast(false, SendFixedRecipient.GIFT_REQUEST_POT))
        assertEquals(WaitingPeriod.MINIMUM_DEPOSIT_SOMPI, sendFixedRecipientLeast(false, SendFixedRecipient.WAITING_PERIOD))
        assertNull(sendFixedRecipientLeast(false, SendFixedRecipient.PERSON))
        assertNull(sendFixedRecipientLeast(false, null))
        assertEquals(com.kachat.app.services.invites.InviteContracts.LEAST_ADDED_SOMPI, sendFixedRecipientLeast(true, null))
    }
}
