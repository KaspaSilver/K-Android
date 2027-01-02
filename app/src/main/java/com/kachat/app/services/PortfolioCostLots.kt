package com.kachat.app.services

import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.models.PortfolioType
import com.kachat.app.models.signedSompi

/**
 * What the Kaspa a portfolio holds cost, oldest first (iOS 7eafb246 `CostLots`, owner 2027-01-01). Kaspa
 * moved to another address of the same seed phrase takes its cost along, and brings it back if it returns.
 */
internal class PortfolioCostLots {
    private class Lot(var sompi: Long, val costPerSompi: Double)

    /** Lots taken from the front, [start] the first with any left. */
    private class Queue {
        val lots = ArrayList<Lot>()
        var start = 0

        fun take(sompi: Long): Pair<List<Lot>, Long> {
            var remaining = maxOf(sompi, 0L)
            val taken = ArrayList<Lot>()
            while (remaining > 0 && start < lots.size) {
                val lot = lots[start]
                val part = minOf(remaining, lot.sompi)
                taken.add(Lot(part, lot.costPerSompi))
                lot.sompi -= part
                remaining -= part
                if (lot.sompi == 0L) start++
            }
            return taken to remaining
        }
    }

    private val held = Queue()
    private val away = Queue()

    private fun cost(lots: List<Lot>): Double = lots.sumOf { it.sompi * it.costPerSompi }

    /** Returns what was added. */
    fun add(sompi: Long, cost: Double): Long {
        if (sompi <= 0) return 0L
        held.lots.add(Lot(sompi, cost / sompi))
        return sompi
    }

    /** Sold: what it had cost, and how much of it no buy on record covers. */
    fun take(sompi: Long): Pair<Double, Long> {
        val (taken, uncovered) = held.take(sompi)
        return cost(taken) to uncovered
    }

    /** Moved to another address of the seed phrase: the cost that goes with it. What no buy covers goes at none. */
    fun moveOut(sompi: Long): Double {
        val (taken, uncovered) = held.take(sompi)
        away.lots.addAll(taken)
        if (uncovered > 0) away.lots.add(Lot(uncovered, 0.0))
        return cost(taken)
    }

    /** The cost everything that came back brought with it, all of it so far. */
    var returnedCost = 0.0
        private set

    /** Came from one: first what had moved out, at what it cost ([returnedCost]), then the rest at what it was
     *  [worth] that day, as nobody here knows what was paid. Returns how much that was. */
    fun moveIn(sompi: Long, worth: Double): Long {
        if (sompi <= 0) return 0L
        val (back, new) = away.take(sompi)
        returnedCost += cost(back)
        // the oldest again, as if it had never left
        held.lots.addAll(held.start, back)
        if (new > 0) held.lots.add(Lot(new, worth / sompi))
        return new
    }

    companion object {
        /** Time order; at the same moment what came in goes before what went out. */
        val countingOrder: Comparator<PortfolioTransactionEntity> =
            compareBy<PortfolioTransactionEntity> { it.timestampMillis }
                .thenBy { -java.lang.Long.signum(it.signedSompi) }

        /** Whether [rows] need [countingOrder]: only a move does. */
        fun needsOrder(rows: List<PortfolioTransactionEntity>): Boolean =
            rows.any { it.type == PortfolioType.TRANSFER_IN || it.type == PortfolioType.TRANSFER_OUT }
    }
}
