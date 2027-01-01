package com.kachat.app.services.quantumsafe

import android.content.SharedPreferences
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.util.InMemorySharedPreferences
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.StartupSafety
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * The account's quantum-safe chat keys ([QuantumSafeCipher.ChatKey]), by conversation id (iOS `QuantumSafeChatKeyStore`).
 * Learned from setups as they're opened, from the chain, so a restored phone learns them again. Kept encrypted on the
 * phone (EncryptedSharedPreferences, as iPhone's Keychain item; the push handler runs in the same app). Thread-safe:
 * messages are opened off the main thread.
 */
object QuantumSafeChatKeyStore {
    private const val TAG = "QuantumSafe"
    private const val PREFS = "kachat_pq_chat_keys"
    /** A list that couldn't be read is kept under this beside the account's own. */
    private const val ASIDE = "_unreadable"

    private class Entry(val chatKey: QuantumSafeCipher.ChatKey, val learnedAtMs: Long)

    /** A new chat key came in: a chat that waited for it is fetched again (iOS `.quantumSafeChatKeyLearned`). Told whether
     *  or not a message waited in this run: one read before a restart waits too ([QuantumSafeCatchUp.waitingSince]). */
    data class Learned(val peer: String, val account: String)

    private val _learned = MutableSharedFlow<Learned>(extraBufferCapacity = 256)
    val learned: SharedFlow<Learned> = _learned.asSharedFlow()

    private val lock = Any()
    private var account: String? = null
    private val entries = LinkedHashMap<String, Entry>()
    private var loaded = false
    /** The saved value isn't a list and couldn't be set aside: never written over; new keys stay in memory. */
    private var unreadable = false
    /** The encrypted store couldn't be opened (the Keystore failing): read again on the next use, nothing saved meanwhile. */
    private var readFailed = false
    private val waiting = HashSet<String>()
    @Volatile private var prefs: SharedPreferences? = null
    /** Tests: no saved store at all, everything in memory. */
    @Volatile internal var memoryOnly = false

    /** The account whose keys are read and written. Follows the signed-in account. */
    fun setAccount(address: String?) = synchronized(lock) {
        val next = address?.lowercase()
        if (next == account) return@synchronized
        account = next
        entries.clear()
        waiting.clear()
        loaded = false
        unreadable = false
        readFailed = false
    }

    /** The account keys are read and written for (lowercase), from any thread. */
    val currentAccount: String? get() = synchronized(lock) { account }

    /**
     * The saved keys couldn't be read just now: which chats are quantum-safe isn't known, so nothing to one person is
     * sealed today's way meanwhile ([QuantumSafeSealing]).
     */
    val cannotReadNow: Boolean get() = synchronized(lock) { loadIfNeeded(); readFailed }

    fun key(convId: ByteArray): QuantumSafeCipher.ChatKey? = synchronized(lock) {
        loadIfNeeded()
        entries[QuantumSafeCipher.hex(convId)]?.chatKey
    }

    /** Every key the account has with [peer], the first learned first. */
    fun keys(peer: String): List<QuantumSafeCipher.ChatKey> {
        val p = peer.lowercase()
        return synchronized(lock) {
            loadIfNeeded()
            entries.values.filter { it.chatKey.initiator == p || it.chatKey.responder == p }
                .sortedBy { it.learnedAtMs }.map { it.chatKey }
        }
    }

    /** Everyone the account has a quantum-safe chat with. */
    fun peers(): Set<String> = synchronized(lock) {
        loadIfNeeded()
        val me = account ?: return@synchronized emptySet()
        entries.values.map { it.chatKey.peer(me) }.toSet()
    }

    /** Files a key opened from a setup. True when it's new here (and so a message that waited for it can be read now). */
    fun add(chatKey: QuantumSafeCipher.ChatKey): Boolean {
        val me: String
        synchronized(lock) {
            loadIfNeeded()
            val id = chatKey.convIdHex
            val current = account ?: return false
            if (entries.containsKey(id) || (chatKey.initiator != current && chatKey.responder != current)) return false
            entries[id] = Entry(chatKey, System.currentTimeMillis())
            // saved under the lock, so two adds at once can't leave the older list saved; never before the saved list
            // was read, which it would write over
            if (loaded && !unreadable) save(current)
            me = current
        }
        takeWaiting(chatKey.convId)
        _learned.tryEmit(Learned(chatKey.peer(me), me))
        return true
    }

    /** A setup this phone sent that never landed: its key goes, so the next text starts a new one (QuantumSafeSetupWatch). */
    fun remove(convId: ByteArray) = synchronized(lock) {
        loadIfNeeded()
        val current = account
        if (entries.remove(QuantumSafeCipher.hex(convId)) != null && loaded && !unreadable && current != null) save(current)
    }

    /** A message named a chat key this phone hasn't learned yet. */
    fun noteWaiting(convId: ByteArray) {
        synchronized(lock) { waiting.add(QuantumSafeCipher.hex(convId)) }
    }

    /** Whether a message waited for [convId]; forgets it. */
    fun takeWaiting(convId: ByteArray): Boolean = synchronized(lock) { waiting.remove(QuantumSafeCipher.hex(convId)) }

    /** Delete Account: this account's keys go. */
    fun removeAll(address: String) {
        val a = address.lowercase()
        synchronized(lock) {
            if (account == a) { entries.clear(); waiting.clear(); loaded = true }
        }
        runCatching { store()?.edit()?.remove(prefKey(a))?.remove(prefKey(a) + ASIDE)?.apply() }
    }

    private fun prefKey(account: String) = "chats_$account"

    private fun store(): SharedPreferences? {
        if (memoryOnly) return null
        prefs?.let { return it }
        val context = QuantumSafeStorage.context ?: return null
        val opened = StartupSafety.encryptedPrefsOrInMemory(context, PREFS, TAG)
        if (opened is InMemorySharedPreferences) return null
        prefs = opened
        return opened
    }

    private fun loadIfNeeded() {
        if (loaded) return
        val current = account ?: return
        if (memoryOnly || QuantumSafeStorage.context == null) { loaded = true; return }
        val prefs = store()
        if (prefs == null) {
            // the Keystore failed: tried again on the next use, and nothing is written over it meanwhile
            readFailed = true
            return
        }
        loaded = true
        readFailed = false
        val learnedMeanwhile = entries.isNotEmpty()
        val saved = prefs.getString(prefKey(current), null)
        if (saved != null) {
            val list = runCatching { JsonParser.parseString(saved).asJsonArray }.getOrNull()
            if (list == null) {
                // a damaged list: kept aside, and every chat read again for its key, as after an import. Left as it was,
                // those chats read as having none for good, and went today's way (iOS 38e3570e, audit 2026-12-28)
                Log.w(TAG, "saved chat keys aren't a list: set aside, reading the chats again for theirs")
                val isAside = runCatching { prefs.edit().putString(prefKey(current) + ASIDE, saved).commit() }.getOrDefault(false)
                if (!isAside) {
                    unreadable = true
                    return
                }
                QuantumSafeCatchUp.forgetDone(current)
                save(current)
                return
            }
            // one entry at a time, so one that can't be read doesn't take the rest with it
            for (item in list) {
                val entry = runCatching { decode(item.asJsonObject) }.getOrNull() ?: continue
                entries.putIfAbsent(entry.chatKey.convIdHex, entry)
            }
        }
        // None saved here, yet this account's chats count as read for their keys: a phone restored from a backup can carry that
        // mark without the keys. Read again, once: the empty list saved says so (iOS 02665da9, audit 2027-01-01).
        if (saved == null && !QuantumSafeCatchUp.isDue(current, QuantumSafeCatchUp.Part.CHATS) &&
            runCatching { prefs.edit().putString(prefKey(current), "[]").commit() }.getOrDefault(false)
        ) QuantumSafeCatchUp.forgetChats(current)
        // keys learned while it couldn't be read are kept and saved with the rest
        if (learnedMeanwhile) save(current)
    }

    private fun decode(o: JsonObject): Entry? {
        val convId = KasiaCipher.hexBytes(o.get("convId").asString)?.takeIf { it.size == QuantumSafeCipher.CONV_ID_BYTES } ?: return null
        val key = KasiaCipher.hexBytes(o.get("key").asString)?.takeIf { it.size == 32 } ?: return null
        return Entry(QuantumSafeCipher.ChatKey(convId, key, o.get("initiator").asString, o.get("responder").asString),
            o.get("learnedAtMs")?.asLong ?: 0L)
    }

    private fun save(account: String) {
        val prefs = store() ?: return
        val list = JsonArray()
        for (e in entries.values) {
            list.add(JsonObject().apply {
                addProperty("convId", e.chatKey.convIdHex)
                addProperty("key", QuantumSafeCipher.hex(e.chatKey.key))
                addProperty("initiator", e.chatKey.initiator)
                addProperty("responder", e.chatKey.responder)
                addProperty("learnedAtMs", e.learnedAtMs)
            })
        }
        runCatching { prefs.edit().putString(prefKey(account), list.toString()).apply() }
            .onFailure { Log.w(TAG, "couldn't save chat keys: ${it.message}") }
    }
}
