package com.kachat.app.ui.screens

import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.IconButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.MarkEmailRead
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Share
import com.kachat.app.ui.components.FloatingActionItem
import androidx.compose.ui.semantics.customActions
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.ContentScale
import androidx.navigation.NavController
import coil.compose.SubcomposeAsyncImage
import com.kachat.app.R
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.viewmodels.WalletViewModel
import com.kachat.app.viewmodels.ConnectionViewModel
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.models.avatarFallbackText
import com.kachat.app.models.displayName
import com.kachat.app.models.liveNameFor
import com.kachat.app.models.Conversation
import com.kachat.app.models.MessageEntity
import com.kachat.app.util.MessageReply
import com.kachat.app.util.findFragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import kotlinx.coroutines.launch

/** One row of the Chats list (iOS d1844582 `ChatListEntry`): chats and groups share it, by latest
 *  activity. [id] is what Select mode tracks. */
private sealed interface ChatListEntry {
    val id: String

    data class Chat(val convo: Conversation) : ChatListEntry {
        override val id get() = "c:${convo.contact.id}"
    }

    data class Group(val convo: com.kachat.app.repository.GroupConversation) : ChatListEntry {
        override val id get() = "g:${convo.group.groupId}"
    }

    /** A public room (iOS 148a5331; on the Public Chats page since 961fc05a). */
    data class Room(val channel: com.kachat.app.models.BroadcastChannelEntity) : ChatListEntry {
        override val id get() = "r:${channel.channelName}"
    }

    /** A bot added to Chats, with its chat when there is one (iOS 709ab132, db9dc228, 1e5ef6ca). */
    data class Bot(val entry: ChatViewModel.BotEntry) : ChatListEntry {
        override val id get() = botPinId(entry.bot)
    }
}

/**
 * Opened from outside (a notification) with the filter hiding it: the filter goes back to All (iOS
 * db9dc228). The chat, group or bot says it opened; the list checks when it shows.
 */
internal object ChatsFilterRoute {
    /** The filter of what opened: a chat, a group or a bot's chat; null when nothing opened since. */
    var opened by mutableStateOf<ChatsListFilter?>(null)
}

