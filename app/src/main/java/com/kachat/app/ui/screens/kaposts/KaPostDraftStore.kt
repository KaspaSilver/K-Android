package com.kachat.app.ui.screens

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * A post saved for later: the whole composer state, not just its text.
 *
 * Stored per wallet and never sent anywhere - a draft is a private note to yourself until you
 * deliberately post it, so it has no on-chain footprint and stays out of backups. Mirrors iOS's
 * `KaPostSavedDraft` / `KaPostsDraftStore`.
 */
data class KaPostSavedDraft(
    val id: String,
    val text: String,
    val threadSegments: List<String>,
    /**
     * The post this draft REPLIES to, when it was written as a reply. Only the id is kept - the
     * post itself is resolved on open, so a draft never carries a stale copy of someone else's
     * post. Null for a plain post or a thread.
     */
    val replyRemoteId: String? = null,
    /** The post this draft QUOTES, when it was written as a quote. Same id-only rule. */
    val quotedRemoteId: String? = null,
    /** A poll's options and how long its voting stays open (iOS 38e3570e, audit 2026-12-28: only its question was kept). */
    val pollOptions: List<String>? = null,
    val pollHours: Int? = null,
    val savedAt: Long,
) {
    /** One line for the drafts list: the first segment that has anything in it. */
    val preview: String
        get() = (listOf(text) + threadSegments).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

    /** Everything this draft would post, for the "3 posts" count on its row. */
    val segmentCount: Int
        get() = (listOf(text) + threadSegments).count { it.isNotBlank() }
}

/** What a composer with Poll on saves beside its question. */
data class KaPostDraftPoll(val options: List<String>, val hours: Int)

object KaPostDraftStore {
    private const val PREFS = "kachat_kaposts_drafts"

    private fun key(walletAddress: String) = "drafts_" + walletAddress.replace(":", "_")

    fun load(context: Context, walletAddress: String): List<KaPostSavedDraft> {
        if (walletAddress.isEmpty()) return emptyList()
        return readSaved(context, walletAddress).items
    }

    /**
     * [walletAddress]'s drafts one entry at a time (iOS 1c54aa68 `SavedList.read`, audit 2026-12-10-4 M1): a draft this
     * build can't read is kept as it was and written back after the others, and a saved text that isn't a list is
     * copied aside (once, `<key>_unreadable`) and reads as empty, so no save writes over it. Newest first.
     */
    private fun readSaved(context: Context, walletAddress: String): com.kachat.app.util.SavedJsonList.Read<KaPostSavedDraft> {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val storeKey = key(walletAddress)
        val raw = runCatching { prefs.getString(storeKey, null) }.getOrNull()
        val read = parse(raw)
        if (read.notAList) {
            val aside = com.kachat.app.util.SavedJsonList.asideKey(storeKey)
            if (!prefs.contains(aside)) prefs.edit().putString(aside, raw).apply()
            android.util.Log.w("KaPostDraftStore", "Saved drafts unreadable: kept aside")
        } else if (read.unreadable.isNotEmpty()) {
            android.util.Log.w("KaPostDraftStore", "${read.unreadable.size} drafts unreadable: kept as they were")
        }
        return com.kachat.app.util.SavedJsonList.Read(read.items.sortedByDescending { it.savedAt }, read.unreadable, read.notAList)
    }

    /** The saved text entry by entry; one without an id is unreadable. Pure, for the tests. */
    internal fun parse(raw: String?): com.kachat.app.util.SavedJsonList.Read<KaPostSavedDraft> =
        com.kachat.app.util.SavedJsonList.read(raw) { element ->
            val o = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@read null
            val id = o.get("id")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString ?: return@read null
            fun optString(name: String): String =
                o.get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
            val segments = o.get("threadSegments")?.let { value ->
                if (!value.isJsonArray) return@read null
                value.asJsonArray.map { it.asString }
            }.orEmpty()
            KaPostSavedDraft(
                id = id,
                text = optString("text"),
                threadSegments = segments,
                // Absent in drafts saved before replies had a parent - decodes to null, so
                // nothing stored earlier is disturbed.
                replyRemoteId = optString("replyRemoteId").takeIf { it.isNotEmpty() },
                quotedRemoteId = optString("quotedRemoteId").takeIf { it.isNotEmpty() },
                pollOptions = o.get("pollOptions")?.takeIf { it.isJsonArray }?.asJsonArray
                    ?.mapNotNull { e -> e.takeIf { it.isJsonPrimitive }?.asString },
                pollHours = o.get("pollHours")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.asInt,
                savedAt = o.get("savedAt")?.takeIf { it.isJsonPrimitive }?.asLong ?: 0L,
            )
        }

