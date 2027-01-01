package com.kachat.app.models

import androidx.compose.runtime.Immutable
import java.security.MessageDigest
import java.util.UUID

/**
 * UI model for a KaPost - mirrors iOS KaPostsView.DraftPost. Immutable: every engagement
 * change produces a new copy via [mutatePostIn], so Compose recomposition stays cheap and
 * list row identity is stable.
 *
 * `@Immutable` is a promise the class already keeps (all vals; [comments] is never mutated in
 * place, copies only). It matters for feed scroll: without it the `List` field makes the class
 * unstable, so strong skipping falls back to instance identity - and a refresh/mutateEverywhere
 * pass that rebuilds equal-content instances recomposed every visible KaPostCell. With it,
 * data-class equality lets unchanged rows skip.
 */
@Immutable
data class KaPostDraft(
    /**
     * Local session posts get a random id; indexer-fetched posts get a STABLE id derived from
     * their txid (see [stableId]) - refreshing a feed must not hand every row a new identity,
     * or LazyColumn rebuilds the whole feed (scroll jumps, seen on iOS resume).
     */
    val id: String = UUID.randomUUID().toString(),
    /** Post body, marker already stripped - PLAIN TEXT only. */
    val text: String,
    /** Milliseconds since epoch. */
    val timestamp: Long,
    /** Kaspa address of the author - drives KNS avatar/name resolution and follow state. */
    val posterAddress: String,
    /** K transaction id when this post came from the indexer (null = local session post). */
    val remoteId: String? = null,
    /** Author's K pubkey (66-hex compressed) - needed for vote/quote/follow targeting. */
    val posterPubkey: String? = null,
    /** The pubkeys the author signed as this post's mentions: who each @token meant when it was
     *  written - a tap opens one of these, not whoever owns the name today (iOS e493c97, IOS-068). */
    val mentionedPubkeys: List<String> = emptyList(),
    val likes: Int = 0,
    val dislikes: Int = 0,
    val reposts: Int = 0,
    /** How many times it was tipped (KAPOSTS_INDEXER.md 5.11). */
    val tips: Int = 0,
    val likedByMe: Boolean = false,
    val dislikedByMe: Boolean = false,
    val repostedByMe: Boolean = false,
    val bookmarkedByMe: Boolean = false,
    /** On-chain delivery state, mirroring chat messages. Remote-fetched posts are SENT. */
    val deliveryStatus: Delivery = Delivery.SENT,
    /** The indexer's reply count - shown before any replies have actually been fetched. */
    val remoteReplyCount: Int = 0,
    /**
     * Replies, X-style. Comments are themselves [KaPostDraft]s so the cell is reused wholesale,
     * and they nest - a comment carries its own comments, expandable inline.
     */
    val comments: List<KaPostDraft> = emptyList(),
    /** X-style quote embed: set when this post quotes another. */
    val quoted: QuotedRef? = null,
    /** Set for replies fetched from the indexer - splits profile feeds into Posts/Replies - and
     *  for this session's: what a Retry answers even if the parent has left memory (iOS ee5ec98). */
    val parentRemoteId: String? = null,
    /** The parent's author, for a retried reply's mention of them (iOS ee5ec98). */
    val parentPosterPubkey: String? = null,
    /** When the text shown is an edit - ours this session, or one the indexer accepted (ms). */
    val editedAt: Long? = null,
    /** When this session last put the post on the network, which for an edit is the edit's own
     *  transaction. The sent checkmark counts its minute from here, so an edit to an old post
     *  still gets one. */
    val sentAt: Long? = null,
    /** Deleted, behind the five seconds Undo can lift it: the card dims until the countdown
     *  ends and the delete goes on chain. */
    val pendingDeletion: Boolean = false,
    /** The speed a post that failed for good was going at: out of [com.kachat.app.util.KaPostFeeChoice]
     *  (the next post of the same words never takes it), back in on its Retry (iOS 7612c310, audit
     *  2026-12-08-6 M3). */
    val feeScale: Double? = null,
    /** Set when this post is a poll: its options, the counts so far, our own vote and when
     *  voting closes (KAPOSTS_INDEXER.md section 5.9). */
    val poll: KaPostPoll? = null,
    /** Who reposted this row's post, when the row is a plain repost drawn as X draws one (iOS 1d15c7e6, owner
     *  2026-12-09: `presentingReposts`): the post reposted, its own counts and actions, with "Alice reposted" above. */
    val repostedBy: RepostContext? = null,
) {
    /** The repost a row drawn as its post stands for: who reposted it, with which transaction, when (iOS 1d15c7e6). */
    @Immutable
    data class RepostContext(
        val address: String,
        val pubkey: String?,
        val repostId: String?,
        val at: Long,
    )

    /** [UNCONFIRMED]: the network never answered, so the post may have landed. It offers no Retry,
     *  which could post and pay twice (iOS e5a9b11, `SendOutcomeUnknownException`). */
    enum class Delivery { PENDING, SENT, FAILED, UNCONFIRMED }

    /** Milliseconds left to edit this post, or null once it is permanent. Only on-chain posts
     *  of our own can be edited at all; the caller checks the author. */
    val editTimeRemainingMs: Long?
        get() {
            // Only a settled post (iOS `isStillEditable`): not while an edit or a delete is still
            // counting down, or a second edit would save the first one's text as the original.
            if (remoteId == null || deliveryStatus != Delivery.SENT || pendingDeletion) return null
            val left = timestamp + com.kachat.app.services.KaPostsService.EDIT_WINDOW_MS - System.currentTimeMillis()
            return left.takeIf { it > 0 }
        }

    /**
     * A poll as a post carries it. [counts] runs parallel to [options]; [myVote] is our own
     * option index, or null while we have not voted. Mirrors iOS's `KaPostPoll`.
     */
    @Immutable
    data class KaPostPoll(
        val options: List<String>,
        val counts: List<Int>,
        val closesAtMs: Long,
        val myVote: Int? = null,
        /** How long the author chose to keep it open, for a poll posted from this device - a
         *  retry re-opens it for exactly this long from the retry. (Re-deriving it as closesAt
         *  minus the post's time grew it on every retry: the retry moves closesAt, the post's
         *  time stays.) Null for a poll read from the network (iOS df4aba6). */
        val lengthMs: Long? = null,
    ) {
        /** All votes, summed without overflow (each count clamped first, iOS audit 2026-11-21 #20). */
        val total: Int get() = counts.fold(0L) { sum, count -> sum + clampedCount(count) }
            .coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val isClosed: Boolean get() = closesAtMs <= System.currentTimeMillis()

        companion object {
            /** Most votes one option is shown with. Counts come from the indexer, so a wild or
             *  negative number is clamped here rather than trusted (iOS `KaPostPoll.maxCount`). */
            const val MAX_COUNT = 1_000_000_000

            fun clampedCount(count: Int): Int = count.coerceIn(0, MAX_COUNT)
        }

        /** With this account's vote for [option]: one vote per person, so it moves an earlier one. One the feed brought
         *  with this vote already in it isn't counted twice (iOS 712ac6ae). */
        fun votedFor(option: Int): KaPostPoll {
            if (myVote == option) return this
            val votes = counts.toMutableList()
            // Counts come from the indexer: never trust them to be in range.
            myVote?.takeIf { it in votes.indices }?.let { votes[it] = (votes[it] - 1).coerceAtLeast(0) }
            if (option in votes.indices) votes[option] = clampedCount(clampedCount(votes[option]) + 1)
            return copy(counts = votes, myVote = option)
        }

        /** A failed poll's retry length: its chosen length, else closesAt minus the post's time,
         *  at least a minute (iOS IOS-093 / df4aba6). */
        fun retryLengthMs(postTimestampMs: Long): Long =
            maxOf(lengthMs ?: (closesAtMs - postTimestampMs), 60_000L)
    }

    @Immutable
    data class QuotedRef(
        val remoteId: String?,
        val text: String,
        val posterAddress: String,
        val timestamp: Long?,
        /** The quoted author's K pubkey, when known (our own quotes): a retry of a failed quote
         *  needs it to post the quote again (iOS f28f1dc). */
        val posterPubkey: String? = null,
    )

    companion object {
        /** X-matching post/reply length cap (matches iOS KaPostsView.postCharacterLimit),
         *  counted by [postLength]. */
        const val POST_CHARACTER_LIMIT = 25_000

        /**
         * How much of the limit [text] uses: its UTF-8 bytes. A post is paid for and capped by its
         * bytes (base64 in the payload, 2 grams a byte against the node's 100,000-gram limit), and
         * a character can be 2-4 bytes, so counting characters let through long Russian, Arabic or
         * Chinese posts no node would take. English is one byte a character, so 25,000 still means
         * 25,000 letters there; at the cap a post's transaction stays near 70,000 grams (iOS
         * 369794e `postLength`).
         */
        fun postLength(text: String): Int = text.toByteArray(Charsets.UTF_8).size

        /** Deterministic id from a txid so re-fetches keep row identity stable. */
        fun stableId(txId: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(txId.toByteArray(Charsets.UTF_8))
            return digest.take(16).joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * The post a KaPosts tip is for (KAPOSTS_INDEXER.md 5.11): its txid and its author's pubkey.
 * Mirrors iOS's `KaPostTip`.
 */
@Immutable
data class KaPostTip(
    val postId: String,
    val authorPubkey: String,
) {
    companion object {
        /** The tip target of [post]; null only for something that isn't on the network yet. */
        fun of(post: KaPostDraft): KaPostTip? {
            val id = post.remoteId ?: return null
            val author = post.posterPubkey ?: return null
            return KaPostTip(postId = id, authorPubkey = author)
        }
    }
}

/**
 * Applies [transform] to EVERY occurrence of the post with [id] in the tree - top level or
 * nested in comments at any depth. Returns the resulting list and whether any hit occurred.
 *
 * Every occurrence, not just the first: ids are stable txid hashes, so the same post
 * legitimately lives in several places at once - a reply is a feed row AND a comment nested
 * under its parent's thread, a post sits in the global feed AND a profile tab. The displayed
 * copy (the one nested under whatever thread root is open) is not necessarily the copy a
 * first-hit walk finds first, so a first-hit-only mutation left the open thread rendering a
 * stale instance while some other copy took the like (the "thread doesn't update until
 * reopened" bug). Untouched subtrees keep their ORIGINAL instances - a list with no
 * occurrence comes back reference-equal, so its StateFlow never ticks and Compose skipping
 * stays effective.
 */
fun mutatePostIn(list: List<KaPostDraft>, id: String, transform: (KaPostDraft) -> KaPostDraft): Pair<List<KaPostDraft>, Boolean> {
    var hit = false
    fun walk(items: List<KaPostDraft>): List<KaPostDraft> {
        var changed = false
        val out = items.map { post ->
            val newComments = walk(post.comments)
            val withComments = if (newComments !== post.comments) post.copy(comments = newComments) else post
            val result = if (post.id == id) {
                hit = true
                transform(withComments)
            } else {
                withComments
            }
            if (result !== post) changed = true
            result
        }
        return if (changed) out else items
    }
    return walk(list) to hit
}

/** Recursive lookup by local id, mirroring [mutatePostIn]'s coverage. */
fun findPostIn(list: List<KaPostDraft>, id: String): KaPostDraft? {
    for (post in list) {
        if (post.id == id) return post
        findPostIn(post.comments, id)?.let { return it }
    }
    return null
}

/** Recursive lookup by on-chain txid. */
fun findPostByRemoteIdIn(list: List<KaPostDraft>, remoteId: String): KaPostDraft? {
    for (post in list) {
        if (post.remoteId == remoteId) return post
        findPostByRemoteIdIn(post.comments, remoteId)?.let { return it }
    }
    return null
}
