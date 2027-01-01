package com.kachat.app.ui.screens

import kotlinx.coroutines.launch
import com.kachat.app.ui.components.messageHold
import com.kachat.app.ui.components.rememberMessageHold
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.outlined.ArrowCircleUp
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Tag
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import kotlinx.coroutines.flow.first
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.services.LinkPreviewData
import com.kachat.app.services.LinkPreviewService
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue

private val VIDEO_HOSTS = setOf("youtube.com", "www.youtube.com", "youtu.be", "m.youtube.com")

/** Rich link-preview card shown below a chat bubble's text when the message contains a link -
 *  mirrors iMessage. Renders nothing while the fetch is in flight, rather than a placeholder that
 *  could flash or look broken. If no preview data is found (a bare/broken link, or a site with no
 *  Open Graph tags), falls back to [fallbackText] if given, else renders nothing. Used by
 *  [MessageBubble] and `GroupMessageBubble`.
 *
 *  [txId] is the owning message's transaction id, for the "View in Explorer" long-press action -
 *  matches every other bubble type's identical action ([MessageBubble]'s
 *  `kaspaExplorer.txUrl(message.id)` call site). */
@Composable
fun LinkPreviewCard(
    url: String,
    txId: String,
    kaspaExplorer: KaspaExplorer = KaspaExplorer.default,
    /** Non-null only when this card is standing in for the *entire* message (nothing but a bare
     *  link, no separate text bubble shown alongside it) - shown as a plain tappable-link bubble
     *  if the fetch finds no preview data, so the message doesn't render as nothing at all. Null
     *  when used alongside a real text bubble, where showing nothing on failure is correct since
     *  the message's own text is already visible. Mirrors iOS's `LinkPreviewCardView.fallbackText`. */
    fallbackText: String? = null,
    /** Enters the chat's message multi-select mode with this message pre-selected - null disables
     *  the "Select" long-press menu option entirely. Mirrors [MessageBubble]'s onSelect. */
    onSelect: (() -> Unit)? = null,
    /** Double-tapping the preview opens the owning message's quick-reaction menu (reactions +
     *  reply), exactly like double-tapping a normal message bubble. Null disables it. A single tap
     *  shows the link's choices, as holding it does ([tapShowsChoices]; iOS 1e8a5e22, audit
     *  2026-12-06 M9). Mirrors iOS's `LinkPreviewCardView.onDoubleTap`. */
    onDoubleTap: (() -> Unit)? = null,
    /** Whether the owning message is ours - only the inline Nextcloud voice-note bubble cares
     *  (it takes the sent/received colours like an on-chain voice note); the cards are neutral. */
    isOutgoing: Boolean = false,
    /** Privacy gate (2026-08 audit, decision 5A, matching iOS): rendering a preview fetches the
     *  stranger-controlled URL from THIS device, revealing the reader's IP and that the message
     *  was seen. True (the default) fetches on render — for accepted/handshaken 1:1 contacts,
     *  group messages, and the user's own sent messages. False renders a "Tap to load preview"
     *  placeholder instead and only fetches after an explicit tap — for non-accepted 1:1
     *  senders. */
    autoFetch: Boolean = true,
    /** The 1:1 photos rule ([com.kachat.app.repository.ChatRepository.photosUnlockAt]): a card can
     *  show the linked site's picture, or the shared photo itself, so until that unlocks nothing
     *  is fetched and the card is the same Tap to View tile a held photo gets (iOS 4f8e14bb,
     *  2251f15c). */
    photosBlocked: Boolean = false,
    blockedSenderName: String = "",
    /** KaPost: the card fills the post's column, as on X, instead of a chat bubble's 260 dp (iOS
     *  961fc05a `fillsWidth`, owner 2026-11-25: the card sat short of the edge on an opened post). */
    fillsWidth: Boolean = false,
    /** Reply among the card's choices, as a link's choices have it in a text bubble; null leaves
     *  it out (iOS 1e8a5e22 `onReply`). */
    onReply: (() -> Unit)? = null,
    /** Chats show a link's choices on a tap (owner, 2026-12-06); KaPost passes false and opens the
     *  link, as the feed always has (iOS 1e8a5e22 `tapShowsChoices`, audit 2026-12-06 M9). Nextcloud
     *  photos, videos and PDFs open their viewer either way. */
    tapShowsChoices: Boolean = true,
) {
    // An in-app KaChat link (a shared profile or payment request) is previewed LOCALLY: no
    // metadata fetch, and therefore no stranger tap-to-load gate either. Handled here rather than
    // only at the call sites so every bubble type that already renders a preview card - 1:1 and
    // group alike - picks up the https form of the contract for free.
    val internalRef = remember(url) { KaChatLink.parse(url) }
    if (internalRef != null) {
        KaChatInternalLinkCard(
            ref = internalRef,
            url = url,
            txId = txId,
            kaspaExplorer = kaspaExplorer,
            onSelect = onSelect,
            onDoubleTap = onDoubleTap
        )
        return
    }

    // Held photos fetch nothing until tapped open (iOS 2251f15c); that, or the rule lifting,
    // runs the fetch below.
    if (photosBlocked && !HeldPhotoReveals.isRevealed(txId)) {
        HeldPhotoTile(blockedSenderName, 220.dp, 160.dp) { HeldPhotoReveals.reveal(txId) }
        return
    }

    val previewContext = LocalContext.current
    // Data Saver, as iPhone's Low Data Mode: a tap loads it (iOS 03fbc59c, audit 2026-12-26)
    val loadsItself = autoFetch && !remember(url) { com.kachat.app.services.DataSaver.isOn(previewContext) }
    // An answer already here shows at once, one waiting for a tap included (iOS `cachedResultIfKnown`).
    val known = remember(url) { LinkPreviewService.cachedPreview(url) }
    var fetchApproved by remember(url, loadsItself) { mutableStateOf(loadsItself) }
    var preview by remember(url) { mutableStateOf<LinkPreviewData?>(known?.data) }
    var hasFinishedLoading by remember(url) { mutableStateOf(known != null) }

    if (!fetchApproved && !(hasFinishedLoading && (preview != null || fallbackText != null))) {
        TapToLoadPreviewBubble(
            url = url,
            txId = txId,
            kaspaExplorer = kaspaExplorer,
            onLoad = { fetchApproved = true },
            onSelect = onSelect,
            onDoubleTap = onDoubleTap,
            onReply = onReply,
            fillsWidth = fillsWidth,
        )
        return
    }

    LaunchedEffect(url, fetchApproved) {
        if (hasFinishedLoading) return@LaunchedEffect
        preview = LinkPreviewService.fetchPreview(url)
        hasFinishedLoading = true
    }

    if (hasFinishedLoading && preview != null) {
        val data = preview!!
        if (data.nextcloudShareRevoked) {
            // The server says this share is gone. Showing the dead URL would leave the sender's
            // server address in the transcript for a link nobody can open, which is the opposite
            // of why they shared through their own cloud - so the row says only that it is gone.
            RevokedShareTile(txId = txId, kaspaExplorer = kaspaExplorer, onSelect = onSelect, onDoubleTap = onDoubleTap, onReply = onReply)
        } else if (data.nextcloudMedia == "image" || data.nextcloudMedia == "video") {
            // Nextcloud media renders as a bare photo/video bubble (like a sent photo), not a
            // titled link card — the media IS the message. Mirrors iOS's nextcloudMediaBubble.
            NextcloudMediaBubble(data = data, url = url, txId = txId, kaspaExplorer = kaspaExplorer, onSelect = onSelect, onDoubleTap = onDoubleTap, onReply = onReply, tapShowsChoices = tapShowsChoices)
        } else if (data.nextcloudMedia == "audio" && data.mediaDownloadUrl != null) {
            // A voice note sent through Nextcloud plays right here, like an on-chain one - no
            // file card, no separate player. Mirrors iOS's NextcloudAudioBubble.
            NextcloudAudioBubble(data = data, url = url, txId = txId, kaspaExplorer = kaspaExplorer, isOutgoing = isOutgoing, onSelect = onSelect, onDoubleTap = onDoubleTap, onReply = onReply)
        } else if (data.nextcloudMedia != null) {
            // PDF/generic files get an attachment card: icon + filename + kind/size caption.
            NextcloudAttachmentCard(data = data, url = url, txId = txId, kaspaExplorer = kaspaExplorer, onSelect = onSelect, onDoubleTap = onDoubleTap, onReply = onReply, tapShowsChoices = tapShowsChoices)
        } else {
            LinkPreviewCardContent(data = data, url = url, txId = txId, kaspaExplorer = kaspaExplorer, onSelect = onSelect, onDoubleTap = onDoubleTap, fillsWidth = fillsWidth, onReply = onReply, tapShowsChoices = tapShowsChoices)
        }
    } else if (hasFinishedLoading && fallbackText != null) {
        LinkPreviewFallbackBubble(text = fallbackText, url = url, txId = txId, kaspaExplorer = kaspaExplorer, onSelect = onSelect, onDoubleTap = onDoubleTap, onReply = onReply, tapShowsChoices = tapShowsChoices)
    }
}

