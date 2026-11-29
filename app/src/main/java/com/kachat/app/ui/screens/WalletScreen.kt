package com.kachat.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Forum
import com.kachat.app.ui.theme.iosGlass
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.kachat.app.R
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.screens.tokens.BuyKaspaSheet
import com.kachat.app.ui.screens.tokens.DebitCardBuyOffer
import com.kachat.app.ui.screens.tokens.SendAssetChooser
import com.kachat.app.ui.screens.tokens.SwapCover
import com.kachat.app.ui.screens.tokens.SwapStart
import com.kachat.app.ui.screens.tokens.TokenManageScreen
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.formatFiatAmount
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.viewmodels.KasPriceViewModel
import com.kachat.app.viewmodels.TokenViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** What Wallet's Send and Receive buttons and its Request Payment card open (iOS bfe9f022
 *  `WalletView.WalletAction`). RECEIVE_CHOICE: Receive's half sheet first, Chatting Address or
 *  Fresh Address (iOS 09c9e601, owner 2026-11-28), then RECEIVE_CHATTING or RECEIVE (the fresh
 *  one). */
private enum class WalletAction { SEND, RECEIVE, RECEIVE_CHOICE, RECEIVE_CHATTING, REQUEST }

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

/**
 * The Wallet tab (iOS 5b7c772c `WalletView`, laid out as KaPay's Wallet tab): everything this
 * account holds and what you can do with it. The balance list up top (iOS 09c9e601: a row per
 * asset, Kaspa and kUSDT); Send, Receive, Buy and Sell under it (iOS 824a30bb); Backup Hygiene
 * when due; then Request Payment, Your Usernames and Buy/Sell History as cards (the Chatting
 * Address card is gone since iOS 09c9e601: Receive offers it).
 * Manage Addresses opens from the list's Kaspa row, Manage kUSDT from its kUSDT row. Own-address
 * receipts that name no one address land here (MainShell), and a "Received kUSDT" notification
 * opens Manage kUSDT ([WalletViewModel.pendingTokenRoute]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WalletScreen(
    viewModel: WalletViewModel,
    navController: NavController,
    chatViewModel: ChatViewModel = hiltViewModel(),
    priceViewModel: KasPriceViewModel = hiltViewModel(),
    tokenViewModel: TokenViewModel = hiltViewModel(),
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
    /** A token's row of the balance list, tapped: Manage kUSDT (`TokenManageView`), pushed. */
    var openToken by remember { mutableStateOf<WalletToken?>(null) }
    /** Buy / Sell (iOS 824a30bb `swapCover`, owner 2026-11-26): the agreements the first time,
     *  then the swap screens, full screen, opening where this says. An item, not a flag beside a
     *  separate start, so Buy/Sell History never opens on Buy. FORM isn't kept past a recreated
     *  process: the kUSDT sell it was prepared with lived only in [SwapService] ([SwapStartSaver]). */
    var swapStart by rememberSaveable(stateSaver = SwapStartSaver) { mutableStateOf<SwapStart?>(null) }
    /** The Buy button's half sheet (iOS `BuyKaspaSheet`): Buy Kaspa with Crypto or with Debit Card
     *  (mainnet; elsewhere Buy goes straight to crypto). */
    var showBuyChoice by remember { mutableStateOf(false) }
    /** Buy Kaspa with Debit Card (iOS `buyKaspaCover`), full screen; [buyKaspaResume] is an order
     *  still on its way, which opens on its page. */
    var showBuyKaspa by remember { mutableStateOf(false) }
    var buyKaspaResume by remember { mutableStateOf<com.kachat.app.services.tokens.CardBuy?>(null) }
    val cardBuyTracker = com.kachat.app.ui.screens.tokens.rememberCardBuyTracker()
    val followedCardBuy by cardBuyTracker.buy.collectAsState()
    // The Wallet tab keeps the order followed (iOS `.task(id: currentWallet)` ensurePolling).
    LaunchedEffect(address) { cardBuyTracker.ensurePolling() }
    val swapService = hiltViewModel<com.kachat.app.viewmodels.SwapViewModel>().service
    val openSwapForm: (com.kachat.app.services.tokens.TrestlyTarget, Long) -> Unit = { target, units ->
        swapService.prepareKusdtSell(target, units)
        swapStart = SwapStart.FORM
    }
    val openDebitCardBuy: () -> Unit = {
        com.kachat.app.ui.screens.tokens.DebitCardBuy.open(cardBuyTracker, openSwap = openSwapForm, openPage = { resume ->
            buyKaspaResume = resume
            showBuyKaspa = true
        })
    }
    /** The pull's address sweep is still going (it runs on after the spinner ends). */
    val isScanningAddresses by viewModel.isScanningAddresses.collectAsState()
    val tokens = tokenViewModel.wallet.tokens
    // Receive's fresh address: decided before the tap, so Receive opens on a code rather than a
    // spinner, and re-confirmed when the page comes up (shown now: it goes on the Manage Addresses
    // list and is watched for payments). A QR must not change under a pointed camera for any
    // lesser reason, so it isn't cleared first.
    var receiveAddress by remember(address) { mutableStateOf<String?>(null) }
    var receiveResolving by remember(address) { mutableStateOf(true) }
    /** "Address #4": the receive address's name, under Receive Kaspa's title. */
    var receiveLabel by remember(address) { mutableStateOf<String?>(null) }

    LaunchedEffect(address) {
        viewModel.resolveFreshReceiveAddress(revealing = false) { resolved ->
            receiveAddress = resolved
            receiveResolving = false
        }
        // The network part at most every 30 s: switching tabs back and forth would start these
        // requests each time. Arriving funds still refresh at once, below.
        if (viewModel.claimWalletAppearRefresh()) {
            viewModel.refreshBalance()
            viewModel.refreshSpendingAddress()
        }
    }
    LaunchedEffect(action) {
        if (action == WalletAction.RECEIVE) {
            if (receiveAddress == null) receiveResolving = true
            viewModel.resolveFreshReceiveAddress(revealing = true) { resolved ->
                receiveAddress = resolved
                receiveResolving = false
            }
        }
    }
    LaunchedEffect(receiveAddress) {
        receiveLabel = receiveAddress?.let { viewModel.ownAddressLabel(it) }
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

    // Pull to refresh (iOS 5b7c772c `scanAndRefresh`, audit #18): the balances are read first and
    // the spinner ends there; then every address is scanned for what it holds (Kaspa's Discover
    // and kUSDT's, side by side), shown under the balance card, and the balances read again.
    val pullRefreshState = rememberPullToRefreshState()
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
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

    // The Your Usernames card's count: the account's .kachat names (in grace included, lapsed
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

    // Notifications (Kaspa and kUSDT received), for the Notifications page.
    val notifCenterVm: com.kachat.app.viewmodels.NotificationCenterViewModel = hiltViewModel()

    val haptic = com.kachat.app.util.rememberHaptics()
    val dockInset = LocalDockInset.current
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
                        .padding(top = 8.dp, bottom = 16.dp + dockInset),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // One of your .kachat names expired and is in grace: renew it in time (at the
                    // top of the Wallet tab, as KaPay has it; iOS 428a797b). Draws nothing otherwise.
                    KachatExpiredNamesBanner(walletAddress = current)
                    // What the account holds, one row per asset (iOS 09c9e601 `balanceList`, owner
                    // 2026-11-28: a list, so kUSDT is easy to find, in place of cards swiped
                    // between): Kaspa with its total (chatting and spending), opening Manage
                    // Addresses, then each token with its total, opening its screen.
                    WalletBalanceList(
                        chattingSompi = knownChattingSompi,
                        spendingSompi = spendingTotalSompi,
                        tokens = tokens,
                        priceViewModel = priceViewModel,
                        tokenViewModel = tokenViewModel,
                        onKaspa = { navController.navigate("manage_addresses") },
                        onToken = { openToken = it },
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        WalletActionButton(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward, Modifier.weight(1f)) { action = WalletAction.SEND }
                        WalletActionButton(stringResource(R.string.wallet_receive), Icons.Filled.ArrowDownward, Modifier.weight(1f)) { action = WalletAction.RECEIVE_CHOICE }
                        // Buy and Sell, each its own button (iOS 824a30bb, SF Symbols "plus" / "minus");
                        // Request is a card below
                        WalletActionButton(stringResource(R.string.buysell_buy), Icons.Filled.Add, Modifier.weight(1f)) {
                            showBuyChoice = true // the sheet on every network: Buy kUSDT is offered on testnet too (iOS 09c9e601)
                        }
                        WalletActionButton(stringResource(R.string.buysell_sell), Icons.Filled.Remove, Modifier.weight(1f)) { swapStart = SwapStart.SELL }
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
                    // the Chatting Address card is gone (iOS 09c9e601): Receive offers it
                    // Request moved off the button row into the list (iOS 824a30bb, "doc.text")
                    WalletLinkCard(
                        label = stringResource(R.string.pr_request_payment),
                        icon = Icons.Outlined.Description,
                        onClick = { action = WalletAction.REQUEST },
                    )
                    // Your Usernames (iOS 518fdc8c YourDomainsCard), as KaPay's Wallet tab has it.
                    WalletLinkCard(
                        label = stringResource(R.string.names54_your_usernames),
                        icon = Icons.Filled.AlternateEmail,
                        onClick = { navController.navigate("kns_domains") },
                        trailing = {
                            // one of them expired and is in grace (iOS b49a021d, owner 2026-11-27)
                            if (expiredNames.isNotEmpty()) {
                                KachatExpiredCountPill(expiredNames.size)
                                Spacer(Modifier.width(8.dp))
                            }
                            WalletCardCount("$domainsCount")
                        },
                    )
                    // iOS 824a30bb, "clock.arrow.circlepath"
                    WalletLinkCard(
                        label = stringResource(R.string.buysell_history),
                        icon = Icons.Filled.History,
                        onClick = { swapStart = SwapStart.HISTORY },
                    )
                    // Notifications are behind Profile's bell since iOS 148a5331, with KaPost's.
                }
            }
            PullToRefreshContainer(state = pullRefreshState, modifier = Modifier.align(Alignment.TopCenter))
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
    // Manage kUSDT, pushed from its row of the balance list. Kept while it slides away.
    var shownToken by remember { mutableStateOf<WalletToken?>(null) }
    if (openToken != null) shownToken = openToken
    PushedQrPage(visible = openToken != null, white = false, onBack = { openToken = null }) {
        shownToken?.let { token ->
            CompositionLocalProvider(LocalDockInset provides 0.dp) {
                TokenManageScreen(token = token, onBack = { openToken = null }, walletViewModel = viewModel)
            }
        }
    }
    SwapCover(start = swapStart, onDismiss = { swapStart = null })
    if (showBuyChoice) {
        BuyKaspaSheet(
            onDismiss = { showBuyChoice = false },
            onBuyWithCrypto = {
                showBuyChoice = false
                swapStart = SwapStart.BUY
            },
            onBuyWithDebitCard = if (DebitCardBuyOffer.isOffered()) ({
                showBuyChoice = false
                openDebitCardBuy()
            }) else null,
            debitCardSubtitle = com.kachat.app.ui.screens.tokens.DebitCardBuy.shownOrder(followedCardBuy)
                ?.let { com.kachat.app.ui.screens.tokens.BuyKaspaStatus.line(it) },
            // the same as Sell then kUSDT (iOS 09c9e601)
            onBuyKusdt = {
                showBuyChoice = false
                swapStart = SwapStart.BUY_KUSDT
            },
        )
    }
    if (showBuyKaspa) {
        com.kachat.app.ui.screens.tokens.FullScreenCoverDialog(onDismiss = { showBuyKaspa = false }) {
            com.kachat.app.ui.screens.tokens.BuyKaspaScreen(
                resume = buyKaspaResume,
                onClose = { showBuyKaspa = false },
                // the kUSDT landed: Buy Kaspa with it takes the page's place
                onSwapToKaspa = { target, units ->
                    showBuyKaspa = false
                    openSwapForm(target, units)
                },
            )
        }
    }
    when (action) {
        // "What are you sending?" first: Kaspa or a token (iOS 5b7c772c SendAssetChooser).
        WalletAction.SEND -> SendAssetChooser(
            kaspaTotal = knownChattingSompi?.let { chatting -> spendingTotalSompi?.let { chatting + it } },
            onDismiss = { action = null },
            walletViewModel = viewModel,
        )
        // Receive's half sheet (iOS 09c9e601 `receiveChoiceSheet`): which address to show.
        WalletAction.RECEIVE_CHOICE -> ReceiveChoiceSheet(
            onDismiss = { action = null },
            onPick = { action = it },
        )
        WalletAction.RECEIVE_CHATTING -> QrPageSheet(onDismiss = { action = null }, white = false) {
            ChattingAddressQrPage(
                address = address ?: "",
                balanceSompi = chattingSompi,
                dismiss = QrPageDismiss.DONE,
                onDismiss = { action = null },
            )
        }
        WalletAction.RECEIVE -> QrPageSheet(onDismiss = { action = null }, white = false) {
            ReceiveKaspaQrPage(
                address = receiveAddress,
                resolving = receiveResolving,
                dismiss = QrPageDismiss.DONE,
                onDismiss = { action = null },
                addressLabel = receiveLabel,
            )
        }
        WalletAction.REQUEST -> CreatePaymentRequestSheet(
            walletViewModel = viewModel,
            onDismissed = { action = null },
        )
        null -> Unit
    }
}

