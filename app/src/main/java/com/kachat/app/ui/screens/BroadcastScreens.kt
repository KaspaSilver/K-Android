package com.kachat.app.ui.screens

import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Sensors
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import com.kachat.app.ui.components.messageHold
import com.kachat.app.ui.components.sendFlightField
import androidx.compose.ui.graphics.graphicsLayer
import com.kachat.app.ui.components.keepsReplySlideOff
import com.kachat.app.ui.components.rememberMessageHold
import com.kachat.app.ui.components.replyModeBackdrop
import androidx.compose.ui.semantics.contentDescription
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.iosGlass
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.NotificationsOff
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.kachat.app.R
import com.kachat.app.models.addressDisplayName
import com.kachat.app.models.FeaturedBroadcastChannels
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ChatTimeFormat
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.MessageReply
import com.kachat.app.util.TextLinkify
import com.kachat.app.util.VoiceMessage
import com.kachat.app.viewmodels.BroadcastViewModel
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Broadcast room share links (`kachat://broadcast/<channel>`,
 * `https://share.kdigitalfreedom.app/broadcast/<channel>`) land here — from an inbound system intent
 * (MainActivity) or from a tap on an in-app invite card ([openKaChatLink]). MainShell watches
 * [pendingChannel] and navigates; a room the user isn't in yet is joined only once they say so
 * (iOS 824a30bb: [PublicChatLinkRouter] and the Chats list's handoff ask first).
 */
object BroadcastDeepLink {
    private val _pendingChannel = MutableStateFlow<String?>(null)
    val pendingChannel: StateFlow<String?> = _pendingChannel.asStateFlow()

    /**
     * Gates an untrusted channel name through [com.kachat.app.services.publicchats.PublicChatLink.normalizeAndValidateChannel] (which is
     * [MessageProtocol.normalizeChannelName] + [MessageProtocol.isValidChannelName] plus the
     * route/rendering safety rules). Returns false — and does nothing at all — for a malformed or
     * hostile name, rather than joining it.
     */
    fun request(rawName: String): Boolean {
        val name = com.kachat.app.services.publicchats.PublicChatLink.normalizeAndValidateChannel(rawName) ?: return false
        // Nothing joins here (iOS 824a30bb): a link joins once asked before it lands, and a room
        // not in the list is asked about by the Chats list's handoff.
        _pendingChannel.value = name
        return true
    }

    fun consumePending() {
        _pendingChannel.value = null
    }

}
/**
 * One room, laid out like a chat in the Chats list: a # avatar, the room name, the newest message
 * with who sent it and when, a bell-off mark, and the unread badge. Mirrors iOS's PublicChatRow.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PublicChatRow(
    channelName: String,
    notifyOff: Boolean,
    preview: String?,
    emptyText: String,
    timeText: String?,
    unread: Int,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    /** Non-null in Select mode: whether this room is picked. */
    selected: Boolean? = null,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            // iOS: the row's 4 inside a List row's own insets, 88pt from one room to the next.
            .padding(horizontal = 16.dp, vertical = 19.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected != null) {
            Icon(
                imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (selected) KaspaTeal else LocalAppColors.current.textSecondary,
                modifier = Modifier.padding(end = 12.dp).size(24.dp)
            )
        }
        Box(
            modifier = Modifier.size(50.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.2f)),
            contentAlignment = Alignment.Center,
        ) {
            Text("#", color = KaspaTeal, fontWeight = FontWeight.Bold, fontSize = 24.sp, fontFamily = IosRoundedFontFamily)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    // bidi controls stripped (iOS audit 2026-11-21 #22 `PublicChatRoomSummary.displayName`)
                    "#${strippingRoomBidiControls(channelName)}",
                    color = colors.textPrimary,
                    // iOS .headline
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (notifyOff) {
                    // a gray "Silenced" pill, not a bell icon (iOS ef760cfa `SilencedPill`)
                    Spacer(Modifier.width(6.dp))
                    SilencedPill()
                }
                }
                if (timeText != null) Text(timeText, color = colors.textSecondary, fontSize = 12.sp)
            }
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    preview ?: emptyText,
                    color = colors.textSecondary,
                    // iOS .subheadline
                    fontSize = 15.sp,
                    fontStyle = if (preview == null) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread > 0) {
                    Spacer(Modifier.width(8.dp))
                    // iOS PublicChatRow's badge: the count in white caption2 bold on a teal
                    // capsule, 6 either side and 2 above and below, the number uncapped (only
                    // the tab badges say 99+).
                    Text(
                        unread.toString(),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .background(KaspaTeal, RoundedCornerShape(percent = 50))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

/** One line of a room's newest message: replies, voice notes and links read as what they are,
 *  never as their raw JSON or a tappable link (the same rules as the chat lists). */
internal fun publicRoomPreview(raw: String): String {
    // A reply reads as its own text (iOS `MessageReplyCodec.previewText`), then the rules below.
    val content = com.kachat.app.util.MessageReply.parseOrNull(raw)?.text ?: raw
    // a gift link opens the gift: never shown in a row (iOS bbb15042)
    com.kachat.app.util.MessageReply.giftPreview(content)?.let { return it }
    com.kachat.app.util.InlineMediaSniff.mimeType(content)?.let { mime ->
        return when {
            mime.startsWith("audio/") -> com.kachat.app.util.tr(R.string.audio_message)
            mime.startsWith("image/") -> com.kachat.app.util.tr(R.string.photo_2)
            mime.startsWith("video/") -> com.kachat.app.util.tr(R.string.video_emoji)
            else -> com.kachat.app.util.tr(R.string.file_emoji)
        }
    }
    // link-safe, and bidi controls stripped (iOS audit 2026-11-21 #22 `PublicChatRoomSummary.lastPreview`)
    return strippingRoomBidiControls(com.kachat.app.util.NextcloudShareSniff.linkSafePreview(content))
}

/** A clock time today, "Yesterday", or the month and day, the way the chat lists read it. */
internal fun publicRoomTime(ms: Long, yesterday: String): String {
    val now = System.currentTimeMillis()
    return when {
        // The clock the message time lines use (iOS SharedFormatting.chatTime, both places).
        com.kachat.app.util.ChatTimeFormat.isSameDay(ms, now) -> com.kachat.app.util.ChatTimeFormat.formatMessageTime(ms)
        com.kachat.app.util.ChatTimeFormat.isSameDay(ms, now - 24L * 60 * 60 * 1000) -> yesterday
        // with the year when it isn't this one (iOS 04cbe8d9 `chatDayLabel`)
        else -> com.kachat.app.util.ChatTimeFormat.chatDayLabel(ms, now)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun BroadcastChannelScreen(
    channelName: String,
    onBack: () -> Unit,
    navController: NavController,
    /** A KaPost profile (an @, or your own avatar's View Profile; anyone else's opens User Info,
     *  iOS 5d9bb760 `viewProfile`), wired by the navigation. */
    onOpenKaPostProfile: (String) -> Unit = {},
    broadcastViewModel: BroadcastViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
    settingsViewModel: com.kachat.app.viewmodels.SettingsViewModel = hiltViewModel()
) {
    // A room the indexer tracks (the curated ones, or one added on the indexer): history comes
    // from the public chat indexer. Any other room reaches only
    // whoever is in it at the time, which the info button in the header says (iOS 21c480d).
    val trackedRoomsVersion by com.kachat.app.services.IndexerTrackedRooms.changes.collectAsState()
    val isIndexedRoom = remember(channelName, trackedRoomsVersion) {
        com.kachat.app.models.FeaturedBroadcastChannels.isIndexerTracked(channelName)
    }
    var showOwnRoomExplainer by remember { mutableStateOf(false) }
    /** The bell in the top-right corner: this room's notifications, in the app's panel. */
    var showNotifySheet by remember { mutableStateOf(false) }
    val joinedRooms by broadcastViewModel.joinedChannels.collectAsState()
    val roomNotifyEnabled = joinedRooms.firstOrNull { it.channelName == channelName }?.notifyEnabled == true
    // The panel behind the bell (iOS 4b37172c, owner 2026-12-05; a half sheet before, iOS eff5c09):
    // what notifications do in this room, and the switch, Cancel last.
    if (showNotifySheet) {
        com.kachat.app.ui.components.PanelQuestion(
            question = com.kachat.app.ui.components.PanelMenu.Question(
                "#$channelName",
                if (roomNotifyEnabled) {
                    if (isIndexedRoom) stringResource(R.string.kpui_room_notified_closed)
                    else stringResource(R.string.kpui_room_notified_open)
                } else {
                    stringResource(R.string.kpui_room_not_notified)
                },
            ),
            choices = listOf(
                com.kachat.app.ui.components.FloatingActionItem(
                    if (roomNotifyEnabled) stringResource(R.string.kpui_turn_off_notifications) else stringResource(R.string.kpui_turn_on_notifications),
                    if (roomNotifyEnabled) Icons.Default.NotificationsOff else Icons.Default.Notifications,
                    hint = if (roomNotifyEnabled) {
                        stringResource(R.string.kpui_no_notification_room)
                    } else if (isIndexedRoom) {
                        stringResource(R.string.kpui_notifies_closed)
                    } else {
                        stringResource(R.string.kpui_notifies_open)
                    },
                    showsHint = true,
                ) {
                    broadcastViewModel.setNotifyEnabled(channelName, !roomNotifyEnabled)
                },
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
            ),
            onDone = { showNotifySheet = false },
        )
    }
    if (showOwnRoomExplainer) {
        ActionSheetContainer(
            title = stringResource(R.string.kpui_about_this_room),
            subtitle = null,
            onDismiss = { showOwnRoomExplainer = false },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.kpui_own_room_explainer_1),
                    color = LocalAppColors.current.textPrimary,
                    fontSize = 15.sp,
                )
                Text(
                    stringResource(R.string.kpui_own_room_explainer_2),
                    color = LocalAppColors.current.textPrimary,
                    fontSize = 15.sp,
                )
            }
        }
    }

    val showFeeEstimate by settingsViewModel.showFeeEstimate.collectAsState()
    // Each flow built once per room: built inside composition, every recomposition (a sheet, a
    // reaction landing) would restart its query.
    val messageWindowFlow = remember(channelName) { broadcastViewModel.getMessageWindow(channelName) }
    // Null until the store's first answer: drawn as nothing, so opening a room doesn't flash
    // "No messages yet" before its messages arrive.
    // The room's queries stop with the app in the background (audit 2026-11-25 R6).
    // Back from behind another tab within two minutes: the rows it showed, at once (iOS d089011f).
    val loadedWindow by messageWindowFlow
        .collectAsStateWhileStarted(initial = broadcastViewModel.cachedRoomWindow(channelName))
    val messageWindow = loadedWindow ?: com.kachat.app.repository.BroadcastRepository.RoomWindow(emptyList(), false)
    val messages = messageWindow.messages
    val loadingEarlierFlow = remember(channelName) { broadcastViewModel.isLoadingEarlier(channelName) }
    val isLoadingEarlier by loadingEarlierFlow.collectAsState(initial = false)
    // Reactions aggregated per message txId — same shape as GroupChatScreen's groupReactionsByTxId.
    val channelReactionsFlow = remember(channelName) { broadcastViewModel.getReactions(channelName) }
    val channelReactions by channelReactionsFlow.collectAsStateWhileStarted(initial = emptyList())
    // Translate from the long-press menu (iOS 03e5128) - collected once here, not per row. Kept as
    // State: each row reads only its own entry through roomEntry / roomHolds, so one message
    // turning translatable no longer recomposes every row on screen (audit 2026-11-27 Smoothness S5).
    val translationStatesState = broadcastViewModel.translations.collectAsState()
    val translationOriginalsState = broadcastViewModel.showingOriginal.collectAsState()
    val translatableKeysState = broadcastViewModel.translatable.collectAsState()
    LaunchedEffect(Unit) { broadcastViewModel.refreshTranslationLanguages() }
    // Reactions on a long voice note's hidden parts (sent by a client that shows parts one by one)
    // are shown on the note's bubble, keyed by its anchor (iOS 369794e `reactions(forChannel:)`).
    val anchorIdByPartId = messageWindow.anchorIdByPartId
    val reactionsByTxId = remember(channelReactions, anchorIdByPartId) {
        val byTarget = channelReactions.groupBy { it.targetTxId }
        val merged = byTarget.toMutableMap()
        for ((partId, anchorId) in anchorIdByPartId) {
            val partReactions = byTarget[partId]
            if (partReactions.isNullOrEmpty()) continue
            merged.remove(partId)
            val onAnchor = merged[anchorId].orEmpty().toMutableList()
            for (reaction in partReactions) {
                if (onAnchor.none { it.reactorAddress == reaction.reactorAddress }) onAnchor.add(reaction)
            }
            merged[anchorId] = onAnchor
        }
        merged
    }
    // Read per row through roomEntry (S5), not captured as a map by every row.
    val reactionsByTxIdState = rememberUpdatedState(reactionsByTxId)
    val quickReactionEmojis by settingsViewModel.quickReactionEmojis.collectAsState()
    val myAddress by walletViewModel.address.collectAsState()
    // Zero-balance funding gate — same behavior as the 1:1/group chat threads (confirmed 0 KAS
    // only, on-entry refresh + 10s re-poll while gated); see ZeroBalanceFundingUi.kt.
    val fundingGate = rememberZeroBalanceFundingGate()
    val sendState by broadcastViewModel.sendBroadcastState.collectAsState()
    val voiceRecordingState by broadcastViewModel.voiceRecordingState.collectAsState()
    // The composer's text, kept as the State itself and read only in the text field (inside
    // ComposerTextScope), in lambdas that run on a tap, and through messageTextIsEmpty - so a
    // keystroke recomposes just the field, not the composer around it (iOS 0977a5b).
    val messageTextState = broadcastViewModel.messageText.collectAsState()
    val messageTextIsEmpty by remember(messageTextState) { derivedStateOf { messageTextState.value.isEmpty() } }
    // What was typed in this room last time comes back, as in 1:1 chats (iOS 360e5d2).
    DisposableEffect(channelName) {
        broadcastViewModel.openDraft(channelName)
        onDispose { broadcastViewModel.closeDraft(channelName) }
    }
    val estimatedFee by broadcastViewModel.estimatedFeeSompi.collectAsState()
    val isEstimatingFee by broadcastViewModel.isEstimatingFee.collectAsState()
    val senderProfiles by broadcastViewModel.senderProfiles.collectAsState()
    val senderKnsNames by broadcastViewModel.senderKnsNames.collectAsState()
    val contactAliases by broadcastViewModel.contactAliases.collectAsState()
    val replyingTo by broadcastViewModel.replyingTo.collectAsState()
    // The newest edit per message (see MessageEdit), applied as each bubble is drawn - the
    // envelope itself is never a message row.
    val editsFlow = remember(channelName) { broadcastViewModel.getEdits(channelName) }
    val editsByTxIdState = editsFlow.collectAsStateWhileStarted(initial = emptyMap())
    // Edits that never left the phone, waiting for Retry: their messages read as before (iOS ee5ec98).
    val failedEditsState = broadcastViewModel.failedEdits.collectAsState()
    val editingMessage by broadcastViewModel.editingMessage.collectAsState()
    val kaspaExplorer by broadcastViewModel.kaspaExplorer.collectAsState()
    val networkFeeRate by broadcastViewModel.networkFeeRate.collectAsState()
    val feeRateOverride by broadcastViewModel.feeRateOverride.collectAsState()
    // A typed fee is refused above MessageFeeLimit.MAX_SOMPI and asked about above WARN_SOMPI,
    // as in chats and groups (iOS 7d3fc478, audit 2026-12-08 L1).
    var showFeeTooHigh by remember { mutableStateOf(false) }
    var pendingHighFeeSompi by remember { mutableStateOf<Long?>(null) }
    /** Your own message picked for Delete for Everyone, waiting for the confirmation (iOS
     *  2026-11-25 `deleteTarget`). */
    var deleteTarget by remember { mutableStateOf<com.kachat.app.models.BroadcastMessageEntity?>(null) }
    // The sender whose avatar was tapped. One sheet serves every row - the parent presents it
    // for whichever sender was tapped, rather than a menu attached to each avatar in the list.
    var senderSheetTarget by remember { mutableStateOf<RoomSenderSheetTarget?>(null) }
    // A report that couldn't go to a mail app.
    var unsentReport by remember { mutableStateOf(false) }
    val reportContext = LocalContext.current
    /** Reporting ([ContentReport], iOS 9e22075): the message's id, room, sender and text. */
    fun reportRoomMessage(messageId: String, senderAddress: String, text: String) {
        val report = ContentReport(
            buildString {
                appendLine("I want to report this public chat message.")
                appendLine()
                appendLine("Room: #$channelName")
                appendLine("Message: $messageId")
                appendLine("Sender: $senderAddress")
                appendLine("Text: ${text.take(500)}")
                appendLine()
                appendLine("What is wrong with it:")
                appendLine()
            }
        )
        unsentReport = !report.send(reportContext)
    }
    /** Send Kaspa from a member's menu: the send screen with their address filled in. */
    var sendTarget by remember { mutableStateOf<String?>(null) }
    // Same trick as 1:1 chat's fee pill — recover the mass implied by whatever's currently being
    // composed (text vs. voice) by dividing the live fee preview back out by the rate that
    // produced it, instead of duplicating estimatedFeeSompi's own calculation here.
    val effectiveRate = feeRateOverride?.toDouble() ?: networkFeeRate
    // The fee pill's Save, once it passed the cap: the typed fee as a rate on the text's mass;
    // null (or nothing to price it from) goes back to the network's rate.
    val applyRoomFeeOverride: (Long?) -> Unit = { desiredFeeSompi ->
        val currentFeeSompi = estimatedFee ?: 0L
        if (desiredFeeSompi != null && desiredFeeSompi > 0 && currentFeeSompi > 0 && effectiveRate > 0) {
            val impliedMass = currentFeeSompi / effectiveRate
            broadcastViewModel.setFeeRateOverride(kotlin.math.ceil(desiredFeeSompi / impliedMass).toLong())
        } else {
            broadcastViewModel.setFeeRateOverride(null)
        }
    }
    // The composer's speeds (owner, 2026-12-08, as in 1:1 chats and groups; iOS 7d3fc478): the Network Fee panel under
    // the composer, the keyboard's size, for a text's or a voice note's fee. One set per room: a swap starts over.
    val feeSpeeds = remember(channelName) { MessageFeeSpeeds() }
    /** Send with a speed while the text's fee was still being worked out: the text it was tapped with, sent once a
     *  current estimate is there (iOS 7612c310 `sendAfterEstimateText`, audit 2026-12-08-6 M2, as 1:1's). */
    var roomSendAfterEstimateText by remember(channelName) { mutableStateOf<String?>(null) }
    val roomCouldntReachNetwork = stringResource(R.string.covuibb_couldnt_reach)
    val textFeeTyped = feeRateOverride != null
    val feeSubject = if (voiceRecordingState.isActive) MessageFeeSpeeds.Subject.VOICE else MessageFeeSpeeds.Subject.TEXT
    /** Each subject's own fee at the network's rate: what its speeds multiply (a typed text fee divided back out,
     *  audit 2026-12-08-2 M1). */
    val feeBaseOf: (MessageFeeSpeeds.Subject) -> Long? = { subject ->
        estimatedFee?.let { fee ->
            feeRateOverride?.let { com.kachat.app.util.FeeSpeed.baseFromFee(fee, it.toDouble(), networkFeeRate) } ?: fee
        }.takeIf { subject != MessageFeeSpeeds.Subject.PHOTO }
    }
    /** The fee the pill and the panel show: at the speed, or the typed text fee. */
    val panelFeeSompi: Long? = when (feeSubject) {
        MessageFeeSpeeds.Subject.VOICE -> feeBaseOf(feeSubject)?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.voiceScale) }
        else -> if (textFeeTyped) estimatedFee else estimatedFee?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.textScale) }
    }
    val feePanelFocus = androidx.compose.ui.platform.LocalFocusManager.current
    /** The fee pill: the Network Fee panel takes the keyboard's place (iOS 7d3fc478 `openFeePanel`). */
    val openFeeEditor: (Long) -> Unit = {
        // The shown fee may lag the text by a pause (see TypingFeeGate): price the exact text now.
        broadcastViewModel.refreshFeePreview()
        feePanelFocus.clearFocus()
        feeSpeeds.open(feeSubject, feeRateOverride)
    }
    /** A typed text fee accepted: it replaces the speed only now (audit 2026-12-08-2 L2). */
    val applyTypedRoomFee: (Long) -> Unit = { typed ->
        applyRoomFeeOverride(typed)
        feeSpeeds.typedFeeAccepted()
    }
    /** A speed tapped: a typed text fee goes with it; past the limit it asks first (audit 2026-12-08 M4). */
    val applyFeeTier: (FeeTier) -> Unit = { picked ->
        feeSpeeds.tier = picked
        val base = feeBaseOf(feeSubject)
        if (feeSubject == MessageFeeSpeeds.Subject.TEXT && textFeeTyped) broadcastViewModel.setFeeRateOverride(null)
        feeSpeeds.askOrSet(feeSubject, picked.multiplier.toDouble(), base)
        if (feeSpeeds.pendingHigh == null) feeSpeeds.syncTier(feeSubject, typed = false)
    }
    /** The panel's Edit: a text's typed fee within the message fee's limits (audit 2026-12-08 L1); a voice note's whole
     *  fee spread over its parts as a scale, never under the network's or past Priority (M4). */
    val applyTypedPanelFee: (Long) -> Unit = { typed ->
        if (feeSubject == MessageFeeSpeeds.Subject.TEXT) {
            when {
                typed > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI -> showFeeTooHigh = true
                typed > com.kachat.app.util.MessageFeeLimit.WARN_SOMPI -> pendingHighFeeSompi = typed
                else -> applyTypedRoomFee(typed)
            }
        } else {
            val base = feeBaseOf(feeSubject)
            com.kachat.app.util.FeeSpeed.scaleFor(typed, base)?.let { feeSpeeds.askOrSet(feeSubject, it, base) }
            feeSpeeds.syncTier(feeSubject, typed = false)
        }
    }
    /** The composer's Send for its text: an edit, or a new message at the text's speed. */
    val sendRoomText: () -> Unit = send@{
        val messageText = messageTextState.value
        val sending = sendState.status == BroadcastViewModel.SendBroadcastStatus.SENDING
        if (sending || messageText.isBlank()) return@send
        // Editing: the composer's text replaces the message being edited - one edit broadcast, no new bubble.
        val editing = editingMessage
        if (editing != null) {
            broadcastViewModel.sendEdit(channelName, editing.id, messageText)
        } else {
            // a speed with no current estimate (one waiting for a pause in typing, or none): Send waits for it, so the
            // question below is asked about the real fee, as 1:1's (iOS 7612c310, audit 2026-12-08-6 M2)
            if (!textFeeTyped && com.kachat.app.util.FeeSpeed.isFaster(feeSpeeds.textScale) && (isEstimatingFee || estimatedFee == null)) {
                roomSendAfterEstimateText = messageText.trim()
                broadcastViewModel.refreshFeePreview()
                return@send
            }
            roomSendAfterEstimateText = null
            // a speed whose fee grew past 0.01 KAS with the text asks first, and the text stays; one already said yes to
            // isn't asked again (iOS 7d3fc478, audit 2026-12-08-2 M3, -3 M1)
            if (!textFeeTyped && feeSpeeds.askAtSend(estimatedFee?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.textScale) })) return@send
            // its bubble flies from the text field, never for an edit (iOS 7e0a520b)
            com.kachat.app.ui.components.SendFlight.expect()
            broadcastViewModel.sendBroadcast(channelName, messageText, feeScale = feeSpeeds.takeTextScale())
        }
        broadcastViewModel.setMessageText("")
        feeSpeeds.close()
    }
    // The Send that waited for a current estimate goes, only with the text it was tapped with and the speed still set;
    // else quietly not. No estimate coming says so (iOS 7612c310, audit 2026-12-08-6 M2). A change of a key starts this
    // over.
    LaunchedEffect(roomSendAfterEstimateText, isEstimatingFee, estimatedFee) {
        val tapped = roomSendAfterEstimateText ?: return@LaunchedEffect
        if (isEstimatingFee) return@LaunchedEffect
        val stillWanted = { messageTextState.value.trim() == tapped && com.kachat.app.util.FeeSpeed.isFaster(feeSpeeds.textScale) &&
            !textFeeTyped && editingMessage == null }
        if (estimatedFee == null) {
            // the forced re-price may not have started yet
            delay(1_500L)
            roomSendAfterEstimateText = null
            if (stillWanted()) IosToasts.error(roomCouldntReachNetwork)
            return@LaunchedEffect
        }
        roomSendAfterEstimateText = null
        if (stillWanted()) sendRoomText()
    }
    // a voice note started or ended: the text's and the note's speeds start over
    LaunchedEffect(voiceRecordingState.isActive) { feeSpeeds.voiceChanged() }
    val uriHandler = LocalUriHandler.current
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    // The latest settle at the newest message (iOS 01f71184 `settleAtBottom`, release audit T1):
    // asked for after the first scroll there; a jump, older messages loading or the header band
    // retire it.
    var bottomSettleRequest by remember(channelName) { mutableStateOf(0) }
    var bottomSettleActive by remember(channelName) { mutableStateOf(false) }
    // "Load earlier messages" is the list's first item while there is more: every message sits
    // one further down the list than its index in [messages].
    val listOffset = if (messageWindow.hasMore) 1 else 0
    val jumpToReply: (String) -> Unit = { rawTargetId ->
        // A reply to a hidden part of a long voice note goes to the note's one bubble (iOS 369794e).
        val targetId = messageWindow.anchorIdByPartId[rawTargetId] ?: rawTargetId
        val index = messages.indexOfFirst { it.id == targetId }
        if (index < 0) {
            // A room's toast: up for 3 s, as iOS PublicChatChannelView.showToast.
            IosToasts.show(com.kachat.app.util.tr(R.string.original_message_not_available), durationMs = IosToastDuration.LONG)
        } else {
            bottomSettleActive = false
            coroutineScope.launch {
                listState.animateScrollToItem(index + listOffset)
                highlightedMessageId = targetId
                delay(1200)
                if (highlightedMessageId == targetId) highlightedMessageId = null
            }
        }
    }

    val micContext = LocalContext.current
    // The mic records on chain (iOS PublicChatChannelView `startVoiceMessage` -> `recorder.start()`).
    // A Don't Allow just stops, as in groups: someone who has only now said no isn't told again (iOS 5d533a44
    // `VoiceNoteRecorder.start`).
    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) broadcastViewModel.startVoiceRecording(channelName)
    }
    // Access off: say so and how to turn it on, as groups do (iOS f5def5c8, audit 2026-12-05 M4).
    var deniedMediaAccess by remember { mutableStateOf<com.kachat.app.util.MediaAccess?>(null) }
    com.kachat.app.util.MediaAccessAlert(deniedMediaAccess) { deniedMediaAccess = null }
    val startVoiceMessage = {
        if (broadcastViewModel.voiceRecordingSupported) {
            if (ContextCompat.checkSelfPermission(micContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                broadcastViewModel.startVoiceRecording(channelName)
            } else {
                com.kachat.app.util.MediaAccess.MICROPHONE.request(micContext, recordAudioPermissionLauncher) { deniedMediaAccess = it }
            }
        }
    }

    // First fill JUMPS to the newest message instantly - rooms hold a long history,
    // and the old unconditional animateScrollToItem crawled the full history on every
    // open. After that, follow new arrivals only when the reader is already at the bottom, so
    // indexer backfill and live inserts never yank someone reading history (same policy as 1:1
    // chats). Keyed on the NEWEST message, not the count: each backfill page of OLDER history
    // grew the count and ran this again, so a filling room animated to the bottom once per page
    // (iOS 9c9e3e0).
    var hasPositionedAtLatest by remember(channelName) { mutableStateOf(false) }
    // Whether the list has been on screen before (iOS d089011f `listHasAppeared`): coming back
    // from another tab (a profile opened from here) keeps the reader where they were (the list
    // state is saved with the room), and only someone who was at the newest message is taken to
    // the newest again. Saved with the room, as the list's own position is.
    var listHasAppeared by androidx.compose.runtime.saveable.rememberSaveable(channelName) { mutableStateOf(false) }
    var wasAtBottomWhenHidden by androidx.compose.runtime.saveable.rememberSaveable(channelName) { mutableStateOf(true) }
    // Older messages land above the one the reader was at the top of: put them back on it
    // (iOS `keepInPlaceAfterOlderLoad`), rather than at the start of the new batch. Declared here:
    // the scroll to the newest below stands aside while it is set.
    var keepInPlaceId by remember(channelName) { mutableStateOf<String?>(null) }
    // A message the Chats search found is being brought in: the rows above it don't pull the reader back down.
    var goingToFound by remember(channelName) { mutableStateOf(false) }
    // Someone's message that just came grows in as the list rises to it (iOS fb6829bf `ChatArrivals`).
    val arrivals = remember(channelName) { com.kachat.app.ui.components.ChatArrivals() }
    arrivals.see(messages.takeLast(12).map { it.id to (myAddress == null || it.senderAddress != myAddress) })
    val roomView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(channelName, messages.lastOrNull()?.id) {
        if (messages.isEmpty()) return@LaunchedEffect
        if (!hasPositionedAtLatest) {
            if (!listHasAppeared || wasAtBottomWhenHidden) {
                listState.scrollToItem(messages.size - 1 + listOffset)
                bottomSettleActive = true
                bottomSettleRequest++
            }
            hasPositionedAtLatest = true
            listHasAppeared = true
        } else {
            // Earlier messages are loading: a new one arriving meanwhile doesn't pull the reader
            // down (iOS PublicChatChannelView's `guard keepInPlaceAfterOlderLoad == nil`).
            if (keepInPlaceId != null) return@LaunchedEffect
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            // Someone reading further up stays where they are; your own message still brings
            // you down to it (iOS e5a9b11).
            val mine = myAddress != null && messages.last().senderAddress == myAddress
            val lastRow = messages.size - 1 + listOffset
            if (mine && com.kachat.app.models.MessageEntity.isProvisionalId(messages.last().id)) {
                // just sent: its bubble flies in and the list goes with it; the plain scroll when it
                // can't (iOS 7e0a520b `SendFlight.land`)
                com.kachat.app.ui.components.SendFlight.land(listState) { listState.animateScrollToItem(lastRow) }
            } else if (mine && com.kachat.app.ui.components.SendFlight.hasJustFlown(messages.last().blockTimestamp)) {
                // only its id changed, as it went out (iOS 7e0a520b)
            } else if (!mine && arrivals.hasNew && lastVisible >= messages.size - 3 + listOffset && !listState.isScrollInProgress) {
                // someone's, just come: it grows in as the list rises to it (iOS fb6829bf `arrive`)
                com.kachat.app.ui.components.SendFlight.arrive(listState, roomView) { listState.animateScrollToItem(lastRow) }
            } else if (mine || (lastVisible >= messages.size - 3 + listOffset && !listState.isScrollInProgress)) {
                listState.animateScrollToItem(lastRow)
            }
        }
    }
    // History paging in above a freshly opened room: someone at the bottom stays there instead
    // of being left in the history (iOS 33095ac). Keyed on the OLDEST message, so only a page of
    // older history runs it; the newest message showing is what "at the bottom" means.
    LaunchedEffect(channelName, messages.firstOrNull()?.id) {
        if (messages.isEmpty() || !hasPositionedAtLatest || keepInPlaceId != null || goingToFound) return@LaunchedEffect
        // just sent: its flight moves the list (iOS 7e0a520b)
        val newest = messages.last()
        if (myAddress != null && newest.senderAddress == myAddress &&
            com.kachat.app.models.MessageEntity.isProvisionalId(newest.id)
        ) return@LaunchedEffect
        val lastVisibleKey = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.key
        if (lastVisibleKey == messages.last().id && !listState.isScrollInProgress) {
            listState.scrollToItem(messages.size - 1 + listOffset)
            bottomSettleActive = true
            bottomSettleRequest++
        }
    }
    // A message the Chats search found (iOS 0cfb9cd4, 03fbc59c `goToFoundMessage`): once the room has laid out, straight to
    // it, however old, from what this phone holds, highlighted - also when this room is already open.
    val foundMessages by rememberUpdatedState(messages)
    val foundListOffset by rememberUpdatedState(listOffset)
    val foundAnchorIds by rememberUpdatedState(messageWindow.anchorIdByPartId)
    val goToMessage: suspend (String, Boolean) -> Unit = goTo@{ foundId, isMention ->
        if (!com.kachat.app.services.MessageJumpRoute.wait(3_000) { hasPositionedAtLatest }) return@goTo
        fun foundIndex(): Int = (foundAnchorIds[foundId] ?: foundId).let { id -> foundMessages.indexOfFirst { it.id == id } }
        goingToFound = true
        bottomSettleActive = false
        try {
            if (foundIndex() < 0) {
                val held = broadcastViewModel.showHeldMessage(channelName, foundId)
                // a mention's own push may have come before the message did
                com.kachat.app.services.MessageJumpRoute.wait(if (isMention) 4_000 else if (held) 3_000 else 0) { foundIndex() >= 0 }
                // the longer list lands before a row of it is asked for
                delay(150)
            }
            val index = foundIndex()
            if (index < 0) {
                // a mention that never comes leaves the room as it opened
                if (!isMention) IosToasts.show(com.kachat.app.util.tr(R.string.original_message_not_available), durationMs = IosToastDuration.LONG)
                return@goTo
            }
            bottomSettleActive = false
            val shownId = foundMessages[index].id
            listState.scrollToItem(index + foundListOffset)
            highlightedMessageId = shownId
            delay(1200)
            if (highlightedMessageId == shownId) highlightedMessageId = null
        } finally {
            goingToFound = false
        }
    }
    LaunchedEffect(channelName) {
        com.kachat.app.services.MessageJumpRoute.pending.collect { waiting ->
            if (waiting == null) return@collect
            val foundId = com.kachat.app.services.MessageJumpRoute.take {
                it is com.kachat.app.services.MessagePlace.Room &&
                    com.kachat.app.util.MessageProtocol.normalizeChannelName(it.name) ==
                    com.kachat.app.util.MessageProtocol.normalizeChannelName(channelName)
            } ?: return@collect
            goToMessage(foundId, false)
        }
    }
    // A mention of you tapped in Profile's bell (iOS d089011f `takeJumpRoute`), also when this room is already open: to that
    // message, from this phone's own copy or once it's in when it isn't in the loaded window (iOS 38e3570e `goToMention`).
    LaunchedEffect(channelName) {
        PublicChatJumpRoute.pending.collect { waiting ->
            if (waiting == null) return@collect
            val jump = PublicChatJumpRoute.take(channelName) ?: return@collect
            goToMessage(jump.txId, true)
        }
    }

    // Tapping into the composer scrolls to the newest message rather than letting the keyboard
    // rise over wherever you happened to be reading. You opened the composer to reply to the
    // room as it stands now.
    var composerFocused by remember { mutableStateOf(false) }
    /** The message reply mode shows over the blurred room (iOS 0cfb9cd4 `replyMode`). */
    val activeReply = replyingTo?.takeIf { editingMessage == null }
    val replyField = remember { androidx.compose.ui.focus.FocusRequester() }
    com.kachat.app.ui.components.ReplyModeKeyboard(activeReply?.id, replyField)
    val replyBackDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val replyFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // The X, a tap on the blurred room, or Back: the reply ends and the keyboard goes (iOS 0cfb9cd4 `closeReply`).
    val closeReply: () -> Unit = {
        broadcastViewModel.cancelReply()
        replyFocusManager.clearFocus()
    }
    // The composer's text with its caret, as the field last reported it: the @token being typed
    // is the run before the caret (iOS ComposerTextView `mentionTokenRange`). Text set from
    // elsewhere (a draft, a cleared field) puts the caret at its end.
    var composerField by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue()) }
    /** The @token being typed (null: none), for the mention suggestions (iOS 2026-11-24). */
    var mentionQuery by remember { mutableStateOf<String?>(null) }
    // Text set from elsewhere (sent, cleared, an edit started) ends the @token being typed.
    LaunchedEffect(messageTextState) {
        snapshotFlow { messageTextState.value }.collect { if (it != composerField.text) mentionQuery = null }
    }
    /** Someone found by looking the typed username up, who may be in no message or contact here. */
    var lookedUpMention by remember { mutableStateOf<com.kachat.app.ui.components.MentionCandidate?>(null) }
    val mentionContext = LocalContext.current
    val roomContactAddresses by broadcastViewModel.contactAddresses.collectAsState()
    /** People to @ in this room: anyone whose username was looked up, everyone who has written
     *  here (newest first), then your contacts - only people with a username (owner, 2026-11-24),
     *  never you, each considered once, 50 at most (iOS `roomMentionCandidates`, 157790b0). */
    fun roomMentionCandidates(query: String): List<com.kachat.app.ui.components.MentionCandidate> {
        val me = myAddress?.lowercase()
        val typed = com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(query)
        val seen = HashSet<String>()
        val out = ArrayList<com.kachat.app.ui.components.MentionCandidate>()
        fun consider(address: String, knownHandle: String? = null) {
            val key = address.lowercase()
            // each person once, named or not (their name is looked up as they're considered)
            if (key == me || !seen.add(key)) return
            val handle = knownHandle ?: com.kachat.app.util.UsernameMention.handle(address) ?: return
            if (typed.isEmpty() || com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(handle).startsWith(typed)) {
                out += com.kachat.app.ui.components.MentionCandidate(address, handle)
            }
        }
        lookedUpMention?.let { consider(it.address, it.handle) }
        // everyone who has written in this room (newest first), then your contacts; stopping at 50 rather than walking
        // the whole room on every keystroke (iOS 1c54aa68 `roomMentionSenders`, audit 2026-12-10-2 L13)
        for (message in messages.asReversed()) {
            if (out.size >= 50) break
            consider(message.senderAddress)
        }
        for (address in roomContactAddresses) {
            if (out.size >= 50) break
            consider(address)
        }
        return out.take(50)
    }
    // Anyone with a username, not only people seen here: look the typed name up (2+ letters).
    LaunchedEffect(mentionQuery) {
        lookedUpMention = null
        val query = mentionQuery ?: return@LaunchedEffect
        val typed = com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(query)
        if (typed.length < 2 || !com.kachat.app.services.kachatnames.KachatNames.Codec.isValid(typed)) return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        lookedUpMention = com.kachat.app.ui.components.UsernameMentionLookup.lookUp(mentionContext, typed)
    }
    LaunchedEffect(composerFocused) {
        if (composerFocused && messages.isNotEmpty()) {
            // a reply to something further up leaves the list where it is (iOS 0cfb9cd4)
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            if (activeReply != null && lastVisible < messages.size - 2 + listOffset) return@LaunchedEffect
            // The keyboard is still animating up and the list has not been resized yet, so
            // scrolling immediately lands short of the bottom.
            kotlinx.coroutines.delay(120)
            listState.animateScrollToItem(messages.size - 1 + listOffset)
        }
    }

    // The first scroll to the newest runs while the lazy rows are still being measured (photos,
    // link previews), so a room opened for the first time landed a few messages short of it
    // (iOS 01f71184 `settleAtBottom`, release audit T1). A few more unanimated scrolls in the
    // next second finish the job, unless something else has taken the scroll meanwhile: a jump,
    // older messages loading, the composer or the reader's finger. One second is short enough
    // not to fight a reader scrolling up.
    val settleTargetIndex by rememberUpdatedState(if (messages.isEmpty()) -1 else messages.size - 1 + listOffset)
    LaunchedEffect(bottomSettleRequest) {
        if (bottomSettleRequest == 0) return@LaunchedEffect
        var elapsed = 0L
        for (at in longArrayOf(250L, 600L, 1_100L)) {
            delay(at - elapsed)
            elapsed = at
            if (!bottomSettleActive || keepInPlaceId != null || goingToFound ||
                highlightedMessageId != null || composerFocused || listState.isScrollInProgress ||
                settleTargetIndex < 0
            ) continue
            listState.scrollToItem(settleTargetIndex)
        }
    }
    // A reader's own scroll retires the settle passes at once, not only while the finger is down:
    // a pass after the drag pulled a reader flicking up in the first second back down (iOS
    // b2d6775c `OnUserScroll`). Only a drag starts this; the settle's own scrollToItem doesn't.
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is androidx.compose.foundation.interaction.DragInteraction.Start) {
                bottomSettleActive = false
            }
        }
    }

    // Put back on the anchor once the widened window's first answer is in, then cleared whether
    // or not that window added an earlier message: a stale anchor would jump the list on some
    // later change (iOS clears it on the first change after the load). Keyed on the load ending
    // too, since a window that came back the same as before is not a new value.
    LaunchedEffect(loadedWindow, isLoadingEarlier) {
        val anchor = keepInPlaceId ?: return@LaunchedEffect
        // Still the old window on screen; the view model's flag is the up-to-date one.
        if (broadcastViewModel.isLoadingEarlierNow(channelName)) return@LaunchedEffect
        val index = messages.indexOfFirst { it.id == anchor }
        if (index > 0) listState.scrollToItem(index + listOffset)
        keepInPlaceId = null
    }

    // Only show the "jump to latest" button once the last message isn't even partially
    // visible — a real, deliberate scroll away from the bottom to read history — not just a
    // transient viewport shrink. Tolerates a 1-item gap for the same reason as 1:1 chat's
    // equivalent check (see MessageBubble's screen in Screens.kt).
    // The newest list size as state: a plain `messages` read here would stay the first (empty)
    // window forever, and the button would never show.
    val latestLastIndex by rememberUpdatedState(messages.lastIndex + listOffset)
    val showScrollToBottom by remember {
        derivedStateOf {
            val lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            lastVisibleIndex != null && lastVisibleIndex < latestLastIndex - 1
        }
    }
    // Whether the reader is at the newest message, kept as they scroll (iOS d089011f reads it as
    // the room disappears; a write while leaving would come after the room's state is saved).
    // Only once this visit has placed the list, so the empty first frames don't count.
    LaunchedEffect(channelName) {
        snapshotFlow { if (hasPositionedAtLatest) !showScrollToBottom else null }
            .collect { atBottom -> if (atBottom != null) wasAtBottomWhenHidden = atBottom }
    }

    // Fee preview needs real UTXOs/fee-rate data, not just whatever was last fetched (which
    // could be empty/stale) — refresh once on entry, matching how 1:1 chats always have this
    // available rather than gating it behind a separate "payment mode" (broadcasts have none).
    LaunchedEffect(Unit) {
        broadcastViewModel.refreshUtxos()
    }

    // Live messages appear while this screen is open even if this channel isn't marked
    // always-listen — bounded to exactly as long as this composable is on screen. Every room
    // additionally backfills from its broadcast indexer (once + every 8s) so history sent while
    // the app was closed shows up too.
    DisposableEffect(channelName) {
        // Open (iOS `acquire`): its first indexer read removes what the indexer no longer has on
        // one miss, and a trim waiting since it was last hidden is called off (iOS d089011f).
        broadcastViewModel.acquireRoom(channelName)
        broadcastViewModel.keepRoomWindow(channelName)
        broadcastViewModel.startLiveViewing(channelName)
        broadcastViewModel.startIndexerBackfill(channelName)
        // Opening a room is reading it. Marked again on the way out, so what arrived while it
        // was open does not come back as unread on the list behind it.
        broadcastViewModel.markRoomRead(channelName)
        onDispose {
            broadcastViewModel.markRoomRead(channelName)
            broadcastViewModel.stopLiveViewing()
            broadcastViewModel.stopIndexerBackfill()
            // Leaving the room mid-recording: nothing is sent, the file goes, and the audio is
            // given back (iOS b78fdb0).
            broadcastViewModel.cancelVoiceRecordingOnLeave()
            // "Load earlier messages" starts over next time (iOS f954738): every room ever
            // opened doesn't keep its widened window all session. Two minutes from now, so a
            // room only hidden behind another tab comes back as it was (iOS d089011f).
            broadcastViewModel.resetRoomWindow(channelName)
            broadcastViewModel.releaseRoom(channelName)
        }
    }
    // Voice-note playback is owned per bubble; the room going away is what ends it.
    DisposableEffect(Unit) { onDispose { VoicePlayback.stopAllAfterChildrenDispose() } }

    LaunchedEffect(myAddress) {
        myAddress?.let { broadcastViewModel.ensureSenderProfileFetched(it) }
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            // iOS 26's room header (PublicChatChannelView): no bar of its own - Back and the
            // connection dot each on a glass disc leading, the bell on glass trailing, and the
            // room's "#" circle over a "#name >" capsule in the middle, all floating over the
            // messages, which scroll on underneath and fade out under the status bar. The list
            // takes this header's height as its top content padding, not as a clip.
            val headerTapBand = remember { ChatHeaderTapBandState() }
            val headerBackground = LocalAppColors.current.background
            // the header, then the slim funding banner under it (iOS 4b37172c)
            Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to headerBackground.copy(alpha = 0.95f),
                            0.55f to headerBackground.copy(alpha = 0.7f),
                            1f to Color.Transparent,
                        )
                    )
                    // Icon and name open Room Info - and so does the 24dp either side of them;
                    // the space further out jumps to the very first message (iOS 1d5a555). The
                    // back button, the connection dot and the bell keep their own taps.
                    .chatHeaderTapBand(
                        headerTapBand,
                        onChip = { navController.navigate(PublicChatRoutes.roomInfo(channelName)) },
                        onBand = {
                            bottomSettleActive = false
                            coroutineScope.launch { listState.scrollToItem(0) }
                        },
                    )
            ) {
                // The chat thread's bar (ChatNavBar): Back on the left, the room's connection dot
                // far right after the bell, like every KaPosts screen (iOS KaPosts 865c9ab).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // while a reply is written only its X, in the bell's place, ends it (iOS 0cfb9cd4)
                    if (activeReply == null) SheetBarBackButton(onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    if (activeReply != null) com.kachat.app.ui.components.ReplyCloseButton(closeReply)
                    // A room you made yourself: what "public" does and does not mean here. Rooms
                    // the indexer tracks keep their history there, so they need no such warning
                    // (iOS ac34790, 21c480d). iOS 26 puts neighbouring trailing items - the
                    // bell and the connection dot - on one piece of glass.
                    else ToolbarGlassGroup {
                        if (!isIndexedRoom) {
                            ToolbarIconButton(Icons.Outlined.Info, stringResource(R.string.kpui_about_this_room), onClick = { showOwnRoomExplainer = true })
                        }
                        // This room's notifications, one tap away - the same switch the Public
                        // Chats list offers in its room menu (iOS eff5c09).
                        ToolbarIconButton(
                            if (roomNotifyEnabled) Icons.Default.Notifications else Icons.Default.NotificationsOff,
                            if (roomNotifyEnabled) stringResource(R.string.kpui_notifications_on) else stringResource(R.string.kpui_notifications_off),
                            onClick = { showNotifySheet = true },
                        )
                        // No connection dot (iOS 518fdc8c: only on Settings and its dock icon).
                    }
                }
                // iOS PublicChatRoomTitleChip: the 1:1/group header chip measure for measure, the
                // 60 circle carrying the room glyph (accent at 20%, "number" 24 semibold) where
                // they carry a photo. The title itself is the way in to everything about the room.
                ChatHeaderChipLayout(
                    // bidi controls stripped, as in the Chats list (iOS audit 2026-11-21 #22)
                    name = "#${strippingRoomBidiControls(channelName)}",
                    onClick = { navController.navigate(PublicChatRoutes.roomInfo(channelName)) },
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .chatHeaderChip(headerTapBand)
                        .statusBarsPadding(),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(CHAT_HEADER_CHIP_AVATAR)
                            .clip(CircleShape)
                            .background(LocalAppColors.current.background)
                            .background(KaspaTeal.copy(alpha = 0.2f)),
                    ) {
                        Text("#", color = KaspaTeal, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            // Nothing on the Chatting Address: the banner under the header, as in 1:1 (owner,
            // 2026-12-05); it stays while its Buy flow is open (iOS 4b37172c)
            androidx.compose.animation.AnimatedVisibility(
                visible = fundingGate.active || com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence.isOpen,
                enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(250)) { -it } +
                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(250)),
                exit = androidx.compose.animation.slideOutVertically(androidx.compose.animation.core.tween(250)) { -it } +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250)),
            ) {
                ChatFundingBanner()
            }
            }
        },
        bottomBar = {
            // iOS: the compose bar floats over the list as a bottom safe-area inset - the
            // messages run on underneath it - with the zero-balance card right above it (padded
            // 16 either side, 4 below), never over the room. Only the composer under the card
            // dims and goes inert (Modifier.zeroBalanceComposerGate in ZeroBalanceFundingUi.kt).
            //
            // With the dock showing, the messages run on under it too and the composer rests just
            // above it (LocalDockInset, which already holds the system bar under the dock); with
            // the keyboard up the dock is behind it, the inset is 0 and the composer sits on the
            // keyboard as before.
            //
            // One fixed modifier chain: the bottom padding and imePadding() never come or go.
            // Swapping navigationBarsPadding() in and out ahead of imePadding() when the keyboard
            // opened froze the app (an endless consumed-insets loop - an ANR seen while typing in
            // a room). The navigation bar needs nothing of its own: without the keyboard the dock
            // inset already holds it, and with the keyboard up the IME inset covers it.
            val composerBackground = LocalAppColors.current.background
            val dockInset = LocalDockInset.current
            Column(
                modifier = Modifier
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to composerBackground.copy(alpha = 0.85f),
                        )
                    )
                    // the dock less the keyboard, worked out in layout (audit 2026-11-27 S8)
                    .threadDockPadding(dockInset)
                    .imePadding()
                    .padding(bottom = 2.dp)
            ) {
            // the funding card over the composer is the slim banner under the header now (iOS 4b37172c)
            // iOS composeBar: VStack(spacing: 8), padded 16 by 8.
            Column(
                modifier = Modifier
                    .zeroBalanceComposerGate(fundingGate.active)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Typing "@" suggests usernames (iOS MentionSuggestionList, 2026-11-24); a pick
                // replaces the token being typed with "@name ".
                if (com.kachat.app.util.MentionsFeature.ENABLED) mentionQuery?.let { query ->
                    com.kachat.app.ui.components.MentionSuggestionList(
                        source = { roomMentionCandidates(query) },
                        onPick = { candidate ->
                            val field = composerField
                            val text = messageTextState.value
                            val cursor = if (field.text == text) field.selection.end.coerceIn(0, text.length) else text.length
                            val start = com.kachat.app.util.UsernameMention.composerTokenStart(text, cursor)
                            val insert = "@${candidate.handle} "
                            val updated = if (start != null) text.replaceRange(start, cursor, insert)
                            else text.substring(0, cursor) + insert + text.substring(cursor)
                            val caret = (start ?: cursor) + insert.length
                            composerField = androidx.compose.ui.text.input.TextFieldValue(updated, androidx.compose.ui.text.TextRange(caret))
                            broadcastViewModel.setMessageText(updated)
                            mentionQuery = null
                        },
                    )
                }
                // A failed send, edit or voice note says so in a toast (iOS showToast), not a
                // line above the composer.
                // An edit in progress (a reply shows over the room instead, iOS 0cfb9cd4; the two are
                // mutually exclusive; iOS editBanner: caption lines on secondarySystemBackground
                // in a 12-rounded box padded 12 by 8, inset a further 16 and 8 below the top).
                editingMessage?.let { editing ->
                    RoomComposerBanner(
                        icon = Icons.Default.Edit,
                        title = stringResource(R.string.editing_message),
                        // iOS editBanner: previewText of the current text.
                        preview = BroadcastViewModel.replyPreviewText(
                            editsByTxIdState.value[editing.id]?.text
                                ?: com.kachat.app.util.MessageEdit.unwrappedText(editing.content)
                        ),
                        cancelDescription = stringResource(R.string.cancel_editing),
                        onCancel = {
                            broadcastViewModel.cancelEditing()
                            broadcastViewModel.setMessageText("")
                            broadcastViewModel.bringBackTextBeforeEdit(channelName)
                        },
                    )
                }
                if (voiceRecordingState.isActive) {
                    val status = voiceRecordingState.status
                    val encoding = status == ChatViewModel.VoiceRecordingStatus.ENCODING
                    val recording = status == ChatViewModel.VoiceRecordingStatus.RECORDING
                    val ready = status == ChatViewModel.VoiceRecordingStatus.READY
                    // a voice note's fee always shows, at its speed; ready, a tap opens the Network Fee panel (owner,
                    // 2026-12-08, iOS 7d3fc478)
                    if (panelFeeSompi != null) {
                        ComposerFeePill(
                            feeSompi = panelFeeSompi,
                            estimating = false,
                            onTap = { openFeeEditor(it) },
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                            adjustable = ready,
                        )
                    }
                    // iOS 1b15521 recordingBar, laid out as KaChat's 1:1 recording bar: a ring
                    // filling toward the limit, the time against it ("Recording... 00:10 / 02:50"),
                    // the trash at the end, all on the field's glass; "Encoding…" while the note
                    // becomes its parts; the send glyph on its own 36 glass square, 12 apart.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 38.dp)
                                .iosGlass(cornerRadius = 20.dp)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (ready) {
                                // "Audio ready" with play / pause, as 1:1 and groups (iOS 5d533a44)
                                Icon(
                                    if (voiceRecordingState.previewPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                                    contentDescription = stringResource(if (voiceRecordingState.previewPlaying) R.string.kpui_pause else R.string.kpui_play),
                                    tint = KaspaTeal,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clickable { broadcastViewModel.toggleVoicePreview() },
                                )
                                // "00:12" for a ready note, "00:04/00:12" while its preview plays (iOS `previewLabel`)
                                val label = if (voiceRecordingState.previewPlaying) {
                                    "${voiceNoteClock(voiceRecordingState.previewPositionMs)}/${voiceNoteClock(voiceRecordingState.previewDurationMs)}"
                                } else {
                                    voiceNoteClock(voiceRecordingState.previewDurationMs)
                                }
                                Text(
                                    text = "${stringResource(R.string.audio_ready)} • $label",
                                    color = LocalAppColors.current.textPrimary,
                                    fontSize = 17.sp,
                                    maxLines = 1,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            } else if (encoding) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = LocalAppColors.current.textSecondary,
                                )
                                Text(
                                    text = stringResource(R.string.pc_room_voice_encoding),
                                    color = LocalAppColors.current.textPrimary,
                                    fontSize = 17.sp,
                                    maxLines = 1,
                                )
                            } else {
                                RoomRecordingRing(
                                    fraction = if (voiceRecordingState.maxMs > 0) {
                                        voiceRecordingState.elapsedMs.toFloat() / maxOf(1_000L, voiceRecordingState.maxMs)
                                    } else 0f,
                                )
                                Text(
                                    // after a call took the microphone: stopped where it got to, still there to stop
                                    // and send (iOS f5def5c8, audit 2026-12-05 L11)
                                    text = "${stringResource(if (voiceRecordingState.interrupted) R.string.pc_rooms54_recording_stopped else R.string.pc_room_voice_recording)} " +
                                        "${formatRecordingTime(voiceRecordingState.elapsedMs)} / ${formatRecordingTime(voiceRecordingState.maxMs)}",
                                    color = LocalAppColors.current.textPrimary,
                                    fontSize = 17.sp,
                                    maxLines = 1,
                                    style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
                                )
                            }
                            Spacer(Modifier.weight(1f))
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.cancel_recording),
                                tint = LocalAppColors.current.danger,
                                modifier = Modifier
                                    .size(22.dp)
                                    // at any stage, an encode too (iOS 5d533a44)
                                    .clickable { broadcastViewModel.cancelVoiceRecording() },
                            )
                        }
                        // While recording it stops (so does 2:50), and once there's a preview it sends, as 1:1 and
                        // groups (iOS 5d533a44); it says what it does (iOS 5d9bb760, audit 2026-12-01 L33).
                        RoomComposerSquareButton(
                            contentDescription = stringResource(if (recording) R.string.c54_stop_recording else R.string.c54_send_voice_message),
                            enabled = !encoding,
                            onClick = {
                                when {
                                    recording -> broadcastViewModel.stopVoiceRecording()
                                    // the speed picked in the fee panel, taken now (iOS 7d3fc478)
                                    ready -> {
                                        feeSpeeds.close()
                                        broadcastViewModel.sendVoiceRecording(channelName, feeSpeeds.takeVoiceScale())
                                    }
                                    else -> {}
                                }
                            },
                        ) {
                            if (recording) RoomStopGlyph() else RoomSendGlyph(enabled = !encoding)
                        }
                    }
                } else {
                    if (showFeeEstimate && !messageTextIsEmpty && (estimatedFee != null || isEstimatingFee)) {
                        // iOS feeBubble: the fee, or - while a re-price waits for its pause - the shimmering
                        // placeholder (TypingFeeGate).
                        ComposerFeePill(
                            // at the text's speed (iOS 7d3fc478)
                            feeSompi = panelFeeSompi,
                            estimating = isEstimatingFee,
                            onTap = { openFeeEditor(it) },
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                        )
                    }
                    // iOS: the field on glassBackground(cornerRadius: 20) - a capsule at one line -
                    // and the mic or send on its own 36 x 36 glassBackground(cornerRadius: 12),
                    // 12 apart.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // The one place the text itself is read while composing - see
                        // messageTextState.
                        ComposerTextScope {
                            val composerText = messageTextState.value
                            // The field's own value while it matches the text (caret and IME
                            // composition kept); text set from elsewhere gets the caret at its end.
                            val fieldValue = composerField.takeIf { it.text == composerText }
                                ?: androidx.compose.ui.text.input.TextFieldValue(composerText, androidx.compose.ui.text.TextRange(composerText.length))
                            androidx.compose.foundation.text.BasicTextField(
                                value = fieldValue,
                                onValueChange = { value ->
                                    // Someone's payment request pasted in opens Send Kaspa instead of
                                    // landing in the message (iOS c6851d6).
                                    if (value.text != messageTextState.value && PaymentRequestPaste.interceptInsert(messageTextState.value, value.text)) {
                                        return@BasicTextField
                                    }
                                    composerField = value
                                    if (value.text != messageTextState.value) {
                                        broadcastViewModel.setMessageText(value.text, fromTyping = true)
                                    }
                                    // The "@query" run before a collapsed caret, for the suggestions.
                                    mentionQuery = if (!com.kachat.app.util.MentionsFeature.ENABLED || !value.selection.collapsed) null
                                    else com.kachat.app.util.UsernameMention.composerTokenStart(value.text, value.selection.end)
                                        ?.let { start -> value.text.substring(start + 1, value.selection.end) }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(replyField)
                                    // one back ends a reply, not first the keyboard (iOS 0cfb9cd4)
                                    .backKeyPassesKeyboard(replyBackDispatcher.takeIf { activeReply != null })
                                    .chatComposerFieldModifier()
                                    .onFocusChanged {
                                        composerFocused = it.isFocused
                                        // the keyboard back: the fee panel it stood in for goes (iOS 7d3fc478)
                                        if (it.isFocused && feeSpeeds.showPanel) feeSpeeds.close()
                                    },
                                textStyle = chatComposerTextStyle(),
                                // a message starts with a capital, as the phone's keyboard does elsewhere (owner 2026-12-08)
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                                cursorBrush = SolidColor(KaspaTeal),
                                // Load-bearing, same value as the 1:1 composer. Without a cap this
                                // field grows a line per line of text; the Scaffold measures its
                                // bottom bar against the screen height, so past ~a screenful the
                                // Column stopped growing and the newest lines - the ones with the
                                // caret - overflowed past its bottom edge and under the keyboard.
                                // Capped, the field scrolls internally and the caret stays put.
                                maxLines = 4,
                                decorationBox = { inner ->
                                    RoomComposerFieldDecoration(
                                        placeholder = if (activeReply != null) stringResource(R.string.s561_reply)
                                        else stringResource(R.string.kpui_message_room_placeholder, channelName),
                                        showPlaceholder = composerText.isEmpty(),
                                        text = composerText,
                                        innerTextField = inner,
                                    )
                                },
                            )
                        }
                        val sending = sendState.status == BroadcastViewModel.SendBroadcastStatus.SENDING
                        if (messageTextIsEmpty) {
                            // iOS: mic.fill at title3 in the accent colour.
                            RoomComposerSquareButton(
                                contentDescription = stringResource(R.string.kpui_record_voice_message),
                                onClick = { startVoiceMessage() },
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                            }
                        } else {
                            // iOS: arrow.up.circle.fill at title3, the accent colour - secondary
                            // while a send is in flight.
                            RoomComposerSquareButton(
                                contentDescription = stringResource(R.string.send),
                                enabled = !sending,
                                // an edit, or the text at its speed (sendRoomText, iOS 7d3fc478)
                                onClick = { sendRoomText() },
                            ) {
                                RoomSendGlyph(enabled = !sending)
                            }
                        }
                    }
                }
            }
            // The Network Fee panel in the keyboard's place (owner, 2026-12-08, iOS 7d3fc478)
            if (feeSpeeds.showPanel) {
                MessageFeePanel(
                    feeTier = feeSpeeds.tier,
                    isCustomFee = feeSpeeds.isCustom(feeSubject, textFeeTyped),
                    isEstimatingFee = isEstimatingFee,
                    feeSompi = panelFeeSompi,
                    minimumSompi = feeBaseOf(feeSubject),
                    onTierTapped = applyFeeTier,
                    onTyped = applyTypedPanelFee,
                    onCancel = { feeSpeeds.cancel { typedRate -> broadcastViewModel.setFeeRateOverride(typedRate) } },
                    onDone = { feeSpeeds.close() },
                )
            }
            }
        }
    ) { padding ->
        // A message's own row, without its day: the list's, and the one reply mode shows over the blurred list (iOS
        // 0cfb9cd4).
        val messageRow: @Composable (com.kachat.app.models.BroadcastMessageEntity) -> Unit = { message ->
                    // An edited message reads with its newest text; the stored row is untouched.
                    val editForRow = editsByTxIdState.roomEntry(message.id)
                    @Suppress("NAME_SHADOWING")
                    val message = remember(message, editForRow) {
                        if (editForRow == null) message
                        else message.copy(content = com.kachat.app.util.MessageEdit.apply(editForRow.text, message.content))
                    }
                    val isMine = message.senderAddress == myAddress
                    // Not over an edit, or to one still Sending or Failed: its id is only this phone's (iOS 0cfb9cd4).
                    val replyToMessage: (() -> Unit)? = if (editingMessage == null &&
                        !com.kachat.app.models.MessageEntity.isProvisionalId(message.id)) {
                        { broadcastViewModel.startReplyTo(message) }
                    } else null
                    // the text's gestures are kept while it's drawn: they ask for it as it is then
                    val latestReplyToMessage by rememberUpdatedState(replyToMessage)
                    // The long voice note this row stands for (it is the note's first part), or
                    // null for any other message (iOS 1b15521).
                    val voiceNote = messageWindow.voiceNotes[message.id]
                    // The status under the bubble carries the edit's send state, or a long voice
                    // note's one status for all its parts; `message` keeps the row's own for the
                    // actions (iOS ee5ec98, 1b15521 `shownStatusMessage`).
                    val failedEditText by remember(failedEditsState, channelName, message.id) {
                        derivedStateOf { failedEditsState.value[channelName]?.get(message.id) }
                    }
                    val shownDeliveryStatus = when {
                        voiceNote != null -> voiceNote.deliveryStatus
                        failedEditText != null -> "failed"
                        editForRow?.deliveryStatus == "unconfirmed" -> "unconfirmed"
                        else -> message.deliveryStatus
                    }
                    // Retry on a long voice note resends only its failed parts, in order (iOS
                    // 1b15521 `makeRetryAction`).
                    val retryMessage: () -> Unit = {
                        if (voiceNote != null) broadcastViewModel.retryVoiceParts(voiceNote.failedParts)
                        else if (failedEditText != null) broadcastViewModel.retryFailedEdit(channelName, message.id)
                        else broadcastViewModel.retryBroadcast(message)
                    }
                    val replyContent = remember(message.content) { MessageReply.parseOrNull(message.content) }
                    val displayContent = replyContent?.text ?: message.content
                    val voiceContent = remember(displayContent) { VoiceMessage.parseOrNull(displayContent) }
                    // Same lone-URL detection 1:1's MessageBubble uses: nothing but a link means
                    // the preview card replaces the plain-text bubble entirely; a link mixed with
                    // other text keeps the bubble and stacks the card below it (like groups).
                    // Both checked only for content short enough to lay out inline — scanning a
                    // huge wall of text for links is wasted work (see MessageBubble's same guard).
                    val isEntirelyLinkMessage = remember(displayContent, voiceContent) {
                        voiceContent == null && displayContent.length <= MESSAGE_TEXT_TRUNCATION_THRESHOLD && TextLinkify.isEntirelyLink(displayContent)
                    }
                    // Rooms follow KaPost's preview rules (owner's call, 2026-11-18; iOS b78fdb0
                    // `PublicChatMessageRow.previews`): a link previews, by itself with no tap, whoever
                    // sent it (owner, 2026-12-25, iOS f4e704f4: only with a username before), when it is
                    // the first link written as one, to KaChat's own site or a popular site on the allowed
                    // list with no adult words. Any other link stays plain text in the bubble, so an
                    // unknown server is never contacted.
                    val previewableLink = remember(displayContent, voiceContent) {
                        if (voiceContent == null && displayContent.firstOrNull() != '{' &&
                            displayContent.length <= MESSAGE_TEXT_TRUNCATION_THRESHOLD) {
                            com.kachat.app.services.KaPostLinkPreviewPolicy.firstPreviewableLink(displayContent)
                        } else null
                    }
                    val loneLinkPreviewUrl = previewableLink?.takeIf { isEntirelyLinkMessage }
                    val separateLinkPreviewUrl = previewableLink?.takeIf { !isEntirelyLinkMessage }
                    // An in-app KaChat link (shared KaPosts post / broadcast room invite) takes
                    // priority over the generic link path: it previews from local data only and
                    // opens in-app. Detected separately from TextLinkify because the kachat://
                    // form isn't a web URL at all and so is never linkified.
                    val internalLinkMatch = remember(displayContent, voiceContent) {
                        if (voiceContent == null && displayContent.length <= MESSAGE_TEXT_TRUNCATION_THRESHOLD) {
                            KaChatLink.findFirst(displayContent)
                        } else null
                    }
                    // Worth considering for Translate: someone else's plain text. Voice notes, KaChat
                    // link cards and structured payloads have nothing to translate.
                    val translationKey = remember(message.id, displayContent) {
                        broadcastViewModel.translationKey(message.id, displayContent)
                    }
                    val considersTranslation = !isMine && voiceContent == null &&
                        !displayContent.trimStart().startsWith("{") && internalLinkMatch == null
                    LaunchedEffect(translationKey, considersTranslation) {
                        if (considersTranslation) broadcastViewModel.considerTranslation(translationKey, displayContent)
                    }
                    val translationState = translationStatesState.roomEntry(translationKey)
                    val showsOriginal = translationOriginalsState.roomHolds(translationKey)
                    val isTranslatable = translatableKeysState.roomHolds(translationKey)
                    // The text the bubble draws: the translation while one is showing, otherwise the
                    // message. Everything that decides WHAT the message is still reads displayContent.
                    val shownText = strippingRoomBidiControls(
                        (translationState as? com.kachat.app.services.PostTranslationService.TranslationState.Translated)
                            ?.takeIf { !showsOriginal }?.text ?: displayContent
                    )
                    val isEntirelyInternalLinkMessage =
                        // The card is the WHOLE message wherever a KaChat link appears - see
                        // 1:1's identical rule. Copy and the full-text dialog keep everything.
                        internalLinkMatch != null
                    val messageReactions = reactionsByTxIdState.roomEntry(message.id) ?: emptyList()
                    // Who reacted to this message, when the reader asks from the hold's menu.
                    var showReactions by remember { mutableStateOf(false) }
                    val clipboardManager = LocalClipboardManager.current
                    val menuContext = LocalContext.current
                    // A KaChat link opens its screen in the app, any other the browser.
                    val openLinkAnywhere: (String) -> Unit = { url ->
                        val internal = KaChatLink.parse(url)
                        if (internal != null) openKaChatLink(menuContext, internal) else uriHandler.openUri(url)
                    }
                    // Held, the bubble lifts with its menu (iOS 345a03c3 `messageActions { bubbleActions }`;
                    // a half sheet of tiles before).
                    val hold = rememberMessageHold {
                        buildList<com.kachat.app.ui.components.FloatingActionItem> {
                            if (replyToMessage != null) add(MessageActions.reply(menuContext, replyToMessage))
                            // Your own delivered text messages only - the same gate 1:1 and group chats use.
                            if (isMine && message.deliveryStatus == "sent" &&
                                com.kachat.app.util.MessageEdit.isEditable(message.content)) {
                                add(
                                    MessageActions.edit(menuContext) {
                                        broadcastViewModel.startEditing(message)
                                        broadcastViewModel.setMessageText(
                                            com.kachat.app.util.MessageEdit.unwrappedText(message.content)
                                        )
                                    }
                                )
                            }
                            // The message's first web link, opened or copied from here only - a plain tap on
                            // it does nothing (iOS bubbleActions, `firstLink`).
                            val firstLink = if (voiceContent != null) null
                            else TextLinkify.findUrls(displayContent).firstOrNull {
                                it.uri.startsWith("http://", ignoreCase = true) ||
                                    it.uri.startsWith("https://", ignoreCase = true)
                            }?.uri
                            if (firstLink != null) {
                                addAll(
                                    MessageActions.forLink(
                                        menuContext,
                                        firstLink,
                                        open = { openLinkAnywhere(firstLink) },
                                        copy = { clipboardManager.setText(AnnotatedString(firstLink)) },
                                    )
                                )
                            }
                            // Not for a voice note: its text is the encoded audio (iOS offers it only with no
                            // voice payload).
                            if (voiceContent == null) {
                                add(
                                    MessageActions.copyMessage(menuContext) {
                                        clipboardManager.setText(AnnotatedString(displayContent))
                                        // iOS PublicChatChannelView: "Message copied." for 3 s.
                                        IosToasts.show(com.kachat.app.util.tr(R.string.kpui_message_copied), durationMs = IosToastDuration.LONG)
                                    }
                                )
                            }
                            if (!isMine) {
                                add(MessageActions.report(menuContext) { reportRoomMessage(message.id, message.senderAddress, displayContent) })
                            }
                            // Delete for Everyone (iOS 2026-11-25): your own delivered message, not a voice
                            // note (a long one is several sends).
                            // Not while its delete is on its way (iOS 1c54aa68, audit 2026-12-10-4 M8).
                            if (isMine && message.deliveryStatus == "sent" && voiceNote == null && voiceContent == null &&
                                com.kachat.app.repository.PushBannerFetch.isTxIdShaped(message.id) &&
                                message.id !in broadcastViewModel.deletingMessageIds.value &&
                                channelName !in com.kachat.app.models.FeaturedBroadcastChannels.SERVICE_CHANNELS) {
                                add(MessageActions.deleteForEveryone(menuContext) { deleteTarget = message })
                            }
                            when (translationState) {
                                is com.kachat.app.services.PostTranslationService.TranslationState.Translated ->
                                    if (showsOriginal) {
                                        add(MessageActions.showTranslation(menuContext) { broadcastViewModel.showTranslation(translationKey) })
                                    } else {
                                        add(MessageActions.showOriginal(menuContext) { broadcastViewModel.showOriginal(translationKey) })
                                    }
                                com.kachat.app.services.PostTranslationService.TranslationState.Translating,
                                is com.kachat.app.services.PostTranslationService.TranslationState.Unavailable -> Unit
                                null, com.kachat.app.services.PostTranslationService.TranslationState.Failed ->
                                    if (considersTranslation && isTranslatable) {
                                        add(
                                            MessageActions.translate(menuContext, broadcastViewModel.readerLanguageName()) {
                                                broadcastViewModel.translateMessage(translationKey, displayContent)
                                            }
                                        )
                                    }
                            }
                            add(MessageActions.explorer(menuContext) { uriHandler.openUri(kaspaExplorer.txUrl(message.id)) })
                            // Retry, then Reactions last, as iOS bubbleActions orders them.
                            if (isMine && shownDeliveryStatus == "failed") add(MessageActions.retry(menuContext, retryMessage))
                            // The pill on the bubble shows WHICH emoji; it has no room to say how many or from
                            // whom. This does.
                            if (messageReactions.isNotEmpty()) {
                                add(MessageActions.reactions(menuContext, messageReactions.size) { showReactions = true })
                            }
                        }
                    }

                    LaunchedEffect(message.senderAddress) {
                        broadcastViewModel.ensureSenderProfileFetched(message.senderAddress)
                    }

                    // The sender's avatar. Tapping it opens the sender half sheet presented by
                    // the screen (see SenderActionsSheet above the list); the row itself no
                    // longer owns a menu.
                    val avatar: @Composable () -> Unit = {
                        ContactAvatar(
                            imageUrl = senderProfiles[message.senderAddress],
                            fallbackText = message.senderAddress.takeLast(8),
                            size = 32.dp,
                            address = message.senderAddress,
                            modifier = Modifier.clickable {
                                senderSheetTarget = RoomSenderSheetTarget(message.senderAddress, isOwnMessage = isMine, messageId = message.id, messageText = displayContent)
                            }
                        )
                    }

                    val highlightColor by animateColorAsState(
                        if (message.id == highlightedMessageId) KaspaTeal.copy(alpha = 0.18f) else Color.Transparent,
                        label = "messageHighlight"
                    )
                    // your own flies in as it's sent (iOS 7e0a520b `.sentFlight`)
                    com.kachat.app.ui.components.SentFlightRow(
                        id = message.id, time = message.blockTimestamp, isOutgoing = isMine, body = message.content,
                        arrivals = arrivals,
                    ) {
                    // slid to the right it's replied to, and away while reply mode shows it (iOS 0cfb9cd4 `.replySlide`)
                    com.kachat.app.ui.components.ReplySlideRow(
                        id = message.id, isAway = activeReply?.id == message.id, onReply = replyToMessage,
                    ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(highlightColor, RoundedCornerShape(12.dp))
                    ) {
                        // iOS PublicChatMessageRow: HStack(alignment: .bottom, spacing: 8) - the 32
                        // avatar on the sender's side, at least 40 left free on the other, and a
                        // VStack spacing 3 of name, quote, bubble, extras and the time line.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
                            verticalAlignment = Alignment.Bottom
                        ) {
                        if (!isMine) {
                            avatar()
                            Spacer(Modifier.width(8.dp))
                        } else {
                            Spacer(Modifier.width(40.dp))
                        }
                        Column(
                            horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            // The double-tap bar sits directly above the message, as iOS's does.
                            InlineQuickReactionBar(
                                messageId = message.id,
                                onReact = { emoji ->
                                    // Tapping your active emoji removes it; any other emoji
                                    // adds/replaces — same toggle rule as 1:1/group chats.
                                    val existing = messageReactions.firstOrNull { it.reactorAddress == myAddress }
                                    val action = if (existing?.emoji == emoji) "remove" else "add"
                                    broadcastViewModel.sendReaction(channelName, message.id, emoji, action)
                                },
                                onReply = replyToMessage,
                                emojis = quickReactionEmojis,
                            )
                            // iOS: caption semibold in the accent colour, flush with the bubble's
                            // edge - "You" over your own messages.
                            Text(
                                if (isMine) stringResource(R.string.reactions_you)
                                else addressDisplayName(message.senderAddress, contactAliases[message.senderAddress], senderKnsNames[message.senderAddress]),
                                color = KaspaTeal,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (replyContent != null) {
                                // What the quote shows (iOS audit 2026-11-21 #18 `replyQuoteDisplay`):
                                // the sender and text a reply envelope carries are whatever its
                                // author typed, so the quote is drawn from the quoted message itself,
                                // found by replyToId among the room's loaded messages (with its edit).
                                // When it isn't loaded the quote names nobody: "Original message not
                                // loaded" over the text the reply claims, in italics.
                                val original = messageWindow.byId[replyContent.replyToId]
                                val youText = stringResource(R.string.reactions_you)
                                val quoteSender: String? = original?.let {
                                    if (it.senderAddress == myAddress) youText
                                    else addressDisplayName(it.senderAddress, contactAliases[it.senderAddress], senderKnsNames[it.senderAddress])
                                }
                                val originalEdit = editsByTxIdState.roomEntry(original?.id)
                                val quotePreview = remember(original, originalEdit, replyContent.replyToPreview) {
                                    if (original == null) {
                                        strippingRoomBidiControls(replyContent.shownPreview)
                                    } else {
                                        val edited = originalEdit?.let {
                                            com.kachat.app.util.MessageEdit.apply(it.text, original.content)
                                        }
                                        strippingRoomBidiControls(MessageReply.previewText(edited ?: original.content).take(160))
                                    }
                                }
                                // iOS replyQuoteView: caption2 semibold sender over a two-line
                                // caption preview, 2 apart, padded 8 on tertiarySystemBackground in
                                // a 10-rounded box at most 240 wide.
                                Column(
                                    horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier
                                        .widthIn(max = 240.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(roomTertiarySystemBackground())
                                        .clickable { jumpToReply(replyContent.replyToId) }
                                        .padding(8.dp)
                                ) {
                                    if (quoteSender != null) {
                                        Text(
                                            quoteSender,
                                            color = KaspaTeal,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    } else {
                                        // The quoted message isn't here to check: nobody is named.
                                        Text(
                                            stringResource(R.string.pc_original_message_not_loaded),
                                            color = LocalAppColors.current.textSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        quotePreview,
                                        color = LocalAppColors.current.textSecondary,
                                        fontSize = 12.sp,
                                        fontStyle = if (quoteSender == null) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = if (isMine) TextAlign.End else TextAlign.Start,
                                    )
                                }
                            }
                            // (a link's card has its own hold)
                            Box(if (isEntirelyInternalLinkMessage || loneLinkPreviewUrl != null) Modifier else Modifier.messageHold(hold)) {
                                if (voiceNote != null) {
                                    // One bubble for the whole note: gapless across its parts,
                                    // one scrubber, "Receiving… N of M" (iOS 1b15521).
                                    RoomVoiceNoteBubble(
                                        note = voiceNote,
                                        isMine = isMine,
                                        onLongPress = { hold.lift() },
                                        onDoubleClick = { QuickReactionBarState.activeId = message.id },
                                    )
                                } else if (voiceContent != null) {
                                    // A one-part note plays as a long one with a single part: the
                                    // same bubble, with the waveform and its scrubber, as in 1:1
                                    // chats (iOS d089011f, owner 2026-11-25).
                                    val singlePart = remember(message.id, displayContent) {
                                        val part = message.copy(content = displayContent)
                                        com.kachat.app.util.BroadcastVoiceNote(key = "one|${message.id}", count = 1, parts = listOf(part), anchor = part)
                                    }
                                    RoomVoiceNoteBubble(
                                        note = singlePart,
                                        isMine = isMine,
                                        onLongPress = { hold.lift() },
                                        onDoubleClick = { QuickReactionBarState.activeId = message.id },
                                    )
                                } else if (displayContent.length > MESSAGE_TEXT_TRUNCATION_THRESHOLD) {
                                    // See MESSAGE_TEXT_TRUNCATION_THRESHOLD's doc comment in Screens.kt -
                                    // broadcast rooms are public/unencrypted, so a huge wall of text (e.g.
                                    // stray base64) landing here is if anything more likely than in a
                                    // private chat.
                                    var showFullText by remember { mutableStateOf(false) }
                                    Column(
                                        modifier = Modifier
                                            .widthIn(max = 280.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(roomBubbleColor(isMine))
                                            .roomMentionOutline(!isMine && com.kachat.app.util.MentionsFeature.ENABLED &&
                                                com.kachat.app.util.UsernameMention.mentionsMe(shownText, myAddress))
                                            .combinedClickable(
                                                onClick = { showFullText = true },
                                                onLongClick = { hold.lift() },
                                                onDoubleClick = { QuickReactionBarState.activeId = message.id }
                                            )
                                            .padding(horizontal = 14.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            shownText.take(MESSAGE_TEXT_PREVIEW_LENGTH) + "…",
                                            color = if (isMine) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary,
                                            fontSize = 17.sp,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            stringResource(R.string.show_more),
                                            color = if (isMine) LocalAppColors.current.onOutgoingBubble.copy(alpha = 0.85f) else KaspaTeal,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 13.sp
                                        )
                                    }
                                    if (showFullText) {
                                        FullMessageTextDialog(
                                            // Every way a room's body is drawn reads shownText (iOS ee5ec98).
                                            text = shownText,
                                            onDismiss = { showFullText = false },
                                            // iOS PublicChatChannelView's onCopyMessage: "Message copied." for 3 s.
                                            onCopy = {
                                                clipboardManager.setText(AnnotatedString(displayContent))
                                                IosToasts.show(com.kachat.app.util.tr(R.string.kpui_message_copied), durationMs = IosToastDuration.LONG)
                                            }
                                        )
                                    }
                                } else if (isEntirelyInternalLinkMessage) {
                                    // Nothing but an in-app KaChat link: the invite/post card IS
                                    // the message. Built locally, so no autoFetch gate applies.
                                    KaChatInternalLinkCard(
                                        ref = internalLinkMatch!!.ref,
                                        url = internalLinkMatch.raw,
                                        txId = message.id,
                                        kaspaExplorer = kaspaExplorer,
                                        onDoubleTap = { QuickReactionBarState.activeId = message.id }
                                    )
                                } else if (loneLinkPreviewUrl != null) {
                                    // Message is nothing but a link the room may preview
                                    // ([previewableLink]) — the shared preview card (bare media
                                    // for image/video, attachment card for audio/files) replaces
                                    // the plain-text bubble entirely, exactly like 1:1/group
                                    // bubbles, and loads by itself. `fallbackText` keeps the raw
                                    // link visible if no preview data is found.
                                    LinkPreviewCard(
                                        url = loneLinkPreviewUrl,
                                        txId = message.id,
                                        kaspaExplorer = kaspaExplorer,
                                        fallbackText = displayContent,
                                        onDoubleTap = { QuickReactionBarState.activeId = message.id },
                                        isOutgoing = isMine,
                                        autoFetch = true,
                                        // Reply among the card's choices, a tap's too (iOS 1e8a5e22, audit 2026-12-06 M9)
                                        onReply = replyToMessage,
                                    )
                                } else {
                                    // A tap or a hold on a link lifts the message with Open Link and
                                    // Copy Link, as in every chat; a tap never opens it by itself
                                    // (iOS e15d1503, owner 2026-12-06).
                                    // Sent bubbles are teal with black text/links for contrast —
                                    // matches 1:1/group chats' treatment of the same case.
                                    val linkColor = if (isMine) LocalAppColors.current.onOutgoingBubble else KaspaTeal
                                    val annotatedBody = remember(shownText, isMine) {
                                        // @usernames drawn "@alice", never with the ending,
                                        // whatever the sender typed (iOS 522fd9f4); links are
                                        // found in the text as drawn.
                                        val mentionsOn = com.kachat.app.util.MentionsFeature.ENABLED
                                        val shown = if (mentionsOn) com.kachat.app.util.UsernameMention.shown(shownText) else null
                                        val bodyText = shown?.text ?: shownText
                                        buildAnnotatedString {
                                            append(bodyText)
                                            for (match in TextLinkify.findUrls(bodyText)) {
                                                addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), match.range.first, match.range.last + 1)
                                                addStringAnnotation("URL", match.uri, match.range.first, match.range.last + 1)
                                            }
                                            // kachat:// isn't a web URL, so TextLinkify never
                                            // sees it - style/annotate it here so it's tappable
                                            // inline too.
                                            KaChatLink.findFirst(bodyText)?.let { internal ->
                                                addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), internal.range.first, internal.range.last + 1)
                                                addStringAnnotation("URL", internal.raw, internal.range.first, internal.range.last + 1)
                                            }
                                            // @usernames styled and tappable: a tap opens that
                                            // person's profile (iOS UsernameMention.attributed,
                                            // 2026-11-24).
                                            if (shown != null) {
                                                for (token in shown.mentions) {
                                                    addStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.SemiBold), token.range.first, token.range.last + 1)
                                                    addStringAnnotation(ROOM_MENTION_TAG, token.name, token.range.first, token.range.last + 1)
                                                }
                                            }
                                        }
                                    }
                                    // iOS: body text padded 14 by 10 on secondarySystemBackground (the
                                    // outgoing teal for your own) in a 16-rounded bubble, 280 at most.
                                    // Where the text's links sit, for a long-press on one.
                                    var bodyLayout by remember { mutableStateOf<TextLayoutResult?>(null) }
                                    Column(
                                        modifier = Modifier
                                            .widthIn(max = 280.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(roomBubbleColor(isMine))
                                            .roomMentionOutline(!isMine && com.kachat.app.util.MentionsFeature.ENABLED &&
                                                com.kachat.app.util.UsernameMention.mentionsMe(shownText, myAddress))
                                    ) {
                                        Text(
                                            annotatedBody,
                                            color = if (isMine) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary,
                                            fontSize = 17.sp,
                                            onTextLayout = { bodyLayout = it },
                                            modifier = Modifier
                                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                                .semantics { onLongClick { hold.lift(); true } }
                                                .pointerInput(annotatedBody) {
                                                    detectTapGestures(
                                                        // On a link: Open / Copy for that link (iOS 345a03c3
                                                        // `linkActions`). Anywhere else: the message's menu.
                                                        onLongPress = { position ->
                                                            val url = bodyLayout?.let { layout -> linkAt(layout, annotatedBody, position) }
                                                            if (url == null) hold.lift()
                                                            else hold.lift(
                                                                MessageActions.forLink(
                                                                    menuContext,
                                                                    url,
                                                                    open = { openLinkAnywhere(url) },
                                                                    copy = { clipboardManager.setText(AnnotatedString(url)) },
                                                                    // Reply, as 1:1 and groups have it (iOS 1e8a5e22, audit 2026-12-06 L15)
                                                                    reply = latestReplyToMessage,
                                                                )
                                                            )
                                                        },
                                                        onDoubleTap = { QuickReactionBarState.activeId = message.id },
                                                        // On an @username: that person's profile. On a link (one
                                                        // beside an @username too): its choices, as a hold, never
                                                        // opened straight away (iOS e15d1503, owner 2026-12-06).
                                                        onTap = { position ->
                                                            val layout = bodyLayout ?: return@detectTapGestures
                                                            val name = annotationAt(layout, annotatedBody, position, ROOM_MENTION_TAG)
                                                            if (name != null) {
                                                                com.kachat.app.ui.components.UsernameMentionLookup.openProfile(menuContext, name, onOpenKaPostProfile)
                                                                return@detectTapGestures
                                                            }
                                                            val url = linkAt(layout, annotatedBody, position) ?: return@detectTapGestures
                                                            hold.lift(
                                                                MessageActions.forLink(
                                                                    menuContext,
                                                                    url,
                                                                    open = { openLinkAnywhere(url) },
                                                                    copy = { clipboardManager.setText(AnnotatedString(url)) },
                                                                    // Reply, as 1:1 and groups have it (iOS 1e8a5e22, audit 2026-12-06 L15)
                                                                    reply = latestReplyToMessage,
                                                                )
                                                            )
                                                        },
                                                    )
                                                },
                                        )
                                    }
                                }

                                if (showReactions) {
                                    ChatReactionsSheet(
                                        reactions = messageReactions,
                                        nameFor = { addr ->
                                            addressDisplayName(addr, contactAliases[addr], senderKnsNames[addr])
                                        },
                                        isMe = { it == myAddress },
                                        // Rooms already fetch every sender's KNS profile for the
                                        // bubbles, so the faces are in hand.
                                        avatarFor = { senderProfiles[it] },
                                        onDismiss = { showReactions = false },
                                    )
                                }

                                // Anchored INSIDE the bubble's own wrap-content Box, exactly like
                                // 1:1's MessageBubble - so BottomStart/BottomEnd resolve against
                                // the bubble itself. It used to live below this Box inside a
                                // `Box(Modifier.fillMaxWidth())`, which resolved the alignment
                                // against the full row width instead: the pill flew to the screen
                                // edge (up to ~280dp from a short bubble), and stretching the
                                // Column to full width also moved the double-tap QuickReactionBar
                                // to the left edge on any message that already had a reaction.
                                if (messageReactions.isNotEmpty()) {
                                    ReactionPill(
                                        reactions = messageReactions,
                                        myAddress = myAddress,
                                        modifier = Modifier
                                            .align(if (isMine) Alignment.BottomStart else Alignment.BottomEnd)
                                            .offset(y = 10.dp)
                                    )
                                }

                                // iOS: a small "edited" chip on the bubble's top inner corner
                                // (10pt secondary on a systemBackground capsule, 8 up), the mark
                                // every platform shows on an edited message.
                                if (editForRow != null) {
                                    Text(
                                        text = stringResource(R.string.pc_l53_edited),
                                        color = LocalAppColors.current.textSecondary,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .align(if (isMine) Alignment.TopStart else Alignment.TopEnd)
                                            .offset(y = (-8).dp)
                                            .clip(RoundedCornerShape(percent = 50))
                                            .background(if (LocalAppColors.current.isDark) Color.Black else Color.White)
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    )
                                }
                            }

                            // The pill is offset ~10dp below the bubble Box and offset reserves no
                            // layout space, so reserve it here - otherwise the pill overlaps the
                            // link preview card / next message below it. iOS pads the bubble 16
                            // below; the column's 3 spacing makes up the rest.
                            if (messageReactions.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(13.dp))
                            }

                            // "Translating...", "Translated from Spanish - Show original", or why it
                            // could not be - the same line and words KaPosts uses, under the bubble
                            // rather than inside its Box, so the reaction pill stays on the bubble.
                            // Before any of that, "Translate" under someone else's message in
                            // another language (iOS 8cb4c88e, owner 2026-11-24: as KaPost's
                            // "Translate post", not only in the long-press menu).
                            if (translationState == null) {
                                if (considersTranslation && isTranslatable) {
                                    TranslateLink(stringResource(R.string.pc_translate)) {
                                        broadcastViewModel.translateMessage(translationKey, displayContent)
                                    }
                                }
                            } else {
                                TranslateAffordance(
                                    state = translationState,
                                    canTranslate = false,
                                    showingOriginal = showsOriginal,
                                    onTranslate = { broadcastViewModel.translateMessage(translationKey, displayContent) },
                                    onShowOriginal = { broadcastViewModel.showOriginal(translationKey) },
                                    onShowTranslation = { broadcastViewModel.showTranslation(translationKey) },
                                )
                            }

                            // A link mixed with other text keeps the bubble above and stacks the
                            // shared preview card below it, as its own sibling — same placement
                            // (and same reasoning) as 1:1's MessageBubble/group's GroupMessageBubble.
                            // An internal link is always claimed above as the message itself,
                            // so only an external link can still want a card down here.
                            separateLinkPreviewUrl?.takeIf { internalLinkMatch == null }?.let { url ->
                                // Only a link the room may preview ([previewableLink]), and it
                                // loads by itself, with no tap.
                                LinkPreviewCard(url = url, txId = message.id, kaspaExplorer = kaspaExplorer, onDoubleTap = { QuickReactionBarState.activeId = message.id }, isOutgoing = isMine, autoFetch = true, onReply = replyToMessage)
                            }


                            // The time under every message, exactly as in a 1:1 chat, and under your own
                            // the status after it: "Sending", "Sent" with the green check, "Failed · Tap
                            // to retry" (iOS fc6aec6), or "Not confirmed" with no Retry for a send whose
                            // outcome is unknown (iOS 33095ac). Rooms are long feeds, so other days carry the day.
                            MessageTimeLine(
                                timestampMs = message.blockTimestamp,
                                showsDay = true,
                            ) {
                                if (isMine) {
                                    DeliveryStatusLabel(
                                        status = if (shownDeliveryStatus == "unconfirmed") DeliveryStatus.UNCONFIRMED else deliveryStatusOf(shownDeliveryStatus, isOutgoing = true),
                                        onRetry = if (shownDeliveryStatus == "failed") retryMessage else null,
                                    )
                                }
                            }

                            // A reaction (not the message) that failed to send: red "Retry" under the
                            // message, paired with the error icon on the reaction pill. Aligned with
                            // ColumnScope.align (NOT a fillMaxWidth Box) so it sits under the pill's
                            // side of the bubble without stretching this Column to the full row width.
                            // Only this account's own: Retry resends as the open account, and does
                            // nothing for another's (audit L2).
                            messageReactions.firstOrNull { it.deliveryStatus == "failed" && it.reactorAddress == myAddress }?.let { failedReaction ->
                                Text(
                                    text = stringResource(R.string.retry),
                                    color = LocalAppColors.current.danger,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .align(if (isMine) Alignment.Start else Alignment.End)
                                        .clickable { broadcastViewModel.retryReaction(failedReaction) }
                                )
                            }
                        }
                        if (isMine) {
                            Spacer(Modifier.width(8.dp))
                            avatar()
                        } else {
                            Spacer(Modifier.width(40.dp))
                        }
                        }
                    }
                    }
                    }
        }

        // Full height, NOT padded by the header and composer: the messages scroll on underneath
        // both (iOS), and the list takes their heights as content padding instead.
        Column(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
        ) {
        if (loadedWindow == null) {
            // Not read yet: nothing, rather than a flash of the empty state.
        } else if (messages.isEmpty()) {
            // A spinner until the room's indexer answers, its error with Try Again when it doesn't,
            // else "No messages yet" (iOS 1c54aa68, audit 2026-12-10-5 M9).
            com.kachat.app.ui.screens.publicchats.RoomEmptyHistory(channelName, padding, broadcastViewModel)
        } else {
            sendTarget?.let { recipient ->
                val myAddress by walletViewModel.address.collectAsState()
                val myBalanceSompi by walletViewModel.balanceSompi.collectAsState()
                IosFullSheet(onDismissed = { sendTarget = null }, swipeToDismiss = false) { close ->
                    SpendingAddressSendFlow(
                        fromAddress = myAddress.orEmpty(),
                        balanceSompi = myBalanceSompi,
                        title = stringResource(R.string.chats_send_kaspa),
                        viewModel = walletViewModel,
                        onDone = close,
                        prefillAddress = recipient,
                    )
                }
            }
            if (unsentReport) ContentReportFallback(onDismiss = { unsentReport = false })
            senderSheetTarget?.let { target ->
                val address = target.address
                val sheetClipboard = LocalClipboardManager.current
                val sheetContext = LocalContext.current
                RoomSenderActionsSheet(
                    address = address,
                    displayName = addressDisplayName(address, contactAliases[address], senderKnsNames[address]),
                    isOwnMessage = target.isOwnMessage,
                    onDismiss = { senderSheetTarget = null },
                    // Someone else's User Info over the room, as a group member's opens (owner, iOS
                    // 5d9bb760 `viewProfile`): no contact is saved until something on it is (M6).
                    // Your own avatar opens the Profile tab, as your own @ does everywhere.
                    onViewProfile = {
                        if (target.isOwnMessage) onOpenKaPostProfile(address)
                        else navController.navigate("chat_info/$address")
                    },
                    // The send screen with their address filled in.
                    onPayInKaspa = { sendTarget = address },
                    onCopyAddress = {
                        sheetClipboard.setText(AnnotatedString(address))
                        // A room's toasts stay up 3 s (iOS PublicChatChannelView.showToast).
                        com.kachat.app.util.showAddressCopiedToast(sheetContext, address, haptic = false)
                    },
                    // Per-room since 4.0: hides this sender in THIS room only.
                    onHide = { broadcastViewModel.hideSender(address, channelName) },
                    hideSubtitle = stringResource(R.string.kpui_hide_sender_room_subtitle),
                    onReport = { reportRoomMessage(target.messageId, target.address, target.messageText) },
                    onBlock = {
                        broadcastViewModel.blockSender(address)
                        IosToasts.show(com.kachat.app.util.tr(R.string.kpui_blocked_undo_toast), durationMs = IosToastDuration.LONG)
                    },
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().replyModeBackdrop(activeReply != null).closesQuickReactionBar().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                // iOS: the LazyVStack padded 8 top and bottom, inside the header's and the
                // compose bar's insets.
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 8.dp,
                )
            ) {
                // At the top of the room, above the oldest message the window reaches, exactly
                // where iOS puts it (02a4f58).
                if (messageWindow.hasMore) {
                    item(key = "load_earlier") {
                        // iOS: a plain button - caption semibold in the accent colour, the full
                        // width, 8 above and below; while it loads, a small spinner and
                        // "Loading…", and a tap does nothing.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    if (!isLoadingEarlier) {
                                        bottomSettleActive = false
                                        keepInPlaceId = messages.firstOrNull()?.id
                                        broadcastViewModel.loadEarlier(channelName)
                                    }
                                }
                                .padding(vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (isLoadingEarlier) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(12.dp),
                                    strokeWidth = 1.5.dp,
                                    color = LocalAppColors.current.textSecondary,
                                )
                            }
                            Text(
                                if (isLoadingEarlier) stringResource(R.string.loading_ellipsis) else stringResource(R.string.pc_load_earlier_messages),
                                color = KaspaTeal,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                // Rows of one shape share a reuse pool (audit 2026-11-27 Smoothness S4).
                itemsIndexed(messages, key = { _, message -> message.id }, contentType = { _, message -> ThreadRowKind.of(message.content) }) { index, message ->
                    val showDateDivider = index == 0 || !ChatTimeFormat.isSameDay(messages[index - 1].blockTimestamp, message.blockTimestamp)
                    if (showDateDivider) {
                        // iOS dateDivider: caption2 semibold in secondary, padded 12 by 4 on
                        // secondarySystemBackground in a 12-rounded box, 8 above and below.
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(
                                ChatTimeFormat.roomDateDivider(message.blockTimestamp, stringResource(R.string.chat_day_today), stringResource(R.string.chat_day_yesterday)),
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(roomSecondarySystemBackground())
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            )
                        }
                        // The divider sits in the same list row as the message under it; iOS
                        // spaces them 8 apart in its stack.
                        Spacer(Modifier.height(8.dp))
                    }
                    messageRow(message)
                }
            }
        }

        // hidden while the fee panel is up (iOS 7d3fc478, audit 2026-12-08 L12)
        if (activeReply == null && showScrollToBottom && messages.isNotEmpty() && !feeSpeeds.showPanel) {
            val scrollToLatestLabel = stringResource(R.string.scroll_to_latest)
            // iOS: a 36 disc of regularMaterial edged white at 18% with a soft shadow, holding
            // chevron.down 14 semibold in the label colour - 12 in from the trailing edge and 12
            // above the compose bar.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 12.dp, bottom = padding.calculateBottomPadding() + 12.dp)
                    .size(36.dp)
                    .iosGlass(cornerRadius = 18.dp)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        coroutineScope.launch { listState.animateScrollToItem(messages.size - 1 + listOffset) }
                    }
                    .semantics { contentDescription = scrollToLatestLabel },
            ) {
                RoomChevronDown()
            }
        }

        // the message a reply is being written to, over the blurred list (iOS 0cfb9cd4 `.replyMode`)
        com.kachat.app.ui.components.ReplyMode(
            message = activeReply?.let { reply -> messageWindow.byId[reply.id] ?: reply },
            id = { it.id }, date = { it.blockTimestamp },
            // bidi controls stripped, as wherever a room's text is shown (iOS audit 2026-11-21 #22)
            spoken = { strippingRoomBidiControls(BroadcastViewModel.replyPreviewText(it.content)) },
            padding = padding, inset = 16.dp, onClose = closeReply,
        ) { messageRow(it) }

        }
    }


    // Delete for Everyone's confirmation (iOS 2026-11-25): it goes for everyone using K, stays on
    // chain, and costs a small fee. A failed send leaves the message, and says so. In the app's panel
    // (iOS b4ca4a7b, audit 2026-12-05-2 L18; a system alert before), the message captured as it is now.
    val deleteNow = deleteTarget
    com.kachat.app.ui.components.PanelQuestion(
        question = if (deleteNow != null) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.r55_delete_for_everyone_q),
            stringResource(R.string.r55_delete_for_everyone_message),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                if (deleteNow != null) {
                    val failed = com.kachat.app.util.tr(R.string.r55_delete_failed)
                    val maybeSent = com.kachat.app.util.tr(R.string.send_outcome_unknown)
                    broadcastViewModel.deleteForEveryone(deleteNow) { error ->
                        // it may have gone out: say so, never "try again" (iOS 1c54aa68, audit 2026-12-10-4 M8)
                        IosToasts.show(if (error is com.kachat.app.services.SendOutcomeUnknownException) maybeSent else failed, durationMs = IosToastDuration.LONG)
                    }
                }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { deleteTarget = null },
    )

    // The "Adjust Network Fee" alert is the Network Fee panel now (MessageFeePanel, iOS 7d3fc478).

    // "Fee Too High" and "Use a High Fee?": the app's panels, never system alerts (iOS 7d3fc478, audit 2026-12-08-4 L28)
    com.kachat.app.ui.components.FeeTooHighNotice(showFeeTooHigh) { showFeeTooHigh = false }

    pendingHighFeeSompi.let { highFeeSompi ->
        com.kachat.app.ui.components.HighFeeQuestion(
            isPresented = highFeeSompi != null,
            note = highFeeSompi?.let {
                KaspaUnit.label(stringResource(R.string.message_fee_much_more_than_network_needs, com.kachat.app.repository.ChatRepository.formatKas(it)))
            }.orEmpty(),
            onDone = {
                pendingHighFeeSompi = null
                feeSpeeds.syncTier(feeSubject, textFeeTyped)
            },
            onUse = { if (highFeeSompi != null) applyTypedRoomFee(highFeeSompi) },
        )
    }

    // A speed past the limit: a voice note's past 1 KAS, a text's past 0.01 KAS (iOS 7d3fc478, audit 2026-12-08 M4);
    // from Send, "Use It" sends (-3 M1). Read as it shows: onDone runs before Use It.
    val pendingHighSpeed = feeSpeeds.pendingHigh
    val highSpeedFromSend = feeSpeeds.highFeeFromSend
    com.kachat.app.ui.components.HighFeeQuestion(
        isPresented = pendingHighSpeed != null,
        note = pendingHighSpeed?.let { (subject, scale) ->
            KaspaUnit.label(
                stringResource(
                    R.string.message_fee_much_more_than_network_needs,
                    com.kachat.app.repository.ChatRepository.formatKas(com.kachat.app.util.FeeSpeed.scaled(feeBaseOf(subject) ?: 0L, scale)),
                )
            )
        }.orEmpty(),
        onDone = { feeSpeeds.dismissHigh(feeSubject, textFeeTyped) },
        onUse = {
            if (pendingHighSpeed != null) {
                feeSpeeds.accept(pendingHighSpeed, textFeeTyped)
                if (highSpeedFromSend) sendRoomText()
            }
        },
    )
    }
}


