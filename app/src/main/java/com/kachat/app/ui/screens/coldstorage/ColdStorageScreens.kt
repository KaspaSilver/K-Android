package com.kachat.app.ui.screens.coldstorage

import com.kachat.app.ui.screens.*

import com.kachat.app.util.tr
import com.kachat.app.R
import com.kachat.app.ui.theme.mirrorInRtl
import androidx.compose.ui.window.Dialog
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material.icons.filled.Verified
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.Image
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.CallReceived
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.RemoveModerator
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.services.ColdStorageAddressDiscovery
import com.kachat.app.services.ColdStorageManager
import com.kachat.app.util.ColdQuantumNumber
import com.kachat.app.services.ColdStorageSendEngine
import com.kachat.app.services.UtxoEntry
import com.kachat.app.ui.components.AddressOptions
import com.kachat.app.ui.components.AddressOptionsButton
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionMenu
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuOverlay
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.KsptCodec
import com.kachat.app.viewmodels.ColdStorageViewModel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Multisig setup on screen: from the start, or with a descriptor's [group] already read. */
private class MultisigSetupTarget(val group: com.kachat.app.util.MultisigGroup?)

/** "What is KasSigner?" on Cold Storage with no account (iOS a512e744). */
private const val KASSIGNER_VIDEO_URL = "https://youtu.be/eTplBPaoUH8"