/**
 * Receive's half sheet (iOS 09c9e601 `receiveChoiceSheet`): which address to show. A row slides
 * this sheet down first and only then hands [onPick] the QR sheet to bring up, as iOS presents
 * the next sheet from `actionAfterSheet` once the first has gone (audit 2026-11-29 U4): swapping
 * them in one step dropped this sheet's window at once, no slide, and flashed the scrim.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReceiveChoiceSheet(onDismiss: () -> Unit, onPick: (WalletAction) -> Unit) {
    val sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var leaving by remember { mutableStateOf(false) }
    val latestPick by rememberUpdatedState(onPick)
    fun pick(next: WalletAction) {
        if (leaving) return
        leaving = true
        scope.launch { sheetState.hide() }.invokeOnCompletion { cause ->
            // a drag that caught the sheet on its way down, or Back closing it: no QR sheet
            if (cause == null) latestPick(next) else leaving = false
        }
    }
    ActionSheetContainer(
        title = stringResource(R.string.wallet_receive),
        subtitle = null,
        onDismiss = onDismiss,
        sheetState = sheetState,
    ) {
        ActionSheetRow(
            icon = Icons.Outlined.Forum,
            title = stringResource(R.string.chatting_address),
            subtitle = stringResource(R.string.wallet09c_receive_chatting_sub),
            onClick = { pick(WalletAction.RECEIVE_CHATTING) },
        )
        ActionSheetRow(
            icon = Icons.Outlined.AutoAwesome,
            title = stringResource(R.string.pr_fresh_address),
            subtitle = stringResource(R.string.wallet09c_receive_fresh_sub),
            onClick = { pick(WalletAction.RECEIVE) },
        )
    }
}

/** The Kaspa row's total: chatting and spending, or a dash until both are known (a total missing
 *  one of them would read as the whole balance). */
