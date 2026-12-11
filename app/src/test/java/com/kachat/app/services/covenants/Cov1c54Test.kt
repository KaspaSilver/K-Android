package com.kachat.app.services.covenants

import com.google.gson.Gson
import com.google.gson.JsonParser
import com.kachat.app.services.SendOutcomeUnknownException
import com.kachat.app.services.covenants.CovenantFixtures.KAS
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.covenants.CovenantFixtures.txId
import com.kachat.app.services.invites.InviteManager
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesActions
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.services.kachatnames.PendingRegistration
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.SavedJsonList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test

/** iPhone 1c54aa68's money-path fixes in Kaspa Gifts, invites, Waiting Period and `.kachat` claims. */
class Cov1c54Test {
    private val giver = KaspaAddress.encode("kaspa", 0x00, bytes(0x44))
    private val opener = KaspaAddress.encode("kaspa", 0x00, bytes(0x55))

    // Saved lists, entry by entry (audit 2026-12-10-3 M1)

    @Test
    fun `an unreadable saved entry is kept and written back after the others`() {
        val read = SavedJsonList.read("""[{"n":1},{"bad":true},{"n":3}]""") { row -> row.asJsonObject.get("n").asInt }
        assertEquals(listOf(1, 3), read.items)
        assertEquals(1, read.unreadable.size)
        assertFalse(read.notAList)
        val written = SavedJsonList.keeping("""[{"n":1},{"n":3},{"n":4}]""", read.unreadable)
        assertEquals(JsonParser.parseString("""[{"n":1},{"n":3},{"n":4},{"bad":true}]"""), JsonParser.parseString(written))
    }

    @Test
    fun `saved text that isn't a list reads as empty and says so`() {
        val read = SavedJsonList.read("{not json") { it.asInt }
        assertTrue(read.notAList)
        assertTrue(read.items.isEmpty())
        assertFalse(SavedJsonList.read(null) { it.asInt }.notAList)
        assertEquals("waiting_holds_x_unreadable", SavedJsonList.asideKey("waiting_holds_x"))
    }

    @Test
    fun `gifts, holds and invites keep the rows they can't read`() {
        val gifts = KaspaGiftStorage.readGiven(
            """[{"address":"a","expiresAt":1,"amountSompi":2,"createdAt":3},{"address":"b"}]"""
        )
        assertEquals(listOf("a"), gifts.items.map { it.address })
        assertEquals(1, gifts.unreadable.size)
        val holds = WaitingPeriodStorage.readHolds("""[{"txId":"t"},{"txId":"u","wait":600,"index":0,"address":"x","to":"y","sompi":5,"startedAt":9}]""")
        assertEquals(listOf("u"), holds.items.map { it.txId })
        assertEquals(1, holds.unreadable.size)
        val made = InviteManager.readMade("""[{"coin":"c:0","address":"a","createdAt":1},7]""")
        assertEquals(listOf("c:0"), made.items.map { it.coin })
        assertEquals(1, made.unreadable.size)
    }

    // .kachat claims (audit 2026-12-10-5 M1, 2026-12-10-6 R1)

    private fun claim(id: String, name: String, stage: PendingRegistration.Stage, supersededBy: String? = null) = PendingRegistration(
        id = id, name = name, years = 1, owner = "00", commitTxId = txId(1), commitScript = "00", stage = stage,
        createdAt = 0, updatedAt = 0, supersededBy = supersededBy,
    )

    @Test
    fun `a commit whose answer was lost may have gone, a refusal did not`() {
        assertTrue(KachatNamesActions.commitMayHaveGone(SendOutcomeUnknownException(txId(2), Exception("lost"))))
        assertTrue(KachatNamesActions.commitMayHaveGone(kotlinx.coroutines.CancellationException("cut short")))
        assertTrue(KachatNamesActions.commitMayHaveGone(KachatNamesService.ServiceError.SubmitMismatch("a", "b")))
        assertFalse(KachatNamesActions.commitMayHaveGone(IllegalStateException("rejected by the node")))
    }

    @Test
    fun `try again is refused while another claim of the name runs or a newer one retired it`() {
        val failed = claim("A", "alice", PendingRegistration.Stage.FAILED)
        val running = claim("B", "alice", PendingRegistration.Stage.WAITING)
        assertSame(running, KachatNamesActions.retryBlockedBy(failed, listOf(failed, running)))
        // another name, or an old registered record, doesn't count
        assertNull(KachatNamesActions.retryBlockedBy(failed, listOf(failed, claim("C", "bob", PendingRegistration.Stage.WAITING))))
        assertNull(KachatNamesActions.retryBlockedBy(failed, listOf(failed, claim("D", "alice", PendingRegistration.Stage.REGISTERED))))
        // retired by a newer one: refused until that one failed or was cancelled
        val retired = failed.copy(supersededBy = "E")
        val newer = claim("E", "alice", PendingRegistration.Stage.REGISTERED)
        assertSame(newer, KachatNamesActions.retryBlockedBy(retired, listOf(retired, newer)))
        assertNull(KachatNamesActions.retryBlockedBy(retired, listOf(retired, newer.copy(stage = PendingRegistration.Stage.CANCELLED))))
    }

