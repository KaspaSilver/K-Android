package com.kachat.app.repository

import com.kachat.app.R
import com.kachat.app.util.tr
import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.services.CoinGeckoApi
import com.kachat.app.services.ColdStorageAddressDiscovery
import com.kachat.app.services.PortfolioManager
import com.kachat.app.services.WalletManager
import com.kachat.app.services.database.KaChatDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import retrofit2.HttpException
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong

/**
 * KAS portfolio tracker — a manual buy/sell ledger plus current/historical price from
 * CoinGecko's free public API (same source Kaspium's wallet uses for its own price display).
 * Entries are normally user-entered (an address's transaction history can't reliably distinguish
 * a real purchase from an ordinary payment, matching CoinMarketCap's own portfolio feature), but
 * [importAddress] offers an explicit opt-in on-chain auto-import for users who want every
 * send/receive on an address treated as a trade with no filtering — see its doc comment.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class PortfolioRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: KaChatDatabase,
    private val coinGeckoApi: CoinGeckoApi,
    private val walletManager: WalletManager,
    private val portfolioManager: PortfolioManager,
    private val coldStorageAddressDiscovery: ColdStorageAddressDiscovery,
    // Every ledger-row and fee write goes through it, stamped (iOS PortfolioViewModel.persist /
    // persistFees); portfolios stay on the phone (K has no Nextcloud of its own since 5.6).
    private val ledgerStore: com.kachat.app.services.PortfolioLedgerStore,
    // The app currency, for a price backfill no screen started (after a restore).
    private val settings: AppSettingsRepository,
    // A Cold Storage address's account: change to its other addresses isn't a sale (iOS f5def5c8).
    private val coldStorageManager: com.kachat.app.services.ColdStorageManager,
) {
    /** The swap keys a Kaspa transaction may already be in a portfolio under, from the signed-in
     *  account's saved Buy/Sell History (iOS `SwapService.portfolioKeys(forKaspaTxId:)`, audit
     *  2026-12-01-2 M11). */
    fun swapPortfolioKeys(kaspaTxId: String): List<String> =
        try {
            com.kachat.app.services.SwapService.portfolioKeys(context, walletManager.activeAddressFlow.value, kaspaTxId)
        } catch (e: Exception) {
            listOf(com.kachat.app.services.SwapService.swapSourceTxId(kaspaTxId))
        }

    /** The wallet's own chatting address - "Add Chatting Address" imports it (iOS 61eff0f). */
    /** A ledger save the database refused (iOS 1c54aa68, audit 2026-12-10-6 R2). */
    val ledgerWriteFailures: kotlinx.coroutines.flow.SharedFlow<Unit> get() = ledgerStore.writeFailures

    /** The active wallet, as Portfolio's notice is that account's. */
    val activeAddress: kotlinx.coroutines.flow.StateFlow<String?> get() = walletManager.activeAddressFlow

    fun chattingAddress(): String? = walletManager.activeAddressFlow.value?.takeIf { it.isNotBlank() }

    /** Every portfolio's rows for the active wallet - what "already in another portfolio"
     *  checks look across (iOS checks its whole transactions list, not the active portfolio). */
    fun getAllTransactionsForActiveWallet(): Flow<List<PortfolioTransactionEntity>> =
        walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList())
            else database.portfolioDao().getAllTransactionsForWallet(address)
        }

    // -------------------------------------------------------------------------
    // Fees (iOS 61eff0f): network fees imported addresses paid, stored per wallet beside the
    // ledger - one JSON list per wallet, kept by PortfolioLedgerStore.
    // -------------------------------------------------------------------------

    fun loadFees(walletAddress: String): List<PortfolioFeeRecord> = ledgerStore.loadFees(walletAddress)

    private fun updateFees(walletAddress: String, transform: (List<PortfolioFeeRecord>) -> List<PortfolioFeeRecord>) =
        ledgerStore.updateFees(walletAddress, transform)

    /** Every portfolio's fees for the active wallet; re-emits on a wallet switch or a save. */
    fun getFeesForActiveWallet(): Flow<List<PortfolioFeeRecord>> =
        walletManager.activeAddressFlow.flatMapLatest { address ->
            ledgerStore.feeVersion.map { if (address == null) emptyList() else loadFees(address) }
        }

    /** A deleted portfolio's fees go with it (iOS forgetPortfolio). */
    fun forgetPortfolioFees(portfolioId: String) {
        updateFees(walletManager.getAddress()) { fees -> fees.filter { it.portfolioId != portfolioId } }
    }

    /**
     * Moves one row to another of this wallet's portfolios - the same record, keeping its id and
     * source, so a later "Add to Portfolio" of the same transaction still recognises it wherever
     * it now lives (iOS b438f2d).
     */
    suspend fun moveTransaction(id: String, toPortfolioId: String) {
        val row = database.portfolioDao().getAllTransactionsForWallet(walletManager.getAddress()).first()
            .firstOrNull { it.id == id } ?: return
        if (row.portfolioId == toPortfolioId) return
        ledgerStore.saveTransaction(row.copy(portfolioId = toPortfolioId))
    }

    /**
     * Whichever portfolio is currently active within whichever wallet is currently active —
     * re-emits automatically on either switching, same pattern as BroadcastRepository/
     * GroupRepository. Pre-wallet-scoping rows (walletAddress="") are claimed first, then
     * pre-portfolio-scoping rows (portfolioId="") are claimed for the wallet's default portfolio
     * — a very old install upgrading straight from before either migration needs both claims in
     * that order.
     */
    fun getTransactions(): Flow<List<PortfolioTransactionEntity>> {
        return combine(walletManager.activeAddressFlow, portfolioManager.activePortfolioIdFlow) { address, portfolioId ->
            address to portfolioId
        }.flatMapLatest { (address, portfolioId) ->
            if (address == null || portfolioId == null) {
                flowOf(emptyList())
            } else {
                database.portfolioDao().claimUnscopedTransactions(address)
                database.portfolioDao().claimUnscopedPortfolio(address, portfolioId)
                // Rows and fees from before entries carried their currency get the app's now,
                // once (iOS e0ecf6ec setCurrentWallet -> stampLegacyCurrencies).
                ledgerStore.stampLegacyCurrencies(address, settings.currency.first())
                ledgerStore.fillTransactionIdNotesOnce(address)
                database.portfolioDao().getTransactions(address, portfolioId)
            }
        }
    }

    /** Every portfolio's transactions for the current wallet, unfiltered — used by the picker header to compute every portfolio's card simultaneously. */
    fun getAllTransactionsForWallet(): Flow<List<PortfolioTransactionEntity>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList())
            else database.portfolioDao().getAllTransactionsForWallet(address)
        }
    }

    private suspend fun currentPortfolioId(): String? = portfolioManager.activePortfolioIdFlow.first()

    /**
     * [portfolioId] targets a specific ledger rather than whichever is active - "Add to
     * Portfolio" from an address history lets the user pick. [sourceAddress]/[sourceTxId] are set
     * when the row came from a real on-chain transaction, so a later add of the same transaction
     * is recognised instead of silently double-counting it.
     */
    suspend fun addTransaction(
        type: String,
        amountSompi: Long,
        fiatValue: Double,
        timestampMillis: Long = System.currentTimeMillis(),
        notes: String? = null,
        portfolioId: String? = null,
        sourceAddress: String? = null,
        sourceTxId: String? = null,
        /** What [fiatValue] was typed or priced in; null means the app's (iOS e0ecf6ec). */
        currency: String? = null,
    ): Boolean {
        val targetPortfolioId = portfolioId ?: currentPortfolioId() ?: return false
        val fiatCurrency = currency ?: settings.currency.first()
        // whether it was saved: Add to Portfolio's sheet never looks done when it isn't (iOS 1c54aa68, audit 2026-12-10-7)
        val saved = ledgerStore.saveTransaction(
            PortfolioTransactionEntity(
                id = UUID.randomUUID().toString(),
                walletAddress = walletManager.getAddress(),
                portfolioId = targetPortfolioId,
                type = type,
                amountSompi = amountSompi,
                fiatValue = fiatValue,
                timestampMillis = timestampMillis,
                notes = notes,
                sourceAddress = sourceAddress,
                sourceTxId = sourceTxId,
                fiatCurrency = fiatCurrency,
            )
        )
        // added unpriced (a swap for a coin that isn't money): priced by its date now (iOS
        // e0ecf6ec `confirmAddToPortfolio` starts the backfill)
        if (saved && isPricePending(notes)) startPriceBackfillIfNeeded(walletManager.getAddress())
        return saved
    }

    /**
     * Same [id] — Room's REPLACE conflict strategy on insert() means this overwrites the
     * existing row. Preserves the row's existing [PortfolioTransactionEntity.portfolioId] (an
     * edit never moves a transaction to a different portfolio) rather than re-stamping with
     * whatever's currently active.
     */
    suspend fun updateTransaction(
        id: String, type: String, amountSompi: Long, fiatValue: Double, timestampMillis: Long, notes: String? = null,
        /** The editor shows a row in its own currency, so the amount saved is in it too; null
         *  keeps the row's (else the app's). iOS e0ecf6ec. */
        currency: String? = null,
        /** Where the row came from, for one that has no source yet (a CSV row naming it, iOS
         *  f5def5c8); a row's own source always stays. */
        sourceAddress: String? = null,
        sourceTxId: String? = null,
    ) {
        val existingRow = database.portfolioDao().getAllTransactionsForWallet(walletManager.getAddress()).first()
            .firstOrNull { it.id == id }
        val existingPortfolioId = existingRow?.portfolioId
            ?: currentPortfolioId() ?: return
        ledgerStore.saveTransaction(
            PortfolioTransactionEntity(
                id = id,
                walletAddress = walletManager.getAddress(),
                portfolioId = existingPortfolioId,
                type = type,
                amountSompi = amountSompi,
                fiatValue = fiatValue,
                timestampMillis = timestampMillis,
                // a price typed while it was loading is the price: the marker goes, so the backfill
                // leaves it alone, and the transaction ID before it stays (iOS bbb15042)
                notes = if (fiatValue > 0 && isPricePending(notes)) settledNote(notes) else notes,
                // Kept through an edit: they are how a re-import of the address recognises this
                // row. Dropping them made the next import add the same transaction a second time -
                // as a sell again, undoing a sell the user had just marked a transfer (iOS 7423330).
                sourceAddress = existingRow?.sourceAddress ?: sourceAddress,
                sourceTxId = existingRow?.sourceTxId ?: sourceTxId,
                fiatCurrency = currency ?: existingRow?.fiatCurrency ?: settings.currency.first(),
            )
        )
    }

    suspend fun deleteTransaction(id: String) = ledgerStore.deleteTransactions(walletManager.getAddress(), listOf(id))

    /**
     * [PriceWithChange.change24hPercent] is nil only on a decode/response oddity, not treated as
     * a separate failure from the price fetch itself — CoinGecko returns both in the same call
     * (`include_24hr_change=true`), so there's no second request to independently fail.
     */
    data class PriceWithChange(val price: Double, val change24hPercent: Double?)

    /**
     * Wall-clock time before which CoinGecko told us not to retry (a 429's Retry-After header,
     * observed live at 59 seconds on the keyless tier) — null when no throttle window is known.
     * Callers scheduling a deferred retry should wait until this passes rather than retrying
     * blind; cleared on any successful request.
     */
    @Volatile
    var throttledUntilMillis: Long? = null
        private set

    private fun recordThrottleWindow(retryAfterSeconds: Double) {
        throttledUntilMillis = System.currentTimeMillis() + (retryAfterSeconds * 1000).toLong()
    }

    /**
     * Market cap and market-cap rank for KAS. Null on any failure - the caller keeps its last
     * good values rather than blanking a rank because one request timed out.
     */
    suspend fun getMarketStats(currency: String = "usd"): Pair<Double, Int?>? = try {
        val row = coinGeckoApi.getMarkets(vsCurrency = currency).firstOrNull()
        row?.marketCap?.let { it to row.marketCapRank }
    } catch (e: Exception) {
        null
    }

    /**
     * Null on any failure (offline, rate-limited, etc.) — callers fall back to the last-known price.
     * [currency] is the lowercase ISO 4217 code (Settings > Customization > Currency, defaults to "usd").
     *
     * A 429/5xx gets one in-place retry only when the server's Retry-After fits inside
     * [MAX_INLINE_RETRY_SECONDS] — CoinGecko's real throttle window is ~59s, and parking a
     * caller that long just holds a refresh spinner hostage. Longer windows are recorded in
     * [throttledUntilMillis] for the ViewModel's deferred retry instead. Successes persist to
     * [readPersistedPrice]'s cache so the UI can paint the last-known price instantly on the
     * next open even when every fetch in a session is throttled.
     */
    suspend fun getCurrentPriceUsd(currency: String = "usd"): PriceWithChange? {
        getCoinGeckoCurrentPrice(currency)?.let { return it }
        // Gate.io's spot ticker when CoinGecko doesn't answer, so a throttled CoinGecko doesn't leave an old price up
        // (iOS 1c54aa68 `CoinGeckoService.getCurrentPrice`, audit 2026-12-10-5 M8)
        val gate = com.kachat.app.services.GateSpotPrice.currentPrice(currency) ?: return null
        val result = PriceWithChange(gate.price, gate.change24h)
        persistCurrentPrice(result, currency)
        return result
    }

    private suspend fun getCoinGeckoCurrentPrice(currency: String): PriceWithChange? {
        repeat(2) { attempt ->
            try {
                val kaspa = coinGeckoApi.getSimplePrice(vsCurrencies = currency).kaspa
                val price = kaspa[currency] ?: return null
                val result = PriceWithChange(price, kaspa["${currency}_24h_change"])
                persistCurrentPrice(result, currency)
                throttledUntilMillis = null
                return result
            } catch (e: HttpException) {
                if (attempt > 0 || (e.code() != 429 && e.code() < 500)) return null
                val retryAfterSeconds = retryAfterSeconds(e.response()?.headers()?.get("Retry-After"))
                if (retryAfterSeconds > MAX_INLINE_RETRY_SECONDS) {
                    recordThrottleWindow(retryAfterSeconds)
                    return null
                }
                delay((retryAfterSeconds * 1000).toLong())
            } catch (e: Exception) {
                // Includes coroutine cancellation mid-request — bail out quietly, same
                // "degrade gracefully" contract as getPriceHistory.
                return null
            }
        }
        return null
    }

    /**
     * All-time history. CoinGecko's keyless tier refuses anything past 365 days (error 10012),
     * so [days] = [ALL_TIME_DAYS] draws the older part from Gate.io's daily KAS_USDT closes -
     * public, no key, trading there since 2023-03-21 - with CoinGecko's own last 365 days sitting
     * on top unchanged. Gate quotes USDT: the older points are scaled into the chosen currency by
     * the ratio at the seam (CoinGecko's first point over Gate's close for that day), exact for
     * dollars and a constant-rate approximation for anything else. Daily granularity throughout
     * (iOS be477d1).
     */
    private suspend fun getAllTimeHistory(currency: String): List<Pair<Long, Double>> {
        val recent = getPriceHistory(365, currency)
        val gate = fetchGateDailyCloses("KAS_USDT")
        if (gate.isEmpty()) return recent
        // In bitcoin the older part is KAS/USDT over BTC/USDT for the same day - a constant
        // ratio would be wrong across years in which bitcoin itself moved several times over
        // (iOS `fetchAllTimeHistory`).
        if (currency == "btc") {
            val bitcoinByDay = fetchGateDailyCloses("BTC_USDT").toMap()
            val inBitcoin = gate.mapNotNull { (time, kas) ->
                val bitcoin = bitcoinByDay[time]?.takeIf { it > 0 } ?: return@mapNotNull null
                time to kas / bitcoin
            }
            val firstRecent = recent.firstOrNull() ?: return inBitcoin
            return inBitcoin.filter { it.first < firstRecent.first } + recent
        }
        val firstRecent = recent.firstOrNull() ?: return if (currency == "usd") gate else emptyList()
        val anchor = gate.lastOrNull { it.first <= firstRecent.first } ?: gate.last()
        val ratio = if (anchor.second > 0) firstRecent.second / anchor.second else 1.0
        val older = gate.filter { it.first < firstRecent.first }.map { it.first to it.second * ratio }
        return older + recent
    }

    /** Gate.io daily closes for [pair], oldest first, paged backwards until the listing. */
    private suspend fun fetchGateDailyCloses(pair: String): List<Pair<Long, Double>> =
        fetchGateCandles(pair, interval = "1d", intervalSeconds = 86_400, pointCount = 6000)

    /**
     * Gate.io candle closes for [pair] at [interval], oldest first, the newest [pointCount] of
     * them, paged backwards 1000 at a time and stopping early where the listing begins (iOS
     * `fetchGateCandles`). Row shape: [time, quote volume, close, high, low, open, ...].
     * (timestampMillis, close) pairs; empty on any failure.
     */
    private suspend fun fetchGateCandles(
        pair: String,
        interval: String,
        intervalSeconds: Long,
        pointCount: Int,
    ): List<Pair<Long, Double>> = withContext(Dispatchers.IO) {
        val closes = sortedMapOf<Long, Double>()
        var to = System.currentTimeMillis() / 1000
        var remaining = pointCount
        for (page in 0 until 8) {
            if (remaining <= 0) break
            val limit = minOf(1000, remaining)
            val url = "https://api.gateio.ws/api/v4/spot/candlesticks" +
                "?currency_pair=$pair&interval=$interval&limit=$limit&to=$to"
            val body = try {
                val connection = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.useCaches = false
                try {
                    if (connection.responseCode != 200) null
                    else connection.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    connection.disconnect()
                }
            } catch (e: Exception) {
                null
            } ?: break
            val rows = try {
                Gson().fromJson(body, Array<Array<String>>::class.java)
            } catch (e: Exception) {
                null
            }
            if (rows.isNullOrEmpty()) break
            var earliest = to
            for (row in rows) {
                if (row.size < 3) continue
                val time = row[0].toLongOrNull() ?: continue
                val close = row[2].toDoubleOrNull() ?: continue
                closes[time] = close
                earliest = minOf(earliest, time)
            }
            remaining -= rows.size
            if (rows.size < limit || earliest >= to) break
            to = earliest - intervalSeconds
        }
        closes.map { it.key * 1000 to it.value }
    }

    /**
     * The same range from Gate.io when CoinGecko will not serve it (iOS `fetchGateHistory`):
     * 5-minute candles for a day, hourly for 90 days, daily beyond. Gate quotes USDT, which is
     * the dollar series; bitcoin divides by the BTC/USDT candle for candle; any other currency is
     * scaled by the ratio of the latest known KAS price in it ([spotHint]) to Gate's latest close
     * - a constant-rate approximation, and without a spot to scale by there is no series.
     */
    private suspend fun fetchGateHistory(days: Int, currency: String, spotHint: Double?): List<Pair<Long, Double>> {
        val (interval, seconds, count) = when {
            days <= 1 -> Triple("5m", 300L, 288)
            days <= 90 -> Triple("1h", 3600L, days * 24)
            else -> Triple("1d", 86_400L, days)
        }
        val kas = fetchGateCandles("KAS_USDT", interval, seconds, count)
        if (kas.isEmpty()) return emptyList()
        return when (currency) {
            "usd" -> kas
            "btc" -> {
                val bitcoinByTime = fetchGateCandles("BTC_USDT", interval, seconds, count).toMap()
                kas.mapNotNull { (time, value) ->
                    val bitcoin = bitcoinByTime[time]?.takeIf { it > 0 } ?: return@mapNotNull null
                    time to value / bitcoin
                }
            }
            else -> {
                val latest = kas.last().second
                if (spotHint == null || spotHint <= 0 || latest <= 0) return emptyList()
                val ratio = spotHint / latest
                kas.map { it.first to it.second * ratio }
            }
        }
    }

    /**
     * CoinGecko first, Gate.io when it refuses (its keyless tier throttles bursts for a stretch,
     * and a range used to stay blank for as long as that lasted). [spotHint] is the latest known
     * KAS price in [currency], for Gate's non-dollar scaling. iOS `getPriceHistory(days:currency:spotHint:)`.
     */
    suspend fun getPriceHistory(days: Int = 30, currency: String = "usd", spotHint: Double? = null): List<Pair<Long, Double>> {
        // All-time is not a CoinGecko range - it is Gate.io's history with CoinGecko's year on top.
        if (days == ALL_TIME_DAYS) return getAllTimeHistory(currency)
        val fromCoinGecko = fetchCoinGeckoHistory(days, currency)
        if (fromCoinGecko.isNotEmpty()) return fromCoinGecko
        return fetchGateHistory(days, currency, spotHint)
    }

    /**
     * (timestampMillis, price) pairs in [currency], oldest first — empty on failure rather than
     * throwing, so callers must not blindly overwrite existing cached history with an empty
     * result (see [com.kachat.app.viewmodels.PortfolioViewModel]'s fetchPriceHistory).
     *
     * CoinGecko's keyless tier throttles bursts hard (429 for a stretch after just a few rapid
     * calls) — a launch plus a couple of chart-range taps was enough to make every subsequent
     * range fetch come back empty, leaving the chart stuck on whatever range loaded first. A
     * 429/5xx here gets one in-place retry when Retry-After fits [MAX_INLINE_RETRY_SECONDS];
     * a longer window is recorded in [throttledUntilMillis] for a deferred retry instead.
     */
    private suspend fun fetchCoinGeckoHistory(days: Int, currency: String): List<Pair<Long, Double>> {
        repeat(2) { attempt ->
            try {
                return coinGeckoApi.getMarketChart(vsCurrency = currency, days = days).prices.mapNotNull { point ->
                    if (point.size < 2) null else point[0].toLong() to point[1]
                }
            } catch (e: HttpException) {
                if (attempt > 0 || (e.code() != 429 && e.code() < 500)) return emptyList()
                val retryAfterSeconds = retryAfterSeconds(e.response()?.headers()?.get("Retry-After"))
                if (retryAfterSeconds > MAX_INLINE_RETRY_SECONDS) {
                    // The real window (observed: 59s) doesn't fit an in-place park — capping the
                    // delay at 10s just guaranteed the retry landed inside the window and failed
                    // too. Record the window for the ViewModel's deferred retry and bail now.
                    recordThrottleWindow(retryAfterSeconds)
                    return emptyList()
                }
                delay((retryAfterSeconds * 1000).toLong())
            } catch (e: Exception) {
                // Includes coroutine cancellation mid-request — bail out quietly, same
                // "degrade gracefully" contract as getCurrentPriceUsd.
                return emptyList()
            }
        }
        return emptyList()
    }

    // -------------------------------------------------------------------------
    // Persistent price-history cache (10-minute TTL)
    // -------------------------------------------------------------------------
    //
    // CoinGecko's keyless tier throttles bursts aggressively — a cold launch already costs a few
    // calls, so cycling chart ranges could exhaust the limit and leave every new range's fetch
    // returning empty, with the chart stuck showing the first range's ~1-day curve no matter
    // which range was selected. Persisting each (currency, days) history for 10 minutes makes
    // range cycling free after the first fetch (and across relaunches), and on a failed fetch the
    // stale copy for the *requested* range still beats showing the wrong range. Storage is a
    // One JSON file per (currency, days) series, NOT a SharedPreferences entry. Seven ranges
    // across the app currency and up to four comparison pairs, at up to 6000 points each, all
    // used to live in one prefs file - and SharedPreferences loads the whole file on first
    // access and rewrites the whole file on every apply(), so reading one day of prices meant
    // parsing every series ever cached, and writing one meant serialising them all again
    // (iOS 584e6eb). A file per series reads and writes only what was asked for.
    //
    // Reads stay synchronous because the callers are not suspend functions, so the first read of
    // a series still touches disk on the calling thread - but it is one small file rather than
    // the whole multi-megabyte blob, and every read after it is served from memory. Writes go
    // out on an IO scope and land atomically via a temp file and a rename, so a kill mid-write
    // leaves the previous series intact rather than a half-written one.
    //
    // The freshness policy (TTL check, stale fallback) lives with the caller - see
    // PortfolioViewModel's fetchPriceHistory.

    /** Gson payload persisted per (currency, days) — [t] = timestampMillis, [p] = price, kept short since a 365-day history is thousands of points. */
    // Field names kept by proguard-rules.pro (audit 2026-11-27 L1); @SerializedName pins them too.
    private data class StoredPricePoint(@SerializedName("t") val t: Long, @SerializedName("p") val p: Double)
    private data class StoredPriceHistory(
        @SerializedName("fetchedAt") val fetchedAt: Long,
        @SerializedName("points") val points: List<StoredPricePoint>?,
    )

    /** A previously fetched history plus when it was fetched, so callers can apply their own freshness policy (see [PRICE_HISTORY_CACHE_TTL_MILLIS]). */
    data class PersistedPriceHistory(val fetchedAtMillis: Long, val points: List<Pair<Long, Double>>)

    private val priceHistoryPrefs = context.getSharedPreferences(PRICE_HISTORY_PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    /** Under noBackupFilesDir: the counterpart of iOS putting these in Application Support with
     *  the backup flag cleared. Nothing here is worth restoring - it is all refetchable. */
    private val priceHistoryDir: File by lazy {
        File(context.noBackupFilesDir, "price_history").apply { mkdirs() }
    }

    /** Parsed series held in memory, so only the first read of each touches disk. */
    private val priceHistoryMemory = java.util.concurrent.ConcurrentHashMap<String, PersistedPriceHistory>()

    private val priceHistoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kachat.app.util.StartupSafety.logOnlyHandler("PortfolioRepository"))

    init {
        priceHistoryScope.launch { runCatching { migrateLegacyPriceHistoryEntries() } }
    }

    private fun priceHistoryCacheKey(days: Int, currency: String) = "kachat_price_history_${currency}_$days"

    private fun priceHistoryFile(days: Int, currency: String) =
        File(priceHistoryDir, priceHistoryCacheKey(days, currency) + ".json")

    /** Null when nothing was ever persisted for this (currency, days) — or the payload is corrupt/empty, which callers treat the same way. */
    fun readPersistedPriceHistory(days: Int, currency: String): PersistedPriceHistory? {
        val key = priceHistoryCacheKey(days, currency)
        priceHistoryMemory[key]?.let { return it }
        val file = priceHistoryFile(days, currency)
        if (!file.exists()) return null
        return try {
            val stored = gson.fromJson(file.readText(), StoredPriceHistory::class.java) ?: return null
            if (stored.points.isNullOrEmpty()) return null
            PersistedPriceHistory(stored.fetchedAt, stored.points.map { it.t to it.p })
                .also { priceHistoryMemory[key] = it }
        } catch (e: Exception) {
            // A corrupt series is not worth keeping around to fail again on the next launch.
            runCatching { file.delete() }
            null
        }
    }

    fun persistPriceHistory(points: List<Pair<Long, Double>>, days: Int, currency: String) {
        if (points.isEmpty()) return
        val stored = StoredPriceHistory(System.currentTimeMillis(), points.map { StoredPricePoint(it.first, it.second) })
        val key = priceHistoryCacheKey(days, currency)
        priceHistoryMemory[key] = PersistedPriceHistory(stored.fetchedAt, points)
        val json = gson.toJson(stored)
        priceHistoryScope.launch {
            runCatching {
                val target = priceHistoryFile(days, currency)
                val temp = File(target.parentFile, target.name + ".tmp")
                temp.writeText(json)
                if (!temp.renameTo(target)) {
                    target.delete()
                    temp.renameTo(target)
                }
            }
        }
    }

    /** The series used to live in [PRICE_HISTORY_PREFS_NAME] alongside the current-price and
     *  per-day caches, which stay there - they are a handful of short strings. Dropped once so an
     *  updating install stops carrying megabytes it will never read again. */
    private fun migrateLegacyPriceHistoryEntries() {
        if (priceHistoryPrefs.getBoolean(PREF_SERIES_MIGRATED_TO_FILES, false)) return
        val stale = priceHistoryPrefs.all.keys.filter { it.startsWith("kachat_price_history_") }
        priceHistoryPrefs.edit().apply {
            stale.forEach { remove(it) }
            putBoolean(PREF_SERIES_MIGRATED_TO_FILES, true)
        }.apply()
    }

    // -------------------------------------------------------------------------
    // Persistent current-price cache
    // -------------------------------------------------------------------------
    //
    // The current price previously had no cache and no retry at all — one throttled launch burst
    // and the portfolio showed a bare dash until the user pulled to refresh (firing another
    // burst, usually still inside the same throttle window). Persisting every successful fetch
    // per currency lets the UI paint the last-known price instantly on open; freshness policy
    // lives with the caller (see PortfolioViewModel.refreshPrice), same split as the history
    // cache above.

    /** The last successfully fetched price plus when it was fetched, so callers can apply their own freshness policy (see [CURRENT_PRICE_FRESH_MILLIS]). */
    data class PersistedPrice(val fetchedAtMillis: Long, val price: Double, val change24hPercent: Double?)

    private fun currentPriceCacheKey(currency: String) = "kachat_current_price_$currency"

    /** Null when no price was ever successfully fetched for this currency (or the payload is corrupt). */
    fun readPersistedPrice(currency: String): PersistedPrice? {
        val json = priceHistoryPrefs.getString(currentPriceCacheKey(currency), null) ?: return null
        return try {
            // Shared with the Send screens' KasPriceRepository, by field name (audit L1).
            val stored = StoredKasPrice.fromJson(json) ?: return null
            PersistedPrice(stored.fetchedAt, stored.price, stored.change)
        } catch (e: Exception) {
            null
        }
    }

    private fun persistCurrentPrice(price: PriceWithChange, currency: String) {
        val stored = StoredKasPrice(System.currentTimeMillis(), price.price, price.change24hPercent)
        priceHistoryPrefs.edit().putString(currentPriceCacheKey(currency), stored.toJson()).apply()
    }

    private val historyDateFormat = java.text.SimpleDateFormat("dd-MM-yyyy", java.util.Locale.US).apply {
        timeZone = java.util.TimeZone.getTimeZone("UTC")
    }

    // -------------------------------------------------------------------------
    // Persistent historical-price cache (per currency + UTC day, no TTL)
    // -------------------------------------------------------------------------
    //
    // A finished UTC day's snapshot price never changes, so unlike the current-price/history
    // caches above this one has no TTL — once a day is priced it's priced forever, and
    // re-importing an address (or importing a second address active on the same days) costs
    // zero CoinGecko calls for already-known days. Today's still-moving price is deliberately
    // never persisted.

    private fun historicalPriceCacheKey(dayStartMillis: Long, currency: String) =
        "kachat_hist_price_${currency}_$dayStartMillis"

    /** Null when this (currency, day) was never successfully priced. */
    fun readPersistedHistoricalPrice(dayStartMillis: Long, currency: String): Double? =
        priceHistoryPrefs.getString(historicalPriceCacheKey(dayStartMillis, currency), null)?.toDoubleOrNull()

    private fun persistHistoricalPrice(dayStartMillis: Long, currency: String, price: Double) {
        // Only a *finished* UTC day's snapshot is immutable — never freeze today's price.
        if (dayStartMillis >= utcDayStartMillis(System.currentTimeMillis())) return
        priceHistoryPrefs.edit().putString(historicalPriceCacheKey(dayStartMillis, currency), price.toString()).apply()
    }

    /** The first day any source had a price for, per currency: learnt from the all-time series. A
     *  day before it isn't asked for again for a week: a row from then otherwise sent a request on
     *  every backfill pass, each visit, for good. A week, not for good, in case that series came
     *  back short (a Gate page that failed). iOS f5def5c8 `firstPricedDay`. */
    private fun firstPricedDayKey(currency: String) = "kachat_daily_price_first_day_$currency"

    private fun firstPricedDay(currency: String): Long? {
        val stored = priceHistoryPrefs.getString(firstPricedDayKey(currency), null) ?: return null
        val (day, learntAt) = stored.split('|').mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 }?.let { it[0] to it[1] } ?: return null
        return day.takeIf { System.currentTimeMillis() - learntAt < FIRST_PRICED_DAY_LIFETIME_MILLIS }
    }

    private fun storeFirstPricedDay(dayStartMillis: Long, currency: String) {
        priceHistoryPrefs.edit().putString(firstPricedDayKey(currency), "$dayStartMillis|${System.currentTimeMillis()}").apply()
    }

    /** [persistHistoricalPrice] for a whole fetched range in one write, today skipped. */
    private fun persistHistoricalPrices(pricesByDay: Map<Long, Double>, currency: String) {
        val today = utcDayStartMillis(System.currentTimeMillis())
        val finished = pricesByDay.filterKeys { it < today }
        if (finished.isEmpty()) return
        val editor = priceHistoryPrefs.edit()
        for ((day, price) in finished) editor.putString(historicalPriceCacheKey(day, currency), price.toString())
        editor.apply()
    }

    /**
     * Daily-granularity snapshot price CoinGecko recorded for [dayStartMillis] (pass a UTC
     * day-start timestamp) — used by "Add Kaspa Address" to price auto-imported transactions.
     * Null on any failure or when CoinGecko simply has no data for that date, same "degrade
     * gracefully" contract as [getCurrentPriceUsd]/[getPriceHistory].
     *
     * Served from the persistent per-day cache first (see [readPersistedHistoricalPrice]).
     * A 429/5xx gets the same Retry-After treatment as [getCurrentPriceUsd]: one in-place
     * retry when the window fits [MAX_INLINE_RETRY_SECONDS], otherwise the window is recorded
     * in [throttledUntilMillis] and this returns null.
     */
    suspend fun getHistoricalPrice(dayStartMillis: Long, currency: String = "usd"): Double? {
        readPersistedHistoricalPrice(dayStartMillis, currency)?.let { return it }
        repeat(2) { attempt ->
            try {
                val dateString = synchronized(historyDateFormat) { historyDateFormat.format(java.util.Date(dayStartMillis)) }
                val price = coinGeckoApi.getHistory(date = dateString).marketData?.currentPrice?.get(currency)
                    ?: return null // CoinGecko has no data for that date — retrying won't create any.
                persistHistoricalPrice(dayStartMillis, currency, price)
                throttledUntilMillis = null
                return price
            } catch (e: HttpException) {
                if (attempt > 0 || (e.code() != 429 && e.code() < 500)) return null
                val retryAfterSeconds = retryAfterSeconds(e.response()?.headers()?.get("Retry-After"))
                if (retryAfterSeconds > MAX_INLINE_RETRY_SECONDS) {
                    recordThrottleWindow(retryAfterSeconds)
                    return null
                }
                delay((retryAfterSeconds * 1000).toLong())
            } catch (e: Exception) {
                // Includes coroutine cancellation mid-request — bail out quietly.
                return null
            }
        }
        return null
    }

    private fun utcDayStartMillis(timestampMillis: Long): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = timestampMillis
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun isValidKaspaAddress(address: String): Boolean {
        return try {
            com.kachat.app.util.KaspaAddress.getScriptPublicKey(address).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    /** Runs the background price backfill — outlives the import dialog's coroutine on purpose,
     *  so closing the progress dialog (or leaving the screen) never kills the backfill. */
    private val priceBackfillScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kachat.app.util.StartupSafety.logOnlyHandler("PortfolioRepository"))

    /** The one background price-backfill loop ([startPriceBackfillIfNeeded]) while it runs - iOS's
     *  single `priceBackfillTask`. Cancelled on a wallet switch so a pass never writes into the
     *  wrong ledger. */
    private var priceBackfillJob: Job? = null

    /** The wallet [priceBackfillJob] is pricing. */
    private var priceBackfillWallet: String? = null

    /**
     * Portfolio's view model has been made (Portfolio, Add to Portfolio): never at launch. The
     * wallet-load backfill waits for it, as iOS's `PortfolioViewModel.shared` is made the first
     * time something reads it and only then loads the wallet (iOS 428a797b, audit 2026-11-21 #12:
     * no CoinGecko requests from a launch that never opens Portfolio).
     */
    private val portfolioOpened = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Called by [com.kachat.app.viewmodels.PortfolioViewModel] as it is made. */
    fun markPortfolioOpened() {
        portfolioOpened.value = true
    }

    /**
     * Prices [walletAddress]'s rows still waiting for a price (either marker, [isPricePending])
     * and its unpriced fees, in the app currency (iOS `PortfolioViewModel.startPriceBackfillIfNeeded`).
     * Runs a pass now and repeats it after 30 s, 2 min and 5 min, stopping as soon as nothing is
     * pending, the wallet is no longer the active one, or the loop is cancelled - each pass is
     * [runPriceBackfillPass]. Started after an address import, a CSV import, a wallet load
     * ([onWalletLoaded]). One loop
     * at a time: starting it while it runs is a no-op, and the running loop picks up newly
     * pending rows on its next pass.
     */
    @Synchronized
    fun startPriceBackfillIfNeeded(walletAddress: String) {
        if (walletAddress.isEmpty() || priceBackfillJob?.isActive == true) return
        priceBackfillWallet = walletAddress
        priceBackfillJob = priceBackfillScope.launch {
            // Started by every wallet load, at launch too: a failing pass is logged and the
            // rows keep waiting for the next start, never taking the app down with it.
            try {
                // before any pass: rows imported before their note held the transaction ID
                ledgerStore.fillTransactionIdNotesOnce(walletAddress)
                for (delayMillis in PRICE_BACKFILL_PASS_DELAYS_MILLIS) {
                    if (delayMillis > 0) delay(delayMillis)
                    if (!isActive || !isActiveWallet(walletAddress) || !hasPendingPriceRows(walletAddress)) break
                    runPriceBackfillPass(walletAddress)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("PortfolioRepository", "Price backfill stopped", e)
            }
        }
    }

    /** The wallet whose portfolio is loaded now (iOS `activeWalletAddress`). */
    private fun isActiveWallet(walletAddress: String): Boolean =
        walletManager.activeAddressFlow.value == walletAddress

    /** Any row waiting for a price, or any unpriced fee (iOS `hasPendingPriceRows`). */
    private suspend fun hasPendingPriceRows(walletAddress: String): Boolean =
        database.portfolioDao().getAllTransactionsForWalletOnce(walletAddress).any { isPricePending(it.notes) }
            || loadFees(walletAddress).any { it.fiatValue == null }

    /**
     * A wallet's portfolio loading - app start, account switch, logout ([WalletManager.activeAddressFlow]
     * fires on every wallet load; null with no wallet). A backfill still pricing another wallet's
     * rows stops first, then this wallet's pending rows and fees resume pricing (iOS
     * `PortfolioViewModel.setCurrentWallet`: cancel `priceBackfillTask`, load, then
     * `startPriceBackfillIfNeeded`).
     */
    @Synchronized
    private fun onWalletLoaded(walletAddress: String?) {
        if (priceBackfillWallet != walletAddress) {
            priceBackfillJob?.cancel()
            priceBackfillJob = null
            priceBackfillWallet = null
        }
        if (!walletAddress.isNullOrEmpty()) startPriceBackfillIfNeeded(walletAddress)
    }

    /**
     * Fetches [address]'s on-chain transaction history and adds new buy/sell rows into the
     * active portfolio — every received transaction becomes a buy, every sent transaction
     * becomes a sell, priced at that day's historical KAS price. Deliberately no attempt to
     * filter out ordinary KaChat payments/protocol overhead (see PortfolioTransactionEntity's
     * doc comment on why manual entry was originally the only path) — an explicit, simpler
     * alternative the user opted into. Re-entering the same address later only adds transactions
     * not already present for it (deduped by on-chain tx id).
     *
     * Never all-or-nothing: every row is inserted IMMEDIATELY — priced from the persistent
     * per-day cache when the day is already known, otherwise with fiatValue 0.0 and
     * its note flagging it ([importedNote]) — so the ledger (and the portfolio's KAS balance) appears the
     * moment the on-chain history lands, and the remaining days' prices backfill in the
     * background ([startPriceBackfillIfNeeded]). A day whose price never arrives (persistent
     * offline, CoinGecko has no data) simply keeps its flagging note for the user to price
     * manually; nothing is dropped or rolled back.
     */
    suspend fun importAddress(address: String, currency: String = "usd", onProgress: (String) -> Unit): AddressImportResult {
        val trimmed = address.trim()
        if (!isValidKaspaAddress(trimmed)) {
            throw PortfolioAddressImportError.InvalidAddress
        }

        val walletAddress = walletManager.getAddress()
        // none (every portfolio deleted): iOS's `.noActivePortfolio` (5213b7a2)
        val portfolioId = currentPortfolioId() ?: throw PortfolioAddressImportError.NoActivePortfolio

        val walletRows = database.portfolioDao().getAllTransactionsForWallet(walletAddress).first()
        val existingTxIds = walletRows
            // this portfolio's: another one holding it already doesn't keep it out of here (iOS
            // 7d1617b9, audit 2026-12-04 M20)
            .filter { it.portfolioId == portfolioId && it.sourceAddress == trimmed }
            .mapNotNull { it.sourceTxId }
            .toMutableSet()
        // A swap added from Buy/Sell History is in the portfolio under its swap key, not its Kaspa
        // txid: its Kaspa transaction (a Trestly trade, a ChangeNOW sale K paid) isn't imported
        // again as a plain buy or sell (iOS 46bde0ad, audit 2026-12-01-3 W2), as Add to Portfolio
        // already checks.
        val activeKeys = walletRows.filter { it.portfolioId == portfolioId }.mapNotNull { it.sourceTxId }.toSet()
        existingTxIds += com.kachat.app.services.SwapService.kaspaTxIdsHeldAsSwaps(context, walletAddress, activeKeys)
        val existingFeeTxIds = loadFees(walletAddress).filter { it.portfolioId == portfolioId }.map { it.txId }.toSet()
        // Every address of the account, so change to one of them isn't recorded as a sale: the
        // spending addresses (hidden and quantum too), the chatting address and, for a Cold
        // Storage address, its account's (iOS f5def5c8).
        val lowered = trimmed.lowercase()
        val ownAddresses = withContext(Dispatchers.Default) {
            HashSet(walletManager.ownAddressSetLowercased()).apply {
                addAll(runCatching { coldStorageManager.accountAddresses(trimmed) }.getOrDefault(emptySet()))
                remove(lowered)
            }
        }
        // Those this portfolio already follows: Kaspa moved in from them is a transfer here.
        val trackedOwnSources = (
            walletRows.filter { it.portfolioId == portfolioId }.mapNotNull { it.sourceAddress?.lowercase() } +
                loadFees(walletAddress).filter { it.portfolioId == portfolioId }.map { it.sourceAddress.lowercase() }
            ).toSet().intersect(ownAddresses)

        onProgress(tr(R.string.portfolio46_fetching_transactions))
        val historyResult = coldStorageAddressDiscovery.getFullTransactionHistoryPaginated(trimmed) { count ->
            onProgress(tr(R.string.swapbb_fetching_transactions_n, count))
        }
        val history = historyResult.transactions
        // The history read can outlast a sign-out or account switch: its rows are the account
        // that started it, so nothing is saved once another is open (iOS 428a797b, audit #13).
        if (walletManager.isLoggedOut || walletManager.activeAddressFlow.value != walletAddress) {
            throw PortfolioAddressImportError.NoActivePortfolio
        }

        data class Candidate(val txId: String, val type: String, val amountSompi: Long, val dayStartMillis: Long, val timestampMillis: Long)

        // Transactions this address sent whose every input is one of the account's own addresses:
        // what reached another of them is a move, not new money (iOS f5def5c8 `ownMoveTxIds`).
        val ownMoveTxIds = history.filter { tx ->
            tx.inputAddresses.isNotEmpty() && lowered in tx.inputAddresses &&
                tx.inputAddresses.all { it == lowered || it in ownAddresses }
        }.map { it.txId }.toSet()
        val candidates = history.mapNotNull { tx ->
            val blockTime = tx.blockTimeMillis ?: return@mapNotNull null
            if (existingTxIds.contains(tx.txId)) return@mapNotNull null
            // change to the account's own addresses is neither the payment nor a sale (iOS f5def5c8)
            val (sent, amountSompi) = importDirection(tx.inputAddresses, tx.outputs, lowered, ownAddresses) ?: return@mapNotNull null
            // nothing in or out (a message to yourself), or more Kaspa than there is (a server's
            // nonsense): not a ledger row (iOS 7d1617b9, audit 2026-12-04 L19)
            if (amountSompi <= 0 || !com.kachat.app.util.UtxoMath.isValidAmount(amountSompi)) return@mapNotNull null
            // Arriving only from the account's own addresses, one of which this portfolio already
            // follows: that address's row left it out as change, and its cost is already in here.
            // Recorded, but as a transfer, so it isn't counted twice (iOS f5def5c8).
            val allInputsOwn = tx.inputAddresses.isNotEmpty() && tx.inputAddresses.all { it == lowered || it in ownAddresses }
            val type = when {
                sent -> "sell"
                allInputsOwn && tx.inputAddresses.any { it in trackedOwnSources } -> "transfer"
                else -> "buy"
            }
            Candidate(tx.txId, type, amountSompi, utcDayStartMillis(blockTime), blockTime)
        }
        // Fees on their own terms: a message to yourself has no buy or sell in it but it still
        // paid a fee. Only a transaction this address sent (one of its coins is an input), and
        // only when every input's amount is known - the whole fee goes to this address, since
        // KaChat's sends spend one address's coins (iOS feeSompi(of:paidBy:)).
        val feeCandidates = history.mapNotNull { tx ->
            val blockTime = tx.blockTimeMillis ?: return@mapNotNull null
            if (!tx.sent || existingFeeTxIds.contains(tx.txId)) return@mapNotNull null
            // no fee is anywhere near the supply: nonsense (L19)
            val fee = tx.feeSompi?.takeIf { it > 0 && com.kachat.app.util.UtxoMath.isValidAmount(it) } ?: return@mapNotNull null
            val cachedPrice = readPersistedHistoricalPrice(utcDayStartMillis(blockTime), currency)
            PortfolioFeeRecord(
                txId = tx.txId,
                portfolioId = portfolioId,
                sourceAddress = trimmed,
                amountSompi = fee,
                timestampMillis = blockTime,
                fiatValue = cachedPrice?.let { fee / 100_000_000.0 * it },
                // The day prices are in it (iOS e0ecf6ec).
                fiatCurrency = currency,
            )
        }
        if (candidates.isEmpty() && feeCandidates.isEmpty()) {
            // Nothing new because the fetch gave up is not "no new transactions" (iOS).
            throw if (historyResult.complete) PortfolioAddressImportError.NoTransactions
            else PortfolioAddressImportError.HistoryFetchFailed
        }
        if (feeCandidates.isNotEmpty()) {
            updateFees(walletAddress) { it + feeCandidates }
        }

        // the pricing step, in iOS's words and the app's language (iOS 46bde0ad, audit 2026-12-01-2 M9)
        onProgress(tr(R.string.portfolio46_fetching_prices))
        var importedCount = 0
        var pendingPriceCount = 0
        val importedRows = ArrayList<PortfolioTransactionEntity>(candidates.size)
        for (candidate in candidates) {
            // Days already in the persistent cache price instantly and for free — only genuinely
            // unknown days go to the background backfill.
            val cachedPrice = readPersistedHistoricalPrice(candidate.dayStartMillis, currency)
            val amountKas = candidate.amountSompi / 100_000_000.0
            val id = UUID.randomUUID().toString()
            importedRows.add(
                PortfolioTransactionEntity(
                    id = id,
                    walletAddress = walletAddress,
                    portfolioId = portfolioId,
                    type = candidate.type,
                    amountSompi = candidate.amountSompi,
                    fiatValue = amountKas * (cachedPrice ?: 0.0),
                    timestampMillis = candidate.timestampMillis,
                    notes = importedNote(candidate.txId, pricePending = cachedPrice == null),
                    sourceAddress = trimmed,
                    sourceTxId = candidate.txId,
                    fiatCurrency = currency,
                )
            )
            importedCount++
            if (cachedPrice == null) pendingPriceCount++
        }
        // This address moved Kaspa to another of the account's addresses this portfolio already
        // follows, imported first as a buy: that buy is a transfer now, since this address's own
        // buys already count that Kaspa and its row leaves the move out. Not for a transaction
        // this address already had a row for: an older import recorded its change as a sale,
        // which that buy still balances (iOS f5def5c8).
        val ownMoves = ownMoveTxIds - existingTxIds
        if (ownMoves.isNotEmpty()) {
            val retyped = walletRows.filter { row ->
                val source = row.sourceAddress?.lowercase()
                row.portfolioId == portfolioId && row.type == "buy" && row.sourceTxId?.let { it in ownMoves } == true &&
                    source != null && source != lowered && source in ownAddresses
            }.map { it.copy(type = "transfer") }
            if (retyped.isNotEmpty()) ledgerStore.saveTransactions(retyped)
        }
        ledgerStore.saveTransactions(importedRows)

        // Rows and fees the cache couldn't price land with the right balance and a "price
        // loading" note - the backfill fills their prices in behind, so the import never blocks
        // (or fails) on CoinGecko's rate limit.
        startPriceBackfillIfNeeded(walletAddress)

        return AddressImportResult(importedCount, pendingPriceCount, feeCandidates.size, historyComplete = historyResult.complete)
    }

    /**
     * One backfill pass (iOS `PortfolioViewModel.runPriceBackfillPass`): every row of the wallet
     * still waiting for a price, from an address import or a CSV re-import of one (only its date
     * is needed), and every unpriced fee. Their days go first through [resolveDailyPrices] (the
     * persistent day cache plus at most one range request); the days it can't cover take the
     * paced per-day fallback ([resolveDailyPriceSingle]), newest first and at most
     * [MAX_FALLBACK_DAYS_PER_PASS] of them so one pass stays bounded - the rest wait for the next
     * pass. The prices found are written at the end of the pass, unless the loop was cancelled or
     * the wallet is no longer the active one. A row the user priced by hand meanwhile (note no
     * longer pending) is left alone.
     */
    private suspend fun runPriceBackfillPass(walletAddress: String) {
        val currency = settings.currency.first()
        val pending = database.portfolioDao().getAllTransactionsForWalletOnce(walletAddress)
            .filter { isPricePending(it.notes) }
        val pendingFees = loadFees(walletAddress).filter { it.fiatValue == null }
        if (pending.isEmpty() && pendingFees.isEmpty()) return
        val days = (pending.map { utcDayStartMillis(it.timestampMillis) } +
            pendingFees.map { utcDayStartMillis(it.timestampMillis) }).toSet()

        val prices = resolveDailyPrices(days, currency).toMutableMap()
        // A day past CoinGecko's keyless year is refused there every time: only the batched
        // all-time series above can price it, so it isn't asked for (or slept on) one by one (iOS f5def5c8).
        val missing = days.sortedDescending().filter { prices[it] == null && !isOutsideKeylessWindow(it) }
        for (day in missing.take(MAX_FALLBACK_DAYS_PER_PASS)) {
            if (!currentCoroutineContext().isActive || !isActiveWallet(walletAddress)) break
            resolveDailyPriceSingle(day, currency)?.let { prices[day] = it }
            delay(PRICE_REQUEST_SPACING_MILLIS)
        }

        if (prices.isEmpty() || !currentCoroutineContext().isActive || !isActiveWallet(walletAddress)) return
        // Re-read the rows so a price the user already set by hand mid-pass is never overwritten.
        // A priced row is an edit like any other (stamped, synced).
        ledgerStore.saveTransactions(
            database.portfolioDao().getAllTransactionsForWalletOnce(walletAddress).mapNotNull { row ->
                if (!isPricePending(row.notes)) return@mapNotNull null
                val price = prices[utcDayStartMillis(row.timestampMillis)] ?: return@mapNotNull null
                // Priced in today's app currency, whatever the row was stamped with at import.
                row.copy(fiatValue = row.amountSompi / 100_000_000.0 * price, notes = settledNote(row.notes), fiatCurrency = currency)
            }
        )
        updateFees(walletAddress) { fees ->
            fees.map { fee ->
                val price = if (fee.fiatValue == null) prices[utcDayStartMillis(fee.timestampMillis)] else null
                if (price != null) fee.copy(fiatValue = fee.amountKas * price, fiatCurrency = currency) else fee
            }
        }
    }

    /**
     * Historical prices for a set of UTC days (iOS `PortfolioAddressImporter.resolveDailyPrices`):
     * the persistent day cache first, then ONE market_chart range request ([getPriceHistory])
     * reaching back to the oldest uncached day within the keyless tier's 365 days, the all-time
     * series once a day is older than that (iOS f5def5c8). Each UTC day's first sample is that
     * day's price; the whole fetched range joins the cache, so later passes and imports price
     * those days without a request. Days it can't cover (before any price, or the request failed)
     * are left out for the per-day fallback.
     */
    private suspend fun resolveDailyPrices(days: Collection<Long>, currency: String): Map<Long, Double> {
        val unique = days.toSortedSet()
        if (unique.isEmpty()) return emptyMap()
        val resolved = mutableMapOf<Long, Double>()
        for (day in unique) readPersistedHistoricalPrice(day, currency)?.let { resolved[day] = it }
        // a day before any price there is stays unpriced, with no request (iOS f5def5c8)
        val firstKnown = firstPricedDay(currency)
        val missing = unique.filter { it !in resolved && (firstKnown == null || it >= firstKnown) }
        val oldestMissing = missing.firstOrNull() ?: return resolved

        val daysBack = maxOf(1, ceil((System.currentTimeMillis() - oldestMissing) / 86_400_000.0).toInt() + 1)
        // Past the keyless year, the all-time series: CoinGecko's year over Gate.io's daily
        // candles since the listing. A 365-day range never reached those days, so they stayed
        // "Price loading" for good and every pass asked again (iOS f5def5c8).
        val reachesPastWindow = daysBack > KEYLESS_WINDOW_DAYS
        val points = getPriceHistory(if (reachesPastWindow) ALL_TIME_DAYS else daysBack, currency)
        if (points.isEmpty()) return resolved

        val byDay = dailyPricesFirstOfDay(points, utcDayStartMillis(System.currentTimeMillis()), ::utcDayStartMillis)
        // only a series that reached past CoinGecko's year (Gate's part came back) says where
        // prices begin
        if (reachesPastWindow) {
            byDay.keys.minOrNull()?.takeIf { isOutsideKeylessWindow(it) }?.let { storeFirstPricedDay(it, currency) }
        }
        persistHistoricalPrices(byDay, currency)
        for (day in missing) byDay[day]?.let { resolved[day] = it }
        return resolved
    }

    /**
     * One day's price through the per-day history endpoint, for a day [resolveDailyPrices]
     * couldn't cover (iOS `PortfolioAddressImporter.resolveDailyPriceSingle`): cache first, then
     * [getHistoricalPrice] (with its own Retry-After retry), then one more try
     * [PRICE_REQUEST_SPACING_MILLIS] later if that failed. A price found joins the cache.
     */
    private suspend fun resolveDailyPriceSingle(dayStartMillis: Long, currency: String): Double? {
        readPersistedHistoricalPrice(dayStartMillis, currency)?.let { return it }
        // CoinGecko's keyless tier refuses a day past its year (error 10012) every time: asking
        // only burnt the rate limit. Those days come from the all-time series in
        // [resolveDailyPrices], or not at all (iOS f5def5c8).
        if (isOutsideKeylessWindow(dayStartMillis)) return null
        getHistoricalPrice(dayStartMillis, currency)?.let { return it }
        delay(PRICE_REQUEST_SPACING_MILLIS)
        return getHistoricalPrice(dayStartMillis, currency)
    }

    // -------------------------------------------------------------------------
    // CSV (CoinMarketCap "Transaction History" format)
    // -------------------------------------------------------------------------
    //
    // Column order matches CoinMarketCap's portfolio Transaction History export exactly:
    // Date (UTC±H:MM),Token,Type,Price (USD),Amount,Total value (USD),Fee,Fee Currency,Notes
    // — so a file exported from CoinMarketCap imports here unmodified. An export from here adds
    // one last column, `Portfolio`, with the portfolio's name on every row, so an import puts the
    // rows back into the portfolio of that name ([importCsv]; iOS wallet 59593af). Mirrors iOS's
    // PortfolioViewModel exactly.

    // trackedToken, portfolioColumn and currencyColumn: in the companion, for [buildCsv].

    /**
     * CoinMarketCap formats numeric columns with thousands-separator commas above 999 (e.g.
     * "10,597.25", "6,093,184.09"), which plain toDouble() rejects outright — parsing every such
     * row would otherwise silently fail and get skipped. Strips those before parsing.
     */
    private fun parseLenientDouble(raw: String): Double? =
        // "NaN"/"Infinity" parse as doubles; a CSV cell holding one is not a number (iOS 1f129d6).
        raw.trim().replace(",", "").toDoubleOrNull()?.takeIf { it.isFinite() }

    private fun makeDateFormat(timeZone: TimeZone): SimpleDateFormat =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            isLenient = false
            this.timeZone = timeZone
        }

    /**
     * CoinMarketCap bakes the exporting user's local UTC offset into the date column's own
     * header name (e.g. "Date (UTC-4:00)") rather than into each row, so the offset has to be
     * parsed once from the header before any row's timestamp can be interpreted correctly. Falls
     * back to UTC if the header doesn't look like CoinMarketCap's (or is missing).
     */
    private fun parseHeaderUtcOffset(header: String): TimeZone {
        val utcTimeZone = TimeZone.getTimeZone("UTC")
        val utcIndex = header.indexOf("UTC", ignoreCase = true)
        if (utcIndex == -1) return utcTimeZone
        val afterUtc = utcIndex + 3
        val closeParen = header.indexOf(')', afterUtc)
        if (closeParen == -1) return utcTimeZone
        val offsetString = header.substring(afterUtc, closeParen).trim()
        val parts = offsetString.split(":")
        if (parts.size != 2) return utcTimeZone
        val hours = parts[0].toIntOrNull() ?: return utcTimeZone
        val minutes = parts[1].toIntOrNull() ?: return utcTimeZone
        if (hours !in -18..18 || minutes !in 0..59) return utcTimeZone
        val sign = if (offsetString.startsWith("-")) -1 else 1
        val offsetMillis = sign * (abs(hours) * 3600 + minutes * 60) * 1000
        return SimpleTimeZone(offsetMillis, "CMC-IMPORT")
    }

    /**
     * Builds a CoinMarketCap-compatible CSV in app-private cache and returns a content:// URI
     * ready for a share sheet. Rows are exported in ascending timestamp order, always in UTC
     * (spelled out in the header) so re-importing never depends on the exporting device's local
     * timezone. Fee / Fee Currency are written as zero/USD — the ledger doesn't keep fee as a
     * separate line item; any fee captured at import time is already folded into Total value
     * (USD).
     *
     * The file is named after the portfolio as named in the app ("Long Term.csv", [baseName] from
     * [exportBaseName]), so each portfolio has its own file, recognizable in Files and Nextcloud
     * (iOS 953b255). Every row also carries [portfolioName] in a last `Portfolio` column (iOS
     * wallet 59593af).
     */
    fun exportCsv(
        transactions: List<PortfolioTransactionEntity>,
        baseName: String = DEFAULT_EXPORT_NAME,
        portfolioName: String = "",
        /** The app currency: rows not yet stamped are in it, and the header names it when the
         *  rows don't share one (iOS e0ecf6ec). */
        appCurrencyCode: String = "usd",
    ): Uri {
        val exportDir = File(context.cacheDir, "portfolio_exports").apply { mkdirs() }
        val csvFile = File(exportDir, "$baseName.csv")

        val dateFormat = makeDateFormat(TimeZone.getTimeZone("UTC"))
        val quotedName = portfolioName.replace("\"", "\"\"")
        val csv = buildCsv(transactions, quotedName, appCurrencyCode, dateFormat)
        csvFile.writeText(csv)

        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", csvFile)
    }

    /**
     * Parses a CoinMarketCap "Transaction History" CSV — same column order [exportCsv] writes,
     * so real CoinMarketCap exports import here directly too. Only rows for the tracked token
     * (KAS) are imported; other tokens in a mixed-portfolio CMC export are silently skipped, as
     * are malformed rows and unsupported Type values (only buy/sell are tracked). Fee is folded
     * into Total value (USD) when the fee is itself denominated in USD — added for buys,
     * subtracted for sells — since the ledger doesn't track fee as a separate line item. A row
     * in the same second as a transaction the portfolio already had replaces it in place (same id,
     * time and source, new data), each existing transaction at most once, rather than adding a
     * duplicate — re-importing a corrected or re-exported CSV updates the ledger instead of piling
     * up copies; rows of the file itself never replace each other.
     *
     * Which portfolio (iOS wallet 59593af): a row's `Portfolio` column (an export from here)
     * names it. The portfolio of that name is used (any case), else this wallet's untouched
     * "Portfolio 1" takes the name, else a new one is made - unless the wallet is at its limit,
     * when the active portfolio gets the rows. A row with no name (a CoinMarketCap file) goes into
     * the active portfolio. The portfolio imported into becomes the active one.
     * Timestamp-match-and-replace only considers the target portfolio's own rows - otherwise a
     * row could get silently reassigned or overwritten across portfolios just because two
     * unrelated ledgers share a timestamp.
     */
    suspend fun importCsv(uri: Uri): CsvImportResult {
        // whose ledger this is, throughout: a switch meanwhile changes nothing of it
        val walletAddress = walletManager.getAddress()
        // With every portfolio deleted, an import still makes one: an untouched "Portfolio 1" a
        // named CSV then renames (iOS 5213b7a2 `ensureActivePortfolio`).
        val activePortfolioId = currentPortfolioId() ?: portfolioManager.seedDefaultPortfolioIfEmpty()
            ?: return CsvImportResult()
        // file I/O off the main thread (the caller is viewModelScope)
        val content = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
        } ?: return CsvImportResult()
        if (walletManager.activeAddressFlow.value != walletAddress) return CsvImportResult()
        // Whole records, not lines: a note can hold line breaks, which the export writes inside
        // its quotes. Splitting the file on every newline first cut such a row in two (iOS 98f5009).
        val records = parseCsvRecords(content).toMutableList()
        if (records.isEmpty()) return CsvImportResult()
        val headerFields = records.removeAt(0)
        val header = headerFields.joinToString(",")
        val dateFormat = makeDateFormat(parseHeaderUtcOffset(header))
        val nameColumn = headerFields.indexOfFirst { it.trim().equals(portfolioColumn, ignoreCase = true) }.takeIf { it >= 0 }
        // Which currency the money columns are in: a row's Currency column (exports from here),
        // else what the header names ("Total value (USD)"), else the app's (iOS e0ecf6ec).
        val currencyColumnIndex = headerFields.indexOfFirst { it.trim().equals(currencyColumn, ignoreCase = true) }.takeIf { it >= 0 }
        val fileCurrency = com.kachat.app.services.PortfolioCurrencies.csvHeaderCurrency(headerFields) ?: settings.currency.first()
        // Where an imported row came from, when the file says (exports from here, iOS f5def5c8).
        fun column(name: String): Int? = headerFields.indexOfFirst { it.trim().equals(name, ignoreCase = true) }.takeIf { it >= 0 }
        val sourceAddressIndex = column(sourceAddressColumn)
        val sourceTxIdIndex = column(sourceTxIdColumn)
        fun field(fields: List<String>, index: Int?): String? =
            index?.let { fields.getOrNull(it) }?.trim()?.takeIf { it.isNotEmpty() }
        fun rowCurrency(fields: List<String>): String =
            currencyColumnIndex?.let { fields.getOrNull(it) }?.let { com.kachat.app.services.PortfolioCurrencies.knownCode(it) }
                ?: fileCurrency

        // Per named portfolio, where its rows go; resolved once per name.
        val targetByName = HashMap<String, String>()
        suspend fun target(fields: List<String>): String {
            if (nameColumn == null || fields.size <= nameColumn) return activePortfolioId
            val name = fields[nameColumn].trim()
            if (name.isEmpty()) return activePortfolioId
            targetByName[name.lowercase()]?.let { return it }
            val id = resolveImportPortfolio(walletAddress, name) ?: activePortfolioId
            targetByName[name.lowercase()] = id
            return id
        }

        val existing = database.portfolioDao().getAllTransactionsForWallet(walletAddress).first()
        // A row in the file replaces a row this portfolio already had at that time - on the second,
        // since the export writes whole seconds and rows from an address import or Add to Portfolio
        // carry milliseconds - of the same type and amount: another transaction in the same second
        // (an on-chain row) is left alone, and keeps its source. A row naming its source
        // transaction replaces the row from that address and transaction instead. Only rows from
        // before this import, each at most once: two rows of the same second in the file are two
        // transactions (iOS 1652437, f5def5c8).
        val rowsBySecond = HashMap<String, MutableMap<Long, MutableList<PortfolioTransactionEntity>>>()
        val rowBySource = HashMap<String, MutableMap<String, PortfolioTransactionEntity>>()
        fun sourceKey(address: String?, txId: String) = "${(address ?: "").lowercase()}|$txId"
        for (tx in existing) {
            rowsBySecond.getOrPut(tx.portfolioId) { HashMap() }
                .getOrPut(Math.floorDiv(tx.timestampMillis, 1000L)) { mutableListOf() }
                .add(tx)
            tx.sourceTxId?.let { rowBySource.getOrPut(tx.portfolioId) { HashMap() }[sourceKey(tx.sourceAddress, it)] = tx }
        }
        val replaced = HashSet<String>()

        // saved together at the end: all of the file or none of it
        val rows = ArrayList<PortfolioTransactionEntity>()
        val targets = mutableListOf<String>()
        for (fields in records) {
            if (fields.size < 6) continue

            val token = fields[1].trim()
            if (!token.equals(trackedToken, ignoreCase = true)) continue

            val typeRaw = fields[2].trim().lowercase()
            // CoinMarketCap writes "Transfer In" / "Transfer Out"; both are a transfer here.
            val type = when {
                typeRaw == "buy" || typeRaw == "sell" || typeRaw == "transfer" -> typeRaw
                typeRaw.startsWith("transfer") -> "transfer"
                else -> continue
            }
            val timestampMillis = try { dateFormat.parse(fields[0].trim())?.time } catch (e: Exception) { null } ?: continue
            val kas = parseLenientDouble(fields[4]) ?: continue
            val totalValue = parseLenientDouble(fields[5]) ?: continue

            var fiatValue = totalValue
            val currency = rowCurrency(fields)
            if (fields.size > 7) {
                val feeCurrency = fields[7].trim()
                // A fee in the row's own currency folds in; any other can't be added to it.
                if (feeCurrency.equals(currency, ignoreCase = true)) {
                    val fee = parseLenientDouble(fields[6])
                    if (fee != null) {
                        fiatValue = when (type) {
                            "buy" -> fiatValue + fee
                            "sell" -> maxOf(fiatValue - fee, 0.0)
                            else -> fiatValue
                        }
                    }
                }
            }

            val notes = if (fields.size > 8 && fields[8].isNotEmpty() && nameColumn != 8 && currencyColumnIndex != 8) fields[8] else null
            // roundToLong throws on NaN, and an amount past Kaspa's supply overflows sompi.
            val amountSompi = com.kachat.app.viewmodels.PortfolioViewModel.kasToSompiOrNull(kas) ?: continue
            val portfolioId = target(fields)
            if (portfolioId !in targets) targets.add(portfolioId)

            val fileSourceAddress = field(fields, sourceAddressIndex)
            val fileSourceTxId = field(fields, sourceTxIdIndex)
            val match = fileSourceTxId?.let { rowBySource[portfolioId]?.get(sourceKey(fileSourceAddress, it)) }
                ?.takeIf { it.id !in replaced }
                ?: rowsBySecond[portfolioId]?.get(Math.floorDiv(timestampMillis, 1000L))?.firstOrNull { row ->
                    row.id !in replaced && row.type == type && row.amountSompi == amountSompi
                }
            if (match != null) {
                replaced += match.id
                // the row keeps its own time (and source), to the millisecond
                rows.add(
                    match.copy(
                        type = type,
                        amountSompi = amountSompi,
                        fiatValue = fiatValue,
                        notes = if (fiatValue > 0 && isPricePending(notes)) settledNote(notes) else notes,
                        sourceAddress = match.sourceAddress ?: fileSourceAddress,
                        sourceTxId = match.sourceTxId ?: fileSourceTxId,
                        fiatCurrency = currency,
                    )
                )
            } else {
                rows.add(
                    PortfolioTransactionEntity(
                        id = UUID.randomUUID().toString(),
                        walletAddress = walletAddress,
                        portfolioId = portfolioId,
                        type = type,
                        amountSompi = amountSompi,
                        fiatValue = fiatValue,
                        timestampMillis = timestampMillis,
                        notes = notes,
                        sourceAddress = fileSourceAddress,
                        sourceTxId = fileSourceTxId,
                        fiatCurrency = currency,
                    )
                )
            }
        }
        // refused by the database: nothing was kept, and the ledger says so
        if (!ledgerStore.saveTransactions(rows)) return CsvImportResult()
        val imported = rows.size
        if (imported > 0 && walletManager.activeAddressFlow.value == walletAddress) {
            // A re-imported export can carry rows whose price was still loading when it was
            // written, and a CSV row has no on-chain source - price them by their date like any
            // other (iOS 98f5009).
            startPriceBackfillIfNeeded(walletAddress)
            // Show where the rows went.
            targets.firstOrNull()?.let { portfolioManager.setActivePortfolio(it) }
        }
        val portfolios = database.portfolioDefinitionDao().getPortfoliosOnce(walletAddress)
        val names = targets.mapNotNull { id -> portfolios.firstOrNull { it.id == id }?.name }
        return CsvImportResult(count = imported, portfolioNames = names)
    }

    /** What a CSV import did (iOS `CsvImportResult`). */
    data class CsvImportResult(
        val count: Int = 0,
        /** The portfolios the rows went into, in file order. */
        val portfolioNames: List<String> = emptyList(),
    )

    /**
     * The portfolio a CSV row naming [name] goes into: the one of that name (any case), else the
     * wallet's untouched "Portfolio 1" renamed to it, else a new one. Null at the portfolio limit
     * (the caller uses the active portfolio). iOS `resolveImportPortfolio`.
     */
    private suspend fun resolveImportPortfolio(walletAddress: String, name: String): String? {
        val portfolios = database.portfolioDefinitionDao().getPortfoliosOnce(walletAddress)
        portfolios.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }?.let { return it.id }
        val only = portfolios.singleOrNull()
        // the seed's name in any of K's languages (iOS 46bde0ad `isSeedName`, audit 2026-12-01-2 M9)
        if (only != null && only.updatedAtMillis == null && portfolioManager.isSeedName(only.name) &&
            database.portfolioDao().countForPortfolio(only.id) == 0 &&
            ledgerStore.loadFees(walletAddress).none { it.portfolioId == only.id }
        ) {
            portfolioManager.renamePortfolio(only.id, name)
            return only.id
        }
        // signed in as someone else by now: made there, it would be theirs. Its rows go to the active one instead.
        if (walletManager.activeAddressFlow.value != walletAddress) return null
        return portfolioManager.addPortfolio(name, makeActive = false)?.id
    }

    init {
        // Every wallet load resumes that wallet's price backfill (see [onWalletLoaded]). Last in
        // the class on purpose: the backfill runs on another thread and reads properties declared
        // above, which must all be initialized before it can start.
        priceBackfillScope.launch {
            // not before Portfolio's view model exists (iOS 428a797b, audit #12)
            portfolioOpened.first { it }
            walletManager.activeAddressFlow.collect {
                try {
                    onWalletLoaded(it)
                } catch (e: Exception) {
                    android.util.Log.w("PortfolioRepository", "Wallet-load price backfill not started", e)
                }
            }
        }
    }

    companion object {
        private const val trackedToken = "KAS"
        private const val portfolioColumn = "Portfolio"
        /** The last column of an export from here: each row's currency code ("EUR"). Read by
         *  name (iOS e0ecf6ec). */
        private const val currencyColumn = "Currency"
        /** After it, where an imported row came from: the address and its transaction. Read by
         *  name, and optional: without them a restored file's rows lost their source, and Add
         *  Kaspa Address then imported every one of those transactions a second time (iOS f5def5c8). */
        internal const val sourceAddressColumn = "Source Address"
        internal const val sourceTxIdColumn = "Source Transaction"

        /**
         * A transaction's direction for a ledger row (iOS f5def5c8
         * `PortfolioAddressImporter.direction`), with the account's own addresses counted as change:
         * an output to one of [ownAddresses] (lowercased) is neither the payment nor a sale. A send
         * whose only other outputs went to them is a move, and null. Without this, a send that paid
         * its change to a fresh address (a quantum source, or one it emptied) recorded that change,
         * usually the smallest output, as the sale: 990 KAS sent, a sell of 9.99. Of the rest, the
         * first output is the payment. [inputAddresses] and [outputs]' addresses lowercased, [address] too. (sent, amount), or null; null too on
         * a sum past Long's range.
         */
        internal fun importDirection(
            inputAddresses: List<String>,
            outputs: List<Pair<String, Long>>,
            address: String,
            ownAddresses: Set<String>,
        ): Pair<Boolean, Long>? {
            val self = address.lowercase()
            val weAreSender = self in inputAddresses
            var totalToUs = 0L
            var totalToOthers = 0L
            var recipientAmount: Long? = null
            for ((to, amount) in outputs) {
                if (to.isEmpty()) continue
                when {
                    to == self -> totalToUs = runCatching { Math.addExact(totalToUs, amount) }.getOrNull() ?: return null
                    to in ownAddresses -> continue
                    else -> {
                        totalToOthers = runCatching { Math.addExact(totalToOthers, amount) }.getOrNull() ?: return null
                        // the first one: wallets put the payment first and change last, so with change going to an address this
                        // account doesn't know, the smaller output was often the change, taken for the sale (iOS 75f61141, audit
                        // 2026-12-20)
                        if (recipientAmount == null) recipientAmount = amount
                    }
                }
            }
            if (weAreSender) return if (totalToOthers > 0) true to (recipientAmount ?: totalToOthers) else null
            return if (totalToUs > 0) false to totalToUs else null
        }

        /**
         * The export's text. The header names the rows' currency when they share one (it always said
         * USD, whatever they were in), else the app's; each row's own code is in Fee Currency and in
         * a last `Currency` column, so rows keep their currency through a re-import even when a
         * portfolio holds more than one (iOS e0ecf6ec, audit 2026-11-29).
         */
        internal fun buildCsv(
            transactions: List<PortfolioTransactionEntity>,
            quotedName: String,
            appCurrencyCode: String,
            dateFormat: SimpleDateFormat,
        ): String = buildString {
            val rows = transactions.sortedBy { it.timestampMillis }
            val headerCode = com.kachat.app.services.PortfolioCurrencies.csvExportHeaderCode(rows, appCurrencyCode)
            append("Date (UTC+0:00),Token,Type,Price ($headerCode),Amount,Total value ($headerCode),Fee,Fee Currency,Notes,$portfolioColumn,$currencyColumn,$sourceAddressColumn,$sourceTxIdColumn\n")
            rows.forEach { tx ->
                val kas = tx.amountSompi / 100_000_000.0
                val price = if (kas != 0.0) tx.fiatValue / kas else 0.0
                val date = dateFormat.format(Date(tx.timestampMillis))
                val notes = (tx.notes ?: "").replace("\"", "\"\"")
                val code = (tx.fiatCurrency ?: appCurrencyCode).uppercase()
                val sourceAddress = (tx.sourceAddress ?: "").replace("\"", "\"\"")
                val sourceTxId = (tx.sourceTxId ?: "").replace("\"", "\"\"")
                append("\"$date\",\"$trackedToken\",\"${tx.type}\",\"$price\",\"$kas\",\"${tx.fiatValue}\",\"0.00\",\"$code\",\"$notes\",\"$quotedName\",\"$code\",\"$sourceAddress\",\"$sourceTxId\"\n")
            }
        }

        /** The CSV export's name when the portfolio has none (iOS 953b255). */
        const val DEFAULT_EXPORT_NAME = "Portfolio"

        /**
         * The export's file name: the name given to the portfolio in the app ("Long Term.csv"), so
         * each portfolio has its own file, recognizable in Files and Nextcloud; [DEFAULT_EXPORT_NAME]
         * if it has none. Characters a file name can't hold are dropped; at most 60 characters (iOS
         * `PortfolioViewModel.exportBaseName`, 953b255).
         */
        fun exportBaseName(portfolioName: String?): String {
            val cleaned = portfolioName.orEmpty()
                .filterNot { it in "/\\:?*\"<>|" || Character.isISOControl(it) }
                .trim()
            if (cleaned.isEmpty()) return DEFAULT_EXPORT_NAME
            // 60 characters as a person counts them (never half an emoji).
            val breaks = java.text.BreakIterator.getCharacterInstance().apply { setText(cleaned) }
            var end = 0
            var count = 0
            while (count < 60) {
                val next = breaks.next()
                if (next == java.text.BreakIterator.DONE) { end = cleaned.length; break }
                end = next
                count++
            }
            return cleaned.substring(0, end)
        }

        /**
         * Splits a CSV document into records of fields (RFC 4180): commas and line breaks inside
         * double quotes belong to the field, "" inside quotes is one literal quote, and a line
         * break outside quotes - LF, CRLF or CR - ends the record. Blank lines yield no record.
         * Mirrors iOS `parseCsvRecords` (98f5009).
         */
        fun parseCsvRecords(content: String): List<List<String>> {
            val records = mutableListOf<List<String>>()
            var fields = mutableListOf<String>()
            val current = StringBuilder()
            var inQuotes = false
            fun endRecord() {
                fields.add(current.toString())
                if (!(fields.size == 1 && fields[0].isBlank())) records.add(fields)
                fields = mutableListOf()
                current.clear()
            }
            var i = 0
            while (i < content.length) {
                val c = content[i]
                if (inQuotes) {
                    if (c == '"') {
                        if (i + 1 < content.length && content[i + 1] == '"') {
                            current.append('"')
                            i++
                        } else {
                            inQuotes = false
                        }
                    } else {
                        current.append(c)
                    }
                } else when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        fields.add(current.toString())
                        current.clear()
                    }
                    '\r' -> {
                        if (i + 1 < content.length && content[i + 1] == '\n') i++
                        endRecord()
                    }
                    '\n' -> endRecord()
                    else -> current.append(c)
                }
                i++
            }
            if (current.isNotEmpty() || fields.isNotEmpty()) endRecord()
            return records
        }

        private const val PRICE_HISTORY_PREFS_NAME = "kachat_price_history_cache"
        private const val PREF_SERIES_MIGRATED_TO_FILES = "series_moved_to_files"

        /** How long a persisted (currency, days) history counts as fresh — long enough to make range cycling and relaunches free, short enough that the chart never looks meaningfully out of date. */
        const val PRICE_HISTORY_CACHE_TTL_MILLIS = 10 * 60 * 1000L

        /** How long a persisted current price counts as fresh enough to skip the network entirely
         *  on a non-forced refresh — CoinGecko itself caches this endpoint 30-60s server-side
         *  (Cache-Control max-age=30, s-maxage=60), so refetching inside a minute buys nothing
         *  and burns keyless-tier rate-limit budget. Every screen that instantiates its own
         *  PortfolioViewModel (Send, Cold Storage, Portfolio tab) fires a refresh on init, so
         *  this window is what keeps normal navigation from tripping the throttle. */
        const val CURRENT_PRICE_FRESH_MILLIS = 60 * 1000L

        /** The longest Retry-After worth honoring with an in-place delay inside a fetch call —
         *  anything longer (CoinGecko's real throttle window is ~59s) is recorded in
         *  [throttledUntilMillis] for a deferred, non-blocking retry instead. */
        const val MAX_INLINE_RETRY_SECONDS = 10.0

        /**
         * The server's Retry-After in seconds. Only a finite number of seconds in 0..600 counts;
         * anything else (negative, NaN, infinite, a date, garbage) is 2 s, so a server's header
         * never turns into a negative wait or a window that overflows the clock (iOS 428a797b
         * `retryDelayNanoseconds`, audit 2026-11-21 #20).
         */
        fun retryAfterSeconds(raw: String?): Double {
            val parsed = raw?.trim()?.toDoubleOrNull() ?: return 2.0
            return if (parsed.isFinite() && parsed in 0.0..600.0) parsed else 2.0
        }

        /** The "All" range: everything there is, drawn from Gate.io's listing onwards with
         *  CoinGecko's last year on top (see getAllTimeHistory). Not a day count - a marker. */
        const val ALL_TIME_DAYS = 0

        /** Spacing between the price backfill's per-day historical-price requests (iOS
         *  `PortfolioAddressImporter.priceRequestSpacingNanoseconds`). */
        const val PRICE_REQUEST_SPACING_MILLIS = 1_200L

        /** When the price backfill's passes run: right away, then 30 s, 2 min and 5 min later,
         *  each only while something is still pending (iOS `startPriceBackfillIfNeeded`). */
        val PRICE_BACKFILL_PASS_DELAYS_MILLIS = longArrayOf(0L, 30_000L, 120_000L, 300_000L)

        /** Days one backfill pass prices through the per-day fallback (iOS `missing.prefix(30)`). */
        const val MAX_FALLBACK_DAYS_PER_PASS = 30

        /** CoinGecko's keyless tier serves at most the last 365 days, by range or by day (iOS f5def5c8). */
        const val KEYLESS_WINDOW_DAYS = 365

        /** How long a learnt first priced day holds (iOS `firstPricedDayLifetime`). */
        private const val FIRST_PRICED_DAY_LIFETIME_MILLIS = 7 * 86_400_000L

        /** A day CoinGecko's keyless `/history` refuses: older than its year (iOS f5def5c8). */
        fun isOutsideKeylessWindow(dayStartMillis: Long, nowMillis: Long = System.currentTimeMillis()): Boolean =
            nowMillis - dayStartMillis > (KEYLESS_WINDOW_DAYS - 1) * 86_400_000L

        /**
         * One price per UTC day from a series (iOS f5def5c8): its first, which is the day's 00:00
         * UTC price, as daily ranges and `/coins/kaspa/history` give it. Hourly ranges (90 days or
         * fewer) used to keep the last, 23:00, so the same day priced differently by how far back
         * the import reached. Today ([todayStart]) keeps its latest: it's still moving and never
         * cached.
         */
        internal fun dailyPricesFirstOfDay(
            points: List<Pair<Long, Double>>,
            todayStart: Long,
            dayOf: (Long) -> Long,
        ): Map<Long, Double> {
            val byDay = HashMap<Long, Double>()
            for ((timestampMillis, price) in points) {
                val day = dayOf(timestampMillis)
                if (day == todayStart || day !in byDay) byDay[day] = price
            }
            return byDay
        }
    }
}

