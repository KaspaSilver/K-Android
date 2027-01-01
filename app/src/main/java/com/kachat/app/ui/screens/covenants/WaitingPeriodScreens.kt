package com.kachat.app.ui.screens.covenants

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowOutward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Outbox
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import com.kachat.app.R
import com.kachat.app.services.covenants.VaultID
import com.kachat.app.services.covenants.VaultRecovery
import com.kachat.app.services.covenants.WaitingPeriodHold
import com.kachat.app.services.covenants.WaitingPeriodManager
import com.kachat.app.services.explorer.ExplorerDeepLink
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionMenu
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuDots
import com.kachat.app.ui.components.PanelMenuOverlay
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.AddressCardActionButton
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.KaspaAddressBalanceCard
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.MiddleEllipsisText
import com.kachat.app.ui.screens.QuantumProtection
import com.kachat.app.ui.screens.QuantumProtectionTag
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.balanceCardBackground
import com.kachat.app.ui.screens.cardCorner
import com.kachat.app.ui.screens.kaspaFiatText
import com.kachat.app.ui.screens.rememberScreenRunning
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.WaitingPeriodViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Covenants (iOS 0c5a227d MoneyRulesViews.swift, owner 2026-12-04): rules for your Kaspa that the network itself keeps, a row for
// each kind: Kaspa Gifts, then Timed Vaults (the Vault, owner 2026-12-14, where Waiting Period was) and Inheritance Vaults.

/** The pages Covenants pushes (iOS's NavigationStack links), Wallet lit under them. */
object CovenantsRoutes {
    /** Kaspa Gifts ([KaspaGiftsScreen]): the gifts given. */
    const val GIFTS = "covenants_gifts"

    /** Timed Vaults ([WaitingPeriodsScreen]). */
    const val WAITING_PERIODS = "covenants_waiting_periods"

    /** Inheritance Vaults ([InheritanceScreen]). */
    const val INHERITANCE = "covenants_inheritance"
    val ALL: Set<String> = setOf(GIFTS, WAITING_PERIODS, INHERITANCE)
}

/** What Covenants lists (iOS `MoneyRulesView`). Pure. */
internal object CovenantsRows {
    /** Timed Vaults shows once it's out, or while it holds Kaspa. */
    fun showsWaitingPeriod(isComingSoon: Boolean, hasKaspaUnderRules: Boolean): Boolean = !isComingSoon || hasKaspaUnderRules

    /** What Kaspa Gifts' row says under its name: what's still waiting to be opened, else how many were given, else nothing. */
    sealed class GiftsDetail {
        data class Waiting(val sompi: Long) : GiftsDetail()
        data class Given(val count: Int) : GiftsDetail()
    }

    fun giftsDetail(lockedSompi: Long, givenCount: Int): GiftsDetail? = when {
        lockedSompi > 0L -> GiftsDetail.Waiting(lockedSompi)
        givenCount > 0 -> GiftsDetail.Given(givenCount)
        else -> null
    }
}

/**
 * Covenants (iOS `MoneyRulesView`): a row for each kind. [onOpenGifts] pushes Kaspa Gifts, [onOpenWaitingPeriods] Timed Vaults.
 * [onOpenInheritance]: Inheritance Vaults' row, with what they hold and its dot.
 */
@Composable
fun CovenantsScreen(
    walletViewModel: WalletViewModel,
    onBack: (() -> Unit)?,
    onOpenGifts: () -> Unit,
    onOpenWaitingPeriods: () -> Unit,
    onOpenInheritance: () -> Unit,
    viewModel: WaitingPeriodViewModel = hiltViewModel(),
    giftViewModel: com.kachat.app.viewmodels.KaspaGiftViewModel = hiltViewModel(),
    inheritanceViewModel: InheritanceViewModel = hiltViewModel(),
    connectionViewModel: com.kachat.app.viewmodels.ConnectionViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val manager = viewModel.manager
    val inheritance = inheritanceViewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    LaunchedEffect(ownAddress) {
        quietly { manager.run() }
        quietly { inheritance.run() }
    }
    // what Inheritance Vaults hold, and their dot: one that's over, theirs or left to them (iOS `inheritance.totalSompi`, `needsLook`)
    val inheritanceHeld by inheritance.held.collectAsState()
    val inheritanceLeft by inheritance.leftHeld.collectAsState()
    val inheritanceChanges by inheritance.changes.collectAsState()
    val inheritanceSompi = remember(inheritanceHeld) { inheritance.totalSompi }
    val inheritanceDot = remember(inheritanceHeld, inheritanceLeft, inheritanceChanges) { inheritance.needsLook }
    val balances by manager.balancesFlow.collectAsState()
    val holds by manager.holdsFlow.collectAsState()
    val onSafe by manager.onSafeFlow.collectAsState()
    val vaults by manager.vaultsFlow.collectAsState()
    val total = WaitingPeriodManager.total(balances, holds, onSafe)
    val waiting = remember(holds) { WaitingPeriodManager.waiting(holds) }
    val given by giftViewModel.manager.given.collectAsState()
    val giftStates by giftViewModel.manager.states.collectAsState()
    val giftsDetail = remember(given, giftStates) {
        val locked = com.kachat.app.services.covenants.KaspaGiftManager.lockedSompi(given, giftStates)
        CovenantsRows.giftsDetail(locked, com.kachat.app.services.covenants.KaspaGiftManager.sent(given, giftStates).size)
    }
    val showsWaiting = CovenantsRows.showsWaitingPeriod(WaitingPeriodManager.IS_COMING_SOON, waiting.isNotEmpty() || vaults.any { balances[it] != 0L })
    CovenantPage(title = stringResource(R.string.covuibb_covenants), onBack = onBack) {
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).padding(bottom = LocalDockInset.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(stringResource(R.string.c52_covenants_blurb), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 4.dp))
            CovenantsRow(
                title = stringResource(R.string.covuibb_kaspa_gifts),
                icon = com.kachat.app.ui.theme.IosSymbols.GiftFill,
                detail = when (val d = giftsDetail) {
                    is CovenantsRows.GiftsDetail.Waiting -> stringResource(R.string.grui_b4_waiting_to_be_opened, WaitingPeriodText.amount(d.sompi))
                    is CovenantsRows.GiftsDetail.Given -> stringResource(R.string.grui_b4_n_given, d.count)
                    null -> null
                },
                onClick = onOpenGifts,
            )
            if (showsWaiting) {
                // the Vault (owner, 2026-12-14), where Waiting Period was; its dot while Kaspa is on hold to send
                CovenantsRow(
                    title = vs(R.string.vault56_timed_vaults, "Timed Vaults"), icon = com.kachat.app.ui.theme.IosSymbols.LockShieldFill, // iOS "lock.shield.fill"
                    detail = if (total > 0L) WaitingPeriodText.amount(total) else null, dot = waiting.isNotEmpty(), onClick = onOpenWaitingPeriods,
                )
                // (owner, 2026-12-16)
                CovenantsRow(
                    title = vs(R.string.vault56_inheritance_vaults, "Inheritance Vaults"), icon = Icons.Filled.People,
                    detail = if (inheritanceSompi > 0L) WaitingPeriodText.amount(inheritanceSompi) else null, dot = inheritanceDot, onClick = onOpenInheritance,
                )
            } else {
                // on mainnet: there to see, marked Testnet Only, opening nothing (iOS 7ad2f09c, owner 2026-12-20)
                CovenantsRow(
                    title = vs(R.string.vault56_timed_vaults, "Timed Vaults"), icon = com.kachat.app.ui.theme.IosSymbols.LockShieldFill,
                    detail = null, testnetOnly = true, onClick = {},
                )
                CovenantsRow(
                    title = vs(R.string.vault56_inheritance_vaults, "Inheritance Vaults"), icon = Icons.Filled.People,
                    detail = null, testnetOnly = true, onClick = {},
                )
            }
            CovenantsTestnetSwitch(connectionViewModel, Modifier.padding(top = 8.dp))
        }
    }
}

