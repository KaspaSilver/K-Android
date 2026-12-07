package com.kachat.app.viewmodels

import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.repository.PRICE_UNAVAILABLE_NOTE
import com.kachat.app.repository.PortfolioRepository
import com.kachat.app.services.PortfolioCurrencies
import com.kachat.app.ui.screens.portfolio.formatCompactFiat
import com.kachat.app.util.currencyMinorUnits
import com.kachat.app.util.currencySymbolFor
import com.kachat.app.util.formatFiatAmount
import com.kachat.app.util.roundedForDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** iOS e0ecf6ec (audit 2026-11-29): Portfolio entries carry their currency; zero-decimal
 *  currencies; no "-0". */
class PortfolioCurrencyE0eTest {

    private fun tx(
        type: String = "buy",
        fiat: Double = 10.0,
        currency: String? = "usd",
        notes: String? = null,
        id: String = "a",
        time: Long = 0L,
    ) = PortfolioTransactionEntity(
        id = id, walletAddress = "w", portfolioId = "p", type = type, amountSompi = 100_000_000L,
        fiatValue = fiat, timestampMillis = time, notes = notes, fiatCurrency = currency,
    )

    // -- currencies' own decimals, no negative zero

    @Test
    fun yenWonAndRupiahHaveNoDecimalsBitcoinEight() {
        assertEquals(0, currencyMinorUnits("jpy"))
        assertEquals(0, currencyMinorUnits("krw"))
        assertEquals(0, currencyMinorUnits("idr"))
        assertEquals(8, currencyMinorUnits("btc"))
        assertEquals(2, currencyMinorUnits("usd"))
        assertEquals(2, currencyMinorUnits("eur"))
    }

    @Test
    fun roundingNeverLeavesANegativeZero() {
        val r = roundedForDisplay(-0.001, 2)
        assertEquals(0.0, r, 0.0)
        assertFalse(1.0 / r < 0) // not -0.0
        assertEquals(-0.01, roundedForDisplay(-0.005, 2), 1e-12) // half away from zero, as Swift
        assertEquals(1.0, roundedForDisplay(0.5, 0), 0.0)
        assertTrue(roundedForDisplay(Double.NaN, 2).isNaN())
    }

    @Test
    fun fiatAmountsUseTheCurrencysDecimalsAndNoMinusZero() {
        val yen = currencySymbolFor("jpy")
        val usd = currencySymbolFor("usd")
        assertEquals("${yen}1,500", formatFiatAmount(1500.0, "jpy", locale = Locale.US))
        assertEquals("${yen}1,501", formatFiatAmount(1500.6, "jpy", locale = Locale.US))
        assertEquals("${usd}0.00", formatFiatAmount(-0.001, "usd", locale = Locale.US))
        assertEquals("${yen}0", formatFiatAmount(-0.4, "jpy", locale = Locale.US))
        assertEquals("-${usd}0.01", formatFiatAmount(-0.006, "usd", locale = Locale.US))
        assertEquals("₿0.00012345", formatFiatAmount(0.00012345, "btc", locale = Locale.US))
    }

    @Test
    fun compactFiatIsWholeForZeroDecimalCurrenciesAndNeverMinusZero() {
        val yen = currencySymbolFor("jpy")
        val usd = currencySymbolFor("usd")
        assertEquals("${yen}950", formatCompactFiat(950.4, "jpy"))
        assertEquals("${yen}2.50K", formatCompactFiat(2500.0, "jpy"))
        assertEquals("${usd}0.00", formatCompactFiat(-0.001, "usd"))
        assertEquals("-${usd}5.00", formatCompactFiat(-5.0, "usd"))
    }

    // -- entries carry their currency

    @Test
    fun mixedCurrenciesAreAMismatchButPendingTransfersAndUnstampedAreNot() {
        assertFalse(PortfolioCurrencies.hasFiatCurrencyMismatch(listOf(tx(), tx(type = "sell")), "usd"))
        assertTrue(PortfolioCurrencies.hasFiatCurrencyMismatch(listOf(tx(), tx(currency = "eur")), "usd"))
        // a row not yet stamped is taken as the app's
        assertFalse(PortfolioCurrencies.hasFiatCurrencyMismatch(listOf(tx(currency = null)), "eur"))
        // still pricing: counts 0, and the backfill prices it in the app currency
        assertFalse(PortfolioCurrencies.hasFiatCurrencyMismatch(listOf(tx(currency = "eur", notes = PRICE_UNAVAILABLE_NOTE)), "usd"))
        // transfers count nowhere
        assertFalse(PortfolioCurrencies.hasFiatCurrencyMismatch(listOf(tx(type = "transfer", currency = "eur")), "usd"))
    }

