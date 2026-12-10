package com.kachat.app.services

import com.kachat.app.models.KaPostDraft
import com.kachat.app.models.KaPostTip
import com.kachat.app.services.covenants.KaspaGiftLink
import com.kachat.app.services.invites.InviteLink
import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.ui.screens.KaChatLinkRef
import com.kachat.app.util.Schnorr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

/** Audit 2026-12-05 L5-L8: link previews, gift/invite secrets, KaPost tips, typed names. */
class AuditLinksTipsNames1205Test {

    // L5

    private fun ip(literal: String): ByteArray = InetAddress.getByName(literal).address

    private fun mapped(v4: String, prefix: ByteArray = ByteArray(10) + byteArrayOf(0xff.toByte(), 0xff.toByte())): ByteArray =
        prefix + ip(v4)

    @Test
    fun `a preview never reaches a private, carrier-NAT or benchmarking address`() {
        for (refused in listOf(
            "0.0.0.0", "0.1.2.3", "10.0.0.1", "127.0.0.1", "169.254.1.1", "172.16.0.1", "172.31.255.255",
            "192.168.1.1", "100.64.0.1", "100.100.100.100", "100.127.255.255", "198.18.0.1", "198.19.255.255",
            "224.0.0.1", "240.0.0.1", "255.255.255.255",
            "::", "::1", "fc00::1", "fd12:3456::1", "fe80::1", "febf::1", "fec0::1", "ff02::1",
        )) {
            assertFalse(refused, LinkPreviewService.isPublicIp(ip(refused)))
            assertFalse(refused, LinkPreviewService.isPublicAddress(InetAddress.getByName(refused)))
        }
        for (allowed in listOf("1.1.1.1", "8.8.8.8", "100.63.255.255", "100.128.0.1", "198.17.0.1", "198.20.0.1", "172.32.0.1", "2606:4700::1111")) {
            assertTrue(allowed, LinkPreviewService.isPublicIp(ip(allowed)))
            assertTrue(allowed, LinkPreviewService.isPublicAddress(InetAddress.getByName(allowed)))
        }
    }

    @Test
    fun `an IPv4 range inside an IPv6 address is refused the same`() {
        for (v4 in listOf("10.0.0.1", "127.0.0.1", "192.168.0.1", "100.64.0.1", "198.18.0.1", "0.0.0.0", "169.254.0.1")) {
            assertFalse("::ffff:$v4", LinkPreviewService.isPublicIp(mapped(v4)))
            assertFalse("::$v4", LinkPreviewService.isPublicIp(mapped(v4, ByteArray(12))))
            val nat64 = byteArrayOf(0, 0x64, 0xff.toByte(), 0x9b.toByte()) + ByteArray(8)
            assertFalse("64:ff9b::$v4", LinkPreviewService.isPublicIp(mapped(v4, nat64)))
        }
        assertTrue(LinkPreviewService.isPublicIp(mapped("8.8.8.8")))
        assertTrue(LinkPreviewService.isPublicIp(mapped("8.8.8.8", byteArrayOf(0, 0x64, 0xff.toByte(), 0x9b.toByte()) + ByteArray(8))))
        assertFalse(LinkPreviewService.isPublicIp(ByteArray(5)))
    }

    // L6

    private val gift = KaspaGiftLink.own(root = ByteArray(32) { 7 }, sender = Schnorr.publicKeyXOnly(ByteArray(32) { 9 }), expiresAt = 1_800_000_000_000L)!!
    private val invite = InviteLink.of(ByteArray(16) { 1 }, Schnorr.publicKeyXOnly(ByteArray(32) { 7 }))!!

    @Test
    fun `every gift link the card reads is hidden too, whatever its case or path word`() {
        val code = gift.url.substringAfter('#')
        for (link in listOf(
            gift.url,
            "https://kachat.app/GIFT/x#$code",
            "HTTPS://Share.KDigitalFreedom.app/Gift/Open#$code",
            "https://WWW.kachat.app/gift/anything?ref=1#$code",
            "KACHAT://gift/x#$code",
        )) {
            assertTrue(link, KaChatLink.parse(link) is KaChatLinkRef.Gift)
            assertTrue(link, KaChatLink.findFirst("look: $link .")?.ref is KaChatLinkRef.Gift)
            assertTrue(link, KaspaGiftLink.isIn("look: $link ."))
            assertFalse(link, InviteLink.isIn("look: $link ."))
        }
    }

