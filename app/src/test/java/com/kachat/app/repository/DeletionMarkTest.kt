package com.kachat.app.repository

import com.kachat.app.models.DeletedContactEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When a deleted chat is a chat again (iOS 03fbc59c, audit 2026-12-26 M2; bots 1e5ef6ca). */
class DeletionMarkTest {
    private val deleted = DeletedContactEntity("kaspa:friend", "kaspa:me", deletedAt = 1_000L, deletedAtTxIds = "a,b")

    private fun answer(row: DeletedContactEntity?, isBot: Boolean = false, isOldNews: Boolean = false, id: String = "tx") =
        DeletionMark.forNewRow(row, id, isBot = isBot, isOldNews = isOldNews)

    @Test
    fun `something new from someone deleted takes the mark off`() {
        assertEquals(DeletionMark.Answer.LIFT_AND_FILE, answer(deleted))
        assertEquals(DeletionMark.Answer.FILE, answer(null))
        assertEquals(DeletionMark.Answer.FILE, answer(deleted.copy(lifted = true)))
    }

    @Test
    fun `what was there before stays deleted, and a deleted bot's messages are dropped`() {
        assertEquals(DeletionMark.Answer.DROP, answer(deleted, isOldNews = true))
        assertEquals(DeletionMark.Answer.DROP, answer(deleted, isBot = true))
        assertEquals("added back", DeletionMark.Answer.FILE, answer(deleted.copy(lifted = true), isBot = true))
    }

    @Test
    fun `a message being written is the send's to clear`() {
        assertEquals(DeletionMark.Answer.FILE, answer(deleted, isBot = true, id = "pending_1"))
    }

    @Test
    fun `the floor stays where the deletion was`() {
        assertEquals(deleted.copy(lifted = true), DeletionMark.lifted(deleted, startingNow = false, nowMs = 9_000_000L))
        assertNull(DeletionMark.lifted(deleted.copy(lifted = true), startingNow = true, nowMs = 9_000_000L))
    }

    @Test
    fun `a bot added back starts two minutes before now`() {
        assertEquals(
            deleted.copy(lifted = true, deletedAt = 9_000_000L - 120_000L, deletedAtTxIds = ""),
            DeletionMark.lifted(deleted, startingNow = true, nowMs = 9_000_000L),
        )
        // deleted a moment ago: its own floor is the later one
        val justNow = deleted.copy(deletedAt = 8_990_000L)
        assertEquals(justNow.copy(lifted = true), DeletionMark.lifted(justNow, startingNow = true, nowMs = 9_000_000L))
    }
}
