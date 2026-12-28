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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import com.kachat.app.R
import com.kachat.app.models.KachatNameLabel
import com.kachat.app.services.covenants.KaspaGiftState
import com.kachat.app.services.explorer.ExplorerDeepLink
import com.kachat.app.services.invites.InviteContracts
import com.kachat.app.services.invites.InviteException
import com.kachat.app.services.invites.InviteLink
import com.kachat.app.services.invites.InviteManager
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelNotice
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.IosFullSheet
import com.kachat.app.ui.screens.KachatDeepLink
import com.kachat.app.ui.screens.KachatExpiredNamesViewModel
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.SendContinueButton
import com.kachat.app.ui.screens.SendStepHeader
import com.kachat.app.ui.screens.SheetBarButton
import com.kachat.app.ui.screens.SheetNavBar
import com.kachat.app.ui.screens.SpendingAddressSendFlow
import com.kachat.app.ui.screens.openChatInKaChat
import com.kachat.app.ui.screens.qrScreenBackground
import com.kachat.app.ui.screens.rememberScreenRunning
import com.kachat.app.ui.screens.sendKaspaGlass
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.mirrorInRtl
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import com.kachat.app.util.tr
import com.kachat.app.viewmodels.InviteViewModel
import com.kachat.app.viewmodels.WalletViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Invites (owner, 2026-12-04, INVITES.md; iOS 7e0a520b InviteViews.swift): how many a username has ready, the links made,
// and the shared pot they come out of. An invite's link opens it: never shown in a list, a quote or a banner.

/** What an invite's state looks like in a row (iOS `InviteText.symbol`). */
private val KaspaGiftState.inviteIcon: ImageVector
    get() = when (this) {
        is KaspaGiftState.Opened -> Icons.Filled.Check
        is KaspaGiftState.Returned -> com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward
        KaspaGiftState.Unknown, KaspaGiftState.Empty, is KaspaGiftState.Waiting -> Icons.Filled.Email
    }

/** iOS 7e0a520b `InviteText`. */
internal object InviteText {
    /** "0.2 KAS": what each one gives. */
    val given: String get() = WaitingPeriodText.amount(InviteContracts.GIVEN_SOMPI)

    /** One invite made, in a line. [noNode]: no Kaspa node answers, said instead of "Checking…" (iOS 7d3fc478
     *  `NodeAnswerWatch.checking`, audit 2026-12-08-2 L23). */
    fun line(
        item: InviteManager.Made,
        state: KaspaGiftState,
        now: Long = System.currentTimeMillis(),
        noNode: Boolean = com.kachat.app.services.NodeAnswerWatch.noNode.value,
    ): String = when (state) {
        KaspaGiftState.Unknown -> com.kachat.app.services.NodeAnswerWatch.checking(noNode)
        KaspaGiftState.Empty -> tr(R.string.covuibb_on_its_way)
        is KaspaGiftState.Waiting -> {
            val ends = InviteRules.backToPotAt(item.createdAt, InviteContracts.current.linkBack)
            if (ends <= now) tr(R.string.invui7e_going_back) else tr(R.string.invui7e_not_opened_yet, KaspaGiftText.shortDay(ends, now))
        }
        is KaspaGiftState.Opened -> tr(R.string.covuibb_opened)
        is KaspaGiftState.Returned -> tr(R.string.invui7e_back_in_the_pot)
    }
}

// MARK: Chats' Invite

/**
 * Chats' title row with Invite at its end, under Select, for whoever owns a username (iOS 7e0a520b `filterTitle` and
 * `InviteChatsButton`, owner 2026-12-04: the only way to Invites). [content] is the title and Search, which keep their whole
 * width first; Invite takes what's left, and is the envelope alone when its name doesn't fit (iOS `ViewThatFits`).
 */
