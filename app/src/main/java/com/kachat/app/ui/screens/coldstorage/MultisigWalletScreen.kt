package com.kachat.app.ui.screens.coldstorage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.MultisigException
import com.kachat.app.services.MultisigManager
import com.kachat.app.services.MultisigSpend
import com.kachat.app.services.MultisigWallet
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionMenu
import com.kachat.app.ui.screens.AddressBalanceCard
import com.kachat.app.ui.screens.AddressReceivePage
import com.kachat.app.ui.screens.AddressReceiveView
import com.kachat.app.ui.screens.InlineRename
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.IosToasts
import com.kachat.app.ui.screens.KaspaAddressBalanceCard
import com.kachat.app.ui.screens.KaspaLogoIcon
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.LocalHubSectionHidden
import com.kachat.app.ui.screens.ManagedAddressCard
import com.kachat.app.ui.screens.ManagedAddressMore
import com.kachat.app.ui.screens.ManagedAddressUsed
import com.kachat.app.ui.screens.OnScreenPresence
import com.kachat.app.ui.screens.QrPageDismiss
import com.kachat.app.ui.screens.QrPageSheet
import com.kachat.app.ui.screens.ReceiveNote
import com.kachat.app.ui.screens.ReceiveNotes
import com.kachat.app.ui.screens.SheetBarBackButton
import com.kachat.app.ui.screens.SheetBarButton
import com.kachat.app.ui.screens.SheetBarIconButton
import com.kachat.app.ui.screens.SheetNavBar
import com.kachat.app.ui.screens.SwipeAction
import com.kachat.app.ui.screens.SwipeActionsRow
import com.kachat.app.ui.screens.kaspaFiatText
import com.kachat.app.ui.screens.managedKasAmount
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.KsptCodec
import com.kachat.app.util.MultisigPlace
import com.kachat.app.util.MultisigText
import com.kachat.app.util.MultisigTransaction
import com.kachat.app.util.MultisigTransactionException
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.tr
import com.kachat.app.viewmodels.ColdStorageViewModel
import com.kachat.app.viewmodels.MultisigViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One of a wallet's addresses on its screen. [sompi] null until the coins have been read: "--", never 0. */
internal data class MultisigShownAddress(val place: MultisigPlace, val address: String, val sompi: Long?) {
    companion object {
        private val byNumber: Comparator<MultisigShownAddress> =
            compareBy({ it.place.cosigner }, { it.place.chain }, { it.place.index })

        /** Cold Storage's order: unused first, newest first, then the used ones by number. */
        fun sorted(shown: List<MultisigShownAddress>, isUsed: (MultisigShownAddress) -> Boolean): List<MultisigShownAddress> {
            val (used, unused) = shown.partition(isUsed)
            return unused.sortedWith(byNumber.reversed()) + used.sortedWith(byNumber)
        }

        /** The own branch's addresses on the list, and any other that holds Kaspa, hidden or not. */
        fun places(wallet: MultisigWallet, held: Set<MultisigPlace>): Set<MultisigPlace> = LinkedHashSet(wallet.shownReceives) + held
    }
}

/** What Send is open for: one address, or ([place] null) all of them. */
private class SendTarget(val place: MultisigPlace?)

