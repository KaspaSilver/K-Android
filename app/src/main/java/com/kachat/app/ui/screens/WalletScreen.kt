package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.kachat.app.R
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionMenu
import com.kachat.app.ui.screens.covenants.CovenantCapsule
import com.kachat.app.ui.screens.covenants.KaspaGiftReceive
import com.kachat.app.ui.screens.portfolio.PortfolioRoutes
import com.kachat.app.ui.screens.portfolio.WalletPriceCard
import com.kachat.app.ui.screens.portfolio.walletPortfolioValueText
import com.kachat.app.ui.screens.tokens.BuyKaspaScreen
import com.kachat.app.ui.screens.tokens.BuyKaspaStatus
import com.kachat.app.ui.screens.tokens.DebitCardBuy
import com.kachat.app.ui.screens.tokens.SendAssetChooser
import com.kachat.app.ui.screens.tokens.SwapCover
import com.kachat.app.ui.screens.tokens.SwapScreen
import com.kachat.app.ui.screens.tokens.SwapStart
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUnit
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.viewmodels.ColdStorageViewModel
import com.kachat.app.viewmodels.KasPriceViewModel
import com.kachat.app.viewmodels.PortfolioViewModel
import com.kachat.app.viewmodels.TokenViewModel
import com.kachat.app.viewmodels.WaitingPeriodViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What Transact's Send, Receive and Request Payment open (iOS bfe9f022
 *  `WalletView.WalletAction`). RECEIVE_CHOICE: Receive's sheet, "What do you want to receive?" first: Chatting
 *  Address, Kaspa, kUSDT or Kaspa Gift (iOS 4ae506da `ReceiveSwitcherSheet`, owner 2026-12-12). */
private enum class WalletAction { SEND, RECEIVE_CHOICE, REQUEST }

/** This process, for [SwapStartSaver]: a saved Buy / Sell from another one comes back without
 *  what [SwapService] held for it. */
private val swapStartProcess: String = java.util.UUID.randomUUID().toString()

/** Buy / Sell, saved with the process it was opened in. */
internal fun savedSwapStart(start: SwapStart?, process: String): String = start?.let { "${it.name}@$process" } ?: ""

/** Buy / Sell to reopen from [saved] in [process]. FORM is the kUSDT sell [SwapService] was
 *  prepared with (a singleton's state, gone with a recreated process), so from another process
 *  it comes back closed; the others open from nothing. */
internal fun restoredSwapStart(saved: String, process: String): SwapStart? {
    val start = SwapStart.entries.firstOrNull { it.name == saved.substringBefore('@') } ?: return null
    return start.takeIf { it != SwapStart.FORM || saved.substringAfter('@', "") == process }
}

private val SwapStartSaver = androidx.compose.runtime.saveable.Saver<SwapStart?, String>(
    save = { savedSwapStart(it, swapStartProcess) },
    restore = { restoredSwapStart(it, swapStartProcess) },
)

/** Transact's room at the bottom: the pill (56) on its 16 of padding, and a little air (iOS 1b1327c7). */
internal val WalletTransactClearance = 84.dp

/** The squares' two rows at their smallest (compact, name and value side by side; iOS 1b1327c7). */
internal val WalletSquaresMinHeight = 46.dp * 2 + 10.dp

/** The Kaspa held under covenants, for Wallet's Covenants square (iOS 63daa3ed `CovenantsHeldText`). Pure. */
internal object CovenantsHeld {
    /** Gifts not yet opened plus any waiting period, held at the most a Long holds (iOS `addingReportingOverflow`). */
    fun sompi(giftsLocked: Long, waiting: Long): Long {
        val a = giftsLocked.coerceAtLeast(0L)
        val b = waiting.coerceAtLeast(0L)
        return if (a > Long.MAX_VALUE - b) Long.MAX_VALUE else a + b
    }
}

