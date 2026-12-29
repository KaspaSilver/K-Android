package com.kachat.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.screens.LocalHubSectionHidden
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The panels' opening: iOS `.spring(response: 0.3, dampingFraction: 0.85)`. */
internal val PanelSpring: AnimationSpec<Float> = spring(dampingRatio = 0.85f, stiffness = 440f)

/** The dim behind an open panel; a tap on it closes it. */
internal const val PANEL_DIM = 0.35f

/**
 * A floating button whose tap raises its choices out of it in a glass panel, as Kaspa Hub's menu rises
 * from the dock (iOS db9dc228 `FloatingActionMenu`, owner 2026-12-02): Posts' and Profile's pencil, the +
 * in Chats and in Portfolio, at the bottom right; Wallet's Transact, a wide pill at the bottom center
 * ([pillTitle], iOS a512e744). Tap it and then a choice, or hold it, slide to a choice and let go (it
 * lights up under the finger). It keeps its own open state, so opening it redraws nothing behind. Lay it
 * over the whole screen: it draws the dimmed backdrop too. Use it for any new floating button with more
 * than one choice.
 */
@Composable
fun FloatingActionMenu(
    /** The button's name for TalkBack. */
    label: String,
    items: List<FloatingActionItem>,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.Add,
    width: Dp = 220.dp,
    /** The dock (or the system bar) the screen runs under. */
    bottomInset: Dp = 0.dp,
    /** Set, the button is a wide pill with this name at the bottom center, its panel rising over it. */
    pillTitle: String? = null,
    /** A warning under the choices. */
    warning: String = "",
    /** The last choice is still being worked on: a spinner, and no taps. */
    isBusy: Boolean = false,
    /** Dimmed, and no taps. */
    isDisabled: Boolean = false,
    /** Changed by the screen to open the panel itself. */
    openRequest: Int = 0,
    /** Run first on a tap that would open it: true when the screen handled the tap another way. */
    interceptTap: () -> Boolean = { false },
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val slack = with(LocalDensity.current) { SlidePanelSlack.toPx() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val isPill = pillTitle != null
    var isOpen by remember { mutableStateOf(false) }
    /** Closed for a choice: quickly, so the screen it opens doesn't slide in over the panel. */
    var closesFast by remember { mutableStateOf(false) }
    var pressed by remember { mutableStateOf(false) }
    /** The panel was closed when the press began sliding. */
    var openedByPress by remember { mutableStateOf(false) }
    val panel = remember { SlidePanelState() }
    val latestItems by rememberUpdatedState(items)
    val latestIntercept by rememberUpdatedState(interceptTap)
    /** Its place among the app's panels: one up at a time (iOS b4ca4a7b, audit 2026-12-05-2 M11). */
    val slot = remember { PanelSlot() }

    fun releaseSlot() {
        slot.isUp = false
        PanelPresence.release(slot)
    }

    /** False when another panel is up and this one couldn't open. */
    fun setOpen(open: Boolean): Boolean {
        if (open && !isOpen) {
            // another panel is up: this one waits its turn
            if (!PanelPresence.claim(slot)) return false
            slot.isUp = true
        }
        closesFast = false
        isOpen = open
        if (!open) releaseSlot()
        return true
    }

    fun pick(item: FloatingActionItem) {
        if (item.isDisabled) return
        haptic(IosHaptic.IMPACT_LIGHT)
        closesFast = true
        isOpen = false
        releaseSlot()
        scope.launch {
            delay(160)
            item.action()
        }
    }

    fun tapped() {
        haptic(IosHaptic.IMPACT_LIGHT)
        if (!isOpen && latestIntercept()) return
        setOpen(!isOpen)
    }

    val progress by animateFloatAsState(
        targetValue = if (isOpen) 1f else 0f,
        animationSpec = if (closesFast) tween(120, easing = CubicBezierEasing(0f, 0f, 0.58f, 1f)) else PanelSpring,
        label = "floatingActionMenu",
    )
    val buttonScale by animateFloatAsState(if (pressed) 0.93f else 1f, tween(120), label = "floatingActionPress")

    BackHandler(enabled = isOpen) { setOpen(false) }
    // a Hub section left behind, or the screen gone, closes it
    val hubHidden = LocalHubSectionHidden.current
    LaunchedEffect(hubHidden) { if (hubHidden) setOpen(false) }
    DisposableEffect(Unit) {
        onDispose {
            isOpen = false
            releaseSlot()
        }
    }
    var handledRequest by remember { mutableIntStateOf(openRequest) }
    LaunchedEffect(openRequest) {
        if (openRequest != handledRequest) {
            handledRequest = openRequest
            setOpen(true)
        }
    }

    val corner = if (isPill) Alignment.BottomCenter else Alignment.BottomEnd
    val trailing = if (isPill) 0.dp else ButtonTrailing
    BoxWithConstraints(modifier.fillMaxSize()) {
        // larger text or a short screen: the rows close up, then scroll, never past the top (iOS 38e3570e, audit 2026-12-28 M15)
        val panelRoom = (maxHeight - WindowInsets.statusBars.asPaddingValues().calculateTopPadding() - bottomInset - PanelBottom - 8.dp).coerceAtLeast(120.dp)
        if (isOpen || progress > 0.01f) {
            // a tap outside closes it
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                    .background(Color.Black.copy(alpha = PANEL_DIM))
                    .then(
                        if (isOpen) Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { setOpen(false) } else Modifier
                    ),
            )
            FloatingActionPanel(
                items = items,
                onPick = { pick(it) },
                width = width,
                state = panel,
                enabled = isOpen,
                warning = warning,
                maxHeight = panelRoom,
                modifier = Modifier
                    .align(corner)
                    .padding(end = trailing, bottom = bottomInset + PanelBottom)
                    .onGloballyPositioned(panel::note)
                    .graphicsLayer {
                        val scale = 0.4f + 0.6f * progress
                        scaleX = scale
                        scaleY = scale
                        alpha = progress.coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(if (isPill) 0.5f else if (rtl) 0f else 1f, 1f)
                    },
            )
        }

        val buttonLabel = if (isOpen) stringResource(R.string.close) else label
        Row(
            modifier = Modifier
                .align(corner)
                .padding(end = trailing, bottom = bottomInset + ButtonBottom)
                .clearAndSetSemantics {
                    contentDescription = buttonLabel
                    role = Role.Button
                    if (isBusy || isDisabled) disabled() else onClick { tapped(); true }
                }
                // Let go quickly and it's a tap; held a moment, or moved, the panel opens under the
                // finger and letting go over a choice picks it.
                .then(if (isBusy || isDisabled) Modifier else Modifier.tapOrSlide(
                    onPressed = { pressed = it },
                    onTap = { tapped() },
                    onBeginSlide = {
                        openedByPress = !isOpen
                        if (isOpen) true
                        else {
                            haptic(IosHaptic.IMPACT_LIGHT)
                            // false too when another panel is up and this one couldn't open
                            if (latestIntercept()) false
                            else setOpen(true)
                        }
                    },
                    onSlide = { if (panel.slide(it, slack)) haptic(IosHaptic.SELECTION) },
                    onRelease = { point, movedAway ->
                        val item = point?.let { panel.rowAt(it, slack) }?.let { latestItems.getOrNull(it) }
                        if (item != null) pick(item)
                        // let go away from every choice, or a slow press on the X: closed. Opened by this
                        // press and let go on the button itself, it stays, to be tapped.
                        else if (!openedByPress || movedAway) setOpen(false)
                    },
                    onEnd = { panel.slide(null, slack) },
                ))
                .graphicsLayer {
                    scaleX = buttonScale
                    scaleY = buttonScale
                    alpha = if (isDisabled) 0.5f else 1f
                }
                .shadow(10.dp, CircleShape, ambientColor = Color.Black.copy(alpha = 0.12f), spotColor = Color.Black.copy(alpha = 0.12f))
                .clip(CircleShape)
                .background(colors.surface.copy(alpha = 0.92f))
                // never a white stroke: it vanished in Light (iOS 1c54aa68, audit 2026-12-10-2 M10)
                .border(0.8.dp, com.kachat.app.ui.theme.KPalette.hairline, CircleShape)
                .then(
                    if (isPill) Modifier.defaultMinSize(minWidth = 200.dp).height(ButtonSize).padding(horizontal = 24.dp)
                    else Modifier.size(ButtonSize)
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
        ) {
            if (isBusy) {
                CircularProgressIndicator(Modifier.size(22.dp), color = colors.accent, strokeWidth = 2.dp)
            } else {
                Icon(
                    if (isOpen) Icons.Default.Close else icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(if (isPill) 21.dp else 24.dp),
                )
            }
            if (pillTitle != null) {
                Text(
                    if (isOpen) stringResource(R.string.close) else pillTitle,
                    color = colors.accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
    }
}

private val ButtonSize = 56.dp
private val ButtonTrailing = 20.dp
private val ButtonBottom = 16.dp
private val PanelBottom = 84.dp