/**
 * A multisig wallet, laid out as any Cold Storage account (iOS e36493c5 `MultisigWalletView`, owner
 * 2026-12-03): the total, then a card for each address with its own Copy, Send, Receive, Rename and history.
 * The + adds one, and has what only a multisig needs. At the top right, Keys and Address Visibility.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MultisigWalletScreen(
    walletId: String,
    onBack: () -> Unit,
    /** One address's page ([MultisigAddressHistory]). */
    onOpenAddress: (MultisigPlace) -> Unit,
    viewModel: MultisigViewModel = hiltViewModel(),
) {
    val manager = viewModel.manager
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val somethingWentWrong = stringResource(R.string.kp_something_went_wrong_kc)

    val wallets by manager.wallets.collectAsState()
    val allSpends by manager.spends.collectAsState()
    val balances by manager.balances.collectAsState()
    val wallet = wallets.firstOrNull { it.id == walletId }
    val sompi = balances[walletId]
    val spends = remember(allSpends, walletId) { allSpends.filter { it.walletId == walletId }.sortedByDescending { it.createdAt } }

    var shown by remember(walletId) { mutableStateOf<List<MultisigShownAddress>>(emptyList()) }
    /** Whether an empty address was ever used; missing while not known. */
    val usedByAddress = remember(walletId) { mutableStateMapOf<String, Boolean>() }
    /** A read ended: the coins may be others with the balance the same. */
    var reads by remember { mutableIntStateOf(0) }
    var receiving by remember { mutableStateOf<MultisigPlace?>(null) }
    var sending by remember { mutableStateOf<SendTarget?>(null) }
    var showsKeys by remember { mutableStateOf(false) }
    var showsVisibility by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var openSwipeRow by remember { mutableStateOf<Any?>(null) }

    fun isUsed(item: MultisigShownAddress) = (item.sompi ?: 0L) > 0L || usedByAddress[item.address] == true

    suspend fun load(deep: Boolean = false) {
        manager.refresh(walletId, deep)
        reads++
    }

    MultisigGoneEffect(viewModel, walletId, wallet, onBack)
    OnScreenPresence(appear = { scope.launch { load() } }, disappear = {})
    // Coins moved on one of the phone's own addresses: once, two seconds after the last such change. Hidden in
    // the Hub it doesn't listen at all; showing again loads.
    val hubHidden = LocalHubSectionHidden.current
    LaunchedEffect(walletId, hubHidden) {
        // only coins on this wallet's addresses (iOS 1c54aa68, audit 2026-12-10-2 M7); the unfiltered
        // `.ownAddressActivity` event always, through the same wait (iOS MultisigViews)
        if (!hubHidden) kotlinx.coroutines.flow.merge(
            viewModel.ownAddressActivity
                .filter { posted -> com.kachat.app.util.CoinActivityFilter.concernsMultisigWallet(posted, walletId) { manager.walletWatching(it)?.id } }
                .map { },
            viewModel.ownAddressActivityUnfiltered,
        )
            .collectLatest {
                delay(2_000)
                load()
            }
    }
    LaunchedEffect(wallet, sompi, reads) {
        if (wallet == null) return@LaunchedEffect
        shown = withContext(Dispatchers.Default) {
            val coins = manager.coins(walletId)
            val held = coins.orEmpty().groupBy { it.place }.mapValues { (_, own) -> MultisigTransaction.sum(own) { it.utxo.utxoEntry.amount } }
            MultisigShownAddress.places(wallet, held.keys).mapNotNull { place ->
                ensureActive()
                val address = runCatching { wallet.group.address(place) }.getOrNull() ?: return@mapNotNull null
                MultisigShownAddress(place, address, if (coins == null) null else held[place] ?: 0L)
            }
        }
    }
    // One at a time, as Cold Storage asks. A failed one stays Checking until the next load.
    LaunchedEffect(shown, reads) {
        for (item in shown) {
            if (item.sompi != 0L || usedByAddress[item.address] == true) continue
            viewModel.usedState(item.address)?.let { usedByAddress[item.address] = it }
        }
    }
    val pullState = rememberPullToRefreshState()
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            // the chain's history too
            load(deep = true)
            pullState.endRefresh()
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(listState.isScrollInProgress) { if (listState.isScrollInProgress) openSwipeRow = null }

    /** A signer's transaction, scanned or pasted: checked, kept with the others waiting, and opened. */
    fun take(kspt: ByteArray?) {
        val group = wallet?.group ?: return
        scope.launch {
            try {
                if (kspt == null) throw MultisigTransactionException(MultisigTransaction.Failure.NOT_A_REQUEST)
                val transaction = withContext(Dispatchers.Default) { MultisigTransaction.read(kspt, group) }
                // never one that sends this wallet's own Kaspa where no signer's K looks (audit 2026-12-03 H3)
                manager.checkReach(transaction, walletId)
                signing = withContext(Dispatchers.Default) { manager.keep(transaction, walletId) }.id
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                haptic(IosHaptic.ERROR)
                problem = UserFacingError.message(e, somethingWentWrong)
            }
        }
    }

    fun addAddress() {
        scope.launch {
            // an address handed out before the history was read could have been used already
            if (!manager.isReadyToAdd(walletId)) {
                problem = MultisigException(MultisigManager.Failure.UNREADABLE).message
                return@launch
            }
            val place = manager.addAddress(walletId)
            val name = place?.let { manager.wallet(walletId)?.name(it) }
            if (name == null) {
                problem = tr(R.string.msigbb_use_these_first)
            } else {
                haptic(IosHaptic.SUCCESS)
                IosToasts.show(tr(R.string.msigbb_is_ready, name))
            }
        }
    }

    fun hide(item: MultisigShownAddress) {
        if (item.sompi != 0L) {
            IosToasts.show(tr(if (item.sompi == null) R.string.this_address_cant_be_hidden else R.string.cold_hide_funded_refused))
            return
        }
        manager.update(walletId, watchChanged = false) { it.withHidden(true, item.place) }
        haptic(IosHaptic.SUCCESS)
        IosToasts.show(tr(R.string.address_hidden_re_enable_it_in_address))
    }

    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0),
            topBar = {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            wallet?.label.orEmpty(),
                            color = colors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                    actions = {
                        Row(Modifier.padding(end = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SheetBarIconButton(Icons.Filled.Key, stringResource(R.string.mview345_keys), onClick = {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                showsKeys = true
                            })
                            SheetBarIconButton(Icons.Filled.Checklist, stringResource(R.string.address_visibility), onClick = {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                showsVisibility = true
                            })
                        }
                    },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background),
                )
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).clipToBounds().nestedScroll(pullState.nestedScrollConnection)) {
                // room to scroll the last card out from under the floating button
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp + dockInset + 72.dp)) {
                    if (wallet != null) {
                        item(key = "balance") {
                            if (sompi != null) {
                                KaspaAddressBalanceCard(label = stringResource(R.string.total_balance), sompi = sompi)
                            } else {
                                AddressBalanceCard(label = stringResource(R.string.total_balance), amount = "-- ${KaspaUnit.symbol}", detail = null)
                            }
                        }
                        if (spends.isNotEmpty()) {
                            item(key = "waiting") { WalletHeader(stringResource(R.string.mview345_waiting_for_signatures)) }
                            items(spends, key = { it.id }) { spend ->
                                SwipeActionsRow(
                                    key = spend.id,
                                    openKey = openSwipeRow,
                                    onOpenKeyChange = { openSwipeRow = it },
                                    enabled = true,
                                    leadingActions = emptyList(),
                                    trailingActions = listOf(
                                        SwipeAction(Icons.Outlined.Delete, stringResource(R.string.delete), colors.danger) { manager.delete(spend) },
                                    ),
                                    trailingFullSwipe = true,
                                ) {
                                    MultisigSpendRow(viewModel, spend, wallet, Modifier.padding(horizontal = 16.dp, vertical = 5.dp)) { signing = spend.id }
                                }
                            }
                        }
                        items(MultisigShownAddress.sorted(shown, ::isUsed), key = { it.address }) { item ->
                            SwipeActionsRow(
                                key = item.address,
                                openKey = openSwipeRow,
                                onOpenKeyChange = { openSwipeRow = it },
                                enabled = true,
                                leadingActions = emptyList(),
                                trailingActions = listOf(
                                    SwipeAction(Icons.Filled.VisibilityOff, stringResource(R.string.hide), colors.warning) {
                                        haptic(IosHaptic.IMPACT_MEDIUM)
                                        hide(item)
                                    },
                                ),
                                trailingFullSwipe = true,
                            ) {
                                ManagedAddressCard(
                                    name = wallet.name(item.place),
                                    amount = managedKasAmount(item.sompi),
                                    canSend = (item.sompi ?: 0L) > 0L,
                                    used = when {
                                        isUsed(item) -> ManagedAddressUsed.USED
                                        usedByAddress[item.address] == false -> ManagedAddressUsed.UNUSED
                                        else -> ManagedAddressUsed.CHECKING
                                    },
                                    ownsUsername = false,
                                    // no tag: its keys are hidden on chain until it spends, but every signer has
                                    // them in the descriptor
                                    quantum = null,
                                    onCopy = {
                                        clipboard.setText(AnnotatedString(item.address))
                                        com.kachat.app.util.showAddressCopiedToast(context, item.address)
                                    },
                                    onSend = { sending = SendTarget(item.place) },
                                    onReceive = { receiving = item.place },
                                    rename = InlineRename(wallet.addressNames[item.place.key].orEmpty(), wallet.defaultName(item.place)) { text ->
                                        manager.update(walletId, watchChanged = false) { it.renaming(item.place, text) }
                                    },
                                    more = ManagedAddressMore.Hide { hide(item) },
                                    onOpen = { onOpenAddress(item.place) },
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                                    detail = {
                                        item.sompi?.let { kaspaFiatText(it) }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
                                    },
                                )
                            }
                        }
                    }
                }
                if (pullState.verticalOffset > 0f || pullState.isRefreshing) {
                    PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
                }
            }
        }
        FloatingActionMenu(
            label = stringResource(R.string.addrcard_new_address),
            items = buildList {
                add(
                    FloatingActionItem(
                        stringResource(R.string.addrcard_new_address), Icons.Filled.Add,
                        hint = stringResource(R.string.msigbb_new_address_note), showsHint = true,
                    ) { addAddress() }
                )
                if (wallet?.isAllMine != true) {
                    add(
                        FloatingActionItem(
                            stringResource(R.string.msigbb_paste_transaction), Icons.Filled.ContentPaste,
                            hint = stringResource(R.string.msigbb_paste_transaction_note), startsGroup = true, showsHint = true,
                        ) { take(MultisigText.kspt(clipboard.getText()?.text.orEmpty())) }
                    )
                    add(
                        FloatingActionItem(
                            stringResource(R.string.msigbb_scan_transaction), Icons.Filled.QrCodeScanner,
                            hint = stringResource(R.string.msigbb_scan_transaction_note), showsHint = true,
                        ) { scanning = true }
                    )
                }
                // an amount no single address holds
                if (shown.count { (it.sompi ?: 0L) > 0L } > 1) {
                    add(
                        FloatingActionItem(
                            stringResource(R.string.msigbb_send_from_all), Icons.Filled.ArrowUpward,
                            hint = stringResource(R.string.msigbb_send_from_all_note), startsGroup = true, showsHint = true,
                        ) { sending = SendTarget(null) }
                    )
                }
            },
            width = 312.dp,
            bottomInset = dockInset,
        )
    }

    receiving?.let { place ->
        if (wallet != null) MultisigReceiveSheet(wallet, place, onDismiss = { receiving = null })
    }
    sending?.let { target ->
        MultisigSendView(walletId = walletId, place = target.place, onDismiss = { sending = null }, onBuilt = { signing = it.id })
    }
    if (showsKeys) MultisigKeysView(walletId = walletId, onDismiss = { showsKeys = false })
    if (showsVisibility) MultisigVisibilityView(viewModel, walletId, onDismiss = { showsVisibility = false })
    signing?.let { spendId ->
        MultisigSignView(
            spendId = spendId,
            walletId = walletId,
            onDismiss = {
                signing = null
                scope.launch { load() }
            },
        )
    }
    if (scanning) {
        var scanned by remember { mutableStateOf<ByteArray?>(null) }
        MultiFrameQrScannerSheet(
            isComplete = { KsptCodec.looksLikeKspt(it) },
            onComplete = { scanned = it },
            // once the scanner is down
            onDismiss = {
                scanning = false
                scanned?.let { take(it) }
            },
        )
    }
    MultisigProblemNotice(problem) { problem = null }
}

