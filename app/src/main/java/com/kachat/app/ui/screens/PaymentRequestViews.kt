package com.kachat.app.ui.screens

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.ui.draw.alpha
import com.kachat.app.R
import com.kachat.app.models.PaymentRequest
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

// MARK: - Opening one

/**
 * The payment request waiting to be shown - a tapped request card, a pasted link, a link opened
 * from outside the app (iOS `PaymentRequestRouter`). [PaymentRequestSheetHost], in MainShell,
 * presents it: someone else's, from a chat or anywhere else, opens Send Kaspa filled in (iOS
 * 148a5331: KaPay is retired); your own shows the request itself. Every opening is its own sheet,
 * even of the same request.
 */
object PaymentRequestRouter {
    data class Pending(val request: PaymentRequest, val id: Long, val fromChat: Boolean = false)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()
    private var nextId = 0L

    /** [fromChat]: tapped in a 1:1 or group chat, which is paid here (iOS bfe9f022
     *  `KaChatLinkRouter.openPaymentRequest(fromChat:)`). */
    @Synchronized
    fun open(request: PaymentRequest, fromChat: Boolean = false) {
        nextId += 1
        _pending.value = Pending(request, nextId, fromChat)
    }

    /** The sheet for [id] has gone; a newer opening stays. */
    @Synchronized
    fun dismiss(id: Long) {
        if (_pending.value?.id == id) _pending.value = null
    }

    /** Log Out or a switch: a request left waiting (for a Welcome Guide, say) was the old account's (iOS 7d3fc478
     *  `PendingRoutes.clearForSignOut`, audit 2026-12-07-4 L21). */
    @Synchronized
    fun clearForSignOut() {
        _pending.value = null
    }
}

/**
 * Pasting a payment request anywhere in KaChat opens Send Kaspa with it (iOS
 * `PaymentRequestPaste`): the chat composers (1:1, group, public), the KaPosts composer. Only text
 * that is the link and nothing else, and only someone else's request: your own pastes as text, so
 * you can send it to the person who should pay.
 */
object PaymentRequestPaste {
    /** Opens [text] when it is someone else's payment request and nothing more; true if it did. */
    fun openIfRequest(text: String?): Boolean {
        val pasted = text ?: return false
        if (!KaChatLink.mayHoldLink(pasted)) return false
        val match = KaChatLink.findFirst(pasted) ?: return false
        if (pasted.trim() != match.raw) return false
        val request = (match.ref as? KaChatLinkRef.PaymentRequest)?.request ?: return false
        if (request.isOwn) return false
        PaymentRequestRouter.open(request)
        return true
    }

