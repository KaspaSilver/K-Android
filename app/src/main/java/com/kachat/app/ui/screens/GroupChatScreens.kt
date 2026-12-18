package com.kachat.app.ui.screens

import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.UserFacingError
import com.kachat.app.R
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.unit.Dp
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.PersonRemove
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.kachat.app.ui.components.messageHold
import com.kachat.app.ui.components.rememberMessageHold
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.kachat.app.models.liveNameFor
import com.kachat.app.models.GroupMember
import com.kachat.app.models.displayName
import com.kachat.app.models.avatarFallbackText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.graphics.vector.ImageVector
import com.kachat.app.repository.ChatRepository
import com.kachat.app.repository.GroupMessage
import com.kachat.app.repository.isSystemMessage
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ChatTimeFormat
import com.kachat.app.util.ImageMessage
import com.kachat.app.util.rememberCameraCaptureLauncher
import com.kachat.app.util.MessageReply
import com.kachat.app.util.TextLinkify
import com.kachat.app.util.VoiceMessage
import com.kachat.app.viewmodels.ChatViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.kachat.app.util.ImagePrep
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaUnit
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.filled.Notifications

// Shared, reused across every parseGroupMembers call. Allocating a fresh Gson + TypeToken per call
// (the old behaviour) was measurable: parseGroupMembers runs inside chat-list item builders and per
// message bubble, i.e. on hot recomposition paths - see the memoized call sites.
private val groupMembersGson = com.google.gson.Gson()
private val groupMembersType = object : com.google.gson.reflect.TypeToken<List<GroupMember>>() {}.type

private val groupPhotoCache = android.util.LruCache<String, android.graphics.Bitmap>(32)

/** Decodes an admin-set group photo (hex of a compressed JPEG) into a Bitmap, or null. */
fun decodeGroupPhotoHex(photoHex: String?): android.graphics.Bitmap? {
    if (photoHex.isNullOrEmpty()) return null
    return try {
        // Hex digits in pairs only (iOS 83806b3d): anything else is no photo, not stray bytes.
        val bytes = com.kachat.app.util.KasiaCipher.hexBytes(photoHex) ?: return null
        // Any admin sets this photo, so its claimed size is not trusted (see SafeBitmapDecode).
        com.kachat.app.util.SafeBitmapDecode.decode(bytes, maxDimension = 512)
    } catch (e: Exception) { null }
}

/** Group avatar: the admin-set photo when present, else the generic Groups glyph. Used in the
 *  group list, the thread header, and Group Info so a group looks the same everywhere.
 *  [initialOf] (Group Info's header) draws iOS's fallback there instead: the name's initial in
 *  the accent on a 20% accent disc. */
@Composable
fun GroupAvatar(photoHex: String?, size: Dp, modifier: Modifier = Modifier, initialOf: String? = null) {
    // Off the main thread and kept app-wide, like contact backup photos (see ContactAvatar).
    val decoded by produceState(initialValue = photoHex?.let { groupPhotoCache.get(it) }, photoHex) {
        val hex = photoHex
        if (hex.isNullOrEmpty()) { value = null; return@produceState }
        groupPhotoCache.get(hex)?.let { value = it; return@produceState }
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { decodeGroupPhotoHex(hex) }
            ?.also { groupPhotoCache.put(hex, it) }
    }
    val bitmap = decoded
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(if (initialOf != null && bitmap == null) KaspaTeal.copy(alpha = 0.2f) else LocalAppColors.current.surface),
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (initialOf != null) {
            // iOS: String(group.name.prefix(1)).uppercased() at 32 semibold for the 76 header.
            Text(
                text = initialOf.take(1).uppercase(),
                color = KaspaTeal,
                fontSize = (size.value * 32f / 76f).sp,
                fontWeight = FontWeight.SemiBold,
            )
        } else {
            Icon(Icons.Default.Groups, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(size * 0.5f))
        }
    }
}

/** Parses a [com.kachat.app.models.GroupEntity]'s stored roster JSON, or empty on failure - shared by every screen below instead of each re-implementing the same try/catch. */
fun parseGroupMembers(group: com.kachat.app.models.GroupEntity): List<GroupMember> {
    return try {
        groupMembersGson.fromJson<List<GroupMember>>(group.membersJson, groupMembersType) ?: emptyList()
    } catch (e: Exception) {
        emptyList()
    }
}

/**
 * `@mention` support for group chat - no protocol/wire-format change: a mention is embedded in
 * the plaintext as `@{fullKaspaAddress}` (unambiguous - real addresses always carry a
 * `kaspa:`/`kaspatest:` prefix, so this can't collide with someone typing a literal "@word"),
 * swapped for the mentioned member's resolved display name only at render time. Mirrors iOS's
 * `GroupMentionCodec` exactly.
 */
object GroupMentionCodec {
    /** Every member's `@username` / `@username.kachat` in [text] as `@<their address>` - the
     *  mentions the composer's @ suggestions insert (iOS 2026-11-24 `encodeMentions`). Members
     *  with no username can't be mentioned. */
    fun encodeUsernames(text: String, members: List<GroupMember>): String {
        val named = HashMap<String, String>()
        for (member in members) {
            val handle = com.kachat.app.util.UsernameMention.handle(member.address) ?: continue
            named[com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(handle)] = member.address
        }
        return com.kachat.app.util.UsernameMention.encodeGroupMentions(text, named)
    }

    fun decodeForDisplay(text: String, members: List<GroupMember>, resolveDisplayName: (String) -> String): String {
        // Every mention is "@kaspa:..." / "@kaspatest:...". Rows decode often, sometimes a photo
        // or voice note's base64: one scan, not a name lookup and a full replace per member
        // (iOS 85c7967).
        if (!text.contains("@kaspa")) return text
        var result = text
        for (member in members) {
            val name = resolveDisplayName(member.address)
            if (name.isBlank()) continue
            result = result.replace("@${member.address}", "@$name")
        }
        return result
    }

    /** Whether raw group [text] @mentions any of [members] (their `@address` token is in it; iOS
     *  `GroupMessageBubbleRow.mentionedMembers` non-empty). Most messages have no "@kaspa" at all
     *  and answer at once (iOS d089011f). */
    fun mentionsAnyMember(text: String, members: List<GroupMember>): Boolean {
        if (!text.contains("@kaspa")) return false
        return members.any { text.contains("@${it.address}") }
    }
}

/** More than this many "@" mention matches and the inline suggestion list scrolls instead of
 *  growing taller - see its usage below. */
private const val visibleMentionRows = 5
/** Approximate single-row height (14sp text + 8dp vertical padding on each side) used to size the
 *  mention list's scroll cap to exactly `visibleMentionRows` rows - doesn't need to be
 *  pixel-perfect, it's just clipping the scrollable area. */
private val mentionRowHeight = 38.dp

