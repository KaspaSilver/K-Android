package com.kachat.app

import com.google.gson.JsonParser
import com.kachat.app.services.LinkPreviewService
import com.kachat.app.services.TextBeforeEdit
import com.kachat.app.services.covenants.KaspaGiftState
import com.kachat.app.services.explorer.ExplorerKPeriod
import com.kachat.app.services.explorer.ExplorerKStatsParsing
import com.kachat.app.services.explorer.ExplorerNetworkActivity
import com.kachat.app.services.invites.InviteManager
import com.kachat.app.services.kachatnames.Event
import com.kachat.app.services.kachatnames.KachatNamesNotifier
import com.kachat.app.services.kachatnames.Params
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.DockLayout
import com.kachat.app.ui.screens.HubSectionsDraft
import com.kachat.app.util.KsptCodec
import com.kachat.app.util.PaymentNoticeProof
import com.kachat.app.util.ReceivedAudioCheck
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iPhone's 3404f8b7 (the December 29 audit's fixes and Network Activity), as ported. */
class Ios3404PortTest {
    @After
    fun tidy() {
        TextBeforeEdit.storage = null
        listOf("me", "other").forEach(TextBeforeEdit::forget)
    }

    // MARK: Payment notices

    @Test
    fun `a notice's amount is one a payment can have`() {
        assertTrue(PaymentNoticeProof.isRealAmount(1))
        assertTrue(PaymentNoticeProof.isRealAmount(KsptCodec.MAX_SOMPI))
        for (no in listOf(0L, -1L, KsptCodec.MAX_SOMPI + 1, Long.MAX_VALUE, Long.MIN_VALUE)) assertFalse("$no", PaymentNoticeProof.isRealAmount(no))
    }

    // MARK: Received audio

