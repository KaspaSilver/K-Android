package com.kachat.app.services

import com.kachat.app.models.PortfolioFeeRecord
import com.kachat.app.models.PortfolioTransactionEntity
import com.kachat.app.models.PortfolioType
import com.kachat.app.util.UtxoMath
import java.math.BigInteger
import kotlin.math.abs

/**
 * What an imported address's transactions count for in Portfolio (iOS 7eafb246
 * `PortfolioAddressImporter`, owner 2027-01-01). A portfolio holds what its addresses hold, to the
 * sompi: Kaspa sent anywhere the portfolio doesn't follow has left it, and between two addresses it
 * follows it's a plain transfer that counts for nothing, whichever was imported first. To or from another
 * address of the same seed phrase it's a Transfer Out / In, never a sell or a buy. Every address here is
 * lowercased; an input's address is "" and its amount null where the REST API didn't resolve them.
 */
object PortfolioImportAmounts {

    /** One transaction of the address's history, its outputs in the transaction's own order. */
    data class Tx(
        val id: String,
        val blockTimeMillis: Long?,
        val inputs: List<Pair<String, Long?>>,
        val outputs: List<Pair<String, Long>>,
    )

    /** A row the portfolio has of one address in one transaction. */
    data class HeldRow(val type: String, val sompi: Long) {
        /** As it counts in the holdings: what left is negative, a plain transfer nothing. */
        val signed: Long get() = PortfolioType.signed(type, sompi)

        companion object {
            internal fun traded(sompi: Long) = HeldRow(if (sompi < 0) PortfolioType.SELL else PortfolioType.BUY, abs(sompi))
            internal fun moved(sompi: Long) = HeldRow(if (sompi < 0) PortfolioType.TRANSFER_OUT else PortfolioType.TRANSFER_IN, abs(sompi))
        }
    }

    /** What one transaction did to one address, what left it negative. */
    data class Parts(
        /** Bought or sold: to or from somebody else. */
        val traded: Long = 0L,
        /** To or from another address of its own seed phrase that the portfolio doesn't follow. */
        val moved: Long = 0L,
    )

    /** A row already in the portfolio that says something else now: recorded wrong by an older build, or the
     *  other end of a move between this address and one imported before it. */
    data class Correction(
        val txId: String,
        /** The address the row was imported from. */
        val address: String,
        /** What the row says, and what it should. */
        val held: HeldRow,
        val right: HeldRow,
        /** An older build's mistake. False for a move whose other end was just imported. */
        val isMistake: Boolean,
    )

    /** A fee an older build gave whole to one of several addresses that paid: its own part. */
    data class FeeCorrection(val txId: String, val address: String, val held: Long, val right: Long)

    data class NewRow(val txId: String, val address: String, val row: HeldRow, val timestampMillis: Long)
    data class NewFee(val txId: String, val sompi: Long, val timestampMillis: Long)

    /** What importing an address does to a portfolio. */
    data class Plan(
        val rows: List<NewRow>,
        val fees: List<NewFee>,
        val corrections: List<Correction>,
        val feeCorrections: List<FeeCorrection>,
    ) {
        val isEmpty: Boolean get() = rows.isEmpty() && fees.isEmpty() && corrections.isEmpty() && feeCorrections.isEmpty()
    }

    /** What [portfolioId] already has, by transaction, then address: its rows, none of them with only its fee
     *  recorded. By transaction, so a payment to an address imported before that payment counts as gone until
     *  that address is imported again. */
    fun followedRows(
        rows: List<PortfolioTransactionEntity>, fees: List<PortfolioFeeRecord>, portfolioId: String,
    ): Map<String, Map<String, List<HeldRow>>> {
        val followed = HashMap<String, HashMap<String, MutableList<HeldRow>>>()
        for (fee in fees) {
            if (fee.portfolioId == portfolioId) followed.getOrPut(fee.txId) { HashMap() }.getOrPut(fee.sourceAddress.lowercase()) { mutableListOf() }
        }
        for (row in rows) {
            if (row.portfolioId != portfolioId) continue
            val txId = row.sourceTxId ?: continue
            val source = row.sourceAddress?.lowercase() ?: continue
            followed.getOrPut(txId) { HashMap() }.getOrPut(source) { mutableListOf() }.add(HeldRow(row.type, row.amountSompi))
        }
        return followed
    }

