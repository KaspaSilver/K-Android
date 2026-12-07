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
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.PieChart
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
import com.kachat.app.services.covenants.MoneyRulesRoute
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionMenu
import com.kachat.app.ui.screens.covenants.CovenantCapsule
import com.kachat.app.ui.screens.covenants.KaspaGiftReceive
import com.kachat.app.ui.screens.covenants.quietly
import com.kachat.app.ui.screens.portfolio.PortfolioRoutes
import com.kachat.app.ui.screens.portfolio.WalletPriceCard
import com.kachat.app.ui.screens.portfolio.walletPortfolioValueText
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
import com.kachat.app.viewmodels.WaitingPeriodViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** What Transact's Send, Receive and Request Payment open (iOS bfe9f022
 *  `WalletView.WalletAction`). RECEIVE_CHOICE: Receive's sheet, the QR at once with Fresh Address
 *  and Chatting Address a switch apart (iOS 5d9bb760 `ReceiveSwitcherSheet`, owner 2026-12-01). */
private enum class WalletAction { SEND, RECEIVE_CHOICE, REQUEST }

/** This process, for [SwapStartSaver]: a saved Buy / Sell from another one comes back without
 *  what [SwapService] held for it. */
private val swapStartProcess: String = java.util.UUID.randomUUID().toString()

/** Buy / Sell, saved with the process it was opened in. */
internal fun savedSwapStart(start: SwapStart?, process: String): String = start?.let { "${it.name}@$process" } ?: ""

/** Buy / Sell to reopen from [saved]: each opens from nothing, in any process. (FORM, the kUSDT
 *  sell [SwapService] was prepared with, came back only in its own process; it left with kUSDT,
 *  iOS cf8b57dd, and a saved FORM or SWAP_KUSDT now restores as closed.) */
@Suppress("UNUSED_PARAMETER")
internal fun restoredSwapStart(saved: String, process: String): SwapStart? =
    SwapStart.entries.firstOrNull { it.name == saved.substringBefore('@') }

private val SwapStartSaver = androidx.compose.runtime.saveable.Saver<SwapStart?, String>(
    save = { savedSwapStart(it, swapStartProcess) },
    restore = { restoredSwapStart(it, swapStartProcess) },
)

