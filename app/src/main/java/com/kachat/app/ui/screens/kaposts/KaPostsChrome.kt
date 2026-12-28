package com.kachat.app.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import com.kachat.app.ui.theme.IosSymbols
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors

/** A KaPost page's title, fixed above its scrolling content like the feed's (iOS
 *  `kaPostsFixedTitle`). */
@Composable
fun KaPostsFixedTitle(
    title: String,
    /** Something beside the title (Profile's account chip, iOS 8cb4c88e). */
    accessory: (@Composable () -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    androidx.compose.foundation.layout.Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
    ) {
        Text(
            text = title,
            color = colors.textPrimary,
            fontSize = LargeTitleSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        if (accessory != null) {
            androidx.compose.foundation.layout.Spacer(Modifier.width(12.dp))
            accessory()
        }
    }
    androidx.compose.material3.HorizontalDivider(color = colors.surfaceVariant)
}

/** Repost as-is, or quote it with your own words (iOS `RepostActionsSheet`). */
@Composable
fun RepostActionsSheet(
    isReposted: Boolean,
    onDismiss: () -> Unit,
    onRepost: () -> Unit,
    onQuote: () -> Unit,
) {
    ActionSheetContainer(
        title = if (isReposted) stringResource(R.string.kpui_reposted) else stringResource(R.string.kpui_repost),
        subtitle = null,
        onDismiss = onDismiss,
    ) {
        ActionSheetRow(
            icon = if (isReposted) Icons.AutoMirrored.Filled.Undo else Icons.Default.Repeat,
            title = if (isReposted) stringResource(R.string.kpui_undo_repost) else stringResource(R.string.kpui_repost),
            subtitle = if (isReposted) stringResource(R.string.kpui_removes_from_profile) else stringResource(R.string.kpui_shares_to_followers),
            tint = if (isReposted) LocalAppColors.current.danger else KaspaTeal,
        ) { onDismiss(); onRepost() }
        ActionSheetRow(
            icon = IosSymbols.QuoteBubble,
            title = stringResource(R.string.kpui_quote),
            subtitle = stringResource(R.string.kpui_adds_your_own_words),
        ) { onDismiss(); onQuote() }
    }
}

/**
 * The connection dot inside a [ToolbarGlassGroup] ([ownGlass] false: iOS 26 draws it as one
 * capsule with its neighbours) - KaPost's form of [ConnectionDotButton], which Public Chats'
 * screens call too. [ownGlass] has no default, so a call without it is KaChat's own dot.
 */
@Composable
internal fun ConnectionDotButton(onClick: () -> Unit, modifier: Modifier = Modifier, ownGlass: Boolean) =
    KaPostsConnectionDotButton(onClick = onClick, modifier = modifier, ownGlass = ownGlass)

/**
 * A slide back is never a tap (iOS f4e704f4, owner 2026-12-25). Android's own back gesture takes the finger from the app, but
 * one that starts just past the edge is left to it, and a finger that stays on the row it slid along counts as a tap there.
 * This only watches: lifting after a sideways slide is taken before the row, its quoted post or its card sees it. A finger
 * held first (Repost's menu, slid along to a choice) and one something else is following are left alone.
 */
fun Modifier.sidewaysSlideIsNoTap(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var isSlide = false
        while (true) {
            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) {
                if (isSlide) change.consume()
                break
            }
            val moved = change.position - down.position
            if (!isSlide && isSidewaysSlide(moved.x, moved.y, viewConfiguration.touchSlop)) {
                if (change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                isSlide = true
            }
            // something under the finger is following it (a row that scrolls sideways): its own to end
            val after = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
            if (after.isConsumed) break
        }
    }
}

/** Past the [slop] and more sideways than up or down. Pure. */
internal fun isSidewaysSlide(dx: Float, dy: Float, slop: Float): Boolean =
    kotlin.math.abs(dx) > slop && kotlin.math.abs(dx) > kotlin.math.abs(dy)