/**
 * Group chat thread — mirrors 1:1 chat's look (avatars, "+" send-mode menu, photo/audio bubbles
 * via the same [ImageBubble]/[AudioBubble]/[ImageMessage]/[VoiceMessage] components 1:1 chat
 * uses) with one deliberate difference: no in-thread payments (the group protocol has no
 * shared-wallet/escrow concept, same reason broadcast rooms don't support them - "Pay in Kaspa"
 * isn't in the "+" menu here). Kotlin/Compose port of iOS KaChat's `GroupChatDetailView.swift`.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupChatThreadScreen(
    navController: NavController,
    groupId: String,
    chatViewModel: ChatViewModel = hiltViewModel(),
    walletViewModel: com.kachat.app.viewmodels.WalletViewModel = hiltViewModel(),
    settingsViewModel: com.kachat.app.viewmodels.SettingsViewModel = hiltViewModel(),
    connectionViewModel: com.kachat.app.viewmodels.ConnectionViewModel = hiltViewModel()
) {
    // Opened with the Chats filter hiding it (a notification): the filter goes back to All (iOS db9dc228).
    LaunchedEffect(Unit) { ChatsFilterRoute.opened = ChatsListFilter.GROUPS }
    val myAddress by walletViewModel.address.collectAsState()
    // Zero-balance funding gate — same behavior as the 1:1 chat thread (confirmed 0 KAS only,
    // on-entry refresh + 10s re-poll while gated); see ZeroBalanceFundingUi.kt.
    val fundingGate = rememberZeroBalanceFundingGate()
    val groups by chatViewModel.groups.collectAsState()
    val group = groups.firstOrNull { it.groupId == groupId }
    // Each flow is remembered: built inline, a new instance on every recomposition restarted its
    // collection, re-reading and re-decrypting the whole group history for nothing.
    val groupMessagesFlow = remember(groupId) { chatViewModel.getGroupMessages(groupId) }
    // The thread's queries stop with the app in the background (audit 2026-11-25 R6).
    val allGroupMessages by groupMessagesFlow.collectAsStateWhileStarted(initial = emptyList())
    // Long voice notes' and multi-part photos' parts (iOS 7c5c22e3), keyed by (group, sender,
    // tag id): each shows as one row, its earliest part; the other parts are left out.
    val mediaPartGroups = remember(allGroupMessages) {
        com.kachat.app.util.VoicePartGrouping.group(allGroupMessages, com.kachat.app.repository.GroupMessagePartAccessors)
    }
    val messages = remember(allGroupMessages, mediaPartGroups) {
        if (mediaPartGroups.hiddenTxIds.isEmpty()) allGroupMessages else allGroupMessages.filterNot { it.txId in mediaPartGroups.hiddenTxIds }
    }
    val groupReactionsFlow = remember(groupId) { chatViewModel.getGroupReactions(groupId) }
    val groupReactions by groupReactionsFlow.collectAsStateWhileStarted(initial = emptyList())
    val groupReactionsByTxId = remember(groupReactions) { groupReactions.groupBy { it.targetTxId } }
    // The one ChatViewModel serves every group: a reply, edit or staged photo started in another
    // group is never shown or sent here.
    val anyGroupReplyingTo by chatViewModel.groupReplyingTo.collectAsState()
    val groupReplyingTo = anyGroupReplyingTo?.takeIf { it.groupId == groupId }
    // The newest edit per message (see MessageEdit) - applied to the bubble as it is drawn.
    val groupEditsFlow = remember(groupId) { chatViewModel.getGroupEdits(groupId) }
    val groupEdits by groupEditsFlow.collectAsStateWhileStarted(initial = emptyList())
    val acceptedContacts by chatViewModel.acceptedContactAddresses.collectAsState()
    val groupEditsByTxId = remember(groupEdits) { groupEdits.associateBy { it.targetTxId } }
    // Reply quotes show the stored original (with its edit), never the envelope's claim (iOS
    // 1c54aa68 `storedReplyOriginal`, audit 2026-12-10-3 M2): the loaded thread first, else the store.
    val groupMessagesByTxId = remember(allGroupMessages) { allGroupMessages.associateBy { it.txId } }
    val withEdit: (GroupMessage) -> GroupMessage = { original ->
        groupEditsByTxId[original.txId]?.let { original.copy(content = com.kachat.app.util.MessageEdit.apply(it.text, original.content)) } ?: original
    }
    val anyGroupEditingMessage by chatViewModel.groupEditingMessage.collectAsState()
    val groupEditingMessage = anyGroupEditingMessage?.takeIf { it.groupId == groupId }
    // Merged contact+KNS maps: group members are usually not saved contacts, so their avatar/KNS
    // name come from the address-keyed KNS cache, not just contact rows (see the VM's
    // groupMemberAvatarsByAddress/groupMemberNamesByAddress). This is what makes group chats show
    // avatars + KNS names instead of raw addresses.
    val contactAvatarsByAddress by chatViewModel.groupMemberAvatarsByAddress.collectAsState()
    val contactAliasesByAddress by chatViewModel.groupMemberNamesByAddress.collectAsState()
    // Address Book names show in mentions too: the bubbles' memo follows them (iOS
    // `GroupDisplayNamesRevision`, audit 2026-11-24 #10).
    val groupAddressBookEntries = rememberAddressBookEntries()
    val anyPendingPhotoUri by chatViewModel.groupPendingPhotoUri.collectAsState()
    val pendingPhotoUri = anyPendingPhotoUri?.takeIf { chatViewModel.groupPendingPhotoBelongsTo(groupId) }
    // An animated GIF going on chain: "GIF Quality", its tiers GIFs, a GIF badge (iOS d7c56280).
    val pendingPhotoIsGif by chatViewModel.groupPendingPhotoIsGif.collectAsState()
    val nextcloudStaged by chatViewModel.groupNextcloudStaged.collectAsState()
    val voiceRecordingState by chatViewModel.groupVoiceRecordingState.collectAsState()
    val groupVoiceNoteFee by chatViewModel.groupVoiceNoteFeeSompi.collectAsState()
    // Send on an on-chain photo asks High / Medium / Low first, at the group budgets (iOS
    // 7c5c22e3 PhotoQualitySheet).
    var showPhotoQualitySheet by remember { mutableStateOf(false) }
    val groupPhotoTierFees by chatViewModel.groupPhotoTierFees.collectAsState()
    val photoPrepFailedUri by chatViewModel.groupPhotoTierFailed.collectAsState()
    // the quality question is asked with the photo's speed below (iOS 7d3fc478)
    val showFeeEstimate by settingsViewModel.showFeeEstimate.collectAsState()
    val estimatedFeeRaw by chatViewModel.groupEstimatedFeeSompi.collectAsState()
    val estimatedFee = estimatedFeeRaw
    val isEstimatingFee by chatViewModel.groupIsEstimatingFee.collectAsState()
    val networkFeeRate by chatViewModel.networkFeeRate.collectAsState()
    val feeRateOverride by chatViewModel.feeRateOverride.collectAsState()
    // What was typed here last time, exactly as 1:1 chats do (iOS 360e5d2).
    val draftState = remember(groupId) {
        val saved = chatViewModel.groupDraft(groupId)
        mutableStateOf(TextFieldValue(saved, TextRange(saved.length)))
    }
    // Written freely, but read in only three kinds of place, so a keystroke doesn't recompose
    // this screen (message list and header included - iOS 0977a5b): the text field, inside
    // ComposerTextScope; lambdas that run on a tap; and draftIsEmpty, which changes on the first
    // and last character, not on every one. The draft/fee sync below reads it in a snapshotFlow.
    var draft by draftState
    val draftIsEmpty by remember(draftState) { derivedStateOf { draftState.value.text.isEmpty() } }
    // The payment request in the text being typed, previewed above the field (iOS bfe9f022). Only
    // when the request itself changes, like draftIsEmpty, so typing stays cheap.
    val composerPaymentRequest by remember(draftState) {
        derivedStateOf { (KaChatLink.findFirst(draftState.value.text)?.ref as? KaChatLinkRef.PaymentRequest)?.request }
    }
    // The text the field itself last reported, so the sync below can tell a keystroke (the fee
    // preview waits for a pause) from text set by code (priced at once).
    val lastTypedDraft = remember(groupId) { arrayOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    /** The composer's + panel, as in 1:1 (iOS 1de489f0, owner 2026-12-03). */
    val plusPanel = remember { com.kachat.app.ui.components.PanelMenu() }
    val plusFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    // On chain or via Nextcloud is asked in the + panel itself now (iOS 4b37172c; a half sheet before).
    // The sender whose avatar was tapped. One sheet serves every row - the parent presents it
    // for whichever sender was tapped, rather than a menu attached to each avatar in the list.
    var senderSheetTarget by remember { mutableStateOf<SenderSheetTarget?>(null) }
    // "Send from Nextcloud" — only offered when a Nextcloud account is connected (Settings >
    // Storage > Nextcloud). Picking a file sends its public share link as a normal group text
    // message, which recipients' link-preview cards render as tappable media. Matches 1:1 chat.
    val nextcloudAccount by chatViewModel.nextcloud.account.collectAsState()
    var showNextcloudPicker by remember { mutableStateOf(false) }
    // a picked share link lands in the composer with the keyboard up (iOS `stageNextcloudLink`: isMessageFocused = true)
    val nextcloudPickFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    var nextcloudPicks by remember { mutableStateOf(0) }
    LaunchedEffect(nextcloudPicks) {
        if (nextcloudPicks > 0) {
            androidx.compose.runtime.withFrameNanos { }
            runCatching { nextcloudPickFocus.requestFocus() }
        }
    }
    // Local-only multi-select for deleting individual messages (never the whole group - see
    // GroupChatInfoScreen's delete for that) - toggled from the top bar's "Select" action.
    var isSelectingMessages by remember { mutableStateOf(false) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteMessagesConfirmation by remember { mutableStateOf(false) }
    // @mention inline autocomplete - the text typed after an unclosed "@" at the cursor, or null
    // when the cursor isn't currently in a mention context. See detectMentionQuery/mentionCandidates.
    var mentionQuery by remember { mutableStateOf<String?>(null) }
    val groupMembers = remember(group?.membersJson) { group?.let(::parseGroupMembers) ?: emptyList() }
    val resolveDisplayName: (String) -> String = { address ->
        contactAliasesByAddress.liveNameFor(address)
            ?: groupMembers.firstOrNull { it.address == address }?.displayName?.takeIf { it.isNotBlank() }
            ?: KaspaAddress.shortDisplay(address)
    }
    // Members mentionable via the inline "@" autocomplete: those with a .kachat username (owner,
    // 2026-11-24: you can @ someone only if they have one), whose username starts with what's
    // typed after the "@", yourself left out, sorted, 30 at most (iOS mentionCandidates(for:)).
    val mentionCandidates: (String) -> List<Pair<GroupMember, String>> = { query ->
        val typed = com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(query)
        groupMembers.mapNotNull { member ->
            if (member.address.equals(myAddress, ignoreCase = true)) return@mapNotNull null
            val handle = com.kachat.app.util.UsernameMention.handle(member.address) ?: return@mapNotNull null
            if (typed.isNotEmpty() && !com.kachat.app.services.kachatnames.KachatNames.Codec.normalize(handle).startsWith(typed)) return@mapNotNull null
            member to handle
        }.sortedBy { it.second }.take(30)
    }
    // Range of the unclosed "@query" run ending at the cursor (a collapsed selection), if any -
    // mirrors iOS's ComposerTextView.Coordinator.mentionTokenRange exactly.
    val detectMentionQuery: (TextFieldValue) -> String? = { value ->
        val cursor = value.selection
        if (!cursor.collapsed) {
            null
        } else {
            var start = cursor.start
            while (start > 0 && !value.text[start - 1].isWhitespace()) {
                start--
            }
            if (start < cursor.start && value.text[start] == '@') {
                value.text.substring(start + 1, cursor.start)
            } else {
                null
            }
        }
    }
    val insertMention: (String) -> Unit = { domain ->
        val cursor = draft.selection.start
        var start = cursor
        while (start > 0 && !draft.text[start - 1].isWhitespace()) {
            start--
        }
        val newText = draft.text.replaceRange(start, cursor, "@$domain ")
        draft = TextFieldValue(newText, TextRange(start + domain.length + 2))
        mentionQuery = null
    }
    // Above MessageFeeLimit.MAX_SOMPI the editor refuses; above WARN_SOMPI it asks first (iOS
    // 83806b3d). Messages don't ask for a fingerprint, so this is their guard.
    var showFeeTooHigh by remember { mutableStateOf(false) }
    var pendingHighFeeSompi by remember { mutableStateOf<Long?>(null) }
    val effectiveRate = feeRateOverride?.toDouble() ?: networkFeeRate
    // The composer's speeds (owner, 2026-12-08, as in a 1:1 chat; iOS 7d3fc478): the Network Fee panel under the
    // composer, the keyboard's size, for a text's, a voice note's or an on-chain photo's fee. One set per group: a
    // swap starts over (audit 2026-12-08 L8, -4 M5).
    val feeSpeeds = remember(groupId) { MessageFeeSpeeds() }
    /** The on-chain photo's quality (asked as soon as it's picked) shown in a pill over it (owner, 2026-12-08). */
    var pendingPhotoTier by remember(groupId) { mutableStateOf<com.kachat.app.util.PhotoTier?>(null) }
    var sendAfterQuality by remember(groupId) { mutableStateOf(false) }
    /** Send with a speed while the text's fee was still being worked out: the text it was tapped with, sent once a
     *  current estimate is there (iOS 7612c310 `sendAfterEstimateText`, audit 2026-12-08-6 M2, as 1:1's). */
    var groupSendAfterEstimateText by remember(groupId) { mutableStateOf<String?>(null) }
    val groupCouldntReachNetwork = stringResource(R.string.covuibb_couldnt_reach)
    val photoGoesOnChain = pendingPhotoUri != null &&
        nextcloudStaged.let { it == null || it.phase is ChatViewModel.NextcloudStagedMedia.Phase.Failed }
    val textFeeTyped = feeRateOverride != null
    val feeSubject = when {
        photoGoesOnChain -> MessageFeeSpeeds.Subject.PHOTO
        voiceRecordingState.isActive -> MessageFeeSpeeds.Subject.VOICE
        else -> MessageFeeSpeeds.Subject.TEXT
    }
    /** Each subject's own fee at the network's rate: what its speeds multiply (a typed text fee divided back out,
     *  audit 2026-12-08-2 M1). */
    val feeBaseOf: (MessageFeeSpeeds.Subject) -> Long? = { subject ->
        when (subject) {
            MessageFeeSpeeds.Subject.PHOTO -> pendingPhotoTier?.let { groupPhotoTierFees[it] }
            MessageFeeSpeeds.Subject.VOICE -> if (voiceRecordingState.viaNextcloud) estimatedFeeRaw else groupVoiceNoteFee
            MessageFeeSpeeds.Subject.TEXT -> estimatedFeeRaw?.let { fee ->
                feeRateOverride?.let { com.kachat.app.util.FeeSpeed.baseFromFee(fee, it.toDouble(), networkFeeRate) } ?: fee
            }
        }
    }
    /** The fee the pill and the panel show: at the speed, or the typed text fee. */
    val panelFeeSompi: Long? = when (feeSubject) {
        MessageFeeSpeeds.Subject.PHOTO -> feeBaseOf(feeSubject)?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.photoScale) }
        MessageFeeSpeeds.Subject.VOICE -> feeBaseOf(feeSubject)?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.voiceScale) }
        MessageFeeSpeeds.Subject.TEXT -> if (textFeeTyped) estimatedFeeRaw else estimatedFeeRaw?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.textScale) }
    }
    // The fee pill's Save, once it passed the cap: the typed fee as a rate on the text's mass; it replaces the speed
    // only once accepted (audit 2026-12-08-2 L2).
    val applyGroupFeeOverride: (Long) -> Unit = { desiredFeeSompi ->
        val currentFeeSompi = estimatedFeeRaw ?: 0L
        if (currentFeeSompi > 0 && effectiveRate > 0) {
            val impliedMass = currentFeeSompi / effectiveRate
            chatViewModel.setFeeRateOverride(kotlin.math.ceil(desiredFeeSompi / impliedMass).toLong(), com.kachat.app.util.ConversationOwnership.group(groupId))
        } else {
            chatViewModel.setFeeRateOverride(null)
        }
        feeSpeeds.typedFeeAccepted()
    }
    /** The fee pill: the Network Fee panel takes the keyboard's place (iOS 7d3fc478 `openFeePanel`). */
    val openFeeEditor: (Long) -> Unit = {
        // The shown fee may lag the text by a pause (see TypingFeeGate): price the exact text now.
        chatViewModel.refreshGroupFeePreview()
        plusFocusManager.clearFocus()
        feeSpeeds.open(feeSubject, feeRateOverride)
    }
    /** A speed tapped: a typed text fee goes with it; past the limit it asks first (audit 2026-12-08 M4). */
    val applyFeeTier: (FeeTier) -> Unit = { picked ->
        feeSpeeds.tier = picked
        val base = feeBaseOf(feeSubject)
        if (feeSubject == MessageFeeSpeeds.Subject.TEXT && textFeeTyped) chatViewModel.setFeeRateOverride(null)
        feeSpeeds.askOrSet(feeSubject, picked.multiplier.toDouble(), base)
        if (feeSpeeds.pendingHigh == null) feeSpeeds.syncTier(feeSubject, typed = false)
    }
    /** The panel's Edit: a text's typed fee within the message fee's limits; a voice note's or photo's whole fee spread
     *  over its parts as a scale, never under the network's or past Priority (M4). */
    val applyTypedPanelFee: (Long) -> Unit = { typed ->
        if (feeSubject == MessageFeeSpeeds.Subject.TEXT) {
            when {
                typed > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI -> showFeeTooHigh = true
                typed > com.kachat.app.util.MessageFeeLimit.WARN_SOMPI -> pendingHighFeeSompi = typed
                else -> applyGroupFeeOverride(typed)
            }
        } else {
            val base = feeBaseOf(feeSubject)
            com.kachat.app.util.FeeSpeed.scaleFor(typed, base)?.let { feeSpeeds.askOrSet(feeSubject, it, base) }
            feeSpeeds.syncTier(feeSubject, typed = false)
        }
    }
    /** The composer's Send for its text: an edit, or a new message at the text's speed. */
    val sendGroupText: () -> Unit = send@{
        // Each member with a username: "@alice" or "@alice.kachat" (any case) becomes "@<their address>", the group
        // wire format (iOS encodeMentions, 2026-11-24). A name that isn't a member's stays text.
        val text = if (!com.kachat.app.util.MentionsFeature.ENABLED) draft.text.trim()
        else GroupMentionCodec.encodeUsernames(draft.text.trim(), groupMembers)
        if (text.isEmpty()) return@send
        // as typed, "@alice" and all, for the composer if it comes back (L9 below)
        val typed = draft.text.trim()
        // Editing: the composer's text replaces the message being edited - one edit transaction, no new bubble.
        val editing = groupEditingMessage
        // a speed with no current estimate (one waiting for a pause in typing, or none): Send waits for it, so the
        // question below is asked about the real fee, as 1:1's (iOS 7612c310, audit 2026-12-08-6 M2)
        if (editing == null && !textFeeTyped && com.kachat.app.util.FeeSpeed.isFaster(feeSpeeds.textScale) &&
            (isEstimatingFee || estimatedFeeRaw == null)
        ) {
            groupSendAfterEstimateText = typed
            chatViewModel.refreshGroupFeePreview()
            return@send
        }
        groupSendAfterEstimateText = null
        // a speed whose fee grew past 0.01 KAS with the text asks first, and the text stays; one already said yes to
        // isn't asked again (iOS 7d3fc478, audit 2026-12-08-2 M3, -3 M1)
        if (editing == null && !textFeeTyped &&
            feeSpeeds.askAtSend(estimatedFeeRaw?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.textScale) })
        ) return@send
        // its bubble flies from the text field, never for an edit (iOS 7e0a520b)
        if (editing == null) com.kachat.app.ui.components.SendFlight.expect()
        draft = TextFieldValue("")
        errorMessage = null
        feeSpeeds.close()
        if (editing != null) {
            chatViewModel.sendGroupEdit(groupId, editing.txId, text) { error -> errorMessage = error }
        } else {
            chatViewModel.sendGroupMessage(
                text, groupId,
                // never sealed, so never sent: the text comes back to the composer (iOS f5def5c8, audit 2026-12-05 L9)
                onNotSealed = { if (draft.text.isEmpty()) draft = TextFieldValue(typed, TextRange(typed.length)) },
                onError = { error -> errorMessage = error },
                feeScale = feeSpeeds.takeTextScale(),
            )
        }
    }
    // The Send that waited for a current estimate goes, only with the text it was tapped with and the speed still set;
    // else quietly not. No estimate coming says so (iOS 7612c310, audit 2026-12-08-6 M2). A change of a key starts this
    // over.
    LaunchedEffect(groupSendAfterEstimateText, isEstimatingFee, estimatedFeeRaw) {
        val tapped = groupSendAfterEstimateText ?: return@LaunchedEffect
        if (isEstimatingFee) return@LaunchedEffect
        val stillWanted = { draftState.value.text.trim() == tapped && com.kachat.app.util.FeeSpeed.isFaster(feeSpeeds.textScale) &&
            !textFeeTyped && groupEditingMessage == null }
        if (estimatedFeeRaw == null) {
            // the forced re-price may not have started yet
            delay(1_500L)
            groupSendAfterEstimateText = null
            if (stillWanted()) errorMessage = groupCouldntReachNetwork
            return@LaunchedEffect
        }
        groupSendAfterEstimateText = null
        if (stillWanted()) sendGroupText()
    }
    /** An on-chain photo goes at the quality and speed its pills show. */
    val sendPhotoAt: (com.kachat.app.util.PhotoTier) -> Unit = { tier ->
        feeSpeeds.close()
        chatViewModel.sendPendingGroupPhoto(groupId, tier, feeScale = feeSpeeds.takePhotoScale())
        pendingPhotoTier = null
    }
    /** A quality picked: a speed set before is asked about again past 1 KAS (audit 2026-12-08-2 M3); from Send it goes. */
    val photoQualityPicked: (com.kachat.app.util.PhotoTier, Boolean) -> Unit = { tier, sendOnPick ->
        pendingPhotoTier = tier
        sendAfterQuality = false
        if (!feeSpeeds.askForPhotoQuality(groupPhotoTierFees[tier]) && sendOnPick) sendPhotoAt(tier)
    }
    if (showPhotoQualitySheet) {
        // read as it shows: the question's onDone (a Cancel too) runs before a pick, and clears it (audit 2026-12-08 L3)
        val sendOnPick = sendAfterQuality
        PhotoQualitySheet(
            // each at the speed picked (iOS 7d3fc478, audit 2026-12-08 L6)
            fees = groupPhotoTierFees.mapValues { com.kachat.app.util.FeeSpeed.scaled(it.value, feeSpeeds.photoScale) },
            isGif = pendingPhotoIsGif,
            onChoose = { tier -> photoQualityPicked(tier, sendOnPick) },
            onDismiss = {
                showPhotoQualitySheet = false
                sendAfterQuality = false
            },
        )
    }
    // A photo picked to go on chain: its quality now (owner, 2026-12-08), never over a send (audit 2026-12-08 L6); the
    // photo gone, its speed and quality go too (L3).
    val photoAskedUri = remember(groupId) { mutableStateOf(pendingPhotoUri) }
    LaunchedEffect(pendingPhotoUri) {
        pendingPhotoTier = null
        sendAfterQuality = false
        feeSpeeds.photoCleared()
        if (pendingPhotoUri == null) {
            photoAskedUri.value = null
            return@LaunchedEffect
        }
        delay(450)
        if (!chatViewModel.groupPendingPhotoGoesOnChain) return@LaunchedEffect
        pendingPhotoTier = com.kachat.app.util.PhotoTier.LOW
        chatViewModel.prepareGroupPhotoTiers()
        // asked once per photo, not again when the group is opened with it staged
        if (photoAskedUri.value != pendingPhotoUri) {
            photoAskedUri.value = pendingPhotoUri
            showPhotoQualitySheet = true
        }
    }
    // a voice note started or ended: the text's and the note's speeds start over
    LaunchedEffect(voiceRecordingState.isActive) { feeSpeeds.voiceChanged() }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    // The header bell (iOS 8cb4c88e): this group silenced, the Chats list swipe's switch.
    val silentGroupIds by chatViewModel.groupSilent.collectAsState()
    val groupSilenced = groupId in silentGroupIds
    val bellHaptic = com.kachat.app.util.rememberHaptics()
    val bellContext = LocalContext.current
    var highlightedMessageId by remember { mutableStateOf<String?>(null) }
    val jumpToReply: (String) -> Unit = { originalTargetId ->
        // A reply to a later part of a long voice note lands on the note's one bubble.
        val targetId = mediaPartGroups.anchorTxIdByTxId[originalTargetId] ?: originalTargetId
        val index = messages.indexOfFirst { it.txId == targetId }
        if (index >= 0) {
            coroutineScope.launch {
                listState.animateScrollToItem(index)
                highlightedMessageId = targetId
                delay(1200)
                if (highlightedMessageId == targetId) highlightedMessageId = null
            }
        }
    }

    LaunchedEffect(Unit) {
        chatViewModel.refreshUtxos()
        chatViewModel.markGroupRead(groupId)
        // Expired membership lines are already filtered out of the thread; this clears them from
        // the database too, so they never accumulate.
        chatViewModel.pruneExpiredGroupSystemMessages(groupId)
    }
    // Voice-note playback is owned per bubble; the thread going away is what ends it.
    DisposableEffect(Unit) { onDispose { VoicePlayback.stopAllAfterChildrenDispose() } }
    val threadEntry = androidx.compose.ui.platform.LocalLifecycleOwner.current as? androidx.navigation.NavBackStackEntry
    DisposableEffect(groupId) {
        chatViewModel.setActiveGroup(groupId)
        onDispose {
            // only if still this group's: another group's thread may have entered first (iOS
            // 46bde0ad, audit 2026-12-01-3 C3)
            chatViewModel.leaveActiveGroup(groupId)
            // Leaving ends a recording, as in 1:1 (iOS 83806b3d): the mic must not stay on behind
            // another screen (a member's 1:1 chat opened from here), and its files go with it.
            chatViewModel.cancelGroupVoiceRecording()
            // Popped (not just covered by Group Info or a member's chat): what was staged in this
            // group's composer goes with it.
            if (threadEntry == null || navController.currentBackStack.value.none { it.id == threadEntry.id }) {
                chatViewModel.clearGroupComposer(groupId)
            }
        }
    }
    // A snapshotFlow, not LaunchedEffect(draft.text): reading the text here made every keystroke
    // recompose the whole screen.
    // The account the draft was loaded for: after an account switch it must not be filed under
    // the new account's drafts (iOS audit 2026-11-24 #16).
    val draftOwnerAddress = remember(groupId) { chatViewModel.currentAccountAddress() }
    LaunchedEffect(draftState) {
        snapshotFlow { draftState.value.text }.collect { text ->
            chatViewModel.setGroupMessageText(text, fromTyping = text == lastTypedDraft[0])
            if (draftOwnerAddress != null && draftOwnerAddress == chatViewModel.currentAccountAddress()) {
                chatViewModel.saveGroupDraft(groupId, text)
            }
        }
    }

    val micContext = LocalContext.current
    // See the 1:1 composer: where the media chosen in the "+" panel goes - on chain or via
    // Nextcloud - has to survive the permission prompt and the camera/picker round trip.
    var voiceViaNextcloud by remember { mutableStateOf(false) }
    var cameraViaNextcloud by remember { mutableStateOf(false) }
    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) chatViewModel.startGroupVoiceRecording(groupId, viaNextcloud = voiceViaNextcloud)
    }
    // Photo on chain: images only - no on-chain path fits a video.
    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) chatViewModel.setGroupPendingPhoto(groupId, uri)
    }
    // The "+" panel's GIF: the picker offers animated images (GIF, WebP, PNG, HEIF), and anything
    // that isn't animated is turned away above the composer (iOS d7c56280). Always on chain, as a
    // GIF.
    val gifPickerLauncher = rememberLauncherForActivityResult(remember { com.kachat.app.util.PickAnimatedImage() }) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        errorMessage = null
        chatViewModel.setGroupPendingGif(groupId, uri) { errorMessage = it }
    }
    // "Send Photo or Video via Nextcloud": videos too. A picked video waits in the composer like a
    // photo, uploading meanwhile (iOS a890102, 7abc06e).
    val nextcloudMediaPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (micContext.contentResolver.getType(uri)?.startsWith("video/") == true) {
            // A failure shows above the composer, as iOS's group chat shows it (not a toast).
            errorMessage = null
            chatViewModel.setGroupPendingNextcloudVideo(groupId, uri) { errorMessage = it }
        } else {
            chatViewModel.setGroupPendingPhoto(groupId, uri, viaNextcloud = true)
        }
    }
    // See the 1:1 composer: access off for good shows the alert with Open Settings (iOS ca013fc8).
    var deniedMediaAccess by remember { mutableStateOf<com.kachat.app.util.MediaAccess?>(null) }
    com.kachat.app.util.MediaAccessAlert(deniedMediaAccess) { deniedMediaAccess = null }
    val startCameraCapture = rememberCameraCaptureLauncher(onDenied = { deniedMediaAccess = it }) { uri -> chatViewModel.setGroupPendingPhoto(groupId, uri, viaNextcloud = cameraViaNextcloud) }
    val startVoiceRecordingIfPermitted = { viaNextcloud: Boolean ->
        voiceViaNextcloud = viaNextcloud
        if (chatViewModel.voiceRecordingSupported) {
            if (ContextCompat.checkSelfPermission(micContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                chatViewModel.startGroupVoiceRecording(groupId, viaNextcloud = viaNextcloud)
            } else {
                // A fresh Don't Allow just stops: they've only now said no.
                com.kachat.app.util.MediaAccess.MICROPHONE.request(micContext, recordAudioPermissionLauncher) { deniedMediaAccess = it }
            }
        }
    }
    val startMedia: (ComposerMediaKind, Boolean) -> Unit = { kind, viaNextcloud ->
        when (kind) {
            ComposerMediaKind.CAMERA -> {
                cameraViaNextcloud = viaNextcloud
                startCameraCapture()
            }
            ComposerMediaKind.PHOTO -> if (viaNextcloud) {
                nextcloudMediaPickerLauncher.launch(
                    androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
            } else {
                photoPickerLauncher.launch("image/*")
            }
            ComposerMediaKind.VOICE -> startVoiceRecordingIfPermitted(viaNextcloud)
        }
    }

    // The very first population of the list (opening the group chat) jumps instantly instead of
    // animating - matches ChatThreadScreen's identical fix in Screens.kt (the LazyColumn otherwise
    // renders at the top first, and animating from there visibly scrolls through the whole
    // history before settling at the bottom). After that, an arrival only auto-scrolls when the
    // reader is already at (or within a row of) the bottom, or when the newest message is their
    // own send - scrolled up reading history, the viewport stays put and the scroll-to-latest
    // button is the way back down. Kept in sync with ChatThreadScreen's identical gate.
    val userIsDraggingList by listState.interactionSource.collectIsDraggedAsState()
    var hasScrolledToInitialPosition by remember { mutableStateOf(false) }
    // Measured against the count at the previous auto-scroll decision, not the new one - the
    // just-inserted rows haven't laid out when the effect fires, so the last visible index still
    // refers to the pre-insert list (see ChatThreadScreen for the full rationale).
    var autoScrollBaselineCount by remember { mutableStateOf(0) }
    // Someone's message that just came grows in as the list rises to it (iOS fb6829bf `ChatArrivals`).
    val arrivals = remember(groupId) { com.kachat.app.ui.components.ChatArrivals() }
    arrivals.see(messages.takeLast(12).map { it.txId to (!it.isOutgoing && !it.isSystemMessage()) })
    val chatView = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) {
            if (!hasScrolledToInitialPosition) {
                listState.scrollToItem(messages.size - 1)
                hasScrolledToInitialPosition = true
            } else if (messages.size > autoScrollBaselineCount) {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                val wasAtBottom = lastVisible >= autoScrollBaselineCount - 2
                // Sent on THIS device, just now - the group send path inserts its row under a
                // synthetic provisional txId before the broadcast returns, which no mirror
                // import or indexer sync can ever carry (same prefix literal as 1:1, see
                // MessageEntity.PROVISIONAL_ID_PREFIX). An own message mirrored in from
                // another device arrives under its real txId and goes through the at-bottom
                // gate like any other insert.
                val newest = messages.last()
                val sentFromThisDevice = newest.isOutgoing &&
                    com.kachat.app.models.MessageEntity.isProvisionalId(newest.txId)
                val lastRow = messages.size - 1
                if (sentFromThisDevice) {
                    // its bubble flies in and the list goes with it; the plain scroll when it can't
                    // (iOS 7e0a520b `SendFlight.land`)
                    com.kachat.app.ui.components.SendFlight.land(listState) { listState.animateScrollToItem(lastRow) }
                } else if (wasAtBottom && !userIsDraggingList) {
                    if (arrivals.hasNew) {
                        com.kachat.app.ui.components.SendFlight.arrive(listState, chatView) { listState.animateScrollToItem(lastRow) }
                    } else {
                        listState.animateScrollToItem(lastRow)
                    }
                }
            }
            autoScrollBaselineCount = messages.size
        }
    }
    // A row that keeps growing after it lands (long text, then its link preview, then the image)
    // keeps the chat pinned to its bottom (iOS aa26c35).
    KeepChatPinnedWhileRowsGrow(listState)

    // Same deliberate-scroll-away detection as ChatThreadScreen's showScrollToBottom in
    // Screens.kt: not canScrollForward (which flips for a frame whenever the viewport merely
    // shrinks), and with the same 1-item tolerance for transient resizes.
    // The newest list size as state: a plain `messages` read here would stay the first (empty)
    // list forever, and the button would never show (as BroadcastScreens' room).
    val latestLastIndex by rememberUpdatedState(messages.lastIndex)
    val showScrollToBottom by remember {
        derivedStateOf {
            val lastVisibleIndex = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index
            lastVisibleIndex != null && lastVisibleIndex < latestLastIndex - 1
        }
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            // Same shape as the 1:1 chat header: the card and the bar occupy the SAME row, so the
            // Box takes the taller child's height and the photo rides level with the back button.
            // The bar's own title slot has a fixed height and clipped a photo this size, which is
            // why the group header was stuck with a smaller one than 1:1.
            val headerTapBand = remember { ChatHeaderTapBandState() }
            // iOS: the messages scroll on up behind the bar - a fade, not an opaque band (as the
            // public room's).
            val headerBackground = LocalAppColors.current.background
            // the header, then the slim funding banner under it (iOS 4b37172c)
            Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to headerBackground.copy(alpha = 0.95f),
                            0.55f to headerBackground.copy(alpha = 0.7f),
                            1f to Color.Transparent,
                        )
                    )
                    // Photo and name open Group Info - and so does the 24dp either side of them;
                    // the space further out jumps to the very first message (iOS 1d5a555). The
                    // back button, the connection dot and the card keep their own taps.
                    .chatHeaderTapBand(
                        headerTapBand,
                        onChip = { navController.navigate("group_chat_info/$groupId") },
                        onBand = { coroutineScope.launch { listState.scrollToItem(0) } },
                    )
            ) {
            // iOS 26's bar, as in 1:1: Back on a 44pt glass disc, and trailing the connection
            // dot on its own disc - or Cancel/Delete on one piece of glass while selecting.
            ChatNavBar(onBack = { navController.popBackStack() }) {
                if (isSelectingMessages) {
                    ToolbarGlassGroup {
                        ToolbarTextButton(stringResource(R.string.cancel), onClick = {
                            isSelectingMessages = false
                            selectedMessageIds = emptySet()
                        })
                        Box(Modifier.alpha(if (selectedMessageIds.isNotEmpty()) 1f else 0.4f)) {
                            ToolbarIconButton(
                                Icons.Default.Delete,
                                stringResource(R.string.delete),
                                onClick = { if (selectedMessageIds.isNotEmpty()) showDeleteMessagesConfirmation = true },
                                tint = LocalAppColors.current.danger,
                            )
                        }
                    }
                } else {
                    // The bell (iOS 8cb4c88e, owner 2026-11-24): Silence or Unsilence this group,
                    // the same switch as the Chats list's swipe.
                    ToolbarGlassGroup {
                        ToolbarIconButton(
                            if (groupSilenced) Icons.Outlined.NotificationsOff else Icons.Filled.Notifications,
                            if (groupSilenced) stringResource(R.string.kpui_notifications_off) else stringResource(R.string.kpui_notifications_on),
                            onClick = {
                                chatViewModel.setGroupSilent(groupId, !groupSilenced)
                                bellHaptic(com.kachat.app.util.IosHaptic.SELECTION)
                                IosToasts.show(
                                    bellContext.getString(if (groupSilenced) R.string.bells_notifications_on else R.string.bells_group_silenced),
                                    durationMs = IosToastDuration.LONG,
                                )
                            },
                        )
                    }
                }
                // No info button: tapping the header opens Group Info, exactly as tapping the 1:1
                // header opens Chat Info. No connection dot either (iOS 518fdc8c: only at the top
                // of Settings and on the dock's Settings icon).
            }
            GroupChatHeaderCard(
                photoHex = group?.photoHex,
                name = group?.name ?: stringResource(R.string.group),
                onClick = { navController.navigate("group_chat_info/$groupId") },
                // statusBarsPadding, because the app bar applies its own inset and this card does
                // not sit inside it - without this the photo draws up behind the camera cutout.
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .chatHeaderChip(headerTapBand)
                    .statusBarsPadding(),
            )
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
            // Composer dims and goes inert while the zero-balance funding gate is up — see
            // Modifier.zeroBalanceComposerGate in ZeroBalanceFundingUi.kt.
            // iOS: the zero-balance card sits right above the composer (padded 16 either side,
            // 4 below) - never over the thread - and stays usable while the composer dims.
            // With the dock showing it rests just above the dock (LocalDockInset, which already
            // holds the system bar under the dock) and the messages run on under the dock; with
            // the keyboard up the dock is behind it, the inset is 0 and nothing changes here.
            // The chain stays fixed (no navigationBarsPadding() swapped in with the keyboard), as
            // on the public room, where that swap froze the app: the dock inset or the IME inset
            // already covers the navigation bar.
            val dockInset = LocalDockInset.current
            Column(
                modifier = Modifier
                    // the dock less the keyboard, worked out in layout (audit 2026-11-27 S8)
                    .threadDockPadding(dockInset)
                    // iOS's composer floats over the thread: the messages show through, fading
                    // under it, as on the public room (not an opaque band).
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color.Transparent,
                            1f to LocalAppColors.current.background.copy(alpha = 0.85f),
                        )
                    )
                    .imePadding()
            ) {
            // the funding card over the composer is the slim banner under the header now (iOS 4b37172c)
            Column(modifier = Modifier.zeroBalanceComposerGate(fundingGate.active)) {
                errorMessage?.let { message ->
                    Text(
                        text = message,
                        color = LocalAppColors.current.danger,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    if (pendingPhotoUri != null) {
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            // A photo's fee always shows, whatever the setting (owner, 2026-12-08, iOS 7d3fc478): on
                            // chain, its quality and fee pills, each a tap to change; via Nextcloud, the link's fee.
                            if (photoGoesOnChain) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                ) {
                                    PhotoQualityPill(pendingPhotoTier) {
                                        chatViewModel.prepareGroupPhotoTiers()
                                        showPhotoQualitySheet = true
                                    }
                                    ComposerFeePill(
                                        feeSompi = panelFeeSompi,
                                        estimating = panelFeeSompi == null,
                                        onTap = { openFeeEditor(it) },
                                        // a photo no quality could be made of says so, and stops waiting (iOS 1c54aa68, audit 2026-12-10-6 B8)
                                        failedText = if (photoPrepFailedUri != null && photoPrepFailedUri == pendingPhotoUri) stringResource(R.string.a1c54_chats_couldnt_prepare_photo) else null,
                                    )
                                }
                            } else if (chatViewModel.groupPhotoViaNextcloud) {
                                groupFeePill(estimatedFee)
                            }
                            groupPhotoPreviewRow(
                                pendingPhotoUri = pendingPhotoUri,
                                isGif = pendingPhotoIsGif,
                                staged = nextcloudStaged,
                                onCancel = { chatViewModel.cancelGroupPendingPhoto() },
                                onSend = {
                                    if (chatViewModel.groupPendingPhotoGoesOnChain) {
                                        // On chain: at the quality and speed its pills show; none yet (a Nextcloud
                                        // upload that failed), asked now (iOS 7d3fc478)
                                        val tier = pendingPhotoTier
                                        if (tier != null) {
                                            sendPhotoAt(tier)
                                        } else {
                                            chatViewModel.prepareGroupPhotoTiers()
                                            sendAfterQuality = true
                                            showPhotoQualitySheet = true
                                        }
                                    } else {
                                        chatViewModel.sendPendingGroupPhoto(groupId)
                                    }
                                }
                            )
                        }
                    } else if (voiceRecordingState.isActive) {
                        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            // On chain the sum over the parts it goes as (iOS 7c5c22e3); via Nextcloud the link's fee.
                            // Always shown, at its speed; ready, a tap opens the Network Fee panel (owner, 2026-12-08,
                            // iOS 7d3fc478).
                            groupFeePill(
                                panelFeeSompi,
                                onClick = if (voiceRecordingState.status == ChatViewModel.VoiceRecordingStatus.READY && panelFeeSompi != null) {
                                    { openFeeEditor(panelFeeSompi) }
                                } else null,
                            )
                            // Like 1:1 (iOS ca013fc8): stop, "Encoding…", "Audio ready" with a
                            // preview, then send; the trash discards at any stage.
                            VoiceNoteComposerRow(
                                state = voiceRecordingState,
                                onTrash = { chatViewModel.cancelGroupVoiceRecording() },
                                onStop = { chatViewModel.stopGroupVoiceRecording() },
                                onTogglePreview = { chatViewModel.toggleGroupVoicePreview() },
                                onSend = {
                                    feeSpeeds.close()
                                    // the speed picked in the fee panel, taken now
                                    chatViewModel.sendRecordedGroupVoice(groupId, feeSpeeds.takeVoiceScale())
                                },
                                onSendFirstOnChain = { chatViewModel.sendGroupVoiceFirstPartOnChain(groupId) },
                            )
                        }
                    } else {
                        Column(modifier = Modifier.fillMaxWidth()) {
                        // Editing and replying are mutually exclusive - the banner says which one
                        // is in progress (iOS GroupChatDetailView's inputBar).
                        groupEditingMessage?.let { editing ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                                    .background(LocalAppColors.current.surface, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(stringResource(R.string.editing_message), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        GroupMentionCodec.decodeForDisplay(
                                            groupEditsByTxId[editing.txId]?.text
                                                ?: com.kachat.app.util.MessageEdit.unwrappedText(editing.content),
                                            groupMembers,
                                            resolveDisplayName
                                        ),
                                        color = LocalAppColors.current.textSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        chatViewModel.cancelGroupEditing()
                                        draft = TextFieldValue("")
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel_editing), tint = LocalAppColors.current.textSecondary)
                                }
                            }
                        }
                        if (groupEditingMessage == null) groupReplyingTo?.let { reply ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 8.dp)
                                    .background(LocalAppColors.current.surface, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    val replyName = if (reply.senderAddress == myAddress) {
                                        "yourself"
                                    } else {
                                        val address = reply.senderAddress
                                        val member = group?.let(::parseGroupMembers)?.firstOrNull { it.address == address }
                                        address?.let { contactAliasesByAddress.liveNameFor(it) }
                                            ?: member?.displayName?.takeIf { it.isNotBlank() }
                                            ?: address?.let { KaspaAddress.shortDisplay(it) }
                                            ?: stringResource(R.string.unknown)
                                    }
                                    Text(
                                        stringResource(R.string.replying_to, replyName),
                                        color = KaspaTeal,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        GroupMentionCodec.decodeForDisplay(
                                            VoiceMessage.parseOrNull(reply.content)?.let { stringResource(R.string.audio_message) }
                                                ?: ImageMessage.parseOrNull(reply.content)?.let { stringResource(R.string.photo_2) }
                                                ?: (MessageReply.parseOrNull(reply.content)?.text ?: reply.content)
                                                    .let { MessageReply.giftPreview(it) ?: it },
                                            groupMembers,
                                            resolveDisplayName
                                        ),
                                        color = LocalAppColors.current.textSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(onClick = { chatViewModel.cancelGroupReply() }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel_reply), tint = LocalAppColors.current.textSecondary)
                                }
                            }
                        }
                        composerPaymentRequest?.let { request ->
                            ComposerPaymentRequestPreview(
                                request = request,
                                onRemove = {
                                    // The X takes the link out of the message.
                                    val text = draftState.value.text
                                    KaChatLink.findFirst(text)?.let { match ->
                                        val remaining = text.replace(match.raw, "").trim()
                                        draftState.value = TextFieldValue(remaining, TextRange(remaining.length))
                                    }
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        // The fee, or - while a re-price waits for its pause - iOS's shimmering
                        // placeholder (TypingFeeGate).
                        if (showFeeEstimate && !draftIsEmpty && (estimatedFee != null || isEstimatingFee)) {
                            Box(modifier = Modifier.fillMaxWidth()) {
                                groupFeePill(
                                    // at the text's speed (iOS 7d3fc478)
                                    panelFeeSompi,
                                    modifier = Modifier.align(Alignment.Center),
                                    estimating = isEstimatingFee,
                                    onClick = { openFeeEditor(panelFeeSompi ?: 0L) }
                                )
                            }
                        }
                        mentionQuery?.takeIf { com.kachat.app.util.MentionsFeature.ENABLED }?.let { query ->
                            val candidates = mentionCandidates(query)
                            if (candidates.isNotEmpty()) {
                                // Deliberately no fillMaxWidth() on the Column or each row's Text -
                                // that made the box (and every row) stretch to the full available
                                // width regardless of how short the names actually were. Removing
                                // it alone wasn't enough though: HorizontalDivider's own default
                                // modifier is `fillMaxWidth()` internally, so the divider between
                                // rows was still forcing the Column back out to full width on its
                                // own. `width(IntrinsicSize.Max)` is Compose's built-in mechanism
                                // for exactly this - it measures the Column's width from its
                                // widest child's own natural content width (the longest name),
                                // then proposes *that* width to every child during actual layout,
                                // so a `fillMaxWidth()` child like the divider fills that measured
                                // width instead of the screen.
                                //
                                // Height caps at exactly `visibleMentionRows` rows' worth, then
                                // scrolls for the rest - unlike SwiftUI's ScrollView, Compose's
                                // Column+verticalScroll already sizes to its actual content up to
                                // that cap rather than always growing to fill it, so this is safe
                                // to apply unconditionally (no empty-space regression for a short
                                // list, matching iOS's explicit >5-rows-only ScrollView gate).
                                Column(
                                    modifier = Modifier
                                        .width(IntrinsicSize.Max)
                                        .heightIn(max = mentionRowHeight * visibleMentionRows)
                                        .padding(bottom = 8.dp)
                                        .background(LocalAppColors.current.surface, RoundedCornerShape(14.dp))
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    candidates.forEachIndexed { index, (_, domain) ->
                                        Text(
                                            domain,
                                            color = LocalAppColors.current.textPrimary,
                                            fontSize = 14.sp,
                                            modifier = Modifier
                                                .clickable { insertMention(domain) }
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                        )
                                        if (index != candidates.lastIndex) {
                                            HorizontalDivider(color = LocalAppColors.current.textPrimary.copy(alpha = 0.08f))
                                        }
                                    }
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.Bottom) {
                            // The one place the text itself is read while composing - see draft.
                            ComposerTextScope {
                            // iOS textRow: the same ComposerTextView bubble as 1:1 - body text
                            // padded 12 by 8 on glassBackground(cornerRadius: 20).
                            androidx.compose.foundation.text.BasicTextField(
                                value = draft,
                                onValueChange = { newValue ->
                                    // Someone's payment request pasted in opens Send Kaspa instead
                                    // of landing in the message (iOS c6851d6).
                                    if (PaymentRequestPaste.interceptInsert(draft.text, newValue.text)) return@BasicTextField
                                    lastTypedDraft[0] = newValue.text
                                    draft = newValue
                                    mentionQuery = detectMentionQuery(newValue)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .chatComposerFieldModifier()
                                    // the keyboard back: the fee panel it stood in for goes (iOS 7d3fc478)
                                    .onFocusChanged { if (it.isFocused && feeSpeeds.showPanel) feeSpeeds.close() }
                                    .focusRequester(nextcloudPickFocus),
                                textStyle = chatComposerTextStyle(),
                                // a message starts with a capital, as the phone's keyboard does elsewhere (owner 2026-12-08)
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                                // The input bubble is the text field only: the camera moved
                                // into the "+" panel, as in 1:1 chats (iOS 8b13460).
                                maxLines = 5,
                                decorationBox = { inner ->
                                    ChatComposerFieldDecoration(
                                        showPlaceholder = draft.text.isEmpty(),
                                        trailing = {
                                            ComposerEmojiButton { emoji ->
                                                val field = draft
                                                val start = field.selection.min
                                                val text = field.text.replaceRange(start, field.selection.max, emoji)
                                                lastTypedDraft[0] = text
                                                draft = TextFieldValue(text, TextRange(start + emoji.length))
                                            }
                                        },
                                        text = draft.text,
                                        innerTextField = inner,
                                    )
                                },
                            )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            if (draftIsEmpty) {
                                // The same + as in 1:1, minus paying and chess (a group has no single
                                // recipient for either). Mentioning someone is typing "@".
                                ChatComposerPlusButton(
                                    menu = plusPanel,
                                    onOpen = { plusFocusManager.clearFocus() },
                                    items = buildList<com.kachat.app.ui.components.FloatingActionItem> {
                                        fun add(title: String, hint: String, icon: androidx.compose.ui.graphics.vector.ImageVector, action: () -> Unit) {
                                            add(com.kachat.app.ui.components.FloatingActionItem(title, icon, hint, action = action))
                                        }
                                        // Camera, Photo and Voice Message each ask on chain or via Nextcloud when a
                                        // server is connected (that choice replaced the "Send Media via Nextcloud"
                                        // setting), next in the same panel (iOS 4b37172c; a half sheet before), and go
                                        // straight on chain when none is. A group's on-chain voice cap, 1:50 (iOS
                                        // 7c5c22e3 VoiceNotePolicy.group).
                                        val voiceSeconds = com.kachat.app.util.VoiceNotePolicy.GROUP.maxSeconds.toInt()
                                        add(
                                            composerMediaItem(
                                                ComposerMediaKind.CAMERA, stringResource(R.string.camera), stringResource(R.string.group_composer_camera_subtitle),
                                                Icons.Default.CameraAlt, nextcloudAccount != null, voiceSeconds, startMedia,
                                            )
                                        )
                                        add(
                                            composerMediaItem(
                                                ComposerMediaKind.PHOTO, stringResource(R.string.photo), stringResource(R.string.group_composer_photo_subtitle),
                                                Icons.Default.Image, nextcloudAccount != null, voiceSeconds, startMedia,
                                            )
                                        )
                                        // Always on chain: a GIF from your library, made to fit the quality you pick
                                        // (iOS d7c56280).
                                        add(stringResource(R.string.gif), stringResource(R.string.group_composer_gif_subtitle), Icons.Default.VideoLibrary) {
                                            gifPickerLauncher.launch(com.kachat.app.util.PickAnimatedImage.request())
                                        }
                                        add(
                                            composerMediaItem(
                                                ComposerMediaKind.VOICE, stringResource(R.string.composer_voice_message), stringResource(R.string.group_composer_voice_subtitle),
                                                Icons.Default.Mic, nextcloudAccount != null, voiceSeconds, startMedia,
                                            )
                                        )
                                        if (nextcloudAccount != null) {
                                            // iOS "doc": a plain page, no text lines
                                            add(
                                                stringResource(R.string.composer_file), stringResource(R.string.composer_file_subtitle),
                                                Icons.Outlined.InsertDriveFile,
                                            ) { showNextcloudPicker = true }
                                        }
                                    },
                                )
                                if (showNextcloudPicker) {
                                    NextcloudPickerDialog(
                                        service = chatViewModel.nextcloud,
                                        onDismiss = { showNextcloudPicker = false },
                                        onPick = { link, _ ->
                                            showNextcloudPicker = false
                                            // Stage the link in the composer for review instead of
                                            // auto-sending — the user presses send themselves (iOS `stageNextcloudLink`).
                                            val current = draft.text
                                            val staged = if (current.isEmpty()) link else "$current $link"
                                            draft = TextFieldValue(staged, TextRange(staged.length))
                                            nextcloudPicks++
                                        }
                                    )
                                }
                            } else {
                                IconButton(
                                    // an edit, or the text at its speed (sendGroupText, iOS 7d3fc478)
                                    onClick = { sendGroupText() },
                                    // The same send button as a 1:1 chat's (iOS 2026-11-24): the
                                    // arrow at title size on a 44 x 44 glass square, radius 14.
                                    modifier = Modifier
                                        .size(44.dp)
                                        .iosGlass(cornerRadius = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.ArrowCircleUp,
                                        contentDescription = stringResource(R.string.send),
                                        tint = KaspaTeal,
                                        modifier = Modifier.size(32.dp)
                                    )
                                }
                            }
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
                    isEstimatingFee = if (feeSubject == MessageFeeSpeeds.Subject.PHOTO) feeBaseOf(feeSubject) == null else isEstimatingFee,
                    feeSompi = panelFeeSompi,
                    minimumSompi = feeBaseOf(feeSubject),
                    onTierTapped = applyFeeTier,
                    onTyped = applyTypedPanelFee,
                    onCancel = {
                        feeSpeeds.cancel { typedRate ->
                            chatViewModel.setFeeRateOverride(typedRate, typedRate?.let { com.kachat.app.util.ConversationOwnership.group(groupId) })
                        }
                    },
                    onDone = { feeSpeeds.close() },
                )
            }
            }
        }
    ) { padding ->
        // Drawn to the bottom of the screen, NOT padded by the composer: the messages run on
        // underneath it and the dock (iOS), and the list takes the composer's height (with the
        // dock's, see the bottomBar) as content padding, so the newest message rests just above it.
        // Drawn from the top of the screen too: the messages run on up behind the header, the
        // list taking its height as content padding.
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            senderSheetTarget?.let { target ->
                val address = target.address
                val sheetClipboard = LocalClipboardManager.current
                val sheetContext = LocalContext.current
                SenderActionsSheet(
                    address = address,
                    displayName = resolveDisplayName(address),
                    isOwnMessage = target.isOwnMessage,
                    onDismiss = { senderSheetTarget = null },
                    // Group members are always saved contacts, so these navigate straight to the
                    // existing chat/chat_info routes - no "create a contact first" step as in
                    // broadcast rooms.
                    onViewProfile = { navController.navigate("chat_info/$address") },
                    onOpenChat = { navController.navigate("chat/$address") },
                    onPayInKaspa = { navController.navigate("chat/$address?paymentMode=true") },
                    onCopyAddress = {
                        sheetClipboard.setText(AnnotatedString(address))
                        com.kachat.app.util.showAddressCopiedToast(sheetContext, address, haptic = false)
                    },
                    muteState = chatViewModel.isGroupMemberMuted(groupId, address),
                    onToggleMute = {
                        if (chatViewModel.isGroupMemberMuted(groupId, address)) chatViewModel.unmuteGroupMember(groupId, address)
                        else chatViewModel.muteGroupMember(groupId, address)
                    },
                    onHide = { chatViewModel.hideGroupMember(groupId, address) },
                    hideSubtitle = stringResource(R.string.stop_seeing_their_messages_in_this_group),
                )
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .closesQuickReactionBar()
                    .padding(horizontal = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding()),
            ) {
                // Rows of one shape share a reuse pool (audit 2026-11-27 Smoothness S4).
                itemsIndexed(
                    messages,
                    key = { _, msg -> msg.txId },
                    contentType = { _, msg ->
                        ThreadRowKind.of(msg.content, isSystem = msg.senderAddress == com.kachat.app.repository.GROUP_SYSTEM_SENDER)
                    },
                ) { index, message ->
                    // An edited message reads with its newest text; the stored row is untouched.
                    // The editor-sent-it check happens at ingest; whether the original was text at
                    // all can only be judged here, where the content is decrypted.
                    val editForRow = groupEditsByTxId[message.txId]
                        ?.takeIf { com.kachat.app.util.MessageEdit.isEditable(message.content) }
                    @Suppress("NAME_SHADOWING")
                    val message = remember(message, editForRow) {
                        if (editForRow == null) message
                        else message.copy(content = com.kachat.app.util.MessageEdit.apply(editForRow.text, message.content))
                    }
                    if (index == 0 || !ChatTimeFormat.isSameDay(messages[index - 1].blockTimestamp, message.blockTimestamp)) {
                        // iOS daySeparator: 10 above and 2 below, in a list spaced 8 as this one
                        // is - so 2 + 8 below it here, where it shares the message's row.
                        ChatDaySeparator(
                            message.blockTimestamp,
                            modifier = Modifier.padding(top = 10.dp, bottom = 10.dp),
                        )
                    }
                    if (message.isSystemMessage()) {
                        // iMessage-style membership line — centered, no bubble/avatar, in the
                        // reader's language with each address as that person's current name
                        // (iOS GroupSystemLine, 2026-11-24).
                        val systemLineContext = LocalContext.current
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                            Text(
                                com.kachat.app.util.GroupSystemLine.display(systemLineContext, message.content) { address ->
                                    com.kachat.app.models.addressDisplayName(address, contactAliasesByAddress[address])
                                },
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 12.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(horizontal = 24.dp)
                            )
                        }
                    } else
                    // your own flies in as it's sent (iOS 7e0a520b `.sentFlight`)
                    com.kachat.app.ui.components.SentFlightRow(
                        id = message.txId, time = message.blockTimestamp, isOutgoing = message.isOutgoing, body = message.content,
                        arrivals = arrivals,
                    ) {
                    Box {
                        // The row standing for a whole long voice note or multi-part photo: every
                        // part present, and the note's combined status (iOS 7c5c22e3).
                        val partGroupForRow = mediaPartGroups.groupsByAnchorTxId[message.txId]
                        GroupMessageBubble(
                            message = if (partGroupForRow == null) message else message.copy(deliveryStatus = partGroupForRow.deliveryStatus),
                            mediaParts = partGroupForRow,
                            replyOriginalInMemory = { id -> groupMessagesByTxId[id]?.let(withEdit) },
                            loadReplyOriginal = { id -> chatViewModel.groupStoredOriginal(groupId, id)?.let(withEdit) },
                            group = group,
                            avatarUrl = message.senderAddress?.let { contactAvatarsByAddress[it] },
                            linkPreviewAutoFetch = message.senderAddress?.let { it == myAddress || it in acceptedContacts } ?: false,
                            liveAlias = message.senderAddress?.let { contactAliasesByAddress.liveNameFor(it) },
                            myAddress = myAddress,
                            myAvatarUrl = null,
                            navController = navController,
                            onRetry = {
                                // A long voice note's Retry resends only its failed parts, in order.
                                if (partGroupForRow != null) {
                                    chatViewModel.retryGroupFailedParts(groupId, partGroupForRow.failedOutgoingParts)
                                } else {
                                    chatViewModel.retryGroupMessage(groupId, message.content, failedTxId = message.txId)
                                }
                            },
                            onReply = { chatViewModel.startGroupReplyTo(message) },
                            isEdited = editForRow != null,
                            // Your own delivered text messages only - the same gate 1:1 uses.
                            onEdit = if (message.isOutgoing && message.deliveryStatus == "sent" &&
                                com.kachat.app.util.MessageEdit.isEditable(message.content)) {
                                {
                                    chatViewModel.startGroupEditing(message)
                                    // Mentions read as names while editing, exactly as they are
                                    // typed - encodeUsernames puts the wire form back on send.
                                    draft = TextFieldValue(
                                        GroupMentionCodec.decodeForDisplay(
                                            com.kachat.app.util.MessageEdit.unwrappedText(message.content),
                                            groupMembers,
                                            resolveDisplayName
                                        )
                                    ).let { TextFieldValue(it.text, TextRange(it.text.length)) }
                                }
                            } else null,
                            reactions = groupReactionsByTxId[message.txId] ?: emptyList(),
                            onReact = { emoji ->
                                val existing = groupReactionsByTxId[message.txId]?.find { it.reactorAddress == myAddress }
                                val action = if (existing?.emoji == emoji) "remove" else "add"
                                chatViewModel.sendGroupReaction(groupId, message.txId, emoji, action)
                            },
                            onRetryReaction = { reaction ->
                                chatViewModel.retryGroupReaction(groupId, reaction.targetTxId, reaction.emoji, reaction.failedAction ?: "add")
                            },
                            onJumpToReply = jumpToReply,
                            isHighlighted = message.txId == highlightedMessageId,
                            resolveMentionName = resolveDisplayName,
                            namesKey = contactAliasesByAddress to groupAddressBookEntries,
                            onAvatarTap = { address -> senderSheetTarget = SenderSheetTarget(address, isOwnMessage = address == myAddress) },
                            onSelect = {
                                isSelectingMessages = true
                                selectedMessageIds = selectedMessageIds + message.txId
                            }
                        )
                        // Same selection-mode tap catcher as 1:1 chat's message list.
                        if (isSelectingMessages) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .matchParentSize()
                                    .clickable {
                                        selectedMessageIds = if (message.txId in selectedMessageIds) {
                                            selectedMessageIds - message.txId
                                        } else {
                                            selectedMessageIds + message.txId
                                        }
                                    }
                            ) {
                                Icon(
                                    imageVector = if (message.txId in selectedMessageIds) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (message.txId in selectedMessageIds) KaspaTeal else LocalAppColors.current.textSecondary
                                )
                            }
                        }
                    }
                    }
                }
            }

            // Way back down after a deliberate scroll-up - same button as the 1:1 thread,
            // needed here for the same reason: arrivals no longer force-scroll the viewport.
            // hidden while the fee panel is up (iOS 7d3fc478, audit 2026-12-08 L12)
            if (showScrollToBottom && messages.isNotEmpty() && !feeSpeeds.showPanel) {
                IconButton(
                    onClick = {
                        coroutineScope.launch { listState.animateScrollToItem(messages.size - 1) }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        // Above the composer the list runs under.
                        .padding(bottom = padding.calculateBottomPadding())
                        .padding(16.dp)
                        .size(44.dp)
                        .background(LocalAppColors.current.surface, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = stringResource(R.string.scroll_to_latest),
                        tint = LocalAppColors.current.textPrimary
                    )
                }
            }

            // The zero-balance funding card is in the bottom bar, right above the dimmed
            // composer, as on iOS.
        }
    }
    // the composer's + panel, over everything (iOS 1de489f0)
    com.kachat.app.ui.components.PanelMenuOverlay(plusPanel)

    // The "Adjust Network Fee" alert is the Network Fee panel now (MessageFeePanel, iOS 7d3fc478).

    // "Fee Too High" and "Use a High Fee?": the app's panels, never system alerts (iOS 7d3fc478, audit 2026-12-08-4 L28)
    com.kachat.app.ui.components.FeeTooHighNotice(showFeeTooHigh) { showFeeTooHigh = false }

    pendingHighFeeSompi.let { highFeeSompi ->
        com.kachat.app.ui.components.HighFeeQuestion(
            isPresented = highFeeSompi != null,
            note = highFeeSompi?.let {
                KaspaUnit.label(stringResource(R.string.message_fee_much_more_than_network_needs, ChatRepository.formatKas(it)))
            }.orEmpty(),
            onDone = {
                pendingHighFeeSompi = null
                feeSpeeds.syncTier(feeSubject, textFeeTyped)
            },
            onUse = { if (highFeeSompi != null) applyGroupFeeOverride(highFeeSompi) },
        )
    }

    // A speed past the limit: a voice note's or photo's past 1 KAS, a text's past 0.01 KAS (iOS 7d3fc478, audit
    // 2026-12-08 M4); from Send, "Use It" sends (-3 M1). Read as it shows: onDone runs before Use It.
    val pendingHighSpeed = feeSpeeds.pendingHigh
    val highSpeedFromSend = feeSpeeds.highFeeFromSend
    com.kachat.app.ui.components.HighFeeQuestion(
        isPresented = pendingHighSpeed != null,
        note = pendingHighSpeed?.let { (subject, scale) ->
            KaspaUnit.label(
                stringResource(
                    R.string.message_fee_much_more_than_network_needs,
                    ChatRepository.formatKas(com.kachat.app.util.FeeSpeed.scaled(feeBaseOf(subject) ?: 0L, scale)),
                )
            )
        }.orEmpty(),
        onDone = { feeSpeeds.dismissHigh(feeSubject, textFeeTyped) },
        onUse = {
            if (pendingHighSpeed != null) {
                feeSpeeds.accept(pendingHighSpeed, textFeeTyped)
                if (highSpeedFromSend) sendGroupText()
            }
        },
    )

    // The app's panel, never a system alert, as 1:1's (iOS 1c54aa68, audit 2026-12-10-6 UI4).
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showDeleteMessagesConfirmation) com.kachat.app.ui.components.PanelMenu.Question(
            if (selectedMessageIds.size == 1) stringResource(R.string.delete_one_message) else stringResource(R.string.delete_n_messages, selectedMessageIds.size),
            stringResource(R.string.this_only_deletes_the_message_from_this),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                // A long voice note or multi-part photo goes with every part.
                chatViewModel.deleteGroupMessages(groupId, mediaPartGroups.expanded(selectedMessageIds))
                isSelectingMessages = false
                selectedMessageIds = emptySet()
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showDeleteMessagesConfirmation = false },
    )
}

