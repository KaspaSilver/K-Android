package com.kachat.app.ui.screens

import androidx.biometric.BiometricPrompt
import com.kachat.app.services.ChattingAddressScanRules
import com.kachat.app.services.explorer.ExplorerDaaRules
import com.kachat.app.util.DeviceAuthRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iPhone 1c54aa68's shared UI, onboarding and Explorer rules, as ported. */
class SharedUi1c54Test {
    private val hour = 60L * 60 * 1000
    private val now = 1_800_000_000_000L

    @Test
    fun `a settled tip is never due again`() {
        assertTrue(StarterTipsRules.isDue(neverAgain = false, lastShownMs = 0L, nowMs = now))
        assertFalse(StarterTipsRules.isDue(neverAgain = false, lastShownMs = 0L, nowMs = now, settled = true))
        // Debug's always-show still shows it
        assertTrue(StarterTipsRules.isDue(neverAgain = false, lastShownMs = now, nowMs = now, alwaysShow = true, settled = true))
        assertFalse(StarterTipsRules.isDue(neverAgain = false, lastShownMs = now - 19 * hour, nowMs = now))
    }

    @Test
    fun `only a real return from the background asks the tips again`() {
        assertTrue(StarterTipsRules.asksOnResume(wentToBackground = true))
        assertFalse(StarterTipsRules.asksOnResume(wentToBackground = false))
    }

    @Test
    fun `the settled key is per tip and per account`() {
        assertEquals("kachat_tip_settled_username_kaspa:abc", StarterTipsRules.settledKey(StarterTip.USERNAME, "kaspa:ABC"))
        assertEquals("kachat_tip_settled_public_chats_kaspa:abc", StarterTipsRules.settledKey(StarterTip.PUBLIC_CHATS, "kaspa:abc"))
    }

    @Test
    fun `a saved account renamed in place saves only a real change`() {
        assertEquals("Savings", InlineRenameRules.accountNameToSave("  Savings ", "Main"))
        // empty keeps the old name, unchanged saves nothing
        assertNull(InlineRenameRules.accountNameToSave("   ", "Main"))
        assertNull(InlineRenameRules.accountNameToSave("Main", "Main"))
    }

    @Test
    fun `a chatting address batch with no balance answer is a failed read`() {
        assertTrue(ChattingAddressScanRules.readFailed(asked = 50, answered = 0))
        assertFalse(ChattingAddressScanRules.readFailed(asked = 50, answered = 50))
        assertFalse(ChattingAddressScanRules.readFailed(asked = 50, answered = 3))
        assertFalse(ChattingAddressScanRules.readFailed(asked = 0, answered = 0))
    }

    @Test
    fun `cancelling the lock prompt is not a failure`() {
        assertTrue(DeviceAuthRefusal.isCancel(BiometricPrompt.ERROR_USER_CANCELED))
        assertTrue(DeviceAuthRefusal.isCancel(BiometricPrompt.ERROR_NEGATIVE_BUTTON))
        assertTrue(DeviceAuthRefusal.isCancel(BiometricPrompt.ERROR_CANCELED))
        assertFalse(DeviceAuthRefusal.isCancel(BiometricPrompt.ERROR_LOCKOUT))
        assertFalse(DeviceAuthRefusal.isCancel(BiometricPrompt.ERROR_LOCKOUT_PERMANENT))
    }

    @Test
    fun `the explorer's block rate stays within what Kaspa can do`() {
        assertEquals(10.0, ExplorerDaaRules.clampedRate(Double.NaN), 0.0)
        assertEquals(10.0, ExplorerDaaRules.clampedRate(Double.POSITIVE_INFINITY), 0.0)
        assertEquals(1.0, ExplorerDaaRules.clampedRate(0.2), 0.0)
        assertEquals(100.0, ExplorerDaaRules.clampedRate(5_000.0), 0.0)
        assertEquals(10.0, ExplorerDaaRules.clampedRate(10.0), 0.0)
    }

    @Test
    fun `a garbage DAA score far past the anchor is refused`() {
        val anchor = 600_000_000L to now
        // no anchor yet, or not ahead: taken
        assertTrue(ExplorerDaaRules.isPlausibleJump(null, Long.MAX_VALUE, now))
        assertTrue(ExplorerDaaRules.isPlausibleJump(anchor, 599_000_000L, now))
        // ten seconds at ten blocks a second: taken
        assertTrue(ExplorerDaaRules.isPlausibleJump(anchor, 600_000_100L, now + 10_000))
        // a jump of a billion within a minute: refused
        assertFalse(ExplorerDaaRules.isPlausibleJump(anchor, 1_600_000_000L, now + 60_000))
    }

    @Test
    fun `confirmations never wrap`() {
        assertEquals(1, ExplorerDaaRules.confirmations(100L, 100L))
        assertEquals(11, ExplorerDaaRules.confirmations(110L, 100L))
        assertEquals(1, ExplorerDaaRules.confirmations(90L, 100L))
        assertEquals(Int.MAX_VALUE, ExplorerDaaRules.confirmations(Long.MAX_VALUE, 0L))
        assertEquals(Int.MAX_VALUE, ExplorerDaaRules.confirmations(Long.MAX_VALUE, -5L))
        assertEquals(Long.MAX_VALUE, ExplorerDaaRules.addSaturated(Long.MAX_VALUE - 1, 50L))
        assertEquals(150L, ExplorerDaaRules.addSaturated(100L, 50L))
    }
}
