package com.kachat.app.ui.screens.covenants

import androidx.lifecycle.repeatOnLifecycle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Lens
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.kachat.app.R
import com.kachat.app.services.WalletService
import com.kachat.app.services.covenants.Inheritance
import com.kachat.app.services.covenants.InheritanceClock
import com.kachat.app.services.covenants.InheritanceException
import com.kachat.app.services.covenants.InheritanceID
import com.kachat.app.services.covenants.InheritanceManager
import com.kachat.app.services.covenants.InheritancePlan
import com.kachat.app.services.covenants.InheritanceVaultPlans
import com.kachat.app.services.covenants.VaultAddressLine
import com.kachat.app.services.covenants.VaultPlan
import com.kachat.app.services.covenants.InheritanceScanResult
import com.kachat.app.services.covenants.InheritanceScripts
import com.kachat.app.services.covenants.InheritanceStanding
import com.kachat.app.services.covenants.InheritanceText
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionMenu
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuDots
import com.kachat.app.ui.components.PanelMenuOverlay
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.AddressCardActionButton
import com.kachat.app.ui.screens.AddressReceiveView
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.KaspaAddressBalanceCard
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.QrScannerSheet
import com.kachat.app.ui.screens.ReceiveNote
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendReviewAddress
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import com.kachat.app.ui.screens.StepChoiceSheet
import com.kachat.app.ui.screens.balanceCardBackground
import com.kachat.app.ui.screens.cardCorner
import com.kachat.app.ui.screens.kaspaFiatText
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.WalletViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject

// Inheritance Vaults (owner, 2026-12-16; Wallet > Covenants, testnet first; iOS 8004db51..0c5a227d InheritanceViews.swift):
// vaults that go to a Trusted Address if their owner stops checking in, the way to make one, and the side of whoever it's
// left to. `InheritanceManager` does the work; every action shows its transactions first, on Timed Vaults' Review ([Review]).

@HiltViewModel
class InheritanceViewModel @Inject constructor(
    val manager: InheritanceManager,
    /** Timed Vaults' manager: who can pay, what a busy network adds, and the Review (iOS `WaitingPeriodManager.shared`). */
    val vaults: com.kachat.app.services.covenants.WaitingPeriodManager,
) : ViewModel() {
    /** Who can pay for a backup: every address of the account but the Chatting Address, the fullest first (iOS
     *  `WaitingPeriodManager.backupPayers`). */
    suspend fun payers(): List<WalletService.SpendingAddressEntry> = runCatching { vaults.backupPayers() }.getOrDefault(emptyList())

    /** What a backup of [payments] transactions can cost over the usual while the network is busy (iOS `busyExtra(payments:)`). */
    suspend fun busyExtra(payments: Int): Long = vaults.busyExtra(payments)
}

/**
 * Every Inheritance Vault action's Review: Timed Vaults' own, as on the iPhone (`VaultActionView`), the plan shown and sent as
 * one of theirs ([InheritanceVaultPlans.shown]); [onDone] gets the plan [make] made.
 */
@Composable
private fun Review(make: suspend () -> InheritancePlan, onBack: (() -> Unit)?, onCancel: () -> Unit, onChangeFrom: (() -> Unit)? = null, onDone: (InheritancePlan, Boolean) -> Unit) {
    val viewModel: InheritanceViewModel = hiltViewModel()
    val made = remember { java.util.IdentityHashMap<VaultPlan, InheritancePlan>() }
    VaultActionScreen(
        manager = viewModel.vaults,
        explorer = LocalInheritanceExplorer.current,
        make = {
            val plan = make()
            InheritanceVaultPlans.shown(plan).also { made[it] = plan }
        },
        onCancel = onCancel,
        onBack = onBack,
        onChangeFrom = onChangeFrom,
    ) { shown, allSent -> made[shown]?.let { onDone(it, allSent) } ?: onCancel() }
}

/** How many Inheritance Vaults are over, theirs or left to them, with more than a little in them: the dock's Wallet and the
 *  Covenants square count them (iOS `InheritanceManager.readyCount`). */
@Composable
fun rememberInheritanceReadyCount(viewModel: InheritanceViewModel = hiltViewModel()): Int {
    val manager = viewModel.manager
    val held by manager.held.collectAsState()
    val leftHeld by manager.leftHeld.collectAsState()
    val changes by manager.changes.collectAsState()
    return remember(held, leftHeld, changes) { manager.readyCount }
}

/** What Inheritance Vaults hold in all (iOS `InheritanceManager.totalSompi`): Covenants' total on Wallet. */
@Composable
fun rememberInheritanceSompi(viewModel: InheritanceViewModel = hiltViewModel()): Long {
    val manager = viewModel.manager
    val held by manager.held.collectAsState()
    return remember(held) { manager.totalSompi }
}

private sealed class InheritanceSheet {
    object Create : InheritanceSheet()
    data class Receive(val id: InheritanceID) : InheritanceSheet()
    data class CheckIn(val id: InheritanceID) : InheritanceSheet()
    data class End(val id: InheritanceID) : InheritanceSheet()
    data class ClaimOwn(val id: InheritanceID) : InheritanceSheet()
    data class Delete(val id: InheritanceID) : InheritanceSheet()
    object LookUp : InheritanceSheet()
    data class Claim(val left: InheritanceManager.Left) : InheritanceSheet()
    object About : InheritanceSheet()
    object Reset : InheritanceSheet()
    object Repair : InheritanceSheet()
}

private sealed class InheritancePage {
    object Details : InheritancePage()
    object Addresses : InheritancePage()
    object Backup : InheritancePage()
    data class History(val id: InheritanceID) : InheritancePage()
}