/** "fee: N KAS" pill above the composer, matching 1:1/broadcast's identical display - tappable to adjust, same "Adjust Network Fee" dialog as 1:1/broadcast (see [GroupChatThreadScreen]'s showFeeEditor state). */
@Composable
private fun groupFeePill(feeSompi: Long?, modifier: Modifier = Modifier, estimating: Boolean = false, onClick: (() -> Unit)? = null) {
    if (feeSompi == null && !estimating) return
    // iOS's feeBubble, the same pill as 1:1 and public chats.
    ComposerFeePill(
        feeSompi = feeSompi,
        estimating = estimating,
        onTap = { onClick?.invoke() },
        modifier = modifier.padding(bottom = 8.dp),
        // Photo and voice pills price their own parts and can't be tapped (iOS 83806b3d).
        adjustable = onClick != null,
    )
}

@Composable
private fun groupPhotoPreviewRow(
    pendingPhotoUri: android.net.Uri?,
    isGif: Boolean,
    staged: ChatViewModel.NextcloudStagedMedia?,
    onCancel: () -> Unit,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            // iOS photoPreviewRow / recordingRow: glassBackground(cornerRadius: 20)
            .chatComposerFieldModifier()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(onClick = onCancel) {
            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cancel_photo), tint = LocalAppColors.current.danger)
        }
        PendingMediaThumbnail(pendingPhotoUri, isVideo = staged?.isVideo == true, isGif = isGif)
        PendingMediaLabel(staged)
        PendingMediaSendButton(staged, size = 32.dp, onSend = onSend)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GroupMessageBubble(
    message: GroupMessage,
    group: com.kachat.app.models.GroupEntity?,
    avatarUrl: String?,
    /** Sender's device address-book photo, when they're a linked phone contact — the no-KNS-avatar fallback. */
    /** Load link previews without a tap: your own messages and accepted contacts only. Anyone
     *  else's link waits for a tap, so reading the group tells no stranger's server your IP
     *  (iOS 680cff3, the 1:1 rule). */
    linkPreviewAutoFetch: Boolean = false,
    liveAlias: String?,
    myAddress: String?,
    myAvatarUrl: String?,
    navController: NavController,
    onRetry: () -> Unit,
    onReply: () -> Unit = {},
    /** The text shown is an edit of what was sent (the caller already swapped `content`); a small
     *  "edited" sits under the bubble. [onEdit] opens the composer on this message's text - passed
     *  only for the local user's own editable text messages. Mirrors [MessageBubble]'s pair. */
    isEdited: Boolean = false,
    onEdit: (() -> Unit)? = null,
    reactions: List<com.kachat.app.models.ReactionEntity> = emptyList(),
    onReact: (String) -> Unit = {},
    /** Retries the local user's failed reaction on this message (see its `failedAction`). */
    onRetryReaction: (com.kachat.app.models.ReactionEntity) -> Unit = {},
    /** Tapping the reply quote (if any) jumps to and highlights the original message. */
    onJumpToReply: (String) -> Unit = {},
    isHighlighted: Boolean = false,
    resolveMentionName: (String) -> String = { KaspaAddress.shortDisplay(it) },
    /** Address → explicit-primary KNS domain, so @mentions render as the domain (what the user asked). */
    mentionDomains: Map<String, String?> = emptyMap(),
    /** What the names shown in mentions come from (contact names, the Address Book): the mention
     *  memo is worked out again when it changes, so a rename shows at once (iOS audit 2026-11-24
     *  #10). `.kachat` names landing are followed by the memo itself (derivedStateOf). */
    namesKey: Any? = null,
    /** Tapping an avatar. The parent presents the sender half sheet for this address (see
     *  [SenderActionsSheet]); the row itself no longer owns a menu. */
    onAvatarTap: (String) -> Unit = {},
    /** Enters the chat's message multi-select mode with this message pre-selected - null disables
     *  the "Select" long-press menu option entirely. Mirrors [MessageBubble]'s onSelect. */
    onSelect: (() -> Unit)? = null,
    /** Set on the row standing for a whole long voice note or multi-part photo (its earliest
     *  part, iOS 7c5c22e3) - see [MessageBubble]'s `mediaParts`. */
    mediaParts: com.kachat.app.util.VoicePartCluster<GroupMessage>? = null,
    /** The message a reply quotes from the loaded thread, its edit applied (iOS 1c54aa68). */
    replyOriginalInMemory: (String) -> GroupMessage? = { null },
    /** The same from the store, when the thread doesn't hold it. */
    loadReplyOriginal: suspend (String) -> GroupMessage? = { null },
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val isSent = message.isOutgoing
    // Prefers the live contact alias (kept current by refreshKnsProfilesForGroupMembers, e.g. a
    // KNS name resolved after the member was added) over the roster's own `displayName`, which is
    // only ever a one-time snapshot taken at add/join time and never updated afterward.
    // Parse the roster ONCE per bubble, memoized on the roster JSON (not the whole GroupEntity,
    // which gets a new instance on every group update e.g. lastActivity - that invalidated all
    // three lookups on every incoming message). senderName/replySenderName reuse this instead of
    // each re-parsing.
    val groupMembersForMentions = remember(group?.membersJson) { group?.let(::parseGroupMembers) ?: emptyList() }
    val senderName = remember(message.senderAddress, groupMembersForMentions, liveAlias) {
        val address = message.senderAddress ?: return@remember context.getString(R.string.unknown)
        if (!liveAlias.isNullOrBlank()) return@remember liveAlias
        val member = groupMembersForMentions.firstOrNull { it.address == address }
        member?.displayName?.takeIf { it.isNotBlank() } ?: KaspaAddress.shortDisplay(address)
    }
    val replyContent = remember(message.content) { MessageReply.parseOrNull(message.content) }
    // Mentions display as the person's KNS domain when known (what the user asked to see), else the
    // friendly name. Used for both the decoded body text and the clickable-mention annotation below.
    val resolveMentionLabel: (String) -> String = { addr ->
        mentionDomains[addr]?.takeIf { it.isNotBlank() } ?: resolveMentionName(addr)
    }
    // Keyed on the text itself (an edit keeps the id), the roster and the names it shows; a
    // `.kachat` name landing for a mentioned member is read as state, so it redraws too (iOS
    // audit 2026-11-24 #10).
    val displayContentState = remember(replyContent, message.content, groupMembersForMentions, mentionDomains, namesKey) {
        derivedStateOf {
            GroupMentionCodec.decodeForDisplay(replyContent?.text ?: message.content, groupMembersForMentions, resolveMentionLabel)
        }
    }
    val displayContent = displayContentState.value
    // The stored original's sender and text, or nobody: never the name the envelope claims (iOS
    // 1c54aa68 `storedReplyOriginal`, audit 2026-12-10-3 M2, as rooms do).
    val replyToId = replyContent?.replyToId?.takeIf { it.isNotEmpty() }
    val inMemoryOriginal = replyToId?.let(replyOriginalInMemory)
    val replyOriginal by androidx.compose.runtime.produceState(inMemoryOriginal, replyToId, inMemoryOriginal) {
        value = inMemoryOriginal ?: replyToId?.let { loadReplyOriginal(it) }
    }
    val replySenderName = remember(replyOriginal, groupMembersForMentions, myAddress, liveAlias) {
        val original = replyOriginal ?: return@remember null
        if (original.isOutgoing || (myAddress != null && original.senderAddress == myAddress)) return@remember context.getString(R.string.reactions_you)
        val address = original.senderAddress ?: return@remember null
        val member = groupMembersForMentions.firstOrNull { it.address == address }
        resolveMentionName(address).takeIf { it.isNotBlank() && it != KaspaAddress.shortDisplay(address) }
            ?: member?.displayName?.takeIf { it.isNotBlank() } ?: KaspaAddress.shortDisplay(address)
    }
    val replyQuotePreview = remember(replyOriginal, replySenderName) {
        replyOriginal?.takeIf { replySenderName != null }?.let {
            MessageReply.previewText(it.content).take(160)
        }
    }
    // A long voice note's or multi-part photo's parts present, and the photo once every chunk is
    // here (iOS 7c5c22e3).
    // keyed with each part's content length too: a part can come in first as something else (a
    // placeholder, not read yet) and then as the file under the same txid, and a remembered first
    // read left a multi-part photo at "Receiving… 10 of 12" for good (iOS 5cea3c5d, owner 2026-12-06)
    val mediaPartsInput = remember(mediaParts?.allTxIds, mediaParts?.parts?.size, mediaParts?.parts?.map { it.content?.length }) {
        mediaParts?.let { MediaPartsInput.of(it) { part -> part.content } }?.takeIf { it.parts.isNotEmpty() }
    }
    val joinedPhoto = remember(mediaPartsInput?.signature) { mediaPartsInput?.let { joinedPhotoContent(it) } }
    val voiceContent = remember(displayContent) { VoiceMessage.parseOrNull(displayContent) }
    val imageContent = remember(displayContent, joinedPhoto, mediaPartsInput?.isPhoto) {
        if (mediaPartsInput?.isPhoto == true) joinedPhoto
        else if (voiceContent == null) ImageMessage.parseOrNull(displayContent) else null
    }
    val clipboardManager = LocalClipboardManager.current
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current

    // Who reacted to this message, when asked from the hold's menu.
    var showReactions by remember { mutableStateOf(false) }
        var menuAnchor by remember { mutableStateOf(Offset.Zero) }
    val canRetry = isSent && message.deliveryStatus == "failed"
    // iOS GroupMessageBubbleRow's copies: onCopy(text, .success) into the group's showToast - the toast is
    // the copied text itself, for 3 s, with no haptic.
    fun copy(text: String) {
        clipboardManager.setText(AnnotatedString(text))
        IosToasts.show(text, durationMs = IosToastDuration.LONG)
    }
    // Held, the bubble lifts with its menu (iOS 345a03c3 `messageActions`; a half sheet of tiles before).
    val hold = rememberMessageHold {
        val isMedia = voiceContent != null || imageContent != null || mediaPartsInput != null
        fun explorer() = MessageActions.explorer(context) { uriHandler.openUri(com.kachat.app.models.KaspaExplorer.default.txUrl(message.txId)) }
        buildList<com.kachat.app.ui.components.FloatingActionItem> {
            if (isMedia) {
                // the same order as the bubble itself in a private chat; its text is the encoded file
                add(explorer())
                add(MessageActions.reply(context, onReply))
            } else {
                add(MessageActions.reply(context, onReply))
                if (onEdit != null) add(MessageActions.edit(context, onEdit))
                add(MessageActions.copyMessage(context) { copy(displayContent) })
                add(explorer())
            }
            // The pill shows WHICH emoji are on the bubble; it has no room to say how many or from whom.
            // In a group that is the interesting question.
            if (reactions.isNotEmpty()) add(MessageActions.reactions(context, reactions.size) { showReactions = true })
            if (canRetry) add(MessageActions.retry(context, onRetry))
            if (onSelect != null) add(MessageActions.select(context, onSelect))
        }
    }
    val latestOnReply by rememberUpdatedState(onReply)
    // A link's card is the whole message: it has its own hold.
    val cardIsTheMessage = remember(displayContent, voiceContent, imageContent, mediaPartsInput) {
        voiceContent == null && imageContent == null && mediaPartsInput == null &&
            (KaChatLink.findFirst(displayContent) != null || TextLinkify.isEntirelyLink(displayContent))
    }
    /** The first web link in a text that says more than that. */
    val separateLink = remember(displayContent, cardIsTheMessage, voiceContent, imageContent, mediaPartsInput) {
        if (cardIsTheMessage || voiceContent != null || imageContent != null || mediaPartsInput != null) null
        else TextLinkify.findUrls(displayContent).firstOrNull()?.uri
    }
    val highlightColor by animateColorAsState(
        if (isHighlighted) KaspaTeal.copy(alpha = 0.18f) else Color.Transparent,
        label = "messageHighlight"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(highlightColor, RoundedCornerShape(12.dp))
    ) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isSent) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom
    ) {
        if (!isSent) {
            groupAvatarButton(
                address = message.senderAddress,
                avatarUrl = avatarUrl,
                fallbackText = senderName,
                onTap = onAvatarTap
            )
            Spacer(modifier = Modifier.width(8.dp))
        }

        Column(
            horizontalAlignment = if (isSent) Alignment.End else Alignment.Start,
            modifier = Modifier.onGloballyPositioned { coords ->
                menuAnchor = coords.positionInWindow() + Offset(0f, coords.size.height.toFloat())
            }
        ) {
            // The double-tap bar sits directly above the message, as iOS's does.
            InlineQuickReactionBar(messageId = message.txId, onReact = onReact, onReply = onReply)
            // Always shown now (own messages say "You"), matching broadcast rooms - previously
            // only incoming messages got a name label at all, so an outgoing message had no
            // sender indicator next to its avatar.
            Text(
                text = if (isSent) stringResource(R.string.reactions_you) else senderName,
                color = KaspaTeal,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 2.dp)
            )

            if (replyContent != null) {
                Surface(
                    color = LocalAppColors.current.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .padding(bottom = 4.dp)
                        .widthIn(max = 240.dp)
                        .clickable { onJumpToReply(replyContent.replyToId) }
                ) {
                    Column(modifier = Modifier.padding(8.dp)) {
                        Text(
                            replySenderName ?: stringResource(R.string.pc_original_message_not_loaded),
                            color = if (replySenderName != null) KaspaTeal else LocalAppColors.current.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            GroupMentionCodec.decodeForDisplay(replyQuotePreview ?: replyContent.shownPreview, groupMembersForMentions, resolveMentionName),
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 12.sp,
                            fontStyle = if (replySenderName == null) androidx.compose.ui.text.font.FontStyle.Italic else null,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Box(if (cardIsTheMessage) Modifier else Modifier.messageHold(hold)) {
            when {
                // A multi-part photo still arriving, and a long voice note played as one.
                mediaPartsInput != null && mediaPartsInput.isPhoto && joinedPhoto == null ->
                    PhotoPartsPlaceholderBubble(input = mediaPartsInput, isSent = isSent, onLongPress = { hold.lift() }, onDoubleClick = { QuickReactionBarState.activeId = message.txId })
                mediaPartsInput != null && !mediaPartsInput.isPhoto ->
                    MultipartAudioBubble(input = mediaPartsInput, isSent = isSent, onLongPress = { hold.lift() }, onDoubleClick = { QuickReactionBarState.activeId = message.txId })
                voiceContent != null -> AudioBubble(voiceContent = voiceContent, isSent = isSent, onLongPress = { hold.lift() }, onDoubleClick = { QuickReactionBarState.activeId = message.txId })
                imageContent != null -> ImageBubble(imageContent = imageContent, isSent = isSent, onLongPress = { hold.lift() }, onDoubleClick = { QuickReactionBarState.activeId = message.txId }, senderDisplayName = senderName)
                else -> {
                    var groupTextLayoutResult by remember(displayContent) { mutableStateOf<TextLayoutResult?>(null) }
                    // Sent bubbles are teal with black text/links for contrast - matches 1:1 chat's
                    // MessageBubble (Screens.kt) treatment of the same case.
                    val groupLinkColor = if (isSent) LocalAppColors.current.onOutgoingBubble else KaspaTeal
                    // A link back into KaChat (shared KaPosts post / broadcast-room invite) is
                    // claimed before the generic link path, exactly as in 1:1 and broadcast
                    // rooms: the universal-link form is an ordinary https URL, so without this a
                    // shared post is scraped over the network instead of previewing as the post.
                    val groupInternalLink = remember(displayContent) { KaChatLink.findFirst(displayContent) }
                    // The card is the WHOLE message wherever a KaChat link appears - see 1:1's
                    // identical rule. Copy keeps the full text.
                    val isEntirelyInternalLinkGroup = groupInternalLink != null
                    // Whether any member is @mentioned (their `@address` is in the raw text), as iOS
                    // `mentionedMembers` decides: most messages have none, and skip the per-member
                    // name lookups and searches below (iOS d089011f, 2026-11-25 smoothness sweep).
                    val mentionsAnyMember = remember(replyContent, message.content, groupMembersForMentions) {
                        GroupMentionCodec.mentionsAnyMember(replyContent?.text ?: message.content, groupMembersForMentions)
                    }
                    val annotatedGroupBody = remember(displayContent, isSent, groupLinkColor, groupMembersForMentions, mentionDomains, mentionsAnyMember) {
                        buildAnnotatedString {
                            append(displayContent)
                            // Clickable @mentions: link each member's @label run to their address (tap opens a 1:1).
                            if (mentionsAnyMember) for (member in groupMembersForMentions) {
                                if (member.address == myAddress) continue
                                val label = resolveMentionLabel(member.address)
                                if (label.isBlank()) continue
                                val token = "@$label"
                                var idx = displayContent.indexOf(token)
                                while (idx >= 0) {
                                    addStyle(SpanStyle(color = groupLinkColor), idx, idx + token.length)
                                    addStringAnnotation("MENTION", member.address, idx, idx + token.length)
                                    idx = displayContent.indexOf(token, idx + token.length)
                                }
                            }
                            for (match in TextLinkify.findUrls(displayContent)) {
                                addStyle(SpanStyle(color = groupLinkColor, textDecoration = TextDecoration.Underline), match.range.first, match.range.last + 1)
                                addStringAnnotation("URL", match.uri, match.range.first, match.range.last + 1)
                            }
                        }
                    }
                    val isEntirelyLinkGroup = remember(displayContent) { TextLinkify.isEntirelyLink(displayContent) }
                    if (isEntirelyInternalLinkGroup) {
                        // Nothing but an in-app KaChat link: the post/invite card IS the message.
                        KaChatInternalLinkCard(
                            ref = groupInternalLink!!.ref,
                            url = groupInternalLink.raw,
                            txId = message.txId,
                            onSelect = onSelect,
                            onDoubleTap = { QuickReactionBarState.activeId = message.txId }
                        )
                    } else if (groupInternalLink == null && isEntirelyLinkGroup) {
                        // Bare-link message: the preview card replaces the text bubble (matches the
                        // 1:1 chat / iOS). fallbackText keeps the link visible/tappable if no preview
                        // data is ever found, so the message never renders as nothing.
                        LinkPreviewCard(
                            url = TextLinkify.findUrls(displayContent).first().uri,
                            txId = message.txId,
                            fallbackText = displayContent,
                            onSelect = onSelect,
                            onDoubleTap = { QuickReactionBarState.activeId = message.txId },
                            isOutgoing = isSent,
                            autoFetch = isSent || linkPreviewAutoFetch,
                            // Reply among the card's choices, a tap's too (iOS 1e8a5e22, audit 2026-12-06 M9)
                            onReply = onReply,
                        )
                    } else {
                        Surface(
                            color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.widthIn(max = 280.dp)
                        ) {
                            Text(
                                text = annotatedGroupBody,
                                color = if (isSent) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary,
                                modifier = Modifier
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .semantics { onLongClick { hold.lift(); true } }
                                    .pointerInput(annotatedGroupBody) {
                                        detectTapGestures(
                                            // on a link: that link's choices
                                            onLongPress = { position ->
                                                val url = groupTextLayoutResult?.let { layout -> linkAt(layout, annotatedGroupBody, position) }
                                                if (url == null) hold.lift()
                                                else hold.lift(
                                                    MessageActions.forLink(
                                                        context,
                                                        url,
                                                        open = {
                                                            val internal = KaChatLink.parse(url)
                                                            if (internal != null) openKaChatLink(context, internal, fromChat = true)
                                                            else uriHandler.openUri(url)
                                                        },
                                                        copy = { copy(url) },
                                                        reply = { latestOnReply() },
                                                    )
                                                )
                                            },
                                            onDoubleTap = { QuickReactionBarState.activeId = message.txId },
                                            onTap = { offset ->
                                                val layout = groupTextLayoutResult ?: return@detectTapGestures
                                                val charOffset = layout.getOffsetForPosition(offset)
                                                val mention = annotatedGroupBody.getStringAnnotations("MENTION", charOffset, charOffset).firstOrNull()
                                                if (mention != null) {
                                                    navController.navigate("chat/${mention.item}") // straight to a 1:1 with that person
                                                } else {
                                                    annotatedGroupBody.getStringAnnotations("URL", charOffset, charOffset)
                                                        .firstOrNull()?.let { annotation ->
                                                            // a link: its choices, as a hold; a tap never opens it by
                                                            // itself (iOS e15d1503, owner 2026-12-06). Open Link opens an
                                                            // in-app link in place; only a real web link leaves for the
                                                            // browser (see KaChatLink).
                                                            val url = annotation.item
                                                            hold.lift(
                                                                MessageActions.forLink(
                                                                    context,
                                                                    url,
                                                                    open = {
                                                                        val internal = KaChatLink.parse(url)
                                                                        if (internal != null) openKaChatLink(context, internal, fromChat = true)
                                                                        else uriHandler.openUri(url)
                                                                    },
                                                                    copy = { copy(url) },
                                                                    reply = { latestOnReply() },
                                                                )
                                                            )
                                                        }
                                                }
                                            }
                                        )
                                    },
                                onTextLayout = { groupTextLayoutResult = it }
                            )
                        }
                    }
                }
            }
                // Reaction pill anchored to the bubble's inner-bottom corner (overlaps ~10dp),
                // exactly like 1:1 chat - not floated off to the side of the row.
                if (reactions.isNotEmpty()) {
                    ReactionPill(
                        reactions = reactions,
                        myAddress = myAddress,
                        modifier = Modifier
                            .align(if (isSent) Alignment.BottomStart else Alignment.BottomEnd)
                            .offset(y = 10.dp)
                    )
                }
            }

            // Link within longer text: its card beneath the text bubble, outside the bubble's own Box
            // (as in 1:1, iOS), so each lifts on its own when held. An internal link is always claimed
            // above as the message itself, so only an external link can still want a card down here.
            separateLink?.let { url ->
                if (reactions.isNotEmpty()) Spacer(modifier = Modifier.height(14.dp))
                LinkPreviewCard(url = url, txId = message.txId, onSelect = onSelect, onDoubleTap = { QuickReactionBarState.activeId = message.txId }, isOutgoing = isSent, autoFetch = isSent || linkPreviewAutoFetch, onReply = onReply)
            }

            // The time under every message, and your own messages' status after it (iOS
            // fc6aec6). The failed label is itself the retry button (DeliveryStatusLabel).
            MessageTimeLine(
                timestampMs = message.blockTimestamp,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                if (isSent) {
                    DeliveryStatusLabel(
                        status = deliveryStatusOf(message.deliveryStatus, isOutgoing = isSent),
                        onRetry = if (canRetry) onRetry else null,
                    )
                }
            }

            // "edited" under the bubble - the mark every platform shows on an edited message.
            if (isEdited) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.edited_mark),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .align(if (isSent) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(top = 2.dp)
                    )
                }
            }

            // The pill (anchored to the bubble's inner-bottom corner above) is offset ~10dp down,
            // and offset reserves no layout space, so reserve it here - otherwise it overlaps the
            // content/next message below it. Matches 1:1 chat (Screens.kt).
            if (reactions.isNotEmpty()) {
                Spacer(modifier = Modifier.height(14.dp))
            }

            // A reaction (not the message) that failed to send: red "Retry" under the message,
            // paired with the error icon on the reaction pill. Shown for reactions on any message.
            reactions.firstOrNull { it.deliveryStatus == "failed" }?.let { failedReaction ->
                Box(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.retry),
                        color = LocalAppColors.current.danger,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(if (isSent) Alignment.CenterStart else Alignment.CenterEnd)
                            .padding(top = 2.dp)
                            .clickable { onRetryReaction(failedReaction) }
                    )
                }
            }
        }

        if (isSent) {
            Spacer(modifier = Modifier.width(8.dp))
            groupAvatarButton(address = myAddress, avatarUrl = myAvatarUrl, fallbackText = stringResource(R.string.reactions_you), onTap = onAvatarTap)
        }
    }
    }

    if (showReactions) {
        ChatReactionsSheet(
            reactions = reactions,
            isMe = { it == myAddress },
            nameFor = { resolveMentionName(it) },
            // This bubble only carries its own sender's avatar, so that is the one it can
            // answer for; everyone else falls back to initials until the roster is threaded
            // through here.
            avatarFor = { if (it == message.senderAddress) avatarUrl else if (it == myAddress) myAvatarUrl else null },
            onDismiss = { showReactions = false },
        )
    }
}

