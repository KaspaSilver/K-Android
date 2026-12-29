package com.kachat.app.services

import android.content.Context
import android.util.Log
import com.kachat.app.util.KaspaNetwork
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Has this address ever been used, and when" - for a whole list of addresses at once.
 *
 * Both address scans in the app used to establish that one address at a time, and both were slow
 * and shallow because of it. The balance sweeps were already batched; what actually dominated a
 * discover was KNS, asked about the first two hundred addresses ONE AT A TIME at roughly a third
 * of a second each, which no amount of batching balances touches.
 *
 * `POST addresses/active` removes the reason to walk at all: ask about the whole window in a
 * handful of requests, and only the addresses the chain says were actually touched cost anything
 * further. Neither a balance nor a KNS domain can sit on an address that has never been touched,
 * so it is safe as a pre-filter.
 *
 * Measured against api.kaspa.org while building this: a 1000-address window answers in about
 * 0.65 seconds across four requests.
 */
@Singleton
class AddressActivityService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val networkService: NetworkService,
) {
    companion object {
        private const val TAG = "AddressActivity"

        /**
         * Addresses per request, and how many requests to keep in flight.
         *
         * From measurement, not taste: 250 addresses answer in ~350ms and 300 in ~315ms, but 500
         * in a single body stalls past 25 seconds. The ceiling is real and well under 500.
         *
         * Mainnet since 2026-12-28: 100 at a time, one after another. The server lets a request through on whatever is
         * left of the allowance and then has everything wait until it's made up for, about half a second an address, so
         * two of 250 at once could hold up all of K for four minutes. Testnet's answers too slowly for that (iOS 9eb1c52b).
         */
        fun batchSize(isTestnet: Boolean = KaspaNetwork.isTestnet): Int = if (isTestnet) 250 else 100
        fun concurrency(isTestnet: Boolean = KaspaNetwork.isTestnet): Int = if (isTestnet) 2 else 1

        private fun prefs(context: Context) = context.getSharedPreferences("kachat_asked_addresses", Context.MODE_PRIVATE)

        /** Gone with the account (iOS `removeSpendingData`). */
        fun removeAll(context: Context, owner: String) = prefs(context).edit().remove(owner).apply()
    }

    private val asked = AskedAddresses(
        readSaved = { AskedAddresses.decode(prefs(context).getString(it, null)) },
        writeSaved = { owner, said -> prefs(context).edit().putString(owner, AskedAddresses.encode(said)).apply() },
    )

    /**
     * Which of [addresses] were ever used, asking the server only about ones it hasn't answered for ([AskedAddresses]); null
     * when it couldn't be asked. What a scan asks through, never [lastActivity] on every look. [owner]: the account it's
     * remembered for on the phone, null for only as long as K runs.
     */
    suspend fun everUsed(addresses: List<String>, owner: String?, asksAgain: Boolean = false): AskedAddresses.EverUsed? =
        withContext(Dispatchers.IO) { asked.everUsed(addresses, owner, batchSize() * concurrency(), asksAgain, ::inTurn) }

    /** Mainnet's server refuses an address too many at once: two scans side by side (Wallet's and the other wallets') each lost
     *  part of their answer. One part after another, whoever asks (iOS 38e3570e, audit 2026-12-28 M9). Testnet's is only slow. */
    private val line = kotlinx.coroutines.sync.Mutex()

    private suspend fun inTurn(part: List<String>): Map<String, Long>? =
        if (KaspaNetwork.isTestnet) lastActivity(part) else line.withLock { lastActivity(part) }

    /** On its own client: 45 s on testnet, 20 s on mainnet ([NetworkService.addressActivityApi], iOS 47463893). */
    private suspend fun readyApi(): KaspaRestApi? {
        if (networkService.kaspaRestApi.value == null) {
            withTimeoutOrNull(10_000) { networkService.kaspaRestApi.filterNotNull().first() } ?: return null
        }
        return networkService.addressActivityApi()
    }

    /**
     * The subset of [addresses] the chain has ever seen, mapped to the block time of their last
     * transaction (0 when the server reports activity without a timestamp).
     *
     * Returns null when the configured REST host does not serve the route, or could not be
     * reached. That is deliberately distinct from an empty result: empty means every address is
     * genuinely unused, null means we do not know - which is the caller's signal to fall back
     * rather than report an emptiness it never confirmed. One unreadable batch makes the whole
     * answer null for the same reason: a failed request is not evidence of an unused address, and
     * treating it as one hides real balances.
     */
    suspend fun lastActivity(addresses: List<String>): Map<String, Long>? {
        if (addresses.isEmpty()) return emptyMap()
        val api = readyApi() ?: return null

        val merged = mutableMapOf<String, Long>()
        val batches = addresses.chunked(batchSize())
        // [concurrency] in flight at a time, a group at a time. Simple on purpose: the batch count is
        // small, so a sliding window would be machinery for nothing.
        for (group in batches.chunked(concurrency())) {
            val results = coroutineScope {
                group.map { batch ->
                    async {
                        try {
                            api.getActiveAddresses(ActiveAddressesRequest(batch))
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "Bulk activity lookup unavailable", e)
                            null
                        }
                    }
                }.awaitAll()
            }
            for (rows in results) {
                if (rows == null) return null
                for (row in rows) {
                    if (row.active) merged[row.address] = row.lastTxBlockTime ?: 0L
                }
            }
        }
        return merged
    }
}
