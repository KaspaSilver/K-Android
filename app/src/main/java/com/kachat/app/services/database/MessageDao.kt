package com.kachat.app.services.database

import androidx.room.*
import com.kachat.app.models.MessageEntity
import com.kachat.app.models.MessageSyncCursorEntity
import com.kachat.app.models.UnreadCount
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    /**
     * A whole conversation, live. In one read transaction, as [getMessageWindowForContact] and
     * [getChessMessagesForContact]: a result bigger than one CursorWindow is read in several
     * passes, and a send rewriting rows between them failed the read ("Couldn't read row N, col M
     * from CursorWindow"), which froze the chess board until it was opened again. One snapshot
     * serves every pass.
     */
    @Transaction
    @Query("SELECT ${MessageRowCap.COLUMNS} FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress ORDER BY blockTimestamp ASC")
    fun getMessagesForContact(contactId: String, walletAddress: String): Flow<List<MessageEntity>>

    /**
     * A whole conversation for the chess board, which replays every game in it: without the
     * encrypted payload of a message already read ([MessageRowCap.PAGE_COLUMNS]), which a
     * quantum-safe message carries as kilobytes of hex. Each move re-reads the history, so it is
     * a fraction of the rows to read. In one read transaction (see [getMessagesForContact]).
     */
    @Transaction
    @Query("SELECT ${MessageRowCap.PAGE_COLUMNS} FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress ORDER BY blockTimestamp ASC, id ASC")
    fun getChessMessagesForContact(contactId: String, walletAddress: String): Flow<List<MessageEntity>>

    /**
     * The window of a conversation the open thread keeps live: the newest [limit] rows, plus
     * every handshake and the newest [unsentLimit] rows not marked sent - the set iOS's
     * `fetchConversationWindows` produces and its trim keeps, so the handshake banners and
     * pending sends never fall out of view however old they are. Handshakes stay sticky
     * without a cap (protocol state, a handful per contact); unsent rows are capped because each
     * failed photo send carries ~20KB of base64 and a conversation that keeps failing would
     * otherwise pin them all. Older history is paged in through [getMessagesForContactBefore].
     * Re-emits on any change to the table, like the full query. Read through [MessageRowCap], so
     * one oversized stored row can't crash the open chat, and in one read transaction (see
     * [getMessagesForContact]).
     */
    @Transaction
    @Query(
        """
        SELECT ${MessageRowCap.COLUMNS} FROM messages
        WHERE contactId = :contactId AND walletAddress = :walletAddress
          AND (
            type = 'handshake'
            OR id IN (
                SELECT id FROM messages
                WHERE contactId = :contactId AND walletAddress = :walletAddress
                  AND type != 'handshake' AND deliveryStatus != 'sent'
                ORDER BY blockTimestamp DESC, id DESC
                LIMIT :unsentLimit
            )
            OR id IN (
                SELECT id FROM messages
                WHERE contactId = :contactId AND walletAddress = :walletAddress
                ORDER BY blockTimestamp DESC, id DESC
                LIMIT :limit
            )
          )
        ORDER BY blockTimestamp ASC, id ASC
        """
    )
    fun getMessageWindowForContact(
        contactId: String,
        walletAddress: String,
        limit: Int,
        unsentLimit: Int,
    ): Flow<List<MessageEntity>>

    /**
     * One page of history OLDER than the (blockTimestamp, id) cursor, newest first - a keyset
     * page, never an offset, so rows arriving meanwhile cannot shift it (iOS
     * `fetchMessagesPageAsync`).
     */
    @Query(
        """
        SELECT ${MessageRowCap.PAGE_COLUMNS} FROM messages
        WHERE contactId = :contactId AND walletAddress = :walletAddress
          AND (blockTimestamp < :beforeTimestamp OR (blockTimestamp = :beforeTimestamp AND id < :beforeId))
        ORDER BY blockTimestamp DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getMessagesForContactBefore(
        contactId: String,
        walletAddress: String,
        beforeTimestamp: Long,
        beforeId: String,
        limit: Int,
    ): List<MessageEntity>

    /** Every message with words, newest first, for the Chats search (iOS 0cfb9cd4 `searchableMessages`): only the
     *  columns it needs, no handshakes, and none over [maxBytes] UTF-8 bytes - a photo's or voice note's base64 is left
     *  in the database, never loaded (iOS audit 2026-12-26 M5). */
    @Query(
        "SELECT id, contactId, type, direction, plaintextBody, blockTimestamp FROM messages WHERE walletAddress = :walletAddress " +
            "AND type != 'handshake' AND plaintextBody IS NOT NULL AND length(CAST(plaintextBody AS BLOB)) <= :maxBytes ORDER BY blockTimestamp DESC"
    )
    suspend fun getSearchableMessages(walletAddress: String, maxBytes: Int): List<SearchableMessageRow>

    /** Rows that may be a payment-pool envelope stored as a bubble by a build that did not know
     *  its type yet (a `token_payment_notice` before kUSDT): [ChatRepository.repairStoredPoolEnvelopes]. */
    @Query("SELECT * FROM messages WHERE plaintextBody LIKE '{%' AND (plaintextBody LIKE '%payment_notice%' OR plaintextBody LIKE '%addr_pool%')")
    suspend fun getPossiblePoolEnvelopeRows(): List<MessageEntity>

    /** Every message for this wallet, across all contacts — used by chat-history export, not the live UI. */
    @Query("SELECT * FROM messages WHERE walletAddress = :walletAddress ORDER BY blockTimestamp ASC")
    suspend fun getAllMessagesForWallet(walletAddress: String): List<MessageEntity>

    /**
     * One row per contactId (within this wallet) — whichever shown message has the most recent
     * blockTimestamp; a contact with no shown message has no row. Ordered by contactId.
     *
     * [hidden] ([MessageEntity.HIDDEN_PLACEHOLDERS]) are bodies never shown: a chat whose newest
     * row is one previews its newest real message instead, or nothing (iOS
     * Conversation.newestRealMessage). So is a call message an older build stored (iOS
     * 7c5c22e3, `CallSignal`): the LIKE is the SQL side of [com.kachat.app.util.CallSignal].
     *
     * Walks each contact's rows newest first on the (walletAddress, contactId, blockTimestamp)
     * index and stops at the first shown one, so only a handful of bodies are ever read. The
     * previous form grouped the whole table under the body filters, which made SQLite load every
     * message body of the wallet (photo and voice base64 included) on each re-run - and Room
     * re-runs this on every write to `messages`. Same rows as before: the newest shown row per
     * contact, and when two share that timestamp the first stored (the row the old GROUP BY
     * kept).
     */
    @Query(
        """
        SELECT m.* FROM messages m
        WHERE m.rowid IN (
            SELECT (
                SELECT x.rowid FROM messages x
                WHERE x.walletAddress = :walletAddress AND x.contactId = c.contactId
                  AND (x.plaintextBody IS NULL OR x.plaintextBody NOT IN (:hidden))
                  AND (x.plaintextBody IS NULL OR x.plaintextBody NOT LIKE '{%"type":"call_%')
                ORDER BY x.blockTimestamp DESC, x.rowid ASC
                LIMIT 1
            )
            FROM (SELECT DISTINCT contactId FROM messages WHERE walletAddress = :walletAddress) c
        )
        ORDER BY m.contactId
        """
    )
    fun getLatestMessagePerContact(walletAddress: String, hidden: List<String>): Flow<List<MessageEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE id = :id AND walletAddress = :walletAddress)")
    suspend fun exists(id: String, walletAddress: String): Boolean

    /** [exists], except a stored hidden placeholder ([hidden], e.g. "[Encrypted message]") does
     *  not count: a later successful decrypt still replaces it. */
    @Query(
        """
        SELECT EXISTS(SELECT 1 FROM messages WHERE id = :id AND walletAddress = :walletAddress
            AND (plaintextBody IS NULL OR plaintextBody NOT IN (:hidden)))
        """
    )
    suspend fun existsShown(id: String, walletAddress: String, hidden: List<String>): Boolean

    /** When each side of a chat first wrote: what incoming photos wait for (ChatRepository.
     *  photosUnlockAt, iOS `ContactsManager.photosUnlockDate`). A handshake isn't writing, nor is a
     *  send that hasn't gone out. */
    @Query(
        """
        SELECT MIN(CASE WHEN direction = 'sent' THEN blockTimestamp END) AS firstSent,
               MIN(CASE WHEN direction != 'sent' THEN blockTimestamp END) AS firstReceived
        FROM messages
        WHERE contactId = :contactId AND walletAddress = :walletAddress
          AND type != 'handshake' AND deliveryStatus NOT IN ('failed', 'pending')
        """
    )
    fun getPhotoUnlockTimes(contactId: String, walletAddress: String): Flow<PhotoUnlockTimes>

    /** Per contact: when its first message was and whether you ever sent anything - what
     *  Message Requests decides from (ChatRequestStore.isMessageRequest).
     *
     *  Re-run on every write to `messages`. The grouping and MIN read only the
     *  (walletAddress, contactId, blockTimestamp) index; `anySent` asks each chat once and stops
     *  at its first sent row, where reading `direction` for every message of the wallet looked up
     *  every row (audit 2026-11-25 S16). */
    @Query(
        """
        SELECT m.contactId AS contactId, MIN(m.blockTimestamp) AS firstAt,
               EXISTS(
                   SELECT 1 FROM messages s
                   WHERE s.walletAddress = :walletAddress AND s.contactId = m.contactId AND s.direction = 'sent'
               ) AS anySent
        FROM messages m WHERE m.walletAddress = :walletAddress GROUP BY m.contactId
        """
    )
    fun getContactMessageStats(walletAddress: String): Flow<List<ContactMessageStats>>

    /** Changes when a newer message comes in or a send moves along in this chat; never for older pages read in below it
     *  (iOS audit 2026-12-21 B4 `openChatActivityMark`: a count kept the 2 s pace a minute for each page). */
    @Query(
        """
        SELECT COALESCE(MAX(blockTimestamp), 0) || '|' ||
            (SELECT COUNT(*) FROM messages p WHERE p.walletAddress = :walletAddress AND p.contactId = :contactId
                AND p.direction = 'sent' AND p.deliveryStatus = 'pending')
        FROM messages WHERE walletAddress = :walletAddress AND contactId = :contactId
        """
    )
    fun getChatActivityMark(contactId: String, walletAddress: String): Flow<String>

    @Query("SELECT * FROM messages WHERE walletAddress = :walletAddress AND contactId = :contactId ORDER BY blockTimestamp ASC LIMIT 1")
    suspend fun getFirstMessageForContact(contactId: String, walletAddress: String): MessageEntity?

    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE walletAddress = :walletAddress AND contactId = :contactId AND direction = 'sent')")
    suspend fun hasSentToContact(contactId: String, walletAddress: String): Boolean

    /** The ids of [contactId]'s received rows, at most [limit]: whether a chat holds only rows K made itself (iOS 7d3fc478
     *  `GiftRequestChat.isOnlyLocalRows`, audit 2026-12-07-2 M2). */
    @Query("SELECT id FROM messages WHERE walletAddress = :walletAddress AND contactId = :contactId AND direction = 'received' LIMIT :limit")
    suspend fun receivedIdsForContact(contactId: String, walletAddress: String, limit: Int): List<String>

    /** Which of [ids] (at most 500) are stored rows of [walletAddress], either way: K's own row ids a chat still holds are
     *  never dropped from its list (iOS 7d3fc478, audit 2026-12-07-4 L8). */
    @Query("SELECT id FROM messages WHERE walletAddress = :walletAddress AND id IN (:ids)")
    suspend fun existingIds(walletAddress: String, ids: List<String>): List<String>

    /** [contactId]'s earliest rows, [limit] from [offset], oldest first: the earliest message that isn't one of K's own rows
     *  is found by skipping those in memory, never a NOT IN over thousands of ids (iOS 7d3fc478 `earliestMessageDate`,
     *  audits 2026-12-07-3 M4, 2026-12-07-4 L12). */
    @Query(
        "SELECT id, blockTimestamp FROM messages WHERE walletAddress = :walletAddress AND contactId = :contactId " +
            "ORDER BY blockTimestamp ASC, id ASC LIMIT :limit OFFSET :offset"
    )
    suspend fun earliestIdsForContact(contactId: String, walletAddress: String, limit: Int, offset: Int): List<MessageIdAndTime>

    /** [walletAddress]'s received rows among [ids] (at most 500 a call, under SQLite's limit on bound values): K's own
     *  rows, kept over Wipe and Re-sync (iOS 7d3fc478, audit 2026-12-07-2 M3). */
    @Query("SELECT * FROM messages WHERE walletAddress = :walletAddress AND direction = 'received' AND id IN (:ids)")
    suspend fun receivedWithIds(walletAddress: String, ids: List<String>): List<MessageEntity>

    /** Whether they have sent us a MESSAGE in this conversation - a payment from them doesn't
     *  count (iOS 1eb4708) - whatever the case its address was stored in (audit IOS-008).
     *  [contactIdLowercase] must already be lowercased; Kaspa addresses are ASCII, so SQLite's
     *  LOWER folds them fully. */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE walletAddress = :walletAddress AND LOWER(contactId) = :contactIdLowercase AND direction = 'received' AND type != 'pay')")
    suspend fun hasMessageFromContactIgnoringCase(contactIdLowercase: String, walletAddress: String): Boolean

    @Query("SELECT * FROM messages WHERE id = :id AND walletAddress = :walletAddress")
    suspend fun getById(id: String, walletAddress: String): MessageEntity?

    /**
     * Every outgoing row still carrying a provisional local id ("pending_<uuid>", the optimistic
     * placeholder the send flow inserts before the broadcast returns) for this conversation —
     * pending AND failed, since a timed-out broadcast marks the row failed even when the tx
     * actually landed on-chain. Ordered oldest first so an archive row upgrades the earliest
     * matching placeholder. See ChatRepository.findProvisionalOutgoingMatch.
     */
    @Query(
        """
        SELECT * FROM messages
        WHERE contactId = :contactId AND walletAddress = :walletAddress
          AND direction = 'sent' AND id LIKE 'pending\_%' ESCAPE '\'
        ORDER BY blockTimestamp ASC
        """
    )
    suspend fun getProvisionalOutgoingForContact(contactId: String, walletAddress: String): List<MessageEntity>

    /** Wallet-wide variant of [getProvisionalOutgoingForContact] — the one-time stuck-pair repair sweep. */
    @Query(
        """
        SELECT * FROM messages
        WHERE walletAddress = :walletAddress
          AND direction = 'sent' AND id LIKE 'pending\_%' ESCAPE '\'
        ORDER BY blockTimestamp ASC
        """
    )
    suspend fun getProvisionalOutgoingForWallet(walletAddress: String): List<MessageEntity>

    /**
     * Whether a DELIVERED copy of the same logical outgoing message already exists in this
     * conversation: same trimmed content (pass [body] pre-trimmed), real (non-provisional) id,
     * delivery status "sent", and a blockTimestamp within [windowMs] of the provisional row's —
     * the send and its confirmed sibling are minutes apart in the same clock domain, so the
     * window keeps an old identical text from being mistaken for the pair. Backs the
     * stuck-provisional repair sweep.
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM messages
            WHERE contactId = :contactId AND walletAddress = :walletAddress
              AND direction = 'sent' AND deliveryStatus = 'sent'
              AND TRIM(plaintextBody) = :body
              AND id NOT LIKE 'pending\_%' ESCAPE '\'
              AND ABS(blockTimestamp - :nearTimestamp) <= :windowMs
        )
        """
    )
    suspend fun hasDeliveredDuplicate(
        contactId: String,
        walletAddress: String,
        body: String,
        nearTimestamp: Long,
        windowMs: Long
    ): Boolean

    /** Whether any message with [direction] ("sent"/"received") exists in this conversation —
     *  backs the payment pool feature's established-conversation check (one of each required). */
    /** The handshakes a contact sent us, payload kept - each names an alias they send under. */
    @Query("SELECT * FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress AND type = 'handshake' AND direction = 'received'")
    suspend fun getReceivedHandshakes(contactId: String, walletAddress: String): List<MessageEntity>

    /** Whether this conversation ever had a handshake, either way - see ContactNoteService. */
    @Query("SELECT EXISTS(SELECT 1 FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress AND type = 'handshake')")
    suspend fun hasHandshake(contactId: String, walletAddress: String): Boolean

    /** Every conversation you have a delivered message in - see ContactNoteService's backfill. */
    @Query("SELECT DISTINCT contactId FROM messages WHERE walletAddress = :walletAddress AND direction = 'sent' AND deliveryStatus = 'sent'")
    suspend fun contactsWithDeliveredSends(walletAddress: String): List<String>

    /** Received payment bubbles an older build filed from contract (P2SH) transactions - the
     *  .kachat commit, bond and offer refunds - in a conversation with a script address (iOS
     *  32fdaa4, purgeContractAddressPaymentChats). Not the self-chat's "From: kaspa:p..."
     *  payments, as iOS's purge never touched those either: since KIP-22 a script address can
     *  be someone's quantum-safe spending address, and those are real payments (iOS 0b4e27e). */
    @Query(
        """
        DELETE FROM messages WHERE walletAddress = :walletAddress AND type = 'pay' AND (
            contactId LIKE 'kaspa:p%' OR contactId LIKE 'kaspatest:p%'
        )
        """
    )
    suspend fun deleteContractAddressPayments(walletAddress: String): Int

    /** A hidden placeholder ([hidden]) is never unread: a badge nobody could clear (iOS c130dc1).
     *  Nor is a call message an older build stored (iOS 7c5c22e3, the LIKE). */
    @Query(
        """
        SELECT contactId, COUNT(*) as count FROM messages
        WHERE isRead = 0 AND direction = 'received' AND walletAddress = :walletAddress
          AND (plaintextBody IS NULL OR plaintextBody NOT IN (:hidden))
          AND (plaintextBody IS NULL OR plaintextBody NOT LIKE '{%"type":"call_%')
        GROUP BY contactId
        """
    )
    fun getUnreadCounts(walletAddress: String, hidden: List<String>): Flow<List<UnreadCount>>

    @Query("UPDATE messages SET isRead = 1 WHERE contactId = :contactId AND walletAddress = :walletAddress AND isRead = 0")
    suspend fun markAllAsRead(contactId: String, walletAddress: String)

    /** Received rows of [contactId] whose text matches [pattern] (a LIKE pattern), [excludeId]
     *  aside - the other parts of a long voice note or multi-part photo, found by their tag id.
     *  Only rows with a block time in [fromBlockTime]..[toBlockTime] (the index's range): the LIKE
     *  otherwise read every earlier photo and voice note of the chat (audit 2026-11-25 S16). */
    @Query(
        """
        SELECT * FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress
          AND blockTimestamp BETWEEN :fromBlockTime AND :toBlockTime
          AND direction = 'received' AND id != :excludeId AND plaintextBody LIKE :pattern LIMIT 24
        """
    )
    suspend fun findReceivedMatching(
        contactId: String,
        walletAddress: String,
        excludeId: String,
        pattern: String,
        fromBlockTime: Long,
        toBlockTime: Long,
    ): List<MessageEntity>

    /** Chat-list "mark as unread" (swipe/bulk action) — flips just the single latest received
     * message back to unread, which is enough to make the contact reappear with a nonzero badge
     * in [getUnreadCounts] (a derived COUNT), without needing a separate stored unread flag. */
    @Query(
        """
        UPDATE messages SET isRead = 0 WHERE walletAddress = :walletAddress AND id = (
            SELECT id FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress AND direction = 'received'
            ORDER BY blockTimestamp DESC LIMIT 1
        )
        """
    )
    // walletAddress on the outer UPDATE too (audit 2026-11-27 C7): the key is (id, walletAddress),
    // so another local account's row with the same txid turned unread as well.
    suspend fun markLatestAsUnread(contactId: String, walletAddress: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<MessageEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(message: MessageEntity)

    /** Adds [message] only when no row has its id yet - never replaces one. -1 when one exists.
     *  A payment_notice files its bubble with this, so it can never overwrite a row (IOS-083). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(message: MessageEntity): Long

    /**
     * Moves a payment out of the self-chat into the chat a checked payment_notice names
     * (IOS-083): only an incoming payment row that still sits in the self-chat ([selfChatId]) is
     * ever changed, so the first notice to claim it wins and no other row - another chat's
     * payment, a message, anything sent - can be moved or overwritten. Returns the rows moved.
     */
    @Query(
        "UPDATE messages SET contactId = :contactId, plaintextBody = :body, amountSompi = :amountSompi, " +
            "blockTimestamp = :blockTimestamp, isRead = :isRead, deliveryStatus = 'sent' " +
            "WHERE id = :id AND walletAddress = :walletAddress AND contactId = :selfChatId " +
            "AND type = 'pay' AND direction = 'received'"
    )
    suspend fun claimSelfChatPayment(
        id: String,
        walletAddress: String,
        selfChatId: String,
        contactId: String,
        body: String,
        amountSompi: Long,
        blockTimestamp: Long,
        isRead: Boolean,
    ): Int

    /** A payment_notice bubble filed unverified (no chain answer) that the chain has now
     *  confirmed: shown as verified. Touches only that incoming payment row in [contactId]'s chat. */
    @Query(
        "UPDATE messages SET deliveryStatus = 'sent', plaintextBody = :body, amountSompi = :amountSompi " +
            "WHERE id = :id AND walletAddress = :walletAddress AND contactId = :contactId " +
            "AND type = 'pay' AND direction = 'received' AND deliveryStatus = 'warning'"
    )
    suspend fun confirmUnverifiedPayment(id: String, walletAddress: String, contactId: String, body: String, amountSompi: Long): Int

    /** A payment_notice bubble filed unverified whose re-check says the claim is false: removed,
     *  but only while it is still that incoming unverified payment row in [contactId]'s chat
     *  (IOS-083 run 11). Returns the rows removed. */
    @Query(
        "DELETE FROM messages WHERE id = :id AND walletAddress = :walletAddress AND contactId = :contactId " +
            "AND type = 'pay' AND direction = 'received' AND deliveryStatus = 'warning'"
    )
    suspend fun deleteUnverifiedPayment(id: String, walletAddress: String, contactId: String): Int

    @Query("UPDATE messages SET deliveryStatus = :status WHERE id = :id AND walletAddress = :walletAddress")
    suspend fun updateStatus(id: String, walletAddress: String, status: String)

    /** Rows [ids] dated before [floorMs] (a gift note given the REST API's 0 block time): dated [nowMs] (iOS 68c27b0d
     *  `redateEpochRows`). Returns the rows changed. */
    @Query("UPDATE messages SET blockTimestamp = :nowMs WHERE walletAddress = :walletAddress AND id IN (:ids) AND blockTimestamp < :floorMs")
    suspend fun redateBefore(walletAddress: String, ids: List<String>, floorMs: Long, nowMs: Long): Int

    /**
     * [redateBefore] for the rows already read: dated where reading left off in their chat (the newest read message there,
     * between [floorMs] and [nowMs]), so they stay read and the chat doesn't jump to the top; a chat with none keeps
     * them for [redateBefore] (iOS 7d3fc478 `redateEpochRows`, audit 2026-12-07-4 L11). Returns the rows changed.
     */
    @Query(
        "UPDATE messages SET blockTimestamp = (SELECT MAX(r.blockTimestamp) FROM messages r WHERE r.walletAddress = messages.walletAddress " +
            "AND r.contactId = messages.contactId AND r.isRead = 1 AND r.blockTimestamp >= :floorMs AND r.blockTimestamp < :nowMs) " +
            "WHERE walletAddress = :walletAddress AND id IN (:ids) AND blockTimestamp < :floorMs AND isRead = 1 " +
            "AND EXISTS (SELECT 1 FROM messages r WHERE r.walletAddress = messages.walletAddress AND r.contactId = messages.contactId " +
            "AND r.isRead = 1 AND r.blockTimestamp >= :floorMs AND r.blockTimestamp < :nowMs)"
    )
    suspend fun redateReadBefore(walletAddress: String, ids: List<String>, floorMs: Long, nowMs: Long): Int

    /** A Failed send goes back to pending for its Retry, or nothing happens: 0 when another tap
     *  got there first (iOS 4f8e14bb, Retry can't post twice). */
    @Query("UPDATE messages SET deliveryStatus = 'pending' WHERE id = :id AND walletAddress = :walletAddress AND deliveryStatus = 'failed'")
    suspend fun claimFailedForRetry(id: String, walletAddress: String): Int

    @Query("DELETE FROM messages WHERE id = :id AND walletAddress = :walletAddress")
    suspend fun deleteById(id: String, walletAddress: String)

    /** One delivered message of ours with exactly [body], sent from [from] through [until]: what settles a Failed one
     *  (iOS f4e704f4, [com.kachat.app.repository.FailedTwins]). */
    @Query(
        """
        SELECT * FROM messages
        WHERE contactId = :contactId AND walletAddress = :walletAddress
          AND direction = 'sent' AND type = 'comm' AND deliveryStatus = 'sent'
          AND id NOT LIKE 'pending\_%' ESCAPE '\'
          AND blockTimestamp BETWEEN :from AND :until
          AND plaintextBody = :body
        LIMIT 1
        """
    )
    suspend fun getSentCopy(contactId: String, walletAddress: String, body: String, from: Long, until: Long): MessageEntity?

    /** Deletes a row only while it is still Failed: one just taken by Retry stays (iOS f4e704f4). */
    @Query("DELETE FROM messages WHERE id = :id AND walletAddress = :walletAddress AND deliveryStatus = 'failed'")
    suspend fun deleteIfFailed(id: String, walletAddress: String): Int

    /** "Wipe and re-sync incoming messages" — sent messages, contacts, and the wallet itself are untouched. */
    @Query("DELETE FROM messages WHERE walletAddress = :walletAddress AND direction = 'received'")
    suspend fun deleteReceivedForWallet(walletAddress: String)

    /** Scoped variant of [deleteReceivedForWallet] — only the selected conversations' received messages. */
    @Query("DELETE FROM messages WHERE walletAddress = :walletAddress AND direction = 'received' AND contactId IN (:contactIds)")
    suspend fun deleteReceivedForContacts(walletAddress: String, contactIds: List<String>)

    /** Post-resync count for the success summary ("Re-synced N messages"). */
    @Query("SELECT COUNT(*) FROM messages WHERE walletAddress = :walletAddress AND direction = 'received'")
    suspend fun countReceivedForWallet(walletAddress: String): Int

    /** Scoped variant of [countReceivedForWallet] for a chat-scoped resync. */
    @Query("SELECT COUNT(*) FROM messages WHERE walletAddress = :walletAddress AND direction = 'received' AND contactId IN (:contactIds)")
    suspend fun countReceivedForContacts(walletAddress: String, contactIds: List<String>): Int

    /** Every message with one specific contact, gone — used by ChatRepository.deleteChat's full-removal flow. */
    @Query("DELETE FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress")
    suspend fun deleteAllForContact(contactId: String, walletAddress: String)

    /**
     * The latest blockTimestamp already seen for this contact, if any — read by ChatRepository.deleteChat
     * BEFORE deleting their messages, so the resulting tombstone's cutoff lives in the indexer's
     * block_time clock domain rather than the device's wall clock. See DeletedContactEntity's doc comment.
     */
    @Query("SELECT MAX(blockTimestamp) FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress")
    suspend fun getMaxBlockTimestampForContact(contactId: String, walletAddress: String): Long?

    /** [getMaxBlockTimestampForContact], leaving out any dated after [upTo] (a day ahead of this phone's clock). */
    @Query("SELECT MAX(blockTimestamp) FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress AND blockTimestamp <= :upTo")
    suspend fun getMaxBlockTimestampUpTo(contactId: String, walletAddress: String, upTo: Long): Long?

    /**
     * Every message id sharing this contact's exact latest blockTimestamp — read alongside
     * [getMaxBlockTimestampForContact] by ChatRepository.deleteChat to build the tombstone's
     * [com.kachat.app.models.DeletedContactEntity.deletedAtTxIds] tie-breaker set. See that field's
     * doc comment for why an exact-timestamp match alone isn't a safe "this is the old tx" signal.
     */
    @Query("SELECT id FROM messages WHERE contactId = :contactId AND walletAddress = :walletAddress AND blockTimestamp = :blockTimestamp")
    suspend fun getMessageIdsAtBlockTimestamp(contactId: String, walletAddress: String, blockTimestamp: Long): List<String>

    /** Every message for this wallet, gone — used when wiping an entire account. */
    @Query("DELETE FROM messages WHERE walletAddress = :walletAddress")
    suspend fun deleteAllForWallet(walletAddress: String)

    /** Backup retention pruning — permanently deletes messages older than [cutoffMillis] for this wallet. */
    @Query("DELETE FROM messages WHERE walletAddress = :walletAddress AND blockTimestamp < :cutoffMillis")
    suspend fun deleteOlderThan(walletAddress: String, cutoffMillis: Long)

    @Query("DELETE FROM messages")
    suspend fun clearAll()

    /** How far into this (contact, alias) message stream we've already synced — see [MessageSyncCursorEntity]. */
    @Query("SELECT lastBlockTime FROM message_sync_cursors WHERE contactId = :contactId AND walletAddress = :walletAddress AND aliasHex = :aliasHex")
    suspend fun getMessageSyncCursor(contactId: String, walletAddress: String, aliasHex: String): Long?

    /** A stream's first cursor; -1 when it has one already. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMessageSyncCursor(cursor: MessageSyncCursorEntity): Long

    /** A stream read from [from] up to [to]: its cursor moves on, unless it was taken back below [from] meanwhile (a chat
     *  key came in, the quantum-safe catch-up): what it was taken back for has to be read again. */
    @Query(
        """
        UPDATE message_sync_cursors SET lastBlockTime = :to
        WHERE contactId = :contactId AND walletAddress = :walletAddress AND aliasHex = :aliasHex
          AND lastBlockTime >= :from AND lastBlockTime < :to
        """
    )
    suspend fun moveMessageSyncCursor(contactId: String, walletAddress: String, aliasHex: String, from: Long, to: Long): Int

    /** Pulls every cursor of one contact (both alias streams) back to [floor], so the next fetch
     *  re-covers a window the normal rewind has already left behind. The only way a cursor ever
     *  moves backwards - see ChatRepository.recoverMissingReplyOriginal. */
    @Query(
        """
        UPDATE message_sync_cursors SET lastBlockTime = :floor
        WHERE contactId = :contactId AND walletAddress = :walletAddress AND lastBlockTime > :floor
        """
    )
    suspend fun rewindMessageSyncCursors(contactId: String, walletAddress: String, floor: Long): Int

    /** Every account's cursors back to [floor]: what was read from the chain during an indexer
     *  outage moved them, and the indexer has the final word on that window (iOS 4f8e14bb). */
    @Query("UPDATE message_sync_cursors SET lastBlockTime = :floor WHERE lastBlockTime > :floor")
    suspend fun rewindAllMessageSyncCursors(floor: Long): Int

    /** One account's cursors back to [floor] (`rewindForQuantumSafeCatchUp`). */
    @Query("UPDATE message_sync_cursors SET lastBlockTime = :floor WHERE walletAddress = :walletAddress AND lastBlockTime > :floor")
    suspend fun rewindMessageSyncCursorsForWallet(walletAddress: String, floor: Long): Int

    /** How far each chat's incoming messages were read, where that is past [floor]. */
    @Query(
        "SELECT contactId, MAX(lastBlockTime) AS lastBlockTime FROM message_sync_cursors " +
            "WHERE walletAddress = :walletAddress AND lastBlockTime > :floor AND aliasHex NOT LIKE 'out|%' GROUP BY contactId"
    )
    suspend fun getIncomingReadTo(walletAddress: String, floor: Long): List<ContactReadTo>

    /** Chat payments since [floor] filed with no memo, newest first (`recheckPaymentMemos`). */
    @Query(
        "SELECT * FROM messages WHERE walletAddress = :walletAddress AND type = 'pay' AND blockTimestamp >= :floor " +
            "AND amountSompi > 0 AND deliveryStatus = 'sent' AND contactId != :walletAddress AND id NOT LIKE 'pending_%' " +
            "AND plaintextBody IS NOT NULL AND plaintextBody NOT LIKE '% — %' ORDER BY blockTimestamp DESC LIMIT :limit"
    )
    suspend fun getPaymentsWithoutMemo(walletAddress: String, floor: Long, limit: Int): List<MessageEntity>

    /** The memo of a payment already here, unless its text changed meanwhile. */
    @Query("UPDATE messages SET plaintextBody = :body WHERE id = :id AND walletAddress = :walletAddress AND type = 'pay' AND plaintextBody = :was")
    suspend fun addPaymentMemo(id: String, walletAddress: String, was: String, body: String): Int

    /** Resets every per-contact sync cursor for this wallet — used by "wipe and re-sync" so it actually re-fetches full history again instead of picking up where the (now-deleted) cache left off. */
    @Query("DELETE FROM message_sync_cursors WHERE walletAddress = :walletAddress")
    suspend fun deleteSyncCursorsForWallet(walletAddress: String)

    /** Clears this one contact's sync cursors — used by ChatRepository.deleteChat so a later re-handshake with the same address starts its indexer sync clean instead of resuming from a stale cursor left over from before the deletion. */
    @Query("DELETE FROM message_sync_cursors WHERE contactId = :contactId AND walletAddress = :walletAddress")
    suspend fun deleteSyncCursorsForContact(contactId: String, walletAddress: String)

    /** Multi-contact variant of [deleteSyncCursorsForContact] — a chat-scoped "wipe and re-sync" resets only the selected conversations' cursors so only their history re-fetches. */
    @Query("DELETE FROM message_sync_cursors WHERE walletAddress = :walletAddress AND contactId IN (:contactIds)")
    suspend fun deleteSyncCursorsForContacts(walletAddress: String, contactIds: List<String>)
}

