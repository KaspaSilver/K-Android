package com.kachat.app.viewmodels

import com.kachat.app.R
import com.kachat.app.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.models.PortfolioEntity
import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioFeeSummary
import com.kachat.app.models.PortfolioType
import com.kachat.app.models.signedSompi
import com.kachat.app.services.PortfolioCostLots
import com.kachat.app.services.PortfolioCurrencies
import com.kachat.app.models.RealizedPL
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.repository.AddressImportResult
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.PortfolioRepository
import com.kachat.app.services.PortfolioManager
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Per-portfolio display data for the picker header — computed for every portfolio at once (not
 * just the active one) since every card renders simultaneously. `todayChangeAmount`/Percent are
 * both null when there isn't yet a 24h-old value-history sample for that portfolio (e.g. created
 * today); callers should show a neutral/no-data state rather than a misleading number.
 */
data class PortfolioCardData(
    /** Null without a price: a dash, never $0.00 (iOS 345a03c3, audit 2026-12-03 M21). */
    val currentValue: Double?,
    val todayChangeAmount: Double?,
    val todayChangePercent: Double?
)

/**
 * All-time P&L, not per-lot realized/unrealized — money still held (valued at the current
 * price) plus money already taken out via sells, minus money originally put in. Correct
 * regardless of buy/sell ordering, and doesn't need FIFO/average-cost lot tracking, which is
 * more machinery than a personal manual tracker needs.
 */
data class PortfolioSummary(
    val holdingsKas: Double,
    val totalInvested: Double,
    val totalProceeds: Double,
    val currentValue: Double,
    val totalPL: Double,
    val totalPLPercent: Double,
    /** Lifetime cost basis per KAS across every buy (totalInvested / total KAS ever bought); null
     *  with no buys yet. Matches iOS/desktop's `averageBuyPriceUsd`. */
    val averageBuyPriceUsd: Double? = null,
    /** A buy or sell is recorded in another currency than the app's, so Invested, P&L, its
     *  percent and Avg. Buy Price would add two currencies together: shown as a dash instead.
     *  Holdings and Current Value don't depend on it (iOS e0ecf6ec, audit 2026-11-29). */
    val fiatCurrencyMismatch: Boolean = false,
    /** Buys and sells whose price is still loading. They're in the holdings but not in Invested,
     *  the proceeds or Avg. Buy Price, so Invested and P&L read "—" until they land (iOS f5def5c8). */
    val pendingPriceCount: Int = 0,
)

