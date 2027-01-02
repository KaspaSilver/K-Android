package com.kachat.app.services

import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.ui.screens.OutgoingBreakdown
import com.kachat.app.util.UtxoMath
import java.math.BigInteger

/**
 * What a transaction counts for in Portfolio when an address is imported (iOS e296b0d8
 * `PortfolioAddressImporter.direction`, `part(of:)`, `wrongSales`, owner 2027-01-01). Every address is
 * lowercased; an input's amount is null where the REST API didn't resolve it.
 */
object PortfolioImportAmounts {

    /** A row already in the portfolio that says the wrong amount: a swap pool's Kaspa as the sale, or the
     *  whole of a send several of the account's addresses paid. */
    data class Correction(
        val txId: String,
        /** The address the row was imported from, lowercased. */
        val address: String,
        val wrongSompi: Long,
        val type: String,
        val amountSompi: Long,
    )

    /**
     * (sent, sompi) for a ledger row of [address], or null for none. An output to one of [ownAddresses]
     * is change, neither the payment nor a sale: a send whose only other outputs went to them is a move,
     * and null. Without this, a send that paid its change to a fresh address recorded that change as the
     * sale: 990 KAS sent, a sell of 9.99 (iOS f5def5c8). Of the rest, the first output is the payment.
     *
     * Not so when somebody else's coins are spent in it too ([isSharedSpend]): a kUSDT swap spends
     * Trestly's pool, whose first output is the whole pool going back to itself, so a swap of 4 KAS went
     * in as a sale of 379,513. There it's what left the account, or what it gained, as the history rows
     * say ([OutgoingBreakdown.ownHistoryAmount]).
     *
     * When several of the account's addresses paid for it (Multi Send), each counts only its own part
     * ([part]): the whole send used to be a sale once for every one imported.
     */
    fun direction(
        inputs: List<Pair<String, Long?>>,
        outputs: List<Pair<String, Long>>,
        address: String,
        ownAddresses: Set<String>,
    ): Pair<Boolean, Long>? {
        val self = address.lowercase()
        val weAreSender = inputs.any { it.first == self }
        var totalToUs = 0L
        var totalToOthers = 0L
        var ownChange = 0L
        var recipientAmount: Long? = null
        for ((to, amount) in outputs) {
            if (to.isEmpty()) continue
            when {
                to == self -> totalToUs = runCatching { Math.addExact(totalToUs, amount) }.getOrNull() ?: return null
                to in ownAddresses -> ownChange = UtxoMath.addingSaturated(ownChange, amount)
                else -> {
                    totalToOthers = runCatching { Math.addExact(totalToOthers, amount) }.getOrNull() ?: return null
                    // the first one: wallets put the payment first and change last, so with change going to an address this
                    // account doesn't know, the smaller output was often the change, taken for the sale (iOS 75f61141, audit
                    // 2026-12-20)
                    if (recipientAmount == null) recipientAmount = amount
                }
            }
        }
        if (!weAreSender) return if (totalToUs > 0) false to totalToUs else null
        if (isSharedSpend(inputs, self, ownAddresses)) {
            val (isOutgoing, whole) = OutgoingBreakdown.ownHistoryAmount(
                thisAddress = self,
                inputs = inputs,
                outputs = outputs,
                feeSompi = fee(inputs, outputs),
                toOthers = totalToOthers,
                ownChange = ownChange,
                isOwnAddress = { it in ownAddresses },
            ) ?: return null
            val amount = part(whole, isOutgoing, self, inputs, outputs, ownAddresses) ?: return null
            return if (amount > 0) isOutgoing to amount else null
        }
        if (totalToOthers <= 0) return null
        val amount = part(recipientAmount ?: totalToOthers, true, self, inputs, outputs, ownAddresses) ?: return null
        return if (amount > 0) true to amount else null
    }

    private fun fee(inputs: List<Pair<String, Long?>>, outputs: List<Pair<String, Long>>): Long? {
        val spent = UtxoMath.saturatedTotal(inputs.map { it.second ?: return null })
        return (spent - UtxoMath.saturatedTotal(outputs.map { it.second })).takeIf { it >= 0 }
    }

    /** True when the transaction spends coins of an address that isn't this one or another of the
     *  account's. An input whose address the API didn't resolve doesn't say so. */
    private fun isSharedSpend(inputs: List<Pair<String, Long?>>, self: String, ownAddresses: Set<String>): Boolean =
        inputs.any { (from, _) -> from.isNotEmpty() && from != self && from !in ownAddresses }

