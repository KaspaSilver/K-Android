package com.kachat.app.services

import com.kachat.app.R
import com.kachat.app.util.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Whether the last coin read that could tell had a node answer (iOS 7d3fc478 `NodeAnswerWatch`, audit 2026-12-08-2 L23):
 * Invites' and Kaspa Gifts' screens, which said "Checking…" for the whole outage, say no Kaspa node answered instead.
 * Fed by the covenant reads ([com.kachat.app.services.covenants.CovenantNetwork.coins]). Publishes only on a change.
 */
object NodeAnswerWatch {
    private val _noNode = MutableStateFlow(false)
    val noNode: StateFlow<Boolean> = _noNode.asStateFlow()

    fun noted(nodeAnswered: Boolean) {
        if (_noNode.value == nodeAnswered) _noNode.value = !nodeAnswered
    }

    /** "Checking…", or why it can't be checked. A composable reads [noNode] with collectAsState so it redraws. */
    fun checking(noNode: Boolean = _noNode.value): String =
        if (noNode) tr(R.string.a7dchat2_no_node_answered) else tr(R.string.indexer_status_checking)

    /** Back to "a node answered" (tests). */
    internal fun reset() {
        _noNode.value = false
    }
}
