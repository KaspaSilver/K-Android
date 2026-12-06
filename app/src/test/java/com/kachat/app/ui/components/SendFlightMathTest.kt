package com.kachat.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** A sent message's flight (iOS 7e0a520b `SendFlight`): its springs, its ride and who waits for it. */
class SendFlightMathTest {
    @Test
    fun springStartsWholeAndSettles() {
        assertEquals(1.0, SendFlightMath.left(0.0, 0.46, 0.76), 1e-9)
        assertEquals(1.0, SendFlightMath.left(-0.1, 0.46, 0.76), 1e-9)
        // the bubble's springs are there before its copy goes at 0.71 s
        assertTrue(abs(SendFlightMath.left(0.71, 0.40, 0.86)) < 0.01)
        assertTrue(abs(SendFlightMath.left(0.71, 0.46, 0.92)) < 0.01)
        assertTrue(abs(SendFlightMath.left(0.71, 0.46, 0.76)) < 0.02)
    }

    @Test
    fun rideIsIosRideLeft() {
        // iOS Ride.left: damping 0.9, speed 2π / 0.42
        val damping = 0.9
        val speed = 2 * PI / 0.42
        val turn = speed * sqrt(1 - damping * damping)
        for (t in listOf(0.016, 0.1, 0.25, 0.5)) {
            val ios = exp(-damping * speed * t) * (cos(turn * t) + damping * speed / turn * sin(turn * t))
            assertEquals(ios, SendFlightMath.rideLeft(t), 1e-12)
        }
        // done by the time iOS stops it
        assertTrue(SendFlightMath.rideLeft(SendFlightMath.RIDE_SECONDS) < 0.001)
    }

    @Test
    fun aLowDampingSpringPassesItsPlace() {
        // the rising bubble (0.76) overshoots a little, the list's ride (0.9) barely
        val lowest = (1..70).minOf { SendFlightMath.left(it / 100.0, 0.46, 0.76) }
        assertTrue(lowest < 0)
        assertTrue(lowest > -0.05)
    }

    @Test
    fun aLongWayUpLandsWithoutPassingItsPlace() {
        assertEquals(0.76, SendFlightMath.upDamping(0f), 1e-9)
        assertEquals(0.76 + 180.0 / 1_800, SendFlightMath.upDamping(-180f), 1e-9)
        assertEquals(0.92, SendFlightMath.upDamping(-600f), 1e-9)
    }

    @Test
    fun theTextFieldTurnsIntoTheBubbleThenNarrowsAndRises() {
        // iOS 5d533a44: field 40..340, bubble landing at 200 wide 100, 12 past each side of the field
        val across = 40f - 12f - 200f
        val wide = SendFlightMath.fieldWide(100f, 200f, across, 340f, 12f)
        // from where its text starts to 12 past the field's right edge
        assertEquals(340f + 12f - 28f, wide, 1e-4f)
        assertEquals(wide, SendFlightMath.fillWidth(100f, wide, 1.0), 1e-4f)
        assertEquals(100f, SendFlightMath.fillWidth(100f, wide, 0.0), 1e-4f)
        // a bubble wider than the field never starts narrower than itself
        assertEquals(500f, SendFlightMath.fieldWide(500f, 0f, 28f, 340f, 12f), 1e-4f)
        // it hasn't risen until 0.06 s in, and both springs are there before its copy goes
        assertEquals(1.0, SendFlightMath.left(0.05 - SendFlightMath.UP_AFTER, SendFlightMath.UP_RESPONSE, 0.76), 1e-9)
        val landed = SendFlightMath.LANDS_FROM_FIELD_MS / 1_000.0
        assertTrue(abs(SendFlightMath.left(landed, SendFlightMath.ACROSS_RESPONSE, SendFlightMath.ACROSS_DAMPING)) < 0.001)
        assertTrue(abs(SendFlightMath.left(landed - SendFlightMath.UP_AFTER, SendFlightMath.UP_RESPONSE, 0.76)) < 0.01)
    }

