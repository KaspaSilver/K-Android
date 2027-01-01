package com.kachat.app.ui.components

import android.app.Activity
import android.os.Build
import android.view.Window
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.LocalAppColors

/**
 * Screenshots and screen recordings of words that unlock Kaspa, as the iPhone handles them (iOS 0c5a227d `SecureView` and
 * `UIApplication.userDidTakeScreenshotNotification`): iOS can't stop a screenshot, so one is let through and then "Delete That
 * Screenshot" says to delete it, and the words are blurred while the screen is recorded or mirrored.
 *
 * Android does exactly that where it can see both happen: a screenshot from API 34 (`Activity.registerScreenCaptureCallback`,
 * DETECT_SCREEN_CAPTURE) and a recording or cast of K's windows from API 35 (`WindowManager.addScreenRecordingCallback`,
 * DETECT_SCREEN_RECORDING). From API 34 screenshots are let through and warned about, as on the iPhone; on API 34 alone a
 * recording can't be told, so there the words aren't blurred for one (the platform has no way to see it). Below API 34
 * nothing can be seen, so those screens stay FLAG_SECURE ([SecureWhereUndetectable]), which blocks screenshots and recordings
 * alike: the nearest Android has to what the iPhone keeps from leaving the phone. One file for every screen that shows such
 * words (the vault Recovery Phrase, SeedQR).
 */
object ScreenCapture {
    /** A screenshot can be seen as it happens (API 34+): the iPhone's way, no FLAG_SECURE, and a warning after one. */
    val isDetectable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
}

/** The window this composable draws in: a Compose dialog's own, else the Activity's. */
@Composable
fun rememberCaptureWindow(): Window? {
    val view = LocalView.current
    val context = LocalContext.current
    return remember(view, context) {
        generateSequence(view.parent) { it.parent }
            .firstNotNullOfOrNull { (it as? androidx.compose.ui.window.DialogWindowProvider)?.window }
            ?: findActivity(context)?.window
    }
}

private fun findActivity(context: android.content.Context): Activity? =
    generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.firstNotNullOfOrNull { it as? Activity }

/** While shown: where a screenshot can't be told (below API 34), the window can't be captured at all (FLAG_SECURE, counted per
 *  window so two such screens one after another never lift it early). */
@Composable
fun SecureWhereUndetectable() {
    KeptOutOfRecents()
    if (ScreenCapture.isDetectable) return
    com.kachat.app.ui.screens.SecureWindowWhileShown(rememberCaptureWindow())
}

/** While shown, Recents keeps no picture of K (API 33+; below it these screens are FLAG_SECURE, which does the same). Counted per
 *  activity, so one such screen leaving never lifts it from another. */
@Composable
fun KeptOutOfRecents() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val activity = remember(context) { findActivity(context) } ?: return
    DisposableEffect(activity) {
        RecentsCount.change(activity, 1)
        onDispose { RecentsCount.change(activity, -1) }
    }
}

private object RecentsCount {
    private val counts = java.util.WeakHashMap<Activity, Int>()

    fun change(activity: Activity, by: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val before = counts[activity] ?: 0
        val now = (before + by).coerceAtLeast(0)
        counts[activity] = now
        if ((before == 0) != (now == 0)) activity.setRecentsScreenshotEnabled(now == 0)
    }
}

/** [onTaken] when a screenshot is taken of this screen, while [enabled]. API 34 and up; never below. */
@Composable
fun OnScreenshotTaken(enabled: Boolean = true, onTaken: () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { findActivity(context) }
    val isEnabled by rememberUpdatedState(enabled)
    val latest by rememberUpdatedState(onTaken)
    DisposableEffect(activity) {
        val stop = if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            watchScreenshots(activity) { if (isEnabled) latest() }
        } else null
        onDispose { stop?.invoke() }
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private fun watchScreenshots(activity: Activity, onTaken: () -> Unit): (() -> Unit)? {
    val callback = Activity.ScreenCaptureCallback { onTaken() }
    val registered = runCatching { activity.registerScreenCaptureCallback(activity.mainExecutor, callback) }.isSuccess
    return if (registered) ({ runCatching { activity.unregisterScreenCaptureCallback(callback) } }) else null
}

/**
 * The iPhone's warning after a screenshot of 12 or 24 words (iOS `panelNotice("Delete That Screenshot", …)`), while [enabled]:
 * as the account's backup steps, the vault's Recovery Phrase and SeedQR say it.
 */
@Composable
fun ScreenshotWarning(enabled: Boolean = true) {
    var shown by remember { mutableStateOf(false) }
    OnScreenshotTaken(enabled) { shown = true }
    PanelNotice(
        stringResource(R.string.integ_c_delete_screenshot),
        if (shown) stringResource(R.string.integ_c_screenshot_online) else null,
    ) { shown = false }
}

/** Whether K's windows are being recorded or cast now (API 35; always false below, where the window is FLAG_SECURE instead). */
@Composable
fun rememberIsScreenRecorded(): Boolean {
    val context = LocalContext.current
    val activity = remember(context) { findActivity(context) }
    var recorded by remember { mutableStateOf(false) }
    DisposableEffect(activity) {
        val stop = if (activity != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            watchRecording(activity) { recorded = it }
        } else null
        onDispose { stop?.invoke() }
    }
    return recorded
}

@RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
private fun watchRecording(activity: Activity, onChange: (Boolean) -> Unit): (() -> Unit)? {
    val manager = activity.windowManager
    val callback = java.util.function.Consumer<Int> { state -> onChange(state == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE) }
    val initial = runCatching { manager.addScreenRecordingCallback(activity.mainExecutor, callback) }.getOrNull() ?: return null
    onChange(initial == android.view.WindowManager.SCREEN_RECORDING_STATE_VISIBLE)
    return { runCatching { manager.removeScreenRecordingCallback(callback) } }
}

/**
 * [content] blurred, with "Hidden while screen is being recorded or mirrored" over it, while K's windows are recorded or cast
 * (iOS `SecureView`). Below API 35 nothing can tell, and [SecureWhereUndetectable] keeps the window out of any recording.
 */
@Composable
fun HiddenWhileRecorded(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val recorded = rememberIsScreenRecorded()
    Box(modifier) {
        Box(if (recorded) Modifier.blur(20.dp) else Modifier) { content() }
        if (recorded) {
            Column(
                Modifier.align(Alignment.Center).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val colors = LocalAppColors.current
                Icon(Icons.Filled.VisibilityOff, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(28.dp))
                Text(stringResource(R.string.integ_c_hidden_recording), color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
            }
        }
    }
}
