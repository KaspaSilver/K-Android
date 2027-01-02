package com.kachat.app.models

import androidx.room.Entity

/**
 * A buy or sell in the KAS portfolio tracker — either manually entered, or auto-imported from a
 * Kaspa address's on-chain history via "Add Kaspa Address" ([sourceAddress]/[sourceTxId] set).
 * On-chain auto-import is a deliberate, explicit opt-in: an address's transaction history can't
 * distinguish a real trade from an ordinary incoming/outgoing KaChat payment or Kaspa protocol
 * overhead like message self-stashes, so every send/receive on the address is imported as-is
 * (received = buy, sent = sell) with no attempt to filter those out — manual entry remains the
 * default, filtered-by-nothing-because-you-typed-it-yourself path, the same model CoinMarketCap's
 * own portfolio feature uses.
 *
 * Scoped per wallet address (v27->v28 migration) — each account gets its own ledger, matching
 * how contacts/messages/broadcasts/groups are already scoped, rather than mixing every
 * account's manual entries into one shared list. Rows from before the migration have
 * `walletAddress = ""`; [com.kachat.app.repository.PortfolioRepository] claims them for
 * whichever account first loads Portfolio post-upgrade.
 *
 * Further scoped within a wallet to one of up to 5 named [PortfolioEntity] ledgers via
 * [portfolioId] (v28->v29 migration). Rows from before that migration have `portfolioId = ""`;
 * [com.kachat.app.repository.PortfolioRepository] claims them for the wallet's default portfolio.
 */
@Entity(tableName = "portfolio_transactions", primaryKeys = ["id"])
data class PortfolioTransactionEntity(
    val id: String,
    val walletAddress: String = "",
    val portfolioId: String = "",
    /** One of [PortfolioType]. A transfer is KAS moved between your own addresses - sent
     *  away and brought back later, or between two wallets. A record only: it changes neither
     *  holdings nor cost basis nor profit, so marking both ends of a move as transfers keeps the
     *  portfolio right (iOS 7423330). */
    val type: String,
    val amountSompi: Long,     // KAS amount, sompi — matches how amounts are stored everywhere else in the app
    val fiatValue: Double,     // total USD paid (buy) or received (sell) for this transaction
    val timestampMillis: Long,
    val notes: String? = null,
    // v29->v30 migration. Null for manual/CSV rows. sourceTxId exists purely so re-importing the
    // same address only adds transactions not already present for it (deduped by on-chain tx id).
    val sourceAddress: String? = null,
    val sourceTxId: String? = null,
    /** When this row was last added or changed on any device - how Nextcloud Automatic Sync
     *  picks between two copies (NEXTCLOUD_SYNC.md section 5, Portfolios). Stamped on save by
     *  [com.kachat.app.services.PortfolioLedgerStore]; null for rows saved before sync existed
     *  (v41->v42 migration). iOS `PortfolioTransaction.updatedAt`. */
    val updatedAtMillis: Long? = null,
    /** The currency [fiatValue] is in (the app currency's lowercase code, "usd"). Null only on
     *  rows saved before it existed (v46->v47 migration), which
     *  [com.kachat.app.services.PortfolioLedgerStore.stampLegacyCurrencies] stamps once with the
     *  app's currency at that moment. Without it a switch from USD to EUR added dollars bought to
     *  euros held and called the sum EUR (iOS e0ecf6ec `fiatCurrency`, audit 2026-11-29). */
    val fiatCurrency: String? = null,
) {
    /** True when [fiatValue] can be added to figures in [currencyCode]: same currency, or not yet
     *  known (legacy rows are stamped on load, so that's only ever a moment). iOS `fiatIsIn`. */
    fun fiatIsIn(currencyCode: String): Boolean = fiatCurrency == null || fiatCurrency == currencyCode
}

/** [PortfolioTransactionEntity.type]'s values, iOS `PortfolioTransactionType`'s raw ones. */
object PortfolioType {
    const val BUY = "buy"
    const val SELL = "sell"
    const val TRANSFER = "transfer"
    /** Kaspa that came from, or went to, another address of the same seed phrase that the portfolio doesn't
     *  follow (iOS 7eafb246, owner 2027-01-01: a move isn't a sale). It changes the holdings, and its cost goes
     *  with it: no proceeds, no profit. Written by an address import. */
    const val TRANSFER_IN = "transferIn"
    const val TRANSFER_OUT = "transferOut"

    val all = listOf(BUY, SELL, TRANSFER, TRANSFER_IN, TRANSFER_OUT)

    /** Moved between your own addresses, whichever way. */
    fun isTransfer(type: String): Boolean = type != BUY && type != SELL

    /** Its money is part of what was paid or taken out. What moved out takes its cost along instead. */
    fun countsFiat(type: String): Boolean = type == BUY || type == SELL || type == TRANSFER_IN

    /** [sompi] as it counts in the holdings: what left is negative, a transfer within the portfolio 0. */
    fun signed(type: String, sompi: Long): Long = when (type) {
        BUY, TRANSFER_IN -> sompi
        SELL, TRANSFER_OUT -> -sompi
        else -> 0L
    }

    /** The type a CSV's Type column names, any case: an export from here says "transferIn"; CoinMarketCap's
     *  "Transfer In" and "Transfer Out" are both a plain transfer. Null for any other. */
    fun fromCsv(text: String): String? {
        val lowered = text.trim().lowercase()
        return all.firstOrNull { it.lowercase() == lowered } ?: TRANSFER.takeIf { lowered.startsWith(it) }
    }
}

