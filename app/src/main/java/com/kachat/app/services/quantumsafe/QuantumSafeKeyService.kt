package com.kachat.app.services.quantumsafe

import android.content.Context
import android.util.Log
import com.kachat.app.services.KaspaWalletEngine
import com.kachat.app.services.NetworkService
import com.kachat.app.services.NodePoolManager
import com.kachat.app.services.SelfStashIndexerResponse
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletOnly
import com.kachat.app.services.WalletService
import com.kachat.app.util.ContextualMediaFrame
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Others' published quantum-safe keys, and this account's own (iOS `QuantumSafeKeyDirectory`,
 * `publishQuantumSafeKeyIfNeeded`, `quantumSafeSetupOffer`, `QuantumSafeSetupWatch`; QUANTUM_SAFE_CHATS.md sections 5
 * and 6). Read from the indexer's self-stash list for the address (`pq_key`), the chain's history when it's down or
 * the network has none. Only a record both of whose signatures check for that address counts. The first one found is
 * pinned for good; a later one replaces it only as a key change signed by the pinned key's ML-DSA key.
 */
@Singleton
class QuantumSafeKeyService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val networkService: NetworkService,
    private val walletManager: WalletManager,
    // Lazy: the wallet service depends on the chat repository, which asks here.
    private val walletServiceLazy: dagger.Lazy<WalletService>,
    private val nodePoolLazy: dagger.Lazy<NodePoolManager>,
    private val walletEngineLazy: dagger.Lazy<KaspaWalletEngine>,
) {
    sealed class Lookup {
        class Key(val record: QuantumSafeKeyRecord) : Lookup()
        /** Read, and no record there. */
        object None : Lookup()
        /** Couldn't be read: never taken as "no key". */
        object Unknown : Lookup()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
    private val lock = Any()
    private val pins = HashMap<String, QuantumSafeKeyRecord>()
    private var pinsLoaded = false
    /** Addresses read with no record, and when: asked again after an hour. */
    private val noneAt = HashMap<String, Long>()
    private val inFlight = HashMap<String, Deferred<Lookup>>()
    private val publishing = Mutex()
    private val watchMutex = Mutex()

    /** [address]'s key, from the pin when there is one ([refresh] reads the chain again for a key change). */
    suspend fun lookup(address: String, refresh: Boolean = false): Lookup {
        val a = address.lowercase()
        val running: Deferred<Lookup> = synchronized(lock) {
            loadPins()
            if (!refresh) {
                pins[a]?.let { return Lookup.Key(it) }
                noneAt[a]?.let { if (System.currentTimeMillis() - it < RECHECK_NONE_MS) return Lookup.None }
            }
            inFlight[a] ?: scope.async { read(a) }.also { inFlight[a] = it }
        }
        return try { running.await() } finally { synchronized(lock) { if (inFlight[a] === running) inFlight.remove(a) } }
    }

    /** The pinned key, with nothing read. */
    fun pinned(address: String): QuantumSafeKeyRecord? = synchronized(lock) { loadPins(); pins[address.lowercase()] }

    /** Someone's message came in: a "no key" answer is asked again then (they may have just updated). */
    fun forgetNone(address: String) = synchronized(lock) { noneAt.remove(address.lowercase()); Unit }

    private suspend fun read(address: String): Lookup {
        val items: List<SelfStashIndexerResponse> = try {
            readRecords(address)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return synchronized(lock) { pins[address]?.let { Lookup.Key(it) } ?: Lookup.Unknown }
        }
        // earliest on chain first: the first valid record is the one pinned
        val found = items.filter { (it.owner ?: address).lowercase() == address }
            .sortedWith(compareBy<SelfStashIndexerResponse>({ it.blockTime ?: Long.MAX_VALUE }, { it.txId }))
            .mapNotNull { item -> item.stashedData?.let { QuantumSafeKeyRecord.fromStashedHex(it) } }
        val chosen = choose(found, synchronized(lock) { pins[address] }, address)
        synchronized(lock) {
            if (chosen == null) {
                noneAt[address] = System.currentTimeMillis()
                return Lookup.None
            }
            if (pins[address] != chosen) {
                pins[address] = chosen
                savePins()
            }
            return Lookup.Key(chosen)
        }
    }

    /** The address's `pq_key` notes: the indexer (which reads the chain while it's down), or the chain on a network with none. */
    private suspend fun readRecords(address: String): List<SelfStashIndexerResponse> {
        val api = networkService.indexerApi.value
        if (api == null) return networkService.chainHistory.selfStash(address, QuantumSafeKeyRecord.SCOPE, since = 0L)
        val out = ArrayList<SelfStashIndexerResponse>()
        var cursor = 0L
        for (page in 0 until 4) {
            val rows = api.getSelfStashByOwner(address, SCOPE_HEX, 50, cursor)
            out += rows
            if (rows.size < 50) break
            val next = rows.mapNotNull { it.blockTime }.maxOrNull() ?: break
            if (next <= cursor) break
            cursor = next
        }
        return out
    }

    private fun loadPins() {
        if (pinsLoaded) return
        pinsLoaded = true
        val saved = prefs.getString(PINS_KEY, null) ?: return
        runCatching {
            val o = JSONObject(saved)
            for (address in o.keys()) QuantumSafeKeyRecord.fromStashedHex(o.getString(address))?.let { pins[address] = it }
        }
    }

    private fun savePins() {
        // a saved value that isn't this shape is never written over
        prefs.getString(PINS_KEY, null)?.let { if (runCatching { JSONObject(it) }.isFailure) return }
        val o = JSONObject()
        for ((address, record) in pins) o.put(address, QuantumSafeCipher.hex(record.encoded))
        prefs.edit().putString(PINS_KEY, o.toString()).apply()
    }

    // This account's own record

    fun isPublished(account: String): Boolean = prefs.getBoolean(publishedKey(account), false)

    /** Delete Account: whether its record went out is forgotten with it. */
    fun forgetPublished(account: String) {
        prefs.edit().remove(publishedKey(account)).apply()
    }

    /** [publishIfNeeded] off the caller's coroutine. */
    fun publishIfNeededInBackground() {
        if (!QuantumSafe.sends || WalletOnly.isOn) return
        scope.launch { runCatching { publishIfNeeded() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it } }
    }

    /** A try that didn't publish (nothing to pay with, a read that failed) waits before the next: every sync re-read the directory
     *  and the coins for an unfunded account (iOS 75f61141, audit 2026-12-20). In memory, per account. */
    private val publishNotBefore = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * Puts this account's key record on chain, once, silently (iOS `publishQuantumSafeKeyIfNeeded`, owner 2026-12-18):
     * never when one is already there (a second phone, a restore), never on a read that failed. Paid from the chatting
     * address, about 0.013 KAS. Tried again on the next sweep until it goes.
     */
    suspend fun publishIfNeeded() {
        if (!QuantumSafe.sends || WalletOnly.isOn || walletManager.isLoggedOut) return
        if (!publishing.tryLock()) return
        var tried: String? = null
        try {
            val account = runCatching { walletManager.getAddress() }.getOrNull() ?: return
            if (isPublished(account)) return
            publishNotBefore[account]?.let { if (System.currentTimeMillis() < it) return }
            tried = account
            val keys = QuantumSafeAccount.keys(walletManager) ?: return
            val privateKey = runCatching { walletManager.getPrivateKeyBytes() }.getOrNull() ?: return
            if (!com.kachat.app.util.AccountKey.belongsTo(privateKey, account)) return
            when (val found = lookup(account, refresh = true)) {
                is Lookup.Key -> {
                    // ours, from another phone or before a restore: only if it's the key these words make
                    if (runCatching { QuantumSafeKEM.publicKey(keys.kemSeed(found.record.kid)) }.getOrNull()?.contentEquals(found.record.kemPublicKey) == true) {
                        prefs.edit().putBoolean(publishedKey(account), true).apply()
                    } else {
                        Log.w(TAG, "the key record on chain isn't this account's words: not publishing")
                    }
                    return
                }
                Lookup.Unknown -> return
                Lookup.None -> Unit
            }
            val record = QuantumSafeKeyRecord.make(keys, 0, System.currentTimeMillis(), privateKey)
            // only the coins it needs, the largest first (iOS audit 2026-12-19: taking every coin held every message back
            // behind a record waiting at the least fee, and merged coins nobody asked to)
            val read = runCatching { nodePoolLazy.get().getUtxosByAddressesFromNode(listOf(account)) }.getOrNull() ?: return
            val confirmed = walletEngineLazy.get().unreservedUtxos(read.filter {
                it.utxoEntry.blockDaaScore > 0 && !it.utxoEntry.isCoinbase && it.utxoEntry.isPlainSpendable
            })
            val usable = ArrayList<com.kachat.app.services.UtxoEntry>()
            var held = 0L
            for (coin in confirmed.sortedByDescending { it.utxoEntry.amount }) {
                if (held >= RECORD_BUDGET_SOMPI) break
                usable += coin
                held += coin.utxoEntry.amount
            }
            if (usable.isEmpty() || runCatching { walletManager.getAddress() }.getOrNull() != account) return
            val txId = walletServiceLazy.get().sendKaspa(
                toAddress = account, amountSompi = 0, payloadBytes = record.payload,
                manualUtxos = usable, fromAddress = account, signingPrivateKey = privateKey,
            )
            // the "no key" this publish's own read left behind goes
            forgetNone(account)
            prefs.edit().putBoolean(publishedKey(account), true).apply()
            Log.i(TAG, "key record published: ${txId.take(12)}…")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i(TAG, "key record not published yet: ${e.message}")
        } finally {
            // not done: rest a while before reading again
            tried?.let { if (isPublished(it)) publishNotBefore.remove(it) else publishNotBefore[it] = System.currentTimeMillis() + PUBLISH_REST_MS }
            publishing.unlock()
        }
    }

    // Sending

    /**
     * The setup a text to [peer] carries (iOS `quantumSafeSetupOffer`), when sending is on, the chat has no quantum-safe
     * key yet and [peer]'s key is pinned here. Never waits on a read: an unpinned key is looked up for the next text.
     * Only a text starts it (owner's words): a photo or voice note already fills its transaction.
     */
    fun setupOffer(peer: String, content: String): QuantumSafeSetupOffer? {
        if (!QuantumSafe.sends || ContextualMediaFrame.frameForEnvelope(content) != null) return null
        val keys = QuantumSafeAccount.keys(walletManager) ?: return null
        if (peer.lowercase() == keys.account || QuantumSafeChatKeyStore.keys(peer).isNotEmpty()) return null
        val record = pinned(peer) ?: run { prefetch(peer); return null }
        return QuantumSafeSetupOffer(keys.account, peer, record, keys.selfKey)
    }

    /** Looks [peer]'s published key up in the background, so the next text can carry the setup. */
    fun prefetch(peer: String) {
        if (!QuantumSafe.sends || WalletOnly.isOn || QuantumSafeChatKeyStore.keys(peer).isNotEmpty() || pinned(peer) != null) return
        val me = runCatching { walletManager.getAddress() }.getOrNull() ?: return
        if (peer.equals(me, ignoreCase = true)) return
        scope.launch { runCatching { lookup(peer) } }
    }

    // Setups this phone sent, followed until they're on chain (iOS `QuantumSafeSetupWatch`, audit 2026-12-19)

    private class Sent(val convId: String, val txId: String, val atMs: Long, var misses: Int, val inputs: List<String>)

    private fun watchKey(account: String) = "kachat_pq_setups_sent_${account.lowercase()}"

    private fun loadSent(account: String): MutableList<Sent> = runCatching {
        val a = JSONArray(prefs.getString(watchKey(account), null) ?: return mutableListOf())
        MutableList(a.length()) { i ->
            val o = a.getJSONObject(i)
            val ins = o.optJSONArray("inputs")
            Sent(o.getString("convId"), o.getString("txId"), o.getLong("at"), o.optInt("misses"),
                List(ins?.length() ?: 0) { ins!!.getString(it) })
        }
    }.getOrDefault(mutableListOf())

    private fun saveSent(account: String, list: List<Sent>) {
        if (list.isEmpty()) { prefs.edit().remove(watchKey(account)).apply(); return }
        val a = JSONArray()
        for (s in list) a.put(JSONObject().put("convId", s.convId).put("txId", s.txId).put("at", s.atMs).put("misses", s.misses)
            .put("inputs", JSONArray(s.inputs)))
        prefs.edit().putString(watchKey(account), a.toString()).apply()
    }

    /** A setup went out with [txId]: looked at again in ten minutes, and on every sweep after. */
    fun setupSent(convId: ByteArray, txId: String, inputs: List<String>, account: String) {
        synchronized(lock) {
            val list = loadSent(account).filter { it.txId != txId.lowercase() }.toMutableList()
            list += Sent(QuantumSafeCipher.hex(convId), txId.lowercase(), System.currentTimeMillis(), 0, inputs.map { it.lowercase() })
            saveSent(account, list.takeLast(200))
        }
        scope.launch { delay(600_000); checkSetups(account) }
    }

    /**
     * Each setup still followed: on chain, done; held by a node, still waiting. Only proof that it didn't land is a miss:
     * the REST API answering that it isn't there AND a node still listing a coin it spent as unspent. Three misses, at
     * least half an hour after it went, and its key goes. Anything that can't be read says nothing.
     */
    suspend fun checkSetups(account: String) {
        if (!watchMutex.tryLock()) return
        try {
            if (runCatching { walletManager.getAddress() }.getOrNull()?.equals(account, true) != true) return
            val list = synchronized(lock) { loadSent(account) }
            if (list.isEmpty()) return
            val kept = ArrayList<Sent>()
            val now = System.currentTimeMillis()
            for (item in list) {
                if (now - item.atMs < 600_000) { kept += item; continue }
                val onChain = restHasAccepted(item.txId)
                if (onChain == null) { kept += item; continue }
                if (onChain) continue
                if (item.inputs.isEmpty()) {
                    // nothing to prove a miss with: followed a week, then let go, its key kept (iOS 75f61141, audit 2026-12-20)
                    if (now - item.atMs < SETUP_WITHOUT_INPUTS_MS) kept += item
                    continue
                }
                if (runCatching { nodePoolLazy.get().isInMempool(item.txId) }.getOrDefault(true)) { kept += item; continue }
                val unspent = runCatching { nodePoolLazy.get().getUtxosByAddressesFromNode(listOf(account)) }.getOrNull()
                    ?.map { "${it.outpoint.transactionId.lowercase()}:${it.outpoint.index}" }?.toSet()
                if (unspent == null || item.inputs.none { it in unspent }) { kept += item; continue }
                item.misses += 1
                if (item.misses >= 3 && now - item.atMs >= 1_800_000) {
                    if (runCatching { walletManager.getAddress() }.getOrNull()?.equals(account, true) != true) return
                    com.kachat.app.util.KasiaCipher.hexBytes(item.convId)?.let { QuantumSafeChatKeyStore.remove(it) }
                    Log.i(TAG, "a setup never landed (${item.txId.take(12)}…): its chat key goes, the next text starts again")
                    continue
                }
                kept += item
            }
            if (runCatching { walletManager.getAddress() }.getOrNull()?.equals(account, true) != true) return
            // read again: a setup sent while this looked stays followed (iOS 75f61141, audit 2026-12-20)
            val looked = list.mapTo(HashSet()) { it.txId }
            synchronized(lock) { saveSent(account, kept + loadSent(account).filter { it.txId !in looked }) }
        } finally {
            watchMutex.unlock()
        }
    }

    /** True accepted, false when the REST API answered that it doesn't have it (404, or not accepted), null when it couldn't be asked. */
    private suspend fun restHasAccepted(txId: String): Boolean? {
        val rest = networkService.kaspaRestApi.value ?: return null
        return try {
            withTimeoutOrNull(8_000L) { rest.getTransactionAcceptance(txId).isAccepted != false }
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 404) false else null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    /** Delete Account: everything this keeps about [account]. */
    fun removeAll(account: String) {
        prefs.edit().remove(publishedKey(account)).remove(watchKey(account)).apply()
    }

    private fun publishedKey(account: String) = "kachat_pq_key_published_${account.lowercase()}"

    companion object {
        private const val TAG = "QuantumSafe"
        private const val PREFS = "kachat_quantum_safe"
        private const val PINS_KEY = "kachat_pq_key_pins_v1"
        private const val SETUP_WITHOUT_INPUTS_MS = 7L * 86_400_000L
        private const val PUBLISH_REST_MS = 10 * 60_000L
        private const val RECHECK_NONE_MS = 3_600_000L
        /** What the record's coins should hold: its fee (about 0.014 KAS at the least) with room for change worth keeping. */
        const val RECORD_BUDGET_SOMPI = 10_000_000L
        private val SCOPE_HEX = QuantumSafeKeyRecord.SCOPE.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }

        /**
         * The pinned record, or the earliest valid first record, then each key change signed by the key before it, in kid
         * order. A later record with a kid already seen is ignored (section 5.3).
         */
        fun choose(records: List<QuantumSafeKeyRecord>, pinned: QuantumSafeKeyRecord?, address: String): QuantumSafeKeyRecord? {
            var key = pinned ?: records.firstOrNull { it.kid == 0L && it.isValid(address) } ?: return null
            while (true) {
                val next = records.firstOrNull { it.kid == key.kid + 1 && it.isValid(address, key.signingPublicKey) } ?: break
                key = next
            }
            return key
        }
    }
}