    private fun wav(kind: Int = 1, channels: Int = 1, rate: Int = 24_000, bits: Int = 16, block: Int = channels * bits / 8, extra: Int = 0): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        fun le(value: Int, bytes: Int) = repeat(bytes) { out.write(value ushr (8 * it)) }
        out.write("RIFF".toByteArray()); le(100, 4); out.write("WAVE".toByteArray())
        if (extra > 0) { out.write("LIST".toByteArray()); le(extra, 4); out.write(ByteArray(extra + extra % 2)) }
        out.write("fmt ".toByteArray()); le(16, 4); le(kind, 2); le(channels, 2); le(rate, 4); le(rate * block, 4); le(block, 2); le(bits, 2)
        out.write("data".toByteArray()); le(64, 4); out.write(ByteArray(64))
        return out.toByteArray()
    }

    private fun padded(vararg head: Int) = ByteArray(64).also { head.forEachIndexed { i, b -> it[i] = b.toByte() } }

    @Test
    fun `a sound file plays by its bytes`() {
        assertTrue(ReceivedAudioCheck.isPlayable(wav()))
        assertTrue(ReceivedAudioCheck.isPlayable(wav(extra = 26)))
        assertTrue(ReceivedAudioCheck.isPlayable(wav(kind = 0xFFFE, channels = 2, rate = 48_000, bits = 24)))
        assertTrue("WebM, K's own", ReceivedAudioCheck.isPlayable(padded(0x1A, 0x45, 0xDF, 0xA3)))
        assertTrue("MP3", ReceivedAudioCheck.isPlayable(padded(0xFF, 0xFB)))
        assertTrue("M4A", ReceivedAudioCheck.isPlayable(padded(0, 0, 0, 0x20, 'f'.code, 't'.code, 'y'.code, 'p'.code)))
        assertTrue("Ogg", ReceivedAudioCheck.isPlayable("OggS".toByteArray() + ByteArray(60)))
    }

    @Test
    fun `a damaged or unlisted sound file doesn't`() {
        assertFalse(ReceivedAudioCheck.isPlayable(ByteArray(0)))
        assertFalse(ReceivedAudioCheck.isPlayable(wav().copyOf(43)))
        assertFalse("no channels", ReceivedAudioCheck.isPlayable(wav(channels = 0)))
        assertFalse("too many", ReceivedAudioCheck.isPlayable(wav(channels = 6)))
        assertFalse("no rate", ReceivedAudioCheck.isPlayable(wav(rate = 0)))
        assertFalse("odd block", ReceivedAudioCheck.isPlayable(wav(block = 7)))
        assertFalse("compressed", ReceivedAudioCheck.isPlayable(wav(kind = 2)))
        assertFalse("CAF", ReceivedAudioCheck.isPlayable("caff".toByteArray() + ByteArray(60)))
        assertFalse("AU", ReceivedAudioCheck.isPlayable(".snd".toByteArray() + ByteArray(60)))
        // a RIFF whose first block claims to run past the file's end
        assertFalse(ReceivedAudioCheck.isPlayable(wav(extra = 2).also { for (i in 16..19) it[i] = 0xFF.toByte() }))
        assertFalse(ReceivedAudioCheck.isPlayable("fLaC".toByteArray() + ByteArray(60)))
    }

    @Test
    fun `FLAC by its stream info`() {
        val flac = "fLaC".toByteArray() + ByteArray(60)
        flac[7] = 34
        // 44,100 Hz, two channels: 20 bits of rate, then channels - 1
        flac[18] = (44_100 shr 12).toByte(); flac[19] = (44_100 shr 4).toByte(); flac[20] = (((44_100 and 0xF) shl 4) or (1 shl 1)).toByte()
        assertTrue(ReceivedAudioCheck.isPlayable(flac))
        flac[20] = (((44_100 and 0xF) shl 4) or (7 shl 1)).toByte()
        assertFalse("eight channels", ReceivedAudioCheck.isPlayable(flac))
    }

    @Test
    fun `a length is shown under a day`() {
        assertTrue(ReceivedAudioCheck.isShownLength(0))
        assertTrue(ReceivedAudioCheck.isShownLength(86_399_999))
        assertFalse(ReceivedAudioCheck.isShownLength(86_400_000))
        assertFalse(ReceivedAudioCheck.isShownLength(-1))
    }

    // MARK: Link previews

    @Test
    fun `a page's character references are read once`() {
        assertEquals("Tom & Jerry's \u201Cbig\u201D day\u2026", LinkPreviewService.decodeEntities("Tom &amp; Jerry&#39;s &ldquo;big&rdquo; day&hellip;"))
        assertEquals("caf\u00E9 \u2013 \uD83D\uDE80", LinkPreviewService.decodeEntities("caf&#233; &#x2013; &#x1F680;"))
        // written out on purpose: only the first layer goes
        assertEquals("&lt;b&gt;", LinkPreviewService.decodeEntities("&amp;lt;b&amp;gt;"))
        for (plain in listOf("a & b", "&;", "&unknown;", "&#;", "&#1;", "&#xD800;", "&#99999999;", "&#x;", "ends &", "a &averyveryverylongname; b")) {
            assertEquals(plain, LinkPreviewService.decodeEntities(plain))
        }
    }

    // MARK: Text before an edit

    private class Kept : TextBeforeEdit.Storage {
        val saved = HashMap<String, Map<String, String>>()
        override fun read(account: String) = saved[account].orEmpty()
        override fun write(account: String, texts: Map<String, String>) { if (texts.isEmpty()) saved.remove(account) else saved[account] = texts.toMap() }
    }

    @Test
    fun `what was typed before an edit outlives K`() {
        val before = Kept()
        TextBeforeEdit.storage = before
        TextBeforeEdit.keep("half a word", "Me", "Chat1")
        TextBeforeEdit.keep("", "me", "chat2")
        TextBeforeEdit.keep("sent since", "me", "chat3")
        assertEquals("sent since", TextBeforeEdit.take("me", "chat3"))
        TextBeforeEdit.keep("someone else's", "other", "chat1")
        assertEquals(mapOf("chat1" to "half a word", "chat2" to ""), before.saved["me"])

        // K opened again: nothing in memory, the saved ones are the drafts
        val after = Kept().also { it.saved.putAll(before.saved) }
        TextBeforeEdit.storage = Kept()
        listOf("me", "other").forEach(TextBeforeEdit::forget)
        TextBeforeEdit.storage = after
        assertEquals(mapOf("chat1" to "half a word", "chat2" to ""), TextBeforeEdit.takeLeftOver("me"))
        assertNull(after.saved["me"])
        assertEquals("put back once", emptyMap<String, String>(), TextBeforeEdit.takeLeftOver("me"))
        assertEquals("someone else's", TextBeforeEdit.peek("other", "chat1"))
        TextBeforeEdit.forget("other")
        assertNull(after.saved["other"])
    }

    // MARK: An old invite's date

    @Test
    fun `an old invite opened at an unknown time says the day it was made`() {
        val now = 1_800_000_000_000L
        val day = 86_400_000L
        assertEquals(now - 10 * day, InviteManager.openedAt(now - 10 * day, KaspaGiftState.Unknown, now))
        assertEquals("a new one", now, InviteManager.openedAt(now - 2 * day, KaspaGiftState.Unknown, now))
        assertEquals("one this phone was watching", now, InviteManager.openedAt(now - 10 * day, KaspaGiftState.Empty, now))
    }

    // MARK: Kaspa Hub

    @Test
    fun `a section not offered here isn't listed, keeps a place, and is no reason for a Hub`() {
        val all = listOf(AppTab.TRESTLY, AppTab.GAMES, AppTab.KASSHI)
        val shown = HubSectionsDraft.shown(all) { it != AppTab.TRESTLY }
        assertEquals(listOf(AppTab.GAMES, AppTab.KASSHI), shown)
        assertEquals(listOf(AppTab.KASSHI, AppTab.GAMES, AppTab.TRESTLY), HubSectionsDraft.whole(HubSectionsDraft.moved(shown, 0, 1), all))
        // no country is known in a test: Trestly isn't offered
        assertFalse(DockLayout.offeredHere(AppTab.TRESTLY))
        val dock = AppTab.DEFAULT_DOCK
        assertFalse(AppTab.HUB in DockLayout.dockFor(dock, all, setOf(AppTab.GAMES, AppTab.KASSHI)))
        assertTrue(AppTab.HUB in DockLayout.dockFor(dock, all, setOf(AppTab.GAMES)))
    }

    // MARK: The Usernames bell

    @Test
    fun `a name whose history can't be read waits, and the rest is told`() = runBlocking {
        val params = Params(
            bond = 0, gapValue = 0, tCommit = 600, maxYears = 2, periodMs = 31_536_000_000L, graceMs = 0,
            renewWindowMs = 0, registerPrices = List(5) { 0L }, renewPrices = List(5) { 0L }, offerMaxFee = 0,
        )
        val note = KachatNamesNotifier.NameNote(expiresAt = 5L, renewNoted = true)
        val old = KachatNamesNotifier.Snapshot(names = mapOf("gone" to note, "sold" to note), myOffers = mapOf("o1" to "gone", "o2" to "sold"))
        val (next, news) = KachatNamesNotifier.diff(
            old, owned = emptyList(), offersOnMine = emptyList(), myOpenOffers = emptyList(), params = params, nowMs = 1L, selfClosed = emptySet(),
        ) { name -> if (name == "gone") null else listOf(Event(txId = "t", op = "sale"), Event(txId = "u", op = "offer_decline")) }
        assertEquals(mapOf("gone" to note), next.names)
        assertEquals(mapOf("o1" to "gone"), next.myOffers)
        assertEquals(2, news.size)
        assertTrue(news.any { it is KachatNamesNotifier.News.Sold } && news.any { it is KachatNamesNotifier.News.MyOfferDeclined })
    }

    // MARK: Network Activity

    @Test
    fun `a window against the one before it`() {
        val source = ExplorerNetworkActivity.Source.KASPA_STREAM
        val day = ExplorerNetworkActivity.window(ExplorerKPeriod.DAY, List(24) { 1L } + List(24) { 2L }, 24, 24, source)!!
        assertEquals(48L, day.total)
        assertEquals(24L, day.previous)
        assertEquals(100.0, day.change!!, 0.0001)
        assertEquals(List(24) { 2 }, day.bars)
        val week = ExplorerNetworkActivity.window(ExplorerKPeriod.WEEK, List(168) { 3L }, 168, 7, source)!!
        assertEquals(List(7) { 72 }, week.bars)
        assertNull("nothing before it", week.previous)
        assertNull(week.change)
        assertNull(ExplorerNetworkActivity.window(ExplorerKPeriod.DAY, List(23) { 1L }, 24, 24, source))
        assertNull(ExplorerNetworkActivity.window(ExplorerKPeriod.DAY, List(24) { 1L }, 24, 7, source))
        assertNull(ExplorerNetworkActivity.window(ExplorerKPeriod.DAY, List(24) { 1L }, 0, 1, source))
        assertEquals("never wraps", Long.MAX_VALUE, ExplorerNetworkActivity.window(ExplorerKPeriod.WEEK, List(7) { Long.MAX_VALUE }, 7, 7, source)!!.total)
    }

    private val hour = 3_600_000L
    private val now = 1_798_545_600_000L + 40 * 60_000L

    private fun month(from: Long, count: Int, skip: Int = -1) = JsonParser.parseString(
        (0 until count).filter { it != skip }.joinToString(",", "[", "]") { """{"timestamp":${from + it * hour},"coinbase":9,"regular":${it + 1}}""" }
    )

    @Test
    fun `two weeks of hours, or nothing`() {
        val newest = now / hour * hour - hour
        val from = newest - 399 * hour
        val counts = ExplorerKStatsParsing.hourlyCounts(listOf(month(from, 200), month(from + 200 * hour, 200)), now)!!
        assertEquals(336, counts.size)
        assertEquals(200L, counts.last())
        assertNull("an hour missing", ExplorerKStatsParsing.hourlyCounts(listOf(month(from, 400, skip = 300)), now))
        assertNull("stale", ExplorerKStatsParsing.hourlyCounts(listOf(month(from, 400)), now + 7 * hour))
        assertNull("not a list", ExplorerKStatsParsing.hourlyCounts(listOf(JsonParser.parseString("{}")), now))
        assertNull(ExplorerKStatsParsing.hourlyCounts(emptyList(), now))
    }

    @Test
    fun `the months to ask for`() {
        assertEquals(listOf("2026-12", "2027-01"), ExplorerKStatsParsing.monthsOfHours(1_798_848_000_000L))
        assertEquals(listOf("2026-12"), ExplorerKStatsParsing.monthsOfHours(1_798_545_600_000L))
    }

    private fun days(last: java.time.LocalDate, count: Int, skip: Int = -1): com.google.gson.JsonElement {
        val kept = (0 until count).filter { it != skip }
        val labels = kept.joinToString(",") { "\"${last.minusDays((count - 1 - it).toLong())}T00:00:00.000Z\"" }
        return JsonParser.parseString("""{"labels":[$labels],"datasets":[{"label":"Coinbase","data":[]},{"label":"Standard","data":[${kept.joinToString(",") { "${it + 1}" }}]}]}""")
    }

    @Test
    fun `Kaspalytics' last two weeks of full days`() {
        val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        // today is still going: left out
        assertEquals((7L..20L).toList(), ExplorerKStatsParsing.lastFullDays(days(today, 21), now))
        assertEquals((8L..21L).toList(), ExplorerKStatsParsing.lastFullDays(days(today.minusDays(1), 21), now))
        assertNull("a day missing", ExplorerKStatsParsing.lastFullDays(days(today, 21, skip = 12), now))
        assertNull("too old", ExplorerKStatsParsing.lastFullDays(days(today.minusDays(3), 21), now))
        assertNull(ExplorerKStatsParsing.lastFullDays(JsonParser.parseString("{}"), now))
    }

    @Test
    fun `7 Days is Kaspalytics', else kaspa stream's`() {
        val hours = List(336) { 1L }
        val both = ExplorerKStatsParsing.networkActivity(5_000L, hours, List(14) { 10L })
        assertEquals(ExplorerNetworkActivity.Source.KASPALYTICS, both.getValue(ExplorerKPeriod.WEEK).source)
        assertEquals(70L, both.getValue(ExplorerKPeriod.WEEK).total)
        assertEquals(24L, both.getValue(ExplorerKPeriod.DAY).total)
        assertEquals(5_000L, both.getValue(ExplorerKPeriod.ALL_TIME).total)
        assertNull(both.getValue(ExplorerKPeriod.ALL_TIME).bars)
        val stream = ExplorerKStatsParsing.networkActivity(null, hours, null)
        assertEquals(ExplorerNetworkActivity.Source.KASPA_STREAM, stream.getValue(ExplorerKPeriod.WEEK).source)
        assertFalse(ExplorerKPeriod.ALL_TIME in stream)
        assertTrue(ExplorerKStatsParsing.networkActivity(null, null, null).isEmpty())
    }
}