/**
 * The Wallet tab (iOS 5b7c772c `WalletView`, laid out as KaPay's Wallet tab): everything this
 * account holds and what you can do with it. Since iOS a512e744 (owner 2026-12-02): Kaspa's price
 * chart up top, then Assets ([WalletAssetsRow]: Kaspa and kUSDT, back with iOS 7d3fc478; its screen
 * opens Manage Addresses and Manage kUSDT); Backup Hygiene when due; then Portfolio, Cold Storage, Your Usernames and
 * Covenants as squares, two across (iOS 63daa3ed, owner 2026-12-10: Covenants back from Kaspa Hub in Buy/Sell History's
 * place, which is the clock at the top left now). Send, Receive, Request Payment, Swap and Buy rise out of
 * the Transact pill at the bottom center. Own-address receipts that name no one address land here
 * (MainShell), and a "Received kUSDT" notification opens Manage kUSDT ([WalletViewModel.pendingTokenRoute]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletScreen(
    viewModel: WalletViewModel,
    navController: NavController,
    chatViewModel: ChatViewModel = hiltViewModel(),
    priceViewModel: KasPriceViewModel = hiltViewModel(),
    tokenViewModel: TokenViewModel = hiltViewModel(),
    /** The price card's and the Portfolio square's; the charts and Portfolio pushed from here share it. */
    portfolioViewModel: PortfolioViewModel = hiltViewModel(),
    /** The Cold Storage square's count; Cold Storage pushed from here shares it. */
    coldStorageViewModel: ColdStorageViewModel = hiltViewModel(),
    /** The Covenants square's figure: what any waiting period holds (iOS 63daa3ed `CovenantsHeldText`). */
    waitingPeriodViewModel: com.kachat.app.viewmodels.WaitingPeriodViewModel = hiltViewModel(),
    /** The Covenants square's figure: what gifts not yet opened hold (iOS 63daa3ed `CovenantsHeldText`). */
    giftViewModel: com.kachat.app.viewmodels.KaspaGiftViewModel = hiltViewModel(),
) {
    val address by viewModel.address.collectAsState()
    val chattingSompi by viewModel.balanceSompi.collectAsState()
    /** The chatting balance on the card. Null until it's known, which shows as a dash. */
    val knownChattingSompi by viewModel.knownChattingSompi.collectAsState()
    /** Every revealed spending address together. Null until it's known, which shows as a dash. */
    val spendingTotalSompi by viewModel.spendingTotalSompi.collectAsState()
    var action by remember { mutableStateOf<WalletAction?>(null) }
    /** Wallet's Notifications card, tapped: the list, pushed (iOS 5b7c772c `isPushed`). */
    var showNotifications by remember { mutableStateOf(false) }
    /** A token a notification named: Manage kUSDT (`TokenManageView`), pushed. */
    var openToken by remember { mutableStateOf<WalletToken?>(null) }
    /** Buy/Sell History (iOS 824a30bb `swapCover`): the swap screens, full screen, opening where
     *  this says. An item, not a flag beside a separate start. FORM isn't kept past a recreated
     *  process: the kUSDT sell it was prepared with lived only in [SwapService] ([SwapStartSaver]). */
    var swapStart by rememberSaveable(stateSaver = SwapStartSaver) { mutableStateOf<SwapStart?>(null) }
    /** Buy's sheet (iOS 5d9bb760 `BuyStartSheet`, owner 2026-12-01): the card purchases, going on
     *  in the sheet. */
    var showBuyStart by remember { mutableStateOf(false) }
    /** Swap's sheet (iOS 5d9bb760 `SwapStartSheet`, owner 2026-12-01): kUSDT or Other Cryptos,
     *  going on in it. */
    var showSwapStart by remember { mutableStateOf(false) }
    val cardBuyTracker = com.kachat.app.ui.screens.tokens.rememberCardBuyTracker()
    // The Wallet tab keeps the order followed (iOS `.task(id: currentWallet)` ensurePolling).
    LaunchedEffect(address) { cardBuyTracker.ensurePolling() }
    // (Buy/Sell History's count left with its square: it's the clock at the top left, iOS 63daa3ed.)
    /** The pull's address sweep is still going (it runs on after the spinner ends). */
    val isScanningAddresses by viewModel.isScanningAddresses.collectAsState()
    val tokens = tokenViewModel.wallet.tokens
    // Receive's fresh address, warmed (iOS 46bde0ad `ReceiveAddressWarmCache`): decided before the
    // tap, so Receive opens on a code rather than a spinner. Nothing is revealed here; the sheet
    // confirms it once and reveals it only once it's handed out (audit 2026-12-01-2 L9, D5).
    var receiveAddress by remember(address) { mutableStateOf<String?>(null) }

    LaunchedEffect(address) {
        // Receive > Kaspa's quantum-resistant one too, so it opens at once (iOS 95e4fc40, owner 2026-12-12)
        launch { runCatching { viewModel.freshQuantumReceiveSlot() } }
        viewModel.resolveFreshReceiveAddress(revealing = false) { resolved ->
            if (resolved != null) receiveAddress = resolved
        }
        // The network part at most every 30 s: switching tabs back and forth would start these
        // requests each time. Arriving funds still refresh at once, below.
        if (viewModel.claimWalletAppearRefresh()) {
            viewModel.refreshBalance()
            viewModel.refreshSpendingAddress()
        }
    }
    // Coalesces the bursts the activity events arrive in (iOS `scheduleRefresh`): each new one
    // restarts the half-second wait.
    LaunchedEffect(Unit) {
        chatViewModel.ownAddressUtxoActivityEvents.collectLatest {
            delay(500L)
            viewModel.refreshBalance()
            viewModel.refreshSpendingAddress()
        }
    }
    // A tapped "Received kUSDT" notification or Notifications row (iOS `takeTokenRoute`): its
    // Manage screen, once the tab is on screen.
    val pendingTokenRoute by viewModel.pendingTokenRoute.collectAsState()
    LaunchedEffect(pendingTokenRoute) {
        if (pendingTokenRoute == null) return@LaunchedEffect
        delay(400L)
        val id = viewModel.takeTokenRoute() ?: return@LaunchedEffect
        showNotifications = false
        openToken = tokens.firstOrNull { it.id == id } ?: WalletToken.KUSDT
    }

    // (A covenant's notification opened Covenants here until iOS 52d9b709: it opens Kaspa Hub > Covenants now.)
    // A gift or invite of yours opened (its notification or bell row): Kaspa Gifts; a gift request: Gift Requests (iOS
    // b4ca4a7b `takeGiftsRoute`, `takeGiftRequestRoute`). The same way: the shell has closed what was pushed here, and what
    // this screen shows itself makes room (audit 2026-12-05-2 L9 `clearPushed`).
    // Kaspa Gifts' route is the shell's since iOS 7d3fc478 (audit 2026-12-07-2 L14): it opens inside Kaspa Hub > Covenants.
    // Gift Requests is Profile's Referral Link, never pushed on Wallet: a route to them left here is only dropped (iOS
    // 1c54aa68, audit 2026-12-10-4 L6; the shell opens Profile for an old bell row)
    val pendingGiftRequests by com.kachat.app.services.covenants.GiftRequestRoute.pending.collectAsState()
    LaunchedEffect(pendingGiftRequests) {
        if (pendingGiftRequests) com.kachat.app.services.covenants.GiftRequestRoute.pending.value = false
    }

    // Pull to refresh (iOS 5b7c772c `scanAndRefresh`, audit #18): the balances are read first and
    // the spinner ends there; then every address is scanned for what it holds (Kaspa's Discover
    // and kUSDT's, side by side), shown under the Assets row, and the balances read again.
    val pullRefreshState = rememberPullToRefreshState()
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            // Kaspa's price and its line, on their own (iOS a512e744)
            portfolioViewModel.refreshPrice()
            viewModel.refreshBalanceAndAwait()
            viewModel.refreshSpendingBalanceAndAwait()
            pullRefreshState.endRefresh()
            viewModel.scanAddressesForBalances()
        }
    }

    // Re-tapping the Wallet tab backs out of a pushed page (see WalletViewModel.notifyTabReselected).
    val tabReselectSignal by viewModel.tabReselectSignal.collectAsState()
    LaunchedEffect(tabReselectSignal) {
        if (tabReselectSignal.second == com.kachat.app.ui.Screen.Wallet.route) {
            showNotifications = false
            openToken = null
        }
    }

    // What the Assets row is worth keeps to the price card's price, and is fetched again when it's old.
    val cardPrice by portfolioViewModel.currentPriceUsd.collectAsState()
    LaunchedEffect(cardPrice) { priceViewModel.refreshIfStale() }
    val coldAccounts by coldStorageViewModel.accounts.collectAsState()
    // multisig wallets too, on mainnet (iOS 345a03c3)
    val multisigWallets by hiltViewModel<com.kachat.app.viewmodels.MultisigViewModel>().manager.wallets.collectAsState()
    val coldStorageCount = coldAccounts.size + if (com.kachat.app.services.MultisigManager.isAvailable) multisigWallets.size else 0

    // The Your Usernames square's count: the account's .kachat names (in grace included, lapsed
    // not; 0 where the registry isn't launched) - iOS 518fdc8c `YourDomainsCard`.
    val kachatRevision by viewModel.kachatRegistryRevision.collectAsState()
    var kachatOwnedCount by remember(address) { mutableIntStateOf(0) }
    // Reloads whenever the registry moves (a registration, sale or transfer lands).
    LaunchedEffect(address, kachatRevision) {
        val owner = address ?: return@LaunchedEffect
        viewModel.watchKachatOwnedCount(owner) { kachatOwnedCount = it }
    }
    // Names of yours in grace (iOS b49a021d, the app-wide model the dock's dot reads): a red
    // "1 Expired" beside the count until they're renewed; the count is at least that many.
    val expiredNamesVm: KachatExpiredNamesViewModel = hiltViewModel()
    val expiredNames by expiredNamesVm.model.expired.collectAsState()
    val domainsCount = com.kachat.app.services.kachatnames.KachatExpiredNamesModel.usernamesCount(kachatOwnedCount, expiredNames.size)

    // Under Covenants: the Kaspa held under covenants, gifts not yet opened and any waiting period (iOS 63daa3ed
    // `CovenantsHeldText`), hidden with the eye as every amount here is.
    val givenGifts by giftViewModel.manager.given.collectAsState()
    val giftStates by giftViewModel.manager.states.collectAsState()
    val waitingSompi by waitingPeriodViewModel.manager.totalSompiFlow.collectAsState()
    val waitingHolds by waitingPeriodViewModel.manager.holdsFlow.collectAsState()
    LaunchedEffect(address) {
        if (address == null) return@LaunchedEffect
        com.kachat.app.ui.screens.covenants.quietly { waitingPeriodViewModel.manager.run() }
    }
    // and Inheritance Vaults' (iOS 0c5a227d `waiting.totalSompi.addingSaturated(inheritance.totalSompi)`)
    val inheritanceSompi = com.kachat.app.ui.screens.covenants.rememberInheritanceSompi()
    val inheritanceReadyCount = com.kachat.app.ui.screens.covenants.rememberInheritanceReadyCount()
    val covenantsHeldSompi = remember(givenGifts, giftStates, waitingSompi, inheritanceSompi) {
        CovenantsHeld.sompi(
            com.kachat.app.services.covenants.KaspaGiftManager.lockedSompi(givenGifts, giftStates),
            CovenantsHeld.sompi(waitingSompi, inheritanceSompi),
        )
    }

    // This account has a trade in Buy/Sell History: its button shows only then (iOS 0cfb9cd4, owner 2026-12-25)
    val headerSwaps = hiltViewModel<com.kachat.app.viewmodels.SwapViewModel>().service
    val hasTrades by remember(headerSwaps) { androidx.compose.runtime.derivedStateOf { headerSwaps.history.isNotEmpty() } }

    // Notifications (Kaspa and kUSDT received), for the Notifications page.
    val notifCenterVm: com.kachat.app.viewmodels.NotificationCenterViewModel = hiltViewModel()

    val haptic = com.kachat.app.util.rememberHaptics()
    // Wallet's eye (iOS 217f59ed `WalletPrivacy`): kept across launches, apart from Portfolio's own.
    val walletValuesHidden by portfolioViewModel.walletValuesHidden.collectAsState()
    val dockInset = LocalDockInset.current
    /** The cards above the squares, as last measured (iOS 1b1327c7 `topCardsHeight`). */
    var topCardsHeightPx by remember { mutableIntStateOf(0) }
    /** The price card is drawn without its line (short of room), so [topCardsHeightPx] was measured without it. */
    var priceLineHidden by remember { mutableStateOf(false) }
    /** Claim Testnet Kaspa's faucet, full screen, and the chatting balance before it opened (to see the claim land). */
    var showFaucet by remember { mutableStateOf(false) }
    var faucetBalanceBefore by remember { mutableStateOf<Long?>(null) }
    val faucetScope = rememberCoroutineScope()
    val faucetContext = androidx.compose.ui.platform.LocalContext.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // The page runs on under the dock; its scroll ends with room to clear it.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MainPageHeader(
                title = stringResource(R.string.wallet_title),
                balanceLabel = {
                    // with no button at the left, one line of the fund button is too wide to stay in the middle beside
                    // the eye: it wraps to two there, as on Chats (iOS 0cfb9cd4)
                    Box(Modifier.widthIn(max = if (hasTrades) androidx.compose.ui.unit.Dp.Unspecified else 230.dp)) {
                        BalanceLabelRow(
                            if (walletValuesHidden) com.kachat.app.ui.screens.portfolio.MASKED_AMOUNT
                            else knownChattingSompi?.let { KaspaUnit.amount(it) } ?: "-- ${KaspaUnit.symbol}",
                            isMasked = walletValuesHidden,
                        )
                    }
                },
                // The eye hides every amount on this screen but Kaspa's price (iOS 217f59ed, owner 2026-12-09).
                actions = {
                    ToolbarIconButton(
                        if (walletValuesHidden) com.kachat.app.ui.theme.IosSymbols.EyeSlash else com.kachat.app.ui.theme.IosSymbols.Eye,
                        iconSize = 27.dp,
                        contentDescription = if (walletValuesHidden) stringResource(R.string.shell54_show_amounts) else stringResource(R.string.shell54_hide_amounts),
                        onClick = {
                            haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            portfolioViewModel.toggleWalletValuesHidden()
                        },
                    )
                },
                // Buy/Sell History, at the top left (iOS 63daa3ed, owner 2026-12-10; a square before, which is Covenants now),
                // only with a trade in it (iOS 0cfb9cd4, owner 2026-12-25)
                leadingActions = if (hasTrades) {
                    {
                        ToolbarIconButton(
                            Icons.Filled.History,
                            contentDescription = stringResource(R.string.buysell_history),
                            onClick = {
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                swapStart = SwapStart.HISTORY
                            },
                        )
                    }
                } else null,
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .nestedScroll(pullRefreshState.nestedScrollConnection)
        ) {
            val current = address
            if (current != null) {
                // One screen, no scrolling (iOS 1b1327c7, owner 2026-12-14): the squares take what the cards above leave,
                // above Transact. Still a scroll view, so pulling down scans, and so it scrolls only where nothing could fit.
                BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val topCardsHeight = with(density) { topCardsHeightPx.toDp() }
                // the price card's line goes when the squares couldn't keep their full size with it, worked out against the
                // cards as they'd be with it, so it doesn't flip back and forth
                val lineShown = topCardsHeightPx == 0 || !priceLineHidden
                val roomWithLine = maxHeight - dockInset - topCardsHeight - 16.dp - 8.dp - WalletTransactClearance -
                    (if (lineShown) 0.dp else com.kachat.app.ui.screens.portfolio.TrendCardLineHeight)
                val showsPriceLine = roomWithLine >= WalletSquareFullMinHeight * 2 + 10.dp
                val squaresHeight = maxOf(
                    WalletSquaresMinHeight,
                    roomWithLine + (if (showsPriceLine) 0.dp else com.kachat.app.ui.screens.portfolio.TrendCardLineHeight),
                )
                LaunchedEffect(showsPriceLine) { priceLineHidden = !showsPriceLine }
                // the two rows and the gap between, filled; rows too short for a square's two lines draw them compact
                val rowHeight = ((squaresHeight - 10.dp) / 2).coerceAtLeast(0.dp)
                val compactSquares = rowHeight < WalletSquareFullMinHeight
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        // Transact's room at the bottom, kept clear
                        .padding(top = 8.dp, bottom = WalletTransactClearance + dockInset),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // Everything above the squares, measured straight from the layout so the squares fill the rest.
                    Column(
                        Modifier.fillMaxWidth().onSizeChanged { topCardsHeightPx = it.height },
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                    // One of your .kachat names expired and is in grace: renew it in time (at the
                    // top of the Wallet tab, as KaPay has it; iOS 428a797b). Draws nothing otherwise.
                    KachatExpiredNamesBanner(walletAddress = current)
                    // Kaspa's price (iOS a512e744, owner 2026-12-02)
                    WalletPriceCard(portfolioViewModel, showsLine = showsPriceLine) { navController.navigate(PortfolioRoutes.PRICE_CHART) }
                    // One row for everything held (iOS a512e744; a row per asset here before).
                    WalletAssetsRow(
                        kaspaSompi = walletKaspaTotal(knownChattingSompi, spendingTotalSompi),
                        priceViewModel = priceViewModel,
                        tokenViewModel = tokenViewModel,
                        valuesHidden = walletValuesHidden,
                        onOpen = { navController.navigate(WalletRoutes.ASSETS) },
                    )
                    AnimatedVisibility(visible = isScanningAddresses, enter = fadeIn(), exit = fadeOut()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp))
                            Text(
                                stringResource(R.string.wallet_scanning_addresses),
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 13.sp,
                            )
                        }
                    }
                    // (Claim Testnet Kaspa is in Transact since iOS 1b1327c7, owner 2026-12-14: a card here before.)
                    }
                    // Portfolio, Cold Storage, Your Usernames and Covenants as squares, two across (iOS 63daa3ed
                    // `squares`, owner 2026-12-10: Covenants back from Kaspa Hub in Buy/Sell History's place, which is the
                    // clock at the top left now). Portfolio and Cold Storage left Kaspa Hub for here.
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(rowHeight),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WalletSquare(
                                title = stringResource(R.string.portfolio),
                                icon = com.kachat.app.ui.theme.IosSymbols.ChartPie,
                                detail = walletPortfolioValueText(portfolioViewModel),
                                onClick = { navController.navigate(WalletRoutes.PORTFOLIO) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                tint = WalletSquareTint.PORTFOLIO,
                                compact = compactSquares,
                            )
                            WalletSquare(
                                title = stringResource(R.string.cold_storage),
                                icon = com.kachat.app.ui.theme.IosSymbols.LockShield,
                                detail = "$coldStorageCount",
                                onClick = { navController.navigate(WalletRoutes.COLD_STORAGE) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                tint = WalletSquareTint.COLD_STORAGE,
                                compact = compactSquares,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().height(rowHeight),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // Your Usernames (iOS 518fdc8c YourDomainsCard), as KaPay's Wallet tab has it.
                            WalletSquare(
                                title = stringResource(R.string.names54_your_usernames),
                                icon = Icons.Filled.AlternateEmail,
                                detail = "$domainsCount",
                                onClick = { navController.navigate("kns_domains") },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                // one of them expired and is in grace (iOS b49a021d, owner 2026-11-27)
                                badge = if (expiredNames.isNotEmpty()) {
                                    { KachatExpiredCountPill(expiredNames.size) }
                                } else null,
                                tint = WalletSquareTint.USERNAMES,
                                compact = compactSquares,
                            )
                            // what's held under covenants: gifts not yet opened, and any waiting period (iOS 63daa3ed)
                            WalletSquare(
                                title = stringResource(R.string.covuibb_covenants),
                                icon = com.kachat.app.ui.AppTab.COVENANTS.hubIcon,
                                detail = if (walletValuesHidden) com.kachat.app.ui.screens.portfolio.MASKED_AMOUNT
                                    else "${KaspaUnit.plain(covenantsHeldSompi)} ${KaspaUnit.symbol}",
                                onClick = { navController.navigate(WalletRoutes.COVENANTS) { launchSingleTop = true } },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                tint = WalletSquareTint.HISTORY,
                                compact = compactSquares,
                                // Kaspa on hold to send from a Timed Vault, or an Inheritance Vault that's over (iOS 0c5a227d
                                // `WalletSquare.dot`: `!vaults.waiting.isEmpty || inheritance.readyCount > 0`)
                                dot = com.kachat.app.services.covenants.WaitingPeriodManager.waiting(waitingHolds).isNotEmpty() || inheritanceReadyCount > 0,
                            )
                        }
                    }
                    // Notifications are behind Profile's bell since iOS 148a5331, with KaPost's.
                }
                }
            }
            PullToRefreshContainer(state = pullRefreshState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }

    // Send, Receive, Request Payment, Swap and Buy, out of one pill at the bottom center (iOS
    // a512e744 `actionsMenu`, owner 2026-12-02; a row of four round buttons and a Request Payment
    // card before). Swap is kUSDT or other cryptos, either way round; Buy is by debit card, Kaspa or
    // kUSDT. Swap and Buy only where a provider may be offered, by country (iOS 5d764661 `transactItems`, App Review
    // 3.1.5(iii)); neither anywhere since iOS 62f2b6ae.
    if (address != null) {
        // redraws when the country is known or changes
        com.kachat.app.services.ExchangeAvailability.country.collectAsState().value
        val swapLabel = stringResource(R.string.wallet_swap)
        val buyLabel = stringResource(R.string.a51wallet_buy_with_debit_card)
        FloatingActionMenu(
            label = stringResource(R.string.actions),
            items = listOf(
                FloatingActionItem(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward) { action = WalletAction.SEND },
                FloatingActionItem(stringResource(R.string.wallet_receive), Icons.Filled.ArrowDownward) { action = WalletAction.RECEIVE_CHOICE },
                FloatingActionItem(stringResource(R.string.pr_request_payment), Icons.Outlined.Description) { action = WalletAction.REQUEST },
            ) + listOfNotNull(
                FloatingActionItem(swapLabel, Icons.Filled.SwapHoriz) { showSwapStart = true }.takeIf { swapStartOffered().isNotEmpty() },
                FloatingActionItem(buyLabel, Icons.Filled.CreditCard) { showBuyStart = true }.takeIf { DebitCardBuy.isOffered },
            ) + testnetFaucetItems(address) {
                TestnetFaucet.prepare(faucetContext, it)
                haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                faucetBalanceBefore = viewModel.balanceSompi.value.takeIf { viewModel.knownChattingSompi.value != null }
                showFaucet = true
            },
            icon = com.kachat.app.ui.theme.IosSymbols.ArrowUpArrowDown,
            width = 264.dp,
            bottomInset = dockInset,
            pillTitle = stringResource(R.string.a51wallet_transact),
        )
    }
    }

    // Pushed as iOS's NavigationLink pushes it: over the whole screen, the dock left in place.
    PushedQrPage(visible = showNotifications, white = false, onBack = { showNotifications = false }) {
        GlobalNotificationPage(
            store = notifCenterVm.store,
            walletViewModel = viewModel,
            navController = navController,
            onBack = { showNotifications = false },
        )
    }
    // Claim Testnet Kaspa's faucet (iOS 1b1327c7): closed, the chatting balance is watched for the claim landing.
    if (showFaucet) {
        TestnetFaucetBrowser(onClose = {
            showFaucet = false
            val claimed = address
            val before = faucetBalanceBefore
            if (claimed != null) faucetScope.launch {
                val landed = TestnetFaucet.checkForClaim(faucetContext, claimed, before,
                    currentAddress = { viewModel.address.value },
                    balanceSompi = { viewModel.balanceSompi.value },
                    refreshBalance = { viewModel.refreshBalanceAndAwait() })
                if (landed) {
                    haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                    IosToasts.show(faucetContext.getString(R.string.w56_testnet_kaspa_received))
                }
            }
        })
    }
    // Manage kUSDT, from a notification.
    TokenManagePage(token = openToken, walletViewModel = viewModel, onBack = { openToken = null })
    SwapCover(start = swapStart, onDismiss = { swapStart = null })
    // Buy and Swap: a full-height sheet whose choice goes on in the same sheet, as Send's (iOS
    // 5d9bb760, owner 2026-12-01)
    if (showBuyStart) {
        BuyStartSheet(onDismiss = { showBuyStart = false })
    }
    if (showSwapStart) {
        SwapStartSheet(onDismiss = { showSwapStart = false })
    }
    when (action) {
        // "What are you sending?" first: Kaspa or a token (iOS 5b7c772c SendAssetChooser).
        WalletAction.SEND -> SendAssetChooser(
            kaspaTotal = knownChattingSompi?.let { chatting -> spendingTotalSompi?.let { chatting + it } },
            onDismiss = { action = null },
            walletViewModel = viewModel,
        )
        // Receive (iOS 4ae506da `ReceiveSwitcherSheet`, owner 2026-12-12): what you want to receive first, then
        // its QR.
        WalletAction.RECEIVE_CHOICE -> ReceiveSwitcherSheet(
            viewModel = viewModel,
            chattingAddress = address,
            chattingSompi = chattingSompi,
            warmedAddress = receiveAddress,
            onWarmed = { receiveAddress = it },
            onDismiss = { action = null },
        )
        WalletAction.REQUEST -> CreatePaymentRequestSheet(
            walletViewModel = viewModel,
            onDismissed = { action = null },
        )
        null -> Unit
    }
}

