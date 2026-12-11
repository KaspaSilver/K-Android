package com.kachat.app.repository

import com.kachat.app.models.GroupMember
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68 group rules: the live pass's held cursor, owed keys' stop rule, parked edits, unchanged roots. */
class GroupLivePass1c54Test {

    @Test
    fun `a pass with nothing rejected moves to where it read`() {
        assertEquals(5_000L, liveCursorHeldForRejections(5_000L, null, nowMs = 1_000_000L))
    }

    @Test
    fun `a rejected row holds the cursor just below it`() {
        val now = 10_000_000L
        assertEquals(now - 60_000L - 1, liveCursorHeldForRejections(now, now - 60_000L, now))
    }

    @Test
    fun `the cursor is never held more than ten minutes back`() {
        val now = 10_000_000L
        assertEquals(now - LIVE_REJECTION_HOLD_MS, liveCursorHeldForRejections(now, now - 3_600_000L, now))
    }

    @Test
    fun `a hold never moves the cursor forward`() {
        val now = 10_000_000L
        val next = now - 20 * 60_000L
        assertEquals(next, liveCursorHeldForRejections(next, now - 60_000L, now))
    }

    @Test
    fun `a rejected row holds only for its first two minutes`() {
        val rejections = GroupLiveRejections()
        assertTrue(rejections.holds("tx", nowMs = 0L))
        assertTrue(rejections.holds("tx", nowMs = 119_000L))
        assertFalse(rejections.holds("tx", nowMs = 120_000L))
        // another row has its own grace
        assertTrue(rejections.holds("other", nowMs = 120_000L))
    }

    @Test
    fun `a rejection is logged once`() {
        val rejections = GroupLiveRejections()
        assertTrue(rejections.firstLog("tx"))
        assertFalse(rejections.firstLog("tx"))
    }

    @Test
    fun `an error every member would hit stops the deliveries`() {
        assertTrue(groupSendHitsEveryMember(GroupSendAccountChangedException("switched")))
        assertTrue(groupSendHitsEveryMember(IllegalStateException("Insufficient funds: Needed 5, have 1")))
        assertTrue(groupSendHitsEveryMember(java.io.IOException(com.kachat.app.services.NO_NODE_ANSWERED)))
        assertFalse(groupSendHitsEveryMember(IllegalStateException("UTXO already spent")))
    }

    @Test
    fun `parked edits come back for their message, oldest first, once`() {
        val parked = GroupParkedEdits()
        fun edit(id: String, target: String, at: Long) = ParkedGroupEdit(target, "t$id", id, at, "kaspa:a", "s", 0, "m$id")
        parked.park("w|g", edit("e2", "m1", 20))
        parked.park("w|g", edit("e1", "m1", 10))
        parked.park("w|g", edit("e1", "m1", 10))
        parked.park("w|g", edit("e3", "m2", 30))
        assertEquals(listOf("e1", "e2"), parked.take("w|g", "m1").map { it.editTxId })
        assertTrue(parked.take("w|g", "m1").isEmpty())
        parked.forgetWallet("w")
        assertTrue(parked.take("w|g", "m2").isEmpty())
    }

    @Test
    fun `a root that changes nothing reads as the same group`() {
        val members = listOf(GroupMember("kaspa:a", "aa", true), GroupMember("kaspa:b", "bb", false, displayName = "Bob"))
        val sameAddresses = listOf(GroupMember("kaspa:a", "aa", true), GroupMember("kaspa:b", "bb", false))
        assertTrue(sameGroupAsRoot("G", "kaspa:a", "aa", 3, false, members, "G", "kaspa:a", "aa", 3, false, sameAddresses))
        assertFalse(sameGroupAsRoot("G", "kaspa:a", "aa", 3, false, members, "New name", "kaspa:a", "aa", 3, false, sameAddresses))
        assertFalse(sameGroupAsRoot("G", "kaspa:a", "aa", 3, false, members, "G", "kaspa:a", "aa", 4, false, sameAddresses))
        assertFalse(sameGroupAsRoot("G", "kaspa:a", "aa", 3, false, members, "G", "kaspa:a", "aa", 3, false, sameAddresses.take(1)))
    }

    @Test
    fun `a photo that missed members says so in its own words`() {
        val e = GroupPhotoNotDeliveredException(2, "2 member(s) didn't get the new photo.")
        assertEquals(2, e.count)
        assertNull(e.cause)
    }
}
