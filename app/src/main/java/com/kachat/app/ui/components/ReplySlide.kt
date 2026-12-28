package com.kachat.app.ui.components

import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.kachat.app.R
import com.kachat.app.ui.screens.BackPassesKeyboard
import com.kachat.app.ui.screens.QuickReactionBarState
import com.kachat.app.ui.screens.ToolbarGlassGroup
import com.kachat.app.ui.screens.ToolbarIconButton
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.ChatTimeFormat
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Date
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/*
 * Replying as in iMessage (iOS 0cfb9cd4 `ReplySlide.swift`, owner 2026-12-25), one piece for private chats, groups and
 * public chats:
 * - [ReplySlideRow] around a row: its bubble slid to the right starts a reply to it. Up and down is still the list's, and
 *   the screen's edge is still the system's back.
 * - [ReplyMode] over the list, with [replyModeBackdrop] on it: while a reply is being written the chat blurs and dims, and
 *   the message waits, sharp, right above the composer. The X ([ReplyCloseButton]), a tap on the blurred chat or Back ends it.
 */

/** This bubble is reply mode's copy of the message: it isn't held, slid or flown. */
internal val LocalIsReplyCopy = staticCompositionLocalOf { false }

/** The row a bubble is in, for the slide to know where its bubbles are. */
internal val LocalReplySlideRow = staticCompositionLocalOf<ReplySlideRowState?> { null }

// MARK: - What the slide decides

/** The slide's decisions, in dp. Pure, for tests. */
internal object ReplySlideMath {
    /** Past this, letting go replies. */
    const val COMMIT = 54f
    /** A quick flick counts from a little less. */
    const val FLICK = 30f
    /** What "quick" is, dp a second. */
    const val FLICK_SPEED = 400f
    /** The edge the back gesture starts from. */
    const val EDGE = 24f

    enum class Step { WAIT, SLIDE, GIVE_UP }

    /** To the right; to the left where the app reads right to left. */
    fun way(isRtl: Boolean): Int = if (isRtl) -1 else 1

    /** The edge is the back gesture's: [edge] is how wide the phone has it, when that's more than ours. */
    fun isClearOfEdge(x: Float, width: Float, way: Int, edge: Float = EDGE): Boolean {
        val kept = max(EDGE, edge)
        return if (way > 0) x > kept else x < width - kept
    }

    /** What a finger that came down on a bubble is doing, once it has gone ([dx], [dy]). It gives up at once when that's up,
     *  down or back, so the list scrolls as before. */
    fun decide(dx: Float, dy: Float, way: Int, slop: Float): Step {
        val along = dx * way
        val across = abs(dy)
        if (along < -4f || (across > 4f && across > along)) return Step.GIVE_UP
        if (hypot(dx, dy) <= slop) return Step.WAIT
        return if (along > across * 1.3f) Step.SLIDE else Step.GIVE_UP
    }

    /** How far the finger is the right way. */
    fun distance(dx: Float, way: Int): Float = max(0f, dx * way)

    /** Where the row goes for it: heavier once it's far enough. */
    fun eased(distance: Float): Float =
        if (distance < COMMIT) distance else min(92f, COMMIT + (distance - COMMIT) * 0.3f)

    /** Let go here, [speed] dp a second the same way. */
    fun replies(distance: Float, speed: Float): Boolean = distance >= COMMIT || (distance >= FLICK && speed > FLICK_SPEED)

    /** The arrow's middle, in the gap the bubble leaves. Someone else's row goes whole, picture and all; your own has room
     *  before its bubble. */
    fun arrowCenter(x: Float, bubbleLeft: Float, bubbleRight: Float, rowWidth: Float): Float =
        if (x > 0f) (if (bubbleLeft < 90f) 0f else bubbleLeft) + x - 24f
        else (if (rowWidth - bubbleRight < 90f) rowWidth else bubbleRight) + x + 24f

    /** The bubble under the finger: never where something has a sideways drag of its own ([kept]), and a row with nothing to
     *  hold in it is slid as a whole. */
    fun bubbleUnder(point: Offset, bubbles: List<Rect>, kept: List<Rect>, row: Rect): Rect? {
        if (kept.any { it.contains(point) }) return null
        val drawn = bubbles.filter { it.height > 1f }
        return drawn.firstOrNull { it.contains(point) } ?: row.takeIf { drawn.isEmpty() && it.contains(point) }
    }

