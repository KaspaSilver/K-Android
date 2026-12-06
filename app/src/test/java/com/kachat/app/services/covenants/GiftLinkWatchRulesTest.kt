package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gift and invite opened notices (iOS d866f750, b4ca4a7b `GiftLinkWatch`, NotificationService `describeGiftOpened`). */
class GiftLinkWatchRulesTest {
    @Test
    fun waitingNamesEachLinkByKindLowercased() {
        val waiting = GiftLinkWatchRules.waiting(gifts = listOf("kaspa:pGift"), invites = listOf("kaspa:pinvite"))
        assertEquals(mapOf("kaspa:pgift" to "gift", "kaspa:pinvite" to "invite"), waiting)
    }

    @Test
    fun newestFirstTakesGiftsAndInvitesInTurnEachOnce() {
        // each list newest first (iOS b4ca4a7b `waitingNewestFirst`, audit 2026-12-05-2 L10)
        val out = GiftLinkWatchRules.newestFirst(gifts = listOf("g1", "g2", "g3", "both"), invites = listOf("i1", "both"))
        assertEquals(listOf("g1", "i1", "g2", "both", "g3"), out)
        assertEquals(emptyList<String>(), GiftLinkWatchRules.newestFirst(emptyList(), emptyList()))
    }

    @Test
    fun pushedPastOneHundredKeepsTheNewest() {
        // newest first, so the first 100 are the newest, not the first by address
        val gifts = (0 until 150).map { "kaspa:p%03d".format(149 - it) }
        val pushed = GiftLinkWatchRules.newestFirst(gifts, emptyList()).take(GiftLinkWatchRules.MAX_PUSHED)
        assertEquals(100, pushed.size)
        assertEquals("kaspa:p149", pushed.first())
        assertFalse("kaspa:p000" in pushed)
    }

    @Test
    fun unitIsTkasOnTestnet() {
        // audit 2026-12-05-2 L13
        assertEquals("TKAS", GiftLinkWatchRules.unit("kaspatest:qabc"))
        assertEquals("KAS", GiftLinkWatchRules.unit("kaspa:qabc"))
        assertEquals("KAS", GiftLinkWatchRules.unit(null))
    }

    @Test
    fun aPushPaidToTheInvitePotIsNoOpening() {
        // audit 2026-12-05-2 M1: cancelled or gone back
        val paid = listOf("kaspa:ppot" to 900L)
        assertTrue(GiftLinkWatchRules.paidInvitePot(paid, "kaspa:PPOT"))
        assertFalse(GiftLinkWatchRules.paidInvitePot(listOf("kaspa:qalice" to 900L), "kaspa:ppot"))
        assertFalse(GiftLinkWatchRules.paidInvitePot(paid, null))
    }

    @Test
    fun knownKeepsLinksThatAreOverUntilThreeHundred() {
        // over: still known, the push comes after
        val known = GiftLinkWatchRules.known(mapOf("a" to "gift"), mapOf("b" to "invite"))
        assertEquals(mapOf("a" to "gift", "b" to "invite"), known)
        // past 300, the ones no longer waiting go first; the waiting ones all stay
        val before = (0 until 300).associate { "old$it" to "gift" }
        val now = (0 until 5).associate { "new$it" to "invite" }
        val capped = GiftLinkWatchRules.known(before, now)
        assertEquals(300, capped.size)
        assertTrue(now.keys.all { it in capped })
        assertFalse("old0" in capped)
    }

    @Test
    fun openerIsTheLargestOutputNotBackToTheLink() {
        val link = "kaspa:plink"
        val outputs = listOf<Pair<String?, Long>>("kaspa:PLINK" to 900L, "kaspa:qalice" to 500L, "kaspa:qfee" to 1L)
        assertEquals("kaspa:qalice", GiftLinkWatchRules.opener(outputs, link))
        assertNull(GiftLinkWatchRules.opener(listOf<Pair<String?, Long>>(link to 5L), link))
    }

    @Test
    fun outputsReadAmountsAsTextOrNumbers() {
        val json = """[{"address":"kaspa:QAlice","amount":"500000000"},{"address":"kaspa:qbob","amount":7},{"amount":"1"}]"""
        assertEquals(listOf("kaspa:qalice" to 500_000_000L, "kaspa:qbob" to 7L), GiftLinkWatchRules.outputs(json))
        assertEquals(emptyList<Pair<String, Long>>(), GiftLinkWatchRules.outputs("not json"))
        assertEquals(emptyList<Pair<String, Long>>(), GiftLinkWatchRules.outputs(null))
    }

    @Test
    fun kasTextDropsTrailingZeros() {
        assertEquals("5", GiftLinkWatchRules.kasText("500000000"))
        assertEquals("0.2", GiftLinkWatchRules.kasText("20000000"))
        assertNull(GiftLinkWatchRules.kasText("0"))
        assertNull(GiftLinkWatchRules.kasText(null))
    }

    @Test
    fun bellRowIsOnePerOpeningAndBannersOnlyNews() {
        assertEquals("gift-opened-abcd", GiftLinkWatchRules.bellId("gift", "ABCD"))
        assertTrue(GiftLinkWatchRules.isNews(0L, 10_000_000L))
        assertTrue(GiftLinkWatchRules.isNews(10_000_000L - 180_000L, 10_000_000L))
        assertFalse(GiftLinkWatchRules.isNews(10_000_000L - 180_001L, 10_000_000L))
    }
}