/**
 * The sender's avatar. Tapping it opens the sender half sheet - View Profile / Open Chat /
 * Pay in Kaspa / Copy Address / Mute / Hide - presented by the parent (see
 * [SenderActionsSheet]), the same shape as the broadcast room's. This was a popup menu of bare
 * labels; the sheet has room to say what each option does, and one sheet serves every row.
 */
@Composable
private fun groupAvatarButton(
    address: String?,
    avatarUrl: String?,
    fallbackText: String,
    onTap: (String) -> Unit
) {
    ContactAvatar(
        imageUrl = avatarUrl,
        fallbackText = fallbackText,
        size = 32.dp,
        modifier = if (address != null) Modifier.clickable { onTap(address) } else Modifier,
        address = address
    )
}

/**
 * Group membership. Kept intentionally minimal, mirroring iOS KaChat's `GroupChatInfoView` —
 * member add/remove UI is a natural next step once this is in front of you. No invite-link/join
 * flow - every member is added directly by the admin (see `GroupRepository`'s class doc for why
 * the invite beacon was removed). Tapping a member opens their normal 1:1 "User Info" screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupChatInfoScreen(
    navController: NavController,
    groupId: String,
    chatViewModel: ChatViewModel = hiltViewModel()
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val groups by chatViewModel.groups.collectAsState()
    val group = groups.firstOrNull { it.groupId == groupId }
    val inviteStatuses by remember(groupId) { chatViewModel.groupInviteStatuses(groupId) }.collectAsState(initial = emptyMap())
    // Members a membership change still owes the group's current key (iOS 1c54aa68, audit 2026-12-10-5 M5).
    val undeliveredMembers by remember(groupId) { chatViewModel.groupUndeliveredMembers(groupId) }.collectAsState(initial = emptySet())
    // Merged contact+KNS maps so the roster shows avatars + KNS names for non-contact members too
    // (see the group thread screen / VM's groupMemberAvatarsByAddress/groupMemberNamesByAddress).
    val contactAvatarsByAddress by chatViewModel.groupMemberAvatarsByAddress.collectAsState()
    val contactAliasesByAddress by chatViewModel.groupMemberNamesByAddress.collectAsState()
    val groupMentionsOnly by chatViewModel.groupMentionsOnly.collectAsState()
    val groupSilent by chatViewModel.groupSilent.collectAsState()
    val refreshingGroupIds by chatViewModel.refreshingGroupIds.collectAsState()
    val groupRefreshState by chatViewModel.groupRefreshState.collectAsState()
    val members = remember(group?.membersJson) {
        group?.let(::parseGroupMembers) ?: emptyList()
    }

    // Blocking progress for "Refresh Messages". The repair walks the invite stream, then every
    // epoch key, then each member's message stream from the very beginning - real work that took
    // real time behind a spinner too small to mean anything, which is why the button read as
    // doing nothing even when it worked.
    val refreshState = groupRefreshState?.takeIf { it.groupId == groupId }
    if (refreshState != null) {
        val state = refreshState
        Dialog(
            onDismissRequest = { if (state.recovered != null) chatViewModel.clearGroupRefreshState() },
            properties = DialogProperties(dismissOnBackPress = state.recovered != null, dismissOnClickOutside = false)
        ) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(LocalAppColors.current.surface)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val recovered = state.recovered
                if (recovered != null) {
                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.refresh_complete), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (recovered > 0) {
                            if (recovered == 1) stringResource(R.string.recovered_one_message) else stringResource(R.string.recovered_n_messages, recovered)
                        } else {
                            stringResource(R.string.no_new_messages_were_recovered)
                        },
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                    // Says WHICH wall the repair hit, so "nothing recovered" is diagnosable
                    // rather than just disappointing.
                    val rejects = state.rejections
                    if (rejects != null && !rejects.isEmpty) {
                        Spacer(Modifier.height(8.dp))
                        Column(horizontalAlignment = Alignment.Start) {
                            if (rejects.noRootForEpoch > 0) {
                                Text(stringResource(R.string.from_an_epoch_this_device_holds_no, rejects.noRootForEpoch), color = LocalAppColors.current.textSecondary, fontSize = 11.sp)
                            }
                            if (rejects.senderNotInRoster > 0) {
                                Text(stringResource(R.string.from_someone_no_longer_in_the_group, rejects.senderNotInRoster), color = LocalAppColors.current.textSecondary, fontSize = 11.sp)
                            }
                            if (rejects.decryptFailed > 0) {
                                Text(stringResource(R.string.that_failed_to_decrypt, rejects.decryptFailed), color = LocalAppColors.current.textSecondary, fontSize = 11.sp)
                            }
                            if (rejects.epochRootsArchived > 0) {
                                Text(stringResource(R.string.recovered_older_epoch_key_s, rejects.epochRootsArchived), color = LocalAppColors.current.textSecondary, fontSize = 11.sp)
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = { chatViewModel.clearGroupRefreshState() }) {
                        Text(stringResource(R.string.done), color = KaspaTeal, fontWeight = FontWeight.Bold)
                    }
                } else {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(14.dp))
                    Text(stringResource(R.string.rebuilding_this_group), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(state.label(androidx.compose.ui.platform.LocalContext.current), color = LocalAppColors.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.re_reading_the_whole_group_from_the),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 11.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }

    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var showHiddenUsers by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    // The name is a field in the header while renaming: in place, never a pop-up. A rename is paid
    // for, so ending it asks about the fee first ([showRename]); a question put back unanswered
    // (another panel was up) opens the field again with what was typed (iOS 1c54aa68, audits 2026-12-10-6 L and -7).
    var renamingInPlace by remember { mutableStateOf(false) }
    var renameAnswered by remember { mutableStateOf(false) }
    var renameQuestionClosed by remember { mutableStateOf(0) }
    var resendMessage by remember { mutableStateOf<String?>(null) }
    // Members whose removal is under way, and a removal's own result, never under "Resend Invites"
    // (iOS 1c54aa68, audit 2026-12-10-4 M9).
    var removingMembers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var removeMemberError by remember { mutableStateOf<String?>(null) }
    var removeMemberDone by remember { mutableStateOf<String?>(null) }
    var showAddMembers by remember { mutableStateOf(false) }
    // Per-member confirmations (match iOS/desktop): resend one invite, or remove one member.
    var memberToResend by remember { mutableStateOf<com.kachat.app.models.GroupMember?>(null) }
    var memberToRemove by remember { mutableStateOf<com.kachat.app.models.GroupMember?>(null) }
    // Members list is a collapsed-by-default dropdown, not an always-open list.
    var membersExpanded by remember { mutableStateOf(false) }
    // Confirm before resending invites to everyone.
    var showResendAllConfirm by remember { mutableStateOf(false) }
    val conversations by chatViewModel.conversations.collectAsState()
    // Group photo (admin): pick an image, compress it, and push it to every member.
    val photoContext = LocalContext.current
    val photoScope = rememberCoroutineScope()
    var groupPhotoError by remember { mutableStateOf<String?>(null) }
    // Confirm (with fee) before committing a photo change.
    var pendingPhotoHex by remember { mutableStateOf<String?>(null) }
    var showRemovePhotoConfirm by remember { mutableStateOf(false) }
    val groupPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            photoScope.launch {
                try {
                    val hex = withContext(Dispatchers.IO) {
                        val prepared = ImagePrep.prepareForChatMessage(photoContext, uri, targetBytes = 10 * 1024)
                        prepared.bytes.joinToString("") { "%02x".format(it) }
                    }
                    // Stash it and confirm (with the estimated fee) before sending.
                    pendingPhotoHex = hex
                } catch (e: Exception) {
                    groupPhotoError = UserFacingError.message(e, context.getString(R.string.could_not_set_group_photo))
                }
            }
        }
    }
    // " Estimated network fee ≈ X KAS across N transactions." for a confirm dialog. Pure mass math.
    val groupFeeText: (Int, Int) -> String = { controlTx, photoTx ->
        val perControl = if (controlTx > 0) chatViewModel.estimateGroupControlTxFeeSompi(1600) else 0L
        val perPhoto = if (photoTx > 0) chatViewModel.estimateGroupControlTxFeeSompi(2 * ((group?.photoHex?.length ?: 0) + 300)) else 0L
        val totalSompi = perControl * controlTx + perPhoto * photoTx
        val n = controlTx + photoTx
        if (n == 1) context.getString(R.string.estimated_network_fee_one, ChatRepository.formatKas(totalSompi), KaspaUnit.symbol) else context.getString(R.string.estimated_network_fee_n, ChatRepository.formatKas(totalSompi), KaspaUnit.symbol, n)
    }

    // iOS presents Group Info as a sheet holding a Form (GroupChatDetailView's `.sheet`): the
    // grouped sheet palette (#1C1C1E behind #2C2C2E cards in dark), its rounded top 10 below the
    // status bar, "Group Info" inline with Done on glass - the same frame User Info uses (see
    // ChatInfoScreen / IosSheetPage). Android's system Back still closes it.
    IosSheetPage(grouped = true) {
        SheetNavBar(
            title = stringResource(R.string.group_info),
            trailing = { SheetBarButton(stringResource(R.string.done), onClick = { navController.popBackStack() }) },
        )
        // iOS Form, measured on the iPhone: the first section 29 under the bar, 35 between
        // sections, cards 16 in from each side.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
        ) {
            Spacer(modifier = Modifier.height(29.dp))
            // Header section (a Form row on a clear background): the avatar - a PhotosPicker for
            // admins, with the pencil badge - the name in title3, the count in caption, then
            // "Remove photo" for an admin when there is a photo. 8 apart, as iOS's VStack.
            val isGroupAdmin = group?.isAdmin == true
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = if (isGroupAdmin) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { groupPhotoPicker.launch("image/*") } else Modifier
                ) {
                    // The photo when set, else the name's initial on the accent at 20% (iOS).
                    GroupAvatar(photoHex = group?.photoHex, size = 76.dp, initialOf = group?.name ?: "")
                    if (isGroupAdmin) {
                        // SF pencil.circle.fill at 22 in the accent, over a disc of the page colour.
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(LocalAppColors.current.background),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(KaspaTeal),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = stringResource(R.string.change_group_photo),
                                    tint = LocalAppColors.current.background,
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                        }
                    }
                }
                if (renamingInPlace) {
                    InlineRenameField(
                        placeholder = group?.name ?: "",
                        draft = renameText,
                        onDraftChange = { renameText = it },
                        onEnd = {
                            // The field closes; a new name (not empty, not the same) asks about the fee before it's sent.
                            if (renamingInPlace) {
                                renamingInPlace = false
                                val trimmed = renameText.trim()
                                if (trimmed.isNotEmpty() && trimmed != group?.name?.trim()) {
                                    renameAnswered = false
                                    showRename = true
                                }
                            }
                        },
                        modifier = Modifier.padding(horizontal = 24.dp),
                        fontSize = 20.sp,
                    )
                } else {
                    Text(
                        text = group?.name ?: stringResource(R.string.group),
                        color = LocalAppColors.current.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                }
                Text(
                    // "1 member", not "1 members" (iOS 1c54aa68, audit 2026-12-10-3 L12)
                    text = if (members.size == 1) stringResource(R.string.a1c54_groups_one_member, 1)
                        else stringResource(R.string.group_info_member_count, members.size),
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 12.sp
                )
                if (isGroupAdmin && !group?.photoHex.isNullOrEmpty()) {
                    // iOS: Button("Remove photo", role: .destructive) in caption.
                    Text(
                        text = stringResource(R.string.group_info_remove_photo),
                        color = LocalAppColors.current.danger,
                        fontSize = 12.sp,
                        modifier = Modifier.clickable { showRemovePhotoConfirm = true }
                    )
                }
            }

            // Members: iOS's DisclosureGroup - one row with a chevron that turns down to open
            // the roster in the same card, collapsed by default.
            Spacer(modifier = Modifier.height(35.dp))
            GroupInfoSection {
                GroupInfoDisclosureRow(
                    label = stringResource(R.string.group_info_members_count, members.size),
                    expanded = membersExpanded,
                    onClick = { membersExpanded = !membersExpanded },
                )
                if (membersExpanded) {
                    members.forEachIndexed { index, member ->
                        // The separator above a row starts under the text of the row above it.
                        GroupInfoDivider(start = if (index == 0) 16.dp else 60.dp)
                        val memberLabel = contactAliasesByAddress.liveNameFor(member.address)
                            ?: member.displayName?.takeIf { it.isNotBlank() }
                            ?: KaspaAddress.shortDisplay(member.address)
                        // iOS memberRow: 32 avatar, the name, "Admin" in caption, and for an admin
                        // the resend / remove buttons (each confirmed first), 12 apart.
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { navController.navigate("chat_info/${member.address}") }
                                .heightIn(min = 52.dp)
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ContactAvatar(
                                imageUrl = contactAvatarsByAddress[member.address],
                                fallbackText = memberLabel,
                                size = 32.dp,
                                address = member.address
                            )
                            Text(
                                text = memberLabel,
                                color = LocalAppColors.current.textPrimary,
                                fontSize = 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (member.isAdmin) {
                                Text(stringResource(R.string.admin), color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
                            }
                            // Where this member stands on their invite (iOS bfe9f022): someone who
                            // joined is just a member.
                            when (inviteStatuses[member.address]) {
                                com.kachat.app.util.GroupMemberStatus.INVITED ->
                                    Text(stringResource(R.string.group_member_invited), color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
                                com.kachat.app.util.GroupMemberStatus.DECLINED ->
                                    Text(stringResource(R.string.group_member_declined), color = LocalAppColors.current.danger, fontSize = 12.sp)
                                else -> Unit
                            }
                            // A membership change still owes them the group's current key (a kill or
                            // an outage midway): said here, with Resend (iOS 1c54aa68, audit 2026-12-10-5 M5).
                            val notDelivered = group?.isAdmin == true && !member.isAdmin && member.address in undeliveredMembers
                            if (notDelivered) {
                                Text(stringResource(R.string.a1c54_groups_not_delivered), color = LocalAppColors.current.warning, fontSize = 12.sp)
                            }
                            if (group?.isAdmin == true && !member.isAdmin) {
                                // Named for TalkBack and given a 44 target: icon only, they were
                                // small (iOS audit 2026-11-24 #39).
                                val resendLabel = stringResource(R.string.resend_invite)
                                if (notDelivered) {
                                    // owed the key: a Resend button, not just the icon (iOS 1c54aa68)
                                    Text(
                                        stringResource(R.string.a1c54_groups_resend),
                                        color = KaspaTeal,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(KaspaTeal.copy(alpha = 0.15f))
                                            .clickable { memberToResend = member }
                                            .semantics { contentDescription = resendLabel }
                                            .padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .clickable { memberToResend = member },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = resendLabel, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                                    }
                                }
                                if (member.address in removingMembers) {
                                    // the key rotation is on its way (iOS 1c54aa68, audit 2026-12-10-4 M9)
                                    val removingLabel = stringResource(R.string.a1c54_groups_removing)
                                    Box(Modifier.size(44.dp).semantics { contentDescription = removingLabel }, contentAlignment = Alignment.Center) {
                                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(18.dp))
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .clickable(enabled = removingMembers.isEmpty()) { memberToRemove = member },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Outlined.Delete, contentDescription = stringResource(R.string.remove_member),
                                            tint = LocalAppColors.current.danger.copy(alpha = if (removingMembers.isEmpty()) 1f else 0.4f),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Hidden Users, a card of its own.
            Spacer(modifier = Modifier.height(35.dp))
            GroupInfoSection {
                GroupInfoRow(Icons.Outlined.VisibilityOff, stringResource(R.string.hidden_users)) { showHiddenUsers = true }
            }

            // Refresh Messages and the notification switches share one card.
            Spacer(modifier = Modifier.height(35.dp))
            GroupInfoSection {
                GroupInfoRow(
                    icon = Icons.Default.Refresh,
                    label = stringResource(R.string.group_info_refresh_messages),
                    enabled = groupId !in refreshingGroupIds,
                    onClick = { chatViewModel.refreshGroup(groupId) },
                )
                GroupInfoDivider(start = 54.dp)
                GroupInfoSwitchRow(
                    label = stringResource(R.string.group_info_silent_group_chat),
                    checked = groupId in groupSilent,
                    onCheckedChange = { chatViewModel.setGroupSilent(groupId, it) },
                )
                if (com.kachat.app.util.MentionsFeature.ENABLED) {
                    GroupInfoDivider(start = 16.dp)
                    GroupInfoSwitchRow(
                        label = stringResource(R.string.only_notify_if_i_m_mentioned),
                        checked = groupId in groupMentionsOnly,
                        // Silent already means "never", so the finer rule underneath it is moot.
                        enabled = groupId !in groupSilent,
                        onCheckedChange = { chatViewModel.setGroupMentionsOnly(groupId, it) },
                    )
                }
            }

            if (group?.isAdmin == true) {
                Spacer(modifier = Modifier.height(35.dp))
                GroupInfoSection {
                    GroupInfoRow(Icons.Outlined.Edit, stringResource(R.string.rename_group)) {
                        renameText = group.name
                        renameError = null
                        renamingInPlace = true
                    }
                    GroupInfoDivider(start = 54.dp)
                    GroupInfoRow(Icons.Default.Refresh, stringResource(R.string.group_info_resend_invites_to_all)) { showResendAllConfirm = true }
                    GroupInfoDivider(start = 54.dp)
                    GroupInfoRow(Icons.Outlined.PersonAdd, stringResource(R.string.ab_add_members)) { showAddMembers = true }
                }
            }

            // Delete Group: iOS's destructive Label - the title red in the regular weight, the
            // trash in the accent like every other row's symbol.
            Spacer(modifier = Modifier.height(35.dp))
            GroupInfoSection {
                GroupInfoRow(
                    icon = Icons.Outlined.Delete,
                    label = stringResource(R.string.delete_group),
                    textColor = LocalAppColors.current.danger,
                ) { showDeleteConfirmation = true }
            }
            Spacer(modifier = Modifier.height(35.dp))
        }
    }

    // The new name costs a fee per member: asked in the app's panel (iOS 1c54aa68, audit 2026-12-10-6 L).
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showRename) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.rename_group),
            stringResource(R.string.every_member_will_see_the_new) + groupFeeText((members.size - 1).coerceAtLeast(0) + 1, 0),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.save), Icons.Default.Check) {
                renameAnswered = true
                val trimmed = renameText.trim()
                // the same name pays N+1 fees for nothing (iOS 1c54aa68, audit 2026-12-10-4 L5)
                if (trimmed.isNotEmpty() && trimmed != group?.name?.trim()) {
                    chatViewModel.renameGroup(groupId, trimmed) { error -> renameError = error }
                }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true) {
                renameAnswered = true
            },
        ),
        onDone = {
            showRename = false
            renameQuestionClosed++
        },
    )
    // Put back unanswered (refused while another panel was up): the field opens again with the typed name.
    LaunchedEffect(renameQuestionClosed) {
        if (renameQuestionClosed > 0 && !renameAnswered && !showRename && !renamingInPlace) {
            renameAnswered = true
            renamingInPlace = true
        }
    }

    // The app's panels, never system alerts (iOS 1c54aa68, audits 2026-12-10-4 L6 and -6 UI4).
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.couldn_t_rename_group), renameError) { renameError = null }
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.resend_invites), resendMessage) { resendMessage = null }
    // a removal's own result (M9)
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.a1c54_groups_couldnt_remove), removeMemberError) { removeMemberError = null }
    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.remove_member), removeMemberDone) { removeMemberDone = null }

    // Confirm resending one member's invite (Send / Cancel), in the app's panel (iOS 1c54aa68, audit
    // 2026-12-10-4 L6). The member captured as it is now.
    val resendingMember = memberToResend
    val resendMemberLabel = resendingMember?.let { member ->
        contactAliasesByAddress.liveNameFor(member.address)
            ?: member.displayName?.takeIf { it.isNotBlank() }
            ?: KaspaAddress.shortDisplay(member.address)
    }
    com.kachat.app.ui.components.PanelQuestion(
        question = if (resendingMember != null && resendMemberLabel != null) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.resend_invite), stringResource(R.string.resend_the_group_invite_to, resendMemberLabel, groupFeeText(1, 0)),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.send), Icons.Default.Refresh) {
                if (resendingMember != null) chatViewModel.resendGroupInviteToMember(groupId, resendingMember.address) { msg -> resendMessage = msg }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { memberToResend = null },
    )

    // Confirm removing one member from the group, in the app's panel (iOS b4ca4a7b, audit 2026-12-05-2
    // L18; a system alert before): Yes, Cancel last. The member captured as it is now.
    val removingMember = memberToRemove
    val removeMemberNote = removingMember?.let { member ->
        val label = contactAliasesByAddress.liveNameFor(member.address)
            ?: member.displayName?.takeIf { it.isNotBlank() }
            ?: KaspaAddress.shortDisplay(member.address)
        val afterN = (members.size - 2).coerceAtLeast(0)
        val hasPhoto = group?.photoHex != null
        stringResource(R.string.remove_from_the_group_chat_a_fresh, label, groupFeeText(2 * afterN + 1, if (hasPhoto) afterN else 0))
    }
    com.kachat.app.ui.components.PanelQuestion(
        question = if (removingMember != null && removeMemberNote != null) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.remove_member), removeMemberNote,
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.yes), Icons.Default.PersonRemove, isDestructive = true,
            ) {
                if (removingMember != null && removingMember.address !in removingMembers) {
                    val address = removingMember.address
                    val name = contactAliasesByAddress.liveNameFor(address)
                        ?: removingMember.displayName?.takeIf { it.isNotBlank() }
                        ?: KaspaAddress.shortDisplay(address)
                    removingMembers = removingMembers + address
                    chatViewModel.removeGroupMember(removingMember, groupId) { ok, err ->
                        removingMembers = removingMembers - address
                        if (ok) removeMemberDone = context.getString(R.string.ga54_removed_from_group, name)
                        else removeMemberError = err ?: context.getString(R.string.could_not_remove_member_please_try_again)
                    }
                }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { memberToRemove = null },
    )

    com.kachat.app.ui.components.PanelNotice(stringResource(R.string.group_photo), groupPhotoError) { groupPhotoError = null }

    // Confirm setting a NEW group photo (Send/Cancel), estimated from the photo's own size, in the
    // app's panel (iOS 1c54aa68, audit 2026-12-10-4 L6). The photo captured now.
    val photoToSend = pendingPhotoHex
    val photoFeeLine = photoToSend?.let { hex ->
        val others = (members.size - 1).coerceAtLeast(0)
        val perPhoto = if (others > 0) chatViewModel.estimateGroupControlTxFeeSompi(2 * (hex.length + 300)) else 0L
        if (others == 1) stringResource(R.string.estimated_network_fee_one, ChatRepository.formatKas(perPhoto * others), KaspaUnit.symbol) else stringResource(R.string.estimated_network_fee_n, ChatRepository.formatKas(perPhoto * others), KaspaUnit.symbol, others)
    }
    com.kachat.app.ui.components.PanelQuestion(
        question = if (photoToSend != null && photoFeeLine != null) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.set_group_photo), stringResource(R.string.set_this_as_the_group_photo_for, photoFeeLine),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.send), Icons.Default.Image) {
                if (photoToSend != null) chatViewModel.setGroupPhoto(groupId, photoToSend) { err -> groupPhotoError = err }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { pendingPhotoHex = null },
    )

    // Confirm removing the group photo, in the app's panel (iOS b4ca4a7b, audit 2026-12-05-2 L18; a
    // system alert before): Remove, Cancel last.
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showRemovePhotoConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.remove_group_photo),
            stringResource(R.string.remove_the_group_photo_for_everyone, groupFeeText((members.size - 1).coerceAtLeast(0), 0)),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.remove), Icons.Default.Delete, isDestructive = true) {
                chatViewModel.setGroupPhoto(groupId, "") { err -> groupPhotoError = err }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showRemovePhotoConfirm = false },
    )

    // Confirm resending invites to everyone (Send / Cancel), in the app's panel (iOS 1c54aa68).
    val resendAllOthers = (members.size - 1).coerceAtLeast(0)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showResendAllConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.group_info_resend_invites_to_all),
            stringResource(R.string.resend_the_group_invite_to_every_member, groupFeeText(resendAllOthers + 1, if (group?.photoHex != null) resendAllOthers else 0)),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.send), Icons.Default.Refresh) {
                chatViewModel.resendGroupInvites(groupId) { msg -> resendMessage = msg }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showResendAllConfirm = false },
    )

    if (showAddMembers) {
        var addSearch by remember { mutableStateOf("") }
        var addSelected by remember { mutableStateOf(setOf<String>()) }
        var addBusy by remember { mutableStateOf(false) }
        // "Adding 2 of 3" rather than a frozen dialog - see addGroupMembers for why this can
        // legitimately take minutes. Two ints, not a Pair: destructuring one inside a composable
        // lambda collides with Compose's own component1/component2.
        var addDone by remember { mutableStateOf(0) }
        var addTotal by remember { mutableStateOf(0) }
        var addError by remember { mutableStateOf<String?>(null) }
        var showAddFeeConfirm by remember { mutableStateOf(false) }
        var addChosen by remember { mutableStateOf<List<String>>(emptyList()) }
        val existingAddresses = remember(members) { members.map { it.address }.toSet() }
        val query = addSearch.trim().lowercase()

        // A group invite is encrypted to a public key decoded from the address itself - there is
        // no handshake or prior chat to require. Limiting this to saved contacts made it look
        // like there was; the only thing missing was somewhere to put an address.
        // Address a typed username resolved to (.kachat first, like everywhere else an address is
        // accepted), and the name it resolved as (iOS 6ac48a7; 47463893).
        var addResolvedDomain by remember { mutableStateOf<String?>(null) }
        var addResolvedName by remember { mutableStateOf<String?>(null) }
        var addDomainNotFound by remember { mutableStateOf<String?>(null) }
        var addResolvingDomain by remember { mutableStateOf(false) }
        val addSelectResolution: (com.kachat.app.services.NameResolution) -> Unit = { resolution ->
            // A name service's answer must be a valid address on this network (iOS 83806b3d).
            resolution.address?.takeIf { com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(it) }?.let {
                addResolvedDomain = it
                addResolvedName = resolution.display
                addDomainNotFound = null
            }
        }
        val addOverMemberCap = members.count { !it.isAdmin } + addSelected.size > 50
        val candidates = remember(conversations, existingAddresses, query) {
            conversations.map { it.contact }
                .distinctBy { it.id }
                .filter { it.id !in existingAddresses }
                .sortedBy { it.displayName.lowercase() }
                .filter { query.isEmpty() || it.displayName.lowercase().contains(query) || it.id.lowercase().contains(query) }
        }
        val addContext = androidx.compose.ui.platform.LocalContext.current
        // Resolves a typed name in the background on every service, .kachat first (the ending
        // typed, else .kachat only - the others wait under Other domains). Anything that is
        // already an address, or too short to be a name, is left alone.
        LaunchedEffect(addSearch) {
            addResolvedDomain = null
            addResolvedName = null
            addDomainNotFound = null
            val trimmed = addSearch.trim().lowercase()
            if (trimmed.isEmpty() || com.kachat.app.util.KaspaAddress.isValid(trimmed) ||
                !com.kachat.app.services.NameServicesClient.looksLikeName(trimmed) || trimmed.length < 2
            ) {
                addResolvingDomain = false
                return@LaunchedEffect
            }
            addResolvingDomain = true
            // debounce typing: the search box changes on every keystroke
            kotlinx.coroutines.delay(300)
            val results = chatViewModel.resolveEverywhere(trimmed)
            addResolvingDomain = false
            val primary = com.kachat.app.services.NameServicesClient.primary(results, trimmed)
            if (primary != null) {
                addSelectResolution(primary)
            } else if (candidates.isEmpty()) {
                // it matched no contacts by name either: a failed lookup
                addDomainNotFound = com.kachat.app.services.NameServicesClient.notFoundMessage(addContext, trimmed, results)
            }
        }
        // Hidden when the address is already listed as a contact below, so it is never offered twice.
        // Only the active network's addresses: the invite is encrypted to the key the address carries.
        val typedAddress = remember(addSearch, addResolvedDomain, existingAddresses, candidates) {
            val trimmed = addSearch.trim()
            val candidate = if (com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(trimmed)) trimmed else addResolvedDomain
            candidate?.takeIf { addr ->
                com.kachat.app.util.KaspaAddress.isValidOnActiveNetwork(addr) && addr !in existingAddresses && candidates.none { it.id == addr }
            }
        }
        com.kachat.app.ui.theme.IosAlertDialog(
            onDismissRequest = { if (!addBusy) showAddMembers = false },
            containerColor = LocalAppColors.current.surface,
            title = {
                Column {
                    Text(stringResource(R.string.ab_add_members), color = LocalAppColors.current.textPrimary)
                    if (addBusy) {
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.kachat.app.ui.theme.IosActivityIndicator(
                                color = KaspaTeal,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (addTotal > 1) stringResource(R.string.adding_of, (addDone + 1).coerceAtMost(addTotal), addTotal)
                                else stringResource(R.string.adding_member),
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(R.string.each_member_re_keys_the_group_on),
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 11.sp,
                        )
                    }
                }
            },
            text = {
                Column {
                    TextField(
                        value = addSearch,
                        onValueChange = { addSearch = it },
                        placeholder = { Text(stringResource(R.string.c54_search_contacts_address_username), color = LocalAppColors.current.textTertiary) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = LocalAppColors.current.textSecondary) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = LocalAppColors.current.background,
                            unfocusedContainerColor = LocalAppColors.current.background,
                            focusedTextColor = LocalAppColors.current.textPrimary,
                            unfocusedTextColor = LocalAppColors.current.textPrimary,
                            cursorColor = KaspaTeal,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent
                        )
                    )
                    Spacer(Modifier.height(8.dp))
                    if (addResolvingDomain) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.c54_looking_up_username), color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        Spacer(Modifier.height(8.dp))
                    } else if (addResolvedDomain != null && addResolvedName != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = LocalAppColors.current.success, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.resolved_name, addResolvedName ?: ""), color = LocalAppColors.current.success, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        MiddleEllipsisText(
                            addResolvedDomain ?: "",
                            color = LocalAppColors.current.textSecondary,
                            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                            fontSize = 11.sp,
                        )
                    } else if (addDomainNotFound != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Cancel, contentDescription = null, tint = LocalAppColors.current.danger, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(addDomainNotFound ?: "", color = LocalAppColors.current.danger, fontSize = 12.sp)
                        }
                    }
                    if (!addResolvingDomain && (addResolvedDomain != null || addDomainNotFound != null)) {
                        Spacer(Modifier.height(8.dp))
                    }
                    if (typedAddress != null) {
                        val typedSelected = typedAddress in addSelected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    addSelected = if (typedSelected) addSelected - typedAddress else addSelected + typedAddress
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Who this is - avatar and name - the same card as create-chat.
                            AddressResolutionCard(
                                address = typedAddress,
                                domain = if (addResolvedDomain == typedAddress) addResolvedName else null,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            Icon(
                                if (typedSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (typedSelected) KaspaTeal else LocalAppColors.current.textSecondary
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    if (conversations.isEmpty() && typedAddress == null) {
                        Text(stringResource(R.string.c54_no_contacts_paste_username),
                            color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
                    } else if (candidates.isEmpty() && typedAddress == null) {
                        Text(if (query.isEmpty()) stringResource(R.string.everyone_in_your_contacts_is_already_in) else stringResource(R.string.c54_no_contacts_match_username),
                            color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
                    } else if (candidates.isNotEmpty()) {
                        LazyColumn(modifier = Modifier.heightIn(max = 320.dp)) {
                            items(candidates, key = { it.id }) { contact ->
                                val selected = contact.id in addSelected
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            addSelected = if (selected) addSelected - contact.id else addSelected + contact.id
                                        }
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ContactAvatar(
                                        imageUrl = contact.knsAvatarUrl,
                                        backupPhotoBase64 = contact.backupPhotoBase64,
                                        fallbackText = contact.avatarFallbackText,
                                        size = 36.dp,
                                        address = contact.id
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(contact.displayName, color = LocalAppColors.current.textPrimary, maxLines = 1)
                                        Text(contact.id.takeLast(16), color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                    }
                                    Icon(
                                        imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (selected) KaspaTeal else LocalAppColors.current.textSecondary
                                    )
                                }
                            }
                        }
                    }
                    addError?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = LocalAppColors.current.danger, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    // More picked than the group has room for (iOS 47463893, audit 2026-12-17-2): creation's cap holds for
                    // adds too, as a member's phone refuses a roster past its own limit.
                    if (addOverMemberCap) {
                        Text(stringResource(R.string.a56chats_group_member_cap),
                            color = LocalAppColors.current.danger, style = MaterialTheme.typography.bodySmall)
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(stringResource(R.string.new_members_can_read_messages_from_the),
                        color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = addSelected.isNotEmpty() && !addBusy && !addOverMemberCap,
                    onClick = {
                        // Confirm with the estimated fee first — each add rotates the group key.
                        addChosen = addSelected.toList()
                        showAddFeeConfirm = true
                    }
                ) {
                    Text(if (addSelected.isEmpty()) stringResource(R.string.add) else stringResource(R.string.ab_add_count, addSelected.size), color = KaspaTeal)
                }
            },
            dismissButton = {
                TextButton(enabled = !addBusy, onClick = { showAddMembers = false }) {
                    Text(stringResource(R.string.cancel), color = LocalAppColors.current.textSecondary)
                }
            }
        )
        // Fee confirmation shown after tapping Add — each added member rotates the group key.
        // The app's panel (iOS 4b37172c; a half sheet from 2026-11-24), then the progress of every
        // add on its own half sheet, which says what didn't go through (iOS AddGroupMembersView).
        var addProgress by remember { mutableStateOf<com.kachat.app.models.GroupActionProgress?>(null) }
        var addedAll by remember { mutableStateOf(false) }
        if (showAddFeeConfirm) {
            val k = addChosen.size
            val finalOthers = (members.size - 1).coerceAtLeast(0) + k
            val hasPhoto = group?.photoHex != null
            // "Add members?" in the app's panel (iOS 4b37172c, owner 2026-12-05; a half sheet before):
            // how many, then what it costs, over Add and Cancel.
            val addMessage = if (k == 1) stringResource(R.string.ga54_add_one_member) else stringResource(R.string.ga54_add_n_members, k)
            val addFeeLine = groupFeeText(k * (2 * finalOthers + 1), if (hasPhoto) k * finalOthers else 0).trim()
            com.kachat.app.ui.components.PanelQuestion(
                question = com.kachat.app.ui.components.PanelMenu.Question(
                    stringResource(R.string.add_members),
                    addMembersPanelNote(addMessage, addFeeLine),
                ),
                choices = listOf(
                    com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.add), Icons.Default.PersonAdd) {
                        addBusy = true
                        addError = null
                        addDone = 0
                        addTotal = addChosen.size
                        addedAll = false
                        chatViewModel.addGroupMembers(
                            addChosen,
                            groupId,
                            onProgress = { done, total -> addDone = done; addTotal = total },
                            onSteps = { addProgress = it },
                        ) { _, failed ->
                            addBusy = false
                            addedAll = failed == 0
                        }
                    },
                    com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
                ),
                onDone = { showAddFeeConfirm = false },
            )
        }
        addProgress?.let { progress ->
            GroupActionProgressSheet(progress) {
                addProgress = null
                if (addedAll) showAddMembers = false
            }
        }
    }

    // iOS: a sheet of its own (HiddenGroupMembersView in a NavigationStack) - "Hidden Users"
    // inline with Done, a Form listing each hidden member with Unhide, or a single grey line when
    // there are none.
    if (showHiddenUsers) {
        val hiddenMembers by chatViewModel.groupHiddenMembers.collectAsState()
        val hiddenAddresses = hiddenMembers.mapNotNull { entry ->
            val parts = entry.split("|", limit = 2)
            if (parts.size == 2 && parts[0] == groupId) parts[1] else null
        }
        IosFullSheet(
            onDismissed = { showHiddenUsers = false },
            swipeToDismiss = true,
            grouped = true,
        ) { close ->
            Column(modifier = Modifier.fillMaxSize()) {
                SheetNavBar(
                    title = stringResource(R.string.hidden_users),
                    trailing = { SheetBarButton(stringResource(R.string.done), onClick = close) },
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 16.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    if (hiddenAddresses.isEmpty()) {
                        Spacer(modifier = Modifier.height(29.dp))
                        GroupInfoSection {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .padding(horizontal = 16.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(stringResource(R.string.no_hidden_users_in_this_group), color = LocalAppColors.current.textSecondary, fontSize = 17.sp)
                            }
                        }
                    } else {
                        Spacer(modifier = Modifier.height(16.dp))
                        SettingsSection(title = stringResource(R.string.hidden_users)) {
                            hiddenAddresses.forEachIndexed { index, address ->
                                if (index > 0) GroupInfoDivider(start = 60.dp)
                                val label = contactAliasesByAddress.liveNameFor(address)
                                    ?: members.firstOrNull { it.address == address }?.displayName?.takeIf { it.isNotBlank() }
                                    ?: KaspaAddress.shortDisplay(address)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 52.dp)
                                        .padding(horizontal = 16.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ContactAvatar(
                                        imageUrl = contactAvatarsByAddress[address],
                                        fallbackText = label,
                                        size = 32.dp,
                                        address = address
                                    )
                                    Text(
                                        text = label,
                                        color = LocalAppColors.current.textPrimary,
                                        fontSize = 17.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = stringResource(R.string.unhide),
                                        color = KaspaTeal,
                                        fontSize = 17.sp,
                                        modifier = Modifier.clickable { chatViewModel.unhideGroupMember(groupId, address) }
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(35.dp))
                }
            }
        }
    }

    // In the app's panel (iOS b4ca4a7b, audit 2026-12-05-2 L18; a system alert before): Delete, Cancel
    // last. The group's name is drawn as it is.
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showDeleteConfirmation) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.delete_quoted_name, group?.name ?: stringResource(R.string.this_group)),
            stringResource(R.string.this_removes_the_group_and_its),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                chatViewModel.deleteGroupChat(groupId)
                // Back to Chats: its dock slot, or Kaspa Hub when Chats lives there (as
                // KaChatApp's chatsHome) - "chats" alone isn't on the stack then.
                val chatsHome = if (com.kachat.app.ui.AppTab.CHATS in com.kachat.app.ui.DockLayout.dock.value) com.kachat.app.ui.AppTab.CHATS.route else com.kachat.app.ui.AppTab.HUB.route
                if (!navController.popBackStack(chatsHome, inclusive = false)) com.kachat.app.ui.navigateToTab(navController, chatsHome)
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showDeleteConfirmation = false },
    )
}

/**
 * Group mirror of the 1:1 chat's `ChatHeaderCard`: the group photo over a capsule that tucks
 * under it, tapping through to Group Info. Same measurements, so the two headers read the same.
 */
