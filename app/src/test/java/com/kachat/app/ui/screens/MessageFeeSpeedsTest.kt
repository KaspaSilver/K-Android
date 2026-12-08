package com.kachat.app.ui.screens

import com.kachat.app.ui.components.KeyboardHeightMemory
import com.kachat.app.ui.screens.MessageFeeSpeeds.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The composer's speeds (iOS 7d3fc478): audit 2026-12-08 M4, L3, -2 M1/M3/L2, -3 M1/L6, -4 L30. */
class MessageFeeSpeedsTest {

    @Test
    fun aTextSpeedPastAHundredthAsksFirst() {
        val speeds = MessageFeeSpeeds()
        assertTrue(speeds.askOrSet(Subject.TEXT, 2.0, baseSompi = 10_000L))
        assertEquals(2.0, speeds.textScale, 0.0)
        assertFalse(speeds.askOrSet(Subject.TEXT, 5.0, baseSompi = 300_000L))
        assertEquals(2.0, speeds.textScale, 0.0)
        val pending = speeds.pendingHigh!!
        assertEquals(Subject.TEXT to 5.0, pending)
        assertFalse(speeds.highFeeFromSend)
        // the question's onDone runs before Use It
        speeds.dismissHigh(Subject.TEXT, typed = false)
        speeds.accept(pending, typed = false)
        assertEquals(5.0, speeds.textScale, 0.0)
        assertEquals(5.0, speeds.acceptedTextScale!!, 0.0)
        assertEquals(FeeTier.PRIORITY, speeds.tier)
    }

    @Test
    fun mediaAsksOnlyPastOneKasAndIsCapped() {
        val speeds = MessageFeeSpeeds()
        assertTrue(speeds.askOrSet(Subject.VOICE, 50.0, baseSompi = 300_000L))
        assertEquals(5.0, speeds.voiceScale, 0.0)
        assertFalse(speeds.askOrSet(Subject.PHOTO, 5.0, baseSompi = 30_000_000L))
        speeds.dismissHigh(Subject.PHOTO, typed = false)
        assertNull(speeds.pendingHigh)
        assertEquals(1.0, speeds.photoScale, 0.0)
        assertEquals(FeeTier.NORMAL, speeds.tier)
    }

    @Test
    fun sendAsksOnceAndUseItSends() {
        val speeds = MessageFeeSpeeds()
        speeds.textScale = 5.0
        assertTrue(speeds.askAtSend(feeSompi = 2_000_000L))
        assertEquals(1.0, speeds.textScale, 0.0)
        assertTrue(speeds.highFeeFromSend)
        val pending = speeds.pendingHigh!!
        speeds.dismissHigh(Subject.TEXT, typed = false)
        speeds.accept(pending, typed = false)
        assertEquals(5.0, speeds.textScale, 0.0)
        // said yes to: Send goes
        assertFalse(speeds.askAtSend(feeSompi = 2_100_000L))
        assertNull(speeds.acceptedTextScale)
        assertEquals(5.0, speeds.takeTextScale(), 0.0)
        assertEquals(1.0, speeds.textScale, 0.0)
        assertEquals(FeeTier.NORMAL, speeds.tier)
    }

    @Test
    fun cancelPutsBackWhatThePanelFound() {
        val speeds = MessageFeeSpeeds()
        speeds.textScale = 2.0
        speeds.open(Subject.TEXT, typedRate = null)
        assertEquals(FeeTier.FAST, speeds.tier)
        assertTrue(speeds.showPanel)
        speeds.tier = FeeTier.PRIORITY
        speeds.askOrSet(Subject.TEXT, 5.0, baseSompi = 1_000L)
        var restored: Long? = -1L
        speeds.cancel { restored = it }
        assertEquals(2.0, speeds.textScale, 0.0)
        assertEquals(FeeTier.FAST, speeds.tier)
        assertNull(restored)
        assertFalse(speeds.showPanel)
    }

    @Test
    fun aTypedFeeLightsNoSpeed() {
        val speeds = MessageFeeSpeeds()
        speeds.textScale = 2.0
        assertTrue(speeds.isCustom(Subject.TEXT, typed = true))
        assertFalse(speeds.isCustom(Subject.TEXT, typed = false))
        speeds.voiceScale = 3.3
        assertTrue(speeds.isCustom(Subject.VOICE, typed = false))
    }

    @Test
    fun aQualityPickedAfterASpeedAsksAgain() {
        val speeds = MessageFeeSpeeds()
        speeds.photoScale = 5.0
        assertFalse(speeds.askForPhotoQuality(baseSompi = 1_000_000L))
        assertTrue(speeds.askForPhotoQuality(baseSompi = 30_000_000L))
        assertEquals(1.0, speeds.photoScale, 0.0)
        assertEquals(Subject.PHOTO to 5.0, speeds.pendingHigh)
    }

    @Test
    fun resetForgetsEverything() {
        val speeds = MessageFeeSpeeds()
        speeds.textScale = 5.0
        speeds.askAtSend(2_000_000L)
        speeds.reset()
        assertNull(speeds.pendingHigh)
        assertFalse(speeds.highFeeFromSend)
        assertEquals(1.0, speeds.textScale, 0.0)
    }

    @Test
    fun panelIsTheKeyboardsHeightAndNeverTooSlim() {
        assertEquals(366f + 0f, KeyboardHeightMemory.panelHeightDp(null, 900f, 0f), 0f)
        assertEquals(330f + 48f, KeyboardHeightMemory.panelHeightDp(null, 700f, 48f), 0f)
        assertEquals(430f, KeyboardHeightMemory.panelHeightDp(400f, 900f, 48f), 0f)
    }
}