@Composable
fun InviteBesideTitle(
    showsInvite: Boolean,
    walletViewModel: WalletViewModel,
    modifier: Modifier = Modifier,
    names: KachatExpiredNamesViewModel = hiltViewModel(),
    invites: InviteViewModel = hiltViewModel(),
    content: @Composable RowScope.() -> Unit,
) {
    val ownsAny by names.model.ownsAny.collectAsState()
    var isShown by remember { mutableStateOf(false) }
    val shows = showsInvite && ownsAny
    // an invite of yours opened, tapped with no opener's chat to show: Invites, which lists it (iOS 7d3fc478 `InvitesRoute`,
    // audit 2026-12-07-4 L4)
    val invitesAsked by com.kachat.app.services.covenants.InvitesRoute.pending.collectAsState()
    LaunchedEffect(invitesAsked) {
        if (invitesAsked && com.kachat.app.services.covenants.InvitesRoute.pending.compareAndSet(true, false)) isShown = true
    }
    // read ahead while Invite shows, so Invites opens with its numbers (iOS cbf88b2d `.task { refreshIfStale() }`, owner
    // 2026-12-06): at most every two minutes
    LaunchedEffect(shows) {
        if (!shows) return@LaunchedEffect
        try {
            invites.manager.refreshIfStale()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Invites", "Reading ahead failed: ${e.message}")
        }
    }
    Layout(
        modifier = modifier,
        content = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
            if (shows) {
                InviteChatsLabel(isEnvelopeOnly = false) { isShown = true }
                InviteChatsLabel(isEnvelopeOnly = true) { isShown = true }
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        if (measurables.size < 3 || !constraints.hasBoundedWidth) {
            val leading = measurables[0].measure(loose)
            return@Layout layout(leading.width, leading.height) { leading.placeRelative(0, 0) }
        }
        // HStack(spacing: 8) with a Spacer between Search and Invite: 8 either side of it
        val gap = 16.dp.roundToPx()
        val full = measurables[1].measure(loose)
        val envelope = measurables[2].measure(loose)
        val leading = measurables[0].measure(loose.copy(maxWidth = (constraints.maxWidth - gap - envelope.width).coerceAtLeast(0)))
        val invite = if (leading.width + gap + full.width <= constraints.maxWidth) full else envelope
        val width = constraints.maxWidth
        val height = maxOf(leading.height, invite.height)
        layout(width, height) {
            leading.placeRelative(0, (height - leading.height) / 2)
            invite.placeRelative(width - invite.width, (height - invite.height) / 2)
        }
    }
    if (isShown) {
        InvitesSheet(walletViewModel, onDismissed = { isShown = false })
    }
}

@Composable
private fun InviteChatsLabel(isEnvelopeOnly: Boolean, onClick: () -> Unit) {
    val haptic = rememberHaptics()
    val title = stringResource(R.string.invui7e_invite)
    Box(Modifier.padding(vertical = 6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .height(32.dp)
                .clip(CircleShape)
                .background(KaspaTeal.copy(alpha = 0.15f))
                .clickable(role = Role.Button, onClickLabel = title) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onClick()
                }
                .padding(horizontal = 12.dp),
        ) {
            Icon(Icons.Filled.Email, contentDescription = if (isEnvelopeOnly) title else null, tint = KaspaTeal, modifier = Modifier.size(17.dp))
            if (!isEnvelopeOnly) Text(title, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
    }
}

/** Invites in its sheet; it stays while one is being made (iOS `.interactiveDismissDisabled(manager.isMaking)`). */
@Composable
private fun InvitesSheet(walletViewModel: WalletViewModel, onDismissed: () -> Unit, viewModel: InviteViewModel = hiltViewModel()) {
    val isMaking by viewModel.manager.isMaking.collectAsState()
    // an invite being made: a route waits for it (iOS 7612c310, audit 2026-12-08-6 M10)
    com.kachat.app.ui.HoldsRoutes(isMaking)
    IosFullSheet(onDismissed = onDismissed, swipeToDismiss = !isMaking) { close ->
        InvitesScreen(walletViewModel, onClose = close)
    }
}

// MARK: Invites

/** Invites (iOS 7e0a520b `InvitesView`): how many are ready, the shared pot, and the ones made. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InvitesScreen(walletViewModel: WalletViewModel, onClose: () -> Unit, viewModel: InviteViewModel = hiltViewModel()) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val manager = viewModel.manager
    val ownAddress by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    // the computed ones below read these: a change of any draws it again
    val potSompi by manager.potSompi.collectAsState()
    val earners by manager.earners.collectAsState()
    val savedCount by manager.savedCount.collectAsState()
    val made by manager.made.collectAsState()
    val states by manager.states.collectAsState()
    val isLoaded by manager.isLoaded.collectAsState()
    val isMaking by manager.isMaking.collectAsState()
    val sent = remember(made) { manager.sent }
    val readyCount = savedCount + earners.sumOf { it.count }
    val hasUsername = manager.hasUsername
    val potIsLow = remember(potSompi, earners, savedCount) { manager.potIsLow }
    var shown by remember { mutableStateOf<String?>(null) }
    var isAdding by remember { mutableStateOf(false) }
    var isGifting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var asksAboutPot by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val explorer by walletViewModel.kaspaExplorer.collectAsState()
    BackHandler { if (!isMaking) onClose() }

    LaunchedEffect(Unit) {
        manager.load()
        // reads histories from the REST API, which can be slow: what counts comes from the nodes
        launch {
            try {
                manager.run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Invites", "A run failed: ${e.javaClass.simpleName}")
            }
        }
    }
    // on the foreground beat, and nothing while K isn't active (iOS 1c54aa68, audit 2026-12-10 L3)
    LookWhileShown(Unit, beatOffsetMs = 4_000L) { if (!manager.isMaking.value) manager.refresh() }

    fun make() {
        haptic(IosHaptic.IMPACT_MEDIUM)
        scope.launch {
            try {
                val item = manager.make()
                haptic(IosHaptic.SUCCESS)
                shown = item.address
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptic(IosHaptic.ERROR)
                problem = covenantError(e)
            }
            try {
                manager.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    val pullState = rememberPullToRefreshState()
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            try {
                // a pull looks for links made on any device too, not only the counts (iOS 1c54aa68, owner 2026-12-10)
                manager.rescan()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            pullState.endRefresh()
        }
    }

    Column(Modifier.fillMaxSize().background(colors.background)) {
        SheetNavBar(
            title = stringResource(R.string.inv7e_invites),
            // not while an invite is being made, as a swipe can't close it then (iOS 1c54aa68, audit 2026-12-10-4 L5)
            trailing = { SheetBarButton(stringResource(R.string.done), onClick = onClose, enabled = !isMaking) },
        )
        Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(pullState.nestedScrollConnection)) {
            Column(
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                InvitesReady(
                    count = InviteRules.readyText(isLoaded, readyCount),
                    line = readyLine(isLoaded, hasUsername, savedCount, manager.nextDate),
                )
                InvitesPot(potSompi, onAbout = { asksAboutPot = true }, onAdd = { isAdding = true })
                if (sent.isNotEmpty()) {
                    Text(
                        stringResource(R.string.invui7e_your_invites), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                    sent.forEach { item ->
                        // what's over is kept apart from [states]: the manager says which (read again when [states] moves)
                        InviteRow(item, remember(states, item.address) { manager.state(item.address) }) {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            shown = item.address
                        }
                    }
                }
            }
            PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
        }
        when (InviteRules.bottom(isLoaded, hasUsername, savedCount, potIsLow)) {
            InviteRules.Bottom.GET_USERNAME -> SendContinueButton(title = stringResource(R.string.welcome2_get_username), isEnabled = true) {
                onClose()
                // the .kachat tab, where names are claimed
                KachatDeepLink.pendingTab.value = true
            }
            InviteRules.Bottom.ADD_TO_POT -> SendContinueButton(
                title = stringResource(R.string.invui7e_add_to_the_pot),
                isEnabled = true,
                secondaryTitle = stringResource(R.string.covuibb_gift_kaspa),
                secondaryIcon = com.kachat.app.ui.theme.IosSymbols.GiftFill,
                onSecondary = { isGifting = true },
            ) { isAdding = true }
            InviteRules.Bottom.INVITE -> SendContinueButton(
                title = stringResource(if (isMaking) R.string.invui7e_making else R.string.invui7e_invite_someone),
                isEnabled = readyCount > 0 && !isMaking,
            ) { make() }
        }
    }

    shown?.let { address ->
        val working by manager.working.collectAsState()
        // its Take It Back under way: a route waits for it (iOS 7612c310, audit 2026-12-08-6 M10)
        com.kachat.app.ui.HoldsRoutes(address in working)
        IosFullSheet(onDismissed = { shown = null }, swipeToDismiss = address !in working, qrScreen = true) { close ->
            InviteDetail(address, manager, walletViewModel, onClose = close)
        }
    }
    if (isAdding) {
        IosFullSheet(onDismissed = { isAdding = false }, swipeToDismiss = false) { close ->
            InvitePotAdd(walletViewModel, manager, onClose = close)
        }
    }
    val from = ownAddress
    if (isGifting && from != null) {
        IosFullSheet(onDismissed = { isGifting = false }, swipeToDismiss = false) { close ->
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
    PanelNotice(stringResource(R.string.invui7e_couldnt_make), problem) { problem = null }
    PanelQuestion(
        question = if (asksAboutPot) PanelMenu.Question(stringResource(R.string.invui7e_shared_pot), stringResource(R.string.invui7e_pot_note)) else null,
        // the pot's address in the chosen explorer, then OK (owner 2026-12-09, iOS bfe54a84)
        choices = buildList {
            manager.potAddress?.let { explorer.addressUrl(it) }?.let { url ->
                add(FloatingActionItem(stringResource(R.string.view_in_explorer), Icons.Filled.Public) {
                    if (ExplorerDeepLink.openIfLink(url)) onClose() else uriHandler.openUri(url)
                })
            }
            add(FloatingActionItem(stringResource(R.string.ok), Icons.Filled.Check))
        },
        onDone = { asksAboutPot = false },
    )
}

@Composable
private fun readyLine(isLoaded: Boolean, hasUsername: Boolean, savedCount: Int, nextDate: Long?): String {
    val what = stringResource(R.string.invui7e_each_gives, InviteText.given)
    // not read yet because no node answers: said so, never "…" for the whole outage (iOS 7d3fc478, audit 2026-12-08-2 L23)
    val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
    if (!isLoaded && noNode) return what + "\n" + stringResource(R.string.a7dchat2_no_node_answered)
    return when (InviteRules.readyMore(isLoaded, hasUsername, savedCount, nextDate)) {
        InviteRules.ReadyMore.NOTHING -> what
        InviteRules.ReadyMore.OWN_A_USERNAME -> what + "\n" + stringResource(R.string.invui7e_own_a_username)
        InviteRules.ReadyMore.NEXT_ONE -> what + "\n" + stringResource(R.string.invui7e_next_one_comes, KaspaGiftText.shortDay(maxOf(0L, nextDate ?: 0L)))
    }
}

@Composable
private fun InvitesReady(count: String, line: String) {
    val colors = LocalAppColors.current
    Column(
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(stringResource(R.string.invui7e_invites_ready), color = colors.textSecondary, fontSize = 15.sp)
        Text(
            count, color = colors.textPrimary, fontSize = 52.sp, fontWeight = FontWeight.Bold, fontFamily = IosRoundedFontFamily,
            style = TextStyle(fontFeatureSettings = "tnum"),
        )
        Text(line, color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun InvitesPot(potSompi: Long?, onAbout: () -> Unit, onAdd: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(16.dp),
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(role = Role.Button) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onAbout()
                },
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(stringResource(R.string.invui7e_shared_pot), color = colors.textSecondary, fontSize = 15.sp)
                Icon(Icons.Outlined.Info, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(15.dp))
            }
            KachatFitText(
                potSompi?.let { WaitingPeriodText.amount(it) } ?: "…", color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold,
                minScale = 0.6f,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .height(44.dp)
                .clip(CircleShape)
                .background(KaspaTeal.copy(alpha = 0.18f))
                .clickable(role = Role.Button) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onAdd()
                }
                .padding(horizontal = 18.dp),
        ) {
            Icon(Icons.Filled.Add, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
            Text(stringResource(R.string.add), color = KaspaTeal, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun InviteRow(item: InviteManager.Made, state: KaspaGiftState, onClick: () -> Unit) {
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
            Icon(state.inviteIcon, contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
        }
        // read here, so "Checking…" turns to no node answered (and back) as it happens (audit 2026-12-08-2 L23)
        val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
        Text(
            InviteText.line(item, state, noNode = noNode), color = colors.textPrimary, fontSize = 15.sp,
            modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
        )
        Text(rowDay(item.createdAt), color = colors.textSecondary, fontSize = 12.sp)
        Spacer(Modifier.width(14.dp))
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp).mirrorInRtl())
    }
}

/** Kaspa for everyone's invites, from one of your addresses (iOS `InvitePotAddView`): Send Kaspa, to the pot and no other. */
@Composable
private fun InvitePotAdd(walletViewModel: WalletViewModel, manager: InviteManager, onClose: () -> Unit) {
    val ownAddress by walletViewModel.address.collectAsState()
    val balanceSompi by walletViewModel.balanceSompi.collectAsState()
    val from = ownAddress
    val pot = remember { manager.potAddress }
    if (from == null || pot == null) {
        BackHandler(onBack = onClose)
        return
    }
    SpendingAddressSendFlow(
        fromAddress = from,
        balanceSompi = balanceSompi,
        title = stringResource(R.string.invui7e_add_to_the_pot),
        viewModel = walletViewModel,
        onDone = onClose,
        prefillAddress = pot,
        prefillName = stringResource(R.string.invui7e_shared_pot),
        recipientIsFixed = true,
        isForInvites = true,
    )
}

/** One invite made (iOS `InviteDetailView`): its QR code and link for as long as it opens something, and cancelling it. */
@Composable
private fun InviteDetail(address: String, manager: InviteManager, walletViewModel: WalletViewModel, onClose: () -> Unit) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    val explorer by walletViewModel.kaspaExplorer.collectAsState()
    val made by manager.made.collectAsState()
    val states by manager.states.collectAsState()
    val working by manager.working.collectAsState()
    val item = made.firstOrNull { it.address == address }
    val state = remember(states, address) { manager.state(address) }
    val isBusy = address in working
    val link by produceState<InviteLink?>(null, item?.coin) { value = item?.let { manager.link(it) } }
    val canCancel = InviteRules.canCancel(state, link != null)
    var asksCancel by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    BackHandler { if (!isBusy) onClose() }

    // what the network says of it, until it's over
    val running = rememberScreenRunning(Lifecycle.State.STARTED)
    LaunchedEffect(running, link) {
        val own = link ?: return@LaunchedEffect
        while (running) {
            val now = try {
                manager.refresh(own)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                KaspaGiftState.Unknown
            }
            if (now.isOver) break
            // on the shared beat, not a timer of its own (iOS 75f61141, audit 2026-12-20)
            com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(offsetMs = 2_000L)
        }
    }

    fun cancel() {
        val own = link ?: return
        problem = null
        scope.launch {
            try {
                manager.cancel(own)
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
        SendStepHeader(stringResource(R.string.invui7e_invite))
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
                if (item != null) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!state.isOver) {
                            Text(
                                stringResource(R.string.invui7e_for_someone_new, InviteText.given), color = colors.textPrimary, fontSize = 22.sp,
                                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                            )
                        }
                        // no node answering said so, as it happens (iOS 7d3fc478, audit 2026-12-08-2 L23)
                        val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
                        Text(InviteText.line(item, state, noNode = noNode), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    }
                    link?.takeIf { !state.isOver }?.let { own ->
                        GiftLinkQr(remember(own) { own.url }, stringResource(R.string.inv7e_invite_link), stringResource(R.string.invui7e_qr_note))
                    }
                    problem?.let { Text(it, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center) }
                    item.txId?.let { explorer.txUrl(it) }?.let { url ->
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
            secondaryTitle = if (canCancel) stringResource(R.string.invui7e_cancel_this_invite) else null,
            secondaryIcon = com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward,
            onSecondary = if (canCancel) ({ asksCancel = true }) else null,
            action = onClose,
        )
    }
    PanelQuestion(
        question = if (asksCancel) PanelMenu.Question(stringResource(R.string.invui7e_cancel_this_invite_q), stringResource(R.string.invui7e_cancel_note)) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.invui7e_cancel_this_invite), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward) { cancel() },
            FloatingActionItem(stringResource(R.string.not_now), Icons.Filled.Close),
        ),
        onDone = { asksCancel = false },
    )
}

