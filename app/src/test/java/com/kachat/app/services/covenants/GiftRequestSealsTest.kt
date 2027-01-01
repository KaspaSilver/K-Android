package com.kachat.app.services.covenants

import com.kachat.app.services.TransactionInput
import com.kachat.app.services.TransactionResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 02665da9 (audit 2027-01-01): a request sent again by somebody else isn't a second one. */
class GiftRequestSealsTest {
    private val pot = "kaspatest:pot"
    private val owner = "kaspatest:owner"
    private fun note(c: Char) = "ab" + c.toString().repeat(64)
    private fun ask(id: String, note: Char, at: Long?, accepted: Boolean? = null) = TransactionResponse(
        transactionId = id, inputsOrNull = listOf(TransactionInput("p", 0, pot, 10_000L, "04030e3147aa")), outputs = emptyList(),
        blockTime = at, payload = note(note), isAccepted = accepted,
    )
    private val open: (String, String) -> GiftRequestNote? = { payload, _ -> GiftRequestNote(a = "kaspatest:asker-${payload.last()}", m = "", d = "") }
    private val t = 1_700_000_000_000L

    private class Read(val ids: List<String>, val copies: List<String>, val seals: List<String>)
    private fun read(history: List<TransactionResponse>, from: Long = 0L, sealed: Set<String> = emptySet(), known: Set<String> = emptySet()): Read {
        val copies = ArrayList<String>()
        val seals = ArrayList<String>()
        val found = GiftRequestManager.requestsIn(
            history, setOf(pot), owner, known, emptySet(), onUnopenable = { copies += it },
            from = from, sealsRead = sealed.toHashSet(), onSeal = { seals += it }, open = open,
        )
        return Read(found!!.map { it.id }, copies, seals)
    }

    @Test
    fun `of two with the same note, the first is the one that was asked`() {
        // newest first, as the API lists them
        val read = read(listOf(ask("copy", 'a', t + 9), ask("other", 'b', t + 5), ask("asked", 'a', t)))
        assertEquals(listOf("asked", "other"), read.ids)
        assertEquals(listOf("copy"), read.copies)
        assertEquals(listOf("a".repeat(64) + " asked", "b".repeat(64) + " other"), read.seals)
        // in a later read too
        assertEquals(listOf("again"), read(listOf(ask("again", 'a', t + 20)), sealed = setOf("a".repeat(64))).copies)
    }

    @Test
    fun `a first read of the whole history notes the older ones and lists none of them`() {
        val history = listOf(ask("new", 'c', t + 100), ask("known", 'b', t + 90), ask("old", 'a', t), ask("gone", 'd', t, accepted = false))
        val older = GiftRequestManager.olderSeals(history, known = setOf("known"), before = t + 50, held = emptyList())
        assertEquals(listOf("a".repeat(64) + " old", "b".repeat(64) + " known"), older)
        assertEquals(emptyList<String>(), GiftRequestManager.olderSeals(history, setOf("known"), t + 50, older))
        val read = read(history + ask("copy", 'a', t + 200), from = t + 50, sealed = older.map { GiftRequestSeals.endOf(it) }.toSet(), known = setOf("known"))
        assertEquals(listOf("new"), read.ids)
        assertEquals(listOf("copy"), read.copies)
    }

    @Test
    fun `one not in a block yet is new`() {
        assertEquals(listOf("waiting"), read(listOf(ask("waiting", 'e', null)), from = t).ids)
    }

    @Test
    fun `a push for a copy rings nothing`() {
        val held = listOf(GiftRequestSeals.entry("a".repeat(64), "tx1"))
        assertEquals(GiftRequestSeals.Seen.SAME_REQUEST, GiftRequestSeals.seen(held, note('A'), "TX1"))
        assertEquals(GiftRequestSeals.Seen.COPY, GiftRequestSeals.seen(held, note('a'), "tx2"))
        assertEquals(GiftRequestSeals.Seen.NEW, GiftRequestSeals.seen(held, note('b'), "tx2"))
        // too short to be one
        assertEquals(GiftRequestSeals.Seen.NEW, GiftRequestSeals.seen(held, "aaaa", "tx2"))
    }

    @Test
    fun `they are saved with the account, and nothing saved means the history is still to read`() {
        val saved = GiftRequestManager.Saved(seals = listOf("x y"))
        assertEquals(listOf("x y"), GiftRequestManager.decode(GiftRequestManager.encode(saved)).seals)
        assertEquals(emptyList<String>(), GiftRequestManager.decode(GiftRequestManager.encode(GiftRequestManager.Saved(seals = emptyList()))).seals)
        assertNull(GiftRequestManager.decode(GiftRequestManager.encode(GiftRequestManager.Saved())).seals)
    }
}
