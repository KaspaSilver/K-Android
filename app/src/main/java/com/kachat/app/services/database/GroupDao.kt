package com.kachat.app.services.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.kachat.app.models.GroupEntity
import com.kachat.app.models.GroupMessageEntity
import com.kachat.app.models.GroupSyncCursorEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupDao {

    @Query("SELECT * FROM groups WHERE walletAddress = :walletAddress ORDER BY createdAt ASC")
    fun getGroups(walletAddress: String): Flow<List<GroupEntity>>

    @Query("SELECT * FROM groups WHERE walletAddress = :walletAddress ORDER BY createdAt ASC")
    suspend fun getGroupsOnce(walletAddress: String): List<GroupEntity>

    @Query("SELECT * FROM groups WHERE groupId = :groupId AND walletAddress = :walletAddress LIMIT 1")
    suspend fun getGroup(groupId: String, walletAddress: String): GroupEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGroup(group: GroupEntity)

    /** Marks a group's thread as read as of now - backs the Group Chats tab's unread badge. */
    @Query("UPDATE groups SET lastReadAt = :timestamp WHERE groupId = :groupId AND walletAddress = :walletAddress")
    suspend fun markGroupRead(groupId: String, walletAddress: String, timestamp: Long)

    /** History caught up on a group never opened here: its read marker goes at [timestamp] (the
     *  account's import moment), only while it has none, so genuine unread state is left alone
     *  (iOS `seedImportReadMarker`). */
    @Query("UPDATE groups SET lastReadAt = :timestamp WHERE groupId = :groupId AND walletAddress = :walletAddress AND lastReadAt IS NULL")
    suspend fun seedGroupReadMarker(groupId: String, walletAddress: String, timestamp: Long)

    /** The newest incoming message's block time in a group, for its read marker (iOS 46bde0ad
     *  `markGroupAsRead`, audit 2026-12-01-3 C2); null with none stored. */
    @Query("SELECT MAX(blockTimestamp) FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress AND isOutgoing = 0 AND blockTimestamp > 0")
    suspend fun newestIncomingBlockTime(groupId: String, walletAddress: String): Long?

    /** A message an older build couldn't open, read again (`QuantumSafeCatchUp`): a group that was all read stays so. One
     *  with something unread before it, or never opened, keeps its marker. */
    @Query(
        """
        UPDATE groups SET lastReadAt = :blockTime
        WHERE groupId = :groupId AND walletAddress = :walletAddress AND lastReadAt IS NOT NULL AND lastReadAt < :blockTime
          AND NOT EXISTS (
            SELECT 1 FROM group_messages m WHERE m.groupId = :groupId AND m.walletAddress = :walletAddress AND m.isOutgoing = 0
              AND (m.senderAddress IS NULL OR m.senderAddress != 'system') AND m.txId != :txId
              AND m.blockTimestamp > groups.lastReadAt AND m.blockTimestamp <= :blockTime
          )
        """
    )
    suspend fun keepGroupRead(groupId: String, walletAddress: String, txId: String, blockTime: Long): Int

    /** Forces a group back to "unread" - clears lastReadAt to NULL, same state as never opened. */
    @Query("UPDATE groups SET lastReadAt = NULL WHERE groupId = :groupId AND walletAddress = :walletAddress")
    suspend fun markGroupUnread(groupId: String, walletAddress: String)

    @Query("DELETE FROM groups WHERE groupId = :groupId AND walletAddress = :walletAddress")
    suspend fun deleteGroup(groupId: String, walletAddress: String)

    /** Every group this wallet holds, for an account deletion — see ChatRepository.wipeAllLocalDataForAddress. */
    @Query("DELETE FROM groups WHERE walletAddress = :walletAddress")
    suspend fun deleteAllGroupsForWallet(walletAddress: String)

    /** Every group message this wallet holds, for the same. */
    @Query("DELETE FROM group_messages WHERE walletAddress = :walletAddress")
    suspend fun deleteAllGroupMessagesForWallet(walletAddress: String)

    @Query("DELETE FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress")
    suspend fun deleteMessagesForGroup(groupId: String, walletAddress: String)

    @Query("SELECT * FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress ORDER BY blockTimestamp ASC")
    fun getMessages(groupId: String, walletAddress: String): Flow<List<GroupMessageEntity>>

    /**
     * The open thread's live query: each row's txId and status only, in thread order. Room re-runs
     * it on every write to the table, so it reads the two small columns, not the ciphertext; the
     * thread reads full rows only for txIds it hasn't decoded yet (audit 2026-11-25 S9).
     */
    @Query("SELECT txId, deliveryStatus FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress ORDER BY blockTimestamp ASC")
    fun getMessageKeys(groupId: String, walletAddress: String): Flow<List<GroupMessageKey>>

    /** Full rows by txId, for [getMessageKeys]' new entries (at most 999 ids per call). */
    @Query("SELECT * FROM group_messages WHERE walletAddress = :walletAddress AND txId IN (:txIds)")
    suspend fun getMessagesByTxIds(walletAddress: String, txIds: List<String>): List<GroupMessageEntity>

    /**
     * The newest message in a group, for the Group Chats list's preview line. The list used to
     * subscribe to a group's ENTIRE message flow and decrypt all of it just to find this one -
     * per group, on every emission. One row, one decrypt.
     */
    @Query("SELECT * FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress ORDER BY blockTimestamp DESC LIMIT 1")
    fun getLatestMessage(groupId: String, walletAddress: String): Flow<GroupMessageEntity?>

    /**
     * Unread count for a group's badge. `isOutgoing` and `blockTimestamp` are plaintext columns,
     * so this never needs the group key - counting in SQL replaces decrypting the thread.
     * A null [lastReadAt] means never opened, where every incoming message counts.
     */
    // "Alice joined", "photo changed": system lines aren't mail (iOS 1c54aa68, audit 2026-12-10-3 L1).
    @Query("SELECT COUNT(*) FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress AND isOutgoing = 0 AND (senderAddress IS NULL OR senderAddress != 'system') AND (:lastReadAt IS NULL OR blockTimestamp > :lastReadAt)")
    fun countUnread(groupId: String, walletAddress: String, lastReadAt: Long?): Flow<Int>

    /** The rows [countUnread] counts, for counting a long voice note's parts once (iOS 7c5c22e3
     *  `unreadUnits`) - read only when there is more than one. */
    @Query("SELECT * FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress AND isOutgoing = 0 AND (senderAddress IS NULL OR senderAddress != 'system') AND (:lastReadAt IS NULL OR blockTimestamp > :lastReadAt) ORDER BY blockTimestamp ASC")
    suspend fun getUnreadOnce(groupId: String, walletAddress: String, lastReadAt: Long?): List<GroupMessageEntity>

    /** One-shot variant for backup export (no Flow subscription). */
    @Query("SELECT * FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress ORDER BY blockTimestamp ASC")
    suspend fun getMessagesOnce(groupId: String, walletAddress: String): List<GroupMessageEntity>

    /** The group's messages for the Chats search, newest first: nothing over [maxHex] hex characters, so photos and voice
     *  notes are never loaded, let alone decrypted (iOS 0cfb9cd4 `messageRows(forGroup:maxBytes:)`, audit 2026-12-26 M5). */
    @Query("SELECT * FROM group_messages WHERE groupId = :groupId AND walletAddress = :walletAddress AND length(contentEncryptedHex) <= :maxHex ORDER BY blockTimestamp DESC")
    suspend fun getMessagesUpTo(groupId: String, walletAddress: String, maxHex: Int): List<GroupMessageEntity>

    /** Returns the Room-generated row id, or -1 if the insert was ignored as a duplicate (same txId+walletAddress already present) — lets callers detect "was this genuinely new" without a separate existence query. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessage(message: GroupMessageEntity): Long

    /** One message by tx id — backs the reaction notification's "does this reaction target one of OUR messages?" check. */
    @Query("SELECT * FROM group_messages WHERE txId = :txId AND walletAddress = :walletAddress LIMIT 1")
    suspend fun getMessage(txId: String, walletAddress: String): GroupMessageEntity?

    /** Sends still on "pending" that were started before [beforeMs]. */
    @Query("SELECT * FROM group_messages WHERE walletAddress = :walletAddress AND txId LIKE 'pending\\_%' ESCAPE '\\' AND deliveryStatus = 'pending' AND blockTimestamp < :beforeMs")
    suspend fun getPendingSentBefore(walletAddress: String, beforeMs: Long): List<GroupMessageEntity>

    /** Whether a delivered copy of the message [msgIdHex] names is stored. */
    @Query("SELECT EXISTS(SELECT 1 FROM group_messages WHERE walletAddress = :walletAddress AND groupId = :groupId AND msgIdHex = :msgIdHex AND txId NOT LIKE 'pending\\_%' ESCAPE '\\')")
    suspend fun hasDeliveredCopy(walletAddress: String, groupId: String, msgIdHex: String): Boolean

    /** Drops the unsent placeholders of the message [msgIdHex] names, once its delivered copy is in. */
    @Query("DELETE FROM group_messages WHERE walletAddress = :walletAddress AND groupId = :groupId AND msgIdHex = :msgIdHex AND txId LIKE 'pending\\_%' ESCAPE '\\'")
    suspend fun deletePlaceholders(walletAddress: String, groupId: String, msgIdHex: String)

    /** Removes a single message by id — used to drop a "pending_<uuid>" placeholder once its real send resolves. */
    @Query("DELETE FROM group_messages WHERE txId = :txId AND walletAddress = :walletAddress")
    suspend fun deleteMessage(txId: String, walletAddress: String)

    @Query("UPDATE group_messages SET deliveryStatus = :status WHERE txId = :txId AND walletAddress = :walletAddress")
    suspend fun updateMessageStatus(txId: String, walletAddress: String, status: String)

    /** A Retry's claim (iOS 83806b3d): an outgoing row goes back to pending only while it is
     *  still failed, in one statement, so a second tap or a stale copy finds nothing to resend.
     *  1 when claimed, 0 otherwise. */
    @Query("UPDATE group_messages SET deliveryStatus = 'pending' WHERE txId = :txId AND walletAddress = :walletAddress AND isOutgoing = 1 AND deliveryStatus = 'failed'")
    suspend fun claimFailedForRetry(txId: String, walletAddress: String): Int

    /** A Retry's re-seal, written into the claimed row before it goes out: the delivered copy
     *  (and the launch settle's [hasDeliveredCopy]) find the placeholder by the NEW msg_id, so a
     *  Not confirmed retry or one killed mid-send doesn't leave a second bubble or get resent.
     *  1 when the row was there to update. */
    @Query("UPDATE group_messages SET senderIdHex = :senderIdHex, epoch = :epoch, msgIdHex = :msgIdHex, contentEncryptedHex = :contentEncryptedHex WHERE txId = :txId AND walletAddress = :walletAddress")
    suspend fun rekeyRetryPlaceholder(txId: String, walletAddress: String, senderIdHex: String, epoch: Long, msgIdHex: String, contentEncryptedHex: String): Int

    @Query("DELETE FROM groups WHERE walletAddress = :walletAddress")
    suspend fun deleteAllGroups(walletAddress: String)

    @Query("DELETE FROM group_messages WHERE walletAddress = :walletAddress")
    suspend fun deleteAllMessages(walletAddress: String)

    /** How far into this group catch-up sync object's stream we've already synced — see [GroupSyncCursorEntity]. */
    @Query("SELECT cursor FROM group_sync_cursors WHERE syncKey = :syncKey AND walletAddress = :walletAddress")
    suspend fun getGroupSyncCursor(syncKey: String, walletAddress: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setGroupSyncCursor(cursor: GroupSyncCursorEntity)

    @Query("DELETE FROM group_sync_cursors WHERE walletAddress = :walletAddress")
    suspend fun deleteGroupSyncCursorsForWallet(walletAddress: String)

    /** Drops one group's cursors so its streams are walked from the start - see forceRefreshGroup. */
    @Query("DELETE FROM group_sync_cursors WHERE walletAddress = :walletAddress AND syncKey LIKE :prefix || '%'")
    suspend fun deleteGroupSyncCursorsWithPrefix(walletAddress: String, prefix: String)
}

/** Row of [GroupDao.getMessageKeys]. */
data class GroupMessageKey(
    val txId: String,
    val deliveryStatus: String,
)
