package com.kachat.app.repository

import com.kachat.app.models.MessageEntity
import com.kachat.app.util.ContextualMediaFrame
import com.kachat.app.util.VoicePartTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "Receiving… 10 of 12" causes (iOS 1e8a5e22, audit 2026-12-06 H1, M6, L20): cuts keep a
 * multi-part photo whole, the thread keeps rows its window lets go of, a stuck indexer page grows
 * or reads as incomplete, and an incomplete photo is re-fetched.
 */
class MediaPartIntegrityTest {

    private val noteId = "00112233445566778899aabbccddeeff"
    private val otherNoteId = "ffeeddccbbaa99887766554433221100"

    private fun photoPart(index: Int, count: Int, id: String = noteId): String {
        val tag = VoicePartTag.of(id, index, count)!!
        return ContextualMediaFrame.mediaFileJson(tag.photoFileName, 75, "image/jpeg", "data:image/jpeg;base64," + "A".repeat(100), mediaPart = tag)
    }

    private fun row(
        n: Int,
        body: String? = "message $n",
        type: String = "comm",
        direction: String = "received",
        status: String = "sent",
    ) = MessageEntity(
        id = "tx%04d".format(n), contactId = "kaspa:qcontact", walletAddress = "kaspa:qme", type = type,
        direction = direction, plaintextBody = body, encryptedPayload = "", amountSompi = null,
        blockTimestamp = 1_000_000L + n * 1_000L, deliveryStatus = status,
    )

    // --- the cut (H1) ---

    @Test
    fun `a cut with no part group crossing it stays where it is`() {
        val rows = (0 until 10).map { row(it) }
        assertEquals(4, PartGroupCut.cutKeepingPartGroups(rows, 4, ChatMessagePartAccessors))
        assertEquals(0, PartGroupCut.cutKeepingPartGroups(rows, 0, ChatMessagePartAccessors))
        assertEquals(10, PartGroupCut.cutKeepingPartGroups(rows, 10, ChatMessagePartAccessors))
    }

    @Test
    fun `a cut through a 12-part photo moves back to its first part`() {
        // rows 0..4 text, 5..16 the photo's parts, 17..19 text; cut at 9 splits it 4 / 8
        val rows = (0 until 5).map { row(it) } + (1..12).map { row(4 + it, photoPart(it, 12)) } + (17 until 20).map { row(it) }
        assertEquals(5, PartGroupCut.cutKeepingPartGroups(rows, 9, ChatMessagePartAccessors))
    }

    @Test
    fun `parts of a group wholly before the cut are not pulled in`() {
        val rows = (1..3).map { row(it, photoPart(it, 3, otherNoteId)) } + (4 until 10).map { row(it) }
        assertEquals(5, PartGroupCut.cutKeepingPartGroups(rows, 5, ChatMessagePartAccessors))
    }

    @Test
    fun `the cut moves back at most its reach`() {
        val rows = listOf(row(0, photoPart(1, 2))) + (1 until 10).map { row(it) } + listOf(row(10, photoPart(2, 2)))
        assertEquals(10, PartGroupCut.cutKeepingPartGroups(rows, 10, ChatMessagePartAccessors, reach = 5))
        assertEquals(0, PartGroupCut.cutKeepingPartGroups(rows, 10, ChatMessagePartAccessors, reach = 10))
    }

    @Test
    fun `a sent part and a received part of one id are different notes`() {
        val rows = listOf(row(0, photoPart(1, 2), direction = "sent"), row(1), row(2, photoPart(2, 2)))
        assertEquals(2, PartGroupCut.cutKeepingPartGroups(rows, 2, ChatMessagePartAccessors))
    }

    @Test
    fun `the store window keeps a cut photo's older parts and the rows between them`() {
        // 30 rows: 0..9 text, 10..21 a 12-part photo, 22..29 text; the window of 15 starts at 15
        val all = (0 until 10).map { row(it) } + (1..12).map { row(9 + it, photoPart(it, 12)) } + (22 until 30).map { row(it) }
        val kept = PartGroupCut.windowKeepingPartGroups(all, limit = 15, unsentLimit = 50, reach = 24)
        assertEquals(all.subList(10, 30).map { it.id }, kept.map { it.id })
    }

