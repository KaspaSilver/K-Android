package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A gift or invite makes a chat on both sides (iOS 0e2946a6), and its notice opens that chat (iOS 46d49917). */
class GiftNoteRowsTest {
    private val row = "ab".repeat(32)

    @Test
    fun `a gift or invite row reads as its note, whichever side it's on`() {
        val ids = setOf(row)
        val notes = mapOf(row to GiftRequestChat.NOTE_GIFT)
        for (isOutgoing in listOf(true, false)) {
            assertEquals(
                GiftRequestChat.Card.Note(GiftRequestChat.NOTE_GIFT),
                GiftRequestChat.card(row, isOutgoing, ids, "kaspa:me", null, null, null, emptyMap(), emptyList(), notes = notes),
            )
        }
        // not a note: a request's own card
        assertEquals(
            GiftRequestChat.Card.Asked,
            GiftRequestChat.card(row, true, ids, "kaspa:me", null, null, null, emptyMap(), emptyList()),
        )
    }

    @Test
    fun `an invite's row id is stable and the iPhone's`() {
        val id = GiftRequestChat.noteId("invite:kaspa:link")
        assertEquals(id, GiftRequestChat.noteId("INVITE:kaspa:LINK"))
        assertEquals(64, id.length)
        // SHA-256 of "kachat-gift-note:invite:kaspa:link", as iPhone's `noteId` makes it
        assertEquals("068413d990613dc688dcdb081d1c84b998a31f57e3b0575b67d7cb80f6fd0981", id)
    }

    @Test
    fun `only a transaction id routes to a chat`() {
        assertEquals(row, GiftOpenedChatRoute.txId(row.uppercase()))
        assertNull(GiftOpenedChatRoute.txId("gift:kaspa:x"))
        assertNull(GiftOpenedChatRoute.txId(null))
    }
}