    @Test
    fun rideGoesAsFarAsTheLastRowRunsPastTheEnd() {
        // viewport ends at 2000, 300 of it the composer's padding
        assertEquals(120f, SendFlightMath.rideDistance(1_640, 180, 2_000, 300), 0f)
        // in view already: nothing to ride
        assertEquals(0f, SendFlightMath.rideDistance(1_400, 180, 2_000, 300), 0f)
    }

    @Test
    fun onlyAJustMadeProvisionalRowWaits() {
        val now = 1_000_000L
        assertTrue(SendFlightMath.isWaiting(isNew = true, time = now - 200, now = now, animationsOn = true))
        // not a send from this phone, too old, or animations off: shown as always
        assertFalse(SendFlightMath.isWaiting(isNew = false, time = now, now = now, animationsOn = true))
        assertFalse(SendFlightMath.isWaiting(isNew = true, time = now - 1_500, now = now, animationsOn = true))
        assertFalse(SendFlightMath.isWaiting(isNew = true, time = now, now = now, animationsOn = false))
    }

    @Test
    fun itsRealRowIsKnownAgain() {
        assertTrue(SendFlightMath.isSameAsFlown(time = 5_400, flownTime = 5_000))
        assertFalse(SendFlightMath.isSameAsFlown(time = 4_999, flownTime = 5_000))
        assertFalse(SendFlightMath.isSameAsFlown(time = 5_000 + 30_000, flownTime = 5_000))
    }

    @Test
    fun aNewRidePushesWithoutAJump() {
        // in the air with 40 px of its ride left and 10 px of a push: the next send's ride of 200
        val push = SendFlightMath.pushOnNewRide(200f, 40f, 10f)
        // where it is: -remaining + push * fraction, before (ride left 40, push 10) and after (ride 200, all of it)
        assertEquals(-40f + 10f, -200f + push * 1f, 1e-4f)
    }

    @Test
    fun fadesEaseOutOverTheirTime() {
        assertEquals(0f, SendFlightMath.fadeIn(0.0, 0.12), 1e-6f)
        assertEquals(1f, SendFlightMath.fadeIn(0.2, 0.12), 1e-6f)
        val half = SendFlightMath.fadeIn(0.06, 0.12)
        assertTrue(half > 0.5f && half < 1f)
    }

    @Test
    fun aMessageThatComesInGrowsInOnce() {
        var clock = 10_000L
        val arrivals = ChatArrivals { clock }
        val opened = listOf("a" to true, "b" to false)
        arrivals.see(opened, canGrow = true)
        // what the chat's opening brings in is there, not arriving
        clock += 500
        arrivals.see(opened + ("c" to true), canGrow = true)
        assertFalse(arrivals.isArriving("c"))
        clock += 1_000
        arrivals.see(opened + ("c" to true) + ("d" to true) + ("e" to false), canGrow = true)
        assertTrue(arrivals.isArriving("d"))
        assertTrue(arrivals.hasNew)
        // one's own never grows in: it flies
        assertFalse(arrivals.isArriving("e"))
        clock += 700
        assertFalse(arrivals.hasNew)
        assertTrue(arrivals.isArriving("d"))
        clock += 400
        assertFalse(arrivals.isArriving("d"))
    }

    @Test
    fun catchingUpOrInTheBackgroundJustAppears() {
        var clock = 10_000L
        val arrivals = ChatArrivals { clock }
        arrivals.see(listOf("a" to true), canGrow = true)
        clock += 2_000
        arrivals.see(listOf("a" to true, "b" to true, "c" to true, "d" to true, "e" to true), canGrow = true)
        assertFalse(arrivals.hasNew)
        arrivals.see(listOf("e" to true, "f" to true), canGrow = false)
        assertFalse(arrivals.isArriving("f"))
    }

    @Test
    fun theArrivingSpringIsIos() {
        // response 0.46 s: stiffness (2π / 0.46)²
        assertEquals(186.57f, SendFlightMath.stiffness(0.46), 0.01f)
    }
}
