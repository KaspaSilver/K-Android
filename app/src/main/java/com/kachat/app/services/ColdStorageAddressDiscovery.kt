package com.kachat.app.services

import com.kachat.app.util.redactedForLog
import android.util.Log
import com.kachat.app.util.KaspaExtendedPublicKey
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.bitcoinj.crypto.DeterministicKey
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gap-limit scan over a kpub's derived addresses — the Cold Storage analogue of
 * [SpendingAddressDiscovery], but for a watch-only public key rather than a locally-held
 * mnemonic, and returning every discovered address with its live balance rather than just a
 * single boundary index, since the Cold Storage detail screen needs to show the whole
 * used-address history, not just "the current one."
 */
@Singleton
class ColdStorageAddressDiscovery @Inject constructor(
    private val networkService: NetworkService,
    /** .kas, .k and .kaspa - an address holding only a name is still found (iOS 7a5b157). */
    private val nameServices: NameServicesClient,
    private val addressActivity: AddressActivityService,
    private val nodePoolManager: NodePoolManager,
) {
    /** [matched] is set by [discoverAddresses] for an address holding a balance or a KNS domain. */
    data class DiscoveredAddress(
        val index: Int,
        val address: String,
        val balanceSompi: Long,
        val hasHistory: Boolean,
        val matched: Boolean = false,
        /**
         * Whether the balance was actually read, as opposed to defaulted to 0 by a failed
         * lookup. Without this a throttled request - and the scan makes one per address, in a
         * tight loop, against a shared public API - was indistinguishable from a genuinely empty
         * address, so a transient failure overwrote a good balance with zero and then let the
         * row be hidden as "empty".
         */
        val balanceConfirmed: Boolean = true,
    )

    /**
     * Same brief bounded wait as WalletService.readyApi: right after a cold app launch the REST
     * client can still be null for the first moments while the persisted URL loads, and every
     * caller here used to just fail instantly on that null — which on the detail screen read as
     * "this cold wallet has no addresses".
     */
    private suspend fun readyApi(): KaspaRestApi? =
        networkService.kaspaRestApi.value ?: withTimeoutOrNull(10_000) { networkService.kaspaRestApi.filterNotNull().first() }

    /**
     * Live balances for many addresses in ONE round trip (the same batched endpoint iOS's cold
     * storage list uses via getUtxosByAddresses) — this is what lets funded addresses paint fast
     * instead of waiting out a per-index sequential scan. Falls back to a small-chunk concurrent
     * sweep when the configured REST host doesn't implement the batch endpoint; addresses whose
     * lookup failed are simply absent from the result. Returns null when the API is unreachable
     * outright, so callers can tell "could not check" apart from "zero balance".
     */
    suspend fun fetchBalances(
        addresses: List<String>,
        /** Discover's reads (iOS f5def5c8): any address the fallback couldn't read makes the whole
         *  answer null - a funded address read as absent was taken for empty. */
        allOrNothing: Boolean = false,
    ): Map<String, Long>? {
        if (addresses.isEmpty()) return emptyMap()
        val api = readyApi() ?: return null
        return try {
            api.getBalances(BalancesRequest(addresses)).associate { it.address to it.balance }
        } catch (e: Exception) {
            Log.w("ColdStorageAddressDiscovery", "Batched balances unavailable, falling back to per-address sweep", e)
            val out = mutableMapOf<String, Long>()
            var missed = false
            coroutineScope {
                for (chunk in addresses.chunked(8)) {
                    chunk.map { address ->
                        async { address to (try { api.getBalance(address).balance } catch (e: Exception) { null }) }
                    }.awaitAll().forEach { (address, balance) -> if (balance != null) out[address] = balance else missed = true }
                }
            }
            if (out.isEmpty() || (allOrNothing && missed)) null else out
        }
    }

    /**
     * Scan progress: the index being checked, and how many used addresses have been found.
     *
     * The scan is one network call per address until the gap limit is reached, so it can run for
     * a while. Reported so the caller can show what is happening instead of an unmoving spinner.
     */
    data class DiscoveryProgress(val checkingIndex: Int, val foundCount: Int)

    /**
     * @param chain 0 = external/receive, 1 = internal/change (KaChat only ever sources sends/
     * change from chain 0 for cold storage — see [KaspaExtendedPublicKey] doc).
     * @param startIndex first index to scan — the detail screen's refresh paints 0..maxDerivedIndex
     * from a batched balance call first and only gap-scans BEYOND that bound, so a failed lookup
     * here can no longer blank the already-known addresses.
     */
    suspend fun discoverAddresses(
        rootKey: DeterministicKey,
        chain: Int = 0,
        // 20, matching iOS. Five was too shallow for an account whose funded addresses are not
        // contiguous - a six-address gap ended the scan early and the rest were never seen.
        gapLimit: Int = 20,
        startIndex: Int = 0,
        onProgress: ((DiscoveryProgress) -> Unit)? = null,
        /** A balance read failed (iOS f5def5c8): what it covered is left as it was (nothing
         *  matched, so nothing hidden), the sweep stops, and the screen says the scan didn't finish
         *  rather than "nothing found". */
        onBalancesUnavailable: (() -> Unit)? = null,
        /** The account the server's answers are remembered for ([AskedAddresses]). */
        owner: String? = null,
    ): List<DiscoveredAddress> {
        readyApi() ?: return emptyList()
        val results = mutableListOf<DiscoveredAddress>()
        var consecutiveUnused = 0
        var index = startIndex

        // An address is worth surfacing when it HOLDS SOMETHING: a balance, or a KNS domain.
        //
        // This used to count transaction history instead, and to start from the account's stored
        // high-water mark - so a rescan began PAST everything already known and reported nothing.
        //
        // Always from the caller's startIndex (0 for a user-triggered scan), never from a stored
        // mark: the answer CHANGES over time. An address empty last month can hold a balance
        // today, and a scan starting past it would never look again.
        //
        // ## Why this is no longer a per-address gap-limit walk
        //
        // It was: one balance request per address, stop after 20 consecutive empties. That cannot
        // find what it is asked to find. Any run of 20 empty addresses ends the scan, and a
        // funded account can easily have one, so anything past the first gap was unreachable with
        // no way to make it look further. The spending-address scan had the identical bug and was
        // reported for exactly that: a balance at index 291 that discovery would never see.
        //
        // The old comment here argued against batching, and it was right about what it was
        // describing: firing several addresses' history AND balance calls concurrently, with no
        // rate-limit handling, where one failure anywhere aborted the whole scan. This is not
        // that. It is ONE bulk balances request per hundred addresses - the same [fetchBalances]
        // this file already uses for the detail screen - with a paced per-address fallback when
        // that endpoint is unavailable. Fewer requests than the walk, not more.
        // ## Why the whole window goes out at once now
        //
        // The balances were already batched. What made a discover slow was the line under them:
        // KNS was asked about the first two hundred addresses ONE AT A TIME, at roughly a third of
        // a second each. `AddressActivityService` answers "was this ever used" for the whole
        // window in a handful of requests, so balances AND KNS are asked only about the handful
        // the chain says were actually touched. Neither can sit on an address never touched, so
        // the filter loses nothing - and it removes the gap limit, which is what let a balance
        // past a run of empties go unfound.
        val windowIndices = (startIndex until minOf(startIndex + DEEP_SCAN_FLOOR, MAX_SCAN_INDEX)).toList()
        val window = windowIndices.mapNotNull { i ->
            val address = try {
                KaspaExtendedPublicKey.deriveChildAddress(rootKey, chain, i)
            } catch (e: Exception) {
                null
            }
            address?.let { i to it }
        }
        onProgress?.invoke(DiscoveryProgress(checkingIndex = startIndex, foundCount = 0))

        // remembered as Wallet's scan is, or two pull downs used up the server's allowance (iOS 38e3570e, audit 2026-12-28 M12)
        val first = if (window.isEmpty()) AskedAddresses.EverUsed(emptySet(), false) else addressActivity.everUsed(window.map { it.second }, owner)
        if (first != null) {
            // past the floor while its last addresses are used ones, as Wallet's scan (iOS 5.7, audit 2026-12-31)
            val scan = ScanPastFloor.goOn(
                window, first, gapLimit, step = 2 * BATCH_SIZE, max = MAX_SCAN_INDEX,
                derive = { part ->
                    part.mapNotNull { i -> runCatching { KaspaExtendedPublicKey.deriveChildAddress(rootKey, chain, i) }.getOrNull()?.let { i to it } }
                },
                ask = { addressActivity.everUsed(it, owner) },
            )
            val activity = scan.activity
            val everyone = scan.window.map { it.second }
            var touched = scan.window.filter { it.second in activity.used }
            val read: Map<String, Long>? = if (activity.isFromMemory) {
                // "never used" remembered from an earlier look: a node says what has landed since
                val coins = try {
                    nodePoolManager.getUtxosByAddressesFromNodes(everyone)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                coins?.let {
                    val held = com.kachat.app.services.covenants.UtxosByAddress.group(it, everyone)
                    everyone.associateWith { address ->
                        held[address.lowercase()].orEmpty()
                            .fold(0L) { sum, coin -> com.kachat.app.util.UtxoMath.addingSaturated(sum, coin.utxoEntry.amount) }
                    }.also { funded -> touched = scan.window.filter { one -> one.second in activity.used || (funded[one.second] ?: 0L) > 0L } }
                }
            } else if (touched.isEmpty()) emptyMap() else fetchBalances(touched.map { it.second }, allOrNothing = true)
            // Not "nothing funded": with no matches the write-back hides nothing and raises
            // nothing, so what is revealed stays as it was (iOS f5def5c8).
            if (read == null) {
                Log.w("ColdStorageAddressDiscovery", "Discovery: balances unavailable, stopping")
            }
            if (read == null || scan.stoppedEarly) onBalancesUnavailable?.invoke()
            val balances = read ?: emptyMap()
            onProgress?.invoke(DiscoveryProgress(checkingIndex = touched.lastOrNull()?.first ?: startIndex, foundCount = 0))

            // KNS only for touched, unfunded addresses inside the probe depth - typically none,
            // and concurrent, because there is no reason for them to wait on each other.
            val knsCandidates = if (read == null) emptyList() else touched.filter { (i, address) ->
                i < KNS_PROBE_DEPTH && (balances[address] ?: 0L) <= 0L
            }
            val domainOwners = if (knsCandidates.isEmpty()) emptySet() else coroutineScope {
                knsCandidates.map { (_, address) ->
                    async {
                        val owns = nameServices.ownsAnyName(address)
                        if (owns) address else null
                    }
                }.awaitAll().filterNotNull().toSet()
            }

            for ((i, address) in touched) {
                val balance = balances[address] ?: 0L
                if (balance > 0L || address in domainOwners) {
                    results.add(
                        DiscoveredAddress(
                            index = i,
                            address = address,
                            balanceSompi = balance,
                            hasHistory = true,
                            matched = true,
                        )
                    )
                }
            }
            index = startIndex + scan.window.size
        } else {
            // The configured REST host does not serve addresses/active, or could not be reached.
            // Fall back to the batched sweep this replaced - slower, and it still pays for the
            // sequential KNS probes, but a slow answer beats none.
            Log.w("ColdStorageAddressDiscovery", "Bulk activity unavailable, using the batched sweep")
            while (index < MAX_SCAN_INDEX) {
                // Past the floor, stop once nothing has turned up for a long stretch.
                if (index >= DEEP_SCAN_FLOOR && consecutiveUnused >= gapLimit) break

                val batch = (index until minOf(index + BATCH_SIZE, MAX_SCAN_INDEX)).toList()
                onProgress?.invoke(DiscoveryProgress(checkingIndex = index, foundCount = results.size))

                val derived = batch.mapNotNull { i ->
                    val address = try {
                        KaspaExtendedPublicKey.deriveChildAddress(rootKey, chain, i)
                    } catch (e: Exception) {
                        null
                    }
                    address?.let { i to it }
                }
                if (derived.isEmpty()) break

                val balances = fetchBalances(derived.map { it.second }, allOrNothing = true)
                if (balances == null) {
                    // Only batches read so far decide anything; this one and later are unknown.
                    Log.w("ColdStorageAddressDiscovery", "Balances unavailable at $index, stopping scan")
                    onBalancesUnavailable?.invoke()
                    break
                }

                for ((i, address) in derived) {
                    val balance = balances[address] ?: 0L
                    val matches = balance > 0L ||
                        (i < KNS_PROBE_DEPTH && nameServices.ownsAnyName(address))
                    if (matches) {
                        results.add(
                            DiscoveredAddress(
                                index = i,
                                address = address,
                                balanceSompi = balance,
                                hasHistory = false,
                                matched = true,
                            )
                        )
                        consecutiveUnused = 0
                    } else {
                        consecutiveUnused++
                    }
                }
                index += derived.size
            }
        }

        onProgress?.invoke(DiscoveryProgress(checkingIndex = index, foundCount = results.size))
        return results
    }

    /**
     * One specific address's live balance/history, outside the gap-limit scan — used to pull in
     * an index a user manually generated past the scan's own stopping point (see
     * [com.kachat.app.viewmodels.ColdStorageViewModel.generateMoreAddresses]), which
     * [discoverAddresses] alone would never reach on a fresh unused-account rescan.
     */
    suspend fun checkAddress(
        rootKey: DeterministicKey,
        chain: Int,
        index: Int,
        /**
         * Whether to also fetch transaction history. The gap-limit scan passes false: history
         * stopped being part of what makes an address worth surfacing (balance or KNS domain
         * is), so asking for it cost a second REST round trip PER ADDRESS - double the requests
         * iOS makes, which is one UTXO lookup - to fill in a badge that pass 3's background
         * backfill fills in anyway. It also made the scan brittle: a single failed history
         * lookup returned null, which ended the whole scan early.
         */
        probeHistory: Boolean = true,
    ): DiscoveredAddress? {
        val api = readyApi() ?: return null
        val address = try {
            KaspaExtendedPublicKey.deriveChildAddress(rootKey, chain, index)
        } catch (e: Exception) {
            return null
        }
        val hasHistory = if (!probeHistory) false else {
            try {
                api.getTransactions(address, limit = 1).isNotEmpty()
            } catch (e: Exception) {
                Log.w("ColdStorageAddressDiscovery", "Lookup failed for index $index", e)
                return null
            }
        }
        var balanceConfirmed = true
        val balance = try {
            api.getBalance(address).balance
        } catch (e: Exception) {
            Log.w("ColdStorageAddressDiscovery", "Balance lookup failed for index $index", e)
            balanceConfirmed = false
            0L
        }
        return DiscoveredAddress(index, address, balance, hasHistory, balanceConfirmed = balanceConfirmed)
    }

    /** History-only probe for the detail screen's background Used backfill — the balance is
     *  already known from the batched fetch, so this skips the second round trip [checkAddress]
     *  would make. Null means the lookup failed (NOT "unused"). */
    suspend fun hasHistory(address: String): Boolean? {
        val api = readyApi() ?: return null
        return try {
            api.getTransactions(address, limit = 1).isNotEmpty()
        } catch (e: Exception) {
            Log.w("ColdStorageAddressDiscovery", "History probe failed for ${address.redactedForLog()}", e)
            null
        }
    }

    data class AddressTransaction(
        val txId: String,
        val sent: Boolean, // true = this address was a sender on this tx
        val amountSompi: Long, // net amount that left (sent) or arrived (received) — excludes change back to itself
        val blockTimeMillis: Long?,
        /** What this transaction paid the network, when the API resolved every input's amount.
         *  On a received transaction it is what the sender paid (iOS 9839906). */
        val feeSompi: Long? = null,
        /** Everything that left went to the account's own addresses (a quantum source's change
         *  to a fresh quantum address, a compound): "Moved", [amountSompi] what moved (iOS
         *  961fc05a, audit 2026-11-25 L3). */
        val moved: Boolean = false,
        /** What it is in K, told as the Explorer tells it ([historyKind]). */
        val kind: com.kachat.app.services.explorer.ExplorerTxKind? = null,
        /** Every input's address (lowercased, "" when the REST API didn't resolve it) and amount (null
         *  when it didn't), and every output's: Portfolio's import counts from them what left the account
         *  ([PortfolioImportAmounts]). Filled by [getFullTransactionHistoryPaginated] only. */
        val inputs: List<Pair<String, Long?>> = emptyList(),
        val outputs: List<Pair<String, Long>> = emptyList(),
    ) {
        val inputAddresses: List<String> get() = inputs.map { it.first }
    }

    /**
     * Whether a history fetch actually finished, alongside what it got.
     *
     * [complete] false means the request failed after its retries - the list is not the address's
     * real history. Callers rendering a list need this: without it a rate-limited or timed-out
     * request is indistinguishable from an address with no transactions, and "No transactions
     * yet." is a confident lie about someone's money.
     */
    data class HistoryResult(
        val transactions: List<AddressTransaction>,
        val complete: Boolean,
    )

    /**
     * On-chain transaction history for a single address, newest first. Direction/amount aren't
     * fields the REST API returns directly — a tx is only "sent" from [address] if one of its
     * inputs' resolved previous-outpoint address matches (the default `resolve_previous_outpoints`
     * behavior on [KaspaRestApi.getTransactions] already resolves this); the amount then excludes
     * whatever output pays change back to [address] itself, mirroring the same sent-vs-received
     * inference [com.kachat.app.repository.ChatRepository]'s payment sync already relies on.
     */
    suspend fun getTransactionHistoryResult(
        address: String,
        limit: Int = HISTORY_PAGE_SIZE,
        /** The account's own addresses (lowercased), so change to another of them isn't Sent. */
        ownAddresses: Set<String> = emptySet(),
    ): HistoryResult {
        val fetched = networkService.historyPage { it.getTransactions(address, limit = limit) }
            ?: return HistoryResult(emptyList(), complete = false)
        // block rewards the chain never accepted paid nothing: not history
        return HistoryResult(mapHistory(address, fetched.filter { it.belongsInHistory }, ownAddresses), complete = true)
    }

    private fun mapHistory(address: String, transactions: List<TransactionResponse>, ownAddresses: Set<String>): List<AddressTransaction> {
        // One row per transaction id: the list is keyed by it (release audit 2026-11-27 L4).
        return transactions.distinctBy { it.transactionId }
            .filter { tx -> com.kachat.app.util.UtxoMath.restAmountsFit(tx.outputs.map { it.amount }, tx.inputs.map { it.previousOutpointAmount ?: 0L }) }
            .map { tx -> HistoryRows.historyRow(address, tx, ownAddresses) }
            .sortedByDescending { it.blockTimeMillis ?: 0L }
    }

    object HistoryRows {
        /**
         * One history row for [address] (iOS 961fc05a `ColdStorageAddressTransactionHistoryView
         * .transactionRow`): what left the account, not every output to others. Change to another
         * of the account's addresses ([ownAddresses], lowercased) is its own, and a swap also
         * spends a pool's coins (`ownHistoryAmount`). All of it to the account's own addresses is
         * Moved (audit 2026-11-25 L3).
         */
        fun historyRow(address: String, tx: TransactionResponse, ownAddresses: Set<String>): AddressTransaction {
            val self = address.lowercase()
            val sent = tx.inputs.any { it.previousOutpointAddress?.lowercase() == self }
            if (!sent) {
                val received = tx.outputs.filter { it.scriptPublicKeyAddress?.lowercase() == self }.sumOf { it.amount }
                return AddressTransaction(tx.transactionId, false, received, tx.blockTime, tx.feeSompi, kind = tx.historyKind)
            }
            var toOthers = 0L
            var ownChange = 0L
            for (output in tx.outputs) {
                val to = output.scriptPublicKeyAddress?.lowercase() ?: self
                if (to == self) continue
                if (to in ownAddresses) ownChange += output.amount else toOthers += output.amount
            }
            var outgoing = true
            var amount = toOthers
            com.kachat.app.ui.screens.OutgoingBreakdown.ownHistoryAmount(
                thisAddress = self,
                inputs = tx.inputs.map { (it.previousOutpointAddress ?: "") to it.previousOutpointAmount },
                outputs = tx.outputs.map { (it.scriptPublicKeyAddress ?: "") to it.amount },
                feeSompi = tx.feeSompi,
                toOthers = toOthers,
                ownChange = ownChange,
                isOwnAddress = { it in ownAddresses },
            )?.let { (isOutgoing, sompi) ->
                outgoing = isOutgoing
                amount = sompi
            }
            if (outgoing && toOthers == 0L && ownChange > 0L) {
                return AddressTransaction(tx.transactionId, true, ownChange, tx.blockTime, tx.feeSompi, moved = true, kind = tx.historyKind)
            }
            return AddressTransaction(tx.transactionId, outgoing, amount, tx.blockTime, tx.feeSompi, kind = tx.historyKind)
        }
    }

    /**
     * Full paginated transaction history for a single address, oldest first — unlike
     * [getTransactionHistory] (a single page, newest 50, for the Cold Storage display list), this
     * loops [KaspaRestApi.getTransactions]' `offset` until a page returns fewer than [pageSize]
     * rows or [maxTransactions] is hit, for callers that need a complete history rather than a
     * recent-activity list (currently only "Add Kaspa Address" portfolio auto-import). Mirrors
     * iOS's `ChatService.fetchFullTransactionsPaginated`'s loop shape. A history longer than
     * [maxTransactions] isn't called complete (iOS 7d1617b9, audit 2026-12-04 L18).
     */
    suspend fun getFullTransactionHistoryPaginated(
        address: String,
        // Confirmed live against api.kaspa.org that limit=500 works fine in a single call
        // (~0.7s) - cuts a full 500-tx history down to 1 round trip instead of 10 sequential
        // limit=50 ones, without changing anything else about this loop's shape/correctness.
        pageSize: Int = 500,
        maxTransactions: Int = 10_000,
        /** How many are in so far, after each page. */
        onProgress: (Int) -> Unit = {},
    ): HistoryResult {
        val all = mutableListOf<AddressTransaction>()
        // a new transaction landing between two pages moves the last one onto the next (iOS 38e3570e: it went in twice)
        val seen = HashSet<String>()
        // False once a page kept failing after its retries - what was fetched before it is still
        // returned (iOS PortfolioAddressImporter's HistoryFetchResult.complete).
        var complete = true
        var offset = 0

        while (all.size < maxTransactions) {
            // Retried where it is, and waited for as long as the server says (iOS 9eb1c52b); given up on, the partial pages
            // already fetched are what there is.
            val page = networkService.historyPage { it.getTransactions(address, limit = pageSize, offset = offset) }
            if (page == null) {
                Log.w("ColdStorageAddressDiscovery", "Paginated fetch failed for ${address.redactedForLog()} at offset $offset; returning partial history")
                complete = false
                break
            }
            if (page.isEmpty()) break

            // a block reward the chain never accepted paid nothing, nor did a payment it didn't accept (iOS 5.7, audit
            // 2026-12-31): not a ledger row (the page's full count still decides whether there is another page)
            all.addAll(
                page.filter { it.belongsInHistory && it.isAccepted != false && seen.add(it.transactionId) }.filter { tx -> com.kachat.app.util.UtxoMath.restAmountsFit(tx.outputs.map { it.amount }, tx.inputs.map { it.previousOutpointAmount ?: 0L }) }.map { tx ->
                    val sent = tx.inputs.any { it.previousOutpointAddress == address }
                    val amount = if (sent) {
                        tx.outputs.filter { it.scriptPublicKeyAddress != address }.sumOf { it.amount }
                    } else {
                        tx.outputs.filter { it.scriptPublicKeyAddress == address }.sumOf { it.amount }
                    }
                    AddressTransaction(
                        tx.transactionId, sent, amount, tx.blockTime, tx.feeSompi,
                        inputs = tx.inputs.map { it.previousOutpointAddress?.lowercase().orEmpty() to it.previousOutpointAmount },
                        // in the transaction's own order, the payment first (iOS 75f61141)
                        outputs = tx.outputs.withIndex().sortedBy { (at, output) -> output.index ?: at }
                            .map { (_, output) -> (output.scriptPublicKeyAddress?.lowercase().orEmpty()) to output.amount },
                    )
                }
            )

            onProgress(all.size)
            if (page.size < pageSize) break
            offset += pageSize
            // more than this much history: what's here goes in, and it isn't called all of it
            if (all.size >= maxTransactions) complete = false
        }

        return HistoryResult(all.sortedBy { it.blockTimeMillis ?: 0L }, complete)
    }

    data class AddressUtxo(
        val transactionId: String,
        val index: Int,
        val amountSompi: Long,
        val isCoinbase: Boolean
    )

    companion object {
        /** What a user's Discover answers instead of a count when a balance read failed (iOS
         *  f5def5c8): the screen says "Please check your network connection and try again.". */
        const val BALANCES_UNAVAILABLE = -2

        /** One address's history page: the 200 iOS asks for on Manage Addresses, the address
         *  book and Cold Storage (pageSize 200, maxTransactions 200). */
        const val HISTORY_PAGE_SIZE = 200

        // --- Discovery scan bounds. See [discoverAddresses].
        /** Swept whatever the gaps, so a run of empty addresses can never end the scan early. */
        const val DEEP_SCAN_FLOOR = 1000
        /** Hard stop, so the scan always terminates. */
        const val MAX_SCAN_INDEX = 5000
        /** Addresses per bulk balances request. */
        const val BATCH_SIZE = 100
        /** KNS has no bulk endpoint, so domain ownership is only probed this far in. */
        const val KNS_PROBE_DEPTH = 200
    }

    /** Unspent outputs currently sitting at a single address — backs the Cold Storage tx history
     *  screen's "UTXOs" tab. */
    suspend fun getUtxos(address: String): List<AddressUtxo> = try {
        getUtxosOrThrow(address)
    } catch (e: Exception) {
        Log.w("ColdStorageAddressDiscovery", "Failed to fetch UTXOs for ${address.redactedForLog()}", e)
        emptyList()
    }

    /** [getUtxos], but a node that could not be asked throws instead of reading as an empty
     *  address - what a coin list needs to show iOS's "Couldn't load the coins at this address"
     *  rather than "No UTXOs.". */
    suspend fun getUtxosOrThrow(address: String): List<AddressUtxo> {
        val api = networkService.kaspaRestApi.value
            ?: throw IllegalStateException("Not connected to the Kaspa network yet. Try again in a moment.")
        return api.coldUtxosOfAddress(address).map {
            AddressUtxo(it.outpoint.transactionId, it.outpoint.index, it.utxoEntry.amount, it.utxoEntry.isCoinbase)
        }
    }
}
