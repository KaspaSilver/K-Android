package com.kachat.app.services

import com.kachat.app.models.HiddenBroadcastSenderEntity
import com.kachat.app.repository.BroadcastRepository
import com.kachat.app.util.BroadcastPushPreview
import com.kachat.app.util.MessageReply
import com.kachat.app.util.dmNotificationText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A message's notification (iOS bbb15042, audit 2026-12-04 M13, L9, L10, L23). */
class MessageNotificationTest {

    private val me = "kaspa:me"
    private fun hidden(sender: String, room: String) = HiddenBroadcastSenderEntity(sender, me, room)

    @Test
    fun `someone hidden in a room or blocked everywhere is hidden there`() {
        val rows = listOf(hidden("kaspa:a", "kaspa"), hidden("kaspa:b", ""))
        assertTrue(BroadcastRepository.isHiddenIn("kaspa", "kaspa:a", rows))
        assertTrue(BroadcastRepository.isHiddenIn("kaspa", " KASPA:A ", rows))
        assertFalse(BroadcastRepository.isHiddenIn("other", "kaspa:a", rows))
        assertTrue(BroadcastRepository.isHiddenIn("other", "kaspa:b", rows))
        assertFalse(BroadcastRepository.isHiddenIn("kaspa", "kaspa:c", rows))
    }

    @Test
    fun `the registration lists rooms whose bell is off too`() {
        val rows = listOf(hidden("kaspa:b", ""), hidden("kaspa:a", "quiet"), hidden("kaspa:a", "kaspa"))
        assertEquals(
            mapOf("kaspa" to listOf("kaspa:a", "kaspa:b"), "quiet" to listOf("kaspa:a", "kaspa:b")),
            BroadcastRepository.hiddenSendersByRoom(listOf("kaspa"), rows),
        )
        // nobody hidden: left out
        assertEquals(emptyMap<String, List<String>>(), BroadcastRepository.hiddenSendersByRoom(listOf("kaspa"), emptyList()))
        // blocked everywhere, no bell on: a mention skips them by a room, so one is named (iOS e0b9b90f)
        assertEquals(mapOf("kaspa" to listOf("kaspa:b")), BroadcastRepository.hiddenSendersByRoom(emptyList(), listOf(hidden("kaspa:b", ""))))
    }

    @Test
    fun `a gift link never reaches a banner`() {
        val link = "https://share.kdigitalfreedom.app/gift/open#AQIDBAUGBwgJ"
        for (text in listOf(link, "for you $link", MessageReply.encode("abc", "kaspa:qq", "hi", "here: $link"))) {
            assertEquals("🎁 Sent you a Kaspa gift", dmNotificationText(text))
            assertEquals("🎁 Sent you a Kaspa gift", BroadcastPushPreview.clean(text))
        }
        assertNull(BroadcastPushPreview.giftPreview("gift/open"))
        // a gift's note to oneself, forged: never its JSON
        val note = """{"type":"kaspa_gift_link","address":"kaspa:x","amountSompi":1,"expiresAt":2,"txId":"ab"}"""
        assertEquals("New message", dmNotificationText(note))
    }

    @Test
    fun `a payment request link is named in every form`() {
        for (start in listOf("kachat://pay/", "https://share.kdigitalfreedom.app/pay/", "https://kachat.app/pay/")) {
            assertEquals("Requested for payment", dmNotificationText("${start}kaspa:qq?amount=1"))
        }
    }

    @Test
    fun `a deleted account's share targets are found by their ids`() {
        val ids = listOf("kaspa:a|kaspa:x", "kaspa:b|kaspa:x", "KASPA:A|kaspa:y", "something")
        assertEquals(listOf("kaspa:a|kaspa:x", "KASPA:A|kaspa:y"), ShareShortcutsManager.idsOfAccount(ids, "kaspa:a"))
        // one from before ids named their account
        val old = "kaspa:qqtk9u6alm8vz7tp5a425x9cacad7nezhpwmvz890yndpt9f07e0udw59l300"
        assertEquals(listOf(old), ShareShortcutsManager.idsOfAccount(listOf(old), "kaspa:a"))
    }

    @Test
    fun `a picture fills its circle, centred`() {
        val side = SenderPictures.SIDE
        val (scale, left, top) = SenderPictures.fill(side * 2, side, side)
        assertEquals(1f, scale, 0.001f)
        assertEquals(-side / 2f, left, 0.001f)
        assertEquals(0f, top, 0.001f)
        val (grown, l, t) = SenderPictures.fill(side / 2, side / 2, side)
        assertEquals(2f, grown, 0.001f)
        assertEquals(0f, l, 0.001f)
        assertEquals(0f, t, 0.001f)
    }
}
