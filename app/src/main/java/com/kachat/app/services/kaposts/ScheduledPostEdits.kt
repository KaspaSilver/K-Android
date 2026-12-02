package com.kachat.app.services

/**
 * The rules for editing a scheduled post (owner 2026-12-01; iOS 5d9bb760 `KaPostsView`
 * `scheduledEditMargin` / `canEditScheduled`): its text and time can change until 2 minutes before
 * it goes out.
 */
object ScheduledPostEdits {
    /** How close to its time a scheduled post can still be edited: the indexer sends it on its
     *  next minute tick, so a later edit could lose to the original. */
    const val EDIT_MARGIN_MS = 120_000L

    /** Waiting, more than [EDIT_MARGIN_MS] out at [nowMs], and not being saved already (audit
     *  2026-12-01 M5: [nowMs] is the list's minute tick, so the pencil goes at the cutoff). */
    fun canEdit(status: String, notBeforeMs: Long, nowMs: Long, saving: Boolean): Boolean =
        status == KaPostScheduledEntry.STATUS_SCHEDULED && notBeforeMs - nowMs > EDIT_MARGIN_MS && !saving

    /** The new version's [KaPostScheduledEntry.previousIds]: the cancelled original's, then its own
     *  id (audit 2026-12-01 H1: the list goes on, so no version ever comes back). */
    fun previousIdsAfter(originalTxId: String, originalPreviousIds: List<String>?): List<String> =
        originalPreviousIds.orEmpty() + originalTxId
}
