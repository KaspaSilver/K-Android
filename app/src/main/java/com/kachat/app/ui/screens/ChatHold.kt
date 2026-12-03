package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.FloatingActionPanel
import com.kachat.app.ui.components.PANEL_DIM
import com.kachat.app.ui.components.SlidePanelSlack
import com.kachat.app.ui.components.SlidePanelState
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a pin or a row is held before it lifts (iOS `minimumPressDuration`). */
private const val HOLD_MS = 350L

/** Let go this far from where it was held and the menu closes; nearer, it stays, to be tapped. */
private val HoldMoved = 40.dp

/** The menu's width over the Chats list. */
private val HoldMenuWidth = 220.dp

/**
 * The pin or row held down, lifted over the dimmed list with its menu (iOS a512e744 `ChatHold`, owner
 * 2026-12-02: like an app on the Home Screen; a half sheet before). Only its overlay ([ChatHoldOverlay])
 * and the held thing itself follow it.
 */
@Stable
internal class ChatHold(private val scope: CoroutineScope) {
    class Held(
        val id: String,
        /** A row of the list; else a pin's circle. */
        val isRow: Boolean,
        val menu: List<FloatingActionItem>,
        /** Its place on screen, in the window. */
        val frame: Rect,
        /** Where the finger is, in the window. */
        val point: Offset,
        /** What's lifted: the circle, or the row's content. */
        val art: @Composable () -> Unit,
    )

    var held by mutableStateOf<Held?>(null)
        private set
    var isOpen by mutableStateOf(false)
        internal set
    internal val panel = SlidePanelState()
    private var closing: Job? = null

    /** From the hold until everything is back in place: the end of a hold is not a tap. */
    val isHolding: Boolean get() = held != null

    fun lift(new: Held) {
        closing?.cancel()
        panel.highlighted = null
        panel.panel = Rect.Zero
        panel.rows.clear()
        isOpen = false
        held = new
    }

    /** Let go on a choice: picked. Let go where it was held: the menu stays, to be tapped. */
    fun release(point: Offset, slack: Float, moved: Float) {
        val held = held ?: return
        val picked = panel.rowAt(point, slack)?.let { held.menu.getOrNull(it) }
        panel.highlighted = null
        if (picked != null) pick(picked)
        else if ((point - held.point).getDistance() > moved) close()
    }

    fun pick(choice: FloatingActionItem) {
        close()
        // once it's back in the list: pinning or unpinning moves it
        scope.launch {
            delay(240)
            choice.action()
        }
    }

    fun close() {
        if (held == null) return
        panel.highlighted = null
        isOpen = false
        closing?.cancel()
        closing = scope.launch {
            delay(210)
            held = null
        }
    }
}

@Composable
internal fun rememberChatHold(): ChatHold {
    val scope = rememberCoroutineScope()
    return remember(scope) { ChatHold(scope) }
}

/**
 * A pin's circle or a row's content that lifts when it's held, with the list scrolling, the row swiping
 * and a tap opening as always until the hold has begun (iOS a512e744 `HoldableCircle`, `RowHoldProbe`).
 * Keep the finger down and slide to a choice, or let go and tap one. [menu] is asked for only when held;
 * none, and nothing lifts.
 */
@Composable
internal fun HoldToLift(
    id: String,
    hold: ChatHold,
    enabled: Boolean,
    isRow: Boolean,
    menu: () -> List<FloatingActionItem>,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val haptic = rememberHaptics()
    val latestMenu by rememberUpdatedState(menu)
    val latestContent by rememberUpdatedState(content)
    val density = LocalDensity.current
    val slack = with(density) { SlidePanelSlack.toPx() }
    val moved = with(density) { HoldMoved.toPx() }
    val frame = remember { arrayOf(Rect.Zero) }
    Box(
        modifier
            .onGloballyPositioned {
                val at = it.positionInWindow()
                frame[0] = Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height)
            }
            .pointerInput(id, enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (hold.isHolding) return@awaitEachGesture
                    // still down, where it was, and nobody scrolling or swiping with it: a hold
                    val gaveUp = withTimeoutOrNull(HOLD_MS) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Final)
                            val change = event.changes.firstOrNull { it.id == down.id }
                            // the row's own tap consumes the press itself; a move consumed is a scroll or a swipe
                            val taken = change != null && change.isConsumed && change.previousPressed
                            if (change == null || !change.pressed || taken || event.changes.size > 1 ||
                                (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            ) break
                        }
                        true
                    }
                    if (gaveUp != null) return@awaitEachGesture
                    val choices = latestMenu()
                    if (choices.isEmpty() || hold.isHolding) return@awaitEachGesture
                    haptic(IosHaptic.IMPACT_MEDIUM)
                    val origin = frame[0]
                    hold.lift(
                        ChatHold.Held(
                            id = id,
                            isRow = isRow,
                            menu = choices,
                            frame = origin,
                            point = origin.topLeft + down.position,
                            art = { latestContent() },
                        )
                    )
                    var released = false
                    try {
                        while (true) {
                            // before the row's own tap and the list's scroll see any of it
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            val taken = change.isConsumed
                            event.changes.forEach { it.consume() }
                            val point = origin.topLeft + change.position
                            if (!change.pressed) {
                                if (!taken) {
                                    released = true
                                    hold.release(point, slack, moved)
                                }
                                break
                            }
                            if (hold.isOpen && hold.panel.slide(point, slack)) haptic(IosHaptic.SELECTION)
                        }
                    } finally {
                        // a call or the like: the menu stays, nothing picked
                        if (!released) hold.panel.highlighted = null
                    }
                }
            }
            // its copy is up over the list
            .graphicsLayer { alpha = if (hold.held?.id == id) 0f else 1f },
    ) { content() }
}

