package com.kachat.app.ui.screens

import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The pending photo's thumbnail in a composer row; for an animated GIF going on chain, a "GIF"
 * badge (iOS d7c56280 `GIFBadge`). Decoded off the main thread, display-only - the real
 * compression happens in the ViewModel when Send is tapped.
 */
@Composable
internal fun PendingMediaThumbnail(uri: Uri?, isGif: Boolean = false) {
    val context = LocalContext.current
    val thumbnail by produceState<android.graphics.Bitmap?>(initialValue = null, uri) {
        value = uri?.let {
            withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(it)?.use { stream ->
                        android.graphics.BitmapFactory.decodeStream(stream, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 })
                    }
                }.getOrNull()
            }
        }
    }
    val bitmap = thumbnail ?: return
    Box(contentAlignment = Alignment.Center) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop
        )
        if (isGif) GifBadge()
    }
}

/** "GIF" on a pending GIF's composer thumbnail (iOS d7c56280 `GIFBadge`): heavy rounded 10 pt
 *  white on 55% black, corner 4. The same word in every language, as on iOS. */
@Composable
private fun GifBadge() {
    Text(
        text = "GIF",
        color = Color.White,
        fontSize = 10.sp,
        fontWeight = FontWeight.Black,
        lineHeight = 12.sp,
        modifier = Modifier
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 1.dp),
    )
}

/** The pending media's label in a composer row (iOS `pendingPhotoRow`): "Photo". */
@Composable
internal fun RowScope.PendingMediaLabel() {
    Text(stringResource(R.string.photo), color = LocalAppColors.current.textPrimary, modifier = Modifier.weight(1f))
}

/** The pending media's send button. */
@Composable
internal fun PendingMediaSendButton(size: Dp, onSend: () -> Unit) {
    IconButton(
        onClick = onSend,
        modifier = Modifier.size(size).background(KaspaTeal, CircleShape)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.Send,
            contentDescription = stringResource(R.string.send_photo),
            tint = Color.Black,
            modifier = Modifier.size(16.dp)
        )
    }
}
