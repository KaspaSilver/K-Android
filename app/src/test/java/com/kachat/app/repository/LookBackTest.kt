package com.kachat.app.repository

import com.kachat.app.models.DeletedContactEntity
import com.kachat.app.models.ReactionEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Looking back for what was missed (iOS e0b9b90f, audit 2027-01-02). */
class LookBackTest {
    private val hour = LookBack.HOUR_MS
    private val day = LookBack.DAY_MS
    private val now = 1_800_000_000_000L

    // MARK: - When, and how far

    @Test
    fun `every six hours, a day where it costs`() {
        assertTrue("never yet", LookBack.isDue(null, savesPower = true, nowMs = now))
        assertFalse(LookBack.isDue(now - 6 * hour + 1, savesPower = false, nowMs = now))
        assertTrue(LookBack.isDue(now - 6 * hour, savesPower = false, nowMs = now))
        assertFalse(LookBack.isDue(now - 23 * hour, savesPower = true, nowMs = now))
        assertTrue(LookBack.isDue(now - 24 * hour, savesPower = true, nowMs = now))
        assertTrue("a clock since set back", LookBack.isDue(now + day, savesPower = false, nowMs = now))
    }

    @Test
    fun `from a day before the last one, a week at most`() {
        assertEquals(7, LookBack.days(null, now))
        assertEquals(1, LookBack.days(now - 6 * hour, now))
        assertEquals(3, LookBack.days(now - 2 * day - hour, now))
        assertEquals(7, LookBack.days(now - 40 * day, now))
    }

    @Test
    fun `one that failed waits half an hour, then twice as long, six hours at most`() {
        assertFalse(LookBack.isTooSoon(null, 3, now))
        assertTrue(LookBack.isTooSoon(now - hour / 2 + 1, 0, now))
        assertFalse(LookBack.isTooSoon(now - hour / 2, 0, now))
        assertTrue(LookBack.isTooSoon(now - hour, 2, now))
        assertFalse(LookBack.isTooSoon(now - 2 * hour, 2, now))
        assertFalse(LookBack.isTooSoon(now - 6 * hour, 50, now))
        assertFalse("tried at a time that hasn't come", LookBack.isTooSoon(now + hour, 0, now))
    }

    // MARK: - The inbox's place

    private fun row(id: String, at: Long, sender: String = "kaspa:a") = InboxLook.Row(id, sender, at)

    @Test
    fun `every look goes back an hour, or as far as it's told`() {
        assertEquals(now - hour, InboxLook.since(now, 0L))
        assertEquals(now - 2 * day, InboxLook.since(now, 2 * day))
        assertEquals(0L, InboxLook.since(5L, 0L))
    }

    @Test
    fun `the next look starts at the newest whose sender is known`() {
        assertEquals(now - 10, InboxLook.nextCursor(listOf(row("1", now - 50), row("2", now - 10)), true, emptyList(), now))
        assertNull(InboxLook.nextCursor(emptyList(), true, emptyList(), now))
    }

    @Test
    fun `never past one with no sender yet, for a day`() {
        val waiting = listOf(row("1", now - 500), row("2", now - 300, sender = ""), row("3", now - 10))
        assertEquals(now - 301, InboxLook.nextCursor(waiting, true, emptyList(), now))
        val old = listOf(row("1", now - 2 * day, sender = ""), row("2", now - 10))
        assertEquals(now - 10, InboxLook.nextCursor(old, true, emptyList(), now))
        // behind more than a look reads, it would hold up everyone after it
        assertEquals(now - 10, InboxLook.nextCursor(waiting, false, emptyList(), now))
    }

    @Test
    fun `never past one whose sender's messages didn't come in`() {
        val found = listOf(row("1", now - 500), row("2", now - 10))
        assertEquals(now - 501, InboxLook.nextCursor(found, true, listOf(now - 500), now))
    }

    // MARK: - Pages

    private data class Item(val id: String, val at: Long)

    private fun read(limit: Int, maxPages: Int, pages: suspend (Int, Long?) -> List<Item>) =
        runBlocking { PagedRead.read<Item>(limit, maxPages, null, { it.id }, { it.at }, pages) }

    @Test
    fun `pages are read to the end, each row once`() {
        val all = (1..5).map { Item("i$it", it.toLong()) }
        val result = read(2, 10) { limit, from -> all.filter { from == null || it.at >= from }.take(limit) }
        assertEquals(all, result.items)
        assertTrue(result.reachedEnd)
    }

    @Test
    fun `stopped early, it isn't the end`() {
        val all = (1..50).map { Item("i$it", it.toLong()) }
        val capped = read(5, 2) { limit, from -> all.filter { from == null || it.at >= from }.take(limit) }
        assertFalse(capped.reachedEnd)
        var calls = 0
        val failed = read(5, 10) { limit, from ->
            if (++calls > 1) error("down")
            all.filter { from == null || it.at >= from }.take(limit)
        }
        assertEquals(5, failed.items.size)
        assertFalse(failed.reachedEnd)
        assertThrows(IllegalStateException::class.java) { read(5, 10) { _, _ -> error("down") } }
    }

    // MARK: - Reactions

    private fun reaction(at: Long, status: String = "sent") =
        ReactionEntity("m", "kaspa:me", "kaspa:a", "👍", "r", at, deliveryStatus = status)

    @Test
    fun `an older reaction read again undoes nothing`() {
        assertFalse(ReactionOrder.isOutdated(null, 5))
        assertTrue(ReactionOrder.isOutdated(reaction(10), 5))
        assertFalse(ReactionOrder.isOutdated(reaction(10), 10))
        assertFalse(ReactionOrder.isOutdated(reaction(10), 11))
        assertFalse("one of yours that never showed as sent", ReactionOrder.isOutdated(reaction(10, "failed"), 5))
        assertEquals(7L, ReactionOrder.timeOf(7, now))
        assertEquals(now, ReactionOrder.timeOf(0, now))
    }

    // MARK: - After an unblock

    @Test
    fun `what they wrote while blocked stays out`() {
        val deleted = DeletedContactEntity("kaspa:a", "kaspa:me", deletedAt = 1_000L, deletedAtTxIds = "a,b")
        val heard = DeletionMark.hearingFromNow(deleted, now)!!
        assertEquals(now - DeletionMark.STARTING_NOW_MARGIN_MS, heard.deletedAt)
        assertEquals("", heard.deletedAtTxIds)
        assertNull(DeletionMark.hearingFromNow(deleted.copy(lifted = true), now))
        assertNull("deleted since", DeletionMark.hearingFromNow(deleted.copy(deletedAt = now), now))
    }

    // MARK: - Public chats

    @Test
    fun `a message the indexer hasn't got to isn't missing yet`() {
        val served = now - 600_000L
        assertTrue(IndexerAbsence.mayNotBeThereYet(now - 60_000L, null, served, now))
        assertFalse("older than what it has", IndexerAbsence.mayNotBeThereYet(served - 1, null, served, now))
        assertFalse("an older page", IndexerAbsence.mayNotBeThereYet(now - 60_000L, now, served, now))
        assertFalse("waited long enough", IndexerAbsence.mayNotBeThereYet(now - IndexerAbsence.BEHIND_GRACE_MS - 1, null, 0L, now))
    }

    @Test
    fun `a room message is counted in characters, an emoji as one`() {
        assertTrue(BroadcastRepository.fitsRoom("a".repeat(25_000)))
        assertFalse(BroadcastRepository.fitsRoom("a".repeat(25_001)))
        assertTrue(BroadcastRepository.fitsRoom("😀".repeat(25_000)))
    }
}
