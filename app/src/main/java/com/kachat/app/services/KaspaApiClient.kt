package com.kachat.app.services

import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

// -------------------------------------------------------------------------
// Data transfer objects (DTOs) — match Kaspa REST API response shapes
// Phase 3 will expand these as needed
// -------------------------------------------------------------------------

data class BalanceResponse(
    val address: String,
    val balance: Long   // in sompi (1 KAS = 100_000_000 sompi)
)

/** Request body for the batched `POST addresses/balances` endpoint. */
data class BalancesRequest(
    val addresses: List<String>
)

/** `GET addresses/{address}/transactions-count`: how many transactions the address has. */
data class TransactionsCountResponse(
    /** Null when the answer carries no count: unknown, never "no history". */
    val total: Int? = null
)

/** Request body for the batched `POST addresses/active` endpoint. */
data class ActiveAddressesRequest(
    val addresses: List<String>
)

/**
 * One row of `POST addresses/active`: whether the chain has ever seen this address, and when it
 * last did. Field names verified live against api.kaspa.org, which returns camelCase here.
 */
data class ActiveAddressResponse(
    val address: String,
    val active: Boolean,
    @SerializedName("lastTxBlockTime") val lastTxBlockTime: Long?
)

// Field names verified live against api.kaspa.org's real response (snake_case) —
// a bare Gson converter (no naming policy) needs explicit @SerializedName for these.
data class TransactionResponse(
    @SerializedName("transaction_id") val transactionId: String,
    // A block reward arrives as `"inputs": null`, and Gson writes that null straight into a
    // non-null List - every `inputs.any{}` then crashed (the address history screens, once
    // d194a38 kept accepted rewards). Held nullable here and read through [inputs], an empty
    // list for a reward, as iOS's `(inputs ?? [])`.
    @SerializedName("inputs") val inputsOrNull: List<TransactionInput>?,
    val outputs: List<TransactionOutput>,
    @SerializedName("block_time") val blockTime: Long?,
    val payload: String?,  // hex-encoded — contains kchat:1:* (or legacy ciph_msg:1:*) for KaChat messages
    // The fields the sighash covers, for the payment sync's signature check (iOS
    // KaspaFullTransactionResponse). Numbers arrive as JSON numbers or strings, so they are read
    // as text and parsed where used (iOS FlexibleUInt64) - one odd value must not fail the page.
    val version: String? = null,
    @SerializedName("subnetwork_id") val subnetworkId: String? = null,
    @SerializedName("lock_time") val lockTime: String? = null,
    val gas: String? = null,
    @SerializedName("accepting_block_time") val acceptingBlockTime: Long? = null,
    @SerializedName("is_accepted") val isAccepted: Boolean? = null,
) {
    /** A block reward: the coinbase subnetwork, and no inputs (iOS
     *  KaspaFullTransactionResponse.isCoinbase). */
    val isCoinbase: Boolean
        get() {
            val subnetwork = subnetworkId?.lowercase()
            if (!subnetwork.isNullOrEmpty()) return subnetwork == COINBASE_SUBNETWORK_ID
            return inputsOrNull.isNullOrEmpty()
        }

    /**
     * Whether an address's history lists it. A block reward counts only once the chain accepted
     * it: every block carries a coinbase paying its miner, but only those the selected chain
     * accepts are ever applied - the rest never paid anything (a live mining address, checked
     * 2026-10-20: 149 of its last 200 coinbases were not accepted). Everything else is listed
     * as before: a payment just sent is briefly unaccepted too, and must still show.
     * Mirrors iOS d194a38.
     */
    val belongsInHistory: Boolean
        get() = !isCoinbase || isAccepted == true

    /** The transaction's inputs; empty for a block reward (see [inputsOrNull]). */
    val inputs: List<TransactionInput>
        get() = inputsOrNull.orEmpty()

    companion object {
        const val COINBASE_SUBNETWORK_ID = "0100000000000000000000000000000000000000"
    }

    /**
     * The fee this transaction paid: inputs minus outputs. Known only when the API resolved
     * every input's amount (`resolve_previous_outpoints`, which the history fetches ask for);
     * null for a coinbase, or when one input's amount is missing. Mirrors iOS 9839906.
     */
    val feeSompi: Long?
        get() {
            if (inputs.isEmpty()) return null
            var totalIn = 0L
            for (input in inputs) {
                val amount = input.previousOutpointAmount ?: return null
                // REST's amounts: a sum that isn't one is no fee at all (iOS audit 2026-11-27 R6)
                totalIn = com.kachat.app.util.UtxoMath.restSumOrNull(totalIn, amount) ?: return null
            }
            val totalOut = com.kachat.app.util.UtxoMath.restTotalOrNull(outputs.map { it.amount }) ?: return null
            return if (totalIn >= totalOut) totalIn - totalOut else null
        }
}

