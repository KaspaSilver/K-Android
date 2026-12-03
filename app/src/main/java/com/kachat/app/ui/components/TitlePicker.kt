package com.kachat.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LargeTitleSize
import com.kachat.app.ui.screens.LocalHubSectionHidden
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics

/**
 * A title's open menu, shared by the title ([TitlePicker]) and the overlay that draws it
 * ([TitleMenuOverlay]). Hold it in `remember`: only the overlay follows it, so opening it redraws nothing
 * behind (iOS a512e744 `TitleMenu`).
 */
@Stable
class TitleMenu {
    internal var items by mutableStateOf<List<FloatingActionItem>>(emptyList())
    internal var selected by mutableStateOf<Int?>(null)
    internal var titleFrame by mutableStateOf(Rect.Zero)
    internal val panel = SlidePanelState()
    var isOpen by mutableStateOf(false)
        private set

    internal fun open(items: List<FloatingActionItem>, selected: Int, frame: Rect) {
        this.items = items
        this.selected = selected
        titleFrame = frame
        panel.highlighted = null
        isOpen = true
    }

    fun close() {
        panel.highlighted = null
        isOpen = false
    }
}

/**
 * A screen's title that is also its filter (iOS db9dc228 `TitlePicker`, owner 2026-12-02): tap it for a
 * menu of what to show, or hold it, slide to one and let go. The tab beside it names the one you're in.
 * Posts' feeds and the Chats list use it; it replaced their cycle buttons, which made you tap through the
 * ones in between. The menu is the action button's panel, never the system's (iOS a512e744): the screen
 * draws it over everything with [TitleMenuOverlay], sharing one [TitleMenu].
 */
@Composable
fun <T> TitlePicker(
    title: String,
    options: List<T>,
    selection: T,
    onSelect: (T) -> Unit,
    name: @Composable (T) -> String,
    icon: (T) -> ImageVector,
    menu: TitleMenu,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val slack = with(LocalDensity.current) { SlidePanelSlack.toPx() }
    val names = options.map { name(it) }
    val selectedIndex = options.indexOf(selection).coerceAtLeast(0)
    val selectedName = names.getOrElse(selectedIndex) { "" }
    val latestSelect by rememberUpdatedState(onSelect)
    val hint = stringResource(R.string.db9_choose_what_to_show)
    var pressed by remember { mutableStateOf(false) }
    val frame = remember { arrayOf(Rect.Zero) }
    val alpha by animateFloatAsState(if (pressed) 0.6f else 1f, tween(120), label = "titlePress")

    fun open() {
        if (menu.isOpen) return
        haptic(IosHaptic.IMPACT_LIGHT)
        menu.open(
            items = options.mapIndexed { index, option ->
                FloatingActionItem(names[index], icon(option)) { if (index != selectedIndex) latestSelect(option) }
            },
            selected = selectedIndex,
            frame = frame[0],
        )
    }

    fun pick(item: FloatingActionItem) {
        haptic(IosHaptic.IMPACT_LIGHT)
        menu.close()
        item.action()
    }

    Row(
        modifier = modifier
            .onGloballyPositioned {
                val at = it.positionInWindow()
                frame[0] = Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height)
            }
            .clearAndSetSemantics {
                contentDescription = title
                stateDescription = selectedName
                role = Role.DropdownList
                onClick(label = hint) { open(); true }
            }
            .tapOrSlide(
                onPressed = { pressed = it },
                onTap = { open() },
                onBeginSlide = { open(); true },
                onSlide = { if (menu.panel.slide(it, slack)) haptic(IosHaptic.SELECTION) },
                // On a choice it's picked; away from them all it closes; on the title the menu stays, to be tapped.
                onRelease = { point: Offset, movedAway ->
                    val item = menu.panel.rowAt(point, slack)?.let { menu.items.getOrNull(it) }
                    if (item != null) pick(item) else if (movedAway) menu.close()
                },
                onEnd = { menu.panel.slide(null, slack) },
            )
            .graphicsLayer { this.alpha = alpha },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = LargeTitleSize, maxLines = 1, softWrap = false)
            Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
        }
        Box(
            Modifier
                .clip(CircleShape)
                .background(KaspaTeal.copy(alpha = 0.15f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            KachatFitText(selectedName, color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, minScale = 0.75f)
        }
    }
}

private val TitleMenuWidth = 236.dp

/** Draws a title's menu over the screen, growing out of the title (iOS a512e744 `TitleMenuOverlay`). Lay it
 *  over the whole screen. */
@Composable
fun TitleMenuOverlay(menu: TitleMenu, modifier: Modifier = Modifier) {
    val haptic = rememberHaptics()
    val density = LocalDensity.current
    val progress by animateFloatAsState(if (menu.isOpen) 1f else 0f, PanelSpring, label = "titleMenu")
    val hubHidden = LocalHubSectionHidden.current
    LaunchedEffect(hubHidden) { if (hubHidden) menu.close() }
    DisposableEffect(menu) { onDispose { menu.close() } }
    BackHandler(enabled = menu.isOpen) { menu.close() }
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInWindow() }) {
        if (!menu.isOpen && progress <= 0.01f) return@BoxWithConstraints
        // a tap outside closes it
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = PANEL_DIM))
                .then(
                    if (menu.isOpen) Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { menu.close() } else Modifier
                ),
        )
        val x = with(density) { (menu.titleFrame.left - origin.x).toDp() }
            .coerceIn(16.dp, maxOf(16.dp, maxWidth - TitleMenuWidth - 16.dp))
        val y = with(density) { (menu.titleFrame.bottom - origin.y).toDp() }.coerceAtLeast(0.dp) + 6.dp
        FloatingActionPanel(
            items = menu.items,
            onPick = {
                haptic(IosHaptic.IMPACT_LIGHT)
                menu.close()
                it.action()
            },
            width = TitleMenuWidth,
            state = menu.panel,
            selected = menu.selected,
            enabled = menu.isOpen,
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .absoluteOffset(x = x, y = y)
                .onGloballyPositioned(menu.panel::note)
                .graphicsLayer {
                    val scale = 0.4f + 0.6f * progress
                    scaleX = scale
                    scaleY = scale
                    alpha = progress.coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0f, 0f)
                },
        )
    }
}