    @Test
    fun `a saved claim missing what it needs is unreadable, not a claim`() {
        val gson = Gson()
        val good = JsonParser.parseString(gson.toJson(claim("A", "alice", PendingRegistration.Stage.WAITING)))
        assertEquals("A", KachatNamesActions.decodePending(gson, good)?.id)
        assertNull(KachatNamesActions.decodePending(gson, JsonParser.parseString("""{"id":"B"}""")))
        assertNull(KachatNamesActions.decodePending(gson, JsonParser.parseString("5")))
        // claims saved before supersededBy still read
        assertNull(KachatNamesActions.decodePending(gson, good)?.supersededBy)
    }

    @Test
    fun `a claim's name is never in a log line`() {
        val tag = KachatNamesActions.logTag("Alice")
        assertEquals(8, tag.length)
        assertEquals(tag, KachatNamesActions.logTag("alice"))
        assertFalse(tag.contains("alice"))
    }

    @Test
    fun `sums of amounts refuse an overflow or a negative amount`() {
        assertEquals(6L, KachatNames.checkedSum(listOf(1L, 2L, 3L)))
        assertNull(KachatNames.checkedSum(listOf(Long.MAX_VALUE, 1L)))
        assertNull(KachatNames.checkedSum(listOf(5L, -1L)))
        assertEquals(0L, KachatNames.checkedSum(emptyList()))
    }

    // Kaspa Gifts in the Explorer (audit 2026-12-10-2 L8)

    @Test
    fun `a gift went home by its largest output, never a speck to the giver`() {
        assertFalse(CovenantReader.wentHome(listOf(opener, giver), listOf(5 * KAS, 1_000L), giver))
        assertTrue(CovenantReader.wentHome(listOf(opener, giver), listOf(1_000L, 5 * KAS), giver))
        // no amounts: only when every output pays the giver
        assertFalse(CovenantReader.wentHome(listOf(opener, giver), emptyList(), giver))
        assertTrue(CovenantReader.wentHome(listOf(giver.uppercase()), emptyList(), giver))
        assertFalse(CovenantReader.wentHome(emptyList(), emptyList(), giver))
    }

    // Batched reads (audit 2026-12-10-3 R4, 2026-12-10-6 MO7)

    @Test
    fun `a coin with no address goes to the asked address its script pays`() {
        val script = KachatNames.unhex(KaspaAddress.getScriptPublicKey(giver))
        val named = coin(txId(1), 0, KAS, script, giver.uppercase())
        val nameless = coin(txId(2), 0, KAS, script, "")
        val stranger = coin(txId(3), 0, KAS, byteArrayOf(1, 2), "")
        val grouped = UtxosByAddress.group(listOf(named, nameless, stranger), listOf(giver, opener))
        assertEquals(setOf(giver.lowercase()), grouped.keys)
        assertEquals(listOf(named, nameless), grouped.getValue(giver.lowercase()))
    }

    @Test
    fun `a waiting period read only in part is unknown, never 0`() {
        val rule = chain[0]
        val ruleAt = mapOf(rule.address to rule)
        assertEquals(mapOf(600 to 0L, 3600 to 0L), WaitingPeriodDecisions.balances(emptyList(), ruleAt, listOf(600, 3600)) { false }.held)
        val partial = WaitingPeriodDecisions.balances(emptyList(), ruleAt, listOf(600, 3600), partial = true, known = mapOf(600 to 7L)) { false }
        assertEquals(mapOf(600 to 7L), partial.held)
        // a coin read for the rule's address, but named by none, still counts
        val nameless = coin(txId(4), 0, 2 * KAS, rule.lockingScript, "")
        val ownScript = runCatching { KaspaAddress.getScriptPublicKey(rule.address) }.getOrNull()
        if (ownScript.equals(KachatNames.hex(rule.lockingScript), ignoreCase = true)) {
            assertEquals(2 * KAS, WaitingPeriodDecisions.balances(listOf(nameless), ruleAt, listOf(600)) { false }.held[600])
        }
    }

    // Invites made on another device (owner 2026-12-10)

    @Test
    fun `a username's coin gone without this phone spending it calls for a look`() {
        assertTrue(InviteManager.namesNeedLook(null, setOf("a:0"), emptySet()))
        assertFalse(InviteManager.namesNeedLook(null, emptySet(), emptySet()))
        assertFalse(InviteManager.namesNeedLook(setOf("a:0"), setOf("a:0"), emptySet()))
        assertTrue(InviteManager.namesNeedLook(setOf("a:0"), setOf("b:0"), emptySet()))
        assertFalse(InviteManager.namesNeedLook(setOf("a:0"), setOf("b:0"), setOf("a:0")))
    }

    // Gift requests a push named (audit 2026-12-10-6 B7)

    @Test
    fun `a new request read during the schedule makes that read its first`() {
        assertEquals(3, GiftRequestManager.nextFollowStep(current = 2, readStep = 2))
        assertEquals(1, GiftRequestManager.nextFollowStep(current = 0, readStep = 4))
    }

    companion object {
        private lateinit var chain: List<WaitingPeriod>

        @BeforeClass
        @JvmStatic
        fun makeChain() {
            chain = runBlocking { WaitingPeriod.chain(CovenantKeys.root(ByteArray(64) { 0x07 }), wait = 600, length = 2) }
        }
    }
}