    /** How far below its place over the composer the message sets off: from its row's bottom, or a little below when the row
     *  isn't drawn. */
    fun rise(rowBottom: Float?, place: Float, unseen: Float): Float = rowBottom?.minus(place) ?: unseen
}

// MARK: - The slide

@Stable
internal class ReplySlideRowState {
    var coordinates: LayoutCoordinates? = null
    /** The bubbles in it, each with its hold. */
    val holds = LinkedHashSet<MessageHold>()
    /** What has a sideways drag of its own. */
    val kept = LinkedHashSet<KeptOff>()
    /** How far it's slid, dp. */
    var x by mutableFloatStateOf(0f)
    /** The bubble under the finger, in the row's pixels. */
    var bubble by mutableStateOf(Rect.Zero)
    var settle: Job? = null

    class KeptOff { var coordinates: LayoutCoordinates? = null }

    fun bubbleUnder(point: Offset): Rect? {
        val at = coordinates?.takeIf { it.isAttached } ?: return null
        fun inRow(part: LayoutCoordinates?): Rect? =
            part?.takeIf { it.isAttached }?.let { at.localBoundingBoxOf(it, clipBounds = false) }
        return ReplySlideMath.bubbleUnder(
            point, holds.mapNotNull { inRow(it.coordinates) }, kept.mapNotNull { inRow(it.coordinates) },
            Rect(Offset.Zero, Size(at.size.width.toFloat(), at.size.height.toFloat())),
        )
    }
}

/** The rows on screen, by message, for reply mode's copy to set off from. Main thread only. */
internal object ReplySlideRows {
    private val live = HashMap<String, ReplySlideRowState>()
    private var letGoId: String? = null
    private var letGoX = 0f
    private var letGoAt = 0L

    fun add(id: String, row: ReplySlideRowState) { live[id] = row }

    fun remove(id: String, row: ReplySlideRowState) { if (live[id] === row) live.remove(id) }

    /** The bottom of a message's row in the window now, if it's drawn. */
    fun bottomOf(id: String): Float? = live[id]?.coordinates
        ?.takeIf { it.isAttached && it.size.height > 1 }
        ?.let { it.localToWindow(Offset(0f, it.size.height.toFloat())).y }

    /** How far a slide had taken a row when it was let go: reply mode's copy sets off from there. */
    fun letGo(id: String, x: Float) {
        letGoId = id
        letGoX = x
        letGoAt = SystemClock.uptimeMillis()
    }

    fun slid(id: String): Float = if (letGoId == id && SystemClock.uptimeMillis() - letGoAt < 300) letGoX else 0f
}

/** On something in a bubble with a sideways drag of its own (a voice note's waveform). */
@Composable
internal fun Modifier.keepsReplySlideOff(): Modifier {
    val row = LocalReplySlideRow.current ?: return this
    val kept = remember(row) { ReplySlideRowState.KeptOff() }
    DisposableEffect(row, kept) {
        row.kept += kept
        onDispose { row.kept -= kept }
    }
    return onGloballyPositioned { kept.coordinates = it }
}

/**
 * A message's row, slid to reply. [id] names it for reply mode; [onReply] null: nothing to reply to; [isAway]: it's the one
 * reply mode shows. The gesture watches the finger before the bubble and the list do, and takes nothing until it's a slide:
 * from then on they see it taken, so a link or a card under the finger doesn't take it for a tap.
 */