data class TransactionInput(
    @SerializedName("previous_outpoint_hash") val previousOutpointHash: String,
    @SerializedName("previous_outpoint_index") val previousOutpointIndex: Int,
    // Only populated when the request passes resolve_previous_outpoints — the address
    // that owned the spent UTXO, i.e. the real sender of this transaction.
    @SerializedName("previous_outpoint_address") val previousOutpointAddress: String?,
    // Also only with resolve_previous_outpoints - the spent UTXO's amount, which is what makes
    // the fee knowable (inputs minus outputs). See TransactionResponse.feeSompi.
    @SerializedName("previous_outpoint_amount") val previousOutpointAmount: Long?,
    @SerializedName("signature_script") val signatureScript: String,
    // As text, like [TransactionResponse.version] (iOS FlexibleUInt64 / FlexibleUInt8).
    val sequence: String? = null,
    @SerializedName("sig_op_count") val sigOpCount: String? = null,
    /** The covenant of the coin it spends (kUSDT's, its pool's), when there is one (iOS e36493c5). */
    @SerializedName("covenant_id") val covenantId: String? = null,
)

data class TransactionOutput(
    val amount: Long,
    @SerializedName("script_public_key") val scriptPublicKey: String,
    @SerializedName("script_public_key_address") val scriptPublicKeyAddress: String?,
    /** The output's index in its transaction (an unresolved input's spent output is looked up by it). */
    val index: Int? = null,
    /** Version 1 transactions: the output's covenant binding (both null without one) - part of
     *  the v1 signature hash (iOS 5806362). As text, parsed where used. */
    @SerializedName("covenant_authorizing_input") val covenantAuthorizingInput: String? = null,
    @SerializedName("covenant_id") val covenantId: String? = null,
)

/** One row of `/info/hashrate/history`. Only the two fields the chart needs are declared. */
data class HashrateSample(
    val timestamp: Long,
    @SerializedName("hashrate_kh") val hashrateKh: Double
)

/** Only the fields KaPost chain reads need, so an unrelated shape change cannot break them. */
data class TransactionPayloadResponse(
    val payload: String?,
    @SerializedName("block_time") val blockTime: Long?,
)

/** Only whether the REST API has a transaction accepted - see [KaspaRestApi.getTransactionAcceptance]. */
data class TransactionAcceptanceResponse(
    @SerializedName("is_accepted") val isAccepted: Boolean?,
)

data class BlockRewardResponse(
    val blockreward: Double
)

data class HalvingResponse(
    val nextHalvingTimestamp: Long,
    val nextHalvingAmount: Double
)

data class Outpoint(
    val transactionId: String,
    val index: Int
)

data class ScriptPublicKey(
    val scriptPublicKey: String
)

data class UtxoEntry(
    val address: String,
    val outpoint: Outpoint,
    val utxoEntry: UtxoData
)

data class UtxoData(
    val amount: Long,
    val scriptPublicKey: ScriptPublicKey,
    val blockDaaScore: Long,
    val isCoinbase: Boolean,
    /** The covenant this coin is bound to (version-1 transactions), null for a plain coin. A
     *  bound coin can only be spent under its covenant's rules, so no plain send, message or
     *  record picks it (iOS 83806b3d `UTXO.covenantId`). */
    @SerializedName(value = "covenantId", alternate = ["covenant_id"]) val covenantId: String? = null,
    /** Read from the REST API (no node answered), which can't be trusted to say whether a covenant
     *  binds a coin (a kUSDT coin, say): shown in balances, never spent (iOS 7d3fc478, audit
     *  2026-12-07-3 M6). Set only by [markedFromRest]; the REST JSON never carries it. */
    val fromRest: Boolean = false
) {
    /** Spendable in a plain send, message or record: no covenant, and known not to have one
     *  (iOS 7d3fc478 `UTXO.isPlainSpendable`). */
    val isPlainSpendable: Boolean get() = covenantId.isNullOrEmpty() && !fromRest
}