// MARK: - Room screen pieces (iOS PublicChatChannelView)

private fun isRoomBidiControl(c: Char): Boolean = c.code in 0x202A..0x202E || c.code in 0x2066..0x2069

/** [text] without the bidi embedding, override and isolate controls: anyone can post them, and one
 *  reverses the order the rest of the text is read in. The plain direction marks (U+200E, U+200F)
 *  stay: right-to-left writing uses them (iOS ee5ec98 `strippingBidiControls`). */
private fun strippingRoomBidiControls(text: String): String =
    if (text.none { isRoomBidiControl(it) }) text else text.filterNot { isRoomBidiControl(it) }

/** iOS secondarySystemBackground: the room's incoming bubbles, its day dividers and the
 *  composer's reply/edit banners. */
@Composable
private fun roomSecondarySystemBackground(): Color =
    if (LocalAppColors.current.isDark) Color(0xFF1C1C1E) else Color(0xFFF2F2F7)

/** iOS tertiarySystemBackground: the reply quote above a room message. */
@Composable
private fun roomTertiarySystemBackground(): Color =
    if (LocalAppColors.current.isDark) Color(0xFF2C2C2E) else Color.White

/** A room bubble's fill: OutgoingBubble.color for your own, secondarySystemBackground for
 *  everyone else's (the room's own colour, a shade darker than the 1:1 thread's). */