/**
 * Cold Storage — a fully separate area of the app for watching/spending funds held on an
 * air-gapped KasSigner device. Everything here is watch-only (public keys only); signing always
 * happens on the physical device via QR exchange, never inside KaChat. See the KasSigner project
 * README for the device's own safety disclaimers: experimental, unaudited, no secure element.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColdStorageListScreen(
    /** Opens one account's addresses ([ColdStorageDetailScreen]). */
    onOpenAccount: (String) -> Unit,
    viewModel: ColdStorageViewModel = hiltViewModel(),
    /** Pushed from the Wallet tab: a back button (iOS a512e744). */
    onBack: (() -> Unit)? = null,
    /** Opens one multisig wallet ([MultisigWalletScreen]). */
    onOpenMultisig: (String) -> Unit = {},
    multisigViewModel: com.kachat.app.viewmodels.MultisigViewModel = hiltViewModel(),
) {
    val accounts by viewModel.accounts.collectAsState()
    // KasSigner multisig wallets, under the single-key accounts (iOS 345a03c3, owner 2026-12-03); a
    // KasSigner signs them on mainnet only.
    val multisigIsAvailable = com.kachat.app.services.MultisigManager.isAvailable
    val multisigManager = multisigViewModel.manager
    val heldMultisigWallets by multisigManager.wallets.collectAsState()
    val multisigWallets = if (multisigIsAvailable) heldMultisigWallets else emptyList()
    val multisigBalances by multisigManager.balances.collectAsState()
    val multisigSpends by multisigManager.spends.collectAsState()
    var multisigSetup by remember { mutableStateOf<MultisigSetupTarget?>(null) }
    /** The wallet whose Keys are on screen. */
    var multisigKeysId by remember { mutableStateOf<String?>(null) }
    val importState by viewModel.importState.collectAsState()
    var showScanner by remember { mutableStateOf(false) }
    // Paste kpub reads it from here at once (iOS pasteKpub); there is no entry sheet any more.
    val kpubClipboard = LocalClipboardManager.current
    var pendingKpub by remember { mutableStateOf<String?>(null) }
    var nameInput by remember { mutableStateOf("") }
    // A kpub reveals every address of the account and their whole history: copied like the app's
    // other sensitive values, marked sensitive and cleared after 30 s (iOS 428a797b, audit #4).
    val kpubContext = LocalContext.current
    val kpubHaptic = com.kachat.app.util.rememberHaptics()
    /** Account whose kpub QR is on screen. */
    var kpubQrAccount by remember { mutableStateOf<ColdStorageManager.ColdAccount?>(null) }
    /** The cards' trash asks in the app's panel (iOS e36493c5; an alert before). */
    val removeMenu = remember { PanelMenu() }
    /** Each account's balance (its addresses summed), the last known first, then read live. */
    val balances by viewModel.accountBalances.collectAsState()
    val balanceScope = rememberCoroutineScope()
    val listPullState = rememberPullToRefreshState()

    // Each card's balance: the last known at once, then the live read. Only while the list shows
    // (kept hidden in Kaspa Hub, it reads nothing) (iOS b49a021d `onScreenPresence`).
    // A multisig wallet reads a hundred addresses and more, so each is read on its own and no account
    // waits for it (iOS 345a03c3, audit 2026-12-03 L3).
    com.kachat.app.ui.screens.OnScreenPresence(
        appear = {
            multisigViewModel.refreshAll()
            balanceScope.launch { viewModel.loadAccountBalances() }
        },
        disappear = {},
    )
    // An account added or removed: read again (iOS `.onChange(of: manager.accounts.map(\.id))`).
    val accountIds = accounts.map { it.id }
    var seenAccountIds by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(accountIds) {
        val before = seenAccountIds
        seenAccountIds = accountIds
        if (before != null && before != accountIds) viewModel.loadAccountBalances()
    }
    // Pulling down reads them again (iOS `.refreshable`).
    LaunchedEffect(listPullState.isRefreshing) {
        if (listPullState.isRefreshing) {
            multisigViewModel.refreshAll()
            viewModel.loadAccountBalances()
            listPullState.endRefresh()
        }
    }

    /** Import Failed, in the app's panel, never a system alert (iOS 1c54aa68 `importError`, audit 2026-12-10-4 L6). */
    var importError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(importState.status) {
        if (importState.status == ColdStorageViewModel.ImportStatus.SUCCESS) {
            pendingKpub = null
            nameInput = ""
            viewModel.resetImportState()
        } else if (importState.status == ColdStorageViewModel.ImportStatus.INVALID_KPUB) {
            // the name sheet goes, the panel says why (iOS `completeImport`)
            importError = importState.errorMessage ?: tr(R.string.a1c54b_coins_invalid_kpub)
            pendingKpub = null
            viewModel.resetImportState()
        }
    }
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.a1c54b_coins_import_failed), importError) { importError = null }

    // A whole multisig wallet's descriptor scanned or pasted where a kpub goes is added as one (iOS
    // 345a03c3 `openMultisig`); anything else goes on as a kpub.
    val openMultisigOr: (String, () -> Unit) -> Unit = { text, asKpub ->
        if (!multisigIsAvailable || !text.contains(com.kachat.app.util.MultisigGroup.DESCRIPTOR_PREFIX)) {
            asKpub()
        } else {
            balanceScope.launch {
                val read = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    com.kachat.app.util.MultisigImport.read(text).getOrNull() as? com.kachat.app.util.MultisigImport.Group
                }
                if (read != null) multisigSetup = MultisigSetupTarget(read.group) else asKpub()
            }
        }
    }

    // A sheet over the list, as iOS's ColdStorageView presents its QRScannerView.
    if (showScanner) {
        QrScannerSheet(
            onScanned = { scanned ->
                openMultisigOr(scanned) {
                    // checked before the name sheet: anything else is Import Failed (iOS `beginImport`)
                    val trimmed = scanned.trim()
                    if (!com.kachat.app.util.KaspaExtendedPublicKey.isValidKpub(trimmed)) {
                        importError = tr(R.string.a1c54b_coins_invalid_kpub)
                    } else {
                        pendingKpub = trimmed
                        nameInput = tr(R.string.rel_wallet_cold_storage_n, accounts.size + 1)
                    }
                }
            },
            onDismiss = { showScanner = false }
        )
    }

    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under the dock, as iOS's content runs on under its tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            MainPageHeader(
                title = stringResource(R.string.cold_storage),
                onBack = onBack,
            )
        },
        floatingActionButtonPosition = FabPosition.Center,
        floatingActionButton = {
            // Matches iOS's ColdStorageListView: "Paste kpub" (outlined, secondary) and "Scan"
            // (filled, primary) side by side at the bottom, instead of a single centered FAB.
            // Above the dock the list runs under.
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = dockInset)
            ) {
            // Multisig Wallet over the two (iOS 345a03c3).
            if (multisigIsAvailable) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(CircleShape)
                        .background(LocalAppColors.current.surface)
                        .border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape)
                        .clickable {
                            kpubHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            multisigSetup = MultisigSetupTarget(null)
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Icon(Icons.Default.Groups, null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.mview345_multisig_wallet), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    // Takes what's on the clipboard at once (iOS pasteKpub, owner 2026-11-22): a
                    // valid kpub goes straight to the sheet that names the account; anything else
                    // is a toast. Validated by the same parser the import uses.
                    onClick = {
                        val text = kpubClipboard.getText()?.text.orEmpty().trim()
                        openMultisigOr(text) {
                            if (text.isEmpty() || !com.kachat.app.util.KaspaExtendedPublicKey.isValidKpub(text)) {
                                kpubHaptic(com.kachat.app.util.IosHaptic.ERROR)
                                IosToasts.show(tr(R.string.cold_not_a_valid_kpub))
                            } else {
                                kpubHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                pendingKpub = text
                                nameInput = tr(R.string.rel_wallet_cold_storage_n, accounts.size + 1)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal, contentColor = Color.Black)
                ) {
                    Icon(Icons.Default.ContentPaste, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.paste_kpub), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { showScanner = true },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal, contentColor = Color.Black)
                ) {
                    val scanContentDescription = stringResource(R.string.scan_kpub_from_kassigner)
                    Icon(Icons.Default.QrCodeScanner, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.scan),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.semantics { contentDescription = scanContentDescription }
                    )
                }
            }
            }
        }
    ) { padding ->
        if (accounts.isEmpty() && multisigWallets.isEmpty()) {
            // iOS ColdStorageView.emptyState: at the top of the list, 40 down - a 40pt shield, a
            // headline, the subheadline note in the secondary colour, 12 apart.
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(padding)
                    .padding(horizontal = 24.dp, vertical = 40.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(com.kachat.app.ui.theme.IosSymbols.LockShield, null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(44.dp))
                Text(
                    stringResource(R.string.cold_storage_empty_title),
                    color = LocalAppColors.current.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    stringResource(R.string.cold_storage_empty_body),
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 15.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                // a video about it, in YouTube or the browser (iOS a512e744, owner 2026-12-02)
                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                Row(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .clip(RoundedCornerShape(50))
                        .background(KaspaTeal.copy(alpha = 0.15f))
                        .clickable {
                            kpubHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            uriHandler.openUri(KASSIGNER_VIDEO_URL)
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.PlayCircle, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(19.dp))
                    Text(
                        stringResource(R.string.a51wallet_what_is_kassigner),
                        color = KaspaTeal,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .clipToBounds()
                    .nestedScroll(listPullState.nestedScrollConnection)
            ) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    // The last account scrolls clear of the dock it runs under, and of Multisig Wallet,
                    // Paste kpub and Scan over it.
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        top = 16.dp,
                        end = 16.dp,
                        bottom = 16.dp + dockInset + (if (multisigIsAvailable) 130.dp else 72.dp),
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Each account on Manage Addresses' card look (iOS b49a021d `accountCard`, owner
                    // 2026-11-27): its name, balance and worth, then Copy kpub, kpub QR, Rename and
                    // Alerts on the card, the trash at its top right, and Tap to View Addresses.
                    items(accounts, key = { it.id }) { account ->
                        ColdStorageAccountCard(
                            account = account,
                            sompi = balances[account.id],
                            onOpen = { onOpenAccount(account.id) },
                            onCopyKpub = {
                                // marked sensitive, cleared after 30 s (iOS 428a797b, audit #4)
                                com.kachat.app.util.copyPrivateKeyWithAutoWipe(kpubContext, account.kpub, label = "kpub")
                                kpubHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                                IosToasts.show(tr(R.string.cold_kpub_copied))
                            },
                            onShowKpubQr = { kpubQrAccount = account },
                            // Per account: this account's receives alone (iOS ba352a2).
                            onToggleAlerts = {
                                val on = !account.notifyOnReceive
                                viewModel.setNotifyOnReceive(account.id, on)
                                kpubHaptic(com.kachat.app.util.IosHaptic.SELECTION)
                                IosToasts.show(tr(if (on) R.string.cold_alerts_on_toast else R.string.cold_alerts_off_toast))
                            },
                            // Saved once when the rename ends; an empty name keeps the old one.
                            onRename = { viewModel.renameAccount(account.id, it) },
                            removeMenu = removeMenu,
                            onRemove = {
                                viewModel.deleteAccount(account.id)
                                kpubHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                            },
                        )
                    }
                    items(multisigWallets, key = { "multisig ${it.id}" }) { wallet ->
                        MultisigWalletCard(
                            wallet = wallet,
                            sompi = multisigBalances[wallet.id],
                            waiting = multisigSpends.count { it.walletId == wallet.id },
                            onOpen = { onOpenMultisig(wallet.id) },
                            onShowKeys = { multisigKeysId = wallet.id },
                            onToggleAlerts = {
                                val on = !wallet.notifyOnReceive
                                multisigManager.update(wallet.id) { it.copy(notifyOnReceive = on) }
                                kpubHaptic(com.kachat.app.util.IosHaptic.SELECTION)
                                IosToasts.show(tr(if (on) R.string.cold_alerts_on_toast else R.string.cold_alerts_off_toast))
                            },
                            onRename = { name -> multisigManager.update(wallet.id) { it.copy(label = name) } },
                            removeMenu = removeMenu,
                            onRemove = {
                                multisigManager.remove(wallet.id)
                                kpubHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                            },
                        )
                    }
                }
                if (listPullState.verticalOffset > 0f || listPullState.isRefreshing) {
                    PullToRefreshContainer(
                        state = listPullState,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
    }

    PanelMenuOverlay(removeMenu)
    }

    kpubQrAccount?.let { account ->
        // Laid out as every receive screen (iOS b49a021d `ColdStorageKpubQRView`, owner
        // 2026-11-27): no kpub text, only the QR, for scanning; a tap anywhere copies it.
        QrPageSheet(onDismiss = { kpubQrAccount = null }, white = false) {
            AddressReceivePage(dismiss = QrPageDismiss.CLOSE, onDismiss = { kpubQrAccount = null }) {
                ColdStorageKpubQrView(account = account)
            }
        }
    }

    multisigSetup?.let { target ->
        MultisigSetupView(
            group = target.group,
            onDismiss = { multisigSetup = null },
            onAdded = { wallet ->
                IosToasts.show(tr(R.string.mview345_added, wallet.label))
                multisigViewModel.refresh(wallet.id)
            },
        )
    }
    multisigKeysId?.let { id -> MultisigKeysView(walletId = id, onDismiss = { multisigKeysId = null }) }

    if (pendingKpub != null) {
        val kpub = pendingKpub!!
        val colors = LocalAppColors.current
        // A half sheet rather than a dialog box, matching every other menu on this screen. This
        // was the one step in a sheet-shaped flow that still popped a dialog.
        com.kachat.app.ui.theme.IosSheetColors {
            val colors = LocalAppColors.current
            ModalBottomSheet(
                scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
                shape = com.kachat.app.ui.theme.IosSheetShape,
                tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
                windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
                onDismissRequest = { pendingKpub = null; viewModel.resetImportState() },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = colors.background,
            ) {
                // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
                // its content stays above it.
                Column(Modifier.navigationBarsPadding()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // iOS importNameSheet's headline.
                        Text(
                            stringResource(R.string.cold_name_this_account),
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                        )
                        Text(
                            tr(R.string.kp_give_this_account_a_name_so_18d55),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        // the two kpubs look the same, and an account made with the multisig one can't
                        // be spent from (iOS 7d1617b9, audit 2026-12-04 M18)
                        Text(
                            stringResource(R.string.panelsbb_kpub_as_qr),
                            color = colors.warning,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                        // No kpub preview: it is never shown as text (iOS importNameSheet).
                        com.kachat.app.ui.theme.IosTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            label = { Text(stringResource(R.string.name)) },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary,
                                focusedBorderColor = KaspaTeal,
                                unfocusedBorderColor = colors.textSecondary
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TextButton(
                                onClick = { pendingKpub = null; viewModel.resetImportState() },
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.cancel), color = colors.textSecondary)
                            }
                            Button(
                                enabled = nameInput.isNotBlank(),
                                onClick = { viewModel.importKpub(kpub, nameInput) },
                                colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.import_action), color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

}

/**
 * One Cold Storage account, laid out as Manage Addresses (iOS b49a021d `ColdStorageDetailView`,
 * owner 2026-11-27): the full-width Total Balance card, then each address on [ManagedAddressCard],
 * sorted as Manage Addresses sorts ([ColdStorageViewModel.sortedForList]). A regular address's top
 * right hides it at once (no Send to Chatting Address in Cold Storage); a quantum one keeps the ⋮
 * for Hide, Edit Address Number and Stop Watching. Swipe left to hide; an address holding Kaspa
 * never hides. Address Visibility is the only button at the top right: the account's own actions
 * are on its card on the list. The floating + asks Regular or Quantum-Protected Address, and
 * pulling down runs Discover Addresses, with the count under the Total Balance.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColdStorageDetailScreen(
    accountId: String,
    viewModel: ColdStorageViewModel,
    onBack: () -> Unit,
    /** One address's page ([ColdStorageTxHistoryScreen]). */
    onOpenAddress: (String) -> Unit,
    /** Address Visibility for this account ([ColdStorageAddressVisibilityScreen]). */
    onOpenVisibility: (String) -> Unit,
) {
    val accounts by viewModel.accounts.collectAsState()
    val account = accounts.find { it.id == accountId }
    val addresses by viewModel.addresses.collectAsState()
    val isDiscovering by viewModel.isDiscovering.collectAsState()
    val discoveryProgress by viewModel.discoveryProgress.collectAsState()
    val isUserDiscovering by viewModel.isUserDiscovering.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val context = LocalContext.current
    var sendFromRow by remember { mutableStateOf<ColdStorageViewModel.AddressRow?>(null) }
    var qrRow by remember { mutableStateOf<ColdStorageViewModel.AddressRow?>(null) }
    var isGenerating by remember { mutableStateOf(false) }
    /** The quantum cards' ⋮ panel (iOS e36493c5; a half sheet before). */
    val cardMenu = remember { PanelMenu() }
    /** Add Quantum Address: the camera, then its name (iOS e36493c5 `ColdQuantumAddressAddSheet`). */
    var showAddQuantum by remember { mutableStateOf(false) }
    /** The quantum row whose number and chain on the unit are being edited. */
    var editNumberRow by remember { mutableStateOf<ColdStorageViewModel.AddressRow?>(null) }
    /** A funded quantum row the person asked to stop watching, while the confirmation is up. */
    var stopWatchingRow by remember { mutableStateOf<ColdStorageViewModel.AddressRow?>(null) }
    val quantumSpent by viewModel.quantumSpentAddresses.collectAsState()
    val pullRefreshState = rememberPullToRefreshState()
    // The row whose swipe-to-hide is open: one at a time, closed when the list scrolls.
    val listState = rememberLazyListState()
    var openSwipeRow by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress) openSwipeRow = null
    }

    // Only while the section shows: kept hidden in Kaspa Hub, a LaunchedEffect derived addresses
    // and rescanned on every Hub tab selection. Showing again reloads, which also covers any
    // activity skipped below while hidden (iOS 518fdc8c `onScreenPresence`, audit 2026-11-24 #23).
    val coldHubHidden = com.kachat.app.ui.screens.LocalHubSectionHidden.current
    val latestColdHubHidden by rememberUpdatedState(coldHubHidden)
    // Back within two minutes of the last full load: balances only (iOS 01f71184, smoothness L1).
    com.kachat.app.ui.screens.OnScreenPresence(appear = { viewModel.screenAppeared(accountId) }, disappear = {})

    // A receipt or spend on one of this account's addresses: its balances again, so the funds show
    // without a manual pull (iOS ColdStorageView's `.ownAddressUtxoActivity`), and on the unfiltered
    // `.ownAddressActivity` event too, through the same wait (iOS 1c54aa68); not while hidden in
    // the Hub. Two seconds after the last such change, and balances only: the scan, the used checks
    // and the name tags run on appear and pull (iOS d88891ea `reloadAfterActivity`, audit
    // 2026-11-27 L21). A newer change restarts the wait. Hidden, it doesn't collect at all, so it
    // doesn't count as a balance screen listening and Address Activity stops its beat pass when its
    // notifications are off (audit 2026-11-27 R5); showing again reloads.
    LaunchedEffect(accountId, coldHubHidden) {
        if (coldHubHidden) return@LaunchedEffect
        var pendingReload: kotlinx.coroutines.Job? = null
        // coins: only this account's addresses, anything while none is listed yet (iOS 1c54aa68 `concernsThisAccount`, M7)
        com.kachat.app.util.CoinActivityFilter.coldAccountReloads(
            viewModel.ownAddressActivity,
            viewModel.ownAddressActivityUnfiltered,
        ) { viewModel.addresses.value.map { it.address } }.collect {
            if (latestColdHubHidden) return@collect
            pendingReload?.cancel()
            pendingReload = launch {
                kotlinx.coroutines.delay(2_000)
                if (latestColdHubHidden || viewModel.isDiscovering.value) return@launch
                viewModel.refreshBalances(accountId)
            }
        }
    }

    // Pulling down is Discover Addresses, as on Manage Addresses (iOS b49a021d): it scans for
    // every address holding a balance or a username, then reloads; the spinner stays until it's
    // done, and a toast says what it found. A load already going is waited out first.
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            viewModel.isDiscovering.first { !it }
            val answered = kotlinx.coroutines.CompletableDeferred<Int>()
            viewModel.refreshAddresses(accountId, userInitiated = true) { count -> answered.complete(count) }
            val count = kotlinx.coroutines.withTimeoutOrNull(10 * 60_000L) {
                kotlinx.coroutines.coroutineScope {
                    // An answer that never comes (the account went away) still ends the pull.
                    val watcher = launch {
                        viewModel.isDiscovering.first { !it }
                        answered.complete(-1)
                    }
                    answered.await().also { watcher.cancel() }
                }
            }
            if (count == com.kachat.app.services.ColdStorageAddressDiscovery.BALANCES_UNAVAILABLE) {
                // a failed balance read found nothing for sure: never "No addresses found" (iOS f5def5c8)
                IosToasts.show(tr(R.string.send_failure_network_hint))
            } else if (count != null && count >= 0) {
                IosToasts.show(
                    when (count) {
                        0 -> tr(R.string.names54_no_addresses_balance_or_username_found)
                        1 -> tr(R.string.names54_found_one_address_balance_username)
                        else -> tr(R.string.names54_found_n_addresses_balance_username, count)
                    }
                )
            }
            pullRefreshState.endRefresh()
        }
    }

    val domainOwningAddresses by viewModel.domainOwningAddresses.collectAsState()
    val visibleAddresses = remember(addresses, domainOwningAddresses) {
        ColdStorageViewModel.sortedForList(addresses, domainOwningAddresses)
    }
    // Every address, hidden ones too, as the account's card on the list and Manage Addresses count
    // it: one rule (iOS d88891ea, audit 2026-11-27 L16). A funded address can't be hidden anyway.
    // Summed without overflowing on a server's numbers (L4).
    // nil while any address's balance is unknown: "--", never a partial sum (iOS e0ecf6ec)
    val totalBalanceSompi = remember(addresses) { ColdStorageViewModel.knownTotalSompi(addresses) }

    /** iOS hideAddress (the eye, the ⋮ or a swipe): the same per-account hidden flag Address
     *  Visibility edits. An address holding Kaspa stays, with a toast; the setter re-checks the
     *  live balance and refuses when it can't. */
    val hideRow: (ColdStorageViewModel.AddressRow) -> Unit = hide@{ row ->
        if (row.balanceSompi > 0L) {
            IosToasts.show(tr(R.string.cold_hide_funded_refused))
            return@hide
        }
        val index = viewModel.currentIndex(accountId, row) ?: return@hide
        viewModel.setColdVisibilityHidden(accountId, index, true) { ok ->
            if (ok) haptic(com.kachat.app.util.IosHaptic.SUCCESS)
            IosToasts.show(
                if (ok) tr(R.string.kp_address_hidden_reenable)
                else tr(R.string.kp_address_cant_be_hidden)
            )
        }
    }

    /** What a quantum address's ⋮ offers (iOS e36493c5 `quantumItems`). */
    val quantumItems: (ColdStorageViewModel.AddressRow) -> List<FloatingActionItem> = { row ->
        listOf(
            // A wrong number (or a change address given as a receive one) makes the unit refuse the
            // request: the person can put it right, or clear it to let the unit search (Q4).
            FloatingActionItem(
                context.getString(R.string.coldq_edit_number), Icons.Default.Numbers,
                hint = context.getString(R.string.coldq_edit_number_subtitle), showsHint = true,
            ) { editNumberRow = row },
            // As unchecking it in Address Visibility. Never an address holding Kaspa (`hideRow` says so).
            FloatingActionItem(
                tr(R.string.kp_hide_address), Icons.Default.VisibilityOff,
                hint = if (row.balanceSompi > 0L) tr(R.string.cold_hide_funded_refused) else tr(R.string.kp_address_row_hide_subtitle),
                showsHint = true,
            ) { hideRow(row) },
            // One added by mistake, or no longer wanted, goes from the account; its coins stay on chain
            // and it can be added again. With coins on it, only after saying so; an unknown balance may
            // be coins too (iOS e0ecf6ec).
            FloatingActionItem(
                context.getString(R.string.coldq_stop_watching), Icons.Default.RemoveCircleOutline,
                hint = context.getString(R.string.coldq_stop_watching_subtitle),
                startsGroup = true, isDestructive = true, showsHint = true,
            ) {
                if (row.balanceSompi > 0 || row.balanceUnknown) stopWatchingRow = row
                else viewModel.stopWatchingQuantumAddress(accountId, row.address)
            },
        )
    }

    // A sheet over the list, as iOS presents ColdSendFlowView; a swipe down closes it, except
    // while the signed transaction is going out.
    sendFromRow?.let { row ->
        var isSending by remember { mutableStateOf(false) }
        // however it closes (Done, Cancel, or a route after Sent, which never calls onDismissed), the balances are read
        // again (iOS 7612c310, audit 2026-12-08-6 L39)
        DisposableEffect(Unit) { onDispose { viewModel.refreshAddressesSoonAfterSend(accountId) } }
        IosFullSheet(
            onDismissed = { sendFromRow = null },
            swipeToDismiss = !isSending,
        ) { close ->
            ColdSendFlow(
                fromAddress = row.address,
                availableBalanceSompi = row.balanceSompi,
                viewModel = viewModel,
                onDone = close,
                presentedAsSheet = true,
                onSendingChange = { isSending = it },
            )
        }
    }

    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under the dock, as iOS's content runs on under its tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(account?.name ?: tr(R.string.kp_cold_storage_e1246), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                actions = {
                    // Address Visibility at the top right, as on Manage Addresses. The account's
                    // own actions (kpub, rename, alerts, remove) are on its card on the Cold
                    // Storage list (iOS b49a021d, owner 2026-11-27), not in here.
                    SheetBarIconButton(
                        Icons.Default.Checklist,
                        tr(R.string.kp_address_visibility_9c9a7),
                        onClick = {
                            haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                            onOpenVisibility(accountId)
                        },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .clipToBounds()
                .nestedScroll(pullRefreshState.nestedScrollConnection)
        ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            // The last address scrolls clear of the dock it runs under, and out from under the
            // floating button. No side padding here: the Total Balance card runs full width as
            // Manage Addresses shows it, and every card brings its own 16 in.
            contentPadding = PaddingValues(bottom = 16.dp + dockInset + 72.dp),
        ) {
            item {
                // Full width, as Manage Addresses shows its total (owner, 2026-11-22), with its
                // worth in your currency on mainnet.
                val total = totalBalanceSompi
                if (total != null) {
                    com.kachat.app.ui.screens.KaspaAddressBalanceCard(
                        label = stringResource(R.string.total_balance),
                        sompi = total,
                    )
                } else {
                    com.kachat.app.ui.screens.AddressBalanceCard(label = stringResource(R.string.total_balance), amount = "-- ${KaspaUnit.symbol}", detail = null)
                }
            }
            // While a pull-down scan runs: how far it is, under the Total Balance.
            val progressNow = discoveryProgress
            if (isUserDiscovering && progressNow != null) {
                item { ColdDiscoveryStatus(progressNow) }
            }

            if (isDiscovering && addresses.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) {
                        com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
                    }
                }
            } else if (visibleAddresses.isEmpty()) {
                item {
                    Text(
                        tr(R.string.kp_no_addresses_discovered_yet_15738),
                        color = LocalAppColors.current.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    )
                }
            } else {
                items(visibleAddresses, key = { it.index }) { row ->
                    // Swipe left to hide, as on Manage Addresses. An address holding Kaspa
                    // refuses with a toast (`hideRow`).
                    SwipeActionsRow(
                        key = row.index,
                        openKey = openSwipeRow,
                        onOpenKeyChange = { openSwipeRow = it },
                        enabled = true,
                        leadingActions = emptyList(),
                        trailingActions = listOf(
                            SwipeAction(Icons.Filled.VisibilityOff, stringResource(R.string.hide), LocalAppColors.current.warning) {
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_MEDIUM)
                                hideRow(row)
                            },
                        ),
                        trailingFullSwipe = true,
                    ) {
                        ColdAddressCard(
                            row = row,
                            ownsUsername = row.address in domainOwningAddresses,
                            quantumSpent = row.address.lowercase() in quantumSpent,
                            onCopy = {
                                clipboardManager.setText(AnnotatedString(row.address))
                                com.kachat.app.util.showAddressCopiedToast(context, row.address)
                            },
                            onSend = { if (row.balanceSompi > 0) sendFromRow = row },
                            onReceive = { qrRow = row },
                            // In place, as Manage Addresses: each keystroke saved; empty goes back
                            // to the default name.
                            onRenameChange = { text -> viewModel.setAddressLabel(accountId, row, text) },
                            // A regular address has only Hide left (owner, 2026-11-27: Send to
                            // Chatting Address isn't for Cold Storage), so the button hides it at
                            // once; a quantum one keeps the ⋮ for Edit Address Number and Stop
                            // Watching.
                            more = if (row.isQuantum) ManagedAddressMore.Menu(cardMenu) { quantumItems(row) }
                            else ManagedAddressMore.Hide { hideRow(row) },
                            onOpen = { onOpenAddress(row.address) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
        if (pullRefreshState.verticalOffset > 0f || pullRefreshState.isRefreshing) {
            PullToRefreshContainer(
                state = pullRefreshState,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }
        qrRow?.let { row ->
            // The shared receive screen, Kaspa only, in a sheet with Close (iOS 3d126db
            // ColdStorageAddressQRView).
            QrPageSheet(onDismiss = { qrRow = null }, white = false) {
                ColdStorageReceivePage(
                    address = row.address,
                    label = row.displayLabel,
                    balanceSompi = row.balanceSompi.takeUnless { row.balanceUnknown },
                    dismiss = QrPageDismiss.CLOSE,
                    onDismiss = { qrRow = null },
                )
            }
        }
        }
    }

    // The floating +, as on Manage Addresses: regular (the next unused address of the kpub) or
    // quantum-protected (KasSigner never exports its quantum kpub, since it would show every key those
    // addresses hide, so each is scanned from the unit) (iOS e36493c5; a half sheet before). Not while a
    // pull-down Discover is still writing the list.
    FloatingActionMenu(
        label = stringResource(R.string.addrcard_new_address),
        width = 312.dp,
        bottomInset = dockInset,
        items = listOf(
            FloatingActionItem(
                stringResource(R.string.addrcard_regular_address), Icons.Default.Add,
                hint = tr(R.string.kp_reveals_next_unused_address_account_kc), showsHint = true,
            ) {
                if (!isGenerating) {
                    isGenerating = true
                    viewModel.generateMoreAddresses(accountId) { index ->
                        isGenerating = false
                        if (index != null) IosToasts.show(tr(R.string.kp_address_number_ready, index)) else IosToasts.error(tr(R.string.shell54_new_address_failed))
                    }
                }
            },
            FloatingActionItem(
                stringResource(R.string.addrcard_quantum_protected_address), Icons.Outlined.Shield,
                hint = stringResource(R.string.coldq_add_action_subtitle), showsHint = true,
            ) { showAddQuantum = true },
        ),
        isBusy = isGenerating,
        isDisabled = isUserDiscovering,
    )
    PanelMenuOverlay(cardMenu)
    }

    if (showAddQuantum) {
        ColdQuantumAddressAddSheet(
            accountId = accountId,
            viewModel = viewModel,
            onAdded = { IosToasts.show(tr(R.string.coldq_added_toast)) },
            onDismiss = { showAddQuantum = false },
        )
    }

    editNumberRow?.let { row ->
        // the stored record, not the row, which may be from before an earlier edit
        val stored = remember(row.address) { viewModel.quantumRecord(row.address) }
        ColdQuantumNumberSheet(
            address = row.address,
            initialNumber = stored?.unitIndex ?: row.unitIndex,
            initialChain = stored?.chain ?: row.quantumChain,
            onDismiss = { editNumberRow = null },
            onSave = { number, chain ->
                viewModel.updateQuantumAddress(accountId, row.address, number, chain)
                editNumberRow = null
            },
        )
    }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-4 L6)
    val stopWatchingTarget = stopWatchingRow
    com.kachat.app.ui.components.PanelQuestion(
        question = stopWatchingTarget?.let { row ->
            com.kachat.app.ui.components.PanelMenu.Question(
                stringResource(R.string.coldq_stop_watching_title),
                KaspaUnit.label(stringResource(R.string.coldq_stop_watching_message, if (row.balanceUnknown) "--" else KaspaUnit.plain(row.balanceSompi))),
            )
        },
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.coldq_stop_watching), Icons.Default.VisibilityOff, isDestructive = true,
            ) { stopWatchingTarget?.let { viewModel.stopWatchingQuantumAddress(accountId, it.address) } },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { stopWatchingRow = null },
    )
}