/** Inheritance Vaults: the vaults, and what's been left to someone here (iOS `InheritanceView`). */
@Composable
fun InheritanceScreen(
    walletViewModel: WalletViewModel,
    onBack: () -> Unit,
    viewModel: InheritanceViewModel = hiltViewModel(),
) {
    val manager = viewModel.manager
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val ownAddress by walletViewModel.address.collectAsState()
    @Suppress("UNUSED_VARIABLE") val changes by manager.changes.collectAsState()
    val held by manager.held.collectAsState()
    val leftHeld by manager.leftHeld.collectAsState()
    val needsBackup by manager.needsBackup.collectAsState()
    val hasLooked by manager.hasLooked.collectAsState()
    val vaults = remember(changes, held) { manager.vaults }
    val left = remember(changes, leftHeld) { manager.left }
    val isEmpty = vaults.isEmpty() && left.isEmpty()
    var sheet by remember { mutableStateOf<InheritanceSheet?>(null) }
    var page by remember { mutableStateOf<InheritancePage?>(null) }
    var ending by remember { mutableStateOf<InheritanceID?>(null) }
    var removing by remember { mutableStateOf<InheritanceManager.Left?>(null) }
    var early by remember { mutableStateOf<InheritanceID?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<String?>(null) }
    /** Moves with a testnet vault's minutes, so its card keeps up. */
    var tick by remember { mutableIntStateOf(0) }
    val menu = remember { PanelMenu() }
    val dockInset = LocalDockInset.current
    com.kachat.app.ui.screens.OnHubSectionLeft { sheet = null }

    var first by remember { mutableStateOf(true) }
    LookWhileShown(ownAddress, beatOffsetMs = 7_000L) {
        if (first) manager.opened()
        manager.run(look = first)
        first = false
    }
    LookWhileShown(ownAddress, everyMs = 5_000L) {
        if ((manager.vaults + manager.left.map { it.vault }).any { it.clock == InheritanceClock.MINUTES }) {
            manager.refresh()
            manager.refreshLeft()
            tick += 1
        }
    }

    fun open(next: InheritanceSheet) {
        // after the panel it came from has gone
        scope.launch {
            delay(350)
            sheet = next
        }
    }

    fun scan() {
        if (isScanning) return
        isScanning = true
        scope.launch {
            val message = try {
                when (manager.scanForPast()) {
                    InheritanceScanResult.FOUND -> null
                    InheritanceScanResult.RETURNING -> context.getString(R.string.inh56_scan_returning)
                    InheritanceScanResult.RECENT_DAY -> context.getString(R.string.inh56_scan_recent)
                    InheritanceScanResult.NOTHING -> context.getString(R.string.inh56_scan_nothing)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                covenantError(e)
            }
            isScanning = false
            if (message != null) scanResult = message
        }
    }

    val hasSetup = manager.hasSetup
    val options = buildList {
        if (!InheritanceManager.isComingSoon) add(FloatingActionItem(stringResource(R.string.inh56_create_vault), Icons.Filled.Add) { sheet = InheritanceSheet.Create })
        if (!hasSetup && !InheritanceManager.isComingSoon) add(FloatingActionItem(stringResource(R.string.inh56_scan_for_past), Icons.Filled.Refresh) { scan() })
        // with vaults or without (owner, 2026-12-17)
        if (!InheritanceManager.isComingSoon) add(FloatingActionItem(stringResource(R.string.inh56_look_up_trusted), Icons.Filled.Search) { sheet = InheritanceSheet.LookUp })
        if (hasSetup) add(FloatingActionItem(stringResource(R.string.inh56_vault_details), Icons.Outlined.Info) { page = InheritancePage.Details })
        if (vaults.isNotEmpty()) add(FloatingActionItem(stringResource(R.string.inh56_vault_addresses), Icons.AutoMirrored.Filled.List) { page = InheritancePage.Addresses })
        // the empty screen is that page
        if (!isEmpty) add(FloatingActionItem(stringResource(R.string.inh56_how_it_works), Icons.Outlined.HelpOutline) { sheet = InheritanceSheet.About })
        // until everything is empty it says what isn't
        if (hasSetup) add(FloatingActionItem(stringResource(R.string.inh56_reset_vaults), Icons.Filled.RestartAlt, startsGroup = true, isDestructive = true) { sheet = InheritanceSheet.Reset })
    }

    val explorer by walletViewModel.kaspaExplorer.collectAsState()
    androidx.compose.runtime.CompositionLocalProvider(LocalInheritanceExplorer provides explorer) { when (val shown = page) {
        InheritancePage.Details -> {
            InheritanceDetailsScreen(manager, onBack = { page = null }, onBackup = { page = InheritancePage.Backup }, onRepair = { sheet = InheritanceSheet.Repair })
        }
        // Timed Vaults' own pages, as the iPhone's (`VaultBackupList`, `VaultAddressesView`)
        InheritancePage.Backup -> InheritanceBackupScreen(manager, explorer, onBack = { page = InheritancePage.Details })
        InheritancePage.Addresses -> com.kachat.app.ui.theme.PageColors(white = false) { VaultAddressesScreen(
            vaults.map { id ->
                VaultAddressesVault(
                    id.raw, InheritanceText.title(id),
                    lines = { manager.addressLines(id).map { VaultAddressLine(it.address.lowercase(), it.title, if (it.isCurrent) VaultAddressLine.State.CURRENT else null) } },
                    balances = { emptyList<VaultAddressLine>() to manager.addressBalances(id) },
                )
            },
            note = stringResource(R.string.inh56_addresses_note), explorer = explorer, onBack = { page = null },
        ) }
        is InheritancePage.History -> com.kachat.app.ui.theme.PageColors(white = false) { InheritanceHistoryScreen(manager, shown.id, onBack = { page = null }) }
        null -> Box(Modifier.fillMaxSize()) {
            CovenantPage(title = stringResource(R.string.inh56_inheritance_vaults), onBack = onBack, isRoot = true) {
                if (isEmpty) {
                    InheritanceIntro(Modifier.weight(1f))
                    if (!InheritanceManager.isComingSoon) {
                        // Vault Actions' room, and Scanning… during K's own look (iOS `VaultActionsRoom`)
                        VaultActionsRoom(isLooking = !hasSetup && !hasLooked && !isScanning)
                        Spacer(Modifier.height(dockInset))
                    }
                } else VaultRefreshBox(onRefresh = { quietly { manager.lookAgain() } }, modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp + dockInset),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        // as Timed Vaults' (audit 2026-12-16 I11)
                        if (needsBackup) item(key = "backup") { VaultBackupCard { sheet = InheritanceSheet.Repair } }
                        items(vaults, key = { "vault-${it.raw}" }) { id ->
                            VaultCard(
                                manager, id, held[id], tick, menu,
                                onDelete = { open(InheritanceSheet.Delete(id)) },
                                onCheckIn = { if (manager.canCheckIn(id)) sheet = InheritanceSheet.CheckIn(id) else early = id },
                                onReceive = { sheet = InheritanceSheet.Receive(id) },
                                onEnd = { ending = id },
                                onClaim = { sheet = InheritanceSheet.ClaimOwn(id) },
                                onOpen = {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    page = InheritancePage.History(id)
                                },
                            )
                        }
                        if (left.isNotEmpty()) {
                            item(key = "leftTitle") {
                                Text(
                                    stringResource(R.string.inh56_left_to_you), color = LocalAppColors.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 4.dp).padding(top = 4.dp),
                                )
                            }
                            items(left, key = { "left-${it.id}" }) { item ->
                                LeftCard(manager, item, leftHeld[item.id], tick, menu, onRemove = { removing = item }, onClaim = { sheet = InheritanceSheet.Claim(item) })
                            }
                        }
                    }
                }
            }
            // everything that isn't one vault's, in one button, as Timed Vaults' (owner, 2026-12-16)
            if (!isEmpty || !InheritanceManager.isComingSoon) {
                FloatingActionMenu(
                    label = stringResource(R.string.inh56_vault_actions),
                    items = options,
                    icon = com.kachat.app.ui.theme.IosSymbols.SliderHorizontal3,
                    width = 300.dp,
                    bottomInset = dockInset,
                    pillTitle = stringResource(if (isScanning) R.string.inh56_scanning else R.string.inh56_vault_actions),
                    isBusy = isScanning,
                )
            }
            PanelMenuOverlay(menu)
        }
    } }

    PanelNotice(stringResource(R.string.inh56_scan_for_past), scanResult) { scanResult = null }
    PanelQuestion(
        question = early?.let { id ->
            val isTestDay = id.months == InheritanceID.TEST_DAY
            PanelMenu.Question(
                context.getString(R.string.inh56_nothing_to_check_in),
                InheritanceText.nextCheckIn(id.clock) + if (isTestDay) "\n\n" + context.getString(R.string.inh56_test_day_try) else "",
            )
        },
        choices = early.let { id ->
            buildList {
                if (id?.months == InheritanceID.TEST_DAY) add(FloatingActionItem(context.getString(R.string.inh56_receive), Icons.Filled.ArrowDownward) { open(InheritanceSheet.Receive(id)) })
                add(FloatingActionItem(context.getString(R.string.ok), Icons.Filled.CheckCircle, startsGroup = id?.months == InheritanceID.TEST_DAY))
            }
        },
        onDone = { early = null },
    )
    PanelQuestion(
        question = ending?.let { PanelMenu.Question(context.getString(R.string.inh56_end_early_question), context.getString(R.string.inh56_end_early_note)) },
        choices = ending.let { id ->
            listOf(
                FloatingActionItem(context.getString(R.string.inh56_end_early), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, isDestructive = true) { id?.let { open(InheritanceSheet.End(it)) } },
                FloatingActionItem(context.getString(R.string.cancel), Icons.Filled.Close, startsGroup = true), // iOS "xmark"
            )
        },
        onDone = { ending = null },
    )
    PanelQuestion(
        question = removing?.let { PanelMenu.Question(context.getString(R.string.inh56_remove_question), context.getString(R.string.inh56_remove_note)) },
        choices = removing.let { item ->
            listOf(
                FloatingActionItem(context.getString(R.string.remove), Icons.Filled.Delete, isDestructive = true) { item?.let { manager.stopFollowing(it) } },
                FloatingActionItem(context.getString(R.string.cancel), Icons.Filled.Close, startsGroup = true), // iOS "xmark"
            )
        },
        onDone = { removing = null },
    )

    // the Review shows each transaction's link in the explorer picked in Settings
    androidx.compose.runtime.CompositionLocalProvider(LocalInheritanceExplorer provides explorer) {
        sheet?.let { shown ->
            val done = {
                sheet = null
                scope.launch { quietly { manager.run() } }
                Unit
            }
            IosFullSheet(onDismissed = done, swipeToDismiss = shown !is InheritanceSheet.Create) { close ->
                when (shown) {
                    InheritanceSheet.Create -> InheritanceCreate(viewModel, walletViewModel, onClose = close)
                    is InheritanceSheet.Receive -> InheritanceReceive(manager, shown.id, walletViewModel, onClose = close)
                    is InheritanceSheet.CheckIn -> Review({ manager.planCheckIn(shown.id) }, null, close) { _, _ -> close() }
                    is InheritanceSheet.End -> Review({ manager.planEnd(shown.id) }, null, close) { _, _ -> close() }
                    is InheritanceSheet.ClaimOwn -> Review({
                        val contract = manager.contract(shown.id) ?: throw InheritanceException(InheritanceException.Failure.SIGNED_OUT)
                        manager.planClaim(contract, shown.id, shown.id)
                    }, null, close) { _, _ -> close() }
                    is InheritanceSheet.Delete -> Review({ manager.planDelete(shown.id) }, null, close) { _, _ -> close() }
                    InheritanceSheet.LookUp -> InheritanceLookUp(manager, onClose = close)
                    is InheritanceSheet.Claim -> Review({
                        val contract = shown.left.contract ?: throw InheritanceException(InheritanceException.Failure.NOTHING)
                        manager.planClaim(contract, shown.left.vault)
                    }, null, close) { _, _ -> close() }
                    InheritanceSheet.About -> Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
                        SendStepHeader(stringResource(R.string.inh56_inheritance_vaults), onCancel = close)
                        InheritanceIntro(Modifier.weight(1f))
                    }
                    InheritanceSheet.Reset -> InheritanceReset(manager, onClose = close)
                    InheritanceSheet.Repair -> InheritanceRepair(viewModel, walletViewModel, onClose = close)
                }
            }
        }
    }
}

