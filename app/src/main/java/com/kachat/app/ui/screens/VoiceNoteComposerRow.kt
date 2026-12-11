package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.viewmodels.ChatViewModel

/**
 * The composer's voice row, the same in 1:1 and group chats (iOS ca013fc8): while recording, a
 * ring filling toward the limit and "Recording... 00:12 / 02:50", and the button stops it; then
 * "Encoding…"; then "Audio ready • 00:12" with a play / pause preview, and the button sends. The
 * trash throws the note away at any stage.
 */
@Composable
fun VoiceNoteComposerRow(
    state: ChatViewModel.VoiceRecordingState,
    onTrash: () -> Unit,
    onStop: () -> Unit,
    onTogglePreview: () -> Unit,
    onSend: () -> Unit,
    /** After a failed Nextcloud upload: "Send the first 0:14 on chain" (iOS 1c54aa68, audit 2026-12-10-5 M10). */
    onSendFirstOnChain: () -> Unit = {},
) {
    val status = state.status
    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    // A failed upload of a "via Nextcloud" note: what went wrong, Retry Upload, and the on-chain choice with how much
    // of the note it keeps. The note stays; it never goes on chain by itself.
    val failure = state.uploadFailure
    if (failure != null && status == ChatViewModel.VoiceRecordingStatus.READY && !state.uploading) {
        androidx.compose.foundation.layout.Column(
            modifier = Modifier
                .fillMaxWidth()
                .iosGlass(cornerRadius = 16.dp)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.a1c54_chats_nextcloud_upload_failed),
                color = LocalAppColors.current.textPrimary,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            )
            Text(failure, color = LocalAppColors.current.textSecondary, fontSize = 12.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.compose.material3.Button(
                    onClick = onSend,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = KaspaTeal, contentColor = Color.Black),
                ) {
                    Text(stringResource(R.string.a1c54_chats_retry_upload), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
                androidx.compose.material3.OutlinedButton(onClick = onSendFirstOnChain) {
                    Text(
                        stringResource(R.string.a1c54_chats_send_first_on_chain, voiceNoteClock(state.onChainPartMs)),
                        color = KaspaTeal,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                    )
                }
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp)
            // iOS pendingPhotoRow / the audio row: glassBackground(cornerRadius: 20)
            .iosGlass(cornerRadius = 20.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // not while its upload reads the recording
        IconButton(onClick = onTrash, enabled = !state.uploading) {
            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.cancel_recording), tint = LocalAppColors.current.danger)
        }
        when (status) {
            ChatViewModel.VoiceRecordingStatus.RECORDING -> {
                // A ring that fills toward the limit (2:50 / 1:50 on chain, 5:00 via Nextcloud).
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(20.dp)) {
                    CircularProgressIndicator(
                        progress = { 1f },
                        color = LocalAppColors.current.textSecondary.copy(alpha = 0.25f),
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    CircularProgressIndicator(
                        progress = { (state.elapsedMs.toFloat() / maxOf(1L, state.maxMs)).coerceIn(0f, 1f) },
                        color = LocalAppColors.current.danger,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(20.dp),
                    )
                }
                val clock = "${voiceNoteClock(state.elapsedMs)} / ${voiceNoteClock(state.maxMs)}"
                Text(
                    // after a call took the microphone: stopped where it got to, still there to stop and send
                    // (iOS f5def5c8, audit 2026-12-05 L11)
                    text = if (state.interrupted) "${stringResource(R.string.pc_rooms54_recording_stopped)} $clock"
                    else stringResource(R.string.recording, clock),
                    color = LocalAppColors.current.textPrimary,
                    fontFamily = FontFamily.Default,
                    modifier = Modifier.weight(1f)
                )
            }
            ChatViewModel.VoiceRecordingStatus.ENCODING -> {
                CircularProgressIndicator(color = KaspaTeal, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                Text(
                    text = stringResource(R.string.encoding_ellipsis),
                    color = LocalAppColors.current.textSecondary,
                    modifier = Modifier.weight(1f)
                )
            }
            else -> {
                IconButton(onClick = onTogglePreview, modifier = Modifier.size(32.dp)) {
                    Icon(
                        if (state.previewPlaying) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                        contentDescription = stringResource(if (state.previewPlaying) R.string.kpui_pause else R.string.kpui_play),
                        tint = KaspaTeal,
                        modifier = Modifier.size(28.dp)
                    )
                }
                // "00:12" for a ready note, "00:04/00:12" while its preview plays (iOS).
                val label = if (state.previewPlaying) {
                    "${voiceNoteClock(state.previewPositionMs)}/${voiceNoteClock(state.previewDurationMs)}"
                } else {
                    voiceNoteClock(state.previewDurationMs)
                }
                Text(
                    text = "${stringResource(R.string.audio_ready)} • $label",
                    color = LocalAppColors.current.textPrimary,
                    modifier = Modifier.weight(1f)
                )
            }
        }
        // The button stops the recording (so does the length limit), and sends a ready note.
        val ready = status == ChatViewModel.VoiceRecordingStatus.READY && !state.uploading
        val recording = status == ChatViewModel.VoiceRecordingStatus.RECORDING
        if (state.uploading) {
            // a "via Nextcloud" note uploading: it stays here until the link is back
            Box(contentAlignment = Alignment.Center, modifier = Modifier.size(40.dp)) {
                CircularProgressIndicator(color = KaspaTeal, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        } else IconButton(
            onClick = { if (recording) onStop() else if (ready) onSend() },
            enabled = recording || ready,
            modifier = Modifier
                .size(40.dp)
                .background(if (recording || ready) KaspaTeal else LocalAppColors.current.textSecondary.copy(alpha = 0.3f), CircleShape)
        ) {
            Icon(
                imageVector = if (recording) Icons.Default.Stop else Icons.AutoMirrored.Filled.Send,
                // what the button does now, for TalkBack (iOS audit 2026-11-24 #32)
                contentDescription = stringResource(if (recording) R.string.c54_stop_recording else R.string.c54_send_voice_message),
                tint = Color.Black,
                modifier = Modifier.size(20.dp)
            )
        }
    }
    }
}

/** "mm:ss", as the composer shows it (iOS `VoiceNoteRecorder.clock`). */
fun voiceNoteClock(ms: Long): String {
    val total = Math.round(maxOf(0L, ms) / 1000.0).toInt()
    return String.format(java.util.Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}