@Composable
private fun roomBubbleColor(isMine: Boolean): Color =
    if (isMine) LocalAppColors.current.outgoingBubble else roomSecondarySystemBackground()

/** iOS editBanner / replyBanner: a caption glyph in the accent colour, a caption semibold accent
 *  title over a one-line caption preview in secondary, and xmark.circle.fill trailing - padded 12
 *  by 8 on secondarySystemBackground in a 12-rounded box, inset 16 and 8 below the bar's top. */
@Composable
private fun RoomComposerBanner(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    preview: String,
    cancelDescription: String,
    onCancel: () -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(roomSecondarySystemBackground())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                title,
                color = KaspaTeal,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                preview,
                color = colors.textSecondary,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            Icons.Default.Cancel,
            contentDescription = cancelDescription,
            tint = colors.textSecondary,
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .clickable(onClick = onCancel),
        )
    }
}

/** The inside of the room's text field: the 1:1 composer's ([ChatComposerFieldDecoration]) with
 *  the room's own placeholder, "Message #name". */
@Composable
private fun RoomComposerFieldDecoration(
    placeholder: String,
    showPlaceholder: Boolean,
    /** What the field holds: a message sent from it flies from its text (iOS 7e0a520b `SendFlight`). */
    text: String,
    innerTextField: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // once the bubble has lifted off it (iOS 7e0a520b)
        val placeholderAlpha = com.kachat.app.ui.components.rememberComposerPlaceholderAlpha(text)
        if (showPlaceholder) {
            Text(
                placeholder,
                color = LocalAppColors.current.textTertiary,
                style = chatComposerTextStyle(),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.graphicsLayer { alpha = placeholderAlpha() },
            )
        }
        Box(Modifier.sendFlightField(text)) { innerTextField() }
    }
}