    /** Saves a new draft, or updates [id] when re-saving one that was opened for editing. Its id; null when there was nothing
     *  to save. */
    fun save(
        context: Context,
        walletAddress: String,
        id: String?,
        text: String,
        threadSegments: List<String>,
        replyRemoteId: String? = null,
        quotedRemoteId: String? = null,
        poll: KaPostDraftPoll? = null,
    ): String? {
        if (walletAddress.isEmpty()) return null
        if ((listOf(text) + threadSegments).all { it.isBlank() }) return null
        val draft = KaPostSavedDraft(
            id = id ?: UUID.randomUUID().toString(),
            text = text,
            threadSegments = threadSegments,
            replyRemoteId = replyRemoteId,
            quotedRemoteId = quotedRemoteId,
            pollOptions = poll?.options,
            pollHours = poll?.hours,
            savedAt = System.currentTimeMillis(),
        )
        val saved = readSaved(context, walletAddress)
        val updated = listOf(draft) + saved.items.filter { it.id != draft.id }
        persist(context, walletAddress, updated, saved.unreadable)
        return draft.id
    }

    fun delete(context: Context, walletAddress: String, id: String) {
        val saved = readSaved(context, walletAddress)
        persist(context, walletAddress, saved.items.filter { it.id != id }, saved.unreadable)
    }

    /** Delete Account: one wallet's drafts, from this device (iOS 9e22075), and the copy set aside
     *  unreadable (iOS 1c54aa68, audit 2026-12-10-5 L3). */
    fun deleteAll(context: Context, walletAddress: String) {
        if (walletAddress.isEmpty()) return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(key(walletAddress))
            .remove(com.kachat.app.util.SavedJsonList.asideKey(key(walletAddress)))
            .apply()
    }

    /** The drafts, then [unreadable] as they were: what this build can't read is never written over (M1). */
    private fun persist(
        context: Context,
        walletAddress: String,
        drafts: List<KaPostSavedDraft>,
        unreadable: List<com.google.gson.JsonElement>,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(key(walletAddress), com.kachat.app.util.SavedJsonList.keeping(encode(drafts), unreadable))
            .apply()
    }

    /** As the drafts have always been written. Pure, for the tests. */
    internal fun encode(drafts: List<KaPostSavedDraft>): String {
        val array = JSONArray()
        drafts.forEach { d ->
            array.put(
                JSONObject()
                    .put("id", d.id)
                    .put("text", d.text)
                    .put("threadSegments", JSONArray(d.threadSegments))
                    .put("replyRemoteId", d.replyRemoteId ?: "")
                    .put("quotedRemoteId", d.quotedRemoteId ?: "")
                    .put("savedAt", d.savedAt)
                    .also { o ->
                        d.pollOptions?.let { o.put("pollOptions", JSONArray(it)) }
                        d.pollHours?.let { o.put("pollHours", it) }
                    }
            )
        }
        return array.toString()
    }
}

/**
 * Every new-post, reply, quote and draft composer up, so a route closing Posts' screens can put
 * what's written in Drafts first, as its X's Save Draft would (iOS bf7867f7
 * `kaPostsComposersKeepDrafts`, audit 2026-12-07 M13). A route leaves for another tab, where the
 * composer's screen is gone and so was what it held. Edits (no Save Draft) aren't here: they go
 * with their screen, as their X drops them. Main thread only.
 */
internal object KaPostComposerDrafts {
    /** One composer: saves what's written to Drafts (nothing when empty) and closes. */
    fun interface Keeper {
        fun keepAndClose()
    }

    private val keepers = LinkedHashSet<Keeper>()

    fun register(keeper: Keeper) {
        keepers.add(keeper)
    }

    fun unregister(keeper: Keeper) {
        keepers.remove(keeper)
    }

    /** Every composer up saves and closes, each once: Posts' and Profile's screens both hear a
     *  route, and the second finds none left. */
    fun keepAll() {
        if (keepers.isEmpty()) return
        val all = keepers.toList()
        keepers.clear()
        for (keeper in all) {
            runCatching { keeper.keepAndClose() }
                .onFailure { android.util.Log.w("KaPostComposerDrafts", "A composer's draft wasn't kept", it) }
        }
    }
}
