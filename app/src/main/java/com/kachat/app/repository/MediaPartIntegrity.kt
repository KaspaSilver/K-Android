package com.kachat.app.repository

import com.kachat.app.models.MessageEntity
import com.kachat.app.util.VoicePartGrouping
import com.kachat.app.util.VoicePartTag

// -------------------------------------------------------------------------
// The "Receiving… 10 of 12" causes (iOS 1e8a5e22, audit 2026-12-06 H1, M6, L20): a multi-part
// photo or long voice note is never cut in two where a chat's rows are cut, a full indexer page
// that can't move its cursor never ends the read as complete, and one still incomplete a minute
// after a part arrived is fetched again, once per session. Pure, so unit tested.
// -------------------------------------------------------------------------

/**
 * Where a chat's rows are cut (iOS `cutKeepingPartGroups`, `fetchConversationWindows`): grouping
 * ([VoicePartGrouping]) only sees the rows in memory, so a group crossing the cut showed
 * "Receiving… 10 of 12" for good (audit 2026-12-06 H1).
 */
object PartGroupCut {
    /** Rows read past the open chat's store window, so a group the window cuts keeps its older
     *  parts (iOS `fetchConversationWindows` `partReach`). */
    const val STORE_WINDOW_REACH = 24

    /** How far back a cut may move to keep a group whole (iOS `partGroupCutReach`). */
    const val CUT_REACH = 200

    /** The group a row is a part of ("owner|id|count"), or null. Only rows that open with "{"
     *  are sniffed, so this stays cheap. */
    fun <M> partKey(message: M, accessors: VoicePartGrouping.Accessors<M>): String? {
        if (!accessors.canBePart(message)) return null
        val content = accessors.content(message) ?: return null
        if (content.firstOrNull() != '{') return null
        val tag = VoicePartTag.sniff(content) ?: return null
        return VoicePartGrouping.key(accessors.owner(message), tag)
    }

    /**
     * [cut] (the index of the first row kept, [rows] in thread order) moved back so every part of
     * a group crossing it stays, at most [reach] rows (iOS `cutKeepingPartGroups`).
     */
    fun <M> cutKeepingPartGroups(
        rows: List<M>,
        cut: Int,
        accessors: VoicePartGrouping.Accessors<M>,
        reach: Int = CUT_REACH,
    ): Int {
        if (cut <= 0 || cut >= rows.size) return cut
        val keptKeys = HashSet<String>()
        for (index in cut until rows.size) partKey(rows[index], accessors)?.let { keptKeys.add(it) }
        if (keptKeys.isEmpty()) return cut
        var newCut = cut
        val floor = maxOf(0, cut - reach)
        var index = cut - 1
        while (index >= floor) {
            val key = partKey(rows[index], accessors)
            if (key != null && key in keptKeys) newCut = index
            index--
        }
        return newCut
    }

    /**
     * The open chat's store window ([com.kachat.app.services.database.MessageDao.getMessageWindowForContact],
     * read with `limit + [reach]`) cut back to the newest [limit] rows, except that a group the
     * window cuts keeps its older parts and the rows between them, so the thread stays contiguous
     * for the older pages read after it. Handshakes and the newest [unsentLimit] unsent rows stay
     * wherever they are, as the query keeps them. [rows] is the query's answer, oldest first.
     */
    fun windowKeepingPartGroups(
        rows: List<MessageEntity>,
        limit: Int,
        unsentLimit: Int,
        reach: Int = STORE_WINDOW_REACH,
    ): List<MessageEntity> {
        if (rows.size <= limit) return rows
        // The query answers the newest `limit + reach` rows plus the sticky ones; every sticky
        // row outside that set is older than all of it, so the set is the answer's tail.
        val rankedCount = minOf(rows.size, limit + reach)
        val firstRanked = rows.size - rankedCount
        val ranked = rows.subList(firstRanked, rows.size)
        val cut = ranked.size - limit
        if (cut <= 0) return rows
        val newCut = cutKeepingPartGroups(ranked, cut, ChatMessagePartAccessors, reach)
        val stickyUnsent = rows.filter { it.type != HANDSHAKE && it.deliveryStatus != "sent" }
            .takeLast(unsentLimit)
            .mapTo(HashSet()) { it.id }
        val out = ArrayList<MessageEntity>(firstRanked + ranked.size - newCut + 4)
        for (index in 0 until firstRanked) out.add(rows[index])
        for (index in 0 until newCut) {
            val row = ranked[index]
            if (row.type == HANDSHAKE || row.id in stickyUnsent) out.add(row)
        }
        for (index in newCut until ranked.size) out.add(ranked[index])
        return out
    }

    private const val HANDSHAKE = "handshake"
}

/**
 * The open thread's live window slides as messages arrive: rows that leave it at its old end
 * while older pages are held fell into a gap between the two, out of the thread until it was
 * left, a photo's oldest parts among them ("Receiving… 10 of 12"). iOS keeps every row of an open
 * chat in memory, so they are kept here with the older pages (audit 2026-12-06 H1, Android side).
 */
object ThreadWindowSlide {
    private val order = compareBy<MessageEntity>({ it.blockTimestamp }, { it.id })

