package com.kachat.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.kachat.app.R
import com.kachat.app.services.tokens.TokenAmount
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.screens.tokens.TokenIcon
import com.kachat.app.ui.screens.tokens.TokenManageScreen
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.formatFiatAmount
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.KasPriceViewModel
import com.kachat.app.viewmodels.TokenViewModel
import com.kachat.app.viewmodels.WalletViewModel

/** The pages pushed on the Wallet tab since iOS a512e744 (owner 2026-12-02), the dock still showing. */
object WalletRoutes {
    /** Kaspa and kUSDT, a row each ([WalletAssetsScreen]). */
    const val ASSETS = "wallet_assets"
    const val PORTFOLIO = "wallet_portfolio"
    const val COLD_STORAGE = "wallet_cold_storage"
    /** Every Kaspa Gift given ([com.kachat.app.ui.screens.covenants.KaspaGiftsScreen], iOS bbb15042), on Wallet for a
     *  gift-opened notice; Kaspa Hub > Covenants pushes its own ([com.kachat.app.ui.screens.covenants.CovenantsRoutes]). */
    const val GIFTS = "wallet_gifts"
    /** Kaspa Gifts' first screen opens these (iOS b4ca4a7b `KaspaGiftsHomeView`): the gifts given
     *  ([com.kachat.app.ui.screens.covenants.KaspaGiftsScreen]), Gift Requests, and one of its lists ([giftRequestsPage]). */
    const val GIFTS_GIVEN = "wallet_gifts_given"
    const val GIFT_REQUESTS = "wallet_gift_requests"
    const val GIFT_REQUESTS_PAGE = "wallet_gift_requests/{page}"
    fun giftRequestsPage(page: String) = "wallet_gift_requests/$page"
    /** The pages a gift-opened route ([gifts]) and a gift-request route ([requests]) open, bottom first: both taken at
     *  once, Gift Requests on top of Kaspa Gifts, so neither closes the other's screen (audit 2026-12-07 L31). */
    fun giftRoutesToOpen(gifts: Boolean, requests: Boolean): List<String> =
        listOfNotNull(GIFTS.takeIf { gifts }, GIFT_REQUESTS.takeIf { requests })
    /** Covenants, pushed from its square (iOS 63daa3ed `showCovenants`, owner 2026-12-10; a Kaspa Hub section from
     *  52d9b709): [com.kachat.app.ui.AppTab.insideRoute]'s page for it. Its own pages are [com.kachat.app.ui.screens.covenants.CovenantsRoutes]. */
    const val COVENANTS = "wallet_covenants"
}

/**
 * What Wallet's Assets row says everything is worth (iOS a512e744 `WalletAssetsRow.worth`): one figure
 * in US dollars; in another currency the dollars stay beside Kaspa's value, never added to it. Null
 * on testnet or with no price; a dash while a balance is unknown. [holdings] are the tokens with their
 * units, null while unknown. Pure.
 */
internal fun walletAssetsWorth(
    kaspaSompi: Long?,
    price: Double?,
    currencyCode: String,
    isTestnet: Boolean,
    holdings: List<Pair<WalletToken, Long?>>,
    fiat: (Double) -> String,
    dollarsText: (Long, WalletToken) -> String?,
): String? {
    if (isTestnet || price == null || price <= 0.0) return null
    if (kaspaSompi == null) return "--"
    val kaspa = kaspaSompi / 100_000_000.0 * price
    var dollars = 0.0
    val dollarTexts = mutableListOf<String>()
    for ((token, units) in holdings) {
        if (!token.isDollarStable) continue
        if (units == null) return "--"
        if (units <= 0L) continue
        dollars += units.toDouble() / TokenAmount.pow10(token.decimals)
        dollarsText(units, token)?.let { dollarTexts += it }
    }
    if (currencyCode == "usd") return fiat(kaspa + dollars)
    return (listOf(fiat(kaspa)) + dollarTexts).joinToString(" + ")
}