    /**
     * What importing [address] with [history] does.
     *
     * [swapTxIds]: the transactions the portfolio already has as a swap, which aren't bought or sold a second
     * time. [existingFees]: the fees it already has, by transaction, then address. [followedRows]: what it
     * already has ([followedRows]); an address is followed in a transaction when it's in there. [seeds]: the
     * addresses of each seed phrase this account knows, since Kaspa moved between two of one is a transfer.
     */
    fun plan(
        history: List<Tx>,
        address: String,
        swapTxIds: Set<String>,
        existingFees: Map<String, Map<String, Long>>,
        followedRows: Map<String, Map<String, List<HeldRow>>>,
        seeds: List<Set<String>>,
    ): Plan {
        val newRows = ArrayList<NewRow>()
        val newFees = ArrayList<NewFee>()
        val corrections = ArrayList<Correction>()
        val feeCorrections = ArrayList<FeeCorrection>()
        for (tx in history) {
            val held = followedRows[tx.id].orEmpty()
            val followed = held.keys + address
            // Fees first and on their own terms: a message to yourself has no buy or sell in it but it still
            // paid a fee.
            val heldFees = existingFees[tx.id].orEmpty()
            val shares = feeShares(tx)
            if (heldFees[address] == null && tx.blockTimeMillis != null) {
                feeSompi(tx, address)?.let { newFees += NewFee(tx.id, it, tx.blockTimeMillis) }
            }
            // an older build gave the whole fee to one of several who paid it
            for ((source, heldFee) in heldFees) {
                val share = feeSompi(tx, source) ?: continue
                if (share != heldFee && heldFee == shares.values.sum()) feeCorrections += FeeCorrection(tx.id, source, heldFee, share)
            }
            for (source in followed.sorted()) {
                val rows = held[source].orEmpty()
                val own = seeds.firstOrNull { source in it }.orEmpty()
                val right = parts(tx, source, followed, own)
                // what of it has no row yet
                var missingTraded = right.traded
                var missingMoved = right.moved
                var plainTransfer: Long? = null
                if (rows.isEmpty()) {
                    if (source == address) {
                        // From an address this portfolio follows too: its cost is already in here. Recorded,
                        // but as a transfer that changes nothing, so it isn't counted twice.
                        if (right == Parts() && tx.id !in swapTxIds) plainTransfer = received(tx, address)
                    } else if (held[address] != null || parts(tx, source, held.keys, own) != Parts()) {
                        // its row was deleted by hand; else it had nothing of this until this address came in
                        missingTraded = 0L
                        missingMoved = 0L
                    }
                } else if (rows.size == 1 && rows[0].type == PortfolioType.TRANSFER && right.traded == 0L && right.moved != 0L &&
                    abs(right.moved) == rows[0].sompi
                ) {
                    // Marked a transfer by hand, when that was the only kind there was: it says which way now.
                    corrections += Correction(tx.id, source, rows[0], HeldRow.moved(right.moved), isMistake = false)
                    missingMoved = 0L
                } else {
                    val trade = rows.firstOrNull { !PortfolioType.isTransfer(it.type) }
                    val move = rows.firstOrNull { it.type == PortfolioType.TRANSFER_IN || it.type == PortfolioType.TRANSFER_OUT }
                    val before = listOf(parts(tx, source, followed - address, own), parts(tx, source, emptySet(), own))
                    if (trade != null) missingTraded = 0L
                    if (move != null) missingMoved = 0L
                    var changedByHand = false
                    // older builds split a sale between its payers before the fee, and rounded
                    val slack = 1_000L + minOf(shares.values.sum(), 1_000_000L)
                    for (row in listOfNotNull(trade, move)) {
                        val isMove = PortfolioType.isTransfer(row.type)
                        val now = if (isMove) right.moved else right.traded
                        if (row.signed == now) continue
                        // the same but for how an older build rounded it
                        val isRounding = now != 0L && abs(row.signed - now) <= slack
                        // as it was before this address came in, or with the address on its own
                        val wasRight = before.any { row.signed == if (isMove) it.moved else it.traded }
                        // everything that left it or came in, a move or not
                        val isWhole = (listOf(right) + before).any { row.signed == it.traded + it.moved }
                        if (!wasRight && !isWhole && !isRounding && olderEntries(tx, source, seeds).none { abs(row.signed - it) <= slack }) {
                            changedByHand = true
                            continue
                        }
                        val fixed = when {
                            isMove && right.moved != 0L -> HeldRow.moved(right.moved)
                            !isMove && right.traded != 0L -> HeldRow.traded(right.traded)
                            isMove && missingTraded != 0L -> HeldRow.traded(missingTraded).also { missingTraded = 0L }
                            !isMove && missingMoved != 0L -> HeldRow.moved(missingMoved).also { missingMoved = 0L }
                            else -> HeldRow(PortfolioType.TRANSFER, row.sompi)
                        }
                        corrections += Correction(tx.id, source, row, fixed, isMistake = !wasRight && !isRounding)
                    }
                    if (changedByHand) {
                        missingTraded = 0L
                        missingMoved = 0L
                    }
                    // with a transfer that counts for nothing there, only what this address coming in made of it
                    if (rows.any { it.type == PortfolioType.TRANSFER }) {
                        if (held[address] != null || before[0].traded != 0L) missingTraded = 0L
                        if (held[address] != null || before[0].moved != 0L) missingMoved = 0L
                    }
                }
                if (tx.id in swapTxIds) missingTraded = 0L
                // No usable block time means we can't date (and therefore can't price) the row.
                val time = tx.blockTimeMillis ?: continue
                if (missingTraded != 0L) newRows += NewRow(tx.id, source, HeldRow.traded(missingTraded), time)
                if (missingMoved != 0L) newRows += NewRow(tx.id, source, HeldRow.moved(missingMoved), time)
                plainTransfer?.let { newRows += NewRow(tx.id, source, HeldRow(PortfolioType.TRANSFER, it), time) }
            }
        }
        return Plan(newRows, newFees, corrections, feeCorrections)
    }

