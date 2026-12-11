package com.kachat.app.services.kachatnames

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The `.kachat` registry rules of iOS 1c54aa68 (audit 2026-12-10-4 and the rest), round 2. */
class KachatNamesRound1c54bTest {
    private val minute = 60_000L

    @Test
    fun `an automatic refresh on the indexer asks the source only every 5 minutes`() {
        val now = 10_000_000L
        // pull to refresh and read-your-writes always ask
        assertTrue(KachatNamesRegistry.sourceCheckDue(announce = true, onIndexer = true, checkedAtMs = now - 1_000L, nowMs = now))
        // on the chain it always asks, to go back to the indexer as soon as it can
        assertTrue(KachatNamesRegistry.sourceCheckDue(announce = false, onIndexer = false, checkedAtMs = now - 1_000L, nowMs = now))
        assertTrue(KachatNamesRegistry.sourceCheckDue(announce = false, onIndexer = true, checkedAtMs = null, nowMs = now))
        assertFalse(KachatNamesRegistry.sourceCheckDue(announce = false, onIndexer = true, checkedAtMs = now - 4 * minute, nowMs = now))
        assertTrue(KachatNamesRegistry.sourceCheckDue(announce = false, onIndexer = true, checkedAtMs = now - 5 * minute, nowMs = now))
    }

    @Test
    fun `the standby copy is walked at most every 6 hours`() {
        val now = 100_000_000L
        assertTrue(KachatNamesRegistry.standbyWalkDue(null, now))
        assertFalse(KachatNamesRegistry.standbyWalkDue(now - 5 * 60 * minute, now))
        assertTrue(KachatNamesRegistry.standbyWalkDue(now - 6 * 60 * minute, now))
    }

    @Test
    fun `the notifier checks after a quiet refresh only every 20 minutes`() {
        val now = 50_000_000L
        assertTrue(KachatNamesNotifier.quietCheckDue(force = true, lastAtMs = now, nowMs = now))
        assertTrue(KachatNamesNotifier.quietCheckDue(force = false, lastAtMs = null, nowMs = now))
        assertFalse(KachatNamesNotifier.quietCheckDue(force = false, lastAtMs = now - 19 * minute, nowMs = now))
        assertTrue(KachatNamesNotifier.quietCheckDue(force = false, lastAtMs = now - 20 * minute, nowMs = now))
    }

    @Test
    fun `identities past the in-memory cap drop the least recently stamped, a hundred extra`() {
        val keys = (0 until 1_510).map { "k$it" }
        val stamps = keys.withIndex().associate { (i, k) -> k to i.toLong() }
        val drop = KachatNamesRegistry.identitiesToDrop(keys, 1_500) { stamps.getValue(it) }
        assertEquals(110, drop.size)
        assertTrue("k0" in drop && "k109" in drop)
        assertFalse("k110" in drop)
        assertTrue(KachatNamesRegistry.identitiesToDrop(keys.take(1_500), 1_500) { 0L }.isEmpty())
    }

    @Test
    fun `social answers of strangers go first, kept ones only past the overall cap`() {
        fun entry(at: Long, kept: Boolean) = KachatSocialImageResolver.Entry(SocialProfile(avatar = "a"), at, kept)
        val entries = mapOf(
            "kept-old" to entry(1, kept = true),
            "stranger-old" to entry(2, kept = false),
            "stranger-new" to entry(5, kept = false),
            "kept-new" to entry(6, kept = true),
        )
        // two strangers over a cap of one: the older stranger goes, never the older kept one
        assertEquals(setOf("stranger-old"), KachatSocialImageResolver.socialEntriesToDrop(entries, maxUnkept = 1, maxAll = 10))
        // past the overall cap the oldest of what's left goes, kept or not
        assertEquals(
            setOf("stranger-old", "kept-old"),
            KachatSocialImageResolver.socialEntriesToDrop(entries, maxUnkept = 1, maxAll = 2),
        )
        assertTrue(KachatSocialImageResolver.socialEntriesToDrop(entries, maxUnkept = 5, maxAll = 5).isEmpty())
    }

    @Test
    fun `the claim driver backs off 5 then 30 then 60 s when nothing changes`() {
        assertEquals(2_000L, KachatNamesActions.driverDelayMs(registering = true, maturing = false, idleTicks = 9))
        assertEquals(5_000L, KachatNamesActions.driverDelayMs(registering = false, maturing = true, idleTicks = 9))
        assertEquals(5_000L, KachatNamesActions.driverDelayMs(registering = false, maturing = false, idleTicks = 2))
        assertEquals(30_000L, KachatNamesActions.driverDelayMs(registering = false, maturing = false, idleTicks = 5))
        assertEquals(60_000L, KachatNamesActions.driverDelayMs(registering = false, maturing = false, idleTicks = 6))
    }

    @Test
    fun `the virtual DAA is published only when it moved 50 or more`() {
        assertTrue(KachatNamesActions.virtualDaaPublishes(null, 1_000L))
        assertFalse(KachatNamesActions.virtualDaaPublishes(1_000L, 1_049L))
        assertTrue(KachatNamesActions.virtualDaaPublishes(1_000L, 1_050L))
        // another node behind the last: taken
        assertTrue(KachatNamesActions.virtualDaaPublishes(1_000L, 999L))
    }

    @Test
    fun `the own profile is synced at most once a minute`() {
        val now = 9_000_000L
        assertTrue(KachatNamesActions.ownProfileSyncDue(null, now))
        assertFalse(KachatNamesActions.ownProfileSyncDue(now - 59_000L, now))
        assertTrue(KachatNamesActions.ownProfileSyncDue(now - 60_000L, now))
    }
}
