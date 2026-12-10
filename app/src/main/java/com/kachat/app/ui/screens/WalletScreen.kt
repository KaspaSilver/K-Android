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
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PieChart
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

/** What Transact's Send, Receive and Request Payment open (iOS bfe9f022
 *  `WalletView.WalletAction`). RECEIVE_CHOICE: Receive's sheet, the QR at once with Fresh Address
 *  and Chatting Address a switch apart (iOS 5d9bb760 `ReceiveSwitcherSheet`, owner 2026-12-01). */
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
    val backupConfirmedAt by viewModel.accountBackupStatus.confirmedAt.collectAsState()
    val backupPendingAddresses by viewModel.accountBackupStatus.pendingAddresses.collectAsState()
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
    val pendingGiftRequests by com.kachat.app.services.covenants.GiftRequestRoute.pending.collectAsState()
    LaunchedEffect(pendingGiftRequests) {
        if (!pendingGiftRequests) return@LaunchedEffect
        delay(400L)
        val wasPushed = showNotifications || openToken != null
        showNotifications = false
        openToken = null
        if (wasPushed) delay(500L)
        // nothing waits after this: taking the route ends this effect
        val gifts = false
        val requests = com.kachat.app.services.covenants.GiftRequestRoute.pending.compareAndSet(true, false)
        for (route in WalletRoutes.giftRoutesToOpen(gifts = gifts, requests = requests)) {
            navController.navigate(route) { launchSingleTop = true }
        }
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
    val waitingSompi by waitingPeriodViewModel.manager.totalSompi.collectAsState()
    LaunchedEffect(address) {
        if (address == null) return@LaunchedEffect
        com.kachat.app.ui.screens.covenants.quietly { waitingPeriodViewModel.manager.run() }
    }
    val covenantsHeldSompi = remember(givenGifts, giftStates, waitingSompi) {
        CovenantsHeld.sompi(com.kachat.app.services.covenants.KaspaGiftManager.lockedSompi(givenGifts, giftStates), waitingSompi)
    }

    // Notifications (Kaspa and kUSDT received), for the Notifications page.
    val notifCenterVm: com.kachat.app.viewmodels.NotificationCenterViewModel = hiltViewModel()

    val haptic = com.kachat.app.util.rememberHaptics()
    // Wallet's eye (iOS 217f59ed `WalletPrivacy`): kept across launches, apart from Portfolio's own.
    val walletValuesHidden by portfolioViewModel.walletValuesHidden.collectAsState()
    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // The page runs on under the dock; its scroll ends with room to clear it.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MainPageHeader(
                title = stringResource(R.string.wallet_title),
                balanceLabel = {
                    BalanceLabelRow(
                        if (walletValuesHidden) com.kachat.app.ui.screens.portfolio.MASKED_AMOUNT
                        else knownChattingSompi?.let { KaspaUnit.amount(it) } ?: "-- ${KaspaUnit.symbol}"
                    )
                },
                // No backup strip: it's on Profile only (iOS 518fdc8c, owner 2026-11-23).
                // The eye hides every amount on this screen but Kaspa's price (iOS 217f59ed, owner 2026-12-09).
                actions = {
                    ToolbarIconButton(
                        if (walletValuesHidden) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (walletValuesHidden) stringResource(R.string.shell54_show_amounts) else stringResource(R.string.shell54_hide_amounts),
                        onClick = {
                            haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            portfolioViewModel.toggleWalletValuesHidden()
                        },
                    )
                },
                // Buy/Sell History, at the top left (iOS 63daa3ed, owner 2026-12-10; a square before, which is Covenants now)
                leadingActions = {
                    ToolbarIconButton(
                        Icons.Filled.History,
                        contentDescription = stringResource(R.string.buysell_history),
                        onClick = {
                            haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            swapStart = SwapStart.HISTORY
                        },
                    )
                },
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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        // room to scroll the last square clear of Transact
                        .padding(top = 8.dp, bottom = 88.dp + dockInset),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // One of your .kachat names expired and is in grace: renew it in time (at the
                    // top of the Wallet tab, as KaPay has it; iOS 428a797b). Draws nothing otherwise.
                    KachatExpiredNamesBanner(walletAddress = current)
                    // Kaspa's price (iOS a512e744, owner 2026-12-02)
                    WalletPriceCard(portfolioViewModel) { navController.navigate(PortfolioRoutes.PRICE_CHART) }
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
                    if (remember(current, backupConfirmedAt, backupPendingAddresses) { viewModel.accountBackupStatus.isHygieneDue(current) }) {
                        BackupHygieneCard { navController.navigate("backup_hygiene") }
                    }
                    // Testnet only: free TN10 coins for the chatting address, from the official faucet.
                    if (KaspaNetwork.isTestnet) {
                        TestnetFaucetClaimButton(
                            address = current,
                            balanceSompi = { viewModel.balanceSompi.value },
                            refreshBalance = { viewModel.refreshBalanceAndAwait() },
                        )
                    }
                    // Portfolio, Cold Storage, Your Usernames and Covenants as squares, two across (iOS 63daa3ed
                    // `squares`, owner 2026-12-10: Covenants back from Kaspa Hub in Buy/Sell History's place, which is the
                    // clock at the top left now). Portfolio and Cold Storage left Kaspa Hub for here.
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WalletSquare(
                                title = stringResource(R.string.portfolio),
                                icon = Icons.Outlined.PieChart,
                                detail = walletPortfolioValueText(portfolioViewModel),
                                onClick = { navController.navigate(WalletRoutes.PORTFOLIO) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                tint = WalletSquareTint.PORTFOLIO,
                            )
                            WalletSquare(
                                title = stringResource(R.string.cold_storage),
                                icon = com.kachat.app.ui.theme.IosSymbols.LockShield,
                                detail = "$coldStorageCount",
                                onClick = { navController.navigate(WalletRoutes.COLD_STORAGE) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                tint = WalletSquareTint.COLD_STORAGE,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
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
                            )
                        }
                    }
                    // Notifications are behind Profile's bell since iOS 148a5331, with KaPost's.
                }
            }
            PullToRefreshContainer(state = pullRefreshState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }

    // Send, Receive, Request Payment, Swap and Buy, out of one pill at the bottom center (iOS
    // a512e744 `actionsMenu`, owner 2026-12-02; a row of four round buttons and a Request Payment
    // card before). Swap is kUSDT or other cryptos, either way round; Buy is by debit card, Kaspa or
    // kUSDT.
    if (address != null) {
        FloatingActionMenu(
            label = stringResource(R.string.actions),
            items = listOf(
                FloatingActionItem(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward) { action = WalletAction.SEND },
                FloatingActionItem(stringResource(R.string.wallet_receive), Icons.Filled.ArrowDownward) { action = WalletAction.RECEIVE_CHOICE },
                FloatingActionItem(stringResource(R.string.pr_request_payment), Icons.Outlined.Description) { action = WalletAction.REQUEST },
                FloatingActionItem(stringResource(R.string.wallet_swap), Icons.Filled.SwapHoriz) { showSwapStart = true },
                FloatingActionItem(stringResource(R.string.a51wallet_buy_with_debit_card), Icons.Filled.CreditCard) { showBuyStart = true },
            ),
            icon = Icons.Filled.SwapVert,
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
        // Receive (iOS 5d9bb760 `ReceiveSwitcherSheet`, owner 2026-12-01): the QR at once, a fresh
        // address first, Fresh Address and Chatting Address a switch apart.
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

/** Which address Wallet's Receive sheet shows (iOS 5d9bb760 `ReceiveSwitcherSheet.Page`). */
private enum class ReceivePage { FRESH, CHATTING }

/** How long Receive's fresh address is on screen before it counts as handed out (iOS 46bde0ad
 *  `revealAfterNanoseconds`, audit 2026-12-01-2 L9). */
private const val RECEIVE_REVEAL_AFTER_MS = 1_000L

/**
 * Receive, from the Wallet tab (iOS 5d9bb760 `ReceiveSwitcherSheet`, owner 2026-12-01): the QR
 * right away instead of a choice first. A fresh address shows first; two buttons switch between
 * Fresh Address (left) and the Chatting Address (right), as Send's From step has them, with no
 * cycle button. Done at the bottom, as Send's first step has Cancel. One screen where it fits
 * ([LocalReceiveFitsScreen]: no title row, the QR shrinks to the space left), else it scrolls.
 *
 * The fresh address is worked out once for the sheet (iOS 46bde0ad, audit 2026-12-01-2 D5:
 * switching the buttons asked again), from the one the Wallet tab warmed ([warmedAddress], the
 * Receive pointer, reused while unpaid). It's revealed (watched for payments, kept off Manage
 * Addresses until something lands) only once it's really handed out: on screen for a second, or
 * copied (L9: every open revealed one, even to show the Chatting Address). An account whose
 * spending keys can't be derived here (no words on this phone) shows only the Chatting Address,
 * without the two buttons (D1: Fresh Address could only say it was unlocking).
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
    var page by remember { mutableStateOf(ReceivePage.FRESH) }
    /** Null until checked as the sheet opens; a warmed address already says yes. */
    var keysAvailable by remember { mutableStateOf<Boolean?>(if (warmedAddress != null) true else null) }
    var freshAddress by remember { mutableStateOf(warmedAddress) }
    var freshResolving by remember { mutableStateOf(warmedAddress == null) }
    var revealed by remember { mutableStateOf(false) }
    /** "Address #4": the fresh address's name, under Receive Kaspa's title. */
    var freshLabel by remember { mutableStateOf<String?>(null) }
    val offersFresh = keysAvailable != false
    val latestOnWarmed by rememberUpdatedState(onWarmed)
    /** The account the sheet opened on: answers for another one are dropped. */
    val account = remember { chattingAddress }
    /** Receive Kaspa Gift, tapped: the camera takes the sheet over (iOS bbb15042). */
    var receivesGift by remember { mutableStateOf(false) }
    /** A gift is being opened: the sheet stays. */
    var opensGift by remember { mutableStateOf(false) }

    // Reveals the fresh address shown, once: watched for payments, off Manage Addresses until
    // something lands (resolveFreshReceiveAddress(revealing = true), the same rules as before).
    val revealFresh: () -> Unit = reveal@{
        if (revealed || freshAddress == null) return@reveal
        revealed = true
        viewModel.resolveFreshReceiveAddress(revealing = true) { resolved ->
            if (resolved == null || viewModel.address.value != account) return@resolveFreshReceiveAddress
            if (resolved != freshAddress) freshAddress = resolved
            latestOnWarmed(resolved)
        }
    }

    LaunchedEffect(Unit) {
        // Whether this account's spending addresses can be worked out here: the warmed address
        // says so at once, else one derivation (cached after the first). D1.
        if (keysAvailable == null) {
            val available = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { viewModel.spendingAddressAt(0) != null }
            keysAvailable = available
            if (!available) {
                page = ReceivePage.CHATTING
                freshResolving = false
                return@LaunchedEffect
            }
        }
        // The fresh address, once for the sheet: the warmed one at once, then confirmed without
        // revealing anything. It changes only if the warmed one went stale (a QR must not change
        // under a pointed camera for any lesser reason).
        val answer = kotlinx.coroutines.CompletableDeferred<String?>()
        viewModel.resolveFreshReceiveAddress(revealing = false) { answer.complete(it) }
        val resolved = answer.await()
        if (viewModel.address.value != account) return@LaunchedEffect
        if (resolved != null) {
            if (resolved != freshAddress) freshAddress = resolved
            latestOnWarmed(resolved)
        } else if (freshAddress == null) {
            // nothing can be derived: only the Chatting Address (D1)
            keysAvailable = false
            page = ReceivePage.CHATTING
        }
        freshResolving = false
    }
    LaunchedEffect(freshAddress) {
        freshLabel = freshAddress?.let { viewModel.ownAddressLabel(it) }
    }
    // handed out once it has been on screen a moment; leaving it sooner reveals nothing (L9)
    LaunchedEffect(page, freshAddress, offersFresh, receivesGift) {
        if (receivesGift || page != ReceivePage.FRESH || !offersFresh || freshAddress == null || revealed) return@LaunchedEffect
        delay(RECEIVE_REVEAL_AFTER_MS)
        revealFresh()
    }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = !opensGift, qrScreen = true) { close ->
        BackHandler(onBack = close)
        SendStepTransition(step = receivesGift, order = { if (it) 1 else 0 }, modifier = Modifier.fillMaxSize()) { gift ->
        if (gift) {
            KaspaGiftReceive(viewModel, onClose = close, onBusyChange = { opensGift = it })
        } else Column(Modifier.fillMaxSize().background(qrScreenBackground())) {
            SendStepHeader(stringResource(R.string.wallet_receive))
            // two buttons, Fresh Address on the left (owner, 2026-12-01), as Send's From step;
            // none without spending keys (D1)
            if (offersFresh) Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SelectablePill(
                    title = stringResource(R.string.pr_fresh_address),
                    selected = page == ReceivePage.FRESH,
                    modifier = Modifier.weight(1f),
                ) { page = ReceivePage.FRESH }
                SelectablePill(
                    title = stringResource(R.string.chatting_address),
                    selected = page == ReceivePage.CHATTING,
                    modifier = Modifier.weight(1f),
                ) { page = ReceivePage.CHATTING }
            }
            androidx.compose.animation.Crossfade(
                targetState = page,
                animationSpec = androidx.compose.animation.core.tween(200),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "receivePage",
            ) { shown ->
                // one screen, no scrolling where it fits (owner, 2026-12-01): the QR shrinks to fit
                CompositionLocalProvider(LocalReceiveFitsScreen provides true) {
                    if (shown == ReceivePage.FRESH && offersFresh) {
                        ReceiveKaspaQrPage(
                            address = freshAddress,
                            resolving = freshResolving,
                            dismiss = QrPageDismiss.DONE,
                            onDismiss = close,
                            addressLabel = freshLabel,
                            // copied: handed out now (L9)
                            onHandedOut = revealFresh,
                        )
                    } else if (chattingAddress != null) {
                        ChattingAddressQrPage(
                            address = chattingAddress,
                            balanceSompi = chattingSompi,
                            dismiss = QrPageDismiss.DONE,
                            onDismiss = close,
                        )
                    }
                }
            }
            Box(Modifier.padding(horizontal = 20.dp).padding(top = 8.dp)) {
                CovenantCapsule(
                    stringResource(R.string.covuibb_receive_kaspa_gift), com.kachat.app.ui.theme.IosSymbols.GiftFill, isFilled = false,
                    modifier = Modifier.fillMaxWidth(), height = 50.dp,
                ) { receivesGift = true }
            }
            SheetPinnedCapsuleButton(stringResource(R.string.done), onClick = close, onQrScreen = true)
        }
        }
    }
}