/** The room composer's mic / send: a 36 x 36 glassBackground(cornerRadius: 12) beside the field. */
@Composable
private fun RoomComposerSquareButton(
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        // 44 x 44 on glass at radius 14: the same send button as a 1:1 chat's (iOS 2026-11-24).
        modifier = Modifier
            .size(44.dp)
            .iosGlass(cornerRadius = 14.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
    ) {
        content()
    }
}

/** SF Symbols' arrow.up.circle.fill at title (as a 1:1 chat's, iOS 2026-11-24): an accent disc
 *  (secondary while a send is in flight) with the arrow cut out of it in the glass behind. */
@Composable
private fun RoomSendGlyph(enabled: Boolean) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .background(if (enabled) KaspaTeal else LocalAppColors.current.textSecondary, CircleShape),
    ) {
        Icon(
            Icons.Default.ArrowUpward,
            contentDescription = null,
            tint = LocalAppColors.current.surface,
            modifier = Modifier.size(19.dp),
        )
    }
}

/** SF Symbols' stop.circle.fill at title: an accent disc with a square stop cut out of it, the button while a voice
 *  note records (iOS 5d533a44). */
@Composable
private fun RoomStopGlyph() {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(28.dp)
            .background(KaspaTeal, CircleShape),
    ) {
        Box(
            Modifier
                .size(10.dp)
                .background(LocalAppColors.current.surface, androidx.compose.foundation.shape.RoundedCornerShape(2.dp)),
        )
    }
}

