package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.DockLayout
import com.kachat.app.ui.components.messageHold
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/**
 * Kaspa Hub's own page (iOS 63daa3ed `KaspaHubHomePage`, owner 2026-12-10): every section switched on, in the order set
 * in Settings > Appearance > Kaspa Hub, each a card in Wallet's square look ([HubSquare]), two across. A tap opens the
 * section ([onOpen]); Kaspa Hub tapped again comes back here. The slider at the top right is Kaspa Hub's settings, in a
 * sheet. A card held lifts with Share (its `hub/<slug>` link alone, drawn as this card's own card in chats and posts)
 * and Open (iOS 1c54aa68, owner 2026-12-10); the dock's Kaspa Hub has no hold any more.
 */
@Composable
fun KaspaHubHomePage(
    onOpen: (AppTab) -> Unit,
) {
    val colors = LocalAppColors.current
    val hubHidden by DockLayout.hidden.collectAsState()
    // Trestly's site only where Trestly may operate (iOS 62f2b6ae `visibleHub`)
    val sections = rememberOrderedHub().filter { it !in hubHidden && DockLayout.offeredHere(it) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val dockInset = LocalDockInset.current
    Column(Modifier.fillMaxSize().background(colors.background)) {
        MainPageHeader(
            title = stringResource(R.string.shell_kaspa_hub),
            actions = {
                ToolbarIconButton(
                    com.kachat.app.ui.theme.IosSymbols.SliderHorizontal3,
                    contentDescription = stringResource(R.string.shell_kaspa_hub),
                    onClick = { showSettings = true },
                )
            },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 8.dp, bottom = 24.dp + dockInset),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // two across, each row as tall as its taller card (iOS LazyVGrid, the cards `maxHeight: .infinity`)
            for (row in sections.chunked(2)) {
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    for (tab in row) {
                        androidx.compose.runtime.key(tab) {
                            HubSquare(
                                tab = tab,
                                onClick = { onOpen(tab) },
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                            )
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    if (showSettings) {
        IosFullSheet(onDismissed = { showSettings = false }, swipeToDismiss = true, grouped = true) { close ->
            CompositionLocalProvider(LocalDockInset provides 0.dp) {
                KaspaHubSettingsScreen(onBack = close, inSheet = true)
            }
        }
    }
}

/**
 * A Hub section's card (iOS 63daa3ed `HubSquare`): Wallet's square ([walletSquareSurface]), the icon in its glowing
 * circle with the name beside it on one line (shrinking to fit: two broke "Usernames"), a small arrow at the top right
 * (no badge: a Hub section never holds one, iOS 1c54aa68 audit 2026-12-10-2 L16), and what the section holds under them
 * ([HubCardLinks.blurbRes]), the icon faint in the corner. A tap opens it; held, it lifts with Share and Open
 * (iOS 1c54aa68 `holdActions`).
 */
@Composable
fun HubSquare(
    tab: AppTab,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = KaspaTeal
    val name = stringResource(tab.labelRes)
    val blurb = HubCardLinks.blurbRes(tab)?.let { stringResource(it) }.orEmpty()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val shareTitle = stringResource(R.string.share)
    val shareSubtitle = stringResource(R.string.kp55_hub_link_subtitle)
    val openTitle = stringResource(R.string.kp55_open)
    val openSubtitle = stringResource(R.string.kp55_opens_this_card)
    val copied = stringResource(R.string.copied_to_clipboard)
    /** The card's link alone, as a bot's Share (iOS 1c54aa68 `share`). */
    fun share() {
        val url = HubCardLinks.shareUrl(tab) ?: return
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(url))
        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
        IosToasts.show(copied, durationMs = 1_800L)
    }
    val hold = com.kachat.app.ui.components.rememberMessageHold(cornerRadius = 22.dp) {
        listOfNotNull(
            HubCardLinks.shareUrl(tab)?.let {
                com.kachat.app.ui.components.FloatingActionItem(shareTitle, Icons.Default.IosShare, shareSubtitle) { share() }
            },
            com.kachat.app.ui.components.FloatingActionItem(
                openTitle, Icons.AutoMirrored.Filled.OpenInNew, openSubtitle,
            ) { onClick() },
        )
    }
    Column(
        modifier
            .messageHold(hold)
            .walletSquareSurface(icon = tab.hubIcon, tint = tint, minHeight = 140.dp, onClick = onClick, onLongClick = { hold.lift() })
            .semantics(mergeDescendants = true) {
                customActions = listOf(
                    androidx.compose.ui.semantics.CustomAccessibilityAction(shareTitle) { share(); true },
                )
            },
    ) {
        HubCardContent(name, blurb, tint) { WalletSquareIcon(tab.hubIcon, tint) }
        Spacer(Modifier.weight(1f))
    }
}

/** What a Hub card holds: its circle with the name beside it, the arrow, and the blurb under them. */
@Composable
private fun HubCardContent(title: String, blurb: String, tint: Color, circle: @Composable () -> Unit) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        circle()
        Box(
            Modifier.weight(1f).heightIn(min = 36.dp).padding(start = 10.dp, end = 6.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            KachatFitText(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, minScale = 0.6f)
        }
        Icon(Icons.Filled.NorthEast, contentDescription = null, tint = tint.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
    }
    Spacer(Modifier.height(10.dp))
    Text(
        blurb,
        color = colors.textSecondary,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Kaspa Hub's card for anything else (iOS 5.7 `HubCard`, owner 2026-12-30): Arcade's games, so the two screens stay matched.
 * [icon] is asked for twice: in the circle, and big in the corner (true), each in the colour handed to it.
 */
@Composable
fun HubCard(
    title: String,
    blurb: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable (isCorner: Boolean, color: Color) -> Unit,
) {
    val tint = KaspaTeal
    Box(
        modifier
            .walletSquareSurface(icon = null, tint = tint, minHeight = 140.dp, onClick = onClick, compact = true)
            .semantics(mergeDescendants = true) {},
    ) {
        // the icon again, big and faint in the corner, 18 past its edges
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .offset(x = 18.dp, y = 18.dp)
                .rotate(-12f)
                .clearAndSetSemantics {},
        ) { icon(true, tint.copy(alpha = 0.10f)) }
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            HubCardContent(title, blurb, tint) { WalletSquareIcon(tint) { icon(false, Color.Black) } }
        }
    }
}

/**
 * What a tap on Kaspa Hub does (iOS 63daa3ed `MainTabView.hubTapped`, owner 2026-12-10: Kaspa Hub is its own page again,
 * so it's a tab like the others). Pure.
 */
internal object HubTap {
    enum class Action {
        /** No section is switched on: there's no Kaspa Hub to open. */
        NOTHING,
        /** One section switched on: it opens straight away. */
        OPEN_ONLY,
        /** From another tab: Kaspa Hub, on the section you were in (as you left it, within a minute), else its page. */
        GO_TO_HUB,
        /** On Kaspa Hub in a section: back to the page, as a tab tapped again goes back to its top. */
        BACK_TO_PAGE,
        /** On Kaspa Hub already on its page, or in a section holding a send that can't be left: nothing changes. */
        STAY,
    }

    fun action(
        visibleCount: Int,
        onlyIsOpenOnHub: Boolean,
        onHub: Boolean,
        sectionOpen: Boolean,
        canClose: Boolean,
    ): Action = when {
        visibleCount <= 0 -> Action.NOTHING
        visibleCount == 1 -> if (onlyIsOpenOnHub) Action.STAY else Action.OPEN_ONLY
        !onHub -> Action.GO_TO_HUB
        sectionOpen && canClose -> Action.BACK_TO_PAGE
        else -> Action.STAY
    }
}

/**
 * The pages a Hub section pushed over Kaspa Hub's route (KaPlay's: a game's page, Chess's pages) when the section leaves the
 * screen - Kaspa Hub tapped back to its page, another section picked, a link. iOS keeps them in the section's own
 * NavigationStack while a kept-alive section is hidden (`KaspaHubView.keptAlive`, 63daa3ed `hubTapped`), so Android parks
 * them with their state ([com.kachat.app.ui.HubRouter.parkPages]) and pushes them back when it opens again; any other
 * section's go, as iOS's closes. Pure.
 */
internal object HubPages {
    enum class Leave {
        /** Nothing is pushed over Kaspa Hub. */
        NONE,
        /** Popped with their state saved, kept for the section. */
        PARK,
        /** Popped for good. */
        DROP,
    }

    /** [pageIds]: the destinations over Kaspa Hub's route, lowest first. [inHub]: [section] is still one of Kaspa Hub's. */
    fun leave(section: AppTab?, pageIds: List<Int>, inHub: Boolean): Leave = when {
        pageIds.isEmpty() -> Leave.NONE
        // kept by the lowest page's destination: one met again higher up would split them, so they go (never in KaPlay)
        section != null && section in KEPT_ALIVE && inHub && pageIds.count { it == pageIds.first() } == 1 -> Leave.PARK
        else -> Leave.DROP
    }
}
