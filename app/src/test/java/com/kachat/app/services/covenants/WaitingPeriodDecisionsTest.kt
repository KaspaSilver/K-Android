package com.kachat.app.services.covenants

import com.kachat.app.services.covenants.CovenantFixtures.KAS
import com.kachat.app.services.covenants.CovenantFixtures.Spent
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.covenants.CovenantFixtures.transaction
import com.kachat.app.services.covenants.CovenantFixtures.txId
import com.kachat.app.services.covenants.WaitingPeriodDecisions.DAY
import com.kachat.app.services.covenants.WaitingPeriodDecisions.Fate
import com.kachat.app.services.covenants.WaitingPeriodDecisions.MINUTE
import com.kachat.app.services.covenants.WaitingPeriodDecisions.Step
import com.kachat.app.util.KaspaAddress
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/** What [WaitingPeriodManager] concludes from coins and histories (iOS bbb15042 WaitingPeriodManager.swift, audit 2026-12-04 H4, H5, M4, L1-L3). */
class WaitingPeriodDecisionsTest {
    private val friend = KaspaAddress.encode("kaspa", 0x00, bytes(0x44))
    private val rule = chain[0]
    private val after = chain[1]
    // past GiftRequestChat.EPOCH_FLOOR_MS: an earlier block time reads as none (iOS 7612c310, audit 2026-12-08-6 M8)
    private val started = 1_700_000_000_000L
    private val hold = WaitingPeriodHold(
        txId = txId(0xaa), wait = 600, index = 0, address = rule.holdAddress(friend)!!, to = friend, sompi = 5 * KAS, startedAt = started,
        isUnsure = true, spent = listOf("${txId(1)}:0"),
    )
    private val heldCoin = coin(hold.txId, 0, 5 * KAS, byteArrayOf(), hold.address, score = 77L)

    private fun under(one: WaitingPeriod, n: Int, amount: Long) = coin(txId(n), 0, amount, one.lockingScript, one.address)

    @Test
    fun `what a rule holds leaves out specks and what was just spent`() {
        val all = listOf(under(rule, 1, 10 * KAS), under(rule, 2, 20 * KAS), under(rule, 3, 999_999L), under(after, 4, 5 * KAS), heldCoin)
        val read = WaitingPeriodDecisions.balances(all, listOf(rule, after).associateBy { it.address }, listOf(600, 3600)) { it == "${txId(2)}:0" }
        assertEquals(mapOf(600 to 15 * KAS, 3600 to 0L), read.held)
        assertEquals(setOf("${txId(1)}:0", "${txId(2)}:0", "${txId(3)}:0", "${txId(4)}:0"), read.coins.keys)
        assertEquals("600:1", read.coins["${txId(4)}:0"])
        assertEquals(setOf(rule, after), read.holding.map { it.first }.toSet())
    }

    /** iOS bf7867f7, audit 2026-12-07 L21: a cancelled 0.2 KAS hold comes back as at least 0.1 KAS and still moves on. */
    @Test
    fun `what a cancelled hold comes back as moves on`() {
        assertTrue(WaitingPeriodDecisions.worthMovingOn(WaitingPeriod.MINIMUM_SOMPI - WaitingPeriod.MAX_FEE_SOMPI))
        assertTrue(WaitingPeriodDecisions.worthMovingOn(3 * KAS / 10))
        assertFalse(WaitingPeriodDecisions.worthMovingOn(WaitingPeriod.MINIMUM_SOMPI - WaitingPeriod.MAX_FEE_SOMPI - 1))
    }

    @Test
    fun `a coin that goes without a spend from here is looked up`() {
        val seen = mapOf("a:0" to "600:0", "b:0" to "600:0", "c:0" to "3600:0", "d:0" to "600:0")
        // c's rule wasn't asked about, b was spent from here, d is still there
        assertEquals(listOf("600:0:a:0"), WaitingPeriodDecisions.gone(seen, mapOf("d:0" to "600:0"), setOf("600:0"), setOf("b:0")))
        assertEquals(mapOf("c:0" to "3600:0", "d:0" to "600:0"), WaitingPeriodDecisions.seen(seen, mapOf("d:0" to "600:0"), setOf("600:0")))
    }

    @Test
    fun `a look up stays until its spend is found, or a day has gone by`() {
        val ups = WaitingPeriodDecisions.lookUps(setOf("600:0:a:0", "600:0:b:1", "600:2", "broken"), coins = mapOf("b:1" to "600:0"))
        // back on the node, or not a key at all
        assertEquals(setOf("600:0:b:1", "broken"), ups.done)
        assertEquals(setOf(600 to 0, 600 to 2), ups.at.keys)
        val entries = ups.at.getValue(600 to 0)
        assertEquals(setOf("600:0:a:0") to true, WaitingPeriodDecisions.lookedUp(entries, setOf("a:0"), since = { 0L }, now = 1L))
        assertEquals(emptySet<String>() to false, WaitingPeriodDecisions.lookedUp(entries, emptySet(), since = { 0L }, now = DAY))
        assertEquals(setOf("600:0:a:0") to false, WaitingPeriodDecisions.lookedUp(entries, emptySet(), since = { 0L }, now = DAY + 1))
        // a whole rule still to be read
        assertEquals(setOf("600:2") to true, WaitingPeriodDecisions.lookedUp(ups.at.getValue(600 to 2), emptySet(), since = { 0L }, now = 1L))
    }