    /**
     * The rows of [previous] that slid out of [current] at its old end: gone from it and older
     * than its oldest row that is there for being recent (not a handshake or an unsent send, which
     * stay however old). A row deleted from inside the window is newer than that edge, as the
     * window fills up again from below, so it is never kept. Both lists oldest first.
     */
    fun slidOut(previous: List<MessageEntity>, current: List<MessageEntity>): List<MessageEntity> {
        if (previous.isEmpty() || current.isEmpty()) return emptyList()
        val edge = current.firstOrNull { isRanked(it) } ?: return emptyList()
        val currentIds = current.mapTo(HashSet()) { it.id }
        // Only sent, non-sticky rows slide: a sticky one (handshake, pending, failed, not
        // confirmed) never leaves for being old, so gone means deleted or replaced by its sent
        // copy - kept, a retried old send stayed a frozen "Sending…" ghost (audit 2026-12-07 M2).
        return previous.filter { isRanked(it) && it.id !in currentIds && order.compare(it, edge) < 0 }
    }

    /**
     * Where the open thread's next older page starts (audit 2026-12-07 H1): the oldest of the held
     * older pages and of the window's rows that are there for being recent. The window also holds
     * every handshake and the newest unsent sends however old: taking the oldest row of all, a
     * chat that still has its opening handshake paged from before it, found nothing, and its middle
     * could never be loaded. The page read from here re-reads the sticky rows it passes, which the
     * thread dedupes by id. Null when nothing is held.
     */
    fun pageCursor(older: List<MessageEntity>, window: List<MessageEntity>): MessageEntity? {
        val edge = window.filter { isRanked(it) }.minWithOrNull(order)
            // No sent row in the window: the oldest that isn't a handshake, then anything.
            ?: window.filter { it.type != HANDSHAKE }.minWithOrNull(order)
            ?: window.minWithOrNull(order)
        val oldestHeld = older.minWithOrNull(order)
        return when {
            edge == null -> oldestHeld
            oldestHeld == null -> edge
            order.compare(oldestHeld, edge) < 0 -> oldestHeld
            else -> edge
        }
    }

    /** A row in the window for being among the newest, not kept there however old. */
    private fun isRanked(row: MessageEntity): Boolean = row.type != HANDSHAKE && row.deliveryStatus == "sent"

    private const val HANDSHAKE = "handshake"
}

/** A full indexer page that can't move its cursor (iOS 1e8a5e22 `getPaginated`, audit 2026-12-06 M6). */
object ContextualPaging {
    /** A page stuck on one block time is asked again at most this often, up to [MAX_STALLED_LIMIT]
     *  rows, before the read counts as incomplete (iOS `maxStalledPageRetries` / `maxStalledPageLimit`). */
    const val MAX_STALLED_RETRIES = 3
    const val MAX_STALLED_LIMIT = 500

    /**
     * Every row of a full page at the cursor's own block time (`block_time` is inclusive), e.g. a
     * photo's parts in one block: the page size to ask again with, or null when it can't grow any
     * more and the read is incomplete.
     */
    fun grownLimitAfterStall(currentLimit: Int, baseLimit: Int, retries: Int): Int? {
        if (retries >= MAX_STALLED_RETRIES || currentLimit >= MAX_STALLED_LIMIT) return null
        return minOf(maxOf(currentLimit * 4, baseLimit), MAX_STALLED_LIMIT)
    }
}

/**
 * A multi-part photo or voice note still missing parts a minute after one arrived is fetched
 * again once per session: the contact's cursors go back to a few minutes before its earliest part
 * (iOS 1e8a5e22 `scheduleIncompletePartGroupRecheck`, audit 2026-12-06 L20). Only for parts mined
 * within a week, so an old note that's truly incomplete never rewinds far.
 */
object PartGroupRecheck {
    const val DELAY_MS = 60_000L
    const val RECENT_MS = 7L * 24 * 60 * 60 * 1000
    const val MARGIN_MS = 5L * 60 * 1000
    /** How long it waits for a sync in flight before moving the cursors (iOS: 60 one-second waits). */
    const val SYNC_WAIT_STEPS = 60
    const val SYNC_WAIT_STEP_MS = 1_000L

    /** Cursor rewinds per contact per session, and notes tracked in all (audit 2026-12-07 L1): any
     *  sender could make one rewind and re-sync per distinct part tag, kept without bound. */
    const val MAX_REWINDS_PER_CONTACT = 3
    const val MAX_TRACKED = 256
    /** Reply originals tried this session, cleared past this many (iOS 65001a63 `replyRecoveryAttempted`). The rewind
     *  cap above is shared with reply recovery (iOS `mayRewindForRecovery`). */
    const val MAX_REPLY_RECOVERY_TRACKED = 2_000

    fun isRecent(blockTime: Long, nowMs: Long): Boolean = blockTime > 0 && nowMs < blockTime + RECENT_MS

    /** Whether a contact that has had [rewindsSoFar] rewinds this session may have another. */
    fun mayRewind(rewindsSoFar: Int): Boolean = rewindsSoFar < MAX_REWINDS_PER_CONTACT

    /** How many of [tag]'s note's parts are missing, given the other parts' tags found. */
    fun missingParts(tag: VoicePartTag, others: List<VoicePartTag>): Int {
        val indices = HashSet<Int>()
        indices.add(tag.index)
        for (other in others) if (other.id == tag.id && other.count == tag.count) indices.add(other.index)
        return (tag.count - indices.size).coerceAtLeast(0)
    }

    /** Where the cursors go back to: a few minutes before the earliest part. */
    fun rewindFloor(earliestBlockTime: Long): Long = (earliestBlockTime - MARGIN_MS).coerceAtLeast(0L)
}