    /**
     * This address's part of [amount], which the whole account paid (or gained): by what each of its
     * addresses put in less what came back to it, so the parts always add up to [amount], whichever are
     * imported and in whatever order. All of it when it's the only one; null when none of it is this
     * address's. An input with no known amount leaves it whole.
     */
    private fun part(
        amount: Long,
        isOutgoing: Boolean,
        self: String,
        inputs: List<Pair<String, Long?>>,
        outputs: List<Pair<String, Long>>,
        ownAddresses: Set<String>,
    ): Long? {
        val spent = HashMap<String, Long>()
        val returned = HashMap<String, Long>()
        for ((from, sompi) in inputs) {
            if (from != self && from !in ownAddresses) continue
            if (sompi == null) return amount
            spent[from] = UtxoMath.addingSaturated(spent[from] ?: 0L, sompi)
        }
        for ((to, sompi) in outputs) {
            if (to != self && to !in ownAddresses) continue
            returned[to] = UtxoMath.addingSaturated(returned[to] ?: 0L, sompi)
        }
        val (gave, got) = if (isOutgoing) spent to returned else returned to spent
        val weights = gave.mapValues { (address, sompi) -> sompi - (got[address] ?: 0L) }.filterValues { it > 0 }
        val mine = weights[self] ?: return null
        if (weights.size == 1) return amount
        val total = weights.values.fold(BigInteger.ZERO) { sum, weight -> sum + BigInteger.valueOf(weight) }
        // in full width: an amount times a weight can pass a Long
        fun share(weight: Long): Long = (BigInteger.valueOf(amount) * BigInteger.valueOf(weight) / total).toLong()
        // what rounding down leaves over goes to one of them, the same one each time
        if (weights.keys.min() != self) return share(mine)
        return (amount - weights.filterKeys { it != self }.values.sumOf { share(it) }).coerceAtLeast(0L)
    }

    /** The amounts older builds may have recorded as the sale for a spend shared with somebody else, or
     *  paid by several of the account's addresses: the first output to somebody else, or the smallest.
     *  Empty for any other transaction. */
    private fun wrongSales(
        inputs: List<Pair<String, Long?>>, outputs: List<Pair<String, Long>>, self: String, ownAddresses: Set<String>,
    ): Set<Long> {
        if (inputs.none { it.first == self }) return emptySet()
        if (inputs.none { it.first in ownAddresses } && !isSharedSpend(inputs, self, ownAddresses)) return emptySet()
        val toOthers = outputs.filter { (to, _) -> to.isNotEmpty() && to != self && to !in ownAddresses }.map { it.second }
        return setOfNotNull(toOthers.firstOrNull(), toOthers.minOrNull())
    }

    /** The sales [rows] of [portfolioId] already hold from [address] (lowercased), and from the account's
     *  other addresses when it's one of [accountAddresses]: by transaction id, then address. */
    fun existingSales(
        rows: List<PortfolioTransactionEntity>, portfolioId: String, address: String, accountAddresses: Set<String>,
    ): Map<String, Map<String, Long>> {
        val sources = if (address in accountAddresses) accountAddresses else setOf(address)
        val sales = HashMap<String, HashMap<String, Long>>()
        for (row in rows) {
            if (row.portfolioId != portfolioId || row.type != "sell") continue
            val txId = row.sourceTxId ?: continue
            val source = row.sourceAddress?.lowercase()?.takeIf { it in sources } ?: continue
            sales.getOrPut(txId) { HashMap() }[source] = row.amountSompi
        }
        return sales
    }

    /** What's wrong with the sales [held] (address to amount) of one transaction, seen while importing
     *  [address]; [ownAddresses] are the account's others. */
    fun corrections(
        txId: String,
        inputs: List<Pair<String, Long?>>,
        outputs: List<Pair<String, Long>>,
        held: Map<String, Long>,
        address: String,
        ownAddresses: Set<String>,
    ): List<Correction> = held.mapNotNull { (source, wrong) ->
        // seen from the address that row came from
        val others = ownAddresses + address - source
        if (wrong !in wrongSales(inputs, outputs, source, others)) return@mapNotNull null
        val right = direction(inputs, outputs, source, others)
        // nothing of it is this address's: a record that counts for nothing
        val type = when (right?.first) { true -> "sell"; false -> "buy"; null -> "transfer" }
        val amount = right?.second ?: wrong
        if (type == "sell" && amount == wrong) null else Correction(txId, source, wrong, type, amount)
    }

    /** The [rows] of [portfolioId] that [corrections] put right, changed: the right amount, at the price the
     *  row already had. One somebody changed since is left as it is. */
    fun corrected(
        rows: List<PortfolioTransactionEntity>, corrections: List<Correction>, portfolioId: String,
    ): List<PortfolioTransactionEntity> {
        if (corrections.isEmpty()) return emptyList()
        val byRow = corrections.associateBy { it.txId to it.address }
        return rows.mapNotNull { row ->
            val fix = byRow[(row.sourceTxId ?: return@mapNotNull null) to (row.sourceAddress?.lowercase() ?: return@mapNotNull null)]
                ?: return@mapNotNull null
            if (row.portfolioId != portfolioId || row.type != "sell" || row.amountSompi != fix.wrongSompi || row.amountSompi <= 0) return@mapNotNull null
            row.copy(
                type = fix.type,
                amountSompi = fix.amountSompi,
                fiatValue = row.fiatValue * (fix.amountSompi.toDouble() / row.amountSompi.toDouble()),
            )
        }
    }
}