@Composable
private fun GroupChatHeaderCard(
    photoHex: String?,
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ChatHeaderChipLayout(name = name, onClick = onClick, modifier = modifier) {
        GroupAvatar(photoHex = photoHex, size = CHAT_HEADER_CHIP_AVATAR)
    }
}

// MARK: - Group Info rows

/**
 * One iOS Form section: a 26pt-cornered card in the sheet's card colour holding related rows,
 * divided rather than spaced.
 */
@Composable
private fun GroupInfoSection(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(26.dp))
            .background(LocalAppColors.current.surface),
        content = content,
    )
}

/** iOS's inset separator: from under the row's text ([start]) to 16 short of the card's edge. */
@Composable
private fun GroupInfoDivider(start: Dp) {
    HorizontalDivider(
        color = LocalAppColors.current.divider,
        modifier = Modifier.padding(start = start, end = 16.dp),
    )
}

/**
 * A tappable Group Info row - iOS's `Button { } label: { Label(title, systemImage:) }` in a Form:
 * 52 tall, the symbol in the accent centred in a 26 frame 16 in, the 17pt title 12 after it in
 * [textColor] (the accent; red for Delete Group). Disabled, both go grey as iOS's do.
 */
@Composable
private fun GroupInfoRow(
    icon: ImageVector,
    label: String,
    textColor: Color = KaspaTeal,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val disabledColor = LocalAppColors.current.textSecondary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (enabled) KaspaTeal else disabledColor, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(
            label,
            color = if (enabled) textColor else disabledColor,
            fontSize = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** iOS's DisclosureGroup row in a Form: the 17pt label, and a chevron that turns from right to
 *  down as the group opens. */
@Composable
private fun GroupInfoDisclosureRow(label: String, expanded: Boolean, onClick: () -> Unit) {
    val rotation by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (expanded) 90f else 0f,
        label = "disclosureChevron",
    )
    val chevronColor = LocalAppColors.current.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = LocalAppColors.current.textPrimary,
            fontSize = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        // SF chevron.right, semibold, in the label colour.
        androidx.compose.foundation.Canvas(
            modifier = Modifier
                .size(14.dp)
                // Points the reading direction in RTL; the open state (down) is unchanged.
                .mirrorInRtl()
                .graphicsLayer { rotationZ = rotation }
        ) {
            val stroke = 2.2.dp.toPx()
            val w = size.height * 0.55f
            val left = (size.width - w) / 2f
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(left + stroke / 2f, stroke / 2f)
                lineTo(left + w - stroke / 2f, size.height / 2f)
                lineTo(left + stroke / 2f, size.height - stroke / 2f)
            }
            drawPath(
                path,
                color = chevronColor,
                style = androidx.compose.ui.graphics.drawscope.Stroke(
                    width = stroke,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round,
                ),
            )
        }
    }
}

