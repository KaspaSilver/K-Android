package com.kachat.app.ui

/**
 * Routes a notification or link left waiting for a screen belong to the account that was signed
 * in: Log Out (an account switch is one) and Delete Account drop them, or the next account opened
 * them (iOS 1e8a5e22 `PendingRoutes.clearForSignOut`, audit 2026-12-06 L23). Kaspa Hub's
 * sections and gift or invite links, which wait for a sign-in on purpose, stay. (The kUSDT route
 * that lived on WalletViewModel left with kUSDT, iOS cf8b57dd.)
 */
object PendingRoutes {
    fun clearForSignOut() {
        KaPostsFeature.clearPending()
        com.kachat.app.ui.screens.KaPostsDeepLink.pendingOpenNotifications.value = false
        com.kachat.app.ui.screens.NotificationsRoute.pending.value = false
        com.kachat.app.services.covenants.GiftsRoute.pending.value = false
        com.kachat.app.services.covenants.GiftRequestRoute.pending.value = false
        // a gift request's notification, the old account's (iOS bf7867f7)
        com.kachat.app.services.covenants.GiftRequestChatRoute.pending.value = null
        com.kachat.app.services.covenants.GiftOpenedChatRoute.pending.value = null
        // (MoneyRulesRoute left with iOS 52d9b709: a covenant's notification opens Kaspa Hub > Covenants, a Hub section)
        OwnAddressRoute.pending.value = null
        com.kachat.app.ui.screens.PublicChatJumpRoute.pending.value = null
        com.kachat.app.ui.screens.MentionGroupRoute.pending.value = null
        // a tapped .kachat name notification, kapay://market and Claim a Name's tab switch were
        // the old account's too (audit 2026-12-07 L33)
        com.kachat.app.ui.screens.KachatDeepLink.pendingName.value = null
        com.kachat.app.ui.screens.KachatDeepLink.pendingTab.value = false
        com.kachat.app.ui.screens.KachatDeepLink.pendingMarketplace.value = false
    }
}