/** On one screen with no scrolling where it fits, as Timed Vaults' (owner, 2026-12-16). */
@Composable
private fun InheritanceIntro(modifier: Modifier) {
    val colors = LocalAppColors.current
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 12.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(Modifier.size(96.dp).background(KaspaTeal.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.People, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(40.dp))
        }
        Text(stringResource(R.string.inh56_leave_your_kaspa), color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Point(com.kachat.app.ui.theme.IosSymbols.Hourglass, stringResource(R.string.s57_point_limit))
            Point(Icons.Filled.CheckCircle, stringResource(R.string.inh56_point_check_in))
            Point(com.kachat.app.ui.theme.IosSymbols.PersonBadgeShieldCheckmarkFill, stringResource(R.string.inh56_point_trusted))
            Point(com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, stringResource(R.string.inh56_point_end_early))
            Point(Icons.Filled.Search, stringResource(R.string.inh56_point_nothing_to_hand))
            Point(com.kachat.app.ui.theme.IosSymbols.SmallcircleFilledCircle, stringResource(R.string.inh56_point_backup))
        }
    }
}

@Composable
private fun Point(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp)) }
        Text(text, color = LocalAppColors.current.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

private fun amountText(sompi: Long) = InheritanceText.amount(sompi)

@Composable
private fun VaultCard(
    manager: InheritanceManager, id: InheritanceID, held: Map<Int, Long>?, tick: Int, menu: PanelMenu,
    onDelete: () -> Unit, onCheckIn: () -> Unit, onReceive: () -> Unit, onEnd: () -> Unit, onClaim: () -> Unit, onOpen: () -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val balance = held?.values?.sum()
    val standing = remember(held, tick) { held?.takeIf { it.isNotEmpty() }?.let { InheritanceStanding(it, id.clock::isOver) } }
    val day = standing?.day
    val ended = standing?.ended ?: 0L
    val holds = (balance ?: 0L) > 0L
    Column(
        modifier = Modifier.fillMaxWidth().balanceCardBackground().clickable(role = Role.Button, onClick = onOpen).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(remember(id) { InheritanceText.title(id) }, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (balance == 0L) {
                PanelMenuDots(menu, Modifier.cardCorner()) {
                    listOf(FloatingActionItem(context.getString(R.string.inh56_delete_for_good), Icons.Filled.Delete, isDestructive = true, action = onDelete))
                }
            }
        }
        KachatFitText(balance?.let(::amountText) ?: "--", color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
        if (KaspaNetwork.launch == KaspaNetwork.Type.MAINNET) balance?.let { kaspaFiatText(it) }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
        manager.trustedAddress(id)?.let { trusted ->
            Text(stringResource(R.string.inh56_goes_to, who(manager, trusted)), color = colors.textSecondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (day != null && holds) {
            EndLine(day, id, tick)
            SoonerLine(standing, id)
            if (ended > 0) {
                // all of it, or only what's on a day that has ended (audit 2026-12-16 I10)
                Text(
                    if (ended == balance) stringResource(R.string.inh56_has_ended_all) else stringResource(R.string.inh56_has_ended_part, amountText(ended)),
                    color = colors.danger, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        } else if (balance == 0L) {
            Text(stringResource(R.string.inh56_add_kaspa_to_start), color = colors.textSecondary, fontSize = 13.sp)
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp)) {
            AddressCardActionButton(stringResource(R.string.inh56_check_in), Icons.Outlined.CheckCircle, enabled = holds, onClick = onCheckIn)
            AddressCardActionButton(stringResource(R.string.inh56_receive), Icons.Filled.ArrowDownward, onClick = onReceive)
            AddressCardActionButton(stringResource(R.string.inh56_end_early), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, enabled = holds, onClick = onEnd)
        }
        if (ended > 0) {
            Text(
                stringResource(R.string.inh56_send_to_trusted), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clickable(role = Role.Button, onClick = onClaim),
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.inh56_tap_for_history), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
        }
    }
}

/** Who an address is, as this account knows them, else the address cut in the middle (iOS `InheritanceText.who`). */
@Composable
private fun who(manager: InheritanceManager, address: String): String {
    val known by androidx.compose.runtime.produceState<String?>(null, address) { value = manager.who(address) }
    return known ?: "${address.take(16)}…${address.takeLast(6)}"
}

/** "Ends Jun 18, 2028" with what's left, and how much of the limit has gone. */
@Composable
private fun EndLine(day: Int, id: InheritanceID, tick: Int) {
    val colors = LocalAppColors.current
    val left = remember(day, tick) { InheritanceText.left(day, id.clock) }
    val now = System.currentTimeMillis()
    val gone = if (left == null) 1f else 1f - ((id.clock.date(day) - now).toDouble() / (maxOf(1, InheritanceID.firstDays(id.months)).toDouble() * id.clock.millis)).toFloat()
    val isNear = day - id.clock.now() <= minOf(30, id.limitDays / 3)
    val orange = Color(0xFFFF9500)
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                if (left == null) stringResource(R.string.inh56_ended_on, InheritanceText.day(day, id.clock)) else stringResource(R.string.inh56_ends_on, InheritanceText.day(day, id.clock)),
                color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
            )
            if (left != null) Text(left, color = if (isNear) orange else colors.textSecondary, fontSize = 13.sp)
        }
        LinearProgressIndicator(
            progress = { gone.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(),
            color = if (left == null) colors.danger else if (isNear) orange else KaspaTeal,
        )
        if (left == null) {
            InheritanceText.wait(day, id.clock)?.let { wait ->
                Text(stringResource(R.string.inh56_clock_behind, wait), color = orange, fontSize = 13.sp)
            }
        }
    }
}

/** A small part on an earlier day's address: said, never taken for the vault's own end. */
@Composable
private fun SoonerLine(standing: InheritanceStanding?, id: InheritanceID) {
    val day = standing?.soonerDay ?: return
    if (standing.sooner <= 0) return
    Text(stringResource(R.string.inh56_ends_sooner, amountText(standing.sooner), InheritanceText.day(day, id.clock)), color = Color(0xFFFF9500), fontSize = 13.sp)
}

@Composable
private fun LeftCard(manager: InheritanceManager, left: InheritanceManager.Left, held: Map<Int, Long>?, tick: Int, menu: PanelMenu, onRemove: () -> Unit, onClaim: () -> Unit) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sompi = held?.values?.sum()
    val standing = remember(held, tick) { held?.takeIf { it.isNotEmpty() }?.let { InheritanceStanding(it, left.vault.clock::isOver) } }
    val day = standing?.day
    val ended = standing?.ended ?: 0L
    val isOver = ended > 0
    Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KachatFitText(sompi?.let(::amountText) ?: "--", color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, minScale = 0.5f, modifier = Modifier.weight(1f))
            // one looked up by hand; what's left to an address of theirs is theirs to see
            if (manager.isWatched(left)) {
                PanelMenuDots(menu, Modifier.cardCorner()) {
                    listOf(FloatingActionItem(context.getString(R.string.remove), Icons.Filled.Delete, isDestructive = true) {
                        scope.launch {
                            delay(350)
                            onRemove()
                        }
                    })
                }
            }
        }
        if (day != null) EndLine(day, left.vault, tick)
        SoonerLine(standing, left.vault)
        left.contract?.trustedAddress?.let { address ->
            Text(stringResource(R.string.inh56_goes_to, "${address.take(16)}…${address.takeLast(6)}"), color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        }
        val isWaiting = !isOver && day != null && left.vault.clock.date(day) <= System.currentTimeMillis()
        if (!isWaiting) {
            Text(
                when {
                    !isOver -> stringResource(R.string.inh56_left_claim_once_ends)
                    ended == sompi -> stringResource(R.string.inh56_left_claim_now)
                    else -> stringResource(R.string.inh56_left_claim_part, amountText(ended))
                },
                color = colors.textSecondary, fontSize = 13.sp,
            )
        }
        // there as soon as it has ended, and live once the network says so too
        if ((isOver || isWaiting) && (sompi ?: 0L) > 0L) {
            CovenantCapsule(
                stringResource(R.string.inh56_claim), icon = null, isFilled = true,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).alpha(if (isWaiting) 0.4f else 1f), height = 46.dp,
                onClick = { if (!isWaiting) onClaim() },
            )
        }
    }
}

