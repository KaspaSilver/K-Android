package com.kachat.app.ui.screens.covenants

import androidx.lifecycle.repeatOnLifecycle
import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.services.WalletService
import com.kachat.app.services.covenants.VaultID
import com.kachat.app.services.covenants.VaultRecovery
import com.kachat.app.services.covenants.WaitingPeriod
import com.kachat.app.services.covenants.WaitingPeriodManager
import com.kachat.app.ui.screens.AddressReceiveView
import com.kachat.app.ui.screens.MiddleEllipsisText
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SendStepScreen
import com.kachat.app.ui.screens.SendStepTransition
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import com.kachat.app.ui.screens.StepChoiceSheet
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.AppText
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Making a Timed Vault and its Recovery Phrase, putting Kaspa in and taking it out (iOS 0c5a227d MoneyRulesViews.swift).

/** Ways out of a vault screen that another screen owns (iOS `ManageAddressesRoute`, `VaultsRoute`): set here, taken by the app's
 *  navigation. */
object VaultRoutes {
    /** Go to Manage Addresses, where Kaspa is moved between the account's addresses (a payer with too little). */
    val manageAddresses = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Open Timed Vaults (the on-hold banner, a bell row). */
    val vaults = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Open Inheritance Vaults (a reminder, one ready to claim: iOS 0c5a227d `InheritanceRoute`). */
    val inheritance = kotlinx.coroutines.flow.MutableStateFlow(false)
}

/** The wheel's rows: "3 days", "12 hr", "45 min", in the app's language. */
private fun wheelRow(value: Int, unit: MeasureUnit): String =
    runCatching { MeasureFormat.getInstance(AppText.locale, MeasureFormat.FormatWidth.SHORT).format(Measure(value, unit)) }.getOrDefault("$value")

private fun waitDetail(wait: Int): Int = when {
    wait < 3_600 -> R.string.covuibb_wait_10_minutes
    wait < 43_200 -> R.string.covuibb_wait_1_hour
    wait < 86_400 -> R.string.covuibb_wait_12_hours
    wait < 259_200 -> R.string.covuibb_wait_1_day
    wait < 604_800 -> R.string.covuibb_wait_3_days
    else -> R.string.covuibb_wait_1_week
}

/** One wheel of the wait (iOS's `.wheel` Picker): the row in the middle is the one picked. */
@Composable
private fun RowScope.Wheel(range: IntRange, selected: Int, unit: MeasureUnit, onSelect: (Int) -> Unit) =
    Wheel(range, selected, label = { wheelRow(it, unit) }, onSelect = onSelect)

/** A wheel as iOS's `.wheel` Picker draws it, its rows by [label]: Timed Vaults' wait and Inheritance Vaults' limit (iOS
 *  `InheritanceCreateView.wheel`). [enabled] false: it doesn't turn. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun RowScope.Wheel(range: IntRange, selected: Int, label: (Int) -> String, enabled: Boolean = true, onSelect: (Int) -> Unit) {
    val rowHeight = 36.dp
    val state = rememberLazyListState(initialFirstVisibleItemIndex = selected - range.first)
    val fling = rememberSnapFlingBehavior(state)
    val centered by remember { derivedStateOf { state.firstVisibleItemIndex + if (state.firstVisibleItemScrollOffset > 0 && state.layoutInfo.visibleItemsInfo.firstOrNull()?.let { state.firstVisibleItemScrollOffset > it.size / 2 } == true) 1 else 0 } }
    LaunchedEffect(centered) { onSelect((range.first + centered).coerceIn(range)) }
    Box(Modifier.weight(1f).height(200.dp), contentAlignment = Alignment.Center) {
        // the picked row's capsule, as iOS's wheel draws it
        Box(Modifier.fillMaxWidth().height(rowHeight).padding(horizontal = 4.dp).background(LocalAppColors.current.textSecondary.copy(alpha = 0.12f), RoundedCornerShape(50)))
        val density = androidx.compose.ui.platform.LocalDensity.current
        val rowPx = with(density) { rowHeight.toPx() }
        LazyColumn(
            state = state, flingBehavior = fling, contentPadding = PaddingValues(vertical = (200.dp - rowHeight) / 2), userScrollEnabled = enabled,
            modifier = Modifier.fillMaxSize(),
        ) {
            items(range.count()) { index ->
                val value = range.first + index
                Box(
                    Modifier.fillMaxWidth().height(rowHeight).graphicsLayer {
                        // the rows turn away and fade the farther they are from the middle, as on a drum (iOS's wheel): read while
                        // drawing, so scrolling redraws them without recomposing
                        val info = state.layoutInfo
                        val item = info.visibleItemsInfo.firstOrNull { it.index == index } ?: return@graphicsLayer
                        val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                        val rows = (item.offset + item.size / 2f - middle) / rowPx
                        val away = kotlin.math.abs(rows)
                        rotationX = (-rows * 20f).coerceIn(-75f, 75f)
                        cameraDistance = 12f * density.density
                        alpha = (1f - away * 0.22f).coerceIn(0.2f, 1f)
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        remember(value) { label(value) },
                        color = if (index == centered) LocalAppColors.current.textPrimary else LocalAppColors.current.textSecondary,
                        fontSize = 20.sp,
                    )
                }
            }
        }
    }
}

/**
 * How long every withdrawal should wait (a days, hours and minutes wheel, owner 2026-12-14), then who pays its backup coin, its
 * Review, and the vault's Receive (iOS `WaitingPeriodSetUpView`). Only Cancel closes it until the vault is made (owner,
 * 2026-12-15).
 */