// MARK: Opening one

/**
 * An invite link tapped or scanned (iOS 7e0a520b `InviteOpenView`): who it's from, and Open. Then a first person to write
 * to. Drawn in the sheet it's in; [onBusyChange] true: that sheet stays.
 */
@Composable
internal fun InviteOpenContent(
    link: InviteLink,
    onClose: () -> Unit,
    onBusyChange: (Boolean) -> Unit,
    /** Inside the Welcome Guide (owner, 2026-12-05; iOS d866f750): see `KaspaGiftLinkContent`'s. */
    onDone: ((leftUnopened: Boolean) -> Unit)? = null,
    viewModel: InviteViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val manager = viewModel.manager
    val states by manager.states.collectAsState()
    val working by manager.working.collectAsState()
    val openedHere by manager.openedHere.collectAsState()
    val address = remember(link) { link.address ?: "" }
    val inviterAddress = remember(link) { link.inviterAddress }
    val state = remember(states, address) { manager.state(address) }
    // from the tap on: what comes before the send takes a moment too (iOS fb6829bf)
    var isOpening by remember(link) { mutableStateOf(false) }
    val isBusy = address in working || isOpening
    val isOwn = remember(link) { manager.isOwn(link) }
    val isOurs = address in openedHere
    // an account holding a username isn't new (iOS fb6829bf `isNotNew`)
    val namesModel: KachatExpiredNamesViewModel = hiltViewModel()
    val isOwner by manager.isOwner.collectAsState()
    val ownsAny by namesModel.model.ownsAny.collectAsState()
    val isNotNew = isOwner ?: ownsAny
    LaunchedEffect(link) { manager.checkIsNew() }
    // the cached name only: the registry looks it up, and this draws again when it lands
    val inviter = KachatNamesRegistry.cachedIdentityOf(inviterAddress)?.label?.let { KachatNameLabel.display(it) }
    var problem by remember(link) { mutableStateOf<String?>(null) }
    var justOpened by remember(link) { mutableStateOf(false) }
    // still "Checking…" after a while: the network didn't answer yet, and the screen says so (iOS e15d1503)
    var isSlow by remember(link) { mutableStateOf(false) }
    LaunchedEffect(link) {
        delay(15_000L)
        isSlow = true
    }
    val latestBusyChange by rememberUpdatedState(onBusyChange)
    LaunchedEffect(isBusy) { latestBusyChange(isBusy) }
    // in the guide, back stays the guide's (iOS d866f750)
    BackHandler(enabled = onDone == null) { if (!isBusy) onClose() }
    fun close(leftUnopened: Boolean) {
        if (onDone != null) onDone(leftUnopened) else onClose()
    }

    // every few seconds while one on its way could land; a dead link isn't asked about for ever
    val running = rememberScreenRunning(Lifecycle.State.STARTED)
    LaunchedEffect(running, link) {
        var looks = 0L
        while (running) {
            val now = try {
                manager.refresh(link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Invites", "An invite couldn't be looked at: ${e.javaClass.simpleName}")
                KaspaGiftState.Unknown
            }
            if (now.isOver) break
            looks += 1
            // one waiting is looked at on the shared foreground beat, never a 15 s timer of its own (iOS 1c54aa68, audit
            // 2026-12-10-6 B6)
            if (now == KaspaGiftState.Unknown || now == KaspaGiftState.Empty) {
                delay(InviteRules.openWaitSeconds(now, looks) * 1_000L)
            } else {
                com.kachat.app.services.ForegroundBeat.sleepUntilNextBeat(2_500L)
            }
        }
    }

    fun openIt() {
        if (isOpening) return
        isOpening = true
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
                // the screen itself says that one
                if ((e as? InviteException)?.failure != InviteManager.Failure.NOT_NEW) problem = covenantError(e)
                try {
                    manager.refresh(link)
                } catch (e2: CancellationException) {
                    throw e2
                } catch (_: Exception) {
                }
            } finally {
                isOpening = false
            }
        }
    }

    fun sayHi() {
        onClose()
        // the chat, once the sheet has gone (iOS: after 0.45 s); the shell opens it from the deep link
        openChatInKaChat(context, inviterAddress)
    }

    // "Checking…", or that no Kaspa node answers (iOS 7d3fc478 `NodeAnswerWatch.checking`, audit 2026-12-08-2 L23)
    val noNode by com.kachat.app.services.NodeAnswerWatch.noNode.collectAsState()
    val line = when (state) {
        KaspaGiftState.Unknown -> stringResource(if (noNode) R.string.a7dchat2_no_node_answered else R.string.indexer_status_checking)
        KaspaGiftState.Empty -> stringResource(R.string.invui7e_still_on_its_way)
        is KaspaGiftState.Waiting -> when {
            isOwn -> stringResource(R.string.inv7e_own_invite)
            isNotNew -> stringResource(R.string.inv7e_not_new)
            inviter != null -> stringResource(R.string.invui7e_invited_you_by, "@$inviter", InviteText.given)
            else -> stringResource(R.string.invui7e_invited_you, InviteText.given)
        }
        is KaspaGiftState.Opened -> stringResource(if (isOurs) com.kachat.app.services.WalletOnly.word(R.string.invui7e_its_yours) else R.string.invui7e_already_opened)
        is KaspaGiftState.Returned -> stringResource(R.string.invui7e_went_back)
    }
    val amount = (state as? KaspaGiftState.Opened)?.amount?.takeIf { isOurs }
    val bump by animateFloatAsState(
        if (justOpened) 1.1f else 1f,
        if (justOpened) spring(dampingRatio = 0.45f, stiffness = 440f) else spring(dampingRatio = 0.7f, stiffness = 250f),
        label = "inviteBump",
    )

    Column(Modifier.fillMaxSize().background(colors.background)) {
        SendStepHeader(stringResource(R.string.invui7e_invite))
        Column(
            modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            Box(Modifier.scale(bump).size(148.dp).background(KaspaTeal.copy(alpha = 0.16f), CircleShape), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = state is KaspaGiftState.Opened && isOurs,
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        val spec = spring<Float>(dampingRatio = 0.6f, stiffness = 195f)
                        val enter = scaleIn(spec, initialScale = if (targetState) 0.2f else 1.6f) + fadeIn(spec)
                        val exit = scaleOut(spec, targetScale = if (initialState) 0.2f else 1.6f) + fadeOut(spec)
                        (enter togetherWith exit).using(SizeTransform(clip = false))
                    },
                    label = "inviteOpened",
                ) { isOpened ->
                    if (isOpened) {
                        Image(painterResource(R.drawable.ic_kaspa_logo), contentDescription = null, modifier = Modifier.size(104.dp))
                    } else {
                        Icon(Icons.Filled.Email, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(70.dp))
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
                color = if (isOurs) colors.textSecondary else colors.textPrimary,
                fontSize = if (isOurs) 17.sp else 20.sp,
                fontWeight = if (isOurs) FontWeight.Normal else FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (state == KaspaGiftState.Unknown && isSlow && problem == null) {
                Text(stringResource(R.string.e15d_still_checking), color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            problem?.let { Text(it, color = colors.danger, fontSize = 13.sp, textAlign = TextAlign.Center) }
        }
        when (InviteRules.openBottom(state, isOwn, isOurs, isNotNew)) {
            InviteRules.OpenBottom.OPEN -> SendContinueButton(
                title = stringResource(if (isBusy) R.string.covuibb_opening else R.string.kp55_open),
                isEnabled = !isBusy,
                onCancel = { if (!isBusy) close(leftUnopened = true) },
                action = { openIt() },
            )
            // in the guide a chat can't open over it, so Say Hi opens it once the guide is done (iOS b4ca4a7b, audit
            // 2026-12-05-2 M14)
            InviteRules.OpenBottom.SAY_HI -> if (com.kachat.app.services.WalletOnly.isOn) {
                // no chats to say it in (iOS 8004db51)
                SendContinueButton(
                    title = stringResource(R.string.done),
                    isEnabled = true,
                    action = { if (onDone != null) close(leftUnopened = false) else onClose() },
                )
            } else if (onDone != null) {
                SendContinueButton(
                    title = stringResource(R.string.done),
                    isEnabled = true,
                    secondaryTitle = stringResource(R.string.invui7e_say_hi),
                    secondaryIcon = Icons.Filled.ChatBubble,
                    onSecondary = {
                        com.kachat.app.services.covenants.InviteSayHi.pending = inviterAddress
                        close(leftUnopened = false)
                    },
                    action = { close(leftUnopened = false) },
                )
            } else {
                SendContinueButton(
                    title = stringResource(R.string.done),
                    isEnabled = true,
                    secondaryTitle = stringResource(R.string.invui7e_say_hi),
                    secondaryIcon = Icons.Filled.ChatBubble,
                    onSecondary = { sayHi() },
                    action = onClose,
                )
            }
            InviteRules.OpenBottom.CLOSE -> SendContinueButton(
                title = stringResource(if (state.isOver) R.string.done else R.string.close),
                isEnabled = true,
                action = { close(leftUnopened = !state.isOver) },
            )
        }
    }
}

// MARK: A username's own page

/** On a username's own page, while it has invites ready (iOS 7e0a520b `InviteKeepNote`): everything the owner can do to it
 *  starts their count over. Nothing at all until there's something to say. */
@Composable
internal fun InviteKeepNote(name: String, viewModel: InviteViewModel = hiltViewModel()) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val manager = viewModel.manager
    val earners by manager.earners.collectAsState()
    val isMaking by manager.isMaking.collectAsState()
    val count = earners.firstOrNull { it.id == name }?.count ?: 0
    if (count <= 0) return
    Column(
        modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().sendKaspaGlass(20.dp).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Filled.Email, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp).padding(top = 1.dp))
            Text(stringResource(R.string.invui7e_keep_note, "$count"), color = colors.textPrimary, fontSize = 15.sp)
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(CircleShape)
                .background(KaspaTeal.copy(alpha = 0.18f))
                .clickable(enabled = !isMaking, role = Role.Button) {
                    haptic(IosHaptic.IMPACT_MEDIUM)
                    scope.launch {
                        try {
                            manager.keep(from = name)
                            haptic(IosHaptic.SUCCESS)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            haptic(IosHaptic.ERROR)
                            manager.keepProblem.value = covenantError(e)
                        }
                    }
                },
        ) {
            Text(
                stringResource(if (isMaking) R.string.invui7e_keeping else R.string.invui7e_keep_them),
                color = if (isMaking) KaspaTeal.copy(alpha = 0.5f) else KaspaTeal, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** On that page itself (iOS 7e0a520b `InviteKeeping`): what keeping them ran into, and the owner's invites looked at. */
@Composable
internal fun InviteKeeping(isOwner: Boolean, viewModel: InviteViewModel = hiltViewModel()) {
    val manager = viewModel.manager
    val problem by manager.keepProblem.collectAsState()
    PanelNotice(stringResource(R.string.kp_something_went_wrong_kc), problem) { manager.keepProblem.value = null }
    LaunchedEffect(isOwner) {
        if (!isOwner) return@LaunchedEffect
        try {
            manager.refresh()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Invites", "Invites couldn't be looked at: ${e.javaClass.simpleName}")
        }
    }
}