/** What Wallet's Receive sheet shows (iOS 4ae506da `ReceiveSwitcherSheet.Page`, owner 2026-12-12): the Chatting
 *  Address, Kaspa on a fresh quantum-resistant address, or kUSDT on a fresh regular one. */
internal enum class ReceivePage { CHATTING, KASPA, KUSDT }

/** How long a fresh Receive address is on screen before it counts as handed out (iOS 46bde0ad
 *  `revealAfterNanoseconds`, audit 2026-12-01-2 L9). */
private const val RECEIVE_REVEAL_AFTER_MS = 1_000L

/**
 * Receive, from the Wallet tab (iOS 4ae506da `ReceiveSwitcherSheet`, owner 2026-12-12): "What do you want to receive?"
 * first, then that address's QR, with Back to the choice (the Chatting Address isn't offered: it's only for an account
 * with no spending keys here, iOS 95e4fc40):
 * - Kaspa: a fresh quantum-resistant address ([WalletViewModel.freshQuantumReceiveSlot], handed out as shown by
 *   [WalletViewModel.handOutQuantumReceive]), Kaspa only;
 * - kUSDT: a fresh regular address ([WalletViewModel.resolveFreshReceiveAddress]), which takes Kaspa too;
 * - Kaspa Gift: the camera, or paste a gift's link ([KaspaGiftReceive]).
 * (The Fresh Address / Chatting Address pills of 2026-12-01 are gone, and so is the Receive Kaspa Gift button.)
 *
 * Done at the bottom of the QR; one screen, never scrolling where it fits ([LocalReceiveFitsScreen]). A fresh address
 * is worked out once per page (audit 2026-12-01-2 D5) and revealed (watched for payments, kept off Manage Addresses
 * until something lands) only once it's really handed out: on screen for a second, or copied (L9). An account whose
 * spending keys can't be derived here (no words on this phone) goes straight to the Chatting Address, with no choice
 * and no Back (D1).
 */
