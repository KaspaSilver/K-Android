package com.kachat.app

import com.google.gson.JsonParser
import com.kachat.app.models.KaPostDraft
import com.kachat.app.services.KaPostScheduledEntry
import com.kachat.app.services.KaPostsHeldPostStore
import com.kachat.app.services.KaPostsScheduledStore
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.SwapOutcomes
import com.kachat.app.services.chess.ChessBotProgress
import com.kachat.app.services.explorer.ExplorerChartPoint
import com.kachat.app.services.explorer.ExplorerKPeriod
import com.kachat.app.services.explorer.ExplorerParsing
import com.kachat.app.services.explorer.ExplorerPriceHistoryCache
import com.kachat.app.services.explorer.ExplorerRoute
import com.kachat.app.services.tokens.TokenWallet
import com.kachat.app.ui.screens.explorer.ExplorerFormat
import com.kachat.app.util.UserFacingError
import com.kachat.app.viewmodels.KaPostsViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** iOS 95e4fc40..0c5a227d (K 5.6) in Posts, usernames, the Explorer, chess and kUSDT, ported to Android. */
class Port56PostsAreaTest {

    // MARK: Explorer

    @Test
    fun `a payload reads as text only when it is UTF-8 and mostly readable`() {
        assertEquals("kchat:1:comm:hello", ExplorerFormat.payloadText("kchat:1:comm:hello".toByteArray().joinToString("") { "%02x".format(it) }))
        assertEquals("line\nnext", ExplorerFormat.payloadText("6c696e650a6e657874"))
        // not UTF-8, odd length, empty, and mostly control bytes
        assertNull(ExplorerFormat.payloadText("ff00ff"))
        assertNull(ExplorerFormat.payloadText("abc"))
        assertNull(ExplorerFormat.payloadText(""))
        assertNull(ExplorerFormat.payloadText("0102030405060708090a41"))
    }

    @Test
    fun `past an hour a time is the full date, 12-hour`() {
        val text = ExplorerFormat.fullDate(java.util.GregorianCalendar(2026, 11, 1, 13, 0).timeInMillis)
        assertEquals("12/01/2026 1:00PM", text)
    }

    @Test
    fun `top addresses keep this network's first thousand, ranked from one, deduped`() {
        val answer = JsonParser.parseString(
            """[{"timestamp": 1765900000000, "ranking": [
                {"rank": 3, "address": "kaspa:c", "amount": 10.9},
                {"rank": 1, "address": "kaspa:a", "amount": 30.0},
                {"rank": 2, "address": "bad", "amount": 20.0},
                {"rank": 4, "address": "kaspa:a", "amount": 5.0},
                {"rank": 5, "address": "kaspa:d", "amount": -1.0}
            ]}]""",
        )
        val list = ExplorerParsing.topAddresses(answer) { it.startsWith("kaspa:") }
        assertEquals(listOf("kaspa:a", "kaspa:c"), list.rows.map { it.address })
        assertEquals(listOf(1, 2), list.rows.map { it.rank })
        assertEquals(listOf(30L, 10L), list.rows.map { it.kas })
        assertEquals(1765900000000L, list.updated)
        // seconds are read as seconds
        val seconds = ExplorerParsing.topAddresses(JsonParser.parseString("""[{"timestamp": 1765900000, "ranking": [{"rank": 1, "address": "kaspa:a", "amount": 1}]}]""")) { true }
        assertEquals(1765900000000L, seconds.updated)
    }

    @Test
    fun `the top addresses route survives saved state`() {
        assertEquals(ExplorerRoute.TopAddresses, ExplorerRoute.decode(ExplorerRoute.TopAddresses.encode()))
    }

    @Test
    fun `price history is fetched once at a time and kept five minutes, an empty answer not kept`() = runBlocking {
        var now = 0L
        val cache = ExplorerPriceHistoryCache { now }
        val fetches = AtomicInteger()
        val points = listOf(ExplorerChartPoint(1L, 2.0))
        val fetch: suspend () -> List<ExplorerChartPoint> = { fetches.incrementAndGet(); delay(50); points }
        val a = async { cache.points(ExplorerKPeriod.MONTH, fetch) }
        val b = async { cache.points(ExplorerKPeriod.MONTH, fetch) }
        assertEquals(points, a.await())
        assertEquals(points, b.await())
        assertEquals(1, fetches.get())
        now = 299_000L
        cache.points(ExplorerKPeriod.MONTH, fetch)
        assertEquals(1, fetches.get())
        now = 301_000L
        cache.points(ExplorerKPeriod.MONTH, fetch)
        assertEquals(2, fetches.get())
        val empty = AtomicInteger()
        cache.points(ExplorerKPeriod.DAY) { empty.incrementAndGet(); emptyList() }
        cache.points(ExplorerKPeriod.DAY) { empty.incrementAndGet(); emptyList() }
        assertEquals(2, empty.get())
    }

    // MARK: kUSDT

