package com.kachat.app.viewmodels

import com.kachat.app.services.KPage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Release audit 2026-11-29 R6-L5: bell paging stops once a page reaches Clear All's cut-off. */
class ClearedPagingStopTest {

    private fun page(vararg timestamps: Long, hasMore: Boolean = true): KPage<Long> =
        KPage(timestamps.toList(), timestamps.map { "id$it" }, cursor = "c", hasMore = hasMore)

    @Test
    fun `nothing cleared pages on to the end`() = runBlocking {
        val stop = ClearedPagingStop<Long>({ 0L }, { it })
        var loads = 0
        assertEquals(listOf(300L, 200L), stop.fetch { loads++; page(300L, 200L) }.items)
        assertEquals(listOf(100L, 1L), stop.fetch { loads++; page(100L, 1L) }.items)
        assertFalse(stop.reached)
        assertEquals(2, loads)
    }

    @Test
    fun `a page reaching the cut-off is shown, the next one isn't fetched`() = runBlocking {
        val stop = ClearedPagingStop<Long>({ 150L }, { it })
        var loads = 0
        stop.fetch { loads++; page(300L, 200L) }
        assertFalse(stop.reached)
        // the page that crosses the cut-off still comes back whole: its cleared rows are left
        // out by the list (KaPostsUnseenStore.isRemoved), not here
        assertEquals(listOf(160L, 150L), stop.fetch { loads++; page(160L, 150L) }.items)
        assertTrue(stop.reached)
        val after = stop.fetch { loads++; page(100L) }
        assertTrue(after.items.isEmpty())
        assertFalse(after.hasMore)
        assertEquals(2, loads)
    }

    @Test
    fun `the oldest row counts, whatever the page's order`() = runBlocking {
        val stop = ClearedPagingStop<Long>({ 150L }, { it })
        stop.fetch { page(120L, 400L, 300L) }
        assertTrue(stop.reached)
    }

    @Test
    fun `an empty page doesn't move the stop`() = runBlocking {
        val stop = ClearedPagingStop<Long>({ 150L }, { it })
        stop.fetch { page(hasMore = false) }
        assertFalse(stop.reached)
    }

    @Test
    fun `a Clear All made while paging takes effect on the next fetch`() = runBlocking {
        var cleared = 0L
        val stop = ClearedPagingStop<Long>({ cleared }, { it })
        stop.fetch { page(300L, 200L) }
        assertFalse(stop.reached)
        cleared = 250L
        assertTrue(stop.reached)
        var loaded = false
        assertTrue(stop.fetch { loaded = true; page(100L) }.items.isEmpty())
        assertFalse(loaded)
    }
}
