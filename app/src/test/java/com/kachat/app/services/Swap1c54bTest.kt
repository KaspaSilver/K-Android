package com.kachat.app.services

import com.kachat.app.R
import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.SwapOutcomes.DepositAction
import com.kachat.app.services.SwapOutcomes.QuoteStatus
import com.kachat.app.services.SwapOutcomes.TransactionOutcome
import com.kachat.app.services.tokens.CardBuy
import com.kachat.app.services.tokens.CardBuyTracker
import com.kachat.app.services.tokens.KusdtTransfer
import com.kachat.app.services.tokens.TokenWallet
import com.kachat.app.services.tokens.TrestlyTarget
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Swap's failure handling as iPhone 1c54aa68 has it: a deposit or trade is "not sent" only on a node's word (the
 *  first of up to three nodes to answer) that every coin it spent is still unspent, those coins read from the first
 *  mempool copy a node gives; quotes retry and back off; ChangeNOW and Trestly speak K's sentences. */
class Swap1c54bTest {
    private val txA = "a".repeat(64)
    private val txB = "b".repeat(64)

    private fun outcome(status: Int?, readable: Boolean = true, accepted: Boolean = false, mempool: Boolean? = false) =
        runBlocking { SwapOutcomes.transactionOutcome(status, readable, accepted) { mempool } }

    @Test fun `REST accepted is accepted`() {
        assertEquals(TransactionOutcome.ACCEPTED, outcome(200, accepted = true, mempool = true))
    }

    @Test fun `REST not accepted or not found counts only when no mempool holds it`() {
        assertEquals(TransactionOutcome.NOT_ACCEPTED, outcome(200, accepted = false, mempool = false))
        assertEquals(TransactionOutcome.NOT_ACCEPTED, outcome(404, mempool = false))
        assertEquals(TransactionOutcome.UNKNOWN, outcome(404, mempool = true))
        // no node could say
        assertEquals(TransactionOutcome.UNKNOWN, outcome(404, mempool = null))
    }

    @Test fun `no answer an unreadable body or another status is unknown`() {
        assertEquals(TransactionOutcome.UNKNOWN, outcome(null))
        assertEquals(TransactionOutcome.UNKNOWN, outcome(200, readable = false))
        assertEquals(TransactionOutcome.UNKNOWN, outcome(500))
        assertEquals(TransactionOutcome.UNKNOWN, outcome(429))
    }

    private fun proven(base: TransactionOutcome, spent: List<String>?, address: String?, node: Boolean?) =
        runBlocking { SwapOutcomes.proven(base, spent, address) { _, _ -> node } }

