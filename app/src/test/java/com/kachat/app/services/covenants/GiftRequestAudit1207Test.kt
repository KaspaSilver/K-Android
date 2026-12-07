package com.kachat.app.services.covenants

import com.kachat.app.services.KaChatFirebaseMessagingService
import com.kachat.app.util.SecureStores
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gifts, invites and gift requests: audit 2026-12-07 L3, L6, L8, L9, L11, L12, L28. */
class GiftRequestAudit1207Test {

    // L3: a row recorded only while it's filed

    @Test
    fun `a row id goes last, once, the oldest dropped past the cap`() {
        assertEquals(listOf("a", "b", "c"), GiftRequestChat.withId(linkedSetOf("a", "b"), "c").toList())
        assertEquals(listOf("b", "a"), GiftRequestChat.withId(linkedSetOf("a", "b"), "a").toList())
        assertEquals(listOf("b", "c"), GiftRequestChat.withId(linkedSetOf("a", "b"), "c", kept = 2).toList())
    }

    // L6: one spend of the pot at a time

    @Test
    fun `take out waits for a re-split, and the re-split doesn't start beside it`() {
        val gate = PotSpendGate()
        assertTrue(gate.tryKeep())
        assertTrue(gate.beginTakeOut())
        // the re-split is still spending: Take Out waits
        assertFalse(gate.tryHoldForTakeOut())
        gate.endKeep()
        assertTrue(gate.tryHoldForTakeOut())
        // nothing else spends while Take Out does
        assertFalse(gate.tryKeep())
        gate.endTakeOut()
        assertTrue(gate.tryKeep())
        gate.endKeep()
    }

    @Test
    fun `a second take out is turned away, and a take out begun stops a new re-split`() {
        val gate = PotSpendGate()
        assertTrue(gate.beginTakeOut())
        assertFalse(gate.beginTakeOut())
        assertTrue(gate.isTakingOut)
        // begun but not yet spending: the re-split still waits
        assertFalse(gate.tryKeep())
        gate.endTakeOut()
        assertFalse(gate.isTakingOut)
        assertTrue(gate.beginTakeOut())
        gate.endTakeOut()
    }

    @Test
    fun `ending a take out that never held the coins leaves a re-split's hold alone`() {
        val gate = PotSpendGate()
        assertTrue(gate.tryKeep())
        assertTrue(gate.beginTakeOut())
        assertFalse(gate.tryHoldForTakeOut())
        gate.endTakeOut()
        // the re-split still holds them
        assertTrue(gate.beginTakeOut())
        assertFalse(gate.tryHoldForTakeOut())
        gate.endTakeOut()
        gate.endKeep()
        assertTrue(gate.tryKeep())
    }

    // L8: a gift_request push dedupes on its transaction only

    @Test
    fun `a gift request push's key is its transaction, else its own`() {
        assertEquals("abc", KaChatFirebaseMessagingService.giftRequestKey(" ABC ", "kaspa:qpot", 1L))
        val first = KaChatFirebaseMessagingService.giftRequestKey(null, "kaspa:QPOT", 1L)
        val second = KaChatFirebaseMessagingService.giftRequestKey("", "kaspa:qpot", 2L)
        assertTrue(first.startsWith("gift_request:kaspa:qpot:"))
        assertTrue(first != second)
    }

    // L9: a resumed request asks the pot first

    @Test
    fun `a pending request keeps the transaction it sent, and reads one saved before without it`() {
        val pending = GiftRequestAsker.Pending("kaspa:qme", "kaspa:qyou", "hi", 1_000L, sentId = "ab12")
        assertEquals(pending, GiftRequestAsker.decodePending(GiftRequestAsker.encodePending(pending)))
        val old = """{"account":"kaspa:qme","owner":"kaspa:qyou","message":"hi","since":1000}"""
        assertNull(GiftRequestAsker.decodePending(old)?.sentId)
        assertEquals(1_000L, GiftRequestAsker.decodePending(old)?.since)
    }

    @Test
    fun `a request that went out is known by its coin or the pot's history`() {
        assertEquals("ab12", GiftRequestAsker.sentAmong(listOf("ff", "AB12"), setOf("ab12")))
        assertNull(GiftRequestAsker.sentAmong(listOf("ff"), setOf("ab12")))
        assertNull(GiftRequestAsker.sentAmong(listOf("ff"), emptySet()))
        // its coin back in the pot
        assertEquals(true, GiftRequestAsker.wentOutFrom(listOf("AB12"), null, "ab12"))
        // spent since by the next request: the history has it
        assertEquals(true, GiftRequestAsker.wentOutFrom(listOf("cd34"), listOf("cd34", "ab12"), "ab12"))
        // read, and nowhere: it didn't go
        assertEquals(false, GiftRequestAsker.wentOutFrom(listOf("cd34"), listOf("cd34"), "ab12"))
        assertEquals(false, GiftRequestAsker.wentOutFrom(null, emptyList(), "ab12"))
        // the history unreadable: unknown, so nothing is sent again
        assertNull(GiftRequestAsker.wentOutFrom(listOf("cd34"), null, "ab12"))
    }

    // L11

    @Test
    fun `a refused request stops after a few tries`() {
        assertEquals(3, GiftRequestAsker.MAX_REFUSALS)
    }

    // L12: each account's gift-link lists

    @Test
    fun `each account keeps its own gift link lists`() {
        assertEquals("shared_gift_links_v1_kaspa:qme", GiftLinkWatchRules.ownerKey("shared_gift_links_v1", " KASPA:QMe "))
        assertTrue(GiftLinkWatchRules.isKeyOf("shared_gift_links_v1", "shared_gift_links_v1"))
        assertTrue(GiftLinkWatchRules.isKeyOf("shared_gift_links_v1", "shared_gift_links_v1_kaspa:qme"))
        assertFalse(GiftLinkWatchRules.isKeyOf("shared_gift_links_v1", "shared_gift_expiries_v1_kaspa:qme"))
        assertFalse(GiftLinkWatchRules.isKeyOf("shared_gift_links_v1", "shared_invite_pot_v1"))
    }

    @Test
    fun `delete account takes only its own lists while another account is left`() {
        val bases = listOf("shared_gift_links_v1", "shared_gift_expiries_v1", "shared_gift_taken_back_v1")
        val keys = listOf(
            "shared_gift_links_v1", "shared_gift_expiries_v1", "shared_gift_taken_back_v1",
            "shared_gift_links_v1_kaspa:qme", "shared_gift_expiries_v1_kaspa:qme", "shared_gift_taken_back_v1_kaspa:qme",
            "shared_gift_links_v1_kaspa:qother", "shared_gift_taken_back_v1_kaspa:qother",
            "shared_invite_pot_v1",
        )
        assertEquals(
            setOf("shared_gift_links_v1_kaspa:qme", "shared_gift_expiries_v1_kaspa:qme", "shared_gift_taken_back_v1_kaspa:qme"),
            GiftLinkWatchRules.keysToForget(keys, bases, "Kaspa:QMe", everyone = false).toSet(),
        )
        // the last account: every list, the shared ones from before too, never the invite pot
        val all = GiftLinkWatchRules.keysToForget(keys, bases, "kaspa:qme", everyone = true).toSet()
        assertEquals(keys.toSet() - "shared_invite_pot_v1", all)
    }

    // L28

    @Test
    fun `start over removes the gift request phone store`() {
        assertTrue("kachat_giftask_secure" in SecureStores.ALL_STORES)
    }
}
