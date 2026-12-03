package com.kachat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** One choice in an action button's, a title's or a held chat's panel (iOS `FloatingActionMenu.Item`). */
class FloatingActionItem(
    val title: String,
    val icon: ImageVector,
    /** What it does, for TalkBack. */
    val hint: String = "",
    /** A line above it, setting it apart from the ones before. */
    val startsGroup: Boolean = false,
    /** Red, as Delete. */
    val isDestructive: Boolean = false,
    val action: () -> Unit,
)

/** Where a sliding finger is over a panel (iOS `FloatingActionMenu.item(at:)`). Pure, for tests. */
internal object SlidePanelMath {
    /**
     * The row under [point], or null. [panel] is where the panel rests when open and [rows] are each
     * row's top and bottom in it. A little wide of the panel counts too ([slack]), so a thumb sliding
     * up its edge doesn't miss.
     */
    fun rowAt(
        point: Offset,
        panel: Rect,
        rows: Map<Int, ClosedFloatingPointRange<Float>>,
        slack: Float,
        /** How far its rows are scrolled up (Kaspa Hub's menu). */
        scrolled: Float = 0f,
    ): Int? {
        if (panel.isEmpty || point.x <= panel.left - slack || point.x >= panel.right + slack) return null
        val y = point.y - panel.top
        if (y < 0f || y > panel.height) return null
        val inRows = y + scrolled
        return rows.entries.firstOrNull { inRows >= it.value.start - 1f && inRows <= it.value.endInclusive + 1f }?.key
    }
}

/**
 * A panel's place in the window and its rows' in it, for a finger sliding over them. [highlighted] is
 * the row under that finger. Plain fields for the measures: a finger reads them, nothing draws them.
 */
@Stable
class SlidePanelState {
    var highlighted by mutableStateOf<Int?>(null)
    internal var panel: Rect = Rect.Zero
    internal val rows = HashMap<Int, ClosedFloatingPointRange<Float>>()
    /** How far the rows are scrolled up, for a panel that scrolls. */
    internal var scrolled: () -> Float = { 0f }

    /** The row under a point of the window, or null. */
    fun rowAt(point: Offset, slack: Float): Int? = SlidePanelMath.rowAt(point, panel, rows, slack, scrolled())

    /** Moves the highlight to the row under [point] (null: none); true when it landed on a new one. */
    fun slide(point: Offset?, slack: Float): Boolean {
        val under = point?.let { rowAt(it, slack) }
        if (under == highlighted) return false
        highlighted = under
        return under != null
    }

    /** Put on the panel before any scaling, so opening doesn't skew what it measures. */
    internal fun note(coordinates: LayoutCoordinates) {
        val at = coordinates.positionInWindow()
        panel = Rect(at.x, at.y, at.x + coordinates.size.width, at.y + coordinates.size.height)
    }
}

/** How wide of a panel a sliding finger still counts. */
internal val SlidePanelSlack = 24.dp

/** The panels' glass: the action button's look everywhere, never the system's menu (owner, 2026-12-02). */
@Composable
fun Modifier.floatingPanelGlass(corner: Dp = 24.dp): Modifier {
    val shape = RoundedCornerShape(corner)
    return this
        .shadow(18.dp, shape, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.25f))
        .clip(shape)
        .background(com.kachat.app.ui.screens.toolbarGlassFill().copy(alpha = 0.94f).compositeOver(LocalAppColors.current.background))
        .border(0.8.dp, com.kachat.app.ui.screens.toolbarGlassEdge(), shape)
}

/**
 * The panel of choices itself (iOS a512e744 `FloatingActionPanel`): an action button's
 * ([FloatingActionMenu]), a title's ([TitleMenuOverlay]) and a held chat's or pin's. [state] notes each
 * row's place, for a finger sliding over them. Put `onGloballyPositioned(state::note)` on it before any
 * scaling.
 */
