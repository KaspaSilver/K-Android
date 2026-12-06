package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What a link preview reads off a page (iOS 7d1617b9 `PageHead`, audit 2026-12-04 M12). */
class LinkPreviewPageHeadTest {

    @Test
    fun `attributes in any order, with either quote or none`() {
        val page = LinkPreviewPageHead(
            """<!doctype html><HTML><head><TITLE lang="en"> The page </TITLE>
            <meta property="og:title" content="It's here">
            <META content='A "quoted" one' name='description' />
            <meta data-x property=og:image content=https://a.com/i.jpg>
            <meta charset="utf-8"></head><body><meta property="og:site_name" content="too late"></body></HTML>""",
        )
        assertEquals("The page", page.title)
        assertEquals("It's here", page.meta["og:title"])
        assertEquals("A \"quoted\" one", page.meta["description"])
        assertEquals("https://a.com/i.jpg", page.meta["og:image"])
        // the body isn't read once the head has said who it is
        assertNull(page.meta["og:site_name"])
    }

    @Test
    fun `the first that says something wins, and a longer name isn't the tag`() {
        val page = LinkPreviewPageHead(
            "<metadata property=\"og:title\" content=\"no\"><titles>no</titles>" +
                "<meta property=\"og:title\" content=\" \"><meta property=\"OG:Title\" content=\"first\">" +
                "<meta property=\"og:title\" content=\"second\"><title></title><title>named</title>",
        )
        assertEquals("first", page.meta["og:title"])
        assertEquals("named", page.title)
    }

    @Test
    fun `a page cut off anywhere is read as far as it goes`() {
        val whole = "<head><title>T</title><meta property=\"og:title\" content = \"x\" ></head>"
        for (end in 0..whole.length) LinkPreviewPageHead(whole.substring(0, end))
        assertEquals("x", LinkPreviewPageHead(whole).meta["og:title"])
        assertNull(LinkPreviewPageHead("<title>never closed").meta["og:title"])
        assertEquals("never closed", LinkPreviewPageHead("<title>never closed").title)
    }

    @Test
    fun `the card's words and picture come from it`() {
        val data = LinkPreviewService.parseHtml(
            "<title>fallback</title><meta property=\"og:image\" content=\"/i.jpg?a=1&amp;b=2\">" +
                "<meta name=\"description\" content=\"One &amp; two\">",
            "https://a.com/page",
        )
        assertNotNull(data)
        assertEquals("fallback", data!!.title)
        assertEquals("One & two", data.description)
        assertEquals("https://a.com/i.jpg?a=1&b=2", data.imageUrl)
        assertEquals("a.com", data.siteName)
        assertNull(LinkPreviewService.parseHtml("<p>nothing said</p>", "https://a.com/page"))
    }

    /** The patterns used before took time growing with the square of a page like these. */
    @Test(timeout = 10_000)
    fun `a page made to be slow isn't`() {
        val size = 1_000_000
        for (piece in listOf(
            "<meta ", "<meta content=\"", "<meta property=\"og:title\" ", "<meta content=\"a\" ", "<title", "<title>", "<", "<meta =", "<meta a",
        )) {
            LinkPreviewService.parseHtml(piece.repeat(size / piece.length), "https://a.com/page")
        }
        LinkPreviewService.parseHtml("<meta " + "a".repeat(size), "https://a.com/page")
        LinkPreviewService.parseHtml("<title>" + "a".repeat(size), "https://a.com/page")
    }
}
