package com.kachat.app.ui.screens.tokens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowCircleUp
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.SwapHorizontalCircle
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.models.SwapCoin
import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.SwapService
import com.kachat.app.services.WalletService
import com.kachat.app.models.SwapAddress
import com.kachat.app.ui.screens.ActionSheetContainer
import com.kachat.app.ui.screens.BlockedAddressNote
import com.kachat.app.ui.screens.QuantumProtection
import com.kachat.app.ui.screens.QuantumProtectionTag
import com.kachat.app.ui.screens.RecentAddressListLoad
import com.kachat.app.services.WalletManager
import androidx.compose.material.icons.filled.Lock
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.selected
import com.kachat.app.ui.screens.ActionSheetRow
import com.kachat.app.ui.screens.CoverDock
import com.kachat.app.ui.screens.IosBarTextButton
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.IosSearchField
import com.kachat.app.ui.screens.IosSheetNavBar
import com.kachat.app.ui.screens.IosToasts
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.KaspaAmountGrouping
import com.kachat.app.ui.screens.OwnAddressList
import com.kachat.app.ui.screens.SelectablePill
import com.kachat.app.ui.screens.SendSource
import com.kachat.app.ui.screens.SendStepQuestion
import com.kachat.app.ui.screens.SheetBarBackButton
import com.kachat.app.ui.screens.SheetBarButton
import com.kachat.app.ui.screens.SheetNavBar
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.asImageBitmap
import com.kachat.app.ui.screens.rememberScreenRunning
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.IosAlertDialog
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.SendFeeModel
import com.kachat.app.ui.screens.amount
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.showAddressCopiedToast
import com.kachat.app.viewmodels.PortfolioViewModel
import com.kachat.app.viewmodels.SwapViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** iOS's orange (pending statuses, the deposit tag's warning) and green / red. */
private val SwapOrange = Color(0xFFFF9500)
private val SwapGreen = Color(0xFF34C759)
private val SwapRed = Color(0xFFFF3B30)

/**
 * Where Swap opens (iOS cf8b57dd `SwapView.Start`): Buy Kaspa with Crypto (what to pay with: the
 * Wallet's Buy and the funding cards'), Swap (the order, a coin on either side through ChangeNOW),
 * or the history. (Swap > kUSDT and the debit card's kUSDT order left with Trestly, iOS cf8b57dd.)
 */
enum class SwapStart { BUY, SWAP, HISTORY }

/** Swap: the side whose coin is being picked (iOS 5d9bb760 `CoinSide`). */
internal enum class SwapCoinSide { PAY, GET }

/**
 * A coin picked for one side of Swap (iOS 5d9bb760 `pickCoin`). Kaspa is always one side:
 * picking it moves it to that side, and picking another coin there moves Kaspa to the other.
 * Returns whether the direction flips, and the other coin to set (null: unchanged). Pure, for tests.
 */
internal data class SwapCoinPick(val flip: Boolean, val otherCoin: SwapCoin?)

internal fun swapCoinPick(coin: SwapCoin, side: SwapCoinSide, kasIsSendSide: Boolean): SwapCoinPick {
    val kasOnPickedSide = (side == SwapCoinSide.PAY) == kasIsSendSide
    return if (coin == SwapCoin.KAS) SwapCoinPick(flip = !kasOnPickedSide, otherCoin = null)
    else SwapCoinPick(flip = kasOnPickedSide, otherCoin = coin)
}

/** Swap's coin picker: Kaspa and every ChangeNOW coin (iOS cf8b57dd). */
internal fun swapOtherPickerCoins(): List<SwapCoin> = SwapCoinChoices.everyCoin(includingKaspa = true)

/** The coin Swap opens with (iOS cf8b57dd): the list's first. */
internal fun swapOtherFirstCoin(fallback: SwapCoin): SwapCoin =
    SwapCoinChoices.everyCoin(includingKaspa = false).firstOrNull() ?: fallback

/** The screens after the first (iOS `SwapView.Step`; the kUSDT steps left, iOS cf8b57dd). */
internal sealed class SwapStep {
    /** Buying Kaspa: where it lands, before the amounts (Swap: after, then the exchange). */
    data object Destination : SwapStep()
    data object Form : SwapStep()
    data class Deposit(val id: String) : SwapStep()
    data class Complete(val id: String) : SwapStep()

    /** The deposit and the completion hide the back button (iOS `navigationBarBackButtonHidden`). */
    val canGoBack: Boolean get() = this is Destination || this is Form

    /** AnimatedContent's key: one per screen. */
    val key: String get() = when (this) {
        Destination -> "destination"
        Form -> "form"
        is Deposit -> "deposit-$id"
        is Complete -> "complete-$id"
    }
}

/**
 * The pair picked on a coin screen (iOS `choosePair`): Kaspa is always one side, so which side it
 * is on sets the direction and the other coin is the pair's. Buying lands on the Chatting Address
 * when opened to fund it, else on a fresh address, and asks where it lands as its own step; selling
 * goes straight to the order (iOS 09c9e601).
 */
internal data class SwapPairPlan(val kasSends: Boolean, val otherCoin: SwapCoin, val landOnChatting: Boolean, val next: SwapStep)

internal fun swapPairPlan(first: SwapCoin, second: SwapCoin, buyToChatting: Boolean): SwapPairPlan {
    val kasSends = first == SwapCoin.KAS
    return SwapPairPlan(
        kasSends = kasSends,
        otherCoin = if (kasSends) second else first,
        landOnChatting = !kasSends && buyToChatting,
        next = if (kasSends) SwapStep.Form else SwapStep.Destination,
    )
}

/**
 * Swap, full screen over the Wallet tab (iOS 824a30bb `.fullScreenCover(item: $swapCover) {
 * SwapView(start:) }`): up from the bottom, the dock out of the way while it shows, Back or Done
 * to close. Null [start] is closed; the start it opened with stays while it slides away.
 */
@Composable
fun SwapCover(start: SwapStart?, onDismiss: () -> Unit) {
    var shown by remember { mutableStateOf(start) }
    if (start != null) shown = start
    AnimatedVisibility(
        visible = start != null,
        enter = slideInVertically(tween(350)) { it },
        exit = slideOutVertically(tween(300)) { it },
    ) {
        CoverDock()
        BackHandler(onBack = onDismiss)
        Box(
            Modifier
                .fillMaxSize()
                .background(LocalAppColors.current.background)
                // nothing behind the cover takes a tap
                .pointerInput(Unit) { detectTapGestures { } },
        ) {
            shown?.let { SwapScreen(start = it, onDone = onDismiss) }
        }
    }
}

/**
 * iOS `SwapView`: "Before You Swap" until ChangeNOW's agreement is accepted on this account (the
 * history is only a list: no agreement needed to read it), then the steps from [start].
 * [buyToChatting]: opened to fund the chatting address, bought Kaspa is set to land there.
 */
@Composable
fun SwapScreen(
    start: SwapStart,
    onDone: () -> Unit,
    buyToChatting: Boolean = false,
    viewModel: SwapViewModel = hiltViewModel(),
) {
    val swap = viewModel.service
    val haptic = rememberHaptics()
    // Swap went away: an exchange still being set up is let go, so a reopened Swap never shows a
    // spinning button (iOS 5d9bb760 `.onDisappear { swapScreenClosed() }`, audit 2026-12-01 M4;
    // iOS cf8b57dd).
    DisposableEffect(swap) {
        onDispose { swap.swapScreenClosed() }
    }
    if (swap.agreementsAccepted || start == SwapStart.HISTORY) {
        SwapMain(viewModel, start, buyToChatting, onDone)
    } else {
        SwapAgreementsPage(onCancel = onDone, onAccept = {
            haptic(IosHaptic.SUCCESS)
            swap.acceptAgreements()
        })
    }
}

/** The app's own [WalletViewModel] (the activity's), else this screen's. */
@Composable
internal fun rememberSwapWalletViewModel(): WalletViewModel {
    val activity = generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }
        .firstOrNull { it is androidx.activity.ComponentActivity } as? androidx.activity.ComponentActivity
    return if (activity != null) hiltViewModel(activity) else hiltViewModel()
}