/** A Group Info toggle row - iOS's Toggle in a Form: the 17pt label, the switch trailing, 52 tall. */
@Composable
private fun GroupInfoSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (enabled) LocalAppColors.current.textPrimary else LocalAppColors.current.textSecondary,
            fontSize = 17.sp,
            modifier = Modifier.weight(1f),
        )
        com.kachat.app.ui.theme.IosSwitch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

// MARK: - Group invites in Message Requests (iOS bfe9f022, ChatListView's GroupInviteRow /
// GroupInviteRequestView)

/** A tapped invite notification, waiting for the Chats list to open Message Requests (iOS
 *  `pendingMessageRequestsOpen`) - the same holder shape as [ProfileDeepLink], which is what covers
 *  a cold start. */
object MessageRequestsDeepLink {
    private val _pending = kotlinx.coroutines.flow.MutableStateFlow(false)
    val pending: kotlinx.coroutines.flow.StateFlow<Boolean> = _pending

    fun request() {
        _pending.value = true
    }

    fun consumePending() {
        _pending.value = false
    }
}

/** Call from the Chats list: opens Message Requests when an invite's notification asked for it. */
@Composable
fun MessageRequestsDeepLinkEffect(navController: NavController) {
    val pending by MessageRequestsDeepLink.pending.collectAsState()
    LaunchedEffect(pending) {
        if (pending) {
            MessageRequestsDeepLink.consumePending()
            navController.navigate("message_requests")
        }
    }
}

