package com.kachat.app.repository

import com.kachat.app.models.GroupMember

/**
 * Rows a live group pass had to reject for a missing epoch root or a sender not (yet) in the roster
 * (iOS 1c54aa68 `noteLiveRejection`, audits 2026-12-10-2 R1 and -3 R1). Such a row holds the pass's
 * cursor just below it, so the next pass reads it again once its root or roster has come, and the
 * pass doesn't count as completed. Only for its first [graceMs] after it was first seen: a removed
 * member's group rejects every new message forever, so after that the row is let go.
 */
internal class GroupLiveRejections(
    private val graceMs: Long = 2 * 60_000L,
    private val maxTracked: Int = 500,
) {
    private val firstSeen = LinkedHashMap<String, Long>()
    private val logged = LinkedHashSet<String>()

    /** True while [txId] still holds the cursor (inside its grace from when it was first seen). */
    @Synchronized
    fun holds(txId: String, nowMs: Long): Boolean {
        val seen = firstSeen[txId] ?: run {
            if (firstSeen.size >= maxTracked) firstSeen.keys.firstOrNull()?.let { firstSeen.remove(it) }
            firstSeen[txId] = nowMs
            nowMs
        }
        return nowMs - seen < graceMs
    }

    /** True the first time [txId]'s rejection is seen: a row rejected every pass logs once. */
    @Synchronized
    fun firstLog(txId: String): Boolean {
        if (txId in logged) return false
        if (logged.size >= 2_000) logged.clear()
        logged.add(txId)
        return true
    }

    @Synchronized
    fun clear() {
        firstSeen.clear()
        logged.clear()
    }
}

/** How far back a live pass may hold its cursor for rows it couldn't read yet (iOS `liveRejectionHoldMs`). */
internal const val LIVE_REJECTION_HOLD_MS = 10 * 60_000L

/**
 * Where a live pass's cursor goes (iOS 1c54aa68 `pollIndexerForLiveGroupTraffic`): [next] as read,
 * or with a row rejected at [oldestRejected] just below it, never further back than
 * [LIVE_REJECTION_HOLD_MS] before [nowMs] (and never forward of [next]).
 */
internal fun liveCursorHeldForRejections(next: Long, oldestRejected: Long?, nowMs: Long): Long {
    if (oldestRejected == null) return next
    val held = maxOf(0L, oldestRejected - 1)
    val floor = maxOf(0L, nowMs - LIVE_REJECTION_HOLD_MS)
    return maxOf(minOf(next, held), minOf(floor, next))
}

/**
 * An error every member's delivery of a membership change would hit (iOS 1c54aa68 `hitsEveryMember`):
 * the account changed, no node answered, or not enough Kaspa. Neither retried nor tried on the next
 * member; the rest stay owed.
 */
internal fun groupSendHitsEveryMember(e: Throwable): Boolean {
    if (e is GroupSendAccountChangedException) return true
    val message = e.message.orEmpty()
    if (message == com.kachat.app.services.NO_NODE_ANSWERED) return true
    val lower = message.lowercase()
    return lower.contains("insufficient funds") || lower.contains("insufficient balance") ||
        lower.contains("not enough kas")
}

/**
 * An edit that came before its message (iOS 1c54aa68 `ParkedGroupEdit`, audit 2026-12-10-2 L13):
 * claimed and dropped it was lost, since the pass that brings the message doesn't read the edit again.
 */
internal data class ParkedGroupEdit(
    val targetTxId: String,
    val text: String,
    val editTxId: String,
    val blockTime: Long,
    val senderAddress: String,
    val senderIdHex: String,
    val epoch: Long,
    val msgIdHex: String,
)

/** Edits waiting for their message, per "wallet|group", the newest 200 each (as rooms'). */
internal class GroupParkedEdits(private val maxPerGroup: Int = 200) {
    private val waiting = HashMap<String, List<ParkedGroupEdit>>()

    @Synchronized
    fun park(key: String, edit: ParkedGroupEdit) {
        val list = waiting[key].orEmpty()
        if (list.any { it.editTxId == edit.editTxId }) return
        waiting[key] = (list + edit).takeLast(maxPerGroup)
    }

    /** The edits waiting for [targetTxId], oldest first, taken off the list. */
    @Synchronized
    fun take(key: String, targetTxId: String): List<ParkedGroupEdit> {
        val list = waiting[key] ?: return emptyList()
        val matched = list.filter { it.targetTxId == targetTxId }
        if (matched.isEmpty()) return emptyList()
        val rest = list.filter { it.targetTxId != targetTxId }
        if (rest.isEmpty()) waiting.remove(key) else waiting[key] = rest
        return matched.sortedBy { it.blockTime }
    }

    @Synchronized
    fun forgetWallet(wallet: String) {
        waiting.keys.removeAll { it.startsWith("$wallet|") }
    }
}

