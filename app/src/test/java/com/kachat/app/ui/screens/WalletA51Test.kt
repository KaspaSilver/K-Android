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

    // iOS 345a03c3, audit 2026-12-03 M20, M21, L19.

    @Test
    fun `the price card shows the live day's change, and other ranges their line's`() {
        val line = listOf(0L to 1.0, 1L to 1.5)
        assertEquals(2.0, PortfolioViewModel.priceCardChange(1, 2.0, line)!!, 1e-9)
        assertEquals(50.0, PortfolioViewModel.priceCardChange(7, 2.0, line)!!, 1e-9)
        assertEquals(50.0, PortfolioViewModel.priceCardChange(1, null, line)!!, 1e-9)
        assertEquals(2.0, PortfolioViewModel.priceCardChange(7, 2.0, emptyList())!!, 1e-9)
        assertNull(PortfolioViewModel.priceCardChange(1, null, emptyList()))
    }

    @Test
    fun `from nothing there is no percentage`() {
        val day = 86_400_000L
        assertNull(PortfolioViewModel.computeRangeChange(listOf(0L to 0.0, day to 0.0)))
        assertNull(PortfolioViewModel.computeRangeChange(listOf(0L to 0.0, day to 5.0)))
        assertEquals(-50.0, PortfolioViewModel.computeRangeChange(listOf(0L to 2.0, day to 1.0))!!.second, 1e-9)
        assertNull(PortfolioViewModel.computeTodayChange(listOf(0L to 0.0, day to 5.0), now = day))
        assertEquals(10.0, PortfolioViewModel.computeTodayChange(listOf(0L to 10.0, day to 11.0), now = day)!!.second, 1e-9)
    }

    @Test
    fun `the 24 hour change is the live value against a day before now`() {
        // iOS e15d1503: the cards and the Value chart share one figure, the value shown now against 24 hours ago
        val day = 86_400_000L
        val history = listOf(0L to 10.0, day / 2 to 10.5, day to 11.0)
        assertEquals(20.0, PortfolioViewModel.computeTodayChange(history, currentValue = 12.0, now = day)!!.second, 1e-9)
        // the history's last sample stands in without a live value
        assertEquals(10.0, PortfolioViewModel.computeTodayChange(history, now = day)!!.second, 1e-9)
        // a day before now, not before the last sample
        assertEquals(4.7619047619, PortfolioViewModel.computeTodayChange(history, now = day + day / 2)!!.second, 1e-6)
        // nothing that far back
        assertNull(PortfolioViewModel.computeTodayChange(history, now = day / 2))
    }

    @Test
    fun `a series that stops well before a day ago has no 24 hour base`() {
        // iOS 1e8a5e22 (audit 2026-12-06 M1): an old saved copy's last sample isn't "24 hours ago"
        val day = 86_400_000L
        val hour = 3_600_000L
        val history = listOf(0L to 10.0, day to 11.0)
        // two hours past the base still counts
        assertEquals(20.0, PortfolioViewModel.computeTodayChange(history, currentValue = 12.0, now = day + 2 * hour)!!.second, 1e-9)
        // more than two hours past it doesn't
        assertNull(PortfolioViewModel.computeTodayChange(history, currentValue = 12.0, now = 2 * day + 3 * hour))
    }

    @Test
    fun `without a price a portfolio is worth a dash, not nothing`() {
        assertEquals("—", com.kachat.app.ui.screens.portfolio.portfolioWorth(null, "usd"))
    }
}