    /**
     * For a text field's change from [old] to [new]: when what was put in at once (a paste) is
     * someone else's payment request, it opens Send Kaspa and the field keeps [old] - returns true,
     * and the caller drops the change.
     */
    fun interceptInsert(old: String, new: String): Boolean {
        // A link is far longer than anything typed in one change.
        if (new.length < 20) return false
        val max = minOf(old.length, new.length)
        var prefix = 0
        while (prefix < max && old[prefix] == new[prefix]) prefix++
        var suffix = 0
        while (suffix < max - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
        val inserted = new.substring(prefix, new.length - suffix)
        if (inserted.length < 20) return false
        return openIfRequest(inserted)
    }
}

// Every payment request is paid here since KaPay retired (iOS 148a5331): someone else's opens
// Send Kaspa filled in, your own shows itself ([PaymentRequestSheetHost]). `kapay://pay/...`
// links an older KaPay or KaChat made still open, in KaChat (MainActivity's link handling). A
// KaPost post link opens in KaChat's own KaPost too ([openKaChatLink]).

/**
 * Presents the payment request waiting in [PaymentRequestRouter] (iOS
 * `PaymentRequestSheetPresenter`): your own shows it ([OwnPaymentRequestSheet]); someone else's,
 * from a chat or anywhere else (iOS 148a5331), opens Send Kaspa from the chatting address with the
 * address locked and the amount and memo filled in - every send check as always, and nothing goes
 * out until slide to send.
 *
 * [isHeld]: the Welcome Guide is up, or still to come: the request waits for it, as a gift link
 * does (iOS 7d3fc478 `PaymentRequestSheetPresenter(isHeld:)`, audit 2026-12-08 L30).
 */
@Composable
fun PaymentRequestSheetHost(walletViewModel: WalletViewModel, chatViewModel: ChatViewModel, isHeld: Boolean = false) {
    val pending by PaymentRequestRouter.pending.collectAsState()
    val current = pending ?: return
    if (isHeld) return
    key(current.id) {
        var isOwn by remember { mutableStateOf<Boolean?>(null) }
        LaunchedEffect(Unit) {
            // A post, profile or Posts search over the tabs closes first: it would sit on top of this
            // (iOS 7d1617b9, audit 2026-12-04 M11). A route out: a composer it closes drops what waited for it (iOS 7d3fc478,
            // audit 2026-12-08-2 L27).
            KaPostsDock.routeOut()
            val own = withContext(Dispatchers.Default) { current.request.isOwn }
            // as long as the gift link's presenter waits: every route waits 0.6 s (iOS 7d3fc478, audit 2026-12-08-2 L26)
            kotlinx.coroutines.delay(600)
            isOwn = own
        }
        when (isOwn) {
            null -> Unit
            true -> OwnPaymentRequestSheet(current.request, onDismissed = { PaymentRequestRouter.dismiss(current.id) })
            false -> {
                val address by walletViewModel.address.collectAsState()
                val balanceSompi by walletViewModel.balanceSompi.collectAsState()
                val from = address
                if (from == null) {
                    LaunchedEffect(Unit) { PaymentRequestRouter.dismiss(current.id) }
                } else {
                    IosFullSheet(onDismissed = { PaymentRequestRouter.dismiss(current.id) }, swipeToDismiss = false) { close ->
                        SpendingAddressSendFlow(
                            fromAddress = from,
                            balanceSompi = balanceSompi,
                            title = stringResource(R.string.chats_send_kaspa),
                            viewModel = walletViewModel,
                            onDone = close,
                            paymentRequest = current.request,
                            chatViewModel = chatViewModel,
                        )
                    }
                }
            }
        }
    }
}

/** Shares [link] through the system share sheet (iOS `ShareLink`). */
private fun sharePaymentRequestLink(context: android.content.Context, link: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, link)
    }
    runCatching { context.startActivity(Intent.createChooser(intent, null)) }
}

