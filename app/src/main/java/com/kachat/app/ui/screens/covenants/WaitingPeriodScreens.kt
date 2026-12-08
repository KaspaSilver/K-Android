package com.kachat.app.ui.screens.covenants

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import com.kachat.app.R
import com.kachat.app.services.covenants.WaitingPeriod
import com.kachat.app.services.covenants.WaitingPeriodHold
import com.kachat.app.services.covenants.WaitingPeriodManager
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuDots
import com.kachat.app.ui.components.PanelMenuOverlay
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.AddressCardActionButton
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.MiddleEllipsisText
import com.kachat.app.ui.screens.QuantumProtection
import com.kachat.app.ui.screens.QuantumProtectionTag
import com.kachat.app.ui.screens.SendStepTransition
import com.kachat.app.ui.screens.SheetBarIconButton
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import com.kachat.app.ui.screens.StepChoiceSheet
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

// Covenants (iOS bbb15042 MoneyRulesViews.swift, owner 2026-12-04): rules for your Kaspa that the network itself keeps, a row
// for each kind. A Kaspa Hub section since iOS 52d9b709 (owner 2026-12-07; a Wallet square before): Kaspa Gifts first, then
// Waiting Period, whose every send waits and can be cancelled until it leaves.

/** The pages Kaspa Hub > Covenants pushes (iOS 52d9b709: its NavigationStack's links), the Hub lit under them. */
object CovenantsRoutes {
    /** Kaspa Gifts ([KaspaGiftsScreen]): the gifts given. */
    const val GIFTS = "covenants_gifts"
    /** Waiting Period ([WaitingPeriodsScreen]). */
    const val WAITING_PERIODS = "covenants_waiting_periods"
    val ALL: Set<String> = setOf(GIFTS, WAITING_PERIODS)
}

/** What Covenants lists (iOS 52d9b709 `MoneyRulesView`). Pure. */
internal object CovenantsRows {
    /** Waiting Period shows once it's out, or while it holds Kaspa; while it's Coming Soon, Covenants lists only Kaspa Gifts. */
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
 * Covenants, a Kaspa Hub section (iOS 52d9b709 `MoneyRulesView`, `AppTab.covenants`): a row for each kind. [onBack] null in
 * the Hub, which has no back on its sections. [onOpenGifts] pushes Kaspa Gifts (the gifts given: their Kaspa is under that
 * covenant), [onOpenWaitingPeriods] Waiting Period.
 */
@Composable
fun CovenantsScreen(
    walletViewModel: WalletViewModel,
    onBack: (() -> Unit)?,
    onOpenGifts: () -> Unit,
    onOpenWaitingPeriods: () -> Unit,
    viewModel: WaitingPeriodViewModel = hiltViewModel(),
    giftViewModel: com.kachat.app.viewmodels.KaspaGiftViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val ownAddress by walletViewModel.address.collectAsState()
    val total by viewModel.manager.totalSompi.collectAsState()
    LaunchedEffect(ownAddress) { quietly { viewModel.manager.run() } }
    val waits by viewModel.manager.waits.collectAsState()
    val balances by viewModel.manager.balances.collectAsState()
    val holds by viewModel.manager.holds.collectAsState()
    val given by giftViewModel.manager.given.collectAsState()
    val giftStates by giftViewModel.manager.states.collectAsState()
    val giftsDetail = remember(given, giftStates) {
        val locked = com.kachat.app.services.covenants.KaspaGiftManager.lockedSompi(given, giftStates)
        CovenantsRows.giftsDetail(locked, com.kachat.app.services.covenants.KaspaGiftManager.sent(given, giftStates).size)
    }
    val showsWaiting = CovenantsRows.showsWaitingPeriod(
        WaitingPeriodManager.IS_COMING_SOON,
        WaitingPeriodManager.hasKaspaUnderRules(waits, balances, holds),
    )
    CovenantPage(title = stringResource(R.string.covuibb_covenants), onBack = onBack) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .padding(bottom = LocalDockInset.current),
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
                CovenantsRow(
                    title = stringResource(R.string.covuibb_waiting_period),
                    icon = Icons.Filled.HourglassEmpty,
                    detail = if (total > 0L) WaitingPeriodText.amount(total) else null,
                    onClick = onOpenWaitingPeriods,
                )
            }
        }
    }
}

