package com.kachat.app.repository

import android.content.Context
import com.google.gson.Gson
import com.kachat.app.services.WalletManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One wallet's Message Requests state (NO_HANDSHAKE_MESSAGING.md, iOS `ChatRequestState`), stored
 * per wallet beside the chats. Addresses are lowercased.
 */
data class ChatRequestState(
    val accepted: Set<String> = emptySet(),
    /** Chats started as Private: never sent with the inbox tag. */
    val privateChats: Set<String> = emptySet(),
    /** Rejected: ignored until the user writes to them. As [ChatRequestStore.state] gives it, everyone blocked on a post, in
     *  a room or in User Info too: one block covers all of it (iOS 38e3570e `isChatBlocked`, audit 2026-12-28 M2: one made
     *  on a post or in a room let their private messages through). */
    val blocked: Set<String> = emptySet(),
    /** Addresses we have already sent our one inbox-tagged first message to. */
    val inboxTagged: Set<String> = emptySet(),
    /** Newest inbox message seen, for the next lookup. */
    val inboxCursor: Long = 0L,
    /** When this wallet first ran with Message Requests. A chat whose first message is older is
     *  an ordinary chat - nothing that existed before becomes a request. A state made now (a new phone, a reinstall, an
     *  import) starts when Message Requests shipped, not today: a restore would otherwise take every stranger who ever wrote
     *  for a chat from before (iOS 75f61141, audit 2026-12-20 M4). */
    val startedAt: Long = SHIPPED,
    /** When each block that was lifted ended, by address: what they wrote while it held isn't looked for again (iOS e0b9b90f
     *  `blockedUntil`, audit 2027-01-02). */
    val blockedUntil: Map<String, Long> = emptyMap(),
) {
    companion object {
        /** 2026-10-01 00:00 UTC, the day Message Requests came in (5.2). */
        const val SHIPPED = 1_790_812_800_000L
    }
}