/** iOS's `Label("Share", systemImage: "square.and.arrow.up")` button. */
@Composable
private fun PaymentRequestShareButton(enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.4f)
            // a capsule in K's green, as iOS's Review draws Share (`Capsule().fill(accentColor.opacity(0.15))`)
            .clip(RoundedCornerShape(50))
            .background(KaspaTeal.copy(alpha = 0.15f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Icon(Icons.Outlined.IosShare, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.share), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

// MARK: - Request Payment (Wallet > Transact > Request Payment)

private enum class PaymentRequestDestination {
    /** A brand-new spending address, never revealed, used or handed out. */
    FRESH,
    /** One of your addresses, picked from the list: the chatting address or a spending one. */
    CHOSEN,
}

/**
 * Makes a payment request link (iOS `CreatePaymentRequestView`, c6851d6 / 7c71a98 / 6594936,
 * 86dfd2d / 6dee531 / 338d9f5 / 3f5f79c): paid to a Fresh Address or one you choose, an exact
 * amount (KAS or your currency) and what it's for - an optional memo up to
 * [PaymentRequest.MEMO_LIMIT] characters. Signed by your chatting address when it goes out, so
 * whoever pays sees it is from you.
 *
 * Fresh Address (the default) is a brand-new spending address, never revealed, used or handed out:
 * the screen shows the next unrevealed slot (derived, not reserved) and reserves it only when the
 * request is copied or shared - opening the screen and cancelling uses none up. Once per
 * screen: Copy and Share reuse it, so no two requests share an address. Choose an
 * Address picks one of yours: a request to the chatting address is a chat payment with the memo;
 * any other is a plain send.
 *
 * It gives the link: Copy Payment Request, Share or a QR code. A chat's + has no Request Payment since
 * 2026-12-04 (owner, iOS bbb15042): the link is pasted there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreatePaymentRequestSheet(
    walletViewModel: WalletViewModel,
    onDismissed: () -> Unit,
    priceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel(),
    /** A regular address picked here is watched for kUSDT like Receive's (iOS 961fc05a, M2). */
    tokenViewModel: com.kachat.app.viewmodels.TokenViewModel = hiltViewModel(),
) {
    IosFullSheet(onDismissed = onDismissed, swipeToDismiss = true) { close ->
        val colors = LocalAppColors.current
        val context = LocalContext.current
        val clipboard = LocalClipboardManager.current
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val haptic = com.kachat.app.util.rememberHaptics()
        val fiatPriceInCurrency by priceViewModel.currentPriceUsd.collectAsState()
        val fiatCurrencyCode by priceViewModel.currency.collectAsState()
        val chattingAddress by walletViewModel.address.collectAsState()

        var destination by remember { mutableStateOf(PaymentRequestDestination.FRESH) }
        /** The brand-new address reserved for this request - only once it's copied or shared. */
        var freshAddress by remember { mutableStateOf<String?>(null) }
        /** The next brand-new address, shown before it's reserved (the slot after the last revealed one). */
        var nextFreshAddress by remember { mutableStateOf<String?>(null) }
        var chosenAddress by remember { mutableStateOf<String?>(null) }
        var amountInput by remember { mutableStateOf("") }
        val fiatAmountState = com.kachat.app.util.rememberKaspaFiatAmountState(onKasTextChange = { amountInput = it })
        /** Any Amount: no amount in the request, whoever pays picks it (iOS c0c4ee64, owner 2026-12-14). */
        var anyAmount by remember { mutableStateOf(false) }
        var memo by remember { mutableStateOf("") }
        var copied by remember { mutableStateOf(false) }
        var isWorking by remember { mutableStateOf(false) }
        var sendError by remember { mutableStateOf<String?>(null) }
        /** The request shown as a QR (Show Request As QR, iOS 413f6d6d). */
        var qrRequest by remember { mutableStateOf<PaymentRequest?>(null) }

        // derived, not reserved: opening the screen and cancelling uses no address up
        /** It couldn't be found: said, with Try Again, never an endless spinner (iOS 3404f8b7). */
        var freshAddressFailed by remember { mutableStateOf(false) }
        var freshAddressTry by remember { mutableStateOf(0) }
        LaunchedEffect(freshAddressTry) {
            freshAddressFailed = false
            nextFreshAddress = walletViewModel.nextFreshSpendingAddress()
            freshAddressFailed = nextFreshAddress == null
        }

        val amountSompi = KaspaUnit.sompiFromUserText(amountInput)?.takeIf { it > 0 }
        /** Ready to hand out: an amount, and an address (or a fresh one to be made). */
        val canMake = (anyAmount || amountSompi != null) && (destination == PaymentRequestDestination.FRESH || chosenAddress != null)
        LaunchedEffect(amountInput, anyAmount, memo, destination, chosenAddress) { copied = false }

        /**
         * The request to hand out, unsigned (signed by the chatting address as it goes out - the
         * key is only derived then). A fresh address is reserved here, the first time it's needed.
         */
        suspend fun makeRequest(): PaymentRequest? {
            val sompi = if (anyAmount) 0L else amountSompi ?: return null
            val address = when (destination) {
                PaymentRequestDestination.FRESH -> freshAddress ?: run {
                    val reserved = walletViewModel.reserveFreshSpendingAddress()
                    if (reserved == null) {
                        sendError = context.getString(R.string.pr_couldnt_make_address)
                        return null
                    }
                    freshAddress = reserved
                    reserved
                }
                PaymentRequestDestination.CHOSEN -> chosenAddress ?: return null
            }
            return PaymentRequest.create(address, sompi, memo, address == chattingAddress)
        }

        /** The request's link, signed by the chatting address (or unsigned when its key can't be had). */
        suspend fun signedLink(unsigned: PaymentRequest): String = withContext(Dispatchers.Default) {
            (com.kachat.app.services.PaymentRequestWallet.shared?.sign(unsigned) ?: unsigned).shareUrlString
        }

        /** The address the request pays: the fresh one (reserved, else the one it will be), or the pick. */
        val payeeAddress = when (destination) {
            PaymentRequestDestination.FRESH -> freshAddress ?: nextFreshAddress
            PaymentRequestDestination.CHOSEN -> chosenAddress
        }
        val dismissKeyboard = rememberDismissSystemKeyboard()
        // Like a send, in steps (iOS bc3e1ff3): where to be paid, how much (on the app's keypad),
        // then the review with the memo, Copy and Share.
        var step by remember { mutableStateOf(PaymentRequestStep.DESTINATION) }
        fun go(next: PaymentRequestStep) {
            dismissKeyboard()
            step = next
        }
        BackHandler {
            when (step) {
                PaymentRequestStep.DESTINATION -> close()
                PaymentRequestStep.AMOUNT -> go(PaymentRequestStep.DESTINATION)
                PaymentRequestStep.REVIEW -> go(PaymentRequestStep.AMOUNT)
            }
        }

        val copyRequest: () -> Unit = copy@{
            // two taps in one frame would each reserve a fresh address (iOS d7c56280)
            if (isWorking) return@copy
            isWorking = true
            sendError = null
            scope.launch {
                try {
                    val unsigned = makeRequest() ?: return@launch
                    clipboard.setText(AnnotatedString(signedLink(unsigned)))
                    haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                    copied = true
                } finally {
                    isWorking = false
                }
            }
        }
        /** Show Request As QR: the same signed request, as a code to scan with a phone's camera. */
        val showQr: () -> Unit = qr@{
            // two taps in one frame would each reserve a fresh address (iOS d7c56280)
            if (isWorking) return@qr
            isWorking = true
            sendError = null
            scope.launch {
                try {
                    val unsigned = makeRequest() ?: return@launch
                    qrRequest = withContext(Dispatchers.Default) {
                        com.kachat.app.services.PaymentRequestWallet.shared?.sign(unsigned) ?: unsigned
                    }
                } finally {
                    isWorking = false
                }
            }
        }

        val requestTitle = stringResource(R.string.pr_request_payment)
        SendStepTransition(step, order = { it.ordinal }) { shown ->
            when (shown) {
                // Where
                PaymentRequestStep.DESTINATION -> SendStepScreen(
                    title = requestTitle,
                    onCancel = close,
                    canContinue = payeeAddress != null,
                    onContinue = { go(PaymentRequestStep.AMOUNT) },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(top = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        SendStepQuestion(stringResource(R.string.pr_step_where_paid))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SelectablePill(
                                title = stringResource(R.string.pr_fresh_address),
                                selected = destination == PaymentRequestDestination.FRESH,
                                modifier = Modifier.weight(1f),
                            ) {
                                destination = PaymentRequestDestination.FRESH
                            }
                            SelectablePill(
                                title = stringResource(R.string.pr_choose_an_address),
                                selected = destination == PaymentRequestDestination.CHOSEN,
                                modifier = Modifier.weight(1f),
                            ) {
                                destination = PaymentRequestDestination.CHOSEN
                            }
                        }
                        when (destination) {
                            PaymentRequestDestination.FRESH -> {
                                val shownAddress = freshAddress ?: nextFreshAddress
                                if (shownAddress != null) {
                                    AddressResolutionCard(address = shownAddress, domain = stringResource(R.string.w56_fresh_address))
                                    Text(stringResource(R.string.pr_fresh_footer), color = colors.textSecondary, fontSize = 13.sp)
                                } else if (freshAddressFailed) {
                                    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(stringResource(R.string.s561_fresh_failed), color = colors.textSecondary, fontSize = 13.sp)
                                        Text(
                                            stringResource(R.string.try_again),
                                            color = KaspaTeal,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.clickable { freshAddressTry++ },
                                        )
                                    }
                                } else {
                                    Box(Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
                                        com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
                                    }
                                }
                            }
                            PaymentRequestDestination.CHOSEN -> {
                                // the list right here, no sheet: tap the address that gets paid
                                Text(stringResource(R.string.pr_pick_address), color = colors.textSecondary, fontSize = 13.sp)
                                OwnAddressList(
                                    selected = chosenAddress,
                                    walletViewModel = walletViewModel,
                                    onPick = { picked ->
                                        chosenAddress = picked.address(chattingAddress)
                                        // A regular spending address handed out here can be sent
                                        // kUSDT too: watched like Receive's (audit 2026-11-25 M2).
                                        // Fresh Address and quantum picks are quantum, where
                                        // tokens never live.
                                        val index = picked.spendingIndex
                                        val address = picked.address(chattingAddress)
                                        if (index != null && !com.kachat.app.services.WalletManager.isQuantumIndex(index) && address != null) {
                                            tokenViewModel.noteReceiveAddressShown(address)
                                            // picked for a request: given out (iOS 7d3fc478, audit 2026-12-08-3 M14)
                                            tokenViewModel.noteAddressHandedOut(address)
                                        }
                                    },
                                )
                            }
                        }
                    }
                }

                // How much
                PaymentRequestStep.AMOUNT -> SendStepScreen(
                    title = requestTitle,
                    onBack = { go(PaymentRequestStep.DESTINATION) },
                    onCancel = close,
                    continueTitle = stringResource(R.string.review),
                    canContinue = anyAmount || amountSompi != null,
                    onContinue = { go(PaymentRequestStep.REVIEW) },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp)
                            .padding(top = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SendStepQuestion(stringResource(R.string.pr_step_how_much))
                        payeeAddress?.let { address ->
                            SendInfoPill {
                                Text(stringResource(R.string.pr_paid_to))
                                Text(
                                    "${address.take(14)}...${address.takeLast(6)}",
                                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        // an exact amount on the keypad, or Any Amount: whoever pays picks it (iOS c0c4ee64, owner 2026-12-14)
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SelectablePill(
                                title = stringResource(R.string.w56_exact_amount),
                                selected = !anyAmount,
                                modifier = Modifier.weight(1f),
                            ) { anyAmount = false }
                            SelectablePill(
                                title = stringResource(R.string.w56_any_amount),
                                selected = anyAmount,
                                modifier = Modifier.weight(1f),
                            ) { anyAmount = true }
                        }
                    }
                    if (anyAmount) {
                        Column(
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(stringResource(R.string.w56_any_amount), color = colors.textPrimary, fontSize = 34.sp, fontWeight = FontWeight.Bold)
                            Text(
                                stringResource(R.string.w56_whoever_pays_picks),
                                color = colors.textSecondary,
                                fontSize = 15.sp,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            )
                        }
                    } else {
                        KaspaKeypadAmountEntry(
                            fiatAmountState = fiatAmountState,
                            priceInCurrency = fiatPriceInCurrency,
                            currencyCode = fiatCurrencyCode,
                            onMax = {},
                            showsMax = false,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // Review
                PaymentRequestStep.REVIEW -> SendStepScreen(
                    title = stringResource(R.string.review),
                    onBack = { go(PaymentRequestStep.AMOUNT) },
                    onCancel = close,
                    continueTitle = stringResource(if (copied) R.string.ab_copied else R.string.pr_copy),
                    canContinue = canMake && !isWorking,
                    secondaryTitle = stringResource(R.string.show_request_as_qr),
                    secondaryIcon = Icons.Default.QrCode,
                    onSecondary = showQr,
                    onContinue = { copyRequest() },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp)
                            .padding(top = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (anyAmount) {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(stringResource(R.string.pr_youre_requesting), color = colors.textSecondary, fontSize = 15.sp)
                                KachatFitText(stringResource(R.string.w56_any_amount), color = colors.textPrimary, fontSize = 40.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
                                Text(stringResource(R.string.w56_whoever_pays_picks), color = colors.textSecondary, fontSize = 15.sp)
                            }
                        } else {
                            SendReviewAmount(
                                label = stringResource(R.string.pr_youre_requesting),
                                amountSompi = amountSompi,
                                priceInCurrency = fiatPriceInCurrency,
                                currencyCode = fiatCurrencyCode,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }

                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                stringResource(R.string.pr_paid_to).uppercase(),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            AddressResolutionCard(
                                address = payeeAddress,
                                domain = if (destination == PaymentRequestDestination.FRESH) stringResource(R.string.w56_fresh_address) else null,
                            )
                        }

                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val placeholder = stringResource(R.string.pr_memo_placeholder)
                            BasicTextField(
                                value = memo,
                                onValueChange = { value ->
                                    memo = if (PaymentRequest.characterCount(value) > PaymentRequest.MEMO_LIMIT) {
                                        PaymentRequest.takeCharacters(value, PaymentRequest.MEMO_LIMIT)
                                    } else value
                                },
                                maxLines = 4,
                                textStyle = TextStyle(color = colors.textPrimary, fontSize = 17.sp),
                                cursorBrush = SolidColor(KaspaTeal),
                                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .sendKaspaGlass(14.dp)
                                    .padding(14.dp)
                                    .semantics { contentDescription = placeholder },
                                decorationBox = { inner ->
                                    Box {
                                        if (memo.isEmpty()) Text(placeholder, color = colors.textTertiary, fontSize = 17.sp)
                                        inner()
                                    }
                                },
                            )
                            Text(
                                "${PaymentRequest.characterCount(memo)}/${PaymentRequest.MEMO_LIMIT}",
                                color = colors.textSecondary,
                                fontSize = 11.sp,
                            )
                        }
                        Text(
                            stringResource(if (payeeAddress == chattingAddress) com.kachat.app.services.WalletOnly.word(R.string.pr_chatting_footer) else R.string.pr_memo_shows_note),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        sendError?.let {
                            Text(it, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center)
                        }

                        // Share waits for the fresh address before the share sheet opens.
                        PaymentRequestShareButton(enabled = canMake && !isWorking) share@{
                            // two taps in one frame would each reserve a fresh address (iOS d7c56280)
                            if (isWorking) return@share
                            isWorking = true
                            sendError = null
                            scope.launch {
                                try {
                                    val unsigned = makeRequest() ?: return@launch
                                    sharePaymentRequestLink(context, signedLink(unsigned))
                                } finally {
                                    isWorking = false
                                }
                            }
                        }

                        Text(
                            com.kachat.app.services.accountString(R.string.pl_pr_anyone_note),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        qrRequest?.let { request -> PaymentRequestQrSheet(request, onDismissed = { qrRequest = null }) }
    }
}

/**
 * A payment request as a QR (iOS 413f6d6d `PaymentRequestQRSheet`): its https link, so a
 * phone's camera opens KaChat on Send, filled in. (Until iOS 148a5331 a request to a spending
 * address held a `kapay://pay/` link for KaPay; KaPay is retired and KaChat pays every request
 * itself, and still opens those links.)
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaymentRequestQrSheet(request: PaymentRequest, onDismissed: () -> Unit) {
    IosFullSheet(onDismissed = onDismissed, swipeToDismiss = true, qrScreen = true) { close ->
        BackHandler(onBack = close)
        val colors = LocalAppColors.current
        val payload = request.shareUrlString
        Scaffold(
            containerColor = qrScreenBackground(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                SheetNavBar(
                    title = stringResource(R.string.pr_payment_request),
                    trailing = { SheetBarButton(stringResource(R.string.done), onClick = close) },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        request.amountLabel(stringResource(R.string.w56_any_amount)),
                        color = colors.textPrimary,
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = IosRoundedFontFamily,
                        maxLines = 1,
                        textAlign = TextAlign.Center,
                    )
                    val memo = request.memo.trim()
                    if (memo.isNotEmpty()) {
                        Text(memo, color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    }
                }
                // white, with a quiet zone, so every camera reads it in dark mode too
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        .padding(16.dp),
                ) {
                    Image(
                        painter = rememberQrBitmapPainter(payload, size = 260),
                        contentDescription = stringResource(R.string.show_request_as_qr),
                        modifier = Modifier.size(260.dp),
                    )
                }
                // Says "a phone's camera" where iOS says "an iPhone's camera": on purpose, so the
                // caption doesn't read oddly on Android (the user's call, 2026-11-18).
                Text(
                    stringResource(R.string.pr_qr_scan_to_pay_in_kachat),
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Request Payment's steps, in order (iOS bc3e1ff3 `CreatePaymentRequestView.Step`). */
private enum class PaymentRequestStep { DESTINATION, AMOUNT, REVIEW }

// MARK: - Paying one

/**
 * A payment request link in a chat's composer, shown above the field before sending (iOS bfe9f022
 * `ComposerPaymentRequestPreview`): the same details the bubble's card ([KaChatInternalLinkCard])
 * will show. The X takes the link out of the message.
 */
@Composable
fun ComposerPaymentRequestPreview(request: PaymentRequest, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .sendKaspaGlass(14.dp)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(KaspaTeal.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Outlined.ArrowCircleUp, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.pr_payment_request).uppercase(),
                color = KaspaTeal,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                request.amountLabel(stringResource(R.string.w56_any_amount)),
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (request.memo.isNotEmpty()) {
                Text(
                    request.memo,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            Icons.Filled.Cancel,
            contentDescription = stringResource(R.string.remove),
            tint = colors.textSecondary,
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onRemove),
        )
    }
}

/**
 * What a payment request asks for, above the amount on Send Kaspa (iOS `PaymentRequestSummary`):
 * the amount, the memo, how it is paid, and who made it - "Requested by" with that address's name
 * and picture once the signature checked out, else "Not signed".
 */
@Composable
fun PaymentRequestSummary(request: PaymentRequest, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .sendKaspaGlass(14.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            stringResource(R.string.pr_requested).uppercase(),
            color = KaspaTeal,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            request.amountLabel(stringResource(R.string.w56_any_amount)),
            color = colors.textPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
        // above the memo, which is whatever its maker typed (iOS 7d1617b9, audit 2026-12-04 L27)
        if (request.creator == null) {
            Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp).padding(top = 1.dp))
                Text(stringResource(R.string.pr_not_signed), color = colors.warning, fontSize = 12.sp)
            }
        }
        if (request.memo.isNotEmpty()) {
            Text(request.memo, color = colors.textPrimary, fontSize = 15.sp)
        }
        Text(
            stringResource(if (request.toChattingAddress) R.string.pr_paid_as_chat_payment else R.string.pr_paid_to_their_spending),
            color = colors.textSecondary,
            fontSize = 12.sp,
        )

        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 4.dp))

        val creator = request.creator
        if (creator != null) {
            // Who made it - the address was checked against the signature in the link when it
            // was opened; the name on the card has its own check below.
            RequestedByHeader(creator)
            AddressResolutionCard(address = creator)
            if (!creator.equals(request.address, ignoreCase = true)) {
                Text(stringResource(R.string.pr_signed_by_their_chatting), color = colors.textSecondary, fontSize = 12.sp)
            }
        }
    }
}

/**
 * "Requested by", above the requester's card (iOS 4f8e14bb `RequestedByHeader`). The signature
 * proves the address and says nothing about the name the card shows, which is the registry's answer
 * for that address (possibly a cached one), so the green check waits for the name itself to resolve
 * back to this address.
 */
@Composable
private fun RequestedByHeader(creator: String) {
    val colors = LocalAppColors.current
    // Snapshot state: recomposes when the creator's .kachat identity lands.
    val shownName = com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(creator)?.label
    var verifiedName by remember(creator) { mutableStateOf<String?>(null) }
    LaunchedEffect(creator, shownName) {
        verifiedName = null
        val name = shownName ?: return@LaunchedEffect
        val registry = com.kachat.app.services.kachatnames.KachatNamesRegistry.shared ?: return@LaunchedEffect
        // the name resolves to this address, isn't lapsed, and a node holds its record: the
        // indexer's word alone never earns the check (security audit M5)
        if (registry.confirmedLabel(creator, name)) verifiedName = name
    }
    val isVerified = shownName != null && verifiedName == shownName
    val tint = if (isVerified) colors.success else colors.textSecondary
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(if (isVerified) Icons.Filled.Verified else Icons.Filled.AccountCircle, contentDescription = null, tint = tint, modifier = Modifier.size(14.dp))
        Text(stringResource(R.string.pr_requested_by), color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * One of your own payment requests, tapped in a chat (iOS `OwnPaymentRequestView`, 1fe8388): what
 * it asks for and where it pays into, with its link to copy or share again. Nothing to pay - it's
 * yours.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OwnPaymentRequestSheet(request: PaymentRequest, onDismissed: () -> Unit) {
    IosFullSheet(onDismissed = onDismissed, swipeToDismiss = true) { close ->
        BackHandler(onBack = close)
        val colors = LocalAppColors.current
        val context = LocalContext.current
        val clipboard = LocalClipboardManager.current
        val haptic = com.kachat.app.util.rememberHaptics()
        var copied by remember { mutableStateOf(false) }
        Scaffold(
            containerColor = colors.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                // iOS 26's sheet bar: the title in headline, Done on a glass capsule.
                SheetNavBar(
                    title = stringResource(R.string.pr_your_payment_request),
                    trailing = { SheetBarButton(stringResource(R.string.done), onClick = close) },
                )
            },
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        request.amountLabel(stringResource(R.string.w56_any_amount)),
                        color = colors.textPrimary,
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = IosRoundedFontFamily,
                        textAlign = TextAlign.Center,
                    )
                    if (request.memo.isNotEmpty()) {
                        Text(request.memo, color = colors.textPrimary, fontSize = 17.sp, textAlign = TextAlign.Center)
                    }
                }

                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(
                            if (request.toChattingAddress) com.kachat.app.services.WalletOnly.word(R.string.pr_paid_to_your_chatting) else R.string.pr_paid_to_your_spending
                        ).uppercase(),
                        color = KaspaTeal,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    AddressResolutionCard(address = request.address)
                    Text(
                        stringResource(if (request.toChattingAddress) com.kachat.app.services.WalletOnly.word(R.string.pr_chatting_footer) else R.string.pr_spending_footer_new),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                    )
                }

                SendActionButton(
                    title = stringResource(if (copied) R.string.ab_copied else R.string.pr_copy),
                    isBusy = false,
                    isEnabled = true,
                    requiresSlide = false,
                    onSend = {
                        clipboard.setText(AnnotatedString(request.shareUrlString))
                        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        copied = true
                    },
                )
                PaymentRequestShareButton { sharePaymentRequestLink(context, request.shareUrlString) }
            }
        }
    }
}
