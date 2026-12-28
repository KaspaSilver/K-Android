package com.kachat.app.ui.components

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kachat.app.R
import com.kachat.app.services.ReceivedNotice
import com.kachat.app.ui.screens.ContactAvatar
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosShadow
import com.kachat.app.util.findFragmentActivity
import com.kachat.app.util.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.min

/** One at a time, in the order they came (iOS f4e704f4 `ReceivedBanner.show`). Not thread safe: its owner locks. */
internal class ReceivedBannerQueue<T : Any> {
    private val waiting = ArrayDeque<T>()

    /** The one on screen. */
    var up: T? = null
        private set

    fun show(item: T) {
        if (up == null) up = item else waiting.addLast(item)
    }

    /** [item] has gone: the next one's turn. Nothing when it isn't the one up (cleared meanwhile). */
    fun gone(item: T) {
        if (up === item) up = waiting.removeFirstOrNull()
    }

    fun clear() {
        waiting.clear()
        up = null
    }
}

/** The card's rules, in dp (iOS `ReceivedBannerCard`). */
internal object ReceivedBannerRules {
    /** How long it stays up: longer with a screen reader. */
    fun staysMs(withScreenReader: Boolean): Long = if (withScreenReader) 9_000L else 5_000L

    /** Where a finger [drag]ging it puts the card: it follows up, and barely gives downwards. */
    fun offset(drag: Float): Float = min(drag * 0.25f, 8f) + min(0f, drag)

    /** Let go at [drag], moving at [velocity] a second: swiped away, or back it goes. */
    fun dismisses(drag: Float, velocity: Float): Boolean = drag < -20f || drag + velocity * 0.25f < -60f
}

/**
 * Kaspa received while K is open: K's own banner, never the system's notification (iOS f4e704f4 `ReceivedBanner`, owner
 * 2026-12-25), for a chat's payment, a tip, and any of this account's addresses. [com.kachat.app.services.ReceivedNotices]
 * hands it over; [ReceivedBannerHost] draws it. In the background and when closed, the system's notification as before.
 */
object ReceivedBanner {
    /** [intent]: what the system's notification would have opened, so the tap goes the very same way. */
    internal class Item(val notice: ReceivedNotice, val intent: Intent)

    private val lock = Any()
    private val queue = ReceivedBannerQueue<Item>()
    private val _up = MutableStateFlow<Item?>(null)
    internal val up: StateFlow<Item?> = _up.asStateFlow()

    /** Signed in and in front: the one place that can draw it is there. */
    private var hosts = 0

    /** False when K isn't in front: the system's notification then. */
    fun show(notice: ReceivedNotice, intent: Intent): Boolean = synchronized(lock) {
        if (hosts == 0) return@synchronized false
        queue.show(Item(notice, intent))
        _up.value = queue.up
        true
    }

    internal fun gone(item: Item) {
        synchronized(lock) {
            queue.gone(item)
            _up.value = queue.up
        }
    }

    /** Log Out or an account switch: nothing of the last account's stays or follows. K left the front too: what's waiting is
     *  in Profile's bell, and would be old news when K is next opened. */
    fun clear() {
        synchronized(lock) {
            queue.clear()
            _up.value = null
        }
    }

    internal fun hostStarted() {
        synchronized(lock) { hosts += 1 }
    }

    internal fun hostStopped() {
        val left = synchronized(lock) {
            hosts = (hosts - 1).coerceAtLeast(0)
            hosts
        }
        if (left == 0) clear()
    }
}

/**
 * Draws [ReceivedBanner], from the signed-in shell. In a window of its own, put up as it's needed, so it lies over the
 * sheets and full-screen pages already open (each is a window too), and only as large as the banner, so the rest of the
 * screen keeps every touch.
 */