@Composable
internal fun WaitingPeriodSetUp(manager: WaitingPeriodManager, explorer: KaspaExplorer, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val vaults by manager.vaultsFlow.collectAsState()
    var made by remember { mutableStateOf<VaultID?>(null) }
    // a day to start with
    var days by remember { mutableIntStateOf(1) }
    var hours by remember { mutableIntStateOf(0) }
    var minutes by remember { mutableIntStateOf(0) }
    var reviewing by remember { mutableStateOf<Int?>(null) }
    var choosingPayer by remember { mutableStateOf(false) }
    var payers by remember { mutableStateOf<List<WalletService.SpendingAddressEntry>>(emptyList()) }
    var loadedPayers by remember { mutableStateOf(false) }
    var payerIndex by remember { mutableStateOf<Int?>(null) }
    var isSending by remember { mutableStateOf(false) }
    val picked = days * 86_400 + hours * 3_600 + minutes * 60
    val problem: String? = when {
        picked < WaitingPeriod.MINIMUM_WAIT -> vs(R.string.vault56_wait_at_least, "A wait is at least 10 minutes.")
        picked > WaitingPeriod.MAXIMUM_WAIT -> vs(R.string.vault56_wait_at_most, "A wait is at most 30 days.")
        vaults.any { it.wait == picked } -> vs(R.string.vault56_already_have_wait, "You already have a vault with this wait.")
        else -> null
    }
    com.kachat.app.ui.HoldsRoutes(made != null || isSending)
    val step = when {
        made != null -> 3
        reviewing != null && payerIndex != null -> 2
        choosingPayer -> 1
        else -> 0
    }
    SendStepTransition(step = step, order = { it }, modifier = Modifier.fillMaxSize().background(colors.background)) { at ->
        when (at) {
            3 -> made?.let { WaitingPeriodReceive(it, manager, walletViewModel, onClose) }
            2 -> {
                val wait = reviewing ?: return@SendStepTransition
                val index = payerIndex ?: return@SendStepTransition
                VaultActionScreen(
                    manager, explorer, make = { manager.planCreate(wait, index) }, onBack = { reviewing = null }, onCancel = onClose,
                    onBusy = { isSending = it }, onChangeFrom = { reviewing = null },
                ) { plan, allSent ->
                    val vault = plan.made
                    if (!allSent || vault == null) onClose() else made = vault
                }
            }
            1 -> {
                BackHandler { choosingPayer = false }
                Column(Modifier.fillMaxSize()) {
                    SendStepHeader(vs(R.string.vault56_backup_title, "Backup"), onBack = { choosingPayer = false }, onCancel = onClose)
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SendStepQuestion(vs(R.string.vault56_which_pays_backup, "Which address pays for this vault's backup?"))
                        Text(
                            vs(R.string.vault56_marker_note, "This small coin stays on chain so your account's words can always find this vault. It comes back when you delete the vault."),
                            color = colors.textSecondary, fontSize = 15.sp,
                        )
                        VaultPayerList(
                            payers.filter { it.balanceSompi >= WaitingPeriodManager.MARKER_PAYER_SOMPI }, loadedPayers,
                            needs = vs(com.kachat.app.services.WalletOnly.word(R.string.vault56_need_one), "You need around 1 %@ in an address that is not your Chatting Address.", KaspaUnit.symbol),
                            payerIndex = payerIndex, onPick = { payerIndex = it }, onLeave = onClose,
                        )
                    }
                    SendContinueButton(
                        title = stringResource(R.string.review),
                        isEnabled = payers.any { it.index == payerIndex && it.balanceSompi >= WaitingPeriodManager.MARKER_PAYER_SOMPI },
                    ) { reviewing = picked }
                }
                // the balances, again on the shared beat while it's up, so Kaspa sent to one shows (iOS 75f61141, audit 2026-12-20)
                LaunchedEffect(Unit) {
                    while (true) {
                        payers = manager.backupPayers()
                        loadedPayers = true
                        com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 4_000L)
                    }
                }
                DiscoverPayersOnce(walletViewModel)
            }
            else -> {
                BackHandler(onBack = onClose)
                SendStepScreen(
                    title = vs(R.string.vault56_timed_vault, "Timed Vault"), onCancel = onClose, canContinue = problem == null,
                    onContinue = {
                        haptic(IosHaptic.IMPACT_LIGHT)
                        choosingPayer = true
                    },
                ) {
                    Column(Modifier.padding(horizontal = 20.dp).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        SendStepQuestion(vs(R.string.vault56_how_long, "How long should every withdrawal wait?"))
                        Row(Modifier.fillMaxWidth().sendKaspaGlass(18.dp)) {
                            Wheel(0..30, days, MeasureUnit.DAY) { days = it }
                            Wheel(0..23, hours, MeasureUnit.HOUR) { hours = it }
                            Wheel(0..59, minutes, MeasureUnit.MINUTE) { minutes = it }
                        }
                        Column(Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(if (picked > 0) remember(picked) { WaitingPeriodText.heading(picked) } else "–", color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            if (problem != null) Text(problem, color = colors.danger, fontSize = 15.sp)
                            else Text(stringResource(waitDetail(picked)), color = colors.textSecondary, fontSize = 15.sp)
                        }
                    }
                }
            }
        }
    }
}

