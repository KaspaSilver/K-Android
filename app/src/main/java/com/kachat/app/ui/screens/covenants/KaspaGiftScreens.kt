package com.kachat.app.ui.screens.covenants

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DatePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import com.kachat.app.R
import com.kachat.app.services.covenants.KaspaGift
import com.kachat.app.services.covenants.KaspaGiftGiven
import com.kachat.app.services.covenants.KaspaGiftLink
import com.kachat.app.services.covenants.KaspaGiftLinkRouter
import com.kachat.app.services.covenants.KaspaGiftManager
import com.kachat.app.services.covenants.KaspaGiftState
import com.kachat.app.services.explorer.ExplorerDeepLink
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.ui.screens.KaChatLinkRef
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.QrScannerStep
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SendStepTransition
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import com.kachat.app.ui.screens.KaPostsDock
import com.kachat.app.ui.screens.qrScreenBackground
import com.kachat.app.ui.screens.rememberQrBitmapPainter
import com.kachat.app.ui.screens.rememberScreenRunning
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.copySensitiveText
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.tr
import com.kachat.app.viewmodels.KaspaGiftViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.TimeZone

// Kaspa Gifts (iOS bbb15042 KaspaGiftViews.swift): Kaspa behind a link, shown as a QR code too. The first to open it gets
// it; not opened in time, it's the giver's again. A gift's link opens it: never saved, logged or shown outside these.

/** [look], every [everyMs] for as long as the screen is in front (iOS `.task` with its sleep). */
@Composable
internal fun LookWhileShown(key: Any?, everyMs: Long = 20_000L, beatOffsetMs: Long? = null, look: suspend () -> Unit) {
    val running = rememberScreenRunning(Lifecycle.State.STARTED)
    val latest by rememberUpdatedState(look)
    LaunchedEffect(running, key) {
        while (running) {
            try {
                latest()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Covenants", "A look failed: ${e.message}")
            }
            // [beatOffsetMs]: on the foreground beat, not a timer of its own (iOS bf7867f7, audit 2026-12-07 L12)
            if (beatOffsetMs != null) com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(beatOffsetMs) else delay(everyMs)
        }
    }
}

/** A pushed page's frame: its bar, and what's in it over whatever is pinned above the dock. */
@Composable
internal fun CovenantPage(
    title: String,
    // null: no back, as Kaspa Hub's Covenants section (iOS 52d9b709)
    onBack: (() -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    /** The page a [LocalCovenantSheet] opens on: Done where its back arrow is. */
    isRoot: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val isSheetRoot = isRoot && LocalCovenantSheet.current
    Scaffold(
        containerColor = LocalAppColors.current.background,
        // runs on under the dock, as the other pages pushed on Wallet
        contentWindowInsets = WindowInsets(0),
        topBar = {
            if (isSheetRoot && onBack != null) {
                com.kachat.app.ui.screens.SheetNavBar(
                    title,
                    leading = { com.kachat.app.ui.screens.SheetBarButton(stringResource(R.string.done), onClick = onBack) },
                    trailing = actions,
                )
            } else GiftPushedTopBar(title = title, onBack = onBack, actions = actions)
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding), content = content)
    }
}

/** Kaspa Gifts or vaults by themselves in a sheet, on an account with no Wallet tab (iOS 5.7 `ChatOnlySheetView`). */
internal val LocalCovenantSheet = androidx.compose.runtime.staticCompositionLocalOf { false }

/** What a chat-only account has no tab for (iOS 5.7 `ChatOnlySheet`). */
enum class ChatOnlySheet { GIFTS, VAULTS, INHERITANCE }

/** [sheet] over whatever is on screen: a notification's or the on-hold banner's on a chat-only account (iOS 5.7
 *  `openInSheet`, audit 2026-12-31-2 L). */
@Composable
fun ChatOnlySheetHost(sheet: ChatOnlySheet, walletViewModel: WalletViewModel, onDismissed: () -> Unit) {
    IosFullSheet(onDismissed = onDismissed, swipeToDismiss = true) { close ->
        androidx.compose.runtime.CompositionLocalProvider(
            LocalCovenantSheet provides true,
            com.kachat.app.ui.screens.LocalDockInset provides 0.dp,
        ) {
            when (sheet) {
                ChatOnlySheet.GIFTS -> KaspaGiftsScreen(walletViewModel, onBack = close)
                ChatOnlySheet.VAULTS -> WaitingPeriodsScreen(walletViewModel, onBack = close)
                ChatOnlySheet.INHERITANCE -> InheritanceScreen(walletViewModel, onBack = close)
            }
        }
    }
}

/** What's pinned at the bottom of such a page, above the dock, on iOS's `.bar`. */
@Composable
internal fun CovenantPageBar(content: @Composable RowScope.() -> Unit) {
    val colors = LocalAppColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .background(if (colors.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.03f))
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = LocalDockInset.current),
        content = content,
    )
}

