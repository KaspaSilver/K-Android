package com.kachat.app.services

import com.kachat.app.R
import com.kachat.app.models.SwapTransaction

/**
 * The decisions behind Swap's failure handling (iOS 1c54aa68 `SwapService`, audits 2026-12-10-5 L6/M11 and
 * 2026-12-10-6 MO1/R7), kept pure so each rule is tested on its own. [SwapService] does the reads and the writes.
 *
 * The money rule: a ChangeNOW deposit or a kUSDT trade is "not sent" only while a node still lists every coin it
 * spent as unspent; a REST-only read, unknown coins or no answer leave it unknown, and an unknown one is never
 * offered again nor marked failed.
 */
object SwapOutcomes {
    /** What the network says of a transaction (iOS `TransactionOutcome`). */
    enum class TransactionOutcome { ACCEPTED, NOT_ACCEPTED, UNKNOWN }

    /**
     * The REST API's word on a transaction, with the mempool's (iOS `transactionOutcome`): accepted; known not
     * accepted (the REST API doesn't have it or says not accepted, and no node's mempool holds it); or unknown.
     * [status]: the HTTP status, null for no answer. [readable]: a 200's body was a JSON object. [accepted]: its
     * `is_accepted` was true. [mempoolHolds]: asked only when needed; null (no node could say) is unknown.
     * "Not accepted" here alone never decides a resend: see [proven].
     */
    suspend fun transactionOutcome(
        status: Int?,
        readable: Boolean,
        accepted: Boolean,
        mempoolHolds: suspend () -> Boolean?,
    ): TransactionOutcome {
        when (status) {
            200 -> {
                if (!readable) return TransactionOutcome.UNKNOWN
                if (accepted) return TransactionOutcome.ACCEPTED
            }
            404 -> Unit
            else -> return TransactionOutcome.UNKNOWN
        }
        // not accepted per the REST API: only "not accepted" if no node still holds it
        return when (mempoolHolds()) {
            false -> TransactionOutcome.NOT_ACCEPTED
            else -> TransactionOutcome.UNKNOWN
        }
    }

    /**
     * [outcome], where "not accepted" also needs a node (never the REST API alone) to list every coin the
     * transaction spent as still unspent: a transaction that landed spent them all (iOS `provenOutcome`, audit
     * 2026-12-10-6 MO1). Unknown coins or address, or a list no node gave, stay unknown.
     */
    suspend fun proven(
        outcome: TransactionOutcome,
        spent: List<String>?,
        address: String?,
        nodeListsUnspent: suspend (outpoints: List<String>, address: String) -> Boolean?,
    ): TransactionOutcome {
        if (outcome != TransactionOutcome.NOT_ACCEPTED) return outcome
        if (spent.isNullOrEmpty() || address.isNullOrEmpty()) return TransactionOutcome.UNKNOWN
        return if (nodeListsUnspent(spent, address) == true) TransactionOutcome.NOT_ACCEPTED else TransactionOutcome.UNKNOWN
    }

    /** Whether [listed] (a node's coins at the address, "txid:index"; null when only REST answered or nothing did)
     *  holds every one of [outpoints] (iOS `nodeListsUnspent`). Null: no node's word. */
    fun listsEvery(outpoints: List<String>, listed: Set<String>?): Boolean? {
        if (outpoints.isEmpty() || listed == null) return null
        val lower = listed.mapTo(HashSet()) { it.lowercase() }
        return outpoints.all { it.lowercase() in lower }
    }

    /** Whether [listed] (a node's coins at the address, "txid:index") holds any of [outpoints] (iOS 47463893). */
    fun listsAny(outpoints: List<String>, listed: Set<String>): Boolean {
        val lower = listed.mapTo(HashSet()) { it.lowercase() }
        return outpoints.any { it.lowercase() in lower }
    }

    /** How long a kUSDT trade's inputs must stay unspent at its address before it reads Failed (iOS 47463893). */
    const val TRESTLY_UNSPENT_LOOKS_APART_MS = 10 * 60_000L

