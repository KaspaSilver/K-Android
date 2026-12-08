package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478, audit 2026-12-08-3 L18 and M10: a request past its day is looked for on its pot, at most every six hours;
 *  the owner's pot history reads 5,000 back. */
class GiftRequestLate7d3fTest {
    private val hour = 3_600_000L

    @Test
    fun neverLookedForLooksNow() {
        assertTrue(GiftRequestAsker.lateCheckDue(lastMs = null, nowMs = 1_000L))
    }

    @Test
    fun lookedForWithinSixHoursWaits() {
        val last = 100 * hour
        assertFalse(GiftRequestAsker.lateCheckDue(last, last + 5 * hour))
        assertTrue(GiftRequestAsker.lateCheckDue(last, last + 6 * hour))
    }

    @Test
    fun potHistoryReadsFiveThousandBack() {
        assertEquals(5_000, GiftRequestManager.HISTORY_READ)
    }
}