/**
 * Address Visibility for one Cold Storage account (the same tool Manage Addresses has) — a
 * compact checkmark list of EVERY derived address, paged 50 at a time, so dozens can be toggled
 * off the main list in one sitting. The right arrow never runs out: future pages derive
 * addresses beyond the derived bound on the fly, and toggling one on raises the bound while
 * keeping the intermediate indices hidden. Funded addresses are locked visible. Shares
 * [ColdStorageDetailScreen]'s ViewModel instance (see KaChatApp.kt) so edits show on the detail
 * list the moment this screen pops.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColdStorageAddressVisibilityScreen(
    accountId: String,
    viewModel: ColdStorageViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val addresses by viewModel.addresses.collectAsState()
    var page by remember { mutableStateOf(0) }
    val pageSize = 50
    // The kpub's chain only: quantum entries sit at 1,000,000+ and have their own section on the
    // first page (iOS 961fc05a, audit 2026-11-25 Q5).
    val byIndex = remember(addresses) { addresses.filterNot { it.isQuantum }.associateBy { it.index } }
    val listMax = remember(addresses) { addresses.filterNot { it.isQuantum }.maxOfOrNull { it.index } ?: -1 }
    val quantumEntries = remember(addresses) { addresses.filter { it.isQuantum }.sortedBy { it.index } }
    // Lazily filled Used/Unused results for rows derived beyond the loaded list.
    val usedCache = remember { mutableStateMapOf<Int, Boolean>() }

    // Batch-load fresh balances on entry (one round trip for the whole derived list): the toggle
    // rule trusts rows THIS load confirms, letting every checkmark flip instantly with no
    // per-toggle network wait. Rows the load could not confirm fall back to the fail-closed
    // per-address check. Mirrors the spending checklist's same refresh-on-entry.
    LaunchedEffect(Unit) { viewModel.refreshAddresses(accountId) }

    val start = page * pageSize
    val end = start + pageSize - 1
    // The page's addresses derive off the main thread (EC math, 50 per page); until they land a
    // row reads "deriving...", as it already did for one that failed.
    val derivedPage by produceState<Map<Int, String>>(emptyMap(), accountId, page) {
        val range = start..end
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            range.associateWith { viewModel.coldAddressAt(accountId, it) ?: "" }
        }
    }
    val pageEntries = remember(byIndex, page, derivedPage) {
        (start..end).map { index ->
            byIndex[index] ?: ColdStorageViewModel.AddressRow(
                index = index,
                address = derivedPage[index] ?: "",
                balanceSompi = 0L,
                hasHistory = false,
                label = null,
                hidden = true
            )
        }
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(tr(R.string.kp_address_visibility_9c9a7), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                // iOS 26: only Done, semibold, on a glass capsule (iOS's confirmation action) -
                // the back arrow beside it did the same thing.
                actions = {
                    SheetBarButton(tr(R.string.kp_done_e9b45), onClick = onBack, emphasized = true, modifier = Modifier.padding(end = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LocalAppColors.current.background)
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { if (page > 0) page -= 1 }, enabled = page > 0) {
                    // backward and forward, mirrored in a right-to-left language (iOS 1c54aa68 `chevron.backward`)
                    Icon(
                        Icons.Default.ChevronLeft,
                        stringResource(R.string.previous),
                        tint = if (page > 0) KaspaTeal else LocalAppColors.current.textSecondary.copy(alpha = 0.4f),
                        modifier = Modifier.mirrorInRtl(),
                    )
                }
                Text(
                    "#$start - #$end",
                    color = LocalAppColors.current.textSecondary,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodySmall
                )
                IconButton(onClick = { page += 1 }) {
                    Icon(Icons.Default.ChevronRight, stringResource(R.string.next), tint = KaspaTeal, modifier = Modifier.mirrorInRtl())
                }
            }
        }
    ) { padding ->
        val listState = rememberLazyListState()
        // Turning the page keeps the scroll offset otherwise, so page 2 opened wherever page 1
        // was left - at the bottom, which is the only place the pager can be tapped from.
        LaunchedEffect(page) { listState.scrollToItem(0) }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (page == 0 && quantumEntries.isNotEmpty()) {
                item(key = "quantum-header") { ColdQuantumSectionHeader(stringResource(R.string.coldq_visibility_quantum_header)) }
                items(quantumEntries, key = { "q-" + it.address }) { entry ->
                    val funded = entry.balanceSompi > 0
                    val toggle: () -> Unit = {
                        if (!funded) {
                            viewModel.currentIndex(accountId, entry)?.let { index ->
                                viewModel.setColdVisibilityHidden(accountId, index, !entry.hidden)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(LocalAppColors.current.surface)
                            .clickable(onClick = toggle)
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .alpha(if (!entry.hidden) 1f else 0.55f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = toggle, modifier = Modifier.size(36.dp)) {
                            Icon(
                                if (!entry.hidden) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                if (!entry.hidden) "Visible" else "Hidden",
                                tint = if (!entry.hidden) KaspaTeal else LocalAppColors.current.textSecondary,
                                modifier = Modifier.alpha(if (funded) 0.45f else 1f),
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Filled.Shield, contentDescription = null, tint = LocalAppColors.current.success, modifier = Modifier.size(11.dp))
                                Text(
                                    ColdStorageManager.ColdQuantumAddress.defaultLabel(entry.quantumChain, entry.unitIndex),
                                    color = LocalAppColors.current.textSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                                entry.label?.takeIf { it.isNotBlank() }?.let { label ->
                                    Text(label, color = LocalAppColors.current.textSecondary, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                            Text(
                                "${entry.address.take(14)}...${entry.address.takeLast(6)}",
                                color = LocalAppColors.current.textPrimary,
                                fontSize = 13.sp,
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        if (funded) {
                            Text(
                                "${KaspaUnit.plain(entry.balanceSompi)} ${KaspaUnit.symbol}",
                                color = KaspaTeal,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Text(
                                if (entry.hasHistory) tr(R.string.kp_used_02c0e) else tr(R.string.kp_unused_41369),
                                color = if (entry.hasHistory) LocalAppColors.current.warning else LocalAppColors.current.success,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                item(key = "regular-header") { ColdQuantumSectionHeader(stringResource(R.string.addresses)) }
            }
            items(pageEntries, key = { it.index }) { entry ->
                val visible = entry.index <= listMax && !entry.hidden
                val funded = entry.balanceSompi > 0
                // Used-state for derived rows the list loader has never seen.
                if (entry.index > listMax && entry.address.isNotEmpty() && entry.index !in usedCache) {
                    LaunchedEffect(entry.index) {
                        // Only a real answer is cached. A null means the probe failed, and the row
                        // keeps its neutral badge and is asked again rather than claiming "Unused".
                        viewModel.hasColdAddressBeenUsed(accountId, entry.index)
                            ?.let { usedCache[entry.index] = it }
                    }
                }
                val used = if (entry.index <= listMax) entry.hasHistory else usedCache[entry.index]
                // The WHOLE row toggles, not just the checkmark. No primary-address rule here —
                // a watch-only kpub account has no primary; only "funded stays visible" applies.
                // iOS's toggle: a funded row does nothing, and a hide the live check refuses
                // leaves the row as it was.
                val toggleVisibility: () -> Unit = {
                    when {
                        funded -> Unit
                        entry.index > listMax ->
                            viewModel.revealColdAddress(accountId, entry.index)
                        else -> viewModel.setColdVisibilityHidden(accountId, entry.index, !entry.hidden)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(LocalAppColors.current.surface)
                        .clickable(onClick = toggleVisibility)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .alpha(if (visible) 1f else 0.55f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = toggleVisibility,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            if (visible) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            if (visible) "Visible" else "Hidden",
                            tint = if (visible) KaspaTeal else LocalAppColors.current.textSecondary
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "#${entry.index}",
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            entry.label?.takeIf { it.isNotBlank() }?.let { label ->
                                Text(label, color = LocalAppColors.current.textSecondary, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        Text(
                            if (entry.address.isNotEmpty()) "${entry.address.take(14)}...${entry.address.takeLast(6)}" else "deriving...",
                            color = LocalAppColors.current.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    when {
                        funded -> Text(
                            "${KaspaUnit.plain(entry.balanceSompi)} ${KaspaUnit.symbol}",
                            color = KaspaTeal,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        used != null -> Text(
                            if (used) tr(R.string.kp_used_02c0e) else tr(R.string.kp_unused_41369),
                            color = if (used) LocalAppColors.current.warning else LocalAppColors.current.success,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        // Not yet answered, or a probe that failed. iOS shows the same neutral
                        // placeholder rather than an empty gap where every other row has a badge.
                        else -> Text(
                            "…",
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * One address of a Cold Storage account on Manage Addresses' card (iOS b49a021d `addressRow`, owner
 * 2026-11-27): name, quantum tag, balance, worth, Used / Unused, then Copy, Send, Receive and Rename
 * (in place, [onRenameChange] once when the rename ends), and Tap to View History ([onOpen]). The top right
 * is [more]: an eye with a slash that hides a regular address at once, a ⋮ on a quantum one.
 * Used is a history, a balance or a username; "Unused" only when this session's live pass
 * confirmed the row, else "Checking" (a failed check must not pass for a fresh address).
 */
@Composable
private fun ColdAddressCard(
    row: ColdStorageViewModel.AddressRow,
    ownsUsername: Boolean,
    quantumSpent: Boolean,
    onCopy: () -> Unit,
    onSend: () -> Unit,
    onReceive: () -> Unit,
    onRenameChange: (String) -> Unit,
    more: ManagedAddressMore,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val used = row.hasHistory || row.balanceSompi > 0L || ownsUsername
    // a balance the read couldn't learn reads "--", never 0 (iOS e0ecf6ec, audit 2026-11-29)
    val knownBalance = row.balanceSompi.takeUnless { row.balanceUnknown }
    ManagedAddressCard(
        name = row.displayLabel,
        amount = managedKasAmount(knownBalance),
        canSend = row.balanceSompi > 0L,
        used = when {
            used -> ManagedAddressUsed.USED
            row.liveChecked -> ManagedAddressUsed.UNUSED
            else -> ManagedAddressUsed.CHECKING
        },
        ownsUsername = ownsUsername,
        // As Manage Addresses tells it: a quantum address is protected until a spend puts its key
        // on chain (orange once it holds Kaspa again); a regular one never is.
        quantum = QuantumProtection.of(row.isQuantum, quantumSpent, row.balanceSompi),
        detail = {
            knownBalance?.let { sompi ->
                kaspaFiatText(sompi)?.let { Text(it, color = LocalAppColors.current.textSecondary, fontSize = 15.sp) }
            }
        },
        onCopy = onCopy,
        onSend = onSend,
        onReceive = onReceive,
        rename = InlineRename(current = row.label ?: "", placeholder = row.defaultLabel, onChange = onRenameChange),
        more = more,
        onOpen = onOpen,
        modifier = modifier,
    )
}

/** While a pull-down scan runs: how far it is, under the Total Balance (iOS b49a021d
 *  `discoveryStatus`, as Manage Addresses'). */