/**
 * Over the Chats list: the held pin or row, larger, with its menu (the action button's panel) growing
 * out of it, below it or above when there's no room (iOS a512e744 `ChatHoldOverlay`). A tap outside
 * closes it.
 */
@Composable
internal fun ChatHoldOverlay(hold: ChatHold, modifier: Modifier = Modifier) {
    val held = hold.held
    DisposableEffect(hold) { onDispose { hold.close() } }
    BackHandler(enabled = held != null) { hold.close() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        if (held == null) return@BoxWithConstraints
        val colors = LocalAppColors.current
        val density = LocalDensity.current
        // a frame later, so the copy is there to grow from
        LaunchedEffect(held) { hold.isOpen = true }
        val progress by animateFloatAsState(
            targetValue = if (hold.isOpen) 1f else 0f,
            animationSpec = if (hold.isOpen) spring(dampingRatio = 0.68f, stiffness = 385f) else tween(200),
            label = "chatHold",
        )
        val shown = progress.coerceIn(0f, 1f)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = PANEL_DIM))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { hold.close() },
        )
        with(density) {
            val left = held.frame.left - origin.x
            val top = held.frame.top - origin.y
            val width = held.frame.width
            val height = held.frame.height
            Box(
                Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(left.toDp(), top.toDp())
                    .width(width.toDp())
                    .height(height.toDp())
                    .graphicsLayer {
                        val scale = if (held.isRow) 0.97f + 0.05f * progress else 0.92f + 0.23f * progress
                        scaleX = scale
                        scaleY = scale
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (held.isRow) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp)
                            .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                            .clip(RoundedCornerShape(20.dp))
                            .background(colors.surface),
                    )
                }
                held.art()
                // takes the copy's taps: it's a picture
                Box(Modifier.fillMaxSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { hold.close() })
            }

            var panelSize by remember(held) { mutableStateOf(IntSize.Zero) }
            val menuWidth = HoldMenuWidth.toPx()
            val edge = 16.dp.toPx()
            val gap = (if (held.isRow) 14.dp else 6.dp).toPx()
            // a row is wide: its menu comes out under the finger
            val from = if (held.isRow) held.point.x - origin.x else left + width / 2
            val screenWidth = constraints.maxWidth.toFloat()
            val below = top + height + gap
            // the dock covers the list's end
            val room = constraints.maxHeight - LocalDockInset.current.toPx() - 8.dp.toPx()
            val fitsBelow = below + panelSize.height <= room
            val x = (from - menuWidth / 2).coerceIn(edge, maxOf(edge, screenWidth - menuWidth - edge))
            val y = if (fitsBelow) below else maxOf(8.dp.toPx(), top - gap - panelSize.height)
            FloatingActionPanel(
                items = held.menu,
                onPick = { hold.pick(it) },
                width = HoldMenuWidth,
                state = hold.panel,
                enabled = hold.isOpen,
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(x.toDp(), y.toDp())
                    .onGloballyPositioned(hold.panel::note)
                    .onSizeChanged { panelSize = it }
                    .graphicsLayer {
                        val scale = 0.3f + 0.7f * progress
                        scaleX = scale
                        scaleY = scale
                        // not before it's measured: it would show below first, then jump above
                        alpha = if (panelSize == IntSize.Zero) 0f else shown
                        transformOrigin = TransformOrigin(((from - x) / menuWidth).coerceIn(0f, 1f), if (fitsBelow) 0f else 1f)
                    },
            )
        }
    }
}