    @Test
    fun `a kUSDT trade reads failed only on two looks ten minutes apart`() {
        val (first, since) = SwapOutcomes.trestlyUnspentLook(anyListed = true, firstSeenMs = null, nowMs = 1_000L)
        assertEquals(SwapOutcomes.TransactionOutcome.UNKNOWN, first)
        assertEquals(1_000L, since)
        assertEquals(SwapOutcomes.TransactionOutcome.UNKNOWN, SwapOutcomes.trestlyUnspentLook(true, 1_000L, 1_000L + 599_999L).first)
        assertEquals(SwapOutcomes.TransactionOutcome.NOT_ACCEPTED, SwapOutcomes.trestlyUnspentLook(true, 1_000L, 1_000L + 600_000L).first)
        // nothing listed: unknown, and the first sighting forgotten
        assertEquals(SwapOutcomes.TransactionOutcome.UNKNOWN to null, SwapOutcomes.trestlyUnspentLook(false, 1_000L, 9_999_999L))
        assertTrue(SwapOutcomes.listsAny(listOf("AA:0", "bb:1"), setOf("aa:0")))
        assertTrue(!SwapOutcomes.listsAny(listOf("bb:1"), setOf("aa:0")))
    }

    @Test
    fun `a token history entry this build can't read is kept`() {
        val read = TokenWallet.parseActivity("""[{"id":"x","kind":"sent","units":5,"counterparty":"c","date":7,"pending":false,"holdingId":"chatting"},{"weird":1}]""")
        assertEquals(listOf("x"), read.items.map { it.id })
        assertEquals(1, read.unreadable.size)
        assertTrue(TokenWallet.parseActivity("{}").notAList)
    }

    // MARK: Chess

    @Test
    fun `stamped wins keep the newest 200 and the best`() {
        val best = ChessBotProgress.StampedWin(moves = 3, at = 0L)
        val wins = listOf(best) + (1..250).map { ChessBotProgress.StampedWin(moves = 40, at = it.toLong()) }
        val kept = ChessBotProgress.boundedWins(wins)
        assertEquals(201, kept.size)
        assertTrue(best in kept)
        assertEquals(250L, kept.last().at)
        val few = wins.take(10)
        assertEquals(few, ChessBotProgress.boundedWins(few))
    }

    // MARK: Posts

    @Test
    fun `a held post this build can't read is kept`() {
        val read = KaPostsHeldPostStore.parse("""[{"id":"a","text":"hi","threadSegments":["x"]},{"id":5}]""")
        assertEquals(listOf("a"), read.items.map { it.id })
        assertEquals(listOf("x"), read.items.single().threadSegments)
        assertEquals(1, read.unreadable.size)
    }

    @Test
    fun `a settled scheduled post reads without its signed transaction, a scheduled one doesn't`() {
        val settled = """[{"txId":"a","text":"t","notBeforeMs":1,"createdAtMs":0,"spentOutpoints":[],"status":"submitted"}]"""
        assertEquals(listOf("a"), KaPostsScheduledStore.parseEntries(settled).items.map { it.txId })
        val scheduled = """[{"txId":"b","text":"t","notBeforeMs":1,"createdAtMs":0,"spentOutpoints":[],"status":"scheduled"}]"""
        assertEquals(1, KaPostsScheduledStore.parseEntries(scheduled).unreadable.size)
        assertNotNull(KaPostScheduledEntry("c", "t", 1, 0, emptyList(), RawTransaction(inputs = emptyList(), outputs = emptyList())).transaction)
    }

    @Test
    fun `a tapped mention opens the key signed for the post's only token`() {
        val k1 = "02" + "1".repeat(64)
        val parent = "03" + "2".repeat(64)
        val post = KaPostDraft(text = "hi @alice", timestamp = 0, posterAddress = "kaspa:x", mentionedPubkeys = listOf(k1))
        assertEquals(k1, KaPostsViewModel.keySignedForOnlyMention(post))
        // a reply signs its parent's author too: still one of the author's own
        val reply = post.copy(parentRemoteId = "p", parentPosterPubkey = parent, mentionedPubkeys = listOf(parent, k1))
        assertEquals(k1, KaPostsViewModel.keySignedForOnlyMention(reply))
        // not plain: two tokens, a reply whose parent author isn't known
        assertNull(KaPostsViewModel.keySignedForOnlyMention(post.copy(text = "@alice and @bob")))
        assertNull(KaPostsViewModel.keySignedForOnlyMention(post.copy(parentRemoteId = "p")))
    }

    @Test
    fun `a payment refused for an earlier one still waiting is said plainly`() {
        val text = UserFacingError.earlierPaymentWaiting("transaction input abc is already spent by transaction def in the mempool")
        assertNotNull(text)
        assertTrue(text!!.startsWith("An earlier payment from this address is still waiting"))
        assertNull(UserFacingError.earlierPaymentWaiting("already spent by transaction def"))
    }
}
