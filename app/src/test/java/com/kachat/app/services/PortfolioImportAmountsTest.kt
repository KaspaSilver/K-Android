package com.kachat.app.services

import com.kachat.app.models.PortfolioTransactionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS e296b0d8 (owner 2027-01-01): Import Address counts what left or reached the account, each of several
 *  paying addresses its own part, and puts right what older builds recorded. */
class PortfolioImportAmountsTest {
    private val me = "kaspa:qa"
    private val mine2 = "kaspa:qb"
    private val mine3 = "kaspa:qc"
    private val bob = "kaspa:qbob"
    private val pool = "kaspa:ppool"
    private val kas = 100_000_000L

    private fun direction(inputs: List<Pair<String, Long?>>, outputs: List<Pair<String, Long>>, address: String, account: Set<String>) =
        PortfolioImportAmounts.direction(inputs, outputs, address, account - address)

    // a swap spends the pool's coins too

    private val poolIn = 379_513 * kas
    private val swapInputs = listOf<Pair<String, Long?>>(pool to poolIn, me to 10 * kas)
    private val swapOutputs = listOf(pool to poolIn + 4 * kas, me to 6 * kas)

    @Test
    fun `a swap is what left the account, never the pool's balance`() {
        assertEquals(true to 4 * kas, direction(swapInputs, swapOutputs, me, setOf(me)))
    }

    @Test
    fun `a swap that paid the account is what it gained`() {
        val inputs = listOf<Pair<String, Long?>>(pool to poolIn, me to 1 * kas)
        val outputs = listOf(pool to poolIn - 4 * kas, me to 5 * kas)
        assertEquals(false to 4 * kas, direction(inputs, outputs, me, setOf(me)))
    }

    @Test
    fun `a swap whose own coins have no known amount is no row`() {
        assertNull(direction(listOf(pool to poolIn, me to null), swapOutputs, me, setOf(me)))
    }

    @Test
    fun `an input the server did not resolve is not somebody else's`() {
        assertEquals(true to 3 * kas, direction(listOf("" to null, me to 10 * kas), listOf(bob to 3 * kas, me to 6 * kas), me, setOf(me)))
    }

    // several of the account's addresses paid

    private val account = setOf(me, mine2, mine3)

    @Test
    fun `a send several addresses paid is split between them and adds up`() {
        val inputs = listOf<Pair<String, Long?>>(me to 10L, mine2 to 20L, mine3 to 40L)
        val outputs = listOf(bob to 50L, mine3 to 19L)
        val parts = account.map { direction(inputs, outputs, it, account)!! }
        assertTrue(parts.all { it.first })
        assertEquals(50L, parts.sumOf { it.second })
        // 10, 20 and 21 of 51, rounded down; what is left over goes to the first
        assertEquals(listOf(11L, 19L, 20L), parts.map { it.second })
    }

    @Test
    fun `one that got back more than it put in paid none of it`() {
        val inputs = listOf<Pair<String, Long?>>(me to 30L, mine2 to 5L)
        val outputs = listOf(bob to 20L, mine2 to 14L)
        assertEquals(true to 20L, direction(inputs, outputs, me, account))
        assertNull(direction(inputs, outputs, mine2, account))
    }

    @Test
    fun `parts of a large send do not overflow`() {
        val big = 10_000_000_000L * kas
        val inputs = listOf<Pair<String, Long?>>(me to big, mine2 to big)
        assertEquals(big, direction(inputs, listOf(bob to 2 * big), me, account)!!.second)
    }

    @Test
    fun `a swap several addresses paid is split too`() {
        val inputs = listOf<Pair<String, Long?>>(pool to poolIn, me to 1 * kas, mine2 to 3 * kas)
        val outputs = listOf(pool to poolIn + 4 * kas)
        assertEquals(true to 1 * kas, direction(inputs, outputs, me, account))
        assertEquals(true to 3 * kas, direction(inputs, outputs, mine2, account))
    }

    // rows older builds got wrong