/** A stored group against what a root would store: name, admin, epoch, admin flag and roster (iOS 1c54aa68 `sameGroup`). */
internal fun sameGroupAsRoot(
    storedName: String, storedAdmin: String, storedAdminPub: String, storedEpoch: Long, storedIsAdmin: Boolean,
    storedMembers: List<GroupMember>,
    name: String, admin: String, adminPub: String, epoch: Long, isAdmin: Boolean, members: List<GroupMember>,
): Boolean =
    storedName == name && storedAdmin == admin && storedAdminPub == adminPub && storedEpoch == epoch &&
        storedIsAdmin == isAdmin &&
        storedMembers.map { Triple(it.address, it.xOnlyPubKeyHex, it.isAdmin) } ==
        members.map { Triple(it.address, it.xOnlyPubKeyHex, it.isAdmin) }

/** Some copies of a group photo didn't go (iOS 1c54aa68 `GroupPhotoNotDelivered`): its own sentence, not the invites'. */
class GroupPhotoNotDeliveredException(val count: Int, message: String) : IllegalStateException(message)

/** A member whose key's send had an unknown outcome isn't sent it again (paid) for this long (iOS `owedRootUnknownHold`). */
internal const val OWED_ROOT_UNKNOWN_HOLD_MS = 10 * 60_000L

/** The 1:1 sweep's group backstop runs a catch-up at most this often (iOS `foregroundGroupCatchUpInterval`): every
 *  three minutes while group traffic arrives live (the indexer poll or the block stream), every minute while not. */
internal fun sweepGroupCatchUpIntervalMs(liveDeliveryActive: Boolean): Long = if (liveDeliveryActive) 180_000L else 60_000L

/** The backstop's turn has come: never run, or [intervalMs] since it last ran (two seconds of slack, as the beat
 *  lands a moment either side of it). */
internal fun sweepGroupCatchUpTurnCame(lastCatchUpAt: Long?, intervalMs: Long, nowMs: Long): Boolean =
    lastCatchUpAt == null || nowMs - lastCatchUpAt >= intervalMs - 2_000L

/**
 * Whether the backstop's catch-up has anything to add now (iOS 1c54aa68 `sweepGroupCatchUpIsDue`, audit 2026-12-10
 * M9): not while the all-groups live pass completed within [intervalMs], nor, with push covering every group, within
 * the live pass's 5-minute safety net of the last catch-up. Only a catch-up that runs moves [lastCatchUpAt].
 * One that couldn't read everything ([failuresInARow] > 0) runs again whatever the live pass says, which only reads what's
 * new: a minute on, then twice as long each time it fails again, a quarter of an hour at most (iOS e0b9b90f, audit 2027-01-02 M6).
 */
internal fun sweepGroupCatchUpIsDue(
    lastCompletedLivePassAt: Long?, lastCatchUpAt: Long?, intervalMs: Long, pushCoversGroups: Boolean, nowMs: Long,
    failuresInARow: Int = 0,
): Boolean {
    if (failuresInARow > 0) return lastCatchUpAt == null || nowMs - lastCatchUpAt >= incompleteCatchUpRetryMs(failuresInARow) - 2_000L
    if (lastCompletedLivePassAt != null && nowMs - lastCompletedLivePassAt < intervalMs) return false
    if (pushCoversGroups && lastCatchUpAt != null && nowMs - lastCatchUpAt < 5 * 60_000L - 5_000L) return false
    return true
}

/** How long after a catch-up that couldn't read everything the next one runs (iOS e0b9b90f, audit 2027-01-02 M6). */
internal fun incompleteCatchUpRetryMs(failuresInARow: Int): Long =
    minOf(900_000L, 60_000L shl (failuresInARow.coerceIn(1, 5) - 1))

/**
 * Whether the last group catch-up read everything, and how many in a row didn't: a request failed, or the indexer was down (iOS
 * e0b9b90f `catchUpIncomplete`, `catchUpFailures`, audit 2027-01-02 M6). Each account's own.
 */
internal class GroupCatchUpFailures {
    private var wallet: String? = null
    private var incomplete = false
    private var failures = 0

    @Synchronized
    fun begin(wallet: String) {
        forWallet(wallet)
        incomplete = false
    }

    @Synchronized
    fun failed(wallet: String) {
        forWallet(wallet)
        if (!incomplete) failures += 1
        incomplete = true
    }

    @Synchronized
    fun finished(wallet: String) {
        if (this.wallet == wallet && !incomplete) failures = 0
    }

    /** 0 when the last one read it all, or there was none for [wallet]. */
    @Synchronized
    fun inARow(wallet: String?): Int = if (incomplete && wallet != null && this.wallet == wallet) failures else 0

    private fun forWallet(wallet: String) {
        if (this.wallet == wallet) return
        this.wallet = wallet
        incomplete = false
        failures = 0
    }
}

/** What to do about somebody taken out of a group and not told yet ([OwedRemovalStep]), before anything is sent. */
internal enum class OwedRemovalStep { SEND, SETTLED }

/** [isBackOrNotOurs]: back in the group, or a group this account doesn't run: nobody to tell. Tried for a week (iOS e0b9b90f
 *  `sendOwedRemovals`, audit 2027-01-02 L13). */
internal fun owedRemovalStep(isBackOrNotOurs: Boolean, at: Long, nowMs: Long): OwedRemovalStep =
    if (isBackOrNotOurs || nowMs - at > 7L * 24 * 60 * 60_000L) OwedRemovalStep.SETTLED else OwedRemovalStep.SEND
