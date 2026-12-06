package com.kachat.app.ui.screens

import com.kachat.app.models.PaymentRequest
import com.kachat.app.services.covenants.KaspaGiftLink
import com.kachat.app.services.publicchats.PublicChatLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** K's links: made on share.kdigitalfreedom.app, opened on kachat.app too (iOS bbb15042 `linkHosts`). */
class ShareLinkHostTest {
    private val made = "https://share.kdigitalfreedom.app"

    /** An x-only key to have given it: the curve's 2G. */
    private val giver = hex("c6047f9441ed7d6d3045406e95c07cd85c778e4b8cef3ca7abac09b95c709ee5")
    private val gift = KaspaGiftLink.of(secret = ByteArray(16) { (it + 1).toByte() }, sender = giver, expiresAt = 1_800_000_000_000L)!!

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun room(text: String): String? = (KaChatLink.parse(text) as? KaChatLinkRef.PublicChatRoom)?.channel

    @Test
    fun `every link K makes is on the new host`() {
        assertEquals("$made/post/abcdefgh", KaChatLink.kaPostWebUrl("abcdefgh"))
        assertEquals("$made/u/qqabc", KaChatLink.profileWebUrl(" kaspa:QQabc "))
        assertEquals("$made/broadcast/kaspa", PublicChatLink.webUrl("kaspa"))
        assertTrue(PaymentRequest.create("kaspa:qqabc", 100_000_000L, "", false).shareUrlString.startsWith("$made/pay/qqabc?amount="))
        assertTrue(gift.url.startsWith("$made/gift/open#"))
    }

    @Test
    fun `both hosts and the app's scheme open here`() {
        for (link in listOf(
            "$made/broadcast/kaspa", "https://kachat.app/broadcast/kaspa", "https://www.kachat.app/broadcast/kaspa",
            "http://kachat.app/broadcast/kaspa", "HTTPS://Share.KDigitalFreedom.app/broadcast/kaspa", "kachat://broadcast/kaspa",
        )) {
            assertEquals(link, "kaspa", room(link))
            assertEquals(link, "kaspa", PublicChatLink.parse(link))
            assertEquals(link, link, KaChatLink.findFirst("Come to $link.")?.raw)
        }
    }

    @Test
    fun `lookalike hosts, user names and ports don't`() {
        for (link in listOf(
            "https://share.kdigitalfreedom.app.evil.com/broadcast/kaspa", "https://evilkachat.app/broadcast/kaspa",
            "https://xshare.kdigitalfreedom.app/broadcast/kaspa", "https://kdigitalfreedom.app/broadcast/kaspa",
            "https://share-kdigitalfreedom.app/broadcast/kaspa", "https://sharexkdigitalfreedom.app/broadcast/kaspa",
            "https://share.kdigitalfreedom.app:443/broadcast/kaspa", "https://share.kdigitalfreedom.app:x@evil.com/broadcast/kaspa",
            "https://me@share.kdigitalfreedom.app/broadcast/kaspa", "https://home.kachat.app/broadcast/kaspa",
        )) {
            assertNull(link, KaChatLink.parse(link))
            assertNull(link, PublicChatLink.parse(link))
            assertNull(link, KaChatLink.findFirst("see $link"))
        }
        assertTrue(KaChatLink.isLinkHost("share.kdigitalfreedom.app"))
        assertTrue(KaChatLink.isLinkHost("www.kachat.app"))
        assertFalse(KaChatLink.isLinkHost("kachat.app.evil.com"))
        assertFalse(KaChatLink.isLinkHost(null))
    }

    @Test
    fun `a link naming a user isn't opened`() {
        assertTrue(KaChatLink.namesNoUser("https://share.kdigitalfreedom.app/a@b?c=@"))
        assertTrue(KaChatLink.namesNoUser("mailto:me@example.com"))
        for (link in listOf(
            "https://share.kdigitalfreedom.app:x@evil.com/", "http://me@evil.com", "HTTPS://me@evil.com",
            "https:\\\\me@evil.com", "https:///me@evil.com", "https:me@evil.com",
        )) assertFalse(link, KaChatLink.namesNoUser(link))
    }

    @Test
    fun `a gift link is read from either host and the app's scheme`() {
        val code = gift.url.substringAfter('#')
        for (link in listOf(gift.url, "https://kachat.app/gift/open#$code", "kachat://gift/open#$code")) {
            assertEquals(KaChatLinkRef.Gift(gift), KaChatLink.parse(link))
            assertEquals(KaChatLinkRef.Gift(gift), KaChatLink.findFirst("Open this: $link.")?.ref)
        }
        for (link in listOf(
            "$made/gift/open", "$made/gift/open#", "$made/gift/open#abc", "$made/gift/open/more#$code", "$made/gift/#$code",
            "https://evil.com/gift/open#$code", "kaposts://gift/open#$code",
        )) assertNull(KaChatLink.parse(link))
        // never in a log
        assertFalse(KaChatLinkRef.Gift(gift).toString().contains(code))
    }

    @Test
    fun `nothing under a gift's address is ever fetched`() {
        assertTrue(KaChatLink.isGiftAddress(gift.url))
        assertTrue(KaChatLink.isGiftAddress("https://KACHAT.app/GIFT/open#not-a-code"))
        assertFalse(KaChatLink.isGiftAddress("$made/u/qqabc"))
        assertNull(kotlinx.coroutines.runBlocking { com.kachat.app.services.LinkPreviewService.fetchPreview(gift.url) })
    }

    @Test
    fun `a memo's line breaks don't push the rest away`() {
        assertEquals("Lunch  now", PaymentRequest.cleanMemo("Lunch  now"))
        assertEquals("Lunchnow", PaymentRequest.cleanMemo("Lunch\n\u0085now"))
        assertEquals("", PaymentRequest.cleanMemo("   "))
        assertNotNull(PaymentRequest.create("kaspa:qqabc", 1L, " ", false))
    }
}