    private fun row(txId: String?, source: String?, sompi: Long, type: String = "sell", portfolio: String = "p", fiat: Double = 100.0) =
        PortfolioTransactionEntity(
            id = "$txId-$source-$type-$portfolio", portfolioId = portfolio, type = type, amountSompi = sompi, fiatValue = fiat,
            timestampMillis = 0L, sourceAddress = source, sourceTxId = txId,
        )

    @Test
    fun `the pool's balance as a sale is corrected at the price the row had`() {
        val wrong = poolIn + 4 * kas
        val rows = listOf(row("t", me, wrong, fiat = (379_517).toDouble()))
        val sales = PortfolioImportAmounts.existingSales(rows, "p", me, setOf(me))
        val fixes = PortfolioImportAmounts.corrections("t", swapInputs, swapOutputs, sales.getValue("t"), me, emptySet())
        assertEquals(listOf(PortfolioImportAmounts.Correction("t", me, wrong, "sell", 4 * kas)), fixes)
        val fixed = PortfolioImportAmounts.corrected(rows, fixes, "p").single()
        assertEquals(4 * kas, fixed.amountSompi)
        assertEquals(4.0, fixed.fiatValue, 1e-9)
    }

    @Test
    fun `a send counted whole for each address is corrected for all of them, whichever is imported`() {
        val inputs = listOf<Pair<String, Long?>>(me to 30L, mine2 to 10L)
        val outputs = listOf(bob to 40L)
        val fixes = PortfolioImportAmounts.corrections("t", inputs, outputs, mapOf(me to 40L, mine2 to 40L), me, account - me)
        assertEquals(setOf(me to 30L, mine2 to 10L), fixes.map { it.address to it.amountSompi }.toSet())
    }

    @Test
    fun `one that paid none of it becomes a record that counts for nothing`() {
        val inputs = listOf<Pair<String, Long?>>(me to 30L, mine2 to 5L)
        val outputs = listOf(bob to 20L, mine2 to 14L)
        val fix = PortfolioImportAmounts.corrections("t", inputs, outputs, mapOf(mine2 to 20L), me, account - me).single()
        assertEquals("transfer", fix.type)
        assertEquals(20L, fix.amountSompi)
    }

    @Test
    fun `an edited row, a right one and an ordinary send are left alone`() {
        // the amount is one somebody typed
        assertTrue(PortfolioImportAmounts.corrections("t", swapInputs, swapOutputs, mapOf(me to 7L), me, emptySet()).isEmpty())
        // right already
        assertTrue(PortfolioImportAmounts.corrections("t", swapInputs, swapOutputs, mapOf(me to 4 * kas), me, emptySet()).isEmpty())
        // only this address paid
        assertTrue(PortfolioImportAmounts.corrections("t", listOf(me to 10L), listOf(bob to 5L, mine2 to 4L), mapOf(me to 4L), me, emptySet()).isEmpty())
        // changed since, another portfolio's, a buy, or typed by hand
        val fix = listOf(PortfolioImportAmounts.Correction("t", me, 50L, "sell", 4L))
        val rows = listOf(row("t", me, 51L), row("t", me, 50L, portfolio = "q"), row("t", me, 50L, type = "buy"), row(null, null, 50L), row("t", bob, 50L))
        assertTrue(PortfolioImportAmounts.corrected(rows, fix, "p").isEmpty())
    }

    @Test
    fun `only the account's own sales are checked`() {
        val rows = listOf(row("t", me, 1L), row("t", mine2, 2L), row("t", bob, 3L), row("u", me, 4L, type = "buy"), row("v", me, 5L, portfolio = "q"))
        assertEquals(mapOf("t" to mapOf(me to 1L, mine2 to 2L)), PortfolioImportAmounts.existingSales(rows, "p", me, account))
        // an address that isn't the account's: only its own
        assertEquals(mapOf("t" to mapOf(bob to 3L)), PortfolioImportAmounts.existingSales(rows, "p", bob, account))
    }
}