/** These REST-read coins, marked [UtxoData.fromRest] (iOS 7d3fc478 `getUtxosByAddressesViaRest`). */
fun List<UtxoEntry>.markedFromRest(): List<UtxoEntry> = map { it.copy(utxoEntry = it.utxoEntry.copy(fromRest = true)) }

/** Every one of these coins came from the REST API: no node answered the read (iOS 7d3fc478,
 *  audit 2026-12-07-4 L14). False for an empty list. */
fun List<UtxoEntry>.allFromRest(): Boolean = isNotEmpty() && all { it.utxoEntry.fromRest }

// -------------------------------------------------------------------------
// Retrofit interface — Kaspa REST API
// -------------------------------------------------------------------------

interface KaspaRestApi {

    @GET("addresses/{address}/balance")
    suspend fun getBalance(
        @Path("address") address: String
    ): BalanceResponse

    /**
     * Batched balances for many addresses in ONE round trip (api.kaspa.org's
     * `POST /addresses/balances`) — used by the import wizard's chatting-address scanner, which
     * checks 50 derived addresses per pass and must never fan that out into 50 raw requests.
     * Callers fall back to a bounded-concurrency [getBalance] sweep if a given REST host doesn't
     * expose this endpoint.
     */
    @POST("addresses/balances")
    suspend fun getBalances(
        @Body request: BalancesRequest
    ): List<BalanceResponse>

    /**
     * "Has each of these addresses ever been used, and when" - for a whole list at once.
     *
     * This is what makes an address scan fast. Both discovery scans used to establish that one
     * address at a time (and KNS ownership one address at a time on top), which is why a discover
     * took the better part of a minute; asking about the whole window at once means only the
     * handful of addresses the chain has actually seen cost anything further.
     *
     * Measured against api.kaspa.org: 250 addresses answer in about 350ms, 300 in about 315ms,
     * but 500 in a single body stalls past 25 seconds - hence the batch size callers use.
     * Callers fall back to their previous sweep if a given REST host does not expose this.
     */
    @POST("addresses/active")
    suspend fun getActiveAddresses(
        @Body request: ActiveAddressesRequest
    ): List<ActiveAddressResponse>

    /**
     * How many transactions an address has - import's auto-detect asks it of each wallet type's
     * address #0, since a chat identity or an emptied wallet holds no coins (iOS da467165
     * `addressHasHistory`).
     */
    @GET("addresses/{address}/transactions-count")
    suspend fun getTransactionsCount(
        @Path("address") address: String
    ): TransactionsCountResponse

    /**
     * Network hashrate over time. `resolution` is one of 15m/1h/3h/1d/7d; the chart uses 1d
     * because the finer ones return tens of thousands of samples for the full chain history.
     */
    @GET("info/hashrate/history")
    suspend fun getHashrateHistory(
        @Query("resolution") resolution: String = "1d"
    ): List<HashrateSample>

    @GET("addresses/{address}/utxos")
    suspend fun getUtxos(
        @Path("address") address: String
    ): List<UtxoEntry>

    @GET("transactions/{txId}")
    suspend fun getTransaction(
        @Path("txId") txId: String,
        @Query("inputs") inputs: Boolean = true
    ): TransactionResponse

    /** [getTransaction] with each input's spent-UTXO owner resolved, i.e. who actually sent it -
     *  what the indexer leaves blank for a handshake it has not seen accepted yet. */
    @GET("transactions/{txId}")
    suspend fun getTransactionWithInputAddresses(
        @Path("txId") txId: String,
        @Query("inputs") inputs: Boolean = true,
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "light"
    ): TransactionResponse

