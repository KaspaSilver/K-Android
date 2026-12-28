package com.kachat.app.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.kachat.app.ui.components.ReplySlideMath.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sliding a bubble to reply (iOS 0cfb9cd4 `ReplySlide.swift`): what the gesture decides, in dp. */
class ReplySlideTest {
    private val right = ReplySlideMath.way(isRtl = false)
    private val left = ReplySlideMath.way(isRtl = true)

    @Test
    fun slidesRightAndLeftWhereTheAppReadsRightToLeft() {
        assertEquals(Step.SLIDE, ReplySlideMath.decide(20f, 2f, right, slop = 8f))
        assertEquals(Step.SLIDE, ReplySlideMath.decide(-20f, 2f, left, slop = 8f))
        assertEquals(20f, ReplySlideMath.distance(-20f, left), 0f)
        assertEquals(0f, ReplySlideMath.distance(-20f, right), 0f)
    }

    @Test
    fun givesUpAtOnceUpDownOrBack() {
        // before the system would call it a drag at all: the list takes it
        assertEquals(Step.GIVE_UP, ReplySlideMath.decide(1f, 5f, right, slop = 8f))
        assertEquals(Step.GIVE_UP, ReplySlideMath.decide(1f, -5f, right, slop = 8f))
        assertEquals(Step.GIVE_UP, ReplySlideMath.decide(-5f, 0f, right, slop = 8f))
        assertEquals(Step.GIVE_UP, ReplySlideMath.decide(5f, 0f, left, slop = 8f))
        // too steep to be a slide
        assertEquals(Step.GIVE_UP, ReplySlideMath.decide(12f, 10f, right, slop = 8f))
    }

    @Test
    fun waitsWhileItIsStillATap() {
        assertEquals(Step.WAIT, ReplySlideMath.decide(0f, 0f, right, slop = 8f))
        assertEquals(Step.WAIT, ReplySlideMath.decide(6f, 3f, right, slop = 8f))
        assertEquals(Step.WAIT, ReplySlideMath.decide(-3f, 3f, right, slop = 8f))
    }

    @Test
    fun leavesTheBackGestureItsEdge() {
        assertFalse(ReplySlideMath.isClearOfEdge(24f, 400f, right))
        assertTrue(ReplySlideMath.isClearOfEdge(25f, 400f, right))
        assertTrue(ReplySlideMath.isClearOfEdge(399f, 400f, right))
        assertFalse(ReplySlideMath.isClearOfEdge(376f, 400f, left))
        assertTrue(ReplySlideMath.isClearOfEdge(375f, 400f, left))
        // a phone set to a wider back edge keeps all of it, a narrower one still 24
        assertFalse(ReplySlideMath.isClearOfEdge(38f, 400f, right, edge = 40f))
        assertFalse(ReplySlideMath.isClearOfEdge(20f, 400f, right, edge = 0f))
    }

    @Test
    fun easesPastTheCommitDistance() {
        assertEquals(30f, ReplySlideMath.eased(30f), 0f)
        assertEquals(54f, ReplySlideMath.eased(54f), 0f)
        assertEquals(60f, ReplySlideMath.eased(74f), 0.001f)
        assertEquals(92f, ReplySlideMath.eased(1_000f), 0f)
    }

    @Test
    fun repliesFarEnoughOrWithAFlick() {
        assertTrue(ReplySlideMath.replies(54f, 0f))
        assertFalse(ReplySlideMath.replies(53.9f, 400f))
        assertTrue(ReplySlideMath.replies(30f, 401f))
        assertFalse(ReplySlideMath.replies(29f, 2_000f))
        // flicked back
        assertFalse(ReplySlideMath.replies(40f, -2_000f))
    }

    @Test
    fun startsOnlyOnABubbleAndNeverOnAWaveform() {
        val row = Rect(0f, 0f, 360f, 60f)
        val bubble = Rect(40f, 10f, 240f, 50f)
        val waveform = Rect(80f, 20f, 200f, 44f)
        assertEquals(bubble, ReplySlideMath.bubbleUnder(Offset(50f, 30f), listOf(bubble), listOf(waveform), row))
        assertNull(ReplySlideMath.bubbleUnder(Offset(100f, 30f), listOf(bubble), listOf(waveform), row))
        assertNull(ReplySlideMath.bubbleUnder(Offset(300f, 30f), listOf(bubble), emptyList(), row))
        // nothing to hold in it: the whole row
        assertEquals(row, ReplySlideMath.bubbleUnder(Offset(300f, 30f), emptyList(), emptyList(), row))
    }

    @Test
    fun theArrowSitsInTheGapTheBubbleLeaves() {
        // someone else's row goes whole, picture and all; your own has room before its bubble
        assertEquals(30f, ReplySlideMath.arrowCenter(54f, 40f, 240f, 360f), 0f)
        assertEquals(180f, ReplySlideMath.arrowCenter(54f, 150f, 360f, 360f), 0f)
        // to the left, mirrored
        assertEquals(330f, ReplySlideMath.arrowCenter(-54f, 120f, 320f, 360f), 0f)
        assertEquals(180f, ReplySlideMath.arrowCenter(-54f, 0f, 210f, 360f), 0f)
    }

    @Test
    fun theMessageSetsOffFromItsOwnRow() {
        assertEquals(-300f, ReplySlideMath.rise(rowBottom = 400f, place = 700f, unseen = 60f), 0f)
        assertEquals(60f, ReplySlideMath.rise(rowBottom = null, place = 700f, unseen = 60f), 0f)
    }
}