/**
 * Settings > Advanced's Testnet switch, on Covenants too (iOS 7ad2f09c `MoneyRulesView.testnetSwitch`, owner 2026-12-20): the
 * vaults are on Testnet only for now. As there, the switch applies when K opens next ([com.kachat.app.util.KaspaNetwork.select]).
 */
@Composable
private fun CovenantsTestnetSwitch(connectionViewModel: com.kachat.app.viewmodels.ConnectionViewModel, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val selected by com.kachat.app.util.KaspaNetwork.selected.collectAsState()
    val isTestnet = selected == com.kachat.app.util.KaspaNetwork.Type.TESTNET
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(com.kachat.app.ui.theme.IosSymbols.TestTube2, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.testnet), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            com.kachat.app.ui.theme.IosSwitch(
                checked = isTestnet,
                onCheckedChange = { on ->
                    connectionViewModel.switchNetwork(if (on) com.kachat.app.util.KaspaNetwork.Type.TESTNET else com.kachat.app.util.KaspaNetwork.Type.MAINNET)
                    haptic(IosHaptic.SUCCESS)
                },
                onColor = colors.warning,
            )
        }
        Text(stringResource(R.string.vt56_try_on_testnet), color = colors.textSecondary, fontSize = 15.sp)
        if (selected != com.kachat.app.util.KaspaNetwork.launch) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = colors.warning, modifier = Modifier.size(20.dp))
                Text(
                    stringResource(if (isTestnet) R.string.testnet_restart_to_testnet else R.string.testnet_restart_to_mainnet),
                    color = colors.textPrimary, fontSize = 15.sp,
                )
            }
        }
    }
}

/** One of Covenants' rows: the icon in its circle ([dot]: a red dot on it, as the dock's Wallet has), the name with [detail]
 *  under it in K's green, and the chevron. */
