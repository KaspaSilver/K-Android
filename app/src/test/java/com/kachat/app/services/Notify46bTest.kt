package com.kachat.app.services

import com.kachat.app.services.tokens.TokenWallet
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

    // N3: kUSDT coins seen are kept 4 days, with a stable bell id

    @Test
    fun `a known coin missing from one refresh is kept, and seen again when it is back`() {
        val known = mapOf("tx1:0" to now - day, "tx2:0" to now - day)
        val next = TokenWallet.rememberedSeen(known, present = listOf("tx1:0", "tx3:0"), added = emptyList(), nowMs = now)
        assertEquals(now, next["tx1:0"])
        assertEquals(now - day, next["tx2:0"])
        // present but not known and not added (waiting for its chat notice): stays unknown
        assertFalse("tx3:0" in next)
        val withAdded = TokenWallet.rememberedSeen(known, present = emptyList(), added = listOf("tx3:0"), nowMs = now)
        assertEquals(now, withAdded["tx3:0"])
    }

    @Test
    fun `seen coins older than four days go, and at most the newest cap are kept`() {
        val map = mapOf("fresh" to now - day, "edge" to now - TokenWallet.SEEN_TTL_MS, "stale" to now - TokenWallet.SEEN_TTL_MS - 1)
        assertEquals(setOf("fresh", "edge"), TokenWallet.trimSeenMap(map, now).keys)
        val many = (0 until 5).associate { "c$it" to now - it }
        assertEquals(setOf("c0", "c1", "c2"), TokenWallet.trimSeenMap(many, now, cap = 3).keys)
    }

    @Test
    fun `the received notice id is stable for the same coins in any order`() {
        assertEquals("cbf29ce484222325", TokenWallet.stableHash(""))
        assertEquals("af63dc4c8601ec8c", TokenWallet.stableHash("a"))
        val a = TokenWallet.receivedNoticeId("kusdt", listOf("tx2:1", "tx1:0"))
        val b = TokenWallet.receivedNoticeId("kusdt", listOf("tx1:0", "tx2:1"))
        assertEquals(a, b)
        assertEquals("token-received-kusdt-ee7600fe8c4fa6d1", a)
    }

    // S5: a holding's own address, by its id

    @Test
    fun `a holding id gives its spending index`() {
        assertEquals(3, TokenWallet.holdingIndex("s3"))
        assertNull(TokenWallet.holdingIndex("chatting"))
        assertNull(TokenWallet.holdingIndex("sx"))
    }
}
