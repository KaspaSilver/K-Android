package com.kachat.app.services

import com.kachat.app.util.KaspaMass
import com.kachat.app.util.MessageFeeLimit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Slow sends and Raise the Fee (iOS 47463893 `SlowSends`, `RaiseFeeView`; audit 2026-12-17-2): the pure rules. */
class SlowSendRulesTest {
    private val kas = 100_000_000L
    private val least = 203_600L

    private fun pending(
        coins: List<Long> = listOf(1_000 * kas),
        outputs: List<Long> = listOf(10 * kas, 1_000 * kas - 10 * kas - least),
        keepsAmount: Boolean = false,
        isSpentOn: Boolean = false,
    ) = SlowSendPending(
        id = "aa", txIds = listOf("aa"), amounts = listOf(outputs.first()), owner = "kaspa:owner",
        coins = coins.mapIndexed { i, sompi -> SlowSendCoin("c$i", i, sompi, "kaspa:owner") },
        outputs = outputs.mapIndexed { i, sompi -> SlowSendOut(sompi, "20${"ab".repeat(32)}ac${i}") },
        payload = "", recipient = "kaspa:them", least = least, startedAtMs = 0L, keepsAmount = keepsAmount, isSpentOn = isSpentOn,
    )

    @Test
    fun `its fee is what the coins hold less what it pays, and its mass the larger of the two`() {
        val item = pending()
        assertEquals(least, item.fee)
        // least / 100 = 2036 grams, storage mass 1000: the compute side counts
        assertEquals(2036L, item.mass(item.outputs))
        assertEquals(100.0, item.rate(item.outputs, item.fee), 0.0001)
        assertEquals(10 * kas, item.sompi)
    }

    @Test
    fun `a raised fee comes out of what's left over, the payment as it was`() {
        val item = pending()
        val made = item.outputsAt(least * 2)!!
        assertEquals(10 * kas, made[0].sompi)
        assertEquals(item.outputs[1].sompi - least, made[1].sompi)
        // the same scripts: it's the same payment
        assertEquals(item.outputs.map { it.script }, made.map { it.script })
        assertNull("never lower, nor the same", item.outputsAt(least))
    }

    @Test
    fun `with nothing left over it comes out of the amount, unless the amount can't change`() {
        val single = pending(coins = listOf(10 * kas + least), outputs = listOf(10 * kas))
        val made = single.outputsAt(least * 3)!!
        assertEquals(10 * kas - 2 * least, made[0].sompi)
        assertEquals(10 * kas - 2 * least, SlowSendRules.shownAmount(single, least * 3))
        // a swap's deposit: the exchange was made for that amount (audit 2026-12-17-2)
        assertNull(single.copy(keepsAmount = true).outputsAt(least * 3))
        // and a two-output one with keepsAmount still raises out of the change
        assertNotNull(pending(keepsAmount = true).outputsAt(least * 3))
        // a payment's note seals its amount: neither can that change (iOS 75f61141, audit 2026-12-20)
        val sealed = single.copy(payload = "ab")
        assertNull(sealed.outputsAt(least * 3))
        assertTrue(sealed.amountIsFixed)
        assertFalse(single.amountIsFixed)
        assertFalse(pending().copy(payload = "ab").amountIsFixed)
    }

    @Test
    fun `there has to be enough left over`() {
        val item = pending(outputs = listOf(10 * kas, 1_000 * kas - 10 * kas - least))
        assertNull(item.outputsAt(item.outputs[1].sompi + least))
    }

    @Test
    fun `a node takes it in the first one's place only at a higher rate`() {
        val item = pending()
        assertFalse(item.replaces(least))
        // one percent more is not enough
        assertFalse(item.replaces(least + least / 200))
        assertTrue(item.replaces(least + least / 5 + 1))
    }

    @Test
    fun `the quote's least replaces it, its most is what's left over, the suggestion between`() {
        val item = pending()
        val quote = SlowSendRules.quote(item, marketRate = 0.0, seconds = 120.0)!!
        assertTrue(item.replaces(quote.least))
        assertTrue(quote.least > item.fee)
        assertTrue(quote.most >= quote.least)
        assertTrue(item.replaces(quote.most))
        assertFalse(item.replaces(quote.most + 2 * kas))
        assertTrue(quote.suggested in quote.least..quote.most)
        // quiet network: twice what it pays now (iOS `item.fee + item.fee`)
        assertEquals(2 * least, quote.suggested)
        assertEquals(120.0, quote.seconds!!, 0.0)
    }

