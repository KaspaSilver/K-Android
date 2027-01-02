package com.kachat.app.viewmodels

import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.repository.PRICE_LOADING_NOTE
import com.kachat.app.repository.PortfolioRepository
import com.kachat.app.services.PortfolioImportAmounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Portfolio items from iOS f5def5c8 (the 2026-12-05 audit's sister-app findings). */
class PortfolioF5Test {

    private val me = "kaspa:qme"
    private val change = "kaspa:qchange"
    private val bob = "kaspa:qbob"

    // change to your own addresses is never a sell

    @Test
    fun `change to an own address is not the sale`() {
        // 990 to bob, 9.99 change to a fresh own address: the sale is 990, not the change
        val sent = PortfolioImportAmounts.direction(
            listOf(me to null), listOf(bob to 990L, change to 9L), me, setOf(change),
        )
        assertEquals(true to 990L, sent)
        // without the account's addresses the first output is the payment: wallets put change last (iOS 75f61141)
        assertEquals(true to 990L, PortfolioImportAmounts.direction(listOf(me to null), listOf(bob to 990L, change to 9L), me, emptySet()))
    }

    @Test
    fun `a send only to own addresses is a move, not a row`() {
        assertNull(PortfolioImportAmounts.direction(listOf(me to null), listOf(change to 500L, me to 3L), me, setOf(change)))
    }

    @Test
    fun `received is what came to this address`() {
        assertEquals(false to 15L, PortfolioImportAmounts.direction(listOf(bob to null), listOf(me to 10L, me to 5L, bob to 1L), me, emptySet()))
        assertNull(PortfolioImportAmounts.direction(listOf(bob to null), listOf(bob to 1L), me, emptySet()))
        // a sum past Long's range is nonsense, not a row
        assertNull(PortfolioImportAmounts.direction(listOf(bob to null), listOf(me to Long.MAX_VALUE, me to 1L), me, emptySet()))
    }

    // pending prices

    private fun row(
        type: String, kas: Long, fiat: Double, notes: String? = null, portfolio: String = "p",
        source: String? = null, txId: String? = null, id: String = "$portfolio-$type-$kas-$txId",
    ) = PortfolioTransactionEntity(
        id = id, portfolioId = portfolio, type = type, amountSompi = kas * 100_000_000L,
        fiatValue = fiat, timestampMillis = 0L, notes = notes, sourceAddress = source, sourceTxId = txId,
    )

    @Test
    fun `a row still waiting for its price is held but not paid for`() {
        val summary = PortfolioViewModel.computeSummary(
            listOf(row("buy", 100, 50.0), row("buy", 10, 0.0, notes = "abc · $PRICE_LOADING_NOTE")),
            currentPriceUsd = 1.0,
        )
        assertEquals(110.0, summary.holdingsKas, 1e-9)
        assertEquals(50.0, summary.totalInvested, 1e-9)
        assertEquals(0.5, summary.averageBuyPriceUsd!!, 1e-9)
        assertEquals(1, summary.pendingPriceCount)
        // a transfer has no price to wait for
        assertEquals(0, PortfolioViewModel.computeSummary(listOf(row("transfer", 1, 0.0, notes = PRICE_LOADING_NOTE)), 1.0).pendingPriceCount)
    }

    // the Wallet figure counts a transaction once

    @Test
    fun `one address imported into two portfolios counts once`() {
        val rows = listOf(
            row("buy", 100, 1.0, portfolio = "a", source = me, txId = "t1"),
            row("buy", 100, 1.0, portfolio = "b", source = me.uppercase(), txId = "t1"),
            // typed by hand: always counts
            row("buy", 5, 1.0, portfolio = "a", id = "h1"),
            row("buy", 5, 1.0, portfolio = "b", id = "h2"),
        )
        assertEquals(11.0, PortfolioViewModel.totalPortfolioValue(listOf("a", "b"), rows, 0.1)!!, 1e-9)
        assertEquals(3, PortfolioViewModel.combinedRows(rows, listOf("a", "b")).size)
    }

    // prices by day

    @Test
    fun `a day's price is its first sample, today its latest`() {
        val day = 86_400_000L
        val points = listOf(0L to 1.0, 3_600_000L to 2.0, day to 3.0, day + 3_600_000L to 4.0)
        val byDay = PortfolioRepository.dailyPricesFirstOfDay(points, todayStart = day) { it - it % day }
        assertEquals(1.0, byDay[0L]!!, 1e-9)
        assertEquals(4.0, byDay[day]!!, 1e-9)
    }

    @Test
    fun `CoinGecko's keyless year`() {
        val now = 400L * 86_400_000L
        assertFalse(PortfolioRepository.isOutsideKeylessWindow(now - 364L * 86_400_000L, now))
        assertTrue(PortfolioRepository.isOutsideKeylessWindow(now - 365L * 86_400_000L, now))
    }
}