    /**
     * Just the payload of one transaction. A separate call from [getTransaction] because that
     * one's DTO declares inputs/outputs non-null, so it cannot be asked to skip them - and the
     * KaPost link preview wants nothing but the payload.
     */
    @GET("transactions/{txId}")
    suspend fun getTransactionPayload(
        @Path("txId") txId: String,
        @Query("inputs") inputs: Boolean = false,
        @Query("outputs") outputs: Boolean = false,
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "no"
    ): TransactionPayloadResponse

    /** Whether [txId] is accepted, and nothing else: no inputs, outputs or outpoint resolution
     *  (iOS NodePoolService.isAcceptedViaREST). A 404 means the API has not seen it. */
    @GET("transactions/{txId}")
    suspend fun getTransactionAcceptance(
        @Path("txId") txId: String,
        @Query("inputs") inputs: Boolean = false,
        @Query("outputs") outputs: Boolean = false,
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "no"
    ): TransactionAcceptanceResponse

    /** Current block reward in KAS - it steps down monthly, so it is read, not hardcoded. */
    @GET("info/blockreward")
    suspend fun getBlockReward(): BlockRewardResponse

    /** The next reward step-down and when it lands. Kaspa's emission steps every month, so this
     *  is the next monthly reduction, not a four-year event - usually weeks away. */
    @GET("info/halving")
    suspend fun getHalving(): HalvingResponse

    @GET("addresses/{address}/full-transactions")
    suspend fun getTransactions(
        @Path("address") address: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0,
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "light"
    ): List<TransactionResponse>

    /**
     * One page of [address]'s history as raw rows, newest first - only the fields reading chats
     * back needs, for while the indexer is down (iOS 4f8e14bb `chainTransactions`). Raw so that
     * one odd row costs that row, not the page: see [ChainHistoryReader].
     */
    @GET("addresses/{address}/full-transactions")
    suspend fun getAddressHistoryRows(
        @Path("address") address: String,
        @Query("limit") limit: Int,
        @Query("offset") offset: Int,
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "light",
        @Query("fields") fields: String = "transaction_id,is_accepted,payload,inputs,outputs,block_time",
    ): List<com.google.gson.JsonObject>

    @POST("transactions")
    suspend fun postTransaction(
        @Body transaction: PostTransactionRequest
    ): PostTransactionResponse

    @GET("info/fee-estimate")
    suspend fun getFeeEstimate(): FeeEstimateResponse

    /** One transaction's input-0 owner and output-0 address, for public-chat sender
     *  verification (audit XP-012). Its own lean DTO: every field nullable. */
    @GET("transactions/{txId}")
    suspend fun getTransactionSenderShape(
        @Path("txId") txId: String,
        @Query("inputs") inputs: Boolean = true,
        @Query("outputs") outputs: Boolean = true,
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "light"
    ): SenderShapeTransaction

    /** [getTransactionSenderShape] for many transactions in one round trip. */
    @POST("transactions/search")
    suspend fun searchTransactionSenderShapes(
        @Body request: TransactionSearchRequest,
        @Query("fields") fields: String = "transaction_id,inputs,outputs",
        @Query("resolve_previous_outpoints") resolvePreviousOutpoints: String = "light"
    ): List<SenderShapeTransaction>
}

data class TransactionSearchRequest(
    @SerializedName("transactionIds") val transactionIds: List<String>
)

/** Just what public-chat sender verification reads from a REST transaction (audit XP-012). */
data class SenderShapeTransaction(
    @SerializedName("transaction_id") val transactionId: String?,
    val inputs: List<SenderShapeInput>?,
    val outputs: List<SenderShapeOutput>?,
)

data class SenderShapeInput(
    val index: Int?,
    @SerializedName("previous_outpoint_address") val previousOutpointAddress: String?,
)

data class SenderShapeOutput(
    val index: Int?,
    @SerializedName("script_public_key_address") val scriptPublicKeyAddress: String?,
)

// Real shape confirmed against api.kaspa.org (matches rusty-kaspa's FeerateEstimate JSON):
// {"priorityBucket":{"feerate":100,"estimatedSeconds":...},"normalBuckets":[...],"lowBuckets":[...]}
data class FeeEstimateResponse(
    val priorityBucket: FeeBucket,
    val normalBuckets: List<FeeBucket>,
    val lowBuckets: List<FeeBucket>
)

