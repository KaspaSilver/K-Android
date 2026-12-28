package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** X links' cards, refused pictures' wait and Data Saver (iOS 5f571d4d `fetchXPreview`, 03fbc59c). */
class XLinkPreviewTest {

    private val service = LinkPreviewService

    @Test
    fun `an X link says whose it is and which post`() {
        assertEquals(LinkPreviewService.XLink("kaspa_1", "123"), service.xLink("https://x.com/kaspa_1/status/123?s=20&t=abc"))
        assertEquals(LinkPreviewService.XLink("kaspa", "123"), service.xLink("https://mobile.twitter.com/kaspa/statuses/123/photo/1"))
        assertEquals(LinkPreviewService.XLink(null, "123"), service.xLink("https://x.com/i/web/status/123"))
        assertEquals("@kaspa on X", service.xLink("https://www.x.com/kaspa")?.title)
        assertEquals("X", service.xLink("https://x.com/explore")?.title)
        assertEquals("X", service.xLink("https://x.com/")?.title)
        // not a handle, not a post's number
        assertEquals("X", service.xLink("https://x.com/a_name_far_too_long")?.title)
        assertNull(service.xLink("https://x.com/kaspa/status/12a")?.postId)
        assertNull(service.xLink("https://x.com/kaspa/status/123456789012345678901")?.postId)
    }

    @Test
    fun `only X's own hosts count as X`() {
        assertNull(service.xLink("https://notx.com/kaspa/status/1"))
        assertNull(service.xLink("https://x.com.evil.com/kaspa/status/1"))
        assertTrue(service.isOnX("https://publish.twitter.com/oembed"))
        assertFalse(service.isOnX("http://publish.x.com/oembed"))
        assertFalse(service.isOnX("https://notx.com/oembed"))
    }

    @Test
    fun `X is asked for the post alone`() {
        val asked = service.xOEmbedUrl("kaspa", "123")
        assertTrue(asked.startsWith("https://publish.x.com/oembed?url="))
        assertTrue(asked.contains("kaspa/status/123") || asked.contains("kaspa%2Fstatus%2F123"))
        assertTrue(asked.endsWith("&omit_script=1&dnt=true"))
    }

    @Test
    fun `a post's words come out of its embed code`() {
        val html = """<blockquote class="twitter-tweet"><p lang="en" dir="ltr">Fast &amp; fair<br>""" +
            """see <a href="https://t.co/a">kaspa.org</a> <a href="https://t.co/b">pic.twitter.com/abc</a></p>&mdash; Kaspa</blockquote>"""
        assertEquals("Fast & fair\nsee kaspa.org", service.xPostText(html))
        assertNull(service.xPostText("<p><a href=\"https://t.co/b\">pic.x.com/abc</a></p>"))
        assertNull(service.xPostText("<blockquote>no paragraph</blockquote>"))
        assertNull(service.xPostText("<p>never closed"))
    }

    @Test
    fun `the card names the author, and says the words only without the picture`() {
        val url = "https://x.com/kaspa/status/123"
        val link = service.xLink(url)!!
        val post = service.parseXPost(
            """{"author_name":"Kaspa","author_url":"https://twitter.com/KaspaCurrency","html":"<p>Hello</p>"}"""
        )!!
        val worded = service.xPostPreview(url, link, post, picture = null)
        assertEquals("Kaspa (@KaspaCurrency)", worded.title)
        assertEquals("Hello", worded.description)
        assertNull(worded.imageAspect)
        val pictured = service.xPostPreview(url, link, post, picture = "https://jf.x.com/images/post/123.png")
        assertNull(pictured.description)
        assertEquals(1200f / 630f, pictured.imageAspect!!, 0.001f)
        assertEquals("@kaspa on X", service.xPostPreview(url, link, LinkPreviewService.XPost(null, null, null), null).title)
        assertNull(service.parseXPost("not json"))
        assertNull(service.parseXPost("[]"))
    }

    @Test
    fun `a post without its picture is asked for again in ten minutes`() {
        val day = 24L * 60 * 60 * 1000
        val now = 10 * day
        val url = "https://x.com/kaspa/status/123"
        fun card(image: String?, site: String = "x.com") =
            LinkPreviewData(url = url, title = "t", description = null, imageUrl = image, siteName = site)
        assertEquals(now + 600_000 - day, service.storedAt(card(null), url, now))
        assertEquals(now, service.storedAt(card("https://jf.x.com/images/post/123.png"), url, now))
        assertEquals(now, service.storedAt(card(null), "https://x.com/kaspa", now))
        assertEquals(now, service.storedAt(card(null, site = "example.com"), url, now))
        assertEquals(now, service.storedAt(null, url, now))
    }

    @Test
    fun `a refused picture waits three minutes, a dropped connection doesn't`() {
        var now = 1_000L
        val refused = LinkPreviewService.RefusedPictures { now }
        assertFalse(refused.isWaiting("a"))
        refused.note("a")
        assertTrue(refused.isWaiting("a"))
        assertFalse(refused.isWaiting("b"))
        now += 179_999
        assertTrue(refused.isWaiting("a"))
        now += 1
        assertFalse(refused.isWaiting("a"))
        assertTrue(LinkPreviewService.RefusedPictures.isRefusal(LinkPreviewService.PictureRefusedException("too large")))
        assertFalse(LinkPreviewService.RefusedPictures.isRefusal(IOException("no signal")))
    }

    @Test
    fun `Data Saver holds previews back on a metered network alone`() {
        val off = 1
        val allowed = 2
        val on = 3 // ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        assertTrue(DataSaver.holdsBack(metered = true, restrictBackgroundStatus = on))
        assertFalse(DataSaver.holdsBack(metered = false, restrictBackgroundStatus = on))
        assertFalse(DataSaver.holdsBack(metered = true, restrictBackgroundStatus = allowed))
        assertFalse(DataSaver.holdsBack(metered = true, restrictBackgroundStatus = off))
    }
}