// Making one

private enum class CreateStep { PAYER, TRUSTED, RESET, LIMIT, REVIEW, MADE }

/**
 * Who pays for its backup, who it's left to (each vault has its own Trusted Address), the first time the Reset Address all of
 * them share, the limit, one Review for everything, and where Kaspa goes in (iOS `InheritanceCreateView`).
 */
@Composable
private fun InheritanceCreate(viewModel: InheritanceViewModel, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val manager = viewModel.manager
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val chatting by walletViewModel.address.collectAsState()
    var step by remember { mutableStateOf(CreateStep.PAYER) }
    /** The first vault: its backup has the Reset Address's part too. As it was when this opened. */
    val isFirst = remember { !manager.hasSetup }
    var changingPayer by remember { mutableStateOf(false) }
    var busyExtra by remember { mutableStateOf(0L) }
    var payers by remember { mutableStateOf<List<WalletService.SpendingAddressEntry>>(emptyList()) }
    var loadedPayers by remember { mutableStateOf(false) }
    var payer by remember { mutableStateOf<Int?>(null) }
    var trustedText by remember { mutableStateOf("") }
    var resetText by remember { mutableStateOf("") }
    var years by remember { mutableIntStateOf(1) }
    var months by remember { mutableIntStateOf(0) }
    /** Testnet only: a vault that ends after five minutes, to go through everything. */
    var isTest by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<InheritanceID?>(null) }

    val limit = if (isTest) InheritanceID.TEST_MINUTES else years * 12 + months
    val isLimitValid = isTest || limit in 1..InheritanceID.LONGEST_NEW_MONTHS
    fun scriptOf(text: String): ByteArray? {
        val typed = text.trim().lowercase()
        return if (KaspaAddress.isValidOnActiveNetwork(typed)) InheritanceScripts.script(typed) else null
    }
    val validReset = scriptOf(resetText)
    fun isResetRefused(script: ByteArray): Boolean = manager.isVault(script) || scriptOf(trustedText)?.contentEquals(script) == true
    val resetScript = validReset?.takeIf { !isResetRefused(it) }
    val resetProblem: String? = when {
        resetText.isEmpty() -> null
        validReset == null -> context.getString(R.string.inh56_not_an_address)
        !isResetRefused(validReset) -> null
        manager.isVault(validReset) -> InheritanceException.text(InheritanceException.Failure.VAULT_ADDRESS)
        else -> InheritanceException.text(InheritanceException.Failure.SAME_ADDRESS)
    }
    // Timed Vaults' check, as the iPhone's (`VaultRecovery.trustedScript(for:account:)`): any Kaspa address on this network, never
    // one of this account's own (earlier Chatting Addresses too) nor a vault's
    val trustedChecked = remember(trustedText, chatting) { if (trustedText.isEmpty()) null else viewModel.vaults.trustedScript(trustedText) }
    // never the Reset Address too (owner, 2026-12-16)
    val resetForCompare = if (isFirst) validReset else manager.resetAddress?.let { scriptOf(it) }
    val trustedScript = trustedChecked?.script?.takeIf { resetForCompare?.contentEquals(it) != true }
    val trustedProblem: String? = when {
        trustedChecked == null -> null
        trustedChecked.script == null -> trustedChecked.problem
        resetForCompare?.contentEquals(trustedChecked.script) == true -> InheritanceException.text(InheritanceException.Failure.SAME_ADDRESS)
        else -> null
    }
    // an address of this account's own gives up what it's for, and is said to
    val resetIsOwn = resetScript != null && remember(resetText, chatting) { viewModel.vaults.trustedScript(resetText).script == null }

    if (step == CreateStep.PAYER) DiscoverPayersOnce(walletViewModel)
    // the balances, again on the shared beat, so Kaspa sent to one shows: only while they're on screen (audit 2026-12-16 BAT-9; iOS
    // 75f61141: its own 10 s timer before)
    LaunchedEffect(step == CreateStep.PAYER) {
        while (step == CreateStep.PAYER) {
            payers = viewModel.payers()
            // the Trusted Address's coins, what tells it and the marker, and the Reset Address's the first time
            busyExtra = runCatching { viewModel.busyExtra(if (isFirst) 33 else 21) }.getOrDefault(0L)
            loadedPayers = true
            com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 4_000L)
        }
    }

    fun go(next: CreateStep) { step = next }

    @Composable
    fun Frame(title: String, onBack: (() -> Unit)?, continueTitle: String = stringResource(R.string.inh56_continue), isEnabled: Boolean, next: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
        Column(Modifier.fillMaxSize().background(colors.background)) {
            SendStepHeader(title, onBack = onBack, onCancel = onClose)
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
            )
            Box(Modifier.padding(bottom = 8.dp)) { SendContinueButton(continueTitle, isEnabled) { next() } }
        }
    }

    BackHandler(enabled = step != CreateStep.MADE) {
        when (step) {
            CreateStep.PAYER -> onClose()
            CreateStep.TRUSTED -> go(CreateStep.PAYER)
            CreateStep.RESET -> go(CreateStep.TRUSTED)
            CreateStep.LIMIT -> go(if (isFirst) CreateStep.RESET else CreateStep.TRUSTED)
            CreateStep.REVIEW -> go(CreateStep.LIMIT)
            CreateStep.MADE -> {}
        }
    }

    when (step) {
        CreateStep.PAYER -> {
            val most = InheritanceManager.mostSompi(isFirst) + busyExtra
            Frame(
                stringResource(R.string.inh56_backup), onBack = if (changingPayer) ({ changingPayer = false; go(CreateStep.REVIEW) }) else null,
                isEnabled = payers.any { it.index == payer && it.balanceSompi >= most },
                next = {
                    go(if (changingPayer) CreateStep.REVIEW else CreateStep.TRUSTED)
                    changingPayer = false
                },
            ) {
                SendStepQuestion(stringResource(R.string.inh56_back_up_your_vault))
                Text(com.kachat.app.services.accountString(R.string.inh56_you_need_around, ((most + 99_999_999L) / 100_000_000L).toInt(), KaspaUnit.symbol), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
                // the payer is the one thing left that could tie them together (audit 2026-12-16 I4)
                if (!isFirst) Explain(stringResource(R.string.inh56_pay_from_another))
                VaultPayerList(payers.filter { it.balanceSompi >= most }, loadedPayers, needs = null, payerIndex = payer, onPick = { payer = it }, onLeave = onClose)
            }
        }
        CreateStep.TRUSTED -> Frame(stringResource(R.string.inh56_trusted_address), onBack = { go(CreateStep.PAYER) }, isEnabled = trustedScript != null, next = { go(if (isFirst) CreateStep.RESET else CreateStep.LIMIT) }) {
            SendStepQuestion(stringResource(R.string.inh56_who_will_inherit))
            Explain(stringResource(R.string.inh56_trusted_explain))
            Explain(stringResource(R.string.inh56_trusted_each))
            Explain(stringResource(R.string.inh56_trusted_nothing_needed))
            AddressField(trustedText, { trustedText = it }, trustedProblem, null)
        }
        CreateStep.RESET -> Frame(stringResource(R.string.inh56_reset_address), onBack = { go(CreateStep.TRUSTED) }, isEnabled = resetScript != null, next = { go(CreateStep.LIMIT) }) {
            SendStepQuestion(stringResource(R.string.inh56_choose_reset))
            Explain(stringResource(R.string.inh56_reset_explain))
            Explain(stringResource(R.string.inh56_reset_once))
            AddressField(resetText, { resetText = it }, resetProblem, if (resetIsOwn) stringResource(R.string.inh56_reset_is_own) else null)
        }
        CreateStep.LIMIT -> Frame(
            stringResource(R.string.inh56_inheritance_vaults), onBack = { go(if (isFirst) CreateStep.RESET else CreateStep.TRUSTED) },
            continueTitle = stringResource(R.string.inh56_review), isEnabled = isLimitValid, next = { go(CreateStep.REVIEW) },
        ) {
            SendStepQuestion(stringResource(R.string.inh56_how_long))
            // a wheel each, as the iPhone's (`InheritanceCreateView.wheel`): Timed Vaults' own
            Row(Modifier.fillMaxWidth().height(200.dp).sendKaspaGlass(18.dp).alpha(if (isTest) 0.4f else 1f)) {
                Wheel(0..InheritanceID.LONGEST_NEW_MONTHS / 12, years, label = { unitText(it, year = true) }, enabled = !isTest) { years = it }
                Wheel(0..11, months, label = { unitText(it, year = false) }, enabled = !isTest) { months = it }
            }
            if (KaspaNetwork.launch != KaspaNetwork.Type.MAINNET) {
                Row(Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.inh56_test_five_minutes), color = colors.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Switch(checked = isTest, onCheckedChange = { isTest = it }, colors = SwitchDefaults.colors(checkedTrackColor = KaspaTeal))
                }
            }
            Column(Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                when {
                    limit < 1 -> Text(stringResource(R.string.inh56_limit_at_least), color = colors.danger, fontSize = 15.sp)
                    !isLimitValid -> Text(stringResource(R.string.s57_limit_at_most), color = colors.danger, fontSize = 15.sp)
                    else -> {
                        Text(InheritanceText.length(limit), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        val clock = InheritanceID.clock(limit)
                        Text(stringResource(R.string.inh56_made_today_ends, InheritanceText.day(clock.now() + InheritanceID.firstDays(limit), clock)), color = colors.textSecondary, fontSize = 15.sp)
                    }
                }
            }
        }
        CreateStep.REVIEW -> Review(
            make = {
                val trusted = trustedScript ?: throw InheritanceException(InheritanceException.Failure.NOT_ENOUGH)
                val index = payer ?: throw InheritanceException(InheritanceException.Failure.NOT_ENOUGH)
                manager.planCreate(trusted, if (isFirst) resetScript else null, limit, index)
            },
            onBack = { go(CreateStep.LIMIT) }, onCancel = onClose,
            onChangeFrom = {
                changingPayer = true
                go(CreateStep.PAYER)
            },
        ) { plan, allSent ->
            val id = plan.madeInheritance
            if (!allSent || id == null) onClose() else {
                made = id
                go(CreateStep.MADE)
            }
        }
        CreateStep.MADE -> made?.let { InheritanceReceive(manager, it, walletViewModel, onClose) }
    }
}