    /** The [rows] of [portfolioId] that [corrections] change, changed: at the price the row already had. One
     *  somebody changed since is left as it is. */
    fun corrected(
        rows: List<PortfolioTransactionEntity>, corrections: List<Correction>, portfolioId: String,
    ): List<PortfolioTransactionEntity> {
        if (corrections.isEmpty()) return emptyList()
        val fixes = HashMap<Triple<String, String, HeldRow>, HeldRow>()
        for (fix in corrections) fixes.putIfAbsent(Triple(fix.txId, fix.address, fix.held), fix.right)
        return rows.mapNotNull { row ->
            if (row.portfolioId != portfolioId || row.amountSompi <= 0) return@mapNotNull null
            val txId = row.sourceTxId ?: return@mapNotNull null
            val source = row.sourceAddress?.lowercase() ?: return@mapNotNull null
            val right = fixes[Triple(txId, source, HeldRow(row.type, row.amountSompi))] ?: return@mapNotNull null
            row.copy(
                type = right.type,
                amountSompi = right.sompi,
                fiatValue = row.fiatValue * (right.sompi.toDouble() / row.amountSompi.toDouble()),
            )
        }
    }

    /** [fees] with [corrections] made in [portfolioId]'s. */
    fun correctedFees(fees: List<PortfolioFeeRecord>, corrections: List<FeeCorrection>, portfolioId: String): List<PortfolioFeeRecord> {
        val records = fees.toMutableList()
        for (fix in corrections) {
            if (fix.held <= 0) continue
            val at = records.indexOfFirst {
                it.portfolioId == portfolioId && it.txId == fix.txId && it.sourceAddress.lowercase() == fix.address && it.amountSompi == fix.held
            }
            if (at < 0) continue
            val record = records[at]
            records[at] = record.copy(
                amountSompi = fix.right,
                fiatValue = record.fiatValue?.let { it * fix.right.toDouble() / fix.held.toDouble() },
            )
        }
        return records
    }

