package com.kachat.app.ui.screens.covenants

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DoNotTouch
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoveToInbox
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.PersonAdd
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.R
import com.kachat.app.services.covenants.GiftAskLink
import com.kachat.app.services.covenants.GiftRequestAsker
import com.kachat.app.services.covenants.GiftRequestCountdown
import com.kachat.app.services.covenants.GiftRequestException
import com.kachat.app.services.covenants.GiftRequestManager
import com.kachat.app.services.covenants.GiftRequestNote
import com.kachat.app.services.covenants.GiftRequestPhone
import com.kachat.app.services.covenants.GiftRequestPot
import com.kachat.app.services.covenants.GiftRequests
import com.kachat.app.services.covenants.KaspaGiftManager
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.ActionSheetRow
import com.kachat.app.ui.screens.ContactAvatar
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KaChatLinkRef
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import com.kachat.app.ui.screens.SwipeAction
import com.kachat.app.ui.screens.SwipeActionsRow
import com.kachat.app.ui.screens.openKaChatLink
import com.kachat.app.ui.screens.qrScreenBackground
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosShadow
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.GiftRequestViewModel
import com.kachat.app.viewmodels.KaspaGiftViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.BreakIterator
import java.text.NumberFormat
import java.util.Locale

// Gift Requests (iOS b4ca4a7b GiftRequestViews.swift): a permanent link to ask for a gift, on a request pot covenant
// (GiftRequestPot.kt is the contract and its transactions). The owner's side is Kaspa Gifts > Gift Requests; the newcomer's
// is the link tapped ([GiftAskContent]), a Welcome Guide step for a new account.

/** Gift Requests' pages (iOS `GiftRequestsView.Page`): [LINK] is the one Kaspa Gifts opens, a square for each list. */
enum class GiftRequestsPage { WAITING, GIFTED, IGNORED, LINK }

private val GiftRequestsPage.nameRes: Int
    get() = when (this) {
        GiftRequestsPage.WAITING -> R.string.swap_status_waiting
        GiftRequestsPage.GIFTED -> R.string.grui_b4_gifted
        GiftRequestsPage.IGNORED -> R.string.grui_b4_ignored
        GiftRequestsPage.LINK -> R.string.grui_b4_your_link
    }

/** hourglass, gift.fill, hand.raised.slash, link */
private val GiftRequestsPage.icon: ImageVector
    get() = when (this) {
        GiftRequestsPage.WAITING -> Icons.Filled.HourglassEmpty
        GiftRequestsPage.GIFTED -> Icons.Filled.CardGiftcard
        GiftRequestsPage.IGNORED -> Icons.Filled.DoNotTouch
        GiftRequestsPage.LINK -> Icons.Filled.Link
    }

/** The newcomer's note, cut as iOS cuts it (audit 2026-12-05-2 L5): at most [GiftRequestNote.MESSAGE_LIMIT] characters (what a
 *  person sees as one) and [GiftRequestNote.MESSAGE_BYTES] bytes, so a note always fits the pot's fee. */
internal object GiftAskText {
    /** What a person counts as characters (iOS `String.count`). */
    fun count(text: String): Int {
        val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
        var count = 0
        while (breaks.next() != BreakIterator.DONE) count++
        return count
    }

    fun cut(text: String, limit: Int = GiftRequestNote.MESSAGE_LIMIT, bytes: Int = GiftRequestNote.MESSAGE_BYTES): String {
        val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
        val ends = ArrayList<Int>()
        var end = breaks.next()
        while (end != BreakIterator.DONE && ends.size < limit) {
            ends.add(end)
            end = breaks.next()
        }
        var cut = text.substring(0, ends.lastOrNull() ?: 0)
        var at = ends.size - 1
        while (cut.toByteArray(Charsets.UTF_8).size > bytes && at >= 0) {
            at--
            cut = text.substring(0, if (at >= 0) ends[at] else 0)
        }
        return cut
    }

    /** The wait as a clock, "7:12" (iOS `String(format: "%d:%02d")`): never below zero. */
    fun clock(secondsLeft: Long): String {
        val left = maxOf(0L, secondsLeft)
        return String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60)
    }

    /** Seconds until [atMs], rounded up (iOS `rounded(.up)`). */
    fun secondsUntil(atMs: Long, nowMs: Long): Long = maxOf(0L, (atMs - nowMs + 999L) / 1000L)
}

// MARK: - Kaspa Gifts' first screen

/**
 * What Wallet's Kaspa Gifts opens on (iOS b4ca4a7b `KaspaGiftsHomeView`, owner 2026-12-05): send a gift or receive one, your
 * gift request link, and the gifts you've given under them ([GiftRequests.IS_PREVIEW] is the one switch; off, Wallet opens
 * [KaspaGiftsScreen]).
 */