/** Kaspa's mark, 36 across. */
@Composable
private fun KaspaAssetIcon(modifier: Modifier = Modifier) {
    Icon(
        painterResource(R.drawable.ic_kaspa_logo),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.size(36.dp),
    )
}

/**
 * Wallet's one Assets row (iOS a512e744 `WalletAssetsRow`, owner 2026-12-02): the Kaspa and kUSDT logos
 * together, and what everything is worth. Its own composable, so kUSDT's updates redraw only it.
 */
@Composable
internal fun WalletAssetsRow(
    kaspaSompi: Long?,
    priceViewModel: KasPriceViewModel,
    tokenViewModel: TokenViewModel,
    /** Wallet's eye (iOS 217f59ed): the worth reads as dots. */
    valuesHidden: Boolean = false,
    onOpen: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val tokens = tokenViewModel.wallet.tokens
    val price by priceViewModel.currentPriceUsd.collectAsState()
    val currencyCode by priceViewModel.currency.collectAsState()
    val holdingsMap by tokenViewModel.holdingsFlow.collectAsState()
    LaunchedEffect(Unit) { tokenViewModel.refreshIfStale() }
    val worth = remember(kaspaSompi, price, currencyCode, holdingsMap, tokens) {
        walletAssetsWorth(
            kaspaSompi = kaspaSompi,
            price = price,
            currencyCode = currencyCode,
            isTestnet = KaspaNetwork.isTestnet,
            holdings = tokens.map { it to tokenViewModel.balance(it) },
            fiat = { formatFiatAmount(it, currencyCode) },
            dollarsText = { units, token -> TokenAmount.dollars(units, token) },
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .iosGlass(18.dp)
            .clickable {
                haptic(IosHaptic.IMPACT_LIGHT)
                onOpen()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // overlapping, Kaspa in front
        Row(horizontalArrangement = Arrangement.spacedBy((-12).dp)) {
            KaspaAssetIcon(Modifier.zIndex(1f))
            tokens.forEach { TokenIcon(it, size = 36.dp) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.a51wallet_assets),
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            // what a tap leads to (iOS 5cea3c5d, owner 2026-12-06)
            KachatFitText(
                stringResource(R.string.w5cea_tap_to_manage_addresses),
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                minScale = 0.8f,
            )
        }
        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.CenterEnd) {
            if (worth != null) {
                KachatFitText(
                    if (valuesHidden) com.kachat.app.ui.screens.portfolio.MASKED_AMOUNT else worth,
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    minScale = 0.6f,
                )
            }
        }
        CardChevron()
    }
}

/**
 * Assets (iOS a512e744 `WalletAssetsView`, owner 2026-12-02): what the account holds, a row each. Kaspa
 * with its total (chatting and spending) opens Manage Addresses; kUSDT opens Manage kUSDT. The rows
 * were on Wallet itself before.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletAssetsScreen(
    viewModel: WalletViewModel,
    navController: NavController,
    onBack: () -> Unit,
    priceViewModel: KasPriceViewModel = hiltViewModel(),
    tokenViewModel: TokenViewModel = hiltViewModel(),
) {
    val knownChattingSompi by viewModel.knownChattingSompi.collectAsState()
    val spendingTotalSompi by viewModel.spendingTotalSompi.collectAsState()
    /** A token's row, tapped: Manage kUSDT (`TokenManageView`), pushed. */
    var openToken by remember { mutableStateOf<WalletToken?>(null) }

    val pullRefreshState = rememberPullToRefreshState()
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            viewModel.refreshBalanceAndAwait()
            viewModel.refreshSpendingBalanceAndAwait()
            tokenViewModel.wallet.refresh()
            pullRefreshState.endRefresh()
        }
    }

    val dockInset = LocalDockInset.current
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // The page runs on under the dock; its scroll ends with room to clear it.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MainPageHeader(
                title = stringResource(R.string.a51wallet_assets),
                onBack = onBack,
                balanceLabel = { BalanceLabelRow(knownChattingSompi?.let { KaspaUnit.amount(it) } ?: "-- ${KaspaUnit.symbol}") },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .nestedScroll(pullRefreshState.nestedScrollConnection)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 8.dp + dockInset),
            ) {
                WalletBalanceList(
                    kaspaSompi = walletKaspaTotal(knownChattingSompi, spendingTotalSompi),
                    tokens = tokenViewModel.wallet.tokens,
                    priceViewModel = priceViewModel,
                    tokenViewModel = tokenViewModel,
                    onKaspa = { navController.navigate("manage_addresses") },
                    onToken = { openToken = it },
                )
            }
            PullToRefreshContainer(state = pullRefreshState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
    TokenManagePage(token = openToken, walletViewModel = viewModel, onBack = { openToken = null })
}

