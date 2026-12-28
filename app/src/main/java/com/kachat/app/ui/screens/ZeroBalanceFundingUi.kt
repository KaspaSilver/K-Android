package com.kachat.app.ui.screens

import androidx.compose.foundation.Image
import com.kachat.app.ui.theme.iosGlass
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.showAddressCopiedToast
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// Zero-balance funding gate — shared by the 1:1 chat thread, group chat thread, broadcast rooms
// (dimmed composer + floating card) and KaPosts (dialog instead of the post/reply composer).
// ---------------------------------------------------------------------------------------------

/** One screen's view of the zero-balance chat funding gate: [active] is true only while the
 *  chatting (identity) address balance is a *confirmed* 0 KAS — never while it's still
 *  unknown/loading — and [chattingAddress] is the address the funding card offers to fund. */
data class ZeroBalanceFundingGate(val active: Boolean, val chattingAddress: String?)

/** Observes [ChatViewModel.chattingBalanceGateActive] for the calling screen and keeps it
 *  honest: fetches a fresh chatting-address balance once on entry; then, while the gate shows and
 *  the screen is really in front (resumed, its Hub section showing), re-reads it when the chatting
 *  address's funds arrive ([ChatViewModel.ownAddressUtxoActivityEvents]) and, as a fallback, on the
 *  shared [com.kachat.app.services.ForegroundBeat] (30 s, 60 s metered). Never in the background or
 *  a hidden Hub section: it used to poll the node every 10 s there too (audit 2026-11-25 R2, B8). */
@Composable
fun rememberZeroBalanceFundingGate(): ZeroBalanceFundingGate {
    val chatViewModel: ChatViewModel = hiltViewModel()
    val walletViewModel: WalletViewModel = hiltViewModel()
    val active by chatViewModel.chattingBalanceGateActive.collectAsState()
    val address by walletViewModel.address.collectAsState()
    val running = rememberScreenRunning()
    LaunchedEffect(Unit) { chatViewModel.refreshChattingBalance() }
    ZeroBalanceFundingRefresh(active && running, chatViewModel.ownAddressUtxoActivityEvents) {
        chatViewModel.refreshChattingBalance()
    }
    return ZeroBalanceFundingGate(active, address)
}

/** While [enabled]: [refresh] after each own-address balance change (the bursts coalesced, as
 *  WalletScreen does) and on every [com.kachat.app.services.ForegroundBeat] as a fallback. Shared
 *  with the .kachat profile-save "not enough funds" popup. */
@Composable
internal fun ZeroBalanceFundingRefresh(
    enabled: Boolean,
    activity: kotlinx.coroutines.flow.Flow<Set<String>>,
    refresh: suspend () -> Unit,
) {
    val latestRefresh by androidx.compose.runtime.rememberUpdatedState(refresh)
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        launch {
            activity.collectLatest {
                delay(500L)
                latestRefresh()
            }
        }
        while (true) {
            com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(FUNDING_GATE_BEAT_OFFSET_MS)
            latestRefresh()
        }
    }
}

/** Where in the shared beat the funding fallback reads the balance (the other loops sit at 0-2 s). */
internal const val FUNDING_GATE_BEAT_OFFSET_MS = 1_500L

/** Dims a composer the way iOS does - `.grayscale(1)` then `.opacity(0.45)` - and makes it inert
 *  while [active]. Consuming every pointer event in the Initial pass keeps all descendants
 *  (including a text field's own focus/keyboard handling) from ever seeing the touch, without
 *  restructuring the composer variants underneath. The grey is drawn through one offscreen layer
 *  with a zero-saturation colour filter, which every Android version can draw. Chain it after
 *  background() so only the controls dim, not the bar's background strip. */
fun Modifier.zeroBalanceComposerGate(active: Boolean): Modifier =
    if (active) {
        this
            .drawWithCache {
                val paint = androidx.compose.ui.graphics.Paint().apply {
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
                        androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }
                    )
                    alpha = 0.45f
                }
                onDrawWithContent {
                    drawIntoCanvas { canvas ->
                        canvas.saveLayer(androidx.compose.ui.geometry.Rect(androidx.compose.ui.geometry.Offset.Zero, size), paint)
                        drawContent()
                        canvas.restore()
                    }
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                }
            }
    } else {
        this
    }

/** The funding-gate card itself (iOS ZeroBalanceFundingCardView): the headline in subheadline
 *  semibold, a 140 QR of the chatting address on a white plate (padded 8, corners 12 - the white
 *  is what keeps it scannable in dark mode), then the address in caption2 monospaced beside a
 *  copy button, then Buy Kaspa (iOS 824a30bb: the Wallet's Buy choices, landing on the Chatting
 *  Address), 14 between each, padded 16 on glassBackground(cornerRadius: 20). [title] is the
 *  headline; null = "Fund your chatting address to start chatting" (iOS 2b45d6e). Hosts keep the
 *  card while its Buy flow is open ([com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence]). */
