package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 7d3fc478 `retryFeeByPending` (audit 2026-12-08 L5): a retry keeps its first try's fee. */
class RetryFeeMemoryTest {

    @Test
    fun retryWithoutFeeGetsTheFirstTrysFee() {
        val memory = RetryFeeMemory()
        assertEquals(3_000L, memory.remember(3_000L, "pending_a"))
        assertEquals(3_000L, memory.remember(null, "pending_a"))
        assertEquals(3_000L, memory.feeFor("pending_a"))
    }

    @Test
    fun noFeeKeptMeansNetworkFee() {
        val memory = RetryFeeMemory()
        assertNull(memory.remember(null, "pending_b"))
        assertEquals(0, memory.size)
    }

    @Test
    fun aNewFeeReplacesTheOldOne() {
        val memory = RetryFeeMemory()
        memory.remember(1_000L, "p")
        assertEquals(2_000L, memory.remember(2_000L, "p"))
        assertEquals(2_000L, memory.remember(null, "p"))
    }

    @Test
    fun sentForgetsIt() {
        val memory = RetryFeeMemory()
        memory.remember(1_000L, "p")
        memory.forget("p")
        assertNull(memory.remember(null, "p"))
    }

    @Test
    fun atCapacityTheOldestGoesNeverTheOneBeingSet() {
        val memory = RetryFeeMemory(capacity = 2)
        memory.remember(1L, "a")
        memory.remember(2L, "b")
        memory.remember(3L, "c")
        assertEquals(2, memory.size)
        assertNull(memory.feeFor("a"))
        assertEquals(2L, memory.feeFor("b"))
        assertEquals(3L, memory.feeFor("c"))
        // updating one already kept drops nothing
        memory.remember(4L, "b")
        assertEquals(2, memory.size)
        assertEquals(3L, memory.feeFor("c"))
    }
}
