package com.kachat.app.ui.screens

import com.kachat.app.util.UserFacingError
import com.kachat.app.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.alpha
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyListItems
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBackIos
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForwardIos
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.SubcomposeAsyncImage
import androidx.compose.ui.input.nestedscroll.nestedScroll
import coil.request.ImageRequest
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Description
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import com.kachat.app.util.is24HourClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.text.DateFormat
import java.util.Date

// The viewers for a Nextcloud share someone sends (K Desktop, K Android before 5.6): K has no Nextcloud of its own since
// 5.6 (iOS fda98c49), but a received share still previews, opens and plays (iOS keeps `NextcloudMediaKind`, the viewer).

/**
 * Full-screen viewer for a tapped Nextcloud photo card — fetches the ORIGINAL file through the
 * public `/download` endpoint (no credentials needed on the recipient side), with pinch-zoom +
 * pan. It is not given the share URL at all: sharing through your own cloud is a privacy
 * choice, and there is no reason the viewer should be able to hand that link to a browser.
 * Videos never come here — they hand off to the system player via ACTION_VIEW instead.
 */
@Composable
fun NextcloudPhotoViewerDialog(
    downloadUrl: String,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        var scale by remember { mutableStateOf(1f) }
        var offset by remember { mutableStateOf(Offset.Zero) }
        val transformState = rememberTransformableState { zoomChange, panChange, _ ->
            scale = (scale * zoomChange).coerceIn(1f, 6f)
            // Snap pan back when fully zoomed out so the photo can't be flung off-screen.
            offset = if (scale <= 1f) Offset.Zero else offset + panChange
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            SubcomposeAsyncImage(
                model = downloadUrl,
                contentDescription = null,
                // The link is whoever sent it: capped like the file it stands for (iOS 4f8e14bb).
                imageLoader = com.kachat.app.services.LinkPreviewService.fullImageLoader(LocalContext.current),
                contentScale = ContentScale.Fit,
                loading = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White)
                    }
                },
                error = {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.nc_could_not_load_file), color = Color.White.copy(alpha = 0.7f))
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(
                        scaleX = scale,
                        scaleY = scale,
                        translationX = offset.x,
                        translationY = offset.y
                    )
                    .transformable(transformState)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = Color.White)
                }
            }
        }
    }
}

/**
 * An open PDF for [NextcloudPdfViewerDialog]: the file stays open while the viewer shows, and a
 * page is rendered only when it is asked for, so a long or large PDF never needs every page in
 * memory at once. [PdfRenderer][android.graphics.pdf.PdfRenderer] takes one page at a time from
 * one thread, so every use holds this object's lock.
 */