/**
 * Swap, from the Wallet tab (iOS 5d9bb760 `SwapStartSheet`, owner 2026-12-01): "What do you want to
 * swap?", then the chosen swap slides in within the same sheet, as Send's steps do
 * ([SendAssetChooser]): Kaspa with kUSDT ([SwapStart.SWAP_KUSDT], Trestly on one of your
 * addresses) or Kaspa with Other Cryptos ([SwapStart.SWAP_OTHER], ChangeNOW).
 */
@Composable
private fun SwapStartSheet(onDismiss: () -> Unit) {
    var start by remember { mutableStateOf<SwapStart?>(null) }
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
                    ActionSheetRow(
                        icon = com.kachat.app.ui.screens.tokens.rememberKusdtLogoPainter(),
                        title = stringResource(R.string.wallet_swap_kusdt),
                        subtitle = stringResource(R.string.wallet_swap_kusdt_sub),
                        onClick = { start = SwapStart.SWAP_KUSDT },
                    )
                    ActionSheetRow(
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
                    if (DebitCardBuy.isOffered) {
                        ActionSheetRow(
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
                        ActionSheetRow(
                            icon = com.kachat.app.ui.screens.tokens.rememberKusdtLogoPainter(),
                            title = stringResource(R.string.wallet_buy_kusdt_card),
                            subtitle = DebitCardBuy.kusdtOrderLine(followedBuy)
                                ?: stringResource(R.string.buy7dc_pay_with_debit_card_sub),
                            onClick = { DebitCardBuy.openKusdtOnly(tracker) { next = BuyNext.Kusdt(it) } },
                        )
                    } else {
                        Text(
                            stringResource(R.string.wallet_card_mainnet_only),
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