@Composable
fun KaspaGiftsHomeScreen(
    walletViewModel: WalletViewModel,
    onBack: () -> Unit,
    onOpenGiven: () -> Unit,
    onOpenRequests: () -> Unit,
    giftViewModel: KaspaGiftViewModel = hiltViewModel(),
    requestViewModel: GiftRequestViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val manager = giftViewModel.manager
    val requestManager = requestViewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    val given by manager.given.collectAsState()
    val states by manager.states.collectAsState()
    val sent = remember(given, states) { KaspaGiftManager.sent(given, states) }
    val locked = remember(given, states) { KaspaGiftManager.lockedSompi(given, states) }
    val requests by requestManager.requests.collectAsState()
    val waitingCount = requests.count { it.isWaiting }
    var isGiving by remember { mutableStateOf(false) }
    var isReceiving by remember { mutableStateOf(false) }
    LaunchedEffect(ownAddress) {
        if (ownAddress == null) return@LaunchedEffect
        try {
            requestManager.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    CovenantPage(title = stringResource(R.string.covuibb_kaspa_gifts), onBack = onBack) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(top = 12.dp, bottom = 24.dp + LocalDockInset.current),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SendStepQuestion(stringResource(R.string.grui_b4_what_do_you_want))
            ActionSheetRow(Icons.Filled.CardGiftcard, stringResource(R.string.grui_b4_send_gift), stringResource(R.string.grui_b4_send_gift_sub)) {
                isGiving = true
            }
            ActionSheetRow(Icons.Filled.QrCodeScanner, stringResource(R.string.grui_b4_receive_gift), stringResource(R.string.grui_b4_receive_gift_sub)) {
                isReceiving = true
            }
            ActionSheetRow(
                Icons.Filled.PanTool,
                // Share Your Referral Link (iOS cbf88b2d, owner 2026-12-06)
                stringResource(R.string.rq8_share_referral_link),
                if (waitingCount == 0) stringResource(R.string.grui_b4_create_link_sub)
                else stringResource(R.string.grui_b4_create_link_sub_waiting, waitingCount),
                onClick = onOpenRequests,
            )
            Text(
                stringResource(R.string.grui_b4_gifts_given), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 10.dp),
            )
            ActionSheetRow(
                Icons.Filled.MoveToInbox,
                if (sent.isEmpty()) stringResource(R.string.grui_b4_none_yet) else stringResource(R.string.grui_b4_n_given, sent.size),
                if (locked > 0L) stringResource(R.string.grui_b4_waiting_to_be_opened, WaitingPeriodText.amount(locked))
                else stringResource(R.string.grui_b4_each_gift_shows),
                onClick = onOpenGiven,
            )
        }
    }

    val from = ownAddress
    if (isGiving && from != null) {
        IosFullSheet(onDismissed = { isGiving = false }, swipeToDismiss = false) { close ->
            SpendingAddressSendFlow(
                fromAddress = from,
                balanceSompi = balanceSompi,
                title = stringResource(R.string.covuibb_gift_kaspa),
                viewModel = walletViewModel,
                onDone = close,
                isGift = true,
            )
        }
    }
    if (isReceiving) {
        var isBusy by remember { mutableStateOf(false) }
        IosFullSheet(onDismissed = { isReceiving = false }, swipeToDismiss = !isBusy) { close ->
            KaspaGiftReceive(walletViewModel, onClose = close, onBusyChange = { isBusy = it })
        }
    }
}

// MARK: - The owner's side: Kaspa Gifts > Gift Requests

