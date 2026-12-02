package com.kachat.app.services

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The indexer probe falls back from `/metrics` (iOS 46bde0ad `probeIndexer`, audit 2026-12-01-3 U1). */
class IndexerProbeTest {

    private fun json(code: Int = 200): retrofit2.Response<okhttp3.ResponseBody> =
        if (code in 200..299) {
            retrofit2.Response.success("{}".toResponseBody("application/json".toMediaType()), okhttp3.Headers.headersOf("Content-Type", "application/json"))
        } else {
            retrofit2.Response.error(code, "{}".toResponseBody("application/json".toMediaType()))
        }

    private fun html(): retrofit2.Response<okhttp3.ResponseBody> =
        retrofit2.Response.success("<html></html>".toResponseBody("text/html".toMediaType()), okhttp3.Headers.headersOf("Content-Type", "text/html"))

    @Test
    fun `metrics answering is enough`() = runBlocking {
        val asked = mutableListOf<Pair<String, String?>>()
        assertTrue(probeIndexer { path, step -> asked += path to step; json() })
        assertEquals(listOf("metrics" to "1"), asked)
    }

    @Test
    fun `a 502 on metrics falls back to stats, marked as a step`() = runBlocking {
        val asked = mutableListOf<Pair<String, String?>>()
        val ok = probeIndexer { path, step ->
            asked += path to step
            if (path == "metrics") json(502) else json()
        }
        assertTrue(ok)
        assertEquals(listOf("metrics" to "1", "stats" to "1"), asked)
    }

    @Test
    fun `the last path is unmarked, so its failure counts`() = runBlocking {
        val asked = mutableListOf<Pair<String, String?>>()
        val ok = probeIndexer { path, step ->
            asked += path to step
            if (path == "broadcast-channels") json() else json(502)
        }
        assertTrue(ok)
        assertEquals(listOf("metrics" to "1", "stats" to "1", "broadcast-channels" to null), asked)
        assertFalse(probeIndexer { _, _ -> json(503) })
    }

    @Test
    fun `no answer at all stops at once`() = runBlocking {
        val asked = mutableListOf<String>()
        val ok = probeIndexer { path, _ -> asked += path; throw IOException("refused") }
        assertFalse(ok)
        assertEquals(listOf("metrics"), asked)
    }

    @Test
    fun `an html page standing in is not the indexer`() = runBlocking {
        assertFalse(indexerProbeAnswered(200, "text/html"))
        assertTrue(indexerProbeAnswered(200, "application/json; charset=utf-8"))
        assertTrue(indexerProbeAnswered(204, null))
        assertFalse(indexerProbeAnswered(404, "application/json"))
        assertTrue(probeIndexer { path, _ -> if (path == "metrics") html() else json() })
    }
}