@Composable
private fun CovenantsRow(title: String, icon: ImageVector, detail: String?, dot: Boolean = false, testnetOnly: Boolean = false, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp)
            .then(
                // [testnetOnly]: shown on mainnet, dimmed with a Testnet Only tag and no chevron, opening nothing (iOS 7ad2f09c)
                if (testnetOnly) Modifier.semantics(mergeDescendants = true) {}
                else Modifier.clickable(role = Role.Button) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onClick()
                }
            )
            .padding(16.dp)
            .alpha(if (testnetOnly) 0.6f else 1f),
    ) {
        Box(Modifier.size(48.dp)) {
            Box(Modifier.size(48.dp).background(KaspaTeal.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
            }
            if (dot) RedDot(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (detail != null) Text(detail, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
        }
        if (testnetOnly) {
            Text(
                stringResource(R.string.vt56_testnet_only), color = colors.warning, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.background(colors.warning.copy(alpha = 0.15f), CircleShape).padding(horizontal = 10.dp, vertical = 5.dp),
            )
        } else {
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
        }
    }
}

/** A look that says nothing when it fails: what's on screen stays. */
internal suspend fun quietly(look: suspend () -> Unit) {
    try {
        look()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("Covenants", "A look failed: ${e.message}")
    }
}

/** What Timed Vaults' sheet is for (iOS `WaitingPeriodsView.Sheet`). */
private sealed class VaultSheet {
    /** The Recovery Phrase first, then the delay (owner, 2026-12-14). */
    object Recovery : VaultSheet()
    object SetUp : VaultSheet()
    data class Add(val vault: VaultID) : VaultSheet()
    data class Send(val vault: VaultID) : VaultSheet()

    /** To a fresh quantum-protected address of yours: the way out of a rule, through its wait like any other. */
    data class TakeOut(val vault: VaultID) : VaultSheet()

    /** The Recovery Phrase typed in to cancel one withdrawal. */
    data class Cancel(val hold: WaitingPeriodHold) : VaultSheet()

    /** The Recovery Phrase typed in to send one now (owner, 2026-12-16). */
    data class Hurry(val hold: WaitingPeriodHold) : VaultSheet()

    /** One back into its vault: the account's words are enough. */
    data class Back(val hold: WaitingPeriodHold) : VaultSheet()
    data class Sweep(val vault: VaultID) : VaultSheet()
    data class Delete(val vault: VaultID) : VaultSheet()

    /** A vault of a setup whose Recovery Phrase was let go of, to its Trusted Address. */
    data class Escape(val vault: VaultID) : VaultSheet()

    /** I Lost My Recovery Phrase: everything to the Trusted Address, then the reset. */
    object EscapeAll : VaultSheet()
    object Repair : VaultSheet()
    object Reset : VaultSheet()
    object MoveFromSafe : VaultSheet()

    /** What a vault is, again: How Timed Vaults Work (owner, 2026-12-14). */
    object About : VaultSheet()
}

/** The pages pushed over Timed Vaults (iOS's navigation destinations). */
private sealed class VaultPage {
    data class History(val vault: VaultID) : VaultPage()
    object Details : VaultPage()
    object Addresses : VaultPage()
    object Backup : VaultPage()
}

/** The vaults, each with what it holds, and the withdrawals on hold (iOS `WaitingPeriodsView`). */
@Composable
fun WaitingPeriodsScreen(
    walletViewModel: WalletViewModel,
    onBack: () -> Unit,
    viewModel: WaitingPeriodViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val manager = viewModel.manager
    val explorer by walletViewModel.kaspaExplorer.collectAsState()
    val ownAddress by walletViewModel.address.collectAsState()
    val vaults by manager.vaultsFlow.collectAsState()
    val balances by manager.balancesFlow.collectAsState()
    val holds by manager.holdsFlow.collectAsState()
    val busy by manager.busyFlow.collectAsState()
    val titles by manager.titlesFlow.collectAsState()
    val onSafe by manager.onSafeFlow.collectAsState()
    val needsBackup by manager.needsBackupFlow.collectAsState()
    val isBackupGone by manager.isBackupGoneFlow.collectAsState()
    val retiredSafe by manager.retiredSafeFlow.collectAsState()
    val hasLooked by manager.hasLookedFlow.collectAsState()
    val currentAt by manager.currentFlow.collectAsState()
    val setupChanges by manager.changesFlow.collectAsState()
    val waiting = remember(holds) { WaitingPeriodManager.waiting(holds) }
    // a stranger's coin at a hold address too, to put back or send to the Safe Address (iOS 953af3a1, audit 2026-12-21 M2)
    val onHold = remember(holds) { WaitingPeriodManager.waiting(holds) + WaitingPeriodManager.strays(holds) }
    val leftHolds = remember(holds) { WaitingPeriodManager.left(holds) }
    val past = remember(holds) { WaitingPeriodManager.past(holds) }
    val hasSetup = remember(setupChanges, ownAddress, vaults) { manager.hasSetup }
    val generation = remember(setupChanges, ownAddress, vaults) { manager.generation }
    var sheet by remember { mutableStateOf<VaultSheet?>(null) }
    /** The sheet a closing one asked for next (Backup's Set Up, Escape's Reset): opened once it has gone. */
    var queuedSheet by remember { mutableStateOf<VaultSheet?>(null) }
    fun openQueuedSheet() {
        val queued = queuedSheet ?: return
        queuedSheet = null
        scope.launch {
            // iOS opens it half a second after the first started to go; this one has already gone
            delay(200L)
            sheet = queued
        }
    }
    var page by remember { mutableStateOf<VaultPage?>(null) }
    com.kachat.app.ui.screens.OnHubSectionLeft { sheet = null }
    var cancelling by remember { mutableStateOf<WaitingPeriodHold?>(null) }
    var sendingNow by remember { mutableStateOf<WaitingPeriodHold?>(null) }
    var sendProblem by remember { mutableStateOf<String?>(null) }
    var sweeping by remember { mutableStateOf<VaultID?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<String?>(null) }
    val menu = remember { PanelMenu() }
    val dockInset = LocalDockInset.current
    val hasVaults = vaults.isNotEmpty()
    val canAdd = !WaitingPeriodManager.IS_COMING_SOON && vaults.count { it.generation == generation } < VaultRecovery.MAX_VAULTS
    /** The addresses, the backup, Reset and what's past. */
    val hasDetails = hasSetup || past.isNotEmpty()

    // on the foreground beat; nothing asked while K isn't active (audit 2026-12-10-2 L10)
    var first by remember { mutableStateOf(true) }
    // after the first look each time it's shown, on the manager's own pace (iOS 953af3a1, audit 2026-12-21 B8)
    val isShownNow = rememberScreenRunning(Lifecycle.State.STARTED)
    var hasRunHere by remember(isShownNow, ownAddress) { mutableStateOf(false) }
    LookWhileShown(ownAddress, beatOffsetMs = 3_000L) {
        if (first) manager.opened()
        first = false
        if (!hasRunHere || manager.isDueOnBeat()) {
            hasRunHere = true
            manager.run()
            manager.safeHoldings()
        }
    }
    LaunchedEffect(ownAddress) { quietly { manager.refreshTitles() } }
    DisposableEffect(Unit) {
        manager.isListShown.value = true
        onDispose { manager.isListShown.value = false }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val running = rememberScreenRunning(Lifecycle.State.STARTED)
    LaunchedEffect(running, holds) {
        while (running) {
            now = System.currentTimeMillis()
            delay(CovenantTime.MINUTE_MS - now % CovenantTime.MINUTE_MS)
        }
    }

    /** Create a Vault: the Recovery Phrase first, unless this account has one. */
    fun create() {
        sheet = if (!manager.hasSetup) VaultSheet.Recovery else VaultSheet.SetUp
    }

    fun scan() {
        if (isScanning) return
        isScanning = true
        scope.launch {
            val message = vaultScanMessage(context) { manager.scanForPast() }
            isScanning = false
            if (message != null) scanResult = message else haptic(IosHaptic.SUCCESS)
        }
    }

    /** After the panel it came from has gone. */
    fun open(next: VaultSheet) {
        scope.launch {
            delay(350L)
            sheet = next
        }
    }

    when (val shown = page) {
        is VaultPage.History -> {
            com.kachat.app.ui.theme.PageColors(white = false) { VaultHistoryScreen(shown.vault, manager, explorer, onBack = { page = null }) }
            return
        }
        VaultPage.Details -> {
            VaultDetailsScreen(manager, explorer, walletViewModel, onBack = { page = null }, onBackup = { page = VaultPage.Backup })
            return
        }
        VaultPage.Backup -> {
            BackHandler { page = VaultPage.Details }
            VaultBackupScreen(manager, explorer, onBack = { page = VaultPage.Details })
            return
        }
        VaultPage.Addresses -> {
            com.kachat.app.ui.theme.PageColors(white = false) { VaultAddressesScreen(
                vaults.map { vault ->
                    VaultAddressesVault(vault.raw, WaitingPeriodText.title(vault.wait), lines = { manager.addressLines(vault) }, balances = { manager.addressBalances(vault) })
                },
                note = vs(R.string.vault56_addresses_note, "All 1,000 addresses this vault can use. Opening this page checks them all, and any Kaspa found is part of your vault again. To add Kaspa, always use Receive."),
                explorer = explorer, onBack = { page = null },
            ) }
            return
        }
        null -> Unit
    }

    val options = buildList {
        if (canAdd) add(FloatingActionItem(if (hasVaults) vs(R.string.vault56_add_timed_vault, "Add Timed Vault") else vs(R.string.vault56_create, "Create a Timed Vault"), Icons.Filled.Add) { create() })
        // with a setup on this phone its vaults are kept up with anyway
        if (!hasSetup && !WaitingPeriodManager.IS_COMING_SOON) add(FloatingActionItem(vs(R.string.vault56_scan_past, "Scan for Past Vaults"), Icons.Filled.Refresh) { scan() })
        if (hasDetails) add(FloatingActionItem(vs(R.string.vault56_details, "Timed Vault Details"), Icons.Outlined.Info) { page = VaultPage.Details })
        if (hasVaults) add(FloatingActionItem(vs(R.string.vault56_vault_addresses, "Vault Addresses"), Icons.Filled.FormatListNumbered) { page = VaultPage.Addresses })
        // the empty screen is that page
        if (hasVaults) add(FloatingActionItem(vs(R.string.vault56_how_it_works, "How Timed Vaults Work"), Icons.Filled.HelpOutline) { sheet = VaultSheet.About })
        // always there with a setup: until everything is empty it says what isn't (owner, 2026-12-16)
        if (hasSetup) add(FloatingActionItem(vs(R.string.vault56_reset_vaults, "Reset Timed Vaults"), Icons.Filled.RestartAlt, startsGroup = true, isDestructive = true) { sheet = VaultSheet.Reset })
    }

    Box(Modifier.fillMaxSize()) {
        CovenantPage(title = vs(R.string.vault56_timed_vaults, "Timed Vaults"), onBack = onBack, isRoot = true) {
            if (!hasVaults) {
                VaultIntro(Modifier.weight(1f))
                if (!WaitingPeriodManager.IS_COMING_SOON) VaultActionsRoom(isLooking = !hasSetup && !hasLooked && !isScanning)
            } else {
                VaultRefreshBox(
                    onRefresh = { quietly { manager.lookAgain(); manager.safeHoldings() } },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp + dockInset),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        if (isBackupGone) item(key = "gone") { VaultBackupCard(isGone = true) { sheet = VaultSheet.Reset } }
                        if (needsBackup) item(key = "repair") { VaultBackupCard { sheet = VaultSheet.Repair } }
                        if (onHold.isNotEmpty()) {
                            item(key = "onHold") { SectionName(vs(R.string.vault56_on_hold, "On Hold")) }
                            items(onHold, key = { "hold-${it.txId}" }) { hold ->
                                HoldCard(
                                    hold, WaitingPeriodManager.title(hold, titles), now, isBusy = hold.txId in busy,
                                    onSendNow = { sendingNow = hold }, onHurry = { sheet = VaultSheet.Hurry(hold) }, onCancel = { cancelling = hold },
                                )
                            }
                        }
                        items(leftHolds, key = { "left-${it.txId}" }) { LeftCard(it) }
                        items(vaults, key = { "vault-${it.raw}" }) { vault ->
                            val held = balances[vault]
                            val isWaiting = waiting.any { it.vault == vault }
                            val left = maxOf(0, com.kachat.app.services.covenants.WaitingPeriod.CHAIN_LENGTH - (currentAt["${vault.raw}"] ?: 0))
                            RuleCard(
                                vault = vault, held = held, isWaiting = isWaiting, left = left, menu = menu, isRetired = vault.generation != generation,
                                retiredSafe = retiredSafe[vault] ?: 0L, isMissing = manager.isMissingKaspa(vault),
                                onDelete = { open(VaultSheet.Delete(vault)) }, onEscape = { sheet = VaultSheet.Escape(vault) },
                                onSend = { sheet = VaultSheet.Send(vault) }, onReceive = { sheet = VaultSheet.Add(vault) },
                                onTakeOut = { sheet = VaultSheet.TakeOut(vault) }, onSweep = { sweeping = vault }, onOpen = { page = VaultPage.History(vault) },
                            )
                        }
                        if (onSafe > 0L) item(key = "safe") { SafeRow(onSafe) { page = VaultPage.Details } }
                    }
                }
            }
        }
        // everything that isn't one vault's, in one button, with no vault yet too (owner, 2026-12-16 and 2026-12-17)
        if (hasVaults || !WaitingPeriodManager.IS_COMING_SOON || hasDetails) {
            FloatingActionMenu(
                label = vs(R.string.vault56_vault_actions, "Vault Actions"), items = options, icon = com.kachat.app.ui.theme.IosSymbols.SliderHorizontal3, width = 280.dp,
                bottomInset = dockInset, pillTitle = if (isScanning) vs(R.string.vault56_scanning, "Scanning…") else vs(R.string.vault56_vault_actions, "Vault Actions"),
                isBusy = isScanning,
            )
        }
        PanelMenuOverlay(menu)
    }

    PanelNotice(vs(R.string.vault56_scan_past, "Scan for Past Vaults"), scanResult) { scanResult = null }
    PanelNotice(vs(R.string.vault56_not_sent_yet, "Not Sent Yet"), sendProblem) { sendProblem = null }
    PanelQuestion(
        question = sendingNow?.let { hold ->
            PanelMenu.Question(
                context.getString(R.string.vault56_send_this_now),
                context.getString(if (hold.wasStartedHere) R.string.a20_send_this_now_note else R.string.vault56_send_this_now_note, WaitingPeriodText.amount(hold.sompi), WaitingPeriodManager.title(hold, titles)),
            )
        },
        choices = sendingNow.let { hold ->
            listOf(
                FloatingActionItem(vs(R.string.vault56_send_it, "Send It"), Icons.Filled.ArrowUpward) { hold?.let { scope.launch { sendProblem = manager.sendNow(it) } } },
                FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close, startsGroup = true),
            )
        },
        onDone = { sendingNow = null },
    )
    PanelQuestion(
        question = cancelling?.let { hold ->
            // a stranger's coin is no send of yours to cancel: only where it goes (iOS 03fbc59c)
            if (hold.stray == true) PanelMenu.Question(context.getString(R.string.s561_move_where), "")
            else PanelMenu.Question(
                context.getString(R.string.vault56_cancel_this_send),
                context.getString(R.string.vault56_cancel_this_send_note, WaitingPeriodText.amount(hold.sompi), WaitingPeriodManager.title(hold, titles)),
            )
        },
        choices = cancelling.let { hold ->
            listOfNotNull(
                // none on the last rule: there's no address after it (iOS 953af3a1, audit 2026-12-21 L-Vaults)
                if ((hold?.index ?: 0) < com.kachat.app.services.covenants.WaitingPeriod.CHAIN_LENGTH - 1) {
                    FloatingActionItem(vs(R.string.vault56_put_back, "Put Back in Vault"), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward) { hold?.let { open(VaultSheet.Back(it)) } }
                } else {
                    null
                },
                FloatingActionItem(vs(R.string.vault56_send_to_safe, "Send to Safe Address"), com.kachat.app.ui.theme.IosSymbols.LockShield, isDestructive = true) { hold?.let { open(VaultSheet.Cancel(it)) } },
                if (hold?.stray == true) FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close, startsGroup = true)
                else FloatingActionItem(vs(R.string.vault56_let_it_go, "Let It Go Ahead"), com.kachat.app.ui.theme.IosSymbols.Hourglass, startsGroup = true),
            )
        },
        onDone = { cancelling = null },
    )
    PanelQuestion(
        question = sweeping?.let {
            PanelMenu.Question(
                context.getString(R.string.vault56_sweep_question),
                context.getString(R.string.vault56_sweep_note),
            )
        },
        choices = sweeping.let { vault ->
            listOf(
                FloatingActionItem(vs(R.string.vault56_sweep_to_safe, "Sweep to Safe Address"), com.kachat.app.ui.theme.IosSymbols.LockShield, isDestructive = true) { vault?.let { open(VaultSheet.Sweep(it)) } },
                FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close, startsGroup = true),
            )
        },
        onDone = { sweeping = null },
    )

    sheet?.let { shown ->
        val done = {
            sheet = null
            scope.launch { quietly { manager.run(); manager.safeHoldings() } }
            openQueuedSheet()
            Unit
        }
        // only Cancel closes setup until the vault is made (owner, 2026-12-15), never a swipe down
        IosFullSheet(onDismissed = done, swipeToDismiss = false) { close ->
            VaultSheetContent(shown, manager, explorer, walletViewModel, close, next = { queuedSheet = it })
        }
    }
}