@Composable
private fun ReceiveSwitcherSheet(
    viewModel: WalletViewModel,
    chattingAddress: String?,
    chattingSompi: Long?,
    warmedAddress: String?,
    onWarmed: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    /** Null until checked as the sheet opens; a warmed address already says yes, an account without words says no. */
    var keysAvailable by remember {
        mutableStateOf<Boolean?>(
            when {
                warmedAddress != null -> true
                chattingAddress != null && !viewModel.hasKeysOnThisPhone(chattingAddress) -> false
                else -> null
            }
        )
    }
    /** Null: the choice. */
    var page by remember { mutableStateOf(if (keysAvailable == false) ReceivePage.CHATTING else null) }
    /** Kaspa Gift, picked: the camera takes the sheet over. */
    var receivesGift by remember { mutableStateOf(false) }
    /** A gift is being opened: the sheet stays. */
    var opensGift by remember { mutableStateOf(false) }
    /** Kaspa, picked: which address it goes to, the Chatting Address or a fresh quantum-resistant one (iOS 1b1327c7,
     *  owner 2026-12-14). */
    var choosingKaspaAddress by remember { mutableStateOf(false) }
    /** The Kaspa page's address, worked out while the choice shows, so its page slides in complete (iOS 8004db51
     *  `readySlot`, owner 2026-12-16). Nothing is handed out by this. */
    var readySlot by remember { mutableStateOf<com.kachat.app.services.QuantumReceiveSlot?>(null) }
    /** Bumped by Back from a page: worked out again, the one just shown may have been paid meanwhile (audit 2026-12-16
     *  WO-8). */
    var prepareTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        // Whether this account's spending addresses can be worked out here: one derivation (cached after the first).
        // Without them, only the Chatting Address (D1).
        if (keysAvailable == null) {
            val available = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { viewModel.spendingAddressAt(0) != null }
            keysAvailable = available
            if (!available) page = ReceivePage.CHATTING
        }
    }
    // The addresses and their QR codes, ready before any is asked for: one landing while its page slid in made the page
    // come together in pieces (iOS 8004db51 `prepare`, owner 2026-12-16).
    LaunchedEffect(prepareTick) {
        val account = viewModel.address.value
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            account?.let { QrModules.encode(it, 0) }
            warmedAddress?.let { QrModules.encode(it, 0) }
        }
        if (keysAvailable == false) return@LaunchedEffect
        val slot = runCatching { viewModel.freshQuantumReceiveSlot() }.getOrNull()
        if (viewModel.address.value != account) return@LaunchedEffect
        slot?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { QrModules.encode(it.address, 0) } }
        readySlot = slot
    }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = !opensGift, qrScreen = true) { close ->
        BackHandler(onBack = close)
        val step: Any = if (receivesGift) "gift" else page ?: if (choosingKaspaAddress) "kaspaChoice" else "choice"
        SendStepTransition(
            step = step,
            order = { when (it) { "choice" -> 0; "kaspaChoice", "gift" -> 1; else -> 2 } },
            modifier = Modifier.fillMaxSize(),
        ) { shown ->
            when (shown) {
                "gift" -> KaspaGiftReceive(viewModel, onClose = close, onBusyChange = { opensGift = it })
                "choice" -> ReceiveChoice(
                    onPick = { page = it },
                    // a wallet-only account has no Chatting Address to choose (iOS 8004db51)
                    onKaspa = { if (com.kachat.app.services.WalletOnly.isOn) page = ReceivePage.KASPA else choosingKaspaAddress = true },
                    onGift = { receivesGift = true },
                    onCancel = close,
                )
                "kaspaChoice" -> ReceiveKaspaAddressChoice(
                    onPick = { page = it },
                    onBack = { choosingKaspaAddress = false },
                    onCancel = close,
                )
                is ReceivePage -> Column(Modifier.fillMaxSize().background(qrScreenBackground())) {
                    // no Back when there's nothing to choose (no spending keys here)
                    SendStepHeader(
                        stringResource(R.string.wallet_receive),
                        onBack = if (keysAvailable == false) null else ({
                            readySlot = null
                            prepareTick += 1
                            page = null
                        }),
                    )
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        // one screen, no scrolling where it fits (owner, 2026-12-01): the QR shrinks to fit
                        CompositionLocalProvider(LocalReceiveFitsScreen provides true) {
                            when (shown) {
                                ReceivePage.CHATTING -> if (chattingAddress != null) {
                                    ChattingAddressQrPage(
                                        address = chattingAddress,
                                        balanceSompi = chattingSompi,
                                        dismiss = QrPageDismiss.DONE,
                                        onDismiss = close,
                                    )
                                }
                                ReceivePage.KASPA -> FreshReceivePage(viewModel, quantum = true, warmedAddress = null, onWarmed = {}, onDismiss = close, ready = readySlot)
                                ReceivePage.KUSDT -> FreshReceivePage(viewModel, quantum = false, warmedAddress = warmedAddress, onWarmed = onWarmed, onDismiss = close)
                            }
                        }
                    }
                    // Receive Kaspa Gift is one of the choices now (owner, 2026-12-12), not a button here
                    SheetPinnedCapsuleButton(stringResource(R.string.done), onClick = close, onQrScreen = true)
                }
            }
        }
    }
}

