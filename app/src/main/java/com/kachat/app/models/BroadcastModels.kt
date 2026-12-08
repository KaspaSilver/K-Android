package com.kachat.app.models

import androidx.room.Entity
import androidx.room.Index

/** Room messages are kept for good, until the room is deleted or the indexer no longer has them
 *  (iOS a512e744, owner 2026-12-02); only the machinery rooms are pruned by age. */
object BroadcastRetention {
    /** How much history a room loads by itself when it's opened, and how long the machinery rooms
     *  (chess arena, bots, arcade) are kept. Older messages load on "Load earlier messages" (iOS
     *  a512e744 `backfillWindowMillis`). */
    const val BACKFILL_WINDOW_MILLIS = 30L * 24 * 60 * 60 * 1000L

    /** Saved with each room by the table's schema; no longer used. */
    const val DEFAULT_MILLIS = 3L * 60 * 60 * 1000L
}

/** Curated rooms shown in the Broadcasts "Popular" tab — recommended channels baked into the app, not derived from any usage/activity data. */
object FeaturedBroadcastChannels {
    /** The two rooms pinned to the top of Public Chats. Since iOS 8cb4c88e (owner, 2026-11-24)
     *  they start silenced like every room (see `PublicChatDefaultRooms`). #report-bugs took
     *  #kachat-bugs's place (iOS 961fc05a); #kachat-bugs is an indexer room again (ef760cfa). */
    val NAMES: List<String> = listOf("kaspa", "report-bugs")

    /**
     * Default rooms retired for a new name, old -> new (iOS `PublicChatService.retiredChannels`).
     * An account that had the old room is moved over once its rooms load (bell, pin and
     * switched-off state, `PublicChatDefaultRooms`), and the old room is left. Joining the old
     * name (a link, a push, the New Public Chat sheet) opens the new room (audit 2026-11-25 C2).
     * Empty (iOS ef760cfa): #kachat-bugs was retired for #report-bugs on 2026-11-25, and the same
     * day the owner brought it back as a room of its own, since the indexer still tracks it: it's
     * an indexer room ([indexerDefaultNames]), under More Rooms with its bell off. Accounts
     * already moved keep what they have.
     */
    val RETIRED: Map<String, String> = emptyMap()

    /** [name] as the room that replaced it when it is a retired default room, else as it is. */
    fun replacingRetired(name: String): String = RETIRED[name] ?: name

    /**
     * Curated per-language rooms, listed straight in Public Chats under the two in [NAMES] (KaPosts
     * lists every default room; the customize button switches off the unwanted ones, iOS KaPosts
     * 865c9ab). Curated and indexer-tracked exactly like [NAMES] (indexer history,
     * push-eligible). They are joined like [NAMES] but with
     * notifications OFF, which is what keeps them cheap: the background scan and the push
     * registration only cover rooms whose bell is on. Ordered alphabetically by display name,
     * Latin scripts first.
     */
    val LANGUAGE_NAMES: List<String> = listOf(
        "kaspa-indonesia",
        "kaspa-czech",
        "kaspa-german",
        "kaspa-espanol",
        "kaspa-francais",
        "kaspa-portugues",
        "kaspa-romania",
        "kaspa-slovak",
        "kaspa-russian",
        "kaspa-chinese",
        "kaspa-japanese",
        "kaspa-korean",
        "kaspa-hebrew",
    )

    /** The rooms the app ships as defaults (Popular + the language rooms; iOS
     *  `builtInCuratedChannels`). */
    val BUILT_IN_CURATED_NAMES: List<String> = NAMES + LANGUAGE_NAMES

    /**
     * The default rooms: the built-in ones plus every room the app-wide indexer reports it tracks
     * ([indexerDefaultNames]). Always in the list, switched off rather than left, "Popular" in
     * Room Info. Only auto-join and the pinned Popular list use [NAMES] alone (iOS
     * `curatedChannels`, 961fc05a).
     */
    val CURATED_NAMES: List<String> get() = BUILT_IN_CURATED_NAMES + indexerDefaultNames()

