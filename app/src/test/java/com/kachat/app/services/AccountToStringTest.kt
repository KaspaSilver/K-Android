package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** audit 2026-12-07 L24: an Account never prints its recovery phrase or passphrase. */
class AccountToStringTest {

    private val account = WalletManager.Account(
        name = "Main",
        address = "kaspa:qqtestaddress",
        mnemonic = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about",
        passphrase = "hunter2-passphrase",
    )

    @Test
    fun `toString shows the name and address only`() {
        val text = account.toString()
        assertTrue(text.contains("Main"))
        assertTrue(text.contains("kaspa:qqtestaddress"))
        assertFalse(text.contains("abandon"))
        assertFalse(text.contains("about"))
        assertFalse(text.contains("hunter2-passphrase"))
        assertFalse("$account".contains("abandon"))
    }

    @Test
    fun `equals and copy are still the data class's`() {
        assertEquals(account, account.copy())
        assertEquals(account.hashCode(), account.copy().hashCode())
        assertFalse(account == account.copy(mnemonic = "zoo zoo zoo"))
        assertFalse(account == account.copy(passphrase = ""))
    }
}