internal fun walletKaspaTotal(chattingSompi: Long?, spendingSompi: Long?): Long? =
    if (chattingSompi != null && spendingSompi != null) chattingSompi + spendingSompi else null

/**
 * What the account holds, one row per asset (iOS 09c9e601 `WalletView.balanceList`): Kaspa with
 * its total, then each token, on one glass card, the rows split by a divider inset past the logo.
 */
@Composable
private fun WalletBalanceList(
    chattingSompi: Long?,
    spendingSompi: Long?,
    tokens: List<WalletToken>,
    priceViewModel: KasPriceViewModel,
    tokenViewModel: TokenViewModel,
    onKaspa: () -> Unit,
    onToken: (WalletToken) -> Unit,
) {
    val colors = LocalAppColors.current
    val total = walletKaspaTotal(chattingSompi, spendingSompi)
    Column(Modifier.fillMaxWidth().iosGlass(18.dp)) {
        WalletBalanceRow(
            icon = {
                Icon(
                    androidx.compose.ui.res.painterResource(R.drawable.ic_kaspa_logo),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(36.dp),
                )
            },
            name = stringResource(R.string.kaspa),
            amount = total?.let { KaspaUnit.groupedAmount(it) } ?: "--",
            // What it's worth in your currency (testnet coins aren't worth anything), two
            // decimals as Manage Addresses' cards show it (iOS 01f71184, release audit).
            value = total?.let { kaspaFiatText(it, priceViewModel) },
            onClick = onKaspa,
        )
        // the token rows read the kUSDT balances themselves (iOS `WalletTokenRows`)
        val holdingsMap by tokenViewModel.holdingsFlow.collectAsState()
        LaunchedEffect(Unit) { tokenViewModel.refreshIfStale() }
        tokens.forEach { token ->
            HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 66.dp))
            val units = remember(holdingsMap, token) { tokenViewModel.balance(token) }
            WalletBalanceRow(
                icon = { com.kachat.app.ui.screens.tokens.TokenIcon(token, size = 36.dp) },
                name = token.symbol,
                amount = units?.let { com.kachat.app.services.tokens.TokenAmount.amount(it, token) } ?: "--",
                value = units?.let { com.kachat.app.services.tokens.TokenAmount.dollars(it, token) },
                onClick = { onToken(token) },
            )
        }
    }
}

/** One row of the balance list (iOS 09c9e601 `WalletBalanceRow`): the asset's logo and name, its
 *  total and what it's worth, a chevron, and a tap to its screen. */
@Composable
private fun WalletBalanceRow(
    icon: @Composable () -> Unit,
    name: String,
    amount: String,
    value: String?,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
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
                Text(value, color = colors.textSecondary, fontSize = 15.sp, maxLines = 1, style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"))
            }
        }
        CardChevron()
    }
}

/** One of Send, Receive, Buy and Sell (iOS `actionButton`): a 60 accent circle with a black symbol
 *  over its subheadline title. */
@Composable
private fun WalletActionButton(title: String, icon: ImageVector, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val haptic = com.kachat.app.util.rememberHaptics()
    Column(
        modifier = modifier
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(60.dp).clip(CircleShape).background(KaspaTeal),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(26.dp))
        }
        Text(title, color = LocalAppColors.current.textPrimary, fontSize = 15.sp, textAlign = TextAlign.Center, maxLines = 1)
    }
}
