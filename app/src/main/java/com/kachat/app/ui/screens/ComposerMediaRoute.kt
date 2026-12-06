package com.kachat.app.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Link
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion

/**
 * What a "+"-sheet media row captures. With a Nextcloud server linked, each of these asks where
 * the media goes - on chain or via Nextcloud - every time, which is what replaced the old "Send
 * Media via Nextcloud" setting. Without one, the row goes straight to the on-chain path. Mirrors
 * iOS's `ComposerMediaKind` (8b13460).
 */
enum class ComposerMediaKind { CAMERA, PHOTO, VOICE }

/**
 * The + panel's next step after Camera / Photo / Voice Message: on chain, or via Nextcloud (iOS
 * 4b37172c `ComposerMediaRouteStep.choices`, owner 2026-12-05: a half sheet before, now rows in the
 * same panel, [FloatingActionItem.next]). Shown only while a Nextcloud server is connected; the
 * panel's own back row (the + choice's name) goes back, a tap outside closes it. [choose] gets true
 * for via Nextcloud. Mirrors iOS's `ComposerMediaRouteStep` (8b13460, a890102).
 *
 * Android's camera is the system photo capture, which takes stills only, so "Take Photo via
 * Nextcloud" says "Full quality." where iOS's own camera adds "or a video" - a video goes via
 * Nextcloud from Photo instead ("Send Photo or Video via Nextcloud").
 *
 * [onChainVoiceSeconds] is the on-chain voice cap of the chat that opened it (iOS 7c5c22e3,
 * `VoiceNotePolicy`): 170 in 1:1 chats, 110 in groups, shown as "Up to 2:50, sent on chain."
 */
@Composable
fun composerMediaRouteChoices(
    kind: ComposerMediaKind,
    onChainVoiceSeconds: Int = com.kachat.app.util.VoiceNotePolicy.ONE_TO_ONE.maxSeconds.toInt(),
    choose: (viaNextcloud: Boolean) -> Unit,
): List<FloatingActionItem> {
    val onChainTitle = when (kind) {
        ComposerMediaKind.CAMERA -> R.string.media_take_on_chain_photo
        ComposerMediaKind.PHOTO -> R.string.media_send_photo_on_chain
        ComposerMediaKind.VOICE -> R.string.media_record_on_chain
    }
    val onChainSubtitle = when (kind) {
        ComposerMediaKind.CAMERA -> R.string.media_take_on_chain_photo_subtitle
        ComposerMediaKind.PHOTO -> R.string.media_send_photo_on_chain_subtitle
        ComposerMediaKind.VOICE -> null
    }
    // "Up to 2:50, sent on chain." (iOS 7c5c22e3 "Up to %@, sent on chain.").
    val voiceSeconds = onChainVoiceSeconds.coerceAtLeast(0)
    val onChainSubtitleText = onChainSubtitle?.let { stringResource(it) }
        ?: stringResource(R.string.media_record_on_chain_up_to, String.format(java.util.Locale.ROOT, "%d:%02d", voiceSeconds / 60, voiceSeconds % 60))
    val nextcloudTitle = when (kind) {
        ComposerMediaKind.CAMERA -> R.string.media_take_photo_via_nextcloud
        ComposerMediaKind.PHOTO -> R.string.media_send_photo_or_video_via_nextcloud
        ComposerMediaKind.VOICE -> R.string.media_record_via_nextcloud
    }
    val nextcloudSubtitle = when (kind) {
        ComposerMediaKind.CAMERA -> R.string.media_take_photo_via_nextcloud_subtitle
        ComposerMediaKind.PHOTO -> R.string.media_photo_or_video_via_nextcloud_subtitle
        ComposerMediaKind.VOICE -> R.string.media_record_via_nextcloud_subtitle
    }
    return listOf(
        FloatingActionItem(
            stringResource(onChainTitle), Icons.Default.Link, onChainSubtitleText,
            startsGroup = true, showsHint = true,
        ) { choose(false) },
        FloatingActionItem(
            stringResource(nextcloudTitle), Icons.Default.Cloud, stringResource(nextcloudSubtitle),
            showsHint = true,
        ) { choose(true) },
    )
}

/**
 * Camera, Photo or Voice Message in a chat's + panel (iOS 4b37172c `mediaItem`): with Nextcloud
 * connected, on chain or via Nextcloud is asked next in the same panel; without one, it goes
 * straight on chain. [start] gets the kind and whether it goes via Nextcloud.
 */
@Composable
fun composerMediaItem(
    kind: ComposerMediaKind,
    title: String,
    hint: String,
    icon: ImageVector,
    nextcloudConnected: Boolean,
    onChainVoiceSeconds: Int,
    start: (ComposerMediaKind, Boolean) -> Unit,
): FloatingActionItem =
    if (!nextcloudConnected) {
        FloatingActionItem(title, icon, hint) { start(kind, false) }
    } else {
        FloatingActionItem(
            title, icon, hint,
            next = composerMediaRouteChoices(kind, onChainVoiceSeconds) { viaNextcloud -> start(kind, viaNextcloud) },
        )
    }

/**
 * The same choice on its own, for a public chat's mic: the app's panel in the middle (iOS 4b37172c:
 * no choice is a half sheet), the kind's name over it and Cancel last (a tap outside).
 */
@Composable
fun ComposerMediaRouteSheet(
    kind: ComposerMediaKind,
    onChainVoiceSeconds: Int = com.kachat.app.util.VoiceNotePolicy.ONE_TO_ONE.maxSeconds.toInt(),
    onChoose: (viaNextcloud: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (kind) {
        ComposerMediaKind.CAMERA -> R.string.camera
        ComposerMediaKind.PHOTO -> R.string.photo
        ComposerMediaKind.VOICE -> R.string.composer_voice_message
    }
    val choices = composerMediaRouteChoices(kind, onChainVoiceSeconds, onChoose) +
        FloatingActionItem(stringResource(R.string.cancel), Icons.Default.Close, startsGroup = true)
    PanelQuestion(PanelMenu.Question(stringResource(title), ""), choices, onDismiss)
}