/**
 * Your gift request link, the pot that pays for requests, and the requests themselves (iOS b4ca4a7b `GiftRequestsView`).
 * [GiftRequestsPage.LINK] is the screen Kaspa Gifts opens: the link, the pot, and a square for each kind of request with its
 * count (owner, 2026-12-05), each opening this screen on its list ([onOpenPage]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GiftRequestsScreen(
    walletViewModel: WalletViewModel,
    page: GiftRequestsPage,
    onBack: () -> Unit,
    onOpenPage: (GiftRequestsPage) -> Unit,
    viewModel: GiftRequestViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val store = viewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    val requests by store.requests.collectAsState()
    val potSompi by store.potSompi.collectAsState()
    val isTaking by store.isTaking.collectAsState()
    val isTakingOut by store.isTakingOut.collectAsState()
    val waiting = remember(requests) { requests.filter { it.isWaiting } }
    val gifted = remember(requests) { requests.filter { it.isGifted } }
    val ignored = remember(requests) { requests.filter { it.isIgnored } }
    val link = remember(ownAddress) { ownAddress?.let { GiftAskLink.of(it) } }
    val potAddress = remember(ownAddress) { ownAddress?.let { GiftRequestPot.fromOwnerAddress(it)?.address } }
    var showsQr by remember { mutableStateOf(false) }
    var showsHelp by remember { mutableStateOf(false) }
    var asksClearAll by remember { mutableStateOf(false) }
    var asksTakeOut by remember { mutableStateOf(false) }
    var isAdding by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var asksIgnore by remember { mutableStateOf<GiftRequestManager.Request?>(null) }
    var giftingTo by remember { mutableStateOf<GiftRequestManager.Request?>(null) }
    /** Counts the copies: each starts its two seconds afresh. */
    var copies by remember { mutableIntStateOf(0) }
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copies) {
        if (!copied) return@LaunchedEffect
        delay(2_000L)
        copied = false
    }
    // now and on every foreground beat while it's in front (iOS bf7867f7, audit 2026-12-07 L12)
    LookWhileShown(ownAddress, beatOffsetMs = 2_600L) { store.refresh(force = true) }
    /** When the pot takes its next request (iOS cbf88b2d `potTurnAt`): a coin just added (or just used) waits 10 minutes
     *  first, and a test right after Add Kaspa counted down for no reason the owner could see (owner, 2026-12-06). */
    var potTurnAt by remember { mutableStateOf<Long?>(null) }
    // the pot's next turn, read again when its Kaspa changes and while one is coming
    LaunchedEffect(potSompi, ownAddress) {
        val owner = ownAddress ?: return@LaunchedEffect
        while (true) {
            val next = try {
                viewModel.asker.status(GiftAskLink.of(owner)).readyAt
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            potTurnAt = next
            if (next == null) break
            delay(((next - System.currentTimeMillis()) + 2_000L).coerceIn(5_000L, 60_000L))
        }
    }

    fun takeOut() {
        scope.launch {
            try {
                store.takeOut()
                haptic(IosHaptic.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(IosHaptic.ERROR)
                problem = covenantError(e)
            }
        }
    }

    // Referral Link (iOS cbf88b2d, owner 2026-12-06)
    val title = if (page == GiftRequestsPage.LINK) stringResource(R.string.rq8_referral_link) else stringResource(page.nameRes)
    CovenantPage(
        title = title,
        onBack = onBack,
        actions = {
            if (page == GiftRequestsPage.LINK) {
                IconButton(onClick = { showsHelp = true }) {
                    Icon(Icons.AutoMirrored.Filled.HelpOutline, contentDescription = stringResource(R.string.grui_b4_how_it_works), tint = KaspaTeal)
                }
            }
            if (page == GiftRequestsPage.IGNORED && ignored.isNotEmpty()) {
                TextButton(onClick = { asksClearAll = true }) {
                    Text(stringResource(R.string.notification_center_clear_all), color = KaspaTeal, fontSize = 17.sp)
                }
            }
        },
    ) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (page) {
                GiftRequestsPage.LINK -> GiftRequestsRefreshing(onRefresh = { store.refresh(force = true) }) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                            .padding(bottom = LocalDockInset.current),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        GiftRequestLinkCard(
                            copied = copied,
                            potEmpty = potSompi != null && !isTaking,
                            onCopy = {
                                val url = link?.url ?: return@GiftRequestLinkCard
                                clipboard.setText(AnnotatedString(url))
                                haptic(IosHaptic.SUCCESS)
                                copied = true
                                copies++
                            },
                            onQr = { showsQr = true },
                        )
                        GiftRequestPotCard(
                            potSompi = potSompi,
                            isTaking = isTaking,
                            isTakingOut = isTakingOut,
                            turnAt = potTurnAt,
                            onAdd = { isAdding = true },
                            onTakeOut = { if (!isTakingOut && (potSompi ?: 0L) > 0L) asksTakeOut = true },
                        )
                        // the gifts you've given moved to Kaspa Hub > Covenants > Kaspa Gifts (iOS 52d9b709, owner 2026-12-07)
                    }
                }
                GiftRequestsPage.WAITING -> GiftRequestList(
                    waiting, stringResource(R.string.grui_b4_empty_waiting), Icons.Filled.Inbox,
                    onRefresh = { store.refresh(force = true) },
                    onGift = { giftingTo = it }, onIgnore = { asksIgnore = it }, onDelete = {},
                )
                GiftRequestsPage.GIFTED -> GiftRequestList(
                    gifted, stringResource(R.string.grui_b4_empty_gifted), Icons.Filled.CardGiftcard,
                    onRefresh = { store.refresh(force = true) },
                    onGift = { giftingTo = it }, onIgnore = { asksIgnore = it }, onDelete = {},
                )
                GiftRequestsPage.IGNORED -> GiftRequestList(
                    ignored, stringResource(R.string.grui_b4_empty_ignored), Icons.Filled.DoNotTouch,
                    onRefresh = { store.refresh(force = true) },
                    onGift = { giftingTo = it }, onIgnore = { asksIgnore = it },
                    onDelete = { request ->
                        haptic(IosHaptic.IMPACT_MEDIUM)
                        store.delete(request.id)
                    },
                )
            }
        }
    }

    PanelQuestion(
        question = if (asksClearAll) PanelMenu.Question(stringResource(R.string.grui_b4_clear_title), stringResource(R.string.grui_b4_clear_note)) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.grui_b4_delete_all), Icons.Filled.Delete, isDestructive = true) {
                haptic(IosHaptic.SUCCESS)
                store.clearIgnored()
            },
            FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
        ),
        onDone = { asksClearAll = false },
    )
    PanelQuestion(
        question = if (asksTakeOut) PanelMenu.Question(stringResource(R.string.grui_b4_take_out_title), stringResource(R.string.grui_b4_take_out_note)) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.grui_b4_take_it_out), Icons.AutoMirrored.Filled.Undo) { takeOut() },
            FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
        ),
        onDone = { asksTakeOut = false },
    )
    val ignoring = asksIgnore
    PanelQuestion(
        question = if (ignoring != null) PanelMenu.Question(stringResource(R.string.grui_b4_ignore_title), stringResource(R.string.grui_b4_ignore_note)) else null,
        choices = listOf(
            // the subject captured before the panel closes
            FloatingActionItem(stringResource(R.string.grui_b4_ignore), Icons.Filled.DoNotTouch, isDestructive = true) {
                ignoring?.let { store.answer(it.id, GiftRequestManager.Request.Answer.Ignored) }
            },
            FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
        ),
        onDone = { asksIgnore = null },
    )
    PanelNotice(stringResource(R.string.grui_b4_couldnt_do_that), problem) { problem = null }

    if (showsHelp) {
        IosFullSheet(onDismissed = { showsHelp = false }, swipeToDismiss = true) { close -> GiftRequestsHelp(onDone = close) }
    }
    if (showsQr) {
        IosFullSheet(onDismissed = { showsQr = false }, swipeToDismiss = true, qrScreen = true) { close ->
            Column(Modifier.fillMaxSize().background(qrScreenBackground())) {
                SendStepHeader(stringResource(R.string.grui_b4_link_label))
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val space = maxHeight
                    Column(
                        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = space).padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        link?.let {
                            GiftLinkQr(it.url, stringResource(R.string.grui_b4_link_label), stringResource(R.string.grui_b4_qr_note))
                        }
                    }
                }
                SendContinueButton(title = stringResource(R.string.done), isEnabled = true, action = close)
            }
        }
    }
    // Add Kaspa: an ordinary send to the pot's address
    val from = ownAddress
    if (isAdding && from != null && potAddress != null) {
        IosFullSheet(onDismissed = { isAdding = false }, swipeToDismiss = false) { close ->
            SpendingAddressSendFlow(
                fromAddress = from,
                balanceSompi = balanceSompi,
                title = stringResource(R.string.covuibb_add_kaspa),
                viewModel = walletViewModel,
                onDone = close,
                prefillAddress = potAddress,
                prefillName = stringResource(R.string.grui_b4_pot_name),
                recipientIsFixed = true,
                // the pot's own least, what takes requests (iOS 1e8a5e22, audit 2026-12-06 L3)
                fixedRecipient = SendFixedRecipient.GIFT_REQUEST_POT,
                onSent = { store.addedToPot() },
            )
        }
    }
    // Gift: Send Kaspa to their Chatting Address, from whichever address and as much as you like
    val gifting = giftingTo
    if (gifting != null && from != null) {
        key(gifting.id) {
            IosFullSheet(onDismissed = { giftingTo = null }, swipeToDismiss = false) { close ->
                SpendingAddressSendFlow(
                    fromAddress = from,
                    balanceSompi = balanceSompi,
                    title = stringResource(R.string.grui_b4_gift),
                    viewModel = walletViewModel,
                    onDone = close,
                    prefillAddress = gifting.address,
                    prefillName = gifting.username?.let { "@$it" } ?: stringResource(R.string.grui_b4_someone_new),
                    recipientIsFixed = true,
                    // a gift, not Kaspa under a rule: no least of a waiting period's (iOS 1e8a5e22, owner 2026-12-06)
                    fixedRecipient = SendFixedRecipient.PERSON,
                    onSent = { txId ->
                        store.answer(gifting.id, GiftRequestManager.Request.Answer.Gifted(0L, txId))
                        scope.launch {
                            delay(4_000L)
                            try {
                                store.refresh(force = true)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                            }
                        }
                    },
                )
            }
        }
    }
}

