package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.WalletService
import com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence
import com.kachat.app.ui.theme.KaspaTeal
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface FundChattingAddressDeps {
    fun walletService(): WalletService
    /** The Chatting Address a tap on the balance copies (iOS c0c4ee64). */
    fun walletManager(): com.kachat.app.services.WalletManager
}

/**
 * Whether the top bar shows Tap To Fund Your Chatting Address in place of the balance (iOS
 * 09c9e601 `FundOrBalance`): a chatting balance known to be exactly 0, never while it's still
 * loading (null); and while its QR code or a Buy flow is open (audit 2026-11-28 H1), since the button
 * hosts the QR and the Kaspa arriving on it would otherwise swap the button out and close it.
 */
internal fun showsFundButton(chattingSompi: Long?, buyFlowOpen: Boolean): Boolean =
    chattingSompi == 0L || buyFlowOpen

/**
 * The top bar's chatting balance ([balance]), or the fund button at 0 KAS (iOS 09c9e601
 * `FundOrBalance`). Reads the chatting balance itself, so every top bar that shows it does this.
 * A tap on the balance copies the Chatting Address, on every screen that shows it, and the app's toast says what was
 * copied (iOS c0c4ee64, owner 2026-12-14: in place of copying the figure).
 */
@Composable
fun FundOrBalance(
    /** Wallet's eye, for a wallet-only account's total (iOS 5.6). */
    isMasked: Boolean = false,
    balance: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val deps = remember {
        runCatching {
            dagger.hilt.android.EntryPointAccessors.fromApplication(context.applicationContext, FundChattingAddressDeps::class.java)
        }.getOrNull()
    }
    val walletService = remember(deps) { deps?.let { runCatching { it.walletService() }.getOrNull() } }
    if (walletService == null) {
        balance()
        return
    }
    val sompi by walletService.balance.collectAsState()
    val known by walletService.balanceKnown.collectAsState()
    val walletOnly by com.kachat.app.services.WalletOnly.on.collectAsState()
    if (walletOnly) {
        // everything the account holds, and nothing to fund (iOS 5.6, owner 2026-12-16)
        TotalKaspaLabel(isMasked = isMasked)
    } else if (showsFundButton(sompi.takeIf { known }, BuyKaspaFlowPresence.isOpen)) {
        FundChattingAddressButton()
    } else {
        val haptic = com.kachat.app.util.rememberHaptics()
        val copiedLabel = androidx.compose.ui.res.stringResource(R.string.copy_address)
        androidx.compose.foundation.layout.Box(
            Modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClickLabel = copiedLabel,
                    role = androidx.compose.ui.semantics.Role.Button,
                ) {
                    val address = deps?.let { runCatching { it.walletManager().getActiveAccount()?.address }.getOrNull() }
                        ?: return@clickable
                    copyChattingAddress(context, address)
                    haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                },
        ) { balance() }
    }
}

/** "kaspa:xxxx...xxxx": the prefix, then the payload's first and last four (iOS c0c4ee64, owner 2026-12-14). Pure. */
internal fun chattingAddressCopiedShort(address: String): String {
    val parts = address.split(':', limit = 2)
    return if (parts.size == 2 && parts[1].length > 8) "${parts[0]}:${parts[1].take(4)}...${parts[1].takeLast(4)}" else address
}

/** The balance tapped: the Chatting Address on the clipboard, and the toast over the tabs, 2 s (iOS `AppToast`). */
private fun copyChattingAddress(context: android.content.Context, address: String) {
    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Kaspa address", address))
    IosToasts.show(context.getString(R.string.w56_chatting_address_copied, chattingAddressCopiedShort(address)), durationMs = 2_000L)
}

/**
 * Tap To Fund Your Chatting Address (iOS 09c9e601 `FundChattingAddressButton`, owner 2026-11-28):
 * a tinted capsule, the whole of it tappable, opening the Chatting Address's QR code itself, to be paid
 * or copied, its balance following what lands (iOS 0cfb9cd4 `FundingQRSheet`, owner 2026-12-26; a half
 * sheet of ways to buy came first before).
 */
@Composable
fun FundChattingAddressButton(modifier: Modifier = Modifier) {
    val haptic = com.kachat.app.util.rememberHaptics()
    var showQr by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(KaspaTeal.copy(alpha = 0.16f))
            .border(1.dp, KaspaTeal.copy(alpha = 0.45f), shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                showQr = true
            }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_kaspa_logo),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(15.dp),
        )
        // wraps to a second line rather than cutting "Address" off (iOS 1e8a5e22, owner 2026-12-06)
        androidx.compose.material3.Text(
            stringResource(R.string.fund09c_tap_to_fund),
            color = KaspaTeal,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
    }
    // the button stays while its screen is up, Kaspa landing or not ([FundOrBalance])
    BuyKaspaFlowPresence.Hold(showQr)
    if (showQr) {
        val walletViewModel = androidx.hilt.navigation.compose.hiltViewModel<com.kachat.app.viewmodels.WalletViewModel>()
        val chatting by walletViewModel.address.collectAsState()
        val chattingSompi by walletViewModel.balanceSompi.collectAsState()
        QrPageSheet(onDismiss = { showQr = false }, white = false) {
            ChattingAddressQrPage(
                address = chatting ?: "",
                balanceSompi = chattingSompi,
                dismiss = QrPageDismiss.DONE,
                onDismiss = { showQr = false },
            )
        }
    }
}
