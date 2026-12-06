package com.kachat.app.viewmodels

import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.repository.PRICE_LOADING_NOTE
import com.kachat.app.repository.PRICE_UNAVAILABLE_NOTE
import com.kachat.app.repository.importedNote
import com.kachat.app.repository.isPricePending
import com.kachat.app.repository.settledNote
import com.kachat.app.repository.withTransactionIdNote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS bbb15042 (owner 2026-12-04): a row imported from an address has its transaction ID as its
 *  note, the price marker after it while its price loads. */
class PortfolioImportNotesTest {
    private val txId = "0a".repeat(32)

    private fun row(notes: String?, address: String? = "kaspa:a", source: String? = txId) = PortfolioTransactionEntity(
        id = "1", walletAddress = "w", portfolioId = "p", type = "buy", amountSompi = 1L, fiatValue = 0.0,
        timestampMillis = 0L, notes = notes, sourceAddress = address, sourceTxId = source,
    )

    @Test
    fun `the marker is recognised alone or after the transaction ID`() {
        assertTrue(isPricePending(PRICE_LOADING_NOTE))
        assertTrue(isPricePending(PRICE_UNAVAILABLE_NOTE))
        assertTrue(isPricePending(importedNote(txId, pricePending = true)))
        assertFalse(isPricePending(importedNote(txId, pricePending = false)))
        assertFalse(isPricePending(null))
        assertFalse(isPricePending(""))
    }

    @Test
    fun `once priced the marker goes and the transaction ID stays`() {
        assertEquals(txId, settledNote(importedNote(txId, pricePending = true)))
        assertEquals(txId, settledNote("$txId · $PRICE_UNAVAILABLE_NOTE"))
        assertEquals(txId, settledNote(txId))
        assertNull(settledNote(PRICE_LOADING_NOTE))
        assertNull(settledNote(PRICE_UNAVAILABLE_NOTE))
        assertNull(settledNote(null))
        assertNull(settledNote("  "))
        assertEquals("rent", settledNote("rent"))
    }

    @Test
    fun `a row imported before gets its transaction ID, never over a note someone wrote`() {
        assertEquals(txId, withTransactionIdNote(row(null))?.notes)
        assertEquals(txId, withTransactionIdNote(row(""))?.notes)
        // still waiting for its price: it keeps waiting
        assertEquals("$txId · $PRICE_LOADING_NOTE", withTransactionIdNote(row(PRICE_UNAVAILABLE_NOTE))?.notes)
        assertNull(withTransactionIdNote(row("rent")))
        assertNull(withTransactionIdNote(row(txId)))
        // a manual row, and a swap's (its key isn't a transaction ID)
        assertNull(withTransactionIdNote(row(null, address = null)))
        assertNull(withTransactionIdNote(row(null, source = null)))
        assertNull(withTransactionIdNote(row(null, source = "changenow:abc")))
        assertNull(withTransactionIdNote(row(null, source = "z".repeat(64))))
    }
}
