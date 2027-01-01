package com.kachat.app.ui.screens

/**
 * A thread being written (iOS 5.7, owner 2026-12-30): [others] in order, all but the post in the editor, and where that one
 * sits among them when an earlier one was brought back ([editorIndex]; null is the end). Pure, for the tests.
 */
internal data class KaPostComposerThread(val others: List<String> = emptyList(), val editorIndex: Int? = null) {
    val slot: Int get() = (editorIndex ?: others.size).coerceIn(0, others.size)

    /** Everything that would be posted right now: the editor's [body] in its place. */
    fun all(body: String): List<String> =
        if (body.isEmpty()) others else others.take(slot) + body + others.drop(slot)

    /** A post of it tapped: it comes back into the editor (the second), and the editor's own [body] takes its place in the
     *  thread. */
    fun bringBack(index: Int, body: String): Pair<KaPostComposerThread, String>? {
        if (index !in others.indices) return null
        val all = all(body).toMutableList()
        val target = if (body.isNotEmpty() && index >= slot) index + 1 else index
        val back = all.removeAt(target)
        return KaPostComposerThread(all, target.takeIf { it != all.size }) to back
    }

    fun remove(index: Int): KaPostComposerThread {
        if (index !in others.indices) return this
        val at = slot
        val left = others.filterIndexed { i, _ -> i != index }
        val moved = editorIndex?.let { if (index < at) at - 1 else at }
        return KaPostComposerThread(left, moved?.takeIf { it < left.size })
    }

    /** The editor's post joins the thread, and the editor is empty for a new one at the end. */
    fun stack(body: String): KaPostComposerThread = KaPostComposerThread(all(body))

    /** The number on the post at [index] of [others]. */
    fun number(index: Int): Int = if (index < slot) index + 1 else index + 2
}