/** [pendingPriceCount] rows were imported with fiatValue 0.0 and a flagging note — their days'
 *  prices are being backfilled in the background and fill in as each fetch lands; only rows
 *  whose price never arrives keep the note for manual pricing. */
data class AddressImportResult(
    val importedCount: Int,
    val pendingPriceCount: Int,
    /** Network fees this address paid that the import counted, for the Fees Spent card. */
    val feeCount: Int = 0,
    /** False when the history fetch gave up partway: what it got is imported, and adding the
     *  address again later imports the rest (iOS ImportResult.historyComplete). */
    val historyComplete: Boolean = true,
)

/**
 * The toast after "Add Kaspa Address", iOS PortfolioTransactionsView's wording a sentence at a
 * time: how many were imported, the fees counted, the prices still loading, and - when the
 * history came back incomplete - that re-adding the address later imports the rest.
 * [feesCounted] renders ". Network fees counted: N" in the app's language.
 */
fun addressImportToastMessage(result: AddressImportResult, feesCounted: (Int) -> String): String {
    var message = if (result.importedCount == 1) {
        tr(R.string.kp_imported_one_transaction)
    } else {
        tr(R.string.kp_imported_n_transactions, result.importedCount)
    }
    if (result.feeCount > 0) message += feesCounted(result.feeCount)
    if (result.pendingPriceCount > 0) {
        message += tr(R.string.kp_import_prices_still_loading, result.pendingPriceCount)
    }
    if (!result.historyComplete) {
        message += tr(R.string.kp_import_history_incomplete)
    }
    return message
}