/**
 * A voice note that was sent through Nextcloud: the same play button, duration and colours as an
 * on-chain voice note, downloaded once from the share's `/download` endpoint and kept for the
 * bubble's life, with a loading state and tap-to-retry. Long-press offers what every message
 * does here - no Copy Link, since a share link is the address of someone's file.
 */
@Composable
private fun NextcloudAudioBubble(
    data: LinkPreviewData,
    url: String,
    txId: String,
    kaspaExplorer: KaspaExplorer,
    isOutgoing: Boolean,
    onSelect: (() -> Unit)?,
    onDoubleTap: (() -> Unit)?,
    onReply: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val download = data.mediaDownloadUrl ?: return
    var file by remember(download) { mutableStateOf<java.io.File?>(null) }
    var failed by remember(download) { mutableStateOf(false) }
    var attempt by remember(download) { mutableStateOf(0) }
    val hold = rememberLinkHold(url, txId, kaspaExplorer, onSelect, onReply = onReply)

    LaunchedEffect(download, attempt) {
        if (file != null) return@LaunchedEffect
        failed = false
        val fetched = LinkPreviewService.downloadToCacheFile(context, download, maxBytes = 30_000_000L)
        if (fetched != null && fetched.length() > 0) file = fetched else failed = true
    }

    Box(Modifier.messageHold(hold)) {
        val ready = file
        if (ready != null) {
            AudioFileBubble(
                file = ready,
                isSent = isOutgoing,
                onLongPress = { hold.lift() },
                onDoubleClick = { onDoubleTap?.invoke() },
            )
        } else {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (isOutgoing) LocalAppColors.current.surfaceVariant else LocalAppColors.current.surface)
                    .pointerInput(failed, onDoubleTap != null) {
                        detectTapGestures(
                            onTap = { if (failed) attempt++ },
                            onLongPress = { hold.lift() },
                            onDoubleTap = doubleTapIfSet(onDoubleTap),
                        )
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .widthIn(min = 150.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (failed) {
                    Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(28.dp))
                } else {
                    com.kachat.app.ui.theme.IosActivityIndicator(modifier = Modifier.size(22.dp), color = KaspaTeal, strokeWidth = 2.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text(if (failed) stringResource(R.string.voice_message_unavailable) else stringResource(R.string.voice_message), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)
                    Text(if (failed) stringResource(R.string.tap_to_retry) else stringResource(R.string.loading_ellipsis), color = LocalAppColors.current.textSecondary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/**
 * A photo from someone you only just started talking to (the 1:1 photos rule,
 * [com.kachat.app.repository.ChatRepository.photosUnlockAt]): until 10 minutes after you have
 * both sent a message, each photo waits behind this tile and shows once tapped (iOS 2251f15c
 * `HeldPhotoTile`, owner 2026-11-26; before, it stayed hidden with no way to see it early).
 * Nothing about the photo is loaded until the tap.
 */
@Composable
internal fun HeldPhotoTile(senderName: String, width: androidx.compose.ui.unit.Dp, height: androidx.compose.ui.unit.Dp, onReveal: () -> Unit) {
    val view = androidx.compose.ui.platform.LocalView.current
    val tapToView = stringResource(R.string.tap_to_view)
    Column(
        modifier = Modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(12.dp))
            .background(LocalAppColors.current.surface)
            .clickable(onClickLabel = tapToView, role = androidx.compose.ui.semantics.Role.Button) {
                com.kachat.app.util.Haptics.perform(view, com.kachat.app.util.IosHaptic.SELECTION)
                onReveal()
            }
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Icon(Icons.Default.VisibilityOff, null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(24.dp))
        Text(
            stringResource(R.string.sent_a_photo, senderName),
            color = LocalAppColors.current.textSecondary,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
        )
        Text(
            tapToView,
            color = KaspaTeal,
            fontSize = 12.sp,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            modifier = Modifier
                .clip(CircleShape)
                .background(KaspaTeal.copy(alpha = 0.16f))
                .padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * Held photos ([HeldPhotoTile]) tapped open, by txId, for as long as K runs (iOS 2251f15c
 * `HeldPhotoReveals`). Once the 10 minutes are up every photo shows anyway, so nothing is saved.
 * Snapshot state: a bubble redraws as its photo is tapped open.
 */
object HeldPhotoReveals {
    private val revealed = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    fun isRevealed(txId: String): Boolean = txId.isNotEmpty() && revealed[txId] == true
    fun reveal(txId: String) {
        if (txId.isNotEmpty()) revealed[txId] = true
    }
}

/**
 * Stand-in for a Nextcloud share the server no longer serves. Deliberately carries no URL and no
 * host, and a tap does nothing; a hold offers what is left - View in Explorer and Select - never
 * Copy Link. Mirrors iOS's `revokedShareTile`.
 */
@Composable
private fun RevokedShareTile(
    txId: String,
    kaspaExplorer: KaspaExplorer,
    onSelect: (() -> Unit)?,
    onDoubleTap: (() -> Unit)?,
    onReply: (() -> Unit)? = null,
) {
    val hold = rememberLinkHold(url = null, txId, kaspaExplorer, onSelect, onReply = onReply)
    Row(
        modifier = Modifier
            .messageHold(hold)
            .clip(RoundedCornerShape(14.dp))
            // iOS: Color.primary at 5% - a faint tint of the text colour, not a card.
            .background(LocalAppColors.current.textPrimary.copy(alpha = 0.05f))
            .pointerInput(Unit, onDoubleTap != null) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                )
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            Icons.Default.VisibilityOff,
            contentDescription = null,
            tint = LocalAppColors.current.textSecondary,
            modifier = Modifier.size(17.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.file_no_longer_shared),
            color = LocalAppColors.current.textSecondary,
            fontSize = 12.sp,
        )
    }
}

/**
 * A link card's hold (iOS 345a03c3 `.messageActions { menuActions() }`): Copy Link, View in Explorer and
 * Select. Copy Link is never offered for a Nextcloud share, revoked or not: the link is the address of
 * someone's photo or file, and the preview exists so the recipient can SEE it - a hold that hands out the
 * URL to forward defeats the sender's choice to share it in one place. Decided here from the URL, with the
 * classifier the preview pipeline uses, so it holds in every card state - the tap-to-load placeholder
 * included. A null [url] is the revoked share's menu: no Open Link, no Copy Link.
 *
 * [open] puts Open Link first: the only way a link card opens in a chat since a tap shows these choices
 * (iOS 1e8a5e22 `menuActions(open:)`, audit 2026-12-06 M9). Nextcloud photos, videos and voice notes
 * leave it out; their own tap is the viewer. [onReply] adds Reply after Copy Link, as iOS orders them.
 * A tap lifts this same menu ([MessageHold.lift]).
 */
@Composable
private fun rememberLinkHold(
    url: String?,
    txId: String,
    kaspaExplorer: KaspaExplorer,
    onSelect: (() -> Unit)?,
    cornerRadius: androidx.compose.ui.unit.Dp = 16.dp,
    open: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
): com.kachat.app.ui.components.MessageHold {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    return rememberMessageHold(cornerRadius) {
        listOfNotNull(
            if (url != null && open != null) MessageActions.openLink(context, open) else null,
            if (url != null && LinkPreviewService.nextcloudShareEndpoints(url) == null) {
                MessageActions.copyLink(context) { com.kachat.app.util.copyLinkText(context, url) }
            } else null,
            onReply?.let { MessageActions.reply(context, it) },
            MessageActions.explorer(context) { uriHandler.openUri(kaspaExplorer.txUrl(txId)) },
            onSelect?.let { MessageActions.select(context, it) },
        )
    }
}

/**
 * Placeholder shown instead of an auto-fetched preview when [LinkPreviewCard]'s `autoFetch` gate
 * is off (non-accepted 1:1 senders): iOS's neutral card - a link glyph,
 * "Tap to load preview" and the link's host - fetched only on tap. Until then no request of any
 * kind leaves the device for this URL. The long-press menu still offers Copy Link / View in
 * Explorer / Select, so the message stays fully usable. Mirrors iOS's `tapToLoadCard`.
 */
@Composable
private fun TapToLoadPreviewBubble(
    url: String,
    txId: String,
    kaspaExplorer: KaspaExplorer,
    onLoad: () -> Unit,
    onSelect: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    fillsWidth: Boolean = false,
) {
    val uriHandler = LocalUriHandler.current
    // A tap still loads the preview; the hold opens the link (iOS 1e8a5e22 tapToLoadCard).
    val hold = rememberLinkHold(url, txId, kaspaExplorer, onSelect, cornerRadius = 14.dp, open = { uriHandler.openUri(url) }, onReply = onReply)
    val host = remember(url) { runCatching { android.net.Uri.parse(url).host }.getOrNull() }

    Row(
        modifier = Modifier
            .messageHold(hold)
            .then(if (fillsWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max = 260.dp))
            .sendKaspaGlass(14.dp)
            .pointerInput(url, onDoubleTap != null) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                    onTap = { onLoad() }
                )
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Link,
            contentDescription = null,
            tint = LocalAppColors.current.textSecondary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                stringResource(R.string.tap_to_load_preview),
                color = LocalAppColors.current.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            if (!host.isNullOrEmpty()) {
                MiddleEllipsisText(
                    host,
                    color = LocalAppColors.current.textSecondary,
                    fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun LinkPreviewFallbackBubble(text: String, url: String, txId: String, kaspaExplorer: KaspaExplorer, onSelect: (() -> Unit)? = null, onDoubleTap: (() -> Unit)? = null, onReply: (() -> Unit)? = null, tapShowsChoices: Boolean = true) {
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val hold = rememberLinkHold(url, txId, kaspaExplorer, onSelect, open = { uriHandler.openUri(url) }, onReply = onReply)

    Text(
        text,
        color = LocalAppColors.current.textPrimary,
        modifier = Modifier
            .messageHold(hold)
            .widthIn(max = 280.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(LocalAppColors.current.incomingBubble) // iOS systemGray5
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .pointerInput(url, onDoubleTap != null, tapShowsChoices) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                    // its choices, never the link straight away (iOS 1e8a5e22, audit 2026-12-06 M9)
                    onTap = { if (tapShowsChoices) hold.lift() else uriHandler.openUri(url) }
                )
            }
    )
}

/**
 * Bare media bubble for a Nextcloud public-share link — just the poster image at its real aspect
 * ratio (no title/description/site chrome), centered play badge for videos. Tap: photos open the
 * in-app full-screen viewer; videos hand the `/download` URL (streams via range requests) to the
 * system player via ACTION_VIEW — the app deliberately has no bundled media player dependency.
 * Long-press menu matches every other link preview's.
 */
@Composable
private fun NextcloudMediaBubble(data: LinkPreviewData, url: String, txId: String, kaspaExplorer: KaspaExplorer, onSelect: (() -> Unit)? = null, onDoubleTap: (() -> Unit)? = null, onReply: (() -> Unit)? = null, tapShowsChoices: Boolean = true) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val isVideo = data.nextcloudMedia == "video"
    val couldNotLoad = stringResource(R.string.nc_could_not_load_file)

    // No Open Link: the viewer is this card's tap (iOS 1e8a5e22 `menuActions()`).
    val hold = rememberLinkHold(url, txId, kaspaExplorer, onSelect, cornerRadius = 18.dp, onReply = onReply)
    var showPhotoViewer by remember { mutableStateOf(false) }
    val playerScope = androidx.compose.runtime.rememberCoroutineScope()

    Box(
        modifier = Modifier
            .messageHold(hold)
            .clip(RoundedCornerShape(18.dp))
            .pointerInput(url, onDoubleTap != null, tapShowsChoices) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                    onTap = {
                        val download = data.mediaDownloadUrl
                        when {
                            // nothing to view: its choices in a chat (iOS 1e8a5e22, audit 2026-12-06 M9)
                            download == null -> if (tapShowsChoices) hold.lift() else uriHandler.openUri(url)
                            isVideo -> {
                                // No media3/ExoPlayer in this app — the system player streams it.
                                playerScope.launch {
                                    // it follows any redirect: a link's server must be a public one first
                                    val playable = LinkPreviewService.mediaUrlSafeForPlayer(download)
                                    try {
                                        // refused: said, never a link that opens nothing (iOS 3404f8b7)
                                        if (playable == null) IosToasts.error(couldNotLoad)
                                        else context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(android.net.Uri.parse(playable), "video/*")
                                        })
                                    } catch (e: Exception) {
                                        uriHandler.openUri(url)
                                    }
                                }
                            }
                            else -> showPhotoViewer = true
                        }
                    }
                )
            },
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = data.imageUrl,
            contentDescription = data.title,
            imageLoader = LinkPreviewService.previewImageLoader(context),
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .widthIn(max = 240.dp)
                .heightIn(max = 320.dp),
            loading = {
                Box(
                    modifier = Modifier
                        .size(width = 240.dp, height = 180.dp)
                        .background(LocalAppColors.current.surface),
                    contentAlignment = Alignment.Center
                ) {
                    com.kachat.app.ui.theme.IosActivityIndicator(color = LocalAppColors.current.textSecondary, modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            },
            error = {
                Box(
                    modifier = Modifier
                        .size(width = 240.dp, height = 180.dp)
                        .background(LocalAppColors.current.surface),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        if (isVideo) Icons.Default.Movie else Icons.Default.Photo,
                        contentDescription = null,
                        tint = LocalAppColors.current.textSecondary
                    )
                }
            }
        )
        if (isVideo) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(10.dp),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, tint = Color.White)
            }
        }
    }

    if (showPhotoViewer && data.mediaDownloadUrl != null) {
        NextcloudPhotoViewerDialog(
            downloadUrl = data.mediaDownloadUrl,
            onDismiss = { showPhotoViewer = false }
        )
    }
}