    /** The chess arena's hidden room (iOS `ChessTournamentCodec.arenaChannel`, merged into Public
     *  Chats in iOS 148a5331). */
    const val ARENA_CHANNEL = "chess-arena"

    /** Rooms the indexer tracks that are machinery, never chats: chess, the bots, the arcade
     *  (iOS `PublicChatService.hiddenIndexerRooms`). */
    val HIDDEN_INDEXER_ROOMS: Set<String> = setOf(
        ARENA_CHANNEL, com.kachat.app.util.ChessBotCodec.CHANNEL, com.kachat.app.services.arcade.ArcadeStamp.CHANNEL,
    )

    /**
     * Rooms the operator added on the indexer (iOS `PublicChatService.indexerDefaultChannels`,
     * owner 2026-11-25): what its `/broadcast-channels` reports beyond the built-in rooms, so a room
     * added in the indexer's panel becomes a default room in K - joined with its bell off, with a
     * switch under More Rooms in Edit Default Public Chats - with no app update. The machinery
     * rooms and retired names are left out. A room the indexer drops stops being a default:
     * joined, it stays as an ordinary room; switched off, it's left (after a grace period).
     */
    fun indexerDefaultNames(): List<String> =
        indexerDefaultNames(com.kachat.app.services.IndexerTrackedRooms.reportedRooms())

    /** [indexerDefaultNames] from the indexer's reported list (pure, for tests). */
    fun indexerDefaultNames(reported: List<String>): List<String> {
        val builtIn = BUILT_IN_CURATED_NAMES.toSet()
        return reported.filter {
            com.kachat.app.util.MessageProtocol.isValidChannelName(it) && it !in builtIn &&
                it !in HIDDEN_INDEXER_ROOMS && it !in RETIRED
        }
    }

    /**
     * Rooms the app uses as machinery, never chats: out of the Chats list, the unread counts, the
     * room summaries and the push registration, and never a banner (iOS
     * `PublicChatService.serviceChannels`).
     */
    val SERVICE_CHANNELS: Set<String> = setOf(ARENA_CHANNEL)

    /** A room K runs itself, never one anyone joins as a chat (iOS 7d3fc478 `PublicChatService.isReservedRoom`). */
    fun isReservedRoom(name: String): Boolean = name in SERVICE_CHANNELS || name in HIDDEN_INDEXER_ROOMS

    /** Machinery rooms among [joined] that a name or link joined before they were refused (the chess bots, the arcade):
     *  left at load, as K never joins them itself; the arena it does, and keeps (iOS 7d3fc478, audit 2026-12-07-4 L24). */
    fun strayMachineryRooms(joined: List<String>): List<String> =
        joined.filter { it in HIDDEN_INDEXER_ROOMS && it !in SERVICE_CHANNELS }.distinct()

    /**
     * Whether the indexer keeps this room's history: the curated rooms, and any other room the
     * indexer tracks - one the operator adds on the indexer (it then keeps its history) needs no
     * app update. EVERYTHING that follows from "the indexer serves this room's history" keys off
     * this - the indexer backfill, the metered block-stream skip, the "even when the app is
     * closed" wording. See
     * [com.kachat.app.services.IndexerTrackedRooms] for how the app learns the extra rooms
     * (iOS `PublicChatService.isIndexerTracked`, 21c480d).
     */
    fun isIndexerTracked(channelName: String): Boolean {
        val name = channelName.trim().lowercase()
        // The indexer-listed defaults are in IndexerTrackedRooms already.
        return name in BUILT_IN_CURATED_NAMES || com.kachat.app.services.IndexerTrackedRooms.contains(name)
    }

    /** Every room [isIndexerTracked] says yes to, as far as this phone knows. */
    fun indexerTrackedNames(): Set<String> =
        BUILT_IN_CURATED_NAMES.toSet() + com.kachat.app.services.IndexerTrackedRooms.all()

