package com.kachat.app.ui.screens.explorer

import com.kachat.app.services.explorer.ExplorerIO
import com.kachat.app.services.explorer.ExplorerTransaction
import com.kachat.app.services.explorer.ExplorerTxKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** The Explorer's key-exposure tag (iOS 5d9bb760, audit 2026-12-01 L14 and L15). */
class ExplorerKeyExposureTest {
    private val p2sh = "aa20" + "11".repeat(32) + "87"
    private val me = "kaspa:pmeaddress"
    private val other = "kaspa:qother"
    private var clock = 1_000_000L

    @Before
    fun reset() = KeyExposureMemory.clear()

    private fun tx(id: String, vararg inputs: String) = ExplorerTransaction(
        id = id, kind = ExplorerTxKind.PAYMENT, time = 0, blockHash = "b", confirmations = 1, fee = null, mass = 0,
        inputs = inputs.mapIndexed { i, a -> ExplorerIO(i, a, 1) }, outputs = listOf(ExplorerIO(0, me, 1)),
        payloadHex = "", tokenUnits = null, decoded = null,
    )

    private fun check(loaded: List<ExplorerTransaction>, next: Long?, pages: Map<Long, Pair<List<ExplorerTransaction>, Long?>> = emptyMap()) =
        runBlocking {
            var read = 0
            val result = keyExposureFor(p2sh, me, loaded, next, now = { clock }) { before ->
                read += 1
                pages[before] ?: throw java.io.IOException("no page")
            }
            result to read
        }

    @Test
    fun anUnresolvedInputMeansCouldntCheck() {
        assertEquals(KeyExposure.HIDDEN, check(listOf(tx("a", other)), null).first)
        KeyExposureMemory.clear()
        assertEquals(KeyExposure.UNKNOWN, check(listOf(tx("a", "")), null).first)
        // on an older page too
        assertEquals(KeyExposure.UNKNOWN, check(listOf(tx("a", other)), 5, mapOf(5L to (listOf(tx("b", "")) to null))).first)
        // a spend still counts with an unresolved input beside it
        assertEquals(KeyExposure.EXPOSED_BY_SPEND, check(listOf(tx("a", ""), tx("c", me.uppercase())), null).first)
    }

    @Test
    fun theAnswerIsKeptPerAddress() {
        val pages = mapOf(5L to (listOf(tx("b", other)) to null))
        assertEquals(KeyExposure.HIDDEN to 1, check(listOf(tx("a", other)), 5, pages))
        // back within 10 minutes: no walk
        clock += 60_000
        assertEquals(KeyExposure.HIDDEN to 0, check(listOf(tx("a", other)), 5, pages))
        // the newest page is still checked
        assertEquals(KeyExposure.EXPOSED_BY_SPEND to 0, check(listOf(tx("n", me)), 5, pages))
        // a spend is for good
        clock += 3_600_000
        assertEquals(KeyExposure.EXPOSED_BY_SPEND to 0, check(listOf(tx("a", other)), 5, pages))
    }

    @Test
    fun neverSpentIsKeptTenMinutesAndCouldntCheckIsNotKept() {
        val pages = mapOf(5L to (listOf(tx("b", other)) to null))
        assertEquals(KeyExposure.HIDDEN to 1, check(listOf(tx("a", other)), 5, pages))
        clock += KeyExposureMemory.HIDDEN_KEPT_FOR_MS
        assertEquals(KeyExposure.HIDDEN to 1, check(listOf(tx("a", other)), 5, pages))
        KeyExposureMemory.clear()
        // a failed page: Couldn't Check, and the next visit walks again
        assertEquals(KeyExposure.UNKNOWN to 1, check(listOf(tx("a", other)), 7))
        assertEquals(KeyExposure.UNKNOWN to 1, check(listOf(tx("a", other)), 7))
    }
}
