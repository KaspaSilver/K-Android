package com.kachat.app.services

import com.kachat.app.util.SendFeeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether a send empties its source (iOS 46bde0ad `ChatService.sendEmptiesSource`). */
class SourceEmptiedRuleTest {
    private fun coin(txid: String, index: Int = 0, amount: Long = 100_000_000L, coinbase: Boolean = false, covenant: String? = null) = UtxoEntry(
        address = "kaspa:source",
        outpoint = Outpoint(txid, index),
        utxoEntry = UtxoData(amount = amount, scriptPublicKey = ScriptPublicKey("aa"), blockDaaScore = 10, isCoinbase = coinbase, covenantId = covenant),
    )

    @Test
    fun everyListedCoinSpentEmptiesTheSource() {
        val listed = listOf(coin("a"), coin("b", 1))
        assertTrue(SourceEmptiedRule.emptiesSource(listed, setOf("a:0", "b:1")) { false })
    }

    @Test
    fun aCoinLeftBehindKeepsTheSource() {
        val listed = listOf(coin("a"), coin("b"))
        assertFalse(SourceEmptiedRule.emptiesSource(listed, setOf("a:0")) { false })
    }

    @Test
    fun aCoinAnotherSendHoldsCountsAsGone() {
        val held = coin("held")
        val listed = listOf(coin("a"), held)
        assertTrue(SourceEmptiedRule.emptiesSource(listed, setOf("a:0")) { it == held })
    }

    @Test
    fun kusdtAndUnripeRewardsKeepTheSource() {
        assertFalse(SourceEmptiedRule.emptiesSource(listOf(coin("a"), coin("k", covenant = "cov")), setOf("a:0")) { false })
        assertFalse(SourceEmptiedRule.emptiesSource(listOf(coin("a"), coin("cb", coinbase = true)), setOf("a:0")) { false })
    }

    @Test
    fun anEmptyListingKnowsNothing() {
        assertFalse(SourceEmptiedRule.emptiesSource(emptyList(), setOf("a:0")) { true })
    }

    @Test
    fun outpointCaseDoesNotMatter() {
        assertTrue(SourceEmptiedRule.emptiesSource(listOf(coin("ABCD")), setOf("abcd:0")) { false })
    }

    @Test
    fun theEstimateNamesTheCoinsItSpends() {
        val coins = listOf(coin("a", amount = 500_000_000L), coin("b", amount = 300_000_000L))
        val estimate = SendFeeModel.estimate(utxos = coins, manual = null, amountSompi = 100_000_000L)
        assertEquals(setOf("a:0"), estimate.spentOutpoints)
        assertFalse(SourceEmptiedRule.emptiesSource(coins, estimate.spentOutpoints) { false })
    }
}
