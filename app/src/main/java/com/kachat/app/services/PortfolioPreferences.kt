package com.kachat.app.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Portfolio's own two settings (iOS `AppSettings.chartPair` and `portfolioValuesHidden`), kept in
 * their own prefs file rather than KaChat's DataStore: KaPay kept them in its AppSettingsRepository,
 * and KaChat's still deletes every `portfolio_` DataStore key once from when Portfolio left
 * (2026-10-24), so they live apart from it now that Portfolio is back (iOS 148a5331).
 */
@Singleton
class PortfolioPreferences @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _chartPair = MutableStateFlow(readChartPair())
    /** What the charts were last compared against, bitcoin to start with (iOS 7e0a520b: there is
     *  no "none" any more; an old build's empty pick reads as bitcoin). */
    val chartPair: StateFlow<ChartPair> = _chartPair.asStateFlow()

    private val _portfolioValuesHidden = MutableStateFlow(prefs.getBoolean(KEY_VALUES_HIDDEN, false))
    /** Portfolio's eye button: every amount on that screen reads as dots. */
    val portfolioValuesHidden: StateFlow<Boolean> = _portfolioValuesHidden.asStateFlow()

    private val _walletValuesHidden = MutableStateFlow(prefs.getBoolean(KEY_WALLET_VALUES_HIDDEN, false))
    /** Wallet's eye (iOS 217f59ed `WalletPrivacy`, owner 2026-12-09): the top bar's balance, Assets' worth and
     *  Portfolio's value read as dots on Wallet, never Kaspa's price. Apart from Portfolio's own eye. */
    val walletValuesHidden: StateFlow<Boolean> = _walletValuesHidden.asStateFlow()

    private fun readChartPair(): ChartPair = ChartPair.fromId(prefs.getString(KEY_CHART_PAIR, null)) ?: ChartPair.BITCOIN

    fun setChartPair(value: ChartPair) {
        prefs.edit().putString(KEY_CHART_PAIR, value.id).apply()
        _chartPair.value = value
    }

    fun setPortfolioValuesHidden(value: Boolean) {
        prefs.edit().putBoolean(KEY_VALUES_HIDDEN, value).apply()
        _portfolioValuesHidden.value = value
    }

    fun setWalletValuesHidden(value: Boolean) {
        prefs.edit().putBoolean(KEY_WALLET_VALUES_HIDDEN, value).apply()
        _walletValuesHidden.value = value
    }

    private companion object {
        const val PREFS_NAME = "kachat_portfolio_settings"
        const val KEY_CHART_PAIR = "portfolio_chart_pair"
        const val KEY_VALUES_HIDDEN = "portfolio_values_hidden"
        const val KEY_WALLET_VALUES_HIDDEN = "kachat_wallet_values_hidden"
    }
}
