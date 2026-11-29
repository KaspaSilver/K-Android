package com.kachat.app.services

import com.kachat.app.viewmodels.KaPostsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The release audit 2026-11-29 fixes N3 and B1-B3 (battery, network). */
class FixBatAudit1129Test {

    // MARK: N3 - Clear All with Posts off sets no Posts cut-off

    @Test
    fun `clear all with posts on cuts off at the newest loaded row`() {
        assertEquals(300L, KaPostsViewModel.clearAllCutOff(listOf(100L, 300L, 200L), postsOn = true))
    }

    @Test
    fun `clear all with posts off sets no cut-off even with rows still held`() {
        assertNull(KaPostsViewModel.clearAllCutOff(listOf(100L, 300L), postsOn = false))
    }

    @Test
    fun `clear all with no posts rows loaded sets no cut-off`() {
        assertNull(KaPostsViewModel.clearAllCutOff(emptyList(), postsOn = true))
        assertNull(KaPostsViewModel.clearAllCutOff(emptyList(), postsOn = false))
    }

    // MARK: B1 - the translation language list is asked once per URL

    @Test
    fun `a language list known for this url is not asked again`() {
        assertFalse(PostTranslationService.needsSupportedFetch("https://t.example" to "list", "https://t.example"))
    }

    @Test
    fun `the language list is asked with none known, another url, or an unknown answer`() {
        assertTrue(PostTranslationService.needsSupportedFetch<String>(null, "https://t.example"))
        assertTrue(PostTranslationService.needsSupportedFetch("https://old.example" to "list", "https://t.example"))
        assertTrue(PostTranslationService.needsSupportedFetch<String>("https://t.example" to null, "https://t.example"))
    }

    // MARK: B2 - the indexer outage probe: front only, Posts on only

    @Test
    fun `the outage probe runs only with K in front and posts on`() {
        assertEquals(ProbeGate.RUN, KaPostsIndexerHealth.probeGate(foreground = true, postsOn = true))
        assertEquals(ProbeGate.WAIT_POSTS_ON, KaPostsIndexerHealth.probeGate(foreground = true, postsOn = false))
        assertEquals(ProbeGate.WAIT_FOREGROUND, KaPostsIndexerHealth.probeGate(foreground = false, postsOn = true))
        assertEquals(ProbeGate.WAIT_FOREGROUND, KaPostsIndexerHealth.probeGate(foreground = false, postsOn = false))
    }

    @Test
    fun `the outage probe lands on the beat at least a minute out`() {
        val beat = 30_000L
        val now = 1_000_000_123L
        val wait = ForegroundBeat.delayToBeatAtLeast(beat, 1_200L, now, 60_000L)
        assertTrue(wait >= 60_000L)
        assertEquals(1_200L, Math.floorMod(now + wait, beat))
    }

    // MARK: B3 - owed notice checks spread across starts, still send once landed

    private val hour = 3600 * 1000L
    private val window = ChatPaymentSender.OWED_CHECK_WINDOW_MS
    private val spacing = ChatPaymentSender.OWED_RECHECK_SPACING_MS

    @Test
    fun `inside the window every beat looks, whenever the last look was`() {
        assertTrue(ChatPaymentSender.OwedSpendingNotices.keepsChecking(0L, window - 1, firstCheck = false, lastCheckedMs = window - 2))
    }

    @Test
    fun `a start soon after an earlier look does not look again`() {
        val now = 2 * hour
        assertFalse(ChatPaymentSender.OwedSpendingNotices.keepsChecking(0L, now, firstCheck = true, lastCheckedMs = now - 1_000L))
        assertFalse(ChatPaymentSender.OwedSpendingNotices.keepsChecking(0L, now + spacing - 1_001L, firstCheck = true, lastCheckedMs = now - 1_000L))
    }

    @Test
    fun `a start after the spacing looks once more, within the week`() {
        val last = 2 * hour
        assertTrue(ChatPaymentSender.OwedSpendingNotices.keepsChecking(0L, last + spacing, firstCheck = true, lastCheckedMs = last))
        assertFalse(ChatPaymentSender.OwedSpendingNotices.keepsChecking(0L, last + spacing, firstCheck = false, lastCheckedMs = last))
        assertFalse(
            ChatPaymentSender.OwedSpendingNotices.keepsChecking(
                0L, ChatPaymentSender.OWED_NOTICE_LIFETIME_MS, firstCheck = true, lastCheckedMs = null,
            ),
        )
    }

    @Test
    fun `back from the background it looks once however long it waited`() {
        // the catch-up passes no last look: a payment that landed meanwhile still settles (A1)
        assertTrue(ChatPaymentSender.OwedSpendingNotices.keepsChecking(0L, window + hour, firstCheck = true, lastCheckedMs = null))
    }

    private class MemoryStorage : ChatPaymentSender.OwedSpendingNotices.Storage {
        var json: String? = null
        override fun load(): String? = json
        override fun save(json: String?) { this.json = json }
    }

    @Test
    fun `the last look is kept across starts, and an old record reads as never looked`() {
        val storage = MemoryStorage()
        val owed = ChatPaymentSender.OwedSpendingNotice(
            contactAddress = "kaspa:payee", amountSompi = 20_000_000L, memo = "hi", owner = "kaspa:me", atMs = 1_000L,
        )
        ChatPaymentSender.OwedSpendingNotices(storage).put("ABC", owed)
        assertEquals(0L, ChatPaymentSender.OwedSpendingNotices(storage).get("abc")!!.checkedAtMs)
        ChatPaymentSender.OwedSpendingNotices(storage).markChecked("ABC", 5_000L)
        val reloaded = ChatPaymentSender.OwedSpendingNotices(storage).get("abc")!!
        assertEquals(5_000L, reloaded.checkedAtMs)
        assertFalse(reloaded.landed)
        // a record written before the field existed
        storage.json = """{"def":{"contactAddress":"kaspa:payee","amountSompi":5,"memo":"","owner":"kaspa:me","atMs":1}}"""
        assertEquals(0L, ChatPaymentSender.OwedSpendingNotices(storage).get("def")!!.checkedAtMs)
    }
}