/**
 * Attachment card for non-visual Nextcloud shares (audio/pdf/generic file): leading kind icon,
 * filename, and a "KIND · SIZE" caption. Tap: audio streams via the system player (ACTION_VIEW,
 * same approach as video); PDFs open the in-app PdfRenderer viewer; everything else opens the
 * SHARE url in the browser — Nextcloud's web viewer is the only renderer for Office docs.
 */
@Composable
private fun NextcloudAttachmentCard(data: LinkPreviewData, url: String, txId: String, kaspaExplorer: KaspaExplorer, onSelect: (() -> Unit)? = null, onDoubleTap: (() -> Unit)? = null, onReply: (() -> Unit)? = null, tapShowsChoices: Boolean = true) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val kind = data.nextcloudMedia ?: "file"

    var showPdfViewer by remember { mutableStateOf(false) }
    // Open Link is the PDF viewer for a PDF, Nextcloud's own web viewer for anything else - the
    // only thing that can render an Office doc (iOS 1e8a5e22 `menuActions(open:)`).
    val hold = rememberLinkHold(
        url, txId, kaspaExplorer, onSelect,
        open = { if (kind == "pdf" && data.mediaDownloadUrl != null) showPdfViewer = true else uriHandler.openUri(url) },
        onReply = onReply,
    )

    val icon = when (kind) {
        "audio" -> Icons.Default.GraphicEq
        "pdf" -> Icons.Default.PictureAsPdf
        else -> Icons.Default.Description
    }
    val kindLabel = when (kind) {
        "audio" -> "AUDIO"
        "pdf" -> "PDF"
        else -> data.title?.substringAfterLast('.', "")?.takeIf { it.isNotEmpty() }?.uppercase() ?: "FILE"
    }
    val sizeText = data.mediaByteSize?.let { com.kachat.app.util.IosByteCount.format(context, it) }
    val caption = listOfNotNull(kindLabel, sizeText).joinToString(" · ")

    Row(
        modifier = Modifier
            .messageHold(hold)
            .widthIn(max = 260.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(LocalAppColors.current.surface)
            .pointerInput(url, onDoubleTap != null, tapShowsChoices) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                    onTap = {
                        val download = data.mediaDownloadUrl
                        when {
                            kind == "audio" && download != null -> {
                                // Same system-player streaming approach as video.
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(android.net.Uri.parse(download), "audio/*")
                                    })
                                } catch (e: Exception) {
                                    uriHandler.openUri(url)
                                }
                            }
                            kind == "pdf" && download != null -> showPdfViewer = true
                            // anything else: its choices in a chat (iOS 1e8a5e22, audit 2026-12-06 M9)
                            tapShowsChoices -> hold.lift()
                            else -> uriHandler.openUri(url)
                        }
                    }
                )
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = LocalAppColors.current.textSecondary, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                data.title ?: stringResource(R.string.composer_file),
                color = LocalAppColors.current.textPrimary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                caption,
                color = LocalAppColors.current.textSecondary,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }

    if (showPdfViewer && data.mediaDownloadUrl != null) {
        NextcloudPdfViewerDialog(
            downloadUrl = data.mediaDownloadUrl,
            shareUrl = url,
            onDismiss = { showPdfViewer = false }
        )
    }
}

