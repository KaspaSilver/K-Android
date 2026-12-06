package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** A reply's quote follows iOS `MessageReplyCodec.previewText`: no raw JSON, no share URL. */
class MessageReplyPreviewTest {

    @Test
    fun `plain text and a reply's own text are quoted as they are`() {
        assertEquals("hello", MessageReply.previewText("hello"))
        assertEquals("inner", MessageReply.previewText(MessageReply.encode("a", "kaspa:q", "x", "inner")))
        assertEquals("", MessageReply.previewText(null))
    }

    @Test
    fun `media, reactions and chess get iOS's labels`() {
        assertEquals("🎤 Audio message", MessageReply.previewText("""{"type":"file","name":"v.webm","mimeType":"audio/webm","content":"data:audio/webm;base64,AAAA"}"""))
        assertEquals("📷 Photo", MessageReply.previewText("""{"type":"file","name":"p.jpg","mimeType":"image/jpeg","content":"data:image/jpeg;base64,AAAA"}"""))
        assertEquals("🎬 Video", MessageReply.previewText("""{"type":"file","name":"v.mp4","mimeType":"video/mp4","content":"data:video/mp4;base64,AAAA"}"""))
        assertEquals("📎 File", MessageReply.previewText("""{"type":"file","name":"d.pdf","mimeType":"application/pdf","content":"data:application/pdf;base64,AAAA"}"""))
        assertEquals("📎 File", MessageReply.previewText("""{"type":"file","name":"x"}"""))
        assertEquals("Reacted 👍", MessageReply.previewText(MessageReaction.encode("tx", "👍", "add")))
        assertEquals("♟️ Chess", MessageReply.previewText("""{"type":"chess_move","gameId":"g","from":"e2","to":"e4"}"""))
        assertEquals("♟️ Chess - 3 | 2", MessageReply.previewText("""{"type":"chess_invite","gameId":"g","inviterColor":"white","tcMinutes":3,"tcIncSeconds":2}"""))
    }

    @Test
    fun `a Nextcloud share never puts its server in the quote`() {
        val url = "https://cloud.example.org/s/AbCdEfGhIjKl"
        assertEquals("📎 Shared a file", MessageReply.previewText(url))
        assertEquals("look at this", MessageReply.previewText("look at this $url"))
    }

    /** iOS 7d1617b9 `shownPreview` (audit 2026-12-04 L10): the link is what opens the gift. */
    @Test
    fun `a gift link is never quoted, whoever wrote the quote`() {
        val link = "https://share.kdigitalfreedom.app/gift/open#AbCdEfGh"
        assertEquals("🎁 Kaspa gift", MessageReply.previewText("for you $link"))
        assertEquals("🎁 Kaspa gift", MessageReply.previewText(MessageReply.encode("a", "kaspa:q", "x", link)))
        val quoted = MessageReply.parseOrNull(MessageReply.encode("a", "kaspa:q", link, "thanks"))!!
        assertEquals("🎁 Kaspa gift", quoted.shownPreview)
        assertEquals("hello", quoted.copy(replyToPreview = "hello").shownPreview)
    }

    @Test
    fun `a photo too big for one transaction inside a reply goes without its quote`() {
        fun payload(bytes: Int, forGroup: Boolean): Int {
            val base64 = "A".repeat((bytes + 2) / 3 * 4)
            val json = """{"type":"file","name":"photo.jpg","size":$bytes,"mimeType":"image/jpeg","content":"data:image/jpeg;base64,$base64"}"""
            val text = MessageReply.encode("f".repeat(64), "kaspa:" + "q".repeat(62), "x".repeat(80), json).toByteArray().size
            return if (forGroup) 391 + 2 * (text + 16) else 26 + 4 * ((text + 61 + 2) / 3)
        }
        for (forGroup in listOf(true, false)) {
            val biggest = (1_000..31_000 step 500).last { MessageReply.carriesMedia(it, forGroup) }
            assertEquals(true, payload(biggest, forGroup) <= 49_700)
            assertEquals(false, MessageReply.carriesMedia(PhotoPolicy.partBytes(forGroup), forGroup))
        }
    }
}
