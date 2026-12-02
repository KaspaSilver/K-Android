package com.kachat.app.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A contact the push treats as an ordinary chat (iOS 5d9bb760 `SharedContact.accepted`, audit 2026-12-01 M6). */
class PushAcceptedContactTest {
    private val me = "kaspa:qme"
    private val them = "kaspa:qthem"
    private val state = ChatRequestState(startedAt = 1_000L)

    private fun accepted(
        state: ChatRequestState = this.state,
        contactId: String = them,
        addedAt: Long = 2_000L,
        firstAt: Long? = null,
        anySent: Boolean = false,
    ) = ChatRequestStore.isAcceptedForPush(contactId, addedAt, me, state, firstAt, anySent)

    @Test
    fun `a contact made only by looking at someone is a stranger to the push`() {
        // a room member's User Info saved a name: no messages, nothing sent, not accepted
        assertFalse(accepted())
    }

    @Test
    fun `written to, accepted, private or older than Message Requests is an ordinary chat`() {
        assertTrue(accepted(anySent = true))
        assertTrue(accepted(state = state.copy(accepted = setOf(them))))
        assertTrue(accepted(state = state.copy(privateChats = setOf(them))))
        assertTrue(accepted(addedAt = 500L))
        assertTrue(accepted(contactId = me))
    }

    @Test
    fun `a chat with messages follows the Message Requests rule`() {
        // first message from before Message Requests: grandfathered
        assertTrue(accepted(firstAt = 500L))
        // a request already in Message Requests is not accepted
        assertFalse(accepted(firstAt = 3_000L))
    }

    @Test
    fun `a blocked address is never accepted`() {
        assertFalse(accepted(state = state.copy(blocked = setOf(them)), anySent = true))
    }

    @Test
    fun `addresses compare without case`() {
        assertTrue(accepted(contactId = "kaspa:QTHEM", state = state.copy(accepted = setOf(them))))
    }
}
