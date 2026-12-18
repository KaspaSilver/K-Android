package com.kachat.app.ui.screens.tokens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.CurrencyBitcoin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.kachat.app.R
import com.kachat.app.services.ExchangeAvailability
import com.kachat.app.ui.screens.ActionSheetContainer
import com.kachat.app.ui.screens.ActionSheetRow
import com.kachat.app.ui.screens.IosToastHost
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaNetwork

/**
 * Buy Kaspa with Debit Card is offered on mainnet only: Trestly sells by card on mainnet (iOS
 * `DebitCardBuy.isOffered`), and only where Stripe's onramp may be offered ([ExchangeAvailability], iOS 5d764661;
 * nowhere since iOS 62f2b6ae). Elsewhere Buy goes straight to crypto.
 */
object DebitCardBuyOffer {
    fun isOffered(
        isTestnet: Boolean = KaspaNetwork.isTestnet,
        cardBuyAllowed: Boolean = ExchangeAvailability.allows(ExchangeAvailability.Feature.CARD_BUY),
    ): Boolean = !isTestnet && cardBuyAllowed
}

/** What a funding card's Buy Kaspa can offer here (iOS 5d764661 `BuyKaspaFlow.offersCrypto` / `offersBuying`). */
object BuyKaspaOffer {
    /** Buy Kaspa with Crypto: mainnet, with a coin to pay with in this country (kUSDT or ChangeNOW's). */
    val offersCrypto: Boolean
        get() = !KaspaNetwork.isTestnet && SwapCoinChoices.everyCoin(includingKaspa = false).isNotEmpty()

    /** Anything to buy Kaspa with here: a funding card's Buy Kaspa shows only then (testnet keeps it, to say why). */
    val offersBuying: Boolean
        get() = KaspaNetwork.isTestnet || DebitCardBuyOffer.isOffered() || offersCrypto
}

/** What Buy opens first: the chooser of crypto or debit card (mainnet), or crypto at once. */
internal enum class BuyOpening { CHOOSER, CRYPTO }

internal fun buyOpening(
    isTestnet: Boolean,
    cardOffered: Boolean = DebitCardBuyOffer.isOffered(isTestnet),
    cryptoOffered: Boolean = BuyKaspaOffer.offersCrypto,
): BuyOpening =
    // off mainnet there's no crypto buy (ChangeNOW): the sheet says buying is mainnet only, never straight to the coin
    // list (iOS 1c54aa68, audit 2026-12-10-5 M2); nor with no coin to pay with here, where it says why (iOS 5d764661)
    if (cardOffered || isTestnet || !cryptoOffered) BuyOpening.CHOOSER else BuyOpening.CRYPTO

/**
 * Buy's choices as a half sheet (iOS 5d9bb760 `BuyKaspaSheet`): Buy Kaspa with Crypto (the funding
 * cards only), Buy Kaspa with Debit Card, Buy kUSDT with Debit Card (the Wallet's Buy), Receive
 * Kaspa (the fund button). [debitCardSubtitle] is the card order's stage when there is one; null
 * shows what paying by card does. Each choice closes the sheet itself ([onDismiss] is for a swipe
 * or a tap outside). Inside a step sheet (the Wallet's Buy, [com.kachat.app.ui.screens.StepChoiceSheet])
 * use [BuyKaspaChoices], which has no title or sheet of its own.
 */
@Composable
fun BuyKaspaSheet(
    onDismiss: () -> Unit,
    /** Buy Kaspa with Crypto: the funding cards only (iOS 5d9bb760: the Wallet's Buy is cards
     *  alone; crypto moved to its Swap). */
    onBuyWithCrypto: (() -> Unit)?,
    /** Null where card buying isn't offered (testnet, iOS 09c9e601 `onDebitCard: nil`). */
    onBuyWithDebitCard: (() -> Unit)?,
    debitCardSubtitle: String?,
    /** Tap To Fund Your Chatting Address (iOS 09c9e601 `onReceive`): the Chatting Address's QR, to
     *  be paid by someone or to copy it. Null elsewhere. */
    onReceive: (() -> Unit)? = null,
    /** Buy kUSDT with Debit Card (iOS 5d9bb760 `onKusdtCard`); null elsewhere. */
    onBuyKusdtCard: (() -> Unit)? = null,
    /** The sheet's title; null is "Buy Kaspa". */
    title: String? = null,
) {
    ActionSheetContainer(
        title = title ?: stringResource(R.string.buysell_buy_kaspa),
        subtitle = null,
        onDismiss = onDismiss,
    ) {
        BuyKaspaChoices(
            onBuyWithCrypto = onBuyWithCrypto,
            onBuyWithDebitCard = onBuyWithDebitCard,
            debitCardSubtitle = debitCardSubtitle,
            onReceive = onReceive,
            onBuyKusdtCard = onBuyKusdtCard,
        )
    }
}

