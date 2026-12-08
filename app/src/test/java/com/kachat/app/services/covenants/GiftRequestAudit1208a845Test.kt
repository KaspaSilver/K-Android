package com.kachat.app.services.covenants

import org.junit.Assert.assertEquals
import org.junit.Test

/** iOS 7d3fc478, audit 2026-12-08-5 L24: one refresh looks up at most 10 askers' facts, the newest first. */
class GiftRequestAudit1208a845Test {
    private fun request(id: String, at: Long, facts: Boolean? = null, answer: GiftRequestManager.Request.Answer = GiftRequestManager.Request.Answer.Waiting) =
        GiftRequestManager.Request(id = id, address = "kaspa:q$id", message = "", mark = "m", at = at, answer = answer, factsChecked = facts)

    @Test
    fun atMostTenNewestFirst() {
        val requests = (1..25).map { request("r$it", at = it * 1_000L) }
        val picked = GiftRequestManager.factsToCheck(requests)
        assertEquals(GiftRequestManager.FACTS_PER_PASS, picked.size)
        assertEquals((25 downTo 16).map { "r$it" }, picked.map { it.id })
    }

    /** A request past its day, unreadable, is let go after a week (iOS 7d3fc478, audit 2026-12-08-4 L6). */
    @Test
    fun letGoAfterAWeek() {
        val day = 86_400_000L
        assertEquals(false, GiftRequestAsker.isPastLetGo(sinceMs = 0L, nowMs = 7 * day))
        assertEquals(true, GiftRequestAsker.isPastLetGo(sinceMs = 0L, nowMs = 7 * day + 1))
        assertEquals(false, GiftRequestAsker.isPastLetGo(sinceMs = 0L, nowMs = 2 * day))
    }

    /** Its row's words, with no app to translate them (a unit test): the English (audit 2026-12-08-5 L19). */
    @Test
    fun couldntTellFallsBackToEnglish() {
        assertEquals("K couldn't tell whether this request went out.", GiftRequestAsker.couldntTell())
    }

    @Test
    fun skipsCheckedAndAnswered() {
        val requests = listOf(
            request("a", 3_000L, facts = true),
            request("b", 2_000L, answer = GiftRequestManager.Request.Answer.Ignored),
            request("c", 1_000L, facts = false),
            request("d", 500L),
        )
        assertEquals(listOf("c", "d"), GiftRequestManager.factsToCheck(requests).map { it.id })
    }
}
