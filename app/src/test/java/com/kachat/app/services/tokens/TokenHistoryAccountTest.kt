package com.kachat.app.services.tokens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** kUSDT "Sent" / "Swapped" rows stay with the account the send or trade started on (iOS bf7867f7, audit
 *  2026-12-07 L17). */
class TokenHistoryAccountTest {
    @Test
    fun `rows go to the account the send started on`() {
        assertEquals("kaspa:qa", TokenWallet.historyAccountFor("kaspa:qa", "kaspa:qb"))
        // the signed-in account keeps its own spelling, so its keys stay the same
        assertEquals("kaspa:QB", TokenWallet.historyAccountFor("kaspa:qb", "kaspa:QB"))
        // started on an unknown account: the one signed in
        assertEquals("kaspa:qb", TokenWallet.historyAccountFor(null, "kaspa:qb"))
        // signed out: only the starting account
        assertEquals("kaspa:qa", TokenWallet.historyAccountFor("kaspa:qa", null))
        assertNull(TokenWallet.historyAccountFor(null, null))
    }

    @Test
    fun `a row replaces its own id, newest first`() {
        fun row(id: String, date: Long) = TokenActivity(id = id, kind = TokenActivity.Kind.SENT.raw, units = 1, counterparty = "x", date = date)
        val rows = listOf(row("b", 20), row("a", 10))
        val inserted = TokenWallet.insertedActivity(rows, row("a", 30))
        assertEquals(listOf("a", "b"), inserted.map { it.id })
        assertEquals(30L, inserted.first().date)
        val many = (0 until 400).map { row("r$it", it.toLong()) }
        assertEquals(300, TokenWallet.insertedActivity(many, row("new", 1_000)).size)
    }
}
