package com.kachat.app.ui.screens

import android.os.Build
import android.view.View
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/*
 * One back while typing leaves a 1:1 chat (iOS b2d6775c `SwipeBackEnabler`, with the one-tap Back
 * of audit 2026-11-27 T3). With the keyboard up, Android hands the back gesture or press to the
 * keyboard first, which only hides itself, so leaving took two. Here it goes to the app's own
 * back chain instead, the same chain the gesture uses with the keyboard down: anything open over
 * the chat (its own BackHandler) still closes first, otherwise the chat is left. The keyboard goes
 * with the screen.
 *
 * Two routes, because Android has two: the back callback (API 33+, where the manifest's
 * enableOnBackInvokedCallback keeps predictive back on) takes it above the keyboard's own callback
 * with PRIORITY_OVERLAY, and a back KEY event (older phones' gesture and button, a hardware key)
 * is taken before the keyboard sees it. Either way it lands once, in OnBackPressedDispatcher.
 */

/** While [enabled] (the composer has focus and the keyboard is up), back goes past the keyboard
 *  to the app's back chain (API 33+ back callback).
 *
 *  Only while this screen is the resumed one (audit 2026-11-28 M8, iOS refusing while a push or
 *  pop is animating): during the chat's own enter or exit transition, or with a screen pushed on
 *  top, the keyboard keeps its back. And the callback always comes off the same dispatcher it went
 *  on, however the screen is torn down (iOS restoring UIKit's delegate on removal, in `deinit` and
 *  in `dismantleUIViewController`): a callback left behind would take every later back, even on
 *  the root screen. */
@Composable
internal fun BackPassesKeyboard(enabled: Boolean) {
    if (Build.VERSION.SDK_INT < 33) return
    val view = LocalView.current
    val dispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var resumed by remember(lifecycle) { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ -> resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val active = typingBackActive(enabled, resumed)
    DisposableEffect(view, dispatcher, active) {
        val registration = if (active) TypingBackApi33.register(view) { dispatcher.onBackPressed() } else null
        onDispose { registration?.let(TypingBackApi33::unregister) }
    }
}

/**
 * A 1:1 chat's one back while typing ([BackPassesKeyboard] and the BackHandler that leaves the
 * chat), with the composer's focus and the keyboard read here rather than in the chat screen's
 * body: each flips as typing starts and ends, and read at the screen's root they recomposed the
 * whole chat on the keyboard's first frames (audit 2026-11-29 U6). [composerHasFocus] is the
 * state itself, read only in here.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ChatTypingBack(composerHasFocus: State<Boolean>, onBack: () -> Unit) {
    val typing = composerHasFocus.value && WindowInsets.isImeVisible
    BackPassesKeyboard(enabled = typing)
    BackHandler(enabled = typing, onBack = onBack)
}

/** Back passes the keyboard only while typing AND this screen is the resumed one (not animating
 *  in or out, nothing pushed on top; audit 2026-11-28 M8). */
internal fun typingBackActive(typing: Boolean, screenResumed: Boolean): Boolean = typing && screenResumed

/** The same for a back key event, on the focused text field: taken before the keyboard, which
 *  would otherwise only hide itself. */
@OptIn(ExperimentalComposeUiApi::class)
internal fun Modifier.backKeyPassesKeyboard(dispatcher: OnBackPressedDispatcher?): Modifier =
    onInterceptKeyBeforeSoftKeyboard { event ->
        if (dispatcher == null || event.key != Key.Back) return@onInterceptKeyBeforeSoftKeyboard false
        if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) dispatcher.onBackPressed()
        true
    }

@RequiresApi(33)
private object TypingBackApi33 {
    /** The callback and the dispatcher it went on, so it comes off that same one even if the view
     *  has left its window by the time the screen is torn down. */
    class Registration(val target: OnBackInvokedDispatcher, val callback: OnBackInvokedCallback)

    fun register(view: View, onBack: () -> Unit): Registration? {
        val callback = OnBackInvokedCallback { onBack() }
        val target = view.findOnBackInvokedDispatcher() ?: return null
        target.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        return Registration(target, callback)
    }

    fun unregister(registration: Registration) {
        runCatching { registration.target.unregisterOnBackInvokedCallback(registration.callback) }
    }
}
