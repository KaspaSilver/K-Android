package com.kachat.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478 `FeeSpeed`, audit 2026-12-08 M4/M6, -3 M1, -4 L30. */
class FeeSpeedTest {

    @Test
    fun clampKeepsSpeedsBetweenNormalAndPriority() {
        assertEquals(1.0, FeeSpeed.clamp(0.2), 0.0)
        assertEquals(2.0, FeeSpeed.clamp(2.0), 0.0)
        assertEquals(5.0, FeeSpeed.clamp(40.0), 0.0)
        assertEquals(1.0, FeeSpeed.clamp(Double.NaN), 0.0)
    }

    @Test
    fun scaledRoundsUpAndNeverPassesPriority() {
        assertEquals(25_000L, FeeSpeed.scaled(10_000L, 2.5))
        assertEquals(50_000L, FeeSpeed.scaled(10_000L, 9.0))
        assertEquals(10_000L, FeeSpeed.scaled(10_000L, 0.5))
    }

    @Test
    fun rateIsTheNetworksTimesTheSpeedAndNoneAtNormal() {
        val min = KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM
        assertNull(FeeSpeed.rate(1.0))
        assertEquals(min * 2, FeeSpeed.rate(2.0))
        assertEquals(min * 5, FeeSpeed.rate(5.0))
        assertEquals(min * 5, FeeSpeed.rate(12.0))
        assertEquals(kotlin.math.ceil(min * 1.5).toLong(), FeeSpeed.rate(1.5))
    }

    @Test
    fun mediaAsksPastOneKasAndTextPastAHundredth() {
        // a 0.3 KAS voice note at Priority: 1.5 KAS
        assertTrue(FeeSpeed.needsConfirm(30_000_000L, 5.0))
        assertFalse(FeeSpeed.needsConfirm(30_000_000L, 1.0))
        assertFalse(FeeSpeed.needsConfirm(10_000_000L, 5.0))
        // a text of 0.003 KAS at Priority: 0.015 KAS
        assertTrue(FeeSpeed.textNeedsConfirm(300_000L, 5.0))
        assertFalse(FeeSpeed.textNeedsConfirm(300_000L, 2.0))
        assertTrue(FeeSpeed.asksAbove(300_000L, 5.0, isMedia = false))
        assertFalse(FeeSpeed.asksAbove(300_000L, 5.0, isMedia = true))
    }

    @Test
    fun typedMediaFeeIsAScaleWithinTheLimits() {
        assertEquals(2.0, FeeSpeed.scaleFor(200L, 100L)!!, 0.0)
        assertEquals(5.0, FeeSpeed.scaleFor(10_000L, 100L)!!, 0.0)
        assertEquals(1.0, FeeSpeed.scaleFor(10L, 100L)!!, 0.0)
        assertNull(FeeSpeed.scaleFor(10L, null))
        assertNull(FeeSpeed.scaleFor(10L, 0L))
    }

    @Test
    fun onlyTheThreeSpeedsAreLit() {
        assertEquals(1L, FeeSpeed.multiplierOf(1.0))
        assertEquals(2L, FeeSpeed.multiplierOf(2.0004))
        assertEquals(5L, FeeSpeed.multiplierOf(5.0))
        assertNull(FeeSpeed.multiplierOf(3.0))
        assertNull(FeeSpeed.multiplierOf(0.0))
    }

    @Test
    fun sendAsksOnlyForAFasterTextPastAHundredthNotSaidYesTo() {
        assertTrue(FeeSpeed.sendAsks(2_000_000L, 5.0, acceptedScale = null))
        assertFalse(FeeSpeed.sendAsks(2_000_000L, 5.0, acceptedScale = 5.0))
        assertTrue(FeeSpeed.sendAsks(2_000_000L, 5.0, acceptedScale = 2.0))
        assertFalse(FeeSpeed.sendAsks(500_000L, 5.0, acceptedScale = null))
        assertFalse(FeeSpeed.sendAsks(2_000_000L, 1.0, acceptedScale = null))
        assertFalse(FeeSpeed.sendAsks(null, 5.0, acceptedScale = null))
    }

    @Test
    fun baseFromFeeDividesTheRateBackOut() {
        assertEquals(10_000L, FeeSpeed.baseFromFee(50_000L, rate = 500.0, networkRate = 100.0))
        assertEquals(50_000L, FeeSpeed.baseFromFee(50_000L, rate = 0.0, networkRate = 100.0))
    }
}
