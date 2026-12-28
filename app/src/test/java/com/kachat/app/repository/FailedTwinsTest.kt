package com.kachat.app.repository

import com.kachat.app.models.MessageEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** A Failed message whose copy went out is only a duplicate (iOS f4e704f4 `withoutFailedTwins`). */
class FailedTwinsTest {
    private val t = 1_700_000_000_000L
    private val hour = FailedTwins.WINDOW_MS

    private fun row(
        id: String, at: Long, status: String, body: String = "hello", type: String = "comm",
        direction: String = "sent", contact: String = "kaspa:friend",
    ) = MessageEntity(
        id = id, contactId = contact, walletAddress = "kaspa:me", type = type, direction = direction,
        plaintextBody = body, encryptedPayload = "", amountSompi = null, blockTimestamp = at, deliveryStatus = status,
    )

    private fun settled(failed: MessageEntity, sent: MessageEntity, triedAt: Map<String, Long> = emptyMap()) =
        FailedTwins.settled(listOf(failed), listOf(sent), triedAt).isNotEmpty()

    @Test
    fun `the same text sent from its time to an hour later settles it`() {
        val failed = row("pending_1", t, "failed")
        assertEquals(true, settled(failed, row("tx", t, "sent")))
        assertEquals(true, settled(failed, row("tx", t + hour, "sent")))
        assertEquals(false, settled(failed, row("tx", t + hour + 1, "sent")))
        assertEquals("one sent before it is another message", false, settled(failed, row("tx", t - 1, "sent")))
    }

    @Test
    fun `the hour counts from its last try`() {
        val failed = row("pending_1", t, "failed")
        val late = row("tx", t + 3 * hour, "sent")
        assertEquals(false, settled(failed, late))
        assertEquals(true, settled(failed, late, mapOf("pending_1" to t + 2 * hour + 1)))
    }

    @Test
    fun `never a payment, whatever its amount`() {
        assertEquals(false, settled(row("pending_1", t, "failed", type = "pay"), row("tx", t, "sent", type = "pay")))
        assertEquals(false, settled(row("pending_1", t, "failed", type = "pay"), row("tx", t, "sent")))
        assertEquals(false, settled(row("pending_1", t, "failed"), row("tx", t, "sent", type = "pay")))
    }

    @Test
    fun `only the same words, to the same person, delivered`() {
        val failed = row("pending_1", t, "failed")
        assertEquals(false, settled(failed, row("tx", t, "sent", body = "hello ")))
        assertEquals(false, settled(failed, row("tx", t, "sent", contact = "kaspa:other")))
        assertEquals(false, settled(failed, row("tx", t, "sent", direction = "received")))
        assertEquals(false, settled(failed, row("tx", t, "warning")))
        assertEquals(false, settled(failed, row("pending_2", t, "sent")))
    }

    @Test
    fun `one still going out, or stored under its transaction, stays`() {
        val sent = row("tx", t, "sent")
        assertEquals(false, settled(row("pending_1", t, "pending"), sent))
        assertEquals(false, settled(row("tx2", t, "failed"), sent))
    }
}
