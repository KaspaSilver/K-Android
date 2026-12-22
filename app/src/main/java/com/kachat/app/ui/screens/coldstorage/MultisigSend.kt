package com.kachat.app.ui.screens.coldstorage

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.kachat.app.R
import com.kachat.app.services.MultisigException
import com.kachat.app.services.MultisigManager
import com.kachat.app.services.MultisigSpend
import com.kachat.app.services.MultisigWallet
import com.kachat.app.services.NameResolution
import com.kachat.app.services.NameServicesClient
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.FeeTier
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.KaspaKeypadAmountEntry
import com.kachat.app.ui.screens.QrScannerSheet
import com.kachat.app.ui.screens.SendRecipientCard
import com.kachat.app.ui.screens.SendReviewCard
import com.kachat.app.ui.screens.SendReviewParty
import com.kachat.app.ui.screens.SendStepChip
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SendStepScreen
import com.kachat.app.ui.screens.SendStepTransition
import com.kachat.app.ui.screens.SentTransaction
import com.kachat.app.ui.screens.SwipeUpToSendScreen
import com.kachat.app.ui.screens.feeTierLabel
import com.kachat.app.ui.screens.rememberDismissSystemKeyboard
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.KsptCodec
import com.kachat.app.util.MultisigPlace
import com.kachat.app.util.MultisigText
import com.kachat.app.util.MultisigTransaction
import com.kachat.app.util.MultisigTransactionException
import com.kachat.app.util.QrFrameChunker
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.rememberKaspaFiatAmountState
import com.kachat.app.viewmodels.KasPriceViewModel
import com.kachat.app.viewmodels.MultisigViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// MARK: - Sending

private enum class SendStep { RECIPIENT, AMOUNT, REVIEW }

/** A built transaction with who it was built for: what's typed can change while it's being made. */
private class BuiltSpend(val transaction: MultisigTransaction, val recipientName: String?, val replacesWaiting: Boolean)

/**
 * To, Amount, Review, as every send; Continue makes the request the KasSigners sign (iOS
 * `MultisigSendView`). [onBuilt] gets it once this screen is down.
 */