    @Test
    fun `the market's rate prices it by its larger mass, at most a message's cap`() {
        val item = pending()
        val busy = SlowSendRules.quote(item, marketRate = 1_000.0, seconds = null)!!
        assertEquals(2036L * 1_000, busy.suggested)
        val wild = SlowSendRules.quote(item, marketRate = 1e9, seconds = null)!!
        assertEquals(MessageFeeLimit.MAX_SOMPI, wild.suggested)
        assertEquals(least, SlowSendRules.priced(least, Double.NaN, 0, Long.MAX_VALUE, MessageFeeLimit.MAX_SOMPI))
        assertEquals(5_000L, SlowSendRules.priced(1_000, 100.0, storage = 50, moving = 50_000, cap = Long.MAX_VALUE))
    }

    @Test
    fun `nothing to raise from leaves no quote`() {
        val dust = pending(coins = listOf(least + 1_000), outputs = listOf(1_000))
        assertNull(SlowSendRules.quote(dust, 0.0, null))
    }

    @Test
    fun `a speed scales the suggestion, kept between least and most, never the stuck fee`() {
        val item = pending()
        val quote = SlowSendQuote(suggested = 300_000, least = 250_000, seconds = null, most = 1_000_000)
        assertEquals(300_000L, SlowSendRules.offeredFee(null, quote, item, 1))
        assertEquals(600_000L, SlowSendRules.offeredFee(null, quote, item, 2))
        assertEquals(1_000_000L, SlowSendRules.offeredFee(null, quote, item, 5))
        assertEquals(123L, SlowSendRules.offeredFee(123L, quote, item, 5))
        assertEquals(least * 2, SlowSendRules.offeredFee(null, null, item, 2))
        assertNull(SlowSendRules.offeredFee(null, null, null, 2))
    }

    @Test
    fun `what keeps a raise from going`() {
        val item = pending()
        assertEquals(SlowSendRules.Problem.DependedOn, SlowSendRules.problem(item.copy(isSpentOn = true), least * 2, true))
        assertEquals(SlowSendRules.Problem.NotEnough, SlowSendRules.problem(item, least * 2, hasQuote = false))
        assertEquals(SlowSendRules.Problem.NotEnough, SlowSendRules.problem(item, 1_000 * kas, hasQuote = true))
        assertEquals(SlowSendRules.Problem.TooLow(least), SlowSendRules.problem(item, least, hasQuote = true))
        assertNull(SlowSendRules.problem(item, least * 2, hasQuote = true))
    }

    @Test
    fun `a payment is never called dropped on one look, nor before an hour, nor within 15 minutes`() {
        val hour = 3_600_000L
        val minutes16 = 16 * 60_000L
        assertTrue(SlowSendRules.isDropped(hour + 1, minutes16, 4))
        assertFalse(SlowSendRules.isDropped(hour + 1, minutes16, 1))
        assertFalse(SlowSendRules.isDropped(hour + 1, minutes16, 3))
        assertFalse(SlowSendRules.isDropped(hour, minutes16, 10))
        assertFalse(SlowSendRules.isDropped(2 * hour, 15 * 60_000L, 10))
    }

    @Test
    fun `it rings once a node holds it 25 seconds on, and nobody was told, and no screen shows it`() {
        val waiting = SlowSendRules.Landing.Waiting
        assertTrue(SlowSendRules.tellsNow(waiting, isTold = false, ageMs = 25_001, onScreen = false))
        assertFalse(SlowSendRules.tellsNow(waiting, isTold = false, ageMs = 25_000, onScreen = false))
        assertFalse(SlowSendRules.tellsNow(waiting, isTold = true, ageMs = 60_000, onScreen = false))
        assertFalse(SlowSendRules.tellsNow(waiting, isTold = false, ageMs = 60_000, onScreen = true))
        // a failed read is never "waiting"
        assertFalse(SlowSendRules.tellsNow(SlowSendRules.Landing.Unknown, isTold = false, ageMs = 60_000, onScreen = false))
    }

