package com.kachat.app.services

import com.kachat.app.models.MessageEditEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The user's own edits on their way out, in private chats and groups. One that never left goes back to what the message read
 * before it, and its text waits here for Retry, as in public chats (iOS 5.7 `OutgoingEdits`, audit 2026-12-31 M1). In memory,
 * for the signed-in account.
 */
class OutgoingEdits {
    /** What failed, and which messages have a try going out: either changes what a stored edit reads as. */
    data class State(val failed: Map<String, String> = emptyMap(), val goingOut: Map<String, Long> = emptyMap())

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** What the message read before the tries still going out (null inside: never edited). */
    private val settled = HashMap<String, MessageEditEntity?>()

    /** The text of this message's failed edit, when there is one to retry. */
    fun failedText(targetTxId: String): String? = _state.value.failed[targetTxId]

    @Synchronized
    fun begin(targetTxId: String, time: Long, shown: MessageEditEntity?) {
        if (!settled.containsKey(targetTxId)) settled[targetTxId] = shown
        _state.value = _state.value.let { State(it.failed - targetTxId, it.goingOut + (targetTxId to time)) }
    }

    /** It went (or may have): what a later try goes back to. */
    @Synchronized
    fun went(edit: MessageEditEntity, time: Long) {
        if (_state.value.goingOut[edit.targetTxId] == time) {
            settled.remove(edit.targetTxId)
            _state.value = _state.value.let { it.copy(goingOut = it.goingOut - edit.targetTxId) }
        } else {
            settled[edit.targetTxId] = edit
        }
    }

    /** It never left: what the message goes back to, or null when a later edit of it is on its way. */
    @Synchronized
    fun neverLeft(targetTxId: String, text: String, time: Long): Before? {
        if (_state.value.goingOut[targetTxId] != time) return null
        val before = Before(settled.remove(targetTxId))
        _state.value = _state.value.let { State(it.failed + (targetTxId to text), it.goingOut - targetTxId) }
        return before
    }

    data class Before(val edit: MessageEditEntity?)

    /** Another account is signed in. */
    @Synchronized
    fun clear() {
        settled.clear()
        _state.value = State()
    }

    companion object {
        val shared = OutgoingEdits()

        /**
         * A stored edit as it's to be shown, null when it isn't. One an older K left as failed never reached anyone. One
         * saved as on its way, with no try of it here, was cut off by K closing or the account changing: "Not confirmed".
         */
        fun asRead(edit: MessageEditEntity, state: State): MessageEditEntity? = when {
            edit.deliveryStatus == "failed" -> null
            edit.deliveryStatus != "pending" || edit.targetTxId in state.goingOut -> edit
            edit.targetTxId in state.failed -> null
            else -> edit.copy(deliveryStatus = "warning")
        }

        /** What a message's row says of its edit: Failed with Retry, Not confirmed, or nothing (null). */
        fun rowStatus(edit: MessageEditEntity?, failedText: String?): String? = when {
            failedText != null -> "failed"
            edit?.deliveryStatus == "warning" -> "warning"
            else -> null
        }
    }
}
