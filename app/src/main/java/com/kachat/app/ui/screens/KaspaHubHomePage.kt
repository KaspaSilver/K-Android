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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material.icons.filled.Tune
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.DockLayout
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/**
 * Kaspa Hub's own page (iOS 63daa3ed `KaspaHubHomePage`, owner 2026-12-10): every section switched on, in the order set
 * in Settings > Appearance > Kaspa Hub, each a card in Wallet's square look ([HubSquare]), two across. A tap opens the
 * section ([onOpen]); Kaspa Hub tapped again comes back here. The slider at the top right is Kaspa Hub's settings, in a
 * sheet. Held, Kaspa Hub on the dock still brings up the menu to slide into ([KaspaHubMenu]).
 */
@Composable
fun KaspaHubHomePage(
    onOpen: (AppTab) -> Unit,
    badgeCount: (AppTab) -> Int = { 0 },
) {
    val colors = LocalAppColors.current
    val hubHidden by DockLayout.hidden.collectAsState()
    val sections = rememberOrderedHub().filter { it !in hubHidden }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val dockInset = LocalDockInset.current
    Column(Modifier.fillMaxSize().background(colors.background)) {
        MainPageHeader(
            title = stringResource(R.string.shell_kaspa_hub),
            actions = {
                ToolbarIconButton(
                    Icons.Filled.Tune,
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
                                badge = badgeCount(tab),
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
                KaspaHubSettingsScreen(onBack = close)
            }
        }
    }
}

/**
 * A Hub section's card (iOS 63daa3ed `HubSquare`): Wallet's square ([walletSquareSurface]), the icon in its glowing
 * circle with the name beside it on one line (shrinking to fit: two broke "Usernames"), its badge or a small arrow at the
 * top right, and what the section holds under them ([HubCardLinks.blurbRes]), the icon faint in the corner.
 */
@Composable
fun HubSquare(
    tab: AppTab,
    badge: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val tint = KaspaTeal
    val name = stringResource(tab.labelRes)
    val blurb = HubCardLinks.blurbRes(tab)?.let { stringResource(it) }.orEmpty()
    Column(
        modifier
            .walletSquareSurface(icon = tab.hubIcon, tint = tint, minHeight = 140.dp, onClick = onClick)
            .semantics(mergeDescendants = true) {},
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            WalletSquareIcon(tab.hubIcon, tint)
            Box(
                Modifier.weight(1f).heightIn(min = 36.dp).padding(start = 10.dp, end = 6.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                KachatFitText(name, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, minScale = 0.6f)
            }
            if (badge > 0) {
                Box(
                    Modifier
                        .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                        .background(Color.Red, RoundedCornerShape(50))
                        .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (badge > 99) "99+" else "$badge", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            } else {
                Icon(Icons.Filled.NorthEast, contentDescription = null, tint = tint.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
            }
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
        Spacer(Modifier.weight(1f))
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
        /** The held menu is up: it closes. */
        CLOSE_MENU,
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
        menuUp: Boolean,
        onHub: Boolean,
        sectionOpen: Boolean,
        canClose: Boolean,
    ): Action = when {
        visibleCount <= 0 -> Action.NOTHING
        visibleCount == 1 -> if (onlyIsOpenOnHub) Action.STAY else Action.OPEN_ONLY
        menuUp -> Action.CLOSE_MENU
        !onHub -> Action.GO_TO_HUB
        sectionOpen && canClose -> Action.BACK_TO_PAGE
        else -> Action.STAY
    }
}
