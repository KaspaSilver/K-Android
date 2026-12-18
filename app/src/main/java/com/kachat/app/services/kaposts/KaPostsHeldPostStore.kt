package com.kachat.app.services

import android.content.Context
import com.google.gson.Gson
import com.kachat.app.ui.screens.KaPostDraftStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** The store from the shell, which signs accounts out (`KaChatApp`). */
@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface KaPostsHeldPostStoreDeps {
    fun kaPostsHeldPostStore(): KaPostsHeldPostStore
}

/**
 * The words of a post that isn't on chain yet: held behind the 5-second Undo, going out, or
 * failed (iOS ee5ec98 `KaPostsHeldPostStore`). Those cards live only in memory, so this keeps
 * their text until the post lands. While the app runs the card is the way back (Undo, Retry), so
 * nothing shows anywhere; what a kill leaves behind comes back as an ordinary draft on the next
 * launch ([recover]).
 */
@Singleton
class KaPostsHeldPostStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
) {
    internal data class Entry(
        val id: String,
        val text: String,
        val threadSegments: List<String>,
        val quotedRemoteId: String?,
        val replyRemoteId: String?,
    )

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** The posts this run is looking after, with the account each was written as: its entry
     *  stays under that account even after a switch. */
    private val active = mutableMapOf<String, String>()

    /** Posts [abandon]ed this run, with their account: [recover] may make them drafts, but one
     *  still going out (a send or a thread the switch didn't stop) can still [release] or
     *  re-[hold] its words under the account that wrote it, never the one open now. */
    private val abandoned = mutableMapOf<String, String>()

    private fun currentAddress(): String? =
        try { walletManager.getAddress().takeIf { it.isNotEmpty() } } catch (_: Exception) { null }

    private fun currentKey(): String? = currentAddress()?.let { key(it) }

    /** What one key holds, one entry at a time (iOS 47463893 `SavedList`, audit 2026-12-17-2): an entry this build
     *  can't read is kept as it was for the next [store], and a saved text that isn't a list is copied aside once
     *  (`<key>_unreadable`) and reads as empty, so nothing writes over it unseen. */
    private class Saved(val items: List<Entry>, val unreadable: List<com.google.gson.JsonElement>)

    private fun load(key: String): Saved {
        val raw = runCatching { prefs.getString(key, null) }.getOrNull()
        val read = parse(raw)
        if (read.notAList) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(key)
            if (!prefs.contains(aside)) prefs.edit().putString(aside, raw).apply()
            android.util.Log.w("KaPostsHeldPostStore", "Held posts unreadable: kept aside")
        }
        return Saved(read.items, read.unreadable)
    }

    /** Writes [entries] back with the unreadable ones [load] found; the key goes only when neither is left. */
    private fun store(entries: List<Entry>, unreadable: List<com.google.gson.JsonElement>, key: String) {
        if (entries.isEmpty() && unreadable.isEmpty()) {
            prefs.edit().remove(key).apply()
        } else {
            prefs.edit().putString(key, com.kachat.app.util.SavedJsonList.keeping(gson.toJson(entries), unreadable)).apply()
        }
    }

    /** Starts keeping a post's text, or replaces what's kept (a thread as it goes out). */
    @Synchronized
    fun hold(
        id: String,
        text: String,
        threadSegments: List<String> = emptyList(),
        quotedRemoteId: String? = null,
        replyRemoteId: String? = null,
    ) {
        val key = active[id] ?: abandoned[id] ?: currentKey() ?: return
        if (id !in abandoned) active[id] = key
        val saved = load(key)
        val entries = saved.items.filterNot { it.id == id } +
            Entry(id, text, threadSegments, quotedRemoteId, replyRemoteId)
        store(entries, saved.unreadable, key)
    }

    /** A thread's unposted segments, held the way the composer holds them: the last one is the
     *  text, the others are stacked above it. */
    fun holdThread(id: String, segments: List<String>, replyRemoteId: String? = null) {
        val last = segments.lastOrNull() ?: return
        hold(id, last, threadSegments = segments.dropLast(1), replyRemoteId = replyRemoteId)
    }

    /** The post landed, or was taken back: nothing left to keep. */
    @Synchronized
    fun release(id: String) {
        val key = active.remove(id) ?: abandoned.remove(id) ?: return
        val saved = load(key)
        store(saved.items.filterNot { it.id == id }, saved.unreadable, key)
    }

    /**
     * A held post this run will not send after all: its 5-second countdown was dropped by an
     * account switch, or with its view model; or a failed, Not confirmed or in-flight post (or
     * thread) whose card an account switch took off screen. Its words stay under the account that wrote it, and
     * that account's next [recover] (a switch back to it, or the next launch) makes them a draft.
     * Kept as "active" instead, they were skipped until a cold start.
     */
    @Synchronized
    fun abandon(id: String) {
        active.remove(id)?.let { abandoned[id] = it }
    }

    /**
     * Log Out (an account switch is one too) takes the cards with it: whatever they held, a failed or Not
     * confirmed one included, is found by [recover] at that account's next sign-in, not only after K
     * restarts (iOS 345a03c3, audit 2026-12-03 L11).
     */
    @Synchronized
    fun signedOut() {
        abandoned.putAll(active)
        active.clear()
    }

    /** Hands one kept post to the Drafts screen now. Stays kept if its account isn't the open one. */
    @Synchronized
    fun saveAsDraft(id: String) {
        val key = active[id] ?: abandoned[id] ?: return
        val address = currentAddress() ?: return
        if (key != key(address)) return
        val entry = load(key).items.firstOrNull { it.id == id } ?: return
        saveDraft(entry, address)
        release(id)
    }

    /** What an earlier run left behind becomes drafts. Posts this run still has on screen stay. */
    @Synchronized
    fun recover() {
        val address = currentAddress() ?: return
        val key = key(address)
        val saved = load(key)
        val entries = saved.items
        val leftovers = entries.filter { it.id !in active }
        if (leftovers.isEmpty()) return
        leftovers.forEach { saveDraft(it, address) }
        leftovers.forEach { abandoned.remove(it.id) }
        store(entries.filter { it.id in active }, saved.unreadable, key)
    }

    private fun saveDraft(entry: Entry, address: String) {
        KaPostDraftStore.save(
            context, address, entry.id, entry.text, entry.threadSegments,
            replyRemoteId = entry.replyRemoteId,
            quotedRemoteId = entry.quotedRemoteId,
        )
    }

    companion object {
        private const val PREFS_NAME = "kaposts_held_posts"
        private val gson = Gson()

        private fun key(address: String): String =
            "kachat_kaposts_held_" + address.trim().lowercase()

        /** The saved text entry by entry; one without an id or text is unreadable. Pure, for the tests. */
        internal fun parse(raw: String?): com.kachat.app.util.SavedJsonList.Read<Entry> =
            com.kachat.app.util.SavedJsonList.read(raw) { element ->
                val o = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@read null
                fun string(name: String): String? =
                    o.get(name)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
                val id = string("id") ?: return@read null
                val text = string("text") ?: return@read null
                val segments = o.get("threadSegments")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }
                    .orEmpty()
                Entry(id, text, segments, string("quotedRemoteId"), string("replyRemoteId"))
            }

        /** Delete Account: one wallet's kept posts, from this device. */
        fun removeAllData(context: Context, walletAddress: String) {
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(key(walletAddress)).remove(com.kachat.app.util.SavedJsonList.asideKey(key(walletAddress))).apply()
        }
    }
}
