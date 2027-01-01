package com.kachat.app.util

import com.kachat.app.models.KaPostDraft
import com.kachat.app.services.KaPostChainReader
import com.kachat.app.services.explorer.ExplorerChartPoint
import com.kachat.app.viewmodels.KaPostsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 02665da9 (audit 2027-01-01): an edit's length, a server's times and numbers, and deleted posts. */
class Audit0101Test {
    @Test
    fun `an edit is as long as a person counts it, and is never cut in two`() {
        val family = "\uD83D\uDE00"
        assertEquals(1, MessageEdit.length(family))
        assertEquals(0, MessageEdit.length(""))
        assertTrue(MessageEdit.fits("x".repeat(4_000)))
        assertFalse(MessageEdit.fits("x".repeat(4_001)))
        assertTrue(MessageEdit.fits(family.repeat(4_000)))
        assertFalse(MessageEdit.fits(family.repeat(4_001)))
        assertEquals(family.repeat(4_000), MessageEdit.clip(family.repeat(4_001)))
        assertEquals("x".repeat(4_000), MessageEdit.clip("x".repeat(5_000)))
        assertEquals("short", MessageEdit.clip("short"))
    }

    @Test
    fun `a time more than a day ahead never moves a read's place`() {
        val now = 1_800_000_000_000L
        assertEquals(now - 5, listOf(now - 9, now - 5, now + 86_400_001L).newestBlockTime(now))
        assertEquals(now + 86_400_000L, listOf(now, now + 86_400_000L).newestBlockTime(now))
        assertNull(listOf(Long.MAX_VALUE).newestBlockTime(now))
        assertNull(emptyList<Long>().newestBlockTime(now))
    }

    @Test
    fun `a fee past the supply stays there`() {
        assertEquals(6L, UtxoMath.multipliedToMax(2, 3))
        assertEquals(0L, UtxoMath.multipliedToMax(2, 0))
        assertEquals(UtxoMath.MAX_SOMPI, UtxoMath.multipliedToMax(Long.MAX_VALUE / 2, 3))
        assertEquals(UtxoMath.MAX_SOMPI, KaspaMass.calculateFee(2_000, Long.MAX_VALUE))
        assertEquals(200_000L, KaspaMass.calculateFee(2_000, 100))
        assertEquals(UtxoMath.MAX_SOMPI, ColdSendFeeModel.chosenFeeRate(Long.MAX_VALUE, 5, null))
        assertEquals(500L, ColdSendFeeModel.chosenFeeRate(100, 5, null))
        assertEquals(400L, SendFeeModel.extraFee(100, 5, null))
        assertEquals(0L, SendFeeModel.extraFee(100, 1, null))
        assertTrue(ColdSendFeeModel.customFeeRate(Long.MAX_VALUE, 2_000, 100) > 0)
    }

    @Test
    fun `a chart leaves out what its scale can't take`() {
        fun drawable(date: Long, value: Double) = ExplorerChartPoint(date, value).isDrawable
        assertTrue(drawable(1_800_000_000_000L, 0.0))
        for (value in listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 1e30)) assertFalse(drawable(1_800_000_000_000L, value))
        assertFalse(drawable(Long.MAX_VALUE, 1.0))
    }

    @Test
    fun `a post the indexer may not have read yet is new`() {
        fun record(at: Long?) = KaPostChainReader.Record("t", "post", "02aa", "hi", null, at)
        assertTrue(record(null).isNew(1_000_000L))
        assertTrue(record(1_000_000L - 599_999L).isNew(1_000_000L))
        assertFalse(record(1_000_000L - 600_000L).isNew(1_000_000L))
    }

    @Test
    fun `a repost of a deleted post has nothing to show`() {
        val post = KaPostDraft(text = " ", timestamp = 0L, posterAddress = "kaspa:a")
        assertFalse(KaPostsViewModel.hasSomethingToShow(post))
        assertTrue(KaPostsViewModel.hasSomethingToShow(post.copy(text = "hi")))
        assertTrue(KaPostsViewModel.hasSomethingToShow(post.copy(quoted = KaPostDraft.QuotedRef("q", "", "kaspa:b", null))))
    }
}