@Composable
private fun WalletHeader(title: String) {
    Text(
        title,
        color = LocalAppColors.current.textPrimary,
        fontSize = 17.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp),
    )
}

/** One address's page: its history and coins, as any Cold Storage address's. */
@Composable
internal fun MultisigAddressHistory(
    walletId: String,
    place: MultisigPlace,
    onBack: () -> Unit,
    coldViewModel: ColdStorageViewModel,
    viewModel: MultisigViewModel = hiltViewModel(),
) {
    val manager = viewModel.manager
    val wallets by manager.wallets.collectAsState()
    val balances by manager.balances.collectAsState()
    val wallet = wallets.firstOrNull { it.id == walletId }
    MultisigGoneEffect(viewModel, walletId, wallet, onBack)
    if (wallet == null) return
    val row by produceState<ColdStorageViewModel.AddressRow?>(null, wallet, place, balances) {
        value = withContext(Dispatchers.Default) {
            val address = runCatching { wallet.group.address(place) }.getOrNull() ?: return@withContext null
            val sompi = if (manager.coins(walletId) == null) null else manager.balance(place, walletId)
            ColdStorageViewModel.AddressRow(
                index = place.index, address = address, balanceSompi = sompi ?: 0L, hasHistory = false,
                label = wallet.name(place), balanceUnknown = sompi == null,
            )
        }
    }
    row?.let { shown ->
        ColdStorageTxHistoryScreen(address = shown.address, onBack = onBack, viewModel = coldViewModel, resolvedRow = shown, multisigWallet = walletId)
    }
}

