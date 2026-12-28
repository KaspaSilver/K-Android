package com.kachat.app.ui.components

import android.graphics.Picture
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.Haptics
import com.kachat.app.util.IosHaptic
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.ceil

/** The scale a bubble sinks to under the finger. */
private const val SUNK = 0.95f

private val HoldPanelWidth = 236.dp
private val HoldPanelGap = 10.dp

/** Room around a bubble in its picture, for what hangs over its edge (the reactions' pill). */
private val PictureMargin = 16.dp

/**
 * Where a held message and its menu go (iOS 345a03c3 `MessageHoldOverlay`). The menu is always under the
 * bubble, which moves up for it when there's no room, and shrinks when it's too tall for both. All in the
 * overlay's pixels. Pure, for tests.
 */
internal object MessageHoldLayout {
    data class Place(
        val scale: Float,
        val left: Float,
        val top: Float,
        val panelLeft: Float,
        val panelTop: Float,
        /** It grows from its own side of the chat: the right one. */
        val fromRight: Boolean,
    )

    fun place(
        bubble: Rect,
        areaWidth: Float,
        /** The first free pixel at the top, and the last one at the bottom (above the keyboard). */
        top: Float,
        bottom: Float,
        panelWidth: Float,
        panelHeight: Float,
        gap: Float,
        edge: Float,
        smallest: Float,
    ): Place {
        val room = maxOf(smallest, bottom - top - gap - panelHeight)
        val scale = minOf(1.04f, room / bubble.height)
        val width = bubble.width * scale
        val height = bubble.height * scale
        val fromRight = bubble.center.x > areaWidth / 2f
        val y = maxOf(top, minOf(bubble.center.y - height / 2f, bottom - panelHeight - gap - height))
        return Place(
            scale = scale,
            left = if (fromRight) bubble.right - width else bubble.left,
            top = y,
            panelLeft = (if (fromRight) bubble.right - panelWidth else bubble.left)
                .coerceIn(edge, maxOf(edge, areaWidth - panelWidth - edge)),
            panelTop = y + height + gap,
            fromRight = fromRight,
        )
    }
}

/**
 * A message held down (iOS 345a03c3 `MessageHold`, owner 2026-12-03: "more dynamic feel"; a half sheet of
 * tiles before). The bubble sinks under the finger, then lifts over the dimmed chat with its menu, the
 * action button's panel, growing out of it. Keep the finger down and slide to a choice, or let go and tap
 * one.
 *
 * One for every kind of bubble, in private chats, groups, public chats and posts' link cards:
 * [rememberMessageHold] beside the bubble, [messageHold] on it (first in its modifiers), and the bubble's
 * own long press calls [lift]. What lifts is a picture of it, drawn over the whole window, so no screen
 * holds an overlay for it.
 */
