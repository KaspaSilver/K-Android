package com.kachat.app.util

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.flow.first

/**
 * Housekeeping that must wait for K to be open (iOS 8e1c3500 `AppActiveGate`): a launch Android makes in the background
 * (a push, a background job) runs no store housekeeping, which waits for the next time K is on screen. On iPhone, Message
 * Retention's delete on such a launch, phone locked, ended K (build 96's crash, 2026-12-09).
 */
object AppActiveGate {
    /** K is on screen now. */
    val isActive: Boolean
        get() = runCatching { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
            .getOrDefault(false)

    /** Returns once K is on screen: at once when it is. */
    suspend fun awaitActive() {
        if (isActive) return
        ProcessLifecycleOwner.get().lifecycle.currentStateFlow.first { it.isAtLeast(Lifecycle.State.STARTED) }
    }
}
