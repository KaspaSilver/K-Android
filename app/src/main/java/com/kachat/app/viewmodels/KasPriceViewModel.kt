package com.kachat.app.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.repository.KasPriceRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * 1 KAS in the app's currency for the Send screens' fiat mirror (iOS `KasPriceModel`, d54ea87),
 * which used to borrow Portfolio's view model for it. The last price paints at once; a stale one
 * is fetched again, and a failed fetch retries after CoinGecko's own throttle window.
 */
@HiltViewModel
class KasPriceViewModel @Inject constructor(
    private val repository: KasPriceRepository,
    settings: AppSettingsRepository,
) : ViewModel() {
    val currency: StateFlow<String> = settings.currency
        .stateIn(viewModelScope, SharingStarted.Eagerly, "usd")

    private val _currentPrice = MutableStateFlow<Double?>(null)
    /** Priced in [currency], whatever the currency - the name the Send screens read. */
    val currentPriceUsd: StateFlow<Double?> = _currentPrice.asStateFlow()

    private var retryJob: Job? = null
    private var retryBackoffMillis = INITIAL_RETRY_BACKOFF_MILLIS

    /** The currency last loaded; null until the setting is read. Above the init block, which sets it. */
    private var loadedCurrency: String? = null

    /** The currency a fetch is out for: one fetch at a time, as amount entries ask on appear too and CoinGecko's keyless
     *  tier refuses a burst (iOS 4ae506da `refreshing`). Null when none is. */
    private var refreshingCurrency: String? = null

    /** When the price shown was fetched; 0 before one. Above the init block, which reads it. */
    private var lastAppliedAt = 0L

    init {
        viewModelScope.launch {
            settings.currency.distinctUntilChanged().collect {
                if (loadedCurrency != null && loadedCurrency != it) {
                    // a fetch or retry still out is for the old currency (its answer is dropped): the new one is asked
                    // for at once (iOS 4ae506da)
                    retryJob?.cancel()
                    retryJob = null
                    refreshingCurrency = null
                }
                loadedCurrency = it
                refresh(it)
            }
        }
        // a price another screen's fetch saved shows here too
        viewModelScope.launch {
            repository.savedRevision.collect {
                val code = loadedCurrency ?: return@collect
                val saved = repository.readPersisted(code) ?: return@collect
                if (KasPriceRefresh.isNewer(saved.fetchedAtMillis, lastAppliedAt)) {
                    lastAppliedAt = saved.fetchedAtMillis
                    _currentPrice.value = saved.price
                    com.kachat.app.util.KasPriceAge.note(code, saved.fetchedAtMillis)
                }
            }
        }
    }

    /** The Wallet tab on screen, or its price card's price changed (iOS `KasPriceModel.refreshIfStale`):
     *  the price saved last (the card's fetch saves it too), fetched again when it's over five
     *  minutes old. */
    fun refreshIfStale() {
        val code = loadedCurrency ?: return
        val saved = repository.readPersisted(code)
        if (saved != null && System.currentTimeMillis() - saved.fetchedAtMillis < WALLET_STALE_MILLIS) {
            _currentPrice.value = saved.price
            lastAppliedAt = saved.fetchedAtMillis
            com.kachat.app.util.KasPriceAge.note(code, saved.fetchedAtMillis)
        } else {
            refresh(code)
        }
    }

    private fun refresh(currencyCode: String, fromRetry: Boolean = false) {
        val persisted = repository.readPersisted(currencyCode)
        _currentPrice.value = persisted?.price
        lastAppliedAt = persisted?.fetchedAtMillis ?: 0L
        // its age shows: an old saved price is marked stale, never shown as current (iOS 1c54aa68, audit 2026-12-10-5 M8)
        com.kachat.app.util.KasPriceAge.note(currencyCode, persisted?.fetchedAtMillis)
        if (persisted != null && System.currentTimeMillis() - persisted.fetchedAtMillis < KasPriceRepository.FRESH_MILLIS) return
        // one fetch at a time; a retry asleep doesn't hold it up (iOS 47463893, audit 2026-12-16 N9)
        if (!KasPriceRefresh.mayStart(refreshingCurrency != null, retryPending = !fromRetry && retryJob?.isActive == true)) return
        refreshingCurrency = currencyCode
        viewModelScope.launch {
            val price = try {
                repository.fetch(currencyCode)
            } finally {
                if (refreshingCurrency == currencyCode) refreshingCurrency = null
            }
            // an answer for a currency no longer shown is dropped
            if (loadedCurrency != currencyCode) return@launch
            if (price != null) {
                _currentPrice.value = price
                lastAppliedAt = System.currentTimeMillis()
                com.kachat.app.util.KasPriceAge.note(currencyCode, lastAppliedAt)
                retryBackoffMillis = INITIAL_RETRY_BACKOFF_MILLIS
                retryJob?.cancel()
                retryJob = null
            } else {
                scheduleRetry(currencyCode)
            }
        }
    }

    private fun scheduleRetry(currencyCode: String) {
        val waitMillis = repository.throttledUntilMillis?.let { maxOf(it - System.currentTimeMillis(), 0L) + 1_000L }
            ?: retryBackoffMillis.also { retryBackoffMillis = minOf(it * 2, MAX_RETRY_BACKOFF_MILLIS) }
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            delay(waitMillis)
            if (loadedCurrency == currencyCode) refresh(currencyCode, fromRetry = true)
        }
    }

    private companion object {
        const val WALLET_STALE_MILLIS = 5 * 60 * 1000L
        const val INITIAL_RETRY_BACKOFF_MILLIS = 5_000L
        const val MAX_RETRY_BACKOFF_MILLIS = 120_000L
    }
}

/** [KasPriceViewModel]'s fetch rules (iOS 4ae506da `KasPriceModel.refresh`), pure for tests. */
internal object KasPriceRefresh {
    /** A fetch starts only when none is out. A retry asleep doesn't hold it up: opening an amount screen asks at once
     *  (iOS 47463893, audit 2026-12-16 N9; a retry waiting out a throttle held it before, iOS 4ae506da). */
    @Suppress("UNUSED_PARAMETER")
    fun mayStart(fetching: Boolean, retryPending: Boolean): Boolean = !fetching

    /** Whether a price saved at [savedAt] is newer than the one shown, fetched at [shownAt]. */
    fun isNewer(savedAt: Long, shownAt: Long): Boolean = savedAt > shownAt
}
