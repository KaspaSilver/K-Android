package com.kachat.app.services

import com.kachat.app.util.KaspaSignatureVerifier
import com.kachat.app.util.KaspaSignatureVerifier.SignatureCheck
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnverifiedSenders1c54Test {
    private val day = UnverifiedSenders.RECENT_WINDOW_MS
    private val now = 10L * day

    @Test
    fun `a new row is noted once and shows Checking sender in its own chat only`() {
        val book = UnverifiedSenders.Book()
        assertTrue(book.note("AB", "kaspa:alice", now - 1_000, now))
        assertFalse(book.note("ab", "kaspa:alice", now - 1_000, now))
        val info = book.infoMap()
        assertEquals(UnverifiedSenders.Tag.CHECKING, UnverifiedSenders.tag(info, "ab", "kaspa:alice", now))
        assertNull(UnverifiedSenders.tag(info, "ab", "kaspa:bob", now))
    }

    @Test
    fun `a row over a day old is never noted and its tag goes after a day`() {
        val book = UnverifiedSenders.Book()
        assertFalse(book.note("old", "kaspa:alice", now - day - 1, now))
        book.note("t1", "kaspa:alice", now - 1_000, now)
        assertNull(UnverifiedSenders.tag(book.infoMap(), "t1", "kaspa:alice", now + day))
    }

    @Test
    fun `six unknown answers settle as Sender not verified`() {
        val book = UnverifiedSenders.Book()
        book.note("t1", "kaspa:alice", now, now)
        repeat(5) { book.recordUnknown("t1", now) }
        assertEquals(UnverifiedSenders.RowState.OPEN, book.entries["t1"]!!.state)
        assertEquals(now + 600_000, book.entries["t1"]!!.nextTryAtMs)
        book.recordUnknown("t1", now)
        assertEquals(UnverifiedSenders.Tag.NOT_VERIFIED, UnverifiedSenders.tag(book.infoMap(), "t1", "kaspa:alice", now))
        assertFalse(book.hasRowsToCheck(now))
    }

    @Test
    fun `proven rows lose their tag and are never noted again`() {
        val book = UnverifiedSenders.Book()
        book.note("t1", "kaspa:alice", now, now)
        book.markProven("T1")
        assertTrue(book.entries.isEmpty())
        assertFalse(book.note("t1", "kaspa:alice", now, now))
    }

    @Test
    fun `the open chat's rows go first, newest first, at most the limit`() {
        val book = UnverifiedSenders.Book()
        book.note("a1", "kaspa:a", now - 3_000, now)
        book.note("b1", "kaspa:b", now - 2_000, now)
        book.note("a2", "kaspa:a", now - 1_000, now)
        val batch = book.dueBatch("kaspa:b", limit = 2, nowMs = now).map { it.txId }
        assertEquals(listOf("b1", "a2"), batch)
    }

    @Test
    fun `coming back retries only rows under ten minutes old`() {
        val book = UnverifiedSenders.Book()
        book.note("young", "kaspa:a", now - 60_000, now)
        book.note("older", "kaspa:a", now - 20 * 60_000, now)
        book.recordUnknown("young", now)
        book.recordUnknown("older", now)
        book.retryFreshRowsSoon(now + 1_000)
        assertEquals(listOf("young"), book.dueBatch(null, 10, now + 1_000).map { it.txId })
    }

    @Test
    fun `saved rows read back and an unknown state starts over`() {
        val book = UnverifiedSenders.Book()
        book.note("t1", "kaspa:a", now, now)
        book.settleNotProven("t1")
        val back = UnverifiedSenders.Book.fromJson(book.toJson(), now)
        assertEquals(UnverifiedSenders.RowState.SETTLED, back.entries["t1"]!!.state)
        val odd = UnverifiedSenders.Book.fromJson("""{"t2":{"contact":"kaspa:a","filedAt":$now,"blockTime":0,"attempts":4,"state":2}}""", now)
        assertEquals(UnverifiedSenders.RowState.OPEN, odd.entries["t2"]!!.state)
        assertEquals(0, odd.entries["t2"]!!.attempts)
        assertTrue(UnverifiedSenders.Book.fromJson("not json", now).entries.isEmpty())
    }

    @Test
    fun `the cap keeps the newest rows`() {
        val book = UnverifiedSenders.Book()
        for (i in 0 until UnverifiedSenders.CAP + 60) book.note("t$i", "kaspa:a", now - 100_000 + i, now)
        assertTrue(book.entries.size <= UnverifiedSenders.CAP + 50)
        book.trimToCap()
        assertEquals(UnverifiedSenders.CAP, book.entries.size)
        assertFalse(book.entries.containsKey("t0"))
    }

    @Test
    fun `the worst tag of a note's parts shows`() {
        assertEquals(UnverifiedSenders.Tag.NOT_VERIFIED, UnverifiedSenders.worst(listOf(null, UnverifiedSenders.Tag.CHECKING, UnverifiedSenders.Tag.NOT_VERIFIED)))
        assertNull(UnverifiedSenders.worst(listOf(null, null)))
    }

    private fun verdict(
        scripts: List<String?> = listOf("aa"),
        check: KaspaSignatureVerifier.ReceivedCheck,
        answered: String = "tx",
    ) = runBlocking { UnverifiedSenders.verdict("tx", answered, scripts, "kaspa:alice") { check } }

    @Test
    fun `the verdict is proven only when the contact signed, never forged`() {
        val valid = KaspaSignatureVerifier.ReceivedCheck(SignatureCheck.Valid, "kaspa:alice", setOf("kaspa:alice"))
        assertEquals(UnverifiedSenders.Verdict.PROVEN, verdict(check = valid))
        val others = KaspaSignatureVerifier.ReceivedCheck(SignatureCheck.Valid, "kaspa:eve", setOf("kaspa:eve"))
        assertEquals(UnverifiedSenders.Verdict.NOT_PROVEN, verdict(check = others))
        val invalid = KaspaSignatureVerifier.ReceivedCheck(SignatureCheck.Invalid(0), null)
        assertEquals(UnverifiedSenders.Verdict.UNKNOWN, verdict(check = invalid))
        assertEquals(UnverifiedSenders.Verdict.UNKNOWN, verdict(check = valid, answered = "other"))
        assertEquals(UnverifiedSenders.Verdict.UNKNOWN, verdict(scripts = listOf("aa", ""), check = valid))
        assertEquals(UnverifiedSenders.Verdict.NOT_PROVEN, verdict(scripts = List(41) { "aa" }, check = valid))
    }

    @Test
    fun `only K's own push server names a sender`() {
        val ours = "https://indexer.kachat.app"
        assertTrue(PushServerIdentity.isBuiltIn("indexer.kachat.app/", ours))
        assertTrue(PushServerIdentity.isBuiltIn(" HTTP://Indexer.KaChat.app:443 ", ours))
        assertFalse(PushServerIdentity.isBuiltIn("https://indexer.kachat.app:8443", ours))
        assertFalse(PushServerIdentity.isBuiltIn("https://evil.example", ours))
        assertFalse(PushServerIdentity.isBuiltIn("https://indexer.kachat.app?x=1", ours))
        assertFalse(PushServerIdentity.isBuiltIn("", ours))
    }
}
