package com.kachat.app.services

import com.kachat.app.R
import com.kachat.app.util.KaspaTransactionId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Editing a scheduled post (owner 2026-12-01; iOS 5d9bb760, audit 2026-12-01 H1, M5, L35). */
class KaPostsScheduledEditTest {

    private val script = "20" + "11".repeat(32) + "ac"

    private fun coin(txId: String, index: Int, amount: Long = 100_000_000L) = UtxoEntry(
        address = "kaspa:qtest",
        outpoint = Outpoint(transactionId = txId, index = index),
        utxoEntry = UtxoData(amount = amount, scriptPublicKey = ScriptPublicKey(script), blockDaaScore = 10, isCoinbase = false),
    )

    private fun entry(txId: String, previous: List<String>? = null) = KaPostScheduledEntry(
        txId = txId,
        text = "t",
        notBeforeMs = 0L,
        createdAtMs = 0L,
        spentOutpoints = emptyList(),
        transaction = RawTransaction(inputs = emptyList(), outputs = emptyList()),
        previousIds = previous,
    )

    // MARK: - H1: no version's id comes back

    @Test
    fun `allIds is this version and every earlier one`() {
        assertEquals(setOf("c"), entry("c").allIds)
        assertEquals(setOf("a", "b", "c"), entry("c", listOf("a", "b")).allIds)
    }

    @Test
    fun `the list of earlier versions goes on with each edit`() {
        assertEquals(listOf("a"), ScheduledPostEdits.previousIdsAfter("a", null))
        assertEquals(listOf("a", "b"), ScheduledPostEdits.previousIdsAfter("b", listOf("a")))
    }

    @Test
    fun `the same text on the same coins gives the same id, one more sompi another`() {
        val coins = listOf(coin("aa".repeat(32), 0))
        val payload = "hello".toByteArray()
        val first = KaspaTransactionId.compute(KaPostScheduledTxBuilder.payloadSelfSendSpendingAll(coins, payload, script))
        val again = KaspaTransactionId.compute(KaPostScheduledTxBuilder.payloadSelfSendSpendingAll(coins, payload, script))
        val bumped = KaspaTransactionId.compute(KaPostScheduledTxBuilder.payloadSelfSendSpendingAll(coins, payload, script, extraFeeSompi = 1))
        assertEquals(first, again)
        assertNotEquals(first, bumped)
    }

    @Test
    fun `a time-only edit after an undo never rebuilds an earlier version`() {
        val coins = listOf(coin("aa".repeat(32), 0))
        val payload = "hello".toByteArray()
        fun build(fee: Long) = KaPostScheduledTxBuilder.payloadSelfSendSpendingAll(coins, payload, script, fee)
        val a = KaspaTransactionId.compute(build(0))
        // A, then a time-only edit B, then another: B and A both taken, so the third is new.
        val b = KaspaTransactionId.compute(KaPostScheduledTxBuilder.firstUnusedVersion(setOf(a)) { build(it) }!!)
        assertNotEquals(a, b)
        val c = KaspaTransactionId.compute(KaPostScheduledTxBuilder.firstUnusedVersion(setOf(a, b)) { build(it) }!!)
        assertTrue(c != a && c != b)
    }

    @Test
    fun `the fee bump stops at the first unused id`() {
        val tried = mutableListOf<Long>()
        val tx = KaPostScheduledTxBuilder.firstUnusedVersion(
            avoidingIds = setOf("0", "1"),
            idOf = { it.gas.toString() },
        ) { fee ->
            tried += fee
            RawTransaction(inputs = emptyList(), outputs = emptyList(), gas = fee)
        }
        assertEquals(2L, tx?.gas)
        assertEquals(listOf(0L, 1L, 2L), tried)
    }