/** Receive's first step (iOS 4ae506da `ReceiveSwitcherSheet.choice`): "What do you want to receive?", Cancel at the
 *  bottom. */
@Composable
private fun ReceiveChoice(onPick: (ReceivePage) -> Unit, onKaspa: () -> Unit, onGift: () -> Unit, onCancel: () -> Unit) {
    val haptic = com.kachat.app.util.rememberHaptics()
    StepChoiceSheet(
        title = stringResource(R.string.wallet_receive),
        question = stringResource(R.string.a4ae5_receive_question),
        onCancel = onCancel,
    ) {
        // no Chatting Address here (iOS 95e4fc40, owner 2026-12-12): it's only for an account with no spending keys here
        ActionSheetRow(
            icon = androidx.compose.ui.res.painterResource(R.drawable.ic_kaspa_logo),
            title = stringResource(R.string.kaspa),
            // the Chatting Address or a fresh quantum-resistant one, asked next (iOS 1b1327c7, owner 2026-12-14)
            // a wallet-only account: "A new address each time, for Kaspa only." (iOS 5.6 `WalletOnly.word`)
            subtitle = com.kachat.app.services.accountString(R.string.w56_receive_kaspa_sub),
            onClick = {
                haptic(com.kachat.app.util.IosHaptic.SELECTION)
                onKaspa()
            },
        )
        ActionSheetRow(
            icon = com.kachat.app.ui.screens.tokens.rememberKusdtLogoPainter(),
            title = stringResource(R.string.kp5_tip_in_kusdt),
            subtitle = stringResource(R.string.a4ae5_receive_kusdt_sub),
            onClick = {
                haptic(com.kachat.app.util.IosHaptic.SELECTION)
                onPick(ReceivePage.KUSDT)
            },
        )
        // a gift someone sent: the camera, or paste its link (owner, 2026-12-12)
        ActionSheetRow(
            icon = com.kachat.app.ui.theme.IosSymbols.GiftFill,
            title = stringResource(R.string.linksbb_kaspa_gift),
            subtitle = stringResource(R.string.covuibb_scan_gift_hint),
            onClick = {
                haptic(com.kachat.app.util.IosHaptic.SELECTION)
                onGift()
            },
        )
    }
}

