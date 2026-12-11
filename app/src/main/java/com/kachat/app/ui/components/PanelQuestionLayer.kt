package com.kachat.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf

/**
 * The app's panel question ([PanelQuestion]) asked from outside a screen (a link handled outside Compose), shown over
 * whatever is up (iOS 1c54aa68 `PanelQuestionLayer`, audit 2026-12-10-4 L6: a system alert before). [Host] is laid
 * once at the root of the app.
 */
object PanelQuestionLayer {
    class Request(val title: String, val note: String, val choices: List<FloatingActionItem>)

    private val current = mutableStateOf<Request?>(null)

    /** Shows it; one asked while another is up takes its place. Main thread. */
    fun present(title: String, note: String, choices: List<FloatingActionItem>) {
        current.value = Request(title, note, choices)
    }

    @Composable
    fun Host() {
        val request = current.value
        PanelQuestion(
            question = request?.let { PanelMenu.Question(it.title, it.note) },
            choices = request?.choices.orEmpty(),
            onDone = { if (current.value === request) current.value = null },
            alwaysShows = true,
        )
    }
}
