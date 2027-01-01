package com.kachat.app.services.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.kachat.app.models.MessageEditEntity
import kotlinx.coroutines.flow.Flow

/**
 * Message edits, stored beside reactions and applied when a bubble is drawn — see
 * [com.kachat.app.models.MessageEditEntity]. Deliberately shaped like [ReactionDao]: one upsert,
 * per-conversation flows the screens collect, and the same per-contact/per-group/per-wallet wipes
 * the reaction rows get when a chat or account is deleted.
 */
@Dao
interface MessageEditDao {

    /** Replaces the stored edit for (targetTxId, walletAddress) — the newest edit is the only one kept. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEdit(edit: MessageEditEntity)

    @Query("SELECT * FROM message_edits WHERE targetTxId = :targetTxId AND walletAddress = :walletAddress LIMIT 1")
    suspend fun getEdit(targetTxId: String, walletAddress: String): MessageEditEntity?

    @Query("SELECT * FROM message_edits WHERE walletAddress = :walletAddress AND contactId = :contactId")
    fun getEditsForContact(contactId: String, walletAddress: String): Flow<List<MessageEditEntity>>

    @Query("SELECT * FROM message_edits WHERE walletAddress = :walletAddress AND groupId = :groupId")
    fun getEditsForGroup(groupId: String, walletAddress: String): Flow<List<MessageEditEntity>>

    /** The group edits of just these messages: each group row's last message previews with its
     *  newest edit (iOS 961fc05a `GroupChatRow.previewText`). Keep [targetTxIds] under 999. */
    @Query("SELECT * FROM message_edits WHERE walletAddress = :walletAddress AND groupId IS NOT NULL AND targetTxId IN (:targetTxIds)")
    fun getGroupEditsForTargets(targetTxIds: List<String>, walletAddress: String): Flow<List<MessageEditEntity>>

    /** The 1:1 edits of just these messages: each chat row's last message previews with its
     *  newest edit (iOS 961fc05a `previewEditsByTxId`). Keep [targetTxIds] under 999. */
    @Query("SELECT * FROM message_edits WHERE walletAddress = :walletAddress AND contactId IS NOT NULL AND targetTxId IN (:targetTxIds)")
    fun getContactEditsForTargets(targetTxIds: List<String>, walletAddress: String): Flow<List<MessageEditEntity>>

    /** Every edit of this wallet's chats and groups, for the Chats search: an edited message is found by its newest
     *  words (iOS 0cfb9cd4). */
    @Query("SELECT * FROM message_edits WHERE walletAddress = :walletAddress")
    suspend fun getAllEditsOnce(walletAddress: String): List<MessageEditEntity>

    /** One message's edit: with the message a person deletes, whose edited text stayed in the file (iOS 5.7, audit 2026-12-31). */
    @Query("DELETE FROM message_edits WHERE targetTxId = :targetTxId AND walletAddress = :walletAddress")
    suspend fun deleteEdit(targetTxId: String, walletAddress: String)

    /** Puts an edit back to [previous] (null: none) after the user's own, made at [time], failed to send. Leaves it alone
     *  when another edit took its place meanwhile (iOS 5.7 `restoreEdit`). */
    @androidx.room.Transaction
    suspend fun restoreEdit(targetTxId: String, walletAddress: String, time: Long, previous: MessageEditEntity?) {
        val row = getEdit(targetTxId, walletAddress) ?: return
        if (row.deliveryStatus != "pending" || row.blockTimestamp != time) return
        if (previous != null) upsertEdit(previous) else deleteEdit(targetTxId, walletAddress)
    }

    @Query("DELETE FROM message_edits WHERE walletAddress = :walletAddress AND contactId = :contactId")
    suspend fun deleteAllForContact(contactId: String, walletAddress: String)

    @Query("DELETE FROM message_edits WHERE walletAddress = :walletAddress AND groupId = :groupId")
    suspend fun deleteAllForGroup(groupId: String, walletAddress: String)

    /** Message retention, for the private chats' own (iOS 5.7, audit 2026-12-31). */
    @Query("DELETE FROM message_edits WHERE walletAddress = :walletAddress AND contactId IS NOT NULL AND blockTimestamp > 0 AND blockTimestamp < :cutoffMillis")
    suspend fun deleteOlderThan(walletAddress: String, cutoffMillis: Long)

    @Query("DELETE FROM message_edits WHERE walletAddress = :walletAddress")
    suspend fun deleteAllForWallet(walletAddress: String)
}