/** Receive > Kaspa (iOS 1b1327c7 `kaspaAddressChoice`, owner 2026-12-14): the Chatting Address or a fresh
 *  quantum-resistant address, then its QR; Back to the first choice. */
@Composable
private fun ReceiveKaspaAddressChoice(onPick: (ReceivePage) -> Unit, onBack: () -> Unit, onCancel: () -> Unit) {
    val haptic = com.kachat.app.util.rememberHaptics()
    StepChoiceSheet(
        title = stringResource(R.string.wallet_receive),
        question = stringResource(R.string.w56_where_kaspa_land),
        onCancel = onCancel,
        onBack = onBack,
    ) {
        ActionSheetRow(
            icon = com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill,
            title = com.kachat.app.services.accountString(R.string.chatting_address),
            subtitle = stringResource(R.string.w56_chatting_same_every_time),
            onClick = {
                haptic(com.kachat.app.util.IosHaptic.SELECTION)
                onPick(ReceivePage.CHATTING)
            },
        )
        ActionSheetRow(
            icon = com.kachat.app.ui.theme.IosSymbols.LockShield,
            title = stringResource(R.string.w56_fresh_quantum_resistant),
            subtitle = stringResource(R.string.w56_new_each_time),
            onClick = {
                haptic(com.kachat.app.util.IosHaptic.SELECTION)
                onPick(ReceivePage.KASPA)
            },
        )
    }
}

