package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kachat.app.R

/** A Posts profile's avatar or banner, tapped to see it full screen (iOS 46bde0ad
 *  `ProfilePhotoPreview`, owner 2026-12-01). [link] is the banner's; the avatar draws itself from
 *  [address]. */
internal data class KaPostsProfilePhotoPreview(val address: String, val isBanner: Boolean, val link: String?)

/**
 * The avatar or banner full screen (iOS 46bde0ad `KNSAvatarFullscreenView` /
 * `KNSBannerFullscreenView`): the picture on black, the X and the name at the top.
 */
@Composable
internal fun KaPostsProfilePhotoViewer(
    preview: KaPostsProfilePhotoPreview,
    title: String,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        ForceFullScreenDialogWindow()
        // over black whatever the theme: no dark status bar on it in Light, hidden as iOS's (iOS 1c54aa68, audit
        // 2026-12-10-6 UI2)
        val viewerView = androidx.compose.ui.platform.LocalView.current
        androidx.compose.runtime.LaunchedEffect(Unit) {
            val window = (viewerView.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return@LaunchedEffect
            androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                hide(androidx.core.view.WindowInsetsCompat.Type.statusBars())
            }
        }
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (preview.isBanner) {
                WholeBanner(
                    model = preview.link,
                    placeholderHeight = 160.dp,
                    modifier = Modifier.align(Alignment.Center).padding(horizontal = 12.dp),
                ) {
                    Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.08f)))
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                    val side = minOf(maxWidth, maxHeight)
                    ContactAvatar(
                        imageUrl = null,
                        fallbackText = title,
                        size = side,
                        fontSize = 64.sp,
                        address = preview.address,
                    )
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.18f))
                        .clickable(onClickLabel = stringResource(R.string.close), onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.close), tint = Color.White, modifier = Modifier.size(20.dp))
                }
                Text(
                    title,
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}
