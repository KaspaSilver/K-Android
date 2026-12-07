package com.kachat.app.ui.screens

import com.kachat.app.services.invites.InviteManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS cbf88b2d: Invite's read ahead, and the create-room explainer's @kaspasilver. */
class ProfileReferralRoomsCbf8Test {
    @Test
    fun `the Invite button reads ahead at most every two minutes`() {
        val at = 1_000_000L
        assertTrue(InviteManager.isStale(null, at))
        assertFalse(InviteManager.isStale(at, at))
        assertFalse(InviteManager.isStale(at, at + 119_999L))
        assertTrue(InviteManager.isStale(at, at + 120_000L))
        // a clock set back reads as fresh, as iOS's `timeIntervalSince < 120`
        assertFalse(InviteManager.isStale(at, at - 5_000L))
    }

    @Test
    fun `the name is picked out of the sentence`() {
        val sentence = "Want a new room in the default list everyone can join? Ask @kaspasilver."
        val range = PublicRoomDefaultList.nameRange(sentence)!!
        assertEquals("@kaspasilver", sentence.substring(range.first, range.last + 1))
        // a translation that put the name first, and one that lost it
        assertEquals(0..11, PublicRoomDefaultList.nameRange("@kaspasilver adlı kişiye sor."))
        assertNull(PublicRoomDefaultList.nameRange("Ask him."))
    }

    @Test
    fun `the default list's contact is a written Chatting Address`() {
        assertTrue(PublicRoomDefaultList.CONTACT.startsWith("kaspa:q"))
        assertEquals(PublicRoomDefaultList.CONTACT.lowercase(), PublicRoomDefaultList.CONTACT)
    }
}