@Composable
internal fun ReplySlideRow(id: String, isAway: Boolean, onReply: (() -> Unit)?, content: @Composable BoxScope.() -> Unit) {
    if (LocalIsReplyCopy.current) {
        Box(content = content)
        return
    }
    val row = remember { ReplySlideRowState() }
    DisposableEffect(id, row) {
        ReplySlideRows.add(id, row)
        onDispose { ReplySlideRows.remove(id, row) }
    }
    val latestId by rememberUpdatedState(id)
    val latestReply by rememberUpdatedState(onReply)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    CompositionLocalProvider(LocalReplySlideRow provides row) {
        Box(
            Modifier
                .onGloballyPositioned { row.coordinates = it }
                .pointerInput(isRtl, view) {
                    val way = ReplySlideMath.way(isRtl)
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        if (latestReply == null) return@awaitEachGesture
                        val at = row.coordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
                        val gestures = ViewCompat.getRootWindowInsets(view)?.getInsets(WindowInsetsCompat.Type.systemGestures())
                        val clear = ReplySlideMath.isClearOfEdge(
                            x = at.localToWindow(down.position).x / density,
                            width = view.rootView.width / density,
                            way = way,
                            edge = ((if (way > 0) gestures?.left else gestures?.right) ?: 0) / density,
                        )
                        if (!clear) return@awaitEachGesture
                        val bubble = row.bubbleUnder(down.position) ?: return@awaitEachGesture
                        val velocity = VelocityTracker().apply { addPointerInputChange(down) }

                        // a slide, or not
                        var begun: PointerInputChange? = null
                        while (begun == null) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                            if (event.changes.size > 1 || !change.pressed || change.isConsumed) return@awaitEachGesture
                            // held: the finger is the menu's now
                            if (change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) return@awaitEachGesture
                            velocity.addPointerInputChange(change)
                            val gone = change.position - down.position
                            when (ReplySlideMath.decide(gone.x / density, gone.y / density, way, viewConfiguration.touchSlop / density)) {
                                ReplySlideMath.Step.GIVE_UP -> return@awaitEachGesture
                                ReplySlideMath.Step.SLIDE -> {
                                    change.consume()
                                    begun = change
                                }
                                ReplySlideMath.Step.WAIT -> {
                                    // the list, or something in the bubble, took it
                                    val after = awaitPointerEvent(PointerEventPass.Final)
                                    if (after.changes.any { it.id == down.id && it.isConsumed }) return@awaitEachGesture
                                }
                            }
                        }

                        row.settle?.cancel()
                        row.bubble = bubble
                        var distance = 0f
                        // whether the finger is far enough to reply: a tap is felt each time it gets there
                        var isFar = false
                        fun follow(change: PointerInputChange) {
                            distance = ReplySlideMath.distance((change.position.x - down.position.x) / density, way)
                            val far = distance >= ReplySlideMath.COMMIT
                            if (far && !isFar) haptic(IosHaptic.IMPACT_LIGHT)
                            isFar = far
                            row.x = ReplySlideMath.eased(distance) * way
                        }
                        follow(begun ?: return@awaitEachGesture)
                        var picked = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                // taken away: the system's back, a call
                                if (change.isConsumed) break
                                event.changes.forEach { it.consume() }
                                velocity.addPointerInputChange(change)
                                follow(change)
                                if (!change.pressed) {
                                    picked = true
                                    break
                                }
                            }
                        } finally {
                            // what it decides comes from the finger, never from the row, which may be behind it
                            val speed = velocity.calculateVelocity().x / density * way
                            row.settle = scope.launch {
                                // iOS: a spring of 0.3 with 0.78 damping
                                animate(row.x, 0f, animationSpec = spring(dampingRatio = 0.78f, stiffness = 439f)) { value, _ -> row.x = value }
                            }
                            if (picked && ReplySlideMath.replies(distance, speed)) latestReply?.let { reply ->
                                ReplySlideRows.letGo(latestId, ReplySlideMath.eased(distance) * way)
                                reply()
                            }
                        }
                    }
                },
        ) {
            Box(
                Modifier.graphicsLayer {
                    translationX = row.x * density
                    alpha = if (isAway) 0f else 1f
                },
                content = content,
            )
            if (!isAway) ReplySlideArrow(row)
        }
    }
}

