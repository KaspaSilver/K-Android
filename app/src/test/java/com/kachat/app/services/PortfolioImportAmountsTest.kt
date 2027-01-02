package com.kachat.app.services

import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.services.PortfolioImportAmounts.Correction
import com.kachat.app.services.PortfolioImportAmounts.HeldRow
import com.kachat.app.services.PortfolioImportAmounts.Parts
import com.kachat.app.services.PortfolioImportAmounts.Tx
import com.kachat.app.viewmodels.PortfolioViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** iOS 7eafb246 (owner 2027-01-01): a portfolio holds what its addresses hold, to the sompi, and a move to or
 *  from another address of the same seed phrase is a transfer, never a sale. */
class PortfolioImportAmountsTest {
    private val me = "kaspa:qa"
    private val mine2 = "kaspa:qb"
    private val mine3 = "kaspa:qc"
    private val account = setOf(me, mine2, mine3)
    private val cold = setOf("kaspa:qcold1", "kaspa:qcold2")
    private val seeds = listOf(account, cold)
    private val bob = "kaspa:qbob"
    private val pool = "kaspa:ppool"
    private val kas = 100_000_000L

    private fun tx(id: String, inputs: List<Pair<String, Long?>>, outputs: List<Pair<String, Long>>) = Tx(id, 1_000L, inputs, outputs)
    private fun parts(tx: Tx, address: String, followed: Set<String> = setOf(address), own: Set<String> = account) =
        PortfolioImportAmounts.parts(tx, address, followed, own)

    /** A portfolio that imports addresses one after another, as the repository applies a plan. */
    private inner class Ledger(val history: List<Tx>) {
        var rows = listOf<PortfolioTransactionEntity>()
        var fees = listOf<PortfolioFeeRecord>()
        var last: PortfolioImportAmounts.Plan? = null

        fun import(address: String, swaps: Set<String> = emptySet()): PortfolioImportAmounts.Plan {
            val existing = HashMap<String, HashMap<String, Long>>()
            fees.forEach { existing.getOrPut(it.txId) { HashMap() }[it.sourceAddress] = it.amountSompi }
            val plan = PortfolioImportAmounts.plan(
                history.filter { tx -> tx.inputs.any { it.first == address } || tx.outputs.any { it.first == address } },
                address, swaps, existing, PortfolioImportAmounts.followedRows(rows, fees, "p"), seeds,
            )
            val fixed = PortfolioImportAmounts.corrected(rows, plan.corrections, "p").associateBy { it.id }
            rows = rows.map { fixed[it.id] ?: it } + plan.rows.mapIndexed { i, new -> row(new.txId, new.address, new.row.type, new.row.sompi, "${rows.size + i}") }
            fees = PortfolioImportAmounts.correctedFees(fees, plan.feeCorrections, "p") +
                plan.fees.map { PortfolioFeeRecord(it.txId, "p", address, it.sompi, it.timestampMillis) }
            last = plan
            return plan
        }

        val holdings: Long get() = Math.round(PortfolioViewModel.computeSummary(rows, 1.0, fees = PortfolioCurrencies.countedFees(fees, rows)).holdingsKas * kas)
        fun types(address: String) = rows.filter { it.sourceAddress == address }.map { it.type to it.amountSompi }
    }

    private fun row(txId: String?, source: String?, type: String, sompi: Long, id: String = "$txId-$source-$type", portfolio: String = "p", fiat: Double = 100.0) =
        PortfolioTransactionEntity(id = id, portfolioId = portfolio, type = type, amountSompi = sompi, fiatValue = fiat, timestampMillis = 1_000L, sourceAddress = source, sourceTxId = txId)

    // what one transaction did

    private val poolIn = 379_513 * kas
    private val swap = tx("s", listOf(pool to poolIn, me to 10 * kas), listOf(pool to poolIn + 4 * kas, me to 6 * kas))

    @Test
    fun `a swap is what left the account, never the pool's balance`() {
        assertEquals(Parts(traded = -4 * kas), parts(swap, me))
        val paid = tx("s", listOf(pool to poolIn, me to 1 * kas), listOf(pool to poolIn - 4 * kas, me to 5 * kas))
        assertEquals(Parts(traded = 4 * kas), parts(paid, me))
    }

    @Test
    fun `a move to another address of the seed phrase is not a sale`() {
        val move = tx("m", listOf(me to 100L), listOf(mine2 to 60L, me to 30L))
        assertEquals(Parts(moved = -60L), parts(move, me))
        assertEquals(Parts(moved = 60L), parts(move, mine2))
        // both in the portfolio: it never left
        assertEquals(Parts(), parts(move, me, followed = setOf(me, mine2)))
        // Cold Storage is another seed phrase
        assertEquals(Parts(traded = -60L), parts(tx("m", listOf(me to 100L), listOf("kaspa:qcold1" to 60L, me to 30L)), me))
    }

