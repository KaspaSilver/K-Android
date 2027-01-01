package com.kachat.app.services.quantumsafe

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Quantum-safe messages an account read past without being able to open them (K Desktop 5.6 (26) `needsCatchUp`): a build
 * from before quantum-safe chats, or this account without its words here, took them for someone else's and moved every sync
 * cursor on, the setup that carries the chat's key included. Once per account everything goes back to [BEGAN_MS] and is
 * read again. Also what waits for a chat key ([noteWaiting]), kept across a restart. All per account, lowercase.
 */
object QuantumSafeCatchUp {
    /** A day before the first quantum-safe message could be sent (iPhone ce9eb8a4): 2026-12-18 00:00 UTC. */
    const val BEGAN_MS = 1_797_552_000_000L

    /** What is read again, each done on its own. [CHATS_REWOUND]: the chats' cursors went back, kept as they move on from
     *  there, so a later launch doesn't take them back again before [CHATS] is done (iOS audit 2026-12-21 B5: every launch
     *  read every chat from December 18 again until one full sync succeeded completely). */
    enum class Part(internal val key: String) {
        CHATS("chats"), CHATS_REWOUND("chats_rewound"), PAYMENT_MEMOS("memos"), GROUPS("groups")
    }

    /** Anyone can name a chat key that doesn't exist: no more chats than this wait, the earliest going first (iOS audit
     *  2026-12-21 L-QS). */
    internal const val MAX_WAITING = 500

    private const val PREFS = "kachat_pq_catch_up"
    private const val WAITING = "waiting"
    private const val READY = "ready"
    private const val READ_TO = "read_to"
    private const val DONE = "done"
    private const val READ = "read"
    /** [READ_TO]'s entry for groups, whose cursors have no time in them. No address reads like this. */
    private const val GROUPS_ENTRY = "*groups"

    private val lock = Any()
    private val cache = HashMap<String, MutableMap<String, Long>>()
    private val memory = HashMap<String, String>()

    private fun prefs() = QuantumSafeStorage.context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun key(kind: String, account: String) = "${kind}_${account.lowercase()}"

    private fun load(kind: String, account: String): MutableMap<String, Long> {
        val key = key(kind, account)
        return cache.getOrPut(key) {
            val saved = prefs()?.getString(key, null) ?: memory[key]
            val map = HashMap<String, Long>()
            if (saved != null) runCatching {
                for ((name, value) in JsonParser.parseString(saved).asJsonObject.entrySet()) map[name] = value.asLong
            }
            map
        }
    }

    private fun save(kind: String, account: String) {
        val key = key(kind, account)
        val map = cache[key].orEmpty()
        val prefs = prefs()
        val value = if (map.isEmpty()) null else JsonObject().apply { for ((name, at) in map) addProperty(name, at) }.toString()
        when {
            prefs == null -> if (value == null) memory.remove(key) else memory[key] = value
            value == null -> prefs.edit().remove(key).apply()
            else -> prefs.edit().putString(key, value).apply()
        }
    }

    // Once per account

    fun isDue(account: String, part: Part): Boolean = synchronized(lock) { part.key !in load(DONE, account) }

    fun noteDone(account: String, part: Part): Unit = synchronized(lock) {
        if (load(DONE, account).put(part.key, 1L) == null) save(DONE, account)
        if (part == Part.CHATS) clear(READ, account)
    }

    private fun clear(kind: String, account: String) {
        val map = load(kind, account)
        if (map.isEmpty()) return
        map.clear()
        save(kind, account)
    }

    /** The account's chats only are due again, from where quantum-safe chats began. */
    fun forgetChats(account: String): Unit = synchronized(lock) {
        val done = load(DONE, account)
        val chats = done.remove(Part.CHATS.key)
        val rewound = done.remove(Part.CHATS_REWOUND.key)
        if (chats != null || rewound != null) save(DONE, account)
        clear(READ, account)
    }

    // Which chats were read again so far

    /** The chats' cursors went back and not every chat was read from there yet. */
    fun isReadingChats(account: String): Boolean = isDue(account, Part.CHATS) && !isDue(account, Part.CHATS_REWOUND)

    /**
     * One direction of the chat with [peer] was read to its end since the cursors went back. One read of a chat stops at so many
     * pages: one with more isn't done until a later read gets to its end (iOS 02665da9 `noteQuantumSafeRead`, audit 2027-01-01).
     */
    fun noteChatRead(account: String, peer: String, incoming: Boolean): Unit = synchronized(lock) {
        if (!isReadingChats(account)) return@synchronized
        if (load(READ, account).put(readEntry(peer, incoming), 1L) == null) save(READ, account)
    }

