package com.kachat.app.services

import kotlinx.coroutines.runBlocking
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

/** iOS 9eb1c52b: a history page waits as long as the server's Retry-After says, 90 s at most. */
class HistoryPagesTest {
    private var now = 1_800_000_000_000L
    private val slept = ArrayList<Long>()
    private val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(KaspaRestApi::class.java)) { _, _, _ -> null } as KaspaRestApi

    private fun http(code: Int, retryAfter: String? = null): Exception {
        val raw = okhttp3.Response.Builder().request(Request.Builder().url("https://example.test/").build())
            .protocol(Protocol.HTTP_1_1).code(code).message("no")
        if (retryAfter != null) raw.header("Retry-After", retryAfter)
        return retrofit2.HttpException(retrofit2.Response.error<Any>("".toResponseBody(null), raw.build()))
    }

    /** Each of [tries]: what one try throws, null for an answer. */
    private fun page(host: String, vararg tries: Exception?, waits: Boolean = true): Pair<String?, Int> {
        var attempts = 0
        slept.clear()
        val got = runBlocking {
            HistoryPages.page(host, waits, { NetworkService.HistoryPageApi(api, null) }, { now }, { slept += it; now += it }) {
                val failure = tries.getOrNull(attempts++)
                if (failure != null) throw failure
                "page"
            }
        }
        return got to attempts
    }

    @Test
    fun `it waits until the server's allowance is back`() {
        assertEquals("page" to 2, page("wait", http(429, "40")))
        assertEquals(1, slept.size)
        assertTrue("${slept[0]}", slept[0] in 40_200L..41_500L)
    }

    @Test
    fun `the next page of the same server waits too, another network's doesn't`() {
        // told to wait longer than one page would: it stops rather than ask in vain
        assertEquals(null to 1, page("busy", http(429, "120")))
        assertTrue(slept.isEmpty())
        now += 60_000L
        assertEquals("page" to 1, page("busy"))
        assertTrue("${slept[0]}", slept[0] in 60_200L..61_500L)
        assertEquals("page" to 1, page("busy on another network"))
        assertTrue(slept.isEmpty())
    }

    @Test
    fun `a caller with another way to know isn't held up`() {
        assertEquals(null to 1, page("short", http(429, "20"), waits = false))
        assertTrue(slept.isEmpty())
        assertEquals("page" to 2, page("shorter", http(429, "3"), waits = false))
    }

    @Test
    fun `anything else is tried again on the growing pause`() {
        val lost = java.io.IOException("lost")
        assertEquals("page" to 4, page("plain", lost, http(503), http(429)))
        assertEquals(listOf(600L, 2_000L, 5_000L), slept)
        assertEquals(null to 4, page("dead", lost, lost, lost, lost))
        // a 4xx other than 429 isn't asked again
        assertEquals(null to 1, page("gone", http(404)))
    }

    @Test
    fun `only a real number of seconds counts, ten minutes at most`() {
        assertEquals(1_500L, HistoryPages.retryAfterMs(" 1.5 "))
        assertEquals(600_000L, HistoryPages.retryAfterMs("99999"))
        for (odd in listOf(null, "", "0", "-3", "NaN", "Infinity", "Mon, 28 Dec 2026 18:00:00 GMT")) assertNull(HistoryPages.retryAfterMs(odd))
    }
}
