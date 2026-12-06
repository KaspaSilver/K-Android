package com.kachat.app.ui.screens

import com.kachat.app.services.SavedAccountAvatars
import com.kachat.app.services.WalletManager
import com.kachat.app.util.KaspaNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The accounts saved on this phone: the menu on the dock's Profile, held (iOS 1de489f0). */
class AccountSwitcherTest {
    private val mainnet = "kaspa:qqtk9u6alm8vz7tp5a425x9cacad7nezhpwmvz890yndpt9f07e0udw59l300"
    private val other = "kaspa:qrv9h4stvudjawleuxd8gxn766jrl9qqeretz34sjt6sgzacd882km8ngephg"

    @Test
    fun `the signed-in account is listed first, on either network`() {
        val a = WalletManager.Account(name = "A", address = other, mnemonic = "a b c")
        val b = WalletManager.Account(name = "B", address = mainnet, mnemonic = "d e f")
        val testnetOfB = KaspaNetwork.reencode(mainnet, "kaspatest")
        assertEquals(listOf("B", "A"), accountsCurrentFirst(listOf(a, b), testnetOfB).map { it.name })
        assertEquals(listOf("A", "B"), accountsCurrentFirst(listOf(a, b), null).map { it.name })
    }

    @Test
    fun `saved pictures are filed by public key, the same on both networks`() {
        val key = SavedAccountAvatars.publicKeyOf(mainnet)
        assertNotNull(key)
        assertEquals(key, SavedAccountAvatars.publicKeyOf(KaspaNetwork.reencode(mainnet, "kaspatest")))
        assertNull(SavedAccountAvatars.publicKeyOf("not an address"))
        val file = SavedAccountAvatars.fileKey(key!!)
        assertEquals(16, file.length)
        assertEquals(file, SavedAccountAvatars.fileKey(key.uppercase()))
    }
}