/**
 * Receive's Kaspa page (a fresh quantum-resistant address, [quantum]) or kUSDT page (a fresh regular one), each worked
 * out once while it shows and handed out after a second on screen or a copy (iOS 4ae506da `FreshReceivePage`). The
 * regular one starts from the one the Wallet tab warmed ([warmedAddress]) and changes only if that went stale: a QR
 * must not change under a pointed camera for any lesser reason. The Kaspa page's slot is the one handed out.
 */
@Composable
private fun FreshReceivePage(
    viewModel: WalletViewModel,
    quantum: Boolean,
    warmedAddress: String?,
    onWarmed: (String) -> Unit,
    onDismiss: () -> Unit,
    /** The Kaspa page's address when it's already worked out, on screen from the first frame (iOS 8004db51 `ready`). */
    ready: com.kachat.app.services.QuantumReceiveSlot? = null,
) {
    var address by remember { mutableStateOf(if (quantum) ready?.address else warmedAddress) }
    /** The Kaspa page's slot: the one shown is the one handed out. */
    var quantumSlot by remember { mutableStateOf(if (quantum) ready else null) }
    var resolving by remember { mutableStateOf(address == null) }
    var revealed by remember { mutableStateOf(false) }
    /** Bumped by Try Again: the Kaspa page asks again. */
    var attempt by remember { mutableStateOf(0) }
    /** "Address #4": the address's name, under the title. */
    var label by remember { mutableStateOf<String?>(null) }
    val latestOnWarmed by rememberUpdatedState(onWarmed)
    /** The account the page opened on: answers for another one are dropped. */
    val account = remember { viewModel.address.value }
    val scope = rememberCoroutineScope()

    // Reveals the address shown, once: watched for payments, off Manage Addresses until something lands.
    val reveal: () -> Unit = reveal@{
        if (revealed || address == null) return@reveal
        revealed = true
        if (quantum) {
            val slot = quantumSlot
            if (slot == null) {
                revealed = false
                return@reveal
            }
            scope.launch {
                when (val result = viewModel.handOutQuantumReceive(slot)) {
                    is com.kachat.app.services.QuantumHandOut.HandedOut -> {
                        if (viewModel.address.value != account) return@launch
                        if (result.address != address) address = result.address
                    }
                    // taken or used meanwhile, and no other could be checked: off the screen, never left to be scanned
                    com.kachat.app.services.QuantumHandOut.ShownLost -> {
                        if (viewModel.address.value != account) return@launch
                        quantumSlot = null
                        address = null
                        revealed = false
                    }
                    // not handed out: tried again on the next copy
                    com.kachat.app.services.QuantumHandOut.NotNow -> revealed = false
                }
            }
        } else {
            viewModel.resolveFreshReceiveAddress(revealing = true) { resolved ->
                if (viewModel.address.value != account) return@resolveFreshReceiveAddress
                if (resolved == null) {
                    revealed = false
                    return@resolveFreshReceiveAddress
                }
                if (resolved != address) address = resolved
                latestOnWarmed(resolved)
            }
        }
    }

    // The address, once for the page, nothing revealed.
    LaunchedEffect(attempt) {
        if (quantum && address != null) return@LaunchedEffect
        if (quantum) {
            val resolved = viewModel.freshQuantumReceiveSlot()
            if (viewModel.address.value != account) return@LaunchedEffect
            quantumSlot = resolved
            address = resolved?.address
            resolving = false
            return@LaunchedEffect
        }
        val answer = kotlinx.coroutines.CompletableDeferred<String?>()
        viewModel.resolveFreshReceiveAddress(revealing = false) { answer.complete(it) }
        val resolved = answer.await()
        if (viewModel.address.value != account) return@LaunchedEffect
        if (resolved != null) {
            if (resolved != address) address = resolved
            latestOnWarmed(resolved)
        }
        resolving = false
    }
    LaunchedEffect(address) {
        label = address?.let { viewModel.ownAddressLabel(it) }
    }
    // handed out once it has been on screen a moment; leaving it sooner reveals nothing (L9)
    LaunchedEffect(address) {
        if (address == null || revealed) return@LaunchedEffect
        delay(RECEIVE_REVEAL_AFTER_MS)
        reveal()
    }
    ReceiveKaspaQrPage(
        address = address,
        resolving = resolving,
        dismiss = QrPageDismiss.DONE,
        onDismiss = onDismiss,
        addressLabel = label,
        // copied: handed out now (L9)
        onHandedOut = reveal,
        quantum = quantum,
        title = stringResource(if (quantum) R.string.receive_kaspa else R.string.a4ae5_receive_kusdt),
        onRetry = {
            resolving = true
            attempt += 1
        },
    )
}

/**
 * Swap, from the Wallet tab (iOS 5d9bb760 `SwapStartSheet`, owner 2026-12-01): "What do you want to
 * swap?", then the chosen swap slides in within the same sheet, as Send's steps do
 * ([SendAssetChooser]): Kaspa with kUSDT ([SwapStart.SWAP_KUSDT], Trestly on one of your
 * addresses) or Kaspa with Other Cryptos ([SwapStart.SWAP_OTHER], ChangeNOW).
 */
@Composable
private fun SwapStartSheet(onDismiss: () -> Unit) {
    // One swap offered here (by country): it opens straight, with no question (iOS 5d764661, owner 2026-12-15).
    var start by remember { mutableStateOf(swapStartOffered().singleOrNull()) }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = false) { close ->
        // Back closes the sheet (as Swap's cover did); the swap's own steps go back first
        BackHandler(onBack = close)
        SendStepTransition(
            step = start,
            order = { if (it == null) 0 else 1 },
            modifier = Modifier.fillMaxSize(),
        ) { shown ->
            if (shown == null) {
                StepChoiceSheet(
                    title = stringResource(R.string.wallet_swap),
                    question = stringResource(R.string.wallet_swap_question),
                    onCancel = close,
                ) {
                    val offered = swapStartOffered()
                    // each only where its provider may be offered, by country (iOS 5d764661, owner 2026-12-15)
                    if (SwapStart.SWAP_KUSDT in offered) ActionSheetRow(
                        icon = com.kachat.app.ui.screens.tokens.rememberKusdtLogoPainter(),
                        title = stringResource(R.string.wallet_swap_kusdt),
                        subtitle = stringResource(R.string.wallet_swap_kusdt_sub),
                        onClick = { start = SwapStart.SWAP_KUSDT },
                    )
                    // ChangeNOW is mainnet only: on testnet its payout and refund would be kaspatest: addresses, and real
                    // coins could be paid in (iOS 1c54aa68, audit 2026-12-10-5 M2)
                    if (SwapStart.SWAP_OTHER in offered) ActionSheetRow(
                        icon = androidx.compose.ui.res.painterResource(R.drawable.ic_kaspa_logo),
                        title = stringResource(R.string.wallet_swap_other),
                        subtitle = stringResource(R.string.wallet_swap_other_sub),
                        onClick = { start = SwapStart.SWAP_OTHER },
                    )
                }
            } else {
                SwapScreen(start = shown, onDone = close)
            }
        }
    }
}