    /**
     * One look at a kUSDT trade the network doesn't have (iOS 47463893 `trestlyOutcome`, audit 2026-12-17-2): with none of
     * its inputs listed unspent, unknown and the first sighting forgotten; with one listed, unknown at the first look
     * (remembered at [nowMs]) and "not accepted" once [TRESTLY_UNSPENT_LOOKS_APART_MS] have passed since. Returns the
     * verdict and the first sighting to keep (null: forget it).
     */
    fun trestlyUnspentLook(anyListed: Boolean, firstSeenMs: Long?, nowMs: Long): Pair<TransactionOutcome, Long?> {
        if (!anyListed) return TransactionOutcome.UNKNOWN to null
        val first = firstSeenMs ?: return TransactionOutcome.UNKNOWN to nowMs
        return (if (nowMs - first >= TRESTLY_UNSPENT_LOOKS_APART_MS) TransactionOutcome.NOT_ACCEPTED else TransactionOutcome.UNKNOWN) to first
    }

    // MARK: Deposits with no answer

    /** How long a deposit with no answer waits before "not accepted" may count (iOS `unconfirmedDepositGrace`). */
    const val UNCONFIRMED_DEPOSIT_GRACE_MS = 10 * 60_000L

    /** A ChangeNOW status that still waits for the deposit. */
    fun waitsForDeposit(status: String): Boolean = status.lowercase() in setOf("new", "waiting")

    /** What a "Not confirmed" deposit's check does (iOS `checkUnconfirmedDeposit`). */
    enum class DepositAction {
        /** Accepted, or ChangeNOW moved past waiting: the mark goes, it reads Sent from K. */
        CLEAR,
        /** Known not to have landed (every coin still unspent on a node) after the grace period: the send is
         *  offered again. */
        OFFER_AGAIN,
        /** Unknown, or still inside the grace period: nothing changes. */
        WAIT,
    }

    fun depositAction(outcome: TransactionOutcome, sentAtMs: Long, nowMs: Long): DepositAction = when {
        outcome == TransactionOutcome.ACCEPTED -> DepositAction.CLEAR
        outcome == TransactionOutcome.NOT_ACCEPTED && nowMs - sentAtMs >= UNCONFIRMED_DEPOSIT_GRACE_MS -> DepositAction.OFFER_AGAIN
        else -> DepositAction.WAIT
    }

    /** Offered again: [swap] with its send forgotten, only while it's still the send [txId] and ChangeNOW still
     *  waits for the deposit; otherwise unchanged. */
    fun depositOfferedAgain(swap: SwapTransaction, txId: String): SwapTransaction =
        if (swap.kasSendTxId == txId && waitsForDeposit(swap.status)) swap.copy(kasSendTxId = null) else swap

    // MARK: kUSDT trades still "Sending"

    /** A kUSDT trade "Sending" this long with the network not having it may be marked failed (iOS: an hour). */
    const val STUCK_TRESTLY_MS = 3_600_000L

    /** At most this many stuck trades are checked at once (iOS `stuck.prefix(5)`). */
    const val STUCK_CHECK_LIMIT = 5

    /** A kUSDT trade still "Sending" more than an hour on (iOS `checkStuckTrestlySwaps`). */
    fun isStuckTrestly(swap: SwapTransaction, nowMs: Long): Boolean =
        swap.isTrestly && swap.status.lowercase() == "sending" && nowMs - swap.createdAtMillis > STUCK_TRESTLY_MS

    /** A stuck trade's status from its proven outcome: finished, failed, or left as it is (null). */
    fun stuckStatus(outcome: TransactionOutcome): String? = when (outcome) {
        TransactionOutcome.ACCEPTED -> "finished"
        TransactionOutcome.NOT_ACCEPTED -> "failed"
        TransactionOutcome.UNKNOWN -> null
    }

    /** The kept coins of "Sending" kUSDT trades (iOS `noteTrestlyInputs`): only trades still "Sending" in
     *  [history] keep theirs, and [txid]'s are noted (lowercase) when it's one of them and spent something. */
    fun trestlyInputsKept(
        existing: Map<String, List<String>>,
        history: List<SwapTransaction>,
        txid: String,
        spent: List<String>,
    ): Map<String, List<String>> {
        val sending = history.filter { it.isTrestly && it.status.lowercase() == "sending" }.mapTo(HashSet()) { it.id }
        val kept = existing.filterKeys { it in sending }.toMutableMap()
        if (spent.isNotEmpty() && txid in sending) kept[txid] = spent.map { it.lowercase() }
        return kept
    }