data class FeeBucket(
    val feerate: Double,
    val estimatedSeconds: Double
)

data class PostTransactionRequest(
    val transaction: RawTransaction
)

data class ScriptPublicKeyWithVersion(
    val scriptPublicKey: String,
    val version: Int = 0
)

data class RawOutputWithVersion(
    val amount: Long,
    val scriptPublicKey: ScriptPublicKeyWithVersion
)

data class RawTransaction(
    val version: Int = 0,
    val inputs: List<RawInput>,
    val outputs: List<RawOutputWithVersion>,
    val lockTime: Long = 0,
    val subnetworkId: String = "0000000000000000000000000000000000000000",
    val gas: Long = 0,
    val payload: String? = null // hex-encoded
)

/**
 * Whether any output pays [address] (by script), e.g. whether a send left change on its change
 * address at all (iOS 9e6d97bf `KaspaRpcTransaction.pays(to:)`). An address with no script (not
 * a Kaspa address) is paid by nothing.
 */
fun RawTransaction.pays(address: String): Boolean {
    val script = try { com.kachat.app.util.KaspaAddress.getScriptPublicKey(address) } catch (_: Exception) { return false }
    return outputs.any { it.scriptPublicKey.scriptPublicKey.equals(script, ignoreCase = true) }
}

data class RawInput(
    val previousOutpoint: Outpoint,
    val signatureScript: String,
    val sequence: Long = 0,
    val sigOpCount: Int = 1
)

data class PostTransactionResponse(
    val transactionId: String
)

// -------------------------------------------------------------------------
// Retrofit interface — Kasia Indexer API (indexer.kasia.wtf)
// Verified against the real indexer response shape and the Kasia web client's
// actual query usage — payments/self-stash/bcast endpoints are out of scope
// for now, only handshake + contextual-message (comm) receive is implemented.
// -------------------------------------------------------------------------

interface KasiaIndexerApi {

    /** The one cheap request a minute that checks whether a down indexer is back ([IndexerHealth]). */
    @GET("metrics")
    suspend fun getMetrics(): retrofit2.Response<okhttp3.ResponseBody>

    /** One step of [probeIndexer]: [path] relative to the indexer's base ("metrics", "stats",
     *  "broadcast-channels"). [probeStep] non-null marks a step a later one stands behind, so the
     *  health record doesn't count its HTTP failure ([INDEXER_PROBE_HEADER], iOS 46bde0ad U1). */
    @GET
    suspend fun probe(
        @retrofit2.http.Url path: String,
        @retrofit2.http.Header(INDEXER_PROBE_HEADER) probeStep: String?,
    ): retrofit2.Response<okhttp3.ResponseBody>

    /** [blockTime], when given, returns only handshakes at or after that block time — the indexer's own cursor param, letting sync fetch just what's new instead of the same recent window every time. */
    @GET("handshakes/by-receiver")
    suspend fun getHandshakesByReceiver(
        @Query("address") address: String,
        @Query("limit") limit: Int = 50,
        @Query("block_time") blockTime: Long? = null
    ): List<HandshakeIndexerResponse>

    /** Handshakes YOU sent (requests you initiated + acceptances of others' requests) — the
     *  restore-parity pass: after a fresh import these prove which conversations were mutual so
     *  they don't resurface as stranger requests (matches iOS's getHandshakesBySender). */
    @GET("handshakes/by-sender")
    suspend fun getHandshakesBySender(
        @Query("address") address: String,
        @Query("limit") limit: Int = 50,
        @Query("block_time") blockTime: Long? = null
    ): List<HandshakeIndexerResponse>

    /**
     * Payments to [address] from [blockTime] on (the indexer reads them forward). Read only as
     * the second source for a node-confirmed received payment: the indexer takes the sender from
     * its own node, which the REST server can't speak for (iOS 5a78d06, IOS-096 / AND-044).
     */
    @GET("payments/by-receiver")
    suspend fun getPaymentsByReceiver(
        @Query("address") address: String,
        @Query("limit") limit: Int = 50,
        @Query("block_time") blockTime: Long = 0
    ): List<PaymentIndexerResponse>