/** One of Covenants' rows (iOS 52d9b709 `MoneyRulesView.row`): the icon in its circle, the name with [detail] under it in
 *  K's green, and the chevron. */
@Composable
private fun CovenantsRow(title: String, icon: ImageVector, detail: String?, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .clickable(role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(16.dp),
    ) {
        Box(Modifier.size(48.dp).background(KaspaTeal.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            if (detail != null) {
                Text(
                    detail, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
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

/** What Waiting Period's sheet is for (iOS `WaitingPeriodsView.Sheet`). */
private sealed class WaitingSheet {
    object SetUp : WaitingSheet()
    data class Add(val wait: Int) : WaitingSheet()
    data class Send(val wait: Int) : WaitingSheet()

    /** To your own Chatting Address: the way out of a rule, through its wait like any other. */
    data class TakeOut(val wait: Int) : WaitingSheet()
}

/** The waiting periods set up, each with what it holds, and the sends on hold (iOS `WaitingPeriodsView`). */
@Composable
fun WaitingPeriodsScreen(
    walletViewModel: WalletViewModel,
    onBack: () -> Unit,
    viewModel: WaitingPeriodViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val manager = viewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val waits by manager.waits.collectAsState()
    val balances by manager.balances.collectAsState()
    val holds by manager.holds.collectAsState()
    val busy by manager.busy.collectAsState()
    val titles by manager.titles.collectAsState()
    val waiting = remember(holds) { WaitingPeriodManager.waiting(holds) }
    val past = remember(holds) { WaitingPeriodManager.past(holds) }
    var sheet by remember { mutableStateOf<WaitingSheet?>(null) }
    // left for another Hub section, when Covenants is kept alive: its sheet goes, or it covered the screen a route opened.
    // Never on a page or the address picker over it (iOS 7d3fc478 `onHubSectionLeft`, audit 2026-12-08-2 M5).
    com.kachat.app.ui.screens.OnHubSectionLeft { sheet = null }
    var cancelling by remember { mutableStateOf<WaitingPeriodHold?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    val menu = remember { PanelMenu() }
    val dockInset = LocalDockInset.current

    // on the foreground beat (iOS 7d3fc478, audit 2026-12-07-2 L4)
    LookWhileShown(ownAddress, beatOffsetMs = 3_000L) { manager.run() }
    LaunchedEffect(ownAddress) { quietly { manager.refreshTitles() } }
    // what's left of each wait is said to the minute
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val running = rememberScreenRunning(Lifecycle.State.STARTED)
    LaunchedEffect(running, holds) {
        while (running) {
            now = System.currentTimeMillis()
            delay(CovenantTime.MINUTE_MS - now % CovenantTime.MINUTE_MS)
        }
    }

    fun cancel(hold: WaitingPeriodHold) {
        scope.launch {
            try {
                manager.cancel(hold)
                haptic(IosHaptic.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(IosHaptic.ERROR)
                problem = covenantError(e)
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        CovenantPage(
            title = stringResource(R.string.covuibb_waiting_period),
            onBack = onBack,
            actions = {
                if (!WaitingPeriodManager.IS_COMING_SOON && waits.isNotEmpty() && waits.size < WaitingPeriod.CHOICES.size) {
                    SheetBarIconButton(
                        Icons.Filled.Add,
                        stringResource(R.string.covuibb_set_up),
                        onClick = {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            sheet = WaitingSheet.SetUp
                        },
                        modifier = Modifier.padding(end = 12.dp),
                    )
                }
            },
        ) {
            if (waits.isEmpty()) {
                WaitingPeriodIntro(Modifier.weight(1f))
                if (!WaitingPeriodManager.IS_COMING_SOON) {
                    CovenantPageBar {
                        CovenantCapsule(stringResource(R.string.covuibb_set_up), icon = null, isFilled = true, modifier = Modifier.weight(1f), height = 56.dp) {
                            sheet = WaitingSheet.SetUp
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp + dockInset),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (waiting.isNotEmpty()) {
                        item(key = "onHold") { SectionName(stringResource(R.string.covuibb_on_hold)) }
                        items(waiting, key = { "hold-${it.txId}" }) { hold ->
                            HoldCard(hold, WaitingPeriodManager.title(hold, titles), now, isBusy = hold.txId in busy) {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                cancelling = hold
                            }
                        }
                    }
                    item(key = "yours") { SectionName(stringResource(R.string.covuibb_your_waiting_periods)) }
                    items(waits, key = { "wait-$it" }) { wait ->
                        RuleCard(
                            wait = wait,
                            held = balances[wait],
                            isEmpty = balances[wait] == 0L && waiting.none { it.wait == wait },
                            menu = menu,
                            onRemove = { manager.remove(wait) },
                            onAdd = { sheet = WaitingSheet.Add(wait) },
                            onSend = { sheet = WaitingSheet.Send(wait) },
                            onTakeOut = { sheet = WaitingSheet.TakeOut(wait) },
                        )
                    }
                    if (past.isNotEmpty()) {
                        item(key = "history") { SectionName(stringResource(R.string.address_tab_history)) }
                        items(past, key = { "past-${it.txId}" }) { hold -> PastRow(hold, WaitingPeriodManager.title(hold, titles)) }
                    }
                }
            }
        }
        PanelMenuOverlay(menu)
    }

    PanelQuestion(
        question = cancelling?.let { hold ->
            PanelMenu.Question(
                context.getString(R.string.covuibb_cancel_this_send),
                context.getString(
                    R.string.covuibb_cancel_this_send_note,
                    WaitingPeriodText.amount(hold.sompi), WaitingPeriodText.title(hold.wait), WaitingPeriodManager.title(hold, titles),
                ),
            )
        },
        choices = cancelling.let { hold ->
            listOf(
                FloatingActionItem(stringResource(R.string.covuibb_cancel_the_send), Icons.Outlined.Cancel, isDestructive = true) { hold?.let { cancel(it) } },
                FloatingActionItem(stringResource(R.string.covuibb_let_it_go_ahead), Icons.Filled.HourglassEmpty),
            )
        },
        onDone = { cancelling = null },
    )
    PanelNotice(stringResource(R.string.covuibb_that_didnt_work), problem) { problem = null }

    sheet?.let { shown ->
        val done = {
            sheet = null
            scope.launch { quietly { manager.run() } }
            Unit
        }
        IosFullSheet(onDismissed = done, swipeToDismiss = false) { close ->
            when (shown) {
                WaitingSheet.SetUp -> WaitingPeriodSetUp(waits, manager, walletViewModel, onClose = close)
                is WaitingSheet.Add -> WaitingPeriodAdd(shown.wait, manager, walletViewModel, onClose = close)
                is WaitingSheet.Send -> WaitingPeriodSend(shown.wait, toSelf = false, held = balances[shown.wait], walletViewModel = walletViewModel, onClose = close)
                is WaitingSheet.TakeOut -> WaitingPeriodSend(shown.wait, toSelf = true, held = balances[shown.wait], walletViewModel = walletViewModel, onClose = close)
            }
        }
    }
}

@Composable
private fun SectionName(title: String) {
    Text(
        title, color = LocalAppColors.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(horizontal = 4.dp).padding(top = 4.dp),
    )
}

/** What it is, with none set up yet. */
@Composable
private fun WaitingPeriodIntro(modifier: Modifier) {
    val colors = LocalAppColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 28.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Box(Modifier.size(124.dp).background(KaspaTeal.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.HourglassEmpty, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(62.dp))
        }
        Text(stringResource(R.string.covuibb_time_to_change), color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            IntroPoint(Icons.Filled.Lock, stringResource(R.string.covuibb_point_put))
            IntroPoint(Icons.Filled.HourglassEmpty, stringResource(R.string.covuibb_point_waits))
            IntroPoint(Icons.Filled.Cancel, stringResource(R.string.covuibb_point_cancel))
            IntroPoint(Icons.Filled.CheckCircle, stringResource(R.string.covuibb_point_over))
        }
        Text(stringResource(R.string.covuibb_protects_note), color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun IntroPoint(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
        }
        Text(text, color = LocalAppColors.current.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

/** One waiting period: what it holds ([held] null: not read yet), and what can be done with it. */
@Composable
private fun RuleCard(
    wait: Int,
    held: Long?,
    isEmpty: Boolean,
    menu: PanelMenu,
    onRemove: () -> Unit,
    onAdd: () -> Unit,
    onSend: () -> Unit,
    onTakeOut: () -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth().balanceCardBackground().padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(remember(wait) { WaitingPeriodText.title(wait) }, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (isEmpty) {
                PanelMenuDots(menu, Modifier.cardCorner()) {
                    listOf(FloatingActionItem(context.getString(R.string.remove), Icons.Filled.Delete, isDestructive = true, action = onRemove))
                }
            }
        }
        // it moves on to an address nobody has seen the key of with every send
        QuantumProtectionTag(QuantumProtection.PROTECTED)
        KachatFitText(held?.let { WaitingPeriodText.amount(it) } ?: "--", color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
        held?.let { kaspaFiatText(it) }?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            if (!WaitingPeriodManager.IS_COMING_SOON) AddressCardActionButton(stringResource(R.string.covuibb_add_kaspa), Icons.Filled.Add, onClick = onAdd)
            AddressCardActionButton(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward, enabled = (held ?: 0L) > 0L, onClick = onSend)
            AddressCardActionButton(stringResource(R.string.covuibb_take_out), Icons.Filled.Unarchive, enabled = (held ?: 0L) > 0L, onClick = onTakeOut)
        }
    }
}

/** A send on hold: for whom, how far its wait is, and Cancel. */
@Composable
private fun HoldCard(hold: WaitingPeriodHold, title: String, now: Long, isBusy: Boolean, onCancel: () -> Unit) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KachatFitText(
                WaitingPeriodText.amount(hold.sompi), color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                minScale = 0.6f, modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Filled.HourglassEmpty, contentDescription = null, tint = colors.warning, modifier = Modifier.size(20.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.to), color = colors.textSecondary, fontSize = 15.sp)
            MiddleEllipsisText(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
        }
        LinearProgressIndicator(
            progress = { ((now - hold.startedAt).toFloat() / (hold.wait * 1_000f)).coerceIn(0f, 1f) },
            color = colors.warning,
            trackColor = colors.textSecondary.copy(alpha = 0.2f),
            modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
        )
        Text(
            if (hold.isUnsure) stringResource(R.string.indexer_status_checking)
            else WaitingPeriodText.left(hold.leavesAt, now)?.let { stringResource(R.string.covuibb_leaves_in, it) } ?: stringResource(R.string.covuibb_wait_is_over),
            color = colors.textSecondary, fontSize = 15.sp,
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(CircleShape)
                .background(colors.danger.copy(alpha = 0.14f))
                .clickable(enabled = !isBusy, role = Role.Button, onClick = onCancel),
        ) {
            if (isBusy) {
                IosActivityIndicator(color = colors.danger)
            } else {
                Text(stringResource(R.string.covuibb_cancel_the_send), color = colors.danger, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** A send that's over: it left, or came back. */
@Composable
private fun PastRow(hold: WaitingPeriodHold, title: String) {
    val colors = LocalAppColors.current
    val isSent = hold.outcome == WaitingPeriodHold.End.SENT
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(14.dp),
    ) {
        Box(Modifier.size(40.dp).background(colors.textSecondary.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (isSent) Icons.Filled.Check else Icons.AutoMirrored.Filled.Undo, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                WaitingPeriodText.amount(hold.sompi), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            Text(
                stringResource(if (isSent) R.string.covuibb_sent_to else R.string.covuibb_cancelled_was_for, title),
                color = colors.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Text(rowDay(hold.endedAt ?: hold.pendingAt ?: hold.startedAt), color = colors.textSecondary, fontSize = 12.sp)
    }
}

/** How long every send should wait, then the Kaspa that goes under it (iOS `WaitingPeriodSetUpView`). */
@Composable
private fun WaitingPeriodSetUp(waits: List<Int>, manager: WaitingPeriodManager, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    /** Those not set up when this opened: the one picked stays in the list while it slides away. */
    val choices = remember { WaitingPeriod.CHOICES.filter { it !in waits } }
    var picked by remember { mutableStateOf<Int?>(null) }
    BackHandler(onBack = onClose)
    SendStepTransition(step = picked, order = { if (it == null) 0 else 1 }, modifier = Modifier.fillMaxSize()) { wait ->
        if (wait != null) {
            WaitingPeriodAdd(wait, manager, walletViewModel, onClose)
        } else {
            StepChoiceSheet(
                title = stringResource(R.string.covuibb_waiting_period),
                question = stringResource(R.string.covuibb_how_long_to_wait),
                onCancel = onClose,
            ) {
                choices.forEach { choice ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .sendKaspaGlass(18.dp)
                            .clickable(role = Role.Button) {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                picked = choice
                            }
                            .padding(16.dp),
                    ) {
                        Column(Modifier.weight(1f).padding(end = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(remember(choice) { WaitingPeriodText.heading(choice) }, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(waitDetail(choice)), color = colors.textSecondary, fontSize = 15.sp)
                        }
                        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
                    }
                }
            }
        }
    }
}

private fun waitDetail(wait: Int): Int = when {
    wait < 3_600 -> R.string.covuibb_wait_10_minutes
    wait < 43_200 -> R.string.covuibb_wait_1_hour
    wait < 86_400 -> R.string.covuibb_wait_12_hours
    wait < 259_200 -> R.string.covuibb_wait_1_day
    wait < 604_800 -> R.string.covuibb_wait_3_days
    else -> R.string.covuibb_wait_1_week
}

/** Kaspa from one of your addresses, under the rule (iOS `WaitingPeriodAddView`). */
@Composable
private fun WaitingPeriodAdd(wait: Int, manager: WaitingPeriodManager, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val from by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    /** Where it goes now; null until worked out. */
    var deposit by remember(wait) { mutableStateOf<WaitingPeriodManager.Deposit?>(null) }
    LaunchedEffect(wait) {
        if (deposit != null) return@LaunchedEffect
        deposit = try {
            manager.depositAddress(wait)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            WaitingPeriodManager.Deposit.Unreachable
        }
    }
    val where = deposit
    val own = from
    Box(Modifier.fillMaxSize().background(colors.background)) {
        if (where is WaitingPeriodManager.Deposit.Address && own != null) {
            SpendingAddressSendFlow(
                fromAddress = own,
                balanceSompi = balanceSompi,
                title = stringResource(R.string.covuibb_add_kaspa),
                viewModel = walletViewModel,
                onDone = onClose,
                prefillAddress = where.address,
                prefillName = remember(wait) { WaitingPeriodText.title(wait) },
                recipientIsFixed = true,
                // the rule's least and warning are this one's alone (iOS 1e8a5e22 `fixedRecipient: .waitingPeriod`)
                fixedRecipient = SendFixedRecipient.WAITING_PERIOD,
                // before it leaves: K closed in the middle of it still shows where it went (iOS audit 2026-12-04 M5)
                onWillSend = { manager.add(wait) },
            )
        } else if (where == null) {
            BackHandler(onBack = onClose)
            IosActivityIndicator(Modifier.align(Alignment.Center))
        } else {
            BackHandler(onBack = onClose)
            StepChoiceSheet(
                title = stringResource(R.string.covuibb_waiting_period),
                question = stringResource(if (where == WaitingPeriodManager.Deposit.Unreachable) R.string.covuibb_couldnt_reach else R.string.covcorebb_sign_in_again),
                onCancel = onClose,
            ) {}
        }
    }
}

/** A send from under the rule (iOS `WaitingPeriodSendView`). [toSelf]: to your own Chatting Address. */
@Composable
private fun WaitingPeriodSend(wait: Int, toSelf: Boolean, held: Long?, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val address by walletViewModel.address.collectAsState()
    val own = address
    if (own == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    SpendingAddressSendFlow(
        fromAddress = own,
        balanceSompi = held ?: 0L,
        title = stringResource(R.string.chats_send_kaspa),
        viewModel = walletViewModel,
        onDone = onClose,
        prefillAddress = if (toSelf) own else null,
        prefillName = if (toSelf) stringResource(R.string.chatting_address) else null,
        rule = wait,
    )
}

/** Under "On Hold" (iOS `WaitingPeriodOutcome`): when it leaves, and that it can still be stopped. */
@Composable
internal fun WaitingPeriodOutcome(hold: WaitingPeriodHold) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.covuibb_leaves, remember(hold) { WaitingPeriodText.day(hold.leavesAt) }),
            color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        )
        // Kaspa Hub > Covenants, where it is now (iOS 7d3fc478, audit 2026-12-07-2 M7)
        Text(stringResource(R.string.a7db72_changed_your_mind), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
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

/** What a rule holds, read again as its send opens; null until it's known (iOS `.task(id: source)`). */
@Composable
internal fun rememberRuleBalance(wait: Int, manager: WaitingPeriodManager): Long? {
    val balance by produceState<Long?>(null, wait, manager) {
        quietly { manager.refresh() }
        value = manager.balances.value[wait]
    }
    return balance
}