/**
 * Chats tab: everything in one list (iOS db9dc228, owner 2026-12-02, ending a few days of separate
 * pages): chats, groups, public chats and bots by latest activity, with the title as its filter
 * ([ChatsListFilter], [com.kachat.app.ui.components.TitlePicker]). The search field always shows under the
 * title (iOS 0cfb9cd4): what matches by name, then every message on this phone with the words typed, each opening its
 * chat at that message. The icon at the top left opens Contacts (iOS a512e744). Pins are circles above the list in a grid ([PinnedGrid]), 4 across and 2 down, at
 * most [MAX_CHAT_PINS] of any kind.
 *
 * Select works on any mix: read, unread, silence, pin and delete, leaving out of Delete your own
 * chat, which always stays. Chat Actions raises New Chat, New Group Chat, Add Public Chat and Add Bot.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterialApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ChatsScreen(
    navController: NavController,
    walletViewModel: WalletViewModel = hiltViewModel(),
    connectionViewModel: ConnectionViewModel = hiltViewModel(),
    chatViewModel: ChatViewModel = hiltViewModel(),
    /** Public Chats: the rooms listed with the chats (iOS 148a5331 `PublicChatService`). */
    broadcastViewModel: com.kachat.app.viewmodels.BroadcastViewModel = hiltViewModel(),
    messageSearch: com.kachat.app.viewmodels.MessageSearchViewModel = hiltViewModel(),
) {
    val balance by walletViewModel.fullBalance.collectAsState()
    // The chat list leaves out Message Requests and blocked chats - requests sit behind their own
    // row, and neither counts toward the unread badge (iOS f7ca401, 84e3402).
    // Lists stop with the app in the background (audit 2026-11-25 R6).
    val chatListConversations by chatViewModel.chatListConversations.collectAsStateWhileStarted()
    // Each chat's last message previews with its newest edit (iOS 961fc05a).
    val chatPreviewEdits by chatViewModel.chatPreviewEdits.collectAsState()
    // A bot is its own row ([ChatListEntry.Bot]), not one of the chats (iOS db9dc228).
    val conversations = remember(chatListConversations) {
        chatListConversations.filterNot { com.kachat.app.models.KaChatBot.isBot(it.contact.id) }
    }
    val botEntries by chatViewModel.botEntries.collectAsState()
    val groupConversations by chatViewModel.groupConversations.collectAsStateWhileStarted()
    val messageRequests by chatViewModel.messageRequests.collectAsState()
    // Groups you were added to wait in Message Requests too (iOS bfe9f022).
    val pendingGroupInvites by chatViewModel.pendingGroupInvites.collectAsState()
    MessageRequestsDeepLinkEffect(navController)
    val latestReactionByContact by chatViewModel.latestReactionByContact.collectAsState()
    val chatFetchStates by chatViewModel.chatFetchStates.collectAsState()
    val myAddress by walletViewModel.address.collectAsState()
    val isRefreshingChats by chatViewModel.isRefreshing.collectAsState()
    val isRefreshingGroups by chatViewModel.isRefreshingGroups.collectAsState()
    val isRefreshing = isRefreshingChats || isRefreshingGroups
    // kept for coming back from a chat a found message opened (iOS 0cfb9cd4)
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSelectionMode by remember { mutableStateOf(false) }
    /** Select mode's chats and groups, as [ChatListEntry.id]s. */
    var selectedEntryIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showBulkDeleteConfirmation by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val haptic = com.kachat.app.util.rememberHaptics()
    // The screen picked from the bottom-right + (iOS db9dc228 `CreateOpen`).
    var newSheet by remember { mutableStateOf<ChatsNewPage?>(null) }
    // The public chats tip's Find Public Chats (iOS 63daa3ed `AddPublicChatRouteTaker`): Add Public Chat, once Chats is up.
    LaunchedEffect(Unit) {
        AddPublicChatRoute.pending.collect { pending ->
            if (!pending) return@collect
            AddPublicChatRoute.pending.value = false
            // after Chats comes up (the route's tab switch closes what was open)
            kotlinx.coroutines.delay(400L)
            newSheet = ChatsNewPage.NEW_PUBLIC_CHAT
        }
    }
    // Public rooms (iOS 148a5331 ChatListView): only the ones the person added (none at the start
    // since iOS 824a30bb), by latest activity; a room handed over by a tapped notification or a
    // room link opens here.
    val listedRooms by broadcastViewModel.listedChannels.collectAsState()
    val roomSummaries by broadcastViewModel.roomSummaries.collectAsState()
    val roomSenderAliases by broadcastViewModel.contactAliases.collectAsState()
    /** A room you made, waiting on its delete confirmation (one the indexer keeps leaves at once:
     *  it can be added again from Add Public Chat). */
    var roomToLeave by remember { mutableStateOf<String?>(null) }
    /** What the list shows, picked from the title (iOS db9dc228 `listFilter`). */
    var listFilter by rememberSaveable { mutableStateOf(ChatsListFilter.ALL) }
    // Opened from outside with the filter hiding it: back to everything, from the first frame.
    fun takeOpened() {
        val opened = ChatsFilterRoute.opened ?: return
        ChatsFilterRoute.opened = null
        if (listFilter != opened) listFilter = ChatsListFilter.ALL
    }
    remember { takeOpened(); true }
    LaunchedEffect(ChatsFilterRoute.opened) { takeOpened() }
    // A room link or push, likewise (iOS `openRoomFromHandoff`).
    PublicRoomHandoffEffect(navController, broadcastViewModel, onHandoff = { if (!listFilter.showsRooms) listFilter = ChatsListFilter.ALL })
    // Chats tapped again on the dock (iOS 824a30bb `.chatsTabReselected`, owner 2026-11-26): an
    // open chat, group or room closes back to the list (the dock's own navigation pops it); on
    // the list, the filter goes back to All (iOS db9dc228). The list starts from the taps made
    // before it showed, so coming back from a chat doesn't change it.
    // Not saved: the counter starts again with a recreated process, so a saved one would ignore
    // the next taps until it caught up.
    val tabReselectSignal by walletViewModel.tabReselectSignal.collectAsState()
    var handledReselect by remember { mutableStateOf(tabReselectSignal.first) }
    LaunchedEffect(tabReselectSignal) {
        if (tabReselectSignal.first <= handledReselect) return@LaunchedEffect
        handledReselect = tabReselectSignal.first
        if (tabReselectSignal.second != com.kachat.app.ui.Screen.Chats.route) return@LaunchedEffect
        newSheet = null
        if (isSelectionMode || selectedEntryIds.isNotEmpty()) {
            isSelectionMode = false
            selectedEntryIds = emptySet()
        }
        listFilter = ChatsListFilter.ALL
    }

    // The chats ("c:<address>") and bots ("b:<address>") pinned, newest pin first, saved per wallet
    // (iOS 7abc06e, 948c57ec). The key once held groups too, as "g:<groupId>"; they're ignored
    // (iOS a53d343).
    val circlePins by remember(myAddress) {
        myAddress?.let { chatViewModel.chatCirclePins(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    // Group ids pinned up into the same row, newest pin first, saved per wallet (iOS d1844582).
    val groupPins by remember(myAddress) {
        myAddress?.let { chatViewModel.groupPins(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    // Public rooms pinned up into the same row (room names), newest pin first, saved per wallet
    // (iOS 2026-11-23 `kachat_room_pins_<wallet>`).
    val roomPins by remember(myAddress) {
        myAddress?.let { chatViewModel.roomPins(it) } ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsState(initial = emptyList())
    /** What's pinned, the first [MAX_CHAT_PINS] of it (iOS db9dc228 `resolvedPins`). */
    val resolvedPins = remember(conversations, botEntries, groupConversations, listedRooms, circlePins, groupPins, roomPins) {
        resolveChatPins(
            groupPins = groupPins,
            roomPins = roomPins,
            threadPins = circlePins,
            groups = groupConversations.mapTo(HashSet()) { it.group.groupId },
            rooms = listedRooms.mapTo(HashSet()) { it.channelName },
            threads = conversations.mapTo(HashSet()) { chatPinId(it.contact.id) } + botEntries.map { botPinId(it.bot) },
        )
    }
    /** False, with a word about it, when there's no room for another pin (iOS `canAddPin`). */
    fun canAddPin(): Boolean {
        if (resolvedPins.count < MAX_CHAT_PINS) return true
        IosToasts.error(context.getString(R.string.db9_pin_limit))
        return false
    }
    /** The pin or row being held, lifted with its menu (iOS a512e744 `ChatHold`). */
    val chatHold = rememberChatHold()
    /** The title's filter menu. */
    val titleMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    /** A group waiting on its delete confirmation. */
    var groupDeleteTarget by remember { mutableStateOf<String?>(null) }
    /** Pins a chat or a bot up above the list (newest pin first), or unpins it, with a toast saying
     *  which (iOS `toggleCirclePin`). */
    fun toggleCirclePin(id: String) {
        val address = myAddress ?: return
        if (id !in circlePins && !canAddPin()) return
        scope.launch {
            val pinned = chatViewModel.toggleChatCirclePin(address, id)
            IosToasts.show(context.getString(if (pinned) R.string.pinned_to_top_row else R.string.chats_unpinned))
        }
    }
    /** Deleted chats leave the row too (iOS 7abc06e), a bot's under its own id (iOS 1e5ef6ca). */
    fun unpinDeletedChats(contactIds: Collection<String>) {
        val address = myAddress ?: return
        scope.launch { chatViewModel.unpinChatCircles(address, contactIds.flatMap { listOf(chatPinId(it), "b:${it.lowercase()}") }) }
    }
    /** The one delete path for chats - bulk, a row's swipe, a pinned chat's half sheet - ending in
     *  one toast (iOS `deleteConversations`). Your own chat is never deleted, even in a Select All. A
     *  bot's can be, and is added back from Add Bot (iOS 1e5ef6ca). */
    fun deleteChats(contactIds: Collection<String>) {
        val ids = contactIds.filterNot { it.equals(myAddress, ignoreCase = true) }
        if (ids.isEmpty()) return
        chatViewModel.deleteChats(ids)
        unpinDeletedChats(ids)
        val bot = ids.singleOrNull()?.let { com.kachat.app.models.KaChatBot.bot(it) }
        if (bot != null) {
            IosToasts.show(context.getString(R.string.s561_bot_removed, context.getString(bot.nameRes)))
            return
        }
        IosToasts.show(if (ids.size == 1) context.getString(R.string.chat_deleted) else context.getString(R.string.n_chats_deleted, ids.size))
    }
    /** Pins a group up into the row (newest pin first), or unpins it (iOS d1844582 `toggleGroupPin`). */
    fun toggleGroupPin(groupId: String) {
        val address = myAddress ?: return
        if (groupId !in groupPins && !canAddPin()) return
        scope.launch {
            val pinned = chatViewModel.toggleGroupPin(address, groupId)
            IosToasts.show(context.getString(if (pinned) R.string.pinned_to_top_row else R.string.chats_unpinned))
        }
    }
    /** Pins a room up into the row (newest pin first), or unpins it (iOS `toggleRoomPin`). */
    fun toggleRoomPin(channelName: String) {
        val address = myAddress ?: return
        if (channelName !in roomPins && !canAddPin()) return
        scope.launch {
            val pinned = chatViewModel.toggleRoomPin(address, channelName)
            IosToasts.show(context.getString(if (pinned) R.string.pinned_to_top_row else R.string.chats_unpinned))
        }
    }
    /** A room switched off or deleted loses its pin, so it comes back in the list, not the row
     *  (iOS `dropRoomPin`). */
    fun dropRoomPin(channelName: String) {
        myAddress?.let { chatViewModel.dropRoomPin(it, channelName) }
    }
    /** Delete on a room (iOS 824a30bb `deleteRoom`): a room the indexer keeps leaves (and is
     *  unpinned) at once, a room you made asks first. */
    fun deleteRoom(channelName: String) {
        if (deletePublicRoomNeedsConfirmation(context, channelName, broadcastViewModel)) {
            roomToLeave = channelName
        } else {
            dropRoomPin(channelName)
        }
    }
    fun deleteGroups(ids: Set<String>) {
        if (ids.isEmpty()) return
        chatViewModel.deleteGroupChats(ids)
        myAddress?.let { address -> scope.launch { chatViewModel.unpinGroups(address, ids) } }
        selectedEntryIds = selectedEntryIds - ids.map { "g:$it" }.toSet()
        IosToasts.show(if (ids.size == 1) context.getString(R.string.group_deleted) else context.getString(R.string.n_groups_deleted, ids.size))
    }

    // iOS ChatListView's search: the chat's display name (the name you gave it, else its Address
    // Book name, else who it is on chain, else the short address - for your own chat, only who
    // you are on chain), or the raw address (so pasting part of an address you recognize still
    // finds it). Its messages are found on their own, under the chats (iOS 0cfb9cd4).
    // The pins up above the list: none while searching, when the results list them with the rest
    // (iOS db9dc228 `visiblePins`).
    val visiblePins = if (searchQuery.isBlank()) resolvedPins else ChatPins.NONE
    val pinnedThreadIds = remember(visiblePins) { visiblePins.threadIds.toSet() }
    val filteredConversations = remember(conversations, searchQuery, pinnedThreadIds) {
        val query = searchQuery.trim()
        if (query.isBlank()) {
            // Pinned chats are circles above the list, not in it.
            if (pinnedThreadIds.isEmpty()) conversations else conversations.filter { chatPinId(it.contact.id) !in pinnedThreadIds }
        } else {
            conversations.filter { convo ->
                convo.contact.displayName.contains(query, ignoreCase = true) ||
                    convo.contact.id.contains(query, ignoreCase = true)
            }
        }
    }

    // Filtered by search on the group name and each member's name or address;
    // until the search answers, the previous answer stays.
    val searchedGroupIds by produceState<Set<String>?>(initialValue = null, groupConversations, searchQuery) {
        value = if (searchQuery.isBlank()) null
        else chatViewModel.groupIdsMatchingSearch(groupConversations.map { it.group }, searchQuery)
    }
    // The unpinned groups; while searching, every matching group, pinned or not.
    val displayedGroups = remember(groupConversations, visiblePins, searchedGroupIds, searchQuery) {
        val matches = searchedGroupIds
        when {
            searchQuery.isBlank() -> groupConversations.filter { it.group.groupId !in visiblePins.groups }
            matches == null -> emptyList()
            else -> groupConversations.filter { it.group.groupId in matches }
        }
    }
    // The chats and groups, most recent message first (a group with none yet by when it was added).
    // Your own chat is put first below (iOS 5d533a44), except in search results.
    // Shared by Select All and the bulk actions so they agree on what's visible.
    // Public rooms join them by their newest message (iOS 148a5331 `roomActivity`); ties keep
    // their order (the sort is stable), so rooms nobody has written in don't swap places.
    // Pinned rooms are circles instead, except while searching (iOS `displayedRooms`).
    val displayedRooms = remember(listedRooms, searchQuery, visiblePins) {
        val rooms = displayedPublicRooms(listedRooms, searchQuery)
        if (visiblePins.rooms.isEmpty()) rooms else rooms.filter { it.channelName !in visiblePins.rooms }
    }
    // The bots matching the search, but the ones pinned up (iOS `listedBots`).
    val listedBots = remember(botEntries, searchQuery, pinnedThreadIds) {
        displayedBots(botEntries, searchQuery) { context.getString(it.nameRes) }
            .filter { botPinId(it.bot) !in pinnedThreadIds }
    }
    // Everything the filter and the search let through, latest activity first (iOS db9dc228
    // `entries(pins:)`), a bot never written to by when it was added (iOS 1e5ef6ca); ties (rooms nobody has written in) keep their order.
    // Your own chat is always first, but in search results (iOS 5d533a44, [withOwnChatFirst]).
    val allEntries = remember(listFilter, filteredConversations, displayedGroups, displayedRooms, roomSummaries, listedBots, searchQuery, myAddress) {
        buildList<Pair<Long, ChatListEntry>> {
            if (listFilter.showsChats) {
                filteredConversations.forEach { add((it.lastMessage?.blockTimestamp ?: 0L) to ChatListEntry.Chat(it)) }
            }
            if (listFilter.showsGroups) {
                displayedGroups.forEach { add((it.lastMessage?.blockTimestamp ?: it.group.createdAt) to ChatListEntry.Group(it)) }
            }
            if (listFilter.showsRooms) {
                displayedRooms.forEach { add(publicRoomActivity(roomSummaries[it.channelName]) to ChatListEntry.Room(it)) }
            }
            if (listFilter.showsBots) {
                listedBots.forEach { add((it.conversation?.lastMessage?.blockTimestamp ?: it.addedAtMs) to ChatListEntry.Bot(it)) }
            }
        }.sortedByDescending { it.first }.map { it.second }.let { sorted ->
            val own = myAddress
            withOwnChatFirst(sorted, isSearching = searchQuery.isNotEmpty()) {
                own != null && it is ChatListEntry.Chat && it.convo.contact.id.equals(own, ignoreCase = true)
            }
        }
    }

    // The pins the filter lets through, as circles: groups, public chats, then chats and bots in pin
    // order, each named as its row names it (iOS db9dc228 `pinnedCircles`).
    val circles = remember(visiblePins, listFilter, groupConversations, listedRooms, conversations, botEntries, myAddress) {
        buildList<PinnedItem> {
            if (listFilter.showsGroups) {
                val byId = groupConversations.associateBy { it.group.groupId }
                visiblePins.groups.forEach { id -> byId[id]?.let { add(PinnedItem.Group(it)) } }
            }
            if (listFilter.showsRooms) visiblePins.rooms.forEach { add(PinnedItem.Room(it)) }
            val chats = conversations.associateBy { chatPinId(it.contact.id) }
            val bots = botEntries.associateBy { botPinId(it.bot) }
            visiblePins.threadIds.forEach { id ->
                val chat = chats[id]
                val bot = bots[id]
                if (chat != null && listFilter.showsChats) {
                    add(
                        PinnedItem.Chat(
                            id = id,
                            convo = chat,
                            title = if (chat.contact.id.equals(myAddress, ignoreCase = true)) context.getString(R.string.your_address)
                            else chat.contact.displayName,
                        )
                    )
                } else if (bot != null && listFilter.showsBots) {
                    add(PinnedItem.Bot(bot))
                }
            }
        }
    }
    // Select All takes the list's rows and the pinned circles above it (iOS 345a03c3 `selectableIDs`).
    val selectableIds = remember(allEntries, circles) { allEntries.map { it.id }.toSet() + circles.map { it.entryId } }
    val isEverythingSelected = selectableIds.isNotEmpty() && selectedEntryIds.containsAll(selectableIds)
    /** The contact ids among the selection. */
    fun selectedChatIds(): Set<String> =
        selectedEntryIds.filter { it.startsWith("c:") }.map { it.removePrefix("c:") }.toSet()
    /** The group ids among the selection. */
    fun selectedGroupIds(): Set<String> =
        selectedEntryIds.filter { it.startsWith("g:") }.map { it.removePrefix("g:") }.toSet()
    /** The addresses of the bots among the selection. */
    fun selectedBotAddresses(): List<String> =
        botEntries.filter { botPinId(it.bot) in selectedEntryIds }.map { it.bot.address }
    fun endSelection() {
        isSelectionMode = false
        selectedEntryIds = emptySet()
    }
    fun toggleSelection(id: String) {
        selectedEntryIds = if (id in selectedEntryIds) selectedEntryIds - id else selectedEntryIds + id
    }

    // Back ends Select rather than leaving K, as it does in Contacts
    if (isSelectionMode) androidx.activity.compose.BackHandler { endSelection() }

    // Something is typed, and rows aren't being picked (iOS 0cfb9cd4 `isSearchingAll`).
    val isSearchingAll = !isSelectionMode && searchQuery.isNotBlank()
    val messageHits by messageSearch.hits.collectAsState()
    val isReadingMessages by messageSearch.isReading.collectAsState()
    // Where the filter lets messages be found. The chats listed only: Message Requests, blocked and deleted ones aren't.
    val searchedPlaces = remember(isSearchingAll, listFilter, conversations, groupConversations, listedRooms, botEntries) {
        if (!isSearchingAll) emptySet<com.kachat.app.services.MessagePlace>() else buildSet<com.kachat.app.services.MessagePlace> {
            if (listFilter.showsChats) conversations.forEach { add(com.kachat.app.services.MessagePlace.Chat(it.contact.id)) }
            if (listFilter.showsGroups) groupConversations.forEach { add(com.kachat.app.services.MessagePlace.Group(it.group.groupId)) }
            if (listFilter.showsRooms) listedRooms.forEach { add(com.kachat.app.services.MessagePlace.Room(it.channelName)) }
            if (listFilter.showsBots) botEntries.forEach { entry ->
                entry.conversation?.let { add(com.kachat.app.services.MessagePlace.Bot(it.contact.id)) }
            }
        }
    }
    LaunchedEffect(searchQuery, searchedPlaces) {
        if (searchQuery.isBlank()) messageSearch.close()
        else if (isSearchingAll) messageSearch.search(searchQuery, searchedPlaces)
    }

    // An account switch keeps this screen alive: every account starts on its own list.
    var searchOwner by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(myAddress) {
        endSelection()
        // what was read is the last account's; coming back from a chat keeps the search
        val address = myAddress ?: return@LaunchedEffect
        if (searchOwner != null && searchOwner != address) {
            searchQuery = ""
            messageSearch.close()
        }
        searchOwner = address
    }
    // Any change of filter (a room handoff included) ends Select (iOS db9dc228).
    LaunchedEffect(listFilter) {
        if (isSelectionMode || selectedEntryIds.isNotEmpty()) endSelection()
        // Rooms on the list (shown, or back from a room or another tab): checked against the
        // indexer, so a deleted message leaves a preview too (iOS d089011f).
        if (listFilter.showsRooms) broadcastViewModel.checkListedRoomsAgainstIndexer()
    }
    /** Select mode's Delete for the public chats picked, already confirmed (iOS 824a30bb
     *  `deleteRooms`): every room is left and its cached messages go, and its pin. */
    fun deleteRooms(names: List<String>) {
        for (name in names) {
            broadcastViewModel.leaveChannel(name)
            dropRoomPin(name)
        }
    }
    /** Select mode's Pin (iOS db9dc228 `selectionButtons`): everything picked is pinned, it's unpinned;
     *  otherwise what isn't pinned yet is, as long as there's room. One after the other, so each
     *  reads the pins the last one wrote. */
    fun togglePins(threadPinIds: List<String>, groupIds: List<String>, roomNames: List<String>, allPinned: Boolean) {
        val address = myAddress ?: return
        scope.launch {
            var room = MAX_CHAT_PINS - resolvedPins.count
            var refused = false
            suspend fun each(ids: List<String>, pins: List<String>, toggle: suspend (String) -> Unit) {
                for (id in ids) {
                    if ((id in pins) != allPinned) continue
                    if (!allPinned) {
                        if (room <= 0) { refused = true; continue }
                        room--
                    }
                    toggle(id)
                }
            }
            each(threadPinIds, circlePins) { chatViewModel.toggleChatCirclePin(address, it) }
            each(groupIds, groupPins) { chatViewModel.toggleGroupPin(address, it) }
            each(roomNames, roomPins) { chatViewModel.toggleRoomPin(address, it) }
            if (refused) IosToasts.error(context.getString(R.string.db9_pin_limit))
            else IosToasts.show(context.getString(if (allPinned) R.string.chats_unpinned else R.string.pinned_to_top_row))
        }
    }

    val pullRefreshState = rememberPullRefreshState(
        refreshing = isRefreshing,
        onRefresh = {
            chatViewModel.refreshChats()
            chatViewModel.refreshGroups()
        }
    )

    // Balance only updates reactively while this screen is actively composed —
    // refresh it fresh every time you land on/return to the Chats tab, since a
    // send that happened while on a different screen won't otherwise be reflected
    // until something explicitly asks the network for the current balance again.
    LaunchedEffect(Unit) {
        walletViewModel.refreshBalance()
    }

    // Notifications are asked for when this list first appears, and only ever once (iOS asks from
    // its chat list too).
    LaunchedEffect(Unit) {
        (context.findFragmentActivity() as? com.kachat.app.MainActivity)?.maybeRequestNotificationPermission()
    }

    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // The list runs on under the dock (and the system bar under it); it pads its own end.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            Column(
                modifier = Modifier
                    .background(LocalAppColors.current.background)
                    .statusBarsPadding()
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    Spacer(modifier = Modifier.height(4.dp))

                    // Header order matches iPhone (ChatListView.swift): balance toolbar row on
                    // top, bold large "Chats" title below it, search bar DIRECTLY underneath the
                    // title. No connection dot here (iOS 518fdc8c: it's on Settings only).
                    TopStatusBar(
                        balance = balance,
                        onStatusClick = {},
                        showAddButton = false,
                        // Contacts (iOS a512e744, owner 2026-12-02: its way in, out of Kaspa Hub)
                        // on a chat-only account's dock already (iOS 5.7)
                        leadingContent = if (isSelectionMode || com.kachat.app.services.ChatOnly.isOn) null else ({
                            ToolbarGlassGroup {
                                ToolbarIconButton(
                                    ContactsIcon,
                                    contentDescription = stringResource(R.string.contacts),
                                    iconSize = 30.dp,
                                    onClick = {
                                        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                        navController.navigate(com.kachat.app.ui.AppTab.CONTACTS_ROUTE) { launchSingleTop = true }
                                    },
                                )
                            }
                        }),
                        showEditButton = true,
                        isEditing = isSelectionMode,
                        onEditClick = {
                            if (isSelectionMode) endSelection() else isSelectionMode = true
                        },
                        selectAllLabel = if (isEverythingSelected) stringResource(R.string.deselect_all) else stringResource(R.string.select_all),
                        onSelectAllClick = {
                            selectedEntryIds = if (isEverythingSelected) emptySet() else selectableIds
                        },
                        // No gear for Public Chats any more (iOS 824a30bb, owner 2026-11-26):
                        // nothing is added by default, so there's nothing to switch off. Rooms
                        // come from Add Public Chat (the +).
                    )
                }
                Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                    // The title, which picks what the list shows (iOS a512e744 `filterTitle`); Invite at the end, under Select, for username owners (iOS 7e0a520b).
                    com.kachat.app.ui.screens.covenants.InviteBesideTitle(
                        showsInvite = !isSelectionMode,
                        walletViewModel = walletViewModel,
                        // measured on the iPhone: the title's cap 44 below the bar's centre
                        modifier = Modifier.padding(top = 9.dp, bottom = 8.dp),
                    ) {
                        com.kachat.app.ui.components.TitlePicker(
                            title = stringResource(R.string.tab_chats),
                            options = ChatsListFilter.entries,
                            selection = listFilter,
                            onSelect = { listFilter = it },
                            name = { stringResource(it.titleRes) },
                            icon = { it.icon },
                            menu = titleMenu,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                    }

                    // The search field (iOS's, 44 high), always there (iOS 0cfb9cd4, owner 2026-12-25; behind an
                    // icon before): its "x" empties it, with no Cancel.
                    IosSearchField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = stringResource(listFilter.searchPromptRes),
                        showsCancel = false,
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    // Untargeted system-share landed here (user tapped the plain "KaChat" target
                    // on another app's share sheet, not a specific conversation): prompt them to
                    // pick the chat — whichever thread they open next consumes the pending share
                    // (see ShareIntake / ChatThreadScreen).
                    val pendingShare by com.kachat.app.services.ShareIntake.pending.collectAsState()
                    if (pendingShare != null && pendingShare?.targetContactId == null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(KaspaTeal.copy(alpha = 0.15f))
                                .padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(R.string.share_pick_chat),
                                color = LocalAppColors.current.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(onClick = { com.kachat.app.services.ShareIntake.pending.value = null }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.cancel),
                                    tint = LocalAppColors.current.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                    }
                }
            }
        },
        bottomBar = {
            // Select mode, whatever mix is picked (iOS db9dc228 `selectionButtons`): mark read, mark
            // unread, silence, pin (all of them done already: undone) and delete. Delete leaves out
            // your own chat, which always stays. Above the dock, which stays up, as iOS's
            // sits above its tab bar (its `.safeAreaInset(edge: .bottom)`); the dock's inset includes
            // the system bar.
            if (isSelectionMode) {
                val silentGroups by chatViewModel.groupSilent.collectAsState()
                val chats = conversations.filter { "c:${it.contact.id}" in selectedEntryIds }
                val bots = botEntries.filter { botPinId(it.bot) in selectedEntryIds }
                val groupIds = selectedGroupIds().toList()
                val rooms = listedRooms.filter { "r:${it.channelName}" in selectedEntryIds }
                val roomNames = rooms.map { it.channelName }
                // the chats with something to silence, and of them the ones with something to mark
                val threads = chats + bots.mapNotNull { it.conversation }
                val writtenIds = threads.filter { it.lastMessage != null }.map { it.contact.id }
                val canMark = writtenIds.isNotEmpty() || groupIds.isNotEmpty() || rooms.isNotEmpty()
                val canSilence = threads.isNotEmpty() || groupIds.isNotEmpty() || rooms.isNotEmpty()
                val allSilent = canSilence && threads.all { it.isSilenced } &&
                    groupIds.all { it in silentGroups } && rooms.none { it.notifyEnabled }
                val threadPinIds = chats.filterNot { it.contact.id.equals(myAddress, ignoreCase = true) }.map { chatPinId(it.contact.id) } +
                    bots.map { botPinId(it.bot) }
                val canPin = threadPinIds.isNotEmpty() || groupIds.isNotEmpty() || rooms.isNotEmpty()
                val allPinned = canPin && threadPinIds.all { it in circlePins } &&
                    groupIds.all { it in groupPins } && roomNames.all { it in roomPins }
                Column(
                    modifier = Modifier
                        .background(LocalAppColors.current.background)
                        .then(if (dockInset > 0.dp) Modifier.padding(bottom = dockInset) else Modifier.navigationBarsPadding())
                ) {
                    HorizontalDivider(color = LocalAppColors.current.textPrimary.copy(alpha = 0.1f))
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SelectionButton(Icons.Default.MarkEmailRead, stringResource(R.string.mark_as_read), enabled = canMark) {
                            if (writtenIds.isNotEmpty()) chatViewModel.markContactsAsRead(writtenIds)
                            if (groupIds.isNotEmpty()) chatViewModel.markGroupsAsRead(groupIds)
                            roomNames.forEach { broadcastViewModel.markRoomRead(it) }
                            endSelection()
                        }
                        SelectionButton(Icons.Default.MarkEmailUnread, stringResource(R.string.mark_as_unread), enabled = canMark) {
                            if (writtenIds.isNotEmpty()) chatViewModel.markContactsAsUnread(writtenIds)
                            if (groupIds.isNotEmpty()) chatViewModel.markGroupsAsUnread(groupIds)
                            roomNames.forEach { broadcastViewModel.markRoomUnread(it) }
                            endSelection()
                        }
                        SelectionButton(
                            if (allSilent) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                            stringResource(if (allSilent) R.string.unsilence else R.string.silence),
                            enabled = canSilence,
                        ) {
                            val silent = !allSilent
                            threads.filter { it.isSilenced != silent }.forEach { thread ->
                                chatViewModel.updateContactNotificationOverride(
                                    thread.contact.id,
                                    if (silent) com.kachat.app.models.ContactNotificationMode.OFF else null
                                )
                            }
                            groupIds.filter { (it in silentGroups) != silent }.forEach { chatViewModel.setGroupSilent(it, silent) }
                            rooms.filter { it.notifyEnabled == silent }.forEach { broadcastViewModel.setNotifyEnabled(it.channelName, !silent) }
                            endSelection()
                        }
                        SelectionButton(
                            if (allPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                            stringResource(if (allPinned) R.string.chats_circle_unpin else R.string.pin),
                            enabled = canPin,
                        ) {
                            togglePins(threadPinIds, groupIds, roomNames, allPinned)
                            endSelection()
                        }
                        SelectionButton(
                            com.kachat.app.ui.theme.IosSymbols.Trash,
                            stringResource(R.string.delete),
                            enabled = deletableThreadCount(selectedEntryIds, myAddress) + roomNames.size > 0,
                            tint = LocalAppColors.current.danger,
                        ) { showBulkDeleteConfirmation = true }
                    }
                }
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .pullRefresh(pullRefreshState)
        ) {
            // Deleting never happens straight from the row - it stages a confirmation below,
            // since a delete permanently wipes local message history.
            var contactToDelete by remember { mutableStateOf<String?>(null) }
            // The swiped row that is open; the list scrolling closes it, as on iOS.
            var openSwipeRow by remember { mutableStateOf<Any?>(null) }
            val chatListState = androidx.compose.foundation.lazy.rememberLazyListState()
            LaunchedEffect(chatListState.isScrollInProgress) {
                if (chatListState.isScrollInProgress) openSwipeRow = null
            }
            // The row's "Add to Address Book" tile: the chat whose entry sheet is up (iOS 98f3728).
            var addressBookTarget by remember { mutableStateOf<com.kachat.app.models.ContactEntity?>(null) }
            val addressBookEntries = rememberAddressBookEntries()
            val heldSilentGroups by chatViewModel.groupSilent.collectAsState()

            // What a held circle or row offers (iOS a512e744), asked for when it's held.
            fun readItem(unread: Boolean, markRead: () -> Unit, markUnread: () -> Unit) =
                if (unread) FloatingActionItem(context.getString(R.string.mark_as_read), Icons.Outlined.MarkEmailRead, action = markRead)
                else FloatingActionItem(context.getString(R.string.mark_as_unread), Icons.Outlined.MarkEmailUnread, action = markUnread)
            fun pinItem(isPinned: Boolean, toggle: () -> Unit) = FloatingActionItem(
                context.getString(if (isPinned) R.string.chats_circle_unpin else R.string.pin),
                if (isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                action = toggle,
            )
            fun silenceItem(isSilent: Boolean, toggle: () -> Unit) = FloatingActionItem(
                context.getString(if (isSilent) R.string.unsilence else R.string.silence),
                if (isSilent) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                action = toggle,
            )
            fun deleteItem(delete: () -> Unit) =
                FloatingActionItem(context.getString(R.string.delete), Icons.Outlined.Delete, isDestructive = true, action = delete)
            fun groupMenu(convo: com.kachat.app.repository.GroupConversation): List<FloatingActionItem> {
                val groupId = convo.group.groupId
                val isSilent = groupId in heldSilentGroups
                return listOf(
                    readItem(convo.unreadCount > 0, { chatViewModel.markGroupsAsRead(listOf(groupId)) }, { chatViewModel.markGroupsAsUnread(listOf(groupId)) }),
                    pinItem(groupId in groupPins) { toggleGroupPin(groupId) },
                    silenceItem(isSilent) { chatViewModel.setGroupSilent(groupId, !isSilent) },
                    deleteItem { groupDeleteTarget = groupId },
                )
            }
            fun roomMenu(roomName: String): List<FloatingActionItem> {
                val channel = listedRooms.firstOrNull { it.channelName == roomName } ?: return emptyList()
                return listOf(
                    readItem((roomSummaries[roomName]?.unreadCount ?: 0) > 0, { broadcastViewModel.markRoomRead(roomName) }, { broadcastViewModel.markRoomUnread(roomName) }),
                    pinItem(roomName in roomPins) { toggleRoomPin(roomName) },
                    FloatingActionItem(
                        context.getString(if (channel.notifyEnabled) R.string.pc_mute else R.string.pc_unmute),
                        if (channel.notifyEnabled) Icons.Outlined.NotificationsOff else Icons.Outlined.Notifications,
                    ) { togglePublicRoomNotify(context, broadcastViewModel, roomName, on = !channel.notifyEnabled) },
                    // the invite with its link, copied, as Room Info's Share this room (owner, 2026-12-02)
                    FloatingActionItem(context.getString(R.string.share), Icons.Outlined.Share) {
                        clipboard.setText(androidx.compose.ui.text.AnnotatedString(com.kachat.app.services.publicchats.PublicChatLink.shareText(roomName)))
                        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        IosToasts.show(context.getString(R.string.copied_to_clipboard))
                    },
                    deleteItem { deleteRoom(roomName) },
                )
            }
            // Your own chat has no Contacts and no Delete: it's always there. Nor is it pinned from here,
            // as from its swipe.
            fun chatMenu(convo: Conversation): List<FloatingActionItem> {
                val contactId = convo.contact.id
                val isOwn = contactId.equals(myAddress, ignoreCase = true)
                val pinId = chatPinId(contactId)
                val isPinned = pinId in circlePins
                val isSilent = convo.isSilenced
                val saved = addressBookEntries.isNotEmpty() && com.kachat.app.services.AddressBookManager.shared?.entry(contactId) != null
                return listOfNotNull(
                    readItem(convo.unreadCount > 0, { chatViewModel.markAsRead(contactId) }, { chatViewModel.markAsUnread(contactId) }),
                    if (isPinned || !isOwn) pinItem(isPinned) { toggleCirclePin(pinId) } else null,
                    silenceItem(isSilent) {
                        chatViewModel.updateContactNotificationOverride(contactId, if (isSilent) null else com.kachat.app.models.ContactNotificationMode.OFF)
                    },
                    if (isOwn) null else FloatingActionItem(
                        context.getString(if (saved) R.string.ab_address_book else R.string.ab_add_to_address_book),
                        if (saved) ContactsFilledIcon else ContactsIcon,
                    ) { addressBookTarget = convo.contact },
                    if (isOwn) null else deleteItem { contactToDelete = contactId },
                )
            }
            // Delete is asked first when the bot has messages, which go for good; one that never said anything just
            // leaves (iOS 1e5ef6ca `deleteBot`).
            fun deleteBot(entry: ChatViewModel.BotEntry) {
                if (entry.conversation?.lastMessage == null) deleteChats(listOf(entry.bot.address))
                else contactToDelete = entry.bot.address
            }
            // A bot nobody has written to has no read state, and Silence once its chat was opened.
            fun botMenu(entry: ChatViewModel.BotEntry): List<FloatingActionItem> {
                val convo = entry.conversation
                val pinId = botPinId(entry.bot)
                return listOfNotNull(
                    if (convo?.lastMessage != null) {
                        readItem(convo.unreadCount > 0, { chatViewModel.markAsRead(convo.contact.id) }, { chatViewModel.markAsUnread(convo.contact.id) })
                    } else null,
                    pinItem(pinId in circlePins) { toggleCirclePin(pinId) },
                    convo?.let {
                        val isSilent = it.isSilenced
                        silenceItem(isSilent) {
                            chatViewModel.updateContactNotificationOverride(it.contact.id, if (isSilent) null else com.kachat.app.models.ContactNotificationMode.OFF)
                        }
                    },
                    // its link alone, copied, as a room's Share (iOS 63daa3ed, owner 2026-12-10): pasted anywhere in K
                    // it's the bot's card
                    entry.bot.shareUrl?.let { url ->
                        FloatingActionItem(context.getString(R.string.share), Icons.Outlined.Share) {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
                            haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                            IosToasts.show(context.getString(R.string.copied_to_clipboard))
                        }
                    },
                    deleteItem { deleteBot(entry) },
                )
            }

            // What the found messages' rows are named and drawn from.
            val searchFocus = androidx.compose.ui.platform.LocalFocusManager.current
            val searchMemberNames by chatViewModel.groupMemberNamesByAddress.collectAsState()
            val searchChatsById = remember(chatListConversations) { chatListConversations.associateBy { it.contact.id } }
            val searchGroupsById = remember(groupConversations) { groupConversations.associate { it.group.groupId to it.group } }
            val searchRoomNames = remember(listedRooms) { listedRooms.mapTo(HashSet<String>()) { it.channelName } }

            // Each filter is its own list, faded in, from its top (iOS 01f71184, db9dc228 `.id(listFilter)` +
            // `.transition(.opacity)`, audit 2026-11-27 C5): the switch is a fade, not one list's
            // rows swapped in place.
            val pageFade = remember { androidx.compose.animation.core.Animatable(1f) }
            var shownFilter by remember { mutableStateOf(listFilter) }
            LaunchedEffect(listFilter) {
                if (shownFilter == listFilter) return@LaunchedEffect
                shownFilter = listFilter
                pageFade.snapTo(0f)
                chatListState.scrollToItem(0)
                pageFade.animateTo(1f, androidx.compose.animation.core.tween(durationMillis = 250))
            }
            // Today, for the rows' "Yesterday" / day labels; moved on at midnight (iOS 01f71184
            // `rowDayStamp`, release audit C2).
            val chatDayStamp = com.kachat.app.util.rememberChatDayStamp()
            androidx.compose.runtime.CompositionLocalProvider(com.kachat.app.util.LocalChatDayStamp provides chatDayStamp) {
            LazyColumn(
                state = chatListState,
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = pageFade.value }.dismissKeyboardOnScroll(),
                // The last row scrolls clear of the dock it runs under (none while selecting:
                // the selection bar sits above the dock and the Scaffold pads the list above it),
                // and out from under Chat Actions (iOS 47463893: 80 pt).
                contentPadding = PaddingValues(
                    bottom = if (isSelectionMode) 0.dp
                        else dockInset + 80.dp
                ),
            ) {
                // What you pinned, as circles above the list, 4 across and 2 down at most (iOS
                // db9dc228 `PinnedGrid`). Tap opens, hold lifts the circle with its menu. Nothing pinned: a
                // 1dp line in its place, so the list at its top stays at its top when the first pin
                // puts the circles there (without it, the list held on to the row below and the new
                // circle landed off screen).
                item(key = "chat_circles") {
                    if (circles.isEmpty()) Spacer(Modifier.fillMaxWidth().height(1.dp))
                    else PinnedGrid(
                        items = circles,
                        hold = chatHold,
                        isSelectionMode = isSelectionMode,
                        selected = selectedEntryIds,
                        roomUnread = { roomSummaries[it]?.unreadCount ?: 0 },
                        onTap = { item ->
                            // in Select mode a tap picks it, with the rows, to unpin, silence or mark several
                            // at once (iOS 345a03c3, owner 2026-12-03)
                            if (isSelectionMode) {
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                toggleSelection(item.entryId)
                            } else when (item) {
                                is PinnedItem.Group -> navController.navigate("group_chat/${item.convo.group.groupId}")
                                is PinnedItem.Room -> {
                                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                    navController.navigate(PublicChatRoutes.room(item.channelName))
                                }
                                is PinnedItem.Chat -> navController.navigate("chat/${item.convo.contact.id}")
                                is PinnedItem.Bot -> chatViewModel.openBotChat(item.entry.bot, context.getString(item.entry.bot.nameRes)) { address ->
                                    navController.navigate("chat/$address")
                                }
                            }
                        },
                        menu = { item ->
                            when (item) {
                                is PinnedItem.Group -> groupMenu(item.convo)
                                is PinnedItem.Room -> roomMenu(item.channelName)
                                is PinnedItem.Chat -> chatMenu(item.convo)
                                is PinnedItem.Bot -> botMenu(item.entry)
                            }
                        },
                    )
                }
                // People who wrote first and haven't been accepted - one row, always there,
                // right above the chats; hidden only while searching or selecting
                // (NO_HANDSHAKE_MESSAGING.md, iOS f7ca401 / 74bd52c). With chats or groups showing only.
                if (listFilter.showsMessageRequests &&searchQuery.isBlank() && !isSelectionMode) {
                    item(key = "message_requests_row") {
                        Column {
                            MessageRequestsRow(count = messageRequests.size + pendingGroupInvites.size) {
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                navController.navigate("message_requests")
                            }
                            // iOS's List draws its separator under this row too.
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 78.dp, end = 16.dp),
                                color = LocalAppColors.current.divider,
                                    thickness = 0.5.dp
                            )
                        }
                    }
                }
                if (allEntries.isNotEmpty()) {
                    // while searching, the chats that match by name go over the messages (iOS 0cfb9cd4)
                    if (isSearchingAll) item(key = "search_header_chats") {
                        ChatsSearchHeader(stringResource(if (listFilter == ChatsListFilter.ALL) R.string.tab_chats else listFilter.titleRes))
                    }
                    // A chat, group and room row each keep their own reuse pool (audit 2026-11-27 S4).
                    items(allEntries, key = { it.id }, contentType = { it::class }) { entry ->
                        when (entry) {
                        is ChatListEntry.Bot -> {
                            val bot = entry.entry.bot
                            val botName = stringResource(bot.nameRes)
                            val convo = entry.entry.conversation
                            val contact = convo?.contact
                            val isSilent = convo?.isSilenced == true
                            val isPinned = entry.id in circlePins
                            // Opens the bot's chat, starting it the first time (iOS `openBot`).
                            val openBot = {
                                if (isSelectionMode) toggleSelection(entry.id)
                                else chatViewModel.openBotChat(bot, botName) { address -> navController.navigate("chat/$address") }
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().background(LocalAppColors.current.background)
                            ) {
                            if (isSelectionMode) {
                                Icon(
                                    imageVector = if (entry.id in selectedEntryIds) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    contentDescription = stringResource(R.string.select_chat),
                                    tint = if (entry.id in selectedEntryIds) KaspaTeal else LocalAppColors.current.textSecondary,
                                    modifier = Modifier.padding(start = 16.dp).size(22.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                // Delete, Silence and Pin (swipe left) and the read state (swipe
                                // right) - iOS 948c57ec, 1e5ef6ca `botRow`.
                                SwipeActionsRow(
                                    key = entry.id,
                                    openKey = openSwipeRow,
                                    onOpenKeyChange = { openSwipeRow = it },
                                    enabled = !isSelectionMode,
                                    leadingActions = if (convo?.lastMessage == null) emptyList() else listOf(
                                        if (convo.unreadCount > 0) {
                                            SwipeAction(Icons.Outlined.MarkEmailRead, stringResource(R.string.mark_as_read), KaspaTeal) {
                                                chatViewModel.markAsRead(convo.contact.id)
                                            }
                                        } else {
                                            SwipeAction(Icons.Outlined.MarkEmailUnread, stringResource(R.string.mark_as_unread), KaspaTeal) {
                                                chatViewModel.markAsUnread(convo.contact.id)
                                            }
                                        }
                                    ),
                                    trailingActions = listOfNotNull(
                                        SwipeAction(Icons.Outlined.Delete, stringResource(R.string.delete), LocalAppColors.current.danger) {
                                            deleteBot(entry.entry)
                                        },
                                        contact?.let {
                                            SwipeAction(
                                                icon = if (isSilent) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                                                title = if (isSilent) stringResource(R.string.unsilence) else stringResource(R.string.silence),
                                                tint = LocalAppColors.current.warning,
                                            ) {
                                                chatViewModel.updateContactNotificationOverride(
                                                    contact.id,
                                                    if (isSilent) null else com.kachat.app.models.ContactNotificationMode.OFF
                                                )
                                            }
                                        },
                                        SwipeAction(
                                            icon = if (isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                                            title = if (isPinned) stringResource(R.string.chats_circle_unpin) else stringResource(R.string.pin),
                                            tint = KaspaTeal,
                                        ) { toggleCirclePin(entry.id) },
                                    ),
                                ) {
                                    HoldToLift(entry.id, chatHold, enabled = !isSelectionMode, isRow = true, menu = { botMenu(entry.entry) }) {
                                    if (convo?.lastMessage != null) {
                                        ConversationRow(
                                            convo,
                                            latestReactionByContact[convo.contact.id],
                                            myAddress,
                                            chatFetchStates[convo.contact.id],
                                            lastEdit = convo.lastMessage?.id?.let { chatPreviewEdits[it] },
                                            bot = bot,
                                            onClick = openBot,
                                        )
                                    } else {
                                        // nothing said yet: what the bot does
                                        BotIntroRow(bot = bot, isSilenced = isSilent, onClick = openBot)
                                    }
                                    }
                                }
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 78.dp, end = 16.dp),
                                    color = LocalAppColors.current.divider,
                                    thickness = 0.5.dp
                                )
                            }
                            }
                        }
                        is ChatListEntry.Room -> {
                            val roomName = entry.channel.channelName
                            PublicRoomChatsRow(
                                channel = entry.channel,
                                summary = roomSummaries[roomName],
                                myAddress = myAddress,
                                contactAliases = roomSenderAliases,
                                isSelectionMode = isSelectionMode,
                                selected = entry.id in selectedEntryIds,
                                openSwipeRow = openSwipeRow,
                                onOpenSwipeRowChange = { openSwipeRow = it },
                                entryId = entry.id,
                                broadcastViewModel = broadcastViewModel,
                                onOpen = {
                                    haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                    navController.navigate(PublicChatRoutes.room(roomName))
                                },
                                onToggleSelection = { toggleSelection(entry.id) },
                                onDelete = { deleteRoom(roomName) },
                                isPinned = roomName in roomPins,
                                onTogglePin = { toggleRoomPin(roomName) },
                                holdable = { row ->
                                    HoldToLift(entry.id, chatHold, enabled = !isSelectionMode, isRow = true, menu = { roomMenu(roomName) }) { row() }
                                },
                            )
                        }
                        is ChatListEntry.Group -> {
                            val convo = entry.convo
                            val groupId = convo.group.groupId
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().background(LocalAppColors.current.background)
                            ) {
                                if (isSelectionMode) {
                                    Icon(
                                        imageVector = if (entry.id in selectedEntryIds) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = stringResource(R.string.select_group),
                                        tint = if (entry.id in selectedEntryIds) KaspaTeal else LocalAppColors.current.textSecondary,
                                        modifier = Modifier.padding(start = 16.dp).size(22.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    // Swipe left for Delete, Silence and Pin, right for the read state
                                    // (iOS d1844582 groupSwipeLeftActions / groupSwipeRightActions).
                                    val colors = LocalAppColors.current
                                    val silentGroups by chatViewModel.groupSilent.collectAsState()
                                    val isSilent = groupId in silentGroups
                                    val isPinned = groupId in groupPins
                                    SwipeActionsRow(
                                        key = entry.id,
                                        openKey = openSwipeRow,
                                        onOpenKeyChange = { openSwipeRow = it },
                                        enabled = !isSelectionMode,
                                        leadingActions = listOf(
                                            if (convo.unreadCount > 0) {
                                                SwipeAction(Icons.Outlined.MarkEmailRead, stringResource(R.string.mark_as_read), KaspaTeal) {
                                                    chatViewModel.markGroupsAsRead(listOf(groupId))
                                                }
                                            } else {
                                                SwipeAction(Icons.Outlined.MarkEmailUnread, stringResource(R.string.mark_as_unread), KaspaTeal) {
                                                    chatViewModel.markGroupsAsUnread(listOf(groupId))
                                                }
                                            }
                                        ),
                                        trailingActions = listOf(
                                            SwipeAction(Icons.Outlined.Delete, stringResource(R.string.delete), colors.danger) {
                                                groupDeleteTarget = groupId
                                            },
                                            SwipeAction(
                                                icon = if (isSilent) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                                                title = if (isSilent) stringResource(R.string.unsilence) else stringResource(R.string.silence),
                                                tint = colors.warning,
                                            ) { chatViewModel.setGroupSilent(groupId, !isSilent) },
                                            SwipeAction(
                                                icon = if (isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                                                title = if (isPinned) stringResource(R.string.chats_circle_unpin) else stringResource(R.string.pin),
                                                tint = KaspaTeal,
                                            ) { toggleGroupPin(groupId) },
                                        ),
                                    ) {
                                        HoldToLift(entry.id, chatHold, enabled = !isSelectionMode, isRow = true, menu = { groupMenu(convo) }) {
                                            GroupChatRow(
                                                convo = convo,
                                                chatViewModel = chatViewModel,
                                                myAddress = myAddress,
                                            ) {
                                                if (isSelectionMode) {
                                                    toggleSelection(entry.id)
                                                } else {
                                                    navController.navigate("group_chat/$groupId")
                                                }
                                            }
                                        }
                                    }
                                    // From the text's start (16 + 50 + 12) to 16 short of the edge.
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 78.dp, end = 16.dp),
                                        color = LocalAppColors.current.divider,
                                    thickness = 0.5.dp
                                    )
                                }
                            }
                        }
                        is ChatListEntry.Chat -> {
                            val convo = entry.convo
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().background(LocalAppColors.current.background)
                            ) {
                                if (isSelectionMode) {
                                    Icon(
                                        imageVector = if (entry.id in selectedEntryIds) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = stringResource(R.string.select_chat),
                                        tint = if (entry.id in selectedEntryIds) KaspaTeal else LocalAppColors.current.textSecondary,
                                        modifier = Modifier.padding(start = 16.dp).size(22.dp)
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    // Swipe left for Delete, Silence and Pin (your own chat has
                                    // only Silence), right for the read state (iOS d063b897).
                                    val colors = LocalAppColors.current
                                    val isOwnChat = convo.contact.id.equals(myAddress, ignoreCase = true)
                                    val isSilent = com.kachat.app.models.ContactNotificationMode
                                        .fromName(convo.contact.notificationOverride) ==
                                        com.kachat.app.models.ContactNotificationMode.OFF
                                    val pinId = chatPinId(convo.contact.id)
                                    val isPinned = pinId in circlePins
                                    val silenceAction = SwipeAction(
                                        icon = if (isSilent) Icons.Outlined.Notifications else Icons.Outlined.NotificationsOff,
                                        title = if (isSilent) stringResource(R.string.unsilence) else stringResource(R.string.silence),
                                        tint = colors.warning,
                                    ) {
                                        chatViewModel.updateContactNotificationOverride(
                                            convo.contact.id,
                                            if (isSilent) null else com.kachat.app.models.ContactNotificationMode.OFF
                                        )
                                    }
                                    SwipeActionsRow(
                                        key = entry.id,
                                        openKey = openSwipeRow,
                                        onOpenKeyChange = { openSwipeRow = it },
                                        enabled = !isSelectionMode,
                                        leadingActions = listOf(
                                            if (convo.unreadCount > 0) {
                                                SwipeAction(Icons.Outlined.MarkEmailRead, stringResource(R.string.mark_as_read), KaspaTeal) {
                                                    chatViewModel.markAsRead(convo.contact.id)
                                                }
                                            } else {
                                                SwipeAction(Icons.Outlined.MarkEmailUnread, stringResource(R.string.mark_as_unread), KaspaTeal) {
                                                    chatViewModel.markAsUnread(convo.contact.id)
                                                }
                                            }
                                        ),
                                        trailingActions = if (isOwnChat) {
                                            listOf(silenceAction)
                                        } else {
                                            listOf(
                                                SwipeAction(Icons.Outlined.Delete, stringResource(R.string.delete), colors.danger) {
                                                    contactToDelete = convo.contact.id
                                                },
                                                silenceAction,
                                                SwipeAction(
                                                    icon = if (isPinned) Icons.Default.PushPin else Icons.Outlined.PushPin,
                                                    title = if (isPinned) stringResource(R.string.chats_circle_unpin) else stringResource(R.string.pin),
                                                    tint = KaspaTeal,
                                                ) { toggleCirclePin(pinId) },
                                            )
                                        },
                                    ) {
                                        HoldToLift(entry.id, chatHold, enabled = !isSelectionMode, isRow = true, menu = { chatMenu(convo) }) {
                                            ConversationRow(
                                                convo,
                                                latestReactionByContact[convo.contact.id],
                                                myAddress,
                                                chatFetchStates[convo.contact.id],
                                                lastEdit = convo.lastMessage?.id?.let { chatPreviewEdits[it] },
                                            ) {
                                                if (isSelectionMode) {
                                                    toggleSelection(entry.id)
                                                } else {
                                                    navController.navigate("chat/${convo.contact.id}")
                                                }
                                            }
                                        }
                                    }
                                    // iOS 26: from the text's start (16 + 50 + 12) to 16 short of the edge.
                                    HorizontalDivider(
                                        modifier = Modifier.padding(start = 78.dp, end = 16.dp),
                                        color = LocalAppColors.current.divider,
                                    thickness = 0.5.dp
                                    )
                                }
                            }
                        }
                        }
                    }
                    // The chats and groups listed (iOS totalCount), not while searching (iOS 0cfb9cd4). With chats or
                    // groups showing only (iOS 961fc05a).
                    if (listFilter.showsMessageRequests && searchQuery.isEmpty()) item {
                        val chatCount = allEntries.size
                        Text(
                            text = if (chatCount == 1) stringResource(R.string.one_chat) else stringResource(R.string.n_chats, chatCount),
                            color = LocalAppColors.current.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)
                        )
                    }
                }
                // The messages themselves; a tap opens the chat at that one (iOS 0cfb9cd4).
                if (isSearchingAll) {
                    if (isReadingMessages) {
                        item(key = "search_reading") {
                            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = LocalAppColors.current.textSecondary, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            }
                        }
                    } else if (messageHits.isNotEmpty()) {
                        item(key = "search_header_messages") { ChatsSearchHeader(stringResource(R.string.messages)) }
                        items(messageHits, key = { "hit:${it.id}" }, contentType = { "message_hit" }) { hit ->
                            MessageHitRow(
                                hit = hit,
                                chats = searchChatsById,
                                bots = botEntries,
                                groups = searchGroupsById,
                                rooms = searchRoomNames,
                                myAddress = myAddress,
                                memberNames = searchMemberNames,
                                roomNames = roomSenderAliases,
                            ) { route ->
                                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                searchFocus.clearFocus()
                                com.kachat.app.services.MessageJumpRoute.set(hit)
                                navController.navigate(route)
                            }
                        }
                    }
                }
            }
            }
            if (isSearchingAll && allEntries.isEmpty() && messageHits.isEmpty() && !isReadingMessages) {
                Text(
                    stringResource(R.string.s561_no_results),
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 15.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            // Below the Message Requests row rather than over it, and only when there are no chats at all
            // (ChatListView emptyStateView, centred in the list and 120 lower).
            // By filter (iOS db9dc228): no chats, no groups or rooms (tappable for New Group Chat and Add
            // Public Chat, iOS 824a30bb, e36493c5), or no bots (Add Bot, iOS 1e5ef6ca).
            val nothingToShow = allEntries.isEmpty() && searchQuery.isEmpty() && circles.isEmpty()
            if (nothingToShow && listFilter == ChatsListFilter.BOTS) {
                ChatsEmptyPage(
                    icon = Icons.Outlined.Memory,
                    title = stringResource(R.string.s561_no_bots),
                    // Testnet: no bot can be messaged there (iOS 709ab132).
                    body = stringResource(
                        if (com.kachat.app.models.KaChatBot.available.isEmpty()) R.string.bots_mainnet_only else R.string.s561_no_bots_note
                    ),
                    button = stringResource(R.string.s561_add_bot),
                    onButton = { newSheet = ChatsNewPage.NEW_BOT },
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (nothingToShow && listFilter == ChatsListFilter.GROUPS) {
                ChatsEmptyPage(
                    icon = com.kachat.app.ui.theme.IosSymbols.Person3,
                    title = stringResource(R.string.chatsbb_no_group_chats),
                    body = stringResource(R.string.chats_new_group_subtitle),
                    button = stringResource(R.string.chats_new_group_chat),
                    onButton = { newSheet = ChatsNewPage.NEW_GROUP },
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (nothingToShow && listFilter == ChatsListFilter.PUBLIC_CHATS) {
                ChatsEmptyPage(
                    icon = Icons.Default.Tag,
                    title = stringResource(R.string.roomsoptin_empty_title),
                    body = stringResource(R.string.roomsoptin_empty_body),
                    button = stringResource(R.string.roomsoptin_add_room),
                    onButton = { newSheet = ChatsNewPage.NEW_PUBLIC_CHAT },
                    modifier = Modifier.align(Alignment.Center),
                )
            } else if (nothingToShow) {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(top = 120.dp)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight,
                        contentDescription = null,
                        tint = LocalAppColors.current.textSecondary,
                        modifier = Modifier.size(60.dp),
                    )
                    Text(
                        stringResource(R.string.no_conversations_yet),
                        color = LocalAppColors.current.textPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        stringResource(R.string.start_a_new_chat_by_adding),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }

            addressBookTarget?.let { contact ->
                AddressBookEntryEditor(
                    address = contact.id,
                    // only a name you gave them, never their domain or address (iOS 413f6d6d)
                    presetName = contact.alias?.trim()?.takeIf { it.isNotEmpty() },
                    onDone = {},
                    onDismiss = { addressBookTarget = null },
                )
            }

            // iOS's "Delete Chat?" (rowDeleteContact), its title and text as they are there, in the app's panel,
            // never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
            val rowDeleteId = contactToDelete
            com.kachat.app.ui.components.PanelQuestion(
                question = if (rowDeleteId != null) com.kachat.app.ui.components.PanelMenu.Question(
                    stringResource(R.string.delete_chat_q),
                    // a bot can be added back, without its messages (iOS 1e5ef6ca)
                    stringResource(
                        if (com.kachat.app.models.KaChatBot.isBot(rowDeleteId)) R.string.s561_bot_delete_note
                        else R.string.delete_chat_alert_message
                    ),
                ) else null,
                choices = listOf(
                    com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                        rowDeleteId?.let { deleteChats(listOf(it)) }
                    },
                    com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
                ),
                onDone = { contactToDelete = null },
            )

            PullRefreshIndicator(
                refreshing = isRefreshing,
                state = pullRefreshState,
                modifier = Modifier.align(Alignment.TopCenter),
                backgroundColor = LocalAppColors.current.surface,
                contentColor = KaspaTeal
            )
        }

        // One confirmation for the whole selection (iOS `bulkDeleteAlertTitle`), in the app's panel (iOS 1c54aa68, UI4).
        val bulkThreads = if (showBulkDeleteConfirmation) deletableThreadCount(selectedEntryIds, myAddress) else 0
        val bulkRooms = if (showBulkDeleteConfirmation) selectedRoomNames(selectedEntryIds) else emptyList()
        val bulkTotal = bulkThreads + bulkRooms.size
        com.kachat.app.ui.components.PanelQuestion(
            question = if (showBulkDeleteConfirmation) com.kachat.app.ui.components.PanelMenu.Question(
                when {
                    bulkThreads == 0 -> if (bulkRooms.size == 1) stringResource(R.string.r55_delete_one_public_chat) else stringResource(R.string.r55_delete_n_public_chats, bulkRooms.size)
                    bulkTotal == 1 -> stringResource(R.string.delete_one_chat)
                    else -> stringResource(R.string.delete_n_chats, bulkTotal)
                },
                listOfNotNull(
                    if (bulkThreads > 0) stringResource(R.string.this_permanently_deletes_every_message_in_each) else null,
                    if (bulkRooms.isNotEmpty()) stringResource(R.string.roomsoptin_bulk_delete_message) else null,
                ).joinToString("\n\n"),
            ) else null,
            choices = listOf(
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                    // read before any of them goes: each delete changes what's selected
                    val contacts = selectedChatIds() + selectedBotAddresses()
                    val groups = selectedGroupIds()
                    val rooms = selectedRoomNames(selectedEntryIds)
                    deleteChats(contacts)
                    deleteGroups(groups)
                    deleteRooms(rooms)
                    endSelection()
                },
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
            ),
            onDone = { showBulkDeleteConfirmation = false },
        )
    }

    // Chat Actions, a named pill at the bottom center (iOS 47463893 `newButton`, owner 2026-12-17; a + in the corner
    // before): New Chat, New Group Chat, Add Public Chat and Add Bot rise out of it. With only the groups, the public chats
    // or the bots showing it's New Group Chat, Add Public Chat or Add Bot, and says so. Not while selecting, nor while there's
    // something in the search (iOS 0cfb9cd4).
    if (!isSelectionMode && searchQuery.isEmpty()) {
        val newButtonTitle = when (listFilter) {
            ChatsListFilter.GROUPS -> stringResource(R.string.chats_new_group_chat)
            ChatsListFilter.PUBLIC_CHATS -> stringResource(R.string.roomsoptin_add_room)
            ChatsListFilter.BOTS -> stringResource(R.string.s561_add_bot)
            ChatsListFilter.ALL, ChatsListFilter.CHATS -> stringResource(R.string.a56chats_chat_actions)
        }
        com.kachat.app.ui.components.FloatingActionMenu(
            label = newButtonTitle,
            width = 300.dp,
            pillTitle = newButtonTitle,
            bottomInset = dockInset,
            items = listOf(
                com.kachat.app.ui.components.FloatingActionItem(
                    title = stringResource(R.string.chats_new_chat),
                    icon = com.kachat.app.ui.theme.IosSymbols.BubbleLeft,
                    hint = stringResource(R.string.chats_new_chat_subtitle),
                ) { newSheet = ChatsNewPage.NEW_CHAT },
                com.kachat.app.ui.components.FloatingActionItem(
                    title = stringResource(R.string.chats_new_group_chat),
                    icon = com.kachat.app.ui.theme.IosSymbols.Person3,
                    hint = stringResource(R.string.chats_new_group_subtitle),
                ) { newSheet = ChatsNewPage.NEW_GROUP },
                com.kachat.app.ui.components.FloatingActionItem(
                    title = stringResource(R.string.roomsoptin_add_room),
                    icon = Icons.Default.Tag,
                    hint = stringResource(R.string.db9_add_room_hint),
                ) { newSheet = ChatsNewPage.NEW_PUBLIC_CHAT },
                com.kachat.app.ui.components.FloatingActionItem(
                    title = stringResource(R.string.s561_add_bot),
                    icon = Icons.Outlined.Memory,
                    hint = stringResource(R.string.s561_add_bot_hint),
                ) { newSheet = ChatsNewPage.NEW_BOT },
            ),
            interceptTap = {
                when (listFilter) {
                    ChatsListFilter.GROUPS -> {
                        newSheet = ChatsNewPage.NEW_GROUP
                        true
                    }
                    ChatsListFilter.PUBLIC_CHATS -> {
                        newSheet = ChatsNewPage.NEW_PUBLIC_CHAT
                        true
                    }
                    ChatsListFilter.BOTS -> {
                        newSheet = ChatsNewPage.NEW_BOT
                        true
                    }
                    ChatsListFilter.ALL, ChatsListFilter.CHATS -> false
                }
            },
        )
    }
    // the lifted row says "Yesterday" as the list does
    androidx.compose.runtime.CompositionLocalProvider(
        com.kachat.app.util.LocalChatDayStamp provides com.kachat.app.util.rememberChatDayStamp(),
    ) { ChatHoldOverlay(chatHold) }
    com.kachat.app.ui.components.PanelMenuOverlay(titleMenu)
    }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    val groupToDelete = groupDeleteTarget
    com.kachat.app.ui.components.PanelQuestion(
        question = if (groupToDelete != null) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.delete_group_2),
            stringResource(R.string.this_removes_this_group_and_its_messages),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                groupToDelete?.let { deleteGroups(setOf(it)) }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { groupDeleteTarget = null },
    )

    // The screen picked from the +, full height.
    newSheet?.let { page ->
        ChatsNewSheet(
            page = page,
            chatViewModel = chatViewModel,
            broadcastViewModel = broadcastViewModel,
            onDismiss = { newSheet = null },
            onChatCreated = { address -> navController.navigate("chat/$address") },
            onGroupCreated = { groupId -> navController.navigate("group_chat/$groupId") },
            onPublicRoomJoined = { room -> navController.navigate(PublicChatRoutes.room(room)) },
        )
    }
    // Deleting a room you made asks first (iOS `leaveRoomSheet`).
    roomToLeave?.let { room ->
        LeavePublicRoomSheet(
            channelName = room,
            onDelete = {
                broadcastViewModel.leaveChannel(room)
                dropRoomPin(room)
                selectedEntryIds = selectedEntryIds - "r:$room"
                roomToLeave = null
            },
            onKeep = { roomToLeave = null },
        )
    }
}

/** What the Chats list shows, picked from its title (iOS db9dc228 `ListFilter`, owner 2026-12-02: one
 *  screen with everything; Private Chats, Public Chats and Bots were pages before). */
internal enum class ChatsListFilter(
    @androidx.annotation.StringRes val titleRes: Int,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    @androidx.annotation.StringRes val searchPromptRes: Int,
) {
    ALL(R.string.db9_all, Icons.Outlined.Inbox, R.string.search_chats),
    CHATS(R.string.chats_private_chats, com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight, R.string.search_chats),
    GROUPS(R.string.chatsbb_group_chats, com.kachat.app.ui.theme.IosSymbols.Person3, R.string.chatsbb_search_group_chats),
    PUBLIC_CHATS(R.string.pc_broadcasts, Icons.Default.Tag, R.string.r55_search_public_chats),
    BOTS(R.string.s709_bots, Icons.Outlined.Memory, R.string.s709_search_bots);

    val showsChats: Boolean get() = this == ALL || this == CHATS
    /** Their own filter since 2026-12-03 (owner, iOS e36493c5); Private Chats had them before. */
    val showsGroups: Boolean get() = this == ALL || this == GROUPS
    /** People who wrote first and group invites wait in it, above the list. */
    val showsMessageRequests: Boolean get() = showsChats || showsGroups
    val showsRooms: Boolean get() = this == ALL || this == PUBLIC_CHATS
    val showsBots: Boolean get() = this == ALL || this == BOTS
}

/** At most this many pins, 4 across and 2 down (iOS db9dc228 `maxPins`; a row that scrolled before). */
internal const val MAX_CHAT_PINS = 8

/** What's pinned, in order: groups, public chats, then chats and bots in pin order (iOS db9dc228
 *  `Pins`). */
internal data class ChatPins(val groups: List<String>, val rooms: List<String>, val threadIds: List<String>) {
    val count: Int get() = groups.size + rooms.size + threadIds.size

    companion object {
        val NONE = ChatPins(emptyList(), emptyList(), emptyList())
    }
}

/**
 * The first [MAX_CHAT_PINS] pins (iOS db9dc228 `resolvedPins`): one saved past that by an older build
 * stays in the list. A pin whose chat, group or room is gone finds nothing and takes no place.
 */
internal fun resolveChatPins(
    groupPins: List<String>,
    roomPins: List<String>,
    threadPins: List<String>,
    groups: Set<String>,
    rooms: Set<String>,
    threads: Set<String>,
): ChatPins {
    val pinnedGroups = groupPins.filter { it in groups }.take(MAX_CHAT_PINS)
    val pinnedRooms = roomPins.filter { it in rooms }.take(MAX_CHAT_PINS - pinnedGroups.size)
    val pinnedThreads = threadPins.filter { it in threads }.take(MAX_CHAT_PINS - pinnedGroups.size - pinnedRooms.size)
    return ChatPins(pinnedGroups, pinnedRooms, pinnedThreads)
}

/** The chats, groups and bots picked that Delete would take: not your own chat (iOS db9dc228, 1e5ef6ca). */
internal fun deletableThreadCount(selectedEntryIds: Set<String>, myAddress: String?): Int =
    selectedEntryIds.count { id ->
        id.startsWith("g:") || id.startsWith("b:") || (id.startsWith("c:") && !id.removePrefix("c:").equals(myAddress, ignoreCase = true))
    }

/** One pin above the list: a chat, group, public chat or bot (iOS db9dc228 `PinnedCircle`). */
private sealed interface PinnedItem {
    /** What Select calls it, as its row in the list would be ([ChatListEntry.id]). */
    val entryId: String

    data class Group(val convo: com.kachat.app.repository.GroupConversation) : PinnedItem {
        override val entryId get() = "g:${convo.group.groupId}"
    }

    data class Room(val channelName: String) : PinnedItem {
        override val entryId get() = "r:$channelName"
    }

    /** [title] is its list row's name. */
    data class Chat(val id: String, val convo: Conversation, val title: String) : PinnedItem {
        override val entryId get() = "c:${convo.contact.id}"
    }

    data class Bot(val entry: ChatViewModel.BotEntry) : PinnedItem {
        override val entryId get() = botPinId(entry.bot)
    }
}

/** One button of the Select bar (iOS db9dc228 `selectionButton`). */
@Composable
internal fun RowScope.SelectionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    tint: Color = KaspaTeal,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = LocalAppColors.current.surfaceVariant,
            disabledContainerColor = LocalAppColors.current.surfaceVariant.copy(alpha = 0.5f),
        ),
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.weight(1f),
    ) {
        Icon(icon, label, tint = if (enabled) tint else tint.copy(alpha = 0.4f), modifier = Modifier.size(18.dp))
    }
}

