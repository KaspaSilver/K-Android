package com.kachat.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.kachat.app.services.tokens.TrestlyTarget
import com.kachat.app.services.tokens.WalletToken
import com.kachat.app.ui.HubRouter
import com.kachat.app.ui.screens.tokens.TrestlyBrowserScreen
import com.kachat.app.ui.screens.tokens.TrestlyConnectPage
import com.kachat.app.ui.screens.tokens.TrestlyRoute
import com.kachat.app.viewmodels.TokenViewModel
import com.kachat.app.viewmodels.WalletViewModel

/**
 * Trestly's own website, a Kaspa Hub section (iOS 62f2b6ae, owner 2026-12-17): K offers no exchange of its own any more
 * (App Review 3.1.5(iii)), only this. It opens straight on which address to connect ([TrestlyConnectPage], iOS 5.7
 * `TrestlyConnectSheet(isSection: true)`, owner 2026-12-30: no page before it), and every trade the site asks for is
 * approved in K first ([com.kachat.app.ui.screens.tokens.TrestlyApprovalSheet]). Cancel, and Done on the site, go back to
 * Kaspa Hub. Hidden where Trestly's terms say it can't operate
 * ([com.kachat.app.services.ExchangeAvailability.Feature.TRESTLY_SITE], [com.kachat.app.ui.DockLayout.visibleHub]).
 */
@Composable
fun TrestlySection(
    walletViewModel: WalletViewModel,
    tokenViewModel: TokenViewModel = androidx.hilt.navigation.compose.hiltViewModel(),
) {
    var openTarget by remember { mutableStateOf<TrestlyTarget?>(null) }
    var isDone by remember { mutableStateOf(false) }
    TrestlyConnectPage(
        token = WalletToken.KUSDT,
        tokenWallet = tokenViewModel.wallet,
        walletViewModel = walletViewModel,
        onCancel = { HubRouter.close() },
        onOpen = { openTarget = it },
        isSection = true,
    )
    // a route elsewhere closes it (iOS `.closesOnRoute`)
    OnHubSectionLeft { openTarget = null }
    openTarget?.let { target ->
        IosFullSheet(
            onDismissed = {
                openTarget = null
                if (isDone) {
                    isDone = false
                    HubRouter.close()
                }
            },
            swipeToDismiss = false,
        ) { close ->
            TrestlyBrowserScreen(target) {
                isDone = true
                close()
                TrestlyRoute.done.tryEmit(Unit)
            }
        }
    }
}