/** Which receive addresses are on the list, as Cold Storage's Address Visibility (iOS e36493c5
 *  `MultisigVisibilityView`). It ends where the other signers' K stops looking. */
@Composable
private fun MultisigVisibilityView(viewModel: MultisigViewModel, walletId: String, onDismiss: () -> Unit) {
    val manager = viewModel.manager
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val wallets by manager.wallets.collectAsState()
    val wallet = wallets.firstOrNull { it.id == walletId }
    val usedByAddress = remember { mutableStateMapOf<String, Boolean>() }
    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        BackHandler(onBack = close)
        MultisigGoneEffect(viewModel, walletId, wallet, close)
        Column(Modifier.fillMaxSize()) {
            SheetNavBar(
                title = stringResource(R.string.address_visibility),
                trailing = { SheetBarButton(stringResource(R.string.done), onClick = close, emphasized = true) },
            )
            if (wallet != null) {
                val last = maxOf(wallet.lastReachable, wallet.lastReceive)
                val rows by produceState<List<Pair<MultisigPlace, String>>>(emptyList(), wallet.group, wallet.branch, last) {
                    value = withContext(Dispatchers.Default) {
                        (0..last).mapNotNull { index ->
                            ensureActive()
                            val place = MultisigPlace(wallet.branch, MultisigPlace.RECEIVE, index)
                            runCatching { wallet.group.address(place) }.getOrNull()?.let { place to it }
                        }
                    }
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(rows, key = { it.second }) { (place, address) ->
                        val sompi = manager.balance(place, walletId)
                        val isOn = sompi > 0L || (place.index <= wallet.lastReceive && !wallet.isHidden(place))
                        LaunchedEffect(address) {
                            if (sompi == 0L && address !in usedByAddress) viewModel.usedState(address)?.let { usedByAddress[address] = it }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    // one holding Kaspa, or not known not to, stays on the list
                                    if (sompi == 0L && (!isOn || manager.coins(walletId) != null)) {
                                        haptic(IosHaptic.SELECTION)
                                        manager.update(walletId) { if (isOn) it.withHidden(true, place) else it.revealing(place.index) }
                                    }
                                }
                                .semantics { selected = isOn }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                if (isOn) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isOn) KaspaTeal else colors.textSecondary,
                                modifier = Modifier.size(22.dp).alpha(if (sompi > 0L) 0.45f else 1f),
                            )
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("#${place.index}", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    wallet.addressNames[place.key]?.let {
                                        Text(it, color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Text(
                                    "${address.take(16)}…${address.takeLast(6)}",
                                    color = colors.textSecondary,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                )
                            }
                            val used = usedByAddress[address]
                            Text(
                                when {
                                    sompi > 0L -> "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"
                                    used == null -> "…"
                                    else -> stringResource(if (used) R.string.pr_used else R.string.pr_unused)
                                },
                                color = if (sompi > 0L) KaspaTeal else if (used == true) colors.warning else colors.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        HorizontalDivider(Modifier.padding(start = 52.dp), color = colors.textSecondary.copy(alpha = 0.2f), thickness = 0.5.dp)
                    }
                    item(key = "more") {
                        Text(
                            stringResource(R.string.msigbb_more_addresses_later),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        )
                    }
                }
            }
        }
    }
}

