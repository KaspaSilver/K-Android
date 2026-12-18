package com.kachat.app.services

import com.kachat.app.models.KaChatBot
import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.ui.screens.KaChatLinkRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 63daa3ed: a bot's Share link and its card, Received notices naming the address, "Leftover Kaspa Moved". */
class BotShareReceivedNotices63Test {

    // --- Bots share ---

    @Test
    fun `a bot's Share is its profile link alone`() {
        for (bot in KaChatBot.all.filter { it.address.isNotEmpty() }) {
            val url = bot.shareUrl
            assertNotNull(bot.id, url)
            assertEquals("https://share.kdigitalfreedom.app/u/${bot.address.removePrefix("kaspa:")}", url)
            assertEquals(KaChatLink.profileWebUrl(bot.address), url)
        }
    }

    @Test
    fun `a bot's link parses back to the bot, alone or in a message`() {
        for (bot in KaChatBot.all.filter { it.address.isNotEmpty() }) {
            val url = bot.shareUrl!!
            val ref = KaChatLink.parse(url) as? KaChatLinkRef.Profile
            assertNotNull(url, ref)
            assertEquals(bot, KaChatBot.bot(ref!!.address))
            val found = KaChatLink.findFirst("Try this: $url.")?.ref as? KaChatLinkRef.Profile
            assertEquals(bot, found?.address?.let { KaChatBot.bot(it) })
            // the old host and the app's scheme name the same bot
            val old = (KaChatLink.parse("kachat://profile/${bot.address}") as? KaChatLinkRef.Profile)?.address
            assertEquals(bot, old?.let { KaChatBot.bot(it) })
        }
    }

    @Test
    fun `someone else's profile link is no bot`() {
        val someone = "kaspa:qypq9xhdmkxu9vnzyrlqlz2j4n4ejpnaye6udlp7whgvxlr9mqp3aaqapwjpj9e"
        assertNull(KaChatBot.bot(someone))
        assertNull(KaChatBot.bot(KaChatLink.profileWebUrl(someone)))
    }

    // --- Received notices ---

    private val receivedFormat = "Received %1\$s on %2\$s"
    private fun rewrite(amount: String?, address: String?, own: Boolean) = ReceivedPushWording.rewrite(
        sentTitle = "Funds received",
        sentBody = "kaspa:qq... received 50 KAS",
        amountKas = amount,
        address = address,
        isOwnChange = own,
        received = { a, p -> String.format(receivedFormat, a, p) },
        leftoverTitle = { "Leftover Kaspa Moved" },
        leftoverBody = { a -> "$a KAS went to a fresh quantum-protected address." },
    )

    private val landed = "kaspa:qrcm3nyd6cgxt0ldvkm6h8ef34xdzm98cgxj2c7mmfh7a8hgaws3uxwrafkqv"

    @Test
    fun `a Received push names the address it landed on, in the body with no title`() {
        val text = rewrite("50", landed, own = false)
        assertEquals("", text.title)
        assertEquals("Received 50 KAS on ${landed.take(14)}...${landed.takeLast(6)}", text.body)
    }

    @Test
    fun `a push without the amount or the address shows as sent`() {
        assertEquals(ReceivedPushWording.Text("Funds received", "kaspa:qq... received 50 KAS"), rewrite(null, landed, own = false))
        assertEquals(ReceivedPushWording.Text("Funds received", "kaspa:qq... received 50 KAS"), rewrite("50", "", own = false))
    }

    @Test
    fun `a send's own leftover reads Leftover Kaspa Moved`() {
        val text = rewrite("12.5", landed, own = true)
        assertEquals("Leftover Kaspa Moved", text.title)
        assertEquals("12.5 KAS went to a fresh quantum-protected address.", text.body)
    }

    @Test
    fun `short address is iOS's 14, dots, 6`() {
        assertEquals("kaspa:qq", ReceivedPushWording.shortAddress("kaspa:qq"))
        assertEquals("${landed.take(14)}...${landed.takeLast(6)}", ReceivedPushWording.shortAddress(landed))
        assertEquals(AddressActivityNotifier.shortAddress(landed), ReceivedPushWording.shortAddress(landed))
    }

    // --- The leftover ledger ---

    @Test
    fun `the ledger notes each change address under the transaction, lowercased`() {
        val ledger = OwnChangeLedger.updated(emptyMap(), "ABCD", setOf("kaspa:QQX", "kaspa:qqy"), 1_000L)
        assertEquals(setOf("abcd|kaspa:qqx", "abcd|kaspa:qqy"), ledger.keys)
        assertTrue(ledger.values.all { it == 1_000L })
    }

    @Test
    fun `entries older than two hours go, and only the newest 200 stay`() {
        val now = 10 * OwnChangeLedger.KEEP_MS
        val old = mapOf("old|a" to now - OwnChangeLedger.KEEP_MS, "fresh|a" to now - 1)
        val kept = OwnChangeLedger.updated(old, "new", setOf("a"), now)
        assertFalse("old|a" in kept)
        assertTrue("fresh|a" in kept && "new|a" in kept)

        val many = (1..250).associate { "t$it|a" to now - 1_000L + it }
        val capped = OwnChangeLedger.updated(many, "last", setOf("a"), now)
        assertEquals(OwnChangeLedger.MAX_ENTRIES, capped.size)
        assertTrue("last|a" in capped)
        assertFalse("t1|a" in capped)
        assertTrue("t250|a" in capped)
    }

    @Test
    fun `the ledger survives its storage`() {
        val ledger = mapOf("abcd|kaspa:qqx" to 5L, "ef01|kaspa:qqy" to 7L)
        assertEquals(ledger, OwnChangeLedger.decode(OwnChangeLedger.encode(ledger)))
        assertEquals(emptyMap<String, Long>(), OwnChangeLedger.decode(null))
        assertEquals(emptyMap<String, Long>(), OwnChangeLedger.decode("garbage\nno|tab"))
    }

    @Test
    fun `the held change slots are every source's, lowercased`() {
        OwnChangeLedger.setSource("test-a") { setOf("kaspa:QQA") }
        OwnChangeLedger.setSource("test-b") { error("a source that fails is skipped") }
        assertTrue("kaspa:qqa" in OwnChangeLedger.changeSlotsHeld())
        OwnChangeLedger.setSource("test-a") { emptySet() }
        assertFalse("kaspa:qqa" in OwnChangeLedger.changeSlotsHeld())
    }
}