/**
 * The Wallet tab (iOS 5b7c772c `WalletView`, laid out as KaPay's Wallet tab): everything this
 * account holds and what you can do with it. Since iOS a512e744 (owner 2026-12-02): Kaspa's price
 * chart up top, then the Kaspa row ([WalletAssetsRow], opening Manage Addresses since iOS cf8b57dd;
 * Assets with kUSDT before); Backup Hygiene when due; then Portfolio, Cold Storage, Your Usernames and
 * Buy/Sell History and Covenants as squares, three across (iOS bbb15042; Kaspa Gifts' square gone since iOS cbf88b2d). Send, Receive, Request Payment, Swap and Buy rise out of
 * the Transact pill at the bottom center. Own-address receipts that name no one address land here
 * (MainShell), and so does an old "Received kUSDT" notification (iOS cf8b57dd).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletScreen(
    viewModel: WalletViewModel,
    navController: NavController,
    chatViewModel: ChatViewModel = hiltViewModel(),
    priceViewModel: KasPriceViewModel = hiltViewModel(),
    /** The price card's and the Portfolio square's; the charts and Portfolio pushed from here share it. */
    portfolioViewModel: PortfolioViewModel = hiltViewModel(),
    /** The Cold Storage square's count; Cold Storage pushed from here shares it. */
    coldStorageViewModel: ColdStorageViewModel = hiltViewModel(),
    /** The Covenants square's figure (iOS bbb15042). */
    waitingPeriodViewModel: WaitingPeriodViewModel = hiltViewModel(),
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
    /** Buy/Sell History (iOS 824a30bb `swapCover`): the swap screens, full screen, opening where
     *  this says. An item, not a flag beside a separate start. */
    var swapStart by rememberSaveable(stateSaver = SwapStartSaver) { mutableStateOf<SwapStart?>(null) }
    /** Buy: Buy Kaspa with Crypto (ChangeNOW), in a sheet (iOS cf8b57dd `showBuy`; the debit card
     *  purchases before). */
    var showBuy by remember { mutableStateOf(false) }
    /** Swap: Kaspa with other cryptos (ChangeNOW), in a sheet (iOS cf8b57dd `showSwap`; kUSDT or
     *  Other Cryptos asked first before). */
    var showSwap by remember { mutableStateOf(false) }
    // Buy/Sell History's count (iOS 5d9bb760 `SwapHistoryCountText`): the service's history is
    // state, reloaded on an account switch and on every change.
    val swapService = hiltViewModel<com.kachat.app.viewmodels.SwapViewModel>().service
    /** The pull's address sweep is still going (it runs on after the spinner ends). */
    val isScanningAddresses by viewModel.isScanningAddresses.collectAsState()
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
    // (A tapped "Received kUSDT" notification opened Manage kUSDT here until kUSDT left: it opens
    // just this tab now, iOS cf8b57dd.)

    // A covenant's notification, tapped (iOS bbb15042 `takeRulesRoute`): Covenants, once the tab is on
    // screen and whatever was open on it has gone (audit 2026-12-04 L29). The shell has closed what was
    // pushed here.
    val pendingRules by MoneyRulesRoute.pending.collectAsState()
    LaunchedEffect(pendingRules) {
        if (!pendingRules) return@LaunchedEffect
        delay(400L)
        val wasPushed = showNotifications
        showNotifications = false
        if (wasPushed) delay(500L)
        // nothing waits after this: taking the route ends this effect
        if (MoneyRulesRoute.pending.compareAndSet(true, false)) {
            navController.navigate(WalletRoutes.COVENANTS) { launchSingleTop = true }
        }
    }
    // A gift or invite of yours opened (its notification or bell row): Kaspa Gifts; a gift request: Gift Requests (iOS
    // b4ca4a7b `takeGiftsRoute`, `takeGiftRequestRoute`). The same way: the shell has closed what was pushed here, and what
    // this screen shows itself makes room (audit 2026-12-05-2 L9 `clearPushed`).
    val pendingGifts by com.kachat.app.services.covenants.GiftsRoute.pending.collectAsState()
    val pendingGiftRequests by com.kachat.app.services.covenants.GiftRequestRoute.pending.collectAsState()
    LaunchedEffect(pendingGifts, pendingGiftRequests) {
        if (!pendingGifts && !pendingGiftRequests) return@LaunchedEffect
        delay(400L)
        val wasPushed = showNotifications
        showNotifications = false
        if (wasPushed) delay(500L)
        // nothing waits after this: taking the route ends this effect. Both taken in one pass, Gift Requests over
        // Kaspa Gifts: taken one at a time, the second's pop in the shell closed the first's screen (audit 2026-12-07 L31).
        val gifts = com.kachat.app.services.covenants.GiftsRoute.pending.compareAndSet(true, false)
        val requests = com.kachat.app.services.covenants.GiftRequestRoute.pending.compareAndSet(true, false)
        for (route in WalletRoutes.giftRoutesToOpen(gifts = gifts, requests = requests)) {
            navController.navigate(route) { launchSingleTop = true }
        }
    }

    // Pull to refresh (iOS 5b7c772c `scanAndRefresh`, audit #18): the balances are read first and
    // the spinner ends there; then every address is scanned for what it holds (Kaspa's Discover;
    // kUSDT's beside it until iOS cf8b57dd), shown under the Kaspa row, and the balances read again.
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
        }
    }

    // What the Kaspa row is worth keeps to the price card's price, and is fetched again when it's old.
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

    // Under Covenants: what's under a rule, else how many there are (iOS bbb15042 `MoneyRulesText`). The Kaspa Gifts
    // square and its figure are gone (iOS cbf88b2d).
    val ruledSompi by waitingPeriodViewModel.manager.totalSompi.collectAsState()
    val ruleWaits by waitingPeriodViewModel.manager.waits.collectAsState()
    LaunchedEffect(address) {
        if (address == null) return@LaunchedEffect
        launch { quietly { waitingPeriodViewModel.manager.run() } }
    }

    // Notifications (Kaspa received), for the Notifications page.
    val notifCenterVm: com.kachat.app.viewmodels.NotificationCenterViewModel = hiltViewModel()

    val haptic = com.kachat.app.util.rememberHaptics()
    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // The page runs on under the dock; its scroll ends with room to clear it.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MainPageHeader(
                title = stringResource(R.string.wallet_title),
                balanceLabel = { BalanceLabelRow(knownChattingSompi?.let { KaspaUnit.amount(it) } ?: "-- ${KaspaUnit.symbol}") },
                // No backup strip: it's on Profile only (iOS 518fdc8c, owner 2026-11-23).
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
                    // Kaspa, everything held: opens Manage Addresses (iOS cf8b57dd; Assets with kUSDT before)
                    WalletAssetsRow(
                        kaspaSompi = walletKaspaTotal(knownChattingSompi, spendingTotalSompi),
                        priceViewModel = priceViewModel,
                        onOpen = { navController.navigate("manage_addresses") },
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
                    // Portfolio, Cold Storage, Your Usernames, Buy/Sell History and Covenants as
                    // squares, three across (iOS bbb15042 `squares`, owner 2026-12-03, so that all of Wallet
                    // fits the screen; two across before). Portfolio and Cold Storage left Kaspa Hub for here.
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
                            )
                            WalletSquare(
                                title = stringResource(R.string.cold_storage),
                                icon = com.kachat.app.ui.theme.IosSymbols.LockShield,
                                detail = "$coldStorageCount",
                                onClick = { navController.navigate(WalletRoutes.COLD_STORAGE) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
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
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            WalletSquare(
                                title = stringResource(R.string.buysell_history),
                                icon = Icons.Filled.History,
                                detail = "${swapService.history.size}",
                                onClick = { swapStart = SwapStart.HISTORY },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            // the Referral Link is on Profile, under the banner (iOS cbf88b2d, owner 2026-12-06: no
                            // Kaspa Gifts square)
                            WalletSquare(
                                title = stringResource(R.string.covuibb_covenants),
                                icon = Icons.Filled.HourglassEmpty,
                                detail = if (ruledSompi > 0L) "${KaspaUnit.plain(ruledSompi)} ${KaspaUnit.symbol}"
                                    else if (com.kachat.app.services.covenants.WaitingPeriodManager.IS_COMING_SOON) stringResource(R.string.coming_soon)
                                    else "${ruleWaits.size}",
                                onClick = { navController.navigate(WalletRoutes.COVENANTS) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                            // the grid's third column, empty: the squares stay a third wide
                            Spacer(Modifier.weight(1f))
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
    // card before). Swap and Buy are ChangeNOW's: Kaspa with another coin either way round, and Buy
    // Kaspa with Crypto (iOS cf8b57dd; kUSDT and the debit card before).
    if (address != null) {
        FloatingActionMenu(
            label = stringResource(R.string.actions),
            items = listOf(
                FloatingActionItem(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward) { action = WalletAction.SEND },
                FloatingActionItem(stringResource(R.string.wallet_receive), Icons.Filled.ArrowDownward) { action = WalletAction.RECEIVE_CHOICE },
                FloatingActionItem(stringResource(R.string.pr_request_payment), Icons.Outlined.Description) { action = WalletAction.REQUEST },
                FloatingActionItem(stringResource(R.string.wallet_swap), Icons.Filled.SwapHoriz) { showSwap = true },
                FloatingActionItem(stringResource(R.string.buysell_buy), Icons.Filled.ShoppingCart) { showBuy = true },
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
    SwapCover(start = swapStart, onDismiss = { swapStart = null })
    // Buy and Swap: ChangeNOW, each in a full-height sheet (iOS cf8b57dd). Closed, an exchange still
    // being made only files itself (SwapScreen lets it go, audit 2026-12-01-2 M2).
    if (showBuy) {
        SwapSheet(start = SwapStart.BUY, onDismiss = { showBuy = false })
    }
    if (showSwap) {
        SwapSheet(start = SwapStart.SWAP, onDismiss = { showSwap = false })
    }
    when (action) {
        // "What are you sending?" first: Kaspa or a gift (iOS cf8b57dd SendAssetChooser).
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
                    stringResource(R.string.covuibb_receive_kaspa_gift), Icons.Filled.CardGiftcard, isFilled = false,
                    modifier = Modifier.fillMaxWidth(), height = 50.dp,
                ) { receivesGift = true }
            }
            SheetPinnedCapsuleButton(stringResource(R.string.done), onClick = close, onQrScreen = true)
        }
        }
    }
}

/**
 * Buy or Swap, from the Wallet tab (iOS cf8b57dd `.sheet { SwapView(start:) }`): ChangeNOW's, in a
 * full-height sheet. [SwapStart.BUY] is Buy Kaspa with Crypto, [SwapStart.SWAP] Kaspa with another
 * coin either way round. (Each asked kUSDT, Other Cryptos or the debit card first before Trestly
 * closed: `SwapStartSheet`, `BuyStartSheet`.)
 */
@Composable
private fun SwapSheet(start: SwapStart, onDismiss: () -> Unit) {
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = false) { close ->
        // Back closes the sheet (as Swap's cover did); the swap's own steps go back first
        BackHandler(onBack = close)
        SwapScreen(start = start, onDone = close)
    }
}

/** The Kaspa row's total: chatting and spending, or a dash until both are known (a total missing
 *  one of them would read as the whole balance). */
internal fun walletKaspaTotal(chattingSompi: Long?, spendingSompi: Long?): Long? =
    if (chattingSompi != null && spendingSompi != null) chattingSompi + spendingSompi else null