    @Test
    fun `one payment can be part sale, part transfer`() {
        val both = tx("b", listOf(me to 100L), listOf(bob to 50L, mine2 to 40L))
        assertEquals(Parts(traded = -50L, moved = -40L), parts(both, me))
        val ledger = Ledger(listOf(both))
        ledger.import(me)
        assertEquals(listOf("sell" to 50L, "transferOut" to 40L), ledger.types(me))
    }

    @Test
    fun `a send several addresses paid is split, and its fee too`() {
        val send = tx("t", listOf(me to 300L, mine2 to 100L), listOf(bob to 360L))
        assertEquals(30L, PortfolioImportAmounts.feeSompi(send, me))
        assertEquals(10L, PortfolioImportAmounts.feeSompi(send, mine2))
        assertNull(PortfolioImportAmounts.feeSompi(send, bob))
        assertEquals(-270L to -90L, parts(send, me, account).traded to parts(send, mine2, account).traded)
    }

    @Test
    fun `amounts the server did not give`() {
        // everyone who paid is ours as far as it says: what was paid out
        assertEquals(Parts(traded = -5L, moved = -3L), parts(tx("t", listOf(me to null), listOf(bob to 5L, mine2 to 3L, me to 1L)), me))
        // more Kaspa than there is
        assertEquals(Parts(), parts(tx("t", listOf(bob to 1L), listOf(me to Long.MAX_VALUE, me to 1L)), me))
        assertNull(PortfolioImportAmounts.feeSompi(tx("t", listOf(me to 9L, bob to null), listOf(bob to 1L)), me))
    }

    @Test
    fun `a fee too small to go round belongs to nobody, and still leaves with the sale`() {
        val payers = (1..8).map { "kaspa:d$it" to 1L }
        val tiny = tx("t", listOf(me to 1_000_000L, mine2 to 1_000_001L) + payers, listOf(bob to 2_000_001L - 2L))
        assertNull(PortfolioImportAmounts.feeSompi(tiny, me))
        assertTrue(parts(tiny, me).traded < 0)
    }

    // importing

    @Test
    fun `holdings are what the imported addresses hold, whatever was imported first`() {
        val random = Random(7)
        val people = account.toList() + cold + listOf(bob, pool)
        repeat(300) { round ->
            // spending only what an address has, so balances are real
            val coins = people.associateWith { 0L }.toMutableMap()
            val history = ArrayList<Tx>()
            repeat(8) { n ->
                val rich = people.filter { coins.getValue(it) > 100_000 }
                val inputs = if (n < 3 || rich.isEmpty()) listOf("kaspa:miner$n" to 1_000_000L + random.nextLong(1_000_000_000))
                else rich.shuffled(random).take(1 + random.nextInt(3)).map { it to coins.getValue(it) }
                val fee = if (n < 3) 0L else 2_000L + random.nextLong(5_000)
                var left = inputs.sumOf { it.second } - fee
                val outputs = ArrayList<Pair<String, Long>>()
                repeat(3) { i ->
                    val amount = if (i == 2) left else random.nextLong(left + 1)
                    left -= amount
                    outputs += people[random.nextInt(people.size)] to amount
                }
                inputs.forEach { (from, sompi) -> coins[from] = (coins[from] ?: 0L) - sompi }
                outputs.forEach { (to, sompi) -> coins[to] = (coins[to] ?: 0L) + sompi }
                history += tx("r$round-$n", inputs, outputs)
            }
            val ledger = Ledger(history)
            val imported = LinkedHashSet<String>()
            for (address in (account + cold).shuffled(random)) {
                ledger.import(address)
                imported += address
                val rows = ledger.rows.mapNotNull { it.sourceAddress }.toSet()
                // an address with no row has no fee counted either
                if (rows.containsAll(imported)) assertEquals("round $round after $imported", imported.sumOf { coins.getValue(it) }, ledger.holdings)
                // the same again changes nothing
                assertTrue(ledger.import(address).isEmpty)
            }
        }
    }

    @Test
    fun `importing the other end makes both a transfer that counts for nothing`() {
        val move = tx("m", listOf(me to 100L), listOf(mine2 to 90L))
        for (order in listOf(listOf(me, mine2), listOf(mine2, me))) {
            val ledger = Ledger(listOf(move))
            order.forEach { ledger.import(it) }
            assertEquals(setOf("transfer"), ledger.rows.map { it.type }.toSet())
            assertTrue(ledger.last!!.corrections.none { it.isMistake })
        }
    }

    @Test
    fun `a swap already in the portfolio is not sold a second time`() {
        val ledger = Ledger(listOf(swap))
        assertTrue(ledger.import(me, swaps = setOf("s")).rows.isEmpty())
    }

    // rows older builds got wrong

    @Test
    fun `the pool's balance as a sale is corrected at the price the row had`() {
        val ledger = Ledger(listOf(swap))
        ledger.rows = listOf(row("s", me, "sell", poolIn + 4 * kas, fiat = 379_517.0))
        val fix = ledger.import(me).corrections.single()
        assertEquals(Correction("s", me, HeldRow("sell", poolIn + 4 * kas), HeldRow("sell", 4 * kas), isMistake = true), fix)
        assertEquals(4.0, ledger.rows.single().fiatValue, 1e-9)
    }

