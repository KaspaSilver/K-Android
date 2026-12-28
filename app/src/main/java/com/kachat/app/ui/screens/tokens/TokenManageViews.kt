package com.kachat.app.ui.screens.tokens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.LibraryAdd
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.WalletManager
import com.kachat.app.services.tokens.TokenAmount
import com.kachat.app.services.tokens.TokenHolding
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.components.AddressOptions
import com.kachat.app.ui.components.AddressOptionsButton
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuOverlay
import com.kachat.app.ui.screens.AddressBalanceCard
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.IosSheetNavBar
import com.kachat.app.ui.screens.IosBarTextButton
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.InlineRename
import com.kachat.app.ui.screens.InlineRenameRules
import com.kachat.app.ui.screens.ManagedAddressCard
import com.kachat.app.ui.screens.ManagedAddressMore
import com.kachat.app.ui.screens.ManagedAddressUsed
import com.kachat.app.ui.screens.SheetBarBackButton
import com.kachat.app.ui.screens.SheetBarIconButton
import com.kachat.app.ui.screens.SwipeAction
import com.kachat.app.ui.screens.SwipeActionsRow
import com.kachat.app.ui.screens.amount
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.showAddressCopiedToast
import com.kachat.app.viewmodels.TokenViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Managing a token, the way Manage Addresses manages Kaspa (iOS 5b7c772c
// `Views/Tokens/TokenManageViews.swift`, owner's design 2026-11-19, from KaPay; laid out as Manage
// Addresses since iOS 824a30bb): the addresses holding it, each on Manage Addresses' card with
// Copy, Send, Receive and Rename, each with its own page (its history of just that token), and a
// Address Actions pill at the bottom. Buying, swapping and the pool are Trestly's site, opened from the
// Wallet tab's Swap Stablecoins (iOS 148a5331: KaChat trades too).

// MARK: - Manage kUSDT

/**
 * "Manage kUSDT" (iOS `TokenManageView`): the total, then every address holding it (the Chatting
 * Address and regular spending addresses), each on Manage Addresses' card ([ManagedAddressCard],
 * iOS 824a30bb, owner 2026-11-26: "the same setup") opening [TokenAddressScreen]. As there: the
 * Address Actions pill (iOS 0cfb9cd4, owner 2026-12-25; a + in the corner and a top right icon
 * before) for a fresh regular address (kUSDT never lives on quantum ones), hiding the empty used
 * ones and Address Visibility, and a pull down is Discover kUSDT Addresses. Full-screen content: it
 * draws its own bar ([onBack]).
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun TokenManageScreen(
    token: WalletToken,
    onBack: () -> Unit,
    tokenViewModel: TokenViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val dockInset = LocalDockInset.current

    val holdingsMap by tokenViewModel.holdingsFlow.collectAsState()
    val activityMap by tokenViewModel.activityFlow.collectAsState()
    val revision by tokenViewModel.visibilityRevision.collectAsState()
    val isRefreshing by tokenViewModel.isRefreshing.collectAsState()
    val lastError by tokenViewModel.lastError.collectAsState()
    val chattingAddress by walletViewModel.address.collectAsState()
    val manageAddresses by walletViewModel.manageAddresses.collectAsState()

    var showAbout by remember { mutableStateOf(false) }
    var showVisibility by remember { mutableStateOf(false) }
    /** Open Trestly, a pill on the balance card (iOS 518fdc8c, owner's call 2026-11-23; on the card
     *  since iOS 46bde0ad, 2026-12-01): the address it should use, then Trestly's site inside K,
     *  for its pool and everything else there. */
    var showTrestly by remember { mutableStateOf(false) }
    /** The cards' ⋮ panel (iOS e36493c5; a half sheet before). */
    val cardMenu = remember { PanelMenu() }
    /** Bumped after a rename, so the rows read their names again. */
    var labelRevision by remember { mutableIntStateOf(0) }
    var qrTarget by remember { mutableStateOf<TokenHolding?>(null) }
    /** A card's Send. */
    var sendTarget by remember { mutableStateOf<TokenHolding?>(null) }
    var combineTarget by remember { mutableStateOf<TokenHolding?>(null) }
    /** Send to Chatting Address from a row's ⋮: that address's kUSDT, the Chatting Address filled in. */
    var sendToChattingTarget by remember { mutableStateOf<TokenHolding?>(null) }
    /** The address page pushed over this one (iOS NavigationLink). */
    var openedHolding by remember { mutableStateOf<TokenHolding?>(null) }
    var lastOpenedHolding by remember { mutableStateOf<TokenHolding?>(null) }
    var isGenerating by remember { mutableStateOf(false) }
    var isHidingEmpty by remember { mutableStateOf(false) }
    /** Discover kUSDT Addresses, run by pulling down: how far it is, under the total. */
    var isDiscovering by remember { mutableStateOf(false) }
    var discoveryChecking by remember { mutableIntStateOf(0) }
    var discoveryFound by remember { mutableIntStateOf(0) }

    // every revealed address here (the regular look asks about fewer, for privacy)
    LaunchedEffect(Unit) { tokenViewModel.refreshIfStale(everyAddress = true) }
    // Manage Addresses' Used / Unused: the snapshot first, then the live list
    LaunchedEffect(Unit) { walletViewModel.loadManageAddresses() }
    val usedSpendingIndices = remember(manageAddresses) {
        manageAddresses.filter { it.everUsed || it.balanceSompi > 0 }.map { it.index }.toSet()
    }

    // null until the first answer, so the empty state never flashes
    val rows by produceState<List<TokenHolding>?>(null, holdingsMap, revision, token) {
        value = tokenViewModel.listedHoldings(token)
    }
    val total = remember(holdingsMap, token) { tokenViewModel.balance(token) }
    val hiddenCount = remember(holdingsMap, revision, token) {
        tokenViewModel.holdings(token).count { !tokenViewModel.isListed(it, token) }
    }

    /** Used, as Manage Addresses says it (owner's call, 2026-11-20, as KaPay has it): the Chatting
     *  Address always; another address once it holds or has held kUSDT on this phone, or has any
     *  Kaspa history. No "Checking": it shows what's known now. */
    fun isUsed(holding: TokenHolding): Boolean {
        val index = holding.spendingIndex ?: return true
        return holding.units > 0 || holding.coins > 0 || index in usedSpendingIndices ||
            (activityMap.isNotEmpty() && tokenViewModel.activity(token, holding).isNotEmpty())
    }

    /** A new regular address on the list, with Manage Addresses' "Address #n is ready." */
    fun generateFresh() {
        if (isGenerating) return
        isGenerating = true
        scope.launch {
            try {
                val number = tokenViewModel.generateFreshAddress(token) ?: return@launch
                haptic(IosHaptic.SUCCESS)
                com.kachat.app.ui.screens.IosToasts.show(context.getString(R.string.address_number_is_ready, number))
            } finally {
                isGenerating = false
            }
        }
    }

    /** Address Actions > Hide Empty Used Addresses (iOS 0cfb9cd4 [TokenViewModel.hideEmptyUsed]). */
    fun hideEmptyUsed() {
        if (isHidingEmpty) return
        isHidingEmpty = true
        scope.launch {
            try {
                when (val result = tokenViewModel.hideEmptyUsed(token, account = { walletViewModel.address.value }, isUsed = { isUsed(it) })) {
                    null -> Unit
                    TokenViewModel.HideEmptyUsed.Unreachable ->
                        com.kachat.app.ui.screens.IosToasts.error(context.getString(R.string.a1c54_cov_couldnt_reach_network))
                    is TokenViewModel.HideEmptyUsed.Done ->
                        if (result.count == 0) {
                            com.kachat.app.ui.screens.IosToasts.show(context.getString(R.string.w56_no_empty_used))
                        } else {
                            haptic(IosHaptic.SUCCESS)
                            com.kachat.app.ui.screens.IosToasts.show(context.getString(R.string.w56_addresses_hidden, result.count))
                        }
                }
            } finally {
                isHidingEmpty = false
            }
        }
    }

    /** What an address's ⋮ offers (iOS e36493c5 `moreItems`): Copy, Receive and Rename are on the card.
     *  The Chatting Address has only Combine Coins: it can't be sent to itself or hidden. */
    fun moreItems(holding: TokenHolding): List<FloatingActionItem> = listOfNotNull(
        // as Kaspa's Manage Addresses: this address's kUSDT, the Chatting Address filled in
        if (!holding.isChatting && holding.units > 0) FloatingActionItem(
            context.getString(com.kachat.app.services.WalletOnly.word(R.string.send_to_chatting_address)), Icons.Outlined.ArrowCircleUp,
            hint = context.getString(com.kachat.app.services.WalletOnly.word(R.string.token_send_to_chatting_subtitle)), showsHint = true,
        ) { sendToChattingTarget = holding } else null,
        combineCoinsItem(context, holding) { combineTarget = holding },
        // as unchecking it in kUSDT Address Visibility; it still counts in the total
        if (!holding.isChatting) FloatingActionItem(
            context.getString(R.string.hide_address), Icons.Outlined.VisibilityOff,
            hint = context.getString(R.string.token_hide_address_subtitle, token.symbol), showsHint = true,
        ) {
            if (tokenViewModel.isListed(holding, token)) tokenViewModel.toggleListed(holding, token)
        } else null,
    )

    /** Discover kUSDT Addresses, run by pulling down (iOS 824a30bb `discover`): walks the addresses
     *  for the token, showing how far it is, and says what it found in a toast. The pull's spinner
     *  stays until it's done. */
    suspend fun discover() {
        if (isDiscovering) return
        isDiscovering = true
        discoveryChecking = 0
        discoveryFound = 0
        val found = try {
            tokenViewModel.discover(token) { checking, soFar ->
                // reported on a background thread: onto the main one for the readout
                scope.launch {
                    discoveryChecking = checking
                    discoveryFound = soFar
                }
            }
        } finally {
            isDiscovering = false
        }
        haptic(IosHaptic.SUCCESS)
        com.kachat.app.ui.screens.IosToasts.show(
            if (found == 0) context.getString(R.string.token_no_addresses_found, token.symbol)
            else context.getString(R.string.token_found_addresses, found, token.symbol)
        )
    }

    // The row whose swipe-to-hide is open: one at a time, closed when the list scrolls (as Manage
    // Addresses' rows, iOS 5d9bb760).
    val listState = rememberLazyListState()
    var openSwipeRow by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) openSwipeRow = null
    }

    val pullRefreshState = rememberPullToRefreshState()
    // a pull is Discover kUSDT Addresses: every address to 20 past the last, revealing any holding
    // some (its own button is gone, iOS 824a30bb)
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            discover()
            pullRefreshState.endRefresh()
        }
    }

    // before the page, the pill and the ⋮ panel, whose own Back closes them first
    BackHandler(enabled = openedHolding == null, onBack = onBack)
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(stringResource(R.string.token_manage_title, token.symbol), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    },
                    navigationIcon = { SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp)) },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background),
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .clipToBounds()
                    .nestedScroll(pullRefreshState.nestedScrollConnection),
            ) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    item {
                        // the same card as Manage Addresses' total and an address's own page
                        AddressBalanceCard(
                            label = stringResource(R.string.total_balance),
                            amount = total?.let { TokenAmount.amount(it, token) } ?: "--",
                            detail = total?.let { TokenAmount.dollars(it, token) },
                        ) {
                            // the card's pills: side by side, or the second under the first when a
                            // language's words don't fit one line (iOS 46bde0ad `balancePills`)
                            FlowRow(
                                modifier = Modifier.padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                BridgedByPill(token, onClick = {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    showAbout = true
                                })
                                // Open Trestly, a pill beside it (owner, 2026-12-01; it was a row
                                // under the card), where the kUSDT pool may be offered (iOS 5d764661; nowhere since 62f2b6ae)
                                if (token == WalletToken.KUSDT &&
                                    com.kachat.app.services.ExchangeAvailability.allows(com.kachat.app.services.ExchangeAvailability.Feature.KUSDT_POOL)
                                ) {
                                    OpenTrestlyPill(onClick = {
                                        haptic(IosHaptic.IMPACT_LIGHT)
                                        showTrestly = true
                                    })
                                }
                            }
                            val error = lastError
                            if (error != null) {
                                Row(
                                    verticalAlignment = Alignment.Top,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 6.dp),
                                ) {
                                    Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp).padding(top = 1.dp))
                                    Text(
                                        stringResource(R.string.token_couldnt_check, token.symbol, error),
                                        color = colors.warning,
                                        fontSize = 12.sp,
                                    )
                                }
                            } else if (isRefreshing && total == null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(top = 6.dp),
                                ) {
                                    IosActivityIndicator(modifier = Modifier.size(14.dp))
                                    Text(stringResource(R.string.token_checking_your, token.symbol), color = colors.textSecondary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                    // While a pull-down scan runs: how far it is, under the total.
                    if (isDiscovering) {
                        item {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                            ) {
                                IosActivityIndicator(modifier = Modifier.size(16.dp))
                                Text(stringResource(R.string.checking_address_n, discoveryChecking), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Spacer(Modifier.weight(1f))
                                Text(
                                    if (discoveryFound == 0) stringResource(R.string.token_no_addresses_yet, token.symbol)
                                    else stringResource(R.string.n_found_so_far, discoveryFound),
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    val list = rows
                    if (list != null) {
                        if (list.isEmpty() && hiddenCount == 0) {
                            item { TokenManageEmptyState(token) }
                        } else {
                            items(list, key = { it.id }) { holding ->
                                // Swipe left to hide, as on Manage Addresses (iOS 5d9bb760, owner
                                // 2026-12-01): a partial swipe shows the Hide button, a full swipe
                                // hides at once. The same rule as the ⋮'s Hide Address; never the
                                // Chatting Address.
                                val swipeable = !holding.isChatting
                                SwipeActionsRow(
                                    key = holding.id,
                                    openKey = openSwipeRow,
                                    onOpenKeyChange = { openSwipeRow = it },
                                    enabled = swipeable,
                                    leadingActions = emptyList(),
                                    trailingActions = if (swipeable) listOf(
                                        SwipeAction(Icons.Filled.VisibilityOff, stringResource(R.string.hide), colors.warning) {
                                            haptic(IosHaptic.IMPACT_MEDIUM)
                                            if (tokenViewModel.isListed(holding, token)) tokenViewModel.toggleListed(holding, token)
                                        },
                                    ) else emptyList(),
                                    trailingFullSwipe = true,
                                ) {
                                    TokenManageAddressRow(
                                        token = token,
                                        holding = holding,
                                        used = isUsed(holding),
                                        labelRevision = labelRevision,
                                        tokenViewModel = tokenViewModel,
                                        onOpen = {
                                            lastOpenedHolding = holding
                                            openedHolding = holding
                                        },
                                        onCopy = {
                                            clipboard.setText(AnnotatedString(holding.address))
                                            showAddressCopiedToast(context, holding.address)
                                        },
                                        onSend = { sendTarget = holding },
                                        onReceive = { qrTarget = holding },
                                        // In place (iOS b49a021d, owner 2026-11-27), saved once when
                                        // the rename ends (iOS d88891ea, audit 2026-11-27 L20) under the
                                        // address's Kaspa name, which Manage Addresses shows too; empty
                                        // goes back to "Address #n". No pop-up.
                                        onRenameChange = holding.spendingIndex?.takeUnless { holding.isChatting }?.let { index ->
                                            { text: String ->
                                                walletViewModel.setManageAddressLabel(index, text)
                                                labelRevision++
                                            }
                                        },
                                        // the Chatting Address's ⋮ has only Combine Coins, so none
                                        // with one coin
                                        more = if (holding.isChatting && holding.coins <= 1) null
                                        else ManagedAddressMore.Menu(cardMenu) { moreItems(holding) },
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    )
                                }
                            }
                            if (hiddenCount > 0) {
                                item {
                                    Text(
                                        stringResource(R.string.token_hidden_count, hiddenCount),
                                        color = colors.textSecondary,
                                        fontSize = 13.sp,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { showVisibility = true }
                                            .padding(vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                    // Room to scroll the last row out from under Address Actions, and its shadow.
                    item { Spacer(Modifier.height(72.dp + 16.dp + dockInset)) }
                }

                if (showTrestly) {
                    SwapStablecoinsSheet(walletViewModel = walletViewModel, onDismissed = { showTrestly = false }, startToken = token)
                }
                if (pullRefreshState.verticalOffset > 0f || pullRefreshState.isRefreshing) {
                    PullToRefreshContainer(state = pullRefreshState, modifier = Modifier.align(Alignment.TopCenter))
                }
            }
        }

        // Address Actions, Manage Addresses' own pill (iOS 0cfb9cd4, owner 2026-12-25): a fresh regular address, since
        // kUSDT never lives on a quantum-protected one, then the list's own two. Not while a pull-down Discover is still
        // writing the list.
        com.kachat.app.ui.components.FloatingActionMenu(
            label = stringResource(R.string.address_actions),
            width = 312.dp,
            bottomInset = dockInset,
            pillTitle = stringResource(R.string.address_actions),
            items = listOf(
                FloatingActionItem(
                    stringResource(R.string.addrcard_regular_address), Icons.Filled.Add,
                    hint = stringResource(R.string.addrcard_regular_address_subtitle), showsHint = true,
                ) { generateFresh() },
                FloatingActionItem(
                    stringResource(R.string.w56_hide_empty_used), Icons.Filled.VisibilityOff,
                    hint = stringResource(R.string.w56_hide_empty_used_hint), startsGroup = true, showsHint = true,
                ) { hideEmptyUsed() },
                FloatingActionItem(
                    stringResource(R.string.address_visibility), Icons.Filled.Checklist,
                    hint = stringResource(R.string.w56_address_visibility_hint), showsHint = true,
                ) { showVisibility = true },
            ),
            warning = stringResource(R.string.addrcard_no_kusdt_on_quantum),
            isBusy = isGenerating || isHidingEmpty,
            isDisabled = isDiscovering,
        )

        // One address's page, pushed over this one.
        AnimatedVisibility(
            visible = openedHolding != null,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
        ) {
            lastOpenedHolding?.let { holding ->
                TokenAddressScreen(
                    token = token,
                    holding = holding,
                    onBack = { openedHolding = null },
                    tokenViewModel = tokenViewModel,
                    walletViewModel = walletViewModel,
                )
            }
        }
    }
    // after the page's own Back, so Back closes it first
    PanelMenuOverlay(cardMenu)

    if (showVisibility) {
        TokenAddressVisibilityScreen(token = token, onDismiss = { showVisibility = false }, tokenViewModel = tokenViewModel, walletViewModel = walletViewModel)
    }
    sendTarget?.let { holding ->
        TokenSendScreen(token = token, startFrom = holding, onDismiss = { sendTarget = null }, tokenViewModel = tokenViewModel, walletViewModel = walletViewModel)
    }
    qrTarget?.let { holding ->
        TokenReceiveSheet(token = token, chattingAddress = "", fixedHolding = holding, onDismiss = { qrTarget = null }, tokenViewModel = tokenViewModel)
    }
    combineTarget?.let { holding ->
        TokenCombineScreen(token = token, holding = holding, onDismiss = { combineTarget = null }, tokenViewModel = tokenViewModel)
    }
    sendToChattingTarget?.let { holding ->
        TokenSendScreen(
            token = token,
            startFrom = holding,
            prefillRecipient = chattingAddress,
            prefillName = com.kachat.app.services.accountString(R.string.chatting_address),
            onDismiss = { sendToChattingTarget = null },
            tokenViewModel = tokenViewModel,
            walletViewModel = walletViewModel,
        )
    }
    if (showAbout) {
        TokenAboutSheet(token = token, onDismiss = { showAbout = false })
    }
}

/** The "Bridged by Trestly" pill under the total: the details, in a sheet. */
@Composable
private fun BridgedByPill(token: WalletToken, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(KaspaTeal.copy(alpha = 0.15f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(Icons.Outlined.AccountBalance, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
        Text(stringResource(R.string.token_bridged_by, token.issuer), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Outlined.Info, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
    }
}

@Composable
private fun TokenManageEmptyState(token: WalletToken) {
    val colors = LocalAppColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 40.dp),
    ) {
        TokenIcon(token, size = 48.dp)
        Text(stringResource(R.string.token_no_token_yet, token.symbol), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Text(
            stringResource(R.string.shell345_token_empty),
            color = colors.textSecondary,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** One address holding the token, on Manage Addresses' card (iOS 824a30bb `addressRow`): its name,
 *  the amount, its worth and the KAS held with it, Used or Unused, then Copy, Send, Receive and
 *  Rename (none on the Chatting Address) and Tap to View History. No quantum tag: kUSDT is never on
 *  a quantum address. */
@Composable
private fun TokenManageAddressRow(
    token: WalletToken,
    holding: TokenHolding,
    used: Boolean,
    labelRevision: Int,
    tokenViewModel: TokenViewModel,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    /** An in-place rename's name, saved once when it ends (iOS d88891ea); null on the Chatting
     *  Address. */
    onRenameChange: ((String) -> Unit)?,
    more: ManagedAddressMore?,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val label = rememberHoldingLabel(holding, tokenViewModel, labelRevision)
    ManagedAddressCard(
        name = label,
        amount = TokenAmount.amount(holding.units, token),
        canSend = holding.units > 0,
        used = if (used) ManagedAddressUsed.USED else ManagedAddressUsed.UNUSED,
        ownsUsername = false,
        quantum = null,
        nameAccessory = {
            // no chats on a wallet-only account (iOS 5.6)
            if (holding.isChatting && !com.kachat.app.services.WalletOnly.on.collectAsState().value) {
                Icon(com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
            }
        },
        detail = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TokenAmount.dollars(holding.units, token)?.let {
                    Text(it, color = colors.textSecondary, fontSize = 15.sp)
                }
                Text(
                    stringResource(R.string.token_held_with_it, KaspaUnit.amount(holding.coins.toLong() * token.kasPerCoinSompi)),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                )
            }
        },
        onCopy = onCopy,
        onSend = onSend,
        onReceive = onReceive,
        // The stored name itself, so a name like "Address #5 savings" isn't taken for the
        // default, and the default's number as the card shows it (iOS d88891ea, audit 2026-11-27
        // L14).
        rename = onRenameChange?.let { save ->
            val defaultTitle = holding.spendingIndex?.let { WalletManager.spendingAddressTitle(it) } ?: label
            InlineRename(
                current = InlineRenameRules.kusdtStartingText(label, defaultTitle),
                placeholder = defaultTitle,
                onChange = save,
            )
        },
        more = more,
        onOpen = onOpen,
        modifier = modifier,
    )
}

/** Combine Coins, with more than one coin: each holds 1.5 KAS, merging them gives the extra back. */
private fun combineCoinsItem(context: android.content.Context, holding: TokenHolding, action: () -> Unit): FloatingActionItem? =
    if (holding.coins > 1) FloatingActionItem(
        context.getString(R.string.token_combine_coins), Icons.Filled.Merge,
        hint = context.getString(R.string.token_combine_coins_subtitle), showsHint = true, action = action,
    ) else null


// MARK: - Address Visibility

/**
 * kUSDT Address Visibility (iOS `TokenAddressVisibilityView`): laid out and behaving as Kaspa's
 * Address Visibility list (iOS 5d9bb760, owner 2026-12-01), for the token. Tokens never live on
 * quantum addresses, so there's no chain to choose. Every regular address in pages of 50 (#0 the
 * Chatting Address, always on, dimmed), a checkmark per row (checked = on Manage kUSDT's list), the
 * address's name when it has one, and on the right its kUSDT when it holds some, else Used or
 * Unused, never KAS ("…" while Used is checked; iOS 46bde0ad, owner 2026-12-01). Balances come from
 * what K already holds (the token lookup, Manage Addresses' list): one not known yet shows
 * nothing, never 0. A tap saves at once; Hide All starts the list over with
 * only the Chatting Address. Presents itself (a sheet); [onDismiss] once it has gone.
 */
@Composable
fun TokenAddressVisibilityScreen(
    token: WalletToken,
    onDismiss: () -> Unit,
    tokenViewModel: TokenViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val pageSize = 50
    var page by remember { mutableIntStateOf(0) }
    var showHideAllConfirm by remember { mutableStateOf(false) }
    val holdingsMap by tokenViewModel.holdingsFlow.collectAsState()
    val activityMap by tokenViewModel.activityFlow.collectAsState()
    val revision by tokenViewModel.visibilityRevision.collectAsState()
    val chattingAddress by walletViewModel.address.collectAsState()
    // Manage Addresses' list by slot (the saved snapshot, then the live one): each row's name and
    // whether it's used (its known KAS counts). Read once for the screen, not per row.
    val manageAddresses by walletViewModel.manageAddresses.collectAsState()
    LaunchedEffect(Unit) { walletViewModel.loadManageAddresses() }
    // Each list merged over the last (iOS 46bde0ad `apply`): a "used" the saved list knew is kept
    // when the live one lands without it; used never goes back.
    val lastSpendingByIndex = remember { java.util.concurrent.atomic.AtomicReference<Map<Int, com.kachat.app.services.WalletService.SpendingAddressEntry>>(emptyMap()) }
    val spendingByIndex = remember(manageAddresses) {
        mergeTokenVisibilityEntries(lastSpendingByIndex.get(), manageAddresses).also { lastSpendingByIndex.set(it) }
    }
    /** History probes for rows nothing else marks used (address -> ever used), as Kaspa's list. */
    val usedByAddress = remember { mutableStateMapOf<String, Boolean>() }

    /** The page's regular addresses (#1 on: #0 is the Chatting Address), derived in one go, with
     *  the token's amount where they hold some (the first holding of a slot, iOS 5d9bb760). */
    val pageRows by produceState<List<TokenHolding>?>(null, page, holdingsMap) {
        val held = LinkedHashMap<Int, TokenHolding>()
        tokenViewModel.holdings(token).forEach { h -> h.spendingIndex?.let { held.putIfAbsent(it, h) } }
        val range = (page * pageSize) until (page * pageSize + pageSize)
        val derived = withContext(Dispatchers.Default) { walletViewModel.spendingAddressesAt(range) }
        value = range.mapNotNull { index ->
            held[index] ?: derived[index]?.let { TokenHolding(spendingIndex = index, address = it, units = 0, coins = 0) }
        }
    }

    /** Used when anything K knows says so; null when that can't tell. */
    fun knownUsed(holding: TokenHolding): Boolean? {
        val entry = holding.spendingIndex?.let { spendingByIndex[it] }
        return tokenVisibilityKnownUsed(
            units = holding.units,
            coins = holding.coins,
            everUsed = entry?.everUsed == true,
            // a KAS balance counts only when it's known now, not a stale cached one (iOS
            // 46bde0ad, K Desktop D2)
            kasSompi = tokenVisibilityKas(entry?.balanceSompi, entry?.balanceUnknown == true) ?: 0L,
            hasActivity = activityMap.isNotEmpty() && tokenViewModel.activity(token, holding).isNotEmpty(),
        )
    }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        // the sheet's own colours, not the page's under it
        val colors = LocalAppColors.current
        Column(Modifier.fillMaxSize().background(colors.background)) {
            IosSheetNavBar(
                title = stringResource(R.string.token_address_visibility_title, token.symbol),
                leading = { IosBarTextButton(stringResource(R.string.hide_all), onClick = { showHideAllConfirm = true }) },
                trailing = { IosBarTextButton(stringResource(R.string.done), onClick = close, bold = true) },
            )
            // A new list per page, scrolled to the top.
            androidx.compose.runtime.key(page) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    val rowsNow = pageRows
                    if (rowsNow != null && rowsNow.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.token_visibility_derive_failed),
                                color = colors.textSecondary,
                                fontSize = 15.sp,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    val wallet = chattingAddress
                    if (page == 0 && wallet != null) {
                        item {
                            val units = remember(holdingsMap) { tokenViewModel.holdings(token).firstOrNull { it.isChatting }?.units ?: 0L }
                            // the Chatting Address is always Used
                            TokenVisibilityRow(
                                number = "#0",
                                caption = com.kachat.app.services.accountString(R.string.chatting_address),
                                address = wallet,
                                listed = true,
                                dimmed = true,
                                units = units,
                                unitsKnown = tokenViewModel.wallet.holdingsKnown,
                                used = true,
                                token = token,
                                onClick = null,
                            )
                        }
                    }
                    items(rowsNow.orEmpty(), key = { it.id }) { holding ->
                        val listed = remember(revision, holding.id) { tokenViewModel.isListed(holding, token) }
                        val entry = holding.spendingIndex?.let { spendingByIndex[it] }
                        val used = knownUsed(holding)
                        // As Kaspa's list: one history probe for a row nothing else marks used. The
                        // list is lazy, so only the rows on screen ask (about a dozen, not the
                        // page's 50; iOS 46bde0ad, audit 2026-12-01-2 L10). Keyed on whether Used is
                        // known too: the saved list can say used and the live one, landing a moment
                        // later, not, and a probe skipped on the first draw left the row on "…".
                        LaunchedEffect(holding.address, used == null) {
                            if (used != null || usedByAddress.containsKey(holding.address)) return@LaunchedEffect
                            walletViewModel.spendingAddressUsedState(holding.address)?.let { usedByAddress[holding.address] = it }
                        }
                        TokenVisibilityRow(
                            number = "#${WalletManager.addressNumber(holding.spendingIndex ?: 0)}",
                            caption = entry?.label?.trim()?.takeIf { it.isNotEmpty() },
                            address = holding.address,
                            listed = listed,
                            dimmed = false,
                            units = holding.units,
                            unitsKnown = tokenViewModel.wallet.holdingsKnown,
                            used = used ?: usedByAddress[holding.address],
                            token = token,
                            onClick = {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                tokenViewModel.toggleListed(holding, token)
                            },
                        )
                    }
                }
            }
            // Bottom pager: "#start - #end" with arrows; the right arrow never runs out.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (colors.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.03f))
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                SheetBarIconButton(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = stringResource(R.string.previous_page),
                    onClick = { page = maxOf(0, page - 1) },
                    enabled = page > 0,
                )
                Text(
                    "#${if (page == 0) 0 else WalletManager.addressNumber(page * pageSize)} - #${WalletManager.addressNumber(page * pageSize + pageSize - 1)}",
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    modifier = Modifier.weight(1f),
                )
                SheetBarIconButton(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = stringResource(R.string.next_page),
                    onClick = { page += 1 },
                )
            }
        }
    }

    // the app's panel, never a system alert (iOS 7d3fc478, audit 2026-12-08-5 L40)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showHideAllConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.hide_all_addresses_title),
            com.kachat.app.services.accountString(R.string.token_hide_all_message, token.symbol, token.symbol),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.hide_all), Icons.Filled.VisibilityOff, isDestructive = true) {
                tokenViewModel.hideAllListed(token)
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close) {},
        ),
        onDone = { showHideAllConfirm = false },
    )
}

/** kUSDT Address Visibility's Used, from what K knows (iOS 5d9bb760 `knownUsed`): the token on it
 *  now or its coins, Manage Addresses' used flag or KAS, kUSDT history on this phone. Null when
 *  that can't tell (a history probe then answers). Pure, for tests. */
internal fun tokenVisibilityKnownUsed(units: Long, coins: Int, everUsed: Boolean, kasSompi: Long, hasActivity: Boolean): Boolean? =
    if (units > 0 || coins > 0 || everUsed || kasSompi > 0 || hasActivity) true else null

/** The KAS a kUSDT Address Visibility row shows: null (nothing shown) when Manage Addresses' list
 *  doesn't have the address, or its last read couldn't learn the balance; never a guessed 0. Pure. */
internal fun tokenVisibilityKas(balanceSompi: Long?, balanceUnknown: Boolean): Long? =
    if (balanceUnknown) null else balanceSompi

/** kUSDT Address Visibility's Manage Addresses rows by slot (iOS 46bde0ad `apply`): [entries]
 *  (quantum ones left out) over [previous]. A slot the saved list knew as used, at the same
 *  address, stays used when the live list lands without it: used never goes back. Pure. */
internal fun mergeTokenVisibilityEntries(
    previous: Map<Int, com.kachat.app.services.WalletService.SpendingAddressEntry>,
    entries: List<com.kachat.app.services.WalletService.SpendingAddressEntry>,
): Map<Int, com.kachat.app.services.WalletService.SpendingAddressEntry> {
    val byIndex = previous.toMutableMap()
    for (entry in entries) {
        if (entry.isQuantum) continue
        val before = byIndex[entry.index]
        byIndex[entry.index] =
            if (!entry.everUsed && before?.address == entry.address && before.everUsed) entry.copy(everUsed = true) else entry
    }
    return byIndex
}

/** One row of [TokenAddressVisibilityScreen]: the check, "#n" with the address's name (the Chatting
 *  Address's on #0), the address, and on the right [VisibilityBalanceTags]. */
@Composable
private fun TokenVisibilityRow(
    number: String,
    caption: String?,
    address: String,
    listed: Boolean,
    dimmed: Boolean,
    units: Long,
    unitsKnown: Boolean,
    used: Boolean?,
    token: WalletToken,
    onClick: (() -> Unit)?,
) {
    val colors = LocalAppColors.current
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                // one element with its state, read as a button you can switch (iOS 46bde0ad,
                // audit 2026-12-01-2 L40)
                .semantics(mergeDescendants = true) { selected = listed }
                .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
        ) {
            Icon(
                if (listed) Icons.Filled.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (listed) KaspaTeal else colors.textSecondary,
                modifier = Modifier.size(22.dp).alpha(if (dimmed) 0.45f else 1f),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp), modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(number, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
                    if (caption != null) {
                        Text(caption, color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(shortTokenAddress(address, head = 16, separator = "…"), color = colors.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
            }
            Spacer(Modifier.width(6.dp))
            VisibilityBalanceTags(units = units, unitsKnown = unitsKnown, used = used, token = token)
        }
        HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f), thickness = 0.5.dp, modifier = Modifier.padding(start = 48.dp))
    }
}

/** The right side, as Kaspa's list does for KAS but kUSDT only (iOS 46bde0ad `balanceTags`, owner
 *  2026-12-01): the address's kUSDT when it holds some (the balance says it's used), else Used
 *  (orange) or Unused. No KAS here. "…" while Used is still being checked (or the check failed),
 *  as Kaspa's list shows it. */
@Composable
private fun VisibilityBalanceTags(units: Long, unitsKnown: Boolean, used: Boolean?, token: WalletToken) {
    val colors = LocalAppColors.current
    Box(contentAlignment = Alignment.CenterEnd) {
        if (unitsKnown && units > 0) {
            Text(TokenAmount.amount(units, token), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        } else if (used != null) {
            Text(
                stringResource(if (used) R.string.pr_used else R.string.pr_unused),
                color = if (used) colors.warning else colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        } else {
            Text("…", color = colors.textSecondary, fontSize = 11.sp, maxLines = 1)
        }
    }
}

// MARK: - One address's page

/**
 * One address holding the token (iOS `TokenAddressView`), like a spending address's page in Manage
 * Addresses: its balance with the full address, and its history of just this token. Send and
 * Receive are on Manage kUSDT's card (iOS 824a30bb). The options button at the top right has
 * Combine Coins (more than one coin) and the explorer. Full-screen content: it draws its own bar
 * ([onBack]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TokenAddressScreen(
    token: WalletToken,
    holding: TokenHolding,
    onBack: () -> Unit,
    tokenViewModel: TokenViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    val dockInset = LocalDockInset.current
    val holdingsMap by tokenViewModel.holdingsFlow.collectAsState()
    val activityMap by tokenViewModel.activityFlow.collectAsState()
    val explorer by tokenViewModel.kaspaExplorer.collectAsState()
    val label = rememberHoldingLabel(holding, tokenViewModel)
    /** The address as it is now (its amount changes after a send). */
    val current = remember(holdingsMap, holding) {
        tokenViewModel.holdings(token).firstOrNull { it.id == holding.id } ?: holding
    }
    val rows = remember(activityMap, holding) { tokenViewModel.activity(token, holding) }
    /** The options at the top right (iOS e36493c5; a half sheet before). */
    val optionsMenu = remember { PanelMenu() }
    var showCombine by remember { mutableStateOf(false) }
    val context = LocalContext.current

    BackHandler(onBack = onBack)
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(label, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp)) },
                actions = {
                    AddressOptionsButton(optionsMenu, Modifier.padding(end = 12.dp)) {
                        listOfNotNull(
                            combineCoinsItem(context, current) { showCombine = true },
                            AddressOptions.explorer(context) { runCatching { uriHandler.openUri(explorer.addressUrl(holding.address)) } },
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background),
            )
        },
        // Send and Receive are on Manage kUSDT's card (iOS 824a30bb): just the dock's room.
        bottomBar = { Spacer(Modifier.height(dockInset)) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // the same card as a Kaspa address's page, the full address under the name
            AddressBalanceCard(
                label = label,
                address = holding.address,
                amount = TokenAmount.amount(current.units, token),
                detail = stringResource(R.string.token_held_with_it, KaspaUnit.amount(current.coins.toLong() * token.kasPerCoinSompi)),
            )
            Text(
                stringResource(R.string.token_history_title, token.symbol),
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 6.dp),
            )
            if (rows.isEmpty()) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Icon(Icons.Outlined.Schedule, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(26.dp))
                    // Trestly's API keeps no history: this phone keeps what it sees from now on
                    Text(stringResource(R.string.token_no_activity_yet, token.symbol), color = colors.textSecondary, fontSize = 15.sp)
                    Text(
                        stringResource(R.string.token_history_from_now_on),
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                }
            } else {
                // the same list as a Kaspa address's transactions (Manage Addresses), inset grouped
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item { Spacer(Modifier.height(4.dp)) }
                    items(rows, key = { it.id }) { row ->
                        val isFirst = row.id == rows.first().id
                        val isLast = row.id == rows.last().id
                        val shape = RoundedCornerShape(
                            topStart = if (isFirst) 26.dp else 0.dp, topEnd = if (isFirst) 26.dp else 0.dp,
                            bottomStart = if (isLast) 26.dp else 0.dp, bottomEnd = if (isLast) 26.dp else 0.dp,
                        )
                        Column(Modifier.clip(shape).background(colors.surface)) {
                            TokenActivityRow(
                                token = token,
                                row = row,
                                tokenViewModel = tokenViewModel,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                            if (!isLast) HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 54.dp))
                        }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }

    PanelMenuOverlay(optionsMenu)
    }

    if (showCombine) {
        TokenCombineScreen(token = token, holding = current, onDismiss = { showCombine = false }, tokenViewModel = tokenViewModel)
    }
}

