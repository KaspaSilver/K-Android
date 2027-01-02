package com.kachat.app.services

import com.kachat.app.models.PendingGroupInvite
import com.kachat.app.util.GroupCipher

/**
 * Bounds on the group invites held in Message Requests (audit 2026-12-05 M4). Anyone can sign a
 * root naming you, and every later root of an invite was kept, so a stranger could grow one held
 * invite to tens of MB that every invite read then decrypts and parses.
 *
 * The limits are the iPhone's (iOS f5def5c8 `maxRootsPerPendingInvite`,
 * `pendingInviteRootIsReasonable`), well above anything the app makes: a group has at most 50
 * members (Android and iOS), and a Kaspa address is under 80 characters.
 */
internal object GroupInviteLimits {
    /** Roots kept per held invite: the newest by epoch. Once joined, catch-up brings older roots
     *  again through the joined-group path. */
    const val MAX_ROOTS_PER_INVITE = 8

    const val MAX_MEMBERS = 128

    /** UTF-8 bytes of the name, each member, and each key, id and signature field. */
    const val MAX_FIELD_BYTES = 256

    /** Rough size, in characters, of all held invites together. */
    const val MAX_TOTAL_CHARS = 1_000_000

    private fun fits(field: String?): Boolean = field == null || field.toByteArray(Charsets.UTF_8).size <= MAX_FIELD_BYTES

    /** False for a root whose name, members list or any field is too large to hold as an invite. */
    fun rootFits(root: GroupCipher.GroupRootPayload): Boolean =
        root.members.size <= MAX_MEMBERS &&
            fits(root.name) &&
            root.members.all { fits(it) } &&
            listOf(root.groupId, root.groupRootEpoch, root.blindingKey, root.adminSigningPub, root.sig, root.rosterSig).all { fits(it) }

    /** The roots to keep for one invite, oldest first: those that fit, the newest
     *  [MAX_ROOTS_PER_INVITE] by epoch. */
    fun keptRoots(roots: List<GroupCipher.GroupRootPayload>): List<GroupCipher.GroupRootPayload> =
        roots.filter { rootFits(it) }.sortedBy { it.epoch }.takeLast(MAX_ROOTS_PER_INVITE)

    /** Invites one person you know may have waiting, and strangers' all together. */
    const val MAX_WAITING = 50
    const val MAX_WAITING_PER_STRANGER = 5

    /**
     * Whether an invite from [admin] has room beside those [waiting] (each one's admin, answered ones left out). Anyone can
     * name you in a root for the price of a transaction, and each one waits in Message Requests until it's answered:
     * strangers have limits, and can't use up the room of people you [isKnown] (iOS e0b9b90f `canHoldInvite`, audit
     * 2027-01-02 M3).
     */
    fun canHold(admin: String, waiting: List<String>, isKnown: (String) -> Boolean): Boolean {
        val theirs = waiting.count { it == admin }
        if (isKnown(admin)) return theirs < MAX_WAITING && waiting.size < 4 * MAX_WAITING
        return theirs < MAX_WAITING_PER_STRANGER && waiting.count { !isKnown(it) } < MAX_WAITING
    }

    /** About how many characters [root] takes stored (its strings plus a fixed overhead). */
    fun estimatedChars(root: GroupCipher.GroupRootPayload): Int =
        200 + root.groupId.length + root.groupRootEpoch.length + root.blindingKey.length +
            root.adminSigningPub.length + root.name.length + root.sig.length +
            (root.groupSeed?.length ?: 0) + (root.rosterSig?.length ?: 0) +
            root.members.sumOf { it.length + 3 }

    /**
     * [invites] with every invite's roots trimmed by [keptRoots] (an invite left with none goes),
     * then the oldest held invites dropped past [maxTotalChars]. One only waiting to say you
     * declined is always kept: it's small, and the user chose it. Order is kept, and an invite
     * nothing changed is the same instance, so a caller can tell whether anything changed.
     */
    fun trim(invites: List<PendingGroupInvite>, maxTotalChars: Int = MAX_TOTAL_CHARS): List<PendingGroupInvite> {
        val rootsTrimmed = invites.mapNotNull { invite ->
            val kept = keptRoots(invite.roots)
            when {
                kept.isEmpty() -> null
                kept == invite.roots -> invite
                else -> invite.copy(roots = kept)
            }
        }
        var total = 0L
        val keep = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<PendingGroupInvite, Boolean>())
        for (invite in rootsTrimmed.sortedByDescending { it.invitedAt }) {
            val size = invite.roots.sumOf { estimatedChars(it).toLong() }
            if (invite.rejected == true) {
                keep.add(invite)
            } else if (total + size <= maxTotalChars) {
                total += size
                keep.add(invite)
            }
        }
        return rootsTrimmed.filter { it in keep }
    }

    /** True when [trim] changed anything. */
    fun changed(before: List<PendingGroupInvite>, after: List<PendingGroupInvite>): Boolean =
        before.size != after.size || before.indices.any { before[it] !== after[it] }
}