@Composable
private fun VaultSheetContent(
    shown: VaultSheet, manager: WaitingPeriodManager, explorer: com.kachat.app.models.KaspaExplorer, walletViewModel: WalletViewModel, close: () -> Unit,
    /** The sheet to open once this one has gone (iOS `open(_:)`, half a second after). */
    next: (VaultSheet) -> Unit,
) {
    val action: @Composable (suspend () -> com.kachat.app.services.covenants.VaultPlan) -> Unit = { make ->
        VaultActionScreen(manager, explorer, make = make, onCancel = close) { _, _ -> close() }
    }
    when (shown) {
        VaultSheet.Recovery -> VaultRecoverySetup(manager, explorer, onCancel = close, walletViewModel = walletViewModel) {
            // Set Up once this sheet has gone (iOS: half a second after): queued with the page, whose scope outlives this
            // sheet's - this one's was cancelled as the sheet left, and Set Up never came
            next(VaultSheet.SetUp)
            close()
        }
        VaultSheet.SetUp -> WaitingPeriodSetUp(manager, explorer, walletViewModel, onClose = close)
        is VaultSheet.Add -> WaitingPeriodReceive(shown.vault, manager, walletViewModel, onClose = close)
        is VaultSheet.Send -> WaitingPeriodSend(shown.vault, toSelf = false, manager = manager, walletViewModel = walletViewModel, onClose = close)
        is VaultSheet.TakeOut -> WaitingPeriodSend(shown.vault, toSelf = true, manager = manager, walletViewModel = walletViewModel, onClose = close)
        is VaultSheet.Cancel -> VaultPhraseActionScreen(manager, explorer, vs(R.string.vault56_cancel_the_send, "Cancel the Send"), close, make = { manager.planCancel(shown.hold, it) }) { _, _ -> close() }
        is VaultSheet.Hurry -> VaultPhraseActionScreen(manager, explorer, vs(R.string.vault56_speed_up, "Speed Up"), close, make = { manager.planHurry(shown.hold, it) }) { _, _ -> close() }
        is VaultSheet.Back -> action { manager.planBack(shown.hold) }
        is VaultSheet.Sweep -> VaultPhraseActionScreen(manager, explorer, vs(R.string.vault56_sweep_to_safe, "Sweep to Safe Address"), close, make = { manager.planSweep(shown.vault, it) }) { _, _ -> close() }
        is VaultSheet.Delete -> action { manager.planDelete(shown.vault) }
        is VaultSheet.Escape -> action { manager.planEscape(shown.vault) }
        VaultSheet.EscapeAll -> VaultActionScreen(manager, explorer, make = { manager.planEscape(null) }, onCancel = close) { _, allSent ->
            // only once nothing is left behind; opened by the page once this sheet has gone (see Recovery)
            if (allSent) next(VaultSheet.Reset)
            close()
        }
        VaultSheet.Repair -> action { manager.planRepair() }
        VaultSheet.Reset -> VaultResetScreen(manager, explorer, walletViewModel, onClose = close)
        VaultSheet.MoveFromSafe -> SafeAddressMove(manager, explorer, onDone = close)
        VaultSheet.About -> {
            BackHandler(onBack = close)
            Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
                SendStepHeader(vs(R.string.vault56_timed_vaults, "Timed Vaults"), onCancel = close)
                VaultIntro(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SectionName(title: String) {
    Text(title, color = LocalAppColors.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp).padding(top = 4.dp))
}

/** What a Timed Vault is, on one screen with no scrolling (owner, 2026-12-15): the icon shrinks on a smaller phone; only very
 *  large text ever scrolls. */
@Composable
private fun VaultIntro(modifier: Modifier) {
    val colors = LocalAppColors.current
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val icon = when {
            maxHeight > 640.dp -> 104.dp
            maxHeight > 520.dp -> 64.dp
            else -> 0.dp
        }
        val tight = maxHeight < 460.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = if (tight) 4.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (icon > 70.dp) 18.dp else if (tight) 8.dp else 12.dp),
        ) {
            if (icon > 0.dp) {
                Box(Modifier.padding(top = if (icon > 70.dp) 12.dp else 4.dp).size(icon).background(KaspaTeal.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(com.kachat.app.ui.theme.IosSymbols.LockShieldFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(icon * 0.5f)) // iOS "lock.shield.fill"
                }
            }
            Text(vs(R.string.vault56_intro_title, "A Timed Vault for Your Kaspa"), color = colors.textPrimary, fontSize = if (tight) 20.sp else 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            val size = if (tight) 13.sp else 15.sp
            Column(
                Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(horizontal = if (tight) 12.dp else 16.dp, vertical = if (tight) 10.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (icon > 70.dp) 14.dp else if (tight) 5.dp else 10.dp),
            ) {
                IntroPoint(com.kachat.app.ui.theme.IosSymbols.Hourglass, vs(R.string.vault56_intro_waits, "Every withdrawal waits first, from 10 minutes to 30 days."), size)
                IntroPoint(com.kachat.app.ui.theme.IosSymbols.KeyFill, vs(R.string.vault56_intro_phrase, "Your 12-word Recovery Phrase can stop one, or send it right away. Keep it apart from your account's words."), size)
                IntroPoint(Icons.Filled.VerifiedUser, vs(R.string.vault56_intro_phone, "Someone with your phone or your words can't get your Kaspa out before you stop them."), size)
                IntroPoint(com.kachat.app.ui.theme.IosSymbols.PersonBadgeShieldCheckmarkFill, vs(R.string.vault56_intro_trusted, "If you lose your Recovery Phrase, everything can go to your Trusted Address."), size)
                IntroPoint(com.kachat.app.ui.theme.IosSymbols.SmallcircleFilledCircle, vs(R.string.vault56_backup_note, "About 10 KAS is kept on chain as a backup, so your account's words alone restore your vaults. It comes back when you reset."), size)
            }
        }
    }
}

@Composable
private fun IntroPoint(icon: ImageVector, text: String, size: androidx.compose.ui.unit.TextUnit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) { Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp)) }
        Text(text, color = LocalAppColors.current.textPrimary, fontSize = size, modifier = Modifier.weight(1f))
    }
}