/** Pull to refresh around a page (iOS `.refreshable`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GiftRequestsRefreshing(onRefresh: suspend () -> Unit, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    val latest by rememberUpdatedState(onRefresh)
    LaunchedEffect(state.isRefreshing) {
        if (!state.isRefreshing) return@LaunchedEffect
        try {
            latest()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        state.endRefresh()
    }
    Box(Modifier.fillMaxSize().nestedScroll(state.nestedScrollConnection)) {
        content()
        PullToRefreshContainer(state = state, modifier = Modifier.align(Alignment.TopCenter))
    }
}

/** A capsule button on the cards (iOS `pill`): filled teal, or teal on a tint. */
@Composable
private fun GiftPill(title: String, icon: ImageVector, isFilled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val haptic = rememberHaptics()
    val tint = if (isFilled) Color.Black else KaspaTeal
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        modifier = modifier
            .height(42.dp)
            .clip(CircleShape)
            .background(if (isFilled) KaspaTeal else KaspaTeal.copy(alpha = 0.18f))
            .clickable(role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = 10.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(17.dp))
        Text(title, color = tint, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Your link: Copy Link and its QR code, and a word when the pot can't take requests (iOS `linkCard`). */
@Composable
private fun GiftRequestLinkCard(copied: Boolean, potEmpty: Boolean, onCopy: () -> Unit, onQr: () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(36.dp).background(KaspaTeal.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Link, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(19.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                // Your Referral Link (iOS cbf88b2d)
                Text(stringResource(R.string.rq8_your_referral_link), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.grui_b4_your_link_sub), color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GiftPill(
                stringResource(if (copied) R.string.ab_copied else R.string.copy_link),
                if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                isFilled = true, modifier = Modifier.weight(1f), onClick = onCopy,
            )
            GiftPill(stringResource(R.string.qr_code), Icons.Filled.QrCode, isFilled = false, modifier = Modifier.weight(1f), onClick = onQr)
        }
        if (potEmpty) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp).offset(y = 1.dp))
                Text(stringResource(R.string.grui_b4_pot_empty), color = colors.warning, fontSize = 12.sp)
            }
        }
    }
}

/** The pot that pays each request's fee: what's in it, about how many requests that is, Add Kaspa and Take Out (iOS `potCard`). */
@Composable
private fun GiftRequestPotCard(
    potSompi: Long?,
    isTaking: Boolean,
    isTakingOut: Boolean,
    /** When the pot takes its next request (epoch ms), counted down while it takes requests (iOS cbf88b2d). */
    turnAt: Long?,
    onAdd: () -> Unit,
    onTakeOut: () -> Unit,
) {
    val colors = LocalAppColors.current
    // the countdown's clock, once a second (iOS `TimelineView(.periodic(by: 1))`)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(turnAt) {
        while (turnAt != null) {
            now = System.currentTimeMillis()
            if (turnAt <= now) break
            delay(1_000L)
        }
    }
    Column(Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(stringResource(R.string.grui_b4_request_pot), color = colors.textSecondary, fontSize = 15.sp)
                Text(
                    potSompi?.let { WaitingPeriodText.amount(it) } ?: "–",
                    color = colors.textPrimary, fontSize = 26.sp, fontWeight = FontWeight.Bold, fontFamily = IosRoundedFontFamily,
                    style = TextStyle(fontFeatureSettings = "tnum"), maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (potSompi != null && isTaking) {
                val about = remember(potSompi) { NumberFormat.getIntegerInstance().format(potSompi / GiftRequests.USUAL_FEE_SOMPI) }
                Text(
                    stringResource(R.string.grui_b4_about_requests, about), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.background(KaspaTeal.copy(alpha = 0.15f), CircleShape).padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
        Text(stringResource(R.string.grui_b4_pot_note), color = colors.textSecondary, fontSize = 12.sp)
        if (turnAt != null && turnAt > now && isTaking) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.HourglassEmpty, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp).offset(y = 1.dp))
                Text(
                    stringResource(R.string.rq8_next_request_in, GiftAskText.clock(GiftAskText.secondsUntil(turnAt, now))),
                    color = colors.warning, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GiftPill(stringResource(R.string.covuibb_add_kaspa), Icons.Filled.Add, isFilled = false, modifier = Modifier.weight(1f), onClick = onAdd)
            val canTakeOut = (potSompi ?: 0L) > 0L
            GiftPill(
                stringResource(if (isTakingOut) R.string.grui_b4_taking_out else R.string.covuibb_take_out),
                Icons.AutoMirrored.Filled.Undo, isFilled = false,
                modifier = Modifier.weight(1f).alpha(if (canTakeOut) 1f else 0.45f),
                onClick = onTakeOut,
            )
        }
    }
}

/** A list of requests, or a word when there are none (iOS `requestList`). Ignored's rows slide left to Delete (owner,
 *  2026-12-05). */
@Composable
private fun GiftRequestList(
    requests: List<GiftRequestManager.Request>,
    empty: String,
    icon: ImageVector,
    onRefresh: suspend () -> Unit,
    onGift: (GiftRequestManager.Request) -> Unit,
    onIgnore: (GiftRequestManager.Request) -> Unit,
    onDelete: (GiftRequestManager.Request) -> Unit,
) {
    val colors = LocalAppColors.current
    GiftRequestsRefreshing(onRefresh = onRefresh) {
        if (requests.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(top = 96.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(icon, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(40.dp))
                Text(empty, color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        } else {
            var openKey by remember { mutableStateOf<Any?>(null) }
            val deleteTitle = stringResource(R.string.delete)
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp + LocalDockInset.current),
            ) {
                items(requests, key = { it.id }) { request ->
                    Box(Modifier.padding(vertical = 6.dp)) {
                        SwipeActionsRow(
                            key = request.id,
                            openKey = openKey,
                            onOpenKeyChange = { openKey = it },
                            enabled = request.isIgnored,
                            leadingActions = emptyList(),
                            trailingActions = listOf(SwipeAction(Icons.Filled.Delete, deleteTitle, colors.danger) { onDelete(request) }),
                            trailingFullSwipe = true,
                        ) {
                            GiftRequestCard(request, onGift = { onGift(request) }, onIgnore = { onIgnore(request) })
                        }
                    }
                }
            }
        }
    }
}

