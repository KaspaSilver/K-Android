package com.kachat.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material.icons.filled.NorthEast
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import com.kachat.app.ui.theme.iosShadow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.remember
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

/** Wallet squares' colours (iOS 52d9b709 `WalletSquare.Tint`, owner 2026-12-07): each square's own, all K's green for now. */
object WalletSquareTint {
    // read each time: K's green is theme-aware (iOS 63daa3ed)
    val PORTFOLIO: Color get() = KaspaTeal
    val COLD_STORAGE: Color get() = KaspaTeal
    val USERNAMES: Color get() = KaspaTeal
    val HISTORY: Color get() = KaspaTeal
}

/**
 * A pressed square's spring (iOS 52d9b709 `WalletSquarePressStyle`: `.spring(response: 0.3, dampingFraction: 0.7)`):
 * stiffness (2π / response)². Pure.
 */
internal object WalletSquarePress {
    const val PRESSED_SCALE = 0.96f
    /** iOS `.brightness(-0.04)` has no Compose equal: a black veil this strong stands in on the dark square. */
    const val PRESSED_VEIL = 0.15f
    const val DAMPING = 0.7f
    fun stiffness(responseSeconds: Float): Float {
        val omega = 2f * Math.PI.toFloat() / responseSeconds
        return omega * omega
    }
    val STIFFNESS: Float = stiffness(0.3f)
}

/**
 * One of Wallet's squares, two across (iOS 52d9b709 `WalletSquare`, owner 2026-12-07; three across with Covenants from
 * 2026-12-03): K's green wash and edge ([tint]), the icon in a glowing circle with the name beside it (iOS 7d3fc478), a
 * small arrow at the top right, the figure big below ([detail], what it's worth or how many it holds; null keeps its line,
 * so the squares stay level), the icon again big and faint in the corner, and sinking a little when pressed
 * (`WalletSquarePressStyle`). [badge] sits beside the figure (iOS 7d3fc478, audit 2026-12-08-3 L29).
 * Those in a Row of `height(IntrinsicSize.Min)` with `weight(1f).fillMaxHeight()` are as tall as each other.
 */
@Composable
fun WalletSquare(
    title: String,
    icon: ImageVector,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
    tint: Color = KaspaTeal,
    /** A row too short for the full square (iOS 1b1327c7 `walletSquareCompact`, owner 2026-12-14: Wallet is one screen):
     *  the icon, then the name over the value; shorter still, all on one line. */
    compact: Boolean = false,
    /** A red dot on its icon, as the dock's Wallet has (iOS 0c5a227d `WalletSquare.dot`: Kaspa on hold to send from a Timed Vault). */
    dot: Boolean = false,
) {
    val colors = LocalAppColors.current
    if (compact) {
        WalletSquareCompact(title, icon, detail, onClick, modifier, badge, tint, dot)
        return
    }
    Column(
        modifier = modifier.walletSquareSurface(icon = icon, tint = tint, minHeight = WalletSquareFullMinHeight, onClick = onClick),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Box {
                WalletSquareIcon(icon, tint)
                if (dot) com.kachat.app.ui.screens.covenants.RedDot(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp))
            }
            // its name beside the icon, white and bold, as Kaspa Price and Assets are (iOS 7d3fc478, owner 2026-12-08)
            Box(Modifier.weight(1f).heightIn(min = 36.dp).padding(start = 10.dp, end = 6.dp), contentAlignment = Alignment.CenterStart) {
                Text(
                    title,
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    lineHeight = 20.sp,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Filled.NorthEast, contentDescription = null, tint = tint.copy(alpha = 0.85f), modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.heightIn(min = 10.dp).weight(1f))
        // its line is kept with nothing to say, so the squares stay level; a badge ("1 Expired") beside the value, never
        // beside the name, which it left no room (iOS 7d3fc478, audit 2026-12-08-3 L29)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.merge(TextStyle(fontFeatureSettings = "tnum"))) {
                    KachatFitText(
                        detail ?: " ",
                        color = colors.textPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        minScale = 0.5f,
                    )
                }
            }
            if (badge != null) {
                Box(Modifier.padding(start = 6.dp)) { badge() }
            }
        }
    }
}

