package com.kachat.app.services

import com.google.gson.Gson
import com.kachat.app.repository.ChatRequestState
import com.kachat.app.repository.ChatRequestStore
import com.kachat.app.services.covenants.CovenantOwners
import com.kachat.app.services.covenants.GiftRequestAsker
import com.kachat.app.util.ColdUtxoSelector
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.PaymentPoolProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules iOS 75f61141 changed after its whole-app audit of 2026-12-20. */
class Audit1220Test {
    private val old = "aa".repeat(32)
    private val new = "bb".repeat(32)
    private val alice = "kaspa:alice"

    // Raise the Fee: the notice for a try that lost (M1)

    @Test
    fun `a notice naming the try it replaces drops that one's, and only for whoever sent it`() {
        val tries = LostPaymentTries.afterNotice(emptyMap(), new, old, alice, 100L)
        assertEquals(100L, LostPaymentTries.markOf(tries, old, alice))
        assertNull(LostPaymentTries.markOf(tries, new, alice))
        // a contact's word says nothing about someone else's payment
        assertNull(LostPaymentTries.markOf(tries, old, "kaspa:bob"))
        // this account's own word holds for everyone
        assertEquals(5L, LostPaymentTries.markOf(LostPaymentTries.marked(emptyMap(), old, null, 5L), old, alice))
    }

    @Test
    fun `the newer word wins, whatever order the notices are read in`() {
        // raised (new replaces old at 100), then the old one landed after all (old replaces new at 200)
        val inOrder = LostPaymentTries.afterNotice(LostPaymentTries.afterNotice(emptyMap(), new, old, alice, 100L), old, new, alice, 200L)
        val reversed = LostPaymentTries.afterNotice(LostPaymentTries.afterNotice(emptyMap(), old, new, alice, 200L), new, old, alice, 100L)
        for (tries in listOf(inOrder, reversed)) {
            assertNull(LostPaymentTries.markOf(tries, old, alice))
            assertEquals(200L, LostPaymentTries.markOf(tries, new, alice))
        }
        val many = (0 until 600).fold(emptyMap<String, Long>()) { kept, i -> LostPaymentTries.marked(kept, "t$i", null, i.toLong()) }
        assertEquals(LostPaymentTries.MAX_ENTRIES, many.size)
        assertFalse(many.containsKey("t0"))
    }

    @Test
    fun `the notice carries it as MESSAGING says, and without one is as it was`() {
        val plain = PaymentPoolProtocol.encode(PaymentPoolProtocol.PaymentNoticeContent(txId = new, amountSompi = 5L, address = alice))
        assertFalse(plain.contains("replaces"))
        assertTrue(PaymentPoolProtocol.encode(PaymentPoolProtocol.PaymentNoticeContent(txId = new, amountSompi = 5L, address = alice, replaces = old)).contains("\"replaces\":\"$old\""))
    }

    // Message Requests after a restore (M4)

    @Test
    fun `a new state starts when Message Requests shipped, so a restore keeps strangers in requests`() {
        assertEquals(ChatRequestState.SHIPPED, ChatRequestState().startedAt)
        assertEquals("2026-10-01T00:00:00Z", java.time.Instant.ofEpochMilli(ChatRequestState.SHIPPED).toString())
        assertEquals(ChatRequestState.SHIPPED, ChatRequestStore.decode("{}")?.startedAt)
        fun isRequest(firstAt: Long) = ChatRequestStore.isMessageRequest(
            alice, contactAddedAt = System.currentTimeMillis(), myAddress = "kaspa:me", state = ChatRequestState(), firstMessageAt = firstAt, anySent = false,
        )
        assertTrue(isRequest(ChatRequestState.SHIPPED + 1))
        assertFalse(isRequest(ChatRequestState.SHIPPED - 1))
    }

    // A gift request push nothing can check (M6)

