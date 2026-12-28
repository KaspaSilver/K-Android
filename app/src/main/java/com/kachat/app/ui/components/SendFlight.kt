package com.kachat.app.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Picture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.draw
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// A message being sent (iOS 7e0a520b `SendFlight`, owner 2026-12-04: "smooth and flows in", as iMessage): its bubble
// lifts out of the text field where it was typed and flies to its place, and the chat moves up with it on a spring.
// As in the owner's recording of iMessage (iOS 5d533a44): the text field turns into the bubble, field-wide, the moment
// Send is tapped, narrows to its side, then rises.
// One piece for every chat (private, group, public, bots, a chess game's):
// - its rows are [SentFlightRow]s, its bubbles [messageHold] (or [flies] without one), and its own-message scroll goes
//   through [SendFlight.land] with its usual scroll;
// - [SendFlight.expect] right before the composer is emptied for a send, never for an edit; the composer's text says
//   where it is with [sendFlightField];
// - the pending row is added without an animation (Android never animated it).
// A photo, voice note or payment rises from just above the composer instead. Animations off (Remove animations, the
// animator duration scale at 0) keeps the plain scroll, and whatever can't be measured falls back to it: never a hidden
// or stuck message. iOS's debug `KACHAT_FAKE_SENDS` isn't ported.
// One that comes in (iOS fb6829bf, owner the same day) grows out of its corner while the chat rises to it: the screen's
// [ChatArrivals] says which rows just came ([ChatArrivals.see] with the end of its list, before its rows), its rows get
// it ([SentFlightRow]'s `arrivals`), and when [ChatArrivals.hasNew] its scroll goes through [SendFlight.arrive].

/**
 * Which messages came in while a chat was open and in front (iOS fb6829bf `ChatArrivals`). One for each chat screen,
 * shown the end of every list it draws. More than three at once is catching up, not someone writing: those just appear.
 */
class ChatArrivals(private val now: () -> Long = { SystemClock.uptimeMillis() }) {
    private var known: Set<String> = emptySet()
    private val fresh = HashMap<String, Long>()
    private var openedAt: Long? = null

    /** The end of the list, oldest first, as it's drawn: (id, came from someone else). */
    fun see(tail: List<Pair<String, Boolean>>, canGrow: Boolean = SendFlight.animationsOn() && SendFlight.isInFront()) {
        if (tail.isEmpty()) return
        val at = now()
        try {
            val opened = openedAt
            if (opened == null) {
                openedAt = at
                return
            }
            // what the chat's opening brings in is there, not arriving
            if (at - opened <= 1_200) return
            val first = tail.indexOfFirst { it.first in known }
            if (first < 0) return
            val new = tail.drop(first).filter { it.first !in known && it.first !in fresh }
            if (new.isEmpty()) return
            fresh.entries.removeAll { at - it.value >= 30_000 }
            if (new.size > 3 || !canGrow) return
            for ((id, isIncoming) in new) if (isIncoming) fresh[id] = at
        } finally {
            known = tail.mapTo(HashSet()) { it.first }
        }
    }

    /** Its bubble is still small, about to grow. */
    fun isArriving(id: String): Boolean = fresh[id]?.let { now() - it < 1_000 } ?: false

    /** One of them came just now: the list goes to it with [SendFlight.arrive]. */
    val hasNew: Boolean get() = fresh.values.any { now() - it < 600 }
}

/** A row that came in: its bubble grows out of its corner (iOS fb6829bf `isArriving`). */
internal class ArrivingBubble(val scale: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>)

internal val LocalArrivingBubble = staticCompositionLocalOf<ArrivingBubble?> { null }

/** The pure numbers of a flight (iOS 7e0a520b), for tests. */
internal object SendFlightMath {
    /** The list's ride to its end: iOS `Ride.left`. */
    const val RIDE_RESPONSE = 0.42
    const val RIDE_DAMPING = 0.9
    /** iOS stops the ride after 0.75 s, by when it's there. */
    const val RIDE_SECONDS = 0.75
    /** A row this new (ms from its own time) waits for its bubble to fly. */
    const val WAIT_WINDOW_MS = 1_500L
    /** The bubble's real one shows again, and its copy goes 0.05 s later. */
    const val LANDS_MS = 660L
    /** The same for one that came from the text field (iOS 5d533a44: 0.72 s). */
    const val LANDS_FROM_FIELD_MS = 720L
    /** The text field turned bubble (iOS 5d533a44, as iMessage): it narrows to its side on a spring of 0.22 s, damping 1,
     *  and rises 0.06 s later on one of 0.44 s. It starts this far (dp) past each side of the field. */
    const val ACROSS_RESPONSE = 0.22
    const val ACROSS_DAMPING = 1.0
    const val UP_RESPONSE = 0.44
    const val UP_AFTER = 0.06
    const val FIELD_PAD_DP = 12f
    /** Its fill's corners: 16 dp, or round on a short bubble. */
    const val FILL_CORNER_DP = 16f
    const val COPY_GOES_MS = 50L
    /** Its row is never left out of sight longer than this after its bubble is laid out. */
    const val ARRIVAL_LIMIT_MS = 350L
    /** iOS tries 16 frames at 60 a second for the row to be laid out. */
    const val ATTEMPT_MS = 16 * 1_000L / 60
    /** What was typed waits this long for its bubble, and is good for its flight this long. */
    const val FIELD_WAITS_MS = 800L
    const val FIELD_GOOD_MS = 1_000L
    /** A bubble taller than this (dp) isn't drawn into a copy. */
    const val TALLEST_DP = 2_400f
    /** A message that comes in grows from this, on a spring of 0.46 s and 0.62 (iOS fb6829bf). */
    const val ARRIVE_FROM = 0.35f
    const val ARRIVE_RESPONSE = 0.46
    const val ARRIVE_DAMPING = 0.62f
    /** A photo, voice note or payment shows a frame or two late, once its row is measured (iOS fb6829bf). */
    const val RISE_FADE_AFTER = 0.035