private class PdfDocumentPages private constructor(
    private val pfd: android.os.ParcelFileDescriptor,
    private val renderer: android.graphics.pdf.PdfRenderer,
) : java.io.Closeable {
    private var closed = false

    /** Each page's size in points, read without rendering, for its place in the column. */
    val pageSizes: List<Pair<Int, Int>> = synchronized(this) {
        (0 until renderer.pageCount).map { index ->
            val page = renderer.openPage(index)
            try { page.width.coerceAtLeast(1) to page.height.coerceAtLeast(1) } finally { page.close() }
        }
    }

    /** Page [index] as a bitmap at 2x its point size, at most [MAX_WIDTH] wide and [MAX_PIXELS]
     *  in all (a poster-sized page would otherwise need hundreds of MB); null once closed or
     *  when it can't be rendered. Call off the main thread. */
    fun render(index: Int): android.graphics.Bitmap? = synchronized(this) {
        if (closed || index !in pageSizes.indices) return null
        var page: android.graphics.pdf.PdfRenderer.Page? = null
        try {
            page = renderer.openPage(index)
            val (pointsWide, pointsHigh) = pageSizes[index]
            val scale = minOf(
                2.0,
                MAX_WIDTH.toDouble() / pointsWide,
                kotlin.math.sqrt(MAX_PIXELS.toDouble() / (pointsWide.toDouble() * pointsHigh)),
            )
            val width = (pointsWide * scale).toInt().coerceAtLeast(1)
            val height = (pointsHigh * scale).toInt().coerceAtLeast(1)
            val bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.WHITE)
            page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            bitmap
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            // not caught by Exception: the page shows blank instead of K going down
            null
        } finally {
            runCatching { page?.close() }
        }
    }

    override fun close() {
        synchronized(this) {
            if (closed) return
            closed = true
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        private const val MAX_WIDTH = 2048
        /** 4 MP: 16 MB per page bitmap. */
        private const val MAX_PIXELS = 4_000_000L

        /** Null for a file that isn't a PDF PdfRenderer can open. */
        fun open(file: java.io.File): PdfDocumentPages? {
            val pfd = try {
                android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY)
            } catch (e: Exception) {
                return null
            }
            var renderer: android.graphics.pdf.PdfRenderer? = null
            return try {
                renderer = android.graphics.pdf.PdfRenderer(pfd)
                PdfDocumentPages(pfd, renderer)
            } catch (e: Exception) {
                runCatching { renderer?.close() }
                runCatching { pfd.close() }
                null
            }
        }
    }
}

/**
 * Full-screen in-app viewer for a tapped Nextcloud PDF share — downloads the file to app cache
 * (public `/download` endpoint, no credentials needed), then shows its pages in a scrollable
 * column via the platform's own [android.graphics.pdf.PdfRenderer] — no new dependency. Each page
 * is rendered as it scrolls into view, off the main thread, and let go as it scrolls away.
 * There is deliberately no way out to the share link: the point of sharing through your own
 * cloud is that the URL stays between the two of you.
 */
@Composable
fun NextcloudPdfViewerDialog(
    downloadUrl: String,
    shareUrl: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var document by remember { mutableStateOf<PdfDocumentPages?>(null) }
    var loadFailed by remember { mutableStateOf(false) }

    LaunchedEffect(downloadUrl) {
        val file = com.kachat.app.services.LinkPreviewService.downloadToCacheFile(context, downloadUrl)
        val opened = file?.let {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) {
                PdfDocumentPages.open(it)
            }
        }
        if (coroutineContext[kotlinx.coroutines.Job]?.isActive == false) {
            opened?.close()
            return@LaunchedEffect
        }
        document = opened
        if (opened == null) loadFailed = true
    }
    // the file stays open while the viewer shows, and is closed with it
    androidx.compose.runtime.DisposableEffect(document) {
        val shown = document
        onDispose {
            if (shown != null) {
                // after any page still rendering, which holds the document's lock
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { shown.close() }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
        ) {
            val openDocument = document
            when {
                openDocument != null -> {
                    val pageSizes = openDocument.pageSizes
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 64.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(count = pageSizes.size) { index ->
                            val (pointsWide, pointsHigh) = pageSizes[index]
                            // only the pages on screen (and the few the list keeps near it) hold
                            // a bitmap; one scrolled away is dropped with its item
                            var bitmap by remember(openDocument, index) { mutableStateOf<android.graphics.Bitmap?>(null) }
                            LaunchedEffect(openDocument, index) {
                                bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    openDocument.render(index)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(pointsWide.toFloat() / pointsHigh)
                                    .background(Color.White)
                            ) {
                                bitmap?.let { page ->
                                    Image(
                                        bitmap = page.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.FillWidth,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
                loadFailed -> {
                    // No "Open in Nextcloud" escape hatch. A file that fails to load here has
                    // almost always lost its share, and that link opened a browser onto the
                    // same dead share - a second failure dressed as an option.
                    Text(
                        stringResource(R.string.nc_could_not_load_file),
                        color = Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                else -> {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .align(Alignment.TopCenter),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.close), tint = Color.White)
                }
            }
        }
    }
}