private fun unitText(value: Int, year: Boolean): String = runCatching {
    android.icu.text.MeasureFormat.getInstance(com.kachat.app.util.AppText.locale, android.icu.text.MeasureFormat.FormatWidth.WIDE)
        .formatMeasures(android.icu.util.Measure(value, if (year) android.icu.util.MeasureUnit.YEAR else android.icu.util.MeasureUnit.MONTH))
}.getOrDefault("$value")

@Composable
private fun Explain(text: String) {
    Text(text, color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
}

/** An address typed, pasted or scanned, whole, with what's wrong with it under it. */
@Composable
private fun AddressField(text: String, onChange: (String) -> Unit, problem: String?, warning: String?) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    var scanning by remember { mutableStateOf(false) }
    TextField(
        value = text, onValueChange = onChange,
        placeholder = { Text(stringResource(R.string.inh56_address_placeholder), fontFamily = FontFamily.Monospace) },
        textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = colors.textPrimary),
        // no suggestions over an address (iOS `.autocorrectionDisabled()`): the keyboard's word strip offered "is", "I", "and"
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
        maxLines = 8,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(12.dp),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SmallButton(stringResource(R.string.inh56_paste), Icons.Filled.ContentPaste) { clipboard.getText()?.text?.let { onChange(it.trim()) } }
        SmallButton(stringResource(R.string.inh56_scan_qr), Icons.Filled.QrCodeScanner) { scanning = true }
    }
    if (problem != null) Text(problem, color = colors.danger, fontSize = 13.sp)
    if (warning != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = Color(0xFFFF9500), modifier = Modifier.size(16.dp))
            Text(warning, color = Color(0xFFFF9500), fontSize = 13.sp)
        }
    }
    if (scanning) {
        // the address alone: a QR may carry "?amount=" after it
        QrScannerSheet(onScanned = { scanned ->
            onChange(scanned.trim().substringBefore('?'))
            scanning = false
        }, onDismiss = { scanning = false })
    }
}