/** A chat's id in the circles row's pins (iOS 7abc06e `chatPinId`). */
internal fun chatPinId(address: String) = "c:${address.lowercase()}"

/** A bot's id in the circle pins (iOS 948c57ec `botPinId`). */
internal fun botPinId(bot: com.kachat.app.models.KaChatBot) = "b:${bot.address.lowercase()}"

/** Silenced: no notification from this chat, ever. */
private val Conversation.isSilenced: Boolean
    get() = com.kachat.app.models.ContactNotificationMode.fromName(contact.notificationOverride) ==
        com.kachat.app.models.ContactNotificationMode.OFF

/**
 * The pins above the list, 4 across (iOS db9dc228 `PinnedGrid`, owner 2026-12-02: 8 at most, two rows,
 * nothing to scroll), each with a red count of unread messages. Tap opens; hold lifts the circle with
 * its menu (its row's actions, with Unpin).
 */
@Composable
private fun PinnedGrid(
    items: List<PinnedItem>,
    hold: ChatHold,
    isSelectionMode: Boolean,
    /** Picked in Select mode, where a tap picks (iOS 345a03c3, owner 2026-12-03). */
    selected: Set<String>,
    roomUnread: (String) -> Int,
    onTap: (PinnedItem) -> Unit,
    menu: (PinnedItem) -> List<FloatingActionItem>,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items.chunked(PINNED_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                row.forEach { item ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        PinnedCircle(
                            name = when (item) {
                                is PinnedItem.Group -> item.convo.group.name
                                is PinnedItem.Room -> "#${item.channelName}"
                                is PinnedItem.Chat -> item.title
                                is PinnedItem.Bot -> stringResource(item.entry.bot.nameRes)
                            },
                            unreadCount = when (item) {
                                is PinnedItem.Group -> item.convo.unreadCount
                                is PinnedItem.Room -> roomUnread(item.channelName)
                                is PinnedItem.Chat -> item.convo.unreadCount
                                is PinnedItem.Bot -> item.entry.conversation?.unreadCount ?: 0
                            },
                            id = when (item) {
                                is PinnedItem.Group -> "g:${item.convo.group.groupId}"
                                is PinnedItem.Room -> "r:${item.channelName}"
                                is PinnedItem.Chat -> item.id
                                is PinnedItem.Bot -> botPinId(item.entry.bot)
                            },
                            hold = hold,
                            isSelecting = isSelectionMode,
                            isSelected = item.entryId in selected,
                            onTap = { onTap(item) },
                            menu = { menu(item) },
                        ) {
                            when (item) {
                                is PinnedItem.Group -> GroupListAvatar(photoHex = item.convo.group.photoHex, size = 60.dp)
                                // iOS: a "#" in the accent on its tint
                                is PinnedItem.Room -> Box(
                                    modifier = Modifier.fillMaxSize().background(KaspaTeal.copy(alpha = 0.2f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("#", color = KaspaTeal, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                                }
                                is PinnedItem.Chat -> ContactAvatar(
                                    imageUrl = item.convo.contact.knsAvatarUrl,
                                    backupPhotoBase64 = item.convo.contact.backupPhotoBase64,
                                    fallbackText = item.convo.contact.avatarFallbackText,
                                    size = 60.dp,
                                    address = item.convo.contact.id,
                                )
                                is PinnedItem.Bot -> BotAvatar(item.entry.bot, size = 60.dp)
                            }
                        }
                    }
                }
                // the row keeps its four places
                repeat(PINNED_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private const val PINNED_COLUMNS = 4

/**
 * One circle above the chat list, its name under it (iOS a512e744 `PinnedCircleButton`): the [avatar],
 * a red unread count and a pin. Tap opens. A hold feels like an app on the Home Screen (owner,
 * 2026-12-02; a half sheet before): the circle sinks under the finger, then lifts off with everything
 * behind it dimmed and its [menu] growing out of it ([ChatHoldOverlay]). In Select mode a tap picks it, with
 * the list's rows, and nothing lifts (iOS 345a03c3).
 */
@Composable
private fun PinnedCircle(
    id: String,
    name: String,
    unreadCount: Int,
    hold: ChatHold,
    isSelecting: Boolean,
    isSelected: Boolean,
    onTap: () -> Unit,
    menu: () -> List<FloatingActionItem>,
    avatar: @Composable () -> Unit,
) {
    val colors = LocalAppColors.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val sink by androidx.compose.animation.core.animateFloatAsState(
        if (pressed && !hold.isHolding) 0.9f else 1f,
        androidx.compose.animation.core.tween(if (pressed) 300 else 200),
        label = "pinSink",
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(interactionSource = interaction, indication = null, onClick = onTap)
            .semantics(mergeDescendants = true) {
                contentDescription = name
                if (isSelecting) selected = isSelected
                // what the hold offers, for TalkBack
                if (!isSelecting) {
                    customActions = menu().map { choice ->
                        androidx.compose.ui.semantics.CustomAccessibilityAction(choice.title) { choice.action(); true }
                    }
                }
            },
    ) {
        HoldToLift(
            id = id,
            hold = hold,
            enabled = !isSelecting,
            isRow = false,
            menu = menu,
            modifier = Modifier.graphicsLayer {
                scaleX = sink
                scaleY = sink
            },
        ) {
            Box(modifier = Modifier.size(60.dp)) {
                Box(
                    modifier = Modifier.size(60.dp).clip(CircleShape),
                    contentAlignment = Alignment.Center,
                ) { avatar() }
                if (unreadCount > 0 && !isSelecting) {
                    ChatsUnreadBadge(
                        count = unreadCount,
                        modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp),
                    )
                }
                if (isSelecting) {
                    // the list's own round check, on the picture
                    Icon(
                        imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) KaspaTeal else colors.textSecondary,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .offset(x = (-4).dp, y = 4.dp)
                            .background(colors.background, CircleShape)
                            .size(24.dp),
                    )
                }
                // no pin badge (owner, 2026-12-05): a circle up here is pinned already (iOS d866f750)
            }
        }
        // Two lines, always reserved, so both rows of pins have one known height (iOS db9dc228).
        Text(
            name,
            color = colors.textPrimary,
            fontSize = 11.sp,
            minLines = 2,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The red unread count on the circles above the chat list (iOS `ChatsTabUnreadBadge`) - hidden
 *  at 0. */
@Composable
private fun ChatsUnreadBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    Surface(color = LocalAppColors.current.danger, shape = RoundedCornerShape(50), modifier = modifier) {
        Text(
            if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

/**
 * A one-line preview of a message body for the chat list (iOS ConversationRow.formatPreview), so
 * a row never leaks a reply, media, chess or call JSON envelope to the user.
 */
private fun messagePreviewText(message: MessageEntity?, context: android.content.Context): String? {
    // A payment's memo reads after a colon, not the stored " — " (iOS `readableContent`).
    val body = com.kachat.app.util.PaymentDisplayText.readableBodyOrNull(message?.type, message?.plaintextBody) ?: return null
    // Hidden placeholders (cross-device, undecryptable) never surface anywhere. The chat list's
    // latest-message query already skips them; this is a backstop for any other route.
    if (MessageEntity.isHiddenPlaceholder(body)) return ""
    // Unwrap a reply envelope first, so a reply's own text (or its attachment, below) is what's
    // previewed rather than the raw JSON.
    val unwrapped = MessageReply.parseOrNull(body)?.text ?: body
    // a gift link opens the gift: never shown in a row (iOS bbb15042)
    com.kachat.app.services.covenants.KaspaGiftLink.preview(context, unwrapped)?.let { return it }
    // A message that is nothing but a link back into KaChat previews as what it OPENS rather than
    // as a raw link - matching the card the bubble itself draws for it.
    when (val link = KaChatLink.parse(unwrapped)) {
        // a bot's link names the bot (iOS 63daa3ed, owner 2026-12-10)
        is KaChatLinkRef.Profile -> return com.kachat.app.models.KaChatBot.bot(link.address)
            ?.let { context.getString(R.string.bot63_preview, context.getString(it.nameRes)) }
            ?: context.getString(R.string.shared_a_kachat_profile)
        // Any Amount reads "Payment Request" (iOS c0c4ee64)
        is KaChatLinkRef.PaymentRequest -> return if (link.request.isAnyAmount) context.getString(R.string.pr_payment_request)
            else com.kachat.app.util.KaspaUnit.label(context.getString(R.string.pr_preview, link.request.amountText))
        is KaChatLinkRef.KaPost -> return context.getString(R.string.shared_a_kapost)
        // Translated (iOS audit 2026-11-24 #33).
        is KaChatLinkRef.PublicChatRoom -> return context.getString(R.string.c54_public_chat_room, link.channel)
        // A Kaspa Hub card's link (iOS 961fc05a): "Kaspa Hub: Explorer".
        is KaChatLinkRef.HubSection -> return context.getString(link.tab.labelRes).let { name ->
            // a section inside Wallet or Chats is just its name (iOS a512e744)
            if (link.tab.home == com.kachat.app.ui.AppTab.HUB) context.getString(R.string.kp55_kaspa_hub_card, name) else name
        }
        // A gift request link (iOS b4ca4a7b).
        is KaChatLinkRef.GiftAsk -> return context.getString(R.string.grui_b4_row_preview)
        // said above (iOS bbb15042)
        is KaChatLinkRef.Gift, is KaChatLinkRef.Invite, null -> {}
    }
    val trimmed = unwrapped.trim()
    // Never a link in the row - see NextcloudShareSniff.linkSafePreview.
    if (!trimmed.startsWith("{") || !trimmed.endsWith("}")) {
        return com.kachat.app.util.NextcloudShareSniff.linkSafePreview(unwrapped)
    }
    // Ahead of the chess and call parses, which deserialize the WHOLE payload: for an inline photo
    // or voice message that is tens of kilobytes of base64. The envelope types exclude each other,
    // so the order changes nothing else.
    fileEnvelopeMimeType(trimmed)?.lowercase()?.let { mime ->
        return when {
            mime == "image/gif" -> context.getString(R.string.gif)
            mime.startsWith("image/") -> context.getString(R.string.photo)
            mime.startsWith("audio/") -> context.getString(R.string.voice_message)
            mime.startsWith("video/") -> context.getString(R.string.video)
            else -> context.getString(R.string.composer_file)
        }
    }
    val chess = com.kachat.app.util.ChessMessage.parseOrNull(unwrapped)
    if (chess != null) {
        val invite = (chess as? com.kachat.app.util.ChessEnvelope.Invite)?.content
        return if (invite?.tcMinutes != null) {
            context.getString(R.string.chess_game, invite.tcMinutes, invite.tcIncSeconds ?: 0)
        } else {
            context.getString(R.string.chess_game_2)
        }
    }
    return com.kachat.app.util.NextcloudShareSniff.linkSafePreview(unwrapped)
}

/**
 * The `mimeType` of a `{"type":"file",...}` envelope, else null. Walks the JSON tokens and stops
 * once both keys are seen, so the `content` data URL is at most skipped over, never built.
 */
private fun fileEnvelopeMimeType(json: String): String? = try {
    com.google.gson.stream.JsonReader(java.io.StringReader(json)).use { reader ->
        var type: String? = null
        var mimeType: String? = null
        reader.beginObject()
        while (reader.hasNext() && (type == null || mimeType == null)) {
            val name = reader.nextName()
            if ((name == "type" || name == "mimeType") && reader.peek() == com.google.gson.stream.JsonToken.STRING) {
                val value = reader.nextString()
                if (name == "type") type = value else mimeType = value
            } else {
                reader.skipValue()
            }
        }
        if (type == "file") mimeType else null
    }
} catch (e: Exception) {
    null
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ConversationRow(
    convo: Conversation,
    latestReaction: com.kachat.app.services.database.LatestReactionRow?,
    myAddress: String?,
    fetchState: com.kachat.app.repository.ChatRepository.ChatFetchState? = null,
    /** The newest edit's text of the last message, if it was edited (iOS 961fc05a). */
    lastEdit: String? = null,
    /** A bot's chat: its own name, and its symbol as the avatar (iOS 709ab132). */
    bot: com.kachat.app.models.KaChatBot? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            // iOS ConversationRow: a 50pt avatar 12pt from the text, a list row's insets plus 4.
            // iOS: the row's own 4 plus the List's row insets around the 50 avatar - about 89 a row.
            .padding(horizontal = 16.dp, vertical = 19.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (bot != null) BotAvatar(bot) else ContactAvatar(
            imageUrl = convo.contact.knsAvatarUrl,
            backupPhotoBase64 = convo.contact.backupPhotoBase64,
            fallbackText = convo.contact.avatarFallbackText,
            size = 50.dp,
            address = convo.contact.id
        )

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            // ContactsManager.displayName's order, as iOS 9ba6c8c: the name you gave the chat,
            // else its Address Book name, else who it is on chain, else the short address. The
            // contact is the live database row (a rename shows at once), and the Address Book and
            // .kachat reads are snapshot state, so the row redraws when either changes.
            val contactLabel = convo.contact.displayName
            // The chat with yourself is named for what it is; who you are on chain is the chat
            // HEADER's job (the .kachat domain, else the address - addressDisplayName; iOS 7d11735).
            val rowTitle = when {
                bot != null -> stringResource(bot.nameRes)
                convo.contact.id.equals(myAddress, ignoreCase = true) -> stringResource(R.string.your_address)
                else -> contactLabel
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
              // The name (and the silenced mark) take every bit the date doesn't need.
              Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = rowTitle,
                    // iOS .headline: 17pt semibold
                    fontSize = 17.sp,
                    color = LocalAppColors.current.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                // Silenced: no notification from this chat, ever. Worth a mark on the row - a
                // chat that never pings otherwise looks like a chat nobody is using.
                if (com.kachat.app.models.ContactNotificationMode.fromName(convo.contact.notificationOverride) ==
                    com.kachat.app.models.ContactNotificationMode.OFF
                ) {
                    // a gray "Silenced" pill, not a bell icon (iOS ef760cfa `SilencedPill`)
                    Spacer(Modifier.width(6.dp))
                    SilencedPill()
                }
              }
                // This chat's own fetch (iOS chatFetchStates): a mini spinner while there is
                // something to parse or the chat was just opened, an orange triangle if it failed.
                when (fetchState) {
                    com.kachat.app.repository.ChatRepository.ChatFetchState.LOADING -> {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(
                            color = LocalAppColors.current.textSecondary,
                            strokeWidth = 1.5.dp,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    com.kachat.app.repository.ChatRepository.ChatFetchState.FAILED -> {
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            tint = LocalAppColors.current.warning,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    null -> {}
                }
                // When the last message came: the time today, "Yesterday", else the day (iOS
                // formatDate - caption, secondary).
                // Drawn again when the day moves on, so "10:15 PM" becomes "Yesterday" at midnight
                // (iOS 01f71184 `dayStamp`, release audit C2).
                val dayStamp = com.kachat.app.util.LocalChatDayStamp.current
                convo.lastMessage?.let { last ->
                    Spacer(Modifier.width(8.dp))
                    val yesterdayLabel = stringResource(R.string.chat_day_yesterday)
                    Text(
                        text = remember(last.blockTimestamp, dayStamp, yesterdayLabel) { chatListDate(last.blockTimestamp, yesterdayLabel) },
                        fontSize = 12.sp,
                        color = LocalAppColors.current.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            // A reaction more recent than the last message gets shown instead - reactions never
            // become messages (they're applied as a corner pill), so without this the preview
            // would silently show a stale last message even when the truly most recent activity
            // was someone reacting to something older.
            val reactionPreview = latestReaction?.let { reaction ->
                // Chain time on both sides; a message not in a block yet, or within a second of
                // the reaction, wins (iOS reactionPreviewText, 2026-11-22).
                if (!com.kachat.app.util.ChatListReactionPreview.reactionShows(convo.lastMessage?.blockTimestamp, reaction.blockTimestamp)) {
                    return@let null
                }
                val reactedByMe = reaction.reactorAddress == myAddress
                val targetIsMine = reaction.targetDirection == "sent"
                when {
                    reactedByMe && targetIsMine -> stringResource(R.string.you_reacted_to_your_message)
                    reactedByMe -> stringResource(R.string.you_reacted_to_their_message)
                    targetIsMine -> stringResource(R.string.reacted_to_your_message)
                    else -> stringResource(R.string.reacted_to_their_message)
                }
            }
            // Computed once per message, not once per recomposition. The chat list re-renders on
            // every sync tick, and this walks the message body looking for a reply envelope and a
            // media mime - cheap now, but not free, and there are as many of these as there are
            // visible rows.
            val previewContext = LocalContext.current
            // An edited last message reads with its newest text, as in the thread (iOS 961fc05a
            // `messageForPreview`).
            val previewMessage = convo.lastMessage?.let { last ->
                if (lastEdit != null && com.kachat.app.util.MessageEdit.isEditable(last.plaintextBody)) {
                    last.copy(plaintextBody = com.kachat.app.util.MessageEdit.apply(lastEdit, last.plaintextBody))
                } else last
            }
            val lastBody = previewMessage?.plaintextBody
            // The whole body is the key, as iOS's preview cache: it can change under one id (an
            // edit, or a message that could not be decrypted until now), and "length + first 24
            // characters" showed one message's preview for another (iOS audit 2026-11-21 #21). A
            // very long one is keyed by a hash of all of it.
            val previewKey = lastBody?.let { if (it.length <= 4_096) "t:$it" else "h:${it.length}|${it.hashCode()}" }
            val preview = remember(convo.lastMessage?.id, previewKey) {
                messagePreviewText(previewMessage, previewContext)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                // The row said nothing about whether your own last message went out. iOS's list
                // has carried this since bb1f9f5; Android's never had it at all. Compact
                // rendering: a bare check in the secondary colour, not the bubble's green circle.
                val lastMessage = convo.lastMessage
                if (lastMessage != null && (lastMessage.direction == "sent" || lastMessage.deliveryStatus == "warning")) {
                    DeliveryStatusLabel(
                        status = deliveryStatusOf(lastMessage.deliveryStatus, isOutgoing = lastMessage.direction == "sent"),
                        compact = true,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = reactionPreview ?: preview ?: stringResource(R.string.no_messages_yet),
                    // iOS .subheadline: 15pt, and italic with nothing to preview yet.
                    fontSize = 15.sp,
                    fontStyle = if (reactionPreview == null && preview == null) {
                        androidx.compose.ui.text.font.FontStyle.Italic
                    } else {
                        androidx.compose.ui.text.font.FontStyle.Normal
                    },
                    color = LocalAppColors.current.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    // The rest of the row, so the badge sits at its end without halving the text.
                    modifier = Modifier.weight(1f),
                )
                if (convo.unreadCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    // iOS: caption2 bold white on the accent, 6 by 2 padding, a capsule.
                    Box(
                        modifier = Modifier
                            .defaultMinSize(minWidth = 18.dp)
                            .background(KaspaTeal, CircleShape)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = convo.unreadCount.toString(),
                            modifier = unreadLabel(convo.unreadCount),
                            // black on the accent (iOS 1c54aa68, audit 2026-12-10-6 UI3)
                            color = Color.Black,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/** The bots matching [query] on their names, latest activity first; ones never written to by when they were
 *  added (iOS 709ab132, 1e5ef6ca `displayedBots`; the sort is stable). */
internal fun displayedBots(
    entries: List<ChatViewModel.BotEntry>,
    query: String,
    nameOf: (com.kachat.app.models.KaChatBot) -> String,
): List<ChatViewModel.BotEntry> {
    val wanted = query.trim()
    return entries
        .filter { wanted.isEmpty() || nameOf(it.bot).contains(wanted, ignoreCase = true) }
        .sortedByDescending { it.conversation?.lastMessage?.blockTimestamp ?: it.addedAtMs }
}

/** "Chats" or "Messages" over what the search found (iOS 0cfb9cd4 `searchHeader`). */
@Composable
private fun ChatsSearchHeader(title: String) {
    Text(
        title,
        color = LocalAppColors.current.textPrimary,
        fontSize = 20.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 17.dp, bottom = 11.dp)
            .semantics { heading() },
    )
}

/** [snippet] with its matches picked out, after who wrote it where the title doesn't say (iOS `MessageHitRow.line`). */
internal fun messageHitLine(sender: String?, snippet: com.kachat.app.services.MessageSnippet, accent: Color): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        if (sender != null) append("$sender: ")
        val start = length
        append(snippet.text)
        for (mark in snippet.marks) {
            addStyle(
                androidx.compose.ui.text.SpanStyle(color = accent, fontWeight = FontWeight.Bold),
                start + mark.first, start + mark.last + 1,
            )
        }
    }

/**
 * One message the search found (iOS 0cfb9cd4 `MessageHitRow`): its chat, when, and the words around the match. [onOpen]
 * gets the chat's route. Nothing once its chat has gone (left or deleted since the search).
 */
@Composable
private fun MessageHitRow(
    hit: com.kachat.app.services.MessageHit,
    chats: Map<String, Conversation>,
    bots: List<ChatViewModel.BotEntry>,
    groups: Map<String, com.kachat.app.models.GroupEntity>,
    rooms: Set<String>,
    myAddress: String?,
    memberNames: Map<String, String>,
    roomNames: Map<String, String>,
    onOpen: (String) -> Unit,
) {
    val you = stringResource(R.string.reactions_you)
    fun member(names: Map<String, String>): String? =
        if (hit.isOutgoing) you
        else hit.senderAddress?.let { names.liveNameFor(it) ?: com.kachat.app.util.KaspaAddress.shortDisplay(it) }
    val title: String
    val sender: String?
    val route: String
    val avatar: @Composable () -> Unit
    when (val place = hit.place) {
        is com.kachat.app.services.MessagePlace.Chat -> {
            val contact = chats[place.address]?.contact ?: return
            val isOwn = contact.id.equals(myAddress, ignoreCase = true)
            title = if (isOwn) stringResource(R.string.your_address) else contact.displayName
            sender = if (hit.isOutgoing && !isOwn) you else null
            route = "chat/${contact.id}"
            avatar = {
                ContactAvatar(
                    imageUrl = contact.knsAvatarUrl,
                    backupPhotoBase64 = contact.backupPhotoBase64,
                    fallbackText = contact.avatarFallbackText,
                    size = 44.dp,
                    address = contact.id,
                )
            }
        }
        is com.kachat.app.services.MessagePlace.Bot -> {
            val entry = bots.firstOrNull { it.bot.address.equals(place.address, ignoreCase = true) } ?: return
            title = stringResource(entry.bot.nameRes)
            sender = if (hit.isOutgoing) you else null
            route = "chat/${place.address}"
            avatar = { BotAvatar(entry.bot, size = 44.dp) }
        }
        is com.kachat.app.services.MessagePlace.Group -> {
            val group = groups[place.id] ?: return
            title = group.name
            sender = member(memberNames)
            route = "group_chat/${group.groupId}"
            avatar = { GroupListAvatar(photoHex = group.photoHex, size = 44.dp) }
        }
        is com.kachat.app.services.MessagePlace.Room -> {
            if (place.name !in rooms) return
            title = "#${place.name}"
            sender = member(roomNames)
            route = PublicChatRoutes.room(place.name)
            avatar = {
                Box(
                    modifier = Modifier.size(44.dp).background(KaspaTeal.copy(alpha = 0.2f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("#", color = KaspaTeal, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    val colors = LocalAppColors.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onOpen(route) }
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            avatar()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title,
                        color = colors.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    val dayStamp = com.kachat.app.util.LocalChatDayStamp.current
                    val yesterdayLabel = stringResource(R.string.chat_day_yesterday)
                    Text(
                        remember(hit.dateMs, dayStamp, yesterdayLabel) { chatListDate(hit.dateMs, yesterdayLabel) },
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                }
                Text(
                    remember(sender, hit.snippet, KaspaTeal) { messageHitLine(sender, hit.snippet, KaspaTeal) },
                    color = colors.textSecondary,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = 72.dp, end = 16.dp),
            color = colors.divider,
            thickness = 0.5.dp,
        )
    }
}

/** A bot's avatar: its symbol on the tinted circle (iOS 709ab132 `BotAvatar`). */
@Composable
internal fun BotAvatar(bot: com.kachat.app.models.KaChatBot, size: androidx.compose.ui.unit.Dp = 50.dp) {
    Box(
        modifier = Modifier.size(size).background(KaspaTeal.copy(alpha = 0.2f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(bot.icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(size * 0.52f))
    }
}

/** A bot nobody has written to yet: its name and what it does (iOS 709ab132
 *  `BotIntroRow`), laid out as [ConversationRow]. */
@Composable
private fun BotIntroRow(bot: com.kachat.app.models.KaChatBot, isSilenced: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 19.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BotAvatar(bot)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(bot.nameRes),
                    color = LocalAppColors.current.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isSilenced) {
                    Spacer(Modifier.width(5.dp))
                    SilencedPill()
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(bot.summaryRes),
                color = LocalAppColors.current.textSecondary,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The chat list's date (iOS ConversationRow.formatDate): "h:mm a" today, "Yesterday", else
 *  "MMM d" ("MMM d, yyyy" another year). [timestampMs] is the message's time in milliseconds. */
internal fun chatListDate(timestampMs: Long, yesterdayLabel: String): String {
    val now = java.util.Calendar.getInstance()
    val then = java.util.Calendar.getInstance().apply { timeInMillis = timestampMs }
    val sameDay = now.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        now.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    if (sameDay) return java.text.SimpleDateFormat("h:mm a", java.util.Locale.US).format(then.time)
    val yesterday = (now.clone() as java.util.Calendar).apply { add(java.util.Calendar.DAY_OF_YEAR, -1) }
    if (yesterday.get(java.util.Calendar.YEAR) == then.get(java.util.Calendar.YEAR) &&
        yesterday.get(java.util.Calendar.DAY_OF_YEAR) == then.get(java.util.Calendar.DAY_OF_YEAR)
    ) return yesterdayLabel
    // with the year when it isn't this one (iOS 04cbe8d9 `chatDayLabel`)
    return com.kachat.app.util.ChatTimeFormat.chatDayLabel(timestampMs)
}

/**
 * Contact avatar — the single place the app's avatar resolution order lives, used everywhere a
 * contact is shown:
 *
 *   1. The photo you assigned to [address] in Contacts. Your own choice, so it wins over the
 *      avatar the address set for itself, as it does on the Contacts screen (iOS d1844582).
 *   2. [imageUrl] — the contact's KNS profile photo (a remote https URL), when they have one.
 *   3. [backupPhotoBase64] — the photo carried in the chat backup (e.g. one set on desktop).
 *   4. the person glyph.
 *
 * KaChat no longer reads the phone's Contacts (iOS 00767a4), so there is no Contacts-app photo.
 * The image goes through Coil (memory/disk caches, off-main-thread decode); one that fails to
 * load falls through to the backup photo rather than dead-ending on the glyph.
 *
 * On testnet identity is `.kachat`: for an [address] the first step is its `.kachat` avatar (from
 * its profile's social link, looked up on this device), never the KNS [imageUrl] - one change for
 * the chat list, chat header, groups, public chats, calls, chess and contacts (iOS e52357d
 * `KNSAvatarView`). Mainnet, or no [address]: [imageUrl] as before.
 */
@Composable
fun ContactAvatar(
    imageUrl: String?,
    fallbackText: String,
    size: Dp,
    modifier: Modifier = Modifier,
    // nothing behind it, as iOS: the person glyph's own tint sits on the page
    backgroundColor: Color = Color.Transparent,
    fontSize: TextUnit = 16.sp,
    backupPhotoBase64: String? = null,
    /** Whose avatar this is (a `kaspa:` / `kaspatest:` address): your Contacts photo for it, and the
     *  testnet `.kachat` rule. */
    address: String? = null,
    /** False leaves your Contacts photo out: [AddressBookAvatar] works it out itself, the editor's
     *  not-yet-saved choice included (iOS `includeBackupPhoto: false`). */
    includeAssignedPhoto: Boolean = true,
) {
    val book = if (includeAssignedPhoto) com.kachat.app.services.AddressBookManager.shared else null
    val photoVersion = book?.photoVersion ?: 0
    // Your Contacts photo: shown at once when already decoded, otherwise read and decoded off the
    // main thread (a file check and a JPEG decode per row on first sight hitched the list).
    val assignedPhotoState = remember(address, photoVersion, book) {
        mutableStateOf(book?.cachedPhoto(address)?.asImageBitmap())
    }
    LaunchedEffect(assignedPhotoState) {
        if (book == null || assignedPhotoState.value != null) return@LaunchedEffect
        assignedPhotoState.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { book.photo(address) }
            ?.asImageBitmap()
    }
    val assignedPhoto = assignedPhotoState.value
    val shownUrl = if (address != null && com.kachat.app.services.kachatnames.KachatNamesService.isEnabled) {
        kachatAvatarUrl(address)
    } else {
        imageUrl
    }
    val candidates = remember(shownUrl) {
        listOfNotNull(shownUrl?.takeIf { it.isNotBlank() })
    }
    // Cross-platform backup photo (base64 JPEG); the last fallback before the glyph. Decoded off
    // the main thread and kept app-wide, so opening a list decodes each photo once rather than
    // every visible row on the main thread every time the screen comes back.
    val backupBitmap by produceState(
        initialValue = backupPhotoBase64?.let { backupAvatarCache.get(it) },
        backupPhotoBase64
    ) {
        val base64 = backupPhotoBase64
        if (base64.isNullOrBlank()) { value = null; return@produceState }
        backupAvatarCache.get(base64)?.let { value = it; return@produceState }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { decodeBase64Avatar(base64) }
            ?.also { backupAvatarCache.put(base64, it) }
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(backgroundColor),
        contentAlignment = Alignment.Center
    ) {
        if (assignedPhoto != null) {
            Image(
                bitmap = assignedPhoto,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            AvatarImageChain(candidates, fallbackText, fontSize, backupBitmap)
        }
    }
}

/** True inside Posts: every author's avatar there is looked up as it scrolls into view and kept in
 *  the profile cache, not only your contacts' and opened profiles'. */
val LocalAvatarLooksUpAnyone = androidx.compose.runtime.staticCompositionLocalOf { false }

/**
 * [address]'s `.kachat` avatar - its profile's avatar link (the registry's cached identity) as the
 * platform shows it (the social image cache, looked up when missing or stale). Re-renders when
 * either answer lands. Null when it has none (iOS e52357d; mainnet too since d36fc42, where the
 * identity is profile-only).
 */
@Composable
fun kachatAvatarUrl(address: String): String? {
    val resolver = com.kachat.app.services.kachatnames.KachatSocialImageResolver.instance ?: return null
    // Your own, your contacts' and chats', opened profiles (iOS audit 2026-11-21 #17) and, in
    // Posts, every author on screen are looked up. Anyone else shows what this device already has
    // cached (an author seen in Posts, a profile opened before a restart) and asks no platform.
    val mayLookUp = LocalAvatarLooksUpAnyone.current || resolver.mayLookUp(address)
    // Both reads are per key (audit H6): this avatar redraws when ITS identity or link answer
    // lands, not on every answer for anyone on screen.
    val link = com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(address)?.profile?.avatar
    if (mayLookUp) LaunchedEffect(link) { resolver.refreshIfStale(link) }
    return resolver.observedProfile(link)?.avatar
}

/**
 * [address]'s `.kachat` profile banner and bio (first, second), each looked up from its profile's
 * social link on this device - every network, as profiles aren't registry data (iOS 3d6fb7c
 * `KachatLive.profileBanner` / `profileBio`). Re-renders when the identity or a lookup lands.
 */
@Composable
fun kachatProfileBannerAndBio(address: String): Pair<String?, String?> {
    if (address.isEmpty()) return null to null
    val resolver = com.kachat.app.services.kachatnames.KachatSocialImageResolver.instance ?: return null to null
    // Only a profile screen asks for the banner and bio: the person opened it, so its links may
    // be looked up from now on (iOS audit 2026-11-21 #17 `openedProfile`).
    LaunchedEffect(address) { resolver.noteProfileOpened(address) }
    if (!resolver.mayLookUp(address)) return null to null
    // per key, as kachatAvatarUrl (audit H6)
    val profile = com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(address)?.profile
    LaunchedEffect(profile?.banner, profile?.bio) {
        resolver.refreshIfStale(profile?.banner)
        resolver.refreshIfStale(profile?.bio)
    }
    return resolver.observedProfile(profile?.banner)?.banner to resolver.observedProfile(profile?.bio)?.bio
}

private val backupAvatarCache = android.util.LruCache<String, ImageBitmap>(64)

private fun decodeBase64Avatar(base64: String?): ImageBitmap? {
    if (base64.isNullOrBlank()) return null
    return try {
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        // Backup photos arrive in other devices' archives; the claimed size is not trusted.
        com.kachat.app.util.SafeBitmapDecode.decode(bytes, maxDimension = 512)?.asImageBitmap()
    } catch (e: Exception) {
        null
    }
}

/**
 * Renders [candidates] in order, dropping to the next on load failure; then the backup photo, then
 * the glyph. A plain AsyncImage over the glyph rather than SubcomposeAsyncImage: subcomposition per
 * avatar is what Coil advises against in scrolling lists, and every list in the app draws these.
 */
@Composable
private fun AvatarImageChain(candidates: List<String>, fallbackText: String, fontSize: TextUnit, backupBitmap: ImageBitmap? = null) {
    val store = com.kachat.app.services.ProfileImageStore
    // A picture that failed within the last minute isn't asked for again on every scroll (iOS
    // `downloadFailureCooldown`): the row starts past it.
    var failedCount by remember(candidates) {
        mutableIntStateOf(candidates.takeWhile { store.failedRecently(it) }.size)
    }
    val current = candidates.getOrNull(failedCount)
    // Every picture failed: tried again once the cooldown is over, while the row is still on
    // screen - it used to keep the glyph until the screen was opened again.
    if (current == null && candidates.isNotEmpty()) {
        LaunchedEffect(candidates, failedCount) {
            kotlinx.coroutines.delay(candidates.maxOf { store.cooldownLeftMs(it) }.coerceAtLeast(1_000L))
            failedCount = 0
        }
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    // A new request once User Info > Rescan Profile downloaded this picture again (iOS bc95d17).
    val model = rememberProfileImageModel(current)
    if (current == null) {
        if (backupBitmap != null) {
            Image(
                bitmap = backupBitmap,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
        } else {
            AvatarInitials(fallbackText, fontSize)
        }
        return
    }
    var loaded by remember(current) { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // The glyph shows while the image loads, as the loading slot did before.
        if (!loaded) AvatarInitials(fallbackText, fontSize)
        coil.compose.AsyncImage(
            model = model,
            contentDescription = null,
            imageLoader = com.kachat.app.services.LinkPreviewService.profileImageLoader(context),
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            onSuccess = { state ->
                loaded = true
                store.noteLoaded(current)
                // shown from this phone's copy: checked for a newer picture behind it when due
                if (state.result.dataSource != coil.decode.DataSource.NETWORK) store.revalidateIfDue(context, current)
            },
            onError = {
                store.noteFailure(current)
                failedCount++
            }
        )
    }
}

@Composable
private fun AvatarInitials(text: String, fontSize: TextUnit) {
    // 4.0 (matches iOS): no photo shows a person glyph, not initials - initials read like
    // random letters for KNS-less addresses and looked inconsistent next to real avatars.
    // iOS KNSAvatarView.fallbackAvatar: a filled person on the accent at 20%.
    Box(
        modifier = Modifier.fillMaxSize().background(KaspaTeal.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Filled.Person,
            contentDescription = null,
            tint = KaspaTeal,
            modifier = Modifier.fillMaxSize(0.5f)
        )
    }
}

// MARK: - Message Requests (NO_HANDSHAKE_MESSAGING.md, iOS f7ca401 / 74bd52c)

/** The chat list's Message Requests row: everyone who wrote first and hasn't been accepted. With
 *  nothing pending it reads "No new requests" and drops the count badge. */
@Composable
private fun MessageRequestsRow(count: Int, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            // iOS: 6 of its own plus the List's row insets - a little taller than a chat row.
            .padding(horizontal = 16.dp, vertical = 21.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(50.dp).clip(CircleShape).background(KaspaTeal),
            contentAlignment = Alignment.Center
        ) {
            Icon(com.kachat.app.ui.theme.IosSymbols.TrayAndArrowDownFill, contentDescription = null, tint = Color.Black, modifier = Modifier.size(27.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(R.string.m0461_message_gift_requests),
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
            Text(
                stringResource(if (count > 0) R.string.message_requests_row_sub else R.string.message_requests_none_new),
                fontSize = 15.sp,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (count > 0) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(KaspaTeal)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(count.toString(), color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(8.dp))
        com.kachat.app.ui.screens.IosDisclosureChevron()
    }
}

/**
 * Chats someone else started that you haven't accepted. Open one to read everything they sent,
 * then Accept or Reject from inside it. Their messages never notify you beyond the first "New
 * message request". iOS `MessageRequestsView` - a sheet with Done, here its own page.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.material.ExperimentalMaterialApi::class)
@Composable
fun MessageRequestsScreen(
    navController: NavController,
    chatViewModel: ChatViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
) {
    val requests by chatViewModel.messageRequests.collectAsState()
    val groupInvites by chatViewModel.pendingGroupInvites.collectAsState()
    val groupMemberNames by chatViewModel.groupMemberNamesByAddress.collectAsState()
    val latestReactionByContact by chatViewModel.latestReactionByContact.collectAsState()
    val chatFetchStates by chatViewModel.chatFetchStates.collectAsState()
    val myAddress by walletViewModel.address.collectAsState()
    val isRefreshing by chatViewModel.isRefreshingRequests.collectAsState()
    val pullRefreshState = rememberPullRefreshState(refreshing = isRefreshing, onRefresh = { chatViewModel.refreshRequests() })
    // A sheet on iOS, not a pushed page.
    IosSheetPage(grouped = false) {
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0),
                title = { Text(stringResource(R.string.m0461_message_gift_requests), color = colors.textPrimary, fontWeight = FontWeight.SemiBold) },
                actions = {
                    SheetBarButton(stringResource(R.string.done), onClick = { navController.popBackStack() }, modifier = Modifier.padding(end = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        // a pull asks again for everyone who could be here, with nobody here too (iOS e0b9b90f)
        Box(Modifier.fillMaxSize().padding(padding).pullRefresh(pullRefreshState)) {
        if (requests.isEmpty() && groupInvites.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // iOS "tray" at a 40 pt font: about 46 pt wide; Material's glyph fills 20 of its 24
                Icon(Icons.Outlined.Inbox, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.message_requests_empty), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            }
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (groupInvites.isNotEmpty()) {
                    item {
                        GroupInvitesSection(groupInvites, groupMemberNames) { invite ->
                            navController.navigate("group_invite/${android.net.Uri.encode(invite.id)}")
                        }
                    }
                }
                if (requests.isNotEmpty()) item {
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .clip(RoundedCornerShape(26.dp))
                            .background(colors.surface)
                    ) {
                        requests.forEachIndexed { index, convo ->
                            if (index > 0) {
                                HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 80.dp))
                            }
                            ConversationRow(convo, latestReactionByContact[convo.contact.id], myAddress, chatFetchStates[convo.contact.id]) {
                                navController.navigate("chat/${convo.contact.id}")
                            }
                        }
                    }
                }
            }
        }
            PullRefreshIndicator(
                refreshing = isRefreshing,
                state = pullRefreshState,
                modifier = Modifier.align(Alignment.TopCenter),
                backgroundColor = colors.surface,
                contentColor = MaterialTheme.colorScheme.primary,
            )
        }
    }
    }
}

/** The screens the + opens (iOS db9dc228 `CreateOpen`). */
private enum class ChatsNewPage { NEW_CHAT, NEW_GROUP, NEW_PUBLIC_CHAT, NEW_BOT }

/**
 * The screen picked from the bottom-right +, full height (iOS db9dc228 `createSheet`): New Chat or New
 * Group Chat ([CreateChatScreen], whose Cancel closes it), Add Public Chat, or Add Bot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatsNewSheet(
    page: ChatsNewPage,
    chatViewModel: ChatViewModel,
    broadcastViewModel: com.kachat.app.viewmodels.BroadcastViewModel,
    onDismiss: () -> Unit,
    onChatCreated: (String) -> Unit,
    onGroupCreated: (String) -> Unit,
    /** Add Public Chat's Open, or a room just created: it opens (iOS 824a30bb `onOpenRoom`). */
    onPublicRoomJoined: (String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    /** Closes the sheet and runs [then] once it has gone (iOS `closeCreateSheet(then:)`). */
    fun close(then: () -> Unit = {}) {
        scope.launch { sheetState.hide() }.invokeOnCompletion {
            onDismiss()
            then()
        }
    }

    com.kachat.app.ui.theme.IosSheetColors {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = onDismiss,
            sheetState = sheetState,
            containerColor = colors.background,
            // iOS's grabber is drawn over the sheet, not in a row above it.
            dragHandle = null,
        ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                Box {
                when (page) {
                    // Below the grabber, as iOS's navigation bar sits in a sheet.
                    ChatsNewPage.NEW_CHAT, ChatsNewPage.NEW_GROUP -> Box(Modifier.fillMaxHeight().padding(top = 10.dp)) {
                        CreateChatScreen(
                            onBack = { close() },
                            onCancel = { close() },
                            onChatCreated = { address -> close { onChatCreated(address) } },
                            onGroupCreated = { groupId -> close { onGroupCreated(groupId) } },
                            startInGroupMode = page == ChatsNewPage.NEW_GROUP,
                            chatViewModel = chatViewModel,
                        )
                    }
                    ChatsNewPage.NEW_PUBLIC_CHAT -> Box(Modifier.fillMaxHeight().padding(top = 10.dp)) {
                        // Add Public Chat (iOS 824a30bb): every room the indexer keeps with Join, Other
                        // Languages, and Create.
                        PublicRoomBrowserPage(
                            broadcastViewModel = broadcastViewModel,
                            onOpenRoom = { room -> close { onPublicRoomJoined(room) } },
                            onClose = { close() },
                        )
                    }
                    ChatsNewPage.NEW_BOT -> Box(Modifier.fillMaxHeight().padding(top = 10.dp)) {
                        AddBotPage(
                            chatViewModel = chatViewModel,
                            onOpenBot = { address -> close { onChatCreated(address) } },
                            onClose = { close() },
                        )
                    }
                }
                IosSheetGrabber(Modifier.align(Alignment.TopCenter))
                }
            }
        }
    }
}

/** An unread badge, read aloud as "3 unread" (iOS audit 2026-12-10-3 L11). */
@Composable
internal fun unreadLabel(count: Int): Modifier {
    val label = androidx.compose.ui.res.stringResource(R.string.s57_unread_n, count)
    return Modifier.clearAndSetSemantics { contentDescription = label }
}