    @Test
    fun `a send still on its address is there, whatever was pressed`() {
        val there = WaitingPeriodDecisions.step(hold, listOf(heldCoin), emptyMap(), started + MINUTE) as Step.StillThere
        assertFalse(there.hold.isUnsure)
        assertEquals(77L, there.hold.score)
        val cancelled = hold.copy(pending = WaitingPeriodHold.End.CANCELLED, pendingAt = started, endTxId = "x")
        assertEquals(WaitingPeriodHold.End.CANCELLED, (WaitingPeriodDecisions.step(cancelled, listOf(heldCoin), emptyMap(), started + 120_000L) as Step.StillThere).hold.outcome)
        // the node dropped the cancel: it's on hold again (H5)
        val back = (WaitingPeriodDecisions.step(cancelled, listOf(heldCoin), emptyMap(), started + 120_001L) as Step.StillThere).hold
        assertNull(back.outcome)
        assertNull(back.endTxId)
    }

    @Test
    fun `a send that never landed gives its coins back`() {
        val coins = mapOf("${txId(1)}:0" to "600:0")
        assertEquals(Step.Wait, WaitingPeriodDecisions.step(hold, emptyList(), coins, started + MINUTE))
        assertEquals(Step.Settle, WaitingPeriodDecisions.step(hold, emptyList(), coins, started + 10 * MINUTE))
        assertEquals(Step.Drop, WaitingPeriodDecisions.step(hold, emptyList(), coins, started + 10 * MINUTE + 1))
        // its coins are gone, or it was seen in a block: the chain says where it went
        assertEquals(Step.Settle, WaitingPeriodDecisions.step(hold, emptyList(), emptyMap(), started + 11 * MINUTE))
        assertEquals(Step.Settle, WaitingPeriodDecisions.step(hold.copy(score = 5L), emptyList(), coins, started + 11 * MINUTE))
        assertEquals(Step.Settle, WaitingPeriodDecisions.step(hold.copy(pending = WaitingPeriodHold.End.SENT), emptyList(), coins, started + 1))
    }

    @Test
    fun `sent or cancelled, only the accepted spend says`() {
        val now = started + 5 * MINUTE
        val arrived = transaction(hold.txId, pays = listOf(hold.address to 5 * KAS))
        fun spend(to: String, isAccepted: Boolean? = true, at: Long? = started + 42L) =
            transaction(txId(0xbb), listOf(Spent(hold.txId, 0, hold.address)), listOf(to to 4 * KAS), at = at, isAccepted = isAccepted)
        assertEquals(Fate.Ended(WaitingPeriodHold.End.SENT, txId(0xbb), started + 42L), WaitingPeriodDecisions.settle(hold, listOf(spend(friend), arrived), now))
        assertEquals(Fate.Ended(WaitingPeriodHold.End.CANCELLED, txId(0xbb), started + 42L), WaitingPeriodDecisions.settle(hold, listOf(spend(after.address), arrived), now))
        // a 0 block time is now, never 1970 (iOS 7612c310, audit 2026-12-08-6 M8)
        assertEquals(Fate.Ended(WaitingPeriodHold.End.SENT, txId(0xbb), now), WaitingPeriodDecisions.settle(hold, listOf(spend(friend, at = 0L), arrived), now))
        assertEquals(Fate.Unknown, WaitingPeriodDecisions.settle(hold, listOf(spend(friend, isAccepted = false), arrived), now))
        // another coin on the same address: the same person paid again
        val other = transaction(txId(0xbc), listOf(Spent(txId(0xcc), 0, hold.address)), listOf(friend to KAS))
        assertEquals(Fate.Unknown, WaitingPeriodDecisions.settle(hold, listOf(other, arrived), now))
        // nothing of it half an hour on: it never got there
        assertEquals(Fate.Unknown, WaitingPeriodDecisions.settle(hold, emptyList(), started + 30 * MINUTE))
        assertEquals(Fate.NeverThere, WaitingPeriodDecisions.settle(hold.copy(score = null), emptyList(), started + 30 * MINUTE + 1))
        // a node has shown it, and the history server is behind: still a send (iOS 77cb89a5)
        assertEquals(Fate.Unknown, WaitingPeriodDecisions.settle(hold.copy(score = 5L), emptyList(), started + DAY))
        assertEquals(Fate.Unknown, WaitingPeriodDecisions.settle(hold, listOf(arrived), started + DAY))
    }

