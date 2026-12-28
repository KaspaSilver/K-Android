package com.kachat.app.repository

import com.kachat.app.models.MessageEntity
import com.kachat.app.util.MessageProtocol

/**
 * Failed messages that went out after all (iOS f4e704f4 `withoutFailedTwins`, owner 2026-12-25): the same content to the
 * same person, Sent, at the Failed one's time or up to an hour after its last try. Whether K was told a send failed that
 * had landed, or the text was typed again, the Failed bubble beside the delivered one was only a duplicate. One sent before
 * it settles nothing: that's another message. Never a payment (two of one amount are two payments).
 */
internal object FailedTwins {
    /** How long after a Failed message the same text going out settles it. */
    const val WINDOW_MS = 60 * 60 * 1000L

    /** A text or voice note of ours; Android files both as `comm`. */
    private fun isText(row: MessageEntity): Boolean = row.direction == "sent" && row.type == MessageProtocol.TYPE_COMM

    fun isCandidate(row: MessageEntity): Boolean =
        isText(row) && row.deliveryStatus == "failed" && MessageEntity.isProvisionalId(row.id) && !row.plaintextBody.isNullOrEmpty()

    /** When the last copy that settles [row] may have gone out. [triedAt]: when a row was last retried, by its id. */
    fun until(row: MessageEntity, triedAt: Map<String, Long>): Long =
        maxOf(row.blockTimestamp, triedAt[row.id] ?: row.blockTimestamp) + WINDOW_MS

    /** The ids of [failed]'s rows settled by one of [sent]. */
    fun settled(failed: List<MessageEntity>, sent: List<MessageEntity>, triedAt: Map<String, Long> = emptyMap()): Set<String> =
        failed.filter { row ->
            isCandidate(row) && sent.any {
                isText(it) && it.deliveryStatus == "sent" && !MessageEntity.isProvisionalId(it.id) &&
                    it.contactId == row.contactId && it.walletAddress == row.walletAddress &&
                    it.blockTimestamp in row.blockTimestamp..until(row, triedAt) && it.plaintextBody == row.plaintextBody
            }
        }.mapTo(HashSet()) { it.id }
}
