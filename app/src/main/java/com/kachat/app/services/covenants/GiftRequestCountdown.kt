package com.kachat.app.services.covenants

import com.kachat.app.R
import com.kachat.app.util.StartupSafety
import com.kachat.app.util.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A gift request waiting for the pot's next turn (one request every 10 minutes), sent by itself when it comes (iOS 1e8a5e22
 * `GiftRequestCountdown`, owner 2026-12-06): nobody sits on the ask screen for it. A toast just above the dock on every
 * screen, the Welcome Guide's too, says when ("Request your gift in 1:42", then "Gift request sent"); the shell draws it
 * (`GiftRequestCountdownToast`), and it takes no touches.
 *
 * iOS puts it in a window of its own above full-screen covers; here it sits over the shell's screens, under a sheet opened
 * after it (each Android sheet is its own window, drawn over everything before it).
 */
@Singleton
class GiftRequestCountdown @Inject constructor(private val asker: GiftRequestAsker) {
    sealed class Phase {
        /** When it goes out (epoch ms); null while it's being sent. */
        data class Waiting(val at: Long?) : Phase()
        data object Sent : Phase()

        /** It couldn't go out yet: it's kept, and goes the next time K opens. */
        data object Later : Phase()

        /** It can't go: why, in a few words (audit 2026-12-06 M2: the screen has closed, so it's said here). */
        data class Failed(val why: String) : Phase()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val lock = Any()
    private var hiding: Job? = null

    private val _phase = MutableStateFlow<Phase?>(null)

    /** What the toast shows; null: no toast. */
    val phase: StateFlow<Phase?> = _phase.asStateFlow()

    /**
     * A prepared request on its way, counted down from [turnAt]: false when one is already going, and then the toast is
     * left as it is (audit 2026-12-06 L5).
     */
    fun start(request: GiftRequestAsker.Prepared, turnAt: Long? = null): Boolean {
        val sending = asker.start(request) { next -> _phase.value = Phase.Waiting(next) } ?: return false
        synchronized(lock) {
            hiding?.cancel()
            hiding = null
        }
        _phase.value = Phase.Waiting(turnAt)
        scope.launch {
            try {
                sending.await()
                _phase.value = Phase.Sent
                hide(afterMs = 4_000L)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _phase.value = if (asker.pending(request.account) != null) {
                    Phase.Later
                } else {
                    Phase.Failed(UserFacingError.message(e, covenantText(R.string.something_went_wrong, "Something went wrong")))
                }
                hide(afterMs = 6_000L)
            }
        }
        return true
    }

    private fun hide(afterMs: Long) {
        synchronized(lock) {
            hiding?.cancel()
            hiding = scope.launch {
                delay(afterMs)
                _phase.value = null
            }
        }
    }

    companion object {
        private const val TAG = "GiftRequestCountdown"

        /** The toast's clock until [atMs], "1:42" (iOS `String(format: "%d:%02d")`, seconds rounded up); null once it's
         *  being sent: no time known, or its time has come ("Sending your gift request…"). */
        fun clock(atMs: Long?, nowMs: Long): String? {
            if (atMs == null || atMs <= nowMs) return null
            val left = maxOf(0L, (atMs - nowMs + 999L) / 1000L)
            return String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60)
        }
    }
}
