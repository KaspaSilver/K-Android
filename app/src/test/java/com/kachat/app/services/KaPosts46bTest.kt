package com.kachat.app.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Posts fixes ported from iOS 46bde0ad (audits 2026-12-01-2 M4, M5, L15). */
class KaPosts46bTest {

    // MARK: - The indexer's clock (L15)

    @Test
    fun indexerClockAheadIsUsedWithASecondMore() {
        val reading = KaPostsIndexerClock.Reading(offsetMs = 90_000L, atMs = 1_000_000L)
        assertEquals(1_000_000L + 60_000L + 90_000L + 1_000L, KaPostsIndexerClock.awareNow(reading, 1_060_000L))
    }

    @Test
    fun indexerClockNeverEarlierThanThePhone() {
        val behind = KaPostsIndexerClock.Reading(offsetMs = -30_000L, atMs = 1_000_000L)
        assertEquals(1_010_000L, KaPostsIndexerClock.awareNow(behind, 1_010_000L))
        assertEquals(5_000L, KaPostsIndexerClock.awareNow(null, 5_000L))
    }

    @Test
    fun indexerClockReadingGoesStaleAfterThirtyMinutes() {
        val reading = KaPostsIndexerClock.Reading(offsetMs = 90_000L, atMs = 0L)
        val now = KaPostsIndexerClock.FRESH_MS
        assertEquals(now, KaPostsIndexerClock.awareNow(reading, now))
    }

    @Test
    fun brokenHeaderKeepsTheReading() {
        val current = KaPostsIndexerClock.Reading(offsetMs = 5_000L, atMs = 100L)
        assertSame(current, KaPostsIndexerClock.nextReading(current, KaPostsIndexerClock.MAX_OFFSET_MS, 200L))
        assertNull(KaPostsIndexerClock.nextReading(null, -KaPostsIndexerClock.MAX_OFFSET_MS - 1, 200L))
    }

    @Test
    fun cachedAnswerNeverReplacesAFreshReadingAhead() {
        val ahead = KaPostsIndexerClock.Reading(offsetMs = 5_000L, atMs = 100L)
        assertSame(ahead, KaPostsIndexerClock.nextReading(ahead, -2_000L, 200L))
        // once that reading is stale, the new one is taken
        val later = 100L + KaPostsIndexerClock.FRESH_MS
        assertEquals(KaPostsIndexerClock.Reading(-2_000L, later), KaPostsIndexerClock.nextReading(ahead, -2_000L, later))
        // a newer reading ahead always replaces it
        assertEquals(KaPostsIndexerClock.Reading(7_000L, 300L), KaPostsIndexerClock.nextReading(ahead, 7_000L, 300L))
    }

    // MARK: - Cancelled on the indexer (M5)

    private val scheduled = KaPostScheduledEntry.STATUS_SCHEDULED
    private val cancelled = KaPostScheduledEntry.STATUS_CANCELLED

    @Test
    fun lostEditCancelIsRescheduled() {
        assertEquals(
            KaPostsScheduledStore.ServerCancelOutcome.RESCHEDULE,
            KaPostsScheduledStore.serverCancelOutcome(cancelled, scheduled, owed = false, lostCancel = true),
        )
    }

    @Test
    fun cancelKDidNotAskForIsMarked() {
        assertEquals(
            KaPostsScheduledStore.ServerCancelOutcome.MARK_CANCELLED,
            KaPostsScheduledStore.serverCancelOutcome(cancelled, scheduled, owed = false, lostCancel = false),
        )
    }

    @Test
    fun owedCancelOrOtherStatusChangesNothingHere() {
        assertEquals(
            KaPostsScheduledStore.ServerCancelOutcome.NONE,
            KaPostsScheduledStore.serverCancelOutcome(cancelled, scheduled, owed = true, lostCancel = true),
        )
        assertEquals(
            KaPostsScheduledStore.ServerCancelOutcome.NONE,
            KaPostsScheduledStore.serverCancelOutcome(KaPostScheduledEntry.STATUS_SUBMITTED, scheduled, owed = false, lostCancel = true),
        )
        assertEquals(
            KaPostsScheduledStore.ServerCancelOutcome.NONE,
            KaPostsScheduledStore.serverCancelOutcome(cancelled, KaPostScheduledEntry.STATUS_FAILED, owed = false, lostCancel = false),
        )
    }

    @Test
    fun lostCancelsKeyIsPerAccount() {
        val a = KaPostsScheduledStore.lostCancelsKeyFor("kaspa:qa")
        val b = KaPostsScheduledStore.lostCancelsKeyFor("kaspa:qb")
        assertNotEquals(a, b)
        assertNotEquals(a, KaPostsScheduledStore.pendingCancelsKeyFor("kaspa:qa"))
    }

    // MARK: - Tips From follows a quantum change slot (M4)

    private val base = WalletManager.QUANTUM_INDEX_BASE

    @Test
    fun tipsFromFollowsToTheQuantumChangeSlot() {
        assertEquals(base + 3, KaPostsTipSourceFollow.followed(base + 2, base + 2, base + 3))
    }

    @Test
    fun tipsFromStaysWhenItIsAnotherAddress() {
        assertNull(KaPostsTipSourceFollow.followed(base + 5, base + 2, base + 3))
        assertNull(KaPostsTipSourceFollow.followed(null, base + 2, base + 3))
    }

    @Test
    fun tipsFromNeverMovesToARegularSlotOrInPlace() {
        assertNull(KaPostsTipSourceFollow.followed(4, 4, 7))
        assertNull(KaPostsTipSourceFollow.followed(base + 2, base + 2, base + 2))
        assertNull(KaPostsTipSourceFollow.followed(-1, -1, base + 1))
    }
}
