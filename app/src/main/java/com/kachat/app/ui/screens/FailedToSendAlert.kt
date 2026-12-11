package com.kachat.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.kachat.app.R
import com.kachat.app.util.SendFailureHint

/**
 * iOS ChatDetailView's "Failed to Send" notice, in the app's panel, never a system alert (iOS 1c54aa68
 * `sendErrorNotice`, audit 2026-12-10-6 UI4): the reason, and under it - unless the reason is a balance
 * shortfall - "Please check your network connection and try again." after a blank line. OK closes it.
 */
@Composable
fun FailedToSendAlert(reason: String, onDismiss: () -> Unit) {
    val hint = stringResource(R.string.send_failure_network_hint)
    com.kachat.app.ui.components.PanelNotice(
        stringResource(R.string.failed_to_send_title),
        if (SendFailureHint.showsNetworkHint(reason)) reason + "\n\n" + hint else reason,
        onDismiss,
    )
}
