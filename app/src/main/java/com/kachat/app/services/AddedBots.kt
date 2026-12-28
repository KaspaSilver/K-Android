package com.kachat.app.services

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The bots an account has in Chats (iOS 1e5ef6ca `AddedBots`, owner 2026-12-25: none until they're added, from Chat
 * Actions > Add Bot; every bot was always there before, and couldn't be deleted). Kept on this phone. A bot with messages
 * is always one of them, so nobody lost one they use, and a restore of the words brings its chat back.
 *
 * An object, not an injected store, so the repository reaches it through the context it already holds. The rules are in
 * [Rules], on plain maps: each bot's address (lowercase) and when it was added (ms; 0 when it isn't known).
 */
object AddedBots {
    private const val PREFS = "kachat_added_bots"

    fun key(account: String): String = "kachat_added_bots_v1_${account.lowercase()}"

    private val _revision = MutableStateFlow(0)

    /** Moves with every change, for whoever draws the bots. */
    val revision: StateFlow<Int> = _revision.asStateFlow()

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** [account]'s bots, or null while it never had a list ([seed]). */
    @Synchronized
    fun saved(context: Context, account: String): Map<String, Long>? {
        if (account.isBlank()) return emptyMap()
        return prefs(context).getString(key(account), null)?.let(Rules::decode)
    }

    /** The first time: one pinned in the days they were all there was wanted. Does nothing once there is a list. */
    @Synchronized
    fun seed(context: Context, account: String, pins: List<String>) {
        if (account.isBlank() || saved(context, account) != null) return
        store(context, account, Rules.firstTime(pins))
    }

    fun add(context: Context, account: String, address: String, nowMs: Long = System.currentTimeMillis()) =
        change(context, account) { Rules.added(it, address, nowMs) }

    fun remove(context: Context, account: String, address: String) =
        change(context, account) { Rules.removed(it, address) }

    /** The account's data was removed from this phone. */
    @Synchronized
    fun forget(context: Context, account: String) {
        prefs(context).edit().remove(key(account)).apply()
        _revision.update { it + 1 }
    }

    @Synchronized
    private fun change(context: Context, account: String, change: (Map<String, Long>) -> Map<String, Long>) {
        if (account.isBlank()) return
        val before = saved(context, account)
        val next = change(before.orEmpty())
        if (before == next) return
        store(context, account, next)
    }

    private fun store(context: Context, account: String, bots: Map<String, Long>) {
        prefs(context).edit().putString(key(account), Rules.encode(bots)).apply()
        _revision.update { it + 1 }
    }

    /** What the list becomes, with nothing read or written. */
    object Rules {
        private const val BOT_PIN = "b:"

        fun firstTime(pins: List<String>): Map<String, Long> =
            pins.filter { it.startsWith(BOT_PIN) && it.length > BOT_PIN.length }
                .associate { it.removePrefix(BOT_PIN).lowercase() to 0L }

        /** One already there keeps its place. */
        fun added(bots: Map<String, Long>, address: String, nowMs: Long): Map<String, Long> {
            val key = address.lowercase()
            return if (key in bots) bots else bots + (key to nowMs)
        }

        fun removed(bots: Map<String, Long>, address: String): Map<String, Long> = bots - address.lowercase()

        /** Bots with messages are added, for good: Message Retention can clear a chat later. Never one still deleted. */
        fun missing(bots: Map<String, Long>, withMessages: Collection<String>, isDeleted: Set<String>): List<String> =
            withMessages.map { it.lowercase() }.distinct().filter { it !in bots && it !in isDeleted }

        fun encode(bots: Map<String, Long>): String = bots.entries.joinToString("\n") { "${it.key} ${it.value}" }

        fun decode(text: String): Map<String, Long> =
            text.split('\n').mapNotNull { line ->
                val address = line.substringBefore(' ').trim()
                if (address.isEmpty()) null else address to (line.substringAfter(' ', "0").trim().toLongOrNull() ?: 0L)
            }.toMap()
    }
}
