package com.kachat.app.services

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the push registration holds and when it is tried again (iOS 345a03c3, audit 2026-12-03 M14, M15). */
class PushRegistrationLimitsTest {

    // MARK: - M14, the caps

    @Test
    fun `all chats fit, your own address with them`() {
        val watched = PushRegistrationManager.cappedWatchedAddresses("me", listOf("a", "b", "me", "a"))
        assertEquals(listOf("me", "a", "b"), watched)
    }

    @Test
    fun `past the limit the most recent chats stay, and your own address always`() {
        val contacts = (1..400).map { "c$it" } + "me"
        val watched = PushRegistrationManager.cappedWatchedAddresses("me", contacts)
        assertEquals(256, watched.size)
        assertEquals(listOf("me") + (1..255).map { "c$it" }, watched)
    }

    @Test
    fun `newest first, the same time in a fixed order`() {
        val times = mapOf("b" to 5L, "a" to 5L, "c" to 9L)
        val order = PushRegistrationManager.mostRecentFirst(listOf("d", "b", "c", "a"), { times[it] ?: 0L }, { it })
        assertEquals(listOf("c", "a", "b", "d"), order)
    }

    @Test
    fun `aliases of whole chats only`() {
        val byChat = listOf(setOf("a1", "a2"), setOf("b1"), setOf("c1", "c2"), setOf("d1"))
        assertEquals(listOf("a1", "a2", "b1", "c1", "c2", "d1"), PushRegistrationManager.wholeChatAliases(byChat))
        // c's two don't both fit, so it and the quieter ones after it stay out
        assertEquals(listOf("a1", "a2", "b1"), PushRegistrationManager.wholeChatAliases(byChat, max = 4))
        // one alias shared by two chats counts once
        assertEquals(listOf("a", "b"), PushRegistrationManager.wholeChatAliases(listOf(setOf("a"), setOf("a", "b")), max = 2))
    }

    // MARK: - The backoff

    @Test
    fun `a failed registration waits longer each time`() {
        assertEquals(30_000L, PushRegistrationManager.registrationRetryDelayMs(1))
        assertEquals(60_000L, PushRegistrationManager.registrationRetryDelayMs(2))
        assertEquals(960_000L, PushRegistrationManager.registrationRetryDelayMs(6))
        assertEquals(960_000L, PushRegistrationManager.registrationRetryDelayMs(50))
    }

    @Test
    fun `held back until then, and not by a clock set back`() {
        assertTrue(PushRegistrationManager.registrationHeldBack(retryAfterMs = 1_030_000L, nowMs = 1_000_000L))
        assertFalse(PushRegistrationManager.registrationHeldBack(retryAfterMs = 1_030_000L, nowMs = 1_030_000L))
        assertFalse(PushRegistrationManager.registrationHeldBack(retryAfterMs = 0L, nowMs = 1_000_000L))
        assertFalse(PushRegistrationManager.registrationHeldBack(retryAfterMs = 9_000_000_000L, nowMs = 1_000_000L))
    }

    // MARK: - M15, the Received KAS addresses

    private val everyday = (0 until 150).map { "kaspa:q%03d".format(it) }
    private val quantum = (0 until 100).map { "kaspa:p%03d".format(it) }
    private val cold = (0 until 100).map { "kaspa:qcold%03d".format(it) }
    private val multisig = (0 until 200).map { "kaspa:pms%03d".format(it) }

    @Test
    fun `everything that fits is watched`() {
        val all = (everyday + cold.take(50)).toSet()
        assertEquals(all, AddressActivityNotifier.pickPushWatched(all, everyday, emptyMap()))
    }

    @Test
    fun `what holds Kaspa first, then each kind's newest in turn`() {
        val all = (everyday + quantum + cold + multisig).toSet()
        val balances = mapOf(everyday[0] to 5L, cold[99] to 1L, multisig[199] to 3L, quantum[0] to 0L)
        val picked = AddressActivityNotifier.pickPushWatched(all, everyday + quantum, balances, multisig.toSet())
        assertEquals(200, picked.size)
        assertTrue(picked.containsAll(listOf(everyday[0], cold[99], multisig[199])))
        // the newest of the wallet's own, not the oldest
        assertTrue(everyday.last() in picked)
        assertTrue(quantum.last() in picked)
        assertFalse(everyday[1] in picked)
        assertFalse(quantum[0] in picked)
        // none crowds the others out
        assertTrue(picked.count { it in everyday } >= 49)
        assertTrue(picked.count { it in cold } >= 49)
    }

    @Test
    fun `an address whose notifications are off is never put back`() {
        val all = (everyday + cold + multisig).toSet() - everyday.last()
        val picked = AddressActivityNotifier.pickPushWatched(all, everyday, mapOf(everyday.last() to 9L), multisig.toSet())
        assertFalse(everyday.last() in picked)
        assertTrue(all.containsAll(picked))
    }

    /** Audit 2026-12-07 L19: only a registration that failed for want of a connection is sent again
     *  when the network comes back; one the service refused waits out its backoff. */
    @Test
    fun `a refused registration is not resent at every network change`() {
        fun http(code: Int) = retrofit2.HttpException(
            retrofit2.Response.error<Any>(code, "".toResponseBody(null)),
        )
        assertTrue(PushRegistrationManager.failedForWantOfNetwork(java.net.UnknownHostException("push.example")))
        assertTrue(PushRegistrationManager.failedForWantOfNetwork(java.net.SocketTimeoutException()))
        assertTrue(PushRegistrationManager.failedForWantOfNetwork(IllegalStateException("wrapped", java.io.IOException("reset"))))
        assertFalse(PushRegistrationManager.failedForWantOfNetwork(http(400)))
        assertFalse(PushRegistrationManager.failedForWantOfNetwork(http(429)))
        assertFalse(PushRegistrationManager.failedForWantOfNetwork(http(503)))
        assertFalse(PushRegistrationManager.failedForWantOfNetwork(IllegalStateException("bad key")))
    }

    /** People whose chat was deleted are heard from, in what room is left (iOS e0b9b90f, audit 2027-01-02 H1). */
    @Test
    fun `deleted people's aliases come after every chat's`() {
        val byChat = listOf(setOf("b1"), setOf("a1"))
        assertEquals(listOf("b1", "a1", "d1", "d2"), PushRegistrationManager.wholeChatAliases(byChat, deleted = listOf("d2", "a1", "d1", "d2")))
        assertEquals(listOf("b1", "a1", "d1"), PushRegistrationManager.wholeChatAliases(byChat, max = 3, deleted = listOf("d2", "d1")))
        // a chat's own didn't all fit: none of theirs
        assertEquals(listOf("b1"), PushRegistrationManager.wholeChatAliases(listOf(setOf("b1"), setOf("c1", "c2")), max = 2, deleted = listOf("d1")))
    }

    @Test
    fun `people kept quiet are listed in lowercase, once, the first thousand`() {
        assertEquals(listOf("kaspa:a", "kaspa:b"), com.kachat.app.repository.quietSenders(listOf("kaspa:b", " KASPA:A", "kaspa:a", "")))
        assertEquals(1_000, com.kachat.app.repository.quietSenders((1..1_200).map { "kaspa:$it" }).size)
    }
}