    /** Both directions of the chat with [peer] were read since quantum-safe chats began, or all of them were. */
    fun hasReadChat(account: String, peer: String): Boolean = synchronized(lock) {
        if (!isDue(account, Part.CHATS)) return@synchronized true
        val read = load(READ, account)
        readEntry(peer, true) in read && readEntry(peer, false) in read
    }

    private fun readEntry(peer: String, incoming: Boolean) = (if (incoming) "in|" else "out|") + peer.lowercase()

    /** The account has no words here: it reads blind from now on, so all of it is due again once they're back. */
    fun forgetDone(account: String): Unit = synchronized(lock) {
        clear(READ, account)
        val done = load(DONE, account)
        if (done.isEmpty()) return@synchronized
        done.clear()
        save(DONE, account)
    }

    // What was read past: comes in read and silent

    /** Each chat's place before its cursors went back ([times], by address): what is older was read past. */
    fun noteReadTo(account: String, times: Map<String, Long>): Unit = synchronized(lock) {
        val readTo = load(READ_TO, account)
        var changed = false
        for ((peer, at) in times) {
            val name = peer.lowercase()
            if (at <= (readTo[name] ?: 0L)) continue
            readTo[name] = at
            changed = true
        }
        if (changed) save(READ_TO, account)
    }

    /** Whether a message of the chat with [peer] is one read past before the catch-up: it neither rings nor counts as unread. */
    fun wasReadPast(account: String, peer: String, blockTimeMs: Long): Boolean = synchronized(lock) {
        blockTimeMs in BEGAN_MS..(load(READ_TO, account)[peer.lowercase()] ?: 0L)
    }

    /** Groups: everything before [at] (when this build came on the phone) was an older one's to read. */
    fun noteGroupsReadTo(account: String, at: Long) = noteReadTo(account, mapOf(GROUPS_ENTRY to at))

    fun wasGroupReadPast(account: String, blockTimeMs: Long): Boolean = wasReadPast(account, GROUPS_ENTRY, blockTimeMs)

    // Messages that wait for their chat's key

    /** A message from [at] in the chat with [peer] waits for its chat key: the earliest is kept. */
    fun noteWaiting(account: String, peer: String, at: Long): Unit = synchronized(lock) {
        if (at <= 0) return@synchronized
        val waiting = load(WAITING, account)
        val name = peer.lowercase()
        if ((waiting[name] ?: Long.MAX_VALUE) <= at) return@synchronized
        if (name !in waiting && waiting.size >= MAX_WAITING) {
            waiting.minByOrNull { it.value }?.key?.let { oldest ->
                waiting.remove(oldest)
                if (load(READY, account).remove(oldest) != null) save(READY, account)
            }
        }
        waiting[name] = at
        save(WAITING, account)
    }

    /** From when the chat with [peer] waits, or null. */
    fun waitingSince(account: String, peer: String): Long? = synchronized(lock) { load(WAITING, account)[peer.lowercase()] }

    /** The key [peer]'s chat waited for is here: its re-read is owed until it ran ([owedRereads]). */
    fun noteReady(account: String, peer: String): Unit = synchronized(lock) {
        val name = peer.lowercase()
        if (name !in load(WAITING, account)) return@synchronized
        if (load(READY, account).put(name, 1L) == null) save(READY, account)
    }

    /** Chats whose key came in but whose re-read couldn't run yet (offline, a Message Request, K closed). */
    fun owedRereads(account: String): Set<String> = synchronized(lock) {
        val waiting = load(WAITING, account)
        load(READY, account).keys.filterTo(HashSet()) { it in waiting }
    }

    /** That chat's cursors are back at [since]. An earlier message noted meanwhile keeps waiting. */
    fun clearWaiting(account: String, peer: String, since: Long): Unit = synchronized(lock) {
        val name = peer.lowercase()
        val waiting = load(WAITING, account)
        if ((waiting[name] ?: return@synchronized) < since) return@synchronized
        waiting.remove(name)
        save(WAITING, account)
        if (load(READY, account).remove(name) != null) save(READY, account)
    }

    /** Delete Account. */
    fun removeAll(account: String): Unit = synchronized(lock) {
        for (kind in listOf(WAITING, READY, READ_TO, DONE, READ)) {
            val key = key(kind, account)
            cache.remove(key)
            memory.remove(key)
            prefs()?.edit()?.remove(key)?.apply()
        }
    }

    /** Tests: as if the app was started again. */
    internal fun forgetCacheForTest() = synchronized(lock) { cache.clear() }
}