    @Test
    fun `an unchecked box rings at a real length, once in 30 minutes`() {
        val prefix = "kchat:1:giftask:".toByteArray().joinToString("") { "%02x".format(it) } + "ff4b5104"
        fun box(bytes: Int) = prefix + "00".repeat(bytes - prefix.length / 2)
        assertTrue(GiftRequestPushRules.isBox(box(1_500)))
        assertFalse(GiftRequestPushRules.isBox("00" + box(1_500)))
        val now = 10_000_000_000L
        assertTrue(GiftRequestPushRules.mayRing(box(1_500), 0L, now))
        assertFalse(GiftRequestPushRules.mayRing(box(1_500), now - 30 * 60_000L + 1, now))
        assertTrue(GiftRequestPushRules.mayRing(box(1_500), now - 30 * 60_000L, now))
        assertFalse(GiftRequestPushRules.mayRing(box(1_321), 0L, now))
        assertTrue(GiftRequestPushRules.mayRing(box(1_322), 0L, now))
        assertFalse(GiftRequestPushRules.mayRing(box(1_901), 0L, now))
    }

    // Gift requests and outcomes

    @Test
    fun `a request never tried on version 1 may move to version 2`() {
        val waiting = GiftRequestAsker.Pending(account = "a", owner = "b", message = "", since = 0L)
        assertNull(waiting.keptVersion)
        assertNull(waiting.copy(potVersion = 1).keptVersion)
        assertEquals(1, waiting.copy(potVersion = 1, sentId = old).keptVersion)
        assertEquals(2, waiting.copy(potVersion = 2).keptVersion)
    }

    @Test
    fun `other people's outcomes are trimmed, one's own never`() {
        val over = (0 until 400).associate { "o$it" to "opened:1" } + ("mine" to "returned:1")
        val kept = CovenantOwners.trimOthers(over, setOf("mine"))
        assertEquals(301, kept.size)
        assertTrue("mine" in kept && "o399" in kept && "o99" !in kept)
        assertEquals(over, CovenantOwners.trimOthers(over, over.keys))
    }

    // Cold Storage's fee

    @Test
    fun `a small send from a big coin pays for its storage mass, out of the change`() {
        val kas = 100_000_000L
        val rate = 100L
        val coin = UtxoEntry("kaspa:cold", Outpoint("cc".repeat(32), 0), UtxoData(10_000 * kas, ScriptPublicKey("20" + "ab".repeat(32) + "ac"), 1L, false))
        fun priced(amount: Long) = ColdUtxoSelector.select(listOf(coin), amount, rate, 34, 34)
        val small = priced(kas / 2)
        val storage = KaspaMass.storageMass(listOf(coin.utxoEntry.amount), listOf(small.finalAmount, small.changeAmount))
        assertTrue(storage > 2_100L)
        assertTrue(small.estimatedFee >= KaspaMass.calculateFee(storage, rate))
        assertEquals(kas / 2, small.finalAmount)
        assertEquals(small.totalSelected, small.finalAmount + small.changeAmount + small.estimatedFee)
        // the same coins, picked by hand, cost the same: the Review's fee is what's charged
        assertEquals(small.estimatedFee, ColdUtxoSelector.selectManual(listOf(coin), kas / 2, rate, 34, 34).estimatedFee)
        // an ordinary send is priced as before
        val ordinary = priced(1_000 * kas)
        assertEquals(KaspaMass.calculateFee(KaspaMass.calculateMass(numInputs = 1, outputScriptLens = listOf(34, 34), payloadSize = 0), rate), ordinary.estimatedFee)
    }

    // Saved lists

    @Test
    fun `one bell row this build can't read costs that row, kept as it was`() {
        val good = """{"id":"a","source":"wallet","title":"t","body":"b","timestampMs":5}"""
        val read = GlobalNotificationCenterStore.Entry.readAll("""[$good,{"id":7,"source":{}},{"title":"x"}]""", Gson())
        assertEquals(listOf("a"), read.items.map { it.id })
        assertEquals(2, read.unreadable.size)
        assertFalse(read.notAList)
    }

    // Kasshi

    @Test
    fun `a connection is the page's that made it, www the bare name`() {
        assertEquals("kasshi.io", KaChatSiteWallet.pageKey("www.Kasshi.io"))
        assertEquals("shop.kasshi.io", KaChatSiteWallet.pageKey("shop.kasshi.io"))
        assertEquals("kasshi.io", KaChatSiteWallet.siteKey("shop.kasshi.io"))
    }
}
