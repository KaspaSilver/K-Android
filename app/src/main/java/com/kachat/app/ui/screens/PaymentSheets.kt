package com.kachat.app.ui.screens

import androidx.compose.foundation.layout.statusBars

import androidx.compose.foundation.layout.navigationBarsPadding

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.activity.compose.BackHandler
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.models.MessageEntity
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.viewmodels.WalletViewModel
import java.text.DateFormat
import java.util.Date

/** Longest memo a payment carries. It rides encrypted in the payment payload and shows in the
 *  payment bubble, so it stays note-sized (iOS `maxPaymentMemoLength`, 8d208b2). */
const val MAX_PAYMENT_MEMO_LENGTH = 140

/** 0.10000001 KAS - the network dust limit below which a payment may be refused. */
private const val DUST_LIMIT_SOMPI = 10_000_001L

/**
 * "Send KAS" (iOS bc3e1ff3 `ChatDetailView.paymentSheet`): the Send Kaspa steps, from KaPay's
 * shared send pieces. The recipient is this chat, so there is no To step: From comes first
 * (Chatting Address or Choose an Address, the list on the screen, with a "To <name>" chip above
 * the question), then Amount on the app's own keypad (KAS or your currency, Max) with the To and
 * From chips, then the Review: "You're sending", a To / From / Total card, the encrypted memo
 * (it rides in the payment, so a Max amount is worked out again when it changes), the
 * empty-chatting-address warning, the fee card (speed, coin control, and Edit, which opens the fee
 * editor) and the dust warning - and the swipe-up send screen Send Kaspa uses (iOS 7abc06e, from
 * KaChat Wallet): swipe the bar about a third of the way up to send, so a payment can't go out on a stray
 * touch. The screen then runs the BlockDAG while it goes out and shows Sent ([sent]), or Failed
 * with Try Again. An amount under the dust limit is warned about on the Review, not asked again:
 * the swipe is deliberate.
 * It replaced the composer's payment mode; every way into a payment (the "+" sheet's Pay in
 * Kaspa, "Pay in Kaspa" from a group's sender sheet) opens it.
 *
 * The amount itself lives in the view model ([onAmountKasChange] feeds `setPaymentAmount`), so
 * the fee preview prices exactly what is typed; [amountSompi] is that amount read back.
 */