@Singleton
class ChatRequestStore @Inject constructor(
    @ApplicationContext context: Context,
    private val walletManager: WalletManager,
    /** Posts' and rooms' block list, per account. */
    private val settings: AppSettingsRepository,
) {
    private val prefs = context.getSharedPreferences("kachat_chat_requests", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** Posts' and rooms' blocked by wallet, lowercase: kept in step by the collector below. */
    private val postsBlocked = java.util.concurrent.ConcurrentHashMap<String, Set<String>>()
    private val cache = java.util.concurrent.ConcurrentHashMap<String, ChatRequestState>()
    private val lock = Any()

    /** Bumped on every accept / reject / private / block change, so lists re-filter. */
    private val _revision = MutableStateFlow(0)
    val revision: StateFlow<Int> = _revision.asStateFlow()

    init {
        scope.launch {
            walletManager.activeAddressFlow.collectLatest { address ->
                if (address == null) return@collectLatest
                settings.kapostsBlocked(address).distinctUntilChanged().collect { list ->
                    val now = list.mapTo(HashSet()) { it.lowercase() }
                    if (postsBlocked.put(address.lowercase(), now) != now) _revision.update { it + 1 }
                }
            }
        }
    }

    private fun postsBlocked(wallet: String, address: String = wallet): Set<String> = postsBlocked[wallet] ?: run {
        // before the collector's first value (a push that started K): read here, or a blocked sender would ring
        val read = runCatching { runBlocking { settings.kapostsBlocked(address).first() } }.getOrNull()
            ?.mapTo(HashSet()) { it.lowercase() } ?: return emptySet()
        postsBlocked.putIfAbsent(wallet, read) ?: read
    }

    private fun changePostsBlocked(address: String, blocks: Boolean) {
        val wallet = activeWallet() ?: return
        val key = address.lowercase()
        val now = postsBlocked(wallet.lowercase(), wallet)
        if ((key in now) == blocks) return
        postsBlocked[wallet.lowercase()] = if (blocks) now + key else now - key
        scope.launch {
            settings.updateKapostsModeration(wallet) { muted, blocked ->
                val others = blocked.filterTo(HashSet()) { !it.equals(key, ignoreCase = true) }
                if (blocks) muted.filterTo(HashSet()) { !it.equals(key, ignoreCase = true) } to others + key else muted to others
            }
        }
    }

    /** Gson leaves a missing field null whatever Kotlin says, so state saved before a field
     *  existed is read through this nullable shape (iOS decodes the same way). */
    private data class Stored(
        val accepted: List<String>? = null,
        val privateChats: List<String>? = null,
        val blocked: List<String>? = null,
        val inboxTagged: List<String>? = null,
        val inboxCursor: Long? = null,
        val startedAt: Long? = null,
        val blockedUntil: Map<String, Long>? = null,
    )

    private fun key(wallet: String) = "kachat_chat_requests_v1." + wallet.lowercase()

    private fun activeWallet(): String? = runCatching { walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The wallet's state, everyone blocked anywhere in [ChatRequestState.blocked]. */
    fun state(wallet: String? = activeWallet()): ChatRequestState {
        val stored = stored(wallet)
        val elsewhere = wallet?.let { postsBlocked(it.lowercase(), it) }.orEmpty()
        return if (stored.blocked.containsAll(elsewhere)) stored else stored.copy(blocked = stored.blocked + elsewhere)
    }

    /** What is saved here, loaded (or started) on first use. */
    private fun stored(wallet: String?): ChatRequestState {
        val w = wallet?.lowercase() ?: return ChatRequestState()
        cache[w]?.let { return it }
        synchronized(lock) {
            cache[w]?.let { return it }
            val raw = prefs.getString(key(w), null)
            if (raw != null && isForeignRecord(raw)) {
                // Written by a release build that renamed the fields (audit AND-001). Its four
                // lists share one type, so reading it could file the blocked list as the
                // accepted one; it is reset instead, once, and rebuilt like a first run below.
                android.util.Log.w("ChatRequestStore", "Reset Message Requests state saved in an unreadable shape")
            }
            val state = raw?.let { decode(it) } ?: run {
                // First run with Message Requests: everything already here stays an ordinary chat.
                ChatRequestState().also { save(w, it) }
            }
            cache[w] = state
            return state
        }
    }

    private fun save(wallet: String, state: ChatRequestState) {
        prefs.edit().putString(key(wallet), encode(state)).apply()
    }

    fun update(wallet: String? = activeWallet(), change: (ChatRequestState) -> ChatRequestState) {
        val w = wallet?.lowercase() ?: return
        synchronized(lock) {
            val updated = change(stored(w))
            cache[w] = updated
            save(w, updated)
        }
        _revision.update { it + 1 }
    }

    /** The active wallet's state, re-emitted on a wallet switch or any change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun stateFlow(): Flow<ChatRequestState> =
        combine(walletManager.activeAddressFlow, revision) { address, _ -> state(address) }

    fun isBlocked(address: String): Boolean = state().blocked.contains(address.lowercase())
    fun isPrivate(address: String): Boolean = state().privateChats.contains(address.lowercase())

    /** Accept: writing to someone, an explicit Accept, or starting a chat - and it lifts a block. */
    fun accept(address: String) {
        val k = address.lowercase()
        val current = state()
        if (current.accepted.contains(k) && !current.blocked.contains(k)) return
        noteBlockEnds(k)
        changePostsBlocked(k, blocks = false)
        update { it.copy(accepted = it.accepted + k, blocked = it.blocked - k) }
    }

    /** Reject: blocked in Posts and rooms too. */
    fun block(address: String) {
        val k = address.lowercase()
        changePostsBlocked(k, blocks = true)
        update { it.copy(blocked = it.blocked + k, accepted = it.accepted - k, privateChats = it.privateChats - k) }
    }

    /** Before a block is lifted, however it is. */
    private fun noteBlockEnds(k: String) {
        if (!isBlocked(k)) return
        update { it.copy(blockedUntil = it.blockedUntil + (k to System.currentTimeMillis() - DeletionMark.STARTING_NOW_MARGIN_MS)) }
    }

    /** Unblock, wherever they were blocked. */
    fun unblock(address: String) {
        val k = address.lowercase()
        noteBlockEnds(k)
        changePostsBlocked(k, blocks = false)
        if (stored(activeWallet()).blocked.contains(k)) update { it.copy(blocked = it.blocked - k) }
        else _revision.update { it + 1 }
    }

    fun setPrivate(address: String, isPrivate: Boolean) {
        val k = address.lowercase()
        noteBlockEnds(k)
        changePostsBlocked(k, blocks = false)
        update {
            it.copy(
                privateChats = if (isPrivate) it.privateChats + k else it.privateChats - k,
                accepted = it.accepted + k,
                blocked = it.blocked - k,
            )
        }
    }

    /**
     * Deleting a chat forgets that it was accepted (or Private): a new chat from that person,
     * after the deletion, lands in Message Requests. A block stays as it was (iOS 4b00a5f
     * forgetChatAcceptance).
     */
    fun forgetChatAcceptance(address: String, wallet: String? = activeWallet()) {
        val k = address.lowercase()
        val current = state(wallet)
        if (!current.accepted.contains(k) && !current.privateChats.contains(k)) return
        update(wallet) { it.copy(accepted = it.accepted - k, privateChats = it.privateChats - k) }
    }

    /** [wallet]: the account that sent the tagged message, never whichever is signed in when its submit returns (iOS
     *  7d3fc478, audit 2026-12-08-3 L8). */
    fun markInboxTagged(address: String, wallet: String? = activeWallet()) {
        val k = address.lowercase()
        update(wallet) { it.copy(inboxTagged = it.inboxTagged + k) }
    }

    /** The tagged first message to [address] never landed: the next one is tagged too, or they'd never find anything sent
     *  after it (iOS e0b9b90f, audit 2027-01-02 L7). */
    fun clearInboxTagged(address: String, wallet: String) {
        val k = address.lowercase()
        update(wallet) { it.copy(inboxTagged = it.inboxTagged - k) }
    }

    fun setInboxCursor(wallet: String, cursor: Long) {
        update(wallet) { if (cursor > it.inboxCursor) it.copy(inboxCursor = cursor) else it }
    }

    /** Back to [floor], when it's past it: the inbox is read again from there (`rewindForQuantumSafeCatchUp`). */
    fun rewindInboxCursor(wallet: String, floor: Long) {
        update(wallet) { if (it.inboxCursor > floor) it.copy(inboxCursor = floor) else it }
    }

    /** Everything kept for [wallet]: it's going off this device (iOS bfe9f022). */
    fun removeAllData(wallet: String) {
        val w = wallet.lowercase()
        synchronized(lock) {
            cache.remove(w)
            prefs.edit().remove(key(w)).remove(notifiedKey(w)).apply()
        }
        _revision.update { it + 1 }
    }

    // Push: whom the "New message request" notification has already rung, once per sender
    // (iOS keeps this in the notification extension as `chat_request_notified`).

    private fun notifiedKey(wallet: String) = "kachat_chat_request_notified." + wallet.lowercase()

    /** Records [address] as rung; false when it already was. */
    fun markRequestNotified(address: String, wallet: String? = activeWallet()): Boolean {
        val w = wallet ?: return false
        synchronized(lock) {
            val set = prefs.getStringSet(notifiedKey(w), emptySet()).orEmpty()
            val k = address.lowercase()
            if (k in set) return false
            prefs.edit().putStringSet(notifiedKey(w), set + k).apply()
            return true
        }
    }

    /** This person's first message rings again: their chat was deleted (iOS e0b9b90f `forgetRequestRang`). */
    fun forgetRequestRang(address: String, wallet: String) {
        synchronized(lock) {
            val set = prefs.getStringSet(notifiedKey(wallet), emptySet()).orEmpty()
            val k = address.lowercase()
            if (k in set) prefs.edit().putStringSet(notifiedKey(wallet), set - k).apply()
        }
    }

    companion object {
        private val gson = Gson()

        /** [Stored]'s field names, as Gson writes them. app/proguard-rules.pro keeps them in
         *  release builds; ChatRequestStoreTest checks the set against the class. */
        internal val STORED_FIELDS = setOf("accepted", "privateChats", "blocked", "inboxTagged", "inboxCursor", "startedAt", "blockedUntil")

        internal fun encode(state: ChatRequestState): String = gson.toJson(
            Stored(
                accepted = state.accepted.toList(),
                privateChats = state.privateChats.toList(),
                blocked = state.blocked.toList(),
                inboxTagged = state.inboxTagged.toList(),
                inboxCursor = state.inboxCursor,
                startedAt = state.startedAt,
                blockedUntil = state.blockedUntil,
            )
        )

        /** A record written with renamed fields (a release build without the keep rule). */
        internal fun isForeignRecord(json: String): Boolean =
            com.kachat.app.util.PersistedJson.hasForeignFields(json, STORED_FIELDS)

        /** The saved state; null when the record does not parse or [isForeignRecord] - the
         *  caller then starts over rather than misread it. */
        internal fun decode(json: String): ChatRequestState? {
            if (isForeignRecord(json)) return null
            val stored = try { gson.fromJson(json, Stored::class.java) } catch (e: Exception) { null } ?: return null
            return ChatRequestState(
                accepted = stored.accepted.orEmpty().toSet(),
                privateChats = stored.privateChats.orEmpty().toSet(),
                blocked = stored.blocked.orEmpty().toSet(),
                inboxTagged = stored.inboxTagged.orEmpty().toSet(),
                inboxCursor = stored.inboxCursor ?: 0L,
                startedAt = stored.startedAt ?: ChatRequestState.SHIPPED,
                blockedUntil = stored.blockedUntil.orEmpty(),
            )
        }

        /**
         * A conversation someone else started that the user hasn't accepted (iOS
         * `isMessageRequest`). Writing to them, a manually added contact, an explicit Accept, or a
         * chat that already existed when Message Requests arrived (its first message, or the
         * contact itself, predates [ChatRequestState.startedAt]) all make it an ordinary chat.
         */
        fun isMessageRequest(
            contactId: String,
            contactAddedAt: Long,
            myAddress: String?,
            state: ChatRequestState,
            firstMessageAt: Long?,
            anySent: Boolean,
            /** What came from them is only rows K made (gift requests, gift and invite notes): a request whatever its
             *  date, as a restore or a second phone files them dated before [ChatRequestState.startedAt] (iOS 7d3fc478
             *  `isOnlyLocalRows`, audit 2026-12-07-2 M2). */
            onlyLocalRows: Boolean = false,
        ): Boolean {
            val address = contactId.lowercase()
            if (myAddress != null && address == myAddress.lowercase()) return false
            if (address in state.accepted || address in state.privateChats || address in state.blocked) return false
            if (anySent) return false
            val first = firstMessageAt ?: return false
            if (onlyLocalRows) return true
            return first >= state.startedAt && contactAddedAt >= state.startedAt
        }

        /**
         * Whether a 1:1 push from this contact is an ordinary chat (iOS 5d9bb760
         * `SharedContact.accepted`, audit 2026-12-01 M6): written to, accepted (Accept, a Private
         * chat), from before Message Requests, or a chat that already isn't a request. A contact
         * made only by looking at someone (a room or group member's User Info) whose first message
         * this is reads as [isMessageRequest] will once it lands, so it goes through Who Can
         * Message You? and the request ring like any stranger's. With no message stored yet
         * ([firstMessageAt] null) the incoming one counts as the first, sent now. Blocked is never
         * accepted (the caller checks it first anyway).
         */
        fun isAcceptedForPush(
            contactId: String,
            contactAddedAt: Long,
            myAddress: String?,
            state: ChatRequestState,
            firstMessageAt: Long?,
            anySent: Boolean,
        ): Boolean {
            if (contactId.lowercase() in state.blocked) return false
            return !isMessageRequest(
                contactId = contactId,
                contactAddedAt = contactAddedAt,
                myAddress = myAddress,
                state = state,
                firstMessageAt = firstMessageAt ?: Long.MAX_VALUE,
                anySent = anySent,
            )
        }
    }
}
