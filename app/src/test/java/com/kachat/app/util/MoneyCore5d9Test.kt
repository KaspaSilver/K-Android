package com.kachat.app.util

import com.kachat.app.services.Outpoint
import com.kachat.app.services.ScriptPublicKey
import com.kachat.app.services.UtxoData
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.tokens.UnknownOutcomeOutpoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Hot-wallet coin picks after iOS 5d9bb760 (audit 2026-12-01 M1, M2). */
class MoneyCore5d9Test {

    private fun utxo(amount: Long, txId: String, index: Int = 0) = UtxoEntry(
        address = "kaspa:test",
        outpoint = Outpoint(transactionId = txId, index = index),
        utxoEntry = UtxoData(amount = amount, scriptPublicKey = ScriptPublicKey("aa"), blockDaaScore = 1, isCoinbase = false)
    )

    private fun key(u: UtxoEntry) = "${u.outpoint.transactionId}:${u.outpoint.index}"

    @Test
    fun `leadingWith moves the named coin to the front and keeps the rest in order`() {
        val a = utxo(30, "a"); val b = utxo(20, "b"); val c = utxo(10, "c")
        assertEquals(listOf(c, a, b), KaspaUtxoSelector.leadingWith("C:0", listOf(a, b, c)))
        assertEquals(listOf(a, b, c), KaspaUtxoSelector.leadingWith(null, listOf(a, b, c)))
        assertEquals(listOf(a, b, c), KaspaUtxoSelector.leadingWith("zz:9", listOf(a, b, c)))
        assertEquals(listOf(a, b, c), KaspaUtxoSelector.leadingWith(key(a), listOf(a, b, c)))
    }

    @Test
    fun `unknown outcome store leads with the largest marked coin`() {
        val store = UnknownOutcomeOutpoints(ttlMs = 1_000L, now = { 0L })
        val small = utxo(5, "AA"); val big = utxo(50, "bb", 2); val other = utxo(500, "cc")
        assertNull(store.leading(listOf(small, big, other)))
        store.mark(listOf(small.outpoint, big.outpoint))
        assertEquals(key(big), store.leading(listOf(small, big, other)))
        assertEquals(key(small), store.leading(listOf(small, other)))
        assertNull(store.leading(listOf(other)))
    }

    @Test
    fun `a payment adds the leading coin first even when a larger one exists`() {
        val big = utxo(1_000_000_000L, "big")
        val lead = utxo(500_000_000L, "lead")
        val result = KaspaUtxoSelector.selectUtxosAndCalculateFee(
            listOf(big, lead), amountSompi = 100_000_000L, feeRateSompiPerGram = 1L,
            payloadBytes = null, recipientScriptLen = 34, changeScriptLen = 34,
            leadingOutpoint = key(lead),
        )
        assertEquals(listOf(lead), result.selectedUtxos)
    }

    @Test
    fun `a payment with no leading coin is largest first`() {
        val big = utxo(1_000_000_000L, "big")
        val small = utxo(500_000_000L, "small")
        val result = KaspaUtxoSelector.selectUtxosAndCalculateFee(
            listOf(small, big), amountSompi = 100_000_000L, feeRateSompiPerGram = 1L,
            payloadBytes = null, recipientScriptLen = 34, changeScriptLen = 34,
            leadingOutpoint = null,
        )
        assertEquals(listOf(big), result.selectedUtxos)
    }

    @Test
    fun `coin control keeps its set and puts the leading coin first`() {
        val a = utxo(300_000_000L, "a"); val b = utxo(200_000_000L, "b")
        val result = KaspaUtxoSelector.selectManualUtxosAndCalculateFee(
            listOf(a, b), amountSompi = 100_000_000L, feeRateSompiPerGram = 1L,
            recipientScriptLen = 34, changeScriptLen = 34, leadingOutpoint = key(b),
        )
        assertEquals(listOf(b, a), result.selectedUtxos)
    }

    @Test
    fun `a quantum source spends every coin up to the input cap, largest first`() {
        val coins = (1..85).map { utxo(it * 1_000_000L, "t$it") }
        val picked = KaspaUtxoSelector.quantumSourceCoins(coins, leadingOutpoint = null)
        assertEquals(KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION, picked.size)
        assertEquals(85_000_000L, picked.first().utxoEntry.amount)
        // the five smallest stay behind, and the Review names them
        assertEquals(5, coins.size - picked.size)
        assertEquals(6_000_000L, picked.last().utxoEntry.amount)
    }

    @Test
    fun `a quantum source leads with an unknown outcome coin even past the cap`() {
        val coins = (1..85).map { utxo(it * 1_000_000L, "t$it") }
        val smallest = coins.first()
        val picked = KaspaUtxoSelector.quantumSourceCoins(coins, leadingOutpoint = key(smallest))
        assertEquals(smallest, picked.first())
        assertEquals(KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION, picked.size)
    }

    @Test
    fun `a small quantum source spends all of its coins`() {
        val coins = listOf(utxo(10, "a"), utxo(30, "b"), utxo(20, "c"))
        assertEquals(listOf(30L, 20L, 10L), KaspaUtxoSelector.quantumSourceCoins(coins, null).map { it.utxoEntry.amount })
    }

    @Test
    fun `a fee estimate names no coins left behind by default`() {
        assertEquals(0, SendFeeModel.SendFeeEstimate(10L, 0L).coinsLeftBehind)
        assertEquals(3, SendFeeModel.SendFeeEstimate(10L, 0L).copy(coinsLeftBehind = 3).coinsLeftBehind)
    }
}