@Composable
fun SendKasSheet(
    recipientName: String,
    /** The name you gave the recipient in this chat, if any: shown on Review as is; any other
     *  name that reads as a username waits for the registry (iOS f5def5c8 `SendReviewParty`). */
    recipientSavedName: String? = null,
    /** The sheet's heading: "Send KAS" in a chat. */
    title: String = KaspaUnit.label(stringResource(R.string.send_kas_title)),
    amountSompi: Long,
    onAmountKasChange: (String) -> Unit,
    priceInCurrency: Double?,
    currencyCode: String,
    note: String,
    onNoteChange: (String) -> Unit,
    /** Where the payment comes from (the From step). The screen owns it, as it owns the send. */
    source: SendSource,
    onSourceChange: (SendSource) -> Unit,
    /** The From address's balance (the amount's Available and its check), null while it loads. */
    sourceBalanceSompi: Long?,
    /** The From balance couldn't be read: Try Again and "No Kaspa node answered" on the From step (iOS 1c54aa68
     *  ChatDetailView, audit 2026-12-10-4 L5); null where it isn't said (a KaPost tip, as on iPhone). */
    onRetrySourceBalance: (() -> Unit)? = null,
    sourceBalanceFailed: Boolean = false,
    /** The From address itself, for the Review. */
    sourceAddress: String?,
    walletViewModel: WalletViewModel,
    /** Who it goes to, for the Review's To row with their picture and full address (iOS
     *  46bde0ad `SendReviewParty`, owner 2026-12-01). Null keeps the name-only row. */
    recipientAddress: String? = null,
    /** A warning on the Review (iOS 710fdc0, IOS-086): a chat payment From a spending address
     *  while the chatting address is empty, which can't tell the payee about it yet. */
    fromWarning: String? = null,
    /** A note on the Review (iOS 83806b3d): a chat payment From a spending address, whose chat
     *  notice the chatting address pays for as its own transaction - what that costs. */
    fromNote: String? = null,
    /** The most this payment can be, in sompi - fee-aware, from the funds it actually spends - and
     *  whether that is only what one transaction's largest coins can carry (iOS d23e6f7a
     *  `cappedAtInputLimit`). Exact: never through a Double, which is off by a sompi at large
     *  balances (iOS 83806b3d `setMaxSompi`). */
    maxSompi: () -> Pair<Long, Boolean>,
    /** Changes whenever the fee Max leaves room for may have changed (the speed, a custom fee,
     *  the extra the send will pay, From, the memo). While the amount is still what Max filled
     *  in, Max is worked out again, so a change after Max cannot push the payment past the
     *  balance. */
    maxRefreshKey: Any? = null,
    /** The shared fee card (SendFeeControls) on the Review: Network Fee with Edit (the argument,
     *  which opens the fee editor), Normal / Fast / Priority, and Coin Control on the address
     *  this payment comes from (iOS 62c2773). The screen owns its state, as it owns the send. */
    feeControls: @Composable (onEditFee: () -> Unit) -> Unit,
    /** The network's fee for this payment (the fee editor's minimum) and the total with the
     *  speed's or a custom extra; null while unknown. */
    baseFeeSompi: Long?,
    totalFeeSompi: Long?,
    /** The fee editor's Confirm: the whole fee typed, in sompi. */
    onFeeTyped: (Long) -> Unit,
    error: String?,
    /** [error] is a payment that may have gone (its answer was lost): Not confirmed, no Try Again. */
    errorOutcomeUnknown: Boolean = false,
    /** Why the fee couldn't be worked out: shown under the fee with Try Again ([onRetryFee]), and
     *  the swipe waits (iOS d23e6f7a `paymentFeeError`). */
    feeError: String? = null,
    onRetryFee: () -> Unit = {},
    isSending: Boolean,
    /** Set once the payment went out: the swipe-up screen shows it until Done. */
    sent: SentTransaction?,
    explorer: KaspaExplorer,
    onSend: () -> Unit,
    onDismiss: () -> Unit,
    /** A 1:1 chat's Send KAS (iOS 7d3fc478 `stagePayment`, owner 2026-12-08): Review doesn't open a review here, it
     *  stages the payment in the chat's composer as a card (the text typed with it its memo, its fee in the fee pill),
     *  and this closes. Null: the swipe-up Review, as before (a Message Requests chat, which has no composer). */
    onStage: (() -> Unit)? = null,
    /** Opened from a staged payment's fee pill (iOS 7d3fc478 `openStagedFeeOptions`): its speeds and Edit only, Done
     *  closes. */
    startAtFeeOptions: Boolean = false,
    /** A 1:1 chat's Send KAS where the keyboard would be (iOS 7d3fc478 `paymentPanel`, owner 2026-12-08): the slim steps
     *  ([SendStepScreen]'s `compact`), drawn here for the chat's panel under its composer, not in a sheet of their own;
     *  [onDismiss] closes the panel. */
    inPanel: Boolean = false,
) {
    // What Max last wrote (as KAS text); dropped as soon as the amount is edited away from it.
    var maxFilledKasText by remember { mutableStateOf<String?>(null) }
    // That Max was what one transaction can carry: the Review says why while the amount is still it.
    var maxCapped by remember { mutableStateOf(false) }
    val fiatAmountState = com.kachat.app.util.rememberKaspaFiatAmountState(onKasTextChange = { text ->
        if (text != maxFilledKasText) maxFilledKasText = null
        onAmountKasChange(text)
    })
    val applyMax: () -> Unit = {
        val (sompi, capped) = maxSompi()
        // The fee eats the balance: the amount stays as it is (iOS setPaymentMax's failure).
        if (sompi > 0L) {
            val exact = KaspaUnit.plain(sompi)
            maxFilledKasText = exact
            maxCapped = capped
            fiatAmountState.setExactKas(exact, priceInCurrency)
        }
    }
    LaunchedEffect(maxRefreshKey) {
        if (maxFilledKasText != null) applyMax()
    }
    val dismissKeyboard = rememberDismissSystemKeyboard()

    // a chat-only account has one address: straight to how much (iOS 5.7)
    val hasFrom = !com.kachat.app.services.ChatOnly.isOn
    var step by remember { mutableStateOf(if (startAtFeeOptions) SendKasStep.FEE_OPTIONS else if (hasFrom) SendKasStep.FROM else SendKasStep.AMOUNT) }
    /** The From step's Choose an Address is on (its list shows), before or after a pick. */
    var choosingFrom by remember { mutableStateOf(false) }
    /** The fee being typed on the fee editor, in KAS. */
    var feeDraft by remember { mutableStateOf("") }
    fun go(next: SendKasStep) {
        dismissKeyboard()
        step = next
    }
    /** The amount is more than the From address holds. */
    val exceedsBalance = sourceBalanceSompi != null && amountSompi > 0 && amountSompi > sourceBalanceSompi

    val submit = {
        if (amountSompi > 0 && !isSending) {
            // The memo field can still hold the keyboard: drop it for the send.
            dismissKeyboard()
            onSend()
        }
    }

    val steps: @Composable (close: () -> Unit) -> Unit = { close ->
        // Back is the step's Back; on From it is Cancel (not while the payment is going out).
        BackHandler {
            when (step) {
                SendKasStep.FROM -> if (!isSending) close()
                SendKasStep.AMOUNT -> if (hasFrom) go(SendKasStep.FROM) else if (!isSending) close()
                SendKasStep.REVIEW -> if (!isSending) go(SendKasStep.AMOUNT)
                SendKasStep.FEE -> go(if (startAtFeeOptions) SendKasStep.FEE_OPTIONS else SendKasStep.REVIEW)
                SendKasStep.FEE_OPTIONS -> close()
            }
        }
        val cancel: () -> Unit = { if (!isSending) close() }
        val toLabel = stringResource(R.string.to)
        val fromLabel = stringResource(R.string.from)
        val sourceName = sendSourceTitle(source)
        val useFee: (Long) -> Unit = { typed ->
            if (baseFeeSompi != null) onFeeTyped(typed)
            go(if (startAtFeeOptions) SendKasStep.FEE_OPTIONS else SendKasStep.REVIEW)
        }
        var pendingHighFee by remember { mutableStateOf<Long?>(null) }
        pendingHighFee.let { high ->
            com.kachat.app.ui.components.HighFeeQuestion(
                isPresented = high != null,
                note = stringResource(R.string.send_fee_much_more),
                onDone = { pendingHighFee = null },
                onUse = { if (high != null) useFee(high) },
            )
        }
        SendStepTransition(step, order = { it.ordinal }) { shown ->
            when (shown) {
                // Step 1 - From. The first step: Cancel sits at the bottom.
                SendKasStep.FROM -> SendStepScreen(
                    title = title,
                    onCancel = cancel,
                    canContinue = !(choosingFrom && source is SendSource.Chatting),
                    onContinue = { go(SendKasStep.AMOUNT) },
                    compact = inPanel,
                ) {
                    SendFromStepContent(
                        source = source,
                        onSourceChange = onSourceChange,
                        choosingFrom = choosingFrom,
                        onChoosingFromChange = { choosingFrom = it },
                        balanceSompi = sourceBalanceSompi,
                        balanceFailed = sourceBalanceFailed,
                        onRetryBalance = onRetrySourceBalance,
                        retryInCard = true,
                        walletViewModel = walletViewModel,
                        // the chat's panel says only where from: it's under their chat (iOS 7d3fc478 `paymentFromStep`)
                        header = { if (!inPanel) SendStepChip(toLabel, recipientName) },
                        compact = inPanel,
                    )
                }

                // Step 2 - Amount
                SendKasStep.AMOUNT -> SendStepScreen(
                    title = title,
                    onBack = if (hasFrom) ({ go(SendKasStep.FROM) }) else null,
                    onCancel = cancel,
                    continueTitle = stringResource(R.string.review),
                    canContinue = amountSompi > 0 && !exceedsBalance,
                    // in a chat: into the composer as a card (iOS 7d3fc478)
                    onContinue = {
                        val stage = onStage
                        if (stage != null) {
                            dismissKeyboard()
                            stage()
                            close()
                        } else {
                            go(SendKasStep.REVIEW)
                        }
                    },
                    compact = inPanel,
                ) {
                    // the chat's panel: the amount and its keys only (iOS 7d3fc478 `paymentAmountStep`)
                    if (!inPanel) Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SendStepChip(toLabel, recipientName)
                        SendStepChip(fromLabel, sourceName)
                    }
                    val footnote = if (exceedsBalance) stringResource(R.string.send_exceeds_balance)
                    // the From step says it, with a retry, where there is one (iOS 5.7)
                    else if (!hasFrom && sourceBalanceFailed) stringResource(R.string.a7dchat2_no_node_answered)
                    else sourceBalanceSompi?.let { KaspaUnit.label(stringResource(R.string.send_available, KaspaUnit.plain(it))) }
                    KaspaKeypadAmountEntry(
                        fiatAmountState = fiatAmountState,
                        priceInCurrency = priceInCurrency,
                        currencyCode = currencyCode,
                        onMax = applyMax,
                        footnote = footnote,
                        footnoteIsError = exceedsBalance,
                        modifier = Modifier.weight(1f),
                        compact = inPanel,
                    )
                }

                // Step 3 - Review: swipe up to send.
                SendKasStep.REVIEW -> SwipeUpToSendScreen(
                    screenTitle = stringResource(R.string.review),
                    onCancel = cancel,
                    onBack = { if (!isSending) go(SendKasStep.AMOUNT) },
                    title = stringResource(R.string.swipe_up_to_send),
                    isBusy = isSending,
                    // not while the fee is still being worked out, nor when it couldn't be: the
                    // Review would show a fee other than the one sent (iOS d23e6f7a). Max is
                    // worked out at once here, so it never holds the swipe.
                    isEnabled = amountSompi > 0 && !exceedsBalance && feeError == null && totalFeeSompi != null,
                    amountSompi = amountSompi.takeIf { it > 0 },
                    recipient = recipientName,
                    sent = sent,
                    failureMessage = error,
                    outcomeUnknown = error != null && errorOutcomeUnknown,
                    explorer = explorer,
                    onDone = close,
                    action = submit,
                ) {
                    SendKasReview(
                        recipientName = recipientName,
                        recipientSavedName = recipientSavedName,
                        recipientAddress = recipientAddress,
                        sourceName = sourceName,
                        sourceAddress = sourceAddress,
                        amountSompi = amountSompi,
                        totalFeeSompi = totalFeeSompi,
                        priceInCurrency = priceInCurrency,
                        currencyCode = currencyCode,
                        note = note,
                        onNoteChange = onNoteChange,
                        fromWarning = fromWarning,
                        fromNote = fromNote,
                        feeControls = {
                            feeControls {
                                totalFeeSompi?.let { total ->
                                    feeDraft = KaspaUnit.plain(total)
                                    go(SendKasStep.FEE)
                                }
                            }
                        },
                        error = error,
                        feeError = feeError,
                        onRetryFee = onRetryFee,
                        showsMaxCappedNote = maxCapped && maxFilledKasText != null,
                    )
                }

                // The fee editor (the review's Edit): the whole fee on the keypad, Confirm back to
                // the review - never under the network's minimum.
                SendKasStep.FEE -> SendFeeEditorScreen(
                    draft = feeDraft,
                    onDraftChange = { feeDraft = it },
                    minimumSompi = baseFeeSompi,
                    onCancel = { go(if (startAtFeeOptions) SendKasStep.FEE_OPTIONS else SendKasStep.REVIEW) },
                    // past 1 KAS it's asked first, a tip's too (iOS 3404f8b7)
                    onConfirm = { typed ->
                        if (baseFeeSompi != null && typed > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI) pendingHighFee = typed
                        else useFee(typed)
                    },
                    compact = inPanel,
                )

                // A staged payment's fee pill (iOS 7d3fc478 `paymentFeeOptionsStep`): its speeds and Edit, Done closes.
                SendKasStep.FEE_OPTIONS -> SendStepScreen(
                    title = stringResource(R.string.network_fee),
                    onCancel = close,
                    continueTitle = stringResource(R.string.done),
                    canContinue = true,
                    onContinue = close,
                    compact = inPanel,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = if (inPanel) 16.dp else 20.dp)
                            .padding(top = if (inPanel) 6.dp else 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        feeControls {
                            totalFeeSompi?.let { total ->
                                feeDraft = KaspaUnit.plain(total)
                                go(SendKasStep.FEE)
                            }
                        }
                        feeError?.let { Text(it, color = LocalAppColors.current.danger, fontSize = 13.sp) }
                    }
                }
            }
        }
    }
    // in a chat: the chat's panel holds the steps (iOS 7d3fc478 `paymentPanel`); anywhere else, a sheet of their own
    if (inPanel) steps(onDismiss) else IosFullSheet(onDismissed = onDismiss, swipeToDismiss = !isSending) { close -> steps(close) }
}

