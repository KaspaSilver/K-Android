package com.kachat.app.services.invites

import com.kachat.app.services.covenants.GiftLinkWatchRules
import com.kachat.app.util.PresentationSends
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 7d3fc478 leftovers: audits 2026-12-08 L22, 2026-12-08-2 M10, 2026-12-08-5 M4, and the opener chat's tries. */
class Audit7d3fSwpTest {
    @Test
    fun onlyAGoneAfterTheSubmitKeepsTheOpenedHereMark() {
        // gone after its spend reached the node: maybe this phone's own send, so the mark stays for settleMark
        assertTrue(InviteManager.keepsMarkAfterFailure(InviteManager.Failure.GONE, submitted = true))
        // gone before anything was sent: someone else's, and another invite may be opened (-2 M10)
        assertFalse(InviteManager.keepsMarkAfterFailure(InviteManager.Failure.GONE, submitted = false))
        // any other refusal: it didn't go
        assertFalse(InviteManager.keepsMarkAfterFailure(InviteManager.Failure.SLOW, submitted = true))
        assertFalse(InviteManager.keepsMarkAfterFailure(InviteManager.Failure.OPENED_ONE, submitted = false))
    }

    @Test
    fun aSendKnowsWhetherItsScreenIsStillUp() {
        val sends = PresentationSends<String>()
        sends.open("gift")
        assertTrue(sends.isOpen("gift"))
        sends.start("gift")
        sends.close("gift")
        // the screen went mid-send: the chat says what happened (-5 M4)
        assertFalse(sends.isOpen("gift"))
        var heard: String? = null
        sends.whenFinished("gift") { heard = it.getOrNull() }
        sends.finish("gift", Result.success("tx"))
        assertEquals("tx", heard)
    }

    @Test
    fun theOpenersChatIsLookedForThirtyTimes() {
        assertEquals(30, GiftLinkWatchRules.OPENER_CHAT_TRIES)
    }
}
