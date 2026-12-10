package com.kachat.app.ui.screens.explorer

import com.kachat.app.services.KNotification
import com.kachat.app.services.KaPostsService
import com.kachat.app.services.explorer.ExplorerIO
import com.kachat.app.services.explorer.ExplorerTransaction
import com.kachat.app.services.explorer.ExplorerTxKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** iOS a8f412e1 (a contract with no signature check stays Quantum Resistant when spent) and 5372bdbf (one bell row per action). */
class ExplorerKeylessAndOneRow1209Test {
    private val p2sh = "aa20" + "11".repeat(32) + "87"
    private val me = "kaspa:pmeaddress"
    private var clock = 1_000_000L

    // a contract that only checks a hash: OP_DATA_32 <32 bytes, all 0xac so they'd read as OpCheckSig if not stepped over> OP_EQUAL
    private val keylessRedeem = "20" + "ac".repeat(32) + "87"
    // a contract with a key: OP_DATA_32 <key> OP_CHECKSIG
    private val keyedRedeem = "20" + "11".repeat(32) + "ac"
    private fun spendScript(redeem: String, withSignature: Boolean): String {
        val sig = if (withSignature) "41" + "22".repeat(65) else ""
        return sig + "%02x".format(redeem.length / 2) + redeem
    }

    @Before
    fun reset() = KeyExposureMemory.clear()

    private fun spendTx(id: String, signatureScript: String?) = ExplorerTransaction(
        id = id, kind = ExplorerTxKind.PAYMENT, time = 0, blockHash = "b", confirmations = 1, fee = null, mass = 0,
        inputs = listOf(ExplorerIO(0, me, 1, signatureScript)), outputs = listOf(ExplorerIO(0, "kaspa:qother", 1)),
        payloadHex = "", tokenUnits = null, decoded = null,
    )

    private fun check(loaded: List<ExplorerTransaction>) = runBlocking {
        keyExposureFor(p2sh, me, loaded, null, now = { clock }) { throw java.io.IOException("no page") }
    }

    @Test
    fun readsWhetherTheContractChecksASignature() {
        assertEquals(false, KeyExposureScript.revealsKey(spendScript(keylessRedeem, withSignature = false)))
        assertEquals(true, KeyExposureScript.revealsKey(spendScript(keyedRedeem, withSignature = true)))
        // OP_0 and small numbers before the redeem script are stepped over
        assertEquals(false, KeyExposureScript.revealsKey("0051" + spendScript(keylessRedeem, withSignature = false)))
        // OP_PUSHDATA1
        assertEquals(true, KeyExposureScript.revealsKey("4c" + "%02x".format(keyedRedeem.length / 2) + keyedRedeem))
        // unreadable: not hex, a push past the end, an opcode outside a push, nothing pushed
        assertNull(KeyExposureScript.revealsKey("zz"))
        assertNull(KeyExposureScript.revealsKey("05aabb"))
        assertNull(KeyExposureScript.revealsKey("ac"))
        assertNull(KeyExposureScript.revealsKey(""))
    }

    @Test
    fun aKeylessSpendStaysQuantumResistantForGood() {
        assertEquals(KeyExposure.KEYLESS, check(listOf(spendTx("a", spendScript(keylessRedeem, withSignature = false)))))
        // kept for good, like a spend
        clock += 3_600_000
        assertEquals(KeyExposure.KEYLESS, check(emptyList()))
    }

    @Test
    fun aKeyedOrUnreadSpendExposesTheKey() {
        assertEquals(KeyExposure.EXPOSED_BY_SPEND, check(listOf(spendTx("a", spendScript(keyedRedeem, withSignature = true)))))
        KeyExposureMemory.clear()
        assertEquals(KeyExposure.EXPOSED_BY_SPEND, check(listOf(spendTx("a", null))))
        KeyExposureMemory.clear()
        assertEquals(KeyExposure.EXPOSED_BY_SPEND, check(listOf(spendTx("a", "zz"))))
    }

    private fun row(id: String, type: String?, at: Long = 1) = KNotification(id, "pk", null, at, type, null, null)

    @Test
    fun oneRowPerActionKeepsTheReply() {
        val rows = listOf(row("x", "mention", 1), row("y", "vote", 2), row("x", "reply", 3), row("z", "mention", 4))
        assertEquals(listOf("y" to "vote", "x" to "reply", "z" to "mention"), KaPostsService.oneRowPerAction(rows).map { it.id to it.contentType })
        // the reply first: the mention after it is dropped
        val replyFirst = listOf(row("x", "reply"), row("x", "mention"))
        assertEquals(listOf("reply"), KaPostsService.oneRowPerAction(replyFirst).map { it.contentType })
        // two non-mentions with one id: the first stays
        assertEquals(listOf("reply"), KaPostsService.oneRowPerAction(listOf(row("x", "reply"), row("x", "quote"))).map { it.contentType })
    }
}