@Composable
private fun GroupInviteAvatar(size: Dp) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.2f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Default.Groups, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(size * 0.44f))
    }
}

/** The "Group Invites" section at the top of Message Requests: one row per group waiting for an
 *  answer, each opening [GroupInviteRequestScreen]. */
@Composable
fun GroupInvitesSection(
    invites: List<com.kachat.app.models.PendingGroupInvite>,
    namesByAddress: Map<String, String>,
    onOpen: (com.kachat.app.models.PendingGroupInvite) -> Unit,
) {
    val colors = LocalAppColors.current
    Column {
        Text(
            stringResource(R.string.group_invites),
            color = colors.textSecondary,
            fontSize = 13.sp,
            modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 8.dp)
        )
        Column(
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(colors.surface)
        ) {
            invites.forEachIndexed { index, invite ->
                if (index > 0) {
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 78.dp))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpen(invite) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    GroupInviteAvatar(50.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            invite.name,
                            color = colors.textPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            stringResource(R.string.group_invited_by, groupInviteName(invite.adminAddress, namesByAddress)),
                            color = colors.textSecondary,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    IosDisclosureChevron()
                }
            }
        }
    }
}

private fun groupInviteName(address: String, namesByAddress: Map<String, String>): String =
    namesByAddress.liveNameFor(address) ?: KaspaAddress.shortDisplay(address)