/** A vault swept or a withdrawal cancelled reads 0 right above this (audit 2026-12-17): where it went. Details has the rest. */
@Composable
private fun SafeRow(sompi: Long, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).clickable(role = Role.Button) {
            haptic(IosHaptic.IMPACT_LIGHT)
            onClick()
        }.padding(18.dp),
    ) {
        Icon(com.kachat.app.ui.theme.IosSymbols.LockShieldFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(vs(R.string.vault56_safe_address, "Safe Address"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(vs(R.string.vault56_move_from_safe, "Move from Safe Address"), color = colors.textSecondary, fontSize = 12.sp)
        }
        KachatFitText(WaitingPeriodText.amount(sompi), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, minScale = 0.6f)
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp).mirrorInRtl())
    }
}

/** One vault: what it holds ([held] null: not read yet), how many addresses it has left, and what can be done with it. */
@Composable
private fun RuleCard(
    vault: VaultID, held: Long?, isWaiting: Boolean, left: Int, menu: PanelMenu, isRetired: Boolean, retiredSafe: Long, isMissing: Boolean,
    onDelete: () -> Unit, onEscape: () -> Unit, onSend: () -> Unit, onReceive: () -> Unit, onTakeOut: () -> Unit, onSweep: () -> Unit, onOpen: () -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = rememberHaptics()
    val isEmpty = held == 0L && !isWaiting
    Column(
        modifier = Modifier.fillMaxWidth().balanceCardBackground().clickable(onClickLabel = vs(R.string.vault56_tap_history, "Tap to View History")) {
            haptic(IosHaptic.IMPACT_LIGHT)
            onOpen()
        }.padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(remember(vault) { WaitingPeriodText.title(vault.wait) }, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (isEmpty) {
                PanelMenuDots(menu, Modifier.cardCorner()) {
                    listOf(FloatingActionItem(context.getString(R.string.vault56_delete_for_good), Icons.Filled.Delete, isDestructive = true, action = onDelete))
                }
            }
        }
        // it moves on to an address nobody has seen the key of with every send, until the chain is used up (owner, 2026-12-14)
        QuantumProtectionTag(if (left > 0) QuantumProtection.PROTECTED else if ((held ?: 0L) > 0L) QuantumProtection.REVEALED_WITH_FUNDS else QuantumProtection.NOT_PROTECTED)
        KachatFitText(held?.let { WaitingPeriodText.amount(it) } ?: "--", color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
        held?.let { kaspaFiatText(it) }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
        if (left <= WaitingPeriodManager.FEW_ADDRESSES_LEFT) ChainEndNote(left, (held ?: 0L) > 0L)
        if (isRetired) {
            if ((held ?: 0L) > 0L || isWaiting || retiredSafe > 0L) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.padding(top = 12.dp).fillMaxWidth().height(46.dp).background(KaspaTeal, CircleShape).clickable(role = Role.Button) {
                        haptic(IosHaptic.IMPACT_LIGHT)
                        onEscape()
                    },
                ) { Text(vs(R.string.vault56_send_to_trusted, "Send to Trusted Address"), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                AddressCardActionButton(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward, enabled = (held ?: 0L) > 0L, onClick = onSend)
                if (!WaitingPeriodManager.IS_COMING_SOON) AddressCardActionButton(vs(R.string.vault56_receive, "Receive"), Icons.Filled.ArrowDownward, enabled = left > 0, onClick = onReceive)
                AddressCardActionButton(vs(R.string.vault56_take_out, "Take Out"), Icons.Outlined.Outbox, /* iOS "tray.and.arrow.up" */ enabled = (held ?: 0L) > 0L, onClick = onTakeOut)
                AddressCardActionButton(vs(R.string.vault56_sweep, "Sweep"), com.kachat.app.ui.theme.IosSymbols.LockShield, /* iOS "lock.shield" */ enabled = (held ?: 0L) > 0L || isWaiting || isMissing, onClick = onSweep)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Text(vs(R.string.vault56_tap_history, "Tap to View History"), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp).mirrorInRtl())
        }
    }
}

/** Near the end of a vault's 1,000 addresses, and once it's used up (owner, 2026-12-14): one address goes with every send. */
@Composable
private fun ChainEndNote(left: Int, holdsKaspa: Boolean) {
    val colors = LocalAppColors.current
    val usedUp = left == 0
    val text = when {
        usedUp && holdsKaspa -> vs(R.string.vault56_used_up_sweep, "This vault is used up, and its last address's key is on chain. Sweep its Kaspa to your Safe Address, and make a new Timed Vault.")
        usedUp -> vs(R.string.vault56_used_up_short, "This vault is used up. Make a new Timed Vault for more Kaspa.")
        left == 1 -> vs(R.string.vault56_last_left, "Last address left: the next send must send everything. Make a new Timed Vault soon.")
        else -> vs(R.string.vault56_n_left, "%d addresses left: each send uses one. Make a new Timed Vault soon.", left)
    }
    val tint = if (usedUp && holdsKaspa) colors.danger else colors.warning
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 8.dp).fillMaxWidth().background(tint.copy(alpha = 0.14f), RoundedCornerShape(12.dp)).padding(10.dp),
    ) {
        Icon(Icons.Filled.Warning, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
        Text(text, color = colors.textPrimary, fontSize = 12.sp)
    }
}