@Composable
private fun SmallButton(title: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        // a capsule, as iOS draws Paste and Scan QR
        Modifier.clip(RoundedCornerShape(50)).background(KaspaTeal.copy(alpha = 0.14f)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
        Text(title, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

// Kaspa in, and what's left to an address that isn't in K

/** Where Kaspa goes in now. The address changes with the end date, so it's worked out each time (iOS `InheritanceReceiveView`). */
@Composable
private fun InheritanceReceive(manager: InheritanceManager, id: InheritanceID, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val from by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    val held by manager.held.collectAsState()
    var deposit by remember(id) { mutableStateOf<Pair<String, Int>?>(null) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var problem by remember(id) { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    // where the vault's Kaspa sat when [deposit] was worked out: a check-in (here or on another phone) moves it to a new end date,
    // and the address shown would end at the old one, so it's worked out again (iOS, vault test 2026-12-20)
    val stateKey by rememberUpdatedState(held[id]?.toSortedMap()?.entries?.joinToString(",") { "${it.key}:${it.value}" }.orEmpty())
    var shownFor by remember(id) { mutableStateOf<String?>(null) }
    /** Worked out again; a failure takes the address away rather than leave an old one up. */
    suspend fun workOut() {
        val key = stateKey
        try {
            deposit = manager.depositAddress(id)
            problem = null
            shownFor = key
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            deposit = null
            problem = covenantError(e)
        }
    }
    LaunchedEffect(id) {
        // for as long as this is up, whenever there's no address to show: its backup may take a moment to land, the network may be
        // back in one (iOS 4755b0a7, audit 2026-12-31-2 L)
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                if (deposit == null) workOut()
                delay(3_000L)
            }
        }
    }
    LaunchedEffect(deposit != null) {
        if (deposit == null) return@LaunchedEffect
        while (true) {
            delay(8_000L)
            quietly { manager.refresh() }
            // moved by a check-in, or the address shown has reached its end
            val shown = deposit
            if (!isAdding && shown != null && (stateKey != shownFor || id.clock.now() >= shown.second)) workOut()
        }
    }
    val where = deposit
    val own = from
    if (isAdding && where != null && own != null) {
        SpendingAddressSendFlow(
            fromAddress = own, balanceSompi = balanceSompi, title = stringResource(R.string.inh56_add_kaspa), viewModel = walletViewModel,
            onDone = {
                isAdding = false
                scope.launch {
                    quietly { manager.refresh() }
                    workOut()
                }
            },
            prefillAddress = where.first, prefillName = remember(id) { InheritanceText.title(id) }, recipientIsFixed = true,
        )
        return
    }
    BackHandler(onBack = onClose)
    when {
        where != null -> Column(Modifier.fillMaxSize().background(com.kachat.app.ui.screens.qrScreenBackground())) {
            SendStepHeader(stringResource(R.string.inh56_receive_kaspa), onCancel = onClose)
            Box(Modifier.weight(1f)) {
                AddressReceiveView(
                    title = stringResource(R.string.inh56_receive_kaspa), address = where.first, addressLabel = remember(id) { InheritanceText.title(id) },
                    balanceLine = held[id]?.values?.sum()?.let(::amountText),
                    notes = listOf(
                        com.kachat.app.ui.screens.ReceiveNotes.kaspaOnly(),
                        ReceiveNote(ReceiveNote.Kind.INFO, stringResource(R.string.inh56_arrives_ends_on, InheritanceText.day(where.second, id.clock))),
                        ReceiveNote(ReceiveNote.Kind.WARNING, stringResource(R.string.inh56_address_changes)),
                    ),
                    icon = { Icon(Icons.Filled.Lock, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(34.dp)) },
                )
            }
            CovenantPageBar {
                CovenantCapsule(stringResource(R.string.inh56_add_kaspa), icon = Icons.Filled.Add, isFilled = true, modifier = Modifier.weight(1f), height = 52.dp) {
                    // the end date counts from now: worked out at the tap, never when this opened
                    scope.launch {
                        workOut()
                        if (deposit != null) isAdding = true
                    }
                }
            }
        }
        problem != null -> StepChoiceSheet(title = stringResource(R.string.inh56_inheritance_vaults), question = problem.orEmpty(), onCancel = onClose) {}
        else -> Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) { IosActivityIndicator() }
    }
}

/** A Trusted Address that isn't in K, another wallet's or somebody else's: what's left to it, found on chain. */
@Composable
private fun InheritanceLookUp(manager: InheritanceManager, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    var text by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var isLooking by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.inh56_inheritance_vaults), onCancel = onClose)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SendStepQuestion(stringResource(R.string.inh56_look_up_trusted))
            Explain(stringResource(R.string.inh56_look_up_explain))
            AddressField(text, {
                text = it
                problem = null
            }, problem, null)
            if (isLooking) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { IosActivityIndicator() }
        }
        Box(Modifier.padding(bottom = 8.dp)) {
            SendContinueButton(stringResource(R.string.inh56_look_up), text.isNotEmpty() && !isLooking) {
                isLooking = true
                scope.launch {
                    try {
                        manager.lookUp(text)
                        haptic(IosHaptic.SUCCESS)
                        onClose()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        problem = covenantError(e)
                    } finally {
                        isLooking = false
                    }
                }
            }
        }
    }
}

