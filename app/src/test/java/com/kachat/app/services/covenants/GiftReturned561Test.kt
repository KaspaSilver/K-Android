package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a `gift_opened` push says about a gift or an invite that came back (iOS 5f571d4d, 03fbc59c). */
class GiftReturned561Test {
    private val me = "kaspa:qme"
    private val pot = "kaspa:ppot"
    private val ends = 10_000_000L

    private fun news(
        isInvite: Boolean = false, ledger: List<String> = emptyList(), txId: String? = "tx", paid: List<Pair<String, Long>> = emptyList(),
        endsAt: Long? = ends, nowMs: Long = 0L,
    ) = GiftLinkWatchRules.pushNews(isInvite, ledger, txId, paid, pot, setOf(me), endsAt, nowMs)

    @Test
    fun `a gift this phone took back was returned, whatever its outputs or the time`() {
        assertEquals(GiftPushNews.GIFT_RETURNED, news(ledger = listOf("tx"), txId = "TX", paid = listOf("kaspa:qalice" to 5L)))
        assertEquals(GiftPushNews.GIFT_RETURNED, news(ledger = listOf("tx"), paid = listOf(me to 5L), nowMs = ends + 1))
    }

    @Test
    fun `a gift home before its end was returned by hand on another phone, after it nobody opened it`() {
        val home = listOf(me to 5L)
        assertEquals(GiftPushNews.GIFT_RETURNED, news(paid = home, nowMs = ends - GiftLinkWatchRules.END_SLACK_MS - 1))
        assertEquals(GiftPushNews.GIFT_RAN_OUT, news(paid = home, nowMs = ends - GiftLinkWatchRules.END_SLACK_MS))
        // no end known: as before, nobody opened it
        assertEquals(GiftPushNews.GIFT_RAN_OUT, news(paid = home, endsAt = null))
    }

    @Test
    fun `an invite back in the pot was canceled, or nobody opened it once its time is up`() {
        val potPaid = listOf(pot to 5L)
        assertEquals(GiftPushNews.INVITE_CANCELED, news(isInvite = true, paid = potPaid, nowMs = ends - 1))
        assertEquals(GiftPushNews.INVITE_RAN_OUT, news(isInvite = true, paid = potPaid, nowMs = ends))
        assertEquals(GiftPushNews.INVITE_CANCELED, news(isInvite = true, paid = potPaid, endsAt = null, nowMs = Long.MAX_VALUE))
        // sent back by this phone: the same words, from the ledger alone
        assertEquals(GiftPushNews.INVITE_CANCELED, news(isInvite = true, ledger = listOf("tx")))
        assertEquals(GiftPushNews.INVITE_RAN_OUT, news(isInvite = true, ledger = listOf("tx"), nowMs = ends + 1))
    }

    @Test
    fun `a gift paid to the pot and an invite paid home say nothing`() {
        assertEquals(GiftPushNews.SILENT, news(paid = listOf(pot to 5L)))
        assertEquals(GiftPushNews.SILENT, news(isInvite = true, paid = listOf(me to 5L)))
    }

    @Test
    fun `anyone else opened it, even with a small output to the giver`() {
        assertEquals(GiftPushNews.OPENED, news(paid = listOf("kaspa:qalice" to 5L)))
        assertEquals(GiftPushNews.OPENED, news(paid = listOf(me to 1L, "kaspa:qalice" to 5L)))
        assertEquals(GiftPushNews.OPENED, news(isInvite = true, txId = null))
    }

    @Test
    fun `an invite ends a little before its 30 days`() {
        // 25,920,000 DAA scores, ten a second: 30 days
        val life = GiftLinkWatchRules.inviteEndsAt(1_000L, 25_920_000L) - 1_000L
        assertEquals((30L * 86_400_000L * 98) / 100, life)
        assertFalse(GiftLinkWatchRules.inviteRanOut(null, Long.MAX_VALUE))
        assertTrue(GiftLinkWatchRules.inviteRanOut(5L, 5L))
    }
}
