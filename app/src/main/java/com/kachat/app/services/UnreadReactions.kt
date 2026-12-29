package com.kachat.app.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reactions to your messages nobody has looked at yet, in every kind of chat (iOS 5455cd09 `UnreadReactions`, owner
 * 2026-12-28): a reaction is never a row, so nothing counted it, while its push rang. Per account, on this phone; one per
 * person and message. Taken back, it goes; reading the chat clears its own. Never one to someone else's message, your own,
 * one you were looking at, or one from before this list began.
 */
@Singleton
class UnreadReactions internal constructor(
    private val readSaved: (key: String) -> String?,
    private val writeSaved: (key: String, text: String?) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        readSaved = { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(it, null) },
        writeSaved = { key, text ->
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .apply { if (text == null) remove(key) else putString(key, text) }.apply()
        },
    )

    /** A chat the count belongs to. */
    @JvmInline
    value class Place private constructor(val key: String) {
        val chatAddress: String? get() = if (key.startsWith("c:")) key.removePrefix("c:") else null

        companion object {
            fun chat(address: String) = Place("c:" + address.lowercase())
            fun group(id: String) = Place("g:" + id.lowercase())
            fun room(name: String) = Place("r:" + name.lowercase())
            internal fun of(key: String) = Place(key)
        }
    }

    /** [pair]: message|reactor, one reaction each. */
    internal data class Entry(val txId: String, val pair: String, val at: Long) {
        val reactor: String get() = pair.substringAfterLast('|')
    }

    internal data class Saved(
        /** Nothing from before this is new: when the account first had this list, then the oldest one forgotten. */
        val since: Long,
        val seen: List<Entry> = emptyList(),
        val unread: Map<Place, List<Entry>> = emptyMap(),
    )

    private val lock = Any()
    private val loaded = HashMap<String, Saved>()
    private val changes = MutableStateFlow(0)

    private fun of(owner: String): Saved = loaded.getOrPut(owner.lowercase()) {
        readSaved(key(owner))?.let(::decode) ?: Saved(since = nowMs()).also { writeSaved(key(owner), encode(it)) }
    }

    private fun keep(owner: String, saved: Saved) {
        loaded[owner.lowercase()] = saved
        writeSaved(key(owner), encode(saved))
        changes.value += 1
    }

    /** Before looking up whose message it is: a history read brings thousands of old ones. */
    fun isNew(owner: String, txId: String, at: Long): Boolean = synchronized(lock) {
        val saved = of(owner)
        at > saved.since && saved.seen.none { it.txId == txId }
    }

    /** A reaction to a message of yours, given ([isAdded]) or taken back. How much the chat's count changes by. */
    fun note(
        owner: String, place: Place, target: String, reactor: String, txId: String, at: Long,
        isAdded: Boolean, isOnScreen: Boolean,
    ): Int = synchronized(lock) {
        if (!isNew(owner, txId, at)) return@synchronized 0
        val saved = of(owner)
        val entry = Entry(txId, "${target.lowercase()}|${reactor.lowercase()}", at)
        val isLatest = saved.seen.none { it.pair == entry.pair && it.at > at }
        var seen = saved.seen + entry
        var since = saved.since
        if (seen.size > SEEN_LIMIT) {
            seen = seen.sortedBy { it.at }
            since = maxOf(since, seen.first().at)
            seen = seen.drop(1)
        }
        val before = saved.unread[place].orEmpty()
        var list = before
        if (isLatest) {
            list = before.filter { it.pair != entry.pair }
            if (isAdded && !isOnScreen) list = list + entry
        }
        keep(owner, Saved(since, seen, if (list.isEmpty()) saved.unread - place else saved.unread + (place to list)))
        list.size - before.size
    }

    /** [leavingOut]: people whose reactions aren't shown there (a group's hidden members). */
    fun count(owner: String, place: Place, leavingOut: Set<String> = emptySet()): Int = synchronized(lock) {
        val list = of(owner).unread[place] ?: return@synchronized 0
        if (leavingOut.isEmpty()) return@synchronized list.size
        val hidden = leavingOut.mapTo(HashSet()) { it.lowercase() }
        list.count { it.reactor !in hidden }
    }

    fun counts(owner: String, place: Place): Flow<Int> = changes.map { count(owner, place) }.distinctUntilChanged()

    /** Every change of what [owner] hasn't read, for a count worked out with more. */
    fun changesOf(owner: String): Flow<Any> = changes.map { synchronized(lock) { of(owner).unread } }.distinctUntilChanged()

    /** Every private chat with some, by address. */
    fun chatCounts(owner: String): Flow<Map<String, Int>> = changes.map {
        synchronized(lock) { of(owner).unread.entries.mapNotNull { (place, list) -> place.chatAddress?.let { it to list.size } }.toMap() }
    }.distinctUntilChanged()

    fun txIds(owner: String, place: Place): Set<String> = synchronized(lock) {
        of(owner).unread[place].orEmpty().mapTo(HashSet()) { it.txId }
    }

    /** The chat was read, or is gone. [only]: the ones there when the reading began. */
    fun read(owner: String, place: Place, only: Set<String>? = null): Unit = synchronized(lock) {
        val saved = of(owner)
        val list = saved.unread[place] ?: return@synchronized
        val left = if (only == null) emptyList() else list.filter { it.txId !in only }
        if (left.size == list.size) return@synchronized
        keep(owner, saved.copy(unread = if (left.isEmpty()) saved.unread - place else saved.unread + (place to left)))
    }

    /** Every private chat was wiped of what it received. */
    fun readChats(owner: String): Unit = synchronized(lock) {
        val saved = of(owner)
        val left = saved.unread.filterKeys { it.chatAddress == null }
        if (left.size != saved.unread.size) keep(owner, saved.copy(unread = left))
    }

    /** The account is gone from this phone. */
    fun removeAll(owner: String): Unit = synchronized(lock) {
        loaded.remove(owner.lowercase())
        writeSaved(key(owner), null)
        changes.value += 1
    }

    companion object {
        private const val PREFS = "kachat_unread_reactions"
        internal const val SEEN_LIMIT = 500

        internal fun key(address: String): String = "kachat_unread_reactions_v1_${address.lowercase()}"

        internal fun encode(saved: Saved): String = buildString {
            append("since ").append(saved.since)
            for (e in saved.seen) append("\ns ").append(e.txId).append(' ').append(e.at).append(' ').append(e.pair)
            for ((place, list) in saved.unread) for (e in list) {
                append("\nu ").append(e.txId).append(' ').append(e.at).append(' ').append(e.pair).append(' ').append(place.key)
            }
        }

        internal fun decode(text: String): Saved? {
            val lines = text.split('\n')
            val since = lines.first().removePrefix("since ").toLongOrNull() ?: return null
            val seen = ArrayList<Entry>()
            val unread = LinkedHashMap<Place, List<Entry>>()
            for (line in lines.drop(1)) {
                // a room's name comes last, with whatever it holds
                val parts = line.split(' ', limit = 5)
                val entry = Entry(parts.getOrNull(1) ?: continue, parts.getOrNull(3) ?: continue, parts.getOrNull(2)?.toLongOrNull() ?: continue)
                when (parts[0]) {
                    "s" -> seen += entry
                    "u" -> parts.getOrNull(4)?.let { Place.of(it) }?.let { unread[it] = unread[it].orEmpty() + entry }
                }
            }
            return Saved(since, seen, unread)
        }
    }
}