    /**
     * Native-language label for a curated language room, e.g. "kaspa-espanol" -> "Español".
     * Native names (not English ones) so a speaker scanning the list finds their own language.
     */
    fun languageDisplayName(channelName: String): String? = when (channelName) {
        "kaspa-indonesia" -> "Bahasa Indonesia"
        "kaspa-czech" -> "Čeština"
        "kaspa-german" -> "Deutsch"
        "kaspa-espanol" -> "Español"
        "kaspa-francais" -> "Français"
        "kaspa-portugues" -> "Português"
        "kaspa-romania" -> "Română"
        "kaspa-slovak" -> "Slovenčina"
        "kaspa-russian" -> "Русский"
        "kaspa-chinese" -> "中文"
        "kaspa-japanese" -> "日本語"
        "kaspa-korean" -> "한국어"
        "kaspa-hebrew" -> "עברית"
        else -> null
    }
}

/**
 * A broadcast channel the active account has locally joined — "creating" and "joining" a channel
 * are the same action (there's no ownership/membership protocol, matching Kasia). Scoped per
 * wallet address, like [ContactEntity], since different accounts may want different subscriptions
 * even though the underlying channel/message data itself is public and account-agnostic.
 */
@Entity(tableName = "broadcast_channels", primaryKeys = ["channelName", "walletAddress"])
data class BroadcastChannelEntity(
    val channelName: String,
    val walletAddress: String,
    val joinedAt: Long = System.currentTimeMillis(),
    // Per-channel opt-in to background scanning — replaces a single global "listen for
    // broadcasts" setting, so the user can choose exactly which channels stay live while the
    // app is backgrounded rather than all-or-nothing.
    val alwaysListen: Boolean = false,
    // Per-channel opt-in to a system notification for new messages while the app is running in
    // the background. Only meaningful when alwaysListen is also true (a channel that isn't being
    // scanned never has new messages to notify about) — enabling this always turns alwaysListen
    // on too, and turning alwaysListen off always turns this off too (see BroadcastRepository).
    val notifyEnabled: Boolean = false,
    // No longer used: room messages are kept for good (iOS a512e744). Stays for the schema.
    val retentionMillis: Long = BroadcastRetention.DEFAULT_MILLIS
)

/**
 * A single broadcast message seen while scanning was enabled — stored for *every* channel the
 * device has observed, not just joined ones, so joining a channel later immediately surfaces
 * whatever was captured. Deliberately not scoped per wallet
 * address: it's a raw capture of public chain data, the same regardless of which local account is
 * active.
 */
@Entity(
    tableName = "broadcast_messages",
    primaryKeys = ["id"],
    indices = [Index(value = ["channelName", "blockTimestamp"])]
)
data class BroadcastMessageEntity(
    val id: String,                 // Kaspa transaction ID, or a synthetic "pending_<uuid>" while a send is in flight
    val channelName: String,
    val senderAddress: String,
    val content: String,
    val blockTimestamp: Long,
    // "sent" | "pending" | "failed" | "unconfirmed" (an unknown send outcome, iOS 33095ac) — only ever meaningful for the active account's own outgoing
    // messages (see BroadcastRepository.sendBroadcast); messages observed via block scanning are
    // always real on-chain confirmed data, so they're inserted as "sent" too, trivially.
    val deliveryStatus: String = "sent"
)

/**
 * An address the active account has chosen to hide across every broadcast room — set via "Hide
 * User" on their avatar. Scoped per wallet address like [BroadcastChannelEntity], since a hide
 * preference is personal to whichever account made it. Hiding is enforced in two places: filtered
 * out of [BroadcastMessageEntity] queries (never shown, including already-cached messages from
 * before the hide), and skipped entirely at scan-time insertion (see BroadcastScanningService, so
 * hidden senders' messages are never stored going forward either).
 */
@Entity(tableName = "broadcast_hidden_senders", primaryKeys = ["senderAddress", "walletAddress", "channelName"])
data class HiddenBroadcastSenderEntity(
    val senderAddress: String,
    val walletAddress: String,
    /**
     * PER-ROOM since 4.0 (matches iOS): a hide applies to one channel. "" is the legacy
     * every-room scope - rows migrated from before this column keep hiding everywhere.
     */
    val channelName: String = "",
    val hiddenAt: Long = System.currentTimeMillis()
)