val PortfolioTransactionEntity.signedSompi: Long get() = PortfolioType.signed(type, amountSompi)

/** The Kaspa transaction this row is, shown on a row of its own (iOS e296b0d8, owner 2027-01-01). Null for one
 *  typed by hand, and for a ChangeNOW swap, whose id is the exchange's. */
val PortfolioTransactionEntity.transactionId: String? get() = transactionIdIn(sourceTxId)

private fun transactionIdIn(sourceTxId: String?): String? =
    sourceTxId?.substringAfterLast(':')
        ?.takeIf { id -> id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' } }

/** [notes] without the transaction ID builds from 2026-12-04 to 2027-01-01 wrote there, alone, before the
 *  price marker, or after a kUSDT swap's words. What somebody typed stays (iOS e296b0d8). */
fun noteWithoutTransactionId(notes: String?, sourceTxId: String?): String? {
    val id = transactionIdIn(sourceTxId) ?: return notes
    return when {
        notes == null || notes == id -> null
        notes.startsWith("$id · ") -> notes.removePrefix("$id · ")
        notes == "kUSDT swap (Trestly) $id" -> "kUSDT swap (Trestly)"
        else -> notes
    }
}

/** The row as it's read: [noteWithoutTransactionId]. */
fun PortfolioTransactionEntity.withoutTransactionIdNote(): PortfolioTransactionEntity {
    val note = noteWithoutTransactionId(notes, sourceTxId)
    return if (note == notes) this else copy(notes = note)
}

/**
 * One of up to 5 named, independent buy/sell ledgers a wallet can have — e.g. "Investing",
 * "Long Term" — all still tracking the same on-chain wallet/address. Only the manually-entered
 * transaction ledger and its derived P&L are separated per portfolio; nothing about the wallet
 * itself (balance, address, keys) changes based on which portfolio is active. Mirrors
 * [PortfolioTransactionEntity]'s wallet-scoping, keyed by [walletAddress].
 */
@Entity(tableName = "portfolios", primaryKeys = ["id"])
data class PortfolioEntity(
    val id: String,
    val walletAddress: String,
    val name: String,
    val sortOrder: Int,
    val createdAtMillis: Long,
    /** Last created, renamed or moved on any device (Nextcloud sync); null for a list saved
     *  before sync existed, and for the "Portfolio 1" a fresh wallet is seeded with until it is
     *  touched (v41->v42 migration). iOS `Portfolio.updatedAt`. */
    val updatedAtMillis: Long? = null
)

/**
 * A network fee one of a portfolio's imported addresses paid on a transaction it sent - messages,
 * handshakes and payments alike. Recorded by the address import beside the buy/sell rows and
 * totalled on the Fees Spent card. [fiatValue] is the fee at that day's KAS price, null until
 * that price is known (the background backfill fills it in like a row's). Mirrors iOS
 * `PortfolioFeeRecord` (61eff0f).
 */
data class PortfolioFeeRecord(
    val txId: String,
    val portfolioId: String,
    val sourceAddress: String,
    val amountSompi: Long,
    val timestampMillis: Long,
    val fiatValue: Double? = null,
    /** The currency [fiatValue] is in (lowercase code); null on records saved before it existed,
     *  stamped on load like a row's (iOS e0ecf6ec, audit 2026-11-29). */
    val fiatCurrency: String? = null,
) {
    val amountKas: Double get() = amountSompi / 100_000_000.0
}

/** The Fees Spent card's numbers for one portfolio. */
data class PortfolioFeeSummary(
    val totalKas: Double = 0.0,
    /** Only fees whose day's price is known; [unpricedCount] says how many are still missing. */
    val totalFiat: Double = 0.0,
    val count: Int = 0,
    val unpricedCount: Int = 0,
    /** Some priced fee is in another currency than the app's, so [totalFiat] isn't one figure and
     *  the card shows a dash instead (iOS e0ecf6ec, audit 2026-11-29). */
    val fiatCurrencyMismatch: Boolean = false,
)

/**
 * Realized profit and loss for one calendar year: every sell dated in that year, against the cost
 * of the KAS it sold, taken from the oldest buys first (FIFO). Buys from earlier years still
 * count as lots - only the sells are limited to the year. Mirrors iOS `RealizedPL`.
 */
data class RealizedPL(
    val year: Int,
    val proceeds: Double = 0.0,
    val costBasis: Double = 0.0,
    val sellCount: Int = 0,
    /** KAS those sells sold beyond every buy on record - counted at zero cost, so it adds to the
     *  gain. Usually KAS that came in from somewhere the portfolio doesn't track. */
    val uncoveredKas: Double = 0.0,
    /** Rows in the calculation whose price is still loading (they count as 0 until it lands). */
    val pendingPriceCount: Int = 0,
    /** A buy or sell is recorded in another currency than the app's: the sums would mix the two,
     *  so the card shows a dash instead (iOS e0ecf6ec, audit 2026-11-29). */
    val fiatCurrencyMismatch: Boolean = false,
) {
    val amount: Double get() = proceeds - costBasis

    /** Buys or sells in another currency can't be netted against this one: the figures read "—". */
    val isMixed: Boolean get() = fiatCurrencyMismatch && sellCount > 0

    companion object {
        /** What [years] come to together (iOS e0b9b90f `allTime`). */
        fun allTime(years: List<RealizedPL>): RealizedPL = RealizedPL(
            year = 0,
            proceeds = years.sumOf { it.proceeds },
            costBasis = years.sumOf { it.costBasis },
            sellCount = years.sumOf { it.sellCount },
            fiatCurrencyMismatch = years.any { it.isMixed },
        )
    }
}