@HiltViewModel
class PortfolioViewModel @Inject constructor(
    private val repository: PortfolioRepository,
    private val settings: AppSettingsRepository,
    /** Portfolio's chart pair and eye button (KaPay kept them in its AppSettingsRepository). */
    private val portfolioPreferences: com.kachat.app.services.PortfolioPreferences,
    private val portfolioManager: PortfolioManager,
    private val marketPairs: com.kachat.app.services.MarketPairService,
    private val nameServices: com.kachat.app.services.NameServicesClient,
) : ViewModel() {

    // MARK: - Charts against a pair (iOS 39adefe, c42e9a3)
    //
    // Tapping the price (or the portfolio's value) flips the chart into the pair last picked in the
    // panel beside it (iOS 7e0a520b; a gear and a sheet before): bitcoin - or US dollars when the
    // app already counts in bitcoin - VOO, gold or silver.
    // The series is built in that unit for the selected range, so the percent is the move against
    // the pair across that range rather than a fiat figure re-labelled. Nothing else moves: the
    // cards, the stats and the converter stay in the app currency.

    private val _chartPair = MutableStateFlow(com.kachat.app.services.ChartPair.BITCOIN)
    val chartPair: StateFlow<com.kachat.app.services.ChartPair> = _chartPair.asStateFlow()

    init {
        // Whatever was picked last time, from disk.
        viewModelScope.launch { portfolioPreferences.chartPair.collect { _chartPair.value = it } }
    }

    private val _chartFlipped = MutableStateFlow(false)
    val chartFlipped: StateFlow<Boolean> = _chartFlipped.asStateFlow()

    /** The flipped series and price; empty/null while they are still on their way. */
    private val _alternatePriceHistory = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    val alternatePriceHistory: StateFlow<List<Pair<Long, Double>>> = _alternatePriceHistory.asStateFlow()

    private val _alternatePrice = MutableStateFlow<Double?>(null)
    val alternatePrice: StateFlow<Double?> = _alternatePrice.asStateFlow()

    /** Flipped series by unit and base ("btc|90", "xau|1"...), kept across pair switches (owner, 2026-12-07: back to a
     *  pair already seen shows at once rather than loading again), and the latest flipped price by unit. */
    // Kept for the whole process, not this view model: Wallet's price card gets a new one each time the tab comes back,
    // and the flipped chart loaded again every time (owner 2026-12-08). Read through [freshAlternate].
    private val alternateHistoryCache get() = AlternateChartCache.history
    private val alternatePriceCache get() = AlternateChartCache.price
    private var alternateJob: Job? = null

    /** The cache key of what a flip shows now: the pair and the unit it counts in. */
    private fun alternateKey(base: Int): String = "${_chartPair.value.code}|${alternateUnitCode()}|$base"

    /** What a flip shows, given the pick and the app currency: a currency code, or a pair. */
    private fun alternateUnitCode(): String {
        val pair = _chartPair.value
        return if (pair == com.kachat.app.services.ChartPair.BITCOIN) {
            if (currencyNow == "btc") "usd" else "btc"
        } else {
            pair.code
        }
    }

    /** The unit the chart is counting in right now - the app currency unless it is flipped. */
    fun chartUnitCode(): String = if (_chartFlipped.value) alternateUnitCode() else currencyNow

    fun flipChart() {
        if (_chartFlipped.value) {
            _chartFlipped.value = false
            alternateJob?.cancel()
            alternateJob = null
            return
        }
        _chartFlipped.value = true
        // fetched ahead already ([prefetchAlternateChart]): let it land rather than start over
        if (alternateJob?.isActive == true && alternateHistoryCache[alternateKey(baseDaysFor(_priceRangeDays.value))] == null) return
        loadAlternateChart()
    }

    /** Picked in the panel (iOS 7e0a520b `showChart(in:)`): the chart in that pair, or null for
     *  the app's own currency. */
    fun showChart(pair: com.kachat.app.services.ChartPair?) {
        if (pair == null) {
            if (_chartFlipped.value) flipChart()
            return
        }
        _chartFlipped.value = true
        if (pair == _chartPair.value) {
            loadAlternateChart()
            return
        }
        _chartPair.value = pair
        portfolioPreferences.setChartPair(pair)
        alternateJob?.cancel()
        alternateJob = null
        // what was last seen for this pair, at once; nothing of the previous pair's
        _alternatePrice.value = alternatePriceCache[alternateKey(0)]
        _alternatePriceHistory.value = emptyList()
        loadAlternateChart()
    }

    /** The flipped chart fetched ahead while the price page shows, so the first tap or pick is instant (owner,
     *  2026-12-07). Nothing when it's already here. */
    fun prefetchAlternateChart() {
        val key = alternateKey(baseDaysFor(_priceRangeDays.value))
        if (alternateHistoryCache[key] != null && AlternateChartCache.isFresh(key)) return
        if (alternateJob?.isActive == true) return
        loadAlternateChart()
    }

    /**
     * The flipped series for the selected range: the base fetched once per unit and cut like the
     * app-currency one. Bitcoin comes from CoinGecko like any currency; the other pairs are
     * KAS/USD over the pair's own USD price, point by point.
     */
    private fun loadAlternateChart() {
        val pair = _chartPair.value
        val days = _priceRangeDays.value
        val base = baseDaysFor(days)
        val key = alternateKey(base)
        val priceKey = alternateKey(0)
        alternateHistoryCache[key]?.let { cached ->
            _alternatePriceHistory.value = cutToRange(cached, days)
        }
        alternatePriceCache[priceKey]?.let { _alternatePrice.value = it }
        alternateJob?.cancel()
        alternateJob = viewModelScope.launch {
            val isBitcoinPair = pair == com.kachat.app.services.ChartPair.BITCOIN
            if (isBitcoinPair) {
                val code = alternateUnitCode()
                // the series and the price at the same time, not one after the other (owner, 2026-12-07)
                val history = async { alternateHistoryCache[key]?.takeIf { AlternateChartCache.isFresh(key) } ?: repository.getPriceHistory(base, code) }
                val latest = async { repository.getCurrentPriceUsd(code)?.price }
                val series = history.await()
                coroutineContext.ensureActive()
                if (series.isNotEmpty()) {
                    alternateHistoryCache[key] = series
                    if (_priceRangeDays.value == days) _alternatePriceHistory.value = cutToRange(series, days)
                }
                latest.await()?.let {
                    coroutineContext.ensureActive()
                    alternatePriceCache[priceKey] = it
                    _alternatePrice.value = it
                }
                return@launch
            }
            // KAS in dollars over the pair in dollars, at the same moments: the three reads at once (owner, 2026-12-07)
            val haveSeries = alternateHistoryCache[key] != null && AlternateChartCache.isFresh(key)
            val kas = async {
                if (haveSeries) null
                else priceHistoryCache[base]?.takeIf { currencyNow == "usd" } ?: repository.getPriceHistory(base, "usd")
            }
            val pairHistory = async { marketPairs.history(pair, base) }
            val spot = async { if (currencyNow == "usd") currentPriceUsd.value else repository.getCurrentPriceUsd("usd")?.price }
            val pairAnswer = pairHistory.await()
            val spotNow = spot.await()
            coroutineContext.ensureActive()
            val pairLatest = pairAnswer.latest
            if (spotNow != null && pairLatest != null && pairLatest > 0) {
                alternatePriceCache[priceKey] = spotNow / pairLatest
                _alternatePrice.value = spotNow / pairLatest
            }
            val divided = com.kachat.app.services.MarketPairService.divide(kas.await().orEmpty(), pairAnswer.points)
            coroutineContext.ensureActive()
            if (divided.isNotEmpty()) {
                alternateHistoryCache[key] = divided
                if (_priceRangeDays.value == days) _alternatePriceHistory.value = cutToRange(divided, days)
            }
        }
    }

    /** What a typed name points to on every service, .kachat first - the primary answer and the
     *  "Other domains" (iOS 6ac48a7). */
    suspend fun resolveEverywhere(input: String): List<com.kachat.app.services.NameResolution> =
        runCatching { nameServices.resolveEverywhere(input) }.getOrDefault(emptyList())

    // MARK: - A ledger that can't be read or saved (iOS 1c54aa68 `ledgerNotice`, audit 2026-12-10-6 R2, -7)

    private val _ledgerNotice = MutableStateFlow<String?>(null)
    /** A sentence for Portfolio to show while a change couldn't be saved: the unreadable-ledger one when a read of
     *  the saved rows failed too, else plainly not saved. Cleared once the rows read again ([retryUnreadableLedger]),
     *  and on an account switch. */
    val ledgerNotice: StateFlow<String?> = _ledgerNotice.asStateFlow()
    /** A read of the saved rows failed; read again on [retryUnreadableLedger]. */
    @Volatile private var ledgerReadFailed = false
    private val ledgerRetry = MutableStateFlow(0)

    init {
        viewModelScope.launch {
            repository.ledgerWriteFailures.collect {
                _ledgerNotice.value = ledgerNoticeText(readFailed = ledgerReadFailed)
            }
        }
        viewModelScope.launch {
            // the other account's notice isn't this one's
            repository.activeAddress.drop(1).collect { _ledgerNotice.value = null }
        }
    }

    /** What a change that wasn't saved is told: the unreadable-ledger sentence only when that's why (iOS 1c54aa68
     *  Add to Portfolio's `ledgerNotice ?? "Couldn't save the changes"`). */
    fun unsavedNotice(): String = ledgerNoticeText(readFailed = ledgerReadFailed)

    private fun ledgerNoticeText(readFailed: Boolean): String =
        tr(if (readFailed) R.string.a1c54b_misc_portfolio_unreadable else R.string.posts_couldnt_save_changes)

    /** The saved rows, read again after a read that failed, once [retryUnreadableLedger] asks; a read that works
     *  clears the notice. Never ends the flow (a stateIn that threw would take the screen with it). */
    private fun <T> kotlinx.coroutines.flow.Flow<T>.readAgainWhenUnreadable(): kotlinx.coroutines.flow.Flow<T> =
        onEach {
            if (ledgerReadFailed) {
                ledgerReadFailed = false
                _ledgerNotice.value = null
            }
        }.retryWhen { cause, _ ->
            if (cause is kotlinx.coroutines.CancellationException) return@retryWhen false
            Log.w("PortfolioViewModel", "Portfolio's saved rows couldn't be read", cause)
            ledgerReadFailed = true
            val asked = ledgerRetry.value
            ledgerRetry.first { it != asked }
            true
        }

    /**
     * Rows that couldn't be read are read again (Portfolio shown, K back in front); the notice goes once they read
     * (iOS 1c54aa68 `retryUnreadableLedger`). Nothing unreadable: nothing to do.
     */
    fun retryUnreadableLedger() {
        if (ledgerReadFailed) ledgerRetry.value = ledgerRetry.value + 1
    }

    val transactions = repository.getTransactions()
        .readAgainWhenUnreadable()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Every portfolio's network fees: they come out of what it holds (iOS 7eafb246). */
    private val walletFees = repository.getFeesForActiveWallet()

    /** Every portfolio's rows and fees, for the figures of more than the active one. */
    private val walletLedger = combine(repository.getAllTransactionsForWallet(), walletFees) { rows, fees -> rows to fees }

    /** Every portfolio's rows for this wallet - read synchronously by [portfolioIdsContaining]. */
    private val allWalletTransactions = repository.getAllTransactionsForActiveWallet()
        .readAgainWhenUnreadable()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every portfolio for the current wallet (up to [PortfolioManager.MAX_PORTFOLIOS]) and which one is active — back the picker header. */
    val portfolios: StateFlow<List<PortfolioEntity>> = portfolioManager.getPortfolios()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val activePortfolioId: StateFlow<String?> = portfolioManager.activePortfolioIdFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setActivePortfolio(id: String) = portfolioManager.setActivePortfolio(id)

    fun addPortfolio(name: String) {
        viewModelScope.launch { portfolioManager.addPortfolio(name) }
    }

    /** True once the wallet's list has loaded EMPTY: every portfolio was deleted (iOS 5213b7a2,
     *  owner 2026-12-01). False while it loads, so nothing asks to create one before it knows. */
    val hasNoPortfolios: StateFlow<Boolean> = portfolioManager.getPortfolios()
        .map { it.isEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Creates a portfolio and makes it active; [onDone] gets it, or null at the limit or with no
     *  wallet (iOS 5213b7a2: Create a Portfolio, then the + sheet or Add to Portfolio's details). */
    fun createPortfolio(name: String, onDone: (PortfolioEntity?) -> Unit) {
        viewModelScope.launch {
            val made = try {
                portfolioManager.addPortfolio(name)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PortfolioViewModel", "Portfolio not created", e)
                null
            }
            onDone(made)
        }
    }

    fun renamePortfolio(id: String, newName: String) {
        viewModelScope.launch { portfolioManager.renamePortfolio(id, newName) }
    }

    fun reorderPortfolios(orderedIds: List<String>) {
        viewModelScope.launch { portfolioManager.reorderPortfolios(orderedIds) }
    }

    /** The wallet's chatting address, or null with no wallet loaded. */
    val chattingAddress: String? get() = repository.chattingAddress()

    fun deletePortfolio(id: String) {
        viewModelScope.launch {
            // Its fees go with its rows (iOS forgetPortfolio).
            if (portfolioManager.deletePortfolio(id)) repository.forgetPortfolioFees(id)
        }
    }

    private val _currentPriceUsd = MutableStateFlow<Double?>(null)
    val currentPriceUsd: StateFlow<Double?> = _currentPriceUsd.asStateFlow()

    /** The currency [_currentPriceUsd] (and [_priceChange24h]) is in, like [SevenDaySeries.currency]
     *  (audit 2026-12-07 L17). Declared before the init block, which sets it. */
    private var priceCurrency: String? = null

    /** KAS price's percent change over the last 24 hours, from CoinGecko's own rolling 24h
     *  figure (not derived from [priceHistory], which is a chart-range the user can toggle) —
     *  shown next to the price in [PortfolioSummaryCard]. Null while unavailable rather than 0,
     *  so the UI can distinguish "no data yet" from "flat". */
    private val _priceChange24h = MutableStateFlow<Double?>(null)
    val priceChange24h: StateFlow<Double?> = _priceChange24h.asStateFlow()

    /** Market cap and market-cap rank, shown under the price chart's converter. Left at the last
     *  good value on a failure - a rank that blinks out because one request timed out is worse
     *  than a slightly stale one. */
    private val _marketCap = MutableStateFlow<Double?>(null)
    val marketCap: StateFlow<Double?> = _marketCap.asStateFlow()
    private val _marketCapRank = MutableStateFlow<Int?>(null)
    val marketCapRank: StateFlow<Int?> = _marketCapRank.asStateFlow()

    /** Backs PortfolioScreen's pull-to-refresh indicator - true while a refreshPrice() call's price + history fetches are both still in flight. */
    private val _isRefreshingPortfolio = MutableStateFlow(false)
    val isRefreshingPortfolio: StateFlow<Boolean> = _isRefreshingPortfolio.asStateFlow()

    private val _priceHistory = MutableStateFlow<List<Pair<Long, Double>>>(emptyList())
    val priceHistory: StateFlow<List<Pair<Long, Double>>> = _priceHistory.asStateFlow()

    /** Backs the range switcher: 1D / 1W / 1M / 3M / YTD / 1Y / All. YTD is not a fixed number
     *  of days - it is computed when read, so it is right the moment midnight passes - and All is
     *  [PortfolioRepository.ALL_TIME_DAYS], everything there is (iOS 20be932, 650b0f7). Opens on
     *  1D every launch, as iOS's `priceRangeDays = 1` does - the choice is not kept. */
    private val _priceRangeDays = MutableStateFlow(1)
    val priceRangeDays: StateFlow<Int> = _priceRangeDays.asStateFlow()

    // settings.currency, not [currency]: that one is declared further down, and a property
    // initializer here can't read it yet.
    val summary: StateFlow<PortfolioSummary> = combine(transactions, walletFees, currentPriceUsd, settings.currency) { txs, fees, price, code ->
        computeSummary(txs, price ?: 0.0, code, PortfolioCurrencies.countedFees(fees, txs))
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), computeSummary(emptyList(), 0.0))

    /** The active portfolio's network fees, for the Fees Spent card (iOS 61eff0f). */
    val feeSummary: StateFlow<PortfolioFeeSummary> =
        combine(walletFees, activePortfolioId, settings.currency) { fees, activeId, code ->
            // Fees priced in another currency don't add to this one (iOS e0ecf6ec).
            com.kachat.app.services.PortfolioCurrencies.feeSummary(fees, activeId, code)
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PortfolioFeeSummary())

    /** The active portfolio's realized profit and loss by calendar year, newest first: every year with a sell, and this
     *  one always (iOS e0b9b90f `realizedPLByYear`, owner 2027-01-02). */
    val realizedPLByYear: StateFlow<List<RealizedPL>> = combine(transactions, settings.currency) { txs, code ->
        computeRealizedPLByYear(txs, thisYear(), code)
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf(RealizedPL(thisYear()))
    )

    /** The same for the current calendar year. */
    val realizedPLThisYear: StateFlow<RealizedPL> = realizedPLByYear
        .map { years -> thisYear().let { year -> years.firstOrNull { it.year == year } ?: RealizedPL(year) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RealizedPL(thisYear()))

    /** Holdings' USD value at each price-history point — not the price itself, see [computeValueHistory]. */
    val valueHistory: StateFlow<List<Pair<Long, Double>>> =
        combine(transactions, walletFees, priceHistory, priceRangeDays) { txs, fees, prices, range ->
            // None with nothing bought yet: not a flat line of zeros (iOS 345a03c3, audit 2026-12-03 L19).
            if (txs.isEmpty()) return@combine emptyList<Pair<Long, Double>>()
            val series = computeValueHistory(txs, prices, PortfolioCurrencies.countedFees(fees, txs))
            // All: from the first transaction to today. The price history reaches back to 2023,
            // and before anything was bought the value is a flat zero - not the portfolio's story
            // (iOS 00a2b88).
            if (range != PortfolioRepository.ALL_TIME_DAYS) return@combine series
            val firstTransaction = txs.minOfOrNull { it.timestampMillis } ?: return@combine series
            val start = firstTransaction - 86_400_000L
            val trimmed = series.filter { it.first >= start }
            if (trimmed.size >= 2) trimmed else series
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var priceHistoryJob: Job? = null

    // Per-range (days -> history) session cache. Re-selecting an already-fetched range applies
    // instantly with no network call — both nicer UX and, more importantly, far less likely to
    // hit CoinGecko's public-API rate limit (429) than re-fetching on every single tap of the
    // range cycle. Backed by a second, persistent layer surviving relaunches (see
    // [PortfolioRepository.readPersistedPriceHistory] and fetchPriceHistory below for the
    // session -> persisted -> network lookup order). Cleared on refreshPrice() (an explicit "get
    // me current data" action) since a genuine refresh should bypass stale cached history, not
    // just the current range's live price.
    //
    // Declared before the init block below, which calls refreshPrice() -> this map, on purpose:
    // Kotlin runs property initializers and init blocks in textual declaration order, so this had
    // been declared AFTER that init block once, and refreshPrice() crashed with a
    // NullPointerException on priceHistoryCache.clear() every single time the ViewModel was first
    // constructed (i.e. on every visit to the Portfolio tab) — confirmed via device crash logcat.
    private val priceHistoryCache = mutableMapOf<Int, List<Pair<Long, Double>>>()

    /** Lowercase ISO 4217 code - see [AppSettingsRepository.currency]. Declared before the init
     *  block below for the same reason [priceHistoryCache] is (see its doc comment): Kotlin runs
     *  property initializers in textual order, and [refreshPrice] reads [currency].value. */
    val currency: StateFlow<String> = settings.currency
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), "usd")

    /** The currency as the settings last gave it: [currency]'s own value is "usd" until a screen reads it, and a price fetched as
     *  dollars would then stand under another currency's symbol. */
    @Volatile private var latestCurrency: String? = null
    private val currencyNow: String get() = latestCurrency ?: currency.value

    /** A 7-day price history kept independent of [priceHistory]'s user-selected chart range
     *  (1/7/30d) — the portfolio picker header's "today's change" per-card figures need a stable
     *  window that doesn't shift just because the user toggled the visible chart. Declared before
     *  the init block below for the same textual-order reason [priceHistoryCache] is. */
    private val _sevenDayPriceHistory = MutableStateFlow(SevenDaySeries(null, emptyList()))

    /** The 7-day series and the currency it is in: the 24h figure uses it only when that is the
     *  app's currency now, so a switch never sets one currency against another (iOS 1e8a5e22,
     *  audit 2026-12-06 M1: USD to JPY read ~+15,000%). */
    private data class SevenDaySeries(val currency: String?, val points: List<Pair<Long, Double>>)

    /** Every portfolio's current value + today's change, for the picker header — computed from
     *  every portfolio's own transactions (not just the active one) replayed against
     *  [_sevenDayPriceHistory], since every card renders simultaneously. */
    val cardSummaries: StateFlow<Map<String, PortfolioCardData>> = combine(
        portfolios, walletLedger, currentPriceUsd, _sevenDayPriceHistory, currency
    ) { portfolioList, (allTransactions, allFees), price, sevenDay, currencyCode ->
        // the 7-day series in another currency than the live value: no figure (iOS 1e8a5e22, audit 2026-12-06 M1)
        val sevenDayHistory = sevenDay.points.takeIf { sevenDay.currency == currencyCode }
        portfolioList.associate { portfolio ->
            val scoped = allTransactions.filter { it.portfolioId == portfolio.id }
            val fees = PortfolioCurrencies.countedFees(allFees, scoped)
            val currentValue = price?.let { computeSummary(scoped, it, fees = fees).currentValue }
            // against the value shown now, at the live price (iOS e15d1503, owner 2026-12-05: the card and the Value
            // chart disagreed)
            val todayChange = sevenDayHistory?.let { computeTodayChange(computeValueHistory(scoped, it, fees), currentValue) }
            portfolio.id to PortfolioCardData(currentValue, todayChange?.first, todayChange?.second)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    /** What every portfolio is worth together, on Wallet's Portfolio square (iOS a512e744
     *  `WalletPortfolioValueText`); null with no portfolio or no price yet. */
    val totalValue: StateFlow<Double?> = combine(
        portfolios, walletLedger, currentPriceUsd
    ) { portfolioList, (allTransactions, allFees), price ->
        totalPortfolioValue(portfolioList.map { it.id }, allTransactions, price, allFees)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The currency code the most recent [refreshPrice] actually fetched in — lets the currency
     *  collector below distinguish "DataStore just emitted the currency we already fetched" from
     *  a real change, without drop(1)'s ordering assumption (which skipped the stored currency's
     *  first emission entirely: a non-USD user's init fetch ran with the "usd" placeholder before
     *  DataStore had emitted, and the real currency's arrival was then dropped). */
    private var lastFetchedCurrency: String? = null

    /** Deferred retry after a failed fetch — waits out CoinGecko's Retry-After window when the
     *  repository recorded one, exponential backoff otherwise. See [scheduleRetry]. */
    private var retryJob: Job? = null
    private var retryBackoffMillis = INITIAL_RETRY_BACKOFF_MILLIS

    init {
        // Portfolio is open: its wallet-load price backfill may start (iOS 428a797b: made on
        // first open, never at launch).
        repository.markPortfolioOpened()
        // Non-forced: paints the persisted price/history instantly and only hits the network for
        // what's actually stale. Every screen that instantiates its own PortfolioViewModel (Send,
        // Cold Storage, Portfolio tab...) runs this init, and the forced variant's cache-bypassing
        // triple fetch (price + chart range + 7d cards) was enough to trip CoinGecko's keyless
        // throttle (429, Retry-After 59s) during ordinary navigation — leaving the price blank
        // with nothing ever retrying.
        refreshPrice(force = false)
        // Currency changed elsewhere (Settings, or the Welcome Guide's currency step) while
        // Portfolio is already alive - re-fetch in the new currency rather than leaving stale
        // numbers on screen mislabeled with a new currency's symbol.
        viewModelScope.launch {
            settings.currency.distinctUntilChanged().collect { code ->
                latestCurrency = code
                if (code != lastFetchedCurrency) {
                    // the old currency's 7-day series goes with it (iOS 1e8a5e22, audit 2026-12-06 M1)
                    _sevenDayPriceHistory.value = SevenDaySeries(null, emptyList())
                    refreshPrice()
                }
            }
        }
    }

    /**
     * Portfolio's eye button: every amount on that screen reads as dots, the KAS price and the
     * percentages aside. Persisted, so a hidden portfolio stays hidden across launches.
     */
    val valuesHidden: StateFlow<Boolean> = portfolioPreferences.portfolioValuesHidden

    fun toggleValuesHidden() {
        portfolioPreferences.setPortfolioValuesHidden(!valuesHidden.value)
    }

    /** Wallet's eye (iOS 217f59ed `WalletPrivacy`): what the account holds, hidden on the Wallet screen. */
    val walletValuesHidden: StateFlow<Boolean> = portfolioPreferences.walletValuesHidden

    fun toggleWalletValuesHidden() {
        portfolioPreferences.setWalletValuesHidden(!walletValuesHidden.value)
    }

    /**
     * Coming back to the app with this screen already up: a price older than five minutes, or
     * none at all, is fetched again - just the price, not the whole launch burst, which is what
     * CoinGecko's keyless tier throttles. A fresh one is left alone.
     */
    fun refreshSpotPriceIfStale() {
        val currencyCode = currencyNow
        val persisted = repository.readPersistedPrice(currencyCode)
        val fresh = persisted != null && _currentPriceUsd.value != null &&
            System.currentTimeMillis() - persisted.fetchedAtMillis < SPOT_PRICE_STALE_MILLIS
        if (fresh) return
        viewModelScope.launch {
            val result = repository.getCurrentPriceUsd(currencyCode)
            // A fetch started before a currency switch answers in the old currency (iOS 5848fb0).
            if (currencyCode != currencyNow) return@launch
            if (result != null) {
                _currentPriceUsd.value = result.price
                _priceChange24h.value = result.change24hPercent
                priceCurrency = currencyCode
                com.kachat.app.util.KasPriceAge.note(currencyCode, System.currentTimeMillis())
                retryBackoffMillis = INITIAL_RETRY_BACKOFF_MILLIS
            } else {
                scheduleRetry()
            }
        }
    }

    /** When the price card's line was last fetched for it; see [refreshChartIfStale]. */
    private var lastChartRefreshAt: Long? = null

    /**
     * The Wallet tab's price card, or a Portfolio screen, coming on screen or back with the app (iOS
     * a512e744 `refreshChartIfStale`): the price as above, and the line again when it's a quarter of
     * an hour old; yesterday's stayed beside today's price (iOS 345a03c3, audit 2026-12-03 M20).
     * What's drawn stays until the new one lands.
     */
    fun refreshChartIfStale() {
        val now = System.currentTimeMillis()
        val last = lastChartRefreshAt
        // this view model's own first load (its init) counts as the first, but not one that failed:
        // the card spun until its retry (iOS 345a03c3, audit 2026-12-03 L20)
        val failed = _priceHistory.value.isEmpty() && priceHistoryJob?.isActive != true
        if (last == null && !failed) {
            lastChartRefreshAt = now
            return
        }
        refreshSpotPriceIfStale()
        if (!failed && last != null && !isChartStale(last, now)) return
        lastChartRefreshAt = now
        fetchPriceHistory(_priceRangeDays.value, force = true)
    }

    /**
     * [force] (the default — pull-to-refresh and currency changes) bypasses every cache; the
     * init-time call passes false so fresh persisted data short-circuits the network entirely.
     * Either way the persisted last-known price paints first, so a failed or throttled fetch
     * degrades to a slightly stale number instead of a blank dash, and any failure schedules a
     * deferred retry via [scheduleRetry] rather than parking forever.
     */
    fun refreshPrice(force: Boolean = true) {
        retryJob?.cancel()
        val currencyCode = currencyNow
        lastFetchedCurrency = currencyCode
        // Paint the last-known price immediately — it's the latest successful fetch for this
        // currency, so it's never worse than what's on screen (and clears a stale currency's
        // number after a currency switch, since the key is per-currency).
        val persisted = repository.readPersistedPrice(currencyCode)
        if (persisted != null) {
            _currentPriceUsd.value = persisted.price
            _priceChange24h.value = persisted.change24hPercent
            priceCurrency = currencyCode
            // its age shows: an old saved price is marked stale (iOS 1c54aa68, audit 2026-12-10-5 M8)
            com.kachat.app.util.KasPriceAge.note(currencyCode, persisted.fetchedAtMillis)
        } else if (!keepsShownPrice(priceCurrency, currencyCode)) {
            // none saved for the new currency: "--" until its fetch lands, never the old currency's
            // price under the new symbol, as the 7-day series is (audit 2026-12-07 L17)
            _currentPriceUsd.value = null
            _priceChange24h.value = null
            priceCurrency = currencyCode
            com.kachat.app.util.KasPriceAge.note(currencyCode, null)
        }
        val priceIsFresh = persisted != null &&
            System.currentTimeMillis() - persisted.fetchedAtMillis < PortfolioRepository.CURRENT_PRICE_FRESH_MILLIS
        val priceJob = viewModelScope.launch {
            if (!force && priceIsFresh) return@launch
            val result = repository.getCurrentPriceUsd(currencyCode)
            // A fetch started before a currency switch answers in the old currency (iOS 5848fb0).
            if (currencyCode != currencyNow) return@launch
            if (result != null) {
                _currentPriceUsd.value = result.price
                _priceChange24h.value = result.change24hPercent
                priceCurrency = currencyCode
                com.kachat.app.util.KasPriceAge.note(currencyCode, System.currentTimeMillis())
                retryBackoffMillis = INITIAL_RETRY_BACKOFF_MILLIS
            } else {
                scheduleRetry()
            }
        }
        viewModelScope.launch {
            repository.getMarketStats(currencyCode)?.takeIf { currencyCode == currencyNow }?.let { (cap, rank) ->
                _marketCap.value = cap
                _marketCapRank.value = rank
            }
        }
        if (force) {
            priceHistoryCache.clear()
        }
        fetchPriceHistory(_priceRangeDays.value, force = force)
        fetchSevenDayPriceHistoryForCards(force = force)
        val historyJob = priceHistoryJob
        viewModelScope.launch {
            _isRefreshingPortfolio.value = true
            priceJob.join()
            historyJob?.join()
            _isRefreshingPortfolio.value = false
        }
    }

    /**
     * Retries a failed fetch after CoinGecko's own Retry-After window when the repository
     * recorded one ([PortfolioRepository.throttledUntilMillis], observed live at 59 seconds —
     * far past the old in-place retry's 10s cap, which guaranteed every retry landed inside the
     * window and failed too), and with exponential backoff for plain failures (offline, DNS).
     * The retry is a non-forced [refreshPrice], so anything cached fresh in the meantime is
     * served without burning more rate-limit budget. Re-scheduling with the same window is
     * idempotent; the job dies with the ViewModel's scope.
     */
    private fun scheduleRetry() {
        val throttleWaitMillis = repository.throttledUntilMillis?.let {
            maxOf(it - System.currentTimeMillis(), 0L) + 1_000L
        }
        val waitMillis = throttleWaitMillis ?: retryBackoffMillis.also {
            retryBackoffMillis = minOf(it * 2, MAX_RETRY_BACKOFF_MILLIS)
        }
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            delay(waitMillis)
            refreshPrice(force = false)
        }
    }

    /** The one in-flight refresh of [_sevenDayPriceHistory] (dedup, like [priceHistoryJob]). */
    private var sevenDayHistoryJob: Job? = null

    /** Bumped by every [fetchSevenDayPriceHistoryForCards] that starts a fresh refresh (a forced
     *  refresh or a currency switch), so a superseded task can neither write its result nor
     *  clear the in-flight slot from under its successor. */
    private var sevenDayHistoryEpoch = 0

    /**
     * Fetches (or refetches, on a currency change) the fixed 7-day window [_sevenDayPriceHistory]
     * relies on — independent of whatever range the visible chart is currently toggled to.
     *
     * Stale-while-refresh, same as the chart: whatever 7-day curve is already persisted paints
     * at once, however old (the Value card's 24h figure from an hour-old curve is still the
     * right figure, and it beats "not available yet"), and a network refresh runs behind it
     * unless the copy is inside the 10-minute TTL. The refresh is staggered behind the launch
     * burst (price + stats + chart), which is exactly the burst that trips CoinGecko's
     * keyless-tier 429, and it retries on a growing backoff rather than giving up on the first
     * empty answer - one throttled reply used to leave the card blank until the next launch.
     * [force] (pull-to-refresh) skips the TTL early-out but still paints the stale copy first.
     */
    private fun fetchSevenDayPriceHistoryForCards(force: Boolean = false) {
        val currencyCode = currencyNow
        // The cards' week comes out of the 90-day base when that is already on hand - one fewer
        // request against a tier that throttles bursts (iOS 39adefe).
        if (!force) {
            priceHistoryCache[90]?.let { base ->
                val week = cutToRange(base, 7)
                if (week.size >= 2) {
                    _sevenDayPriceHistory.value = SevenDaySeries(currencyCode, week)
                    return
                }
            }
        }
        repository.readPersistedPriceHistory(7, currencyCode)?.let { persisted ->
            _sevenDayPriceHistory.value = SevenDaySeries(currencyCode, persisted.points)
            if (!force && System.currentTimeMillis() - persisted.fetchedAtMillis < PortfolioRepository.PRICE_HISTORY_CACHE_TTL_MILLIS) {
                return
            }
        }
        if (force || currencyCode != lastSevenDayCurrency) {
            // A refresh or currency switch supersedes whatever is in flight.
            sevenDayHistoryJob?.cancel()
            sevenDayHistoryJob = null
            sevenDayHistoryEpoch++
        }
        lastSevenDayCurrency = currencyCode
        if (sevenDayHistoryJob != null) return
        val epoch = sevenDayHistoryEpoch
        sevenDayHistoryJob = viewModelScope.launch {
            try {
                var result: List<Pair<Long, Double>> = emptyList()
                for (delayMillis in SEVEN_DAY_RETRY_DELAYS_MILLIS) {
                    delay(delayMillis)
                    if (sevenDayHistoryEpoch != epoch) return@launch
                    result = repository.getPriceHistory(7, currencyCode)
                    if (result.isNotEmpty()) break
                }
                if (sevenDayHistoryEpoch != epoch || result.isEmpty()) return@launch
                repository.persistPriceHistory(result, 7, currencyCode)
                // a fetch started before a currency switch answers in the old one (iOS 1e8a5e22, audit 2026-12-06 M1)
                if (currencyCode != currencyNow) return@launch
                _sevenDayPriceHistory.value = SevenDaySeries(currencyCode, result)
            } finally {
                if (sevenDayHistoryEpoch == epoch) sevenDayHistoryJob = null
            }
        }
    }

    /** The currency the in-flight (or last) 7-day refresh was for - a switch supersedes it. */
    private var lastSevenDayCurrency: String? = null

    /** Days since 1 January, at least two (so a chart has a line to draw on New Year's Day, and
     *  YTD never lands on 1D) - the YTD button's range, computed at the moment it is used rather
     *  than stored, so it is right after midnight (iOS 20be932, `yearToDateDays`). */
    fun yearToDateDays(): Int {
        val now = java.util.Calendar.getInstance()
        val startOfYear = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.MONTH, java.util.Calendar.JANUARY)
            set(java.util.Calendar.DAY_OF_MONTH, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val days = ((now.timeInMillis - startOfYear.timeInMillis) / 86_400_000L).toInt()
        return days.coerceAtLeast(2)
    }

    /** Switches the price chart's window (1/7/30 days) and refetches history for it. */
    fun setPriceRangeDays(days: Int) {
        if (_priceRangeDays.value == days) {
            // the range shown, asked again (its picker coming on screen): one whose chart didn't load is fetched now, as a
            // second tap on its pill did before the cycle button (iOS 7612c310, audit 2026-12-08-6 L38)
            if (com.kachat.app.ui.screens.portfolio.PortfolioRangeCycle.refetchesShownRange(
                    cached = priceHistoryCache[baseDaysFor(days)] != null,
                    fetching = priceHistoryJob?.isActive == true,
                )
            ) fetchPriceHistory(days)
            return
        }
        _priceRangeDays.value = days
        fetchPriceHistory(days)
        // A flipped chart follows the range too - the percent is the move against the pair
        // across the range being looked at.
        if (_chartFlipped.value) loadAlternateChart()
    }

    /**
     * Which fetch a range is served from. Seven buttons, three requests: a day of 5-minute
     * points, 90 days hourly (1W, 1M and 3M are cuts of it), 365 days daily (YTD and 1Y), and
     * All, which is its own thing. Every range used to be its own CoinGecko call, and the
     * keyless tier throttles bursts - so tapping along the picker parked ranges on retries with
     * nothing to show. Cutting a base is local and instant (iOS 39adefe).
     */
    private fun baseDaysFor(days: Int): Int = when {
        days == PortfolioRepository.ALL_TIME_DAYS -> PortfolioRepository.ALL_TIME_DAYS
        days <= 1 -> 1
        days <= 90 -> 90
        else -> 365
    }

    /** The last [days] of a base series - the cut that makes a range tap cost nothing. */
    private fun cutToRange(base: List<Pair<Long, Double>>, days: Int): List<Pair<Long, Double>> {
        if (days == PortfolioRepository.ALL_TIME_DAYS || base.isEmpty()) return base
        val cutoff = System.currentTimeMillis() - days * 86_400_000L
        val cut = base.filter { it.first >= cutoff }
        // A base that does not reach back far enough (a young listing, a short response) is
        // better shown whole than as two points.
        return if (cut.size >= 2) cut else base
    }

    /**
     * Serves [days] from [priceHistoryCache] if already fetched this session, then from the
     * persisted 10-minute cache (surviving relaunches — see
     * [PortfolioRepository.readPersistedPriceHistory]), before hitting the network — cancelling
     * any still-in-flight fetch first (rapidly tapping the range cycle otherwise fires
     * overlapping requests — see [priceHistoryCache]'s doc comment for why that's a real problem,
     * not just wasteful). [force] (explicit refresh, see [refreshPrice]) skips both caches.
     *
     * An empty network result gets one paced retry (on top of the Retry-After-honoring retry
     * inside [PortfolioRepository.getPriceHistory] itself), then falls back to the persisted copy
     * for this range even if stale — a rate-limited fetch was previously either wiping out the
     * whole chart card (it only renders when `priceHistory.size >= 2`) or getting stuck silently
     * showing a stale *range* forever (every range's fetch coming back empty left the first
     * loaded range's ~1-day curve on screen no matter which range was selected) — both confirmed
     * via on-device repro; a stale curve for the *requested* range beats either. Only if there's
     * nothing at all is [_priceHistory] left alone, preserving whatever chart is on screen
     * instead of blanking it, and the range simply retried on its next selection since nothing
     * was cached.
     */
    private fun fetchPriceHistory(days: Int, force: Boolean = false) {
        val currencyCode = currencyNow
        val baseDays = baseDaysFor(days)
        if (!force) {
            priceHistoryCache[baseDays]?.let { cached ->
                _priceHistory.value = cutToRange(cached, days)
                return
            }
        }
        val persisted = repository.readPersistedPriceHistory(baseDays, currencyCode)
        if (!force && persisted != null &&
            System.currentTimeMillis() - persisted.fetchedAtMillis < PortfolioRepository.PRICE_HISTORY_CACHE_TTL_MILLIS
        ) {
            priceHistoryCache[baseDays] = persisted.points
            _priceHistory.value = cutToRange(persisted.points, days)
            return
        }
        // The line this range last read, however old, is drawn at once and the fresh one replaces it when it lands:
        // past the cache's 10 minutes the card stood empty until the network answered (owner 2026-12-08: Wallet's
        // KAS price chart took a while to load).
        val shownNow = priceHistoryCache[baseDays] ?: persisted?.points
        if (!shownNow.isNullOrEmpty()) _priceHistory.value = cutToRange(shownNow, days)
        priceHistoryJob?.cancel()
        priceHistoryJob = viewModelScope.launch {
            // spotHint: Gate.io's fallback scales its dollar candles by today's price (iOS).
            var result = repository.getPriceHistory(baseDays, currencyCode, spotHint = currentPriceUsd.value)
            if (result.isEmpty() && repository.throttledUntilMillis == null) {
                // One paced retry — worth it only when we're not inside a known throttle window
                // (a recorded Retry-After means this retry is guaranteed to 429 too; let
                // scheduleRetry below wait the window out instead).
                delay(3_000)
                result = repository.getPriceHistory(baseDays, currencyCode, spotHint = currentPriceUsd.value)
            }
            // A fetch started before a currency switch answers in the old currency (iOS 5848fb0).
            if (currencyCode != currencyNow) return@launch
            val networkFailed = result.isEmpty()
            if (result.isNotEmpty()) {
                repository.persistPriceHistory(result, baseDays, currencyCode)
            } else {
                result = repository.readPersistedPriceHistory(baseDays, currencyCode)?.points ?: emptyList()
            }
            if (result.isNotEmpty()) {
                priceHistoryCache[baseDays] = result
                _priceHistory.value = cutToRange(result, days)
            }
            if (networkFailed) {
                // The stale fallback (if any) is on screen; get fresh data once the throttle
                // window or backoff passes rather than leaving this range stale until the next
                // manual refresh.
                scheduleRetry()
            }
        }
    }

    fun addTransaction(
        type: String,
        amountKas: Double,
        fiatValue: Double,
        timestampMillis: Long = System.currentTimeMillis(),
        notes: String? = null,
        portfolioId: String? = null,
        sourceAddress: String? = null,
        sourceTxId: String? = null,
        /** What [fiatValue] was typed or priced in (lowercase code); callers that don't say mean
         *  the app's (iOS e0ecf6ec). */
        currency: String? = null,
        /** Told whether the row was saved: Add to Portfolio's sheet never looks done when it isn't (iOS 1c54aa68,
         *  audit 2026-12-10-7). */
        onSaved: ((Boolean) -> Unit)? = null,
    ) {
        val amountSompi = kasToSompiOrNull(amountKas) ?: run {
            onSaved?.invoke(false)
            return
        }
        viewModelScope.launch {
            val saved = repository.addTransaction(
                type, amountSompi, fiatValue, timestampMillis, notes,
                portfolioId = portfolioId, sourceAddress = sourceAddress, sourceTxId = sourceTxId,
                currency = currency,
            )
            onSaved?.invoke(saved)
        }
    }

    /**
     * Which portfolios already hold a row for this source.
     *
     * One question asked by every "Add to Portfolio" path - the address histories and ChangeNOW
     * swaps - so a duplicate reads the same wherever it is about to happen.
     */
    fun portfolioIdsContaining(sourceTxId: String): Set<String> =
        if (sourceTxId.isEmpty()) emptySet()
        else allWalletTransactions.value.filter { it.sourceTxId == sourceTxId }.map { it.portfolioId }.toSet()

    /** Portfolios holding the same money under any of [keys]: a swap's key and its Kaspa
     *  transactions (iOS 46bde0ad, audit 2026-12-01-2 M11). */
    fun portfolioIdsContaining(keys: Collection<String>): Set<String> {
        val wanted = keys.filter { it.isNotEmpty() }.toSet()
        if (wanted.isEmpty()) return emptySet()
        return allWalletTransactions.value.filter { it.sourceTxId in wanted }.map { it.portfolioId }.toSet()
    }

    /** The Buy/Sell History swap keys a Kaspa transaction may already be in a portfolio under
     *  (iOS `SwapService.portfolioKeys(forKaspaTxId:)`, M11). */
    fun swapPortfolioKeys(kaspaTxId: String): List<String> = repository.swapPortfolioKeys(kaspaTxId)


    /**
     * The KAS price on a given day, for prefilling "Add to Portfolio". Today's price on a
     * transaction from last year would quietly misstate every figure the portfolio derives from
     * it, so the sheet asks for the price ON THAT DAY.
     */
    suspend fun historicalPrice(timestampMillis: Long): Double? =
        repository.getHistoricalPrice(timestampMillis, currencyNow)

    fun updateTransaction(
        id: String, type: String, amountKas: Double, fiatValue: Double, timestampMillis: Long, notes: String? = null,
        /** The currency the editor showed the row in (its own); null keeps the row's. */
        currency: String? = null,
    ) {
        val amountSompi = kasToSompiOrNull(amountKas) ?: return
        viewModelScope.launch {
            repository.updateTransaction(id, type, amountSompi, fiatValue, timestampMillis, notes, currency = currency)
        }
    }

    fun deleteTransaction(id: String) {
        viewModelScope.launch { repository.deleteTransaction(id) }
    }

    /** Long-press "Move to Portfolio" (iOS b438f2d) - see [PortfolioRepository.moveTransaction]. */
    fun moveTransaction(id: String, toPortfolioId: String) {
        viewModelScope.launch { repository.moveTransaction(id, toPortfolioId) }
    }

    /**
     * No network/DB work involved (transactions are already in memory), so no loading-state UI is
     * needed. [onUnavailable] carries the reason nothing can be shared, so the caller always has
     * something to say: an empty ledger would otherwise export a header-only CSV, and a write or
     * FileProvider failure used to be swallowed into a silent log line, leaving the Export tap
     * looking like a dead button.
     */
    fun exportCsv(onReady: (Uri) -> Unit, onUnavailable: (String) -> Unit = {}) {
        val rows = transactions.value
        if (rows.isEmpty()) {
            onUnavailable(tr(R.string.kp_nothing_to_export_add_transaction))
            return
        }
        // Named after the portfolio as named in the app (iOS 87b2a0b), and every row carries
        // that name in its Portfolio column (iOS wallet 59593af).
        val name = portfolios.value.firstOrNull { it.id == activePortfolioId.value }?.name
        viewModelScope.launch {
            // the file is written off the main thread; the callbacks run back on it
            val uri = try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repository.exportCsv(
                        rows, PortfolioRepository.exportBaseName(name), portfolioName = name.orEmpty(),
                        appCurrencyCode = currencyNow,
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("PortfolioViewModel", "CSV export failed", e)
                onUnavailable(tr(R.string.kp_export_failed_csv))
                return@launch
            }
            onReady(uri)
        }
    }

    /** Imports a CSV; the result says how many rows and into which portfolios they went (a
     *  `Portfolio` column names them, iOS wallet 59593af). */
    fun importCsv(uri: Uri, onResult: (Result<PortfolioRepository.CsvImportResult>) -> Unit) {
        viewModelScope.launch {
            try {
                onResult(Result.success(repository.importCsv(uri)))
            } catch (e: Exception) {
                Log.w("PortfolioViewModel", "CSV import failed", e)
                onResult(Result.failure(e))
            }
        }
    }

    /**
     * Suspend (not launched internally) so the caller can await the result while also observing
     * live [onProgress] updates during the fetch/pricing steps — call from a
     * `rememberCoroutineScope()`-launched coroutine in the UI, same as any other suspend
     * ViewModel call. See [com.kachat.app.repository.PortfolioRepository.importAddress] for what
     * "Add Kaspa Address" actually does.
     */
    suspend fun importAddress(address: String, onProgress: (String) -> Unit): Result<AddressImportResult> {
        return try {
            // off the main thread: a long history is thousands of rows (audit 2026-12-04 L18)
            Result.success(
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    repository.importAddress(address, currencyNow, onProgress)
                }
            )
        } catch (e: Exception) {
            Log.w("PortfolioViewModel", "Address import failed", e)
            Result.failure(e)
        }
    }

    companion object {
        /** The flipped pair's live price, else the newest point of its series: the chart could be drawn while the price
         *  read kept failing (CoinGecko's rate limit), and the big number sat on "—" above it (iOS bf7867f7
         *  `chartCurrentPrice`, owner 2026-12-07). */
        fun alternatePriceOrNewestPoint(live: Double?, history: List<Pair<Long, Double>>): Double? =
            live ?: history.lastOrNull()?.second

        /** KAS to sompi for a manual entry or CSV row, or null for NaN, infinity, a negative or
         *  an out-of-range amount - which used to overflow or throw (iOS 1f129d6). Capped at
         *  [com.kachat.app.util.KaspaUnit.MAX_TYPED_SOMPI] (a little above the supply), so no
         *  number of rows can overflow a sum (iOS 5848fb0). */
        fun kasToSompiOrNull(kas: Double): Long? {
            if (!kas.isFinite() || kas < 0) return null
            val sompi = kotlin.math.round(kas * 100_000_000)
            if (!sompi.isFinite() || sompi > com.kachat.app.util.KaspaUnit.MAX_TYPED_SOMPI.toDouble()) return null
            return sompi.toLong()
        }

        /** `a + b` pinned at Long's ends instead of wrapping: rows saved before the cap can be
         *  huge (iOS 5848fb0 `saturatingAdd`). */
        private fun saturatingAdd(a: Long, b: Long): Long {
            val sum = a + b
            // Overflow iff both operands share a sign the result doesn't.
            if (((a xor sum) and (b xor sum)) < 0) return if (b > 0) Long.MAX_VALUE else Long.MIN_VALUE
            return sum
        }

        /** `a - b`, pinned the same way. */
        private fun saturatingSubtract(a: Long, b: Long): Long {
            val difference = a - b
            if (((a xor b) and (a xor difference)) < 0) return if (b < 0) Long.MAX_VALUE else Long.MIN_VALUE
            return difference
        }

        /** First deferred-retry wait for a plain (non-throttled) failure — offline, DNS, 5xx with no Retry-After. */
        private const val INITIAL_RETRY_BACKOFF_MILLIS = 15_000L

        /** How old a spot price has to be before returning to the app refetches it. */
        private const val SPOT_PRICE_STALE_MILLIS = 5 * 60 * 1000L

        /** How old the Wallet card's line has to be before it's fetched again (iOS a512e744). */
        private const val CHART_STALE_MILLIS = 15 * 60 * 1000L

        internal fun isChartStale(lastRefreshAt: Long, now: Long): Boolean = now - lastRefreshAt > CHART_STALE_MILLIS

        /** Whether the price on screen stays while a refresh in [currencyCode] with none saved for it
         *  runs: only when it is already in that currency ([shownCurrency]); after a switch it's
         *  cleared, never multiplied under the new symbol (audit 2026-12-07 L17). */
        internal fun keepsShownPrice(shownCurrency: String?, currencyCode: String): Boolean = shownCurrency == currencyCode

        /**
         * The Wallet card's percentage: the live 24 h figure where that's the range, since the line
         * can be a quarter of an hour behind it, else the line's own move (iOS 345a03c3, audit
         * 2026-12-03 M20).
         */
        internal fun priceCardChange(rangeDays: Int, change24h: Double?, history: List<Pair<Long, Double>>): Double? =
            (if (rangeDays == 1) change24h else null) ?: computeRangeChange(history)?.second ?: change24h

        /** What [portfolioIds]' holdings are worth together at [price]; null with no portfolio or no
         *  price. Rows of a portfolio that's gone don't count. */
        internal fun totalPortfolioValue(
            portfolioIds: List<String>,
            transactions: List<PortfolioTransactionEntity>,
            price: Double?,
            fees: List<PortfolioFeeRecord> = emptyList(),
        ): Double? {
            if (portfolioIds.isEmpty() || price == null) return null
            // the same Kaspa in two portfolios counted once (iOS f5def5c8 `combinedCurrentValue`)
            val rows = combinedRows(transactions, portfolioIds)
            return computeSummary(rows, price, fees = PortfolioCurrencies.countedFees(fees, rows)).currentValue
        }
        /** 1.5s behind the launch burst, then a growing backoff - four tries before the card is
         *  left to the next refresh. Mirrors iOS. */
        private val SEVEN_DAY_RETRY_DELAYS_MILLIS = listOf(1_500L, 6_000L, 15_000L, 40_000L)

        /** Backoff ceiling — a persistent outage retries every 5 minutes, cheap enough to leave running for the ViewModel's lifetime. */
        private const val MAX_RETRY_BACKOFF_MILLIS = 5 * 60_000L

        private fun thisYear(): Int = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)

        /**
         * FIFO realized profit and loss by calendar year, newest first: each year with a sell, and [thisYear]. Every buy,
         * from any year, is a lot; each sell takes from the oldest lots first and counts in its own year, so a sale is
         * matched against whatever was still held then. Same timestamp: the buy goes first. A sell larger than the lots left
         * counts the rest at zero cost ([RealizedPL.uncoveredKas]). Transfers within the portfolio are skipped; one to
         * or from another address of the seed phrase takes its cost along ([PortfolioCostLots]). A buy with no price yet,
         * or in another currency than [currencyCode], touches its own year and every later one. Mirrors iOS
         * `computeRealizedPL` (e0b9b90f).
         */
        internal fun computeRealizedPLByYear(
            transactions: List<PortfolioTransactionEntity>,
            thisYear: Int,
            currencyCode: String,
            timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
        ): List<RealizedPL> {
            val calendar = java.util.Calendar.getInstance(timeZone)
            val years = hashMapOf(thisYear to RealizedPL(thisYear))
            val uncoveredSompi = HashMap<Int, Long>()
            val pendingBuyYears = ArrayList<Int>()
            var firstMixedYear: Int? = null
            val lots = PortfolioCostLots()
            for (tx in transactions.sortedWith(PortfolioCostLots.countingOrder)) {
                calendar.timeInMillis = tx.timestampMillis
                val year = calendar.get(java.util.Calendar.YEAR)
                val pending = com.kachat.app.repository.isPricePending(tx.notes)
                if (firstMixedYear == null && PortfolioCurrencies.hasFiatCurrencyMismatch(listOf(tx), currencyCode)) firstMixedYear = year
                when (tx.type) {
                    PortfolioType.BUY, PortfolioType.TRANSFER_IN -> {
                        if (tx.amountSompi <= 0) continue
                        val new = if (tx.type == PortfolioType.BUY) lots.add(tx.amountSompi, tx.fiatValue)
                        else lots.moveIn(tx.amountSompi, worth = tx.fiatValue)
                        if (new > 0 && pending) pendingBuyYears += year
                    }
                    PortfolioType.SELL -> {
                        val (cost, uncovered) = lots.take(tx.amountSompi)
                        val was = years[year] ?: RealizedPL(year)
                        years[year] = was.copy(
                            proceeds = was.proceeds + tx.fiatValue,
                            costBasis = was.costBasis + cost,
                            sellCount = was.sellCount + 1,
                            pendingPriceCount = was.pendingPriceCount + if (pending) 1 else 0,
                        )
                        uncoveredSompi[year] = saturatingAdd(uncoveredSompi[year] ?: 0L, uncovered)
                    }
                    PortfolioType.TRANSFER_OUT -> lots.moveOut(tx.amountSompi)
                    // "transfer": your own KAS changing address - not a sale, and its cost stays with it.
                }
            }
            return years.values.map { pl ->
                pl.copy(
                    uncoveredKas = (uncoveredSompi[pl.year] ?: 0L) / 100_000_000.0,
                    pendingPriceCount = pl.pendingPriceCount + pendingBuyYears.count { it <= pl.year },
                    fiatCurrencyMismatch = firstMixedYear?.let { it <= pl.year } ?: false,
                )
            }.sortedByDescending { it.year }
        }

        /** [currencyCode] is what [currentPriceUsd] is in; given, the summary says when a buy or
         *  sell is recorded in another ([PortfolioSummary.fiatCurrencyMismatch]), whose sums then
         *  mean nothing (iOS e0ecf6ec). */
        internal fun computeSummary(
            transactions: List<PortfolioTransactionEntity>,
            currentPriceUsd: Double,
            currencyCode: String? = null,
            /** What the rows' addresses paid the network ([PortfolioCurrencies.countedFees]): out of what's held. */
            fees: List<PortfolioFeeRecord> = emptyList(),
        ): PortfolioSummary {
            var holdingsSompi = 0L
            // every buy's cost, and the part of it that moved to other addresses of the seed phrase
            var totalCost = 0.0
            var costAway = 0.0
            val lots = PortfolioCostLots()
            var totalProceeds = 0.0
            var totalBoughtSompi = 0L
            var pendingPriceCount = 0
            val ordered = if (PortfolioCostLots.needsOrder(transactions)) transactions.sortedWith(PortfolioCostLots.countingOrder) else transactions
            for (tx in ordered) {
                // A row whose price is still loading holds 0 for its money: it's in the holdings,
                // but not in what was paid or the average, and the figures built on them read "—"
                // until it lands ([PortfolioSummary.pendingPriceCount]). Counted at 0, an import
                // under CoinGecko's rate limit showed its whole value as profit (iOS f5def5c8).
                val pending = com.kachat.app.repository.isPricePending(tx.notes)
                holdingsSompi = saturatingAdd(holdingsSompi, tx.signedSompi)
                when (tx.type) {
                    PortfolioType.BUY, PortfolioType.TRANSFER_IN -> {
                        // Kaspa coming back from another address of the seed phrase brings its cost back; any
                        // other from one counts at what it was worth that day (iOS 7eafb246).
                        val new = if (tx.type == PortfolioType.BUY) lots.add(tx.amountSompi, tx.fiatValue)
                        else lots.moveIn(tx.amountSompi, worth = tx.fiatValue)
                        if (new <= 0) continue
                        if (pending) {
                            pendingPriceCount++
                            continue
                        }
                        totalCost += tx.fiatValue * (new.toDouble() / tx.amountSompi.toDouble())
                        totalBoughtSompi = saturatingAdd(totalBoughtSompi, new)
                    }
                    PortfolioType.SELL -> {
                        lots.take(tx.amountSompi)
                        if (pending) pendingPriceCount++ else totalProceeds += tx.fiatValue
                    }
                    PortfolioType.TRANSFER_OUT -> costAway += lots.moveOut(tx.amountSompi)
                    // "transfer": your own KAS changing address - counted nowhere (iOS 7423330).
                }
            }
            // the network took these: what's held is what the addresses hold (iOS 7eafb246, owner 2027-01-01)
            for (fee in fees) holdingsSompi = saturatingSubtract(holdingsSompi, fee.amountSompi)
            val holdingsKas = holdingsSompi / 100_000_000.0
            val currentValue = holdingsKas * currentPriceUsd
            val totalInvested = totalCost - (costAway - lots.returnedCost)
            val totalPL = (currentValue + totalProceeds) - totalInvested
            val totalPLPercent = if (totalInvested > 0) (totalPL / totalInvested) * 100.0 else 0.0
            val totalBoughtKas = totalBoughtSompi / 100_000_000.0
            val averageBuyPriceUsd = if (totalBoughtKas > 0) totalCost / totalBoughtKas else null
            return PortfolioSummary(
                holdingsKas = holdingsKas,
                totalInvested = totalInvested,
                totalProceeds = totalProceeds,
                currentValue = currentValue,
                totalPL = totalPL,
                totalPLPercent = totalPLPercent,
                averageBuyPriceUsd = averageBuyPriceUsd,
                fiatCurrencyMismatch = currencyCode?.let {
                    com.kachat.app.services.PortfolioCurrencies.hasFiatCurrencyMismatch(transactions, it)
                } ?: false,
                pendingPriceCount = pendingPriceCount,
            )
        }

        /**
         * The rows the Wallet's Portfolio figure counts for [portfolioIds] together (iOS f5def5c8
         * `combinedCurrentValue`): a row from the same address and transaction, of the same type,
         * counts once however many portfolios hold it - one address imported into two portfolios
         * is the same Kaspa, which the plain sum of each portfolio's value counted twice. Rows typed
         * by hand always count.
         */
        internal fun combinedRows(
            transactions: List<PortfolioTransactionEntity>,
            portfolioIds: Collection<String>,
        ): List<PortfolioTransactionEntity> {
            val ids = portfolioIds.toSet()
            val seen = HashSet<String>()
            return transactions.filter { tx ->
                if (tx.portfolioId !in ids) return@filter false
                val txId = tx.sourceTxId ?: return@filter true
                seen.add("${tx.type}|${(tx.sourceAddress ?: "").lowercase()}|$txId")
            }
        }

        /**
         * Replays the transaction ledger against each price-history point to get holdings *as of
         * that moment* (not current holdings) — a buy/sell made partway through the window changes
         * the value curve's shape from that point on, not retroactively.
         */
        internal fun computeValueHistory(
            transactions: List<PortfolioTransactionEntity>,
            priceHistory: List<Pair<Long, Double>>,
            fees: List<PortfolioFeeRecord> = emptyList(),
        ): List<Pair<Long, Double>> {
            if (priceHistory.isEmpty()) return emptyList()
            val sortedTx = (transactions.map { it.timestampMillis to it.signedSompi } + fees.map { it.timestampMillis to -it.amountSompi })
                .sortedBy { it.first }
            // Price points in time order (the usual case): one running pass over the ledger
            // instead of replaying it from the start for every point - points x transactions on
            // every recomposition (iOS b45cda1).
            val ascending = priceHistory.zipWithNext().all { (a, b) -> a.first <= b.first }
            if (!ascending) {
                return priceHistory.map { (timestamp, price) ->
                    var holdingsSompi = 0L
                    for (tx in sortedTx) {
                        if (tx.first > timestamp) break
                        holdingsSompi = saturatingAdd(holdingsSompi, tx.second)
                    }
                    timestamp to (holdingsSompi / 100_000_000.0 * price)
                }
            }
            var holdingsSompi = 0L
            var next = 0
            return priceHistory.map { (timestamp, price) ->
                while (next < sortedTx.size && sortedTx[next].first <= timestamp) {
                    holdingsSompi = saturatingAdd(holdingsSompi, sortedTx[next].second)
                    next++
                }
                val holdingsKas = holdingsSompi / 100_000_000.0
                timestamp to (holdingsKas * price)
            }
        }

        /**
         * First-to-last change across a series, which for a range-scoped history IS that range's
         * move. Used by both full-chart headers so the figure beside the big number always
         * answers the range button the user just pressed, rather than always answering "24h".
         * From nothing there is no percentage: "0.00%" with an up arrow said nothing had changed
         * (iOS 345a03c3, audit 2026-12-03 L19).
         */
        internal fun computeRangeChange(series: List<Pair<Long, Double>>): Pair<Double, Double>? {
            if (series.size < 2) return null
            val first = series.first().second
            if (first <= 0.0) return null
            val amount = series.last().second - first
            return amount to (amount / first) * 100.0
        }

        /**
         * The last 24 hours (iOS e15d1503): what it's worth now ([currentValue], at the live price;
         * else the history's last sample) against the sample closest to (but not after) 24 hours
         * before [now]. The one figure for the portfolio cards and the Value chart at 24 hours, so
         * they agree. `null` when no sample exists that far back yet (e.g. a portfolio created
         * today) or it was worth nothing then, so callers can show a neutral/no-data state instead
         * of a wrong number.
         */
        internal fun computeTodayChange(
            valueHistory: List<Pair<Long, Double>>,
            currentValue: Double? = null,
            now: Long = System.currentTimeMillis(),
        ): Pair<Double, Double>? {
            val latest = currentValue ?: valueHistory.lastOrNull()?.second ?: return null
            val dayAgoMillis = now - 86_400_000L
            val basePoint = valueHistory.lastOrNull { it.first <= dayAgoMillis } ?: return null
            if (basePoint.second <= 0.0) return null
            // a series that stops well before 24 hours ago (an old saved copy) has no 24h base (iOS 1e8a5e22, audit
            // 2026-12-06 M1)
            if (dayAgoMillis - basePoint.first > 2 * 3_600_000L) return null
            val amount = latest - basePoint.second
            return amount to (amount / basePoint.second) * 100.0
        }
    }
}

/**
 * The flipped price chart's series and prices (Bitcoin, gold, silver...), for the whole process: a new
 * [PortfolioViewModel] (Wallet's tab coming back) draws what was read before at once (owner 2026-12-08: the chart took a
 * while to load). An entry older than [FRESH_MS] is still drawn, and read again behind it.
 */
internal object AlternateChartCache {
    const val FRESH_MS = 10 * 60 * 1000L
    private val readAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    val history: MutableMap<String, List<Pair<Long, Double>>> = object : java.util.concurrent.ConcurrentHashMap<String, List<Pair<Long, Double>>>() {
        override fun put(key: String, value: List<Pair<Long, Double>>): List<Pair<Long, Double>>? {
            readAt[key] = System.currentTimeMillis()
            return super.put(key, value)
        }
    }
    val price: MutableMap<String, Double> = java.util.concurrent.ConcurrentHashMap()

    /** Whether [key]'s series was read within [FRESH_MS]. */
    fun isFresh(key: String, now: Long = System.currentTimeMillis()): Boolean =
        readAt[key]?.let { now - it in 0 until FRESH_MS } ?: false
}
