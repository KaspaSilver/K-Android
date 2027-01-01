package com.kachat.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a payment moved, in its pop-up (iOS `.title`). */
private val PanelAmountSize = 28.sp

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
    /** A picture in place of the icon (the Kaspa logo). */
    @DrawableRes val image: Int? = null,
    /** Drawn in place of the icon, 34 dp: a token's own logo, or the Kaspa and kUSDT logos together on Send (iOS
     *  7d3fc478 `FloatingActionMenu.Item.token` / `showsAssetLogos`). */
    val leading: (@Composable () -> Unit)? = null,
    /** Chess' own icon, as in Arcade, in place of [icon] (iOS 345a03c3 `isChess`). */
    val isChess: Boolean = false,
    /** Shows [hint] as a line under the name. */
    val showsHint: Boolean = false,
    /** What it asks next, in the same panel (a [PanelMenu]'s only): picked, these take the rows' place
     *  under its name, which goes back (iOS 345a03c3 `FloatingActionMenu.Item.next`). */
    val next: List<FloatingActionItem>? = null,
    /** A line under its name there. */
    val nextNote: String = "",
    /** The row that goes back from those. */
    val isBack: Boolean = false,
    /** Dimmed and can't be picked: shown so it's plain the choice exists (Manage Name's; iOS b4ca4a7b,
     *  audit 2026-12-05-2 L20). */
    val isDisabled: Boolean = false,
    val action: () -> Unit = {},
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

/** How a panel fits more choices than its room takes (iOS 1de489f0 `FloatingActionPanel.maxHeight`): the
 *  rows close up, then the list scrolls. Pure, for tests. */
internal object PanelFit {
    /** A row's padding above and below, and whether the rows scroll. */
    data class Fit(val rowPadding: Float, val scrolls: Boolean, val nameLines: Int = 1)

    /** The text size from which names take two lines (iOS's accessibility sizes shrink a name to 0.7 before that; Android's
     *  is cut short instead). */
    const val LARGE_TEXT = 1.3f

    /** [content] is a row's height without its padding; everything in dp. */
    fun height(rows: Int, dividers: Int, content: Float, rowPadding: Float): Float =
        // 6 at each end, 2 between every two of them, and a divider's 0.5 line in its 4 and 4
        12f + rows * (content + 2 * rowPadding) + dividers * 8.5f + (rows + dividers + 1) * 2f

