package com.kachat.app.ui.screens.portfolio

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.kachat.app.util.AppText
import com.kachat.app.viewmodels.PortfolioViewModel
import com.kachat.app.viewmodels.WalletViewModel

/**
 * The full-screen charts: the KAS price, which Wallet's price card pushes, and the portfolio value,
 * which Portfolio does (iOS a512e744).
 * Each is registered in the NavHost and gets the Wallet tab's [PortfolioViewModel], the one its price
 * card and Portfolio read, so the price history, range and summary are already loaded.
 */
object PortfolioRoutes {
    const val PRICE_CHART = "portfolio_price_chart"
    const val VALUE_CHART = "portfolio_value_chart"

    /** Every year's realized profit or loss, from the Realized P&L card (iOS e0b9b90f). */
    const val REALIZED_PL = "portfolio_realized_pl"
}

/**
 * Portfolio (iOS `PortfolioView`, back from KaPay in 148a5331), pushed from the Wallet tab since iOS
 * a512e744 (owner 2026-12-02; a Kaspa Hub section before), with [onBack] its back button. Kept on the
 * phone, with CSV export and import through files, as on iOS (no Nextcloud since 5.6, iOS fda98c49).
 *
 * [walletViewModel] is MainShell's one WalletViewModel, for the header.
 */
@Composable
fun PortfolioTab(
    navController: NavController,
    walletViewModel: WalletViewModel,
    viewModel: PortfolioViewModel = hiltViewModel(),
    onBack: (() -> Unit)? = null,
) {
    AppText.init(LocalContext.current)
    PortfolioScreen(navController = navController, walletViewModel = walletViewModel, viewModel = viewModel, onBack = onBack)
}