/** SF Symbols' chevron.down at 14 semibold in the label colour, drawn as a thin open chevron -
 *  the Material arrow carries padding iOS's glyph does not. */
@Composable
private fun RoomChevronDown() {
    val color = LocalAppColors.current.textPrimary
    androidx.compose.foundation.Canvas(modifier = Modifier.size(width = 14.dp, height = 8.dp)) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(inset, inset)
            lineTo(size.width / 2f, size.height - inset)
            lineTo(size.width - inset, inset)
        }
        drawPath(
            path,
            color = color,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round,
            ),
        )
    }
}

/**
 * The "URL" annotation under [position] in a message's text, or null when the press landed off
 * every link - past the end of a line counts as off, not as the line's last character.
 */
internal fun linkAt(layout: TextLayoutResult, text: AnnotatedString, position: Offset): String? =
    annotationAt(layout, text, position, "URL")

/** The [tag] annotation under [position], or null off every one (see [linkAt]). */
private fun annotationAt(layout: TextLayoutResult, text: AnnotatedString, position: Offset, tag: String): String? {
    val line = layout.getLineForVerticalPosition(position.y)
    if (position.y < layout.getLineTop(line) || position.y > layout.getLineBottom(line)) return null
    if (position.x < layout.getLineLeft(line) || position.x > layout.getLineRight(line)) return null
    val offset = layout.getOffsetForPosition(position)
    return text.getStringAnnotations(tag, offset, offset).firstOrNull()?.item
}