    /** More Kaspa than there is: a server's nonsense, not a ledger row. */
    private const val MOST_SOMPI = 3_000_000_000_000_000_000L

    /**
     * What [tx] did to [address]: what left it (negative, the network fee not in it) or what it gained, by
     * whether the other side is an address of its own seed phrase ([own]: a transfer, not a sale) or somebody
     * else. [followed] are the addresses the portfolio has in this transaction: Kaspa moved between them never
     * left the portfolio. Kaspa sent anywhere else did, one of the account's own addresses too, and comes back
     * in when that address is imported. So what a portfolio holds is always what its addresses hold, and their
     * fees (owner, 2027-01-01: 4,506 KAS moved to quantum-protected addresses nobody imported stayed in).
     *
     * It's what left, never an output's amount: a kUSDT swap spends Trestly's pool, whose first output is the
     * whole pool going back to itself, and change can go to another address.
     *
     * When several of the followed addresses paid for it (Multi Send), each has its own part: by what it put
     * in less what came back to it, so the parts always add up to the whole.
     */
    fun parts(tx: Tx, address: String, followed: Set<String>, own: Set<String>): Parts {
        val ours = followed + address
        val net = HashMap<String, Long>()
        var inputTotal = 0L
        var outputTotal = 0L
        var toOthers = 0L
        var toOwn = 0L
        // what the seed phrase's other addresses, not followed here, gained of it
        var ownNet = 0L
        var amountsKnown = true
        var othersPaidToo = false
        var isPayer = false
        var wePaid = false
        for ((from, amount) in tx.inputs) {
            if (from.isNotEmpty() && from !in ours) othersPaidToo = true
            if (from.isEmpty() || amount == null) amountsKnown = false
            if (from == address) isPayer = true
            val sompi = amount ?: 0L
            inputTotal = UtxoMath.addingSaturated(inputTotal, sompi)
            if (inputTotal > MOST_SOMPI) return Parts()
            if (from in ours) {
                wePaid = true
                net[from] = (net[from] ?: 0L) - sompi
            } else if (from in own) {
                ownNet -= sompi
            }
        }
        for ((to, sompi) in tx.outputs) {
            outputTotal = UtxoMath.addingSaturated(outputTotal, sompi)
            if (outputTotal > MOST_SOMPI) return Parts()
            if (to in ours) {
                net[to] = (net[to] ?: 0L) + sompi
            } else {
                toOthers += sompi
                if (to in own) {
                    toOwn += sompi
                    ownNet += sompi
                }
            }
        }
        if (wePaid && !othersPaidToo && !amountsKnown) {
            // What was put in isn't all known, but everyone who paid is ours as far as it says: what was paid
            // out, all of it for whoever paid.
            return if (isPayer) Parts(traded = -(toOthers - toOwn), moved = -toOwn) else Parts()
        }
        // each payer's part of the fee is kept apart (PortfolioFeeRecord), not in the sale
        for ((payer, fee) in feeShares(tx)) {
            if (payer in ours) net[payer] = (net[payer] ?: 0L) + fee else if (payer in own) ownNet += fee
        }

        val whole = net.values.sum()
        if (whole == 0L) return Parts()
        val weights = net.filterValues { if (whole < 0) it < 0 else it > 0 }.mapValues { abs(it.value) }
        // none of it is this address's
        val mine = weights[address] ?: return Parts()
        val total = weights.values.fold(BigInteger.ZERO) { sum, weight -> sum + BigInteger.valueOf(weight) }
        val size = abs(whole)
        fun share(weight: Long): Long = (BigInteger.valueOf(size) * BigInteger.valueOf(weight) / total).toLong()
        // what rounding down leaves over goes to one of them, the same one each time
        val part = if (weights.keys.min() == address) size - weights.filterKeys { it != address }.values.sumOf { share(it) } else share(mine)
        // of the whole, what the seed phrase's other addresses took (or gave): theirs first, the rest is a trade
        val movedWhole = minOf(maxOf(if (whole < 0) ownNet else -ownNet, 0L), size)
        val moved = (BigInteger.valueOf(part) * BigInteger.valueOf(movedWhole) / BigInteger.valueOf(size)).toLong()
        val sign = if (whole < 0) -1L else 1L
        return Parts(traded = sign * (part - moved), moved = sign * moved)
    }

