package com.kachat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.screens.LargeTitleSize
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/**
 * A screen's title that is also its filter (iOS db9dc228 `TitlePicker`, owner 2026-12-02): tap it for a
 * menu of what to show, or hold it, slide to one and let go. The tab beside it names the one you're in.
 * Posts' feeds and the Chats list use it; it replaced their cycle buttons, which made you tap through the
 * ones in between. The menu is the action button's panel, never the system's (iOS a512e744): the screen
 * draws it over everything with [PanelMenuOverlay], sharing one [PanelMenu].
 */
@Composable
fun <T> TitlePicker(
    title: String,
    options: List<T>,
    selection: T,
    onSelect: (T) -> Unit,
    name: @Composable (T) -> String,
    icon: (T) -> ImageVector,
    menu: PanelMenu,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val names = options.map { name(it) }
    val selectedIndex = options.indexOf(selection).coerceAtLeast(0)
    val selectedName = names.getOrElse(selectedIndex) { "" }
    val latestSelect by rememberUpdatedState(onSelect)
    val hint = stringResource(R.string.db9_choose_what_to_show)

    Row(
        modifier = modifier.panelMenuPress(
            menu = menu,
            placement = PanelMenu.Placement.BELOW,
            selected = selectedIndex,
            label = title,
            state = selectedName,
            hint = hint,
        ) {
            options.mapIndexed { index, option ->
                FloatingActionItem(names[index], icon(option)) { if (index != selectedIndex) latestSelect(option) }
            }
        },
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
