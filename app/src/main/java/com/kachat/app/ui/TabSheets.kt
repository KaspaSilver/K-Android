package com.kachat.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether a route (a notification tapped, a link) may close or replace what's on screen (iOS 7612c310 `TabSheets`,
 * `canClose` / `whenFree`, audit 2026-12-08-6 M7, M9, M10, M11, L32): never while a send is under way. A route on Android
 * navigates the shell, which takes the screen under it with any send sheet up there; one that finds a send under way
 * ([HoldsRoutes]) waits for it to be over ([route]), unless the person goes elsewhere meanwhile: any later route or tab
 * switch ([noteRoute]) cancels the wait. At most 15 minutes, as iOS's.
 */
object TabSheets {
    /** iOS's 2,250 looks 0.4 s apart. */
    const val WAIT_LIMIT_MS = 15 * 60_000L
    /** The finished send's screen settles a moment (iOS looks every 0.4 s) before the route goes. */
    const val SETTLE_MS = 400L

    /** Sends under way on screen ([HoldsRoutes]). */
    private val held = MutableStateFlow(0)

    /** Nothing on screen is sending: a route may close what's up. */
    val canClose: Boolean get() = held.value <= 0

    fun hold() {
        held.update { it + 1 }
    }

    fun release() {
        held.update { (it - 1).coerceAtLeast(0) }
    }

    /** Counts routes and tab switches (iOS `RouteTick`). */
    private val tick = java.util.concurrent.atomic.AtomicLong(0)
    val routeTick: Long get() = tick.get()

    /** The routes waiting, by key: a newer wait under the same key replaces the older. */
    private val waits = HashMap<String, Job>()

    /** A route or a tab switch: whatever waited for a send is dropped, the person went elsewhere. */
    fun noteRoute() {
        tick.incrementAndGet()
        val dropped = synchronized(waits) { waits.values.toList().also { waits.clear() } }
        dropped.forEach { it.cancel() }
    }

    /** A route: counted, then [run] now, or once the send under way is over (in [scope], the shell's: gone with it). */
    fun route(key: String, scope: CoroutineScope, run: () -> Unit) {
        noteRoute()
        if (canClose) run() else whenFree(key, scope, run)
    }

    /** [run] once no send is under way, unless another route or tab switch came first (iOS `TabSheets.whenFree`). */
    fun whenFree(key: String, scope: CoroutineScope, run: () -> Unit) {
        val startTick = routeTick
        val job = scope.launch(start = CoroutineStart.LAZY) {
            if (!awaitFree()) return@launch
            val own = coroutineContext[Job]
            val stillWaiting = synchronized(waits) {
                if (waits[key] === own) {
                    waits.remove(key)
                    true
                } else {
                    false
                }
            }
            if (stillWaiting && runsAfterWait(startTick, routeTick)) run()
        }
        val older = synchronized(waits) { waits.put(key, job) }
        older?.cancel()
        job.start()
    }

    /** Suspends until nothing is sending (and stays so for [SETTLE_MS]); false after [limitMs]. */
    suspend fun awaitFree(limitMs: Long = WAIT_LIMIT_MS): Boolean = withTimeoutOrNull(limitMs) {
        while (true) {
            held.first { it <= 0 }
            delay(SETTLE_MS)
            if (canClose) break
        }
        true
    } ?: false

    /** A wait that ended runs only when no route or tab switch came since it started. */
    fun runsAfterWait(tickAtStart: Long, tickNow: Long): Boolean = tickAtStart == tickNow

    /** Tests: nothing held, nothing waiting. */
    internal fun resetForTest() {
        held.value = 0
        noteRoute()
    }
}

/**
 * While [active] (a send under way on this screen), a route never closes it: it waits until the send is over (iOS
 * `.interactiveDismissDisabled(isSending)` counted by `TabSheets.canClose`, audit 2026-12-08-6 M7, M9, M10, M11).
 */
@Composable
fun HoldsRoutes(active: Boolean) {
    if (active) {
        DisposableEffect(Unit) {
            TabSheets.hold()
            onDispose { TabSheets.release() }
        }
    }
}