@Composable
fun ReceivedBannerHost() {
    val view = LocalView.current
    DisposableEffect(view) {
        val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
        var isStarted = false
        fun set(started: Boolean) {
            if (isStarted == started) return
            isStarted = started
            if (started) ReceivedBanner.hostStarted() else ReceivedBanner.hostStopped()
        }
        val observer = LifecycleEventObserver { source, _ -> set(source.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            set(false)
        }
    }
    val item by ReceivedBanner.up.collectAsState()
    val activity = LocalContext.current.findFragmentActivity()
    val shell = rememberCompositionContext()
    DisposableEffect(item, activity) {
        val shown = item
        val manager = activity?.windowManager
        if (shown == null || activity == null || manager == null) return@DisposableEffect onDispose { }
        val density = activity.resources.displayMetrics.density
        val insets = ViewCompat.getRootWindowInsets(view)
            ?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())
        val safeTop = maxOf((insets?.top ?: 0) / density, 8f)
        val content = ComposeView(activity).apply {
            setViewTreeLifecycleOwner(view.findViewTreeLifecycleOwner())
            setViewTreeSavedStateRegistryOwner(view.findViewTreeSavedStateRegistryOwner())
            setParentCompositionContext(shell)
            setContent {
                ReceivedBannerCard(shown.notice, topInset = safeTop) { opens ->
                    if (opens) runCatching { activity.startActivity(shown.intent) }
                    else ReceivedBanner.gone(shown)
                }
            }
        }
        val width = min(view.rootView.width.toFloat(), 480 * density).toInt().takeIf { it > 0 } ?: WindowManager.LayoutParams.MATCH_PARENT
        val params = WindowManager.LayoutParams(
            width, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // from the very top of the screen, behind the status bar: it slides in from above
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val added = runCatching { manager.addView(content, params) }.isSuccess
        if (!added) ReceivedBanner.gone(shown)
        onDispose { if (added) runCatching { manager.removeViewImmediate(content) } }
    }
}

/**
 * The card: who or what over the amount, in from above, away by itself or with a swipe up. [close] true right as it's
 * tapped, for what it opens, and false once it's off the screen, tapped or not.
 */
@Composable
private fun ReceivedBannerCard(notice: ReceivedNotice, topInset: Float, close: (opens: Boolean) -> Unit) {
    val colors = LocalAppColors.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val moves = remember { ValueAnimator.areAnimatorsEnabled() }
    /** 0 off the screen, 1 in place. */
    val arrival = remember { Animatable(0f) }
    var isLeaving by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val said = listOfNotNull(notice.title?.takeIf { it.isNotEmpty() }, notice.text).joinToString(", ")
    val hint = tr(R.string.s561_swipe_to_dismiss)

    fun leave() {
        if (isLeaving) return
        isLeaving = true
        scope.launch {
            arrival.animateTo(0f, tween(250, easing = FastOutLinearInEasing))
            close(false)
        }
    }

    LaunchedEffect(Unit) {
        @Suppress("DEPRECATION")
        view.announceForAccessibility(said)
        launch { arrival.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 350f)) }
        val reader = view.context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
        delay(ReceivedBannerRules.staysMs(reader))
        leave()
    }

    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                if (moves) translationY = -(size.height + 40.dp.toPx()) * (1f - arrival.value) else alpha = arrival.value.coerceIn(0f, 1f)
            }
            .pointerInput(Unit) {
                val tracker = VelocityTracker()
                fun back() {
                    scope.launch { androidx.compose.animation.core.animate(drag, 0f, animationSpec = spring(0.8f, 320f)) { value, _ -> drag = value } }
                }
                detectVerticalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onDragEnd = {
                        val velocity = tracker.calculateVelocity().y / density
                        if (ReceivedBannerRules.dismisses(drag, velocity)) leave() else back()
                    },
                    onDragCancel = { back() },
                ) { change, amount ->
                    change.consume()
                    drag += amount / density
                    tracker.addPosition(change.uptimeMillis, Offset(0f, drag * density))
                }
            }
            // room below for its shadow, and for the little it gives downwards
            .padding(start = 10.dp, end = 10.dp, top = topInset.dp, bottom = 22.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationY = ReceivedBannerRules.offset(drag).dp.toPx() }
                .iosShadow(24.dp, Color.Black.copy(alpha = 0.25f), 14.dp, 6.dp)
                .clip(shape)
                // `.regularMaterial`: a solid stand-in, as the app's toast has
                .background(if (colors.isDark) Color(0xF2262628) else Color(0xF2FAFAFA))
                .border(1.dp, colors.accent.copy(alpha = 0.45f), shape)
                .clickable(role = Role.Button) {
                    if (isLeaving) return@clickable
                    leave()
                    close(true)
                }
                .semantics(mergeDescendants = true) {
                    contentDescription = "$said. $hint"
                    dismiss(hint) { leave(); true }
                }
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            if (notice.person != null) {
                ContactAvatar(imageUrl = null, fallbackText = notice.title.orEmpty(), size = 42.dp, address = notice.person)
            } else {
                Image(
                    painterResource(R.drawable.ic_kaspa_logo), contentDescription = null,
                    contentScale = ContentScale.Fit, modifier = Modifier.size(42.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                notice.title?.takeIf { it.isNotEmpty() }?.let {
                    Text(it, color = colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(notice.text, color = colors.textPrimary, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
