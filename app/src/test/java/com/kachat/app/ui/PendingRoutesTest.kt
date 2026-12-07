package com.kachat.app.ui

import com.kachat.app.ui.screens.KachatDeepLink
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** audit 2026-12-07 L33: Log Out drops the .kachat routes left waiting too. */
class PendingRoutesTest {

    @Test
    fun `sign out clears the kachat name, tab and marketplace routes`() {
        KachatDeepLink.pendingName.value = "alice"
        KachatDeepLink.pendingTab.value = true
        KachatDeepLink.pendingMarketplace.value = true

        PendingRoutes.clearForSignOut()

        assertNull(KachatDeepLink.pendingName.value)
        assertFalse(KachatDeepLink.pendingTab.value)
        assertFalse(KachatDeepLink.pendingMarketplace.value)
    }
}