    /**
     * Your own `self_stash` notes by [scope] (hex of the UTF-8 scope, e.g. "saved_handshake").
     * [blockTime] is the page cursor, as on the other endpoints. See MESSAGING.md "Saved-handshake
     * notes" and ContactNoteService.
     */
    @GET("self-stash/by-owner")
    suspend fun getSelfStashByOwner(
        @Query("owner") owner: String,
        @Query("scope") scopeHex: String,
        @Query("limit") limit: Int = 50,
        @Query("block_time") blockTime: Long = 0
    ): List<SelfStashIndexerResponse>

    /**
     * First-contact messages addressed to [tag] - a recipient's inbox tag ([com.kachat.app.util.InboxTag]) -
     * newer than [blockTime]. Same objects as by-sender, with `sender` filled in
     * (NO_HANDSHAKE_MESSAGING.md §5.3).
     */
    @GET("contextual-messages/by-inbox")
    suspend fun getContextualMessagesByInbox(
        @Query("tag") tag: String,
        @Query("limit") limit: Int = 100,
        @Query("block_time") blockTime: Long? = null
    ): List<ContextualMessageIndexerResponse>

    /** The same endpoint, raw, for the support probe: 200 means the indexer files `dm`, 404 that
     *  it does not (§5.3). */
    @GET("contextual-messages/by-inbox")
    suspend fun probeContextualMessagesByInbox(
        @Query("tag") tag: String,
        @Query("limit") limit: Int = 1
    ): retrofit2.Response<okhttp3.ResponseBody>

    /**
     * [aliasHex] is the SENDER's own alias (from their handshake), UTF-8-encoded then hex-encoded.
     * [blockTime], when given, returns only messages at or after that block time (same cursor
     * param as [getHandshakesByReceiver]) — safe even if the boundary item comes back again, since
     * callers already dedup by txId against local storage.
     */
    @GET("contextual-messages/by-sender")
    suspend fun getContextualMessagesBySender(
        @Query("address") address: String,
        @Query("alias") aliasHex: String,
        @Query("limit") limit: Int = 50,
        @Query("block_time") blockTime: Long? = null
    ): List<ContextualMessageIndexerResponse>

    /**
     * [blindedGroupId] is the sender-specific blinded group id (hex-encoded 32 bytes) - callers
     * must query once per known group member, since each member sends under their own blinded id
     * (see GroupCipher's protocol notes). Pass [cursor] from a previous response's last item to
     * resume losslessly (`block_time` alone can collide across items) - omit only for a
     * first-ever sync. See docs/GROUP_CHAT_API.md.
     */
    @GET("group-messages/by-blinded-group-id")
    suspend fun getGroupMessagesByBlindedGroupId(
        @Query("blinded_group_id") blindedGroupId: String,
        @Query("limit") limit: Int = 50,
        @Query("cursor") cursor: String? = null
    ): List<GroupMessageIndexerResponse>

    /**
     * [sender] is the group admin's Kaspa address - `gctl` is always sent as a self-stash tx from
     * the admin's own address. Only meaningful for a group already known locally - see
     * [getGroupControlByRecipient] for first-invite discovery.
     */
    @GET("group-control/by-sender")
    suspend fun getGroupControlBySender(
        @Query("sender") sender: String,
        @Query("limit") limit: Int = 50,
        @Query("cursor") cursor: String? = null
    ): List<GroupControlIndexerResponse>

    /**
     * [recipient] is our own wallet address. Recipient-addressed `gctl` controls carry the
     * recipient's x-only pubkey on-chain, so this discovers "you were added to a group" before
     * the device knows any admin address at all - the fix for first-invite catch-up/push that a
     * global device-fanout fallback used to paper over. See docs/GROUP_CHAT_API.md.
     */
    @GET("group-control/by-recipient")
    suspend fun getGroupControlByRecipient(
        @Query("recipient") recipient: String,
        @Query("limit") limit: Int = 50,
        @Query("cursor") cursor: String? = null
    ): List<GroupControlIndexerResponse>

