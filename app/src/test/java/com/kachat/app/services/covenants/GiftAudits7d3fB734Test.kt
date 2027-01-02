package com.kachat.app.services.covenants

import com.kachat.app.repository.LocalRowDates
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478: audits 2026-12-07-3 (M3, M4, M8, L2, L3) and 2026-12-07-4 (L8, L12), as ported. */
class GiftAudits7d3fB734Test {
    private fun bytes(b: Int) = ByteArray(32) { b.toByte() }
    private val expiresAt = 1_800_000_000_000L

    @Test
    fun anOpenedGiftsOwedNoteMakesItsGiftAgain() {
        val gift = KaspaGift.of(bytes(0x11), bytes(0x22), expiresAt)!!
        val entry = UnnotedGifts.entry(gift)
        assertEquals(gift, UnnotedGifts.gift(entry))
        assertNull(UnnotedGifts.gift("nonsense"))
        assertNull(UnnotedGifts.gift("zz:yy:1"))
        assertNull(UnnotedGifts.gift("${entry.substringBeforeLast(':')}:not-a-time"))
    }

    @Test
    fun theOwedListKeepsEachOnceAndTheNewest() {
        assertEquals(listOf("a", "b"), UnnotedGifts.adding(listOf("a"), "b"))
        assertEquals(listOf("a", "b"), UnnotedGifts.adding(listOf("a", "b"), "a"))
        val full = (1..UnnotedGifts.KEPT).map { "e$it" }
        val next = UnnotedGifts.adding(full, "new")
        assertEquals(UnnotedGifts.KEPT, next.size)
        assertEquals("new", next.last())
        assertFalse("e1" in next)
    }

    @Test
    fun anOwedNoteIsGivenUpTwoDaysPastItsGiftsEnd() {
        val day = 86_400_000L
        assertFalse(UnnotedGifts.givenUp(expiresAt, expiresAt + day))
        assertTrue(UnnotedGifts.givenUp(expiresAt, expiresAt + 2 * day + 1))
    }

    @Test
    fun aResumeReadOnlyKnowsWhenItReachedItsStop() {
        // ended before the cap: the whole history
        assertTrue(GiftRequestAsker.historyReachedStop(count = 120, oldestAt = 5_000L, stop = 1_000L, cap = 5_000))
        // at the cap, past the stop: read far enough
        assertTrue(GiftRequestAsker.historyReachedStop(count = 5_000, oldestAt = 900L, stop = 1_000L, cap = 5_000))
        // at the cap, short of the stop: says nothing of older ones
        assertFalse(GiftRequestAsker.historyReachedStop(count = 5_000, oldestAt = 5_000L, stop = 1_000L, cap = 5_000))
        assertFalse(GiftRequestAsker.historyReachedStop(count = 5_000, oldestAt = null, stop = 1_000L, cap = 5_000))
    }

    @Test
    fun thePotsReadStopsAtWhatWasReadNotARequestsDate() {
        // a request dated by this phone's clock, ahead of the chain, no longer moves the stop past what was read
        assertEquals(1_100_000L, GiftRequestManager.readFrom(3_000_000L, 2_000_000L))
        assertEquals(2_100_000L, GiftRequestManager.readFrom(3_000_000L, null))
        assertEquals(0L, GiftRequestManager.readFrom(null, null))
        // looking back goes further, never less far (iOS e0b9b90f, audit 2027-01-02)
        assertEquals(500_000L, GiftRequestManager.readFrom(null, 2_000_000L, lookingBack = 1_500_000L))
        assertEquals(1_100_000L, GiftRequestManager.readFrom(null, 2_000_000L, lookingBack = 1L))
    }

    @Test
    fun requestsSavedDated1970AreDatedNow() {
        val now = 1_900_000_000_000L
        fun request(id: String, at: Long) = GiftRequestManager.Request(id = id, address = "kaspa:q$id", message = "", mark = "", at = at)
        val fine = listOf(request("a", 1_700_000_000_000L))
        assertSame(fine, GiftRequestManager.redatedEpochRequests(fine, now))
        val redated = GiftRequestManager.redatedEpochRequests(fine + request("b", 0L), now)
        assertEquals(listOf(1_700_000_000_000L, now), redated.map { it.at })
    }

    @Test
    fun rowIdsAreTrimmedOnlyPastTheCapAndNotAgainAtOnce() {
        assertFalse(GiftRequestChat.shouldTrim(GiftRequestChat.MOST, null))
        assertTrue(GiftRequestChat.shouldTrim(GiftRequestChat.MOST + 1, null))
        val nothingAt = GiftRequestChat.MOST + 10
        assertFalse(GiftRequestChat.shouldTrim(nothingAt + 5, nothingAt))
        assertTrue(GiftRequestChat.shouldTrim(nothingAt + GiftRequestChat.TRIM_EVERY, nothingAt))
    }

    @Test
    fun aChatBeganWithItsFirstMessageThatIsntKs() = runBlocking {
        val rows = listOf("k1" to 10L, "K2" to 20L, "real" to 30L, "k3" to 40L)
        suspend fun read(local: Set<String>) = LocalRowDates.earliestNotLocal(local) { limit, offset -> rows.drop(offset).take(limit) }
        assertEquals(30L, read(setOf("k1", "k2", "k3")))
        assertEquals(10L, read(emptySet()))
        assertNull(read(setOf("k1", "k2", "real", "k3")))
        // past a batch of K's own rows
        val many = (1..40).map { "k$it" to it.toLong() } + ("real" to 99L)
        val manyLocal = (1..40).map { "k$it" }.toSet()
        assertEquals(99L, LocalRowDates.earliestNotLocal(manyLocal) { limit, offset -> many.drop(offset).take(limit) })
    }
}
