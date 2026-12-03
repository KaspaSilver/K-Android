package com.kachat.app.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.publicchats.PublicChatLink
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics

/**
 * A public chat room's link (`kachat.app/broadcast/<room>`) drawn in a post and its composer (iOS
 * 709ab132 `PublicRoomLinkCard`, owner 2026-12-02), in the same card style as [KaspaHubLinkCard]: the
 * room's name and Join, or Open once it's in your Public Chats. A room not in your list is asked
 * about before it's added ([PublicChatLinkRouter]). Holding it opens a half sheet of tiles (Copy Link,
 * Open). Chats draw the same link as their internal link card ([KaChatInternalLinkCard]).
 *
 * [interactive] false is the composer's preview: drawn the same, but nothing opens or copies, so a
 * tap there can't leave the post being written.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PublicRoomLinkCard(channel: String, modifier: Modifier = Modifier, interactive: Boolean = true) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptics()
    var showsActions by remember { mutableStateOf(false) }
    val listed = remember(channel) { PublicChatLinkRouter.listedFlow(context, channel) }
    val isJoined by listed.collectAsState(initial = false)
    val shape = RoundedCornerShape(16.dp)
    val copyLabel = stringResource(R.string.copy_link)
    val actionLabel = stringResource(if (isJoined) R.string.kp55_open else R.string.pc_join)
    fun open() {
        haptic(IosHaptic.IMPACT_LIGHT)
        openKaChatLink(context, KaChatLinkRef.PublicChatRoom(channel))
    }
    fun copyLink() {
        clipboard.setText(AnnotatedString(PublicChatLink.webUrl(channel)))
        haptic(IosHaptic.SUCCESS)
    }

    val base = modifier
        .fillMaxWidth()
        .clip(shape)
        .background(KaspaTeal.copy(alpha = 0.08f))
        .border(1.dp, KaspaTeal.copy(alpha = 0.35f), shape)
    val gestures = if (interactive) {
        base
            .combinedClickable(
                role = Role.Button,
                onClickLabel = actionLabel,
                onLongClick = {
                    haptic(IosHaptic.IMPACT_MEDIUM)
                    showsActions = true
                },
                onClick = { if (!showsActions) open() },
            )
            .semantics(mergeDescendants = true) {
                customActions = listOf(CustomAccessibilityAction(copyLabel) { copyLink(); true })
            }
    } else {
        base.semantics(mergeDescendants = true) {}
    }

    Row(
        // the composer's preview has its remove button in the top right corner
        modifier = gestures.padding(14.dp).padding(end = if (interactive) 0.dp else 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(KaspaTeal.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Tag, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.link_card_public_chat_room).uppercase(),
                color = KaspaTeal,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "#$channel",
                color = colors.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Text(
            actionLabel,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier
                .clip(CircleShape)
                .background(KaspaTeal)
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }

    if (interactive && showsActions) {
        TileActionSheet(
            title = "#$channel",
            onDismiss = { showsActions = false },
            height = ActionSheetTileMetrics.sheetHeight(tiles = 2),
        ) {
            ActionSheetRow(
                icon = Icons.Default.Link,
                title = copyLabel,
                subtitle = stringResource(R.string.copy_link_subtitle),
            ) {
                showsActions = false
                copyLink()
            }
            ActionSheetRow(
                icon = Icons.AutoMirrored.Filled.OpenInNew,
                title = stringResource(R.string.kp55_open),
                subtitle = stringResource(R.string.opens_it_right_here_in_the_app),
            ) {
                showsActions = false
                open()
            }
        }
    }
}
