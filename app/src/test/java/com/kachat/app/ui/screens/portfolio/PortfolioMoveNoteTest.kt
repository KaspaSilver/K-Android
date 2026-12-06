package com.kachat.app.ui.screens.portfolio

import org.junit.Assert.assertEquals
import org.junit.Test

/** Move to Portfolio's note names the transaction that's moving (iOS b4ca4a7b, audit 2026-12-05-2 L17). */
class PortfolioMoveNoteTest {
    @Test
    fun namesTheTransaction() {
        assertEquals(
            "Buy · 12.5 KAS · Sep 3, 2026 at 2:02 PM",
            portfolioMoveNote("Buy", "12.5", "Sep 3, 2026 at 2:02 PM", needAnother = null, symbol = "KAS"),
        )
    }

    @Test
    fun withNowhereToMoveItSaysSoUnderIt() {
        assertEquals(
            "Sell · •••••• KAS · Sep 3, 2026 at 2:02 PM\n\nCreate another portfolio first.",
            portfolioMoveNote("Sell", MASKED_AMOUNT, "Sep 3, 2026 at 2:02 PM", needAnother = "Create another portfolio first.", symbol = "KAS"),
        )
    }
}