/**
 * What you'd be joining, with Accept and Reject. Nothing of the group exists on this device beyond
 * the invite: its messages only come in after Accept.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupInviteRequestScreen(
    navController: NavController,
    inviteId: String,
    chatViewModel: ChatViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val invites by chatViewModel.pendingGroupInvites.collectAsState()
    val namesByAddress by chatViewModel.groupMemberNamesByAddress.collectAsState()
    val avatarsByAddress by chatViewModel.groupMemberAvatarsByAddress.collectAsState()
    val invite = invites.firstOrNull { it.id == inviteId }
    // Set once Accept or Reject runs, so neither runs twice; Reject asks first, as a 1:1 request's does (iOS 1c54aa68,
    // audit 2026-12-10-4 M7, -5 L1).
    var answered by remember(inviteId) { mutableStateOf(false) }
    var showRejectConfirm by remember(inviteId) { mutableStateOf(false) }
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showRejectConfirm && invite != null) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.message_request_reject_confirm),
            // a group's own note, not a 1:1 request's
            stringResource(R.string.a1c54b_misc_reject_group_invite_note),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.message_request_reject), Icons.Default.PanTool, isDestructive = true,
            ) {
                if (!answered && invite != null) {
                    answered = true
                    chatViewModel.rejectGroupInvite(invite)
                    navController.popBackStack()
                }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showRejectConfirm = false },
    )
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.group_invite), color = colors.textPrimary, fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = colors.textPrimary
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        },
        bottomBar = {
            if (invite != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.danger.copy(alpha = 0.15f))
                            .clickable(enabled = !answered) { showRejectConfirm = true }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.message_request_reject), color = colors.danger, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(KaspaTeal)
                            .clickable(enabled = !answered) {
                                answered = true
                                val groupId = invite.groupId
                                chatViewModel.acceptGroupInvite(invite) { joined ->
                                    // Accepted: Message Requests closes and the group opens in Chats, as a 1:1 request's
                                    // Accept does (iOS 1c54aa68, audit 2026-12-10-4 M7); only while this invite is still up
                                    val here = navController.currentBackStackEntry
                                    if (here?.destination?.route != "group_invite/{inviteId}" || here.arguments?.getString("inviteId") != inviteId) {
                                        return@acceptGroupInvite
                                    }
                                    if (!navController.popBackStack("message_requests", inclusive = true)) navController.popBackStack()
                                    if (joined) MentionGroupRoute.pending.value = groupId
                                }
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.accept), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    }
                }
            }
        }
    ) { padding ->
        if (invite != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GroupInviteAvatar(76.dp)
                    Text(invite.name, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    Text(
                        stringResource(R.string.group_invited_by, groupInviteName(invite.adminAddress, namesByAddress)),
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        stringResource(R.string.group_invite_explainer),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
                Text(
                    stringResource(R.string.group_invite_members),
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp)
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp)
                        .clip(RoundedCornerShape(26.dp))
                        .background(colors.surface)
                ) {
                    invite.members.forEachIndexed { index, address ->
                        if (index > 0) {
                            HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 58.dp))
                        }
                        val label = groupInviteName(address, namesByAddress)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            ContactAvatar(imageUrl = avatarsByAddress[address], fallbackText = label, size = 32.dp, address = address)
                            Text(label, color = colors.textPrimary, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
