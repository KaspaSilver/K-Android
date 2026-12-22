package com.kachat.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Numbers
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.kachat.app.R
import com.kachat.app.ui.screens.barGlass
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics

/** How a [PanelMenuDots] looks: a card's dots, the options in a page's bar, or a card's red trash. */
enum class PanelDotsLook { CARD, BAR, TRASH }

/**
 * A card's dots in a list (iOS e36493c5 `PanelMenuDots`, owner 2026-12-03; a half sheet before): tap them,
 * or hold them and slide to a choice. The list still scrolls from them, and the card under them isn't
 * tapped. The screen draws the panel with [PanelMenuOverlay]. With a [question] (Remove?) a hold is only
 * a slow tap: the answer is always a tap of its own.
 */
@Composable
fun PanelMenuDots(
    menu: PanelMenu,
    modifier: Modifier = Modifier,
    look: PanelDotsLook = PanelDotsLook.CARD,
    question: PanelMenu.Question? = null,
    enabled: Boolean = true,
    items: () -> List<FloatingActionItem>,
) {
    val colors = LocalAppColors.current
    val label = stringResource(
        when (look) {
            PanelDotsLook.CARD -> R.string.kpui_more
            PanelDotsLook.BAR -> R.string.address_actions
            PanelDotsLook.TRASH -> R.string.remove
        }
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(44.dp)
            .then(if (look == PanelDotsLook.BAR) Modifier.barGlass().clip(CircleShape) else Modifier)
            .then(
                if (enabled) Modifier.panelMenuPress(
                    menu, PanelMenu.Placement.CARD, label, question = question,
                    inList = look != PanelDotsLook.BAR, items = items,
                ) else Modifier
            ),
    ) {
        Icon(
            when (look) {
                PanelDotsLook.CARD -> Icons.Default.MoreVert
                PanelDotsLook.BAR -> Icons.Default.MoreHoriz
                PanelDotsLook.TRASH -> Icons.Default.Delete
            },
            contentDescription = if (enabled) null else label,
            tint = when {
                !enabled || look == PanelDotsLook.CARD -> colors.textSecondary
                look == PanelDotsLook.BAR -> colors.accent
                else -> colors.danger
            },
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The options at the top right of every address page (iOS e36493c5 `AddressOptionsButton`): the chatting
 * address's, each spending, Cold Storage and kUSDT one's. The page draws the panel with [PanelMenuOverlay].
 */
@Composable
fun AddressOptionsButton(
    menu: PanelMenu,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    items: () -> List<FloatingActionItem>,
) = PanelMenuDots(menu, modifier, PanelDotsLook.BAR, enabled = enabled, items = items)

/** What an address page's options offer (iOS e36493c5 `AddressOptions`). */
object AddressOptions {
    /** Left out where the app doesn't hold the key (Cold Storage). */
    fun privateKey(context: android.content.Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.view_private_key), Icons.Default.Key,
        hint = context.getString(R.string.the_key_that_spends_this_address_never), showsHint = true, action = action,
    )

    fun publicKey(context: android.content.Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.view_public_key), Icons.Default.Numbers,
        hint = context.getString(R.string.the_public_half_of_this_address_for), showsHint = true, action = action,
    )

    fun explorer(context: android.content.Context, action: () -> Unit) = FloatingActionItem(
        context.getString(R.string.view_in_explorer), Icons.Default.Public,
        hint = context.getString(R.string.opens_this_address_on_your_chosen_block), showsHint = true, action = action,
    )
}

/**
 * An alert in the app's panel, in the middle of the screen (iOS e36493c5 `panelQuestion`, owner
 * 2026-12-03): for a question or a notice no button on screen asks for. A tap outside and Back are the
 * last choice, unless [tapOutsideCloses] is false: then only a choice closes it (the starter tips, iOS 70a67c46,
 * owner 2026-12-22; Back, Android's own way out, does nothing either, as iOS has none). [question] null: none.
 * [onDone] runs before the choice's own action, and takes it away.
 */
@Composable
fun PanelQuestion(
    question: PanelMenu.Question?,
    choices: List<FloatingActionItem>,
    onDone: () -> Unit,
    /** A notice, or KaPost's own panel: shown whatever else is up. A question asked while another panel
     *  is up is refused, and [onDone] puts it away (iOS b4ca4a7b `waitsItsTurn`, audit 2026-12-05-2 M11). */
    alwaysShows: Boolean = false,
    /** A tap on the dimmed screen (or Back) picks the last choice; false, it does nothing (iOS 70a67c46). */
    tapOutsideCloses: Boolean = true,
) {
    if (question == null) return
    val haptic = rememberHaptics()
    val slot = remember { PanelSlot() }
    DisposableEffect(slot) {
        onDispose {
            slot.isUp = false
            PanelPresence.release(slot)
        }
    }
    // Kept composed in a hidden Kaspa Hub section: it lets go of its place, or it held every other panel off; a question
    // goes, a notice waits for the section to show again (iOS 7d3fc478, audit 2026-12-08-3 M7)
    if (com.kachat.app.ui.screens.LocalHubSectionHidden.current) {
        LaunchedEffect(question) {
            slot.isUp = false
            PanelPresence.release(slot)
            if (!alwaysShows) onDone()
        }
        return
    }
    // claimed once for each question it asks
    val shown = remember(question) {
        val claimed = PanelPresence.claim(slot)
        if (claimed) slot.isUp = true
        claimed || alwaysShows
    }
    if (!shown) {
        // another panel is up (a bar button beside it): this one is refused, put away
        LaunchedEffect(question) { onDone() }
        return
    }
    var picked by remember(question) { mutableStateOf(false) }
    fun pick(item: FloatingActionItem) {
        if (picked || item.isDisabled) return
        picked = true
        haptic(IosHaptic.IMPACT_LIGHT)
        // a question the choice asks next may come up
        slot.isUp = false
        PanelPresence.release(slot)
        onDone()
        item.action()
    }
    fun outside() {
        // the backdrop still takes the tap
        if (!tapOutsideCloses) return
        choices.lastOrNull()?.let { pick(it) } ?: onDone()
    }
    Dialog(
        onDismissRequest = { outside() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        // its own dim below
        (LocalView.current.parent as? DialogWindowProvider)?.window?.setDimAmount(0f)
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val progress by animateFloatAsState(if (shown) 1f else 0f, PanelSpring, label = "panelQuestion")
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.45f * progress.coerceIn(0f, 1f)))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { outside() },
            contentAlignment = Alignment.Center,
        ) {
            FloatingActionPanel(
                items = choices,
                onPick = { pick(it) },
                width = minOf(320.dp, maxWidth - 40.dp),
                maxHeight = maxHeight - 120.dp,
                question = question,
                modifier = Modifier
                    .graphicsLayer {
                        val scale = 0.85f + 0.15f * progress
                        scaleX = scale
                        scaleY = scale
                        alpha = progress.coerceIn(0f, 1f)
                    }
                    // a tap between the rows isn't one outside
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            )
        }
    }
}

/** Something went wrong: what, and OK (iOS e36493c5 `panelNotice`). [message] null: nothing did. */
@Composable
fun PanelNotice(title: String, message: String?, onDone: () -> Unit) {
    // shown even with another panel up: it isn't asked for by a tap (iOS b4ca4a7b)
    PanelQuestion(
        message?.let { PanelMenu.Question(title, it) },
        listOf(FloatingActionItem(stringResource(R.string.ok), Icons.Default.Check)),
        onDone,
        alwaysShows = true,
    )
}
