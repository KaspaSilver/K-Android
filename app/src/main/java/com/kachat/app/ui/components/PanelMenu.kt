package com.kachat.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kachat.app.R
import com.kachat.app.ui.screens.LocalHubSectionHidden
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics

/**
 * An open panel menu, shared by its button ([panelMenuPress]: a title, a message's +) and the overlay that
 * draws it ([PanelMenuOverlay]). Hold it in `remember`: only the overlay follows it, so opening it redraws
 * nothing behind (iOS 1de489f0 `PanelMenu`).
 */
@Stable
class PanelMenu : PanelHolder {
    /** Below its button from the leading edge (a title), above it from the trailing one (a composer's +), or
     *  from the trailing one on whichever side has the room (a card's dots). */
    enum class Placement { BELOW, ABOVE, CARD }

    /** What an open panel asks, over its rows (Remove?): shown as they are, never read as markup (audit
     *  2026-12-05-2 L16). [warning]: orange, with a warning sign, under the note (Storage's sync trouble;
     *  iOS b4ca4a7b). [mustAnswer]: a pop-up, not a menu with a note: only one of its choices closes it, never a tap
     *  outside or Back (iOS f4e704f4, owner 2026-12-25). [amount]: large, between the two: what a payment moved (iOS
     *  12f86a71). */
    data class Question(
        val title: String, val note: String, val warning: String = "", val mustAnswer: Boolean = false, val amount: String = "",
    )

    internal var question by mutableStateOf<Question?>(null)

    internal var items by mutableStateOf<List<FloatingActionItem>>(emptyList())
    internal var selected by mutableStateOf<Int?>(null)
    internal var placement by mutableStateOf(Placement.BELOW)
    /** The button's place, in the window. */
    internal var buttonFrame by mutableStateOf(Rect.Zero)
    internal val panel = SlidePanelState()
    var isOpen by mutableStateOf(false)
        private set
    override val isPanelUp: Boolean get() = isOpen
    override val mustAnswer: Boolean get() = isOpen && question?.mustAnswer == true
    /** The rows a choice's own ([FloatingActionItem.next]) took the place of. */
    private var before by mutableStateOf<List<FloatingActionItem>?>(null)
    /** How often the open panel changed its rows: its new height eases in. */
    internal var steps by mutableIntStateOf(0)
        private set
    /** When it last did: the second tap of a double tap would land on whatever row came up there. */
    private var steppedAtMs: Long? = null

    internal fun open(
        items: List<FloatingActionItem>, selected: Int?, frame: Rect, placement: Placement, question: Question? = null,
        /** False for KaPost's own panels ([com.kachat.app.ui.screens.kaposts.KaPostPanelHost]), which aren't
         *  one of the app's one-at-a-time panels (iOS b4ca4a7b `KaPostPanel`). */
        takesTurn: Boolean = true,
    ) {
        // another panel is up: this one waits its turn (iOS b4ca4a7b, audit 2026-12-05-2 M11)
        if (takesTurn && !PanelPresence.claim(this)) return
        this.items = items
        this.question = question
        this.selected = selected
        this.placement = placement
        before = null
        steps = 0
        steppedAtMs = null
        buttonFrame = frame
        panel.highlighted = null
        isOpen = true
    }

    /** The button moved under an open panel (the keyboard going down): the panel follows it. */
    internal fun follow(frame: Rect) {
        if (isOpen && frame != buttonFrame) buttonFrame = frame
    }

    fun close() {
        panel.highlighted = null
        isOpen = false
        PanelPresence.release(this)
    }

    /** A tap outside, Back, or a finger let go away from it: a menu closes, a question that has to be answered stays
     *  (iOS f4e704f4). False: it stayed. */
    internal fun closeFromOutside(): Boolean {
        if (mustAnswer) return false
        close()
        return true
    }

    /** The screen's choices changed while the panel is up (a balance came in; iOS b4ca4a7b, audit
     *  2026-12-05-2 M10): the rows on show are drawn again from them, a choice's next step too. */
    fun refresh(newItems: List<FloatingActionItem>) {
        if (!isOpen || question != null) return
        if (before != null) {
            val back = items.firstOrNull { it.isBack } ?: return
            val next = newItems.firstOrNull { it.title == back.title }?.next ?: return
            before = newItems
            items = listOf(back) + next
        } else {
            items = newItems
        }
    }

