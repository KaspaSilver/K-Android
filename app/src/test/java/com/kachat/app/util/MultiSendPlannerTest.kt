package com.kachat.app.util

import com.kachat.app.services.Outpoint
import com.kachat.app.services.ScriptPublicKey
import com.kachat.app.services.UtxoData
import com.kachat.app.services.UtxoEntry
import org.bouncycastle.crypto.digests.Blake2bDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Multi Send's plan and its signatures, on made-up coins (iOS 01fb2214 `MultiSendSelfTest`): every coin signed by its
 * own address's key, nothing lost, and what the Review says leaves each address adding up to the amount plus the fee;
 * a quantum-protected address spent whole or not at all, never getting its change back.
 */
class MultiSendPlannerTest {
    private class Address(val address: String, val script: String, val key: ByteArray, val redeem: ByteArray?, val pub: ByteArray)

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun make(seed: Int, quantum: Boolean): Address {
        val key = ByteArray(32) { seed.toByte() }
        val pub = Schnorr.publicKeyXOnly(key)
        val p2pk = byteArrayOf(0x20) + pub + byteArrayOf(0xac.toByte())
        return if (quantum) {
            val digest = Blake2bDigest(256)
            digest.update(p2pk, 0, p2pk.size)
            val hash = ByteArray(32).also { digest.doFinal(it, 0) }
            val address = KaspaAddress.encode("kaspa", 8, hash)
            Address(address, KaspaAddress.getScriptPublicKey(address), key, p2pk, pub)
        } else {
            val address = KaspaAddress.encode("kaspa", 0, pub)
            Address(address, KaspaAddress.getScriptPublicKey(address), key, null, pub)
        }
    }

    private fun source(a: Address, amounts: List<Long>, quantum: Boolean = false, chatting: Boolean = false) = MultiSendSource(
        address = a.address,
        isQuantum = quantum,
        isChatting = chatting,
        coins = amounts.mapIndexed { index, amount ->
            UtxoEntry(a.address, Outpoint(hex(a.key), index), UtxoData(amount, ScriptPublicKey(a.script), 1L, false))
        },
        scriptLen = a.script.length / 2,
    )

    private val kas = 100_000_000L
    private val all = (1..5).map { make(it, quantum = it == 3 || it == 4) }
    private val recipient = make(40, quantum = false)
    private val fresh = make(41, quantum = true)

    // 0: the Chatting Address; 1: regular; 2 and 3: quantum-protected; 4: regular, many small coins
    private val sources = listOf(
        source(all[0], listOf(50 * kas), chatting = true),
        source(all[1], listOf(4 * kas, 3 * kas)),
        source(all[2], listOf(10 * kas, 2 * kas, kas / 2), quantum = true),
        source(all[3], listOf(5 * kas), quantum = true),
        source(all[4], List(90) { kas / 4 }),
    )

    private fun check(plan: MultiSendPlan) {
        val tx = MultiSendPlanner.build(
            plan, recipient.address,
            changeAddress = if (plan.changeGoesToFresh) fresh.address else plan.changeOwner,
            signers = all.associate { it.address to MultiSendPlanner.Signer(it.key, it.redeem) },
        )
        val spent = plan.coins.sumOf { it.utxo.utxoEntry.amount }
        val paid = tx.outputs.sumOf { it.amount }
        val fee = plan.estimate.networkFeeSompi + plan.estimate.foldedChangeSompi
        assertEquals("adds up", spent, paid + fee)
        assertEquals(plan.amount, tx.outputs[0].amount)
        assertEquals("leaving adds to amount and fee", plan.amount + fee, plan.leaving.sumOf { it.second })
        assertEquals("distinct", plan.estimate.spentOutpoints.size, tx.inputs.size)
        assertTrue(tx.inputs.size <= KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION)
        // a quantum-protected address is spent whole or not at all, and never gets its change back
        for (at in listOf(2, 3)) {
            val count = plan.coins.count { it.address == all[at].address }
            assertTrue("whole", count == 0 || count == sources[at].coins.size)
        }
        assertTrue(
            "change safe",
            plan.change == 0L || plan.changeGoesToFresh || plan.changeOwner !in listOf(all[2].address, all[3].address),
        )
        // every input signed with the key its coin names: in its script, or in the redeem script whose hash it is
        tx.inputs.forEachIndexed { index, input ->
            val coin = plan.coins[index]
            val owner = all.first { it.script == coin.utxo.utxoEntry.scriptPublicKey.scriptPublicKey }
            val script = unhex(input.signatureScript)
            val tail = owner.redeem?.let { byteArrayOf(it.size.toByte()) + it } ?: ByteArray(0)
            assertEquals(66 + tail.size, script.size)
            assertEquals(0x41.toByte(), script[0])
            assertEquals(0x01.toByte(), script[65])
            assertTrue(script.copyOfRange(66, script.size).contentEquals(tail))
            val hash = KaspaTransactionSigner.calculateSighash(
                tx.copy(inputs = tx.inputs.map { it.copy(signatureScript = "") }), index,
                coin.utxo.utxoEntry.amount, coin.utxo.utxoEntry.scriptPublicKey.scriptPublicKey,
            )
            assertTrue("signed", Schnorr.verify(hash, script.copyOfRange(1, 65), owner.pub))
        }
    }

