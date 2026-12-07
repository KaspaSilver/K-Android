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
import androidx.compose.runtime.remember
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
import com.kachat.app.ui.screens.tokens.BuyKaspaFlow
import com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence
import com.kachat.app.ui.screens.tokens.rememberBuyKaspaFlowState
import com.kachat.app.ui.theme.KaspaTeal
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface FundChattingAddressDeps {
    fun walletService(): WalletService
}

/**
 * Whether the top bar shows Tap To Fund Your Chatting Address in place of the balance (iOS
 * 09c9e601 `FundOrBalance`): a chatting balance known to be exactly 0, never while it's still
 * loading (null); and while a Buy flow is open (audit 2026-11-28 H1), since the button hosts that
 * flow and the Kaspa arriving mid-purchase would otherwise swap it out and close the deposit
 * screen or Purchase Complete with it.
 */
internal fun showsFundButton(chattingSompi: Long?, buyFlowOpen: Boolean): Boolean =
    chattingSompi == 0L || buyFlowOpen

/**
 * The top bar's chatting balance ([balance]), or the fund button at 0 KAS (iOS 09c9e601
 * `FundOrBalance`). Reads the chatting balance itself, so every top bar that shows it does this.
 */
@Composable
fun FundOrBalance(balance: @Composable () -> Unit) {
    val context = LocalContext.current
    val walletService = remember {
        runCatching {
            dagger.hilt.android.EntryPointAccessors
                .fromApplication(context.applicationContext, FundChattingAddressDeps::class.java)
                .walletService()
        }.getOrNull()
    }
    if (walletService == null) {
        balance()
        return
    }
    val sompi by walletService.balance.collectAsState()
    val known by walletService.balanceKnown.collectAsState()
    if (showsFundButton(sompi.takeIf { known }, BuyKaspaFlowPresence.isOpen)) {
        FundChattingAddressButton()
    } else {
        balance()
    }
}

/**
 * Tap To Fund Your Chatting Address (iOS 09c9e601 `FundChattingAddressButton`, owner 2026-11-28):
 * a tinted capsule, the whole of it tappable, opening the Buy half sheet (Buy Kaspa with Crypto,
 * with Debit Card on mainnet, and Receive Kaspa: the Chatting Address QR), buying landing on the
 * Chatting Address.
 */
@Composable
fun FundChattingAddressButton(modifier: Modifier = Modifier) {
    val haptic = com.kachat.app.util.rememberHaptics()
    val buyKaspa = rememberBuyKaspaFlowState()
    val shape = RoundedCornerShape(50)
    Row(
        modifier = modifier
            .heightIn(min = 40.dp)
            .clip(shape)
            .background(KaspaTeal.copy(alpha = 0.16f))
            .border(1.dp, KaspaTeal.copy(alpha = 0.45f), shape)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                buyKaspa.open(offersReceive = true)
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
    BuyKaspaFlow(buyKaspa, toChatting = true, offersReceive = true)
}