@Composable
fun ZeroBalanceFundingCard(walletAddress: String?, modifier: Modifier = Modifier, title: String? = null) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val buyKaspa = com.kachat.app.ui.screens.tokens.rememberBuyKaspaFlowState()
    com.kachat.app.ui.screens.tokens.BuyKaspaFlow(buyKaspa, toChatting = true)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .iosGlass(cornerRadius = 20.dp)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(
            title ?: stringResource(R.string.fund_your_chatting_address_to_start),
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            textAlign = TextAlign.Center
        )
        walletAddress?.let { gateAddress ->
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White)
                    .padding(8.dp)
            ) {
                Image(
                    painter = rememberQrBitmapPainter(gateAddress),
                    contentDescription = stringResource(R.string.qr_code),
                    modifier = Modifier.size(140.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = gateAddress,
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Start,
                    modifier = Modifier.weight(1f, fill = false)
                )
                // doc.on.doc at 14 semibold in the accent colour, padded 6 on a 10-corner glass.
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .iosGlass(cornerRadius = 10.dp)
                        .clickable {
                            clipboard.setText(AnnotatedString(gateAddress))
                            showAddressCopiedToast(context, gateAddress)
                        }
                        .padding(6.dp)
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = stringResource(R.string.copy_address),
                        tint = KaspaTeal,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
        // Buy Kaspa (iOS 824a30bb): Label("Buy Kaspa", systemImage: "plus"), subheadline semibold,
        // black on an accent capsule 44 high. Only where there's something to buy with, by country (iOS 5d764661).
        if (com.kachat.app.ui.screens.tokens.BuyKaspaOffer.offersBuying) Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(KaspaTeal)
                .clickable {
                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                    buyKaspa.open()
                },
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp))
            Text(
                stringResource(R.string.buysell_buy_kaspa),
                color = Color.Black,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
            )
        }
    }
}

/** [ZeroBalanceFundingCard] as a standalone dialog — KaPosts shows this instead of opening the
 *  post/reply composer while the gate is active (there's no persistent composer to dim there).
 *  Also the "not enough funds" popup of a profile save, with its own [title] (iOS 2b45d6e). */
@Composable
fun ZeroBalanceFundingDialog(walletAddress: String?, onDismiss: () -> Unit, title: String? = null) {
    Dialog(onDismissRequest = onDismiss) {
        ZeroBalanceFundingCard(walletAddress = walletAddress, modifier = Modifier.fillMaxWidth(), title = title)
    }
}

/**
 * A chat with nothing on the Chatting Address (iOS 4b37172c `ChatFundingBanner`, owner 2026-12-05:
 * the card over the composer gated too much): a slim banner under the chat's header, so every
 * message stays in view and tappable, with Show QR (the Chatting Address's QR, a tap anywhere copies
 * it) and Buy Kaspa (landing on the Chatting Address). 1:1 chats, groups and public chats; the
 * composer stays off until there's Kaspa, and the banner goes by itself then. Hosts keep it while its
 * Buy flow is open ([com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence]).
 */
@Composable
fun ChatFundingBanner(modifier: Modifier = Modifier) {
    val walletViewModel: WalletViewModel = hiltViewModel()
    val address by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val buyKaspa = com.kachat.app.ui.screens.tokens.rememberBuyKaspaFlowState()
    com.kachat.app.ui.screens.tokens.BuyKaspaFlow(buyKaspa, toChatting = true)
    var showQr by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, com.kachat.app.ui.theme.KPalette.hairline, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            stringResource(R.string.fund_your_chatting_address_to_start),
            color = colors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 15.sp,
            textAlign = TextAlign.Center,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            // Show QR: accent on the accent at 16%
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(KaspaTeal.copy(alpha = 0.16f))
                    .clickable {
                        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                        showQr = true
                    },
            ) {
                Icon(Icons.Filled.QrCode, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.s709_show_qr), color = KaspaTeal, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
            }
            // Buy Kaspa: black on the accent; only where there's something to buy with, by country (iOS 5d764661)
            if (com.kachat.app.ui.screens.tokens.BuyKaspaOffer.offersBuying) Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(KaspaTeal)
                    .clickable {
                        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                        buyKaspa.open()
                    },
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = Color.Black, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.buysell_buy_kaspa), color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
            }
        }
    }
    val qrAddress = address
    // The QR up holds the banner as its Buy flow does: Kaspa landing under it no longer takes the banner,
    // and the QR with it, away (iOS b4ca4a7b `ChatFundingQRPresence`, audit 2026-12-05-2 L21).
    com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence.Hold(showQr && !qrAddress.isNullOrEmpty())
    if (showQr && !qrAddress.isNullOrEmpty()) {
        // the Chatting Address's QR with Done, as the Buy flow's Receive shows it
        QrPageSheet(onDismiss = { showQr = false }, white = false) {
            ChattingAddressQrPage(
                address = qrAddress,
                balanceSompi = balanceSompi,
                dismiss = QrPageDismiss.DONE,
                onDismiss = { showQr = false },
            )
        }
    }
}