    /** iOS's spring of [response] s as Compose's: stiffness (2π / response)² for a mass of 1. */
    fun stiffness(response: Double): Float = ((2 * PI / response) * (2 * PI / response)).toFloat()

    fun arriveSpring() = androidx.compose.animation.core.spring<Float>(dampingRatio = ARRIVE_DAMPING, stiffness = stiffness(ARRIVE_RESPONSE))

    /** What's left of a spring's way, 1 to 0, [t] s in: iOS's CASpringAnimation from rest, mass 1, stiffness
     *  (2π / response)² and damping 4π·damping / response. */
    fun left(t: Double, response: Double, damping: Double): Double {
        if (t <= 0.0) return 1.0
        val speed = 2 * PI / response
        if (damping >= 1.0) return (1 + speed * t) * exp(-speed * t)
        val turn = speed * sqrt(1 - damping * damping)
        return exp(-damping * speed * t) * (cos(turn * t) + damping * speed / turn * sin(turn * t))
    }

    fun rideLeft(t: Double): Double = left(t, RIDE_RESPONSE, RIDE_DAMPING)

    /** The bubble's way up from the text field (dp): a short hop lands with a little give, a long way up without
     *  passing its place. */
    fun upDamping(upDp: Float): Double = min(0.92, 0.76 + abs(upDp) / 1_800.0)

    /** How wide the bubble starts, the text field turned bubble (iOS 5d533a44 `wide`): from where its text starts
     *  ([landingX] + [across]) to [pad] past the field's right edge, never narrower than the bubble. */
    fun fieldWide(width: Float, landingX: Float, across: Float, fieldRight: Float, pad: Float): Float =
        max(width, fieldRight + pad - (landingX + across))

    /** Its width with [left] of the way still to go (1 at the start, 0 landed). */
    fun fillWidth(width: Float, wide: Float, left: Double): Float = width + (wide - width) * left.toFloat()

    /** px the list's last row runs past the visible end of the list (under the composer); 0 when it's in view. */
    fun rideDistance(lastOffset: Int, lastSize: Int, viewportEndOffset: Int, afterContentPadding: Int): Float =
        max(0, lastOffset + lastSize - (viewportEndOffset - afterContentPadding)).toFloat()

    /** iOS `isWaiting`: a row just put there by a send on this phone (a provisional id), not flown yet. */
    fun isWaiting(isNew: Boolean, time: Long, now: Long, animationsOn: Boolean): Boolean =
        isNew && animationsOn && abs(now - time) < WAIT_WINDOW_MS

    /** iOS `hasJustFlown`: a message that just flew, under its real id. Its real row has a later time here (the
     *  send's end), so any own row up to 30 s after it. */
    fun isSameAsFlown(time: Long, flownTime: Long): Boolean = time >= flownTime && time - flownTime < 30_000

    /** A bubble in the air when the list sets off again: pushed by what the new row added, with no jump where it is. */
    fun pushOnNewRide(newTotal: Float, oldRemaining: Float, oldPush: Float): Float = newTotal - oldRemaining + oldPush

    /** iOS's easeOut (0, 0, 0.58, 1) over [duration] s. */
    fun fadeIn(t: Double, duration: Double): Float =
        EaseOut.transform((t / duration).toFloat().coerceIn(0f, 1f))

    val EaseOut = CubicBezierEasing(0f, 0f, 0.58f, 1f)
    val EaseInOut = CubicBezierEasing(0.42f, 0f, 0.58f, 1f)
}

/** Where a message's row is in its flight. */
internal enum class SentPhase {
    /** Its bubble is in the air: the row comes in around it, the bubble stays out of sight. */
    BEGUN,
    /** Landed (or its row's time to wait ran out): everything shows. */
    DONE,
    /** Nothing flew: shown as always, at once. */
    PLAIN,
}

/** The message a row shows, for its bubble's flight (iOS `SentFlightKey`). Only for your own. */
internal class SentFlightKey(
    /** Its own time (ms), as the row was first made. */
    val time: Long,
    /** Out of sight from the start until its bubble flies. */
    val waited: Boolean,
    /** Its text, to know it again under its real id. */
    val body: Int,
    /** Made while the same text was in the air: the message that's flying, under its real id. */
    val madeInAir: Boolean,
)

