package com.kachat.app.repository

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 38e3570e `paymentHistory` (audit 2026-12-28 M1). */
class PaymentHistoryReadsTest {
    private data class Tx(val id: String, val at: Long)

    private val day = 86_400_000L
    private var chain = (499 downTo 0).map { Tx("t$it", (it + 1) * day) }
    private val asked = ArrayList<Int>()
    private var allowance = Int.MAX_VALUE
    private val reads = PaymentHistoryReads<Tx>({ it.id }, { it.at }, pageSize = 50, maxTransactions = 10_000)

    private fun read(key: String = "a", stopAt: Long = 0L) = runBlocking {
        asked.clear()
        reads.read(key, stopAt) { offset ->
            if (allowance-- <= 0) null else chain.drop(offset).take(50).also { asked += offset }
        }
    }

    @Test fun readWholeAtOnce() {
        val all = read()
        assertTrue(all.complete)
        assertEquals(chain, all.transactions)
    }

    @Test fun cutShortItGoesOnFromThere() {
        allowance = 4
        val first = read()
        assertFalse(first.complete)
        assertEquals(200, first.transactions.size)
        chain = listOf(Tx("new", 501 * day)) + chain
        allowance = 100
        val rest = read()
        assertTrue(rest.complete)
        assertEquals("the front, then on from a page back", listOf(0, 151, 201), asked.take(3))
        assertEquals("nothing twice, nothing missed", chain.toSet(), (first.transactions + rest.transactions).toSet())
        assertEquals(301, rest.transactions.size)
    }

    @Test fun anotherWindowStartsOver() {
        allowance = 2
        read()
        allowance = 100
        assertEquals(500, read(key = "b").transactions.size)
    }

    @Test fun cutShortAtTheFrontKeepsWhatIsHeld() {
        allowance = 4
        read()
        allowance = 0
        assertFalse(read().complete)
        allowance = 100
        assertEquals(300, read().transactions.size)
    }

    @Test fun whatCouldNotBeToldComesAgain() {
        allowance = 2
        val first = read()
        reads.leaveUnsettled("a", first.transactions.take(1))
        allowance = 100
        assertTrue(read().transactions.contains(first.transactions.first()))
    }

    @Test fun stopsAtTheWindow() {
        val some = read(stopAt = 451 * day)
        assertTrue(some.complete)
        assertEquals(100, some.transactions.size)
    }

    @Test fun forgottenItStartsFromTheFirstPage() {
        allowance = 4
        read()
        reads.forget()
        allowance = 100
        assertEquals(500, read().transactions.size)
    }
}