    @Test
    fun summarySaysWhenItWouldAddTwoCurrencies() {
        val rows = listOf(tx(fiat = 10.0, currency = "usd"), tx(id = "b", fiat = 9.0, currency = "eur"))
        assertTrue(PortfolioViewModel.computeSummary(rows, 0.1, "eur").fiatCurrencyMismatch)
        assertFalse(PortfolioViewModel.computeSummary(rows.take(1), 0.1, "usd").fiatCurrencyMismatch)
        // no currency given: nothing said (the picker cards only read the value)
        assertFalse(PortfolioViewModel.computeSummary(rows, 0.1).fiatCurrencyMismatch)
    }

    @Test
    fun legacyFeesAreStampedOnceOnlyWhenPriced() {
        val fees = listOf(
            PortfolioFeeRecord("t1", "p", "a", 1000, 0, fiatValue = 0.5),
            PortfolioFeeRecord("t2", "p", "a", 1000, 0, fiatValue = null),
            PortfolioFeeRecord("t3", "p", "a", 1000, 0, fiatValue = 0.2, fiatCurrency = "eur"),
        )
        val stamped = PortfolioCurrencies.stampLegacyFees(fees, "usd")
        assertEquals(listOf("usd", null, "eur"), stamped.map { it.fiatCurrency })
        assertEquals(stamped, PortfolioCurrencies.stampLegacyFees(stamped, "usd"))
    }

    @Test
    fun feeSummaryFlagsFeesInAnotherCurrency() {
        val fees = listOf(
            PortfolioFeeRecord("t1", "p", "a", 100_000_000, 0, fiatValue = 0.5, fiatCurrency = "usd"),
            PortfolioFeeRecord("t2", "p", "a", 100_000_000, 0, fiatValue = 0.4, fiatCurrency = "eur"),
            PortfolioFeeRecord("t3", "p", "a", 100_000_000, 0, fiatValue = null),
            PortfolioFeeRecord("t4", "other", "a", 100_000_000, 0, fiatValue = 9.0, fiatCurrency = "jpy"),
        )
        val summary = PortfolioCurrencies.feeSummary(fees, "p", "usd")
        assertEquals(3, summary.count)
        assertEquals(1, summary.unpricedCount)
        assertEquals(3.0, summary.totalKas, 1e-9)
        assertTrue(summary.fiatCurrencyMismatch)
        assertFalse(PortfolioCurrencies.feeSummary(fees.take(1) + fees[2], "p", "usd").fiatCurrencyMismatch)
        assertEquals(0, PortfolioCurrencies.feeSummary(fees, null, "usd").count)
    }

    // -- CSV keeps each row's currency

    @Test
    fun csvHeaderNamesTheFilesCurrency() {
        assertEquals("eur", PortfolioCurrencies.csvHeaderCurrency(listOf("Date (UTC+0:00)", "Token", "Price (EUR)", "Total value (EUR)")))
        assertEquals("usd", PortfolioCurrencies.csvHeaderCurrency(listOf("Date (UTC-4:00)", "Price (USD)")))
        // "UTC" is not a currency, and a column that isn't a price or value doesn't count
        assertNull(PortfolioCurrencies.csvHeaderCurrency(listOf("Date (UTC+0:00)", "Fee (EUR)")))
        assertNull(PortfolioCurrencies.csvHeaderCurrency(listOf("Price (XYZ)")))
        assertEquals("jpy", PortfolioCurrencies.knownCode(" JPY "))
        assertNull(PortfolioCurrencies.knownCode("usdt"))
    }

    @Test
    fun exportNamesTheRowsSharedCurrencyAndEachRowsOwn() {
        val utc = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val oneCurrency = PortfolioRepository.buildCsv(listOf(tx(currency = "eur")), "P", "usd", utc)
        val lines = oneCurrency.trim().lines()
        assertEquals(
            "Date (UTC+0:00),Token,Type,Price (EUR),Amount,Total value (EUR),Fee,Fee Currency,Notes,Portfolio,Currency,Source Address,Source Transaction",
            lines[0]
        )
        // no source: two empty columns after Currency (iOS f5def5c8)
        assertTrue(lines[1].endsWith("\"0.00\",\"EUR\",\"\",\"P\",\"EUR\",\"\",\"\""))

        val mixed = PortfolioRepository.buildCsv(
            listOf(tx(currency = "eur"), tx(id = "b", currency = null, time = 1000)), "P", "gbp", utc
        ).trim().lines()
        assertTrue(mixed[0].contains("Price (GBP)"))
        assertTrue(mixed[1].endsWith("\"EUR\",\"\",\"\""))
        assertTrue(mixed[2].endsWith("\"GBP\",\"\",\"\"")) // unstamped: the app's
    }

    /** Audit 2026-12-07 L17: a switch to a currency with no saved price shows "--", never the old one's. */
    @Test
    fun `a price in another currency never stays after a switch`() {
        assertTrue(PortfolioViewModel.keepsShownPrice("usd", "usd"))
        assertFalse(PortfolioViewModel.keepsShownPrice("usd", "jpy"))
        // nothing shown yet: nothing to keep
        assertFalse(PortfolioViewModel.keepsShownPrice(null, "usd"))
    }
}
