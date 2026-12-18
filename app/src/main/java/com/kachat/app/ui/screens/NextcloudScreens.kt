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
import com.kachat.app.services.NextcloudFile
import com.kachat.app.services.NextcloudService
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.ChatViewModel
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

// "Send from Nextcloud" picker + Settings > Storage > Nextcloud UI — mirrors iOS's
// NextcloudPickerView.swift / the Nextcloud settings section. Browses the connected account's
// files over WebDAV; picking a photo/video asks the server for a public /s/TOKEN share link via
// OCS — the caller sends that link as a normal chat message, which the recipient's link-preview
// feature renders as tappable media.

/**
 * Full-screen "Send from Nextcloud" picker. Browsing starts at the account's configured start
 * folder, with an "All Files" escape hatch back to the root. Folders list as full-width rows;
 * photos/videos render as a Photos-style square thumbnail grid fed by the server's `core/preview`
 * endpoint. Tapping a media cell creates (or reuses) its public share link, then hands the link
 * to [onPick] — the caller sends it and dismisses.
 */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun NextcloudPickerDialog(
    service: NextcloudService,
    onDismiss: () -> Unit,
    /** The share link and the file it is for (iOS `onPick: (URL, NextcloudFile)`). */
    onPick: (String, NextcloudFile) -> Unit
) {
    // where it starts, read once as the sheet opens (iOS `rootPath`)
    val startFolder = remember { service.account.value?.startFolder ?: "" }
    // In-dialog navigation: a plain path stack instead of a nav graph — back pops one level.
    var pathStack by remember { mutableStateOf(listOf(startFolder)) }
    val currentPath = pathStack.last()

    var entries by remember { mutableStateOf<List<NextcloudFile>>(emptyList()) }
    var listedPath by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    // Path of the file whose share link is currently being created — shows that cell's spinner
    // and blocks double-picks.
    var sharingPath by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // iOS `load()`: on opening a folder and on pull to refresh; a failed refresh keeps what was listed
    suspend fun load(path: String) {
        isLoading = true
        errorMessage = null
        if (listedPath != path) entries = emptyList()
        // "KaChat" -> "K" settled before anything is listed, so the picker never shows the old
        // folder a move is about to rename (iOS 961fc05a, audit 2026-11-25 M3). Returns at once
        // when already settled.
        service.migrateLegacyFolderIfNeeded()
        try {
            entries = service.listFolder(path)
            listedPath = path
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = UserFacingError.message(e, "Could not load this folder.")
        }
        isLoading = false
    }
    LaunchedEffect(currentPath) { load(currentPath) }
    val pullRefresh = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    LaunchedEffect(pullRefresh.isRefreshing) {
        if (pullRefresh.isRefreshing) {
            load(currentPath)
            pullRefresh.endRefresh()
        }
    }

    // listFolder already returns newest-first (folders grouped ahead of files), so these only split
    // that one ordering into sections — filtering preserves it, never re-sort here.
    val folders = entries.filter { it.isDirectory }
    val media = entries.filter { it.isImage || it.isVideo }
    // Everything else (audio, PDFs, docs, archives...) is still shareable — listed as rows below
    // the thumbnail grid, shared exactly like media.
    val otherFiles = entries.filter { !it.isDirectory && !it.isImage && !it.isVideo }

    val share: (NextcloudFile) -> Unit = { file ->
        if (sharingPath == null) {
            sharingPath = file.path
            scope.launch {
                try {
                    val url = service.createPublicShareLink(file.path)
                    sharingPath = null
                    onPick(url, file)
                } catch (e: Exception) {
                    sharingPath = null
                    errorMessage = UserFacingError.message(e, "Could not create a share link.")
                }
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LocalAppColors.current.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // iOS 26's bar: the back chevron on a glass disc and the action on a glass capsule,
            // 16 in from the edges.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // iOS: "Cancel" on the sheet's first page, the back chevron on a folder opened from it
                if (pathStack.size > 1) {
                    SheetBarBackButton({ pathStack = pathStack.dropLast(1) })
                } else {
                    SheetBarButton(stringResource(R.string.cancel), onClick = onDismiss)
                }
                Text(
                    text = currentPath.substringAfterLast('/').ifEmpty { "Nextcloud" },
                    color = LocalAppColors.current.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                // on the first page only, while it isn't All Files already (iOS `if !rootPath.isEmpty`)
                if (pathStack.size == 1 && currentPath.isNotEmpty()) {
                    SheetBarButton(stringResource(R.string.pnc_all_files), onClick = { pathStack = listOf("") })
                }
            }

            if (errorMessage != null) {
                Text(
                    errorMessage!!,
                    color = LocalAppColors.current.danger,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            Box(modifier = Modifier.weight(1f).nestedScroll(pullRefresh.nestedScrollConnection)) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(104.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    contentPadding = PaddingValues(3.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    folders.forEach { folder ->
                        item(key = "dir:${folder.path}", span = { GridItemSpan(maxLineSpan) }) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { pathStack = pathStack + folder.path }
                                    .padding(horizontal = 13.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Folder, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    folder.name,
                                    color = LocalAppColors.current.textPrimary,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    Icons.AutoMirrored.Filled.ArrowForwardIos,
                                    contentDescription = null,
                                    tint = LocalAppColors.current.textSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                    items(media, key = { it.path }) { file ->
                        NextcloudThumbnailCell(
                            service = service,
                            file = file,
                            isSharing = sharingPath == file.path,
                            onClick = { share(file) }
                        )
                    }
                    otherFiles.forEach { file ->
                        item(key = "file:${file.path}", span = { GridItemSpan(maxLineSpan) }) {
                            NextcloudFileRow(
                                file = file,
                                isSharing = sharingPath == file.path,
                                onClick = { share(file) }
                            )
                        }
                    }
                    if (!isLoading && folders.isEmpty() && media.isEmpty() && otherFiles.isEmpty() && errorMessage == null) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                stringResource(R.string.pnc_folder_empty),
                                color = LocalAppColors.current.textSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
                if (isLoading && entries.isEmpty()) {
                    com.kachat.app.ui.theme.IosActivityIndicator(
                        color = KaspaTeal,
                        modifier = Modifier.align(Alignment.Center)
                    )
                }
                androidx.compose.material3.pulltorefresh.PullToRefreshContainer(state = pullRefresh, modifier = Modifier.align(Alignment.TopCenter))
            }
        }
    }
}

/** What a picked file's card shows it as (iOS `stageNextcloudLink`): "image", "video", "audio", "pdf" or "file". */
fun nextcloudPickedKind(file: NextcloudFile): String = when {
    file.isImage -> "image"
    file.isVideo -> "video"
    else -> when (file.name.substringAfterLast('.', "").lowercase()) {
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "opus" -> "audio"
        "pdf" -> "pdf"
        else -> "file"
    }
}

/** The 1:1 composer's pick: its card stored from the picker's own facts when the size is known, so the bubble shows
 *  it at once once sent (iOS `stageNextcloudLink` -> `seedNextcloudPreview`). */
fun seedNextcloudPickedPreview(url: String, file: NextcloudFile) {
    val size = file.size ?: return
    com.kachat.app.services.LinkPreviewService.seedNextcloudShare(url, nextcloudPickedKind(file), file.name, size)
}

/** One tappable row for a non-media file (audio/PDF/doc/...): type icon, name, size — shared
 *  exactly like a media cell, with the same in-flight spinner while its link is created. */
@Composable
private fun NextcloudFileRow(
    file: NextcloudFile,
    isSharing: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val extension = file.path.substringAfterLast('.', "").lowercase()
    val icon = when {
        file.contentType?.startsWith("audio/") == true || extension in setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav") -> Icons.Default.GraphicEq
        file.contentType?.contains("pdf") == true || extension == "pdf" -> Icons.Default.PictureAsPdf
        else -> Icons.Default.Description
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // in the accent colour, as iOS draws it
        Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                file.name,
                color = LocalAppColors.current.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val size = file.size?.let { com.kachat.app.util.IosByteCount.format(context, it) }
            if (size != null) {
                Text(size, color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
        if (isSharing) {
            com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal, modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }
    }
}

/** One square grid cell: server-side thumbnail when available (authenticated `core/preview`
 *  request via Coil), media-type icon otherwise, play badge for videos, spinner overlay while
 *  its share link is being created. */
@Composable
private fun NextcloudThumbnailCell(
    service: NextcloudService,
    file: NextcloudFile,
    isSharing: Boolean,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val thumb = remember(file.path, file.modifiedMs) { service.thumbnailRequest(file.path, file.modifiedMs) }
    // kept on disk by account, file and change time, and removed on Disconnect (iOS 1c54aa68, audit 2026-12-10-6 B2)
    val thumbLoader = remember(thumb) { service.thumbnailImageLoader() }

    Box(
        modifier = Modifier
            .aspectRatio(1f)
            .background(LocalAppColors.current.surface)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        val placeholder: @Composable () -> Unit = {
            Icon(
                if (file.isVideo) Icons.Default.Movie else Icons.Default.Photo,
                contentDescription = null,
                tint = LocalAppColors.current.textSecondary,
                modifier = Modifier.size(28.dp)
            )
        }
        // a file whose preview the server refused isn't asked for again (iOS 1c54aa68, audit 2026-12-10-6 B2)
        val refused = remember(thumb) { thumb != null && service.isPreviewRefused(thumb.cacheKey) }
        // The picker's own thumbnail when the server's didn't come (iOS `NextcloudThumbnailCell` steps 2 and 3): a
        // photo's original decoded at grid size (a HEIC the server can't preview), a video's frame from the stream.
        // Once made it's kept, and read before the server is asked again.
        var own by remember(thumb) { mutableStateOf(service.cachedClientThumbnail(file)?.asImageBitmap()) }
        var ownKept by remember(thumb) { mutableStateOf(service.hasClientThumbnail(file)) }
        var serverFailed by remember(thumb) { mutableStateOf(thumb == null || refused) }
        LaunchedEffect(thumb, serverFailed) {
            if (own == null && (serverFailed || ownKept)) {
                own = service.clientThumbnail(file)?.asImageBitmap()
                if (own == null) ownKept = false
            }
        }
        val ownImage = own
        if (ownImage != null) {
            Image(ownImage, contentDescription = file.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        } else if (ownKept) {
            Box(Modifier.fillMaxSize())
        } else if (thumb != null && !refused) {
            SubcomposeAsyncImage(
                model = ImageRequest.Builder(context)
                    .data(thumb.url)
                    .addHeader("Authorization", thumb.authorization)
                    .memoryCacheKey(thumb.cacheKey)
                    .diskCacheKey(thumb.cacheKey)
                    .build(),
                imageLoader = thumbLoader ?: coil.Coil.imageLoader(context),
                onError = { state ->
                    service.notePreviewFailure(thumb.cacheKey, (state.result.throwable as? coil.network.HttpException)?.response?.code)
                    serverFailed = true
                },
                contentDescription = file.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                loading = { Box(Modifier.fillMaxSize()) },
                error = { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { placeholder() } }
            )
        } else {
            placeholder()
        }
        if (file.isVideo) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(4.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        if (isSharing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                com.kachat.app.ui.theme.IosActivityIndicator(color = Color.White, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/**
 * Folder-only browser for choosing the picker's start folder or the backup destination.
 * Selecting the root reports null (= All Files / default backup folder).
 */
@Composable
fun NextcloudFolderSelectDialog(
    service: NextcloudService,
    onDismiss: () -> Unit,
    onSelect: (String?) -> Unit
) {
    var pathStack by remember { mutableStateOf(listOf("")) }
    val currentPath = pathStack.last()
    var folders by remember { mutableStateOf<List<NextcloudFile>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentPath) {
        isLoading = true
        errorMessage = null
        // settled before listing, as the pickers' load (M3)
        service.migrateLegacyFolderIfNeeded()
        folders = try {
            // Newest-first comes from listFolder; this only drops the non-folder entries.
            service.listFolder(currentPath).filter { it.isDirectory }
        } catch (e: Exception) {
            errorMessage = UserFacingError.message(e, "Could not load this folder.")
            emptyList()
        }
        isLoading = false
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(LocalAppColors.current.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // iOS 26's bar: the back chevron on a glass disc and the action on a glass capsule,
            // 16 in from the edges.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // iOS: "Cancel" on the sheet's first page, the back chevron on a folder opened from it
                if (pathStack.size > 1) {
                    SheetBarBackButton({ pathStack = pathStack.dropLast(1) })
                } else {
                    SheetBarButton(stringResource(R.string.cancel), onClick = onDismiss)
                }
                Text(
                    text = currentPath.substringAfterLast('/').ifEmpty { stringResource(R.string.pnc_all_files) },
                    color = LocalAppColors.current.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                // the bar's other side, so the title stays centred (iOS has nothing there)
                Spacer(Modifier.width(44.dp))
            }

            Box(modifier = Modifier.weight(1f)) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    // iOS's first section: "Use All Files" / "Use This Folder", a checkmark circle beside it
                    item(key = "use") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelect(currentPath.takeIf { it.isNotEmpty() }) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Outlined.CheckCircle, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (currentPath.isEmpty()) stringResource(R.string.nc_use_all_files) else stringResource(R.string.nc_use_this_folder),
                                color = KaspaTeal,
                            )
                        }
                        HorizontalDivider(color = LocalAppColors.current.divider, thickness = 0.5.dp)
                        Spacer(Modifier.height(20.dp))
                    }
                    lazyListItems(folders, key = { it.path }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { pathStack = pathStack + folder.path }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Folder, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(12.dp))
                            Text(
                                folder.name,
                                color = LocalAppColors.current.textPrimary,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowForwardIos,
                                contentDescription = null,
                                tint = LocalAppColors.current.textSecondary,
                                modifier = Modifier.size(12.dp)
                            )
                        }
                    }
                    errorMessage?.let { message ->
                        item(key = "error") {
                            Text(
                                message,
                                color = LocalAppColors.current.danger,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }
                    if (!isLoading && folders.isEmpty() && errorMessage == null) {
                        item {
                            Text(
                                stringResource(R.string.nc_no_subfolders),
                                color = LocalAppColors.current.textSecondary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
                if (isLoading && folders.isEmpty()) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal, modifier = Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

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

/**
 * The sections of the Settings > Storage > Nextcloud page ([NextcloudStorageScreen] supplies the
 * Form page around them) - iOS's NextcloudSettingsView, section for section.
 *
 * Not connected: "Server" (address, username and app password as plain rows in one card, the
 * https warning between them, the app-password footer), an error section when connecting failed,
 * and Connect in a section of its own.
 *
 * Connected: Connected Account (server, username); Start Folder with the + menu footer; Contact
 * Backup (Automatic Sync, the one-service note, Last synced, Backup Folder, Back Up Contacts Now,
 * the last backup, the outcome of a backup started here) with its footer;
 * Disconnect, confirmed by an alert, with its footer.
 */
@Composable
fun NextcloudSettingsSection(chatViewModel: ChatViewModel) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val service = chatViewModel.nextcloud
    val account by service.account.collectAsState()
    val autoBackupEnabled by service.autoBackupEnabled.collectAsState()
    val lastAutoSyncMs by chatViewModel.nextcloudLastAutoSyncMs.collectAsState()
    val connectState by chatViewModel.nextcloudConnectState.collectAsState()
    val backupState by chatViewModel.nextcloudBackupState.collectAsState()
    // checking, found, none, or couldn't check with the reason (iOS 1c54aa68 `BackupLookup`, audit 2026-12-10-5 L6)
    val backupLookup by service.backupLookup.collectAsState()
    // a 401 with the saved app password: likely revoked on the server (iOS 1c54aa68 `authFailed`)
    val authFailed by service.authFailed.collectAsState()
    val is24Hour = is24HourClock()

    var showStartFolderPicker by remember { mutableStateOf(false) }
    var showBackupFolderPicker by remember { mutableStateOf(false) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    // iOS keeps a backup's outcome ("Backup uploaded." / the error) in the view's own state, so it
    // shows only for a backup started on this visit; the view model's state outlives the page.
    var backupStartedHere by remember { mutableStateOf(false) }

    LaunchedEffect(account) {
        if (account != null) chatViewModel.refreshNextcloudBackupInfo()
    }

    // Testnet: Nextcloud is off until mainnet is back (iOS af8ec68).
    if (service.isOffForTestnet) {
        SettingsFormSection(title = null) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.CloudOff, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(16.dp))
                Text(stringResource(R.string.nextcloud_off_on_testnet), color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge)
            }
        }
        return
    }

    val connected = account
    if (connected == null) {
        var server by remember { mutableStateOf("") }
        var username by remember { mutableStateOf("") }
        var appPassword by remember { mutableStateOf("") }
        // iOS's errorMessage: the https refusal, or why the connection failed (only for an
        // attempt made on this visit).
        var httpRefused by remember { mutableStateOf(false) }
        var attemptedHere by remember { mutableStateOf(false) }
        val connecting = connectState.status == ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS
        val canConnect = server.isNotBlank() && username.isNotBlank() && appPassword.isNotBlank() && !connecting
        // Decision 3A: https only. Bare hostnames are fine (NextcloudService.normalizeServer
        // defaults them to https, and refuses http:// as a backstop); an explicit http:// is
        // flagged inline here and refused again by Connect.
        val serverIsPlainHttp = server.trim().lowercase().startsWith("http://")
        val useHttps = stringResource(R.string.nc_use_https)
        val errorMessage = when {
            httpRefused -> useHttps
            attemptedHere && connectState.status == ChatViewModel.ChatHistoryOpStatus.FAILED ->
                connectState.message ?: "Could not connect"
            else -> null
        }

        NcFormSection(
            title = stringResource(R.string.nc_server),
        ) {
            NcFormField(
                value = server,
                onValueChange = { server = it },
                placeholder = stringResource(R.string.nc_server_placeholder),
                keyboardType = KeyboardType.Uri,
            )
            if (serverIsPlainHttp) {
                SettingsDivider()
                NcCaptionRow(useHttps, colors.danger)
            }
            SettingsDivider()
            NcFormField(
                value = username,
                onValueChange = { username = it },
                placeholder = stringResource(R.string.nc_username),
            )
            SettingsDivider()
            NcFormField(
                value = appPassword,
                onValueChange = { appPassword = it },
                placeholder = stringResource(R.string.nc_app_password),
                secure = true,
            )
        }

        if (errorMessage != null) {
            SettingsFormSection(title = null) {
                NcCaptionRow(errorMessage, colors.danger)
            }
        }

        SettingsFormSection(title = null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = canConnect) {
                        if (server.trim().lowercase().startsWith("http://")) {
                            httpRefused = true
                        } else {
                            httpRefused = false
                            attemptedHere = true
                            chatViewModel.connectNextcloud(server, username, appPassword)
                        }
                    }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                if (connecting) {
                    com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(20.dp))
                } else {
                    Text(
                        stringResource(R.string.nc_connect),
                        color = if (canConnect) KaspaTeal else ncTertiaryLabel(),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    } else {
        val backupInFlight = backupState.status == ChatViewModel.ChatHistoryOpStatus.IN_PROGRESS
        val host = connected.server.toHttpUrlOrNull()?.host ?: connected.server
        val allFiles = stringResource(R.string.pnc_all_files)

        SettingsFormSection(title = stringResource(R.string.nc_connected_account)) {
            NcValueRow(stringResource(R.string.nc_server), host, truncation = NcTruncation.MIDDLE)
            SettingsDivider()
            NcValueRow(stringResource(R.string.nc_username), connected.username)
            if (authFailed) {
                SettingsDivider()
                NcCaptionRow(stringResource(R.string.a1c54_infra_nc_auth_failed), colors.danger)
            }
        }

        // The old "Send Media via Nextcloud" switch is gone: Camera, Photo and Voice Message in a
        // chat's + menu ask on chain or via Nextcloud every time. What that choice means for
        // privacy still belongs here (iOS 8b13460).
        NcFormSection(
            title = null,
        ) {
            NcValueRow(
                stringResource(R.string.nc_start_folder),
                connected.startFolder ?: allFiles,
                truncation = NcTruncation.HEAD,
                onClick = { showStartFolderPicker = true }
            )
        }

        NcFormSection(
            title = stringResource(R.string.nc_contact_backup),
            footers = listOf(com.kachat.app.services.accountString(R.string.nc_contact_backup_footer)),
        ) {
            SettingsSwitchItem(stringResource(R.string.nc_automatic_sync), autoBackupEnabled) { enabled ->
                chatViewModel.setNextcloudAutoSyncEnabled(enabled)
            }
            lastAutoSyncMs?.let { ms ->
                SettingsDivider()
                NcValueRow(
                    stringResource(R.string.nc_last_synced),
                    com.kachat.app.util.IosDateStyle.mediumDateShortTime(ms, is24Hour),
                    caption = true
                )
            }
            SettingsDivider()
            NcValueRow(
                stringResource(R.string.nc_backup_folder),
                connected.backupFolder ?: stringResource(R.string.nc_default_folder, NextcloudService.BACKUP_FOLDER_NAME),
                truncation = NcTruncation.HEAD,
                onClick = { showBackupFolderPicker = true }
            )
            SettingsDivider()
            NcLabelButtonRow(
                label = stringResource(R.string.nc_back_up_now),
                icon = Icons.Outlined.UploadFile,
                enabled = !backupInFlight,
                busy = backupInFlight,
            ) {
                backupStartedHere = true
                chatViewModel.nextcloudBackupNow()
            }
            when (val lookup = backupLookup) {
                null -> {
                    SettingsDivider(inset = IosRowTextInset)
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.a1c54_infra_nc_checking),
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f),
                        )
                        com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
                is NextcloudService.BackupLookup.Found -> {
                    val info = lookup.file
                    val modified = info.modifiedMs
                    if (modified != null) {
                        SettingsDivider(inset = IosRowTextInset)
                        val size = info.size?.let { " · " + com.kachat.app.util.IosByteCount.format(context, it) } ?: ""
                        NcValueRow(
                            stringResource(R.string.nc_last_backup),
                            com.kachat.app.util.IosDateStyle.mediumDateShortTime(modified, is24Hour) + size,
                            caption = true
                        )
                    }
                }
                NextcloudService.BackupLookup.Missing -> {
                    SettingsDivider(inset = IosRowTextInset)
                    NcCaptionRow(stringResource(R.string.nc_no_backup_yet), colors.textSecondary)
                }
                is NextcloudService.BackupLookup.Failed -> {
                    SettingsDivider(inset = IosRowTextInset)
                    NcCaptionRow(stringResource(R.string.a1c54_infra_nc_backup_check_failed, lookup.reason), colors.warning)
                }
            }
            if (backupStartedHere && backupState.status == ChatViewModel.ChatHistoryOpStatus.SUCCESS) {
                SettingsDivider()
                NcCaptionRow(stringResource(R.string.nc_backup_uploaded), colors.success)
            }
            if (backupStartedHere && backupState.status == ChatViewModel.ChatHistoryOpStatus.FAILED) {
                SettingsDivider()
                NcCaptionRow(backupState.message ?: "Backup failed", colors.danger)
            }
        }

        SettingsFormSection(title = null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDisconnectConfirm = true }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(stringResource(R.string.nc_disconnect), color = colors.danger, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }

    if (showStartFolderPicker) {
        NextcloudFolderSelectDialog(
            service = service,
            onDismiss = { showStartFolderPicker = false },
            onSelect = { path ->
                service.setStartFolder(path)
                showStartFolderPicker = false
            }
        )
    }
    if (showBackupFolderPicker) {
        NextcloudFolderSelectDialog(
            service = service,
            onDismiss = { showBackupFolderPicker = false },
            onSelect = { path ->
                // Selecting the root resets back to the default "K" folder.
                service.setBackupFolder(path)
                showBackupFolderPicker = false
                // The backup lives per folder - re-check what exists at the new destination.
                chatViewModel.refreshNextcloudBackupInfo()
            }
        )
    }
    // the app's panels, never system alerts (iOS 1c54aa68, audit 2026-12-10-6 UI4)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (showDisconnectConfirm) com.kachat.app.ui.components.PanelMenu.Question(
            stringResource(R.string.nc_disconnect_title),
            stringResource(R.string.nc_disconnect_message),
        ) else null,
        choices = listOf(
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.nc_disconnect), Icons.Default.CloudOff, isDestructive = true) {
                chatViewModel.disconnectNextcloud()
            },
            com.kachat.app.ui.components.FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close) {},
        ),
        onDone = { showDisconnectConfirm = false },
    )
    // The server didn't confirm the revoke: say so, and where to remove it by hand (iOS 83806b3d).
    val revokeFailureHost by service.appPasswordRevokeFailureHost.collectAsState()
    com.kachat.app.ui.components.PanelNotice(
        stringResource(R.string.nc_revoke_failed_title),
        revokeFailureHost?.let { stringResource(R.string.nc_revoke_failed_message, it) },
    ) { service.clearRevokeFailure() }
}

/** iOS's tertiaryLabel, translucent as iOS draws it: a Form field's placeholder and a disabled
 *  button's title. */
@Composable
private fun ncTertiaryLabel(): Color =
    if (LocalAppColors.current.isDark) Color(0x4DEBEBF5) else Color(0x4D3C3C43)

/**
 * A Form section whose footer is several paragraphs, 6 apart (iOS's footer VStack(spacing: 6));
 * with none it is [SettingsFormSection].
 */
@Composable
private fun NcFormSection(
    title: String?,
    footers: List<String> = emptyList(),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (footers.isEmpty()) {
        SettingsFormSection(title = title, content = content)
        return
    }
    Column(Modifier.fillMaxWidth()) {
        SettingsSection(title = title, content = content)
        SettingsFormFooter(footers.first())
        footers.drop(1).forEach { paragraph ->
            Text(
                text = paragraph,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = LocalAppColors.current.textSecondary,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp)
            )
        }
        Spacer(Modifier.height(IosFormFooterGap))
    }
}

/**
 * A plain Form text field (iOS's TextField / RevealableSecureField in a Form): no box of its own,
 * the row is the field - 17pt text, the placeholder in tertiaryLabel, no capitalisation or
 * autocorrection. [secure] hides the text behind the eye toggle.
 */
@Composable
private fun NcFormField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    secure: Boolean = false,
) {
    val colors = LocalAppColors.current
    var revealed by remember { mutableStateOf(false) }
    val textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(start = 16.dp, end = if (secure) 6.dp else 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.weight(1f).padding(vertical = 14.dp),
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(KaspaTeal),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrect = false,
                keyboardType = if (secure) KeyboardType.Password else keyboardType,
            ),
            visualTransformation = if (secure && !revealed) PasswordVisualTransformation() else VisualTransformation.None,
            decorationBox = { innerTextField ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) {
                        Text(placeholder, style = textStyle, color = ncTertiaryLabel(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    innerTextField()
                }
            }
        )
        if (secure) {
            IconButton(onClick = { revealed = !revealed }, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = if (revealed) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                    contentDescription = stringResource(if (revealed) R.string.hide_password else R.string.show_password),
                    tint = colors.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

private enum class NcTruncation { NONE, MIDDLE, HEAD }

/**
 * A Form row with its title at the left and a value at the right (iOS's HStack { Text; Spacer;
 * Text.foregroundColor(.secondary) }). [caption] writes the value in `.caption` (12pt);
 * [truncation] keeps it on one line, giving way in the middle or at the start. With [onClick]
 * the row is a button.
 */
@Composable
private fun NcValueRow(
    label: String,
    value: String,
    caption: Boolean = false,
    truncation: NcTruncation = NcTruncation.NONE,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalAppColors.current
    val valueStyle = if (caption) {
        MaterialTheme.typography.bodyLarge.copy(fontSize = 12.sp, lineHeight = 16.sp)
    } else {
        MaterialTheme.typography.bodyLarge
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        val valueModifier = Modifier.weight(1f)
        when (truncation) {
            NcTruncation.MIDDLE -> MiddleEllipsisText(
                value,
                modifier = valueModifier,
                color = colors.textSecondary,
                textAlign = TextAlign.End,
                style = valueStyle,
            )
            NcTruncation.HEAD -> NcHeadEllipsisText(value, valueModifier, colors.textSecondary, valueStyle)
            NcTruncation.NONE -> Text(value, modifier = valueModifier, color = colors.textSecondary, style = valueStyle, textAlign = TextAlign.End)
        }
    }
}

/** One line that gives way at its START when it does not fit - iOS's `.truncationMode(.head)`,
 *  so a folder path keeps the folder's own name. */
@Composable
private fun NcHeadEllipsisText(text: String, modifier: Modifier, color: Color, style: TextStyle) {
    val measurer = rememberTextMeasurer()
    val merged = style.merge(TextStyle(color = color, textAlign = TextAlign.End))
    BoxWithConstraints(modifier) {
        val maxWidth = constraints.maxWidth
        val bounded = constraints.hasBoundedWidth
        val shown = remember(text, maxWidth, bounded, merged) {
            val fits = { candidate: String ->
                !measurer.measure(
                    AnnotatedString(candidate),
                    style = merged,
                    overflow = TextOverflow.Clip,
                    softWrap = false,
                    maxLines = 1,
                    constraints = Constraints(maxWidth = maxWidth),
                ).hasVisualOverflow
            }
            if (!bounded || fits(text)) {
                text
            } else {
                var low = 0
                var high = text.length - 1
                var best = "…"
                while (low <= high) {
                    val mid = (low + high) ushr 1
                    val candidate = "…" + text.takeLast(mid)
                    if (fits(candidate)) {
                        best = candidate
                        low = mid + 1
                    } else {
                        high = mid - 1
                    }
                }
                best
            }
        }
        Text(shown, style = merged, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip, modifier = Modifier.fillMaxWidth())
    }
}

/** A row that is only a line of `.caption` text (12pt) in [color] - notes, errors, outcomes. */
@Composable
private fun NcCaptionRow(text: String, color: Color) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Text(text, color = color, fontSize = 12.sp, lineHeight = 16.sp)
    }
}

/**
 * A Form button drawn as iOS's Label (symbol, then title) in the accent - tertiaryLabel when
 * disabled - with a spinner at the trailing edge while [busy].
 */
@Composable
private fun NcLabelButtonRow(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (enabled) KaspaTeal else ncTertiaryLabel()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, color = tint, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (busy) com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(20.dp))
    }
}

/**
 * Pick one file from the connected Nextcloud (iOS aa5d783, NextcloudFileSelectView): browsing
 * starts in the K folder, with All Files for the root; only [allowedExtensions] can be picked
 * and other files show dimmed. A K folder that doesn't exist yet reads as empty rather than an
 * error.
 */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun NextcloudFileSelectDialog(
    service: NextcloudService,
    allowedExtensions: Set<String>,
    onDismiss: () -> Unit,
    onPick: (NextcloudFile) -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val is24Hour = is24HourClock()
    val kachatFolder = service.backupFolderPath.trim('/')
    var pathStack by remember { mutableStateOf(listOf(kachatFolder)) }
    val currentPath = pathStack.last()
    var entries by remember { mutableStateOf<List<NextcloudFile>>(emptyList()) }
    var listedPath by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // iOS `NextcloudFileSelectList.load()`: on opening a folder and on pull to refresh
    suspend fun load(path: String) {
        isLoading = true
        errorMessage = null
        if (listedPath != path) entries = emptyList()
        // "KaChat" -> "K" settled before anything is listed (iOS 961fc05a, M3): a start in the
        // old folder the move just renamed starts in the new one.
        service.migrateLegacyFolderIfNeeded()
        val settled = service.backupFolderPath.trim('/')
        if (pathStack.size == 1 && path == kachatFolder && settled != kachatFolder) {
            pathStack = listOf(settled)
            return
        }
        try {
            entries = service.listFolder(path)
            listedPath = path
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // HTTP 404: the folder isn't there (the K folder is only made on the first export or backup)
            if (e.message?.trim() == "Nextcloud returned HTTP 404.") {
                entries = emptyList()
                listedPath = path
            } else {
                errorMessage = UserFacingError.message(e, "Could not load this folder.")
            }
        }
        isLoading = false
    }
    LaunchedEffect(currentPath) { load(currentPath) }
    val pullRefresh = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    LaunchedEffect(pullRefresh.isRefreshing) {
        if (pullRefresh.isRefreshing) {
            load(currentPath)
            pullRefresh.endRefresh()
        }
    }

    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
            // iOS 26's bar: "Cancel" on the first page and the back chevron on a folder opened from it; "All Files" on
            // the first page while it isn't All Files already, which swaps the first page for the files root.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pathStack.size > 1) {
                    SheetBarBackButton({ pathStack = pathStack.dropLast(1) })
                } else {
                    SheetBarButton(stringResource(R.string.cancel), onClick = onDismiss)
                }
                Text(
                    currentPath.substringAfterLast('/').ifEmpty { "Nextcloud" },
                    color = colors.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 17.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                if (pathStack.size == 1 && currentPath.isNotEmpty()) {
                    SheetBarButton(stringResource(R.string.pnc_all_files), onClick = { pathStack = listOf("") })
                }
            }
            HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
            Box(Modifier.weight(1f).nestedScroll(pullRefresh.nestedScrollConnection)) {
                androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()) {
                    errorMessage?.let { message ->
                        item(key = "error") {
                            Text(
                                message,
                                color = colors.danger,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }
                    }
                    items(entries.size) { index ->
                        val file = entries[index]
                        // iOS: a file it can't import shows in the secondary colour and can't be tapped
                        val pickable = file.isDirectory || file.name.substringAfterLast('.', "").lowercase() in allowedExtensions
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = pickable) {
                                    if (file.isDirectory) pathStack = pathStack + file.path.trim('/') else onPick(file)
                                }
                                .padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                when {
                                    file.isDirectory -> Icons.Default.Folder
                                    pickable -> Icons.Default.Description
                                    else -> Icons.Outlined.Description
                                },
                                contentDescription = null,
                                tint = if (file.isDirectory || pickable) KaspaTeal else colors.textSecondary,
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(file.name, color = if (pickable) colors.textPrimary else colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!file.isDirectory) {
                                    // iOS `detail(for:)`: "size · date"
                                    val detail = listOfNotNull(
                                        file.size?.let { com.kachat.app.util.IosByteCount.format(context, it) },
                                        file.modifiedMs?.let { com.kachat.app.util.IosDateStyle.mediumDateShortTime(it, is24Hour) },
                                    ).joinToString(" · ")
                                    if (detail.isNotEmpty()) {
                                        Text(detail, color = colors.textSecondary, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                            if (file.isDirectory) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = colors.textSecondary)
                        }
                        HorizontalDivider(Modifier.padding(start = 52.dp), color = colors.divider, thickness = 0.5.dp)
                    }
                    if (!isLoading && entries.isEmpty() && errorMessage == null) {
                        item(key = "empty") {
                            Text(
                                stringResource(R.string.pnc_folder_empty),
                                color = colors.textSecondary,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }
                if (isLoading && entries.isEmpty()) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = KaspaTeal, modifier = Modifier.align(Alignment.Center))
                }
                androidx.compose.material3.pulltorefresh.PullToRefreshContainer(state = pullRefresh, modifier = Modifier.align(Alignment.TopCenter))
            }
        }
    }
}
