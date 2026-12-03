package com.kachat.app.ui.screens

import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Donate to K (iOS a512e744 `SettingsView.donationAddress`). */
class DonateToKTest {

    @Test
    fun `the address is a valid mainnet chatting address`() {
        assertTrue(KaspaAddress.isValidOnNetwork(DonateToK.ADDRESS, KaspaNetwork.Type.MAINNET.hrp))
        assertFalse(KaspaAddress.isValidOnNetwork(DonateToK.ADDRESS, KaspaNetwork.Type.TESTNET.hrp))
        val (version, payload) = KaspaAddress.decode(DonateToK.ADDRESS)
        assertEquals(0.toByte(), version)
        assertEquals(32, payload.size)
    }

    @Test
    fun `it is the address written in the iPhone app`() {
        assertEquals("kaspa:qqu4esq4aw8n06dscadan6mx0y98w09wzpts6curehp4pwz0vdtc2wv0cxzsy", DonateToK.ADDRESS)
    }
}
