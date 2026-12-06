package com.kachat.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass

/** The caption chevron at a card's end (SF Symbols chevron.right, caption, secondary). */
@Composable
internal fun CardChevron() {
    Icon(
        Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = LocalAppColors.current.textSecondary,
        modifier = Modifier.size(18.dp),
    )
}

/**
 * One of Wallet's squares, three across (iOS bbb15042 `WalletSquare`, owner 2026-12-03; two before): the
 * icon at the top, the name at the bottom and a figure under it, what it's worth or how many it holds
 * ([detail], null: its line is kept, so the names stay level). [badge] sits at the top right. Those in a
 * Row of `height(IntrinsicSize.Min)` with `weight(1f).fillMaxHeight()` are as tall as each other.
 */
@Composable
fun WalletSquare(
    title: String,
    icon: ImageVector,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    val haptic = com.kachat.app.util.rememberHaptics()
    Column(
        modifier = modifier
            .heightIn(min = 116.dp)
            .iosGlass(18.dp)
            .clickable {
                haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                onClick()
            }
            .padding(11.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(19.dp))
            }
            Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.TopEnd) { badge?.invoke() }
        }
        Spacer(Modifier.height(8.dp).weight(1f))
        var titleScale by remember(title) { mutableFloatStateOf(1f) }
        Text(
            title,
            color = colors.textPrimary,
            fontSize = 15.sp * titleScale,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 20.sp * titleScale,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            // two lines at seven tenths at the least (iOS `minimumScaleFactor(0.7)`)
            onTextLayout = { if (it.hasVisualOverflow && titleScale > 0.75f) titleScale -= 0.1f },
        )
        Spacer(Modifier.height(2.dp))
        KachatFitText(
            detail ?: " ",
            color = colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Normal,
            minScale = 0.6f,
        )
    }
}

/**
 * A card like Connection Settings' (iOS 5b7c772c `ConnectionSettingsView.connectionCard`, as KaPay
 * has it): the [icon] in its accent circle, [title] (headline) with [subtitle] under it, then
 * [trailing] and the chevron. Also Address Visibility's chain cards and Your Domains' service cards.
 */
@Composable
fun ConnectionStyleCard(
    icon: ImageVector,
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: @Composable () -> Unit = {},
    trailing: @Composable () -> Unit = {},
) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(0.8.dp, Color.White.copy(alpha = 0.18f), shape)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            subtitle()
        }
        Spacer(Modifier.width(8.dp))
        trailing()
        Spacer(Modifier.width(8.dp))
        CardChevron()
    }
}

/** A [ConnectionStyleCard]'s caption line: monospaced, secondary, one line cut in the middle
 *  (iOS `.font(.caption.monospaced())`, `.truncationMode(.middle)`). */
@Composable
fun ConnectionCardCaption(text: String) {
    MiddleEllipsisText(
        text,
        color = LocalAppColors.current.textSecondary,
        fontSize = 12.sp,
        fontFamily = FontFamily.Monospace,
        maxLines = 1,
    )
}

/**
 * Share Profile: K's QR screen with your picture and username (iOS 709ab132 `ShareProfileSheet`,
 * owner 2026-12-02), as a Posts profile's QR and User Info's Show QR: tap anywhere to copy your
 * Chatting Address. Copy Share Link is pinned at the bottom: it puts your profile link (the one User
 * Info > Share sends: it previews with your name and avatar) on the clipboard and says so.
 */
@Composable
fun ShareProfileSheet(address: String, shareUrl: String, onDismiss: () -> Unit) {
    val colors = LocalAppColors.current
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val haptic = com.kachat.app.util.rememberHaptics()
    QrPageSheet(onDismiss = onDismiss, white = false) {
        Column(Modifier.fillMaxSize().background(qrScreenBackground())) {
            Box(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 16.dp)) {
                Text(
                    stringResource(R.string.profile_share_profile),
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    modifier = Modifier.align(Alignment.Center),
                )
                SheetBarButton(stringResource(R.string.done), onClick = onDismiss, modifier = Modifier.align(Alignment.CenterEnd))
            }
            AddressReceiveView(
                title = com.kachat.app.models.addressDisplayName(address),
                address = address,
                addressLabel = stringResource(R.string.chatting_address),
                notes = listOf(ReceiveNotes.kaspaAndKusdt()),
                modifier = Modifier.weight(1f),
                icon = { ContactAvatar(imageUrl = null, fallbackText = "", size = 30.dp, address = address) },
            )
            Row(
                modifier = Modifier
                    .padding(horizontal = 20.dp, vertical = 8.dp)
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(CircleShape)
                    .background(KaspaTeal)
                    .clickable {
                        clipboard.setText(AnnotatedString(shareUrl))
                        haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                        IosToasts.show(context.getString(R.string.share_link_copied))
                    },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.Link, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.copy_share_link), color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
