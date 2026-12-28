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
        // a gift request's notification, the old account's (iOS bf7867f7)
        com.kachat.app.services.covenants.GiftRequestChatRoute.pending.value = null
        com.kachat.app.services.covenants.GiftOpenedChatRoute.pending.value = null
        // (MoneyRulesRoute left with iOS 52d9b709: a covenant's notification opens Kaspa Hub > Covenants, a Hub section)
        OwnAddressRoute.pending.value = null
        // a waiting payment's Raise the Fee, the old account's (iOS 47463893)
        com.kachat.app.ui.screens.SlowSendRoute.pending.value = null
        com.kachat.app.ui.screens.PublicChatJumpRoute.pending.value = null
        com.kachat.app.ui.screens.MentionGroupRoute.pending.value = null
        // a tapped .kachat name notification, kapay://market and Claim a Name's tab switch were
        // the old account's too (audit 2026-12-07 L33)
        com.kachat.app.ui.screens.KachatDeepLink.pendingName.value = null
        com.kachat.app.ui.screens.KachatDeepLink.pendingTab.value = false
        com.kachat.app.ui.screens.KachatDeepLink.pendingMarketplace.value = false
        // the public chats tip's Add Public Chat, not yet taken by Chats (iOS 63daa3ed `AddPublicChatRoute`)
        com.kachat.app.ui.screens.AddPublicChatRoute.pending.value = false
        // the Explorer page (and its wait for a game), Message Requests and an arcade challenge left waiting (iOS 7d3fc478,
        // audit 2026-12-08-3 L27)
        com.kachat.app.services.explorer.ExplorerDeepLink.clearForSignOut()
        // a Kasshi link's page and where its X goes back to (iOS 1c54aa68 `KasshiRoute.clearForSignOut`)
        KasshiRoute.clearForSignOut()
        com.kachat.app.ui.screens.MessageRequestsDeepLink.consumePending()
        com.kachat.app.services.arcade.ArcadeLinkRouter.challenge.value = null
        // a profile, room or bot game staged and not yet opened (iOS 7d3fc478, audit 2026-12-07-2 L16)
        com.kachat.app.ui.screens.ProfileDeepLink.consumePending()
        com.kachat.app.ui.screens.BroadcastDeepLink.consumePending()
        com.kachat.app.services.chess.ChessBotLinkRouter.challenge.value = null
        // a payment request left waiting (iOS 7d3fc478, audit 2026-12-07-4 L21; Android has no InsideTabRoute to clear: an
        // inside-tab route navigates at once)
        com.kachat.app.ui.screens.PaymentRequestRouter.clearForSignOut()
        // and Invites asked for by an invite's notification (iOS 7d3fc478 `InvitesRoute`)
        com.kachat.app.services.covenants.InvitesRoute.pending.value = false
        // the gifts' follow belonged to the account leaving: woken, it finds it gone and ends (iOS 7d3fc478 `stopFollowing`,
        // audit 2026-12-07-4 L1)
        com.kachat.app.services.covenants.GiftLinkWatch.stopFollowing()
        // Kaspa received, the old account's (iOS f4e704f4 `ReceivedBanner.clear`)
        com.kachat.app.ui.components.ReceivedBanner.clear()
    }
}
