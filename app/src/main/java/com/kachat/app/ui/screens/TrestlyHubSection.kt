package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.screens.tokens.SwapStablecoinsSheet
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.WalletViewModel

/**
 * Trestly's own website, a Kaspa Hub section (iOS 62f2b6ae `TrestlySection`, owner 2026-12-17): K offers no exchange of
 * its own any more (App Review 3.1.5(iii)), only this. One of your addresses is connected to the site (iOS
 * `TrestlyConnectSheet`, here [SwapStablecoinsSheet] opened on kUSDT), and every trade it asks for is approved in K first
 * ([com.kachat.app.ui.screens.tokens.TrestlyApprovalSheet]). Hidden where Trestly's terms say it can't operate
 * ([com.kachat.app.services.ExchangeAvailability.Feature.TRESTLY_SITE], [com.kachat.app.ui.DockLayout.visibleHub]).
 */
@Composable
fun TrestlySection(walletViewModel: WalletViewModel) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    var connecting by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(colors.background)) {
        // the balance in the middle of the bar, as iOS's `BalanceToolbarLabel`
        HubSectionTopBar(onBack = null)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.weight(1f).fillMaxWidth().padding(bottom = LocalDockInset.current),
        ) {
            Spacer(Modifier.weight(1f))
            Icon(AppTab.TRESTLY.hubIcon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(54.dp))
            Text("Trestly", color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.appreview_trestly_section_text),
                color = colors.textSecondary,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 28.dp),
            )
            Spacer(Modifier.weight(1f))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(CircleShape)
                    .background(KaspaTeal)
                    .clickable(role = Role.Button) {
                        haptic(IosHaptic.IMPACT_LIGHT)
                        connecting = true
                    },
            ) {
                Text(stringResource(R.string.kp_open_trestly), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
    // a route elsewhere closes it (iOS `.closesOnRoute`)
    OnHubSectionLeft { connecting = false }
    if (connecting) {
        // the address the site works with, then the site itself (iOS `TrestlyConnectSheet(token: .kusdt)`)
        SwapStablecoinsSheet(walletViewModel = walletViewModel, onDismissed = { connecting = false }, startToken = WalletToken.KUSDT)
    }
}