    @Test
    fun `a rule's history brings back the sends it started`() {
        val deposit = transaction(txId(1), pays = listOf(rule.address to 10 * KAS))
        fun start(payload: String?, to: String = hold.address, id: Int = 0xaa) =
            transaction(txId(id), listOf(Spent(txId(1), 0, rule.address)), listOf(to to 5 * KAS, after.address to 4 * KAS), at = started, payload = payload)
        val read = WaitingPeriodDecisions.read(rule, listOf(start("kmr:1:hold:$friend"), deposit), emptySet(), now = started + DAY)
        assertEquals(setOf("${txId(1)}:0"), read.received)
        assertEquals(setOf("${txId(1)}:0"), read.spent)
        // dated when it was started, not when it was found (L3)
        assertEquals(listOf(hold.copy(isUnsure = false, spent = null)), read.holds)
        fun holds(payload: String?, to: String = hold.address, known: Set<String> = emptySet()) =
            WaitingPeriodDecisions.read(rule, listOf(start(payload, to), deposit), known, started).holds
        assertTrue(holds("kmr:1:hold:$friend", known = setOf(hold.txId)).isEmpty())
        assertTrue(holds(null).isEmpty())
        assertTrue(holds("hello").isEmpty())
        // the payload only says who; the script has to agree
        assertTrue(holds("kmr:1:hold:${KaspaAddress.encode("kaspa", 0x00, bytes(0x55))}").isEmpty())
        assertTrue(holds("kmr:1:hold:$friend", to = after.address).isEmpty())
        // one the network never accepted says nothing at all
        val refused = WaitingPeriodDecisions.read(rule, listOf(start("kmr:1:hold:$friend").copy(isAccepted = false)), emptySet(), started)
        assertTrue(refused.spent.isEmpty() && refused.holds.isEmpty())
        // a 0 block time is dated when it's found, never 1970: a hold that read as already over never warned (M8)
        val unblocked = WaitingPeriodDecisions.read(rule, listOf(start("kmr:1:hold:$friend").copy(blockTime = 0L)), emptySet(), now = started + DAY)
        assertEquals(started + DAY, unblocked.holds.single().startedAt)
    }

    @Test
    fun `what a rule received and nobody has is looked up`() {
        val reading = WaitingPeriodDecisions.Reading(received = setOf("a:0", "b:0", "c:0", "d:0"), spent = setOf("a:0"), holds = emptyList())
        assertEquals(listOf("d:0"), WaitingPeriodDecisions.notThere(reading, spentHere = setOf("b:0"), coins = mapOf("c:0" to "600:0")))
    }

    @Test
    fun `a send leaves by the network's count`() {
        assertFalse(WaitingPeriodDecisions.isOver(0L, 6_000L, 1_000_000L))
        assertFalse(WaitingPeriodDecisions.isOver(100L, 6_000L, 6_105L))
        assertTrue(WaitingPeriodDecisions.isOver(100L, 6_000L, 6_106L))
    }

    @Test
    fun `holds are kept as they were, sorted and added up`() {
        val ended = hold.copy(txId = txId(2), end = WaitingPeriodHold.End.SENT, endTxId = "e", endedAt = started + 9, isUnsure = false, spent = null, name = "Ada", score = 4L)
        val pending = hold.copy(txId = txId(3), pending = WaitingPeriodHold.End.CANCELLED, pendingAt = 5L)
        val later = hold.copy(txId = txId(4), wait = 3600)
        val all = listOf(later, ended, pending, hold)
        assertEquals(all, WaitingPeriodStorage.decodeHolds(WaitingPeriodStorage.encodeHolds(all)))
        assertEquals(emptyList<WaitingPeriodHold>(), WaitingPeriodStorage.decodeHolds("broken"))
        assertEquals(listOf(hold, later), WaitingPeriodManager.waiting(all))
        assertEquals(listOf(ended, pending), WaitingPeriodManager.past(all))
        assertEquals(KAS + 10 * KAS, WaitingPeriodManager.total(mapOf(600 to KAS), all))
        assertEquals(listOf(600, 86_400), WaitingPeriodStorage.decodeWaits(WaitingPeriodStorage.encodeWaits(listOf(86_400, 600, 7, 600))))
        assertEquals(mapOf("600" to 3L), WaitingPeriodStorage.decodeNumbers(WaitingPeriodStorage.encodeNumbers(mapOf("600" to 3L))))
        assertEquals("Ada", WaitingPeriodManager.title(ended, emptyMap()))
        assertEquals("Bo", WaitingPeriodManager.title(hold, mapOf(friend to "Bo")))
        assertEquals("${friend.take(12)}...${friend.takeLast(6)}", WaitingPeriodManager.title(hold, emptyMap()))
    }

    @Test
    fun `a wake-up comes after the wait, never at once`() {
        assertEquals(675_000L, WaitingPeriodReminders.delayMs(hold, started))
        assertEquals(60_000L, WaitingPeriodReminders.delayMs(hold, started + DAY))
        assertTrue(WaitingPeriodReminders.remindsStill(hold, started + 11 * MINUTE - 1))
        assertFalse(WaitingPeriodReminders.remindsStill(hold, started + 11 * MINUTE))
    }

    companion object {
        private lateinit var chain: List<WaitingPeriod>

        @BeforeClass
        @JvmStatic
        fun makeChain() {
            chain = runBlocking { WaitingPeriod.chain(CovenantKeys.root(ByteArray(64) { 0x07 }), wait = 600, length = 3) }
        }
    }
}