/** Android's earlier price-pending marker (iOS `legacyPriceUnavailableNote`), still recognised so rows
 *  imported by an older build keep their warning icon and get priced. */
const val PRICE_UNAVAILABLE_NOTE = "Price unavailable — set manually"

/** Marks a [PortfolioTransactionEntity.notes] value as "imported but not yet priced" (iOS
 *  `PortfolioAddressImporter.priceUnavailableNote`): recognised by [isPricePending] for the row's
 *  warning icon and by the price backfill, which fills the price in and takes the marker off. */
const val PRICE_LOADING_NOTE = "Price loading, will fill in automatically"

/** True when [notes] marks a row whose price is still pending, either marker, alone or after the
 *  row's transaction ID (iOS `PortfolioAddressImporter.isPricePending`, bbb15042). */
fun isPricePending(notes: String?): Boolean =
    notes != null && (notes.endsWith(PRICE_LOADING_NOTE) || notes.endsWith(PRICE_UNAVAILABLE_NOTE))

/** An imported row's note is its transaction ID (iOS bbb15042 `PortfolioAddressImporter.note`,
 *  owner 2026-12-04), followed by the marker while its price is still loading. */
fun importedNote(txId: String, pricePending: Boolean): String =
    if (pricePending) "$txId · $PRICE_LOADING_NOTE" else txId