// MARK: - What the token is

/** The "Bridged by Trestly" pill's sheet: the details about the token and who stands behind it
 *  (iOS `TokenAboutSheet`). Presents itself; [onDismiss] once it has gone. */
@Composable
fun TokenAboutSheet(token: WalletToken, onDismiss: () -> Unit) {
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
            IosSheetNavBar(
                title = stringResource(R.string.token_about_title, token.symbol),
                trailing = { IosBarTextButton(stringResource(R.string.done), onClick = close) },
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 24.dp)
            ) {
                TokenAboutCard(token)
            }
        }
    }
}

/** "Bridged by Trestly": what the token is, the not-audited warning, the KAS each coin holds, and
 *  a link to the vault (iOS `TokenAboutCard`). No link into Trestly's site: that's KaPay's. */
@Composable
fun TokenAboutCard(token: WalletToken, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .sendKaspaGlass(18.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.AccountBalance, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.token_bridged_by, token.issuer), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(stringResource(R.string.token_about_kusdt), color = colors.textSecondary, fontSize = 15.sp)
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.warning.copy(alpha = 0.12f))
                .padding(10.dp),
        ) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.token_not_audited), color = colors.warning, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(stringResource(R.string.token_every_coin_holds_kas), color = colors.textSecondary, fontSize = 13.sp)
        Row {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(KaspaTeal.copy(alpha = 0.15f))
                    .clickable(role = Role.Button) { runCatching { uriHandler.openUri(token.backingUrl) } }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Icon(Icons.Outlined.Verified, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.token_view_the_vault), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Manage kUSDT's Open Trestly (iOS 46bde0ad `openTrestlyPill`, owner 2026-12-01): a pill on the
 *  Total Balance card beside "Bridged by Trestly", drawn as it is, the safari symbol and "Open
 *  Trestly"; it opens the address step, then Trestly's site inside K. */
@Composable
private fun OpenTrestlyPill(onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(KaspaTeal.copy(alpha = 0.15f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Icon(Icons.Filled.Explore, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
        Text(stringResource(R.string.kp_open_trestly), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
