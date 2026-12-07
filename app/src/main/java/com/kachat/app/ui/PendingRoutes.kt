package com.kachat.app.ui

/**
 * Routes a notification or link left waiting for a screen belong to the account that was signed
 * in: Log Out (an account switch is one) and Delete Account drop them, or the next account opened
 * them (iOS 1e8a5e22 `PendingRoutes.clearForSignOut`, audit 2026-12-06 L23). Kaspa Hub's
 * sections and gift or invite links, which wait for a sign-in on purpose, stay. The kUSDT route
 * lives on [com.kachat.app.viewmodels.WalletViewModel] and is cleared there.
 */
object PendingRoutes {
    fun clearForSignOut() {
        KaPostsFeature.clearPending()
        com.kachat.app.ui.screens.KaPostsDeepLink.pendingOpenNotifications.value = false
        com.kachat.app.ui.screens.NotificationsRoute.pending.value = false
        com.kachat.app.services.covenants.GiftsRoute.pending.value = false
        com.kachat.app.services.covenants.GiftRequestRoute.pending.value = false
        com.kachat.app.services.covenants.MoneyRulesRoute.pending.value = false
        OwnAddressRoute.pending.value = null
        com.kachat.app.ui.screens.PublicChatJumpRoute.pending.value = null
        com.kachat.app.ui.screens.MentionGroupRoute.pending.value = null
    }
}