@Composable
private fun ColdDiscoveryStatus(progress: ColdStorageAddressDiscovery.DiscoveryProgress) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp))
        Text(
            stringResource(R.string.checking_address_n, progress.checkingIndex),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        Text(
            if (progress.foundCount == 0) stringResource(R.string.names54_no_addresses_balance_or_username_yet)
            else stringResource(R.string.n_found_so_far, progress.foundCount),
            color = colors.textSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Adds one of a KasSigner's quantum-resistant (KCC-3) addresses to a Cold Storage account: the camera at
 * once, then its name (iOS e36493c5 `ColdQuantumAddressAddSheet`, owner 2026-12-03; a form before). Its
 * number on the unit is in the card's ⋮. The unit never hands over a kpub for these (it would show the
 * keys the addresses hide), so K watches each address it is given and the unit supplies the key's script
 * when it signs.
 */
@Composable
private fun ColdQuantumAddressAddSheet(
    accountId: String,
    viewModel: ColdStorageViewModel,
    onAdded: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val dismissKeyboard = rememberDismissSystemKeyboard()
    /** The checked address, once scanned or pasted: its naming step. */
    var address by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var errorText by remember { mutableStateOf<String?>(null) }
    val notQuantum = stringResource(R.string.coldq_error_not_quantum)
    val title = stringResource(R.string.coldq_add_title)
    // a scan's check reads the multisig addresses worked out here, never derives them on the main thread
    // (audit 2026-12-07 L14)
    LaunchedEffect(Unit) { runCatching { viewModel.prepareQuantumCheck() } }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        SendStepTransition(step = address, order = { if (it == null) 0 else 1 }, modifier = Modifier.fillMaxSize()) { named ->
            if (named == null) {
                QrScannerStep(
                    title = title,
                    hint = stringResource(R.string.panelsbb_scan_kcc3_qr),
                    // through UserFacingError, in the app's language (iOS 5d9bb760, audit 2026-12-01 M11)
                    refusal = { text ->
                        viewModel.checkQuantumAddress(accountId, text).exceptionOrNull()
                            ?.let { com.kachat.app.util.UserFacingError.message(it, notQuantum) }
                    },
                    onScanned = { text -> address = viewModel.checkQuantumAddress(accountId, text).getOrNull() },
                    onCancel = close,
                )
            } else {
                val back: () -> Unit = {
                    dismissKeyboard()
                    errorText = null
                    address = null
                }
                val add: () -> Unit = {
                    viewModel.addQuantumAddress(accountId, named, name).fold(
                        onSuccess = {
                            haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                            onAdded()
                            close()
                        },
                        onFailure = {
                            haptic(com.kachat.app.util.IosHaptic.ERROR)
                            errorText = com.kachat.app.util.UserFacingError.message(it, notQuantum)
                        },
                    )
                }
                val nameFocus = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(450)
                    runCatching { nameFocus.requestFocus() }
                }
                BackHandler(onBack = back)
                SendStepScreen(
                    title = title,
                    onCancel = close,
                    canContinue = true,
                    onContinue = add,
                    onBack = back,
                    continueTitle = stringResource(R.string.add),
                ) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SendStepQuestion(stringResource(R.string.panelsbb_name_this_address))
                        androidx.compose.foundation.text.BasicTextField(
                            value = name,
                            onValueChange = { name = it },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = colors.textPrimary, fontSize = 17.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                                imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                            ),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { add() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(nameFocus),
                            decorationBox = { inner ->
                                Box(Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp)) {
                                    if (name.isEmpty()) {
                                        Text(
                                            ColdStorageManager.ColdQuantumAddress.defaultLabel(ColdStorageManager.ColdQuantumAddress.CHAIN_RECEIVE, null),
                                            color = colors.textSecondary, fontSize = 17.sp, maxLines = 1,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )
                        Box(Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp)) { SendReviewAddress(named) }
                        errorText?.let { Text(it, color = colors.danger, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
}

/**
 * Edit Address Number: a quantum address's number and chain on the unit, when known (iOS 961fc05a
 * `ColdQuantumAddressNumberSheet`, `ColdQuantumNumberFields`).
 */
@Composable
private fun ColdQuantumNumberSheet(
    address: String,
    initialNumber: Long?,
    initialChain: Int,
    onDismiss: () -> Unit,
    onSave: (number: Long?, chain: Int) -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    var numberText by remember { mutableStateOf(initialNumber?.toString() ?: "") }
    var chain by remember { mutableStateOf(initialChain) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val notWhole = stringResource(R.string.coldq_number_not_whole)
    val tooLarge = stringResource(R.string.coldq_number_too_large)

    val save: () -> Unit = {
        when (val parsed = ColdQuantumNumber.parse(numberText)) {
            is ColdQuantumNumber.Parsed.Invalid -> errorText = if (parsed.tooLarge) tooLarge else notWhole
            is ColdQuantumNumber.Parsed.Value -> {
                onSave(parsed.number, chain)
                haptic(com.kachat.app.util.IosHaptic.SUCCESS)
            }
        }
    }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = true) { close ->
        Column(Modifier.fillMaxSize().background(colors.background)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SheetBarButton(stringResource(R.string.cancel), onClick = close)
                Text(
                    stringResource(R.string.coldq_edit_number),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                SheetBarButton(stringResource(R.string.save), onClick = save, emphasized = true)
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(top = 8.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    address,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(14.dp),
                )

                ColdQuantumSectionHeader(stringResource(R.string.coldq_number_header))
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.coldq_chain), color = colors.textPrimary, fontSize = 15.sp, modifier = Modifier.padding(end = 12.dp))
                        ColdSegmentedPicker(
                            titles = listOf(
                                stringResource(R.string.coldq_receive_address),
                                stringResource(R.string.coldq_change_address),
                            ),
                            selected = if (chain == ColdStorageManager.ColdQuantumAddress.CHAIN_CHANGE) 1 else 0,
                            onSelect = {
                                chain = if (it == 1) ColdStorageManager.ColdQuantumAddress.CHAIN_CHANGE
                                else ColdStorageManager.ColdQuantumAddress.CHAIN_RECEIVE
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    HorizontalDivider(color = colors.divider)
                    androidx.compose.foundation.text.BasicTextField(
                        value = numberText,
                        onValueChange = { numberText = it; errorText = null },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(color = colors.textPrimary, fontSize = 15.sp),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
                        ),
                        modifier = Modifier.fillMaxWidth(),
                        decorationBox = { inner ->
                            if (numberText.isEmpty()) Text(stringResource(R.string.coldq_optional), color = colors.textSecondary, fontSize = 15.sp)
                            inner()
                        },
                    )
                }
                ColdQuantumSectionFooter(stringResource(R.string.coldq_number_footer))
                errorText?.let {
                    Text(
                        it,
                        color = colors.danger,
                        fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(14.dp),
                    )
                }
            }
        }
    }
}

/** iOS's segmented Picker (as Portfolio draws it): the segments on a tinted track, the chosen one
 *  on a raised thumb. */
@Composable
internal fun ColdSegmentedPicker(titles: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val track = Color(0xFF767680).copy(alpha = if (colors.isDark) 0.24f else 0.12f)
    val thumb = if (colors.isDark) Color(0xFF636366) else Color.White
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(track)
            .padding(2.dp)
    ) {
        titles.forEachIndexed { index, title ->
            val active = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) thumb else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    title,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ColdQuantumSectionHeader(text: String) {
    Text(
        text.uppercase(java.util.Locale.getDefault()),
        color = LocalAppColors.current.textSecondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp),
    )
}

@Composable
private fun ColdQuantumSectionFooter(text: String) {
    Text(
        text,
        color = LocalAppColors.current.textSecondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = 16.dp),
    )
}

/**
 * The whole "send" round trip for one Cold Storage address, in steps as Send Kaspa (iOS wallet
 * 05db583 `ColdSendFlowView`): To, Amount (the app's keypad, "To" / "From Cold Storage" chips),
 * and the review, where only the fee (its Edit opens [SendFeeEditorScreen]) and coin control
 * change, ending in Build Unsigned Transaction. Then **Sign with KasSigner**: the unsigned
 * transaction as an animated KSPT QR for the device to scan and sign; Scan Signed Transaction
 * opens the scanner, and closing it without a scan returns to the QR. The signed transaction
 * scanned back is the **signed** screen ("Signed by KasSigner", the summary) with swipe up to
 * send: the BlockDAG, then Sent, or Failed with Try Again (back on it, still signed). Compound
 * opens on the review, its recipient and amount set. Every screen draws its own header; the
 * engine never sees a private key - signing happens entirely on the physical device.
 */
@Composable
private fun ColdSendFlow(
    fromAddress: String,
    availableBalanceSompi: Long,
    viewModel: ColdStorageViewModel,
    onDone: () -> Unit,
    // Pre-fills the recipient with fromAddress itself (a self-send) and auto-fills Max, for the
    // "Compound UTXOs" entry point — merges every UTXO at this address into one. Opens on the
    // review, which has no Back: editing the recipient away from fromAddress would defeat the
    // point of a compound send.
    isCompoundMode: Boolean = false,
    /** Inside an [IosFullSheet], as iOS presents it: the screens take no system insets of their
     *  own. */
    presentedAsSheet: Boolean = false,
    /** True while the signed transaction is going out: the presenting sheet refuses a swipe down
     *  (iOS `interactiveDismissDisabled`). */
    onSendingChange: (Boolean) -> Unit = {},
    priceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel()
) {
    val sendState by viewModel.sendState.collectAsState()
    val kaspaExplorer by viewModel.kaspaExplorer.collectAsState()
    val fiatPriceInCurrency by priceViewModel.currentPriceUsd.collectAsState()
    val fiatCurrencyCode by priceViewModel.currency.collectAsState()
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current
    val somethingWentWrong = tr(R.string.kp_something_went_wrong_kc)
    val screenTitle = stringResource(if (isCompoundMode) R.string.compound_utxos else R.string.send_from_cold_storage)
    var toAddress by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    val fiatAmountState = com.kachat.app.util.rememberKaspaFiatAmountState(onKasTextChange = { amountText = it })
    var showSignedScanner by remember { mutableStateOf(false) }
    var showRecipientScanner by remember { mutableStateOf(false) }
    var isEstimatingMax by remember { mutableStateOf(false) }
    /** The amount Max last set: while it's still the amount, a new fee works Max out again (iOS 03fbc59c, audit 2026-12-26 M4). */
    var maxSetAmount by remember { mutableStateOf<String?>(null) }
    var maxJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var maxProblem by remember { mutableStateOf<String?>(null) }
    // Coin control — null means automatic (greedy, largest-first) selection; non-null fixes the
    // exact input set the user picked instead.
    var manualUtxos by remember { mutableStateOf<List<UtxoEntry>?>(null) }
    var showCoinControl by remember { mutableStateOf(false) }
    // Compound mode only: true when this address holds more UTXOs than one KasSigner transaction
    // can merge at once (KsptCodec.MAX_INPUTS), so the user must run Compound again after this
    // round. Drives the "repeat to finish" note.
    var compoundHasMoreRounds by remember { mutableStateOf(false) }
    var feeTier by remember { mutableStateOf(FeeTier.NORMAL) }
    // A custom fee, as a per-gram rate (ColdSendFeeModel.customFeeRate); null for the tier's (iOS bf7867f7).
    var customFeeRateSompiPerGram by remember { mutableStateOf<Long?>(null) }
    // The fee editor's typed KAS (iOS feeDraft).
    var feeDraft by remember { mutableStateOf("") }
    val coroutineScope = rememberCoroutineScope()
    // Fetched once and reused for both the preview below and the actual build/estimate calls
    // (via feeRateOverrideSompi) — letting each of those independently fetch their own quote was
    // exactly why the fee shown before Build didn't match what the real transaction ended up
    // costing, whenever the live quote drifted between two separate fetches.
    var liveFeeRateSompiPerGram by remember { mutableStateOf<Long?>(null) }

    // iOS ColdSendFlowView.Step: the form (To, Amount, Review - Build keeps it up with the button
    // busy), the QR, the signed screen, or a failed build. The scanner is a sheet over the QR.
    var screen by remember { mutableStateOf<ColdSendScreen>(ColdSendScreen.Form) }
    // iOS FormStep: null until a step is chosen - To for a send, the review for a compound.
    var formStep by remember { mutableStateOf<ColdFormStep?>(null) }
    val currentFormStep = formStep ?: if (isCompoundMode) ColdFormStep.REVIEW else ColdFormStep.RECIPIENT
    val go: (ColdFormStep) -> Unit = { next ->
        focusManager.clearFocus()
        formStep = next
    }
    // The signed transaction going out (the swipe-up), and how it went.
    var isBroadcasting by remember { mutableStateOf(false) }
    var broadcastError by remember { mutableStateOf<String?>(null) }
    var broadcastOutcomeUnknown by remember { mutableStateOf(false) }
    // the presenting sheet refuses a swipe down while the signed transaction goes out, and while the KasSigner signs it (its
    // QR shown, its reply scanned, the signed one waiting to go): never swiped or routed away then, so the unsigned
    // transaction isn't lost mid-signing (iOS 7612c310 `isMidSigning`, audit 2026-12-08-6 L39)
    val isMidSigning = screen is ColdSendScreen.Qr || screen is ColdSendScreen.Signed
    LaunchedEffect(isBroadcasting, isMidSigning) { onSendingChange(isBroadcasting || isMidSigning) }
    com.kachat.app.ui.HoldsRoutes(isMidSigning)
    var sentTransaction by remember { mutableStateOf<SentTransaction?>(null) }
    /** Sending from a KasSigner quantum-resistant (KCC-3) address: every coin goes, the change (or
     *  a compound) goes to another quantum address, and the request is KSPT 0x06 (iOS 961fc05a). */
    val isQuantumSource = remember(fromAddress) { ColdStorageManager.isScriptHashAddress(fromAddress) }
    /** Compound into the address itself; a quantum address compounds into a fresh one instead. */
    val compoundsIntoItself = isCompoundMode && !isQuantumSource
    val sigScriptSize = remember(fromAddress) { ColdStorageSendEngine.signatureScriptSize(fromAddress) }

    /** The amount is what Max set (or Compound's, which is always Max) (iOS 03fbc59c). */
    fun usedMax(): Boolean = if (isCompoundMode) manualUtxos != null else maxSetAmount != null && maxSetAmount == amountText

    /** Works Max out for [recipient], canceling the estimate before it. The rate and the coins are read as they are after
     *  the change that asked for this (iOS 03fbc59c `setMaxAmount`). */
    fun startMax(recipient: String) {
        isEstimatingMax = true
        maxJob?.cancel()
        maxJob = coroutineScope.launch {
            // Room for the fee at the chosen per-gram rate (iOS bf7867f7)
            val rate = com.kachat.app.util.ColdSendFeeModel.chosenFeeRate(
                liveFeeRateSompiPerGram ?: com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM,
                feeTier.multiplier, customFeeRateSompiPerGram,
            )
            try {
                val maxSompi = viewModel.estimateMaxAmount(fromAddress, rate, manualUtxos, 1L, null, toAddress = recipient)
                ensureActive()
                // exact to the sompi (iOS e0ecf6ec, audit 2026-11-29): a Double lost the last
                // sompi on a large balance and could ask for more than Max
                maxSetAmount = fiatAmountState.setMaxSompi(maxSompi, fiatPriceInCurrency)
                isEstimatingMax = false
            } catch (e: Exception) {
                // a newer estimate took its place, or the screen closed: nothing touched
                ensureActive()
                // the old amount is over what's there at the new fee: none, and the next fee or coin change asks again
                fiatAmountState.onDisplayTextChange("", fiatPriceInCurrency)
                amountText = ""
                maxSetAmount = ""
                isEstimatingMax = false
                maxProblem = com.kachat.app.util.UserFacingError.message(e, somethingWentWrong)
            }
        }
    }

    LaunchedEffect(Unit) {
        liveFeeRateSompiPerGram = viewModel.fetchQuotedFeeRateSompiPerGram()
        if (isCompoundMode) {
            if (isQuantumSource) {
                // Compounding reveals the key, so the merged coin must not stay here (Q6).
                val fresh = viewModel.reserveQuantumCompoundDestination(fromAddress)
                if (fresh == null) {
                    screen = ColdSendScreen.Failed(viewModel.quantumCompoundNeedsFreshAddressMessage())
                    return@LaunchedEffect
                }
                toAddress = fresh
            } else {
                toAddress = fromAddress
            }
            // Fix the input set to the largest <=8 UTXOs — the most one KasSigner-signable
            // transaction can hold — then Max the amount for exactly that set. Without this cap,
            // Max spans every UTXO at the address and the build fails with "too many inputs" the
            // moment it holds more than 8. `compoundHasMoreRounds` records whether another round
            // is needed afterward. Inputs that can't be read are Something Went Wrong, as iOS's
            // setupCompoundInputs.
            val compound = try {
                viewModel.compoundInputs(fromAddress)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                screen = ColdSendScreen.Failed(com.kachat.app.util.UserFacingError.message(e, somethingWentWrong))
                return@LaunchedEffect
            }
            manualUtxos = compound.utxos
            compoundHasMoreRounds = compound.hasMore
            // a compound pays itself: priced at its own script (iOS 5848fb0)
            startMax(toAddress)
        }
    }

    // Closed before the send went out: a change address it reserved goes back to the pool.
    DisposableEffect(Unit) {
        onDispose { viewModel.closeColdSend() }
    }

    // The one exact parser for typed KAS (iOS 16b64bc): comma or dot, at most 8 decimals. Zero is
    // no amount, as iOS's amountSompi.
    val amountSompi = KaspaUnit.sompiFromUserText(amountText)?.takeIf { it > 0L }
    // Only an address of the network the app runs on (iOS ce20e87).
    val isValidRecipient = remember(toAddress) { KaspaAddress.isValidOnActiveNetwork(toAddress.trim()) }

    // Debounced live preview of what automatic selection would pick for the current amount/fee —
    // see the LaunchedEffect below. Non-null only while still fresh for the current amount/fee;
    // cleared immediately on any relevant change so a stale preview is never shown or built with.
    var previewSelection by remember { mutableStateOf<com.kachat.app.util.ColdSendFeeModel.Preview?>(null) }

    val referenceMass1Input = remember {
        com.kachat.app.util.KaspaMass.calculateMass(numInputs = 1, outputScriptLens = listOf(34, 34), payloadSize = 0)
    }
    // Same live-or-minimum rate the engine's own nil-override default falls back to — using it
    // here too (instead of always assuming the bare protocol minimum) means the "Normal" preview
    // matches what a nil-override build would actually charge whenever the network's live quote
    // is currently above the minimum.
    val baseFeeRateSompiPerGram = liveFeeRateSompiPerGram ?: com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM

    // The per-gram rate this send is priced and built at, kept apart from any preview: the base rate
    // times the tier's multiplier, or the custom fee's rate, never under the base (iOS bf7867f7, audit
    // 2026-12-07 H1). The preview, Max and Build all charge it, with no extra, on the coins they
    // spend, so the Review's fee is what's charged; a preview's fee is never turned back into a rate.
    val feeRateOverrideSompi: Long = com.kachat.app.util.ColdSendFeeModel.chosenFeeRate(
        baseFeeRateSompiPerGram, feeTier.multiplier, customFeeRateSompiPerGram
    )

    // A quantum source's inputs carry the 101-byte script (iOS 961fc05a).
    fun massFor(inputs: Int) = com.kachat.app.util.KaspaMass.calculateMass(
        numInputs = inputs, outputScriptLens = listOf(34, 34), payloadSize = 0,
        sigScriptLens = com.kachat.app.util.KaspaMass.sigScriptLensFor(inputs, sigScriptSize)
    )
    // The mass the Review's fee is for (iOS bf7867f7 `pricedMass`): coin control's coins; a fresh
    // automatic preview's fee over the rate it was priced at; with neither yet, the 1-input
    // reference mass, a guess shown with "~".
    val pricedMass = when {
        !manualUtxos.isNullOrEmpty() -> {
            val coins = manualUtxos!!
            val compute = massFor(coins.size)
            // The larger of compute and storage mass, as the build prices it (`repricedForStorage`): a small send from a big
            // coin is charged on storage mass (iOS 953af3a1, audit 2026-12-21 M1). The change is estimated at the base rate's fee.
            val amount = amountSompi
            val total = com.kachat.app.util.UtxoMath.checkedTotal(coins.map { it.utxoEntry.amount })
            if (amount == null || total == null) compute else {
                val fee = com.kachat.app.util.KaspaMass.calculateFee(compute, baseFeeRateSompiPerGram)
                val change = if (total > com.kachat.app.util.UtxoMath.addingSaturated(amount, fee)) total - amount - fee else 0L
                val storage = com.kachat.app.util.KaspaMass.storageMass(
                    coins.map { it.utxoEntry.amount }, if (change > 0) listOf(amount, change) else listOf(amount)
                )
                maxOf(compute, storage)
            }
        }
        previewSelection != null -> com.kachat.app.util.ColdSendFeeModel.previewMass(
            previewSelection!!.baseFeeSompi,
            maxOf(feeRateOverrideSompi, com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM),
        ) ?: massFor(previewSelection!!.utxos.size)
        isQuantumSource -> massFor(1)
        else -> referenceMass1Input
    }
    // The network's minimum for the transaction shown (the fee editor's floor).
    val defaultFeeSompi = com.kachat.app.util.KaspaMass.calculateFee(pricedMass, baseFeeRateSompiPerGram)
    // The fee shown on the Review, display only: the preview's (or coin control's) exact fee at the
    // chosen rate, which is what the build charges for the same coins. Change too small to keep goes
    // to the fee, and the Review counts it (iOS 953b255 `SendFeeEstimate`).
    val manualFeeSompi = remember(manualUtxos, amountSompi, feeRateOverrideSompi) {
        val coins = manualUtxos?.takeIf { it.isNotEmpty() }
        if (coins != null && amountSompi != null && amountSompi > 0) {
            com.kachat.app.util.ColdSendFeeModel.manualTotalFee(coins, amountSompi, feeRateOverrideSompi, 0L, signatureScriptSize = sigScriptSize)
        } else null
    }
    val effectiveFeeSompi = manualFeeSompi
        ?: previewSelection?.takeIf { manualUtxos == null }?.let { it.totalFeeSompi + it.foldedChangeSompi }
        ?: com.kachat.app.util.KaspaMass.calculateFee(pricedMass, feeRateOverrideSompi)

    // Debounced (400ms) — cancels and restarts automatically whenever any key changes, so a
    // burst of typing doesn't fire a network call per keystroke. No-ops entirely once coin
    // control is active (manualUtxos != null) since that already knows its exact count.
    // (The preview's LaunchedEffect sits below effectiveAddress: it prices the real recipient.)

    var isResolvingKns by remember { mutableStateOf(false) }
    var knsResolvedAddress by remember { mutableStateOf<String?>(null) }
    var knsResolvedDomain by remember { mutableStateOf<String?>(null) }
    var knsError by remember { mutableStateOf<String?>(null) }
    // Every service's answer for a typed name and the one in use: the rest go under "Other
    // domains" (iOS 6ac48a7).
    var nameResolutions by remember { mutableStateOf<List<com.kachat.app.services.NameResolution>>(emptyList()) }
    var selectedTld by remember { mutableStateOf<com.kachat.app.services.NameServiceTLD?>(null) }
    // Use one service's answer (the priority one, or a pick from "Other domains").
    val selectResolution: (com.kachat.app.services.NameResolution) -> Unit = { resolution ->
        resolution.address?.let {
            knsResolvedAddress = it
            knsResolvedDomain = resolution.display
            selectedTld = resolution.tld
            knsError = null
        }
    }
    // Debounced KNS domain resolution - lets typing "name.kas" here resolve the same way Create
    // Chat's own address field already does. Skipped entirely in compound mode, where the
    // recipient is always the locked self-address, never user-typed.
    val resolveContext = LocalContext.current
    LaunchedEffect(toAddress) {
        knsResolvedAddress = null
        knsResolvedDomain = null
        knsError = null
        nameResolutions = emptyList()
        selectedTld = null
        if (isCompoundMode) {
            isResolvingKns = false
            return@LaunchedEffect
        }
        val trimmed = toAddress.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("kaspa:", ignoreCase = true) ||
            trimmed.startsWith("kaspatest:", ignoreCase = true) || !com.kachat.app.services.NameServicesClient.looksLikeName(trimmed)
        ) {
            isResolvingKns = false
            return@LaunchedEffect
        }
        isResolvingKns = true
        kotlinx.coroutines.delay(500)
        // Every name service, in priority: the ending typed, else .kachat only (the others wait
        // under Other domains, iOS 5a5122d). The resolved line names which one answered; the
        // others are offered under "Other domains" (iOS 6ac48a7).
        val results = viewModel.resolveEverywhere(trimmed)
        nameResolutions = results
        isResolvingKns = false
        val primary = com.kachat.app.services.NameServicesClient.primary(results, trimmed)
        if (primary?.address != null) {
            selectResolution(primary)
        } else {
            knsError = com.kachat.app.services.NameServicesClient.notFoundMessage(resolveContext, trimmed, results)
        }
    }
    // The actual address to use (resolved from a KNS domain, or the direct input) - same
    // precedence as Create Chat's own address field.
    val effectiveAddress = knsResolvedAddress ?: toAddress
    // Priced at the recipient's real script (35 bytes for a quantum address), 34 until there is a
    // valid one, so the preview's fee is what the build charges for the same coins (iOS 5848fb0).
    val pricedRecipient = effectiveAddress.trim()
    LaunchedEffect(amountSompi, feeTier, customFeeRateSompiPerGram, liveFeeRateSompiPerGram, manualUtxos, pricedRecipient) {
        previewSelection = null
        if (manualUtxos == null && amountSompi != null && amountSompi > 0) {
            kotlinx.coroutines.delay(400)
            // at the chosen rate, no extra (iOS bf7867f7)
            previewSelection = viewModel.previewAutomaticSelection(
                fromAddress, amountSompi, feeRateOverrideSompi, 1L, null,
                toAddress = pricedRecipient.takeIf { it.isNotEmpty() }
            )
        }
    }
    // a name's answer counts only as a valid address of this network (iOS 5848fb0)
    val hasValidRecipient = knsResolvedAddress?.let { KaspaAddress.isValidOnActiveNetwork(it) } ?: (isValidRecipient && !isResolvingKns)
    // an Inheritance Vault's address whose date has passed, or a deleted vault's (iOS af4a0aff, `InheritanceManager.refusal`)
    val inheritanceContext = androidx.compose.ui.platform.LocalContext.current
    val inheritanceRefusal: String? = if (!hasValidRecipient) null else remember(effectiveAddress, formStep) {
        runCatching { com.kachat.app.services.covenants.inheritanceManager(inheritanceContext).refusal(effectiveAddress.trim())?.message }.getOrNull()
    }
    val inheritanceNote: String? = if (!hasValidRecipient || compoundsIntoItself) null else remember(effectiveAddress) {
        runCatching { com.kachat.app.services.covenants.inheritanceManager(inheritanceContext).depositNote(effectiveAddress.trim()) }.getOrNull()
    }
    val canBuild = hasValidRecipient && amountSompi != null && inheritanceRefusal == null
    val exceedsBalance = amountSompi != null && amountSompi > availableBalanceSompi
    // What the swipe-up and Sent name as the recipient: a resolved name as the name. A compound
    // is a self-send, so it names none.
    val recipientLabel = if (isCompoundMode) null else (knsResolvedDomain ?: effectiveAddress.trim()).takeIf { it.isNotEmpty() }

    /** "Use a High Fee?" is up for the Review's Build (iOS 1c54aa68, audit 2026-12-10-2 M1). */
    var askHighFee by remember { mutableStateOf(false) }
    /** The fee "Use a High Fee?" was said yes to for this Build tap: a built one no larger isn't asked about again, a larger
     *  one is (iOS 953af3a1 `highFeeAgreedSompi`). */
    var highFeeAgreedSompi by remember { mutableStateOf(0L) }
    /** Built with a fee past 1 KAS nobody was asked about: it waits here for "Use a High Fee?" (iOS 953af3a1 `highFeeBuilt`,
     *  audit 2026-12-21 M1). */
    var highFeeBuilt by remember { mutableStateOf<ColdSendScreen.Qr?>(null) }

    // The build's outcome moves the form on: the QR once built, Something Went Wrong if it
    // failed. The broadcast's outcome is the signed screen's Sent or Failed.
    LaunchedEffect(sendState) {
        val state = sendState
        if (screen == ColdSendScreen.Form) {
            when (state.step) {
                ColdStorageViewModel.ColdSendStep.SHOWING_QR -> {
                    val built = ColdSendScreen.Qr(state.qrFrames, state.feeSompi, state.quantum)
                    // The Review's fee is an estimate: the built one past 1 KAS, not asked about, asks before the
                    // KasSigner sees it (iOS 953af3a1, audit 2026-12-21 M1)
                    if (state.feeSompi > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI && state.feeSompi > highFeeAgreedSompi) {
                        highFeeBuilt = built
                        askHighFee = true
                    } else {
                        screen = built
                    }
                }
                ColdStorageViewModel.ColdSendStep.FAILED -> screen = ColdSendScreen.Failed(state.errorMessage ?: somethingWentWrong)
                else -> Unit
            }
        } else if (isBroadcasting) {
            when (state.step) {
                ColdStorageViewModel.ColdSendStep.SUCCESS -> {
                    isBroadcasting = false
                    sentTransaction = state.txId?.let { txId ->
                        SentTransaction(txId = txId, amountSompi = amountSompi?.takeIf { !isCompoundMode }, recipient = recipientLabel)
                    }
                }
                ColdStorageViewModel.ColdSendStep.FAILED -> {
                    isBroadcasting = false
                    broadcastError = state.errorMessage
                    broadcastOutcomeUnknown = state.outcomeUnknown
                }
                else -> Unit
            }
        }
    }

    // Back on the form as it was (the QR's Back, a failure's Try Again): a new Build starts over,
    // so the built transaction is let go.
    val backToForm: () -> Unit = {
        viewModel.resetColdSendState()
        screen = ColdSendScreen.Form
    }

    val buildTransaction: () -> Unit = {
        amountSompi?.let {
            // Real coin control (explicit user selection) wins if set; otherwise, if a fresh
            // automatic-selection preview is available, pass its exact UTXO set through too -
            // guaranteeing the fee just shown on this screen and the fee the real build produces
            // are the same number, not just close. Re-resolved against a fresh fetch inside
            // buildUnsignedTransaction either way, so this is never stale-unsafe.
            val utxosForBuild = manualUtxos ?: previewSelection?.utxos
            // the preview's coins, not a pick: the build may lead with a "Not confirmed" coin (iOS 3d126db)
            val previewed = manualUtxos == null && previewSelection != null
            // the chosen per-gram rate, no extra (iOS bf7867f7)
            viewModel.startColdSend(fromAddress, effectiveAddress.trim(), it, feeRateOverrideSompi, utxosForBuild, 0L, previewed, isCompound = isCompoundMode)
        }
    }

    // The swipe let go: the signed transaction goes out (iOS broadcast(unsignedTx:decoded:)). A
    // debug build can be made to fail it on purpose first, as iOS's SendFailureSimulation.
    val broadcast: (ByteArray) -> Unit = { signedKspt ->
        isBroadcasting = true
        broadcastError = null
        broadcastOutcomeUnknown = false
        coroutineScope.launch {
            if (SendFailureSimulation.isEnabled) {
                kotlinx.coroutines.delay(SendFailureSimulation.DELAY_MS)
                isBroadcasting = false
                broadcastError = SendFailureSimulation.error().message
            } else {
                viewModel.onSignedKsptScanned(signedKspt)
            }
        }
    }

    val setMaxAmount: () -> Unit = { if (hasValidRecipient) startMax(effectiveAddress.trim()) }

    // A new fee takes another bite out of a Max: it's worked out again, or the total goes over what's there and building it
    // fails (iOS 03fbc59c `feeRateChanged`, audit 2026-12-26 M4).
    LaunchedEffect(feeTier, customFeeRateSompiPerGram, liveFeeRateSompiPerGram) {
        if (usedMax()) setMaxAmount()
    }

    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.max), maxProblem) { maxProblem = null }

    // The recipient scanner and coin control are sheets over the send, as iOS's ColdSendFlowView
    // presents its QRScannerView and CoinControlView.
    if (showRecipientScanner) {
        QrScannerSheet(
            onScanned = { scanned -> toAddress = com.kachat.app.util.KaspaAddress.fromScanned(scanned) },
            onDismiss = { showRecipientScanner = false }
        )
    }

    // iOS's MultiFrameQRScannerView, a sheet over the QR: a complete scan is read and opens the
    // signed screen (one that can't be read is Something Went Wrong); closed without one, the
    // QR is still there.
    if (showSignedScanner) {
        MultiFrameQrScannerSheet(
            isComplete = { KsptCodec.looksLikeKspt(it) },
            onComplete = { bytes ->
                (screen as? ColdSendScreen.Qr)?.let { qr ->
                    KsptCodec.decode(bytes).fold(
                        onSuccess = {
                            broadcastError = null
                            sentTransaction = null
                            screen = ColdSendScreen.Signed(qr.frames, qr.feeSompi, bytes, qr.quantum)
                        },
                        onFailure = { e ->
                            screen = ColdSendScreen.Failed(
                                com.kachat.app.util.UserFacingError.message(e, "Couldn't read the signed transaction")
                            )
                        },
                    )
                }
            },
            onDismiss = { showSignedScanner = false }
        )
    }

    if (showCoinControl) {
        ColdCoinControlSheet(
            fromAddress = fromAddress,
            fetchUtxos = { addr -> viewModel.fetchUtxosForCoinControl(addr) },
            // the build leaves out immature mining rewards, covenant-bound coins and coins a send
            // just spent: listed greyed out with why (iOS 5848fb0)
            fetchCoinsWithReasons = { addr -> viewModel.fetchCoinControlCoins(addr) },
            initialSelection = manualUtxos,
            onDone = { selection ->
                // other coins hold another Max (iOS 03fbc59c)
                val wasMax = usedMax()
                manualUtxos = selection
                if (wasMax) setMaxAmount()
            },
            onDismiss = { showCoinControl = false },
            // KasSigner signs at most this many inputs per transaction.
            maxSelection = com.kachat.app.util.KsptCodec.MAX_INPUTS,
            // a spending address's labels (Manage Addresses) or a KasSigner address's (iOS 148a5331)
            utxoLabels = remember(fromAddress) { viewModel.getCoinControlLabels(fromAddress) },
        )
    }

    // The summary's To and From rows (iOS summaryCard / the review's card).
    // Both sides with their picture, name and full address (iOS 46bde0ad `SendReviewParty`,
    // owner 2026-12-01); a compound into itself keeps its To row.
    val toRow: @Composable () -> Unit = {
        if (compoundsIntoItself) {
            ColdReviewRow(stringResource(R.string.to)) {
                Text(tr(R.string.kp_this_address_consolidating_d0ba3), color = colors.textPrimary, fontSize = 15.sp, textAlign = TextAlign.End)
            }
        } else {
            SendReviewParty(label = stringResource(R.string.to), address = effectiveAddress, name = knsResolvedDomain, isRecipient = true)
        }
    }
    val fromRow: @Composable () -> Unit = {
        SendReviewParty(label = stringResource(R.string.from), address = fromAddress, fallbackName = stringResource(R.string.cold_storage))
    }
    // To, From, the fee and the total, as built (iOS summaryCard).
    val summaryCard: @Composable (Long) -> Unit = { feeSompi ->
        SendReviewCard {
            toRow()
            HorizontalDivider(color = colors.divider)
            fromRow()
            HorizontalDivider(color = colors.divider)
            ColdReviewRow(stringResource(R.string.network_fee)) {
                Text("${KaspaUnit.plain(feeSompi)} ${KaspaUnit.symbol}", color = colors.textPrimary, fontSize = 15.sp, style = ColdTabularDigits)
            }
            amountSompi?.let {
                HorizontalDivider(color = colors.divider)
                ColdReviewRow(stringResource(R.string.total)) {
                    Text(
                        "${KaspaUnit.plain(it + feeSompi)} ${KaspaUnit.symbol}",
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = ColdTabularDigits,
                    )
                }
            }
        }
    }

    AnimatedContent(
        targetState = screen,
        contentKey = { it::class },
        transitionSpec = {
            // As iOS animates its steps: the signed screen comes in from the trailing edge over
            // the QR, and the QR's Back slides it out to the leading edge as the form fades in. The
            // rest (built, failed, the signed screen's Back) change at once.
            val initial = initialState
            val target = targetState
            when {
                initial is ColdSendScreen.Qr && target is ColdSendScreen.Signed ->
                    slideInHorizontally(ColdSendStepSpring) { it } togetherWith slideOutHorizontally(ColdSendStepSpring) { -it }
                initial is ColdSendScreen.Qr && target == ColdSendScreen.Form ->
                    fadeIn(spring(dampingRatio = 0.9f, stiffness = 247f)) togetherWith slideOutHorizontally(ColdSendStepSpring) { -it }
                else -> EnterTransition.None togetherWith ExitTransition.None
            }
        },
        label = "coldSendScreen",
        modifier = Modifier.fillMaxSize(),
    ) { shown ->
        when (shown) {
            ColdSendScreen.Form -> AnimatedContent(
                targetState = currentFormStep,
                transitionSpec = {
                    // iOS: the next step moves in from the trailing edge, Back brings one in from the leading
                    val forward = targetState.ordinal > initialState.ordinal
                    (slideInHorizontally(ColdSendStepSpring) { if (forward) it else -it } togetherWith
                        slideOutHorizontally(ColdSendStepSpring) { if (forward) -it else it })
                },
                label = "coldSendFormStep",
                modifier = Modifier.fillMaxSize(),
            ) { step ->
                when (step) {
                    // MARK: To
                    ColdFormStep.RECIPIENT -> SendStepScreen(
                        title = screenTitle,
                        onCancel = onDone,
                        canContinue = hasValidRecipient && inheritanceRefusal == null,
                        onContinue = { go(ColdFormStep.AMOUNT) },
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp)
                                .padding(top = 12.dp, bottom = 24.dp),
                        ) {
                            SendStepQuestion(tr(R.string.kp_who_are_you_sending_to_2a7f1))
                            SendRecipientCard(
                                input = toAddress,
                                onInputChange = { toAddress = it },
                                isResolving = isResolvingKns,
                                resolvedAddress = knsResolvedAddress,
                                resolvedName = knsResolvedDomain,
                                nameResolutions = nameResolutions,
                                selectedTld = selectedTld,
                                onSelectResolution = selectResolution,
                                lookupError = inheritanceRefusal ?: knsError,
                                isValidAddress = isValidRecipient,
                                onScan = { showRecipientScanner = true },
                                focusOnAppear = true,
                            )
                        }
                    }

                    // MARK: Amount
                    ColdFormStep.AMOUNT -> SendStepScreen(
                        title = screenTitle,
                        onBack = { go(ColdFormStep.RECIPIENT) },
                        onCancel = onDone,
                        continueTitle = tr(R.string.kp_review_e29a7),
                        canContinue = canBuild && !exceedsBalance && !isEstimatingMax,
                        onContinue = { go(ColdFormStep.REVIEW) },
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp)
                                .padding(top = 4.dp),
                        ) {
                            SendStepChip(
                                label = stringResource(R.string.to),
                                value = knsResolvedDomain ?: effectiveAddress,
                                isAddress = knsResolvedDomain == null,
                            )
                            SendStepChip(label = stringResource(R.string.from), value = stringResource(R.string.cold_storage))
                        }
                        KaspaKeypadAmountEntry(
                            fiatAmountState = fiatAmountState,
                            priceInCurrency = fiatPriceInCurrency,
                            currencyCode = fiatCurrencyCode,
                            onMax = setMaxAmount,
                            isEstimatingMax = isEstimatingMax,
                            maxEnabled = hasValidRecipient,
                            footnote = if (exceedsBalance) {
                                tr(R.string.kp_this_is_more_than_the_address_7676b)
                            } else {
                                KaspaUnit.label("Available: ${String.format(Locale.US, "%.8f", availableBalanceSompi / 100_000_000.0)} KAS")
                            },
                            footnoteIsError = exceedsBalance,
                            modifier = Modifier.weight(1f),
                        )
                    }

                    // MARK: Review
                    ColdFormStep.REVIEW -> {
                        val isBuilding = sendState.step == ColdStorageViewModel.ColdSendStep.BUILDING
                        // A tap, not a swipe: this only builds the transaction for KasSigner to sign.
                        SendStepScreen(
                            title = if (isCompoundMode) screenTitle else tr(R.string.kp_review_e29a7),
                            onBack = if (isCompoundMode) null else ({ go(ColdFormStep.AMOUNT) }),
                            onCancel = onDone,
                            // (iOS 46bde0ad "Building the transaction…")
                            continueTitle = if (isBuilding) stringResource(R.string.token_building_transaction) else stringResource(R.string.build_unsigned_transaction),
                            // held while Max is worked out again (iOS 03fbc59c)
                            canContinue = canBuild && !isBuilding && !isEstimatingMax,
                            // a fee past 1 KAS asks "Use a High Fee?" before the KasSigner is handed anything to sign
                            // (iOS 1c54aa68 `buildAfterFeeCheck`, audit 2026-12-10-2 M1)
                            onContinue = {
                                highFeeAgreedSompi = 0L
                                highFeeBuilt = null
                                if (effectiveFeeSompi > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI) askHighFee = true
                                else buildTransaction()
                            },
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 20.dp)
                                    .padding(top = 12.dp, bottom = 24.dp),
                            ) {
                                ColdSendAmountHeadline(
                                    caption = if (isCompoundMode) tr(R.string.kp_consolidating_f7afc) else tr(R.string.kp_you_re_sending_e8358),
                                    amountSompi = amountSompi,
                                    showsProgressWhenEmpty = true,
                                    modifier = Modifier.padding(top = 8.dp),
                                )

                                SendReviewCard {
                                    toRow()
                                    HorizontalDivider(color = colors.divider)
                                    fromRow()
                                    HorizontalDivider(color = colors.divider)
                                    ColdReviewRow(stringResource(R.string.total)) {
                                        if (amountSompi != null) {
                                            Text(
                                                "~${KaspaUnit.plain(amountSompi + effectiveFeeSompi)} ${KaspaUnit.symbol}",
                                                color = colors.textPrimary,
                                                fontSize = 15.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                style = ColdTabularDigits,
                                            )
                                        } else {
                                            Text("—", color = colors.textSecondary, fontSize = 15.sp)
                                        }
                                    }
                                }

                                // that address's own date (iOS af4a0aff `depositNote`)
                                inheritanceNote?.let {
                                    Text(it, color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
                                }
                                if (isCompoundMode) {
                                    Text(
                                        if (isQuantumSource)
                                            stringResource(R.string.coldq_compound_note)
                                        else if (compoundHasMoreRounds)
                                            stringResource(R.string.compound_more_rounds_note, KsptCodec.MAX_INPUTS)
                                        else
                                            stringResource(R.string.compound_single_round_note),
                                        color = colors.textSecondary,
                                        fontSize = 12.sp,
                                        textAlign = TextAlign.Center,
                                    )
                                }

                                // Compound auto-manages its own input set (largest <=8, KasSigner's
                                // per-tx limit), so manual coin control is hidden there - it only
                                // applies to a normal send.
                                SendFeeControls(
                                    feeTier = feeTier,
                                    onFeeTierChange = {
                                        feeTier = it
                                        customFeeRateSompiPerGram = null
                                    },
                                    // the fee is edited on its own screen (onEditFee)
                                    isEditingFee = false,
                                    customFeeText = "",
                                    onCustomFeeTextChange = {},
                                    onStartEditing = {},
                                    onCommit = {},
                                    isEstimatingFee = false,
                                    feeText = "~${KaspaUnit.plain(effectiveFeeSompi)} ${KaspaUnit.symbol}",
                                    // A quantum source spends every coin (none may stay behind its
                                    // revealed key), so there is nothing to pick there either.
                                    showsCoinControl = !isCompoundMode && !isQuantumSource,
                                    coinControlSummary = coinControlSummary(manualUtxos),
                                    onCoinControl = { showCoinControl = true },
                                    onEditFee = {
                                        feeDraft = KaspaUnit.plain(effectiveFeeSompi)
                                        go(ColdFormStep.FEE)
                                    },
                                    isCustomFee = customFeeRateSompiPerGram != null, // iOS f4e704f4
                                )
                            }
                        }
                    }

                    // MARK: Fee
                    ColdFormStep.FEE -> SendFeeEditorScreen(
                        draft = feeDraft,
                        onDraftChange = { feeDraft = it },
                        onCancel = { go(ColdFormStep.REVIEW) },
                        onConfirm = { typed ->
                            // a rate over the mass it was typed for, never under the network's
                            // minimum (iOS bf7867f7 `setCustomFee`)
                            customFeeRateSompiPerGram = com.kachat.app.util.ColdSendFeeModel.customFeeRate(
                                typed, pricedMass, baseFeeRateSompiPerGram
                            )
                            go(ColdFormStep.REVIEW)
                        },
                        minimumSompi = defaultFeeSompi,
                    )
                }
            }

            // MARK: Sign with KasSigner
            // The unsigned transaction as an animated QR for KasSigner, on its own white card
            // whatever the theme - a dark surround gives a camera photographing this screen far
            // less contrast around the code. Continue opens the scanner for the signed one.
            is ColdSendScreen.Qr -> SendStepScreen(
                title = tr(R.string.kp_sign_with_kassigner_034f5),
                onBack = backToForm,
                onCancel = onDone,
                continueTitle = stringResource(R.string.scan_signed_transaction),
                canContinue = true,
                onContinue = { showSignedScanner = true },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(top = 12.dp, bottom = 24.dp),
                ) {
                    SendStepQuestion(tr(R.string.kp_scan_this_on_your_kassigner_kc))
                    AnimatedQrDisplay(frames = shown.frames)
                    Text(
                        tr(R.string.kp_kassigner_shows_what_it_is_signing_6617a),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                    summaryCard(shown.feeSompi)
                    shown.quantum?.let { quantum ->
                        ColdQuantumSendNote(quantum, isCompound = isCompoundMode)
                        if (quantum.hasUnitIndex) {
                            ColdSignWithoutNumberButton {
                                viewModel.signWithoutAddressNumber()?.let { frames ->
                                    screen = ColdSendScreen.Qr(frames, shown.feeSompi, quantum.copy(hasUnitIndex = false))
                                }
                            }
                        }
                    }
                }
            }

            // MARK: Signed
            // Signed and scanned back: the last look, then swipe up to send it - the BlockDAG,
            // then Sent with the transaction, or Failed with Try Again (back here, still signed).
            is ColdSendScreen.Signed -> SwipeUpToSendScreen(
                screenTitle = screenTitle,
                onCancel = onDone,
                title = stringResource(if (isCompoundMode) R.string.swipe_up_to_consolidate else R.string.swipe_up_to_send),
                isBusy = isBroadcasting,
                isEnabled = !isBroadcasting && sentTransaction == null,
                amountSompi = amountSompi,
                recipient = recipientLabel,
                sent = sentTransaction,
                failureMessage = broadcastError,
                // its answer was lost: "Not confirmed" with Done only, never a second broadcast
                outcomeUnknown = broadcastOutcomeUnknown,
                explorer = kaspaExplorer,
                onDone = onDone,
                action = { broadcast(shown.signedKspt) },
                onBack = { screen = ColdSendScreen.Qr(shown.frames, shown.feeSompi, shown.quantum) },
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp),
                ) {
                    // iOS Label("Signed by KasSigner", systemImage: "checkmark.seal.fill") on a
                    // green capsule
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clip(CircleShape)
                            .background(colors.success.copy(alpha = 0.12f))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, tint = colors.success, modifier = Modifier.size(17.dp))
                        Text(tr(R.string.kp_signed_by_kassigner_8b310), color = colors.success, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    ColdSendAmountHeadline(
                        caption = if (isCompoundMode) tr(R.string.kp_consolidating_f7afc) else tr(R.string.kp_you_re_sending_e8358),
                        amountSompi = amountSompi,
                        showsProgressWhenEmpty = false,
                    )
                    summaryCard(shown.feeSompi)
                    Text(
                        tr(R.string.kp_nothing_can_change_now_this_is_8bf3a),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            // MARK: Failed
            // Building failed (or the compound inputs couldn't be read, or the scan couldn't be
            // read): what went wrong, and Try Again back to the form as it was.
            is ColdSendScreen.Failed -> SendStepScreen(
                title = screenTitle,
                onCancel = onDone,
                continueTitle = stringResource(R.string.try_again),
                canContinue = true,
                onContinue = backToForm,
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Spacer(Modifier.weight(1f).heightIn(min = 40.dp))
                    Icon(Icons.Default.Cancel, contentDescription = null, tint = colors.danger, modifier = Modifier.size(56.dp))
                    Text(somethingWentWrong, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        shown.message,
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp),
                    )
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    com.kachat.app.ui.components.HighFeeQuestion(
        isPresented = askHighFee,
        note = stringResource(R.string.send_fee_much_more),
        onDone = { askHighFee = false },
        onUse = {
            highFeeAgreedSompi = highFeeBuilt?.feeSompi ?: effectiveFeeSompi
            val built = highFeeBuilt
            if (built != null) {
                highFeeBuilt = null
                screen = built
            } else {
                buildTransaction()
            }
        },
    )
    // Put away without Use It (Cancel, a refused presentation): the transaction built with a fee nobody said
    // yes to is let go, and the form stays (iOS 953af3a1 `onCancel`). Use It clears it first, in the same tap.
    LaunchedEffect(askHighFee, highFeeBuilt) {
        if (!askHighFee && highFeeBuilt != null && screen == ColdSendScreen.Form) {
            highFeeBuilt = null
            viewModel.resetColdSendState()
        }
    }
}

/** Where a [ColdSendFlow] is (iOS `ColdSendFlowView.Step`); the scanner is a sheet over [Qr]. */
private sealed interface ColdSendScreen {
    /** To, Amount, Review (and the fee editor) - Build keeps it up with the button busy. */
    data object Form : ColdSendScreen
    /** Built: the unsigned transaction's QR frames, the fee it pays, and what a quantum source's
     *  request says (null for any other). */
    class Qr(val frames: List<ByteArray>, val feeSompi: Long, val quantum: ColdStorageViewModel.QuantumSendInfo? = null) : ColdSendScreen
    /** The signed transaction scanned back, ready for the swipe up. */
    class Signed(
        val frames: List<ByteArray>,
        val feeSompi: Long,
        val signedKspt: ByteArray,
        val quantum: ColdStorageViewModel.QuantumSendInfo? = null,
    ) : ColdSendScreen
    data class Failed(val message: String) : ColdSendScreen
}

/**
 * What is different about a send from a quantum-resistant address (iOS 961fc05a
 * `quantumSendNote`): the unit must know KCC-3, every coin goes (this spend puts the address's key
 * on chain), and where the change goes - named here, since KasSigner marks it as change only for
 * its change addresses #0-4 (audit 2026-11-25 Q2).
 */
@Composable
private fun ColdQuantumSendNote(info: ColdStorageViewModel.QuantumSendInfo, isCompound: Boolean) {
    val colors = LocalAppColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .padding(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Shield, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            Text(stringResource(R.string.coldq_needs_v11), color = colors.textSecondary, fontSize = 13.sp)
        }
        if (info.coinsLeftBehind > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.coldq_coins_left_behind, info.coinsLeftBehind), color = colors.textSecondary, fontSize = 13.sp)
            }
        }
        info.ownOutput?.let { own ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.AutoMirrored.Filled.CallReceived, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(if (isCompound) R.string.coldq_coins_move_to else R.string.coldq_change_goes_to),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                    )
                    Text(
                        info.ownOutputLabel ?: stringResource(R.string.coldq_label_receive),
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("${own.take(14)}...${own.takeLast(8)}", color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    if (info.unitMarksAsChange) {
                        Text(stringResource(R.string.coldq_unit_marks_change), color = colors.textSecondary, fontSize = 13.sp)
                    } else {
                        Text(stringResource(R.string.coldq_unit_shows_payment), color = colors.warning, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

/** The request names the address's number on the unit. A wrong one (or the wrong chain) makes the
 *  unit refuse it; this shows the same transaction again with no number, and the unit searches
 *  its quantum addresses itself (iOS 961fc05a `signWithoutNumberButton`, Q4). */
@Composable
private fun ColdSignWithoutNumberButton(onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(colors.surface)
                .clickable(onClick = onClick)
                .padding(vertical = 12.dp),
        ) {
            Text(stringResource(R.string.coldq_sign_without_number), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(
            stringResource(R.string.coldq_sign_without_number_note),
            color = colors.textSecondary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
    }
}

/** A [ColdSendFlow] form's steps, in order (iOS `ColdSendFlowView.FormStep`). */
private enum class ColdFormStep { RECIPIENT, AMOUNT, REVIEW, FEE }

/** iOS `.spring(response: 0.4, dampingFraction: 0.9)`: stiffness (2*pi/0.4)^2. */
private val ColdSendStepSpring = spring(dampingRatio = 0.9f, stiffness = 247f, visibilityThreshold = IntOffset.VisibilityThreshold)

/** iOS `.monospacedDigit()`. */
private val ColdTabularDigits = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")

/** One row of [SendReviewCard] (iOS `reviewRow`): the grey label leading, the value trailing,
 *  on the first line's baseline. */
@Composable
private fun ColdReviewRow(label: String, value: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, color = LocalAppColors.current.textSecondary, fontSize = 15.sp, maxLines = 1, modifier = Modifier.alignByBaseline())
        Spacer(Modifier.width(12.dp))
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .weight(1f)
                .alignByBaseline(),
            content = value,
        )
    }
}

/** "You're sending" / "Consolidating" over the amount, 40 bold rounded and shrinking to half
 *  rather than being cut (iOS `.minimumScaleFactor(0.5)`); a spinner in its place while there is
 *  no amount yet, with [showsProgressWhenEmpty] (a compound's Max still being worked out). */
@Composable
private fun ColdSendAmountHeadline(
    caption: String,
    amountSompi: Long?,
    showsProgressWhenEmpty: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(caption, color = colors.textSecondary, fontSize = 15.sp)
        if (amountSompi != null) {
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val text = "${KaspaUnit.plain(amountSompi)} ${KaspaUnit.symbol}"
            val style = androidx.compose.ui.text.TextStyle(
                color = colors.textPrimary,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = com.kachat.app.ui.theme.IosRoundedFontFamily,
                fontFeatureSettings = "tnum",
            )
            BoxWithConstraints(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxWidth()) {
                val maxWidth = constraints.maxWidth
                val scale = remember(text, maxWidth) {
                    if (maxWidth == androidx.compose.ui.unit.Constraints.Infinity) {
                        1f
                    } else {
                        val width = measurer.measure(text, style, maxLines = 1, softWrap = false).size.width
                        if (width <= maxWidth) 1f else (maxWidth.toFloat() / width).coerceIn(0.5f, 1f)
                    }
                }
                Text(
                    text,
                    style = style.copy(fontSize = style.fontSize * scale),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else if (showsProgressWhenEmpty) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.height(48.dp)) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
            }
        }
    }
}

/** On-chain transaction history for one Cold Storage address — reached by tapping an address row in [ColdStorageDetailScreen]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ColdStorageTxHistoryScreen(
    address: String,
    onBack: () -> Unit,
    viewModel: ColdStorageViewModel = hiltViewModel(),
    /** Add to Portfolio files a transaction there (Portfolio is back in KaChat, iOS 148a5331). */
    portfolioViewModel: com.kachat.app.viewmodels.PortfolioViewModel = hiltViewModel(),
    /** This address's row when it was resolved outside the account detail - the History sheet a
     *  tapped "Received" notification opens (iOS 13046ad) - so it still reads "Address #N" with
     *  its balance while the shared list holds another account, or nothing yet. */
    resolvedRow: ColdStorageViewModel.AddressRow? = null,
    /** Opened as the root of the "Received" History sheet (iOS 13046ad `OwnAddressHistorySheet`):
     *  Done closes it, top left, in place of the back arrow. */
    closesWithDone: Boolean = false,
    /** Set (its id) for a multisig wallet's address (iOS e36493c5): no public key to show, and its coins are
     *  merged by a send. */
    multisigWallet: String? = null,
) {
    val txHistory by viewModel.txHistory.collectAsState()
    val isLoading by viewModel.isLoadingTxHistory.collectAsState()
    val historyIncomplete by viewModel.txHistoryIncomplete.collectAsState()
    val utxos by viewModel.utxos.collectAsState()
    val isLoadingUtxos by viewModel.isLoadingUtxos.collectAsState()
    val utxosLoadError by viewModel.utxosLoadError.collectAsState()
    val kaspaExplorer by viewModel.kaspaExplorer.collectAsState()
    val addresses by viewModel.addresses.collectAsState()
    val uriHandler = LocalUriHandler.current
    // The tapped transaction, while its action chooser is up.
    var transactionActionTarget by remember { mutableStateOf<ColdStorageAddressDiscovery.AddressTransaction?>(null) }
    // The transaction being filed into a portfolio, if any - see [AddToPortfolioSheet].
    var portfolioCandidate by remember { mutableStateOf<ColdStorageAddressDiscovery.AddressTransaction?>(null) }
    var addedPortfolioName by remember { mutableStateOf<String?>(null) }

    // Looked up from the already-loaded address list (shared with the account detail screen)
    // rather than a new route param — avoids widening the nav route just for a display name.
    val addressRow = remember(addresses, address, resolvedRow) {
        addresses.firstOrNull { it.address == address } ?: resolvedRow?.takeIf { it.address == address }
    }
    val displayName = addressRow?.label?.takeIf { it.isNotBlank() }
        ?: addressRow?.let { tr(R.string.kp_address_lld_64ab3, it.index) }
        ?: address
    // Live balance for this address: the UTXO set when this screen has one, the account row's
    // balance otherwise.
    //
    // The fallback is the load-bearing half. An empty `utxos` means either "this address really
    // holds nothing" or "the fetch failed", and those were treated the same - so with the block
    // explorer down the page printed 0.00000000 KAS and greyed out Send on an address the list
    // one screen back showed a balance for. Falling back costs nothing when the address is
    // genuinely empty (the row reads 0 too, from the same chain state) and is right whenever the
    // lookup simply did not land. Matches iOS, which reads the row here.
    val addressBalanceSompi = remember(utxos, addressRow) {
        if (utxos.isNotEmpty()) utxos.sumOf { it.amountSompi }
        else addressRow?.balanceSompi ?: 0L
    }
    // not read yet (iOS e0ecf6ec): "--", never 0 - only when nothing here says otherwise
    val addressBalanceUnknown = utxos.isEmpty() && addressRow?.balanceUnknown == true

    var selectedTab by remember { mutableStateOf(0) }
    var showCompoundFlow by remember { mutableStateOf(false) }
    /** The options at the top right (iOS e36493c5; a half sheet before). */
    val optionsMenu = remember { PanelMenu() }
    val context = LocalContext.current
    var showPublicKey by remember { mutableStateOf(false) }
    var utxoLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var labelingUtxoKey by remember { mutableStateOf<String?>(null) }
    var labelInput by remember { mutableStateOf("") }
    // A username opened from the Domains tab: its page (iOS 518fdc8c, .kachat only).
    var openedUsername by remember { mutableStateOf<com.kachat.app.services.kachatnames.NameInfo?>(null) }

    // Not on every Hub tab selection while Cold Storage is kept hidden (iOS 518fdc8c
    // `onScreenPresence`, audit 2026-11-24 #23).
    val historyScope = rememberCoroutineScope()
    key(address) {
        com.kachat.app.ui.screens.OnScreenPresence(appear = {
            historyScope.launch {
                viewModel.loadTxHistory(address, multisigWallet)
                viewModel.loadUtxos(address)
                utxoLabels = viewModel.getUtxoLabels(address)
            }
        }, disappear = {})
    }

    // A username opened from this address's Domains tab: its page (iOS 518fdc8c).
    openedUsername?.let { name ->
        AboveDock {
            androidx.activity.compose.BackHandler { openedUsername = null }
            com.kachat.app.ui.screens.KachatLiveNameDetailScreen(initial = name, onBack = { openedUsername = null })
        }
        return
    }

    // Compound is a sheet over this screen, as iOS presents ColdSendFlowView (which a swipe down
    // also closes, except while the signed transaction is going out). Send and Receive are on the
    // account's card for this address (iOS b49a021d, owner 2026-11-27), as on Manage Addresses.
    if (showCompoundFlow) {
        var isSending by remember { mutableStateOf(false) }
        // however it closes, a route after Sent included, the address is read again (iOS 7612c310, audit 2026-12-08-6 L39)
        DisposableEffect(Unit) {
            onDispose {
                viewModel.loadTxHistory(address, multisigWallet)
                viewModel.loadUtxos(address)
            }
        }
        IosFullSheet(
            onDismissed = { showCompoundFlow = false },
            swipeToDismiss = !isSending,
        ) { close ->
            ColdSendFlow(
                fromAddress = address,
                availableBalanceSompi = addressBalanceSompi,
                viewModel = viewModel,
                isCompoundMode = true,
                onDone = close,
                presentedAsSheet = true,
                onSendingChange = { isSending = it },
            )
        }
    }

    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under the dock, as iOS's list runs on under its tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(displayName, color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                navigationIcon = {
                    // At the root of the "Received" History sheet: Done, as iOS's
                    // OwnAddressHistorySheet puts it (13046ad); a back arrow everywhere else.
                    // iOS 26: either on glass.
                    if (closesWithDone) {
                        SheetBarButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                    } else {
                        SheetBarBackButton(onBack, Modifier.padding(start = 12.dp))
                    }
                },
                actions = {
                    AddressOptionsButton(optionsMenu, Modifier.padding(end = 12.dp)) {
                        // no View Private Key: a cold address's key stays on the signer
                        listOfNotNull(
                            if (multisigWallet == null) AddressOptions.publicKey(context) { showPublicKey = true } else null,
                            AddressOptions.explorer(context) { uriHandler.coldOpenUriOrToast(kaspaExplorer.addressUrl(address)) },
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
    ) { padding ->
        // What the dock covers: the lists scroll clear of it (no Send / Receive bar since iOS
        // b49a021d).
        val barInset = dockInset
        Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            // The same balance card as a Manage Addresses address's page (iOS, owner 2026-11-22):
            // the address's name, its balance large, and its worth in your currency. Summed from
            // the UTXOs this screen loads for itself (the account row's balance when it has none):
            // reading only addressRow.balanceSompi showed 0.00000000 KAS above a UTXOs (1) tab
            // holding real coins whenever the account's list wasn't loaded in this ViewModel.
            // The full address on the card (iOS b49a021d, owner 2026-11-27, as Manage Addresses'
            // pages): the account's cards no longer show it.
            if (addressBalanceUnknown) {
                com.kachat.app.ui.screens.AddressBalanceCard(label = displayName, amount = "-- ${KaspaUnit.symbol}", detail = null, address = address)
            } else {
                com.kachat.app.ui.screens.KaspaAddressBalanceCard(label = displayName, sompi = addressBalanceSompi, address = address)
            }
            // The app's page switch (`PageCycleBar`, iOS 518fdc8c), not a segmented control;
            // plain names - History, UTXOs, Domains. Each tap fades to the next page.
            com.kachat.app.ui.components.PageCycleBar(
                titles = listOf(stringResource(R.string.address_tab_history), stringResource(R.string.utxos), stringResource(R.string.shell54_usernames)),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
                modifier = Modifier.padding(top = 4.dp),
            )
            com.kachat.app.ui.components.CycleFade(selectedTab, Modifier.weight(1f)) { shownTab ->
            when (shownTab) {
                2 -> AddressDomainsTab(address, onOpenName = { openedUsername = it }, bottomPadding = barInset)
                0 -> when {
                    isLoading && txHistory.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(bottom = barInset), contentAlignment = Alignment.Center) {
                            com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
                        }
                    }
                    // A failed fetch is not an empty history (iOS ColdStorageView
                    // `historyIncomplete`): say so, with Try Again.
                    txHistory.isEmpty() && historyIncomplete -> {
                        Box(modifier = Modifier.fillMaxSize().padding(bottom = barInset).padding(32.dp), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(tr(R.string.kp_could_not_load_transactions_4bd4e), color = LocalAppColors.current.textSecondary, textAlign = TextAlign.Center)
                                Text(
                                    stringResource(R.string.try_again),
                                    color = KaspaTeal,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.clickable { viewModel.loadTxHistory(address, multisigWallet) },
                                )
                            }
                        }
                    }
                    txHistory.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(bottom = barInset).padding(32.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.no_transactions_yet), color = LocalAppColors.current.textSecondary, textAlign = TextAlign.Center)
                        }
                    }
                    else -> {
                        // iOS's `.refreshable`: pull the list down to load the history again.
                        val historyPullState = rememberPullToRefreshState()
                        LaunchedEffect(historyPullState.isRefreshing) {
                            if (historyPullState.isRefreshing) {
                                viewModel.loadTxHistory(address, multisigWallet)
                                historyPullState.endRefresh()
                            }
                        }
                        Box(Modifier.fillMaxSize().clipToBounds().nestedScroll(historyPullState.nestedScrollConnection)) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + barInset),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Some pages landed, some did not: say so rather than letting a
                            // truncated list read as the whole history.
                            if (historyIncomplete) {
                                item(key = "incomplete") {
                                    Text(
                                        tr(R.string.kp_some_transactions_could_not_be_loaded_c11c5),
                                        color = LocalAppColors.current.warning,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                            items(txHistory, key = { it.txId }) { tx ->
                                ColdTxHistoryRow(
                                    tx = tx,
                                    // Tapping a transaction asks what to do with it. It used to
                                    // open the explorer outright, which left "Add to Portfolio"
                                    // on a button most people never looked for.
                                    onClick = { transactionActionTarget = tx }
                                )
                            }
                        }
                        if (historyPullState.verticalOffset > 0f || historyPullState.isRefreshing) {
                            PullToRefreshContainer(state = historyPullState, modifier = Modifier.align(Alignment.TopCenter))
                        }
                        }
                    }
                }
                else -> when {
                    isLoadingUtxos && utxos.isEmpty() -> {
                        Box(modifier = Modifier.fillMaxSize().padding(bottom = barInset), contentAlignment = Alignment.Center) {
                            com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
                        }
                    }
                    utxos.isEmpty() -> ColdUtxoListEmptyRow(
                        loadError = utxosLoadError,
                        retry = { viewModel.loadUtxos(address) },
                    )
                    else -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 16.dp + barInset),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Compound on a quantum address moves its coins to another quantum
                            // address of the account, so only when it has another (iOS 961fc05a).
                            if (utxos.size > 1 && multisigWallet == null && viewModel.canCompound(address)) {
                                item {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(LocalAppColors.current.surface)
                                            .clickable { showCompoundFlow = true }
                                            .padding(16.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.CallMerge, null, tint = KaspaTeal)
                                            Spacer(Modifier.width(12.dp))
                                            Text(
                                                stringResource(R.string.compound_utxos),
                                                color = LocalAppColors.current.textPrimary,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            if (ColdStorageManager.isScriptHashAddress(address)) stringResource(R.string.coldq_compound_footer)
                                            else tr(R.string.kp_compound_utxos_description_kc),
                                            color = LocalAppColors.current.textSecondary,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                            items(utxos, key = { "${it.transactionId}:${it.index}" }) { utxo ->
                                val key = "${utxo.transactionId}:${utxo.index}"
                                ColdUtxoRow(
                                    utxo = utxo,
                                    label = utxoLabels[key],
                                    onRenameClick = {
                                        labelingUtxoKey = key
                                        labelInput = utxoLabels[key] ?: ""
                                    }
                                )
                            }
                        }
                    }
                }
            }
            }
        }
    }

    PanelMenuOverlay(optionsMenu)
    }

    labelingUtxoKey?.let { key ->
        ActionSheetContainer(
            title = stringResource(R.string.rename_utxo),
            subtitle = com.kachat.app.services.AddressActivityNotifier.shortAddress(key),
            onDismiss = { labelingUtxoKey = null },
        ) {
            ActionSheetRenameFields(
                value = labelInput,
                onValueChange = { labelInput = it },
                onCancel = { labelingUtxoKey = null },
                onSave = {
                    viewModel.setUtxoLabel(address, key, labelInput)
                    utxoLabels = viewModel.getUtxoLabels(address)
                    labelingUtxoKey = null
                },
            )
        }
    }

    if (showPublicKey) {
        com.kachat.app.ui.screens.AddressPublicKeyOverlay(
            address = address,
            note = tr(R.string.kp_this_is_the_public_half_of_c5f98),
            onDismiss = { showPublicKey = false },
        )
    }

    transactionActionTarget?.let { tapped ->
        ColdTransactionActionsSheet(
            tx = tapped,
            onOpenExplorer = {
                transactionActionTarget = null
                uriHandler.coldOpenUriOrToast(kaspaExplorer.txUrl(tapped.txId))
            },
            // never for what only moved between the account's addresses (iOS 7d1617b9, audit 2026-12-04 M16)
            onAddToPortfolio = if (tapped.moved || tapped.amountSompi <= 0L) null else {
                {
                    transactionActionTarget = null
                    portfolioCandidate = tapped
                }
            },
            onDismiss = { transactionActionTarget = null },
        )
    }

    portfolioCandidate?.let { candidate ->
        com.kachat.app.ui.screens.portfolio.AddToPortfolioSheet(
            tx = candidate,
            address = address,
            viewModel = portfolioViewModel,
            onDismiss = { portfolioCandidate = null },
            onAdded = { addedPortfolioName = it },
        )
    }
    addedPortfolioName?.let { name ->
        com.kachat.app.ui.screens.portfolio.PortfolioAddedSnackbar(name) { addedPortfolioName = null }
    }
}

