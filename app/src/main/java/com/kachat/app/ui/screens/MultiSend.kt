package com.kachat.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.MultiSendPlan
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay

/**
 * Send Kaspa's From (iOS 47463893 `fromStep`, owner 2026-12-17): "Where are you sending from?", one list of the
 * addresses holding Kaspa, no pills ([OwnAddressList] `isOneList`). Where [allowsSeveral], several can be ticked to
 * spend from them all in one transaction (Multi Send, iOS 01fb2214): nothing is ticked to start with, as a second tap
 * would spend from both and link them, unless only one holds any. A gift, a request and a fixed recipient take one. A
 * quantum-protected address being paid isn't in the list (it can't pay itself).
 */
@Composable
fun SendFromListContent(
    source: SendSource,
    onSourceChange: (SendSource) -> Unit,
    allowsSeveral: Boolean,
    picks: List<SendSource>,
    onPicksChange: (List<SendSource>) -> Unit,
    /** Ticked or unticked by hand: nothing is ticked for them after that. */
    wasTicked: Boolean,
    onTicked: () -> Unit,
    recipient: String?,
    /** Kaspa for one of the account's vaults: the Chatting Address isn't offered (iOS 0c5a227d `excludesChatting`). */
    excludeChatting: Boolean = false,
    walletViewModel: WalletViewModel,
    balanceFailed: Boolean,
    onRetryBalance: (() -> Unit)?,
    header: @Composable () -> Unit = {},
    compact: Boolean = false,
) {
    val colors = LocalAppColors.current
    val chattingAddress by walletViewModel.address.collectAsState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compact) 16.dp else 20.dp)
            .padding(top = if (compact) 6.dp else 12.dp, bottom = if (compact) 16.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 14.dp),
    ) {
        header()
        if (compact) {
            Text(stringResource(R.string.send_step_where_from), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        } else {
            SendStepQuestion(stringResource(R.string.send_step_where_from))
        }
        Text(
            stringResource(if (allowsSeveral) R.string.w56_pick_several_note else R.string.send_step_pick_from),
            color = colors.textSecondary,
            fontSize = 13.sp,
        )
        // a failed read says so, with a retry (iOS 1c54aa68, audit 2026-12-10-4 L5)
        if (balanceFailed && onRetryBalance != null && (!allowsSeveral || picks.isNotEmpty())) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.a7db734_no_node_answered), color = colors.warning, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.retry),
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onRetryBalance),
                )
            }
        }
        if (allowsSeveral) {
            OwnAddressList(
                selected = null,
                walletViewModel = walletViewModel,
                onPick = {},
                onlyFunded = true,
                excludeChatting = excludeChatting,
                isOneList = true,
                recipient = recipient,
                picks = picks,
                onPicksChange = {
                    onTicked()
                    onPicksChange(it)
                },
                onLoaded = { pickable, isSure ->
                    // one that's empty now isn't in the list any more, so it can't stay ticked (iOS audit 2026-12-17 M4)
                    val pickableAddresses = pickable.mapNotNull { it.address(chattingAddress)?.lowercase() }.toSet()
                    val kept = if (isSure) picks.filter { it.address(chattingAddress)?.lowercase() in pickableAddresses } else picks
                    if (kept != picks) onPicksChange(kept)
                    // nothing ticked to start with: a second tap would spend from both. Only one holds any: it is. By what
                    // the nodes say now, never the list kept from before (iOS audit 2026-12-17 M1)
                    if (kept.isEmpty() && !wasTicked && isSure && pickable.size == 1) onPicksChange(pickable)
                },
            )
        } else {
            OwnAddressList(
                selected = if (excludeChatting && source == SendSource.Chatting) null else source.address(chattingAddress),
                walletViewModel = walletViewModel,
                onPick = onSourceChange,
                onlyFunded = true,
                excludeChatting = excludeChatting,
                isOneList = true,
                recipient = recipient,
            )
        }
    }
}

/** What the picked addresses hold together, read once the taps stop (iOS `.task(id: sourceKey)`'s Multi Send branch):
 *  the amount's Available and its check. */
@Composable
fun rememberMultiSendBalance(picks: List<SendSource>, enabled: Boolean, walletViewModel: WalletViewModel): SendSourceBalance {
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember(picks, attempt) { mutableStateOf(false) }
    val balance by produceState<Long?>(initialValue = null, picks, enabled, attempt) {
        value = null
        failed = false
        if (!enabled || picks.isEmpty()) return@produceState
        // taps on the list come fast: one read once they stop
        delay(300)
        val read = walletViewModel.multiSendBalance(picks)
        value = read
        failed = read == null
    }
    return SendSourceBalance(balance, failed) { attempt += 1 }
}

/**
 * A Multi Send's Review (iOS 01fb2214 `multiReviewFrom`): every address it spends from, with what leaves it on a line of
 * its own (the fee included: they add up to Total), then what happens to the rest. Before the plan is in, From and a
 * spinner, or what it's from when the fee couldn't be worked out.
 */