    @Test
    fun `how long it may take is one unit, a minute to a week`() {
        assertNull(SlowSendRules.waitParts(null))
        assertNull(SlowSendRules.waitParts(59.0))
        assertNull(SlowSendRules.waitParts(7 * 86_400.0))
        assertNull(SlowSendRules.waitParts(Double.POSITIVE_INFINITY))
        assertEquals(SlowSendRules.WaitUnit.MINUTE to 1, SlowSendRules.waitParts(60.0))
        assertEquals(SlowSendRules.WaitUnit.MINUTE to 59, SlowSendRules.waitParts(3_599.0))
        assertEquals(SlowSendRules.WaitUnit.HOUR to 2, SlowSendRules.waitParts(2.5 * 3_600))
        assertEquals(SlowSendRules.WaitUnit.DAY to 3, SlowSendRules.waitParts(3.2 * 86_400))
    }

    @Test
    fun `the network's curve gives a rate for a wait, and a wait for a rate`() {
        // quiet: the same rate for both buckets
        assertEquals(0.0, SlowSendRules.curveScale(100.0, 1.0, 100.0, 1.0), 0.0)
        assertEquals(0.0, SlowSendRules.curveScale(Double.NaN, 1.0, 100.0, 10.0), 0.0)
        val scale = SlowSendRules.curveScale(fastRate = 1_000.0, fastSeconds = 1.0, slowRate = 200.0, slowSeconds = 60.0)
        assertTrue(scale > 0)
        val rate = SlowSendRules.rateWithin(scale, 10.0)
        assertEquals(10.0, SlowSendRules.waitAt(scale, rate)!!, 0.001)
        assertEquals(0.0, SlowSendRules.rateWithin(0.0, 10.0), 0.0)
        assertNull(SlowSendRules.waitAt(scale, 0.0))
        // never past the names' cap
        assertEquals(100_000.0, SlowSendRules.rateWithin(1e30, 0.1), 0.0)
    }

    @Test
    fun `old enough mining rewards are coins like any other, younger ones stay marked`() {
        assertFalse(SlowSendRules.isYoungReward(false, 5, null))
        assertTrue(SlowSendRules.isYoungReward(true, 5, null))
        assertTrue(SlowSendRules.isYoungReward(true, 5_000, 6_000))
        assertFalse(SlowSendRules.isYoungReward(true, 5_000, 6_001))
        assertTrue(SlowSendRules.isYoungReward(true, Long.MAX_VALUE - 10, Long.MAX_VALUE))
        assertTrue(SlowSendRules.isYoungReward(true, -1, 6_001))
        fun coin(daa: Long, coinbase: Boolean) = UtxoEntry(
            "kaspa:x", Outpoint("t$daa", 0), UtxoData(1_000, ScriptPublicKey("20ab"), daa, coinbase),
        )
        val ripe = SlowSendRules.ripened(listOf(coin(1_000, true), coin(9_500, true), coin(9_900, false)), virtualDaaScore = 10_000)
        assertEquals(listOf(false, true, false), ripe.map { it.utxoEntry.isCoinbase })
        // with no score nothing is unmarked
        assertTrue(SlowSendRules.ripened(listOf(coin(1_000, true)), null).single().utxoEntry.isCoinbase)
    }

    @Test
    fun `the least a node relays it for is its mass at the floor, by its own signature scripts`() {
        val sig = "41" + "00".repeat(64) + "01"
        val tx = RawTransaction(
            inputs = listOf(RawInput(Outpoint("aa".repeat(32), 0), sig)),
            outputs = listOf(
                RawOutputWithVersion(1, ScriptPublicKeyWithVersion("20" + "ab".repeat(32) + "ac")),
                RawOutputWithVersion(2, ScriptPublicKeyWithVersion("20" + "cd".repeat(32) + "ac")),
            ),
        )
        assertEquals(KaspaMass.calculateMass(1, listOf(34, 34), 0) * 100, SlowSendRules.leastFee(tx))
        // the mainnet rejection KaspaMass is checked against: 2036 grams
        assertEquals(203_600L, SlowSendRules.leastFee(tx))
        assertTrue(SlowSendRules.isWatchable(tx, knownCoins = 1))
        assertFalse(SlowSendRules.isWatchable(tx, knownCoins = 0))
        assertFalse(SlowSendRules.isWatchable(tx.copy(version = 1), knownCoins = 1))
        assertFalse(SlowSendRules.isWatchable(tx.copy(outputs = tx.outputs + tx.outputs), knownCoins = 1))
    }