@Stable
class MessageHold internal constructor(
    private val view: View,
    private val parent: CompositionContext,
    private val scope: CoroutineScope,
    private val density: Density,
    private val cornerRadius: () -> Dp,
    private val menu: () -> List<FloatingActionItem>,
) {
    internal class Held(
        /** The bubble as it was; null when it couldn't be drawn, and the bubble itself stays. */
        val picture: Picture?,
        val cornerRadius: Dp,
        val items: List<FloatingActionItem>,
        /** The part of it on screen, in the window, and where that begins in the bubble. */
        val frame: Rect,
        val crop: Offset,
        val isCropped: Boolean,
        /** The first and last free pixel, in the window: under the status bar, above the keyboard. */
        val top: Float,
        val bottom: Float,
    )

    /** The bubble is hidden: its copy is up. */
    internal var isLifted by mutableStateOf(false)
        private set
    internal var isOpen by mutableStateOf(false)
        private set
    /** How far the bubble moved while its copy was up. */
    internal var shift by mutableStateOf(Offset.Zero)
        private set
    internal val panel = SlidePanelState()
    internal val sink = Animatable(1f)
    private var sinkJob: Job? = null

    internal var coordinates: LayoutCoordinates? = null
    /** Reply mode's copy of the message ([ReplyMode]): not held, not flown. */
    internal var onlyShows = false
    private var overlay: ComposeView? = null
    private var held: Held? = null
    /** From the hold until it's back in its place. */
    private var isHolding = false
    private var start: Offset? = null
    private var finger: Offset? = null
    /** The finger went somewhere: the menu may have opened right under it. */
    private var moved = false

    /** Asks for the next drawing of the bubble to be kept. */
    private var pictureAsked by mutableIntStateOf(0)
    private var pictureTaken = 0
    private var picture: Picture? = null

    /** The bubble's hold: [items], or its own menu. A link in its text has its own. */
    fun lift(items: List<FloatingActionItem> = menu()) {
        if (current != null || items.isEmpty()) return
        val at = coordinates?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 } ?: return
        current = this
        isHolding = true
        moved = false
        start = finger
        Haptics.perform(view, IosHaptic.IMPACT_MEDIUM)
        pictureAsked++
        scope.launch {
            // drawn once more, into its picture
            for (attempt in 1..4) {
                withFrameNanos { }
                if (pictureTaken == pictureAsked) break
            }
            if (current === this@MessageHold && overlay == null) show(items, at)
        }
    }

    private fun show(items: List<FloatingActionItem>, at: LayoutCoordinates) {
        val root = view.rootView.findViewById<View>(android.R.id.content) as? ViewGroup
        if (root == null || !at.isAttached || !view.isAttachedToWindow) return remove()
        val whole = whole(at)
        val seen = at.boundsInWindow()
        val visible = if (seen.width < 1f || seen.height < with(density) { 24.dp.toPx() }) whole else seen
        val insets = ViewCompat.getRootWindowInsets(view)
        val bars = insets?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val keyboard = insets?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        val edge = with(density) { 8.dp.toPx() }
        val shown = Held(
            picture = picture,
            cornerRadius = cornerRadius(),
            items = items,
            frame = visible,
            crop = visible.topLeft - whole.topLeft,
            isCropped = visible.height < whole.height - 1f || visible.width < whole.width - 1f,
            top = (bars?.top ?: 0) + edge,
            bottom = view.rootView.height - maxOf(bars?.bottom ?: 0, keyboard, with(density) { 12.dp.roundToPx() }) - edge,
        )
        held = shown
        shift = Offset.Zero
        panel.highlighted = null
        panel.panel = Rect.Zero
        panel.rows.clear()
        overlay = ComposeView(view.context).apply {
            setViewTreeLifecycleOwner(view.findViewTreeLifecycleOwner())
            setViewTreeSavedStateRegistryOwner(view.findViewTreeSavedStateRegistryOwner())
            setParentCompositionContext(this@MessageHold.parent)
            setContent { MessageHoldOverlay(this@MessageHold, shown) }
            root.addView(this, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        hideFromTalkBack(root)
    }

    /** The copy is on screen and the menu measured: they grow from there. */
    internal fun opened() {
        if (overlay == null || isOpen) return
        isLifted = held?.picture != null
        isOpen = true
    }

    // MARK: The finger still down

    private fun slide(point: Offset) {
        val from = start ?: return
        if (!isOpen) return
        if (!moved) {
            if ((point - from).getDistance() <= with(density) { 16.dp.toPx() }) return
            moved = true
        }
        if (panel.slide(point, slack)) Haptics.perform(view, IosHaptic.SELECTION)
    }

    /** Let go on a choice: picked. Let go where it was held: the menu stays, to be tapped. */
    private fun release(point: Offset) {
        val from = start ?: return
        val picked = if (moved && isOpen) panel.rowAt(point, slack)?.let { held?.items?.getOrNull(it) } else null
        fingerLeft()
        if (picked != null) pick(picked)
        else if (isOpen && (point - from).getDistance() > with(density) { 40.dp.toPx() }) close()
    }

    private fun fingerLeft() {
        start = null
        panel.highlighted = null
    }

    private val slack: Float get() = with(density) { SlidePanelSlack.toPx() }

    /** Follows the finger, before the bubble's own taps and the list's scroll see any of it. Until the hold
     *  has begun it takes nothing: taps, double taps, links and scrolling are as always. */
    internal suspend fun PointerInputScope.follow() = awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        fun inWindow(position: Offset) = coordinates?.takeIf { it.isAttached }?.localToWindow(position) ?: position
        finger = inWindow(down.position)
        // a beat after the touch, so a flick or a tap never shows it
        press(true)
        var pressing = true
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                val point = inWindow(change.position)
                finger = point
                if (isHolding) {
                    val taken = change.isConsumed
                    event.changes.forEach { it.consume() }
                    if (!change.pressed) {
                        if (!taken) release(point)
                        break
                    }
                    slide(point)
                } else {
                    if (!change.pressed) break
                    if (pressing && (event.changes.size > 1 ||
                            (change.position - down.position).getDistance() > viewConfiguration.touchSlop)
                    ) {
                        pressing = false
                        press(false)
                    }
                }
            }
        } finally {
            // a call or the like: the menu stays, nothing picked
            finger = null
            fingerLeft()
            press(false)
        }
    }

    private fun press(down: Boolean) {
        sinkJob?.cancel()
        sinkJob = scope.launch {
            if (down) {
                delay(120)
                sink.animateTo(SUNK, tween(280))
            } else if (sink.value != 1f) {
                sink.animateTo(1f, tween(180))
            }
        }
    }

    // MARK: Picking and closing

    internal fun pick(choice: FloatingActionItem) {
        if (!isOpen) return
        Haptics.perform(view, IosHaptic.IMPACT_LIGHT)
        close()
        // once it's back in its place: a choice may open a sheet of its own
        main.postDelayed({ choice.action() }, 260)
    }

    internal fun close() {
        val closing = overlay ?: return
        if (!isOpen) return
        fingerLeft()
        // the chat may have moved under it
        val now = coordinates?.takeIf { it.isAttached }?.let { whole(it) }
        held?.let { if (now != null) shift = now.topLeft + it.crop - it.frame.topLeft }
        isOpen = false
        main.postDelayed({ if (overlay === closing) remove() }, 220)
    }

    /** The message's row is gone (the chat closed, another tab opened): nothing to go back to. */
    internal fun sourceLeft() {
        if (current === this) remove()
    }

    private fun remove() {
        fingerLeft()
        isLifted = false
        isOpen = false
        isHolding = false
        held = null
        picture = null
        if (current === this) current = null
        val gone = overlay ?: return
        overlay = null
        talkBackHidden.forEach { (sibling, before) -> sibling.importantForAccessibility = before }
        talkBackHidden = emptyList()
        gone.disposeComposition()
        gone.visibility = View.GONE
        // not while the view tree is being laid out
        main.post { (gone.parent as? ViewGroup)?.removeView(gone) }
    }

    private var talkBackHidden: List<Pair<View, Int>> = emptyList()

    /** TalkBack stays in the menu while it's up (iOS `accessibilityViewIsModal`). */
    private fun hideFromTalkBack(root: ViewGroup) {
        talkBackHidden = (0 until root.childCount).map { root.getChildAt(it) }
            .filter { it !== overlay }
            .map { it to it.importantForAccessibility }
        talkBackHidden.forEach { (sibling, _) ->
            sibling.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    private fun whole(at: LayoutCoordinates): Rect = Rect(
        at.positionInWindow(),
        Size(at.size.width.toFloat(), at.size.height.toFloat()),
    )

    /** Draws the bubble, and keeps a picture of it when a hold has asked for one. */
    internal fun ContentDrawScope.drawBubble() {
        drawContent()
        val asked = pictureAsked
        if (asked == pictureTaken || !isHolding) return
        pictureTaken = asked
        val margin = PictureMargin.toPx()
        val bubble = size
        val content = this@drawBubble
        picture = runCatching {
            val taken = Picture()
            val canvas = Canvas(
                taken.beginRecording(ceil(bubble.width + 2 * margin).toInt(), ceil(bubble.height + 2 * margin).toInt())
            )
            canvas.translate(margin, margin)
            content.draw(content, content.layoutDirection, canvas, bubble) { content.drawContent() }
            taken.endRecording()
            taken
        }.getOrNull()
    }

    private companion object {
        /** The one message held: one at a time. */
        var current: MessageHold? = null
        val main = Handler(Looper.getMainLooper())
    }
}

/** A bubble's hold. [menu] is asked for when it's held, so it sees the message as it is then;
 *  [cornerRadius] is the bubble's own. */
@Composable
fun rememberMessageHold(cornerRadius: Dp = 16.dp, menu: () -> List<FloatingActionItem>): MessageHold {
    val view = LocalView.current
    val parent = rememberCompositionContext()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestMenu by rememberUpdatedState(menu)
    val latestCorner by rememberUpdatedState(cornerRadius)
    val hold = remember(view, parent, scope, density) {
        MessageHold(view, parent, scope, density, cornerRadius = { latestCorner }, menu = { latestMenu() })
    }
    DisposableEffect(hold) { onDispose { hold.sourceLeft() } }
    // reply mode's copy of the message only shows (iOS 0cfb9cd4)
    hold.onlyShows = LocalIsReplyCopy.current
    // its row slides by it (iOS 0cfb9cd4 `ReplySlidePan`)
    val slideRow = LocalReplySlideRow.current
    DisposableEffect(hold, slideRow) {
        slideRow?.holds?.add(hold)
        onDispose { slideRow?.holds?.remove(hold) }
    }
    return hold
}

/** Makes this the bubble that [hold] lifts. Before the bubble's own clip, background and gestures. */
fun Modifier.messageHold(hold: MessageHold): Modifier = if (hold.onlyShows) this else heldBubble(hold)

private fun Modifier.heldBubble(hold: MessageHold): Modifier = this
    // your own flies in from the text field when it's sent (iOS 7e0a520b)
    .flies()
    .onGloballyPositioned { hold.coordinates = it }
    .pointerInput(hold) { with(hold) { follow() } }
    .graphicsLayer {
        val scale = hold.sink.value
        scaleX = scale
        scaleY = scale
        // its copy is up over the chat
        alpha = if (hold.isLifted) 0f else 1f
    }
    .drawWithContent { with(hold) { drawBubble() } }

/** The bubble's copy and its menu, over the whole window. A tap outside closes it. */
@Composable
private fun MessageHoldOverlay(hold: MessageHold, held: MessageHold.Held) {
    val density = LocalDensity.current
    val background = LocalAppColors.current.background
    BackHandler(enabled = hold.isOpen) { hold.close() }
    val progress by animateFloatAsState(
        targetValue = if (hold.isOpen) 1f else 0f,
        // iOS: a spring of 0.34 with 0.72 damping; back in 0.2
        animationSpec = if (hold.isOpen) spring(dampingRatio = 0.72f, stiffness = 341f) else tween(200),
        label = "messageHold",
    )
    var origin by remember { mutableStateOf(Offset.Zero) }
    var panelSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(Unit) {
        // a frame later, so the copy is there to grow from
        withFrameNanos { }
        withFrameNanos { }
        hold.opened()
    }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        // turned, or the window resized: its place is no longer there
        val area = IntSize(constraints.maxWidth, constraints.maxHeight)
        val firstArea = remember { area }
        LaunchedEffect(area) { if (area != firstArea) hold.close() }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.5f))
                .then(
                    if (hold.isOpen) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { hold.close() } else Modifier
                ),
        )
        with(density) {
            val bubble = held.frame.translate(-origin)
            val top = held.top - origin.y
            val bottom = minOf(held.bottom - origin.y, area.height.toFloat())
            val gap = HoldPanelGap.toPx()
            val place = MessageHoldLayout.place(
                bubble = bubble,
                areaWidth = area.width.toFloat(),
                top = top,
                bottom = bottom,
                panelWidth = HoldPanelWidth.toPx(),
                panelHeight = panelSize.height.toFloat(),
                gap = gap,
                edge = 16.dp.toPx(),
                smallest = 40.dp.toPx(),
            )
            val picture = held.picture
            if (picture != null) {
                val rest = bubble.translate(hold.shift)
                Box(
                    Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .absoluteOffset(rest.left.toDp(), rest.top.toDp())
                        .size(bubble.width.toDp(), bubble.height.toDp())
                        .graphicsLayer {
                            val from = if (hold.isOpen) SUNK else 1f
                            val scale = from + (place.scale - from) * progress
                            scaleX = scale
                            scaleY = scale
                            translationX = (place.left + bubble.width * place.scale / 2f - rest.center.x) * progress
                            translationY = (place.top + bubble.height * place.scale / 2f - rest.center.y) * progress
                            shadowElevation = 14.dp.toPx() * progress.coerceIn(0f, 1f)
                            shape = RoundedCornerShape(held.cornerRadius)
                        }
                        .drawBehind {
                            val corner = CornerRadius(minOf(held.cornerRadius.toPx(), size.minDimension / 2f))
                            // the chat behind a see-through one
                            drawRoundRect(background, cornerRadius = corner)
                            val margin = PictureMargin.toPx()
                            fun drawPicture() = drawIntoCanvas { canvas ->
                                canvas.save()
                                canvas.translate(-held.crop.x - margin, -held.crop.y - margin)
                                canvas.nativeCanvas.drawPicture(picture)
                                canvas.restore()
                            }
                            if (held.isCropped) {
                                val outline = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner)) }
                                clipPath(outline) { drawPicture() }
                            } else {
                                drawPicture()
                            }
                        },
                )
            }
            FloatingActionPanel(
                items = held.items,
                onPick = { hold.pick(it) },
                width = HoldPanelWidth,
                state = hold.panel,
                enabled = hold.isOpen,
                maxHeight = maxOf(120.dp, (bottom - top - gap).toDp() - 60.dp),
                modifier = Modifier
                    .align(AbsoluteAlignment.TopLeft)
                    .absoluteOffset(place.panelLeft.toDp(), place.panelTop.toDp())
                    .onGloballyPositioned(hold.panel::note)
                    .onSizeChanged { panelSize = it }
                    .graphicsLayer {
                        val scale = 0.3f + 0.7f * progress
                        scaleX = scale
                        scaleY = scale
                        // not before it's measured: the bubble's place depends on it
                        alpha = if (panelSize == IntSize.Zero) 0f else progress.coerceIn(0f, 1f)
                        // out of the bubble, wherever that is
                        translationY = (bubble.bottom - place.panelTop) * (1f - progress)
                        transformOrigin = TransformOrigin(if (place.fromRight) 1f else 0f, 0f)
                    },
            )
        }
    }
}