// History, details, addresses and the backup: pages pushed on Inheritance Vaults

/** One transaction: what it was, what came of it, when, and how much. A tap opens it in the explorer. */
@Composable
private fun MoveRow(move: InheritanceManager.Move, showsVault: Boolean = false) {
    val colors = LocalAppColors.current
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val explorer = LocalInheritanceExplorer.current
    val green = Color(0xFF34C759)
    val tint = when (move.kind) {
        InheritanceManager.Move.Kind.RECEIVED -> green
        InheritanceManager.Move.Kind.CHECKED_IN -> KaspaTeal
        else -> colors.danger
    }
    val title = stringResource(
        when (move.kind) {
            InheritanceManager.Move.Kind.RECEIVED -> R.string.inh56_received
            InheritanceManager.Move.Kind.CHECKED_IN -> R.string.inh56_checked_in
            InheritanceManager.Move.Kind.CLAIMED -> R.string.inh56_claimed
            InheritanceManager.Move.Kind.ENDED -> R.string.inh56_ended_early
        },
    )
    val place = when (move.kind) {
        InheritanceManager.Move.Kind.RECEIVED -> null
        InheritanceManager.Move.Kind.CHECKED_IN -> move.day?.let { stringResource(R.string.inh56_ends_on, InheritanceText.day(it, InheritanceID(move.vault).clock)) }
        InheritanceManager.Move.Kind.CLAIMED -> stringResource(R.string.inh56_to, stringResource(R.string.inh56_trusted_address))
        InheritanceManager.Move.Kind.ENDED -> stringResource(R.string.inh56_to, stringResource(R.string.inh56_reset_address))
    }
    val sign = when (move.kind) {
        InheritanceManager.Move.Kind.CHECKED_IN -> ""
        InheritanceManager.Move.Kind.RECEIVED -> "+"
        else -> "-"
    }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { runCatching { uriHandler.openUri(explorer.txUrl(move.txId)) } }.padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            when (move.kind) {
                InheritanceManager.Move.Kind.RECEIVED -> Icons.Filled.ArrowDownward
                InheritanceManager.Move.Kind.CHECKED_IN -> Icons.Filled.CheckCircle
                else -> Icons.Filled.ArrowUpward
            },
            contentDescription = null, tint = tint, modifier = Modifier.size(26.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            if (showsVault) Text(move.name, color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            if (place != null) Text(place, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            com.kachat.app.ui.screens.MiddleEllipsisText(move.txId, color = colors.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            move.at?.let { Text(InheritanceText.moment(it), color = colors.textSecondary, fontSize = 11.sp) }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("$sign${KaspaUnit.plain(move.sompi)} ${KaspaUnit.symbol}", color = tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
        }
    }
}

/** The explorer picked in Settings, for a history row's tap. */
private val LocalInheritanceExplorer = androidx.compose.runtime.staticCompositionLocalOf { com.kachat.app.models.KaspaExplorer.default }

/** Every transaction of one vault, as a Timed Vault's (iOS `InheritanceHistoryView`). */
@Composable
private fun InheritanceHistoryScreen(manager: InheritanceManager, id: InheritanceID, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    @Suppress("UNUSED_VARIABLE") val changes by manager.changes.collectAsState()
    val held by manager.held.collectAsState()
    val moves = remember(changes) { manager.moves(id) }
    var incomplete by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    var copied by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)
    suspend fun load() {
        isLoading = true
        incomplete = !manager.readHistory(id)
        isLoading = false
    }
    LaunchedEffect(id) {
        // the push lands first, as an address's page does
        delay(420L)
        load()
    }
    CovenantPage(title = stringResource(R.string.inh56_history), onBack = onBack) {
        val address = remember(held) { manager.endDay(id)?.let { manager.contract(id)?.address(it) } }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "balance") {
                // where its Kaspa is now: it moves with every check-in
                KaspaAddressBalanceCard(label = InheritanceText.title(id), sompi = held[id]?.values?.sum() ?: 0L, address = address)
            }
            manager.trustedAddress(id)?.let { trusted ->
                item(key = "trusted") {
                    Row(
                        Modifier.fillMaxWidth().sendKaspaGlass(18.dp).clickable(role = Role.Button) {
                            clipboard.setText(AnnotatedString(trusted))
                            haptic(IosHaptic.SUCCESS)
                            copied = true
                            scope.launch {
                                delay(1_600L)
                                copied = false
                            }
                        }.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.inh56_trusted_address), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            SendReviewAddress(trusted)
                            Text(stringResource(R.string.inh56_trusted_where), color = colors.textSecondary, fontSize = 13.sp)
                        }
                        Icon(if (copied) Icons.Filled.CheckCircle else Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.inh56_copy_address), tint = KaspaTeal, modifier = Modifier.size(18.dp))
                    }
                }
            }
            when {
                isLoading && moves.isEmpty() -> item(key = "loading") { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { IosActivityIndicator() } }
                moves.isEmpty() && incomplete -> item(key = "failed") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.inh56_could_not_load), color = colors.textSecondary, fontSize = 15.sp)
                        Text(stringResource(R.string.inh56_try_again), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { scope.launch { load() } })
                    }
                }
                moves.isEmpty() -> item(key = "none") { Text(stringResource(R.string.inh56_no_transactions), color = colors.textSecondary, fontSize = 15.sp) }
                else -> {
                    item(key = "state") {
                        if (isLoading) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { IosActivityIndicator() }
                        else if (incomplete) Text(stringResource(R.string.inh56_some_not_loaded), color = Color(0xFFFF9500), fontSize = 12.sp)
                    }
                    items(moves, key = { it.id }) { MoveRow(it) }
                }
            }
        }
    }
}