/**
 * Buy's rows alone (iOS 5d9bb760 `BuyKaspaSheet(showsTitle: false)`), for a sheet that has its own
 * title and margins: the Wallet's Buy step sheet ("What do you want to buy?") offers Buy Kaspa with
 * Debit Card and Buy kUSDT with Debit Card. With nothing to offer (testnet: card buying is mainnet
 * only) it says so.
 */
@Composable
fun BuyKaspaChoices(
    onBuyWithCrypto: (() -> Unit)? = null,
    onBuyWithDebitCard: (() -> Unit)?,
    debitCardSubtitle: String?,
    onReceive: (() -> Unit)? = null,
    onBuyKusdtCard: (() -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        // the Kaspa logo, not Bitcoin's (iOS 09c9e601): it's Kaspa you're buying
        if (onBuyWithCrypto != null) {
            ActionSheetRow(
                icon = painterResource(R.drawable.ic_kaspa_logo),
                title = stringResource(R.string.buysell_buy_with_crypto),
                subtitle = stringResource(R.string.buysell_buy_with_crypto_sub),
                onClick = onBuyWithCrypto,
            )
        }
        if (onBuyWithDebitCard != null) {
            val subtitle = debitCardSubtitle ?: stringResource(R.string.buysell_debit_card_sub)
            if (onBuyWithCrypto == null) {
                // the Kaspa logo when crypto isn't beside it (iOS 5d9bb760)
                ActionSheetRow(
                    icon = painterResource(R.drawable.ic_kaspa_logo),
                    title = stringResource(R.string.buysell_buy_with_debit_card),
                    subtitle = subtitle,
                    onClick = onBuyWithDebitCard,
                )
            } else {
                ActionSheetRow(
                    icon = Icons.Outlined.CreditCard,
                    title = stringResource(R.string.buysell_buy_with_debit_card),
                    subtitle = subtitle,
                    onClick = onBuyWithDebitCard,
                )
            }
        }
        if (onBuyKusdtCard != null) {
            ActionSheetRow(
                icon = rememberKusdtLogoPainter(),
                title = stringResource(R.string.wallet_buy_kusdt_card),
                subtitle = stringResource(R.string.buy7dc_pay_with_debit_card_sub),
                onClick = onBuyKusdtCard,
            )
        }
        if (onReceive != null) {
            ActionSheetRow(
                icon = Icons.Filled.QrCode,
                title = stringResource(R.string.receive_kaspa),
                subtitle = com.kachat.app.services.accountString(R.string.fund09c_receive_kaspa_sub),
                onClick = onReceive,
            )
        }
        if (onBuyWithCrypto == null && onBuyWithDebitCard == null && onBuyKusdtCard == null && onReceive == null) {
            Text(
                // mainnet: nothing offered in this country (iOS 5d764661)
                stringResource(if (KaspaNetwork.isTestnet) R.string.wallet_card_mainnet_only else R.string.appreview_buying_not_offered),
                color = colors.textSecondary,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

/** kUSDT's logo ([TokenIcon]: the USDT mark on USDT green, the small Kaspa logo at its corner) as
 *  a painter, for an action row's icon (iOS 09c9e601 `BuyKaspaSheet.kusdtLogo`). */
@Composable
internal fun rememberKusdtLogoPainter(): androidx.compose.ui.graphics.painter.Painter {
    val kaspa = painterResource(R.drawable.ic_kaspa_logo)
    val ring = LocalAppColors.current.background
    return remember(kaspa, ring) { KusdtLogoPainter(kaspa, ring) }
}

private class KusdtLogoPainter(
    private val kaspa: androidx.compose.ui.graphics.painter.Painter,
    private val ring: androidx.compose.ui.graphics.Color,
) : androidx.compose.ui.graphics.painter.Painter() {
    override val intrinsicSize: androidx.compose.ui.geometry.Size get() = androidx.compose.ui.geometry.Size.Unspecified

    override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() {
        val w = size.width
        val h = size.height
        val white = androidx.compose.ui.graphics.Color.White
        drawCircle(TokenIconGreen, radius = minOf(w, h) / 2f, center = androidx.compose.ui.geometry.Offset(w / 2f, h / 2f))
        // the bar, the stem through the ring and below it, and the ring (as TokenIcon draws them)
        drawRect(white, topLeft = androidx.compose.ui.geometry.Offset(w * 0.23f, h * 0.24f), size = androidx.compose.ui.geometry.Size(w * 0.54f, h * 0.13f))
        drawRect(white, topLeft = androidx.compose.ui.geometry.Offset(w * 0.425f, h * 0.37f), size = androidx.compose.ui.geometry.Size(w * 0.15f, h * 0.42f))
        drawOval(
            white,
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.17f, h * 0.415f),
            size = androidx.compose.ui.geometry.Size(w * 0.66f, h * 0.17f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.05f),
        )
        // the small Kaspa logo at the corner, ringed in the background
        val badge = w * 0.38f
        val left = w - badge + w * 0.06f
        val top = h - badge + h * 0.06f
        drawCircle(ring, radius = badge / 2f + w * 0.04f, center = androidx.compose.ui.geometry.Offset(left + badge / 2f, top + badge / 2f))
        translate(left, top) {
            with(kaspa) { draw(androidx.compose.ui.geometry.Size(badge, badge)) }
        }
    }
}

/**
 * A funding card's Buy Kaspa flow is on screen (iOS 824a30bb `BuyKaspaFlowPresence`). The card's
 * hosts (the chat composers, the "not enough funds" popups) keep the card while it is: the card
 * goes the moment the account is funded, and the flow's screens (deposit, Purchase Complete, Add
 * to Portfolio) would close with it.
 */
object BuyKaspaFlowPresence {
    private var holders by mutableIntStateOf(0)

    /** Snapshot state: reading it in composition redraws when it changes. */
    val isOpen: Boolean get() = holders > 0

    /** Counts the caller as an open flow while [active] and in composition. */
    @Composable
    fun Hold(active: Boolean) {
        if (!active) return
        DisposableEffect(Unit) {
            holders++
            onDispose { holders-- }
        }
    }
}

/** The state of one [BuyKaspaFlow]: [open] starts it. */
@Stable
class BuyKaspaFlowState {
    internal var showSheet by mutableStateOf(false)
    internal var swapStart by mutableStateOf<SwapStart?>(null)
    /** The debit card's own flow is showing (iOS `buyKaspaCover`). */
    internal var debitCardOpen by mutableStateOf(false)
    /** The order the debit card's flow opens on (one still on its way), null for a new one. */
    internal var debitCardResume by mutableStateOf<com.kachat.app.services.tokens.CardBuy?>(null)
    /** Receive Kaspa's Chatting Address QR (iOS 09c9e601 `showChattingQR`). */
    internal var chattingQrOpen by mutableStateOf(false)

    val isOpen: Boolean get() = showSheet || swapStart != null || debitCardOpen || chattingQrOpen

    /** The chooser on mainnet, straight to Buy Kaspa with Crypto elsewhere (iOS `BuyKaspaFlow`).
     *  [offersReceive] (the fund button, iOS 09c9e601): the chooser on every network, as it also
     *  offers Receive Kaspa. */
    fun open(isTestnet: Boolean = KaspaNetwork.isTestnet, offersReceive: Boolean = false) {
        if (offersReceive) {
            showSheet = true
            return
        }
        when (buyOpening(isTestnet)) {
            BuyOpening.CHOOSER -> showSheet = true
            BuyOpening.CRYPTO -> swapStart = SwapStart.BUY
        }
    }
}

@Composable
fun rememberBuyKaspaFlowState(): BuyKaspaFlowState = remember { BuyKaspaFlowState() }

/**
 * Buy Kaspa from a chat's "Fund your chatting address" card (iOS 824a30bb `BuyKaspaFlow`,
 * `.buyKaspaFlow(isPresented:toChatting:)`): the half sheet of Buy Kaspa with Crypto or with Debit
 * Card on mainnet, straight to crypto elsewhere, and the screens each opens, full screen in their
 * own window (the card sits inside a chat's composer). [toChatting]: bought Kaspa is set to land on
 * the Chatting Address. Holds [BuyKaspaFlowPresence] while anything of it shows.
 */
@Composable
fun BuyKaspaFlow(
    state: BuyKaspaFlowState,
    toChatting: Boolean = false,
    /** The sheet also offers Receive Kaspa (the fund button, iOS 09c9e601 `offersReceive`). */
    offersReceive: Boolean = false,
) {
    BuyKaspaFlowPresence.Hold(state.isOpen)
    val tracker = rememberCardBuyTracker()
    val swapService = androidx.hilt.navigation.compose.hiltViewModel<com.kachat.app.viewmodels.SwapViewModel>().service
    val followedBuy by tracker.buy.collectAsState()
    val openSwapForm: (com.kachat.app.services.tokens.TrestlyTarget, Long) -> Unit = { target, units ->
        swapService.prepareKusdtSell(target, units)
        state.swapStart = SwapStart.FORM
    }
    if (state.showSheet) {
        BuyKaspaSheet(
            onDismiss = { state.showSheet = false },
            // mainnet only: ChangeNOW's payout and refund on testnet would be kaspatest: addresses (iOS 1c54aa68,
            // audit 2026-12-10-5 M2)
            onBuyWithCrypto = if (BuyKaspaOffer.offersCrypto) {
                {
                    state.showSheet = false
                    state.swapStart = SwapStart.BUY
                }
            } else null,
            onBuyWithDebitCard = if (DebitCardBuyOffer.isOffered()) {
                {
                    state.showSheet = false
                    DebitCardBuy.open(tracker, openSwap = openSwapForm, openPage = { resume ->
                        state.debitCardResume = resume
                        state.debitCardOpen = true
                    })
                }
            } else null,
            // a Buy Kaspa order's stage only (iOS 46bde0ad, audit 2026-12-01-2 L7)
            debitCardSubtitle = DebitCardBuy.kaspaOrderLine(followedBuy),
            onReceive = if (offersReceive) {
                {
                    state.showSheet = false
                    state.chattingQrOpen = true
                }
            } else null,
        )
    }
    if (state.chattingQrOpen) {
        // the Chatting Address QR, as Wallet's Receive shows it, with Done (iOS 09c9e601)
        val walletViewModel = androidx.hilt.navigation.compose.hiltViewModel<com.kachat.app.viewmodels.WalletViewModel>()
        val chatting by walletViewModel.address.collectAsState()
        val chattingSompi by walletViewModel.balanceSompi.collectAsState()
        com.kachat.app.ui.screens.QrPageSheet(onDismiss = { state.chattingQrOpen = false }, white = false) {
            com.kachat.app.ui.screens.ChattingAddressQrPage(
                address = chatting ?: "",
                balanceSompi = chattingSompi,
                dismiss = com.kachat.app.ui.screens.QrPageDismiss.DONE,
                onDismiss = { state.chattingQrOpen = false },
            )
        }
    }
    state.swapStart?.let { start ->
        FullScreenCoverDialog(onDismiss = { state.swapStart = null }) {
            SwapScreen(start = start, onDone = { state.swapStart = null }, buyToChatting = toChatting)
        }
    }
    if (state.debitCardOpen) {
        FullScreenCoverDialog(onDismiss = { state.debitCardOpen = false }) {
            BuyKaspaScreen(
                resume = state.debitCardResume,
                onClose = { state.debitCardOpen = false },
                // the kUSDT landed: Buy Kaspa with it takes the page's place
                onSwapToKaspa = { target, units ->
                    state.debitCardOpen = false
                    openSwapForm(target, units)
                },
                preferChatting = toChatting,
            )
        }
    }
}

/**
 * An iOS `.fullScreenCover` from somewhere that isn't a whole screen (a chat's funding card): its
 * own full-screen window, the app's background, a toast host of its own, back closes it.
 */
@Composable
fun FullScreenCoverDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
    ) {
        // the window over the whole screen, into the camera cutout too (owner's photo,
        // 2026-11-29: Cancel / Continue hung off the bottom on a phone with a cutout)
        com.kachat.app.ui.screens.ForceFullScreenDialogWindow()
        Box(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
            content()
            IosToastHost()
        }
    }
}

