package com.kachat.app.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * How old the KAS price shown is (iOS 1c54aa68 `KasPriceModel.priceFetchedAt` / `priceIsStale`, audit 2026-12-10-5 M8):
 * a price over 15 minutes old is stale, so screens say "as of" its time and no amount is typed in your currency on it.
 * Fed by whatever shows the app currency's price (the Send screens' and Portfolio's view models); it turns stale by
 * itself once the price ages past that (one timer, no polling).
 */
object KasPriceAge {
    const val STALE_AFTER_MS: Long = 15 * 60 * 1000L

    private val _fetchedAt = MutableStateFlow<Long?>(null)
    /** When the price shown was fetched; null when there's none. */
    val fetchedAt: StateFlow<Long?> = _fetchedAt.asStateFlow()

    private val _isStale = MutableStateFlow(false)
    /** The price shown is over [STALE_AFTER_MS] old. */
    val isStale: StateFlow<Boolean> = _isStale.asStateFlow()

    private var currency: String? = null
    private var timer: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Whether a price fetched at [fetchedAt] is stale at [now]; a clock set back never makes an old price look fresh. */
    fun isStale(fetchedAt: Long?, now: Long): Boolean = fetchedAt != null && now - minOf(fetchedAt, now) >= STALE_AFTER_MS

    /**
     * A price in [currencyCode] fetched at [fetchedAtMillis] is shown (null: none). The newest one for a currency wins,
     * so a screen painting the saved price never makes a fresher one look old.
     */
    @Synchronized
    fun note(currencyCode: String, fetchedAtMillis: Long?, now: Long = System.currentTimeMillis()) {
        val at = fetchedAtMillis?.coerceAtMost(now)
        val next = if (currencyCode == currency && at != null) maxOf(at, _fetchedAt.value ?: at) else at
        currency = currencyCode
        _fetchedAt.value = next
        timer?.cancel()
        timer = null
        val stale = isStale(next, now)
        _isStale.value = stale
        if (next == null || stale) return
        val wait = (STALE_AFTER_MS - (now - next)).coerceAtLeast(1_000L)
        timer = scope.launch {
            delay(wait)
            synchronized(this@KasPriceAge) {
                if (_fetchedAt.value == next) _isStale.value = true
            }
        }
    }

    /** "as of 2:14 PM" (today) or "as of Dec 9, 2:14 PM" for a price fetched at [fetchedAt] (iOS `PriceAge.asOf`). */
    fun asOf(fetchedAt: Long?, template: String, locale: java.util.Locale, now: Long = System.currentTimeMillis()): String? {
        fetchedAt ?: return null
        val sameDay = java.util.Calendar.getInstance().run {
            timeInMillis = now
            val day = get(java.util.Calendar.DAY_OF_YEAR) to get(java.util.Calendar.YEAR)
            timeInMillis = fetchedAt
            day == (get(java.util.Calendar.DAY_OF_YEAR) to get(java.util.Calendar.YEAR))
        }
        val format = if (sameDay) {
            java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT, locale)
        } else {
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT, locale)
        }
        return String.format(locale, template, format.format(java.util.Date(fetchedAt)))
    }
}
