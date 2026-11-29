package com.kachat.app.services

import com.kachat.app.viewmodels.KaPostsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS e0ecf6ec (audit 2026-11-29): Posts and the bell. */
class AuditE0ePostsTest {

    // Feed / Following: a pager that never delivered page one isn't fresh

    @Test fun aFailedRefreshLeavesPageOneMissing() {
        // resetSurface's fresh state, then a load that failed: no cursor, more to come
        assertTrue(KaPostsViewModel.pageOneMissing(KaPostsViewModel.PagingState(cursor = null, hasMore = true)))
    }

    @Test fun aDeliveredOrFinishedOrLoadingPagerIsNotMissingPageOne() {
        assertFalse(KaPostsViewModel.pageOneMissing(KaPostsViewModel.PagingState(cursor = "c", hasMore = true)))
        // a feed that fit on one page
        assertFalse(KaPostsViewModel.pageOneMissing(KaPostsViewModel.PagingState(cursor = null, hasMore = false)))
        // still loading: it delivers page one itself
        assertFalse(KaPostsViewModel.pageOneMissing(KaPostsViewModel.PagingState(cursor = null, hasMore = true, isLoadingMore = true)))
    }

    // Mention keys: capped at 1,000, starting over past it

    @Test fun mentionKeyCacheStartsOverAtItsCap() {
        val cache = HashMap<String, String>()
        repeat(KaPostsViewModel.MENTION_KEY_CACHE_LIMIT) { KaPostsViewModel.putCappedStartingOver(cache, "k$it", "v", KaPostsViewModel.MENTION_KEY_CACHE_LIMIT) }
        assertEquals(1_000, cache.size)
        // a key already there is only replaced
        KaPostsViewModel.putCappedStartingOver(cache, "k5", "w", KaPostsViewModel.MENTION_KEY_CACHE_LIMIT)
        assertEquals(1_000, cache.size)
        // a new one past the cap: the rest go
        KaPostsViewModel.putCappedStartingOver(cache, "new", "v", KaPostsViewModel.MENTION_KEY_CACHE_LIMIT)
        assertEquals(mapOf("new" to "v"), cache)
    }

    // Bell: Clear All takes only the wallet rows shown

    private fun entry(id: String, at: Long) = GlobalNotificationCenterStore.Entry(id, "wallet", "t", "b", at, null)

    @Test fun rowsOlderThanTheOldestPostWaitWhileMorePagesAreToCome() {
        val entries = listOf(entry("new", 900), entry("edge", 500), entry("old", 100))
        val shown = GlobalNotificationCenterStore.shownInBell(entries, oldestPostMs = 500, morePostPagesToCome = true)
        assertEquals(listOf("new", "edge"), shown.map { it.id })
    }

    @Test fun everyRowShowsOnceThePostsAreAllInOrNoneAreShown() {
        val entries = listOf(entry("new", 900), entry("old", 100))
        assertEquals(2, GlobalNotificationCenterStore.shownInBell(entries, oldestPostMs = 500, morePostPagesToCome = false).size)
        // Posts off, or no Posts rows loaded
        assertEquals(2, GlobalNotificationCenterStore.shownInBell(entries, oldestPostMs = null, morePostPagesToCome = true).size)
    }
}
