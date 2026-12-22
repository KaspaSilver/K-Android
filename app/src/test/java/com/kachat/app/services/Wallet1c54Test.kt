package com.kachat.app.services

import com.kachat.app.models.SwapTransaction
import com.kachat.app.services.tokens.UnknownOutcomeOutpoints
import com.kachat.app.ui.screens.DeleteAccountBalance
import com.kachat.app.util.KasPriceAge
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaNetwork
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The wallet side of iPhone 1c54aa68: Delete Account's total, Cold Storage and multisig fees and coins, ChangeNOW on
 *  mainnet only, unknown-outcome marks per account, the used-address cap, saved lists kept and the price's age. */
class Wallet1c54Test {

    // Delete Account's Total Balance

    @Test
    fun `the total reads the chatting address and the derived ones once each, on the active network only`() {
        val addresses = DeleteAccountBalance.addresses(
            "Kaspa:QQone",
            listOf("kaspa:qqtwo", "KASPA:QQTWO", "kaspatest:qqthree", "kaspa:qqone"),
        ) { !it.startsWith("kaspatest:") }
        assertEquals(listOf("kaspa:qqone", "kaspa:qqtwo"), addresses)
    }

    @Test
    fun `the total is read 500 addresses at a time`() = runBlocking {
        val asked = ArrayList<Int>()
        val total = DeleteAccountBalance.total((1..1200).map { "kaspa:q$it" }) { chunk ->
            asked += chunk.size
            DeleteAccountBalance.ChunkRead(listOf(1L), fromRest = false)
        }
        assertEquals(listOf(500, 500, 200), asked)
        assertEquals(3L, total)
    }

    @Test
    fun `an empty answer only the REST API gave is no answer, a node's empty answer is 0`() = runBlocking {
        assertNull(DeleteAccountBalance.total(listOf("kaspa:qa")) { DeleteAccountBalance.ChunkRead(emptyList(), fromRest = true) })
        assertEquals(0L, DeleteAccountBalance.total(listOf("kaspa:qa")) { DeleteAccountBalance.ChunkRead(emptyList(), fromRest = false) })
        // a REST answer with Kaspa on it is shown
        assertEquals(5L, DeleteAccountBalance.total(listOf("kaspa:qa")) { DeleteAccountBalance.ChunkRead(listOf(5L), fromRest = true) })
        // nothing to read is no answer, never 0 KAS
        assertNull(DeleteAccountBalance.total(emptyList()) { DeleteAccountBalance.ChunkRead(listOf(5L), fromRest = false) })
    }

    @Test
    fun `the total saturates rather than wrapping on a bad answer`() = runBlocking {
        val total = DeleteAccountBalance.total(listOf("kaspa:qa")) {
            DeleteAccountBalance.ChunkRead(listOf(Long.MAX_VALUE, 10L, -1L), fromRest = false)
        }
        assertEquals(Long.MAX_VALUE, total)
    }

    // Cold Storage and multisig fees

    @Test
    fun `a node's fee rate is taken, floored at the minimum, and a bad one falls back to REST`() {
        assertEquals(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM * 50, ColdStorageSendEngine.nodeFeeRate(5000.0))
        assertEquals(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, ColdStorageSendEngine.nodeFeeRate(1.0))
        assertNull(ColdStorageSendEngine.nodeFeeRate(null))
        assertNull(ColdStorageSendEngine.nodeFeeRate(Double.NaN))
        assertNull(ColdStorageSendEngine.nodeFeeRate(-3.0))
    }

    @Test
    fun `the REST API's fee rate is clamped to ten times the relay floor`() {
        val cap = KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM * 10
        assertEquals(cap, ColdStorageSendEngine.REST_FEE_RATE_CAP_SOMPI_PER_GRAM)
        assertEquals(cap, ColdStorageSendEngine.restFeeRate(5_000.0))
        assertEquals(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM * 3, ColdStorageSendEngine.restFeeRate(300.0))
        assertEquals(KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, ColdStorageSendEngine.restFeeRate(null))
    }

    private fun coin(id: String, coinbase: Boolean, daa: Long = 0L) =
        UtxoEntry("kaspa:qa", Outpoint(id, 0), UtxoData(100L, ScriptPublicKey(""), daa, coinbase))

    @Test
    fun `with no DAA score no mining reward is signed for, with one only mature ones`() {
        val plain = coin("a", coinbase = false)
        val young = coin("b", coinbase = true, daa = 9_500L)
        val old = coin("c", coinbase = true, daa = 1_000L)
        assertEquals(listOf(plain), ColdStorageSendEngine.matureForSigning(listOf(plain, young, old), null))
        assertEquals(listOf(plain, old), ColdStorageSendEngine.matureForSigning(listOf(plain, young, old), 10_000L))
    }

    // ChangeNOW on mainnet only

    private val mainnet = "kaspa:qqu4esq4aw8n06dscadan6mx0y98w09wzpts6curehp4pwz0vdtc2wv0cxzsy"
    private val testnet = KaspaNetwork.reencode(mainnet, "kaspatest")

    @Test
    fun `ChangeNOW gets only mainnet kaspa addresses, and nothing on testnet`() {
        assertTrue(SwapService.changeNowKaspaAddressesAllowed(mainnet, payoutIsKaspa = true, refund = null, isTestnet = false))
        assertTrue(SwapService.changeNowKaspaAddressesAllowed("bc1qwhatever", payoutIsKaspa = false, refund = mainnet, isTestnet = false))
        assertFalse(SwapService.changeNowKaspaAddressesAllowed(testnet, payoutIsKaspa = true, refund = null, isTestnet = false))
        assertFalse(SwapService.changeNowKaspaAddressesAllowed("bc1qwhatever", payoutIsKaspa = false, refund = testnet, isTestnet = false))
        assertFalse(SwapService.changeNowKaspaAddressesAllowed(mainnet, payoutIsKaspa = true, refund = mainnet, isTestnet = true))
    }