    @Test
    fun `each try's amount, for the chat's row`() {
        val item = pending().copy(txIds = listOf("aa", "bb"), amounts = listOf(10 * kas, 9 * kas))
        assertEquals(9 * kas, item.amountOf("bb"))
        assertEquals(10 * kas, item.amountOf("zz"))
        assertEquals("bb", item.shownId)
        // a raise whose answer was lost names the try before
        assertEquals("aa", item.copy(follows = "aa").shownId)
    }

    @Test
    fun `a node's refusal is the answer, even when another lost its answer`() {
        val v = ReplacementVerdicts()
        v.noteLost()
        v.noteError("transaction rejected: fee too low")
        assertEquals(ReplacementVerdicts.Outcome.REFUSED, v.outcome(known = false))
        assertEquals("transaction rejected: fee too low", v.refusal)
        assertEquals(ReplacementVerdicts.Outcome.TAKEN, v.outcome(known = true))
    }

    @Test
    fun `it goes as a new one only when no node held the first and no answer was lost`() {
        val clean = ReplacementVerdicts()
        clean.noteError("replacement transaction: no double spending transaction found in the mempool")
        assertTrue(clean.heldNoFirst)
        assertEquals(ReplacementVerdicts.Outcome.AS_NEW, clean.outcome(false))
        val lost = ReplacementVerdicts()
        lost.noteError("no double spending transaction")
        lost.noteLost()
        assertEquals(ReplacementVerdicts.Outcome.UNKNOWN, lost.outcome(false))
        val nothing = ReplacementVerdicts()
        assertEquals(ReplacementVerdicts.Outcome.FAILED, nothing.outcome(false))
        val silent = ReplacementVerdicts()
        silent.noteLost()
        assertEquals(ReplacementVerdicts.Outcome.UNKNOWN, silent.outcome(false))
    }

    @Test
    fun `a sent coin is kept out across a relaunch, never one of an unknown outcome, and let go when dropped`() {
        var clock = 1_000_000L
        val saved = HashMap<String, Map<String, Long>>()
        val storage = object : OutpointReservations.Storage {
            override fun read(account: String) = saved[account].orEmpty()
            override fun write(account: String, until: Map<String, Long>) { saved[account] = until }
        }
        val a = Outpoint("AA".repeat(32), 0)
        val b = Outpoint("bb".repeat(32), 1)
        val first = OutpointReservations(now = { clock })
        first.install(storage) { "kaspa:Me" }
        first.reserve(listOf(a, b))
        // filed under the send's own account when it says
        first.reserve(listOf(Outpoint("cc".repeat(32), 2)), owner = "kaspa:other")
        assertEquals(2, saved["kaspa:me"]!!.size)
        assertEquals(1, saved["kaspa:other"]!!.size)
        // relaunched
        val second = OutpointReservations(now = { clock })
        second.install(storage) { "kaspa:me" }
        second.loadSaved("kaspa:me", unknownOutcome = setOf("bb".repeat(32) + ":1"))
        assertTrue(second.isReserved(a))
        assertFalse(second.isReserved(b))
        // dropped: back into the pick at once, saved too
        second.releaseSpent(listOf(a), "kaspa:me")
        assertFalse(second.isReserved(a))
        assertFalse(saved["kaspa:me"]!!.containsKey("aa".repeat(32) + ":0"))
        // expired ones aren't brought back
        clock += OutpointReservations.TTL_MS + 1
        val third = OutpointReservations(now = { clock })
        third.install(storage) { "kaspa:me" }
        third.loadSaved("kaspa:me")
        assertFalse(third.isReserved(b))
    }

    @Test
    fun `what was noted as a send's own leftover is noted for its raised try too`() {
        val ledger = mapOf("aa|kaspa:x" to 1L, "zz|kaspa:y" to 2L)
        val carried = OwnChangeLedger.carried(ledger, listOf("AA"), "BB", nowMs = 9L)
        assertEquals(9L, carried["bb|kaspa:x"])
        assertEquals(3, carried.size)
        assertEquals(ledger, OwnChangeLedger.carried(ledger, listOf("qq"), "bb", 9L))
    }
}