/** Manage kUSDT, pushed over Assets, or over Wallet from a notification. Kept while it slides away. */
@Composable
internal fun TokenManagePage(token: WalletToken?, walletViewModel: WalletViewModel, onBack: () -> Unit) {
    var shownToken by remember { mutableStateOf<WalletToken?>(null) }
    if (token != null) shownToken = token
    PushedQrPage(visible = token != null, white = false, onBack = onBack) {
        shownToken?.let { shown ->
            CompositionLocalProvider(LocalDockInset provides 0.dp) {
                TokenManageScreen(token = shown, onBack = onBack, walletViewModel = walletViewModel)
            }
        }
    }
}

/**
 * What the account holds, one row per asset (iOS 09c9e601, on Assets since a512e744): Kaspa with its
 * total, then each token, on one glass card, the rows split by a divider inset past the logo.
 */
@Composable
private fun WalletBalanceList(
    kaspaSompi: Long?,
    tokens: List<WalletToken>,
    priceViewModel: KasPriceViewModel,
    tokenViewModel: TokenViewModel,
    onKaspa: () -> Unit,
    onToken: (WalletToken) -> Unit,
) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().iosGlass(18.dp)) {
        WalletBalanceRow(
            icon = { KaspaAssetIcon() },
            name = stringResource(R.string.kaspa),
            amount = kaspaSompi?.let { KaspaUnit.groupedAmount(it) } ?: "--",
            // What it's worth in your currency (testnet coins aren't worth anything), two
            // decimals as Manage Addresses' cards show it (iOS 01f71184, release audit).
            value = kaspaSompi?.let { kaspaFiatText(it, priceViewModel) },
            onClick = onKaspa,
        )
        // the token rows read the kUSDT balances themselves (iOS `WalletTokenRows`)
        val holdingsMap by tokenViewModel.holdingsFlow.collectAsState()
        LaunchedEffect(Unit) { tokenViewModel.refreshIfStale() }
        tokens.forEach { token ->
            HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 66.dp))
            val units = remember(holdingsMap, token) { tokenViewModel.balance(token) }
            WalletBalanceRow(
                icon = { TokenIcon(token, size = 36.dp) },
                name = token.symbol,
                amount = units?.let { TokenAmount.amount(it, token) } ?: "--",
                value = units?.let { TokenAmount.dollars(it, token) },
                onClick = { onToken(token) },
            )
        }
    }
}

/** One row of Assets (iOS `WalletBalanceRow`): the asset's logo and name, its total and what it's
 *  worth, a chevron, and a tap to its screen. */
@Composable
private fun WalletBalanceRow(
    icon: @Composable () -> Unit,
    name: String,
    amount: String,
    value: String?,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        icon()
        Text(name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Column(
            modifier = Modifier.weight(1f).padding(start = 8.dp),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            KachatFitText(
                amount,
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                minScale = 0.6f,
            )
            if (value != null) {
                Text(value, color = colors.textSecondary, fontSize = 15.sp, maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum"))
            }
        }
        CardChevron()
    }
}