@Composable
private fun LinkPreviewCardContent(data: LinkPreviewData, url: String, txId: String, kaspaExplorer: KaspaExplorer, onSelect: (() -> Unit)? = null, onDoubleTap: (() -> Unit)? = null, fillsWidth: Boolean = false, onReply: (() -> Unit)? = null, tapShowsChoices: Boolean = true) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val isVideoLink = remember(url) {
        runCatching { java.net.URI(url).host?.lowercase() }.getOrNull() in VIDEO_HOSTS
    }

    val hold = rememberLinkHold(url, txId, kaspaExplorer, onSelect, cornerRadius = 14.dp, open = { uriHandler.openUri(url) }, onReply = onReply)

    Column(
        modifier = Modifier
            .messageHold(hold)
            .then(if (fillsWidth) Modifier.fillMaxWidth() else Modifier.widthIn(max = 260.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(LocalAppColors.current.surface)
            .pointerInput(url, onDoubleTap != null, tapShowsChoices) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                    // In a chat its choices, Open Link first, never the link straight away; KaPost
                    // opens it (iOS 1e8a5e22 `handleTap`, audit 2026-12-06 M9).
                    onTap = { if (tapShowsChoices) hold.lift() else uriHandler.openUri(url) }
                )
            }
    ) {
        if (data.imageUrl != null) {
            Box {
                // Load the OG image with a real browser UA + Referer (the page it came from).
                // Image CDNs like cdninstagram/fbcdn 403 the header-less request Coil sends by
                // default, which is why Instagram previews showed no picture. Mirrors iOS's
                // LinkPreviewService.imageData(referer:).
                // The page's address goes only to the page's own site: an image on another server
                // never learns which link was opened (iOS d7c56280).
                val imageRequest = remember(data.imageUrl, data.url) {
                    ImageRequest.Builder(context)
                        .data(data.imageUrl)
                        .addHeader("User-Agent", LinkPreviewService.BROWSER_USER_AGENT)
                        .apply { if (LinkPreviewService.isSameSite(data.imageUrl, data.url)) addHeader("Referer", data.url) }
                        // a KaPost card's image: every redirect held to the same allow-list (iOS)
                        .apply {
                            if (com.kachat.app.services.KaPostLinkPreviewPolicy.isMarkedForPreview(data.url)) {
                                tag(LinkPreviewService.RedirectGate::class.java, LinkPreviewService.RedirectGate { next ->
                                    com.kachat.app.services.KaPostLinkPreviewPolicy.allowsImage(next, data.url)
                                })
                            }
                        }
                        .crossfade(true)
                        .build()
                }
                // No loading/error slots, so no subcomposition: this card sits in chat bubbles,
                // where a subcomposition per row costs on every scroll.
                coil.compose.AsyncImage(
                    model = imageRequest,
                    contentDescription = null,
                    imageLoader = LinkPreviewService.previewImageLoader(context),
                    contentScale = ContentScale.Crop,
                    // The picture takes the card's width, never its own (iOS 961fc05a); taller
                    // in a KaPost's full-width card, and as high as it needs when it has to be seen
                    // whole (X's picture of a post, iOS 5f571d4d `imageAspect`).
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            data.imageAspect?.let { Modifier.aspectRatio(it) }
                                ?: Modifier.height(if (fillsWidth) 190.dp else 140.dp)
                        )
                )
                if (isVideoLink) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f))
                            .padding(10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = Color.White
                        )
                    }
                }
            }
        }

        Column(modifier = Modifier.padding(10.dp)) {
            if (!data.title.isNullOrEmpty()) {
                Text(
                    data.title,
                    color = LocalAppColors.current.textPrimary,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!data.description.isNullOrEmpty()) {
                Text(
                    data.description,
                    color = LocalAppColors.current.textSecondary,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (!data.siteName.isNullOrEmpty()) {
                Text(
                    data.siteName.uppercase(),
                    color = LocalAppColors.current.textSecondary,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// In-app KaChat links (shared with iOS - both platforms emit and accept exactly these forms)
// ---------------------------------------------------------------------------------------------

/**
 * A KaChat link found in message text. These are the ONLY links that never touch the network for
 * a preview: everything the card shows is built from the link itself plus whatever text it was
 * pasted with, and tapping one routes inside the app instead of handing the URL to a browser.
 *
 * Wire forms (identical on iOS):
 *   Profile        kachat://profile/<address>   https://share.kdigitalfreedom.app/u/<address>
 *   Payment req.   kachat://pay/<address>?...   https://share.kdigitalfreedom.app/pay/<address>?amount=<KAS>&memo=<text>[&chat=1]&by=<address>&sig=<hex>
 *                  (see [com.kachat.app.models.PaymentRequest], iOS c6851d6 / 7c71a98)
 *   KaPost post    kachat://kapost/<txid>       https://share.kdigitalfreedom.app/post/<txid>
 *                  (or KaPost's own kaposts://kapost/<txid>; iOS a8a5807a)
 *   Public chat    kachat://broadcast/<room>    https://share.kdigitalfreedom.app/broadcast/<room>
 *                  (or kaposts://broadcast/<room>; iOS 148a5331)
 *   Hub card       kachat://hub/<card>          https://share.kdigitalfreedom.app/hub/<card>
 *   Kaspa gift     kachat://gift/open#<code>    https://share.kdigitalfreedom.app/gift/open#<code>
 *                  (iOS bbb15042: the code opens the gift, so it's never fetched, logged or previewed)
 *   KaPay's own    kapay://profile/<address>, kapay://pay/<address>?... (and kachatwallet://):
 *                  registered here since KaPay retired (iOS 148a5331), same targets as kachat://
 *
 * A profile's `<address>` is a full Kaspa address; in the web form a mainnet address drops its
 * `kaspa:` prefix (the app writes it without, so the link reads cleanly) and a missing prefix
 * means mainnet.
 *
 * The web forms open on either of [KaChatLink.LINK_HOSTS]: share.kdigitalfreedom.app, the one K
 * writes since 2026-12-04, and kachat.app, for every link shared before and the other apps' until
 * they move (iOS bbb15042). Links from before those, on kachat.duckdns.org, are ordinary web links.
 *
 * A KaPost post link opens the post in KaPost, and a Public Chat room link the room: both are back
 * in KaChat (iOS 148a5331, 2026-11-21). A post card is the one internal link that reads the
 * network - the post's author and text, from the indexer
 * ([com.kachat.app.services.KaPostPreviewLoader]), never the link's host. Room names are
 * re-validated from scratch ([com.kachat.app.services.publicchats.PublicChatLink.normalizeAndValidateChannel]):
 * a malformed or hostile name is rejected outright, never joined.
 */
sealed class KaChatLinkRef {
    /** Someone's KaChat profile: opens their User Info, contact or not (iOS 81df734). Always a
     *  full, valid address. */
    data class Profile(val address: String) : KaChatLinkRef()
    /** A request to be paid: opens Send Kaspa with the address, amount and memo filled in - or,
     *  your own, shows it to copy or share again (iOS c6851d6, 1fe8388). Every field validated,
     *  and a signed one only when its signature checks out. */
    data class PaymentRequest(val request: com.kachat.app.models.PaymentRequest) : KaChatLinkRef()
    /** A post on KaPost: opens it in the feed (iOS 148a5331; [KaPostsDeepLink]). */
    data class KaPost(val txId: String) : KaChatLinkRef()
    /** A Public Chats room: opens it, joining it first once asked (iOS 148a5331
     *  `KaChatInternalLink.publicChatRoom`, [PublicChatLinkRouter]). Always a validated name. */
    data class PublicChatRoom(val channel: String) : KaChatLinkRef()
    /** A Kaspa Hub card (Explorer, KaPlay, Portfolio...): opens that section, wherever it lives
     *  (iOS 961fc05a `KaChatInternalLink.hubSection`, 2026-11-25: a hold on a Hub card copies it).
     *  `https://share.kdigitalfreedom.app/hub/<slug>` or `kachat://hub/<slug>` ([HubCardLinks]). */
    data class HubSection(val tab: com.kachat.app.ui.AppTab) : KaChatLinkRef()
    /** A Kaspa Gift anyone with the link can open (iOS bbb15042 `KaChatInternalLink.gift`). Held in
     *  memory only, and never printed: the link is what opens it. */
    data class Gift(val link: com.kachat.app.services.covenants.KaspaGiftLink) : KaChatLinkRef() {
        override fun toString(): String = "Gift"
    }
    /** An invite for someone new (iOS 7e0a520b `KaChatInternalLink.invite`): the gift's link and page, told apart by its
     *  code. Never printed either. */
    data class Invite(val link: com.kachat.app.services.invites.InviteLink) : KaChatLinkRef() {
        override fun toString(): String = "Invite"
    }
    /** Someone's gift request link (iOS b4ca4a7b `KaChatInternalLink.giftAsk`): someone new asks them for a gift.
     *  `https://share.kdigitalfreedom.app/ask/<address>`; the address is checked as a profile link's is. */
    data class GiftAsk(val link: com.kachat.app.services.covenants.GiftAskLink) : KaChatLinkRef()
}

/** [raw] is the exact link substring as it appears in the message, [range] where it sits in it. */
data class KaChatLinkMatch(val range: IntRange, val raw: String, val ref: KaChatLinkRef)

object KaChatLink {
    /** The only host the app ever writes into a share (owner, 2026-12-04; kachat.app before, iOS
     *  bbb15042 `universalLinkHost`). With K installed the link opens the app; without it the site
     *  shows the profile with download buttons - and it unfurls a preview in every chat app, which a
     *  bare kachat:// line does nowhere. */
    const val WEB_HOST = "share.kdigitalfreedom.app"

    /** Read and opened as ours: kachat.app too, for every link shared before and the other apps'
     *  until they move (iOS bbb15042 `linkHosts`). */
    val LINK_HOSTS: Set<String> = setOf(WEB_HOST, "kachat.app")

    /** [LINK_HOSTS] in a pattern, the old one with or without its `www.`, as iOS matches them. Always
     *  followed by a path, so a port, a user name or a longer host never matches. */
    const val LINK_HOST_PATTERN = """(?:(?:www\.)?kachat\.app|share\.kdigitalfreedom\.app)"""

    /** Whether a web link's host is one K opens, with or without `www.`. */
    fun isLinkHost(host: String?): Boolean {
        val clean = host?.lowercase()?.removePrefix("www.") ?: return false
        return clean in LINK_HOSTS
    }

    /** A KaPost post's link (iOS 148a5331 `KaChatInternalLink.kaPost`): the https form a share
     *  writes. */
    fun kaPostWebUrl(txId: String) = "https://$WEB_HOST/post/$txId"
    /** The one builder both share buttons use - your own Profile and anyone's User Info - so the
     *  two links cannot drift apart: share.kdigitalfreedom.app/u/<address>, trimmed and lowercased (iOS 44d5fa4). */
    fun profileWebUrl(address: String) =
        "https://$WEB_HOST/u/${address.trim().lowercase().removePrefix("kaspa:")}"

    // The trailing segment deliberately excludes '/', '?' and '#' so a link can never carry a
    // second path component, a query string or a fragment into the app.
    private val LINK_REGEX = Regex(
        """(?:(?:kachat|kapay)://(profile)/|https?://$LINK_HOST_PATTERN/(u)/)([^\s/?#]+)""",
        RegexOption.IGNORE_CASE
    )
    // A payment request carries a query, so it has its own pattern: everything up to whitespace
    // or a quote/angle bracket, as iOS matches it (the memo inside is percent-encoded).
    private val PAY_LINK_REGEX = Regex(
        """(?:(?:kachat|kapay)://pay/|https?://$LINK_HOST_PATTERN/pay/)([^\s<>"']+)""",
        RegexOption.IGNORE_CASE
    )
    // A KaPost post link: KaChat's form, KaPost's own scheme, or the site's page (iOS a8a5807a).
    private val KAPOST_LINK_REGEX = Regex(
        """(?:kachat://kapost/|kaposts://kapost/|https?://$LINK_HOST_PATTERN/post/)([^\s<>"']+)""",
        RegexOption.IGNORE_CASE
    )
    // A Public Chats room link (iOS 148a5331): the name is checked by PublicChatLink.parse.
    private val ROOM_LINK_REGEX = Regex(
        """(?:kachat://broadcast/|kaposts://broadcast/|https?://$LINK_HOST_PATTERN/broadcast/)[^\s<>"']+""",
        RegexOption.IGNORE_CASE
    )
    // A Kaspa Hub card's link (iOS 961fc05a): one fixed word naming the card ([HubCardLinks]).
    private val HUB_LINK_REGEX = Regex(
        """(?:kachat://hub/|https?://$LINK_HOST_PATTERN/hub/)([^\s<>"']+)""",
        RegexOption.IGNORE_CASE
    )
    // A Kaspa Gift's link (iOS bbb15042): one path word, the code after the "#".
    private val GIFT_LINK_REGEX = Regex(
        """(?:kachat://gift/|https?://$LINK_HOST_PATTERN/gift/)([^\s<>"']+)""",
        RegexOption.IGNORE_CASE
    )
    // A gift request link (iOS b4ca4a7b): one address, as a profile link's.
    private val ASK_LINK_REGEX = Regex(
        """(?:kachat://ask/|https?://$LINK_HOST_PATTERN/ask/)([^\s<>"']+)""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_PUNCTUATION = setOf('.', ',', '!', '?', ';', ':', '\'', '"', ')', ']', '}', '>')

    /** True when [raw] is nothing but one of these links (no surrounding text). */
    fun parse(raw: String): KaChatLinkRef? {
        var trimmed = raw.trim()
        // kachatwallet:// was KaPay's name before KaPay: the same targets as kapay://.
        if (trimmed.startsWith("kachatwallet://", ignoreCase = true)) {
            trimmed = "kapay://" + trimmed.substring("kachatwallet://".length)
        }
        if (ROOM_LINK_REGEX.matchEntire(trimmed) != null) {
            return com.kachat.app.services.publicchats.PublicChatLink.parse(trimmed)?.let(KaChatLinkRef::PublicChatRoom)
        }
        PAY_LINK_REGEX.matchEntire(trimmed)?.let { return paymentRequestRef(it.groupValues[1]) }
        KAPOST_LINK_REGEX.matchEntire(trimmed)?.let { return kaPostRef(it.groupValues[1]) }
        HUB_LINK_REGEX.matchEntire(trimmed)?.let { return hubRef(it.groupValues[1]) }
        GIFT_LINK_REGEX.matchEntire(trimmed)?.let { return giftRef(it.groupValues[1]) }
        ASK_LINK_REGEX.matchEntire(trimmed)?.let { return giftAskRef(it.groupValues[1]) }
        val match = LINK_REGEX.matchEntire(trimmed) ?: return null
        return refFor(match)
    }

    /** No form can appear without "kachat" (the scheme and the old host), "kaposts://", "kapay://" or
     *  the new host - the cheap bail-out for nearly every message. */
    fun mayHoldLink(text: String): Boolean =
        text.contains("kachat", ignoreCase = true) || text.contains("kaposts://", ignoreCase = true) ||
            text.contains("kapay://", ignoreCase = true) || text.contains(WEB_HOST, ignoreCase = true)

    /** Past this a text is a photo, voice note or other payload. Above a post's 25,000 bytes, so long posts keep their
     *  K-link cards (iOS 1c54aa68 `maxLinkTextBytes`, audit 2026-12-10-2 L1). */
    const val MAX_LINK_TEXT_BYTES = 32_768

    /** Whether [text] is worth scanning for a K link: never over [MAX_LINK_TEXT_BYTES] in UTF-8, nor a payload, whose
     *  first visible character is `{` (iOS 1c54aa68 `KaChatInternalLink.match`, audit 2026-12-10 M14). */
    fun mayScan(text: String): Boolean {
        if (text.length > MAX_LINK_TEXT_BYTES) return false
        // under a third of the cap in characters can't pass it in bytes
        if (text.length * 3 > MAX_LINK_TEXT_BYTES) {
            var bytes = 0
            var index = 0
            while (index < text.length) {
                val char = text[index]
                bytes += when {
                    char.code < 0x80 -> 1
                    char.code < 0x800 -> 2
                    Character.isHighSurrogate(char) && index + 1 < text.length && Character.isLowSurrogate(text[index + 1]) -> {
                        index++
                        4
                    }
                    else -> 3
                }
                if (bytes > MAX_LINK_TEXT_BYTES) return false
                index++
            }
        }
        return text.firstOrNull { !it.isWhitespace() } != '{'
    }

    /** The first valid KaChat link in [text], or null. Invalid ones are skipped, not accepted. */
    fun findFirst(text: String): KaChatLinkMatch? {
        if (!mayScan(text) || !mayHoldLink(text)) return null
        // Every pattern, in the order the links appear in the text (iOS scans with one).
        val candidates = (LINK_REGEX.findAll(text) + PAY_LINK_REGEX.findAll(text) + KAPOST_LINK_REGEX.findAll(text) +
            ROOM_LINK_REGEX.findAll(text) + HUB_LINK_REGEX.findAll(text) + GIFT_LINK_REGEX.findAll(text) +
            ASK_LINK_REGEX.findAll(text))
            .sortedBy { it.range.first }
        for (match in candidates) {
            var end = match.range.last
            while (end >= match.range.first && text[end] in TRAILING_PUNCTUATION) end--
            if (end < match.range.first) continue
            val range = match.range.first..end
            val raw = text.substring(range.first, range.last + 1)
            val ref = parse(raw) ?: continue
            return KaChatLinkMatch(range, raw, ref)
        }
        return null
    }

    private fun refFor(match: MatchResult): KaChatLinkRef? {
        val kind = match.groupValues[1].ifEmpty { match.groupValues[2] }.lowercase()
        // Percent-decoding only (NOT URLDecoder, which would turn a legal '+' into a space), and
        // only when there is any: an address has no "%" of its own.
        val raw = match.groupValues[3]
        val segment = if ('%' !in raw) raw else try {
            android.net.Uri.decode(raw)
        } catch (e: Exception) {
            null
        } ?: return null
        return when (kind) {
            "profile", "u" -> profileAddress(segment)?.let(KaChatLinkRef::Profile)
            else -> null
        }
    }

    /** A payment request's path tail (`<address>?<query>`, any `#fragment` ignored): exactly one
     *  address segment, then [com.kachat.app.models.PaymentRequest.fromLink] checks the rest. */
    private fun paymentRequestRef(tail: String): KaChatLinkRef? {
        val withoutFragment = tail.substringBefore('#')
        val path = withoutFragment.substringBefore('?')
        val query = if ('?' in withoutFragment) withoutFragment.substringAfter('?') else null
        if (path.isEmpty() || '/' in path) return null
        val address = runCatching { android.net.Uri.decode(path) }.getOrNull() ?: return null
        return com.kachat.app.models.PaymentRequest.fromLink(address, query)?.let(KaChatLinkRef::PaymentRequest)
    }

    /** A post link's path tail: exactly one segment (any query or fragment ignored, as iOS reads
     *  only the path). The id is attacker-controlled too: letters, digits, "-" and "_" only, of a
     *  sane length (KaPost's own rule), so nothing else rides into the `kaposts://` link it opens. */
    private fun kaPostRef(tail: String): KaChatLinkRef? {
        val path = tail.substringBefore('#').substringBefore('?')
        if (path.isEmpty() || '/' in path) return null
        val id = runCatching { android.net.Uri.decode(path) }.getOrNull()?.trim() ?: return null
        if (id.length !in 8..128) return null
        if (!id.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }) return null
        return KaChatLinkRef.KaPost(id)
    }

    /** A Hub card link's path tail: exactly one segment (any query or fragment ignored, as iOS
     *  reads only the path), one of the fixed card words. */
    private fun hubRef(tail: String): KaChatLinkRef? {
        val path = tail.substringBefore('#').substringBefore('?')
        if (path.isEmpty() || '/' in path) return null
        val slug = runCatching { android.net.Uri.decode(path) }.getOrNull() ?: return null
        return HubCardLinks.tab(slug)?.let(KaChatLinkRef::HubSection)
    }

    /** A gift request link's path tail (iOS b4ca4a7b `giftAskLink(rawAddress:)`): exactly one segment (any query or
     *  fragment ignored), a valid address on the network K runs on; null while Gift Requests are switched off. */
    private fun giftAskRef(tail: String): KaChatLinkRef? {
        if (!com.kachat.app.services.covenants.GiftRequests.IS_PREVIEW) return null
        val path = tail.substringBefore('#').substringBefore('?')
        if (path.isEmpty() || '/' in path) return null
        // percent-decoding only when there is any (an address has no "%" of its own)
        val raw = if ('%' in path) runCatching { android.net.Uri.decode(path) }.getOrNull() ?: return null else path
        return com.kachat.app.services.covenants.GiftAskLink.fromRawAddress(raw)?.let(KaChatLinkRef::GiftAsk)
    }

    /** Any address under a gift link's path, one K can't read included: never fetched. */
    fun isGiftAddress(url: String): Boolean = GIFT_LINK_REGEX.matchesAt(url.trim(), 0)

    /** Audit 2026-12-05 L6: the one shape [giftRef] reads, shared with [KaspaGiftLink.isIn] /
     *  [InviteLink.isIn] so every link drawn as a gift or invite card is also hidden in notifications,
     *  quotes and the Chats preview: a gift link's path tail with exactly one segment (any case, any
     *  word, a query allowed) and the code after the "#"; null when [tail] isn't that. */
    internal fun giftCode(tail: String): String? {
        if ('#' !in tail) return null
        val path = tail.substringBefore('#').substringBefore('?')
        if (path.isEmpty() || '/' in path) return null
        return tail.substringAfter('#')
    }

    /** The code of the first gift- or invite-shaped link in [text] ([giftCode]), checked or not. */
    fun giftLinkCode(text: String): String? =
        if (!mayHoldLink(text)) null else GIFT_LINK_REGEX.findAll(text).firstNotNullOfOrNull { giftCode(it.groupValues[1]) }

    /** A gift link's path tail: exactly one segment, and the code after the "#", which a browser never
     *  sends. Read from the raw text, so nothing decodes or logs it on the way. */
    private fun giftRef(tail: String): KaChatLinkRef? {
        val code = giftCode(tail) ?: return null
        val link = runCatching { com.kachat.app.services.covenants.KaspaGiftLink.fromCode(code) }.getOrNull()
        // else an invite's (iOS 7e0a520b `giftLink`)
        return link?.let(KaChatLinkRef::Gift)
            ?: runCatching { com.kachat.app.services.invites.InviteLink.fromCode(code) }.getOrNull()?.let(KaChatLinkRef::Invite)
    }

    /**
     * Links that other people's content (messages, posts, profiles) may open outside the app: a web
     * link naming no user, and everything that isn't a web link, as before. No honest link has a user
     * name in it: "https://share.kdigitalfreedom.app:...@evil.com" goes to evil.com (iOS bbb15042
     * `isSafeExternalLink`, audit 2026-12-04 L26).
     */
    fun namesNoUser(url: String): Boolean {
        val scheme = url.trim().substringBefore(':', missingDelimiterValue = "").lowercase()
        if (scheme != "http" && scheme != "https") return true
        // a browser reads "\\" as "/", and any number of them before the host
        val authority = url.trim().substring(scheme.length + 1).trimStart('/', '\\').takeWhile { it !in "/?#\\" }
        return '@' !in authority
    }

    /** A linked address is attacker-controlled like everything else in a link: it has to be a
     *  valid Kaspa address, checksum and all, or the link is not ours. It opens on the network the
     *  app runs on: a link without a prefix (or shared from the other network) names the same
     *  key, so it becomes that key's address here - a `kaspa:` contact on testnet could never be
     *  reached (iOS ce20e87, IOS-003). */
    fun profileAddress(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.length > 100) return null
        return runCatching { com.kachat.app.util.KaspaAddress.onActiveNetwork(trimmed) }.getOrNull()
    }

    /**
     * `kaposts://compose?text=...`: a pre-written post from another app (KaPost's link, registered
     * here since KaPost retired - iOS 148a5331 `KaChatInternalLink.composeText`), for the KaPost
     * composer. Control and format characters go (a newline stays), and it is cut to a post's
     * length.
     */
    fun composeText(uri: android.net.Uri): String? {
        if (!uri.scheme.equals("kaposts", ignoreCase = true) || !uri.host.equals("compose", ignoreCase = true)) return null
        if (!uri.isHierarchical || uri.pathSegments.isNotEmpty()) return null
        val raw = uri.getQueryParameter("text") ?: return null
        val kept = buildString {
            var index = 0
            while (index < raw.length) {
                val point = raw.codePointAt(index)
                val type = Character.getType(point).toByte()
                val bidiOrZeroWidth = point in 0x200B..0x200F || point in 0x202A..0x202E ||
                    point in 0x2066..0x2069 || point == 0xFEFF
                if (point == '\n'.code || (type != Character.CONTROL && type != Character.FORMAT && !bidiOrZeroWidth)) {
                    appendCodePoint(point)
                }
                index += Character.charCount(point)
            }
        }.trim()
        return kept.takeIf { it.isNotEmpty() }?.take(com.kachat.app.models.KaPostDraft.POST_CHARACTER_LIMIT)
    }

    /** `kapay://market` (or `kachatwallet://market`): KaPay's .kachat Marketplace, the .kachat
     *  tab's Marketplace page here (iOS 148a5331 `KaChatInternalLink.isMarketLink`). */
    fun isMarketLink(uri: android.net.Uri): Boolean {
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "kapay" && scheme != "kachatwallet") return false
        return uri.host.equals("market", ignoreCase = true) && uri.pathSegments.isEmpty()
    }
}

/**
 * Hands an in-app link to the app's own routing instead of the browser. Both paths land in the
 * same deep-link holders a notification tap uses (MainShell's deep-link effects), for taps,
 * notifications and system intents alike.
 */
fun openKaChatLink(context: android.content.Context, ref: KaChatLinkRef, fromChat: Boolean = false) {
    // a wallet-only account opens what's about money, a chat-only one what's about people and gifts, and each says so for the
    // rest; signed out, the link waits as ever (iOS 5.7)
    if (com.kachat.app.services.AccountKind.refuses) {
        val notHere = when (ref) {
            is KaChatLinkRef.KaPost -> true
            is KaChatLinkRef.Profile, is KaChatLinkRef.PublicChatRoom, is KaChatLinkRef.GiftAsk -> com.kachat.app.services.WalletOnly.isOn
            is KaChatLinkRef.HubSection -> ref.tab.onThisAccount == null
            else -> false
        }
        if (notHere) return com.kachat.app.services.AccountKind.sayNotHere()
    }
    when (ref) {
        is KaChatLinkRef.Profile -> ProfileDeepLink.request(ref.address)
        // Every request is paid here since KaPay retired (iOS 148a5331): Send Kaspa filled in.
        // Your own shows it (MainShell's PaymentRequestSheetHost).
        is KaChatLinkRef.PaymentRequest -> PaymentRequestRouter.open(ref.request, fromChat)
        // KaPost is back in KaChat (iOS 148a5331): the post opens in the feed.
        is KaChatLinkRef.KaPost -> {
            if (ref.txId.isNotEmpty()) KaPostsDeepLink.pendingPostTxId.value = ref.txId
        }
        // The room, joining it first once asked (iOS 148a5331 `openPublicChatRoom`).
        is KaChatLinkRef.PublicChatRoom -> PublicChatLinkRouter.open(context, ref.channel)
        // That card, wherever it lives; KaPost's screens close first (iOS 961fc05a, audit L1).
        is KaChatLinkRef.HubSection -> HubLinkRouter.open(ref.tab)
        // Kept until K is ready to show it, a new account's Welcome Guide included (iOS bbb15042).
        is KaChatLinkRef.Gift -> com.kachat.app.services.covenants.KaspaGiftLinkRouter.pending.value =
            com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Gift(ref.link)
        // the same, an invite (iOS 7e0a520b)
        is KaChatLinkRef.Invite -> com.kachat.app.services.covenants.KaspaGiftLinkRouter.pending.value =
            com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Invite(ref.link)
        // the same, a gift request link (iOS b4ca4a7b `.giftAsk`)
        is KaChatLinkRef.GiftAsk -> com.kachat.app.services.covenants.KaspaGiftLinkRouter.pending.value =
            com.kachat.app.services.covenants.KaspaGiftLinkRouter.Link.Ask(ref.link)
    }
}

/**
 * A profile link waiting to be opened - from a tapped card, a system intent or a web link.
 * MainShell routes it: your own link shows your User Info, anyone else's opens their User Info
 * (iOS 81df734), or their 1:1 chat when the link asked for it with `chat=1` (iOS 724d477). The
 * address is always one [KaChatLink.profileAddress] already validated.
 */
object ProfileDeepLink {
    /** [external]: a link from outside the app, whose `chat=1` opens only a known chat partner's
     *  chat (iOS audit 2026-11-24 #20); KaPost's own Chat button isn't. */
    data class Pending(val address: String, val openChat: Boolean, val external: Boolean = false)

    private val _pending = MutableStateFlow<Pending?>(null)
    val pending: StateFlow<Pending?> = _pending.asStateFlow()

    fun request(address: String, openChat: Boolean = false, external: Boolean = false) {
        _pending.value = Pending(KaChatLink.profileAddress(address) ?: return, openChat, external)
    }

    fun consumePending() {
        _pending.value = null
    }
}

/**
 * The rich preview for an in-app KaChat link (iOS `KaChatInternalLinkCardView`): the link's own
 * identity (profile / payment request).
 *
 * iOS's layout: the link's glyph in an accent tile, then an accent uppercase eyebrow ABOVE the
 * title, the title, the line under it, and a chevron - on the same glass card as the Send Kaspa
 * pieces, up to 280 wide.
 *
 * The link's host is never contacted, so there is no "tap to load" gate: a stranger's KaChat link
 * is as safe to render as your own.
 *
 * A hold lifts it with its menu: Open in K, Copy Link, View in Explorer, Select (iOS 345a03c3).
 */
@Composable
fun KaChatInternalLinkCard(
    ref: KaChatLinkRef,
    url: String,
    txId: String,
    kaspaExplorer: KaspaExplorer = KaspaExplorer.default,
    onSelect: (() -> Unit)? = null,
    onDoubleTap: (() -> Unit)? = null,
    /** The full width, as a post's other link cards are (iOS 217f59ed `fillsWidth`); a chat bubble keeps 280. */
    fillsWidth: Boolean = false,
) {
    val uriHandler = LocalUriHandler.current
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val hold = rememberMessageHold(cornerRadius = 14.dp) {
        listOfNotNull(
            // KaPost posts open in the app too since iOS 148a5331.
            MessageActions.openInK(context) { openKaChatLink(context, ref, fromChat = true) },
            MessageActions.copyLink(context) { com.kachat.app.util.copyLinkText(context, url) },
            MessageActions.explorer(context) { uriHandler.openUri(kaspaExplorer.txUrl(txId)) },
            onSelect?.let { MessageActions.select(context, it) },
        )
    }

    // A profile card names the person as iOS does: what you call them yourself, in Chats or Contacts, else @username,
    // else the app's name for them (iOS 5f571d4d). It opens User Info, a contact's too (0cfb9cd4).
    val profileAddress = (ref as? KaChatLinkRef.Profile)?.address
    // A profile link to one of K's bots is drawn as the bot: its icon, name and what it does (iOS
    // 63daa3ed, owner 2026-12-10).
    val bot = profileAddress?.let { com.kachat.app.models.KaChatBot.bot(it) }
    var profileAlias by remember(profileAddress) { mutableStateOf<String?>(null) }
    var profileNames: ProfileCardNames? = null
    if (profileAddress != null && bot == null) {
        val resolver: AddressResolutionViewModel = hiltViewModel()
        LaunchedEffect(profileAddress) { profileAlias = resolver.contactFor(profileAddress)?.alias }
        profileNames = profileCardNames(
            savedName = if (com.kachat.app.services.WalletManager.isOwnChattingAddress(profileAddress)) null
                else profileAlias?.takeIf { it.isNotBlank() } ?: com.kachat.app.services.AddressBookManager.nameFor(profileAddress),
            // read as state: the card redraws as the lookup lands
            username = com.kachat.app.services.kachatnames.KachatNamesRegistry.kachatName(profileAddress),
            displayName = com.kachat.app.models.addressDisplayName(profileAddress, profileAlias),
        )
    }

    // A gift request link names its owner as K names anyone: your name for them first (iOS b4ca4a7b).
    val askAddress = (ref as? KaChatLinkRef.GiftAsk)?.link?.address
    var askOwnerName by remember(askAddress) { mutableStateOf<String?>(null) }
    if (askAddress != null) {
        val resolver: AddressResolutionViewModel = hiltViewModel()
        LaunchedEffect(askAddress) {
            askOwnerName = com.kachat.app.models.addressDisplayName(askAddress, resolver.contactFor(askAddress)?.alias)
        }
    }

    // A payment request: whether it is yours (worked out off the main thread - the wallet's
    // addresses may need deriving once) and, for someone else's signed one, the maker's name.
    val payRequest = (ref as? KaChatLinkRef.PaymentRequest)?.request
    val payIsOwn by androidx.compose.runtime.produceState(initialValue = false, payRequest) {
        value = payRequest != null && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { payRequest.isOwn }
    }
    val payCreator = payRequest?.creator
    var payCreatorName by remember(payCreator) {
        mutableStateOf(payCreator?.let { com.kachat.app.models.addressDisplayName(it) })
    }
    if (payCreator != null) {
        val resolver: AddressResolutionViewModel = hiltViewModel()
        LaunchedEffect(payCreator) {
            val contact = resolver.contactFor(payCreator)
            payCreatorName = com.kachat.app.models.addressDisplayName(payCreator, contact?.alias)
        }
    }
    // A KaPost link's post, once the indexer has it, and its poster named the way a profile card
    // names them: the app's display name for them (iOS a8a5807a; no KNS since 518fdc8c).
    val kaPostTxId = (ref as? KaChatLinkRef.KaPost)?.txId
    var kaPostPreview by remember(kaPostTxId) { mutableStateOf<com.kachat.app.services.KaPostPreview?>(null) }
    var kaPostAuthorName by remember(kaPostTxId) { mutableStateOf<String?>(null) }
    if (kaPostTxId != null) {
        val resolver: AddressResolutionViewModel = hiltViewModel()
        LaunchedEffect(kaPostTxId) {
            val preview = resolver.cachedKaPostPreview(kaPostTxId) ?: resolver.kaPostPreview(kaPostTxId)
            kaPostPreview = preview
            val author = preview?.authorAddress ?: return@LaunchedEffect
            kaPostAuthorName = com.kachat.app.models.addressDisplayName(author, resolver.contactFor(author)?.alias)
        }
    }
    val kaPostFallbackTitle = stringResource(R.string.a_post_on_kapost)
    val kaPostFallbackSubtitle = stringResource(R.string.tap_to_open_it_in_kapost)
    // A room link: a room already in the list just opens; anything else asks to join on tap
    // (default rooms too since iOS 824a30bb), so the card says so first.
    val roomChannel = (ref as? KaChatLinkRef.PublicChatRoom)?.channel
    val roomKnown by androidx.compose.runtime.produceState(
        initialValue = false,
        roomChannel,
    ) {
        if (roomChannel != null && !value) value = PublicChatLinkRouter.isListed(context, roomChannel)
    }
    val roomSubtitle = stringResource(if (roomKnown) R.string.pl_tap_to_open_public_chat_room else R.string.pl_tap_to_join_public_chat_room)

    val payEyebrow = stringResource(R.string.pr_payment_request)
    val payFrom = payCreatorName?.let { stringResource(R.string.pr_from_name, it) }
    val payAction = stringResource(if (payIsOwn) R.string.pr_your_request_tap_to_view else R.string.pr_tap_to_pay)

    val icon = if (bot != null) bot.icon else when (ref) {
        is KaChatLinkRef.Profile -> Icons.Default.AccountCircle
        is KaChatLinkRef.PaymentRequest -> Icons.Outlined.ArrowCircleUp
        is KaChatLinkRef.KaPost -> Icons.AutoMirrored.Outlined.Chat
        is KaChatLinkRef.PublicChatRoom -> Icons.Default.Tag
        // drawn as the card's own icon below ([AppTabIcon]), as the Hub grid draws it
        is KaChatLinkRef.HubSection -> ref.tab.hubIcon
        is KaChatLinkRef.Gift -> com.kachat.app.ui.theme.IosSymbols.GiftFill
        // envelope.fill (iOS 7e0a520b)
        is KaChatLinkRef.Invite -> Icons.Default.Email
        // Profile's Referral Link symbol (iOS 289a5fed; hand.raised.fill before)
        is KaChatLinkRef.GiftAsk -> Icons.Filled.Link
    }
    val eyebrow = if (bot != null) stringResource(R.string.bot63_eyebrow) else when (ref) {
        // translated, and "Post" rather than the old "KaPost" (iOS d88891ea)
        is KaChatLinkRef.Profile -> stringResource(R.string.s561_profile)
        is KaChatLinkRef.PaymentRequest -> payEyebrow
        is KaChatLinkRef.KaPost -> stringResource(R.string.kpui_post)
        is KaChatLinkRef.PublicChatRoom -> stringResource(R.string.link_card_public_chat_room)
        is KaChatLinkRef.HubSection -> stringResource(ref.tab.homeNameRes)
        is KaChatLinkRef.Gift -> stringResource(R.string.linksbb_gift_link)
        is KaChatLinkRef.Invite -> stringResource(R.string.inv7e_invite_link)
        is KaChatLinkRef.GiftAsk -> stringResource(R.string.grui_b4_link_label)
    }
    val title = if (bot != null) stringResource(bot.nameRes) else when (ref) {
        is KaChatLinkRef.Profile -> profileNames?.title ?: com.kachat.app.util.KaspaAddress.shortDisplay(ref.address)
        is KaChatLinkRef.PaymentRequest -> ref.request.amountLabel(stringResource(R.string.w56_any_amount))
        is KaChatLinkRef.KaPost -> kaPostAuthorName ?: kaPostFallbackTitle
        is KaChatLinkRef.PublicChatRoom -> "#${ref.channel}"
        is KaChatLinkRef.HubSection -> stringResource(ref.tab.labelRes)
        is KaChatLinkRef.Gift -> stringResource(R.string.linksbb_kaspa_gift)
        is KaChatLinkRef.Invite -> stringResource(R.string.inv7e_invite_to_k)
        // whose it is, as K names them (iOS `ContactsManager.displayName`)
        is KaChatLinkRef.GiftAsk -> askOwnerName ?: com.kachat.app.models.addressDisplayName(ref.link.address)
    }
    // a bot: what it does, whole (a "Tap to…" line after it was cut off at three lines; the chevron
    // says it opens - iOS 63daa3ed)
    val subtitle = if (bot != null) stringResource(bot.summaryRes) else when (ref) {
        is KaChatLinkRef.Profile ->
            // your own name for them is the title: their username goes under it
            listOfNotNull(profileNames?.usernameLine, stringResource(R.string.s561_tap_to_view_profile)).joinToString("\n")
        // The memo, the maker as the signature in the link proves - their name, not the payment
        // address - and what a tap does (iOS c6851d6, 7c71a98, 1fe8388).
        is KaChatLinkRef.PaymentRequest -> listOfNotNull(
            ref.request.memo.takeIf { it.isNotEmpty() },
            payFrom.takeIf { payCreator != null && !payIsOwn },
            payAction,
        ).joinToString("\n")
        is KaChatLinkRef.KaPost -> kaPostPreview?.text ?: kaPostFallbackSubtitle
        is KaChatLinkRef.PublicChatRoom -> roomSubtitle
        // what the card holds, then what a tap does (iOS 961fc05a)
        is KaChatLinkRef.HubSection -> listOfNotNull(
            HubCardLinks.blurbRes(ref.tab)?.let { stringResource(it) },
            stringResource(R.string.kp55_tap_to_open_in_k),
        ).joinToString("\n")
        is KaChatLinkRef.Gift -> stringResource(R.string.linksbb_first_to_open_gets_it)
        is KaChatLinkRef.Invite -> stringResource(R.string.inv7e_for_someone_new)
        is KaChatLinkRef.GiftAsk -> stringResource(R.string.grui_b4_card_sub)
    }
    val subtitleMaxLines = 3

    Row(
        modifier = Modifier
            .messageHold(hold)
            .widthIn(max = if (fillsWidth) androidx.compose.ui.unit.Dp.Infinity else 280.dp)
            .fillMaxWidth()
            .sendKaspaGlass(14.dp)
            .pointerInput(url, onDoubleTap != null) {
                detectTapGestures(
                    onLongPress = { hold.lift() },
                    onDoubleTap = doubleTapIfSet(onDoubleTap),
                    // This card only ever sits in a chat's bubble.
                    onTap = { openKaChatLink(context, ref, fromChat = true) }
                )
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (profileAddress != null && bot == null) {
            // Their own picture (iOS 5f571d4d, owner 2026-12-25), looked up for anyone whose profile is shared, as in Posts.
            androidx.compose.runtime.CompositionLocalProvider(LocalAvatarLooksUpAnyone provides true) {
                ContactAvatar(imageUrl = null, fallbackText = title, size = 44.dp, address = profileAddress)
            }
        } else Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(KaspaTeal.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            if (ref is KaChatLinkRef.HubSection) {
                // the card's own icon, as the Hub grid draws it (the .kachat wordmark too)
                AppTabIcon(ref.tab, 18.dp)
            } else {
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                eyebrow.uppercase(),
                color = KaspaTeal,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            // Truncated in the middle, as iOS does: a profile link's title can be an address.
            MiddleEllipsisText(
                title,
                color = colors.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                subtitle,
                color = colors.textSecondary,
                fontSize = 12.sp,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = colors.textSecondary,
            modifier = Modifier.size(16.dp),
        )
    }
}

/** What a profile link's card says: its [title], and the username on a line of its own when the title is your name for
 *  them. */
internal data class ProfileCardNames(val title: String, val usernameLine: String?)

/** Your own name for them first, then @username, then [displayName] (iOS 5f571d4d `profileSavedName`,
 *  `profileUsername`). Pure. */
internal fun profileCardNames(savedName: String?, username: String?, displayName: String): ProfileCardNames {
    val saved = savedName?.takeIf { it.isNotBlank() }
    val at = username?.takeIf { it.isNotBlank() }?.let { "@$it" }
    return ProfileCardNames(title = saved ?: at ?: displayName, usernameLine = if (saved != null) at else null)
}

/**
 * The double-tap only when there's something for it to do (iOS d7c56280 `onDoubleTapIfSet`):
 * installed, it makes every single tap on the card wait to see whether a second one follows.
 * The cards' gesture blocks are keyed on whether it is set, so they restart when that changes.
 */
private fun doubleTapIfSet(action: (() -> Unit)?): ((androidx.compose.ui.geometry.Offset) -> Unit)? =
    if (action == null) null else { _: androidx.compose.ui.geometry.Offset -> action() }