/** A spend waiting for signatures: what it sends and how many it has. */
@Composable
private fun MultisigSpendRow(viewModel: MultisigViewModel, spend: MultisigSpend, wallet: MultisigWallet, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val gone by viewModel.manager.gone.collectAsState()
    val transaction by produceState<MultisigTransaction?>(null, spend, wallet.group) {
        value = withContext(Dispatchers.Default) { viewModel.manager.transaction(spend) }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sendKaspaGlass(16.dp)
            .clickable(role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Filled.Draw, contentDescription = null, tint = colors.warning, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val read = transaction
            Text(
                if (read == null) " " else "${KaspaUnit.plain(MultisigTransaction.sum(read.payments) { it.amount })} ${KaspaUnit.symbol}",
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    read == null -> " "
                    spend.id in gone -> stringResource(R.string.mview345_already_sent_or_spent)
                    read.isComplete -> stringResource(R.string.mview345_signed_ready)
                    else -> MultisigText.progress(read)
                },
                color = colors.textSecondary,
                fontSize = 12.sp,
            )
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
    }
}

/** One of its addresses, on the shared receive screen. */
@Composable
private fun MultisigReceiveSheet(wallet: MultisigWallet, place: MultisigPlace, onDismiss: () -> Unit) {
    val address by produceState("", wallet.group, place) {
        value = withContext(Dispatchers.Default) { runCatching { wallet.group.address(place) }.getOrDefault("") }
    }
    QrPageSheet(onDismiss = onDismiss, white = false) {
        AddressReceivePage(dismiss = QrPageDismiss.CLOSE, onDismiss = onDismiss) {
            AddressReceiveView(
                title = stringResource(R.string.receive_kaspa),
                address = address,
                addressLabel = "${wallet.label} · ${wallet.name(place)}",
                privacyNote = ReceiveNote(ReceiveNote.Kind.INFO, stringResource(R.string.mview345_receive_note, wallet.group.required, wallet.group.total)),
                notes = listOf(
                    ReceiveNotes.kaspaOnly(),
                    ReceiveNote(ReceiveNote.Kind.WARNING, stringResource(R.string.kp_receive_note_no_kusdt_cold_storage)),
                ),
                icon = { KaspaLogoIcon() },
            )
        }
    }
}