@Composable
private fun SwapMain(viewModel: SwapViewModel, start: SwapStart, buyToChatting: Boolean, onDone: () -> Unit) {
    val swap = viewModel.service
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val portfolioViewModel: PortfolioViewModel = hiltViewModel()
    val walletViewModel = rememberSwapWalletViewModel()

    var path by remember { mutableStateOf(listOf<SwapStep>()) }
    var selectedSwapId by remember { mutableStateOf<String?>(null) }
    /** Swap (iOS cf8b57dd `isSwap`): a coin on either side through ChangeNOW. Otherwise the Buy
     *  Kaspa with Crypto flow. */
    val isSwap = start == SwapStart.SWAP
    /** Swap: the side whose coin is being picked. */
    var coinPickerSide by remember { mutableStateOf<SwapCoinSide?>(null) }
    /** Swap selling Kaspa: the From row's chooser is up (iOS bbb15042). */
    var choosingSaleSource by remember { mutableStateOf(false) }
    /** Buy/Sell History's Select (iOS 5d9bb760, owner 2026-12-01): no trash per row; Select picks
     *  swaps (or all) and deletes them together. */
    var selectingHistory by remember { mutableStateOf(false) }
    var selectedSwapIds by remember { mutableStateOf(setOf<String>()) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    /** Add to Portfolio's sheet for a swap ([AddToPortfolioSheet], iOS 5d9bb760), and its swap. */
    var portfolioCandidate by remember { mutableStateOf<com.kachat.app.ui.screens.portfolio.PortfolioCandidateTransaction?>(null) }
    var pendingPortfolioSwapId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // The "where" step's choice, kept here so it is still there coming back from the order
    // (iOS's NavigationStack keeps the step's state).
    var destinationChoosing by remember { mutableStateOf(false) }
    var destinationPicked by remember { mutableStateOf<String?>(null) }

    fun push(step: SwapStep) { path = path + step }
    fun pop() { if (path.isNotEmpty()) path = path.dropLast(1) }

    /** Add to Portfolio, from the completion screen or a swap's details: the same two steps as a
     *  transaction's (iOS 5d9bb760, owner 2026-12-01). [afterClose]: the details sheet is still
     *  closing, so the new sheet opens a moment later. */
    fun addToPortfolio(entry: SwapTransaction, afterClose: Boolean = false) {
        val candidate = SwapService.portfolioCandidate(entry)
        if (candidate == null) {
            IosToasts.show(context.getString(R.string.swap_couldnt_read_amounts))
            return
        }
        pendingPortfolioSwapId = entry.id
        if (afterClose) {
            scope.launch {
                delay(350)
                portfolioCandidate = candidate
            }
        } else {
            portfolioCandidate = candidate
        }
    }

    /** The pair set up, without moving on (iOS 09c9e601 `preparePair`). */
    fun preparePair(first: SwapCoin, second: SwapCoin): SwapPairPlan {
        val plan = swapPairPlan(first, second, buyToChatting)
        if (swap.kasIsSendSide != plan.kasSends) swap.flipDirection()
        swap.chooseOtherCoin(plan.otherCoin)
        swap.typeAmount("")
        if (plan.landOnChatting) swap.useChattingToAddress() else swap.useFreshToAddress()
        destinationChoosing = false
        destinationPicked = null
        return plan
    }

    fun choosePair(first: SwapCoin, second: SwapCoin) {
        push(preparePair(first, second).next)
    }

    /** A coin picked for one side of Swap (iOS 5d9bb760 `pickCoin`). */
    fun pickCoin(coin: SwapCoin, side: SwapCoinSide) {
        val pick = swapCoinPick(coin, side, swap.kasIsSendSide)
        if (pick.flip) swap.flipDirection()
        pick.otherCoin?.let { swap.chooseOtherCoin(it) }
    }

    // A new Buy or Swap starts with nothing picked: an address picked for an earlier swap never
    // carries in (release audit 2026-11-29 N2, iOS e0ecf6ec SwapView's root). Once per screen, not
    // again when the first step comes back from the next one.
    var pickResetDone by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(start) {
        if (!pickResetDone) {
            // Swap: a coin on either side, Kaspa bought to start with
            if (start == SwapStart.SWAP) preparePair(swapOtherFirstCoin(swap.otherCoin), SwapCoin.KAS)
            if (swapStartResetsPick(start)) swap.resetPickedAddress()
        }
        pickResetDone = true
    }
    // the last swap deleted: nothing left to select
    LaunchedEffect(swap.history.isEmpty()) {
        if (swap.history.isEmpty()) {
            selectingHistory = false
            selectedSwapIds = emptySet()
        }
    }

    // a ChangeNOW exchange made: its deposit screen. A sale's source address is filed by the
    // service with the exchange, as it was when the exchange was asked for (iOS 46bde0ad, audit
    // 2026-12-01-2 L8). A failure is said on the step that made it ([SwapFailureNote], M1): a
    // toast could sit under the step.
    val failureHaptic = rememberHaptics()
    LaunchedEffect(Unit) {
        snapshotFlow { swap.createSwapState.status }.drop(1).collect { status ->
            when (status) {
                SwapService.CreateSwapStatus.SUCCESS -> swap.createSwapState.result?.let { created ->
                    push(SwapStep.Deposit(created.transaction.id))
                }
                SwapService.CreateSwapStatus.FAILED -> failureHaptic(IosHaptic.ERROR)
                else -> Unit
            }
        }
    }
    BackHandler(enabled = path.lastOrNull()?.canGoBack == true) {
        focusManager.clearFocus()
        pop()
    }

    val swapTitle = stringResource(R.string.wallet_swap)
    val formTitle = when {
        isSwap -> swapTitle
        swap.kasIsSendSide -> stringResource(R.string.buysell_sell_kaspa_for, swap.otherCoin.displayName)
        else -> stringResource(R.string.buysell_buy_kaspa_with, swap.otherCoin.displayName)
    }
    val top = path.lastOrNull()
    val title = when (top) {
        null -> when (start) {
            SwapStart.BUY -> stringResource(R.string.buysell_buy_kaspa)
            SwapStart.SWAP -> swapTitle
            SwapStart.HISTORY -> stringResource(R.string.buysell_history)
        }
        SwapStep.Destination -> if (isSwap) swapTitle else stringResource(R.string.buysell_buy_kaspa)
        SwapStep.Form -> formTitle
        is SwapStep.Deposit -> stringResource(R.string.buysell_send_payment)
        is SwapStep.Complete -> {
            val entry = swap.history.firstOrNull { it.id == top.id }
            stringResource(if (entry?.toTicker == "kas") R.string.buysell_purchase_complete else R.string.buysell_sale_complete)
        }
    }

    /** The order (iOS `formScreen`): on Swap, a coin picker on either side, the flip button, and
     *  Swap; into Kaspa, Swap asks where it lands next, then the exchange is made. Out of Kaspa,
     *  From is picked on the order itself, so Swap makes the exchange at once (iOS bbb15042, owner
     *  2026-12-04). */
    @Composable
    fun swapForm() {
        SwapFormPage(
            swap = swap,
            walletViewModel = walletViewModel,
            onChooseSaleSource = { choosingSaleSource = true },
            isSwap = isSwap,
            onCoinTap = if (isSwap) ({ side: SwapCoinSide -> coinPickerSide = side }) else null,
            onSwap = {
                if (isSwap && !swapAsksSaleSource(isSwap, swap.isCoinSale)) {
                    // where the Kaspa lands is asked next, then the exchange is made
                    push(SwapStep.Destination)
                } else {
                    swap.executeSwap()
                }
            },
        )
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(colors.background)) {
        // the back button (where it shows) on the left, Done on the right (iOS 5d9bb760)
        // the order's title: the coin's whole name, on two lines if it needs them (iOS 4ada9c85:
        // "USDC Coin (Polygon)" was cut to "USDC Co…")
        val wholeTitle = top == SwapStep.Form || (top == null && start == SwapStart.SWAP)
        val wholeTitleView: @Composable (Modifier) -> Unit = { titleModifier ->
            SwapWrapFitText(
                title,
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                minScale = 0.8f,
                textAlign = TextAlign.Center,
                modifier = titleModifier,
            )
        }
        SheetNavBar(
            title = title,
            modifier = Modifier.statusBarsPadding(),
            titleView = wholeTitleView.takeIf { wholeTitle },
            // Done at the top right on every screen (iOS 5d9bb760, owner 2026-12-01); Buy/Sell
            // History's Select at the top left
            leading = {
                if (top == null) {
                    if (start == SwapStart.HISTORY && swap.history.isNotEmpty()) {
                        SheetBarButton(
                            stringResource(if (selectingHistory) R.string.cancel else R.string.kp_select_85982),
                            onClick = {
                                selectingHistory = !selectingHistory
                                selectedSwapIds = emptySet()
                            },
                        )
                    }
                } else if (top.canGoBack) {
                    SheetBarBackButton(onClick = {
                        focusManager.clearFocus()
                        pop()
                    })
                }
            },
            trailing = {
                SheetBarButton(stringResource(R.string.done), onClick = onDone)
            },
        )
        AnimatedContent(
            targetState = path,
            contentKey = { it.lastOrNull()?.key ?: "root" },
            transitionSpec = {
                when {
                    targetState.size > initialState.size ->
                        slideInHorizontally(tween(300)) { it } togetherWith slideOutHorizontally(tween(300)) { -it / 3 }
                    targetState.size < initialState.size ->
                        slideInHorizontally(tween(300)) { -it / 3 } togetherWith slideOutHorizontally(tween(300)) { it }
                    else -> fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "swap-steps",
        ) { shownPath ->
            Box(Modifier.fillMaxSize().background(colors.background)) {
                when (val step = shownPath.lastOrNull()) {
                    null -> when (start) {
                        SwapStart.BUY -> SwapCoinChoiceList(
                            question = stringResource(R.string.buysell_pay_with_question),
                            coins = SwapCoinChoices.everyCoin(includingKaspa = false),
                            onPick = { coin -> choosePair(coin, SwapCoin.KAS) },
                        )
                        SwapStart.SWAP -> swapForm()
                        SwapStart.HISTORY -> SwapHistoryPage(
                            history = swap.history,
                            selecting = selectingHistory,
                            selectedIds = selectedSwapIds,
                            onOpen = { selectedSwapId = it.id },
                            onToggle = { entry ->
                                selectedSwapIds = if (entry.id in selectedSwapIds) selectedSwapIds - entry.id else selectedSwapIds + entry.id
                            },
                            onSelectAll = { all -> selectedSwapIds = if (all) swap.history.map { it.id }.toSet() else emptySet() },
                            onDelete = { confirmDeleteSelected = true },
                        )
                    }
                    SwapStep.Destination -> SwapDestinationStep(
                        swap = swap,
                        viewModel = viewModel,
                        walletViewModel = walletViewModel,
                        choosing = destinationChoosing,
                        onChoosingChange = { destinationChoosing = it },
                        picked = destinationPicked,
                        onPickedChange = { destinationPicked = it },
                        // Swap into Kaspa: where it lands, then the exchange is made
                        executes = isSwap,
                        onContinue = { if (isSwap) swap.executeSwap() else push(SwapStep.Form) },
                    )
                    SwapStep.Form -> swapForm()
                    is SwapStep.Deposit -> SwapDepositScreen(
                        service = swap,
                        swapId = step.id,
                        walletViewModel = walletViewModel,
                        // finished: the completion takes the deposit's place
                        onFinished = { path = path.dropLast(1) + SwapStep.Complete(step.id) },
                    )
                    is SwapStep.Complete -> SwapCompleteScreen(
                        service = swap,
                        swapId = step.id,
                        onAddToPortfolio = { addToPortfolio(it) },
                        onDone = onDone,
                    )
                }
            }
        }
    }
    }

    selectedSwapId?.let { id ->
        val detail = swap.history.firstOrNull { it.id == id }
        if (detail == null) {
            selectedSwapId = null
        } else {
            IosFullSheet(onDismissed = { selectedSwapId = null }, swipeToDismiss = true, grouped = true) { close ->
                val kaspaExplorer by viewModel.kaspaExplorer.collectAsState(initial = com.kachat.app.models.KaspaExplorer.default)
                SwapDetailPage(
                    swap = detail,
                    service = swap,
                    kaspaExplorer = kaspaExplorer,
                    onDone = close,
                    onAddToPortfolio = {
                        // after the details sheet has gone: a sheet can't open under one still
                        // closing (iOS 5d9bb760)
                        if (SwapService.portfolioCandidate(detail) == null) {
                            IosToasts.show(context.getString(R.string.swap_couldnt_read_amounts))
                        } else {
                            close()
                            addToPortfolio(detail, afterClose = true)
                        }
                    },
                )
            }
        }
    }
    // Swap: a coin for one side (Kaspa or any ChangeNOW coin)
    coinPickerSide?.let { side ->
        key(side) {
            IosFullSheet(onDismissed = { coinPickerSide = null }, swipeToDismiss = true) { close ->
                Column(Modifier.fillMaxSize().background(colors.background)) {
                    IosSheetNavBar(
                        title = stringResource(R.string.swap_choose_a_coin),
                        leading = { IosBarTextButton(stringResource(R.string.cancel), onClick = close) },
                    )
                    Box(Modifier.weight(1f)) {
                        SwapCoinChoiceList(
                            question = stringResource(if (side == SwapCoinSide.PAY) R.string.buysell_pay_with_question else R.string.swap_what_get_question),
                            coins = remember { swapOtherPickerCoins() },
                            onPick = { coin ->
                                pickCoin(coin, side)
                                close()
                            },
                        )
                    }
                }
            }
        }
    }
    // Swap selling Kaspa: where it comes from, from the order's From row (iOS bbb15042)
    if (choosingSaleSource) {
        IosFullSheet(onDismissed = { choosingSaleSource = false }, swipeToDismiss = true) { close ->
            SwapSaleSourceSheet(swap = swap, walletViewModel = walletViewModel, onCancel = close) { target ->
                swap.setSaleSource(target)
                close()
            }
        }
    }
    // Add to Portfolio: the same two steps as a transaction's (iOS 5d9bb760, owner 2026-12-01):
    // which portfolio, then what's being recorded, to check and change
    portfolioCandidate?.let { candidate ->
        com.kachat.app.ui.screens.portfolio.AddToPortfolioSheet(
            candidate = candidate,
            viewModel = portfolioViewModel,
            onDismiss = {
                portfolioCandidate = null
                pendingPortfolioSwapId = null
            },
            onAdded = { name ->
                pendingPortfolioSwapId?.let { swap.markAddedToPortfolio(it) }
                pendingPortfolioSwapId = null
                IosToasts.show(context.getString(R.string.kp_added_to_2c931, name))
            },
        )
    }
    // Buy/Sell History's Delete asks in the app's panel (iOS 4b37172c; an alert before), over the whole stack
    if (confirmDeleteSelected) {
        val count = selectedSwapIds.size
        com.kachat.app.ui.components.PanelQuestion(
            question = com.kachat.app.ui.components.PanelMenu.Question(
                if (count == 1) stringResource(R.string.swap_delete_title)
                else stringResource(R.string.swap_delete_n_swaps, count),
                stringResource(R.string.swap_delete_message),
            ),
            choices = listOf(
                com.kachat.app.ui.components.FloatingActionItem(
                    stringResource(R.string.delete), Icons.Filled.Delete, isDestructive = true,
                ) {
                    selectedSwapIds.forEach { swap.deleteSwap(it) }
                    selectedSwapIds = emptySet()
                    selectingHistory = false
                },
                com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Filled.Close),
            ),
            onDone = { confirmDeleteSelected = false },
        )
    }
}

// The order

/**
 * The order (iOS 824a30bb `swapFormPage`): Buy Kaspa with a coin or Sell Kaspa for one, "You Pay"
 * and "You Get" either typed, both grouped by thousands as you type; no Receiving KAS At row. On
 * Swap ([isSwap], the Wallet's Swap, iOS 5d9bb760) the flip button sits between the two cards and
 * the button says Swap; [onCoinTap] makes each side's coin a picker. [onSwap] is the button's action.
 * ChangeNOW only since iOS cf8b57dd: the kUSDT notes, Buy kUSDT and Trestly's line are gone.
 */
@Composable
private fun SwapFormPage(
    swap: SwapService,
    /** Works out a sale's Max ([SwapService.readSaleMax]). */
    walletViewModel: WalletViewModel,
    /** The From row tapped (iOS bbb15042 `saleSourceRow`). */
    onChooseSaleSource: () -> Unit,
    isSwap: Boolean = false,
    onCoinTap: ((SwapCoinSide) -> Unit)? = null,
    onSwap: () -> Unit = { swap.executeSwap() },
) {
    val colors = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val isBusy = swap.createSwapState.status == SwapService.CreateSwapStatus.CREATING
    val toCoin = swap.toCoin
    val needsPayoutAddress = toCoin.ticker != "kas"
    // A sale for another coin needs where that coin goes before anything moves on (iOS 46bde0ad,
    // audit 2026-12-01-2 M1: the next step showed an empty "Receive … at" and then failed)
    val hasPayoutAddress = swapFormHasPayoutAddress(needsPayoutAddress, swap.payoutAddressText)
    // Swap selling Kaspa: From is picked on the order itself (iOS bbb15042, owner 2026-12-04), so
    // Swap goes straight on to the exchange
    val asksSaleSource = swapAsksSaleSource(isSwap, swap.isCoinSale)
    val canSwap = swap.estimateState.status == SwapService.EstimateStatus.SUCCESS && !isBusy && hasPayoutAddress &&
        (!asksSaleSource || (swap.hasSaleSource && !swap.saleIsShort))
    val loading = swap.estimateState.status == SwapService.EstimateStatus.LOADING
    // an earlier attempt's failure isn't this one's (iOS 46bde0ad, audit 2026-12-01-2 M1)
    LaunchedEffect(Unit) { swap.clearSwapFailure() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // what's sold, and from where, stays as asked while the exchange is being made (iOS bbb15042)
            .swapTouchesBlocked(asksSaleSource && isBusy)
            .verticalScroll(rememberScrollState())
            .imePadding()
            .navigationBarsPadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Both cards take input: type under "You Pay" and "You Get" is quoted; type under
        // "You Get" and the reverse quote fills "You Pay" with what that costs.
        // A sale from one of K's addresses spends what K holds: Max, and the balance beside "You
        // Pay" (iOS bbb15042, owner 2026-12-04). Any other coin is paid from elsewhere (iOS cf8b57dd:
        // kUSDT swaps had them too).
        LaunchedEffect(swap.saleFrom?.address, swap.kasIsSendSide) {
            swap.refreshSaleBalance()
        }
        // a sale's Max, from its address's balance once that's read
        LaunchedEffect(asksSaleSource, swap.saleFrom?.address, swap.saleFromKasSompi, swap.saleBalanceReads) {
            if (!asksSaleSource) return@LaunchedEffect
            swap.readSaleMax { target ->
                walletViewModel.estimateMaxSendableAmount(
                    target.address,
                    target.spendingIndex,
                    recipientScriptLen = runCatching { KaspaAddress.getScriptPublicKey(target.address).length / 2 }
                        .getOrDefault(SendFeeModel.STANDARD_SCRIPT_LEN),
                ).amountSompi
            }
        }
        // the From address's Kaspa on a sale from one of K's addresses
        val available: String? = if (asksSaleSource) swap.saleFromKasSompi?.let { KaspaUnit.amount(it) } else null
        val maxHere = if (asksSaleSource) swap.saleMaxSompi else null
        SwapAmountCard(
            label = stringResource(R.string.buysell_you_pay),
            coin = swap.fromCoin,
            amountText = swap.amountText,
            isQuoting = swap.editedSide == SwapService.AmountSide.GET && loading,
            onAmountChange = { swap.typeAmount(it) },
            onMaxTap = if ((maxHere ?: 0L) > 0L) ({
                focusManager.clearFocus()
                swap.setMaxAmount()
            }) else null,
            available = available,
            onCoinTap = onCoinTap?.let { tap -> { tap(SwapCoinSide.PAY) } },
            footer = if (asksSaleSource) ({
                SwapSaleSourceRow(swap) {
                    focusManager.clearFocus()
                    onChooseSaleSource()
                }
            }) else null,
        )

        if (asksSaleSource) SwapSaleSourceNote(swap)

        // the arrows between the two amounts: the other way round (iOS 5d9bb760 `flipButton`)
        if (isSwap) {
            val haptic = rememberHaptics()
            val flipLabel = stringResource(R.string.swap_direction)
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceVariant)
                        .clickable {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            focusManager.clearFocus()
                            swap.flipDirection()
                        }
                        .semantics { contentDescription = flipLabel },
                ) {
                    Icon(Icons.Filled.SwapVert, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                }
            }
        }

        SwapAmountCard(
            label = stringResource(R.string.swap_you_get),
            coin = toCoin,
            amountText = swap.receiveAmountText,
            isQuoting = swap.editedSide == SwapService.AmountSide.SEND && loading,
            onAmountChange = { swap.typeReceiveAmount(it) },
            onCoinTap = onCoinTap?.let { tap -> { tap(SwapCoinSide.GET) } },
        )

        if (needsPayoutAddress) {
            SwapPlainField(
                value = swap.payoutAddressText,
                onValueChange = { swap.payoutAddressText = it },
                placeholder = stringResource(R.string.swap_receive_coin_at, toCoin.displayName),
                keyboardType = KeyboardType.Ascii,
            )
        }

        // The payout's tag, for a coin whose exchange addresses need one: XRP's destination tag
        // (iOS audit 2026-11-24 #1)
        if (needsPayoutAddress && toCoin.needsMemo) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SwapPlainField(
                    value = swap.payoutExtraIdText,
                    onValueChange = { swap.payoutExtraIdText = it },
                    placeholder = stringResource(R.string.swap_destination_tag_optional),
                    keyboardType = if (toCoin == SwapCoin.XRP) KeyboardType.Number else KeyboardType.Ascii,
                )
                Text(stringResource(R.string.swap_destination_tag_hint), color = colors.textSecondary, fontSize = 12.sp)
            }
        }

        // iOS rateCard
        val failed = swap.estimateState.status == SwapService.EstimateStatus.FAILED
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth().iosGlass(14.dp, shadowAlpha = 0f).padding(12.dp),
        ) {
            Text(stringResource(R.string.swap_rate), color = colors.textSecondary, fontSize = 12.sp)
            Text(rateText(swap), color = if (failed) SwapRed else colors.textSecondary, fontSize = 12.sp)
        }

        // why the swap made here didn't go (iOS 46bde0ad, audit 2026-12-01-2 M1); Swap into Kaspa
        // makes its exchange on the next step, which says it there
        if (!isSwap || asksSaleSource) SwapFailureNote(swap)

        // Buy Kaspa / Sell Kaspa / Swap: the exchange goes on to its deposit screen.
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .clip(CircleShape)
                .background(if (canSwap) KaspaTeal else colors.surfaceVariant)
                .clickable(enabled = canSwap) {
                    focusManager.clearFocus()
                    onSwap()
                },
        ) {
            // into Kaspa, Swap only moves on: its spinner is on the next step's button
            if (isBusy && (!isSwap || asksSaleSource)) {
                IosActivityIndicator(modifier = Modifier.size(20.dp), color = Color.Black)
            } else {
                Text(
                    when {
                        isSwap -> stringResource(R.string.wallet_swap)
                        swap.kasIsSendSide -> stringResource(R.string.buysell_sell_kaspa)
                        else -> stringResource(R.string.buysell_buy_kaspa)
                    },
                    color = if (canSwap) Color.Black else colors.textSecondary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp,
                )
            }
        }

        // ChangeNOW's only (iOS cf8b57dd: Trestly's line went with it)
        Text(
            stringResource(R.string.swap_powered_by_changenow),
            color = KaspaTeal,
            fontSize = 12.sp,
            textDecoration = TextDecoration.Underline,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp)
                .clickable {
                    try { uriHandler.openUri(CHANGENOW_TERMS_SHORT_URL) } catch (e: Exception) {}
                },
        )
    }
}