@Composable
fun FloatingActionPanel(
    items: List<FloatingActionItem>,
    onPick: (FloatingActionItem) -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 220.dp,
    state: SlidePanelState = remember { SlidePanelState() },
    /** The choice already in effect, with a check. */
    selected: Int? = null,
    /** False while it closes: it takes no more taps. */
    enabled: Boolean = true,
) {
    val colors = LocalAppColors.current
    Column(
        // no padding here: a row's place in the column is its place in the panel
        modifier = modifier.width(width).floatingPanelGlass(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        items.forEachIndexed { index, item ->
            val tint = if (item.isDestructive) colors.danger else KaspaTeal
            if (item.startsGroup) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    color = colors.textTertiary.copy(alpha = 0.5f),
                )
            }
            Row(
                modifier = Modifier
                    .onGloballyPositioned { coordinates ->
                        val top = coordinates.positionInParent().y
                        state.rows[index] = top..(top + coordinates.size.height)
                    }
                    .padding(horizontal = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(tint.copy(alpha = if (state.highlighted == index) 0.22f else 0f))
                    .clickable(enabled = enabled, role = Role.Button, onClickLabel = item.hint.ifEmpty { null }) { onPick(item) }
                    .semantics { if (selected != null) this.selected = selected == index }
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
                }
                Text(
                    item.title,
                    color = if (item.isDestructive) colors.danger else colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (selected == index) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = KaspaTeal, modifier = Modifier.padding(end = 4.dp).size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/**
 * One gesture for a tap and for hold-and-slide (iOS `FloatingActionMenu.press`, `TitlePicker.press`,
 * `HubHoldRecognizer`): let go quickly and it's [onTap]; held a moment, or moved, [onBeginSlide] opens
 * the panel under the finger, [onSlide] follows it and [onRelease] says where it was let go, and whether
 * that's away from where it went down. Points are the window's.
 */
internal fun Modifier.tapOrSlide(
    onPressed: (Boolean) -> Unit = {},
    onTap: () -> Unit,
    /** False: the screen handled the press another way, and nothing more happens with it. */
    onBeginSlide: () -> Boolean,
    onSlide: (Offset) -> Unit,
    onRelease: (point: Offset, movedAway: Boolean) -> Unit,
    /** However the press ended, a cancelled one included. */
    onEnd: () -> Unit = {},
    /** Only a finger heading up begins sliding by moving (the dock); sideways gives the press up. */
    upOnly: Boolean = false,
): Modifier = composed {
    val pressed by rememberUpdatedState(onPressed)
    val tap by rememberUpdatedState(onTap)
    val begin by rememberUpdatedState(onBeginSlide)
    val slide by rememberUpdatedState(onSlide)
    val release by rememberUpdatedState(onRelease)
    val end by rememberUpdatedState(onEnd)
    val origin = remember { arrayOf(Offset.Zero) }
    this
        .onGloballyPositioned { origin[0] = it.positionInWindow() }
        .pointerInput(upOnly) {
            coroutineScope {
                val gestureScope = this
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed(true)
                    var sliding = false
                    var handled = false
                    fun beginSliding() {
                        if (sliding || handled) return
                        if (begin()) sliding = true else handled = true
                    }
                    val hold = gestureScope.launch {
                        delay(220)
                        beginSliding()
                    }
                    try {
                        var position = down.position
                        var released = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            position = change.position
                            if (change.changedToUpIgnoreConsumed()) {
                                // consumed by someone else: the press was taken away
                                released = !change.isConsumed
                                change.consume()
                                break
                            }
                            val moved = position - down.position
                            if (!sliding && moved.getDistance() > 10.dp.toPx()) {
                                if (upOnly && !(moved.y < 0f && -moved.y > kotlin.math.abs(moved.x))) break
                                beginSliding()
                            }
                            if (sliding) slide(origin[0] + position)
                            change.consume()
                        }
                        hold.cancel()
                        if (released && !handled) {
                            if (!sliding) tap()
                            else release(origin[0] + position, (position - down.position).getDistance() > 40.dp.toPx())
                        }
                    } finally {
                        hold.cancel()
                        pressed(false)
                        end()
                    }
                }
            }
        }
}
