package com.kachat.app.services

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** K's own 1:1 and group banners carry their account, and one built after a switch isn't shown (iOS 7612c310 `k_account`,
 *  audit 2026-12-08-6 L28). */
class NotificationAccount7612Test {
    private val alice = "kaspa:qqalice"
    private val bob = "kaspa:qqbob"

    @Test
    fun `the same account signed in shows it, whatever the case`() {
        assertTrue(NotificationHelper.bannerStillFor(alice, alice.uppercase(), loggedOut = false))
    }

    @Test
    fun `another account or none signed in never shows it`() {
        assertFalse(NotificationHelper.bannerStillFor(alice, bob, loggedOut = false))
        assertFalse(NotificationHelper.bannerStillFor(alice, null, loggedOut = false))
        assertFalse(NotificationHelper.bannerStillFor(alice, alice, loggedOut = true))
    }

    @Test
    fun `a banner with no stamp is taken as it was`() {
        assertTrue(NotificationHelper.bannerStillFor(null, bob, loggedOut = false))
    }

    @Test
    fun `the stamp is the push extension's key`() {
        assertTrue(NotificationHelper.EXTRA_ACCOUNT == "k_account")
    }
}