@Composable
private fun ColdUtxoRow(utxo: ColdStorageAddressDiscovery.AddressUtxo, label: String? = null, onRenameClick: () -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(LocalAppColors.current.surface)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (!label.isNullOrBlank()) {
                Text(
                    label,
                    color = KaspaTeal,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                "${KaspaUnit.groupedExact(utxo.amountSompi)} ${KaspaUnit.symbol}",
                color = LocalAppColors.current.textPrimary,
                fontWeight = FontWeight.Bold
            )
            Text(
                "${utxo.transactionId}:${utxo.index}",
                color = LocalAppColors.current.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (utxo.isCoinbase) {
            Text(
                stringResource(R.string.coinbase),
                color = LocalAppColors.current.textSecondary,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold
            )
        }
        IconButton(onClick = onRenameClick, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Default.Edit, stringResource(R.string.rename), tint = KaspaTeal, modifier = Modifier.size(18.dp))
        }
    }
}

/** "Fee 0.0001 KAS" for a history row, or null when the fee cannot be known (a coinbase, or an
 *  input the API did not resolve). Every transaction pays one, whoever sent it; on a received
 *  one it is what the sender paid. Mirrors iOS 9839906. */
private fun coldTransactionFeeText(feeSompi: Long?): String? {
    val fee = feeSompi ?: return null
    val kas = fee / 100_000_000.0
    val text = if (kas >= 0.001) "%.4f".format(kas) else "%.8f".format(kas)
    // "Fee %@" in the chosen language (iOS 3d126db KaspaRESTModels `feeText`)
    return tr(R.string.kp_fee_amount, "$text ${KaspaUnit.symbol}")
}

