package com.kachat.app.ui.screens.covenants

import com.kachat.app.services.covenants.KaspaGiftState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Invites' screens (iOS 7e0a520b InviteViews.swift): what shows when. */
class InviteRulesTest {
    @Test
    fun bottomAsksForAUsernameOnlyOnceLoadedAndWithNothingSaved() {
        assertEquals(InviteRules.Bottom.GET_USERNAME, InviteRules.bottom(isLoaded = true, hasUsername = false, savedCount = 0, potIsLow = true))
        // saved ones can still be made without a username
        assertEquals(InviteRules.Bottom.INVITE, InviteRules.bottom(isLoaded = true, hasUsername = false, savedCount = 2, potIsLow = false))
        // not loaded yet: Invite Someone, disabled by its count
        assertEquals(InviteRules.Bottom.INVITE, InviteRules.bottom(isLoaded = false, hasUsername = false, savedCount = 0, potIsLow = true))
    }

    @Test
    fun bottomOffersThePotWhenItIsLow() {
        assertEquals(InviteRules.Bottom.ADD_TO_POT, InviteRules.bottom(isLoaded = true, hasUsername = true, savedCount = 0, potIsLow = true))
        assertEquals(InviteRules.Bottom.INVITE, InviteRules.bottom(isLoaded = true, hasUsername = true, savedCount = 0, potIsLow = false))
    }

    @Test
    fun readyTextWaitsUntilKnown() {
        assertEquals("…", InviteRules.readyText(isLoaded = false, readyCount = 0))
        assertEquals("3", InviteRules.readyText(isLoaded = false, readyCount = 3))
        assertEquals("0", InviteRules.readyText(isLoaded = true, readyCount = 0))
    }

    @Test
    fun readyLineSaysWhatComesNext() {
        assertEquals(InviteRules.ReadyMore.NOTHING, InviteRules.readyMore(false, false, 0, 5L))
        assertEquals(InviteRules.ReadyMore.OWN_A_USERNAME, InviteRules.readyMore(true, false, 0, null))
        assertEquals(InviteRules.ReadyMore.NOTHING, InviteRules.readyMore(true, true, 0, null))
        assertEquals(InviteRules.ReadyMore.NEXT_ONE, InviteRules.readyMore(true, true, 0, 1_000L))
        assertEquals(InviteRules.ReadyMore.NEXT_ONE, InviteRules.readyMore(true, false, 1, 1_000L))
    }

    @Test
    fun backToPotCountsTenDaaScoresASecond() {
        // mainnet's 30 days: 25,920,000 DAA scores
        assertEquals(1_000L + 30L * 86_400_000L, InviteRules.backToPotAt(1_000L, 25_920_000L))
    }

    @Test
    fun onlyAWaitingOneWithItsLinkCanBeCancelled() {
        assertTrue(InviteRules.canCancel(KaspaGiftState.Waiting(20_000_000L), hasLink = true))
        assertFalse(InviteRules.canCancel(KaspaGiftState.Waiting(20_000_000L), hasLink = false))
        assertFalse(InviteRules.canCancel(KaspaGiftState.Opened(null), hasLink = true))
        assertFalse(InviteRules.canCancel(KaspaGiftState.Empty, hasLink = true))
    }

    @Test
    fun openPageBottom() {
        assertEquals(InviteRules.OpenBottom.OPEN, InviteRules.openBottom(KaspaGiftState.Waiting(1L), isOwn = false, isOurs = false))
        // one's own isn't opened, only closed
        assertEquals(InviteRules.OpenBottom.CLOSE, InviteRules.openBottom(KaspaGiftState.Waiting(1L), isOwn = true, isOurs = false))
        assertEquals(InviteRules.OpenBottom.SAY_HI, InviteRules.openBottom(KaspaGiftState.Opened(1L), isOwn = false, isOurs = true))
        assertEquals(InviteRules.OpenBottom.CLOSE, InviteRules.openBottom(KaspaGiftState.Opened(1L), isOwn = false, isOurs = false))
    }

    @Test
    fun openLooksSlowDownForADeadLink() {
        assertEquals(3L, InviteRules.openWaitSeconds(KaspaGiftState.Unknown, 1L))
        assertEquals(3L, InviteRules.openWaitSeconds(KaspaGiftState.Empty, 9L))
        assertEquals(20L, InviteRules.openWaitSeconds(KaspaGiftState.Empty, 10L))
        assertEquals(60L, InviteRules.openWaitSeconds(KaspaGiftState.Unknown, 100L))
        assertEquals(15L, InviteRules.openWaitSeconds(KaspaGiftState.Waiting(1L), 1L))
    }
}