/**
 * Wallet's square look, for [WalletSquare] and Kaspa Hub's cards ([HubSquare], iOS 63daa3ed): the card's fill under
 * K's green wash ([tint]) and edge, its soft glow, [icon] again big and faint in the corner, and sinking a little when
 * pressed (`WalletSquarePressStyle`); a tap gives the light haptic and runs [onClick]. Padded 14 inside.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
internal fun Modifier.walletSquareSurface(
    /** Big and faint in the corner; null: what's inside draws its own (Arcade's games, iOS 5.7 `HubCard`). */
    icon: ImageVector?,
    tint: Color,
    minHeight: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    /** Held: a Kaspa Hub card lifts with Share and Open (iOS 1c54aa68); null, a hold does nothing. */
    onLongClick: (() -> Unit)? = null,
    /** What's inside keeps its own padding (Wallet's compact squares, iOS 1b1327c7): none here, and a smaller faint icon. */
    compact: Boolean = false,
): Modifier {
    val haptic = com.kachat.app.util.rememberHaptics()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressSpring = spring<Float>(dampingRatio = WalletSquarePress.DAMPING, stiffness = WalletSquarePress.STIFFNESS)
    val scale by animateFloatAsState(if (pressed) WalletSquarePress.PRESSED_SCALE else 1f, pressSpring, label = "walletSquareScale")
    val veil by animateFloatAsState(if (pressed) WalletSquarePress.PRESSED_VEIL else 0f, pressSpring, label = "walletSquareVeil")
    val faintIcon = icon?.let { rememberVectorPainter(it) }
    val shape = RoundedCornerShape(22.dp)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .heightIn(min = minHeight)
        .iosShadow(22.dp, tint.copy(alpha = 0.14f), 12.dp, 6.dp)
        .clip(shape)
        .background(com.kachat.app.ui.theme.KPalette.cardBase)
        .background(Brush.linearGradient(listOf(tint.copy(alpha = 0.30f), tint.copy(alpha = 0.04f))))
        // the icon again, big and faint in the corner (iOS 84 points, tipped 12 degrees back, 18 past the edges)
        .drawBehind {
            if (faintIcon == null) return@drawBehind
            val side = (if (compact) 64.dp else 96.dp).toPx()
            val past = 18.dp.toPx()
            val left = if (layoutDirection == LayoutDirection.Rtl) -past else size.width - side + past
            translate(left = left, top = size.height - side + past) {
                rotate(-12f, pivot = Offset(side / 2f, side / 2f)) {
                    with(faintIcon) { draw(Size(side, side), alpha = 0.10f, colorFilter = ColorFilter.tint(tint)) }
                }
            }
        }
        .border(1.dp, Brush.linearGradient(listOf(tint.copy(alpha = 0.6f), tint.copy(alpha = 0.08f))), shape)
        .drawWithContent {
            drawContent()
            if (veil > 0f) drawRect(Color.Black.copy(alpha = veil))
        }
        .combinedClickable(interactionSource = interaction, indication = null, onLongClick = onLongClick) {
            haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
            onClick()
        }
        .padding(if (compact) 0.dp else 14.dp)
}

/** Rows shorter than this draw Wallet's squares compact (iOS 1b1327c7 `WalletSquare.fullMinHeight`). */
internal val WalletSquareFullMinHeight = 100.dp

/** Under this a compact square's name and value go on one line (iOS's `ViewThatFits`: the two-line form's own room). */
private val WalletSquareTwoLineMinHeight = 60.dp

/**
 * A Wallet square in a short row (iOS 1b1327c7 `WalletSquare.compactBody`): the icon, then the name over the value
 * (`twoLineBody`); shorter still, the icon, the name and the value on one line (`oneLineBody`), the value whole and the
 * name giving way.
 */
@Composable
private fun WalletSquareCompact(
    title: String,
    icon: ImageVector,
    detail: String?,
    onClick: () -> Unit,
    modifier: Modifier,
    badge: (@Composable () -> Unit)?,
    tint: Color,
    dot: Boolean = false,
) {
    val colors = LocalAppColors.current
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = modifier.walletSquareSurface(icon = icon, tint = tint, minHeight = 0.dp, onClick = onClick, compact = true),
    ) {
        val tnum = TextStyle(fontFeatureSettings = "tnum")
        if (maxHeight >= WalletSquareTwoLineMinHeight) {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box {
                WalletSquareIcon(icon, tint)
                if (dot) com.kachat.app.ui.screens.covenants.RedDot(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp))
            }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    KachatFitText(title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, minScale = 0.7f)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.weight(1f, fill = false)) {
                            CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.merge(tnum)) {
                                KachatFitText(detail ?: " ", color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, minScale = 0.5f)
                            }
                        }
                        if (badge != null) badge()
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxSize().padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.72f)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(15.dp))
                }
                Text(
                    title,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    lineHeight = 15.sp,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // the value whole, the name giving way
                Text(
                    detail ?: " ",
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    style = tnum,
                )
                if (badge != null) badge()
            }
        }
    }
}

/** A square's icon in its glowing circle, 36 across (iOS `WalletSquare`, `HubSquare`). */
@Composable
internal fun WalletSquareIcon(icon: ImageVector, tint: Color) {
    WalletSquareIcon(tint) { Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp)) }
}

@Composable
internal fun WalletSquareIcon(tint: Color, icon: @Composable () -> Unit) {
    Box(
        Modifier
            .size(36.dp)
            .iosShadow(18.dp, tint.copy(alpha = 0.55f), 8.dp, 3.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(listOf(tint, tint.copy(alpha = 0.72f)))),
        contentAlignment = Alignment.Center,
    ) { icon() }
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
            .border(0.8.dp, com.kachat.app.ui.theme.KPalette.hairline, shape)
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
                addressLabel = com.kachat.app.services.accountString(R.string.chatting_address),
                notes = listOf(ReceiveNotes.ownAddress()),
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
