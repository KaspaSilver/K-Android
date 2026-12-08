package com.kachat.app.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An empty answer from the REST API alone says nothing about a balance (iOS 7d3fc478, audit 2026-12-08-4 M3,
 *  2026-12-08-5 L28, L37). */
class RestOnlyBalanceTest {
    @Test
    fun restAloneAnsweringZeroSaysNothing() {
        assertTrue(RestOnlyBalance.saysNothing(fromNode = null, balance = 0L))
    }

    @Test
    fun aRestFigureAboveZeroIsTaken() {
        assertFalse(RestOnlyBalance.saysNothing(fromNode = null, balance = 5_000L))
    }

    @Test
    fun aNodesZeroIsAZero() {
        assertFalse(RestOnlyBalance.saysNothing(fromNode = 0L, balance = 0L))
    }
}