@Composable
internal fun CovenantCapsule(title: String, icon: ImageVector?, isFilled: Boolean, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 54.dp, onClick: () -> Unit) {
    val haptic = rememberHaptics()
    val tint = if (isFilled) Color.Black else KaspaTeal
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        modifier = modifier
            .height(height)
            .clip(CircleShape)
            .background(if (isFilled) KaspaTeal else KaspaTeal.copy(alpha = 0.18f))
            .clickable(role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = 12.dp),
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Text(title, color = tint, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * A gift's QR code and its link to copy (iOS `KaspaGiftQR`): for someone beside you with K, and for anyone else. The link is
 * copied marked sensitive, so the system's clipboard preview doesn't show it.
 */
@Composable
internal fun KaspaGiftQr(link: KaspaGiftLink) {
    // its Kaspa isn't in a block yet, so nobody can open it (iOS 47463893 `KaspaGiftQR`, owner 2026-12-17)
    val sends = com.kachat.app.ui.screens.rememberSlowSends()
    val waiting by sends.waiting.collectAsState()
    val slow = waiting.lastOrNull { it.isTold && it.recipient.equals(link.gift.address, ignoreCase = true) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (slow != null) com.kachat.app.ui.screens.RaiseFeeRow(onClick = { com.kachat.app.ui.screens.SlowSendRoute.open(slow.id) })
        GiftLinkQr(remember(link) { link.url }, stringResource(R.string.linksbb_gift_link), stringResource(R.string.a56chats_gift_scan_or_send))
    }
}

/** A link's QR code with Copy Link under it: a gift's, and an invite's (iOS 7e0a520b `GiftLinkQR`). */
@Composable
internal fun GiftLinkQr(url: String, label: String, note: String) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = rememberHaptics()
    /** Counts the copies: each starts its two seconds afresh. */
    var copies by remember(url) { mutableStateOf(0) }
    var copied by remember(url) { mutableStateOf(false) }
    LaunchedEffect(copies) {
        if (!copied) return@LaunchedEffect
        delay(2_000L)
        copied = false
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        // an edge, so the white card shows on a white page in Light (iOS 1c54aa68, audit 2026-12-10-6 UI)
        Box(
            Modifier
                .background(Color.White, RoundedCornerShape(16.dp))
                .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(16.dp))
                .padding(16.dp)
        ) {
            Image(
                rememberQrBitmapPainter(url, size = 236),
                contentDescription = label,
                modifier = Modifier.size(236.dp),
            )
        }
        Text(note, color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(CircleShape)
                .background(KaspaTeal)
                .clickable(role = Role.Button) {
                    // a gift's or invite's link holds its key after the #: gone from the clipboard after 30 minutes; a link
                    // without one (the referral link) is copied as it is (iOS 65001a63)
                    if (url.substringAfter('#', "").isNotEmpty()) {
                        copySensitiveText(context, url, label)
                    } else {
                        (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)
                            ?.setPrimaryClip(android.content.ClipData.newPlainText(label, url))
                    }
                    haptic(IosHaptic.SUCCESS)
                    copied = true
                    copies++
                },
        ) {
            Icon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
            Text(stringResource(if (copied) R.string.ab_copied else R.string.copy_link), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private val KaspaGiftState.icon: ImageVector
    get() = when (this) {
        is KaspaGiftState.Opened -> Icons.Filled.Check
        is KaspaGiftState.Returned -> com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward
        KaspaGiftState.Unknown, KaspaGiftState.Empty, is KaspaGiftState.Waiting -> com.kachat.app.ui.theme.IosSymbols.GiftFill
    }

/** Kaspa Gifts (iOS `KaspaGiftsView`, owner 2026-12-03): every gift given, and how much Kaspa is still out there waiting
 *  to be opened. Under Kaspa Hub > Covenants since iOS 52d9b709 (owner 2026-12-07: a gift is a covenant, so its Kaspa is
 *  seen there; on Profile's Referral Link for a day before), and pushed on Wallet by a gift-opened notice; its body is
 *  [GivenGiftsSection]. */
@Composable
fun KaspaGiftsScreen(
    walletViewModel: WalletViewModel,
    onBack: () -> Unit,
    viewModel: KaspaGiftViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val manager = viewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    val given by manager.given.collectAsState()
    val states by manager.states.collectAsState()
    val gifts = remember(given, states) { KaspaGiftManager.sent(given, states) }
    var isGiving by remember { mutableStateOf(false) }
    var isReceiving by remember { mutableStateOf(false) }
    // left for another Hub section, when Covenants is kept alive: its sheets go, or they covered the screen a route opened.
    // A gift being sent goes on; its QR is on its row (iOS 7d3fc478 `onHubSectionLeft`, audit 2026-12-08-2 M5).
    com.kachat.app.ui.screens.OnHubSectionLeft {
        isGiving = false
        isReceiving = false
    }
    // on the foreground beat, as every poll (iOS 7d3fc478, audit 2026-12-07-2 L4)
    LookWhileShown(ownAddress, beatOffsetMs = 3_000L) { manager.run() }

    CovenantPage(title = stringResource(R.string.covuibb_kaspa_gifts), onBack = onBack, isRoot = true) {
        if (gifts.isEmpty()) {
            Column(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp).padding(top = 96.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(com.kachat.app.ui.theme.IosSymbols.GiftFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(52.dp))
                Text(stringResource(R.string.covuibb_no_gifts_yet), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.covuibb_no_gifts_note), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        } else {
            // this screen runs the gifts itself (iOS cbf88b2d `GivenGiftsSection(keepsCurrent: false)`)
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)) {
                GivenGiftsSection(keepsCurrent = false, walletViewModel = walletViewModel, viewModel = viewModel)
            }
        }
        CovenantPageBar {
            CovenantCapsule(stringResource(R.string.wallet_send), Icons.Filled.ArrowUpward, isFilled = true, modifier = Modifier.weight(1f)) { isGiving = true }
            CovenantCapsule(stringResource(R.string.wallet_receive), Icons.Filled.ArrowDownward, isFilled = false, modifier = Modifier.weight(1f)) { isReceiving = true }
        }
    }

    val from = ownAddress
    if (isGiving && from != null) {
        IosFullSheet(onDismissed = { isGiving = false }, swipeToDismiss = false) { close ->
            SpendingAddressSendFlow(
                fromAddress = from,
                balanceSompi = balanceSompi,
                title = stringResource(R.string.linksbb_kaspa_gift),
                viewModel = walletViewModel,
                onDone = close,
                isGift = true,
            )
        }
    }
    if (isReceiving) {
        var isBusy by remember { mutableStateOf(false) }
        // its send under way: a route waits for it (iOS 7612c310, audit 2026-12-08-6 M7)
        com.kachat.app.ui.HoldsRoutes(isBusy)
        IosFullSheet(onDismissed = { isReceiving = false }, swipeToDismiss = !isBusy) { close ->
            KaspaGiftReceive(walletViewModel, onClose = close, onBusyChange = { isBusy = it })
        }
    }
}

/**
 * Every gift given, with what's still waiting to be opened (iOS cbf88b2d `GivenGiftsSection`): on Kaspa Gifts, under Kaspa
 * Hub > Covenants (iOS 52d9b709, owner 2026-12-07; on the Referral Link screen for a day before). Tap one for its QR code
 * again and Take It Back. Not lazy: it sits in its screen's scrolling column.
 *
 * [keepsCurrent]: embedded on a screen that doesn't run the gifts itself, it looks again every 20 seconds while it shows.
 */
@Composable
fun GivenGiftsSection(
    modifier: Modifier = Modifier,
    keepsCurrent: Boolean = true,
    walletViewModel: WalletViewModel = com.kachat.app.ui.screens.tokens.rememberSwapWalletViewModel(),
    viewModel: KaspaGiftViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val manager = viewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val given by manager.given.collectAsState()
    val states by manager.states.collectAsState()
    val gifts = remember(given, states) { KaspaGiftManager.sent(given, states) }
    val locked = remember(given, states) { KaspaGiftManager.lockedSompi(given, states) }
    val isChecking = remember(given, states) { KaspaGiftManager.isChecking(given, states) }
    var opened by remember { mutableStateOf<String?>(null) }
    // a gift's sheet goes when another Hub section opens (iOS 7d3fc478 `onHubSectionLeft`, audit 2026-12-08-2 M5)
    com.kachat.app.ui.screens.OnHubSectionLeft { opened = null }
    if (keepsCurrent) LookWhileShown(ownAddress, beatOffsetMs = 3_000L) { manager.run() }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (gifts.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(stringResource(R.string.covuibb_no_gifts_yet), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.covuibb_no_gifts_note), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.covuibb_waiting_to_be_opened), color = colors.textSecondary, fontSize = 15.sp)
                // never an amount nobody has checked: 0.6 KAS showed for three gifts long over (owner, 2026-12-28)
                KachatFitText(
                    if (isChecking) "--" else WaitingPeriodText.amount(locked), color = colors.textPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold,
                    fontFamily = IosRoundedFontFamily, minScale = 0.5f,
                )
            }
            gifts.forEach { gift ->
                key(gift.address) {
                    KaspaGiftRow(gift, states[gift.address] ?: KaspaGiftState.Unknown) {
                        haptic(IosHaptic.IMPACT_LIGHT)
                        opened = gift.address
                    }
                }
            }
        }
    }

    opened?.let { address ->
        val busy by manager.busy.collectAsState()
        // Take It Back under way: a route waits for it (iOS 7612c310, audit 2026-12-08-6 M7)
        com.kachat.app.ui.HoldsRoutes(address in busy)
        IosFullSheet(onDismissed = { opened = null }, swipeToDismiss = address !in busy, qrScreen = true) { close ->
            KaspaGiftDetail(address, manager, walletViewModel, onClose = close)
        }
    }
}

