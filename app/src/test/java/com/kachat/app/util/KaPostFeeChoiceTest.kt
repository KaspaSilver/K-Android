package com.kachat.app.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** iOS 7d3fc478 `KaPostFeeChoice`: audit 2026-12-08 L2, -2 L5, -3 L5, -5 L11. */
class KaPostFeeChoiceTest {
    private var now = 1_000_000L

    @Before
    fun setUp() {
        KaPostFeeChoice.reset()
        KaPostFeeChoice.clock = { now }
    }

    @After
    fun tearDown() = KaPostFeeChoice.reset()

    @Test
    fun aPickIsByAccountAndTrimmedText() {
        KaPostFeeChoice.set(5.0, "gm ", "kaspa:AAA")
        assertEquals(5.0, KaPostFeeChoice.scale("gm", "kaspa:aaa"), 0.0)
        assertEquals(1.0, KaPostFeeChoice.scale("gm", "kaspa:bbb"), 0.0)
        assertEquals(1.0, KaPostFeeChoice.scale("gn", "kaspa:aaa"), 0.0)
    }

    @Test
    fun sameWordsQueueEachWithItsOwnSpeed() {
        KaPostFeeChoice.set(5.0, "gm", "a")
        KaPostFeeChoice.clear("gm", "a")
        assertEquals(5.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
        KaPostFeeChoice.done("gm", "a")
        assertEquals(1.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
        KaPostFeeChoice.done("gm", "a")
        assertNull(KaPostFeeChoice.latest("gm", "a"))
    }

    @Test
    fun undoneTakesBackItsOwnSpeed() {
        KaPostFeeChoice.set(2.0, "gm", "a")
        KaPostFeeChoice.set(5.0, "gm", "a")
        KaPostFeeChoice.set(1.0, "gm", "a")
        KaPostFeeChoice.undone("gm", "a", scale = 5.0)
        assertEquals(2.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
        assertEquals(1.0, KaPostFeeChoice.latest("gm", "a")!!, 0.0)
        // unknown: the newest
        KaPostFeeChoice.undone("gm", "a")
        assertEquals(2.0, KaPostFeeChoice.latest("gm", "a")!!, 0.0)
    }

    @Test
    fun picksAreKeptFifteenMinutes() {
        KaPostFeeChoice.set(5.0, "gm", "a")
        now += 14 * 60 * 1000L
        assertEquals(5.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
        now += 2 * 60 * 1000L
        assertEquals(1.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
    }

    @Test
    fun hasSaysWhetherAPickWaits() {
        assertEquals(false, KaPostFeeChoice.has("gm", "a"))
        KaPostFeeChoice.set(2.0, "gm", "a")
        assertEquals(true, KaPostFeeChoice.has("gm", "a"))
        KaPostFeeChoice.done("gm", "a")
        assertEquals(false, KaPostFeeChoice.has("gm", "a"))
    }

    @Test
    fun speedsAreCappedAtPriority() {
        KaPostFeeChoice.set(40.0, "gm", "a")
        assertEquals(5.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
    }

    /** iOS 7612c310, audit 2026-12-08-6 M3: a failed post's speed leaves the queue with it. */
    @Test
    fun aFailedPostTakesItsSpeedOutOfTheQueue() {
        KaPostFeeChoice.set(5.0, "gm", "a")
        assertEquals(5.0, KaPostFeeChoice.failed("gm", "a")!!, 0.0)
        // the same words posted again at Normal never pay the failed one's Priority
        KaPostFeeChoice.clear("gm", "a")
        assertEquals(1.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
        assertNull(KaPostFeeChoice.failed("gm", "b"))
        assertNull(KaPostFeeChoice.failed("gn", "a"))
    }

    @Test
    fun aFailedPostsRetryPutsItsSpeedBack() {
        KaPostFeeChoice.set(5.0, "gm", "a")
        val kept = KaPostFeeChoice.failed("gm", "a")!!
        assertEquals(false, KaPostFeeChoice.has("gm", "a"))
        KaPostFeeChoice.set(kept, "gm", "a")
        assertEquals(5.0, KaPostFeeChoice.scale("gm", "a"), 0.0)
    }
}