/** The steps of the Send KAS sheet, in order (iOS bc3e1ff3 `PaymentStep`); FEE_OPTIONS is a staged payment's fee pill's
 *  (iOS 7d3fc478 `feeOptions`). */
private enum class SendKasStep { FROM, AMOUNT, REVIEW, FEE, FEE_OPTIONS }

/** The Send KAS sheet's Review, under its swipe-up bar: what goes where, the memo, the fee. */
@Composable
private fun SendKasReview(
    recipientName: String,
    recipientSavedName: String?,
    recipientAddress: String?,
    sourceName: String,
    sourceAddress: String?,
    amountSompi: Long,
    totalFeeSompi: Long?,
    priceInCurrency: Double?,
    currencyCode: String,
    note: String,
    onNoteChange: (String) -> Unit,
    fromWarning: String?,
    fromNote: String?,
    feeControls: @Composable () -> Unit,
    error: String?,
    feeError: String?,
    onRetryFee: () -> Unit,
    /** The amount is still a Max capped at one transaction's coins. */
    showsMaxCappedNote: Boolean,
) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SendReviewAmount(
            label = stringResource(R.string.send_youre_sending),
            amountSompi = amountSompi,
            priceInCurrency = priceInCurrency,
            currencyCode = currencyCode,
            modifier = Modifier.padding(top = 8.dp),
        )

        SendReviewCard {
            // both sides with their picture, name and full address, as Send Kaspa's Review (iOS
            // 46bde0ad, owner 2026-12-01): the chat's Send KAS and a tip
            if (recipientAddress != null) {
                SendReviewParty(label = stringResource(R.string.to), address = recipientAddress, name = recipientName, isRecipient = true, savedName = recipientSavedName)
            } else {
                SendReviewRow(stringResource(R.string.to)) {
                    // iOS truncates a long address-like name in the middle, so it keeps its end.
                    MiddleEllipsisText(recipientName, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            HorizontalDivider(color = colors.divider)
            if (sourceAddress != null) {
                SendReviewParty(label = stringResource(R.string.from), address = sourceAddress, fallbackName = sourceName)
            } else {
                SendReviewRow(stringResource(R.string.from)) {
                    SendReviewValue(sourceName)
                }
            }
            HorizontalDivider(color = colors.divider)
            SendReviewRow(stringResource(R.string.total)) {
                SendReviewTotal(amountSompi = amountSompi.takeIf { it > 0 }, feeSompi = totalFeeSompi, isWorking = false)
            }
        }

        // The memo, encrypted to the recipient with the payment and shown in its bubble.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(colors.surface)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Icon(Icons.Default.Lock, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            BasicTextField(
                value = note,
                onValueChange = { onNoteChange(it.take(MAX_PAYMENT_MEMO_LENGTH)) },
                maxLines = 3,
                textStyle = TextStyle(color = colors.textPrimary, fontSize = 16.sp),
                cursorBrush = SolidColor(KaspaTeal),
                modifier = Modifier.fillMaxWidth(),
                decorationBox = { inner ->
                    Box {
                        if (note.isEmpty()) {
                            Text(stringResource(R.string.payment_memo_placeholder), color = colors.textTertiary, fontSize = 16.sp)
                        }
                        inner()
                    }
                },
            )
        }

        if (fromNote != null) {
            // iOS: footnote, secondary, leading.
            Text(
                fromNote,
                color = colors.textSecondary,
                fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (fromWarning != null) {
            // iOS: Label(systemImage: "exclamationmark.triangle.fill"), footnote, orange, leading.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    Icons.Default.Warning,
                    contentDescription = null,
                    tint = colors.warning,
                    modifier = Modifier.padding(top = 1.dp).size(15.dp),
                )
                Text(fromWarning, color = colors.warning, fontSize = 13.sp)
            }
        }

        // The only things that can still change: the memo, the fee and the coins it spends.
        feeControls()

        val message = error ?: feeError
        if (message != null) {
            Text(message, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center)
            // A failed estimate holds the swipe: never for good.
            if (error == null) {
                Text(
                    stringResource(R.string.try_again),
                    color = KaspaTeal,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onRetryFee),
                )
            }
        } else if (showsMaxCappedNote) {
            // Why Max isn't the whole balance: one transaction spends at most
            // MAX_INPUTS_PER_TRANSACTION coins, and this address holds more.
            Text(
                stringResource(R.string.max_capped_send, com.kachat.app.util.KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION),
                color = colors.textSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        } else if (amountSompi in 1 until DUST_LIMIT_SOMPI) {
            Text(
                KaspaUnit.label(stringResource(R.string.payment_dust_warning)),
                color = colors.warning,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * A tapped payment bubble: what moved (amount, direction, memo, when), and the transaction - View
 * in Explorer (the explorer chosen in Settings) and Copy Transaction ID. A payment still waiting to
 * go on chain has no transaction yet, so it says so instead. It replaced the sent-confirmation
 * sheet after a chat payment: the bubble is the confirmation, and its transaction is a tap away.
 * Mirrors iOS's `ChatDetailView.paymentDetailSheet` (80a6aae).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaymentDetailSheet(
    message: MessageEntity,
    explorer: KaspaExplorer,
    onDismiss: () -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val isSent = message.direction == "sent"
    val parts = remember(message.plaintextBody) { parsePaymentCardParts(message.plaintextBody) }
    // A kUSDT payment shows its token, never KAS (iOS 5b7c772c).
    val token = remember(message.plaintextBody) { com.kachat.app.ui.screens.tokens.paymentCardToken(message.plaintextBody) }
    val isOnChain = !message.id.startsWith("pending_") &&
        message.deliveryStatus != "pending" && message.deliveryStatus != "failed"

    com.kachat.app.ui.theme.IosSheetColors {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.background,
        ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (token != null) {
                            com.kachat.app.ui.screens.tokens.TokenIcon(token, size = 40.dp)
                        } else {
                            Icon(
                                painterResource(R.drawable.ic_kaspa_logo),
                                contentDescription = null,
                                tint = Color.Unspecified,
                                modifier = Modifier.size(40.dp),
                            )
                        }
                        Text(
                            stringResource(if (isSent) R.string.sent else R.string.payment_received),
                            color = colors.textSecondary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp,
                        )
                        if (parts != null) {
                            // iOS: one line, shrinking to 0.6 before it is cut.
                            KachatFitText(
                                "${parts.first} ${token?.symbol ?: KaspaUnit.symbol}",
                                color = colors.textPrimary,
                                fontSize = 34.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = IosRoundedFontFamily,
                                minScale = 0.6f,
                            )
                            parts.second?.let { note ->
                                Text(note, color = colors.textPrimary, fontSize = 15.sp, textAlign = TextAlign.Center)
                            }
                        } else {
                            Text(
                                com.kachat.app.util.PaymentDisplayText.paymentDisplayText(message.plaintextBody.orEmpty()),
                                color = colors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 17.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                        Text(
                            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(message.blockTimestamp)),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                        )
                    }

                    // out, and not in a block yet (iOS 47463893 `SlowSends.peek`, owner 2026-12-17)
                    val slow = remember(message.id) { com.kachat.app.services.SlowSends.shared?.peek(message.id) }
                    if (slow != null && System.currentTimeMillis() - slow.startedAtMs > 10_000L) {
                        ActionSheetRow(
                            icon = com.kachat.app.ui.theme.IosSymbols.Hourglass,
                            title = stringResource(R.string.slow_send_raise_the_fee),
                            subtitle = stringResource(R.string.slow_send_row_subtitle),
                        ) {
                            onDismiss()
                            // the host waits for this sheet to go first
                            SlowSendRoute.open(slow.id)
                        }
                    }
                    if (isOnChain) {
                        ActionSheetRow(
                            icon = Icons.Default.Public,
                            title = stringResource(R.string.view_in_explorer),
                            subtitle = stringResource(R.string.payment_explorer_subtitle),
                        ) {
                            onDismiss()
                            uriHandler.openUri(explorer.txUrl(message.id))
                        }
                        val copiedText = stringResource(R.string.transaction_id_copied)
                        ActionSheetRow(
                            icon = Icons.Default.ContentCopy,
                            title = stringResource(R.string.copy_transaction_id),
                            subtitle = stringResource(R.string.payment_copy_txid_subtitle),
                        ) {
                            clipboard.setText(AnnotatedString(message.id))
                            onDismiss()
                            IosToasts.show(copiedText)
                        }
                    } else {
                        Text(stringResource(R.string.payment_not_on_chain_yet), color = colors.textSecondary, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