internal val LocalSentFlight = staticCompositionLocalOf<SentFlightKey?> { null }

/**
 * A chat's row (iOS `.sentFlight(id:time:isOutgoing:)`): what its bubble needs to fly in when it's sent. A row your
 * send has just made stays out of sight until its bubble leaves the text field, then its name, time and picture fade
 * in as it lands. [body] is the message's text, so its row made again under its real id waits for it too.
 */
@Composable
fun SentFlightRow(
    id: String,
    time: Long,
    isOutgoing: Boolean,
    body: String? = null,
    /** The chat's arrivals: someone else's message that just came grows in (iOS fb6829bf `sentFlight(arrivals:)`). */
    arrivals: ChatArrivals? = null,
    content: @Composable () -> Unit,
) {
    // reply mode's copy of the message only shows (iOS 0cfb9cd4)
    if (LocalIsReplyCopy.current) {
        content()
        return
    }
    // Someone else's, just come in: the row fades in, and its bubble grows out of its corner once it's out from behind
    // the composer. Decided as the row is first made.
    val arrives = remember { !isOutgoing && arrivals?.isArriving(id) == true }
    if (arrives) {
        val rowAlpha = remember { Animatable(0f) }
        val bubble = remember { ArrivingBubble(Animatable(SendFlightMath.ARRIVE_FROM)) }
        LaunchedEffect(Unit) {
            launch { rowAlpha.animateTo(1f, tween(200, easing = SendFlightMath.EaseOut)) }
            delay(70)
            bubble.scale.animateTo(1f, SendFlightMath.arriveSpring())
        }
        CompositionLocalProvider(LocalArrivingBubble provides bubble) {
            Box(Modifier.graphicsLayer { alpha = rowAlpha.value }) { content() }
        }
        return
    }
    // Decided once, as the row is first made: a row already on screen never goes out of sight.
    val key = remember(isOutgoing) {
        if (!isOutgoing) {
            null
        } else Snapshot.withoutReadObservation {
            val bodyHash = body?.hashCode() ?: 0
            val isNew = id.startsWith(com.kachat.app.models.MessageEntity.PROVISIONAL_ID_PREFIX)
            SentFlightKey(
                time = time,
                waited = SendFlight.isWaiting(time, isNew),
                body = bodyHash,
                madeInAir = !isNew && bodyHash != 0 && SendFlight.isInAir(bodyHash),
            )
        }
    }
    val waited = key?.waited == true
    val alpha = remember { Animatable(if (waited) 0f else 1f) }
    if (key != null && waited) {
        DisposableEffect(key) {
            SendFlight.rowWaiting(key.time)
            onDispose { SendFlight.rowGone(key.time) }
        }
        LaunchedEffect(key) {
            launch {
                // never left out of sight, whatever happens to its flight
                delay(400)
                if (!SendFlight.hasProbeFor(key.time)) SendFlight.release(key.time)
                delay(1_200)
                SendFlight.release(key.time)
            }
            val phase = snapshotFlow { SendFlight.phaseOf(key.time) }.first { it != null }
            if (phase == SentPhase.PLAIN) {
                alpha.snapTo(1f)
            } else {
                // its name, time and picture, as its bubble lands
                delay(200)
                alpha.animateTo(1f, tween(280, easing = SendFlightMath.EaseOut))
            }
        }
    }
    CompositionLocalProvider(LocalSentFlight provides key) {
        Box(
            if (key != null && waited) {
                Modifier
                    .graphicsLayer {
                        val phase = SendFlight.phaseOf(key.time)
                        this.alpha = if (phase == null || phase == SentPhase.PLAIN) 1f else alpha.value
                    }
                    .drawWithContent {
                        // out of sight, but drawn: its bubble's copy is taken from it
                        if (SendFlight.phaseOf(key.time) == null) drawUnseen() else drawContent()
                    }
            } else {
                Modifier
            }
        ) {
            content()
        }
    }
}

/** On a bubble with no [messageHold], which brings this itself (iOS `flies()`): your own flies in when it's sent. */
fun Modifier.flies(): Modifier = composed {
    // someone else's, just come in: out of its bottom leading corner (iOS fb6829bf)
    val arriving = LocalArrivingBubble.current
    val grows = if (arriving == null) {
        Modifier
    } else {
        val isRtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        Modifier.graphicsLayer {
            val scale = arriving.scale.value
            scaleX = scale
            scaleY = scale
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(if (isRtl) 1f else 0f, 1f)
        }
    }
    val key = LocalSentFlight.current
    if (key == null || (!key.waited && !key.madeInAir)) return@composed grows
    val view = LocalView.current
    val margin = with(LocalDensity.current) { 16.dp.toPx() }
    val probe = remember(key) { SentFlightProbe(key, margin) }
    probe.view = WeakReference(view)
    // the text field turns into a bubble of this color (iOS 5d533a44 `OutgoingBubble.color`)
    probe.fillColor = com.kachat.app.ui.theme.LocalAppColors.current.outgoingBubble.toArgb()
    DisposableEffect(probe) { onDispose { SendFlight.probeGone(probe) } }
    grows
        .onGloballyPositioned {
            probe.placed(it)
            // its row made again (its real id) while its copy flies: the copy goes to this one (iOS fb6829bf)
            if (key.madeInAir) SendFlight.rejoined(key.body, it)
        }
        .drawWithContent {
            if (SendFlight.isBubbleHidden(key)) {
                // where the bubble goes, and what it looks like
                if (key.waited && SendFlight.phaseOf(key.time) == null) {
                    recordContent(margin)?.let { probe.picture = it }
                }
            } else {
                drawContent()
            }
        }
}