    /** [hints] is what the lines under the names add to the rows; [wholeNames] the same with the names on up to two lines,
     *  null at the ordinary text sizes. */
    fun of(rows: Int, dividers: Int, content: Float, room: Float, hints: Float = 0f, wholeNames: Float? = null): Fit = when {
        // whole names at the largest text, but never at the cost of a choice below the edge (iOS 38e3570e, audit 2026-12-28 M15)
        wholeNames != null && height(rows, dividers, content, 7f) + wholeNames <= room -> Fit(7f, scrolls = false, nameLines = 2)
        height(rows, dividers, content, 7f) + hints <= room -> Fit(7f, scrolls = false)
        height(rows, dividers, content, 2f) + hints <= room -> Fit(2f, scrolls = false)
        else -> Fit(4f, scrolls = true)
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
 * ([FloatingActionMenu]), a title's and a message's + ([PanelMenuOverlay]) and a held chat's or pin's. [state] notes each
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
    /** With more choices than fit in it, the rows close up, then the list scrolls. */
    maxHeight: Dp? = null,
    /** For one whose rows can change while it's open ([FloatingActionItem.next]), how often they have: the
     *  new ones fade in and its height eases to theirs. */
    step: Int? = null,
    /** A warning under the choices. */
    warning: String = "",
    /** What the choices answer, over them. */
    question: PanelMenu.Question? = null,
) {
    val colors = LocalAppColors.current
    val rowsShown = remember(step) { Animatable(if (step == null || step == 0) 1f else 0f) }
    LaunchedEffect(rowsShown) { if (rowsShown.value < 1f) rowsShown.animateTo(1f, tween(180, delayMillis = 60)) }
    // rows that went away aren't under a finger any more
    SideEffect { state.rows.keys.retainAll { it < items.size } }
    val backLabel = stringResource(com.kachat.app.R.string.back)
    // the icon's 34, or the name's line when large text makes it taller
    val rowContent = maxOf(34f, with(LocalDensity.current) { 22.sp.toDp().value })
    val hints = (if (maxHeight != null && items.any { it.showsHint }) hintHeights(items, width, rowContent) else 0f) +
        (if (maxHeight != null) asideHeights(question, warning, width) else 0f)
    val wholeNames = if (maxHeight != null && LocalDensity.current.fontScale >= PanelFit.LARGE_TEXT) {
        hintHeights(items, width, rowContent, nameLines = 2) + asideHeights(question, warning, width)
    } else null
    val fit = maxHeight?.let { PanelFit.of(items.size, items.count { item -> item.startsGroup }, rowContent, it.value, hints, wholeNames) }
    val rowPadding = (fit?.rowPadding ?: 7f).dp
    val scroll = rememberScrollState()
    SideEffect { state.scrolled = { if (fit?.scrolls == true) scroll.value.toFloat() else 0f } }
    Column(
        // no padding here: a row's place in the column is its place in the panel
        modifier = modifier
            .width(width)
            .then(if (maxHeight != null) Modifier.heightIn(max = maxHeight) else Modifier)
            .floatingPanelGlass()
            .then(if (step != null) Modifier.animateContentSize(spring(dampingRatio = 0.9f, stiffness = 440f)) else Modifier)
            .then(if (fit?.scrolls == true) Modifier.verticalScroll(scroll) else Modifier),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Spacer(Modifier.height(6.dp))
        if (question != null) {
            Column(
                Modifier.padding(horizontal = 18.dp, vertical = 6.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    question.title, color = colors.textPrimary, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                // one line, shrinking to half before it's cut
                if (question.amount.isNotEmpty()) com.kachat.app.ui.screens.KachatFitText(
                    question.amount, color = colors.textPrimary, fontSize = PanelAmountSize, fontWeight = FontWeight.Bold,
                    fontFamily = com.kachat.app.ui.theme.IosRoundedFontFamily, minScale = 0.5f,
                )
                if (question.note.isNotEmpty()) Text(question.note, color = colors.textSecondary, fontSize = 13.sp, lineHeight = 18.sp)
                // orange, with a warning sign, under the note (Storage's sync trouble; iOS b4ca4a7b, L20)
                if (question.warning.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = PanelWarning, modifier = Modifier.padding(top = 1.dp).size(15.dp))
                        Text(question.warning, color = PanelWarning, fontSize = 13.sp, lineHeight = 18.sp)
                    }
                }
            }
            PanelDivider()
        }
        items.forEachIndexed { index, item ->
            // a step's rows are new ones: each notes its place again
            key(step, index) {
            val tint = if (item.isDestructive) colors.danger else KaspaTeal
            if (item.startsGroup) PanelDivider()
            Row(
                modifier = Modifier
                    .onGloballyPositioned { coordinates ->
                        val top = coordinates.positionInParent().y
                        state.rows[index] = top..(top + coordinates.size.height)
                    }
                    .graphicsLayer { alpha = rowsShown.value * (if (item.isDisabled) 0.4f else 1f) }
                    .padding(horizontal = 6.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(tint.copy(alpha = if (state.highlighted == index && !item.isDisabled) 0.22f else 0f))
                    .clickable(enabled = enabled && !item.isDisabled, role = Role.Button, onClickLabel = item.hint.ifEmpty { null }) { onPick(item) }
                    .semantics {
                        if (selected != null) this.selected = selected == index
                        if (item.isBack) contentDescription = backLabel
                    }
                    .padding(horizontal = 10.dp, vertical = rowPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (item.leading != null) {
                    Box(Modifier.size(34.dp)) { item.leading.invoke() }
                } else if (item.image != null) {
                    Image(painterResource(item.image), contentDescription = null, modifier = Modifier.size(34.dp))
                } else {
                    Box(
                        Modifier.size(34.dp).clip(CircleShape).background(tint.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (item.isChess) {
                            Icon(
                                com.kachat.app.ui.screens.chess.chessTabIconPainter(), contentDescription = null, tint = tint,
                                modifier = com.kachat.app.ui.screens.chess.chessTabIconModifier(20.dp),
                            )
                        } else {
                            val symbol = remember(item.icon) { iosMenuSymbol(item.icon) }
                            // Material's glyphs keep a margin inside their box that the drawn ones don't
                            Icon(symbol, contentDescription = null, tint = tint, modifier = Modifier.size(if ('.' in symbol.name) 22.dp else 20.dp))
                        }
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        item.title,
                        color = if (item.isDestructive) colors.danger else colors.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = fit?.nameLines ?: 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.showsHint && item.hint.isNotEmpty()) {
                        Text(item.hint, color = colors.textSecondary, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                }
                if (selected == index) {
                    Icon(Icons.Default.Check, contentDescription = null, tint = KaspaTeal, modifier = Modifier.padding(end = 4.dp).size(18.dp))
                }
            }
            }
        }
        if (warning.isNotEmpty()) {
            PanelDivider()
            Row(
                Modifier.padding(horizontal = 18.dp, vertical = 6.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Default.Warning, contentDescription = null, tint = PanelWarning, modifier = Modifier.size(15.dp))
                Text(warning, color = PanelWarning, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

/** iOS `.orange`. */
private val PanelWarning = Color(0xFFFF9F0A)

@Composable
private fun PanelDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        // the system separator, as iOS's `Divider()`
        color = LocalAppColors.current.divider,
        thickness = 0.5.dp,
    )
}

/** What a question over the choices and a warning under them add to a panel [width] wide, in dp. */
@Composable
private fun asideHeights(question: PanelMenu.Question?, warning: String, width: Dp): Float {
    if (question == null && warning.isEmpty()) return 0f
    val measurer = rememberTextMeasurer()
    return with(LocalDensity.current) {
        fun height(text: String, style: TextStyle, room: Dp): Float =
            measurer.measure(text, style, constraints = Constraints(maxWidth = room.roundToPx().coerceAtLeast(1))).size.height.toDp().value
        var sum = 0f
        // each: its 6 and 6, its divider's 8.5, and the 2 around both
        if (question != null) {
            sum += 12f + 8.5f + 4f + height(question.title, TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold), width - 36.dp)
            if (question.amount.isNotEmpty()) sum += 4f + measurer.measure(
                question.amount, TextStyle(fontSize = PanelAmountSize, fontWeight = FontWeight.Bold, fontFamily = com.kachat.app.ui.theme.IosRoundedFontFamily),
                maxLines = 1,
            ).size.height.toDp().value
            if (question.note.isNotEmpty()) sum += 4f + height(question.note, TextStyle(fontSize = 13.sp, lineHeight = 18.sp), width - 36.dp)
            if (question.warning.isNotEmpty()) sum += 4f + height(question.warning, TextStyle(fontSize = 13.sp, lineHeight = 18.sp), width - 57.dp)
        }
        if (warning.isNotEmpty()) {
            sum += 12f + 8.5f + 4f + height(warning, TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold), width - 57.dp)
        }
        sum
    }
}

/** What the lines under the names add to a panel [width] wide, in dp, over rows [rowContent] tall. */
@Composable
private fun hintHeights(items: List<FloatingActionItem>, width: Dp, rowContent: Float, nameLines: Int = 1): Float {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return with(density) {
        // the row's 6 and 10 at each side, the icon's 34 and the 12 after it
        val room = (width - 78.dp).roundToPx().coerceAtLeast(1)
        val style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
        val nameStyle = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium)
        items.fold(0f) { sum, item ->
            val hasHint = item.showsHint && item.hint.isNotEmpty()
            val names = if (nameLines == 1) 1 else measurer.measure(item.title, nameStyle, maxLines = nameLines, constraints = Constraints(maxWidth = room)).lineCount
            if (!hasHint && names == 1) return@fold sum
            val lines = if (hasHint) measurer.measure(item.hint, style, constraints = Constraints(maxWidth = room)).lineCount else 0
            sum + maxOf(0f, 24.sp.toDp().value * names + (if (hasHint) 1f else 0f) + 16.sp.toDp().value * lines - rowContent)
        }
    }
}

/**
 * One gesture for a tap and for hold-and-slide (iOS `FloatingActionMenu.press`, `TitlePicker.press`,
 * `HubHoldRecognizer`): let go quickly and it's [onTap]; held a moment, or moved, [onBeginSlide] opens
 * the panel under the finger, [onSlide] follows it and [onRelease] says where it was let go, and whether
 * that's away from where it went down. Points are the window's, and so is how far it moved: the button
 * can move under the finger (the keyboard going down).
 */
internal fun Modifier.tapOrSlide(
    onPressed: (Boolean) -> Unit = {},
    onTap: () -> Unit,
    /** False: the screen handled the press another way, and nothing more happens with it. */
    onBeginSlide: () -> Boolean,
    /** Null until the finger has moved [picksFrom]: a panel can come to rest under it. */
    onSlide: (Offset?) -> Unit,
    onRelease: (point: Offset?, movedAway: Boolean) -> Unit,
    /** However the press ended, a cancelled one included. */
    onEnd: () -> Unit = {},
    /** Only a finger heading up begins sliding by moving (the dock); sideways gives the press up. */
    upOnly: Boolean = false,
    /** Only holding still begins sliding: moving before that scrolls the list the button is in. */
    holdOnly: Boolean = false,
    /** False: a hold is only a slow tap. Asked as the finger goes down. */
    mayHold: () -> Boolean = { true },
    picksFrom: Dp = 0.dp,
): Modifier = composed {
    val pressed by rememberUpdatedState(onPressed)
    val tap by rememberUpdatedState(onTap)
    val begin by rememberUpdatedState(onBeginSlide)
    val slide by rememberUpdatedState(onSlide)
    val release by rememberUpdatedState(onRelease)
    val end by rememberUpdatedState(onEnd)
    val holds by rememberUpdatedState(mayHold)
    val origin = remember { arrayOf(Offset.Zero) }
    this
        .onGloballyPositioned { origin[0] = it.positionInWindow() }
        .pointerInput(upOnly, holdOnly) {
            coroutineScope {
                val gestureScope = this
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val originAtDown = origin[0]
                    val from = originAtDown + down.position
                    val minimum = picksFrom.toPx()
                    pressed(true)
                    var sliding = false
                    var handled = false
                    fun beginSliding() {
                        if (sliding || handled) return
                        if (begin()) sliding = true else handled = true
                    }
                    val hold = if (holds()) gestureScope.launch {
                        delay(220)
                        beginSliding()
                    } else null
                    try {
                        var position = from
                        var released = false
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            position = origin[0] + change.position
                            if (change.changedToUpIgnoreConsumed()) {
                                // consumed by someone else: the press was taken away
                                released = !change.isConsumed
                                change.consume()
                                break
                            }
                            val moved = change.position - down.position + (origin[0] - originAtDown)
                            if (holdOnly && !sliding) {
                                // the list's, not the button's
                                if (change.isConsumed || moved.getDistance() > viewConfiguration.touchSlop) break
                                continue
                            }
                            if (!sliding && moved.getDistance() > 10.dp.toPx()) {
                                if (upOnly && !(moved.y < 0f && -moved.y > kotlin.math.abs(moved.x))) break
                                beginSliding()
                            }
                            if (sliding) slide(position.takeIf { moved.getDistance() >= minimum })
                            change.consume()
                        }
                        hold?.cancel()
                        if (released && !handled) {
                            val distance = (position - from).getDistance()
                            if (!sliding) tap()
                            else release(position.takeIf { distance >= minimum }, distance > 40.dp.toPx())
                        }
                    } finally {
                        hold?.cancel()
                        pressed(false)
                        end()
                    }
                }
            }
        }
}