    /** A choice, tapped or let go on (iOS 345a03c3 `PanelMenu.pick`): what it asks next takes the rows'
     *  place, or the panel closes and it happens. False: too soon after the rows changed. */
    internal fun pick(item: FloatingActionItem, nowMs: Long = System.nanoTime() / 1_000_000): Boolean {
        if (item.isDisabled) return false
        steppedAtMs?.let { if (nowMs - it <= 400) return false }
        val next = item.next
        when {
            item.isBack -> back(nowMs)
            next != null -> {
                before = items
                val back = FloatingActionItem(
                    item.title, Icons.AutoMirrored.Filled.KeyboardArrowLeft, item.nextNote,
                    showsHint = item.nextNote.isNotEmpty(), isBack = true,
                )
                stepTo(listOf(back) + next, nowMs)
            }
            else -> {
                close()
                item.action()
            }
        }
        return true
    }

    /** Back to the rows before these; false when there are none. */
    internal fun back(nowMs: Long = System.nanoTime() / 1_000_000): Boolean {
        val rows = before ?: return false
        before = null
        stepTo(rows, nowMs)
        return true
    }

    private fun stepTo(rows: List<FloatingActionItem>, nowMs: Long) {
        panel.highlighted = null
        steppedAtMs = nowMs
        steps += 1
        items = rows
    }
}

/**
 * Makes this the button of a [PanelMenu] (iOS 1de489f0 `panelMenuPress`): tap it and then a choice, or
 * hold it, slide to a choice and let go. The screen draws the panel over everything with
 * [PanelMenuOverlay]. [onOpen] runs first (the message box's keyboard going down).
 */
internal fun Modifier.panelMenuPress(
    menu: PanelMenu,
    placement: PanelMenu.Placement,
    /** The button's name for TalkBack, what's chosen now, and what a tap does. */
    label: String,
    state: String? = null,
    hint: String? = null,
    selected: Int? = null,
    /** Asked over the rows. A hold does nothing then: the answer is always a tap of its own. */
    question: PanelMenu.Question? = null,
    /** In a list: moving before it's held scrolls the list. */
    inList: Boolean = false,
    onOpen: () -> Unit = {},
    items: () -> List<FloatingActionItem>,
): Modifier = composed {
    val haptic = rememberHaptics()
    val slack = with(LocalDensity.current) { SlidePanelSlack.toPx() }
    val latestItems by rememberUpdatedState(items)
    val latestOnOpen by rememberUpdatedState(onOpen)
    val latestSelected by rememberUpdatedState(selected)
    val latestQuestion by rememberUpdatedState(question)
    var pressed by remember { mutableStateOf(false) }
    val frame = remember { arrayOf(Rect.Zero) }
    val alpha by animateFloatAsState(if (pressed) 0.6f else 1f, tween(120), label = "panelMenuPress")

    fun open() {
        if (menu.isOpen) return
        haptic(IosHaptic.IMPACT_LIGHT)
        latestOnOpen()
        menu.open(latestItems(), latestSelected, frame[0], placement, latestQuestion)
    }

    this
        .onGloballyPositioned {
            val at = it.positionInWindow()
            frame[0] = Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height)
            menu.follow(frame[0])
        }
        .clearAndSetSemantics {
            contentDescription = label
            if (state != null) stateDescription = state
            role = if (state != null) Role.DropdownList else Role.Button
            onClick(label = hint) { open(); true }
        }
        .tapOrSlide(
            onPressed = { pressed = it },
            onTap = { open() },
            onBeginSlide = { open(); true },
            onSlide = { if (menu.panel.slide(it, slack)) haptic(IosHaptic.SELECTION) },
            // On a choice it's picked; away from them all it closes; on the button the menu stays, to be tapped.
            onRelease = { point: Offset?, movedAway ->
                val item = point?.let { menu.panel.rowAt(it, slack) }?.let { menu.items.getOrNull(it) }
                if (item != null) {
                    if (menu.pick(item)) haptic(IosHaptic.IMPACT_LIGHT)
                } else if (movedAway) menu.closeFromOutside()
            },
            onEnd = { menu.panel.slide(null, slack) },
            holdOnly = inList || latestQuestion != null,
            mayHold = { latestQuestion == null },
            picksFrom = 16.dp,
        )
        .graphicsLayer { this.alpha = alpha }
}