/**
 * On the composer's text (iOS `ComposerTextView` → `fieldEmptied`): where it is and how it looks, so a message sent
 * from it starts its flight right on the text that was typed. [text] is what the field holds.
 */
@Composable
fun Modifier.sendFlightField(text: String): Modifier {
    val view = LocalView.current
    val margin = with(LocalDensity.current) { 8.dp.toPx() }
    val field = remember { SentFieldProbe() }
    field.view = WeakReference(view)
    field.margin = margin
    DisposableEffect(field) { onDispose { SendFlight.fieldGone(field) } }
    return this
        .onGloballyPositioned { field.coordinates = it }
        .drawWithContent {
            drawContent()
            if (text.isNotEmpty()) {
                field.picture = recordContent(margin)
                SendFlight.fieldDrawn(field)
            } else {
                field.picture = null
            }
        }
}

/**
 * The composer's placeholder as the field empties at once (a send): it comes back once the bubble has lifted off it
 * (iOS `ComposerTextView`: 0.2 s after 0.16 s). Read in a graphicsLayer.
 */
@Composable
fun rememberComposerPlaceholderAlpha(text: String?): () -> Float {
    val length = text?.length ?: 0
    val alpha = remember { Animatable(1f) }
    val seen = remember { intArrayOf(length) }
    val started = remember { booleanArrayOf(true) }
    val was = seen[0]
    SideEffect { seen[0] = length }
    val fades = text != null && length == 0 && was > 1 && SendFlight.animationsOn()
    if (fades) started[0] = false
    LaunchedEffect(length == 0) {
        if (fades) {
            alpha.snapTo(0f)
            started[0] = true
            delay(160)
            alpha.animateTo(1f, tween(200, easing = SendFlightMath.EaseInOut))
        } else {
            started[0] = true
            alpha.snapTo(1f)
        }
    }
    // alpha read every time, even while it isn't started: a draw that skipped it no longer watched it, so the fade-in
    // never redrew and the placeholder stayed hidden after a send until the chat was opened again (found 2026-12-08)
    return {
        val shown = alpha.value
        if (!started[0]) 0f else shown
    }
}

/** What's inside, drawn where nothing shows: the bubbles in it still draw (and keep their copies). */
private fun ContentDrawScope.drawUnseen() {
    runCatching {
        val picture = Picture()
        val canvas = Canvas(picture.beginRecording(max(1, ceil(size.width).toInt()), max(1, ceil(size.height).toInt())))
        val scope = this
        scope.draw(scope, scope.layoutDirection, canvas, scope.size) { scope.drawContent() }
        picture.endRecording()
    }
}

/** What's inside as it's drawn, with [margin] around it for what hangs over its edge. */
private fun ContentDrawScope.recordContent(margin: Float): Picture? = runCatching {
    val picture = Picture()
    val canvas = Canvas(
        picture.beginRecording(max(1, ceil(size.width + 2 * margin).toInt()), max(1, ceil(size.height + 2 * margin).toInt()))
    )
    canvas.translate(margin, margin)
    val scope = this
    scope.draw(scope, scope.layoutDirection, canvas, scope.size) { scope.drawContent() }
    picture.endRecording()
    picture
}.getOrNull()

/** A bubble that's waiting: where it is and what it looks like (iOS `SentFlightProbe`). */
internal class SentFlightProbe(val key: SentFlightKey, val margin: Float) {
    var view: WeakReference<View>? = null
    var coordinates: LayoutCoordinates? = null
    var picture: Picture? = null
    /** Your own bubbles' color, as ARGB. */
    var fillColor: Int = 0
    private var hasArrived = false

    fun placed(at: LayoutCoordinates) {
        coordinates = at
        if (hasArrived || !key.waited || SendFlight.phaseOf(key.time) != null) return
        if (at.size.width <= 0 || at.size.height <= 0) return
        hasArrived = true
        SendFlight.arrived(this)
    }

    val area: Long get() = coordinates?.size?.let { it.width.toLong() * it.height } ?: 0L
}

/** The composer's text as last drawn. */
internal class SentFieldProbe {
    var view: WeakReference<View>? = null
    var coordinates: LayoutCoordinates? = null
    var picture: Picture? = null
    var margin = 0f
}

/** The window over the app the flying copies are drawn in, taking no touches. */
private class FlightLayer(context: Context) : View(context) {
    init {
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    private val location = IntArray(2)

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        getLocationInWindow(location)
        canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        val more = SendFlight.drawInto(canvas)
        canvas.restore()
        if (more) postInvalidateOnAnimation()
    }
}