/** The swaps Swap offers here (iOS 5d764661 `SwapStartSheet.init`): kUSDT where the pool may be offered, Other Cryptos on
 *  mainnet where ChangeNOW may be. Neither anywhere since iOS 62f2b6ae, so Transact has no Swap. */
private fun swapStartOffered(): List<SwapStart> = buildList {
    val availability = com.kachat.app.services.ExchangeAvailability
    if (availability.allows(com.kachat.app.services.ExchangeAvailability.Feature.KUSDT_POOL)) add(SwapStart.SWAP_KUSDT)
    if (!com.kachat.app.util.KaspaNetwork.isTestnet && availability.allows(com.kachat.app.services.ExchangeAvailability.Feature.CHANGE_NOW)) {
        add(SwapStart.SWAP_OTHER)
    }
}

/** Where Buy's sheet went on to (iOS 5d9bb760 `BuyStartSheet.Next`). */
private sealed class BuyNext {
    /** Buy Kaspa with Debit Card, an order still on its way opening on its page. */
    data class Kaspa(val resume: com.kachat.app.services.tokens.CardBuy?) : BuyNext()
    /** Buy kUSDT with Debit Card (kUSDT only: it ends when the kUSDT arrives). */
    data class Kusdt(val resume: com.kachat.app.services.tokens.CardBuy?) : BuyNext()
    /** A paid order's kUSDT arrived: Buy Kaspa with it, Swap's order form. */
    data class Swap(val start: SwapStart) : BuyNext()
}

/**
 * Buy, from the Wallet tab (iOS 5d9bb760 `BuyStartSheet`, owner 2026-12-01): "What do you want to
 * buy?", then the card purchase slides in within the same sheet. Cards only: Buy Kaspa with Debit
 * Card (its order's stage as the subtitle) and Buy kUSDT with Debit Card; crypto moved to Swap. A
 * paid order whose kUSDT arrived goes on to Buy Kaspa with it. On testnet it says card buying is
 * mainnet only.
 */
@Composable
private fun BuyStartSheet(onDismiss: () -> Unit) {
    val tracker = com.kachat.app.ui.screens.tokens.rememberCardBuyTracker()
    val followedBuy by tracker.buy.collectAsState()
    val swapService = hiltViewModel<com.kachat.app.viewmodels.SwapViewModel>().service
    var next by remember { mutableStateOf<BuyNext?>(null) }
    val swapToKaspa: (com.kachat.app.services.tokens.TrestlyTarget, Long) -> Unit = { target, units ->
        swapService.prepareKusdtSell(target, units)
        next = BuyNext.Swap(SwapStart.FORM)
    }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = false) { close ->
        // Back closes the sheet; the purchase's and the swap's own steps go back first
        BackHandler(onBack = close)
        SendStepTransition(
            step = next,
            order = { if (it == null) 0 else 1 },
            modifier = Modifier.fillMaxSize(),
        ) { shown ->
            when (shown) {
                null -> StepChoiceSheet(
                    title = stringResource(R.string.buysell_buy),
                    question = stringResource(R.string.wallet_buy_question),
                    onCancel = close,
                ) {
                    if (DebitCardBuy.isOffered || DebitCardBuy.offersKusdtCard) {
                        if (DebitCardBuy.isOffered) ActionSheetRow(
                            icon = androidx.compose.ui.res.painterResource(R.drawable.ic_kaspa_logo),
                            title = stringResource(R.string.buysell_buy_with_debit_card),
                            // the order's stage under the row of its own kind only (iOS 46bde0ad,
                            // audit 2026-12-01-2 L7)
                            subtitle = DebitCardBuy.kaspaOrderLine(followedBuy)
                                ?: stringResource(R.string.buysell_debit_card_sub),
                            onClick = {
                                DebitCardBuy.open(tracker, openSwap = swapToKaspa, openPage = { next = BuyNext.Kaspa(it) })
                            },
                        )
                        // only where a new order may be started (iOS 0c5a227d `offersKusdtCard`); DebitCardBuy.openKusdtOnly
                        // opens only the followed one otherwise
                        if (DebitCardBuy.offersKusdtCard) ActionSheetRow(
                            icon = com.kachat.app.ui.screens.tokens.rememberKusdtLogoPainter(),
                            title = stringResource(R.string.wallet_buy_kusdt_card),
                            subtitle = DebitCardBuy.kusdtOrderLine(followedBuy)
                                ?: stringResource(R.string.buy7dc_pay_with_debit_card_sub),
                            onClick = { DebitCardBuy.openKusdtOnly(tracker) { next = BuyNext.Kusdt(it) } },
                        )
                    } else {
                        Text(
                            // mainnet: nothing offered in this country (iOS 5d764661 `BuyKaspaSheet`)
                            stringResource(
                                if (com.kachat.app.util.KaspaNetwork.isTestnet) R.string.wallet_card_mainnet_only else R.string.appreview_buying_not_offered,
                            ),
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
                is BuyNext.Kaspa -> BuyKaspaScreen(
                    resume = shown.resume,
                    onClose = close,
                    // the kUSDT landed: Buy Kaspa with it takes the page's place
                    onSwapToKaspa = swapToKaspa,
                )
                is BuyNext.Kusdt -> BuyKaspaScreen(
                    resume = shown.resume,
                    onClose = close,
                    // never offered in kUSDT-only mode (Done ends it)
                    onSwapToKaspa = { _, _ -> close() },
                    kusdtOnly = true,
                )
                is BuyNext.Swap -> SwapScreen(start = shown.start, onDone = close)
            }
        }
    }
}

/** The Kaspa row's total: chatting and spending, or a dash until both are known (a total missing
 *  one of them would read as the whole balance). */
internal fun walletKaspaTotal(chattingSompi: Long?, spendingSompi: Long?): Long? =
    if (chattingSompi != null && spendingSompi != null) chattingSompi + spendingSompi else null