/** One request: who, when, their message, what K knows of them, and Gift or Ignore (iOS `requestCard`). */
@Composable
private fun GiftRequestCard(request: GiftRequestManager.Request, onGift: () -> Unit, onIgnore: () -> Unit) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().background(colors.background).sendKaspaGlass(20.dp).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ContactAvatar(imageUrl = null, fallbackText = request.username ?: "?", size = 44.dp, address = request.address)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    request.username?.let { "@$it" } ?: GiftRequests.short(request.address),
                    color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    remember(request.at) { DateUtils.getRelativeTimeSpanString(request.at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() },
                    color = colors.textSecondary, fontSize = 12.sp,
                )
            }
        }
        if (request.message.isNotEmpty()) {
            Text(
                request.message, color = colors.textPrimary, fontSize = 15.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.textPrimary.copy(alpha = 0.07f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            )
        }
        GiftRequestFacts(request)
        when (val answer = request.answer) {
            is GiftRequestManager.Request.Answer.Gifted -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = colors.success, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (answer.sompi > 0L) stringResource(R.string.grui_b4_gifted_amount, WaitingPeriodText.amount(answer.sompi))
                    else stringResource(R.string.grui_b4_gifted),
                    color = colors.success, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { openKaChatLink(context, KaChatLinkRef.Profile(request.address)) }) {
                    Text(stringResource(R.string.view_profile), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            GiftRequestManager.Request.Answer.Ignored -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.DoNotTouch, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.grui_b4_ignored), color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onGift) {
                    Text(stringResource(R.string.grui_b4_gift_anyway), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            GiftRequestManager.Request.Answer.Waiting -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GiftPill(stringResource(R.string.grui_b4_gift), Icons.Filled.CardGiftcard, isFilled = true, modifier = Modifier.weight(1f), onClick = onGift)
                GiftPill(stringResource(R.string.grui_b4_ignore), Icons.Filled.DoNotTouch, isFilled = false, modifier = Modifier.weight(1f), onClick = onIgnore)
            }
        }
    }
}

/** What K knows about whoever asked, so the decision is quick: new or not, a username or not, asked before (iOS
 *  `GiftRequestFacts`). */
@Composable
private fun GiftRequestFacts(request: GiftRequestManager.Request) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        when (request.isNewAccount) {
            true -> FactChip(stringResource(R.string.grui_b4_new_account), Icons.Filled.AutoAwesome, colors.success)
            false -> FactChip(stringResource(R.string.grui_b4_has_history), Icons.Filled.History, colors.warning)
            null -> FactChip(stringResource(R.string.indexer_status_checking), Icons.Filled.MoreHoriz, colors.textSecondary)
        }
        if (request.username != null) FactChip(stringResource(R.string.nc_username), Icons.Filled.AlternateEmail, KaspaTeal)
        if (request.askedBefore) FactChip(stringResource(R.string.grui_b4_asked_before), Icons.Filled.Warning, colors.warning)
    }
}

@Composable
private fun FactChip(title: String, icon: ImageVector, color: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.background(color.copy(alpha = 0.15f), CircleShape).padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(12.dp))
        Text(title, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** The question mark on Gift Requests (iOS `GiftRequestsHelpView`, owner 2026-12-05): everything about it, in full. */
@Composable
private fun GiftRequestsHelp(onDone: () -> Unit) {
    val colors = LocalAppColors.current
    val parts = listOf(
        Triple(Icons.Filled.Link, R.string.kp_kusdt_guide_what_it_is, R.string.grui_b4_help1),
        Triple(Icons.Filled.PersonAdd, R.string.grui_b4_help2_t, R.string.grui_b4_help2),
        Triple(Icons.Filled.AutoAwesome, R.string.grui_b4_help3_t, R.string.grui_b4_help3),
        // requests are chats, with Send a Gift and Ignore on their card (iOS bf7867f7, audit 2026-12-07 M5)
        Triple(Icons.Filled.Checklist, R.string.grui_b4_help4_t, R.string.g65_help_what_you_see),
        Triple(Icons.Filled.CardGiftcard, R.string.grui_b4_help5_t, R.string.g65_help_gifting),
        // up to 5 coins, and Take Out against spam (iOS cbf88b2d)
        Triple(Icons.Filled.WaterDrop, R.string.grui_b4_help6_t, R.string.rq8_help_pot),
        Triple(Icons.Filled.Shield, R.string.grui_b4_help7_t, R.string.rq8_help_abuse),
        Triple(Icons.Filled.Lock, R.string.grui_b4_help8_t, R.string.grui_b4_help8),
        Triple(Icons.Filled.Dns, R.string.grui_b4_help9_t, R.string.grui_b4_help9),
    )
    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.grui_b4_how_it_works))
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            parts.forEach { (icon, title, text) ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(40.dp).background(KaspaTeal.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(title), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(text), color = colors.textSecondary, fontSize = 15.sp)
                    }
                }
            }
        }
        SendContinueButton(title = stringResource(R.string.done), isEnabled = true, action = onDone)
    }
}

// MARK: - The newcomer's side: the link tapped

private enum class AskPhase { READY, SENDING, SENT }

/**
 * A gift request link tapped or scanned (iOS b4ca4a7b `GiftAskView`): whose it is, a message, and Ask for a Gift. In the
 * Welcome Guide of a new account it's one of the guide's steps ([onDone]), as a gift's is. The pot takes one request every ten
 * minutes: one that comes during a wait counts down to its turn, and goes out the next time K opens if K is closed before
 * then. Drawn in the sheet it's in; [onBusyChange] true: that sheet stays.
 */
