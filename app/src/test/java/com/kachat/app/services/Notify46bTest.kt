package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 46bde0ad: bell rules and the third 2026-12-01 audit's notification fixes (N1-N8, S5). */
class Notify46bTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    // Bell rules (owner 2026-12-01): an address with its notifications off stays out of the bell

    @Test
    fun `an address whose own switch is off stays out of the bell`() {
        assertFalse(AddressActivityNotifier.listsInBell(switchOn = false, isColdOwn = false, coldNotifies = false, isSpendingOrChatting = true))
        assertTrue(AddressActivityNotifier.listsInBell(switchOn = true, isColdOwn = false, coldNotifies = false, isSpendingOrChatting = true))
    }

    @Test
    fun `a Cold Storage address with Alerts Off stays out of the bell, unless it is also your own`() {
        assertFalse(AddressActivityNotifier.listsInBell(switchOn = true, isColdOwn = true, coldNotifies = false, isSpendingOrChatting = false))
        assertTrue(AddressActivityNotifier.listsInBell(switchOn = true, isColdOwn = true, coldNotifies = true, isSpendingOrChatting = false))
        assertTrue(AddressActivityNotifier.listsInBell(switchOn = true, isColdOwn = true, coldNotifies = false, isSpendingOrChatting = true))
    }

    // N1, N2: an unexplained increase is checked against the address's coins

    @Test
    fun `coins whose transactions were all handled file nothing`() {
        val handled = setOf("aa", "bb")
        assertTrue(AddressActivityNotifier.freshCoinTransactions(setOf("aa", "bb")) { it in handled }.isEmpty())
        assertEquals(listOf("cc", "dd"), AddressActivityNotifier.freshCoinTransactions(setOf("dd", "aa", "cc")) { it in handled })
    }

    @Test
    fun `the Balance increased fallback names only what the rows did not cover`() {
        assertEquals(40L, AddressActivityNotifier.uncoveredDelta(delta = 100L, filed = 60L))
        assertEquals(0L, AddressActivityNotifier.uncoveredDelta(delta = 100L, filed = 100L))
        assertEquals(0L, AddressActivityNotifier.uncoveredDelta(delta = 100L, filed = 150L))
    }

    // N8: unread counts by when a row arrived, not when it happened

    @Test
    fun `a row dated in the past still counts as unread when it arrived after the bell was opened`() {
        val lastSeen = now - 1_000L
        val late = GlobalNotificationCenterStore.Entry("late", "wallet", "t", "b", now - day, null, recordedAtMs = now)
        val old = GlobalNotificationCenterStore.Entry("old", "wallet", "t", "b", now - day, null, recordedAtMs = now - 2 * day)
        assertEquals(1, GlobalNotificationCenterStore.unreadCount(listOf(late, old), lastSeen))
    }

    @Test
    fun `rows saved by older builds fall back to when they happened`() {
        val legacyNew = GlobalNotificationCenterStore.Entry("a", "wallet", "t", "b", now, null)
        val legacyOld = GlobalNotificationCenterStore.Entry("b", "wallet", "t", "b", now - day, null)
        assertNull(legacyNew.recordedAtMs)
        assertEquals(now, legacyNew.arrivedAtMs)
        assertEquals(1, GlobalNotificationCenterStore.unreadCount(listOf(legacyNew, legacyOld), now - 1_000L))
    }

    // N3 (kUSDT coins seen, the received notice id) and S5 (a holding's address): their tests left
    // with kUSDT (iOS cf8b57dd).
}