    @Test fun `not accepted needs a node listing every coin unspent`() {
        val spent = listOf("$txA:0", "$txB:1")
        assertEquals(TransactionOutcome.NOT_ACCEPTED, proven(TransactionOutcome.NOT_ACCEPTED, spent, "kaspa:q", true))
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.NOT_ACCEPTED, spent, "kaspa:q", false))
        // REST only, or nothing answered
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.NOT_ACCEPTED, spent, "kaspa:q", null))
        // coins never read, or no address: never offered again by itself
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.NOT_ACCEPTED, null, "kaspa:q", true))
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.NOT_ACCEPTED, emptyList(), "kaspa:q", true))
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.NOT_ACCEPTED, spent, null, true))
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.NOT_ACCEPTED, spent, "", true))
    }

    @Test fun `accepted and unknown pass through without asking a node`() {
        var asked = false
        val result = runBlocking {
            SwapOutcomes.proven(TransactionOutcome.ACCEPTED, null, null) { _, _ -> asked = true; true }
        }
        assertEquals(TransactionOutcome.ACCEPTED, result)
        assertEquals(TransactionOutcome.UNKNOWN, proven(TransactionOutcome.UNKNOWN, listOf("$txA:0"), "kaspa:q", true))
        assertFalse(asked)
    }

    @Test fun `the coins check takes the first of up to three nodes to answer`() = runBlocking {
        // iPhone's `nodeListsUnspent` reads through `readUtxos`: a node that fails is the next one's turn
        val listed = NodeAsks.readFromNodes(listOf("down", "up", "spare"), { true }, { 0L }) { node, _ ->
            if (node == "down") throw java.io.IOException("down")
            setOf("$txA:0", "$txB:1")
        }
        assertEquals(true, SwapOutcomes.listsEvery(listOf("$txA:0", "$txB:1"), listed))
        // no node answered: no node's word, never "not sent"
        val none = NodeAsks.readFromNodes(listOf("a", "b", "c", "d"), { true }, { 0L }) { _, _ -> throw java.io.IOException("down") }
        assertNull(SwapOutcomes.listsEvery(listOf("$txA:0"), none))
    }

    @Test fun `a deposit's coins come from the first mempool copy any node gives, as given`() = runBlocking {
        // iPhone's `getMempoolEntry` takes the first copy found, with no check of its id
        val copy = NodeAsks.firstAnswer<List<String>>(listOf({ null }, { listOf("$txB:0") }))
        assertEquals(listOf("$txB:0"), copy)
    }

    @Test fun `a node list must hold every spent coin`() {
        val listed = setOf("${txA.uppercase()}:0", "$txB:1")
        assertEquals(true, SwapOutcomes.listsEvery(listOf("$txA:0", "$txB:1"), listed))
        assertEquals(false, SwapOutcomes.listsEvery(listOf("$txA:0", "$txB:2"), listed))
        assertNull(SwapOutcomes.listsEvery(listOf("$txA:0"), null))
        assertNull(SwapOutcomes.listsEvery(emptyList(), listed))
    }

    @Test fun `a deposit is offered again only once proven not sent after the grace period`() {
        val sent = 1_000_000L
        val grace = SwapOutcomes.UNCONFIRMED_DEPOSIT_GRACE_MS
        assertEquals(DepositAction.CLEAR, SwapOutcomes.depositAction(TransactionOutcome.ACCEPTED, sent, sent))
        assertEquals(DepositAction.WAIT, SwapOutcomes.depositAction(TransactionOutcome.NOT_ACCEPTED, sent, sent + grace - 1))
        assertEquals(DepositAction.OFFER_AGAIN, SwapOutcomes.depositAction(TransactionOutcome.NOT_ACCEPTED, sent, sent + grace))
        assertEquals(DepositAction.WAIT, SwapOutcomes.depositAction(TransactionOutcome.UNKNOWN, sent, sent + 100 * grace))
    }

    private fun changeNowSwap(status: String = "waiting", sent: String? = txA) = SwapTransaction(
        id = "cn1", fromTicker = "kas", fromNetwork = "kas", toTicker = "usdc", toNetwork = "matic",
        fromAmount = "100", toAmount = "5", payinAddress = "kaspa:qpay", payoutAddress = "0xabc",
        status = status, createdAtMillis = 0L, kasSendTxId = sent,
    )

    @Test fun `offering again forgets only the same send while ChangeNOW still waits`() {
        assertNull(SwapOutcomes.depositOfferedAgain(changeNowSwap(), txA).kasSendTxId)
        assertNull(SwapOutcomes.depositOfferedAgain(changeNowSwap(status = "new"), txA).kasSendTxId)
        // another send since, or ChangeNOW saw a deposit: kept
        assertEquals(txB, SwapOutcomes.depositOfferedAgain(changeNowSwap(sent = txB), txA).kasSendTxId)
        assertEquals(txA, SwapOutcomes.depositOfferedAgain(changeNowSwap(status = "confirming"), txA).kasSendTxId)
        assertTrue(SwapOutcomes.waitsForDeposit("Waiting"))
        assertFalse(SwapOutcomes.waitsForDeposit("exchanging"))
    }

    private fun trade(id: String, status: String, createdAt: Long = 0L) =
        SwapService.kusdtSwapTransaction(id, true, 100_000_000L, 1_000_000L, "kaspa:qfrom", confirmed = status == "finished", createdAtMillis = createdAt)
            .copy(status = status)

    @Test fun `a kUSDT trade is stuck only while Sending more than an hour`() {
        val hour = SwapOutcomes.STUCK_TRESTLY_MS
        assertTrue(SwapOutcomes.isStuckTrestly(trade(txA, "sending"), hour + 1))
        assertFalse(SwapOutcomes.isStuckTrestly(trade(txA, "sending"), hour))
        assertFalse(SwapOutcomes.isStuckTrestly(trade(txA, "finished"), 10 * hour))
        assertFalse(SwapOutcomes.isStuckTrestly(changeNowSwap(status = "sending"), 10 * hour))
        assertEquals("finished", SwapOutcomes.stuckStatus(TransactionOutcome.ACCEPTED))
        assertEquals("failed", SwapOutcomes.stuckStatus(TransactionOutcome.NOT_ACCEPTED))
        assertNull(SwapOutcomes.stuckStatus(TransactionOutcome.UNKNOWN))
    }

    @Test fun `trade coins are kept only for trades still Sending`() {
        val history = listOf(trade(txA, "sending"), trade(txB, "finished"))
        val kept = SwapOutcomes.trestlyInputsKept(mapOf(txB to listOf("x:0")), history, txA, listOf("${"C".repeat(64)}:1"))
        assertEquals(mapOf(txA to listOf("${"c".repeat(64)}:1")), kept)
        // nothing spent: nothing noted
        assertEquals(emptyMap<String, List<String>>(), SwapOutcomes.trestlyInputsKept(emptyMap(), history, txA, emptyList()))
        // a trade not Sending gets none
        assertEquals(emptyMap<String, List<String>>(), SwapOutcomes.trestlyInputsKept(emptyMap(), history, txB, listOf("y:0")))
    }

    @Test fun `ChangeNOW answers become K's sentences`() {
        assertEquals(R.string.a1c54b_swap_cn_too_many, SwapOutcomes.changeNowSentence(429, ""))
        assertEquals(R.string.a1c54b_swap_cn_too_many, SwapOutcomes.changeNowSentence(400, """{"error":"rate_limit_exceeded"}"""))
        assertEquals(R.string.a1c54b_swap_cn_down, SwapOutcomes.changeNowSentence(503, "<html>"))
        assertEquals(R.string.a1c54b_swap_cn_pair, SwapOutcomes.changeNowSentence(400, """{"error":"pair_is_inactive"}"""))
        assertEquals(R.string.a1c54b_swap_cn_amount, SwapOutcomes.changeNowSentence(400, """{"error":"deposit_too_small"}"""))
        assertEquals(R.string.a1c54b_swap_cn_amount, SwapOutcomes.changeNowSentence(400, """{"error":"out_of_range"}"""))
        assertEquals(R.string.a1c54b_swap_cn_address, SwapOutcomes.changeNowSentence(400, """{"error":"not_valid_address"}"""))
        assertEquals(R.string.a1c54b_swap_cn_generic, SwapOutcomes.changeNowSentence(400, """{"error":"something_else"}"""))
        assertEquals(R.string.a1c54b_swap_cn_generic, SwapOutcomes.changeNowSentence(200, "not json"))
        assertEquals("pair_is_inactive", SwapOutcomes.changeNowErrorField("""{"error":"Pair_Is_Inactive"}"""))
        assertNull(SwapOutcomes.changeNowErrorField("""{"error":5}"""))
    }

    @Test fun `only a passing quote failure is asked again by itself`() {
        assertTrue(SwapOutcomes.isPassingQuoteError(java.io.IOException("offline")))
        assertTrue(SwapOutcomes.isPassingQuoteError(java.net.SocketTimeoutException()))
        assertTrue(SwapOutcomes.isPassingQuoteError(ChangeNowError.Http(500, "")))
        assertTrue(SwapOutcomes.isPassingQuoteError(ChangeNowError.Http(408, "")))
        assertTrue(SwapOutcomes.isPassingQuoteError(ChangeNowError.Http(429, "")))
        assertTrue(SwapOutcomes.isPassingQuoteError(ChangeNowError.Http(400, """{"error":"too_many_requests"}""")))
        assertFalse(SwapOutcomes.isPassingQuoteError(ChangeNowError.Http(400, """{"error":"deposit_too_small"}""")))
        assertFalse(SwapOutcomes.isPassingQuoteError(ChangeNowError.Http(400, """{"error":"pair_is_inactive"}""")))
        assertFalse(SwapOutcomes.isPassingQuoteError(IllegalArgumentException("x")))
    }

    @Test fun `failed quotes back off 60 s then 2 then 5 minutes`() {
        assertEquals(60_000L, SwapOutcomes.failedQuoteBackoffMs(1))
        assertEquals(120_000L, SwapOutcomes.failedQuoteBackoffMs(2))
        assertEquals(300_000L, SwapOutcomes.failedQuoteBackoffMs(3))
        assertEquals(300_000L, SwapOutcomes.failedQuoteBackoffMs(9))
    }

    private fun needs(
        status: QuoteStatus,
        answeredAt: Long? = null,
        retries: Boolean = true,
        failedAt: Long? = null,
        attempts: Int = 1,
        now: Long = 1_000_000L,
        isKusdt: Boolean = false,
        creating: Boolean = false,
        created: Boolean = false,
        active: Boolean = true,
    ) = SwapOutcomes.quoteNeedsRefresh(isKusdt, creating, created, active, status, answeredAt, retries, failedAt, attempts, now)

    @Test fun `a stale quote is asked again and a fresh one is not`() {
        assertFalse(needs(QuoteStatus.SUCCESS, answeredAt = 1_000_000L - 59_999L))
        assertTrue(needs(QuoteStatus.SUCCESS, answeredAt = 1_000_000L - 60_000L))
        assertTrue(needs(QuoteStatus.SUCCESS, answeredAt = null))
        assertFalse(needs(QuoteStatus.IDLE))
        assertFalse(needs(QuoteStatus.LOADING))
    }

    @Test fun `a failed quote is asked again only when passing and after its backoff`() {
        assertTrue(needs(QuoteStatus.FAILED, failedAt = 1_000_000L - 60_000L, attempts = 1))
        assertFalse(needs(QuoteStatus.FAILED, failedAt = 1_000_000L - 60_000L, attempts = 2))
        assertTrue(needs(QuoteStatus.FAILED, failedAt = 1_000_000L - 120_000L, attempts = 2))
        assertFalse(needs(QuoteStatus.FAILED, failedAt = 1_000_000L - 299_999L, attempts = 3))
        assertFalse(needs(QuoteStatus.FAILED, retries = false, failedAt = 0L))
        assertTrue(needs(QuoteStatus.FAILED, failedAt = null))
    }

    @Test fun `no quote refresh for kUSDT while creating once created or while K is not active`() {
        assertFalse(needs(QuoteStatus.SUCCESS, isKusdt = true))
        assertFalse(needs(QuoteStatus.SUCCESS, creating = true))
        assertFalse(needs(QuoteStatus.SUCCESS, created = true))
        assertFalse(needs(QuoteStatus.SUCCESS, active = false))
    }

    @Test fun `sale sources round trip and odd entries are left out`() {
        val sources = mapOf("s1" to TrestlyTarget("Address #3", "kaspa:qthree", 2), "s2" to TrestlyTarget("Chatting Address", "kaspa:qchat", null))
        val text = SwapService.encodeSaleSources(sources)!!
        val back = SwapService.decodeSaleSources(text)
        assertEquals(sources.mapValues { it.value.address to it.value.spendingIndex }, back.mapValues { it.value.address to it.value.spendingIndex })
        assertEquals("Address #3", back["s1"]?.label)
        assertNull(SwapService.encodeSaleSources(emptyMap()))
        assertTrue(SwapService.decodeSaleSources("""{"x":{"label":"L"},"y":5}""").isEmpty())
        assertTrue(SwapService.decodeSaleSources("not json").isEmpty())
    }

    @Test fun `unconfirmed deposits round trip and an unreadable coin list is no list`() {
        val deposits = mapOf(
            "s1" to SwapService.UnconfirmedDeposit(txA, 123L, listOf("$txB:0"), "kaspa:qthree"),
            "s2" to SwapService.UnconfirmedDeposit(txB, 456L),
        )
        assertEquals(deposits, SwapService.decodeUnconfirmedDeposits(SwapService.encodeUnconfirmedDeposits(deposits)))
        assertNull(SwapService.encodeUnconfirmedDeposits(emptyMap()))
        val partly = SwapService.decodeUnconfirmedDeposits("""{"s1":{"txId":"$txA","sentAt":1,"spent":["$txB:0",7]}}""")
        assertNull(partly["s1"]?.spent)
        assertTrue(SwapService.decodeUnconfirmedDeposits("""{"s1":{"sentAt":1}}""").isEmpty())
    }

    @Test fun `trade coins round trip and a partly unreadable list is dropped`() {
        val inputs = mapOf(txA to listOf("$txB:0", "$txB:1"))
        assertEquals(inputs, SwapService.decodeTrestlyInputs(SwapService.encodeTrestlyInputs(inputs)))
        assertNull(SwapService.encodeTrestlyInputs(emptyMap()))
        assertTrue(SwapService.decodeTrestlyInputs("""{"$txA":["$txB:0",1]}""").isEmpty())
        assertTrue(SwapService.decodeTrestlyInputs("""{"$txA":[]}""").isEmpty())
    }

    @Test fun `Combine Coins is a self send and marks no unknown outcome`() {
        assertTrue(KusdtTransfer.isSelfSend("kaspa:QABC", " kaspa:qabc"))
        assertFalse(KusdtTransfer.isSelfSend("kaspa:qabc", "kaspa:qdef"))
    }

    @Test fun `accounts with no kUSDT history ask only about unwatched Kaspa holders at a new balance`() {
        val entries = listOf(
            TokenWallet.Companion.KaspaHolder(0, "kaspa:QZero", 0L),
            TokenWallet.Companion.KaspaHolder(1, "kaspa:qone", 5L),
            TokenWallet.Companion.KaspaHolder(2, "kaspa:qtwo", 7L),
            TokenWallet.Companion.KaspaHolder(3, "kaspa:qthree", 9L, isQuantum = true),
            TokenWallet.Companion.KaspaHolder(4, "kaspa:qfour", 9L, balanceUnknown = true),
            TokenWallet.Companion.KaspaHolder(5, "kaspa:qfive", 3L),
        )
        val picked = TokenWallet.unwatchedKaspaHolders(entries, watched = setOf("kaspa:qtwo"), asked = mapOf("kaspa:qfive" to 3L, "kaspa:qone" to 4L))
        assertEquals(listOf(1), picked.map { it.index })
    }

    private val order = CardBuy("sess_123456", "kaspa:qptarget", "Address #3", 2, startedAtMs = 0L)

    @Test fun `an unpaid card order with a purchase started is followed for its window`() {
        val window = CardBuyTracker.UNPAID_FOLLOW_WINDOW_MS
        assertFalse(CardBuyTracker.shouldDrop(order, screenOpen = false, purchaseStarted = true, ageMs = window))
        assertTrue(CardBuyTracker.shouldDrop(order, screenOpen = false, purchaseStarted = true, ageMs = window + 1))
        assertTrue(CardBuyTracker.shouldDrop(order, screenOpen = false, purchaseStarted = false, ageMs = 0L))
        assertTrue(CardBuyTracker.shouldDrop(order.copy(stage = CardBuy.Stage.EXPIRED), screenOpen = false, purchaseStarted = true, ageMs = 0L))
        assertFalse(CardBuyTracker.shouldDrop(order.copy(paidSeen = true), screenOpen = false, purchaseStarted = false, ageMs = 10 * window))
        assertFalse(CardBuyTracker.shouldDrop(order, screenOpen = true, purchaseStarted = false))
    }

    @Test fun `an order Trestly doesn't know waits its window then expires or goes`() {
        val window = CardBuyTracker.UNPAID_FOLLOW_WINDOW_MS
        assertEquals(CardBuyTracker.Companion.NotKnownAction.WAIT, CardBuyTracker.notKnownAction(order, screenOpen = false, nowMs = window))
        assertEquals(CardBuyTracker.Companion.NotKnownAction.DROP, CardBuyTracker.notKnownAction(order, screenOpen = false, nowMs = window + 1))
        assertEquals(CardBuyTracker.Companion.NotKnownAction.EXPIRE, CardBuyTracker.notKnownAction(order, screenOpen = true, nowMs = window + 1))
        // a paid order is never expired by an empty answer
        assertEquals(CardBuyTracker.Companion.NotKnownAction.WAIT, CardBuyTracker.notKnownAction(order.copy(paidSeen = true), screenOpen = true, nowMs = 100 * window))
    }

    @Test fun `Gate prices KAS in dollars and in bitcoin only`() {
        val kas = GateSpotPrice.parseTicker("""[{"currency_pair":"KAS_USDT","last":"0.1234","change_percentage":"-2.5"}]""")!!
        assertEquals(0.1234, kas.last, 0.0)
        assertEquals(-2.5, kas.change!!, 0.0)
        val btc = GateSpotPrice.Ticker(100_000.0, 1.0)
        assertEquals(GateSpotPrice.Price(0.1234, -2.5), GateSpotPrice.priceIn("usd", kas, null))
        assertEquals(0.1234 / 100_000.0, GateSpotPrice.priceIn("btc", kas, btc)!!.price, 1e-15)
        assertNull(GateSpotPrice.priceIn("btc", kas, btc)!!.change24h)
        assertNull(GateSpotPrice.priceIn("eur", kas, btc))
        assertNull(GateSpotPrice.priceIn("btc", kas, null))
        assertNull(GateSpotPrice.parseTicker("""[{"last":"0"}]"""))
        assertNull(GateSpotPrice.parseTicker("""{"label":"INVALID_CURRENCY_PAIR"}"""))
        assertNull(GateSpotPrice.parseTicker("[]"))
    }
}
