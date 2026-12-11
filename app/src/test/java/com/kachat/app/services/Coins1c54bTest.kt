package com.kachat.app.services

import com.kachat.app.util.CoinActivityFilter
import com.kachat.app.util.KaspaAddress
import kotlinx.coroutines.runBlocking
import org.bitcoinj.crypto.HDKeyDerivation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cold Storage, multisig and Manage Addresses as iPhone 1c54aa68 has them (the second round's gaps). */
class Coins1c54bTest {

    private fun address(fill: Int, version: Int = 0x00) = KaspaAddress.encode("kaspa", version.toByte(), ByteArray(32) { fill.toByte() })

    private fun coin(address: String, script: String, index: Int = 0) = UtxoEntry(
        address = address,
        outpoint = Outpoint(transactionId = "tx$index", index = index),
        utxoEntry = UtxoData(amount = 1_000, scriptPublicKey = ScriptPublicKey(script), blockDaaScore = 0, isCoinbase = false),
    )

    @Test
    fun `the spent mark goes on the source, lowercased`() {
        assertEquals(setOf("kaspa:abc"), ColdStorageSendEngine.spentFromAddresses("KASPA:ABC", listOf("kaspa:other", "")))
    }

    @Test
    fun `without a source the inputs' own non-empty addresses are marked`() {
        assertEquals(
            setOf("kaspa:one", "kaspa:two"),
            ColdStorageSendEngine.spentFromAddresses("", listOf("Kaspa:One", "", "kaspa:two", "kaspa:one")),
        )
        assertEquals(emptySet<String>(), ColdStorageSendEngine.spentFromAddresses(null, listOf("", "")))
    }

    @Test
    fun `a coin with no address of its own counts for the asked address its script belongs to`() {
        val first = address(1, 0x08)
        val second = address(2, 0x08)
        val third = address(3, 0x08)
        val coins = listOf(
            coin("", KaspaAddress.getScriptPublicKey(second), 0),
            coin(first.uppercase(), "00", 1),
            coin("", "deadbeef", 2),
        )
        assertEquals(setOf(first, second), ColdStorageSendEngine.fundedAskedAddresses(coins, listOf(first, second, third)))
    }

    @Test
    fun `Manage Addresses reloads only for its own addresses`() {
        val listed = listOf("kaspa:listed")
        val own: (String) -> Boolean = { it == "kaspa:chatting" }
        assertTrue(CoinActivityFilter.concernsManageAddresses(setOf("KASPA:LISTED"), listed, own))
        assertTrue(CoinActivityFilter.concernsManageAddresses(setOf("kaspa:chatting"), listed, own))
        assertFalse(CoinActivityFilter.concernsManageAddresses(setOf("kaspa:cold"), listed, own))
        // an event naming no address is everyone's
        assertTrue(CoinActivityFilter.concernsManageAddresses(emptySet(), listed, own))
    }

    @Test
    fun `a Cold Storage account reloads for its addresses, or anything while none is listed`() {
        assertTrue(CoinActivityFilter.concernsColdAccount(setOf("kaspa:a"), listOf("KASPA:A")))
        assertFalse(CoinActivityFilter.concernsColdAccount(setOf("kaspa:b"), listOf("kaspa:a")))
        assertTrue(CoinActivityFilter.concernsColdAccount(setOf("kaspa:b"), emptyList()))
    }

    @Test
    fun `a multisig wallet reloads only for addresses it watches`() {
        val watchedBy: (String) -> String? = { if (it == "kaspa:m1") "w1" else if (it == "kaspa:m2") "w2" else null }
        assertTrue(CoinActivityFilter.concernsMultisigWallet(setOf("kaspa:x", "kaspa:m1"), "w1", watchedBy))
        assertFalse(CoinActivityFilter.concernsMultisigWallet(setOf("kaspa:m2"), "w1", watchedBy))
        assertTrue(CoinActivityFilter.concernsMultisigWallet(emptySet(), "w1", watchedBy))
    }

    @Test
    fun `a chain node is held a minute, for its own account only`() {
        var now = 0L
        val cache = DerivedNodeCache(lifetimeMs = 60_000L, now = { now }, schedule = null)
        val node = HDKeyDerivation.createMasterPrivateKey(ByteArray(32) { 7 })
        cache.keep(DerivedNodeCache.Chain.SPENDING, "kaspa:me", node)
        assertSame(node, cache.node(DerivedNodeCache.Chain.SPENDING, "kaspa:me"))
        assertNull(cache.node(DerivedNodeCache.Chain.QUANTUM, "kaspa:me"))
        assertNull(cache.node(DerivedNodeCache.Chain.SPENDING, "kaspa:other"))
        cache.keep(DerivedNodeCache.Chain.SPENDING, "kaspa:me", node)
        now = 59_999L
        assertSame(node, cache.node(DerivedNodeCache.Chain.SPENDING, "kaspa:me"))
        now = 60_000L
        assertNull(cache.node(DerivedNodeCache.Chain.SPENDING, "kaspa:me"))
        cache.keep(DerivedNodeCache.Chain.QUANTUM, "kaspa:me", node)
        cache.reset()
        assertNull(cache.node(DerivedNodeCache.Chain.QUANTUM, "kaspa:me"))
    }

    @Test
    fun `a payment request never gets a slot whose check couldn't be read`() = runBlocking {
        val base = WalletManager.QUANTUM_INDEX_BASE
        var end = base + 5
        val skip: (Int) -> Boolean = { end = it + 1; true }
        // unknown: nothing for a request, the slot as is for change
        assertNull(WalletManager.firstFreshQuantumSlot({ end }, { "a$it" }, { null }, skip, unknownIsTaken = true))
        assertEquals(base + 5, WalletManager.firstFreshQuantumSlot({ end }, { "a$it" }, { null }, skip))
        // no address: the same
        assertNull(WalletManager.firstFreshQuantumSlot({ end }, { null }, { false }, skip, unknownIsTaken = true))
        // a used slot is still skipped, a fresh one taken
        val used = setOf("a${base + 5}")
        assertEquals(base + 6, WalletManager.firstFreshQuantumSlot({ end }, { "a$it" }, { it in used }, skip, unknownIsTaken = true))
    }
}
