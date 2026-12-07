package com.kachat.app.ui

import com.kachat.app.ui.screens.WalletRoutes
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which tab lights for a pushed page (audit 2026-12-07 M3, L30) and what a gift route opens (L31). */
class DockOwnerRoutesTest {

    @Test
    fun `an address's history from Manage Addresses is Wallet's (M3)`() {
        assertEquals("spending_address_detail/{index}", SPENDING_ADDRESS_DETAIL_ROUTE)
        assertEquals(AppTab.WALLET, dockOwnerTab(SPENDING_ADDRESS_DETAIL_ROUTE))
        assertEquals(AppTab.WALLET, dockOwnerTab("manage_addresses"))
    }

    @Test
    fun `Referral Link and its lists are Profile's, Wallet's Gift Requests lists stay Wallet's (L30)`() {
        assertEquals(AppTab.PROFILE, dockOwnerTab(ProfileShellRoutes.REFERRAL_LINK))
        assertEquals(AppTab.PROFILE, dockOwnerTab(ProfileShellRoutes.REFERRAL_LINK_PAGE))
        assertEquals(AppTab.WALLET, dockOwnerTab(WalletRoutes.GIFT_REQUESTS_PAGE))
        assertEquals("profile_referral_link/WAITING", ProfileShellRoutes.referralLinkPage("WAITING"))
    }

    @Test
    fun `both gift routes open in one pass, Gift Requests on top (L31)`() {
        assertEquals(listOf(WalletRoutes.GIFTS, WalletRoutes.GIFT_REQUESTS), WalletRoutes.giftRoutesToOpen(gifts = true, requests = true))
        assertEquals(listOf(WalletRoutes.GIFTS), WalletRoutes.giftRoutesToOpen(gifts = true, requests = false))
        assertEquals(listOf(WalletRoutes.GIFT_REQUESTS), WalletRoutes.giftRoutesToOpen(gifts = false, requests = true))
        assertEquals(emptyList<String>(), WalletRoutes.giftRoutesToOpen(gifts = false, requests = false))
    }
}