/**
 * A [PanelMenu]'s button inside a scrolling list (Arcade > Chess's Play; iOS b4ca4a7b `panelMenuTap`, audit
 * 2026-12-05-2 M13): a tap, or a hold, opens the panel and a tap picks. No press gesture of its own, so a
 * scroll or a pull to refresh that starts on it is the list's.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun Modifier.panelMenuTap(
    menu: PanelMenu,
    placement: PanelMenu.Placement,
    /** The button's name for TalkBack. */
    label: String,
    items: () -> List<FloatingActionItem>,
): Modifier = composed {
    val haptic = rememberHaptics()
    val latestItems by rememberUpdatedState(items)
    val frame = remember { arrayOf(Rect.Zero) }

    fun open() {
        if (menu.isOpen) return
        haptic(IosHaptic.IMPACT_LIGHT)
        menu.open(latestItems(), null, frame[0], placement)
    }

    this
        .onGloballyPositioned {
            val at = it.positionInWindow()
            frame[0] = Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height)
            menu.follow(frame[0])
        }
        .clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick { open(); true }
        }
        .combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onLongClick = { open() },
            onClick = { open() },
        )
}

private val PanelMenuWidth = 236.dp

/** For rows with a line under their name. */
private val PanelMenuHintWidth = 310.dp

/** Draws a panel menu over the screen, growing out of its button (iOS 1de489f0 `PanelMenuOverlay`). Lay it
 *  over the whole screen. */
@Composable
fun PanelMenuOverlay(menu: PanelMenu, modifier: Modifier = Modifier) {
    val haptic = rememberHaptics()
    val density = LocalDensity.current
    val progress by animateFloatAsState(if (menu.isOpen) 1f else 0f, PanelSpring, label = "panelMenu")
    val hubHidden = LocalHubSectionHidden.current
    LaunchedEffect(hubHidden) { if (hubHidden) menu.close() }
    DisposableEffect(menu) { onDispose { menu.close() } }
    BackHandler(enabled = menu.isOpen) { if (!menu.back()) menu.closeFromOutside() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val closeLabel = stringResource(R.string.close)
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        if (!menu.isOpen && progress <= 0.01f) return@BoxWithConstraints
        // a tap outside closes it; for TalkBack it's one Close, read after the panel's rows (iOS b4ca4a7b,
        // audit 2026-12-05-2 L22: the open panel first; Back closes it too). Under a question that has to be answered it only
        // takes the tap, and TalkBack has no Close (iOS f4e704f4)
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = PANEL_DIM))
                .then(
                    if (menu.isOpen) Modifier
                        .clearAndSetSemantics {
                            if (!menu.mustAnswer) {
                                contentDescription = closeLabel
                                role = Role.Button
                                onClick { menu.closeFromOutside(); true }
                            }
                        }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { menu.closeFromOutside() } else Modifier.clearAndSetSemantics {}
                ),
        )
        val button = menu.buttonFrame
        val left = with(density) { (button.left - origin.x).toDp() }
        val right = with(density) { (button.right - origin.x).toDp() }
        val top = with(density) { (button.top - origin.y).toDp() }
        val bottom = with(density) { (button.bottom - origin.y).toDp() }
        val trailing = menu.placement != PanelMenu.Placement.BELOW
        val above = menu.placement == PanelMenu.Placement.ABOVE ||
            (menu.placement == PanelMenu.Placement.CARD && (top + bottom) / 2 > maxHeight * 0.55f)
        val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        val safeTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
        // from the button's outer edge: a composer's + and a card's dots are at the trailing one
        val fromRight = trailing && !rtl
        val width by animateDpAsState(
            if (menu.question != null || menu.items.any { it.showsHint }) PanelMenuHintWidth else PanelMenuWidth,
            if (menu.steps == 0) snap() else spring(dampingRatio = 0.9f, stiffness = 440f),
            label = "panelMenuWidth",
        )
        val x = (if (fromRight) right - width else left)
            .coerceIn(16.dp, maxOf(16.dp, maxWidth - width - 16.dp))
        val room = if (above) top - safeTop - 16.dp else maxHeight - bottom - 14.dp
        FloatingActionPanel(
            items = menu.items,
            onPick = { if (menu.pick(it)) haptic(IosHaptic.IMPACT_LIGHT) },
            width = width,
            step = menu.steps,
            state = menu.panel,
            selected = menu.selected,
            enabled = menu.isOpen,
            maxHeight = maxOf(120.dp, room),
            question = menu.question,
            modifier = Modifier
                .align(if (above) AbsoluteAlignment.BottomLeft else AbsoluteAlignment.TopLeft)
                .absoluteOffset(x = x, y = if (above) top - 8.dp - maxHeight else bottom.coerceAtLeast(0.dp) + 6.dp)
                .onGloballyPositioned(menu.panel::note)
                .semantics {
                    isTraversalGroup = true
                    traversalIndex = -1f
                }
                .graphicsLayer {
                    val scale = 0.4f + 0.6f * progress
                    scaleX = scale
                    scaleY = scale
                    alpha = progress.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(if (fromRight) 1f else 0f, if (above) 1f else 0f)
                },
        )
    }
}