    @Test
    fun `the store window drops reach rows that keep no group whole`() {
        val all = (0 until 30).map { row(it) }
        val kept = PartGroupCut.windowKeepingPartGroups(all, limit = 15, unsentLimit = 50, reach = 24)
        assertEquals(all.takeLast(15).map { it.id }, kept.map { it.id })
    }

    @Test
    fun `the store window keeps handshakes and unsent rows wherever they are`() {
        val handshake = row(0, "hs", type = "handshake")
        val failed = row(1, "failed send", direction = "sent", status = "failed")
        // what the query answers: the two sticky rows, then the newest limit + reach
        val all = listOf(handshake, failed) + (10 until 40).map { row(it) }
        val kept = PartGroupCut.windowKeepingPartGroups(all, limit = 10, unsentLimit = 50, reach = 24)
        assertEquals(listOf(handshake.id, failed.id) + (30 until 40).map { row(it).id }, kept.map { it.id })
    }

    @Test
    fun `an unsent row past the unsent cap is not sticky`() {
        val olderUnsent = row(5, "old pending", direction = "sent", status = "pending")
        val newerUnsent = row(6, "new pending", direction = "sent", status = "pending")
        val all = (0 until 5).map { row(it) } + listOf(olderUnsent, newerUnsent) + (7 until 12).map { row(it) }
        val kept = PartGroupCut.windowKeepingPartGroups(all, limit = 3, unsentLimit = 1, reach = 24)
        assertEquals(listOf(newerUnsent.id) + (9 until 12).map { row(it).id }, kept.map { it.id })
    }

    @Test
    fun `a window no longer than its limit is left alone`() {
        val all = (0 until 5).map { row(it) }
        assertEquals(all, PartGroupCut.windowKeepingPartGroups(all, limit = 10, unsentLimit = 50))
    }

    // --- the sliding window (H1, Android side) ---

    @Test
    fun `rows that slide out of the window's old end are found`() {
        val previous = (0 until 10).map { row(it) }
        val current = (3 until 13).map { row(it) }
        assertEquals((0 until 3).map { row(it).id }, ThreadWindowSlide.slidOut(previous, current).map { it.id })
    }

    @Test
    fun `a row deleted from inside the window never counts as slid out`() {
        val previous = (5 until 15).map { row(it) }
        // row 9 deleted: the window fills up again from below with row 4
        val current = ((4 until 15).map { row(it) }).filter { it.id != row(9).id }
        assertTrue(ThreadWindowSlide.slidOut(previous, current).isEmpty())
    }

    @Test
    fun `an old handshake in the window is not its edge`() {
        val handshake = row(0, "hs", type = "handshake")
        val previous = listOf(handshake) + (10 until 20).map { row(it) }
        val current = listOf(handshake) + (12 until 22).map { row(it) }
        assertEquals(listOf(row(10).id, row(11).id), ThreadWindowSlide.slidOut(previous, current).map { it.id })
    }

    @Test
    fun `an emptied window lets nothing slide`() {
        assertTrue(ThreadWindowSlide.slidOut((0 until 5).map { row(it) }, emptyList()).isEmpty())
        assertTrue(ThreadWindowSlide.slidOut(emptyList(), (0 until 5).map { row(it) }).isEmpty())
    }

    @Test
    fun `a retried old failed send never slides out as a ghost`() {
        // audit 2026-12-07 M2: the old failed row went pending on Retry, then was replaced by its
        // sent copy under a new id at the window's new end
        val retried = row(1, "old send", direction = "sent", status = "pending")
        val previous = listOf(retried) + (10 until 20).map { row(it) }
        val current = (10 until 20).map { row(it) } + row(30, "old send", direction = "sent")
        assertTrue(ThreadWindowSlide.slidOut(previous, current).isEmpty())
    }

    @Test
    fun `only sent rows slide, never a deleted handshake or failed send`() {
        val handshake = row(0, "hs", type = "handshake")
        val failed = row(1, "failed", direction = "sent", status = "failed")
        val previous = listOf(handshake, failed) + (10 until 20).map { row(it) }
        val current = (12 until 22).map { row(it) }
        assertEquals(listOf(row(10).id, row(11).id), ThreadWindowSlide.slidOut(previous, current).map { it.id })
    }

    // --- the next older page's cursor (audit 2026-12-07 H1) ---