/** In the gap the bubble leaves: it fills as the finger gets far enough. */
@Composable
private fun BoxScope.ReplySlideArrow(row: ReplySlideRowState) {
    val isSlid by remember(row) { derivedStateOf { row.x != 0f } }
    if (!isSlid) return
    val isFar by remember(row) { derivedStateOf { abs(row.x) >= ReplySlideMath.COMMIT } }
    val colors = LocalAppColors.current
    Box(Modifier.matchParentSize()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .graphicsLayer {
                    val progress = min(1f, abs(row.x) / ReplySlideMath.COMMIT)
                    val width = row.coordinates?.size?.width ?: 0
                    translationX = ReplySlideMath.arrowCenter(
                        row.x, row.bubble.left / density, row.bubble.right / density, width / density,
                    ) * density - size.width / 2f
                    translationY = row.bubble.center.y - size.height / 2f
                    scaleX = 0.5f + 0.5f * progress
                    scaleY = scaleX
                    alpha = progress
                }
                .size(30.dp)
                .background(
                    when {
                        isFar -> KaspaTeal
                        // tertiarySystemFill
                        colors.isDark -> Color(0x3D767680)
                        else -> Color(0x1F767680)
                    },
                    CircleShape,
                ),
        ) {
            // the arrow points the same way in every language, as on iPhone
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Icon(
                    Icons.AutoMirrored.Filled.Reply,
                    contentDescription = null,
                    tint = if (isFar) Color.Black else colors.textSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
    }
}

// MARK: - Reply mode

/** The chat's top right while a reply is being written, in the bell's place: ends it. */
@Composable
internal fun ReplyCloseButton(onClose: () -> Unit) {
    val haptic = rememberHaptics()
    ToolbarGlassGroup {
        ToolbarIconButton(
            Icons.Default.Close, stringResource(R.string.cancel),
            onClick = {
                haptic(IosHaptic.IMPACT_LIGHT)
                onClose()
            },
            tint = LocalAppColors.current.textPrimary,
        )
    }
}

/** The keyboard comes up with a reply just started, not with one still there when the chat is come back to. */
@Composable
internal fun ReplyModeKeyboard(replyId: String?, field: FocusRequester) {
    val keyboard = LocalSoftwareKeyboardController.current
    val seen = remember { arrayOf(replyId) }
    LaunchedEffect(replyId) {
        val isNew = replyId != null && replyId != seen[0]
        seen[0] = replyId
        if (isNew) {
            // no field while a photo or a voice note waits in the composer
            runCatching { field.requestFocus() }
            keyboard?.show()
        }
    }
}

/** Blur needs Android 12: below it the chat is dimmed more instead. */
private val canBlur = Build.VERSION.SDK_INT >= 31

/** On the chat's list, under [ReplyMode]: blurred while it's up, and out of TalkBack's way. */
@Composable
internal fun Modifier.replyModeBackdrop(active: Boolean): Modifier {
    val amount = animateFloatAsState(
        if (active) 1f else 0f, tween(if (active) 250 else 200, easing = EaseOut), label = "replyModeBlur",
    )
    val drawn = if (!canBlur) this else graphicsLayer {
        // iOS's radius of 14 is what this reaches at 24
        val radius = 24.dp.toPx() * amount.value
        renderEffect = if (radius >= 1f) BlurEffect(radius, radius, TileMode.Clamp) else null
    }
    return if (active) drawn.clearAndSetSemantics { } else drawn
}

/**
 * Over the chat's list, under its header and composer: the message being replied to, on the dimmed chat, over the composer.
 * [padding] is what the header and the composer cover, [inset] the list's own side padding, [row] draws the message as the
 * list does, [spoken] is what TalkBack reads for it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <M : Any> ReplyMode(
    message: M?,
    id: (M) -> String,
    date: (M) -> Long,
    spoken: (M) -> String,
    padding: PaddingValues,
    inset: Dp,
    onClose: () -> Unit,
    row: @Composable (M) -> Unit,
) {
    // It fades by itself, so nothing the list does at the same moment (a sent bubble coming in) fades with it. It's there at
    // once, in the message's place; only the dimming comes in slowly.
    var shown by remember { mutableStateOf(message) }
    val fade = remember { Animatable(if (message != null) 1f else 0f) }
    LaunchedEffect(message) {
        if (message != null) {
            shown = message
            QuickReactionBarState.activeId = null
            fade.snapTo(1f)
        } else if (shown != null) {
            fade.animateTo(0f, tween(200, easing = EaseOut))
            shown = null
        }
    }
    val isOpen = message != null
    if (isOpen) {
        // one Back ends it, with the keyboard up too
        BackPassesKeyboard(enabled = WindowInsets.isImeVisible)
        BackHandler(onBack = onClose)
    }
    val current = message ?: shown ?: return
    key(id(current)) {
        ReplyFocus(
            id = id(current), date = date(current), spoken = spoken(current), isOpen = isOpen,
            fade = { if (isOpen) 1f else fade.value },
            padding = padding, inset = inset, onClose = onClose,
        ) { row(current) }
    }
}

private val ReplyDateHeight = 34.dp

/** The message over the blurred chat: it comes down (or up) from its own place to right above the composer. */
@Composable
private fun ReplyFocus(
    id: String,
    date: Long,
    spoken: String,
    isOpen: Boolean,
    fade: () -> Float,
    padding: PaddingValues,
    inset: Dp,
    onClose: () -> Unit,
    row: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val background = LocalAppColors.current.background
    val focus = LocalFocusManager.current
    val latestClose by rememberUpdatedState(onClose)
    /** How far it was from its place when it set off; null until that's known. */
    var from by remember { mutableStateOf<Offset?>(null) }
    val flight = remember { Animatable(0f) }
    LaunchedEffect(from != null) {
        // iOS: a spring of 0.38 with 0.84 damping
        if (from != null) flight.animateTo(1f, spring(dampingRatio = 0.84f, stiffness = 273f))
    }
    val bottomGap = padding.calculateBottomPadding() + 6.dp
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = fade() }) {
        val room = maxOf(60.dp, maxHeight - padding.calculateTopPadding() - ReplyDateHeight - bottomGap)
        Box(
            Modifier.fillMaxSize().drawBehind {
                drawRect(background, alpha = (if (canBlur) 0.65f else 0.9f) * flight.value.coerceIn(0f, 1f))
            }
        )
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = inset)
                .padding(bottom = bottomGap),
        ) {
            Box(
                Modifier.height(ReplyDateHeight).graphicsLayer { alpha = flight.value.coerceIn(0f, 1f) },
                contentAlignment = Alignment.Center,
            ) { ReplyDateLine(date) }
            // a very long message shows its beginning, fading out
            val whole = remember { intArrayOf(0) }
            Box(
                Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { at ->
                        if (from == null) from = if (!SendFlight.animationsOn()) Offset.Zero else Offset(
                            ReplySlideRows.slid(id) * density.density,
                            ReplySlideMath.rise(
                                ReplySlideRows.bottomOf(id), at.localToWindow(Offset(0f, at.size.height.toFloat())).y,
                                unseen = with(density) { 60.dp.toPx() },
                            ),
                        )
                    }
                    .graphicsLayer {
                        val start = from
                        alpha = if (start == null) 0f else 1f
                        val left = 1f - flight.value
                        translationX = (start?.x ?: 0f) * left
                        translationY = (start?.y ?: 0f) * left
                    }
                    .drawWithContent {
                        if (whole[0] <= size.height) {
                            drawContent()
                        } else drawIntoCanvas { canvas ->
                            canvas.saveLayer(Rect(Offset.Zero, size), Paint())
                            clipRect { this@drawWithContent.drawContent() }
                            drawRect(Brush.verticalGradient(0.85f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                            canvas.restore()
                        }
                    }
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                        whole[0] = placeable.height
                        layout(placeable.width, min(placeable.height, room.roundToPx())) { placeable.place(0, 0) }
                    }
                    // it only shows: nothing on it to press
                    .clearAndSetSemantics { contentDescription = spoken },
            ) {
                CompositionLocalProvider(LocalIsReplyCopy provides true, LocalReplySlideRow provides null) { row() }
            }
        }
        // Over the message too: a tap anywhere ends it, a pull down puts the keyboard away, and the list below gets neither.
        if (isOpen) Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onTap = { latestClose() }) }
                .pointerInput(Unit) {
                    var pulled = 0f
                    detectVerticalDragGestures(
                        onDragStart = { pulled = 0f },
                        onDragEnd = { if (pulled > 30.dp.toPx()) focus.clearFocus() },
                    ) { change, amount ->
                        change.consume()
                        pulled += amount
                    }
                }
        )
    }
}

/** The day and the time, as the list's own separators name it. */
@Composable
private fun ReplyDateLine(date: Long) {
    val day = ChatTimeFormat.formatDateDivider(date, stringResource(R.string.chat_day_today), stringResource(R.string.chat_day_yesterday))
    val context = LocalContext.current
    // as the phone shows a time, 12 or 24 hours
    val time = remember(date, context) { android.text.format.DateFormat.getTimeFormat(context).format(Date(date)) }
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(day) }
            append(" $time")
        },
        color = LocalAppColors.current.textSecondary,
        fontSize = 12.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