    @Test
    fun `every invite link the card reads is hidden and told apart too`() {
        val code = invite.url.substringAfter('#')
        for (link in listOf(invite.url, "https://kachat.app/GIFT/x#$code", "https://Share.kdigitalfreedom.app/Gift/y?z#$code")) {
            assertTrue(link, KaChatLink.parse(link) is KaChatLinkRef.Invite)
            assertTrue(link, KaspaGiftLink.isIn("join $link"))
            assertTrue(link, InviteLink.isIn("join $link"))
        }
    }

    @Test
    fun `what the card doesn't read as a gift isn't one`() {
        val code = gift.url.substringAfter('#')
        assertNull(KaChatLink.parse("https://kachat.app/gift/a/b#$code"))
        assertFalse(KaspaGiftLink.isIn("https://kachat.app/gift/a/b#$code"))
        assertFalse(KaspaGiftLink.isIn("https://kachat.app/gift/open"))
        assertFalse(KaspaGiftLink.isIn("just text"))
        assertNull(KaChatLink.giftLinkCode("https://kachat.app/gift/#$code"))
        assertEquals(code, KaChatLink.giftLinkCode("https://kachat.app/GIFT/x#$code"))
    }

    // L7

    private val author = "02" + "ab".repeat(32)

    @Test
    fun `a tip pays only the post's signed author`() {
        // as the iPhone does it (iOS f5def5c8): the record's author against the post's, nothing else
        val tip = KaPostTip("tx", author)
        assertTrue(KaPostTipSender.chainRecordMatches("03" + "AB".repeat(32), tip))
        assertFalse(KaPostTipSender.chainRecordMatches("02" + "cd".repeat(32), tip))
    }

    @Test
    fun `the chain read behind a tip waits as long as the iPhone's`() {
        // iOS KaPostChainReader.fetch: 20 seconds. Six refused real tips while api.kaspa.org was slow.
        assertEquals(20_000L, KaPostTipSender.CHAIN_CHECK_TIMEOUT_MS)
    }

    @Test
    fun `a post the chain read missed is read once more after the iPhone's pause`() {
        // iOS 74cfd3d8: 2 seconds, then one more read before "Tip didn't send"
        assertEquals(2_000L, KaPostTipSender.CHAIN_CHECK_RETRY_DELAY_MS)
    }

    @Test
    fun `a post's tip names the post and its author`() {
        val post = KaPostDraft(text = "hi", timestamp = 0L, posterAddress = "kaspa:q", remoteId = "tx", posterPubkey = author)
        assertEquals(KaPostTip("tx", author), KaPostTip.of(post))
        assertNull(KaPostTip.of(post.copy(remoteId = null)))
    }

    // L8, as the iPhone does it (iOS f5def5c8): a username shows on Review only once verified, as "@name"

    @Test
    fun `a name reads as a username only in the registry's own spelling`() {
        val label = com.kachat.app.models.KachatNameLabel
        assertEquals("bob", label.claimedUsername("bob", null))
        assertEquals("bob", label.claimedUsername("@bob", null))
        assertEquals("bob", label.claimedUsername("bob.kachat", null))
        // a capitalised name is a person's own, unless it is the address's identity label
        assertNull(label.claimedUsername("Bob", null))
        assertEquals("alice", label.claimedUsername("Alice", "alice"))
        assertNull(label.claimedUsername("ChangeNOW Shared", null))
        assertNull(label.claimedUsername("kaspa:qr0abc", null))
    }

    @Test
    fun `a review shows a username only once confirmed`() {
        val label = com.kachat.app.models.KachatNameLabel
        // confirmed: "@bob", whatever was given
        assertEquals("@bob", label.reviewShownName("bob", "bob", null, nameUnconfirmed = false, fallbackName = "Address #2"))
        // a username claim not (yet) confirmed: not shown, the fallback instead
        assertNull(label.reviewShownName(null, "bob", null, nameUnconfirmed = true, fallbackName = null))
        assertNull(label.reviewShownName(null, "bob", null, nameUnconfirmed = false, fallbackName = null))
        assertEquals("Address #2", label.reviewShownName(null, "bob", null, nameUnconfirmed = false, fallbackName = "Address #2"))
        // your own name for the address shows as is, even one spelled like a username
        assertEquals("bob", label.reviewShownName(null, "bob", "bob", nameUnconfirmed = false, fallbackName = null))
        // other names show once the check says they aren't usernames
        assertEquals("ChangeNOW", label.reviewShownName(null, "ChangeNOW", null, nameUnconfirmed = false, fallbackName = null))
        assertNull(label.reviewShownName(null, "ChangeNOW", null, nameUnconfirmed = true, fallbackName = null))
    }
}