    @Test
    fun `an old handshake or failed send in the window is not where the next page starts`() {
        val handshake = row(0, "hs", type = "handshake")
        val failed = row(1, "failed", direction = "sent", status = "failed")
        val window = listOf(handshake, failed) + (200 until 360).map { row(it) }
        assertEquals(row(200).id, ThreadWindowSlide.pageCursor(emptyList(), window)?.id)
    }

    @Test
    fun `held older pages carry the cursor further back`() {
        val handshake = row(0, "hs", type = "handshake")
        val window = listOf(handshake) + (200 until 360).map { row(it) }
        // a page read from row 200 brings the rows before it (sticky ones it passes included)
        val older = (150 until 200).map { row(it) }
        assertEquals(row(150).id, ThreadWindowSlide.pageCursor(older, window)?.id)
        val olderWithHandshake = listOf(handshake) + (1 until 200).map { row(it) }
        assertEquals(handshake.id, ThreadWindowSlide.pageCursor(olderWithHandshake, window)?.id)
    }

    @Test
    fun `a window with no sent row pages from its oldest non-handshake`() {
        val handshake = row(0, "hs", type = "handshake")
        val pending = (5 until 8).map { row(it, direction = "sent", status = "pending") }
        assertEquals(row(5).id, ThreadWindowSlide.pageCursor(emptyList(), listOf(handshake) + pending)?.id)
        assertEquals(handshake.id, ThreadWindowSlide.pageCursor(emptyList(), listOf(handshake))?.id)
        assertNull(ThreadWindowSlide.pageCursor(emptyList(), emptyList()))
    }

    // --- indexer paging (M6) ---

    @Test
    fun `a stuck page grows four times over up to 500, then the read is incomplete`() {
        assertEquals(200, ContextualPaging.grownLimitAfterStall(50, 50, 0))
        assertEquals(500, ContextualPaging.grownLimitAfterStall(200, 50, 1))
        assertNull(ContextualPaging.grownLimitAfterStall(500, 50, 2))
        assertNull(ContextualPaging.grownLimitAfterStall(10, 50, 3))
        // a page stepped down below the base grows back to at least the base
        assertEquals(50, ContextualPaging.grownLimitAfterStall(10, 50, 0))
    }

    // --- re-fetching an incomplete photo (L20) ---

    @Test
    fun `missing parts count each index once and only this note's`() {
        val tag = VoicePartTag.of(noteId, 3, 12)!!
        val others = (1..10).filter { it != 3 }.map { VoicePartTag.of(noteId, it, 12)!! } +
            VoicePartTag.of(noteId, 1, 12)!! + // a duplicate
            VoicePartTag.of(otherNoteId, 11, 12)!! + // another note
            VoicePartTag.of(noteId, 11, 11)!! // another count
        assertEquals(2, PartGroupRecheck.missingParts(tag, others))
        val all = (1..12).filter { it != 3 }.map { VoicePartTag.of(noteId, it, 12)!! }
        assertEquals(0, PartGroupRecheck.missingParts(tag, all))
        assertEquals(1, PartGroupRecheck.missingParts(VoicePartTag.of(noteId, 1, 2)!!, emptyList()))
    }

    @Test
    fun `only parts mined within a week are re-fetched, from five minutes before the earliest`() {
        val now = 10_000_000_000L
        assertTrue(PartGroupRecheck.isRecent(now - 60_000L, now))
        assertTrue(PartGroupRecheck.isRecent(now - PartGroupRecheck.RECENT_MS + 1, now))
        assertFalse(PartGroupRecheck.isRecent(now - PartGroupRecheck.RECENT_MS, now))
        assertFalse(PartGroupRecheck.isRecent(0L, now))
        assertEquals(now - 5 * 60_000L, PartGroupRecheck.rewindFloor(now))
        assertEquals(0L, PartGroupRecheck.rewindFloor(1_000L))
    }

    @Test
    fun `a contact gets at most three rewinds a session`() {
        // audit 2026-12-07 L1
        assertTrue(PartGroupRecheck.mayRewind(0))
        assertTrue(PartGroupRecheck.mayRewind(2))
        assertFalse(PartGroupRecheck.mayRewind(3))
        assertFalse(PartGroupRecheck.mayRewind(10))
    }
}