/** A withdrawal on hold: for whom, how far its wait is, Speed Up or Send It, and Cancel. */
@Composable
private fun HoldCard(hold: WaitingPeriodHold, title: String, now: Long, isBusy: Boolean, onSendNow: () -> Unit, onHurry: () -> Unit, onCancel: () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KachatFitText(WaitingPeriodText.amount(hold.sompi), color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, minScale = 0.6f, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Icon(com.kachat.app.ui.theme.IosSymbols.Hourglass, contentDescription = null, tint = colors.warning, modifier = Modifier.size(20.dp))
        }
        if (hold.stray == true) {
            Text(stringResource(R.string.s561_move_note), color = colors.textSecondary, fontSize = 15.sp)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.to), color = colors.textSecondary, fontSize = 15.sp)
                MiddleEllipsisText(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
            }
        }
        // someone else's coin on the hold address: no countdown and no alarm, only a way to move it (iOS 953af3a1)
        if (hold.stray != true) {
            LinearProgressIndicator(
                progress = { ((now - hold.startedAt).toFloat() / (hold.wait * 1_000f)).coerceIn(0f, 1f) },
                color = colors.warning, trackColor = colors.textSecondary.copy(alpha = 0.2f), modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
            )
            Text(holdLine(hold, now), color = colors.textSecondary, fontSize = 15.sp)
        }
        if (!hold.wasStartedHere && hold.stray != true) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                Text(vs(R.string.vault56_not_started_here_card, "This wasn't started on this phone. If it wasn't you, cancel it now."), color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // who it was for isn't known: it can only come back
            if (hold.isKnown) {
                // K never lets through by itself what it didn't start (audit 2026-12-17 V1), nor what a stop was tried on (iOS
                // 75f61141, audit 2026-12-20 M10)
                if (!hold.letsThroughBySelf && hold.leavesAt <= now) HoldButton(vs(R.string.vault56_send_it, "Send It"), KaspaTeal, false, !isBusy, onSendNow)
                else HoldButton(vs(R.string.vault56_speed_up, "Speed Up"), KaspaTeal, false, !isBusy, onHurry)
            }
            if (hold.stray == true) HoldButton(stringResource(R.string.s561_move_it), KaspaTeal, isBusy, !isBusy, onCancel)
            else HoldButton(stringResource(R.string.cancel), colors.danger, isBusy, !isBusy, onCancel)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.HoldButton(title: String, tint: Color, isBusy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val haptic = rememberHaptics()
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.weight(1f).height(46.dp).clip(CircleShape).background(tint.copy(alpha = 0.14f)).clickable(enabled = enabled, role = Role.Button) {
            haptic(IosHaptic.IMPACT_LIGHT)
            onClick()
        },
    ) {
        if (isBusy) IosActivityIndicator(color = tint) else Text(title, color = tint, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun holdLine(hold: WaitingPeriodHold, now: Long): String {
    if (!hold.isKnown) return vs(R.string.vault56_unknown_recipient_long, "K can't find who this was for. Put it back in the vault, then send it again.")
    if (hold.isUnsure) return stringResource(R.string.indexer_status_checking)
    val left = WaitingPeriodText.left(hold.leavesAt, now) ?: return if (hold.letsThroughBySelf) stringResource(R.string.covuibb_wait_is_over)
        else vs(R.string.vault56_over_any_moment, "Its wait is over, so it can leave at any moment.")
    return stringResource(R.string.covuibb_leaves_in, left)
}

/** One that's gone: nothing can stop it any more. */
@Composable
private fun LeftCard(hold: WaitingPeriodHold) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp)) {
        IosActivityIndicator(Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(WaitingPeriodText.amount(hold.sompi), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(vs(R.string.vault56_it_left, "It left your vault. K is finding out where it went."), color = colors.textSecondary, fontSize = 15.sp)
        }
    }
}

/** One vault's page (owner, 2026-12-15): what it holds and every transaction it ever had, as any address's history, across all the
 *  addresses its chain has used and its withdrawals (iOS `VaultHistoryView`). */
@Composable
private fun VaultHistoryScreen(vault: VaultID, manager: WaitingPeriodManager, explorer: com.kachat.app.models.KaspaExplorer, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val balances by manager.balancesFlow.collectAsState()
    val currentAt by manager.currentFlow.collectAsState()
    val titles by manager.titlesFlow.collectAsState()
    var moves by remember { mutableStateOf(manager.knownHistory(vault).orEmpty()) }
    var incomplete by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(false) }
    var address by remember { mutableStateOf(manager.knownAddress(vault)) }
    suspend fun load() {
        isLoading = true
        val (read, complete) = manager.history(vault)
        // a read that failed with nothing keeps what's shown
        if (complete || read.isNotEmpty()) moves = read
        incomplete = !complete
        isLoading = false
        address = manager.currentAddress(vault)
    }
    LaunchedEffect(currentAt["${vault.raw}"]) { address = manager.currentAddress(vault) }
    LaunchedEffect(vault) {
        isLoading = true
        // the push lands first, as an address's page does
        delay(420L)
        load()
    }
    BackHandler(onBack = onBack)
    CovenantPage(title = vs(R.string.vault56_history, "History"), onBack = onBack) {
        VaultRefreshBox(onRefresh = { load() }, modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // the full address too, as Manage Addresses' history has it (owner, 2026-12-15)
                item(key = "card") { KaspaAddressBalanceCard(label = WaitingPeriodText.title(vault.wait), sompi = balances[vault] ?: 0L, address = address) }
                when {
                    isLoading && moves.isEmpty() -> item(key = "loading") { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { IosActivityIndicator() } }
                    moves.isEmpty() && incomplete -> item(key = "failed") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(vs(R.string.vault56_could_not_load, "Could not load transactions."), color = colors.textSecondary, fontSize = 15.sp)
                            TextButton(onClick = { scope.launch { load() } }) { Text(stringResource(R.string.try_again), color = KaspaTeal, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                    moves.isEmpty() -> item(key = "none") { Text(vs(R.string.vault56_no_transactions, "No transactions yet."), color = colors.textSecondary, fontSize = 15.sp) }
                    else -> {
                        if (incomplete) item(key = "some") { Text(vs(R.string.vault56_some_not_loaded, "Some transactions could not be loaded. Pull to refresh to try again."), color = colors.warning, fontSize = 12.sp) }
                        items(moves, key = { it.id }) { move ->
                            MoveRow(move, titles) {
                                val url = explorer.txUrl(move.tx.transactionId)
                                if (!ExplorerDeepLink.openIfLink(url)) uriHandler.openUri(url)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MoveRow(move: WaitingPeriodManager.VaultMove, titles: Map<String, String>, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val kind = move.kind
    val isIn = kind == WaitingPeriodManager.VaultMove.Kind.RECEIVED
    val stays = kind == WaitingPeriodManager.VaultMove.Kind.STARTED || kind == WaitingPeriodManager.VaultMove.Kind.MOVED || kind == WaitingPeriodManager.VaultMove.Kind.BACK
    val tint = when {
        isIn -> colors.success
        kind == WaitingPeriodManager.VaultMove.Kind.STARTED -> colors.warning
        stays -> colors.textSecondary
        else -> colors.danger
    }
    val icon = when {
        isIn -> Icons.Filled.ArrowDownward
        kind == WaitingPeriodManager.VaultMove.Kind.STARTED -> com.kachat.app.ui.theme.IosSymbols.Hourglass
        stays -> Icons.Filled.SwapVert
        else -> Icons.Filled.ArrowUpward
    }
    val title = when (kind) {
        WaitingPeriodManager.VaultMove.Kind.RECEIVED -> vs(R.string.vault56_received, "Received")
        WaitingPeriodManager.VaultMove.Kind.STARTED -> vs(R.string.vault56_withdrawal_started, "Withdrawal Started")
        WaitingPeriodManager.VaultMove.Kind.SENT, WaitingPeriodManager.VaultMove.Kind.ESCAPED -> vs(R.string.vault56_sent, "Sent")
        WaitingPeriodManager.VaultMove.Kind.CANCELLED -> vs(R.string.vault56_withdrawal_cancelled, "Withdrawal Cancelled")
        WaitingPeriodManager.VaultMove.Kind.SWEPT -> vs(R.string.vault56_swept, "Swept")
        WaitingPeriodManager.VaultMove.Kind.MOVED -> vs(R.string.vault56_moved, "Moved")
        WaitingPeriodManager.VaultMove.Kind.BACK -> vs(R.string.vault56_put_back, "Put Back in Vault")
    }
    val place = when (kind) {
        WaitingPeriodManager.VaultMove.Kind.RECEIVED -> null
        WaitingPeriodManager.VaultMove.Kind.STARTED, WaitingPeriodManager.VaultMove.Kind.SENT -> move.to?.let { to ->
            vs(R.string.vault56_to_name, "To %@", titles[to] ?: "${to.take(12)}...${to.takeLast(6)}")
        }
        WaitingPeriodManager.VaultMove.Kind.CANCELLED, WaitingPeriodManager.VaultMove.Kind.SWEPT -> vs(R.string.vault56_to_name, "To %@", vs(R.string.vault56_safe_address, "Safe Address"))
        WaitingPeriodManager.VaultMove.Kind.ESCAPED -> vs(R.string.vault56_to_name, "To %@", vs(R.string.vault56_trusted_address, "Trusted Address"))
        // its key was shown: the rest went along to the next address, still in the vault
        WaitingPeriodManager.VaultMove.Kind.MOVED -> vs(R.string.vault56_to_next, "To the vault's next address")
        // straight to the address the vault is on now, which may be several on (iOS 03fbc59c, owner 2026-12-21)
        WaitingPeriodManager.VaultMove.Kind.BACK -> stringResource(R.string.s561_to_vault_current)
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(14.dp).clickable(onClick = onClick).padding(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            place?.let { Text(it, color = colors.warning, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            MiddleEllipsisText(move.tx.transactionId, color = colors.textSecondary, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            move.tx.blockTime?.takeIf { it > 0 }?.let { Text(rowDay(it), color = colors.textSecondary, fontSize = 11.sp) }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("${if (stays) "" else if (isIn) "+" else "-"}${WaitingPeriodText.amount(move.sompi)}", color = tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            move.tx.feeSompi?.let { Text(WaitingPeriodText.amount(it), color = colors.textSecondary, fontSize = 11.sp) }
            Icon(androidx.compose.material.icons.Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(12.dp))
        }
    }
}

/** What's behind Vault Actions' Timed Vault Details (iOS `VaultDetailsView`): the Safe Address, the Trusted Address with I Lost My
 *  Recovery Phrase, the backup, and every withdrawal that ended. */
@Composable
private fun VaultDetailsScreen(
    manager: WaitingPeriodManager, explorer: com.kachat.app.models.KaspaExplorer, walletViewModel: WalletViewModel, onBack: () -> Unit, onBackup: () -> Unit,
) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holds by manager.holdsFlow.collectAsState()
    val titles by manager.titlesFlow.collectAsState()
    val vaults by manager.vaultsFlow.collectAsState()
    val needsBackup by manager.needsBackupFlow.collectAsState()
    val isBackupGone by manager.isBackupGoneFlow.collectAsState()
    val setupChanges by manager.changesFlow.collectAsState()
    val hasSetup = remember(setupChanges, vaults) { manager.hasSetup }
    val trusted = remember(setupChanges, vaults) { manager.trustedAddress }
    val past = remember(holds) { WaitingPeriodManager.past(holds) }
    var sheet by remember { mutableStateOf<VaultSheet?>(null) }
    /** The sheet a closing one asked for next (Backup's Set Up, Escape's Reset): opened once it has gone. */
    var queuedSheet by remember { mutableStateOf<VaultSheet?>(null) }
    fun openQueuedSheet() {
        val queued = queuedSheet ?: return
        queuedSheet = null
        scope.launch {
            // iOS opens it half a second after the first started to go; this one has already gone
            delay(200L)
            sheet = queued
        }
    }
    var onSafe by remember { mutableStateOf<List<Pair<String, Long>>?>(null) }
    LaunchedEffect(Unit) { quietly { manager.checkBackup() } }
    // again on the beat while it's up, and after anything done here
    LookWhileShown(sheet == null, beatOffsetMs = 5_000L) { manager.safeHoldings()?.let { onSafe = it } }
    fun copy(address: String) {
        clipboard.setText(AnnotatedString(address))
        com.kachat.app.ui.screens.IosToasts.show(context.getString(R.string.vault56_copied))
    }
    BackHandler(onBack = onBack)
    CovenantPage(title = vs(R.string.vault56_details, "Timed Vault Details"), onBack = onBack) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (hasSetup) {
                // what cancels and sweeps put on Safe Addresses (owner, 2026-12-16: a new one every time)
                Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(com.kachat.app.ui.theme.IosSymbols.LockShieldFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                        Text(vs(R.string.vault56_safe_address, "Safe Address"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(onSafe?.let { list -> WaitingPeriodText.amount(list.fold(0L) { s, p -> com.kachat.app.services.covenants.ContractSpend.plus(s, p.second) }) } ?: "--", color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                    onSafe.orEmpty().forEach { (address, _) ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            MiddleEllipsisText(address, color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                            Icon(Icons.Filled.ContentCopy, contentDescription = vs(R.string.vault56_copy_address, "Copy Address"), tint = KaspaTeal, modifier = Modifier.size(18.dp).clickable { copy(address) })
                        }
                    }
                    Text(
                        vs(R.string.vault56_safe_explain, "Every cancel or sweep goes to a new Safe Address from your Recovery Phrase. Only that phrase can move Kaspa from there, or your account's words to your Trusted Address."),
                        color = colors.textSecondary, fontSize = 13.sp,
                    )
                    val canMove = onSafe?.isNotEmpty() ?: true
                    Text(
                        vs(R.string.vault56_move_from_safe, "Move from Safe Address"), color = if (canMove) KaspaTeal else colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 4.dp).clickable(enabled = canMove) { sheet = VaultSheet.MoveFromSafe },
                    )
                }
            }
            trusted?.let { address ->
                Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                        Text(vs(R.string.vault56_trusted_address, "Trusted Address"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ContentCopy, contentDescription = vs(R.string.vault56_copy_address, "Copy Address"), tint = KaspaTeal, modifier = Modifier.size(18.dp).clickable { copy(address) })
                    }
                    Text(address, color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        vs(R.string.vault56_trusted_explain_short, "If your Recovery Phrase is lost, your account's words can send everything in your vaults here at once, and nowhere else."),
                        color = colors.textSecondary, fontSize = 13.sp,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 4.dp).clickable(role = Role.Button) { sheet = VaultSheet.EscapeAll },
                    ) {
                        Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(16.dp))
                        Text(vs(R.string.vault56_lost_phrase, "I Lost My Recovery Phrase"), color = colors.warning, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            // only when a backup coin is missing (owner, 2026-12-15: nothing to say when it's there)
            if (isBackupGone) VaultBackupCard(isGone = true) { sheet = VaultSheet.Reset }
            if (needsBackup) VaultBackupCard { sheet = VaultSheet.Repair }
            if (hasSetup || vaults.isNotEmpty()) VaultBackupLink(vs(R.string.vault56_backup_link, "Your Kaspa kept on chain so your words restore your vaults, and its addresses."), onBackup)
            Text(vs(R.string.vault56_history, "History"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp).padding(top = 4.dp))
            if (past.isEmpty()) {
                Text(vs(R.string.vault56_no_history, "No history yet."), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 4.dp))
            } else {
                past.forEach { hold ->
                    PastRow(hold, WaitingPeriodManager.title(hold, titles)) {
                        // what ended it, in the explorer set in Settings; the hold's own while the end isn't known yet (owner, 2026-12-15)
                        val url = explorer.txUrl(hold.endTxId ?: hold.txId)
                        if (!ExplorerDeepLink.openIfLink(url)) uriHandler.openUri(url)
                    }
                }
            }
        }
    }
    sheet?.let { shown ->
        IosFullSheet(onDismissed = {
            sheet = null
            scope.launch { quietly { manager.run() } }
            openQueuedSheet()
        }, swipeToDismiss = false) { close ->
            VaultSheetContent(shown, manager, explorer, walletViewModel, close, next = { queuedSheet = it })
        }
    }
}

/** A withdrawal that's over: sent, cancelled to the Safe Address, sent to the Trusted Address, or put back. */
@Composable
private fun PastRow(hold: WaitingPeriodHold, title: String, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val outcome = hold.outcome
    Row(
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(18.dp).clickable(onClickLabel = stringResource(R.string.view_in_explorer), onClick = onClick).padding(14.dp),
    ) {
        Box(Modifier.size(40.dp).background(colors.textSecondary.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(
                when (outcome) {
                    WaitingPeriodHold.End.SENT -> Icons.Filled.Check
                    WaitingPeriodHold.End.ESCAPED -> Icons.Filled.ArrowOutward
                    WaitingPeriodHold.End.BACK -> com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward
                    else -> com.kachat.app.ui.theme.IosSymbols.LockShieldFill // iOS "lock.shield.fill"
                },
                contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(WaitingPeriodText.amount(hold.sompi), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
            Text(
                when (outcome) {
                    WaitingPeriodHold.End.SENT -> vs(R.string.vault56_sent_to, "Sent to %@", title)
                    WaitingPeriodHold.End.ESCAPED -> vs(R.string.vault56_sent_to_trusted, "Sent to your Trusted Address.")
                    WaitingPeriodHold.End.BACK -> vs(R.string.vault56_put_back_done, "Put back in your vault.")
                    else -> vs(R.string.vault56_cancelled_safe, "Cancelled. Now in your Safe Address.")
                },
                color = colors.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(rowDay(hold.endedAt ?: hold.pendingAt ?: hold.startedAt), color = colors.textSecondary, fontSize = 12.sp)
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.6f), modifier = Modifier.size(14.dp).mirrorInRtl())
    }
}

/** Under "On Hold" (iOS `WaitingPeriodOutcome`): when it leaves, and that it can still be stopped. */
@Composable
internal fun WaitingPeriodOutcome(hold: WaitingPeriodHold) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.covuibb_leaves, remember(hold) { WaitingPeriodText.day(hold.leavesAt) }), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(
            vs(R.string.vault56_changed_mind, "Changed your mind? Cancel it in Wallet > Covenants before then. K sends it on when it's open after that, and reminds you."),
            color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center,
        )
    }
}

/** A line on the Review about the rule this send comes from, or goes under, or the gift it makes (iOS `ruleNote`). */
@Composable
internal fun SendReviewNote(icon: ImageVector, text: String) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
        Text(text, color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
    }
}

/** What a vault holds, read again as its send opens; null until it's known (iOS `.task(id: source)`). */
@Composable
internal fun rememberRuleBalance(vault: VaultID, manager: WaitingPeriodManager): Long? {
    val balance by produceState<Long?>(null, vault, manager) {
        quietly { manager.refresh() }
        value = manager.balancesFlow.value[vault]
    }
    return balance
}

/** The red dot the dock uses for "something waits here", drawn on a card's icon (Covenants, Timed Vaults: Kaspa on hold to send;
 *  iOS `RedDot`). */
@Composable
fun RedDot(modifier: Modifier = Modifier) {
    Box(modifier.size(12.dp).background(Color(0xFFFF3B30), CircleShape))
}

/** Pulled down: [onRefresh], as iOS's `.refreshable` (Wallet's own pull-to-refresh). */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun VaultRefreshBox(onRefresh: suspend () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    val state = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    LaunchedEffect(state.isRefreshing) {
        if (state.isRefreshing) {
            onRefresh()
            state.endRefresh()
        }
    }
    Box(modifier.nestedScroll(state.nestedScrollConnection)) {
        content()
        androidx.compose.material3.pulltorefresh.PullToRefreshContainer(state = state, modifier = Modifier.align(Alignment.TopCenter))
    }
}