/** One amount card. [isQuoting] marks the card whose figure is being fetched for the other card's
 *  input: a spinner where the number will land. Thousands are grouped as you type (iOS 824a30bb
 *  `KaspaAmountEntry.grouped` / `ungrouped`): the field shows them, the value stays plain. The coin
 *  is fixed: it was picked on the coin screen. */
@Composable
private fun SwapAmountCard(
    label: String,
    coin: SwapCoin,
    amountText: String,
    isQuoting: Boolean,
    onAmountChange: (String) -> Unit,
    editable: Boolean = true,
    onMaxTap: (() -> Unit)? = null,
    available: String? = null,
    /** Swap: the coin on this side is picked here (iOS 5d9bb760, owner 2026-12-01). */
    onCoinTap: (() -> Unit)? = null,
    /** Under a line at the card's foot: a sale's From row (iOS bbb15042 `showsSaleSource`). */
    footer: (@Composable () -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    val focusManager = LocalFocusManager.current
    val haptic = rememberHaptics()
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().iosGlass(18.dp, shadowAlpha = 0f).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = colors.textSecondary, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            if (available != null) {
                KachatFitText(
                    stringResource(R.string.token_available, available),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Normal,
                    minScale = 0.8f,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
        // the coin's whole name comes first (iOS 4ada9c85 `layoutPriority(1)`): the amount field
        // gives way, down to 90 dp
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val trailingMax = (maxWidth - SWAP_AMOUNT_FIELD_MIN - 12.dp).coerceAtLeast(0.dp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(1f).widthIn(min = SWAP_AMOUNT_FIELD_MIN)) {
                    if (isQuoting) {
                        IosActivityIndicator(modifier = Modifier.size(20.dp))
                    } else {
                        BasicTextField(
                            value = amountText,
                            onValueChange = { onAmountChange(KaspaAmountGrouping.ungrouped(it, previous = amountText)) },
                            visualTransformation = KaspaAmountGrouping.visualTransformation,
                            enabled = editable,
                            singleLine = true,
                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { inner ->
                                if (amountText.isEmpty()) {
                                    Text("0.00", color = colors.textSecondary.copy(alpha = 0.6f), fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                                }
                                inner()
                            },
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.widthIn(max = trailingMax),
                ) {
                    if (onMaxTap != null) {
                        Text(
                            stringResource(R.string.max),
                            color = KaspaTeal,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.clickable(onClick = onMaxTap).padding(vertical = 8.dp, horizontal = 4.dp),
                        )
                    }
                    if (onCoinTap != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.clickable {
                                haptic(IosHaptic.IMPACT_LIGHT)
                                focusManager.clearFocus()
                                onCoinTap()
                            },
                        ) {
                            Box(Modifier.weight(1f, fill = false)) { CoinBadge(coin) }
                            Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    } else {
                        CoinBadge(coin)
                    }
                }
            }
        }
        if (footer != null) {
            HorizontalDivider(color = colors.divider)
            footer()
        }
    }
}

/**
 * From, under the Kaspa being sold (iOS bbb15042 `saleSourceRow`, owner 2026-12-04): the address
 * picked, or another wallet; nothing to start with. A tap picks ([SwapSaleSourceSheet]).
 */
@Composable
private fun SwapSaleSourceRow(swap: SwapService, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .heightIn(min = 36.dp),
    ) {
        Text(stringResource(R.string.from), color = colors.textSecondary, fontSize = 15.sp)
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.weight(1f),
        ) {
            val from = swap.saleFrom
            when {
                swap.saleFromAnotherWallet -> Text(
                    stringResource(R.string.swapbb_another_wallet),
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                )
                from != null -> {
                    Text(
                        from.label,
                        color = colors.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${from.address.take(10)}...${from.address.takeLast(6)}",
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                else -> Text(
                    stringResource(R.string.pr_choose_an_address),
                    color = KaspaTeal,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.End,
                )
            }
        }
        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
    }
}

/** What From means for this sale (iOS bbb15042 `saleSourceNote`): the address can't cover it, or
 *  where a refund goes when the Kaspa comes from outside K. */
@Composable
private fun SwapSaleSourceNote(swap: SwapService) {
    val from = swap.saleFrom
    if (swap.saleIsShort && from != null) {
        SwapRedNote(
            stringResource(
                R.string.swapbb_most_can_send,
                from.label,
                KaspaUnit.amount(swap.saleMaxSompi ?: swap.saleFromKasSompi ?: 0L),
            ),
        )
    } else if (swap.saleFromAnotherWallet) {
        Text(
            stringResource(R.string.swapbb_another_wallet_note),
            color = LocalAppColors.current.textSecondary,
            fontSize = 12.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
    }
}

/**
 * Swap selling Kaspa: where it comes from (iOS bbb15042 `SwapSaleSourceSheet`, owner
 * 2026-12-04), from the order's From row. Another Wallet first, then every one of K's addresses
 * holding Kaspa, quantum ones too. [onPick] gets the address, or null for another wallet.
 */
@Composable
private fun SwapSaleSourceSheet(
    swap: SwapService,
    walletViewModel: WalletViewModel,
    onCancel: () -> Unit,
    onPick: (SwapAddress?) -> Unit,
) {
    val haptic = rememberHaptics()
    val chatting by walletViewModel.address.collectAsState()
    val chattingLabel = stringResource(R.string.chatting_address)
    Column(Modifier.fillMaxSize().background(LocalAppColors.current.background)) {
        IosSheetNavBar(
            title = stringResource(R.string.from),
            leading = { IosBarTextButton(stringResource(R.string.cancel), onClick = onCancel) },
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(16.dp),
        ) {
            SendStepQuestion(stringResource(R.string.swap09c_where_selling_from))
            ActionSheetRow(
                icon = if (swap.saleFromAnotherWallet) Icons.Filled.CheckCircle else Icons.Outlined.AccountBalanceWallet,
                title = stringResource(R.string.swapbb_another_wallet),
                subtitle = stringResource(R.string.swapbb_another_wallet_sub),
                onClick = {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onPick(null)
                },
            )
            OwnAddressList(
                selected = swap.saleFrom?.address,
                walletViewModel = walletViewModel,
                onlyFunded = true,
                onPick = { source ->
                    when (source) {
                        SendSource.Chatting -> chatting?.let { onPick(SwapAddress(chattingLabel, it, null)) }
                        is SendSource.Spending -> onPick(SwapAddress(source.label, source.address, source.index))
                    }
                },
            )
        }
    }
}

/** The amount field's least width beside a long coin name (iOS 4ada9c85 `minWidth: 90`). */
private val SWAP_AMOUNT_FIELD_MIN = 90.dp

/** The coin, fixed (iOS `coinBadge`): its icon and its whole name on a grey rounded rectangle; a
 *  long name ("USDC Coin (Polygon)") wraps to a second line, never cut (iOS 4ada9c85). */
@Composable
private fun CoinBadge(coin: SwapCoin) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surfaceVariant)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        SwapCoinIcon(coin)
        SwapWrapFitText(coin.displayName, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, minScale = 0.85f)
    }
}

/**
 * Text that wraps to [maxLines] lines and, only if it still doesn't fit, shrinks down to
 * [minScale] of [fontSize] (SwiftUI's `lineLimit` with `minimumScaleFactor`).
 */
@Composable
internal fun SwapWrapFitText(
    text: String,
    color: Color,
    fontSize: TextUnit,
    fontWeight: FontWeight,
    maxLines: Int,
    minScale: Float,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    var base = LocalTextStyle.current.merge(TextStyle(color = color, fontSize = fontSize, fontWeight = fontWeight))
    if (textAlign != null) base = base.copy(textAlign = textAlign)
    val style = base
    BoxWithConstraints(modifier) {
        val maxPx = constraints.maxWidth
        val bounded = constraints.hasBoundedWidth
        val scale = remember(text, style, maxPx, bounded, maxLines, minScale, density, layoutDirection) {
            if (!bounded) return@remember 1f
            var s = 1f
            while (true) {
                val result = measurer.measure(
                    text = AnnotatedString(text),
                    style = if (s >= 1f) style else style.copy(fontSize = fontSize * s),
                    overflow = TextOverflow.Clip,
                    softWrap = true,
                    maxLines = maxLines,
                    constraints = Constraints(maxWidth = maxPx),
                    layoutDirection = layoutDirection,
                    density = density,
                )
                if (!result.hasVisualOverflow || s <= minScale) break
                s = maxOf(minScale, s - 0.05f)
            }
            s
        }
        Text(
            text,
            style = if (scale >= 1f) style else style.copy(fontSize = fontSize * scale),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}


@Composable
private fun rateText(swap: SwapService): String {
    val state = swap.estimateState
    return when (state.status) {
        SwapService.EstimateStatus.SUCCESS -> {
            // Both figures come from the quote itself, whichever side was typed.
            val fromAmount = state.fromAmount ?: 0.0
            val toAmount = state.toAmount ?: 0.0
            if (fromAmount <= 0) return "—"
            val fromLabel = if (swap.kasIsSendSide) "KAS" else swap.otherCoin.displayName
            val toLabel = if (swap.kasIsSendSide) swap.otherCoin.displayName else "KAS"
            // trailing zeros trimmed, grouped and with the decimal point as this phone writes them
            // (iOS 46bde0ad, audit 2026-12-01-2 L39: it was always eight places)
            "1 $fromLabel ≈ ${swapAmountText(SwapService.formatQuotedAmount(toAmount / fromAmount))} $toLabel"
        }
        SwapService.EstimateStatus.FAILED -> state.errorMessage ?: stringResource(R.string.swap_unavailable)
        else -> "—"
    }
}


// Swap step by step (iOS 824a30bb, owner 2026-11-26)

/**
 * The coins to pick from (iOS `SwapCoinChoiceList`): USD Coin and Tether folded by network, then
 * the rest (kUSDT first until Trestly closed, iOS cf8b57dd). Pure, so it can be tested.
 */
internal object SwapCoinChoices {
    /** Tickers on several networks, folded into one row that opens in place. */
    val groupNames: Map<String, String> = mapOf("usdc" to "USD Coin", "usdt" to "Tether")

    /** Every coin K swaps, in the list's order (iOS `everyCoin(includingKaspa:)`). */
    fun everyCoin(includingKaspa: Boolean): List<SwapCoin> {
        val list = ArrayList<SwapCoin>()
        if (includingKaspa) list += SwapCoin.KAS
        for (ticker in listOf("usdc", "usdt")) list += SwapCoin.CURATED.filter { it.ticker == ticker }
        list += SwapCoin.CURATED.filter { groupNames[it.ticker] == null }
        return list
    }

    sealed class Row(val id: String) {
        class Coin(val coin: SwapCoin) : Row("c-${coin.ticker}-${coin.network}")
        class Group(val ticker: String) : Row("g-$ticker")
        class Network(val coin: SwapCoin) : Row("n-${coin.ticker}-${coin.network}")
    }

    /** The rows shown: a search lists the coins that match by name or ticker, flat; otherwise a
     *  ticker on several networks is one row, its networks under it once [expanded]. */
    fun rows(coins: List<SwapCoin>, expanded: Set<String>, search: String): List<Row> {
        val query = search.trim().lowercase()
        if (query.isNotEmpty()) {
            return coins.filter { it.displayName.lowercase().contains(query) || it.ticker.contains(query) }.map { Row.Coin(it) }
        }
        val out = ArrayList<Row>()
        val seen = HashSet<String>()
        for (coin in coins) {
            val siblings = coins.filter { it.ticker == coin.ticker }
            if (groupNames[coin.ticker] != null && siblings.size > 1) {
                if (!seen.add(coin.ticker)) continue
                out += Row.Group(coin.ticker)
                if (coin.ticker in expanded) siblings.forEach { out += Row.Network(it) }
            } else {
                out += Row.Coin(coin)
            }
        }
        return out
    }

    /** The coin's symbol under its name: the ticker in capitals. */
    fun symbol(coin: SwapCoin): String = coin.ticker.uppercase()
}

/** A screen of coins to pick from: what to pay with (Buy) or what to get (Sell). Search once the
 *  list is long. */
@Composable
private fun SwapCoinChoiceList(
    question: String,
    coins: List<SwapCoin>,
    onPick: (SwapCoin) -> Unit,
    /** Under the question: a note about the coins offered. */
    footnote: String? = null,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    var search by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    val rows = remember(coins, expanded, search) { SwapCoinChoices.rows(coins, expanded, search) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().navigationBarsPadding(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "question") {
            Text(
                question,
                color = colors.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
            )
        }
        if (footnote != null) {
            item(key = "footnote") {
                Text(footnote, color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp))
            }
        }
        if (coins.size > 6) {
            item(key = "search") {
                IosSearchField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = stringResource(R.string.swap_search_coins),
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
        }
        items(rows, key = { it.id }) { row ->
            when (row) {
                is SwapCoinChoices.Row.Coin -> SwapCoinChoiceRow(row.coin, indent = false) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onPick(row.coin)
                }
                is SwapCoinChoices.Row.Network -> SwapCoinChoiceRow(row.coin, indent = true) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onPick(row.coin)
                }
                is SwapCoinChoices.Row.Group -> {
                    val networks = coins.filter { it.ticker == row.ticker }
                    val isOpen = row.ticker in expanded
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .iosGlass(16.dp, shadowAlpha = 0f)
                            .clickable { expanded = if (isOpen) expanded - row.ticker else expanded + row.ticker }
                            .padding(14.dp),
                    ) {
                        networks.firstOrNull()?.let { SwapCoinIcon(it, size = 34.dp) }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                SwapCoinChoices.groupNames[row.ticker] ?: row.ticker.uppercase(),
                                color = colors.textPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                stringResource(R.string.buysell_on_networks, row.ticker.uppercase(), networks.size),
                                color = colors.textSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Icon(
                            Icons.Filled.KeyboardArrowDown,
                            contentDescription = null,
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp).rotate(if (isOpen) 180f else 0f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SwapCoinChoiceRow(coin: SwapCoin, indent: Boolean, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 24.dp else 0.dp)
            .iosGlass(16.dp, shadowAlpha = 0f)
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        SwapCoinIcon(coin, size = if (indent) 26.dp else 34.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                coin.displayName,
                color = colors.textPrimary,
                fontSize = if (indent) 15.sp else 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(SwapCoinChoices.symbol(coin), color = colors.textSecondary, fontSize = 12.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
    }
}

/** Opening Swap at [start] clears the address picked for an earlier swap (release audit
 *  2026-11-29 N2, iOS e0ecf6ec): a new Buy or Swap starts with nothing picked; HISTORY doesn't use
 *  it. Pure, for tests. */
internal fun swapStartResetsPick(start: SwapStart): Boolean =
    start == SwapStart.BUY || start == SwapStart.SWAP

/** Whether the order has a From row (iOS bbb15042 `asksSaleSource`): Swap selling Kaspa. Pure,
 *  for tests. */
internal fun swapAsksSaleSource(isSwap: Boolean, isCoinSale: Boolean): Boolean = isSwap && isCoinSale

/** The order's Swap needs the payout address when the coin bought goes elsewhere (iOS 46bde0ad
 *  `hasPayoutAddress`, audit 2026-12-01-2 M1). Pure, for tests. */
internal fun swapFormHasPayoutAddress(needsPayoutAddress: Boolean, payoutAddressText: String): Boolean =
    !needsPayoutAddress || payoutAddressText.trim().isNotEmpty()

/** A red, semibold line on the order. */
@Composable
private fun SwapRedNote(text: String) {
    Text(
        text,
        color = SwapRed,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
    )
}

/** The "where" step's Continue: always for a fresh address; under Choose an Address, once one is
 *  picked (iOS cf8b57dd `canContinue`; kUSDT never blocked here before). */
internal fun swapDestinationCanContinue(choosing: Boolean, picked: String?): Boolean =
    !choosing || picked != null

/**
 * Buying Kaspa, its own step before the amounts (iOS 824a30bb `SwapDestinationStep`): "Where
 * should your Kaspa land?" Through ChangeNOW: a fresh address (the default: an exchange's coins
 * stay apart from the username and chats) or one picked from the account's addresses
 * ([OwnAddressList], the Chatting Address too). (The kUSDT list that was here left with Trestly,
 * iOS cf8b57dd.)
 */
@Composable
private fun SwapDestinationStep(
    swap: SwapService,
    viewModel: SwapViewModel,
    walletViewModel: WalletViewModel,
    choosing: Boolean,
    onChoosingChange: (Boolean) -> Unit,
    picked: String?,
    onPickedChange: (String?) -> Unit,
    /** The step's button makes the exchange (Swap into Kaspa, iOS 5d9bb760): "Swap",
     *  with a spinner while it's being made. */
    executes: Boolean = false,
    onContinue: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val chatting by walletViewModel.address.collectAsState()
    val canContinue = swapDestinationCanContinue(choosing, picked)

    // The pick as the service has it (iOS 46bde0ad, audit 2026-12-01-2 L4): opened to fund the
    // chatting address, or back on this step after choosing an address before, it's Choose an
    // Address with that address picked, never Fresh Address shown while the swap pays another
    LaunchedEffect(Unit) {
        // an earlier attempt's failure isn't this one's (M1)
        if (executes) swap.clearSwapFailure()
        if (swap.toChatting || swap.toAddressOverrideIndex != null) {
            onChoosingChange(true)
            val address = if (swap.toChatting) walletViewModel.address.value else swap.toAddress.takeIf { it.isNotEmpty() }
            if (address != null) onPickedChange(address)
        }
    }
    val busy = executes && swap.createSwapState.status == SwapService.CreateSwapStatus.CREATING
    Column(Modifier.fillMaxSize()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .weight(1f)
                // where it lands stays as asked while the exchange is being made (iOS 46bde0ad)
                .swapTouchesBlocked(busy)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            SendStepQuestion(stringResource(R.string.buysell_where_land))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                SelectablePill(stringResource(R.string.pr_fresh_address), selected = !choosing, modifier = Modifier.weight(1f)) {
                    onChoosingChange(false)
                    onPickedChange(null)
                    swap.useFreshToAddress()
                }
                SelectablePill(stringResource(R.string.pr_choose_an_address), selected = choosing, modifier = Modifier.weight(1f)) {
                    onChoosingChange(true)
                }
            }
            if (choosing) {
                OwnAddressList(
                    selected = picked,
                    walletViewModel = walletViewModel,
                    onPick = { source ->
                        when (source) {
                            SendSource.Chatting -> swap.useChattingToAddress()
                            is SendSource.Spending -> swap.selectToSpendingAddress(source.index)
                        }
                        onPickedChange(source.address(chatting))
                    },
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().iosGlass(18.dp, shadowAlpha = 0f).padding(16.dp),
                ) {
                    Text(stringResource(R.string.buysell_fresh_note), color = colors.textSecondary, fontSize = 15.sp)
                    if (swap.toAddress.isNotEmpty()) {
                        Text(swap.toAddress, color = colors.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }
        // why the exchange made here didn't go (iOS 46bde0ad, audit 2026-12-01-2 M1)
        if (executes) SwapFailureNote(swap, Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
        SwapBottomButton(
            text = stringResource(if (executes) R.string.wallet_swap else R.string.continue_label),
            enabled = canContinue && !busy,
            busy = busy,
            modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 8.dp),
        ) {
            haptic(IosHaptic.IMPACT_LIGHT)
            onContinue()
        }
    }
}

/** While [blocked], nothing inside takes a touch (SwiftUI's `.disabled`): every pointer event is
 *  consumed on its way down, before the rows see it. */
private fun Modifier.swapTouchesBlocked(blocked: Boolean): Modifier =
    if (!blocked) this else pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

/** A 50-high capsule: accent and black text when [enabled], grey otherwise; [busy] shows a
 *  spinner in place of the text (on the accent, as iOS's black ProgressView). */
@Composable
private fun SwapBottomButton(text: String, enabled: Boolean, modifier: Modifier = Modifier, filled: Boolean = true, busy: Boolean = false, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .then(
                if (filled) Modifier.clip(CircleShape).background(if (enabled || busy) KaspaTeal else colors.surfaceVariant)
                else Modifier.iosGlass(25.dp, shadowAlpha = 0f).clip(CircleShape)
            )
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        if (busy) {
            IosActivityIndicator(modifier = Modifier.size(20.dp), color = Color.Black)
        } else {
            Text(
                text,
                color = when {
                    !filled -> colors.textPrimary
                    enabled -> Color.Black
                    else -> colors.textSecondary
                },
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** A coin of a saved swap, by its ticker and network, with its name (iOS `swapCoinFor`). */
internal fun swapCoinFor(ticker: String, network: String): SwapCoin =
    (listOf(SwapCoin.KAS) + SwapCoin.CURATED).firstOrNull { it.ticker == ticker && it.network == network }
        // a past kUSDT swap's coin (iOS cf8b57dd: no longer one of the coins) reads "kUSDT"
        ?: SwapCoin(ticker, network, SwapTransaction.displayTicker(ticker))

/** Where a ChangeNOW order is, as the deposit screen's status card says it (iOS `statusCard`). */
internal enum class DepositStage { WAITING, CONFIRMING, EXCHANGING, SENDING, FAILED, REFUNDED, EXPIRED, VERIFYING;
    /** A stage that needs the person's attention: a warning, not a spinner. */
    val isProblem: Boolean get() = this == FAILED || this == REFUNDED || this == EXPIRED || this == VERIFYING

    companion object {
        fun of(status: String): DepositStage = when (status.lowercase()) {
            "confirming" -> CONFIRMING
            "exchanging" -> EXCHANGING
            "sending" -> SENDING
            "failed" -> FAILED
            "refunded" -> REFUNDED
            "expired" -> EXPIRED
            "verifying" -> VERIFYING
            else -> WAITING
        }
    }
}

/** How often the deposit screen asks ChangeNOW where the order is, while it shows. */
internal const val DEPOSIT_POLL_MS = 10_000L

/**
 * A ChangeNOW order's deposit (iOS 824a30bb `SwapDepositScreen`): what to send and where (QR and
 * address, the tag if the coin needs one), waiting for payment, and the transaction ID. Checks
 * ChangeNOW every 10 s, only while it shows and the app is in front (someone is watching for their
 * payment), and moves on to the completion screen once the order finishes. Drawn from the exchange
 * made, never from the coins picked now (iOS audit 2026-11-24 #2).
 */
@Composable
private fun SwapDepositScreen(service: SwapService, swapId: String, walletViewModel: WalletViewModel, onFinished: () -> Unit) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val haptic = rememberHaptics()
    val running = rememberScreenRunning()
    val latestFinished by rememberUpdatedState(onFinished)
    var showSendKas by remember { mutableStateOf(false) }
    /** The sale's address, when it was sold from one of K's (picked under From on the order). */
    val soldFrom = remember(swapId) { service.sellSourceBySwapId[swapId] }
    /** Its Review opened by itself once: closed, it's the button's to open again. */
    var offeredSend by remember(swapId) { mutableStateOf(false) }
    // Sold from one of K's addresses: straight on to the swipe that sends it (iOS bbb15042, owner
    // 2026-12-04), once this screen has slid in
    LaunchedEffect(swapId) {
        if (offeredSend || soldFrom == null) return@LaunchedEffect
        delay(600)
        val now = service.history.firstOrNull { it.id == swapId } ?: return@LaunchedEffect
        if (offeredSend || SwapService.depositSendSompi(now, soldFrom) == null) return@LaunchedEffect
        offeredSend = true
        showSendKas = true
    }
    LaunchedEffect(swapId, running) {
        if (!running) return@LaunchedEffect
        while (true) {
            val status = service.refreshSwapStatusNow(swapId)
            if (status?.lowercase() == "finished") {
                haptic(IosHaptic.SUCCESS)
                latestFinished()
                return@LaunchedEffect
            }
            // failed, refunded or expired: nothing more will happen, so stop asking (iOS d88891ea,
            // audit 2026-11-27 L18)
            if (status != null && SwapService.isEndStatus(status)) return@LaunchedEffect
            delay(DEPOSIT_POLL_MS)
        }
    }
    val swap = service.history.firstOrNull { it.id == swapId }
    if (swap == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { IosActivityIndicator(modifier = Modifier.size(24.dp)) }
        return
    }
    val from = swapCoinFor(swap.fromTicker, swap.fromNetwork)
    val to = swapCoinFor(swap.toTicker, swap.toNetwork)
    fun copy(text: String, toast: String?) {
        clipboard.setText(AnnotatedString(text))
        haptic(IosHaptic.SUCCESS)
        if (toast == null) showAddressCopiedToast(context, text, haptic = false) else IosToasts.show(toast)
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(16.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
            Text(
                stringResource(R.string.buysell_send_amount_coin, KaspaAmountGrouping.grouped(swap.fromAmount), from.displayName),
                color = colors.textPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                if (to == SwapCoin.KAS) stringResource(R.string.buysell_to_buy_kaspa)
                else stringResource(R.string.buysell_to_sell_for, to.displayName),
                color = colors.textSecondary,
                fontSize = 15.sp,
                textAlign = TextAlign.Center,
            )
        }

        DepositStatusCard(swap.status, to)

        SwapQrCode(swap.payinAddress, size = 200)

        DepositCard {
            Text(stringResource(R.string.swap_deposit_address), color = colors.textSecondary, fontSize = 12.sp)
            Text(swap.payinAddress, color = colors.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            DepositCopyButton(stringResource(R.string.copy_address)) { copy(swap.payinAddress, null) }
        }

        DepositCard {
            Text(stringResource(R.string.swap_amount_to_send), color = colors.textSecondary, fontSize = 12.sp)
            Text("${KaspaAmountGrouping.grouped(swap.fromAmount)} ${from.displayName}", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            DepositCopyButton(stringResource(R.string.buysell_copy_amount)) { copy(swap.fromAmount, context.getString(R.string.buysell_amount_copied)) }
        }

        val tag = swap.payinExtraId
        if (!tag.isNullOrEmpty()) {
            SwapDepositTagBox(tag) { copy(tag, context.getString(R.string.swap_destination_tag_copied)) }
        }

        // Kaspa in: K pays it, the address and amount filled in. Once K has sent it, or ChangeNOW
        // has seen a deposit, the button is gone: a second tap paid it twice (iOS d88891ea, audit
        // 2026-11-27 M1). Paid from another wallet, there's no button at all (iOS bbb15042).
        val sentTxId = swap.kasSendTxId
        if (from == SwapCoin.KAS && sentTxId != null) {
            DepositCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SwapGreen, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.audit_money_sent_from_k), color = SwapGreen, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
                if (sentTxId.isNotEmpty()) {
                    com.kachat.app.ui.screens.MiddleEllipsisText(
                        sentTxId,
                        color = colors.textSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        } else if (SwapService.depositSendSompi(swap, soldFrom) != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(KaspaTeal)
                    .clickable { showSendKas = true },
            ) {
                Icon(Icons.Filled.ArrowCircleUp, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.buysell_send_kas_from_k), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        DepositCard {
            Text(stringResource(R.string.buysell_transaction_id), color = colors.textSecondary, fontSize = 12.sp)
            Text(swap.id, color = colors.textPrimary, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                DepositCopyButton(stringResource(R.string.buysell_copy_id)) { copy(swap.id, context.getString(R.string.swap_exchange_id_copied)) }
                Spacer(Modifier.weight(1f))
                Text(
                    stringResource(R.string.swap_view_on_changenow),
                    color = KaspaTeal,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { try { uriHandler.openUri(changeNowTxUrl(swap.id)) } catch (e: Exception) {} },
                )
            }
        }

        if (swap.toAmount.isNotEmpty()) {
            Text(
                stringResource(
                    R.string.buysell_you_get_about,
                    KaspaAmountGrouping.grouped(swap.toAmount),
                    to.displayName,
                    "${swap.payoutAddress.take(12)}...${swap.payoutAddress.takeLast(6)}",
                ),
                color = colors.textSecondary,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
            )
        }
    }

    // On the screen, not with its button: the button goes once the send is recorded, and its sheet
    // went with it before Sent (or Not confirmed) could be read (iOS bbb15042)
    if (showSendKas) {
        val chatting by walletViewModel.address.collectAsState()
        val balanceSompi by walletViewModel.balanceSompi.collectAsState()
        // taken as it opens: a status read meanwhile never changes what this send is for
        val sompi = remember(swapId) { KaspaUnit.sompiFromUserText(swap.fromAmount)?.takeIf { it > 0 } }
        val payinAddress = remember(swapId) { swap.payinAddress }
        val fromAddress = chatting
        if (fromAddress == null || soldFrom == null || sompi == null) {
            LaunchedEffect(Unit) { showSendKas = false }
        } else {
            IosFullSheet(onDismissed = { showSendKas = false }, swipeToDismiss = false) { close ->
                SpendingAddressSendFlow(
                    fromAddress = fromAddress,
                    balanceSompi = balanceSompi,
                    lockedSource = soldFrom.spendingIndex?.let { SendSource.Spending(it, soldFrom.address, soldFrom.label) } ?: SendSource.Chatting,
                    title = stringResource(R.string.chats_send_kaspa),
                    viewModel = walletViewModel,
                    onDone = close,
                    prefillName = "ChangeNOW",
                    paymentRequest = remember(payinAddress, sompi) {
                        com.kachat.app.models.PaymentRequest.create(address = payinAddress, amountSompi = sompi, memo = "", toChattingAddress = false)
                    },
                    isSwapDeposit = true,
                    onSent = { txId -> service.recordDepositSent(swapId, txId) },
                    onOutcomeUnknown = { txId -> service.recordDepositSent(swapId, txId) },
                )
            }
        }
    }
}

@Composable
private fun DepositCard(content: @Composable () -> Unit) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().iosGlass(18.dp, shadowAlpha = 0f).padding(16.dp),
    ) { content() }
}

/** iOS's copy capsule: the doc.on.doc symbol and its title, accent on a light accent capsule. */
@Composable
private fun DepositCopyButton(title: String, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .clip(CircleShape)
            .background(KaspaTeal.copy(alpha = 0.15f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
        Text(title, color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** Where the order is: waiting for payment until ChangeNOW sees it, then each step. */
@Composable
private fun DepositStatusCard(status: String, to: SwapCoin) {
    val colors = LocalAppColors.current
    val stage = DepositStage.of(status)
    val title: String
    val detail: String
    when (stage) {
        DepositStage.CONFIRMING -> {
            title = stringResource(R.string.buysell_payment_received)
            detail = stringResource(R.string.buysell_waiting_confirm)
        }
        DepositStage.EXCHANGING -> {
            title = stringResource(R.string.swap_status_exchanging)
            detail = stringResource(R.string.buysell_converting)
        }
        DepositStage.SENDING -> {
            title = stringResource(R.string.buysell_sending_your, to.displayName)
            detail = stringResource(R.string.buysell_almost_done)
        }
        DepositStage.FAILED -> {
            title = swapStatusName(status)
            detail = stringResource(R.string.buysell_failed_detail)
        }
        DepositStage.REFUNDED -> {
            title = swapStatusName(status)
            detail = stringResource(R.string.buysell_refunded_detail)
        }
        DepositStage.EXPIRED -> {
            title = swapStatusName(status)
            detail = stringResource(R.string.buysell_expired_detail)
        }
        DepositStage.VERIFYING -> {
            title = swapStatusName(status)
            detail = stringResource(R.string.buysell_verifying_detail)
        }
        DepositStage.WAITING -> {
            title = stringResource(R.string.buysell_waiting_payment)
            detail = stringResource(R.string.buysell_waiting_payment_detail)
        }
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().iosGlass(18.dp, shadowAlpha = 0f).padding(16.dp),
    ) {
        if (stage.isProblem) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = SwapOrange, modifier = Modifier.size(22.dp))
        } else {
            IosActivityIndicator(modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}

/** A ChangeNOW order that finished (iOS `SwapCompleteScreen`): Purchase Complete or Sale Complete,
 *  what went in and what came out, Add to Portfolio, and Done. */
@Composable
private fun SwapCompleteScreen(service: SwapService, swapId: String, onAddToPortfolio: (SwapTransaction) -> Unit, onDone: () -> Unit) {
    val colors = LocalAppColors.current
    val swap = service.history.firstOrNull { it.id == swapId }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxSize().navigationBarsPadding().padding(20.dp),
    ) {
        Spacer(Modifier.weight(1f))
        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = SwapGreen, modifier = Modifier.size(72.dp))
        Text(
            stringResource(if (swap?.toTicker == "kas") R.string.buysell_purchase_complete else R.string.buysell_sale_complete),
            color = colors.textPrimary,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (swap != null) {
            val from = swapCoinFor(swap.fromTicker, swap.fromNetwork)
            val to = swapCoinFor(swap.toTicker, swap.toNetwork)
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    stringResource(R.string.buysell_you_paid, KaspaAmountGrouping.grouped(swap.fromAmount), from.displayName),
                    color = colors.textSecondary,
                    fontSize = 15.sp,
                    textAlign = TextAlign.Center,
                )
                if (swap.toAmount.isNotEmpty()) {
                    Text(
                        stringResource(R.string.buysell_you_got_about, KaspaAmountGrouping.grouped(swap.toAmount), to.displayName),
                        color = colors.textSecondary,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (swap != null) {
            // A portfolio holds this swap now, from the saved ledger, read again after each Add to
            // Portfolio (iOS 46bde0ad, audit 2026-12-01-2 M11: the one-time `addedToPortfolio` flag
            // never turned back on once its entry was deleted)
            var added by remember(swap.id) { mutableStateOf(false) }
            LaunchedEffect(swap.id, service.portfolioRevision) { added = service.swapIsInPortfolio(swap) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(if (added) colors.surfaceVariant else KaspaTeal)
                    .clickable(enabled = !added) { onAddToPortfolio(swap) },
            ) {
                Icon(
                    if (added) Icons.Filled.Check else Icons.Filled.PieChart,
                    contentDescription = null,
                    tint = if (added) colors.textSecondary else Color.Black,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    stringResource(if (added) R.string.buysell_added_to_portfolio else R.string.kp_add_to_portfolio_9eb23),
                    color = if (added) colors.textSecondary else Color.Black,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        SwapBottomButton(text = stringResource(R.string.done), enabled = true, filled = false, onClick = onDone)
    }
}

/** iOS `swapCoinIcon`: the Kaspa logo, a coin's brand mark (Tangem's art, iOS ed8f4575), else its
 *  ticker in a plain circle (a past kUSDT swap's too: its token icon left with Trestly, iOS
 *  cf8b57dd). */
@Composable
internal fun SwapCoinIcon(coin: SwapCoin, size: Dp = 20.dp) {
    when {
        coin.ticker == "kas" -> Image(painterResource(R.drawable.ic_kaspa_logo), contentDescription = null, modifier = Modifier.size(size))
        else -> {
            val logo = swapCoinLogo(coin.ticker)
            if (logo != null) {
                Image(painterResource(logo), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(size).clip(CircleShape))
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(size).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.3f)),
                ) {
                    Text(coin.ticker.uppercase(), color = LocalAppColors.current.textPrimary, fontSize = 8.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}

private fun swapCoinLogo(ticker: String): Int? = when (ticker) {
    "btc" -> R.drawable.ic_coin_btc
    "eth" -> R.drawable.ic_coin_eth
    "sol" -> R.drawable.ic_coin_sol
    "xrp" -> R.drawable.ic_coin_xrp
    "bnb" -> R.drawable.ic_coin_bnb
    "trx" -> R.drawable.ic_coin_trx
    "hype" -> R.drawable.ic_coin_hype
    "doge" -> R.drawable.ic_coin_doge
    "ltc" -> R.drawable.ic_coin_ltc
    "ada" -> R.drawable.ic_coin_ada
    "bch" -> R.drawable.ic_coin_bch
    "etc" -> R.drawable.ic_coin_etc
    "usdc" -> R.drawable.ic_coin_usdc
    "usdt" -> R.drawable.ic_coin_usdt
    "zec" -> R.drawable.ic_coin_zec
    "xmr" -> R.drawable.ic_coin_xmr
    else -> null
}

/** iOS: a plain monospaced field in a 14-cornered glass card. */
@Composable
private fun SwapPlainField(value: String, onValueChange: (String) -> Unit, placeholder: String, keyboardType: KeyboardType) {
    val colors = LocalAppColors.current
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = TextStyle(color = colors.textPrimary, fontSize = 17.sp, fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, autoCorrect = false),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(KaspaTeal),
        modifier = Modifier.fillMaxWidth().iosGlass(14.dp, shadowAlpha = 0f).padding(12.dp),
        decorationBox = { inner ->
            if (value.isEmpty()) Text(placeholder, color = colors.textSecondary.copy(alpha = 0.6f), fontSize = 17.sp, fontFamily = FontFamily.Monospace)
            inner()
        },
    )
}

/** Deposit QRs already made, by their text and pixel size (iOS 01f71184 `swapQRCache`). */
private val swapQrCache = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(8)

/** A swap's deposit QR as black on white pixels, [sizePx] square; null for no text. */
private fun makeSwapQr(text: String, sizePx: Int): androidx.compose.ui.graphics.ImageBitmap? {
    if (text.isEmpty() || sizePx <= 0) return null
    val matrix = com.google.zxing.qrcode.QRCodeWriter().encode(
        text, com.google.zxing.BarcodeFormat.QR_CODE, sizePx, sizePx,
        mapOf(com.google.zxing.EncodeHintType.MARGIN to 0),
    )
    val w = matrix.width
    val h = matrix.height
    val pixels = IntArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        for (x in 0 until w) pixels[row + x] = if (matrix.get(x, y)) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
    bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    return bitmap.asImageBitmap()
}

/** A swap's deposit QR, made once off the main thread (iOS 01f71184 `SwapQRCodeView`, smoothness
 *  audit L6), not while the deposit screen opens. Blank until it's made. */
@Composable
private fun SwapQrCode(value: String, onClick: (() -> Unit)? = null, size: Int = 180) {
    val sizePx = with(androidx.compose.ui.platform.LocalDensity.current) { size.dp.roundToPx() }
    val key = "$sizePx|$value"
    val image by produceState(initialValue = swapQrCache.get(key), key) {
        if (this.value != null) return@produceState
        val made = withContext(Dispatchers.Default) {
            try { makeSwapQr(value, sizePx) } catch (e: Exception) { null }
        }
        if (made != null) swapQrCache.put(key, made)
        this.value = made
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(12.dp),
    ) {
        val bitmap = image
        if (bitmap != null) {
            Image(androidx.compose.ui.graphics.painter.BitmapPainter(bitmap, filterQuality = androidx.compose.ui.graphics.FilterQuality.None),
                contentDescription = null, modifier = Modifier.size(size.dp))
        } else {
            Spacer(Modifier.size(size.dp))
        }
    }
}

/** ChangeNOW's deposit tag (XRP's destination tag), which the deposit must carry: shown large, with
 *  Copy and why it's required, on the deposit card and in Swap Details (iOS audit 2026-11-24 #1). */
@Composable
private fun SwapDepositTagBox(tag: String, onCopy: () -> Unit) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(14.dp)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(SwapOrange.copy(alpha = 0.14f))
            .border(1.dp, SwapOrange.copy(alpha = 0.6f), shape)
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = SwapOrange, modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.swap_destination_tag_memo), color = SwapOrange, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text(tag, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
        Text(stringResource(R.string.swap_destination_tag_required), color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.clickable(onClick = onCopy),
        ) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(14.dp))
            Text(stringResource(R.string.swap_copy_destination_tag), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

// Status

/** ChangeNOW's status, in the app's language (iOS audit 2026-11-24 #35). */
@Composable
private fun swapStatusName(status: String): String {
    val id = swapStatusResource(status) ?: return status.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    return stringResource(id)
}

private fun swapStatusResource(status: String): Int? = when (status.lowercase()) {
    "new" -> R.string.swap_status_new
    "waiting" -> R.string.swap_status_waiting
    "confirming" -> R.string.swap_status_confirming
    "exchanging" -> R.string.swap_status_exchanging
    "sending" -> R.string.swap_status_sending
    "finished" -> R.string.swap_status_finished
    "failed" -> R.string.swap_status_failed
    "refunded" -> R.string.swap_status_refunded
    "verifying" -> R.string.swap_status_verifying
    "expired" -> R.string.swap_status_expired
    else -> null
}

private fun swapStatusColor(status: String): Color = when (status) {
    "finished" -> SwapGreen
    "failed", "refunded" -> SwapRed
    else -> SwapOrange
}

// History

/**
 * Buy/Sell History (iOS 5d9bb760 `swapHistoryPage`, owner 2026-12-01): rows have no trash; while
 * [selecting], a tap picks a swap and Select All (or Deselect All) and Delete run along the bottom.
 */
@Composable
private fun SwapHistoryPage(
    history: List<SwapTransaction>,
    selecting: Boolean,
    selectedIds: Set<String>,
    onOpen: (SwapTransaction) -> Unit,
    onToggle: (SwapTransaction) -> Unit,
    /** true: every swap; false: none. */
    onSelectAll: (Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    if (history.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.swap_no_swaps_yet), color = colors.textSecondary)
        }
        return
    }
    val selectedLabel = stringResource(R.string.shell54_selected)
    val notSelectedLabel = stringResource(R.string.swap_not_selected)
    Column(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.weight(1f).fillMaxWidth().then(if (selecting) Modifier else Modifier.navigationBarsPadding())) {
            items(history, key = { it.id }) { swap ->
                val isSelected = swap.id in selectedIds
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                ) {
                    if (selecting) {
                        Icon(
                            if (isSelected) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                            contentDescription = null,
                            tint = if (isSelected) KaspaTeal else colors.textSecondary,
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    onToggle(swap)
                                }
                                .semantics { contentDescription = if (isSelected) selectedLabel else notSelectedLabel },
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .iosGlass(18.dp, shadowAlpha = 0f)
                            .clickable {
                                if (selecting) {
                                    haptic(IosHaptic.IMPACT_LIGHT)
                                    onToggle(swap)
                                } else {
                                    onOpen(swap)
                                }
                            }
                            .padding(16.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(swapSummary(swap), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            // which service ran it: past kUSDT swaps went through Trestly's pool on Kaspa
                            Text("${swapDate(swap.createdAtMillis)} · ${swapProviderName(swap)}", color = colors.textSecondary, fontSize = 12.sp)
                        }
                        Text(swapStatusName(swap.status), color = swapStatusColor(swap.status), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        // Select: Select All (or Deselect All) and Delete, along the bottom
        if (selecting) {
            val allSelected = selectedIds.size == history.size
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (colors.isDark) Color.White.copy(alpha = 0.055f) else Color.Black.copy(alpha = 0.03f))
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Text(
                    stringResource(if (allSelected) R.string.deselect_all else R.string.select_all),
                    color = KaspaTeal,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable {
                        haptic(IosHaptic.IMPACT_LIGHT)
                        onSelectAll(!allSelected)
                    },
                )
                Spacer(Modifier.weight(1f))
                val canDelete = selectedIds.isNotEmpty()
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .alpha(if (canDelete) 1f else 0.4f)
                        .clickable(enabled = canDelete, onClick = onDelete),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = SwapRed, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.delete), color = SwapRed, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** "50 USDC → 1,234.5 KAS": both amounts as people read them ([swapAmountText], iOS 46bde0ad,
 *  audit 2026-12-01-2 L39: the quoted one was always eight places). */
internal fun swapSummary(swap: SwapTransaction, locale: Locale = Locale.getDefault()): String =
    "${swapAmountText(swap.fromAmount, locale)} ${SwapTransaction.displayTicker(swap.fromTicker)} → " +
        "${swapAmountText(swap.toAmount, locale)} ${SwapTransaction.displayTicker(swap.toTicker)}"

/** Which service ran it, on its history row (iOS b49a021d): a brand name, never translated. */
internal fun swapProviderName(swap: SwapTransaction): String = if (swap.isTrestly) "Trestly" else "ChangeNOW"

/**
 * A saved swap amount ("12.50000000", "0.26") as people read it (iOS 46bde0ad `swapAmountText`,
 * audit 2026-12-01-2 L39): no trailing zeros (up to eight places, as quotes are kept), grouped,
 * with this phone's decimal point. Text that isn't a plain number is shown as it is.
 */
internal fun swapAmountText(text: String, locale: Locale = Locale.getDefault()): String {
    val plain = text.trim()
    if (plain.isEmpty() || !plain.all { it in '0'..'9' || it == '.' }) return text
    val value = plain.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return text
    val dot = plain.indexOf('.')
    if (dot < 0) return KaspaAmountGrouping.grouped(plain, locale)
    // already short enough: as typed (a KAS amount keeps its exact sompi), only trimmed
    if (plain.length - dot - 1 <= 8) {
        return KaspaAmountGrouping.grouped(plain.trimEnd('0').trimEnd('.'), locale)
    }
    return KaspaAmountGrouping.grouped(SwapService.formatQuotedAmount(value), locale)
}

/** iOS `Text(date, style: .date)`: the long date in this phone's language. */
private fun swapDate(millis: Long): String = DateFormat.getDateInstance(DateFormat.LONG).format(Date(millis))

// Swap Details

/** iOS `SwapDetailView`: one past swap, its deposit QR again, its live status, ChangeNOW's id. */
@Composable
private fun SwapDetailPage(
    swap: SwapTransaction,
    service: SwapService,
    kaspaExplorer: com.kachat.app.models.KaspaExplorer,
    onDone: () -> Unit,
    onAddToPortfolio: () -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val uriHandler = LocalUriHandler.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    /** A portfolio holds this swap now ([SwapService.swapKeysInPortfolios], read as the sheet shows):
     *  its entry deleted in Portfolio, it can be added again (iOS 5d9bb760, owner 2026-12-01). */
    var inPortfolio by remember { mutableStateOf(false) }
    // under the swap's key or its Kaspa transaction's (added from an address's history: iOS
    // 46bde0ad, audit 2026-12-01-2 M11), read again once Add to Portfolio saved
    LaunchedEffect(swap.id, service.portfolioRevision) {
        inPortfolio = service.swapIsInPortfolio(swap)
    }
    BackHandler(onBack = onDone)
    fun copyAddress(address: String) {
        clipboard.setText(AnnotatedString(address))
        showAddressCopiedToast(context, address)
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        IosSheetNavBar(
            title = stringResource(R.string.swap_details),
            trailing = { IosBarTextButton(stringResource(R.string.done), onClick = onDone, bold = true) },
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            DetailSection(null) {
                Text(swapSummary(swap), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(swapDate(swap.createdAtMillis), color = colors.textSecondary, fontSize = 12.sp)
                if (!swap.isTrestly) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) { SwapQrCode(swap.payinAddress) }
                }
            }
            // A finished swap's Add to Portfolio, big and first under the swap (iOS 5d9bb760, owner
            // 2026-12-01: easy to see)
            if (swap.status == "finished") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .clip(CircleShape)
                        .background(if (inPortfolio) colors.surfaceVariant else KaspaTeal)
                        .clickable(enabled = !inPortfolio) {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            onAddToPortfolio()
                        },
                ) {
                    Icon(
                        if (inPortfolio) Icons.Filled.Check else Icons.Filled.PieChart,
                        contentDescription = null,
                        tint = if (inPortfolio) colors.textSecondary else Color.Black,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        stringResource(if (inPortfolio) R.string.buysell_added_to_portfolio else R.string.kp_add_to_portfolio_9eb23),
                        color = if (inPortfolio) colors.textSecondary else Color.Black,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            @Composable
            fun statusSection() {
                DetailSection(stringResource(R.string.status)) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(swapStatusName(swap.status), color = swapStatusColor(swap.status), fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    }
                }
            }
            @Composable
            fun refreshRow(failure: Int) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable {
                        if (isRefreshing) return@clickable
                        isRefreshing = true
                        scope.launch {
                            val status = service.refreshSwapStatusNow(swap.id)
                            isRefreshing = false
                            IosToasts.show(
                                if (status != null) context.getString(R.string.swap_status_value, swapStatusResource(status)?.let { context.getString(it) } ?: status)
                                else context.getString(failure)
                            )
                        }
                    }.padding(vertical = 4.dp),
                ) {
                    Text(stringResource(R.string.swap_refresh_status), color = KaspaTeal, modifier = Modifier.weight(1f))
                    if (isRefreshing) IosActivityIndicator(modifier = Modifier.size(16.dp))
                }
            }
            if (swap.isTrestly) {
                // A kUSDT swap through Trestly's pool on Kaspa (iOS b49a021d `trestlySections`): the
                // address it traded from, its status, and its Kaspa transaction. No deposit address
                // or exchange id: nothing was sent to a third party.
                DetailSection(stringResource(R.string.swap_swapped_through)) {
                    Text(stringResource(R.string.swap_trestly_kusdt_pool), color = colors.textPrimary)
                }
                DetailSection(stringResource(R.string.address)) {
                    Text(
                        swap.payoutAddress,
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().clickable { copyAddress(swap.payoutAddress) },
                    )
                }
                statusSection()
                DetailSection(stringResource(R.string.transaction_id)) {
                    Text(
                        swap.id,
                        color = colors.textPrimary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.fillMaxWidth().clickable {
                            clipboard.setText(AnnotatedString(swap.id))
                            haptic(IosHaptic.SUCCESS)
                            IosToasts.show(context.getString(R.string.transaction_id_copied))
                        },
                    )
                }
                DetailSection(null) {
                    refreshRow(R.string.swap_couldnt_reach_network)
                    HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                    Text(
                        stringResource(R.string.view_in_explorer),
                        color = KaspaTeal,
                        modifier = Modifier.fillMaxWidth().clickable {
                            val url = kaspaExplorer.txUrl(swap.id)
                            // K's own Explorer (iOS bfb902b7): this sheet closes, or its page would open behind it.
                            if (com.kachat.app.services.explorer.ExplorerDeepLink.openIfLink(url)) onDone()
                            else try { uriHandler.openUri(url) } catch (e: Exception) {}
                        }.padding(vertical = 4.dp),
                    )
                }
                return@Column
            }
            DetailSection(stringResource(R.string.swap_deposit_address)) {
                Text(
                    swap.payinAddress,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clickable { copyAddress(swap.payinAddress) },
                )
            }
            val tag = swap.payinExtraId
            if (!tag.isNullOrEmpty()) {
                SwapDepositTagBox(tag) {
                    clipboard.setText(AnnotatedString(tag))
                    haptic(IosHaptic.SUCCESS)
                    IosToasts.show(context.getString(R.string.swap_destination_tag_copied))
                }
            }
            DetailSection(stringResource(R.string.swap_payout_address)) {
                Text(
                    swap.payoutAddress,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clickable { copyAddress(swap.payoutAddress) },
                )
                val payoutTag = swap.payoutExtraId
                if (!payoutTag.isNullOrEmpty()) {
                    Text(stringResource(R.string.swap_destination_tag_value, payoutTag), color = colors.textSecondary, fontSize = 12.sp)
                }
            }
            statusSection()
            DetailSection(stringResource(R.string.swap_exchange_id)) {
                Text(
                    swap.id,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clickable {
                        clipboard.setText(AnnotatedString(swap.id))
                        haptic(IosHaptic.SUCCESS)
                        IosToasts.show(context.getString(R.string.swap_exchange_id_copied))
                    },
                )
            }
            DetailSection(null) {
                refreshRow(R.string.swap_couldnt_reach_changenow)
                HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
                Text(
                    stringResource(R.string.swap_view_on_changenow),
                    color = KaspaTeal,
                    modifier = Modifier.fillMaxWidth().clickable {
                        try { uriHandler.openUri(changeNowTxUrl(swap.id)) } catch (e: Exception) {}
                    }.padding(vertical = 4.dp),
                )
            }
        }
    }
}

/** A Form section: an optional small caps header over a rounded card. */
@Composable
private fun DetailSection(header: String?, content: @Composable () -> Unit) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (header != null) {
            Text(header.uppercase(), color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.padding(start = 16.dp))
        }
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surface).padding(horizontal = 16.dp, vertical = 12.dp),
        ) { content() }
    }
}

// Before You Swap

private const val CHANGENOW_TERMS_URL = "https://changenow.io/terms-of-use"
/** "Powered by ChangeNOW" opens ChangeNOW's own terms page (iOS SwapView). */
private const val CHANGENOW_TERMS_SHORT_URL = "https://changenow.io/terms-of-use/changenow-terms"

private fun changeNowTxUrl(id: String) = "https://changenow.io/exchange/txs/$id"

/**
 * iOS `SwapAgreementsView` ("Before You Swap"): shown before Swap opens until it's accepted on this
 * account. ChangeNOW's, a third party K doesn't run, with its terms and a checkbox; Continue
 * unlocks once it's checked. (Trestly's card was beside it until Trestly closed, iOS cf8b57dd.)
 */
@Composable
private fun SwapAgreementsPage(onCancel: () -> Unit, onAccept: () -> Unit) {
    val colors = LocalAppColors.current
    var changeNowChecked by rememberSaveable { mutableStateOf(false) }
    val ready = changeNowChecked

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        IosSheetNavBar(
            title = stringResource(R.string.swap_before_you_swap),
            leading = { IosBarTextButton(stringResource(R.string.cancel), onClick = onCancel) },
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Text(stringResource(R.string.swapcf8b_agreements_intro), color = colors.textSecondary, fontSize = 15.sp)
            AgreementCard(
                title = "ChangeNOW",
                subtitle = stringResource(R.string.swap_coins_on_other_networks),
                icon = { Icon(Icons.Filled.SwapHorizontalCircle, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(34.dp)) },
                text = stringResource(R.string.swap_changenow_agreement),
                termsTitle = stringResource(R.string.swap_read_changenow_terms),
                termsUrl = CHANGENOW_TERMS_URL,
                checkboxText = stringResource(R.string.swap_changenow_checkbox),
                checked = changeNowChecked,
                onToggle = { changeNowChecked = !changeNowChecked },
            )
        }
        Box(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .clip(CircleShape)
                    .background(KaspaTeal.copy(alpha = if (ready) 1f else 0.4f))
                    .clickable(enabled = ready, onClick = onAccept),
            ) {
                Text(stringResource(R.string.continue_label), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun AgreementCard(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    text: String,
    termsTitle: String,
    termsUrl: String,
    checkboxText: String,
    checked: Boolean,
    onToggle: () -> Unit,
) {
    val colors = LocalAppColors.current
    val uriHandler = LocalUriHandler.current
    val haptic = rememberHaptics()
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth().iosGlass(20.dp).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            icon()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = colors.textSecondary, fontSize = 12.sp)
            }
        }
        Text(text, color = colors.textSecondary, fontSize = 15.sp)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.clickable { try { uriHandler.openUri(termsUrl) } catch (e: Exception) {} },
        ) {
            Icon(Icons.Outlined.Description, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
            Text(termsTitle, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = androidx.compose.ui.semantics.Role.Checkbox,
                ) {
                    haptic(IosHaptic.SELECTION)
                    onToggle()
                },
        ) {
            Icon(
                if (checked) Icons.Filled.CheckBox else Icons.Outlined.CheckBoxOutlineBlank,
                contentDescription = null,
                tint = if (checked) KaspaTeal else colors.textSecondary,
                modifier = Modifier.size(24.dp),
            )
            Text(checkboxText, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
/**
 * Why the swap or exchange asked for on this step didn't go: over the step's own button, in red
 * (iOS 46bde0ad `SwapFailureNote`, audit 2026-12-01-2 M1: a toast was hidden under the pushed
 * step). Nothing when the last attempt didn't fail.
 */
@Composable
private fun SwapFailureNote(swap: SwapService, modifier: Modifier = Modifier) {
    val state = swap.createSwapState
    val failed = state.status == SwapService.CreateSwapStatus.FAILED
    // the message stays while the note fades out
    var shownMessage by remember { mutableStateOf<String?>(null) }
    if (failed) shownMessage = state.errorMessage
    androidx.compose.animation.AnimatedVisibility(
        visible = failed,
        enter = fadeIn(tween(200)),
        exit = fadeOut(tween(200)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        ) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = SwapRed, modifier = Modifier.size(18.dp))
            Text(
                shownMessage ?: stringResource(R.string.swap_failed),
                color = SwapRed,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

