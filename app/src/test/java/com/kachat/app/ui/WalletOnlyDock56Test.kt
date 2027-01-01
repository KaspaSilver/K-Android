package com.kachat.app.ui

import com.kachat.app.R
import com.kachat.app.services.AccountKind
import com.kachat.app.services.WalletOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 5.6 wallet-only accounts: the dock, where routes go, the Hub without Notifications, and the Main Address words. */
class WalletOnlyDock56Test {
    @Test
    fun walletOnlyDockIsUsernamesContactsWalletNotificationsSettings() {
        assertEquals(
            listOf(AppTab.KACHAT_NAMES, AppTab.ADDRESS_BOOK, AppTab.WALLET, AppTab.NOTIFICATIONS, AppTab.SETTINGS),
            AppTab.WALLET_ONLY_DOCK,
        )
        assertEquals(R.string.wo56_dock_usernames, AppTab.KACHAT_NAMES.walletOnlyDockLabelRes)
        assertEquals(R.string.wo56_dock_notifications, AppTab.NOTIFICATIONS.walletOnlyDockLabelRes)
        assertEquals(AppTab.WALLET.labelRes, AppTab.WALLET.walletOnlyDockLabelRes)
    }

    @Test
    fun socialRoutesGoNowhereAndProfileIsSettings() {
        for (tab in listOf(AppTab.CHATS, AppTab.KAPOSTS, AppTab.HUB, AppTab.GAMES, AppTab.APPS, AppTab.KASSHI)) assertNull(tab.onAccount(AccountKind.WALLET_ONLY))
        assertEquals(AppTab.SETTINGS, AppTab.PROFILE.onAccount(AccountKind.WALLET_ONLY))
        for (tab in listOf(AppTab.WALLET, AppTab.PORTFOLIO, AppTab.COLD_STORAGE, AppTab.COVENANTS, AppTab.EXPLORER, AppTab.KACHAT_NAMES)) {
            assertEquals(tab, tab.onAccount(AccountKind.WALLET_ONLY))
        }
    }

    @Test
    fun notificationsIsNeverAHubSection() {
        assertEquals(AppTab.PROFILE, AppTab.NOTIFICATIONS.home)
        assertFalse(AppTab.NOTIFICATIONS in DockLayout.arrangement(emptyList()).second)
    }

    @Test
    fun aSocialAccountKeepsItsDock() {
        assertFalse(WalletOnly.isOn)
        assertTrue(AppTab.CHATS in DockLayout.dockFor(AppTab.DEFAULT_DOCK, DockLayout.arrangement(emptyList()).second, emptySet()))
    }

    @Test
    fun chattingAddressWordsHaveMainAddressPairs() {
        assertEquals(R.string.wo56_main_address, WalletOnly.walletOnlyWord(R.string.chatting_address))
        assertEquals(R.string.wo56_kpub_main_blurb, WalletOnly.walletOnlyWord(R.string.wo56_kpub_chatting_blurb))
        assertEquals(R.string.wo56_signs_out_main, WalletOnly.walletOnlyWord(R.string.signs_out_of_this_account_wallet_and))
        // a social account reads its own
        assertEquals(R.string.chatting_address, WalletOnly.word(R.string.chatting_address))
        assertEquals(R.string.ok, WalletOnly.walletOnlyWord(R.string.ok))
    }
}
