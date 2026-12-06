package com.kachat.app.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Link preview redirect and Referer rules (iOS d7c56280). */
class LinkPreviewRulesTest {

    @Test
    fun `same host may redirect over http or https`() {
        assertTrue(LinkPreviewService.isAllowedRedirect("http://example.com/a", "http://example.com/b"))
        assertTrue(LinkPreviewService.isAllowedRedirect("http://example.com/a", "https://example.com/b"))
    }

    @Test
    fun `another host only over https on a public name`() {
        assertTrue(LinkPreviewService.isAllowedRedirect("https://a.com/x", "https://b.com/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "http://b.com/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "https://localhost/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "https://router.local/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "https://intranet/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "https://192.168.1.1/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "https://[::1]/y"))
        assertFalse(LinkPreviewService.isAllowedRedirect("https://a.com/x", "ftp://b.com/y"))
    }

    @Test
    fun `same site is the same host or a subdomain either way`() {
        assertTrue(LinkPreviewService.isSameSite("https://x.com/i.jpg", "https://x.com/page"))
        assertTrue(LinkPreviewService.isSameSite("https://cdn.x.com/i.jpg", "https://x.com/page"))
        assertTrue(LinkPreviewService.isSameSite("https://x.com/i.jpg", "https://www.x.com/page"))
        assertFalse(LinkPreviewService.isSameSite("https://cdn.y.com/i.jpg", "https://x.com/page"))
        assertFalse(LinkPreviewService.isSameSite("https://notx.com/i.jpg", "https://x.com/page"))
        assertFalse(LinkPreviewService.isSameSite(null, "https://x.com/page"))
    }

    // iOS 345a03c3, audit 2026-12-03 L8: never into the reader's own network.

    @Test
    fun `a local network address is never connected to`() {
        for (host in listOf("127.0.0.1", "10.0.0.5", "192.168.1.1", "172.16.0.9", "169.254.1.1", "0.0.0.0", "::1", "fe80::1", "fd00::1", "::ffff:192.168.1.1")) {
            assertFalse(host, LinkPreviewService.mayConnectTo(host))
        }
        assertTrue(LinkPreviewService.mayConnectTo("203.0.113.5"))
        // names are the DNS's to judge
        assertTrue(LinkPreviewService.mayConnectTo("example.com"))
    }

    @Test
    fun `a page's picture is on its own host or a public one`() {
        assertTrue(LinkPreviewService.allowsPicture("https://cdn.b.com/i.jpg", "https://a.com/page"))
        assertFalse(LinkPreviewService.allowsPicture("https://192.168.1.1/i.jpg", "https://a.com/page"))
        assertFalse(LinkPreviewService.allowsPicture("https://[fd00::1]/i.jpg", "https://a.com/page"))
        assertFalse(LinkPreviewService.allowsPicture("https://router.local/i.jpg", "https://a.com/page"))
        assertFalse(LinkPreviewService.allowsPicture("https://intranet/i.jpg", "https://a.com/page"))
        // the reader's own Nextcloud's page names its own pictures
        assertTrue(LinkPreviewService.allowsPicture("https://192.168.1.1/i.jpg", "https://192.168.1.1/page"))
    }

    @Test
    fun `the reader's own Nextcloud may be on their network`() {
        val before = LinkPreviewService.ownNextcloudHost
        try {
            LinkPreviewService.ownNextcloudHost = { "192.168.1.20" }
            assertTrue(LinkPreviewService.mayConnectTo("192.168.1.20"))
            assertFalse(LinkPreviewService.mayConnectTo("192.168.1.21"))
        } finally {
            LinkPreviewService.ownNextcloudHost = before
        }
    }
}
