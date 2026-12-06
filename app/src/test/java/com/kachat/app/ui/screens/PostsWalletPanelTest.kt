package com.kachat.app.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Posts and Wallet in the app's panel (iOS 4b37172c): what the panels say over their choices. */
class PostsWalletPanelTest {

    // MARK: - a transaction's actions (`TransactionActionsPanel.note`)

    @Test
    fun `a transaction with something to record says what, then its id`() {
        assertEquals(
            "Received 5 KAS on Dec 5, 2026, 10:27 AM\nabc123",
            transactionActionsNote("Received 5 KAS on Dec 5, 2026, 10:27 AM", "abc123"),
        )
    }

    @Test
    fun `a transaction with nothing to record shows its id alone`() {
        assertEquals("abc123", transactionActionsNote(null, "abc123"))
    }

    // MARK: - a link tapped in a post (`KaPostPanel.shownLink`)

    @Test
    fun `a link up to 240 characters is shown whole`() {
        val url = "https://example.com/" + "a".repeat(220)
        assertEquals(240, url.length)
        assertEquals(url, kaPostShownLink(url))
    }

    @Test
    fun `a longer link keeps its first 150 and last 80 around an ellipsis`() {
        val url = "https://example.com/" + "b".repeat(200) + "/" + "c".repeat(100)
        val shown = kaPostShownLink(url)
        assertEquals(150 + 1 + 80, shown.length)
        assertTrue(shown.startsWith(url.take(150)))
        assertTrue(shown.endsWith(url.takeLast(80)))
        assertEquals('…', shown[150])
    }
}