/** Addresses another phone with the same words made since this one last looked are on the payer lists only once a Discover finds
 *  them (vault test 2026-12-20): one runs, both chains, as a payer list opens; [onFinished] reads the list again (the lists that
 *  read it every 10 s need nothing). */
@Composable
internal fun DiscoverPayersOnce(walletViewModel: WalletViewModel?, onFinished: suspend () -> Unit = {}) {
    if (walletViewModel == null) return
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { walletViewModel.discoverSpendingAddresses { scope.launch { quietly { onFinished() } } } }
}

/** The addresses that can pay a vault's backup, the one picked checked; with none, what's needed and the way to Manage Addresses,
 *  where Kaspa is moved between them (owner, 2026-12-15). [needs]: said when none holds enough; null, the screen says it. */
@Composable
internal fun VaultPayerList(
    payers: List<WalletService.SpendingAddressEntry>, isLoaded: Boolean, needs: String?, payerIndex: Int?, onPick: (Int) -> Unit, onLeave: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    if (!isLoaded) {
        IosActivityIndicator(Modifier.fillMaxWidth())
        return
    }
    if (payers.isEmpty()) {
        needs?.let { Text(it, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium) }
        // a chat-only account has no Manage Addresses to go to (iOS 5.7)
        if (!com.kachat.app.services.ChatOnly.isOn) Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth().height(50.dp).background(KaspaTeal, CircleShape).clickable(role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onLeave()
                VaultRoutes.manageAddresses.value = true
            },
        ) {
            Text(vs(R.string.vault56_go_manage, "Go to Manage Addresses"), color = androidx.compose.ui.graphics.Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    payers.forEach { payer ->
        val isPicked = payerIndex == payer.index
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .sendKaspaGlass(14.dp)
                .border(1.5.dp, if (isPicked) KaspaTeal else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(14.dp))
                .clickable(role = Role.RadioButton) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onPick(payer.index)
                }
                .padding(12.dp),
        ) {
            Icon(
                if (isPicked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, contentDescription = null,
                tint = if (isPicked) KaspaTeal else colors.textSecondary, modifier = Modifier.size(22.dp),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                // the balance under the name: beside it, a long one cut the name (2026-12-17)
                Text(payer.label ?: payerTitle(payer), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text("${KaspaUnit.plain(payer.balanceSompi)} ${KaspaUnit.symbol}", color = colors.textPrimary, fontSize = 15.sp, maxLines = 1, style = TextStyle(fontFeatureSettings = "tnum"))
                MiddleEllipsisText(payer.address, color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

private fun payerTitle(payer: WalletService.SpendingAddressEntry): String = payer.displayTitle

/**
 * A vault's Receive (owner, 2026-12-15: Add Kaspa, a send from inside the vault, before): the address Kaspa goes to now, its QR
 * code and what the vault holds, and Add Kaspa under it (iOS `WaitingPeriodReceiveView`). It moves on after every withdrawal, so
 * it's worked out each time.
 */
@Composable
internal fun WaitingPeriodReceive(vault: VaultID, manager: WaitingPeriodManager, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val balances by manager.balancesFlow.collectAsState()
    val currents by manager.currentFlow.collectAsState()
    var deposit by remember(vault) { mutableStateOf<WaitingPeriodManager.Deposit?>(null) }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var isAdding by remember { mutableStateOf(false) }
    val addScope = rememberCoroutineScope()
    val running = com.kachat.app.ui.screens.rememberScreenRunning(androidx.lifecycle.Lifecycle.State.RESUMED)
    // the vault's place and balance when [deposit] was worked out: another phone's withdrawal moves it on while this is up, so
    // it's worked out again when either changes, and again right before Add Kaspa (iOS, vault test 2026-12-20)
    val stateKey by rememberUpdatedState("${currents["${vault.raw}"]}|${balances[vault]}")
    var shownFor by remember(vault) { mutableStateOf<String?>(null) }
    suspend fun workOut() {
        val key = stateKey
        deposit = try { manager.depositAddress(vault) } catch (e: CancellationException) { throw e } catch (e: Exception) { WaitingPeriodManager.Deposit.Unreachable }
        shownFor = key
    }
    LaunchedEffect(vault) {
        // for as long as this is up: its backup may take a moment to land, the network may be back in one (iOS 4755b0a7, audit
        // 2026-12-31-2 L)
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            while (true) {
                when (deposit) {
                    null, WaitingPeriodManager.Deposit.BackingUp, WaitingPeriodManager.Deposit.Unreachable,
                    WaitingPeriodManager.Deposit.NotBackedUp -> workOut()
                    else -> Unit
                }
                delay(3_000L)
            }
        }
    }
    val title = remember(vault) { WaitingPeriodText.title(vault.wait) }
    when (val where = deposit) {
        is WaitingPeriodManager.Deposit.Address -> {
            if (isAdding) {
                val own by walletViewModel.address.collectAsState()
                val balance by walletViewModel.balanceSompi.collectAsState()
                val from = own
                if (from != null) {
                    // any address of the account but the Chatting Address (`paysOwnVault`)
                    SpendingAddressSendFlow(
                        fromAddress = from, balanceSompi = balance, title = vs(R.string.vault56_add_kaspa, "Add Kaspa"), viewModel = walletViewModel,
                        onDone = {
                            isAdding = false
                            addScope.launch {
                                quietly { manager.refresh() }
                                workOut()
                            }
                        },
                        prefillAddress = where.address, prefillName = title, recipientIsFixed = true,
                    )
                }
                return
            }
            // what arrives shows while it's up
            LaunchedEffect(running) {
                while (running) {
                    delay(8_000L)
                    quietly { manager.refresh() }
                    if (!isAdding && stateKey != shownFor) workOut()
                }
            }
            BackHandler(onBack = onClose)
            Column(Modifier.fillMaxSize().background(com.kachat.app.ui.screens.qrScreenBackground())) {
                SendStepHeader(vs(R.string.vault56_receive_kaspa, "Receive Kaspa"), onCancel = onClose)
                AddressReceiveView(
                    title = vs(R.string.vault56_receive_kaspa, "Receive Kaspa"), address = where.address, addressLabel = title,
                    balanceLine = balances[vault]?.let { WaitingPeriodText.amount(it) },
                    notes = listOf(
                        com.kachat.app.ui.screens.ReceiveNotes.kaspaOnly(),
                        com.kachat.app.ui.screens.ReceiveNote(com.kachat.app.ui.screens.ReceiveNote.Kind.INFO, vs(R.string.vault56_receive_waits, "What arrives here can only leave after this vault's wait. That goes for you too.")),
                        com.kachat.app.ui.screens.ReceiveNote(com.kachat.app.ui.screens.ReceiveNote.Kind.WARNING, vs(R.string.vault56_receive_changes, "This address changes after every withdrawal. Don't use it once you've deleted this vault.")),
                    ),
                    modifier = Modifier.weight(1f),
                    icon = { com.kachat.app.ui.screens.KaspaLogoIcon() },
                )
                SendContinueButton(title = vs(R.string.vault56_add_kaspa, "Add Kaspa"), isEnabled = true) {
                    // where it goes at this moment, never where it went when this opened
                    addScope.launch {
                        workOut()
                        if (deposit is WaitingPeriodManager.Deposit.Address) isAdding = true
                    }
                }
            }
        }
        null -> {
            BackHandler(onBack = onClose)
            Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) { IosActivityIndicator() }
        }
        else -> StepChoiceSheet(
            title = vs(R.string.vault56_timed_vault, "Timed Vault"),
            question = when (where) {
                WaitingPeriodManager.Deposit.Unreachable -> vs(R.string.vault56_couldnt_reach, "Couldn't reach the network. Try again in a moment.")
                WaitingPeriodManager.Deposit.UsedUp -> vs(R.string.vault56_used_up_short, "This vault is used up. Make a new Timed Vault for more Kaspa.")
                WaitingPeriodManager.Deposit.BackingUp -> vs(R.string.vault56_backing_up, "This vault's backup is still on its way to the network. Receive opens by itself once it's there.")
                WaitingPeriodManager.Deposit.NotBackedUp -> vs(R.string.vault56_not_restorable_body, "Part of your vaults' backup isn't on chain, so your account's words alone wouldn't bring them all back.")
                else -> vs(R.string.vault56_sign_in_again, "Sign in again to do this.")
            },
            onCancel = onClose,
        ) {}
    }
}

/** A send from inside the vault. [toSelf] (Take Out): to a fresh quantum-protected address of this account, never its Chatting
 *  Address (owner, 2026-12-15). */
@Composable
internal fun WaitingPeriodSend(vault: VaultID, toSelf: Boolean, manager: WaitingPeriodManager, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val address by walletViewModel.address.collectAsState()
    val balances by manager.balancesFlow.collectAsState()
    var own by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(toSelf) {
        if (!toSelf || own != null) return@LaunchedEffect
        own = manager.freshTakeOutAddress()
        failed = own == null
    }
    val from = address
    when {
        from != null && (!toSelf || own != null) -> SpendingAddressSendFlow(
            fromAddress = from, balanceSompi = balances[vault] ?: 0L, title = stringResource(R.string.chats_send_kaspa), viewModel = walletViewModel,
            onDone = onClose, prefillAddress = own, prefillName = if (toSelf) vs(R.string.vault56_fresh_quantum, "Fresh Quantum-Resistant Address") else null,
            rule = vault,
        )
        failed -> StepChoiceSheet(title = vs(R.string.vault56_take_out, "Take Out"), question = vs(R.string.vault56_couldnt_reach, "Couldn't reach the network. Try again in a moment."), onCancel = onClose) {}
        else -> {
            BackHandler(onBack = onClose)
            Box(Modifier.fillMaxSize().background(LocalAppColors.current.background), contentAlignment = Alignment.Center) { IosActivityIndicator() }
        }
    }
}

// Vault: the Recovery Phrase (owner, 2026-12-14)

/**
 * The words while they're up, as the iPhone keeps them (iOS `SecureView`, `userDidTakeScreenshotNotification`): a screenshot is
 * let through and then said to be deleted, and they blur while the screen is recorded. Where Android can't tell a recording
 * (below API 35) the window can't be captured instead ([com.kachat.app.ui.components.ScreenCapture]).
 */
@Composable
private fun SecureWords(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    com.kachat.app.ui.components.SecureWhereUndetectable()
    com.kachat.app.ui.components.HiddenWhileRecorded(modifier, content)
}

/**
 * Setting up Timed Vaults (iOS `VaultRecoverySetupView`): who pays for the backup, the Trusted Address (before the phrase, owner
 * 2026-12-17), the Recovery Phrase's 12 words once, three of them typed back, then the Review. The public keys and the Trusted
 * Address are kept on this phone; the words themselves are never kept. Only Cancel closes it (owner, 2026-12-15).
 */
@Composable
internal fun VaultRecoverySetup(manager: WaitingPeriodManager, explorer: KaspaExplorer, onCancel: () -> Unit, walletViewModel: WalletViewModel? = null, onDone: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var made by remember { mutableStateOf<Pair<List<String>, VaultRecovery.Keys>?>(null) }
    var checking by remember { mutableStateOf(false) }
    var asked by remember { mutableStateOf<List<Int>>(emptyList()) }
    var typed by remember { mutableStateOf(listOf("", "", "")) }
    var activeSlot by remember { mutableIntStateOf(0) }
    var wrong by remember { mutableStateOf(false) }
    var showSeedQr by remember { mutableStateOf(false) }
    var copiedWords by remember { mutableStateOf(false) }
    var choosingTrusted by remember { mutableStateOf(false) }
    var trustedText by remember { mutableStateOf("") }
    var scanningTrusted by remember { mutableStateOf(false) }
    var choosingPayer by remember { mutableStateOf(true) }
    var payers by remember { mutableStateOf<List<WalletService.SpendingAddressEntry>>(emptyList()) }
    var loadedPayers by remember { mutableStateOf(false) }
    var payerIndex by remember { mutableStateOf<Int?>(null) }
    var reviewing by remember { mutableStateOf<VaultRecovery.Keys?>(null) }
    var changingPayer by remember { mutableStateOf(false) }
    var payerBefore by remember { mutableStateOf<Int?>(null) }
    var isSending by remember { mutableStateOf(false) }
    var needs by remember { mutableLongStateOf(WaitingPeriodManager.BACKUP_MOST_SOMPI) }
    val wordList = remember { runCatching { org.bitcoinj.crypto.MnemonicCode.INSTANCE.wordList }.getOrDefault(emptyList()) }
    com.kachat.app.ui.HoldsRoutes(isSending)
    // one that stopped halfway isn't taken back while it's being gone on with
    DisposableEffect(Unit) {
        manager.isSettingUp = true
        onDispose { manager.isSettingUp = false }
    }
    LaunchedEffect(Unit) { if (made == null) made = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { VaultRecovery.make() } }
    val trusted = remember(trustedText) { if (trustedText.isBlank()) null else manager.trustedScript(trustedText) }
    val canPay = payers.firstOrNull { it.index == payerIndex }?.let { it.balanceSompi >= needs } ?: false
    val keys = made?.second?.let { base -> trusted?.script?.let { base.withTrusted(it) } }

    suspend fun loadPayers() {
        needs = manager.backupNeeds()
        payers = manager.backupPayers()
        loadedPayers = true
        // the fullest that can pay, to start with
        if (payerIndex == null || payers.none { it.index == payerIndex }) payerIndex = (payers.firstOrNull { it.balanceSompi >= needs } ?: payers.firstOrNull())?.index
    }

    @Composable
    fun backupStep() {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SendStepQuestion(vs(R.string.vault56_back_up_your_vault, "Back Up Your Vault"))
            // one clear line (owner, 2026-12-15); the check itself is `BACKUP_MOST_SOMPI`
            Text(vs(com.kachat.app.services.WalletOnly.word(R.string.vault56_need_fifteen), "You need around 15 %@ in an address that is not your Chatting Address.", KaspaUnit.symbol), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
            VaultPayerList(payers.filter { it.balanceSompi >= needs }, loadedPayers, needs = null, payerIndex = payerIndex, onPick = { payerIndex = it }, onLeave = onCancel)
        }
        // the balances, again on the shared beat while it's up, so Kaspa sent here shows (iOS 75f61141, audit 2026-12-20)
        LaunchedEffect(Unit) {
            while (true) {
                loadPayers()
                com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 4_000L)
            }
        }
        DiscoverPayersOnce(walletViewModel)
    }

    val step = when {
        reviewing != null && changingPayer -> 5
        reviewing != null && payerIndex != null -> 4
        choosingPayer -> 0
        choosingTrusted -> 1
        checking -> 3
        else -> 2
    }
    SendStepTransition(step = step, order = { it }, modifier = Modifier.fillMaxSize().background(colors.background)) { at ->
        when (at) {
            5 -> {
                // another address to pay the backup, from its Review: Continue works the Review out again, Back leaves it as it was
                val back = {
                    payerIndex = payerBefore
                    changingPayer = false
                }
                BackHandler(onBack = back)
                Column(Modifier.fillMaxSize()) {
                    SendStepHeader(vs(R.string.vault56_backup_title, "Backup"), onBack = back, onCancel = onCancel)
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp)) { backupStep() }
                    SendContinueButton(title = stringResource(R.string.continue_label), isEnabled = canPay) { changingPayer = false }
                }
            }
            4 -> {
                val shown = reviewing ?: return@SendStepTransition
                val index = payerIndex ?: return@SendStepTransition
                // the vault is saved once its backup is all on chain: never one that can't be restored
                VaultActionScreen(
                    manager, explorer, make = { manager.planBackup(shown, index) }, onBack = { reviewing = null }, onCancel = onCancel,
                    onBusy = { isSending = it },
                    onChangeFrom = {
                        payerBefore = index
                        changingPayer = true
                    },
                ) { _, allSent ->
                    // a backup that didn't all go never moves setup on: it's finished or given back (iOS 75f61141, audit 2026-12-20)
                    if (allSent) onDone() else onCancel()
                }
            }
            else -> {
                val back: (() -> Unit)? = when (at) {
                    0 -> null
                    1 -> ({ choosingTrusted = false; choosingPayer = true })
                    3 -> ({ checking = false; wrong = false })
                    else -> ({ choosingTrusted = true })
                }
                BackHandler { back?.invoke() ?: onCancel() }
                Column(Modifier.fillMaxSize()) {
                    SendStepHeader(
                        when (at) {
                            0 -> vs(R.string.vault56_backup_title, "Backup")
                            1 -> vs(R.string.vault56_trusted_address, "Trusted Address")
                            else -> vs(R.string.vault56_recovery_phrase, "Recovery Phrase")
                        },
                        onBack = back, onCancel = onCancel,
                    )
                    Column(
                        Modifier.weight(1f).fillMaxWidth().then(if (at == 3) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when (at) {
                            0 -> backupStep()
                            1 -> {
                                SendStepQuestion(vs(R.string.vault56_choose_trusted, "Choose a Trusted Address"))
                                Text(
                                    vs(
                                        R.string.vault56_trusted_explain,
                                        "If you ever lose your Recovery Phrase, your account's words can send everything in this vault here, and nowhere else. Use an address this account's words can't reach, like your KasSigner's or another wallet's. It can't be changed later.",
                                    ),
                                    color = colors.textSecondary, fontSize = 15.sp,
                                )
                                // the whole address, never scrolled inside the field (owner, 2026-12-15)
                                OutlinedTextField(
                                    value = trustedText, onValueChange = { trustedText = it }, placeholder = { Text("kaspa:…") }, modifier = Modifier.fillMaxWidth(),
                                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 15.sp, color = colors.textPrimary), maxLines = 8,
                                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SmallPill(vs(R.string.vault56_paste, "Paste"), Icons.Filled.ContentPaste) { clipboard.getText()?.text?.trim()?.let { trustedText = it } }
                                    SmallPill(vs(R.string.vault56_scan_qr, "Scan QR"), Icons.Filled.QrCodeScanner) { scanningTrusted = true }
                                }
                                trusted?.problem?.let { Text(it, color = colors.danger, fontSize = 13.sp) }
                            }
                            3 -> {
                                val shown = made
                                SendStepQuestion(vs(R.string.vault56_check_phrase, "Check Your Recovery Phrase"))
                                Text(vs(R.string.vault56_check_explain, "Tap each box and type that word from what you wrote down, to be sure your copy is right."), color = colors.textSecondary, fontSize = 15.sp)
                                if (shown != null) {
                                    com.kachat.app.ui.screens.SeedPhraseKeyboard(
                                        wordCount = asked.size, words = typed, activeSlot = activeSlot, wordList = wordList,
                                        slotNumbers = asked.map { it + 1 }, onWordsChange = { typed = it }, onActiveSlotChange = { activeSlot = it },
                                    )
                                }
                                if (wrong) Text(vs(R.string.vault56_not_the_words, "Those aren't the words. Look at what you wrote down."), color = colors.danger, fontSize = 13.sp)
                            }
                            else -> {
                                val shown = made
                                if (shown == null) {
                                    IosActivityIndicator(Modifier.fillMaxWidth().padding(top = 60.dp))
                                } else {
                                    SendStepQuestion(vs(R.string.vault56_write_down, "Write Down Your Recovery Phrase"))
                                    Text(
                                        vs(R.string.vault56_write_explain, "These 12 words cancel withdrawals and sweep your vault. K doesn't keep them. Write them down and keep them apart from your account's words."),
                                        color = colors.textSecondary, fontSize = 15.sp,
                                    )
                                    SecureWords { Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { shown.first.chunked(2).forEachIndexed { row, pair ->
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            pair.forEachIndexed { column, word ->
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier.weight(1f).sendKaspaGlass(12.dp).padding(vertical = 10.dp, horizontal = 12.dp),
                                                ) {
                                                    Text("${row * 2 + column + 1}", color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.End, modifier = Modifier.width(22.dp))
                                                    Text(word, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                                                }
                                            }
                                        }
                                    } } }
                                    // testnet only (owner, 2026-12-17), to try vaults without writing words down: never on mainnet
                                    if (com.kachat.app.util.KaspaNetwork.isTestnet) {
                                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                            PlainLinkButton(if (copiedWords) vs(R.string.vault56_copied, "Copied") else vs(R.string.vault56_copy, "Copy"), if (copiedWords) Icons.Filled.Check else Icons.Filled.ContentCopy) {
                                                clipboard.setText(AnnotatedString(shown.first.mapIndexed { i, w -> "${i + 1}. $w" }.joinToString("\n")))
                                                haptic(IosHaptic.SUCCESS)
                                                copiedWords = true
                                                scope.launch {
                                                    delay(2_000L)
                                                    copiedWords = false
                                                }
                                            }
                                        }
                                    }
                                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        PlainLinkButton(vs(R.string.vault56_show_seedqr, "Show SeedQR for KasSigner"), Icons.Filled.QrCode) { showSeedQr = true }
                                    }
                                }
                            }
                        }
                    }
                    SendContinueButton(
                        title = when (at) {
                            3 -> stringResource(R.string.continue_label)
                            2 -> vs(R.string.vault56_wrote_it_down, "I Wrote It Down")
                            else -> stringResource(R.string.continue_label)
                        },
                        isEnabled = made != null && when (at) {
                            0 -> canPay
                            1 -> trusted?.script != null && canPay
                            3 -> typed.all { it.isNotEmpty() }
                            else -> true
                        },
                    ) {
                        when (at) {
                            0 -> {
                                choosingPayer = false
                                choosingTrusted = true
                            }
                            1 -> choosingTrusted = false
                            3 -> {
                                val shown = made ?: return@SendContinueButton
                                val right = asked.zip(typed).all { (index, word) -> shown.first[index] == word.trim().lowercase() }
                                if (!right) {
                                    haptic(IosHaptic.ERROR)
                                    wrong = true
                                    return@SendContinueButton
                                }
                                wrong = false
                                // an address that won't do any more: picked again
                                val ready = keys
                                if (ready == null) {
                                    checking = false
                                    choosingTrusted = true
                                } else {
                                    reviewing = ready
                                }
                            }
                            else -> {
                                asked = (0 until VaultRecovery.WORD_COUNT).shuffled().take(3).sorted()
                                typed = listOf("", "", "")
                                activeSlot = 0
                                wrong = false
                                checking = true
                            }
                        }
                    }
                }
            }
        }
    }
    // iOS can't stop a screenshot, only say so afterwards, as the account's backup steps do (iOS audit 2026-12-16 S7): on the
    // words themselves, not with SeedQR up (which says it for itself) or on another step
    com.kachat.app.ui.components.ScreenshotWarning(enabled = step == 2 && made != null && !showSeedQr)
    if (scanningTrusted) {
        com.kachat.app.ui.screens.QrScannerSheet(
            onScanned = { scanned ->
                // the address alone: a QR may carry "?amount=" after it
                trustedText = scanned.trim().substringBefore("?")
                scanningTrusted = false
            },
            onDismiss = { scanningTrusted = false },
        )
    }
    made?.first?.let { words ->
        if (showSeedQr) {
            com.kachat.app.ui.screens.SeedQrSheet(
                words = words, hasPassphrase = false, onDismiss = { showSeedQr = false },
                warning = vs(R.string.vault56_seedqr_warning, "This code is your vault's Recovery Phrase. Anyone who scans it can sweep your vault and take it. Show it only to your KasSigner."),
            )
        }
    }
}

