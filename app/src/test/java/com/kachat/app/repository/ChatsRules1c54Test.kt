package com.kachat.app.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatsRules1c54Test {
    @Test
    fun `a handled side transaction is skipped for fifteen minutes, per account`() {
        var clock = 0L
        val handled = HandledSideTxIds { clock }
        handled.note("kaspa:me", "TX1")
        assertTrue(handled.contains("kaspa:me", "tx1"))
        assertFalse(handled.contains("kaspa:other", "tx1"))
        clock = HandledSideTxIds.TTL_MS + 1
        assertFalse(handled.contains("kaspa:me", "tx1"))
    }

    @Test
    fun `handled side transactions keep the newest five thousand`() {
        val handled = HandledSideTxIds { 0L }
        for (i in 0..HandledSideTxIds.CAP) handled.note("kaspa:me", "t$i")
        assertFalse(handled.contains("kaspa:me", "t0"))
        assertTrue(handled.contains("kaspa:me", "t${HandledSideTxIds.CAP}"))
        handled.clear()
        assertFalse(handled.contains("kaspa:me", "t${HandledSideTxIds.CAP}"))
    }

    @Test
    fun `another device's copy takes a pending row only within ten minutes`() {
        val sent = 1_000_000_000L
        assertTrue(PendingTakeover.isNear(sent, sent + PendingTakeover.WINDOW_MS))
        assertFalse(PendingTakeover.isNear(sent, sent + PendingTakeover.WINDOW_MS + 1))
        assertTrue(PendingTakeover.isNear(sent, 0L, nowMs = sent + 1_000))
        assertFalse(PendingTakeover.isNear(0L, sent))
    }
}