    @Test
    fun everyAmountAddsUpAndIsSignedByItsOwnKeys() {
        val amounts: List<Long?> = listOf(kas / 5, kas, 12 * kas, 12 * kas + 49_000_000, 17 * kas + 45_000_000, 20 * kas, 24 * kas, 30 * kas, null)
        var tried = 0
        for (amount in amounts) {
            for (extra in listOf(0L, 2_000_000L)) {
                val plan = MultiSendPlanner.plan(sources, amount, recipient.script.length / 2, extra)
                check(plan)
                tried++
                // Max, sent as that amount, is the same send
                if (amount == null) {
                    val again = MultiSendPlanner.plan(sources, plan.amount, recipient.script.length / 2, extra)
                    check(again)
                    tried++
                    assertEquals("Max is the send it became", plan.estimate.spentOutpoints, again.estimate.spentOutpoints)
                }
            }
        }
        assertEquals(20, tried)
    }

    @Test
    fun quantumAddressesGoFirstAndTheChattingAddressLast() {
        val plan = MultiSendPlanner.plan(sources, 12 * kas, 34)
        // the biggest quantum one first, whole
        assertEquals(all[2].address, plan.leaving.first().first)
        assertFalse(plan.coins.any { it.address == all[0].address })
        // a small amount needs only the first quantum one; its change goes to a fresh slot
        val small = MultiSendPlanner.plan(sources, kas, 34)
        assertEquals(setOf(all[2].address), small.coins.map { it.address }.toSet())
        assertTrue(small.changeGoesToFresh)
        assertEquals(all[2].address, small.changeOwner)
    }

    @Test
    fun regularChangeGoesBackToTheLastAddressSpentFrom() {
        val regularOnly = listOf(sources[0], sources[1])
        val plan = MultiSendPlanner.plan(regularOnly, 5 * kas, 34)
        assertFalse(plan.changeGoesToFresh)
        assertEquals(all[1].address, plan.changeOwner)
        // the Chatting Address is spent only once the others aren't enough
        assertFalse(plan.coins.any { it.address == all[0].address })
        val more = MultiSendPlanner.plan(regularOnly, 10 * kas, 34)
        assertTrue(more.coins.any { it.address == all[0].address })
        assertEquals(all[0].address, more.leaving.last().first)
    }

    @Test
    fun maxIsCappedAtOneTransactionsCoins() {
        val plan = MultiSendPlanner.plan(sources, null, 34)
        assertTrue(plan.isCapped)
        assertEquals(0L, plan.change)
        assertTrue(plan.coins.size <= KaspaUtxoSelector.MAX_INPUTS_PER_TRANSACTION)
    }

    @Test
    fun anUnknownOutcomesCoinLeads() {
        val lead = "${hex(all[1].key)}:1"
        val plan = MultiSendPlanner.plan(sources, kas, 34, leadingOutpoint = lead)
        assertEquals(lead, plan.coins.first().let { "${it.utxo.outpoint.transactionId}:${it.utxo.outpoint.index}" })
    }

    @Test
    fun tooMuchOrNothingIsRefused() {
        try {
            MultiSendPlanner.plan(sources, 1_000 * kas, 34)
            fail()
        } catch (e: MultiSendRefusedException) {
            assertNotNull(e.refusal)
        }
        try {
            MultiSendPlanner.plan(emptyList(), kas, 34)
            fail()
        } catch (e: MultiSendRefusedException) {
            assertEquals(MultiSendPlanner.Refusal.NO_COINS, e.refusal)
        }
        try {
            MultiSendPlanner.plan(listOf(sources[1]), 7 * kas - 100, 34)
            fail()
        } catch (e: MultiSendRefusedException) {
            assertEquals(MultiSendPlanner.Refusal.NOT_ENOUGH_FOR_FEE, e.refusal)
        }
        try {
            MultiSendPlanner.plan(listOf(sources[1]), 8 * kas, 34)
            fail()
        } catch (e: MultiSendRefusedException) {
            assertEquals(MultiSendPlanner.Refusal.MORE_THAN_HELD, e.refusal)
        }
    }
}
