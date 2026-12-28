package com.kachat.app.services

import android.util.Log
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.KaspaUtxoSelector
import com.kachat.app.util.UtxoMath
import javax.inject.Inject
import javax.inject.Singleton

/** A signed transaction that has NOT been submitted: its id, its bytes, and what it spends. */
data class KaPostSignedPayloadTx(
    val txId: String,
    val transaction: RawTransaction,
    val spentOutpoints: List<String>,
)

/**
 * A scheduled KaPost's transaction: signed now, sent later (KAPOSTS_INDEXER.md section 5.10; iOS
 * 148a5331 `KaPostsAPIClient.buildScheduledTransaction`). KaPost built it inside its wallet engine;
 * here it is built from the engine's public pieces, so KaChat's engine stays as it is.
 *
 * Confirmed, non-coinbase coins only (a transaction that may wait hours must not chain onto an
 * unconfirmed change output), and the SMALLEST single coin that can carry it. When the only way to
 * carry it would hold every confirmed coin until the post's time and they hold more than 2 KAS,
 * 1 KAS is first sent to the address itself and the post scheduled on that new coin.
 * The coins are held out of every other pick at once, and [KaPostsScheduledStore] keeps holding
 * them while the post waits.
 */
@Singleton
class KaPostScheduledTxBuilder @Inject constructor(
    private val walletManager: WalletManager,
    private val walletEngine: KaspaWalletEngine,
    private val walletService: WalletService,
    /** The address's coins as the node lists them, held ones included: an edit's are the
     *  original's, still held for it (iOS 5d9bb760). */
    private val nodePoolManager: NodePoolManager,
    /** Whether a version of an edited post is on chain (iOS 46bde0ad, audit 2026-12-01-2 L16). */
    private val chainReader: KaPostChainReader,
) {
    /**
     * An edited scheduled post (owner 2026-12-01; iOS 5d9bb760 `buildScheduledTransaction(reusing:
     * avoidingIds:)`): spends exactly the original's coins, [reusing] ("txid:index", in the
     * original's order), so at most one of the two versions can ever go out. One of them missing
     * from the address means the original was spent: it has gone out
     * ([KaPostScheduledAlreadySentException]).
     *
     * Signatures are deterministic, so the same text on the same coins builds an earlier version's
     * id again, and the indexer answers "scheduled" for an id it already holds as cancelled, so the
     * post would never go out (audit 2026-12-01 H1). 0, 1, 2... sompi more fee until the id is one
     * none of [avoidingIds] had: each fee gives another id, so at most `avoidingIds.size` bumps.
     */
    suspend fun buildSignedPayloadSelfSendReusing(
        payloadBytes: ByteArray,
        reusing: List<String>,
        avoidingIds: Set<String>,
    ): Result<KaPostSignedPayloadTx> {
        var key: ByteArray? = null
        try {
            val fromAddress = walletManager.getAddress()
            // No reservation filter: the original's coins are held for it until it's cancelled.
            val listed = nodePoolManager.getUtxosByAddressesFromNode(listOf(fromAddress))
            // A missing coin means it went out only when a version of the post is in a mempool or
            // on chain; an unconfirmed split coin or a lagging read leaves one out too, and that's
            // "try again", not "already gone" (iOS 46bde0ad, audit 2026-12-01-2 L16).
            val ordered = orderedReusedCoins(reusing, listed)
                ?: return Result.failure(
                    if (anyVersionSent(avoidingIds)) {
                        KaPostScheduledAlreadySentException(com.kachat.app.util.tr(com.kachat.app.R.string.posts_already_gone_out))
                    } else {
                        KaPostScheduledCoinsUnavailableException(com.kachat.app.util.tr(com.kachat.app.R.string.posts46_coins_unavailable))
                    }
                )
            val scriptHex = KaspaAddress.getScriptPublicKey(fromAddress)
            val privateKey = walletManager.getPrivateKeyBytes().also { key = it }
            val version = firstUnusedVersion(avoidingIds) { extraFee ->
                val rawTx = payloadSelfSendSpendingAll(ordered, payloadBytes, scriptHex, extraFee)
                KaspaTransactionSigner.signTransaction(rawTx = rawTx, utxos = ordered, privateKey = privateKey)
            }
            // Not reached: count + 1 different fees give count + 1 different ids.
            val signed = version ?: return Result.failure(IllegalStateException(com.kachat.app.util.tr(com.kachat.app.R.string.s561_bad_indexer_response)))
            walletEngine.reserveSpentOutpoints(signed.inputs.map { it.previousOutpoint })
            return Result.success(KaPostSignedPayloadTx(
                txId = com.kachat.app.util.KaspaTransactionId.compute(signed),
                transaction = signed,
                spentOutpoints = signed.inputs.map { "${it.previousOutpoint.transactionId}:${it.previousOutpoint.index}" },
            ))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not build an edited scheduled transaction", e)
            return Result.failure(e)
        } finally {
            key?.fill(0)
        }
    }

    /** Whether any of [ids] is in a node's mempool or on chain: first every mempool, then the
     *  chain (iOS 46bde0ad `buildScheduledPost`, audit 2026-12-01-2 L16). */
    private suspend fun anyVersionSent(ids: Set<String>): Boolean {
        for (id in ids) {
            val inMempool = try {
                nodePoolManager.isInMempool(id)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (inMempool) return true
        }
        for (id in ids) {
            val onChain = try {
                chainReader.fetch(id) != null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (onChain) return true
        }
        return false
    }

    suspend fun buildSignedPayloadSelfSend(payloadBytes: ByteArray): Result<KaPostSignedPayloadTx> {
        var key: ByteArray? = null
        try {
            val fromAddress = walletManager.getAddress()
            val confirmed = KaPostsScheduledStore.filterReserved(walletEngine.fetchUtxosOrThrow(fromAddress))
                .filter { it.utxoEntry.blockDaaScore > 0L && !it.utxoEntry.isCoinbase && it.utxoEntry.covenantId == null }
                .sortedBy { it.utxoEntry.amount }
            if (confirmed.isEmpty()) {
                return Result.failure(IllegalStateException("No confirmed coins are available to schedule a post with. Wait for a confirmation and try again."))
            }
            val feeRate = KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM
            val scriptHex = KaspaAddress.getScriptPublicKey(fromAddress)
            val privateKey = walletManager.getPrivateKeyBytes().also { key = it }

            // the smallest single coin that can carry it
            val single = confirmed.firstNotNullOfOrNull { coin ->
                payloadSelfSendOnExactly(listOf(coin), payloadBytes, feeRate, scriptHex)?.let { it to coin }
            }

            // The only way to carry it would hold every confirmed coin until the post's time: split
            // a small coin off first and schedule on that.
            val holdsEverything = single == null || confirmed.size == 1
            val total = UtxoMath.total(confirmed.map { it.utxoEntry.amount })
            if (holdsEverything && total > SCHEDULED_POST_COIN_SOMPI * 2) {
                val coin = try {
                    splitOffCoin(fromAddress, scriptHex)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: SendOutcomeUnknownException) {
                    // The split may have gone out, spending `confirmed`: nothing is built on those
                    // coins now (iOS 47463893, audit 2026-12-17-2).
                    throw e
                } catch (e: Exception) {
                    // Not sent: the coins are as they were, so the post is built on them below.
                    Log.w(TAG, "Couldn't split a coin off for a scheduled post: ${e.message}")
                    null
                }
                if (coin != null) {
                    // The split went out and spent `confirmed`: the post is built on its coin or not
                    // at all, never on the coins it just spent (iOS 47463893, audit 2026-12-17-2).
                    val onCoin = payloadSelfSendOnExactly(listOf(coin), payloadBytes, feeRate, scriptHex)
                        ?: return Result.failure(IllegalStateException("Insufficient funds after fee"))
                    return Result.success(signAndHold(onCoin, listOf(coin), privateKey))
                }
            }

            single?.let { (tx, coin) -> return Result.success(signAndHold(tx, listOf(coin), privateKey)) }

            // Every coin it needs, as a post picks them (one transaction's worth).
            val selection = KaspaUtxoSelector.selectUtxosAndCalculateFee(
                utxos = confirmed,
                amountSompi = 0,
                feeRateSompiPerGram = feeRate,
                payloadBytes = payloadBytes,
                recipientScriptLen = scriptHex.length / 2,
                changeScriptLen = scriptHex.length / 2,
            )
            if (selection.totalSelected < selection.requiredAmount) {
                return Result.failure(IllegalStateException("Insufficient funds for payment"))
            }
            if (selection.selectedUtxos.size > KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION) {
                return Result.failure(IllegalStateException(
                    "This needs more than ${KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION} inputs. Compound (consolidate) this address's coins first."
                ))
            }
            val inputAmounts = selection.selectedUtxos.map { it.utxoEntry.amount }
            if (selection.changeAmount <= 0 || !KaspaMass.fitsStorageMass(inputAmounts, listOf(selection.changeAmount))) {
                return Result.failure(IllegalStateException("Insufficient funds to cover the network fee"))
            }
            val rawTx = payloadSelfSendTx(selection.selectedUtxos, selection.changeAmount, payloadBytes, scriptHex)
            return Result.success(signAndHold(rawTx, selection.selectedUtxos, privateKey))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Could not build a scheduled transaction", e)
            return Result.failure(e)
        } finally {
            key?.fill(0)
        }
    }

    /** Submits a scheduled post signed earlier, from this phone (the indexer never took it). */
    suspend fun submitSignedTransaction(transaction: RawTransaction): String {
        val txId = walletEngine.submitSignedTransaction(transaction)
        try { walletService.refreshBalance() } catch (_: Exception) {}
        return txId
    }

    /** The unsigned payload self-send spending exactly [coins], or null when they can't carry it. */
    private fun payloadSelfSendOnExactly(coins: List<UtxoEntry>, payloadBytes: ByteArray, feeRate: Long, scriptHex: String): RawTransaction? {
        val mass = KaspaMass.calculateMass(
            numInputs = coins.size,
            outputScriptLens = listOf(scriptHex.length / 2),
            payloadSize = payloadBytes.size,
        )
        if (mass > KaspaMass.MAX_STANDARD_MASS) return null
        val fee = KaspaMass.calculateFee(mass, feeRate)
        val change = UtxoMath.total(coins.map { it.utxoEntry.amount }) - fee
        if (change <= 0 || !KaspaMass.fitsStorageMass(coins.map { it.utxoEntry.amount }, listOf(change))) return null
        return payloadSelfSendTx(coins, change, payloadBytes, scriptHex)
    }

    private fun payloadSelfSendTx(coins: List<UtxoEntry>, change: Long, payloadBytes: ByteArray, scriptHex: String) = RawTransaction(
        inputs = coins.map { RawInput(previousOutpoint = it.outpoint, signatureScript = "") },
        outputs = listOf(RawOutputWithVersion(amount = change, scriptPublicKey = ScriptPublicKeyWithVersion(scriptHex, 0))),
        gas = 0,
        payload = payloadBytes.joinToString("") { "%02x".format(it) },
    )

    /** Signs [rawTx] and holds its coins out of every pick right away. */
    private fun signAndHold(rawTx: RawTransaction, coins: List<UtxoEntry>, privateKey: ByteArray): KaPostSignedPayloadTx {
        val signedTx = KaspaTransactionSigner.signTransaction(rawTx = rawTx, utxos = coins, privateKey = privateKey)
        walletEngine.reserveSpentOutpoints(signedTx.inputs.map { it.previousOutpoint })
        return KaPostSignedPayloadTx(
            txId = com.kachat.app.util.KaspaTransactionId.compute(signedTx),
            transaction = signedTx,
            spentOutpoints = signedTx.inputs.map { "${it.previousOutpoint.transactionId}:${it.previousOutpoint.index}" },
        )
    }

    /** Sends [SCHEDULED_POST_COIN_SOMPI] to [address] itself (a plain send, its output 0) and
     *  returns that output as a coin. Unconfirmed for a second or so, which is fine: the post
     *  spending it goes out later. */
    private suspend fun splitOffCoin(address: String, scriptHex: String): UtxoEntry {
        val txId = walletService.sendKaspa(toAddress = address, amountSompi = SCHEDULED_POST_COIN_SOMPI)
        Log.i(TAG, "Split a coin off for a scheduled post: ${txId.take(12)}")
        return UtxoEntry(
            address = address,
            outpoint = Outpoint(transactionId = txId, index = 0),
            utxoEntry = UtxoData(
                amount = SCHEDULED_POST_COIN_SOMPI,
                scriptPublicKey = ScriptPublicKey(scriptHex),
                blockDaaScore = 0,
                isCoinbase = false,
            ),
        )
    }

    companion object {
        private const val TAG = "KaPostScheduledTx"
        /** The coin a scheduled post is split onto: 1 KAS (iOS 369794e). */
        const val SCHEDULED_POST_COIN_SOMPI = 100_000_000L

        private fun outpointKey(coin: UtxoEntry) = "${coin.outpoint.transactionId}:${coin.outpoint.index}"

        /** [listed]'s coins that [reusing] names, in [reusing]'s order; null when [reusing] is
         *  empty or one of them isn't listed (spent: the original has gone out). */
        internal fun orderedReusedCoins(reusing: List<String>, listed: List<UtxoEntry>): List<UtxoEntry>? {
            val wanted = reusing.toSet()
            if (wanted.isEmpty()) return null
            val byKey = listed.filter { outpointKey(it) in wanted }.associateBy { outpointKey(it) }
            if (byKey.keys != wanted) return null
            return reusing.distinct().mapNotNull { byKey[it] }
        }

        /**
         * The first of [build](0), [build](1)... [build](avoidingIds.size) whose id isn't in
         * [avoidingIds] (audit 2026-12-01 H1); null only if every one was (not possible when
         * each fee gives another id).
         */
        internal fun firstUnusedVersion(
            avoidingIds: Set<String>,
            idOf: (RawTransaction) -> String = { com.kachat.app.util.KaspaTransactionId.compute(it) },
            build: (Long) -> RawTransaction,
        ): RawTransaction? {
            for (extraFee in 0L..avoidingIds.size.toLong()) {
                val tx = build(extraFee)
                if (idOf(tx) !in avoidingIds) return tx
            }
            return null
        }

        /**
         * The unsigned payload self-send spending EVERY coin in [coins] (iOS 5d9bb760
         * `buildPayloadSelfSendTxSpendingAll`): an edit's, so the two versions conflict.
         * [extraFeeSompi] changes the transaction when nothing else did (only the time moved).
         * Every coin goes in, so this can't stop early the way a pick does: past the input cap or
         * the standard mass the node would refuse it, after the original was already cancelled,
         * so it's refused here, before (audit 2026-12-01 M5).
         */
        internal fun payloadSelfSendSpendingAll(
            coins: List<UtxoEntry>,
            payloadBytes: ByteArray,
            scriptHex: String,
            extraFeeSompi: Long = 0L,
        ): RawTransaction {
            if (coins.isEmpty()) throw IllegalStateException("Insufficient funds after fee")
            val mass = KaspaMass.calculateMass(
                numInputs = coins.size,
                outputScriptLens = listOf(scriptHex.length / 2),
                payloadSize = payloadBytes.size,
            )
            if (coins.size > KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION || mass > KaspaMass.MAX_STANDARD_MASS) {
                throw IllegalStateException(com.kachat.app.util.tr(com.kachat.app.R.string.posts_too_long_for_coins))
            }
            val amounts = coins.map { it.utxoEntry.amount }
            val total = UtxoMath.total(amounts)
            val fee = KaspaMass.calculateFee(mass, KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM) + extraFeeSompi
            val change = total - fee
            if (change <= 0 || !KaspaMass.fitsStorageMass(amounts, listOf(change))) {
                throw IllegalStateException("Insufficient funds after fee")
            }
            return RawTransaction(
                inputs = coins.map { RawInput(previousOutpoint = it.outpoint, signatureScript = "") },
                outputs = listOf(RawOutputWithVersion(amount = change, scriptPublicKey = ScriptPublicKeyWithVersion(scriptHex, 0))),
                gas = 0,
                payload = payloadBytes.joinToString("") { "%02x".format(it) },
            )
        }
    }
}

/** An edited scheduled post's original has gone out: a coin it spends is gone (iOS 5d9bb760
 *  `KaPostsAPIError.scheduledAlreadySent`). */
class KaPostScheduledAlreadySentException(message: String) : IllegalStateException(message)

/** An edited scheduled post: a coin the original spends isn't listed right now, but no version of
 *  the post is in a mempool or on chain (an unconfirmed split coin, a lagging read). Nothing was
 *  changed (iOS 46bde0ad `KaPostsAPIError.scheduledCoinsUnavailable`, audit 2026-12-01-2 L16). */
class KaPostScheduledCoinsUnavailableException(message: String) : IllegalStateException(message)

/** How a failed submit of a KaPost transaction reads (KaPost's `NodeRejectedTransactionException`,
 *  which KaChat's node pool doesn't throw). */
object KaPostSubmitErrors {
    /**
     * Whether [e] is a node's verdict on the transaction (turned down), rather than no answer: an
     * offline phone, a connection that never opened, a lost answer or a timeout keep a scheduled
     * post waiting for the next try.
     */
    fun isNodeVerdict(e: Throwable): Boolean {
        if (e is SendOutcomeUnknownException) return false
        if (SubmitConfirmation.isLostAnswer(e)) return false
        var current: Throwable? = e
        var depth = 0
        while (current != null && depth < 16) {
            if (current is java.io.IOException || current is kotlinx.coroutines.TimeoutCancellationException ||
                current is io.grpc.StatusException || current is io.grpc.StatusRuntimeException
            ) return false
            if (current.cause === current) break
            current = current.cause
            depth++
        }
        return true
    }
}