@Composable
private fun KaspaGiftRow(gift: KaspaGiftGiven, state: KaspaGiftState, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val tint = if (state.isOver) colors.textSecondary else KaspaTeal
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .sendKaspaGlass(20.dp)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(14.dp),
    ) {
        Box(Modifier.size(44.dp).background(tint.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(state.icon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
        }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                WaitingPeriodText.amount(state.sompi ?: gift.amountSompi), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = "tnum"),
            )
            // "Checking…" turns to no node answered (and back) as it happens (iOS 7d3fc478, audit 2026-12-08-2 L23)
            val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
            Text(KaspaGiftText.line(gift, state, noNode = noNode), color = colors.textSecondary, fontSize = 12.sp)
        }
        Text(rowDay(gift.createdAt), color = colors.textSecondary, fontSize = 12.sp)
        Spacer(Modifier.size(14.dp))
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
    }
}

/** One gift given (iOS `KaspaGiftDetailView`): its QR code and link again for as long as it opens something, and taking it
 *  back early. */
@Composable
private fun KaspaGiftDetail(address: String, manager: KaspaGiftManager, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val explorer by walletViewModel.kaspaExplorer.collectAsState()
    val given by manager.given.collectAsState()
    val states by manager.states.collectAsState()
    val busy by manager.busy.collectAsState()
    val gift = given.firstOrNull { it.address == address }
    val state = states[address] ?: KaspaGiftState.Unknown
    val isBusy = address in busy
    val canTakeBack = state is KaspaGiftState.Waiting
    var asksTakeBack by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val expiresAt = gift?.expiresAt
    val link by produceState<KaspaGiftLink?>(null, expiresAt) { value = expiresAt?.let { manager.ownLink(it, address) } }
    BackHandler { if (!isBusy) onClose() }

    fun takeBack() {
        val own = link ?: return
        problem = null
        scope.launch {
            try {
                manager.open(own)
                haptic(IosHaptic.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(IosHaptic.ERROR)
                problem = covenantError(e)
            }
        }
    }

    Column(Modifier.fillMaxSize().background(qrScreenBackground())) {
        SendStepHeader(stringResource(R.string.linksbb_kaspa_gift))
        // centered between the title and Done; scrolls only when it doesn't fit (iOS 66c47099)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val space = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = space)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
            ) {
                if (gift != null) {
                    // no node answering said so, as it happens (iOS 7d3fc478, audit 2026-12-08-2 L23)
                    val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
                    KaspaGiftAmount(state.sompi ?: gift.amountSompi, KaspaGiftText.line(gift, state, noNode = noNode))
                    link?.takeIf { !state.isOver }?.let { KaspaGiftQr(it) }
                    problem?.let { Text(it, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center) }
                    gift.txId?.let { explorer.txUrl(it) }?.let { url ->
                        TextButton(onClick = { if (ExplorerDeepLink.openIfLink(url)) onClose() else uriHandler.openUri(url) }) {
                            Text(stringResource(R.string.view_in_explorer), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        SendContinueButton(
            title = stringResource(R.string.done),
            isEnabled = !isBusy,
            secondaryTitle = if (canTakeBack) stringResource(R.string.covuibb_take_it_back) else null,
            secondaryIcon = com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward,
            onSecondary = if (canTakeBack) ({ asksTakeBack = true }) else null,
            action = onClose,
        )
    }
    PanelQuestion(
        question = if (asksTakeBack) PanelMenu.Question(stringResource(R.string.covuibb_take_back_title), com.kachat.app.services.accountString(R.string.covuibb_take_back_note)) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.covuibb_take_it_back), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward) { takeBack() },
            FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
        ),
        onDone = { asksTakeBack = false },
    )
}

/** What's in a gift, big, and a line about it. */
@Composable
internal fun KaspaGiftAmount(sompi: Long?, line: String) {
    val colors = LocalAppColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (sompi != null) {
            KachatFitText(
                WaitingPeriodText.amount(sompi), color = colors.textPrimary, fontSize = 36.sp, fontWeight = FontWeight.Bold,
                fontFamily = IosRoundedFontFamily, minScale = 0.5f,
            )
        }
        Text(line, color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

/** A gift's link in what was scanned or pasted; null when there's none. */
internal fun giftLinkIn(text: String): KaspaGiftLinkRouter.Link? = when (val ref = KaChatLink.findFirst(text.trim())?.ref) {
    is KaChatLinkRef.Gift -> KaspaGiftLinkRouter.Link.Gift(ref.link)
    // an invite's link is a gift's (iOS 7e0a520b)
    is KaChatLinkRef.Invite -> KaspaGiftLinkRouter.Link.Invite(ref.link)
    // someone's gift request link (iOS b4ca4a7b)
    is KaChatLinkRef.GiftAsk -> KaspaGiftLinkRouter.Link.Ask(ref.link)
    else -> null
}

/** What a scanned or tapped link opens (iOS 7e0a520b `GiftOrInviteView`). */
@Composable
internal fun GiftOrInviteContent(
    link: KaspaGiftLinkRouter.Link,
    walletViewModel: WalletViewModel,
    onClose: () -> Unit,
    onBusyChange: (Boolean) -> Unit,
) {
    when (link) {
        is KaspaGiftLinkRouter.Link.Gift -> KaspaGiftLinkContent(link.link, walletViewModel, onClose, onBusyChange)
        is KaspaGiftLinkRouter.Link.Invite -> InviteOpenContent(link.link, onClose, onBusyChange)
        // asking someone for a gift (iOS b4ca4a7b `GiftAskView`)
        is KaspaGiftLinkRouter.Link.Ask -> GiftAskContent(link.link, walletViewModel, onClose, onBusyChange)
    }
}

/**
 * Receive Kaspa Gift, from Receive (iOS `KaspaGiftReceiveView`): the camera on the gift's QR code, or its link pasted, then
 * the gift itself, or an invite (iOS 7e0a520b). Drawn in the sheet it's in; [onBusyChange] true: that sheet stays.
 */
@Composable
internal fun KaspaGiftReceive(walletViewModel: WalletViewModel, onClose: () -> Unit, onBusyChange: (Boolean) -> Unit) {
    var link by remember { mutableStateOf<KaspaGiftLinkRouter.Link?>(null) }
    SendStepTransition(step = link, order = { if (it == null) 0 else 1 }, modifier = Modifier.fillMaxSize()) { shown ->
        if (shown != null) {
            GiftOrInviteContent(shown, walletViewModel, onClose, onBusyChange)
        } else {
            Box(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
                QrScannerStep(
                    title = stringResource(R.string.covuibb_receive_kaspa_gift),
                    hint = stringResource(R.string.covuibb_scan_gift_hint),
                    refusal = { if (giftLinkIn(it) == null) tr(R.string.covuibb_not_a_gift) else null },
                    onScanned = { text -> giftLinkIn(text)?.let { link = it } },
                    onCancel = onClose,
                )
            }
        }
    }
}

/**
 * A gift link tapped anywhere, or its QR code scanned (iOS `KaspaGiftLinkView`): the gift, and Open. The one who made it can
 * take it back here before its day.
 */
@Composable
internal fun KaspaGiftLinkContent(
    link: KaspaGiftLink,
    walletViewModel: WalletViewModel,
    onClose: () -> Unit,
    onBusyChange: (Boolean) -> Unit,
    viewModel: KaspaGiftViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val manager = viewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val states by manager.states.collectAsState()
    val busy by manager.busy.collectAsState()
    val openedHere by manager.openedHere.collectAsState()
    val address = link.gift.address
    val state = states[address] ?: KaspaGiftState.Unknown
    val isBusy = address in busy
    val isOwn = link.gift.senderAddress.equals(ownAddress, ignoreCase = true)
    val isMine = address in openedHere
    var problem by remember(link) { mutableStateOf<String?>(null) }
    var justOpened by remember(link) { mutableStateOf(false) }
    // Who gave it (iOS 68c27b0d, owner 2026-12-07: never just "Someone"): your name for them, else "@name" once the registry
    // confirms the giver's address holds it. The giver's address is in the gift's own script.
    val giver = link.gift.senderAddress
    var giverName by remember(giver) { mutableStateOf<String?>(null) }
    LaunchedEffect(giver, isOwn) {
        if (isOwn) return@LaunchedEffect
        // opening someone's gift counts as looking at them: their picture may be looked up
        com.kachat.app.services.kachatnames.KachatSocialImageResolver.instance?.noteProfileOpened(giver)
        giverName = try {
            viewModel.giverName(giver)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
    val latestBusyChange by rememberUpdatedState(onBusyChange)
    LaunchedEffect(isBusy) { latestBusyChange(isBusy) }
    // in the guide, back stays the guide's (iOS d866f750)
    BackHandler { if (!isBusy) onClose() }

    // what the network says of it, until it's over
    val running = rememberScreenRunning(Lifecycle.State.STARTED)
    LaunchedEffect(running, link) {
        // backs off while the gift isn't there, as an invite's does; a gift waiting is looked at on the shared foreground
        // beat, never a timer of its own (iOS 1c54aa68, audits 2026-12-10 M11, 2026-12-10-6 B6)
        var looks = 0L
        while (running) {
            val now = try {
                manager.refresh(link.gift)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Covenants", "A gift couldn't be looked at: ${e.javaClass.simpleName}")
                KaspaGiftState.Unknown
            }
            if (now.isOver) break
            looks += 1
            if (now == KaspaGiftState.Unknown || now == KaspaGiftState.Empty) {
                delay(minOf(60L, if (looks < 10) 3L else looks * 2) * 1_000L)
            } else {
                com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(2_500L)
            }
        }
    }
    // your own gift asks first, as the Kaspa Gifts detail does (iOS 1c54aa68, audit 2026-12-10-4 M4)
    var asksTakeBack by remember(link) { mutableStateOf(false) }

    fun openIt() {
        problem = null
        haptic(IosHaptic.IMPACT_MEDIUM)
        scope.launch {
            try {
                manager.open(link)
                haptic(IosHaptic.SUCCESS)
                justOpened = true
                delay(350L)
                justOpened = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(IosHaptic.ERROR)
                problem = covenantError(e)
                runCatching { manager.refresh(link.gift) }
            }
        }
    }

    val amount = when (state) {
        is KaspaGiftState.Opened -> state.amount.takeIf { isMine || isOwn }
        is KaspaGiftState.Returned -> state.amount.takeIf { isOwn }
        is KaspaGiftState.Waiting -> state.amount.takeIf { isOwn }
        KaspaGiftState.Unknown, KaspaGiftState.Empty -> null
    }
    val namedGiver = giverName
    // "Checking…", or that no Kaspa node answers (iOS 7d3fc478 `NodeAnswerWatch.checking`, audit 2026-12-08-2 L23)
    val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
    val line = if (state is KaspaGiftState.Waiting && !isOwn && namedGiver != null) {
        // "alice sent you a Kaspa gift." (iOS 68c27b0d)
        // Egyptian Arabic in ar-EG (iOS 7d3fc478, audit 2026-12-07-4 L25)
        stringResource(R.string.a7db734_sent_you_kaspa_gift, namedGiver)
    } else stringResource(
        when (state) {
            KaspaGiftState.Unknown -> if (noNode) R.string.a7dchat2_no_node_answered else R.string.indexer_status_checking
            KaspaGiftState.Empty -> R.string.covuibb_still_on_its_way
            is KaspaGiftState.Waiting -> if (isOwn) R.string.covuibb_own_link else R.string.covuibb_someone_sent_you
            is KaspaGiftState.Opened -> when {
                isOwn -> R.string.covuibb_opened
                isMine -> com.kachat.app.services.WalletOnly.word(R.string.covuibb_its_yours)
                else -> R.string.covuibb_already_opened
            }
            is KaspaGiftState.Returned -> if (isOwn) R.string.covuibb_its_yours_again else R.string.covuibb_not_opened_in_time
        }
    )
    val bump by animateFloatAsState(
        if (justOpened) 1.1f else 1f,
        if (justOpened) spring(dampingRatio = 0.45f, stiffness = 440f) else spring(dampingRatio = 0.7f, stiffness = 250f),
        label = "giftBump",
    )

    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.linksbb_kaspa_gift))
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            // the gift, and the giver's picture on it (unscaled by the bump, as iOS's overlay after `scaleEffect`)
            Box(Modifier.size(148.dp)) {
                Box(Modifier.scale(bump).size(148.dp).background(KaspaTeal.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                    AnimatedContent(
                        targetState = state is KaspaGiftState.Opened,
                        contentAlignment = Alignment.Center,
                        transitionSpec = {
                            val spec = spring<Float>(dampingRatio = 0.6f, stiffness = 195f)
                            val enter = scaleIn(spec, initialScale = if (targetState) 0.2f else 1.6f) + fadeIn(spec)
                            val exit = scaleOut(spec, targetScale = if (initialState) 0.2f else 1.6f) + fadeOut(spec)
                            (enter togetherWith exit).using(SizeTransform(clip = false))
                        },
                        label = "giftOpened",
                    ) { isOpened ->
                        if (isOpened) {
                            Image(painterResource(R.drawable.ic_kaspa_logo), contentDescription = null, modifier = Modifier.size(104.dp))
                        } else {
                            Icon(com.kachat.app.ui.theme.IosSymbols.GiftFill, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(80.dp))
                        }
                    }
                }
                // the giver's picture on the gift, their own or the default one (iOS 68c27b0d): 56 with a 4-wide ring of the
                // background centered on its edge, 6 past the corner
                if (!isOwn) {
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 8.dp, y = 8.dp)
                            .size(60.dp)
                            .background(colors.background, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        com.kachat.app.ui.screens.ContactAvatar(imageUrl = null, fallbackText = "", size = 52.dp, address = giver)
                    }
                }
            }
            if (amount != null) {
                KachatFitText(
                    WaitingPeriodText.amount(amount), color = colors.textPrimary, fontSize = 40.sp, fontWeight = FontWeight.Bold,
                    fontFamily = IosRoundedFontFamily, minScale = 0.5f,
                )
            }
            Text(
                line,
                color = if (amount == null) colors.textPrimary else colors.textSecondary,
                fontSize = if (amount == null) 20.sp else 17.sp,
                fontWeight = if (amount == null) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
            problem?.let { Text(it, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center) }
        }
        if (state is KaspaGiftState.Waiting) {
            SendContinueButton(
                title = stringResource(if (isBusy) R.string.covuibb_opening else if (isOwn) R.string.covuibb_take_it_back else R.string.kp55_open),
                isEnabled = !isBusy,
                onCancel = { if (!isBusy) onClose() },
                action = { if (isOwn) asksTakeBack = true else openIt() },
            )
        } else {
            SendContinueButton(
                title = stringResource(if (state.isOver) R.string.done else R.string.close),
                isEnabled = true,
                action = onClose,
            )
        }
    }
    PanelQuestion(
        question = if (asksTakeBack) PanelMenu.Question(stringResource(R.string.covuibb_take_back_title), com.kachat.app.services.accountString(R.string.covuibb_take_back_note)) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.covuibb_take_it_back), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward) { openIt() },
            FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
        ),
        onDone = { asksTakeBack = false },
    )
}

