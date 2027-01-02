package com.kachat.app.repository

import com.kachat.app.models.DeletedContactEntity

/**
 * When a deleted chat's mark comes off (iOS 03fbc59c, audit 2026-12-26 M2). Writing to the person, or something new from
 * them, makes it a chat again; with the mark left on, syncs and the next launch go on skipping it. What was deleted stays
 * deleted: the row stays as the history floor. A deleted bot doesn't know it was, and goes on sending its alerts: it comes
 * back only through Add Bot, its link, or by being written to.
 */
internal object DeletionMark {
    /** How far back a bot added again starts: a phone clock running ahead of the network's doesn't hold off its answers. */
    const val STARTING_NOW_MARGIN_MS = 120_000L

    enum class Answer { FILE, LIFT_AND_FILE, DROP }

    /** What to do with a row about to be filed. [isOldNews]: it was there before the deletion. A row still being sent
     *  (`pending_`) is the user writing, whose send lifts the mark itself. */
    fun forNewRow(deleted: DeletedContactEntity?, rowId: String, isBot: Boolean, isOldNews: Boolean): Answer = when {
        deleted == null || deleted.lifted || rowId.startsWith("pending_") -> Answer.FILE
        isBot || isOldNews -> Answer.DROP
        else -> Answer.LIFT_AND_FILE
    }

    /** [row] of somebody just unblocked, its floor moved up to now, or null when it's past that or lifted: what they wrote
     *  while they were blocked stays out (iOS e0b9b90f `startHearingFromNow`, audit 2027-01-02). */
    fun hearingFromNow(row: DeletedContactEntity, nowMs: Long): DeletedContactEntity? {
        val floor = nowMs - STARTING_NOW_MARGIN_MS
        if (row.lifted || floor <= row.deletedAt) return null
        return row.copy(deletedAt = floor, deletedAtTxIds = "")
    }

    /** [row] with its mark off, or null when it's off already. [startingNow] (a bot added back) moves the floor up to now:
     *  what came while it was deleted stays out too. */
    fun lifted(row: DeletedContactEntity, startingNow: Boolean, nowMs: Long): DeletedContactEntity? {
        if (row.lifted) return null
        val floor = nowMs - STARTING_NOW_MARGIN_MS
        return if (startingNow && floor > row.deletedAt) {
            row.copy(lifted = true, deletedAt = floor, deletedAtTxIds = "")
        } else {
            row.copy(lifted = true)
        }
    }
}
