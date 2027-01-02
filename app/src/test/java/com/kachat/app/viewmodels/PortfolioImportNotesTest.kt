package com.kachat.app.viewmodels

import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.models.noteWithoutTransactionId
import com.kachat.app.models.transactionId
import com.kachat.app.models.withoutTransactionIdNote
import com.kachat.app.repository.PRICE_LOADING_NOTE
import com.kachat.app.repository.PRICE_UNAVAILABLE_NOTE
import com.kachat.app.repository.isPricePending
import com.kachat.app.repository.settledNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS e296b0d8 (owner 2027-01-01): an entry's transaction ID has a row of its own, never its note. */
class PortfolioImportNotesTest {
    private val txId = "0a".repeat(32)

    private fun row(notes: String?, source: String? = txId) = PortfolioTransactionEntity(
        id = "1", walletAddress = "w", portfolioId = "p", type = "buy", amountSompi = 1L, fiatValue = 0.0,
        timestampMillis = 0L, notes = notes, sourceAddress = "kaspa:a", sourceTxId = source,
    )

    @Test
    fun `the marker is recognised alone or after a note`() {
        assertTrue(isPricePending(PRICE_LOADING_NOTE))
        assertTrue(isPricePending(PRICE_UNAVAILABLE_NOTE))
        assertTrue(isPricePending("rent · $PRICE_LOADING_NOTE"))
        assertFalse(isPricePending("rent"))
        assertFalse(isPricePending(null))
        assertFalse(isPricePending(""))
    }

    @Test
    fun `once priced the marker goes and a note stays`() {
        assertEquals("rent", settledNote("rent · $PRICE_UNAVAILABLE_NOTE"))
        assertNull(settledNote(PRICE_LOADING_NOTE))
        assertNull(settledNote(PRICE_UNAVAILABLE_NOTE))
        assertNull(settledNote(null))
        assertNull(settledNote("  "))
        assertEquals("rent", settledNote("rent"))
    }

    @Test
    fun `a row's transaction ID, from its address or its swap`() {
        assertEquals(txId, row(null).transactionId)
        assertEquals(txId, row(null, source = "changenow:$txId").transactionId)
        // an exchange's id, a row typed by hand, and no ID at all
        assertNull(row(null, source = "changenow:abc123").transactionId)
        assertNull(row(null, source = null).transactionId)
        assertNull(row(null, source = "z".repeat(64)).transactionId)
    }

    @Test
    fun `what older builds wrote in the note is taken out as it is read`() {
        assertNull(row(txId).withoutTransactionIdNote().notes)
        // still waiting for its price: it keeps waiting
        assertEquals(PRICE_LOADING_NOTE, row("$txId · $PRICE_LOADING_NOTE").withoutTransactionIdNote().notes)
        assertEquals(PRICE_UNAVAILABLE_NOTE, row("$txId · $PRICE_UNAVAILABLE_NOTE").withoutTransactionIdNote().notes)
        assertEquals("kUSDT swap (Trestly)", noteWithoutTransactionId("kUSDT swap (Trestly) $txId", "changenow:$txId"))
    }

    @Test
    fun `what somebody typed stays`() {
        val typed = row("rent $txId")
        assertSame(typed, typed.withoutTransactionIdNote())
        assertEquals("rent", noteWithoutTransactionId("rent", txId))
        // another transaction's ID, or a row with no source
        assertEquals("0b".repeat(32), noteWithoutTransactionId("0b".repeat(32), txId))
        assertEquals(txId, noteWithoutTransactionId(txId, null))
        assertEquals("ChangeNOW swap abc", noteWithoutTransactionId("ChangeNOW swap abc", "changenow:abc"))
    }
}
