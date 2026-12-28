package com.kachat.app.repository

import com.kachat.app.models.FeaturedBroadcastChannels
import com.kachat.app.util.MessageProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The rules for a public chat's history, which is kept for good (iOS a512e744, owner 2026-12-02):
 * opening a room loads its last 30 days, and "Load earlier messages" pages older ones in from the
 * indexer until the room's first message. Pure, for tests.
 */
object RoomHistory {
    /** The most indexer pages one "Load earlier messages" reads (iOS `olderPagesPerLoad`). */
    const val PAGES_PER_LOAD = 5

    /** The only rooms pruned by age: chess, the bots, the arcade (iOS `pruneExpiredMessages`). */
    val PRUNED_ROOMS: Set<String> =
        FeaturedBroadcastChannels.SERVICE_CHANNELS + FeaturedBroadcastChannels.HIDDEN_INDEXER_ROOMS

    /**
     * The next page's `before`. The indexer's `before` is exclusive, and rows of one block share a
     * millisecond: those cut off at a page's edge were skipped. So the next page asks from the
     * oldest millisecond again (rows dedupe by txid). A page that is all that millisecond made no
     * progress, and steps past it instead (iOS 369794e).
     */
    fun nextBefore(pageOldest: Long?, before: Long): Long? =
        if (pageOldest != null && pageOldest + 1 < before) pageOldest + 1 else pageOldest

    /**
     * Whether the wanted window still reaches past what was paged in: the phone holds fewer rows
     * than wanted ([oldestInWindow] null), or the oldest of them is older than [before], the
     * indexer's edge, with a gap in between. The edge is the last page's oldest row plus one
     * ([nextBefore]), so a window ending exactly on that row is full (iOS 1de489f0).
     */
    fun needsPage(oldestInWindow: Long?, before: Long): Boolean = oldestInWindow == null || oldestInWindow < before - 1

    /**
     * Whether a row is on this side of the gap the indexer hasn't filled yet ([edge], the next
     * page's `before`: the last page's oldest row plus one; null when there is none). Rows behind
     * it are from before a long absence, and stay out of sight until Load earlier messages reaches
     * them (iOS 345a03c3, audit 2026-12-03 L14). [foundFloor]: a message found by the Chats search opened the room this far
     * back, over the gap (iOS 03fbc59c `foundFloor`).
     */
    fun isPastGap(blockTime: Long, edge: Long?, foundFloor: Long? = null): Boolean =
        edge == null || blockTime >= minOf(edge - 1, foundFloor ?: Long.MAX_VALUE)

    /** How many rows a found message's window shows above it (iOS 03fbc59c `showHeldMessage`). */
    const val ROWS_ABOVE_FOUND = 40

    /**
     * Per room, where the indexer's history older than what this phone paged in starts: the next
     * `before`. Not the oldest row held: a phone that was away for months holds old rows with a
     * gap after them, and paging from here fills it. Session only, thread-safe.
     */
    class Cursors {
        private val _cursors = MutableStateFlow<Map<String, Long>>(emptyMap())

        /** The rooms with older history on the indexer (iOS `olderHistoryCursor`). */
        val cursors: StateFlow<Map<String, Long>> get() = _cursors

        /** Rooms paged back to their first message this session (iOS `historyStartReached`). */
        private val startReached = HashSet<String>()

        fun before(channelName: String): Long? = _cursors.value[MessageProtocol.normalizeChannelName(channelName)]

        /** Paging stopped at [oldest], with more behind it or not (iOS `noteHistoryEdge`). */
        @Synchronized
        fun note(channelName: String, hasMore: Boolean, oldest: Long?) {
            val channel = MessageProtocol.normalizeChannelName(channelName)
            if (channel in FeaturedBroadcastChannels.SERVICE_CHANNELS || channel in startReached) return
            if (!hasMore || oldest == null) {
                startReached += channel
                _cursors.value = _cursors.value - channel
                return
            }
            _cursors.value = _cursors.value + (channel to minOf(oldest, _cursors.value[channel] ?: oldest))
        }

        /** The room's rows are gone: it pages in again from nothing. */
        @Synchronized
        fun forget(channelName: String) {
            val channel = MessageProtocol.normalizeChannelName(channelName)
            startReached -= channel
            _cursors.value = _cursors.value - channel
        }

        @Synchronized
        fun clear() {
            startReached.clear()
            _cursors.value = emptyMap()
        }
    }
}
