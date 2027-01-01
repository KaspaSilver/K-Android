package com.kachat.app

import com.kachat.app.repository.sameGroupAdmin
import com.kachat.app.services.ChatOnly
import com.kachat.app.services.SubmitConfirmation
import com.kachat.app.services.isWalletBindingConflict
import com.kachat.app.services.pushErrorText
import com.kachat.app.util.SecureStores
import com.kachat.app.util.orNullUnlessCancelled
import com.kachat.app.viewmodels.KaPostsActionHolds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

/** What the audit of the whole app before 5.7 found (2027-01-01). */
class AppAudit57Test {

    @Test
    fun `a chat's Kaspa row counts only what the account can send`() {
        assertEquals(12L, ChatOnly.sendable(5L, 7L, chatOnly = false))
        assertEquals(5L, ChatOnly.sendable(5L, 7L, chatOnly = true))
        // nothing else to wait for on a chat-only account
        assertEquals(5L, ChatOnly.sendable(5L, null, chatOnly = true))
        assertNull(ChatOnly.sendable(5L, null, chatOnly = false))
        assertNull(ChatOnly.sendable(null, 7L, chatOnly = true))
    }

    @Test
    fun `an archive's group is the one held only with the same admin`() {
        assertTrue(sameGroupAdmin("ab12", "AB12"))
        assertFalse(sameGroupAdmin("ab12", "cd34"))
        assertFalse(sameGroupAdmin("ab12", null))
    }

    @Test
    fun `Start Over clears every encrypted store`() {
        for (name in listOf(
            "kachat_secure_prefs", "kachat_group_secure_prefs", "nextcloud_secure_prefs", "kachat_names_secure_prefs",
            "kachat_giftask_secure", "multisig_secure_prefs", "cold_storage_secure_prefs", "portfolio_manager_secure_prefs",
            "kachat_pq_chat_keys",
        )) assertTrue(name, name in SecureStores.ALL_STORES)
    }

    @Test
    fun `only a store from before the key of now is set aside`() {
        val key = 1_000_000_000L
        assertTrue(SecureStores.isOlderThanKey(key - 3_600_000L, key))
        assertFalse(SecureStores.isOlderThanKey(key - 1_000L, key))
        assertFalse(SecureStores.isOlderThanKey(key + 1_000L, key))
        assertFalse(SecureStores.isOlderThanKey(key - 3_600_000L, null))
        assertFalse(SecureStores.isOlderThanKey(0L, key))
    }

    @Test
    fun `a push service's answer can be read twice`() {
        val error = HttpException(
            Response.error<Unit>(401, """{"error":"Token is bound to another wallet"}""".toResponseBody("application/json".toMediaType()))
        )
        val first = pushErrorText(error)
        assertEquals(first, pushErrorText(error))
        assertTrue(isWalletBindingConflict(401, pushErrorText(error)))
        assertFalse(isWalletBindingConflict(403, first))
        assertFalse(isWalletBindingConflict(401, "bad signature"))
        assertFalse(isWalletBindingConflict(401, null))
    }

    @Test
    fun `a later try whose answer was lost is not a refusal`() = runBlocking {
        val orphan = IllegalStateException("transaction ab12 is an orphan where orphan is disallowed")
        val lost = java.io.IOException("stream closed")
        for (escalate in listOf(true, false)) {
            var tries = 0
            try {
                SubmitConfirmation.submitWaitingForParent(false, delayMs = 0, escalateOrphan = escalate) {
                    tries++
                    throw if (tries == 2) lost else orphan
                }
                fail("nothing went through")
            } catch (e: Exception) {
                assertSame(lost, e)
            }
            assertEquals(if (escalate) 3 else 2, tries)
        }
    }

    @Test
    fun `a timeout inside is no answer, a cancelled caller stays cancelled`() = runBlocking {
        assertNull(orNullUnlessCancelled { withTimeout(1) { awaitCancellation() } })
        assertNull(orNullUnlessCancelled<Int> { throw IllegalStateException() })
        assertEquals(3, orNullUnlessCancelled { 3 })
        val started = CompletableDeferred<Unit>()
        var wentOn = false
        val job = async {
            orNullUnlessCancelled<Int> { started.complete(Unit); awaitCancellation() }
            wentOn = true
        }
        started.await()
        job.cancel()
        job.join()
        assertFalse(wentOn)
    }

    @Test
    fun `one poll vote at a time`() {
        KaPostsActionHolds.beginPollVote("aa")
        assertTrue(KaPostsActionHolds.isPollVoting("aa"))
        assertFalse(KaPostsActionHolds.isPollVoting("bb"))
        assertFalse(KaPostsActionHolds.isVoting("aa"))
        KaPostsActionHolds.endPollVote("aa")
        assertFalse(KaPostsActionHolds.isPollVoting("aa"))
    }

    @Test
    fun `a node that never answers is a failure, not a cancellation`() = runBlocking {
        try {
            com.kachat.app.util.timeoutAsFailure { withTimeout(1) { awaitCancellation() } }
            fail("nothing answered")
        } catch (e: java.io.IOException) {
            assertTrue(SubmitConfirmation.isLostAnswer(e))
        }
        assertEquals(3, com.kachat.app.util.timeoutAsFailure { 3 })
    }

    @Test
    fun `languages go to the translation server by their present codes`() {
        val code = { tag: String -> com.kachat.app.services.serverLanguage(tag) }
        assertEquals("id", code("in"))
        assertEquals("id", code("in-ID"))
        assertEquals("he", code("iw"))
        assertEquals("he", code("he"))
        assertEquals("zh", code("zh-Hans"))
        assertNull(code(""))
    }

    @Test
    fun `the day picked is the day kept, either side of UTC`() {
        val utc = java.util.TimeZone.getTimeZone("UTC")
        fun at(zone: java.util.TimeZone, day: Int, hour: Int) = java.util.Calendar.getInstance(zone).apply {
            clear(); set(2026, java.util.Calendar.SEPTEMBER, day, hour, 30)
        }.timeInMillis
        for (id in listOf("America/New_York", "Europe/Berlin", "Asia/Tokyo", "UTC")) {
            val zone = java.util.TimeZone.getTimeZone(id)
            for (hour in listOf(1, 12, 23)) {
                val picked = java.util.Calendar.getInstance(utc).apply { clear(); set(2026, java.util.Calendar.SEPTEMBER, 3) }.timeInMillis
                assertEquals(id, at(zone, 3, hour), com.kachat.app.ui.screens.portfolio.onPickedDay(at(zone, 10, hour), picked, zone))
                // the picker opens on the day it is there
                val opened = com.kachat.app.ui.screens.covenants.CovenantTime.utcDay(at(zone, 3, hour), zone)
                assertEquals(id, picked, opened)
            }
        }
    }

    @Test
    fun `a new message is followed only from the end of the one before it`() {
        fun follows(pastEnd: Int?, since: Long = 60_000) =
            com.kachat.app.ui.components.NewestMessage.followsArrival(pastEnd, near = 120, sinceLastFollowMs = since)
        assertTrue(follows(0))
        assertTrue(follows(-400)) // a short chat ends above the composer
        assertTrue(follows(120))
        assertFalse(follows(121)) // the top of a long one is being read
        assertFalse(follows(null)) // off the screen
        // several at once: still on the way down to the one before
        assertTrue(follows(null, since = 300))
        assertFalse(follows(null, since = 800))
    }
}
