package com.kachat.app.services.covenants

import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.ui.screens.KaChatLinkRef
import com.kachat.app.ui.screens.covenants.GiftAskText
import com.kachat.app.util.KaspaNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gift request links and the newcomer's note (iOS b4ca4a7b `GiftAskLink`, `GiftAskView`; audit 2026-12-05-2 L5). The tests run
 *  on mainnet (nothing calls KaspaNetwork.init). */
class GiftAskLinkTest {
    private val address = "kaspa:qpk7e6f2h5y8j7zk9v8y09paskdag3r897ymc68u30aq8g7skflwsuqk5wm5g"

    @Test
    fun `a link is the address on share's host, without kaspa`() {
        val link = GiftAskLink.of(address.uppercase())
        assertEquals(address, link.address)
        assertEquals("https://share.kdigitalfreedom.app/ask/${address.removePrefix("kaspa:")}", link.url)
    }

    @Test
    fun `a raw address is checked and put on the running network`() {
        assertEquals(address, GiftAskLink.fromRawAddress(" $address ")?.address)
        assertEquals(address, GiftAskLink.fromRawAddress(address.removePrefix("kaspa:"))?.address)
        assertEquals(address, GiftAskLink.fromRawAddress(KaspaNetwork.reencode(address, "kaspatest"))?.address)
        assertNull(GiftAskLink.fromRawAddress("kaspa:notanaddress"))
        assertNull(GiftAskLink.fromRawAddress(address + "x".repeat(40)))
    }

    @Test
    fun `both forms of the link parse, and nothing past one segment`() {
        val bare = address.removePrefix("kaspa:")
        for (text in listOf(
            "https://share.kdigitalfreedom.app/ask/$bare",
            "https://SHARE.kdigitalfreedom.app/ask/$bare?x=1",
            "kachat://ask/$bare",
            "kachat://ask/$address",
        )) {
            val ref = KaChatLink.parse(text)
            assertTrue(text, ref is KaChatLinkRef.GiftAsk)
            assertEquals(text, address, (ref as KaChatLinkRef.GiftAsk).link.address)
        }
        assertNull(KaChatLink.parse("https://share.kdigitalfreedom.app/ask/$bare/more"))
        assertNull(KaChatLink.parse("https://share.kdigitalfreedom.app/ask/notanaddress"))
        val found = KaChatLink.findFirst("ask me: https://share.kdigitalfreedom.app/ask/$bare.")
        assertTrue(found?.ref is KaChatLinkRef.GiftAsk)
        assertEquals("https://share.kdigitalfreedom.app/ask/$bare", found?.raw)
    }

    @Test
    fun `short keeps six and six`() {
        assertEquals("qpk7e6…" + address.takeLast(6), GiftRequests.short(address))
        assertEquals("abc", GiftRequests.short("kaspa:abc"))
    }

    @Test
    fun `the note is cut by characters and by bytes`() {
        assertEquals(100, GiftAskText.count(GiftAskText.cut("a".repeat(150))))
        // emoji are four bytes each: 300 bytes stop them before 100 characters, and none is split
        val cut = GiftAskText.cut("🎁".repeat(100))
        assertEquals(300, cut.toByteArray(Charsets.UTF_8).size)
        assertEquals(75, GiftAskText.count(cut))
        assertEquals("hello", GiftAskText.cut("hello"))
    }

    @Test
    fun `the turn's clock counts down in minutes and seconds`() {
        assertEquals("7:12", GiftAskText.clock(432))
        assertEquals("0:00", GiftAskText.clock(-5))
        assertEquals(2L, GiftAskText.secondsUntil(10_001L, 9_000L))
        assertEquals(0L, GiftAskText.secondsUntil(1_000L, 9_000L))
    }
}