/**
 * A gift's link, or an invite's (iOS 7e0a520b), over whatever is on screen (iOS `KaspaGiftLinkPresenter`). A link someone made
 * their account from comes up by itself as the account opens (iOS 5.7, owner 2026-12-30), before the backup is asked for
 * ([com.kachat.app.ui.screens.BackupReminderHost] waits for it to close). Signed out it isn't here at all, and the link waits.
 */
@Composable
fun KaspaGiftLinkHost(walletViewModel: WalletViewModel) {
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf<KaspaGiftLinkRouter.Link?>(null) }
    LaunchedEffect(Unit) {
        KaspaGiftLinkRouter.pending.collect { pending ->
            // a gift or an invite, the same way (iOS 7e0a520b `GiftOrInviteView`)
            val link = pending ?: return@collect
            // asking for a gift is a chat with whoever it's asked of: a wallet-only account says so (iOS 8004db51)
            if (com.kachat.app.services.WalletOnly.isOn && link is KaspaGiftLinkRouter.Link.Ask) {
                if (KaspaGiftLinkRouter.pending.compareAndSet(link, null)) {
                    com.kachat.app.services.AccountKind.sayNotHere()
                }
                return@collect
            }
            // a post, profile or Posts search over the tabs would sit on top of it (iOS audit 2026-12-04 M11); a route out, so
            // a composer it closes drops what waited for it (iOS 7d3fc478, audit 2026-12-08-2 L27)
            KaPostsDock.routeOut()
            // Whatever is closing has gone by then. The link stays pending until it's shown (iOS 1e8a5e22, audit 2026-12-06
            // M14): taken out first, a host that left in between lost it. A sheet already up (a link tapped in Message
            // Requests) is no problem here: each sheet is its own window, and this one comes up over it.
            scope.launch {
                delay(600L)
                if (!KaspaGiftLinkRouter.pending.compareAndSet(link, null)) return@launch
                shown = link
            }
        }
    }
    shown?.let { link ->
        key(link) {
            var isBusy by remember { mutableStateOf(false) }
            IosFullSheet(onDismissed = { if (shown == link) shown = null }, swipeToDismiss = !isBusy) { close ->
                GiftOrInviteContent(link, walletViewModel, onClose = close, onBusyChange = { isBusy = it })
            }
        }
    }
}

