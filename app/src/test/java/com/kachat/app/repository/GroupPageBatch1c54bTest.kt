package com.kachat.app.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68 `GroupStore.performBatch`: a page of group messages stored in one write at its end. */
class GroupPageBatch1c54bTest {

    private class Recorder {
        val writes = ArrayList<Pair<List<GroupPageBatch.Claim>, List<String>>>()
        var answer: (List<String>) -> List<Boolean> = { rows -> rows.map { true } }
    }

    private fun batch(recorder: Recorder, errors: MutableList<Throwable> = ArrayList()) =
        GroupPageBatch<String>(
            write = { claims, rows -> recorder.writes += claims to rows; recorder.answer(rows) },
            onFollowUpError = { errors += it },
        )

    @Test
    fun `a whole page goes in one write, then each follow-up in arrival order`() = runBlocking {
        val recorder = Recorder()
        val page = batch(recorder)
        val order = ArrayList<String>()
        for (tx in listOf("a", "b", "c")) {
            assertTrue(page.claim("w", "g|s|1|$tx", "g", tx, 1L))
            page.collect(tx) { inserted -> order += "$tx:$inserted" }
        }
        assertTrue(order.isEmpty())
        page.flush()
        assertEquals(1, recorder.writes.size)
        assertEquals(listOf("a", "b", "c"), recorder.writes[0].second)
        assertEquals(3, recorder.writes[0].first.size)
        assertEquals(listOf("a:true", "b:true", "c:true"), order)
    }

    @Test
    fun `a row the write didn't store is told so`() = runBlocking {
        val recorder = Recorder().apply { answer = { rows -> rows.map { it != "dup" } } }
        val page = batch(recorder)
        val seen = HashMap<String, Boolean>()
        page.collect("new") { seen["new"] = it }
        page.collect("dup") { seen["dup"] = it }
        page.flush()
        assertEquals(mapOf("new" to true, "dup" to false), seen)
    }

    @Test
    fun `a replay inside the same page is caught before anything is written`() {
        val page = batch(Recorder())
        assertTrue(page.claim("w", "g|s|1|m", "g", "tx1", 1L))
        assertEquals("tx1", page.claimedTxId("w", "g|s|1|m"))
        assertTrue(page.claim("w", "g|s|1|m", "g", "tx1", 1L))
        assertFalse(page.claim("w", "g|s|1|m", "g", "tx2", 2L))
        assertNull(page.claimedTxId("other", "g|s|1|m"))
    }

    @Test
    fun `an empty page writes nothing, and a flushed page starts empty`() = runBlocking {
        val recorder = Recorder()
        val page = batch(recorder)
        page.flush()
        assertTrue(recorder.writes.isEmpty())
        page.claim("w", "k", "g", "tx", 1L)
        page.collect("row") {}
        page.flush()
        assertTrue(page.isEmpty)
        assertNull(page.claimedTxId("w", "k"))
        page.flush()
        assertEquals(1, recorder.writes.size)
    }

    @Test
    fun `one follow-up failing doesn't stop the others`() = runBlocking {
        val errors = ArrayList<Throwable>()
        val page = batch(Recorder(), errors)
        var ran = false
        page.collect("a") { throw IllegalStateException("banner failed") }
        page.collect("b") { ran = true }
        page.flush()
        assertTrue(ran)
        assertEquals(1, errors.size)
    }

    @Test
    fun `a claim another transaction took first is a lost one`() {
        val claims = listOf(
            GroupPageBatch.Claim("w", "g|s|1|a", "g", "tx-a", 1L),
            GroupPageBatch.Claim("w", "g|s|1|b", "g", "tx-b", 1L),
        )
        assertEquals(setOf("w|g|s|1|b"), GroupPageBatch.lostClaimKeys(claims, held = setOf(0)))
        assertTrue(GroupPageBatch.lostClaimKeys(claims, held = setOf(0, 1)).isEmpty())
    }
}