    // MARK: ChangeNOW quotes

    /** ChangeNOW's `error` field ("pair_is_inactive", "out_of_range"...), lowercased, when its answer has one
     *  (iOS `ChangeNowError.errorField`). */
    fun changeNowErrorField(body: String): String? = try {
        val answer = com.google.gson.JsonParser.parseString(body)
        answer.takeIf { it.isJsonObject }?.asJsonObject?.get("error")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.lowercase()
    } catch (e: Exception) {
        null
    }

    /** Which sentence a ChangeNOW status and answer get (iOS `ChangeNowError.sentenceKey`): too many requests,
     *  down for now, a pair it doesn't offer, an amount out of range, an address it refused, or a generic one.
     *  Never ChangeNOW's raw answer. */
    fun changeNowSentence(status: Int, body: String): Int {
        val field = changeNowErrorField(body).orEmpty()
        if (status == 429 || "rate_limit" in field || "too_many" in field) return R.string.a1c54b_swap_cn_too_many
        if (status < 0 || status >= 500) return R.string.a1c54b_swap_cn_down
        if ("pair" in field || "inactive" in field || "not_supported" in field) return R.string.a1c54b_swap_cn_pair
        if ("range" in field || "too_small" in field || "too_low" in field || "too_high" in field ||
            "exceeded" in field || "amount" in field
        ) return R.string.a1c54b_swap_cn_amount
        if ("address" in field) return R.string.a1c54b_swap_cn_address
        return R.string.a1c54b_swap_cn_generic
    }

    /** A failed quote that may pass by itself, so it's asked again (iOS `isPassingQuoteError`, audit
     *  2026-12-10-6 R7): a network failure, a 408, 429 or 5xx, or a rate limit; never "amount too small", a pair
     *  ChangeNOW doesn't offer or a refused address. */
    fun isPassingQuoteError(error: Throwable): Boolean {
        if (error is java.io.IOException) return true
        if (error is ChangeNowError.Http) {
            val field = changeNowErrorField(error.body).orEmpty()
            return error.code == 408 || error.code == 429 || error.code >= 500 ||
                "rate_limit" in field || "too_many" in field
        }
        return false
    }

    /** How long after a passing failure the quote is asked again by itself: 60 s, then 2 minutes, then every 5
     *  minutes ([attempts] failures in a row for the same request; iOS `failedQuoteBackoff`). */
    fun failedQuoteBackoffMs(attempts: Int): Long = when {
        attempts <= 1 -> 60_000L
        attempts == 2 -> 120_000L
        else -> 300_000L
    }

    /** What a stale-quote check does with the quote shown (iOS `refreshQuoteIfStale`). */
    enum class QuoteStatus { IDLE, LOADING, SUCCESS, FAILED }

    /** Whether the ChangeNOW quote on screen is asked again now (iOS `refreshQuoteIfStale`, audit 2026-12-10-5
     *  M11): not for kUSDT, not while an exchange is made or once one was, not while K isn't active; a success
     *  older than [maxAgeMs] (or of no known age); a failure only when it may pass, after its backoff. */
    fun quoteNeedsRefresh(
        isKusdt: Boolean,
        creating: Boolean,
        created: Boolean,
        appActive: Boolean,
        status: QuoteStatus,
        answeredAtMs: Long?,
        failedRetries: Boolean,
        failedAtMs: Long?,
        failedAttempts: Int,
        nowMs: Long,
        maxAgeMs: Long = 60_000L,
    ): Boolean {
        if (isKusdt || creating || created || !appActive) return false
        return when (status) {
            QuoteStatus.FAILED -> failedRetries && nowMs - (failedAtMs ?: Long.MIN_VALUE / 2) >= failedQuoteBackoffMs(failedAttempts)
            QuoteStatus.SUCCESS -> answeredAtMs == null || nowMs - answeredAtMs >= maxAgeMs
            QuoteStatus.IDLE, QuoteStatus.LOADING -> false
        }
    }

    // MARK: The deposit screen

    /** ChangeNOW reads that failed in a row before the deposit screen says it couldn't reach it (iOS: three). */
    const val UNREACHABLE_AFTER_FAILED_POLLS = 3
}
