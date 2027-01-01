package com.kachat.app.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unseen-KaPosts-activity count: what the notifications tab's badge shows.
 *
 * A COUNT, not a feed. The rows are already served by the KaPosts notifications screen straight
 * from the indexer, so storing them a second time would only be a cache that could disagree with
 * it. What cannot be derived from the indexer is how many the user has not looked at yet, which
 * is what this persists.
 *
 * Matches iOS's KaPostsNotificationCenter.
 */
@Singleton
class KaPostsUnseenStore @Inject constructor(
    @ApplicationContext context: Context,
    private val walletManager: WalletManager,
) {
    private val prefs = context.getSharedPreferences("kaposts_unseen", Context.MODE_PRIVATE)

    private val _unseenCount = MutableStateFlow(0)

    /** How many notifications have arrived since the user last opened the KaPosts bell. */
    val unseenCount: StateFlow<Int> = _unseenCount.asStateFlow()

    /** The account [unseenCount] was loaded for. The count is read and saved under this address,
     *  not whatever wallet is current at write time, so one account's number never lands under
     *  another's key (iOS 369794e). */
    private var loadedWallet: String? = null

    @Synchronized
    private fun load(address: String?) {
        if (address == loadedWallet) return
        loadedWallet = address
        _unseenCount.value = address?.let { prefs.getInt(key(it), 0).coerceAtLeast(0) } ?: 0
        dismissedIdList = address?.let { decodeIds(prefs.getString(dismissedKey(it), null)) } ?: emptyList()
        dismissedIds = dismissedIdList.toSet()
        clearedThrough = address?.let { prefs.getLong(clearedThroughKey(it), 0L) } ?: 0L
    }

    private fun walletAddressOrNull(): String? =
        try { walletManager.getAddress() } catch (_: Exception) { null }

    private fun key(wallet: String) = "unseen_$wallet"
    private fun dismissedKey(wallet: String) = "dismissed_$wallet"
    private fun clearedThroughKey(wallet: String) = "clearedThrough_$wallet"

    /** Rows deleted from the bell (iOS a0271930, owner 2026-11-28), oldest first, newest 1,000
     *  kept. The indexer serves them again on every load, so the list leaves them out here. */
    private var dismissedIdList: List<String> = emptyList()
    @Volatile var dismissedIds: Set<String> = emptySet()
        private set

    // After everything it sets: properties are made in the order they stand.
    init {
        // Log Out, sign-in, import and account switches all change the active address; none of
        // them reloaded the count, so the last account's count stayed on the dock and the next
        // poll added to it and saved it under the new account (iOS 369794e).
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default).launch {
            walletManager.activeAddressFlow.collect { address -> load(address) }
        }
    }
    /** Clear All: everything up to this time (ms, the newest row it cleared) stays out. */
    @Volatile var clearedThrough: Long = 0L
        private set

    /** Delete Account: one wallet's count and what it removed from the bell, from this device
     *  (iOS 9e22075, a0271930). */
    @Synchronized
    fun removeAllData(walletAddress: String) {
        prefs.edit()
            .remove(key(walletAddress))
            .remove(dismissedKey(walletAddress))
            .remove(clearedThroughKey(walletAddress))
            .apply()
        if (loadedWallet == walletAddress) {
            loadedWallet = null
            _unseenCount.value = 0
            dismissedIdList = emptyList()
            dismissedIds = emptySet()
            clearedThrough = 0L
        }
    }

    /** Whether the person removed this notification from the bell (iOS `isRemoved`). */
    fun isRemoved(id: String, timestampMs: Long): Boolean = isRemoved(id, timestampMs, dismissedIds, clearedThrough)

    /** Swipe to delete in the bell (iOS `dismiss(id:)`). */
    @Synchronized
    fun dismiss(id: String) {
        reloadIfNeeded()
        val wallet = loadedWallet ?: return
        if (id in dismissedIds) return
        dismissedIdList = rememberCapped(dismissedIdList, listOf(id), MAX_REMEMBERED)
        dismissedIds = dismissedIdList.toSet()
        prefs.edit().putString(dismissedKey(wallet), encodeIds(dismissedIdList)).apply()
    }

    /** Clear All: hides every notification up to [through] (ms; iOS `clearAll(through:)`). */
    @Synchronized
    fun clearAll(through: Long) {
        reloadIfNeeded()
        val wallet = loadedWallet ?: return
        if (through <= clearedThrough) return
        clearedThrough = through
        prefs.edit().putLong(clearedThroughKey(wallet), through).apply()
    }

    /** Loads the active wallet's count; call before reading and on account switches. */
    @Synchronized
    fun reloadIfNeeded() {
        load(walletAddressOrNull())
    }

    /**
     * Adds newly-arrived activity to the count. [KaPostsNotificationPoller] calls it with the
     * wallet's own actions and hidden people already taken out.
     */
    @Synchronized
    fun recordArrivals(count: Int) {
        if (count <= 0) return
        reloadIfNeeded()
        val wallet = loadedWallet ?: return
        _unseenCount.value += count
        lastArrivalAt = System.currentTimeMillis()
        prefs.edit().putInt(key(wallet), _unseenCount.value).apply()
    }

    /** When activity last arrived (this run, epoch ms, 0 = none): the notifications screen
     *  reloads when it is newer than its own last load (iOS 33095ac). */
    @Volatile
    var lastArrivalAt: Long = 0L
        private set

    /** The user has opened the KaPosts notifications screen; nothing is unseen any more. */
    @Synchronized
    fun markAllSeen() {
        reloadIfNeeded()
        val wallet = loadedWallet ?: return
        if (_unseenCount.value == 0) return
        _unseenCount.value = 0
        prefs.edit().putInt(key(wallet), 0).apply()
    }

    /**
     * Capped in the label rather than in the stored value, so the real number survives a long
     * absence and only its rendering is abbreviated.
     */
    fun badgeText(count: Int): String = if (count > 99) "99+" else count.toString()

    companion object {
        /** How many removed ids are remembered (iOS `maxRemembered`). */
        const val MAX_REMEMBERED = 1000

        /** iOS `isRemoved`: at or before the Clear All time, or deleted by id. Pure, for tests. */
        fun isRemoved(id: String, timestampMs: Long, dismissedIds: Set<String>, clearedThrough: Long): Boolean =
            timestampMs <= clearedThrough || id in dismissedIds

        /** The page reached what Clear All hid: nothing older can show, so paging stops (iOS
         *  a0271930 `oldestSeenTimestamp <= clearedThrough`). Pure, for tests. */
        fun reachedCleared(oldestSeenMs: Long, clearedThrough: Long): Boolean = oldestSeenMs <= clearedThrough

        /** [list] (oldest first) with the [ids] it lacks added, then the newest [max] kept (iOS
         *  `rememberRemoved`). Pure, for tests. */
        fun rememberCapped(list: List<String>, ids: List<String>, max: Int): List<String> {
            val have = list.toHashSet()
            val fresh = ids.filter { have.add(it) }
            if (fresh.isEmpty()) return list
            val all = list + fresh
            return if (all.size > max) all.drop(all.size - max) else all
        }

        internal fun encodeIds(ids: List<String>): String = org.json.JSONArray(ids).toString()

        internal fun decodeIds(raw: String?): List<String> {
            if (raw.isNullOrEmpty()) return emptyList()
            return runCatching {
                val array = org.json.JSONArray(raw)
                List(array.length()) { array.getString(it) }
            }.getOrDefault(emptyList())
        }
    }
}
