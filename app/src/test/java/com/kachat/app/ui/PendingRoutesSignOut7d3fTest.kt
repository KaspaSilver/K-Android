package com.kachat.app.ui

import com.kachat.app.services.arcade.ArcadeChallenge
import com.kachat.app.services.arcade.ArcadeLinkRouter
import com.kachat.app.services.explorer.ExplorerDeepLink
import com.kachat.app.services.explorer.ExplorerRoute
import com.kachat.app.ui.screens.MessageRequestsDeepLink
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** iOS 7d3fc478, audit 2026-12-08-3 L27: Log Out drops the Explorer page, Message Requests' open and an arcade challenge. */
class PendingRoutesSignOut7d3fTest {

    @Test
    fun `sign out clears the explorer page, message requests and the arcade challenge`() {
        ExplorerDeepLink.open(ExplorerRoute.Transaction("a".repeat(64)))
        MessageRequestsDeepLink.request()
        ArcadeLinkRouter.challenge.value = ArcadeChallenge.parse("kachatarcade://2048?score=5")
        assertNotNull(ArcadeLinkRouter.challenge.value)

        PendingRoutes.clearForSignOut()

        assertNull(ExplorerDeepLink.pending.value)
        assertFalse(MessageRequestsDeepLink.pending.value)
        assertNull(ArcadeLinkRouter.challenge.value)
    }

    @Test
    fun `explorer clear on its own drops the waiting page`() {
        ExplorerDeepLink.open(ExplorerRoute.Transaction("b".repeat(64)))
        ExplorerDeepLink.clearForSignOut()
        assertNull(ExplorerDeepLink.take())
    }
}