    @Test
    fun `a move an older build sold is a transfer out`() {
        val ledger = Ledger(listOf(tx("m", listOf(me to 100_000L), listOf(mine2 to 60_000L, me to 39_000L))))
        ledger.rows = listOf(row("m", me, "sell", 60_000L))
        ledger.import(me)
        assertEquals(listOf("transferOut" to 60_000L), ledger.types(me))
    }

    @Test
    fun `a whole fee given to one of several payers becomes its part`() {
        val send = tx("t", listOf(me to 300L, mine2 to 100L), listOf(bob to 360L))
        val ledger = Ledger(listOf(send))
        ledger.rows = listOf(row("t", me, "sell", 270L))
        ledger.fees = listOf(PortfolioFeeRecord("t", "p", me, 40L, 1_000L, fiatValue = 4.0))
        ledger.import(me)
        assertEquals(30L to 3.0, ledger.fees.single().let { it.amountSompi to it.fiatValue })
    }

    @Test
    fun `what somebody edited or deleted stays that way`() {
        val send = tx("t", listOf(me to 90_000_000L), listOf(bob to 50_000_000L, me to 39_000_000L))
        val ledger = Ledger(listOf(send))
        ledger.rows = listOf(row("t", me, "sell", 12_345_678L))
        val plan = ledger.import(me)
        assertTrue(plan.corrections.isEmpty() && plan.rows.isEmpty())
        // changed since, another portfolio's, or typed by hand
        val fix = listOf(Correction("t", me, HeldRow("sell", 50L), HeldRow("sell", 4L), true))
        val rows = listOf(row("t", me, "sell", 51L), row("t", me, "sell", 50L, portfolio = "q"), row("t", me, "buy", 50L), row(null, null, "sell", 50L), row("t", bob, "sell", 50L))
        assertTrue(PortfolioImportAmounts.corrected(rows, fix, "p").isEmpty())
    }

    // what it cost

    @Test
    fun `a move out takes its cost along and brings it back`() {
        fun at(time: Long, type: String, whole: Long, fiat: Double) = row(null, null, type, whole * kas, id = "$time").copy(timestampMillis = time, fiatValue = fiat)
        val bought = at(1, "buy", 100, 10.0)
        val out = at(2, "transferOut", 40, 8.0)
        val away = PortfolioViewModel.computeSummary(listOf(bought, out), 0.1)
        assertEquals(60.0, away.holdingsKas, 1e-9)
        assertEquals(6.0, away.totalInvested, 1e-9)
        assertEquals(0.0, away.totalPL, 1e-9)
        assertEquals(0.1, away.averageBuyPriceUsd!!, 1e-9)
        // 40 come back at what they cost, 10 more at that day's price
        val back = PortfolioViewModel.computeSummary(listOf(bought, out, at(3, "transferIn", 50, 25.0)), 0.1)
        assertEquals(110.0, back.holdingsKas, 1e-9)
        assertEquals(15.0, back.totalInvested, 1e-9)
        // a later sale is matched against the cost that stayed
        val pl = PortfolioViewModel.computeRealizedPLByYear(listOf(bought, out, at(4, "sell", 60, 12.0)), 1970, "USD", java.util.TimeZone.getTimeZone("UTC")).single()
        assertEquals(6.0, pl.costBasis, 1e-9)
        assertEquals(1, pl.sellCount)
        assertEquals(0.0, pl.uncoveredKas, 1e-9)
    }

    @Test
    fun `fees come out of the holdings and the chart, each once`() {
        val rows = listOf(row("t", me, "buy", 10 * kas))
        val fee = PortfolioFeeRecord("f", "p", me, kas, 2_000L)
        val counted = PortfolioCurrencies.countedFees(listOf(fee, fee, fee.copy(sourceAddress = bob), fee.copy(portfolioId = "q")), rows)
        assertEquals(listOf(fee), counted)
        assertEquals(9.0, PortfolioViewModel.computeSummary(rows, 1.0, fees = counted).holdingsKas, 1e-9)
        assertEquals(listOf(10.0, 9.0), PortfolioViewModel.computeValueHistory(rows, listOf(1_500L to 1.0, 2_500L to 1.0), counted).map { it.second })
        // two addresses paid for one transaction: one on the card
        val summary = PortfolioCurrencies.feeSummary(listOf(fee, fee.copy(sourceAddress = mine2)), "p", "usd")
        assertEquals(1 to 2.0, summary.count to summary.totalKas)
    }

    @Test
    fun `a CSV's types`() {
        fun type(text: String) = com.kachat.app.models.PortfolioType.fromCsv(text)
        assertEquals(listOf("buy", "sell", "transferIn", "transferOut"), listOf("Buy", " sell ", "transferIn", "TRANSFEROUT").map(::type))
        // CoinMarketCap's own
        assertEquals(listOf("transfer", "transfer"), listOf("Transfer In", "transfer out").map(::type))
        assertNull(type("staking"))
        assertFalse(com.kachat.app.models.PortfolioType.countsFiat("transferOut"))
    }
}