@Composable
internal fun GiftAskContent(
    link: GiftAskLink,
    walletViewModel: WalletViewModel,
    onClose: () -> Unit,
    onBusyChange: (Boolean) -> Unit,
    /** Inside the Welcome Guide: its buttons go on with the guide instead of closing it. True when it was left without asking. */
    onDone: ((leftUnopened: Boolean) -> Unit)? = null,
    viewModel: GiftRequestViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = rememberHaptics()
    val focus = LocalFocusManager.current
    val asker = viewModel.asker
    val ownAddress by walletViewModel.address.collectAsState()
    var username by remember(link) { mutableStateOf<String?>(null) }
    var message by remember(link) { mutableStateOf("") }
    var phase by remember(link) { mutableStateOf(AskPhase.READY) }
    var status by remember(link) { mutableStateOf(GiftRequestAsker.Status.CHECKING) }
    /** Whether this account has never received or sent anything: null while it's checked or when that couldn't be told. */
    var isNew by remember(link) { mutableStateOf<Boolean?>(null) }
    var couldntCheck by remember(link) { mutableStateOf(false) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    /** When the pot's next turn is, while this request waits for it. */
    var turnAt by remember(link) { mutableStateOf<Long?>(null) }
    var checks by remember(link) { mutableIntStateOf(0) }
    /** Following a request that went on waiting without this screen, for as long as the screen is up (iOS 1e8a5e22). */
    var following by remember(link) { mutableStateOf(false) }
    /** Ask was tapped and the request is being checked and sealed ([GiftRequestAsker.prepare]). */
    var preparing by remember(link) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val potAddress = remember(link) { GiftRequestPot.fromOwnerAddress(link.address)?.address }
    val isOwn = link.address == ownAddress?.lowercase()
    // this phone's records, read off the main thread (its encrypted store)
    val askedBefore by produceState(false, potAddress, phase, checks) {
        value = potAddress?.let { pot -> withContext(Dispatchers.IO) { GiftRequestPhone.hasAsked(context, pot) } } ?: false
    }
    val who = username?.let { "@$it" } ?: GiftRequests.short(link.address)
    val canAsk = !isOwn && !askedBefore && isNew == true && status != GiftRequestAsker.Status.CLOSED && status != GiftRequestAsker.Status.CHECKING
    val latestBusyChange by rememberUpdatedState(onBusyChange)
    LaunchedEffect(phase) { latestBusyChange(phase == AskPhase.SENDING) }
    // in the guide, back stays the guide's
    BackHandler(enabled = onDone == null) { if (phase != AskPhase.SENDING) onClose() }
    fun close(leftUnopened: Boolean) {
        if (onDone != null) onDone(leftUnopened) else onClose()
    }

    // Whose link it is, whether its pot is open (and when its next turn is), and whether this account is brand new: asked of
    // the network, except for an account made a moment ago in this Welcome Guide (an import runs the guide too, and is
    // asked: audit 2026-12-05-2 L1, iOS b5b43d9f).
    val justImportedWallet by walletViewModel.justImportedWallet.collectAsState()
    LaunchedEffect(link, checks, ownAddress) {
        couldntCheck = false
        coroutineScope {
            val name = async {
                if (!KachatNamesService.isEnabled) null
                else try {
                    viewModel.names.verifiedUsername(link.address)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
            val state = async { asker.status(link) }
            if (onDone != null && !justImportedWallet) {
                // made a moment ago in this Welcome Guide: nothing to ask the network
                isNew = true
            } else ownAddress?.let { me ->
                val unused = asker.isUnused(me)
                isNew = unused
                couldntCheck = unused == null
            }
            val answer = state.await()
            status = answer.status
            if (phase != AskPhase.SENDING) turnAt = answer.readyAt
            // A request of this account to this link is already waiting (K left or closed mid-wait): the screen shows it
            // going out, not the form again (iOS 1e8a5e22).
            val waiting = withContext(Dispatchers.IO) { asker.pending }
            if (phase == AskPhase.READY && waiting != null && waiting.owner == link.address && waiting.account == ownAddress?.lowercase()) {
                phase = AskPhase.SENDING
                turnAt = answer.readyAt
                following = true
            }
            username = name.await()
            // null is both "no username" and "couldn't check": a few more tries before the address alone stands (iOS e15d1503)
            var attempt = 0
            while (username == null && attempt < 5 && KachatNamesService.isEnabled) {
                delay((5L + attempt * 5L) * 1_000L)
                attempt += 1
                username = try {
                    viewModel.names.verifiedUsername(link.address)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
    // the countdown's clock
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(turnAt) {
        while (turnAt != null) {
            now = System.currentTimeMillis()
            if ((turnAt ?: 0L) <= now) break
            delay(1_000L)
        }
    }

    /** The request goes out through the owner's pot: no Kaspa of this account's own. If its turn hasn't come, it waits
     *  (counted down); left, it stays pending and K sends it later. On the asker's scope, so closing this doesn't stop it. */
    fun ask() {
        if (preparing) return
        focus.clearFocus()
        problem = null
        preparing = true
        scope.launch {
            // checked and sealed before anything closes, so what's wrong is said here (iOS 1e8a5e22, audit 2026-12-06 M2, M3)
            val request = try {
                asker.prepare(link, message)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(IosHaptic.ERROR)
                problem = covenantError(e)
                return@launch
            } finally {
                preparing = false
            }
            haptic(IosHaptic.IMPACT_MEDIUM)
            val another = GiftRequestException(GiftRequestAsker.Failure.ANOTHER_WAITING).message
            // The pot's turn is a while off: nobody sits on this screen for it (owner, 2026-12-06). It waits by itself, counted
            // down in the link owner's chat ([GiftRequestCountdown], iOS cbf88b2d), and the Welcome Guide goes on.
            val at = turnAt
            if (at != null && at - System.currentTimeMillis() > 5_000L) {
                if (!viewModel.countdown.start(request, turnAt = at)) {
                    problem = another
                    return@launch
                }
                close(leftUnopened = false)
                return@launch
            }
            val sending = asker.start(request) { next -> turnAt = next }
            if (sending == null) {
                problem = another
                return@launch
            }
            phase = AskPhase.SENDING
            viewModel.viewModelScope.launch {
                try {
                    sending.await()
                    haptic(IosHaptic.SUCCESS)
                    turnAt = null
                    phase = AskPhase.SENT
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    haptic(IosHaptic.ERROR)
                    problem = covenantError(e)
                    if ((e as? GiftRequestException)?.failure == GiftRequestAsker.Failure.CLOSED) status = GiftRequestAsker.Status.CLOSED
                    phase = AskPhase.READY
                }
            }
        }
    }

    // A request that went on waiting without this screen: on with it if nothing is sending it, and the screen follows it;
    // ends with the screen (iOS 1e8a5e22 `followWaiting`, audit 2026-12-06 M4).
    LaunchedEffect(following) {
        if (!following) return@LaunchedEffect
        if (!asker.isRunning) asker.resumePending()
        while (phase == AskPhase.SENDING) {
            delay(2_000L)
            if (withContext(Dispatchers.IO) { asker.pending } == null) {
                val asked = potAddress?.let { pot -> withContext(Dispatchers.IO) { GiftRequestPhone.hasAsked(context, pot) } } ?: false
                phase = if (asked) AskPhase.SENT else AskPhase.READY
                break
            }
            // nothing is sending it (its wait ran out, or the account changed): kept for the next time K opens, and the
            // screen doesn't sit on "Waiting for Its Turn…" for good
            if (!asker.isRunning) {
                phase = AskPhase.READY
                problem = com.kachat.app.util.tr(R.string.g1e8_goes_out_next_time)
                break
            }
            turnAt = asker.status(link).readyAt
        }
        following = false
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.grui_b4_ask_for_gift))
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(Modifier.padding(top = 28.dp), contentAlignment = Alignment.BottomEnd) {
                ContactAvatar(imageUrl = null, fallbackText = username ?: "K", size = 104.dp, address = link.address)
                Box(
                    Modifier
                        .offset(x = 4.dp, y = 4.dp)
                        .size(38.dp)
                        .border(3.dp, colors.background, CircleShape)
                        .padding(3.dp)
                        .background(if (phase == AskPhase.SENT) colors.success else KaspaTeal, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (phase == AskPhase.SENT) Icons.Filled.CheckCircle else Icons.Filled.CardGiftcard,
                        contentDescription = null, tint = Color.Black, modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(who, color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            when {
                isOwn -> AskLine(stringResource(R.string.grui_b4_own_link))
                phase == AskPhase.SENT -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(R.string.grui_b4_asked), color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    AskLine(stringResource(R.string.grui_b4_asked_note, who))
                }
                askedBefore -> AskLine(stringResource(R.string.grui_b4_already_asked, who))
                couldntCheck -> AskLine(stringResource(R.string.grui_b4_couldnt_check))
                isNew == null || status == GiftRequestAsker.Status.CHECKING ->
                    com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.padding(top = 8.dp).size(20.dp))
                isNew == false -> AskLine(stringResource(R.string.grui_b4_used_account))
                status == GiftRequestAsker.Status.CLOSED -> AskLine(stringResource(R.string.grui_b4_not_accepting))
                else -> {
                    AskLine(stringResource(R.string.grui_b4_gives_kaspa, who))
                    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextField(
                            value = message,
                            onValueChange = { text ->
                                // characters and bytes both: a note has to fit the pot's fee (audit 2026-12-05-2 L5)
                                message = GiftAskText.cut(text)
                            },
                            enabled = phase != AskPhase.SENDING,
                            placeholder = { Text(stringResource(R.string.grui_b4_say_hi_optional), color = colors.textSecondary) },
                            maxLines = 4,
                            shape = RoundedCornerShape(16.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = colors.textPrimary.copy(alpha = 0.07f),
                                unfocusedContainerColor = colors.textPrimary.copy(alpha = 0.07f),
                                disabledContainerColor = colors.textPrimary.copy(alpha = 0.07f),
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                                disabledIndicatorColor = Color.Transparent,
                                focusedTextColor = colors.textPrimary,
                                unfocusedTextColor = colors.textPrimary,
                                cursorColor = KaspaTeal,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row {
                            Text(stringResource(R.string.grui_b4_only_can_read, who), color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(
                                "${GiftAskText.count(message)}/${GiftRequestNote.MESSAGE_LIMIT}", color = colors.textSecondary, fontSize = 12.sp,
                                style = TextStyle(fontFeatureSettings = "tnum"),
                            )
                        }
                        // the pot's turn, counted down: before asking, and while waiting for it
                        val at = turnAt
                        if (at != null && at > now) {
                            val clock = GiftAskText.clock(GiftAskText.secondsUntil(at, now))
                            Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(Icons.Filled.HourglassEmpty, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp).offset(y = 1.dp))
                                Text(
                                    // "busy right now": a pot is several coins now (iOS cbf88b2d)
                                    stringResource(if (phase == AskPhase.SENDING) R.string.grui_b4_goes_out_in else R.string.rq8_link_busy, clock),
                                    color = colors.warning, fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
            }
            problem?.let { Text(it, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center) }
        }
        when {
            couldntCheck && phase != AskPhase.SENT && !isOwn -> SendContinueButton(
                title = stringResource(R.string.try_again),
                isEnabled = true,
                onCancel = { close(leftUnopened = true) },
                action = { checks++ },
            )
            canAsk && phase != AskPhase.SENT -> SendContinueButton(
                // "Asking…" in every language (audit 2026-12-05-2 L23)
                title = stringResource(
                    when {
                        phase != AskPhase.SENDING -> R.string.grui_b4_ask_for_gift
                        turnAt == null -> R.string.grui_b4_asking
                        else -> R.string.grui_b4_waiting_turn
                    }
                ),
                isEnabled = phase == AskPhase.READY && !preparing,
                onCancel = { close(leftUnopened = true) },
                action = { ask() },
            )
            else -> SendContinueButton(title = stringResource(R.string.done), isEnabled = true, action = { close(leftUnopened = false) })
        }
    }
}

@Composable
private fun AskLine(text: String) {
    Text(text, color = LocalAppColors.current.textSecondary, fontSize = 17.sp, textAlign = TextAlign.Center)
}

// MARK: - A request waiting for its turn, counted down in the chat

/**
 * The haptic as a request waiting for its turn goes out (iOS 1e8a5e22 `Haptics.success()` in `GiftRequestCountdown.start`,
 * still there in cbf88b2d), on whatever screen is up. Its toast went (iOS cbf88b2d, owner 2026-12-06): the countdown is on
 * the request's message in the link owner's chat ([GiftRequestChatCard]). Draws nothing.
 */
@Composable
fun GiftRequestCountdownHaptic(viewModel: com.kachat.app.viewmodels.GiftRequestCountdownViewModel = hiltViewModel()) {
    val phase by viewModel.countdown.phase.collectAsState()
    val haptic = rememberHaptics()
    // only a change seen here: not again for a phase that was already there when this came up
    val seen = remember { arrayOf<Any?>(phase) }
    LaunchedEffect(phase) {
        if (phase != seen[0] && phase == GiftRequestCountdown.Phase.Sent) haptic(IosHaptic.SUCCESS)
        seen[0] = phase
    }
}

/**
 * A gift request in a 1:1 chat (iOS cbf88b2d `MessageBubbleView.giftRequestBubble`): who asked, their message, and Send a
 * Gift while it waits ([onGift], which opens the chat's Send KAS), then Gifted. Your own counts down to its turn ("Request
 * your gift in 1:42"), or says why it can't go.
 */
@Composable
fun GiftRequestChatCard(
    card: com.kachat.app.services.covenants.GiftRequestChat.Card,
    text: String,
    isOutgoing: Boolean,
    onGift: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** Ignore, on the card itself (iOS bf7867f7 `onIgnoreGift`, audit 2026-12-07 M5). */
    onIgnore: (() -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val isBare = text == com.kachat.app.services.covenants.GiftRequestChat.bareText(isOutgoing)
    val ink = if (isOutgoing) colors.onOutgoingBubble else colors.textPrimary
    // a gift or invite between two people: drawn as a payment card with a gift on it (iOS 0e2946a6, 68c27b0d `giftNoteCard`)
    if (card is com.kachat.app.services.covenants.GiftRequestChat.Card.Note) {
        GiftNoteCard(icon = card.icon, text = text, modifier = modifier)
        return
    }
    Column(
        modifier = modifier
            .widthIn(min = 220.dp, max = 300.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (isOutgoing) colors.outgoingBubble else colors.incomingBubble)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.CardGiftcard, contentDescription = null, tint = if (isOutgoing) ink else KaspaTeal, modifier = Modifier.size(17.dp))
            Text(
                stringResource(if (isOutgoing) R.string.rq8_you_asked else R.string.rq8_asked_you),
                color = if (isOutgoing) ink.copy(alpha = 0.85f) else colors.textSecondary,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        if (!isBare) Text(text, color = ink, fontSize = 17.sp)
        when (card) {
            com.kachat.app.services.covenants.GiftRequestChat.Card.Asked -> Unit
            is com.kachat.app.services.covenants.GiftRequestChat.Card.Sending -> {
                // the clock, once a second (iOS `TimelineView(.periodic(by: 1))`)
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(card.at) {
                    while (true) {
                        now = System.currentTimeMillis()
                        if ((card.at ?: 0L) <= now) break
                        delay(1_000L)
                    }
                }
                GiftCardLine(
                    GiftRequestCountdown.clock(card.at, now)?.let { stringResource(R.string.g1e8_request_in, it) }
                        ?: stringResource(R.string.g1e8_sending_request),
                    Icons.Filled.HourglassEmpty, ink, bold = true,
                )
            }
            com.kachat.app.services.covenants.GiftRequestChat.Card.Later ->
                GiftCardLine(stringResource(R.string.g1e8_goes_out_next_time), Icons.Filled.Update, ink.copy(alpha = 0.85f), bold = false)
            is com.kachat.app.services.covenants.GiftRequestChat.Card.Failed ->
                GiftCardLine(card.why, Icons.Filled.Error, ink.copy(alpha = 0.85f), bold = false)
            is com.kachat.app.services.covenants.GiftRequestChat.Card.Waiting -> {
                // what K knows of who asked, as the request lists showed it (iOS bf7867f7, audit 2026-12-07 M5)
                val known = com.kachat.app.services.covenants.GiftRequestChat.factsLine(
                    card.facts,
                    newAccount = stringResource(R.string.grui_b4_new_account),
                    askedBefore = stringResource(R.string.grui_b4_asked_before),
                    displayName = { com.kachat.app.models.KachatNameLabel.display(it) },
                )
                if (known.isNotEmpty()) Text(known, color = colors.textSecondary, fontSize = 12.sp)
                if (onGift != null) Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        // iOS `kaspaBubbleColor`, white on it
                        .background(colors.outgoingBubble)
                        .clickable(role = Role.Button) {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            onGift()
                        }
                        .padding(vertical = 10.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = colors.onOutgoingBubble, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.rq8_send_a_gift), color = colors.onOutgoingBubble, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                // Ignore: they aren't told (iOS bf7867f7)
                if (onIgnore != null) Text(
                    stringResource(R.string.grui_b4_ignore),
                    color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button) {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            onIgnore()
                        }
                        .padding(vertical = 8.dp),
                )
            }
            is com.kachat.app.services.covenants.GiftRequestChat.Card.Gifted -> GiftCardLine(
                if (card.sompi > 0L) stringResource(R.string.grui_b4_gifted_amount, WaitingPeriodText.amount(card.sompi))
                else stringResource(R.string.grui_b4_gifted),
                Icons.Filled.CheckCircle, if (isOutgoing) ink else KaspaTeal, bold = true,
            )
            com.kachat.app.services.covenants.GiftRequestChat.Card.Ignored ->
                Text(stringResource(R.string.grui_b4_ignored), color = colors.textSecondary, fontSize = 15.sp)
            // drawn above, on its own
            is com.kachat.app.services.covenants.GiftRequestChat.Card.Note -> Unit
        }
    }
}

/**
 * A gift or invite between two people (iOS 68c27b0d `giftNoteCard`, owner 2026-12-07: like a payment card, with a gift on
 * it): the emoji in a circle, what happened small, and the amount large ("Opened your gift" / "1 KAS"); an invite's line
 * large under "Invite".
 */
@Composable
private fun GiftNoteCard(icon: String, text: String, modifier: Modifier) {
    val colors = LocalAppColors.current
    val isInvite = icon != com.kachat.app.services.covenants.GiftRequestChat.NOTE_GIFT
    val split = remember(text) {
        com.kachat.app.services.covenants.GiftRequestChat.noteSplit(text, com.kachat.app.util.KaspaUnit.symbol)
    }
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .widthIn(min = 170.dp, max = 300.dp)
            .iosShadow(18.dp, Color.Black.copy(alpha = 0.12f), 10.dp, 5.dp)
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, KaspaTeal.copy(alpha = 0.35f), shape)
            .clearAndSetSemantics { contentDescription = text }
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(46.dp).background(KaspaTeal.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
            Text(if (isInvite) "🎉" else "🎁", fontSize = 28.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (split != null) {
                Text(split.first, color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                com.kachat.app.ui.screens.KachatFitText(
                    split.second, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, minScale = 0.6f,
                )
            } else {
                Text(
                    stringResource(if (isInvite) R.string.invui7e_invite else R.string.linksbb_kaspa_gift),
                    color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                )
                Text(text, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** A line on the card with its icon (iOS `Label`). */
@Composable
private fun GiftCardLine(text: String, icon: ImageVector, color: Color, bold: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp).offset(y = 2.dp))
        Text(
            text, color = color, fontSize = 15.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
    }
}

