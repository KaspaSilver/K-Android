package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Description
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
import com.kachat.app.ui.screens.tokens.BuyKaspaScreen
import com.kachat.app.ui.screens.tokens.BuyKaspaStatus
import com.kachat.app.ui.screens.tokens.DebitCardBuy
import com.kachat.app.ui.screens.tokens.SendAssetChooser
import com.kachat.app.ui.screens.tokens.SwapCover
import com.kachat.app.ui.screens.tokens.SwapScreen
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

/**
 * The Wallet tab (iOS 5b7c772c `WalletView`, laid out as KaPay's Wallet tab): everything this
 * account holds and what you can do with it. The balance list up top (iOS 09c9e601: a row per
 * asset, Kaspa and kUSDT); Send, Receive, Swap and Buy under it (iOS 5d9bb760); Backup Hygiene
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
    // Buy/Sell History's count (iOS 5d9bb760 `SwapHistoryCountText`): the service's history is
    // state, reloaded on an account switch and on every change.
    val swapService = hiltViewModel<com.kachat.app.viewmodels.SwapViewModel>().service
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
                        // Swap (kUSDT or other cryptos, either way round), then Buy on its right (by
                        // debit card: Kaspa or kUSDT) (iOS 5d9bb760, owner 2026-12-01: they replaced
                        // Buy and Sell; SF Symbols "arrow.left.arrow.right" / "plus")
                        WalletActionButton(stringResource(R.string.wallet_swap), Icons.Filled.SwapHoriz, Modifier.weight(1f)) { showSwapStart = true }
                        WalletActionButton(stringResource(R.string.buysell_buy), Icons.Filled.Add, Modifier.weight(1f)) { showBuyStart = true }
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
                    // iOS 824a30bb, "clock.arrow.circlepath"; with its count, as Your Usernames
                    // shows its names (iOS 5d9bb760, owner 2026-12-01)
                    WalletLinkCard(
                        label = stringResource(R.string.buysell_history),
                        icon = Icons.Filled.History,
                        onClick = { swapStart = SwapStart.HISTORY },
                        trailing = { WalletCardCount("${swapService.history.size}") },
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
    LaunchedEffect(page, freshAddress, offersFresh) {
        if (page != ReceivePage.FRESH || !offersFresh || freshAddress == null || revealed) return@LaunchedEffect
        delay(RECEIVE_REVEAL_AFTER_MS)
        revealFresh()
    }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        BackHandler(onBack = close)
        Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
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
            SheetPinnedCapsuleButton(stringResource(R.string.done), onClick = close)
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
