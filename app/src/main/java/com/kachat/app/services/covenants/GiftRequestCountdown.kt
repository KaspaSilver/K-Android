package com.kachat.app.services.covenants

import com.kachat.app.R
import com.kachat.app.util.StartupSafety
import com.kachat.app.util.UserFacingError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A gift request waiting for the pot's next turn (each of its coins takes one every 10 minutes), sent by itself when it
 * comes (iOS 1e8a5e22 `GiftRequestCountdown`, owner 2026-12-06): nobody sits on the ask screen for it. It's a message in the
 * link owner's chat from the moment it's asked, and that message counts down ("Request your gift in 1:42"; iOS cbf88b2d,
 * owner 2026-12-06: a toast over every screen before, the request is a chat now). This holds the state the row reads
 * ([GiftRequestChat.card]).
 */
@Singleton
class GiftRequestCountdown @Inject constructor(
    private val asker: GiftRequestAsker,
    private val walletManager: com.kachat.app.services.WalletManager,
    private val chat: dagger.Lazy<GiftRequestChat>,
) {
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

    private val _phase = MutableStateFlow<Phase?>(null)

    /** Where the request on its way is; null: none since K opened. Kept once it's sent or can't go (iOS cbf88b2d: no toast
     *  to hide any more), so its row says so. */
    val phase: StateFlow<Phase?> = _phase.asStateFlow()

    private val _account = MutableStateFlow<String?>(null)

    /** Whose request it is: another account signed in on this phone sees nothing of it (iOS cbf88b2d). */
    val account: StateFlow<String?> = _account.asStateFlow()

    private val _rowId = MutableStateFlow<String?>(null)

    /** The asker's row in the owner's chat ([GiftRequestChat.askId], iOS cbf88b2d). */
    val rowId: StateFlow<String?> = _rowId.asStateFlow()

    /** Its row settled elsewhere (found to have gone, or let go): the countdown no longer speaks for it, so a countdown
     *  phase never shows over a late result (iOS 7d3fc478 `settled`, audit 2026-12-08-5 L19). */
    fun settled(row: String) {
        if (_rowId.value != row) return
        _phase.value = null
        _rowId.value = null
    }

    /** A prepared request on its way, counted down from [turnAt]: false when one is already going (audit 2026-12-06 L5). */
    fun start(request: GiftRequestAsker.Prepared, turnAt: Long? = null): Boolean {
        // Its first state before it starts on the asker's thread, so the sender's first answer (onWait) isn't overwritten
        // by the screen's older turn time (audit 2026-12-07 L7); put back if another one is going after all.
        if (asker.isRunning) return false
        val row = GiftRequestChat.askId(account = request.account, owner = request.link.address, message = request.message)
        val before = Triple(_account.value, _rowId.value, _phase.value)
        _account.value = request.account.lowercase()
        _rowId.value = row
        _phase.value = Phase.Waiting(turnAt)
        val sending = asker.start(request) { next -> _phase.value = Phase.Waiting(next) }
        if (sending == null) {
            _account.value = before.first
            _rowId.value = before.second
            _phase.value = before.third
            return false
        }
        follow(request, row, sending)
        return true
    }

    /** The pot's next turn, heard by a request the ask screen started and handed over (iOS 1c54aa68 `waiting`, audit
     *  2026-12-10-4 L5). */
    fun waiting(next: Long?) {
        if (_rowId.value == null || _phase.value == Phase.Sent) return
        _phase.value = Phase.Waiting(next)
    }

    /**
     * A request already on its way ([sending]), followed from here: the row in the owner's chat and its countdown. The ask
     * screen hands one over when it finds the wait only after the tap (iOS 1c54aa68 `adopt`, audit 2026-12-10-4 L5).
     */
    fun adopt(request: GiftRequestAsker.Prepared, sending: Deferred<String>, turnAt: Long?) {
        val row = GiftRequestChat.askId(account = request.account, owner = request.link.address, message = request.message)
        _account.value = request.account.lowercase()
        _rowId.value = row
        _phase.value = Phase.Waiting(turnAt)
        follow(request, row, sending)
    }

    private fun follow(request: GiftRequestAsker.Prepared, row: String, sending: Deferred<String>) {
        // the owner's chat, with the request in it, at once: the countdown is there (iOS cbf88b2d)
        val signedIn = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()
        if (signedIn == request.account.lowercase()) {
            val at = System.currentTimeMillis()
            scope.launch { chat.get().post(row, request.link.address, request.message, at, isOutgoing = true) }
        }
        scope.launch {
            try {
                sending.await()
                _phase.value = Phase.Sent
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (asker.pending(request.account) != null) {
                    _phase.value = Phase.Later
                } else {
                    // the screen has closed: said in the chat, or nobody hears it (audit 2026-12-06 M2)
                    val why = UserFacingError.message(e, covenantText(R.string.something_went_wrong, "Something went wrong"))
                    _phase.value = Phase.Failed(why)
                    // filed under the asking account, whoever is signed in now (iOS bf7867f7, audit 2026-12-07 M7)
                    chat.get().markFailed(row, why, request.account)
                }
            }
        }
    }

    companion object {
        private const val TAG = "GiftRequestCountdown"

        /** The row's clock until [atMs], "1:42" (iOS `String(format: "%d:%02d")`, seconds rounded up); null once it's
         *  being sent: no time known, or its time has come ("Sending your gift request…"). */
        fun clock(atMs: Long?, nowMs: Long): String? {
            if (atMs == null || atMs <= nowMs) return null
            val left = maxOf(0L, (atMs - nowMs + 999L) / 1000L)
            return String.format(Locale.ROOT, "%d:%02d", left / 60, left % 60)
        }
    }
}
