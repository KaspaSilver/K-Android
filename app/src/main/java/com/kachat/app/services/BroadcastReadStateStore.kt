package com.kachat.app.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What has been read in each public room, per wallet - the Public Chats list's unread counts.
 *
 * A room's marker is the block time up to which the reader has seen it: messages from other people
 * newer than that are unread. A room seen for the first time counts from now rather than from the
 * start of its history, so joining #kaspa does not arrive with thirty days of badge. Rooms can also
 * be marked unread by hand, which shows a badge with nothing new in them. Mirrors iOS's
 * BroadcastService read state.
 */
@Singleton
class BroadcastReadStateStore @Inject constructor(
    @ApplicationContext private val context: Context,
    /** A room read, or left for good, takes its reactions with it (iOS 5455cd09). */
    private val unreadReactions: UnreadReactions,
) {
    data class State(
        val lastReadByChannel: Map<String, Long> = emptyMap(),
        val manuallyUnread: Set<String> = emptySet(),
        /** Default rooms switched off in Public Chats settings: out of the list, never
         *  notifying, never counted. */
        val hiddenCurated: Set<String> = emptySet(),
        /** Per room, messages that arrived after it was read but carry an older block time than
         *  its marker (iOS e0ecf6ec `lateUnreadByChannel`, audit 2026-11-29): a row the indexer
         *  served late was never counted, since unread is "newer than the marker". Cleared by
         *  reading the room. */
        val lateUnread: Map<String, Set<String>> = emptyMap(),
    )

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Any()
    private var wallet: String? = null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Points the store at [address]'s read state, loading it. Safe to call on every emission. */
    fun setCurrentWallet(address: String?) = synchronized(lock) {
        val key = address?.lowercase()?.takeIf { it.isNotEmpty() }
        if (key == wallet) return@synchronized
        wallet = key
        _state.value = if (key == null) State() else load(key)
    }

    /** Starts a marker at [nowMs] for every room that has none - "counts from now". */
    fun seedIfMissing(channels: Collection<String>, nowMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val current = _state.value
        val missing = channels.filter { it !in current.lastReadByChannel }
        if (missing.isEmpty() || wallet == null) return@synchronized
        save(current.copy(lastReadByChannel = current.lastReadByChannel + missing.associateWith { nowMs }))
    }

    /** Everything in [channel] up to [upToMs] has been seen, and any hand-set unread is cleared. */
    fun markRead(channel: String, upToMs: Long) = synchronized(lock) {
        val owner = wallet ?: return@synchronized
        unreadReactions.read(owner, UnreadReactions.Place.room(channel))
        val current = _state.value
        val marker = maxOf(upToMs, current.lastReadByChannel[channel] ?: 0L)
        save(
            current.copy(
                lastReadByChannel = current.lastReadByChannel + (channel to marker),
                manuallyUnread = current.manuallyUnread - channel,
                lateUnread = current.lateUnread - channel,
            )
        )
    }

    /**
     * [ids] just arrived in [channel] late (see [State.lateUnread]); at most
     * [com.kachat.app.services.publicchats.RoomLateUnread.CAP_PER_ROOM] are kept per room. [owner]
     * is the account they were judged for: nothing is filed once another is loaded.
     */
    fun noteLateUnread(owner: String, channel: String, ids: Collection<String>) = synchronized(lock) {
        if (wallet == null || wallet != owner.lowercase() || ids.isEmpty()) return@synchronized
        val current = _state.value
        val held = current.lateUnread[channel].orEmpty()
        val next = com.kachat.app.services.publicchats.RoomLateUnread.added(held, ids)
        if (next != held) save(current.copy(lateUnread = current.lateUnread + (channel to next)))
    }

    /** Puts a badge back on [channel] so it is come across again. */
    fun markUnread(channel: String) = synchronized(lock) {
        if (wallet == null) return@synchronized
        val current = _state.value
        save(current.copy(manuallyUnread = current.manuallyUnread + channel))
    }

    /** The account this store is pointed at (lowercased), or null. */
    val currentWallet: String? get() = synchronized(lock) { wallet }

    /** Changes the switched-off default rooms in one step: a retired room's switched-off state
     *  moving to its replacement, or rooms the indexer dropped being forgotten (iOS 961fc05a
     *  `updateSavedHiddenCuratedChannels`). */
    fun updateHiddenCurated(change: (Set<String>) -> Set<String>) = synchronized(lock) {
        if (wallet == null) return@synchronized
        val current = _state.value
        val next = change(current.hiddenCurated)
        if (next != current.hiddenCurated) save(current.copy(hiddenCurated = next))
    }

    /**
     * Since when each switched-off room has been missing from the default rooms (millis), for this
     * account (iOS 961fc05a `kachat_broadcast_hidden_missing_<wallet>`): a room the indexer stops
     * listing is forgotten only after a grace period ([com.kachat.app.services.publicchats.DroppedDefaultRooms]).
     */
    fun hiddenMissingSince(): Map<String, Long> = synchronized(lock) {
        val key = wallet ?: return@synchronized emptyMap()
        runCatching {
            val json = JSONObject(prefs.getString("hidden_missing_$key", null) ?: "{}")
            json.keys().asSequence().associateWith { json.getLong(it) }
        }.getOrDefault(emptyMap())
    }

    fun setHiddenMissingSince(map: Map<String, Long>) = synchronized(lock) {
        val key = wallet ?: return@synchronized
        if (map.isEmpty()) {
            prefs.edit().remove("hidden_missing_$key").apply()
        } else {
            val json = JSONObject().apply { map.forEach { (name, ms) -> put(name, ms) } }
            prefs.edit().putString("hidden_missing_$key", json.toString()).apply()
        }
    }

    /** Whether this account's rooms were silenced once on this build (iOS ef760cfa
     *  `kachat_rooms_silenced_once_v1_<wallet>`). True with no account, so nothing happens. */
    fun roomsSilencedOnce(): Boolean = synchronized(lock) {
        val key = wallet ?: return@synchronized true
        prefs.getBoolean("rooms_silenced_once_v1_$key", false)
    }

    fun markRoomsSilencedOnce() = synchronized(lock) {
        val key = wallet ?: return@synchronized
        prefs.edit().putBoolean("rooms_silenced_once_v1_$key", true).apply()
    }

    /** Whether this account's rooms K had added were cleared once (iOS 824a30bb
     *  `kachat_rooms_opt_in_v1_<wallet>`, Public Chats starts empty). True with no account, so
     *  nothing happens. */
    fun roomsOptInDone(): Boolean = synchronized(lock) {
        val key = wallet ?: return@synchronized true
        prefs.getBoolean("rooms_opt_in_v1_$key", false)
    }

    fun markRoomsOptInDone() = synchronized(lock) {
        val key = wallet ?: return@synchronized
        prefs.edit().putBoolean("rooms_opt_in_v1_$key", true).apply()
    }

    /**
     * The rooms this account has joined that the indexer's `/broadcast-channels` listed, per
     * account (iOS 35b112ce `kachat_rooms_indexer_listed_v1_<wallet>`): the ones that leave when
     * the indexer drops them ([com.kachat.app.services.publicchats.PublicChatDefaultRooms]). A
     * room off the list and not joined is forgotten, so joining it later by name makes it an
     * ordinary room. Per indexer once it isn't the default one (iOS audit 2026-11-27 L12).
     */
    fun indexerListedRooms(): Set<String> = synchronized(lock) {
        val key = wallet ?: return@synchronized emptySet()
        prefs.getStringSet(indexerListedKey(key), null)?.toSet().orEmpty()
    }

    /** Changes the indexer-listed rooms; [change] gets the saved set. */
    fun updateIndexerListed(change: (Set<String>) -> Set<String>) = synchronized(lock) {
        val key = wallet ?: return@synchronized
        val stored = prefs.getStringSet(indexerListedKey(key), null)?.toSet().orEmpty()
        val next = change(stored)
        if (next == stored) return@synchronized
        prefs.edit().putStringSet(indexerListedKey(key), next).apply()
    }

    private fun indexerListedKey(wallet: String) =
        "rooms_indexer_listed_v1_$wallet" + com.kachat.app.services.IndexerTrackedRooms.currentIndexerSuffix()

    /**
     * Before iOS 35b112ce (2026-11-26) only the rooms K joined for the person were kept
     * (`rooms_auto_joined_v1_<wallet>`). Read once, into the indexer-listed set, and removed;
     * empty when there was none.
     */
    fun takeLegacyAutoJoined(): Set<String> = synchronized(lock) {
        val key = wallet ?: return@synchronized emptySet()
        val legacyKey = "rooms_auto_joined_v1_$key"
        if (!prefs.contains(legacyKey)) return@synchronized emptySet()
        val legacy = prefs.getStringSet(legacyKey, null)?.toSet().orEmpty()
        prefs.edit().remove(legacyKey).apply()
        legacy
    }

    /** A room left for good takes its read state with it. */
    fun forget(channel: String) = synchronized(lock) {
        val owner = wallet ?: return@synchronized
        unreadReactions.read(owner, UnreadReactions.Place.room(channel))
        val current = _state.value
        save(
            current.copy(
                lastReadByChannel = current.lastReadByChannel - channel,
                manuallyUnread = current.manuallyUnread - channel,
                lateUnread = current.lateUnread - channel,
            )
        )
    }

    private fun load(key: String): State {
        val markers = runCatching {
            val json = JSONObject(prefs.getString("last_read_$key", null) ?: "{}")
            json.keys().asSequence().associateWith { json.getLong(it) }
        }.getOrDefault(emptyMap())
        val unread = prefs.getStringSet("manual_unread_$key", emptySet())?.toSet().orEmpty()
        val hidden = prefs.getStringSet("hidden_curated_$key", emptySet())?.toSet().orEmpty()
        val late = runCatching {
            val json = JSONObject(prefs.getString(lateUnreadKey(key), null) ?: "{}")
            json.keys().asSequence().associateWith { channel ->
                val ids = json.getJSONArray(channel)
                (0 until ids.length()).mapTo(LinkedHashSet()) { ids.getString(it) } as Set<String>
            }.filterValues { it.isNotEmpty() }
        }.getOrDefault(emptyMap())
        return State(markers, unread, hidden, late)
    }

    private fun save(state: State) {
        val key = wallet ?: return
        _state.value = state
        val json = JSONObject().apply { state.lastReadByChannel.forEach { (channel, ms) -> put(channel, ms) } }
        val late = state.lateUnread.filterValues { it.isNotEmpty() }
        prefs.edit()
            .putString("last_read_$key", json.toString())
            .putStringSet("manual_unread_$key", state.manuallyUnread)
            .putStringSet("hidden_curated_$key", state.hiddenCurated)
            .apply {
                if (late.isEmpty()) {
                    remove(lateUnreadKey(key))
                } else {
                    val lateJson = JSONObject().apply { late.forEach { (channel, ids) -> put(channel, org.json.JSONArray(ids.toList())) } }
                    putString(lateUnreadKey(key), lateJson.toString())
                }
            }
            .apply()
    }

    companion object {
        private const val PREFS = "kachat_broadcast_read_state"

        /** iOS e0ecf6ec `kachat_broadcast_late_unread_<wallet>`; removed on Delete Account
         *  ([AccountFeatureCleanup]). [wallet] lowercased. */
        fun lateUnreadKey(wallet: String): String = "kachat_broadcast_late_unread_$wallet"
    }
}
