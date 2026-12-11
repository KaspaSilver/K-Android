package com.kachat.app.ui

import com.kachat.app.services.LinkPreviewService
import com.kachat.app.services.KaPostsSeenIds
import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.ui.screens.WebPageDialogLog
import com.kachat.app.util.KaPostMentionSources
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68: kasshi.io links open in K, K's own links stay in K, unsafe schemes refused, page dialogs capped. */
class KasshiLinks1c54Test {
    @After
    fun tearDown() {
        KasshiRoute.clearForSignOut()
        KaPostMentionSources.clearRecent()
    }

    @Test
    fun `kasshi links and their subdomains become https pages, lookalikes and odd ports never`() {
        assertEquals("https://kasshi.io/watch/abc?t=1#x", KasshiRoute.pageUrl("https://kasshi.io/watch/abc?t=1#x"))
        assertEquals("https://kasshi.io/v/1", KasshiRoute.pageUrl("http://KASSHI.io/v/1"))
        assertEquals("https://www.kasshi.io", KasshiRoute.pageUrl("https://www.kasshi.io"))
        assertEquals("https://music.kasshi.io/a", KasshiRoute.pageUrl("https://music.kasshi.io:443/a"))
        assertNull(KasshiRoute.pageUrl("https://kasshi.io.evil.com/x"))
        assertNull(KasshiRoute.pageUrl("https://evilkasshi.io/x"))
        assertNull(KasshiRoute.pageUrl("https://user:pw@kasshi.io/x"))
        assertNull(KasshiRoute.pageUrl("https://kasshi.io:8443/x"))
        assertNull(KasshiRoute.pageUrl("http://kasshi.io:443/x"))
        assertNull(KasshiRoute.pageUrl("kachat://hub/kasshi"))
        assertNull(KasshiRoute.pageUrl("javascript:alert(1)"))
    }

    @Test
    fun `a staged page is taken once, and goes stale after 30 seconds`() {
        assertTrue(KasshiRoute.open("https://kasshi.io/a", now = 1_000L))
        assertEquals("https://kasshi.io/a", KasshiRoute.take(now = 2_000L))
        assertNull(KasshiRoute.take(now = 2_000L))
        assertTrue(KasshiRoute.open("https://kasshi.io/b", now = 1_000L))
        assertNull(KasshiRoute.take(now = 31_000L))
        assertFalse(KasshiRoute.open("https://example.com"))
        KasshiRoute.startOn("https://kasshi.io/c", now = 0L)
        assertEquals("https://kasshi.io/c", KasshiRoute.takeStart(now = 10L))
        assertNull(KasshiRoute.takeStart(now = 10L))
    }

    @Test
    fun `a link loads in place on the site Kasshi opened on, sign-in first only on kasshi dot io itself`() {
        assertTrue(KasshiRoute.sameSite("https://kasshi.io", "https://music.kasshi.io/x"))
        assertTrue(KasshiRoute.sameSite("https://www.kasshi.io", "https://kasshi.io/x"))
        assertFalse(KasshiRoute.sameSite("https://music.kasshi.io", "https://kasshi.io/x"))
        assertTrue(KasshiRoute.signsInFirst("https://kasshi.io/watch"))
        assertTrue(KasshiRoute.signsInFirst("https://www.kasshi.io/"))
        assertFalse(KasshiRoute.signsInFirst("https://music.kasshi.io/"))
    }

    @Test
    fun `sign-out forgets where the X goes back to`() {
        KasshiRoute.returnTab = AppTab.CHATS
        KasshiRoute.returnSection = AppTab.GAMES
        KasshiRoute.open("https://kasshi.io/a")
        KasshiRoute.clearForSignOut()
        assertNull(KasshiRoute.returnTab)
        assertNull(KasshiRoute.returnSection)
        assertNull(KasshiRoute.take())
    }

    @Test
    fun `only the web and email leave K, own schemes stay, the share link is refused`() {
        assertTrue(KaChatLinkRules.isSafeExternalLink("https://example.com/a"))
        assertTrue(KaChatLinkRules.isSafeExternalLink("mailto:a@b.c"))
        assertFalse(KaChatLinkRules.isSafeExternalLink("https://share.kdigitalfreedom.app:x@evil.com/"))
        assertFalse(KaChatLinkRules.isSafeExternalLink("tel:123"))
        assertFalse(KaChatLinkRules.isSafeExternalLink("intent://x#Intent;end"))
        assertFalse(KaChatLinkRules.isSafeExternalLink("shortcuts://run"))
        assertFalse(KaChatLinkRules.isSafeExternalLink("javascript:alert(1)"))
        assertFalse(KaChatLinkRules.isSafeExternalLink("kachat://profile/x"))
        assertTrue(KaChatLinkRules.isOwnLink("kaposts://compose?text=hi"))
        assertTrue(KaChatLinkRules.isOwnLink("KACHATARCADE://challenge"))
        assertFalse(KaChatLinkRules.isOwnLink("kachat://share?x=1"))
        assertTrue(KaChatLinkRules.isShareLink("kachat://SHARE"))
        assertFalse(KaChatLinkRules.isShareLink("kachat://profile/share"))
    }