@Composable
fun MultiSendReviewFrom(
    plan: MultiSendPlan?,
    picks: List<SendSource>,
    chattingAddress: String?,
    feeFailed: Boolean,
    sourceName: String,
) {
    val colors = LocalAppColors.current
    val fromLabel = stringResource(R.string.from)
    val chattingTitle = stringResource(com.kachat.app.services.WalletOnly.word(R.string.chatting_address))
    /** What one of the picked addresses is called. */
    fun pickTitle(address: String): String =
        (picks.firstOrNull { it.address(chattingAddress).equals(address, ignoreCase = true) } as? SendSource.Spending)?.label ?: chattingTitle
    if (plan == null) {
        SendReviewRow(fromLabel) {
            if (feeFailed) SendReviewValue(sourceName)
            else com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(18.dp), color = colors.textSecondary, strokeWidth = 2.dp)
        }
        return
    }
    val leaving = plan.leaving
    leaving.forEach { (address, sompi) ->
        // what leaves it on a line of its own: beside the address, a long amount squeezed that into six lines (iOS 2026-12-17)
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SendReviewParty(label = fromLabel, address = address, fallbackName = pickTitle(address))
            KachatFitText(
                "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}",
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                minScale = 0.7f,
            )
        }
    }
    val owner = plan.changeOwner
    if (plan.changeGoesToFresh && owner != null) {
        MultiSendNote(stringResource(R.string.w56_other_moves_fresh, "${KaspaUnit.plain(plan.change)} ${KaspaUnit.symbol}", pickTitle(owner)))
    }
    val idle = picks.size - leaving.size
    if (idle > 0) MultiSendNote(stringResource(R.string.w56_idle_picked, idle))
}

@Composable
private fun MultiSendNote(text: String) {
    Text(text, color = LocalAppColors.current.textSecondary, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
}

/**
 * Send Kaspa's To > Your Other Addresses (iOS 47463893 `ownChoices`, owner 2026-12-17): the account's addresses holding
 * Kaspa, the most first, a quantum one saying whether it's still protected, then Fresh Address, a quantum one reserved for
 * this. Never the address it's sent from when that's fixed ([fixedFrom]); the Chatting Address only then, being what a
 * send leaves from otherwise.
 */
@Composable
fun ownAddressChoices(
    entries: List<com.kachat.app.services.WalletService.SpendingAddressEntry>,
    fixedFrom: String?,
    chattingAddress: String?,
    chattingSompi: Long?,
    isQuantumSpent: (String) -> Boolean,
    onPick: (address: String, name: String) -> Unit,
    onFresh: () -> Unit,
): List<FloatingActionItem> {
    val chattingName = stringResource(com.kachat.app.services.WalletOnly.word(R.string.chatting_address))
    val protectedText = stringResource(R.string.addrcard_quantum_protected)
    val exposedText = stringResource(R.string.addrcard_not_quantum_protected)
    val freshName = stringResource(R.string.w56_fresh_address)
    fun held(sompi: Long) = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"
    val fixed = fixedFrom?.lowercase()
    val items = ArrayList<FloatingActionItem>()
    if (fixed != null && chattingAddress != null && chattingAddress.lowercase() != fixed && (chattingSompi ?: 0L) > 0L) {
        items += FloatingActionItem(chattingName, com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight, hint = held(chattingSompi ?: 0L), showsHint = true) {
            onPick(chattingAddress, chattingName)
        }
    }
    entries.filter { it.balanceSompi > 0L && it.address.lowercase() != fixed }.sortedByDescending { it.balanceSompi }.forEach { entry ->
        // a quantum one that has sent has its key on chain: said here, as every address list does
        val exposed = entry.isQuantum && isQuantumSpent(entry.address)
        // its own line: the two never fit on one
        val tag = if (!entry.isQuantum) "" else "\n" + if (exposed) exposedText else protectedText
        items += FloatingActionItem(
            entry.displayLabel,
            // iOS: wallet.pass, shield.slash, shield.fill
            if (!entry.isQuantum) com.kachat.app.ui.theme.IosSymbols.WalletPass else if (exposed) com.kachat.app.ui.theme.IosSymbols.ShieldSlash
            else Icons.Filled.Shield,
            hint = held(entry.balanceSompi) + tag,
            showsHint = true,
        ) { onPick(entry.address, entry.displayLabel) }
    }
    items += FloatingActionItem(freshName, Icons.Filled.Add, hint = protectedText, startsGroup = items.isNotEmpty(), showsHint = true) { onFresh() }
    return items
}

/** The To step's own addresses, the saved balances at once, then the node's (iOS 47463893 `.task`). */
@Composable
fun rememberOwnAddressEntries(walletViewModel: WalletViewModel): List<com.kachat.app.services.WalletService.SpendingAddressEntry> {
    val entries by walletViewModel.manageAddresses.collectAsState()
    LaunchedEffect(Unit) {
        if (RecentAddressListLoad.isFresh(walletViewModel.address.value) && entries.isNotEmpty()) return@LaunchedEffect
        runCatching { walletViewModel.loadManageAddressesAndAwait() }
        RecentAddressListLoad.loaded(walletViewModel.address.value)
    }
    return entries
}
