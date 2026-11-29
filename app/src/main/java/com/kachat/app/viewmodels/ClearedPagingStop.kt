package com.kachat.app.viewmodels

import com.kachat.app.services.KNotification
import com.kachat.app.services.KPage
import com.kachat.app.services.KaPostsUnseenStore

/**
 * Bell paging stops at Clear All's cut-off (iOS a0271930): once a page reached rows at or before
 * [clearedThrough], every later page holds only cleared rows, so it isn't fetched. One per load.
 * Moved out of [KaPostsViewModel] so it can be tested (release audit 2026-11-29 R6-L5).
 */
internal class ClearedPagingStop<T>(
    private val clearedThrough: () -> Long,
    private val timestampOf: (T) -> Long,
) {
    private var oldestSeen = Long.MAX_VALUE

    /** A page reached the cut-off: nothing further back is fetched. */
    val reached: Boolean get() = KaPostsUnseenStore.reachedCleared(oldestSeen, clearedThrough())

    /** [load]s the next page, or answers an empty one once the cut-off was [reached]. */
    suspend fun fetch(load: suspend () -> KPage<T>): KPage<T> {
        if (reached) return KPage.empty()
        val page = load()
        page.items.minOfOrNull(timestampOf)?.let { oldestSeen = minOf(oldestSeen, it) }
        return page
    }
}

/** The bell's stop, reading the store's cut-off as each page comes in. */
internal fun ClearedPagingStop(store: KaPostsUnseenStore): ClearedPagingStop<KNotification> =
    ClearedPagingStop({ store.clearedThrough }, KNotification::timestamp)