/** A room bubble's @username run: its annotation holds the bare username. */
private const val ROOM_MENTION_TAG = "MENTION"

/** Someone else's message that @'s you by your username stands out: a 1.5 accent outline on the
 *  bubble (iOS PublicChatMessageRow `mentionsMe`, 2026-11-24). */
private fun Modifier.roomMentionOutline(mentionsMe: Boolean): Modifier =
    if (mentionsMe) border(1.5.dp, KaspaTeal, RoundedCornerShape(16.dp)) else this

/** "02:50", as KaChat's recording bar shows it (iOS 1b15521 `formatRecordingTime`). */
private fun formatRecordingTime(durationMs: Long): String {
    // Out of range shows "--:--" (iOS 369794e).
    if (durationMs < 0L || durationMs >= 360_000_000L) return "--:--"
    val totalSeconds = Math.round(durationMs / 1000.0)
    return "%02d:%02d".format(java.util.Locale.US, totalSeconds / 60, totalSeconds % 60)
}

/** The recording bar's ring (iOS 1b15521): a faint track and a red arc filling toward the limit
 *  from the top, 20 across with a 3 stroke, easing a second at a time. */
@Composable
private fun RoomRecordingRing(fraction: Float) {
    val track = LocalAppColors.current.textSecondary.copy(alpha = 0.25f)
    val red = Color.Red
    val shown by androidx.compose.animation.core.animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 1000, easing = androidx.compose.animation.core.LinearEasing),
        label = "recordingRing",
    )
    androidx.compose.foundation.Canvas(modifier = Modifier.size(20.dp)) {
        val stroke = 3.dp.toPx()
        val inset = stroke / 2
        val arcSize = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
        val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
        drawArc(track, 0f, 360f, useCenter = false, topLeft = topLeft, size = arcSize,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke))
        drawArc(red, -90f, 360f * shown, useCenter = false, topLeft = topLeft, size = arcSize,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round))
    }
}