// Gift Kaspa's own parts of Send Kaspa (iOS bbb15042 `WithdrawKaspaView`, "A gift's setup, its calendar and its QR code")

/**
 * What Send Kaspa's fixed recipient is (iOS 1e8a5e22 `WithdrawKaspaView.FixedRecipient`). Only Kaspa put under a waiting
 * period gets that rule's minimum, title and warning; a gift for someone who asked had all three by mistake ("Add at least
 * 0.5 KAS" for a 0.2 KAS gift, owner 2026-12-06). The request pot's least is what takes requests (audit 2026-12-06 L3).
 * Every fixed recipient's caller says which (L6); none, the invite pot, gets none of them.
 */
enum class SendFixedRecipient { GIFT_REQUEST_POT, PERSON }

/** The least a fixed recipient takes, or null for none (iOS 1e8a5e22 `giftProblem`): the invite pot's, or
 *  the request pot's coin least plus one request's fee, what takes requests (audit 2026-12-06 L3: 0.1 KAS took none). */
fun sendFixedRecipientLeast(isForInvites: Boolean, fixedRecipient: SendFixedRecipient?): Long? = when {
    isForInvites -> com.kachat.app.services.invites.InviteContracts.LEAST_ADDED_SOMPI
    fixedRecipient == SendFixedRecipient.GIFT_REQUEST_POT ->
        com.kachat.app.services.covenants.GiftRequestPot.LEAST + com.kachat.app.services.covenants.GiftRequestPot.MAX_FEE
    else -> null
}