/**
 * The columns of a full message row for the queries that feed a chat on screen, with the two
 * big text columns capped. Android reads a query's rows through a 2 MB CursorWindow, and a row
 * that doesn't fit in one throws "Couldn't read row N, col 0 from CursorWindow" from inside the
 * live query, which crashed the open chat (K beta 5, Moto g 2025, while sending a photo and a
 * payment). A body or payload over [MAX_CHARS] - never a real message: an on-chain message is
 * a few tens of KB - reads as null / empty instead, so the chat shows that one row as
 * unreadable rather than closing. Both are ASCII (base64, hex, JSON), so characters are bytes.
 */
object MessageRowCap {
    const val MAX_CHARS = 900000
    const val COLUMNS =
        "id, contactId, walletAddress, type, direction, " +
            "CASE WHEN length(plaintextBody) > $MAX_CHARS THEN NULL ELSE plaintextBody END AS plaintextBody, " +
            "CASE WHEN length(encryptedPayload) > $MAX_CHARS THEN '' ELSE encryptedPayload END AS encryptedPayload, " +
            "amountSompi, blockTimestamp, isRead, syncedAt, deliveryStatus"

    /**
     * [COLUMNS] for the thread's older-history pages, which only draw: a row that decrypted
     * leaves its encrypted payload in the database (read as ''), so a page of photo or voice
     * parts doesn't carry each part twice - base64 and hex - into memory (audit 2026-11-27
     * Battery R3). Rows still encrypted keep it.
     */
    const val PAGE_COLUMNS =
        "id, contactId, walletAddress, type, direction, " +
            "CASE WHEN length(plaintextBody) > $MAX_CHARS THEN NULL ELSE plaintextBody END AS plaintextBody, " +
            "CASE WHEN plaintextBody IS NOT NULL AND length(plaintextBody) <= $MAX_CHARS THEN '' " +
            "WHEN length(encryptedPayload) > $MAX_CHARS THEN '' ELSE encryptedPayload END AS encryptedPayload, " +
            "amountSompi, blockTimestamp, isRead, syncedAt, deliveryStatus"
}

/** Row of [MessageDao.getSearchableMessages]. */
data class SearchableMessageRow(
    val id: String,
    val contactId: String,
    val type: String,
    val direction: String,
    val plaintextBody: String?,
    val blockTimestamp: Long,
)

/** Row of [MessageDao.getPhotoUnlockTimes]. */
data class PhotoUnlockTimes(
    val firstSent: Long?,
    val firstReceived: Long?,
)

/** Row of [MessageDao.earliestIdsForContact]. */
data class MessageIdAndTime(
    val id: String,
    val blockTimestamp: Long,
)

/** Row of [MessageDao.getContactMessageStats]. */
data class ContactMessageStats(
    val contactId: String,
    val firstAt: Long?,
    val anySent: Int,
)

/** Row of [MessageDao.getIncomingReadTo]. */
data class ContactReadTo(
    val contactId: String,
    val lastBlockTime: Long,
)
