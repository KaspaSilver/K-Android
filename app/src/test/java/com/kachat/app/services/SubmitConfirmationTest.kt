package com.kachat.app.services

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A submit the network accepted is never reported as failed (iOS ad29da9, audit IOS-014). */
class SubmitConfirmationTest {

    private val txId = "ab".repeat(32)

    @Test
    fun `a successful submit naming the local id returns it without any lookup`() = runBlocking {
        var lookups = 0
        // the node's hex case doesn't matter; the local id is what comes back
        val id = SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> lookups++; true }) { txId.uppercase() }
        assertEquals(txId, id)
        assertEquals(0, lookups)
    }

    @Test
    fun `with no local id the node's answer is passed on unchecked`() = runBlocking {
        val id = SubmitConfirmation.submitOrConfirmKnown("", isKnown = { _, _ -> true }) { "node-id" }
        assertEquals("node-id", id)
    }

    // Audit 2026-12-05 M1: a node's success naming another id (or none) is not a sent transaction.

    @Test
    fun `answeredIdMatches compares ids ignoring hex case and never matches an empty id`() {
        assertTrue(SubmitConfirmation.answeredIdMatches(txId, txId))
        assertTrue(SubmitConfirmation.answeredIdMatches(txId, txId.uppercase()))
        assertTrue(SubmitConfirmation.answeredIdMatches(txId.uppercase(), txId))
        assertFalse(SubmitConfirmation.answeredIdMatches(txId, "cd".repeat(32)))
        assertFalse(SubmitConfirmation.answeredIdMatches(txId, ""))
        assertFalse(SubmitConfirmation.answeredIdMatches(txId, null))
        assertFalse(SubmitConfirmation.answeredIdMatches("", ""))
        assertFalse(SubmitConfirmation.answeredIdMatches("", txId))
    }

    @Test
    fun `a success naming another id that the network has returns the local id`() = runBlocking {
        var recovered: Exception? = null
        var asked: Boolean? = null
        val id = SubmitConfirmation.submitOrConfirmKnown(
            txId,
            isKnown = { candidate, afterRejection -> asked = afterRejection; candidate == txId },
            onRecovered = { recovered = it },
        ) { "cd".repeat(32) }
        assertEquals(txId, id)
        assertTrue(recovered is SubmitAnswerMismatchException)
        assertEquals(false, asked)
    }

    @Test
    fun `an empty id from a node that the network never confirms is an unknown outcome`() = runBlocking {
        var lookups = 0
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> lookups++; false }, checkDelayMs = 0) { "" }
            fail("expected an unknown outcome")
        } catch (e: SendOutcomeUnknownException) {
            assertEquals(txId, e.txId)
            assertTrue(e.cause is SubmitAnswerMismatchException)
        }
        assertEquals(1 + SubmitConfirmation.UNKNOWN_OUTCOME_CHECKS, lookups)
    }

    /** Audit 2026-12-07 L18: an id only a builder vouched for is not one K computed. */
    @Test
    fun `a builder's unchecked id gives way to the node's answer, never to none`() = runBlocking {
        var lookups = 0
        val other = "cd".repeat(32)
        val id = SubmitConfirmation.submitOrConfirmKnown(
            txId, isKnown = { _, _ -> lookups++; false }, acceptOtherAnsweredId = true,
        ) { other }
        assertEquals(other, id)
        assertEquals(0, lookups)
        // the same id: the local one, as ever
        assertEquals(txId, SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> false }, acceptOtherAnsweredId = true) { txId.uppercase() })
        // no id at all is still a lost answer
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> false }, checkDelayMs = 0, acceptOtherAnsweredId = true) { "" }
            fail("expected an unknown outcome")
        } catch (e: SendOutcomeUnknownException) {
            assertTrue(e.cause is SubmitAnswerMismatchException)
        }
    }

    @Test
    fun `a wrong-id answer is a lost answer`() {
        assertTrue(SubmitConfirmation.isLostAnswer(SubmitAnswerMismatchException(txId, "")))
        assertFalse(SubmitConfirmation.rejectionMayMeanAlreadyKnown(SubmitAnswerMismatchException(txId, "cd".repeat(32)).message))
        assertFalse(SubmitConfirmation.isOrphanRejection(SubmitAnswerMismatchException(txId, "")))
    }

    @Test
    fun `a node answering with the wrong id is excluded like a rejecting one`() {
        val answers = SubmitAnswers(expectedTxId = txId)
        assertFalse(answers.sawMisanswer)
        answers.noteMisanswer("a:16110")
        assertTrue(answers.sawMisanswer)
        assertEquals(setOf("a:16110"), answers.answeredKeys)
        assertEquals(1, answers.holdersNeeded)
    }

    @Test
    fun `an already-in-mempool rejection of a transaction the network has is a sent transaction`() = runBlocking {
        var recovered: Exception? = null
        val id = SubmitConfirmation.submitOrConfirmKnown(
            txId,
            isKnown = { candidate, _ -> candidate == txId },
            onRecovered = { recovered = it },
        ) { throw IllegalStateException("transaction $txId is already in the mempool") }
        assertEquals(txId, id)
        assertTrue(recovered is IllegalStateException)
    }

    @Test
    fun `a timeout followed by a successful re-check is a sent transaction`() = runBlocking {
        val id = SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> true }) {
            withTimeout(1) { kotlinx.coroutines.delay(1_000); "never" }
        }
        assertEquals(txId, id)
    }

    @Test
    fun `a rejection of a transaction the network does not have is still a failure`() = runBlocking {
        val error = IllegalStateException("fee too low")
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> false }) { throw error }
            fail("expected the submit's own error")
        } catch (e: IllegalStateException) {
            assertSame(error, e)
        }
    }

    @Test
    fun `without a local id there is no lookup and the error stands`() = runBlocking {
        var lookups = 0
        try {
            SubmitConfirmation.submitOrConfirmKnown("", isKnown = { _, _ -> lookups++; true }) { throw IllegalStateException("x") }
            fail("expected the error")
        } catch (e: IllegalStateException) {
            assertEquals(0, lookups)
        }
    }

    @Test
    fun `a cancelled send stays cancelled`() = runBlocking {
        var lookups = 0
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> lookups++; true }) { throw CancellationException("gone") }
            fail("expected cancellation")
        } catch (e: CancellationException) {
            assertEquals(0, lookups)
        }
    }

    @Test
    fun `the lookup asks the mempool then the REST API, twice`() = runBlocking {
        val asked = mutableListOf<String>()
        val known = SubmitConfirmation.isKnown(
            txId,
            inMempool = { asked += "mempool"; false },
            acceptedViaRest = { asked += "rest"; false },
            delayMs = 0,
        )
        assertFalse(known)
        assertEquals(listOf("mempool", "rest", "mempool", "rest"), asked)
    }

    @Test
    fun `a transaction that shows up on the second look is known`() = runBlocking {
        var looks = 0
        val known = SubmitConfirmation.isKnown(
            txId,
            inMempool = { looks++; looks > 1 },
            acceptedViaRest = { false },
            delayMs = 0,
        )
        assertTrue(known)
    }

    @Test
    fun `accepted via REST alone is known`() = runBlocking {
        assertTrue(SubmitConfirmation.isKnown(txId, inMempool = { false }, acceptedViaRest = { true }, delayMs = 0))
    }

    @Test
    fun `a lost answer the network never confirms is an unknown outcome, not a failure`() = runBlocking {
        val lost = java.io.IOException("stream closed")
        var lookups = 0
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> lookups++; false }, checkDelayMs = 0) { throw lost }
            fail("expected an unknown outcome")
        } catch (e: SendOutcomeUnknownException) {
            assertEquals(txId, e.txId)
            assertSame(lost, e.cause)
        }
        assertEquals(1 + SubmitConfirmation.UNKNOWN_OUTCOME_CHECKS, lookups)
    }

    @Test
    fun `a lost answer the network confirms on a later check is a sent transaction`() = runBlocking {
        var lookups = 0
        val id = SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> ++lookups == 3 }, checkDelayMs = 0) {
            throw java.io.IOException("stream closed")
        }
        assertEquals(txId, id)
    }

    @Test
    fun `a connection that never opened sent nothing, so it is a plain failure`() = runBlocking {
        val refused = java.net.ConnectException("refused")
        var lookups = 0
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> lookups++; false }, checkDelayMs = 0) { throw refused }
            fail("expected the submit's own error")
        } catch (e: java.net.ConnectException) {
            assertSame(refused, e)
        }
        assertEquals(1, lookups)
    }

    @Test
    fun `an offline gRPC submit whose host can't be resolved is a plain failure, not Not confirmed`() = runBlocking {
        val offline = io.grpc.Status.UNAVAILABLE.withCause(java.net.UnknownHostException("n.kaspa.example")).asRuntimeException()
        var lookups = 0
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> lookups++; false }, checkDelayMs = 0) { throw offline }
            fail("expected the submit's own error")
        } catch (e: io.grpc.StatusRuntimeException) {
            assertSame(offline, e)
        }
        assertEquals(1, lookups)
    }

    @Test
    fun `a gRPC status caused by a connection that never opened is not a lost answer`() {
        assertFalse(SubmitConfirmation.isLostAnswer(io.grpc.Status.UNAVAILABLE.withCause(java.net.ConnectException("refused")).asException()))
        assertFalse(SubmitConfirmation.isLostAnswer(io.grpc.Status.UNAVAILABLE.withCause(java.net.NoRouteToHostException()).asRuntimeException()))
        // deeper on the cause chain too
        val wrapped = java.io.IOException("stream failed", java.net.UnknownHostException("n.kaspa.example"))
        assertFalse(SubmitConfirmation.isLostAnswer(io.grpc.Status.UNAVAILABLE.withCause(wrapped).asRuntimeException()))
        assertFalse(SubmitConfirmation.isLostAnswer(wrapped))
    }

    @Test
    fun `a gRPC stream that died or timed out mid-request is still a lost answer`() {
        assertTrue(SubmitConfirmation.isLostAnswer(io.grpc.Status.UNAVAILABLE.withDescription("connection reset").asRuntimeException()))
        assertTrue(SubmitConfirmation.isLostAnswer(io.grpc.Status.UNAVAILABLE.withCause(java.io.IOException("reset")).asRuntimeException()))
        assertTrue(SubmitConfirmation.isLostAnswer(io.grpc.Status.DEADLINE_EXCEEDED.asException()))
        assertFalse(SubmitConfirmation.isLostAnswer(IllegalStateException("fee too low")))
    }

    @Test
    fun `a retry that can't connect keeps the first attempt's lost answer`() {
        val lost = java.io.IOException("stream closed")
        val refused = io.grpc.Status.UNAVAILABLE.withCause(java.net.ConnectException("refused")).asRuntimeException()
        val passOn = SubmitConfirmation.keepLostAnswer(lost, refused)
        assertSame(lost, passOn)
        assertTrue(passOn.suppressed.contains(refused))
    }

    @Test
    fun `a retry passes its own error on when the first attempt wasn't a lost answer, or it is one too`() {
        val refused = java.net.ConnectException("refused")
        val rejected = IllegalStateException("fee too low")
        assertSame(rejected, SubmitConfirmation.keepLostAnswer(refused, rejected))
        val secondLost = java.io.IOException("again")
        assertSame(secondLost, SubmitConfirmation.keepLostAnswer(java.io.IOException("first"), secondLost))
    }

    @Test
    fun `a lost first attempt then a failed retry ends as an unknown outcome`() = runBlocking {
        val lost = java.io.IOException("stream closed")
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, _ -> false }, checkDelayMs = 0) {
                throw SubmitConfirmation.keepLostAnswer(lost, java.net.ConnectException("refused"))
            }
            fail("expected an unknown outcome")
        } catch (e: SendOutcomeUnknownException) {
            assertSame(lost, e.cause)
        }
    }

    @Test
    fun `after a node's refusal only the built-in REST server may confirm it`() = runBlocking {
        val asked = mutableListOf<Boolean>()
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, afterRejection -> asked += afterRejection; false }, checkDelayMs = 0) {
                throw IllegalStateException("fee too low")
            }
            fail("expected the submit's own error")
        } catch (e: IllegalStateException) {
            assertEquals("fee too low", e.message)
        }
        assertEquals(listOf(true), asked)
    }

    @Test
    fun `after a lost answer every check may ask the REST server in Settings`() = runBlocking {
        val asked = mutableListOf<Boolean>()
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, afterRejection -> asked += afterRejection; false }, checkDelayMs = 0) {
                throw java.io.IOException("stream closed")
            }
            fail("expected an unknown outcome")
        } catch (e: SendOutcomeUnknownException) {
            assertEquals(txId, e.txId)
        }
        assertEquals(List(1 + SubmitConfirmation.UNKNOWN_OUTCOME_CHECKS) { false }, asked)
    }

    @Test
    fun `a changed fee carries the new fee and reads as no rejection the send retries`() {
        val changed = SendFeeChangedException(12_345L)
        assertEquals(12_345L, changed.feeSompi)
        val message = changed.message!!.lowercase()
        assertTrue(!message.contains("orphan") && !message.contains("already spent") && !message.contains("signature script"))
    }

    @Test
    fun `the unknown outcome's message can't read as a rejection the send retries`() {
        val message = SendOutcomeUnknownException(txId, java.io.IOException()).message!!.lowercase()
        assertTrue(!message.contains("orphan") && !message.contains("already spent") && !message.contains("signature script"))
    }

    @Test
    fun `a refusal that may mean already known lets any REST server answer`() = runBlocking {
        var asked: Boolean? = null
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, afterRejection -> asked = afterRejection; false }, checkDelayMs = 0) {
                throw IllegalStateException("transaction is already in the mempool")
            }
            fail("expected the refusal")
        } catch (e: IllegalStateException) {
            assertEquals(false, asked)
        }
    }

    @Test
    fun `a verdict on the transaction itself asks only the built-in REST server`() = runBlocking {
        var asked: Boolean? = null
        try {
            SubmitConfirmation.submitOrConfirmKnown(txId, isKnown = { _, afterRejection -> asked = afterRejection; false }, checkDelayMs = 0) {
                throw IllegalStateException("fee too low")
            }
            fail("expected the refusal")
        } catch (e: IllegalStateException) {
            assertEquals(true, asked)
        }
    }

    @Test
    fun `a node's verdict against a send asks two other nodes, any other answer one (iOS 83806b3d)`() {
        val answers = SubmitAnswers()
        assertEquals(1, answers.holdersNeeded)
        answers.note("a:16110", verdict = false)
        assertEquals(1, answers.holdersNeeded)
        answers.note("b:16110", verdict = true)
        assertEquals(2, answers.holdersNeeded)
        assertEquals(setOf("a:16110", "b:16110"), answers.answeredKeys)
    }

    @Test
    fun `after a lost answer the later checks use their own look-up`() = runBlocking {
        val lost = java.io.IOException("stream reset")
        var laterChecks = 0
        val id = SubmitConfirmation.submitOrConfirmKnown(
            txId,
            isKnown = { _, _ -> false },
            checkDelayMs = 0,
            isKnownAfterLostAnswer = { ++laterChecks == 2 },
        ) { throw lost }
        assertEquals(txId, id)
        assertEquals(2, laterChecks)
    }
}
