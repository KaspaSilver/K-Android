package com.kachat.app.services

import android.content.Context
import com.kachat.app.models.KaPostTip
import com.kachat.app.repository.ChatRepository
import com.kachat.app.util.KaPostsProtocol
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.MessageProtocol
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A KaPost tip, sent the way a payment in that person's chat is (iOS 148a5331: tips go through
 * `ChatService.sendPayment(tip:)`): KaChat's [ChatPaymentSender], so the destination, the funding
 * source, the pending bubble in your chat with them and the retry while coins confirm are exactly
 * a chat payment's. From the chatting address the payment carries a signed `kchat:1:tip:` payload
 * naming the post, so the post counts it (KAPOSTS_INDEXER.md 5.11); from a spending address it is a
 * private tip, a plain payment that names no post.
 */
@Singleton
class KaPostTipSender @Inject constructor(
    @ApplicationContext private val context: Context,
    private val chatPaymentSender: ChatPaymentSender,
    private val chatRepository: ChatRepository,
    private val walletManager: WalletManager,
    private val kaPostsService: KaPostsService,
    /** The post's own transaction, read to check who wrote it before money goes to them. */
    private val chainReader: KaPostChainReader,
    private val walletEngine: dagger.Lazy<KaspaWalletEngine>,
) {
    sealed class Outcome {
        /** Sent; [txId] is null when it waits for coins to confirm (its bubble is in the chat). */
        data class Sent(val txId: String?) : Outcome()
        /** It may have gone: nothing may offer to send it again. */
        data class Unknown(val message: String) : Outcome()
        data class Failed(val message: String?) : Outcome()
    }

    /**
     * Tips [amountSompi] to [address]. [tip] names the post (null: something not on the network
     * yet); it is dropped from a spending address. [expectedFeeSompi] is the fee the Review showed,
     * with the tip's larger payload priced in ([tipPayloadExtraFeeSompi]).
     */
    suspend fun send(
        address: String,
        amountSompi: Long,
        sourceSpendingIndex: Int?,
        tip: KaPostTip?,
        /** The Review's memo, sealed to the poster as a chat payment's is. */
        memo: String = "",
        extraFeeSompi: Long = 0L,
        manualUtxos: List<UtxoEntry>? = null,
        expectedFeeSompi: Long? = null,
        /** Sent on one tap, with no Review. */
        isInstant: Boolean = false,
    ): Outcome {
        if (amountSompi <= 0) return Outcome.Failed("Enter a valid amount.")
        val tapped = runCatching { walletManager.getAddress() }.getOrNull()
        KaspaAddress.otherNetworkMessageRes(address)?.let { return Outcome.Failed(context.getString(it)) }
        if (tip != null && !authorMatches(address, tip)) return Outcome.Failed(authorMismatchMessage())
        // A quantum-protected Tips From spends every coin, up to what one send takes; the rest would stay behind the key this tip puts
        // on chain, which only a Review says: an instant tip refuses instead (iOS 75f61141, audit 2026-12-20)
        if (isInstant && sourceSpendingIndex != null && WalletManager.isQuantumIndex(sourceSpendingIndex)) {
            val left = coinsLeftBehind(sourceSpendingIndex)
            if (left > 0) return Outcome.Failed(context.getString(com.kachat.app.R.string.coldq_coins_left_behind, left))
        }
        val own = runCatching { walletManager.getAddress() }.getOrNull()
        // the reads took a while: never paid by another account than the one that tapped (iOS 5.7, audit 2026-12-31-2 L)
        if (own == null || own != tapped) return Outcome.Failed(context.getString(com.kachat.app.R.string.something_went_wrong))
        if (!address.equals(own, ignoreCase = true)) {
            // Paying someone is reaching out to them, as writing to them is (iOS 1eb4708).
            chatRepository.acceptChat(address)
            chatRepository.watchPaymentDestination(address)
        }
        val postTip = if (sourceSpendingIndex == null) tip else null
        val outcome = chatPaymentSender.send(
            ChatPaymentSender.Request(
                contactId = address,
                amountSompi = amountSompi,
                memo = memo.trim(),
                sourceSpendingIndex = sourceSpendingIndex,
                feeRateOverride = null,
                extraFeeSompi = extraFeeSompi,
                manualUtxos = manualUtxos,
                expectedFeeSompi = expectedFeeSompi,
                tip = postTip,
                tipPayload = postTip?.let { t ->
                    { sealedHex: String -> kaPostsService.tipPayload(postId = t.postId, authorPubkey = t.authorPubkey, sealedHex = sealedHex) }
                },
            )
        )
        return when (outcome) {
            is ChatPaymentSender.Outcome.Sent -> Outcome.Sent(outcome.txId)
            ChatPaymentSender.Outcome.Deferred -> Outcome.Sent(null)
            is ChatPaymentSender.Outcome.Failed ->
                if (outcome.unknownTxId != null) Outcome.Unknown(outcome.message ?: context.getString(com.kachat.app.R.string.l53_send_outcome_unknown))
                else Outcome.Failed(outcome.message)
        }
    }

    private suspend fun coinsLeftBehind(sourceIndex: Int): Int = try {
        val listed = walletEngine.get().fetchListedUtxosOrThrow(walletManager.deriveSpendingAddress(sourceIndex)).filter { it.utxoEntry.blockDaaScore > 0L }
        listed.size - com.kachat.app.util.KaspaUtxoSelector.quantumSourceCoins(listed, null).size
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        0
    }

    /**
     * Whether [address] is the author of [tip]'s post. Who wrote a feed post comes from the
     * indexer, which carries no signature, so a lying one could relabel someone's popular post
     * with its own key and collect the tips. The address must be the one the named key makes,
     * and the chain's record of the post's transaction must be signed by that key. A chain that
     * doesn't answer (or has no such post yet) stops the tip: it goes only to the post's signed
     * author, read from chain first (iOS f5def5c8, K Desktop's audit).
     */
    /** [authorMatches] for a tip that doesn't go through [send]: a kUSDT tip on a post is checked
     *  the same way before its send opens (audit 2026-11-27 B1), so a lying indexer can't steer
     *  dollars to an impostor either. */
    suspend fun verifyAuthor(address: String, tip: KaPostTip): Boolean = authorMatches(address, tip)

    /** What a tip refused by [authorMatches] says, KAS or kUSDT alike: iOS's "Tip didn't send.
     *  Try again in a moment." (KaPostsView `tip(_:authorChecked:)`). It used to be worded as a
     *  JSON parse error, "The server sent something the app couldn't read ... update the app",
     *  which sent a person whose chain read had only been slow off to look for an update. */
    fun authorMismatchMessage(): String =
        context.getString(com.kachat.app.R.string.kaposts_tip_author_unconfirmed)

    private suspend fun authorMatches(address: String, tip: KaPostTip): Boolean {
        val derived = KaPostsService.kaspaAddressFromPubkey(tip.authorPubkey) ?: return false
        if (!derived.equals(address, ignoreCase = true)) return false
        val owner = runCatching { walletManager.getAddress() }.getOrNull()
        var record = readChainRecord(tip.postId)
        // One slow or failed read, or a post the REST API hasn't indexed yet, would refuse the tip: read once more after
        // a short pause (iOS 74cfd3d8). An author that doesn't match is refused at once, with no second read.
        if (record == null) {
            kotlinx.coroutines.delay(CHAIN_CHECK_RETRY_DELAY_MS)
            if (runCatching { walletManager.getAddress() }.getOrNull() == owner) record = readChainRecord(tip.postId)
        }
        return record != null && chainRecordMatches(record.authorPubkey, tip)
    }

    /** The post's own transaction, or null when the read didn't answer in time or found no KaPost there. */
    private suspend fun readChainRecord(postId: String): KaPostChainReader.Record? = try {
        kotlinx.coroutines.withTimeoutOrNull(CHAIN_CHECK_TIMEOUT_MS) { chainReader.fetch(postId) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    internal companion object {
        /** iOS `KaPostChainReader.fetch` gives the read 20 seconds; 6 refused tips whenever
         *  api.kaspa.org was slow for a moment. */
        const val CHAIN_CHECK_TIMEOUT_MS = 20_000L

        /** The pause before the post is read a second time (iOS 74cfd3d8: 2 seconds). */
        const val CHAIN_CHECK_RETRY_DELAY_MS = 2_000L

        /** The chain record is [tip]'s post as named: signed by its author (iOS f5def5c8 compares
         *  the record's author with the post's, nothing else). */
        fun chainRecordMatches(recordAuthorPubkey: String, tip: KaPostTip): Boolean =
            KaPostsChainPosts.xOnly(recordAuthorPubkey) == KaPostsChainPosts.xOnly(tip.authorPubkey)
    }

    /**
     * What a tip's `kchat:1:tip:` payload adds to the fee over the `kchat:1:pay:` one KaChat's
     * payment Review prices (iOS `estimatePaymentFee(tip:)`): its extra bytes at the network's rate.
     * Zero from a spending address, which carries no payload either way.
     */
    fun tipPayloadExtraFeeSompi(address: String, amountSompi: Long, tip: KaPostTip?, sourceSpendingIndex: Int?): Long {
        if (tip == null || sourceSpendingIndex != null || amountSompi <= 0) return 0L
        return runCatching {
            val sealed = MessageProtocol.sealedPaymentHex(
                note = "",
                amountSompi = amountSompi,
                recipientXOnlyPubKey = KaspaAddress.decode(address).second,
            )
            val pubkey = runCatching { kaPostsService.requesterPubkey() }.getOrNull() ?: "0".repeat(66)
            val tipSize = KaPostsProtocol.tipPayload(
                pubkey = pubkey, signature = "0".repeat(128), postId = tip.postId,
                authorPubkey = tip.authorPubkey, sealedHex = sealed,
            ).toByteArray(Charsets.UTF_8).size
            val paySize = MessageProtocol.estimatedPaymentPayloadSize("", amountSompi)
            maxOf(0, tipSize - paySize).toLong() * KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM
        }.getOrDefault(0L)
    }
}
