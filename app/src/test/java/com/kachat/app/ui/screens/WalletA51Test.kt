package com.kachat.app.ui.screens

import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.screens.portfolio.trendLineOffsets
import com.kachat.app.viewmodels.PortfolioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wallet's price card, Assets row and Portfolio square (iOS a512e744). */
class WalletA51Test {
    private fun worth(
        kaspaSompi: Long? = 10_000_000_000L,
        price: Double? = 0.05,
        currency: String = "usd",
        isTestnet: Boolean = false,
        kusdt: Long? = 2_500_000L,
    ) = walletAssetsWorth(
        kaspaSompi, price, currency, isTestnet, listOf(WalletToken.KUSDT to kusdt),
        fiat = { "%.2f".format(java.util.Locale.US, it) + " $currency" },
        dollarsText = { units, _ -> "\$" + "%.2f".format(java.util.Locale.US, units / 1_000_000.0) },
    )

    @Test
    fun `in dollars everything is one figure`() = assertEquals("7.50 usd", worth())

    @Test
    fun `in another currency the dollars stay beside Kaspa's value`() {
        assertEquals("5.00 eur + \$2.50", worth(currency = "eur"))
        assertEquals("5.00 eur", worth(currency = "eur", kusdt = 0L))
    }

    @Test
    fun `a dash while a balance is unknown, nothing with no price or on testnet`() {
        assertEquals("--", worth(kaspaSompi = null))
        assertEquals("--", worth(kusdt = null))
        assertNull(worth(price = null))
        assertNull(worth(price = 0.0))
        assertNull(worth(isTestnet = true))
    }

    @Test
    fun `the line runs the whole width, its highest at the top and its lowest at the bottom`() {
        val line = trendLineOffsets(listOf(1_000L to 1.0, 2_000L to 3.0, 5_000L to 2.0), width = 100f, height = 60f, inset = 2f)
        assertEquals(listOf(0f, 25f, 100f), line.map { it.x })
        assertEquals(listOf(58f, 2f, 30f), line.map { it.y })
    }

    @Test
    fun `a value that never moved is a line through the middle`() {
        val line = trendLineOffsets(listOf(0L to 4.0, 10L to 4.0), width = 100f, height = 60f, inset = 2f)
        assertEquals(listOf(30f, 30f), line.map { it.y })
        assertTrue(trendLineOffsets(emptyList(), 100f, 60f, 2f).isEmpty())
    }

    private fun row(portfolio: String, type: String, kas: Long) = PortfolioTransactionEntity(
        id = "$portfolio-$type-$kas", portfolioId = portfolio, type = type,
        amountSompi = kas * 100_000_000L, fiatValue = 1.0, timestampMillis = 0L,
    )

    @Test
    fun `the Portfolio square adds up every portfolio, not rows of one that's gone`() {
        val rows = listOf(row("a", "buy", 100), row("a", "sell", 40), row("b", "buy", 10), row("gone", "buy", 999))
        assertEquals(7.0, PortfolioViewModel.totalPortfolioValue(listOf("a", "b"), rows, 0.1)!!, 1e-9)
        assertEquals(0.0, PortfolioViewModel.totalPortfolioValue(listOf("empty"), rows, 0.1)!!, 1e-9)
        assertNull(PortfolioViewModel.totalPortfolioValue(emptyList(), rows, 0.1))
        assertNull(PortfolioViewModel.totalPortfolioValue(listOf("a"), rows, null))
    }

    @Test
    fun `the card's line is fetched again past a quarter of an hour`() {
        assertFalse(PortfolioViewModel.isChartStale(0L, 15 * 60_000L))
        assertTrue(PortfolioViewModel.isChartStale(0L, 15 * 60_000L + 1))
    }
}
