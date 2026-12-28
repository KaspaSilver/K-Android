package com.kachat.app.ui.screens.arcade

import org.junit.Assert.assertEquals
import org.junit.Test

/** Blocks' timing and drag, as iPhone's `BlocksPlayView` (iOS 5f571d4d). */
class BlocksPlayRulesTest {

    @Test
    fun `a row takes 800 ms at first, less with every level, never under 90`() {
        assertEquals(800L, blocksStepMillis(1))
        assertEquals(688L, blocksStepMillis(2))
        assertEquals(591L, blocksStepMillis(3))
        assertEquals(90L, blocksStepMillis(16))
        assertEquals(90L, blocksStepMillis(500))
    }

    @Test
    fun `a drag moves a column for every cell's width, from halfway across it, both ways alike`() {
        assertEquals(0, blocksDragColumns(9f, 20f))
        assertEquals(1, blocksDragColumns(10f, 20f))
        assertEquals(3, blocksDragColumns(62f, 20f))
        assertEquals(0, blocksDragColumns(-9f, 20f))
        assertEquals(-1, blocksDragColumns(-10f, 20f))
        assertEquals(-3, blocksDragColumns(-62f, 20f))
    }
}
