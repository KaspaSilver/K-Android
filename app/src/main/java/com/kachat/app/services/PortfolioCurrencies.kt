package com.kachat.app.services

import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioFeeSummary
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.repository.isPricePending
import com.kachat.app.ui.screens.AppCurrency

/**
 * Portfolio entries carry their currency (iOS e0ecf6ec, audit 2026-11-29): the rules that keep a
 * currency switch from quietly adding one currency to another. Pure, for the view model, the
 * repository and their tests. Currency codes are the app's lowercase ones ("usd").
 */
object PortfolioCurrencies {

    /** [code] when it is one of the app's currencies (any case, lowercased), else null. */
    fun knownCode(code: String?): String? {
        val lowered = code?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        return AppCurrency.entries.firstOrNull { it.code == lowered }?.code
    }

    /**
     * True when a buy or sell's fiat amount is in another currency than [currencyCode], so its
     * sums can't be shown as one figure. Rows whose price is still loading are left out: they
     * count 0 and the backfill prices them in the app currency. Of transfers only one in counts
     * (what came in is worth something that day). iOS
     * `PortfolioViewModel.hasFiatCurrencyMismatch`.
     */
    fun hasFiatCurrencyMismatch(transactions: List<PortfolioTransactionEntity>, currencyCode: String): Boolean =
        transactions.any { tx -> com.kachat.app.models.PortfolioType.countsFiat(tx.type) && !isPricePending(tx.notes) && !tx.fiatIsIn(currencyCode) }

    /** Fees saved before they carried their currency get [currencyCode], once - only priced ones
     *  (an unpriced fee is stamped when the backfill prices it). iOS `stampLegacyCurrencies`. */
    fun stampLegacyFees(fees: List<PortfolioFeeRecord>, currencyCode: String): List<PortfolioFeeRecord> =
        fees.map { if (it.fiatValue != null && it.fiatCurrency == null) it.copy(fiatCurrency = currencyCode) else it }

    /** The Fees Spent card's numbers for [activePortfolioId], with [PortfolioFeeSummary.fiatCurrencyMismatch]
     *  set when a priced fee is in another currency than [currencyCode] (iOS `feeSummary`). */
    fun feeSummary(fees: List<PortfolioFeeRecord>, activePortfolioId: String?, currencyCode: String): PortfolioFeeSummary {
        if (activePortfolioId == null) return PortfolioFeeSummary()
        var totalKas = 0.0
        var totalFiat = 0.0
        // several addresses can have paid for one transaction (iOS 7eafb246)
        val transactions = HashSet<String>()
        var unpriced = 0
        var mismatch = false
        for (fee in fees) {
            if (fee.portfolioId != activePortfolioId) continue
            totalKas += fee.amountKas
            transactions += fee.txId
            val fiat = fee.fiatValue
            if (fiat != null) {
                totalFiat += fiat
                if (fee.fiatCurrency != null && fee.fiatCurrency != currencyCode) mismatch = true
            } else {
                unpriced++
            }
        }
        return PortfolioFeeSummary(totalKas, totalFiat, transactions.size, unpriced, mismatch)
    }

    /** The fees that come out of what [rows] hold: those their addresses paid, each once. An address with no row
     *  left in the portfolio has none (iOS 7eafb246 `countedFees`). */
    fun countedFees(fees: List<PortfolioFeeRecord>, rows: List<PortfolioTransactionEntity>): List<PortfolioFeeRecord> {
        if (fees.isEmpty()) return emptyList()
        val followed = rows.mapNotNullTo(HashSet()) { row -> row.sourceAddress?.let { row.portfolioId to it.lowercase() } }
        val seen = HashSet<Pair<String, String>>()
        return fees.filter { fee ->
            val address = fee.sourceAddress.lowercase()
            (fee.portfolioId to address) in followed && seen.add(address to fee.txId)
        }
    }

    /**
     * The currency a CSV header's money columns name - "Total value (EUR)", as CoinMarketCap
     * writes it - when it's one the app has. iOS `headerCurrency`.
     */
    fun csvHeaderCurrency(headerFields: List<String>): String? {
        for (field in headerFields) {
            if (!field.contains("value", ignoreCase = true) && !field.contains("price", ignoreCase = true)) continue
            val open = field.lastIndexOf('(')
            val close = field.lastIndexOf(')')
            if (open < 0 || close < 0 || open >= close) continue
            knownCode(field.substring(open + 1, close))?.let { return it }
        }
        return null
    }

    /**
     * The currency named for an export's header: the rows' own when they share one (it always said
     * USD, whatever they were in), else the app's (iOS e0ecf6ec `exportCsv`). Uppercase, as written.
     */
    fun csvExportHeaderCode(transactions: List<PortfolioTransactionEntity>, appCurrencyCode: String): String {
        val codes = transactions.map { it.fiatCurrency ?: appCurrencyCode }.toSet()
        return (codes.singleOrNull() ?: appCurrencyCode).uppercase()
    }
}