    @Test
    fun `an edit spends every original coin, in the original's order`() {
        val coins = listOf(coin("bb".repeat(32), 1), coin("aa".repeat(32), 0))
        val tx = KaPostScheduledTxBuilder.payloadSelfSendSpendingAll(coins, "x".toByteArray(), script)
        assertEquals(coins.map { it.outpoint }, tx.inputs.map { it.previousOutpoint })
        assertEquals(1, tx.outputs.size)
        val withExtra = KaPostScheduledTxBuilder.payloadSelfSendSpendingAll(coins, "x".toByteArray(), script, extraFeeSompi = 3)
        assertEquals(tx.outputs[0].amount - 3, withExtra.outputs[0].amount)
    }

    // MARK: - The original's coins

    @Test
    fun `the original's coins are found in its own order`() {
        val a = coin("aa".repeat(32), 0)
        val b = coin("bb".repeat(32), 2)
        val other = coin("cc".repeat(32), 0)
        val ordered = KaPostScheduledTxBuilder.orderedReusedCoins(
            listOf("${b.outpoint.transactionId}:2", "${a.outpoint.transactionId}:0"),
            listOf(other, a, b),
        )
        assertEquals(listOf(b, a), ordered)
    }

    @Test
    fun `a missing coin means the original has gone out`() {
        val a = coin("aa".repeat(32), 0)
        assertNull(KaPostScheduledTxBuilder.orderedReusedCoins(listOf("${a.outpoint.transactionId}:0", "dd:1"), listOf(a)))
        assertNull(KaPostScheduledTxBuilder.orderedReusedCoins(emptyList(), listOf(a)))
    }

    @Test
    fun `gone out when any coin it spends has left the address`() {
        val a = coin("aa".repeat(32), 0)
        val b = coin("bb".repeat(32), 1)
        val keys = listOf("${a.outpoint.transactionId}:0", "${b.outpoint.transactionId}:1")
        assertTrue(KaPostsScheduledStore.coinsStillUnspent(keys, listOf(a, b)))
        assertFalse(KaPostsScheduledStore.coinsStillUnspent(keys, listOf(a)))
    }

    // MARK: - M5: the edit window

    @Test
    fun `editable only while waiting, more than 2 minutes out, and not being saved`() {
        val now = 1_000_000L
        val scheduled = KaPostScheduledEntry.STATUS_SCHEDULED
        assertTrue(ScheduledPostEdits.canEdit(scheduled, now + 120_001L, now, saving = false))
        assertFalse(ScheduledPostEdits.canEdit(scheduled, now + 120_000L, now, saving = false))
        assertFalse(ScheduledPostEdits.canEdit(scheduled, now + 600_000L, now, saving = true))
        assertFalse(ScheduledPostEdits.canEdit(KaPostScheduledEntry.STATUS_SUBMITTED, now + 600_000L, now, saving = false))
    }

    // MARK: - L35: one banner key per action

    @Test
    fun `each action has its own banner line`() {
        assertEquals(R.string.posts_banner_liked, KaPostsNotificationPoller.headlineRes("vote", "upvote", false, false))
        assertEquals(R.string.posts_banner_disliked, KaPostsNotificationPoller.headlineRes("vote", "downvote", false, false))
        assertEquals(R.string.posts_banner_tipped_amount, KaPostsNotificationPoller.headlineRes("tip", null, true, true))
        assertEquals(R.string.posts_banner_tipped, KaPostsNotificationPoller.headlineRes("tip", null, true, false))
        assertEquals(R.string.posts_banner_reposted, KaPostsNotificationPoller.headlineRes("quote", null, true, false))
        assertEquals(R.string.posts_banner_quoted, KaPostsNotificationPoller.headlineRes("quote", null, false, false))
        assertEquals(R.string.posts_banner_followed, KaPostsNotificationPoller.headlineRes("follow", null, true, false))
        assertNotNull(KaPostsNotificationPoller.headlineRes("something-new", null, true, false))
        assertEquals(R.string.posts_banner_interacted, KaPostsNotificationPoller.headlineRes("something-new", null, true, false))
    }
}
