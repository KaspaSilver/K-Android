package com.kachat.app.ui.screens.tokens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.kachat.app.R
import com.kachat.app.ui.screens.ActionSheetContainer
import com.kachat.app.ui.screens.ActionSheetRow
import com.kachat.app.ui.screens.IosToastHost
import com.kachat.app.ui.theme.LocalAppColors

/**
 * A funding card's Buy as a half sheet (iOS cf8b57dd `BuyKaspaSheet`): Buy Kaspa with Crypto, and on
 * the fund button Receive Kaspa. (Buy Kaspa with Debit Card and Buy kUSDT with Debit Card were here
 * until Trestly closed, iOS cf8b57dd.) Each choice closes the sheet itself ([onDismiss] is for a
 * swipe or a tap outside).
 */
@Composable
fun BuyKaspaSheet(
    onDismiss: () -> Unit,
    /** Buy Kaspa with Crypto (ChangeNOW). */
    onBuyWithCrypto: (() -> Unit)?,
    /** Tap To Fund Your Chatting Address (iOS 09c9e601 `onReceive`): the Chatting Address's QR, to
     *  be paid by someone or to copy it. Null elsewhere. */
    onReceive: (() -> Unit)? = null,
    /** The sheet's title; null is "Buy Kaspa". */
    title: String? = null,
) {
    ActionSheetContainer(
        title = title ?: stringResource(R.string.buysell_buy_kaspa),
        subtitle = null,
        onDismiss = onDismiss,
    ) {
        BuyKaspaChoices(onBuyWithCrypto = onBuyWithCrypto, onReceive = onReceive)
    }
}

/** Buy's rows alone (iOS cf8b57dd `BuyKaspaSheet(showsTitle: false)`), for a sheet that has its own
 *  title and margins: Buy Kaspa with Crypto and Receive Kaspa, where offered. */
@Composable
fun BuyKaspaChoices(
    onBuyWithCrypto: (() -> Unit)? = null,
    onReceive: (() -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        // the Kaspa logo, not Bitcoin's (iOS 09c9e601): it's Kaspa you're buying
        if (onBuyWithCrypto != null) {
            ActionSheetRow(
                icon = painterResource(R.drawable.ic_kaspa_logo),
                title = stringResource(R.string.buysell_buy_with_crypto),
                // no kUSDT in the example since Trestly closed (iOS cf8b57dd)
                subtitle = stringResource(R.string.swapcf8b_buy_with_crypto_sub),
                onClick = onBuyWithCrypto,
            )
        }
        if (onReceive != null) {
            ActionSheetRow(
                icon = Icons.Filled.QrCode,
                title = stringResource(R.string.receive_kaspa),
                subtitle = stringResource(R.string.fund09c_receive_kaspa_sub),
                onClick = onReceive,
            )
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
    /** Receive Kaspa's Chatting Address QR (iOS 09c9e601 `showChattingQR`). */
    internal var chattingQrOpen by mutableStateOf(false)

    val isOpen: Boolean get() = showSheet || swapStart != null || chattingQrOpen

    /** Straight to Buy Kaspa with Crypto; [offersReceive] (the fund button, iOS 09c9e601): the half
     *  sheet, as it also offers Receive Kaspa (iOS cf8b57dd `BuyKaspaFlow`: the debit card's chooser
     *  on mainnet went with Trestly). */
    fun open(offersReceive: Boolean = false) {
        if (offersReceive) showSheet = true else swapStart = SwapStart.BUY
    }
}

@Composable
fun rememberBuyKaspaFlowState(): BuyKaspaFlowState = remember { BuyKaspaFlowState() }

/**
 * Buy Kaspa from a chat's "Fund your chatting address" card (iOS cf8b57dd `BuyKaspaFlow`,
 * `.buyKaspaFlow(isPresented:toChatting:offersReceive:)`): straight to Buy Kaspa with Crypto, or a
 * half sheet of it and Receive Kaspa when that's offered too, and the screens each opens, full
 * screen in their own window (the card sits inside a chat's composer). [toChatting]: bought Kaspa
 * is set to land on the Chatting Address. Holds [BuyKaspaFlowPresence] while anything of it shows.
 * (Buy Kaspa with Debit Card was offered here until Trestly closed, iOS cf8b57dd.)
 */
@Composable
fun BuyKaspaFlow(
    state: BuyKaspaFlowState,
    toChatting: Boolean = false,
    /** The sheet also offers Receive Kaspa (the fund button, iOS 09c9e601 `offersReceive`). */
    offersReceive: Boolean = false,
) {
    BuyKaspaFlowPresence.Hold(state.isOpen)
    if (state.showSheet) {
        BuyKaspaSheet(
            onDismiss = { state.showSheet = false },
            onBuyWithCrypto = {
                state.showSheet = false
                state.swapStart = SwapStart.BUY
            },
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

