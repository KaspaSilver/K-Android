package com.kachat.app.services.covenants

import com.kachat.app.services.UtxoEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gifts, invites and gift requests ported from iOS bf7867f7 and 65001a63 (the iPhone's audit 2026-12-07). */
class GiftRequestIos65a0Test {
    private fun request(id: String, at: Long, answer: GiftRequestManager.Request.Answer = GiftRequestManager.Request.Answer.Waiting) =
        GiftRequestManager.Request(id = id, address = "kaspa:q$id", message = "", mark = "m", at = at, answer = answer)

    private fun coin(txId: String, index: Int, amount: Long): UtxoEntry =
        CovenantFixtures.coin(txId, index, amount, ByteArray(35), score = 0L)

    // M5: at most 500 kept, the waiting ones first

    @Test
    fun `the newest requests are kept, the waiting ones first`() {
        val ignored = GiftRequestManager.Request.Answer.Ignored
        val list = listOf(request("a", 50L, ignored), request("b", 40L), request("c", 30L, ignored), request("d", 20L), request("e", 10L))
        assertSame(list, GiftRequestManager.kept(list, most = 5))
        assertEquals(listOf("b", "d", "e"), GiftRequestManager.kept(list, most = 3).map { it.id })
        assertEquals(listOf("a", "b", "d", "e"), GiftRequestManager.kept(list, most = 4).map { it.id })
        assertEquals(listOf("b", "d"), GiftRequestManager.kept(list, most = 2).map { it.id })
        assertEquals(500, GiftRequestManager.MOST_KEPT)
    }

    // L8: the pot's history read from how far it was read

    @Test
    fun `a read of the pot starts where the last one reached`() {
        assertEquals(0L, GiftRequestManager.readFrom(null, null))
        assertEquals(100_000L, GiftRequestManager.readFrom(1_000_000L, null))
        assertEquals(1_100_000L, GiftRequestManager.readFrom(1_000_000L, 2_000_000L))
        assertEquals(1_100_000L, GiftRequestManager.readFrom(null, 2_000_000L))
        assertEquals(0L, GiftRequestManager.readFrom(500_000L, null))
        val saved = GiftRequestManager.Saved(listOf(request("a", 1L)), listOf("z"), readThrough = 77L)
        assertEquals(saved, GiftRequestManager.decode(GiftRequestManager.encode(saved)))
        // saved before it was kept
        assertNull(GiftRequestManager.decode("""{"requests":[],"deleted":[]}""").readThrough)
    }

    // 65001a63 (Desktop's M13): "New Account" needs a read that reached their oldest

    @Test
    fun `new account only when the read reached their oldest`() {
        val asked = request("a", 1_000L)
        assertEquals(true, GiftRequestManager.withFacts(asked, null, List(5) { 2_000L }).isNewAccount)
        assertNull(GiftRequestManager.withFacts(asked, null, List(GiftRequestManager.FACTS_READ) { 2_000L }, hitCap = true).isNewAccount)
        assertEquals(true, GiftRequestManager.withFacts(asked, null, List(GiftRequestManager.FACTS_READ) { 2_000L }, hitCap = true).factsChecked)
        // something before asking says it, cap or not
        assertEquals(false, GiftRequestManager.withFacts(asked, null, listOf(500L), hitCap = true).isNewAccount)
    }

    // 65001a63 (Desktop's L5): equal coins in a fixed order, the last one tried first

    @Test
    fun `equal coins in a fixed order, and the one tried last first`() {
        val b = coin("bb".repeat(32), 0, 100L)
        val a = coin("aa".repeat(32), 1, 100L)
        val small = coin("cc".repeat(32), 0, 50L)
        assertSame(a, GiftRequestAsker.pickCoin(listOf(b, small, a), null))
        assertSame(a, GiftRequestAsker.pickCoin(listOf(a, small, b), null))
        assertSame(b, GiftRequestAsker.pickCoin(listOf(a, small, b), coinName(b)))
        assertSame(small, GiftRequestAsker.pickCoin(listOf(a, small, b), coinName(small)))
        // the one tried last gone: the largest again
        assertSame(a, GiftRequestAsker.pickCoin(listOf(a, b), coinName(small)))
        assertNull(GiftRequestAsker.pickCoin(emptyList(), coinName(a)))
    }

    // 65001a63 (Desktop's L8): "returned" only when the largest output goes home

    @Test
    fun `a gift went home only when its largest output did`() {
        val own = setOf("kaspa:qme")
        assertTrue(GiftLinkWatchRules.wentHome(listOf("kaspa:qme" to 500L, "kaspa:qother" to 1L), own))
        assertFalse(GiftLinkWatchRules.wentHome(listOf("kaspa:qme" to 1L, "kaspa:qother" to 500L), own))
        assertFalse(GiftLinkWatchRules.wentHome(emptyList(), own))
    }

    // 65001a63: take-backs survive Delete Account

    @Test
    fun `delete account keeps the take-backs`() {
        val keys = listOf(
            "shared_gift_links_v1_kaspa:qme", "shared_gift_expiries_v1_kaspa:qme", "shared_gift_taken_back_v1_kaspa:qme",
            "shared_gift_taken_back_v1", "shared_gift_links_v1",
        )
        assertFalse(GiftLinkWatch.TAKEN_BACK_LIST in GiftLinkWatch.FORGOTTEN_KEYS)
        val own = GiftLinkWatchRules.keysToForget(keys, GiftLinkWatch.FORGOTTEN_KEYS, "kaspa:qme", everyone = false).toSet()
        assertEquals(setOf("shared_gift_links_v1_kaspa:qme", "shared_gift_expiries_v1_kaspa:qme"), own)
        // the last account: the lists, never the take-backs
        val all = GiftLinkWatchRules.keysToForget(keys, GiftLinkWatch.FORGOTTEN_KEYS, "kaspa:qme", everyone = true).toSet()
        assertEquals(setOf("shared_gift_links_v1_kaspa:qme", "shared_gift_expiries_v1_kaspa:qme", "shared_gift_links_v1"), all)
    }

    // L11: a gift request's notification opens the asker's chat

    @Test
    fun `a tapped gift request keeps only well-formed values`() {
        val target = GiftRequestChatRoute.target(null, " ABCdef01 ", "not an address")
        assertEquals("ABCdef01", target.payloadHex)
        assertNull(target.pot)
        assertNull(GiftRequestChatRoute.target("x", "zz", null).payloadHex)
        assertNull(GiftRequestChatRoute.target("x", "ab".repeat(GiftRequestNote.MAX_PAYLOAD_BYTES_V2 * 2 + 1), null).payloadHex)
        assertNull(GiftRequestChatRoute.target("x", null, null).asker)
    }
}
