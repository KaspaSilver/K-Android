package com.kachat.app.services

import com.kachat.app.R
import android.util.Log
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.KaspaUtxoSelector
import com.kachat.app.util.UtxoMath
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/** Why a coin fetch could not even be asked: the node connection is not up yet. */
internal const val COIN_FETCH_NOT_CONNECTED = "Not connected to a Kaspa node yet. Try again in a moment."

/** Only the REST API answered a coin read: its coins are shown, never spent (iOS 7d3fc478
 *  `ChatService.noNodeAnsweredMessage`, audit 2026-12-07-4 L14). Translated by [com.kachat.app.util.UserFacingError]. */
internal const val NO_NODE_ANSWERED = "No Kaspa node answered. Try again in a moment."

/**
 * KaspaWalletEngine — handles low-level transaction construction and broadcasting.
 * Follows the required send flow: Fetch UTXOs -> Build -> Sign -> Broadcast.
 */

@Singleton
class KaspaWalletEngine @Inject constructor(
    private val networkService: NetworkService,
    private val walletManager: WalletManager,
    private val nodePoolManager: NodePoolManager,
    /** For a send's localized refusal (iOS da2c8e2, "Couldn't prepare the next address"). */
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
    /** Manage Addresses after a spending address's send (iOS 46bde0ad `settleSpendingChange`). */
    private val changeSettler: dagger.Lazy<SpendingChangeSettler>,
    /** A payment that went out is watched until it's in a block (iOS 47463893 `SlowSends.watch`). */
    private val slowSends: dagger.Lazy<SlowSends>,
) {
    // The REST UTXO endpoint lags behind what we've actually broadcast — sending twice
    // in quick succession (e.g. two chat messages back to back) would otherwise select
    // the same still-unconfirmed input for both, and the node rejects the second
    // transaction as an orphan. Track what we've locally already spent/created, keyed
    // by address (multi-account safe), and reconcile against every fresh fetch — an
    // entry is dropped once the REST endpoint's own list confirms it caught up, so this
    // never grows unbounded and never diverges from on-chain reality for long.
    private val pendingSpentOutpoints = mutableMapOf<String, MutableSet<String>>()
    private val pendingChangeUtxos = mutableMapOf<String, MutableList<UtxoEntry>>()

    /** When each pending spent key / pending change outpoint was recorded. An entry the chain
     *  never confirms (a chained send whose parent was dropped, an orphan that never found its
     *  parent) would otherwise sit in these caches forever and be re-selected by every later
     *  send, each rejected the same way. iOS expires both after 120s (pendingMessageUtxoTTL). */
    private val pendingRecordedAtMs = mutableMapOf<String, Long>()

    /** Guards [pendingSpentOutpoints], [pendingChangeUtxos] and [pendingRecordedAtMs]: a fetch
     *  reconciles them outside [sendMutex] (fee estimates, coin control, a payment's balance
     *  check) while a send records its spend, and a clash there after the submit would report a
     *  broadcast send as failed and leave its coins unreserved (iOS serialises this in ChatService). */
    private val pendingLock = Any()

    /**
     * Every coin a transaction from this app spent, from any address and any send path - chat
     * sends, KNS inscriptions, `.kachat` names - and every coin a submit is spending right now
     * ([NodePoolManager] holds them from before the submit, iOS 83806b3d). Every coin pick leaves
     * these out for 10 minutes (iOS d23e6f7a `ChatService.reserveSpentOutpoints`, 83806b3d
     * `reservedOutpointTTL`). See [OutpointReservations].
     */
    private val reservedOutpoints = OutpointReservations.shared

    // Rapid-fire sends (e.g. several chat messages tapped in quick succession) each
    // spawn their own coroutine — without this, two could fetch the same UTXO snapshot
    // before either records its spend, both select the same input, and every one after
    // the first gets rejected by the node as a double-spend/orphan. Retrying doesn't
    // help on its own since a retry can race the same way. This mutex makes the whole
    // fetch -> select -> broadcast -> record sequence one atomic unit per send, so every
    // send observes the true state left by the one before it.
    private val sendMutex = Mutex()

    /**
     * Fresh UTXOs reconciled against our own not-yet-indexed sends: excludes anything we
     * know we've already spent, and adds back our own pending change output(s) so a
     * second send doesn't need to wait for the first to confirm.
     */
    private fun reconcileUtxos(address: String, freshUtxos: List<UtxoEntry>): List<UtxoEntry> {
        val ownScriptHex = try { KaspaAddress.getScriptPublicKey(address) } catch (_: Exception) { null }
        val reconciled = synchronized(pendingLock) {
            val spent = pendingSpentOutpoints.getOrPut(address) { mutableSetOf() }
            val change = pendingChangeUtxos.getOrPut(address) { mutableListOf() }
            val cutoff = System.currentTimeMillis() - PENDING_UTXO_TTL_MS
            spent.removeAll { key -> (pendingRecordedAtMs[key] ?: 0L) < cutoff }
            change.removeAll { (pendingRecordedAtMs[outpointKey(it.outpoint)] ?: 0L) < cutoff }
            pendingRecordedAtMs.entries.removeAll { it.value < cutoff }
            // a new list, not a view of the pending state
            reconcilePendingUtxos(freshUtxos, spent, change, ownScriptHex)
        }
        return unreservedUtxos(reconciled)
    }

    /** Whether [outpoint] was spent, or may have been, by a transaction from this app within the
     *  last 10 minutes, or is being spent by a submit running now ([reserveSpentOutpoints]). */
    fun isReserved(outpoint: Outpoint): Boolean = reservedOutpoints.isReserved(outpoint)

    /** [fresh] without the coins a transaction from this app has just spent (iOS d23e6f7a
     *  `unreservedUtxos`): for every coin pick, including those that build outside [sendKaspa].
     *  A covenant-bound coin can only be spent under its covenant's rules: never in a plain send,
     *  message or record (iOS 83806b3d). A coin read from the REST API is shown, never spent: it
     *  can't say whether a covenant binds it (iOS 7d3fc478 `spendableForBuild`, audit 2026-12-07-3
     *  M6, 2026-12-07-4 M3). */
    fun unreservedUtxos(fresh: List<UtxoEntry>): List<UtxoEntry> =
        fresh.filterNot { !it.utxoEntry.isPlainSpendable || isReserved(it.outpoint) }

    /**
     * Keeps [outpoints] out of every coin pick: the inputs of a transaction that was sent. As iOS
     * d23e6f7a `NodePoolService` does for every submit, whichever path built it. Not after an
     * unknown outcome (iOS 4f8e14bb): a resend then picks the same coins, so at most one of the
     * two can land; held, it would pick others and both could pay. A pending change coin among them is left out too:
     * [reconcileUtxos] filters what it offers through [unreservedUtxos].
     */
    fun reserveSpentOutpoints(outpoints: List<Outpoint>) = reservedOutpoints.reserve(outpoints)

    /** Drops these pending change coins of [address] (iOS consumePendingUtxos): a chained coin
     *  whose recorded amount or script is wrong would fail every retry until it expires. */
    private fun dropPendingChange(address: String, coins: List<UtxoEntry>) {
        val keys = coins.map { outpointKey(it.outpoint) }.toSet()
        if (keys.isEmpty()) return
        synchronized(pendingLock) { pendingChangeUtxos[address]?.removeAll { outpointKey(it.outpoint) in keys } }
    }

    /** Change a send left, offered to the next send from its address before it's in a block: by "txid:index", the
     *  coin and its address, with when it was recorded. */
    data class OfferedChange(val address: String, val coin: UtxoEntry, val recordedAtMs: Long)

    /** A payment's fee is being raised ([SlowSends]): what the try it replaces left over is taken off the offer before the
     *  replacement goes out, so nothing sent meanwhile builds on change that may never exist (iOS 47463893
     *  `withdrawOfferedChange`, audit 2026-12-17-2 M3). Returns what was offered. */
    fun withdrawOfferedChange(txId: String): List<OfferedChange> = synchronized(pendingLock) {
        val taken = ArrayList<OfferedChange>()
        for ((address, coins) in pendingChangeUtxos) {
            val gone = coins.filter { it.outpoint.transactionId.equals(txId, ignoreCase = true) }
            if (gone.isEmpty()) continue
            coins.removeAll(gone)
            gone.forEach { taken += OfferedChange(address, it, pendingRecordedAtMs[outpointKey(it.outpoint)] ?: System.currentTimeMillis()) }
        }
        taken
    }

    /** The raise was refused: the first try still stands, and so does its change (iOS `restoreOfferedChange`). */
    fun restoreOfferedChange(taken: List<OfferedChange>) {
        if (taken.isEmpty()) return
        val cutoff = System.currentTimeMillis() - PENDING_UTXO_TTL_MS
        synchronized(pendingLock) {
            for (entry in taken) {
                if (entry.recordedAtMs < cutoff) continue
                val list = pendingChangeUtxos.getOrPut(entry.address) { mutableListOf() }
                if (list.none { outpointKey(it.outpoint) == outpointKey(entry.coin.outpoint) }) list.add(entry.coin)
                pendingRecordedAtMs[outpointKey(entry.coin.outpoint)] = entry.recordedAtMs
            }
        }
    }

    /** Another try than these landed: none of their change will ever exist (iOS `dropOfferedChange`). */
    fun dropOfferedChange(txIds: List<String>) {
        txIds.forEach { withdrawOfferedChange(it) }
    }

    /** A raised payment's new try was taken ([SlowSends], iOS `sendReplaced`): the first never lands, so what it left over
     *  follows the new one, offered where the first one's was ([hadOffered]). */
    fun sendReplaced(newTxId: String, transaction: RawTransaction, hadOffered: List<OfferedChange>) {
        if (hadOffered.isEmpty()) return
        val now = System.currentTimeMillis()
        synchronized(pendingLock) {
            for (address in hadOffered.map { it.address }.distinct()) {
                val script = runCatching { KaspaAddress.getScriptPublicKey(address) }.getOrNull() ?: continue
                val list = pendingChangeUtxos.getOrPut(address) { mutableListOf() }
                transaction.outputs.forEachIndexed { index, output ->
                    if (!output.scriptPublicKey.scriptPublicKey.equals(script, ignoreCase = true)) return@forEachIndexed
                    val coin = UtxoEntry(
                        address = address,
                        outpoint = Outpoint(transactionId = newTxId, index = index),
                        utxoEntry = UtxoData(amount = output.amount, scriptPublicKey = ScriptPublicKey(script), blockDaaScore = 0, isCoinbase = false),
                    )
                    if (list.none { outpointKey(it.outpoint) == outpointKey(coin.outpoint) }) list.add(coin)
                    pendingRecordedAtMs[outpointKey(coin.outpoint)] = now
                }
            }
        }
    }

    /** Every input of a signature-rejected send, so the failure names its coin: amount, whether it
     *  was pending (a chained change output) or confirmed, and whether its script is the sender's
     *  own (iOS logSignatureRejection). */
    private fun logSignatureRejection(inputs: List<UtxoEntry>, senderScriptHex: String?) {
        Log.w("KaspaWalletEngine", "Signature rejected - ${inputs.size} input(s):")
        inputs.forEachIndexed { index, utxo ->
            val script = utxo.utxoEntry.scriptPublicKey.scriptPublicKey
            Log.w(
                "KaspaWalletEngine",
                "  input $index ${utxo.outpoint.transactionId.take(16)}:${utxo.outpoint.index} amount=${utxo.utxoEntry.amount} " +
                    "${if (utxo.utxoEntry.blockDaaScore == 0L) "PENDING" else "confirmed"} " +
                    "script=${if (senderScriptHex != null && script.equals(senderScriptHex, ignoreCase = true)) "sender" else "OTHER(${script.length / 2}B)"} " +
                    "coinbase=${if (utxo.utxoEntry.isCoinbase) "yes" else "no"}"
            )
        }
    }

    /** Call after a successful broadcast so the very next send (before this one confirms) doesn't reuse or miss these UTXOs. */
    private fun recordSpend(spentAddress: String, changeAddress: String, spentUtxos: List<UtxoEntry>, changeUtxo: UtxoEntry?) {
        synchronized(pendingLock) {
            val spent = pendingSpentOutpoints.getOrPut(spentAddress) { mutableSetOf() }
            val change = pendingChangeUtxos.getOrPut(changeAddress) { mutableListOf() }
            applySpend(spent, change, spentUtxos, changeUtxo)
            val now = System.currentTimeMillis()
            spentUtxos.forEach { pendingRecordedAtMs[outpointKey(it.outpoint)] = now }
            changeUtxo?.let { pendingRecordedAtMs[outpointKey(it.outpoint)] = now }
        }
        reserveSpentOutpoints(spentUtxos.map { it.outpoint })
    }

    /** The coins ("txid:index") each of the last few sends spent: a quantum-safe setup is followed by them until it lands
     *  (iOS QuantumSafeSetupWatch's `inputs`). */
    private val spentInputsByTx = object : LinkedHashMap<String, List<String>>(16, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>?) = size > 64
    }

    private fun noteSpentInputs(txId: String, inputs: List<String>) = synchronized(spentInputsByTx) { spentInputsByTx[txId.lowercase()] = inputs }

    /** The coins [txId] spent, when it went out through here this run. */
    fun lastSpentInputs(txId: String): List<String> = synchronized(spentInputsByTx) { spentInputsByTx[txId.lowercase()].orEmpty() }

    /** One accepted submit: what it spent and the change it left, for [recordSpend]; [tx] as it went out. */
    private data class SubmittedSend(val txId: String, val spentUtxos: List<UtxoEntry>, val changeUtxo: UtxoEntry?, val tx: RawTransaction)

    /** The node rejections that mean "state mismatch between nodes", not "bad transaction":
     *  the submit node is behind the one that served the UTXO snapshot, or behind a just-
     *  accepted send whose change was chained. Same test as iOS's shouldRetrySendError. */
    private fun isTransientNodeRejection(e: Exception): Boolean {
        val message = e.message?.lowercase() ?: return false
        return message.contains("orphan") || message.contains("already spent")
    }

    /** The node refused an input's signature (kaspad "failed to verify the signature script"),
     *  iOS isSignatureRejection. */
    private fun isSignatureRejection(e: Exception): Boolean =
        e.message?.lowercase()?.contains("signature script") == true

    /**
     * Sends Kaspa to a given address.
     * @param toAddress Recipient Kaspa address.
     * @param amountSompi Amount to send in sompi (1 KAS = 100,000,000 sompi).
     * @param fromAddress Address to source UTXOs/change from — defaults to the identity address
     * (every existing call site keeps working unchanged). [sendSpendingPayment] is the only
     * caller that passes a different value (the current spending address).
     * @param signingPrivateKey Key matching [fromAddress] — must be supplied together whenever
     * [fromAddress] is overridden, since the default [WalletManager.getPrivateKeyBytes] only
     * matches the default identity [fromAddress].
     * @param changeAddress Where leftover change goes — defaults to [fromAddress] (existing
     * behavior). The spending-address flow routes this to a freshly derived *next* address
     * instead, so a payment's change never lands on an address that has been used before.
     * @param feeRateOverride Sompi-per-mass-gram rate to use instead of the network minimum — e.g.
     * from a chat composer's tappable fee. Still floored at
     * [KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM].
     * @param manualUtxos Coin control: spend exactly this fixed set instead of greedily picking
     * enough large UTXOs — resolved by outpoint against the freshly-reconciled `utxos` fetched
     * below, since the caller's selection may be stale (spent by another device, aged out) by
     * the time this actually runs.
     * @param extraFeeSompi A flat extra on top of the mass-priced fee (the Send KAS sheet's Fast /
     * Priority / custom fee, iOS 62c2773) - paid exactly, whichever selector runs.
     * @param senderRedeemScript A quantum-safe (KIP-22) [fromAddress]'s redeem script: pushed
     * after each signature and priced into the fee (iOS `buildPlainTransferTx(senderRedeemScript:)`).
     * Null for every P2PK source.
     * @param excludeCoinbase Spends no coinbase coin, mature or not (iOS `sendWithdrawal` and chat
     * payments). A spending address's own send keeps the mature ones (iOS `sendFromSpendingAddress`).
     * @param confirmedOnly Spends no unconfirmed coin (iOS `sendWithdrawal` and chat payments).
     * @param greedyAmongManual [manualUtxos] are the coins to pick from, not the exact inputs: only
     * what the amount needs of them is spent, largest first (iOS chat payments; a send's coin
     * control spends exactly the picks, iOS `selectManualUtxosForPayment`).
     * @return Result containing the transaction ID or an error.
     */
    suspend fun sendKaspa(
        toAddress: String,
        amountSompi: Long,
        payloadBytes: ByteArray? = null,
        fromAddress: String = walletManager.getAddress(),
        signingPrivateKey: ByteArray = walletManager.getPrivateKeyBytes(),
        changeAddress: String = fromAddress,
        feeRateOverride: Long? = null,
        manualUtxos: List<UtxoEntry>? = null,
        /**
         * When the wallet holds the amount but no fee on top, send the amount reduced by the
         * fee instead of failing. For handshakes: a handshake is recognised by its payload, not
         * its amount, so one carrying a little under 0.2 KAS opens the conversation just as well -
         * and it is the only way an account whose only coin IS a received handshake can ever
         * answer it (iOS buildHandshakeTx's third shape).
         */
        allowReducedAmount: Boolean = false,
        extraFeeSompi: Long = 0L,
        senderRedeemScript: ByteArray? = null,
        excludeCoinbase: Boolean = false,
        confirmedOnly: Boolean = false,
        greedyAmongManual: Boolean = false,
        /**
         * The fee the Review showed. A send built here, from the coins of this moment, that would
         * pay more than this plus [REVIEW_FEE_MARGIN_SOMPI] (its coins changed since the Review: a
         * message spent one, a coin arrived, change too small to keep) sends nothing and fails
         * with [SendFeeChangedException] (iOS d23e6f7a `checkFeeAgainstReview`). Null: no check.
         */
        expectedFeeSompi: Long? = null,
        /** Handed the signed transaction once it is built, before it is submitted: what a
         *  caller needs to tell whether change landed on [changeAddress] ([pays], iOS 9e6d97bf). */
        onBuilt: ((RawTransaction) -> Unit)? = null,
        /** A quantum (KIP-22) source: spends every coin, up to one transaction's input cap
         *  ([KaspaUtxoSelector.quantumSourceCoins]), whatever [manualUtxos] says - the spend puts
         *  its key on chain, and a coin left there would sit behind it (iOS 5d9bb760, audit
         *  2026-12-01 M2). The Review prices the same set. */
        spendEveryCoin: Boolean = false,
        /** Whether an unknown outcome remembers this send's coins, so the next automatic pick
         *  leads with one of them (iOS 46bde0ad `marksUnknownOutcome`, audit 2026-12-01-2 L3).
         *  Null: a send that moves money out of [fromAddress] (an amount, not a handshake, to
         *  another address); a message, a handshake or a self-send never does. */
        marksUnknownOutcome: Boolean? = null,
        /** A regular source's change goes to a fresh address only when the send empties it
         *  (owner, 2026-12-01, iOS 46bde0ad: Manage Addresses only grows when you add an
         *  address). Asked once the coins are picked, only when they are every coin the node
         *  lists on [fromAddress] (less those a send from this app holds,
         *  [SourceEmptiedRule]) and change is left: the address it returns takes the change,
         *  the selection priced again for its script; null keeps it on [changeAddress]. It may
         *  throw to refuse the send (an account switch, audit 2026-12-01-3 S1): nothing has
         *  been broadcast then. */
        freshChangeIfEmptied: (suspend () -> String?)? = null,
        /** Told, with the built transaction, whether it spends every coin its source held
         *  ([SourceEmptiedRule], iOS 46bde0ad `sendEmptiesSource`), and the address its change
         *  goes to. */
        onSourceEmptied: ((emptied: Boolean, changeAddress: String) -> Unit)? = null,
        /** Asked once this send's turn comes (inside [sendMutex], after any send it queued behind):
         *  false sends nothing, with [SendAccountChangedException] (iOS f5def5c8 `expectedSender`,
         *  audit 2026-12-05 L12). */
        stillWanted: (() -> Boolean)? = null,
        /** A payment someone waits on: watched until it's in a block, so a slow one says Still Waiting and its fee can
         *  be raised with the same coins (iOS 47463893 `SlowSends.watch`). Null for messages, vault actions, websites'
         *  sends, kUSDT and the rest that never are. */
        slowSend: SlowSendWatch? = null,
    ): Result<String> = sendMutex.withLock {
        if (stillWanted != null && !stillWanted()) return Result.failure(SendAccountChangedException())
        try {
            // A quantum-safe input carries its redeem script after the signature, so every input
            // is priced at that bigger size.
            val signatureScriptSize = senderRedeemScript
                ?.let { KaspaMass.SCHNORR_SIGNATURE_SCRIPT_LEN + com.kachat.app.util.KnsInscriptionScript.canonicalPushSize(it.size) }
                ?: KaspaMass.SCHNORR_SIGNATURE_SCRIPT_LEN
            // 1. Validate address: well formed, and of the network the app runs on - the script
            //    is built from the payload alone, so a kaspatest: address on mainnet would pay real
            //    KAS to that key's mainnet script (iOS ce20e87, AND-011).
            KaspaAddress.otherNetworkReason(toAddress)?.let { return Result.failure(IllegalArgumentException(it)) }
            if (!isValidAddress(toAddress)) {
                return Result.failure(IllegalArgumentException("Invalid recipient address: $toAddress"))
            }

            val api = networkService.kaspaRestApi.value ?: return Result.failure(IllegalStateException("Network service unavailable"))

            // 2. Fetch UTXOs from node, reconciled against our own not-yet-indexed sends, then drop
            //    immature coinbase (mining rewards can't be spent until matured — see
            //    filterSpendableCoinbase). Mature coinbase and all non-coinbase UTXOs are kept.
            // Node first, REST second: api.kaspa.org rate-limits a burst of sends (HTTP 429) and
            // a node does not - see NodePoolManager.getUtxosByAddress.
            // Only the REST API answered: its coins are never spent, so say no node answered rather
            // than "no coins" (iOS 7d3fc478, audit 2026-12-07-4 L14), its empty answer too (audit
            // 2026-12-08-3 L16: an empty REST answer read as "no coins").
            val fetched = nodePoolManager.getUtxosByAddress(fromAddress)
                ?: return Result.failure(java.io.IOException(NO_NODE_ANSWERED))
            val reconciled = reconcileUtxos(fromAddress, fetched)
            fun spendable(coins: List<UtxoEntry>) = coins.filter {
                (!excludeCoinbase || !it.utxoEntry.isCoinbase) && (!confirmedOnly || it.utxoEntry.blockDaaScore > 0L)
            }
            val allSpendable = spendable(filterSpendableCoinbase(reconciled))
            // Only the chosen coins (still unspent) - the selection picks from these. If every one
            // is gone, refuse: falling back to all coins would spend ones the person deliberately
            // left out (iOS sendPaymentInternal).
            val pickedAmong = if (!spendEveryCoin && greedyAmongManual && !manualUtxos.isNullOrEmpty()) {
                val freshByOutpoint = allSpendable.associateBy { outpointKey(it.outpoint) }
                manualUtxos.mapNotNull { freshByOutpoint[outpointKey(it.outpoint)] }.also {
                    if (it.isEmpty()) {
                        return Result.failure(IllegalStateException(appContext.getString(R.string.selected_utxos_are_no_longer_available_please)))
                    }
                }
            } else null
            val utxos = pickedAmong ?: allSpendable
            if (utxos.isEmpty()) {
                val msg = when {
                    amountSompi > 0 -> "No spendable UTXOs available"
                    reconciled.any { it.utxoEntry.isCoinbase } ->
                        appContext.getString(R.string.these_are_mining_coinbase_rewards_that_havent)
                    else -> "Insufficient funds: No UTXOs found"
                }
                return Result.failure(IllegalStateException(msg))
            }

            // 3. The fee rate (sompi per mass-gram): the network minimum, as iOS prices every send
            // (KaspaFeePolicy.minimumRelayFeePerGramSompi) - the selectors add its 3-sompi buffer.
            // A caller-supplied override is still floored at it.
            val feeRateSompiPerGram = feeRateOverride?.coerceAtLeast(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM)
                ?: KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM

            val recipientScriptHex = KaspaAddress.getScriptPublicKey(toAddress)
            // Where the change goes: [changeAddress], or the fresh address [freshChangeIfEmptied]
            // gave once the send turned out to empty its source (iOS 46bde0ad).
            var changeTo = changeAddress
            var changeScriptHex = KaspaAddress.getScriptPublicKey(changeAddress)
            val fromScriptHex = try { KaspaAddress.getScriptPublicKey(fromAddress) } catch (_: Exception) { null }
            // The node's own listing of the source, for whether a send empties it; asked once.
            var listedOnSource: List<UtxoEntry> = fetched
            var freshChangeAsked = false
            // An emptying send's change moves to the fresh address: true when it did, so the
            // selection is priced again for that script (iOS 46bde0ad, a rebuilt `buildTransfer`).
            suspend fun movedChangeForEmptiedSource(selection: KaspaUtxoSelector.SelectionResult): Boolean {
                val ask = freshChangeIfEmptied ?: return false
                if (freshChangeAsked) return false
                if (selection.refusal != null || selection.noChangeOutput || selection.changeAmount <= 0L) return false
                if (!SourceEmptiedRule.emptiesSource(listedOnSource, selection.selectedUtxos.map { outpointKey(it.outpoint) }.toSet()) { isReserved(it.outpoint) }) return false
                freshChangeAsked = true
                val fresh = ask() ?: return false
                changeTo = fresh
                changeScriptHex = KaspaAddress.getScriptPublicKey(fresh)
                return true
            }

            // One build -> sign -> submit attempt against a fixed candidate set. Split out so
            // the transient-rejection fallback below can rerun the whole attempt against a
            // freshly fetched, confirmed-only input set (iOS buildSignSubmitBroadcast /
            // the 1:1 confirmed-only fallback).
            // The inputs the latest attempt signed, so a signature rejection can name and drop them.
            var attemptInputs: List<UtxoEntry> = emptyList()
            suspend fun attempt(candidates: List<UtxoEntry>): Result<SubmittedSend> {
            val utxos = candidates
            // 4. UTXO selection and fee calculation using Kaspa's real mass model
            // Priced once, and a second time when an emptying send's change moved to a fresh
            // address ([movedChangeForEmptiedSource]).
            var pickedSelection: KaspaUtxoSelector.SelectionResult
            do {
            pickedSelection = if (spendEveryCoin) {
                // Every coin, up to the cap, coin control aside (M2): a fixed set, as Cold Storage's.
                KaspaUtxoSelector.selectManualUtxosAndCalculateFee(
                    utxos = KaspaUtxoSelector.quantumSourceCoins(utxos),
                    amountSompi = amountSompi,
                    feeRateSompiPerGram = feeRateSompiPerGram,
                    recipientScriptLen = recipientScriptHex.length / 2,
                    changeScriptLen = changeScriptHex.length / 2,
                    payloadBytes = payloadBytes,
                    extraFeeSompi = extraFeeSompi,
                    signatureScriptSize = signatureScriptSize,
                    allowNoChangeOutput = true
                )
            } else if (!manualUtxos.isNullOrEmpty() && !greedyAmongManual) {
                val freshByOutpoint = utxos.associateBy { outpointKey(it.outpoint) }
                val resolved = manualUtxos.mapNotNull { freshByOutpoint[outpointKey(it.outpoint)] }
                if (resolved.isEmpty()) {
                    return Result.failure(IllegalStateException(appContext.getString(R.string.selected_utxos_are_no_longer_available_please)))
                }
                KaspaUtxoSelector.selectManualUtxosAndCalculateFee(
                    utxos = resolved,
                    amountSompi = amountSompi,
                    feeRateSompiPerGram = feeRateSompiPerGram,
                    recipientScriptLen = recipientScriptHex.length / 2,
                    changeScriptLen = changeScriptHex.length / 2,
                    payloadBytes = payloadBytes,
                    extraFeeSompi = extraFeeSompi,
                    signatureScriptSize = signatureScriptSize,
                    allowNoChangeOutput = true
                )
            } else {
                KaspaUtxoSelector.selectUtxosAndCalculateFee(
                    utxos = utxos,
                    amountSompi = amountSompi,
                    feeRateSompiPerGram = feeRateSompiPerGram,
                    payloadBytes = payloadBytes,
                    recipientScriptLen = recipientScriptHex.length / 2,
                    changeScriptLen = changeScriptHex.length / 2,
                    extraFeeSompi = extraFeeSompi,
                    signatureScriptSize = signatureScriptSize,
                    allowNoChangeOutput = true,
                    // A message's custom fee (the chat fee pill) is clamped: never below the
                    // network minimum, never above 1 KAS (iOS 83806b3d, MessageFeeLimit).
                    capCustomMessageFee = feeRateOverride != null && amountSompi <= 0
                )
            }
            } while (movedChangeForEmptiedSource(pickedSelection))
            val selectionResult = pickedSelection
            var finalAmount = selectionResult.finalAmount
            var changeAmount = selectionResult.changeAmount
            // A payment that can't go is refused in iOS's words, the amount never trimmed to fit
            // (only a handshake may go reduced, below).
            val refusal = selectionResult.refusal
            if (refusal != null) {
                val reduced = selectionResult.totalSelected - selectionResult.estimatedFee
                if (refusal == KaspaUtxoSelector.Refusal.InsufficientFunds && allowReducedAmount && reduced > 0) {
                    finalAmount = reduced
                    changeAmount = 0L
                } else if (refusal == KaspaUtxoSelector.Refusal.TooManyCoinsForMessage) {
                    // Many small coins plus a big payload: asks for a compound (iOS 83806b3d).
                    return Result.failure(IllegalStateException(appContext.getString(R.string.message_needs_too_many_coins)))
                } else {
                    return Result.failure(KaspaUtxoSelector.SendRefusedException(refusal))
                }
            } else if (selectionResult.totalSelected < selectionResult.requiredAmount) {
                return Result.failure(IllegalStateException("Insufficient funds: Needed ${selectionResult.requiredAmount}, have ${selectionResult.totalSelected}"))
            }
            // A transaction over Kaspa's mass cap gets rejected by the node. Refuse an over-cap input
            // set up front with an actionable message instead of building a doomed transaction. The
            // compound flow feeds inputs in chunks of MAX_INPUTS_PER_TRANSACTION, so it always passes.
            if (selectionResult.selectedUtxos.size > KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION) {
                return Result.failure(IllegalStateException(
                    "This send needs more than ${KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION} inputs. Compound (consolidate) this address's UTXOs first, then try again."
                ))
            }

            // 5. Create transaction outputs (recipient + change).
            // Skip a zero-amount recipient output (e.g. self-stash messages where
            // amountSompi=0) — a 0-value output is non-standard and gets rejected;
            // the full remaining balance goes out via the change output instead.
            val outputs = mutableListOf<RawOutputWithVersion>()
            if (finalAmount > 0) {
                outputs.add(
                    RawOutputWithVersion(
                        amount = finalAmount,
                        scriptPublicKey = ScriptPublicKeyWithVersion(recipientScriptHex, 0)
                    )
                )
            }
            // Whether the change stands as its own output is decided by this transaction's KIP-9
            // storage mass, not a flat floor (see KaspaMass.storageMass). The old 500-sompi rule
            // cut both ways: it emitted change the network rejects (a 0.01 KAS remainder carved
            // from a large coin), and it would have refused nothing that mass allows. Change that
            // does not fit is folded into the fee, as before.
            val inputAmounts = selectionResult.selectedUtxos.map { it.utxoEntry.amount }
            val recipientAmounts = outputs.map { it.amount }
            // Only dust is ever folded (iOS dd4d977): real change that cannot stand as an output
            // means this amount does not fit these coins, and the send is refused rather than
            // paying that change to the network as fee.
            if (selectionResult.storageMassBlocked ||
                (changeAmount > 0 && !KaspaUtxoSelector.changeIsKeptOrFoldable(inputAmounts, recipientAmounts, changeAmount))
            ) {
                return Result.failure(IllegalStateException(KaspaUtxoSelector.SMALL_SEND_MASS_MESSAGE))
            }
            var changeOutputIndex = -1
            // Priced with no change output (a Max send, iOS d1844582): what is left is fee.
            if (changeAmount > 0 && !selectionResult.noChangeOutput && KaspaMass.fitsStorageMass(inputAmounts, recipientAmounts + changeAmount)) {
                changeOutputIndex = outputs.size
                outputs.add(
                    RawOutputWithVersion(
                        amount = changeAmount,
                        scriptPublicKey = ScriptPublicKeyWithVersion(changeScriptHex, 0)
                    )
                )
            }
            if (outputs.isEmpty()) {
                return Result.failure(IllegalStateException("Insufficient funds to cover network fee"))
            }
            if (!KaspaMass.fitsStorageMass(inputAmounts, outputs.map { it.amount })) {
                // Consensus would reject this shape outright ("storage mass larger than max
                // allowed"); say so instead of broadcasting a doomed transaction.
                return Result.failure(IllegalStateException(
                    "This amount is too small to send from the coins available (Kaspa storage-mass limit). Try a larger amount, or consolidate this address first."
                ))
            }

            val payloadHex = payloadBytes?.joinToString("") { "%02x".format(it) }

            val rawTx = RawTransaction(
                inputs = selectionResult.selectedUtxos.map { utxo ->
                    RawInput(previousOutpoint = utxo.outpoint, signatureScript = "")
                },
                outputs = outputs,
                gas = 0,
                payload = payloadHex
            )

            attemptInputs = selectionResult.selectedUtxos
            // 6. Sign transaction with private key (locally)
            val signedTx = KaspaTransactionSigner.signTransaction(
                rawTx = rawTx,
                utxos = selectionResult.selectedUtxos,
                privateKey = signingPrivateKey,
                redeemScript = senderRedeemScript
            )

            // The Review's fee, checked on the transaction as signed: what it spends less what it
            // pays out. More than the Review showed, and nothing is sent (iOS d23e6f7a
            // `checkFeeAgainstReview`).
            if (expectedFeeSompi != null) {
                val inTotal = UtxoMath.total(selectionResult.selectedUtxos.map { it.utxoEntry.amount })
                val outTotal = UtxoMath.total(signedTx.outputs.map { it.amount })
                if (inTotal >= outTotal) {
                    val actualFee = inTotal - outTotal
                    if (actualFee > expectedFeeSompi + REVIEW_FEE_MARGIN_SOMPI) {
                        Log.w("KaspaWalletEngine", "Send would pay $actualFee sompi, the Review showed $expectedFeeSompi: not sent")
                        return Result.failure(SendFeeChangedException(actualFee))
                    }
                }
            }
            onBuilt?.invoke(signedTx)
            onSourceEmptied?.invoke(
                SourceEmptiedRule.emptiesSource(listedOnSource, signedTx.inputs.map { outpointKey(it.previousOutpoint) }.toSet()) { isReserved(it.outpoint) },
                changeTo,
            )

            // 7. Broadcast transaction.
            // The REST gateway (api.kaspa.org POST /transactions) works fine for plain
            // payments but rejects payload-carrying transactions with a false
            // "signature script" failure — the signature is cryptographically valid
            // (verified against official rusty-kaspa test vectors), so the bug is in
            // the REST gateway's JSON-to-RPC payload translation, not the transaction
            // itself. The iOS reference app never uses REST for broadcast either — it
            // submits exclusively over gRPC — so payload-carrying sends go straight to
            // a node via gRPC here, bypassing the REST gateway entirely. Plain payments
            // (no payload) keep using REST since that path is already proven working.
            //
            // allowOrphan: when this send chains onto our own not-yet-confirmed change (the
            // reconciled pending UTXOs above have blockDaaScore == 0), the pooled node this
            // lands on may not have seen the parent transaction yet — with allowOrphan=false
            // it would reject with kaspad's "transaction ... is an orphan, where orphan is
            // disallowed" (the exact failure users saw sending broadcast messages/reactions
            // back-to-back). allowOrphan=true parks it in the node's orphan pool until the
            // parent propagates (sub-second), matching what iOS's broadcast/1:1 send does.
            // And even with confirmed-only inputs, the submit node can briefly lag the node
            // that served the UTXO snapshot: that rejection waits 1.5 s for the parent, submits
            // once more, then lets the node hold it as an orphan (iOS 4eb492f,
            // NodePoolManager.submitWaitingForParent) instead of failing.
            val usesUnconfirmedInputs = selectionResult.selectedUtxos.any { it.utxoEntry.blockDaaScore == 0L }
            // A send that moves money must not sit in a node's orphan pool, so it is never asked to
            // hold one (iOS 4f8e14bb `escalateOrphan: false`); a handshake and a message still are.
            val movesMoney = amountSompi > 0 && !allowReducedAmount
            val allowOrphanSubmit = usesUnconfirmedInputs && !movesMoney
            // EVERY send goes to a node over gRPC first, plain payments included - as iOS does.
            // Plain payments used to POST to the REST gateway alone, and api.kaspa.org
            // rate-limits that too (HTTP 429), so a wallet send failed for the same reason a
            // burst of messages did. The gateway is now only the fallback for a plain payment
            // when no node can be reached at all; a payload send has no REST fallback (the
            // gateway rejects those, see above).
            //
            // Whatever the path, a submit error is only final once the network is asked whether it
            // has this transaction anyway (iOS ad29da9, audit IOS-014): the first submit can be
            // accepted while its answer times out, and the retry below then hears "already in the
            // mempool" for the same transaction - reported as a failure, that invites a resend that
            // pays twice. The id is computed locally, before anything is sent.
            // Only a send moving money out remembers its coins after an unknown outcome (iOS
            // 46bde0ad, audit 2026-12-01-2 L3).
            val remembersOutcome = marksUnknownOutcome ?: (movesMoney && !toAddress.equals(fromAddress, ignoreCase = true))
            val transactionId = nodePoolManager.submitConfirmingKnown(signedTx, api, rememberUnknownOutcome = remembersOutcome) { try {
                try {
                    nodePoolManager.submitWaitingForParent(signedTx, allowOrphan = allowOrphanSubmit, escalateOrphan = !movesMoney)
                } catch (e: Exception) {
                    // Transport-shaped failure (timeout / dead gRPC stream) — NOT a node verdict.
                    // The cached connection can die silently and only gets reaped by the 30s probe
                    // cycle; every send in that window failed after the full timeout while the app
                    // looked connected. Reconnect fresh and retry ONCE. Definitive node rejections
                    // (mass/fee/double-spend) are rethrown untouched — blind-retrying those is wrong.
                    val isTransportFailure = e is kotlinx.coroutines.TimeoutCancellationException ||
                        e is io.grpc.StatusException || e is io.grpc.StatusRuntimeException
                    when {
                        isTransportFailure -> {
                            Log.w("KaspaWalletEngine", "Submit transport failure, reconnecting and retrying once", e)
                            nodePoolManager.refreshBroadcastConnection()
                            try {
                                nodePoolManager.submitWaitingForParent(signedTx, allowOrphan = allowOrphanSubmit, escalateOrphan = !movesMoney)
                            } catch (e2: Exception) {
                                if (e2 is kotlinx.coroutines.CancellationException &&
                                    e2 !is kotlinx.coroutines.TimeoutCancellationException
                                ) throw e2
                                // The first submit may have reached a node and lost its answer: a
                                // retry failing some other way keeps that, so the outcome stays
                                // unknown instead of Failed with Try Again, which could pay twice.
                                val passOn = SubmitConfirmation.keepLostAnswer(e, e2)
                                // Payload-carrying sends have no REST fallback (the REST gateway
                                // rejects them, see the broadcast comment above), so when the pool
                                // has already concluded the whole network blocks gRPC, surface that
                                // honestly instead of a raw DEADLINE_EXCEEDED string - unless an
                                // answer may have been lost, which is not a failure to report.
                                if (payloadBytes != null && nodePoolManager.nodeConnectionsBlocked.value &&
                                    !SubmitConfirmation.isLostAnswer(passOn)
                                ) {
                                    throw IllegalStateException(
                                        "No Kaspa node is reachable on this network. Node connections appear blocked, so the message could not be sent.",
                                        e2
                                    )
                                }
                                throw passOn
                            }
                        }
                        else -> throw e
                    }
                }
            } catch (e: Exception) {
                // A plain payment can still reach the network through the REST gateway when
                // every node attempt was transport-shaped (nothing answered). A node's verdict
                // on the transaction itself is final and is not second-guessed over REST.
                val transportShaped = e is kotlinx.coroutines.TimeoutCancellationException ||
                    e is io.grpc.StatusException || e is io.grpc.StatusRuntimeException
                if (payloadBytes == null && transportShaped) {
                    Log.w("KaspaWalletEngine", "No node answered the submit, falling back to the REST gateway", e)
                    try {
                        api.postTransaction(PostTransactionRequest(signedTx)).transactionId
                    } catch (restError: Exception) {
                        if (restError is kotlinx.coroutines.CancellationException &&
                            restError !is kotlinx.coroutines.TimeoutCancellationException
                        ) throw restError
                        // A node attempt whose answer was lost stays an unknown outcome, as above.
                        throw SubmitConfirmation.keepLostAnswer(e, restError)
                    }
                } else {
                    throw e
                }
            } }

            val changeUtxo = if (changeOutputIndex >= 0) {
                UtxoEntry(
                    address = changeTo,
                    outpoint = Outpoint(transactionId = transactionId, index = changeOutputIndex),
                    utxoEntry = UtxoData(
                        amount = changeAmount,
                        scriptPublicKey = ScriptPublicKey(changeScriptHex),
                        blockDaaScore = 0,
                        isCoinbase = false
                    )
                )
            } else null
            return Result.success(SubmittedSend(transactionId, selectionResult.selectedUtxos, changeUtxo, signedTx))
            }

            val submitted = try {
                attempt(utxos)
            } catch (e: Exception) {
                // A real cancellation is never retried or turned into a result (audit 2026-11-25 P3).
                if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
                // The node pool's submit node can be a few seconds behind the node that served
                // the UTXO snapshot, or behind a just-accepted send whose change was chained.
                // It then rejects with kaspad's raw "orphan" / "already spent" text - a
                // transient state mismatch, not a user error. Retry ONCE with a freshly fetched,
                // confirmed-only input set before giving up, exactly as iOS does. Coin control
                // fixed the inputs on purpose, so it is left to its own verdict.
                // A signature rejection (kaspad "failed to verify the signature script") runs the
                // same fallback: the pending coins that attempt signed are dropped first, and
                // every input is logged (iOS ca53cd1).
                val signatureRejected = isSignatureRejection(e)
                if (signatureRejected) {
                    logSignatureRejection(attemptInputs, fromScriptHex)
                    dropPendingChange(fromAddress, attemptInputs.filter { it.utxoEntry.blockDaaScore == 0L })
                }
                if (!(isTransientNodeRejection(e) || signatureRejected) || !manualUtxos.isNullOrEmpty() || spendEveryCoin) throw e
                // Not for a send that moves money (audit 2026-11-27 A7): after a Not confirmed
                // payment its inputs are given back so a resend conflicts with it, and "already
                // spent" is that conflict - rebuilding from other coins let both land and paid
                // twice. The person sees the error and can try again once the coins settle.
                if (!SendRetryRule.mayRebuildAfterRejection(amountSompi, signatureRejected)) throw e
                val refetched = nodePoolManager.getUtxosByAddress(fromAddress) ?: api.getUtxos(fromAddress).markedFromRest()
                listedOnSource = refetched
                val confirmedCoins = spendable(filterSpendableCoinbase(reconcileUtxos(fromAddress, refetched)))
                    .filter { it.utxoEntry.blockDaaScore > 0L }
                if (confirmedCoins.isEmpty()) throw e
                Log.w("KaspaWalletEngine", "Submit rejected (${e.message}), retrying once with confirmed-only inputs")
                attempt(confirmedCoins)
            }.getOrElse { return Result.failure(it) }

            recordSpend(fromAddress, changeTo, submitted.spentUtxos, submitted.changeUtxo)
            noteSpentInputs(submitted.txId, submitted.spentUtxos.map { "${it.outpoint.transactionId}:${it.outpoint.index}" })
            slowSend?.let { watch ->
                runCatching {
                    slowSends.get().watch(
                        submitted.tx, submitted.txId, submitted.spentUtxos,
                        sources = watch.sourceIndex?.let { mapOf(fromAddress to it) } ?: emptyMap(),
                        owner = watch.owner, recipient = toAddress, chat = watch.chat, keepsAmount = watch.keepsAmount,
                    )
                }.onFailure { Log.w("KaspaWalletEngine", "Couldn't watch ${submitted.txId.take(12)}: ${it.message}") }
            }
            Result.success(submitted.txId)
        } catch (e: Exception) {
            // The caller's coroutine was cancelled (the screen went, mid-submit): thrown, never a
            // plain failure, since the transaction may already be on the network. Callers treat it
            // as an unknown outcome (audit 2026-11-25 P3, as SubmitConfirmation does).
            if (e is kotlinx.coroutines.CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            Log.e("KaspaWalletEngine", "Error sending Kaspa", e)
            Result.failure(e)
        }
    }

    /**
     * A chat payment whose From is one of the spending addresses (iOS 6333dd3
     * `sendPaymentInternal(sourceSpendingIndex:)`): spent from [sourceSpendingIndex]'s address and
     * signed with that address's own key. The coins are picked the normal way - the largest
     * first, just enough for the amount and fee, at most
     * [KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION] - or, with coin control, exactly the picked
     * ones; whatever is not spent stays on the source address. A quantum source spends every coin
     * it can, up to the input cap (iOS 5d9bb760, audit 2026-12-01 M2). The change goes to a never-used
     * quantum-safe (KIP-22) address, checked on chain first ([WalletManager.verifyFreshQuantumIndex]
     * with [isAddressUsed]); when it can't be derived a legacy source takes the change back, a
     * quantum source fails the send (IOS-104 / AND-052). It is
     * revealed (listed in Manage Addresses) once the send succeeds; it is never made the primary - nothing rotates a primary any more. A quantum source
     * spends with its redeem script after each signature, and is marked spent (its shield comes
     * off) once the network takes it. A failed/rejected send moves nothing, safe to retry.
     */
    suspend fun sendSpendingPayment(
        toAddress: String,
        amountSompi: Long,
        sourceSpendingIndex: Int,
        feeRateOverride: Long? = null,
        /** The payment's `kchat:1:pay:` payload when it carries a memo (see
         *  [com.kachat.app.util.MessageProtocol.buildPaymentPayload]); null for a plain payment. */
        payloadBytes: ByteArray? = null,
        /** Coin control: pick only among these coins of the source address (resolved against the
         *  fresh fetch in [sendKaspa]). null = automatic selection. */
        manualUtxos: List<UtxoEntry>? = null,
        /** Fast / Priority / custom extra on top of the base fee, paid exactly. */
        extraFeeSompi: Long = 0L,
        /** Whether an address already has on-chain history (WalletService.spendingAddressUsedState;
         *  null = can't tell): the fresh change slot is checked with it first (iOS da2c8e2). */
        isAddressUsed: suspend (String) -> Boolean?,
        /** The fee the Review showed, held to as in [sendKaspa] (iOS 4f8e14bb `checkFeeAgainstReview`
         *  on a chat payment). Null: no check. */
        expectedFeeSompi: Long? = null,
        /** Watched until it's in a block ([sendKaspa]'s), its coins signed by [sourceSpendingIndex]. */
        slowSend: SlowSendWatch? = null,
    ): Result<String> {
        // The account the source is derived from: its change slot is probed and picked there too
        // (iOS fb2323e, IOS-109 / AND-056 follow-up).
        val owner = walletManager.getActiveAccount()?.address
        val sourceSpendingAddress = walletManager.deriveSpendingAddress(sourceSpendingIndex)
        val spendingPrivateKey = walletManager.getSpendingPrivateKeyBytes(sourceSpendingIndex)
        // A quantum-safe source (KIP-22) spends with its redeem script pushed after the signature.
        val isQuantumSource = WalletManager.isQuantumIndex(sourceSpendingIndex)
        val senderRedeemScript = if (isQuantumSource) {
            walletManager.quantumRedeemScript(sourceSpendingIndex)
                ?: return Result.failure(IllegalStateException(appContext.getString(R.string.could_not_derive_the_quantum_addresss_key)))
        } else null
        // Change always lands on a brand-new quantum-safe slot (iOS `nextFreshQuantumIndex`):
        // never an address used before, and its key stays hidden until IT spends. Picked now,
        // revealed only once the network takes the send - a failed send burns no slot - and held
        // as in flight meanwhile, so a concurrent send or Request Payment reservation can't get
        // the same one. The slot is checked on chain first: one that already has history (used
        // from another device, or past where a restore looked) is skipped (iOS
        // `verifiedFreshQuantumIndex`, IOS-101 / AND-049). Slot and address both come from the
        // account the source was derived from, whichever is active once the probe returns (iOS
        // fb2323e `verifiedFreshQuantumSlot`, IOS-109 / AND-056 follow-up).
        // A quantum source always takes one; a regular source only when the send empties it,
        // else its change comes back to it (owner, 2026-12-01, iOS 46bde0ad: Manage Addresses
        // only grows when you add an address), decided once the coins are known
        // ([freshChangeIfEmptied] below).
        suspend fun claimSlot(): WalletManager.QuantumChangePick? {
            // claimed for the account this send started on, refused after a switch: the change
            // can't land on the other account's slot (iOS 46bde0ad `claimFreshChangeSlot(owner:)`,
            // audit 2026-12-01-3 S1). Nothing has been broadcast by then.
            if (owner == null || walletManager.getActiveAccount()?.address != owner) {
                throw IllegalStateException(appContext.getString(R.string.not_sent_you_switched_accounts))
            }
            val picked = walletManager.verifiedFreshQuantumChange(owner = owner, isUsed = isAddressUsed) ?: return null
            if (picked.index == sourceSpendingIndex || picked.address.equals(sourceSpendingAddress, ignoreCase = true)) {
                walletManager.finishQuantumChangePick(picked, reveal = false)
                return null
            }
            return picked
        }
        var pick: WalletManager.QuantumChangePick? = if (isQuantumSource) {
            try { claimSlot() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return Result.failure(e) }
        } else null
        // If it can't be derived a quantum source's spend would reveal its key with change back
        // on it - the send stops instead (iOS da2c8e2, IOS-104 / AND-052).
        if (pick == null && isQuantumSource) {
            return Result.failure(IllegalStateException(appContext.getString(com.kachat.app.R.string.quantum_next_address_failed)))
        }
        // Set once the transaction is built: a send with no change (Max) leaves the fresh slot
        // unrevealed, so no empty quantum address appears (iOS 9e6d97bf `changeLanded`).
        var changeLanded = false
        // the send spent every coin its source held (iOS 46bde0ad `sourceEmptied`)
        var sourceEmptied = false
        var spentOutpoints: Set<String> = emptySet()
        val result = try {
            sendKaspa(
                toAddress = toAddress,
                amountSompi = amountSompi,
                payloadBytes = payloadBytes,
                fromAddress = sourceSpendingAddress,
                signingPrivateKey = spendingPrivateKey,
                changeAddress = pick?.address ?: sourceSpendingAddress,
                feeRateOverride = feeRateOverride,
                // Coin control: only the chosen coins are spent (iOS 62c2773). Otherwise the normal
                // largest-first selection, as a chatting-address payment - the fee preview and Max
                // price the same coins (ChatViewModel.paymentFeeInputs / paymentMaxCoins). A
                // quantum source spends every confirmed coin, up to the cap, whatever coin control
                // picked: the spend makes its key public (iOS 5d9bb760, audit 2026-12-01 M2).
                manualUtxos = manualUtxos.takeUnless { isQuantumSource },
                spendEveryCoin = isQuantumSource,
                extraFeeSompi = extraFeeSompi,
                senderRedeemScript = senderRedeemScript,
                // A chat payment, from whichever address (iOS sendPaymentInternal): only confirmed
                // coins, picked greedily among coin control's; no mining reward, except that a
                // quantum source spends its mature ones too (iOS 46bde0ad `quantumSendSet`, audit
                // 2026-12-01-2 L2): a coin left there would sit behind the key the spend reveals.
                excludeCoinbase = !isQuantumSource,
                confirmedOnly = true,
                greedyAmongManual = true,
                expectedFeeSompi = expectedFeeSompi,
                // a payment to someone else: its coins lead the next pick after an unknown outcome
                marksUnknownOutcome = true,
                freshChangeIfEmptied = if (isQuantumSource) null else suspend { claimSlot()?.also { pick = it }?.address },
                onSourceEmptied = { emptied, _ -> sourceEmptied = emptied },
                onBuilt = { tx ->
                    changeLanded = pick?.let { tx.pays(it.address) } == true
                    spentOutpoints = tx.inputs.map { outpointKey(it.previousOutpoint) }.toSet()
                },
                slowSend = slowSend?.copy(sourceIndex = sourceSpendingIndex),
            )
        } catch (e: Throwable) {
            // Interrupted with the outcome unknown: watched but hidden until it holds Kaspa, as
            // nothing is replaced on an outcome nobody knows (iOS 46bde0ad `shown: false`) - when
            // change was on it at all.
            pick?.let {
                if (changeLanded) walletManager.revealSpendingAddress(it.walletAddress, it.index, shown = false)
                walletManager.finishQuantumChangePick(it, reveal = false)
            }
            // cancelled mid-submit: it may have gone, so the key may be on chain (audit 2026-11-25 P3)
            if (e is kotlinx.coroutines.CancellationException && isQuantumSource) {
                walletManager.markQuantumAddressSpent(sourceSpendingAddress, owner = owner)
            }
            throw e
        }
        // Revealed, not made primary (iOS revealSpendingAddress), only when the send went
        // through; a failed send gives it back. Both writes go to the account this send started
        // on (the pick's own, and [owner]), even if another is active by now; nothing once it was
        // removed (iOS ca09dd0, IOS-109 / AND-056).
        // An unknown outcome counts as sent here: the change may be on that slot, and the key on chain.
        val mayHaveGone = result.isSuccess || result.exceptionOrNull() is SendOutcomeUnknownException
        pick?.let { slot ->
            if (result.isSuccess && changeLanded) {
                // Emptied, the source is replaced by the change's new address (named after it,
                // primary and Tips From moved, the source hidden as waiting); else the new one is
                // listed beside it (iOS 46bde0ad `settleSpendingChange`). Settled before the
                // in-flight hold goes, so nothing else is handed the slot meanwhile.
                try {
                    changeSettler.get().settle(
                        sourceIndex = sourceSpendingIndex, changeIndex = slot.index, sourceEmptied = sourceEmptied,
                        owner = slot.walletAddress, sourceAddress = sourceSpendingAddress, spentOutpoints = spentOutpoints,
                    )
                } catch (e: kotlinx.coroutines.CancellationException) {
                    walletManager.revealSpendingAddress(slot.walletAddress, slot.index)
                    walletManager.finishQuantumChangePick(slot, reveal = false)
                    throw e
                } catch (e: Exception) {
                    walletManager.revealSpendingAddress(slot.walletAddress, slot.index)
                }
            } else if (mayHaveGone && changeLanded) {
                // an unknown outcome: watched but hidden until it holds Kaspa (iOS 46bde0ad)
                walletManager.revealSpendingAddress(slot.walletAddress, slot.index, shown = false)
            }
            walletManager.finishQuantumChangePick(slot, reveal = false)
        }
        // Tips From follows the change in [SpendingChangeSettler.settle] above (iOS 46bde0ad
        // `followChange`, audit 2026-12-01-2 M4), only for an accepted send.
        // a spend reveals the key for good: the shield comes off (KIP-22)
        if (mayHaveGone && isQuantumSource) walletManager.markQuantumAddressSpent(sourceSpendingAddress, owner = owner)
        return result
    }

    /**
     * The balance at [address] as the node sees it - the sum of every UTXO there, exactly how
     * iOS's WalletManager.refreshBalance computes it - or null when no node can answer, so the
     * caller can fall back to the REST gateway. The gateway rate-limits a burst (HTTP 429),
     * and a balance refresh that silently fails is a header that never moves after a send.
     */
    // MARK: - Multi Send (iOS 01fb2214 `ChatService+MultiSend`, owner 2026-12-15)

    /** One of the addresses a Multi Send may spend from: the Chatting Address ([spendingIndex] null) or a spending one. */
    data class MultiSendPick(val address: String, val spendingIndex: Int?) {
        val isChatting: Boolean get() = spendingIndex == null
        val isQuantum: Boolean get() = spendingIndex?.let { WalletManager.isQuantumIndex(it) } == true
    }

    /** The picked addresses' coins as a node says, and what the node listed on each (for whether a send empties one). */
    class MultiSendRead(val sources: List<com.kachat.app.util.MultiSendSource>, val listed: Map<String, List<UtxoEntry>>)

    /**
     * The picked addresses' coins, each read from a node (iOS `multiSendSources`): the Chatting Address its confirmed,
     * ripe coins (as its sends spend), a spending address its free ripe ones, the unripe mining rewards counted as left
     * behind (a quantum one's key goes on chain).
     */
    suspend fun multiSendSources(picks: List<MultiSendPick>): MultiSendRead {
        val sources = ArrayList<com.kachat.app.util.MultiSendSource>()
        val listed = HashMap<String, List<UtxoEntry>>()
        for (pick in picks) {
            val fetched = nodePoolManager.getUtxosByAddress(pick.address) ?: throw java.io.IOException(NO_NODE_ANSWERED)
            listed[pick.address] = fetched
            val free = reconcileUtxos(pick.address, fetched)
            val ripe = filterSpendableCoinbase(free)
            val coins = if (pick.isChatting) ripe.filter { it.utxoEntry.blockDaaScore > 0L && !it.utxoEntry.isCoinbase } else ripe
            sources += com.kachat.app.util.MultiSendSource(
                address = pick.address,
                isQuantum = pick.isQuantum,
                isChatting = pick.isChatting,
                coins = coins,
                unspendable = if (pick.isChatting) 0 else free.size - ripe.size,
                scriptLen = runCatching { KaspaAddress.getScriptPublicKey(pick.address).length / 2 }
                    .getOrDefault(com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN),
            )
        }
        return MultiSendRead(sources, listed)
    }

    /** What went out ([sendMulti]): the transaction, the coins it spent, and whether it empties [plan]'s change owner. */
    class MultiSendResult(
        val txId: String,
        val plan: com.kachat.app.util.MultiSendPlan,
        val changeOwnerEmptied: Boolean,
    )

    /**
     * Sends a Multi Send (iOS `ChatService.sendMulti`): queued behind every other send, priced again from the coins of
     * this moment and refused when it would pay more than the Review showed ([expectedFeeSompi]) or leave other addresses
     * than it listed ([expectedFrom]). [signers] each address's key (a quantum one's redeem script too); [claimFreshChange]
     * a fresh quantum slot for change that can't go back onto a key this send reveals, asked only when needed; it may
     * throw to refuse (nothing is sent then). [stillOwner]: false sends nothing ([SendAccountChangedException]).
     */
    suspend fun sendMulti(
        picks: List<MultiSendPick>,
        toAddress: String,
        amountSompi: Long,
        extraFeeSompi: Long,
        expectedFeeSompi: Long?,
        expectedFrom: Set<String>?,
        signers: () -> Map<String, com.kachat.app.util.MultiSendPlanner.Signer>,
        claimFreshChange: suspend () -> WalletManager.QuantumChangePick?,
        stillOwner: () -> Boolean,
        onBuilt: (com.kachat.app.util.MultiSendPlan, WalletManager.QuantumChangePick?) -> Unit,
        /** The account it goes from: watched until it's in a block, so a slow one can have its fee raised (iOS
         *  `ChatService.sendMulti` -> `SlowSends.watch`). Null: not watched. */
        slowSendOwner: String? = null,
    ): MultiSendResult = sendMutex.withLock {
        if (!stillOwner()) throw SendAccountChangedException()
        KaspaAddress.otherNetworkReason(toAddress)?.let { throw IllegalArgumentException(it) }
        require(isValidAddress(toAddress)) { "Invalid recipient address: $toAddress" }
        val api = networkService.kaspaRestApi.value ?: throw IllegalStateException(COIN_FETCH_NOT_CONNECTED)
        val keys = signers()
        val read = multiSendSources(picks)
        val recipientScript = KaspaAddress.getScriptPublicKey(toAddress)
        val plan = com.kachat.app.util.MultiSendPlanner.plan(
            read.sources, amountSompi, recipientScript.length / 2, extraFeeSompi,
            leadingOutpoint = com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.leading(read.sources.flatMap { it.coins }),
        )
        val used = plan.coins.map { it.address }.toSet()
        // the Review lists who pays: other addresses than those, and it's shown again first (iOS audit 2026-12-17 M3)
        if (expectedFrom != null && expectedFrom != used) throw SendFeeChangedException(plan.feeSompi)
        val revealed = picks.filter { it.isQuantum && it.address in used }
        // a quantum-protected address can't pay itself: the send puts its key on chain
        if (revealed.any { it.address.equals(toAddress, ignoreCase = true) }) {
            throw IllegalStateException(appContext.getString(R.string.a289_quantum_pays_itself))
        }
        val fresh = if (plan.changeGoesToFresh) {
            claimFreshChange() ?: throw IllegalStateException(appContext.getString(R.string.quantum_next_address_failed))
        } else null
        run {
            val tx = com.kachat.app.util.MultiSendPlanner.build(plan, toAddress, fresh?.address ?: plan.changeOwner, keys)
            // what the Review showed: a send rebuilt here that would pay more doesn't go (iOS `checkFeeAgainstReview`)
            if (expectedFeeSompi != null) {
                val inTotal = UtxoMath.total(plan.coins.map { it.utxo.utxoEntry.amount })
                val outTotal = UtxoMath.total(tx.outputs.map { it.amount })
                if (inTotal >= outTotal && inTotal - outTotal > expectedFeeSompi + REVIEW_FEE_MARGIN_SOMPI) {
                    throw SendFeeChangedException(inTotal - outTotal)
                }
            }
            // checked again after the reads above
            if (!stillOwner()) throw SendAccountChangedException()
            // whether it spends every coin the change owner holds, judged before its coins are held out of every pick
            val ownerListed = plan.changeOwner?.let { read.listed[it] }
            val emptied = ownerListed != null &&
                SourceEmptiedRule.emptiesSource(ownerListed, plan.estimate.spentOutpoints) { isReserved(it.outpoint) }
            onBuilt(plan, fresh)
            Log.i("KaspaWalletEngine", "Submitting a multi send: ${plan.coins.size} coins from ${used.size} addresses")
            val rememberOutcome = used.none { it.equals(toAddress, ignoreCase = true) }
            val txId = nodePoolManager.submitConfirmingKnown(tx, api, rememberUnknownOutcome = rememberOutcome) {
                try {
                    nodePoolManager.submitWaitingForParent(tx, allowOrphan = false, escalateOrphan = false)
                } catch (e: Exception) {
                    val isTransportFailure = e is kotlinx.coroutines.TimeoutCancellationException ||
                        e is io.grpc.StatusException || e is io.grpc.StatusRuntimeException
                    if (!isTransportFailure) throw e
                    nodePoolManager.refreshBroadcastConnection()
                    try {
                        nodePoolManager.submitWaitingForParent(tx, allowOrphan = false, escalateOrphan = false)
                    } catch (e2: Exception) {
                        if (e2 is kotlinx.coroutines.CancellationException && e2 !is kotlinx.coroutines.TimeoutCancellationException) throw e2
                        throw SubmitConfirmation.keepLostAnswer(e, e2)
                    }
                }
            }
            // each address's coins as spent; the change offered to the next send from where it went
            val changeTo = fresh?.address ?: plan.changeOwner
            val changeScript = changeTo?.let { runCatching { KaspaAddress.getScriptPublicKey(it) }.getOrNull() }
            val changeUtxo = if (plan.change > 0 && changeTo != null && changeScript != null && tx.outputs.size > 1) {
                UtxoEntry(changeTo, Outpoint(txId, 1), UtxoData(plan.change, ScriptPublicKey(changeScript), 0, false))
            } else null
            for ((address, coins) in plan.coins.groupBy { it.address }) {
                val ownChange = changeUtxo?.takeIf { changeTo.equals(address, ignoreCase = true) }
                recordSpend(address, changeTo ?: address, coins.map { it.utxo }, ownChange)
            }
            if (changeUtxo != null && plan.coins.none { it.address.equals(changeTo, ignoreCase = true) }) {
                recordSpend(changeTo!!, changeTo, emptyList(), changeUtxo)
            }
            // watched until it's in a block, each address's spending index with it (iOS `ChatService.sendMulti` -> `SlowSends.watch`)
            slowSendOwner?.let { owner ->
                runCatching {
                    slowSends.get().watch(
                        tx, txId, plan.coins.map { it.utxo },
                        sources = picks.mapNotNull { pick -> pick.spendingIndex?.let { pick.address to it } }.distinctBy { it.first.lowercase() }.toMap(),
                        owner = owner, recipient = toAddress,
                    )
                }.onFailure { Log.w("KaspaWalletEngine", "Couldn't watch ${txId.take(12)}: ${it.message}") }
            }
            MultiSendResult(txId, plan, emptied)
        }
    }

    suspend fun nodeBalance(address: String): Long? =
        // A total that is not a real value (a broken node, IOS-020) reads as "no answer", so
        // the caller asks the REST gateway instead.
        nodePoolManager.getUtxosByAddress(address)?.let { UtxoMath.checkedTotal(it.map { u -> u.utxoEntry.amount }) }

    /** Whether [address] holds anything now, as a node says it; null when none answered. Never the REST API's word (iOS
     *  f4e704f4 `freshAddressUsedState`). */
    suspend fun nodeHoldsCoins(address: String): Boolean? =
        nodePoolManager.getUtxosByAddressesFromNodes(listOf(address))?.isNotEmpty()

    /** Each address's balance as a node says it (an address holding nothing is absent), or null when none answered or a
     *  total isn't a real value. A coin sent without its address is placed by its script (iOS 03fbc59c). */
    suspend fun nodeBalancesByAddress(addresses: List<String>): Map<String, Long>? {
        val coins = nodePoolManager.getUtxosByAddressesFromNodes(addresses) ?: return null
        val grouped = com.kachat.app.services.covenants.UtxosByAddress.group(coins, addresses)
        val out = mutableMapOf<String, Long>()
        for (address in addresses) {
            val held = grouped[address.lowercase()] ?: continue
            out[address] = UtxoMath.checkedTotal(held.map { it.utxoEntry.amount }) ?: return null
        }
        return out
    }

    /** [nodeBalance] of a whole set of addresses, in one call (iOS WalletView.loadSpendingTotal),
     *  or null when no node can answer. */
    suspend fun nodeBalance(addresses: List<String>): Long? =
        try {
            UtxoMath.checkedTotal(nodePoolManager.getBroadcastConnection().getUtxosByAddresses(addresses).map { it.utxoEntry.amount })
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            // The node's own request timeout: a failed node, so the caller asks REST instead.
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("KaspaWalletEngine", "Node balance fetch failed: ${e.message}")
            null
        }

    /**
     * The coins a spending address's Compound can merge (iOS `maxConsolidatableChunk`): every coin
     * but immature coinbase. Throws when there are none, saying whether they are still maturing,
     * and when the node could not be asked ([fetchUtxosOrThrow]).
     */
    suspend fun fetchCompoundUtxosOrThrow(address: String): List<UtxoEntry> {
        val api = networkService.kaspaRestApi.value ?: throw IllegalStateException(COIN_FETCH_NOT_CONNECTED)
        // never spent from a REST-only read (iOS 7d3fc478, audit 2026-12-07-4 L14), an empty one included (audit
        // 2026-12-08-3 L16)
        val fetched = nodePoolManager.getUtxosByAddress(address) ?: throw java.io.IOException(NO_NODE_ANSWERED)
        val reconciled = reconcileUtxos(address, fetched)
        val spendable = filterSpendableCoinbase(reconciled)
        if (spendable.isEmpty()) {
            throw IllegalStateException(
                if (reconciled.any { it.utxoEntry.isCoinbase }) {
                    appContext.getString(R.string.these_are_mining_coinbase_rewards_that_havent_2)
                } else {
                    "No spendable UTXOs available"
                }
            )
        }
        return spendable
    }

    /**
     * Whether a node lists a plain coin on [address] that isn't a mining reward, the coins sends from this app hold included:
     * with none spendable, everything there is on its way somewhere, and that passes by itself (iOS 0c5a227d
     * `withdrawalSpendableUtxos`, 2026-12-17). False when no node answered.
     */
    suspend fun listsCoinOnItsWay(address: String): Boolean {
        val listed = nodePoolManager.getUtxosByAddress(address) ?: return false
        return listed.any { it.utxoEntry.isPlainSpendable && !it.utxoEntry.isCoinbase }
    }

    /**
     * Coin control's data source — mirrors [ColdStorageSendEngine.fetchUtxos], but routed
     * through [reconcileUtxos] too so a UTXO this engine already knows is pending-spent (from a
     * send that hasn't hit the REST indexer yet) doesn't show up as selectable in the first
     * place, rather than only being caught later at send time.
     */
    /**
     * Whether a live read finds Kaspa on [address] beyond the coins sends from this app hold (iOS
     * 46bde0ad `liveFunded`, audit 2026-12-01-3 S3): what brings a receive address hidden while it
     * waited back on Manage Addresses. A source a send just emptied still lists the coins it spent
     * until that is in a block, and the REST balance lags the same way. Null when nothing answered.
     */
    suspend fun holdsUnreservedKaspa(address: String): Boolean? {
        val listed = try {
            val api = networkService.kaspaRestApi.value
            nodePoolManager.getUtxosByAddress(address) ?: api?.getUtxos(address)?.markedFromRest() ?: return null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return null
        }
        val spentHere = synchronized(pendingLock) { pendingSpentOutpoints[address]?.toSet().orEmpty() }
        return listed.any { it.utxoEntry.amount > 0L && !isReserved(it.outpoint) && outpointKey(it.outpoint) !in spentHere }
    }

    /**
     * Every coin listed on [address] less those a send from this app holds, mining rewards
     * whatever their age and coins not yet in a block included (iOS `unreservedUtxos(utxos)`):
     * what a quantum source's send leaves behind is counted against it (iOS 46bde0ad
     * `quantumSendSet`, audit 2026-12-01-2 L2), and whether a send empties its source is told
     * from it. Throws when nothing could be asked, as [fetchUtxosOrThrow].
     */
    suspend fun fetchListedUtxosOrThrow(address: String, nodeOnly: Boolean = false): List<UtxoEntry> {
        val api = networkService.kaspaRestApi.value ?: throw IllegalStateException(COIN_FETCH_NOT_CONNECTED)
        // REST-read coins kept (counted, never spent: [unreservedUtxos], iOS 7d3fc478). [nodeOnly]: a node's answer or
        // a throw, where an empty REST answer would decide something for good (iOS 7612c310, audit 2026-12-08-6 L16)
        val fetched = nodePoolManager.getUtxosByAddress(address)
            ?: if (nodeOnly) throw java.io.IOException(NO_NODE_ANSWERED) else api.getUtxos(address).markedFromRest()
        return fetched.filterNot { isReserved(it.outpoint) }
    }

    suspend fun fetchUtxos(address: String): List<UtxoEntry> {
        return try {
            fetchUtxosOrThrow(address)
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * [fetchUtxos], but a node that could not be asked (no REST client yet, or the request
     * failed) throws instead of reading as an empty address - what coin control needs to say
     * "Couldn't load the coins" rather than "No UTXOs found" (iOS `CoinControlView.loadError`).
     */
    suspend fun fetchUtxosOrThrow(address: String): List<UtxoEntry> {
        val api = networkService.kaspaRestApi.value ?: throw IllegalStateException(COIN_FETCH_NOT_CONNECTED)
        // Only the REST API answered: its coins are never spent ([unreservedUtxos]), so say so rather
        // than read as an empty address (iOS 7d3fc478, audit 2026-12-07-4 L14), its empty answer too
        // (audit 2026-12-08-3 L16).
        val fetched = nodePoolManager.getUtxosByAddress(address) ?: throw java.io.IOException(NO_NODE_ANSWERED)
        return filterSpendableCoinbase(reconcileUtxos(address, fetched))
    }

    /**
     * Coinbase (mining-reward) UTXOs are only spendable once matured: `blockDaaScore +
     * COINBASE_MATURITY < virtualDaaScore` (matches Kaspa consensus, Kaspium, and the iOS app).
     * Non-coinbase UTXOs are always spendable. The virtual DAA score is only fetched when coinbase
     * is actually present, so ordinary (non-mining) addresses pay no extra round trip. If the score
     * can't be fetched, coinbase is kept and the node arbitrates — no worse than before this filter.
     * A mature one is a coin like any other, unmarked, so the Chatting Address spends it too (iOS 47463893
     * `ripened`: it counted them in its balance and never sent them); with no score they stay marked, and a
     * chat payment or a send from the Chatting Address leaves them out.
     */
    private suspend fun filterSpendableCoinbase(utxos: List<UtxoEntry>): List<UtxoEntry> {
        if (utxos.none { it.utxoEntry.isCoinbase }) return utxos
        val virtualDaaScore = try {
            nodePoolManager.getBroadcastConnection().getBlockDagInfo().virtualDaaScore
        } catch (e: Exception) {
            Log.w("KaspaWalletEngine", "Could not fetch virtualDaaScore for coinbase maturity; keeping all UTXOs", e)
            return utxos
        }
        return SlowSendRules.ripened(
            utxos.filter { u ->
                // An overflowing or negative DAA score (a nonsense node value) is not yet mature (IOS-020).
                !u.utxoEntry.isCoinbase || UtxoMath.isMatureCoinbase(u.utxoEntry.blockDaaScore, COINBASE_MATURITY, virtualDaaScore)
            },
            virtualDaaScore,
        )
    }

    /**
     * The network fee a payload-carrying self-send from [fromAddress] would pay right now: the
     * transaction [sendKaspa] would build for `sendKaspa(toAddress = fromAddress, amountSompi = 0,
     * payloadBytes)` - the same coins (reconciled, mature), the same fee rate, the same selection,
     * the same change rule - signed, and never submitted. The fee is what it spends minus what it
     * pays back. The `.kachat` profile record's quote (iOS `KachatNamesActions.profileFee`,
     * KaChat 7e238e5); a send moments later may still pick other coins if the wallet changed.
     */
    suspend fun quotePayloadSelfSendFee(
        payloadBytes: ByteArray,
        fromAddress: String = walletManager.getAddress(),
        signingPrivateKey: ByteArray = walletManager.getPrivateKeyBytes(),
    ): Long = sendMutex.withLock {
        val api = networkService.kaspaRestApi.value ?: throw IllegalStateException("Network service unavailable")
        // iOS 7d3fc478, audit 2026-12-07-4 L14; an empty REST answer too (audit 2026-12-08-3 L16)
        val fetched = nodePoolManager.getUtxosByAddress(fromAddress) ?: throw java.io.IOException(NO_NODE_ANSWERED)
        val utxos = filterSpendableCoinbase(reconcileUtxos(fromAddress, fetched))
        if (utxos.isEmpty()) throw IllegalStateException("Insufficient funds: No UTXOs found")
        val feeRate = KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM
        val scriptHex = KaspaAddress.getScriptPublicKey(fromAddress)
        val selection = selectUtxosAndCalculateFee(
            utxos = utxos,
            amountSompi = 0,
            feeRateSompiPerGram = feeRate,
            payloadBytes = payloadBytes,
            recipientScriptLen = scriptHex.length / 2,
            changeScriptLen = scriptHex.length / 2,
        )
        if (selection.refusal == KaspaUtxoSelector.Refusal.TooManyCoinsForMessage) {
            throw IllegalStateException(appContext.getString(R.string.message_needs_too_many_coins))
        }
        if (selection.totalSelected < selection.requiredAmount) {
            throw IllegalStateException("Insufficient funds: Needed ${selection.requiredAmount}, have ${selection.totalSelected}")
        }
        if (selection.selectedUtxos.size > KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION) {
            throw IllegalStateException(
                "This send needs more than ${KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION} inputs. Compound (consolidate) this address's UTXOs first, then try again."
            )
        }
        // sendKaspa's output rule for a zero amount: no recipient output, the change kept when
        // storage mass allows it, dust folded into the fee, real change that can't stand refused.
        val inputAmounts = selection.selectedUtxos.map { it.utxoEntry.amount }
        val change = selection.changeAmount
        if (selection.storageMassBlocked ||
            (change > 0 && !KaspaUtxoSelector.changeIsKeptOrFoldable(inputAmounts, emptyList(), change))
        ) {
            throw IllegalStateException(KaspaUtxoSelector.SMALL_SEND_MASS_MESSAGE)
        }
        val outputs = if (change > 0 && KaspaMass.fitsStorageMass(inputAmounts, listOf(change))) {
            listOf(RawOutputWithVersion(amount = change, scriptPublicKey = ScriptPublicKeyWithVersion(scriptHex, 0)))
        } else {
            emptyList()
        }
        if (outputs.isEmpty()) throw IllegalStateException("Insufficient funds to cover network fee")
        val rawTx = RawTransaction(
            inputs = selection.selectedUtxos.map { RawInput(previousOutpoint = it.outpoint, signatureScript = "") },
            outputs = outputs,
            gas = 0,
            payload = payloadBytes.joinToString("") { "%02x".format(it) },
        )
        // Signed as the save signs it, so what is quoted is a transaction that would be valid.
        val signed = KaspaTransactionSigner.signTransaction(rawTx = rawTx, utxos = selection.selectedUtxos, privateKey = signingPrivateKey)
        val spent = UtxoMath.total(selection.selectedUtxos.map { it.utxoEntry.amount })
        val back = UtxoMath.total(signed.outputs.map { it.amount })
        maxOf(0L, spent - back)
    }

    /**
     * Submits a transaction that was signed earlier - the phone's own fallback for a scheduled
     * post the indexer never took. Returns the id the node gives it.
     */
    suspend fun submitSignedTransaction(transaction: RawTransaction): String {
        // A submit error is checked against the network before it counts (audit IOS-014).
        val txId = nodePoolManager.submitConfirmingKnown(transaction, networkService.kaspaRestApi.value) {
            nodePoolManager.submitWaitingForParent(transaction, allowOrphan = false)
        }
        try { refreshAfterSubmit(transaction) } catch (_: Exception) {}
        return txId
    }

    /** After a delayed submit: the coins it spent are gone, so nothing may pick them again. */
    private fun refreshAfterSubmit(transaction: RawTransaction) {
        val address = walletManager.getAddress()
        synchronized(pendingLock) {
            val spent = pendingSpentOutpoints.getOrPut(address) { mutableSetOf() }
            val now = System.currentTimeMillis()
            transaction.inputs.forEach { input ->
                val key = outpointKey(input.previousOutpoint)
                spent.add(key)
                pendingRecordedAtMs[key] = now
            }
        }
        reserveSpentOutpoints(transaction.inputs.map { it.previousOutpoint })
    }

    private fun isValidAddress(address: String): Boolean {
        return try {
            // A known prefix and a payload that fits its version, then a script that builds.
            KaspaAddress.isValid(address) && KaspaAddress.getScriptPublicKey(address).isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    private fun selectUtxosAndCalculateFee(
        utxos: List<UtxoEntry>,
        amountSompi: Long,
        feeRateSompiPerGram: Long,
        payloadBytes: ByteArray?,
        recipientScriptLen: Int,
        changeScriptLen: Int
    ) = KaspaUtxoSelector.selectUtxosAndCalculateFee(
        utxos, amountSompi, feeRateSompiPerGram, payloadBytes, recipientScriptLen, changeScriptLen
    )

    companion object {
        /** Kaspa coinbase (mining-reward) maturity, in DAA-score units. Matches Kaspa consensus,
         *  Kaspium, and the iOS app. A coinbase UTXO is spendable once
         *  `blockDaaScore + COINBASE_MATURITY < virtualDaaScore`. */
        const val COINBASE_MATURITY = 1000L

        internal fun outpointKey(outpoint: Outpoint) = "${outpoint.transactionId}:${outpoint.index}"

        /** Within this of the Review's fee a send built at the swipe still goes out (iOS
         *  `reviewFeeMarginSompi`). */
        const val REVIEW_FEE_MARGIN_SOMPI = 1_000L

        /** How long a pending spend / pending change entry is trusted before the chain has to
         *  confirm it (iOS pendingMessageUtxoTTL). */
        private const val PENDING_UTXO_TTL_MS = 120_000L

        /**
         * Pure reconciliation logic (no network/DI dependencies) — mutates [pendingSpentKeys]/
         * [pendingChange] in place to drop entries the fresh fetch confirms are caught up,
         * and returns the fresh list with our own not-yet-indexed spend/change applied.
         */
        internal fun reconcilePendingUtxos(
            freshUtxos: List<UtxoEntry>,
            pendingSpentKeys: MutableSet<String>,
            pendingChange: MutableList<UtxoEntry>,
            /** The fetched address's own script. A pending coin is signed with that address's key,
             *  so only coins locked to it may be offered - one locked elsewhere is rejected by the
             *  network ("false stack entry at end of script execution", iOS ca53cd1). Confirmed
             *  coins are not filtered. Null = no filter. */
            ownScriptHex: String? = null
        ): List<UtxoEntry> {
            val freshKeys = freshUtxos.map { outpointKey(it.outpoint) }.toSet()
            pendingSpentKeys.retainAll(freshKeys)
            pendingChange.removeAll { outpointKey(it.outpoint) in freshKeys }
            val ownChange = if (ownScriptHex == null) pendingChange else pendingChange.filter {
                !it.utxoEntry.isCoinbase && it.utxoEntry.scriptPublicKey.scriptPublicKey.equals(ownScriptHex, ignoreCase = true)
            }
            return freshUtxos.filter { outpointKey(it.outpoint) !in pendingSpentKeys } + ownChange
        }

        /**
         * Pure spend-recording logic — mutates [pendingSpentKeys]/[pendingChange] in place.
         * Critically, a just-spent input must be dropped from [pendingChange] immediately:
         * otherwise a spent synthetic change UTXO stays "available" forever (it can never
         * naturally disappear via [reconcilePendingUtxos]'s fresh-fetch check, since a UTXO
         * spent before it even confirms never shows up as fresh on its own) and keeps
         * getting greedily re-selected — causing every send after it to fail with the same
         * "already spent in the mempool" rejection, unfixable by retrying.
         */
        internal fun applySpend(
            pendingSpentKeys: MutableSet<String>,
            pendingChange: MutableList<UtxoEntry>,
            spentUtxos: List<UtxoEntry>,
            newChangeUtxo: UtxoEntry?
        ) {
            val spentKeys = spentUtxos.map { outpointKey(it.outpoint) }.toSet()
            pendingSpentKeys.addAll(spentKeys)
            pendingChange.removeAll { outpointKey(it.outpoint) in spentKeys }
            if (newChangeUtxo != null) {
                pendingChange.add(newChangeUtxo)
            }
        }
    }
}

/** When a rejected send may be rebuilt from fresh confirmed coins (audit 2026-11-27 A7). */
internal object SendRetryRule {
    /** A message or other zero-amount self-send may; a payment only after a signature rejection,
     *  never after "already spent" / "orphan", which can be its own Not confirmed twin. */
    fun mayRebuildAfterRejection(amountSompi: Long, signatureRejected: Boolean): Boolean =
        amountSompi <= 0L || signatureRejected
}