@Composable
private fun ColdTxHistoryRow(tx: ColdStorageAddressDiscovery.AddressTransaction, onClick: () -> Unit) {
    val dateStr = tx.blockTimeMillis?.let {
        SimpleDateFormat("MMM d, yyyy, h:mm a", Locale.US).format(Date(it))
    } ?: "Pending"
    // Nothing left the address but the fee (a message, a name): told by its kind, with no amount.
    val directionKnown = tx.amountSompi > 0L
    // Moved: all of it went to the account's own addresses (iOS 961fc05a, L3).
    val directionColor = when {
        tx.moved || !directionKnown -> LocalAppColors.current.textSecondary
        tx.sent -> LocalAppColors.current.danger
        else -> LocalAppColors.current.success
    }
    val row = rememberAddressHistoryKind(tx.kind, if (directionKnown) tx.sent else null, tx.moved, directionColor)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(LocalAppColors.current.surface)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        row.Icon()
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(row.title, color = row.color, fontWeight = FontWeight.Bold)
            Text(dateStr, color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
            // What this transaction paid the network (iOS 9839906).
            coldTransactionFeeText(tx.feeSompi)?.let {
                Text(it, color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Text(
                tx.txId,
                color = LocalAppColors.current.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (directionKnown) {
            Spacer(Modifier.width(8.dp))
            KachatFitText(
                "${if (tx.moved) "" else if (tx.sent) "-" else "+"}${KaspaUnit.groupedExact(tx.amountSompi)} ${KaspaUnit.symbol}",
                color = directionColor,
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                fontWeight = FontWeight.Bold,
                minScale = 0.7f,
            )
        }
    }
}


// MARK: - KaPay's address pieces, which KaChat's own screens keep private

/** What to do with a tapped transaction: look at it, or record it in Portfolio. The app's panel in
 *  the middle, Cancel last (iOS 4b37172c `transactionActionsPanel`; a half sheet before). */
@Composable
private fun ColdTransactionActionsSheet(
    tx: ColdStorageAddressDiscovery.AddressTransaction,
    onOpenExplorer: () -> Unit,
    /** Null where there's nothing to record. */
    onAddToPortfolio: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val note = transactionActionsNote(
        if (onAddToPortfolio == null) null else coldTransactionSummary(tx, com.kachat.app.util.is24HourClock()),
        tx.txId,
    )
    val choices = buildList {
        add(
            FloatingActionItem(
                tr(R.string.kp_open_in_explorer), Icons.AutoMirrored.Filled.OpenInNew,
                hint = tr(R.string.kp_opens_transaction_on_explorer), showsHint = true, action = onOpenExplorer,
            )
        )
        if (onAddToPortfolio != null) {
            add(
                FloatingActionItem(
                    tr(R.string.kp_add_to_portfolio_9eb23), Icons.Default.PieChart,
                    hint = tr(R.string.kp_records_buy_or_sell_in_portfolio), showsHint = true, action = onAddToPortfolio,
                )
            )
        }
        add(FloatingActionItem(tr(R.string.cancel), Icons.Default.Close, startsGroup = true))
    }
    com.kachat.app.ui.components.PanelQuestion(
        question = PanelMenu.Question(tr(R.string.kp_transaction_1a7b7), note),
        choices = choices,
        onDone = onDismiss,
    )
}

/** "Sent 12.5 KAS on Sep 3, 2026, 2:02 PM" - what is about to be acted on, in one line. */
private fun coldTransactionSummary(tx: ColdStorageAddressDiscovery.AddressTransaction, is24Hour: Boolean): String {
    val direction = if (tx.sent) tr(R.string.kp_sent_35f49) else tr(R.string.kp_received_27548)
    val amount = com.kachat.app.repository.ChatRepository.formatKas(tx.amountSompi)
    val time = tx.blockTimeMillis?.let { com.kachat.app.util.IosDateStyle.mediumDateShortTime(it, is24Hour) }
    if (time == null) return "$direction $amount ${KaspaUnit.symbol}"
    return tr(
        if (tx.sent) R.string.kp_sent_amount_on_date else R.string.kp_received_amount_on_date,
        "$amount ${KaspaUnit.symbol}",
        time,
    )
}

/** Opens [url], or says no app can open it (KaPay's `openUriOrToast`). */
private fun androidx.compose.ui.platform.UriHandler.coldOpenUriOrToast(url: String) {
    try {
        openUri(url)
    } catch (e: Exception) {
        IosToasts.error(tr(R.string.no_app_to_open_link))
    }
}

/**
 * An address's UTXO tab with no coins to list, as iOS's insetGrouped list shows it: the
 * [UtxoLoadFailureRow] when the node could not be asked (its Try Again runs [retry]), otherwise
 * the row "No UTXOs.".
 */
@Composable
private fun ColdUtxoListEmptyRow(loadError: String?, retry: () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        val card = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.surface)
        if (loadError != null) {
            UtxoLoadFailureRow(detail = loadError, retry = retry, modifier = card)
        } else {
            Text(
                stringResource(R.string.no_utxos),
                color = colors.textSecondary,
                fontSize = 17.sp,
                modifier = card.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

/**
 * A Cold Storage address's receive page (iOS 3d126db `ColdStorageAddressQRView`) on the shared
 * receive screen, Kaspa only: its name and balance, the cold-storage note, and that kUSDT can't
 * be received here.
 */
@Composable
private fun ColdStorageReceivePage(
    address: String,
    label: String,
    /** Null while unknown: "--" (iOS e0ecf6ec). */
    balanceSompi: Long?,
    dismiss: QrPageDismiss,
    onDismiss: () -> Unit,
) {
    AddressReceivePage(dismiss = dismiss, onDismiss = onDismiss) {
        AddressReceiveView(
            title = stringResource(R.string.receive_kaspa),
            address = address,
            addressLabel = label,
            balanceLine = balanceSompi?.let { KaspaUnit.groupedAmount(it) } ?: "-- ${KaspaUnit.symbol}",
            privacyNote = ReceiveNote(ReceiveNote.Kind.INFO, tr(R.string.kp_receive_note_cold_storage)),
            notes = listOf(
                ReceiveNotes.kaspaOnly(),
                ReceiveNote(ReceiveNote.Kind.WARNING, tr(R.string.kp_receive_note_no_kusdt_cold_storage)),
            ),
            icon = { KaspaLogoIcon() },
        )
    }
}