/** Over the keypad: where the Kaspa leaves from and when the gift expires, a pill each; a tap on either goes to its own step
 *  and back (iOS 7d3fc478 `giftPills`, owner 2026-12-08: time frames are never a row of pills). [expiresTitle]: the length
 *  picked, or the date. */
@Composable
internal fun KaspaGiftSetup(
    sourceName: String,
    onFrom: () -> Unit,
    expiresTitle: String,
    onExpires: () -> Unit,
    /** Under a chat's composer (iOS 7d3fc478 `giftSetupSlim`, `giftPills(compact: true)`): smaller pills. */
    compact: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GiftSetupPill(stringResource(R.string.from), sourceName, Modifier.weight(1f, fill = false), compact, onFrom)
        GiftSetupPill(stringResource(R.string.kn_expires), expiresTitle, Modifier.weight(1f, fill = false), compact, onExpires)
    }
}

/** One of the gift's pills over the keypad: its name, what's set, and a chevron. */
@Composable
private fun GiftSetupPill(label: String, value: String, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val fontSize = if (compact) 12.sp else 15.sp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .sendKaspaGlass(if (compact) 16.dp else 18.dp)
            .clickable(role = Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(horizontal = if (compact) 12.dp else 14.dp, vertical = if (compact) 8.dp else 9.dp),
    ) {
        Text(label, color = colors.textSecondary, fontSize = fontSize, maxLines = 1)
        Text(
            value, color = colors.textPrimary, fontSize = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(if (compact) 13.dp else 16.dp))
    }
}

