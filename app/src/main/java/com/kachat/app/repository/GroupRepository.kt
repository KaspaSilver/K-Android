@file:OptIn(ExperimentalStdlibApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.kachat.app.repository

import com.kachat.app.services.quantumsafe.QuantumSafeGroupEpochs
import com.kachat.app.util.GroupSystemLine

import com.kachat.app.services.GroupControlSinceBody
import com.kachat.app.services.GroupMessagesSinceBody
import android.content.Context
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.kachat.app.models.ChatHistoryArchiveGroup
import com.kachat.app.models.ChatHistoryArchiveGroupMember
import com.kachat.app.models.ChatHistoryArchiveGroupMessage
import com.kachat.app.models.ContactEntity
import com.kachat.app.models.GroupEntity
import com.kachat.app.models.GroupMember
import com.kachat.app.models.GroupMessageEntity
import com.kachat.app.models.GroupSyncCursorEntity
import com.kachat.app.models.PendingGroupInvite
import com.kachat.app.models.liveNameFor
import com.kachat.app.models.ReactionEntity
import com.kachat.app.services.FormerGroupMember
import com.kachat.app.services.GroupBag
import com.kachat.app.services.GroupControlIndexerResponse
import com.kachat.app.services.GroupMessageIndexerResponse
import com.kachat.app.services.GroupSecretStore
import com.kachat.app.services.GroupSeenMessageStore
import com.kachat.app.services.IndexerHealth
import com.kachat.app.services.KasiaIndexerApi
import com.kachat.app.services.NetworkService
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.PushState
import com.kachat.app.services.SenderProof
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.database.KaChatDatabase
import com.kachat.app.util.GroupCipher
import com.kachat.app.util.GroupMemberStatus
import com.kachat.app.util.ImageMessage
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.redactedForLog
import com.kachat.app.util.MessageReaction
import com.kachat.app.util.MessageReply
import com.kachat.app.util.Schnorr
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** A decrypted group chat message - UI-facing, mirrors [com.kachat.app.models.GroupMessageEntity] but with plaintext content. */
data class GroupMessage(
    val txId: String,
    val groupId: String,
    val senderAddress: String?,
    val senderIdHex: String,
    val content: String,
    val blockTimestamp: Long,
    val isOutgoing: Boolean,
    val deliveryStatus: String
)

/** Reserved sender marker for iMessage-style membership system lines ("X was added/removed").
 *  Stored as a negative-epoch plaintext row; the group thread renders these centered, not as bubbles. */
const val GROUP_SYSTEM_SENDER = "system"

fun GroupMessage.isSystemMessage(): Boolean = senderAddress == GROUP_SYSTEM_SENDER

/**
 * How long a membership/rename/photo line stays in the thread.
 *
 * These lines report a change, and a change is only news while it is recent. Left forever they
 * pile up between the actual conversation - a group that adds and removes a few people ends up
 * with more bookkeeping than messages. They are dropped from the thread after this, and pruned
 * from the database so they do not accumulate there either.
 */
const val GROUP_SYSTEM_MESSAGE_LIFETIME_MS = 10 * 60 * 1000L

/** True when this line has outlived [GROUP_SYSTEM_MESSAGE_LIFETIME_MS] and should not be shown. */
fun GroupMessage.isExpiredSystemMessage(now: Long = System.currentTimeMillis()): Boolean =
    isSystemMessage() && now - blockTimestamp > GROUP_SYSTEM_MESSAGE_LIFETIME_MS

/** In-memory model for the Group Chats tab's list - mirrors [com.kachat.app.models.Conversation]'s shape for 1:1 chats. */
data class GroupConversation(
    val group: GroupEntity,
    val lastMessage: GroupMessage?,
    /** Backs the Group Chats tab's unread badge - messages newer than group.lastReadAt, or 1 if
     * the group was never opened and we didn't create it ourselves (covers "new group added"
     * with zero messages yet). See GroupEntity.lastReadAt's doc comment. */
    val unreadCount: Int = 0
)

/**
 * Group chat lifecycle (create/add/remove member, epoch rotation), sending, and message
 * decryption. Kotlin port of iOS KaChat's `GroupChatService.swift` — see that file's doc
 * comment for the full protocol rationale. Discovery (block-scan for `gcomm`/`gctl` on-chain
 * payloads) lives in [com.kachat.app.services.GroupScanningService], which calls the
 * `handleIncoming*` functions here.
 *
 * Two on-chain payload types, both self-stash (sender spends their own identity-address UTXOs,
 * output returns to their own identity address):
 *  - `kchat:1:gcomm:...` - a group message (the legacy `ciph_msg:1:` root is read too).
 *  - `kchat:1:gctl:...` - a control message (`gctl_root`/`gctl_epoch`), ECIES-encrypted (via
 *    [KasiaCipher], the same crypto 1:1 messages use) to one specific recipient.
 *
 * Deliberately no invite-link/beacon join path: every member is added directly by the admin, who
 * already knows who they are (see `addMember`/`createGroup`). A prior revision had a
 * publicly-joinable invite beacon (KaChat extension, not in the reference spec) - removed once
 * group chats route through indexers, since a way for anyone to discover and join a group's
 * *encrypted* chat is exactly the kind of thing that could be used to infer something bad is
 * happening inside it and pressure an indexer operator into censoring it.
 *
 * Being added is only a request (iOS bfe9f022, MESSAGING.md "Group invites"): a `gctl_root` for a
 * group this wallet doesn't hold waits in Message Requests until it is answered. See
 * [holdGroupInvite].
 */
@Singleton
class GroupRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: KaChatDatabase,
    private val walletManager: WalletManager,
    private val walletService: WalletService,
    private val groupSecretStore: GroupSecretStore,
    private val groupSeenMessages: GroupSeenMessageStore,
    private val networkService: NetworkService,
    private val notificationHelper: NotificationHelper,
    private val settings: AppSettingsRepository,
    private val notificationCenter: com.kachat.app.services.GlobalNotificationCenterStore,
    private val chatRequestStore: ChatRequestStore,
    private val pushState: PushState,
    /** Reactions to your messages, counted as unread (iOS 5455cd09). */
    private val unreadReactions: com.kachat.app.services.UnreadReactions,
    /** Quantum-safe groups: members' published keys (iOS QuantumSafeKeyDirectory). */
    private val quantumSafeKeys: com.kachat.app.services.quantumsafe.QuantumSafeKeyService,
    /** Whether a group's admin is somebody you already talk to ([isKnownAdmin]). */
    private val chatRepositoryLazy: dagger.Lazy<ChatRepository>,
) {
    private val gson = Gson()
    /** For a block-scan root's sender check, which waits on the REST API off the scan's own path. */
    private val senderProofScope = CoroutineScope(SupervisorJob() + Dispatchers.IO + com.kachat.app.util.StartupSafety.logOnlyHandler("GroupRepository"))
    private val membersListType = object : TypeToken<List<GroupMember>>() {}.type

    /** Block time of the newest group photo control applied, per wallet and group (iOS
     *  groupPhotoUpdatedAt): a re-walked older one must neither change the photo back nor add a
     *  line. */
    private val photoAppliedAtPrefs = context.getSharedPreferences("kachat_group_photo_applied_at", Context.MODE_PRIVATE)

    // -------------------------------------------------------------------------
    // Groups (reactive, scoped to whichever account is active)
    // -------------------------------------------------------------------------

    fun getGroups(): Flow<List<GroupEntity>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList()) else database.groupDao().getGroups(address)
        }
    }

    fun getGroupCount(): Flow<Int> = getGroups().map { it.size }

    /** groupId -> that group's newest reaction (with whether it targets one of our own messages) —
     *  backs the Group Chats tab's "Alice reacted to a message" card preview, mirroring
     *  [ChatRepository.getLatestReactions] for 1:1 rows. Reactions never become message rows, so
     *  without this the card silently shows a stale last message when the truly newest activity
     *  was a reaction. */
    fun getLatestGroupReactions(): Flow<List<com.kachat.app.services.database.LatestGroupReactionRow>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList()) else database.reactionDao().getLatestReactionPerGroup(address)
        }
    }

    /** "wallet|txId" of gcomms fully handled this session - stored, or applied as a reaction or
     *  edit (iOS 6b2f20e). Catch-up re-serves its rewind window every pass and the live poll
     *  repeats it, and each re-serve paid the signature check, the decrypt and a database read
     *  again before the insert's own dedupe said "already have it". Only successes are
     *  remembered: a message rejected for a missing epoch key, or an edit whose target has not
     *  arrived, must be tried again. Keyed by wallet so a switch needs no reset; cleared when a
     *  group is deleted, so a re-join can store its messages again. */
    private val completedGroupTxIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun markGroupTxCompleted(walletAddress: String, txId: String) {
        if (completedGroupTxIds.size >= 20_000) completedGroupTxIds.clear()
        completedGroupTxIds.add("$walletAddress|$txId")
    }

    /**
     * Resolves a push payload's `blinded_group_id` back to the local group it belongs to, or
     * null when no local group matches (e.g. a membership this device hasn't synced yet).
     * Blinded ids are per-(group, sender) - see PushRegistrationManager.collectWatchedGroupIds -
     * so this recomputes every known (group, member) blinded id and compares. Lets the FCM
     * generic-fallback path consult per-group notification settings (mentions-only) even though
     * the push itself only carries the blinded id.
     */
    suspend fun findGroupByBlindedId(blindedGroupIdHex: String): GroupEntity? {
        val target = blindedGroupIdHex.trim().lowercase()
        if (target.isEmpty()) return null
        val walletAddress = walletManager.getActiveAccount()?.address ?: return null
        for (group in database.groupDao().getGroupsOnce(walletAddress)) {
            val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
            val blindingKey = try { bag.blindingKey.hexToByteArray() } catch (e: Exception) { continue }
            for (member in membersOf(group)) {
                val pub = try { member.xOnlyPubKeyHex.hexToByteArray() } catch (e: Exception) { continue }
                if (GroupCipher.deriveBlindedGroupId(blindingKey, pub).toHexString() == target) return group
            }
        }
        return null
    }

    /**
     * True when EVERY group this device knows about is silenced or mentions-only.
     *
     * Used for a push that could not be ingested AND whose blinded id matches no local group: we
     * cannot tell which group it belongs to, so the only sound question is whether the answer
     * would be the same for all of them.
     */
    suspend fun allGroupsSuppressUnidentifiedPushes(): Boolean {
        val groups = database.groupDao().getGroups(walletManager.getAddress()).first()
        if (groups.isEmpty()) return false
        val silent = settings.groupSilent.first()
        val mentionsOnly = settings.groupMentionsOnlyApplied.first()
        return groups.all { it.groupId in silent || it.groupId in mentionsOnly }
    }

    /** Whether this group is silenced outright - no banner, mentioned or not. */
    suspend fun isGroupSilent(groupId: String): Boolean =
        groupId in settings.groupSilent.first()

    /** Whether the per-group "Only Notify if I'm Mentioned" toggle is on for [groupId]. */
    suspend fun isGroupMentionsOnly(groupId: String): Boolean =
        groupId in settings.groupMentionsOnlyApplied.first()

    /** A member whose messages never notify in this group: muted ("never notify you") or hidden
     *  ("stop seeing their messages") (iOS 8cb4c88e `quietMemberAddresses`). */
    suspend fun isQuietGroupMember(groupId: String, senderAddress: String): Boolean {
        val entry = "$groupId|$senderAddress"
        return entry in settings.groupMutedMembers.first() || entry in settings.groupHiddenMembers.first()
    }

    /**
     * Whether the push registration watches every group of this account: a silenced group, or a
     * group with a muted or hidden member, gets no push for them (PushRegistrationManager
     * `collectWatchedGroupIds`), so the live poll then keeps every beat (iOS
     * `pushCoversGroupTraffic`, audit 2026-11-27 B4). Whether push itself works is the caller's.
     */
    suspend fun pushWatchesEveryGroup(): Boolean {
        val groups = getGroups().first()
        val silent = settings.groupSilent.first()
        val quiet = settings.groupMutedMembers.first() + settings.groupHiddenMembers.first()
        return pushWatchesAllGroups(groups.map { it.groupId }, silent, quiet)
    }

    /** The members hidden in [groupId] (their addresses), as the thread leaves them out. */
    private fun hiddenMembersIn(groupId: String): Flow<Set<String>> = settings.groupHiddenMembers.map { entries ->
        val prefix = "$groupId|"
        entries.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSet()
    }.distinctUntilChanged()

    /** Marks a group's thread as read - backs the Group Chats tab's unread badge. Call when its thread screen opens.
     *  Up to the newest incoming message by block time, not the phone's clock; never backward; from
     *  now only with nothing stored (iOS 46bde0ad `markGroupAsRead`, audit 2026-12-01-3 C2). Late
     *  arrivals held for it go too. */
    suspend fun markGroupRead(groupId: String, walletAddress: String = walletManager.getAddress()) {
        val previous = database.groupDao().getGroup(groupId, walletAddress)?.lastReadAt
        val newest = database.groupDao().newestIncomingBlockTime(groupId, walletAddress)
        val marker = GroupLateUnread.readMarker(previous, newest, System.currentTimeMillis())
        database.groupDao().markGroupRead(groupId, walletAddress, marker)
        updateLateUnread(walletAddress) { it - groupId }
        unreadReactions.read(walletAddress, com.kachat.app.services.UnreadReactions.Place.group(groupId))
    }

    /** Counts a member's reaction as unread when it's on a message of yours (iOS 5455cd09 `countReaction`). */
    private suspend fun countReaction(owner: String, groupId: String, target: String, reactor: String, txId: String, at: Long, isAdded: Boolean) {
        if (reactor == owner || !unreadReactions.isNew(owner, txId, at)) return
        val message = database.groupDao().getMessage(target, owner)?.takeIf { it.groupId == groupId } ?: return
        if (!message.isOutgoing && message.senderAddress != owner) return
        unreadReactions.note(
            owner, com.kachat.app.services.UnreadReactions.Place.group(groupId), target, reactor, txId, at,
            isAdded = isAdded, isOnScreen = notificationHelper.isViewingGroup(groupId),
        )
    }

    /** Forces a group back to "unread" - clears lastReadAt, the same state as never opened. */
    suspend fun markGroupUnread(groupId: String) {
        val walletAddress = walletManager.getAddress()
        database.groupDao().markGroupUnread(groupId, walletAddress)
        updateLateUnread(walletAddress) { it - groupId }
    }

    // Late arrivals under a group's read marker, per wallet (iOS 46bde0ad `groupLateUnread`,
    // audit 2026-12-01-3 C2): wallet -> group -> txIds, kept in [GroupLateUnread.PREFS].
    private val lateUnreadPrefs by lazy { context.getSharedPreferences(GroupLateUnread.PREFS, Context.MODE_PRIVATE) }
    private val lateUnread = MutableStateFlow<Map<String, Map<String, Set<String>>>>(emptyMap())
    private val lateUnreadLock = Any()
    private val lateUnreadType = object : TypeToken<Map<String, List<String>>>() {}.type

    private fun lateUnreadOf(walletAddress: String): Map<String, Set<String>> = synchronized(lateUnreadLock) {
        lateUnread.value[walletAddress]?.let { return@synchronized it }
        val json = lateUnreadPrefs.getString(walletAddress, null)
        val loaded: Map<String, Set<String>> = if (json == null) emptyMap() else runCatching {
            gson.fromJson<Map<String, List<String>>>(json, lateUnreadType)
                ?.mapValues { it.value.toSet() }.orEmpty()
        }.getOrDefault(emptyMap())
        lateUnread.value = lateUnread.value + (walletAddress to loaded)
        loaded
    }

    private fun updateLateUnread(walletAddress: String, change: (Map<String, Set<String>>) -> Map<String, Set<String>>) = synchronized(lateUnreadLock) {
        val current = lateUnreadOf(walletAddress)
        val next = change(current).filterValues { it.isNotEmpty() }
        if (next == current) return@synchronized
        lateUnread.value = lateUnread.value + (walletAddress to next)
        val edit = lateUnreadPrefs.edit()
        if (next.isEmpty()) edit.remove(walletAddress) else edit.putString(walletAddress, gson.toJson(next.mapValues { it.value.toList() }))
        edit.apply()
    }

    /** [groupId]'s late arrivals for [walletAddress], as they change. */
    private fun lateUnreadFor(walletAddress: String, groupId: String): Flow<Set<String>> = kotlinx.coroutines.flow.flow {
        lateUnreadOf(walletAddress)
        emitAll(lateUnread.map { it[walletAddress]?.get(groupId).orEmpty() })
    }.distinctUntilChanged()

    /** Notes a just-stored incoming message as late (iOS 46bde0ad `noteLateUnreadIfNeeded`,
     *  audit 2026-12-01-3 C2): see [GroupLateUnread.isLate]. */
    private suspend fun noteLateUnreadIfNeeded(walletAddress: String, groupId: String, txId: String, blockTimestamp: Long) {
        val marker = database.groupDao().getGroup(groupId, walletAddress)?.lastReadAt
        val late = GroupLateUnread.isLate(
            blockTimeMs = blockTimestamp,
            markerMs = marker,
            isOutgoing = false,
            isViewing = notificationHelper.isViewingGroup(groupId),
            isBackfill = isBackfill(blockTimestamp, walletAddress),
        )
        if (late) updateLateUnread(walletAddress) { held -> held + (groupId to GroupLateUnread.added(held[groupId].orEmpty(), txId)) }
    }

    /** True whenever a wallet is signed in, regardless of group state - not just an account kept
     *  after Log Out (audit 2026-11-25 B6): signed out, the group stream and live poll stop
     *  instead of running with nothing to deliver to. */
    val hasActiveWallet: Flow<Boolean> = walletManager.signedInAddressFlow.map { it != null }

    /** The signed-in account's address, null while signed out - the live group poll keys its
     *  cursors to it. */
    val activeWalletAddress: Flow<String?> = walletManager.signedInAddressFlow

    /** "kaspa" or "kaspatest", read off the active wallet's own address - used to reconstruct a sender's address from a raw pubkey/script for the active network instead of assuming mainnet. */
    fun addressPrefix(): String = walletManager.getAddress().substringBefore(":")

    fun membersOf(group: GroupEntity): List<GroupMember> =
        try { gson.fromJson<List<GroupMember>>(group.membersJson, membersListType) ?: emptyList() } catch (e: Exception) { emptyList() }

    /** Best display name for a membership system line: live contact alias → Address Book name → roster snapshot name → short address. */
    private suspend fun groupMemberLabel(address: String, walletAddress: String, fallbackDisplayName: String?): String {
        com.kachat.app.models.KaChatBot.name(address)?.let { return it } // a bot's own name (iOS 7e0a520b)
        val alias = try { database.contactDao().getContact(address, walletAddress)?.alias?.trim() } catch (e: Exception) { null }
        if (!alias.isNullOrEmpty()) return alias
        // A name saved in the Address Book, right after the contact alias (iOS 9ba6c8c).
        com.kachat.app.services.AddressBookManager.nameFor(address)?.let { return it }
        val snap = fallbackDisplayName?.trim()
        if (!snap.isNullOrEmpty()) return snap
        return KaspaAddress.shortDisplay(address)
    }

    /** A member as a membership line stores them: the full address, which the thread swaps for
     *  their current name as it draws the line ([com.kachat.app.util.GroupSystemLine.display]), so
     *  a .kachat name or a contact name that lands later shows too. The short address saved
     *  before never updated (iOS 2026-11-24: "joined the group is showing my address not the
     *  domain"). */
    private fun systemLineMember(address: String): String = address

    /** Best display name for a group member in a notification banner: live contact alias (most
     *  likely to be current/deliberate - may have been set/changed after this person was added to
     *  the group) > the group roster's `displayName` snapshot (set once, from whoever added them,
     *  at add-time) > a shortened address as a last resort - the same chain the chat cards and
     *  the group thread's sender labels resolve with, so a banner never regresses to a raw
     *  address for someone the UI names. */
    private suspend fun groupSenderLabel(senderAddress: String, walletAddress: String, group: GroupEntity): String {
        com.kachat.app.models.KaChatBot.name(senderAddress)?.let { return it } // a bot's own name (iOS 7e0a520b)
        val alias = try { database.contactDao().getContact(senderAddress, walletAddress)?.alias?.trim() } catch (e: Exception) { null }
        if (!alias.isNullOrEmpty()) return alias
        val snap = membersOf(group).firstOrNull { it.address == senderAddress }?.displayName?.trim()
        if (!snap.isNullOrEmpty()) return snap
        return KaspaAddress.shortDisplay(senderAddress)
    }

    /** A message that @'s you (`@<your address>`, the group wire format): a row in Profile's bell
     *  (iOS d089011f `recordMentionIfAny`), whatever the group's notification setting. Not your
     *  own, not from a member you muted or hid; history from before you joined never gets here
     *  (the caller's floors). The preview names mentions as the group does. */
    private suspend fun recordMentionIfAny(
        group: GroupEntity, senderAddress: String, walletAddress: String, plaintext: String, txId: String, blockTimestamp: Long,
    ) {
        if (senderAddress == walletAddress || walletAddress.isEmpty()) return
        val unwrapped = MessageReply.parseOrNull(plaintext)?.text ?: plaintext
        if (!unwrapped.contains("@$walletAddress")) return
        if (isQuietGroupMember(group.groupId, senderAddress)) return
        val preview = com.kachat.app.util.UsernameMention.mentionsAsNames(MessageReply.previewText(plaintext)) { address ->
            groupSenderLabel(address, walletAddress, group)
        }
        notificationCenter.recordMention(
            sender = groupSenderLabel(senderAddress, walletAddress, group), place = group.name, preview = preview,
            txId = txId, blockTimeMs = blockTimestamp, target = "group:${group.groupId}",
        )
    }

    /** Insert an iMessage-style membership line into the group thread, stored as a negative-epoch
     *  plaintext row keyed on the reserved [GROUP_SYSTEM_SENDER] so the UI renders it centered.
     *  Stamped when it arrives, not when the change was mined, so each line shows for its full
     *  [GROUP_SYSTEM_MESSAGE_LIFETIME_MS] however late it got here (iOS insertGroupSystemLine).
     *  [stableKey] makes the row's id deterministic, so re-processing the same control can't
     *  insert a second line; without one the id comes from the clock. */
    private suspend fun insertGroupSystemMessage(
        groupId: String, walletAddress: String, text: String, stableKey: String? = null, at: Long = System.currentTimeMillis()
    ) {
        val txId = stableKey?.let { "sys_${groupId.take(8)}_$it" } ?: "sys_${groupId.take(8)}_${at}_${text.hashCode()}"
        database.groupDao().insertMessage(
            GroupMessageEntity(
                txId = txId, walletAddress = walletAddress, groupId = groupId,
                senderAddress = GROUP_SYSTEM_SENDER, senderIdHex = "", epoch = -1L,
                msgIdHex = "", contentEncryptedHex = text.toByteArray(Charsets.UTF_8).toHexString(),
                blockTimestamp = at, isOutgoing = false, deliveryStatus = "sent"
            )
        )
    }

    /** Emit "X was invited" / "Y was removed" lines for a roster change (old → new), for both the
     *  admin who made the change and any member who receives the rotated root, and record who that
     *  leaves waiting on their invite (iOS insertMembershipSystemMessages). */
    private suspend fun emitMembershipSystemMessages(
        groupId: String, walletAddress: String, oldMembers: List<GroupMember>, newMembers: List<GroupMember>
    ) {
        val oldAddrs = oldMembers.map { it.address }.toSet()
        val newAddrs = newMembers.map { it.address }.toSet()
        var t = System.currentTimeMillis()
        for (m in newMembers) if (m.address !in oldAddrs) {
            setMemberStatus(GroupMemberStatus.INVITED, m.address, groupId, walletAddress)
            insertGroupSystemMessage(groupId, walletAddress, "${systemLineMember(m.address)} was invited to the group chat", at = t++)
        }
        for (m in oldMembers) if (m.address !in newAddrs) {
            setMemberStatus(null, m.address, groupId, walletAddress)
            insertGroupSystemMessage(groupId, walletAddress, "${systemLineMember(m.address)} was removed from the group chat", at = t++)
        }
    }

    /** Deletes expired system lines for one group, so they do not accumulate in the database. */
    suspend fun pruneExpiredSystemMessages(groupId: String) {
        val walletAddress = walletManager.getAddress()
        if (walletAddress.isEmpty()) return
        val now = System.currentTimeMillis()
        val cutoff = now - GROUP_SYSTEM_MESSAGE_LIFETIME_MS
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: return
        val groupIdBytes = runCatching { groupId.hexToByteArray() }.getOrNull() ?: return
        database.groupDao().getMessagesOnce(groupId, walletAddress)
            .filter { it.blockTimestamp < cutoff }
            .forEach { entity ->
                val decoded = decryptCached(entity, bag, groupIdBytes) ?: return@forEach
                if (decoded.isSystemMessage()) {
                    database.groupDao().deleteMessage(entity.txId, walletAddress)
                }
            }
    }

    /**
     * Decrypted messages for a group, oldest first - decryption happens here, on read, from stored
     * ciphertext.
     *
     * The live query is only the thread's (txId, deliveryStatus) list, which Room re-runs on any
     * write to `group_messages`; an unchanged list (another group's write) stops there. Full rows
     * are read and decrypted only for txIds this collection hasn't decoded yet, so a new message
     * costs one row and one decrypt, not a re-read and re-map of the whole history, and a thread
     * past the shared cache's size no longer re-decrypts everything on each write (audit
     * 2026-11-25 S9; iOS keeps the decrypted history in memory the same way).
     */
    fun getMessages(groupId: String): Flow<List<GroupMessage>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList()) else threadMessages(groupId, address)
        }
    }

    private fun threadMessages(groupId: String, address: String): Flow<List<GroupMessage>> = kotlinx.coroutines.flow.flow {
        // Per collection: rows are immutable once stored except deliveryStatus, which the key
        // list carries.
        val decoded = HashMap<String, GroupMessage>()
        val groupIdBytes = runCatching { groupId.hexToByteArray() }.getOrNull()
        database.groupDao().getMessageKeys(groupId, address).distinctUntilChanged().collect { keys ->
            val bag = groupSecretStore.loadBag(address, groupId)
            if (bag == null || groupIdBytes == null) {
                emit(emptyList())
                return@collect
            }
            val missing = keys.filter { it.txId !in decoded }.map { it.txId }
            // Under SQLite's 999 bound parameters.
            for (chunk in missing.chunked(500)) {
                for (entity in database.groupDao().getMessagesByTxIds(address, chunk)) {
                    if (entity.groupId != groupId) continue
                    decryptCached(entity, bag, groupIdBytes)?.let { decoded[entity.txId] = it }
                }
            }
            // Deleted rows (a local delete, a delivered send's placeholder) leave the map too.
            if (missing.isNotEmpty() || decoded.size > keys.size) {
                val present = keys.mapTo(HashSet(keys.size)) { it.txId }
                decoded.keys.retainAll(present)
            }
            val messages = keys.mapNotNull { key ->
                val message = decoded[key.txId] ?: return@mapNotNull null
                if (message.deliveryStatus == key.deliveryStatus) message
                else message.copy(deliveryStatus = key.deliveryStatus).also { decoded[key.txId] = it }
            }
            // A row an older build stored before it knew the type: never a bubble.
            emit(messages.filterNot { GroupMemberStatus.isHiddenEnvelope(it.content) })
        }
    }
        // Room delivers on its own executor, but the work above ran wherever the collector lives -
        // the main thread for a StateFlow in a ViewModel - and dropped frames.
        .flowOn(Dispatchers.Default)

    /**
     * The words of every message in your groups, for the Chats search (iOS 0cfb9cd4 `searchableMessages`): members you've
     * hidden left out, an edited message with its newest words, @mentions as names. Photos and voice notes have no words:
     * never loaded, let alone decrypted (audit 2026-12-26 M5).
     */
    suspend fun searchableMessages(): List<com.kachat.app.services.SearchableMessage> = withContext(Dispatchers.Default) {
        val owner = runCatching { walletManager.getAddress() }.getOrNull()
        if (owner.isNullOrEmpty()) return@withContext emptyList()
        val aliases = database.contactDao().getContacts(owner).first().associate { it.id to it.alias.orEmpty() }
        val edits = database.messageEditDao().getAllEditsOnce(owner).filter { it.groupId != null && it.deliveryStatus != "failed" }.associate { it.targetTxId to it.text }
        val result = ArrayList<com.kachat.app.services.SearchableMessage>()
        for (group in database.groupDao().getGroupsOnce(owner)) {
            val groupId = group.groupId
            val bag = groupSecretStore.loadBag(owner, groupId) ?: continue
            val groupIdBytes = runCatching { groupId.hexToByteArray() }.getOrNull() ?: continue
            val hidden = hiddenMembersIn(groupId).first()
            val members = membersOf(group)
            // two hex characters for every byte
            val rows = database.groupDao().getMessagesUpTo(groupId, owner, com.kachat.app.services.MessageSearch.MAX_STORED_BYTES * 2)
            for (row in rows) {
                kotlinx.coroutines.yield()
                if (row.senderAddress == GROUP_SYSTEM_SENDER || (row.senderAddress != null && row.senderAddress in hidden)) continue
                val message = decryptEntity(row, bag, groupIdBytes)?.content ?: continue
                if (GroupMemberStatus.isHiddenEnvelope(message)) continue
                val content = edits[row.txId]?.let { com.kachat.app.util.MessageEdit.apply(it, message) } ?: message
                val words = com.kachat.app.services.SearchableMessage.words(content) ?: continue
                result += com.kachat.app.services.SearchableMessage(
                    place = com.kachat.app.services.MessagePlace.Group(groupId), txId = row.txId, senderAddress = row.senderAddress,
                    isOutgoing = row.isOutgoing, dateMs = row.blockTimestamp,
                    text = com.kachat.app.ui.screens.GroupMentionCodec.decodeForDisplay(words, members) { member ->
                        aliases.liveNameFor(member)
                            ?: members.firstOrNull { it.address == member }?.displayName?.takeIf { it.isNotBlank() }
                            ?: KaspaAddress.shortDisplay(member)
                    },
                )
            }
        }
        if (runCatching { walletManager.getAddress() }.getOrNull() == owner) result else emptyList()
    }

    /**
     * Just what the Group Chats list row needs: the newest message and an unread count.
     *
     * This exists because the list used to subscribe to [getMessages] per group, which decrypts
     * every message in every group on every database emission - during a sync, continuously, on
     * the main thread. The count comes straight from SQL (`isOutgoing`/`blockTimestamp` are
     * plaintext columns) and only the single preview message is ever decrypted.
     */
    data class GroupSummary(val latestMessage: GroupMessage?, val unreadCount: Int)

    /** When something last happened in [group]: its newest stored message, else when it was made or
     *  joined. The push registration puts the liveliest groups first (iOS 345a03c3, audit
     *  2026-12-03 M14). */
    suspend fun latestActivityAt(group: GroupEntity): Long =
        database.groupDao().getLatestMessage(group.groupId, group.walletAddress).first()?.blockTimestamp ?: group.createdAt

    fun getGroupSummary(groupId: String, lastReadAt: Long?, isAdmin: Boolean): Flow<GroupSummary> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) {
                flowOf(GroupSummary(null, 0))
            } else {
                combine(
                    database.groupDao().getLatestMessage(groupId, address),
                    database.groupDao().countUnread(groupId, address, lastReadAt),
                    // A hidden member's messages aren't in the thread, so they aren't unread
                    // either: the badge counted mail you could never see to clear (iOS 8cb4c88e,
                    // audit 2026-11-24 notifications). Hiding or unhiding redoes the count.
                    hiddenMembersIn(groupId),
                    // Late arrivals under the read marker count too (iOS 46bde0ad, audit
                    // 2026-12-01-3 C2).
                    // and reactions to your messages, not looked at yet (iOS 5455cd09)
                    combine(lateUnreadFor(address, groupId), unreadReactions.changesOf(address)) { late, _ -> late },
                ) { latest, unread, hidden, late ->
                    val decrypted = latest?.let {
                        val bag = groupSecretStore.loadBag(address, groupId)
                        if (bag == null) null else decryptCached(it, bag, groupId.hexToByteArray())
                    }?.takeUnless { GroupMemberStatus.isHiddenEnvelope(it.content) }
                    // The late ones still stored, incoming, under the marker (newer ones are in
                    // `unread` already), not a hidden member's.
                    val lateRows: List<GroupMessageEntity> = if (late.isEmpty() || lastReadAt == null) emptyList() else
                        database.groupDao().getMessagesByTxIds(address, late.take(999)).filter {
                            it.groupId == groupId && !it.isOutgoing && it.blockTimestamp <= lastReadAt &&
                                (it.senderAddress == null || it.senderAddress !in hidden)
                        }
                    // A long voice note's or multi-part photo's parts count once (iOS 7c5c22e3
                    // `unreadUnits`): read the unread rows only when there are several.
                    val units = when {
                        lateRows.isNotEmpty() -> groupUnreadUnits(groupId, address, lastReadAt, hidden, extra = lateRows) ?: (unread + lateRows.size)
                        hidden.isNotEmpty() && unread > 0 -> groupUnreadUnits(groupId, address, lastReadAt, hidden) ?: unread
                        unread > 1 -> groupUnreadUnits(groupId, address, lastReadAt) ?: unread
                        else -> unread
                    }
                    // A group never opened and not created by us counts as at least 1, covering
                    // "added to a new group, no messages yet".
                    val count = if (lastReadAt == null && !isAdmin) maxOf(units, 1) else units
                    GroupSummary(decrypted, count + unreadReactions.count(address, com.kachat.app.services.UnreadReactions.Place.group(groupId), leavingOut = hidden))
                }.flowOn(Dispatchers.Default)
            }
        }
    }

    /** The group's unread messages as units, a note's parts counted once, [hidden] members'
     *  left out; null when they can't be read (no secrets on this device), and the plain count
     *  stands - with hidden members, the rows not theirs. [extra]: late arrivals under the marker
     *  (audit 2026-12-01-3 C2), counted with the rest. */
    private suspend fun groupUnreadUnits(
        groupId: String, walletAddress: String, lastReadAt: Long?, hidden: Set<String> = emptySet(),
        extra: List<GroupMessageEntity> = emptyList(),
    ): Int? {
        val newer = database.groupDao().getUnreadOnce(groupId, walletAddress, lastReadAt)
            .filter { it.senderAddress == null || it.senderAddress !in hidden }
        val rows = if (extra.isEmpty()) newer else (extra + newer).distinctBy { it.txId }.sortedBy { it.blockTimestamp }
        val plain = rows.size.takeIf { hidden.isNotEmpty() || extra.isNotEmpty() }
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: return plain
        val groupIdBytes = runCatching { groupId.hexToByteArray() }.getOrNull() ?: return plain
        return com.kachat.app.util.VoicePartGrouping.unreadUnits(rows, groupPartAccessors { decryptCached(it, bag, groupIdBytes)?.content })
    }

    /**
     * [decryptEntity] memoised by wallet and txId. A thread re-emits in full on every insert, so
     * without this an open group re-ran ChaCha over its entire history for each arriving message.
     * The same transaction is a row under each account on this device that holds the group, with
     * its own sender and direction, so the key carries the wallet and the plaintext columns are
     * always taken from the row ([withRowState]): keyed by txId alone, a message showed after an
     * account switch as the other account's (outgoing, or the wrong sender). Bounded, evicting
     * oldest-first; a media part's large content isn't kept ([GROUP_DECRYPT_CACHE_MAX_CONTENT]).
     */
    private val decryptedCache = object : LinkedHashMap<String, GroupMessage>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, GroupMessage>?): Boolean = size > GROUP_DECRYPT_CACHE_MAX_ENTRIES
    }

    private fun decryptCached(entity: GroupMessageEntity, bag: GroupBag, groupIdBytes: ByteArray): GroupMessage? {
        val key = groupDecryptCacheKey(entity.walletAddress, entity.txId)
        synchronized(decryptedCache) { decryptedCache[key] }?.let { cached -> return cached.withRowState(entity) }
        val decrypted = decryptEntity(entity, bag, groupIdBytes) ?: return null
        if (decrypted.content.length <= GROUP_DECRYPT_CACHE_MAX_CONTENT) {
            synchronized(decryptedCache) { decryptedCache[key] = decrypted }
        }
        return decrypted
    }

    /** The message a reply quotes, as this group's store holds it (iOS 1c54aa68 `loadStoredOriginal`,
     *  audit 2026-12-10-3 M2): the quote's sender and text come from here, never from the reply's
     *  envelope. Null when it isn't held: the quote then names nobody. */
    suspend fun storedOriginal(groupId: String, txId: String): GroupMessage? = withContext(Dispatchers.IO) {
        if (txId.isEmpty() || txId.startsWith("pending_")) return@withContext null
        val walletAddress = walletManager.getActiveAccount()?.address ?: return@withContext null
        val row = database.groupDao().getMessage(txId, walletAddress)?.takeIf { it.groupId == groupId } ?: return@withContext null
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: return@withContext null
        val groupIdBytes = runCatching { groupId.hexToByteArray() }.getOrNull() ?: return@withContext null
        decryptCached(row, bag, groupIdBytes)?.withRowState(row)?.takeUnless { GroupMemberStatus.isHiddenEnvelope(it.content) }
    }

    fun getReactions(groupId: String): Flow<List<ReactionEntity>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList())
            else database.reactionDao().getReactionsForGroup(groupId, address)
        }
    }

    /** The newest edit per message in this group - see [com.kachat.app.util.MessageEdit]. */
    fun getEdits(groupId: String): Flow<List<com.kachat.app.models.MessageEditEntity>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyList())
            else database.messageEditDao().getEditsForGroup(groupId, address)
                .combine(com.kachat.app.services.OutgoingEdits.shared.state) { rows, going ->
                    rows.mapNotNull { com.kachat.app.services.OutgoingEdits.asRead(it, going) }
                }
        }
    }

    /**
     * The newest edit's text of each of these messages (the groups' last messages), by txid: the
     * Chats list previews an edited message with its newest text, as the thread shows it (iOS
     * 961fc05a `GroupChatRow.previewText`).
     */
    fun lastMessageEditTexts(targetTxIds: List<String>): Flow<Map<String, String>> {
        if (targetTxIds.isEmpty()) return flowOf(emptyMap())
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptyMap())
            else database.messageEditDao().getGroupEditsForTargets(targetTxIds.take(900), address)
                .combine(com.kachat.app.services.OutgoingEdits.shared.state) { rows, going ->
                    rows.mapNotNull { com.kachat.app.services.OutgoingEdits.asRead(it, going) }.associate { it.targetTxId to it.text }
                }
        }
    }

    private fun decryptEntity(entity: GroupMessageEntity, bag: GroupBag, groupIdBytes: ByteArray): GroupMessage? {
        // Imported-from-backup rows carry decrypted plaintext (hex of UTF-8) under a negative
        // epoch sentinel — no group key or ciphertext involved. Preserves message history that
        // the indexer may have pruned.
        if (entity.epoch < 0) {
            val plaintext = try { String(entity.contentEncryptedHex.hexToByteArray(), Charsets.UTF_8) } catch (e: Exception) { return null }
            return GroupMessage(
                txId = entity.txId, groupId = entity.groupId, senderAddress = entity.senderAddress, senderIdHex = entity.senderIdHex,
                content = plaintext, blockTimestamp = entity.blockTimestamp, isOutgoing = entity.isOutgoing, deliveryStatus = entity.deliveryStatus
            )
        }
        val root = groupRootEpochFor(entity.epoch, bag, groupIdBytes) ?: return null
        val senderId = try { entity.senderIdHex.hexToByteArray() } catch (e: Exception) { return null }
        val msgId = try { entity.msgIdHex.hexToByteArray() } catch (e: Exception) { return null }
        val ciphertext = try { entity.contentEncryptedHex.hexToByteArray() } catch (e: Exception) { return null }
        val plaintext = openGroupMessage(ciphertext, listOf(root), bag, groupIdBytes, entity.epoch, senderId, msgId) ?: return null
        return GroupMessage(
            txId = entity.txId, groupId = entity.groupId, senderAddress = entity.senderAddress, senderIdHex = entity.senderIdHex,
            content = plaintext, blockTimestamp = entity.blockTimestamp, isOutgoing = entity.isOutgoing, deliveryStatus = entity.deliveryStatus
        )
    }

    /**
     * Admins can derive any past epoch's root on demand (they hold groupSeed); everyone else
     * relies on [GroupBag.previousRoots], the archive of roots this device has already held.
     *
     * That archive is new. This used to stop at the current epoch for non-admins, described as
     * the protocol's forward-secrecy boundary - but the app keeps the CIPHERTEXT on disk forever
     * and renders it in the thread, so discarding the key bought no secrecy at all. It only made
     * a member's own history unreadable to them the moment anyone was added to the group.
     */
    private fun groupRootEpochFor(epoch: Long, bag: GroupBag, groupIdBytes: ByteArray, seedDerives: Boolean = true): ByteArray? {
        if (epoch == bag.currentEpoch) return bag.groupRootEpoch.hexToByteArray()
        bag.previousRoots?.get(epoch)?.let { return it.hexToByteArray() }
        if (!seedDerives) return null
        val seedHex = bag.groupSeed ?: return null
        return GroupCipher.deriveGroupRootEpoch(seedHex.hexToByteArray(), groupIdBytes, epoch)
    }

    /**
     * A quantum-safe epoch's root is never the seed's (iOS 953af3a1 `isQuantumSafeEpoch`, audit 2026-12-21 L-Groups): on the
     * admin's other devices the seed's key for one decrypted wrong and was never tried again. Such an epoch, or one above the
     * current one of a quantum-safe group, has no root until its own comes.
     */
    private fun isQuantumSafeEpoch(epoch: Long, bag: GroupBag, groupId: String, walletAddress: String): Boolean {
        if (bag.groupSeed == null || walletAddress.isEmpty()) return false
        if (QuantumSafeGroupEpochs.contains(groupId, epoch, walletAddress)) return true
        return epoch > bag.currentEpoch && QuantumSafeGroupEpochs.contains(groupId, bag.currentEpoch, walletAddress)
    }

    private companion object QuantumSafeGroupTiming {
        const val QUANTUM_SAFE_UPGRADE_RETRY_MS = 6 * 3_600_000L
    }

    // -------------------------------------------------------------------------
    // Quantum-safe groups (iOS GroupChatService, QUANTUM_SAFE_CHATS.md section 9)
    // -------------------------------------------------------------------------

    /** Whether the group's current keys went out the quantum-safe way. */
    fun isQuantumSafe(groupId: String, walletAddress: String = runCatching { walletManager.getAddress() }.getOrDefault("")): Boolean {
        if (walletAddress.isEmpty()) return false
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: return false
        return QuantumSafeGroupEpochs.contains(groupId, bag.currentEpoch, walletAddress)
    }

    /**
     * Whether a new epoch for [members] (the admin may be among them) goes out the quantum-safe way: each has a published
     * key. [refusing]: the group is quantum-safe already, so one without a key (or who couldn't be checked) is refused with
     * their name, never let in today's way (owner, 2026-12-19). False when this account can't seal (sending off, no words).
     */
    private suspend fun quantumSafeEpochDecision(members: List<String>, refusing: Boolean): Boolean {
        val keys = if (com.kachat.app.services.quantumsafe.QuantumSafe.sends && !com.kachat.app.services.WalletOnly.isOn) {
            kotlinx.coroutines.withContext(Dispatchers.Default) { com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager) }
        } else null
        if (keys == null) {
            if (refusing) throw IllegalStateException(context.getString(com.kachat.app.R.string.qs56_group_cant_seal))
            return false
        }
        val missing = ArrayList<String>()
        val unchecked = ArrayList<String>()
        for (address in members.map { it.lowercase() }.toSet()) {
            if (address == keys.account) continue
            when (quantumSafeKeys.lookup(address)) {
                is com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Key -> Unit
                com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.None -> missing += address
                com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Unknown -> unchecked += address
            }
        }
        if (missing.isEmpty() && unchecked.isEmpty()) return true
        if (!refusing) return false
        val wallet = keys.account
        missing.firstOrNull()?.let {
            throw IllegalStateException(context.getString(com.kachat.app.R.string.qs56_group_member_needs_update, groupMemberLabel(it, wallet, null)))
        }
        throw IllegalStateException(context.getString(com.kachat.app.R.string.qs56_group_member_unchecked, groupMemberLabel(unchecked[0], wallet, null)))
    }

    /** Whether a group made now with these members would be quantum-safe: sending on and every member's key already pinned here. */
    fun newGroupWouldBeQuantumSafe(members: List<String>): Boolean =
        com.kachat.app.services.quantumsafe.QuantumSafe.sends && members.isNotEmpty() && members.all { quantumSafeKeys.pinned(it) != null }

    /**
     * A quantum-safe group's control message: to someone else, a box to their published key (only their words open it);
     * to this account, sealed with its own key from its words, for its other devices and a restore.
     */
    private suspend fun quantumSafeControlSeal(json: ByteArray, recipientXOnlyPub: ByteArray, account: String): ByteArray {
        val keys = kotlinx.coroutines.withContext(Dispatchers.Default) { com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager) }
        if (keys == null || keys.account != account.lowercase()) throw IllegalStateException(context.getString(com.kachat.app.R.string.qs56_group_cant_seal))
        val xOnly = if (recipientXOnlyPub.size == 33) recipientXOnlyPub.copyOfRange(1, 33) else recipientXOnlyPub
        val recipient = KaspaAddress.encode(account.substringBefore(':'), 0, xOnly).lowercase()
        if (recipient == keys.account) return com.kachat.app.services.quantumsafe.QuantumSafeCipher.sealSelf(json, keys.selfKey)
        val record = (quantumSafeKeys.lookup(recipient) as? com.kachat.app.services.quantumsafe.QuantumSafeKeyService.Lookup.Key)?.record
            ?: throw IllegalStateException(context.getString(com.kachat.app.R.string.qs56_group_member_unchecked, groupMemberLabel(recipient, keys.account, null)))
        val (ciphertext, ssX) = com.kachat.app.services.quantumsafe.QuantumSafeKEM.encapsulate(record.kemPublicKey)
        return com.kachat.app.services.quantumsafe.QuantumSafeCipher.sealBox(json, record.kid, ciphertext, ssX, recipient)
    }

    /** The line where a group's messages start being quantum-safe (stored English, shown translated: [GroupSystemLine]). */
    private suspend fun noteGroupTurnedQuantumSafe(groupId: String, walletAddress: String, epoch: Long) {
        insertGroupSystemMessage(groupId, walletAddress, GroupSystemLine.QUANTUM_SAFE_LINE, stableKey = "pq_$epoch")
    }

    /** When each group's upgrade was last tried, so one that fails isn't paid for again every pass. */
    private val quantumSafeUpgradeTriedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val isUpgradingGroups = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * The admin's groups that aren't quantum-safe yet become so by themselves (owner, 2026-12-19) once every member has a
     * published key: a new epoch with a root from the words ([quantumSafeRoot]), each member's copy in a box, about 0.005 KAS
     * a member. Only while K is open, never beside a change being sent or keys still owed (iOS `upgradeGroupsToQuantumSafeIfReady`).
     */
    suspend fun upgradeGroupsToQuantumSafeIfReady(walletAddress: String) {
        if (!com.kachat.app.services.quantumsafe.QuantumSafe.sends || com.kachat.app.services.WalletOnly.isOn) return
        if (!com.kachat.app.util.AppActiveGate.isActive) return
        if (!isUpgradingGroups.compareAndSet(false, true)) return
        try {
            if (kotlinx.coroutines.withContext(Dispatchers.Default) { com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager) } == null) return
            val now = System.currentTimeMillis()
            for (group in database.groupDao().getGroupsOnce(walletAddress).filter { it.isAdmin }) {
                if (!signedInAs(walletAddress) || !com.kachat.app.util.AppActiveGate.isActive) return
                if (isQuantumSafe(group.groupId, walletAddress) || group.groupId in memberChangesInFlight) continue
                if (groupSecretStore.loadRootOwed(walletAddress)[group.groupId].orEmpty().isNotEmpty()) continue
                val triedAt = quantumSafeUpgradeTriedAt[group.groupId]
                if (triedAt != null && now - triedAt < QUANTUM_SAFE_UPGRADE_RETRY_MS) continue
                val ready = runCatching { quantumSafeEpochDecision(membersOf(group).map { it.address }, refusing = false) }.getOrDefault(false)
                if (!ready || group.groupId in memberChangesInFlight || isQuantumSafe(group.groupId, walletAddress)) continue
                quantumSafeUpgradeTriedAt[group.groupId] = now
                try {
                    beginMemberChange(group.groupId)
                    try {
                        rotateEpoch(group.groupId, "rotate", requireQuantumSafe = true) { }
                    } finally {
                        memberChangesInFlight.remove(group.groupId)
                    }
                    Log.i("GroupRepository", "Group ${group.groupId.take(12)} is quantum-safe now")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.i("GroupRepository", "Group ${group.groupId.take(12)} not made quantum-safe yet: ${e.message}")
                }
            }
        } finally {
            isUpgradingGroups.set(false)
        }
    }

    // -------------------------------------------------------------------------
    // Group creation & membership
    // -------------------------------------------------------------------------

    /** [report] hears each step as it happens, so the screen can show the progress (iOS
     *  `GroupActionReport`, owner 2026-11-24): [com.kachat.app.models.GroupActionStep.SET_UP], each
     *  member's address, then [com.kachat.app.models.GroupActionStep.RECOVERY_COPY]. */
    suspend fun createGroup(
        name: String,
        members: List<ContactEntity>,
        report: com.kachat.app.models.GroupActionReport? = null,
    ): GroupEntity {
        report?.invoke(com.kachat.app.models.GroupActionStep.SET_UP, com.kachat.app.models.GroupActionPhase.Started)
        val walletAddress = walletManager.getAddress()
        val privateKey = walletManager.getPrivateKeyBytes()
        val adminXOnlyPub = Schnorr.publicKeyXOnly(privateKey)
        // quantum-safe from the start when everyone it's made with has a published key; otherwise today's way, until
        // they do (iOS `upgradeGroupsToQuantumSafeIfReady`)
        val quantumSafe = runCatching { quantumSafeEpochDecision(members.map { it.id }, refusing = false) }.getOrDefault(false)
        refuseIfAccountChanged(walletAddress)

        val groupSeed = GroupCipher.generateGroupSeed()
        val groupId = GroupCipher.deriveGroupId(groupSeed)
        // random in a quantum-safe group (see [rotateEpoch])
        val groupRootEpoch0 = if (quantumSafe) GroupCipher.generateGroupSeed() else GroupCipher.deriveGroupRootEpoch(groupSeed, groupId, 0)
        val blindingKey = GroupCipher.deriveBlindingKey(groupSeed, groupId)
        val deviceId = GroupCipher.generateDeviceId()

        val roster = mutableListOf(GroupMember(address = walletAddress, xOnlyPubKeyHex = adminXOnlyPub.toHexString(), isAdmin = true))
        for (contact in members) {
            val memberXOnlyPub = xOnlyPubKeyOrNull(contact.id) ?: continue
            roster.add(GroupMember(address = contact.id, xOnlyPubKeyHex = memberXOnlyPub.toHexString(), isAdmin = false, displayName = contact.alias))
        }

        val bag = GroupBag(
            groupId = groupId.toHexString(),
            groupSeed = groupSeed.toHexString(),
            groupRootEpoch = groupRootEpoch0.toHexString(),
            blindingKey = blindingKey.toHexString(),
            currentEpoch = 0,
            deviceId = deviceId.toHexString(),
            msgCounter = 0
        )
        groupSecretStore.saveBag(walletAddress, bag)
        if (quantumSafe) QuantumSafeGroupEpochs.note(groupId.toHexString(), 0, walletAddress)

        val entity = GroupEntity(
            groupId = groupId.toHexString(), walletAddress = walletAddress, name = name, adminAddress = walletAddress,
            adminXOnlyPubKeyHex = adminXOnlyPub.toHexString(), currentEpoch = 0, isAdmin = true, membersJson = gson.toJson(roster)
        )
        database.groupDao().upsertGroup(entity)
        for (member in roster) {
            if (!member.isAdmin) setMemberStatus(GroupMemberStatus.INVITED, member.address, groupId.toHexString(), walletAddress)
        }
        report?.invoke(com.kachat.app.models.GroupActionStep.SET_UP, com.kachat.app.models.GroupActionPhase.Finished)

        // Distribute gctl_root to each initial member directly - they must already be a 1:1
        // contact, i.e. their pubkey is resolvable from their address (every member is added
        // this way; there's no invite-link bootstrap path, see class doc). Best effort: one
        // member's send failing doesn't roll back group creation. Owed to every member before the
        // first send, each taken off as theirs goes: a kill midway leaves a trace, sent again on
        // the next catch-up (iOS 1c54aa68, audit 2026-12-10-5 M5).
        val invitees = roster.filter { !it.isAdmin }.map { it.address }
        setRootOwed(walletAddress, entity.groupId, invitees)
        memberChangesInFlight.add(entity.groupId)
        try {
            deliverOwedRoots(walletAddress, entity.groupId, invitees, report) { address ->
                sendRootControlMessage(entity, roster, bag, address, privateKey)
            }
        } finally {
            memberChangesInFlight.remove(entity.groupId)
        }
        // Self-addressed recovery copy so a seedless re-import finds this group. Best-effort;
        // the sync backfill retries if it fails here.
        report?.invoke(com.kachat.app.models.GroupActionStep.RECOVERY_COPY, com.kachat.app.models.GroupActionPhase.Started)
        try {
            sendSelfRootControlMessage(entity, roster, bag, privateKey)
            report?.invoke(com.kachat.app.models.GroupActionStep.RECOVERY_COPY, com.kachat.app.models.GroupActionPhase.Finished)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            report?.invoke(com.kachat.app.models.GroupActionStep.RECOVERY_COPY, com.kachat.app.models.GroupActionPhase.Failed(e))
        }

        return entity
    }

    /** Adds a member directly (requires an existing 1:1-resolvable address) - bumps the epoch and redistributes the new root to every member (old + new). */
    suspend fun addMember(contact: ContactEntity, groupId: String, report: com.kachat.app.models.GroupActionReport? = null) {
        val memberXOnlyPub = xOnlyPubKeyOrNull(contact.id) ?: throw IllegalArgumentException("Invalid address")
        // one membership change per group at a time, adds and removals alike (iOS 1c54aa68, audit 2026-12-10-5 L5)
        beginMemberChange(groupId)
        try {
            rotateEpoch(groupId, "add", report) { roster ->
                if (roster.none { it.address == contact.id }) {
                    // Creation's cap holds for adds too (iOS 47463893, audit 2026-12-17-2): a member's
                    // phone refuses a roster past its own limit.
                    if (roster.count { !it.isAdmin } >= MAX_GROUP_MEMBERS) {
                        throw IllegalStateException(context.getString(com.kachat.app.R.string.a56chats_group_member_cap))
                    }
                    roster.add(GroupMember(address = contact.id, xOnlyPubKeyHex = memberXOnlyPub.toHexString(), isAdmin = false, displayName = contact.alias))
                }
            }
        } finally {
            memberChangesInFlight.remove(groupId)
        }
    }

    /** Removes a member and rotates the epoch so the removed member can no longer decrypt future messages (the new root is only distributed to remaining members).
     *  One key rotation per group at a time: a call while another change is being sent throws, so
     *  the screen never says "removed" for one that didn't happen (iOS 1c54aa68, audit 2026-12-10-5 L5). */
    suspend fun removeMember(member: GroupMember, groupId: String) {
        beginMemberChange(groupId)
        try {
            rotateEpoch(groupId, "remove") { roster ->
                roster.removeAll { it.address == member.address }
            }
        } finally {
            memberChangesInFlight.remove(groupId)
        }
    }

    /** Groups with a membership change (creation's invites, an add, a removal, keys resent) being sent. */
    private val memberChangesInFlight: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** Claims the group for one membership change, or throws that another is being sent (iOS 1c54aa68 `beginMemberChange`). */
    private fun beginMemberChange(groupId: String) {
        if (!memberChangesInFlight.add(groupId)) {
            throw IllegalStateException(context.getString(com.kachat.app.R.string.a1c54_groups_change_in_flight))
        }
    }

    // ---- Removed from a group (iOS 38e3570e `groupRemovals`, MESSAGING.md "Removed from a group", audit 2026-12-28 M10) ----

    private val removalsRevision = MutableStateFlow(0)

    /** The admin took this account out: nothing sent there can be read any more. */
    fun isRemoved(group: GroupEntity): Boolean {
        val epoch = groupSecretStore.loadRemovals(group.walletAddress)[PendingGroupInvite.key(group.groupId, group.adminXOnlyPubKeyHex)]
        return epoch != null && epoch > group.currentEpoch
    }

    /** The groups this account was taken out of. */
    fun getRemovedGroups(): Flow<Set<String>> =
        combine(getGroups(), removalsRevision) { groups, _ -> groups.filter(::isRemoved).mapTo(HashSet()) { it.groupId } }
            .flowOn(Dispatchers.Default)

    private fun refuseIfRemoved(group: GroupEntity) {
        if (isRemoved(group)) throw IllegalStateException(context.getString(com.kachat.app.R.string.s561_removed_from_group))
    }

    private suspend fun applyRemoval(payload: GroupCipher.GroupRemovedPayload, walletAddress: String) {
        if (!payload.member.equals(walletAddress, ignoreCase = true) || !GroupCipher.verifyRemovedPayload(payload)) return
        val groupId = payload.groupId.lowercase()
        val key = PendingGroupInvite.key(groupId, payload.adminSigningPub)
        // only that group's own admin, or the one whose invite waits here
        val held = database.groupDao().getGroup(groupId, walletAddress)
            ?.takeIf { it.adminXOnlyPubKeyHex.equals(payload.adminSigningPub, ignoreCase = true) }
        if (held == null && groupSecretStore.loadInvites(walletAddress).none { it.id == key }) return
        if (!groupSecretStore.noteRemoval(walletAddress, key, payload.epoch)) return
        // an invite not answered yet goes: accepted, it was a group nobody reads (iOS e0b9b90f, audit 2027-01-02 M7)
        var inviteWent = false
        groupSecretStore.updateInvites(walletAddress) { invites ->
            invites.filterNot { it.id == key && it.rejected != true && it.latest.epoch < payload.epoch }.also { inviteWent = it.size < invites.size }
        }
        // invited again later, it's news again
        if (inviteWent) notificationHelper.forgetGroupInviteAnnouncement(key)
        if (held != null && payload.epoch > held.currentEpoch) {
            insertGroupSystemMessage(groupId, walletAddress, "You were removed from the group chat", stableKey = "removed_${payload.epoch}")
        }
        // off the push watch list, as a silenced group
        removalsRevision.update { it + 1 }
        inviteStateChanged()
    }

    /** Tells a removed member so, sealed as the group they were in was ([quantumSafe]): taking out the one member with no
     *  published key is what turns a group quantum-safe, and a box to them was refused, so they never heard. */
    private suspend fun sendRemovedControlMessage(groupId: String, epoch: Long, address: String, adminPrivateKey: ByteArray, quantumSafe: Boolean, owner: String) {
        val recipientXOnlyPub = xOnlyPubKeyOrNull(address) ?: throw IllegalArgumentException("Invalid address")
        val payload = GroupCipher.buildSignedRemovedPayload(
            groupId.hexToByteArray(), epoch, address, Schnorr.publicKeyXOnly(adminPrivateKey), adminPrivateKey)
        sendControlPayload(GroupCipher.removedPayloadToJson(payload), recipientXOnlyPub, adminPrivateKey, owner,
            groupId = groupId.takeIf { quantumSafe })
    }

    private val isSendingRemovals = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Tells whoever was taken out of a group and hasn't heard yet (iOS e0b9b90f `sendOwedRemovals`, audit 2027-01-02 L13).
     * [isCatchUp]: only with K open, and never ahead of the keys of a change that's still going out.
     */
    private suspend fun sendOwedRemovals(walletAddress: String, privateKey: ByteArray, isCatchUp: Boolean) {
        if (groupSecretStore.loadOwedRemovals(walletAddress).isEmpty() || !isSendingRemovals.compareAndSet(false, true)) return
        try {
            for (removal in groupSecretStore.loadOwedRemovals(walletAddress)) {
                if (!signedInAs(walletAddress)) return
                if (isCatchUp) {
                    if (!com.kachat.app.util.AppActiveGate.isActive) return
                    if (removal.groupId in memberChangesInFlight) continue
                }
                val group = database.groupDao().getGroup(removal.groupId, walletAddress)
                val isMoot = group != null && (!group.isAdmin || membersOf(group).any { it.address == removal.address })
                var settled = owedRemovalStep(isMoot, removal.at, System.currentTimeMillis()) == OwedRemovalStep.SETTLED
                if (!settled) {
                    try {
                        sendRemovedControlMessage(removal.groupId, removal.epoch, removal.address, privateKey, removal.quantumSafe, walletAddress)
                        settled = true
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("GroupRepository", "Removal notice not sent", e)
                        if (groupSendHitsEveryMember(e)) return
                        // one that may have gone isn't paid for again
                        settled = e is com.kachat.app.services.SendOutcomeUnknownException
                    }
                }
                if (!signedInAs(walletAddress)) return
                if (settled) groupSecretStore.updateOwedRemovals(walletAddress) { it - removal }
            }
        } finally {
            isSendingRemovals.set(false)
        }
    }

    // ---- Keys owed to members (iOS 1c54aa68 `groupRootOwed`, audit 2026-12-10-5 M5) ----

    /** Bumped when what's owed changes, so Group Info's "Not delivered" reads it again. */
    private val rootOwedRevision = MutableStateFlow(0)
    /** "wallet|group|member" -> until when a send with an unknown outcome holds its resend (it may still land). */
    private val owedRootHoldUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val isResendingOwedRoots = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The members of [groupId] who haven't got its current key yet, for Group Info. */
    fun undeliveredMembers(groupId: String): Flow<Set<String>> =
        walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) flowOf(emptySet())
            else rootOwedRevision.map { groupSecretStore.loadRootOwed(address)[groupId].orEmpty().toSet() }
        }

    private fun setRootOwed(walletAddress: String, groupId: String, members: List<String>) {
        if (groupSecretStore.setRootOwed(walletAddress, groupId, members)) rootOwedRevision.update { it + 1 }
    }

    private fun rootDelivered(walletAddress: String, groupId: String, member: String) {
        val owed = groupSecretStore.loadRootOwed(walletAddress)[groupId] ?: return
        if (member !in owed) return
        setRootOwed(walletAddress, groupId, owed - member)
    }

    /**
     * Sends each owed member their part in turn, taking them off the owed set as theirs goes. Stops
     * at an error every member would hit ([groupSendHitsEveryMember]), the rest still owed and
     * reported failed with it. [yields]: a background resend stops for a change the admin starts
     * meanwhile, and doesn't mark a member served by it (iOS 1c54aa68 `deliverOwedRoots`).
     */
    private suspend fun deliverOwedRoots(
        walletAddress: String, groupId: String, members: List<String>,
        report: com.kachat.app.models.GroupActionReport?,
        yields: (() -> Boolean)? = null,
        send: suspend (String) -> Unit,
    ): List<Exception> {
        val errors = ArrayList<Exception>()
        for ((index, member) in members.withIndex()) {
            if (yields?.invoke() == true) break
            report?.invoke(member, com.kachat.app.models.GroupActionPhase.Started)
            try {
                send(member)
                if (yields?.invoke() == true) break
                rootDelivered(walletAddress, groupId, member)
                report?.invoke(member, com.kachat.app.models.GroupActionPhase.Finished)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                errors += e
                report?.invoke(member, com.kachat.app.models.GroupActionPhase.Failed(e))
                // may still land: not paid for again for a while (iOS audit 2026-12-10-6 R5)
                if (e is com.kachat.app.services.SendOutcomeUnknownException) {
                    owedRootHoldUntil["$walletAddress|$groupId|${member.lowercase()}"] = System.currentTimeMillis() + OWED_ROOT_UNKNOWN_HOLD_MS
                }
                if (!groupSendHitsEveryMember(e)) continue
                for (rest in members.drop(index + 1)) {
                    errors += e
                    report?.invoke(rest, com.kachat.app.models.GroupActionPhase.Failed(e))
                }
                break
            }
        }
        return errors
    }

    /**
     * Sends the current key to every member still owed one, on the catch-up. Only while the app is
     * in front: never from a push wake, these are paid sends. A group with a change being sent is
     * left to it, and one the admin starts meanwhile stops this (iOS 1c54aa68 `resendOwedRoots`).
     */
    private suspend fun resendOwedRoots(walletAddress: String) {
        if (!notificationHelper.isAppInForeground || !signedInAs(walletAddress)) return
        val owedAll = groupSecretStore.loadRootOwed(walletAddress)
        if (owedAll.isEmpty() || !isResendingOwedRoots.compareAndSet(false, true)) return
        try {
            val privateKey = try { keyOf(walletAddress) } catch (e: Exception) { return }
            val now = System.currentTimeMillis()
            owedRootHoldUntil.entries.removeIf { it.value <= now }
            for ((groupId, owed) in owedAll) {
                if (!signedInAs(walletAddress) || !notificationHelper.isAppInForeground) return
                if (groupId in memberChangesInFlight) continue
                // not readable yet: kept for the next pass
                val group = database.groupDao().getGroup(groupId, walletAddress) ?: continue
                val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: continue
                if (!group.isAdmin) {
                    setRootOwed(walletAddress, groupId, emptyList())
                    continue
                }
                // someone removed since then isn't owed anything
                val roster = membersOf(group)
                val members = owed.filter { address -> address != walletAddress && roster.any { it.address == address } }
                setRootOwed(walletAddress, groupId, members)
                // one whose last send may still land waits out its hold
                val due = members.filter { owedRootHoldUntil["$walletAddress|$groupId|${it.lowercase()}"] == null }
                if (due.isEmpty()) continue
                val errors = deliverOwedRoots(
                    walletAddress, groupId, due, report = null,
                    yields = { groupId in memberChangesInFlight || !notificationHelper.isAppInForeground },
                ) { address -> sendRootControlMessage(group, roster, bag, address, privateKey) }
                if (errors.lastOrNull()?.let(::groupSendHitsEveryMember) == true) return
            }
        } finally {
            isResendingOwedRoots.set(false)
        }
    }

    /** What a group is called on this phone now, and whether [address] is still in it: some of a change may have worked. */
    suspend fun nameOf(groupId: String): String? = database.groupDao().getGroup(groupId, walletManager.getAddress())?.name

    suspend fun isMember(groupId: String, address: String): Boolean? =
        database.groupDao().getGroup(groupId, walletManager.getAddress())?.let { group -> membersOf(group).any { it.address.equals(address, ignoreCase = true) } }

    /**
     * Renames a group and redistributes the updated gctl_root to every member so they all see
     * the new name - unlike add/removeMember, this does NOT rotate the epoch (a name change isn't
     * a forward-secrecy event), so it re-signs and re-sends the root at the *current* epoch.
     * `completeJoin`'s replay guard only rejects a strictly older epoch than what's already
     * stored, so a same-epoch re-send like this is accepted and simply updates the locally-cached
     * name/roster. Mirrors iOS's `GroupChatService.renameGroup` exactly.
     */
    suspend fun renameGroup(groupId: String, newName: String) {
        val walletAddress = walletManager.getAddress()
        val entity = database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group.")
        if (!entity.isAdmin) throw IllegalStateException("Only the group admin can rename the group.")
        // The same name costs N+1 fees for nothing (iOS 1c54aa68, audit 2026-12-10-4 L5).
        if (newName.trim() == entity.name.trim()) return
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: throw IllegalStateException("Missing admin group secrets.")
        val privateKey = walletManager.getPrivateKeyBytes()
        val roster = membersOf(entity)

        // never beside a change that's sending keys: some phones would get the old name last (iOS 38e3570e, audit 2026-12-28)
        beginMemberChange(groupId)
        try {
        val updatedEntity = entity.copy(name = newName)
        database.groupDao().upsertGroup(updatedEntity)
        if (entity.name != newName) {
            insertGroupSystemMessage(groupId, walletAddress, "You changed the group name to \"$newName\"")
        }
        // Self-addressed root so the SAME account's OTHER devices pick up the new name.
        try { sendSelfRootControlMessage(updatedEntity, roster, bag, privateKey) } catch (e: Exception) {}

        // Owed to everyone until theirs goes, as a new key is: who couldn't be reached gets it later (iOS e0b9b90f, audit
        // 2027-01-02 L13).
        val recipients = roster.map { it.address }.filter { it != walletAddress }
        setRootOwed(walletAddress, groupId, recipients)
        val errors = deliverOwedRoots(walletAddress, groupId, recipients, report = null) { address ->
            sendRootControlMessage(updatedEntity, roster, bag, address, privateKey)
        }
        if (errors.isNotEmpty()) {
            throw IllegalStateException("Renamed, but ${errors.size} member(s) may not have received the update yet.")
        }
        } finally {
            memberChangesInFlight.remove(groupId)
        }
    }

    /** Re-broadcast the CURRENT root to every member (admin) - retries invites that failed to send,
     *  without rotating the epoch. Throws if any member still can't be reached. */
    suspend fun resendInvites(groupId: String) {
        val walletAddress = walletManager.getAddress()
        val entity = database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group.")
        if (!entity.isAdmin) throw IllegalStateException("Only the group admin can resend invites.")
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: throw IllegalStateException("Missing admin group secrets.")
        val privateKey = walletManager.getPrivateKeyBytes()
        val roster = membersOf(entity)
        // never beside an add, a removal or a resend of owed keys (iOS 1c54aa68, audit 2026-12-10-5 L5)
        beginMemberChange(groupId)
        try {
            val members = roster.map { it.address }.filter { it != walletAddress }
            var failures = 0
            var lastError: Exception? = null
            for ((index, address) in members.withIndex()) {
                try {
                    sendRootControlMessage(entity, roster, bag, address, privateKey)
                    // one owed the key has it now (audit 2026-12-10-5 M5)
                    rootDelivered(walletAddress, groupId, address)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    failures++
                    lastError = e
                    // the rest would fail the same way
                    if (groupSendHitsEveryMember(e)) {
                        failures += members.size - index - 1
                        break
                    }
                }
            }
            // Also re-push the group photo so anyone who missed it catches up. A failure is said, not
            // dropped (audit 2026-12-10-5 L5).
            var photoError: Exception? = null
            if (lastError?.let(::groupSendHitsEveryMember) != true) {
                entity.photoHex?.let { try { distributeGroupPhoto(entity, roster, it, privateKey) } catch (e: Exception) { photoError = e } }
            }
            if (failures > 0) throw IllegalStateException("$failures invite(s) still could not be sent.")
            photoError?.let { throw it }
        } finally {
            memberChangesInFlight.remove(groupId)
        }
    }

    /** Admin: set (photoHex = hex of a compressed JPEG) or clear (photoHex = "") the group photo,
     *  then push it to every member via a signed gctl_photo control message. */
    suspend fun setGroupPhoto(groupId: String, photoHex: String) {
        val walletAddress = walletManager.getAddress()
        val entity = database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group.")
        if (!entity.isAdmin) throw IllegalStateException("Only the group admin can change the group photo.")
        val privateKey = walletManager.getPrivateKeyBytes()
        if (!groupPhotoIsStorable(photoHex)) throw IllegalStateException("Photo too large.")
        database.groupDao().upsertGroup(entity.copy(photoHex = photoHex.ifEmpty { null }))
        insertGroupSystemMessage(groupId, walletAddress,
            if (photoHex.isEmpty()) "You removed the group photo" else "You changed the group photo")
        distributeGroupPhoto(entity, membersOf(entity), photoHex, privateKey)
    }

    /** Send the current group photo to every member (admin). Best-effort per member. */
    private suspend fun distributeGroupPhoto(entity: GroupEntity, roster: List<GroupMember>, photoHex: String, adminPrivateKey: ByteArray) {
        val walletAddress = entity.walletAddress
        val payload = GroupCipher.buildSignedPhotoPayload(
            entity.groupId.hexToByteArray(), photoHex, entity.adminXOnlyPubKeyHex.hexToByteArray(), adminPrivateKey
        )
        val json = GroupCipher.photoPayloadToJson(payload)
        // Every member is tried; the ones that went stay sent, and any that failed (the self copy
        // too) throw at the end, so the screen can say so (iOS 1c54aa68, audit 2026-12-10-4 L5).
        var failed = 0
        for (member in roster) {
            if (member.address == walletAddress) continue
            val recipientXOnlyPub = xOnlyPubKeyOrNull(member.address) ?: continue
            try { sendControlPayload(json, recipientXOnlyPub, adminPrivateKey, walletAddress, groupId = entity.groupId) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                if (e is GroupSendAccountChangedException) return
                failed++
            }
        }
        // Also send a self-addressed copy so the SAME account's OTHER devices sync the photo change.
        xOnlyPubKeyOrNull(walletAddress)?.let { selfPub ->
            try { sendControlPayload(json, selfPub, adminPrivateKey, walletAddress, groupId = entity.groupId) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failed++
            }
        }
        if (failed > 0) {
            Log.w("GroupRepository", "$failed group photo copies failed for group ${entity.groupId.take(12)}")
            // its own sentence: it was the photo, not an invite (audit 2026-12-10-5 L5); Resend Invites sends it again
            throw GroupPhotoNotDeliveredException(failed, context.getString(com.kachat.app.R.string.a1c54_groups_photo_not_delivered, failed))
        }
    }

    /** Re-broadcast the current root to ONE member (admin) - a targeted retry of a single invite. */
    suspend fun resendInviteToMember(groupId: String, address: String) {
        val walletAddress = walletManager.getAddress()
        val entity = database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group.")
        if (!entity.isAdmin) throw IllegalStateException("Only the group admin can resend invites.")
        if (address == walletAddress) return
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: throw IllegalStateException("Missing admin group secrets.")
        val privateKey = walletManager.getPrivateKeyBytes()
        val roster = membersOf(entity)
        // only someone still in the group: a row left on a screen opened before they were removed never sends them the
        // key again (iOS audit 2026-12-19)
        if (roster.none { it.address.equals(address, ignoreCase = true) }) return
        beginMemberChange(groupId)
        try {
            sendRootControlMessage(entity, roster, bag, address, privateKey)
            // one owed the key has it now (iOS 1c54aa68, audit 2026-12-10-5 M5)
            rootDelivered(walletAddress, groupId, address)
        } finally {
            memberChangesInFlight.remove(groupId)
        }
    }

    private suspend fun rotateEpoch(
        groupId: String,
        reason: String,
        report: com.kachat.app.models.GroupActionReport? = null,
        /** The automatic upgrade's: never pays for a rotation that isn't quantum-safe, nor rotates a group another of the
         *  admin's devices made quantum-safe meanwhile (iOS 953af3a1, audit 2026-12-21 L-Groups). */
        requireQuantumSafe: Boolean = false,
        mutateRoster: (MutableList<GroupMember>) -> Unit,
    ) {
        val walletAddress = walletManager.getAddress()
        // The key with the address, before the sync below: read after it, a switch during that
        // paged read signed and paid the group's new keys with the other account (audit 2026-11-27 D2).
        val privateKey = keyOf(walletAddress)
        // Catch up on our OWN control stream before reading the roster.
        //
        // The same account can be admin on two devices. Each holds its own copy of the roster,
        // and a rotation rebuilds the roster from that copy - so a device that had not yet seen
        // the other's change would send out a roster without it, and everyone would treat that
        // as a removal. Reported exactly that way: a member added on one phone vanished when the
        // other phone added someone else.
        //
        // The self-addressed root each rotation sends is what carries the change between our own
        // devices; this is the read side of it. Best effort - offline, we proceed on what we
        // have, which is no worse than before.
        val isCurrent = runCatching {
            networkService.indexerApi.value?.let { syncGroupControlByRecipient(it, walletAddress) } ?: false
        }.getOrDefault(false)
        // Nothing rotated, saved or sent once another account is signed in.
        refuseIfAccountChanged(walletAddress)
        // the automatic one waits: nobody asked for it, and another device may have just changed the group (iOS 02665da9, M3)
        if (requireQuantumSafe && !isCurrent) throw IllegalStateException("The group's latest changes couldn't be read.")
        if (requireQuantumSafe && isQuantumSafe(groupId, walletAddress)) throw IllegalStateException("This group is quantum-safe already.")
        // Whether the new keys go out the quantum-safe way: everyone who'll hold them has a published key. Looked up first,
        // since it waits on the network. A quantum-safe group refuses anyone without one (iOS, owner 2026-12-19).
        val preview = database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group.")
        if (!preview.isAdmin) throw IllegalStateException("Only the group admin can change membership.")
        val previewRoster = membersOf(preview).toMutableList().also(mutateRoster)
        val wasQuantumSafe = isQuantumSafe(groupId, walletAddress)
        val quantumSafe = quantumSafeEpochDecision(previewRoster.map { it.address }, refusing = wasQuantumSafe)
        if (requireQuantumSafe && (!quantumSafe || isQuantumSafe(groupId, walletAddress))) {
            throw IllegalStateException("Not every member can get quantum-safe keys now, or the group is quantum-safe already.")
        }
        refuseIfAccountChanged(walletAddress)
        // the admin's quantum-safe keys, worked out before the bag is read and saved (nothing may wait in between)
        val adminQuantumSafeKeys = if (quantumSafe) {
            kotlinx.coroutines.withContext(Dispatchers.Default) {
                runCatching { com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager) }.getOrNull()
            }?.takeIf { it.account == walletAddress.lowercase() }
        } else null
        refuseIfAccountChanged(walletAddress)
        val entity = database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group.")
        if (!entity.isAdmin) throw IllegalStateException("Only the group admin can change membership.")
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: throw IllegalStateException("Missing admin group secrets.")
        val groupSeed = bag.groupSeed?.hexToByteArray() ?: throw IllegalStateException("Missing admin group secrets.")
        val groupIdBytes = groupId.hexToByteArray()

        val previousRoster = membersOf(entity)
        // told they're out, those who never answered too: they could still accept, and pay for messages nobody gets (iOS
        // e0b9b90f, audit 2027-01-02 M7). Not whoever declined.
        val memberStatuses = groupSecretStore.loadMemberStatuses(walletAddress)[groupId].orEmpty()
        val told = previousRoster.map { it.address }.filterTo(HashSet()) { memberStatuses[it] != GroupMemberStatus.DECLINED }
        val roster = previousRoster.toMutableList()
        mutateRoster(roster)

        // Keep the outgoing root so this epoch's messages stay readable afterwards - the same
        // archive every non-admin member's bag relies on, so both sides behave identically.
        // Rotated on the bag as stored, in one step, so a send racing this keeps its counter.
        val newBag = groupSecretStore.updateBag(walletAddress, groupId) { current ->
            current?.let {
                val nextEpoch = it.currentEpoch + 1
                // A quantum-safe epoch's root is never from the seed: an older group's seed went out today's way, and a
                // recording of it would give every root it makes. It's from the admin's words ([quantumSafeRoot], iOS
                // 953af3a1, audit 2026-12-21 M4), random only without them. Its copies on chain (members' boxes, the admin's
                // own) are how any phone gets it back.
                val nextRoot = if (quantumSafe) {
                    adminQuantumSafeKeys?.let { keys -> quantumSafeRoot(keys.root, groupIdBytes, nextEpoch, roster) } ?: GroupCipher.generateGroupSeed()
                } else {
                    GroupCipher.deriveGroupRootEpoch(groupSeed, groupIdBytes, nextEpoch)
                }
                it.copy(
                    currentEpoch = nextEpoch,
                    groupRootEpoch = nextRoot.toHexString(),
                    previousRoots = it.previousRoots.orEmpty() + (it.currentEpoch to it.groupRootEpoch),
                )
            }
        } ?: throw IllegalStateException("Missing admin group secrets.")
        val newEpoch = newBag.currentEpoch
        // before any send: every control message of this epoch is sealed the quantum-safe way
        if (quantumSafe) QuantumSafeGroupEpochs.note(groupId, newEpoch, walletAddress)

        val updatedEntity = entity.copy(currentEpoch = newEpoch, membersJson = gson.toJson(roster))
        database.groupDao().upsertGroup(updatedEntity)

        // iMessage-style membership lines for the admin who made the change (other members get
        // theirs when they receive the rotated root — see completeJoin).
        recordFormerMembers(walletAddress, groupId, previousRoster, roster, lastEpoch = newEpoch - 1, removedAt = 0L)
        emitMembershipSystemMessages(groupId, walletAddress, previousRoster, roster)
        if (quantumSafe && !wasQuantumSafe) noteGroupTurnedQuantumSafe(groupId, walletAddress, newEpoch)
        // The new key is owed to every member before anything is sent, each taken off as theirs
        // goes; whoever a removal took out isn't owed it (iOS 1c54aa68, audit 2026-12-10-5 M5).
        val recipients = roster.map { it.address }.filter { it != walletAddress }
        setRootOwed(walletAddress, groupId, recipients)
        // and whoever this took out is owed the news, written down with it: K may close midway (iOS e0b9b90f, audit 2027-01-02 L13)
        val staying = roster.mapTo(HashSet()) { it.address }
        val gone = previousRoster.map { it.address }.filter { it !in staying && it in told && it != walletAddress }
        if (gone.isNotEmpty()) {
            val now = System.currentTimeMillis()
            groupSecretStore.updateOwedRemovals(walletAddress) { owed ->
                owed.filterNot { it.groupId == groupId && it.address in gone } +
                    gone.map { com.kachat.app.services.OwedRemoval(groupId, it, newEpoch, wasQuantumSafe, now) }
            }
        }

        // FIRST, before any member delivery: the self-addressed root is how this account's other
        // devices learn what just changed. It used to be sent only by the catch-up backfill,
        // which meant the other phone stayed on a stale roster until its next sync - long enough
        // for it to make its own change and overwrite this one.
        try { sendSelfRootControlMessage(updatedEntity, roster, newBag, privateKey) } catch (e: Exception) {}

        // Best effort, same as createGroup - one member's failed delivery doesn't block the rest,
        // unless every member's would fail the same way (no node, not enough Kaspa, the account
        // changed: iOS 1c54aa68 `deliverOwedRoots`). The rest stay owed.
        val sendErrors = deliverOwedRoots(walletAddress, groupId, recipients, report) { address ->
            sendEpochControlMessage(groupIdBytes, newEpoch, reason, address, privateKey, walletAddress)
            sendRootControlMessage(updatedEntity, roster, newBag, address, privateKey)
        }
        // Another account is signed in now: nothing more goes out for this one (D2).
        sendErrors.firstOrNull { it is GroupSendAccountChangedException }?.let { throw it }
        // Whoever this took out is told, last: the keys of those who stay come first.
        sendOwedRemovals(walletAddress, privateKey, isCatchUp = false)
        // A newly-added member should also receive the current group photo (root doesn't carry it).
        // Not when every send just failed the same way; a failure is said, not dropped (audit 2026-12-10-5 L5).
        var photoError: Exception? = null
        if (sendErrors.lastOrNull()?.let(::groupSendHitsEveryMember) != true) {
            updatedEntity.photoHex?.let { try { distributeGroupPhoto(updatedEntity, roster, it, privateKey) } catch (e: Exception) { photoError = e } }
        }
        // Every member was tried; the ones missed are said, so the add shows as not gone through
        // and "Resend invites to all" can finish it (iOS rotateEpoch).
        if (sendErrors.isNotEmpty()) {
            throw IllegalStateException("Epoch rotated, but ${sendErrors.size} member(s) may not have received the update yet.")
        }
        photoError?.let { throw it }
    }

    /**
     * A quantum-safe epoch's root (iOS 953af3a1 `quantumSafeRoot`, audit 2026-12-21 M4): from the admin's quantum-safe keys, which
     * only its words give and which never go on chain (the admin's own copy of every root is sealed with them already), so two of
     * the admin's devices upgrading a group at once make the same root, where two random ones left members on one and the other's
     * messages unreadable. The roster is in it, so two different changes to the same epoch still differ. Never the group seed,
     * which went out today's way. The same bytes as iPhone:
     *
     * ```
     * HKDF-SHA256(ikm = account root, salt = UTF8("kachat-pq-group-root-v1"),
     *             info = groupId (32 bytes) || u64be(epoch) || SHA256(UTF8(sorted lowercase member addresses joined by "\n"))), 32 bytes
     * ```
     */
    private fun quantumSafeRoot(accountRoot: ByteArray, groupIdBytes: ByteArray, epoch: Long, roster: List<GroupMember>): ByteArray =
        quantumSafeGroupRoot(accountRoot, groupIdBytes, epoch, roster.map { it.address })

    /**
     * Deletes a group locally: its message history, Keystore-held secrets (root/seed/blinding
     * key), and roster. Local-only, like leaving/deleting a broadcast channel - there's no
     * server-side group record to delete, and other members aren't notified (the trust model
     * is single-admin push, not a shared membership ledger, so this device simply stops
     * tracking the group and can no longer decrypt or send to it).
     */
    suspend fun deleteGroup(groupId: String) {
        val walletAddress = walletManager.getAddress()
        val adminSigningPub = database.groupDao().getGroup(groupId, walletAddress)?.adminXOnlyPubKeyHex?.takeIf { it.isNotEmpty() }
        // nothing is owed for a group that's gone (iOS 1c54aa68, audit 2026-12-10-5 M5)
        setRootOwed(walletAddress, groupId, emptyList())
        groupSecretStore.deleteBag(walletAddress, groupId)
        completedGroupTxIds.clear()
        database.groupDao().deleteMessagesForGroup(groupId, walletAddress)
        database.reactionDao().deleteAllForGroup(groupId, walletAddress)
        database.messageEditDao().deleteAllForGroup(groupId, walletAddress)
        database.groupDao().deleteGroup(groupId, walletAddress)
        forgetGroupHistoryRecords(walletAddress, groupId)
        unreadReactions.read(walletAddress, com.kachat.app.services.UnreadReactions.Place.group(groupId))
        // Its lanes' walk marks go too: joined again later, its history is walked from the start.
        deepBackfilledGroupKeys.removeWhere(walletAddress) { it.startsWith("gcomm|$groupId|") }
        // Tombstone it so discovery/recovery never re-adds it, and publish an on-chain delete
        // marker (best-effort; the sync backfill retries) so the delete survives a seedless
        // re-import too. Local intent is recorded now; the chain write is best-effort.
        recordGroupTombstone(walletAddress, groupId, adminSigningPub, published = false)
        try { publishGroupTombstone(walletAddress, groupId, adminSigningPub) } catch (e: Exception) {
            Log.w("GroupRepository", "Group tombstone publish failed for ${groupId.take(12)}", e)
        }
    }

    /** The delete marker, and a deleted group's invite goes with it, unless it's only waiting to
     *  say you declined (iOS recordGroupTombstone). */
    private fun recordGroupTombstone(walletAddress: String, groupId: String, adminSigningPub: String?, published: Boolean) {
        val entry = adminSigningPub?.let { PendingGroupInvite.key(groupId, it) } ?: groupId
        groupSecretStore.recordTombstone(walletAddress, entry, published)
        groupSecretStore.updateInvites(walletAddress) { invites ->
            invites.filterNot { it.groupId == groupId && it.rejected != true && (adminSigningPub == null || it.id == entry) }
        }
        inviteStateChanged()
    }

    /** Self-addressed, self-signed delete marker — only our key can produce one, only our key
     *  can read it (see the signing_pub == self + verify check in handleIncomingControlMessage). */
    private suspend fun publishGroupTombstone(walletAddress: String, groupId: String, adminSigningPub: String?) {
        val privateKey = keyOf(walletAddress)
        val signingPub = Schnorr.publicKeyXOnly(privateKey)
        val selfXOnlyPub = xOnlyPubKeyOrNull(walletAddress) ?: return
        val payload = GroupCipher.buildSignedTombstonePayload(groupId.hexToByteArray(), adminSigningPub?.hexToByteArray(), signingPub, privateKey)
        val json = GroupCipher.tombstonePayloadToJson(payload)
        sendControlPayload(json, selfXOnlyPub, privateKey, walletAddress)
        groupSecretStore.markTombstonePublished(walletAddress, adminSigningPub?.let { PendingGroupInvite.key(groupId, it) } ?: groupId)
    }

    /** Deletes individual messages from this device only - local-only, never on-chain (other
     *  members still have their own copy, and the underlying transaction is still permanently on
     *  the blockchain). Used by GroupChatThreadScreen's message multi-select "Delete". */
    suspend fun deleteMessages(messageIds: Collection<String>) {
        val walletAddress = walletManager.getAddress()
        // So a catch-up or a walk of the stream doesn't put them back (iOS d7c56280
        // DeletedMessageLog). Expired membership lines are pruned elsewhere, unremembered.
        com.kachat.app.services.DeletedMessageLog.add(context, messageIds, com.kachat.app.services.DeletedMessageLog.Kind.GROUP, walletAddress)
        messageIds.forEach {
            database.groupDao().deleteMessage(it, walletAddress)
            // its edited text and reactions too: they stayed in the file (iOS 5.7, audit 2026-12-31)
            database.messageEditDao().deleteEdit(it, walletAddress)
            database.reactionDao().deleteAllForMessage(it, walletAddress)
        }
    }

    // -------------------------------------------------------------------------
    // Sending group messages
    // -------------------------------------------------------------------------

    /**
     * Sends a photo to the group - same [ImageMessage]/[VoiceMessageContent] JSON envelope 1:1
     * chat uses, just carried as a `gcomm` message's plaintext instead of a 1:1 comm payload.
     * Reusing the exact envelope shape means [com.kachat.app.ui.screens.ImageBubble]/
     * [com.kachat.app.util.ImageMessage] render it with no changes.
     */
    suspend fun sendGroupImage(
        imageBytes: ByteArray,
        groupId: String,
        fileName: String = "photo.jpg",
        mimeType: String = "image/jpeg",
        owner: String? = null,
        /** The photo's speed as a fee rate (iOS 7d3fc478 `feeScale`); null at Normal. */
        feeRateOverride: Long? = null,
        /** The reply it's sent in, around the one message a small photo goes as; parts never are one. */
        wrap: (String) -> String = { it },
    ): String {
        // Bigger than one transaction carries (Medium, High): its chunks, as one multi-part
        // photo (iOS 7c5c22e3).
        val chunks = com.kachat.app.util.PhotoPolicy.chunks(imageBytes, forGroup = true)
        if (chunks.size > 1) return sendGroupMediaParts(chunks, groupId, mimeType, owner, feeRateOverride)
        val base64 = android.util.Base64.encodeToString(imageBytes, android.util.Base64.NO_WRAP)
        val json = com.kachat.app.util.ImageMessage.encode(fileName = fileName, sizeBytes = imageBytes.size.toLong(), base64Image = base64, mimeType = mimeType)
        // decoded first, so the photo flies in and not its placeholder (iOS fb6829bf `MediaFile.prime`)
        com.kachat.app.ui.screens.primeSentPhoto(json, imageBytes)
        return sendGroupMessage(wrap(json), groupId, feeRateOverride = feeRateOverride, owner = owner)
    }

    /**
     * The parts of one long voice note or one multi-part photo in a group (iOS 7c5c22e3
     * `sendGroupMediaParts`, MESSAGING.md "In group chats"): each part its own ordinary group
     * message whose media-file JSON carries the `voicePart` / `mediaPart` tag, sealed as the binary
     * media frame - so an old client shows the parts in order and this app one.
     *
     * - The balance is checked for ALL parts before anything goes out.
     * - Every part is sealed and on screen as pending up front, then they go out one after
     *   another, so each spends the previous one's change.
     * - A part that fails stops the rest: they are marked failed too, and Retry on the bubble
     *   resends only the failed parts.
     * Returns the first part's txId.
     */
    suspend fun sendGroupMediaParts(
        parts: List<ByteArray>,
        groupId: String,
        mimeType: String,
        owner: String? = null,
        /** The note's or photo's speed as a fee rate (iOS 7d3fc478 `feeScale`): every part pays its
         *  own fee times it, counted by the balance check (audit 2026-12-08 M5) and kept for each
         *  part's Retry (-3 L3). Null at Normal. */
        feeRateOverride: Long? = null,
    ): String {
        if (parts.size !in 2..com.kachat.app.util.VoicePartTag.MAX_PARTS || parts.any { it.isEmpty() }) {
            throw IllegalStateException("Audio file is empty")
        }
        owner?.let(::refuseIfAccountChanged)
        val walletAddress = walletManager.getAddress()
        refuseIfRemoved(database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group."))
        val isPhoto = mimeType.lowercase().startsWith("image/")
        val noteId = com.kachat.app.util.VoicePartTag.newGroupId()
        val contents = parts.mapIndexed { offset, data ->
            val tag = com.kachat.app.util.VoicePartTag.of(noteId, offset + 1, parts.size)!!
            com.kachat.app.util.ContextualMediaFrame.mediaFileJson(
                name = if (isPhoto) com.kachat.app.util.MediaPartName.photo(tag.index, tag.count, mimeType) else tag.fileName,
                size = data.size,
                mimeType = mimeType,
                dataUrlContent = "data:$mimeType;base64,${android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP)}",
                voicePart = tag.takeUnless { isPhoto },
                mediaPart = tag.takeIf { isPhoto },
            )
        }
        // The whole note first, before a single part goes out; the dust threshold stays over so
        // the last part still has a change output to stand on. Skipped while the balance isn't known.
        if (walletService.balanceKnown.value) {
            // each part at the speed (iOS 7d3fc478, audit 2026-12-08 M5)
            val fee = com.kachat.app.util.MediaPartPayload.feeSompi(parts.map { it.size }, forGroup = true, feeRate = feeRateOverride)
            val required = fee + 20_000_000L
            val available = walletService.balance.value
            if (available < required) throw IllegalStateException("Insufficient funds: Needed $required, have $available")
        }
        // Sealed and shown at its turn, after the group messages sent before it (audit 2026-12-05
        // L10), and sent once theirs have gone out - the turn is let go before the network
        // (iOS f5def5c8, audit 2026-12-07 M1). [mine] is released however this ends.
        val mine = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            val (sealed, before) = shownSends.withLock {
                // the work above took a while: never this account's parts in another's group (iOS f5def5c8, audit M5)
                refuseIfAccountChanged(owner ?: walletAddress)
                val sealed = sealAndShowGroupMediaParts(contents, groupId, walletAddress)
                val before = shownSubmitTail
                shownSubmitTail = mine
                sealed to before
            }
            before?.await()
            return submitShownGroupMediaParts(sealed, walletAddress, feeRateOverride)
        } finally {
            mine.complete(Unit)
        }
    }

    /** One part of a group long note or photo, sealed and on screen as pending, not yet sent. */
    private class SealedGroupPart(val pendingId: String, val entity: GroupMessageEntity, val payload: String)

    /** Every part sealed under its own msg_id, and on screen as pending, a millisecond apart. */
    private suspend fun sealAndShowGroupMediaParts(contents: List<String>, groupId: String, walletAddress: String): List<SealedGroupPart> {
        val privateKey = walletManager.getPrivateKeyBytes()
        val senderXOnlyPub = Schnorr.publicKeyXOnly(privateKey)
        val senderId = GroupCipher.deriveSenderId(walletAddress)
        val start = System.currentTimeMillis()
        val sealed = ArrayList<SealedGroupPart>()
        for ((offset, content) in contents.withIndex()) {
            val (bag, counter) = groupSecretStore.reserveNextCounter(walletAddress, groupId)
                ?: throw IllegalStateException("Missing group secrets - try rejoining this group.")
            val groupIdBytes = groupId.hexToByteArray()
            val msgId = GroupCipher.buildMsgId(bag.deviceId.hexToByteArray(), counter)
            val ciphertext = GroupCipher.encryptMessage(GroupCipher.groupPlaintextData(content), bag.groupRootEpoch.hexToByteArray(), groupIdBytes, bag.currentEpoch, senderId, msgId)
            val aad = GroupCipher.buildMessageAAD(groupIdBytes, bag.currentEpoch, senderId, msgId)
            val signature = GroupCipher.sign(GroupCipher.buildMessageSigningPayload(aad, ciphertext), privateKey)
            val blindedGroupId = GroupCipher.deriveBlindedGroupId(bag.blindingKey.hexToByteArray(), senderXOnlyPub)
            val payloadString = GroupCipher.buildGroupMessagePayload(blindedGroupId, bag.currentEpoch, senderId, senderXOnlyPub, msgId, ciphertext, signature)
            val pendingId = "pending_${UUID.randomUUID()}"
            val entity = GroupMessageEntity(
                txId = pendingId, walletAddress = walletAddress, groupId = groupId, senderAddress = walletAddress,
                senderIdHex = senderId.toHexString(), epoch = bag.currentEpoch, msgIdHex = msgId.toHexString(),
                contentEncryptedHex = ciphertext.toHexString(), blockTimestamp = start + offset, isOutgoing = true, deliveryStatus = "pending"
            )
            database.groupDao().insertMessage(entity)
            sealed.add(SealedGroupPart(pendingId, entity, payloadString))
        }
        return sealed
    }

    /** The sealed parts sent one after another, each spending the previous one's change; the first
     *  that fails stops the rest, marked failed too. The first part's txId. */
    private suspend fun submitShownGroupMediaParts(sealed: List<SealedGroupPart>, walletAddress: String, feeRateOverride: Long? = null): String {
        // every part's speed kept by its row before the first goes, for its Retry (iOS 7d3fc478
        // `rememberRetryFee`, audit 2026-12-08-3 L3)
        for (part in sealed) retryFeeRates.remember(feeRateOverride, part.pendingId)
        var firstTxId = ""
        for ((offset, part) in sealed.withIndex()) {
            try {
                // Each part at its own turn, never under an account switched to since (iOS 83806b3d).
                val txId = sendSelfStash(walletAddress, part.payload, feeRateOverride)
                retryFeeRates.forget(part.pendingId)
                database.groupDao().deleteMessage(part.pendingId, walletAddress)
                database.groupDao().insertMessage(part.entity.copy(txId = txId, deliveryStatus = "sent"))
                if (offset == 0) firstTxId = txId
            } catch (e: GroupSendAccountChangedException) {
                // Signed in as someone else now: the rows stay as they are, and the next launch's
                // catch-up settles them (settlePendingSendsFromBeforeThisRun), as on iOS.
                throw e
            } catch (e: Exception) {
                val status = if (e is com.kachat.app.services.SendOutcomeUnknownException) "warning" else "failed"
                if (status == "warning") retryFeeRates.forget(part.pendingId)
                database.groupDao().updateMessageStatus(part.pendingId, walletAddress, status)
                // The rest never went: failed too, so one Retry resends them in order.
                for (rest in sealed.drop(offset + 1)) database.groupDao().updateMessageStatus(rest.pendingId, walletAddress, "failed")
                throw e
            }
        }
        return firstTxId
    }

    /** Sends a voice message to the group - same envelope/reuse rationale as [sendGroupImage]. */
    suspend fun sendGroupAudio(
        audioBytes: ByteArray,
        groupId: String,
        fileName: String = "voice.webm",
        mimeType: String = "audio/webm",
        owner: String? = null,
        /** The note's speed as a fee rate (iOS 7d3fc478 `feeScale`); null at Normal. */
        feeRateOverride: Long? = null,
        wrap: (String) -> String = { it },
    ): String {
        val base64 = android.util.Base64.encodeToString(audioBytes, android.util.Base64.NO_WRAP)
        val json = com.kachat.app.util.VoiceMessage.encode(fileName = fileName, sizeBytes = audioBytes.size.toLong(), base64Audio = base64, mimeType = mimeType)
        return sendGroupMessage(wrap(json), groupId, feeRateOverride = feeRateOverride, owner = owner)
    }

    /** One group message: sealed, on screen as pending, then sent. [feeRateOverride]: the fee
     *  pill's custom fee, text only (iOS `sendGroupMessage(feeOverride:)`). [owner]: the account it
     *  was sent from, where something slow came first; refused from any other (iOS 7d1617b9, audit
     *  2026-12-04 M9). Throws [GroupNotSealedException] when it was never sealed (nothing sent or
     *  kept). Goes out in the order it was sent, after the ones before it ([shownSends]). */
    suspend fun sendGroupMessage(text: String, groupId: String, feeRateOverride: Long? = null, owner: String? = null): String {
        val from = owner ?: walletManager.getAddress()
        // The turn covers the sealing and the pending bubble only, never the network: one slow
        // submit held up every group's next bubble, and the reactions and edits behind it (audit
        // 2026-12-07 M1, iOS f5def5c8 `sendShownGroupMessage`). It goes out after the ones sealed
        // before it, as iOS's serial send queue keeps them. [mine] is released however this ends.
        val mine = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            val (shown, before) = shownSends.withLock {
                val shown = sealAndShowGroupMessage(text, groupId, from, retryOfTxId = null)
                val before = shownSubmitTail
                shownSubmitTail = mine
                shown to before
            }
            before?.await()
            return submitShownGroupMessage(shown, groupId, from, feeRateOverride)
        } finally {
            mine.complete(Unit)
        }
    }

    /**
     * The group messages sent from the chat (texts, photos, voice notes) are sealed and shown one at
     * a time in the order they were sent: whatever waits before one is sealed, the next never
     * overtakes it. Fair, so first come, first served (iOS f5def5c8 `shownSends`, audit 2026-12-05
     * L10). Held for the sealing and the pending insert only (audit 2026-12-07 M1).
     */
    private val shownSends = kotlinx.coroutines.sync.Mutex()

    /** The submit of the newest shown send, done when it went out or failed; each send's submit
     *  waits for the one sealed before it. Read and replaced only under [shownSends]. */
    private var shownSubmitTail: kotlinx.coroutines.Deferred<Unit>? = null

    /** Once every group message sent before now has gone out, or failed (iOS f5def5c8). Reactions
     *  and edits call it after their optimistic write, never before (audit 2026-12-07 M1). */
    private suspend fun waitForShownSends() {
        shownSends.withLock { shownSubmitTail }?.await()
    }

    /** Group rows being resent right now ("wallet|txId"), so a second Retry tap does nothing
     *  (iOS 83806b3d `retryingGroupMessageIds`). */
    private val retryingGroupTxIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Retry on a failed group message, or on a long voice note's or multi-part photo's bubble
     * ([failed]: txId and content of each failed part, in index order): resent in place, one
     * after another, stopping at the first that fails again; the parts after it stay failed
     * (iOS 83806b3d `retryGroupMessage` / `retryGroupVoiceNoteParts`).
     *
     * - The rows are read live, not from the copies the bubble passed: only a row still failed is
     *   claimed ([GroupDao.claimFailedForRetry]), so a part a Retry already sent isn't sent twice,
     *   and a Not confirmed one ("warning", it may have landed) is never resent.
     * - Every one goes Sending before the first goes out, so the bubble shows Sending for the
     *   whole Retry and a second tap finds nothing to resend.
     * - A second Retry while one runs does nothing ([retryingGroupTxIds]).
     * - Each is resent under the account the Retry was tapped in, never one switched to since.
     */
    suspend fun retryGroupMessages(groupId: String, failed: List<Pair<String, String>>) {
        val owner = walletManager.getAddress()
        val keys = failed.map { (txId, _) -> "$owner|$txId" }
        if (keys.any { it in retryingGroupTxIds }) return
        // Held before the claims, so neither a second tap nor the launch settle
        // ([settlePendingSendsFromBeforeThisRun]) touches these rows while they are resent.
        retryingGroupTxIds.addAll(keys)
        try {
            val live = failed.filter { (txId, _) -> database.groupDao().claimFailedForRetry(txId, owner) > 0 }
            for ((offset, row) in live.withIndex()) {
                val (txId, content) = row
                try {
                    resendClaimedGroupMessage(content, groupId, owner, txId)
                } catch (e: Exception) {
                    // Not after an account switch: those rows wait for the next launch to settle.
                    if (e !is GroupSendAccountChangedException) {
                        for ((restTxId, _) in live.drop(offset + 1)) database.groupDao().updateMessageStatus(restTxId, owner, "failed")
                    }
                    throw e
                }
            }
        } finally {
            retryingGroupTxIds.removeAll(keys.toSet())
        }
    }

    /** The resend of a row already claimed (Sending). A failure before the send (missing
     *  secrets, unknown group) marks it failed again, as it was; the send's own failure is marked
     *  by [sealAndSendGroupMessage]. Not after an account switch. */
    private suspend fun resendClaimedGroupMessage(content: String, groupId: String, owner: String, txId: String) {
        try {
            sealAndSendGroupMessage(content, groupId, owner, retryOfTxId = txId, feeRateOverride = null)
        } catch (e: Exception) {
            if (e !is GroupSendAccountChangedException && database.groupDao().getMessage(txId, owner)?.deliveryStatus == "pending") {
                database.groupDao().updateMessageStatus(txId, owner, "failed")
            }
            throw e
        }
    }

    /** One group message sealed under a freshly reserved msg_id, not yet stored or sent. */
    private class SealedGroupMessage(
        val bag: GroupBag,
        val senderId: ByteArray,
        val msgId: ByteArray,
        val ciphertext: ByteArray,
        val payloadString: String,
    )

    private suspend fun sealGroupMessage(text: String, groupId: String, walletAddress: String): SealedGroupMessage {
        refuseIfAccountChanged(walletAddress)
        refuseIfRemoved(database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group."))
        // Reserve the next counter BEFORE building/sending, atomically against every other send
        // (GroupSecretStore.reserveNextCounter): a msg_id must never be reused, even if the send
        // itself later fails, and the bag it returns is the one to encrypt under.
        val (bag, counter) = groupSecretStore.reserveNextCounter(walletAddress, groupId)
            ?: throw IllegalStateException("Missing group secrets - try rejoining this group.")

        val groupIdBytes = groupId.hexToByteArray()
        val groupRootEpoch = bag.groupRootEpoch.hexToByteArray()
        val blindingKey = bag.blindingKey.hexToByteArray()
        val deviceId = bag.deviceId.hexToByteArray()
        val privateKey = walletManager.getPrivateKeyBytes()
        val senderXOnlyPub = Schnorr.publicKeyXOnly(privateKey)
        val senderId = GroupCipher.deriveSenderId(walletAddress)

        val msgId = GroupCipher.buildMsgId(deviceId, counter)
        // A voice note or photo is sealed as the binary media frame (iOS 7c5c22e3).
        val ciphertext = GroupCipher.encryptMessage(GroupCipher.groupPlaintextData(text), groupRootEpoch, groupIdBytes, bag.currentEpoch, senderId, msgId)
        val aad = GroupCipher.buildMessageAAD(groupIdBytes, bag.currentEpoch, senderId, msgId)
        val signature = GroupCipher.sign(GroupCipher.buildMessageSigningPayload(aad, ciphertext), privateKey)
        val blindedGroupId = GroupCipher.deriveBlindedGroupId(blindingKey, senderXOnlyPub)
        val payloadString = GroupCipher.buildGroupMessagePayload(blindedGroupId, bag.currentEpoch, senderId, senderXOnlyPub, msgId, ciphertext, signature)
        return SealedGroupMessage(bag, senderId, msgId, ciphertext, payloadString)
    }

    /**
     * [retryOfTxId]: the failed row a Retry is re-sending, already claimed back to pending
     * ([retryGroupMessages]). It is reused as the placeholder, then swapped for the real row on
     * success or flipped to failed again - so a retry never leaves the failed bubble behind next
     * to a new one. The message is re-encrypted under a fresh msg_id either way; a msg_id is never
     * reused. [walletAddress] is the account the send was made in.
     */
    private suspend fun sealAndSendGroupMessage(text: String, groupId: String, walletAddress: String, retryOfTxId: String?, feeRateOverride: Long?): String {
        val shown = sealAndShowGroupMessage(text, groupId, walletAddress, retryOfTxId)
        return submitShownGroupMessage(shown, groupId, walletAddress, feeRateOverride)
    }

    /** A group message sealed and on screen as pending ([pendingId]), not yet sent. */
    private class ShownGroupMessage(val pendingId: String, val sealed: SealedGroupMessage, val nowMs: Long)

    /** The first half of [sealAndSendGroupMessage]: sealed, and the pending row in place - all a
     *  [shownSends] turn covers (audit 2026-12-07 M1). */
    private suspend fun sealAndShowGroupMessage(text: String, groupId: String, walletAddress: String, retryOfTxId: String?): ShownGroupMessage {
        // A new message that wasn't sealed was neither sent nor kept: the composer can have it
        // back (iOS f5def5c8 `NotSealedError`, audit 2026-12-05 L9). A Retry's row stays as it was.
        val sealed = try {
            sealGroupMessage(text, groupId, walletAddress)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (retryOfTxId != null) throw e
            throw GroupNotSealedException(e)
        }
        val bag = sealed.bag
        val senderId = sealed.senderId
        val msgId = sealed.msgId
        val ciphertext = sealed.ciphertext

        val nowMs = System.currentTimeMillis()
        val pendingId: String
        if (retryOfTxId != null && database.groupDao().rekeyRetryPlaceholder(
                retryOfTxId, walletAddress, senderId.toHexString(), bag.currentEpoch, msgId.toHexString(), ciphertext.toHexString(),
            ) > 0
        ) {
            // Retry: the claimed row is the pending placeholder, in place - re-sealed first under
            // the new msg_id, so the copy that comes back (or the next launch's settle) finds it
            // and replaces it instead of leaving a second, Not confirmed bubble or resending it.
            pendingId = retryOfTxId
        } else {
            pendingId = "pending_${UUID.randomUUID()}"
            database.groupDao().insertMessage(
                GroupMessageEntity(
                    txId = pendingId, walletAddress = walletAddress, groupId = groupId, senderAddress = walletAddress,
                    senderIdHex = senderId.toHexString(), epoch = bag.currentEpoch, msgIdHex = msgId.toHexString(),
                    contentEncryptedHex = ciphertext.toHexString(), blockTimestamp = nowMs, isOutgoing = true, deliveryStatus = "pending"
                )
            )
        }
        return ShownGroupMessage(pendingId, sealed, nowMs)
    }

    /** The second half of [sealAndSendGroupMessage]: sent, then the pending row swapped for the
     *  real one, or marked failed / Not confirmed. */
    private suspend fun submitShownGroupMessage(shown: ShownGroupMessage, groupId: String, walletAddress: String, feeRateOverride: Long?): String {
        val pendingId = shown.pendingId
        val nowMs = shown.nowMs
        val bag = shown.sealed.bag
        val senderId = shown.sealed.senderId
        val msgId = shown.sealed.msgId
        val ciphertext = shown.sealed.ciphertext
        // a Retry keeps the fee its first try had (iOS 7d3fc478 `retryFeeByPending`, audit 2026-12-08 L5)
        val sendFeeRate = retryFeeRates.remember(feeRateOverride, pendingId)
        try {
            val txId = sendSelfStash(walletAddress, shown.sealed.payloadString, sendFeeRate)
            retryFeeRates.forget(pendingId)
            database.groupDao().deleteMessage(pendingId, walletAddress)
            database.groupDao().insertMessage(
                GroupMessageEntity(
                    txId = txId, walletAddress = walletAddress, groupId = groupId, senderAddress = walletAddress,
                    senderIdHex = senderId.toHexString(), epoch = bag.currentEpoch, msgIdHex = msgId.toHexString(),
                    contentEncryptedHex = ciphertext.toHexString(), blockTimestamp = nowMs, isOutgoing = true, deliveryStatus = "sent"
                )
            )
            return txId
        } catch (e: GroupSendAccountChangedException) {
            // Another account is signed in now: the row stays with its own account, where the
            // next launch's catch-up settles it (settlePendingSendsFromBeforeThisRun).
            throw e
        } catch (e: Exception) {
            // An unknown outcome may have landed: Not confirmed ("warning"), no Retry, until its
            // copy arrives and [GroupDao.deletePlaceholders] replaces it (iOS d23e6f7a
            // `markMessageFailed(status: .warning)`).
            val status = if (e is com.kachat.app.services.SendOutcomeUnknownException) "warning" else "failed"
            if (status == "warning") retryFeeRates.forget(pendingId)
            database.groupDao().updateMessageStatus(pendingId, walletAddress, status)
            throw e
        }
    }

    /** The custom fee rate each group text's first try went with, by its pending id, for its
     *  Retry (iOS 7d3fc478 `retryFeeByPending`, audit 2026-12-08 L5). */
    private val retryFeeRates = com.kachat.app.util.RetryFeeMemory()

    /**
     * Reacts to [targetTxId] with [emoji] ("add"), or removes this wallet's existing reaction on
     * it ("remove"). Unlike [sendGroupMessage], this never creates a visible pending bubble - the
     * reaction is applied to the local reactions table immediately (optimistic UI) and the actual
     * send reuses the exact same single self-stash broadcast [sendGroupMessage] uses, which
     * already reaches every member via the shared group root key - no per-member fan-out needed.
     */
    suspend fun sendGroupReaction(targetTxId: String, groupId: String, emoji: String, action: String) {
        val walletAddress = walletManager.getAddress()
        refuseIfRemoved(database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group."))

        // Written at once, before waiting for the group messages sent before it: the pill no longer
        // waits on their network submit (audit 2026-12-07 M1).
        if (action == "add") {
            // Optimistically pending (no icon) - flips to sent (green checkmark) on submit below, or
            // failed (red error + Retry) in the catch.
            database.reactionDao().upsertReaction(
                ReactionEntity(
                    targetTxId = targetTxId, walletAddress = walletAddress, reactorAddress = walletAddress,
                    emoji = emoji, reactionTxId = null, blockTimestamp = System.currentTimeMillis(), groupId = groupId,
                    deliveryStatus = "pending"
                )
            )
        } else {
            database.reactionDao().deleteReaction(targetTxId, walletAddress, walletAddress)
        }
        suspend fun markFailed() {
            // Flag failed so the pill shows the red error icon and a Retry appears under the message.
            // A failed "remove" restores the optimistically-deleted reaction (marked failed) so it
            // isn't silently lost; Retry re-attempts the change.
            database.reactionDao().upsertReaction(
                ReactionEntity(
                    targetTxId = targetTxId, walletAddress = walletAddress, reactorAddress = walletAddress,
                    emoji = emoji, reactionTxId = null, blockTimestamp = System.currentTimeMillis(), groupId = groupId,
                    deliveryStatus = "failed", failedAction = action
                )
            )
        }

        val payloadString = try {
            // after the group messages sent before it (iOS f5def5c8, audit 2026-12-05 L10), never
            // from an account switched to meanwhile
            waitForShownSends()
            refuseIfAccountChanged(walletAddress)
            // Reserve the next counter BEFORE building/sending, atomically against every other send
            // (GroupSecretStore.reserveNextCounter): a msg_id must never be reused, even if the send
            // itself later fails, and the bag it returns is the one to encrypt under.
            val (bag, counter) = groupSecretStore.reserveNextCounter(walletAddress, groupId)
                ?: throw IllegalStateException("Missing group secrets - try rejoining this group.")

            val groupIdBytes = groupId.hexToByteArray()
            val groupRootEpoch = bag.groupRootEpoch.hexToByteArray()
            val blindingKey = bag.blindingKey.hexToByteArray()
            val deviceId = bag.deviceId.hexToByteArray()
            val privateKey = walletManager.getPrivateKeyBytes()
            val senderXOnlyPub = Schnorr.publicKeyXOnly(privateKey)
            val senderId = GroupCipher.deriveSenderId(walletAddress)
            val payload = MessageReaction.encode(targetTxId, emoji, action)

            val msgId = GroupCipher.buildMsgId(deviceId, counter)
            val ciphertext = GroupCipher.encryptMessage(payload, groupRootEpoch, groupIdBytes, bag.currentEpoch, senderId, msgId)
            val aad = GroupCipher.buildMessageAAD(groupIdBytes, bag.currentEpoch, senderId, msgId)
            val signature = GroupCipher.sign(GroupCipher.buildMessageSigningPayload(aad, ciphertext), privateKey)
            val blindedGroupId = GroupCipher.deriveBlindedGroupId(blindingKey, senderXOnlyPub)
            GroupCipher.buildGroupMessagePayload(blindedGroupId, bag.currentEpoch, senderId, senderXOnlyPub, msgId, ciphertext, signature)
        } catch (e: Exception) {
            // Nothing went out (refused after a switch, no secrets): failed, with Retry, rather
            // than left pending by the write above (audit 2026-12-07 M1).
            withContext(kotlinx.coroutines.NonCancellable) { markFailed() }
            throw e
        }

        try {
            val txId = sendSelfStash(walletAddress, payloadString)

            if (action == "add") {
                // Default deliveryStatus "sent" also clears any prior failed flag (e.g. this was a Retry).
                database.reactionDao().upsertReaction(
                    ReactionEntity(
                        targetTxId = targetTxId, walletAddress = walletAddress, reactorAddress = walletAddress,
                        emoji = emoji, reactionTxId = txId, blockTimestamp = System.currentTimeMillis(), groupId = groupId
                    )
                )
            }
        } catch (e: GroupSendAccountChangedException) {
            // Signed in as someone else now: nothing more of this reaction is written.
            throw e
        } catch (unknown: com.kachat.app.services.SendOutcomeUnknownException) {
            // It may have gone out: left as it is, as in public chats, with no Retry that could pay twice. Its copy
            // from the chain settles it (iOS 712ac6ae).
            throw unknown
        } catch (e: Exception) {
            markFailed()
            throw e
        }
    }

    /**
     * Edits one of this wallet's own text messages in a group: applied locally at once (pending),
     * then sent as an edit envelope in a group-encrypted message exactly like a reaction - one
     * transaction, no new bubble. Sent or failed follow.
     */
    suspend fun sendGroupEdit(targetTxId: String, groupId: String, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        val walletAddress = walletManager.getAddress()
        refuseIfRemoved(database.groupDao().getGroup(groupId, walletAddress) ?: throw IllegalStateException("Unknown group."))
        // only a message of this very group (iOS 7d1617b9, audit 2026-12-04 H2)
        if (database.groupDao().getMessage(targetTxId, walletAddress).let { it != null && it.groupId != groupId }) return
        val now = System.currentTimeMillis()

        val outgoing = com.kachat.app.services.OutgoingEdits.shared
        suspend fun storeEdit(editTxId: String?, deliveryStatus: String) {
            val edit = com.kachat.app.models.MessageEditEntity(
                targetTxId = targetTxId, walletAddress = walletAddress, editorAddress = walletAddress,
                text = com.kachat.app.util.MessageEdit.clip(clean), editTxId = editTxId,
                blockTimestamp = now, groupId = groupId, deliveryStatus = deliveryStatus
            )
            database.messageEditDao().upsertEdit(edit)
            if (deliveryStatus != "pending") outgoing.went(edit, now)
        }
        // Never sent: the message goes back to what it read, and the text waits for Retry (iOS 5.7, audit 2026-12-31 M1).
        suspend fun neverLeft() {
            if (!signedInAs(walletAddress)) return
            val before = outgoing.neverLeft(targetTxId, clean, now) ?: return
            database.messageEditDao().restoreEdit(targetTxId, walletAddress, now, before.edit)
        }
        outgoing.begin(
            targetTxId, now,
            database.messageEditDao().getEdit(targetTxId, walletAddress)
                ?.let { com.kachat.app.services.OutgoingEdits.asRead(it, outgoing.state.value) },
        )
        // Shown at once, before waiting for the group messages sent before it: the edit no longer
        // waits on their network submit (audit 2026-12-07 M1).
        storeEdit(null, "pending")

        val payloadString = try {
            // after the group messages sent before it (iOS f5def5c8, audit 2026-12-05 L10), never
            // from an account switched to meanwhile
            waitForShownSends()
            refuseIfAccountChanged(walletAddress)
            // Reserve the next counter BEFORE building/sending, atomically against every other send
            // (GroupSecretStore.reserveNextCounter): a msg_id must never be reused, even if the send
            // itself later fails, and the bag it returns is the one to encrypt under.
            val (bag, counter) = groupSecretStore.reserveNextCounter(walletAddress, groupId)
                ?: throw IllegalStateException("Missing group secrets - try rejoining this group.")

            val groupIdBytes = groupId.hexToByteArray()
            val groupRootEpoch = bag.groupRootEpoch.hexToByteArray()
            val blindingKey = bag.blindingKey.hexToByteArray()
            val deviceId = bag.deviceId.hexToByteArray()
            val privateKey = walletManager.getPrivateKeyBytes()
            val senderXOnlyPub = Schnorr.publicKeyXOnly(privateKey)
            val senderId = GroupCipher.deriveSenderId(walletAddress)
            val payload = com.kachat.app.util.MessageEdit.encode(targetTxId, clean)

            val msgId = GroupCipher.buildMsgId(deviceId, counter)
            val ciphertext = GroupCipher.encryptMessage(payload, groupRootEpoch, groupIdBytes, bag.currentEpoch, senderId, msgId)
            val aad = GroupCipher.buildMessageAAD(groupIdBytes, bag.currentEpoch, senderId, msgId)
            val signature = GroupCipher.sign(GroupCipher.buildMessageSigningPayload(aad, ciphertext), privateKey)
            val blindedGroupId = GroupCipher.deriveBlindedGroupId(blindingKey, senderXOnlyPub)
            GroupCipher.buildGroupMessagePayload(blindedGroupId, bag.currentEpoch, senderId, senderXOnlyPub, msgId, ciphertext, signature)
        } catch (e: Exception) {
            // Nothing went out: failed rather than left pending (audit 2026-12-07 M1).
            withContext(kotlinx.coroutines.NonCancellable) { neverLeft() }
            throw e
        }

        try {
            val txId = sendSelfStash(walletAddress, payloadString)
            storeEdit(txId, "sent")
        } catch (e: GroupSendAccountChangedException) {
            throw e
        } catch (e: com.kachat.app.services.SendOutcomeUnknownException) {
            // It may have landed: "Not confirmed" with no Retry, which could pay twice. Its copy from the chain settles it.
            if (signedInAs(walletAddress)) storeEdit(e.txId.ifEmpty { null }, "warning")
            throw e
        } catch (e: Exception) {
            withContext(kotlinx.coroutines.NonCancellable) { neverLeft() }
            throw e
        }
    }

    /**
     * Every group send (message, part, reaction, edit, control) at its turn: a send made in one
     * account never goes out once another is signed in - Log Out, Delete Account or a switch
     * since - as 1:1's refuseIfAccountChanged (iOS 83806b3d `sendSelfStashPayload`).
     */
    private suspend fun sendSelfStash(owner: String, payloadString: String, feeRateOverride: Long? = null): String {
        refuseIfAccountChanged(owner)
        return walletService.sendKaspa(
            toAddress = owner, amountSompi = 0, payloadBytes = payloadString.toByteArray(Charsets.UTF_8),
            feeRateOverride = feeRateOverride
        )
    }

    private fun refuseIfAccountChanged(owner: String) {
        if (runCatching { walletManager.getAddress() }.getOrNull() != owner) throw accountChanged()
    }

    /** [owner] is still the account signed in: no Log Out, switch or Delete Account since. */
    private fun signedInAs(owner: String): Boolean =
        groupWorkStillFor(owner, walletManager.isLoggedOut, runCatching { walletManager.getAddress() }.getOrNull())

    /**
     * [owner]'s identity key, read between two checks that [owner] is still the one signed in, so
     * it can never be the key of the account switched to (audit 2026-11-27 D1/D2). Throws
     * [GroupSendAccountChangedException] otherwise.
     */
    private fun keyOf(owner: String): ByteArray {
        if (!signedInAs(owner)) throw accountChanged()
        val key = walletManager.getPrivateKeyBytes()
        if (!signedInAs(owner)) throw accountChanged()
        return key
    }

    private fun accountChanged(): GroupSendAccountChangedException {
        Log.i("GroupRepository", "Refused a queued group send: the account changed")
        return GroupSendAccountChangedException(context.getString(com.kachat.app.R.string.not_sent_you_switched_accounts))
    }

    // -------------------------------------------------------------------------
    // Control message send (gctl_root / gctl_epoch)
    // -------------------------------------------------------------------------

    private suspend fun sendRootControlMessage(entity: GroupEntity, roster: List<GroupMember>, bag: GroupBag, recipientAddress: String, adminPrivateKey: ByteArray) {
        val recipientXOnlyPub = xOnlyPubKeyOrNull(recipientAddress) ?: throw IllegalArgumentException("Invalid address")
        val groupIdBytes = entity.groupId.hexToByteArray()
        val rootPayload = GroupCipher.buildSignedRootPayload(
            groupId = groupIdBytes, epoch = bag.currentEpoch, groupRootEpoch = bag.groupRootEpoch.hexToByteArray(),
            blindingKey = bag.blindingKey.hexToByteArray(), adminSigningPub = entity.adminXOnlyPubKeyHex.hexToByteArray(),
            members = roster.map { it.address }, name = entity.name,
            rosterVersion = nextRosterVersion(entity.walletAddress, entity.groupId), adminPrivateKey = adminPrivateKey
        )
        val json = GroupCipher.rootPayloadToJson(rootPayload)
        sendControlPayload(json, recipientXOnlyPub, adminPrivateKey, owner = entity.walletAddress, groupId = entity.groupId)
    }

    /**
     * The version for the next signed roster: the time in milliseconds, so the admin's devices agree
     * without sharing a counter, and always above the last one this device saw, so a clock set back
     * can't get the admin's own changes refused. Recorded from a fresh read of the bag, because the
     * one a caller holds may be older than its message counter (iOS `nextRosterVersion`).
     */
    private fun nextRosterVersion(walletAddress: String, groupId: String): Long {
        val now = System.currentTimeMillis()
        var version = now
        groupSecretStore.updateBag(walletAddress, groupId) { bag ->
            bag?.let {
                version = maxOf(now, (it.rosterVersion ?: 0L) + 1)
                it.copy(rosterVersion = version)
            }
        }
        return version
    }

    /** Self-addressed recovery copy carrying the group seed (ECIES to our own key, so members
     *  never see it). A seedless re-import rediscovers the group via the by-recipient scan and
     *  rebuilds it as admin. Marks selfInviteEpoch on the bag. */
    private suspend fun sendSelfRootControlMessage(entity: GroupEntity, roster: List<GroupMember>, bag: GroupBag, adminPrivateKey: ByteArray) {
        // The group's own account, not whoever is signed in by now: re-read, the self root went to
        // the other account's key carrying this group's seed (audit 2026-11-27 D2).
        val walletAddress = entity.walletAddress
        val seedHex = bag.groupSeed ?: return
        val selfXOnlyPub = xOnlyPubKeyOrNull(walletAddress) ?: return
        val rosterVersion = nextRosterVersion(walletAddress, entity.groupId)
        val rootPayload = GroupCipher.buildSignedRootPayload(
            groupId = entity.groupId.hexToByteArray(), epoch = bag.currentEpoch, groupRootEpoch = bag.groupRootEpoch.hexToByteArray(),
            blindingKey = bag.blindingKey.hexToByteArray(), adminSigningPub = entity.adminXOnlyPubKeyHex.hexToByteArray(),
            members = roster.map { it.address }, name = entity.name, rosterVersion = rosterVersion,
            adminPrivateKey = adminPrivateKey, groupSeed = seedHex.hexToByteArray()
        )
        val json = GroupCipher.rootPayloadToJson(rootPayload)
        sendControlPayload(json, selfXOnlyPub, adminPrivateKey, owner = walletAddress, groupId = entity.groupId)
        // Onto the bag as stored now, not [bag]: the send above suspended, and a message sent
        // meanwhile has moved the counter on (or a rotation the epoch).
        groupSecretStore.updateBag(walletAddress, entity.groupId) { current ->
            current?.let {
                it.copy(
                    selfInviteEpoch = maxOf(it.selfInviteEpoch ?: bag.currentEpoch, bag.currentEpoch),
                    rosterVersion = maxOf(it.rosterVersion ?: 0L, rosterVersion),
                )
            }
        }
    }

    private suspend fun sendEpochControlMessage(groupIdBytes: ByteArray, epoch: Long, reason: String, recipientAddress: String, adminPrivateKey: ByteArray, owner: String) {
        // K never reads a notice, and in a quantum-safe group nothing that can't open its keys needs one: not paid for
        if (isQuantumSafe(groupIdBytes.toHexString(), owner)) return
        val recipientXOnlyPub = xOnlyPubKeyOrNull(recipientAddress) ?: throw IllegalArgumentException("Invalid address")
        val epochPayload = GroupCipher.buildSignedEpochPayload(groupIdBytes, epoch, reason, adminPrivateKey)
        val json = GroupCipher.epochPayloadToJson(epochPayload)
        sendControlPayload(json, recipientXOnlyPub, adminPrivateKey, owner)
    }

    /**
     * Wire format is recipient-addressed (`kchat:1:gctl:{recipient_xonly}:{encrypted}`), not
     * the legacy unaddressed shape - see docs/GROUP_CHAT_API.md. This lets a brand-new member
     * discover a "you were added" control via `GET /group-control/by-recipient` before it knows
     * the admin's address at all, and lets push route it to their device even with zero
     * locally-known groups (no more indexer-side fan-out-to-everyone fallback).
     */
    /** [groupId]: the group it's about. A quantum-safe group's control messages are sealed to the recipient's published
     *  key (a box), or with the account's own key from its words for its own copy, never today's way (iOS
     *  `quantumSafeControlSeal`). */
    private suspend fun sendControlPayload(json: String, recipientXOnlyPub: ByteArray, privateKey: ByteArray, owner: String, groupId: String? = null) {
        val walletAddress = owner
        // Signed with the key of the account this began in: never sent once another is signed in
        // (iOS 83806b3d), nor between retries below (sendSelfStash). Checked against [owner]'s
        // own key, not just whichever is signed in now: a key read after a switch matched itself
        // and went out from the other account (audit 2026-11-27 D2).
        if (!keyOf(walletAddress).contentEquals(privateKey)) throw accountChanged()
        val sealedHex = if (groupId != null && isQuantumSafe(groupId, walletAddress)) {
            quantumSafeControlSeal(json.toByteArray(Charsets.UTF_8), recipientXOnlyPub, walletAddress).toHexString()
        } else {
            KasiaCipher.encrypt(json, recipientXOnlyPub).toBytes().toHexString()
        }
        val payloadString = "kchat:1:gctl:" + recipientXOnlyPub.toHexString() + ":" + sealedHex
        // Retry to ride out UTXO contention: each member's invite is its own tx, and a
        // back-to-back send fails until the prior tx's change output settles. Without this a
        // multi-member invite can silently drop the 2nd+ members.
        val attempts = 4
        var lastError: Exception? = null
        for (i in 0 until attempts) {
            try {
                sendSelfStash(walletAddress, payloadString)
                return
            } catch (e: Exception) {
                // An account change, a cancel, or an outcome not known: it may have gone, and
                // another copy is another fee (a photo control is large). Every other send path
                // stops there too (audit 2026-11-27 D5).
                if (!controlSendMayRetry(e)) throw e
                lastError = e
                if (i < attempts - 1) kotlinx.coroutines.delay(1800)
            }
        }
        throw lastError ?: IllegalStateException("Group invite send failed.")
    }

    // -------------------------------------------------------------------------
    // Incoming payload handlers - called from GroupScanningService
    // -------------------------------------------------------------------------

    /** [owner]: the account a catch-up began for. Handled as that account, and refused once
     *  another is signed in, so a row is never filed under the account switched to (audit
     *  2026-11-27 D1). Null: the account signed in now (the live block scan). */
    suspend fun handleIncomingGroupMessage(
        parsed: GroupCipher.ParsedGroupMessage,
        txId: String,
        blockTimestamp: Long,
        owner: String? = null,
        /** Checked against the push ledger: the live pass with push watching every group. */
        judgePush: Boolean = false,
        /** The live pass's: a row rejected for a missing root or a sender not in the roster, with
         *  its block time and txId (iOS 1c54aa68 `noteLiveRejection`). */
        onRejected: ((Long, String) -> Unit)? = null,
        /** The page this row came in: a plain message is stored with the rest of it in one write (iOS 1c54aa68
         *  `GroupStore.performBatch`, audit 2026-12-10 M7). Null: stored at once. */
        batch: GroupPageBatch<GroupBatchRow>? = null,
    ) {
        val walletAddress = owner ?: walletManager.getAddress()
        if (owner != null && !signedInAs(owner)) throw accountChanged()
        if ("$walletAddress|$txId" in completedGroupTxIds) return
        val hrp = walletAddress.substringBefore(":")
        val groups = database.groupDao().getGroupsOnce(walletAddress)
        for (group in groups) {
            val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
            val blindingKey = try { bag.blindingKey.hexToByteArray() } catch (e: Exception) { continue }
            val groupIdBytes = try { group.groupId.hexToByteArray() } catch (e: Exception) { continue }

            val candidateBlindedId = GroupCipher.deriveBlindedGroupId(blindingKey, parsed.senderPubKey)
            if (!candidateBlindedId.contentEquals(parsed.blindedGroupId)) continue

            // Found the group. Verify sender identity: pubkey -> address -> in roster -> hashes to senderId.
            val senderAddress = KaspaAddress.encode(hrp, 0x00, parsed.senderPubKey)
            val roster = membersOf(group)
            // Someone since removed still counts for what they sent while they were in: a device
            // that catches up late would otherwise lose it (iOS 4f8e14bb).
            if (roster.none { it.address == senderAddress } && !wasMember(senderAddress, walletAddress, group.groupId, parsed.epoch, blockTimestamp)) {
                refreshRejections?.let { it.senderNotInRoster++ }
                // once per row: one rejected every pass logs once (iOS 1c54aa68, audit 2026-12-10-3 R1)
                if (liveRejections.firstLog(txId)) {
                    Log.w("GroupRepository", "Rejected gcomm for group ${group.groupId.take(12)}: sender ${senderAddress.redactedForLog()} not in roster ${roster.map { it.address.redactedForLog() }}")
                }
                onRejected?.invoke(blockTimestamp, txId)
                return
            }
            if (!GroupCipher.deriveSenderId(senderAddress).contentEquals(parsed.senderId)) {
                Log.w("GroupRepository", "Rejected gcomm for group ${group.groupId.take(12)}: senderId mismatch for ${senderAddress.redactedForLog()}")
                return
            }

            val aad = GroupCipher.buildMessageAAD(groupIdBytes, parsed.epoch, parsed.senderId, parsed.msgId)
            val signingPayload = GroupCipher.buildMessageSigningPayload(aad, parsed.ciphertext)
            if (!GroupCipher.verify(parsed.signature, signingPayload, parsed.senderPubKey)) {
                Log.w("GroupRepository", "Rejected gcomm for group ${group.groupId.take(12)}: bad signature from ${senderAddress.redactedForLog()}")
                return
            }

            val root = groupRootEpochFor(
                parsed.epoch, bag, groupIdBytes,
                seedDerives = !isQuantumSafeEpoch(parsed.epoch, bag, group.groupId, walletAddress),
            )
            if (root == null) {
                refreshRejections?.let { it.noRootForEpoch++ }
                // a newer epoch's key hasn't come yet: once it does, this group's lanes are read again (within the window
                // above the epoch held, iOS 953af3a1, audit 2026-12-21 M3)
                groupsAwaitingRoot.turnedAway(walletAddress, group.groupId, parsed.epoch, bag.currentEpoch)
                onRejected?.invoke(blockTimestamp, txId)
                if (liveRejections.firstLog(txId)) {
                    Log.w("GroupRepository", "Rejected gcomm for group ${group.groupId.take(12)}: no root for epoch ${parsed.epoch} (local currentEpoch=${bag.currentEpoch})")
                }
                return
            }
            val plaintext = openGroupMessage(parsed.ciphertext, listOf(root), bag, groupIdBytes, parsed.epoch, parsed.senderId, parsed.msgId)
            if (plaintext == null) {
                refreshRejections?.let { it.decryptFailed++ }
                // A newer epoch's key from the seed (the admin's other device) is wrong when that epoch went out
                // quantum-safe: read again once its root comes, as with no root (iOS 953af3a1, audit 2026-12-21 L-Groups).
                if (parsed.epoch > bag.currentEpoch && bag.groupSeed != null) {
                    groupsAwaitingRoot.turnedAway(walletAddress, group.groupId, parsed.epoch, bag.currentEpoch)
                    onRejected?.invoke(blockTimestamp, txId)
                }
                Log.w("GroupRepository", "Rejected gcomm for group ${group.groupId.take(12)}: decrypt failed from ${senderAddress.redactedForLog()}")
                return
            }

            // Only a plain message waits for the page's write. An edit, a reaction or a member's answer reads
            // other rows (its target, a stored original), so what the page holds is written first, as iOS's view
            // context answers from rows not saved yet.
            val pageBatch = if (
                com.kachat.app.util.MessageEdit.parseOrNull(plaintext) != null || MessageReaction.parseOrNull(plaintext) != null ||
                GroupMemberStatus.parseOrNull(plaintext) != null || GroupMemberStatus.isHiddenEnvelope(plaintext)
            ) {
                batch?.flush()
                null
            } else {
                batch
            }

            // An edit whose message isn't here yet waits for it, unclaimed (iOS 1c54aa68, audit
            // 2026-12-10-2 L13): claimed and dropped it was lost, since the pass that brings the
            // message doesn't read the edit again.
            com.kachat.app.util.MessageEdit.parseOrNull(plaintext)?.let { edit ->
                if (database.groupDao().getMessage(edit.targetTxId, walletAddress) == null) {
                    parkedGroupEdits.park(
                        "$walletAddress|${group.groupId}",
                        ParkedGroupEdit(
                            targetTxId = edit.targetTxId, text = edit.text, editTxId = txId, blockTime = blockTimestamp,
                            senderAddress = senderAddress, senderIdHex = parsed.senderId.toHexString(),
                            epoch = parsed.epoch, msgIdHex = parsed.msgId.toHexString(),
                        ),
                    )
                    return
                }
            }

            // Everything above passes for a copy of someone's payload in a new transaction too:
            // the signature doesn't cover the transaction. Each message id counts once, and it's
            // written down here, before any of the branches below acts on it (iOS 4f8e14bb).
            if (!claimMessageId(walletAddress, group.groupId, parsed.senderId.toHexString(), parsed.epoch, parsed.msgId.toHexString(), txId, blockTimestamp, pageBatch)) {
                Log.i("GroupRepository", "Dropped a replay in group ${group.groupId.take(12)}: tx ${txId.take(12)}")
                markGroupTxCompleted(walletAddress, txId)
                return
            }

            // Someone answering their invite: updates the member list, never a bubble and never a
            // notification (iOS bfe9f022). The sender is already proven and in the roster above.
            // Deleting the row clears one an older build stored as a message, when catch-up
            // re-serves it.
            val memberStatus = GroupMemberStatus.parseOrNull(plaintext)
            if (memberStatus != null) {
                applyMemberStatus(memberStatus, senderAddress, group.groupId, walletAddress, txId, blockTimestamp)
                database.groupDao().deleteMessage(txId, walletAddress)
                markGroupTxCompleted(walletAddress, txId)
                return
            }
            // Anything else they send means they're in, whether or not their answer got here.
            if (groupSecretStore.loadMemberStatuses(walletAddress)[group.groupId]?.get(senderAddress) != null) {
                setMemberStatus(GroupMemberStatus.JOINED, senderAddress, group.groupId, walletAddress)
            }
            // A member's answer that isn't a valid one: still never a bubble (MESSAGING.md).
            if (GroupMemberStatus.isHiddenEnvelope(plaintext)) {
                database.groupDao().deleteMessage(txId, walletAddress)
                markGroupTxCompleted(walletAddress, txId)
                return
            }

            // An edit is never a bubble either: it changes the message it names - if the editor
            // sent that message - and is otherwise dropped. Checked before reactions, exactly
            // like iOS's handleIncomingGroupMessage.
            val edit = com.kachat.app.util.MessageEdit.parseOrNull(plaintext)
            if (edit != null) {
                val target = database.groupDao().getMessage(edit.targetTxId, walletAddress)
                if (target != null && target.groupId == group.groupId && target.senderAddress == senderAddress &&
                    com.kachat.app.util.MessageEdit.isEditable(decryptEntity(target, bag, groupIdBytes)?.content)) {
                    val existing = database.messageEditDao().getEdit(edit.targetTxId, walletAddress)
                    // Newest by block time wins; our own in-flight edit is replaced by its outcome.
                    if (existing == null || existing.deliveryStatus != "sent" ||
                        existing.blockTimestamp <= blockTimestamp || existing.editTxId == txId) {
                        database.messageEditDao().upsertEdit(
                            com.kachat.app.models.MessageEditEntity(
                                targetTxId = edit.targetTxId, walletAddress = walletAddress, editorAddress = senderAddress,
                                text = com.kachat.app.util.MessageEdit.clip(edit.text), editTxId = txId,
                                blockTimestamp = blockTimestamp, groupId = group.groupId
                            )
                        )
                    }
                    markGroupTxCompleted(walletAddress, txId)
                }
                return
            }

            // Reactions are never shown as their own chat bubble - just attached to the message
            // they target - so intercept and route to the reactions table before this ever
            // becomes a GroupMessageEntity row. Our own outgoing reactions already apply their
            // local update at send time (sendGroupReaction), so this mainly covers incoming ones.
            val reaction = MessageReaction.parseOrNull(plaintext)
            if (reaction != null) {
                if (reaction.action == "add") {
                    // Same reaction txId already applied by another delivery path (live scan vs
                    // catch-up sync vs push-triggered sync) - must not notify a second time.
                    val alreadyApplied = database.reactionDao()
                        .getReaction(reaction.targetTxId, walletAddress, senderAddress)?.reactionTxId == txId
                    database.reactionDao().upsertReaction(
                        ReactionEntity(
                            targetTxId = reaction.targetTxId, walletAddress = walletAddress, reactorAddress = senderAddress,
                            emoji = reaction.emoji, reactionTxId = txId, blockTimestamp = blockTimestamp, groupId = group.groupId
                        )
                    )
                    // The remote push is the only banner source while push is active, foreground
                    // or background (iOS ChatService.localBannersEnabled): the FCM handler words
                    // this one with readGroupMessagePush. Only a device with no push banners here.
                    // NotificationHelper's txId dedupe additionally collapses a racing FCM push
                    // for the same reaction.
                    if (!alreadyApplied && senderAddress != walletAddress && !isBackfill(blockTimestamp, walletAddress) && !pushState.isActive &&
                        !wasReadPastQuantumSafe(group.groupId, parsed.epoch, blockTimestamp, walletAddress) &&
                        signedInAs(walletAddress)) {
                        val bannerText = groupReactionBannerText(group, reaction, senderAddress, walletAddress)
                        if (bannerText != null) {
                            notificationHelper.showGroup(
                                groupId = group.groupId,
                                title = group.name,
                                text = bannerText,
                                dedupeTxId = txId,
                                sender = senderAddress,
                                senderName = groupSenderLabel(senderAddress, walletAddress, group),
                            )
                        } else {
                            // Deliberate silence (muted reactor, or mentions-only group with a
                            // reaction to someone else's message). Claim the txId anyway so a
                            // racing FCM push for this same reaction can't post the banner this
                            // path just suppressed.
                            notificationHelper.claimWithoutNotifying(txId)
                        }
                    }
                } else {
                    database.reactionDao().deleteReaction(reaction.targetTxId, walletAddress, senderAddress)
                }
                countReaction(walletAddress, group.groupId, reaction.targetTxId, senderAddress, txId, blockTimestamp, isAdded = reaction.action == "add")
                markGroupTxCompleted(walletAddress, txId)
                return
            }

            // Past the Message retention setting it isn't kept, even if a walk of the whole stream
            // (a repair, a restore) brings it back (iOS 4f8e14bb).
            val retentionCutoff = settings.backupRetention.first().cutoffMillis(System.currentTimeMillis())
            if (blockTimestamp > 0 && retentionCutoff != null && blockTimestamp < retentionCutoff) {
                markGroupTxCompleted(walletAddress, txId)
                return
            }

            // Deleted on this device: the stream still carries it (iOS d7c56280).
            if (com.kachat.app.services.DeletedMessageLog.contains(context, txId, com.kachat.app.services.DeletedMessageLog.Kind.GROUP, walletAddress)) {
                markGroupTxCompleted(walletAddress, txId)
                return
            }

            val isOutgoing = senderAddress == walletAddress
            val entity = GroupMessageEntity(
                txId = txId, walletAddress = walletAddress, groupId = group.groupId, senderAddress = senderAddress,
                senderIdHex = parsed.senderId.toHexString(), epoch = parsed.epoch, msgIdHex = parsed.msgId.toHexString(),
                contentEncryptedHex = parsed.ciphertext.toHexString(), blockTimestamp = blockTimestamp, isOutgoing = isOutgoing, deliveryStatus = "sent"
            )
            // What follows the row going in (or not): run at once, or after the page's one write.
            suspend fun afterStored(inserted: Boolean) {
                // Stored now, or already stored: either way this tx never needs handling again.
                markGroupTxCompleted(walletAddress, txId)
                // The edits that were waiting for it, applied now it's here (iOS 1c54aa68 `applyParkedGroupEdits`).
                if (inserted) applyParkedGroupEdits(walletAddress, group.groupId, txId, senderAddress, plaintext)
                // inserted false means insertMessage's IGNORE conflict strategy dropped it as an
                // already-seen txId (e.g. catch-up re-fetching something the live scan already
                // processed), or the page's claim went to another transaction (a replay) - only notify
                // for a genuinely new, incoming (not our own) message.
                if (inserted && !isOutgoing) {
                    // Did its push come? (iOS e0ecf6ec `PushKindReliability.groups`)
                    if (judgePush) {
                        com.kachat.app.services.PushKindReliability.groups.noteFound(txId, blockTimestamp) { notificationHelper.pushArrived(it) }
                    }
                    // Two floors, because they catch different things. The wallet-level baseline
                    // covers history backfilled right after an account import. The per-group one
                    // covers being invited to a group that already has a life: its earlier messages
                    // are decryptable here (completeJoin archives older epochs rather than dropping
                    // them), arrive on an ordinary sync well after the wallet baseline, and would
                    // otherwise fire a banner each. group.createdAt is when THIS device learned about
                    // the group, preserved across roster and epoch updates by upsertGroup's copy(),
                    // so an add or remove cannot re-arm the flood. Two minutes of slack for clock skew
                    // between devices. Matches iOS's floor in maybePostGroupLocalNotification.
                    val backfill = isBackfill(blockTimestamp, walletAddress)
                    if (backfill || blockTimestamp < group.createdAt - 120_000L) {
                        // History being backfilled: silent - only live traffic notifies. Its read
                        // state is left alone: marking the group read as of now here wiped the
                        // unread count of live messages that came in before it (an old message
                        // turned up by a catch-up or a repair walk). A group never opened on this
                        // device gets its marker at the account's import moment instead, so the
                        // history before it doesn't count (iOS `seedImportReadMarker`).
                        if (backfill) {
                            database.groupDao().seedGroupReadMarker(group.groupId, walletAddress, settings.liveNotificationBaseline(walletAddress))
                        }
                        return
                    }
                    // One an older K couldn't open and read past: silent, and a group that was all read stays so.
                    if (wasReadPastQuantumSafe(group.groupId, parsed.epoch, blockTimestamp, walletAddress)) {
                        database.groupDao().keepGroupRead(group.groupId, walletAddress, txId, blockTimestamp)
                        return
                    }
                    // Served after the group was read, under its marker: unread all the same (iOS
                    // 46bde0ad `noteLateUnreadIfNeeded`, audit 2026-12-01-3 C2).
                    noteLateUnreadIfNeeded(walletAddress, group.groupId, txId, blockTimestamp)
                    // A message that @'s you: a row in Profile's bell, whatever the group's
                    // notification setting (iOS d089011f `recordMentionIfAny`).
                    recordMentionIfAny(group, senderAddress, walletAddress, plaintext, txId, blockTimestamp)
                    // Stored for its own account; no banner once another is signed in.
                    if (!signedInAs(walletAddress)) return
                    if (notificationHelper.isViewingGroup(group.groupId)) {
                        // Already looking at this group's thread right now - keep it marked read
                        // instead of letting the badge tick up for a message arriving live.
                        markGroupRead(group.groupId, walletAddress)
                    }
                    // The remote push is the only banner source while push is active, foreground or
                    // background (iOS ChatService.localBannersEnabled): the FCM handler words this one
                    // with readGroupMessagePush. Only a device with no push banners from here - and,
                    // while the app is open, this one too (iOS 428a797b `InAppBanner`): one banner per
                    // message (history caught up returned above).
                    if (notificationHelper.mayBannerLocally(pushState.isActive, blockTimestamp)) {
                        // A later part of a long voice note or multi-part photo: the note is one
                        // message, so only its first part to arrive rings (iOS 7c5c22e3).
                        val partKey = com.kachat.app.util.VoicePartGrouping.partKey(plaintext, "${group.groupId}|${parsed.senderId.toHexString()}")
                        val laterPart = partKey != null && !notificationHelper.claimPartBanner(partKey, txId)
                        val bannerText = if (laterPart) null else groupMessageBannerText(group, senderAddress, walletAddress, plaintext)
                        if (bannerText != null) {
                            notificationHelper.showGroup(
                                group.groupId, group.name, bannerText, dedupeTxId = txId,
                                sender = senderAddress, senderName = groupSenderLabel(senderAddress, walletAddress, group),
                            )
                        } else {
                            // Deliberate silence (muted sender, or mentions-only group and this message
                            // neither mentions us nor replies to us). Claim the txId anyway so a racing
                            // FCM push for this same message can't post the banner this path just
                            // suppressed.
                            notificationHelper.claimWithoutNotifying(txId)
                        }
                    }
                }
            }
            if (pageBatch != null) {
                pageBatch.collect(GroupBatchRow(entity, "$walletAddress|${group.groupId}|${entity.senderIdHex}|${entity.epoch}|${entity.msgIdHex}")) { afterStored(it) }
                return
            }
            val rowId = database.groupDao().insertMessage(entity)
            // Our own send, back from the chain: a row marked failed after the last run ended, or
            // still pending, has its delivered copy now.
            if (isOutgoing) database.groupDao().deletePlaceholders(walletAddress, group.groupId, entity.msgIdHex)
            afterStored(rowId != -1L)
            return
        }
        Log.w("GroupRepository", "Rejected gcomm: no local group matched blindedGroupId ${parsed.blindedGroupId.toHexString()}")
    }

    /** A page of incoming group messages, stored in one write at its end (iOS 1c54aa68 `GroupStore.performBatch`,
     *  audit 2026-12-10 M7). */
    private fun newGroupPage() = GroupPageBatch<GroupBatchRow>(
        write = { claims, rows -> writeGroupPage(claims, rows) },
        onFollowUpError = { Log.w("GroupRepository", "A stored group message's follow-up failed", it) },
    )

    /** The page's claims, then its rows in one Room transaction that does nothing but write: no settings,
     *  no notifications, no network inside it. True for each row that went in. */
    private suspend fun writeGroupPage(claims: List<GroupPageBatch.Claim>, rows: List<GroupBatchRow>): List<Boolean> {
        val lost = withContext(Dispatchers.IO) {
            try {
                val held = groupSeenMessages.claimAll(claims.map { GroupSeenMessageStore.ClaimRow(it.walletAddress, it.messageKey, it.groupId, it.txId, it.blockTime) })
                GroupPageBatch.lostClaimKeys(claims, held)
            } catch (e: android.database.SQLException) {
                // A store that can't be written mustn't cost the page (as claimMessageId).
                Log.w("GroupRepository", "Seen message id store failed: ${e.message}")
                emptySet()
            }
        }
        if (rows.isEmpty()) return emptyList()
        return database.withTransaction {
            rows.map { row ->
                if (row.claimKey in lost) {
                    Log.i("GroupRepository", "Dropped a replay in group ${row.entity.groupId.take(12)}: tx ${row.entity.txId.take(12)}")
                    return@map false
                }
                val inserted = database.groupDao().insertMessage(row.entity) != -1L
                // Our own send, back from the chain: its unsent placeholders go.
                if (row.entity.isOutgoing) database.groupDao().deletePlaceholders(row.entity.walletAddress, row.entity.groupId, row.entity.msgIdHex)
                inserted
            }
        }
    }

    /** Rows the live pass rejected, with when each was first seen (iOS 1c54aa68). */
    private val liveRejections = GroupLiveRejections()
    /** Edits that came before their message (iOS 1c54aa68 `groupEditsWaitingForTarget`). In memory. */
    private val parkedGroupEdits = GroupParkedEdits()

    /** The edits that were waiting for message [txId], applied now it's here: only its sender's,
     *  each message id once (the same claim as on arrival; iOS 1c54aa68 `applyParkedGroupEdits`). */
    private suspend fun applyParkedGroupEdits(walletAddress: String, groupId: String, txId: String, senderAddress: String, plaintext: String) {
        val matched = parkedGroupEdits.take("$walletAddress|$groupId", txId)
        if (matched.isEmpty() || !com.kachat.app.util.MessageEdit.isEditable(plaintext)) return
        for (edit in matched) {
            if (edit.senderAddress != senderAddress) continue
            if (!claimMessageId(walletAddress, groupId, edit.senderIdHex, edit.epoch, edit.msgIdHex, edit.editTxId, edit.blockTime)) {
                markGroupTxCompleted(walletAddress, edit.editTxId)
                continue
            }
            val existing = database.messageEditDao().getEdit(edit.targetTxId, walletAddress)
            if (existing == null || existing.deliveryStatus != "sent" || existing.blockTimestamp <= edit.blockTime || existing.editTxId == edit.editTxId) {
                database.messageEditDao().upsertEdit(
                    com.kachat.app.models.MessageEditEntity(
                        targetTxId = edit.targetTxId, walletAddress = walletAddress, editorAddress = edit.senderAddress,
                        text = com.kachat.app.util.MessageEdit.clip(edit.text), editTxId = edit.editTxId,
                        blockTimestamp = edit.blockTime, groupId = groupId
                    )
                )
            }
            markGroupTxCompleted(walletAddress, edit.editTxId)
        }
    }

    /** Whether a group message is a reply to one of [walletAddress]'s own: the stored original says
     *  so, never the envelope's `replyToSender`, which is the sender's own claim (iOS 1c54aa68
     *  `isPersonalMessage`, audits 2026-12-10-3 M2 and -5 M4). Not stored here: not a reply to you. */
    private suspend fun isReplyToMine(plaintext: String, groupId: String, walletAddress: String): Boolean {
        val replyToId = MessageReply.parseOrNull(plaintext)?.replyToId?.takeIf { it.isNotEmpty() } ?: return false
        if (replyToId.startsWith("pending_")) return false
        val original = database.groupDao().getMessage(replyToId, walletAddress) ?: return false
        if (original.groupId != groupId) return false
        return original.isOutgoing || original.senderAddress == walletAddress
    }

    /**
     * What a group message's banner says, or null when this group's notification rules keep it
     * quiet - one rule for both banner sources, the FCM handler and (with no push) the sync. Its
     * title is the sender, so it doesn't name them (iOS bbb15042, owner 2026-12-03).
     */
    private suspend fun groupMessageBannerText(group: GroupEntity, senderAddress: String, walletAddress: String, plaintext: String): String? {
        // Muting still lets the message show up in the thread (getMessages isn't filtered on mute,
        // only on hide) - it only skips the notification, same as iOS's mute (enforced there via
        // push-registration exclusion, which a push already on its way can outrun).
        // A hidden member ("stop seeing their messages") never notifies either: they're off the
        // push watch list, so the open app mustn't banner them (iOS 8cb4c88e
        // `quietMemberAddresses`, audit 2026-11-24 notifications).
        val isMuted = isQuietGroupMember(group.groupId, senderAddress)
        val mentionsOnly = group.groupId in settings.groupMentionsOnlyApplied.first()
        val silent = group.groupId in settings.groupSilent.first()
        // "Mentions me": an "@<full address>" mention. A .kas name no longer counts - K reads no
        // .kas names since 2026-11-23 (iOS 518fdc8c). Only evaluated when the group is
        // mentions-only (short-circuit).
        val mentionsMe = mentionsOnly && plaintext.contains("@$walletAddress")
        // The stored original is yours, not what the envelope claims (iOS 1c54aa68, audit 2026-12-10-5 M4).
        val isReplyToMe = mentionsOnly && !mentionsMe && isReplyToMine(plaintext, group.groupId, walletAddress)
        // Silent wins over everything else.
        if (silent || isMuted || (mentionsOnly && !mentionsMe && !isReplyToMe)) return null
        // A reply says its own words, a payment request or gift link is a card in the chat, and any
        // other envelope gets its placeholder: the same rule as a 1:1 banner (iOS
        // NotificationService.unwrapReplyText).
        // "@kaspa:qq…" mentions (the group wire format) read as names (iOS NotificationService
        // `mentionsAsNames`, 2026-11-24).
        return mentionsAsNames(com.kachat.app.util.dmNotificationText(plaintext, notificationHelper.dmNotificationLabels()), walletAddress)
    }

    /** Group text's `@<address>` mentions as the name this phone knows each one by: a contact's
     *  name, else their .kachat name (the names cache a push can read), else the short address
     *  (iOS NotificationService `mentionsAsNames`). */
    private suspend fun mentionsAsNames(text: String, walletAddress: String): String =
        com.kachat.app.util.UsernameMention.mentionsAsNames(text) { address ->
            val alias = com.kachat.app.models.KaChatBot.name(address) // iOS 7e0a520b
                ?: try { database.contactDao().getContact(address, walletAddress)?.alias?.trim() } catch (e: Exception) { null }
            alias?.takeIf { it.isNotEmpty() }
                ?: com.kachat.app.services.KnownKachatNames.name(context, address)
                ?: KaspaAddress.shortDisplay(address)
        }

    /**
     * What a group reaction's banner says, or null when the rules keep it quiet: "Reacted 👍 to
     * your message" / "... to a message", under the sender's name (iOS NotificationService
     * `reactionPreviewText(inGroup:)`). Muted members stay silent. In a mentions-only group, only a reaction to YOUR OWN
     * message notifies - it's as personal as a reply to you - while reactions to others' messages
     * stay silent there.
     */
    private suspend fun groupReactionBannerText(
        group: GroupEntity, reaction: com.kachat.app.util.MessageReactionContent, senderAddress: String, walletAddress: String
    ): String? {
        val target = database.groupDao().getMessage(reaction.targetTxId, walletAddress)
        val targetIsMine = target?.isOutgoing == true
        val isMuted = isQuietGroupMember(group.groupId, senderAddress)
        val silent = group.groupId in settings.groupSilent.first()
        val mentionsOnly = group.groupId in settings.groupMentionsOnlyApplied.first()
        if (silent || isMuted || (mentionsOnly && !targetIsMine)) return null
        val emoji = reaction.emoji.trim().takeIf { it.isNotEmpty() }
            ?: return com.kachat.app.util.tr(com.kachat.app.R.string.dm_notif_new_message)
        return com.kachat.app.util.tr(
            when {
                reaction.action != "add" -> com.kachat.app.R.string.rel_bell_removed_reaction
                targetIsMine -> com.kachat.app.R.string.rel_bell_reacted_to_your_message
                else -> com.kachat.app.R.string.notifbb_reacted_to_a_message
            },
            emoji,
        )
    }

    /** What the FCM handler learned from a `group_message` push by reading it (see [readGroupMessagePush]). */
    sealed class GroupMessagePush {
        /** [partKey]: set on a part of a long voice note or multi-part photo, keyed (group,
         *  sender, tag id, count) - only the first part to arrive rings (iOS 7c5c22e3).
         *  [title] is the group's name; [sender] wrote it, named [senderName]. */
        data class Banner(
            val groupId: String, val title: String, val text: String, val partKey: String? = null,
            val sender: String? = null, val senderName: String? = null,
        ) : GroupMessagePush()
        /** Read, and nothing to announce: an edit, a member's answer, or this group's rules. */
        object Silent : GroupMessagePush()
        /** No payload, a group this device doesn't hold yet, or it failed its checks. */
        object Unreadable : GroupMessagePush()
    }

    /**
     * Reads a `group_message` push off its own payload with the group secrets held here, with no
     * network (iOS NotificationService.decryptGroupMessage). The push is the only banner source
     * while push is active, and it can't wait on a catch-up: that may run out of time, or have
     * already stored this very message on an earlier pass. [payloadString] is the whole
     * `kchat:1:gcomm:` payload; storing the message stays with the sync.
     */
    suspend fun readGroupMessagePush(payloadString: String?): GroupMessagePush {
        if (payloadString.isNullOrBlank()) return GroupMessagePush.Unreadable
        return try {
            val walletAddress = walletManager.getActiveAccount()?.address ?: return GroupMessagePush.Unreadable
            val parsed = GroupCipher.parseGroupMessagePayload(payloadString) ?: return GroupMessagePush.Unreadable
            val hrp = walletAddress.substringBefore(":")
            for (group in database.groupDao().getGroupsOnce(walletAddress)) {
                val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
                val blindingKey = try { bag.blindingKey.hexToByteArray() } catch (e: Exception) { continue }
                val groupIdBytes = try { group.groupId.hexToByteArray() } catch (e: Exception) { continue }
                if (!GroupCipher.deriveBlindedGroupId(blindingKey, parsed.senderPubKey).contentEquals(parsed.blindedGroupId)) continue

                // The same checks as handleIncomingGroupMessage: a push is no more trusted than a row.
                val senderAddress = KaspaAddress.encode(hrp, 0x00, parsed.senderPubKey)
                if (membersOf(group).none { it.address == senderAddress }) return GroupMessagePush.Unreadable
                if (!GroupCipher.deriveSenderId(senderAddress).contentEquals(parsed.senderId)) return GroupMessagePush.Unreadable
                val aad = GroupCipher.buildMessageAAD(groupIdBytes, parsed.epoch, parsed.senderId, parsed.msgId)
                val signingPayload = GroupCipher.buildMessageSigningPayload(aad, parsed.ciphertext)
                if (!GroupCipher.verify(parsed.signature, signingPayload, parsed.senderPubKey)) return GroupMessagePush.Unreadable
                val root = groupRootEpochFor(parsed.epoch, bag, groupIdBytes)
                val plaintext = openGroupMessage(parsed.ciphertext, listOfNotNull(root), bag, groupIdBytes, parsed.epoch, parsed.senderId, parsed.msgId)
                    ?: return GroupMessagePush.Unreadable

                if (senderAddress == walletAddress) return GroupMessagePush.Silent
                // An edit changes an earlier bubble in place, and a member's answer only the list.
                // Nor does a call message: KaChat has no calls (iOS 7c5c22e3 NotificationService).
                // Nor a reaction whose emoji isn't one emoji: the app reads it as a removal
                // (iOS 5b7c772c isInvalidReaction).
                if (GroupMemberStatus.isHiddenEnvelope(plaintext) || com.kachat.app.util.MessageEdit.isEditEnvelope(plaintext) ||
                    com.kachat.app.util.CallSignal.isCallSignal(plaintext) || MessageReaction.isInvalidReaction(plaintext)
                ) {
                    return GroupMessagePush.Silent
                }
                val reaction = MessageReaction.parseOrNull(plaintext)
                val text = if (reaction != null) {
                    groupReactionBannerText(group, reaction, senderAddress, walletAddress)
                } else {
                    groupMessageBannerText(group, senderAddress, walletAddress, plaintext)
                }
                val partKey = com.kachat.app.util.VoicePartGrouping.partKey(plaintext, "${group.groupId}|${parsed.senderId.toHexString()}")
                if (text == null) return GroupMessagePush.Silent
                return GroupMessagePush.Banner(
                    group.groupId, group.name, text, partKey,
                    sender = senderAddress, senderName = groupSenderLabel(senderAddress, walletAddress, group),
                )
            }
            GroupMessagePush.Unreadable
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("GroupRepository", "Group push read failed: ${e.message}")
            GroupMessagePush.Unreadable
        }
    }

    /** A transaction's whole payload as text, read off chain (iOS fetchGroupChainPayload): a group
     *  photo or a big roster's root is over the push's 3.5 KB, so its push carries none. */
    suspend fun readChainPayload(txId: String): String? {
        val api = networkService.kaspaRestApi.value ?: return null
        val payloadHex = api.getTransactionPayload(txId).payload?.takeIf { it.isNotEmpty() } ?: return null
        return String(payloadHex.hexToByteArray(), Charsets.UTF_8)
    }

    /** [readChainPayload] for a control: its encrypted part, in the form a push's own payload has. */
    suspend fun readChainControlPayload(txId: String): String? {
        val prefix = "kchat:1:gctl:"
        val normalized = GroupCipher.normalizeControlPayload(readChainPayload(txId) ?: return null)
        return normalized.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
    }

    /** What the FCM handler learned from a `group_control` push by reading it (see [readGroupControlPush]). */
    sealed class GroupControlPush {
        /** An invite nobody has been told about: "You were invited". */
        data class Invite(val inviteKey: String, val groupName: String) : GroupControlPush()
        /** A root with nothing to announce: for a group held here (it just rotates its keys), a
         *  later one of an invite already waiting, or one you rejected. */
        object Quiet : GroupControlPush()
        /** Read, and not a root (an epoch notice, a photo, a marker of your own): delivered
         *  silently, left for the app (iOS 83806b3d; it used to ring with "Group update"). */
        object Update : GroupControlPush()
        /** No payload, or one this key can't open: it could be anything. */
        object Unreadable : GroupControlPush()
    }

    /**
     * Reads a `group_control` push off its own payload with the wallet key, with no network (iOS
     * NotificationService.decryptGroupControlForName), and files it the way the sync would - the
     * same bytes, so an invite is waiting in Message Requests by the time its banner is tapped.
     * [payloadHex] is the push's `enc_payload`: the hex of the sealed control.
     *
     * Once per invite, per admin: [NotificationHelper.showGroupInvite] holds that part, since an
     * invite a poll already held has not been announced yet and this push is what announces it.
     */
    suspend fun readGroupControlPush(payloadHex: String?, senderAddress: String, blockTime: Long, txId: String?): GroupControlPush {
        if (payloadHex.isNullOrBlank()) return GroupControlPush.Unreadable
        return try {
            val walletAddress = walletManager.getActiveAccount()?.address ?: return GroupControlPush.Unreadable
            val sealedBytes = payloadHex.hexToByteArray()
            val key = walletManager.getPrivateKeyBytes()
            // a quantum-safe group's keys (a box to this account's published key, or its own copy) first
            val quantumSafe = com.kachat.app.services.quantumsafe.QuantumSafeCipher.kind(sealedBytes)?.let {
                (com.kachat.app.services.quantumsafe.QuantumSafeReader.open(sealedBytes,
                    com.kachat.app.services.quantumsafe.QuantumSafeAccount.readerContext(walletManager, key, null))
                    as? com.kachat.app.services.quantumsafe.QuantumSafeReader.Outcome.Opened)?.plaintext?.let { KasiaCipher.strictUtf8(it) }
            }
            val plaintext = quantumSafe ?: run {
                val encrypted = KasiaCipher.EncryptedMessage.fromBytes(sealedBytes) ?: return GroupControlPush.Unreadable
                KasiaCipher.decrypt(encrypted, key)
            }
            // Lowercased as handleIncomingControlMessage does; a control that isn't a root fails here.
            val root = GroupCipher.rootPayloadFromJson(plaintext)?.let { candidate ->
                runCatching { candidate.copy(groupId = candidate.groupId.lowercase(), adminSigningPub = candidate.adminSigningPub.lowercase()) }.getOrNull()
            }
            // Before it's filed, which would change the answer.
            val inviteKey = root?.let { PendingGroupInvite.key(it.groupId, it.adminSigningPub) }
            val waitingBefore = inviteKey?.let { key -> groupSecretStore.loadInvites(walletAddress).firstOrNull { it.id == key } }

            handleIncomingControlMessage("kchat:1:gctl:$payloadHex", senderAddress, blockTime, txId)

            if (root == null || root.type != "gctl_root") return GroupControlPush.Update
            if (!GroupCipher.verifyRootPayload(root)) return GroupControlPush.Unreadable
            // Filing it applied every rule about who gets to invite you: if it isn't waiting now,
            // it's a group you hold, your own, one you rejected, or it left you out.
            val waiting = groupSecretStore.loadInvites(walletAddress).firstOrNull { it.id == inviteKey && it.rejected != true }
                ?: return GroupControlPush.Quiet
            if (database.groupDao().getGroup(root.groupId, walletAddress) != null) return GroupControlPush.Quiet
            // A later root of an invite already waiting: its first one was the announcement.
            if (waitingBefore != null && waitingBefore.roots.none { it.epoch == root.epoch }) return GroupControlPush.Quiet
            GroupControlPush.Invite(waiting.id, waiting.name)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.d("GroupRepository", "Group control push not readable: ${e.message}")
            GroupControlPush.Unreadable
        }
    }

    /** "wallet|txId" -> the invite a sync held from that control while push is active, unannounced,
     *  for the push that couldn't be read itself (see [inviteHeldByTx]). */
    private val invitesHeldByTx = java.util.concurrent.ConcurrentHashMap<String, GroupControlPush.Invite>()

    /** The invite [txId] brought in, if a sync has just held one from it and no banner has gone out. */
    fun inviteHeldByTx(txId: String): GroupControlPush.Invite? {
        val walletAddress = walletManager.getActiveAccount()?.address ?: return null
        return invitesHeldByTx["$walletAddress|$txId"]
    }

    /** [fromBlockScan]: [senderAddress] is only what the transaction's first output claims. */
    /** [owner]: as [handleIncomingGroupMessage]'s. Its key decrypts, never the key of the account
     *  signed in by now (audit 2026-11-27 D1). */
    suspend fun handleIncomingControlMessage(
        payloadString: String, senderAddress: String, blockTime: Long? = null, txId: String? = null,
        fromBlockScan: Boolean = false, owner: String? = null,
    ) {
        val walletAddress = owner ?: walletManager.getAddress()
        // Normally ignore our own echoed controls — EXCEPT the self-addressed recovery root
        // (sender == us, carries group_seed), which is how a seedless import rebuilds an admin
        // group. A non-recovery self-echo is dropped in completeJoin below.
        val isSelfSent = senderAddress == walletAddress
        val privateKey = keyOf(walletAddress)
        // Dual-read: strip whichever gctl root the payload carries (new kchat: or legacy).
        val prefix = when {
            payloadString.startsWith("kchat:1:gctl:") -> "kchat:1:gctl:"
            payloadString.startsWith("ciph_msg:1:gctl:") -> "ciph_msg:1:gctl:"
            else -> return
        }
        val hexPayload = payloadString.substring(prefix.length)
        val encryptedBytes = try { hexPayload.hexToByteArray() } catch (e: Exception) { return }
        // a quantum-safe group's: a box to this account's published key, or its own copy sealed with its words' key.
        // Which type it came as matters: the admin's own devices count only their own copy (type 3, which needs the
        // admin's words), never a box, which anyone can seal around a root the admin signed (iOS audit 2026-12-19)
        val openedKind: Int? = com.kachat.app.services.quantumsafe.QuantumSafeCipher.kind(encryptedBytes)
        val quantumSafePlain = openedKind?.let {
            val ctx = com.kachat.app.services.quantumsafe.QuantumSafeAccount.readerContext(walletManager, privateKey, null)
            (com.kachat.app.services.quantumsafe.QuantumSafeReader.open(encryptedBytes, ctx)
                as? com.kachat.app.services.quantumsafe.QuantumSafeReader.Outcome.Opened)?.plaintext?.let { b -> KasiaCipher.strictUtf8(b) }
        }
        val plaintext = quantumSafePlain ?: run {
            val encrypted = KasiaCipher.EncryptedMessage.fromBytes(encryptedBytes) ?: return
            try { KasiaCipher.decrypt(encrypted, privateKey) } catch (e: Exception) { return }
        }
        val openedQuantumSafe = quantumSafePlain != null

        // A self-addressed delete marker — honor ONLY our own (signed by + addressed to us).
        val tomb = GroupCipher.tombstonePayloadFromJson(plaintext)
        if (tomb != null && tomb.type == "gctl_tombstone") {
            val myPub = try { Schnorr.publicKeyXOnly(privateKey).toHexString() } catch (e: Exception) { null }
            if (tomb.signingPub == myPub && GroupCipher.verifyTombstonePayload(tomb)) {
                recordGroupTombstone(walletAddress, tomb.groupId, tomb.adminSigningPub, published = true)
                // A marker about another admin's offer of this id says nothing about the group held here.
                val held = database.groupDao().getGroup(tomb.groupId, walletAddress)
                if (held != null && (tomb.adminSigningPub == null || tomb.adminSigningPub.equals(held.adminXOnlyPubKeyHex, ignoreCase = true))) {
                    // Remove locally WITHOUT re-publishing (record already done above).
                    groupSecretStore.deleteBag(walletAddress, tomb.groupId)
                    completedGroupTxIds.clear()
                    database.groupDao().deleteMessagesForGroup(tomb.groupId, walletAddress)
                    database.reactionDao().deleteAllForGroup(tomb.groupId, walletAddress)
                    database.messageEditDao().deleteAllForGroup(tomb.groupId, walletAddress)
                    database.groupDao().deleteGroup(tomb.groupId, walletAddress)
                    forgetGroupHistoryRecords(walletAddress, tomb.groupId)
                }
            }
            return
        }
        // You accepted this group on another device, or before restoring these words. Honoured only
        // when signed by + addressed to us, like the delete marker above; the root may arrive
        // before or after it (iOS bfe9f022).
        val accept = GroupCipher.inviteAcceptPayloadFromJson(plaintext)
        if (accept != null && accept.type == "gctl_invite_accept") {
            val myPub = try { Schnorr.publicKeyXOnly(privateKey).toHexString() } catch (e: Exception) { null }
            if (accept.signingPub != myPub || !GroupCipher.verifyInviteAcceptPayload(accept)) return
            val key = PendingGroupInvite.key(accept.groupId, accept.adminSigningPub ?: return)
            groupSecretStore.updateInviteAnswers(walletAddress) { answers ->
                answers.copy(
                    accepted = if (key in answers.accepted) answers.accepted else answers.accepted + key,
                    published = if (key in answers.published) answers.published else answers.published + key,
                )
            }
            groupSecretStore.loadInvites(walletAddress).firstOrNull { it.id == key }
                ?.let { joinGroupInvite(walletAddress, it) }
            return
        }
        val removed = GroupCipher.removedPayloadFromJson(plaintext)
        if (removed != null && removed.type == "gctl_removed") {
            applyRemoval(removed, walletAddress)
            return
        }
        // An admin-set group photo — apply ONLY if signed by THIS group's known admin.
        val photo = GroupCipher.photoPayloadFromJson(plaintext)
        if (photo != null && photo.type == "gctl_photo") {
            val entity = database.groupDao().getGroup(photo.groupId, walletAddress) ?: return
            // The signature covers only the group and the photo, so a removed member could replay an
            // old one in a new transaction: the transaction must come from the admin's key too (iOS
            // 1c54aa68, audit 2026-12-10-5 L5). A blank sender passes, as for a root.
            if (!GroupCipher.rootSenderAllowed(senderAddress, entity.adminXOnlyPubKeyHex, com.kachat.app.util.KaspaNetwork.hrp)) {
                Log.w("GroupRepository", "Refused a photo for ${photo.groupId.take(12)} sent by someone other than its admin")
                return
            }
            // From the block scan that sender is only the first output: the inputs settle it.
            if (fromBlockScan && !isSelfSent && txId != null) {
                senderProofScope.launch {
                    if (networkService.chainHistory.provenSender(txId, senderAddress, walletAddress) != SenderProof.PROVEN) return@launch
                    if (!signedInAs(walletAddress)) return@launch
                    ingestRow("gctl", txId) { handleIncomingControlMessage(payloadString, senderAddress, blockTime, txId, owner = walletAddress) }
                }
                return
            }
            if (photo.signingPub == entity.adminXOnlyPubKeyHex && GroupCipher.verifyPhotoPayload(photo)) {
                // Ignore any photo control strictly older than the last one applied: re-walking
                // the control stream is a no-op, and can't bring back a line (iOS groupPhotoUpdatedAt).
                val appliedAtKey = "$walletAddress|${photo.groupId}"
                val appliedAt = photoAppliedAtPrefs.getLong(appliedAtKey, 0L)
                if (blockTime != null && blockTime > 0 && blockTime < appliedAt) return
                val newHex = photo.photo.ifEmpty { null }
                val changed = entity.photoHex != newHex
                // The same photo at the same time again is a no-op: no rewrite (iOS 1c54aa68, audit 2026-12-10-3 R1).
                if (!changed && blockTime != null && blockTime > 0 && blockTime == appliedAt) return
                // Over 300 KB, a photo isn't stored (iOS 47463893, audit 2026-12-17-2): on-chain group
                // photos are far smaller, and a row that big strains every read of the group.
                if (changed && !groupPhotoIsStorable(newHex)) {
                    Log.w("GroupRepository", "Group photo of ${(newHex?.length ?: 0) / 2} bytes not stored: over the 300 KB cap")
                    return
                }
                if (changed) database.groupDao().upsertGroup(entity.copy(photoHex = newHex))
                if (blockTime != null && blockTime > 0) photoAppliedAtPrefs.edit().putLong(appliedAtKey, blockTime).apply()
                // iMessage-style line for members (the admin emits its own in setGroupPhoto).
                if (changed) {
                    val who = if (entity.isAdmin) "You" else groupMemberLabel(entity.adminAddress, walletAddress, null)
                    insertGroupSystemMessage(photo.groupId, walletAddress,
                        if (newHex == null) "$who removed the group photo" else "$who changed the group photo",
                        stableKey = blockTime?.let { "photo_$it" })
                }
            }
            return
        }
        // The signature covers bytes, while everything remembered about a group is keyed by this
        // text: an uppercase copy of an id would read as one you never answered or deleted. A root
        // missing either field fails here rather than at verify.
        val rootPayload = GroupCipher.rootPayloadFromJson(plaintext)?.let { root ->
            runCatching { root.copy(groupId = root.groupId.lowercase(), adminSigningPub = root.adminSigningPub.lowercase()) }.getOrNull()
        }
        if (rootPayload != null && rootPayload.type == "gctl_root" && GroupCipher.verifyRootPayload(rootPayload)) {
            if (rootPayload.rosterSig != null || rootPayload.rosterVersion != null) {
                // The admin signed the name and members, so it doesn't matter who delivered them. One
                // that fails has been edited: it never falls back to the sender rule below.
                if (!GroupCipher.verifyRoster(rootPayload)) {
                    Log.w("GroupRepository", "Refused a root for ${rootPayload.groupId.take(12)} with a bad roster signature")
                    return
                }
            } else {
                if (!GroupCipher.rootSenderAllowed(senderAddress, rootPayload.adminSigningPub, com.kachat.app.util.KaspaNetwork.hrp)) {
                    Log.w("GroupRepository", "Refused a root for ${rootPayload.groupId.take(12)} sent by an address other than its admin")
                    return
                }
                // From the block scan that sender is only the first output, which whoever built
                // the transaction picks, and this root's roster rests on it. The inputs settle it;
                // if they can't yet, catch-up delivers the root again (iOS 4f8e14bb).
                if (fromBlockScan && !isSelfSent && txId != null) {
                    senderProofScope.launch {
                        if (networkService.chainHistory.provenSender(txId, senderAddress, walletAddress) != SenderProof.PROVEN) return@launch
                        if (!signedInAs(walletAddress)) return@launch
                        ingestRow("gctl", txId) { handleIncomingControlMessage(payloadString, senderAddress, blockTime, txId, owner = walletAddress) }
                    }
                    return
                }
            }
            if (isSelfSent && rootPayload.groupSeed == null) return // our own member-copy echo
            // Nobody joins a group by being added to it: a group this device doesn't hold waits in
            // Message Requests. Your own (the admin's recovery copy) just comes back, and so does one
            // you already said yes to: that admin's, not whoever else signs a root for this id.
            val isNewGroup = database.groupDao().getGroup(rootPayload.groupId, walletAddress) == null
            val myPub = try { Schnorr.publicKeyXOnly(privateKey).toHexString().lowercase() } catch (e: Exception) { null }
            // its keys came the quantum-safe way: that epoch is noted, below
            val wasQuantumSafe = !isNewGroup && isQuantumSafe(rootPayload.groupId, walletAddress)
            val isAdminHere = rootPayload.adminSigningPub == myPub
            val inviteKey = PendingGroupInvite.key(rootPayload.groupId, rootPayload.adminSigningPub)
            val isHeldInvite = isNewGroup && rootPayload.adminSigningPub != myPub &&
                inviteKey !in groupSecretStore.loadInviteAnswers(walletAddress).accepted
            // Anyone who knows the id can sign a root naming themselves admin and box it to you (iOS 75f61141, audit 2026-12-20 H1):
            // only the held group's own admin marks it quantum-safe. A held invite's note is kept under its admin, and moves to the
            // group when that invite is accepted ([joinGroupInvite]). As [completeJoin]: a held group with no admin takes the root's.
            val heldAdmin = database.groupDao().getGroup(rootPayload.groupId, walletAddress)?.adminXOnlyPubKeyHex?.lowercase()?.takeIf { it.isNotEmpty() }
            if (openedQuantumSafe && openedKind == (if (isAdminHere) com.kachat.app.services.quantumsafe.QuantumSafeCipher.SELF_SEALED
                    else com.kachat.app.services.quantumsafe.QuantumSafeCipher.BOX) &&
                (isHeldInvite || heldAdmin == null || heldAdmin == rootPayload.adminSigningPub)
            ) {
                val noteId = if (isHeldInvite) inviteKey else rootPayload.groupId
                // Anyone holding the admin's signed root can box it to you too, so only a box from the admin counts (iOS 02665da9,
                // audit 2027-01-01). A blank sender passes, as for a photo; the block scan's is settled by the inputs.
                if (!isAdminHere && !GroupCipher.rootSenderAllowed(senderAddress, rootPayload.adminSigningPub, com.kachat.app.util.KaspaNetwork.hrp)) {
                    Log.i("GroupRepository", "Root for ${rootPayload.groupId.take(12)} not boxed by its admin: not marked quantum-safe")
                } else if (!isAdminHere && fromBlockScan && txId != null && !QuantumSafeGroupEpochs.contains(noteId, rootPayload.epoch, walletAddress)) {
                    senderProofScope.launch {
                        if (networkService.chainHistory.provenSender(txId, senderAddress, walletAddress) != SenderProof.PROVEN) return@launch
                        if (!signedInAs(walletAddress)) return@launch
                        QuantumSafeGroupEpochs.note(noteId, rootPayload.epoch, walletAddress)
                        if (!isHeldInvite && !isNewGroup && !wasQuantumSafe && isQuantumSafe(rootPayload.groupId, walletAddress)) {
                            noteGroupTurnedQuantumSafe(rootPayload.groupId, walletAddress, rootPayload.epoch)
                        }
                    }
                } else {
                    QuantumSafeGroupEpochs.note(noteId, rootPayload.epoch, walletAddress)
                }
            }
            if (isHeldInvite) {
                holdGroupInvite(walletAddress, rootPayload, blockTime, txId)
                return
            }
            completeJoin(walletAddress, rootPayload, blockTime)
            rereadGroupsWithLateRoots(walletAddress, only = rootPayload.groupId)
            if (openedQuantumSafe && !isNewGroup && !wasQuantumSafe && isQuantumSafe(rootPayload.groupId, walletAddress)) {
                noteGroupTurnedQuantumSafe(rootPayload.groupId, walletAddress, rootPayload.epoch)
            }
        }
        // gctl_epoch is an advance-notice heads-up only (state updates on gctl_root arrival,
        // not on gctl_epoch) - no local state change needed here in the data layer.
    }

    // -------------------------------------------------------------------------
    // Group invites (Message Requests) - iOS bfe9f022, MESSAGING.md "Group invites"
    // -------------------------------------------------------------------------

    /** Bumped on every invite or member-status change, so the flows below re-read the store. */
    private val inviteRevision = MutableStateFlow(0)

    private fun inviteStateChanged() {
        inviteRevision.update { it + 1 }
    }

    /** Only one pass of sending answers at a time: each is a transaction. */
    private val groupAnswersMutex = kotlinx.coroutines.sync.Mutex()

    /** Invites waiting for an answer, newest first, leaving out any group this device has since
     *  come to hold (a backup restore brings joined groups back on its own). */
    fun getPendingGroupInvites(): Flow<List<PendingGroupInvite>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) {
                flowOf(emptyList())
            } else {
                combine(inviteRevision, database.groupDao().getGroups(address)) { _, groups ->
                    val held = groups.map { it.groupId }.toSet()
                    val removals = groupSecretStore.loadRemovals(address)
                    groupSecretStore.loadInvites(address)
                        // taken out again before answering
                        .filter { it.rejected != true && it.groupId !in held && (removals[it.id] ?: 0L) <= it.latest.epoch }
                        .sortedByDescending { it.invitedAt }
                }.flowOn(Dispatchers.Default)
            }
        }
    }

    /** Member address -> "invited" or "declined", when there's something to say: someone who
     *  joined is just a member, and so is someone with no invite on record (iOS inviteStatus). */
    fun getGroupInviteStatuses(groupId: String): Flow<Map<String, String>> {
        return walletManager.activeAddressFlow.flatMapLatest { address ->
            if (address == null) {
                flowOf(emptyMap())
            } else {
                inviteRevision.map {
                    groupSecretStore.loadMemberStatuses(address)[groupId].orEmpty()
                        .filterValues { it != GroupMemberStatus.JOINED }
                }
            }
        }
    }

    private suspend fun holdGroupInvite(walletAddress: String, payload: GroupCipher.GroupRootPayload, blockTime: Long?, txId: String?) {
        if (groupSecretStore.isTombstoned(walletAddress, payload.groupId, payload.adminSigningPub)) return
        // Audit 2026-12-05 M4: a name, members list or field far past what any client makes isn't
        // held (128 members, 256 bytes a field, as iOS f5def5c8).
        if (!com.kachat.app.services.GroupInviteLimits.rootFits(payload)) {
            Log.w("GroupRepository", "Refused an oversized invite root for ${payload.groupId.take(12)}")
            return
        }
        val me = walletAddress.lowercase()
        val includesMe = payload.members.any { it.lowercase() == me }
        val adminAddress = try {
            KaspaAddress.encode(walletAddress.substringBefore(":"), 0x00, payload.adminSigningPub.hexToByteArray())
        } catch (e: Exception) {
            ""
        }
        val key = PendingGroupInvite.key(payload.groupId, payload.adminSigningPub)
        var isNewInvite = false
        var takenBack = false
        var passedOver = false
        val removedAtEpoch = groupSecretStore.loadRemovals(walletAddress)[key] ?: 0L
        val isBlocked = adminAddress.lowercase() in chatRequestStore.state(walletAddress).blocked
        val known = if (adminAddress.isEmpty()) emptySet() else knownAdmins(walletAddress, groupSecretStore.loadInvites(walletAddress).map { it.adminAddress } + adminAddress)
        val wrote = groupSecretStore.updateInvites(walletAddress) { invites ->
            val existing = invites.firstOrNull { it.id == key }
            if (existing != null && existing.invitedAt >= (blockTime ?: existing.invitedAt) &&
                existing.roots.any { it.epoch == payload.epoch && it == payload }
            ) {
                // The same root read again (every live pass re-reads control) changes nothing, so
                // it never rewrites the store (iOS 1c54aa68, audit 2026-12-10-3 R1).
                invites
            } else if (existing != null) {
                // Later roots of the same invite, from the same admin: the group's history if you
                // join. One that leaves you out takes the invite back. A different admin's root for
                // this id is its own invite, so whoever got here first can't shut the real one out.
                // A signed roster isn't replaced by an unsigned or older one for the same epoch.
                val heldVersion = existing.roots.firstOrNull { it.epoch == payload.epoch }?.rosterVersion
                if (heldVersion != null && (payload.rosterVersion ?: 0L) < heldVersion) {
                    invites
                } else if (payload.epoch >= existing.latest.epoch && !includesMe) {
                    takenBack = true
                    invites - existing
                } else {
                    // Only the newest few roots by epoch (audit 2026-12-05 M4).
                    val roots = com.kachat.app.services.GroupInviteLimits.keptRoots(existing.roots.filterNot { it.epoch == payload.epoch } + payload)
                    val updated = existing.copy(roots = roots, invitedAt = maxOf(existing.invitedAt, blockTime ?: existing.invitedAt))
                    invites.map { if (it === existing) updated else it }
                }
            } else if (includesMe && adminAddress.isNotEmpty() && payload.epoch >= removedAtEpoch) {
                // (not when taken out of it again since: iOS e0b9b90f, audit 2027-01-02 M7)
                // Someone you rejected stays ignored, in groups too, and strangers' invites have limits. Passed over:
                // remembered, and read again once there's room or they're unblocked (iOS e0b9b90f, audit 2027-01-02 M3).
                val waiting = invites.filter { it.rejected != true }.map { it.adminAddress }
                if (isBlocked || !com.kachat.app.services.GroupInviteLimits.canHold(adminAddress, waiting) { it in known }) {
                    passedOver = true
                    invites
                } else {
                    isNewInvite = true
                    invites + PendingGroupInvite(
                        adminAddress = adminAddress,
                        invitedAt = blockTime ?: System.currentTimeMillis(),
                        roots = listOf(payload),
                    )
                }
            } else {
                invites
            }
        }
        if (passedOver) {
            Log.i("GroupRepository", "Passed over a group invite from ${adminAddress.takeLast(10)} for now")
            groupSecretStore.notePassedOverInvite(walletAddress, adminAddress)
        }
        if (!wrote) return
        inviteStateChanged()
        // Invited again later, it's news again.
        if (takenBack) notificationHelper.forgetGroupInviteAnnouncement(key)
        // Announced once, like the first message from someone new; history an import walks through
        // waits in Message Requests quietly. While push is active the push is what announces it
        // (iOS ChatService.localBannersEnabled), whichever of the two got here first.
        if (isNewInvite) {
            when {
                isBackfill(blockTime, walletAddress) || wasReadPastQuantumSafe(key, payload.epoch, blockTime, walletAddress) ->
                    notificationHelper.markGroupInviteAnnounced(key)
                !pushState.isActive -> notificationHelper.showGroupInvite(key, payload.name, dedupeTxId = txId)
                // K is open and found it before any push did, or none is coming: it rings from here, and a push after it
                // shows nothing (iOS e0b9b90f `announceInvite`, audit 2027-01-02 M9)
                txId != null && com.kachat.app.util.AppActiveGate.isActive &&
                    com.kachat.app.services.AddressActivityNotifier.isRecent(blockTime ?: 0L, System.currentTimeMillis()) &&
                    !com.kachat.app.services.PushArrivalRecord.arrived(context, txId) ->
                    notificationHelper.showGroupInvite(key, payload.name, dedupeTxId = txId)
                txId != null -> {
                    if (invitesHeldByTx.size >= 256) invitesHeldByTx.clear()
                    invitesHeldByTx["$walletAddress|$txId"] = GroupControlPush.Invite(key, payload.name)
                }
            }
        }
    }

    /** Those of [addresses] this account knows: a chat that isn't a request, or the admin of a group already shared (iOS
     *  e0b9b90f `isKnownAdmin`, audit 2027-01-02 M3). */
    private suspend fun knownAdmins(walletAddress: String, addresses: List<String>): Set<String> {
        val shared = database.groupDao().getGroupsOnce(walletAddress).mapTo(HashSet()) { it.adminAddress }
        return addresses.distinct().filterTo(HashSet()) { address ->
            address in shared || database.contactDao().getContact(address, walletAddress)
                ?.let { !chatRepositoryLazy.get().isMessageRequest(it, walletAddress) } == true
        }
    }

    /**
     * Every invite from the start, once one that was passed over would be held now. After an unblock too (iOS e0b9b90f
     * `readPassedOverInvites`, audit 2027-01-02 M3).
     */
    suspend fun readPassedOverInvites() {
        if (walletManager.isLoggedOut || com.kachat.app.services.WalletOnly.isOn) return
        val api = networkService.indexerApi.value ?: return
        val walletAddress = walletManager.getActiveAccount()?.address ?: return
        val passed = groupSecretStore.loadPassedOverInvites(walletAddress)
        if (passed.isEmpty()) return
        val waiting = groupSecretStore.loadInvites(walletAddress).filter { it.rejected != true }.map { it.adminAddress }
        val known = knownAdmins(walletAddress, passed + waiting)
        val blocked = chatRequestStore.state(walletAddress).blocked
        if (passed.none { it.lowercase() !in blocked && com.kachat.app.services.GroupInviteLimits.canHold(it, waiting) { a -> a in known } }) return
        if (!signedInAs(walletAddress)) return
        readLaneAgain(walletAddress, "gctl-recipient|${walletAddress.lowercase()}")
        // noted again by the walk for the ones that still can't be held
        groupSecretStore.clearPassedOverInvites(walletAddress)
        syncGroupControlByRecipient(api, walletAddress)
    }

    /**
     * Group invites and group traffic the ordinary reads went past (iOS e0b9b90f, owner 2027-01-02): the last [days] of what
     * admins sent, 3 of messages at most, for what the indexer listed late; and every invite from the start once one that was
     * passed over would be held now. On a pull and after K opens. False when it couldn't read it all.
     */
    suspend fun lookForInvitesAgain(days: Int): Boolean {
        if (walletManager.isLoggedOut || com.kachat.app.services.WalletOnly.isOn || IndexerHealth.isDown.value) return false
        val api = networkService.indexerApi.value ?: return false
        val walletAddress = walletManager.getActiveAccount()?.address ?: return false
        readPassedOverInvites()
        if (!signedInAs(walletAddress)) return false
        val now = System.currentTimeMillis()
        var page = maxOf(0L, now - days * LookBack.DAY_MS)
        val admins = database.groupDao().getGroupsOnce(walletAddress).map { it.adminAddress }.filter { it.isNotEmpty() }.distinct()
        for (pageIndex in 0 until 20) {
            val response = try {
                api.getGroupControlSince(GroupControlSinceBody(admins, walletAddress, page, LIVE_POLL_PAGE))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: retrofit2.HttpException) {
                // an indexer without this read: nothing more to do there
                if (e.code() == 404 || e.code() == 405 || e.code() == 501) break else return false
            } catch (e: Exception) {
                return false
            }
            if (!signedInAs(walletAddress)) return false
            val controls = response.controls.orEmpty()
            for (msg in controls) {
                val payloadString = reconstructPayloadString("kchat:1:gctl:", msg.messagePayload) ?: continue
                ingestRow("gctl", msg.txId) { handleIncomingControlMessage(payloadString, msg.sender, msg.blockTime, msg.txId, owner = walletAddress) }
            }
            if (controls.size < LIVE_POLL_PAGE) break
            val latest = response.latestBlockTime ?: controls.maxOf { it.blockTime }
            if (latest <= page) break
            page = latest
        }
        if (!signedInAs(walletAddress)) return false
        // (rows nobody here can read aren't a failed read)
        pollLiveGroupTraffic(onlyGroupId = null, includeControl = false, cursor = maxOf(0L, now - minOf(days, 3) * LookBack.DAY_MS), lookingBack = true)
        return signedInAs(walletAddress)
    }

    /** Accept: the group is joined now and its history comes in with the catch-up. The answer goes
     *  on chain, encrypted: to your own devices, and to the group as a status message. */
    suspend fun acceptGroupInvite(invite: PendingGroupInvite, onJoined: (() -> Unit)? = null) {
        val walletAddress = walletManager.getAddress()
        joinGroupInvite(walletAddress, invite)
        // the group is stored: it can open now, before the answer goes out (iOS 1c54aa68, audit 2026-12-10-4 M7)
        onJoined?.invoke()
        groupSecretStore.updateInviteAnswers(walletAddress) { answers ->
            answers.copy(
                accepted = if (invite.id in answers.accepted) answers.accepted else answers.accepted + invite.id,
                statusOutbox = if (invite.groupId in answers.statusOutbox) answers.statusOutbox else answers.statusOutbox + invite.groupId,
            )
        }
        publishGroupAnswers()
        // once more even when the running pass began reading just now: it may not know the group yet (iOS 953af3a1)
        runGroupCatchUp(force = true)
    }

    /** Newest root first, so the older ones only fill in history and nothing reads as a membership
     *  change. The invite goes last: until the join is stored, it is what holds the keys. A device
     *  holds one group per id, so another admin's offer of it goes too, unless it's only waiting to
     *  say you declined. */
    private suspend fun joinGroupInvite(walletAddress: String, invite: PendingGroupInvite) {
        // what its admin sent is read from the start again: with another group of theirs here it was read past while this one
        // was only an invite, its photo with it (iOS e0b9b90f, audit 2027-01-02 L10)
        readLaneAgain(walletAddress, "gctl|${invite.adminAddress.lowercase()}")
        for (root in invite.roots.sortedByDescending { it.epoch }) {
            // the epochs this admin's invite came quantum-safe in (noted under the invite, iOS 75f61141, audit 2026-12-20 H1)
            if (QuantumSafeGroupEpochs.contains(invite.id, root.epoch, walletAddress)) QuantumSafeGroupEpochs.note(invite.groupId, root.epoch, walletAddress)
            completeJoin(walletAddress, root, invite.invitedAt)
        }
        groupSecretStore.updateInvites(walletAddress) { invites ->
            invites.filterNot { it.groupId == invite.groupId && (it.rejected != true || it.id == invite.id) }
        }
        inviteStateChanged()
    }

    /** Reject: this admin's offer is never made again, here or after a restore (the same on-chain
     *  delete marker a deleted group publishes), and its members see you declined. The invite's keys
     *  stay only until that message has gone out, since they're what it's sent with. */
    suspend fun rejectGroupInvite(invite: PendingGroupInvite) {
        val walletAddress = walletManager.getAddress()
        if (groupSecretStore.loadInvites(walletAddress).none { it.id == invite.id }) return
        groupSecretStore.updateInvites(walletAddress) { invites ->
            invites.map { if (it.id == invite.id) it.copy(rejected = true) else it }
        }
        recordGroupTombstone(walletAddress, invite.groupId, invite.adminSigningPub, published = false)
        try { publishGroupTombstone(walletAddress, invite.groupId, invite.adminSigningPub) } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w("GroupRepository", "Group tombstone publish failed for ${invite.groupId.take(12)}", e)
        }
        publishGroupAnswers()
    }

    /** Sends every answer still owed. Each is a transaction, so one that can't go yet (no funds, no
     *  connection) waits for the next catch-up, like a delete marker. */
    private suspend fun publishGroupAnswers() {
        // Signed out: no spending (iOS has no current wallet then). Owed answers stay owed.
        if (walletManager.isLoggedOut) return
        if (!groupAnswersMutex.tryLock()) return
        try {
            val walletAddress = walletManager.getActiveAccount()?.address ?: return
            val privateKey = try { keyOf(walletAddress) } catch (e: Exception) { return }
            val selfXOnlyPub = xOnlyPubKeyOrNull(walletAddress) ?: return
            val signingPub = Schnorr.publicKeyXOnly(privateKey)

            // Every answer here is this account's: after a switch mid-run none of the rest goes
            // (iOS e0ecf6ec `stillOwner`, audit 2026-11-27 D3); they stay owed to it.
            val answers = groupSecretStore.loadInviteAnswers(walletAddress)
            for (key in answers.accepted) {
                if (!signedInAs(walletAddress)) return
                if (key in groupSecretStore.loadInviteAnswers(walletAddress).published) continue
                val parts = key.split(":")
                if (parts.size != 2) continue
                try {
                    val payload = GroupCipher.buildSignedInviteAcceptPayload(parts[0].hexToByteArray(), parts[1].hexToByteArray(), signingPub, privateKey)
                    sendControlPayload(GroupCipher.inviteAcceptPayloadToJson(payload), selfXOnlyPub, privateKey, walletAddress)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Signed out or switched: the rest stay owed to this account.
                    if (e is GroupSendAccountChangedException) return
                    Log.w("GroupRepository", "Group invite accept failed for ${key.take(12)}", e)
                    continue
                }
                groupSecretStore.updateInviteAnswers(walletAddress) { it.copy(published = it.published + key) }
            }
            for (groupId in groupSecretStore.loadInviteAnswers(walletAddress).statusOutbox) {
                if (!signedInAs(walletAddress)) return
                // Reserved BEFORE building/sending, atomically (see sendGroupMessage) - a msg_id
                // must never be reused even if the send itself later fails.
                val reserved = groupSecretStore.reserveNextCounter(walletAddress, groupId)
                if (reserved != null) {
                    val (bag, counter) = reserved
                    try {
                        sendMemberStatus(
                            walletAddress, privateKey,
                            GroupMemberStatus.JOINED, groupId, bag.groupRootEpoch, bag.blindingKey, bag.currentEpoch,
                            GroupCipher.buildMsgId(bag.deviceId.hexToByteArray(), counter),
                        )
                    } catch (e: Exception) {
                        if (e is kotlinx.coroutines.CancellationException) throw e
                    // Signed out or switched: the rest stay owed to this account.
                    if (e is GroupSendAccountChangedException) return
                        Log.w("GroupRepository", "Group joined status failed for ${groupId.take(12)}", e)
                        continue
                    }
                }
                groupSecretStore.updateInviteAnswers(walletAddress) { current ->
                    current.copy(statusOutbox = current.statusOutbox.filterNot { it == groupId })
                }
            }
            for (invite in groupSecretStore.loadInvites(walletAddress).filter { it.rejected == true }) {
                if (!signedInAs(walletAddress)) return
                val root = invite.latest
                try {
                    sendMemberStatus(
                        walletAddress, privateKey,
                        GroupMemberStatus.DECLINED, invite.groupId, root.groupRootEpoch, root.blindingKey, root.epoch,
                        GroupCipher.buildMsgId(GroupCipher.generateDeviceId(), 1),
                    )
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // Signed out or switched: the rest stay owed to this account.
                    if (e is GroupSendAccountChangedException) return
                    Log.w("GroupRepository", "Group declined status failed for ${invite.groupId.take(12)}", e)
                    continue
                }
                groupSecretStore.updateInvites(walletAddress) { invites -> invites.filterNot { it.id == invite.id } }
                inviteStateChanged()
            }
        } finally {
            groupAnswersMutex.unlock()
        }
    }

    /** One group message saying you joined or declined. Encrypted to the group like any message,
     *  and signed by you, so only members can read it and nobody can say it for you. The same
     *  sealing as [sendGroupMessage], with the keys passed in: a declined invite has no bag.
     *  [walletAddress] and [privateKey] are the ones [publishGroupAnswers] began with: read here,
     *  a switch mid-loop sealed this group's answer as the other account and sent it from there
     *  (audit 2026-11-27 D3). */
    private suspend fun sendMemberStatus(
        walletAddress: String, privateKey: ByteArray,
        status: String, groupId: String, rootHex: String, blindingKeyHex: String, epoch: Long, msgId: ByteArray,
    ) {
        if (!keyOf(walletAddress).contentEquals(privateKey)) throw accountChanged()
        val groupIdBytes = groupId.hexToByteArray()
        val senderXOnlyPub = Schnorr.publicKeyXOnly(privateKey)
        val senderId = GroupCipher.deriveSenderId(walletAddress)
        val ciphertext = GroupCipher.encryptMessage(GroupMemberStatus.encode(status), rootHex.hexToByteArray(), groupIdBytes, epoch, senderId, msgId)
        val aad = GroupCipher.buildMessageAAD(groupIdBytes, epoch, senderId, msgId)
        val signature = GroupCipher.sign(GroupCipher.buildMessageSigningPayload(aad, ciphertext), privateKey)
        val blindedGroupId = GroupCipher.deriveBlindedGroupId(blindingKeyHex.hexToByteArray(), senderXOnlyPub)
        val payloadString = GroupCipher.buildGroupMessagePayload(blindedGroupId, epoch, senderId, senderXOnlyPub, msgId, ciphertext, signature)
        sendSelfStash(walletAddress, payloadString)
    }

    private fun setMemberStatus(status: String?, address: String, groupId: String, walletAddress: String) {
        if (groupSecretStore.setMemberStatus(walletAddress, groupId, address, status)) inviteStateChanged()
    }

    /** A status message from [address]. "X joined" only reads as news while it's recent: history
     *  loaded by joining later updates the list and adds no lines. */
    private suspend fun applyMemberStatus(status: String, address: String, groupId: String, walletAddress: String, txId: String, blockTime: Long) {
        val changed = groupSecretStore.setMemberStatus(walletAddress, groupId, address, status)
        if (changed) inviteStateChanged()
        val isRecent = blockTime > 0 && System.currentTimeMillis() - blockTime < GROUP_SYSTEM_MESSAGE_LIFETIME_MS
        if (!changed || !isRecent || address == walletAddress) return
        val label = systemLineMember(address)
        insertGroupSystemMessage(
            groupId, walletAddress,
            if (status == GroupMemberStatus.JOINED) "$label joined the group" else "$label declined the invite",
            stableKey = "status_${txId.take(12)}",
        )
    }

    /** See [AppSettingsRepository.liveNotificationBaseline]: history older than this account's
     *  first sync on this device is backfill — kept read and silent. A null [blockTime]
     *  (live block scan, no timestamp in hand) always counts as live. [owner]: the account the
     *  row is filed under, which may no longer be the one signed in. */
    private suspend fun isBackfill(blockTime: Long?, owner: String? = null): Boolean {
        val walletAddress = owner ?: try { walletManager.getAddress() } catch (e: Exception) { return true }
        return (blockTime ?: Long.MAX_VALUE) < settings.liveNotificationBaseline(walletAddress)
    }

    /** Applies a verified gctl_root payload: creates or updates the local group secrets + roster. Refuses to downgrade to an older epoch than what's already stored (replay protection). */
    private suspend fun completeJoin(walletAddress: String, payload: GroupCipher.GroupRootPayload, blockTime: Long? = null) {
        // A tombstoned group must never be re-added — this makes a delete survive a seedless
        // re-import against the recovery invite.
        if (groupSecretStore.isTombstoned(walletAddress, payload.groupId, payload.adminSigningPub)) return
        // The signature only proves the payload agrees with itself (see verifyRootPayload): anyone
        // who knows a group id can sign a root naming themselves admin. A group this device holds
        // keeps the admin it has, or a removed member could take it over with a higher epoch
        // (iOS bfe9f022).
        val knownAdmin = database.groupDao().getGroup(payload.groupId, walletAddress)?.adminXOnlyPubKeyHex
        if (!knownAdmin.isNullOrEmpty() && !knownAdmin.equals(payload.adminSigningPub, ignoreCase = true)) {
            Log.w("GroupRepository", "Refused a root for ${payload.groupId.take(12)} signed by a different admin")
            return
        }
        val existingBag = groupSecretStore.loadBag(walletAddress, payload.groupId)
        if (existingBag != null && existingBag.currentEpoch > payload.epoch) {
            // A root for an OLDER epoch is not an attack to drop on the floor - it is history
            // this device may no longer hold. Archiving it is strictly additive (currentEpoch and
            // the current root are untouched, so there is no downgrade), and it is what makes
            // re-walking the control stream actually repair a thread: without it a refresh
            // re-downloads pre-rotation ciphertext it still has no key for, which is why
            // refreshing appeared to do nothing.
            val archived = existingBag.previousRoots?.get(payload.epoch)
            if (payload.groupRootEpoch.isNotBlank() && !archived.isNullOrBlank() && archived != payload.groupRootEpoch) {
                keepReplacedRoot(walletAddress, payload)
            } else if (payload.groupRootEpoch.isNotBlank() && archived != payload.groupRootEpoch) {
                groupSecretStore.updateBag(walletAddress, payload.groupId) { current ->
                    current?.takeIf { it.currentEpoch > payload.epoch }?.let {
                        it.copy(previousRoots = it.previousRoots.orEmpty() + (payload.epoch to payload.groupRootEpoch))
                    }
                }
                refreshRejections?.let { it.epochRootsArchived++ }
                Log.i("GroupRepository", "Archived epoch ${payload.epoch} root for a group whose bag is newer")
            }
            return
        }
        // After a signed roster, an unsigned or older one can't change the name or members. A newer
        // epoch's keys still count, since only the admin can sign those: an admin device on an older
        // app would otherwise cut every member off from the group's new messages.
        // Only for a group this phone holds: keys kept without it have a version above the one on the admin's own newest copy
        // (each member's copy took a newer one), so none of the admin's groups came back (iOS 02665da9, audit 2027-01-01 H1).
        val pinned = existingBag?.rosterVersion
        val held = if (pinned != null && (payload.rosterVersion ?: 0L) < pinned) {
            database.groupDao().getGroup(payload.groupId, walletAddress)
        } else null
        if (existingBag != null && held != null) {
            if (payload.epoch <= existingBag.currentEpoch) {
                Log.w("GroupRepository", "Refused a root for ${payload.groupId.take(12)} with no newer signed roster")
                // its keys may still be ones messages went out under
                keepReplacedRoot(walletAddress, payload)
                return
            }
            applyRootPayload(
                walletAddress,
                payload.copy(members = membersOf(held).map { it.address }, name = held.name, rosterVersion = null, rosterSig = null),
                blockTime,
            )
            return
        }
        applyRootPayload(walletAddress, payload, blockTime)
    }

    /** A second root for an epoch this phone has one for ([com.kachat.app.services.GroupBag.replacedRoots]): what was sent under it was turned away,
     *  so it's read again. */
    private fun keepReplacedRoot(walletAddress: String, payload: GroupCipher.GroupRootPayload) {
        var kept: GroupBag? = null
        groupSecretStore.updateBag(walletAddress, payload.groupId) { current ->
            current?.withReplacedRoot(payload.groupRootEpoch, payload.epoch).also { kept = it }
        }
        val bag = kept ?: return
        groupsAwaitingRoot.awaiting(walletAddress, payload.groupId, payload.epoch, bag.currentEpoch)
        Log.i("GroupRepository", "Kept another root of epoch ${payload.epoch} for ${payload.groupId.take(12)}")
    }

    /** Stores a root [completeJoin] has let through: the group's secrets, roster and name. */
    private suspend fun applyRootPayload(walletAddress: String, payload: GroupCipher.GroupRootPayload, blockTime: Long?) {
        // The account this root is filed under, still signed in: a switch between the decrypt and
        // here filed one account's group under the other (audit 2026-11-27 D1).
        val myKey = keyOf(walletAddress)

        // Admin self-recovery: a self-addressed root carries the group seed. Trust it ONLY if it
        // re-derives the SIGNED group_id + blinding_key (that binding authenticates the otherwise
        // unsigned seed). When valid, this is our own group and we hold admin secrets again.
        var recoveredSeedHex: String? = null
        val seedHex = payload.groupSeed
        val myXOnlyPubHex = try { Schnorr.publicKeyXOnly(myKey).toHexString() } catch (e: Exception) { null }
        if (seedHex != null && myXOnlyPubHex != null && payload.adminSigningPub == myXOnlyPubHex) {
            try {
                val seed = seedHex.hexToByteArray()
                val derivedId = GroupCipher.deriveGroupId(seed).toHexString()
                val derivedBlinding = GroupCipher.deriveBlindingKey(seed, payload.groupId.hexToByteArray()).toHexString()
                if (derivedId == payload.groupId && derivedBlinding == payload.blindingKey) recoveredSeedHex = seedHex
            } catch (e: Exception) { recoveredSeedHex = null }
        }
        val seedToKeep = recoveredSeedHex

        // Built from the bag as stored at the moment of writing, in one step: one read earlier
        // could carry an older msgCounter back over a send that reserved a newer one.
        var existingBag: GroupBag? = null
        var superseded = false
        // A root re-delivered unchanged (every live pass re-reads control) writes nothing (iOS
        // 1c54aa68, audit 2026-12-10-2 M8).
        var bagUnchanged = false
        // another root for the same epoch: messages went out under the one it replaces too (iOS 02665da9, M3)
        var replacesRoot = false
        groupSecretStore.updateBag(walletAddress, payload.groupId) { previous ->
            existingBag = previous
            // completeJoin checked the epoch against an earlier read; never downgrade on this one.
            if (previous != null && previous.currentEpoch > payload.epoch) {
                superseded = true
                return@updateBag null
            }
            // device_id is persistent per device - preserve it across epoch-rotation updates to an
            // already-joined group; only a genuinely first-time join mints a new one. msgCounter
            // resets to 0 only when the epoch actually advances - a same-epoch re-send of the root
            // (e.g. `renameGroup`, which doesn't rotate the epoch, or any other duplicate delivery)
            // must NOT reset it, since a msg_id must never be reused - resetting here would let this
            // device's next send collide with a counter value it already used earlier in the same
            // epoch. groupSeed is preserved defensively in case this device somehow already held
            // admin secrets for this group.
            val deviceId = previous?.deviceId ?: GroupCipher.generateDeviceId().toHexString()
            val preservedCounter = if (previous != null && previous.currentEpoch == payload.epoch) previous.msgCounter else 0L
            // Archive the root being replaced. This is THE line that keeps a non-admin member's
            // history: without it, a rotated root made every message from the previous epoch
            // undecryptable and the thread rendered empty from that moment on.
            val carriedRoots = previous?.let {
                if (it.currentEpoch != payload.epoch && it.groupRootEpoch.isNotBlank()) {
                    it.previousRoots.orEmpty() + (it.currentEpoch to it.groupRootEpoch)
                } else {
                    it.previousRoots.orEmpty()
                }
            } ?: emptyMap()
            val applied = GroupBag(
                groupId = payload.groupId, groupSeed = seedToKeep ?: previous?.groupSeed, groupRootEpoch = payload.groupRootEpoch,
                blindingKey = payload.blindingKey, currentEpoch = payload.epoch, deviceId = deviceId, msgCounter = preservedCounter,
                selfInviteEpoch = if (seedToKeep != null) payload.epoch else previous?.selfInviteEpoch,
                previousRoots = carriedRoots.ifEmpty { null },
                rosterVersion = payload.rosterVersion ?: previous?.rosterVersion,
                replacedRoots = previous?.replacedRoots,
            )
            val withReplaced = previous?.takeIf { it.currentEpoch == payload.epoch }?.let { applied.withReplacedRoot(it.groupRootEpoch, payload.epoch) }
            replacesRoot = withReplaced != null
            val next = withReplaced ?: applied
            if (previous != null && previous.copy(previousRoots = previous.previousRoots?.ifEmpty { null }) == next) {
                bagUnchanged = true
                return@updateBag null
            }
            next
        }
        if (superseded) return
        if (replacesRoot) groupsAwaitingRoot.awaiting(walletAddress, payload.groupId, payload.epoch, payload.epoch)

        val members = payload.members.mapNotNull { address ->
            val xOnlyPub = xOnlyPubKeyOrNull(address) ?: return@mapNotNull null
            GroupMember(address = address, xOnlyPubKeyHex = xOnlyPub.toHexString(), isAdmin = xOnlyPub.toHexString() == payload.adminSigningPub)
        }
        val adminAddress = try {
            KaspaAddress.encode(com.kachat.app.util.KaspaNetwork.hrp, 0x00, payload.adminSigningPub.hexToByteArray())
        } catch (e: Exception) {
            members.firstOrNull { it.isAdmin }?.address ?: ""
        }

        // Membership diff for iMessage-style system lines: capture the roster we held BEFORE this
        // root updates it, so a receiving member sees "X was added"/"Y was removed" when the admin
        // rotates the key. Skipped on a first-time join (no false "added" storm for the members who
        // were already there when we joined), and on a group with no keys (iOS applyRootPayload):
        // it has lost them, and the first root back may be an old one from the walk that restores
        // them, so what's stored is no baseline to report changes from.
        val existingEntity = database.groupDao().getGroup(payload.groupId, walletAddress)
        val backfill = isBackfill(blockTime, walletAddress)
        val previousForDiff = existingEntity?.takeIf { existingBag != null }
        val previousRosterForDiff: List<GroupMember>? = previousForDiff?.let(::membersOf)
        // Nothing changed at all: no save, no system line, no list update (M8). The group keeps
        // its first createdAt either way (below).
        if (bagUnchanged && previousForDiff != null && previousRosterForDiff != null && sameGroupAsRoot(
                previousForDiff.name, previousForDiff.adminAddress, previousForDiff.adminXOnlyPubKeyHex, previousForDiff.currentEpoch,
                previousForDiff.isAdmin, previousRosterForDiff,
                payload.name, adminAddress, payload.adminSigningPub, payload.epoch, walletAddress == adminAddress, members,
            )
        ) return

        val entity = GroupEntity(
            groupId = payload.groupId, walletAddress = walletAddress, name = payload.name, adminAddress = adminAddress,
            adminXOnlyPubKeyHex = payload.adminSigningPub, currentEpoch = payload.epoch, isAdmin = walletAddress == adminAddress,
            membersJson = gson.toJson(members),
            // upsertGroup is a whole-row REPLACE and this path builds a fresh entity (it can't use
            // entity.copy() - there may be no existing row), so read state and creation time must
            // carry over explicitly. Without this, every received root (rename, roster change,
            // epoch rotation, recovery root) reset lastReadAt to null and flipped the whole
            // thread's messages back to unread. A backfilled first-time join (group re-discovered
            // during an import's history sync) is marked read at the import moment, so restored
            // history never surfaces as an unread badge but what arrived after it still does
            // (iOS `seedImportReadMarker`) - only a genuinely live invite stays null ("new group"
            // badge).
            createdAt = existingEntity?.createdAt ?: System.currentTimeMillis(),
            lastReadAt = existingEntity?.lastReadAt ?: if (backfill) settings.liveNotificationBaseline(walletAddress) else null,
            // Group photo rides a separate gctl_photo control, not the root - preserve any we hold.
            photoHex = existingEntity?.photoHex
        )
        database.groupDao().upsertGroup(entity)

        previousRosterForDiff?.let { prev ->
            recordFormerMembers(walletAddress, payload.groupId, prev, members, lastEpoch = if (payload.epoch > 0) payload.epoch - 1 else 0L, removedAt = blockTime ?: 0L)
            emitMembershipSystemMessages(payload.groupId, walletAddress, prev, members)
        }
        // iMessage-style rename line for members (the admin emits its own in renameGroup).
        if (previousForDiff != null && previousForDiff.name != payload.name) {
            val who = if (walletAddress == adminAddress) "You" else groupMemberLabel(adminAddress, walletAddress, null)
            val text = "$who changed the group name to \"${payload.name}\""
            insertGroupSystemMessage(payload.groupId, walletAddress, text, stableKey = blockTime?.let { "${it}_${text.hashCode()}" })
        }
    }

    // -------------------------------------------------------------------------
    // Catch-up sync (indexer-backed, for when the device wasn't actively block-scanning)
    // -------------------------------------------------------------------------

    /**
     * Fetches missed `gcomm`/`gctl` history from the indexer, so a device that wasn't actively
     * block-scanning while away (backgrounded, killed, or just closed) still catches up. Runs
     * three kinds of sync object, each with its own persisted opaque cursor (see
     * [GroupSyncCursorEntity]):
     *  - `gcomm` per known group member (`blinded_group_id` is per-sender, not per-group, so this
     *    queries once per member, using their blinded id recomputed from the group's shared
     *    blindingKey).
     *  - `gctl` by admin address, for groups already joined.
     *  - `gctl` by our own wallet address (recipient-addressed) - runs unconditionally, even with
     *    zero local groups, since this is what actually discovers "you were added to a group"
     *    without needing to already know the admin. This replaced the indexer's old
     *    fan-out-to-every-device push fallback for that same case.
     */
    private val catchUpMutex = kotlinx.coroutines.sync.Mutex()
    private val catchUpQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    /** The wallet and time of the last catch-up that got past its guards, for a push's
     *  coalescing (audit 2026-11-25 N10). */
    @Volatile
    private var lastCatchUpDone: Pair<String, Long>? = null

    /**
     * [syncGroups], one at a time: a request during one queues exactly one more, and any further
     * request while that one waits is already covered by it. Opening a group runs this at once
     * (iOS 360e5d2 runGroupCatchUp), so a thread opened from a tapped notification shows what
     * arrived while the app was away without two full syncs running side by side.
     *
     * [skipIfDoneWithinMs]: nothing to do when a catch-up for this wallet finished that recently,
     * checked again once the lock is ours, so a burst of pushes runs one (audit 2026-11-25 N10).
     *
     * Not queued while the running pass hasn't begun reading: it reads what this asks for (iOS 953af3a1, audit 2026-12-21 B1:
     * back from the background after a group push, the app, the push and the group opened from it each asked, and each made
     * another full pass). [recent]: a pass that began reading within [CATCH_UP_COVERS_MS] covers it too, only while K is
     * active: for opening a group, whose own poll reads it from then on. [force]: once more all the same (a group just joined).
     */
    suspend fun runGroupCatchUp(skipIfDoneWithinMs: Long = 0L, force: Boolean = false, recent: Boolean = false) {
        if (catchUpDoneWithin(skipIfDoneWithinMs)) return
        if (!force) {
            val wallet = walletManager.getActiveAccount()?.address
            if (wallet != null && groupCatchUpCovers(
                    catchUpRunningFor, catchUpReadAt, lastCatchUpReadAt, wallet, recent,
                    com.kachat.app.util.AppActiveGate.isActive, System.currentTimeMillis(),
                )
            ) return
        }
        val queued = catchUpMutex.isLocked
        if (queued && !catchUpQueued.compareAndSet(false, true)) return
        try {
            catchUpMutex.lock()
        } catch (e: kotlinx.coroutines.CancellationException) {
            // A push's budget ran out while it waited: the next request may queue again.
            if (queued) catchUpQueued.set(false)
            throw e
        }
        try {
            catchUpQueued.set(false)
            if (catchUpDoneWithin(skipIfDoneWithinMs)) return
            syncAllGroupsLocked()
        } finally {
            catchUpMutex.unlock()
        }
    }

    private fun catchUpDoneWithin(ms: Long): Boolean =
        catchUpIsFresh(lastCatchUpDone, walletManager.getActiveAccount()?.address, System.currentTimeMillis(), ms)

    /**
     * The full catch-up, waiting its turn behind one already running. Every caller goes through
     * the one lock: two runs side by side could each broadcast the same self-invite or tombstone
     * backfill, since the bag is updated only once the send returns (audit 2026-11-25 S10).
     */
    suspend fun syncGroups() {
        catchUpMutex.withLock { syncAllGroupsLocked() }
    }

    private suspend fun syncAllGroupsLocked() {
        val runningFor = walletManager.getActiveAccount()?.address
        catchUpRunningFor = runningFor
        catchUpReadAt = null
        try {
            if (runningFor != null) catchUpFailures.begin(runningFor)
            val wallet = syncAllGroups() ?: return
            lastCatchUpDone = wallet to System.currentTimeMillis()
            catchUpFailures.finished(wallet)
        } catch (e: kotlinx.coroutines.CancellationException) {
            // a push's time ran out midway: not everything was read
            if (runningFor != null && signedInAs(runningFor)) catchUpFailures.failed(runningFor)
            throw e
        } finally {
            val readAt = catchUpReadAt
            if (runningFor != null && readAt != null) lastCatchUpReadAt = runningFor to readAt
            catchUpRunningFor = null
            catchUpReadAt = null
        }
    }

    /** The wallet the running catch-up is for, and when it began reading (null before it has); and the wallet and time the
     *  last finished one began reading (iOS 953af3a1 `catchUpSyncRun`, `catchUpSyncReadAt`, `lastCatchUpSyncReadAt`, B1). */
    @Volatile private var catchUpRunningFor: String? = null
    @Volatile private var catchUpReadAt: Long? = null
    @Volatile private var lastCatchUpReadAt: Pair<String, Long>? = null

    private val catchUpFailures = GroupCatchUpFailures()

    /** How many catch-ups in a row couldn't read everything; 0 when the last one did (iOS e0b9b90f, audit 2027-01-02 M6). */
    fun catchUpFailuresInARow(): Int = catchUpFailures.inARow(walletManager.getActiveAccount()?.address)

    /** When the all-groups live pass last read everything it asked for, set by [GroupScanningService] (iOS 1c54aa68
     *  `lastCompletedLivePassAt`); null while it doesn't run. */
    @Volatile var lastCompletedLivePassAt: Long? = null

    /**
     * Opening a group: what arrived while the app was away, now (iOS `enterGroup`). Not when the live pass completed within the
     * beat (it read every group's new messages, and the whole catch-up is about 2N+1 indexer reads: iOS audit 2026-12-20,
     * Battery 4), nor when a catch-up running or just done read it ([runGroupCatchUp]'s `recent`, audit 2026-12-21 B1).
     */
    suspend fun runGroupCatchUpOnOpen() {
        // the last one couldn't read it all: again, whatever the live pass says (iOS e0b9b90f, audit 2027-01-02 M6)
        if (catchUpFailuresInARow() > 0) {
            runGroupCatchUp()
            return
        }
        val livePassAt = lastCompletedLivePassAt
        if (livePassAt != null && System.currentTimeMillis() - livePassAt in 0 until com.kachat.app.services.ForegroundBeat.intervalMs) return
        runGroupCatchUp(recent = true)
    }

    /**
     * A `group_message` push's catch-up, after its banner (audit 2026-11-25 N10, S6). It used to
     * run the full [syncGroups] - every group, every member lane, the backfills - for every push.
     * A push read here names its group, so only that group's lanes are asked, in one batched
     * `since` read, to store the message. One that couldn't be read may be from a group this
     * device hasn't got the keys of yet, so that one still runs the full catch-up, coalesced so a
     * burst runs it once.
     */
    suspend fun catchUpAfterGroupMessagePush(blindedGroupIdHex: String?, read: GroupMessagePush) {
        // A group push reached the phone: groups' push works (iOS e0ecf6ec
        // `PushKindReliability.groups.notePush`).
        com.kachat.app.services.PushKindReliability.groups.notePush()
        val groupId = when (read) {
            is GroupMessagePush.Banner -> read.groupId
            GroupMessagePush.Silent -> blindedGroupIdHex?.let { runCatching { findGroupByBlindedId(it) }.getOrNull()?.groupId }
            GroupMessagePush.Unreadable -> null
        }
        if (groupId != null && !IndexerHealth.isDown.value) {
            val since = System.currentTimeMillis() - PUSH_CATCH_UP_LOOKBACK_MS
            when (val poll = pollLiveGroupTraffic(onlyGroupId = groupId, includeControl = false, cursor = since)) {
                // Stored, or nothing learned (offline): the foreground catch-up brings it. A row
                // rejected for a missing root or roster entry needs the control the full catch-up
                // reads first (iOS 1c54aa68, audit 2026-12-10-2 R1).
                is LiveGroupPoll.Answered -> if (poll.complete) return
                LiveGroupPoll.Failed -> return
                LiveGroupPoll.Unsupported -> Unit
            }
        }
        runGroupCatchUp(skipIfDoneWithinMs = PUSH_CATCH_UP_COALESCE_MS)
    }

    /** What one live pass against the indexer's `since` reads learned. */
    sealed class LiveGroupPoll {
        /** The indexer has no `since` reads (404/405/501): stop asking this session, keep the stream. */
        object Unsupported : LiveGroupPoll()
        /** Answered; [newest] is where the next pass on this cursor reads from. [complete]: there
         *  was something to read (false with no group keys yet, iOS e0ecf6ec). */
        data class Answered(val newest: Long, val complete: Boolean = true) : LiveGroupPoll()
        /** Nothing learned (no indexer yet, a network error): the cursor stays where it was. */
        object Failed : LiveGroupPoll()
    }

    /**
     * One pass of live group delivery (iOS a56fb98 pollIndexerForLiveGroupTraffic): the messages of
     * [onlyGroupId] - or of every group when null - newer than [cursor], and control too when
     * [includeControl]. Rows go through the same ingest as the catch-up sync and the block scan,
     * which dedupe by txId, so the deliberate overlap between passes is harmless.
     *
     * Each pass starts [LIVE_POLL_REWIND_MS] before its cursor: the indexer's clock and a reorg both
     * move. A full page is followed straight away from its `latestBlockTime`.
     */
    suspend fun pollLiveGroupTraffic(
        onlyGroupId: String?,
        includeControl: Boolean,
        cursor: Long,
        /** Push watches every group: a message this pass finds itself should have had a push
         *  (iOS e0ecf6ec `judgingGroupPushes`, [com.kachat.app.services.PushKindReliability]). */
        judgePushes: Boolean = false,
        /** A look back ([lookForInvitesAgain]) reads mostly what's here: that isn't checked and opened all over again, and the
         *  live pass's own place stays. */
        lookingBack: Boolean = false,
    ): LiveGroupPoll {
        if (walletManager.isLoggedOut) return LiveGroupPoll.Failed
        // a wallet-only account has no groups (iOS 8004db51: GroupChatService is given no wallet)
        if (com.kachat.app.services.WalletOnly.isOn) return LiveGroupPoll.Failed
        val api = networkService.indexerApi.value ?: return LiveGroupPoll.Failed
        val walletAddress = walletManager.getActiveAccount()?.address ?: return LiveGroupPoll.Failed
        val since = if (cursor > LIVE_POLL_REWIND_MS) cursor - LIVE_POLL_REWIND_MS else 0L
        val groups = database.groupDao().getGroupsOnce(walletAddress)
            .filter { onlyGroupId == null || it.groupId == onlyGroupId }
        if (groups.isEmpty()) return LiveGroupPoll.Answered(cursor, complete = false)
        val groupIds = groups.map { it.groupId }.toSet()
        // The oldest row this pass rejected for a missing root or roster entry (iOS 1c54aa68, audit 2026-12-10-2 R1).
        var oldestRejected: Long? = null
        val nowMs = System.currentTimeMillis()
        val onRejected: (Long, String) -> Unit = { blockTime, txId ->
            if (liveRejections.holds(txId, nowMs)) {
                oldestRejected = minOf(oldestRejected ?: blockTime, blockTime)
            }
        }
        return try {
            // Control first (iOS 1c54aa68, audit 2026-12-10-2 R1): a rekey's root and a new member
            // have to be in before the messages that follow them, or those are rejected for "no
            // root" and a new member's lane isn't read at all. Control rows are read from the same
            // `since` every pass and dedupe on ingest, so they never move the cursor.
            // Paged as the messages are (iOS 47463893, audit 2026-12-17-2): a full page means more may
            // be waiting past it. Still full after the last page, the pass doesn't count as complete,
            // so the sweep's catch-up reads the rest.
            var controlIncomplete = false
            if (includeControl) {
                val senders = groups.map { it.adminAddress }.filter { it.isNotEmpty() }.distinct()
                if (senders.isNotEmpty()) {
                    var controlPage = since
                    for (pageIndex in 0 until 10) {
                        val response = api.getGroupControlSince(
                            GroupControlSinceBody(senders, walletAddress, controlPage, LIVE_POLL_PAGE)
                        )
                        if (!signedInAs(walletAddress)) return LiveGroupPoll.Failed
                        val controls = response.controls.orEmpty()
                        for (msg in controls) {
                            val payloadString = reconstructPayloadString("kchat:1:gctl:", msg.messagePayload) ?: continue
                            ingestRow("gctl", msg.txId) { handleIncomingControlMessage(payloadString, msg.sender, msg.blockTime, msg.txId, owner = walletAddress) }
                        }
                        if (controls.size < LIVE_POLL_PAGE) break
                        val latest = response.latestBlockTime ?: controls.maxOfOrNull { it.blockTime } ?: controlPage
                        if (latest <= controlPage || pageIndex >= 9) {
                            controlIncomplete = true
                            break
                        }
                        controlPage = latest
                    }
                }
                if (!signedInAs(walletAddress)) return LiveGroupPoll.Failed
            }
            // The lanes come from the groups as they are now, after control (a member just added).
            val blindedIds = buildList {
                for (group in database.groupDao().getGroupsOnce(walletAddress)) {
                    if (group.groupId !in groupIds) continue
                    val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
                    val blindingKey = try { bag.blindingKey.hexToByteArray() } catch (e: Exception) { continue }
                    for (member in membersOf(group)) {
                        val memberPub = try { member.xOnlyPubKeyHex.hexToByteArray() } catch (e: Exception) { continue }
                        add(GroupCipher.deriveBlindedGroupId(blindingKey, memberPub).toHexString())
                    }
                }
            }
            if (blindedIds.isEmpty()) return LiveGroupPoll.Answered(cursor, complete = false)
            // Messages, in chunks of LIVE_IDS_PER_READ member lanes (the indexer's cap per read)
            // and paged within each chunk: a full page means more may be waiting past it. Every
            // chunk is read each pass and the cursor moves only as far as the unfinished chunk that
            // got least far, so lanes past the first 256 aren't skipped while the cursor advances
            // (iOS audit 2026-11-24 #14). A chunk read to its end holds nothing back: an empty one kept
            // the whole cursor at its start (iOS 75f61141, audit 2026-12-20 Battery 5).
            val chunkReached = ArrayList<Long>()
            var newestOfAll: Long? = null
            for (chunk in blindedIds.chunked(LIVE_IDS_PER_READ)) {
                var chunkNewest = cursor
                var page = since
                var chunkComplete = false
                for (pass in 0 until 10) {
                    val response = api.getGroupMessagesSince(
                        GroupMessagesSinceBody(chunk, page, LIVE_POLL_PAGE)
                    )
                    // The account may have changed during the read (iOS 47463893, audit 2026-12-17-2).
                    if (!signedInAs(walletAddress)) return LiveGroupPoll.Failed
                    val rows = response.messages.orEmpty()
                    val handled = if (!lookingBack) emptySet() else withContext(Dispatchers.IO) {
                        groupSeenMessages.claimedTxIds(walletAddress, rows.mapNotNull { it.txId })
                    }
                    // one write for the page (iOS 1c54aa68 `performBatch`, audit 2026-12-10 M7)
                    val groupPage = newGroupPage()
                    for (msg in rows) {
                        if (msg.txId in handled) continue
                        val payloadString = reconstructPayloadString("kchat:1:gcomm:", msg.messagePayload) ?: continue
                        val parsed = GroupCipher.parseGroupMessagePayload(payloadString) ?: continue
                        ingestRow("gcomm", msg.txId) {
                            handleIncomingGroupMessage(parsed, msg.txId, msg.blockTime, owner = walletAddress, judgePush = judgePushes, onRejected = onRejected, batch = groupPage)
                        }
                        chunkNewest = maxOf(chunkNewest, msg.blockTime)
                    }
                    groupPage.flush()
                    val latest = response.latestBlockTime ?: rows.maxOfOrNull { it.blockTime } ?: page
                    chunkNewest = maxOf(chunkNewest, latest)
                    if (rows.size < LIVE_POLL_PAGE) {
                        chunkComplete = true
                        break
                    }
                    if (latest <= page) break
                    page = latest
                }
                newestOfAll = maxOf(newestOfAll ?: chunkNewest, chunkNewest)
                if (!chunkComplete) chunkReached += chunkNewest
            }
            // Read across a switch: its rows weren't applied, so the cursor stays (D1).
            if (!signedInAs(walletAddress)) return LiveGroupPoll.Failed
            // Held just below the oldest row rejected for a missing root or roster entry, so the
            // next pass reads it again once that has come; such a pass isn't complete (iOS
            // 1c54aa68, audits 2026-12-10-2 R1 and -3 R1: at most 10 minutes back, and each row
            // only for its first 2 minutes).
            val rejected = oldestRejected
            val newest = liveCursorHeldForRejections(liveCursorAfterChunks(cursor, chunkReached, newestOfAll), rejected, nowMs)
            if (rejected != null) Log.i("GroupRepository", "Live pass held its cursor for rows it couldn't read yet")
            if (onlyGroupId == null && !lookingBack) allGroupsCursors[walletAddress] = newest
            LiveGroupPoll.Answered(newest, complete = rejected == null && !controlIncomplete)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == 404 || e.code() == 405 || e.code() == 501) LiveGroupPoll.Unsupported else LiveGroupPoll.Failed
        } catch (e: Exception) {
            Log.w("GroupRepository", "Live group poll failed", e)
            LiveGroupPoll.Failed
        }
    }

    /** The catch-up itself; only ever under [catchUpMutex]. The wallet it ran for, or null when
     *  a guard stopped it. */
    private suspend fun syncAllGroups(): String? {
        // Signed out: nothing runs for this wallet, above all not the tombstones, recovery invites
        // and invite answers below, each a transaction (iOS has no current wallet then, and its
        // catch-up guards on that; getActiveAccount survives logout here).
        if (walletManager.isLoggedOut) return null
        // a wallet-only account has no groups (iOS 8004db51: GroupChatService is given no wallet)
        if (com.kachat.app.services.WalletOnly.isOn) return null
        val api = networkService.indexerApi.value ?: run {
            walletManager.getActiveAccount()?.address?.let(catchUpFailures::failed)
            return null
        }
        // On a cold foreground before the user has logged in/imported a wallet there's no active
        // account yet, and getAddress() would throw IllegalStateException. Bail out the same way
        // as the missing-api guard above rather than crashing the on-foreground catch-up.
        val walletAddress = walletManager.getActiveAccount()?.address ?: return null

        // Backfill recovery invites for any admin group lacking one for its current epoch — i.e.
        // every group created before this feature existed. One-time per group per epoch; once on
        // chain, a seedless import of this wallet rediscovers the group with no cloud backup.
        // Every backfill below is a paid transaction: never from a push wake or with K in the background (iOS 75f61141, audit
        // 2026-12-20); the next pass with K open sends what's owed.
        val mayPay = com.kachat.app.util.AppActiveGate.isActive
        val privateKeyForBackfill = if (mayPay) try { keyOf(walletAddress) } catch (e: Exception) { null } else null
        if (privateKeyForBackfill != null) {
            for (group in database.groupDao().getGroupsOnce(walletAddress)) {
                if (!signedInAs(walletAddress)) return null
                if (!group.isAdmin) continue
                val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
                if (bag.groupSeed == null || bag.selfInviteEpoch == bag.currentEpoch) continue
                try { sendSelfRootControlMessage(group, membersOf(group), bag, privateKeyForBackfill) } catch (e: Exception) {
                    Log.w("GroupRepository", "Group self-invite backfill failed for ${group.groupId.take(12)}", e)
                }
            }
        }
        // Backfill delete markers for groups deleted while offline (or whose publish failed).
        val tombState = groupSecretStore.loadTombstones(walletAddress)
        for (entry in tombState.deleted) {
            if (!mayPay || entry in tombState.published) continue
            val parts = entry.split(":")
            try { publishGroupTombstone(walletAddress, parts[0], parts.getOrNull(1)) } catch (e: Exception) {
                Log.w("GroupRepository", "Group tombstone backfill failed for ${entry.take(12)}", e)
            }
        }
        // Invite answers that couldn't go when they were given.
        if (mayPay) publishGroupAnswers()

        // Every step from here reads or writes this account's streams: none of it once another
        // account is signed in, or none (audit 2026-11-27 D1).
        if (!signedInAs(walletAddress)) return null
        // what's on the indexer or chain from here on is read by this pass (iOS 953af3a1, audit 2026-12-21 B1)
        catchUpReadAt = System.currentTimeMillis()
        applyGroupRetentionOnce(walletAddress)

        // Not while the indexer is down: what's missed is read from the chain instead (iOS 4f8e14bb).
        if (IndexerHealth.isDown.value) {
            catchUpFailures.failed(walletAddress)
            catchUpGroupsFromChain(walletAddress)
            return walletAddress
        }

        rewindForQuantumSafeCatchUp(walletAddress)
        if (!signedInAs(walletAddress)) return null
        val restoringKeys = prepareToRestoreMissingGroupKeys(walletAddress)
        rewalkForLostGroupsOnce(walletAddress)

        syncGroupControlByRecipient(api, walletAddress)
        // the account this pass is for, checked after every await of its first phase too (iOS 7d3fc478, audit 2026-12-08-4 L33)
        if (!signedInAs(walletAddress)) return null
        // After the catch-up: an admin's second device must not sign a roster it hasn't updated.
        if (mayPay) resendSignedRootsToLegacyGroups(walletAddress)
        if (!signedInAs(walletAddress)) return null
        // Keys a membership change still owes members, beside the catch-up, not before it (iOS
        // 1c54aa68, audit 2026-12-10-5 M5).
        if (groupSecretStore.loadRootOwed(walletAddress).isNotEmpty()) {
            senderProofScope.launch { resendOwedRoots(walletAddress) }
        }
        // and whoever was taken out and couldn't be told (iOS e0b9b90f, audit 2027-01-02 L13)
        if (mayPay && groupSecretStore.loadOwedRemovals(walletAddress).isNotEmpty()) {
            senderProofScope.launch {
                val privateKey = try { keyOf(walletAddress) } catch (e: Exception) { return@launch }
                sendOwedRemovals(walletAddress, privateKey, isCatchUp = true)
            }
        }
        // groups every member of which can now get quantum-safe keys
        senderProofScope.launch { upgradeGroupsToQuantumSafeIfReady(walletAddress) }

        // The admin's stream for a group being restored too: with no keys yet, the loop below skips it.
        for (group in restoringKeys) {
            if (!signedInAs(walletAddress)) return null
            if (group.adminAddress.isNotEmpty()) syncGroupControlBySender(api, walletAddress, group.adminAddress)
        }

        // a group the quantum-safe walk brought a newer epoch for has its messages read again (iOS 4a028ac8)
        noteEpochsFromQuantumSafeCatchUp(walletAddress)
        rereadGroupsWithLateRoots(walletAddress)

        val groups = database.groupDao().getGroupsOnce(walletAddress)
        for (group in groups) {
            if (!signedInAs(walletAddress)) return null
            val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
            val blindingKey = try { bag.blindingKey.hexToByteArray() } catch (e: Exception) { continue }

            // a late key's re-read (just above) walks this group's lanes from the start already (iOS 953af3a1, audit
            // 2026-12-21 B7): read twice at once otherwise. Its admin's stream is still read below.
            if ("$walletAddress|${group.groupId}" !in lateRootRereads) {
                for (pubKeyHex in catchUpLanePubKeys(walletAddress, group)) {
                    val memberPubKey = try { pubKeyHex.hexToByteArray() } catch (e: Exception) { continue }
                    val blindedGroupIdHex = GroupCipher.deriveBlindedGroupId(blindingKey, memberPubKey).toHexString()
                    syncGroupMessages(api, walletAddress, group.groupId, blindedGroupIdHex)
                }
            }

            if (group.adminAddress.isNotEmpty()) {
                syncGroupControlBySender(api, walletAddress, group.adminAddress)
            }
        }

        // each admin's stream was read after its members' lanes above: a key it brought opens what was turned away
        noteEpochsFromQuantumSafeCatchUp(walletAddress)
        rereadGroupsWithLateRoots(walletAddress)

        // The indexer went down during this pass. The account this pass is for, before that too (iOS 7d3fc478, audit
        // 2026-12-08-5 L17): never the old account's chain catch-up as the one switched to.
        if (!signedInAs(walletAddress)) return null
        if (IndexerHealth.isDown.value) {
            catchUpFailures.failed(walletAddress)
            catchUpGroupsFromChain(walletAddress)
            return walletAddress
        }

        if (!signedInAs(walletAddress)) return null
        settlePendingSendsFromBeforeThisRun(walletAddress)

        // A restored group went off the push watch list while its keys were missing.
        if (restoringKeys.any { groupSecretStore.loadBag(walletAddress, it.groupId) != null }) {
            _groupKeysRestored.update { it + 1 }
        }
        return walletAddress
    }

    // -------------------------------------------------------------------------
    // Catch-up from the chain, while the indexer is down (iOS 4f8e14bb)
    // -------------------------------------------------------------------------

    /** "wallet|address" -> newest row read from that address's chain history. In memory only:
     *  when the indexer is back it serves the outage window anyway. */
    private val chainCatchUpCursors = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** `gctl` txid -> whether its sender was proven, once known. */
    private val chainControlProofs = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val isCatchingUpFromChain = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Wallet -> where the live all-groups read has reached. */
    private val allGroupsCursors = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The catch-up with the indexer down: every `gcomm` and `gctl` is a transaction from its author
     * to themselves, so each admin's and member's own history holds them. Control first, for the
     * same reason as [syncGroups]. The indexer's cursors stay where they are, so it serves the same
     * window again when it's back, and the ingest dedupes by txId. Invites to groups this wallet
     * doesn't know yet can't be found this way: those come from the block stream.
     *
     * Each address keeps its own cursor at the newest row seen, so a pass during an outage asks
     * only for what's new, instead of re-reading days of history for every member, every time.
     */
    private suspend fun catchUpGroupsFromChain(walletAddress: String) {
        if (!isCatchingUpFromChain.compareAndSet(false, true)) return
        try {
            val nowMs = System.currentTimeMillis()
            val cursor = allGroupsCursors[walletAddress] ?: 0L
            val rewound = if (cursor > LIVE_POLL_REWIND_MS) cursor - LIVE_POLL_REWIND_MS else 0L
            val since = maxOf(rewound, nowMs - CHAIN_CATCH_UP_LOOKBACK_MS)
            val groups = database.groupDao().getGroupsOnce(walletAddress)
            val admins = groups.map { it.adminAddress }.filter { it.isNotEmpty() }.toSet()
            val members = groups.flatMap { group ->
                membersOf(group).map { it.address } + recentFormerMembers(walletAddress, group.groupId).map { it.address }
            }.toSet() - admins
            for (address in admins.toList() + members.toList()) {
                if (walletManager.getActiveAccount()?.address != walletAddress) return
                val cursorKey = "$walletAddress|$address"
                val from = maxOf(since, chainCatchUpCursors[cursorKey] ?: 0L)
                val history = try {
                    networkService.chainHistory.chainTransactions(address, from)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("GroupRepository", "Group chain history read failed for ${address.takeLast(10)}: ${e.message}")
                    continue
                }
                var newestSeen = from
                for (tx in history) {
                    val isControl = tx.payloadHex.startsWith(GCTL_PREFIX_HEX) || tx.payloadHex.startsWith(LEGACY_GCTL_PREFIX_HEX)
                    val isMessage = tx.payloadHex.startsWith(GCOMM_PREFIX_HEX) || tx.payloadHex.startsWith(LEGACY_GCOMM_PREFIX_HEX)
                    if (address.lowercase() in tx.senders && (isControl || isMessage)) {
                        val payload = runCatching { String(tx.payloadHex.hexToByteArray(), Charsets.UTF_8) }.getOrNull()
                        if (payload != null && isControl) {
                            val proof = chainControlProof(tx.txId, address, walletAddress)
                            if (walletManager.getActiveAccount()?.address != walletAddress) return
                            // Not listed yet, or the REST API is struggling: stop this address here,
                            // so the next pass starts from this row. Order matters for control.
                            if (proof == SenderProof.UNKNOWN) break
                            if (proof == SenderProof.PROVEN) {
                                ingestRow("gctl", tx.txId) {
                                    handleIncomingControlMessage(GroupCipher.normalizeControlPayload(payload), address, tx.blockTime, tx.txId, owner = walletAddress)
                                }
                            }
                        } else if (payload != null) {
                            val parsed = GroupCipher.parseGroupMessagePayload(payload)
                            if (parsed != null) {
                                ingestRow("gcomm", tx.txId) { handleIncomingGroupMessage(parsed, tx.txId, tx.blockTime, owner = walletAddress) }
                            }
                        }
                    }
                    // Capped at now: one row claiming a far-future time would freeze the cursor.
                    newestSeen = maxOf(newestSeen, minOf(tx.blockTime, nowMs))
                }
                if (!signedInAs(walletAddress)) return
                chainCatchUpCursors[cursorKey] = newestSeen
            }
        } finally {
            isCatchingUpFromChain.set(false)
        }
    }

    /** Whether a `gctl` row really came from [sender]: the history's sender list is only what the
     *  REST API reports. Remembered per transaction, so a pass doesn't check a row twice. Your own
     *  rows aren't asked about: those authenticate themselves (a recovery root re-derives its seed,
     *  the rest are signed). */
    private suspend fun chainControlProof(txId: String, sender: String, walletAddress: String): SenderProof {
        if (sender.equals(walletAddress, ignoreCase = true)) return SenderProof.PROVEN
        chainControlProofs[txId]?.let { return if (it) SenderProof.PROVEN else SenderProof.FORGED }
        val proof = networkService.chainHistory.provenSender(txId, sender, walletAddress)
        if (proof != SenderProof.UNKNOWN) {
            if (chainControlProofs.size >= 20_000) chainControlProofs.clear()
            chainControlProofs[txId] = proof == SenderProof.PROVEN
        }
        return proof
    }

    // -------------------------------------------------------------------------
    // Replay protection and retention (iOS 4f8e14bb)
    // -------------------------------------------------------------------------

    /**
     * Claims (group, sender, epoch, msg_id) for [txId] before its message, edit, reaction or status
     * is applied. The signature covers those four and not the transaction, so anyone can put the
     * same bytes in a new transaction, for a fresh block time and txId. False when the id already
     * belongs to another transaction: that's the replay. A local `pending_` copy is no claim, so a
     * send that went out after all still replaces its failed row.
     */
    private suspend fun claimMessageId(
        walletAddress: String, groupId: String, senderIdHex: String, epoch: Long, msgIdHex: String, txId: String, blockTime: Long,
        /** A page being stored in one write: the claim waits there with its row (iOS 1c54aa68 `performBatch`). */
        batch: GroupPageBatch<GroupBatchRow>? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        val key = "$groupId|$senderIdHex|$epoch|$msgIdHex"
        try {
            batch?.claimedTxId(walletAddress, key)?.let { return@withContext it == txId }
            val claimed = groupSeenMessages.claimedTxId(walletAddress, key)
            if (claimed != null) return@withContext claimed == txId
            // Messages stored before this table existed have no entry of their own.
            val stored = storedMessageTxId(walletAddress, groupId, senderIdHex, epoch, msgIdHex)
            if (stored != null && stored != txId) return@withContext false
            if (batch != null) return@withContext batch.claim(walletAddress, key, groupId, txId, blockTime)
            groupSeenMessages.claim(walletAddress, key, groupId, txId, blockTime)
        } catch (e: android.database.SQLException) {
            // A store that can't be read mustn't cost every incoming message.
            Log.w("GroupRepository", "Seen message id store failed: ${e.message}")
            true
        }
    }

    private fun storedMessageTxId(walletAddress: String, groupId: String, senderIdHex: String, epoch: Long, msgIdHex: String): String? {
        val query = SimpleSQLiteQuery(
            "SELECT txId FROM group_messages WHERE walletAddress = ? AND groupId = ? AND senderIdHex = ? AND epoch = ? AND msgIdHex = ? " +
                "AND txId NOT LIKE 'pending\\_%' ESCAPE '\\' LIMIT 1",
            arrayOf<Any?>(walletAddress, groupId, senderIdHex, epoch, msgIdHex),
        )
        return database.query(query).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    private val retentionAppliedWallets: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * Deletes this wallet's group messages, edits and reactions older than the Message retention
     * setting, once per launch, the same cutoff the 1:1 side trims to. The groups themselves and
     * the seen message ids stay (see [claimMessageId]).
     */
    private suspend fun applyGroupRetentionOnce(walletAddress: String) {
        if (!retentionAppliedWallets.add(walletAddress)) return
        // Never on a launch Android made in the background (a push): it runs once K is on screen, with the setting as it is
        // then, for the account still signed in (iOS 8e1c3500 `AppActiveGate`). The sync goes on meanwhile.
        if (!com.kachat.app.util.AppActiveGate.isActive) {
            senderProofScope.launch {
                com.kachat.app.util.AppActiveGate.awaitActive()
                if (signedInAs(walletAddress)) applyGroupRetention(walletAddress)
            }
            return
        }
        applyGroupRetention(walletAddress)
    }

    /** The trim itself; a store that refuses only skips it until the next launch (iOS 8e1c3500 `KCatchObjCException`). */
    private suspend fun applyGroupRetention(walletAddress: String) {
        try {
            val cutoff = settings.backupRetention.first().cutoffMillis(System.currentTimeMillis()) ?: return
            withContext(Dispatchers.IO) {
                database.runInTransaction(Runnable {
                    val db = database.openHelper.writableDatabase
                    val args = arrayOf<Any?>(walletAddress, cutoff)
                    db.execSQL("DELETE FROM group_messages WHERE walletAddress = ? AND blockTimestamp < ?", args)
                    db.execSQL("DELETE FROM reactions WHERE walletAddress = ? AND blockTimestamp < ? AND groupId IS NOT NULL", args)
                    db.execSQL("DELETE FROM message_edits WHERE walletAddress = ? AND blockTimestamp < ? AND groupId IS NOT NULL", args)
                })
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("GroupRepository", "Retention skipped, the store refused: ${e.message}")
        }
    }

    // -------------------------------------------------------------------------
    // Former members (iOS 4f8e14bb)
    // -------------------------------------------------------------------------

    /**
     * Keeps who a root (or this admin) just took out of a group, so a device catching up late can
     * still accept what they said while they were in. A rejoiner's entry stays: the roster check
     * passes first, and removing them again replaces it.
     */
    private fun recordFormerMembers(
        walletAddress: String, groupId: String, oldMembers: List<GroupMember>, newMembers: List<GroupMember>, lastEpoch: Long, removedAt: Long,
    ) {
        val current = newMembers.map { it.address }.toSet()
        val removed = oldMembers.filter { it.address !in current }
        if (removed.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val removedAddresses = removed.map { it.address }.toSet()
        groupSecretStore.updateFormerMembers(walletAddress, groupId) { former ->
            (former.filterNot { it.address in removedAddresses } + removed.map {
                FormerGroupMember(it.address, it.xOnlyPubKeyHex, lastEpoch, if (removedAt > 0) removedAt else nowMs, nowMs)
            }).takeLast(MAX_FORMER_MEMBERS_PER_GROUP)
        }
    }

    /** Whether [address] was in this group for [epoch] when this block was made. A block time at or
     *  after the removal doesn't count: they keep the old epoch's key, and could still sign with it. */
    private fun wasMember(address: String, walletAddress: String, groupId: String, epoch: Long, blockTime: Long): Boolean {
        if (blockTime <= 0) return false
        val former = groupSecretStore.loadFormerMembers(walletAddress)[groupId]?.firstOrNull { it.address == address } ?: return false
        return epoch <= former.lastEpoch && blockTime < former.removedAt
    }

    private fun recentFormerMembers(walletAddress: String, groupId: String): List<FormerGroupMember> {
        val nowMs = System.currentTimeMillis()
        return groupSecretStore.loadFormerMembers(walletAddress)[groupId].orEmpty()
            .filter { nowMs < it.recordedAt + FORMER_MEMBER_LANE_MS }
    }

    /** The people whose lanes a catch-up reads: the roster, and anyone only lately gone from it. */
    private fun catchUpLanePubKeys(walletAddress: String, group: GroupEntity): List<String> =
        membersOf(group).map { it.xOnlyPubKeyHex } + recentFormerMembers(walletAddress, group.groupId).map { it.xOnlyPubKeyHex }

    /** A deleted group's former members and seen message ids go with it: a re-join must be able
     *  to store its messages again. */
    private suspend fun forgetGroupHistoryRecords(walletAddress: String, groupId: String) {
        groupSecretStore.updateFormerMembers(walletAddress, groupId) { emptyList() }
        groupSecretStore.setSignedRootOutbox(walletAddress, groupId, null)
        withContext(Dispatchers.IO) { groupSeenMessages.forgetGroup(walletAddress, groupId) }
    }

    // -------------------------------------------------------------------------
    // Signed rosters for older groups (iOS 4f8e14bb)
    // -------------------------------------------------------------------------

    private val isResendingSignedRoots = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Rosters on groups made before signed rosters are only as good as the delivery that brought
     * them. Once per such group, the admin sends every member a root with a signed roster
     * ([completeJoin] then holds them to it). A send that fails is tried again by the next
     * catch-up, for that member only: the outbox is written before the first send, because the send
     * itself sets `rosterVersion`, which is what marks a group as already done.
     */
    private suspend fun resendSignedRootsToLegacyGroups(walletAddress: String) {
        if (!isResendingSignedRoots.compareAndSet(false, true)) return
        try {
            val privateKey = try { keyOf(walletAddress) } catch (e: Exception) { return }
            val groups = database.groupDao().getGroupsOnce(walletAddress)
            for (group in groups) {
                if (!group.isAdmin) continue
                val bag = groupSecretStore.loadBag(walletAddress, group.groupId) ?: continue
                if (bag.groupSeed == null || bag.rosterVersion != null ||
                    groupSecretStore.loadSignedRootOutbox(walletAddress)[group.groupId] != null
                ) continue
                val roster = membersOf(group)
                groupSecretStore.setSignedRootOutbox(walletAddress, group.groupId, roster.map { it.address }.filter { it != walletAddress })
                // The same account's other devices are held to it too.
                try {
                    sendSelfRootControlMessage(group, roster, bag, privateKey)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("GroupRepository", "Signed root to own devices failed for ${group.groupId.take(12)}", e)
                }
                if (walletManager.getActiveAccount()?.address != walletAddress) return
            }

            for ((groupId, owed) in groupSecretStore.loadSignedRootOutbox(walletAddress)) {
                val group = database.groupDao().getGroup(groupId, walletAddress)
                val bag = groupSecretStore.loadBag(walletAddress, groupId)
                if (group == null || !group.isAdmin || bag == null) {
                    groupSecretStore.setSignedRootOutbox(walletAddress, groupId, null)
                    continue
                }
                val roster = membersOf(group)
                // Someone removed since then isn't owed anything.
                val remaining = owed.filter { address -> roster.any { it.address == address } }.toMutableList()
                while (remaining.isNotEmpty()) {
                    try {
                        sendRootControlMessage(group, roster, bag, remaining.first(), privateKey)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("GroupRepository", "Signed root to a member failed for ${groupId.take(12)}", e)
                        break
                    }
                    if (walletManager.getActiveAccount()?.address != walletAddress) return
                    remaining.removeAt(0)
                    groupSecretStore.setSignedRootOutbox(walletAddress, groupId, remaining.toList())
                }
                if (remaining.isEmpty()) groupSecretStore.setSignedRootOutbox(walletAddress, groupId, null)
            }
        } finally {
            isResendingSignedRoots.set(false)
        }
    }

    private val runStartedAtMs = System.currentTimeMillis()
    private val pendingSendsSettled: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /**
     * A send still pending from before this run started stays on Sending for good, with nothing left
     * working on it. Once per account, after its first catch-up has brought in any copy that did get
     * delivered: that copy replaces it, and anything else is marked Not confirmed ("warning"),
     * with no Retry: the last run may have been killed after the broadcast, with the copy not in
     * the indexer yet, and a Retry re-seals it under a new id, so the group gets it twice and the
     * fee is paid twice (audit 2026-11-27 D6). Rooms and 1:1 settle it the same way; the copy
     * still replaces it when it comes in ([GroupDao.deletePlaceholders]).
     */
    private suspend fun settlePendingSendsFromBeforeThisRun(walletAddress: String) {
        if (!pendingSendsSettled.add(walletAddress)) return
        for (row in database.groupDao().getPendingSentBefore(walletAddress, runStartedAtMs)) {
            // A Retry is resending it right now (an old failed row, claimed back to pending).
            if ("$walletAddress|${row.txId}" in retryingGroupTxIds) continue
            if (database.groupDao().hasDeliveredCopy(walletAddress, row.groupId, row.msgIdHex)) {
                database.groupDao().deleteMessage(row.txId, walletAddress)
            } else {
                database.groupDao().updateMessageStatus(row.txId, walletAddress, settledLeftoverGroupSendStatus())
                Log.i("GroupRepository", "Marked ${row.txId.take(24)} not confirmed: the last run ended while it was sending")
            }
        }
    }

    /** "wallet|groupId" of the key restores tried this launch: see [prepareToRestoreMissingGroupKeys]. */
    private val groupKeyRestoreAttempts: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private val _groupKeysRestored = MutableStateFlow(0)

    /** Moves when a catch-up has brought a group's lost keys back: its members' ids can be watched
     *  for push again, and no group row changes to say so. */
    val groupKeysRestored: StateFlow<Int> = _groupKeysRestored.asStateFlow()

    /**
     * A listed group with no keys reads as an empty thread, and catch-up alone never brings them
     * back: its cursors are already past the root that carried them. So those streams are walked
     * again, and the root rewrites the keys through [completeJoin], still from the admin this
     * device has on record. Once per launch for a group, since one whose root can't be found would
     * otherwise walk everything on every catch-up (iOS 4314e17e). Returns the groups being restored.
     */
    private suspend fun prepareToRestoreMissingGroupKeys(walletAddress: String): List<GroupEntity> {
        val missing = database.groupDao().getGroupsOnce(walletAddress).filter { group ->
            groupSecretStore.loadBag(walletAddress, group.groupId) == null &&
                groupKeyRestoreAttempts.add("$walletAddress|${group.groupId}")
        }
        for (group in missing) {
            Log.i("GroupRepository", "No keys for ${group.groupId.take(12)} - walking its streams again to restore them")
            resetCatchUpCursors(walletAddress, group)
        }
        return missing
    }

    /**
     * Drops every cursor a group's repair depends on, so each stream is walked from the start - and
     * the CONTROL streams matter more than the message ones. Dropping only "gcomm" re-downloaded
     * pre-rotation ciphertext while the control cursors stayed put, so the epoch roots needed to
     * read it were never re-acquired: the refresh did real work and changed nothing you could see.
     */
    private suspend fun resetCatchUpCursors(walletAddress: String, group: GroupEntity) {
        val controlKeys = buildList {
            add("gctl-recipient|${walletAddress.lowercase()}")
            if (group.adminAddress.isNotBlank()) add("gctl|${group.adminAddress.lowercase()}")
        }
        database.groupDao().deleteGroupSyncCursorsWithPrefix(walletAddress, "gcomm|${group.groupId}|")
        for (key in controlKeys) database.groupDao().deleteGroupSyncCursorsWithPrefix(walletAddress, key)
        // Clear the one-shot deep-backfill marks too, or each walk stops at the first page
        // instead of going back through the whole stream.
        deepBackfilledGroupKeys.removeWhere(walletAddress) { it.startsWith("gcomm|${group.groupId}|") || it in controlKeys }
    }

    /**
     * Group keys sent the quantum-safe way that this account read past: a K from before 5.6, or this account without its
     * words here, couldn't open them and moved the control cursors on, and the messages sealed with those keys went by
     * unread (K Desktop 5.6 (26) `rewindGroupCursors`, owner 2026-12-21). Once per account every stream is walked again: the
     * cursors are the indexer's opaque tokens, which can't be set to a time. The ingest dedupes by txId, and a walk cut
     * short starts over by itself (its cursors and deep marks are gone). Only ever under [catchUpMutex].
     */
    private suspend fun rewindForQuantumSafeCatchUp(walletAddress: String) {
        val catchUp = com.kachat.app.services.quantumsafe.QuantumSafeCatchUp
        val account = walletManager.getActiveAccount()?.takeIf { it.address.equals(walletAddress, ignoreCase = true) } ?: return
        if (account.mnemonic.isBlank()) {
            catchUp.forgetDone(walletAddress)
            return
        }
        if (!catchUp.isDue(walletAddress, com.kachat.app.services.quantumsafe.QuantumSafeCatchUp.Part.GROUPS)) return
        val keys = kotlinx.coroutines.withContext(Dispatchers.Default) {
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeAccount.keys(walletManager) }.getOrNull()
        }
        if (keys?.account != walletAddress.lowercase() || !signedInAs(walletAddress)) return
        // what came before this build did was an older one's to read
        val updatedAt = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        catchUp.noteGroupsReadTo(walletAddress, updatedAt)
        // the epoch each group holds before the walk: one it brings a newer one for has messages that were turned away
        // unnoted (that K kept no list), so they're read again too (iOS 4a028ac8 `groupEpochsBeforeCatchUp`)
        val epochsBefore = HashMap<String, Long>()
        for (group in database.groupDao().getGroupsOnce(walletAddress)) {
            groupSecretStore.loadBag(walletAddress, group.groupId)?.let { epochsBefore[group.groupId] = it.currentEpoch }
        }
        groupsAwaitingRoot.setEpochsBeforeCatchUp(walletAddress, epochsBefore)
        database.groupDao().deleteGroupSyncCursorsForWallet(walletAddress)
        deepBackfilledGroupKeys.clearWallet(walletAddress)
        catchUp.noteDone(walletAddress, com.kachat.app.services.quantumsafe.QuantumSafeCatchUp.Part.GROUPS)
        Log.i("GroupRepository", "Quantum-safe groups: every stream is read again, for keys an older K couldn't open")
    }

    /** Until 2027-01-01 K refused the admin's own copies of its groups when it held keys without them ([completeJoin]) and read past
     *  them: once per account they're read again, so those groups come back (iOS 02665da9 `rewalkForLostGroupsOnce`). */
    private suspend fun rewalkForLostGroupsOnce(walletAddress: String) {
        if (lostRewalkPrefs.getBoolean(walletAddress, false)) return
        val key = "gctl-recipient|${walletAddress.lowercase()}"
        database.groupDao().deleteGroupSyncCursorsWithPrefix(walletAddress, key)
        deepBackfilledGroupKeys.removeWhere(walletAddress) { it == key }
        lostRewalkPrefs.edit().putBoolean(walletAddress, true).apply()
    }

    private val lostRewalkPrefs by lazy { context.getSharedPreferences("kachat_group_lost_rewalk", Context.MODE_PRIVATE) }

    /** A message or invite an older K read past ([rewindForQuantumSafeCatchUp]): one whose keys came quantum-safe. */
    private fun wasReadPastQuantumSafe(id: String, epoch: Long, blockTime: Long?, walletAddress: String): Boolean =
        blockTime != null && QuantumSafeGroupEpochs.contains(id, epoch, walletAddress) &&
            com.kachat.app.services.quantumsafe.QuantumSafeCatchUp.wasGroupReadPast(walletAddress, blockTime)

    /** Groups that turned a message away for an epoch newer than the keys held (iOS 75f61141 `groupsAwaitingNewerRoot`, audit
     *  2026-12-20 M5). */
    private val groupsAwaitingRoot = GroupsAwaitingRoot(context)

    /**
     * After a control read of the quantum-safe group walk (iOS 4a028ac8 `noteEpochsFromQuantumSafeCatchUp`): the groups it
     * brought a newer epoch for wait for their messages to be read again. Let go of once every control stream was walked.
     */
    private suspend fun noteEpochsFromQuantumSafeCatchUp(walletAddress: String) {
        if (groupsAwaitingRoot.epochsBeforeCatchUp(walletAddress).isEmpty()) return
        groupsAwaitingRoot.noteEpochsMoved(walletAddress) { groupId -> groupSecretStore.loadBag(walletAddress, groupId)?.currentEpoch }
        val streams = listOf("gctl-recipient|${walletAddress.lowercase()}") +
            database.groupDao().getGroupsOnce(walletAddress).filter { it.adminAddress.isNotEmpty() }.map { "gctl|${it.adminAddress.lowercase()}" }
        if (streams.all { deepBackfilledGroupKeys.contains(walletAddress, it) }) groupsAwaitingRoot.setEpochsBeforeCatchUp(walletAddress, emptyMap())
    }

    private val lateRootRereads: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /**
     * Re-reads every waiting group (or [only] that one) whose keys have reached the epoch it turned messages away for: the
     * catch-up's cursors moved past those rows, so its lanes are read again from the start (the ingest dedupes by txId). Run when a
     * root lands and beside each catch-up's control reads, which covers a root delivered again unchanged. Let go of only once the
     * re-read ran, for the account it ran for; an epoch turned away meanwhile (higher) keeps it waiting.
     */
    private fun rereadGroupsWithLateRoots(walletAddress: String, only: String? = null) {
        for ((groupId, epoch) in groupsAwaitingRoot.waiting(walletAddress)) {
            if (only != null && only != groupId) continue
            val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: continue
            // saved by an older build from a sender's made-up epoch: never reached (iOS 953af3a1, audit 2026-12-21 M3)
            if (groupsAwaitingRoot.dropUnreachable(walletAddress, groupId, bag.currentEpoch)) continue
            if (bag.currentEpoch < epoch) continue
            val key = "$walletAddress|$groupId"
            if (!lateRootRereads.add(key)) continue
            senderProofScope.launch {
                var next: Long? = null
                try {
                    val api = networkService.indexerApi.value ?: return@launch
                    val group = database.groupDao().getGroup(groupId, walletAddress) ?: return@launch
                    val blindingKey = runCatching { bag.blindingKey.hexToByteArray() }.getOrNull() ?: return@launch
                    if (!signedInAs(walletAddress)) return@launch
                    database.groupDao().deleteGroupSyncCursorsWithPrefix(walletAddress, "gcomm|$groupId|")
                    deepBackfilledGroupKeys.removeWhere(walletAddress) { it.startsWith("gcomm|$groupId|") }
                    for (pubKeyHex in catchUpLanePubKeys(walletAddress, group)) {
                        val memberPubKey = runCatching { pubKeyHex.hexToByteArray() }.getOrNull() ?: continue
                        syncGroupMessages(api, walletAddress, groupId, GroupCipher.deriveBlindedGroupId(blindingKey, memberPubKey).toHexString())
                    }
                    // an epoch turned away above the one just read waits next (iOS 953af3a1, audit 2026-12-21 M3)
                    if (signedInAs(walletAddress)) next = groupsAwaitingRoot.reread(walletAddress, groupId, bag.currentEpoch)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("GroupRepository", "Reading a group again after its late key: ${e.message}")
                } finally {
                    lateRootRereads.remove(key)
                }
                // already here: read again for it too, after this read's own end
                val awaited = next
                if (awaited != null && signedInAs(walletAddress) &&
                    (groupSecretStore.loadBag(walletAddress, groupId)?.currentEpoch ?: -1L) >= awaited
                ) {
                    rereadGroupsWithLateRoots(walletAddress, only = groupId)
                }
            }
        }
    }

    /**
     * Re-fetches everything this device is entitled to see in one group, from the beginning.
     *
     * Ordinary catch-up is cursor-based: each stream remembers where it got to and asks only for
     * what is newer. That is right for routine sync and useless as a repair tool - if a cursor
     * ever advanced past a message (an epoch this device could not decrypt at the time, an ingest
     * that failed, a roster it did not yet know about), no amount of waiting goes back for it.
     * This drops those cursors and walks the streams again.
     *
     * Control first, for the same reason [syncGroups] does it in that order: the roster and the
     * current epoch's root have to be in hand before messages are decrypted, or they are rejected
     * and the fresh cursor advances past them all over again.
     */
    suspend fun forceRefreshGroup(
        groupId: String,
        onProgress: (GroupRefreshPhase) -> Unit = {},
    ): Int {
        val walletAddress = walletManager.getAddress()
        val api = networkService.indexerApi.value ?: return 0
        val group = database.groupDao().getGroup(groupId, walletAddress) ?: return 0
        val messagesBefore = database.groupDao().getMessagesOnce(groupId, walletAddress).size
        val rejections = GroupRefreshRejections()
        refreshRejections = rejections

        resetCatchUpCursors(walletAddress, group)

        onProgress(GroupRefreshPhase.Invites)
        runCatching { syncGroupControlByRecipient(api, walletAddress) }
        onProgress(GroupRefreshPhase.Control)
        if (group.adminAddress.isNotBlank()) {
            runCatching { syncGroupControlBySender(api, walletAddress, group.adminAddress) }
        }

        // Re-read: control catch-up may have changed the roster or the epoch.
        val refreshed = database.groupDao().getGroup(groupId, walletAddress) ?: return 0
        val bag = groupSecretStore.loadBag(walletAddress, groupId) ?: return 0
        val blindingKey = bag.blindingKey.hexToByteArray()
        val members = gson.fromJson(refreshed.membersJson, Array<GroupMember>::class.java).orEmpty()
        // Everyone ever removed too: this is the walk for finding what was missed (iOS 4f8e14bb).
        val lanePubKeys = members.map { it.xOnlyPubKeyHex } +
            groupSecretStore.loadFormerMembers(walletAddress)[groupId].orEmpty().map { it.xOnlyPubKeyHex }
        lanePubKeys.forEachIndexed { index, pubKeyHex ->
            onProgress(GroupRefreshPhase.Messages(index, lanePubKeys.size))
            val memberPub = runCatching { pubKeyHex.hexToByteArray() }.getOrNull()
            if (memberPub != null) {
                val blinded = GroupCipher.deriveBlindedGroupId(blindingKey, memberPub).toHexString()
                runCatching { syncGroupMessages(api, walletAddress, groupId, blinded) }
            }
        }
        onProgress(GroupRefreshPhase.Rebuilding)
        val recovered = database.groupDao().getMessagesOnce(groupId, walletAddress).size - messagesBefore
        refreshRejections = null
        Log.i(
            "GroupRepository",
            "Refresh of ${groupId.take(12)} finished: recovered $recovered, archived ${rejections.epochRootsArchived} epoch roots, " +
                "rejected ${rejections.noRootForEpoch} (no root) / ${rejections.senderNotInRoster} (sender not in roster) / ${rejections.decryptFailed} (decrypt failed)"
        )
        lastRefreshRejections = rejections
        return recovered
    }

    /**
     * Why the last repair could not keep a message. Live only while [forceRefreshGroup] runs, so
     * a refresh that recovers nothing can say WHICH wall it hit instead of just "0".
     */
    data class GroupRefreshRejections(
        var noRootForEpoch: Int = 0,
        var senderNotInRoster: Int = 0,
        var decryptFailed: Int = 0,
        var epochRootsArchived: Int = 0,
    ) {
        val isEmpty: Boolean get() = noRootForEpoch == 0 && senderNotInRoster == 0 && decryptFailed == 0
    }

    @Volatile
    private var refreshRejections: GroupRefreshRejections? = null

    /** The counts from the most recent [forceRefreshGroup], for its completion sheet. */
    @Volatile
    var lastRefreshRejections: GroupRefreshRejections? = null
        private set

    /** What [forceRefreshGroup] is doing right now, for its progress sheet. */
    sealed interface GroupRefreshPhase {
        data object Invites : GroupRefreshPhase
        data object Control : GroupRefreshPhase
        data class Messages(val done: Int, val total: Int) : GroupRefreshPhase
        data object Rebuilding : GroupRefreshPhase
    }

    /**
     * Pages until the indexer runs out, rather than taking one 50-message page per sync.
     *
     * One page per sync meant a group whose history is longer than 50 messages could only catch
     * up 50 at a time - so a freshly imported wallet joined a busy group and saw a fragment of
     * it. The cursor advances per page, so an interrupted run resumes where it stopped.
     */
    private suspend fun syncGroupMessages(api: KasiaIndexerApi, walletAddress: String, groupId: String, blindedGroupIdHex: String) {
        val syncKey = "gcomm|$groupId|$blindedGroupIdHex"
        // 40 x 50 = 2000 messages in one sync - beyond any real group, and a bound so a
        // misbehaving cursor cannot loop forever.
        // The first run per key starts from NOTHING, not the stored cursor - see
        // [deepBackfilledGroupKeys]. Everything a pre-paging sync skipped lives before that
        // cursor, and walking forward from it can never reach any of it.
        val deep = !deepBackfilledGroupKeys.contains(walletAddress, syncKey)
        var cursor: String? = if (deep) null else database.groupDao().getGroupSyncCursor(syncKey, walletAddress)
        var pagesLeft = 40
        while (pagesLeft > 0) {
            pagesLeft -= 1
            // Log Out, a switch or Delete Account since this began: stop, and move nothing (D1).
            if (!signedInAs(walletAddress)) return
            val messages: List<GroupMessageIndexerResponse> = try {
                api.getGroupMessagesByBlindedGroupId(blindedGroupIdHex, cursor = cursor)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (signedInAs(walletAddress)) catchUpFailures.failed(walletAddress)
                Log.w("GroupRepository", "Catch-up gcomm fetch failed for group ${groupId.take(12)}", e)
                return
            }
            if (messages.isEmpty()) {
                markDeepBackfilled(walletAddress, syncKey)
                return
            }
            cursor = messages.lastOrNull()?.cursor
            // one write for the page (iOS 1c54aa68 `performBatch`, audit 2026-12-10 M7); left unwritten when the
            // account changes mid-page, with its claims, so the next run takes it again
            val groupPage = newGroupPage()
            for (msg in messages) {
                if (!signedInAs(walletAddress)) return
                val payloadString = reconstructPayloadString("kchat:1:gcomm:", msg.messagePayload) ?: continue
                val parsed = GroupCipher.parseGroupMessagePayload(payloadString) ?: continue
                ingestRow("gcomm", msg.txId) { handleIncomingGroupMessage(parsed, msg.txId, msg.blockTime, owner = walletAddress, batch = groupPage) }
            }
            try {
                groupPage.flush()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Not stored: the cursor stays, so the next run reads the page again.
                Log.w("GroupRepository", "Catch-up page for group ${groupId.take(12)} failed to store", e)
                return
            }
            // Cursor AFTER the page is ingested, never before. Written first, an interruption
            // between the write and the ingest left the cursor sitting past messages that were
            // never stored, and ordinary sync only ever walks forward, so that page was gone for
            // good.
            if (!advanceGroupSyncCursor(syncKey, walletAddress, cursor)) return
            // A short page is the last page. A FAILED fetch returns without marking, so a run
            // the indexer cut short retries from the beginning rather than leaving a hole behind.
            if (messages.size < 50) {
                markDeepBackfilled(walletAddress, syncKey)
                return
            }
        }
        // Page budget spent mid-stream. The walk from the start up to `cursor` was contiguous,
        // so resuming from it next run loses nothing - and marking the key is the only thing that
        // makes that resume happen. Without this, a stream longer than 2000 items restarted from
        // nothing every run and could never reach its own newest end.
        markDeepBackfilled(walletAddress, syncKey)
    }

    /**
     * Paged for the same reason as [syncGroupMessages], and it matters more here: control carries
     * epoch advances and roster changes, and stopping halfway through them leaves this device
     * holding a stale root that later messages cannot be decrypted against.
     */
    private suspend fun syncGroupControlBySender(api: KasiaIndexerApi, walletAddress: String, adminAddress: String) {
        val syncKey = "gctl|${adminAddress.lowercase()}"
        val resets = laneResets(walletAddress, syncKey)
        // Deep-backfilled once, like gcomm - and it matters more here. A skipped control message
        // is a skipped epoch root, and a member holding no root for the epoch an old message was
        // sent at cannot DECRYPT it, however many times it is fetched.
        val deep = !deepBackfilledGroupKeys.contains(walletAddress, syncKey)
        var cursor: String? = if (deep) null else database.groupDao().getGroupSyncCursor(syncKey, walletAddress)
        var pagesLeft = 40
        while (pagesLeft > 0) {
            pagesLeft -= 1
            // Log Out, a switch or Delete Account since this began: stop, and move nothing (D1).
            if (!signedInAs(walletAddress)) return
            val messages: List<GroupControlIndexerResponse> = try {
                api.getGroupControlBySender(adminAddress, cursor = cursor)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (signedInAs(walletAddress)) catchUpFailures.failed(walletAddress)
                Log.w("GroupRepository", "Catch-up gctl-by-sender fetch failed for admin ${adminAddress.takeLast(10)}", e)
                return
            }
            // to be read from its start again meanwhile: the next pass does
            if (laneResets(walletAddress, syncKey) != resets) return
            if (messages.isEmpty()) {
                markDeepBackfilled(walletAddress, syncKey)
                return
            }
            cursor = messages.lastOrNull()?.cursor
            for (msg in messages) {
                if (!signedInAs(walletAddress)) return
                val payloadString = reconstructPayloadString("kchat:1:gctl:", msg.messagePayload) ?: continue
                ingestRow("gctl", msg.txId) { handleIncomingControlMessage(payloadString, msg.sender, msg.blockTime, msg.txId, owner = walletAddress) }
            }
            // Cursor AFTER the page is ingested, never before. Written first, an interruption
            // between the write and the ingest left the cursor sitting past messages that were
            // never stored, and ordinary sync only ever walks forward, so that page was gone for
            // good.
            if (laneResets(walletAddress, syncKey) != resets) return
            if (!advanceGroupSyncCursor(syncKey, walletAddress, cursor)) return
            if (messages.size < 50) {
                markDeepBackfilled(walletAddress, syncKey)
                return
            }
        }
        // Page budget spent mid-stream. The walk from the start up to `cursor` was contiguous,
        // so resuming from it next run loses nothing - and marking the key is the only thing that
        // makes that resume happen. Without this, a stream longer than 2000 items restarted from
        // nothing every run and could never reach its own newest end.
        markDeepBackfilled(walletAddress, syncKey)
    }

    /**
     * Discovers "you were added to a group" via recipient-addressed `gctl` - the only catch-up
     * path that works before this device knows any group exists at all. See [syncGroups]. False when it couldn't be read to
     * its end.
     */
    private suspend fun syncGroupControlByRecipient(api: KasiaIndexerApi, walletAddress: String): Boolean {
        val syncKey = "gctl-recipient|${walletAddress.lowercase()}"
        val resets = laneResets(walletAddress, syncKey)
        // Paged like the other two. This is the path a seedless import discovers groups through,
        // so a wallet in more than 50 lifetime invites would otherwise find only some of them.
        val deep = !deepBackfilledGroupKeys.contains(walletAddress, syncKey)
        var cursor: String? = if (deep) null else database.groupDao().getGroupSyncCursor(syncKey, walletAddress)
        var pagesLeft = 40
        while (pagesLeft > 0) {
            pagesLeft -= 1
            // Log Out, a switch or Delete Account since this began: stop, and move nothing (D1).
            if (!signedInAs(walletAddress)) return false
            val messages: List<GroupControlIndexerResponse> = try {
                api.getGroupControlByRecipient(walletAddress, cursor = cursor)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (signedInAs(walletAddress)) catchUpFailures.failed(walletAddress)
                Log.w("GroupRepository", "Catch-up gctl-by-recipient fetch failed", e)
                return false
            }
            // to be read from its start again meanwhile: the next pass does
            if (laneResets(walletAddress, syncKey) != resets) return false
            if (messages.isEmpty()) {
                markDeepBackfilled(walletAddress, syncKey)
                return true
            }
            cursor = messages.lastOrNull()?.cursor
            for (msg in messages) {
                if (!signedInAs(walletAddress)) return false
                val payloadString = reconstructPayloadString("kchat:1:gctl:", msg.messagePayload) ?: continue
                ingestRow("gctl", msg.txId) { handleIncomingControlMessage(payloadString, msg.sender, msg.blockTime, msg.txId, owner = walletAddress) }
            }
            // Cursor AFTER the page is ingested, never before. Written first, an interruption
            // between the write and the ingest left the cursor sitting past messages that were
            // never stored, and ordinary sync only ever walks forward, so that page was gone for
            // good.
            if (laneResets(walletAddress, syncKey) != resets) return false
            if (!advanceGroupSyncCursor(syncKey, walletAddress, cursor)) return false
            if (messages.size < 50) {
                markDeepBackfilled(walletAddress, syncKey)
                return true
            }
        }
        // Page budget spent mid-stream. The walk from the start up to `cursor` was contiguous,
        // so resuming from it next run loses nothing - and marking the key is the only thing that
        // makes that resume happen. Without this, a stream longer than 2000 items restarted from
        // nothing every run and could never reach its own newest end.
        markDeepBackfilled(walletAddress, syncKey)
        return false
    }

    /**
     * Sync keys whose whole history has been walked from the beginning, per wallet, kept across
     * launches (iOS `kachat_group_deep_backfilled`, saved per account).
     *
     * A cursor only ever moves FORWARD, and until catch-up learned to page it advanced past a
     * whole 50-row page per sync - so on a device that synced while a group already had history,
     * everything before the cursor was skipped and walking forward can never reach it. The first
     * run per key starts from nothing instead, which the DAO's txId dedupe makes free to repeat.
     * Kept in memory only, every launch re-walked every group's lanes and control streams from
     * the beginning. Cleared with a repair's cursors, a deleted group and Delete Account.
     */
    // Concurrent: forceRefreshGroup's walk can overlap a catch-up (audit 2026-11-25 S10).
    private val deepBackfilledGroupKeys = GroupDeepBackfillMarks(
        load = { wallet -> deepBackfilledPrefs.getStringSet(wallet, null)?.toSet().orEmpty() },
        save = { wallet, keys ->
            if (keys.isEmpty()) deepBackfilledPrefs.edit().remove(wallet).apply()
            else deepBackfilledPrefs.edit().putStringSet(wallet, keys).apply()
        },
    )
    private val deepBackfilledPrefs by lazy { context.getSharedPreferences("kachat_group_deep_backfilled", Context.MODE_PRIVATE) }

    /**
     * One fetched row's ingest, on its own: a row that throws is logged and skipped. Without this
     * a single bad message - a stranger's malformed root, say - threw out of the page before its
     * cursor was written, so every later catch-up re-read it, threw again, and never got past it.
     */
    private suspend fun ingestRow(kind: String, txId: String?, ingest: suspend () -> Unit) {
        try {
            ingest()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nullable on purpose: Gson fills a missing tx_id with null, and this must not throw.
            Log.w("GroupRepository", "Skipped $kind ${txId?.take(12)}: it failed to apply", e)
        }
    }

    /** False, and nothing written, once [walletAddress] is no longer the account signed in: a
     *  page read across Log Out, a switch or Delete Account may hold rows that couldn't be applied
     *  (no key, or the other account's), and a cursor past them never comes back for them (audit
     *  2026-11-27 D1). Delete Account's wipe would also be undone by it. */
    private suspend fun advanceGroupSyncCursor(syncKey: String, walletAddress: String, cursor: String?): Boolean {
        if (!signedInAs(walletAddress)) return false
        if (cursor == null) return true
        database.groupDao().setGroupSyncCursor(GroupSyncCursorEntity(syncKey = syncKey, walletAddress = walletAddress, cursor = cursor))
        return true
    }

    /** A lane is read from its start again. One being read meanwhile doesn't write its own place over that ([laneResets], iOS
     *  e0b9b90f `readLaneAgain`). */
    private suspend fun readLaneAgain(walletAddress: String, syncKey: String) {
        laneResetCounts.merge("$walletAddress|$syncKey", 1, Int::plus)
        database.groupDao().deleteGroupSyncCursorsWithPrefix(walletAddress, syncKey)
        deepBackfilledGroupKeys.removeWhere(walletAddress) { it == syncKey }
    }

    private val laneResetCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private fun laneResets(walletAddress: String, syncKey: String): Int = laneResetCounts["$walletAddress|$syncKey"] ?: 0

    /** [deepBackfilledGroupKeys]' mark, only while [walletAddress] is still signed in (see
     *  [advanceGroupSyncCursor]). */
    private fun markDeepBackfilled(walletAddress: String, syncKey: String) {
        if (signedInAs(walletAddress)) deepBackfilledGroupKeys.mark(walletAddress, syncKey)
    }

    /**
     * Reverses the indexer's double-hex-encoding of `message_payload` (it hex-encodes the raw
     * on-chain sealed hex text as stored) back into the original `kchat:1:<type>:<hex>`
     * on-chain payload string, so it can feed straight into the same parse/decrypt path the live
     * block-scan uses.
     */
    private fun reconstructPayloadString(prefix: String, messagePayloadHex: String): String? {
        val asciiBytes = try { messagePayloadHex.hexToByteArray() } catch (e: Exception) { return null }
        val hexText = try { String(asciiBytes, Charsets.UTF_8) } catch (e: Exception) { return null }
        return prefix + hexText
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** x-only pubkey directly encoded in a standard (P2PK) Kaspa address's payload - null for any other address type or malformed input. */
    private fun xOnlyPubKeyOrNull(address: String): ByteArray? {
        return try {
            val (version, payload) = KaspaAddress.decode(address)
            if (version == 0x00.toByte() && payload.size == 32) payload else null
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Full group key material for the shared backup archive (see ChatHistoryArchive.groups) -
     * including the admin's groupSeed, which lives ONLY on the creating device and has no
     * on-chain invite for other devices of the same account to recover from. deviceId/msgCounter
     * are per-device and deliberately omitted (the importer mints its own).
     */
    suspend fun exportArchiveGroups(): List<ChatHistoryArchiveGroup> {
        val walletAddress = walletManager.getAddress()
        if (walletAddress.isEmpty()) return emptyList()
        return database.groupDao().getGroupsOnce(walletAddress).mapNotNull { entity ->
            // keys that can't be read now throw here, and the export says so: never a group left out quietly (iOS e0b9b90f, audit
            // 2027-01-02 L12). One whose keys are gone or damaged for good has nothing readable to keep.
            val bag = groupSecretStore.loadBag(walletAddress, entity.groupId) ?: return@mapNotNull null
            val members = try { gson.fromJson<List<GroupMember>>(entity.membersJson, membersListType) ?: emptyList() } catch (e: Exception) { emptyList() }
            ChatHistoryArchiveGroup(
                groupId = entity.groupId,
                name = entity.name,
                isAdmin = entity.isAdmin,
                adminAddress = entity.adminAddress,
                adminSigningPub = entity.adminXOnlyPubKeyHex,
                groupSeed = bag.groupSeed,
                groupRootEpoch = bag.groupRootEpoch,
                blindingKey = bag.blindingKey,
                currentEpoch = bag.currentEpoch,
                previousRoots = bag.previousRoots,
                members = members.map { ChatHistoryArchiveGroupMember(it.address, it.xOnlyPubKeyHex, it.isAdmin) },
                messages = run {
                    val groupIdBytes = try { entity.groupId.hexToByteArray() } catch (e: Exception) { return@run emptyList() }
                    database.groupDao().getMessagesOnce(entity.groupId, walletAddress).mapNotNull { row ->
                        // one that never went out isn't history
                        if (row.txId.startsWith("pending_")) return@mapNotNull null
                        val decoded = decryptEntity(row, bag, groupIdBytes) ?: return@mapNotNull null
                        // Membership system lines are re-derived from roster changes on each device —
                        // don't ship them in the backup (they'd re-appear out of context on restore).
                        if (decoded.isSystemMessage()) return@mapNotNull null
                        ChatHistoryArchiveGroupMessage(
                            msgIdHex = row.msgIdHex.ifEmpty { null }, txId = row.txId,
                            senderAddress = decoded.senderAddress, senderIdHex = row.senderIdHex.ifEmpty { null },
                            content = decoded.content, blockTime = decoded.blockTimestamp, isOutgoing = decoded.isOutgoing
                        )
                    }
                },
                photo = entity.photoHex,
                edits = com.kachat.app.models.ChatArchiveSides.edits(
                    database.messageEditDao().getEditsForGroup(entity.groupId, walletAddress).first()),
                reactions = com.kachat.app.models.ChatArchiveSides.reactions(
                    database.reactionDao().getReactionsForGroup(entity.groupId, walletAddress).first()),
            )
        }
    }

    /**
     * Restore groups from a shared backup archive. Recovers admin groups (groupSeed present) as
     * well as member ones. Mints a fresh deviceId per group so this device's sends can't collide
     * with msg_ids the exporting device already used; never downgrades a newer epoch. A group this
     * phone is already further along with keeps its own keys, name and members; the archive adds its
     * messages and the older keys (until 2027-01-01 it was passed over, its history with it, iOS 02665da9).
     */
    suspend fun importArchiveGroups(groups: List<ChatHistoryArchiveGroup>) {
        val walletAddress = walletManager.getAddress()
        if (walletAddress.isEmpty()) return
        val deletedHere = withContext(Dispatchers.IO) {
            com.kachat.app.services.DeletedMessageLog.all(context, com.kachat.app.services.DeletedMessageLog.Kind.GROUP, walletAddress)
        }
        for (g in groups) {
            if (!signedInAs(walletAddress)) throw accountChanged()
            // Never resurrect a group you deleted (tombstoned) — same rule as the on-chain path.
            if (groupSecretStore.isTombstoned(walletAddress, g.groupId, g.adminSigningPub)) continue
            if (g.groupRootEpoch == null || g.blindingKey == null) continue
            // another admin's group under an id this phone already has is not that group (iOS `importArchiveGroups`)
            val held = database.groupDao().getGroup(g.groupId, walletAddress)
            if (held != null && !sameGroupAdmin(held.adminXOnlyPubKeyHex, g.adminSigningPub)) continue
            // In one step against the bag as stored (see applyRootPayload), so a send racing the
            // restore keeps the counter it reserved.
            var keepsOwnKeys = false
            val bag = groupSecretStore.updateBag(walletAddress, g.groupId) { existing ->
                keepsOwnKeys = keepsOwnGroupKeys(existing, g)
                bagFromArchive(existing, g, isHeld = held != null) { GroupCipher.generateDeviceId().toHexString() }
            } ?: continue
            // A root the seed doesn't make came the quantum-safe way: noted before anything can send the admin's own copy, which
            // went out today's way until the chain was read (iOS 02665da9, audit 2027-01-01).
            val seeded = bag.groupSeed?.let { seed ->
                runCatching { GroupCipher.deriveGroupRootEpoch(seed.hexToByteArray(), g.groupId.hexToByteArray(), bag.currentEpoch).toHexString() }.getOrNull()
            }
            if (seeded != null && seeded != bag.groupRootEpoch.lowercase()) QuantumSafeGroupEpochs.note(g.groupId, bag.currentEpoch, walletAddress)

            val archivedPhoto = g.photo?.takeIf { it.isNotEmpty() && groupPhotoIsStorable(it) }
            if (held != null && keepsOwnKeys) {
                if (archivedPhoto != null && held.photoHex == null) database.groupDao().upsertGroup(held.copy(photoHex = archivedPhoto))
            } else {
                val roster = g.members.map { GroupMember(it.address, it.xOnlyPubKeyHex ?: "", it.isAdmin, null) }
                database.groupDao().upsertGroup(
                    GroupEntity(
                        groupId = g.groupId, walletAddress = walletAddress, name = g.name,
                        adminAddress = g.adminAddress ?: "", adminXOnlyPubKeyHex = g.adminSigningPub ?: "",
                        currentEpoch = bag.currentEpoch, isAdmin = g.isAdmin, membersJson = gson.toJson(roster),
                        createdAt = held?.createdAt ?: System.currentTimeMillis(),
                        // Restored history is never unread: advance lastReadAt past every message this
                        // archive carries (never backward - a newer read marker this device already holds
                        // wins). Without this, restoring onto a fresh install left lastReadAt null, so the
                        // whole restored thread counted as unread (plus the "never opened" badge). A group
                        // restored with no messages stamps "now" - a restore is history, not a new invite.
                        lastReadAt = maxOf(
                            held?.lastReadAt ?: 0L,
                            g.messages.orEmpty().maxOfOrNull { it.blockTime } ?: 0L
                        ).takeIf { it > 0L } ?: System.currentTimeMillis(),
                        photoHex = archivedPhoto ?: held?.photoHex
                    )
                )
            }

            // Restore decrypted message history as negative-epoch sentinel rows (content hex =
            // UTF-8 plaintext), deduped by txId via the DAO's IGNORE-on-conflict insert.
            val restored = HashSet<String>()
            for (m in g.messages.orEmpty()) {
                val txId = m.txId?.takeIf { it.isNotEmpty() } ?: ("imported_" + (m.msgIdHex ?: java.util.UUID.randomUUID().toString()))
                // one deleted on this phone stays deleted
                if (txId in deletedHere) continue
                val contentHex = m.content.toByteArray(Charsets.UTF_8).toHexString()
                val row = database.groupDao().insertMessage(
                    GroupMessageEntity(
                        txId = txId, walletAddress = walletAddress, groupId = g.groupId,
                        senderAddress = m.senderAddress, senderIdHex = m.senderIdHex ?: "", epoch = -1L,
                        msgIdHex = m.msgIdHex ?: "", contentEncryptedHex = contentHex,
                        blockTimestamp = m.blockTime, isOutgoing = m.isOutgoing, deliveryStatus = "sent"
                    )
                )
                if (row != -1L) restored += txId
            }
            for (edit in g.edits.orEmpty()) {
                if (edit.targetTxId in deletedHere) continue
                val target = database.groupDao().getMessage(edit.targetTxId, walletAddress)?.takeIf { it.groupId == g.groupId } ?: continue
                if (!com.kachat.app.models.ChatArchiveSides.isNewer(edit, database.messageEditDao().getEdit(edit.targetTxId, walletAddress))) continue
                database.messageEditDao().upsertEdit(
                    com.kachat.app.models.MessageEditEntity(
                        targetTxId = edit.targetTxId, walletAddress = walletAddress, editorAddress = target.senderAddress ?: "",
                        text = com.kachat.app.util.MessageEdit.clip(edit.text), editTxId = edit.editTxId, blockTimestamp = edit.blockTime, groupId = g.groupId,
                    )
                )
            }
            // a message this phone already had keeps its own: one taken back since isn't put back
            for (reaction in g.reactions.orEmpty()) {
                if (reaction.targetTxId !in restored) continue
                database.reactionDao().upsertReaction(
                    com.kachat.app.models.ReactionEntity(
                        targetTxId = reaction.targetTxId, walletAddress = walletAddress, reactorAddress = reaction.reactorAddress,
                        emoji = reaction.emoji, reactionTxId = reaction.reactionTxId, blockTimestamp = reaction.blockTime, groupId = g.groupId,
                    )
                )
            }
        }
    }

    /**
     * Clears all local group data (Room + Keystore secrets) for [walletAddress] - mirrors
     * [ChatRepository.wipeAllLocalDataForAddress]'s signature/semantics exactly (an explicit
     * Danger Zone action, not an automatic side effect of logout/delete-wallet, and must work
     * for any address, not just whichever wallet happens to be active right now).
     */
    suspend fun clearAllLocalData(walletAddress: String) {
        // What is deleted below is overwritten, not just unlinked, and the log is emptied after
        // (iOS 83806b3d: Delete Account destroys the group store's files).
        withContext(Dispatchers.IO) { KaChatDatabase.overwriteDeletedContent(database) }
        val groups = database.groupDao().getGroupsOnce(walletAddress)
        for (group in groups) {
            groupSecretStore.deleteBag(walletAddress, group.groupId)
            completedGroupTxIds.clear()
        }
        database.groupDao().deleteAllGroups(walletAddress)
        database.groupDao().deleteAllMessages(walletAddress)
        database.groupDao().deleteGroupSyncCursorsForWallet(walletAddress)
        deepBackfilledGroupKeys.clearWallet(walletAddress)
        groupsAwaitingRoot.clear(walletAddress)
        lostRewalkPrefs.edit().remove(walletAddress).apply()
        // late arrivals held unread (iOS 46bde0ad `groupLateUnreadKey`, audit 2026-12-01-3 C2)
        updateLateUnread(walletAddress) { emptyMap() }
        groupSecretStore.clearInviteData(walletAddress)
        withContext(Dispatchers.IO) { groupSeenMessages.forgetWallet(walletAddress) }
        chainCatchUpCursors.keys.removeAll { it.startsWith("$walletAddress|") }
        allGroupsCursors.remove(walletAddress)
        parkedGroupEdits.forgetWallet(walletAddress)
        rootOwedRevision.update { it + 1 }
        inviteStateChanged()
        withContext(Dispatchers.IO) { KaChatDatabase.emptyWriteAheadLog(database) }
        // A catch-up already past its account check when this ran can still write one cursor or
        // mark back. Once it has stopped (it does at its next check), those go again, or a later
        // import of the same words starts past this account's invites (audit 2026-11-27 D1).
        // Not waited for: Delete Account doesn't wait on an indexer read.
        senderProofScope.launch {
            catchUpMutex.withLock {
                if (signedInAs(walletAddress)) return@withLock
                database.groupDao().deleteGroupSyncCursorsForWallet(walletAddress)
                deepBackfilledGroupKeys.clearWallet(walletAddress)
            }
        }
    }
}

/** [GroupRepository.decryptedCache]'s bound: entries, and the longest content kept (a long
 *  text fits; a media part's base64 is decrypted again when asked for, not held). */
internal const val GROUP_DECRYPT_CACHE_MAX_ENTRIES = 2000
internal const val GROUP_DECRYPT_CACHE_MAX_CONTENT = 16 * 1024

/** The decrypt cache's key: the same transaction is a row under each account holding the group. */
internal fun groupDecryptCacheKey(walletAddress: String, txId: String): String = "$walletAddress|$txId"

/** Group work begun for [owner] may go on: signed in, and [owner] is the active account
 *  ([active]). Audit 2026-11-27 D1-D3. */
internal fun groupWorkStillFor(owner: String, loggedOut: Boolean, active: String?): Boolean =
    !loggedOut && active != null && active == owner

/** Whether a group control send that threw [e] is tried again: only a plain failure (UTXO
 *  contention, no connection). Never an account change, a cancel, or an outcome not known, which
 *  may have landed (audit 2026-11-27 D5). */
internal fun controlSendMayRetry(e: Exception): Boolean =
    e !is GroupSendAccountChangedException &&
        e !is com.kachat.app.services.SendOutcomeUnknownException &&
        e !is kotlinx.coroutines.CancellationException &&
        // no node, not enough Kaspa: another try in 1.8 s fails the same way (iOS 1c54aa68, audit 2026-12-10-5 M5)
        !groupSendHitsEveryMember(e)

/** What a send still pending from a run that ended becomes: Not confirmed, never Failed with a
 *  Retry, since it may have landed (audit 2026-11-27 D6). */
internal fun settledLeftoverGroupSendStatus(): String = "warning"

/** A cached decrypt with [row]'s own plaintext columns - its sender, direction, status and time,
 *  which are the account's and can change - over the cached ones. */
internal fun GroupMessage.withRowState(row: GroupMessageEntity): GroupMessage =
    if (senderAddress == row.senderAddress && isOutgoing == row.isOutgoing &&
        deliveryStatus == row.deliveryStatus && blockTimestamp == row.blockTimestamp
    ) this
    else copy(senderAddress = row.senderAddress, isOutgoing = row.isOutgoing, deliveryStatus = row.deliveryStatus, blockTimestamp = row.blockTimestamp)

/**
 * Which group sync streams each wallet has walked from the beginning (see
 * [GroupRepository]'s `deepBackfilledGroupKeys`): read from [load] the first time a wallet is
 * asked about, every change written back through [save] whole.
 */
internal class GroupDeepBackfillMarks(
    private val load: (wallet: String) -> Set<String>,
    private val save: (wallet: String, keys: Set<String>) -> Unit,
) {
    private val byWallet = java.util.concurrent.ConcurrentHashMap<String, MutableSet<String>>()

    private fun keysFor(wallet: String): MutableSet<String> = byWallet.computeIfAbsent(wallet) {
        java.util.concurrent.ConcurrentHashMap.newKeySet<String>().apply { addAll(load(wallet)) }
    }

    fun contains(wallet: String, syncKey: String): Boolean = syncKey in keysFor(wallet)

    fun mark(wallet: String, syncKey: String) {
        val keys = keysFor(wallet)
        if (keys.add(syncKey)) persist(wallet, keys)
    }

    fun removeWhere(wallet: String, predicate: (String) -> Boolean) {
        val keys = keysFor(wallet)
        if (keys.removeIf { predicate(it) }) persist(wallet, keys)
    }

    fun clearWallet(wallet: String) = synchronized(this) {
        byWallet.remove(wallet)
        save(wallet, emptySet())
    }

    // The snapshot is taken under the lock, so the last write always holds every mark made.
    private fun persist(wallet: String, keys: Set<String>) = synchronized(this) { save(wallet, keys.toSet()) }
}

/** A queued group send whose turn came after another account was signed in (iOS 83806b3d
 *  `GroupSendAccountChangedError`): refused, and nothing more about it is written. */
class GroupSendAccountChangedException(message: String) : IllegalStateException(message)

/** A group message that wasn't sealed, so nothing was sent or kept: the composer can have it back
 *  (iOS f5def5c8 `GroupChatService.NotSealedError`, audit 2026-12-05 L9). Its text is the cause's. */
class GroupNotSealedException(cause: Exception) : IllegalStateException(cause.message, cause)

/** A live group pass starts this far before its cursor, for indexer clock skew and reorgs (iOS). */
private const val LIVE_POLL_REWIND_MS = 10_000L

/** Rows per `since` page; a full page is followed straight away. */
private const val LIVE_POLL_PAGE = 200

/** The most members besides the admin, as at creation (iOS `GroupChatService.maxGroupMembers`). */
internal const val MAX_GROUP_MEMBERS = 50

/** 300 KB of photo as hex (iOS `maxStoredGroupPhotoHexChars`). */
internal const val MAX_STORED_GROUP_PHOTO_HEX_CHARS = 600_000

/** Whether a group photo (hex) may be kept: none at all, or at most 300 KB (iOS 47463893, audit 2026-12-17-2). */
internal fun groupPhotoIsStorable(hex: String?): Boolean = hex == null || hex.length <= MAX_STORED_GROUP_PHOTO_HEX_CHARS

/** A group push's one-group read looks back this far: the message was mined just before the
 *  push, and the read rewinds [LIVE_POLL_REWIND_MS] more (audit 2026-11-25 N10). */
private const val PUSH_CATCH_UP_LOOKBACK_MS = 2 * 60 * 1000L

/** A push's full catch-up is skipped when one for the wallet finished this recently, so a burst
 *  of unreadable pushes runs it once (audit 2026-11-25 N10). */
internal const val PUSH_CATCH_UP_COALESCE_MS = 60_000L

/** [GroupRepository]'s `quantumSafeRoot`, byte for byte iOS 953af3a1's: HKDF-SHA256 of the account's quantum-safe root, salt
 *  "kachat-pq-group-root-v1", info the group id, the epoch as 8 bytes big-endian and SHA-256 of the members' addresses,
 *  lowercase, sorted, joined by "\n"; 32 bytes. */
internal fun quantumSafeGroupRoot(accountRoot: ByteArray, groupIdBytes: ByteArray, epoch: Long, memberAddresses: List<String>): ByteArray {
    val members = memberAddresses.map { it.lowercase() }.sorted().joinToString("\n")
    val membersHash = java.security.MessageDigest.getInstance("SHA-256").digest(members.toByteArray(Charsets.UTF_8))
    val epochBytes = ByteArray(8) { ((epoch ushr (8 * (7 - it))) and 0xFF).toByte() }
    return com.kachat.app.services.quantumsafe.QuantumSafeKeys.hkdf(
        accountRoot, "kachat-pq-group-root-v1", groupIdBytes + epochBytes + membersHash,
    )
}

/** How long a catch-up that began reading covers a request to open a group (iOS 953af3a1 `catchUpCoversFor`, audit 2026-12-21 B1). */
internal const val CATCH_UP_COVERS_MS = 30_000L

/**
 * Whether a catch-up for [wallet], running ([runningFor], began reading at [readAt], null before it has) or last done (began
 * reading at [last]), already reads what a request now would (iOS 953af3a1 `catchUpCoversRequestNow`, audit 2026-12-21 B1).
 * One that hasn't begun reading always does; with [recent], one that began within [CATCH_UP_COVERS_MS] too, only while K is
 * [active] (where the live pass and the open group's poll read what lands after; a push wake in the background has neither).
 */
internal fun groupCatchUpCovers(
    runningFor: String?, readAt: Long?, last: Pair<String, Long>?, wallet: String, recent: Boolean, active: Boolean, nowMs: Long,
): Boolean {
    val running = runningFor == wallet
    if (running && readAt == null) return true
    if (!recent || !active) return false
    if (running && readAt != null && nowMs - readAt in 0 until CATCH_UP_COVERS_MS) return true
    if (last != null && last.first == wallet && nowMs - last.second in 0 until CATCH_UP_COVERS_MS) return true
    return false
}

/** Whether the catch-up [last] (wallet, finished at) covers [wallet] at [nowMs] within [windowMs];
 *  never with no window, for another wallet, or with a clock that went back. */
internal fun catchUpIsFresh(last: Pair<String, Long>?, wallet: String?, nowMs: Long, windowMs: Long): Boolean {
    if (windowMs <= 0L || last == null || wallet == null || last.first != wallet) return false
    return nowMs - last.second in 0 until windowMs
}

/** Member lanes per `since` read: the indexer takes at most this many ids in one request (iOS
 *  `liveIdsPerRead`). */
internal const val LIVE_IDS_PER_READ = 256

/**
 * Where a live pass leaves its cursor (iOS audit 2026-11-24 #14): as far as the chunk of member
 * lanes not read to its end ([chunkReached]) that got least far, else the newest of them all, never
 * behind where it started.
 */
internal fun liveCursorAfterChunks(startCursor: Long, chunkReached: List<Long>, newestOfAll: Long? = null): Long =
    maxOf(startCursor, chunkReached.minOrNull() ?: newestOfAll ?: startCursor)

/** How far back the chain is read for groups while the indexer is down (iOS chainCatchUpLookbackMs). */
private const val CHAIN_CATCH_UP_LOOKBACK_MS = 3L * 24 * 60 * 60 * 1000

private val GCOMM_PREFIX_HEX = "kchat:1:gcomm:".toByteArray(Charsets.US_ASCII).toHexString()

private val GCTL_PREFIX_HEX = "kchat:1:gctl:".toByteArray(Charsets.US_ASCII).toHexString()

private val LEGACY_GCOMM_PREFIX_HEX = "ciph_msg:1:gcomm:".toByteArray(Charsets.US_ASCII).toHexString()

private val LEGACY_GCTL_PREFIX_HEX = "ciph_msg:1:gctl:".toByteArray(Charsets.US_ASCII).toHexString()

private const val MAX_FORMER_MEMBERS_PER_GROUP = 64

/** A removal's lane is read for this long after this device learned of it: long enough for the
 *  catch-up that found the removal to have read that lane past it (iOS formerMemberLaneMs). */
private const val FORMER_MEMBER_LANE_MS = 30L * 24 * 60 * 60 * 1000

/**
 * Whether the push registration watches every one of [groupIds]: none is in [silent], and none
 * has a member in [quietEntries] (`"<groupId>|<address>"`, muted or hidden) - those get no push
 * (iOS `pushCoversGroupTraffic`, audit 2026-11-27 B4).
 */
internal fun pushWatchesAllGroups(groupIds: List<String>, silent: Set<String>, quietEntries: Set<String>): Boolean =
    groupIds.all { id -> id !in silent && quietEntries.none { it.startsWith("$id|") } }

/** Whether an archive's group is the one held: the same admin (iOS `importArchiveGroups`). */
internal fun sameGroupAdmin(held: String, archived: String?): Boolean = held.equals(archived.orEmpty(), ignoreCase = true)

/** A message opened with its epoch's root, else with another root that epoch had ([GroupBag.replacedRoots], iOS 02665da9 `openMessage`). */
internal fun openGroupMessage(
    ciphertext: ByteArray, roots: List<ByteArray>, bag: GroupBag, groupId: ByteArray, epoch: Long, senderId: ByteArray, msgId: ByteArray,
): String? {
    val others = bag.replacedRoots?.get(epoch).orEmpty().mapNotNull { runCatching { it.hexToByteArray() }.getOrNull() }
    return (roots + others).firstNotNullOfOrNull { GroupCipher.decryptMessage(ciphertext, it, groupId, epoch, senderId, msgId) }
}

/** Whether the keys held are the archive's or newer: they stay the current ones (iOS 02665da9). */
internal fun keepsOwnGroupKeys(existing: GroupBag?, g: ChatHistoryArchiveGroup): Boolean =
    existing != null && existing.groupRootEpoch.isNotBlank() && existing.currentEpoch >= g.currentEpoch

/**
 * The keys held after an archive's group is read in (iOS 02665da9 `restoreArchiveGroups`). Every root either side has is kept:
 * [GroupBag.previousRoots] is the only way a NON-ADMIN decrypts epochs the group has already left (the re-derive fallback needs
 * groupSeed, which only the admin holds), and a second one for an epoch goes in [GroupBag.replacedRoots].
 */
internal fun bagFromArchive(existing: GroupBag?, g: ChatHistoryArchiveGroup, isHeld: Boolean, newDeviceId: () -> String): GroupBag? {
    val root = g.groupRootEpoch ?: return null
    val blindingKey = g.blindingKey ?: return null
    val roots = buildMap {
        existing?.previousRoots?.let { putAll(it) }
        g.previousRoots?.forEach { (epoch, other) -> putIfAbsent(epoch, other) }
        // Moving to a newer epoch retires the root we currently hold - keep it, or this
        // restore would lose the very history it is being asked to preserve.
        if (existing != null && existing.currentEpoch < g.currentEpoch) put(existing.currentEpoch, existing.groupRootEpoch)
    }.toMutableMap()
    // Without the group on the phone, the saved version would refuse the chain's newer members (`completeJoin`).
    val rosterVersion = if (isHeld) existing?.rosterVersion else null
    var bag = if (existing != null && keepsOwnGroupKeys(existing, g)) {
        if (existing.currentEpoch > g.currentEpoch) roots.putIfAbsent(g.currentEpoch, root)
        existing.copy(groupSeed = existing.groupSeed ?: g.groupSeed, rosterVersion = rosterVersion, previousRoots = roots.ifEmpty { null })
    } else {
        GroupBag(
            groupId = g.groupId, groupSeed = g.groupSeed ?: existing?.groupSeed, groupRootEpoch = root,
            blindingKey = blindingKey, currentEpoch = g.currentEpoch, deviceId = existing?.deviceId ?: newDeviceId(),
            msgCounter = if (existing != null && existing.currentEpoch == g.currentEpoch) existing.msgCounter else 0L,
            selfInviteEpoch = existing?.selfInviteEpoch, previousRoots = roots.ifEmpty { null }, rosterVersion = rosterVersion,
            replacedRoots = existing?.replacedRoots,
        )
    }
    // another root the archive has for an epoch messages also went out under
    for ((epoch, other) in listOf(g.currentEpoch to root) + g.previousRoots.orEmpty().toList()) bag = bag.withReplacedRoot(other, epoch) ?: bag
    return bag
}
