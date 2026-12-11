package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.ui.AppTab
import com.kachat.app.ui.DockLayout
import com.kachat.app.ui.components.floatingPanelGlass
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import kotlinx.coroutines.delay

/** A finger holding a dock icon and sliding over its menu: Profile's saved accounts ([AccountMenu]; iOS a512e744
 *  `HubMenuState`). Kaspa Hub's own menu went with its hold (iOS 1c54aa68, owner 2026-12-10). */
@androidx.compose.runtime.Stable
class HubMenuSlide {
    internal val panel = com.kachat.app.ui.components.SlidePanelState()
    /** The row that finger was let go on: the menu opens its section and clears this. */
    internal var released by androidx.compose.runtime.mutableStateOf<Int?>(null)

    /** True when the finger landed on a new section. */
    fun slide(point: androidx.compose.ui.geometry.Offset?, slack: Float): Boolean = panel.slide(point, slack)

    /** Let go on a section: opened, and true. */
    fun release(point: androidx.compose.ui.geometry.Offset, slack: Float): Boolean {
        val row = panel.rowAt(point, slack)
        panel.highlighted = null
        released = row
        return row != null
    }
}

/**
 * Kaspa Hub's sections in the menu's order (iOS 09c9e601 `DockLayout.ordered`): the order saved in
 * Settings > Appearance > Kaspa Hub, any section not in it after, and alphabetical by the name
 * shown in the person's language until someone reorders (owner 2026-11-27), so a new section lands
 * where its name says. Every section, switched off ones too.
 */
@Composable
fun rememberOrderedHub(): List<AppTab> {
    val dockHub by DockLayout.hub.collectAsState()
    val savedOrder by DockLayout.order.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val locale = context.resources.configuration.locales[0]
    return remember(dockHub, savedOrder, context, locale) {
        val collator = java.text.Collator.getInstance(locale).apply { strength = java.text.Collator.SECONDARY }
        val alphabetical = dockHub.sortedWith { a, b -> collator.compare(context.getString(a.labelRes), context.getString(b.labelRes)) }
        DockLayout.ordered(alphabetical, savedOrder)
    }
}