/** A plain button in K's green, icon and title with no capsule behind them (iOS a `Button { Label(...) }` with
 *  `.font(.subheadline.weight(.semibold))`): the Recovery Phrase's Copy and Show SeedQR for KasSigner. */
@Composable
private fun PlainLinkButton(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
        Text(title, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SmallPill(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.background(KaspaTeal.copy(alpha = 0.14f), CircleShape).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
        Text(title, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** The vault's Recovery Phrase typed in, for one cancel or sweep: checked against the vault, then handed on and never kept (iOS
 *  `RecoveryPhraseEntryView`). On K's own keyboard, only real words (owner, 2026-12-14), a SeedQR scanned from KasSigner, or
 *  pasted (the clipboard cleared either way). */
@Composable
internal fun RecoveryPhraseEntry(title: String, header: (@Composable () -> Unit)?, onCancel: () -> Unit, onWords: suspend (List<String>) -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var slots by remember { mutableStateOf(List(VaultRecovery.WORD_COUNT) { "" }) }
    var activeSlot by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    var showScanner by remember { mutableStateOf(false) }
    val wordList = remember { runCatching { org.bitcoinj.crypto.MnemonicCode.INSTANCE.wordList }.getOrDefault(emptyList()) }
    val wordSet = remember(wordList) { wordList.toHashSet() }
    val words = slots.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    val allValid = words.size == VaultRecovery.WORD_COUNT && words.all { it in wordSet }
    val twelve = context.getString(R.string.vault56_type_twelve)
    // a screenshot once any word is in: said to be deleted, as the iPhone does
    com.kachat.app.ui.components.ScreenshotWarning(enabled = words.isNotEmpty())
    BackHandler(enabled = !working, onBack = onCancel)
    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(title, onCancel = if (working) null else onCancel)
        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            header?.invoke()
            SendStepQuestion(vs(R.string.vault56_enter_phrase, "Enter Your Recovery Phrase"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(vs(R.string.vault56_type_twelve, "Type the 12 words of your vault's Recovery Phrase."), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                SmallPill(vs(R.string.vault56_paste, "Paste"), Icons.Filled.ContentPaste) {
                    val raw = clipboard.getText()?.text
                    if (raw == null) {
                        failure = context.getString(R.string.vault56_nothing_to_paste)
                        return@SmallPill
                    }
                    clipboard.setText(AnnotatedString(""))
                    val pasted = raw.lowercase().split(Regex("[\\s,]+")).map { it.trim('.', ')') }.filter { it.isNotEmpty() && !it.all(Char::isDigit) }
                    if (pasted.size != VaultRecovery.WORD_COUNT || !pasted.all { it in wordSet }) {
                        failure = twelve
                        return@SmallPill
                    }
                    failure = null
                    slots = pasted
                }
                SmallPill(vs(R.string.vault56_scan, "Scan"), Icons.Filled.QrCodeScanner) { showScanner = true }
                Text("${words.size}/${VaultRecovery.WORD_COUNT}", color = if (allValid) colors.success else colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            SecureWords {
                com.kachat.app.ui.screens.SeedPhraseKeyboard(
                    wordCount = VaultRecovery.WORD_COUNT, words = slots, activeSlot = activeSlot, wordList = wordList,
                    onWordsChange = { slots = it }, onActiveSlotChange = { activeSlot = it },
                )
            }
            failure?.let { Text(it, color = colors.danger, fontSize = 13.sp) }
        }
        SendContinueButton(title = stringResource(R.string.continue_label), isEnabled = allValid && !working) {
            working = true
            failure = null
            val picked = words
            scope.launch {
                try {
                    onWords(picked)
                    haptic(IosHaptic.SUCCESS)
                    slots = List(VaultRecovery.WORD_COUNT) { "" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    haptic(IosHaptic.ERROR)
                    failure = covenantError(e)
                }
                working = false
            }
        }
    }
    if (showScanner) {
        com.kachat.app.ui.screens.SeedQrScannerScreen(
            wordList = wordList,
            onWords = { scanned ->
                showScanner = false
                // a Recovery Phrase is 12 words: a 24-word code is an account's, not this
                if (scanned.size != VaultRecovery.WORD_COUNT) failure = twelve else {
                    failure = null
                    slots = scanned
                }
            },
            onDismiss = { showScanner = false },
        )
    }
}

/** Kaspa out of the Safe Address (owner, 2026-12-14): where it goes, then the Recovery Phrase, typed in and never kept (iOS
 *  `SafeAddressMoveView`). The Safe Address is quantum resistant, so most Kaspa wallets can't open it: K does, with the phrase. */
@Composable
internal fun SafeAddressMove(manager: WaitingPeriodManager, explorer: KaspaExplorer, onDone: () -> Unit) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var destination by remember { mutableStateOf("") }
    var reserving by remember { mutableStateOf(false) }
    VaultPhraseActionScreen(
        manager, explorer, title = vs(R.string.vault56_move_from_safe, "Move from Safe Address"), onClose = onDone,
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(vs(R.string.vault56_where_go, "Where should it go?"), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = destination, onValueChange = { destination = it }, placeholder = { Text("kaspa:…") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.textPrimary),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = { clipboard.getText()?.text?.trim()?.let { destination = it } }) {
                        Text(vs(R.string.vault56_paste, "Paste"), color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    // never the Chatting Address: it would tie it to the vault (owner, 2026-12-15)
                    TextButton(enabled = !reserving, onClick = {
                        reserving = true
                        scope.launch {
                            manager.freshTakeOutAddress()?.let { destination = it }
                            reserving = false
                        }
                    }) {
                        Text(vs(R.string.vault56_fresh_quantum, "Fresh Quantum-Resistant Address"), color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        },
        make = { words -> manager.planMoveFromSafe(destination.trim(), words) },
    ) { _, _ -> onDone() }
}
