package com.kachat.app.ui.screens

import androidx.compose.material.icons.filled.IosShare
import com.kachat.app.util.UserFacingError
import com.kachat.app.util.redactedForLog
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.view.WindowManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.ui.theme.iosShadow
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Dock
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.outlined.Book
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MonitorHeart
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.MonetizationOn
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.composed
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.FlowRow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.navigation.NavController
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.kachat.app.R
import com.kachat.app.models.avatarFallbackText
import com.kachat.app.models.displayName
import com.kachat.app.models.MessageEntity
import com.kachat.app.models.ReactionEntity
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.AddressHistoryService
import com.kachat.app.services.UtxoEntry
import com.kachat.app.ui.components.messageHold
import com.kachat.app.ui.components.sendFlightField
import com.kachat.app.ui.components.panelMenuPress
import com.kachat.app.ui.components.rememberMessageHold
import com.kachat.app.ui.components.replyModeBackdrop
import com.kachat.app.ui.screens.covenants.KaspaGiftCalendar
import com.kachat.app.ui.screens.covenants.KaspaGiftExpiryChoices
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ChatTimeFormat
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.rememberCameraCaptureLauncher
import com.kachat.app.util.authenticateWithDeviceCredential
import com.kachat.app.util.ImageMessage
import com.kachat.app.util.ImagePrep
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.MessageReply
import com.kachat.app.util.TextLinkify
import com.kachat.app.util.MessageProtocol
import com.kachat.app.util.copyPrivateKeyWithAutoWipe
import com.kachat.app.util.VoiceMessage
import com.kachat.app.util.VoiceMessageContent
import com.kachat.app.viewmodels.ChatViewModel
import com.kachat.app.viewmodels.ConnectionStatus as ConnStatus
import com.kachat.app.viewmodels.ConnectionViewModel
import com.kachat.app.viewmodels.NodeInfo
import com.kachat.app.viewmodels.SettingsViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import com.kachat.app.util.showAddressCopiedToast
import androidx.compose.material.icons.outlined.InsertDriveFile

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatThreadScreen(
    navController: NavController,
    contactId: String,
    chatViewModel: ChatViewModel = hiltViewModel(),
    connectionViewModel: ConnectionViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
    priceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel(),
    startInPaymentMode: Boolean = false
) {
    val showFeeEstimate by settingsViewModel.showFeeEstimate.collectAsState()
    // Only this chat's row: another chat's new message or unread count must not recompose the
    // whole thread.
    val conversationFlow = remember(contactId) { chatViewModel.conversationFlow(contactId) }
    val conversation by conversationFlow.collectAsState(initial = chatViewModel.getConversation(contactId))
    // Message Requests (NO_HANDSHAKE_MESSAGING.md, iOS f7ca401): someone else started this chat
    // and you haven't accepted - the whole thread is readable, and Accept / Reject replace the
    // composer. A Private chat never carries the inbox tag.
    val messageRequestIds by chatViewModel.messageRequestIds.collectAsState()
    val isMessageRequest = contactId in messageRequestIds
    val chatRequestState by chatViewModel.chatRequestState.collectAsState()
    val isPrivateChat = contactId.lowercase() in chatRequestState.privateChats
    // A bot only takes text and Kaspa: + offers only Send Kaspa (iOS d1844582).
    val isBotChat = com.kachat.app.models.KaChatBot.isBot(contactId)
    // Opened with the Chats filter hiding it (a notification): the filter goes back to All (iOS db9dc228).
    LaunchedEffect(isBotChat) { ChatsFilterRoute.opened = if (isBotChat) ChatsListFilter.BOTS else ChatsListFilter.CHATS }
    // The thread answered at least once, so an existing bot chat never flashes the prompt below
    // on the way in (iOS hasPerformedInitialSetup).
    var botThreadLoaded by remember(contactId) { mutableStateOf(false) }
    LaunchedEffect(contactId, isBotChat) {
        if (isBotChat) {
            chatViewModel.threadMessages(contactId).first()
            botThreadLoaded = true
        }
    }
    val inboxSupported by chatViewModel.inboxSupported.collectAsState()
    LaunchedEffect(Unit) { chatViewModel.refreshInboxSupport() }
    var showRejectRequestConfirm by remember { mutableStateOf(false) }
    // the app's panel (iOS b4ca4a7b, audit 2026-12-05-2 L18; a system alert before): Cancel last
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showRejectRequestConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.message_request_reject_confirm),
            stringResource(R.string.message_request_reject_message),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.message_request_reject), Icons.Default.PanTool, isDestructive = true,
            ) {
                chatViewModel.rejectChat(contactId)
                navController.popBackStack()
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showRejectRequestConfirm = false },
    )
    // A window of the newest history plus whatever older pages have been scrolled into, not the
    // whole conversation - a two-year chat used to be mapped in full on every emission (iOS keeps
    // the same 160-row window and pages older history in from the store).
    // Each flow is remembered: built inline, a new instance on every recomposition restarted its
    // collection and re-ran the window query (media included) for nothing.
    // The thread model (filter, part grouping, chess sources) is built off the main thread from
    // the window and the older pages (audit 2026-11-27 Smoothness S1).
    val threadModelFlow = remember(contactId) { chatViewModel.threadModel(contactId) }
    // The thread's queries stop with the app in the background (audit 2026-11-25 R6).
    val threadModel by threadModelFlow.collectAsStateWhileStarted(initial = ChatThreadModel.EMPTY)
    val isLoadingOlderFlow = remember(contactId) { chatViewModel.isLoadingOlderMessages(contactId) }
    val isLoadingOlderMessages by isLoadingOlderFlow.collectAsState(initial = false)
    val hasOlderFlow = remember(contactId) { chatViewModel.hasOlderMessages(contactId) }
    val hasOlderMessages by hasOlderFlow.collectAsState(initial = true)
    // Hidden placeholders left out and one row per long voice note / multi-part photo (iOS
    // 7c5c22e3, MESSAGING.md "Long voice notes (multi-part)"): see ChatThreadModel.
    val mediaPartGroups = threadModel.mediaPartGroups
    val messages = threadModel.messages
    // Quantum-safe (QuantumSafeViews.kt, iOS ChatDetailView): the chat has its key (the header's shield), and the first
    // message sealed that way, which the line "Messages from here on are quantum-safe" sits above.
    val quantumSafeLedgerTick by com.kachat.app.services.quantumsafe.QuantumSafeLedger.changes.collectAsState()
    var quantumSafeKeyTick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { com.kachat.app.services.quantumsafe.QuantumSafeChatKeyStore.learned.collect { quantumSafeKeyTick++ } }
    val chatIsQuantumSafe = remember(contactId, messages, quantumSafeLedgerTick, quantumSafeKeyTick) {
        com.kachat.app.services.quantumsafe.QuantumSafeChatKeyStore.keys(contactId).isNotEmpty()
    }
    val quantumSafeStartId = remember(messages, quantumSafeLedgerTick, chatIsQuantumSafe) {
        if (!chatIsQuantumSafe) null
        else messages.firstOrNull { !it.isHiddenPlaceholder && com.kachat.app.services.quantumsafe.QuantumSafeLedger.contains(it.id) }?.id
    }
    var showQuantumSafeInfo by remember { mutableStateOf(false) }
    if (showQuantumSafeInfo) QuantumSafeChatsSheet(onDismiss = { showQuantumSafeInfo = false })
    // An empty bot chat, on an account with Kaspa to send a message with (iOS shouldShowBotPrompt).
    val chattingBalanceSompi by walletViewModel.balanceSompi.collectAsState()
    // the + panel's Kaspa row: the Chatting Address and every spending address (none of those on a chat-only account, iOS 5.7
    // `lookUpKaspaTotal`); null ("--") until they're read
    val plusPanelChattingSompi by walletViewModel.knownChattingSompi.collectAsState()
    val plusPanelSpendingSompi by walletViewModel.spendingTotalSompi.collectAsState()
    val plusPanelKaspaTotal = com.kachat.app.services.ChatOnly.sendable(plusPanelChattingSompi, plusPanelSpendingSompi)
    val shouldShowBotPrompt = isBotChat && botThreadLoaded && messages.isEmpty() && chattingBalanceSompi > 0L
    // Hides incoming photos until ChatRepository.photosUnlockAt; the tick redraws the chat the
    // moment that passes with the chat open (iOS incomingPhotosBlocked).
    val photosUnlockFlow = remember(contactId) { chatViewModel.photosUnlockAt(contactId) }
    val photosUnlockAt by photosUnlockFlow.collectAsState(initial = null)
    var photosUnlockTick by remember { mutableStateOf(0) }
    LaunchedEffect(photosUnlockAt) {
        val at = photosUnlockAt ?: return@LaunchedEffect
        if (at <= System.currentTimeMillis()) return@LaunchedEffect
        // ten minutes at a time: a date far ahead (a clock set back, a server's) is no length to wait (iOS 02665da9)
        while (at > System.currentTimeMillis()) delay((at - System.currentTimeMillis()).coerceIn(1L, 600_000L))
        photosUnlockTick++
    }
    val incomingPhotosBlocked = remember(photosUnlockAt, photosUnlockTick) {
        val unlockAt = photosUnlockAt
        unlockAt == null || System.currentTimeMillis() < unlockAt
    }
    val reactionsFlow = remember(contactId) { chatViewModel.getReactions(contactId) }
    val reactions by reactionsFlow.collectAsStateWhileStarted(initial = emptyList())
    val reactionsByTxId = remember(reactions) { reactions.groupBy { it.targetTxId } }
    // Reply quotes show the stored original's sender and text, never the envelope's claim (iOS 1c54aa68, audit
    // 2026-12-10-3 M2): this window's rows, then the store, read once per original.
    val messagesByTxId = remember(messages) { messages.associateBy { it.id } }
    val storedReplyOriginals = remember(contactId) { androidx.compose.runtime.mutableStateMapOf<String, MessageEntity>() }
    val askedReplyOriginals = remember(contactId) { HashSet<String>() }
    // The newest edit per message (see MessageEdit) - applied to the bubble as it is drawn, the
    // stored row is never rewritten.
    val editsFlow = remember(contactId) { chatViewModel.getEdits(contactId) }
    val edits by editsFlow.collectAsStateWhileStarted(initial = emptyList())
    val editsByTxId = remember(edits) { edits.associateBy { it.targetTxId } }
    val outgoingEdits by com.kachat.app.services.OutgoingEdits.shared.state.collectAsState()
    // The one ChatViewModel serves every chat: an edit, reply or staged photo started in another
    // chat is never shown or sent here.
    val anyEditingMessage by chatViewModel.editingMessage.collectAsState()
    val editingMessage = anyEditingMessage?.takeIf { it.contactId == contactId }
    val handshakeSendInFlight by chatViewModel.handshakeSendInFlight.collectAsState()

    val dotColorHex by connectionViewModel.dotColorHex.collectAsState()
    val myAddress by walletViewModel.address.collectAsState()
    val handshakeAcceptInFlight by chatViewModel.handshakeAcceptInFlight.collectAsState()
    val handshakeAcceptError by chatViewModel.handshakeAcceptError.collectAsState()
    // Accepting is an on-chain send and it can fail; without this the button just did nothing.
    LaunchedEffect(handshakeAcceptError) {
        handshakeAcceptError[contactId]?.let { message ->
            IosToasts.error(message)
            chatViewModel.clearHandshakeAcceptError(contactId)
        }
    }
    // iOS's "Failed to Send" alert: a send, edit, retry, handshake or media send that failed.
    val sendFailures by chatViewModel.sendFailureAlert.collectAsState()
    sendFailures[contactId]?.let { reason ->
        FailedToSendAlert(reason) { chatViewModel.clearSendFailure(contactId) }
    }
    val paymentAmount by chatViewModel.paymentAmount.collectAsState()
    val fiatPriceInCurrency by priceViewModel.currentPriceUsd.collectAsState()
    val fiatCurrencyCode by priceViewModel.currency.collectAsState()
    val estimatedFee by chatViewModel.estimatedFeeSompi.collectAsState()
    val isEstimatingFee by chatViewModel.isEstimatingFee.collectAsState()
    // The composer's text, kept as the State itself and read in only three kinds of place, so a
    // keystroke doesn't recompose this screen (message list and header included - iOS 0977a5b):
    // the text field, inside ComposerTextScope; lambdas that run on a tap (send);
    // and messageTextIsEmpty, which changes on the first and last character, not on every one.
    val messageTextState = chatViewModel.messageText.collectAsState()
    val messageTextIsEmpty by remember(messageTextState) { derivedStateOf { messageTextState.value.isEmpty() } }
    // The payment request in the text being typed, previewed above the field (iOS bfe9f022). Only
    // when the request itself changes, like messageTextIsEmpty, so typing stays cheap.
    val composerPaymentRequest by remember(messageTextState) {
        derivedStateOf { (KaChatLink.findFirst(messageTextState.value)?.ref as? KaChatLinkRef.PaymentRequest)?.request }
    }
    // What was typed here last time comes back, and is kept as it changes (iOS drafts).
    // The whole stored history loads into memory in the background while the chat is open, so
    // scrolling up never waits on the store (iOS d30cc0a).
    // Held by this screen's own token: Accept in Message Requests opens a new screen of the same
    // chat, and this one's leaving may come after that one's entering (audit 2026-12-07 M4).
    val threadViewer = remember(contactId) { Any() }
    DisposableEffect(contactId) {
        chatViewModel.openThread(contactId, threadViewer)
        onDispose {
            chatViewModel.closeThread(contactId, threadViewer)
        }
    }
    val voiceRecordingState by chatViewModel.voiceRecordingState.collectAsState()
    val voiceNoteFee by chatViewModel.voiceNoteFeeSompi.collectAsState()
    val anyPendingPhotoUri by chatViewModel.pendingPhotoUri.collectAsState()
    val pendingPhotoUri = anyPendingPhotoUri?.takeIf { chatViewModel.pendingPhotoBelongsTo(contactId) }
    // An animated GIF going on chain: "GIF Quality", its tiers GIFs, a GIF badge (iOS d7c56280).
    val pendingPhotoIsGif by chatViewModel.pendingPhotoIsGif.collectAsState()
    // Send on an on-chain photo asks High / Medium / Low first (iOS 7c5c22e3 PhotoQualitySheet).
    var showPhotoQualitySheet by remember { mutableStateOf(false) }
    val photoTierFees by chatViewModel.photoTierFees.collectAsState()
    val photoPrepFailedUri by chatViewModel.photoTierFailed.collectAsState()
    // the quality question is asked with the photo's speed below (iOS 7d3fc478)
    val anyReplyingTo by chatViewModel.replyingTo.collectAsState()
    val replyingTo = anyReplyingTo?.takeIf { it.contactId == contactId }
    /** The message reply mode shows over the blurred chat (iOS 0cfb9cd4 `replyMode`). */
    val activeReply = replyingTo?.takeIf { editingMessage == null && !isMessageRequest }
    val replyField = remember { FocusRequester() }
    com.kachat.app.ui.components.ReplyModeKeyboard(activeReply?.id, replyField)
    val kaspaExplorer by chatViewModel.kaspaExplorer.collectAsState()
    val networkFeeRate by chatViewModel.networkFeeRate.collectAsState()
    val feeRateOverride by chatViewModel.feeRateOverride.collectAsState()
    // Zero-balance funding gate — active only for a *confirmed* 0 KAS chatting balance
    // (unknown/still-loading never trips it); the helper also owns the on-entry refresh and
    // the 10s re-poll that dismisses the gate once funds arrive. Shared with group chat,
    // broadcast rooms and KaPosts — see ZeroBalanceFundingUi.kt.
    val fundingGate = rememberZeroBalanceFundingGate()

    // The "Send KAS" sheet (amount, encrypted memo, slide to send - iOS 8d208b2, afaad34). It
    // replaced the composer's payment mode; every way into a payment opens it: the "+" panel's Pay
    // in Kaspa, and the paymentMode chat route ("Pay in Kaspa" from a group or public chat's
    // sender sheet).
    // rememberSaveable (not remember) so the sheet survives a rotation.
    var showPaymentSheet by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    // Opened with the paymentMode route: presented once the push has landed, not mid-transition,
    // and only the first time (not again after a rotation).
    var startPaymentConsumed by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    /** The payment's memo, encrypted to the recipient with the payment (shown in its bubble). */
    var paymentNote by remember { mutableStateOf("") }
    /** Why the payment could not be sent - shown in the Send KAS sheet, which is still up. */
    var paymentError by remember { mutableStateOf<String?>(null) }
    /** [paymentError] is a payment that may have gone (outcome unknown): Not confirmed, Done only. */
    var paymentOutcomeUnknown by remember { mutableStateOf(false) }
    var paymentSending by remember { mutableStateOf(false) }
    /** The Send KAS sheet's confirmation: set once the payment went out, shown by the swipe-up
     *  send screen until Done (iOS 7abc06e). */
    var sentPayment by remember { mutableStateOf<SentTransaction?>(null) }
    /** The payment bubble that was tapped, driving its pop-up ([PaymentDetailPanel]). It replaced the sent-confirmation sheet after a chat
     *  payment (iOS 80a6aae). */
    var paymentDetailMessage by remember { mutableStateOf<MessageEntity?>(null) }
    /** Where this payment comes from (the sheet's From, iOS 6333dd3): the chatting address, or one
     *  picked under Choose an Address. Back to the chatting address each time the sheet opens. */
    var paymentFrom by remember { mutableStateOf<SendSource>(SendSource.Chatting) }
    /** Fee speed and a custom fee, and coin control - the same controls as every Send Kaspa
     *  screen (SendFeeControls). The extra over the base fee and the picked coins go to
     *  sendPayment (iOS 62c2773). */
    var paymentFeeTier by remember { mutableStateOf(FeeTier.NORMAL) }
    var paymentCustomExtraFeeSompi by remember { mutableStateOf<Long?>(null) }
    var isEditingPaymentFee by remember { mutableStateOf(false) }
    var paymentCustomFeeText by remember { mutableStateOf("") }
    var paymentManualUtxos by remember { mutableStateOf<List<com.kachat.app.services.UtxoEntry>?>(null) }
    var showPaymentCoinControl by remember { mutableStateOf(false) }
    val resetPaymentFeeAndCoins: () -> Unit = {
        paymentFeeTier = FeeTier.NORMAL
        paymentCustomExtraFeeSompi = null
        isEditingPaymentFee = false
        paymentManualUtxos = null
        showPaymentCoinControl = false
        chatViewModel.setPaymentManualUtxos(null)
    }
    // Gift requests in this chat (iOS cbf88b2d `GiftRequestChat`): which rows are requests, their answers for their cards
    // (Send a Gift, then Gifted; loaded with the account, as GiftRequestManager reads its own on sign-in), and your own
    // one's countdown on its message.
    val giftRequestChat: com.kachat.app.viewmodels.GiftRequestChatViewModel = hiltViewModel()
    val giftRequestRows by giftRequestChat.chat.ids.collectAsState()
    val giftRequestFailures by giftRequestChat.chat.failures.collectAsState()
    val giftRequests by giftRequestChat.manager.requests.collectAsState()
    // requests trimmed from the record once answered (iOS 7612c310, audit 2026-12-08-6 L27)
    val giftDroppedAnswers by giftRequestChat.manager.droppedAnswers.collectAsState()
    val giftCountdownPhase by giftRequestChat.countdown.phase.collectAsState()
    val giftCountdownAccount by giftRequestChat.countdown.account.collectAsState()
    val giftCountdownRowId by giftRequestChat.countdown.rowId.collectAsState()
    // your own request kept for the next time K opens: "goes out later", never "Sent" (iOS bf7867f7, audit 2026-12-07 M6)
    val giftLaterRow by giftRequestChat.chat.laterRow.collectAsState()
    // gift and invite rows' symbols (iOS 0e2946a6)
    val giftNotes by giftRequestChat.chat.notes.collectAsState()
    /** The request a Send a Gift opened the Send KAS sheet for: marked Gifted once that payment goes out. */
    var giftingRequestId by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    /** A Kaspa payment waits in the composer as a card (iOS 7d3fc478 `paymentStaged`, owner 2026-12-08): the text typed
     *  with it is its memo, its fee in the fee pill; the Send arrow sends it. */
    var paymentStaged by remember { mutableStateOf(false) }
    /** This payment's steps end on the swipe-up Review, fixed when they open: a Message Requests chat has no composer to
     *  stage in, and the chat being accepted by the gift mustn't change that mid-send (iOS 7d3fc478, audit 2026-12-08-2 M7). */
    var paymentInFullSheet by remember { mutableStateOf(false) }
    // + > Send > Kaspa, kUSDT and Kaspa Gift show their steps in a panel under the composer, where the keyboard would be
    // (owner, 2026-12-08, iOS 7d3fc478 / 7612c310 `paymentPanel`, `tokenSendPanel`, `giftPanel`; ChatSendPanel): one at a
    // time, the message field taking the keyboard back. A Message Requests chat keeps Send KAS's full sheet.
    val panelFocus = androidx.compose.ui.platform.LocalFocusManager.current
    val panelHaptic = com.kachat.app.util.rememberHaptics()
    /** The + panel's Send > Kaspa Gift: a gift's own steps, its link going into the message field (iOS 7d3fc478
     *  `giftPanelShown`). Not saveable: leaving the chat closes it, as on iOS. */
    var showGiftSheet by remember { mutableStateOf(false) }
    /** The open gift panel's guard: whether its send runs (iOS 7d3fc478 `giftGuard`, audit 2026-12-08-5 H1, M3, M4). */
    var giftGuard by remember(contactId) { mutableStateOf(GiftSendGuard()) }
    /** Send > kUSDT's pick: its steps in the panel, to this chat (iOS 7d3fc478 `tokenPanel`). */
    var dollarSendToken by remember { mutableStateOf<com.kachat.app.services.tokens.WalletToken?>(null) }
    /** The staged payment's fee pill tapped: the Send KAS panel opens on its speeds (iOS `openStagedFeeOptions`). */
    var paymentSheetFeeOptions by remember { mutableStateOf(false) }
    /** Counts Send KAS's openings: each starts its steps over on From, even with the panel already up (iOS `openPaymentSheet`
     *  sets `paymentStep = .from`). */
    var paymentPanelOpenings by remember { mutableStateOf(0) }
    val giftStillGoingOut = stringResource(R.string.pnl_gift_still_going_out)
    /** A choice that waits for the gift going out says so, never a tap that does nothing (iOS audit 2026-12-08-6 L5). */
    val giftStillSending: () -> Unit = {
        panelHaptic(com.kachat.app.util.IosHaptic.ERROR)
        IosToasts.error(giftStillGoingOut)
    }
    val openPaymentSheet: () -> Unit = openPaymentSheet@{
        // a payment still going out: the next waits for it, never wiping it as if sent (iOS 7d3fc478, audit 2026-12-08-2 M8)
        if (paymentSending) return@openPaymentSheet
        // never over a gift still going out: its panel stays until it's done, and its link never becomes this payment's memo
        // (iOS 7d3fc478, audit 2026-12-08-5 M3)
        if (giftGuard.isSending) {
            giftStillSending()
            return@openPaymentSheet
        }
        // one panel at a time under the composer
        dollarSendToken = null
        showGiftSheet = false
        panelFocus.clearFocus()
        paymentSheetFeeOptions = false
        paymentPanelOpenings++
        paymentInFullSheet = isMessageRequest
        // an edit under way gives way: its text is never the payment's memo (iOS 38e3570e, audit 2026-12-28)
        chatViewModel.endEditForPayment(contactId)
        // a payment staged before gives way; its memo stays as text
        paymentStaged = false
        chatViewModel.composerTextIsMemo = false
        giftingRequestId = null
        chatViewModel.setPaymentAmount("")
        chatViewModel.setPaymentNote("")
        paymentNote = ""
        paymentError = null
        sentPayment = null
        paymentFrom = SendSource.Chatting
        chatViewModel.setPaymentSource(null)
        resetPaymentFeeAndCoins()
        showPaymentSheet = true
    }
    val closePaymentSheet: () -> Unit = {
        showPaymentSheet = false
        // nothing staged outlives the payment it was (iOS 7d3fc478)
        paymentStaged = false
        chatViewModel.composerTextIsMemo = false
        chatViewModel.setPaymentAmount("")
        chatViewModel.setPaymentNote("")
        paymentNote = ""
        paymentError = null
        sentPayment = null
        paymentFrom = SendSource.Chatting
        chatViewModel.setPaymentSource(null)
        resetPaymentFeeAndCoins()
    }
    // Staged in the composer (iOS 7d3fc478, owner 2026-12-08): Send KAS's Review and Send > kUSDT's Review put what they
    // built in the message bubble as a card, and the Send arrow sends it. A Message Requests chat has no composer: its
    // Send a Gift keeps the swipe-up Review.
    // (The staged payment's fee pill's `paymentSheetFeeOptions` is with the panels, above.)
    val chatTokenViewModel: com.kachat.app.viewmodels.TokenViewModel = hiltViewModel()
    // one card per chat: staging in another never replaces this one's (iOS 7612c310 `stagedTokens`, audit 2026-12-08-6 L2)
    val stagedTokenAll by chatViewModel.stagedTokens.collectAsState()
    /** The kUSDT card, when it's this chat's (iOS audit 2026-12-08-4 H3). */
    val stagedTokenHere = com.kachat.app.util.ChatStaging.here(stagedTokenAll, contactId)
    var isSendingToken by remember { mutableStateOf(false) }
    /** The staged payment's fee at its speed, and why it couldn't be worked out, for the composer's pill and Send. */
    val stagedPaymentBuiltFee by chatViewModel.paymentBuiltFeeSompi.collectAsState()
    val stagedPaymentFeeError by chatViewModel.paymentFeeError.collectAsState()
    /** Send with a payment staged: set by the payment's own block further down, which holds what it sends. */
    val sendStagedPaymentRef = remember { arrayOfNulls<() -> Unit>(1) }
    /** Send KAS's steps, set by the payment's own block further down (which holds what they show and send), for the panel
     *  under the composer to draw (`inPanel` true) or the full sheet (a Message Requests chat). */
    val paymentStepsSlot = remember { mutableStateOf<(@Composable (inPanel: Boolean) -> Unit)?>(null) }
    /** Review: the sheet goes and the payment waits in the composer, what's typed its memo (iOS `stagePayment`). */
    val stagedTokenNotConfirmed = stringResource(R.string.a7dchat_not_confirmed_tap_send)
    val giftLinkInItsChat = stringResource(R.string.a76cht_gift_link_in_its_chat)
    val stagePayment: () -> Unit = stage@{
        if (!paymentSending) {
            // one card at a time here: this chat's kUSDT gives way, never one waiting to be resent (its answer was lost;
            // iOS audit 2026-12-08-5 L1)
            stagedTokenHere?.takeIf { !isSendingToken && !it.outcomeUnknown }?.let { chatViewModel.clearStagedToken(it.prepared.txid) }
            // never beside one whose answer was lost (or going out): Send would send that one, not this payment (iOS
            // 7612c310, audit 2026-12-08-6 L2)
            if (stagedTokenHere != null && (isSendingToken || stagedTokenHere.outcomeUnknown)) {
                IosToasts.error(stagedTokenNotConfirmed)
                return@stage
            }
            // an edit begun while the steps were open gives its place to the memo too (iOS 3404f8b7)
            chatViewModel.endEditForPayment(contactId)
            paymentStaged = true
            chatViewModel.composerTextIsMemo = true
            paymentNote = com.kachat.app.util.ChatStaging.memo(chatViewModel.messageText.value, MAX_PAYMENT_MEMO_LENGTH)
            paymentError = null
        }
    }
    /** The card's X: nothing is sent, the text stays - a message again, saved and priced as one (iOS audit 2026-12-08-2 L10). */
    val cancelStagedPayment: () -> Unit = {
        paymentStaged = false
        paymentSheetFeeOptions = false
        chatViewModel.composerTextIsMemo = false
        chatViewModel.saveContactDraft(contactId, messageTextState.value)
        closePaymentSheet()
        chatViewModel.refreshFeePreview()
    }
    /** Send KAS's panel goes (iOS `showPaymentSheet = false`): a staged payment, or one going out, stays in the composer; one
     *  still being set up is dropped, as its Cancel does. A Message Requests chat's full sheet is left alone. */
    val hidePaymentPanel: () -> Unit = {
        if (showPaymentSheet && !paymentInFullSheet) {
            if (paymentStaged || paymentSending) {
                showPaymentSheet = false
                paymentSheetFeeOptions = false
            } else {
                closePaymentSheet()
            }
        }
    }
    /** + > Send > kUSDT (iOS 7d3fc478 `openTokenPanel`): never while kUSDT is going out here, nor over a gift still going
     *  out (its panel stays until it's done, M3). */
    val openTokenPanel: (com.kachat.app.services.tokens.WalletToken) -> Unit = open@{ token ->
        if (isSendingToken) return@open
        if (giftGuard.isSending) {
            giftStillSending()
            return@open
        }
        panelFocus.clearFocus()
        hidePaymentPanel()
        showGiftSheet = false
        dollarSendToken = token
    }
    /** + > Send > Kaspa Gift (iOS 7d3fc478 `openGiftSheet`): under the composer; a Message Requests chat keeps the sheet. */
    val openGiftPanel: () -> Unit = open@{
        panelFocus.clearFocus()
        if (isMessageRequest) {
            showGiftSheet = true
            return@open
        }
        hidePaymentPanel()
        dollarSendToken = null
        // the gift's link goes in the message field, which a staged payment uses as its memo: the payment gives way, its
        // memo back as text (iOS 7d3fc478, audit 2026-12-08-4 M6)
        if (paymentStaged && !paymentSending) cancelStagedPayment()
        if (paymentStaged) return@open
        if (giftGuard.isSending) {
            giftStillSending()
            return@open
        }
        giftGuard = GiftSendGuard()
        showGiftSheet = true
    }
    /** This chat's screen is still up: an answer that comes after it went touches no composer. */
    val chatOnScreen = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    val paymentStagedNow by rememberUpdatedState(paymentStaged)
    DisposableEffect(Unit) {
        chatOnScreen.set(true)
        onDispose {
            chatOnScreen.set(false)
            // no Send waits here any more: a gift link isn't held for one (iOS 7612c310, audit 2026-12-08-6 L9)
            chatViewModel.composerSendWaitsForEstimate = false
            // the staged payment doesn't outlive its screen here: the composer's text is a message again, and no other
            // chat's draft is held back (iOS 7d3fc478)
            if (paymentStagedNow) {
                chatViewModel.composerTextIsMemo = false
                if (!paymentSending) {
                    chatViewModel.setPaymentAmount("")
                    chatViewModel.setPaymentNote("")
                    chatViewModel.setPaymentSource(null)
                    chatViewModel.setPaymentManualUtxos(null)
                }
            }
        }
    }
    // What's typed is the staged payment's memo: priced again with it once typing pauses (iOS `stagedMemoChanged`).
    LaunchedEffect(paymentStaged) {
        if (!paymentStaged) return@LaunchedEffect
        snapshotFlow { messageTextState.value }.collect { text ->
            val memo = com.kachat.app.util.ChatStaging.memo(text, MAX_PAYMENT_MEMO_LENGTH)
            if (memo != paymentNote) {
                delay(400)
                paymentNote = memo
            }
        }
    }
    // (A gift link held while the composer was busy is placed once it's free: below, with the Send that waits for an
    // estimate.)
    LaunchedEffect(Unit) {
        if (startInPaymentMode && !startPaymentConsumed) {
            startPaymentConsumed = true
            delay(350)
            openPaymentSheet()
        }
    }
    /** The composer's + panel ([com.kachat.app.ui.components.PanelMenuOverlay] draws it; iOS 1de489f0,
     *  owner 2026-12-03: a half sheet of tiles before). */
    val plusPanel = remember { com.kachat.app.ui.components.PanelMenu() }
    // What a + choice asks next (which dollars) is in the same panel now (iOS 4b37172c; half sheets before).
    // Local-only multi-select for deleting individual messages (never the whole chat - see
    // ChatsScreen's own delete for that) - toggled from the top bar's "Select" action.
    var isSelectingMessages by remember { mutableStateOf(false) }
    var selectedMessageIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showDeleteMessagesConfirmation by remember { mutableStateOf(false) }
    // The fee editor's guards (iOS 83806b3d, MessageFeeLimit): above 1 KAS "Fee Too High", above
    // 0.01 KAS "Use a High Fee?" with the fee waiting here for Use It.
    var showFeeTooHigh by remember { mutableStateOf(false) }
    var pendingHighFeeSompi by remember { mutableStateOf<Long?>(null) }
    // The live fee preview already reflects whatever's currently being composed (text/photo/voice/
    // payment, each a different mass) — dividing it back out by the rate that produced it recovers
    // that mass without duplicating any of estimatedFeeSompi's own calculation here.
    val effectiveRate = feeRateOverride?.toDouble() ?: networkFeeRate
    // The composer's speeds (owner, 2026-12-08, iOS 7d3fc478): Normal / Fast / Priority / Edit in the Network Fee panel,
    // in the keyboard's place, for the text's, the voice note's and the on-chain photo's fee. One set per chat: a swap
    // starts them over, its questions too (audit 2026-12-08 L8, -4 M5).
    val feeSpeeds = remember(contactId) { MessageFeeSpeeds() }
    /** The on-chain photo's quality, asked as soon as it's picked and shown in a pill over it (owner, 2026-12-08). */
    var pendingPhotoTier by remember(contactId) { mutableStateOf<com.kachat.app.util.PhotoTier?>(null) }
    /** Send waits for the quality question it raised: a pick then sends. */
    var sendAfterQuality by remember(contactId) { mutableStateOf(false) }
    /** Send with a speed while the text's fee was still being worked out: the text it was tapped with, sent once a current
     *  estimate is there, so "Use a High Fee?" is asked about the real fee (iOS 7d3fc478 `sendAfterEstimate`, audits
     *  2026-12-08-4 L18, 2026-12-08-5 M5). Anything else in the composer by then is never sent for it. */
    var sendAfterEstimateText by remember(contactId) { mutableStateOf<String?>(null) }
    val couldntReachNetwork = stringResource(R.string.covuibb_couldnt_reach)
    val photoGoesOnChain = pendingPhotoUri != null
    val textFeeTyped = feeRateOverride != null
    val feeSubject = when {
        photoGoesOnChain -> MessageFeeSpeeds.Subject.PHOTO
        voiceRecordingState.isActive -> MessageFeeSpeeds.Subject.VOICE
        else -> MessageFeeSpeeds.Subject.TEXT
    }
    /** Each subject's own fee at the network's rate: what its speeds multiply. A text's typed fee is divided back out
     *  (audit 2026-12-08-2 M1). */
    val feeBaseOf: (MessageFeeSpeeds.Subject) -> Long? = { subject ->
        when (subject) {
            MessageFeeSpeeds.Subject.PHOTO -> pendingPhotoTier?.let { photoTierFees[it] }
            MessageFeeSpeeds.Subject.VOICE -> voiceNoteFee
            MessageFeeSpeeds.Subject.TEXT -> estimatedFee?.let { fee ->
                feeRateOverride?.let { com.kachat.app.util.FeeSpeed.baseFromFee(fee, it.toDouble(), networkFeeRate) } ?: fee
            }
        }
    }
    /** The fee the pill and the panel show: at the speed, or the typed text fee. */
    val panelFeeSompi: Long? = when (feeSubject) {
        MessageFeeSpeeds.Subject.PHOTO -> feeBaseOf(feeSubject)?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.photoScale) }
        MessageFeeSpeeds.Subject.VOICE -> feeBaseOf(feeSubject)?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.voiceScale) }
        MessageFeeSpeeds.Subject.TEXT -> if (textFeeTyped) estimatedFee else estimatedFee?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.textScale) }
    }
    val feePanelFocus = androidx.compose.ui.platform.LocalFocusManager.current
    /** The fee pill: the Network Fee panel takes the keyboard's place (iOS 7d3fc478 `openMessageFeePanel`). */
    val openFeeEditor: (Long) -> Unit = open@{
        // a staged payment or kUSDT has its own fee and panel, never the message's
        if (paymentStaged || stagedTokenHere != null) return@open
        // The shown fee may lag the text by a pause (see TypingFeeGate): price the exact text now.
        chatViewModel.refreshFeePreview()
        feePanelFocus.clearFocus()
        // it takes Send KAS's panel's place, as on iOS, where both are one panel's steps
        hidePaymentPanel()
        feeSpeeds.open(feeSubject, feeRateOverride)
    }
    /** A typed text fee accepted: the fee shown divided back by the rate that priced it gives the message's mass, and
     *  the fee becomes a rate (as before); it replaces the speed only now (audit 2026-12-08-2 L2). */
    val applyTypedTextFee: (Long) -> Unit = { desiredFeeSompi ->
        val currentFeeSompi = estimatedFee ?: 0L
        if (currentFeeSompi > 0 && effectiveRate > 0) {
            val impliedMass = currentFeeSompi / effectiveRate
            chatViewModel.setFeeRateOverride(kotlin.math.ceil(desiredFeeSompi / impliedMass).toLong(), com.kachat.app.util.ConversationOwnership.contact(contactId))
        } else {
            chatViewModel.setFeeRateOverride(null)
        }
        feeSpeeds.typedFeeAccepted()
    }
    /** A speed tapped in the panel: a typed text fee goes with it; past the limit it asks first (audit 2026-12-08 M4). */
    val applyFeeTier: (FeeTier) -> Unit = { picked ->
        feeSpeeds.tier = picked
        val base = feeBaseOf(feeSubject)
        if (feeSubject == MessageFeeSpeeds.Subject.TEXT && textFeeTyped) chatViewModel.setFeeRateOverride(null)
        feeSpeeds.askOrSet(feeSubject, picked.multiplier.toDouble(), base)
        if (feeSpeeds.pendingHigh == null) feeSpeeds.syncTier(feeSubject, typed = false)
    }
    /** The panel's Edit: a text's whole fee is its typed fee, within the message fee's limits; a voice note's or
     *  photo's is spread over its parts as a scale, never under the network's or past Priority (M4). */
    val applyTypedPanelFee: (Long) -> Unit = { typed ->
        if (feeSubject == MessageFeeSpeeds.Subject.TEXT) {
            when {
                typed > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI -> showFeeTooHigh = true
                typed > com.kachat.app.util.MessageFeeLimit.WARN_SOMPI -> pendingHighFeeSompi = typed
                else -> applyTypedTextFee(typed)
            }
            // a typed fee lights no speed (audit 2026-12-08-3 L6); a refused one leaves the lit one as it was
        } else {
            val base = feeBaseOf(feeSubject)
            com.kachat.app.util.FeeSpeed.scaleFor(typed, base)?.let { feeSpeeds.askOrSet(feeSubject, it, base) }
            feeSpeeds.syncTier(feeSubject, typed = false)
        }
    }
    /** An edit past the limit: said before anything is sent, and the words stay (iOS 02665da9). */
    var editTooLong by remember { mutableStateOf<String?>(null) }
    /** The composer's Send for its text (an edit, or a new message at the text's speed). */
    val sendComposerText: () -> Unit = send@{
        // Editing: the composer's text replaces the message being edited - one edit transaction, no new bubble.
        val editing = editingMessage
        val messageText = messageTextState.value
        if (editing != null) {
            if (!com.kachat.app.util.MessageEdit.fits(messageText.trim())) {
                editTooLong = messageText.trim()
                return@send
            }
            chatViewModel.sendEdit(contactId, editing, messageText) { reason ->
                chatViewModel.reportSendFailure(contactId, reason)
            }
        } else {
            // a speed with no current estimate (one waiting for a pause in typing, or none): Send waits for it, so the
            // question below is asked about the real fee (iOS 7d3fc478, audits 2026-12-08-4 L18, 2026-12-08-5 M5)
            if (!textFeeTyped && com.kachat.app.util.FeeSpeed.isFaster(feeSpeeds.textScale) && (isEstimatingFee || estimatedFee == null)) {
                sendAfterEstimateText = messageText.trim()
                // a gift link landing meanwhile waits for it (iOS 7612c310, audit 2026-12-08-6 L9)
                chatViewModel.composerSendWaitsForEstimate = true
                chatViewModel.refreshFeePreview()
                return@send
            }
            // a speed whose fee grew past 0.01 KAS with the text asks first, and the text stays; one already said yes to
            // isn't asked again (iOS 7d3fc478, audit 2026-12-08-2 M3, -3 M1)
            if (!textFeeTyped && feeSpeeds.askAtSend(estimatedFee?.let { com.kachat.app.util.FeeSpeed.scaled(it, feeSpeeds.textScale) })) return@send
            // its bubble flies from the text field (iOS 7e0a520b), never for an edit
            com.kachat.app.ui.components.SendFlight.expect()
            chatViewModel.sendComposerMessage(contactId, messageText, feeSpeeds.takeTextScale())
        }
        chatViewModel.setMessageText("")
        feeSpeeds.close()
    }
    // The Send that waited for a current estimate goes, only with the text it was tapped with, in a free composer; no
    // estimate coming says so, never a tap that does nothing (iOS 7d3fc478 `fireSendAfterEstimate`, audits 2026-12-08-4
    // L18, 2026-12-08-5 M5). A change of either key starts this over.
    LaunchedEffect(sendAfterEstimateText, isEstimatingFee, estimatedFee) {
        val tapped = sendAfterEstimateText ?: return@LaunchedEffect
        if (isEstimatingFee) return@LaunchedEffect
        if (estimatedFee == null) {
            // the forced re-price may not have started yet
            delay(1_500L)
            sendAfterEstimateText = null
            // quietly when the text changed meanwhile, emptied too (iOS 7612c310, audit 2026-12-08-6 L13)
            if (messageTextState.value.trim() == tapped) IosToasts.error(couldntReachNetwork)
            return@LaunchedEffect
        }
        sendAfterEstimateText = null
        // only at the speed it was tapped with: a mode switch put it back to Normal (L13)
        if (messageTextState.value.trim() == tapped && com.kachat.app.util.FeeSpeed.isFaster(feeSpeeds.textScale) &&
            !paymentStaged && stagedTokenHere == null && editingMessage == null
        ) {
            sendComposerText()
        }
    }
    // nothing left to send: a waiting Send gives up quietly (iOS 7612c310, audit 2026-12-08-6 L13)
    LaunchedEffect(messageTextIsEmpty) { if (messageTextIsEmpty) sendAfterEstimateText = null }
    // A gift link held while the composer was busy, once it's free: a staged payment or this chat's kUSDT card gone, an
    // edit ended (cancelled with the field already empty too), or a waiting Send went (iOS audit 2026-12-08-5 M3; iOS
    // 7612c310, audit 2026-12-08-6 L3, L9)
    val sendWaitsForEstimate = sendAfterEstimateText != null
    LaunchedEffect(paymentStaged, stagedTokenHere == null, editingMessage == null, sendWaitsForEstimate, showPaymentSheet) {
        chatViewModel.composerSendWaitsForEstimate = sendWaitsForEstimate
        if (!paymentStaged && stagedTokenHere == null && editingMessage == null && !sendWaitsForEstimate) {
            // what was typed before an edit, once the edit is cancelled or the payment that took its place is done
            if (!showPaymentSheet) chatViewModel.bringBackTextBeforeEdit(contactId)
            chatViewModel.placePendingGiftLink(contactId)
        }
    }
    /** An on-chain photo goes at the quality and speed its pills show. */
    val sendPhotoAt: (com.kachat.app.util.PhotoTier) -> Unit = { tier ->
        feeSpeeds.close()
        chatViewModel.sendPendingPhoto(contactId, tier, feeSpeeds.takePhotoScale())
        pendingPhotoTier = null
    }
    /** A quality picked: a speed set before is asked about again past 1 KAS (audit 2026-12-08-2 M3); from Send it goes. */
    val photoQualityPicked: (com.kachat.app.util.PhotoTier, Boolean) -> Unit = { tier, sendOnPick ->
        pendingPhotoTier = tier
        sendAfterQuality = false
        if (!feeSpeeds.askForPhotoQuality(photoTierFees[tier]) && sendOnPick) sendPhotoAt(tier)
    }
    if (showPhotoQualitySheet) {
        // read as it shows: the question's onDone (a Cancel too) runs before a pick, and clears it (audit 2026-12-08 L3)
        val sendOnPick = sendAfterQuality
        PhotoQualitySheet(
            // each at the speed picked (iOS 7d3fc478, audit 2026-12-08 L6)
            fees = photoTierFees.mapValues { com.kachat.app.util.FeeSpeed.scaled(it.value, feeSpeeds.photoScale) },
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
    val photoAskedUri = remember(contactId) { mutableStateOf(pendingPhotoUri) }
    LaunchedEffect(pendingPhotoUri) {
        if (pendingPhotoUri == null) {
            pendingPhotoTier = null
            sendAfterQuality = false
            feeSpeeds.photoCleared()
            photoAskedUri.value = null
            return@LaunchedEffect
        }
        // another photo: Low and Normal until asked
        pendingPhotoTier = null
        feeSpeeds.photoCleared()
        delay(450)
        pendingPhotoTier = com.kachat.app.util.PhotoTier.LOW
        chatViewModel.preparePhotoTiers()
        // asked once per photo, not again when the chat is opened with it staged
        if (photoAskedUri.value != pendingPhotoUri) {
            photoAskedUri.value = pendingPhotoUri
            showPhotoQualitySheet = true
        }
    }
    // a voice note started or ended: the text's and the note's speeds start over, and a Send waiting for its speed's
    // estimate was for the text mode (iOS 7612c310, audit 2026-12-08-6 L13)
    LaunchedEffect(voiceRecordingState.isActive) {
        feeSpeeds.voiceChanged()
        sendAfterEstimateText = null
    }
    val micContext = LocalContext.current
    val recordAudioPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) chatViewModel.startVoiceRecording(contactId)
    }
    // Photo on chain: images only - no on-chain path fits a video.
    val photoPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) chatViewModel.setPendingPhoto(uri, contactId = contactId)
    }
    // The "+" panel's GIF: the picker offers animated images (GIF, WebP, PNG, HEIF), and anything
    // that isn't animated is turned away (iOS d7c56280, PHPickerFilter imageAnimated). Always on
    // chain, as a GIF.
    val gifPickerLauncher = rememberLauncherForActivityResult(remember { com.kachat.app.util.PickAnimatedImage() }) { uri ->
        if (uri != null) chatViewModel.setPendingGif(contactId, uri)
    }
    // Camera or microphone access is off for good: the alert explains it and opens Settings,
    // instead of a camera that never opens or a mic that does nothing (iOS ca013fc8 MediaAccess).
    var deniedMediaAccess by remember { mutableStateOf<com.kachat.app.util.MediaAccess?>(null) }
    com.kachat.app.util.MediaAccessAlert(deniedMediaAccess) { deniedMediaAccess = null }
    val startCameraCapture = rememberCameraCaptureLauncher(onDenied = { deniedMediaAccess = it }) { uri -> chatViewModel.setPendingPhoto(uri, contactId = contactId) }
    val startVoiceRecordingIfPermitted = {
        if (chatViewModel.voiceRecordingSupported) {
            if (ContextCompat.checkSelfPermission(micContext, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                chatViewModel.startVoiceRecording(contactId)
            } else {
                // A fresh Don't Allow just stops: they've only now said no.
                com.kachat.app.util.MediaAccess.MICROPHONE.request(micContext, recordAudioPermissionLauncher) { deniedMediaAccess = it }
            }
        }
    }
    // Saving a photo to the gallery needs WRITE_EXTERNAL_STORAGE only on API 28 and below (scoped
    // storage makes MediaStore inserts permission-free from API 29 on) — the pending bytes/name
    // survive the async permission prompt in this state, then get saved once it resolves.
    var pendingPhotoSave by remember { mutableStateOf<Pair<ByteArray, String>?>(null) }
    val writeStoragePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val pending = pendingPhotoSave
        pendingPhotoSave = null
        if (granted && pending != null) {
            val saved = ImagePrep.saveToGallery(micContext, pending.first, pending.second)
            if (saved) IosToasts.show(micContext.getString(R.string.photo_saved)) else IosToasts.error(micContext.getString(R.string.could_not_save_photo))
        }
    }
    val savePhotoIfPermitted = { bytes: ByteArray, fileName: String ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(micContext, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        ) {
            val saved = ImagePrep.saveToGallery(micContext, bytes, fileName)
            if (saved) IosToasts.show(micContext.getString(R.string.photo_saved)) else IosToasts.error(micContext.getString(R.string.could_not_save_photo))
        } else {
            pendingPhotoSave = bytes to fileName
            writeStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    LaunchedEffect(contactId) {
        chatViewModel.markAsRead(contactId)
    }

    // This thread's back stack entry: covered by a screen on top of it (User Info, a chess game)
    // it stays on the stack and keeps what's staged in its composer; popped, it doesn't.
    val threadEntry = androidx.compose.ui.platform.LocalLifecycleOwner.current as? androidx.navigation.NavBackStackEntry
    // One back while typing leaves the chat, as iOS's one-tap Back and its edge swipe while typing
    // (audit 2026-11-27 T3, iOS b2d6775c): the keyboard would otherwise take the first back only
    // to hide itself (TypingBack.kt). Anything open over the chat still closes first.
    // The focus and keyboard reads sit in ChatTypingBack, so typing recomposes only that, not
    // this whole screen (audit 2026-11-29 U6).
    val composerHasFocus = remember(contactId) { mutableStateOf(false) }
    // the keyboard back: the fee panel it stood in for goes (iOS 7d3fc478)
    LaunchedEffect(composerHasFocus) {
        snapshotFlow { composerHasFocus.value }.collect { focused -> if (focused && feeSpeeds.showPanel) feeSpeeds.close() }
    }
    val chatBackDispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val chatFocusManager = androidx.compose.ui.platform.LocalFocusManager.current
    ChatTypingBack(composerHasFocus) {
        chatFocusManager.clearFocus(force = true)
        if (threadEntry == null || navController.currentBackStackEntry?.id == threadEntry.id) navController.popBackStack()
    }
    // The X, a tap on the blurred chat, or Back: the reply ends and the keyboard goes (iOS 0cfb9cd4 `closeReply`).
    val closeReply: () -> Unit = {
        chatViewModel.cancelReply()
        chatFocusManager.clearFocus()
    }
    // Typing a message puts the keyboard back where a Send panel was (iOS 7d3fc478 `isMessageFocused`): Send KAS's goes
    // unless a payment is going out, kUSDT's goes, and a gift's goes unless it's still going out - then the keyboard never
    // stacks over it (audit 2026-12-08-5 M3, -6 L4).
    val hidePaymentPanelNow by rememberUpdatedState(hidePaymentPanel)
    val isMessageRequestNow by rememberUpdatedState(isMessageRequest)
    LaunchedEffect(composerHasFocus) {
        snapshotFlow { composerHasFocus.value }.collect { focused ->
            if (!focused) return@collect
            if (!paymentSending) hidePaymentPanelNow()
            dollarSendToken = null
            if (giftGuard.isSending && showGiftSheet && !isMessageRequestNow) {
                chatFocusManager.clearFocus()
                return@collect
            }
            if (!isMessageRequestNow) showGiftSheet = false
        }
    }
    DisposableEffect(contactId) {
        chatViewModel.enterContact(contactId)
        onDispose {
            chatViewModel.leaveContact(contactId)
            // a gift's steps don't follow you into another chat (iOS 52d9b709), nor kUSDT's (iOS 7612c310)
            showGiftSheet = false
            dollarSendToken = null
            // Leaving ends a recording, as in a group (iOS 83806b3d): the mic must not stay on
            // behind another screen, and the note can't be sent in another chat.
            chatViewModel.cancelVoiceRecording()
            // Not when a newer screen of this chat already holds it (audit 2026-12-07 M4).
            if ((threadEntry == null || navController.currentBackStack.value.none { it.id == threadEntry.id }) &&
                !chatViewModel.threadHeldByAnother(contactId, threadViewer)
            ) {
                chatViewModel.clearContactComposer(contactId)
            }
        }
    }
    // Voice-note playback is owned per bubble; the thread going away is what ends it.
    DisposableEffect(Unit) { onDispose { VoicePlayback.stopAllAfterChildrenDispose() } }

    // System-share intake (see ShareIntake/MainActivity.handleShareIntent): an UNTARGETED share
    // (user tapped the plain "KaChat" target, then picked this chat from the Chats list's "choose
    // a chat" banner) now has its destination — hand it to the in-place compose sheet
    // (ShareComposeSheet, rendered by KaChatApp) rather than silently pre-filling this composer.
    // Direct-share picks never reach here: they already carry their conversation and go straight
    // to the sheet from KaChatApp.
    val pendingShareContent by com.kachat.app.services.ShareIntake.pending.collectAsState()
    LaunchedEffect(pendingShareContent, contactId) {
        val share = pendingShareContent ?: return@LaunchedEffect
        if (share.targetContactId != null && share.targetContactId != contactId) return@LaunchedEffect
        com.kachat.app.services.ShareIntake.pending.value = null
        if (share.isExpired()) return@LaunchedEffect
        // A share always lands in the message composer flow, never the payment sheet.
        closePaymentSheet()
        com.kachat.app.services.ShareIntake.compose.value = com.kachat.app.services.ShareCompose(
            contactId = contactId,
            text = share.text,
            imageUris = share.imageUris
        )
    }

    LaunchedEffect(showPaymentSheet) {
        if (showPaymentSheet) {
            // The From's coins (the fee preview and Max price them), and the chatting balance the
            // From section's picker lists.
            chatViewModel.refreshSpendingUtxos()
            walletViewModel.refreshBalance()
        }
    }

    // Drives the toolbar's quick-access chess icon - null hides it entirely. The chess rows come
    // from the thread model, worked out once off the main thread and shared by this and the list
    // below (audit 2026-11-27 Smoothness S1).
    val chessSourceMessages = threadModel.chessSources
    val activeChessGame = remember(chessSourceMessages, myAddress) {
        val address = myAddress ?: return@remember null
        com.kachat.app.util.ChessGameEngine.activeGame(chessSourceMessages, address, contactId)
    }

    // Hoisted out of the content lambda for the same reason `activeChessGame` above is: `topBar`
    // is a sibling Composable lambda, and its "tap the header to go to the first message" needs
    // this list.
    // Made once the first window is in, already at its newest row (audit 2026-11-27 Smoothness
    // S10): a list made empty composed the window at index 0 for a frame before the jump to the
    // bottom - the oldest rows' image and voice parses and decodes, all thrown away at once.
    val firstWindowLatch = remember(contactId) { BooleanArray(1) }
    if (!firstWindowLatch[0] && messages.isNotEmpty()) firstWindowLatch[0] = true
    val firstWindowIn = firstWindowLatch[0]
    val scrollState = remember(contactId, firstWindowIn) {
        androidx.compose.foundation.lazy.LazyListState(firstVisibleItemIndex = if (firstWindowIn) messages.lastIndex else 0)
    }
    val coroutineScope = rememberCoroutineScope()
    val haptic = com.kachat.app.util.rememberHaptics()
    // The header bell (iOS 8cb4c88e `isChatSilenced`): the contact's notification override is
    // Off. Flipped at once on a tap, and taken from the stored contact again whenever it changes.
    val storedChatSilenced = com.kachat.app.models.ContactNotificationMode
        .fromName(conversation?.contact?.notificationOverride) == com.kachat.app.models.ContactNotificationMode.OFF
    var chatSilenced by remember(contactId, storedChatSilenced) { mutableStateOf(storedChatSilenced) }
    val bellContext = LocalContext.current

    Scaffold(
        modifier = Modifier.imePadding(),
        containerColor = LocalAppColors.current.background,
        topBar = {
            // The header and the bar occupy the SAME row: the Box takes the taller child's
            // height, so the back button and the connection dot sit at the top of it and the
            // avatar rides level with them. The bar's own title slot has a fixed height and
            // would clip an avatar this size, which is what it was doing before.
            val headerTapBand = remember { ChatHeaderTapBandState() }
            // iOS: the messages scroll on up behind the bar - a fade, not an opaque band (as the
            // public room's and the group's).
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
                    // Avatar and name open User Info - and so does the 24dp either side of them;
                    // the space further out jumps to the very first message (iOS 1d5a555). The
                    // back button, the connection dot and the card keep their own taps. No
                    // ripple: this is the bar's empty space, not a button drawn on it.
                    .chatHeaderTapBand(
                        headerTapBand,
                        onChip = { navController.navigate("chat_info/$contactId") },
                        onBand = {
                            // Not while the list is moving: tapping the screen to arrest a fling
                            // is an ordinary reflex, not "take me to the beginning" (iOS). Every
                            // remaining page is pulled in FIRST - scrolling first would land on
                            // whatever the oldest LOADED row happened to be, not message one.
                            if (!scrollState.isScrollInProgress) {
                                coroutineScope.launch {
                                    chatViewModel.loadAllOlderMessages(contactId)
                                    scrollState.scrollToItem(0)
                                }
                            }
                        },
                    )
            ) {
            // iOS 26's bar: Back on a 44pt glass disc leading, the trailing items on one piece of
            // glass - the chess shortcut, or Cancel/Delete while selecting.
            ChatNavBar(onBack = { navController.popBackStack() }, showsBack = activeReply == null, typing = composerHasFocus) {
                if (activeReply != null) {
                    // in the bell's place while a reply is written (iOS 0cfb9cd4)
                    com.kachat.app.ui.components.ReplyCloseButton(closeReply)
                } else if (isSelectingMessages) {
                    ToolbarGlassGroup {
                        ToolbarTextButton(stringResource(R.string.cancel), onClick = {
                            isSelectingMessages = false
                            selectedMessageIds = emptySet()
                        })
                        Box(Modifier.alpha(if (selectedMessageIds.isNotEmpty()) 1f else 0.4f)) {
                            ToolbarIconButton(
                                com.kachat.app.ui.theme.IosSymbols.Trash,
                                stringResource(R.string.delete),
                                onClick = { if (selectedMessageIds.isNotEmpty()) showDeleteMessagesConfirmation = true },
                                tint = LocalAppColors.current.danger,
                            )
                        }
                    }
                } else {
                    // Entry point into select mode is a message's long-press "Select" menu
                    // item, not a toolbar button.
                    // The connection dot is gone from inside a 1:1 chat (the chat list and
                    // group chats still have it). Calls left the app (iOS 7c5c22e3). This chat's
                    // bell (iOS 8cb4c88e, owner 2026-11-24): Silence or Unsilence it, the same
                    // switch as the Chats list's swipe (the contact's override at Off) - then a
                    // game in progress, on the same glass.
                    ToolbarGlassGroup {
                        ToolbarIconButton(
                            if (chatSilenced) Icons.Outlined.NotificationsOff else Icons.Filled.Notifications,
                            if (chatSilenced) stringResource(R.string.kpui_notifications_off) else stringResource(R.string.kpui_notifications_on),
                            iconSize = 27.dp,
                            onClick = {
                                val silence = !chatSilenced
                                chatSilenced = silence
                                chatViewModel.updateContactNotificationOverride(
                                    contactId,
                                    if (silence) com.kachat.app.models.ContactNotificationMode.OFF else null,
                                )
                                haptic(com.kachat.app.util.IosHaptic.SELECTION)
                                IosToasts.show(
                                    bellContext.getString(if (silence) R.string.bells_chat_silenced else R.string.bells_notifications_on)
                                )
                            },
                        )
                        if (activeChessGame != null) {
                            // iOS: a 22pt circle of secondary at 15% holding Arcade's chess icon (345a03c3).
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .clickable { navController.navigate("chess_game/$contactId/${activeChessGame.gameId}") },
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .background(LocalAppColors.current.textSecondary.copy(alpha = 0.15f), CircleShape),
                                ) {
                                    Icon(
                                        com.kachat.app.ui.screens.chess.chessTabIconPainter(),
                                        stringResource(R.string.play_chess),
                                        tint = KaspaTeal,
                                        modifier = com.kachat.app.ui.screens.chess.chessTabIconModifier(14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            ChatHeaderCard(
                imageUrl = conversation?.contact?.knsAvatarUrl,
                fallbackText = conversation?.contact?.avatarFallbackText ?: contactId.takeLast(8),
                name = conversation?.contact?.displayName
                    ?: com.kachat.app.models.addressDisplayName(contactId),
                address = contactId,
                quantumSafe = chatIsQuantumSafe,
                onClick = { navController.navigate("chat_info/$contactId") },
                // statusBarsPadding, because the app bar applies its own inset and this card does
                // not sit inside it - without this the avatar drew up into the status bar and
                // behind the camera cutout. Every Android device reports its own cutout height
                // through this inset, so it is right on all of them rather than tuned to one.
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .chatHeaderChip(headerTapBand)
                    .statusBarsPadding(),
            )
            }
            // Nothing on the Chatting Address (owner, 2026-12-05): a slim banner under the header,
            // never a card over the chat; it stays while its Buy flow is open (iOS 4b37172c)
            androidx.compose.animation.AnimatedVisibility(
                visible = !isMessageRequest &&
                    (fundingGate.active || com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence.isOpen),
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
            if (isMessageRequest) {
                // Someone wrote first: read it all, then Accept or Reject.
                MessageRequestBar(
                    onAccept = {
                        chatViewModel.acceptChat(contactId)
                        // Opened from Message Requests: accepted, it's an ordinary chat, so Requests closes and the chat
                        // opens in Chats, as any other does (iOS b5b43d9f `requestAccepted`).
                        if (navController.previousBackStackEntry?.destination?.route == "message_requests") {
                            navController.popBackStack("message_requests", inclusive = true)
                            navController.navigate("chat/$contactId")
                        }
                    },
                    onReject = { showRejectRequestConfirm = true },
                )
            } else {
            // The mic/send row clears the system nav bar (gesture pill or 3-button bar, whose
            // height varies a lot across devices) through the dock inset when the keyboard is
            // closed; imePadding() on the Scaffold above handles the keyboard-open case.
            // Zero-balance funding gate: the whole composer (text field, camera, "+" menu, send,
            // mic, payment entry) dims and stops responding until the chatting address is funded
            // — see Modifier.zeroBalanceComposerGate in ZeroBalanceFundingUi.kt.
            // iOS: the zero-balance card sits in the bottom inset right above the composer
            // (padded 16 either side, 4 below) - never over the thread - and stays usable while
            // only the composer under it dims. The composer is padded 16 by 8, 2 more below.
            // With the dock showing it rests just above the dock (LocalDockInset, which already
            // holds the system bar under the dock) and the messages run on under the dock; with
            // the keyboard up the dock is behind it, the inset is 0 and nothing changes here.
            // One fixed modifier chain: no navigationBarsPadding() comes or goes when the chat
            // zeroes the dock inset for the keyboard. That swap froze the public room (an endless
            // consumed-insets loop - an ANR seen while typing). The navigation bar needs nothing
            // of its own: with the keyboard down the dock inset already holds it, and with the
            // keyboard up the Scaffold's imePadding() covers it.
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
            ) {
            // the funding card over the composer is the slim banner under the header now (iOS 4b37172c)
            // a payment from a spending address, or kUSDT, can wait here with nothing on the Chatting Address: the
            // composer stays usable (iOS 7d3fc478, audit 2026-12-08 M7)
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp).zeroBalanceComposerGate(fundingGate.active && !paymentStaged && stagedTokenHere == null)) {
                // Above everything else in the composer stack (including payment mode's fee /
                // available pills) so it never collides with them, and visible the instant the
                // chat opens rather than only once the user starts typing.
                // Never for a chat with yourself: a handshake is a request to open an
                // encrypted conversation WITH SOMEONE, and there is nobody on the other side of
                // your own chatting address to accept it. Reachable after importing the same
                // wallet on a second device, where your own address is among the contacts.
                // Only where first contact still needs a handshake: an indexer without inbox
                // lookups, and never in a Private chat (which deliberately has no first-contact
                // signal at all) - iOS f7ca401.
                if (!inboxSupported && !isPrivateChat && ChatViewModel.shouldShowUnnotifiedWarning(messages) && contactId != myAddress) {
                    // Same guard the composer menu's "Send Handshake" row uses — once the
                    // handshake is complete there's nothing left to ping, so the action drops
                    // away while the banner itself stays until the chat is actually reciprocated.
                    val canSendHandshake = conversation?.contact?.handshakeComplete != true
                    val handshakeAwaitingReply = ChatViewModel.hasUnansweredOutgoingHandshake(messages)
                    UnnotifiedMessageBanner(
                        onSendHandshake = if (canSendHandshake && !handshakeAwaitingReply) {
                            ({ chatViewModel.sendHandshake(contactId) })
                        } else null,
                        isSendingHandshake = contactId in handshakeSendInFlight,
                        // The request is out and unanswered: say so rather than offering a second
                        // 0.2 KAS send that the unchanged banner makes look necessary.
                        awaitingReply = canSendHandshake && handshakeAwaitingReply
                    )
                }
                // A Private chat that hasn't heard back yet: why the other person isn't notified.
                if (isPrivateChat && contactId != myAddress && messages.none { it.direction == "received" }) {
                    PrivateChatNotice(
                        displayName = conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId)
                    )
                }
                // The payment entry that used to replace this composer is the Send KAS sheet now
                // (iOS 8d208b2) - see SendKasSheet at the end of this screen.
                if (pendingPhotoUri != null) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // A photo's fee always shows, whatever the setting (owner, 2026-12-08, iOS 7d3fc478): on chain,
                        // its quality and fee pills, each a tap to change.
                        if (photoGoesOnChain) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                            ) {
                                PhotoQualityPill(pendingPhotoTier) {
                                    chatViewModel.preparePhotoTiers()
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
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 40.dp)
                                // iOS pendingPhotoRow / the audio row: glassBackground(cornerRadius: 20)
                                .iosGlass(cornerRadius = 20.dp)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(onClick = { chatViewModel.cancelPendingPhoto() }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cancel_photo), tint = LocalAppColors.current.danger)
                            }
                            PendingMediaThumbnail(pendingPhotoUri, isGif = pendingPhotoIsGif)
                            PendingMediaLabel()
                            PendingMediaSendButton(size = 32.dp) {
                                // At the quality and speed its pills show; none yet, asked now (iOS 7d3fc478)
                                val tier = pendingPhotoTier
                                if (tier != null) {
                                    sendPhotoAt(tier)
                                } else {
                                    chatViewModel.preparePhotoTiers()
                                    sendAfterQuality = true
                                    showPhotoQualitySheet = true
                                }
                            }
                        }
                    }
                } else if (voiceRecordingState.isActive) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // So does a voice message on chain: the sum over the parts it goes as
                        // (iOS 7c5c22e3). Always shown, at its speed; ready, a tap
                        // opens the Network Fee panel (owner, 2026-12-08, iOS 7d3fc478).
                        val voiceFee = panelFeeSompi
                        if (voiceFee != null) {
                            ComposerFeePill(
                                feeSompi = voiceFee,
                                estimating = false,
                                onTap = { openFeeEditor(it) },
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                                adjustable = voiceRecordingState.status == ChatViewModel.VoiceRecordingStatus.READY,
                            )
                        }
                        VoiceNoteComposerRow(
                            state = voiceRecordingState,
                            onTrash = { chatViewModel.cancelVoiceRecording() },
                            onStop = { chatViewModel.stopVoiceRecording() },
                            onTogglePreview = { chatViewModel.toggleVoicePreview() },
                            onSend = {
                                feeSpeeds.close()
                                // the speed picked in the fee panel, taken now
                                chatViewModel.sendRecordedVoice(contactId, feeSpeeds.takeVoiceScale())
                            },
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        // Editing and replying are mutually exclusive - the banner above the
                        // composer says which one is in progress (iOS ChatDetailView.inputBar).
                        editingMessage?.let { editing ->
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
                                    // What the user sees (and is editing) is the message's newest
                                    // text, not the row as it was originally sent.
                                    val editingPreview = remember(editing, editsByTxId[editing.id]) {
                                        val current = editsByTxId[editing.id]?.text
                                            ?: com.kachat.app.util.MessageEdit.unwrappedText(editing.plaintextBody)
                                        current
                                    }
                                    Text(
                                        editingPreview,
                                        color = LocalAppColors.current.textSecondary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        chatViewModel.cancelEditing()
                                        chatViewModel.setMessageText("")
                                        chatViewModel.bringBackTextBeforeEdit(contactId)
                                    },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel_editing), tint = LocalAppColors.current.textSecondary)
                                }
                            }
                        }
                        composerPaymentRequest?.let { request ->
                            ComposerPaymentRequestPreview(
                                request = request,
                                onRemove = {
                                    // The X takes the link out of the message.
                                    val text = messageTextState.value
                                    KaChatLink.findFirst(text)?.let { match ->
                                        chatViewModel.setMessageText(text.replace(match.raw, "").trim())
                                    }
                                },
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                        }
                        if (stagedTokenHere != null) {
                            // the staged kUSDT's own fee, worked out when it was built (iOS 7d3fc478 `stagedTokenFeePill`)
                            ComposerFeePill(
                                feeSompi = stagedTokenHere.prepared.fee,
                                estimating = false,
                                onTap = {},
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                                adjustable = false,
                            )
                        } else if (paymentStaged) {
                            // the staged payment's fee at its speed: tap for its speeds and Edit (iOS 7d3fc478
                            // `stagedPaymentFeePill`); never the message's
                            ComposerFeePill(
                                feeSompi = estimatedFee?.let { stagedPaymentBuiltFee },
                                estimating = stagedPaymentFeeError == null && (estimatedFee == null || stagedPaymentBuiltFee == null),
                                // red when it can't be worked out, and a tap still opens its speeds (iOS `stagedPaymentFeePill`)
                                isError = stagedPaymentFeeError != null,
                                tappableWithoutFee = true,
                                onTap = {
                                    if (!paymentSending) {
                                        chatFocusManager.clearFocus()
                                        paymentSheetFeeOptions = true
                                        showPaymentSheet = true
                                    }
                                },
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                            )
                        } else if (showFeeEstimate && !messageTextIsEmpty && (estimatedFee != null || isEstimatingFee)) {
                            // iOS feeBubble: the fee, or - while a re-price waits for its pause - the shimmering
                            // placeholder (TypingFeeGate).
                            ComposerFeePill(
                                // at the text's speed (iOS 7d3fc478)
                                feeSompi = panelFeeSompi,
                                estimating = isEstimatingFee,
                                onTap = { openFeeEditor(it) },
                                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
                            )
                        }
                        // What's staged waits INSIDE the message bubble, over its memo, as a card (iOS 7d3fc478
                        // `inputField`, owner 2026-12-08): drawn by the field's decoration below, so the list never shows
                        // through it.
                        val stagedCardsInBubble: (@Composable () -> Unit)? = if (paymentStaged || stagedTokenHere != null) {
                            {
                            // What's staged waits over the text as a card (iOS 7d3fc478, owner 2026-12-08)
                            if (paymentStaged) {
                                val stagedAmountSompi = KaspaUnit.sompiFromUserText(paymentAmount) ?: 0L
                                val stagedCoinsLeftBehind by chatViewModel.paymentCoinsLeftBehind.collectAsState()
                                val payeeName = conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId)
                                // what the Review said before sending (iOS audit 2026-12-08 M8)
                                val notes = buildList {
                                    if (paymentFrom != SendSource.Chatting) {
                                        if (fundingGate.active) {
                                            add(stringResource(R.string.payment_notice_chatting_empty, payeeName) to true)
                                        } else {
                                            remember(stagedAmountSompi, paymentNote, paymentFrom, contactId) {
                                                chatViewModel.paymentNoticeFeeSompi(contactId, stagedAmountSompi, paymentNote)
                                            }?.let { noticeFee ->
                                                add(KaspaUnit.label(stringResource(R.string.payment_notice_fee_from_chatting_address, KaspaUnit.plain(noticeFee), payeeName)) to false)
                                            }
                                        }
                                    }
                                    if (stagedCoinsLeftBehind > 0) add(stringResource(R.string.coldq_coins_left_behind, stagedCoinsLeftBehind) to true)
                                    if (stagedAmountSompi in 1L..10_000_000L) add(KaspaUnit.label(stringResource(R.string.payment_dust_warning)) to true)
                                }
                                // a quantum source's coins are never picked: no UTXO Selection from its card (iOS audit 2026-12-08-2 L12)
                                val canPickCoins = paymentFrom.spendingIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } != true
                                StagedPaymentCard(
                                    amountSompi = stagedAmountSompi,
                                    sourceTitle = sendSourceTitle(paymentFrom),
                                    coinsPicked = paymentManualUtxos != null,
                                    isSending = paymentSending,
                                    notes = notes,
                                    onPickCoins = if (canPickCoins) ({
                                        chatFocusManager.clearFocus()
                                        showPaymentCoinControl = true
                                    }) else null,
                                    onCancel = cancelStagedPayment,
                                )
                            }
                            stagedTokenHere?.let { staged ->
                                StagedTokenCard(
                                    staged = staged,
                                    recipientName = conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId),
                                    isSending = isSendingToken,
                                    tokenViewModel = chatTokenViewModel,
                                    onCancel = { chatViewModel.clearStagedToken(staged.prepared.txid) },
                                )
                            }

                            }
                        } else null

                        // iOS inputBar: the field and the 44pt "+" / send side by side,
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
                            // With its cursor, so the emoji button inserts where the cursor is (iOS
                            // TextInsertionRequest). Text set from elsewhere (a draft, an edit,
                            // sending) lands here; compared with the flow itself, as this State
                            // lags what was just typed by a frame.
                            var composerField by remember {
                                mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(composerText, androidx.compose.ui.text.TextRange(composerText.length)))
                            }
                            val latestComposerText = chatViewModel.messageText.value
                            if (composerField.text != latestComposerText) {
                                composerField = androidx.compose.ui.text.input.TextFieldValue(latestComposerText, androidx.compose.ui.text.TextRange(latestComposerText.length))
                            }
                            androidx.compose.foundation.text.BasicTextField(
                                value = composerField,
                                onValueChange = { next ->
                                    // Only the cursor moved.
                                    if (next.text == composerField.text) {
                                        composerField = next
                                        return@BasicTextField
                                    }
                                    // Someone's payment request pasted in opens Send Kaspa instead
                                    // of landing in the message (iOS c6851d6).
                                    if (!PaymentRequestPaste.interceptInsert(composerField.text, next.text)) {
                                        composerField = next
                                        chatViewModel.setMessageText(next.text, fromTyping = true)
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(replyField)
                                    .onFocusChanged { composerHasFocus.value = it.isFocused }
                                    .backKeyPassesKeyboard(chatBackDispatcher)
                                    .chatComposerFieldModifier(),
                                textStyle = chatComposerTextStyle(),
                                // a message starts with a capital, as the phone's keyboard does elsewhere (owner 2026-12-08)
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                                // The input bubble is the text field only: the camera, mic and
                                // Kaspa logo moved into the "+" panel (iOS 8b13460).
                                maxLines = 4,
                                decorationBox = { inner ->
                                    ChatComposerFieldDecoration(
                                        showPlaceholder = composerField.text.isEmpty(),
                                        placeholder = if (activeReply != null) stringResource(R.string.s561_reply) else null,
                                        top = stagedCardsInBubble,
                                        trailing = {
                                            ComposerEmojiButton { emoji ->
                                                val field = composerField
                                                val start = field.selection.min
                                                val text = field.text.replaceRange(start, field.selection.max, emoji)
                                                composerField = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(start + emoji.length))
                                                chatViewModel.setMessageText(text, fromTyping = true)
                                            }
                                        },
                                        text = composerField.text,
                                        innerTextField = inner,
                                    )
                                },
                            )
                            }

                            // with a payment or kUSDT staged it's Send, never the + (iOS 7d3fc478)
                            if (messageTextIsEmpty && !paymentStaged && stagedTokenHere == null) {
                                // The same size as the group chat's + (iOS 2332d30) - the input bubble no
                                // longer carries the camera, mic and Kaspa logo, so it has the width to
                                // spare. Tap it, or hold it and slide to a choice (iOS 1de489f0).
                                // the + opening looks the dollar balances up (iOS b4ca4a7b, audit 2026-12-05-2 M10)
                                val lookUpDollarBalances = com.kachat.app.ui.screens.tokens.rememberDollarBalanceLookup()
                                ChatComposerPlusButton(
                                    menu = plusPanel,
                                    onOpen = {
                                        chatFocusManager.clearFocus()
                                        if (!isBotChat) {
                                            if (!com.kachat.app.services.ChatOnly.isOn) lookUpDollarBalances()
                                            // the Kaspa row's figure, read at most every 30 s (iOS 7d3fc478 `lookUpKaspaTotal`,
                                            // audit 2026-12-08 L17)
                                            if (walletViewModel.claimPlusPanelKaspaRead()) {
                                                walletViewModel.refreshBalance()
                                                if (!com.kachat.app.services.ChatOnly.isOn) walletViewModel.refreshSpendingAddress()
                                            }
                                        }
                                    },
                                    items = buildList<com.kachat.app.ui.components.FloatingActionItem> {
                                        fun add(title: String, hint: String, icon: ImageVector, image: Int? = null, action: () -> Unit) {
                                            add(com.kachat.app.ui.components.FloatingActionItem(title, icon, hint, image = image, action = action))
                                        }
                                        // Pay first: the Kaspa logo left the input bubble, so this is the way into
                                        // a payment (iOS 8b13460) - it opens the Send KAS sheet (8d208b2). A bot only
                                        // takes text and Kaspa: Send Kaspa alone. Anyone else's "Send" asks next, in the
                                        // panel, Kaspa or a Kaspa Gift, as Wallet's Send does (iOS 52d9b709).
                                        if (isBotChat) {
                                            add(
                                                stringResource(R.string.chats_send_kaspa), stringResource(R.string.composer_pay_subtitle),
                                                Icons.Outlined.MonetizationOn, image = R.drawable.ic_kaspa_logo,
                                            ) {
                                                // Send KAS's panel takes the Network Fee panel's place (iOS: one panel)
                                                feeSpeeds.close()
                                                openPaymentSheet()
                                            }
                                        } else {
                                            add(
                                                com.kachat.app.ui.components.FloatingActionItem(
                                                    stringResource(R.string.send),
                                                    Icons.Outlined.MonetizationOn,
                                                    // One Send: Kaspa, kUSDT or a Kaspa Gift, picked next (iOS 7d3fc478, owner
                                                    // 2026-12-08: Send Dollars folded in)
                                                    stringResource(R.string.a7dchat_send_kaspa_kusdt_or_gift),
                                                    image = R.drawable.ic_kaspa_logo,
                                                    // the Kaspa and kUSDT logos together (iOS 7d3fc478 `showsAssetLogos`)
                                                    // a chat-only account sends Kaspa alone (iOS 5.7)
                                                    leading = if (com.kachat.app.services.ChatOnly.isOn) null else ({ com.kachat.app.ui.screens.tokens.KaspaAndKusdtLogos() }),
                                                    next = listOf(
                                                        com.kachat.app.ui.components.FloatingActionItem(
                                                            stringResource(R.string.kaspa),
                                                            Icons.Outlined.MonetizationOn,
                                                            // under it, the account's whole Kaspa (Chatting Address and every
                                                            // spending address), as kUSDT shows its total (iOS 7d3fc478
                                                            // `kaspaTotalText`, owner 2026-12-08)
                                                            plusPanelKaspaTotal?.let { KaspaUnit.groupedAmount(it) } ?: "--",
                                                            startsGroup = true,
                                                            image = R.drawable.ic_kaspa_logo,
                                                            showsHint = true,
                                                        ) {
                                                            // its steps in the panel under the composer, in the Network Fee
                                                            // panel's place (iOS 7d3fc478: one panel)
                                                            feeSpeeds.close()
                                                            openPaymentSheet()
                                                        },
                                                    ) + (if (com.kachat.app.services.ChatOnly.isOn) emptyList() else com.kachat.app.ui.screens.tokens.dollarTokenItems(onPick = { token ->
                                                        // its steps in the panel, then a card in the composer (iOS 7d3fc478
                                                        // `openTokenPanel`): never while kUSDT is going out here
                                                        feeSpeeds.close()
                                                        openTokenPanel(token)
                                                    })) + listOf(
                                                        com.kachat.app.ui.components.FloatingActionItem(
                                                            stringResource(R.string.linksbb_kaspa_gift),
                                                            com.kachat.app.ui.theme.IosSymbols.GiftFill,
                                                            stringResource(R.string.covuibb_gift_kaspa_note),
                                                            showsHint = true,
                                                        ) {
                                                            // its steps in the panel; a staged payment gives way, its memo back as
                                                            // text (iOS 7d3fc478 `openGiftSheet`, audit 2026-12-08-4 M6)
                                                            feeSpeeds.close()
                                                            openGiftPanel()
                                                        },
                                                    ),
                                                )
                                            )
                                        }
                                        if (!isBotChat) {
                                            // Send Dollars is under Send now (iOS 7d3fc478, owner 2026-12-08)
                                            // Camera, Photo and Voice Message go on chain (iOS fda98c49: K's own Nextcloud
                                            // left in 5.6, and with it the on chain or via Nextcloud step).
                                            add(stringResource(R.string.camera), stringResource(R.string.composer_camera_subtitle), Icons.Outlined.PhotoCamera) {
                                                startCameraCapture()
                                            }
                                            add(stringResource(R.string.photo), stringResource(R.string.composer_photo_subtitle), Icons.Outlined.Image) {
                                                photoPickerLauncher.launch("image/*")
                                            }
                                            // Always on chain: a GIF from your library, made to fit the quality you pick
                                            // (iOS d7c56280).
                                            add(stringResource(R.string.gif), stringResource(R.string.composer_gif_subtitle), com.kachat.app.ui.theme.IosSymbols.PlayRectangleOnRectangle) {
                                                gifPickerLauncher.launch(com.kachat.app.util.PickAnimatedImage.request())
                                            }
                                            add(stringResource(R.string.composer_voice_message), stringResource(R.string.composer_voice_subtitle), Icons.Outlined.Mic) {
                                                startVoiceRecordingIfPermitted()
                                            }
                                            // Its time controls take the rows' place (iOS 345a03c3, owner 2026-12-03; a
                                            // half sheet before).
                                            add(
                                                com.kachat.app.ui.components.FloatingActionItem(
                                                    stringResource(R.string.play_chess),
                                                    Icons.Default.Apps,
                                                    stringResource(R.string.invite_this_contact_to_a_game_on_chain),
                                                    isChess = true,
                                                    next = chessTimeControlItems { minutes, increment ->
                                                        chatViewModel.startChessGame(contactId, tcMinutes = minutes, tcIncSeconds = increment)
                                                    },
                                                    nextNote = stringResource(R.string.timed_games_count_down_only_while_board_open),
                                                )
                                            )
                                            // Only where first contact still needs one: an indexer without inbox lookups
                                            // (iOS f7ca401). Always offered there but in a chat with yourself; once one is
                                            // out it says so, so a second tap reads as a deliberate re-send.
                                            if (contactId != myAddress && !inboxSupported) {
                                                add(
                                                    stringResource(
                                                        if (ChatViewModel.hasUnansweredOutgoingHandshake(messages)) R.string.handshake_sent_send_again
                                                        else R.string.send_handshake
                                                    ),
                                                    stringResource(R.string.asks_to_open_an_encrypted_conversation),
                                                    Icons.Default.BackHand,
                                                ) { chatViewModel.sendHandshake(contactId) }
                                            }
                                        }
                                    },
                                )
                            } else {
                                IconButton(
                                    // an edit, or the text at its speed (sendComposerText, iOS 7d3fc478); with kUSDT or a
                                    // payment staged, that goes (iOS 7d3fc478 `sendStagedToken` / `sendStagedPayment`)
                                    onClick = {
                                        val staged = stagedTokenHere
                                        when {
                                            staged != null -> if (!isSendingToken && com.kachat.app.util.ChatStaging.paysChat(staged.prepared, contactId)) {
                                                isSendingToken = true
                                                chatFocusManager.clearFocus()
                                                coroutineScope.launch {
                                                    // goes to its end even if the chat closes meanwhile
                                                    val result = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                                                        sendStagedToken(
                                                            staged = staged,
                                                            chat = contactId,
                                                            tokenViewModel = chatTokenViewModel,
                                                            chatViewModel = chatViewModel,
                                                            changedMessage = micContext.getString(R.string.a7dchat_send_changed_waited),
                                                            notConfirmedMessage = micContext.getString(R.string.a7dchat_not_confirmed_tap_send),
                                                            failedMessage = micContext.getString(R.string.kusdt_build_failed),
                                                        )
                                                    }
                                                    isSendingToken = false
                                                    when (result) {
                                                        is StagedTokenResult.Sent -> {
                                                            haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                                                            // anything typed beside it goes now, as a message: never a staged
                                                            // payment's memo, nor into an edit (iOS audit 2026-12-08-5 M5)
                                                            if (chatOnScreen.get() && !paymentStaged && editingMessage == null &&
                                                                chatViewModel.messageText.value.isNotBlank()
                                                            ) sendComposerText()
                                                        }
                                                        is StagedTokenResult.NotSent -> {
                                                            haptic(com.kachat.app.util.IosHaptic.ERROR)
                                                            IosToasts.error(result.message)
                                                        }
                                                    }
                                                }
                                            }
                                            paymentStaged -> sendStagedPaymentRef[0]?.invoke()
                                            else -> sendComposerText()
                                        }
                                    },
                                    enabled = !(stagedTokenHere != null && isSendingToken) && !(paymentStaged && paymentSending),
                                    // iOS sendButton: arrow.up.circle.fill at title size in the
                                    // accent colour, on a 44 x 44 glassBackground(cornerRadius: 14).
                                    modifier = Modifier
                                        .size(44.dp)
                                        .iosGlass(cornerRadius = 14.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowCircleUp,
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
                            chatViewModel.setFeeRateOverride(typedRate, typedRate?.let { com.kachat.app.util.ConversationOwnership.contact(contactId) })
                        }
                    },
                    onDone = { feeSpeeds.close() },
                )
            }
            // + > Send > Kaspa, kUSDT and Kaspa Gift where the keyboard would be, not a full-screen sheet (owner, 2026-12-08,
            // iOS 7d3fc478 / 7612c310): the slim steps in a panel a little over the keyboard's height, the messages in view
            // above. Send KAS's steps are the payment's block's (paymentStepsSlot); a Message Requests chat keeps its sheet.
            ChatSendPanel(visible = showPaymentSheet && !paymentInFullSheet) {
                key(paymentPanelOpenings) { paymentStepsSlot.value?.invoke(true) }
            }
            // kUSDT (iOS `tokenSendPanel`): Review builds the transfer and it waits in the composer as a card; the Send arrow
            // sends it (the bubble here and the notice that puts it in their chat too come from TokenViewModel.send). Who it
            // goes to is this chat, fixed as it opens (iOS audit 2026-12-08-2 M6).
            val panelToken = dollarSendToken
            // the token it showed, while it slides away
            var lastPanelToken by remember { mutableStateOf(panelToken) }
            if (panelToken != null) SideEffect { lastPanelToken = panelToken }
            ChatSendPanel(visible = panelToken != null) {
                val token = panelToken ?: lastPanelToken
                if (token != null) key(contactId, token.id) {
                    BackHandler { dollarSendToken = null }
                    val stageChat = contactId
                    com.kachat.app.ui.screens.tokens.TokenSendScreen(
                        token = token,
                        chatStage = stageChat,
                        name = conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId),
                        onStage = stageToken@{ prepared ->
                            // only from a panel still open: a build that finished after Cancel stages nothing (iOS 7612c310
                            // `tokenPanelID`, audit 2026-12-08-5 L3); only for this chat, paying its person, never over kUSDT
                            // going out (iOS audit 2026-12-08-4 M8)
                            if (dollarSendToken == null) return@stageToken
                            if (!isSendingToken && com.kachat.app.util.ChatStaging.paysChat(prepared, stageChat)) {
                                // never over this chat's card whose answer was lost: Send resends that one first (iOS 7612c310,
                                // audit 2026-12-08-6 L2)
                                if (com.kachat.app.util.ChatStaging.here(chatViewModel.stagedTokens.value, stageChat)?.outcomeUnknown == true) {
                                    IosToasts.error(stagedTokenNotConfirmed)
                                    return@stageToken
                                }
                                // one card at a time: a staged Kaspa payment gives way, its memo back as text
                                if (paymentStaged && !paymentSending) cancelStagedPayment()
                                chatViewModel.endEditForPayment(stageChat)
                                chatViewModel.stageToken(com.kachat.app.util.StagedTokenSend(chat = stageChat.lowercase(), token = token, prepared = prepared))
                            }
                        },
                        onDismiss = { dollarSendToken = null },
                        inPanel = true,
                    )
                }
            }
            // Kaspa Gift (iOS `giftPanel`, `WithdrawKaspaView(inlineChat: true)`): once it went, its link goes into this
            // chat's message field (this chat's draft when another shows by then, audit 2026-12-08-4 H2); a gift still going
            // out keeps its panel (giftGuard).
            ChatSendPanel(visible = showGiftSheet && !isMessageRequest) {
                val from = myAddress
                if (from != null) key(contactId) {
                    SpendingAddressSendFlow(
                        fromAddress = from,
                        balanceSompi = chattingBalanceSompi,
                        title = stringResource(R.string.linksbb_kaspa_gift),
                        viewModel = walletViewModel,
                        onDone = { showGiftSheet = false },
                        isGift = true,
                        onGiftLink = { url ->
                            // another chat on screen by then: said where the link went (iOS 7612c310, audit 2026-12-08-6 L5)
                            if (chatViewModel.placeGiftLink(contactId, url)) IosToasts.show(giftLinkInItsChat)
                        },
                        inlineChat = true,
                        giftGuard = giftGuard,
                    )
                }
            }
            }
            }
        }
    ) { padding ->
        var hasScrolledToInitialPosition by remember { mutableStateOf(false) }
        // The top pagination spinner is a list row of its own, so every index-addressed scroll
        // below has to account for it while it is showing.
        val showOlderSpinner = isLoadingOlderMessages && hasOlderMessages && hasScrolledToInitialPosition
        val olderSpinnerRows = if (showOlderSpinner) 1 else 0
        val liveOlderSpinnerRows by rememberUpdatedState(olderSpinnerRows)
        var highlightedMessageId by remember { mutableStateOf<String?>(null) }
        val liveMessages by rememberUpdatedState(messages)
        val jumpToReply: (String) -> Unit = { originalTargetId ->
            // A reply to a later part of a long voice note (another client shows the parts apart)
            // lands on the note's one bubble.
            val targetId = mediaPartGroups.anchorTxIdByTxId[originalTargetId] ?: originalTargetId
            coroutineScope.launch {
                // The original may sit in history that has not been paged in yet: page older
                // rows in until it is held, rather than making the reader scroll up to find it
                // by hand (iOS grows the window to the target).
                var index = liveMessages.indexOfFirst { it.id == targetId }
                if (index < 0 && chatViewModel.loadOlderMessagesUntil(contactId, targetId)) {
                    // Let the prepended pages land in the list before addressing it by index.
                    delay(150)
                    index = liveMessages.indexOfFirst { it.id == targetId }
                }
                if (index >= 0) {
                    val row = index + olderSpinnerRows
                    // Animating a scroll across rows the list has only just been handed lays
                    // every one of them out mid-flight, which on a long chat freezes the app for
                    // seconds. A target already on screen still glides; one the window had to
                    // grow to reach is landed on at once (iOS ae8ab44, and the same reason
                    // jumping to the start of a chat is not animated either).
                    val alreadyOnScreen = scrollState.layoutInfo.visibleItemsInfo.any { it.index == row }
                    if (alreadyOnScreen) scrollState.animateScrollToItem(row) else scrollState.scrollToItem(row)
                    highlightedMessageId = targetId
                    delay(1200)
                    if (highlightedMessageId == targetId) highlightedMessageId = null
                } else {
                    // Not on this device. The reply that was tapped names the original, so the
                    // repository can go and get it rather than just say no; the quote works once
                    // the fetch lands (iOS jumpToReplyOriginal).
                    // deleted here, or a gift request row: not fetched, "not available" (iOS 65001a63)
                    val reply = if (chatViewModel.isReplyTargetNotMissing(targetId)) null
                    else liveMessages.lastOrNull { com.kachat.app.util.MessageReply.parseOrNull(it.plaintextBody)?.replyToId == targetId }
                    if (reply != null) {
                        chatViewModel.recoverMissingReplyOriginal(contactId, targetId, reply.blockTimestamp)
                        IosToasts.error(micContext.getString(R.string.original_message_fetching))
                    } else {
                        IosToasts.error(micContext.getString(R.string.original_message_not_available))
                    }
                }
            }
        }

        // A message the Chats search found (iOS 0cfb9cd4 `goToFoundMessage`): once the chat has laid out, straight to
        // it, however old, highlighted - also when this chat is already open.
        val liveAnchorIds by rememberUpdatedState(mediaPartGroups.anchorTxIdByTxId)
        LaunchedEffect(contactId) {
            com.kachat.app.services.MessageJumpRoute.pending.collect { waiting ->
                if (waiting == null) return@collect
                val foundId = com.kachat.app.services.MessageJumpRoute.take { place ->
                    when (place) {
                        is com.kachat.app.services.MessagePlace.Chat -> place.address.equals(contactId, ignoreCase = true)
                        is com.kachat.app.services.MessagePlace.Bot -> place.address.equals(contactId, ignoreCase = true)
                        else -> false
                    }
                } ?: return@collect
                if (!com.kachat.app.services.MessageJumpRoute.wait(3_000) { hasScrolledToInitialPosition }) return@collect
                fun foundIndex(): Int = (liveAnchorIds[foundId] ?: foundId).let { id -> liveMessages.indexOfFirst { it.id == id } }
                if (foundIndex() < 0) {
                    val held = chatViewModel.loadOlderMessagesUntil(contactId, foundId)
                    // this screen's own list follows the store's a moment later
                    com.kachat.app.services.MessageJumpRoute.wait(if (held) 3_000 else 0) { foundIndex() >= 0 }
                    delay(150)
                }
                val index = foundIndex()
                if (index < 0) {
                    IosToasts.error(micContext.getString(R.string.original_message_not_available))
                    return@collect
                }
                val shownId = liveMessages[index].id
                scrollState.scrollToItem(index + liveOlderSpinnerRows)
                highlightedMessageId = shownId
                delay(1200)
                if (highlightedMessageId == shownId) highlightedMessageId = null
            }
        }

        // Load older history as the reader nears the top of what is loaded. LazyColumn keeps the
        // first visible row anchored by KEY when rows are inserted above it, so a prepended page
        // does not move what is being read. Only after the initial bottom scroll has happened:
        // the list composes at index 0 for a frame before that, which would otherwise page in
        // history nobody asked for on every open.
        LaunchedEffect(scrollState, contactId) {
            snapshotFlow { scrollState.firstVisibleItemIndex }
                .collect { firstVisible ->
                    if (hasScrolledToInitialPosition && firstVisible <= ChatViewModel.THREAD_OLDER_PREFETCH_ROWS) {
                        chatViewModel.loadOlderMessages(contactId)
                    }
                }
        }

        // Auto-scroll to bottom when new messages arrive. The very first population of the list
        // (opening the chat) jumps instantly instead of animating - the LazyColumn otherwise
        // renders at the top first, and animating from there visibly scrolls through the whole
        // history before settling at the bottom. After that, an arrival only auto-scrolls when
        // the reader is already at (or within a row of) the bottom, or when the newest message
        // is their own send. Scrolled up reading history, the viewport stays put - LazyColumn
        // keeps its own anchor when items are appended below the fold, and the scroll-to-latest
        // button is the way back down. (The 2s open-chat poll and the live mirror both land
        // here, so the old unconditional scroll yanked the viewport on every insert.)
        val userIsDraggingList by scrollState.interactionSource.collectIsDraggedAsState()
        // Message count as of the previous auto-scroll decision. "Was at bottom" is measured
        // against THIS count, not the new one - when the effect fires the just-inserted rows
        // haven't laid out yet, so the last visible index still refers to the pre-insert list,
        // and a multi-message catch-up batch would otherwise fail the gate for a reader who
        // was genuinely pinned to the end.
        var autoScrollBaselineCount by remember { mutableStateOf(0) }
        // The newest row's id as of the previous decision, so "a fresh own send" can be told
        // from "the same own send, with older history now loaded above it".
        var autoScrollNewestId by remember { mutableStateOf<String?>(null) }
        // What came while reading further up: on the button back down (iOS `newMessagesWhileScrolledUp`).
        var newWhileScrolledUp by remember(contactId) { mutableStateOf(0) }
        // Someone's message that just came grows in as the list rises to it (iOS fb6829bf `ChatArrivals`).
        val arrivals = remember(contactId) { com.kachat.app.ui.components.ChatArrivals() }
        arrivals.see(messages.takeLast(12).map { it.id to (it.direction != "sent") })
        val chatView = androidx.compose.ui.platform.LocalView.current
        val arrivalDensity = LocalDensity.current
        // when the list last went down to a message, as elapsedRealtime
        var lastFollowedAt by remember(contactId) { mutableLongStateOf(-10_000L) }
        LaunchedEffect(messages.size) {
            if (messages.isNotEmpty()) {
                if (!hasScrolledToInitialPosition) {
                    scrollState.scrollToItem(messages.size - 1 + olderSpinnerRows)
                    hasScrolledToInitialPosition = true
                } else if (messages.size > autoScrollBaselineCount) {
                    // Within 120 of the end of what was the newest message, or still on the way down to one that came a
                    // moment ago (iOS `shouldAutoScrollForArrival`): reading the top of a long newest one stays undisturbed.
                    val now = android.os.SystemClock.elapsedRealtime()
                    val wasAtBottom = com.kachat.app.ui.components.NewestMessage.followsArrival(
                        pastEnd = scrollState.layoutInfo.let { info ->
                            val row = info.visibleItemsInfo.firstOrNull { it.key == autoScrollNewestId }
                                ?: info.visibleItemsInfo.firstOrNull { it.index == autoScrollBaselineCount - 1 + olderSpinnerRows }
                            row?.let { it.offset + it.size - (info.viewportEndOffset - info.afterContentPadding) }
                        },
                        near = with(arrivalDensity) { 120.dp.roundToPx() },
                        sinceLastFollowMs = now - lastFollowedAt,
                    )
                    // Sent on THIS device, just now - not merely direction=="sent". Every
                    // optimistic local send (text, voice, photo, chess, payment) inserts its
                    // row under a synthetic provisional id before the broadcast returns, and
                    // that id is transient device-local state a mirror import can never carry
                    // (see MessageEntity.PROVISIONAL_ID_PREFIX). An own message mirrored in
                    // from another device arrives under its real txId, so it goes through the
                    // at-bottom gate like any other insert instead of yanking the viewport
                    // away from history.
                    val newest = messages.last()
                    // And it must actually be NEW: the list also grows when an older page is
                    // paged in ABOVE the reader, and a still-provisional own send sitting at
                    // the bottom must not turn that into a yank back down to it.
                    val sentFromThisDevice = newest.direction == "sent" &&
                        MessageEntity.isProvisionalId(newest.id) &&
                        newest.id != autoScrollNewestId
                    // Never fight an active finger drag - starting a programmatic animated
                    // scroll mid-drag both stutters and steals the gesture. Local sends are
                    // exempt: they come from the send button, not from a drag.
                    val lastRow = messages.size - 1 + olderSpinnerRows
                    if (sentFromThisDevice || (wasAtBottom && !userIsDraggingList)) lastFollowedAt = now
                    if (sentFromThisDevice) {
                        // its bubble flies in and the list goes with it; the plain scroll when it can't
                        // (iOS 7e0a520b `SendFlight.land`)
                        com.kachat.app.ui.components.SendFlight.land(scrollState) { scrollState.animateScrollToItem(lastRow) }
                    } else if (wasAtBottom && !userIsDraggingList) {
                        if (arrivals.hasNew) {
                            com.kachat.app.ui.components.SendFlight.arrive(scrollState, chatView) { scrollState.animateScrollToItem(lastRow) }
                        } else {
                            scrollState.animateScrollToItem(lastRow)
                        }
                    } else if (newest.id != autoScrollNewestId) {
                        newWhileScrolledUp += 1
                    }
                }
                autoScrollBaselineCount = messages.size
                autoScrollNewestId = messages.last().id
            }
        }
        // A row that keeps growing after it lands (long text, then its link preview, then the
        // image) keeps the chat pinned to its bottom (iOS aa26c35).
        KeepChatPinnedWhileRowsGrow(scrollState)

        // Also re-pin to the bottom when the keyboard's own inset animation finishes (not
        // just when messageText changes — the IME resize is system-driven and can complete
        // after Compose's own recomposition, so keying on messageText alone raced with it
        // and left the latest message hidden behind the keyboard without a real scroll-up).
        // Gated the same way as arrivals: only re-pin when already at (or within a row of)
        // the bottom - opening the keyboard while scrolled up reading history must not yank
        // the viewport down.
        val imeVisible = WindowInsets.isImeVisible
        // Whether the reader was at the bottom when the keyboard STARTED coming up. Decided once
        // and held for the whole animation: mid-animation the last row is already behind the
        // keyboard, so re-asking the question would answer "no" and abandon the pin.
        var pinToBottomForIme by remember { mutableStateOf(false) }
        // Keyed on messageTextIsEmpty, not the text: this is the message list's scope, and reading
        // the text here recomposed the whole list on every keystroke.
        LaunchedEffect(imeVisible, messageTextIsEmpty) {
            if (!imeVisible || messages.isEmpty()) {
                pinToBottomForIme = false
                return@LaunchedEffect
            }
            val lastVisible = scrollState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            pinToBottomForIme = lastVisible >= messages.lastIndex - 1
            if (pinToBottomForIme) scrollState.scrollToItem(messages.lastIndex + olderSpinnerRows)
        }
        // The IME inset animates over a few hundred milliseconds and the list shrinks with it, so
        // one scroll at the start is undone by the rest of the animation - the thread ends up
        // behind the keyboard having never "scrolled". This follows the inset the whole way down.
        val imeDensity = LocalDensity.current
        // Hoisted: WindowInsets.ime is a @Composable getter and cannot be read inside snapshotFlow.
        val imeInsets = WindowInsets.ime
        val liveMessageCount by rememberUpdatedState(messages.size)
        LaunchedEffect(scrollState) {
            snapshotFlow { imeInsets.getBottom(imeDensity) }
                .collect {
                    if (pinToBottomForIme && liveMessageCount > 0) {
                        scrollState.scrollToItem(liveMessageCount - 1 + liveOlderSpinnerRows)
                    }
                }
        }

        val showScrollToBottom = com.kachat.app.ui.components.newestIsOffScreen(scrollState, messages.lastIndex + olderSpinnerRows)
        LaunchedEffect(showScrollToBottom, newWhileScrolledUp) {
            if (!showScrollToBottom && newWhileScrolledUp > 0) {
                // one that came under a finger at the end: the button may be about to show
                delay(400)
                newWhileScrolledUp = 0
            }
        }

        // Computed here (not inside the LazyColumn content below) - LazyListScope's item-builder
        // lambda isn't a real @Composable context, so a bare remember() call in it fails to
        // compile. chessSourceMessages (only messages holding a chess type's bytes, iOS 01f71184
        // `PayloadSniff`) is the thread model's, see activeChessGame above.
        // Worked out once per change to the messages, not once per chess row (each row used to
        // summarize its whole game and re-parse every later message): each game's summary on the
        // first row that asks, and each game's newest move time, computed only when a chess row
        // is on screen.
        val chessSummaryByGame = remember(chessSourceMessages, myAddress) {
            HashMap<String, com.kachat.app.util.ChessGameSummary?>()
        }
        val chessLatestTimestampByGame = remember(chessSourceMessages) {
            lazy {
                val latest = HashMap<String, Long>()
                for (m in chessSourceMessages) {
                    val gameId = com.kachat.app.util.ChessMessage.parseOrNull(
                        MessageReply.parseOrNull(m.plaintextBody)?.text ?: m.plaintextBody
                    )?.gameId ?: continue
                    val known = latest[gameId]
                    if (known == null || m.blockTimestamp > known) latest[gameId] = m.blockTimestamp
                }
                latest
            }
        }

        // A message's own row, without its day: the list's, and the one reply mode shows over the blurred list (iOS
        // 0cfb9cd4 `messageRow`).
        val messageRow: @Composable (MessageEntity) -> Unit = { msg ->
                        // An edited message reads with its newest text; the row itself is untouched.
                        val editForRow = editsByTxId[msg.id]
                        @Suppress("NAME_SHADOWING")
                        // a failed edit says Failed on the message as it still reads, and Retry sends the edit again (iOS
                        // 5.7, audit 2026-12-31 M1)
                        val failedEdit = outgoingEdits.failed[msg.id]
                        val editStatus = com.kachat.app.services.OutgoingEdits.rowStatus(editForRow, failedEdit)
                        val msg = remember(msg, editForRow, editStatus) {
                            if (editForRow == null && editStatus == null) msg
                            else msg.copy(
                                plaintextBody = editForRow?.let { com.kachat.app.util.MessageEdit.apply(it.text, msg.plaintextBody) }
                                    ?: msg.plaintextBody,
                                deliveryStatus = editStatus ?: msg.deliveryStatus,
                            )
                        }
                        val chessEnvelopeForRow = remember(msg.plaintextBody) {
                            com.kachat.app.util.ChessMessage.parseOrNull(
                                MessageReply.parseOrNull(msg.plaintextBody)?.text ?: msg.plaintextBody
                            )
                        }
                        val chessSummaryForRow = remember(chessEnvelopeForRow, chessSourceMessages, myAddress) {
                            val address = myAddress
                            if (chessEnvelopeForRow != null && address != null) {
                                chessSummaryByGame.getOrPut(chessEnvelopeForRow.gameId) {
                                    com.kachat.app.util.ChessGameEngine.summarize(chessEnvelopeForRow.gameId, chessSourceMessages, address, contactId)
                                }
                            } else {
                                null
                            }
                        }
                        // ChessGameEngine.isLatestChessMessage, from the per-game newest time above:
                        // no message of this game is newer than this one.
                        val isLatestChessForRow = remember(chessEnvelopeForRow, chessSourceMessages, msg.blockTimestamp) {
                            chessEnvelopeForRow != null &&
                                (chessLatestTimestampByGame.value[chessEnvelopeForRow.gameId]?.let { msg.blockTimestamp >= it } ?: true)
                        }
                        // The row standing for a whole long voice note or multi-part photo: every
                        // part present, and the note's combined status. Reply and react target
                        // this, its first part (iOS 7c5c22e3).
                        val partGroupForRow = mediaPartGroups.groupsByAnchorTxId[msg.id]
                        val replyToIdForRow = remember(msg.plaintextBody) {
                            MessageReply.parseOrNull(msg.plaintextBody)?.replyToId?.takeIf { it.isNotEmpty() }
                        }
                        val replyOriginalForRow = replyToIdForRow?.let { messagesByTxId[it] ?: storedReplyOriginals[it] }
                        if (replyToIdForRow != null && replyOriginalForRow == null) {
                            LaunchedEffect(replyToIdForRow) {
                                if (askedReplyOriginals.add(replyToIdForRow)) {
                                    chatViewModel.storedReplyOriginal(replyToIdForRow, contactId)?.let { storedReplyOriginals[replyToIdForRow] = it }
                                }
                            }
                        }
                        // a gift request's card (iOS cbf88b2d `GiftRequestChat.card(for:)`), null for any other message
                        val giftCardForRow = com.kachat.app.services.covenants.GiftRequestChat.card(
                            txId = msg.id, isOutgoing = msg.direction == "sent", ids = giftRequestRows, account = myAddress,
                            phase = giftCountdownPhase, countdownAccount = giftCountdownAccount, countdownRowId = giftCountdownRowId,
                            failures = giftRequestFailures, requests = giftRequests, laterRow = giftLaterRow,
                            notes = giftNotes, dropped = giftDroppedAnswers,
                        )
                        // Not one of K's own rows, not in select mode or over an edit, not in a Message Request, and not one still
                        // Sending or Failed: its id is only this phone's (iOS 0cfb9cd4 `canSlideToReply`).
                        val onReplyForRow: (() -> Unit)? = if (giftCardForRow == null && !isSelectingMessages && editingMessage == null &&
                            !isMessageRequest && !MessageEntity.isProvisionalId(msg.id)) {
                            { chatViewModel.startReplyTo(msg) }
                        } else null
                        // your own flies in as it's sent (iOS 7e0a520b `.sentFlight`)
                        com.kachat.app.ui.components.SentFlightRow(
                            id = msg.id, time = msg.blockTimestamp, isOutgoing = msg.direction == "sent", body = msg.plaintextBody,
                            arrivals = arrivals,
                        ) {
                        // slid to the right it's replied to, and away while reply mode shows it (iOS 0cfb9cd4 `.replySlide`)
                        com.kachat.app.ui.components.ReplySlideRow(
                            id = msg.id, isAway = activeReply?.id == msg.id, onReply = onReplyForRow,
                        ) {
                            MessageBubble(
                                message = if (partGroupForRow == null) msg else msg.copy(deliveryStatus = partGroupForRow.deliveryStatus),
                                mediaParts = partGroupForRow,
                                chessSummary = chessSummaryForRow,
                                isLatestChessMessage = isLatestChessForRow,
                                onRespondToChessInvite = { accepted ->
                                    val gameId = chessEnvelopeForRow?.gameId
                                    if (gameId != null) {
                                        chatViewModel.respondToChessInvite(contactId, gameId, accepted)
                                    }
                                },
                                onOpenChessGame = { gameId -> navController.navigate("chess_game/$contactId/$gameId") },
                                contactAvatarUrl = conversation?.contact?.knsAvatarUrl,
                                contactAvatarFallback = conversation?.contact?.avatarFallbackText ?: contactId.takeLast(8),
                                contactAddress = contactId,
                                contactDisplayName = conversation?.contact?.displayName.orEmpty(),
                                myAvatarUrl = null,
                                myAvatarFallback = myAddress?.takeLast(8) ?: "",
                                // No Accept/Decline bubble: an incoming handshake (old clients,
                                // Kasia) is just the first line of a Message Request, accepted or
                                // rejected from its bar (iOS f7ca401).
                                isPendingRequest = false,
                                isHandshakeComplete = conversation?.contact?.conversationStatus == "active",
                                onRetry = {
                                    // never while a payment or kUSDT is going out (iOS 7d3fc478, audit 2026-12-08-2 H1)
                                    if (paymentSending || isSendingToken) {
                                        // nothing: Retry again once it's out
                                    } else if (failedEdit != null) {
                                        // the edit again, never the message itself, which went out long ago
                                        chatViewModel.sendEdit(contactId, msg, failedEdit) { reason -> IosToasts.error(reason) }
                                    } else if (partGroupForRow != null) {
                                        // A long voice note's Retry resends only its failed parts, in order.
                                        chatViewModel.retryFailedParts(partGroupForRow.failedOutgoingParts) { chatViewModel.reportSendFailure(contactId, it) }
                                    } else {
                                        chatViewModel.retrySendMessage(msg) { chatViewModel.reportSendFailure(contactId, it) }
                                    }
                                },
                                onReply = onReplyForRow,
                                isEdited = editForRow != null,
                                // the stored original's sender and text (with its edit), or a quote with no name
                                replyOriginal = replyOriginalForRow?.let { original ->
                                    val content = editsByTxId[original.id]?.let { com.kachat.app.util.MessageEdit.apply(it.text, original.plaintextBody) }
                                        ?: com.kachat.app.util.PaymentDisplayText.readableBodyOrNull(original.type, original.plaintextBody)
                                        ?: original.plaintextBody
                                    ReplyOriginal(
                                        isMine = original.direction == "sent",
                                        preview = MessageReply.previewText(content).take(160),
                                    )
                                },
                                // Offered on your own delivered text messages only - never on a
                                // photo, voice note, chess move or payment (iOS's
                                // MessageEditCodec.isEditable gate, same conditions).
                                onEdit = if (msg.direction == "sent" && msg.type == MessageProtocol.TYPE_COMM &&
                                    (msg.deliveryStatus == "sent" || editStatus != null) &&
                                    com.kachat.app.util.MessageEdit.isEditable(msg.plaintextBody)) {
                                    {
                                        // Send would pay what's staged, the edit as its memo: its card goes first (iOS
                                        // 38e3570e, audit 2026-12-28)
                                        when {
                                            paymentSending || isSendingToken -> Unit
                                            stagedTokenHere?.outcomeUnknown == true -> IosToasts.error(stagedTokenNotConfirmed)
                                            else -> {
                                                if (paymentStaged) cancelStagedPayment()
                                                stagedTokenHere?.let { chatViewModel.clearStagedToken(it.prepared.txid) }
                                                chatViewModel.startEditing(msg)
                                                chatViewModel.setMessageText(com.kachat.app.util.MessageEdit.unwrappedText(msg.plaintextBody))
                                            }
                                        }
                                    }
                                } else null,
                                reactions = reactionsByTxId[msg.id] ?: emptyList(),
                                myReactorAddress = myAddress,
                                onReact = { emoji ->
                                    val existing = reactionsByTxId[msg.id]?.find { it.reactorAddress == myAddress }
                                    val action = if (existing?.emoji == emoji) "remove" else "add"
                                    chatViewModel.sendReaction(contactId, msg.id, emoji, action) { reason ->
                                        IosToasts.error(reason)
                                    }
                                },
                                onRetryReaction = { reaction ->
                                    chatViewModel.retryReaction(contactId, reaction.targetTxId, reaction.emoji, reaction.failedAction ?: "add") { reason ->
                                        IosToasts.error(reason)
                                    }
                                },
                                onSavePhoto = savePhotoIfPermitted,
                                photosBlocked = incomingPhotosBlocked,
                                kaspaExplorer = kaspaExplorer,
                                onJumpToReply = jumpToReply,
                                isHighlighted = msg.id == highlightedMessageId,
                                onSelect = {
                                    isSelectingMessages = true
                                    selectedMessageIds = selectedMessageIds + msg.id
                                },
                                // any payment's card, a tip's too, opens its pop-up (iOS 12f86a71, owner 2027-01-01)
                                onOpenPayment = if (msg.type == "pay") ({ paymentDetailMessage = msg }) else null,
                                giftRequest = giftCardForRow,
                                quantumSafe = chatIsQuantumSafe && com.kachat.app.services.quantumsafe.QuantumSafeLedger.contains(msg.id),
                                onQuantumSafeInfo = { showQuantumSafeInfo = true },
                                // Send a Gift: this chat's Send KAS, any From address (iOS cbf88b2d)
                                onGift = if (giftCardForRow is com.kachat.app.services.covenants.GiftRequestChat.Card.Waiting) {
                                    {
                                        val id = msg.id
                                        // nothing opens while a payment sends (iOS 7d3fc478, audit 2026-12-08-2 M8)
                                        if (!paymentSending) {
                                            feeSpeeds.close()
                                            openPaymentSheet()
                                            // not when it didn't open (a gift still going out, iOS 7d3fc478)
                                            if (showPaymentSheet) giftingRequestId = id
                                        }
                                    }
                                } else null,
                                // Ignore, on the card itself: the request lists are gone (iOS bf7867f7, audit 2026-12-07 M5)
                                onIgnoreGift = if (giftCardForRow is com.kachat.app.services.covenants.GiftRequestChat.Card.Waiting) {
                                    {
                                        giftRequestChat.manager.answer(
                                            msg.id, com.kachat.app.services.covenants.GiftRequestManager.Request.Answer.Ignored,
                                        )
                                    }
                                } else null,
                            )
                            // Selection-mode tap catcher - sits on top (Box's later children draw
                            // over earlier ones, and Compose dispatches touches to the topmost
                            // hit-testable composable), so it intercepts taps instead of the
                            // bubble's own gestures (links, double-tap-to-react, long-press menu)
                            // while selecting.
                            if (isSelectingMessages) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .matchParentSize()
                                        .clickable {
                                            selectedMessageIds = if (msg.id in selectedMessageIds) {
                                                selectedMessageIds - msg.id
                                            } else {
                                                selectedMessageIds + msg.id
                                            }
                                        }
                                ) {
                                    Icon(
                                        imageVector = if (msg.id in selectedMessageIds) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                        contentDescription = null,
                                        modifier = Modifier.size(21.dp),
                                        tint = if (msg.id in selectedMessageIds) KaspaTeal else LocalAppColors.current.textSecondary
                                    )
                                }
                            }
                        }
                        }
        }

        // Drawn to the bottom of the screen, NOT padded by the composer: the messages run on
        // underneath it and the dock (iOS), and the list takes the composer's height (with the
        // dock's, see the bottomBar) as content padding, so the newest message rests just above it.
        // From the top of the screen too: the messages run on up behind the header, the list
        // taking its height as content padding.
        Box(
            modifier = Modifier.fillMaxSize()
        ) {
            LazyColumn(
                state = scrollState,
                modifier = Modifier
                    .fillMaxSize()
                    .replyModeBackdrop(activeReply != null)
                    .closesQuickReactionBar()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                contentPadding = PaddingValues(top = 16.dp + padding.calculateTopPadding(), bottom = 16.dp + padding.calculateBottomPadding())
            ) {
                if (messages.isEmpty()) {
                    item {
                        Box(modifier = Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            if (shouldShowBotPrompt) {
                                // iOS botPrompt: footnote medium on a material capsule.
                                Text(
                                    stringResource(R.string.say_anything_to_the_bot_to_get),
                                    color = LocalAppColors.current.textSecondary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .iosGlass(cornerRadius = 50.dp)
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                } else {
                    // Top pagination spinner while an older page is on its way (iOS
                    // shouldShowTopPaginationSpinner). Keyed, so its arrival above the first
                    // visible row does not move that row.
                    if (showOlderSpinner) {
                        item(key = "older-history-spinner") {
                            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                                com.kachat.app.ui.theme.IosActivityIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = LocalAppColors.current.textSecondary,
                                )
                            }
                        }
                    }
                    // Rows of one shape share a reuse pool (audit 2026-11-27 Smoothness S4).
                    itemsIndexed(messages, key = { _, msg -> msg.id }, contentType = { _, msg -> threadModel.rowKind(msg) }) { index, msg ->
                        if (index == 0 || !ChatTimeFormat.isSameDay(messages[index - 1].blockTimestamp, msg.blockTimestamp)) {
                            // iOS: the separator is a row of its own in a list spaced 8, padded
                            // 10 above and 2 below, under a 1pt top anchor. Here it shares the
                            // message's row in a list spaced 16, so it takes 2 above (8 + 10 =
                            // 16 + 2) and 10 below (2 + 8); the first one 19 above (1 + 8 + 10).
                            ChatDaySeparator(
                                msg.blockTimestamp,
                                modifier = Modifier.padding(top = if (index == 0) 19.dp else 2.dp, bottom = 10.dp),
                            )
                        }
                        if (msg.id == quantumSafeStartId) QuantumSafeStartLine { showQuantumSafeInfo = true }
                        messageRow(msg)
                    }
                }
            }

            // hidden while the fee panel or a Send panel is up, or a staged card waits, where it took the keypad's taps (iOS
            // 7d3fc478 / 7612c310 `scrollToBottomButton`, audit 2026-12-08 L12)
            val sendPanelUp = (showPaymentSheet && !paymentInFullSheet) || dollarSendToken != null || (showGiftSheet && !isMessageRequest)
            if (activeReply == null && showScrollToBottom && messages.isNotEmpty() && !feeSpeeds.showPanel && !sendPanelUp && !paymentStaged && stagedTokenHere == null) {
                com.kachat.app.ui.components.NewestMessageButton(
                    // Above the composer the list runs under.
                    Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = padding.calculateBottomPadding() + 12.dp),
                    newMessages = newWhileScrolledUp,
                ) {
                    coroutineScope.launch { scrollState.animateScrollToItem(messages.size - 1 + olderSpinnerRows) }
                }
            }

            // The zero-balance funding card is in the bottom bar, right above the dimmed
            // composer, as on iOS - received messages stay readable and scrollable above it.

            // the message a reply is being written to, over the blurred list (iOS 0cfb9cd4 `.replyMode`)
            com.kachat.app.ui.components.ReplyMode(
                message = activeReply?.let { reply -> messagesByTxId[reply.id] ?: reply },
                id = { it.id }, date = { it.blockTimestamp },
                spoken = { MessageReply.previewText(it.plaintextBody ?: "") },
                padding = padding, inset = 16.dp, onClose = closeReply,
            ) { messageRow(it) }
        }
    }
    // the composer's + panel, over everything (iOS 1de489f0)
    com.kachat.app.ui.components.PanelMenuOverlay(plusPanel)
    // + > Send > Kaspa Gift: the gift's own steps from the chatting address, the same flow Wallet's
    // Send > Kaspa Gift opens (iOS 52d9b709 `WithdrawKaspaView(isGift: true)`). In a 1:1 chat they're in the panel under the
    // composer (ChatSendPanel); a Message Requests chat keeps this sheet (iOS 7d3fc478 `openGiftSheet`).
    if (showGiftSheet && isMessageRequest) {
        IosFullSheet(onDismissed = { showGiftSheet = false }, swipeToDismiss = false) { close ->
            val from = myAddress
            if (from != null) {
                SpendingAddressSendFlow(
                    fromAddress = from,
                    balanceSompi = chattingBalanceSompi,
                    title = stringResource(R.string.linksbb_kaspa_gift),
                    viewModel = walletViewModel,
                    onDone = close,
                    isGift = true,
                    // once it went, its link goes into this chat's message field, not a QR screen (iOS 7d3fc478,
                    // owner 2026-12-08); this chat's draft when another shows by then (audit 2026-12-08-4 H2)
                    onGiftLink = { url ->
                        // another chat on screen by then: said where the link went (iOS 7612c310, audit 2026-12-08-6 L5)
                        if (chatViewModel.placeGiftLink(contactId, url)) IosToasts.show(giftLinkInItsChat)
                    },
                )
            }
        }
    }

    // "Fee Too High" and "Use a High Fee?": the app's panels, never system alerts (iOS 7d3fc478, audit 2026-12-08-4 L28)
    com.kachat.app.ui.components.FeeTooHighNotice(showFeeTooHigh) { showFeeTooHigh = false }
    com.kachat.app.ui.components.EditTooLongNotice(editTooLong) { editTooLong = null }

    pendingHighFeeSompi.let { highFee ->
        com.kachat.app.ui.components.HighFeeQuestion(
            isPresented = highFee != null,
            note = highFee?.let { KaspaUnit.label(stringResource(R.string.message_fee_much_more_than_network_needs, KaspaUnit.plain(it))) }.orEmpty(),
            onDone = {
                pendingHighFeeSompi = null
                feeSpeeds.syncTier(feeSubject, textFeeTyped)
            },
            onUse = { if (highFee != null) applyTypedTextFee(highFee) },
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
                    KaspaUnit.plain(com.kachat.app.util.FeeSpeed.scaled(feeBaseOf(subject) ?: 0L, scale)),
                )
            )
        }.orEmpty(),
        onDone = { feeSpeeds.dismissHigh(feeSubject, textFeeTyped) },
        onUse = {
            if (pendingHighSpeed != null) {
                feeSpeeds.accept(pendingHighSpeed, textFeeTyped)
                if (highSpeedFromSend) sendComposerText()
            }
        },
    )

    // The "Adjust Network Fee" alert is the Network Fee panel now (MessageFeePanel, iOS 7d3fc478).

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-4 L6)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showDeleteMessagesConfirmation) com.kachat.app.ui.components.PanelMenu.Question(
            if (selectedMessageIds.size == 1) stringResource(R.string.delete_one_message) else stringResource(R.string.delete_n_messages, selectedMessageIds.size),
            stringResource(R.string.this_only_deletes_the_message_recipient),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.delete), Icons.Default.Delete, isDestructive = true) {
                // A long voice note or multi-part photo goes with every part.
                chatViewModel.deleteMessages(mediaPartGroups.expanded(selectedMessageIds))
                isSelectingMessages = false
                selectedMessageIds = emptySet()
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
        ),
        onDone = { showDeleteMessagesConfirmation = false },
    )

    // the payment's state is kept whether its steps show or it waits in the composer as a card (iOS 7d3fc478)
    if (showPaymentSheet || paymentStaged) {
        // The memo rides in the payload, so the fee preview prices it (iOS 8d208b2).
        LaunchedEffect(paymentNote) { chatViewModel.setPaymentNote(paymentNote) }
        // Exact (iOS 16b64bc): "2.3" is 230,000,000 sompi, never 229,999,999.
        val amountSompi = KaspaUnit.sompiFromUserText(paymentAmount) ?: 0L
        // The extra over the base fee: a custom fee, else what the speed adds (Fast 2x, Priority
        // 5x). Nothing while the base is unknown, as on iOS.
        val paymentBaseFeeSompi = estimatedFee
        val paymentExtraFeeSompi = paymentBaseFeeSompi?.let { base ->
            paymentCustomExtraFeeSompi ?: (base * (paymentFeeTier.multiplier - 1))
        } ?: 0L
        // The fee shown is worked out at the chosen speed (iOS `paymentBuiltFeeSompi`): a bigger
        // extra can take another coin or leave no change worth keeping, which then goes to the fee.
        LaunchedEffect(paymentFeeTier, paymentCustomExtraFeeSompi) {
            chatViewModel.setPaymentFeeSpeed(paymentFeeTier.multiplier, paymentCustomExtraFeeSompi)
        }
        val paymentBuiltFeeSompi by chatViewModel.paymentBuiltFeeSompi.collectAsState()
        val paymentTotalFeeSompi = paymentBaseFeeSompi?.let { paymentBuiltFeeSompi }
        // Why the fee couldn't be worked out: the Review shows it with Try Again, and the swipe
        // waits (iOS d23e6f7a `paymentFeeError`).
        val paymentFeeError by chatViewModel.paymentFeeError.collectAsState()
        /** A quantum From's coins one transaction can't carry (iOS 5d9bb760, audit 2026-12-01 M2). */
        val paymentCoinsLeftBehind by chatViewModel.paymentCoinsLeftBehind.collectAsState()
        /** The From address's balance: the amount's Available and its check. */
        // a failed read says so, with Try Again (iOS 1c54aa68 ChatDetailView, audit 2026-12-10-4 L5)
        val paymentFromBalance = rememberSendSourceBalanceState(paymentFrom, walletViewModel)
        val paymentFromBalanceSompi = paymentFromBalance.balanceSompi
        /** The payment goes: the sheet's swipe, or the composer's Send with it staged (iOS `executePayment`). */
        val executePayment: () -> Unit = executePayment@{
            if (paymentAmount.isNotEmpty() && !paymentSending) {
                paymentSending = true
                paymentError = null
                paymentOutcomeUnknown = false
                if (SendFailureSimulation.isEnabled) {
                    coroutineScope.launch {
                        kotlinx.coroutines.delay(SendFailureSimulation.DELAY_MS)
                        paymentSending = false
                        paymentError = SendFailureSimulation.error().message
                    }
                    return@executePayment
                }
                val sentAmountSompi = amountSompi
                // the request Send a Gift opened this for, and who it's for, as the send starts: a chat swapped in place
                // or a second sheet can't change which request it answers (iOS bf7867f7, audit 2026-12-07 M8)
                val giftFor = giftingRequestId
                val paidTo = contactId
                // sent from the composer: the card and its memo go once it's out (iOS 7d3fc478)
                val fromComposer = paymentStaged
                val sentMemo = paymentNote
                chatViewModel.sendPayment(
                    contactId,
                    paymentAmount,
                    paymentNote,
                    sourceSpendingIndex = paymentFrom.spendingIndex,
                    extraFeeSompi = paymentExtraFeeSompi,
                    manualUtxos = paymentManualUtxos,
                    // what the Review showed: a send rebuilt at the swipe that would pay more
                    // doesn't go (iOS 4f8e14bb)
                    expectedFeeSompi = paymentTotalFeeSompi,
                ) { ok, message, txId ->
                    paymentSending = false
                    if (ok) {
                        // Gifted only for the request Send a Gift opened this for, from that person, once a transaction
                        // went out: not any payment to them, and not a deferred one that may still fail (iOS bf7867f7)
                        com.kachat.app.services.covenants.GiftRequestChat.giftedRequest(
                            giftRequestChat.manager.requests.value, giftFor, paidTo, txId,
                        )?.let { request ->
                            giftRequestChat.manager.answer(
                                request.id,
                                com.kachat.app.services.covenants.GiftRequestManager.Request.Answer.Gifted(sentAmountSompi, txId),
                            )
                        }
                        if (giftingRequestId == giftFor) giftingRequestId = null
                    }
                    if (ok && fromComposer) {
                        // the card goes; the memo that went is cleared, anything typed since stays (iOS audit 2026-12-08-2 L9)
                        paymentStaged = false
                        paymentSheetFeeOptions = false
                        chatViewModel.composerTextIsMemo = false
                        if (chatOnScreen.get()) {
                            val now = chatViewModel.messageText.value
                            if (com.kachat.app.util.ChatStaging.clearsComposerAfterSend(now, sentMemo)) chatViewModel.setMessageText("")
                            else chatViewModel.saveContactDraft(contactId, now)
                        } else {
                            chatViewModel.saveContactDraft(contactId, "")
                        }
                        closePaymentSheet()
                        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                    } else if (ok && !txId.isNullOrEmpty()) {
                        // The swipe-up screen shows Sent with the transaction until Done (it
                        // plays the success haptic itself).
                        sentPayment = SentTransaction(
                            txId = txId,
                            amountSompi = sentAmountSompi,
                            recipient = conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId),
                        )
                    } else if (ok) {
                        // Deferred (no confirmed inputs yet): no transaction to show, and the
                        // payment bubble is already in the chat - the retry timer sends it.
                        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        closePaymentSheet()
                    } else {
                        // Shown under "Failed" on the swipe-up screen (which plays the error
                        // haptic), and on the form after Try Again. A payment that never
                        // reached the network leaves no row in the thread.
                        // Not ok with a transaction id: it may have gone (outcome unknown).
                        paymentOutcomeUnknown = txId != null
                        paymentError = message ?: "The payment could not be sent."
                        // it may have landed (its row already reads Not confirmed): the card goes, so Send can never build
                        // a second payment from other coins (iOS 953af3a1, audit 2026-12-21 H1)
                        if (txId != null && fromComposer && paymentStaged) {
                            val shown = paymentError.orEmpty()
                            paymentStaged = false
                            paymentSheetFeeOptions = false
                            chatViewModel.composerTextIsMemo = false
                            // the memo went with it; anything typed since stays
                            if (chatOnScreen.get()) {
                                val now = chatViewModel.messageText.value
                                if (com.kachat.app.util.ChatStaging.clearsComposerAfterSend(now, sentMemo)) {
                                    chatViewModel.setMessageText("")
                                } else {
                                    chatViewModel.saveContactDraft(contactId, now)
                                    chatViewModel.refreshFeePreview()
                                }
                            } else {
                                chatViewModel.saveContactDraft(contactId, "")
                            }
                            closePaymentSheet()
                            IosToasts.error(shown)
                            return@sendPayment
                        }
                        // from the composer: said there, the card stays to try again (iOS 7d3fc478)
                        if (fromComposer && paymentStaged) IosToasts.error(paymentError.orEmpty())
                        // Try Again goes back to a Review with the fee of today's coins (iOS
                        // 4f8e14bb, on a fee that changed; the reason isn't told apart here).
                        chatViewModel.refreshSpendingUtxos()
                    }
                }
            }
        }
        // The composer's Send with the payment staged (iOS `sendStagedPayment`): the text is its memo, the fee the pill shows.
        sendStagedPaymentRef[0] = sendStaged@{
            if (!paymentStaged || paymentSending) return@sendStaged
            val typed = messageTextState.value.trim()
            if (typed.length > MAX_PAYMENT_MEMO_LENGTH) {
                IosToasts.error(micContext.getString(R.string.a7dchat_memo_at_most, MAX_PAYMENT_MEMO_LENGTH))
                return@sendStaged
            }
            // the memo typed since it was priced: priced now, the next Send sends it
            if (typed != paymentNote) {
                paymentNote = typed
                return@sendStaged
            }
            if (amountSompi <= 0L || paymentTotalFeeSompi == null || paymentFeeError != null) {
                // a fee that couldn't be worked out says why, never a tap that does nothing (iOS audit 2026-12-08-2 L12)
                paymentFeeError?.let { IosToasts.error(it) }
                return@sendStaged
            }
            chatFocusManager.clearFocus()
            executePayment()
        }
        val paymentSteps: @Composable (inPanel: Boolean) -> Unit = { inPanel -> SendKasSheet(
            // where the keyboard would be, the slim steps (iOS 7d3fc478 `paymentPanel`, owner 2026-12-08)
            inPanel = inPanel,
            recipientName = conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId),
            recipientSavedName = conversation?.contact?.alias,
            amountSompi = amountSompi,
            onAmountKasChange = { chatViewModel.setPaymentAmount(it) },
            priceInCurrency = fiatPriceInCurrency,
            currencyCode = fiatCurrencyCode,
            note = paymentNote,
            onNoteChange = { paymentNote = it },
            source = paymentFrom,
            onSourceChange = { picked ->
                if (picked != paymentFrom && !paymentSending) {
                    paymentFrom = picked
                    chatViewModel.setPaymentSource(picked.spendingIndex)
                    // Coin control and a custom fee belong to the address they were set for.
                    paymentManualUtxos = null
                    chatViewModel.setPaymentManualUtxos(null)
                    paymentCustomExtraFeeSompi = null
                    isEditingPaymentFee = false
                }
            },
            sourceBalanceSompi = paymentFromBalanceSompi,
            sourceBalanceFailed = paymentFromBalance.failed,
            onRetrySourceBalance = paymentFromBalance.retry,
            sourceAddress = paymentFrom.address(myAddress),
            walletViewModel = walletViewModel,
            // the Review's To with their picture and full address (iOS 46bde0ad, owner 2026-12-01)
            recipientAddress = contactId,
            // From a spending address the chatting address tells them about it (a small message
            // fee); an empty one can't, until it has some KAS (iOS 710fdc0, IOS-086).
            fromWarning = if (paymentFrom != SendSource.Chatting && fundingGate.active) {
                stringResource(
                    R.string.payment_notice_chatting_empty,
                    conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId)
                )
            } else null,
            // When it can, what that notice costs: its own transaction from the chatting address,
            // shown, never part of the fee the payment is held to (iOS 83806b3d).
            fromNote = if (paymentFrom != SendSource.Chatting && !fundingGate.active) {
                remember(amountSompi, paymentNote, paymentFrom, contactId) {
                    chatViewModel.paymentNoticeFeeSompi(contactId, amountSompi, paymentNote)
                }?.let { noticeFee ->
                    KaspaUnit.label(
                        stringResource(
                            R.string.payment_notice_fee_from_chatting_address,
                            KaspaUnit.plain(noticeFee),
                            conversation?.contact?.displayName ?: com.kachat.app.util.KaspaAddress.shortDisplay(contactId)
                        )
                    )
                }
            } else null,
            maxSompi = {
                // Same source the send will use: the From address - or just the coins picked in
                // coin control. Leaves room for the base fee (KaspaWalletEngine's mass model and
                // rate) and the speed / custom extra (iOS 62c2773), the extra worked out from
                // Max's own base - the one here is 0 while the amount is empty.
                // Capped: what one transaction's largest coins carry, said on the Review (iOS d23e6f7a).
                chatViewModel.paymentMaxSompi(paymentFeeTier.multiplier, paymentCustomExtraFeeSompi).let { max ->
                    max.amountSompi to max.cappedAtInputLimit
                }
            },
            // The memo rides in the payment and From is what pays, so either changes Max too.
            maxRefreshKey = listOf(paymentFeeTier, paymentCustomExtraFeeSompi, paymentExtraFeeSompi, paymentFrom, paymentFromBalanceSompi, paymentNote, paymentManualUtxos),
            feeControls = { onEditFee ->
                SendFeeControls(
                    feeTier = paymentFeeTier,
                    // a fee of one's own lights no speed (iOS 7d3fc478, audit 2026-12-08-3 L6)
                    isCustomFee = paymentCustomExtraFeeSompi != null,
                    onFeeTierChange = {
                        paymentFeeTier = it
                        paymentCustomExtraFeeSompi = null
                        isEditingPaymentFee = false
                    },
                    isEditingFee = isEditingPaymentFee,
                    customFeeText = paymentCustomFeeText,
                    onCustomFeeTextChange = { paymentCustomFeeText = it },
                    isEstimatingFee = false,
                    feeText = paymentTotalFeeSompi?.let { "${KaspaUnit.plain(it)} ${KaspaUnit.symbol}" },
                    onStartEditing = {
                        paymentTotalFeeSompi?.let { total ->
                            paymentCustomFeeText = KaspaUnit.plain(total)
                            isEditingPaymentFee = true
                        }
                    },
                    onCommit = {
                        // A typed total fee below the base is raised to it (a transaction can't
                        // go out under it).
                        val base = paymentBaseFeeSompi
                        val totalSompi = KaspaUnit.sompiFromUserText(paymentCustomFeeText)
                        if (base != null && totalSompi != null) {
                            paymentCustomExtraFeeSompi = (totalSompi - base).coerceAtLeast(0L)
                        }
                        isEditingPaymentFee = false
                    },
                    // A quantum source spends every coin it has (iOS 5d9bb760, audit 2026-12-01
                    // M2), so there's nothing to pick.
                    showsCoinControl = paymentFrom.spendingIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } != true,
                    coinControlSummary = coinControlSummary(paymentManualUtxos),
                    onCoinControl = { if (!paymentSending) showPaymentCoinControl = true },
                    onEditFee = onEditFee,
                )
                if (paymentCoinsLeftBehind > 0) {
                    Text(
                        stringResource(R.string.coldq_coins_left_behind, paymentCoinsLeftBehind),
                        color = LocalAppColors.current.warning,
                        fontSize = 13.sp,
                    )
                }
            },
            baseFeeSompi = paymentBaseFeeSompi,
            totalFeeSompi = paymentTotalFeeSompi,
            onFeeTyped = { typed ->
                // A typed total fee below the base is raised to it (a transaction can't go out
                // under it).
                paymentBaseFeeSompi?.let { base -> paymentCustomExtraFeeSompi = (typed - base).coerceAtLeast(0L) }
            },
            error = paymentError,
            errorOutcomeUnknown = paymentOutcomeUnknown,
            feeError = paymentFeeError,
            // Try Again reads the From's coins again, and the fee is worked out from them.
            onRetryFee = { chatViewModel.refreshSpendingUtxos() },
            isSending = paymentSending,
            sent = sentPayment,
            explorer = kaspaExplorer,
            onSend = executePayment,
            // staged: the sheet only goes, the payment waits in the composer (iOS 7d3fc478)
            onDismiss = {
                if (paymentStaged) {
                    showPaymentSheet = false
                    paymentSheetFeeOptions = false
                } else {
                    closePaymentSheet()
                }
            },
            // Review stages it in the composer; a Message Requests chat keeps the swipe-up Review (iOS 7d3fc478)
            onStage = if (paymentInFullSheet) null else stagePayment,
            startAtFeeOptions = paymentSheetFeeOptions,
        ) }
        // the panel under the composer draws them (see ChatSendPanel in the bottom bar); a Message Requests chat keeps the
        // full sheet (iOS 7d3fc478, audit 2026-12-08 M10)
        paymentStepsSlot.value = paymentSteps
        if (showPaymentSheet && paymentInFullSheet) paymentSteps(false)
    }

    // Coin control on the address this payment comes from (its From) - over the Send KAS sheet,
    // as iOS presents CoinControlView (62c2773).
    // also from a staged payment's card (iOS 7d3fc478 `openStagedCoins`)
    if ((showPaymentSheet || paymentStaged) && showPaymentCoinControl) {
        val coinControlAddress = paymentFrom.address(myAddress)
        if (coinControlAddress != null) {
            CoinControlSheet(
                fromAddress = coinControlAddress,
                fetchUtxos = { addr -> walletViewModel.fetchUtxosForCoinControl(addr) },
                initialSelection = paymentManualUtxos,
                chattingAddress = myAddress,
                onDone = { selection ->
                    paymentManualUtxos = selection?.takeIf { it.isNotEmpty() }
                    chatViewModel.setPaymentManualUtxos(paymentManualUtxos)
                },
                onDismiss = { showPaymentCoinControl = false },
            )
        }
    }

    PaymentDetailPanel(paymentDetailMessage, kaspaExplorer, onDone = { paymentDetailMessage = null })

    // + > Send > kUSDT's steps are in the panel under the composer (ChatSendPanel in the bottom bar, iOS 7d3fc478
    // `tokenSendPanel`).
}

/** Whether [body] can be a chess message (or a reply to one): it holds `"chess_`, the start of
 *  every chess type, so the JSON decode is skipped for nearly every message (iOS 01f71184
 *  `PayloadSniff.chessType`). A reply wraps the chess JSON as an escaped string, which still
 *  holds it. A photo or voice note (a media envelope, told from its first 2 KB) is answered
 *  before the scan: its tens of KB of base64 can never hold a chess move (audit 2026-11-27
 *  Smoothness S1). */
internal fun mayHoldChess(body: String?): Boolean =
    body != null && com.kachat.app.util.InlineMediaSniff.mimeType(body) == null && body.contains("\"chess_")

/**
 * The new-chat handshake warning, matching desktop's `handshake-warning-banner` word for word.
 *
 * Sits directly above the composer and is visible from the moment a 1:1 chat opens (it is not
 * gated on typing) until the conversation is genuinely reciprocated — see
 * [ChatViewModel.shouldShowUnnotifiedWarning] for the exact rule. Styled off the theme's own
 * surface/warning tokens like the app's other inline banners, rather than the hardcoded orange
 * this used before.
 */
@Composable
private fun UnnotifiedMessageBanner(
    /** Null hides the action — nothing to offer once the handshake is already complete. */
    onSendHandshake: (() -> Unit)? = null,
    isSendingHandshake: Boolean = false,
    /** A handshake is already out and unanswered: show what happened, offer no second send. */
    awaitingReply: Boolean = false
) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = null,
                tint = colors.warning,
                modifier = Modifier.size(16.dp).padding(top = 2.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = KaspaUnit.label(stringResource(R.string.the_recipient_wont_see_your_messages)),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall
            )
        }
        if (onSendHandshake != null || awaitingReply) {
            Spacer(Modifier.height(8.dp))
            // Compact accent pill on its own row rather than beside the text — the copy runs to
            // three lines, so an end-aligned button would squeeze it badly on narrow screens.
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Surface(
                    color = if (isSendingHandshake || awaitingReply) colors.accent.copy(alpha = 0.4f) else colors.accent,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.clickable(
                        enabled = !isSendingHandshake && onSendHandshake != null,
                        onClick = onSendHandshake ?: {},
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isSendingHandshake) {
                            com.kachat.app.ui.theme.IosActivityIndicator(
                                color = colors.textOnAccent,
                                strokeWidth = 1.5.dp,
                                modifier = Modifier.size(12.dp)
                            )
                        } else {
                            Icon(
                                imageVector = if (awaitingReply) Icons.Default.Check else Icons.Default.BackHand,
                                contentDescription = null,
                                tint = colors.textOnAccent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(
                                if (awaitingReply) R.string.handshake_sent else R.string.send_handshake
                            ),
                            color = colors.textOnAccent,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Accept / Reject, in place of the composer while the chat is a Message Request (iOS
 * `messageRequestBar`). Accept is local - nothing is sent until the user writes back.
 */
@Composable
private fun MessageRequestBar(onAccept: () -> Unit, onReject: () -> Unit) {
    val colors = LocalAppColors.current
    // Just above the dock while it shows (the thread runs on under it), else above the system bar.
    // A fixed chain, as on the composer: the dock inset holds the navigation bar with the keyboard
    // down and the Scaffold's imePadding() covers it with the keyboard up, so no
    // navigationBarsPadding() is swapped in and out (the swap that froze the public room).
    val dockInset = LocalDockInset.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .threadDockPadding(dockInset)
            .background(colors.background)
            .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.danger.copy(alpha = 0.15f))
                    .clickable(onClick = onReject)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.message_request_reject), color = colors.danger, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaspaTeal)
                    .clickable(onClick = onAccept)
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(stringResource(R.string.accept), color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
        }
    }
}

/** A Private chat that hasn't heard back yet: why the other person isn't notified (iOS
 *  `privateChatNotice`). */
@Composable
private fun PrivateChatNotice(displayName: String) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(Icons.Default.Lock, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(13.dp).padding(top = 1.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.private_chat_notice, displayName), color = colors.textSecondary, fontSize = 12.sp)
    }
}

/** See the truncation check inside [MessageBubble]'s plain-text branch for why this exists. Also used by BroadcastScreens.kt's room bubble. */
const val MESSAGE_TEXT_TRUNCATION_THRESHOLD = 2_000
const val MESSAGE_TEXT_PREVIEW_LENGTH = 500

/**
 * Splits a payment bubble's display text into (amountText, note) for the rich payment card —
 * ported from iOS's `paymentCardParts`. NOT regex/word-based, so it's locale-proof: the head
 * (before an optional " — " em-dash separator) contributes its first whitespace-separated token
 * that parses as a number (after `,` -> `.`); everything after the separator is the note.
 * Returns null (text-bubble fallback) for oversized or non-numeric content.
 */
internal fun parsePaymentCardParts(content: String?): Pair<String, String?>? {
    if (content == null || content.length > 512) return null
    val pieces = content.split(" — ")
    val head = pieces.first()
    val amountToken = head.split(Regex("\\s+")).firstOrNull { token ->
        token.replace(",", ".").toDoubleOrNull() != null
    } ?: return null
    val note = pieces.drop(1).joinToString(" — ").trim().ifEmpty { null }
    return amountToken to note
}

/**
 * Apple-Pay-style card for 1:1 payment messages — iOS's `paymentCardBubble` ported to Compose.
 * Sent: teal gradient background, Kaspa logo in a SOLID WHITE circle (translucent white made the
 * teal logo invisible on teal); received: neutral surface with teal accents. Used for detected
 * payments AND pool payment_notice bubbles (both are `type == "pay"`).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PaymentCardBubble(
    amountText: String,
    note: String?,
    isSent: Boolean,
    isWarning: Boolean = false,
    /** A token payment (Send Dollars): its icon and symbol in place of Kaspa's
     *  ([com.kachat.app.ui.screens.tokens.paymentCardToken]). */
    token: com.kachat.app.services.tokens.WalletToken? = null,
    /** A single tap - the payment's details sheet, where the host has one. */
    onClick: (() -> Unit)? = null,
    onLongPress: () -> Unit = {},
    onDoubleClick: () -> Unit = {},
    /** The payment's txid: a KaPost tip's card says "Received tip" / "Sent tip" ([paymentCardHeading]). */
    txId: String? = null,
    /** "From @name" / "To @name": a payment filed in Your Address (iOS c0c4ee64 `counterparty`). */
    counterparty: String? = null,
) {
    val shape = RoundedCornerShape(18.dp)
    val outgoingGreen = LocalAppColors.current.outgoingBubble
    val background = if (isSent) {
        Modifier.background(
            androidx.compose.ui.graphics.Brush.linearGradient(
                // the sent bubble's own green, as iOS `kaspaBubbleColor` (OutgoingBubble.color) - not the lighter accent
                colors = listOf(outgoingGreen, outgoingGreen.copy(alpha = 0.78f))
            ),
            shape
        )
    } else {
        Modifier.background(LocalAppColors.current.surface, shape)
    }
    val strokeColor = if (isSent) Color.White.copy(alpha = 0.22f) else KaspaTeal.copy(alpha = 0.35f)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .widthIn(min = 170.dp, max = 300.dp)
            .clip(shape)
            .then(background)
            .border(0.8.dp, strokeColor, shape)
            .combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongPress, onDoubleClick = onDoubleClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        if (token != null) {
            com.kachat.app.ui.screens.tokens.TokenIcon(token, size = 46.dp)
        } else {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .background(if (isSent) Color.White else KaspaTeal.copy(alpha = 0.12f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painterResource(R.drawable.ic_kaspa_logo),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(34.dp)
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = paymentCardHeading(txId = txId, isSent = isSent, canBeTip = token == null),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isSent) Color.White.copy(alpha = 0.85f) else LocalAppColors.current.textSecondary
            )
            Text(
                // "12.50 kUSDT" or "2.5 KAS" (iOS `amountWithUnit`)
                text = "$amountText ${token?.symbol ?: KaspaUnit.symbol}",
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (isSent) Color.White else LocalAppColors.current.textPrimary
            )
            if (counterparty != null) {
                // who it's from or to, plainly (iOS c0c4ee64, owner 2026-12-14): their name when K knows one
                MiddleEllipsisText(
                    text = counterparty,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSent) Color.White.copy(alpha = 0.9f) else LocalAppColors.current.textPrimary
                )
            }
            if (note != null) {
                Text(
                    text = note,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isSent) Color.White.copy(alpha = 0.8f) else LocalAppColors.current.textSecondary
                )
            }
            if (isWarning) {
                // A payment_notice whose transaction the chain could not confirm yet (IOS-083):
                // checked again when the notice is read again.
                Text(
                    text = "⚠︎ Unverified on-chain",
                    fontSize = 11.sp,
                    color = if (isSent) Color.White.copy(alpha = 0.9f) else LocalAppColors.current.warning
                )
            }
        }
    }
}

/** A reply's original as the chat holds it (iOS 1c54aa68): whose it is and its quote text. */
data class ReplyOriginal(val isMine: Boolean, val preview: String)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: MessageEntity,
    contactAvatarUrl: String? = null,
    contactAvatarFallback: String = "",
    /** The other side's address: on testnet their avatar is their .kachat one ([ContactAvatar]). */
    contactAddress: String? = null,
    /** Who the other side is, by name: what a reply quote credits the original to when it was
     *  not written by us. Matches iOS, which names the person rather than saying "Them". */
    contactDisplayName: String = "",
    myAvatarUrl: String? = null,
    myAvatarFallback: String = "",
    isPendingRequest: Boolean = false,
    isHandshakeComplete: Boolean = false,

    onAccept: () -> Unit = {},
    /** True while the reciprocal handshake is being built and submitted - it is an on-chain send. */
    acceptInFlight: Boolean = false,
    onDecline: () -> Unit = {},
    onRetry: () -> Unit = {},
    /** Null: no reply to it - a message still Sending or Failed, one of K's own rows (iOS 0cfb9cd4). */
    onReply: (() -> Unit)? = null,
    /** The text shown is an edit of what was sent (the caller already swapped `plaintextBody`); a
     *  small "edited" sits under the bubble. [onEdit] opens the composer on this message's text -
     *  passed only for the local user's own editable text messages (null everywhere else). */
    isEdited: Boolean = false,
    onEdit: (() -> Unit)? = null,
    /** This message's current reactions (one per reactor - see [ReactionEntity]), for the pill
     *  rendered on its corner and to know whether tapping an emoji in the quick-reaction bar
     *  should add/replace or remove the caller's own reaction. */
    reactions: List<ReactionEntity> = emptyList(),
    /** The local wallet's address, to find *my* reaction so the pill can show its status. */
    myReactorAddress: String? = null,
    onReact: (String) -> Unit = {},
    /** Retries the local user's failed reaction on this message (see its `failedAction`). */
    onRetryReaction: (ReactionEntity) -> Unit = {},
    onSavePhoto: (ByteArray, String) -> Unit = { _, _ -> },
    /** An incoming photo stays hidden - see [com.kachat.app.repository.ChatRepository.photosUnlockAt]. */
    photosBlocked: Boolean = false,
    kaspaExplorer: com.kachat.app.models.KaspaExplorer = com.kachat.app.models.KaspaExplorer.default,
    /** Tapping the reply quote (if any) jumps to and highlights the original message. */
    onJumpToReply: (String) -> Unit = {},
    isHighlighted: Boolean = false,
    /** Current game state for this message's chess envelope, if it has one - computed by the
     *  caller (needs the full conversation's messages, which this composable doesn't have). */
    chessSummary: com.kachat.app.util.ChessGameSummary? = null,
    /** True only for the most recent chess message belonging to its game - see
     *  ChessGameEngine.isLatestChessMessage. */
    isLatestChessMessage: Boolean = false,
    onRespondToChessInvite: (Boolean) -> Unit = {},
    onOpenChessGame: (String) -> Unit = {},
    /** Enters the chat's message multi-select mode with this message pre-selected - null disables
     *  the "Select" long-press menu option entirely (matches onReply's always-present convention,
     *  just optional since not every caller of this composable is inside a selectable chat thread). */
    onSelect: (() -> Unit)? = null,
    /** Tapping a payment card opens its details (View in Explorer, Copy Transaction ID - iOS
     *  80a6aae). Null where the host has no such sheet - the card then only takes the double tap
     *  to react. */
    onOpenPayment: (() -> Unit)? = null,
    /** Set on the row that stands for a whole long voice note or multi-part photo (its earliest
     *  part, iOS 7c5c22e3): the bubble plays every part present as one recording, or shows the
     *  joined photo once all its parts are here. [message] then carries the combined status. */
    mediaParts: com.kachat.app.util.VoicePartCluster<MessageEntity>? = null,
    /** A gift request in this chat ([com.kachat.app.services.covenants.GiftRequestChat], iOS cbf88b2d): drawn as its card,
     *  with Send a Gift ([onGift]) and Ignore ([onIgnoreGift], iOS bf7867f7) while it waits. */
    giftRequest: com.kachat.app.services.covenants.GiftRequestChat.Card? = null,
    onGift: (() -> Unit)? = null,
    onIgnoreGift: (() -> Unit)? = null,
    /** The message a reply quotes, as this chat holds it; null when it isn't loaded: the quote then
     *  has no name (iOS 1c54aa68 `replySenderDisplayName` / `replyQuotePreview`, audit 2026-12-10-3 M2). */
    replyOriginal: ReplyOriginal? = null,
    /** Sealed the quantum-safe way ([com.kachat.app.services.quantumsafe.QuantumSafeLedger]): its held menu says so,
     *  opening how it works (iOS MessageBubbleView `quantumSafe`). */
    quantumSafe: Boolean = false,
    onQuantumSafeInfo: (() -> Unit)? = null,
) {
    // Retry, unless this is a chess action the game has since moved past (iOS dd03c4e).
    val retryOffered = remember(message.deliveryStatus, message.direction, message.type, message.plaintextBody, chessSummary) {
        ChatViewModel.shouldShowRetryOption(message) &&
            com.kachat.app.util.ChessGameEngine.retryStillFits(message.plaintextBody, chessSummary)
    }
    val isSent = message.direction == "sent"
    // Who reacted to this message, when asked from the long-press menu.
    var showReactions by remember { mutableStateOf(false) }
    
    var menuAnchor by remember { mutableStateOf(Offset.Zero) }
    val clipboardManager = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val linkContext = LocalContext.current
    val replyContent = remember(message.plaintextBody) { MessageReply.parseOrNull(message.plaintextBody) }
    // iOS `displayText`: a reply's own text, else `readableContent` (a payment's memo after a colon,
    // not the stored " — "). Copy and the actions sheet's preview read it too.
    val displayBody = replyContent?.text ?: com.kachat.app.util.PaymentDisplayText.readableBodyOrNull(message.type, message.plaintextBody)
    // A long voice note's or multi-part photo's parts present (iOS 7c5c22e3), and the photo once
    // every chunk is here: save, share and full screen then use the joined image.
    // keyed with each part's content length too: a part can come in first as something else (a
    // placeholder, not read yet) and then as the file under the same txid, and a remembered first
    // read left a multi-part photo at "Receiving… 10 of 12" for good (iOS 5cea3c5d, owner 2026-12-06)
    val mediaPartsInput = remember(mediaParts?.allTxIds, mediaParts?.parts?.size, mediaParts?.parts?.map { it.plaintextBody?.length }) {
        mediaParts?.let { MediaPartsInput.of(it) { part -> part.plaintextBody } }?.takeIf { it.parts.isNotEmpty() }
    }
    val joinedPhoto = remember(mediaPartsInput?.signature) { mediaPartsInput?.let { joinedPhotoContent(it) } }
    // Remembered for the same reason as the image below: parsing a voice message deserializes
    // the WHOLE payload, tens of kilobytes of base64, and this bubble asked for it three separate
    // times per recomposition - once to decide it was audio, once to build the bubble, and once
    // more in the plain-text test below.
    val voiceContent = remember(displayBody) { VoiceMessage.parseOrNull(displayBody) }
    // A voice note is never also a photo: its image parse is skipped, as the group bubble does
    // (audit 2026-11-27 Smoothness S3).
    val imageContent = remember(displayBody, joinedPhoto, mediaPartsInput?.isPhoto, voiceContent) {
        when {
            mediaPartsInput?.isPhoto == true -> joinedPhoto
            voiceContent != null -> null
            else -> ImageMessage.parseOrNull(displayBody)
        }
    }
    val chessEnvelope = remember(displayBody) { com.kachat.app.util.ChessMessage.parseOrNull(displayBody) }
    // Only the plain, non-truncated text bubble ever shows a link preview - hoisted up here
    // (rather than computed inline where it's used) so `separateLinkPreviewUrl`'s card can be
    // placed as a sibling *after* the whole message-content Box below, matching iOS's structure:
    // otherwise Box (which stacks children at the same top-left origin, not a Column) would draw
    // the raw-link text bubble and the preview card on top of each other, and the reaction pill's
    // corner-anchor would end up sized against that overlapping mess instead of one clean shape.
    val bodyText = displayBody ?: ""
    val isPlainTextMessage = message.type != "pay" &&
        message.type != MessageProtocol.TYPE_HANDSHAKE &&
        // a gift request is its card (iOS cbf88b2d)
        giftRequest == null &&
        chessEnvelope == null &&
        voiceContent == null &&
        imageContent == null &&
        bodyText.length <= MESSAGE_TEXT_TRUNCATION_THRESHOLD
    val isEntirelyLinkMessage = remember(bodyText, isPlainTextMessage) {
        isPlainTextMessage && TextLinkify.isEntirelyLink(bodyText)
    }
    val separateLinkPreviewUrl = remember(bodyText, isPlainTextMessage, isEntirelyLinkMessage) {
        if (isPlainTextMessage && !isEntirelyLinkMessage) TextLinkify.findUrls(bodyText).firstOrNull()?.uri else null
    }
    // An in-app KaChat link (a shared KaPosts post, or a broadcast room invite) takes priority
    // over the generic link path: it previews from local data only - never a metadata fetch, so
    // never the stranger tap-to-load gate either - and tapping it routes inside the app. Detected
    // separately from TextLinkify because the kachat:// form isn't a web URL at all and so is
    // never linkified; the https form would otherwise be fetched like any external address.
    val internalLinkMatch = remember(bodyText, isPlainTextMessage) {
        if (isPlainTextMessage) KaChatLink.findFirst(bodyText) else null
    }
    // The card is the WHOLE message wherever a KaChat link appears, not only when the link is
    // alone: KaPosts' own share text quotes the post above the link, so keeping the bubble drew
    // the post twice - once as a truncated quote, once in full in the card underneath. Copy,
    // reply and forward still use bodyText, so nothing is lost from the message itself.
    val isEntirelyInternalLinkMessage = internalLinkMatch != null
    // Link previews auto-fetch only for accepted contacts (the conversationStatus == "active"
    // trust signal, passed in as isHandshakeComplete) and
    // for the user's own sent links; a non-accepted stranger's link gets a tap-to-load
    // placeholder instead, so no request leaves the device just by reading the message.
    // Matches iOS (2026-08 audit, decision 5A).
    val linkPreviewAutoFetch = isSent || isHandshakeComplete

    // iOS MessageBubbleView.handleCopy: a haptic and the chat's toast.
    val copyHaptic = com.kachat.app.util.rememberHaptics()
    fun copy(text: String, toast: Int) {
        clipboardManager.setText(AnnotatedString(text))
        copyHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
        IosToasts.show(linkContext.getString(toast))
    }
    // Held, the bubble lifts with its menu (iOS 345a03c3 `messageActions`; a half sheet of tiles before).
    val hold = rememberMessageHold(cornerRadius = if (message.type == "pay") 18.dp else 16.dp) {
        buildList<com.kachat.app.ui.components.FloatingActionItem> {
            if (chessEnvelope != null) {
                // a chess envelope's own JSON is nothing to copy or quote (iOS `chessExplorerMenu`)
                if (retryOffered) add(MessageActions.retry(linkContext, onRetry))
                add(MessageActions.explorer(linkContext) { uriHandler.openUri(kaspaExplorer.txUrl(message.id)) })
                return@buildList
            }
            // A held photo can't be had early by saving it, only once tapped open (iOS 2251f15c: the
            // save is the opened photo's).
            if (imageContent != null && (isSent || !photosBlocked || HeldPhotoReveals.isRevealed(message.id))) {
                add(
                    MessageActions.savePhoto(linkContext) {
                        try {
                            val bytes = android.util.Base64.decode(ImageMessage.base64Payload(imageContent), android.util.Base64.DEFAULT)
                            onSavePhoto(bytes, "kachat_${message.id}.jpg")
                        } catch (e: Exception) {
                            android.util.Log.e("MessageBubble", "Could not decode photo for saving", e)
                        }
                    }
                )
            }
            // Not for a photo or a voice note: its text is the encoded file.
            if (imageContent == null && voiceContent == null && mediaPartsInput == null) {
                add(MessageActions.copyMessage(linkContext) { copy(displayBody ?: "", R.string.message_copied_to_clipboard) })
            }
            add(MessageActions.explorer(linkContext) { uriHandler.openUri(kaspaExplorer.txUrl(message.id)) })
            if (quantumSafe && onQuantumSafeInfo != null) add(MessageActions.quantumSafe(linkContext, onQuantumSafeInfo))
            // The pill on the bubble shows WHICH emoji are on it; it has no room to say how many or
            // from whom.
            if (reactions.isNotEmpty()) add(MessageActions.reactions(linkContext, reactions.size) { showReactions = true })
            // K's own rows (gift requests, gift and invite notes) are this phone's only: nothing to quote, react to or edit
            // on chain (iOS 7d3fc478, audit 2026-12-07-3 L6)
            if (onEdit != null && giftRequest == null) add(MessageActions.edit(linkContext, onEdit))
            if (giftRequest == null && onReply != null) add(MessageActions.reply(linkContext, onReply))
            if (retryOffered) add(MessageActions.retry(linkContext, onRetry))
            if (onSelect != null) add(MessageActions.select(linkContext, onSelect))
        }
    }
    val latestOnReply by rememberUpdatedState(onReply)
    /** A link tapped or held in the text: its own choices (iOS `linkActions`). */
    fun linkActions(url: String) = MessageActions.forLink(
        linkContext,
        url,
        open = {
            // An in-app KaChat link routes in-app; it must never be handed to a browser.
            val internal = KaChatLink.parse(url)
            if (internal != null) openKaChatLink(linkContext, internal, fromChat = true) else uriHandler.openUri(url)
        },
        copy = { copy(url, R.string.hold345_link_copied) },
        reply = if (onReply != null) { { latestOnReply?.invoke() } } else null,
    )
    // a link's card and a photo still waiting for its tap have their own, or none
    val holdsHere = !isEntirelyInternalLinkMessage && !isEntirelyLinkMessage &&
        !(imageContent != null && !isSent && photosBlocked && !HeldPhotoReveals.isRevealed(message.id))

    if (isPendingRequest) {
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
            Surface(
                color = LocalAppColors.current.surfaceVariant,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.padding(bottom = 6.dp)
            ) {
                Text(
                    text = stringResource(R.string.request_to_communicate),
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
            Surface(
                color = LocalAppColors.current.surface,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(0.85f)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.str_3), fontSize = 20.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(R.string.contact_has_requested_permission_to_communicate),
                            color = LocalAppColors.current.textPrimary,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onAccept,
                            enabled = !acceptInFlight,
                            colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (acceptInFlight) {
                                // Accepting broadcasts a transaction, which takes seconds. The
                                // button used to look idle the whole time, so a slow accept and a
                                // failed one were indistinguishable from a dead one.
                                com.kachat.app.ui.theme.IosActivityIndicator(
                                    strokeWidth = 2.dp,
                                    color = Color.Black,
                                    modifier = Modifier.size(16.dp)
                                )
                            } else {
                                Text(stringResource(R.string.accept), color = Color.Black, fontWeight = FontWeight.Bold)
                            }
                        }
                        Button(
                            onClick = onDecline,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A3A3C)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.decline), color = LocalAppColors.current.textSecondary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        return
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
            ContactAvatar(imageUrl = contactAvatarUrl, fallbackText = contactAvatarFallback, size = 32.dp, address = contactAddress)
            Spacer(Modifier.width(8.dp))
        }
        Column(
            horizontalAlignment = if (isSent) Alignment.End else Alignment.Start,
            modifier = Modifier.onGloballyPositioned { coords ->
                menuAnchor = coords.positionInWindow() + Offset(0f, coords.size.height.toFloat())
            }
        ) {
        // The double-tap bar sits directly above the bubble, as iOS's does.
        // never on K's own rows (iOS 7d3fc478, audit 2026-12-07-3 L6)
        if (giftRequest == null) InlineQuickReactionBar(messageId = message.id, onReact = onReact, onReply = onReply)
        if (replyContent != null) {
            Surface(
                color = LocalAppColors.current.surfaceVariant,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .widthIn(max = 240.dp)
                    .clickable { onJumpToReply(replyContent.replyToId) }
            ) {
                Column(horizontalAlignment = if (isSent) Alignment.End else Alignment.Start, modifier = Modifier.padding(8.dp)) {
                    // The stored original's sender, or nobody: never the name the envelope claims (iOS 1c54aa68,
                    // audit 2026-12-10-3 M2). Ours says "You"; theirs is named, not called "Them".
                    Text(
                        when {
                            replyOriginal == null -> stringResource(R.string.pc_original_message_not_loaded)
                            replyOriginal.isMine -> stringResource(R.string.reactions_you)
                            else -> contactDisplayName.ifBlank { KaspaAddress.shortDisplay(contactAddress.orEmpty()) }
                        },
                        color = if (replyOriginal == null) LocalAppColors.current.textSecondary else KaspaTeal,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        replyOriginal?.preview ?: replyContent.shownPreview,
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 12.sp,
                        fontStyle = if (replyOriginal == null) androidx.compose.ui.text.font.FontStyle.Italic else null,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = if (isSent) TextAlign.End else TextAlign.Start,
                    )
                }
            }
        }
        Box(if (holdsHere) Modifier.messageHold(hold) else Modifier) {
            if (message.type == "pay") {
                // Apple-Pay-style payment card (ported from iOS's paymentCardBubble): teal
                // gradient with the Kaspa logo in a SOLID WHITE circle on the sent side, neutral
                // surface with teal accents for received, big bold amount, Sent/Received line
                // and optional note line. Unparseable content (legacy/foreign payments) falls
                // back to the old plain text bubble plus the orange "Payment" capsule — the
                // capsule only shows in that fallback, never alongside the card.
                // In Your Address, its last line "From: <address>" / "To: <address>" names the other side: shown
                // as "From @name" / "To @name" (iOS c0c4ee64 `paymentCardParts` counterparty, owner 2026-12-14).
                val counterpartySplit = remember(message.plaintextBody, message.contactId) {
                    if (message.contactId.equals(message.walletAddress, ignoreCase = true))
                        com.kachat.app.util.OwnChatPayments.splitCounterparty(message.plaintextBody) else null
                }
                val cardText = counterpartySplit?.first ?: message.plaintextBody
                val cardParts = remember(cardText, isSent) { parsePaymentCardParts(cardText) }
                val cardToken = remember(message.plaintextBody) { com.kachat.app.ui.screens.tokens.paymentCardToken(message.plaintextBody) }
                if (cardParts != null) {
                    PaymentCardBubble(
                        amountText = cardParts.first,
                        note = cardParts.second,
                        isSent = isSent,
                        token = cardToken,
                        counterparty = counterpartySplit?.second?.let { address ->
                            stringResource(if (isSent) R.string.a56chats_payment_to else R.string.a56chats_payment_from,
                                com.kachat.app.models.addressDisplayName(address))
                        },
                        // only a received payment's unverified notice: our own unknown send says
                        // "Not confirmed" in its delivery label instead
                        isWarning = !isSent && message.deliveryStatus == "warning",
                        // One tap opens its details, two still react (iOS PaymentCardTaps).
                        onClick = onOpenPayment,
                        onLongPress = { hold.lift() },
                        onDoubleClick = { QuickReactionBarState.activeId = message.id },
                        // "Received tip" / "Sent tip" for a KaPost tip (iOS PaymentCardHeading)
                        txId = message.id
                    )
                } else {
                    Column(horizontalAlignment = if (isSent) Alignment.End else Alignment.Start) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 4.dp)) {
                            // iOS's capsule: dollarsign.circle.fill, never the Kaspa logo - an
                            // "Unverified kUSDT payment" lands here and isn't KAS (5b7c772c)
                            Icon(Icons.Default.MonetizationOn, null, tint = LocalAppColors.current.warning, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.payment), color = LocalAppColors.current.warning, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }

                        Surface(
                            color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
                            shape = RoundedCornerShape(16.dp),
                            // Same off-screen-avatar risk as the plain text bubble — a long payment memo
                            // needs the same cap.
                            modifier = Modifier.widthIn(max = 280.dp).combinedClickable(onClick = {}, onLongClick = { hold.lift() })
                        ) {
                            Text(
                                text = com.kachat.app.util.PaymentDisplayText.readableBodyOrNull(message.type, message.plaintextBody) ?: stringResource(R.string.payment),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                color = if (isSent) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            } else if (message.type == MessageProtocol.TYPE_HANDSHAKE) {
                // A message I sent is either my initial outreach ("Request to communicate",
                // frozen as-is - it stays a historical record of what I sent, doesn't
                // retroactively change) or my *response* accepting an incoming request, which
                // is inherently already complete the moment it's sent - WalletService.sendHandshake
                // stores that distinction in plaintextBody itself (see its isResponse branch).
                // Their message only flips to "completed" once the connection is actually live —
                // i.e. once I've received their side of it (isHandshakeComplete).
                val showCompleted = if (isSent) message.plaintextBody == "[Handshake completed]" else isHandshakeComplete
                val pillText = if (showCompleted) "🤝 Handshake completed" else "👋 Request to communicate"
                val bodyText = if (showCompleted) "[Handshake completed]" else "[Request to communicate]"
                Column(horizontalAlignment = if (isSent) Alignment.End else Alignment.Start) {
                    Surface(
                        color = LocalAppColors.current.surfaceVariant,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.padding(bottom = 6.dp)
                    ) {
                        Text(
                            text = pillText,
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Surface(
                        color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { hold.lift() })
                    ) {
                        Text(
                            text = bodyText,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            color = if (isSent) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else if (giftRequest != null) {
                // who asked, their message, and Send a Gift (iOS cbf88b2d `giftRequestBubble`)
                com.kachat.app.ui.screens.covenants.GiftRequestChatCard(
                    card = giftRequest,
                    text = bodyText,
                    isOutgoing = isSent,
                    onGift = onGift,
                    onIgnore = onIgnoreGift,
                    // no double-tap reaction bar: a reaction on K's own row goes nowhere (iOS 7d3fc478, audit 2026-12-07-3 L6)
                    modifier = Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = { hold.lift() },
                    ),
                )
            } else if (chessEnvelope != null) {
                ChessBubble(
                    envelope = chessEnvelope,
                    summary = chessSummary,
                    isLatest = isLatestChessMessage,
                    isSent = isSent,
                    messageId = message.id,
                    onRespond = onRespondToChessInvite,
                    onOpen = { onOpenChessGame(chessEnvelope.gameId) },
                    onLongPress = { hold.lift() }
                )
            } else if (mediaPartsInput != null && mediaPartsInput.isPhoto && joinedPhoto == null) {
                // A multi-part photo still arriving.
                PhotoPartsPlaceholderBubble(
                    input = mediaPartsInput,
                    isSent = isSent,
                    onLongPress = { hold.lift() },
                    onDoubleClick = { QuickReactionBarState.activeId = message.id }
                )
            } else if (mediaPartsInput != null && !mediaPartsInput.isPhoto) {
                // A long voice note: every part present, played as one recording.
                MultipartAudioBubble(
                    input = mediaPartsInput,
                    isSent = isSent,
                    onLongPress = { hold.lift() },
                    onDoubleClick = { QuickReactionBarState.activeId = message.id }
                )
            } else if (voiceContent != null) {
                AudioBubble(
                    voiceContent = voiceContent,
                    isSent = isSent,
                    onLongPress = { hold.lift() },
                    onDoubleClick = { QuickReactionBarState.activeId = message.id }
                )
            } else if (imageContent != null) {
                ImageBubble(
                    imageContent = imageContent,
                    isSent = isSent,
                    onLongPress = { hold.lift() },
                    onDoubleClick = { QuickReactionBarState.activeId = message.id },
                    photosBlocked = !isSent && photosBlocked,
                    senderDisplayName = contactDisplayName.ifBlank { contactAvatarFallback },
                    txId = message.id,
                )
            } else {
                // Above this, render a truncated tap-to-expand preview instead of laying out the
                // full text inline - matches iMessage's behavior for very long messages, and
                // specifically guards against a huge wall of text (e.g. raw base64 that ended up
                // as plain message content instead of being recognized as a file/image envelope)
                // making the whole chat scroll janky. Checked before running TextLinkify.findUrls
                // below, since scanning a huge string for links is itself wasted work here.
                if (bodyText.length > MESSAGE_TEXT_TRUNCATION_THRESHOLD) {
                    var showFullText by remember { mutableStateOf(false) }
                    Surface(
                        color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .widthIn(max = 280.dp)
                            .combinedClickable(
                                onClick = { showFullText = true },
                                onLongClick = { hold.lift() },
                                onDoubleClick = { QuickReactionBarState.activeId = message.id }
                            )
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                            Text(
                                text = bodyText.take(MESSAGE_TEXT_PREVIEW_LENGTH) + "…",
                                color = if (isSent) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.show_more),
                                color = if (isSent) LocalAppColors.current.onOutgoingBubble.copy(alpha = 0.85f) else KaspaTeal,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                    }
                    if (showFullText) {
                        val fullTextCopyHaptic = com.kachat.app.util.rememberHaptics()
                        FullMessageTextDialog(
                            text = bodyText,
                            onDismiss = { showFullText = false },
                            // iOS MessageBubbleView.handleCopy: a haptic and the chat's toast.
                            onCopy = {
                                clipboardManager.setText(AnnotatedString(bodyText))
                                fullTextCopyHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                                IosToasts.show(linkContext.getString(R.string.message_copied_to_clipboard))
                            }
                        )
                    }
                } else if (isEntirelyInternalLinkMessage) {
                    // Nothing but an in-app KaChat link: the post/invite card IS the message.
                    KaChatInternalLinkCard(
                        ref = internalLinkMatch!!.ref,
                        url = internalLinkMatch.raw,
                        txId = message.id,
                        kaspaExplorer = kaspaExplorer,
                        onSelect = onSelect,
                        onDoubleTap = { QuickReactionBarState.activeId = message.id }
                    )
                } else if (isEntirelyLinkMessage) {
                    // Message is nothing but a link - the preview card replaces the plain-text
                    // bubble entirely (matches iMessage/iOS's `MessageBubbleView`) instead of
                    // showing both. `fallbackText` keeps the raw link visible/tappable if no
                    // preview data is ever found, rather than the message rendering as nothing.
                    LinkPreviewCard(
                        url = TextLinkify.findUrls(bodyText).first().uri,
                        txId = message.id,
                        kaspaExplorer = kaspaExplorer,
                        fallbackText = bodyText,
                        onSelect = onSelect,
                        onDoubleTap = { QuickReactionBarState.activeId = message.id },
                        isOutgoing = isSent,
                        autoFetch = linkPreviewAutoFetch,
                        photosBlocked = photosBlocked && !isSent,
                        blockedSenderName = contactDisplayName.ifBlank { contactAvatarFallback },
                        // Reply among the card's choices, a tap's too (iOS 1e8a5e22, audit 2026-12-06 M9)
                        onReply = onReply,
                    )
                } else {
                    var textLayoutResult by remember(bodyText) { mutableStateOf<TextLayoutResult?>(null) }
                    // Sent bubbles are teal (matching broadcast rooms' sent-message color) with black
                    // text/links for contrast — a teal link on a teal background would be unreadable.
                    val linkColor = if (isSent) LocalAppColors.current.onOutgoingBubble else KaspaTeal
                    val annotatedBody = remember(bodyText, isSent) {
                        buildAnnotatedString {
                            append(bodyText)
                            for (match in TextLinkify.findUrls(bodyText)) {
                                addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), match.range.first, match.range.last + 1)
                                addStringAnnotation("URL", match.uri, match.range.first, match.range.last + 1)
                            }
                            // kachat:// isn't a web URL, so TextLinkify never sees it - style and
                            // annotate it here so it's tappable inline too (the https form is
                            // already covered above and resolves to the same in-app route).
                            KaChatLink.findFirst(bodyText)?.let { internal ->
                                addStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline), internal.range.first, internal.range.last + 1)
                                addStringAnnotation("URL", internal.raw, internal.range.first, internal.range.last + 1)
                            }
                        }
                    }
                    Surface(
                        color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
                        shape = RoundedCornerShape(16.dp),
                        // Without a cap, a long message claims the outer Row's full width before the
                        // avatar sibling ever gets measured, pushing the avatar off-screen entirely —
                        // matches the same 280.dp cap broadcast rooms' equivalent bubble already uses.
                        modifier = Modifier.widthIn(max = 280.dp)
                    ) {
                        Text(
                            text = annotatedBody,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .semantics { onLongClick { hold.lift(); true } }
                                .pointerInput(annotatedBody) {
                                    detectTapGestures(
                                        // on a link: that link's choices
                                        onLongPress = { position ->
                                            val url = textLayoutResult?.let { layout -> linkAt(layout, annotatedBody, position) }
                                            if (url != null) hold.lift(linkActions(url)) else hold.lift()
                                        },
                                        onDoubleTap = { QuickReactionBarState.activeId = message.id },
                                        onTap = { offset ->
                                            val layout = textLayoutResult ?: return@detectTapGestures
                                            val charOffset = layout.getOffsetForPosition(offset)
                                            annotatedBody.getStringAnnotations("URL", charOffset, charOffset)
                                                .firstOrNull()?.let { annotation ->
                                                    // a link: its choices, as a hold; a tap never opens it
                                                    // by itself (iOS e15d1503, owner 2026-12-06)
                                                    hold.lift(linkActions(annotation.item))
                                                }
                                        }
                                    )
                                },
                            onTextLayout = { textLayoutResult = it },
                            color = if (isSent) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary
                        )
                    }
                }
            }

            if (reactions.isNotEmpty()) {
                ReactionPill(
                    reactions = reactions,
                    myAddress = myReactorAddress,
                    modifier = Modifier
                        .align(if (isSent) Alignment.BottomStart else Alignment.BottomEnd)
                        .offset(y = 10.dp)
                )
            }
        }

        // The reaction pill is offset ~10dp below the bubble Box above, and offset reserves no
        // layout space, so reserve it here - otherwise the pill overlaps the message below it.
        if (reactions.isNotEmpty()) {
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Placed as its own sibling (not inside the Box above) so it stacks cleanly below the
        // text bubble instead of overlapping it, and so the reaction pill's corner-anchor (which
        // attaches to that Box) sizes against just the text bubble, not this taller card too -
        // matches iOS's identical placement outside its equivalent `Group`.
        // An internal link is always claimed above as the message itself, so only an external
        // link can still want a card down here.
        separateLinkPreviewUrl?.takeIf { internalLinkMatch == null }?.let { url ->
            LinkPreviewCard(url = url, txId = message.id, kaspaExplorer = kaspaExplorer, onSelect = onSelect, onDoubleTap = { QuickReactionBarState.activeId = message.id }, isOutgoing = isSent, autoFetch = linkPreviewAutoFetch, photosBlocked = photosBlocked && !isSent, blockedSenderName = contactDisplayName.ifBlank { contactAvatarFallback }, onReply = onReply)
        }

        // The time under every message, and for your own the delivery status after it (iOS
        // fc6aec6): "Sending" / "Sent" / "Failed · Tap to retry" - the failed label is itself the
        // retry button (iOS bb1f9f5), so no second "Retry" beside it.
        MessageTimeLine(
            timestampMs = message.blockTimestamp,
            modifier = Modifier.padding(top = 4.dp),
        ) {
            // a gift request says "Sent" only once it has gone out: its card counts down, or says why not, until then (iOS
            // cbf88b2d)
            if (isSent && (giftRequest == null || giftRequest == com.kachat.app.services.covenants.GiftRequestChat.Card.Asked)) {
                DeliveryStatusLabel(
                    status = deliveryStatusOf(message.deliveryStatus, isOutgoing = isSent),
                    onRetry = if (retryOffered) onRetry else null,
                )
            }
        }

        // "edited" under the bubble - the mark every platform shows on an edited message.
        if (isEdited) {
            Text(
                text = stringResource(R.string.edited_mark),
                color = LocalAppColors.current.textSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }

        // Nothing about a sender being checked or verified shows (iOS 47463893, owner 2026-12-17).

        // A reaction (not the message) that failed to send: red "Retry" under the message, paired
        // with the error icon shown on the reaction pill. Shown for reactions on any message (yours
        // or the contact's), so it isn't gated by isSent like the message-status row above.
        reactions.firstOrNull { it.deliveryStatus == "failed" }?.let { failedReaction ->
            Text(
                text = stringResource(R.string.retry),
                color = LocalAppColors.current.danger,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .clickable { onRetryReaction(failedReaction) }
            )
        }
        }
        if (isSent) {
            Spacer(Modifier.width(8.dp))
            ContactAvatar(imageUrl = myAvatarUrl, fallbackText = myAvatarFallback, size = 32.dp, address = myReactorAddress)
        }
        }
    }

    if (showReactions) {
        // In a 1:1 chat there are only ever two people, so a name is either yours or theirs -
        // no roster lookup needed.
        ChatReactionsSheet(
            reactions = reactions,
            isMe = { it == myReactorAddress },
            nameFor = { contactAvatarFallback.ifBlank { com.kachat.app.util.KaspaAddress.shortDisplay(it) } },
            // Two people in a 1:1, so a reactor is either you or them - my own avatar for mine,
            // theirs for theirs.
            avatarFor = { if (it == myReactorAddress) myAvatarUrl else contactAvatarUrl },
            onDismiss = { showReactions = false },
        )
    }

}

/**
 * Full text of a message too long to render inline (see [MESSAGE_TEXT_TRUNCATION_THRESHOLD]) - a
 * full-screen scrollable, selectable text view, matching iMessage's "tap to see more" behavior.
 * Shared with BroadcastScreens.kt's room bubble, not just private-chat messages.
 */
@Composable
fun FullMessageTextDialog(text: String, onDismiss: () -> Unit, onCopy: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SheetBarButton(stringResource(R.string.done), onClick = onDismiss)
                Text(stringResource(R.string.message), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                SheetBarIconButton(Icons.Default.ContentCopy, stringResource(R.string.copy), onClick = onCopy)
            }
            HorizontalDivider(color = LocalAppColors.current.divider, thickness = 0.5.dp)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                SelectionContainer {
                    Text(text, color = LocalAppColors.current.textPrimary, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/**
 * "Play Chess" 1:1 feature - dispatches to an invite card (Accept/Decline, mirroring the
 * handshake pending-request card above), a live status card (board thumbnail + status, for the
 * most recent chess message in its game), or a compact one-line log entry (earlier moves in the
 * same game, so a long game doesn't repeat a full board on every message).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChessBubble(
    envelope: com.kachat.app.util.ChessEnvelope,
    summary: com.kachat.app.util.ChessGameSummary?,
    isLatest: Boolean,
    isSent: Boolean,
    messageId: String,
    onRespond: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    when (envelope) {
        is com.kachat.app.util.ChessEnvelope.Invite -> ChessInviteBubble(isSent, envelope.content, summary, onRespond, onOpen, onLongPress)
        else -> {
            if (isLatest && summary != null) {
                ChessLiveCard(summary, onOpen, onLongPress)
            } else {
                ChessLogEntry(envelope, summary, messageId, onOpen, onLongPress)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChessInviteBubble(
    isSent: Boolean,
    invite: com.kachat.app.util.ChessInviteContent,
    summary: com.kachat.app.util.ChessGameSummary?,
    onRespond: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    // Read the time control off the envelope itself (not just the summary, which can lag null
    // while messages are still loading) so "Chess - 3 | 2" shows the moment the bubble renders.
    // The numbers on the wire are the sender's word: only ones a game could be played at show
    // (iOS 4f8e14bb).
    val timeControlLabel = com.kachat.app.util.ChessTimeControl.fromInvite(invite)?.let { stringResource(R.string.rel5_chess_time_control, it.label) }
    val showsResponseButtons = !isSent && summary?.status?.kind == com.kachat.app.util.ChessGameStatusKind.PENDING_RESPONSE
    Surface(
        color = LocalAppColors.current.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .widthIn(max = 280.dp)
            .then(
                if (!showsResponseButtons) {
                    Modifier.combinedClickable(onClick = onOpen, onLongClick = onLongPress)
                } else {
                    // its buttons keep their taps; a hold anywhere else lifts it
                    Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { onLongPress() }) }
                }
            )
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.str_2), fontSize = 18.sp)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (isSent) stringResource(R.string.chess_invite_sent) else stringResource(R.string.chess_invited_you),
                    color = LocalAppColors.current.textPrimary,
                    fontSize = 14.sp
                )
            }
            if (timeControlLabel != null) {
                Spacer(Modifier.height(4.dp))
                Text(timeControlLabel, color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            if (showsResponseButtons) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { onRespond(true) },
                        colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.accept), color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = { onRespond(false) },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF3A3A3C)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(stringResource(R.string.decline), color = LocalAppColors.current.textSecondary, fontWeight = FontWeight.Bold)
                    }
                }
            } else if (summary != null) {
                Spacer(Modifier.height(4.dp))
                Text(summary.statusText, color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChessLiveCard(summary: com.kachat.app.util.ChessGameSummary, onOpen: () -> Unit, onLongPress: () -> Unit = {}) {
    Surface(
        color = LocalAppColors.current.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = onLongPress)
    ) {
        Column(modifier = Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            ChessBoardThumbnail(board = summary.board)
            Spacer(Modifier.height(8.dp))
            Text(
                summary.statusText,
                color = if (summary.status.isGameOver) LocalAppColors.current.textSecondary else LocalAppColors.current.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            val timeControlLabel = summary.timeControlLabel
            if (timeControlLabel != null) {
                Spacer(Modifier.height(2.dp))
                Text(stringResource(R.string.rel5_chess_time_control, timeControlLabel), color = LocalAppColors.current.textSecondary, fontSize = 11.sp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChessLogEntry(
    envelope: com.kachat.app.util.ChessEnvelope,
    summary: com.kachat.app.util.ChessGameSummary?,
    messageId: String,
    onOpen: () -> Unit,
    onLongPress: () -> Unit = {}
) {
    // A plain Unicode glyph character embedded in text renders in the ambient text color (see
    // the see-through-white-pieces fix on ChessPiece.glyph), so it can't convey white vs black on
    // its own - a move's piece is rendered via a real ChessPieceGlyph composable (fill/outline
    // colored by piece.color) placed next to the text instead.
    val record = if (envelope is com.kachat.app.util.ChessEnvelope.Move) {
        summary?.moveHistory?.firstOrNull { it.messageId == messageId }
    } else {
        null
    }
    val text = when (envelope) {
        is com.kachat.app.util.ChessEnvelope.Move -> {
            val promo = envelope.content.promotion?.let { " (${it.uppercase()})" } ?: ""
            "${envelope.content.from} → ${envelope.content.to}$promo"
        }
        // Translated, not the English as is (iOS 518fdc8c, audit 2026-11-24 #40).
        is com.kachat.app.util.ChessEnvelope.Resign ->
            com.kachat.app.util.ChessText.string(if (envelope.content.reason == "timeout") "Lost on time" else "Resigned")
        is com.kachat.app.util.ChessEnvelope.Response ->
            com.kachat.app.util.ChessText.string(if (envelope.content.accepted) "Accepted the game" else "Declined the game")
        is com.kachat.app.util.ChessEnvelope.Invite -> com.kachat.app.util.ChessText.string("Chess invite")
    }
    Surface(
        color = LocalAppColors.current.surfaceVariant,
        shape = RoundedCornerShape(50),
        modifier = Modifier.combinedClickable(onClick = onOpen, onLongClick = onLongPress)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            if (record != null) {
                ChessPieceGlyph(
                    com.kachat.app.util.ChessPiece(record.pieceType, record.color),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
            Text(text, color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
        }
    }
}

/** Small, non-interactive board render - shared by the in-chat live card and (with its own
 *  square size) the full-screen ChessGameScreen. */
@Composable
fun ChessBoardThumbnail(board: com.kachat.app.util.ChessBoard, sizeDp: Dp = 160.dp) {
    val squareSize = sizeDp / 8
    // never mirrored in a right-to-left language (iOS 1c54aa68, audit 2026-12-10-3 M8)
    com.kachat.app.ui.theme.LeftToRight { Column {
        for (rank in 7 downTo 0) {
            Row {
                for (file in 0..7) {
                    val isLight = (file + rank) % 2 != 0
                    Box(
                        modifier = Modifier
                            .size(squareSize)
                            .background(if (isLight) ChessLightSquareColor else ChessDarkSquareColor),
                        contentAlignment = Alignment.Center
                    ) {
                        val piece = board.piece(com.kachat.app.util.ChessSquare(file, rank))
                        if (piece != null) {
                            ChessPieceGlyph(piece, fontSize = (squareSize.value * 0.6f).sp)
                        }
                    }
                }
            }
        }
    } }
}

/** Classic wood-tone board colors (matches chess.com/lichess's default theme) - shared by the
 *  in-chat thumbnail and the full-screen board in ChessGameScreen.kt. */
val ChessLightSquareColor = Color(0xFFEFD9B4)
val ChessDarkSquareColor = Color(0xFFB58863)

/** Renders a single chess piece glyph with an explicit white/black fill plus a crisp
 *  contrasting outline (four offset copies of the glyph drawn behind the fill, a standard
 *  lightweight text-stroke trick), rather than relying on the bare Unicode glyph's
 *  outline-vs-filled shape alone to distinguish sides - at typical board sizes that distinction
 *  was too subtle to read at a glance, especially on a same-toned square. */
@Composable
fun ChessPieceGlyph(piece: com.kachat.app.util.ChessPiece, fontSize: androidx.compose.ui.unit.TextUnit, modifier: Modifier = Modifier) {
    val fillColor = if (piece.color == com.kachat.app.util.ChessColor.WHITE) Color(0xFFFCFCFC) else Color(0xFF121212)
    val outlineColor = if (piece.color == com.kachat.app.util.ChessColor.WHITE) Color(0xFF121212) else Color(0xFFFCFCFC)
    val d = 0.9.dp
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Text(piece.glyph, fontSize = fontSize, color = outlineColor, modifier = Modifier.offset(x = d))
        Text(piece.glyph, fontSize = fontSize, color = outlineColor, modifier = Modifier.offset(x = -d))
        Text(piece.glyph, fontSize = fontSize, color = outlineColor, modifier = Modifier.offset(y = d))
        Text(piece.glyph, fontSize = fontSize, color = outlineColor, modifier = Modifier.offset(y = -d))
        Text(piece.glyph, fontSize = fontSize, color = fillColor)
    }
}

/**
 * Voice notes that kept playing after their bubble left the composition.
 *
 * A bubble owns its `MediaPlayer`, and a `LazyColumn` disposes a bubble the moment it scrolls
 * out of view - which used to release the player and cut the voice note off mid-play as soon as
 * the reader scrolled. Now a bubble that is disposed while PLAYING hands its player here; the
 * note plays on, a bubble for the same message scrolling back in adopts the player (and shows it
 * playing), and leaving the thread is what actually stops everything - the thread screens call
 * [stopAllAfterChildrenDispose] from their own dispose (iOS LazyAudioBubble.stopAllPlayback).
 * Main-thread only.
 */
object VoicePlayback {
    private class Detached(val player: android.media.MediaPlayer, val tempFile: java.io.File?)

    private val detached = HashMap<String, Detached>()

    /** Takes back a player detached under [key], if one is still playing. */
    fun adopt(key: String): Pair<android.media.MediaPlayer, java.io.File?>? =
        detached.remove(key)?.let { it.player to it.tempFile }

    /** Keeps [player] alive after its bubble is gone; released on completion or [stopAll]. */
    fun detach(key: String, player: android.media.MediaPlayer, tempFile: java.io.File?) {
        detached.remove(key)?.let { release(it) }
        val entry = Detached(player, tempFile)
        detached[key] = entry
        player.setOnCompletionListener {
            if (detached[key] === entry) {
                detached.remove(key)
                release(entry)
            }
        }
    }

    fun stopAll() {
        val entries = detached.values.toList()
        detached.clear()
        entries.forEach { release(it) }
    }

    /**
     * For a thread screen's dispose: its bubbles detach their players during the same
     * composition apply, in no guaranteed order relative to the screen's own dispose, so the
     * stop is posted to run once that apply has finished.
     */
    fun stopAllAfterChildrenDispose() {
        android.os.Handler(android.os.Looper.getMainLooper()).post { stopAll() }
    }

    private fun release(entry: Detached) {
        runCatching { if (entry.player.isPlaying) entry.player.stop() }
        runCatching { entry.player.release() }
        entry.tempFile?.delete()
        // its audio stops with it: give it back (iOS 961fc05a, audit 2026-11-25 B8)
        com.kachat.app.util.VoicePlaybackCoordinator.didStop(entry.player)
    }

    /**
     * Plays [player] through [com.kachat.app.util.VoicePlaybackCoordinator] (iOS 961fc05a, audit
     * 2026-11-25 B8): any other note stops, and the audio goes back when this one pauses, stops or
     * ends. [onStopped] puts the bubble's button back to Play when another note or a call stops
     * it. The player itself is the owner, so a bubble that adopts it keeps the same claim.
     */
    fun start(context: android.content.Context, player: android.media.MediaPlayer, onStopped: () -> Unit): Boolean {
        val started = com.kachat.app.util.VoicePlaybackCoordinator.willStart(context, player) {
            runCatching { if (player.isPlaying) player.pause() }
            onStopped()
        }
        if (!started) return false
        if (player.currentPosition >= player.duration) player.seekTo(0)
        player.start()
        return true
    }

    /** [player] paused or finished: the audio goes back. */
    fun stopped(player: android.media.MediaPlayer) {
        com.kachat.app.util.VoicePlaybackCoordinator.didStop(player)
    }
}

/**
 * A voice message bubble — decodes the embedded base64 audio to a temp file once, then plays it
 * with [android.media.MediaPlayer] (which decodes WebM/Opus natively, no manual PCM handling
 * needed for playback). No waveform visualization — the [VoiceMessageContent] format doesn't
 * carry sample data, and re-decoding to PCM just to draw bars isn't worth the extra native-audio
 * surface area for a cosmetic detail; play/pause + duration covers the actual "does it work" bar.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AudioBubble(voiceContent: VoiceMessageContent, isSent: Boolean, onLongPress: () -> Unit, onDoubleClick: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Stable per message: the same voice note scrolling back in finds the player it left
    // playing (see VoicePlayback), and its length in VoiceNoteDurationCache.
    val playbackKey = remember(voiceContent.content) { "${voiceContent.content.length}:${voiceContent.content.hashCode()}" }
    var isPlaying by remember(playbackKey) { mutableStateOf(false) }
    var isLoading by remember(playbackKey) { mutableStateOf(false) }
    var durationMs by remember(playbackKey) { mutableStateOf(0) }
    var isReady by remember(playbackKey) { mutableStateOf(false) }
    var mediaPlayer by remember(playbackKey) { mutableStateOf<android.media.MediaPlayer?>(null) }
    var tempFile by remember(playbackKey) { mutableStateOf<java.io.File?>(null) }

    // The length without a player (iOS 961fc05a `VoiceNoteInfoCache`, audit 2026-11-25 B9): read
    // from the note's own packets off the main thread, once per note. The audio is written to a
    // file and a player made only on Play, so a bubble scrolling by costs nothing.
    LaunchedEffect(playbackKey) {
        if (mediaPlayer != null) return@LaunchedEffect
        val length = withContext(Dispatchers.Default) {
            com.kachat.app.util.VoiceNoteReading.run {
                com.kachat.app.util.VoiceNoteDurationCache.durationMs("one:$playbackKey") {
                    runCatching {
                        val bytes = android.util.Base64.decode(VoiceMessage.base64Payload(voiceContent), android.util.Base64.DEFAULT)
                        com.kachat.app.util.WebMOpusPartsDecoder.durationMs(listOf(bytes))
                    }.getOrDefault(0L)
                }
            }
        }
        if (mediaPlayer == null && length > 0) durationMs = length.toInt()
        isReady = true
    }

    DisposableEffect(playbackKey) {
        val adopted = VoicePlayback.adopt(playbackKey)
        if (adopted != null) {
            val (player, file) = adopted
            tempFile = file
            player.setOnCompletionListener {
                isPlaying = false
                VoicePlayback.stopped(player)
            }
            durationMs = runCatching { player.duration }.getOrDefault(0)
            isReady = true
            isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
            mediaPlayer = player
            // still playing: this bubble's button is the one another note or a call resets
            if (isPlaying) VoicePlayback.start(context, player) { isPlaying = false }
        }
        onDispose {
            val player = mediaPlayer
            mediaPlayer = null
            // A note still playing when the bubble scrolls out keeps playing; anything else is
            // released here as before.
            if (player != null && runCatching { player.isPlaying }.getOrDefault(false)) {
                VoicePlayback.detach(playbackKey, player, tempFile)
            } else {
                player?.let {
                    runCatching { it.release() }
                    VoicePlayback.stopped(it)
                }
                tempFile?.delete()
            }
            tempFile = null
        }
    }

    // Play: the audio is written and its player prepared off the main thread, then it plays.
    fun play() {
        mediaPlayer?.let { player ->
            if (VoicePlayback.start(context, player) { isPlaying = false }) isPlaying = true
            return
        }
        if (isLoading) return
        isLoading = true
        scope.launch {
            var file: java.io.File? = null
            var player: android.media.MediaPlayer? = null
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val bytes = android.util.Base64.decode(VoiceMessage.base64Payload(voiceContent), android.util.Base64.DEFAULT)
                    // by its bytes, never the type its sender names (iOS 3404f8b7)
                    if (!com.kachat.app.util.ReceivedAudioCheck.isPlayable(bytes)) throw java.io.IOException("Unreadable audio")
                    val written = java.io.File(context.cacheDir, "voice_playback_${System.nanoTime()}.webm")
                    file = written
                    written.writeBytes(bytes)
                    android.media.MediaPlayer().apply {
                        player = this
                        setDataSource(written.absolutePath)
                        prepare()
                    }
                }
                prepared.setOnCompletionListener {
                    isPlaying = false
                    VoicePlayback.stopped(prepared)
                }
                tempFile = file
                mediaPlayer = prepared
                prepared.duration.takeIf { it > 0 }?.let { durationMs = it }
                isReady = true
                if (VoicePlayback.start(context, prepared) { isPlaying = false }) isPlaying = true
            } catch (e: Exception) {
                // scrolled away mid-load (cancelled) or the audio didn't read
                if (e !is kotlinx.coroutines.CancellationException) {
                    android.util.Log.e("AudioBubble", "Could not prepare voice message for playback", e)
                }
                if (mediaPlayer == null || mediaPlayer !== player) {
                    player?.let { runCatching { it.release() } }
                    file?.delete()
                }
                if (e is kotlinx.coroutines.CancellationException) throw e
            } finally {
                isLoading = false
            }
        }
    }

    Surface(
        color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress, onDoubleClick = onDoubleClick)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .widthIn(min = 150.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                enabled = isReady && !isLoading,
                onClick = {
                    val player = mediaPlayer
                    if (isPlaying && player != null) {
                        runCatching { player.pause() }
                        isPlaying = false
                        VoicePlayback.stopped(player)
                    } else {
                        play()
                    }
                },
                modifier = Modifier.size(32.dp)
            ) {
                if (isLoading) {
                    CircularProgressIndicator(color = KaspaTeal, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(
                        if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = stringResource(if (isPlaying) R.string.kpui_pause else R.string.kpui_play),
                        tint = if (isReady) KaspaTeal else LocalAppColors.current.textSecondary
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isReady && durationMs > 0 && com.kachat.app.util.ReceivedAudioCheck.isShownLength(durationMs.toLong())) VoiceMessage.formatBubbleDuration(durationMs) else "...", // "00:14", as iOS's AudioBubble
                color = LocalAppColors.current.textPrimary,
                fontSize = 13.sp
            )
        }
    }
}

/**
 * A voice note that lives in a local file - one someone sent through their Nextcloud (K Android
 * before 5.6, K Desktop), downloaded from its share. The same play button, waveform glyph and
 * duration as [AudioBubble], and the same sent/received colours, so an on-chain and a Nextcloud
 * voice note look and play alike. The file belongs to the
 * preview cache and is not deleted here.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AudioFileBubble(file: java.io.File, isSent: Boolean, onLongPress: () -> Unit, onDoubleClick: () -> Unit = {}) {
    val context = LocalContext.current
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableStateOf(0) }
    var isReady by remember { mutableStateOf(false) }
    var mediaPlayer by remember { mutableStateOf<android.media.MediaPlayer?>(null) }
    var isPreparing by remember { mutableStateOf(false) }
    // Stable per file: the same note scrolling back in finds the player it left playing.
    val playbackKey = "file:${file.absolutePath}"

    // A player made and prepared; [then] runs once it is ready. Only on Play now, or when the
    // file's length can't be read without one: every bubble scrolling into view used to set up a
    // native player and decoder for a note nobody played (audit 2026-11-25 R8, as AudioBubble).
    fun preparePlayer(then: (android.media.MediaPlayer) -> Unit) {
        if (mediaPlayer != null || isPreparing) return
        try {
            val player = android.media.MediaPlayer()
            player.setDataSource(file.absolutePath)
            player.setOnPreparedListener {
                isPreparing = false
                durationMs = it.duration
                isReady = true
                then(it)
            }
            player.setOnCompletionListener {
                isPlaying = false
                VoicePlayback.stopped(player)
            }
            player.setOnErrorListener { _, _, _ ->
                isPreparing = false
                false
            }
            isPreparing = true
            player.prepareAsync()
            mediaPlayer = player
        } catch (e: Exception) {
            isPreparing = false
            android.util.Log.e("AudioFileBubble", "Could not prepare voice note for playback", e)
        }
    }

    DisposableEffect(file.absolutePath) {
        val adopted = VoicePlayback.adopt(playbackKey)
        if (adopted != null) {
            val (player, _) = adopted
            player.setOnCompletionListener {
                isPlaying = false
                VoicePlayback.stopped(player)
            }
            durationMs = runCatching { player.duration }.getOrDefault(0)
            isReady = true
            isPlaying = runCatching { player.isPlaying }.getOrDefault(false)
            mediaPlayer = player
            if (isPlaying) VoicePlayback.start(context, player) { isPlaying = false }
        }
        onDispose {
            val player = mediaPlayer
            mediaPlayer = null
            isPreparing = false
            if (player != null && runCatching { player.isPlaying }.getOrDefault(false)) {
                VoicePlayback.detach(playbackKey, player, null)
            } else {
                player?.let {
                    runCatching { it.release() }
                    VoicePlayback.stopped(it)
                }
            }
        }
    }
    // The length from the file's header, off the main thread and cached; a file whose header
    // doesn't say gets a player to ask, as before.
    LaunchedEffect(file.absolutePath) {
        if (isReady) return@LaunchedEffect
        val cacheKey = "$playbackKey:${file.length()}:${file.lastModified()}"
        val known = withContext(Dispatchers.IO) {
            com.kachat.app.util.VoiceNoteDurationCache.durationMs(cacheKey) {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                } catch (e: Exception) {
                    0L
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }
        if (isReady) return@LaunchedEffect
        if (known > 0L) {
            durationMs = known.toInt()
            isReady = true
        } else {
            preparePlayer { }
        }
    }

    Surface(
        color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress, onDoubleClick = onDoubleClick)
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .widthIn(min = 150.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                enabled = isReady,
                onClick = {
                    val player = mediaPlayer
                    if (player == null) {
                        preparePlayer { prepared ->
                            if (VoicePlayback.start(context, prepared) { isPlaying = false }) isPlaying = true
                        }
                        return@IconButton
                    }
                    if (isPreparing) return@IconButton
                    if (isPlaying) {
                        player.pause()
                        isPlaying = false
                        VoicePlayback.stopped(player)
                    } else if (VoicePlayback.start(context, player) { isPlaying = false }) {
                        isPlaying = true
                    }
                },
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = stringResource(if (isPlaying) R.string.kpui_pause else R.string.kpui_play),
                    tint = if (isReady) KaspaTeal else LocalAppColors.current.textSecondary
                )
            }
            Spacer(Modifier.width(8.dp))
            Icon(Icons.Default.GraphicEq, contentDescription = null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = if (isReady && com.kachat.app.util.ReceivedAudioCheck.isShownLength(durationMs.toLong())) VoiceMessage.formatBubbleDuration(durationMs) else "...", // "00:14", as iOS's AudioBubble
                color = LocalAppColors.current.textPrimary,
                fontSize = 13.sp
            )
        }
    }
}

/**
 * Small in-memory cache of already-decoded chat-photo bitmaps, keyed by the message's raw base64
 * content string - avoids re-decoding on every recomposition/scroll-back-into-view for a photo
 * that's already been shown once. Sized like iOS's equivalent `thumbnailCache` (24MB).
 */
private val incomingPhotoBitmapCache = object : android.util.LruCache<String, android.graphics.Bitmap>(24 * 1024 * 1024) {
    override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
}

/**
 * Bounds how many photo decodes run at once. Without this, opening a chat with many photos -
 * especially scrolling straight to the bottom of a long history, as happens when a notification
 * tap opens straight into a photo-heavy chat - decoded every visible bubble's bitmap at once. Each
 * decode is cheap individually, but a burst of them can still contend with the main thread's own
 * layout/scroll work for CPU time on a busy launch. Matches iOS's `ImageDecodeLimiter`.
 */
private val incomingPhotoDecodeLimiter = Semaphore(3)

/**
 * Decodes an incoming photo's raw bytes, trying [ImageDecoder] as a fallback if [BitmapFactory]
 * returns null. Both platforms only ever send plain JPEG chat photos now (see
 * `ImagePrep.prepareForChatMessage`'s doc comment for why AVIF was tried and removed), so this is
 * mostly future-proofing/defense-in-depth for any other format that could reach this decode path -
 * `ImageDecoder` has occasionally succeeded where `BitmapFactory` fails on the same bytes on some
 * OEM builds.
 */
private fun decodeIncomingPhotoBitmap(bytes: ByteArray): android.graphics.Bitmap? =
    // Size-capped: the sender chooses the dimensions the image claims (see SafeBitmapDecode).
    com.kachat.app.util.SafeBitmapDecode.decode(bytes)

/**
 * One's own photo, decoded before its bubble shows, so that's what flies in and not the placeholder (iOS fb6829bf
 * `MediaFile.prime`). [envelope] is the photo's message as sent; the bubble finds it by its content, whatever its id.
 */
internal suspend fun primeSentPhoto(envelope: String, bytes: ByteArray) {
    // only ever a head start: nothing here may stop the send
    val content = runCatching { ImageMessage.parseOrNull(envelope)?.content }.getOrNull() ?: return
    if (runCatching { incomingPhotoBitmapCache.get(content) }.getOrNull() != null) return
    val bitmap = withContext(Dispatchers.Default) { runCatching { decodeIncomingPhotoBitmap(bytes) }.getOrNull() } ?: return
    runCatching { incomingPhotoBitmapCache.put(content, bitmap) }
}

/**
 * A photo message bubble — decodes the embedded base64 image to a [Bitmap] once, renders it inline
 * capped to a max width, and opens a tap-to-dismiss full-screen viewer on tap. Same interaction
 * contract as [AudioBubble] (long-press for the context menu, double-click to reply).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageBubble(
    imageContent: VoiceMessageContent,
    isSent: Boolean,
    onLongPress: () -> Unit,
    onDoubleClick: () -> Unit = {},
    photosBlocked: Boolean = false,
    senderDisplayName: String = "",
    /** The message's txId: a held photo tapped open stays open while K runs ([HeldPhotoReveals]). */
    txId: String = "",
) {
    // Held behind Tap to View (iOS 2251f15c `HeldPhotoTile`, a fixed 220 x 160): until tapped it
    // skips decoding the bitmap entirely, matching the "don't auto-render" intent, not just "don't
    // show" - see ChatRepository.photosUnlockAt.
    if (photosBlocked && !HeldPhotoReveals.isRevealed(txId)) {
        HeldPhotoTile(senderDisplayName, 220.dp, 160.dp) { HeldPhotoReveals.reveal(txId) }
        return
    }

    var showFullScreen by remember { mutableStateOf(false) }
    val cachedBitmap = remember(imageContent.content) { incomingPhotoBitmapCache.get(imageContent.content) }
    var isDecoding by remember(imageContent.content) { mutableStateOf(cachedBitmap == null) }
    // Decoded off the main thread and rate-limited (see incomingPhotoDecodeLimiter's doc comment)
    // - this used to be a plain `remember(imageContent.content) { ... }`, which runs its block
    // synchronously during composition on the main thread. Opening a chat with many photos at
    // once (e.g. scrolling straight to the bottom via a notification tap) decoded every visible
    // bubble's bitmap inline, one after another, blocking Compose's own layout/draw pass for as
    // long as all of them took combined - a guaranteed freeze, not just a contention risk.
    val bitmap by produceState<android.graphics.Bitmap?>(initialValue = cachedBitmap, key1 = imageContent.content) {
        if (value != null) {
            isDecoding = false
            return@produceState
        }
        value = incomingPhotoDecodeLimiter.withPermit {
            withContext(Dispatchers.Default) {
                incomingPhotoBitmapCache.get(imageContent.content)?.let { return@withContext it }
                try {
                    val bytes = android.util.Base64.decode(ImageMessage.base64Payload(imageContent), android.util.Base64.DEFAULT)
                    decodeIncomingPhotoBitmap(bytes)?.also {
                        incomingPhotoBitmapCache.put(imageContent.content, it)
                    }
                } catch (e: Exception) {
                    android.util.Log.e("ImageBubble", "Could not decode photo message", e)
                    null
                }
            }
        }
        isDecoding = false
    }
    // A real GIF within the play limits plays, in the bubble and full screen (iOS d7c56280
    // AnimatedImageView, 5b7c772c isSafeToAnimate: whatever MIME type it was sent as, at most
    // 1,024 px and 300 frames). Anything else - animated WebP / PNG included - keeps its still.
    // Worked out once per message (SafeGifBytes), not on every scroll back into view (audit
    // 2026-11-25 R7).
    val animatedGif by produceState<ByteArray?>(initialValue = null, key1 = imageContent.content) {
        value = withContext(Dispatchers.Default) {
            SafeGifBytes.get(imageContent.content) {
                val payload = ImageMessage.base64Payload(imageContent)
                // "R0lGOD" is "GIF8" in base64: nothing else is a GIF, so nothing else is decoded here.
                if (!payload.startsWith("R0lGOD")) return@get null
                runCatching { android.util.Base64.decode(payload, android.util.Base64.DEFAULT) }.getOrNull()
                    ?.takeIf { com.kachat.app.util.GifPrep.isSafeToAnimate(it) }
            }
        }
    }

    if (isDecoding) {
        Surface(
            color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.size(width = 220.dp, height = 160.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
            }
        }
        return
    }

    // A plain local val snapshot — `bitmap` itself is a delegated property (`by produceState`),
    // so Kotlin can't smart-cast it to non-null below just from the `== null` check on this line;
    // each read of a delegated property calls its getValue() again, and the compiler can't prove
    // it won't return a different (possibly null) value between the check and later reads.
    val resolvedBitmap = bitmap
    if (resolvedBitmap == null) {
        Surface(
            color = if (isSent) LocalAppColors.current.outgoingBubble else LocalAppColors.current.incomingBubble,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress, onDoubleClick = onDoubleClick)
        ) {
            Text(
                text = stringResource(R.string.photo_unavailable),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                color = if (isSent) LocalAppColors.current.onOutgoingBubble else LocalAppColors.current.textPrimary,
                fontWeight = FontWeight.Bold
            )
        }
        return
    }

    Surface(
        color = Color.Transparent,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .widthIn(max = 220.dp)
            .combinedClickable(onClick = { showFullScreen = true }, onLongClick = onLongPress, onDoubleClick = onDoubleClick)
    ) {
        val gif = animatedGif
        if (gif != null) {
            AnimatedGifImage(
                data = gif,
                still = resolvedBitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.photo_message),
                modifier = Modifier.clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.FillWidth,
                // the full-screen viewer plays it meanwhile: one decode loop, not two (R7)
                paused = showFullScreen,
                alreadyChecked = true,
            )
        } else {
            Image(
                bitmap = resolvedBitmap.asImageBitmap(),
                contentDescription = stringResource(R.string.photo_message),
                modifier = Modifier.clip(RoundedCornerShape(16.dp)),
                contentScale = ContentScale.FillWidth
            )
        }
    }

    if (showFullScreen) {
        Dialog(onDismissRequest = { showFullScreen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(LocalAppColors.current.background)
                    .clickable { showFullScreen = false },
                contentAlignment = Alignment.Center
            ) {
                // A GIF plays here too (iOS d7c56280 ZoomableImageView animatedData).
                val gif = animatedGif
                if (gif != null) {
                    AnimatedGifImage(
                        data = gif,
                        still = resolvedBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.photo_message_full_screen),
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.Fit,
                        alreadyChecked = true,
                    )
                } else {
                    Image(
                        bitmap = resolvedBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.photo_message_full_screen),
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.Fit
                    )
                }
            }
        }
    }
}

/**
 * Your Usernames, from Wallet's card (iOS 518fdc8c: `YourDomainsCard` opens
 * `KachatLiveDomainsTab`, titled Your Usernames). The account's .kachat names - each opens its
 * page, to renew, list, transfer or set as primary; Claim a Username opens the Usernames tab.
 * Every other name service (KNS's .kas, dotk's .k, Kaspa Names' .kaspa) is gone since 2026-11-23
 * (owner's call).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun YourUsernamesScreen(viewModel: WalletViewModel, onBack: () -> Unit) {
    val walletAddress by viewModel.address.collectAsState()
    // A name opened from the list: its page (iOS 148a5331).
    var selectedKachat by remember { mutableStateOf<com.kachat.app.services.kachatnames.NameInfo?>(null) }

    selectedKachat?.let { info ->
        AboveDock { KachatLiveNameDetailScreen(info, onBack = { selectedKachat = null }) }
        return
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under the dock, as iOS's list runs on under its tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.names54_your_usernames), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            KachatLiveDomainsTab(
                walletAddress = walletAddress ?: "",
                onOpen = { selectedKachat = it },
                onInscribe = { KachatDeepLink.pendingTab.value = true },
            )
        }
    }
}

/** The teal name card: the name, and an optional corner badge (a .kachat name's Listed or
 *  Expired) - iOS DomainNameCardView. */
@Composable
fun DomainNameCard(
    title: String,
    badge: String? = null,
    modifier: Modifier = Modifier,
    /** A small line in the bottom-right corner (Your Domains > .kachat: when it expires, iOS 72b7dc7). */
    footnote: String? = null,
    /** The badge is a warning (an expired name in grace): red, with a warning sign, so it isn't
     *  missed (iOS b49a021d `badgeIsWarning`, owner 2026-11-27). */
    badgeIsWarning: Boolean = false,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(100.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(KaspaTeal),
        contentAlignment = Alignment.Center
    ) {
        Text(
            title,
            color = Color.Black,
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 20.dp)
        )
        if (badge != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(if (badgeIsWarning) LocalAppColors.current.danger else Color.Black.copy(alpha = 0.35f))
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                // iOS "exclamationmark.triangle.fill"
                if (badgeIsWarning) {
                    Icon(Icons.Filled.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                }
                Text(
                    badge,
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
        }
        if (footnote != null) {
            Text(
                footnote,
                color = Color.Black.copy(alpha = 0.65f),
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(start = 14.dp, end = 14.dp, bottom = 10.dp)
            )
        }
    }
}


/**
 * Every address of this account (iOS 6333dd3 ManageAddressesView), reached from Profile > Manage
 * Addresses: the chatting address first, then the spending addresses, each with its balance and
 * whether it was used, a "generate new address" action, rename, QR, hide. Which address a send
 * comes from is picked on the send screen itself (From), so there is no "primary" here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManageAddressesScreen(
    viewModel: WalletViewModel,
    onBack: () -> Unit,
    onNavigateToTxHistory: (Int) -> Unit = {},
    /** The chatting address's own screen (history, UTXOs, Domains, Send / Receive). */
    onOpenChattingAddress: () -> Unit = {},
    onNavigateToVisibility: () -> Unit = {},
    settingsViewModel: com.kachat.app.viewmodels.SettingsViewModel = hiltViewModel(),
    /** A regular address handed out here (Copy, Generate Non-Quantum Address) is watched for kUSDT
     *  like Receive's (iOS 961fc05a, audit 2026-11-25 M2). */
    tokenViewModel: com.kachat.app.viewmodels.TokenViewModel = hiltViewModel(),
) {
    val addresses by viewModel.manageAddresses.collectAsState()
    val chattingAddress by viewModel.address.collectAsState()
    val walletOnly by com.kachat.app.services.WalletOnly.on.collectAsState()
    // Null until the chatting balance has answered: "--", never "0 KAS" (iOS 83806b3d).
    val knownChattingSompi by viewModel.knownChattingSompi.collectAsState()
    val loading by viewModel.manageAddressesLoading.collectAsState()
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var qrAddress by remember { mutableStateOf<String?>(null) }
    /** The cards' ⋮ panel (iOS e36493c5; a half sheet before). */
    val cardMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    val isDiscoveringAddresses by viewModel.discoveringAddresses.collectAsState()
    /** Generate is working: the floating button spins (iOS `isGenerating`). */
    var isGeneratingAddress by remember { mutableStateOf(false) }
    val discoveryProgress by viewModel.spendingDiscoveryProgress.collectAsState()
    /** A card's Send: Send Kaspa from that address (iOS 824a30bb `sendTarget`). */
    var sendTarget by remember { mutableStateOf<com.kachat.app.services.WalletService.SpendingAddressEntry?>(null) }
    // Each address's Received switch and the cards' Notifies / Silent tags (iOS b2d6775c, owner
    // 2026-11-28): notifications and Address Activity on, the spending switch for a spending
    // address, and the address's own switch.
    val receiveMuted by viewModel.receiveMutedAddresses.collectAsState()
    val notificationsOn by settingsViewModel.notificationsEnabled.collectAsState()
    val addressActivityOn by settingsViewModel.addressActivityNotificationsEnabled.collectAsState()
    val spendingNotifyOn by settingsViewModel.spendingReceiveNotifications.collectAsState()
    val receiveSwitchOn: (String) -> Boolean = { address -> address.lowercase() !in receiveMuted }
    val ringsOnReceive: (String, Boolean) -> Boolean = { address, isChatting ->
        com.kachat.app.services.AddressActivityNotifier.ringsOnReceive(
            featureOn = notificationsOn && addressActivityOn,
            addressSwitchOn = receiveSwitchOn(address),
            isChatting = isChatting,
            spendingOn = spendingNotifyOn,
        )
    }
    // the signed-in wallet's switches (another account's after a switch)
    LaunchedEffect(chattingAddress) { viewModel.reloadReceiveSwitches() }
    /** The Chatting Address card's Send and Receive. */
    var showChattingSend by remember { mutableStateOf(false) }
    var showChattingReceive by remember { mutableStateOf(false) }
    /** Kaspa another wallet left on addresses of the same words, and its move's Review (iOS 79dc29e8). */
    val otherFunds by viewModel.otherWallet.found.collectAsState()
    var showOtherWalletMove by remember { mutableStateOf(false) }
    val pullRefreshState = rememberPullToRefreshState()

    val domainOwningAddresses by viewModel.domainOwningAddresses.collectAsState()
    // Quantum-safe rows whose key a spend has put on chain (their shield is off for good).
    val quantumSpentAddresses by viewModel.quantumSpentAddresses.collectAsState()
    // The spending addresses under the chatting address: unused ones first, newest first - so a
    // freshly generated address lands right under the chatting address - then the used ones in
    // number order (iOS 7abc06e, from KaChat Wallet). One still being checked counts as unused
    // until its check says otherwise.
    val visibleAddresses = remember(addresses) {
        addresses.filterNot { it.hidden }.sortedWith(
            compareBy<com.kachat.app.services.WalletService.SpendingAddressEntry> { it.everUsed || it.balanceSompi > 0 }
                .thenBy { if (it.everUsed || it.balanceSompi > 0) it.index else -it.index }
        )
    }
    /** A row's ⋮ > Send to Chatting Address: Send Kaspa from that address, the Chatting Address
     *  filled in as the recipient (iOS 5b7c772c `sendToChattingTarget`). */
    var sendToChattingTarget by remember { mutableStateOf<com.kachat.app.services.WalletService.SpendingAddressEntry?>(null) }
    /** The slots Manage kUSDT lists: they always show here, so Hide refuses them (iOS 5b7c772c). */
    var kusdtListed by remember { mutableStateOf<Set<Int>>(emptySet()) }
    // The spending row whose swipe-to-hide is open: one at a time, closed when the list scrolls
    // (as Chats' rows).
    val addressListState = rememberLazyListState()
    var openSwipeRow by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(addressListState.isScrollInProgress) {
        if (addressListState.isScrollInProgress) openSwipeRow = null
    }
    val swipeHaptic = com.kachat.app.util.rememberHaptics()

    LaunchedEffect(Unit) {
        viewModel.loadManageAddresses()
        // its own coroutine: the Used / Unused probes don't wait on Trestly (audit #19)
        viewModel.showKusdtListedAddresses()
        kusdtListed = viewModel.kusdtListedSpendingIndices()
    }
    // Coins moved on this account's own addresses: the list again, a second after the last such change, and one more
    // time after a load still running - only while on screen (showing again loads) and never for Cold Storage's or a
    // multisig's coins (iOS 1c54aa68 `reloadAfterActivity`, audit 2026-12-10-2 M7).
    val manageAddressesRunning = rememberScreenRunning()
    val latestManageAddresses by rememberUpdatedState(addresses)
    LaunchedEffect(manageAddressesRunning) {
        if (!manageAddressesRunning) return@LaunchedEffect
        val due = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
        launch {
            viewModel.ownAddressUtxoActivity.collect { posted ->
                if (com.kachat.app.util.CoinActivityFilter.concernsManageAddresses(
                        posted, latestManageAddresses.map { it.address }, viewModel::isOwnHotAddress,
                    )
                ) due.trySend(Unit)
            }
        }
        // the receive event with no addresses named: always (iOS `.ownAddressActivity`)
        launch { viewModel.ownAddressActivity.collect { due.trySend(Unit) } }
        while (true) {
            due.receive()
            // a newer change restarts the wait
            while (kotlinx.coroutines.withTimeoutOrNull(1_000L) { due.receive() } != null) Unit
            viewModel.loadManageAddressesAndAwait()
        }
    }

    // Pull-to-refresh owns its spinner end-to-end (same pattern as the Profile and Domains
    // screens): await the refresh, then dismiss. NEVER keyed off manageAddressesLoading — that
    // flag only flips on the empty-list initial load (a warm pull leaves it false the whole
    // time, so a spinner waiting on it spun forever) and is also driven by background reloads,
    // which must not surface or dismiss the pull indicator.
    //
    // Pulling down is Discover Addresses (iOS 824a30bb, owner 2026-11-26: its own button is gone):
    // it scans for every address holding a balance or a username, then reloads, as the Wallet
    // tab's pull does. The spinner stays until the scan is done, and a toast says what it found.
    LaunchedEffect(pullRefreshState.isRefreshing) {
        if (pullRefreshState.isRefreshing) {
            var answered: Int? = null
            // another wallet's addresses of the same words too (iOS 79dc29e8)
            kotlinx.coroutines.coroutineScope {
                val otherLook = async { viewModel.otherWallet.look(asks = false) }
                awaitManageAddressesDiscovery(viewModel) { answered = it }
                otherLook.await()
            }
            answered?.let { count ->
                // A balance read failed: the scan stopped short, so never "nothing found" (iOS f5def5c8). K's own scan only: the
                // other wallet's look failing isn't the network's word on this one (iOS 38e3570e)
                if (count == com.kachat.app.services.SpendingAddressDiscovery.BALANCES_UNAVAILABLE) {
                    IosToasts.error(context.getString(R.string.send_failure_network_hint))
                    return@let
                }
                // One string per plural form, translated (audit 2026-11-24 #34, #36).
                IosToasts.show(
                    if (count == 0 && viewModel.otherWallet.found.value?.movable?.isNotEmpty() == true) context.getString(R.string.s561_discovered)
                    else if (count == 0) context.getString(R.string.names54_no_addresses_balance_or_username_found)
                    else if (count == 1) context.getString(R.string.names54_found_one_address_balance_username)
                    else context.getString(R.string.names54_found_n_addresses_balance_username, count)
                )
            }
            pullRefreshState.endRefresh()
        }
    }

    /** iOS hideAddress, for the ⋮'s Hide Address and the swipe. */
    val hideAddress: (com.kachat.app.services.WalletService.SpendingAddressEntry) -> Unit = hide@{ entry ->
        // On Manage kUSDT's list: it stays here (iOS 5b7c772c).
        if (entry.index in kusdtListed) {
            IosToasts.show(context.getString(R.string.kusdt_listed_stays_here))
            return@hide
        }
        // Any address, funded too - it comes back from Address Visibility (iOS 245a5d2).
        viewModel.setManageAddressHidden(entry.index, true) { ok ->
            if (ok) IosToasts.show(context.getString(R.string.address_hidden_re_enable_it_in_address))
            else IosToasts.show(context.getString(R.string.this_address_cant_be_hidden))
        }
    }

    /** Hide Empty Used Addresses is reading balances (iOS 01fb2214 `isHidingEmpty`). */
    var isHidingEmpty by remember { mutableStateOf(false) }
    val hideEmptyScope = rememberCoroutineScope()
    /** Address Actions > Hide Empty Used Addresses (iOS 01fb2214, owner 2026-12-15): every used address on the list that
     *  holds nothing, at once ([WalletViewModel.hideEmptyUsedAddresses]). */
    val hideEmptyUsed: () -> Unit = hide@{
        if (isHidingEmpty) return@hide
        isHidingEmpty = true
        hideEmptyScope.launch {
            try {
                when (val result = viewModel.hideEmptyUsedAddresses()) {
                    null -> Unit
                    WalletViewModel.HideEmptyUsed.Unreachable -> IosToasts.error(context.getString(R.string.a1c54_cov_couldnt_reach_network))
                    is WalletViewModel.HideEmptyUsed.Done -> when {
                        result.count == 0 -> IosToasts.show(context.getString(if (result.checking) R.string.w56_still_checking_used else R.string.w56_no_empty_used))
                        else -> {
                            val count = context.getString(R.string.w56_addresses_hidden, result.count)
                            IosToasts.show(if (result.checking) count + " " + context.getString(R.string.w56_some_still_checked) else count)
                        }
                    }
                }
            } finally {
                isHidingEmpty = false
            }
        }
    }

    /** The floating +'s choice: a regular address or a quantum-resistant one, each chosen on purpose
     *  (iOS 5b7c772c `generateNew(quantum:)`). */
    val generateNew: (Boolean) -> Unit = { quantum ->
        isGeneratingAddress = true
        viewModel.generateNewSpendingAddress(quantum = quantum) { index ->
            isGeneratingAddress = false
            // A new regular address is about to be handed out: watched for kUSDT like
            // Receive's (M2). Quantum addresses never hold tokens.
            if (!quantum && index != null) viewModel.spendingAddressAt(index)?.let { tokenViewModel.noteReceiveAddressShown(it) }
            // The chain-local number, never the raw public index (1000000+ for a quantum slot).
            if (index != null) IosToasts.show(context.getString(R.string.address_number_is_ready, com.kachat.app.services.WalletManager.addressNumber(index)))
            else IosToasts.error(context.getString(R.string.could_not_check_addresses_try_again_when))
        }
    }

    /** Its Received notification off or on (iOS b2d6775c). */
    val receiveItem: (String, Boolean) -> com.kachat.app.ui.components.FloatingActionItem = { address, isChatting ->
        receiveSwitchItem(
            context,
            on = receiveSwitchOn(address),
            ringsNow = ringsOnReceive(address, isChatting),
            isChatting = isChatting,
        ) { on ->
            viewModel.setAddressReceiveNotify(address, on)
            swipeHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
        }
    }

    /** What an address's ⋮ offers: what isn't on the card itself (iOS e36493c5 `moreItems`). */
    val moreItems: (com.kachat.app.services.WalletService.SpendingAddressEntry) -> List<com.kachat.app.ui.components.FloatingActionItem> = { entry ->
        listOfNotNull(
            if (entry.balanceSompi > 0L) com.kachat.app.ui.components.FloatingActionItem(
                context.getString(com.kachat.app.services.WalletOnly.word(R.string.send_to_chatting_address)), Icons.Default.ArrowCircleUp,
                hint = context.getString(com.kachat.app.services.WalletOnly.word(R.string.moves_kaspa_to_your_chatting_address)), showsHint = true,
            ) { sendToChattingTarget = entry } else null,
            receiveItem(entry.address, false),
            // As unchecking it in Address Visibility. Any address, funded too: it comes back from
            // there (iOS 245a5d2).
            com.kachat.app.ui.components.FloatingActionItem(
                context.getString(R.string.hide_address), Icons.Default.VisibilityOff,
                hint = context.getString(R.string.removes_it_from_this_list_re_enable), showsHint = true,
            ) { hideAddress(entry) },
        )
    }

    val dockInset = LocalDockInset.current
    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under the dock, as iOS's list runs on under its tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.manage_addresses), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                },
                // Address Visibility is in Address Actions (iOS 47463893, owner 2026-12-17; at the top right since 2026-11-26)
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                // Same fix as PortfolioScreen: an idle PullToRefreshContainer "hides" by
                // translating one full container-height above its own position via graphicsLayer,
                // and graphicsLayer translation does NOT clip. On screens whose pull Box is the
                // first child under the Scaffold padding, that resting gray circle lands in the
                // top-app-bar band and the opaque app bar draws over it. clipToBounds keeps the
                // indicator inside this Box: invisible at rest, revealed by a real pull.
                .clipToBounds()
                .nestedScroll(pullRefreshState.nestedScrollConnection)
        ) {
        // iOS `addressesTabContent`: a plain List on the screen's own background - the account
        // summary edge to edge (20 in), the Notify switch as a plain row, then the chatting
        // address and the spending addresses as glass cards 16 in, 6 above and below each.
        LazyColumn(
            state = addressListState,
            modifier = Modifier.fillMaxSize(),
        ) {
            // The total is everything this account holds: the chatting address and every spending
            // address, hidden ones too (iOS 245a5d2) - in the same card as an address's own page,
            // with its worth in your currency on mainnet; a dash until it's known (iOS 5b7c772c
            // `accountSummary`). Notify on receive moved to Settings > Notifications > Wallet.
            item {
                val known = knownChattingSompi
                if (known != null) {
                    // what makes it up, under it (iOS 09c9e601, owner 2026-11-28): the
                    // Chatting Address, then the rest
                    // nil while any spending address's balance is unknown: the Total and
                    // Spending read "--", never a partial sum (iOS e0ecf6ec, audit 2026-11-29)
                    val spendingSum = com.kachat.app.viewmodels.knownSpendingSompi(addresses)
                    if (spendingSum != null) {
                        KaspaAddressBalanceCard(
                            label = stringResource(R.string.total_balance),
                            sompi = com.kachat.app.services.explorer.ExplorerMath.add(known, spendingSum),
                            // none on a wallet-only account (iOS 5.6 `accountSummary`)
                            parts = if (walletOnly) emptyList() else listOf(
                                stringResource(R.string.wallet_chatting) to known,
                                stringResource(R.string.wallet_spending) to spendingSum,
                            ),
                        )
                    } else {
                        AddressBalanceCard(label = stringResource(R.string.total_balance), amount = "-- ${KaspaUnit.symbol}", detail = null)
                    }
                } else {
                    AddressBalanceCard(label = stringResource(R.string.total_balance), amount = "-- ${KaspaUnit.symbol}", detail = null)
                }
            }
            otherFunds?.takeIf { !it.isNothing }?.let { funds ->
                item { OtherWalletCard(funds) { showOtherWalletMove = true } }
            }
            // While a pull-down scan runs: how far it is, under the Total Balance (iOS 824a30bb
            // `discoveryStatus`).
            val progressNow = discoveryProgress
            if (isDiscoveringAddresses && progressNow != null) {
                item { ManageAddressesDiscoveryStatus(progressNow) }
            }
            // The chatting address, first in the list, on the same card as the others (iOS
            // 824a30bb `chattingAddressRow`): no rename; it opens its own screen (history, UTXOs,
            // Usernames).
            val chatting = chattingAddress
            if (chatting != null) {
                item {
                    // The address people chat with is always used; a wallet-only account's is like any other, "Checking"
                    // while the chain hasn't said (iOS 5.6 `mainAddressIsUsed`).
                    var mainEverUsed by remember(chatting) { mutableStateOf<Boolean?>(null) }
                    LaunchedEffect(chatting, walletOnly) {
                        if (walletOnly && mainEverUsed == null) mainEverUsed = viewModel.addressEverUsed(chatting)
                    }
                    val mainUsed: Boolean? = if (!walletOnly || (knownChattingSompi ?: 0L) > 0L) true else mainEverUsed
                    ManagedAddressCard(
                        name = com.kachat.app.services.accountString(R.string.chatting_address),
                        amount = managedKasAmount(knownChattingSompi),
                        canSend = (knownChattingSompi ?: 0L) > 0L,
                        used = when (mainUsed) {
                            true -> ManagedAddressUsed.USED
                            false -> ManagedAddressUsed.UNUSED
                            null -> ManagedAddressUsed.CHECKING
                        },
                        ownsUsername = chatting in domainOwningAddresses,
                        quantum = QuantumProtection.NOT_PROTECTED,
                        nameAccessory = {
                            // no chats on a wallet-only account (iOS 5.6)
                            if (!walletOnly) {
                                Icon(com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRightFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
                            }
                        },
                        detail = {
                            knownChattingSompi?.let { sompi ->
                                kaspaFiatText(sompi)?.let { Text(it, color = LocalAppColors.current.textSecondary, fontSize = 15.sp) }
                            }
                        },
                        onCopy = {
                            clipboardManager.setText(AnnotatedString(chatting))
                            showAddressCopiedToast(context, chatting)
                        },
                        onSend = { showChattingSend = true },
                        onReceive = { showChattingReceive = true },
                        rename = null,
                        // only its Received switch (iOS b2d6775c, owner 2026-11-28): it can't be
                        // hidden or sent to itself
                        more = ManagedAddressMore.Menu(cardMenu) { listOf(receiveItem(chatting, true)) },
                        notifies = ringsOnReceive(chatting, true),
                        onOpen = onOpenChattingAddress,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
            if (loading && addresses.isEmpty()) {
                item {
                    Box(modifier = Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) {
                        com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
                    }
                }
            } else if (visibleAddresses.isEmpty()) {
                // iOS `emptyState`.
                item {
                    Column(
                        // its last line ran under Address Actions on a small phone (iOS 8004db51)
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 40.dp).padding(top = 16.dp, bottom = 90.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Default.CreditCard, null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(40.dp))
                        Text(stringResource(R.string.no_spending_addresses), color = LocalAppColors.current.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            com.kachat.app.services.accountString(R.string.generate_one_below_to_start_sending_payments),
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                items(visibleAddresses, key = { it.index }) { entry ->
                    // Swipe left to hide (iOS 2026-11-22 `.swipeActions(edge: .trailing,
                    // allowsFullSwipe: true)`), like marking mail read: a partial swipe shows an
                    // orange Hide, a full swipe hides at once. The row springs back first, so a
                    // refused hide (kUSDT list) leaves it closed.
                    SwipeActionsRow(
                        key = entry.index,
                        openKey = openSwipeRow,
                        onOpenKeyChange = { openSwipeRow = it },
                        enabled = true,
                        leadingActions = emptyList(),
                        trailingActions = listOf(
                            SwipeAction(Icons.Filled.VisibilityOff, stringResource(R.string.hide), LocalAppColors.current.warning) {
                                swipeHaptic(com.kachat.app.util.IosHaptic.IMPACT_MEDIUM)
                                hideAddress(entry)
                            },
                        ),
                        trailingFullSwipe = true,
                    ) {
                        // Each address on a card like the Total Balance card (iOS 824a30bb
                        // `addressRow`): Copy, Send, Receive and Rename on it, the ⋮ keeps
                        // Send to Chatting Address and Hide, and the card opens the history.
                        // A row painted from the snapshot, or whose probe failed, isn't known
                        // to be unused: "Checking", never a guess (claiming "Unused" could
                        // invite address reuse). Pull to refresh re-checks.
                        val usedNow = entry.everUsed || entry.balanceSompi > 0
                        // a balance the read couldn't learn reads "--", never 0 (iOS e0ecf6ec)
                        val knownBalance = entry.balanceSompi.takeUnless { entry.balanceUnknown }
                        ManagedAddressCard(
                            name = entry.displayLabel,
                            amount = managedKasAmount(knownBalance),
                            canSend = entry.balanceSompi > 0L,
                            used = if (usedNow) ManagedAddressUsed.USED else if (entry.liveChecked) ManagedAddressUsed.UNUSED else ManagedAddressUsed.CHECKING,
                            ownsUsername = entry.address in domainOwningAddresses,
                            quantum = QuantumProtection.of(entry.isQuantum, entry.address.lowercase() in quantumSpentAddresses, entry.balanceSompi),
                            detail = {
                                knownBalance?.let { sompi ->
                                    kaspaFiatText(sompi)?.let { Text(it, color = LocalAppColors.current.textSecondary, fontSize = 15.sp) }
                                }
                            },
                            onCopy = {
                                clipboardManager.setText(AnnotatedString(entry.address))
                                // A copied address can be handed out for kUSDT like Receive's
                                // (audit 2026-11-25 M2). Quantum addresses never hold tokens.
                                if (!entry.isQuantum) tokenViewModel.noteReceiveAddressShown(entry.address)
                                // copied: given out, never handed out fresh again (iOS 7d3fc478, audit 2026-12-08-3 M14)
                                tokenViewModel.noteAddressHandedOut(entry.address)
                                showAddressCopiedToast(context, entry.address)
                            },
                            onSend = { sendTarget = entry },
                            onReceive = { qrAddress = entry.address },
                            // In place (iOS b49a021d, owner 2026-11-27), saved once when the
                            // rename ends (iOS d88891ea, audit 2026-11-27 L20), the row's label
                            // kept in step so the list and the address's page agree; empty goes
                            // back to "Address #n". No pop-up.
                            rename = InlineRename(current = entry.label ?: "", placeholder = entry.displayTitle) { text ->
                                viewModel.setManageAddressLabel(entry.index, text)
                            },
                            // The rest: Send to Chatting Address, its Received switch, Hide.
                            more = ManagedAddressMore.Menu(cardMenu) { moreItems(entry) },
                            notifies = ringsOnReceive(entry.address, false),
                            onOpen = { onNavigateToTxHistory(entry.index) },
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            item {
                // The last address scrolls clear of the dock the list runs under, and out from
                // under the floating button.
                Spacer(Modifier.height(16.dp + dockInset + 72.dp))
            }
        }

        // Hard guarantee on top of the clipToBounds above: the indicator is only ever composed
        // while a pull is actually in progress or a refresh is running. At rest (offset 0, not
        // refreshing) there is nothing to draw, so no layout quirk can park the gray circle
        // over the content again.
        if (pullRefreshState.verticalOffset > 0f || pullRefreshState.isRefreshing) {
            PullToRefreshContainer(
                state = pullRefreshState,
                modifier = Modifier.align(Alignment.TopCenter)
            )
        }

        // A row's Show QR Code: that address on the shared receive screen, in a sheet with Close
        // (iOS 5b7c772c SpendingAddressQRView). A quantum-resistant one says it's for Kaspa only.
        qrAddress?.let { address ->
            val qrEntry = addresses.firstOrNull { it.address == address }
            val quantum = qrEntry?.isQuantum == true
            QrPageSheet(onDismiss = { qrAddress = null }, white = false) {
                AddressReceivePage(dismiss = QrPageDismiss.CLOSE, onDismiss = { qrAddress = null }) {
                    AddressReceiveView(
                        title = stringResource(R.string.receive_kaspa),
                        address = address,
                        addressLabel = qrEntry?.displayLabel,
                        balanceLine = qrEntry?.let { KaspaUnit.groupedAmount(it.balanceSompi) },
                        privacyNote = if (quantum) ReceiveNotes.quantumAddress() else ReceiveNotes.spendingAddress(),
                        notes = if (quantum) listOf(ReceiveNotes.kaspaOnly(), ReceiveNotes.noKusdtOnQuantum()) else listOf(ReceiveNotes.kaspaAndKusdt()),
                        icon = { KaspaLogoIcon() },
                    )
                }
            }
        }
        }
        }
    }

    // Address Actions, a pill at the bottom center, clear of the dock (iOS 47463893, owner 2026-12-17; a + in the corner
    // since 2026-12-03, a half sheet before): which kind of address, saying plainly that kUSDT can't go to or from a
    // quantum-protected one, then tidying the list and Address Visibility. Not while a pull-down Discover is still
    // writing the list (audit 2026-11-26).
    com.kachat.app.ui.components.FloatingActionMenu(
        label = stringResource(R.string.address_actions),
        width = 312.dp,
        bottomInset = dockInset,
        pillTitle = stringResource(R.string.address_actions),
        items = listOf(
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.addrcard_regular_address), Icons.Default.Add,
                hint = stringResource(R.string.addrcard_regular_address_subtitle), showsHint = true,
            ) { generateNew(false) },
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.addrcard_quantum_protected_address), Icons.Outlined.Shield,
                hint = stringResource(R.string.addrcard_quantum_protected_address_subtitle), showsHint = true,
            ) { generateNew(true) },
            // tidying the list (iOS 01fb2214, owner 2026-12-15), then which addresses show (iOS 47463893)
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.w56_hide_empty_used), Icons.Default.VisibilityOff,
                hint = stringResource(R.string.w56_hide_empty_used_hint), startsGroup = true, showsHint = true,
            ) { hideEmptyUsed() },
            com.kachat.app.ui.components.FloatingActionItem(
                stringResource(R.string.address_visibility), Icons.Default.Checklist,
                hint = stringResource(R.string.w56_address_visibility_hint), showsHint = true,
            ) { onNavigateToVisibility() },
        ),
        warning = stringResource(R.string.addrcard_no_kusdt_on_quantum),
        isBusy = isGeneratingAddress || isHidingEmpty,
        isDisabled = isDiscoveringAddresses,
    )
    com.kachat.app.ui.components.PanelMenuOverlay(cardMenu)
    }

    // Send and Receive on a card (iOS 824a30bb): from that address, and the Chatting Address's.
    val sendChatting = chattingAddress
    sendTarget?.let { entry ->
        if (sendChatting != null) {
            IosFullSheet(
                onDismissed = {
                    sendTarget = null
                    viewModel.loadManageAddresses()
                },
                swipeToDismiss = false,
            ) { close ->
                SpendingAddressSendFlow(
                    fromAddress = sendChatting,
                    balanceSompi = entry.balanceSompi,
                    title = stringResource(R.string.chats_send_kaspa),
                    viewModel = viewModel,
                    onDone = close,
                    lockedSource = SendSource.Spending(entry.index, entry.address, entry.displayLabel),
                )
            }
        }
    }
    if (showChattingSend && sendChatting != null) {
        IosFullSheet(
            onDismissed = {
                showChattingSend = false
                viewModel.loadManageAddresses()
            },
            swipeToDismiss = false,
        ) { close ->
            SpendingAddressSendFlow(
                fromAddress = sendChatting,
                balanceSompi = knownChattingSompi ?: 0L,
                title = stringResource(R.string.chats_send_kaspa),
                viewModel = viewModel,
                onDone = close,
                lockedSource = SendSource.Chatting,
            )
        }
    }
    if (showChattingReceive && sendChatting != null) {
        QrPageSheet(onDismiss = { showChattingReceive = false }, white = false) {
            ChattingAddressQrPage(
                address = sendChatting,
                balanceSompi = knownChattingSompi,
                dismiss = QrPageDismiss.CLOSE,
                onDismiss = { showChattingReceive = false },
            )
        }
    }

    if (showOtherWalletMove) {
        OtherWalletMoveSheet(viewModel, onDone = { viewModel.loadManageAddresses() }) { showOtherWalletMove = false }
    }

    // Send Kaspa from that address with the Chatting Address already the recipient (iOS 5b7c772c).
    sendToChattingTarget?.let { entry ->
        if (sendChatting != null) {
            IosFullSheet(
                onDismissed = {
                    sendToChattingTarget = null
                    viewModel.loadManageAddresses()
                },
                swipeToDismiss = false,
            ) { close ->
                SpendingAddressSendFlow(
                    fromAddress = sendChatting,
                    balanceSompi = entry.balanceSompi,
                    title = stringResource(R.string.chats_send_kaspa),
                    viewModel = viewModel,
                    onDone = close,
                    prefillAddress = sendChatting,
                    lockedSource = SendSource.Spending(entry.index, entry.address, entry.displayLabel),
                )
            }
        }
    }

}

/**
 * Manage Addresses' pull-down Discover (iOS 824a30bb `discoverAddresses`): runs the scan and
 * returns once it has finished and the list reloaded, so the pull's spinner stays until it's done.
 * [onResult] gets how many addresses hold a balance or a username. A scan already going is waited
 * out rather than started twice; one that ends without an answer (it failed) still returns.
 */
internal suspend fun awaitManageAddressesDiscovery(viewModel: WalletViewModel, onResult: (Int) -> Unit) {
    if (viewModel.discoveringAddresses.value) {
        viewModel.discoveringAddresses.first { !it }
        return
    }
    val answered = kotlinx.coroutines.CompletableDeferred<Unit>()
    viewModel.discoverSpendingAddresses { count ->
        onResult(count)
        answered.complete(Unit)
    }
    kotlinx.coroutines.coroutineScope {
        val watcher = launch {
            viewModel.discoveringAddresses.first { it }
            viewModel.discoveringAddresses.first { !it }
            answered.complete(Unit)
        }
        answered.await()
        watcher.cancel()
    }
}

/** While a pull-down scan runs: how far it is, under the Total Balance (iOS 824a30bb
 *  `discoveryStatus`). */
@Composable
private fun ManageAddressesDiscoveryStatus(progress: com.kachat.app.services.SpendingAddressDiscovery.DiscoveryProgress) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp))
        Text(
            stringResource(R.string.checking_address_n, progress.checkingIndex),
            color = colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
        Spacer(Modifier.weight(1f))
        Text(
            if (progress.foundCount == 0) stringResource(R.string.names54_no_addresses_balance_or_username_yet)
            else stringResource(R.string.n_found_so_far, progress.foundCount),
            color = colors.textSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Address Visibility (iOS parity: SpendingAddressVisibilityView, d7e6dd1): first a card per
 * chain - Quantum Addresses and Non-Quantum Addresses - then that chain's checklist
 * ([AddressVisibilityChainList]). One pager over raw indices could never reach the quantum chain,
 * which starts at [com.kachat.app.services.WalletManager.QUANTUM_INDEX_BASE]. Hide All
 * (confirmed) covers both chains and starts the list over with only the chatting address
 * (iOS 245a5d2). The cards and the list read the same loaded rows, so a toggle updates the counts.
 * The Chatting Address is the legacy chain's always-shown #0 (iOS d1844582).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddressVisibilityScreen(
    viewModel: WalletViewModel,
    onBack: () -> Unit
) {
    val addresses by viewModel.manageAddresses.collectAsState()
    val knownChattingSompi by viewModel.knownChattingSompi.collectAsState()
    val loading by viewModel.manageAddressesLoading.collectAsState()
    var showHideAllConfirm by remember { mutableStateOf(false) }
    /** Hide All is checking kUSDT balances first (iOS e0ecf6ec, audit 2026-11-29). */
    var isHidingAll by remember { mutableStateOf(false) }
    /** kUSDT balances couldn't be read, so addresses that may hold some stayed shown. */
    var showHideAllKusdtNote by remember { mutableStateOf(false) }
    val hideAllHaptic = com.kachat.app.util.rememberHaptics()
    val scope = rememberCoroutineScope()
    // The chain whose card was tapped (true = quantum), null on the cards themselves.
    var openedChain by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Boolean?>(null) }

    // Refresh on entry: rows inherited from a previous screen visit can carry a stale
    // isCurrent/balance (the primary rotates after every send), and the toggle guards in the
    // checklist read those flags. The live reload also runs the self-heal purge for any wrongly
    // hidden primary/funded index.
    LaunchedEffect(Unit) { viewModel.loadManageAddresses() }

    openedChain?.let { quantum ->
        androidx.activity.compose.BackHandler { openedChain = null }
        AddressVisibilityChainList(viewModel = viewModel, quantum = quantum, onBack = { openedChain = null })
        return
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.address_visibility), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    // Hide All leads the bar, Done trails it (iOS 245a5d2).
                    if (isHidingAll) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.padding(start = 20.dp).size(18.dp))
                    } else {
                        SheetBarButton(stringResource(R.string.hide_all), onClick = { showHideAllConfirm = true }, modifier = Modifier.padding(start = 12.dp))
                    }
                },
                actions = {
                    SheetBarButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.padding(end = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        }
    ) { padding ->
        // A card per chain, quantum first, drawn like Connection Settings' cards (iOS 5b7c772c).
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            listOf(true, false).forEach { quantum ->
                // "n of m shown": m = this chain's revealed addresses (every row the loaded list
                // holds for it), n = those Manage Addresses shows (not hidden). The Chatting
                // Address is the legacy list's always-shown #0.
                val chain = addresses.filter { it.isQuantum == quantum }
                val chattingRows = if (quantum) 0 else 1
                AddressVisibilityChainCard(
                    quantum = quantum,
                    shown = chain.count { !it.hidden } + chattingRows,
                    total = chain.size + chattingRows,
                    // Hidden addresses count too: their Kaspa is still in the account's total. Any
                    // part unknown: "--", never a partial sum (iOS e0ecf6ec, audit 2026-11-29).
                    balanceSompi = com.kachat.app.viewmodels.knownSpendingSompi(chain)?.let { spending ->
                        if (quantum) spending else knownChattingSompi?.let { com.kachat.app.services.explorer.ExplorerMath.add(spending, it) }
                    },
                    loading = loading,
                    onClick = { openedChain = quantum }
                )
            }
        }
    }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showHideAllConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.hide_all_addresses_title),
            com.kachat.app.services.accountString(R.string.hide_all_addresses_message),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.hide_all), Icons.Default.VisibilityOff, isDestructive = true) {
                // Every revealed address hidden, both chains - only what Manage kUSDT lists
                // holding kUSDT stays shown: its empty ones come off it too (iOS 09c9e601).
                // kUSDT balances are read first; when they can't be, every address that may
                // hold kUSDT stays shown, and it says so (iOS e0ecf6ec, audit 2026-11-29).
                if (!isHidingAll) {
                    isHidingAll = true
                    scope.launch {
                        try {
                            if (viewModel.hideAllSpendingAddressesKeepingKusdt() == false) {
                                hideAllHaptic(com.kachat.app.util.IosHaptic.ERROR)
                                showHideAllKusdtNote = true
                            }
                        } finally {
                            isHidingAll = false
                        }
                    }
                }
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close),
        ),
        onDone = { showHideAllConfirm = false },
    )
    // the app's panel, never a system alert (iOS 7d3fc478, audit 2026-12-08-5 L40)
    com.kachat.app.ui.components.PanelNotice(
        stringResource(R.string.e0e_some_addresses_stay_shown),
        if (showHideAllKusdtNote) stringResource(R.string.e0e_hide_all_kusdt_unchecked) else null,
    ) { showHideAllKusdtNote = false }
}

/**
 * A card like Connection Settings' (iOS 5b7c772c `chainCard`): the chain's icon in its circle, its
 * name with how many of its addresses Manage Addresses shows and what they hold under it, and the
 * chevron.
 */
@Composable
private fun AddressVisibilityChainCard(
    quantum: Boolean,
    shown: Int,
    total: Int,
    /** Null while any part is unknown: "--". */
    balanceSompi: Long?,
    loading: Boolean,
    onClick: () -> Unit,
) {
    ConnectionStyleCard(
        // "shield.fill" / "circle.grid.2x2.fill"
        icon = if (quantum) Icons.Filled.Shield else Icons.Filled.GridView,
        title = stringResource(if (quantum) R.string.quantum_addresses else R.string.non_quantum_addresses),
        onClick = onClick,
        subtitle = {
            if (loading) {
                com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp))
            } else {
                // iOS .caption.monospaced(), one line, shrinking to 0.8.
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.addresses_shown_count, shown, total),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                    )
                    KachatFitText(
                        "${balanceSompi?.let { KaspaUnit.plain(it) } ?: "--"} ${KaspaUnit.symbol}",
                        color = if ((balanceSompi ?: 0L) > 0) KaspaTeal else LocalAppColors.current.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        minScale = 0.8f,
                    )
                }
            }
        },
    )
}

/**
 * One chain's Address Visibility checklist (iOS d7e6dd1 `AddressVisibilityChainList`) — a compact
 * checkmark list of EVERY address on that chain, paged 50 at a time from the chain's own start
 * (the quantum chain at [com.kachat.app.services.WalletManager.QUANTUM_INDEX_BASE]) and numbered
 * from #0 (the legacy chain's #0 is the Chatting Address, iOS d1844582), so dozens can be toggled off the main Manage Addresses list in one sitting. The right
 * arrow never runs out: future pages derive addresses beyond the chain's revealed bound on the
 * fly, and toggling one on raises the bound while keeping the intermediate indices hidden. Every
 * address toggles both ways, funded ones too (iOS 245a5d2).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddressVisibilityChainList(
    viewModel: WalletViewModel,
    quantum: Boolean,
    onBack: () -> Unit,
    tokenViewModel: com.kachat.app.viewmodels.TokenViewModel = hiltViewModel(),
) {
    val addresses by viewModel.manageAddresses.collectAsState()
    val chattingAddress by viewModel.address.collectAsState()
    val chattingBalanceSompi by viewModel.balanceSompi.collectAsState()
    var page by remember { mutableStateOf(0) }
    val pageSize = 50
    val byIndex = remember(addresses) { addresses.associateBy { it.index } }
    // The legacy bound: a quantum row's index sits a million up and must not stretch it.
    val listMax = remember(addresses) { addresses.filterNot { it.isQuantum }.maxOfOrNull { it.index } ?: -1 }
    // This chain's own revealed bound - past it, rows are derived on the fly.
    val chainMax = if (quantum) {
        addresses.filter { it.isQuantum }.maxOfOrNull { it.index }
            ?: (com.kachat.app.services.WalletManager.QUANTUM_INDEX_BASE - 1)
    } else {
        listMax
    }
    // Lazily filled Used/Unused results for rows derived beyond the loaded list.
    val usedCache = remember { mutableStateMapOf<Int, Boolean>() }
    // The slots Manage kUSDT lists, worked out once per page rather than per row, and again when
    // the holdings change (iOS 5b7c772c): they stay shown here.
    var kusdtListed by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var showKusdtNote by remember { mutableStateOf(false) }
    val kusdtHoldings by tokenViewModel.holdingsFlow.collectAsState()
    LaunchedEffect(kusdtHoldings) { kusdtListed = viewModel.kusdtListedSpendingIndices() }

    // Chain-local offsets for the page's raw indices; the pager shows their numbers below.
    val localStart = page * pageSize
    val localEnd = localStart + pageSize - 1
    val chainBase = if (quantum) com.kachat.app.services.WalletManager.QUANTUM_INDEX_BASE else 0
    val start = chainBase + localStart
    val end = chainBase + localEnd
    // Addresses for rows the loaded list does not cover, derived OFF the main thread and once
    // per page.
    //
    // This used to call `spendingAddressAt(index)` for each of the 50 rows from inside a
    // `remember` during composition. Every one of those redoes the BIP-39 seed derivation -
    // PBKDF2, 2048 rounds of HMAC-SHA512, deliberately slow - so a page flip did that fifty times
    // on the main thread before it could draw. That is what made this screen unresponsive enough
    // that a row could not be tapped. `deriveSpendingAddresses` pays the seed cost once for the
    // whole range, and it happens in a coroutine on the default dispatcher.
    var derivedAddresses by remember { mutableStateOf<Map<Int, String>>(emptyMap()) }
    LaunchedEffect(page, chainMax) {
        val needed = (start..end).filter { it > chainMax }
        if (needed.isEmpty()) {
            derivedAddresses = emptyMap()
            return@LaunchedEffect
        }
        derivedAddresses = withContext(Dispatchers.Default) {
            viewModel.spendingAddressesAt(needed)
        }
    }
    // One sweep per page for the Used badges on derived rows, paced so a page flip is a trickle
    // rather than fifty simultaneous history probes. Cache-first: an address already known used
    // never asks the network again (used-ness is monotonic).
    LaunchedEffect(page, derivedAddresses) {
        for ((index, address) in derivedAddresses) {
            if (address.isEmpty() || index in usedCache) continue
            // no answer stays "…", and is asked again the next time
            viewModel.spendingAddressUsedState(address)?.let { usedCache[index] = it }
            delay(60)
        }
    }
    val pageEntries = remember(byIndex, page, derivedAddresses) {
        (start..end).map { index ->
            byIndex[index] ?: com.kachat.app.services.WalletService.SpendingAddressEntry(
                index = index,
                address = derivedAddresses[index].orEmpty(),
                balanceSompi = 0L,
                everUsed = false,
                isCurrent = false,
                hidden = true,
                label = null
            )
        }
    }
    val listState = rememberLazyListState()
    // A page flip must land the user at the TOP of the new page, not wherever the previous
    // page left the scroll offset.
    LaunchedEffect(page) { listState.scrollToItem(0) }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        stringResource(if (quantum) R.string.quantum_addresses else R.string.non_quantum_addresses),
                        color = LocalAppColors.current.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                // Hide All and Done stay on the cards (iOS d7e6dd1); this list only goes back.
                navigationIcon = {
                    SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
        bottomBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(LocalAppColors.current.background)
                    .padding(horizontal = 24.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = { if (page > 0) page -= 1 }, enabled = page > 0) {
                    Icon(
                        Icons.Default.ChevronLeft,
                        stringResource(R.string.previous_page),
                        tint = if (page > 0) KaspaTeal else LocalAppColors.current.textSecondary.copy(alpha = 0.4f),
                        modifier = Modifier.mirrorInRtl(),
                    )
                }
                // The numbers on this page. The legacy chain's first page also holds #0, the
                // Chatting Address (iOS d1844582 `pagerRange`).
                val pagerLower = if (!quantum && page == 0) 0 else com.kachat.app.services.WalletManager.addressNumber(start)
                Text(
                    "#$pagerLower - #${com.kachat.app.services.WalletManager.addressNumber(end)}",
                    color = LocalAppColors.current.textSecondary,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.bodySmall
                )
                IconButton(onClick = { page += 1 }) {
                    Icon(Icons.Default.ChevronRight, stringResource(R.string.next_page), tint = KaspaTeal, modifier = Modifier.mirrorInRtl())
                }
            }
        }
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val chatting = chattingAddress
            if (!quantum && page == 0 && chatting != null) {
                item(key = "chatting") {
                    AddressVisibilityChattingRow(address = chatting, balanceSompi = chattingBalanceSompi)
                }
            }
            items(pageEntries, key = { it.index }) { entry ->
                val funded = entry.balanceSompi > 0
                // Every row toggles both ways - funded ones too (Hide All starts the list over).
                // A revealed quantum row sits a million past the legacy listMax, so it shows and
                // toggles by its own hidden flag (iOS ManageAddressesView's row: visible =
                // !hidden); only a slot the list doesn't hold yet is revealed instead.
                val listedQuantum = entry.isQuantum && entry.index in byIndex
                val visible = (listedQuantum || entry.index <= listMax) && !entry.hidden
                // Used-state comes from the page's own sweep below, not a per-row effect: fifty
                // rows each launching their own history probe fired fifty requests the moment a
                // page appeared, which is the other half of what made this screen unusable.
                val used = if (listedQuantum || entry.index <= listMax) {
                    // "Unused" only when it was looked up just now, as Manage Addresses' rows
                    if (entry.everUsed) true else if (entry.liveChecked) false else null
                } else usedCache[entry.index]
                // on Manage kUSDT's list: it stays shown here
                val locked = visible && entry.index in kusdtListed
                val lockHaptic = com.kachat.app.util.rememberHaptics()
                // The WHOLE row toggles, not just the checkmark.
                val toggleVisibility: () -> Unit = {
                    if (locked) {
                        lockHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                        showKusdtNote = true
                    } else when {
                        listedQuantum ->
                            viewModel.setManageAddressHidden(entry.index, !entry.hidden)
                        entry.index > listMax ->
                            viewModel.revealSpendingAddress(entry.index)
                        else -> viewModel.setManageAddressHidden(entry.index, !entry.hidden)
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(LocalAppColors.current.surface)
                        .clickable(onClick = toggleVisibility)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .alpha(if (visible) 1f else 0.55f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = toggleVisibility,
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            if (visible) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                            if (visible) stringResource(R.string.visible) else stringResource(R.string.hidden_2),
                            tint = if (visible) KaspaTeal else LocalAppColors.current.textSecondary,
                            modifier = Modifier.alpha(if (locked) 0.45f else 1f),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            // The chain-local number; the shield marks the quantum chain's rows
                            // apart from the legacy chain's same numbers (iOS 0b4e27e).
                            Text(
                                "#${com.kachat.app.services.WalletManager.addressNumber(entry.index)}",
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (entry.isQuantum) {
                                // iOS: SF Symbol "shield" (outline) at .caption2, secondary.
                                Icon(
                                    Icons.Outlined.Shield,
                                    contentDescription = stringResource(R.string.quantum_safe),
                                    tint = LocalAppColors.current.textSecondary,
                                    modifier = Modifier.size(11.dp),
                                )
                            }
                            entry.label?.takeIf { it.isNotBlank() }?.let { label ->
                                Text(label, color = LocalAppColors.current.textSecondary, fontSize = 12.sp, maxLines = 1)
                            }
                        }
                        Text(
                            if (entry.address.isNotEmpty()) "${entry.address.take(16)}…${entry.address.takeLast(6)}" else stringResource(R.string.deriving),
                            color = LocalAppColors.current.textPrimary,
                            fontSize = 13.sp,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    when {
                        // the plain KAS formatter (iOS 5d9bb760, audit 2026-12-01 L31)
                        funded -> Text(
                            "${KaspaUnit.plain(entry.balanceSompi)} ${KaspaUnit.symbol}",
                            color = KaspaTeal,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        used != null -> Text(
                            if (used) stringResource(R.string.pr_used) else stringResource(R.string.pr_unused),
                            color = if (used) LocalAppColors.current.warning else LocalAppColors.current.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        // Not checked yet, or the check failed: a neutral badge, never a
                        // possibly-wrong "Unused" (iOS `usedTag`).
                        else -> Text("…", color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    // "Shown for kUSDT", after a tap on such a row (iOS 5b7c772c); the app's panel, never a system alert (iOS 7d3fc478,
    // audit 2026-12-08-5 L40).
    com.kachat.app.ui.components.PanelNotice(
        stringResource(R.string.shown_for_kusdt),
        if (showKusdtNote) stringResource(R.string.kusdt_listed_stays_here) else null,
    ) { showKusdtNote = false }
}

/** #0, the Chatting Address (iOS d1844582 `chattingRow`): always shown on Manage Addresses, so it's
 *  checked and tapping it does nothing. */
@Composable
private fun AddressVisibilityChattingRow(address: String, balanceSompi: Long) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(LocalAppColors.current.surface)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = null,
                tint = KaspaTeal.copy(alpha = 0.45f),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "#0",
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(com.kachat.app.services.accountString(R.string.chatting_address), color = LocalAppColors.current.textSecondary, fontSize = 12.sp, maxLines = 1)
            }
            Text(
                "${address.take(16)}…${address.takeLast(6)}",
                color = LocalAppColors.current.textPrimary,
                fontSize = 13.sp,
                maxLines = 1
            )
        }
        if (balanceSompi > 0) {
            Spacer(Modifier.width(8.dp))
            Text(
                // the plain KAS formatter (iOS 5d9bb760, audit 2026-12-01 L31)
                "${KaspaUnit.plain(balanceSompi)} ${KaspaUnit.symbol}",
                color = KaspaTeal,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

/**
 * Send Kaspa (iOS `WithdrawKaspaView`): Profile's send / receive button > Send Kaspa,
 * Contacts, an address's Send, paying a payment request - and, in [isCompoundMode], Compound UTXOs
 * for one address. A send is steps (iOS bc3e1ff3, KaPay's send flow): To ("Who are you sending
 * to?"), From (Chatting Address or Choose an Address, the list on the screen), Amount on the app's
 * own keypad, and a Review where only the fee speed, Coin Control and the fee's Edit (the fee
 * editor) can change before swiping up to send ([SwipeUpToSendScreen], iOS 7abc06e, from KaChat
 * Wallet): the screen rises into a full-screen BlockDAG while sending, then shows Sent with the
 * transaction, or Failed with the error and Try Again. A pre-filled recipient or a payment request
 * opens on From (Back still reaches To), a fixed From ([lockedSource]) skips From, and Compound
 * opens on the Review. Fees, Max, coin control and the send follow the
 * chosen address: the chatting address signs with the identity key
 * ([WalletViewModel.onSendClicked]), a spending address with its own key
 * ([WalletViewModel.withdrawFromSpendingAddress]); a payment request to a chatting address is a
 * chat payment from the chosen address. Never the external-QR-signer round trip [ColdSendFlow]
 * uses for watch-only keys.
 *
 * Two more ways to send (iOS bbb15042): [isGift] gives Kaspa behind a link, opening on the amount and
 * ending on its QR code; [rule] sends from a covenant, which puts it on hold first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpendingAddressSendFlow(
    fromAddress: String,
    balanceSompi: Long,
    title: String,
    viewModel: WalletViewModel,
    onDone: () -> Unit,
    // Compound UTXOs only: the spending-chain index of [fromAddress], or null for the chatting
    // address. Every other send picks its address under From.
    spendingIndex: Int? = null,
    // Pre-fills the recipient with fromAddress itself (a self-send) and auto-fills Max, for the
    // "Compound UTXOs" entry point - merges every UTXO at this address into one. Locks the
    // recipient field instead of just pre-filling it, matching ColdSendFlow's identical
    // isCompoundMode behavior, since editing it away from fromAddress would defeat the point of
    // a compound send.
    isCompoundMode: Boolean = false,
    /** The address's name on a spending address's Compound (iOS `displayLabel`, on its Available
     *  pill). */
    sourceLabel: String? = null,
    /** Pre-fills the recipient (Address Book > Send KAS, iOS `WithdrawKaspaView(prefillAddress:)`);
     *  it stays editable. */
    prefillAddress: String? = null,
    /** What the pre-filled address is called, when nothing else names it (iOS a512e744). */
    prefillName: String? = null,
    /** Someone's payment request (a tapped or pasted link, iOS c6851d6 `WithdrawKaspaView
     *  (paymentRequest:)`): its address is locked in, its amount and memo filled in. A request
     *  pasted into the recipient field does the same (not in Compound). */
    paymentRequest: com.kachat.app.models.PaymentRequest? = null,
    /** Opened from one address's history (its Send button, iOS 7a8102b `lockedSource`): the Kaspa
     *  leaves from that address and the From section offers no other. */
    lockedSource: SendSource? = null,
    /** Pays a chatting-address request as a chat payment (the memo encrypted to them inside it);
     *  null takes the app's own (the activity's), as every iOS send screen has ChatService. */
    chatViewModel: com.kachat.app.viewmodels.ChatViewModel? = null,
    /** The send went out (iOS `WithdrawKaspaView(onComplete:)`): a kUSDT send's Fund This Address
     *  builds its review again once the KAS lands (iOS 5b7c772c TokenSendView). */
    onComplete: (() -> Unit)? = null,
    /** A website's `sendKaspa` in K's browser (iOS 48f5c357 `siteHost`, `KaChatSiteWallet`): its
     *  host. The send opens on the Review (address, amount and From are fixed), says who asked,
     *  and hands the txid back through [onSent]. */
    siteHost: String? = null,
    /** A swap's deposit to ChangeNOW (iOS bbb15042): address, amount and From were all settled on
     *  the order, so it opens on the Review. */
    isSwapDeposit: Boolean = false,
    /** Gift Kaspa (Wallet's Send, iOS bbb15042, owner 2026-12-04): no one to name. It opens on the
     *  amount, with how long there is to open it, the Kaspa goes to a contract address made for the
     *  link, and it ends on its QR code. */
    isGift: Boolean = false,
    /** Covenants (iOS bbb15042; a Timed Vault since iOS 0c5a227d): what's sent leaves from this vault, which puts it
     *  on hold first. There is no From to pick, and the fee is the network's. */
    rule: com.kachat.app.services.covenants.VaultID? = null,
    /** The pre-filled recipient can't be changed (Kaspa put under a rule, a pot, a requester; iOS bbb15042). */
    recipientIsFixed: Boolean = false,
    /** What the fixed recipient is (iOS 1e8a5e22 `fixedRecipient`): its least, title and warning. Every caller with
     *  [recipientIsFixed] says which; null (the invite pot) gets none of them. */
    fixedRecipient: com.kachat.app.ui.screens.covenants.SendFixedRecipient? = null,
    /** The fixed recipient is everyone's invite pot (iOS 7e0a520b `isForInvites`, Invites' Add). */
    isForInvites: Boolean = false,
    /** Right before it leaves (iOS bbb15042). */
    onWillSend: (() -> Unit)? = null,
    /** The txid of the send that went out (iOS 48f5c357 `onSent`). */
    onSent: ((String) -> Unit)? = null,
    /** The send went out but the network's answer was lost ([com.kachat.app.services.SendOutcomeUnknownException]):
     *  it may land, with this txid (empty when cancelled mid-submit). A site's request is answered
     *  "may have been sent" and Swap's deposit is marked sent, so neither invites paying again
     *  (iOS d88891ea `onOutcomeUnknown`, audit 2026-11-27 M1, M3). */
    onOutcomeUnknown: ((String) -> Unit)? = null,
    /** A 1:1 chat's + > Send > Kaspa Gift (iOS 7d3fc478 `onGiftLink`, owner 2026-12-08): once the gift went, its link
     *  goes to the chat's message field - heard even if this screen is gone by then - and this closes, no QR screen; unless
     *  what's left on the Chatting Address is too little to send a message, when the QR shows here as before. */
    onGiftLink: ((String) -> Unit)? = null,
    /** Under a 1:1 chat's composer, where the keyboard would be (iOS 7d3fc478 `WithdrawKaspaView(inlineChat:)`, owner
     *  2026-12-08): the slim steps ([SendStepScreen]'s `compact`), a tap to send instead of the swipe; [onDone] closes the
     *  chat's panel. */
    inlineChat: Boolean = false,
    /** The chat's guard for its gift panel: told whether a send runs, so the panel stays until it's done (iOS 7d3fc478
     *  `giftGuard`, audit 2026-12-08-5 M3). */
    giftGuard: GiftSendGuard? = null,
    priceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val kaspaExplorer by viewModel.kaspaExplorer.collectAsState()
    val fiatPriceInCurrency by priceViewModel.currentPriceUsd.collectAsState()
    val fiatCurrencyCode by priceViewModel.currency.collectAsState()
    var recipientInput by remember(fromAddress) { mutableStateOf(prefillAddress.orEmpty()) }
    var amountInput by remember(fromAddress) { mutableStateOf("") }
    val fiatAmountState = com.kachat.app.util.rememberKaspaFiatAmountState(resetKey = fromAddress, onKasTextChange = { amountInput = it })
    var showScanner by remember { mutableStateOf(false) }
    var manualUtxos by remember { mutableStateOf<List<UtxoEntry>?>(null) }
    /** [manualUtxos] came from Coin Control, not from Compound pinning its one-transaction chunk
     *  (iOS 4f8e14bb `coinsPickedByHand`). */
    var coinsPickedByHand by remember { mutableStateOf(false) }
    var showCoinControl by remember { mutableStateOf(false) }
    var isEstimatingMax by remember { mutableStateOf(false) }
    var feeTier by remember { mutableStateOf(FeeTier.NORMAL) }
    var customExtraFeeSompi by remember { mutableStateOf<Long?>(null) }
    // Custom fee, edited in place on the fee row (SendFeeControls), as on iOS.
    var isEditingFee by remember { mutableStateOf(false) }
    var customFeeText by remember { mutableStateOf("") }
    /// The completed send: the swipe-up screen shows it until Done.
    var sentTransaction by remember { mutableStateOf<SentTransaction?>(null) }
    /// Why the last send failed: under "Failed" on the swipe-up screen, and on the form after Try
    /// Again (iOS errorMessage).
    var sendError by remember { mutableStateOf<String?>(null) }
    /// [sendError] is a send that may have gone (its answer was lost): Not confirmed, Done only.
    var sendOutcomeUnknown by remember { mutableStateOf(false) }
    /// Out, and still not in a block ([com.kachat.app.services.SlowSends], iOS 47463893 `stillWaiting`); its fee being
    /// raised takes the screen's place ([raising]). [checkingLanding]: K looks for it in a block, ten seconds at most,
    /// while the screen stays on Sending.
    var stillWaiting by remember { mutableStateOf<SwipeUpWaiting?>(null) }
    /** The Still Waiting look that's current: an older one waking on the beat stops (iOS 953af3a1, audit 2026-12-21 B3). */
    var waitingRound by remember { mutableStateOf(0) }
    var raising by remember { mutableStateOf<String?>(null) }
    var checkingLanding by remember { mutableStateOf(false) }
    val slowSends = rememberSlowSends()
    // This presentation's own sends (iOS's per-sheet isSending/sentTransaction): one closed
    // mid-send leaves its send running in the view model, and its outcome is never shown here
    // or on the next send screen.
    val sendId = remember { java.util.UUID.randomUUID().toString() }
    DisposableEffect(sendId) {
        viewModel.sends.open(sendId)
        onDispose { viewModel.sends.close(sendId) }
    }
    val isSending = sendId in viewModel.sends.inFlight.collectAsState().value
    val sendResult = viewModel.sends.results.collectAsState().value[sendId]
    val coroutineScope = rememberCoroutineScope()

    // The chat side of paying a chatting-address request: the caller's, else the activity's - the
    // same instance MainShell holds, so nothing new is built for it.
    val requestChatViewModel: com.kachat.app.viewmodels.ChatViewModel? = chatViewModel ?: run {
        val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }
            .firstOrNull { it is androidx.activity.ComponentActivity } as? androidx.activity.ComponentActivity
        activity?.let { hiltViewModel<com.kachat.app.viewmodels.ChatViewModel>(it) }
    }
    // The amount is Max: a fee, coin or From change works it out again (iOS bc3e1ff3 usedMax).
    var usedMax by remember { mutableStateOf(isCompoundMode) }
    /** The Max on screen is what one transaction can carry, not the whole balance (the address
     *  holds more coins than one transaction can spend, iOS `maxCapped`). */
    var maxCapped by remember { mutableStateOf(false) }
    /** The latest Max request: an older one finishing later (a speed tapped twice fast) is
     *  dropped (iOS `maxRequest`). */
    var maxRequest by remember { mutableStateOf(0) }
    /** The payment request this send pays, if any ([paymentRequest], or one pasted in). */
    var activeRequest by remember { mutableStateOf<com.kachat.app.models.PaymentRequest?>(null) }
    /** To's Your Other Addresses (iOS 47463893): its panel, the address picked there with its name, a fresh one being
     *  worked out, and why it couldn't be. */
    val ownMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    var ownPick by remember { mutableStateOf<Pair<String, String>?>(null) }
    var isFindingOwn by remember { mutableStateOf(false) }
    var ownProblem by remember { mutableStateOf<String?>(null) }
    /** Fills in a payment request: the address (locked), the exact amount and the memo. The
     *  amount stays editable; whatever it says is what is sent, through the same exact parser. */
    fun applyRequest(request: com.kachat.app.models.PaymentRequest) {
        activeRequest = request
        // The request's amount is the amount: a Max from before it, or one still being worked
        // out, must not replace it when the speed, From or coins change (iOS 4f8e14bb).
        usedMax = false
        maxCapped = false
        maxRequest += 1
        isEstimatingMax = false
        recipientInput = request.address
        // Any Amount: the payer types it on the keypad (iOS c0c4ee64, owner 2026-12-14)
        if (request.isAnyAmount) return
        // the exact amount is what's sent; the field shows it in whichever unit it is in
        fiatAmountState.setExactKas(request.amountText, fiatPriceInCurrency)
    }

    // Kaspa Gifts and Covenants (iOS bbb15042)
    val giftManager = if (isGift) hiltViewModel<com.kachat.app.viewmodels.KaspaGiftViewModel>().manager else null
    val vaultManager = hiltViewModel<com.kachat.app.viewmodels.WaitingPeriodViewModel>().manager
    val ruleManager = if (rule != null) vaultManager else null
    /** The gift's link and address, made again whenever its day changes. */
    var gift by remember { mutableStateOf<com.kachat.app.services.covenants.KaspaGiftDraft?>(null) }
    val giftJob = remember { arrayOfNulls<kotlinx.coroutines.Job>(1) }
    /** Its Kaspa went out: straight to its QR code and link, no Sent in between. */
    var giftSent by remember { mutableStateOf(false) }
    /** How long they have to open it, in milliseconds, or the day picked instead. */
    var giftLifetime by remember { mutableStateOf<Long?>(com.kachat.app.services.covenants.KaspaGift.USUAL_LIFETIME_MS) }
    var giftDayMs by remember { mutableStateOf(com.kachat.app.ui.screens.covenants.CovenantTime.earliestGiftDay(System.currentTimeMillis())) }
    /** Expires' step shows the calendar: a date, not a length (iOS 7d3fc478 `choosingGiftDate`). */
    var choosingGiftDate by remember { mutableStateOf(false) }
    /** From a chat (iOS 7d3fc478 `inlineChat`): this gift's link goes to the chat once it went, not to
     *  a QR screen here - unless what's left on the Chatting Address can't send a message (M9). */
    var giftLinkGoesToChat by remember { mutableStateOf(false) }
    /** The send a rule put on hold (what the last screen says about it), and who it's for. */
    var ruleHold by remember { mutableStateOf<com.kachat.app.services.covenants.WaitingPeriodHold?>(null) }
    /** What the Review was priced at, sompi a gram: the withdrawal is built at the same (iOS 0c5a227d `ruleRate`). */
    var ruleRate by remember { mutableStateOf<Double?>(null) }
    var ruleSentTo by remember { mutableStateOf<String?>(null) }
    val covenantHaptic = com.kachat.app.util.rememberHaptics()
    /** The link and its address, for the time picked, counted from now; [then] once they're there. The
     *  last one asked for is the one. */
    fun makeGift(then: () -> Unit = {}) {
        val manager = giftManager ?: return
        giftJob[0]?.cancel()
        giftJob[0] = coroutineScope.launch {
            val draft = try {
                manager.draft(com.kachat.app.ui.screens.covenants.CovenantTime.giftUntil(giftLifetime, giftDayMs, System.currentTimeMillis()))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (draft == null) {
                covenantHaptic(com.kachat.app.util.IosHaptic.ERROR)
                sendError = context.getString(R.string.covcorebb_sign_in_again)
            } else {
                sendError = null
                gift = draft
                then()
            }
        }
    }

    // Where the Kaspa leaves from (the From step, iOS 6333dd3): the chatting address by default.
    // Compound UTXOs has no From - it merges [fromAddress] ([spendingIndex]) itself.
    var source by remember { mutableStateOf<SendSource>(lockedSource ?: SendSource.Chatting) }
    /** The one address it can leave from: the one it was opened for, or a chat-only account's Chatting Address, its only one
     *  (iOS 5.7 `onlySource`, owner 2026-12-31). No From step then. */
    val onlySource: SendSource? = lockedSource ?: SendSource.Chatting.takeIf { com.kachat.app.services.ChatOnly.isOn && rule == null }
    /** The From step's Choose an Address is on (its list shows), before or after a pick. */
    var choosingFrom by remember { mutableStateOf(false) }
    /** The From addresses ticked ([allowsSeveral]): one is [source], two or more a Multi Send (iOS 01fb2214, owner
     *  2026-12-15; From's own list since 47463893). */
    var picks by remember { mutableStateOf<List<SendSource>>(emptyList()) }
    /** Ticked or unticked by hand: nothing is ticked for them after that. */
    var wasTicked by remember { mutableStateOf(false) }
    /** What a Multi Send spends from each, as priced for the Review. */
    var multiPlan by remember { mutableStateOf<com.kachat.app.util.MultiSendPlan?>(null) }
    /** From can be several addresses: a plain send, wherever it goes (iOS `allowsSeveral`). */
    val allowsSeveral = rule == null && !isGift && !isCompoundMode && !isSwapDeposit && !isForInvites && !recipientIsFixed &&
        !inlineChat && siteHost == null && onlySource == null && activeRequest == null && paymentRequest == null
    /** Two addresses or more: one transaction spends from them all (Multi Send). One is an ordinary send from it. */
    val isMulti = allowsSeveral && picks.size > 1
    /** One address ticked is the send's [source]; with several, [source] is out of it. */
    fun setPicks(next: List<SendSource>) {
        picks = next
        source = if (next.size == 1) next[0] else SendSource.Chatting
    }
    /** The From address's balance: the amount's Available and its check. */
    // a failed read of the From balance says so, with Retry (iOS 1c54aa68, audit 2026-12-10-4 L5)
    val multiBalanceState = rememberMultiSendBalance(picks, enabled = isMulti, walletViewModel = viewModel)
    val singleBalanceState = if (rule != null && ruleManager != null) null else rememberSendSourceBalanceState(source, viewModel)
    val sourceBalanceState = if (isMulti) multiBalanceState else singleBalanceState
    val sourceBalanceSompi = if (rule != null && ruleManager != null) com.kachat.app.ui.screens.covenants.rememberRuleBalance(rule, ruleManager) else sourceBalanceState?.balanceSompi
    val chattingAddress by viewModel.address.collectAsState()
    val sourceIndex = if (isCompoundMode) spendingIndex else source.spendingIndex
    val sourceAddress = if (isCompoundMode) fromAddress else (source.address(chattingAddress) ?: fromAddress)

    var isResolvingKns by remember { mutableStateOf(false) }
    var knsResolvedAddress by remember { mutableStateOf<String?>(null) }
    var knsResolvedDomain by remember { mutableStateOf<String?>(null) }
    var knsError by remember { mutableStateOf<String?>(null) }
    // Every service's answer for a typed name and the one in use: the rest go under "Other
    // domains" (iOS 6ac48a7).
    var nameResolutions by remember { mutableStateOf<List<com.kachat.app.services.NameResolution>>(emptyList()) }
    var selectedTld by remember { mutableStateOf<com.kachat.app.services.NameServiceTLD?>(null) }
    // Use one service's answer (the priority one, or a pick from "Other domains").
    val selectResolution: (com.kachat.app.services.NameResolution) -> Unit = { resolution ->
        resolution.address?.let {
            knsResolvedAddress = it
            knsResolvedDomain = resolution.display
            selectedTld = resolution.tld
            knsError = null
        }
    }

    // The fee, as iOS prices it (WithdrawKaspaView, SpendingAddressWithdrawView) and as the chat
    // Send KAS sheet already pays it: a base fee at the network minimum on the real inputs, plus
    // Fast / Priority / a custom fee as a flat extra on top (SendFeeModel). The send goes out with
    // no rate override and the extra paid exactly - so a multi-input send no longer scales the
    // chosen fee by its input count.
    //
    // The base fee of the amount typed, on the coins it needs - see the estimate's LaunchedEffect
    // below. Null while there is no amount, or when the send can't go: the Review then shows a
    // dash, Edit is off, and [feeError] says why.
    var normalFeeSompi by remember { mutableStateOf<Long?>(null) }
    /** The fee this exact send pays at the chosen speed (network fee, extra and any change too
     *  small to keep), from an estimate made with that extra; null until it is known (iOS
     *  `builtFeeSompi`). */
    var builtFeeSompi by remember { mutableStateOf<Long?>(null) }
    var isEstimatingFee by remember { mutableStateOf(false) }
    /** Why the fee couldn't be worked out (usually: not enough Kaspa for the amount and fee). */
    var feeError by remember { mutableStateOf<String?>(null) }
    /** A quantum source's coins one transaction can't carry: they stay behind the key this send
     *  reveals, and the Review says so (iOS 5d9bb760 `coinsLeftBehind`, audit 2026-12-01 M2). */
    var coinsLeftBehind by remember { mutableStateOf(0) }
    /** The fee being typed on the fee editor, in KAS. */
    var feeDraft by remember { mutableStateOf("") }
    // Bumped when a send stopped because its fee went up, or by Try Again under a failed
    // estimate: the Review works the fee out again (iOS d23e6f7a `feeRefresh`).
    var feeRefresh by remember { mutableStateOf(0) }
    // The recipient's real script length when it is known (a P2SH or ECDSA address is a byte
    // longer than the standard one), so the base priced here is the base the send is priced at.
    val feeRecipient = (gift?.address ?: knsResolvedAddress ?: recipientInput).trim()
    val recipientScriptLen = remember(feeRecipient) {
        if (KaspaAddress.isValid(feeRecipient)) {
            runCatching { KaspaAddress.getScriptPublicKey(feeRecipient).length / 2 }
                .getOrDefault(com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN)
        } else {
            com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN
        }
    }
    // Nothing extra while the base is unknown, as iOS's extraFeeSompi.
    val extraFeeSompi = normalFeeSompi?.let {
        com.kachat.app.util.SendFeeModel.extraFee(it, feeTier.multiplier, customExtraFeeSompi)
    } ?: 0L
    // What the send pays at the chosen speed, change too small to keep included (iOS
    // `totalFeeSompi`): the estimate built with the extra, not the extra added to the Normal one.
    val totalFeeSompi = normalFeeSompi?.let { builtFeeSompi }

    // Debounced KNS domain resolution - lets typing "name.kas" here resolve the same way Create
    // Chat's own address field already does. Skipped entirely in compound mode, where the
    // recipient is always the locked self-address, never user-typed.
    val resolveContext = LocalContext.current
    LaunchedEffect(recipientInput) {
        knsResolvedAddress = null
        knsResolvedDomain = null
        knsError = null
        nameResolutions = emptyList()
        selectedTld = null
        if (isCompoundMode) {
            isResolvingKns = false
            return@LaunchedEffect
        }
        val trimmed = recipientInput.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("kaspa:", ignoreCase = true) ||
            trimmed.startsWith("kaspatest:", ignoreCase = true) || !com.kachat.app.services.NameServicesClient.looksLikeName(trimmed)
        ) {
            isResolvingKns = false
            return@LaunchedEffect
        }
        isResolvingKns = true
        kotlinx.coroutines.delay(500)
        // Every name service, in priority: the ending typed, else .kachat only (the others wait
        // under Other domains, iOS 5a5122d). The resolved line names which one answered; the
        // others are offered under "Other domains" (iOS 6ac48a7).
        val results = viewModel.resolveEverywhere(trimmed)
        nameResolutions = results
        isResolvingKns = false
        val primary = com.kachat.app.services.NameServicesClient.primary(results, trimmed)
        if (primary?.address != null) {
            selectResolution(primary)
        } else {
            knsError = com.kachat.app.services.NameServicesClient.notFoundMessage(resolveContext, trimmed, results)
        }
    }

    LaunchedEffect(Unit) {
        if (isGift && gift == null) makeGift()
        if (isCompoundMode) {
            recipientInput = fromAddress
        } else if (paymentRequest != null && activeRequest == null) {
            applyRequest(paymentRequest)
            // (a request to the Chatting Address itself no longer starts From on the list: sending to yourself is
            // allowed, iOS 289a5fed)
        }
    }

    LaunchedEffect(sendResult) {
        val result = sendResult ?: return@LaunchedEffect
        if (result.isSuccess) {
            result.getOrNull()?.let { txId ->
                onComplete?.invoke()
                // a swap's deposit is written down by its own watcher, whatever has become of this screen
                if (!isSwapDeposit) onSent?.invoke(txId)
                // a website hears of one id only, so that one is never replaced; the exchange was made for a swap deposit's
                // amount, so a raised fee comes only out of what's left over (iOS 47463893, audit 2026-12-17-2)
                if (siteHost != null) slowSends.forget(txId)
                if (isSwapDeposit) slowSends.keepAmount(txId)
                // from a chat: its link went to the message field, and this closes (iOS 7d3fc478 `inlineChat`)
                if (isGift && giftLinkGoesToChat) onDone()
                else if (isGift) giftSent = true
                else {
                    val shown = SentTransaction(
                        txId = txId,
                        amountSompi = ruleHold?.sompi ?: KaspaUnit.sompiFromUserText(amountInput)?.takeIf { it > 0 },
                        // The domain when one was resolved, otherwise the address itself. A spending
                        // address's compound is a self-send: naming this address as the recipient
                        // reads as a mistake, so it just says how much moved (iOS
                        // SpendingAddressWithdrawView; the chatting address's names it, iOS
                        // WithdrawKaspaView).
                        // what the screens before called it, otherwise the address itself (iOS `recipientName ?? recipient`)
                        recipient = if (isCompoundMode && spendingIndex != null) null else ruleSentTo ?: knsResolvedDomain
                            ?: com.kachat.app.services.AddressBookManager.shared?.entry(feeRecipient)?.customName
                            ?: prefillName?.takeIf { feeRecipient == prefillAddress?.trim() || isSwapDeposit }
                            ?: ownPick?.takeIf { it.first == feeRecipient }?.second
                            ?: feeRecipient,
                    )
                    // Kept on Sending until it's in a block, ten seconds at most. Still only waiting by then, the screen
                    // says so: raised, left, or through by itself while it's read (iOS 47463893 `showsWaiting`, owner
                    // 2026-12-17). Not a website's send, nor one under a chat.
                    if (siteHost != null || inlineChat) {
                        sentTransaction = shown
                    } else {
                        checkingLanding = true
                        // it stays Sending until the next thing is on screen: the payment has gone out, so nothing in
                        // between may offer to send it again
                        try {
                            val landing = slowSends.landing(txId)
                            val item = if (landing == com.kachat.app.services.SlowSendRules.Landing.Waiting) slowSends.pending(txId) else null
                            if (item == null) {
                                sentTransaction = (landing as? com.kachat.app.services.SlowSendRules.Landing.Landed)?.let { shown.copy(txId = it.txId) } ?: shown
                            } else {
                                // no quote: still waiting, with no Raise the Fee
                                val quote = com.kachat.app.util.orNullUnlessCancelled { slowSends.quote(item) }
                                stillWaiting = SwipeUpWaiting(
                                    text = SlowSendText.waiting(context, quote?.seconds),
                                    onRaise = if (quote == null) null else {
                                        {
                                            stillWaiting = null
                                            raising = item.id
                                        }
                                    },
                                    onLeave = {
                                        stillWaiting = null
                                        slowSends.leave(item.id)
                                        onDone()
                                    },
                                )
                            }
                        } finally {
                            checkingLanding = false
                        }
                        if (stillWaiting != null) {
                            waitingRound++
                            val round = waitingRound
                            var quickLooks = 4
                            while (stillWaiting != null) {
                                // after its first ten seconds, four looks five seconds apart (a payment just landing turns
                                // to Sent soon), then one on the shared beat, only while K is active (iOS 953af3a1, audit
                                // 2026-12-21 B3)
                                if (quickLooks > 0) {
                                    quickLooks--
                                    kotlinx.coroutines.delay(5_000)
                                } else {
                                    com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(4_000)
                                }
                                com.kachat.app.util.AppActiveGate.awaitActive()
                                if (stillWaiting == null || waitingRound != round) break
                                val now = slowSends.landing(txId, withinMs = 500)
                                if (now is com.kachat.app.services.SlowSendRules.Landing.Landed && stillWaiting != null && waitingRound == round) {
                                    stillWaiting = null
                                    sentTransaction = shown.copy(txId = now.txId, amountSompi = slowSends.landedSompi(now.txId) ?: shown.amountSompi)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val error = result.exceptionOrNull()
            sendOutcomeUnknown = error is com.kachat.app.services.SendOutcomeUnknownException
            if (error is com.kachat.app.services.SendOutcomeUnknownException && !isSwapDeposit) onOutcomeUnknown?.invoke(error.txId)
            sendError = when (error) {
                is com.kachat.app.services.SendOutcomeUnknownException -> context.getString(R.string.send_outcome_unknown)
                is com.kachat.app.services.SendFeeChangedException ->
                    KaspaUnit.label(context.getString(R.string.send_fee_changed, KaspaUnit.plain(error.feeSompi)))
                else -> error?.takeIf { isGift || rule != null || recipientIsFixed }?.let { UserFacingError.message(it, context.getString(R.string.withdrawal_failed)) }
                    ?: error?.message ?: context.getString(R.string.withdrawal_failed)
            }
            // Nothing went out: the Review works the fee out again from today's coins (iOS
            // d23e6f7a), and the next swipe sends at that one.
            if (error is com.kachat.app.services.SendFeeChangedException) feeRefresh++
        }
        viewModel.sends.consume(sendId)
    }

    val amountSompi = KaspaUnit.sompiFromUserText(amountInput)
    // Only an address of the network the app runs on: the other network's is the same key on
    // another chain, refused with its own reason under the field (iOS ce20e87).
    val isValidAddress = remember(recipientInput) { KaspaAddress.isValidOnActiveNetwork(recipientInput.trim()) }
    val effectiveAddress = gift?.address ?: knsResolvedAddress ?: recipientInput
    /** Sending to yourself is allowed (iOS 289a5fed `quantumPaysItself`, owner 2026-12-09; the sixth 12-08 audit's L7 had
     *  refused it as a fee for nothing), except a quantum-protected address paying itself: the send puts its key on chain,
     *  so what came back would sit on an exposed key. Never in Compound, which merges an address into itself on purpose. */
    val quantumPaysItself = !isCompoundMode && if (isMulti) {
        picks.any { pick ->
            pick.spendingIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } == true &&
                pick.address(chattingAddress)?.trim()?.equals(effectiveAddress.trim(), ignoreCase = true) == true
        }
    } else {
        source.spendingIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } == true &&
            source.address(chattingAddress)?.trim()?.equals(effectiveAddress.trim(), ignoreCase = true) == true
    }
    val hasValidRecipient = if (isGift) gift != null else if (knsResolvedAddress != null) true else (isValidAddress && !isResolvingKns)
    /** Too little to be given as a gift, or put under a rule (iOS bbb15042 `giftProblem`). */
    // the pot takes no less than its own least (iOS 7e0a520b); only a waiting period's and the request pot's have one besides
    // (iOS 1e8a5e22, audit 2026-12-06 L3)
    val leastAdded = com.kachat.app.ui.screens.covenants.sendFixedRecipientLeast(isForInvites, fixedRecipient)
    // an Inheritance Vault's address whose date has passed, or a deleted vault's: no send goes there (iOS af4a0aff
    // `vaultProblem`, `InheritanceManager.refusal`)
    // a Timed Vault's Kaspa to the vault itself or to an Inheritance Vault (iOS 0c5a227d `vaultProblem`, owner 2026-12-16)
    val vaultRuleProblem: String? = if (rule == null || isGift || !hasValidRecipient || ruleManager == null) null else remember(effectiveAddress, rule) {
        val typed = effectiveAddress.trim()
        when {
            ruleManager.isOwn(typed, rule) -> com.kachat.app.services.covenants.VaultException(com.kachat.app.services.covenants.VaultException.Kind.OWN_ADDRESS).message
            runCatching { com.kachat.app.services.covenants.inheritanceManager(context).isVaultAddress(typed) }.getOrDefault(false) ->
                com.kachat.app.services.covenants.VaultException(com.kachat.app.services.covenants.VaultException.Kind.INHERITANCE).message
            else -> null
        }
    }
    val inheritanceRefusal: String? = vaultRuleProblem ?: if (isGift || !hasValidRecipient) null else remember(effectiveAddress, amountSompi) {
        runCatching { com.kachat.app.services.covenants.inheritanceManager(context).refusal(effectiveAddress.trim())?.message }.getOrNull()
    }
    /** A fixed quantum-protected source sent to itself: refused on To, since the From step that refuses it is skipped (iOS
     *  953af3a1 `lockedQuantumPaysItself`, audit 2026-12-21 L-Sends). */
    val lockedQuantumPaysItself = hasValidRecipient &&
        lockedSource?.spendingIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } == true &&
        lockedSource?.address(chattingAddress)?.trim()?.equals(effectiveAddress.trim(), ignoreCase = true) == true
    val quantumCantBeUsedHere = stringResource(R.string.swap09c_quantum_cant_use)
    /** What To refuses: a vault's or Inheritance's refusal, or [lockedQuantumPaysItself]. */
    val recipientProblem: String? = inheritanceRefusal ?: if (lockedQuantumPaysItself) quantumCantBeUsedHere else null
    /** Kaspa for one of the account's own vaults (iOS 0c5a227d `paysOwnVault`): its least, and the Chatting Address never pays it
     *  (owner, 2026-12-15: nothing on chain ties it to a vault). A fixed one from the first frame, before it's in the field. */
    val paysOwnVault: Boolean = rule == null && !isGift && remember(effectiveAddress, prefillAddress, recipientIsFixed) {
        val address = (if (recipientIsFixed) prefillAddress ?: effectiveAddress else effectiveAddress).trim()
        address.isNotEmpty() && (vaultManager.isVaultAddress(address) ||
            runCatching { com.kachat.app.services.covenants.inheritanceManager(context).isVaultAddress(address) }.getOrDefault(false))
    }
    /** Kaspa for one of the account's vaults never leaves the Chatting Address (iOS 0c5a227d `excludesChatting`, owner
     *  2026-12-15): nothing on chain ties it to a vault. From leaves it out, and the send refuses it. */
    val excludesChatting = paysOwnVault
    val inheritanceDepositNote: String? = if (isGift || !hasValidRecipient) null else remember(effectiveAddress) {
        runCatching { com.kachat.app.services.covenants.inheritanceManager(context).depositNote(effectiveAddress.trim()) }.getOrNull()
    }
    val giftProblem: String? = inheritanceRefusal ?: amountSompi?.takeIf { it > 0 }?.let { sompi ->
        when {
            paysOwnVault && sompi < com.kachat.app.services.covenants.WaitingPeriod.MINIMUM_DEPOSIT_SOMPI ->
                stringResource(R.string.covuibb_add_at_least, com.kachat.app.ui.screens.covenants.WaitingPeriodText.amount(com.kachat.app.services.covenants.WaitingPeriod.MINIMUM_DEPOSIT_SOMPI))
            recipientIsFixed && leastAdded != null && sompi < leastAdded ->
                stringResource(R.string.covuibb_add_at_least, com.kachat.app.ui.screens.covenants.WaitingPeriodText.amount(leastAdded))
            isGift && sompi < com.kachat.app.services.covenants.KaspaGift.MINIMUM_SOMPI ->
                stringResource(R.string.covuibb_gift_needs_at_least, com.kachat.app.ui.screens.covenants.WaitingPeriodText.amount(com.kachat.app.services.covenants.KaspaGift.MINIMUM_SOMPI))
            else -> null
        }
    }

    // What this amount costs at the chosen speed (iOS `.task(id: feeEstimationKey)`): re-estimated
    // when the recipient, the amount, the coins, From, the speed or a custom fee change. A bigger
    // extra can make the send take another coin, or no longer leave change worth keeping, so the
    // Normal base is estimated first (the speeds multiply it, and the editor's minimum) and then the
    // send's own shape with the extra in. A send that can't go throws: no fee, and the reason under
    // the fee card. Debounced; Send waits for it. [feeRefresh] works it out again on its own: a
    // send stopped because its fee went up, or Try Again under a failed estimate.
    LaunchedEffect(if (hasValidRecipient) feeRecipient else "", amountSompi, manualUtxos, sourceAddress, sourceIndex, feeTier, customExtraFeeSompi, feeRefresh, activeRequest, if (isMulti) picks else null) {
        val estimatedAmount = amountSompi?.takeIf { it > 0 }
        if (!hasValidRecipient || estimatedAmount == null || (isMulti && picks.isEmpty())) {
            normalFeeSompi = null
            builtFeeSompi = null
            coinsLeftBehind = 0
            multiPlan = null
            feeError = null
            isEstimatingFee = false
            return@LaunchedEffect
        }
        isEstimatingFee = true
        kotlinx.coroutines.delay(400)
        // a rule's send: the fee is the network's, and the rule may not be able to make it (iOS bbb15042)
        if (rule != null && ruleManager != null) {
            try {
                val quote = ruleManager.quote(rule, estimatedAmount, feeRecipient)
                ruleRate = quote.feeRate
                normalFeeSompi = quote.fee
                builtFeeSompi = quote.fee
                feeError = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                normalFeeSompi = null
                builtFeeSompi = null
                feeError = UserFacingError.message(e, context.getString(R.string.could_not_work_out_the_network_fee))
            }
            coinsLeftBehind = 0
            isEstimatingFee = false
            return@LaunchedEffect
        }
        val tier = feeTier
        val customExtra = customExtraFeeSompi
        // Multi Send: the plan the Review shows and the swipe sends (iOS 01fb2214)
        if (isMulti) {
            val picked = picks
            try {
                val base = viewModel.planMultiSend(picked, feeRecipient, estimatedAmount)
                val extra = com.kachat.app.util.SendFeeModel.extraFee(base.estimate.networkFeeSompi, tier.multiplier, customExtra)
                val paid = if (extra > 0L) viewModel.planMultiSend(picked, feeRecipient, estimatedAmount, extra) else base
                normalFeeSompi = base.estimate.networkFeeSompi
                builtFeeSompi = paid.estimate.networkFeeSompi + paid.estimate.foldedChangeSompi
                coinsLeftBehind = paid.estimate.coinsLeftBehind
                multiPlan = paid
                feeError = null
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                normalFeeSompi = null
                builtFeeSompi = null
                coinsLeftBehind = 0
                multiPlan = null
                feeError = UserFacingError.message(e, context.getString(R.string.could_not_work_out_the_network_fee))
            }
            isEstimatingFee = false
            return@LaunchedEffect
        }
        // A request to a chatting address goes out as a chat payment, its memo encrypted inside:
        // priced as that, not as a plain transfer (iOS 4f8e14bb).
        val chatPaymentRequest = activeRequest
            ?.takeIf { it.toChattingAddress && !com.kachat.app.services.WalletOnly.isOn && it.address.equals(feeRecipient, ignoreCase = true) && !isCompoundMode && requestChatViewModel != null }
        val chatPaymentPayload = chatPaymentRequest
            ?.let { com.kachat.app.util.MessageProtocol.estimatedPaymentPayloadSize(it.memo.trim(), estimatedAmount) }
            ?: 0
        // Priced as the chat payment it sends (audit A5): From a spending address no payload,
        // confirmed coins only, change on a fresh quantum-safe slot.
        val asChatPayment = chatPaymentRequest != null
        try {
            val base = viewModel.estimateSendFee(sourceAddress, sourceIndex, estimatedAmount, manualUtxos, recipientScriptLen, toAddress = feeRecipient, payloadSize = chatPaymentPayload, chatPayment = asChatPayment)
            val extra = com.kachat.app.util.SendFeeModel.extraFee(base.networkFeeSompi, tier.multiplier, customExtra)
            // With the extra in, its network fee already holds the extra; change too small to keep
            // goes on top.
            val paid = if (extra > 0L) {
                viewModel.estimateSendFee(sourceAddress, sourceIndex, estimatedAmount, manualUtxos, recipientScriptLen, extraFeeSompi = extra, toAddress = feeRecipient, payloadSize = chatPaymentPayload, chatPayment = asChatPayment)
            } else {
                base
            }
            normalFeeSompi = base.networkFeeSompi
            builtFeeSompi = paid.networkFeeSompi + paid.foldedChangeSompi
            coinsLeftBehind = paid.coinsLeftBehind
            feeError = null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("SendFlow", "Fee estimate failed for ${sourceAddress.redactedForLog()}", e)
            normalFeeSompi = null
            builtFeeSompi = null
            coinsLeftBehind = 0
            feeError = UserFacingError.message(e, context.getString(R.string.could_not_work_out_the_network_fee))
        }
        isEstimatingFee = false
    }

    // Max: fee-aware, from the funds this send actually spends. A spending address's Compound pins
    // one mass-safe transaction's worth of UTXOs (largest-first, <=cap) as the input set: it
    // consolidates one batch; repeat to reduce. Why it can't be worked out shows in red under the
    // amount, or on a compound's Review (iOS errorMessage).
    val setMaxAmount: () -> Unit = {
        usedMax = true
        sendError = null
        isEstimatingMax = true
        val request = maxRequest + 1
        maxRequest = request
        coroutineScope.launch {
            try {
                // everything one send from the rule can carry (iOS bbb15042)
                if (rule != null && ruleManager != null) {
                    val most = ruleManager.quote(rule, null, feeRecipient)
                    if (maxRequest != request) return@launch
                    fiatAmountState.setExactKas(KaspaUnit.plain(most.amount), fiatPriceInCurrency)
                    maxCapped = false
                    return@launch
                }
                // Room for the base fee and the Fast / Priority / custom extra, the extra derived
                // from Max's own base - never from a fee estimated for whatever amount was typed
                // before, which is how Max used to leave too little room for the extra.
                val maxTier = feeTier
                val maxCustomExtra = customExtraFeeSompi
                // A Compound consolidates the coins picked in Coin Control when there are any
                // (iOS 4f8e14bb); they go through the Max below, on exactly those coins.
                if (isMulti) {
                    // everything the picked addresses can send together in one transaction (iOS 01fb2214)
                    val max = viewModel.maxMultiSend(picks, feeRecipient, maxTier.multiplier, maxCustomExtra)
                    if (maxRequest != request) return@launch
                    fiatAmountState.setExactKas(KaspaUnit.plain(max.amountSompi), fiatPriceInCurrency)
                    maxCapped = max.cappedAtInputLimit
                } else if (isCompoundMode && spendingIndex != null && !coinsPickedByHand) {
                    val (maxSompi, chunk) = viewModel.maxConsolidatableChunk(fromAddress, spendingIndex, maxTier.multiplier, maxCustomExtra)
                    // a newer Max (another speed tapped meanwhile) decides the amount
                    if (maxRequest != request) return@launch
                    manualUtxos = chunk
                    // Exact to the sompi (iOS 83806b3d setMaxSompi), never through a Double.
                    fiatAmountState.setExactKas(KaspaUnit.plain(maxSompi), fiatPriceInCurrency)
                    // iOS SpendingAddressWithdrawView's Compound says nothing of the cap
                    maxCapped = false
                } else {
                    // A chat=1 request goes out as a chat payment: its Max leaves room for the
                    // payload it carries from the chatting address (audit A5).
                    val maxChatRequest = activeRequest
                        ?.takeIf { it.toChattingAddress && !com.kachat.app.services.WalletOnly.isOn && it.address.equals(feeRecipient, ignoreCase = true) && !isCompoundMode && requestChatViewModel != null }
                    val max = viewModel.estimateMaxSendableAmount(
                        sourceAddress, sourceIndex, manualUtxos, maxTier.multiplier, maxCustomExtra, recipientScriptLen,
                        // priced on the largest amount there can be: the payload's amount field only grows with it
                        payloadSize = maxChatRequest?.let { com.kachat.app.util.MessageProtocol.estimatedPaymentPayloadSize(it.memo.trim(), Long.MAX_VALUE / 4) } ?: 0,
                        chatPayment = maxChatRequest != null,
                    )
                    if (maxRequest != request) return@launch
                    // a gift leaves enough behind for the note that brings it back from the words (iOS bbb15042)
                    val maxSompi = if (isGift) com.kachat.app.ui.screens.covenants.CovenantTime.giftMax(max.amountSompi, source is SendSource.Chatting, max.cappedAtInputLimit) else max.amountSompi
                    fiatAmountState.setExactKas(KaspaUnit.plain(maxSompi), fiatPriceInCurrency)
                    maxCapped = max.cappedAtInputLimit && !(isCompoundMode && coinsPickedByHand)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (maxRequest == request) {
                    Log.w("SendFlow", "Max estimate failed for ${sourceAddress.redactedForLog()}", e)
                    sendError = UserFacingError.message(e, context.getString(R.string.could_not_work_out_the_maximum))
                    maxCapped = false
                }
            } finally {
                if (maxRequest == request) isEstimatingMax = false
            }
        }
    }
    /** Why Max isn't the whole balance: one transaction spends at most
     *  [com.kachat.app.util.KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION] coins, and this address
     *  holds more (iOS `maxCappedNote`). */
    val maxInputLimit = com.kachat.app.util.KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION
    val maxCappedNote = if (isMulti) {
        stringResource(R.string.w56_max_one_tx, maxInputLimit)
    } else if (isCompoundMode) {
        stringResource(R.string.max_capped_compound, maxInputLimit, maxInputLimit)
    } else {
        stringResource(R.string.max_capped_send, maxInputLimit)
    }
    // Compound's recipient and amount are set when it opens: it opens on its Max (iOS `.task`).
    LaunchedEffect(Unit) {
        if (isCompoundMode) setMaxAmount()
    }
    // The fee speed, a custom fee or From changed while the amount is Max: Max is worked out again
    // for it, or the send would need more than the coins hold (iOS bc3e1ff3). A key typed since
    // Max leaves the amount alone. Coin control's change calls it itself, below.
    val maxInputs = listOf(feeTier, customExtraFeeSompi, source, picks)
    var maxInputsSeen by remember { mutableStateOf(maxInputs) }
    LaunchedEffect(maxInputs) {
        if (maxInputs == maxInputsSeen) return@LaunchedEffect
        // other picks: coins picked on one address can't pay from others, and the plan is made again (iOS 01fb2214)
        if (maxInputs[3] != maxInputsSeen[3]) {
            multiPlan = null
            manualUtxos = null
        }
        maxInputsSeen = maxInputs
        if (usedMax && (!allowsSeveral || picks.isNotEmpty())) setMaxAmount()
    }
    // what it costs depends on the address it goes to: Max is worked out again for it (iOS 47463893, audit 2026-12-17 M6)
    var maxRecipientSeen by remember { mutableStateOf(effectiveAddress.trim()) }
    LaunchedEffect(effectiveAddress.trim(), hasValidRecipient) {
        val now = effectiveAddress.trim()
        if (now == maxRecipientSeen) return@LaunchedEffect
        maxRecipientSeen = now
        if (usedMax && hasValidRecipient && !isCompoundMode && (!allowsSeveral || picks.isNotEmpty())) setMaxAmount()
    }
    // The swipe waits for the amount and the fee it shows to be the ones that will be sent: not
    // while Max or the fee is being worked out again, and not when the fee couldn't be (iOS
    // `canSend`). The send passes the extra derived from that fee.
    val canSend = !isSending && hasValidRecipient && (amountSompi ?: 0) > 0 && giftProblem == null &&
        !isEstimatingMax && !isEstimatingFee && feeError == null && totalFeeSompi != null
    val send: () -> Unit = send@{
        // the source is acted on by index: refuse if that index isn't the address shown (an
        // account switched under a locked source; iOS 09c9e601, audit 2026-11-28 L7)
        if (!isCompoundMode && canSend && !sendSourceMatchesAccount(source, source.spendingIndex?.let { viewModel.spendingAddressAt(it) })) {
            sendError = context.getString(R.string.swap09c_not_this_account)
            return@send
        }
        // its date may have passed while the Review was up (iOS af4a0aff)
        if (!isGift && canSend) {
            val refused = runCatching { com.kachat.app.services.covenants.inheritanceManager(context).refusal(effectiveAddress.trim())?.message }.getOrNull()
            if (refused != null) {
                sendError = refused
                return@send
            }
        }
        // the From step never offers it; refused here too (iOS 0c5a227d `excludesChatting`)
        if (canSend && excludesChatting && (if (isMulti) SendSource.Chatting in picks else source == SendSource.Chatting)) {
            sendError = context.getString(R.string.integ_send_not_from_chatting)
            return@send
        }
        amountSompi?.takeIf { canSend }?.let {
            sendError = null
            if (SendFailureSimulation.isEnabled) {
                viewModel.sends.start(sendId)
                coroutineScope.launch {
                    kotlinx.coroutines.delay(SendFailureSimulation.DELAY_MS)
                    viewModel.sends.finish(sendId, Result.failure(SendFailureSimulation.error()))
                }
                return@let
            }
            val request = activeRequest
            val recipient = effectiveAddress.trim()
            // a send is going to the reserved Fresh Address: the next one is another (iOS 47463893)
            viewModel.usedSelfSendAddress(recipient)
            if (rule != null) {
                // The rule puts it on hold (iOS bbb15042). It goes on whatever becomes of this screen, and it's
                // on Covenants' list from before it leaves.
                val manager = ruleManager ?: return@let
                val name = knsResolvedDomain
                    ?: com.kachat.app.services.AddressBookManager.shared?.entry(recipient)?.customName
                    ?: prefillName?.takeIf { recipient == prefillAddress }
                    // picked from Your Other Addresses: its name, as Review showed it (iOS `recipientName`)
                    ?: ownPick?.takeIf { it.first == recipient }?.second
                val sompi = it
                // what the Review showed: one that would pay more doesn't go
                val expectedFee = totalFeeSompi
                viewModel.sends.start(sendId)
                coroutineScope.launch {
                    val result: Result<String> = try {
                        val hold = manager.start(rule, sompi, recipient, name, expectedFee, ruleRate)
                        ruleHold = hold
                        ruleSentTo = name ?: recipient
                        Result.success(hold.txId)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        viewModel.sends.finish(sendId, Result.failure(com.kachat.app.services.SendOutcomeUnknownException("", e)))
                        throw e
                    } catch (e: Exception) {
                        Result.failure(e)
                    }
                    viewModel.sends.finish(sendId, result)
                }
                return@let
            }
            if (isGift) {
                // A gift only ever goes to the address made for it, and is written down before its Kaspa moves
                // (iOS bbb15042 `willSend`): whatever happens next, K knows where it went.
                val manager = giftManager ?: return@let
                var draft = gift ?: return@let
                val lifetime = giftLifetime
                val pickedDay = giftDayMs
                val sompi = it
                val extra = extraFeeSompi
                val utxos = manualUtxos
                val fromIndex = sourceIndex
                val payingAddress = sourceAddress
                val expectedFee = totalFeeSompi
                // From a chat: what's left on the Chatting Address after it, now, not when this opened - too little to send
                // a message, the link shows here as a QR code instead of waiting in a composer that can't send it (iOS
                // 7d3fc478, audit 2026-12-08-4 M9, 2026-12-08-5 L6)
                val linkGoesToChat = onGiftLink != null && !(fromIndex == null &&
                    viewModel.balanceSompi.value < sompi + (expectedFee ?: 0L) + 1_000_000L)
                giftLinkGoesToChat = linkGoesToChat
                val giftLinkTo = onGiftLink
                // the chat's panel stays while this runs, the address check included (iOS 7d3fc478 `giftGuard`, audit
                // 2026-12-08-5 M3)
                val guardRef = giftGuard
                guardRef?.isSending = true
                viewModel.sends.start(sendId)
                // heard even if this screen is gone by then: its address says whether a lost one went
                viewModel.sends.whenFinished(sendId) { ended ->
                    guardRef?.isSending = false
                    // from a chat, with this screen gone by then: the chat says what happened, since nothing here can
                    // (iOS 7d3fc478 `onGiftNotice`, audit 2026-12-08-5 M4)
                    val screenGone = giftLinkTo != null && !viewModel.sends.isOpen(sendId)
                    val findAgain = context.getString(R.string.a7db734_find_gift_again)
                    ended.onSuccess { txId ->
                        manager.didSend(draft, txId)
                        // the gift's link to the chat, whether or not this is still up (iOS 7d3fc478)
                        if (linkGoesToChat) giftLinkTo?.invoke(draft.link.url)
                        else if (screenGone) IosToasts.error(findAgain)
                    }
                        .onFailure { error ->
                            if (error is com.kachat.app.services.SendOutcomeUnknownException) manager.didLose(draft)
                            if (screenGone && error !is kotlinx.coroutines.CancellationException) {
                                IosToasts.error(
                                    if (error is com.kachat.app.services.SendOutcomeUnknownException) {
                                        com.kachat.app.util.UserFacingError.message(error, error.message.orEmpty()) + "\n" + findAgain
                                    } else {
                                        com.kachat.app.util.UserFacingError.message(error, "The send didn't go out.")
                                    },
                                )
                            }
                        }
                }
                // Once swiped, the address check and the send go on whatever becomes of this screen: a route or a tab
                // switch mid-check never drops the gift silently (iOS 7d3fc478 `GiftSendGuard`, audit 2026-12-08-5 H1).
                // Cancel can't close it while it sends (the swipe screen covers it).
                viewModel.viewModelScope.launch {
                    try {
                        val now = System.currentTimeMillis()
                        if (com.kachat.app.ui.screens.covenants.CovenantTime.isNearlyOver(draft.link.expiresAt, now)) {
                            // left on the Review until a gift for a few minutes was nearly over: its time starts again (iOS ecf192bc)
                            draft = manager.draft(com.kachat.app.ui.screens.covenants.CovenantTime.giftUntil(lifetime, pickedDay, now))
                                ?: throw com.kachat.app.services.covenants.KaspaGiftException(com.kachat.app.services.covenants.KaspaGiftManager.Failure.SIGNED_OUT)
                            gift = draft
                        }
                        // never to an address with a history (iOS f5def5c8, audit 2026-12-05 M1, L1)
                        draft = manager.withoutHistory(draft, com.kachat.app.ui.screens.covenants.CovenantTime.giftUntil(lifetime, pickedDay, now))
                        gift = draft
                        manager.willSend(draft, sompi)
                        // made for the account that pays it, or nothing goes
                        if (!draft.owner.equals(viewModel.address.value, ignoreCase = true)) throw com.kachat.app.services.SendAccountChangedException()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        viewModel.sends.finish(sendId, Result.failure(e))
                        throw e
                    } catch (e: Exception) {
                        viewModel.sends.finish(sendId, Result.failure(e))
                        return@launch
                    }
                    if (fromIndex != null) {
                        viewModel.withdrawFromSpendingAddress(sendId, fromIndex, draft.address, sompi, feeRateOverride = null, manualUtxos = utxos, extraFeeSompi = extra, expectedFeeSompi = expectedFee, expectedAddress = payingAddress)
                    } else {
                        viewModel.onSendClicked(sendId, draft.address, sompi, feeRateOverride = null, manualUtxos = utxos, extraFeeSompi = extra, expectedFeeSompi = expectedFee)
                    }
                }
                return@let
            }
            onWillSend?.invoke()
            if (isSwapDeposit) {
                // heard even if this screen is gone by then: an exchange already paid never asks to be paid again
                viewModel.sends.whenFinished(sendId) { ended ->
                    ended.onSuccess { txId -> onSent?.invoke(txId) }
                        .onFailure { error -> if (error is com.kachat.app.services.SendOutcomeUnknownException) onOutcomeUnknown?.invoke(error.txId) }
                }
            }
            // Multi Send (iOS 01fb2214): from every picked address that the plan the Review showed spends, in one
            // transaction; refused when the coins changed so that other addresses would pay
            if (isMulti) {
                viewModel.sendMulti(
                    sendId, picks, recipient, it, extraFeeSompi, expectedFeeSompi = totalFeeSompi,
                    expectedFrom = multiPlan?.leaving?.map { pair -> pair.first }?.toSet(),
                )
                return@let
            }
            // No rate override: the engine prices the base at the network minimum, and the speed
            // or custom fee goes on top as the flat extra shown (SendFeeModel).
            // (a wallet-only account has no chats: a plain send, iOS 5.6 audit 2026-12-16 WO-2)
            if (request != null && !isCompoundMode && request.toChattingAddress && !com.kachat.app.services.WalletOnly.isOn &&
                request.address.equals(recipient, ignoreCase = true) && requestChatViewModel != null
            ) {
                // A chatting address (iOS c6851d6): a chat payment from the From address, the memo
                // encrypted to them inside it - it lands in your chat with them like any payment
                // from the chat (iOS 6333dd3 sendPayment(sourceSpendingIndex:)). With no contact to
                // pay as (one of your own accounts) it goes as a plain send from the same address.
                viewModel.sends.start(sendId)
                val sompi = it
                val extra = extraFeeSompi
                val utxos = manualUtxos
                val fromIndex = sourceIndex
                // what the Review showed: a send rebuilt at the swipe that would pay more doesn't go
                val expectedFee = totalFeeSompi
                coroutineScope.launch {
                    if (requestChatViewModel.ensurePaymentRequestContact(recipient)) {
                        requestChatViewModel.sendPayment(
                            contactId = recipient,
                            amount = KaspaUnit.plain(sompi),
                            note = request.memo,
                            sourceSpendingIndex = fromIndex,
                            extraFeeSompi = extra,
                            manualUtxos = utxos,
                            expectedFeeSompi = expectedFee,
                        ) { ok, error, txId ->
                            if (ok && txId.isNullOrEmpty()) {
                                // Deferred (no confirmed inputs yet): the retry timer owns it and
                                // the bubble is already in the chat, but nothing has been sent to
                                // confirm, so it just closes (iOS bfe9f022).
                                viewModel.sends.close(sendId)
                                viewModel.sends.finish(sendId, Result.success(""))
                                onDone()
                            } else {
                                // Try Again goes back to a Review with the fee of today's coins
                                // (iOS 4f8e14bb, on a fee that changed; the callback's reason is
                                // only text, so any failure works it out again).
                                if (!ok) feeRefresh++
                                viewModel.sends.finish(
                                    sendId,
                                    if (ok && txId != null) Result.success(txId)
                                    // Not ok with a transaction id: it may have gone, so it stays
                                    // an unknown outcome (Not confirmed, no Try Again).
                                    else if (txId != null) Result.failure(com.kachat.app.services.SendOutcomeUnknownException(txId, IllegalStateException(error)))
                                    else Result.failure(IllegalStateException(error ?: context.getString(R.string.withdrawal_failed)))
                                )
                            }
                        }
                    } else if (fromIndex != null) {
                        viewModel.withdrawFromSpendingAddress(sendId, fromIndex, recipient, sompi, feeRateOverride = null, manualUtxos = utxos, extraFeeSompi = extra, expectedFeeSompi = expectedFee, expectedAddress = sourceAddress)
                    } else {
                        viewModel.onSendClicked(sendId, recipient, sompi, feeRateOverride = null, manualUtxos = utxos, extraFeeSompi = extra, expectedFeeSompi = expectedFee)
                    }
                }
            } else if (sourceIndex != null) {
                // what the Review showed: a send rebuilt at the swipe that would pay more doesn't go
                // acted on by index: the send refuses if that index is no longer this address (iOS
                // 5d9bb760, audit 2026-12-01 L1)
                viewModel.withdrawFromSpendingAddress(sendId, sourceIndex, recipient, it, feeRateOverride = null, manualUtxos = manualUtxos, extraFeeSompi = extraFeeSompi, expectedFeeSompi = totalFeeSompi, expectedAddress = sourceAddress)
            } else {
                viewModel.onSendClicked(sendId, recipient, it, feeRateOverride = null, manualUtxos = manualUtxos, extraFeeSompi = extraFeeSompi, expectedFeeSompi = totalFeeSompi)
            }
        }
    }

    // MARK: The steps (iOS bc3e1ff3)

    val dismissKeyboard = rememberDismissSystemKeyboard()
    /** The step a send opens on: Compound UTXOs and a website's send straight to the Review (its
     *  recipient and amount are set), a payment request or a pre-filled recipient to From (or
     *  Amount, when From is fixed). */
    val afterRecipient = if (onlySource == null && rule == null) SendKaspaStep.FROM else SendKaspaStep.AMOUNT
    val initialStep = when {
        isCompoundMode || siteHost != null || isSwapDeposit -> SendKaspaStep.REVIEW
        // a gift starts on where it comes from, then the amount (iOS 5cea3c5d, owner 2026-12-06)
        isGift -> if (onlySource == null) SendKaspaStep.FROM else SendKaspaStep.AMOUNT
        paymentRequest != null || prefillAddress != null -> afterRecipient
        else -> SendKaspaStep.RECIPIENT
    }
    var step by remember { mutableStateOf<SendKaspaStep?>(null) }
    val currentStep = step ?: initialStep
    /** A gift's amount step has been on screen: From has a Back to it (iOS 1e8a5e22 `giftAmountSeen`). */
    var giftAmountSeen by remember { mutableStateOf(false) }
    /** Where Back goes from a step; null for the first one. A payment request opened from a link
     *  has no To step (its address is fixed). */
    fun backStep(from: SendKaspaStep): SendKaspaStep? = when (from) {
        SendKaspaStep.RECIPIENT -> null
        SendKaspaStep.EXPIRY -> SendKaspaStep.AMOUNT
        // a gift's From opened from its amount goes back to it, Cancel no longer the only way and losing the amount
        // (iOS 1e8a5e22, audit 2026-12-06 L12)
        SendKaspaStep.FROM -> if (isGift) (if (giftAmountSeen) SendKaspaStep.AMOUNT else null)
            else if (paymentRequest != null || recipientIsFixed) null else SendKaspaStep.RECIPIENT
        SendKaspaStep.AMOUNT -> when {
            isGift -> if (onlySource == null) SendKaspaStep.FROM else null
            onlySource == null && rule == null -> SendKaspaStep.FROM
            // a fixed address (a vault, a pot) is never shown to be changed (iOS `backStep`)
            isCompoundMode || paymentRequest != null || (recipientIsFixed && rule == null) -> null
            else -> SendKaspaStep.RECIPIENT
        }
        SendKaspaStep.REVIEW -> if (isCompoundMode || siteHost != null || isSwapDeposit) null else SendKaspaStep.AMOUNT
        SendKaspaStep.FEE -> SendKaspaStep.REVIEW
        SendKaspaStep.LINK -> null
    }
    fun go(next: SendKaspaStep) {
        dismissKeyboard()
        if (next == SendKaspaStep.RECIPIENT && activeRequest != null && paymentRequest == null) {
            // back from a pasted request: start the recipient over
            activeRequest = null
            recipientInput = ""
            amountInput = ""
            fiatAmountState.onDisplayTextChange("", fiatPriceInCurrency)
            usedMax = false
        }
        if (isGift && next == SendKaspaStep.AMOUNT) giftAmountSeen = true
        step = next
    }
    LaunchedEffect(giftSent) { if (giftSent) go(SendKaspaStep.LINK) }

    /** The amount is more than the From address holds. */
    val exceedsBalance = amountSompi != null && sourceBalanceSompi != null && amountSompi > sourceBalanceSompi
    val canContinueFromAmount = hasValidRecipient && (amountSompi ?: 0) > 0 && !exceedsBalance && !isEstimatingMax &&
        giftProblem == null && (rule == null || feeError == null)
    val screenTitle = when {
        // "Kaspa Gift" (iOS ea45b47c)
        isGift -> stringResource(R.string.linksbb_kaspa_gift)
        isForInvites -> stringResource(R.string.invui7e_add_to_the_pot)
        // a gift for someone who asked is a gift (iOS 1e8a5e22)
        recipientIsFixed -> stringResource(
            if (fixedRecipient == com.kachat.app.ui.screens.covenants.SendFixedRecipient.PERSON) R.string.covuibb_gift_kaspa else R.string.covuibb_add_kaspa
        )
        isCompoundMode -> stringResource(R.string.compound_utxos)
        activeRequest != null && siteHost == null && !isSwapDeposit -> stringResource(R.string.pr_payment_request)
        else -> title
    }
    /** The request's card: a payment request's, or the website that asked for this send (iOS
     *  48f5c357 `requestSummary`). */
    val requestSummary: @Composable (com.kachat.app.models.PaymentRequest) -> Unit = { request ->
        if (siteHost != null) SiteRequestNote(siteHost) else PaymentRequestSummary(request = request)
    }
    /** The recipient's name: the domain it resolved from, else its Contacts name. */
    val trimmedRecipient = effectiveAddress.trim()
    val savedRecipientName = remember(trimmedRecipient) {
        com.kachat.app.services.AddressBookManager.shared?.entry(trimmedRecipient)?.customName
    }
    // a resolved username shows on Review only once verified, as "@name" (SendReviewParty, iOS f5def5c8)
    val recipientName = knsResolvedDomain ?: savedRecipientName
        ?: prefillName?.takeIf { trimmedRecipient == prefillAddress || isSwapDeposit }
        // picked from Your Other Addresses: its name (iOS 47463893)
        ?: ownPick?.takeIf { it.first == trimmedRecipient }?.second
    val ruleName = remember(rule) { rule?.let { com.kachat.app.ui.screens.covenants.WaitingPeriodText.title(it.wait) } }
    val sourceName = if (isCompoundMode) stringResource(R.string.send_this_address)
        else if (isMulti) stringResource(R.string.w56_n_addresses, picks.size)
        else ruleName ?: sendSourceTitle(source)
    val feeText = totalFeeSompi?.let { "${KaspaUnit.plain(it)} ${KaspaUnit.symbol}" }
    val openFeeEditor: () -> Unit = {
        totalFeeSompi?.let {
            feeDraft = KaspaUnit.plain(it)
            go(SendKaspaStep.FEE)
        }
    }
    /** A typed fee past 1 KAS, waiting for "Use a High Fee?" (iOS 1c54aa68, audit 2026-12-10-6 MO4). */
    var pendingSendHighFee by remember { mutableStateOf<Long?>(null) }
    /** The fee editor's whole fee, never under the network's minimum, then back to the Review. */
    fun applyTypedFee(typed: Long) {
        val base = normalFeeSompi ?: return
        customExtraFeeSompi = (typed - base).coerceAtLeast(0L)
        go(SendKaspaStep.REVIEW)
    }
    pendingSendHighFee.let { highFee ->
        com.kachat.app.ui.components.HighFeeQuestion(
            isPresented = highFee != null,
            note = stringResource(R.string.send_fee_much_more),
            onDone = { pendingSendHighFee = null },
            onUse = { if (highFee != null) applyTypedFee(highFee) },
        )
    }

    // Back is the step's Back, else Cancel; Cancel closes the send at any time, as iOS's does -
    // mid-send too.
    /** A chat's gift whose send got no answer: its Review is final (Done), never a second send to the same address (iOS
     *  7d3fc478 `giftOutcomeUnknown`, audit 2026-12-08-5 M1). */
    val giftOutcomeUnknown = inlineChat && isGift && sendOutcomeUnknown && sendError != null
    BackHandler {
        // a swap's deposit on its way stays until it's answered: closed, nothing would mark it sent
        // and the swap would offer to pay again (iOS's sheet can't be closed there either). So does a
        // website's, which waits for the txid, a gift's, whose QR code comes next, and a rule's.
        if ((isSwapDeposit || siteHost != null || isGift || rule != null || recipientIsFixed) && (isSending || sendResult != null)) return@BackHandler
        // a chat's gift whose answer was lost: nothing to go back to (iOS 7d3fc478, M1)
        if (giftOutcomeUnknown && currentStep == SendKaspaStep.REVIEW) {
            onDone()
            return@BackHandler
        }
        val back = backStep(currentStep)
        if (back != null) go(back) else onDone()
    }

    // The recipient scanner and coin control are sheets over the send, as iOS's
    // SpendingAddressWithdrawView and WithdrawKaspaView present QRScannerView and CoinControlView.
    if (showScanner) {
        QrScannerSheet(
            onScanned = { scanned -> recipientInput = KaspaAddress.fromScanned(scanned) },
            onDismiss = { showScanner = false }
        )
    }

    if (showCoinControl) {
        CoinControlSheet(
            fromAddress = sourceAddress,
            fetchUtxos = { addr -> viewModel.fetchUtxosForCoinControl(addr) },
            initialSelection = manualUtxos,
            chattingAddress = chattingAddress,
            onDone = { selection ->
                manualUtxos = selection
                coinsPickedByHand = !selection.isNullOrEmpty()
                if (usedMax) setMaxAmount()
            },
            onDismiss = { showCoinControl = false }
        )
    }

    // closed by a route while it said it's waiting: watched in the background again (iOS 47463893 `leaveAll`)
    DisposableEffect(Unit) {
        onDispose { if (stillWaiting != null) slowSends.leaveAll() }
    }
    // its fee being raised takes the screen's place (iOS 47463893 `raising`)
    raising?.let { id ->
        RaiseFeeScreen(id = id, onDone = onDone, onReplaced = { txId -> if (isSwapDeposit) onSent?.invoke(txId) })
        return
    }

    val stepFromLabel = stringResource(R.string.from)
    val stepToLabel = stringResource(R.string.to)
    // To's Your Other Addresses (iOS 47463893, owner 2026-12-17): its dropdown, the addresses in it, and a fresh one
    // a vault's send lists them too (iOS loads them whatever the rule)
    val ownEntries = if (currentStep == SendKaspaStep.RECIPIENT && !isCompoundMode && !isGift && !com.kachat.app.services.ChatOnly.isOn) rememberOwnAddressEntries(viewModel) else emptyList()
    val knownChattingForOwn by viewModel.knownChattingSompi.collectAsState()
    val pickFresh: () -> Unit = fresh@{
        if (isFindingOwn) return@fresh
        isFindingOwn = true
        ownProblem = null
        val typed = recipientInput
        coroutineScope.launch {
            val fresh = viewModel.freshSelfSendAddress()
            isFindingOwn = false
            // something else typed, or the step left, meanwhile
            if (currentStep != SendKaspaStep.RECIPIENT || recipientInput != typed) return@launch
            if (fresh == null) {
                ownProblem = context.getString(R.string.a1c54_cov_couldnt_reach_network)
                return@launch
            }
            ownPick = fresh to context.getString(R.string.w56_fresh_address)
            recipientInput = fresh
        }
    }
    val ownChoices = ownAddressChoices(
        entries = ownEntries,
        fixedFrom = lockedSource?.address(chattingAddress),
        chattingAddress = chattingAddress,
        chattingSompi = knownChattingForOwn,
        isQuantumSpent = { viewModel.isQuantumAddressSpentLocally(it) },
        onPick = { address, name ->
            ownProblem = null
            ownPick = address to name
            recipientInput = address
        },
        onFresh = pickFresh,
    )
    LaunchedEffect(ownChoices.size, ownEntries) { ownMenu.refresh(ownChoices) }
    // a gift's From and its calendar are opened from the amount, and go back to it (iOS bbb15042)
    SendStepTransition(currentStep, order = { if (isGift) giftStepOrder(it) else it.ordinal }) { shown ->
        when (shown) {
            // Step 1 - To
            SendKaspaStep.RECIPIENT -> Box(Modifier.fillMaxSize()) {
            SendStepScreen(
                title = screenTitle,
                onCancel = onDone,
                canContinue = hasValidRecipient && recipientProblem == null,
                onContinue = { go(afterRecipient) },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp)
                        .padding(top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SendStepQuestion(stringResource(R.string.send_step_who_to))
                    SendRecipientCard(
                        input = recipientInput,
                        onInputChange = { input ->
                            // A payment request pasted in fills in everything it carries (iOS
                            // c6851d6), as iOS's WithdrawKaspaView, and moves on.
                            val pasted = (KaChatLink.findFirst(input.trim())?.ref as? KaChatLinkRef.PaymentRequest)?.request
                            if (pasted != null && rule != null) {
                                // a send on hold only pays an address: nothing of the request goes with it
                                // (iOS bbb15042, audit 2026-12-04 L5)
                                recipientInput = pasted.address
                            } else if (pasted != null) {
                                applyRequest(pasted)
                                go(afterRecipient)
                            } else {
                                // An all-caps address (a compact QR code's "KASPA:QR...") is kept
                                // lowercase, as it is sent and saved (iOS 83806b3d `normalizedCase`).
                                recipientInput = if (KaspaAddress.hasAddressPrefix(input.trim())) KaspaAddress.normalizedCase(input) else input
                            }
                        },
                        isResolving = isResolvingKns,
                        resolvedAddress = knsResolvedAddress,
                        resolvedName = knsResolvedDomain,
                        nameResolutions = nameResolutions,
                        selectedTld = selectedTld,
                        onSelectResolution = selectResolution,
                        lookupError = recipientProblem ?: knsError,
                        isValidAddress = isValidAddress,
                        onScan = { showScanner = true },
                        focusOnAppear = true,
                        // Send Kaspa's own addresses (iOS 47463893): not where the recipient is fixed, a gift or Compound
                        // a vault's send has it too (iOS ContactsView `recipientStep` passes it whatever the rule)
                        ownMenu = if (com.kachat.app.services.ChatOnly.isOn || isCompoundMode || isGift || recipientIsFixed || siteHost != null || isSwapDeposit) null else ownMenu,
                        ownChoices = { ownChoices },
                        isFindingOwn = isFindingOwn,
                    )
                    ownProblem?.let { Text(it, color = LocalAppColors.current.danger, fontSize = 13.sp) }
                }
            }
            // drawn over the whole step, growing out of the pill
            com.kachat.app.ui.components.PanelMenuOverlay(ownMenu)
            }

            // Expires (iOS 7d3fc478 `expiryStep`, owner 2026-12-08: time frames are never a row of pills): each length a
            // row, picked and back to the amount; Choose a Date opens the calendar here, Done takes it
            SendKaspaStep.EXPIRY -> SendStepScreen(
                title = stringResource(R.string.kn_expires),
                continueTitle = stringResource(R.string.done),
                onBack = {
                    // Back keeps what was set: a date moved on the calendar isn't taken (iOS 7d3fc478, audit 2026-12-08-4 L11)
                    val shownGift = gift
                    if (giftLifetime == null && shownGift != null) giftDayMs = shownGift.link.expiresAt
                    go(SendKaspaStep.AMOUNT)
                },
                onCancel = onDone,
                canContinue = true,
                onContinue = {
                    if (choosingGiftDate) {
                        giftLifetime = null
                        makeGift()
                    }
                    go(SendKaspaStep.AMOUNT)
                },
                compact = inlineChat,
            ) {
                KaspaGiftExpiryChoices(
                    compact = inlineChat,
                    lifetimeMs = giftLifetime,
                    choosingDate = choosingGiftDate,
                    onLifetime = { lifetime ->
                        choosingGiftDate = false
                        giftLifetime = lifetime
                        makeGift()
                        go(SendKaspaStep.AMOUNT)
                    },
                    onChooseDate = {
                        // no date picked yet: the calendar opens on today (iOS ecf192bc)
                        if (giftLifetime != null) giftDayMs = com.kachat.app.ui.screens.covenants.CovenantTime.earliestGiftDay(System.currentTimeMillis())
                        choosingGiftDate = true
                    },
                    calendar = {
                        KaspaGiftCalendar(initialMs = giftDayMs, endsOn = { until -> giftManager?.freeExpiry(until) }, onChange = { giftDayMs = it })
                    },
                )
            }

            // Step 2 - From
            SendKaspaStep.FROM -> SendStepScreen(
                title = screenTitle,
                onBack = backStep(SendKaspaStep.FROM)?.let { back -> { go(back) } },
                onCancel = onDone,
                // one list (iOS 47463893): one or several ticked where several may be
                canContinue = (if (allowsSeveral) picks.isNotEmpty() && !(excludesChatting && SendSource.Chatting in picks)
                    else !(excludesChatting && source == SendSource.Chatting)) && !quantumPaysItself,
                onContinue = { go(SendKaspaStep.AMOUNT) },
                compact = inlineChat,
            ) {
                // picked before the recipient became that same quantum-protected address: it isn't in the list any more
                LaunchedEffect(Unit) {
                    if (quantumPaysItself && picks.isNotEmpty()) {
                        setPicks(picks.filterNot { pick ->
                            pick.spendingIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } == true &&
                                pick.address(chattingAddress).equals(effectiveAddress.trim(), ignoreCase = true)
                        })
                    }
                    // one of your vaults never takes Kaspa from the Chatting Address, picked before the recipient changed or not
                    if (allowsSeveral && excludesChatting && SendSource.Chatting in picks) setPicks(picks.filter { it != SendSource.Chatting })
                }
                SendFromListContent(
                    source = source,
                    onSourceChange = { picked ->
                        if (picked != source) {
                            picks = emptyList()
                            source = picked
                            // coins picked on one address can't pay from another
                            manualUtxos = null
                            coinsPickedByHand = false
                        }
                    },
                    allowsSeveral = allowsSeveral,
                    picks = picks,
                    onPicksChange = { next ->
                        if (next != picks) {
                            setPicks(next)
                            manualUtxos = null
                            coinsPickedByHand = false
                        }
                    },
                    wasTicked = wasTicked,
                    onTicked = { wasTicked = true },
                    recipient = effectiveAddress.trim(),
                    excludeChatting = excludesChatting,
                    walletViewModel = viewModel,
                    balanceFailed = sourceBalanceState?.failed == true,
                    onRetryBalance = sourceBalanceState?.retry,
                    compact = inlineChat,
                    // no line for a quantum-protected From paying itself: that address isn't in the list at all (iOS 5.6,
                    // owner 2026-12-17: picked and then refused, it only confused); Continue stays off until another is picked
                )
            }

            // Step 3 - Amount
            SendKaspaStep.AMOUNT -> SendStepScreen(
                title = screenTitle,
                onBack = backStep(SendKaspaStep.AMOUNT)?.let { back -> { go(back) } },
                onCancel = onDone,
                continueTitle = stringResource(R.string.review),
                canContinue = canContinueFromAmount,
                // a gift's time counts from now, not from when this opened
                onContinue = { if (isGift) makeGift { go(SendKaspaStep.REVIEW) } else go(SendKaspaStep.REVIEW) },
                compact = inlineChat,
            ) {
                if (isGift) com.kachat.app.ui.screens.covenants.KaspaGiftSetup(
                    compact = inlineChat,
                    sourceName = sourceName,
                    onFrom = { go(SendKaspaStep.FROM) },
                    // Expires: one pill, opening its choice step (iOS 7d3fc478 `giftPills`); the length picked, or the date
                    expiresTitle = giftLifetime?.let { com.kachat.app.ui.screens.covenants.KaspaGiftText.length(it) }
                        ?: com.kachat.app.ui.screens.covenants.KaspaGiftText.shortDay(gift?.link?.expiresAt ?: giftDayMs),
                    onExpires = {
                        // the calendar open when a date is what's picked
                        choosingGiftDate = giftLifetime == null
                        go(SendKaspaStep.EXPIRY)
                    },
                ) else Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // "To alice.kachat" (or the address) and "From Chatting Address".
                    SendStepChip(stepToLabel, recipientName ?: trimmedRecipient, isAddress = recipientName == null)
                    SendStepChip(stepFromLabel, sourceName)
                }
                val request = activeRequest?.takeUnless { it.isAnyAmount }
                if (request != null) {
                    // A request's amount is fixed: no keypad, the request itself instead (Any Amount has the keypad, iOS
                    // c0c4ee64).
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        SendReviewAmount(stringResource(R.string.send_youre_sending), amountSompi?.takeIf { it > 0 }, fiatPriceInCurrency, fiatCurrencyCode)
                        requestSummary(request)
                        if (exceedsBalance) {
                            Text(stringResource(if (isMulti) R.string.w56_more_than_picked_hold else R.string.send_exceeds_balance), color = LocalAppColors.current.danger, fontSize = 13.sp, textAlign = TextAlign.Center)
                        }
                    }
                } else {
                    val footnote = sendError
                        ?: if (exceedsBalance) stringResource(if (isMulti) R.string.w56_more_than_picked_hold else R.string.send_exceeds_balance)
                        else if (giftProblem != null) giftProblem
                        else if (rule != null && (amountSompi ?: 0) > 0 && feeError != null) feeError
                        else if (usedMax && maxCapped) maxCappedNote
                        else sourceBalanceSompi?.let { KaspaUnit.label(stringResource(R.string.send_available, KaspaUnit.plain(it))) }
                    KaspaKeypadAmountEntry(
                        fiatAmountState = fiatAmountState,
                        priceInCurrency = fiatPriceInCurrency,
                        currencyCode = fiatCurrencyCode,
                        onMax = setMaxAmount,
                        isEstimatingMax = isEstimatingMax,
                        maxEnabled = hasValidRecipient,
                        footnote = footnote,
                        footnoteIsError = exceedsBalance || sendError != null || giftProblem != null || (rule != null && feeError != null),
                        onKeyTyped = {
                            usedMax = false
                            maxCapped = false
                            sendError = null
                            // The typed digits win: a Max still being worked out is dropped when
                            // it lands, instead of overwriting them.
                            maxRequest += 1
                            isEstimatingMax = false
                        },
                        modifier = Modifier.weight(1f),
                        compact = inlineChat,
                    )
                }
            }

            // A chat's panel (iOS 7d3fc478 `inlineReviewStep`, owner 2026-12-08): what the gift is and costs, and Send, a
            // tap, as a staged payment's. While it sends, nothing that would make another gift or leave it (audit
            // 2026-12-08-4 H1); an answer lost is final, never sent again here (M1).
            SendKaspaStep.REVIEW -> if (inlineChat) SendStepScreen(
                title = stringResource(R.string.review),
                onBack = if (isSending || giftOutcomeUnknown) null else backStep(SendKaspaStep.REVIEW)?.let { back -> { go(back) } },
                onCancel = onDone,
                continueTitle = stringResource(if (giftOutcomeUnknown) R.string.done else R.string.send),
                canContinue = giftOutcomeUnknown || (canSend && !isSending),
                compact = true,
                isBusy = isSending,
                onContinue = {
                    val now = System.currentTimeMillis()
                    val shownGift = gift
                    when {
                        giftOutcomeUnknown -> onDone()
                        // a picked date now nearly over is picked again on the calendar, never moved and sent unseen (as the
                        // swipe's, iOS audit 2026-12-08-4 L11)
                        isGift && giftLifetime == null && shownGift != null && !isSending &&
                            com.kachat.app.ui.screens.covenants.CovenantTime.isNearlyOver(shownGift.link.expiresAt, now) -> {
                            giftDayMs = com.kachat.app.ui.screens.covenants.CovenantTime.earliestGiftDay(now)
                            choosingGiftDate = true
                            go(SendKaspaStep.EXPIRY)
                        }
                        else -> send()
                    }
                },
            ) {
                val colors = LocalAppColors.current
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SendReviewAmount(
                        label = stringResource(if (gift != null) R.string.covuibb_youre_giving else R.string.send_youre_sending),
                        amountSompi = amountSompi?.takeIf { it > 0 },
                        priceInCurrency = fiatPriceInCurrency,
                        currencyCode = fiatCurrencyCode,
                    )
                    gift?.let { draft ->
                        Text(
                            stringResource(R.string.covuibb_not_opened_by, remember(draft) {
                                com.kachat.app.ui.screens.covenants.KaspaGiftText.day(com.kachat.app.ui.screens.covenants.KaspaGiftText.yoursAgain(draft.link.expiresAt))
                            }),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.network_fee), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (isEstimatingFee) {
                            com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp), color = colors.textSecondary, strokeWidth = 2.dp)
                        } else {
                            Text(
                                totalFeeSompi?.let { KaspaUnit.amount(it) } ?: "--",
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                    }
                    // a quantum source's coins left behind the key it reveals, as the full Review says (iOS audit L12)
                    if (coinsLeftBehind > 0) {
                        Text(stringResource(R.string.coldq_coins_left_behind, coinsLeftBehind), color = colors.warning, fontSize = 12.sp)
                    }
                    if (isSending) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(16.dp), color = colors.textSecondary, strokeWidth = 2.dp)
                    }
                    if (giftOutcomeUnknown) {
                        Text(stringResource(R.string.a7db734_find_gift_again), color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                    (sendError ?: feeError)?.let { message ->
                        Text(message, color = colors.danger, fontSize = 12.sp, textAlign = TextAlign.Center)
                    }
                }
            } else SwipeUpToSendScreen(
                screenTitle = if (isCompoundMode) stringResource(R.string.compound_utxos) else stringResource(R.string.review),
                onCancel = onDone,
                onBack = backStep(SendKaspaStep.REVIEW)?.let { back -> { go(back) } },
                title = stringResource(if (isCompoundMode) R.string.swipe_up_to_consolidate else R.string.swipe_up_to_send),
                // still Sending while K looks for it in a block, and while it says it's waiting (iOS 47463893)
                isBusy = isSending || checkingLanding || stillWaiting != null,
                waiting = stillWaiting,
                isEnabled = canSend,
                amountSompi = amountSompi?.takeIf { it > 0 },
                recipient = if (isCompoundMode || isGift) null else (knsResolvedDomain ?: trimmedRecipient),
                sent = sentTransaction,
                failureMessage = sendError,
                outcomeUnknown = sendError != null && sendOutcomeUnknown,
                explorer = kaspaExplorer,
                onDone = {
                    sentTransaction = null
                    onDone()
                },
                action = {
                    // a gift's picked date now nearly over: its time is the person's, so it's picked again on the calendar,
                    // never moved and sent unseen (iOS 7d3fc478, audit 2026-12-08-4 L11); a length counts from now
                    val now = System.currentTimeMillis()
                    val shownGift = gift
                    if (isGift && giftLifetime == null && shownGift != null && !isSending &&
                        com.kachat.app.ui.screens.covenants.CovenantTime.isNearlyOver(shownGift.link.expiresAt, now)
                    ) {
                        giftDayMs = com.kachat.app.ui.screens.covenants.CovenantTime.earliestGiftDay(now)
                        choosingGiftDate = true
                        go(SendKaspaStep.EXPIRY)
                    } else {
                        send()
                    }
                },
                // a covenant's send waits first (iOS bbb15042 `SwipeUpLabels.hold`)
                workingLabel = if (rule != null) stringResource(R.string.covuibb_putting_on_hold) else null,
                doneLabel = if (rule != null) stringResource(R.string.covuibb_on_hold) else null,
                recipientLine = if (rule != null) R.string.kcn_swipe_for_recipient else R.string.payment_to_name,
                outcome = ruleHold?.let { hold -> @Composable { com.kachat.app.ui.screens.covenants.WaitingPeriodOutcome(hold) } },
                goesOn = giftSent,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 12.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (isCompoundMode && spendingIndex != null) {
                        // A spending address's Compound (iOS SpendingAddressWithdrawView): the
                        // recipient locked to this address, how much is consolidating, and what the
                        // address holds - no fiat and no To / From / Total.
                        SendRecipientCard(
                            input = recipientInput,
                            onInputChange = {},
                            isResolving = false,
                            resolvedAddress = null,
                            resolvedName = null,
                            lookupError = null,
                            isValidAddress = true,
                            onScan = {},
                            lockedAddress = fromAddress,
                        )
                        SendReviewAmount(
                            label = stringResource(R.string.send_consolidating),
                            amountSompi = amountSompi?.takeIf { it > 0 },
                            priceInCurrency = null,
                            currencyCode = fiatCurrencyCode,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        SendInfoPill {
                            Text(KaspaUnit.label(stringResource(R.string.send_available, KaspaUnit.plain(balanceSompi))))
                            Text("·")
                            Text(sourceLabel ?: title)
                        }
                        // the send moves a quantum address's coins to a fresh quantum slot (iOS
                        // 5d9bb760, audit 2026-12-01 M2)
                        if (com.kachat.app.services.WalletManager.isQuantumIndex(spendingIndex)) {
                            Text(
                                stringResource(R.string.money_compound_quantum_note),
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 13.sp,
                                textAlign = TextAlign.Center,
                            )
                        }
                    } else {
                        SendReviewAmount(
                            label = stringResource(if (isCompoundMode) R.string.send_consolidating else if (isGift) R.string.covuibb_youre_giving else R.string.send_youre_sending),
                            amountSompi = amountSompi?.takeIf { it > 0 },
                            priceInCurrency = fiatPriceInCurrency,
                            currencyCode = fiatCurrencyCode,
                            modifier = Modifier.padding(top = 8.dp),
                        )

                        SendReviewCard {
                            // both sides with their picture, name and full address (iOS 46bde0ad,
                            // owner 2026-12-01)
                            if (isCompoundMode) {
                                SendReviewRow(stepToLabel) {
                                    SendReviewValue(stringResource(R.string.send_this_address_consolidating))
                                }
                            } else if (isGift) {
                                SendReviewRow(stepToLabel) {
                                    SendReviewValue(stringResource(R.string.covuibb_whoever_opens_it_first))
                                }
                            } else {
                                SendReviewParty(label = stepToLabel, address = trimmedRecipient, name = recipientName, isRecipient = true)
                            }
                            HorizontalDivider(color = LocalAppColors.current.divider)
                            if (isMulti) {
                                // every address with what leaves it, then where the rest goes (iOS 01fb2214)
                                MultiSendReviewFrom(multiPlan, picks, chattingAddress, feeFailed = feeError != null, sourceName = sourceName)
                            } else if (rule != null) {
                                SendReviewRow(stepFromLabel) { SendReviewValue(sourceName) }
                            } else {
                                SendReviewParty(label = stepFromLabel, address = sourceAddress, fallbackName = sourceName)
                            }
                            HorizontalDivider(color = LocalAppColors.current.divider)
                            SendReviewRow(stringResource(R.string.total)) {
                                SendReviewTotal(
                                    amountSompi = amountSompi?.takeIf { it > 0 },
                                    feeSompi = totalFeeSompi,
                                    isWorking = isEstimatingFee || isEstimatingMax,
                                )
                            }
                        }
                    }

                    activeRequest?.takeIf { !isSwapDeposit }?.let { requestSummary(it) }

                    gift?.let { draft ->
                        com.kachat.app.ui.screens.covenants.SendReviewNote(
                            com.kachat.app.ui.theme.IosSymbols.GiftFill,
                            // when it can really come back, as the list says (iOS 1e8a5e22, audit 2026-12-06 L4)
                            stringResource(R.string.covuibb_not_opened_by, remember(draft) {
                                com.kachat.app.ui.screens.covenants.KaspaGiftText.day(com.kachat.app.ui.screens.covenants.KaspaGiftText.yoursAgain(draft.link.expiresAt))
                            }),
                        )
                    }
                    if (rule != null) {
                        com.kachat.app.ui.screens.covenants.SendReviewNote(
                            com.kachat.app.ui.theme.IosSymbols.Hourglass,
                            // Kaspa Hub > Covenants (iOS 7d3fc478, audit 2026-12-07-2 M7)
                            stringResource(R.string.a7db72_waits_first, remember(rule) { com.kachat.app.ui.screens.covenants.WaitingPeriodText.length(rule.wait) }),
                        )
                    } else if (isForInvites) {
                        com.kachat.app.ui.screens.covenants.SendReviewNote(com.kachat.app.ui.theme.IosSymbols.Hourglass, stringResource(R.string.invui7e_becomes_invites))
                    } else if (!isGift && inheritanceDepositNote != null) {
                        // that Inheritance Vault address's own date (iOS af4a0aff `depositNote`)
                        com.kachat.app.ui.screens.covenants.SendReviewNote(com.kachat.app.ui.theme.IosSymbols.Hourglass, inheritanceDepositNote)
                    } else if (paysOwnVault) {
                        // Kaspa put in one of the account's own vaults (iOS 0c5a227d `paysOwnVault`)
                        com.kachat.app.ui.screens.covenants.SendReviewNote(com.kachat.app.ui.theme.IosSymbols.Hourglass, stringResource(R.string.covuibb_from_then_on))
                    }

                    // The only things that can still change: the fee and the coins it spends. A rule's send
                    // has neither: the fee is the network's, and it takes every coin.
                    if (rule == null) SendFeeControls(
                        feeTier = feeTier,
                        onFeeTierChange = {
                            feeTier = it
                            customExtraFeeSompi = null
                            isEditingFee = false
                        },
                        isEditingFee = isEditingFee,
                        customFeeText = customFeeText,
                        onCustomFeeTextChange = { customFeeText = it },
                        isEstimatingFee = isEstimatingFee,
                        feeText = feeText,
                        onStartEditing = {},
                        onCommit = {},
                        // A quantum source spends every coin it has (iOS 5d9bb760, audit
                        // 2026-12-01 M2), so there's nothing to pick.
                        // no Coin Control for a Multi Send (iOS 01fb2214)
                        showsCoinControl = !isMulti && sourceIndex?.let { com.kachat.app.services.WalletManager.isQuantumIndex(it) } != true,
                        coinControlSummary = coinControlSummary(manualUtxos),
                        onCoinControl = { if (!isSending) showCoinControl = true },
                        onEditFee = openFeeEditor,
                        // a custom fee lights no speed (iOS 1c54aa68, audit 2026-12-10-4 M11)
                        isCustomFee = customExtraFeeSompi != null,
                    )

                    // The send's or Max's error, else why the fee couldn't be worked out - for a
                    // spending address's Compound too (iOS d23e6f7a SpendingAddressWithdrawView's
                    // feeError).
                    val reviewError = sendError ?: feeError
                    if (reviewError != null) {
                        Text(reviewError, color = LocalAppColors.current.danger, fontSize = 13.sp, textAlign = TextAlign.Center)
                        // A failed estimate holds the swipe: never for good.
                        if (sendError == null) {
                            TextButton(onClick = { feeRefresh++ }) {
                                Text(stringResource(R.string.try_again), color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    } else if (coinsLeftBehind > 0) {
                        // A quantum source's coins past one transaction's cap stay behind the key
                        // this send puts on chain (iOS 5d9bb760, audit 2026-12-01 M2).
                        Text(
                            stringResource(R.string.coldq_coins_left_behind, coinsLeftBehind),
                            color = LocalAppColors.current.warning,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                        )
                    } else if (usedMax && maxCapped) {
                        Text(maxCappedNote, color = LocalAppColors.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
                    }
                }
            }

            // The fee editor (the review's Edit): the whole fee on the keypad, Confirm back to the
            // review - never under the network's minimum.
            SendKaspaStep.FEE -> SendFeeEditorScreen(
                draft = feeDraft,
                onDraftChange = { feeDraft = it },
                minimumSompi = normalFeeSompi,
                onCancel = { go(SendKaspaStep.REVIEW) },
                onConfirm = { typed ->
                    // never under the network's minimum; past 1 KAS it asks first, and Cancel keeps the fee it had
                    // (iOS 1c54aa68, audit 2026-12-10-6 MO4)
                    if (normalFeeSompi != null) {
                        if (typed > com.kachat.app.util.MessageFeeLimit.MAX_SOMPI) {
                            pendingSendHighFee = typed
                        } else {
                            applyTypedFee(typed)
                        }
                    }
                },
                compact = inlineChat,
            )

            // A gift's QR code and link: what it all was for (iOS bbb15042 `giftLinkStep`).
            SendKaspaStep.LINK -> gift?.let { draft ->
                com.kachat.app.ui.screens.covenants.KaspaGiftReady(draft.link, amountSompi?.takeIf { it > 0 }, onDone = onDone)
            }
        }
    }
}

/** The steps of Send Kaspa, in order (iOS bc3e1ff3 `WithdrawKaspaView.Step`). */
private enum class SendKaspaStep { RECIPIENT, EXPIRY, FROM, AMOUNT, REVIEW, FEE, LINK }

/** A gift's steps: From and the calendar are a step past the amount they're opened from. */
private fun giftStepOrder(step: SendKaspaStep): Int = when (step) {
    // From first, then the amount, whose calendar opens from it (iOS 5cea3c5d)
    SendKaspaStep.RECIPIENT, SendKaspaStep.FROM -> 0
    SendKaspaStep.AMOUNT -> 1
    SendKaspaStep.EXPIRY -> 2
    SendKaspaStep.REVIEW -> 3
    SendKaspaStep.FEE -> 4
    SendKaspaStep.LINK -> 5
}

/**
 * On-chain transaction history + UTXOs for one spending address, with direct Send/Receive —
 * reached by tapping an address's card in [ManageAddressesScreen].
 * Visually mirrors [ColdStorageTxHistoryScreen], but Send goes through [SpendingAddressSendFlow]
 * (direct signing with the address's own already-held private key via
 * [WalletViewModel.withdrawFromSpendingAddress]) rather than Cold Storage's external-QR-signer
 * flow, which only makes sense for a watch-only key with no private key on this device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpendingAddressTxHistoryScreen(
    index: Int,
    onBack: () -> Unit,
    viewModel: WalletViewModel,
    // Created here (not left to SpendingAddressSendFlow's own default) so its live-price fetch -
    // KaspaFiatAmountState.toggleMode silently no-ops until a price has arrived - gets a head
    // start of however long the user spends on this screen before ever tapping Send, instead of
    // starting from zero the instant the send flow itself first composes.
    priceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel(),
    /** Message on a .kachat name's owner, from its detail. */
    onOpenChat: (String) -> Unit = {},
    /** The row resolved by the History sheet a tapped "Received" notification opens (iOS
     *  13046ad), used only while the shared list hasn't got this index (a failed load). */
    fallbackEntry: com.kachat.app.services.WalletService.SpendingAddressEntry? = null,
    /** Opened as the root of the "Received" History sheet (iOS 13046ad `OwnAddressHistorySheet`):
     *  Done closes it, top left, in place of the back arrow. */
    closesWithDone: Boolean = false,
    /** Receive and Send at the bottom: only where Manage Addresses' card isn't behind the page (a
     *  tapped address-activity notification, iOS 824a30bb `showsSendReceive`). */
    showsSendReceive: Boolean = false,
    /** Add to Portfolio files a transaction there, as Cold Storage's history does (iOS 9e6d97bf). */
    portfolioViewModel: com.kachat.app.viewmodels.PortfolioViewModel = hiltViewModel(),
) {
    val addresses by viewModel.manageAddresses.collectAsState()
    // Looked up from the already-loaded address list (shared with ManageAddressesScreen) rather
    // than threading label/balance through the route - keeps the nav arg down to just the index
    // withdrawFromSpendingAddress actually signs with.
    val entry = remember(addresses, index, fallbackEntry) {
        addresses.firstOrNull { it.index == index } ?: fallbackEntry?.takeIf { it.index == index }
    }
    val address = entry?.address.orEmpty()

    val txHistory by viewModel.spendingAddressTxHistory.collectAsState()
    val isLoadingTxHistory by viewModel.loadingSpendingAddressTxHistory.collectAsState()
    val txHistoryFailed by viewModel.spendingAddressTxHistoryFailed.collectAsState()
    val utxos by viewModel.spendingAddressUtxos.collectAsState()
    val isLoadingUtxos by viewModel.loadingSpendingAddressUtxos.collectAsState()
    val utxosLoadError by viewModel.spendingAddressUtxosError.collectAsState()
    val utxoListAddress: String? = (address as String?)?.takeIf { it.isNotEmpty() }
    val kaspaExplorer by viewModel.kaspaExplorer.collectAsState()
    val biometricSpendingKeyEnabled by viewModel.biometricSpendingKeyEnabled.collectAsState()
    val uriHandler = LocalUriHandler.current
    // The tapped transaction, while its action chooser is up.
    var transactionActionTarget by remember { mutableStateOf<Pair<AddressHistoryService.AddressTransaction, TransactionRow>?>(null) }
    // The transaction being filed into a portfolio, with its row's own figures - see
    // [AddToPortfolioSheet] (iOS 9e6d97bf, 7d1617b9 M16).
    var portfolioCandidate by remember { mutableStateOf<com.kachat.app.ui.screens.portfolio.PortfolioCandidateTransaction?>(null) }
    // Name of the portfolio just added to, for the confirmation capsule.
    var addedPortfolioName by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    var selectedTab by remember { mutableStateOf(0) }
    var showQr by remember { mutableStateOf(false) }
    var showWithdraw by remember { mutableStateOf(false) }
    var showCompoundFlow by remember { mutableStateOf(false) }
    var showPrivateKey by remember { mutableStateOf(false) }
    /** The options at the top right (iOS e36493c5; a half sheet before). */
    val optionsMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    var showPublicKey by remember { mutableStateOf(false) }
    var utxoLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // A username opened from this address's Domains tab: its page (iOS 518fdc8c AddressDomainsTab,
    // .kachat only).
    var openedUsername by remember { mutableStateOf<com.kachat.app.services.kachatnames.NameInfo?>(null) }
    openedUsername?.let { name ->
        AboveDock {
            BackHandler { openedUsername = null }
            KachatLiveNameDetailScreen(initial = name, onBack = { openedUsername = null })
        }
        return
    }

    LaunchedEffect(address) {
        if (address.isNotEmpty()) {
            viewModel.loadSpendingAddressHistoryPage(address)
            viewModel.loadSpendingAddressUtxos(address)
            utxoLabels = viewModel.getSpendingUtxoLabels(address)
        }
    }

    // In-place full-screen swap - not a nav route, not an overlay dialog - mirroring
    // ColdStorageTxHistoryScreen's own `if (showSendFlow) { ...; return }` idiom exactly, so Send
    // takes over the whole screen the same way on both the spending and Cold Storage paths.

    // Send and Compound are sheets over this screen that only Cancel closes, as iOS presents
    // them (.interactiveDismissDisabled()). Send is the Send Kaspa every send is (iOS 6333dd3):
    // From starts at the Chatting Address, and this address is under Choose an Address.
    val sendChattingAddress by viewModel.address.collectAsState()
    val sendChattingBalance by viewModel.balanceSompi.collectAsState()
    val sendFrom = sendChattingAddress
    if (showWithdraw && entry != null && sendFrom != null) {
        IosFullSheet(
            onDismissed = {
                showWithdraw = false
                viewModel.loadSpendingAddressHistoryPage(address)
                viewModel.loadSpendingAddressUtxos(address)
            },
            swipeToDismiss = false,
        ) { close ->
            SpendingAddressSendFlow(
                fromAddress = sendFrom,
                balanceSompi = sendChattingBalance,
                title = stringResource(R.string.chats_send_kaspa),
                viewModel = viewModel,
                priceViewModel = priceViewModel,
                onDone = close,
                // Send from this address's own page: it is the From, with no other to pick.
                lockedSource = SendSource.Spending(entry.index, entry.address, spendingAddressDisplayLabel(entry.index, entry.label)),
            )
        }
    }

    if (showCompoundFlow && entry != null) {
        IosFullSheet(
            onDismissed = {
                showCompoundFlow = false
                viewModel.loadSpendingAddressHistoryPage(address)
                viewModel.loadSpendingAddressUtxos(address)
            },
            swipeToDismiss = false,
        ) { close ->
            SpendingAddressSendFlow(
                fromAddress = entry.address,
                balanceSompi = entry.balanceSompi,
                title = stringResource(R.string.send_from_2, entry.displayTitle),
                spendingIndex = entry.index,
                viewModel = viewModel,
                priceViewModel = priceViewModel,
                isCompoundMode = true,
                sourceLabel = entry.displayLabel,
                onDone = close,
            )
        }
    }

    val displayName = entry?.label?.takeIf { it.isNotBlank() } ?: com.kachat.app.services.WalletManager.spendingAddressTitle(index)

    val optionItems: () -> List<com.kachat.app.ui.components.FloatingActionItem> = {
        val options = com.kachat.app.ui.components.AddressOptions
        listOfNotNull(
            options.privateKey(context) {
                if (biometricSpendingKeyEnabled) {
                    context.authenticateWithDeviceCredential(
                        title = context.getString(R.string.unlock_to_view_private_key),
                        onSuccess = { showPrivateKey = true }
                    )
                } else {
                    showPrivateKey = true
                }
            },
            // A quantum address keeps its key hidden until it spends: that's the point of it.
            if (com.kachat.app.services.WalletManager.isQuantumIndex(index)) null
            else options.publicKey(context) { showPublicKey = true },
            options.explorer(context) { uriHandler.openUri(kaspaExplorer.addressUrl(address)) },
        )
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under Receive / Send and the dock, as iOS's list runs on under its
        // safeAreaInset bar and tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(displayName, color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    // At the root of the "Received" History sheet: Done, as iOS's
                    // OwnAddressHistorySheet puts it (13046ad); a back arrow everywhere else.
                    if (closesWithDone) {
                        SheetBarButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                    } else {
                        SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                    }
                },
                // The one options button every address page has (iOS 4f8e14bb).
                actions = {
                    com.kachat.app.ui.components.AddressOptionsButton(
                        optionsMenu, Modifier.padding(end = 12.dp), enabled = address.isNotEmpty(), items = optionItems,
                    )
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
        // Send and Receive are on Manage Addresses' card (iOS 824a30bb); only a page opened from a
        // notification, with no card behind it, keeps them. Otherwise just the dock's room.
        bottomBar = {
            if (showsSendReceive) {
                AddressReceiveSendBar(
                    receiveEnabled = address.isNotEmpty(),
                    sendEnabled = (entry?.balanceSompi ?: 0L) > 0L,
                    onReceive = { showQr = true },
                    onSend = { showWithdraw = true },
                )
            } else {
                Spacer(Modifier.height(LocalDockInset.current))
            }
        }
    ) { padding ->
        // What Receive / Send and the dock cover: the lists scroll clear of it.
        val barInset = padding.calculateBottomPadding()
        Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            // The card an address's own page opens with (iOS 5b7c772c KaspaAddressBalanceCard).
            // The full address under the name (iOS 824a30bb): the cards no longer show it.
            KaspaAddressBalanceCard(label = entry?.displayLabel ?: displayName, sompi = entry?.balanceSompi ?: 0L, address = address.ifEmpty { null }, priceViewModel = priceViewModel)
            // The app's page switch (`PageCycleBar`, iOS 518fdc8c), not a segmented control; plain
            // names - History, UTXOs, Domains. Each tap fades to the next page.
            com.kachat.app.ui.components.PageCycleBar(
                titles = listOf(stringResource(R.string.address_tab_history), stringResource(R.string.utxos), stringResource(R.string.shell54_usernames)),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
            )
            com.kachat.app.ui.components.CycleFade(selectedTab, Modifier.weight(1f)) { shownTab ->
            when (shownTab) {
                2 -> AddressDomainsTab(address, onOpenName = { openedUsername = it }, bottomPadding = barInset)
                0 -> AddressHistoryList(
                    txHistory = txHistory,
                    isLoading = isLoadingTxHistory,
                    failed = txHistoryFailed,
                    onRetry = { viewModel.loadSpendingAddressHistoryPage(address) },
                    onTransactionClick = { tx, row -> transactionActionTarget = tx to row },
                    bottomPadding = barInset,
                    ownerAddress = address,
                    ownAddressLabel = viewModel::ownAddressLabel,
                )
                else -> AddressUtxoList(
                    utxos = utxos,
                    isLoading = isLoadingUtxos,
                    loadError = utxosLoadError,
                    labels = utxoLabels,
                    onRetry = { utxoListAddress?.let { viewModel.loadSpendingAddressUtxos(it) } },
                    onCompound = { showCompoundFlow = true },
                    // in place, never a pop-up (iOS 1c54aa68, audit 2026-12-10-6 UI4)
                    onSaveLabel = { key, label ->
                        viewModel.setSpendingUtxoLabel(address, key, label)
                        utxoLabels = viewModel.getSpendingUtxoLabels(address)
                    },
                    bottomPadding = barInset,
                )
            }
            }
        }
    }

    com.kachat.app.ui.components.PanelMenuOverlay(optionsMenu)
    }

    // Receive: this address on the shared receive screen, in a sheet with Close leading (iOS
    // 5b7c772c SpendingAddressQRView). A quantum-resistant one says it's for Kaspa only.
    if (showQr && address.isNotEmpty()) {
        val quantum = com.kachat.app.services.WalletManager.isQuantumIndex(index)
        QrPageSheet(onDismiss = { showQr = false }, white = false) {
            AddressReceivePage(dismiss = QrPageDismiss.CLOSE, onDismiss = { showQr = false }) {
                AddressReceiveView(
                    title = stringResource(R.string.receive_kaspa),
                    address = address,
                    addressLabel = entry?.displayLabel ?: displayName,
                    balanceLine = KaspaUnit.groupedAmount(entry?.balanceSompi ?: 0L),
                    privacyNote = if (quantum) ReceiveNotes.quantumAddress() else ReceiveNotes.spendingAddress(),
                    notes = if (quantum) listOf(ReceiveNotes.kaspaOnly(), ReceiveNotes.noKusdtOnQuantum()) else listOf(ReceiveNotes.kaspaAndKusdt()),
                    icon = { KaspaLogoIcon() },
                )
            }
        }
    }

    if (showPublicKey) {
        AddressPublicKeyOverlay(
            address = address,
            note = stringResource(R.string.this_is_the_public_half_of_this_address),
            onDismiss = { showPublicKey = false },
        )
    }

    if (showPrivateKey) {
        SpendingAddressPrivateKeyOverlay(privateKeyHex = viewModel.getSpendingPrivateKeyHex(index), onDismiss = { showPrivateKey = false })
    }

    // a tapped transaction's actions, in the app's panel (iOS 4b37172c)
    transactionActionTarget?.let { (tapped, row) ->
        TransactionActionsPanel(
            tx = tapped,
            row = row,
            onOpenExplorer = {
                transactionActionTarget = null
                uriHandler.openUri(kaspaExplorer.txUrl(tapped.txId))
            },
            onDismiss = { transactionActionTarget = null },
            // Add to Portfolio, as Cold Storage's history has it (iOS 9e6d97bf).
            onAddToPortfolio = {
                transactionActionTarget = null
                portfolioCandidate = row.recorded(tapped.sent, tapped.amountSompi)?.let {
                    com.kachat.app.ui.screens.portfolio.PortfolioCandidateTransaction.of(
                        // as the list shows it, in the sheet's transaction shape
                        com.kachat.app.services.ColdStorageAddressDiscovery.AddressTransaction(
                            txId = tapped.txId,
                            sent = it.isOutgoing,
                            amountSompi = it.sompi,
                            blockTimeMillis = tapped.blockTimeMillis,
                            feeSompi = tapped.feeSompi,
                        ),
                        address,
                    )
                }
            },
        )
    }

    portfolioCandidate?.let { candidate ->
        com.kachat.app.ui.screens.portfolio.AddToPortfolioSheet(
            candidate = candidate,
            viewModel = portfolioViewModel,
            onDismiss = { portfolioCandidate = null },
            onAdded = { addedPortfolioName = it },
        )
    }
    addedPortfolioName?.let { name ->
        com.kachat.app.ui.screens.portfolio.PortfolioAddedSnackbar(name) { addedPortfolioName = null }
    }

}

/**
 * On-chain transaction history + UTXOs for the wallet's identity/chatting address, with direct
 * Send/Receive/Export - reached from the Profile screen's "Chatting Address" section's "Manage
 * Address" row. Field-for-field the same screen as [SpendingAddressTxHistoryScreen] (balance
 * header, Transaction History/UTXOs tabs, Compound UTXOs, Export, Explorer, Receive/Send), just
 * for the single fixed identity address instead of one spending-chain index - reuses the same
 * address-keyed StateFlows/functions on [WalletViewModel] (spendingAddressTxHistory/Utxos,
 * getSpendingUtxoLabels, etc. - all keyed by address string, nothing spending-chain-specific
 * about them) rather than duplicating a second copy of this state.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdentityAddressDetailScreen(
    onBack: () -> Unit,
    viewModel: WalletViewModel,
    priceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel(),
    /** Message on a .kachat name's owner, from its detail. */
    onOpenChat: (String) -> Unit = {},
    /** Opened as the root of the "Received" History sheet (iOS 13046ad `OwnAddressHistorySheet`):
     *  Done closes it, top left, in place of the back arrow. */
    closesWithDone: Boolean = false,
    /** Receive and Send at the bottom: only where Manage Addresses' card isn't behind the page (a
     *  tapped address-activity notification, iOS 824a30bb `showsSendReceive`). */
    showsSendReceive: Boolean = false,
) {
    val address by viewModel.address.collectAsState()
    val balanceSompi by viewModel.balanceSompi.collectAsState()

    val txHistory by viewModel.spendingAddressTxHistory.collectAsState()
    val isLoadingTxHistory by viewModel.loadingSpendingAddressTxHistory.collectAsState()
    val txHistoryFailed by viewModel.spendingAddressTxHistoryFailed.collectAsState()
    val utxos by viewModel.spendingAddressUtxos.collectAsState()
    val isLoadingUtxos by viewModel.loadingSpendingAddressUtxos.collectAsState()
    val utxosLoadError by viewModel.spendingAddressUtxosError.collectAsState()
    val utxoListAddress: String? = (address as String?)?.takeIf { it.isNotEmpty() }
    val kaspaExplorer by viewModel.kaspaExplorer.collectAsState()
    // The identity key is at least as sensitive as the seed phrase itself (it IS the wallet's
    // main spending key) - gated behind the same biometric flag Settings > View Seed Phrase
    // uses, not the lower-stakes biometricSpendingKeyEnabled a derived spending address uses.
    val biometricSeedPhraseEnabled by viewModel.biometricSeedPhraseEnabled.collectAsState()
    val uriHandler = LocalUriHandler.current
    // The tapped transaction, while its action chooser is up.
    // with its row: the panel tells what the row says (audit 2026-12-05-2 M9)
    var transactionActionTarget by remember { mutableStateOf<Pair<AddressHistoryService.AddressTransaction, TransactionRow>?>(null) }
    val context = LocalContext.current

    var selectedTab by remember { mutableStateOf(0) }
    var showQr by remember { mutableStateOf(false) }
    var showWithdraw by remember { mutableStateOf(false) }
    var showCompoundFlow by remember { mutableStateOf(false) }
    var showPrivateKey by remember { mutableStateOf(false) }
    /** The options at the top right (iOS e36493c5; a half sheet before). */
    val optionsMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    var showPublicKey by remember { mutableStateOf(false) }
    var utxoLabels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    // A username opened from this address's Domains tab: its page (iOS 518fdc8c AddressDomainsTab,
    // .kachat only).
    var openedUsername by remember { mutableStateOf<com.kachat.app.services.kachatnames.NameInfo?>(null) }
    openedUsername?.let { name ->
        AboveDock {
            BackHandler { openedUsername = null }
            KachatLiveNameDetailScreen(initial = name, onBack = { openedUsername = null })
        }
        return
    }

    LaunchedEffect(address) {
        val addr = address
        if (!addr.isNullOrEmpty()) {
            viewModel.loadSpendingAddressTxHistory(addr)
            viewModel.loadSpendingAddressUtxos(addr)
            utxoLabels = viewModel.getSpendingUtxoLabels(addr)
        }
    }

    val flowAddress = address
    // Send and Compound are sheets over this screen that only Cancel closes, as iOS presents
    // WithdrawKaspaView (.interactiveDismissDisabled()).
    if (showWithdraw && flowAddress != null) {
        IosFullSheet(
            onDismissed = {
                showWithdraw = false
                viewModel.loadSpendingAddressTxHistory(flowAddress)
                viewModel.loadSpendingAddressUtxos(flowAddress)
            },
            swipeToDismiss = false,
        ) { close ->
            SpendingAddressSendFlow(
                fromAddress = flowAddress,
                balanceSompi = balanceSompi,
                title = stringResource(R.string.chats_send_kaspa),
                viewModel = viewModel,
                priceViewModel = priceViewModel,
                onDone = close,
                lockedSource = SendSource.Chatting,
            )
        }
    }

    if (showCompoundFlow && flowAddress != null) {
        IosFullSheet(
            onDismissed = {
                showCompoundFlow = false
                viewModel.loadSpendingAddressTxHistory(flowAddress)
                viewModel.loadSpendingAddressUtxos(flowAddress)
            },
            swipeToDismiss = false,
        ) { close ->
            SpendingAddressSendFlow(
                fromAddress = flowAddress,
                balanceSompi = balanceSompi,
                title = stringResource(R.string.chats_send_kaspa),
                viewModel = viewModel,
                priceViewModel = priceViewModel,
                isCompoundMode = true,
                onDone = close,
            )
        }
    }

    val optionItems: () -> List<com.kachat.app.ui.components.FloatingActionItem> = {
        val options = com.kachat.app.ui.components.AddressOptions
        listOf(
            options.privateKey(context) {
                if (biometricSeedPhraseEnabled) {
                    context.authenticateWithDeviceCredential(
                        title = context.getString(R.string.unlock_to_view_private_key),
                        onSuccess = { showPrivateKey = true }
                    )
                } else {
                    showPrivateKey = true
                }
            },
            options.publicKey(context) { showPublicKey = true },
            options.explorer(context) { address?.let { uriHandler.openUri(kaspaExplorer.addressUrl(it)) } },
        )
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // Runs on under Receive / Send and the dock, as iOS's list runs on under its
        // safeAreaInset bar and tab bar.
        contentWindowInsets = WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(com.kachat.app.services.accountString(R.string.chatting_address), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    // At the root of the "Received" History sheet: Done, as iOS's
                    // OwnAddressHistorySheet puts it (13046ad); a back arrow everywhere else.
                    if (closesWithDone) {
                        SheetBarButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                    } else {
                        SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                    }
                },
                // The one options button every address page has (iOS 4f8e14bb).
                actions = {
                    com.kachat.app.ui.components.AddressOptionsButton(
                        optionsMenu, Modifier.padding(end = 12.dp), enabled = !address.isNullOrEmpty(), items = optionItems,
                    )
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        },
        // Send and Receive are on Manage Addresses' card (iOS 824a30bb); only a page opened from a
        // notification, with no card behind it, keeps them. Otherwise just the dock's room.
        bottomBar = {
            if (showsSendReceive) {
                AddressReceiveSendBar(
                    receiveEnabled = !address.isNullOrEmpty(),
                    sendEnabled = balanceSompi > 0L,
                    onReceive = { showQr = true },
                    onSend = { showWithdraw = true },
                )
            } else {
                Spacer(Modifier.height(LocalDockInset.current))
            }
        }
    ) { padding ->
        // What Receive / Send and the dock cover: the lists scroll clear of it.
        val barInset = padding.calculateBottomPadding()
        Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            // The card an address's own page opens with (iOS 5b7c772c KaspaAddressBalanceCard):
            // the wallet's own balance for this address, as Manage Addresses shows it.
            // The full address under the name (iOS 824a30bb): the cards no longer show it.
            KaspaAddressBalanceCard(label = com.kachat.app.services.accountString(R.string.chatting_address), sompi = balanceSompi, address = address?.ifEmpty { null }, priceViewModel = priceViewModel)
            // Right above what it switches, the way Chats has it: History, UTXOs, Domains, on the
            // app's page switch (`PageCycleBar`, iOS 518fdc8c). Each tap fades to the next page.
            com.kachat.app.ui.components.PageCycleBar(
                titles = listOf(stringResource(R.string.address_tab_history), stringResource(R.string.utxos), stringResource(R.string.shell54_usernames)),
                selectedIndex = selectedTab,
                onSelect = { selectedTab = it },
            )
            com.kachat.app.ui.components.CycleFade(selectedTab, Modifier.weight(1f)) { shownTab ->
            when (shownTab) {
                2 -> AddressDomainsTab(address.orEmpty(), onOpenName = { openedUsername = it }, bottomPadding = barInset)
                0 -> AddressHistoryList(
                    txHistory = txHistory,
                    isLoading = isLoadingTxHistory,
                    failed = txHistoryFailed,
                    onRetry = { address?.let { viewModel.loadSpendingAddressTxHistory(it) } },
                    onTransactionClick = { tx, row -> transactionActionTarget = tx to row },
                    bottomPadding = barInset,
                    // As Manage Addresses' history (iOS ChattingAddressManageView, 2026-11-22).
                    ownerAddress = address,
                    ownAddressLabel = viewModel::ownAddressLabel,
                )
                else -> AddressUtxoList(
                    utxos = utxos,
                    isLoading = isLoadingUtxos,
                    loadError = utxosLoadError,
                    labels = utxoLabels,
                    onRetry = { utxoListAddress?.let { viewModel.loadSpendingAddressUtxos(it) } },
                    onCompound = { showCompoundFlow = true },
                    // in place, never a pop-up (iOS 1c54aa68, audit 2026-12-10-6 UI4)
                    onSaveLabel = { key, label ->
                        address?.let { addr ->
                            viewModel.setSpendingUtxoLabel(addr, key, label)
                            utxoLabels = viewModel.getSpendingUtxoLabels(addr)
                        }
                    },
                    bottomPadding = barInset,
                )
            }
            }
        }
    }

    com.kachat.app.ui.components.PanelMenuOverlay(optionsMenu)
    }

    val qrAddress = address
    if (showQr && !qrAddress.isNullOrEmpty()) {
        // iOS ChattingAddressManageView shows ChattingAddressQRView with its default caption -
        // the chatting caption Profile uses (since 492aa53: "for chatting and domains only").
        // In a sheet with Close leading, as iOS's ChattingAddressManageView presents it.
        QrPageSheet(onDismiss = { showQr = false }, white = false) {
            ChattingAddressQrPage(
                address = qrAddress,
                balanceSompi = balanceSompi,
                dismiss = QrPageDismiss.CLOSE,
                onDismiss = { showQr = false },
            )
        }
    }

    if (showPublicKey) {
        AddressPublicKeyOverlay(
            address = address.orEmpty(),
            note = com.kachat.app.services.accountString(R.string.this_is_the_public_half_of_your),
            onDismiss = { showPublicKey = false },
        )
    }

    if (showPrivateKey) {
        SpendingAddressPrivateKeyOverlay(privateKeyHex = viewModel.getPrivateKeyHex(), onDismiss = { showPrivateKey = false })
    }

    // a tapped transaction's actions, in the app's panel (iOS 4b37172c)
    transactionActionTarget?.let { (tapped, row) ->
        TransactionActionsPanel(
            tx = tapped,
            // the amount and direction its row shows (iOS b4ca4a7b `shown`, audit 2026-12-05-2 M9)
            row = row,
            onOpenExplorer = {
                transactionActionTarget = null
                uriHandler.openUri(kaspaExplorer.txUrl(tapped.txId))
            },
            onDismiss = { transactionActionTarget = null },
        )
    }

}

/**
 * An address's public key, from the Address Actions sheet.
 *
 * Nothing is derived or unlocked to show this: a Kaspa P2PK address IS its public key in bech32,
 * so this decodes the address the screen already has. No FLAG_SECURE, no reveal gate and no
 * clipboard expiry either - unlike the private key alongside it, this is a value you hand out on
 * purpose. Mirrors iOS's `AddressPublicKeyView`. Cold Storage's Address Actions show it too.
 */
@Composable
internal fun AddressPublicKeyOverlay(address: String, note: String, onDismiss: () -> Unit) {
    val keyCopyHaptic = com.kachat.app.util.rememberHaptics()
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // null only for an address shape that carries no key (script-hash), which the wallet's own
    // chatting address never is.
    val publicKeyHex = remember(address) {
        runCatching {
            com.kachat.app.util.KaspaAddress.decode(address).second.joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    BackHandler(onBack = onDismiss)

    Box(modifier = Modifier.fillMaxSize().background(colors.background)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SheetBarBackButton(onClick = onDismiss)
                Spacer(Modifier.width(12.dp))
                Text(
                    stringResource(R.string.public_key),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                )
            }

            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(KaspaTeal.copy(alpha = 0.1f))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.VerifiedUser, null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.safe_to_share), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                Text(
                    note,
                    color = colors.textSecondary,
                    fontSize = 13.sp,
                )
            }

            Spacer(Modifier.height(24.dp))

            if (publicKeyHex != null) {
                Text(
                    publicKeyHex,
                    color = colors.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.surface)
                        .padding(16.dp),
                )
                Spacer(Modifier.height(16.dp))
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(publicKeyHex))
                    keyCopyHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                    IosToasts.show(context.getString(R.string.public_key_copied))
                }) {
                    Icon(Icons.Default.ContentCopy, null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.copy_public_key), color = KaspaTeal, fontWeight = FontWeight.Bold)
                }
            } else {
                Text(
                    stringResource(R.string.this_address_does_not_carry_a_public),
                    color = colors.textSecondary,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

/**
 * The window to set FLAG_SECURE on for this composable: a Compose [androidx.compose.ui.window.Dialog]'s
 * own window when it is inside one (a window of its own, so the flag on the Activity alone leaves
 * its contents open to screenshots and recording), else the Activity's. A material3 (1.2)
 * ModalBottomSheet is NOT found here: its window is not a DialogWindowProvider, so this falls
 * back to the Activity's, which doesn't cover the sheet. A sheet that can show a key secures
 * itself instead (`ModalBottomSheetProperties(securePolicy = SecureFlagPolicy.SecureOn)`, as
 * KaChatApp's OwnAddressHistorySheet does).
 */
@Composable
private fun rememberHostWindow(): android.view.Window? {
    val view = androidx.compose.ui.platform.LocalView.current
    val context = LocalContext.current
    return remember(view, context) {
        generateSequence(view.parent) { it.parent }
            .firstNotNullOfOrNull { (it as? androidx.compose.ui.window.DialogWindowProvider)?.window }
            ?: generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }
                .firstNotNullOfOrNull { (it as? Activity)?.window }
    }
}

/**
 * Reveals a single spending address's own derived private key - not the wallet's seed phrase -
 * so a specific address's spending capability can be exported/backed up without exposing the
 * rest of the wallet. Mirrors SeedPhraseScreen's reveal flow at the same sensitivity level
 * (FLAG_SECURE screenshot/recording block, tap-to-reveal with a 7s auto-hide timer) rather than
 * inventing a lighter-weight pattern for equally sensitive key material. The caller already
 * gates presentation behind biometrics, same as View Seed Phrase's own entry point.
 */
@Composable
private fun SpendingAddressPrivateKeyOverlay(privateKeyHex: String, onDismiss: () -> Unit) {
    val keyCopyHaptic = com.kachat.app.util.rememberHaptics()
    var revealed by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // The window it is drawn in: a dialog's own when it is in one, whose contents the Activity's
    // flag does not cover. Not a bottom sheet's (see rememberHostWindow): the History sheet a
    // "Received" notification opens is SecureOn itself. Counted with every other secure screen
    // on that window (audit 2026-12-07 L26).
    SecureWindowWhileShown(rememberHostWindow())
    // no other app's overlay over Reveal and Copy (security audit 2026-11-27 S3)
    OverlayTouchGuard()

    LaunchedEffect(revealed) {
        if (revealed) {
            delay(7000)
            revealed = false
        }
    }

    BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalAppColors.current.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                SheetBarButton(stringResource(R.string.done), onClick = onDismiss)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF2C1E1E))
                    .padding(16.dp)
            ) {
                Icon(Icons.Default.Warning, null, tint = LocalAppColors.current.warning, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        stringResource(R.string.security_warning),
                        color = LocalAppColors.current.warning,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.anyone_with_this_addresss_private_key_can),
                        color = Color(0xFF948B8B),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            if (!revealed) {
                Column(
                    modifier = Modifier
                        .clickable { revealed = true }
                        .padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.VisibilityOff,
                        null,
                        tint = LocalAppColors.current.textSecondary,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(R.string.tap_to_reveal_private_key),
                        color = LocalAppColors.current.textSecondary,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            } else {
                Text(
                    privateKeyHex,
                    color = LocalAppColors.current.textPrimary,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(LocalAppColors.current.surface)
                        .padding(16.dp)
                )
            }

            Spacer(Modifier.weight(1f))

            if (revealed) {
                TextButton(onClick = {
                    copyPrivateKeyWithAutoWipe(context, privateKeyHex)
                    keyCopyHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                    IosToasts.show(context.getString(R.string.private_key_copied_clipboard_will_clear_in))
                }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ContentCopy, null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.copy_private_key_hex), color = KaspaTeal)
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun SpendingAddressTxHistoryRow(
    tx: AddressHistoryService.AddressTransaction,
    /** Tapped, with what the row says of it (iOS 7d1617b9, audit 2026-12-04 M16). */
    onClick: (TransactionRow) -> Unit,
    modifier: Modifier = Modifier,
    /** The page's own address (a spending address, iOS `SpendingAddressTransactionHistoryView`, or
     *  the Chatting Address, iOS `ChattingAddressManageView`) and how to name the wallet's own
     *  addresses, so a Sent row splits into Sent and Change. Null leaves the row unsplit. */
    ownerAddress: String? = null,
    ownAddressLabel: (suspend (String) -> String?)? = null,
) {
    val colors = LocalAppColors.current
    // iOS `direction(for:)` is nil - "Transaction", grey, no amount - when nothing left for
    // someone else (sent) or arrived here (received): a self-send or consolidation.
    val directionKnown = tx.amountSompi > 0
    // iOS 2026-11-22: an outgoing row counts what went to other people as Sent, and each of this
    // wallet's other addresses that got change on its own line; all of it to our own addresses
    // is Moved. Null until the labels are known, and for a row without the split.
    val splits = ownerAddress != null && ownAddressLabel != null && directionKnown && tx.sent
    val breakdown by produceState<OutgoingBreakdown?>(null, tx.txId, ownerAddress, splits) {
        if (!splits || ownerAddress == null || ownAddressLabel == null) return@produceState
        val self = ownerAddress.lowercase()
        val labels = (tx.outputs.map { it.first.lowercase() } + tx.inputs.map { it.first.lowercase() })
            .filter { it.isNotEmpty() && it != self }
            .distinct().associateWith { ownAddressLabel(it) }
        // A swap also spends the pool's coins: count only what left this wallet (several of its
        // addresses funding one send each show the whole send; iOS 961fc05a `ownHistoryAmount`).
        value = OutgoingBreakdown.withOwnHistory(
            base = OutgoingBreakdown.of(ownerAddress, tx.outputs) { labels[it] },
            thisAddress = ownerAddress,
            inputs = tx.inputs,
            outputs = tx.outputs,
            feeSompi = tx.feeSompi,
            isOwnAddress = { labels[it] != null },
        )
    }
    // The wallet came out ahead (a swap that paid it Kaspa): a Received row.
    val cameOutAhead = breakdown?.receivedSompi
    val sentShown = tx.sent && cameOutAhead == null
    val moved = sentShown && breakdown?.moved == true
    // A split row waits for its breakdown rather than flash the old total first.
    val shownAmountSompi = if (splits) (cameOutAhead ?: breakdown?.amountSompi) else tx.amountSompi
    val directionColor = if (sentShown) colors.danger else colors.success
    val row = rememberAddressHistoryKind(tx.kind, if (directionKnown) sentShown else null, moved, directionColor)
    // iOS `.formatted(date: .abbreviated, time: .shortened)`: "Sep 24, 2026 at 2:25 PM".
    val dateStr = tx.blockTimeMillis?.let {
        java.text.SimpleDateFormat("MMM d, yyyy 'at' h:mm a", java.util.Locale.US).format(java.util.Date(it))
    }

    Row(
        modifier = modifier
            .clickable {
                onClick(
                    // its labels aren't in yet: nothing to record, rather than the whole send
                    if (splits && breakdown == null) TransactionRow.Moved
                    else TransactionRow.of(if (directionKnown) sentShown else null, shownAmountSompi ?: 0L, moved)
                )
            }
            .padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        row.Icon()
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                row.title,
                color = row.color,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            // iOS: orange caption2 medium, one line, shrinking to 0.8 before it cuts.
            breakdown?.change?.forEach { (label, sompi) ->
                KachatFitText(
                    if (moved) stringResource(R.string.history_to_address, label)
                    else stringResource(
                        R.string.history_change_to_address,
                        "%.8f ${KaspaUnit.symbol}".format(java.util.Locale.US, sompi / 100_000_000.0),
                        label,
                    ),
                    color = colors.warning,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    minScale = 0.8f,
                )
            }
            MiddleEllipsisText(
                tx.txId,
                color = colors.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
            dateStr?.let {
                Text(it, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1)
            }
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (directionKnown && shownAmountSompi != null) {
                KachatFitText(
                    "${if (sentShown) "-" else "+"}%.8f ${KaspaUnit.symbol}".format(java.util.Locale.US, shownAmountSompi / 100_000_000.0),
                    color = directionColor,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    minScale = 0.7f,
                )
            }
            // What this transaction paid the network (iOS 9839906).
            transactionFeeText(tx.feeSompi)?.let {
                Text(it, color = colors.textSecondary, fontSize = 11.sp, maxLines = 1)
            }
            // iOS "arrow.up.right.square" at caption, accent.
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = KaspaTeal, modifier = Modifier.size(13.dp))
        }
    }
}

@Composable
private fun SpendingAddressUtxoRow(
    utxo: AddressHistoryService.AddressUtxo,
    label: String? = null,
    onRenameClick: () -> Unit = {},
    /** Being renamed: the name as a field in its place, the pencil a checkmark (iOS 1c54aa68). */
    rename: InlineUtxoRename? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    // iOS `utxoRow`: the coin glyph at title2, the label / amount / outpoint, Coinbase, the pencil.
    Row(
        modifier = modifier.padding(horizontal = 16.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (utxo.isCoinbase) {
            // "cube.fill"
            Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Default.ViewInAr, null, tint = KaspaTeal, modifier = Modifier.requiredSize(28.dp))
            }
        } else {
            // "circle.grid.2x2.fill": four dots in a square.
            androidx.compose.foundation.Canvas(Modifier.size(26.dp)) {
                val r = size.minDimension * 0.2f
                for (cx in listOf(0.27f, 0.73f)) for (cy in listOf(0.27f, 0.73f)) {
                    drawCircle(KaspaTeal, radius = r, center = Offset(size.width * cx, size.height * cy))
                }
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (rename != null) {
                InlineRenameField(
                    placeholder = stringResource(R.string.name),
                    draft = rename.draft,
                    onDraftChange = rename.onDraftChange,
                    onEnd = rename.onEnd,
                    fontSize = 12.sp,
                )
            } else if (!label.isNullOrBlank()) {
                Text(
                    label,
                    color = KaspaTeal,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
            Text(
                "%.8f ${KaspaUnit.symbol}".format(java.util.Locale.US, utxo.amountSompi / 100_000_000.0),
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            MiddleEllipsisText(
                "${utxo.transactionId}:${utxo.index}",
                color = colors.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
            )
        }
        if (utxo.isCoinbase) {
            Text(
                stringResource(R.string.coinbase),
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Box(
            modifier = Modifier.size(32.dp).clickable(onClick = onRenameClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (rename != null) Icons.Default.Check else Icons.Default.Edit,
                stringResource(if (rename != null) R.string.done else R.string.rename),
                tint = KaspaTeal,
                modifier = Modifier.size(21.dp),
            )
        }
    }
}

/** A coin's in-place rename: the name typed so far, and where it goes and ends. */
private class InlineUtxoRename(val draft: String, val onDraftChange: (String) -> Unit, val onEnd: () -> Unit)

/** iOS 26 `.insetGrouped` corner radius and the gap above a list's first section. */
private val InsetGroupedRadius = 26.dp
private val InsetGroupedTopGap = 35.dp

/**
 * One row of an iOS 26 `.insetGrouped` section: the section is a single rounded card 16 in from
 * each edge, so only the first row rounds its top corners and the last its bottom ones, and every
 * row after the first draws the inset hairline separator above itself (from [separatorStart] to
 * 16 short of the trailing edge).
 */
@Composable
private fun Modifier.insetGroupedCell(index: Int, count: Int, separatorStart: Dp = 16.dp): Modifier {
    val colors = LocalAppColors.current
    val first = index == 0
    val last = index == count - 1
    val shape = RoundedCornerShape(
        topStart = if (first) InsetGroupedRadius else 0.dp,
        topEnd = if (first) InsetGroupedRadius else 0.dp,
        bottomStart = if (last) InsetGroupedRadius else 0.dp,
        bottomEnd = if (last) InsetGroupedRadius else 0.dp,
    )
    val divider = colors.divider
    return this
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .clip(shape)
        .background(colors.surface)
        .then(
            if (first) Modifier
            else Modifier.drawBehind {
                val stroke = 0.5.dp.toPx().coerceAtLeast(1f)
                drawLine(
                    color = divider,
                    start = Offset(separatorStart.toPx(), stroke / 2f),
                    end = Offset(size.width - 16.dp.toPx(), stroke / 2f),
                    strokeWidth = stroke,
                )
            }
        )
}

/** A one-row `.insetGrouped` list - the loading, empty and failed states iOS puts in the list. */
@Composable
private fun InsetGroupedSingleRowList(content: @Composable () -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = InsetGroupedTopGap, bottom = 16.dp),
    ) {
        item {
            Box(
                modifier = Modifier
                    .insetGroupedCell(0, 1)
                    .padding(horizontal = 16.dp, vertical = 15.dp)
            ) {
                content()
            }
        }
    }
}

/**
 * An address page's History tab - iOS `transactionsList`: one `.insetGrouped` card of
 * transactions, or the spinner, "Could not load transactions." with Try Again, or "No
 * transactions yet." as the list's only row.
 */
@Composable
private fun AddressHistoryList(
    txHistory: List<AddressHistoryService.AddressTransaction>,
    isLoading: Boolean,
    failed: Boolean,
    onRetry: () -> Unit,
    onTransactionClick: (AddressHistoryService.AddressTransaction, TransactionRow) -> Unit,
    /** Extra room at the list's end for what floats over the page's foot (Receive / Send, the dock). */
    bottomPadding: Dp = 0.dp,
    /** The page's own address: Sent rows show their change (see [SpendingAddressTxHistoryRow]). */
    ownerAddress: String? = null,
    ownAddressLabel: (suspend (String) -> String?)? = null,
) {
    val colors = LocalAppColors.current
    when {
        isLoading && txHistory.isEmpty() -> InsetGroupedSingleRowList {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
            }
        }
        // A failed fetch is not an empty history. Saying "No transactions yet." here was a
        // confident answer about someone's money the app had not got.
        txHistory.isEmpty() && failed -> InsetGroupedSingleRowList {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.could_not_load_transactions), color = colors.textSecondary, fontSize = 17.sp)
                Text(
                    stringResource(R.string.try_again),
                    color = KaspaTeal,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(onClick = onRetry),
                )
            }
        }
        txHistory.isEmpty() -> InsetGroupedSingleRowList {
            Text(stringResource(R.string.no_transactions_yet), color = colors.textSecondary, fontSize = 17.sp)
        }
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = InsetGroupedTopGap, bottom = 16.dp + bottomPadding),
        ) {
            itemsIndexed(txHistory, key = { _, tx -> tx.txId }) { i, tx ->
                SpendingAddressTxHistoryRow(
                    tx = tx,
                    // Tapping a transaction asks what to do with it. It used to open the
                    // explorer outright, which left "Add to Portfolio" on a button most people
                    // never looked for.
                    onClick = { row -> onTransactionClick(tx, row) },
                    // The separator starts under the text, past the 24 icon and its 12 gap.
                    modifier = Modifier.insetGroupedCell(i, txHistory.size, separatorStart = 52.dp),
                    ownerAddress = ownerAddress,
                    ownAddressLabel = ownAddressLabel,
                )
            }
        }
    }
}

/**
 * An address page's UTXOs tab - iOS `utxosList`: Compound UTXOs as its own section with its
 * footer when there is more than one coin, then one `.insetGrouped` card of coins, or the
 * spinner, the load-failure row or "No UTXOs." as that section's only row.
 */
@Composable
private fun AddressUtxoList(
    utxos: List<AddressHistoryService.AddressUtxo>,
    isLoading: Boolean,
    loadError: String?,
    labels: Map<String, String>,
    onRetry: () -> Unit,
    onCompound: () -> Unit,
    /** A coin's name, saved when its in-place rename ends (an empty name clears it). */
    onSaveLabel: (key: String, label: String) -> Unit,
    /** Extra room at the list's end for what floats over the page's foot (Receive / Send, the dock). */
    bottomPadding: Dp = 0.dp,
) {
    val colors = LocalAppColors.current
    // The coin being renamed in its row (iOS 1c54aa68 `renamingUtxo`, audit 2026-12-10-6 UI4: in place, never a pop-up)
    var renamingKey by remember { mutableStateOf<String?>(null) }
    var renameDraft by remember { mutableStateOf("") }
    /** Saved once, when the rename ends; only [key]'s own end counts, so starting another coin's leaves that one open. */
    fun finishRename(key: String? = renamingKey) {
        val renaming = renamingKey ?: return
        if (key != renaming) return
        renamingKey = null
        onSaveLabel(renaming, renameDraft)
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = InsetGroupedTopGap, bottom = 16.dp + bottomPadding),
    ) {
        if (utxos.size > 1) {
            item(key = "compound") {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .insetGroupedCell(0, 1)
                            .clickable(onClick = onCompound)
                            .padding(horizontal = 16.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.CallMerge, null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                        Text(
                            stringResource(R.string.compound_utxos),
                            color = KaspaTeal,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    // The section footer.
                    Text(
                        stringResource(R.string.compound_utxos_description),
                        color = colors.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 7.dp, bottom = 24.dp)
                    )
                }
            }
        }
        when {
            isLoading && utxos.isEmpty() -> item(key = "loading") {
                Box(
                    modifier = Modifier.insetGroupedCell(0, 1).padding(horizontal = 16.dp, vertical = 15.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal)
                }
            }
            // The load-failure row when the node could not be asked, otherwise "No UTXOs.".
            utxos.isEmpty() -> item(key = "empty") {
                if (loadError != null) {
                    UtxoLoadFailureRow(detail = loadError, retry = onRetry, modifier = Modifier.insetGroupedCell(0, 1))
                } else {
                    Text(
                        stringResource(R.string.no_utxos),
                        color = colors.textSecondary,
                        fontSize = 17.sp,
                        modifier = Modifier.insetGroupedCell(0, 1).padding(horizontal = 16.dp, vertical = 15.dp),
                    )
                }
            }
            else -> itemsIndexed(utxos, key = { _, u -> "${u.transactionId}:${u.index}" }) { i, utxo ->
                val key = "${utxo.transactionId}:${utxo.index}"
                val isRenaming = renamingKey == key
                SpendingAddressUtxoRow(
                    utxo = utxo,
                    label = labels[key],
                    onRenameClick = {
                        if (isRenaming) {
                            finishRename(key)
                        } else {
                            // another coin's rename ends (and saves) first
                            finishRename()
                            renameDraft = labels[key].orEmpty()
                            renamingKey = key
                        }
                    },
                    rename = if (isRenaming) InlineUtxoRename(renameDraft, { renameDraft = it }, { finishRename(key) }) else null,
                    modifier = Modifier.insetGroupedCell(i, utxos.size, separatorStart = 54.dp),
                )
            }
        }
    }
}

/**
 * Receive and Send at the foot of an address's page (iOS `safeAreaInset(edge: .bottom)`): two
 * accent capsules 12 apart, 16 in and 16 off the bottom. Send is "arrow.up.circle.fill" and, with
 * nothing to send, disabled at half opacity as iOS draws it.
 */
@Composable
private fun AddressReceiveSendBar(
    receiveEnabled: Boolean,
    sendEnabled: Boolean,
    onReceive: () -> Unit,
    onSend: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
            // Above the dock the page runs under (0 where there is none).
            .padding(bottom = LocalDockInset.current),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Send on the left, Receive on the right, as everywhere (iOS 5.7)
        AddressBarCapsule(null, stringResource(R.string.send), FontWeight.Bold, sendEnabled, onSend, Modifier.weight(1f))
        AddressBarCapsule(Icons.Default.QrCode, stringResource(R.string.receive), FontWeight.SemiBold, receiveEnabled, onReceive, Modifier.weight(1f))
    }
}

@Composable
private fun AddressBarCapsule(
    /** Null: iOS's "arrow.up.circle.fill" - a black disc with the arrow cut out in the accent. */
    icon: ImageVector?,
    title: String,
    weight: FontWeight,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(52.dp).alpha(if (enabled) 1f else 0.5f),
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = KaspaTeal,
            contentColor = Color.Black,
            disabledContainerColor = KaspaTeal,
            disabledContentColor = Color.Black,
        )
    ) {
        if (icon != null) Icon(icon, null, modifier = Modifier.size(18.dp))
        else FilledCircleArrow(up = true, color = Color.Black, cutout = KaspaTeal, size = 17.dp)
        Spacer(Modifier.width(8.dp))
        Text(title, fontSize = 15.sp, fontWeight = weight)
    }
}

/** SF Symbols' "arrow.up.circle.fill" / "arrow.down.circle.fill": a [color] disc with the arrow
 *  cut out of it, drawn in [cutout] (what is behind the symbol). */
@Composable
private fun FilledCircleArrow(up: Boolean, color: Color, cutout: Color, size: Dp) {
    Box(Modifier.size(size).background(color, CircleShape), contentAlignment = Alignment.Center) {
        Icon(
            if (up) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
            null,
            tint = cutout,
            modifier = Modifier.size(size * 0.68f),
        )
    }
}

/** "Contains username" capsule tag shown on spending/cold address rows that hold a .kachat name
 *  — shared component ported from iOS's ContainsDomainTag (iOS 518fdc8c wording). */
@Composable
fun ContainsDomainTag() {
    Text(
        text = stringResource(R.string.names54_contains_username),
        color = KaspaTeal,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .background(KaspaTeal.copy(alpha = 0.15f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** Default tapback-style set, not a full emoji keyboard - user-customizable via Settings > Chats
 *  > Quick Reactions (see [com.kachat.app.repository.AppSettingsRepository.quickReactionEmojis]),
 *  this is just the fallback [QuickReactionBar] uses until then. */
val QUICK_REACTION_EMOJIS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

/**
 * Which message's quick-reaction bar is open, if any - iOS's screen-level
 * `activeQuickReactionMessageId`: one bar at a time, and a tap anywhere in the message list
 * ([closesQuickReactionBar]) closes it.
 */
object QuickReactionBarState {
    var activeId by mutableStateOf<String?>(null)
}

/**
 * On a message list: a tap anywhere in it closes the open quick-reaction bar, alongside whatever
 * else the tap does (iOS's `simultaneousGesture(TapGesture())` on the list). Scrolls don't count.
 */
fun Modifier.closesQuickReactionBar(): Modifier = composed {
    // Leaving the chat closes it too: iOS's bar is the screen's state and goes with it.
    DisposableEffect(Unit) { onDispose { QuickReactionBarState.activeId = null } }
    this
}.pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = androidx.compose.ui.input.pointer.PointerEventPass.Initial)
        var moved = false
        while (true) {
            val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
            if (!change.pressed) {
                if (!moved && QuickReactionBarState.activeId != null) QuickReactionBarState.activeId = null
                break
            }
        }
    }
}

/**
 * The bar a double-tapped message shows - iOS's `QuickReactionBarView`, laid out directly above
 * the bubble in the list rather than floating over it: "+" (the full picker, [onMore]) and the
 * quick emoji in a row, the reply arrow under them at the trailing edge, on the app's frosted
 * card (18 corners, 14 by 10 inside).
 */
@Composable
fun QuickReactionBar(
    onReact: (String) -> Unit,
    /** Null: no arrow, the message can't be replied to (iOS 0cfb9cd4). */
    onReply: (() -> Unit)?,
    onMore: () -> Unit,
    emojis: List<String> = QUICK_REACTION_EMOJIS,
    modifier: Modifier = Modifier,
) {
    val pickerContext = LocalContext.current
    Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .iosGlass(18.dp)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            // Six emoji at 26sp plus the picker button run past a 320dp screen once the
            // reader's font scale is up - the row scrolls sideways rather than losing one.
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Leads the row: the six quick emoji cover the common cases, and this is the way
            // to any of the others without going to Settings to change which six they are.
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(LocalAppColors.current.textPrimary.copy(alpha = 0.08f))
                    .clickable(onClick = onMore),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = stringResource(R.string.more_reactions),
                    tint = LocalAppColors.current.textSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
            emojis.forEach { emoji ->
                Text(
                    emoji,
                    fontSize = 26.sp,
                    modifier = Modifier.clickable {
                        EmojiRecents.record(pickerContext, emoji)
                        onReact(emoji)
                    }
                )
            }
        }
        // A 44 target without moving the bar's layout (iOS audit 2026-11-24 #39): laid out as 30,
        // drawn and tapped as 44 around it, inside the bar's own padding.
        if (onReply != null) Box(
            Modifier
                .layout { measurable, constraints ->
                    val extra = 7.dp.roundToPx()
                    val placeable = measurable.measure(
                        androidx.compose.ui.unit.Constraints.fixed(30.dp.roundToPx() + 2 * extra, 30.dp.roundToPx() + 2 * extra)
                    )
                    layout(30.dp.roundToPx(), 30.dp.roundToPx()) { placeable.place(-extra, -extra) }
                }
                .clip(CircleShape)
                .clickable(onClick = onReply),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = stringResource(R.string.reply), tint = KaspaTeal, modifier = Modifier.size(18.dp))
        }
    }
}

/**
 * [QuickReactionBar] for the message [messageId], when its bar is the open one: closes the bar
 * on any choice and keeps the full picker with the bubble (the bar goes away under it, as iOS's
 * screen owns its picker). Place it first in the bubble's column, aligned to the bubble's side.
 */
@Composable
fun InlineQuickReactionBar(
    messageId: String,
    onReact: (String) -> Unit,
    onReply: (() -> Unit)?,
    /** The quick set; the Settings > Chats > Quick Reactions one when the caller has none. */
    emojis: List<String>? = null,
) {
    // reply mode's copy of the message only shows (iOS 0cfb9cd4)
    if (com.kachat.app.ui.components.LocalIsReplyCopy.current) return
    var showFullPicker by remember { mutableStateOf(false) }
    if (showFullPicker) {
        EmojiReactionPickerSheet(
            onDismiss = { showFullPicker = false },
            onPick = { onReact(it) },
        )
    }
    if (QuickReactionBarState.activeId == messageId) {
        val quickSet = emojis ?: run {
            val settingsViewModel: com.kachat.app.viewmodels.SettingsViewModel = hiltViewModel()
            settingsViewModel.quickReactionEmojis.collectAsState().value
        }
        QuickReactionBar(
            onReact = { emoji -> onReact(emoji); QuickReactionBarState.activeId = null },
            onReply = onReply?.let { reply -> { reply(); QuickReactionBarState.activeId = null } },
            onMore = { QuickReactionBarState.activeId = null; showFullPicker = true },
            emojis = quickSet,
            modifier = Modifier.padding(bottom = 4.dp),
        )
    }
}

/** Small rounded pill overlapping a bubble's bottom outer corner, showing the distinct emoji reacted with (and a count when more than one person used the same one). */
@Composable
fun ReactionPill(reactions: List<ReactionEntity>, modifier: Modifier = Modifier, myAddress: String? = null) {
    val counts = remember(reactions) { reactions.groupingBy { it.emoji }.eachCount() }
    // Status of the local user's own reaction: "pending" → no icon, "sent" → green checkmark once it
    // goes through, "failed" → red error icon + red outline (the tappable Retry is under the message).
    // Only the local user's reaction ever pends/fails; everyone else's is always "sent".
    val myReaction = remember(reactions, myAddress) { reactions.firstOrNull { it.reactorAddress == myAddress } }
    // The green "sent" checkmark is a recent confirmation, not a permanent badge - drop it once the
    // reaction is older than 10 minutes. Computed each recomposition (not remembered) so it clears
    // on the next refresh past the window. Pending/failed are always shown.
    val myStatus = myReaction?.let { r ->
        when (r.deliveryStatus) {
            "failed" -> "failed"
            "sent" -> if (System.currentTimeMillis() - r.blockTimestamp < 600_000L) "sent" else null
            else -> null
        }
    }
    Surface(
        color = LocalAppColors.current.surfaceVariant,
        shape = RoundedCornerShape(50),
        shadowElevation = 2.dp,
        border = if (myStatus == "failed") BorderStroke(1.dp, LocalAppColors.current.danger.copy(alpha = 0.6f)) else null,
        modifier = modifier
    ) {
        Row(
            // A message with many different reactions would otherwise grow a pill wider than the
            // screen; it scrolls instead, so every reaction stays reachable.
            modifier = Modifier
                .widthIn(max = 240.dp)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (myStatus) {
                "failed" -> Icon(
                    imageVector = Icons.Default.Error,
                    contentDescription = stringResource(R.string.failed_to_send),
                    tint = LocalAppColors.current.danger,
                    modifier = Modifier.size(11.dp)
                )
                "sent" -> Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = LocalAppColors.current.success,
                    modifier = Modifier.size(11.dp)
                )
            }
            counts.forEach { (emoji, count) ->
                Text(emoji, fontSize = 13.sp)
                if (count > 1) {
                    Text(count.toString(), fontSize = 11.sp, color = LocalAppColors.current.textSecondary, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * "Edit KaChat Profile": the live address profile editor ([KachatLiveProfileEditorScreen], iOS
 * 5df42b4) on both networks - it writes the `kchat:1:profile:` record, a self-send that needs no
 * registry, so it saves on mainnet too; only the primary name waits for mainnet's registry (iOS
 * d36fc42). The placeholder below (iOS 09e0403) is the switch-back.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatProfileEditorScreen(
    onBack: () -> Unit,
) {
    // The live editor on every network since iOS 7227d69, and it saves there too since d36fc42.
    // The placeholder below is kept, unreachable, as the switch-back.
    if (com.kachat.app.services.kachatnames.KachatNamesService.isEnabled) {
        KachatLiveProfileEditorScreen(onBack = onBack)
        return
    }
    val colors = LocalAppColors.current
    @Composable
    fun placeholderRow(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector? = null) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(text, color = colors.textSecondary)
        }
    }
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.edit_kachat_profile), color = colors.textPrimary, fontWeight = FontWeight.Bold) },
                actions = {
                    SheetBarButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.padding(end = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            SettingsSection(title = null) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.AlternateEmail, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.kachat_profile_coming_body), color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                }
            }
            SettingsSection(title = stringResource(R.string.avatar)) { placeholderRow(stringResource(R.string.choose_avatar), Icons.Default.Photo) }
            SettingsSection(title = stringResource(R.string.banner)) { placeholderRow(stringResource(R.string.choose_banner), Icons.Default.Image) }
            SettingsSection(title = stringResource(R.string.profile)) {
                listOf(R.string.bio, R.string.x_handle, R.string.website, R.string.telegram, R.string.discord_user_id, R.string.email, R.string.github, R.string.redirect_url)
                    .forEachIndexed { index, res ->
                        if (index > 0) HorizontalDivider(color = colors.background)
                        placeholderRow(stringResource(res))
                    }
            }
            SettingsSection(title = stringResource(R.string.kachat_name_section)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.name), color = colors.textPrimary, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.none_yet), color = colors.textSecondary)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SeedPhraseScreen(viewModel: WalletViewModel, onBack: () -> Unit) {
    val secretCopyHaptic = com.kachat.app.util.rememberHaptics()
    var revealed by remember { mutableStateOf(false) }
    val mnemonic = remember { viewModel.getActiveMnemonic() ?: "" }
    // A passphrase (the "25th word") changes every key: the words alone restore a different,
    // empty wallet, so the backup screen must say so and show it (iOS 3076ab7, IOS-017).
    val passphrase = remember { viewModel.getActivePassphrase() }
    val privateKey = remember { viewModel.getPrivateKeyHex() }
    val words = remember { mnemonic.split(" ") }
    val context = LocalContext.current
    /** The words as a SeedQR for KasSigner (iOS 5.6, owner 2026-12-15). */
    var showSeedQr by remember { mutableStateOf(false) }

    // Blocks screenshots and screen recording of the seed phrase / private key for as long as
    // this screen is on-screen (window-level flag, the standard Android mechanism - unlike iOS,
    // which has no API to block a screenshot outright, only to detect active screen recording
    // after the fact via UIScreen.isCaptured). Cleared on leaving so it doesn't leak onto other
    // screens. Set on the window it is drawn in, a dialog's own if it is ever in one (a bottom
    // sheet must be SecureOn itself - see rememberHostWindow). Counted with every other secure
    // screen on that window, so one leaving can't lift it early (audit 2026-12-07 L26).
    // From API 35 both a screenshot and a recording can be seen as they happen, so this screen does what the iPhone does
    // (iOS 5.6 `SecureView`, `userDidTakeScreenshotNotification`): the words are blurred while the screen is recorded or
    // mirrored, and a screenshot gets "Delete That Screenshot". Below it the window still refuses the capture.
    if (!com.kachat.app.ui.components.ScreenCapture.isDetectable) SecureWindowWhileShown(rememberHostWindow())
    com.kachat.app.ui.components.KeptOutOfRecents()
    com.kachat.app.ui.components.ScreenshotWarning(enabled = revealed && !showSeedQr)
    // no other app's overlay over Reveal and Copy (security audit 2026-11-27 S3)
    OverlayTouchGuard()

    // Auto-hides the words again after a window long enough to write them down (20 s, iOS d063b897;
    // the private key reveals stay at 7) instead of leaving them on screen indefinitely once
    // revealed — someone glancing at the phone later shouldn't still see them.
    LaunchedEffect(revealed, showSeedQr) {
        // not under the SeedQR: it hides them as it closes (iOS 5.6, audit 2026-12-16 N6)
        if (revealed && !showSeedQr) {
            delay(20_000)
            revealed = false
        }
    }
    if (showSeedQr) {
        SeedQrSheet(
            words = words,
            hasPassphrase = !passphrase.isNullOrEmpty(),
            // the words hide once it closes, not under it: it closed itself while being scanned (iOS audit 2026-12-16 N6)
            onDismiss = {
                showSeedQr = false
                revealed = false
            },
        )
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.seed_phrase), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                actions = {
                    SheetBarButton(stringResource(R.string.done), onClick = onBack, modifier = Modifier.padding(end = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        }
    ) { padding ->
        // it scrolls: 24 words on a small phone, with a passphrase or large text, ran off the bottom (iOS 5.7, audit 2026-12-31)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF2C1E1E))
                    .padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = LocalAppColors.current.warning,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(
                        text = stringResource(R.string.security_warning),
                        color = LocalAppColors.current.warning,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.anyone_with_your_seed_phrase_can),
                        color = Color(0xFF948B8B),
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(R.string.best_practice_is_to_write_your_12),
                        color = Color(0xFF948B8B),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            if (passphrase != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = LocalAppColors.current.warning,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.seed_phrase_also_uses_passphrase),
                        color = LocalAppColors.current.warning,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            if (!revealed) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        // a fill and an edge of its own, as the words have
                        .clip(RoundedCornerShape(12.dp))
                        .background(IosTertiaryFill())
                        .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(12.dp))
                        .clickable { revealed = true }
                        .padding(60.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        imageVector = Icons.Default.VisibilityOff,
                        contentDescription = null,
                        tint = LocalAppColors.current.textSecondary,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.tap_to_reveal_seed_phrase),
                        color = LocalAppColors.current.textSecondary,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            } else {
                // blurred while the screen is recorded or mirrored (iOS `SecureView`)
                com.kachat.app.ui.components.HiddenWhileRecorded(Modifier.fillMaxWidth()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    maxItemsInEachRow = 3
                ) {
                    words.forEachIndexed { index, word ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                // a fill and an edge of its own: the sheet's own colour in Dark (iOS 5.6)
                                .background(IosTertiaryFill())
                                .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${index + 1}",
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 12.sp,
                                modifier = Modifier.width(20.dp)
                            )
                            Text(
                                text = word,
                                color = LocalAppColors.current.textPrimary,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                }
                // Under the words, with the same window, blur and 7-second auto-hide.
                if (passphrase != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    com.kachat.app.ui.components.HiddenWhileRecorded(Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(LocalAppColors.current.surface)
                            .padding(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.seed_phrase_passphrase_label),
                            color = LocalAppColors.current.textSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = passphrase,
                            color = LocalAppColors.current.textPrimary,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            if (revealed) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // Both copies go through the sensitive path: marked secret for the system
                    // clipboard and wiped 30 seconds later (copyPrivateKeyWithAutoWipe). Copying
                    // the phrase is how it reaches a password manager, which is a safer home for
                    // it than a photograph of a notebook (iOS f9beba1).
                    TextButton(onClick = {
                        // one per line with its place, "1. spirit" (iOS 5.6 `SeedPhrase.numbered`, owner 2026-12-17); K's own
                        // Paste leaves the numbers out
                        copyPrivateKeyWithAutoWipe(context, com.kachat.app.util.SeedQR.numbered(words), label = "recovery phrase")
                        secretCopyHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        IosToasts.show(context.getString(R.string.words_copied_clipboard_will_clear_in_30s))
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ContentCopy, null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.copy_12_or_24_words), color = KaspaTeal)
                        }
                    }
                    TextButton(onClick = {
                        copyPrivateKeyWithAutoWipe(context, privateKey)
                        // iOS SettingsView: the haptic and the 30-second notice, as the phrase has.
                        secretCopyHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        IosToasts.show(context.getString(R.string.private_key_hex_copied_clipboard_will_clear))
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Tag, null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.copy_private_key_hex), color = KaspaTeal)
                        }
                    }
                    TextButton(onClick = { showSeedQr = true }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.QrCode, null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.wo56_show_seedqr), color = KaspaTeal)
                        }
                    }
                }
            }
            
            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    navController: NavController,
    // 4.0 (matches iOS): null renders the settings HUB (one row per category); a key renders
    // just that category's items as its own page.
    sectionKey: String? = null,
    walletViewModel: WalletViewModel = hiltViewModel(),
    connectionViewModel: ConnectionViewModel = hiltViewModel(),
    chatViewModel: ChatViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
    /** The hub's back arrow: Settings is pushed from Profile's gear (iOS 1de489f0). Null on a wallet-only account's
     *  dock, where it is a tab (iOS 5.6). */
    onBack: (() -> Unit)? = { navController.popBackStack() },
    /** Account > Switch Account: the accounts saved on this phone ([AccountMenu]), as holding Profile on the
     *  dock shows them. */
    onSwitchAccount: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val balance by walletViewModel.fullBalance.collectAsState()
    val biometricSeedPhraseEnabled by walletViewModel.biometricSeedPhraseEnabled.collectAsState()
    val notificationsEnabled by settingsViewModel.notificationsEnabled.collectAsState()
    // The switch is only true when Android agrees: a stored "on" with the OS permission revoked
    // would show as enabled while nothing could ever arrive.
    val notificationSettingsContext = LocalContext.current
    var notificationPermissionGranted by remember {
        mutableStateOf(androidx.core.app.NotificationManagerCompat.from(notificationSettingsContext).areNotificationsEnabled())
    }
    // Coming back from the system's notification settings (the alert below sends you there).
    val notificationLifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(notificationLifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                notificationPermissionGranted = androidx.core.app.NotificationManagerCompat.from(notificationSettingsContext).areNotificationsEnabled()
            }
        }
        notificationLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { notificationLifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // iOS NotificationsHubPage: the spinner and disabled switch while push turns on, the alert when
    // the permission is refused, and the toast for any failure, the refusal included.
    var isEnablingPush by remember { mutableStateOf(false) }
    var notificationPermissionDenied by remember { mutableStateOf(false) }
    val pushEnableScope = rememberCoroutineScope()
    val enablePushNotifications: () -> Unit = {
        isEnablingPush = true
        pushEnableScope.launch {
            val enabled = settingsViewModel.enablePushNotifications()
            isEnablingPush = false
            if (!enabled) IosToasts.error(context.getString(R.string.push_subscription_failed))
        }
    }
    val onNotificationPermissionDenied: () -> Unit = {
        isEnablingPush = false
        notificationPermissionDenied = true
        IosToasts.error(context.getString(R.string.push_subscription_failed))
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionGranted = granted
        // Only flip the setting on when Android actually agreed - otherwise the switch would
        // sit on with nothing behind it.
        if (granted) enablePushNotifications() else onNotificationPermissionDenied()
    }
    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            isEnablingPush = true
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            // Nothing to ask below Android 13: notifications were blocked in the system's settings.
            onNotificationPermissionDenied()
        }
    }
    val showFeeEstimate by settingsViewModel.showFeeEstimate.collectAsState()
    val kaspaExplorer by chatViewModel.kaspaExplorer.collectAsState()
    val exportChatHistoryState by chatViewModel.exportState.collectAsState()
    val importChatHistoryState by chatViewModel.importState.collectAsState()
    val scrollState = rememberScrollState()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val importChatHistoryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) chatViewModel.importChatHistory(uri)
    }

    LaunchedEffect(Unit) {
        walletViewModel.refreshBalance()
    }

    // "Wipe and Re-sync" flow: the chat picker and the blocking progress modal
    // render as full-screen overlays over the whole Scaffold (same in-composition Box pattern
    // as ChatRestoreProgressOverlay on the storage pages), so their visibility lives up here.
    var showResyncChatPicker by remember { mutableStateOf(false) }
    var showResyncScopeDialog by remember { mutableStateOf(false) }
    /** A wallet-only account (iOS 5.6): no chats, posts or anything social here, and what Profile had. */
    val walletOnly by com.kachat.app.services.WalletOnly.on.collectAsState()
    /** Everything in K (iOS 5.7 `isWhole`): a chat-only account has no Posts, Kaspa Hub or bell. */
    val isWhole = com.kachat.app.services.AccountKind.flow.collectAsState().value == com.kachat.app.services.AccountKind.SOCIAL

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (sectionKey != null) {
                // A category page is pushed inside the sheet's navigation stack: iOS's inline bar
                // with the back chevron on the left and the page's title in the middle - no
                // connection dot, no balance.
                SettingsSubpageBar(
                    title = settingsSectionTitle(sectionKey),
                    onBack = { navController.popBackStack() },
                )
            } else {
            // Pushed from Profile's gear (iOS 1de489f0, owner 2026-12-03; a dock tab before): the back
            // arrow and the balance, with the title fixed under them, so it can't scroll away (iOS d063b897
            // PinnedListHeader). The connection dot is on the Connection Status row (iOS 3c319357).
            Column(Modifier.background(LocalAppColors.current.background).statusBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // measured on the iPhone: the bar's centre 37 below the sheet's top
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) SheetBarBackButton(onClick = onBack) else Spacer(Modifier.width(63.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { BalanceLabelRow(balance, copyOnTap = true) }
                // as wide as what leads, so the balance stays in the middle
                Spacer(Modifier.width(if (onBack != null) 44.dp else 63.dp))
            }
            Text(
                stringResource(R.string.settings_title),
                color = LocalAppColors.current.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = LargeTitleSize,
                maxLines = 1,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
            )
            }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState),
            // The hub keeps its own measured spacing; a category page is an iOS Form, its
            // sections spaced by SettingsFormSection.
            verticalArrangement = if (sectionKey == null) Arrangement.spacedBy(24.dp) else Arrangement.Top
        ) {
            // A Form's first header sits 4 under the inline bar.
            if (sectionKey != null) Spacer(Modifier.height(4.dp))
            if (sectionKey == null) {
                // Most used first (iOS a512e744, owner 2026-12-02; fourteen in alphabetical
                // order before). An option goes in one of these, not in a row of its own here.
                Spacer(Modifier.height(8.dp))
                Surface(
                    color = LocalAppColors.current.surface,
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                    SettingsNavigationItem(stringResource(R.string.a51settings_account), com.kachat.app.ui.theme.IosSymbols.PersonCropCircle, onClick = { navController.navigate("settings_section/account") })
                    SettingsDivider(inset = IosRowTextInset)
                    SettingsNavigationItem(stringResource(R.string.notifications), com.kachat.app.ui.theme.IosSymbols.BellBadge, onClick = { navController.navigate("settings_section/notifications") })
                    SettingsDivider(inset = IosRowTextInset)
                    if (!walletOnly) {
                        SettingsNavigationItem(settingsSectionTitle("chats"), com.kachat.app.ui.theme.IosSymbols.BubbleLeftAndBubbleRight, onClick = { navController.navigate("settings_section/chats") })
                        SettingsDivider(inset = IosRowTextInset)
                    }
                    SettingsNavigationItem(stringResource(R.string.appearance), com.kachat.app.ui.theme.IosSymbols.PaintbrushPointed, onClick = { navController.navigate("settings_section/appearance") })
                    SettingsDivider(inset = IosRowTextInset)
                    SettingsNavigationItem(stringResource(R.string.storage), com.kachat.app.ui.theme.IosSymbols.InternalDrive, onClick = { navController.navigate("settings_section/storage") })
                    SettingsDivider(inset = IosRowTextInset)
                    ConnectionStatusNavigationRow(connectionViewModel, onClick = { navController.navigate("connection_status") })
                    SettingsDivider(inset = IosRowTextInset)
                    SettingsNavigationItem(stringResource(R.string.a51settings_advanced), com.kachat.app.ui.theme.IosSymbols.Gearshape2, onClick = { navController.navigate("settings_section/advanced") })
                    SettingsDivider(inset = IosRowTextInset)
                    SettingsNavigationItem(stringResource(R.string.a51settings_help_and_about), com.kachat.app.ui.theme.IosSymbols.QuestionmarkCircle, onClick = { navController.navigate("settings_section/help") })
                    }
                }
                // Donate to K left (iOS 5d764661, owner 2026-12-15): App Review 3.1.1 holds that paying the developer needs
                // In-App Purchase.
                // a wallet-only account has no Profile: Log Out is here (iOS 5.6); then the app's version, under
                // everything (iOS 5.6, owner 2026-12-14)
                SettingsHubFooter(walletOnly = walletOnly, onLogOut = { walletViewModel.logout() })
            }

            if (sectionKey == "account") {
                // Who this account is and what protects it (iOS a512e744 `accountPage`): its name, its
                // backup (Complete Your Backup while it's owed, the words behind the biometric gate
                // when enabled, and the card), the biometric switches, and Delete Account.
                AccountNameSection(viewModel = walletViewModel)
                // Holding Profile on the dock does it from anywhere; this is the way for who doesn't know it
                // (iOS 345a03c3, audit 2026-12-03 M11).
                SettingsFormSection(title = null) {
                    val switchHaptic = com.kachat.app.util.rememberHaptics()
                    SettingsActionItem(
                        stringResource(R.string.shell345_switch_account),
                        com.kachat.app.ui.theme.IosSymbols.Person2,
                        KaspaTeal,
                        labelColor = LocalAppColors.current.textPrimary,
                    ) {
                        switchHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                        onSwitchAccount()
                    }
                }
                val accountAddress by walletViewModel.address.collectAsState()
                val backupPendingAddresses by walletViewModel.accountBackupStatus.pendingAddresses.collectAsState()
                val backupOwed = accountAddress != null && accountAddress in backupPendingAddresses
                if (backupOwed) {
                    SettingsFormSection(title = null) {
                        SettingsActionItem(
                            stringResource(R.string.settings_complete_your_backup),
                            Icons.Filled.GppMaybe,
                            LocalAppColors.current.warning,
                            labelColor = LocalAppColors.current.textPrimary,
                        ) {
                            unlockAccountBackup(context, biometricSeedPhraseEnabled) { navController.navigate("account_backup") }
                        }
                    }
                }
                SettingsFormSection(title = stringResource(R.string.settings_back_up_account)) {
                    SettingsActionItem(stringResource(R.string.view_seed_phrase), com.kachat.app.ui.theme.IosSymbols.Key, KaspaTeal, labelColor = LocalAppColors.current.textPrimary) {
                        if (biometricSeedPhraseEnabled) {
                            context.authenticateWithDeviceCredential(
                                title = context.getString(R.string.unlock_to_view_your_12_or_24),
                                onSuccess = { navController.navigate("seed_phrase") }
                            )
                        } else {
                            navController.navigate("seed_phrase")
                        }
                    }
                    // Back Up to NFC Card left with NFC (iOS 5d764661, owner 2026-12-15, App Review 2.1).
                }
                // to watch this account in another wallet (iOS 5.6, owner 2026-12-15)
                ExtendedPublicKeySection(biometricSeedPhraseEnabled = biometricSeedPhraseEnabled)
                // quantum-safe private chats: where this account stands, how it works (QuantumSafeViews.kt, iOS SettingsView)
                if (!com.kachat.app.services.WalletOnly.isOn) {
                    SettingsFormSection(title = null) {
                        SettingsNavigationItem(
                            stringResource(R.string.qs56_title), com.kachat.app.ui.theme.IosSymbols.LockShield,
                            onClick = { navController.navigate(com.kachat.app.ui.SettingsShellRoutes.QUANTUM_SAFE_CHATS) },
                        )
                    }
                }
                SettingsFormSection(title = stringResource(R.string.security)) {
                    // Shared with the accounts screen's App Settings (see AppSettingsScreen.kt) -
                    // every row is app-wide, so both entry points render the exact same items.
                    SecuritySettingsItems(walletViewModel = walletViewModel)
                }
                // Last on Account, apart from the rest. Never blocked by a missing backup, only
                // warned about.
                var showDeleteAccount by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                // The seed phrase or backup steps opened over the Delete warning, which they close
                // back to (iOS shows them as a sheet over it).
                var returnToDeleteAccount by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    if (returnToDeleteAccount) {
                        returnToDeleteAccount = false
                        showDeleteAccount = true
                    }
                }
                SettingsFormSection(title = null) {
                    SettingsActionItem(
                        stringResource(R.string.delete_account),
                        Icons.Outlined.Delete,
                        LocalAppColors.current.danger,
                    ) { showDeleteAccount = true }
                }
                if (showDeleteAccount) {
                    fun openOverWarning(route: String) {
                        unlockAccountBackup(context, biometricSeedPhraseEnabled) {
                            showDeleteAccount = false
                            returnToDeleteAccount = true
                            navController.navigate(route)
                        }
                    }
                    DeleteAccountSheet(
                        confirmSubtitle = stringResource(R.string.removes_this_account_and_its_data_from),
                        notBackedUp = backupOwed,
                        onViewSeedPhrase = { openOverWarning("seed_phrase") },
                        onBackUp = { openOverWarning("account_backup") },
                        accountAddress = accountAddress,
                        // Deleting asks the device's lock first (iOS d1844582).
                        onConfirm = {
                            context.authenticateWithDeviceCredential(
                                title = context.getString(R.string.confirm_deleting_account),
                                onSuccess = { walletViewModel.deleteCurrentAccount() },
                            )
                        },
                        onDismiss = { showDeleteAccount = false },
                    )
                }
            }

            if (sectionKey == "help") {
                // Help & About (iOS a512e744 `HelpAndAboutPage`): the guides, then About.
                HelpGuidesSection(
                    onKachatNamesGuide = { navController.navigate(com.kachat.app.ui.SettingsShellRoutes.KACHAT_NAMES_GUIDE) },
                    onKusdtGuide = { navController.navigate(com.kachat.app.ui.SettingsShellRoutes.TOKEN_GUIDE) },
                    onQuantumSafeChats = { navController.navigate(com.kachat.app.ui.SettingsShellRoutes.QUANTUM_SAFE_CHATS) },
                )
                AboutSection(
                    viewModel = walletViewModel,
                    onOpenLicenses = { navController.navigate("open_source_licenses") },
                    onOpenTerms = { navController.navigate(com.kachat.app.ui.SettingsShellRoutes.TERMS_OF_USE) },
                )
            }

            if (sectionKey == "appearance") {
                // iOS customizationPage: one section - the two pickers, Show Fee Estimate and Show
                // Profile Badge (no ending switch since iOS 522fd9f4: names are always bare).
                SettingsFormSection(title = null, first = true) {
                    // Language / Currency are shared with the accounts screen's App
                    // Settings (iOS AppWideCustomizationPickers); the fee estimate belongs to this
                    // account's Settings only.
                    AppWideCustomizationPickers(walletViewModel)
                    // a wallet-only account has no composer, Profile or Kaspa Hub (iOS 5.6)
                    if (!walletOnly) {
                    SettingsDivider()
                    // Moved here from Chats: it decides whether a number is drawn on the composer,
                    // which is a display preference, not a chat behaviour.
                    SettingsSwitchItem(stringResource(R.string.show_fee_estimate), showFeeEstimate) { enabled ->
                        settingsViewModel.setShowFeeEstimate(enabled)
                    }
                    // The number on Profile's dock icon (iOS 09c9e601, owner 2026-11-28): off for
                    // those who'd rather not see it. The bell on Profile still counts.
                    if (isWhole) {
                        SettingsDivider()
                        val showProfileBadge by com.kachat.app.ui.DockLayout.profileBadgeShown.collectAsState()
                        SettingsSwitchItem(stringResource(R.string.hub09c_show_profile_badge), showProfileBadge) { shown ->
                            com.kachat.app.ui.DockLayout.setProfileBadgeShown(shown)
                        }
                    }
                    }
                }
                // Which sections Kaspa Hub's menu lists, and their order (iOS 09c9e601, owner
                // 2026-11-28).
                if (isWhole) {
                SettingsFormSection(title = null, footer = stringResource(R.string.hub09c_choose_footer)) {
                    KaspaHubSettingsRow(onClick = { navController.navigate(com.kachat.app.ui.SettingsShellRoutes.KASPA_HUB) })
                }
                }
                // All Features with both off (iOS 5.7, owner 2026-12-31)
                AccountTypeSection(onSwitch = { walletViewModel.changeKind(it) })
            }

            if (sectionKey == "advanced") {
                AdvancedSettingsSections(
                    explorerName = kaspaExplorer.displayName,
                    onOpenConnectionSettings = { navController.navigate("connection_settings") },
                    onOpenExplorer = { navController.navigate("kaspa_explorer_settings") },
                    onOpenDiagnostics = { navController.navigate("settings_section/diagnostics") },
                )
            }

            if (sectionKey == "notifications") {
                // The master switch, at the top of the page it governs (iOS NotificationsHubPage):
                // push carries wallet activity and group mentions too, so it sits above the
                // per-feature sections rather than inside one of them. No header, as on iOS.
                SettingsFormSection(title = null, first = true) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                stringResource(R.string.push_notifications),
                                color = LocalAppColors.current.textPrimary,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            if (isEnablingPush) com.kachat.app.ui.theme.IosActivityIndicator(Modifier.size(16.dp))
                        }
                        com.kachat.app.ui.theme.IosSwitch(
                            checked = notificationsEnabled && notificationPermissionGranted,
                            enabled = !isEnablingPush,
                            onCheckedChange = { enabled ->
                                when {
                                    !enabled -> settingsViewModel.setNotificationsEnabled(false)
                                    !notificationPermissionGranted -> requestNotificationPermission()
                                    else -> enablePushNotifications()
                                }
                            },
                        )
                    }
                }
                // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
                com.kachat.app.ui.components.PanelQuestion(
                    question = if (notificationPermissionDenied) com.kachat.app.ui.components.PanelMenu.Question(
                        stringResource(R.string.notifications_disabled),
                        stringResource(R.string.to_receive_notifications_please_enable_them_in),
                    ) else null,
                    choices = listOf(
                        com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.open_settings), Icons.Default.Settings) {
                            notificationSettingsContext.startActivity(
                                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, notificationSettingsContext.packageName)
                            )
                        },
                        com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close) {},
                    ),
                    onDone = { notificationPermissionDenied = false },
                )

                // how much a notification shows (iOS NotificationsHubPage, owner 2026-12-19): for every kind, pushes and
                // K's own alike
                val privacyContext = LocalContext.current
                var notificationPreview by remember { mutableStateOf(com.kachat.app.services.NotificationPrivacy.current(privacyContext)) }
                SettingsFormSection(title = null, footer = stringResource(R.string.qs56_privacy_footer)) {
                    SettingsPickerItem(
                        label = stringResource(R.string.qs56_show_in_notifications),
                        options = com.kachat.app.services.NotificationPrivacy.Preview.entries,
                        selected = notificationPreview,
                        optionLabel = { stringResource(it.labelRes) },
                        onSelect = {
                            notificationPreview = it
                            com.kachat.app.services.NotificationPrivacy.set(privacyContext, it)
                        },
                    )
                }

                // All on this page (iOS a512e744, owner 2026-12-02; a page each for Chats, Wallet and
                // Posts before). Chats, groups and public chats are switched on their own screens.
                SoundNotificationSection(settingsViewModel)
                WalletNotificationSection(settingsViewModel)
                // Posts' kinds (iOS 148a5331); public chats keep their own bells, in each room.
                // not on an account with no Posts (iOS 5.7 `KaPostsFeature.isEnabled`)
                if (isWhole) PostsNotificationSection()
            }

            if (sectionKey == "chats") {
                // Who Can Message You? first, in its own card (iOS 2026-11-23 `WhoCanMessageRow`).
                WhoCanMessageSettingsSection(onOpen = { navController.navigate(WhoCanMessageRoutes.SETTINGS) })
                SettingsFormSection(title = null) {
                    val quickReactionEmojis by settingsViewModel.quickReactionEmojis.collectAsState()
                    // Higher quality photos is gone: Send asks a quality for each on-chain photo
                    // (iOS 7c5c22e3). The emojis in iOS's caption, in the label colour.
                    SettingsNavigationItem(
                        stringResource(R.string.quick_reactions),
                        com.kachat.app.ui.theme.IosSymbols.FaceSmilingFill,
                        quickReactionEmojis.joinToString(""),
                        valueFontSize = 12.sp,
                        valueColor = LocalAppColors.current.textPrimary,
                        onClick = { navController.navigate("quick_reaction_settings") }
                    )
                }
                // What Tip sends, the same in Posts and in a 1:1 chat's + (owner's call, iOS 518fdc8c;
                // here from Customization, iOS a512e744).
                var showTippingSettings by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
                if (isWhole) SettingsFormSection(title = null, footer = stringResource(R.string.shell54_tipping_footer)) {
                    SettingsNavigationItem(stringResource(R.string.kpui_tipping), com.kachat.app.ui.theme.IosSymbols.Gift, onClick = { showTippingSettings = true })
                }
                if (showTippingSettings) {
                    KaPostsTippingSettingsScreen(onBack = { showTippingSettings = false })
                }
                // The cool down, Muted and Blocked. No switch for Posts itself (iOS 345a03c3, owner 2026-12-03).
                PostsSettingsSections()
            }

            if (sectionKey == "storage") {
                // Storage hub (iOS storagePage): on-device settings first, then Cache & Photos, Chat
                // History, the one cloud provider, and the wipe-and-resync.
                val localStorageSizeBytes by chatViewModel.localStorageSizeBytes.collectAsState()
                LaunchedEffect(Unit) { chatViewModel.refreshLocalStorageSize() }
                // no messages to keep, export or re-sync on a wallet-only account (iOS 5.6)
                if (!walletOnly) SettingsFormSection(title = stringResource(R.string.on_this_device)) {
                    MessageRetentionSetting(chatViewModel)
                    SettingsDivider()
                    // iOS: a footnote line in the card, not a label/value row.
                    Text(
                        stringResource(
                            R.string.storage_local_used,
                            localStorageSizeBytes?.let { com.kachat.app.util.IosByteCount.format(context, it) }
                                ?: stringResource(R.string.calculating)
                        ),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 16.dp, vertical = 17.dp)
                    )
                }

                // The cache and the photos you gave your contacts, on a page of their own (iOS a512e744).
                SettingsFormSection(title = null) {
                    SettingsNavigationItem(stringResource(R.string.a51settings_cache_and_photos), com.kachat.app.ui.theme.IosSymbols.PhotoStack, onClick = {
                        navController.navigate("cache_settings")
                    })
                }

                val exportInFlight = exportChatHistoryState.status == ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS
                val importInFlight = importChatHistoryState.status == ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS
                // iOS reports these as toasts (the import's result in its modal), not as lines
                // under the rows. Only results of a run started on this page are reported. Collected, not
                // read from the drawn state: a file that fails at once (or while the file picker still
                // covers K) went from running to failed between two draws and said nothing (iOS 345a03c3,
                // audit 2026-12-03 L21).
                LaunchedEffect(chatViewModel) {
                    var exportArmed = false
                    chatViewModel.exportState.collect { state ->
                        when (state.status) {
                            ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS -> exportArmed = true
                            ChatViewModel.ChatHistoryOpStatus.FAILED -> if (exportArmed) {
                                exportArmed = false
                                IosToasts.error(state.message ?: context.getString(R.string.export_failed))
                            }
                            else -> exportArmed = false
                        }
                    }
                }
                LaunchedEffect(chatViewModel) {
                    var importArmed = false
                    chatViewModel.importState.collect { state ->
                        when (state.status) {
                            ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS -> importArmed = true
                            ChatViewModel.ChatHistoryOpStatus.SUCCESS -> if (importArmed) {
                                importArmed = false
                                IosToasts.show(state.message ?: context.getString(R.string.import_complete))
                            }
                            ChatViewModel.ChatHistoryOpStatus.FAILED -> if (importArmed) {
                                importArmed = false
                                IosToasts.error(state.message ?: context.getString(R.string.import_failed))
                            }
                            else -> importArmed = false
                        }
                    }
                }
                // iOS chatHistorySection: two buttons, a spinner at the end of the one running, both
                // disabled while either runs. No footer.
                if (!walletOnly) SettingsFormSection(title = stringResource(R.string.chat_history)) {
                    SettingsBusyActionItem(
                        label = stringResource(R.string.export_chat_history),
                        icon = com.kachat.app.ui.theme.IosSymbols.SquareAndArrowUp,
                        busy = exportInFlight,
                        enabled = !exportInFlight && !importInFlight,
                    ) {
                        chatViewModel.exportChatHistory { uri ->
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/json"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, context.getString(R.string.export_chat_history)))
                        }
                    }
                    SettingsDivider(inset = IosRowTextInset)
                    SettingsBusyActionItem(
                        label = stringResource(R.string.import_chat_history),
                        // SF "square.and.arrow.down": a tray with an arrow into it.
                        icon = com.kachat.app.ui.theme.IosSymbols.SquareAndArrowDown,
                        busy = importInFlight,
                        enabled = !exportInFlight && !importInFlight,
                    ) {
                        importChatHistoryLauncher.launch(arrayOf("application/json"))
                    }
                }

                // For when messages are missing. Tapping only opens the panel that asks; nothing
                // is wiped until a choice there (iOS 76aec44f; here from Settings, iOS a512e744).
                val resyncPhase by chatViewModel.restoreCoordinator.phase.collectAsState()
                val resyncInFlight = resyncPhase is com.kachat.app.services.BackupRestoreCoordinator.Phase.Running
                if (!walletOnly) SettingsFormSection(title = null) {
                    SettingsActionItem(
                        stringResource(R.string.wipe_resync_incoming),
                        com.kachat.app.ui.theme.IosSymbols.ArrowTriangle2Circlepath,
                        if (resyncInFlight) KaspaTeal.copy(alpha = 0.4f) else KaspaTeal,
                        labelColor = if (resyncInFlight) LocalAppColors.current.textPrimary.copy(alpha = 0.4f) else LocalAppColors.current.textPrimary,
                    ) {
                        if (!resyncInFlight) showResyncScopeDialog = true
                    }
                }
            }

            if (sectionKey == "diagnostics") {
                // Shared with the accounts screen's App Settings (see AppSettingsScreen.kt).
                DiagnosticsSettingsSections(chatViewModel = chatViewModel)
            }

            // The hub is a tab and its pages stay inside it: each runs on under the dock and ends
            // clear of it.
            Spacer(modifier = Modifier.height(24.dp + LocalDockInset.current))
        }
    }

    // Wipe-and-resync overlays, over the whole Storage page: its panel, the scoped-resync
    // chat picker, and the same blocking progress modal the storage pages use for restores (the
    // coordinator owns the job in its own scope; the overlay is un-leavable while it runs).
    if (sectionKey == "storage") {
        // The app's panel, over the whole page (iOS 4b37172c `resyncChoices`; a half sheet before).
        // Three outcomes rather than a yes/no, each saying what it does, Cancel last.
        val syncTrouble by chatViewModel.syncTrouble.collectAsState()
        com.kachat.app.ui.components.PanelQuestion(
            question = if (showResyncScopeDialog) com.kachat.app.ui.components.PanelMenu.Question(
                stringResource(R.string.wipe_resync_incoming) + "?",
                "",
                // only while a sync is failing, in orange (audit 2026-12-05-2 L20); it clears on its own after the next complete sync
                warning = if (syncTrouble) stringResource(R.string.kachat_is_having_trouble_syncing_right_now) else "",
            ) else null,
            choices = listOf(
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.resync_all_chats), com.kachat.app.ui.theme.IosSymbols.ArrowTriangle2Circlepath,
                    hint = stringResource(R.string.resync_all_chats_subtitle), showsHint = true,
                ) { chatViewModel.wipeAndResyncIncomingMessages(null) },
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.resync_select_chats), Icons.Default.Checklist,
                    hint = stringResource(R.string.resync_select_chats_subtitle), showsHint = true,
                ) { showResyncChatPicker = true },
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.cancel), Icons.Default.Close,
                    hint = stringResource(R.string.resync_cancel_subtitle), showsHint = true,
                ),
            ),
            onDone = { showResyncScopeDialog = false },
        )
        if (showResyncChatPicker) {
            ResyncChatPickerOverlay(
                chatViewModel = chatViewModel,
                onStart = { ids ->
                    showResyncChatPicker = false
                    chatViewModel.wipeAndResyncIncomingMessages(ids)
                },
                onDismiss = { showResyncChatPicker = false }
            )
        }
        ChatRestoreProgressOverlay(chatViewModel.restoreCoordinator)
    }
    }

}

/** A Settings category page's inline title - iOS's `.navigationTitle` of each page. */
@Composable
private fun settingsSectionTitle(sectionKey: String): String = when (sectionKey) {
    "account" -> stringResource(R.string.a51settings_account)
    "notifications" -> stringResource(R.string.notifications)
    "chats" -> stringResource(if (com.kachat.app.services.AccountKind.isWhole) R.string.a51settings_chats_and_posts else R.string.chats)
    "appearance" -> stringResource(R.string.appearance)
    "storage" -> stringResource(R.string.storage)
    "advanced" -> stringResource(R.string.a51settings_advanced)
    "diagnostics" -> stringResource(R.string.diagnostics)
    "help" -> stringResource(R.string.a51settings_help_and_about)
    else -> ""
}

/** Settings > Account, the name (iOS a512e744 `AccountNameSection`): your own label for this account,
 *  on this device. Saved with Done and when you leave the screen. */
@Composable
private fun AccountNameSection(viewModel: WalletViewModel) {
    // The account the page was opened for, and its name then (iOS 4ae506da, owner 2026-12-12). A save goes to that
    // account only, and only when the name was changed here: the page closing after a switch wrote this account's name
    // onto the next one.
    val account = remember { viewModel.address.value }
    var openedWith by remember { mutableStateOf(viewModel.accountName.value.orEmpty()) }
    var name by remember { mutableStateOf(openedWith) }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    fun save() {
        val saved = viewModel.accounts.value.map { it.address }
        val target = AccountNameSave.target(account, openedWith, name, saved) ?: return
        viewModel.renameAccount(target.first, target.second)
        openedWith = target.second
    }
    DisposableEffect(Unit) {
        onDispose { save() }
    }
    SettingsFormSection(title = stringResource(R.string.account_name)) {
        com.kachat.app.ui.theme.IosPlainTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = stringResource(R.string.settings_account_name_placeholder),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                save()
                focusManager.clearFocus()
            }),
        )
    }
}

/** Where Settings > Account Name's save goes (iOS 4ae506da `AccountNameSection.save`), pure for tests. */
internal object AccountNameSave {
    /**
     * The account and name to save: [opened] (the account the page was opened for, whichever is active now) gets
     * [typed], trimmed, only when it isn't empty, differs from the name the page opened with ([openedWith]), and
     * [opened] is still one of the [saved] accounts. Null: nothing to save.
     */
    fun target(opened: String?, openedWith: String, typed: String, saved: List<String>): Pair<String, String>? {
        val trimmed = typed.trim()
        if (opened == null || trimmed.isEmpty() || trimmed == openedWith.trim()) return null
        val account = saved.firstOrNull { com.kachat.app.util.KaspaNetwork.isSameAccount(it, opened) } ?: return null
        return account to trimmed
    }
}

/** Settings > Help & About, the About section (iOS a512e744 `AboutSection`): this account's created
 *  date, then the app's version, links and licenses. */
@Composable
private fun AboutSection(viewModel: WalletViewModel, onOpenLicenses: () -> Unit, onOpenTerms: () -> Unit = {}) {
    val address by viewModel.address.collectAsState()
    val context = LocalContext.current
    fun open(url: String) {
        // No browser or mail app available: nothing to do.
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
    }
    SettingsFormSection(title = stringResource(R.string.about)) {
        // When the account was actually created or imported on this device (see
        // WalletManager.accountAddedAt); an account that predates the stamp shows nothing rather
        // than a made-up date.
        val addedAtMillis = remember(address) { address?.let { viewModel.accountAddedAt(it) } }
        AccountAboutRow(
            stringResource(R.string.created),
            addedAtMillis?.let {
                java.text.SimpleDateFormat("MMM d, yyyy 'at' h:mm a", java.util.Locale.getDefault())
                    .format(java.util.Date(it))
            } ?: "--"
        )
        AccountAboutDivider()
        // "5.0 (1)" through the betas, "5.0" at release - so anyone can say which build they are
        // on. Same shape as iOS's About row.
        AccountAboutRow(stringResource(R.string.version), com.kachat.app.util.AppVersion.display)
        AccountAboutDivider()
        AccountAboutRow(stringResource(R.string.website), "www.kdigitalfreedom.app", onClick = { open("https://www.kdigitalfreedom.app") })
        AccountAboutDivider()
        AccountAboutRow(
            stringResource(R.string.support_email),
            "kaspasilver@gmail.com",
            onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:kaspasilver@gmail.com"))) }
            },
        )
        AccountAboutDivider()
        // The Terms of Use agreed to before first use (iOS 148a5331 `TermsOfUseView`).
        AccountAboutRow(stringResource(R.string.shell_terms_of_use), null, onClick = onOpenTerms)
        AccountAboutDivider()
        AccountAboutRow(stringResource(R.string.settings_privacy_policy), null, onClick = { open("https://www.kdigitalfreedom.app/privacy/") })
        AccountAboutDivider()
        // The notices Opus and Protocol Buffers require to ship with the binary, and the
        // attribution the Apache/MIT libraries ask for. Same row as iOS's About.
        AccountAboutRow(stringResource(R.string.open_source_licenses), null, onClick = onOpenLicenses)
    }
}

/**
 * A Form button row with a leading symbol, both in [color] (iOS tints a Button's Label), and while
 * [busy] the activity indicator at the trailing edge. Disabled, it greys out as iOS's does.
 */
@Composable
private fun SettingsBusyActionItem(
    label: String,
    icon: ImageVector,
    busy: Boolean,
    enabled: Boolean,
    color: Color = KaspaTeal,
    onClick: () -> Unit,
) {
    val tint = if (enabled) color else LocalAppColors.current.textSecondary.copy(alpha = 0.6f)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = label, color = tint, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (busy) com.kachat.app.ui.theme.IosActivityIndicator(Modifier.size(20.dp))
    }
}

/**
 * Full-screen chooser for a chat-scoped "Wipe and Re-sync Incoming Messages" — the same
 * in-composition overlay pattern as [ChatRestoreProgressOverlay], listing the account's 1:1
 * conversations in chat-list row styling (avatar, name, short address) with a checkbox per
 * chat. Groups are not listed: the wipe has only ever covered 1:1 message history.
 */
@Composable
private fun ResyncChatPickerOverlay(
    chatViewModel: ChatViewModel,
    onStart: (List<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val conversations by chatViewModel.conversations.collectAsState()
    val colors = LocalAppColors.current
    val selected = remember { mutableStateListOf<String>() }

    BackHandler { onDismiss() }
    // A sheet on iOS (ResyncChatPickerView), over the tab bar.
    CoverDock()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            // Claims the hit test so the settings page underneath is unreachable while choosing.
            .pointerInput(Unit) { detectTapGestures { } }
            .statusBarsPadding()
    ) {
        SheetNavBar(
            title = stringResource(R.string.select_chats),
            leading = { SheetBarButton(stringResource(R.string.cancel), onClick = onDismiss) },
            trailing = {
                val allSelected = selected.size == conversations.size
                SheetBarButton(
                    if (allSelected) stringResource(R.string.deselect_all) else stringResource(R.string.select_all),
                    enabled = conversations.isNotEmpty(),
                    onClick = {
                        selected.clear()
                        if (!allSelected) selected.addAll(conversations.map { it.contact.id })
                    },
                )
            },
        )
        if (conversations.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.no_chats_to_re_sync), color = colors.textSecondary, fontSize = 17.sp)
            }
        } else LazyColumn(modifier = Modifier.weight(1f)) {
            items(conversations, key = { it.contact.id }) { convo ->
                val isSelected = convo.contact.id in selected
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            if (isSelected) selected.remove(convo.contact.id) else selected.add(convo.contact.id)
                        }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // No KNS picture: K reads no .kas profiles (iOS 518fdc8c ResyncChatPickerView).
                    ContactAvatar(
                        imageUrl = null,
                        backupPhotoBase64 = convo.contact.backupPhotoBase64,
                        fallbackText = convo.contact.avatarFallbackText,
                        size = 48.dp,
                        address = convo.contact.id
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = convo.contact.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = KaspaAddress.shortDisplay(convo.contact.id),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalAppColors.current.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Checkbox(
                        checked = isSelected,
                        onCheckedChange = { checked ->
                            if (checked) {
                                if (!isSelected) selected.add(convo.contact.id)
                            } else {
                                selected.remove(convo.contact.id)
                            }
                        },
                        colors = CheckboxDefaults.colors(checkedColor = KaspaTeal)
                    )
                }
            }
        }
        Button(
            onClick = { onStart(selected.toList()) },
            enabled = selected.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(
                containerColor = KaspaTeal,
                disabledContainerColor = colors.surfaceVariant
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .navigationBarsPadding()
        ) {
            Text(
                if (selected.size == 1) stringResource(R.string.resync_one_chat) else stringResource(R.string.resync_n_chats, selected.size),
                color = Color.White,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
fun SettingsSection(title: String?, headerAction: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    // iOS 26's inset-grouped Form section: the header in title case, 17pt semibold in the
    // secondary label colour (no longer iOS's old small uppercase), over a card with 26pt corners.
    Column {
        if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalAppColors.current.textSecondary,
                    modifier = Modifier.weight(1f).padding(start = 16.dp, bottom = 8.dp)
                )
                headerAction?.invoke()
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(LocalAppColors.current.surface)
        ) {
            content()
        }
    }
}

/** iOS Form spacing, measured on the iPhone: 28 from a card to the next section's header, 15
 *  from a footer to it. */
val IosFormSectionGap = 28.dp
val IosFormFooterGap = 15.dp

/**
 * One section of an iOS Form page: [SettingsSection] (header, card), the [footer] under the card
 * rather than in it, and the gap to the next section ([IosFormSectionGap], or [IosFormFooterGap]
 * after a footer). Lay these out in a plain Column (no spacedBy) - see [SettingsFormPage].
 */
@Composable
fun SettingsFormSection(
    title: String?,
    footer: String? = null,
    /** A footer that reports an outcome (iOS colours an error red, a success green). */
    footerColor: Color = Color.Unspecified,
    /** The page's first section: without a header, iOS still starts its card where a first
     *  header's card would sit. */
    first: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        // A section without a header keeps part of a header's room above its card on the
        // iPhone: 32 from the footer above it, against 23 here (measured) - and the whole of it
        // when it opens the page.
        if (title == null) Spacer(Modifier.height(if (first) 24.dp else 9.dp))
        SettingsSection(title = title, content = content)
        if (footer != null) {
            SettingsFormFooter(footer, color = footerColor)
            Spacer(Modifier.height(IosFormFooterGap))
        } else {
            Spacer(Modifier.height(IosFormSectionGap))
        }
    }
}

/** An iOS section footer under its card: 13pt secondary, 16 in, 7 below the card. */
@Composable
fun SettingsFormFooter(text: String, color: Color = Color.Unspecified) {
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = if (color != Color.Unspecified) color else LocalAppColors.current.textSecondary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp)
    )
}

/**
 * A pushed settings page's bar, iOS's inline navigation bar: the back chevron on a glass disc at
 * the left, [title] centred in headline (17 semibold), and the page's own [trailing] items.
 * No connection dot and no balance - those are the Settings hub's alone.
 */
@Composable
fun SettingsSubpageBar(
    title: String,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
    /** False at the root of a sheet, which iOS gives no back chevron (Kaspa Hub's settings from its page, 63daa3ed). */
    showBack: Boolean = true,
) {
    SheetNavBar(
        title = title,
        // Inside the Settings sheet the status bar is already consumed; on a full-screen page
        // (the accounts screen's App Settings) this keeps the bar below it.
        modifier = Modifier.background(LocalAppColors.current.background).statusBarsPadding(),
        leading = { if (showBack) SheetBarBackButton(onClick = onBack) },
        trailing = trailing,
    )
}

/**
 * A pushed settings page laid out as iOS's inset-grouped Form: [SettingsSubpageBar], then a
 * scrolling column of [SettingsFormSection]s 16 in from the edges, the first header 4 under the bar.
 */
@Composable
fun SettingsFormPage(
    title: String,
    onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
    showBack: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = { SettingsSubpageBar(title = title, onBack = onBack, trailing = trailing, showBack = showBack) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(Modifier.height(4.dp))
            content()
            // Inside the Settings tab the page ends clear of the dock (0 on App Settings).
            Spacer(Modifier.height(24.dp + LocalDockInset.current))
        }
    }
}

/**
 * iOS's inline Picker row (`.pickerStyle(.menu)` in a Form): [label] at the left, the selected
 * option in the accent colour with the menu's up/down chevrons at the right. A tap opens a small
 * menu of [options], a checkmark on the selected one.
 */
@Composable
fun <T> SettingsPickerItem(
    label: String,
    options: List<T>,
    selected: T,
    optionLabel: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { expanded = true }
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = LocalAppColors.current.textPrimary,
            fontSize = 17.sp,
            maxLines = 1,
        )
        Spacer(Modifier.width(12.dp))
        Spacer(Modifier.weight(1f))
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    optionLabel(selected),
                    color = KaspaTeal,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Spacer(Modifier.width(4.dp))
                Icon(Icons.Default.UnfoldMore, null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(optionLabel(option)) },
                        leadingIcon = {
                            if (option == selected) {
                                Icon(Icons.Default.Check, null, modifier = Modifier.size(20.dp))
                            } else {
                                Spacer(Modifier.size(20.dp))
                            }
                        },
                        onClick = {
                            expanded = false
                            if (option != selected) onSelect(option)
                        }
                    )
                }
            }
        }
    }
}

/**
 * iOS's `AppWideCustomizationPickers`: Theme, Language and Currency as menu Pickers, shared by
 * Settings > Appearance and the accounts screen's App Settings (one source of truth).
 */
@Composable
fun AppWideCustomizationPickers(walletViewModel: WalletViewModel) {
    val currencyCode by walletViewModel.currency.collectAsState()
    val appearance by walletViewModel.appearance.collectAsState()
    var language by remember { mutableStateOf(currentAppLanguage()) }

    // System, Light or Dark (iOS 63daa3ed, owner 2026-12-10: back after K was dark only from 2026-12-03)
    SettingsPickerItem(
        label = stringResource(R.string.theme63_theme),
        options = com.kachat.app.models.AppAppearance.entries,
        selected = appearance,
        optionLabel = {
            when (it) {
                com.kachat.app.models.AppAppearance.SYSTEM -> stringResource(R.string.appearance_system)
                com.kachat.app.models.AppAppearance.LIGHT -> stringResource(R.string.theme63_light)
                com.kachat.app.models.AppAppearance.DARK -> stringResource(R.string.theme63_dark)
            }
        },
        onSelect = { walletViewModel.setAppearance(it) },
    )
    SettingsDivider()
    SettingsPickerItem(
        label = stringResource(R.string.language),
        options = AppLanguage.entries,
        selected = language,
        optionLabel = { if (it == AppLanguage.SYSTEM) stringResource(R.string.appearance_system) else it.displayName },
        onSelect = {
            language = it
            applyAppLanguage(it)
        },
    )
    SettingsDivider()
    SettingsPickerItem(
        label = stringResource(R.string.currency),
        options = AppCurrency.entries,
        selected = AppCurrency.fromCode(currencyCode),
        optionLabel = { it.displayName },
        onSelect = { walletViewModel.setCurrency(it.code) },
    )
}

/**
 * SF Symbols' chevron.right as iOS draws it at a small text size: a thin open chevron of the
 * given glyph [height] (caption ~11, footnote ~12), in secondary grey.
 */
@Composable
private fun ProfileChevron(height: Dp, stroke: Dp) {
    val color = LocalAppColors.current.textSecondary
    // chevron.right flips in right-to-left languages, as the SF Symbol does.
    androidx.compose.foundation.Canvas(modifier = Modifier.size(width = height * 0.55f, height = height).mirrorInRtl()) {
        val inset = stroke.toPx() / 2f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(inset, inset)
            lineTo(size.width - inset, size.height / 2f)
            lineTo(inset, size.height - inset)
        }
        drawPath(
            path,
            color = color,
            style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        )
    }
}

/**
 * One row of Settings > Help & About's About section (iOS `AboutSection`): the body label, then the value in
 * secondary grey or, for a row with no value, the caption-semibold chevron. Padded 16 all round.
 */
@Composable
private fun AccountAboutRow(
    label: String,
    value: String?,
    valueColor: Color = LocalAppColors.current.textSecondary,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = LocalAppColors.current.textPrimary, fontSize = 17.sp, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        if (value != null) {
            Text(value, color = valueColor, fontSize = 17.sp, maxLines = 1)
        } else {
            ProfileChevron(height = 11.dp, stroke = 2.dp)
        }
    }
}

/** iOS `Divider().padding(.leading, 16)`: a hairline from the row text to the card's right edge. */
@Composable
private fun AccountAboutDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        color = LocalAppColors.current.divider,
        thickness = 0.5.dp,
    )
}

@Composable
fun SettingsSwitchItem(label: String, checked: Boolean, icon: ImageVector? = null, onCheckedChange: (Boolean) -> Unit = {}) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        if (icon != null) {
            Icon(imageVector = icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
            Spacer(modifier = Modifier.width(16.dp))
        }
        Text(
            text = label,
            color = LocalAppColors.current.textPrimary,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f).padding(end = 12.dp)
        )
        com.kachat.app.ui.theme.IosSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
fun SettingsNavigationItem(
    label: String,
    icon: ImageVector?,
    value: String = "",
    showIcon: Boolean = true,
    /** iOS tints a row's symbol with the accent; a Label given `.primary` draws it white. */
    iconTint: Color = KaspaTeal,
    /** iOS writes a link row's trailing value in `.caption` (12): pass 12.sp for that. */
    valueFontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    valueColor: Color = LocalAppColors.current.textSecondary,
    /** Drawn over the symbol, in its 24 column (the connection dot). */
    iconOverlay: (@Composable BoxScope.() -> Unit)? = null,
    /** What the row shows by color alone, in words for a screen reader (iOS `accessibilityValue`). */
    spokenValue: String? = null,
    onClick: () -> Unit = {},
) {
    // iOS 26 list row: 52pt tall, a 24pt symbol in its own column, the label lined up with the
    // separator that starts under it (see SettingsDivider(inset)).
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .then(if (spokenValue != null) Modifier.semantics { stateDescription = spokenValue } else Modifier)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showIcon && icon != null) {
            Box {
                SettingsRowIcon(icon, iconTint)
                iconOverlay?.invoke(this)
            }
            Spacer(modifier = Modifier.width(16.dp))
        }
        Text(text = label, color = LocalAppColors.current.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) {
            Text(text = value, color = valueColor, style = MaterialTheme.typography.bodyMedium, fontSize = valueFontSize, modifier = Modifier.padding(horizontal = 8.dp))
        }
        IosDisclosureChevron()
    }
}

/**
 * Settings' Connection Status row, with the connection dot on its icon, as on Profile's gear (iOS 3c319357, owner 2027-01-01;
 * the dot alone at the top before). Its own composable, so a change of connection redraws only it.
 */
@Composable
private fun ConnectionStatusNavigationRow(viewModel: ConnectionViewModel, onClick: () -> Unit) {
    val dotColorHex by viewModel.dotColorHex.collectAsState()
    val status by viewModel.status.collectAsState()
    val activeNodes by viewModel.activeNodes.collectAsState()
    val ring = LocalAppColors.current.surface
    SettingsNavigationItem(
        stringResource(R.string.connection_status),
        com.kachat.app.ui.theme.IosSymbols.AntennaRadiowaves,
        iconOverlay = {
            // 10 across with a 1.5 line along its edge in the card's color, 4 out from the symbol's own corner (it is
            // 20 tall in the 24 column)
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 4.75.dp, y = (-2.75).dp)
                    .size(11.5.dp)
                    .background(ring, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(8.5.dp).background(Color(dotColorHex), CircleShape))
            }
        },
        // Said in words, not only by its color (iOS audit 2026-12-10-3 L11).
        spokenValue = stringResource(com.kachat.app.viewmodels.connectionStatusWordRes(status, hasNode = activeNodes.isNotEmpty())),
        onClick = onClick,
    )
}

/** A settings row's symbol: its column is 24 wide, and the wide ones reach past it as iOS's do. */
@Composable
private fun SettingsRowIcon(icon: ImageVector, tint: Color) {
    val symbols = com.kachat.app.ui.theme.IosSymbols
    val size = when (icon) {
        symbols.Person2, symbols.Eye, symbols.BubbleLeftAndBubbleRight, symbols.Gearshape2 -> 30.dp
        symbols.Key, symbols.LockShield, symbols.PersonCropCircleBadgeQuestionmark, symbols.PhotoStack, symbols.Stethoscope -> 28.dp
        else -> 24.dp
    }
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.requiredSize(size))
    }
}

/** iOS's disclosure chevron at the end of a navigation row. */
@Composable
fun IosDisclosureChevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = LocalAppColors.current.textTertiary,
        modifier = Modifier.size(24.dp)
    )
}

/** Where a row's text starts when it has a leading symbol: 16 + 24 + 16. Separators inset to it. */
val IosRowTextInset = 56.dp

@Composable
fun SettingsActionItem(
    label: String,
    icon: ImageVector,
    color: Color,
    /** Defaults to [color]; set it when the label should read differently from the icon. */
    labelColor: Color = color,
    onClick: () -> Unit = {}
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SettingsRowIcon(icon, color)
        Spacer(modifier = Modifier.width(16.dp))
        Text(text = label, color = labelColor, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

@Composable
fun SettingsDivider(inset: androidx.compose.ui.unit.Dp = 16.dp) {
    // iOS separators start where the row's text starts and stop short of the right edge.
    HorizontalDivider(modifier = Modifier.padding(start = inset, end = 16.dp), color = LocalAppColors.current.divider, thickness = 0.5.dp)
}

/**
 * Settings > Advanced (iOS a512e744 `AdvancedSettingsPage`): Connection Settings, Kaspa Explorer and
 * Diagnostics, then the Testnet switch - with the restart note while the running network differs,
 * and no footer - in its own section. Shared by the in-account Settings page and the accounts
 * screen's App Settings.
 */
@Composable
fun AdvancedSettingsSections(
    explorerName: String,
    onOpenConnectionSettings: () -> Unit,
    onOpenExplorer: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    connectionViewModel: com.kachat.app.viewmodels.ConnectionViewModel = hiltViewModel(),
) {
    val selected by com.kachat.app.util.KaspaNetwork.selected.collectAsState()
    val isTestnet = selected == com.kachat.app.util.KaspaNetwork.Type.TESTNET
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val colors = LocalAppColors.current
    SettingsFormSection(title = null, first = true) {
        SettingsNavigationItem(stringResource(R.string.connection_settings), Icons.Default.Language, onClick = onOpenConnectionSettings)
        SettingsDivider(inset = IosRowTextInset)
        // the explorer's name in iOS's caption
        SettingsNavigationItem(
            stringResource(R.string.kaspa_explorer),
            Icons.Outlined.Explore, // iOS "safari": the compass as an outline
            explorerName,
            valueFontSize = 12.sp,
            onClick = onOpenExplorer,
        )
        SettingsDivider(inset = IosRowTextInset)
        SettingsNavigationItem(stringResource(R.string.diagnostics), com.kachat.app.ui.theme.IosSymbols.Stethoscope, onClick = onOpenDiagnostics) // iOS "stethoscope"
    }
    SettingsFormSection(title = null) {
        // Mainnet <-> testnet (no footer). The choice applies at the next launch, all at once (iOS
        // e6f664f): until then the running app stays on its network. Each network keeps its own
        // connection settings, so Connection Settings above shows the chosen network's values - the
        // ones the app uses after the restart.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(com.kachat.app.ui.theme.IosSymbols.TestTube2, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Text(
                stringResource(R.string.testnet),
                color = colors.textPrimary,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.weight(1f)
            )
            com.kachat.app.ui.theme.IosSwitch(
                checked = isTestnet,
                onCheckedChange = { on ->
                    connectionViewModel.switchNetwork(if (on) com.kachat.app.util.KaspaNetwork.Type.TESTNET else com.kachat.app.util.KaspaNetwork.Type.MAINNET)
                    haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                },
                onColor = colors.warning,
            )
        }
        if (selected != com.kachat.app.util.KaspaNetwork.launch) {
            SettingsDivider(inset = IosRowTextInset)
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Refresh, contentDescription = null, tint = colors.warning, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(16.dp))
                Text(
                    stringResource(if (isTestnet) R.string.testnet_restart_to_testnet else R.string.testnet_restart_to_mainnet),
                    color = colors.textPrimary,
                    fontSize = 15.sp
                )
            }
        }
    }
}

@Composable
fun SettingsFooter(text: String) {
    // iOS section footer: 13pt secondary label.
    Text(
        text = text,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        color = LocalAppColors.current.textSecondary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
    )
}

/**
 * The Security section's rows: the three biometric toggles. They are app-wide, so the same items
 * render both on the in-account Settings > Account page and in the accounts screen's App
 * Settings sheet (see AppSettingsScreen.kt), one source of truth. Caller supplies the enclosing
 * [SettingsSection].
 */
@Composable
fun SecuritySettingsItems(walletViewModel: WalletViewModel) {
    val biometricSeedPhraseEnabled by walletViewModel.biometricSeedPhraseEnabled.collectAsState()
    val biometricAccountLoginEnabled by walletViewModel.biometricAccountLoginEnabled.collectAsState()
    val biometricSpendingKeyEnabled by walletViewModel.biometricSpendingKeyEnabled.collectAsState()
    val securityContext = LocalContext.current
    // A biometric lock that can be switched off without passing the lock is not a lock - anyone
    // holding an unlocked phone could have turned all three off and then read the seed phrase.
    // So the switch itself is gated, in BOTH directions: turning one on is a claim about who is
    // holding the device too. The setting is only written after auth succeeds, so a cancelled
    // prompt leaves the switch exactly where it was rather than flipping and flipping back.
    fun gated(reason: String, apply: (Boolean) -> Unit): (Boolean) -> Unit = { enabled ->
        securityContext.authenticateWithDeviceCredential(
            title = reason,
            onSuccess = { apply(enabled) },
        )
    }
    SettingsSwitchItem(
        stringResource(R.string.biometrics_for_seed_phrase),
        biometricSeedPhraseEnabled,
        onCheckedChange = gated(stringResource(R.string.unlock_change_seed_phrase_lock)) {
            walletViewModel.setBiometricSeedPhraseEnabled(it)
        },
    )
    SettingsDivider()
    SettingsSwitchItem(
        stringResource(R.string.biometrics_for_account_login),
        biometricAccountLoginEnabled,
        onCheckedChange = gated(stringResource(R.string.unlock_change_account_login_lock)) {
            walletViewModel.setBiometricAccountLoginEnabled(it)
        },
    )
    SettingsDivider()
    SettingsSwitchItem(
        stringResource(R.string.biometrics_for_address_private_keys),
        biometricSpendingKeyEnabled,
        onCheckedChange = gated(stringResource(R.string.unlock_change_private_key_lock)) {
            walletViewModel.setBiometricSpendingKeyEnabled(it)
        },
    )
}

/**
 * Settings > Advanced > Diagnostics as iOS's DiagnosticsSettingsPage: the export button (its explanation in
 * the row, under the title) in a "Diagnostics" section, then Verbose API Logging in a section of
 * its own with its footer. The export gathers app/device/settings/node-pool info and is
 * account-tolerant (see DiagnosticsExportService's no-active-account fallbacks), so the same
 * sections render in the in-account Settings and in the accounts screen's App Settings.
 */
@Composable
fun DiagnosticsSettingsSections(
    chatViewModel: ChatViewModel = hiltViewModel(),
    connectionViewModel: ConnectionViewModel = hiltViewModel(),
) {
    val diagnosticsExportState by chatViewModel.diagnosticsExportState.collectAsState()
    val verboseApiLogging by connectionViewModel.verboseApiLogging.collectAsState()
    val context = LocalContext.current
    val diagnosticsExportInFlight = diagnosticsExportState.status == ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS
    // iOS reports a failed export as a toast; only a run started here is reported.
    var exportArmed by remember { mutableStateOf(false) }
    LaunchedEffect(diagnosticsExportState.status) {
        when (diagnosticsExportState.status) {
            ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS -> exportArmed = true
            ChatViewModel.ChatHistoryOpStatus.FAILED -> if (exportArmed) {
                exportArmed = false
                IosToasts.error(diagnosticsExportState.message ?: context.getString(R.string.failed_to_export_diagnostics))
            }
            else -> exportArmed = false
        }
    }

    SettingsFormSection(title = stringResource(R.string.diagnostics)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !diagnosticsExportInFlight) {
                    chatViewModel.exportDiagnostics { uri ->
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, context.getString(R.string.export_diagnostics_archive)))
                    }
                }
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // iOS: ladybug.fill in title3 and the title in body medium, both accent, 10 apart,
            // the spinner at the end while it runs.
            val tint = if (diagnosticsExportInFlight) KaspaTeal.copy(alpha = 0.5f) else KaspaTeal
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.BugReport, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.export_diagnostics_archive),
                    color = tint,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
                if (diagnosticsExportInFlight) com.kachat.app.ui.theme.IosActivityIndicator(Modifier.size(20.dp))
            }
        }
    }
    // Moved here from Connection Settings, as on iOS: it is a troubleshooting switch.
    SettingsFormSection(title = null) {
        SettingsSwitchItem(stringResource(R.string.verbose_api_logging), verboseApiLogging) {
            connectionViewModel.setVerboseApiLogging(it)
        }
    }
}

/**
 * Kaspa-logo total-balance row — Android port of iOS's BalanceToolbarLabel
 * (SettingsView.swift): 15dp Kaspa logo + the exact plain KAS balance (iOS 5d9bb760 L31) in bold with
 * tabular figures and secondary color, so the header balance reads identically
 * on every main page (Chats/Settings via TopStatusBar; Broadcasts, Cold Storage,
 * Swap, Portfolio and KaPosts via BalanceTopBarLabel below).
 */
@Composable
fun BalanceLabelRow(
    balance: String,
    modifier: Modifier = Modifier,
    /** Chats, Profile and Settings: a tap copies the exact figure (iOS's balance toolbar label,
     *  "Balance copied to clipboard."). */
    copyOnTap: Boolean = false,
    /** Wallet's eye, for a wallet-only account's total (iOS 5.6 `FundOrBalance(isMasked:)`). */
    isMasked: Boolean = false,
) {
    // At exactly 0 KAS, Tap To Fund Your Chatting Address in its place (iOS 09c9e601
    // `FundOrBalance`, kept while its Buy flow is open: audit 2026-11-28 H1).
    // A tap copies the Chatting Address on every screen (FundOrBalance, iOS c0c4ee64), no longer the figure.
    FundOrBalance(isMasked = isMasked) { BalanceLabelRowContent(balance, modifier, copyOnTap = false) }
}

@Composable
private fun BalanceLabelRowContent(balance: String, modifier: Modifier, copyOnTap: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val balanceClipboard = LocalClipboardManager.current
    val balanceHaptic = com.kachat.app.util.rememberHaptics()
    Row(
        modifier = modifier.then(
            if (copyOnTap) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // Nothing to copy while the balance is unknown ("--", iOS 83806b3d).
                if (balance.startsWith("--")) return@clickable
                balanceClipboard.setText(AnnotatedString(balance.substringBefore(' ')))
                balanceHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                IosToasts.show(context.getString(R.string.balance_copied_to_clipboard))
            } else Modifier
        ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(
            painterResource(R.drawable.ic_kaspa_logo),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = balance,
            color = LocalAppColors.current.textSecondary,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                fontFeatureSettings = "tnum"
            )
        )
    }
}

/**
 * Self-contained variant for screens that don't already collect the wallet balance:
 * observes WalletViewModel.fullBalance and refreshes it once on appearance (matches
 * the iOS label's `.task { refreshBalance() }`).
 */
@Composable
fun BalanceTopBarLabel(
    modifier: Modifier = Modifier,
    walletViewModel: WalletViewModel = hiltViewModel()
) {
    val balance by walletViewModel.fullBalance.collectAsState()
    LaunchedEffect(Unit) { walletViewModel.refreshBalance() }
    // Listening keeps the balances watched while one is on screen, with Address Activity notifications off too (iOS watches always)
    LaunchedEffect(Unit) { walletViewModel.ownAddressUtxoActivity.collect { } }
    BalanceLabelRow(balance, modifier)
}

@Composable
fun TopStatusBar(
    balance: String,
    onStatusClick: () -> Unit,
    onAddClick: () -> Unit = {},
    dotColorHex: Long = 0xFF4CD964,
    // Chats has this moved to a floating action button instead (see ChatsScreen.kt), and
    // Profile/Settings have no "add chat" action of their own - every current caller passes
    // false explicitly, so this default only matters for a future screen that doesn't.
    showAddButton: Boolean = true,
    showEditButton: Boolean = false,
    isEditing: Boolean = false,
    onEditClick: () -> Unit = {},
    selectAllLabel: String? = null,
    onSelectAllClick: () -> Unit = {},
    // Rendered at the trailing end when there is no Add button - a slot rather than a fixed
    // button so a page can decide what belongs there (Profile puts its notification bell here).
    trailingContent: (@Composable () -> Unit)? = null,
    // The leading toolbar item, on its own glass (Chats puts its Public Chats gear here).
    leadingContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    // iOS's toolbar: the balance as the principal item (placed as UIKit places one - see
    // IosToolbarRow), and the trailing items (Select All, the page's own button, Select/Cancel)
    // together on one piece of glass. No connection dot (iOS 518fdc8c: only on Settings'
    // Connection Status row and on Profile's gear); [onStatusClick] and [dotColorHex] are unused.
    IosToolbarRow(
        modifier = modifier.fillMaxWidth().height(52.dp),
        leading = { leadingContent?.invoke() },
        principal = { BalanceLabelRow(balance, copyOnTap = true) },
        trailing = { TopStatusBarTrailing(showAddButton, showEditButton, isEditing, onEditClick, selectAllLabel, onSelectAllClick, onAddClick, trailingContent) },
    )
}

@Composable
private fun TopStatusBarTrailing(
    showAddButton: Boolean,
    showEditButton: Boolean,
    isEditing: Boolean,
    onEditClick: () -> Unit,
    selectAllLabel: String?,
    onSelectAllClick: () -> Unit,
    onAddClick: () -> Unit,
    trailingContent: (@Composable () -> Unit)?,
) {
    run {
        ToolbarGlassGroup {
            if (isEditing && selectAllLabel != null) {
                ToolbarTextButton(selectAllLabel, onSelectAllClick)
            }
            if (!isEditing) {
                if (showAddButton) {
                    ToolbarIconButton(Icons.Default.PersonAddAlt1, stringResource(R.string.add_contact), onAddClick, iconSize = 20.dp)
                } else if (trailingContent != null) {
                    trailingContent()
                }
            }
            if (showEditButton) {
                // Text toggle instead of a pen icon, matching iOS's "Select"/"Cancel" toolbar
                // button (ChatListView.swift) rather than a Material edit-pencil affordance.
                ToolbarTextButton(if (isEditing) stringResource(R.string.cancel) else stringResource(R.string.message_action_select), onEditClick)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionStatusScreen(
    onBack: () -> Unit,
    /** The way into Connection Settings, the last of the Actions (iOS d1844582). */
    onOpenConnectionSettings: () -> Unit = {},
    viewModel: ConnectionViewModel = hiltViewModel(),
) {
    val network by viewModel.network.collectAsState()
    // The indexer this launch is connected to (a Testnet switch waits for the next launch).
    val indexerUrl by viewModel.runningIndexerUrl.collectAsState()
    val pushIndexerUrl by viewModel.runningPushIndexerUrl.collectAsState()

    val activeNodes by viewModel.activeNodes.collectAsState()
    val allNodes by viewModel.allNodes.collectAsState()
    // Pool sections only make sense when the POOL is choosing the node. Pinned to a specific
    // node (the shipped default or the user's own), there is no pool at work - discovery is
    // off and the app only ever talks to that one address - so pool status, pool actions, and
    // the node lists would just show a pool of one. Null (not yet loaded) hides them too, so
    // a pinned user never sees them flash on screen entry.
    val nodeSelectionIsAutomatic by viewModel.nodeSelectionIsAutomatic.collectAsState()
    val showPoolSections = nodeSelectionIsAutomatic == true
    // iOS's All Nodes: every known node, the active ones too, best state first, then by latency
    // (the order allNodes already has within a state).
    val sortedNodes = remember(allNodes) {
        allNodes.sortedByDescending { listOf("Quarantined", "Suspect", "Candidate", "Active").indexOf(it.status) }
    }
    val status by viewModel.status.collectAsState()
    // The 1 s "ago" clock and the 2 s indexer read stop with K out of front (audit 2026-11-29 B5)
    val dotColorHex by viewModel.dotColorHex.collectAsStateWhileStarted()
    val lastSyncAt by viewModel.lastSyncAt.collectAsStateWhileStarted()
    val nodeConnectionsBlocked by viewModel.nodeConnectionsBlocked.collectAsState()
    val scrollState = rememberScrollState()
    val isRefreshingPool by viewModel.isRefreshingPool.collectAsState()
    val isReconnecting by viewModel.isReconnecting.collectAsState()
    val poolActionsEnabled = !isRefreshingPool && !isReconnecting
    var showClearPoolConfirm by remember { mutableStateOf(false) }
    val connectionClipboard = LocalClipboardManager.current
    val connectionHaptic = com.kachat.app.util.rememberHaptics()
    val connectionContext = LocalContext.current
    // iOS: tapping an active node copies its host:port.
    val copyNodeEndpoint: (NodeInfo) -> Unit = { node ->
        connectionClipboard.setText(AnnotatedString(node.ip))
        connectionHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
        IosToasts.show(connectionContext.getString(R.string.node_endpoint_copied))
    }

    // status is derived from the exact same latency threshold as dotColorHex, so
    // the text here can never contradict the dot's color: green only says
    // Connected/Healthy, orange only says Degraded, red only says Disconnected/Unhealthy.
    val statusColor = Color(dotColorHex)
    val statusText = when (status) {
        ConnStatus.CONNECTED -> stringResource(R.string.connected)
        ConnStatus.DEGRADED -> stringResource(R.string.degraded)
        ConnStatus.DISCONNECTED -> stringResource(R.string.disconnected)
    }
    val poolHealthText = when (status) {
        ConnStatus.CONNECTED -> stringResource(R.string.s57_healthy)
        ConnStatus.DEGRADED -> stringResource(R.string.degraded)
        ConnStatus.DISCONNECTED -> stringResource(R.string.s57_critical)
    }
    // "Verified" = currently reachable at all (Active or Suspect), a broader real count
    // than "Active" (Active additionally requires being in-sync and not recently failing).
    // Excludes nodes that haven't been probed even once yet (latency == "—") — those also
    // report as "Suspect" (see NodeRegistry.statusOf's lastProbe == null branch), but counting
    // them as "Verified" is misleading: right after a fresh launch/DNS-seed resolution this made
    // the whole pool look "Verified" before a single probe had actually completed.
    val verifiedCount = remember(allNodes) { allNodes.count { (it.status == "Active" || it.status == "Suspect") && it.latency != "—" } }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showClearPoolConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.clear_connection_pool_confirm_title),
            stringResource(R.string.clear_connection_pool_confirm_message),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.clear), Icons.Outlined.Delete, isDestructive = true) {
                viewModel.clearPool()
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close) {},
        ),
        onDone = { showClearPoolConfirm = false },
    )

    val primaryHost = activeNodes.firstOrNull()?.ip?.let { ip ->
        com.kachat.app.services.grpc.parseNodeAddress(ip)?.host ?: ip.substringAfter("://")
    }
    // iOS writes "138 ms" and colours it by speed: green under 100, the primary colour under
    // 200, orange under 500, red above.
    val latencyMs = activeNodes.firstOrNull()?.latency?.removeSuffix("ms")?.trim()?.toIntOrNull()
    val latencyColor = when {
        latencyMs == null -> LocalAppColors.current.textSecondary
        latencyMs < 100 -> LocalAppColors.current.success
        latencyMs < 200 -> LocalAppColors.current.textPrimary
        latencyMs < 500 -> LocalAppColors.current.warning
        else -> LocalAppColors.current.danger
    }
    // iOS shows the indexer's host alone (URLComponents.host): no scheme, port or path.
    val indexerHost = indexerUrl.substringAfter("://").substringBefore("/").substringBefore(":")
    val pushHost = pushIndexerUrl.substringAfter("://").substringBefore("/").substringBefore(":")

    // A page in Settings like its other rows (iOS 3c319357, owner 2027-01-01; a sheet with Done before).
    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = { SettingsSubpageBar(title = stringResource(R.string.connection_status), onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState)
                // as SettingsFormPage: the first header 4 under the bar, the end clear of the dock
                .padding(top = 4.dp, bottom = 24.dp + LocalDockInset.current),
            verticalArrangement = Arrangement.spacedBy(22.dp)
        ) {
            SettingsSection(title = stringResource(R.string.connection_status)) {
                ConnectionStatusRow(stringResource(R.string.node_status), statusText, dot = statusColor)
                // The message indexer below it (iOS 8cb4c88e, owner 2026-11-24): Connected,
                // Degraded or Disconnected, "Checking…" until the first read.
                SettingsDivider()
                val indexerState by viewModel.indexerState.collectAsStateWhileStarted()
                ConnectionStatusRow(
                    stringResource(R.string.indexer_status),
                    when (indexerState) {
                        com.kachat.app.services.IndexerHealth.ConnectionState.CONNECTED -> stringResource(R.string.connected)
                        com.kachat.app.services.IndexerHealth.ConnectionState.DEGRADED -> stringResource(R.string.degraded)
                        com.kachat.app.services.IndexerHealth.ConnectionState.DISCONNECTED -> stringResource(R.string.disconnected)
                        com.kachat.app.services.IndexerHealth.ConnectionState.NOT_SET -> stringResource(R.string.connection_not_set)
                        null -> stringResource(R.string.indexer_status_checking)
                    },
                    dot = when (indexerState) {
                        com.kachat.app.services.IndexerHealth.ConnectionState.CONNECTED -> Color(com.kachat.app.viewmodels.dotColorHexFor(ConnStatus.CONNECTED))
                        com.kachat.app.services.IndexerHealth.ConnectionState.DEGRADED -> Color(com.kachat.app.viewmodels.dotColorHexFor(ConnStatus.DEGRADED))
                        com.kachat.app.services.IndexerHealth.ConnectionState.DISCONNECTED -> Color(com.kachat.app.viewmodels.dotColorHexFor(ConnStatus.DISCONNECTED))
                        com.kachat.app.services.IndexerHealth.ConnectionState.NOT_SET, null -> Color(0xFF8E8E93)
                    },
                )
                // iOS leaves the latency row out until there is one.
                if (latencyMs != null) {
                    SettingsDivider()
                    ConnectionStatusRow(stringResource(R.string.latency), "$latencyMs ms", valueColor = latencyColor)
                }
                SettingsDivider()
                // gRPC, or wss / ws for a wRPC node (iOS 961fc05a `activeProtocol`): the node
                // requests go to now.
                val connectionPrimary by viewModel.primaryAddress.collectAsState()
                val usingPublicFallback by viewModel.usingPublicFallback.collectAsState()
                val protocolNode = (connectionPrimary ?: activeNodes.firstOrNull()?.ip)?.let { com.kachat.app.services.grpc.parseNodeAddress(it) }
                ConnectionStatusRow(
                    stringResource(R.string.protocol),
                    when {
                        protocolNode?.webSocket == true && protocolNode.secure -> stringResource(R.string.nodes_wss_secure)
                        protocolNode?.webSocket == true -> stringResource(R.string.nodes_ws_plaintext)
                        protocolNode?.secure == true -> stringResource(R.string.grpc_secure)
                        else -> stringResource(R.string.grpc_plaintext)
                    }
                )
                // A pinned node this build can't use is said, not ignored; and push registration's state
                // (iOS 1c54aa68, audit 2026-12-10-5 M13, L6).
                ConnectionStatusPinAndPushRows(viewModel)
                // gRPC unreachable: public wss nodes stand in (NodePoolManager's public fallback).
                if (usingPublicFallback) {
                    Text(
                        stringResource(R.string.nodes_public_fallback_note),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    )
                }
                // Honest all-blocked explanation: only shown once the pool has concluded that
                // NO node answers at all on this network (see NodePoolManager's
                // nodeConnectionsBlocked doc) - a plain red "Disconnected" with no reason
                // otherwise reads as an app bug on firewalled/captive networks. Laid out as
                // iOS's "Node Network: Blocked" row with its caption under it.
                if (nodeConnectionsBlocked && status == ConnStatus.DISCONNECTED) {
                    SettingsDivider()
                    ConnectionStatusRow(stringResource(R.string.node_network), stringResource(R.string.blocked), valueColor = LocalAppColors.current.warning)
                    Text(
                        stringResource(R.string.node_connections_appear_blocked_on_this_network),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
                    )
                }
                // iOS leaves the node row out until there is one.
                if (primaryHost != null) {
                    SettingsDivider()
                    ConnectionStatusRow(stringResource(R.string.connected_node), primaryHost, monospaced = true)
                }
                SettingsDivider()
                ConnectionStatusRow(stringResource(R.string.indexer), indexerHost, monospaced = true)
                // Only when it isn't the indexer, as on iOS.
                if (pushIndexerUrl != indexerUrl) {
                    SettingsDivider()
                    ConnectionStatusRow(stringResource(R.string.push_register), pushHost, monospaced = true)
                }
                SettingsDivider()
                ConnectionStatusRow(stringResource(R.string.last_sync), lastSyncAt)
            }

            if (showPoolSections) {
                SettingsSection(title = stringResource(R.string.pool_status)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        PoolStatItem(stringResource(R.string.active), activeNodes.size.toString(), LocalAppColors.current.success)
                        PoolStatItem(stringResource(R.string.verified), verifiedCount.toString(), Color(0xFF2196F3))
                        PoolStatItem(stringResource(R.string.total), allNodes.size.toString(), LocalAppColors.current.textSecondary)
                    }
                    SettingsDivider()
                    Row(modifier = Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.pool_health), color = LocalAppColors.current.textPrimary)
                        Text(poolHealthText, color = statusColor)
                    }
                }
            }

            // iOS's Actions section: plain text buttons, a spinner in the row while it runs, no
            // toast; Clear asks first. The primary node's host is the section's footer.
            Column {
                SettingsSection(title = stringResource(R.string.actions)) {
                    // Refresh/Clear operate on pool discovery, which is off while pinned to a
                    // specific node - only Reconnect still means something there.
                    if (showPoolSections) {
                        ConnectionActionRow(
                            stringResource(R.string.refresh_pool),
                            color = KaspaTeal,
                            busy = isRefreshingPool,
                            enabled = poolActionsEnabled,
                        ) { viewModel.refreshPool() }
                        SettingsDivider()
                        ConnectionActionRow(
                            stringResource(R.string.clear_connection_pool),
                            color = LocalAppColors.current.danger,
                            busy = false,
                            enabled = poolActionsEnabled,
                        ) { showClearPoolConfirm = true }
                        SettingsDivider()
                    }
                    ConnectionActionRow(
                        stringResource(R.string.reconnect),
                        color = KaspaTeal,
                        busy = isReconnecting,
                        enabled = poolActionsEnabled,
                    ) { viewModel.reconnect() }
                    SettingsDivider()
                    SettingsNavigationItem(
                        stringResource(R.string.connection_settings),
                        icon = null,
                        onClick = onOpenConnectionSettings,
                    )
                }
                primaryHost?.let { primary ->
                    Text(
                        text = stringResource(R.string.primary_2, primary),
                        color = LocalAppColors.current.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)
                    )
                }
            }

            KaspaNodeQuickAccessSection(viewModel)

            if (showPoolSections) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(8.dp).background(LocalAppColors.current.success, CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.active_nodes), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = LocalAppColors.current.textSecondary)
                    }
                    Text(text = activeNodes.size.toString(), color = LocalAppColors.current.textSecondary)
                }
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(LocalAppColors.current.surface)
                ) {
                    if (activeNodes.isEmpty()) ConnectionNodesEmptyRow(stringResource(R.string.no_active_nodes))
                    activeNodes.forEachIndexed { index, node ->
                        Box(Modifier.clickable { copyNodeEndpoint(node) }) { ActiveNodeRow(node) }
                        if (index < activeNodes.size - 1) SettingsDivider()
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // iOS's server.rack in caption size.
                        Icon(Icons.Default.Dns, contentDescription = null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(text = stringResource(R.string.all_nodes), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = LocalAppColors.current.textSecondary)
                    }
                    Text(text = sortedNodes.size.toString(), color = LocalAppColors.current.textSecondary)
                }
                Column(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(LocalAppColors.current.surface)
                ) {
                    if (sortedNodes.isEmpty()) ConnectionNodesEmptyRow(stringResource(R.string.no_nodes_discovered))
                    sortedNodes.forEachIndexed { index, node ->
                        AllNodeRow(node)
                        if (index < sortedNodes.size - 1) SettingsDivider()
                    }
                }
            }
        }
    }
}

/** A label/value row of iOS ConnectionStatusDetailView's first section: the label 17pt, the value
 *  trailing in the secondary colour (or [valueColor]) - a host name in monospaced caption, as iOS
 *  writes the node and indexer - and, for Status, a 10pt dot in [dot]'s colour before it. */
@Composable
private fun ConnectionStatusRow(
    label: String,
    value: String,
    valueColor: Color = LocalAppColors.current.textSecondary,
    monospaced: Boolean = false,
    dot: Color? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = LocalAppColors.current.textPrimary, fontSize = 17.sp, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Spacer(Modifier.weight(1f))
        if (dot != null) {
            Box(modifier = Modifier.size(10.dp).background(dot, CircleShape))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            value,
            color = valueColor,
            fontSize = if (monospaced) 12.sp else 17.sp,
            fontFamily = if (monospaced) FontFamily.Monospace else null,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Connection Status's Pinned Node: Not Used row, when the pin saved in Settings can't be used (a ws:// node on a
 * public host), and the Push Notifications row: Registered, Failing (the reason under it, with Retry) or Not
 * Registered, while K's notifications are on (iOS 1c54aa68 `ConnectionStatusDetailView`, audit 2026-12-10-5 M13, L6).
 */
@Composable
private fun ConnectionStatusPinAndPushRows(viewModel: ConnectionViewModel) {
    val colors = LocalAppColors.current
    val unusablePin by viewModel.unusablePinnedNode.collectAsState()
    val push by viewModel.pushStatus.collectAsState()
    val retrying by viewModel.isRetryingPush.collectAsState()
    unusablePin?.let { pin ->
        SettingsDivider()
        ConnectionStatusRow(stringResource(R.string.a1c54_infra_pinned_node), stringResource(R.string.a1c54_infra_not_used), valueColor = colors.warning)
        Text(
            stringResource(R.string.a1c54_infra_pinned_unusable, pin),
            color = colors.textSecondary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
        )
    }
    push?.let { status ->
        SettingsDivider()
        ConnectionStatusRow(
            stringResource(R.string.a1c54_infra_push_notifications),
            when (status.state) {
                com.kachat.app.viewmodels.PushRowStatus.State.REGISTERED -> stringResource(R.string.a1c54_infra_push_registered)
                com.kachat.app.viewmodels.PushRowStatus.State.FAILING -> stringResource(R.string.a1c54_infra_push_failing)
                com.kachat.app.viewmodels.PushRowStatus.State.NOT_REGISTERED -> stringResource(R.string.a1c54_infra_push_not_registered)
            },
            dot = when (status.state) {
                com.kachat.app.viewmodels.PushRowStatus.State.REGISTERED -> colors.success
                com.kachat.app.viewmodels.PushRowStatus.State.FAILING -> colors.danger
                com.kachat.app.viewmodels.PushRowStatus.State.NOT_REGISTERED -> colors.warning
            },
        )
        val reason = status.reason
        if (status.state == com.kachat.app.viewmodels.PushRowStatus.State.FAILING && reason != null) {
            Text(
                reason,
                color = colors.textSecondary,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            )
            SettingsDivider()
            ConnectionActionRow(
                stringResource(R.string.a1c54_infra_retry),
                color = KaspaTeal,
                busy = retrying,
                enabled = !retrying,
            ) { viewModel.retryPushRegistration() }
        }
    }
}

/** A node list with nothing in it, as iOS's says so: one italic line in the secondary colour. */
@Composable
private fun ConnectionNodesEmptyRow(text: String) {
    Text(
        text,
        color = LocalAppColors.current.textSecondary,
        fontSize = 17.sp,
        fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 14.dp),
    )
}

/** A row of iOS ConnectionStatusDetailView's Actions section: the label as a plain text button,
 *  and while [busy], the activity indicator at the trailing edge. Greyed out while disabled. */
@Composable
private fun ConnectionActionRow(label: String, color: Color, busy: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = if (enabled) color else LocalAppColors.current.textSecondary.copy(alpha = 0.6f),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f)
        )
        if (busy) com.kachat.app.ui.theme.IosActivityIndicator(Modifier.size(20.dp))
    }
}

/** Settings > Notifications, the sound and vibration of every notification (iOS a512e744
 *  `SoundNotificationSection`). The push diagnostics are in the diagnostics export. */
@Composable
private fun SoundNotificationSection(viewModel: SettingsViewModel) {
    val soundEnabled by viewModel.notificationSoundEnabled.collectAsState()
    val vibrationEnabled by viewModel.notificationVibrationEnabled.collectAsState()
    SettingsFormSection(title = stringResource(R.string.sound_vibration)) {
        SettingsSwitchItem(stringResource(R.string.play_sound), soundEnabled) {
            viewModel.setNotificationSoundEnabled(it)
        }
        SettingsDivider()
        SettingsSwitchItem(stringResource(R.string.vibration), vibrationEnabled) {
            viewModel.setNotificationVibrationEnabled(it)
        }
    }
}

/**
 * Settings > Notifications, the Wallet section (iOS a512e744 `WalletNotificationSection`): the
 * Address Activity toggle (default ON), which gates
 * [com.kachat.app.services.AddressActivityNotifier]'s local notifications for external receipts
 * on any spending or cold storage address, and this account's switch for its spending addresses'
 * receives (moved here from Manage Addresses, iOS 5b7c772c).
 */
@Composable
private fun WalletNotificationSection(viewModel: SettingsViewModel) {
    val addressActivityEnabled by viewModel.addressActivityNotificationsEnabled.collectAsState()
    val spendingNotify by viewModel.spendingReceiveNotifications.collectAsState()
    SettingsFormSection(title = stringResource(R.string.notifications_wallet)) {
        SettingsSwitchItem(stringResource(R.string.address_activity), addressActivityEnabled) {
            viewModel.setAddressActivityNotificationsEnabled(it)
        }
        // a chat-only account has no other addresses (iOS 5.7)
        if (com.kachat.app.services.ChatOnly.isOn) return@SettingsFormSection
        SettingsDivider()
        // This account's own switch: the spending addresses' receives, not every address the
        // wallet watches. Off while Address Activity is off.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .alpha(if (addressActivityEnabled) 1f else 0.5f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.notify_on_receive),
                    color = LocalAppColors.current.textPrimary,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    com.kachat.app.services.accountString(R.string.when_a_spending_address_receives_kaspa_from),
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 12.sp,
                )
            }
            com.kachat.app.ui.theme.IosSwitch(
                checked = spendingNotify,
                onCheckedChange = { viewModel.setSpendingReceiveNotifications(it) },
                enabled = addressActivityEnabled,
            )
        }
    }
}

/** Settings > Chats & Posts > Quick Reactions - replace any of the 6 emojis shown in the double-tap
 *  [QuickReactionBar]. iOS's QuickReactionEmojisSettingsView: the six as 44 tiles in one card,
 *  then Reset to Default as a red button in its own card. A tap opens
 *  the emoji picker for that slot. */
@Composable
fun QuickReactionSettingsScreen(onBack: () -> Unit, settingsViewModel: SettingsViewModel = hiltViewModel()) {
    val emojis by settingsViewModel.quickReactionEmojis.collectAsState()
    var editingSlotIndex by remember { mutableStateOf<Int?>(null) }

    SettingsFormPage(title = stringResource(R.string.quick_reactions), onBack = onBack) {
        SettingsFormSection(title = null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally)
            ) {
                emojis.forEachIndexed { index, emoji ->
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(LocalAppColors.current.surfaceVariant)
                            .clickable { editingSlotIndex = index },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(emoji, fontSize = 26.sp)
                    }
                }
            }
        }
        SettingsFormSection(title = null) {
            Text(
                stringResource(R.string.reset_to_default),
                color = LocalAppColors.current.danger,
                fontSize = 17.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        settingsViewModel.setQuickReactionEmojis(com.kachat.app.repository.AppSettingsRepository.DEFAULT_QUICK_REACTION_EMOJIS)
                    }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            )
        }
    }

    val slotIndex = editingSlotIndex
    if (slotIndex != null) {
        EmojiPickerDialog(
            onDismissRequest = { editingSlotIndex = null },
            onSelect = { emoji ->
                settingsViewModel.setQuickReactionEmojis(
                    emojis.toMutableList().also { it[slotIndex] = emoji }
                )
            }
        )
    }
}

/** Settings > Advanced > Kaspa Explorer, iOS's KaspaExplorerSettingsView: the explorers under an
 *  "Explorer" header, a checkmark on the chosen one, and iOS's footer under the card. */
@Composable
fun KaspaExplorerSettingsScreen(onBack: () -> Unit, chatViewModel: ChatViewModel = hiltViewModel()) {
    val kaspaExplorer by chatViewModel.kaspaExplorer.collectAsState()

    SettingsFormPage(title = stringResource(R.string.kaspa_explorer), onBack = onBack) {
        SettingsFormSection(title = stringResource(R.string.explorer)) {
            com.kachat.app.models.KaspaExplorer.entries.forEachIndexed { index, explorer ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { chatViewModel.updateKaspaExplorer(explorer) }
                        .heightIn(min = 52.dp)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(explorer.displayName, color = LocalAppColors.current.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (kaspaExplorer == explorer) {
                        Icon(Icons.Default.Check, null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                    }
                }
                if (index < com.kachat.app.models.KaspaExplorer.entries.lastIndex) {
                    SettingsDivider()
                }
            }
        }
    }
}

/**
 * A single dropdown for quickly picking which node to connect to: the default node (recommended),
 * automatic discovery, or any address already saved in the IP Address Book. Used by both
 * [ConnectionStatusScreen] (Settings > Connection Status) and [ConnectionSettingsScreen] (above the
 * [AddressBookSection], which is where the address book itself is managed - adding, removing, and
 * labeling entries) - there's no free-text entry anymore, only this dropdown.
 */
@Composable
private fun KaspaNodeQuickAccessSection(viewModel: ConnectionViewModel) {
    val trustedNodeAddress by viewModel.trustedNodeAddress.collectAsState()
    val savedNodeAddresses by viewModel.savedNodeAddresses.collectAsState()
    var expanded by remember { mutableStateOf(false) }

    val normalizedTrusted = trustedNodeAddress.trim()
    // the selected network's own default (iOS c0c4ee64: testnet-10 has one, alpha-10.kaspa.stream)
    val defaultNetwork by com.kachat.app.util.KaspaNetwork.selected.collectAsState()
    val defaultAddress = com.kachat.app.repository.AppSettingsRepository.defaultNodeAddress(defaultNetwork)
    val matchingSaved = savedNodeAddresses.firstOrNull { it.address.trim() == normalizedTrusted }

    val selectedLabel = when {
        normalizedTrusted.isEmpty() -> stringResource(R.string.automatic_scan)
        normalizedTrusted == defaultAddress.trim() -> stringResource(R.string.default_recommended)
        matchingSaved != null -> matchingSaved.label.ifBlank { matchingSaved.address }
        else -> normalizedTrusted
    }

    // iOS: a Picker row in a Form - the "Kaspa Node" label, the current choice trailing in the
    // accent colour with the menu's up/down chevrons.
    Column {
    SettingsSection(title = stringResource(R.string.kaspa_node)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = true }
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                stringResource(R.string.kaspa_node),
                color = LocalAppColors.current.textPrimary,
                fontSize = 17.sp,
                maxLines = 1,
            )
            Spacer(Modifier.width(12.dp))
            Spacer(Modifier.weight(1f))
            Box {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        selectedLabel,
                        color = KaspaTeal,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Default.UnfoldMore, null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    // Each network's own default (iOS c0c4ee64: testnet-10's is alpha-10.kaspa.stream).
                    run {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.default_recommended)) },
                        onClick = {
                            expanded = false
                            viewModel.setTrustedNodeAddress(defaultAddress)
                        }
                    )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.automatic_scan)) },
                        onClick = {
                            expanded = false
                            viewModel.setTrustedNodeAddress("")
                        }
                    )
                    val wsRefused = stringResource(R.string.a1c54_infra_ws_refused)
                    savedNodeAddresses.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(entry.label.ifBlank { entry.address }) },
                            onClick = {
                                expanded = false
                                // a ws:// node on a public host: say to use wss://, not pin it (iOS 1c54aa68, audit 2026-12-10-5 M13)
                                if (com.kachat.app.services.grpc.isRefusedPlainWebSocket(entry.address)) {
                                    IosToasts.error(wsRefused)
                                } else {
                                    viewModel.setTrustedNodeAddress(entry.address)
                                }
                            }
                        )
                    }
                }
            }
        }
        if (normalizedTrusted.isNotEmpty()) {
            SettingsDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(stringResource(R.string.connected_only_to_this_node), color = KaspaTeal, fontSize = 13.sp)
            }
        }
    }
    }
}

/**
 * "IP Address Book" - the full management UI (add/remove/label saved addresses), used only by
 * [ConnectionSettingsScreen], right below its own [KaspaNodeQuickAccessSection]. The trusted-node
 * override itself is now dropdown-only (default/automatic/a saved address) - no free-text entry -
 * so this section is just the address book, feeding entries into that dropdown.
 */
@Composable
private fun AddressBookSection(viewModel: ConnectionViewModel) {
    val savedNodeAddresses by viewModel.savedNodeAddresses.collectAsState()
    val pinnedNodeAddress by viewModel.trustedNodeAddress.collectAsState()
    val nodeBookHaptic = com.kachat.app.util.rememberHaptics()

    SettingsSection(title = stringResource(R.string.ip_address_book)) {
        var newLabel by remember { mutableStateOf("") }
        var newAddress by remember { mutableStateOf("") }
        var addError by remember { mutableStateOf<String?>(null) }
        val clipboardManager = LocalClipboardManager.current
        val context = LocalContext.current

        TextField(
            value = newLabel,
            onValueChange = { newLabel = it },
            placeholder = { Text(stringResource(R.string.label_optional), color = LocalAppColors.current.textTertiary) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).height(50.dp).clip(RoundedCornerShape(12.dp)),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = LocalAppColors.current.surfaceVariant,
                unfocusedContainerColor = LocalAppColors.current.surfaceVariant,
                focusedTextColor = LocalAppColors.current.textPrimary,
                unfocusedTextColor = LocalAppColors.current.textPrimary,
                cursorColor = KaspaTeal,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent
            )
        )
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextField(
                value = newAddress,
                onValueChange = { newAddress = it; addError = null },
                placeholder = { Text(stringResource(R.string.nodes_address_placeholder), color = LocalAppColors.current.textTertiary) },
                modifier = Modifier.weight(1f).height(50.dp).clip(RoundedCornerShape(12.dp)),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = LocalAppColors.current.surfaceVariant,
                    unfocusedContainerColor = LocalAppColors.current.surfaceVariant,
                    focusedTextColor = LocalAppColors.current.textPrimary,
                    unfocusedTextColor = LocalAppColors.current.textPrimary,
                    cursorColor = KaspaTeal,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                )
            )
            Spacer(Modifier.width(12.dp))
            IconButton(
                onClick = {
                    val trimmed = newAddress.trim()
                    if (trimmed.isEmpty()) return@IconButton
                    // a ws:// node on a public host: checked first, with the rule the pool uses (iOS 1c54aa68, audit 2026-12-10-5 M13)
                    if (com.kachat.app.services.grpc.isRefusedPlainWebSocket(trimmed)) {
                        addError = context.getString(R.string.a1c54_infra_ws_refused)
                    } else if (com.kachat.app.services.grpc.parseNodeAddress(trimmed) == null) {
                        addError = context.getString(R.string.nodes_enter_as_host_port_grpcs_or_wss)
                    } else {
                        addError = null
                        viewModel.addSavedNodeAddress(newLabel.trim(), trimmed)
                        newLabel = ""
                        newAddress = ""
                    }
                },
                modifier = Modifier.size(40.dp).background(KaspaTeal, CircleShape)
            ) {
                Icon(Icons.Default.Add, null, tint = Color.Black)
            }
        }
        addError?.let {
            Text(it, color = LocalAppColors.current.danger, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }

        if (savedNodeAddresses.isEmpty()) {
            Text(
                stringResource(R.string.no_saved_addresses),
                color = LocalAppColors.current.textSecondary,
                fontSize = 14.sp,
                modifier = Modifier.padding(16.dp)
            )
        } else {
            savedNodeAddresses.forEachIndexed { index, entry ->
                if (index > 0) SettingsDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            clipboardManager.setText(AnnotatedString(entry.address))
                            nodeBookHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                            IosToasts.show(context.getString(R.string.node_address_copied))
                        }
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        if (entry.label.isNotBlank()) {
                            Text(entry.label, color = LocalAppColors.current.textPrimary)
                            Text(
                                entry.address,
                                color = LocalAppColors.current.textSecondary,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        } else {
                            Text(entry.address, color = LocalAppColors.current.textPrimary, fontFamily = FontFamily.Monospace)
                        }
                    }
                    // Immediate delete (matching this screen's convention: row taps copy with a
                    // toast, no confirm dialogs anywhere), so a toast confirms the removal.
                    // Deleting the entry the Kaspa Node dropdown currently pins does NOT touch
                    // node selection: only the book entry goes, the pinned address stays set
                    // and the dropdown falls back to showing the raw address (see
                    // KaspaNodeQuickAccessSection's selectedLabel).
                    IconButton(onClick = {
                        viewModel.removeSavedNodeAddress(entry.id)
                        nodeBookHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        // iOS deleteSavedNodeAddress: which of the two cases it was.
                        IosToasts.show(
                            context.getString(
                                if (pinnedNodeAddress.trim().isNotEmpty() && pinnedNodeAddress.trim() == entry.address.trim()) R.string.node_removed_still_connected
                                else R.string.node_address_removed
                            )
                        )
                    }) {
                        Icon(Icons.Default.Delete, null, tint = LocalAppColors.current.textSecondary)
                    }
                }
            }
        }
    }
}

/** A card per connection on Connection Settings, each opening its own screen (iOS 5b7c772c
 *  `ConnectionSettingsView.Page`): Indexer, Node, Domains, Explorer and Trestly. */
private enum class ConnectionPage {
    INDEXER, NODE, DOMAINS, EXPLORER, TRESTLY;

    val titleRes: Int
        get() = when (this) {
            INDEXER -> R.string.connection_tab_indexer
            NODE -> R.string.connection_tab_node
            DOMAINS -> R.string.connection_tab_domains
            EXPLORER -> R.string.connection_tab_explorer
            TRESTLY -> R.string.connection_trestly
        }

    /** SF Symbols bell.badge, server.rack, at, safari, dollarsign.circle. */
    val icon: ImageVector
        get() = when (this) {
            INDEXER -> com.kachat.app.ui.theme.IosSymbols.BellBadge
            NODE -> com.kachat.app.ui.theme.IosSymbols.ServerRack
            DOMAINS -> Icons.Default.AlternateEmail
            EXPLORER -> Icons.Outlined.Explore
            TRESTLY -> com.kachat.app.ui.theme.IosSymbols.DollarsignCircle
        }

    /** Only the node screen saves as you pick (the picker and the address book). */
    val hasSave: Boolean get() = this != NODE
}

/** What a Connection Settings card shows (iOS `cardSummary`): the server's host, or "Not set". */
private fun connectionHost(url: String, notSet: String): String {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return notSet
    return runCatching { java.net.URI(trimmed).host }.getOrNull()?.takeIf { it.isNotEmpty() } ?: trimmed
}

/**
 * Connection Settings (iOS 5b7c772c `ConnectionSettingsView`, as KaPay has it): a card per
 * connection - the icon in its circle, what it's set to now, the chevron - each opening that
 * connection's own screen with Save (the Node screen saves as you pick).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionSettingsScreen(
    onBack: () -> Unit,
    viewModel: ConnectionViewModel = hiltViewModel(),
    trestlyViewModel: com.kachat.app.viewmodels.TrestlySettingsViewModel = hiltViewModel(),
) {
    val network by viewModel.network.collectAsState()
    val indexerUrl by viewModel.indexerUrl.collectAsState()
    val kachatNamesIndexerUrl by viewModel.kachatNamesIndexerUrl.collectAsState()
    val kaspaRestApiUrl by viewModel.kaspaRestApiUrl.collectAsState()
    val pushIndexerUrl by viewModel.pushIndexerUrl.collectAsState()
    val trustedNodeAddress by viewModel.trustedNodeAddress.collectAsState()
    val savedNodeAddresses by viewModel.savedNodeAddresses.collectAsState()
    val trestlyApiUrl by trestlyViewModel.selectedTrestlyApiUrl.collectAsState()
    val selectedNetwork by com.kachat.app.util.KaspaNetwork.selected.collectAsState()
    val context = LocalContext.current
    // Nil: the cards. Set: that connection's own screen.
    var openedPageName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val openedPage = openedPageName?.let { name -> ConnectionPage.entries.firstOrNull { it.name == name } }
    // Each address keeps its edit until Save; it starts from what's saved (iOS `loadCurrentSettings`).
    var indexerField by remember(indexerUrl) { mutableStateOf(indexerUrl) }
    var pushField by remember(pushIndexerUrl) { mutableStateOf(pushIndexerUrl) }
    var namesField by remember(kachatNamesIndexerUrl) { mutableStateOf(kachatNamesIndexerUrl) }
    var kaspaRestField by remember(kaspaRestApiUrl) { mutableStateOf(kaspaRestApiUrl) }
    // The Trestly field keeps its edit until Save; it starts from what's saved.
    var trestlyField by remember(trestlyApiUrl) { mutableStateOf(trestlyApiUrl) }
    // Trestly's site (iOS 148a5331 "Trestly Site"), kept per network until Save the same way.
    var trestlySiteField by remember(selectedNetwork) {
        mutableStateOf(com.kachat.app.services.tokens.TrestlySite.storedSiteUrl(context, selectedNetwork))
    }

    if (openedPage == null) {
        val notSet = stringResource(R.string.connection_not_set)
        val automaticScan = stringResource(R.string.automatic_scan)
        Scaffold(
            containerColor = LocalAppColors.current.background,
            topBar = {
                SettingsSubpageBar(title = stringResource(R.string.connection_settings), onBack = onBack)
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
                    .padding(bottom = LocalDockInset.current),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ConnectionPage.entries.forEach { page ->
                    // What each card is set to right now: the server's host, or the node in use.
                    val summary = when (page) {
                        ConnectionPage.INDEXER -> connectionHost(indexerUrl, notSet)
                        ConnectionPage.NODE -> {
                            val trusted = trustedNodeAddress.trim()
                            if (trusted.isEmpty()) automaticScan
                            else savedNodeAddresses.firstOrNull { it.address == trusted }?.label?.trim()?.takeIf { it.isNotEmpty() } ?: trusted
                        }
                        ConnectionPage.DOMAINS -> connectionHost(kachatNamesIndexerUrl, notSet)
                        ConnectionPage.EXPLORER -> connectionHost(kaspaRestApiUrl, notSet)
                        ConnectionPage.TRESTLY -> connectionHost(trestlyApiUrl, notSet)
                    }
                    ConnectionStyleCard(
                        icon = page.icon,
                        title = stringResource(page.titleRes),
                        onClick = { openedPageName = page.name },
                        subtitle = { ConnectionCardCaption(summary) },
                    )
                }
            }
        }
        return
    }

    androidx.activity.compose.BackHandler { openedPageName = null }
    val scrollState = rememberScrollState()
    /** Save keeps the page and goes back to the cards; an http:// address is refused (iOS
     *  `saveSettings`, Decision 3A). */
    fun save() {
        if (openedPage == ConnectionPage.TRESTLY) {
            if (com.kachat.app.viewmodels.TrestlySettingsViewModel.isCleartextHttp(trestlyField) ||
                trestlySiteField.trim().lowercase().startsWith("http://")
            ) {
                IosToasts.error(context.getString(R.string.nc_use_https))
                return
            }
            if (!com.kachat.app.ui.screens.tokens.saveTrestlySiteUrl(context, selectedNetwork, trestlySiteField)) {
                IosToasts.error(context.getString(R.string.nc_use_https))
                return
            }
            trestlyViewModel.setTrestlyApiUrl(
                com.kachat.app.viewmodels.TrestlySettingsViewModel.normalizedOrDefault(
                    trestlyField,
                    com.kachat.app.repository.AppSettingsRepository.defaultTrestlyApiUrl(selectedNetwork),
                )
            )
        } else {
            val urls = com.kachat.app.repository.ConnectionUrls(indexerField, pushField, namesField, kaspaRestField)
            if (urls.hasCleartext) {
                IosToasts.error(context.getString(R.string.nc_use_https))
                return
            }
            viewModel.saveConnectionUrls(urls)
        }
        openedPageName = null
    }
    /** What a blank indexer field shows: testnet has no KaChat indexer (iOS `indexerPlaceholder`). */
    val indexerPlaceholder: (String) -> String = { if (selectedNetwork == com.kachat.app.util.KaspaNetwork.Type.TESTNET) "https://" else it }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            SettingsSubpageBar(
                title = stringResource(openedPage.titleRes),
                onBack = { openedPageName = null },
                trailing = {
                    if (openedPage.hasSave) SheetBarButton(stringResource(R.string.save), onClick = { save() })
                },
            )
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState),
        ) {
            // Each section spaces itself, its footer under the card (SettingsFormSection).
            Spacer(Modifier.height(16.dp))
            when (openedPage) {
            ConnectionPage.INDEXER -> {
            // KaPlay had its own Chess card for the arena's indexer; here the arena is a public
            // room, and every room and KaPost follow this indexer (iOS 148a5331).
            SettingsFormSection(
                title = stringResource(R.string.message_indexer),
                // only an account with all of them reads them (iOS 5.7)
                footer = if (com.kachat.app.services.AccountKind.flow.collectAsState().value != com.kachat.app.services.AccountKind.SOCIAL) null else stringResource(R.string.shell_message_indexer_footer),
            ) {
                ConnectionUrlField(
                    stringResource(R.string.indexer_url), indexerField, { indexerField = it },
                    indexerPlaceholder(com.kachat.app.repository.AppSettingsRepository.DEFAULT_INDEXER_URL),
                )
            }

            SettingsFormSection(title = stringResource(R.string.push_registration)) {
                ConnectionUrlField(
                    stringResource(R.string.push_indexer_url), pushField, { pushField = it },
                    indexerPlaceholder(com.kachat.app.repository.AppSettingsRepository.DEFAULT_PUSH_INDEXER_URL),
                )
            }

            // Verbose API Logging lives in Settings > Diagnostics, as on iOS.
            }
            ConnectionPage.NODE -> {
            KaspaNodeQuickAccessSection(viewModel)
            Spacer(Modifier.height(24.dp))
            AddressBookSection(viewModel)
            }
            ConnectionPage.DOMAINS -> {
            // .kachat first: it is what every address field resolves before anything else (iOS 6ac48a7).
            SettingsFormSection(title = stringResource(R.string.kn_kachat_names)) {
                // Its own field, apart from the message indexer (iOS 7abc06e). Names come from
                // here when it serves this network's registry and is caught up, else straight
                // from the chain (KachatNamesRegistry).
                ConnectionUrlField(
                    stringResource(R.string.kachat_names_indexer_url), namesField, { namesField = it },
                    indexerPlaceholder(com.kachat.app.repository.AppSettingsRepository.DEFAULT_INDEXER_URL),
                )
            }
            // No "Other Domains": K reads no other name service (iOS 518fdc8c, .kachat only).
            }
            ConnectionPage.EXPLORER -> {
            SettingsFormSection(title = stringResource(R.string.kaspa_explorer_api)) {
                ConnectionUrlField(
                    stringResource(R.string.kaspa_rest_api_url), kaspaRestField, { kaspaRestField = it },
                    com.kachat.app.repository.AppSettingsRepository.defaultKaspaRestUrl(selectedNetwork),
                )
            }
            }
            ConnectionPage.TRESTLY -> {
            // Trestly's API: where kUSDT balances are looked up, each answer checked on the node.
            SettingsFormSection(
                title = stringResource(R.string.kusdt_balances),
                footer = stringResource(R.string.trestly_url_footer),
            ) {
                ConnectionUrlField(
                    stringResource(R.string.trestly_api_url), trestlyField, { trestlyField = it },
                    com.kachat.app.repository.AppSettingsRepository.defaultTrestlyApiUrl(selectedNetwork),
                )
            }
            // The site Swap Stablecoins shows inside KaChat (iOS 148a5331 "Trestly Site").
            com.kachat.app.ui.screens.tokens.TrestlySiteUrlSection(
                value = trestlySiteField,
                onValueChange = { trestlySiteField = it },
                network = selectedNetwork,
            )
            }
            }

            Spacer(modifier = Modifier.height(100.dp + LocalDockInset.current))
        }
        }
    }

}

/** One server address of Connection Settings (iOS `ConnectionSettingsView`'s fields): its name over it, the body font monospaced,
 *  [placeholder] while it's blank, and a red line while it asks for cleartext http, which Save refuses. */
@Composable
fun ConnectionUrlField(label: String, value: String, onValueChange: (String) -> Unit, placeholder: String) {
    val colors = LocalAppColors.current
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = colors.textSecondary, fontSize = 12.sp)
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = colors.textPrimary, fontSize = 17.sp, fontFamily = FontFamily.Monospace),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                autoCorrect = false,
                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
            ),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                if (value.isEmpty()) Text(placeholder, color = colors.textTertiary, fontSize = 17.sp, fontFamily = FontFamily.Monospace, maxLines = 1)
                inner()
            },
        )
        if (com.kachat.app.viewmodels.TrestlySettingsViewModel.isCleartextHttp(value)) {
            Text(stringResource(R.string.nc_use_https), color = colors.danger, fontSize = 12.sp)
        }
    }
}

@Composable
fun PoolStatItem(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.Start) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(label, color = LocalAppColors.current.textPrimary, style = MaterialTheme.typography.bodySmall)
        }
        Text(value, color = color, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ActiveNodeRow(node: NodeInfo) {
    Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            // weight(1f) here (not on the status badge) so a long address — real discovered
            // peers can be IPv6 literals like [2601:680:cc80:5630:e1e5:e6fa:c86b:b946]:16111,
            // much longer than the old hardcoded IPv4 seeds — elides instead of squeezing the
            // badge down to near-zero width, which forced its own text to wrap letter by letter.
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                // A public wss stand-in: iOS's teal globe (961fc05a).
                if (node.type == com.kachat.app.services.grpc.NodeRegistry.TYPE_PUBLIC) {
                    Icon(Icons.Default.Public, null, tint = Color(0xFF30B0C7), modifier = Modifier.size(16.dp))
                } else {
                    Icon(Icons.Default.Shield, null, tint = Color(0xFF2196F3), modifier = Modifier.size(16.dp))
                }
                Spacer(Modifier.width(8.dp))
                Text(node.ip, color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.background(Color(0xFF1E3A1E), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(nodeWord(node.status), color = Color(node.color), fontSize = 10.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Row {
                Text(nodeWord(node.type), color = Color(0xFF2196F3), fontSize = 10.sp)
                Spacer(Modifier.width(8.dp))
                Text(node.latency, color = LocalAppColors.current.warning, fontSize = 10.sp)
            }
            Text(stringResource(R.string.daa, node.daaScore), color = LocalAppColors.current.textSecondary, fontSize = 10.sp)
        }
    }
}

/** A node's state or where it came from, in the app's language (iOS 5.7); one with no words of its own as it is. */
@Composable
private fun nodeWord(word: String): String = when (word) {
    "Active" -> stringResource(R.string.s57_active)
    "Candidate" -> stringResource(R.string.s57_candidate)
    "Suspect" -> stringResource(R.string.s57_suspect)
    "Quarantined" -> stringResource(R.string.s57_quarantined)
    "Seed" -> stringResource(R.string.s57_seed)
    "Discovered" -> stringResource(R.string.s57_discovered)
    "Manual" -> stringResource(R.string.s57_manual)
    else -> word
}

@Composable
fun AllNodeRow(node: NodeInfo) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // weight(1f) here (not on the latency/status side) so a long address — real discovered
        // peers can be IPv6 literals like [2601:680:cc80:5630:e1e5:e6fa:c86b:b946]:16111, much
        // longer than the old hardcoded IPv4 seeds — elides instead of squeezing the status
        // badge down to near-zero width, which forced its own text to wrap letter by letter.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
            Box(modifier = Modifier.size(8.dp).background(Color(node.color), CircleShape))
            Spacer(Modifier.width(8.dp))
            if (node.type == com.kachat.app.services.grpc.NodeRegistry.TYPE_PUBLIC) {
                Icon(Icons.Default.Public, null, tint = Color(0xFF30B0C7), modifier = Modifier.size(16.dp))
            } else {
                Icon(Icons.Default.Shield, null, tint = Color(0xFF2196F3), modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(node.ip, color = LocalAppColors.current.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(node.latency, color = LocalAppColors.current.warning, fontSize = 10.sp)
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.background(Color(0x33FF3B30), RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(nodeWord(node.status), color = Color(node.color), fontSize = 10.sp, maxLines = 1)
            }
        }
    }
}

// rememberQrBitmapPainter (both forms): QrCodeImages.kt, made off the main thread at module size.

/** How a receive page ([AddressReceivePage]) is closed - iOS puts a different control in its bar for each way it
 *  presents the page. */
enum class QrPageDismiss {
    /** Pushed (Profile): a back chevron, leading. */
    BACK,
    /** In a sheet with Close leading (Chatting Address details). */
    CLOSE,
    /** In a sheet with Done trailing (the Chats New sheet). */
    DONE,
}

/**
 * The Chatting Address's receive page, on the shared receive screen ([AddressReceiveView], iOS
 * 5b7c772c `ChattingAddressQRView`, as in KaPay): its QR on white, the note that it shows your
 * .kachat name, what may be sent there, and what it's for. A tap anywhere copies it. With
 * [showsBalance] its balance is under the title. "What is this?" says what the address is and how
 * little it needs (iOS 0cfb9cd4, owner 2026-12-26).
 */
@Composable
fun ChattingAddressQrPage(
    address: String,
    balanceSompi: Long?,
    dismiss: QrPageDismiss,
    onDismiss: () -> Unit,
    showsBalance: Boolean = true,
) {
    var asksWhat by remember { mutableStateOf(false) }
    AddressReceivePage(dismiss = dismiss, onDismiss = onDismiss) {
        AddressReceiveView(
            title = com.kachat.app.services.accountString(R.string.chatting_address),
            address = address,
            balanceLine = if (showsBalance) balanceSompi?.let { KaspaUnit.groupedAmount(it) } else null,
            privacyNote = ReceiveNotes.chattingAddress(),
            notes = listOf(
                ReceiveNotes.ownAddress(),
                ReceiveNote(ReceiveNote.Kind.INFO, com.kachat.app.services.accountString(R.string.names54_qr_chatting_address_subtitle)),
            ),
            icon = { KaspaLogoIcon() },
            // not on a wallet-only account: nobody chats from its Main Address
            choices = { if (!com.kachat.app.services.WalletOnly.isOn) WhatIsThisButton { asksWhat = true } },
        )
    }
    if (asksWhat) {
        // a text costs about 0.0018 KAS (INVITES.md), so 1 KAS is some 500 of them
        val explanation = listOf(
            stringResource(R.string.s561_chatting_address_1),
            stringResource(R.string.s561_chatting_address_2, KaspaUnit.groupedAmount(200_000L)),
            stringResource(R.string.s561_chatting_address_3, KaspaUnit.groupedAmount(100_000_000L)),
            stringResource(R.string.s561_chatting_address_4),
        ).joinToString("\n\n")
        com.kachat.app.ui.components.PanelQuestion(
            question = com.kachat.app.ui.components.PanelMenu.Question(stringResource(R.string.s561_what_is_chatting_address), explanation),
            choices = listOf(com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.ok), Icons.Filled.Check)),
            onDone = { asksWhat = false },
        )
    }
}

/** "What is this?" on the Chatting Address's QR (iOS 0cfb9cd4 `whatIsThis`): a small tinted capsule. */
@Composable
private fun WhatIsThisButton(onClick: () -> Unit) {
    val haptic = com.kachat.app.util.rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(50))
            .background(KaspaTeal.copy(alpha = 0.16f))
            .clickable {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = 14.dp),
    ) {
        Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(17.dp))
        Text(stringResource(R.string.s561_what_is_this), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Receive Kaspa's page (iOS 5b7c772c `ProfileView.ReceiveKaspaQRView`): a fresh, never-used REGULAR
 * receive address ([address], resolved by the caller with WalletViewModel.resolveFreshReceiveAddress),
 * which takes kUSDT as well as Kaspa, on the shared receive screen ([AddressReceiveView]) with its
 * name ([addressLabel], "Address #4"). Until then the same page says "Preparing a fresh address"
 * under a spinner - or, once the lookup has finished with nothing, that the spending address is
 * still unlocking. Showing an old address for a frame and swapping it is worse, since a QR is
 * scanned the instant it appears.
 */
@Composable
fun ReceiveKaspaQrPage(
    address: String?,
    resolving: Boolean,
    dismiss: QrPageDismiss,
    onDismiss: () -> Unit,
    addressLabel: String? = null,
    /** Copied: handed out now (Wallet's Receive sheet reveals it then; iOS 46bde0ad, audit
     *  2026-12-01-2 L9). */
    onHandedOut: () -> Unit = {},
    /** Receive > Kaspa (iOS 4ae506da `FreshReceivePage(quantum: true)`): a fresh quantum-resistant address, for Kaspa
     *  only; its failure says the next address couldn't be prepared, with Try Again ([onRetry]). Otherwise a fresh
     *  regular one, for kUSDT and Kaspa, titled [title]. */
    quantum: Boolean = false,
    title: String = stringResource(R.string.receive_kaspa),
    onRetry: () -> Unit = {},
) {
    if (address != null) {
        AddressReceivePage(dismiss = dismiss, onDismiss = onDismiss) {
            AddressReceiveView(
                title = title,
                address = address,
                addressLabel = addressLabel,
                privacyNote = ReceiveNotes.freshAddress(),
                notes = if (quantum) {
                    listOf(ReceiveNotes.quantumAddress(), ReceiveNotes.kaspaOnly())
                } else {
                    listOf(
                        ReceiveNotes.kaspaAndKusdt(),
                        ReceiveNote(ReceiveNote.Kind.INFO, stringResource(R.string.receive_note_lands_in_this_account)),
                    )
                },
                onHandedOut = onHandedOut,
                icon = { KaspaLogoIcon() },
            )
        }
        return
    }
    val colors = LocalAppColors.current
    AddressReceivePage(dismiss = dismiss, onDismiss = onDismiss) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (resolving) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(16.dp),
                ) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = colors.textSecondary)
                    Text(stringResource(R.string.receive_preparing_fresh_address), color = colors.textSecondary, fontSize = 15.sp)
                }
            } else {
                // the Kaspa page's check couldn't be answered; the kUSDT page has no keys to work one out (iOS 4ae506da)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp),
                ) {
                    Text(
                        stringResource(if (quantum) R.string.quantum_next_address_failed else R.string.spending_address_unlocking),
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                    if (quantum) {
                        Text(
                            stringResource(R.string.try_again),
                            color = KaspaTeal,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onRetry)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * A QR page presented the way iOS presents it from a sheet: a full-height sheet of its own over
 * the screen (the Chats New sheet's two, Chatting Address details' code). White while the code
 * shows, so the page reaches the sheet's edges.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrPageSheet(onDismiss: () -> Unit, white: Boolean, content: @Composable () -> Unit) {
    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = if (white) Color.White else qrScreenBackground(),
            dragHandle = null,
        ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                Box(Modifier.fillMaxSize()) {
                    content()
                    IosToastHost(bottomInsets = SheetToastInsets)
                }
            }
        }
    }
}

/** How many pages iOS presents over its tab bar (a sheet, a fullScreenCover) are drawn in place on
 *  a route with the dock - see [CoverDock]. The dock steps aside while there are any. */
object DockCover {
    var count by mutableStateOf(0)
    val active: Boolean get() = count > 0
    /** Of [count], the pages iOS doesn't present but only hides its tab bar under (Kasshi, a Hub section). */
    var sections by mutableStateOf(0)
    /** A page iOS presents (a sheet, a fullScreenCover) is up: what the starter tips never show over (iOS 63daa3ed
     *  `StarterTips.screenIsFree`). */
    val presented: Boolean get() = count - sections > 0
}

/** Hides the dock for as long as the calling page is composed. [asSection]: a page iOS doesn't present but shows in
 *  place with its tab bar hidden ([DockCover.sections]). */
@Composable
fun CoverDock(asSection: Boolean = false) {
    DisposableEffect(asSection) {
        DockCover.count++
        if (asSection) DockCover.sections++
        onDispose {
            DockCover.count--
            if (asSection) DockCover.sections--
        }
    }
}

/**
 * A QR page pushed onto a screen (Profile's two): it covers that screen's content in place and
 * slides in from the right, the way iOS pushes it - the dock stays where it is, as iOS's tab bar
 * does - and Back pops it.
 */
@Composable
fun PushedQrPage(visible: Boolean, white: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.slideInHorizontally { it },
        exit = androidx.compose.animation.slideOutHorizontally { it },
    ) {
        BackHandler(onBack = onBack)
        // The status bar keeps the theme's icons over the white page: iOS's status bar follows
        // the colour scheme (light in dark mode), not what is drawn under it.
        // The page's colour runs up under the status bar, as iOS's white page does - and down
        // under the dock: the tab's content stops above the dock, but iOS's page runs on behind
        // its tab bar, so paint past the bottom edge rather than leave a black band there.
        val pageColor = if (white) Color.White else LocalAppColors.current.background
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(pageColor, size = androidx.compose.ui.geometry.Size(size.width, size.height + 200.dp.toPx()))
            }
        ) {
            // Laid out above the dock, as iOS's page is inside its safe area; the colour runs on under it.
            Box(Modifier.fillMaxSize().statusBarsPadding().padding(bottom = LocalDockInset.current)) { content() }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateChatScreen(
    onBack: () -> Unit,
    onChatCreated: (String) -> Unit,
    onGroupCreated: (String) -> Unit = {},
    startInGroupMode: Boolean = false,
    chatViewModel: ChatViewModel = hiltViewModel(),
    /**
     * Set when this screen is inside the Chats New sheet: Cancel goes back to that sheet's menu
     * instead of closing it, and the bars take no system insets of their own - the sheet already
     * sits clear of them (iOS be0857a `AddContactView(onCancel:)`).
     */
    onCancel: (() -> Unit)? = null,
) {
    var address by remember { mutableStateOf("") }
    var showScanner by remember { mutableStateOf(false) }
    /** Start this chat as Private (no inbox tag ever) - see the toggle's footer (iOS f7ca401). */
    var startPrivate by remember { mutableStateOf(false) }

    // Group chat mode. The create button is tab-aware (Chats vs Group Chats), so the screen
    // opens directly in the right mode instead of exposing a toggle.
    var isGroupMode by remember { mutableStateOf(startInGroupMode) }
    var groupName by remember { mutableStateOf("") }
    var groupAddressRows by remember { mutableStateOf(listOf(GroupAddressRow())) }
    // New group flow: members come from the Address Book (a full-screen multi-select) or are
    // added by address / domain / paste / QR (iOS 1be4f6e).
    var selectedMemberAddresses by remember { mutableStateOf(setOf<String>()) }
    var membersExpanded by remember { mutableStateOf(false) }
    var showGroupAddressBook by remember { mutableStateOf(false) }
    var scanningGroupRowId by remember { mutableStateOf<String?>(null) }
    var showAddressBookPicker by remember { mutableStateOf(false) }
    val isCreatingGroup by chatViewModel.isCreatingGroup.collectAsState()
    val createGroupError by chatViewModel.createGroupError.collectAsState()
    var importErrorMessage by remember { mutableStateOf<String?>(null) }
    val clipboardManager = LocalClipboardManager.current
    // Trimmed: a pasted address often carries a stray space or newline, which failed the check.
    // Only an address of the network the app runs on: the other network's is the same key on
    // another chain, refused with its own reason (iOS ce20e87).
    val isValidRawAddress = remember(address) { KaspaAddress.isValidOnActiveNetwork(KaspaAddress.fromScanned(address)) }
    val otherNetworkMessageRes = remember(address) { KaspaAddress.otherNetworkMessageRes(KaspaAddress.fromScanned(address)) }
    // A .kachat name, typed with or without its ending (iOS 518fdc8c: .kachat only).
    val looksLikeKnsDomain = remember(address) { com.kachat.app.services.NameServicesClient.looksLikeName(address) }

    val knsResolvedAddress by chatViewModel.knsResolvedAddress.collectAsState()
    val knsResolvedDomain by chatViewModel.knsResolvedDomain.collectAsState()
    val isResolvingKns by chatViewModel.isResolvingKns.collectAsState()
    val knsError by chatViewModel.knsError.collectAsState()
    // Existing contacts (via conversations), for the group roster's names and avatars.
    val conversations by chatViewModel.conversations.collectAsState()

    // The name you gave someone always wins, and it is read LIVE from the contacts flow rather
    // so a rename made after this screen loaded shows. Order matches ContactEntity.displayName
    // and iOS's ContactsManager.displayName: assigned name -> Address Book name -> .kachat name ->
    // short address.
    val assignedNamesByAddress = remember(conversations) {
        conversations.mapNotNull { convo ->
            (convo.contact.alias?.takeIf { it.isNotBlank() })?.let { convo.contact.id to it }
        }.toMap()
    }
    val resolvePickerName: (String) -> String = { address ->
        assignedNamesByAddress[address]
            ?: com.kachat.app.services.AddressBookManager.nameFor(address)
            ?: com.kachat.app.services.kachatnames.KachatNamesRegistry.kachatName(address)
            ?: KaspaAddress.shortDisplay(address)
    }

    // Group photo picked at creation time. The group does not exist yet, so the compressed JPEG
    // is held here and pushed once createGroup returns an id.
    var groupPhoto by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var groupPhotoHex by remember { mutableStateOf<String?>(null) }
    val groupPhotoContext = LocalContext.current
    val groupPhotoScope = rememberCoroutineScope()
    val groupPhotoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Same ~10KB JPEG budget the admin photo flow uses - a group photo rides on chain.
        // Compressed off the main thread, as the admin flow does: it can take a while.
        groupPhotoScope.launch {
            val prepared = withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val photo = com.kachat.app.util.ImagePrep.prepareForChatMessage(groupPhotoContext, uri, 10_000)
                    photo.bytes to android.graphics.BitmapFactory.decodeByteArray(photo.bytes, 0, photo.bytes.size)
                }.getOrNull()
            } ?: return@launch
            groupPhotoHex = prepared.first.joinToString("") { "%02x".format(it) }
            groupPhoto = prepared.second
        }
    }

    // Who is in the group so far, sorted by name.
    val addressBookEntries = rememberAddressBookEntries()
    val selectedGroupMembers = remember(selectedMemberAddresses, conversations, addressBookEntries) {
        selectedMemberAddresses.map { addr ->
            GroupMemberCandidate(
                address = addr,
                name = resolvePickerName(addr),
                avatarUrl = conversations.firstOrNull { it.contact.id == addr }?.contact?.knsAvatarUrl,
            )
        }.sortedBy { it.name.lowercase() }
    }

    // The Address Book in place of importing from the phone's Contacts (iOS 00767a4): the picked
    // address fills the field - the single-chat one, or the group's add-by-address one.
    if (showAddressBookPicker) {
        AddressBookPickerSheet(
            onDismiss = { showAddressBookPicker = false },
            onSelect = { entry ->
                address = entry.address
                importErrorMessage = null
            },
        )
    }
    // The group's Address Book: ticks show who is already in; the result replaces the Address
    // Book part of the roster, so unticking someone takes them out again.
    if (showGroupAddressBook) {
        AddressBookPickerSheet(
            onDismiss = { showGroupAddressBook = false },
            preselected = selectedMemberAddresses,
            excluding = chatViewModel.activeAddress,
            onDoneMultiple = { picked ->
                val bookAddresses = addressBookEntries.map { com.kachat.app.services.AddressBookManager.normalize(it.address) }.toSet()
                val members = selectedMemberAddresses
                    .filter { com.kachat.app.services.AddressBookManager.normalize(it) !in bookAddresses }
                    .toMutableSet()
                for (entry in picked) {
                    if (members.size >= MAX_GROUP_MEMBERS) break
                    // the active network's addresses only (iOS 218dc42, IOS-063)
                    if (!KaspaAddress.isValidOnActiveNetwork(entry.address)) continue
                    members.add(entry.address)
                }
                selectedMemberAddresses = members
                if (members.isNotEmpty()) membersExpanded = true
            },
        )
    }

    LaunchedEffect(address) {
        importErrorMessage = null
        chatViewModel.onCreateChatAddressChanged(address)
    }

    // The address actually used to create the contact — the resolved owner address
    // when the input is a KNS domain, otherwise whatever was typed directly.
    // Cleaned the same way a scan is - a pasted payment link or a doubled "kaspa:kaspatest:"
    // prefix (iPhone QR codes on testnet) still names a valid address.
    val effectiveAddress = if (looksLikeKnsDomain) knsResolvedAddress else KaspaAddress.fromScanned(address)
    val isValidAddress = if (looksLikeKnsDomain) knsResolvedAddress != null else isValidRawAddress

    // Sheets over the form, as iOS's AddContactView presents its QRScannerView.
    if (showScanner) {
        QrScannerSheet(
            onScanned = { scanned -> address = KaspaAddress.fromScanned(scanned) },
            onDismiss = { showScanner = false }
        )
    }

    scanningGroupRowId?.let { rowId ->
        key(rowId) {
            QrScannerSheet(
                onScanned = { scanned ->
                    groupAddressRows = groupAddressRows.map {
                        if (it.id == rowId) it.copy(text = KaspaAddress.fromScanned(scanned)) else it
                    }
                },
                onDismiss = { scanningGroupRowId = null }
            )
        }
    }

    // each member's quantum-safe key read ahead, so Create's fee counts their boxes (iOS AddContactView)
    LaunchedEffect(selectedMemberAddresses) {
        if (com.kachat.app.services.quantumsafe.QuantumSafe.sends) chatViewModel.prefetchQuantumSafeKeys(selectedMemberAddresses.toList())
    }
    val canCreateGroup = groupName.trim().isNotEmpty() && selectedMemberAddresses.isNotEmpty()
    var showCreateGroupConfirm by remember { mutableStateOf(false) }
    // The steps of creating the group, on their own half sheet, and the group just made, opened
    // when that sheet's Done is tapped (iOS AddContactView, owner 2026-11-24).
    var groupProgress by remember { mutableStateOf<com.kachat.app.models.GroupActionProgress?>(null) }
    var createdGroupId by remember { mutableStateOf<String?>(null) }
    // The app's panel (iOS b4ca4a7b `createGroupNote`, audit 2026-12-05-2 L18; a half sheet before):
    // the name, the members and the fee, then the progress of every step.
    if (showCreateGroupConfirm) {
        val k = selectedMemberAddresses.size
        val txCount = k + 1
        // a group that will be quantum-safe: every member's copy a box, the admin's own copy not (iOS 5.6)
        val boxes = if (chatViewModel.newGroupWouldBeQuantumSafe(selectedMemberAddresses.toList())) k else 0
        val fee = chatViewModel.estimateGroupControlTxFeeSompi(1600) * (txCount - boxes) +
            chatViewModel.estimateGroupControlTxFeeSompi(1600 + ChatViewModel.QUANTUM_SAFE_BOX_HEX_BYTES) * boxes
        val message = LocalContext.current.resources.getQuantityString(R.plurals.create_group_and_invite, k, groupName.trim(), k)
        val feeLine = stringResource(R.string.create_group_fee_estimate, com.kachat.app.repository.ChatRepository.formatKas(fee), KaspaUnit.symbol, txCount)
        com.kachat.app.ui.components.PanelQuestion(
            question = com.kachat.app.ui.components.PanelMenu.Question(stringResource(R.string.create_group), message + "\n\n" + feeLine),
            choices = listOf(
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.create), Icons.Default.Groups) {
                    createdGroupId = null
                    chatViewModel.createGroupChat(
                        groupName,
                        selectedMemberAddresses.toList(),
                        photoHex = groupPhotoHex,
                        onProgress = { groupProgress = it },
                    ) { groupId -> createdGroupId = groupId }
                },
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
            ),
            onDone = { showCreateGroupConfirm = false },
        )
    }
    groupProgress?.let { progress ->
        GroupActionProgressSheet(progress) {
            groupProgress = null
            createdGroupId?.let { groupId ->
                createdGroupId = null
                onGroupCreated(groupId)
            }
        }
    }

    Scaffold(
        containerColor = LocalAppColors.current.background,
        contentWindowInsets = if (onCancel != null) WindowInsets(0, 0, 0, 0) else ScaffoldDefaults.contentWindowInsets,
        topBar = {
            CenterAlignedTopAppBar(
                windowInsets = if (onCancel != null) WindowInsets(0, 0, 0, 0) else TopAppBarDefaults.windowInsets,
                title = {
                    Text(
                        if (isGroupMode) stringResource(R.string.chats_new_group_chat) else stringResource(R.string.create_chat),
                        color = LocalAppColors.current.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    SheetBarButton(stringResource(R.string.cancel), onClick = onCancel ?: onBack, modifier = Modifier.padding(start = 12.dp))
                },
                actions = {
                    if (isGroupMode) {
                        if (isCreatingGroup) {
                            com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(20.dp), color = KaspaTeal, strokeWidth = 2.dp)
                            Spacer(Modifier.width(28.dp))
                        } else {
                            SheetBarButton(
                                stringResource(R.string.create),
                                onClick = { showCreateGroupConfirm = true },
                                enabled = canCreateGroup,
                                modifier = Modifier.padding(end = 12.dp),
                            )
                        }
                    } else {
                        SheetBarButton(
                            stringResource(R.string.add),
                            modifier = Modifier.padding(end = 12.dp),
                            onClick = {
                                val resolvedAddress = effectiveAddress ?: return@SheetBarButton
                                // No name is captured: `ContactEntity.displayName` shows their
                                // KNS domain (then the short address) until the user renames
                                // them in Chat Info.
                                // Deliberate add: your own other account is allowed; only the
                                // account in use is refused, and the reason shows under the
                                // address field (it clears when the input changes) instead of
                                // the tap looking like it did nothing.
                                chatViewModel.addContact(
                                    rawAddress = resolvedAddress,
                                    name = null,
                                    deliberate = true,
                                ) { refusal ->
                                    if (refusal == null) {
                                        // Starting a chat accepts it; Private also keeps it from
                                        // ever carrying the inbox tag.
                                        chatViewModel.startChat(resolvedAddress, isPrivate = startPrivate)
                                        onChatCreated(resolvedAddress)
                                    } else {
                                        importErrorMessage = refusal
                                    }
                                }
                            },
                            enabled = isValidAddress,
                        )
                    }
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Spacer(modifier = Modifier.height(24.dp))

            if (isGroupMode) {
                GroupChatCreationFields(
                    groupName = groupName,
                    onGroupNameChange = { groupName = it },
                    membersExpanded = membersExpanded,
                    onMembersExpandedChange = { membersExpanded = it },
                    selectedMembers = selectedGroupMembers,
                    selectedAddresses = selectedMemberAddresses,
                    onToggleMember = { address ->
                        selectedMemberAddresses = if (selectedMemberAddresses.contains(address)) {
                            selectedMemberAddresses - address
                        } else if (selectedMemberAddresses.size < MAX_GROUP_MEMBERS) {
                            selectedMemberAddresses + address
                        } else selectedMemberAddresses
                    },
                    photo = groupPhoto,
                    onPickPhoto = { groupPhotoPicker.launch("image/*") },
                    addByAddress = {
                    // Add someone who is not in your contacts, by raw address or KNS domain. Reuses
                    // the screen-level `address` state, its KNS resolution, and the scanner/import.
                    com.kachat.app.ui.theme.IosPlainTextField(
                        value = address,
                        onValueChange = { address = it },
                        placeholder = stringResource(R.string.shell54_kaspa_qr_or_username),
                        modifier = Modifier.fillMaxWidth(),
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 17.sp),
                    )
                    if (looksLikeKnsDomain && isResolvingKns) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp), color = KaspaTeal, strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.shell54_looking_up_username), color = LocalAppColors.current.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else if (looksLikeKnsDomain && knsError != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Warning, contentDescription = null, tint = LocalAppColors.current.danger, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(knsError ?: "", color = LocalAppColors.current.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else if (isValidAddress) {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = LocalAppColors.current.success, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (looksLikeKnsDomain) stringResource(R.string.resolved_name, knsResolvedDomain ?: "") else stringResource(R.string.valid_address),
                                color = LocalAppColors.current.success,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (looksLikeKnsDomain) {
                            // the whole address it resolved to, then the same name elsewhere (iOS 6ac48a7)
                            MiddleEllipsisText(
                                knsResolvedAddress ?: "",
                                color = LocalAppColors.current.textSecondary,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                            )
                        }
                    } else if (!looksLikeKnsDomain && otherNetworkMessageRes != null) {
                        Spacer(Modifier.height(8.dp))
                        OtherNetworkAddressLine(otherNetworkMessageRes)
                    }

                    // Who you are about to add, as they will appear once added. A raw address tells
                    // you nothing about whether you typed the right one; a face and a domain do.
                    // Only for an address the app is confident about - a card flickering through
                    // wrong faces while you type would be worse than no card.
                    if (isValidAddress && effectiveAddress != null) {
                        val previewAddress = effectiveAddress
                        Spacer(Modifier.height(10.dp))
                        // the shared card: the domain typed, else the address's own .kachat name
                        AddressResolutionCard(address = previewAddress, domain = knsResolvedDomain.takeIf { looksLikeKnsDomain })
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = LocalAppColors.current.divider)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        CreateChatActionItem(ContactsIcon, stringResource(R.string.ab_address_book)) {
                            showGroupAddressBook = true
                        }
                        CreateChatActionItem(Icons.Default.ContentPaste, stringResource(R.string.paste)) {
                            clipboardManager.getText()?.text?.let { address = KaspaAddress.fromScanned(it) }
                        }
                        CreateChatActionItem(Icons.Default.QrCodeScanner, stringResource(R.string.scan_qr)) { showScanner = true }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    // iOS's .borderedProminent: a capsule at the small control height.
                    Button(
                        onClick = {
                            val resolved = effectiveAddress
                            if (resolved != null && isValidAddress && selectedMemberAddresses.size < MAX_GROUP_MEMBERS) {
                                selectedMemberAddresses = selectedMemberAddresses + resolved
                                address = ""
                            }
                        },
                        enabled = isValidAddress,
                        modifier = Modifier.fillMaxWidth().height(34.dp),
                        contentPadding = PaddingValues(0.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = KaspaTeal,
                            // black reads on the accent in Light and Dark (iOS 1c54aa68, audit 2026-12-10-3 L15)
                            contentColor = Color.Black,
                            disabledContainerColor = LocalAppColors.current.textPrimary.copy(alpha = 0.12f),
                            disabledContentColor = LocalAppColors.current.textTertiary,
                        )
                    ) {
                        Text(stringResource(R.string.add_to_group), fontSize = 17.sp)
                    }
                    },
                    errorMessage = createGroupError
                )

                Spacer(modifier = Modifier.height(32.dp))
                return@Column
            }

            // iOS: the Form section's header, in the secondary colour.
            Text(
                text = stringResource(R.string.address),
                color = LocalAppColors.current.textSecondary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(LocalAppColors.current.surface)
                    .padding(16.dp)
            ) {
                Text(
                    text = stringResource(R.string.names54_kaspa_address_or_username),
                    color = LocalAppColors.current.textSecondary,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                // Monospaced, placeholder included, as iOS's field is.
                com.kachat.app.ui.theme.IosPlainTextField(
                    value = address,
                    onValueChange = { address = it },
                    placeholder = stringResource(R.string.shell54_kaspa_qr_or_username),
                    modifier = Modifier.fillMaxWidth(),
                    textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 17.sp),
                )
                Spacer(Modifier.height(2.dp))
                
                if (looksLikeKnsDomain && isResolvingKns) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(14.dp), color = KaspaTeal, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.shell54_looking_up_username), color = LocalAppColors.current.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (looksLikeKnsDomain && knsError != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = LocalAppColors.current.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(knsError ?: "", color = LocalAppColors.current.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (looksLikeKnsDomain && knsResolvedAddress != null) {
                    // The domain it resolved, then the address it resolved TO - reading the whole
                    // address back is how you tell you typed the right name (iOS AddContactView).
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = LocalAppColors.current.success, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.resolved_name, knsResolvedDomain ?: address.trim()),
                            color = LocalAppColors.current.success,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = knsResolvedAddress ?: "",
                        color = LocalAppColors.current.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (isValidAddress) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = LocalAppColors.current.success,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.valid_address),
                            color = LocalAppColors.current.success,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                } else if (!looksLikeKnsDomain && otherNetworkMessageRes != null) {
                    OtherNetworkAddressLine(otherNetworkMessageRes)
                    Spacer(modifier = Modifier.height(16.dp))
                } else {
                    Spacer(modifier = Modifier.height(16.dp))
                }
                
                // Who you are about to chat with, as they will appear once the chat exists. A raw
                // address tells you nothing about whether you typed the right one; a face and a
                // domain do. Only for an address the app is confident about - a card flickering
                // through wrong faces while you type would be worse than no card. The same card
                // the group flow's add-by-address already shows, and iOS's contactPreviewCard.
                val previewAddress = effectiveAddress?.takeIf { isValidAddress && it.isNotBlank() }
                if (previewAddress != null) {
                    // the shared card: the domain typed, else the address's own .kachat name (iOS 6ac48a7)
                    AddressResolutionCard(address = previewAddress, domain = knsResolvedDomain.takeIf { looksLikeKnsDomain })
                    Spacer(modifier = Modifier.height(12.dp))
                }

                // The section's second row, under a divider as in iOS's Form.
                HorizontalDivider(color = LocalAppColors.current.divider)
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    CreateChatActionItem(ContactsIcon, stringResource(R.string.ab_address_book)) {
                        showAddressBookPicker = true
                    }
                    CreateChatActionItem(Icons.Default.ContentPaste, stringResource(R.string.paste)) {
                        clipboardManager.getText()?.text?.let { address = KaspaAddress.fromScanned(it) }
                    }
                    CreateChatActionItem(Icons.Default.QrCodeScanner, stringResource(R.string.scan_qr)) { showScanner = true }
                }

                importErrorMessage?.let { message ->
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = LocalAppColors.current.danger, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(message, color = LocalAppColors.current.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            
            Text(
                text = stringResource(R.string.names54_enter_address_or_username_example),
                color = LocalAppColors.current.textSecondary,
                style = MaterialTheme.typography.bodySmall
            )

            // Private: no first-contact signal at all (NO_HANDSHAKE_MESSAGING.md §3.1).
            if (!isGroupMode) {
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(LocalAppColors.current.surface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(R.string.private_chat),
                        color = LocalAppColors.current.textPrimary,
                        fontSize = 17.sp,
                        modifier = Modifier.weight(1f)
                    )
                    com.kachat.app.ui.theme.IosSwitch(checked = startPrivate, onCheckedChange = { startPrivate = it })
                }
                Text(
                    text = stringResource(if (startPrivate) R.string.private_chat_on_footer else R.string.private_chat_off_footer),
                    color = LocalAppColors.current.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
fun CreateChatActionItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.clickable { onClick() },
        verticalAlignment = Alignment.CenterVertically
    ) {
        // iOS's Label: the symbol, then the title at body size, regular weight.
        Icon(icon, null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, color = KaspaTeal, fontSize = 17.sp)
    }
}

private const val MAX_GROUP_MEMBERS = 50

/** One row in the group-member address list - supports both a raw Kaspa address and a KNS domain, resolved the same way the single-contact flow's address field does. */
data class GroupAddressRow(
    val id: String = java.util.UUID.randomUUID().toString(),
    val text: String = "",
    val resolvedAddress: String? = null,
    val isResolvingKns: Boolean = false,
    val knsError: String? = null
) {
    /** Trimmed, with an all-caps address lowercased (iOS 83806b3d `normalizedCase`). */
    val trimmedText: String get() = text.trim().let { if (KaspaAddress.hasAddressPrefix(it)) KaspaAddress.normalizedCase(it) else it }
    val looksLikeDomain: Boolean get() = com.kachat.app.services.NameServicesClient.looksLikeName(trimmedText)

    /** The actual address this row resolves to - resolved KNS owner address, or the raw typed/scanned address. Null while a domain hasn't resolved yet. */
    val effectiveAddress: String? get() = if (looksLikeDomain) resolvedAddress else trimmedText.ifEmpty { null }

    /**
     * Matches the single-contact flow's `isValidAddress` trust model exactly: a resolved KNS
     * domain is trusted outright (the KNS API is the source of truth for it), only a raw typed/
     * scanned/pasted address gets re-validated here. Re-running a resolved domain's address back
     * through `KaspaAddress.isValid` was the bug behind "KNS domains don't work in group mode" -
     * it isn't wrong exactly, but it's a stricter, redundant check the 1:1 flow deliberately
     * skips, and it was silently keeping "Add Address"/"Create" disabled even after a domain
     * resolved successfully.
     */
    val isValid: Boolean get() = if (looksLikeDomain) resolvedAddress != null else KaspaAddress.isValidOnActiveNetwork(trimmedText)
}

/** "This is a Testnet address. KaChat is on Mainnet." (or the reverse) under an address field:
 *  the other network's address is the same key on another chain, refused (iOS ce20e87). */
@Composable
private fun OtherNetworkAddressLine(messageRes: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.Cancel, contentDescription = null, tint = LocalAppColors.current.danger, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(messageRes), color = LocalAppColors.current.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * One collapsed drawer in New Group: a header row that toggles, and a body that appears under it.
 *
 * Matches the desktop client's Members / Contacts sections - same shape, same wording, same
 * collapsed-by-default behaviour.
 */
@Composable
private fun GroupDisclosure(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable { onToggle() }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        // iOS's DisclosureGroup: a chevron that turns down when open.
        Icon(
            if (expanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textPrimary,
        )
    }
    if (expanded) Column(content = content)
}

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun GroupChatCreationFields(
    groupName: String,
    onGroupNameChange: (String) -> Unit,
    /** The Members drawer - the caller opens it when the Address Book adds people. */
    membersExpanded: Boolean,
    onMembersExpandedChange: (Boolean) -> Unit,
    /** The current roster, sorted by name. */
    selectedMembers: List<GroupMemberCandidate>,
    selectedAddresses: Set<String>,
    onToggleMember: (String) -> Unit,
    photo: android.graphics.Bitmap?,
    onPickPhoto: () -> Unit,
    /** The "Add Members" entry: the Address Book button, and adding anyone by address. It lives
     *  at the call site because it reuses that screen's KNS resolution, scanner and clipboard
     *  state. */
    addByAddress: @Composable () -> Unit,
    errorMessage: String?
) {
    val colors = LocalAppColors.current

    // Photo beside the name, on one row - the two things that identify the group, together.
    SettingsFormSection(title = null, first = true) {
    Row(Modifier.padding(horizontal = 16.dp, vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(colors.textPrimary.copy(alpha = 0.06f))
                .clickable { onPickPhoto() },
            contentAlignment = Alignment.Center,
        ) {
            if (photo != null) {
                Image(
                    bitmap = photo.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        androidx.compose.material.icons.Icons.Outlined.PhotoCamera,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        stringResource(R.string.s561_add_photo),
                        color = colors.textSecondary,
                        fontSize = 9.sp,
                        textAlign = TextAlign.Center,
                        lineHeight = 10.sp,
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        com.kachat.app.ui.theme.IosPlainTextField(
            value = groupName,
            onValueChange = onGroupNameChange,
            placeholder = stringResource(R.string.group_name_2),
            modifier = Modifier.weight(1f),
            textStyle = LocalTextStyle.current.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
        )
    }
    }

    SettingsFormSection(title = null) {
    Text(
        text = stringResource(R.string.ab_members_intro),
        color = colors.textSecondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
    )
    SettingsDivider()

    // A collapsed drawer: the roster can run to dozens of rows, and open it would push the
    // address field below out of sight.
    GroupDisclosure(
        title = if (selectedAddresses.isEmpty()) stringResource(R.string.group_invite_members) else stringResource(R.string.group_info_members_count, selectedAddresses.size),
        expanded = membersExpanded,
        onToggle = { onMembersExpandedChange(!membersExpanded) },
    ) {
        if (selectedMembers.isEmpty()) {
            Text(
                stringResource(R.string.ab_members_empty),
                color = colors.textSecondary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            )
        } else {
            selectedMembers.forEach { candidate ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ContactAvatar(imageUrl = candidate.avatarUrl, fallbackText = candidate.name, size = 40.dp, address = candidate.address)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(candidate.name, color = colors.textPrimary, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(
                            text = KaspaAddress.shortDisplay(candidate.address),
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { onToggleMember(candidate.address) }, modifier = Modifier.size(28.dp)) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = stringResource(R.string.remove_from_group),
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }

    }

    // How members are added: several at once from the Address Book, or anyone by address,
    // domain, paste or QR.
    SettingsFormSection(title = stringResource(R.string.ab_add_members), footer = stringResource(R.string.names54_members_footer)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { addByAddress() }
    }

    errorMessage?.let { message ->
        Spacer(modifier = Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = LocalAppColors.current.danger, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(message, color = LocalAppColors.current.danger, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }

    Spacer(modifier = Modifier.height(32.dp))
}

/** One member of the group being created. */
data class GroupMemberCandidate(
    val address: String,
    val name: String,
    val avatarUrl: String?,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatInfoScreen(
    contactId: String,
    onBack: () -> Unit,
    chatViewModel: ChatViewModel = hiltViewModel(),
    walletViewModel: WalletViewModel = hiltViewModel(),
    /** Straight into this person's 1:1 thread - see the "Open Chat" row. */
    onOpenChat: (String) -> Unit = {},
    onNavigateToNotificationSettings: (String) -> Unit = {},
    /** The follow lists and their Follow buttons (iOS 2251f15c: `KaPostsFollowListView`, follows
     *  through `KaPostsView.toggleFollow`). */
    kaPostsViewModel: com.kachat.app.viewmodels.KaPostsViewModel = hiltViewModel(),
    /** Up over another sheet (the bell): closes that one, and this with it, when a row leaves for
     *  another tab (iOS 948c57ec `closeHost`). Null: this screen closes itself. */
    closeHost: (() -> Unit)? = null,
) {
    val conversationFlow = remember(contactId) { chatViewModel.conversationFlow(contactId) }
    val conversation by conversationFlow.collectAsState(initial = chatViewModel.getConversation(contactId))
    // Which section's half sheet is up.
    var infoSheet by remember { mutableStateOf<String?>(null) }

    // Remembered, so a recomposition doesn't restart the whole-history query.
    val messagesFlow = remember(contactId) { chatViewModel.getMessages(contactId) }
    val messages by messagesFlow.collectAsState(initial = emptyList())
    val myAddress by walletViewModel.address.collectAsState()
    // Your own profile link lands here too (iOS 95f50ca). It is you, not a contact: nothing to
    // rename, chat with, alias or notify, so only the rows that describe the address remain.
    val isSelf = myAddress?.equals(contactId, ignoreCase = true) == true
    // A KaChat bot's User Info is only its name and its address: nobody to share, call or manage
    // (iOS d1844582).
    val isBot = com.kachat.app.models.KaChatBot.isBot(contactId)
    val kaspaExplorer by chatViewModel.kaspaExplorer.collectAsState()
    val uriHandler = LocalUriHandler.current
    // nil hides the "Chess Stats" row entirely - only shown once this contact has actually played
    // at least one chess game (an always-visible "0W - 0L" on every contact who's never played
    // would just be clutter). See ChessGameEngine.record.
    val chessRecord = remember(messages, myAddress) {
        val address = myAddress ?: return@remember null
        val chessSourceMessages = messages.filter { mayHoldChess(it.plaintextBody) }.map {
            com.kachat.app.util.ChessGameEngine.SimpleChessSourceMessage(
                id = it.id,
                plaintextBody = it.plaintextBody,
                isOutgoing = it.direction == "sent",
                blockTimestamp = it.blockTimestamp,
                sendFailed = it.direction == "sent" && it.deliveryStatus == "failed"
            )
        }
        val hasChessHistory = chessSourceMessages.any { message ->
            val unwrapped = MessageReply.parseOrNull(message.plaintextBody)?.text ?: message.plaintextBody
            com.kachat.app.util.ChessMessage.parseOrNull(unwrapped) is com.kachat.app.util.ChessEnvelope.Invite
        }
        if (hasChessHistory) com.kachat.app.util.ChessGameEngine.record(chessSourceMessages, address, contactId) else null
    }
    // Identity is .kachat only (iOS e52357d; KNS left K on 2026-11-23, iOS 518fdc8c). The
    // address's .kachat label and profile: your own straight from the registry (the record you
    // saved), anyone else's through the names indexer once one is connected; without one, only
    // their name shows.
    val kachatRegistry = com.kachat.app.services.kachatnames.KachatNamesRegistry.shared
    val kachatRevision = kachatRegistry?.revision?.collectAsState()?.value
    var kachatLabel by remember(contactId) { mutableStateOf<String?>(null) }
    var kachatProfile by remember(contactId) { mutableStateOf<com.kachat.app.services.kachatnames.Profile?>(null) }
    LaunchedEffect(contactId, kachatRevision, isSelf) {
        val registry = kachatRegistry ?: return@LaunchedEffect
        registry.refreshIfStale(300_000)
        val identity = try {
            registry.identity(contactId)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        kachatLabel = identity?.label
        kachatProfile = (if (isSelf) registry.ownProfile(contactId)?.profile else null) ?: identity?.profile
    }
    // The .kachat profile's pieces, each looked up from its social link on this device.
    val kachatSocial = com.kachat.app.services.kachatnames.KachatSocialImageResolver.instance
    // This screen is a profile the person opened: its links may be looked up (iOS audit
    // 2026-11-21 #17, ChatInfoView `openedProfile`).
    LaunchedEffect(contactId, kachatSocial) { kachatSocial?.noteProfileOpened(contactId) }
    val kachatSocialEntries = kachatSocial?.takeIf { it.mayLookUp(contactId) }?.entries?.collectAsState()?.value
    LaunchedEffect(kachatProfile, kachatSocialEntries != null) {
        if (kachatSocialEntries == null) return@LaunchedEffect
        kachatProfile?.let { p -> listOf(p.avatar, p.banner, p.bio).forEach { kachatSocial?.refreshIfStale(it) } }
    }
    val kachatAvatar = kachatSocialEntries?.let { kachatSocial?.cached(kachatProfile?.avatar, it) }?.avatar
    val kachatBanner = kachatSocialEntries?.let { kachatSocial?.cached(kachatProfile?.banner, it) }?.banner
    val kachatBio = kachatSocialEntries?.let { kachatSocial?.cached(kachatProfile?.bio, it) }?.bio
    // Who they are, for the header and Show QR.
    val headerDisplayName = if (isSelf) {
        // Your own chatting address is who you are on chain - your .kachat name, else the
        // short address - never your alias or its Address Book name (iOS displayName(for:)).
        kachatLabel?.let(com.kachat.app.models.KachatNameLabel::display) ?: com.kachat.app.models.addressDisplayName(contactId)
    } else {
        conversation?.contact?.displayName ?: com.kachat.app.models.addressDisplayName(contactId)
    }
    // The address's active .kachat names, its primary (label) first.
    val kachatNames = run {
        val names = com.kachat.app.services.kachatnames.KachatNamesRegistry.cachedIdentityOf(contactId)?.names.orEmpty()
        val label = kachatLabel
        if (label == null || label !in names) names else listOf(label) + names.filter { it != label }
    }
    // The Address Book entry of this address (iOS 00767a4: "System Contact" became it).
    val addressBookEntries = rememberAddressBookEntries()
    val addressBookEntry = remember(addressBookEntries, contactId) { com.kachat.app.services.AddressBookManager.shared?.entry(contactId) }

    // Their KaPost key (null until found, or when they've never posted) and follow counts, for
    // the Profile-style header (iOS 2251f15c `loadFollowCounts`). Your own Following is the
    // follow list on this phone.
    var kaPostsPubkey by remember(contactId) { mutableStateOf<String?>(null) }
    var kaPostsFollowing by remember(contactId) { mutableStateOf<Int?>(null) }
    var kaPostsFollowers by remember(contactId) { mutableStateOf<Int?>(null) }
    /** The open follow list: true = Followers, false = Following. */
    var followListKind by remember(contactId) { mutableStateOf<Boolean?>(null) }
    val myKaPostsFollowing by kaPostsViewModel.following.collectAsState()
    val kaPostsContext = LocalContext.current
    // Posts switched off: the header doesn't draw the counts, so none is fetched (audit 2026-11-29 B4)
    val chatInfoPostsOn by com.kachat.app.ui.KaPostsFeature.enabled.collectAsState()
    LaunchedEffect(contactId, isSelf, chatInfoPostsOn) {
        if (isBot || !chatInfoPostsOn) return@LaunchedEffect
        val counts = UserInfoKaPosts.load(kaPostsContext, contactId, isSelf)
        // a look that finds nothing never undoes one that did (iOS 3404f8b7)
        counts.pubkey?.let { kaPostsPubkey = it }
        kaPostsFollowers = counts.followers
        if (!isSelf) kaPostsFollowing = counts.following
    }

    var contactName by remember(contactId) { mutableStateOf("") }
    // The name as the screen showed it: Save writes only when it changed, so looking at someone
    // (a room member) and tapping Save never makes them a contact (iOS 5d9bb760 `shownAlias`,
    // audit 2026-12-01 M6).
    var shownContactName by remember(contactId) { mutableStateOf("") }
    // Why a save didn't happen (the add was refused: one of your own accounts), for the alert.
    var saveRefusal by remember { mutableStateOf<String?>(null) }
    var asksToBlock by remember { mutableStateOf(false) }
    val chatRequests by chatViewModel.chatRequestState.collectAsState()
    val isChatBlocked = contactId.lowercase() in chatRequests.blocked
    val blockTitle = stringResource(R.string.pc_block_name, headerDisplayName)
    if (asksToBlock) {
        com.kachat.app.ui.components.PanelQuestion(
            question = com.kachat.app.ui.components.PanelMenu.Question(blockTitle, stringResource(R.string.s561_block_hint)),
            choices = listOf(
                com.kachat.app.ui.components.FloatingActionItem(blockTitle, androidx.compose.material.icons.Icons.Default.PanTool, isDestructive = true) {
                    kaPostsViewModel.block(contactId.lowercase())
                    IosToasts.show(com.kachat.app.util.tr(R.string.kpui_blocked_undo_toast), durationMs = IosToastDuration.LONG)
                },
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true),
            ),
            onDone = { asksToBlock = false },
        )
    }

    // Synchronize local state with database when it loads: the name you gave them, wherever you
    // gave it (the chat or the Address Book, iOS 2831fab).
    LaunchedEffect(contactId, conversation?.contact?.alias) {
        contactName = conversation?.contact?.alias?.takeIf { it.isNotBlank() }
            ?: com.kachat.app.services.AddressBookManager.shared?.entry(contactId)?.customName
            ?: ""
        shownContactName = contactName
    }


    val scrollState = rememberScrollState()
    val clipboardManager = LocalClipboardManager.current

    val context = LocalContext.current
    val infoHaptic = com.kachat.app.util.rememberHaptics()

    // Pair aliases (ported from iOS ChatInfoView): the deterministic aliases identifying
    // this conversation's messages on-chain. Receiving = the alias on messages this
    // contact sends me (what my sync watches - WalletManager.myDeterministicAlias, my
    // pubkey as HKDF context); Sending = the alias on my messages to them
    // (WalletManager.theirDeterministicAlias, their pubkey as context) - direction
    // semantics verified against ChatRepository.syncContextualMessages/
    // WalletService.sendKasiaMessage usage. Derived only on demand (tap), never at render.
    var revealedReceivingAlias by remember(contactId) { mutableStateOf<String?>(null) }
    var revealedSendingAlias by remember(contactId) { mutableStateOf<String?>(null) }

    @Composable
    fun AliasRow(label: String, revealed: String?, derive: () -> String?, onRevealed: (String?) -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (revealed != null) {
                        clipboardManager.setText(AnnotatedString(revealed))
                        IosToasts.show(context.getString(R.string.alias_copied))
                    } else {
                        val derived = derive()
                        if (derived != null) {
                            onRevealed(derived)
                        } else {
                            IosToasts.error(context.getString(R.string.alias_unavailable))
                        }
                    }
                }
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, color = LocalAppColors.current.textPrimary)
            if (revealed != null) {
                Text(
                    revealed,
                    color = LocalAppColors.current.textSecondary,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("••••••••••••", color = LocalAppColors.current.textSecondary)
                    Icon(Icons.Default.Visibility, contentDescription = stringResource(R.string.reveal), tint = KaspaTeal, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
    // iOS presents User Info as a sheet holding a Form: the grouped sheet palette (#1C1C1E behind
    // #2C2C2E cards in dark), rounded top corners 10 below the status bar, the screen behind it
    // dimmed - see IosSheetPage.
    // The Notifications choice, in the app's panel beside its row (iOS 4b37172c, owner 2026-12-05;
    // a half sheet before); the overlay over the page draws it.
    val notificationsMenu = remember { com.kachat.app.ui.components.PanelMenu() }
    // where the Notifications row is, in the window: the panel grows out of it
    val notificationsCardFrame = remember { arrayOf(androidx.compose.ui.geometry.Rect.Zero) }
    Box(Modifier.fillMaxSize()) {
    IosSheetPage(grouped = true) {
        // The sheet's inline bar: the title in headline, centred 38 below the sheet's top, its
        // buttons on 44pt glass capsules 16 in from each side. One screen for anyone's profile -
        // a chat header, a group roster row, a public chat sender, a chess player or a profile
        // link all open it, with the same title and the same rows (iOS 95c3760, 49cb2b6).
        Box(Modifier.fillMaxWidth().height(76.dp).padding(horizontal = 16.dp)) {
            if (!isSelf) {
                SheetBarButton(
                    text = stringResource(R.string.cancel),
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
            Text(
                stringResource(R.string.user_info),
                color = LocalAppColors.current.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 96.dp),
            )
            if (isSelf) {
                SheetBarButton(
                    text = stringResource(R.string.done),
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            } else if (userInfoComparableName(contactName, contactId) != userInfoComparableName(shownContactName, contactId)) {
                // only with something to save (iOS 948c57ec `hasChanges`, owner 2026-12-02); a name that is only
                // their address counts as none, so focusing it (which clears it) isn't a change (iOS 1e8a5e22, audit
                // 2026-12-06 L17)
                SheetBarButton(
                    text = stringResource(R.string.save),
                    onClick = {
                        val trimmedName = contactName.trim()
                        // Nothing changed, nothing written: Save on someone who isn't a contact
                        // (a room member) just closes (iOS 5d9bb760 `saveChanges`, audit
                        // 2026-12-01 M6). The notification choice is kept as it's picked.
                        if (userInfoComparableName(contactName, contactId) == userInfoComparableName(shownContactName, contactId)) {
                            onBack()
                        } else {
                            val ownAccountRefusal = context.getString(R.string.msg_own_account_not_saved)
                            chatViewModel.updateContactName(contactId, contactName) { saved ->
                                if (!saved) {
                                    // stays open, so the alert can say why
                                    saveRefusal = ownAccountRefusal
                                    return@updateContactName
                                }
                                shownContactName = contactName
                                // One name per person: the Address Book entry, if there is one,
                                // takes the same name - so clearing it here really clears it, and
                                // they go by their .kachat name or their address (iOS 2831fab).
                                val book = com.kachat.app.services.AddressBookManager.shared
                                val entry = book?.entry(contactId)
                                if (book != null && entry != null && entry.customName != trimmedName.ifEmpty { null }) {
                                    runCatching { book.save(entry.address, trimmedName, entry.note) }
                                }
                                onBack()
                            }
                        }
                    },
                    modifier = Modifier.align(Alignment.CenterEnd),
                )
            }
        }
        // iOS Form, measured on the iPhone: the first card 29 under the bar, 35 between
        // sections, 16 in from each side.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 16.dp)
                .verticalScroll(scrollState),
        ) {
            Spacer(Modifier.height(29.dp))

            // Laid out as Profile's header (owner, iOS 2251f15c): banner, avatar with See All Posts
            // beside it, the name (still editable, pencil and Save), follow counts that open the
            // lists, the bio, then Add as Contact and Share. The old big Share Profile button and
            // the Add to Contacts row are gone.
            val shareContext = LocalContext.current
            UserInfoProfileHeader(
                contactId = contactId,
                isSelf = isSelf,
                isBot = isBot,
                bannerUrl = kachatBanner,
                avatarUrl = kachatAvatar,
                bio = kachatBio,
                linktree = kachatProfile?.linktree,
                displayName = headerDisplayName,
                contactName = contactName,
                onContactNameChange = { contactName = it },
                followingCount = if (isSelf) myKaPostsFollowing.size else kaPostsFollowing,
                followersCount = kaPostsFollowers,
                followListsEnabled = isSelf || kaPostsPubkey != null,
                onOpenFollowList = { followListKind = it },
                // Their KaPost profile (posts and replies); yours is the Profile tab.
                onSeeAllPosts = {
                    if (closeHost != null) closeHost() else onBack()
                    KaPostsDeepLink.openProfile(contactId, myAddress)
                },
                savedContact = addressBookEntry != null,
                onEditContact = { infoSheet = "addressBook" },
                // This person's https profile link, the same link-only share your own Profile
                // uses: it previews with their name and avatar, opens a chat with them in KaChat,
                // and offers the download to anyone without the app.
                onShare = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, KaChatLink.profileWebUrl(contactId))
                        // Titles the share sheet only, as iOS's SharePreview does; not pasted.
                        putExtra(Intent.EXTRA_TITLE, conversation?.contact?.displayName ?: com.kachat.app.models.addressDisplayName(contactId))
                    }
                    runCatching { shareContext.startActivity(Intent.createChooser(send, null)) }
                },
            )

            // Copy Address, Show QR and View in Explorer, each its own row (iOS 709ab132
            // `addressRows`, owner 2026-12-02). [dividerAfter]: more rows follow them.
            val addressRows: @Composable (dividerAfter: Boolean) -> Unit = { dividerAfter ->
                InfoSectionCard(
                    title = stringResource(R.string.copy_address),
                    icon = Icons.Default.ContentCopy,
                    // it acts right here: no chevron
                    trailing = {},
                ) {
                    clipboardManager.setText(AnnotatedString(contactId))
                    // Plays iOS's Haptics.success() too.
                    showAddressCopiedToast(context, contactId)
                }
                InfoSectionCard(
                    title = stringResource(R.string.s709_show_qr),
                    icon = Icons.Default.QrCode,
                ) { infoSheet = "address" }
                InfoSectionCard(
                    title = stringResource(R.string.view_in_explorer),
                    icon = Icons.Default.Explore,
                    showDivider = dividerAfter,
                ) {
                    val url = kaspaExplorer.addressUrl(contactId)
                    // K's own Explorer is a tab: the bell under this screen goes too, or its page
                    // would open behind them
                    if (closeHost != null && com.kachat.app.services.explorer.ExplorerDeepLink.openIfLink(url)) closeHost()
                    else runCatching { uriHandler.openUri(url) }
                }
            }

            Spacer(Modifier.height(35.dp))
            if (isBot) {
                // A bot's screen has only these (iOS 709ab132), and its Share (iOS 63daa3ed).
                val botShareUrl = remember(contactId) { com.kachat.app.models.KaChatBot.bot(contactId)?.shareUrl }
                val botShareHaptic = com.kachat.app.util.rememberHaptics()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(LocalAppColors.current.surface)
                ) {
                    // the bot's link alone, copied: pasted in a chat or a post it's the bot's card (owner, 2026-12-10)
                    if (botShareUrl != null) InfoSectionCard(
                        title = stringResource(R.string.share),
                        icon = com.kachat.app.ui.theme.IosSymbols.SquareAndArrowUp,
                        // it acts right here: no chevron
                        trailing = {},
                    ) {
                        clipboardManager.setText(AnnotatedString(botShareUrl))
                        botShareHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        IosToasts.show(context.getString(R.string.copied_to_clipboard))
                    }
                    addressRows(false)
                }
            } else {
                // One grouped list, the way Settings lists things - each row opens a half sheet;
                // none of them navigates away. A Form section like the card above: full width
                // inside the 16 margins, 26pt corners.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(LocalAppColors.current.surface)
                ) {
                    // Straight into the 1:1 thread. This screen is reached as "User Info" from a
                    // group roster, where the person may be someone you have never messaged - and
                    // the only route to them was backing out and finding them on the chat list.
                    if (!isSelf) InfoSectionCard(
                        title = stringResource(R.string.open_chat),
                        icon = Icons.AutoMirrored.Filled.Chat,
                    ) {
                        // A group member may have no contact row yet.
                        chatViewModel.ensureContactExists(contactId)
                        onOpenChat(contactId)
                    }

                    // Your own User Info ends on its address or its names.
                    addressRows(true)

                    // The address's .kachat names (its identity): "Usernames" (iOS 2251f15c).
                    InfoSectionCard(
                        title = stringResource(R.string.shell54_usernames),
                        icon = Icons.Default.AlternateEmail,
                        enabled = kachatNames.isNotEmpty(),
                        showDivider = !isSelf,
                    ) { infoSheet = "kachatNames" }

                    // Per-contact settings: the chat's aliases and the notification choice (the
                    // Address Book entry is the header's Add as Contact now, iOS 2251f15c). None of
                    // them has anything to act on in your own User Info.
                    if (!isSelf) {
                        InfoSectionCard(
                            title = stringResource(R.string.aliases),
                            icon = Icons.Default.Tag,
                        ) { infoSheet = "aliases" }

                        // Incoming Notifications for this person: the default, Off, No Sound or Sound,
                        // the one in effect checked, in the app's panel beside the row (iOS 4b37172c
                        // `openNotificationsMenu`; a half sheet before). Takes effect as it's picked.
                        val notificationOverride = com.kachat.app.models.ContactNotificationMode
                            .fromName(conversation?.contact?.notificationOverride)
                        val notifSettings: com.kachat.app.viewmodels.SettingsViewModel = hiltViewModel()
                        val defaultNotificationsOn by notifSettings.notificationsEnabled.collectAsState()
                        val defaultSoundOn by notifSettings.notificationSoundEnabled.collectAsState()
                        val defaultMode = com.kachat.app.models.ContactNotificationMode.globalDefault(defaultNotificationsOn, defaultSoundOn)
                        // Written only when the choice changed (a room member's Default writes no
                        // contact), and a refused add (one of your own accounts) says so (iOS
                        // 5d9bb760 `applyNotificationMode`, audit 2026-12-01 M6).
                        val notificationRefusal = stringResource(R.string.msg_own_account_not_saved)
                        val pickNotificationMode: (com.kachat.app.models.ContactNotificationMode?) -> Unit = { mode ->
                            if (mode != notificationOverride) {
                                chatViewModel.updateContactNotificationOverride(contactId, mode) { saved ->
                                    if (!saved) saveRefusal = notificationRefusal
                                }
                            }
                        }
                        val notificationChoices: List<Pair<com.kachat.app.models.ContactNotificationMode?, com.kachat.app.ui.components.FloatingActionItem>> = listOf(
                            // iOS ChatInfoView: "Default (Sound)" - the row names what Default means now
                            null to com.kachat.app.ui.components.FloatingActionItem(
                                stringResource(R.string.notification_mode_default, stringResource(defaultMode.labelRes)), Icons.Default.Settings,
                            ) { pickNotificationMode(null) },
                            com.kachat.app.models.ContactNotificationMode.OFF to com.kachat.app.ui.components.FloatingActionItem(
                                stringResource(R.string.notification_mode_off), Icons.Outlined.NotificationsOff,
                            ) { pickNotificationMode(com.kachat.app.models.ContactNotificationMode.OFF) },
                            com.kachat.app.models.ContactNotificationMode.NO_SOUND to com.kachat.app.ui.components.FloatingActionItem(
                                stringResource(R.string.notification_mode_no_sound), Icons.Default.NotificationsNone,
                            ) { pickNotificationMode(com.kachat.app.models.ContactNotificationMode.NO_SOUND) },
                            com.kachat.app.models.ContactNotificationMode.SOUND to com.kachat.app.ui.components.FloatingActionItem(
                                stringResource(R.string.notification_mode_sound), Icons.AutoMirrored.Filled.VolumeUp,
                            ) { pickNotificationMode(com.kachat.app.models.ContactNotificationMode.SOUND) },
                        )
                        Box(
                            Modifier.onGloballyPositioned {
                                val at = it.positionInWindow()
                                notificationsCardFrame[0] = androidx.compose.ui.geometry.Rect(
                                    at.x, at.y, at.x + it.size.width, at.y + it.size.height,
                                )
                            }
                        ) {
                            InfoSectionCard(
                                title = stringResource(R.string.notifications),
                                icon = if (notificationOverride == com.kachat.app.models.ContactNotificationMode.OFF) {
                                    Icons.Outlined.NotificationsOff
                                } else {
                                    Icons.Default.NotificationsNone
                                },
                            ) {
                                infoHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                notificationsMenu.open(
                                    notificationChoices.map { it.second },
                                    notificationChoices.indexOfFirst { it.first == notificationOverride }.takeIf { it >= 0 },
                                    notificationsCardFrame[0],
                                    com.kachat.app.ui.components.PanelMenu.Placement.CARD,
                                )
                            }
                        }

                        // the one block: private messages, posts and rooms (iOS 38e3570e, audit 2026-12-28 M2)
                        InfoSectionCard(
                            title = if (isChatBlocked) stringResource(R.string.l53_unblock) else blockTitle,
                            icon = androidx.compose.material.icons.Icons.Default.PanTool,
                            showDivider = false,
                            trailing = {},
                        ) {
                            if (isChatBlocked) {
                                infoHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                kaPostsViewModel.unblock(contactId)
                            } else {
                                asksToBlock = true
                            }
                        }
                    }
                }

                // iOS infoSection: on the page now, not behind a row.
                if (!isSelf) {
                    Spacer(Modifier.height(35.dp))
                    SettingsSection(title = stringResource(R.string.info)) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            val addedDate = remember(conversation) {
                                conversation?.contact?.addedAt?.let {
                                    // iOS Text(_, style: .date): the locale's long date.
                                    java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG, java.util.Locale.getDefault()).format(java.util.Date(it))
                                } ?: context.getString(R.string.unknown)
                            }

                            val lastMessageTime = remember(messages) {
                                messages.firstOrNull()?.blockTimestamp?.let {
                                    val diff = System.currentTimeMillis() - it
                                    val hours = diff / (1000 * 60 * 60)
                                    val minutes = (diff / (1000 * 60)) % 60
                                    val days = hours / 24
                                    when {
                                        days > 0 -> if (days == 1L) context.getString(R.string.one_day_ago) else context.getString(R.string.n_days_ago, days)
                                        hours > 0 -> context.getString(R.string.hr_min, hours, minutes)
                                        else -> context.getString(R.string.min, minutes)
                                    }
                                }
                            }

                            // whether this chat is quantum-safe (QuantumSafeViews.kt, iOS ChatInfoView); a tap says how it works
                            val quantumSafeDeps = rememberQuantumSafeDeps()
                            val quantumSafeTick by com.kachat.app.services.quantumsafe.QuantumSafeLedger.changes.collectAsState()
                            val encryptionStatus = remember(contactId, quantumSafeTick, messages) {
                                QuantumSafeChatStatus.of(contactId, quantumSafeDeps.quantumSafeKeys())
                            }
                            var showQuantumSafeInfo by remember { mutableStateOf(false) }
                            if (showQuantumSafeInfo) QuantumSafeChatsSheet(onDismiss = { showQuantumSafeInfo = false })
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { showQuantumSafeInfo = true },
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(stringResource(R.string.qs56_encryption), color = LocalAppColors.current.textPrimary)
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    stringResource(encryptionStatus.labelRes), color = LocalAppColors.current.textSecondary,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.weight(1f),
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = LocalAppColors.current.divider)
                            Spacer(Modifier.height(12.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(stringResource(R.string.added), color = LocalAppColors.current.textPrimary)
                                Text(addedDate, color = LocalAppColors.current.textSecondary)
                            }
                            if (lastMessageTime != null) {
                                Spacer(Modifier.height(12.dp))
                                HorizontalDivider(color = LocalAppColors.current.divider)
                                Spacer(Modifier.height(12.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(stringResource(R.string.last_message), color = LocalAppColors.current.textPrimary)
                                    Text(lastMessageTime, color = LocalAppColors.current.textSecondary)
                                }
                            }
                            if (chessRecord != null) {
                                Spacer(Modifier.height(12.dp))
                                HorizontalDivider(color = LocalAppColors.current.divider)
                                Spacer(Modifier.height(12.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(stringResource(R.string.chess_stats), color = LocalAppColors.current.textPrimary)
                                    Text("${chessRecord.first}W - ${chessRecord.second}L", color = LocalAppColors.current.textSecondary)
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            HorizontalDivider(color = LocalAppColors.current.divider)
                            Spacer(Modifier.height(16.dp))

                            // iOS: the three counts, a 32-high divider between each.
                            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    InfoStatItem(label = stringResource(R.string.sent), value = messages.count { it.direction == "sent" }.toString())
                                }
                                Box(Modifier.width(1.dp).height(32.dp).background(LocalAppColors.current.divider))
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    InfoStatItem(label = stringResource(R.string.payment_received), value = messages.count { it.direction == "received" }.toString())
                                }
                                Box(Modifier.width(1.dp).height(32.dp).background(LocalAppColors.current.divider))
                                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                    InfoStatItem(label = stringResource(R.string.total), value = messages.size.toString())
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(100.dp))
        }
    }
    // the Notifications choice's panel, over the page (iOS 4b37172c)
    com.kachat.app.ui.components.PanelMenuOverlay(notificationsMenu)
    }

    // Every section's half sheet, declared here so each can close over the locals the
    // screen builds above - AliasRow and the reveal state among them.

            if (infoSheet == "address") {
                // Show QR: the QR screen everything else in K uses, as on their Posts profile (iOS
                // 709ab132 `addressSheet`, owner 2026-12-02). Tap anywhere to copy.
                QrPageSheet(onDismiss = { infoSheet = null }, white = false) {
                    AddressReceivePage(dismiss = QrPageDismiss.DONE, onDismiss = { infoSheet = null }) {
                        AddressReceiveView(
                            title = headerDisplayName,
                            address = contactId,
                            addressLabel = com.kachat.app.services.accountString(R.string.chatting_address),
                            privacyNote = if (isSelf) ReceiveNotes.chattingAddress() else null,
                            notes = listOf(ReceiveNotes.kaspaAndKusdt()),
                            icon = { ContactAvatar(imageUrl = null, fallbackText = "", size = 30.dp, address = contactId) },
                        )
                    }
                }
            }

            // The address's .kachat names (testnet), its primary one marked (iOS e52357d): iOS's
            // List under the inline title "Usernames" (iOS 2251f15c); a long press copies a name.
            if (infoSheet == "kachatNames") {
                IosInlineListSheet(
                    title = stringResource(R.string.shell54_usernames),
                    onDismiss = { infoSheet = null },
                ) {
                    kachatNames.forEachIndexed { index, name ->
                        val full = "$name.kachat"
                        if (index > 0) IosListRowDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .combinedClickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {},
                                    onLongClick = {
                                        clipboardManager.setText(AnnotatedString(full))
                                        infoHaptic(com.kachat.app.util.IosHaptic.SUCCESS)
                                        IosToasts.show(context.getString(R.string.field_copied_to_clipboard, context.getString(R.string.domain_label)))
                                    },
                                )
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Shown bare (iOS 522fd9f4); the copy above keeps the ending.
                            Text(
                                com.kachat.app.models.KachatNameLabel.display(name),
                                color = LocalAppColors.current.textPrimary,
                                fontSize = 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (name == kachatLabel) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    stringResource(R.string.primary),
                                    color = KaspaTeal,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                            // Set as Name: puts this .kachat name, bare ("alice", never the
                            // ending: owner, iOS 522fd9f4), in this screen's name field. Nothing is
                            // saved until Save; Cancel leaves their name as it was. Shown as set
                            // once the field holds it (iOS 413f6d6d).
                            if (!isSelf && !isBot) {
                                if (contactName.trim() == name) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Icon(Icons.Default.Check, contentDescription = null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(14.dp))
                                        Text(stringResource(R.string.their_name), color = LocalAppColors.current.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                } else {
                                    Text(
                                        stringResource(R.string.set_as_name),
                                        color = KaspaTeal,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(KaspaTeal.copy(alpha = 0.15f))
                                            .clickable {
                                                infoHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                                contactName = name
                                                infoSheet = null
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (infoSheet == "aliases") {
                ActionSheetContainer(
                    title = stringResource(R.string.aliases),
                    subtitle = null,
                    onDismiss = { infoSheet = null },
                ) {
                        AliasRow(
                            label = stringResource(R.string.receiving_alias),
                            revealed = revealedReceivingAlias,
                            derive = { chatViewModel.deriveReceivingAlias(contactId) },
                            onRevealed = { revealedReceivingAlias = it }
                        )
                        SettingsDivider()
                        AliasRow(
                            label = stringResource(R.string.sending_alias),
                            revealed = revealedSendingAlias,
                            derive = { chatViewModel.deriveSendingAlias(contactId) },
                            onRevealed = { revealedSendingAlias = it }
                        )
                }
            }

            if (infoSheet == "addressBook") {
                val savedToast = stringResource(R.string.ab_saved_toast)
                val removedToast = stringResource(R.string.ab_removed_toast)
                AddressBookEntryEditor(
                    address = contactId,
                    // the name in this screen's field, saved or just typed (iOS 413f6d6d)
                    presetName = contactName.trim().takeIf { it.isNotEmpty() },
                    onDone = { result ->
                        // The editor gave them a name (or took it away) on the chat and the entry.
                        // Take it here too, or this screen's Save would write its older name back
                        // over both (iOS 413f6d6d).
                        // Saved: the chat now goes by the entry's name (applyNameToChat). Removed:
                        // the chat keeps the name it had.
                        contactName = if (result == AddressBookEditResult.SAVED) {
                            com.kachat.app.services.AddressBookManager.shared?.entry(contactId)?.customName ?: ""
                        } else {
                            conversation?.contact?.alias?.trim()?.takeIf { it.isNotEmpty() } ?: ""
                        }
                        // saved there: nothing left for this screen's Save to write (iOS 5d9bb760)
                        shownContactName = contactName
                        IosToasts.show(if (result == AddressBookEditResult.SAVED) savedToast else removedToast)
                    },
                    onDismiss = { infoSheet = null },
                )
            }

            // The Notifications choice is the app's panel beside its row now (iOS 4b37172c).

            // Why Save (or a notification choice) wasn't kept: one of your own accounts is never a
            // contact (iOS 5d9bb760 "Not Saved", audit 2026-12-01 M6).
            // The app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-6 UI4).
            com.kachat.app.ui.components.PanelNotice(stringResource(R.string.msg_not_saved), saveRefusal) { saveRefusal = null }

            // The header's Following / Followers (iOS 2251f15c `KaPostsFollowListView`): your own
            // list when this is you (null = the signed-in account's), else theirs by their key.
            // Follow buttons on it go through KaPostsViewModel.toggleFollow.
            followListKind?.let { followers ->
                KaPostsFollowListOverlay(
                    followers = followers,
                    viewModel = kaPostsViewModel,
                    onClose = { followListKind = null },
                    targetPubkey = if (isSelf) null else kaPostsPubkey,
                )
            }

}

/** Reached from Chat Info's "Incoming Notifications" row — a selectable list of [ContactNotificationMode]s for this one contact, matching [KaspaExplorerSettingsScreen]'s picker pattern (a null override shows as "Default", the first row, rather than one of the enum's own cases). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ContactNotificationSettingsScreen(contactId: String, onBack: () -> Unit, chatViewModel: ChatViewModel = hiltViewModel()) {
    val conversation = chatViewModel.conversations.collectAsState().value.find { it.contact.id == contactId }
    val notificationOverride = com.kachat.app.models.ContactNotificationMode.fromName(conversation?.contact?.notificationOverride)

    Scaffold(
        containerColor = LocalAppColors.current.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.incoming_notifications), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    SheetBarBackButton(onClick = onBack, modifier = Modifier.padding(start = 12.dp))
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = LocalAppColors.current.background)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(24.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            Text(
                stringResource(R.string.default_follows_settings_notifications_off_disables),
                color = LocalAppColors.current.textSecondary,
                style = MaterialTheme.typography.bodySmall
            )

            SettingsSection(title = stringResource(R.string.incoming_notifications)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { chatViewModel.updateContactNotificationOverride(contactId, null) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.default_option), color = LocalAppColors.current.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (notificationOverride == null) {
                        Icon(Icons.Default.Check, null, tint = KaspaTeal)
                    }
                }
                com.kachat.app.models.ContactNotificationMode.entries.forEach { mode ->
                    SettingsDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { chatViewModel.updateContactNotificationOverride(contactId, mode) }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(stringResource(mode.labelRes), color = LocalAppColors.current.textPrimary, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        if (notificationOverride == mode) {
                            Icon(Icons.Default.Check, null, tint = KaspaTeal)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun InfoStatItem(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(label, color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
    }
}

/**
 * One Chat Info section, as a card that opens its half sheet. Mirrors iOS's `infoCard`.
 *
 * Title only - the contents belong in the sheet, and a trailing value on every row turned the
 * list back into the dense screen the cards were meant to replace.
 */
@Composable
private fun InfoSectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    /** Divider under the row - omitted on the last one in a group. */
    showDivider: Boolean = true,
    /** Dimmed and not tappable when there is nothing to open (iOS `.disabled`). */
    enabled: Boolean = true,
    /** Shown at the end in place of the chevron, for a row that acts rather than opens. */
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    // iOS infoCard in a Form: 52 tall, 16 in from each edge; the 16pt semibold symbol in the
    // accent colour centred in a 26 frame, the body title 12 after it, the caption chevron
    // trailing. The separator starts under the title (16 + 26 + 12).
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = enabled) { onClick() }
                .alpha(if (enabled) 1f else 0.4f)
                .heightIn(min = 52.dp)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(title, color = colors.textPrimary, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            if (trailing != null) {
                trailing()
            } else {
                ChatChevronGlyph(height = 11.dp, stroke = 1.6.dp)
            }
        }
        if (showDivider) {
            HorizontalDivider(
                modifier = Modifier.padding(start = 54.dp),
                color = colors.divider,
            )
        }
    }
}

/**
 * The chat's header: a large avatar sitting over a capsule holding the name, as one tappable
 * target into Chat Info. Mirrors iOS's `chatTitleChip`.
 *
 * Rendered below the app bar, not inside it - at this size it is far taller than a title slot is
 * given, which is what drew the avatar clipped at the top until the bar re-laid out.
 */
@Composable
private fun ChatHeaderCard(
    imageUrl: String?,
    fallbackText: String,
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** The contact's address: on testnet the avatar is its .kachat one ([ContactAvatar]). */
    address: String? = null,
    /** The chat has its quantum-safe key: a shield beside the name (iOS ChatDetailView). */
    quantumSafe: Boolean = false,
) {
    ChatHeaderChipLayout(name = name, onClick = onClick, modifier = modifier, quantumSafe = quantumSafe) {
        ContactAvatar(
            imageUrl = imageUrl,
            fallbackText = fallbackText,
            size = CHAT_HEADER_CHIP_AVATAR,
            address = address,
        )
    }
}

/** The photo over a chat header's name pill: 60, as Messages (iOS, owner 2026-11-24; was 46). */
internal val CHAT_HEADER_CHIP_AVATAR = 60.dp

/**
 * iOS `chatTitleChip` (1:1), `groupTitleChip` and `PublicChatRoomTitleChip`: a 60pt avatar
 * ([CHAT_HEADER_CHIP_AVATAR]) drawn over the top of a slim capsule holding the name (subheadline
 * semibold) and a caption2 semibold chevron in secondary at 60% - VStack(spacing: -5), the capsule
 * padded 14 either side, 10 above and 8 below, on an ultra-thin material with a 0.5 hairline of
 * primary at 12% and a soft shadow (Messages' header, owner 2026-11-24). The avatar's top sits
 * level with the bar's back disc, 2 lower ([ChatNavBar] puts that disc 4 below the status bar).
 */
@Composable
internal fun ChatHeaderChipLayout(
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    quantumSafe: Boolean = false,
    avatar: @Composable () -> Unit,
) {
    val colors = LocalAppColors.current
    val pillShape = RoundedCornerShape(percent = 50)
    // iOS `ChatHeaderChipButtonStyle` (2026-11-24): the chip dims to 0.6 and shrinks to 0.96
    // under the finger, over 0.12 s, and a tap plays the selection tick, so a press that landed
    // is felt at once.
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressAlpha by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.6f else 1f, androidx.compose.animation.core.tween(120), label = "chipPressAlpha",
    )
    val pressScale by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.96f else 1f, androidx.compose.animation.core.tween(120), label = "chipPressScale",
    )
    val view = androidx.compose.ui.platform.LocalView.current
    // Wraps its content - NOT fillMaxWidth. Filling the width put a full-width tap target over
    // the whole bar row, so the back button and the trailing buttons sat underneath it and
    // tapping either one opened Chat Info instead.
    Column(
        modifier = modifier
            .graphicsLayer {
                alpha = pressAlpha
                scaleX = pressScale
                scaleY = pressScale
            }
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    com.kachat.app.util.Haptics.perform(view, com.kachat.app.util.IosHaptic.SELECTION)
                    onClick()
                },
            )
            .padding(top = 6.dp, bottom = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(contentAlignment = Alignment.TopCenter) {
            // The capsule tucks 5 under the avatar (VStack(spacing: -5)) - offset by the avatar
            // less that overlap, then padded back out at the top so the name still clears it.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .padding(top = CHAT_HEADER_CHIP_AVATAR - 5.dp)
                    .iosShadow(100.dp, Color.Black.copy(alpha = 0.10f), 6.dp, 2.dp)
                    .clip(pillShape)
                    // .ultraThinMaterial as it reads over the thread (sampled on the iPhone:
                    // #202020 on black); a solid stand-in, as Android cannot blur what lies under.
                    .background(if (colors.isDark) Color(0xFF202020) else com.kachat.app.ui.theme.IosRegularMaterialLight)
                    .border(0.5.dp, colors.textPrimary.copy(alpha = 0.12f), pillShape)
                    // Messages' header (iOS, owner 2026-11-24): a slim pill tucked just under a
                    // big photo
                    .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 8.dp),
            ) {
                Text(
                    name,
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (quantumSafe) QuantumSafeHeaderShield()
                // SF chevron.right at caption2 semibold in secondary at 60%: about 6 x 10.
                ChatChevronGlyph(height = 10.dp, stroke = 1.6.dp, alpha = 0.6f)
            }
            avatar()
        }
    }
}

/** SF Symbols' chevron.right drawn as a thin open chevron of the given glyph [height], in
 *  secondary grey - the Material arrow carries padding iOS's glyph does not. */
@Composable
internal fun ChatChevronGlyph(height: Dp, stroke: Dp, alpha: Float = 1f) {
    val color = LocalAppColors.current.textSecondary.copy(alpha = LocalAppColors.current.textSecondary.alpha * alpha)
    // chevron.right flips in right-to-left languages, as the SF Symbol does.
    androidx.compose.foundation.Canvas(modifier = Modifier.size(width = height * 0.58f, height = height).mirrorInRtl()) {
        val inset = stroke.toPx() / 2f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(inset, inset)
            lineTo(size.width - inset, size.height / 2f)
            lineTo(inset, size.height - inset)
        }
        drawPath(
            path,
            color = color,
            style = Stroke(width = stroke.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round),
        )
    }
}

/**
 * A chat thread's navigation bar (iOS ChatDetailView / GroupChatDetailView on iOS 26): Back on a
 * 44pt glass disc 16 in from the leading edge, the [trailing] glass 16 in from the other, just
 * below the status bar. The header chip rides over the middle of the same row.
 */
@Composable
internal fun ChatNavBar(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Not while a reply is written: only the X ends it (iOS 0cfb9cd4). */
    showsBack: Boolean = true,
    /** The composer has the keyboard: iOS's Back is the accent colour then. Read only at the arrow. */
    typing: State<Boolean>? = null,
    trailing: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showsBack) ToolbarGlassGroup {
            ToolbarIconButton(Icons.Filled.ArrowBackIosNew, stringResource(R.string.back), onBack, iconSize = 20.dp, tint = if (typing?.value == true) KaspaTeal else LocalAppColors.current.textPrimary)
        }
        Spacer(Modifier.weight(1f))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = trailing,
        )
    }
}

/**
 * The pill between days' worth of messages (iOS `daySeparator`): caption2 semibold, padded 10
 * by 5, in a capsule of systemGray6 - or, for Today, the accent at 12% with accent text - edged
 * by a 0.5 hairline of primary at 6%. iOS gives it 10 above and 2 below inside a list spaced 8;
 * the caller passes the padding that lands it there in its own list.
 */
@Composable
internal fun ChatDaySeparator(timestamp: Long, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val isToday = ChatTimeFormat.isSameDay(timestamp, System.currentTimeMillis())
    val label = ChatTimeFormat.formatDateDivider(timestamp, stringResource(R.string.chat_day_today), stringResource(R.string.chat_day_yesterday))
    val shape = RoundedCornerShape(percent = 50)
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            label,
            color = if (isToday) KaspaTeal else colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(shape)
                .background(
                    when {
                        isToday -> KaspaTeal.copy(alpha = 0.12f)
                        // systemGray6
                        colors.isDark -> Color(0xFF1C1C1E)
                        else -> Color(0xFFF2F2F7)
                    }
                )
                .border(0.5.dp, colors.textPrimary.copy(alpha = 0.06f), shape)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

/**
 * The inside of the composer's text bubble (iOS `inputField`): the ComposerTextView's body text
 * padded 12 by 8 - one line makes the bubble 38 tall - with the "Message" placeholder in
 * placeholderText. The bubble itself is the field's modifier: [chatComposerFieldModifier].
 */
@Composable
internal fun ChatComposerFieldDecoration(
    showPlaceholder: Boolean,
    /** Beside the text, on its last line, inside the bubble: the emoji button (iOS d1844582). */
    trailing: (@Composable () -> Unit)? = null,
    /** What the field holds: a message sent from it flies from its text (iOS 7e0a520b `SendFlight`). */
    text: String? = null,
    /** Over the text, inside the bubble: a staged payment's or kUSDT's card (iOS 7d3fc478 `inputField`). */
    top: (@Composable () -> Unit)? = null,
    /** "Reply" while one is written (iOS 0cfb9cd4); null: "Message". */
    placeholder: String? = null,
    innerTextField: @Composable () -> Unit,
) {
    if (top != null) {
        Column(Modifier.padding(top = 8.dp)) {
            Box(Modifier.padding(horizontal = 8.dp)) { top() }
            ChatComposerFieldDecoration(showPlaceholder, trailing, text, null, placeholder, innerTextField)
        }
        return
    }
    Row(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // At least the button's height, so one line of text sits level with it.
        Box(modifier = Modifier.weight(1f).heightIn(min = if (trailing != null) 28.dp else 0.dp), contentAlignment = Alignment.CenterStart) {
            // once the bubble has lifted off it (iOS 7e0a520b)
            val placeholderAlpha = com.kachat.app.ui.components.rememberComposerPlaceholderAlpha(text)
            if (showPlaceholder) {
                Text(
                    placeholder ?: stringResource(R.string.message),
                    color = LocalAppColors.current.textTertiary,
                    style = chatComposerTextStyle(),
                    maxLines = 1,
                    modifier = Modifier.graphicsLayer { alpha = placeholderAlpha() },
                )
            }
            if (text != null) {
                Box(Modifier.sendFlightField(text)) { innerTextField() }
            } else {
                innerTextField()
            }
        }
        trailing?.invoke()
    }
}

/** The composer's text: body, 17 on a 22 line. */
@Composable
internal fun chatComposerTextStyle(): androidx.compose.ui.text.TextStyle =
    MaterialTheme.typography.bodyLarge.copy(fontSize = 17.sp, color = LocalAppColors.current.textPrimary)

/** The composer's text bubble: iOS glassBackground(cornerRadius: 20). */
@Composable
internal fun Modifier.chatComposerFieldModifier(): Modifier = this.iosGlass(cornerRadius = 20.dp)

/** The composer's "+" (iOS composerPlusMenu / plusMenu): a title3 plus in the accent colour on
 *  a 44 x 44 glassBackground(cornerRadius: 14). It opens the action button's panel above it (iOS
 *  1de489f0): tap it, or hold it, slide to a choice and let go. [onOpen] puts the keyboard down first. */
@Composable
internal fun ChatComposerPlusButton(
    menu: com.kachat.app.ui.components.PanelMenu,
    onOpen: () -> Unit,
    items: List<com.kachat.app.ui.components.FloatingActionItem>,
) {
    val label = stringResource(R.string.composer_more_options)
    // A row's line changed while the panel is up (Send Dollars' balance came in): the open panel's rows
    // are drawn again (iOS b4ca4a7b `PanelMenu.refresh`, audit 2026-12-05-2 M10).
    val latestItems by rememberUpdatedState(items)
    val rowLines = items.flatMap { item -> listOf(item.hint) + item.next.orEmpty().map { it.hint } }
    LaunchedEffect(rowLines) { menu.refresh(latestItems) }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .panelMenuPress(menu, com.kachat.app.ui.components.PanelMenu.Placement.ABOVE, label = label, onOpen = onOpen) { items }
            .size(44.dp)
            .iosGlass(cornerRadius = 14.dp),
    ) {
        Icon(Icons.Default.Add, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(26.dp))
    }
}

/** Play Chess' time controls, in the + panel itself (iOS 345a03c3 `chessItems`). Casual starts with none:
 *  the invite then leaves the clock's fields out, which is the exact legacy wire shape, so casual games
 *  with older contacts stay byte-compatible. */
@Composable
private fun chessTimeControlItems(start: (minutes: Int?, increment: Int?) -> Unit): List<com.kachat.app.ui.components.FloatingActionItem> =
    listOf(
        com.kachat.app.ui.components.FloatingActionItem(
            stringResource(R.string.chess_tc_3_2_blitz), Icons.Default.Timer, stringResource(R.string.chess_tc_3_2_subtitle),
            startsGroup = true, showsHint = true,
        ) { start(3, 2) },
        com.kachat.app.ui.components.FloatingActionItem(
            stringResource(R.string.chess_tc_2_1_bullet), Icons.Default.Timer, stringResource(R.string.chess_tc_2_1_subtitle),
            showsHint = true,
        ) { start(2, 1) },
        com.kachat.app.ui.components.FloatingActionItem(
            stringResource(R.string.chess_tc_1_1_bullet), Icons.Default.Timer, stringResource(R.string.chess_tc_1_1_subtitle),
            showsHint = true,
        ) { start(1, 1) },
        com.kachat.app.ui.components.FloatingActionItem(
            stringResource(R.string.chess_tc_casual), Icons.Default.Apps, stringResource(R.string.chess_tc_no_timer),
            isChess = true, showsHint = true,
        ) { start(null, null) },
    )

/** One selectable value inside a half sheet - the picker rows that used to be a pushed screen. */
@Composable
private fun SheetChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = colors.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = KaspaTeal)
    }
}