/**
 * Expires' choices (iOS 7d3fc478 `expiryStep`): each length a row with a check on the one picked (a tap takes it and goes
 * back), then Choose a Date, which opens [calendar] under it; the step's Done takes the date.
 */
@Composable
internal fun ColumnScope.KaspaGiftExpiryChoices(
    lifetimeMs: Long?,
    choosingDate: Boolean,
    onLifetime: (Long) -> Unit,
    onChooseDate: () -> Unit,
    calendar: @Composable ColumnScope.() -> Unit,
    /** Under a chat's composer (iOS 7d3fc478 `inlineChat`): no question, lower rows. */
    compact: Boolean = false,
) {
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = if (compact) 6.dp else 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!compact) Text(stringResource(R.string.covuibb_how_long_to_open), color = LocalAppColors.current.textSecondary, fontSize = 15.sp)
        KaspaGift.LIFETIMES_MS.forEach { lifetime ->
            ExpiryRow(remember(lifetime) { KaspaGiftText.length(lifetime) }, isPicked = !choosingDate && lifetimeMs == lifetime, compact = compact) { onLifetime(lifetime) }
        }
        ExpiryRow(stringResource(R.string.covuibb_choose_a_date), isPicked = choosingDate, compact = compact) { if (!choosingDate) onChooseDate() }
        if (choosingDate) {
            // the calendar scrolls on its own: given a height of its own inside this list
            Column(modifier = Modifier.fillMaxWidth().height(560.dp)) { calendar() }
        }
    }
}

/** One of Expires' choices: a row, a check on the one picked. */
@Composable
private fun ExpiryRow(title: String, isPicked: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val shape = RoundedCornerShape(14.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 42.dp else 48.dp)
            .clip(shape)
            .background(colors.surface)
            .border(if (isPicked) 1.5.dp else 0.8.dp, if (isPicked) KaspaTeal else com.kachat.app.ui.theme.KPalette.hairline, shape)
            .clickable(role = Role.RadioButton) {
                haptic(IosHaptic.SELECTION)
                onClick()
            }
            // TalkBack reads the picked one as selected (iOS `.isSelected`)
            .semantics { selected = isPicked }
            .padding(horizontal = 16.dp),
    ) {
        Text(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.weight(1f))
        if (isPicked) Icon(Icons.Filled.Check, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
    }
}

