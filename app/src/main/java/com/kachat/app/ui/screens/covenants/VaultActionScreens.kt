package com.kachat.app.ui.screens.covenants

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CallSplit
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.services.covenants.VaultAddressLine
import com.kachat.app.services.covenants.VaultException
import com.kachat.app.services.covenants.VaultPlan
import com.kachat.app.services.covenants.VaultScanResult
import com.kachat.app.services.covenants.WaitingPeriodManager
import com.kachat.app.services.explorer.ExplorerDeepLink
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.MiddleEllipsisText
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendReviewAddress
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SentTransaction
import com.kachat.app.ui.screens.SwipeUpToSendScreen
import com.kachat.app.ui.screens.balanceCardBackground
import com.kachat.app.ui.screens.kaspaFiatText
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Everything a Timed Vault puts on chain (owner, 2026-12-15: "the same review screen like normal send transactions, so you know
// exactly what is paying from what address"; iOS 0c5a227d VaultActionViews.swift): the Review first, with who pays what to whom
// and every transaction it takes, then a swipe up, each transaction as it goes out, and its link once it's done. What's shown
// is what's sent: the plan ([VaultPlan]) is worked out before the Review.

/** A vault string in the app's language. [english] is the iPhone's key, kept beside the id it was translated from. */
@Composable
internal fun vs(@StringRes id: Int, @Suppress("UNUSED_PARAMETER") english: String, vararg args: Any): String = stringResource(id, *args)

/** What a [VaultPlan.Icon] is drawn as: original vectors from the icon set, never Apple's. */
internal fun VaultPlan.Icon.vector(): ImageVector = when (this) {
    VaultPlan.Icon.WALLET -> com.kachat.app.ui.theme.IosSymbols.WalletPassFill
    VaultPlan.Icon.VAULT -> com.kachat.app.ui.theme.IosSymbols.LockShieldFill // iOS "lock.shield.fill"
    VaultPlan.Icon.HOURGLASS -> com.kachat.app.ui.theme.IosSymbols.Hourglass
    VaultPlan.Icon.PERSON -> Icons.Filled.Person
    VaultPlan.Icon.TRUSTED -> com.kachat.app.ui.theme.IosSymbols.PersonBadgeShieldCheckmarkFill // iOS "person.badge.shield.checkmark.fill"
    VaultPlan.Icon.RESET -> com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward
    VaultPlan.Icon.SHIELD -> Icons.Filled.Shield
    VaultPlan.Icon.MORE -> Icons.Filled.MoreHoriz
}

/** A plan's title, in the app's language. */
@Composable
internal fun VaultPlan.Headline.text(): String = when (this) {
    VaultPlan.Headline.DELETE_FOR_GOOD -> vs(R.string.vault56_delete_for_good, "Delete for Good")
    VaultPlan.Headline.RESET -> vs(R.string.vault56_reset_vaults, "Reset Timed Vaults")
    VaultPlan.Headline.CREATE -> vs(R.string.vault56_create, "Create a Timed Vault")
    VaultPlan.Headline.BACK_UP -> vs(R.string.vault56_back_up_your_vault, "Back Up Your Vault")
    VaultPlan.Headline.BACK_UP_AGAIN -> vs(R.string.vault56_back_up_again, "Back Up Again")
    VaultPlan.Headline.CANCEL_SEND -> vs(R.string.vault56_cancel_the_send, "Cancel the Send")
    VaultPlan.Headline.SPEED_UP -> vs(R.string.vault56_speed_up, "Speed Up")
    VaultPlan.Headline.PUT_BACK -> vs(R.string.vault56_put_back, "Put Back in Vault")
    VaultPlan.Headline.SWEEP -> vs(R.string.vault56_sweep_to_safe, "Sweep to Safe Address")
    VaultPlan.Headline.SEND_ALL_TO_TRUSTED -> vs(R.string.vault56_send_all_trusted, "Send Everything to Trusted Address")
    VaultPlan.Headline.SEND_TO_TRUSTED -> vs(R.string.vault56_send_to_trusted, "Send to Trusted Address")
    VaultPlan.Headline.MOVE_FROM_SAFE -> vs(R.string.vault56_move_from_safe, "Move from Safe Address")
    VaultPlan.Headline.MOVE_FROM_OTHER_WALLET -> vs(R.string.s561_moving, "You're moving")
}

/** A plan's transactions going out, one after another (iOS `VaultRun`). They go on whatever becomes of the screen. */
internal class VaultRun(private val manager: WaitingPeriodManager) {
    sealed class State {
        object Waiting : State()
        object Working : State()
        data class Sent(val txId: String) : State()
        data class Failed(val message: String, val isUnsure: Boolean) : State()
    }

    val states = mutableStateListOf<State>()
    var isBusy by mutableStateOf(false)
        private set
    var succeeded by mutableStateOf(false)
        private set
    var allSent by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** What else to say once it's over. */
    var outcome by mutableStateOf<String?>(null)
        private set

    /** One got no answer: it may have gone. */
    var isUnsure by mutableStateOf(false)
        private set

    /** It failed, and for certain nothing went out: another address can still pay. */
    var nothingWent by mutableStateOf(false)
        private set

    /** The one going out has been at it a while: a busy network. */
    var isSlow by mutableStateOf(false)
        private set

    fun reset(plan: VaultPlan) {
        states.clear()
        repeat(plan.steps.size) { states += State.Waiting }
        error = null
        isUnsure = false
        nothingWent = false
    }

    fun state(index: Int): State = states.getOrNull(index) ?: State.Waiting

    fun start(plan: VaultPlan) {
        if (isBusy || succeeded) return
        reset(plan)
        isBusy = true
        manager.beginAction()
        RUNS.launch {
            try {
                plan.recheck?.invoke()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = covenantError(e)
                manager.endAction()
                isBusy = false
                return@launch
            }
            var sent = 0
            // before anything goes, so what stops halfway is known
            plan.onFirst?.invoke()
            if (plan.steps.isEmpty()) plan.afterFirst?.invoke()
            for ((index, step) in plan.steps.withIndex()) {
                states[index] = State.Working
                val slow: Job = launch {
                    delay(8_000L)
                    isSlow = true
                }
                try {
                    val txId = step.send()
                    states[index] = State.Sent(txId)
                    if (sent == 0) plan.afterFirst?.invoke()
                    sent += 1
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val unknown = e is SendOutcomeUnknownException
                    val message = covenantError(e)
                    if (unknown) isUnsure = true
                    nothingWent = if (e is VaultException && e.kind == VaultException.Kind.STILL_WAITING) false else sent == 0 && !isUnsure
                    states[index] = State.Failed(message, unknown)
                    error = message
                    if (plan.isChained) break
                } finally {
                    slow.cancel()
                    isSlow = false
                }
            }
            allSent = sent == plan.steps.size
            if (sent > 0 || plan.steps.isEmpty()) outcome = plan.onEnd?.invoke(allSent)
            // some of it out, each on its own: over, and the list says which didn't go
            succeeded = allSent || (sent > 0 && !plan.isChained)
            manager.endAction()
            isBusy = false
        }
    }

    companion object {
        /** A lock or a moment away halfway never leaves payments half made (audit 2026-12-16 VA-4): its own scope. */
        private val RUNS = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}

/**
 * One vault action: its Review, then its transactions going out (iOS `VaultActionView`). [make] works the plan out, again after
 * a failed try; [ready]: worked out already (it needed the Recovery Phrase). [onChangeFrom]: Change, on the From row, picks
 * another address to pay (owner, 2026-12-15).
 */
@Composable
internal fun VaultActionScreen(
    manager: WaitingPeriodManager,
    explorer: KaspaExplorer,
    make: suspend () -> VaultPlan,
    onCancel: () -> Unit,
    ready: VaultPlan? = null,
    onBack: (() -> Unit)? = null,
    onBusy: (Boolean) -> Unit = {},
    onChangeFrom: (() -> Unit)? = null,
    onDone: (VaultPlan, Boolean) -> Unit,
) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val run = remember { VaultRun(manager) }
    var plan by remember { mutableStateOf<VaultPlan?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var isPlanning by remember { mutableStateOf(false) }
    /** Something may have gone out: the payer stays, so a payment whose answer was lost is never made twice from two addresses. */
    var tried by remember { mutableStateOf(false) }
    /** One of the account's addresses paid, or may have: Back would let another pay a second time (audit 2026-12-16 VA-16). */
    var payerTried by remember { mutableStateOf(false) }

    fun show(made: VaultPlan) {
        run.reset(made)
        plan = made
        problem = null
    }

    suspend fun work() {
        if (isPlanning) return
        isPlanning = true
        problem = null
        try {
            show(make())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = covenantError(e)
        }
        isPlanning = false
    }

    LaunchedEffect(Unit) {
        if (plan != null) return@LaunchedEffect
        if (ready != null) show(ready) else work()
    }
    LaunchedEffect(run.isBusy) { onBusy(run.isBusy) }
    // the screen stays on while it sends (iOS `isIdleTimerDisabled`)
    val view = LocalView.current
    DisposableEffect(run.isBusy) {
        if (run.isBusy) view.keepScreenOn = true
        onDispose { if (run.isBusy) view.keepScreenOn = false }
    }

    val shown = plan
    if (shown == null) {
        BackHandler { onBack?.invoke() ?: onCancel() }
        Column(Modifier.fillMaxSize().background(colors.background)) {
            SendStepHeader(stringResource(R.string.review), onBack = if (payerTried) null else onBack, onCancel = onCancel)
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
            ) {
                val failure = problem
                if (failure != null) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(32.dp))
                    Text(failure, color = colors.textPrimary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    TextButton(onClick = { scope.launch { work() } }) {
                        Text(stringResource(R.string.try_again), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    // nothing went out yet: another address can pay (audit 2026-12-17 T-D)
                    if (onChangeFrom != null && !tried) {
                        TextButton(onClick = onChangeFrom) {
                            Text(vs(R.string.vault56_change, "Change"), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                } else {
                    IosActivityIndicator()
                    Text(vs(R.string.vault56_working_out, "Working out the transactions…"), color = colors.textSecondary, fontSize = 15.sp)
                }
            }
        }
        return
    }

    val empty = shown.steps.isEmpty()
    SwipeUpToSendScreen(
        screenTitle = stringResource(R.string.review),
        onCancel = onCancel,
        onBack = if (payerTried) null else onBack,
        title = if (empty) vs(R.string.vault56_swipe_confirm, "Swipe up to Confirm") else stringResource(R.string.swipe_up_to_send),
        isBusy = run.isBusy,
        isEnabled = !isPlanning && problem == null,
        amountSompi = if (empty) null else shown.sompi,
        recipient = if (empty) null else shown.to.name.ifEmpty { shown.to.address.orEmpty() },
        sent = null,
        failureMessage = run.error,
        outcomeUnknown = run.isUnsure && !run.succeeded,
        explorer = explorer,
        releaseLabel = if (empty) vs(R.string.vault56_release_confirm, "Release to Confirm") else null,
        doneLabel = stringResource(R.string.done),
        succeeded = run.succeeded,
        outcome = { VaultOutcome(shown, run, explorer, onClose = { onDone(shown, run.allSent) }) },
        working = if (empty) null else ({ VaultStepsList(shown, run, explorer, onClose = { onDone(shown, run.allSent) }) }),
        // a try that failed is worked out again: what did go isn't sent twice
        onReturn = {
            // refused outright: it can be paid from somewhere else, not only from the address that was refused (2026-12-17)
            if (run.nothingWent) {
                tried = false
                payerTried = false
            }
            scope.launch { work() }
        },
        onDone = { onDone(shown, run.allSent) },
        action = {
            tried = true
            if (shown.fromCanChange) payerTried = true
            run.start(shown)
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(shown.title ?: shown.headline.text(), color = colors.textSecondary, fontSize = 15.sp)
                if (!empty) {
                    KachatFitText(WaitingPeriodText.amount(shown.sompi), color = colors.textPrimary, fontSize = 40.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
                    kaspaFiatText(shown.sompi)?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
                }
            }
            if (empty) {
                Text(
                    vs(R.string.vault56_nothing_sent, "Nothing is sent: no transaction is needed."), color = colors.textPrimary, fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
            } else {
                shown.paidBy?.let { paidBy ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().background(KaspaTeal.copy(alpha = 0.12f), RoundedCornerShape(16.dp)).padding(14.dp),
                    ) {
                        Icon(com.kachat.app.ui.theme.IosSymbols.LockShieldFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(vs(R.string.vault56_paid_by_own_backup, "Paid by the Vault's Own Backup"), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(paidBy, color = colors.textSecondary, fontSize = 13.sp)
                            Text(
                                vs(R.string.vault56_nothing_taken, "Nothing is taken from your addresses. See it in Timed Vault Details > Vault Backup."),
                                color = colors.textSecondary, fontSize = 13.sp,
                            )
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    VaultParty(stringResource(R.string.to), shown.to)
                    shown.from.forEach { from ->
                        HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f))
                        VaultParty(stringResource(R.string.from), from, onChange = if (shown.fromCanChange && !tried) onChangeFrom else null)
                    }
                    shown.through?.let { through ->
                        HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f))
                        VaultParty(
                            vs(R.string.vault56_through, "Through"),
                            VaultPlan.Party(
                                vs(R.string.vault56_temporary_address, "A temporary address made from your account's words"), through, VaultPlan.Icon.VAULT,
                                vs(R.string.vault56_temporary_detail, "Only your words can spend from it. Your address pays it once, and it pays each backup coin, so your address isn't tied directly to your vault."),
                            ),
                            icon = Icons.Filled.CallSplit,
                        )
                    }
                    HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f))
                    VaultReviewRow(stringResource(R.string.network_fee), WaitingPeriodText.amount(shown.fee))
                    if (shown.leavesYou) VaultReviewRow(stringResource(R.string.total), WaitingPeriodText.amount(com.kachat.app.services.covenants.ContractSpend.plus(shown.sompi, shown.fee)), strong = true)
                }
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Text(vs(R.string.vault56_transactions, "Transactions"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text("${shown.steps.size}", color = colors.textSecondary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                    VaultStepsList(shown, run, explorer, onClose = onCancel)
                }
            }
            if (shown.note.isNotEmpty()) Text(shown.note, color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
            if (isPlanning) IosActivityIndicator(Modifier.align(Alignment.CenterHorizontally))
            problem?.let { failure ->
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(failure, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center)
                    TextButton(onClick = { scope.launch { work() } }) {
                        Text(stringResource(R.string.try_again), color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultOutcome(plan: VaultPlan, run: VaultRun, explorer: KaspaExplorer, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (plan.steps.isNotEmpty()) VaultStepsList(plan, run, explorer, onClose)
        // with no answer, what went isn't known: its line says so (audit 2026-12-16 VA-15)
        if (!run.allSent && !run.isUnsure) {
            Text(vs(R.string.vault56_some_didnt_go, "Some transactions didn't go out. What didn't go is still where it was."), color = colors.warning, fontSize = 13.sp)
        }
        run.outcome?.let { Text(it, color = colors.textSecondary, fontSize = 15.sp) }
    }
}

/** Who pays or is paid, with the address in full, as a send's Review shows it. Nothing is looked up for these: they're this
 *  account's own, and asking a server about them would tie them together. */
@Composable
private fun VaultParty(label: String, party: VaultPlan.Party, onChange: (() -> Unit)? = null, icon: ImageVector = party.icon.vector()) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(44.dp).background(KaspaTeal.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                if (onChange != null) {
                    Text(
                        vs(R.string.vault56_change, "Change"), color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .background(KaspaTeal.copy(alpha = 0.18f), CircleShape)
                            .clickable(role = Role.Button) {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                onChange()
                            }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (party.name.isNotEmpty()) Text(party.name, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            party.address?.let { SendReviewAddress(it) }
            party.detail?.let { Text(it, color = colors.textSecondary, fontSize = 13.sp) }
        }
    }
}

@Composable
private fun VaultReviewRow(label: String, value: String, strong: Boolean = false) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = colors.textSecondary, fontSize = 15.sp)
        Spacer(Modifier.weight(1f).width(12.dp))
        Text(value, color = colors.textPrimary, fontSize = 15.sp, fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.End)
    }
}

/** A plan's transactions, a line for each kind: waiting on the Review, then as each goes out, with its link to the explorer. Many
 *  of one kind are one line with how many are out, and open into their list once they are (iOS `VaultStepsList`). */
@Composable
internal fun VaultStepsList(plan: VaultPlan, run: VaultRun, explorer: KaspaExplorer, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val lines = plan.groups.indices.mapNotNull { group ->
        val steps = plan.steps.indices.filter { plan.steps[it].group == group }
        if (steps.isEmpty()) null else Triple(group, plan.groups[group], steps)
    }
    var opened by remember { mutableStateOf(setOf<Int>()) }
    Column(Modifier.fillMaxWidth().sendKaspaGlass(16.dp)) {
        lines.forEachIndexed { at, (group, title, steps) ->
            val sent = steps.mapNotNull { (run.state(it) as? VaultRun.State.Sent)?.txId }
            val failure = steps.firstNotNullOfOrNull { run.state(it) as? VaultRun.State.Failed }
            // it may have gone: never a failure's red cross, and the screen says why above (2026-12-17)
            val isUnsure = failure?.isUnsure == true
            val isWorking = steps.any { run.state(it) == VaultRun.State.Working }
            val isOpen = group in opened
            Column(
                Modifier.fillMaxWidth().animateContentSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth().clickable(enabled = steps.size > 1 && sent.size > 1 && !isWorking) {
                        opened = if (isOpen) opened - group else opened + group
                    },
                ) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        when {
                            isUnsure -> Icon(Icons.Filled.HelpOutline, contentDescription = null, tint = colors.warning)
                            failure != null -> Icon(Icons.Filled.Cancel, contentDescription = null, tint = colors.danger)
                            sent.size == steps.size -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = colors.success)
                            isWorking || sent.isNotEmpty() -> IosActivityIndicator(Modifier.size(18.dp))
                            else -> Icon(Icons.Filled.RadioButtonUnchecked, contentDescription = null, tint = colors.textSecondary.copy(alpha = 0.5f))
                        }
                    }
                    Text(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = if (isWorking) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                    if (steps.size > 1) {
                        Text(
                            if (sent.isEmpty() && !isWorking && failure == null) "${steps.size}" else vs(R.string.vault56_n_of_n, "%lld of %lld", sent.size, steps.size),
                            color = colors.textSecondary, fontSize = 12.sp,
                        )
                        if (sent.size > 1 && !isWorking) {
                            Icon(if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                if (steps.size > 1 && (sent.isNotEmpty() || isWorking)) {
                    LinearProgressIndicator(
                        progress = { sent.size.toFloat() / steps.size },
                        color = if (failure == null) KaspaTeal else colors.warning,
                        trackColor = colors.textSecondary.copy(alpha = 0.2f),
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                    )
                }
                if (isWorking && run.isSlow) {
                    Text(vs(R.string.vault56_busy_keep_open, "The network is busy. K is waiting for it, so keep this screen open."), color = colors.textSecondary, fontSize = 12.sp)
                }
                if (failure != null && !isUnsure) Text(failure.message, color = colors.danger, fontSize = 12.sp)
                if (steps.size == 1 || isOpen) sent.forEach { VaultTxLink(it, explorer, enabled = !run.isBusy, onClose = onClose) }
            }
            if (at != lines.lastIndex) HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f), modifier = Modifier.padding(start = 46.dp))
        }
    }
}

@Composable
private fun VaultTxLink(txId: String, explorer: KaspaExplorer, enabled: Boolean, onClose: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val haptic = rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        // the K Explorer's page closes what's up: not while it still sends
        modifier = Modifier.fillMaxWidth().padding(start = 34.dp).clickable(enabled = enabled) {
            haptic(IosHaptic.IMPACT_LIGHT)
            val url = explorer.txUrl(txId)
            if (ExplorerDeepLink.openIfLink(url)) onClose() else uriHandler.openUri(url)
        },
    ) {
        MiddleEllipsisText(txId, color = KaspaTeal, fontSize = 12.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f, fill = false))
        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.view_in_explorer), tint = KaspaTeal, modifier = Modifier.size(12.dp))
    }
}

/** An action only the Recovery Phrase can sign: the phrase first, checked against the vault and never kept, then its Review. */
@Composable
internal fun VaultPhraseActionScreen(
    manager: WaitingPeriodManager,
    explorer: KaspaExplorer,
    title: String,
    onClose: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    make: suspend (List<String>) -> VaultPlan,
    onDone: (VaultPlan, Boolean) -> Unit,
) {
    var ready by remember { mutableStateOf<Pair<VaultPlan, List<String>>?>(null) }
    val shown = ready
    com.kachat.app.ui.screens.SendStepTransition(step = shown != null, order = { if (it) 1 else 0 }, modifier = Modifier.fillMaxSize()) { isReady ->
        if (isReady && shown != null) {
            VaultActionScreen(manager, explorer, make = { make(shown.second) }, ready = shown.first, onCancel = onClose, onDone = onDone)
        } else {
            RecoveryPhraseEntry(title = title, header = header, onCancel = onClose) { words ->
                val plan = make(words)
                ready = plan to words
            }
        }
    }
}

/** The vault backup (owner, 2026-12-15): the Kaspa kept on chain so the account's words restore the vaults, what each coin is
 *  for, and every address it's on, opening in the explorer. */
@Composable
internal fun VaultBackupScreen(manager: WaitingPeriodManager, explorer: KaspaExplorer, onBack: () -> Unit) {
    val recoveryTitle = vs(R.string.vault56_phrase_and_trusted, "Recovery Phrase and Trusted Address")
    val detail = vs(R.string.vault56_public_part, "Only their public part, scrambled with your account's words.")
    VaultBackupList(
        note = vs(
            R.string.vault56_backup_list_note,
            "This is your Kaspa, paid when you made your vaults. It lets your account's words alone restore them on any phone. A vault's coin comes back when you delete that vault, and the rest when you reset.",
        ),
        explorer = explorer,
        onBack = onBack,
    ) {
        manager.backupEntries()?.map { entry ->
            VaultBackupLine(
                entry.id, if (entry.vault == null) com.kachat.app.ui.theme.IosSymbols.KeyFill else com.kachat.app.ui.theme.IosSymbols.LockShieldFill, // iOS "key.fill" / "lock.shield.fill"
                entry.vault?.let { WaitingPeriodText.title(it.wait) } ?: recoveryTitle, if (entry.vault == null) detail else null, entry.coins,
            )
        }
    }
}

/** One part of a vault backup on chain (iOS `VaultBackupList.Line`). */
class VaultBackupLine(val id: String, val icon: ImageVector, val title: String, val detail: String?, val coins: List<Pair<String, Long>>) {
    val sompi: Long get() = coins.fold(0L) { s, c -> com.kachat.app.services.covenants.ContractSpend.plus(s, c.second) }
}

/** What a kind of vault keeps on chain: how much in all, what each part is for, and its addresses (Timed and Inheritance
 *  Vaults'). [read] null: no node answered. */
@Composable
fun VaultBackupList(note: String, explorer: KaspaExplorer, onBack: () -> Unit, read: suspend () -> List<VaultBackupLine>?) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var entries by remember { mutableStateOf<List<VaultBackupLine>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(setOf<String>()) }
    suspend fun load() {
        failed = false
        val found = try { read() } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (found != null) entries = found else failed = entries == null
    }
    LaunchedEffect(Unit) { load() }
    CovenantPage(title = vs(R.string.vault56_vault_backup, "Vault Backup"), onBack = onBack) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val shown = entries
            when {
                shown != null -> {
                    Column(Modifier.fillMaxWidth().balanceCardBackground().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(vs(R.string.vault56_kept_on_chain, "Kept on Chain"), color = colors.textSecondary, fontSize = 15.sp)
                        KachatFitText(WaitingPeriodText.amount(shown.fold(0L) { s, e -> com.kachat.app.services.covenants.ContractSpend.plus(s, e.sompi) }), color = colors.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
                        Text(note, color = colors.textSecondary, fontSize = 13.sp)
                    }
                    if (shown.isEmpty()) Text(vs(R.string.vault56_no_backup_yet, "No vault backup yet."), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 4.dp))
                    shown.forEach { entry ->
                        val isOpen = entry.coins.size == 1 || entry.id in opened
                        Column(Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(entry.icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(entry.title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                    entry.detail?.let { Text(it, color = colors.textSecondary, fontSize = 13.sp) }
                                }
                                Text(WaitingPeriodText.amount(entry.sompi), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (entry.coins.size > 1) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.clickable { opened = if (isOpen) opened - entry.id else opened + entry.id },
                                ) {
                                    Text(vs(R.string.vault56_n_addresses, "%lld addresses", entry.coins.size), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Icon(if (isOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
                                }
                            }
                            if (isOpen) {
                                entry.coins.forEach { (address, sompi) ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            val url = explorer.addressUrl(address)
                                            if (!ExplorerDeepLink.openIfLink(url)) uriHandler.openUri(url)
                                        },
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            SendReviewAddress(address)
                                            if (entry.coins.size > 1) Text(WaitingPeriodText.amount(sompi), color = colors.textSecondary, fontSize = 11.sp)
                                        }
                                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.view_in_explorer), tint = KaspaTeal, modifier = Modifier.size(12.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                failed -> Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(vs(R.string.vault56_no_node, "No Kaspa node answered. Try again in a moment."), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    TextButton(onClick = { scope.launch { load() } }) { Text(stringResource(R.string.try_again), color = KaspaTeal, fontWeight = FontWeight.SemiBold) }
                }
                else -> IosActivityIndicator(Modifier.align(Alignment.CenterHorizontally).padding(top = 60.dp))
            }
        }
    }
}

// Vault Addresses (owner, 2026-12-16): every address a vault has, in case Kaspa is on one K isn't looking at

/** One vault for Vault Addresses: its lines, and what each holds (iOS `VaultAddressesView.Vault`). */
class VaultAddressesVault(
    val id: Long,
    val title: String,
    val lines: suspend () -> List<VaultAddressLine>,
    /** What each holds, and addresses that only show when they hold some. Throws when no node answered. */
    val balances: suspend () -> Pair<List<VaultAddressLine>, Map<String, Long>>,
)

/** One vault's addresses, or first which vault. To look at: nothing here is an address to put Kaspa in. */
@Composable
fun VaultAddressesScreen(vaults: List<VaultAddressesVault>, note: String, explorer: KaspaExplorer, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    // as they were when this opened: a list that changes under it would take the open one away
    val kept = remember { vaults }
    var open by remember { mutableStateOf(if (kept.size == 1) kept.first() else null) }
    val shown = open
    if (shown != null) {
        VaultAddressList(shown, note, explorer, onBack = { if (kept.size == 1) onBack() else open = null })
        return
    }
    BackHandler(onBack = onBack)
    CovenantPage(title = vs(R.string.vault56_vault_addresses, "Vault Addresses"), onBack = onBack) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            kept.forEach { vault ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().sendKaspaGlass(16.dp).clickable { open = vault }.padding(16.dp),
                ) {
                    Text(vault.title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
                }
            }
        }
    }
}

@Composable
private fun VaultAddressList(vault: VaultAddressesVault, note: String, explorer: KaspaExplorer, onBack: () -> Unit) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var lines by remember { mutableStateOf<List<VaultAddressLine>>(emptyList()) }
    var extra by remember { mutableStateOf<List<VaultAddressLine>>(emptyList()) }
    var held by remember { mutableStateOf<Map<String, Long>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var isChecking by remember { mutableStateOf(true) }
    suspend fun check() {
        isChecking = true
        try {
            val (more, at) = vault.balances()
            problem = null
            held = at
            extra = more
            // it may have moved along
            lines = vault.lines()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = covenantError(e)
        } finally {
            isChecking = false
        }
    }
    LaunchedEffect(vault.id) {
        if (lines.isNotEmpty()) return@LaunchedEffect
        // the push lands first, as an address's page does
        delay(420L)
        lines = vault.lines()
        check()
    }
    BackHandler(onBack = onBack)
    val holding = (extra + lines).filter { held?.get(it.address) != null }
    CovenantPage(title = vault.title, onBack = onBack) {
        androidx.compose.foundation.lazy.LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "top") {
                Column(Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val failure = problem
                    when {
                        isChecking -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            IosActivityIndicator(Modifier.size(18.dp))
                            Text(stringResource(R.string.indexer_status_checking), color = colors.textSecondary, fontSize = 15.sp)
                        }
                        failure != null -> {
                            Text(failure, color = colors.danger, fontSize = 15.sp)
                            TextButton(onClick = { scope.launch { check() } }) { Text(stringResource(R.string.try_again), color = KaspaTeal, fontWeight = FontWeight.SemiBold) }
                        }
                        else -> KachatFitText(
                            WaitingPeriodText.amount(holding.fold(0L) { s, l -> com.kachat.app.services.covenants.ContractSpend.plus(s, held?.get(l.address) ?: 0L) }),
                            color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, minScale = 0.5f,
                        )
                    }
                    Text(note, color = colors.textSecondary, fontSize = 13.sp)
                }
            }
            if (holding.isNotEmpty()) {
                item(key = "holdingTitle") { SectionTitle(vs(R.string.vault56_holding_kaspa, "Holding Kaspa")) }
                holding.forEach { line -> item(key = "h-${line.address}") { AddressLineRow(line, held, explorer, uriHandler) } }
            }
            item(key = "allTitle") { SectionTitle(vs(R.string.vault56_all_addresses, "All Addresses")) }
            lines.forEach { line -> item(key = "a-${line.address}") { AddressLineRow(line, held, explorer, uriHandler) } }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = LocalAppColors.current.textSecondary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp))
}

@Composable
private fun AddressLineRow(line: VaultAddressLine, held: Map<String, Long>?, explorer: KaspaExplorer, uriHandler: androidx.compose.ui.platform.UriHandler) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Column(
        Modifier.fillMaxWidth().sendKaspaGlass(14.dp).clickable {
            haptic(IosHaptic.IMPACT_LIGHT)
            val url = explorer.addressUrl(line.address)
            if (!ExplorerDeepLink.openIfLink(url)) uriHandler.openUri(url)
        }.padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(line.title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            line.state?.let { state ->
                val (text, tint) = when (state) {
                    VaultAddressLine.State.USED -> vs(R.string.vault56_used, "Used") to colors.warning
                    VaultAddressLine.State.CURRENT -> vs(R.string.vault56_current, "Current") to KaspaTeal
                    VaultAddressLine.State.UNUSED -> vs(R.string.vault56_unused, "Unused") to colors.success
                    VaultAddressLine.State.ON_HOLD -> vs(R.string.vault56_on_hold, "On Hold") to colors.warning
                    VaultAddressLine.State.SAFE -> vs(R.string.vault56_safe_address, "Safe Address") to KaspaTeal
                }
                Text(text, color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            held?.get(line.address)?.let { Text(WaitingPeriodText.amount(it), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
        MiddleEllipsisText(line.address, color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
    }
}

/** The way to the backup on a details screen (iOS `VaultBackupLink`). */
@Composable
fun VaultBackupLink(detail: String, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).clickable(role = Role.Button, onClick = onClick).padding(18.dp),
    ) {
        Icon(Icons.Filled.Storage, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(vs(R.string.vault56_vault_backup, "Vault Backup"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = colors.textSecondary, fontSize = 13.sp)
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
    }
}

/** Part of the backup isn't on chain ([WaitingPeriodManager.needsBackupFlow]): said, with a way to send it again, never paid for by
 *  itself. [isGone]: none of it is there any more; its button resets here too (audit 2026-12-16 VA-3). */
@Composable
internal fun VaultBackupCard(isGone: Boolean = false, onTap: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp)) {
        Icon(Icons.Filled.CloudOff, contentDescription = null, tint = colors.warning, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                if (isGone) vs(R.string.vault56_backup_gone_title, "Your Vaults' Backup Is Gone") else vs(R.string.vault56_not_restorable_title, "Not Restorable Yet"),
                color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (isGone) vs(R.string.vault56_backup_gone_body, "If you reset your vaults on another phone, reset them here too. Don't put more Kaspa in them.")
                else vs(R.string.vault56_not_restorable_body, "Part of your vaults' backup isn't on chain, so your account's words alone wouldn't bring them all back."),
                color = colors.textSecondary, fontSize = 13.sp,
            )
            Text(
                if (isGone) vs(R.string.vault56_reset_vaults, "Reset Timed Vaults") else vs(R.string.vault56_back_up_again, "Back Up Again"),
                color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(role = Role.Button) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onTap()
                },
            )
        }
    }
}

/** What a reset costs, impossible to miss, and a yes to it (owner, 2026-12-16): Timed Vaults' and Inheritance's. [showsTick]:
 *  only once everything is empty. */
@Composable
fun VaultLossWarning(showsTick: Boolean, understands: Boolean, onUnderstands: (Boolean) -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Column(
        Modifier.fillMaxWidth().background(colors.danger.copy(alpha = 0.14f), RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.danger, modifier = Modifier.size(22.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(vs(R.string.vault56_cant_recover_title, "You Can't Recover These Vaults After This"), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    vs(R.string.vault56_cant_recover_body, "K and your account's words can't find them again. Kaspa sent to one of their addresses later can be lost for good."),
                    color = colors.textPrimary, fontSize = 15.sp,
                )
            }
        }
        if (showsTick) {
            HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth().clickable(role = Role.Checkbox) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onUnderstands(!understands)
                },
            ) {
                Icon(
                    if (understands) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank, contentDescription = null,
                    tint = if (understands) colors.danger else colors.textSecondary, modifier = Modifier.size(24.dp),
                )
                Text(vs(R.string.vault56_i_understand, "I understand that I can't recover these vaults."), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** The room an empty vaults screen leaves under its words for the Vault Actions button (owner, 2026-12-17), saying so above it
 *  while K looks for past vaults by itself. */
@Composable
fun VaultActionsRoom(isLooking: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        if (isLooking) {
            Row(
                Modifier.fillMaxWidth().height(24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IosActivityIndicator(Modifier.size(14.dp))
                Text(vs(R.string.vault56_scanning, "Scanning…"), color = LocalAppColors.current.textSecondary, fontSize = 13.sp)
            }
        }
        Spacer(Modifier.height(84.dp))
    }
}

/** Scan for Past Vaults (owner, 2026-12-16), in Vault Actions: the account's vaults looked for on chain now. Found, they're
 *  simply there (null); else what to say. */
internal suspend fun vaultScanMessage(context: android.content.Context, scan: suspend () -> VaultScanResult): String? = try {
    when (scan()) {
        VaultScanResult.FOUND -> null
        VaultScanResult.NOTHING -> context.getString(R.string.vault56_scan_nothing)
        VaultScanResult.RETURNING -> context.getString(R.string.vault56_scan_returning)
        VaultScanResult.RECENT_DAY -> context.getString(R.string.vault56_scan_recent_day)
        VaultScanResult.RECENT -> context.getString(R.string.vault56_scan_recent)
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    covenantError(e)
}

/** The iPhone's words for [vaultScanMessage], kept beside their ids. */
@Suppress("unused")
private val scanWords = listOf(
    R.string.vault56_scan_nothing to "This account has no past vaults on the Kaspa network.",
    R.string.vault56_scan_returning to "K found a vault backup that was never finished. Its Kaspa is coming back to you.",
    R.string.vault56_scan_recent_day to "K found a vault backup that isn't finished, paid for a short while ago. If you're not making it on another phone, scan again tomorrow and its Kaspa comes back.",
    R.string.vault56_scan_recent to "K found a vault backup that isn't finished, paid for a short while ago. If you're not making it on another phone, scan again in half an hour and its Kaspa comes back.",
)

// Reset (owner, 2026-12-16)

/**
 * Starting over with a new Recovery Phrase, guided: what still holds Kaspa (nothing may), the Review, then the new setup right
 * here (iOS `VaultResetView`). Opened by Vault Actions' red Reset and after I Lost My Recovery Phrase; never asked for.
 */
@Composable
internal fun VaultResetScreen(manager: WaitingPeriodManager, explorer: KaspaExplorer, walletViewModel: com.kachat.app.viewmodels.WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    var step by remember { mutableStateOf(0) }
    var places by remember { mutableStateOf<List<WaitingPeriodManager.ResetPlace>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var understands by remember { mutableStateOf(false) }
    val isClear = places?.all { it.isClear } ?: false
    val running = com.kachat.app.ui.screens.rememberScreenRunning(androidx.lifecycle.Lifecycle.State.RESUMED)
    com.kachat.app.ui.screens.SendStepTransition(step = step, order = { it }, modifier = Modifier.fillMaxSize().background(colors.background)) { at ->
        when (at) {
            0 -> {
                BackHandler(onBack = onClose)
                // again on the shared beat while it's up: Kaspa on its way out is seen to have gone (iOS 75f61141, audit 2026-12-20)
                LaunchedEffect(running) {
                    while (running) {
                        val read = manager.resetPlaces()
                        if (read != null) places = read
                        failed = read == null
                        com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 4_000L)
                    }
                }
                Column(Modifier.fillMaxSize()) {
                    SendStepHeader(vs(R.string.vault56_reset_vaults, "Reset Timed Vaults"), onCancel = onClose)
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        SendStepQuestion(if (isClear) vs(R.string.vault56_ready_to_reset, "Ready to Reset") else vs(R.string.vault56_move_all_out, "Move All Kaspa Out First"))
                        val shown = places
                        if (shown != null) {
                            Column(Modifier.fillMaxWidth().sendKaspaGlass(18.dp)) {
                                shown.forEachIndexed { index, place ->
                                    if (index > 0) HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.2f), modifier = Modifier.padding(start = 48.dp))
                                    ResetRow(place)
                                }
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)) {
                                if (!failed) IosActivityIndicator(Modifier.size(18.dp))
                                Text(
                                    if (failed) vs(R.string.vault56_no_node, "No Kaspa node answered. Try again in a moment.") else stringResource(R.string.indexer_status_checking),
                                    color = colors.textSecondary, fontSize = 15.sp,
                                )
                            }
                        }
                        Column(Modifier.fillMaxWidth().sendKaspaGlass(18.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            ResetPoint(com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, vs(R.string.vault56_reset_point_back, "The Kaspa used for your backup comes back to you, about 10 KAS."))
                            ResetPoint(Icons.Filled.Key, vs(R.string.vault56_reset_point_new, "Then you write down a new Recovery Phrase and pick a Trusted Address for your next vault."))
                        }
                        VaultLossWarning(showsTick = isClear, understands = understands, onUnderstands = { understands = it })
                    }
                    SendContinueButton(title = stringResource(R.string.continue_label), isEnabled = isClear && understands) { step = 1 }
                }
            }
            1 -> VaultActionScreen(manager, explorer, make = { manager.planReset() }, onBack = { step = 0 }, onCancel = onClose) { _, allSent ->
                // nor a reset that didn't all go (iOS 75f61141, audit 2026-12-20)
                if (allSent) step = 2 else onClose()
            }
            2 -> {
                BackHandler(onBack = onClose)
                Column(Modifier.fillMaxSize()) {
                    SendStepHeader(vs(R.string.vault56_reset_vaults, "Reset Timed Vaults"))
                    Column(
                        Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                    ) {
                        Icon(Icons.Filled.VerifiedUser, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(56.dp))
                        Text(vs(R.string.vault56_start_new, "Start a New Timed Vault?"), color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Text(
                            vs(R.string.vault56_start_new_note, "Your new vault gets its own Recovery Phrase and Trusted Address. You can also do this later."),
                            color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center,
                        )
                    }
                    SendContinueButton(
                        title = vs(R.string.vault56_create, "Create a Timed Vault"), isEnabled = true,
                        secondaryTitle = vs(R.string.vault56_not_now, "Not Now"), onSecondary = onClose,
                    ) { step = 3 }
                }
            }
            3 -> VaultRecoverySetup(manager, explorer, onCancel = onClose, walletViewModel = walletViewModel) { step = 4 }
            else -> WaitingPeriodSetUp(manager, explorer, walletViewModel, onClose = onClose)
        }
    }
}

@Composable
private fun ResetRow(place: WaitingPeriodManager.ResetPlace) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth().padding(14.dp)) {
        Icon(
            if (place.isClear) Icons.Filled.CheckCircle else Icons.Filled.Error, contentDescription = null,
            tint = if (place.isClear) colors.success else colors.warning, modifier = Modifier.size(22.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(place.title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            if (!place.isClear) {
                Text(
                    when {
                        place.isSafe -> vs(R.string.vault56_reset_use_move, "Use Move from Safe Address in Timed Vault Details.")
                        place.isWaiting -> vs(R.string.vault56_reset_waiting, "A withdrawal is waiting. It leaves once its wait is over.")
                        else -> vs(R.string.vault56_reset_take_out, "Use Take Out on this vault.")
                    },
                    color = colors.textSecondary, fontSize = 13.sp,
                )
            }
        }
        Text(WaitingPeriodText.amount(place.sompi), color = if (place.isClear) colors.textSecondary else colors.textPrimary, fontSize = 15.sp)
    }
}

@Composable
private fun ResetPoint(icon: ImageVector, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
        Text(text, color = LocalAppColors.current.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

/** A SentTransaction is never shown for a vault action: its steps are. Kept so the import stays used where it is. */
@Suppress("unused")
private val noSent: SentTransaction? = null