    @Test
    fun `K links are looked for only in texts up to 32 KB that aren't a payload`() {
        assertTrue(KaChatLink.mayScan("see kachat://profile/x"))
        assertFalse(KaChatLink.mayScan("  {\"type\":\"photo\",\"t\":\"kachat://profile/x\"}"))
        assertTrue(KaChatLink.mayScan("a".repeat(KaChatLink.MAX_LINK_TEXT_BYTES)))
        assertFalse(KaChatLink.mayScan("a".repeat(KaChatLink.MAX_LINK_TEXT_BYTES + 1)))
        // 12,000 three-byte characters: 36,000 bytes
        assertFalse(KaChatLink.mayScan("€".repeat(12_000)))
        // a 25,000-byte post keeps its card
        assertTrue(KaChatLink.mayScan("€".repeat(8_000) + " kachat://profile/x"))
    }

    @Test
    fun `a page's dialogs - its own host only, three in ten seconds, a minute's quiet lifts the block`() {
        val log = WebPageDialogLog()
        val page = "https://kasshi.io/watch"
        assertNull(log.mayShow("https://ads.example.com/frame", page, 0))
        assertEquals("kasshi.io", log.mayShow("https://kasshi.io/watch", page, 0))
        assertEquals("kasshi.io", log.mayShow("https://kasshi.io/watch#a", page, 1_000))
        assertEquals("kasshi.io", log.mayShow("https://kasshi.io/other", page, 2_000))
        assertNull(log.mayShow(page, page, 3_000))
        // asked again while blocked: the minute starts over
        assertNull(log.mayShow(page, page, 50_000))
        assertNull(log.mayShow(page, page, 100_000))
        assertEquals("kasshi.io", log.mayShow(page, page, 170_000))
        // another site starts clean
        val other = WebPageDialogLog()
        repeat(3) { other.mayShow(page, page, it.toLong()) }
        assertEquals("example.com", other.mayShow("https://example.com/", "https://example.com/", 10))
    }

    @Test
    fun `a preview that failed offline or on a server error is tried again, a gone page isn't`() {
        assertTrue(LinkPreviewService.isTransientFailure(java.net.SocketTimeoutException(), null))
        assertTrue(LinkPreviewService.isTransientFailure(java.net.UnknownHostException("offline"), null))
        assertTrue(LinkPreviewService.isTransientFailure(null, 503))
        assertTrue(LinkPreviewService.isTransientFailure(null, 429))
        assertTrue(LinkPreviewService.isTransientFailure(null, 408))
        assertFalse(LinkPreviewService.isTransientFailure(null, 404))
        assertFalse(LinkPreviewService.isTransientFailure(null, 403))
        assertFalse(LinkPreviewService.isTransientFailure(IllegalStateException(), null))
    }

    @Test
    fun `the at offers only this account's recent posters`() {
        KaPostMentionSources.notePoster("kaspa:alice", owner = "kaspa:me1")
        assertEquals(listOf("kaspa:alice"), KaPostMentionSources.recentPosters(owner = "kaspa:me1"))
        assertEquals(emptyList<String>(), KaPostMentionSources.recentPosters(owner = "kaspa:me2"))
        KaPostMentionSources.notePoster("kaspa:bob", owner = "kaspa:me2")
        assertEquals(listOf("kaspa:bob"), KaPostMentionSources.recentPosters(owner = "kaspa:me2"))
    }

    @Test
    fun `a notification listed late under the cursor counts once, within the banner window`() {
        val seen = setOf("a", "b")
        // newer than the cursor: counted unless already read
        assertTrue(KaPostsSeenIds.isUnseen(10_000, isNewer = true, id = "c", seenIds = seen, lateFloorMs = 0))
        assertFalse(KaPostsSeenIds.isUnseen(10_000, isNewer = true, id = "a", seenIds = seen, lateFloorMs = 0))
        // under the cursor: only an unread id inside the window, and only with a trusted list
        assertTrue(KaPostsSeenIds.isUnseen(5_000, isNewer = false, id = "late", seenIds = seen, lateFloorMs = 4_000))
        assertFalse(KaPostsSeenIds.isUnseen(3_000, isNewer = false, id = "late", seenIds = seen, lateFloorMs = 4_000))
        assertFalse(KaPostsSeenIds.isUnseen(5_000, isNewer = false, id = "b", seenIds = seen, lateFloorMs = 4_000))
        assertFalse(KaPostsSeenIds.isUnseen(5_000, isNewer = false, id = "late", seenIds = null, lateFloorMs = 4_000))
        assertTrue(KaPostsSeenIds.isUnseen(10_000, isNewer = true, id = "a", seenIds = null, lateFloorMs = 0))
        // the list keeps the newest 500, no repeats, no blanks
        val many = (1..520).map { "id$it" }
        val kept = KaPostsSeenIds.remember(listOf("id1"), many + listOf("", null))
        assertEquals(KaPostsSeenIds.MAX, kept.size)
        assertEquals("id520", kept.last())
        assertEquals(kept, KaPostsSeenIds.decode(KaPostsSeenIds.encode(kept)))
    }
}