    /**
     * Everything newer than `sinceBlockTime` across up to 256 blinded group ids, oldest first -
     * GROUP_MESSAGES_INDEXER.md §2, the read behind live group delivery while the app is open
     * (iOS a56fb98). 404/405/501 mean the indexer does not serve it; the caller keeps the block
     * stream then.
     */
    @POST("group-messages/since")
    suspend fun getGroupMessagesSince(@Body body: GroupMessagesSinceBody): GroupMessagesSinceResponse

    /** Control newer than `sinceBlockTime` from any of `senders` (admins) OR addressed to
     *  `recipient`, the union, oldest first (`POST /group-control/since`). */
    @POST("group-control/since")
    suspend fun getGroupControlSince(@Body body: GroupControlSinceBody): GroupControlSinceResponse
}

// Request bodies are camelCase, exactly as iOS encodes them and the indexer reads them.
data class GroupMessagesSinceBody(
    val blindedGroupIds: List<String>,
    val sinceBlockTime: Long,
    val limit: Int = 200,
)

data class GroupControlSinceBody(
    val senders: List<String>,
    val recipient: String,
    val sinceBlockTime: Long,
    val limit: Int = 200,
)

/** Rows in the same shape as `GET /group-messages/by-blinded-group-id`; `latestBlockTime` is the
 *  newest row's time, or the `sinceBlockTime` asked with when there is none. */
data class GroupMessagesSinceResponse(
    val messages: List<GroupMessageIndexerResponse>? = null,
    @SerializedName(value = "latestBlockTime", alternate = ["latest_block_time"])
    val latestBlockTime: Long? = null,
)

data class GroupControlSinceResponse(
    val controls: List<GroupControlIndexerResponse>? = null,
    @SerializedName(value = "latestBlockTime", alternate = ["latest_block_time"])
    val latestBlockTime: Long? = null,
)

data class HandshakeIndexerResponse(
    @SerializedName("tx_id") val txId: String,
    val sender: String,
    val receiver: String,
    @SerializedName("block_time") val blockTime: Long,
    @SerializedName("message_payload") val messagePayload: String
)

/** One `payments/by-receiver` row (iOS `PaymentResponse`). The indexer stores a payment before
 *  resolving its sender and sends `"sender": null` until then, so every field is nullable. */
data class PaymentIndexerResponse(
    @SerializedName("tx_id") val txId: String? = null,
    val sender: String? = null,
    val receiver: String? = null,
    @SerializedName("block_time") val blockTime: Long? = null,
)

data class SelfStashIndexerResponse(
    @SerializedName("tx_id") val txId: String,
    val owner: String? = null,
    val scope: String? = null,
    @SerializedName("block_time") val blockTime: Long? = null,
    @SerializedName("stashed_data") val stashedData: String? = null
)

data class ContextualMessageIndexerResponse(
    @SerializedName("tx_id") val txId: String,
    val sender: String,
    val alias: String? = null,
    @SerializedName("block_time") val blockTime: Long,
    @SerializedName("message_payload") val messagePayload: String
)

data class GroupMessageIndexerResponse(
    @SerializedName("tx_id") val txId: String,
    val sender: String? = null,
    @SerializedName("blinded_group_id") val blindedGroupId: String,
    @SerializedName("block_time") val blockTime: Long,
    // Opaque lossless pagination cursor - block_time alone can collide across items, so catch-up
    // sync should persist and resume from this instead. Optional for source compatibility with an
    // older indexer that doesn't send it yet. See docs/GROUP_CHAT_API.md.
    val cursor: String? = null,
    @SerializedName("message_payload") val messagePayload: String
)

data class GroupControlIndexerResponse(
    @SerializedName("tx_id") val txId: String,
    val sender: String,
    // Present for recipient-addressed controls (GET /group-control/by-recipient); null for legacy
    // unaddressed ones. See docs/GROUP_CHAT_API.md.
    val recipient: String? = null,
    @SerializedName("block_time") val blockTime: Long,
    // Opaque lossless pagination cursor - see GroupMessageIndexerResponse.cursor.
    val cursor: String? = null,
    @SerializedName("message_payload") val messagePayload: String
)

// The KNS (.kas) API client is gone: K reads no other Kaspa name service since 2026-11-23
// (iOS 518fdc8c, .kachat only).
