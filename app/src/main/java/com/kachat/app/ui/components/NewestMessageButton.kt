package com.kachat.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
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
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal object NewestMessage {
    /** How long the newest message is off the screen, or back on it, before that counts (iOS `bottomAnchorVisibilityWorkItem`):
     *  the keyboard coming up hides it for a frame or two. */
    const val SETTLE_MS = 100L
    private const val FOLLOWING_MS = 800L

    /** Whether the list goes down to a message that came: [pastEnd] is how far the end of the newest one before it lies under the
     *  visible end, null when it's off the screen (iOS `shouldAutoScrollForArrival`, `isNearBottomOfContent`). */
    fun followsArrival(pastEnd: Int?, near: Int, sinceLastFollowMs: Long): Boolean =
        sinceLastFollowMs in 0 until FOLLOWING_MS || (pastEnd != null && pastEnd <= near)
}

/** Whether the row at [lastIndex], the newest message, has left the screen (iOS `!isBottomAnchorVisible`). */
@Composable
internal fun newestIsOffScreen(state: LazyListState, lastIndex: Int): Boolean {
    val last by rememberUpdatedState(lastIndex)
    var offScreen by remember(state) { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { state.layoutInfo.visibleItemsInfo.lastOrNull()?.let { it.index < last } }
            .collectLatest { gone ->
                if (gone == null || gone == offScreen) return@collectLatest
                delay(NewestMessage.SETTLE_MS)
                offScreen = gone
            }
    }
    return offScreen
}

/**
 * Back down to the newest message, in every kind of chat (iOS `scrollToBottomButton`): a 36 disc of regularMaterial with a soft
 * shadow, holding chevron.down 14 semibold in the label colour. [newMessages]: how many came meanwhile, black on the accent at
 * its corner (1:1 chats).
 */
@Composable
internal fun NewestMessageButton(modifier: Modifier = Modifier, newMessages: Int = 0, onClick: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    val label = stringResource(R.string.s57_newest_message)
    val shown = minOf(newMessages, 99)
    val unread = if (shown > 0) stringResource(R.string.s57_unread_n, shown) else ""
    val go = {
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onClick()
    }
    Box(
        modifier.clearAndSetSemantics {
            contentDescription = label
            if (unread.isNotEmpty()) stateDescription = unread
            role = Role.Button
            onClick { go(); true }
        },
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp).iosGlass(cornerRadius = 18.dp).clip(CircleShape).clickable(onClick = go),
        ) { NewestChevron() }
        if (shown > 0) {
            Text(
                "$shown", color = Color.Black, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-6).dp)
                    .background(KaspaTeal, CircleShape).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** SF Symbols' chevron.down at 14 semibold in the label colour, drawn as a thin open chevron -
 *  the Material arrow carries padding iOS's glyph does not. */
@Composable
private fun NewestChevron() {
    val color = LocalAppColors.current.textPrimary
    androidx.compose.foundation.Canvas(modifier = Modifier.size(width = 14.dp, height = 8.dp)) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2f
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(inset, inset)
            lineTo(size.width / 2f, size.height - inset)
            lineTo(size.width - inset, inset)
        }
        drawPath(
            path,
            color = color,
            style = androidx.compose.ui.graphics.drawscope.Stroke(
                width = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                join = androidx.compose.ui.graphics.StrokeJoin.Round,
            ),
        )
    }
}