/** A pill of the calendar's quarter-hour row. */
@Composable
private fun LifetimePill(title: String, isPicked: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (isPicked) KaspaTeal else colors.surface)
            .then(if (isPicked) Modifier else Modifier.border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape))
            .clickable(role = Role.Tab) {
                haptic(IosHaptic.SELECTION)
                onClick()
            }
            .padding(horizontal = 14.dp, vertical = 9.dp),
    ) {
        Text(title, color = if (isPicked) Color.Black else colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** The calendar the moment a gift ends is picked on, five minutes to a year from now: the month, and the day's quarters of an
 *  hour under it (iOS ecf192bc `QuarterHourCalendar`), Material's calendar having no clock and its clock every minute.
 *  [onChange] gets the moment, in milliseconds; [endsOn] says when a gift until then would end. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ColumnScope.KaspaGiftCalendar(initialMs: Long, endsOn: (Long) -> Long?, onChange: (Long) -> Unit) {
    val zone = remember { TimeZone.getDefault() }
    val opened = remember { System.currentTimeMillis() }
    val earliest = remember { CovenantTime.earliestGiftDay(opened) }
    val latest = remember { opened + KaspaGift.LONGEST_MS }
    var moment by remember { mutableLongStateOf(CovenantTime.giftUntil(null, initialMs, opened)) }
    val first = remember { CovenantTime.utcDay(earliest, zone) }
    val last = remember { CovenantTime.utcDay(latest, zone) }
    val dateState = rememberDatePickerState(
        initialSelectedDateMillis = remember { CovenantTime.utcDay(moment, zone) },
        selectableDates = remember {
            object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean = utcTimeMillis in first..last
            }
        },
    )
    val day = dateState.selectedDateMillis ?: CovenantTime.utcDay(moment, zone)
    val times = remember(day) { CovenantTime.quarters(day, zone, earliest, latest) }
    val latestChange by rememberUpdatedState(onChange)
    val timeList = rememberLazyListState(initialFirstVisibleItemIndex = remember { maxOf(0, times.indexOf(moment) - 1) })
    LaunchedEffect(times) {
        // the same time on another day, or the nearest there is
        if (moment !in times) CovenantTime.sameTime(moment, times, zone)?.let { moment = it }
        timeList.scrollToItem(maxOf(0, times.indexOf(moment) - 1))
    }
    LaunchedEffect(moment) { latestChange(moment) }
    // the calendar is when it ends, not now
    val ends = remember(moment) { endsOn(CovenantTime.giftUntil(null, moment, System.currentTimeMillis())) }
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(top = 12.dp, bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SendStepQuestion(stringResource(R.string.covuibb_how_long_to_open), Modifier.padding(horizontal = 20.dp))
        DatePicker(state = dateState, title = null, headline = null, showModeToggle = false, modifier = Modifier.padding(horizontal = 8.dp))
        LazyRow(
            state = timeList,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(times, key = { it }) { time ->
                LifetimePill(remember(time) { KaspaGiftText.time(time) }, isPicked = time == moment) { moment = time }
            }
        }
        if (ends != null) {
            Text(
                // when it can really come back, as the list says (iOS 1e8a5e22, audit 2026-12-06 L4)
                stringResource(R.string.covuibb_not_opened_by, KaspaGiftText.day(KaspaGiftText.yoursAgain(ends))),
                color = LocalAppColors.current.textSecondary, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )
        }
    }
}

/** What it all was for (iOS `giftLinkStep`): the code to scan beside you, and the link for anyone else. */
@Composable
internal fun KaspaGiftReady(link: KaspaGiftLink, amountSompi: Long?, onDone: () -> Unit) {
    val colors = LocalAppColors.current
    Column(Modifier.fillMaxSize().background(qrScreenBackground())) {
        SendStepHeader(stringResource(R.string.covuibb_gift_is_ready))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // when it can really come back (iOS 1e8a5e22, audit 2026-12-06 L4)
            KaspaGiftAmount(amountSompi, stringResource(R.string.covuibb_not_opened_by, remember(link) { KaspaGiftText.day(KaspaGiftText.yoursAgain(link.expiresAt)) }))
            KaspaGiftQr(link)
            // where Kaspa Gifts is now (iOS 7d3fc478, audit 2026-12-07-4 L5)
            Text(stringResource(R.string.a7db734_find_gift_again), color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
        }
        SendContinueButton(title = stringResource(R.string.done), isEnabled = true, action = onDone)
    }
}

/**
 * A pushed screen's inline bar (iOS `.navigationBarTitleDisplayMode(.inline)`), as Manage Addresses
 * draws its own: the back button, the title centred, [actions] at the right. (It was the kUSDT
 * screens' `TokenPushedTopBar` until they left with Trestly, iOS cf8b57dd.)
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun GiftPushedTopBar(
    title: String,
    onBack: (() -> Unit)?,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val colors = com.kachat.app.ui.theme.LocalAppColors.current
    androidx.compose.material3.CenterAlignedTopAppBar(
        title = {
            androidx.compose.material3.Text(
                title,
                color = colors.textPrimary,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            if (onBack != null) {
                com.kachat.app.ui.screens.SheetBarBackButton(
                    onClick = onBack,
                    modifier = androidx.compose.ui.Modifier.padding(start = 12.dp),
                )
            }
        },
        actions = actions,
        colors = androidx.compose.material3.TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background),
    )
}