/** The Reset Address, the backup, and every vault's history, deleted ones' too (iOS `InheritanceDetailsView`). */
@Composable
private fun InheritanceDetailsScreen(manager: InheritanceManager, onBack: () -> Unit, onBackup: () -> Unit, onRepair: () -> Unit) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    @Suppress("UNUSED_VARIABLE") val changes by manager.changes.collectAsState()
    val needsBackup by manager.needsBackup.collectAsState()
    val moves = remember(changes) { manager.allMoves }
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { for (id in manager.vaults) quietly { manager.readHistory(id) } }
    CovenantPage(title = stringResource(R.string.inh56_vault_details), onBack = onBack) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (needsBackup) item(key = "repair") { VaultBackupCard(onTap = onRepair) }
            manager.resetAddress?.let { reset ->
                item(key = "reset") {
                    Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                            Text(stringResource(R.string.inh56_reset_address), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Icon(
                                Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.inh56_copy_address), tint = KaspaTeal,
                                modifier = Modifier.size(20.dp).clickable(role = Role.Button) {
                                    clipboard.setText(AnnotatedString(reset))
                                    haptic(IosHaptic.SUCCESS)
                                },
                            )
                        }
                        Text(reset, color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                        Text(stringResource(R.string.inh56_reset_where), color = colors.textSecondary, fontSize = 13.sp)
                    }
                }
            }
            if (manager.hasSetup) {
                item(key = "backup") { VaultBackupLink(stringResource(R.string.inh56_backup_link_detail), onBackup) }
            }
            item(key = "historyTitle") {
                Text(stringResource(R.string.inh56_history), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp))
            }
            if (moves.isEmpty()) {
                item(key = "none") { Text(stringResource(R.string.inh56_no_history), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
            } else {
                item(key = "moves") {
                    Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(horizontal = 16.dp, vertical = 6.dp)) {
                        for (move in moves) Box(Modifier.padding(vertical = 6.dp)) { MoveRow(move, showsVault = true) }
                    }
                }
            }
        }
    }
}

/** What's kept on chain for the vaults, part by part: Timed Vaults' list, as the iPhone's (`InheritanceBackupView`,
 *  `VaultBackupList`). */
@Composable
private fun InheritanceBackupScreen(manager: InheritanceManager, explorer: com.kachat.app.models.KaspaExplorer, onBack: () -> Unit) {
    val context = LocalContext.current
    VaultBackupList(note = stringResource(R.string.inh56_backup_note), explorer = explorer, onBack = onBack) {
        manager.backupLines()?.map { line ->
            val vault = line.vault
            if (vault == null) {
                VaultBackupLine(line.id, com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, context.getString(R.string.inh56_reset_address), context.getString(R.string.inh56_backup_reset_detail), line.coins)
            } else {
                VaultBackupLine(line.id, com.kachat.app.ui.theme.IosSymbols.Hourglass, InheritanceText.title(vault), context.getString(R.string.inh56_backup_vault_detail), line.coins)
            }
        }
    }
}

// Back Up Again, and reset

/** A part of the backup missing: which address pays to send it again, then its Review (iOS `InheritanceRepairView`). */
@Composable
private fun InheritanceRepair(viewModel: InheritanceViewModel, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val chatting by walletViewModel.address.collectAsState()
    val missing by viewModel.manager.missingSompi.collectAsState()
    var payers by remember { mutableStateOf<List<WalletService.SpendingAddressEntry>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var payer by remember { mutableStateOf<Int?>(null) }
    var reviewing by remember { mutableStateOf(false) }
    val need = maxOf(missing, com.kachat.app.services.covenants.WaitingPeriodManager.MARKER_PAYER_SOMPI)
    LaunchedEffect(Unit) {
        payers = viewModel.payers()
        loaded = true
    }
    DiscoverPayersOnce(walletViewModel) { payers = viewModel.payers() }
    val picked = payer
    if (reviewing && picked != null) {
        Review({ viewModel.manager.planRepair(picked) }, { reviewing = false }, onClose) { _, _ -> onClose() }
        return
    }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.inh56_back_up_again), onCancel = onClose)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // what's missing: from a coin to everything of a vault (audit 2026-12-16 I11)
            Text(com.kachat.app.services.accountString(R.string.inh56_you_need_around, ((need + 99_999_999L) / 100_000_000L).toInt(), KaspaUnit.symbol), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            VaultPayerList(payers.filter { it.balanceSompi >= need }, loaded, needs = null, payerIndex = payer, onPick = { payer = it }, onLeave = onClose)
        }
        Box(Modifier.padding(bottom = 8.dp)) { SendContinueButton(stringResource(R.string.inh56_review), payer != null) { reviewing = true } }
    }
}

/** Reset (as Timed Vaults'): only with every vault empty, and a yes to what it costs (iOS `InheritanceResetView`). */
@Composable
private fun InheritanceReset(manager: InheritanceManager, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    @Suppress("UNUSED_VARIABLE") val changes by manager.changes.collectAsState()
    val held by manager.held.collectAsState()
    var reviewing by remember { mutableStateOf(false) }
    var understands by remember { mutableStateOf(false) }
    val own = remember(changes) { manager.vaults }
    val isClear = own.all { held[it]?.values?.sum() == 0L }
    LaunchedEffect(Unit) { quietly { manager.lookAgain() } }
    if (reviewing) {
        Review({ manager.planReset() }, { reviewing = false }, onClose) { _, _ -> onClose() }
        return
    }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.inh56_reset_vaults), onCancel = onClose)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            SendStepQuestion(stringResource(if (isClear) R.string.inh56_ready_to_reset else R.string.inh56_move_out_first))
            if (own.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().sendKaspaGlass(18.dp)) {
                    for (id in own) {
                        val balance = held[id]?.values?.sum()
                        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                            Icon(
                                if (balance == 0L) Icons.Filled.CheckCircle else Icons.Filled.Error, contentDescription = null,
                                tint = if (balance == 0L) Color(0xFF34C759) else Color(0xFFFF9500), modifier = Modifier.size(22.dp),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(InheritanceText.title(id), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                if (balance != 0L) Text(stringResource(R.string.inh56_use_end_early), color = colors.textSecondary, fontSize = 13.sp)
                            }
                            Text(balance?.let(::amountText) ?: "--", color = colors.textSecondary, fontSize = 15.sp)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.inh56_reset_backup_back), color = colors.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
            }
            // Timed Vaults' own (iOS `VaultLossWarning`): what's lost, and a tick that it's understood
            VaultLossWarning(showsTick = isClear, understands = understands, onUnderstands = { understands = it })
        }
        Box(Modifier.padding(bottom = 8.dp)) { SendContinueButton(stringResource(R.string.inh56_continue), isClear && understands) { reviewing = true } }
    }
}