@Composable
internal fun MultisigSendView(
    walletId: String,
    /** The address it goes from; null for every one (iOS e36493c5). */
    place: MultisigPlace?,
    onDismiss: () -> Unit,
    onBuilt: (MultisigSpend) -> Unit,
    priceViewModel: KasPriceViewModel = hiltViewModel(),
) {
    val viewModel = hiltViewModel<MultisigViewModel>()
    val manager = viewModel.manager
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val somethingWentWrong = stringResource(R.string.kp_something_went_wrong_kc)
    val price by priceViewModel.currentPriceUsd.collectAsState()
    val currency by priceViewModel.currency.collectAsState()
    val wallets by manager.wallets.collectAsState()
    val balances by manager.balances.collectAsState()
    val label = wallets.firstOrNull { it.id == walletId }?.let { if (place == null) it.label else "${it.label} · ${it.name(place)}" }.orEmpty()
    // worked out again whenever the wallet's coins are
    val available = remember(balances, place) { if (place == null) balances[walletId] ?: 0L else manager.balance(place, walletId) }

    var step by remember { mutableStateOf(SendStep.RECIPIENT) }
    var input by remember { mutableStateOf("") }
    var resolved by remember { mutableStateOf<NameResolution?>(null) }
    var resolutions by remember { mutableStateOf<List<NameResolution>>(emptyList()) }
    var isResolving by remember { mutableStateOf(false) }
    var lookupError by remember { mutableStateOf<String?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var amountText by remember { mutableStateOf("") }
    val fiat = rememberKaspaFiatAmountState(onKasTextChange = { amountText = it })
    var maxJob by remember { mutableStateOf<Job?>(null) }
    var isEstimatingMax by remember { mutableStateOf(false) }
    /** The amount is all of it: worked out again when the fee speed changes (audit 2026-12-03 L4). */
    var usedMax by remember { mutableStateOf(false) }
    var maxFailed by remember { mutableStateOf(false) }
    var tier by remember { mutableStateOf(FeeTier.NORMAL) }
    var rate by remember { mutableLongStateOf(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM) }
    var buildJob by remember { mutableStateOf<Job?>(null) }
    var isBuilding by remember { mutableStateOf(false) }
    var built by remember { mutableStateOf<BuiltSpend?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var isKeeping by remember { mutableStateOf(false) }
    var kept by remember { mutableStateOf<MultisigSpend?>(null) }

    val typed = input.trim()
    val typedIsValid = remember(typed) { KaspaAddress.isValidOnActiveNetwork(typed) }
    val address = resolved?.address ?: typed.takeIf { typedIsValid }
    val sompi = KaspaUnit.sompiFromUserText(amountText)?.takeIf { it > 0L }
    // an Inheritance Vault's address whose date has passed, or a deleted vault's (iOS af4a0aff, `InheritanceManager.refusal`)
    val inheritanceRefusal: String? = remember(address, step) {
        address?.let { runCatching { com.kachat.app.services.covenants.inheritanceManager(context).refusal(it)?.message }.getOrNull() }
    }

    /** The network's rate is in: nothing is signed at the floor rate before it (iOS 1c54aa68, audit 2026-12-10-4 L5). */
    var rateQuoted by remember { mutableStateOf(false) }
    /** "Use a High Fee?" is up for the Review (iOS 1c54aa68, audit 2026-12-10-2 M1). */
    var askHighFee by remember { mutableStateOf(false) }
    LaunchedEffect(input) {
        resolved = null
        resolutions = emptyList()
        lookupError = null
        isResolving = false
        val name = input.trim()
        if (name.isEmpty() || !NameServicesClient.looksLikeName(name)) return@LaunchedEffect
        isResolving = true
        delay(300)
        val results = viewModel.resolveEverywhere(name)
        currentCoroutineContext().ensureActive()
        resolutions = results
        isResolving = false
        val found = NameServicesClient.primary(results, name)
        if (found?.address != null) resolved = found else lookupError = NameServicesClient.notFoundMessage(context, name, results)
    }

    fun stopMax() {
        maxJob?.cancel()
        maxJob = null
        isEstimatingMax = false
    }

    fun setMax() {
        val to = address ?: return
        stopMax()
        isEstimatingMax = true
        maxFailed = false
        maxJob = scope.launch {
            try {
                val most = manager.maxAmount(walletId, place, to, rate * tier.multiplier)
                currentCoroutineContext().ensureActive()
                fiat.setMaxSompi(most, price)
                usedMax = true
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                haptic(IosHaptic.ERROR)
                maxFailed = true
            }
            isEstimatingMax = false
        }
    }

    fun stopBuild() {
        buildJob?.cancel()
        buildJob = null
        isBuilding = false
        built = null
        problem = null
    }

    /** Makes the transaction from what's chosen now, all of it: a build started with anything else is let
     *  go and never shown (iOS 345a03c3, audit 2026-12-03 M2). */
    fun build() {
        val to = address ?: return
        val typedAmount = sompi ?: return
        stopBuild()
        isBuilding = true
        val speed = rate * tier.multiplier
        val name = resolved?.display
        val all = usedMax
        buildJob = scope.launch {
            try {
                var amount = typedAmount
                if (all) {
                    amount = manager.maxAmount(walletId, place, to, speed)
                    currentCoroutineContext().ensureActive()
                    if (amount <= 0L) throw MultisigException(MultisigManager.Failure.NOT_ENOUGH)
                    fiat.setMaxSompi(amount, price)
                }
                val made = manager.build(walletId, place, to, amount, speed)
                val replaces = withContext(Dispatchers.Default) { manager.replacesWaiting(made, walletId) }
                currentCoroutineContext().ensureActive()
                built = BuiltSpend(made, name, replaces)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                problem = UserFacingError.message(e, somethingWentWrong)
            }
            isBuilding = false
        }
    }

    LaunchedEffect(Unit) {
        val quoted = viewModel.quotedFeeRate()
        val changed = quoted != rate
        rate = quoted
        rateQuoted = true
        // a spend built at the floor before the quote came is built again at the quote (audit 2026-12-10-4 L5)
        if (changed && step == SendStep.REVIEW) build()
    }

    /** Saves the built transaction as a spend waiting for signatures and hands it to the signing screen. */
    fun keepBuilt(close: () -> Unit) {
        val now = built
        if (now != null && !isKeeping) {
            isKeeping = true
            scope.launch {
                try {
                    kept = withContext(Dispatchers.Default) { manager.keep(now.transaction, walletId, now.recipientName) }
                    haptic(IosHaptic.SUCCESS)
                    close()
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    problem = UserFacingError.message(e, somethingWentWrong)
                    isKeeping = false
                }
            }
        }
    }

    IosFullSheet(
        onDismissed = {
            onDismiss()
            kept?.let(onBuilt)
            kept = null
        },
        swipeToDismiss = true,
    ) { close ->
        val dismissKeyboard = rememberDismissSystemKeyboard()
        fun go(next: SendStep) {
            dismissKeyboard()
            step = next
        }
        val backToAmount: () -> Unit = {
            if (!isKeeping) {
                stopBuild()
                go(SendStep.AMOUNT)
            }
        }
        val backToRecipient: () -> Unit = {
            stopMax()
            go(SendStep.RECIPIENT)
        }
        BackHandler {
            when (step) {
                SendStep.RECIPIENT -> close()
                SendStep.AMOUNT -> backToRecipient()
                SendStep.REVIEW -> backToAmount()
            }
        }
        val title = stringResource(R.string.mview345_send_from_multisig)
        val colors = LocalAppColors.current
        com.kachat.app.ui.components.HighFeeQuestion(
            isPresented = askHighFee,
            note = stringResource(R.string.send_fee_much_more),
            onDone = { askHighFee = false },
            onUse = { keepBuilt(close) },
        )
        SendStepTransition(step, order = { it.ordinal }, modifier = Modifier.fillMaxSize()) { shown ->
            when (shown) {
                SendStep.RECIPIENT -> SendStepScreen(
                    title = title,
                    onCancel = close,
                    canContinue = address != null && !isResolving && inheritanceRefusal == null,
                    onContinue = { go(SendStep.AMOUNT) },
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(top = 12.dp, bottom = 24.dp),
                    ) {
                        SendStepQuestion(stringResource(R.string.kp_who_are_you_sending_to_2a7f1))
                        SendRecipientCard(
                            input = input,
                            onInputChange = { input = it },
                            isResolving = isResolving,
                            resolvedAddress = resolved?.address,
                            resolvedName = resolved?.display,
                            lookupError = inheritanceRefusal ?: lookupError,
                            isValidAddress = typedIsValid,
                            onScan = { scanning = true },
                            nameResolutions = resolutions,
                            selectedTld = resolved?.tld,
                            onSelectResolution = { if (it.address != null) resolved = it },
                            focusOnAppear = true,
                        )
                    }
                }

                SendStep.AMOUNT -> {
                    val tooMuch = (sompi ?: 0L) > available
                    SendStepScreen(
                        title = title,
                        onBack = backToRecipient,
                        onCancel = close,
                        continueTitle = stringResource(R.string.kp_review_e29a7),
                        canContinue = address != null && sompi != null && !tooMuch && !isEstimatingMax,
                        onContinue = {
                            go(SendStep.REVIEW)
                            build()
                        },
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 4.dp),
                        ) {
                            SendStepChip(label = stringResource(R.string.to), value = resolved?.display ?: address.orEmpty(), isAddress = resolved == null)
                            SendStepChip(label = stringResource(R.string.from), value = label)
                        }
                        KaspaKeypadAmountEntry(
                            fiatAmountState = fiat,
                            priceInCurrency = price,
                            currencyCode = currency,
                            onMax = { setMax() },
                            isEstimatingMax = isEstimatingMax,
                            maxEnabled = address != null,
                            footnote = when {
                                maxFailed -> stringResource(R.string.mview345_max_failed)
                                tooMuch -> stringResource(R.string.kp_this_is_more_than_the_address_7676b)
                                else -> KaspaUnit.label(stringResource(R.string.send_available, KaspaUnit.plain(available)))
                            },
                            footnoteIsError = tooMuch || maxFailed,
                            onKeyTyped = {
                                stopMax()
                                usedMax = false
                                maxFailed = false
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                SendStep.REVIEW -> SendStepScreen(
                    title = stringResource(R.string.kp_review_e29a7),
                    onBack = backToAmount,
                    onCancel = close,
                    continueTitle = stringResource(if (isBuilding) R.string.token_building_transaction else R.string.kp_sign_with_kassigner_034f5),
                    canContinue = built != null && !isBuilding && !isKeeping && rateQuoted,
                    onContinue = {
                        // a fee past 1 KAS asks first: every KasSigner would sign it (iOS 1c54aa68, audit 2026-12-10-2 M1)
                        if ((built?.transaction?.fee ?: 0L) > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI) askHighFee = true
                        else keepBuilt(close)
                    },
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                    ) {
                        val now = built
                        if (now != null) {
                            MultisigSummary(now.transaction, walletLabel = label, recipientName = now.recipientName)
                            // an Inheritance Vault address's own date (iOS af4a0aff `depositNote`)
                            remember(now) {
                                now.transaction.payments.asSequence().mapNotNull { payment ->
                                    runCatching { com.kachat.app.services.covenants.inheritanceManager(context).depositNote(payment.address) }.getOrNull()
                                }.firstOrNull()
                            }?.let { Text(it, color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.fillMaxWidth()) }
                            if (now.replacesWaiting) {
                                MultisigNote(stringResource(R.string.mview345_uses_waiting), Icons.Filled.Warning, iconColor = colors.warning, textColor = colors.warning)
                            }
                        } else if (problem == null) {
                            Box(Modifier.padding(vertical = 60.dp)) { com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary) }
                        }
                        problem?.let { Text(it, color = colors.danger, fontSize = 15.sp, textAlign = TextAlign.Center) }
                        ColdSegmentedPicker(
                            titles = FeeTier.entries.map { feeTierLabel(it) },
                            selected = tier.ordinal,
                            onSelect = { index ->
                                val next = FeeTier.entries[index]
                                if (next != tier && !isKeeping) {
                                    tier = next
                                    build()
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (scanning) {
        QrScannerSheet(onScanned = { code -> input = KaspaAddress.fromScanned(code) }, onDismiss = { scanning = false })
    }
}

// MARK: - What it does

/** What a multisig transaction does: worked out from the transaction itself, never from what was typed. */
@Composable
private fun MultisigSummary(transaction: MultisigTransaction, walletLabel: String, recipientName: String?) {
    val colors = LocalAppColors.current
    val payments = transaction.payments
    val sent = MultisigTransaction.sum(payments) { it.amount }
    Column(
        Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                stringResource(if (payments.isEmpty()) R.string.mview345_moving_inside else R.string.kp_you_re_sending_e8358),
                color = colors.textSecondary,
                fontSize = 15.sp,
            )
            KachatFitText(
                kas(if (payments.isEmpty()) transaction.totalOut else sent),
                color = colors.textPrimary,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = IosRoundedFontFamily,
                minScale = 0.5f,
            )
        }
        SendReviewCard {
            payments.forEachIndexed { index, payment ->
                SendReviewParty(
                    label = stringResource(R.string.to),
                    address = payment.address,
                    name = if (index == 0) recipientName else null,
                    isRecipient = true,
                )
                if (payments.size > 1) SummaryLine(stringResource(R.string.mview345_amount), payment.amount)
                HorizontalDivider(color = colors.divider)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.from), color = colors.textSecondary, fontSize = 15.sp)
                Text(
                    walletLabel,
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f),
                )
                MultisigPolicyTag(transaction.group)
            }
            if (transaction.change > 0L) {
                HorizontalDivider(color = colors.divider)
                SummaryLine(stringResource(R.string.mview345_change_back), transaction.change)
            }
            HorizontalDivider(color = colors.divider)
            SummaryLine(stringResource(R.string.network_fee), transaction.fee)
            // someone else's request can ask for any fee
            if (transaction.fee > HIGH_FEE_SOMPI) {
                MultisigNote(
                    stringResource(R.string.mview345_high_fee),
                    Icons.Filled.Warning,
                    iconColor = colors.warning,
                    textColor = colors.warning,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (payments.isNotEmpty()) {
                HorizontalDivider(color = colors.divider)
                SummaryLine(stringResource(R.string.total), com.kachat.app.util.UtxoMath.add(sent, transaction.fee), bold = true)
            }
        }
    }
}

/** 1 KAS: no honest fee comes near it. */
private const val HIGH_FEE_SOMPI = 100_000_000L

private fun kas(sompi: Long): String = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"

@Composable
private fun SummaryLine(title: String, sompi: Long, bold: Boolean = false) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f).alignByBaseline())
        Text(
            kas(sompi),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            style = TextStyle(fontFeatureSettings = "tnum"),
            modifier = Modifier.alignByBaseline(),
        )
    }
}

// MARK: - Collecting signatures

/** A waiting spend with its transaction, read from the same bytes. */
private class ShownSpend(val spend: MultisigSpend, val transaction: MultisigTransaction)

/**
 * One spend, from its first signature to the network (iOS `MultisigSignView`). Each KasSigner scans the
 * code, signs, and K reads its answer; the next one sees a code with that signature in it. With enough of
 * them, swipe up to send.
 */
@Composable
fun MultisigSignView(spendId: String, walletId: String, onDismiss: () -> Unit) {
    val viewModel = hiltViewModel<MultisigViewModel>()
    val manager = viewModel.manager
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val clipboard = LocalClipboardManager.current
    val somethingWentWrong = stringResource(R.string.kp_something_went_wrong_kc)
    val wallets by manager.wallets.collectAsState()
    val spends by manager.spends.collectAsState()
    val sendingNow by viewModel.sending.collectAsState()
    val explorer by viewModel.kaspaExplorer.collectAsState()
    val wallet = wallets.firstOrNull { it.id == walletId }
    val spend = spends.firstOrNull { it.id == spendId }

    var live by remember(spendId) { mutableStateOf<ShownSpend?>(null) }
    /** It has been looked for: none of it means it's gone. */
    var isRead by remember(spendId) { mutableStateOf(false) }
    /** The transaction as it was when it went out: the spend leaves the list then. */
    var finished by remember(spendId) { mutableStateOf<ShownSpend?>(null) }
    var isSending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    var outcomeUnknown by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf<SentTransaction?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var confirmsDelete by remember { mutableStateOf(false) }
    /** Another signer added the last signature and sent it. */
    var sentElsewhere by remember { mutableStateOf(false) }

    LaunchedEffect(spendId, spend, wallet?.group) {
        live = withContext(Dispatchers.Default) {
            // the signed-in account's, loaded if it just changed
            if (manager.wallet(walletId) == null) null
            else manager.spends.value.firstOrNull { it.id == spendId }?.let { now -> manager.transaction(now)?.let { ShownSpend(now, it) } }
        }
        isRead = true
    }
    val shown = finished ?: live

    /** A KasSigner's reply, scanned or pasted. */
    fun take(kspt: ByteArray?) {
        if (finished != null) return
        scope.launch {
            try {
                viewModel.addSignatures(spendId) { held ->
                    if (kspt == null) throw MultisigTransactionException(MultisigTransaction.Failure.NOT_A_REQUEST)
                    MultisigTransaction.read(kspt, held.group)
                }
                haptic(IosHaptic.SUCCESS)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                haptic(IosHaptic.ERROR)
                problem = UserFacingError.message(e, somethingWentWrong)
            }
        }
    }

    fun send(now: ShownSpend) {
        if (isSending || sent != null) return
        isSending = true
        sendError = null
        outcomeUnknown = false
        finished = now
        // goes on if this screen closes, and only once (`MultisigSpendWork.send`)
        scope.launch {
            try {
                sent = SentTransaction(txId = viewModel.send(now.spend))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                outcomeUnknown = e is SendOutcomeUnknownException
                sendError = UserFacingError.message(e, somethingWentWrong)
                finished = null
            }
            isSending = false
        }
    }

    IosFullSheet(onDismissed = onDismiss, swipeToDismiss = !isSending) { close ->
        BackHandler { if (!isSending) close() }
        LaunchedEffect(isRead, shown == null, sentElsewhere) { if (isRead && shown == null && !sentElsewhere) close() }
        val lifecycleOwner = LocalLifecycleOwner.current
        LaunchedEffect(spendId, walletId) {
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    // on the foreground beat, with the other polls (iOS 1c54aa68, audit 2026-12-10 L3)
                    com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 5_000L)
                    // someone else may add the last signature and send it
                    val now = live
                    if (now == null || finished != null || isSending || spendId in viewModel.sending.value) continue
                    val fate = withContext(Dispatchers.Default) { manager.fate(now.transaction) }
                    if (fate == MultisigManager.Fate.SENT && finished == null && spendId !in viewModel.sending.value) sentElsewhere = true
                }
            }
        }
        if (shown != null) {
            val label by produceState(wallet?.label.orEmpty(), shown.transaction, wallet) {
                value = withContext(Dispatchers.Default) { manager.sourceName(shown.transaction, walletId) }
            }
            if (shown.transaction.isComplete) {
                val payments = shown.transaction.payments
                val colors = LocalAppColors.current
                val busy = isSending || spendId in sendingNow
                SwipeUpToSendScreen(
                    screenTitle = stringResource(R.string.mview345_send_from_multisig),
                    onCancel = { confirmsDelete = true },
                    onBack = close,
                    title = stringResource(R.string.swipe_up_to_send),
                    isBusy = busy,
                    isEnabled = !busy && sent == null,
                    amountSompi = if (payments.isEmpty()) null else MultisigTransaction.sum(payments) { it.amount },
                    recipient = shown.spend.recipientName ?: payments.firstOrNull()?.address,
                    sent = sent,
                    failureMessage = sendError,
                    outcomeUnknown = outcomeUnknown,
                    explorer = explorer,
                    onDone = close,
                    action = { send(shown) },
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .padding(top = 8.dp)
                                .clip(CircleShape)
                                .background(colors.success.copy(alpha = 0.12f))
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Filled.Verified, contentDescription = null, tint = colors.success, modifier = Modifier.size(17.dp))
                            Text(MultisigText.progress(shown.transaction), color = colors.success, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        MultisigSummary(shown.transaction, walletLabel = label, recipientName = shown.spend.recipientName)
                        Text(
                            stringResource(R.string.mview345_signed_by_all),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                MultisigCollectScreen(
                    wallet = wallet,
                    shown = shown,
                    label = label,
                    // Back keeps it, waiting on the wallet's screen; Delete asks first
                    onBack = close,
                    onCancel = { confirmsDelete = true },
                    onScan = { scanning = true },
                    onPaste = { take(MultisigText.kspt(clipboard.getText()?.text.orEmpty())) },
                )
            }
        }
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
    PanelQuestion(
        if (sentElsewhere) PanelMenu.Question(stringResource(R.string.msig345_already_sent), stringResource(R.string.msigbb_already_sent_note)) else null,
        listOf(
            FloatingActionItem(stringResource(R.string.ok), Icons.Filled.Check) {
                // the list without it closes the screen
                val now = live?.transaction
                scope.launch { if (now != null) withContext(Dispatchers.Default) { manager.drop(now, walletId) } }
            },
        ),
        onDone = { sentElsewhere = false },
    )
    PanelQuestion(
        if (confirmsDelete) PanelMenu.Question(stringResource(R.string.mview345_delete_title), stringResource(R.string.mview345_delete_message)) else null,
        listOf(
            FloatingActionItem(stringResource(R.string.delete), Icons.Filled.DeleteOutline, isDestructive = true) {
                // the list without it closes the screen
                if (!isSending) live?.let { manager.delete(it.spend) }
            },
            FloatingActionItem(stringResource(R.string.kn_keep), Icons.Filled.MoveToInbox),
        ),
        onDone = { confirmsDelete = false },
    )
}

/** The code the next KasSigner scans, who has signed, and the ways to reach a cosigner somewhere else. */
@Composable
private fun MultisigCollectScreen(
    wallet: MultisigWallet?,
    shown: ShownSpend,
    /** The wallet, or its one address that pays. */
    label: String,
    onBack: () -> Unit,
    onCancel: () -> Unit,
    onScan: () -> Unit,
    onPaste: () -> Unit,
) {
    val colors = LocalAppColors.current
    val signers = shown.transaction.signers
    val isAllMine = wallet?.isAllMine == true
    val frames = remember(shown.spend.ksptBase64) { QrFrameChunker.V11.display(shown.spend.kspt, QrFrameChunker.V11.FORMAT_KSPT) }
    SendStepScreen(
        title = stringResource(R.string.kp_sign_with_kassigner_034f5),
        onBack = onBack,
        onCancel = onCancel,
        continueTitle = stringResource(R.string.scan_signed_transaction),
        canContinue = true,
        onContinue = onScan,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Column(
                modifier = Modifier.padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(MultisigText.progress(shown.transaction), color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(shown.transaction.group.required) { index ->
                        Box(
                            Modifier
                                .size(width = 44.dp, height = 6.dp)
                                .clip(CircleShape)
                                .background(if (index < signers.size) KaspaTeal else colors.textSecondary.copy(alpha = 0.3f)),
                        )
                    }
                }
            }
            AnimatedQrDisplay(frames = frames, frameDelayMs = QrFrameChunker.V11.FRAME_MS, displaySize = 270.dp)
            MultisigSteps(
                stringResource(
                    when {
                        signers.isEmpty() -> R.string.msigbb_sign_first
                        isAllMine -> R.string.msigbb_sign_next_seed
                        else -> R.string.msigbb_sign_next_signer
                    }
                ),
                stringResource(R.string.msigbb_sign_check),
                stringResource(R.string.msigbb_sign_scan_back),
            )
            MultisigNote(stringResource(R.string.msigbb_no_descriptor_note))
            if (wallet != null) CosignerList(wallet, signers)
            if (!isAllMine) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.msigbb_signers_elsewhere), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.msigbb_signers_elsewhere_note), color = colors.textSecondary, fontSize = 13.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        MultisigCopyButton(
                            stringResource(if (signers.isEmpty()) R.string.msigbb_copy_transaction else R.string.msigbb_copy_with_signatures),
                            // "1 of 2 signatures" is in the text
                            remember(shown) { MultisigText.request(shown.spend.kspt, signers.size, shown.transaction.group) },
                            Modifier.weight(1f),
                            filled = true,
                        )
                        MultisigWideButton(
                            stringResource(R.string.mview345_paste_reply), Icons.Filled.ContentPaste, Modifier.weight(1f), filled = false, onClick = onPaste,
                        )
                    }
                }
            }
            MultisigSummary(shown.transaction, walletLabel = label, recipientName = shown.spend.recipientName)
            Text(stringResource(R.string.mview345_can_leave), color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
    }
}

/** Who has signed. */
@Composable
private fun CosignerList(wallet: MultisigWallet, signers: Set<Int>) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (position in 0 until wallet.group.total) {
            val hasSigned = position in signers
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    if (hasSigned) Icons.Filled.Verified else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (hasSigned) colors.success else colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    wallet.cosignerName(position),
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (hasSigned) {
                    Text(stringResource(R.string.mview345_signed), color = colors.success, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                } else {
                    Text(stringResource(R.string.mview345_not_signed), color = colors.textSecondary, fontSize = 12.sp)
                }
            }
        }
    }
}
