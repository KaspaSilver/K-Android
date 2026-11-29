package com.kachat.app.ui.screens

import com.kachat.app.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the Received switch row in a Manage Addresses card's ⋮ says (iOS b2d6775c). */
class ReceiveSwitchRulesTest {

    @Test
    fun `the title turns off while on and on while off`() {
        assertEquals(R.string.kpui_turn_off_notifications, ReceiveSwitchRules.title(on = true))
        assertEquals(R.string.kpui_turn_on_notifications, ReceiveSwitchRules.title(on = false))
    }

    @Test
    fun `on and ringing explains what turning it off stops`() {
        assertEquals(R.string.b2d_addr_stops_spending, ReceiveSwitchRules.subtitle(on = true, ringsNow = true, isChatting = false))
        assertEquals(R.string.b2d_addr_stops_chatting, ReceiveSwitchRules.subtitle(on = true, ringsNow = true, isChatting = true))
    }

    @Test
    fun `on but silent app-wide says Settings is why`() {
        assertEquals(R.string.b2d_addr_app_wide_off, ReceiveSwitchRules.subtitle(on = true, ringsNow = false, isChatting = false))
        assertEquals(R.string.b2d_addr_app_wide_off, ReceiveSwitchRules.subtitle(on = true, ringsNow = false, isChatting = true))
    }

    @Test
    fun `off says what turning it on does`() {
        assertEquals(R.string.b2d_addr_notifies_you, ReceiveSwitchRules.subtitle(on = false, ringsNow = false, isChatting = false))
        assertEquals(R.string.b2d_addr_notifies_you, ReceiveSwitchRules.subtitle(on = false, ringsNow = false, isChatting = true))
    }
}