/** [notes] once the price is in: the marker gone, what came before it kept; null when nothing is
 *  left (iOS bbb15042 `settledNote`). */
fun settledNote(notes: String?): String? {
    val text = (notes ?: return null)
        .removeSuffix(PRICE_LOADING_NOTE)
        .removeSuffix(PRICE_UNAVAILABLE_NOTE)
        .trim { it == '·' || it.isWhitespace() }
    return text.ifEmpty { null }
}

/** [row], imported from an address before its note held the transaction ID, with it: only where the
 *  note is empty or still the price marker. Null when there's nothing to fill in (iOS bbb15042
 *  `fillTransactionIdNotesOnce`). */
fun withTransactionIdNote(row: PortfolioTransactionEntity): PortfolioTransactionEntity? {
    val txId = row.sourceTxId ?: return null
    if (row.sourceAddress == null || txId.length != 64) return null
    if (!txId.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
    if (settledNote(row.notes) != null) return null
    return row.copy(notes = importedNote(txId, pricePending = isPricePending(row.notes)))
}

/** Each message in the app's language, read when shown (iOS 46bde0ad, audit 2026-12-01-2 M9);
 *  English if the text can't be read. */
sealed class PortfolioAddressImportError(
    private val english: String,
    @androidx.annotation.StringRes private val resId: Int,
) : Exception(english) {
    override val message: String
        get() = try { tr(resId) } catch (e: Exception) { english }

    object InvalidAddress : PortfolioAddressImportError("That doesn't look like a valid Kaspa address.", R.string.portfolio46_err_invalid_address)
    object NoTransactions : PortfolioAddressImportError("No new transactions found for this address.", R.string.portfolio46_err_no_transactions)
    object HistoryFetchFailed : PortfolioAddressImportError("Couldn't fetch this address's transactions. Check your connection and try again.", R.string.portfolio46_err_history_fetch_failed)
    /** The account signed out or switched while the history loaded (iOS 428a797b, audit #13). */
    object NoActivePortfolio : PortfolioAddressImportError("No active portfolio to import into.", R.string.portfolio46_err_no_active_portfolio)
}