object SendFlight {
    private val main = Handler(Looper.getMainLooper())
    /** The ride and the tries: on the UI thread, with its frame clock. */
    private val scope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)

    // MARK: What's flown

    private val phases = mutableStateMapOf<Long, SentPhase>()
    /** Texts in the air, how many of each. */
    private val inAir = mutableStateMapOf<Int, Int>()
    private val flownAt = HashMap<Long, Long>()
    /** Flown lately, for [hasJustFlown]: (its row's time, when). */
    private val landed = ArrayList<Pair<Long, Long>>()
    private val waitingRows = HashMap<Long, Int>()
    private var probe: SentFlightProbe? = null

    /** Animations aren't off for the whole phone (Android's "Reduce Motion"). */
    fun animationsOn(): Boolean = ValueAnimator.areAnimatorsEnabled()

    /** K is in front (iOS `applicationState == .active`): a message that comes in meanwhile grows in. */
    fun isInFront(): Boolean = runCatching {
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    }.getOrDefault(false)

    // MARK: Resting (iOS fb6829bf `rest`)

    @Volatile
    private var restsAt = 0L

    private fun isMoving(forMs: Long) {
        restsAt = max(restsAt, SystemClock.uptimeMillis() + forMs)
    }

    /** Nothing is on its way in the chat. */
    val isResting: Boolean get() = restsAt <= SystemClock.uptimeMillis()

    /** Once nothing is on its way in the chat, at once when nothing is. Work nobody waits for starts after it: it took
     *  frames out of the middle of a flight (owner, 2026-12-04: "as smooth as possible"). */
    suspend fun rest() {
        while (true) {
            val left = restsAt - SystemClock.uptimeMillis()
            if (left <= 0) return
            delay(left)
        }
    }

    internal fun phaseOf(time: Long): SentPhase? = phases[time]

    internal fun isInAir(body: Int): Boolean = (inAir[body] ?: 0) > 0

    /** Rows made before the last flight that couldn't be measured get the plain scroll, wherever they show up. */
    private var plainBefore = 0L

    internal fun isWaiting(time: Long, isNew: Boolean): Boolean =
        time > plainBefore && phases[time] == null &&
            SendFlightMath.isWaiting(isNew, time, System.currentTimeMillis(), animationsOn())

    internal fun isBubbleHidden(key: SentFlightKey): Boolean = when {
        key.waited -> phases[key.time].let { it == null || it == SentPhase.BEGUN }
        key.madeInAir -> isInAir(key.body)
        else -> false
    }

    internal fun rowWaiting(time: Long) {
        waitingRows[time] = (waitingRows[time] ?: 0) + 1
    }

    internal fun rowGone(time: Long) {
        val left = (waitingRows[time] ?: 1) - 1
        if (left <= 0) waitingRows.remove(time) else waitingRows[time] = left
    }

    /** Shown as always, if nothing flew for it. */
    internal fun release(time: Long) {
        if (phases[time] == null) phases[time] = SentPhase.PLAIN
    }

    internal fun hasProbeFor(time: Long): Boolean = probe?.key?.time == time

    /** iOS `hasJustFlown`: the newest row is your message that just flew, made again under its real id: nothing new
     *  to scroll for. Once for each flight. */
    fun hasJustFlown(time: Long): Boolean {
        val now = SystemClock.uptimeMillis()
        landed.removeAll { now - it.second > 30_000 }
        val match = landed.firstOrNull { SendFlightMath.isSameAsFlown(time, it.first) } ?: return false
        landed.remove(match)
        return true
    }

    internal fun arrived(view: SentFlightProbe) {
        val current = probe
        // the whole bubble, not a card inside it
        if (current == null || current.key.time != view.key.time || view.area > current.area) probe = view
        val time = view.key.time
        // never left out of sight, whatever happens to its flight
        main.postDelayed({
            if (phases[time] == null) {
                flownAt[time] = SystemClock.uptimeMillis()
                phases[time] = SentPhase.DONE
            }
        }, SendFlightMath.ARRIVAL_LIMIT_MS)
    }

    internal fun probeGone(view: SentFlightProbe) {
        if (probe === view) probe = null
    }

    // MARK: The text field

    private class Field(val frame: Rect, val picture: Picture, val margin: Float, val at: Long) {
        /** Fading out, from this (nanos), when no bubble came for it. */
        var droppedAt = 0L
    }

    private var lastField: WeakReference<SentFieldProbe>? = null
    private var field: Field? = null
    private val dropping = ArrayList<Field>()

    internal fun fieldDrawn(probe: SentFieldProbe) {
        if (lastField?.get() !== probe) lastField = WeakReference(probe)
    }

    internal fun fieldGone(probe: SentFieldProbe) {
        if (lastField?.get() === probe) lastField = null
    }

    /** Right before a chat's composer empties for a message on its way (not an edit): what was typed stays where it
     *  was until its bubble takes over (iOS `expect` + `fieldEmptied`). */
    fun expect() {
        if (!animationsOn()) return
        isMoving(800)
        val probe = lastField?.get() ?: return
        val at = probe.coordinates?.takeIf { it.isAttached && it.size.width > 0 && it.size.height > 0 } ?: return
        val picture = probe.picture ?: return
        val view = probe.view?.get() ?: return
        dropField()
        val place = at.positionInWindow()
        val shown = Field(
            Rect(place.x, place.y, place.x + at.size.width, place.y + at.size.height),
            picture, probe.margin, SystemClock.uptimeMillis(),
        )
        layerFor(view) ?: return
        field = shown
        layer?.invalidate()
        // no bubble came for it (nothing was sent)
        main.postDelayed({ if (field === shown) dropField() }, SendFlightMath.FIELD_WAITS_MS)
    }

    private fun dropField() {
        val gone = field ?: return
        field = null
        gone.droppedAt = System.nanoTime()
        dropping += gone
        layer?.invalidate()
    }

    /** Where the text was typed, if this message came from a text field just now. */
    private fun takeField(view: View): Field? {
        val shown = field ?: return null
        val root = view.rootView
        val window = Rect(0f, 0f, root.width.toFloat(), root.height.toFloat())
        if (SystemClock.uptimeMillis() - shown.at >= SendFlightMath.FIELD_GOOD_MS || !window.overlaps(shown.frame)) {
            dropField()
            return null
        }
        field = null
        return shown
    }

    // MARK: Landing

    /**
     * Your own message is the newest now (iOS `land`): its bubble flies in and [list] goes with it. [otherwise] is the
     * list's own scroll to the bottom, for a message with nothing to fly or a flight that can't be measured.
     */
    fun land(list: LazyListState, otherwise: suspend () -> Unit) {
        if (!animationsOn()) {
            scope.launch { otherwise() }
            return
        }
        isMoving(700)
        landing = list
        scope.launch {
            val began = SystemClock.uptimeMillis()
            var isFirst = true
            while (true) {
                // the row is there as soon as this redraw is done, or a frame later (iOS fb6829bf)
                if (isFirst) delay(3) else withFrameNanos { }
                isFirst = false
                val waiting = probe?.takeIf { phases[it.key.time] == null }
                if (waiting != null) {
                    // sent from something over the chat (Send Kaspa, a photo's quality): nothing flies across it
                    if (waiting.view?.get()?.hasWindowFocus() == false) break
                    if (fly(waiting, list)) {
                        if (landing === list) landing = null
                        return@launch
                    }
                }
                if (SystemClock.uptimeMillis() - began >= SendFlightMath.ATTEMPT_MS) break
            }
            if (landing === list) landing = null
            dropField()
            plainBefore = System.currentTimeMillis()
            for (time in waitingRows.keys.toList()) release(time)
            otherwise()
        }
    }

    /** A list waiting for its own message's row to fly. */
    private var landing: LazyListState? = null

    /**
     * Someone's message came in at the end of [list], which rises to it (iOS fb6829bf `arrive`). [otherwise] is the
     * list's own scroll there, when it can't be measured or nothing may move. [view] is the chat's, to know it's in front.
     */
    fun arrive(list: LazyListState, view: View?, otherwise: suspend () -> Unit) {
        if (!animationsOn() || list.isScrollInProgress && ride?.let { it.isActive && it.list === list } != true ||
            view?.hasWindowFocus() == false
        ) {
            scope.launch { otherwise() }
            return
        }
        // a message of one's own is about to fly: its ride goes to the end, this one with it
        if (landing === list) return
        isMoving(600)
        scope.launch {
            // a frame later the row is laid out
            withFrameNanos { }
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            if (last == null || last.index != info.totalItemsCount - 1) {
                otherwise()
                return@launch
            }
            val distance = SendFlightMath.rideDistance(last.offset, last.size, info.viewportEndOffset, info.afterContentPadding)
            if (distance <= 0.5f) return@launch
            if (list.isScrollInProgress && ride?.let { it.isActive && it.list === list } != true) {
                otherwise()
                return@launch
            }
            rideTo(list, distance, System.nanoTime())
        }
    }

    /** Its row made again under its real id while its copy flies: the copy follows that one. */
    internal fun rejoined(body: Int, at: LayoutCoordinates) {
        if (body == 0 || !at.isAttached) return
        flights.firstOrNull { it.body == body }?.coordinates = at
    }

    // MARK: The flight

    /** The list on its way to its end, a frame at a time. */
    private class Ride(val list: LazyListState, val total: Float) {
        var scrolled = 0f
        var isActive = true
        var job: Job? = null
        val remaining: Float get() = if (isActive) max(0f, total - scrolled) else 0f
        /** What's left of the way, 1 to 0. */
        val fraction: Float get() = if (isActive && total > 0f) remaining / total else 0f
    }

    private class Flight(
        val time: Long,
        val body: Int,
        val picture: Picture,
        val margin: Float,
        val width: Float,
        val height: Float,
        /** Its row's bubble: another one when its row is made again under its real id. */
        var coordinates: LayoutCoordinates,
        var lastLive: Offset,
        /** Where it lands, as the list will be then (window). */
        val landing: Offset,
        val startNanos: Long,
        /** From the text field: how far across and up it starts from its place; null rises from below. */
        val typed: Field?,
        val across: Float,
        val up: Float,
        val upDamping: Double,
        val rise: Float,
        /** From the text field: how wide its fill starts, its color and its corners (iOS 5d533a44). */
        val wide: Float = 0f,
        val fillColor: Int = 0,
        val corner: Float = 0f,
    ) {
        var ride: Ride? = null
        /** How far the messages sent after it push it up, as their ride goes. */
        var push = 0f
    }

    private var ride: Ride? = null
    private val flights = ArrayList<Flight>()

    private fun fly(probe: SentFlightProbe, list: LazyListState): Boolean {
        val view = probe.view?.get() ?: return false
        val at = probe.coordinates?.takeIf { it.isAttached } ?: return false
        val width = at.size.width.toFloat()
        val height = at.size.height.toFloat()
        val density = view.resources.displayMetrics.density
        if (width <= 1f || height <= 1f || height >= SendFlightMath.TALLEST_DP * density) return false
        val picture = probe.picture ?: return false
        // a finger (or another scroll) has the list: theirs
        val riding = ride?.takeIf { it.isActive && it.list === list }
        if (list.isScrollInProgress && riding == null) return false
        val info = list.layoutInfo
        val last = info.visibleItemsInfo.lastOrNull() ?: return false
        if (last.index != info.totalItemsCount - 1) return false
        val distance = SendFlightMath.rideDistance(last.offset, last.size, info.viewportEndOffset, info.afterContentPadding)
        layerFor(view) ?: return false

        val time = probe.key.time
        val now = SystemClock.uptimeMillis()
        flownAt[time] = now
        flownAt.entries.removeAll { now - it.value > 60_000 }
        landed.removeAll { now - it.second > 30_000 }
        // forgotten once nothing shows it any more (a row still on screen keeps its own)
        for (old in phases.keys.toList()) {
            if (old != time && old !in waitingRows && old !in flownAt && phases[old] != SentPhase.BEGUN) phases.remove(old)
        }
        landed += time to now
        phases[time] = SentPhase.BEGUN
        val body = probe.key.body
        if (body != 0) inAir[body] = (inAir[body] ?: 0) + 1

        val startNanos = System.nanoTime()
        // the list goes to its end on a spring; the bubble to where its row will be then
        val newRide = if (distance > 0.5f) rideTo(list, distance, startNanos) else null
        val live = at.positionInWindow()
        val landing = Offset(live.x, live.y - distance)
        val typed = takeField(view)
        val flight = if (typed != null) {
            // As iMessage (iOS 5d533a44, owner from a recording of it): the text field turns into the bubble the moment
            // Send is tapped, as wide as the field; it narrows toward its side, then rises to its place. Its text starts
            // right on the text that was typed: the bubble's own margins are the field's.
            val pad = SendFlightMath.FIELD_PAD_DP * density
            val across = typed.frame.left - pad - landing.x
            val up = typed.frame.bottom + 8f * density - (landing.y + height)
            Flight(
                time, body, picture, probe.margin, width, height, at, live, landing, startNanos,
                typed = typed, across = across, up = up, upDamping = SendFlightMath.upDamping(up / density), rise = 0f,
                wide = SendFlightMath.fieldWide(width, landing.x, across, typed.frame.right, pad),
                fillColor = probe.fillColor,
                corner = min(SendFlightMath.FILL_CORNER_DP * density, height / 2f),
            )
        } else {
            Flight(
                time, body, picture, probe.margin, width, height, at, live, landing, startNanos,
                typed = null, across = 0f, up = 0f, upDamping = 0.0, rise = 56f * density,
            )
        }
        flight.ride = newRide
        flights += flight
        layer?.invalidate()

        main.postDelayed({
            if (phases[time] == SentPhase.BEGUN) phases[time] = SentPhase.DONE
            if (body != 0) {
                val count = (inAir[body] ?: 1) - 1
                if (count <= 0) inAir.remove(body) else inAir[body] = count
            }
            // the row is drawn again before its copy goes
            main.postDelayed({
                flights.remove(flight)
                layer?.invalidate()
            }, SendFlightMath.COPY_GOES_MS)
        }, if (typed != null) SendFlightMath.LANDS_FROM_FIELD_MS else SendFlightMath.LANDS_MS)
        return true
    }

    /** The list sets off for its end, [distance] away; the bubbles in the air go up with it, by what the new row added. */
    private fun rideTo(list: LazyListState, distance: Float, startNanos: Long): Ride {
        val newRide = Ride(list, distance)
        for (flight in flights) {
            val before = flight.ride
            flight.push = SendFlightMath.pushOnNewRide(newRide.total, before?.remaining ?: 0f, flight.push * (before?.fraction ?: 0f))
            flight.ride = newRide
        }
        ride?.job?.cancel()
        ride = newRide
        startRide(newRide, startNanos)
        return newRide
    }

    private fun startRide(ride: Ride, startNanos: Long) {
        ride.job = scope.launch {
            try {
                ride.list.scroll {
                    while (true) {
                        val frame = withFrameNanos { it }
                        val t = (frame - startNanos) / 1e9
                        val goal = if (t >= SendFlightMath.RIDE_SECONDS) ride.total
                        else ride.total * (1f - SendFlightMath.rideLeft(t).toFloat())
                        val step = goal - ride.scrolled
                        if (abs(step) > 0.01f) {
                            val used = scrollBy(step)
                            ride.scrolled += used
                            // the list's end came first
                            if (abs(used) < abs(step) - 0.5f) break
                        }
                        if (t >= SendFlightMath.RIDE_SECONDS) break
                        layer?.invalidate()
                    }
                }
            } finally {
                ride.isActive = false
                layer?.invalidate()
            }
        }
    }

    // MARK: Drawing

    private var layer: FlightLayer? = null
    private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

    private fun layerFor(view: View): FlightLayer? {
        val root = view.rootView.findViewById<ViewGroup>(android.R.id.content) ?: return null
        layer?.let { current ->
            if (current.parent === root) return current
            (current.parent as? ViewGroup)?.removeView(current)
            layer = null
        }
        return runCatching {
            FlightLayer(view.context).also {
                root.addView(it, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                layer = it
            }
        }.getOrNull()
    }

    private fun removeLayerIfIdle() {
        main.post {
            val current = layer ?: return@post
            if (flights.isEmpty() && field == null && dropping.isEmpty()) {
                layer = null
                (current.parent as? ViewGroup)?.removeView(current)
            }
        }
    }

    private fun drawPicture(canvas: android.graphics.Canvas, picture: Picture, x: Float, y: Float, margin: Float, alpha: Float, scale: Float = 1f, width: Float = 0f, height: Float = 0f) {
        if (alpha <= 0.004f) return
        val saved = canvas.save()
        canvas.translate(x - margin, y - margin)
        if (scale != 1f) canvas.scale(scale, scale, margin + width / 2f, margin + height / 2f)
        if (alpha < 0.996f) {
            canvas.saveLayerAlpha(0f, 0f, picture.width.toFloat(), picture.height.toFloat(), (alpha * 255).toInt())
        }
        canvas.drawPicture(picture)
        canvas.restoreToCount(saved)
    }

    /** Draws what's in the air, in window pixels; true while there's more to come. */
    internal fun drawInto(canvas: android.graphics.Canvas): Boolean {
        val now = System.nanoTime()
        // what was typed, left where it was until its bubble takes over
        field?.let { drawPicture(canvas, it.picture, it.frame.left, it.frame.top, it.margin, 1f) }
        val iterator = dropping.iterator()
        while (iterator.hasNext()) {
            val gone = iterator.next()
            val t = (now - gone.droppedAt) / 1e9
            if (t >= 0.1) {
                iterator.remove()
                continue
            }
            drawPicture(canvas, gone.picture, gone.frame.left, gone.frame.top, gone.margin, 1f - SendFlightMath.EaseInOut.transform((t / 0.1).toFloat()))
        }
        for (flight in flights) {
            val t = (now - flight.startNanos) / 1e9
            val live = flight.coordinates.takeIf { it.isAttached }?.positionInWindow()?.also { flight.lastLive = it } ?: flight.lastLive
            val ride = flight.ride
            // where its row will be once the list is at its end: it stays on its row when the list goes elsewhere
            val anchorX = live.x
            val anchorY = live.y - (ride?.remaining ?: 0f) + flight.push * (ride?.fraction ?: 0f)
            val typed = flight.typed
            if (typed != null) {
                // the field turned bubble narrows to its side, then rises (iOS 5d533a44); what was typed is gone at once
                val across = SendFlightMath.left(t, SendFlightMath.ACROSS_RESPONSE, SendFlightMath.ACROSS_DAMPING)
                val dx = flight.across * across.toFloat()
                val dy = flight.up * SendFlightMath.left(t - SendFlightMath.UP_AFTER, SendFlightMath.UP_RESPONSE, flight.upDamping).toFloat()
                val left = anchorX + dx
                val top = anchorY + dy
                fillPaint.color = flight.fillColor
                canvas.drawRoundRect(
                    left, top, left + SendFlightMath.fillWidth(flight.width, flight.wide, across), top + flight.height,
                    flight.corner, flight.corner, fillPaint,
                )
                drawPicture(canvas, flight.picture, left, top, flight.margin, 1f)
            } else {
                val dy = flight.rise * SendFlightMath.left(t, 0.46, 0.76).toFloat()
                val scale = 1f - 0.28f * SendFlightMath.left(t, 0.42, 0.74).toFloat()
                drawPicture(
                    canvas, flight.picture, anchorX, anchorY + dy, flight.margin,
                    // a frame or two late, once its row has been measured and it starts from the right place (iOS fb6829bf)
                    SendFlightMath.fadeIn(t - SendFlightMath.RISE_FADE_AFTER, 0.16), scale, flight.width, flight.height,
                )
            }
        }
        val more = field != null || dropping.isNotEmpty() || flights.isNotEmpty()
        if (!more) removeLayerIfIdle()
        return more
    }
}
