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

/** Nothing was sent: this phone is still reading the chat for its quantum-safe key. */
class StillReadingChatException : IllegalStateException(
    runCatching { com.kachat.app.util.AppText.context().getString(com.kachat.app.R.string.s57_still_reading) }
        .getOrDefault("K is still reading this chat. Try again in a moment.")
)

/** [QuantumSafeKeyService.waitForHistory], apart from its reads so it can be tested. */
internal suspend fun awaitQuantumSafeHistory(
    needsKey: () -> Boolean,
    isPinned: () -> Boolean,
    lookup: suspend () -> QuantumSafeKeyService.Lookup,
    failedAt: MutableMap<String, Long>,
    id: String,
    carriesSetup: Boolean,
    now: () -> Long = System::currentTimeMillis,
    pause: suspend () -> Unit = { delay(500L) },
) {
    if (!needsKey()) return
    if (!isPinned()) {
        failedAt[id]?.let { if (now() - it in 0 until 30_000L) throw StillReadingChatException() }
        when (withTimeoutOrNull(10_000L) { lookup() }) {
            is QuantumSafeKeyService.Lookup.Key -> Unit
            // no published key: written to as before
            QuantumSafeKeyService.Lookup.None -> return
            QuantumSafeKeyService.Lookup.Unknown, null -> {
                if (!needsKey()) return
                failedAt[id] = now()
                throw StillReadingChatException()
            }
        }
    }
    if (carriesSetup) return
    repeat(20) {
        if (!needsKey()) return
        pause()
    }
    if (needsKey()) throw StillReadingChatException()
}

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
    private val chatRequestStore: com.kachat.app.repository.ChatRequestStore,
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
    /** The account [pins] and [pinMisses] are for (lowercase); pins are kept per account ([QuantumSafeKeyPins]). */
    private var pinsAccount: String? = null
    private val pins = HashMap<String, QuantumSafeKeyRecord>()
    /** Addresses with no pin file, so [pinned] doesn't read the disk for them again. */
    private val pinMisses = HashSet<String>()
    /** Pins whose file was marked used in this run (the least recently used go first). */
    private val pinsTouched = HashSet<String>()
    /** Addresses read with no record, and when: asked again after an hour. */
    private val noneAt = HashMap<String, Long>()
    private val inFlight = HashMap<String, Deferred<Lookup>>()
    private val publishing = Mutex()
    private val watchMutex = Mutex()

    /** [address]'s key, from the pin when there is one ([refresh] reads the chain again for a key change). */
    suspend fun lookup(address: String, refresh: Boolean = false): Lookup {
        val a = address.lowercase()
        val running: Deferred<Lookup> = synchronized(lock) {
            if (!refresh) {
                pinnedRecord(a)?.let { return Lookup.Key(it) }
                noneAt[a]?.let { if (System.currentTimeMillis() - it < RECHECK_NONE_MS) return Lookup.None }
            }
            inFlight[a] ?: scope.async { read(a) }.also { inFlight[a] = it }
        }
        return try { running.await() } finally { synchronized(lock) { if (inFlight[a] === running) inFlight.remove(a) } }
    }

    /** The pinned key, with nothing read. */
    fun pinned(address: String): QuantumSafeKeyRecord? = synchronized(lock) { pinnedRecord(address.lowercase()) }

    /** Someone's message came in: a "no key" answer is asked again then (they may have just updated). */
    fun forgetNone(address: String) = synchronized(lock) { noneAt.remove(address.lowercase()); Unit }

    private suspend fun read(address: String): Lookup {
        val owner = currentPinsAccount()
        val items: List<SelfStashIndexerResponse> = try {
            readRecords(address)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return synchronized(lock) { pinnedRecord(address)?.let { Lookup.Key(it) } ?: Lookup.Unknown }
        }
        // pinned in the account that asked, never the one signed in since
        if (owner != currentPinsAccount()) return Lookup.Unknown
        // earliest on chain first: the first valid record is the one pinned
        val found = items.filter { (it.owner ?: address).lowercase() == address }
            .sortedWith(compareBy<SelfStashIndexerResponse>({ it.blockTime ?: Long.MAX_VALUE }, { it.txId }))
            .mapNotNull { item -> item.stashedData?.let { QuantumSafeKeyRecord.fromStashedHex(it) } }
        val chosen = choose(found, synchronized(lock) { pinnedRecord(address) }, address)
        synchronized(lock) {
            if (chosen == null) {
                noneAt[address] = System.currentTimeMillis()
                return Lookup.None
            }
            if (pinnedRecord(address) != chosen) {
                pins[address] = chosen
                pinMisses.remove(address)
                savePin(chosen, address)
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

    // Pins on disk (iOS QuantumSafeKeyDirectory, audit 2026-12-21 M10)

    private fun currentPinsAccount(): String? = walletManager.activeAddressFlow.value?.lowercase()

    /** The cache follows the signed-in account; the first account to read pins takes the old shared setting's, which goes. */
    private fun pinsFollowAccount(): String? {
        val account = currentPinsAccount()
        if (account == pinsAccount) return account
        pinsAccount = account
        pins.clear()
        pinMisses.clear()
        pinsTouched.clear()
        if (account == null) return null
        val saved = prefs.getString(PINS_KEY, null) ?: return account
        // a value that isn't this shape is left as it is
        val records = runCatching {
            val o = JSONObject(saved)
            o.keys().asSequence().mapNotNull { address ->
                QuantumSafeKeyRecord.fromStashedHex(o.getString(address))?.let { address.lowercase() to it }
            }.toMap()
        }.getOrNull() ?: return account
        pins.putAll(records)
        prefs.edit().remove(PINS_KEY).apply()
        // every saved account's, as the setting was shared: none of them loses its pins
        val folders = (listOf(account) + runCatching { walletManager.getAllAccounts().map { it.address } }.getOrDefault(emptyList()))
            .map { QuantumSafeKeyPins.folder(context, it) }.distinctBy { it.path }
        val encoded = records.mapValues { it.value.encoded }
        scope.launch {
            for (folder in folders) {
                for ((address, data) in encoded) QuantumSafeKeyPins.write(data, address, folder)
                QuantumSafeKeyPins.prune(folder)
            }
        }
        return account
    }

    /** From memory, else the account's file for [address] (lowercase). Under [lock]. */
    private fun pinnedRecord(address: String): QuantumSafeKeyRecord? {
        val account = pinsFollowAccount()
        pins[address]?.let { touchPin(address); return it }
        if (account == null || address in pinMisses) return null
        val file = QuantumSafeKeyPins.file(QuantumSafeKeyPins.folder(context, account), address)
        val data = runCatching { file.readBytes() }.getOrNull()
        if (data == null) {
            pinMisses.add(address)
            return null
        }
        val record = QuantumSafeKeyRecord.parse(data)
        if (record == null) {
            // never written over: kept aside, and the key is read from the chain again
            runCatching { file.renameTo(java.io.File(file.parentFile, file.name + ".unreadable")) }
            pinMisses.add(address)
            return null
        }
        pins[address] = record
        touchPin(address)
        return record
    }

    /** Marks a pin used, once a run. */
    private fun touchPin(address: String) {
        val account = pinsAccount ?: return
        if (!pinsTouched.add(address)) return
        val folder = QuantumSafeKeyPins.folder(context, account)
        scope.launch { QuantumSafeKeyPins.touch(folder, address) }
    }

    private fun savePin(record: QuantumSafeKeyRecord, address: String) {
        // never for an account deleted meanwhile: its folder would come back
        val account = pinsAccount ?: return
        if (account != currentPinsAccount()) return
        pinsTouched.add(address)
        val folder = QuantumSafeKeyPins.folder(context, account)
        val data = record.encoded
        scope.launch {
            QuantumSafeKeyPins.write(data, address, folder)
            QuantumSafeKeyPins.prune(folder)
        }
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

    /** What sealing a text to [peer] adds to its size now, for its price: the chat's key, or the setup this text would carry. */
    fun sealOverhead(peer: String): Int {
        val account = QuantumSafeChatKeyStore.currentAccount
        return when {
            !QuantumSafe.sends || WalletOnly.isOn || account == null -> com.kachat.app.util.MessageProtocol.ECIES_OVERHEAD
            peer.lowercase() == account -> QuantumSafeCipher.SELF_SEALED_OVERHEAD
            QuantumSafeChatKeyStore.keys(peer).isNotEmpty() -> QuantumSafeCipher.MESSAGE_OVERHEAD
            pinned(peer) != null -> QuantumSafeCipher.SETUP_OVERHEAD
            else -> com.kachat.app.util.MessageProtocol.ECIES_OVERHEAD
        }
    }

    /** Whose key couldn't be looked up just now, and when ([waitForHistory]): "account|peer". */
    private val lookupFailedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * A phone just restored from its words doesn't know yet which chats are quantum-safe: until [peer]'s was read, what goes to
     * somebody with a published key never goes today's way (iOS 02665da9 `waitForQuantumSafeHistory`, audit 2027-01-01). A text
     * ([carriesSetup]) carries a new setup once their key is known; anything else waits for the chat's own, and is refused when it
     * doesn't come. So is all of it when their key couldn't be looked up: that's never "no key". 20 seconds at most.
     */
    suspend fun waitForHistory(peer: String, account: String, carriesSetup: Boolean) {
        if (!QuantumSafe.sends || com.kachat.app.models.KaChatBot.isBot(peer) || peer.equals(account, ignoreCase = true)) return
        // an account made on this phone has nothing to read; with no indexer nothing is read again at all (testnet)
        if (walletManager.createdThisLaunch.equals(account, ignoreCase = true) || networkService.indexerApi.value == null) return
        fun needsKey() = runCatching { walletManager.getAddress() }.getOrNull().equals(account, ignoreCase = true) &&
            QuantumSafeChatKeyStore.keys(peer).isEmpty() && !QuantumSafeCatchUp.hasReadChat(account, peer)
        awaitQuantumSafeHistory(
            needsKey = ::needsKey,
            isPinned = { pinned(peer) != null },
            lookup = { lookup(peer) },
            failedAt = lookupFailedAt,
            id = "${account.lowercase()}|${peer.lowercase()}",
            carriesSetup = carriesSetup,
        )
    }

    /** Looks [peer]'s published key up in the background, so the next text can carry the setup. */
    fun prefetch(peer: String) {
        if (!QuantumSafe.sends || WalletOnly.isOn || QuantumSafeChatKeyStore.keys(peer).isNotEmpty() || pinned(peer) != null) return
        val me = runCatching { walletManager.getAddress() }.getOrNull() ?: return
        if (peer.equals(me, ignoreCase = true)) return
        scope.launch { runCatching { lookup(peer) } }
    }

    // Setups this phone sent, followed until they're on chain (iOS `QuantumSafeSetupWatch`, audit 2026-12-19)

    /** [firstTo]: a first message, marked for this address to find. One that never landed: the next one is marked too
     *  (iOS e0b9b90f, audit 2027-01-02 L7). [convId] is empty for one that carried no setup. */
    private class Sent(
        val convId: String, val txId: String, val atMs: Long, var misses: Int, val inputs: List<String>, val firstTo: String? = null,
    )

    private fun watchKey(account: String) = "kachat_pq_setups_sent_${account.lowercase()}"

    /** Entries of the saved list this build couldn't read, by account: kept as they were and written back with the rest
     *  (iOS audit 2026-12-21 R, `SavedList`). Null for an account whose saved value isn't a list at all: never saved over. */
    private val unreadableSent = HashMap<String, List<JSONObject>?>()

    private fun loadSent(account: String): MutableList<Sent> {
        val a = account.lowercase()
        val saved = prefs.getString(watchKey(a), null)
        if (saved == null) { unreadableSent[a] = emptyList(); return mutableListOf() }
        val array = runCatching { JSONArray(saved) }.getOrNull()
        if (array == null) { unreadableSent[a] = null; return mutableListOf() }
        val kept = ArrayList<JSONObject>()
        val out = ArrayList<Sent>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val sent = runCatching {
                val ins = o.optJSONArray("inputs")
                Sent(o.getString("convId"), o.getString("txId"), o.getLong("at"), o.optInt("misses"),
                    List(ins?.length() ?: 0) { ins!!.getString(it) }, o.optString("firstTo").takeIf { it.isNotEmpty() })
            }.getOrNull()
            if (sent != null) out += sent else kept += o
        }
        unreadableSent[a] = kept
        return out
    }

    private fun saveSent(account: String, list: List<Sent>) {
        val a = account.lowercase()
        if (!unreadableSent.containsKey(a)) loadSent(a)
        val kept = unreadableSent[a] ?: return
        if (list.isEmpty() && kept.isEmpty()) { prefs.edit().remove(watchKey(a)).apply(); return }
        val array = JSONArray()
        for (o in kept) array.put(o)
        for (s in list) array.put(JSONObject().put("convId", s.convId).put("txId", s.txId).put("at", s.atMs).put("misses", s.misses)
            .put("inputs", JSONArray(s.inputs)).apply { s.firstTo?.let { put("firstTo", it) } })
        prefs.edit().putString(watchKey(a), array.toString()).apply()
    }

    /** A setup went out with [txId]: looked at again in ten minutes, and on every sweep after. */
    fun setupSent(convId: ByteArray, txId: String, inputs: List<String>, account: String) = follow(convId, null, txId, inputs, account)

    /** Somebody's tagged first message went out with [txId]: followed the same way. One message can be both. */
    fun firstMessageSent(to: String, txId: String, inputs: List<String>, account: String) = follow(null, to.lowercase(), txId, inputs, account)

    private fun follow(convId: ByteArray?, firstTo: String?, txId: String, inputs: List<String>, account: String) {
        synchronized(lock) {
            val saved = loadSent(account)
            val known = saved.firstOrNull { it.txId == txId.lowercase() }
            val list = saved.filter { it.txId != txId.lowercase() }.toMutableList()
            list += Sent(
                convId?.let { QuantumSafeCipher.hex(it) } ?: known?.convId.orEmpty(), txId.lowercase(), System.currentTimeMillis(), 0,
                inputs.map { it.lowercase() }, firstTo ?: known?.firstTo,
            )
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
                    item.firstTo?.let { chatRequestStore.clearInboxTagged(it, account) }
                    if (item.convId.isEmpty()) continue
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
        val a = account.lowercase()
        synchronized(lock) {
            if (pinsAccount == a) { pins.clear(); pinMisses.clear(); pinsTouched.clear(); pinsAccount = null }
        }
        QuantumSafeKeyPins.removeAll(context, a)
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