/**
 * Plays a long voice note as one recording (iOS 1b15521 `PublicChatMultipartAudioPlayer`): every
 * part present is decoded and joined with no gap ([com.kachat.app.util.WebMOpusPartsDecoder]), so
 * the length is the total and seeking crosses parts. Parts that arrive later are picked up on the
 * next Play. Main thread only.
 */
private class RoomVoiceNotePlayer(private val context: android.content.Context) {
    var isPlaying by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
    var progress by mutableStateOf(0f)
    /** The length of the parts present (iOS `duration`). */
    var durationMs by mutableStateOf<Long?>(null)
    /** What the time under the scrubber says: where playback is, else the length. */
    var shownMs by mutableStateOf<Long?>(null)
    /** The note's shape for the waveform, as 1:1 chats draw it (iOS d089011f `waveformSamples`). */
    var waveform by mutableStateOf<List<Float>>(emptyList())

    var player: android.media.MediaPlayer? = null
    var file: java.io.File? = null
    var playbackSignature: String? = null
    var loadedSignature: String? = null
    /** A seek made before playback started: where the next Play begins. */
    var pendingSeekFraction: Float? = null

    fun start(media: android.media.MediaPlayer) {
        // One note at a time: the one playing before pauses here (iOS f954738
        // `VoicePlaybackCoordinator`). Its own player, even after a scroll detached it.
        val started = com.kachat.app.util.VoicePlaybackCoordinator.willStart(context, this) {
            runCatching { if (media.isPlaying) media.pause() }
            if (player === media) isPlaying = false
        }
        if (!started) {
            stop()
            return
        }
        runCatching { media.start() }.onFailure { stop(); return }
        isPlaying = true
    }

