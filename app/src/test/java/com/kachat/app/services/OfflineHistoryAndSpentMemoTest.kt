package com.kachat.app.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** History fails fast offline; quantum spent checks reuse "not spent" for 10 minutes (iOS ad477625). */
class OfflineHistoryAndSpentMemoTest {
    @Test
    fun aFirstPageThatFailedWithNothingEndsTheLoad() {
        assertTrue(AddressHistoryLoad.firstPageFailedEmpty(complete = false, fetchedCount = 0))
        assertFalse(AddressHistoryLoad.firstPageFailedEmpty(complete = false, fetchedCount = 3))
        assertFalse(AddressHistoryLoad.firstPageFailedEmpty(complete = true, fetchedCount = 0))
    }

    @Test
    fun notSpentIsReusedForTenMinutes() {
        QuantumNotSpentMemo.clearForTest()
        val key = "kaspa:pq"
        assertFalse(QuantumNotSpentMemo.fresh(key, 1_000L))
        QuantumNotSpentMemo.note(key, 1_000L)
        assertTrue(QuantumNotSpentMemo.fresh(key, 1_000L + 599_999L))
        assertFalse(QuantumNotSpentMemo.fresh(key, 1_000L + 600_000L))
        QuantumNotSpentMemo.clearForTest()
    }
}