    /** Everything [address] was paid in a transaction it paid nothing into. */
    private fun received(tx: Tx, address: String): Long? {
        if (tx.inputs.any { it.first == address }) return null
        return UtxoMath.saturatedTotal(tx.outputs.filter { it.first == address }.map { it.second }).takeIf { it in 1..MOST_SOMPI }
    }

    /** What older builds may have recorded for [address]: everything that left it or came in, a move or not;
     *  the same with all of the account's addresses taken for followed; or the first output to somebody else
     *  or the smallest, the account's own addresses left out or not. */
    private fun olderEntries(tx: Tx, address: String, seeds: List<Set<String>>): Set<Long> {
        val ownAddresses = seeds.flatten().toSet()
        val entries = hashSetOf(parts(tx, address, ownAddresses, emptySet()).traded, parts(tx, address, emptySet(), emptySet()).traded)
        received(tx, address)?.let { return entries.apply { add(it) } }
        for (leftOut in listOf(ownAddresses + address, setOf(address))) {
            val amounts = tx.outputs.filter { (to, _) -> to.isNotEmpty() && to !in leftOut }.map { it.second }
            listOfNotNull(amounts.firstOrNull(), amounts.minOrNull()).mapTo(entries) { -it }
        }
        return entries
    }

    /** The network fee of [tx], everything put in less everything paid out, by who paid for it: each its part by
     *  what it put in, adding up to all of it. Empty unless every input's amount is known (the REST API resolves
     *  them): a missing one would make it a guess. */
    private fun feeShares(tx: Tx): Map<String, Long> {
        val spent = HashMap<String, Long>()
        var total = 0L
        for ((from, amount) in tx.inputs) {
            total = UtxoMath.addingSaturated(total, amount ?: return emptyMap())
            // no fee is anywhere near this: a sum that ran over, or nonsense
            if (total > MOST_SOMPI) return emptyMap()
            spent[from] = (spent[from] ?: 0L) + amount
        }
        val paidOut = UtxoMath.saturatedTotal(tx.outputs.map { it.second })
        if (total <= paidOut) return emptyMap()
        val fee = total - paidOut
        // At least 1 sompi each: its fee is how K knows an address paid for it when it has no row there.
        // The one that put in the most has the rest.
        val most = spent.entries.maxWithOrNull(compareBy<Map.Entry<String, Long>> { it.value }.thenByDescending { it.key })?.key
        if (most == null || fee < spent.size) return emptyMap()
        val shares = HashMap<String, Long>()
        for ((payer, sompi) in spent) {
            if (payer != most) shares[payer] = maxOf(1L, (BigInteger.valueOf(fee) * BigInteger.valueOf(sompi) / BigInteger.valueOf(total)).toLong())
        }
        val rest = fee - shares.values.sum()
        // not enough to go round: no fee of its own, it stays in what left
        if (rest < 1) return emptyMap()
        shares[most] = rest
        return shares
    }

    /** The network fee [address] paid on [tx]: its own part when others paid for it too, so a swap isn't charged
     *  for the pool's. Null when it paid none. */
    fun feeSompi(tx: Tx, address: String): Long? = feeShares(tx)[address]?.takeIf { it > 0 }
}