    fun pause() {
        runCatching { player?.pause() }
        isPlaying = false
        com.kachat.app.util.VoicePlaybackCoordinator.didStop(this)
    }

    /** A length and waveform worked out (or cached): the length stands until a player has its own. */
    fun applyInfo(info: com.kachat.app.util.VoiceNoteInfoCache.Info) {
        waveform = info.waveform
        if (player != null) return
        durationMs = info.durationMs
        if (!isPlaying) shownMs = info.durationMs
    }

    fun stop() {
        com.kachat.app.util.VoicePlaybackCoordinator.didStop(this)
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playbackSignature = null
        file?.delete()
        file = null
        isPlaying = false
        progress = 0f
        pendingSeekFraction = null
        shownMs = durationMs
    }

    /** The scrubber: 0...1 across the whole note. */
    fun seek(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        progress = clamped
        val media = player
        if (media != null) {
            val target = (clamped * media.duration).toInt()
            runCatching { media.seekTo(target) }
            shownMs = target.toLong()
        } else {
            pendingSeekFraction = clamped
            durationMs?.let { shownMs = (clamped * it).toLong() }
        }
    }
}

/**
 * The one bubble of a long voice note in a room (iOS 1b15521 `PublicChatVoiceNoteBubble`): play,
 * one scrubber across every part, the total length, and while parts are still on their way,
 * "Receiving… 7 of 12". A note still playing when its bubble scrolls out plays on
 * ([VoicePlayback]), as a single voice note's does.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RoomVoiceNoteBubble(
    note: com.kachat.app.util.BroadcastVoiceNote,
    isMine: Boolean,
    onLongPress: () -> Unit,
    onDoubleClick: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Changes whenever a part arrives (iOS `PublicChatVoiceNoteInput.signature`); a part going
    // from Sending to Sent keeps its content, so it doesn't.
    val signature = remember(note.parts) { note.parts.joinToString(",") { it.content.length.toString() } }
    // The parts present, in index order, as their WebM files.
    val parts by produceState<List<ByteArray>?>(null, signature) {
        val contents = note.parts.map { it.content }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            contents.mapNotNull { content ->
                com.kachat.app.util.VoiceMessage.parseOrNull(content)?.let { voice ->
                    runCatching {
                        android.util.Base64.decode(com.kachat.app.util.VoiceMessage.base64Payload(voice), android.util.Base64.DEFAULT)
                    }.getOrNull()
                }
            }
        }
    }
    val player = remember { RoomVoiceNotePlayer(context.applicationContext) }
    val playbackKey = "voicenote:${note.key}"

    // A note left playing when its bubble scrolled out is taken back; anything else is released
    // when the bubble goes.
    DisposableEffect(playbackKey) {
        VoicePlayback.adopt(playbackKey)?.let { (media, file) ->
            player.player = media
            player.file = file
            player.playbackSignature = signature
            media.setOnCompletionListener { player.stop() }
            player.isPlaying = runCatching { media.isPlaying }.getOrDefault(false)
            player.durationMs = runCatching { media.duration.toLong() }.getOrNull()
        }
        onDispose {
            val media = player.player
            if (media != null && runCatching { media.isPlaying }.getOrDefault(false)) {
                VoicePlayback.detach(playbackKey, media, player.file)
                player.player = null
                player.file = null
            } else {
                player.stop()
            }
        }
    }

    // The length and waveform of the parts present, again whenever a part arrives (unless
    // playing). From VoiceNoteInfoCache when this note was read before; otherwise the parts are
    // decoded once off the main thread, as a 1:1 voice note's are, and cached, so a bubble
    // scrolling back in costs nothing (iOS d089011f `preload`).
    val infoKey = remember(signature) { "room|" + com.kachat.app.util.VoiceNoteDurationCache.key(note.parts.map { it.content }) }
    LaunchedEffect(signature, parts) {
        val present = parts ?: return@LaunchedEffect
        if (player.loadedSignature == signature || player.isPlaying) return@LaunchedEffect
        player.loadedSignature = signature
        com.kachat.app.util.VoiceNoteInfoCache.info(infoKey)?.let { info ->
            player.applyInfo(info)
            player.isLoading = false
            return@LaunchedEffect
        }
        player.isLoading = player.durationMs == null
        val info = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            com.kachat.app.util.VoiceNoteReading.run { roomVoiceNoteInfo(context.cacheDir, present) }
                ?.also { com.kachat.app.util.VoiceNoteInfoCache.store(infoKey, it) }
        }
        if (player.loadedSignature != signature) return@LaunchedEffect
        if (info != null) {
            player.applyInfo(info)
        } else {
            // Didn't decode: the length from the packets, and the placeholder shape.
            if (player.waveform.isEmpty()) {
                player.waveform = List(com.kachat.app.util.VoiceWaveform.DEFAULT_BARS) { com.kachat.app.util.VoiceWaveform.PLACEHOLDER }
            }
            val length = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                com.kachat.app.util.VoiceNoteDurationCache.durationMs(infoKey) {
                    com.kachat.app.util.WebMOpusPartsDecoder.durationMs(present)
                }
            }
            if (player.loadedSignature == signature && length > 0) {
                player.durationMs = length
                if (player.player == null) player.shownMs = length
            }
        }
        player.isLoading = false
    }

    // Where playback is, ten times a second.
    LaunchedEffect(player.isPlaying) {
        while (player.isPlaying) {
            val media = player.player ?: break
            runCatching {
                val duration = media.duration
                val position = media.currentPosition
                if (duration > 0) player.progress = position.toFloat() / duration
                player.shownMs = position.toLong()
            }
            delay(100)
        }
    }

    val toggle: () -> Unit = toggle@{
        if (player.isPlaying) {
            player.pause()
            return@toggle
        }
        // Paused on the same parts: carry on from there.
        val existing = player.player
        if (existing != null && player.playbackSignature == signature) {
            player.pendingSeekFraction?.let { fraction ->
                runCatching { existing.seekTo((fraction * existing.duration).toInt()) }
                player.pendingSeekFraction = null
            }
            player.start(existing)
            return@toggle
        }
        val present = parts ?: return@toggle
        val seek = player.pendingSeekFraction
        player.stop()
        player.pendingSeekFraction = seek
        player.isLoading = true
        scope.launch {
            val out = java.io.File(context.cacheDir, "voice_note_playback_${System.nanoTime()}.wav")
            val decoded = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    com.kachat.app.util.WebMOpusPartsDecoder.decodePartsToWav(present, out)?.also { parts ->
                        // the shape too, unless this note's is known (iOS: `waveformSamples = decoded.waveform`)
                        if (com.kachat.app.util.VoiceNoteInfoCache.info(infoKey) == null) {
                            com.kachat.app.util.VoiceWaveform.ofWav(parts.file, ROOM_VOICE_SAMPLE_RATE)?.let { bars ->
                                com.kachat.app.util.VoiceNoteInfoCache.store(infoKey, com.kachat.app.util.VoiceNoteInfoCache.Info(parts.durationMs, bars))
                            }
                        }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                out.delete()
                throw e
            } catch (e: Exception) {
                android.util.Log.w("RoomVoiceNoteBubble", "Could not decode the voice note", e)
                null
            }
            player.isLoading = false
            if (decoded == null) {
                out.delete()
                return@launch
            }
            try {
                val media = android.media.MediaPlayer()
                media.setDataSource(decoded.file.absolutePath)
                media.prepare()
                media.setOnCompletionListener { player.stop() }
                player.player = media
                player.file = decoded.file
                player.playbackSignature = signature
                player.durationMs = decoded.durationMs
                com.kachat.app.util.VoiceNoteInfoCache.info(infoKey)?.let { player.waveform = it.waveform }
                player.pendingSeekFraction?.let { fraction ->
                    media.seekTo((fraction * media.duration).toInt())
                    player.pendingSeekFraction = null
                }
                player.start(media)
            } catch (e: Exception) {
                android.util.Log.w("RoomVoiceNoteBubble", "Could not play the voice note", e)
                player.stop()
                decoded.file.delete()
            }
        }
    }

    val foreground = if (isMine) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary
    val secondary = if (isMine) foreground.copy(alpha = 0.8f) else LocalAppColors.current.textSecondary
    Row(
        modifier = Modifier
            .widthIn(min = 180.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(roomBubbleColor(isMine))
            .combinedClickable(onClick = {}, onLongClick = onLongPress, onDoubleClick = onDoubleClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clickable(enabled = !player.isLoading && parts != null, onClick = toggle),
        ) {
            if (player.isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = foreground)
            } else {
                Icon(
                    if (player.isPlaying) Icons.Filled.PauseCircle else Icons.Filled.PlayCircle,
                    contentDescription = if (player.isPlaying) stringResource(R.string.kpui_pause) else stringResource(R.string.kpui_play),
                    tint = if (isMine) foreground else KaspaTeal,
                    modifier = Modifier.size(32.dp),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // As a 1:1 voice note draws it (iOS d089011f): the waveform, dragged to scrub across
            // every part; a tap seeks too. Its start is on the left in every language, where the finger's place is counted
            // from (iOS 5.7, audit 2026-12-31).
            com.kachat.app.ui.theme.LeftToRight { RoomVoiceWaveform(
                samples = player.waveform,
                progress = player.progress,
                isMine = isMine,
                modifier = Modifier
                    // dragged to scrub, never to reply (iOS 0cfb9cd4)
                    .keepsReplySlideOff()
                    .height(24.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            if (size.width <= 0) return@awaitEachGesture
                            down.consume()
                            player.seek(down.position.x / size.width)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) break
                                change.consume()
                                player.seek(change.position.x / size.width)
                            }
                        }
                    },
            ) }
            Text(
                com.kachat.app.util.VoiceMessage.formatDuration((player.shownMs ?: player.durationMs ?: 0L).toInt()),
                color = secondary,
                fontSize = 12.sp,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            )
            if (!note.isComplete) {
                Text(
                    stringResource(R.string.pc_room_voice_receiving, note.parts.size, note.count),
                    color = secondary,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

/** The room's sample rate for voice notes as [com.kachat.app.util.WebMOpusPartsDecoder] writes
 *  them (24 kHz mono). */
private const val ROOM_VOICE_SAMPLE_RATE = 24_000

/** A voice note's length and waveform, its parts decoded once to a file that goes at once (iOS
 *  d089011f `preload`). Null when nothing decodes. Heavy: off the main thread. */
private fun roomVoiceNoteInfo(cacheDir: java.io.File, parts: List<ByteArray>): com.kachat.app.util.VoiceNoteInfoCache.Info? {
    if (parts.isEmpty()) return null
    val out = java.io.File(cacheDir, "voice_note_info_${System.nanoTime()}.wav")
    return try {
        val decoded = com.kachat.app.util.WebMOpusPartsDecoder.decodePartsToWav(parts, out) ?: return null
        val bars = com.kachat.app.util.VoiceWaveform.ofWav(decoded.file, ROOM_VOICE_SAMPLE_RATE) ?: return null
        com.kachat.app.util.VoiceNoteInfoCache.Info(decoded.durationMs, bars)
    } catch (e: Exception) {
        android.util.Log.w("RoomVoiceNoteBubble", "Could not read the voice note", e)
        null
    } finally {
        out.delete()
    }
}

/**
 * The waveform 1:1 voice notes draw (iOS `WaveformView`): 3 dp bars 2 dp apart from the leading
 * edge, each its sample's share of the height (4 dp at least), the played ones solid. A note
 * whose shape isn't known yet draws 40 bars at 0.3.
 */
@Composable
private fun RoomVoiceWaveform(samples: List<Float>, progress: Float, isMine: Boolean, modifier: Modifier = Modifier) {
    val shown = samples.ifEmpty { List(com.kachat.app.util.VoiceWaveform.DEFAULT_BARS) { com.kachat.app.util.VoiceWaveform.PLACEHOLDER } }
    val outgoing = LocalAppColors.current.onOutgoingBubble
    val played = if (isMine) outgoing else KaspaTeal
    val unplayed = if (isMine) outgoing.copy(alpha = 0.5f) else Color.Gray.copy(alpha = 0.4f)
    val barWidth = 3.dp
    val spacing = 2.dp
    androidx.compose.foundation.Canvas(modifier.width(barWidth * shown.size + spacing * (shown.size - 1))) {
        val bar = barWidth.toPx()
        val gap = spacing.toPx()
        val minHeight = 4.dp.toPx()
        shown.forEachIndexed { index, amplitude ->
            val height = maxOf(minHeight, amplitude * size.height)
            val isPlayed = index.toFloat() / shown.size < progress
            drawRoundRect(
                color = if (isPlayed) played else unplayed,
                topLeft = Offset(index * (bar + gap), (size.height - height) / 2),
                size = androidx.compose.ui.geometry.Size(bar, height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(bar / 2, bar / 2),
            )
        }
    }
}

/** The sender whose avatar was tapped in a room, with the message for Report; non-null presents
 *  [RoomSenderActionsSheet]. */
private data class RoomSenderSheetTarget(
    val address: String,
    val isOwnMessage: Boolean,
    val messageId: String = "",
    val messageText: String = "",
)

/**
 * What a tapped avatar offers in a room (iOS 4b37172c `PublicChatChannelView.senderChoices`, owner
 * 2026-12-05: the app's panel in the middle; a half sheet before, iOS 148a5331): View Profile (their
 * User Info; yours, the Profile tab: iOS 5d9bb760), Send Kaspa, Copy Address, Hide User, Report and
 * Block, each with a line saying what it does, Cancel last. The name and address are
 * its title. No Open Chat, as on iPhone. [onDismiss] runs before the choice's own callback.
 */
@Composable
private fun RoomSenderActionsSheet(
    address: String,
    displayName: String,
    isOwnMessage: Boolean,
    onDismiss: () -> Unit,
    onViewProfile: () -> Unit,
    onPayInKaspa: () -> Unit,
    onCopyAddress: () -> Unit,
    onHide: () -> Unit,
    hideSubtitle: String,
    onReport: () -> Unit,
    onBlock: () -> Unit,
) {
    val choices = buildList {
        add(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.view_profile), Icons.Default.Person,
                // iOS 5d9bb760: View Profile opens User Info now
                hint = stringResource(R.string.their_profile_kachat_name_address), showsHint = true, action = onViewProfile,
            )
        )
        if (!isOwnMessage) {
            add(
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.chats_send_kaspa), Icons.Default.Person,
                    hint = stringResource(R.string.pc_sender_send_kaspa_subtitle), image = R.drawable.ic_kaspa_logo,
                    showsHint = true, action = onPayInKaspa,
                )
            )
        }
        add(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.copy_address), Icons.Default.ContentCopy,
                hint = stringResource(R.string.pc_sender_copy_address_subtitle), showsHint = true, action = onCopyAddress,
            )
        )
        if (!isOwnMessage) {
            add(
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.hide_user), Icons.Default.VisibilityOff,
                    hint = hideSubtitle, isDestructive = true, showsHint = true, action = onHide,
                )
            )
            add(
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.pc_report), Icons.Default.Flag,
                    hint = stringResource(R.string.pc_report_subtitle), isDestructive = true, showsHint = true, action = onReport,
                )
            )
            add(
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.pc_block_name, displayName), Icons.Default.Block,
                    hint = stringResource(R.string.s561_block_hint), isDestructive = true, showsHint = true, action = onBlock,
                )
            )
        }
        add(com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true))
    }
    com.kachat.app.ui.components.PanelQuestion(
        question = com.kachat.app.ui.components.PanelMenu.Question(
            if (isOwnMessage) stringResource(R.string.pc_you) else displayName,
            address,
        ),
        choices = choices,
        onDone = onDismiss,
    )
}

/** One row's entry of a room-wide map, read so the row recomposes only when ITS entry changes,
 *  not on every change to the map (audit 2026-11-27 Smoothness S5). */
@Composable
private fun <K, V> State<Map<K, V>>.roomEntry(key: K?): V? {
    val entry by remember(this, key) { derivedStateOf { key?.let { value[it] } } }
    return entry
}

/** Whether a room-wide set holds [key], read as [roomEntry] is. */
@Composable
private fun <K> State<Set<K>>.roomHolds(key: K): Boolean {
    val held by remember(this, key) { derivedStateOf { key in value } }
    return held
}