    // Unknown-outcome coin marks

    private class FakeStorage : UnknownOutcomeOutpoints.Storage {
        val saved = HashMap<String, Map<String, Long>>()
        override fun read(account: String): Map<String, Long> = saved[account].orEmpty()
        override fun write(account: String, markedAt: Map<String, Long>) {
            saved[account] = markedAt
        }
    }

    @Test
    fun `unknown-outcome marks are saved per account and last a day`() {
        var now = 1_000_000L
        var account: String? = "kaspa:qa"
        val storage = FakeStorage()
        val marks = UnknownOutcomeOutpoints(now = { now })
        marks.install(storage) { account }
        marks.mark(listOf(Outpoint("ABC", 1)))
        assertEquals(setOf("abc:1"), marks.keys())
        assertEquals(mapOf("abc:1" to 1_000_000L), storage.saved["kaspa:qa"])
        // another account has none of them
        account = "kaspa:qb"
        assertTrue(marks.keys().isEmpty())
        // a relaunch, back on the first account, has them again
        account = "kaspa:qa"
        val relaunched = UnknownOutcomeOutpoints(now = { now })
        relaunched.install(storage) { account }
        assertEquals(setOf("abc:1"), relaunched.keys())
        // a day later they're gone
        now += UnknownOutcomeOutpoints.LIFETIME_MS
        assertTrue(relaunched.keys().isEmpty())
    }

    @Test
    fun `a mark for the account that sent it goes there after a switch`() {
        val now = 1_000_000L
        var account: String? = "kaspa:qa"
        val storage = FakeStorage()
        val marks = UnknownOutcomeOutpoints(now = { now })
        marks.install(storage) { account }
        marks.keys()
        // switched mid-submit: the first account's send files its mark under that account only (iOS 953af3a1)
        account = "kaspa:qb"
        marks.mark(listOf(Outpoint("ABC", 1)), owner = "kaspa:QA")
        assertTrue(marks.keys().isEmpty())
        assertEquals(mapOf("abc:1" to 1_000_000L), storage.saved["kaspa:qa"])
        assertNull(storage.saved["kaspa:qb"])
        // the signed-in account's own mark is in memory as before
        marks.mark(listOf(Outpoint("DEF", 0)), owner = "kaspa:qb")
        assertEquals(setOf("def:0"), marks.keys())
    }

    @Test
    fun `only the newest 200 marks are saved`() {
        val expiries = (1..250).associate { "t$it:0" to 10_000L + it }
        val saved = UnknownOutcomeOutpoints.savedMarks(expiries, now = 0L, ttlMs = 10_000L)
        assertEquals(UnknownOutcomeOutpoints.MARK_CAP, saved.size)
        assertTrue("t250:0" in saved && "t50:0" !in saved)
        assertEquals(250L, saved["t250:0"])
    }

    // The used-address cache

    @Test
    fun `the used-address list keeps the newest, each once`() {
        assertEquals(listOf("b", "c", "d"), WalletManager.usedAddressesCapped(listOf("a", "b", "c"), listOf("c", "d"), cap = 3))
        assertEquals(listOf("a", "b"), WalletManager.usedAddressesCapped(listOf("a"), listOf("b", "a")))
    }

    // Saved lists

    @Test
    fun `a swap this build can't read is kept for the next save`() {
        val json = """[{"id":"one","status":"finished"},{"noId":true},7]"""
        val read = SwapTransaction.readList(json)
        assertEquals(listOf("one"), read.items.map { it.id })
        assertEquals(2, read.unreadable.size)
        val saved = com.kachat.app.util.SavedJsonList.keeping(SwapTransaction.listToJson(read.items), read.unreadable)
        assertEquals(3, SwapTransaction.readList(saved).let { it.items.size + it.unreadable.size })
        assertTrue(SwapTransaction.readList("{not a list").notAList)
    }

    @Test
    fun `a multisig spend taken off keeps the entries it can't read`() {
        val json = """[{"id":"s1","walletId":"w","kspt":"AAAA"},{"id":"bad"}]"""
        val without = MultisigManager.withoutSpend(json, "s1")!!
        assertTrue(without.contains("\"bad\""))
        assertFalse(without.contains("\"s1\""))
    }

    // The price's age

    @Test
    fun `a price over 15 minutes old is stale, and a clock set back never makes it fresh`() {
        assertFalse(KasPriceAge.isStale(null, 0L))
        assertFalse(KasPriceAge.isStale(0L, KasPriceAge.STALE_AFTER_MS - 1))
        assertTrue(KasPriceAge.isStale(0L, KasPriceAge.STALE_AFTER_MS))
        assertFalse(KasPriceAge.isStale(5_000L, 1_000L))
    }

    @Test
    fun `as of says the time, and the date when it isn't today`() {
        val locale = java.util.Locale.US
        // local noon, so the hour before is the same day wherever the test runs
        val noon = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 10, 12, 0, 0)
        }.timeInMillis
        val today = KasPriceAge.asOf(noon - 3_600_000L, "as of %1${'$'}s", locale, now = noon)!!
        assertTrue(today.startsWith("as of ") && !today.contains(","))
        val earlier = KasPriceAge.asOf(noon - 86_400_000L * 3, "as of %1${'$'}s", locale, now = noon)!!
        assertTrue(earlier.contains(","))
    }
}
