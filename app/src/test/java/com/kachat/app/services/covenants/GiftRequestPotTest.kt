package com.kachat.app.services.covenants

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.kachat.app.services.RawInput
import com.kachat.app.services.RawOutputWithVersion
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.ScriptPublicKeyWithVersion
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.Schnorr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The gift request pot against silverc's own output for contracts/gift_request_pot.sil, byte for byte, and its
 * transactions written out for Kaspa's own rules to judge (iOS b4ca4a7b `GiftRequestSelfTest`, scripts/gift_request_check
 * in the iPhone repository): K's request and taking out must pass, and what a thief would try must fail. With
 * KACHAT_GIFTASK_OUT set to a path (else /private/tmp/a_giftrequest.json where /private/tmp is), [writeForTheScriptEngine]
 * writes the ten cases in the shape the iPhone writes them.
 */
class GiftRequestPotTest {
    /** silverc's script for an owner key of 0x22 bytes. */
    private val silverc = "7604030e3147876375b3519c69b4519c690270177600050000000001a569b1b9bf00c378876900d5200000000000000000000000000000000000" +
        "000000000000000000000000000000876900c2b9be0390d00394a26900c20480969800a26975516776048e53bef6876375768201419d75762022" +
        "22222222222222222222222222222222222222222222222222222222222222ac697551676a6868"

    private val keys = listOf(bytes(0x07), bytes(0x09))
    private val publicKeys = keys.map { Schnorr.publicKeyXOnly(it) }
    private val ownerKey = keys[0]
    private val askerKey = keys[1]
    private val pot = GiftRequestPot(owner = publicKeys[0])!!
    private val owner = KaspaAddress.encode("kaspa", 0x00, publicKeys[0])
    private val asker = KaspaAddress.encode("kaspa", 0x00, publicKeys[1])
    private val daa = 600_000_000L
    private val mark = "0123456789abcdef"

    private fun coin(amount: Long, age: Long, index: Int = 0): UtxoEntry =
        CovenantFixtures.coin("c4".repeat(32), index, amount, pot.lockingScript, score = daa - age)

    private fun output(value: Long, script: ByteArray) = RawOutputWithVersion(value, ScriptPublicKeyWithVersion(KachatNames.hex(script), 0))

    private fun changed(tx: RawTransaction, inputs: List<RawInput>? = null, outputs: List<RawOutputWithVersion>) =
        tx.copy(inputs = inputs ?: tx.inputs, outputs = outputs)

    private val payload by lazy {
        GiftRequestNote.make(pot = pot.address, address = asker, message = "Hi! Just made my account 👋", mark = mark, key = askerKey)
            .sealed(to = pot.owner, senderKey = askerKey)
    }

    @Test
    fun `the script is silverc's, byte for byte`() {
        assertEquals(silverc, KachatNames.hex(GiftRequestPot(owner = bytes(0x22))!!.redeem))
        assertEquals(silverc, KachatNames.hex(GiftRequestPot.HEAD + bytes(0x22) + GiftRequestPot.TAIL))
        assertEquals(pot, GiftRequestPot.fromRedeem(pot.redeem))
        assertEquals(pot, GiftRequestPot.fromOwnerAddress(owner))
        assertEquals(owner, pot.ownerAddress)
        assertNull(GiftRequestPot.fromRedeem(pot.redeem.also { it[3] = 0 }))
        assertNull(GiftRequestPot(owner = bytes(1, 31)))
        // a pot is a script's address, never a person's
        assertNull(GiftRequestPot.fromOwnerAddress(pot.address))
        assertTrue(pot.address.startsWith("kaspa:p"))
    }

    @Test
    fun `the contract's numbers`() {
        assertEquals(250_000L, GiftRequestPot.MAX_FEE)
        assertEquals(6_000L, GiftRequestPot.GAP)
        assertEquals(10_000_000L, GiftRequestPot.LEAST)
        assertTrue(GiftRequestPot.takesRequests(coin(10_250_000L, 0)))
        assertFalse(GiftRequestPot.takesRequests(coin(10_249_999L, 0)))
    }

    // The note (M3, L5, L6)

    @Test
    fun `a note is read by the owner alone, and only one its address signed`() {
        val potAddress = pot.address
        val note = GiftRequestNote.make(potAddress, asker, "Hi! Just made my account 👋", mark, askerKey)
        assertEquals(asker, note.a)
        var forged = GiftRequestNote.make(potAddress, asker, "pls", mark, ownerKey)
        forged = GiftRequestNote(a = asker, m = "pls", d = mark, s = forged.s)
        val forgedPayload = forged.sealed(pot.owner, ownerKey)
        val hex = KachatNames.hex(payload)
        assertEquals(note, GiftRequestNote.open(hex, ownerKey, potAddress))
        assertNull(GiftRequestNote.open(hex, askerKey, potAddress))
        assertNull(GiftRequestNote.open(KachatNames.hex(forgedPayload), ownerKey, potAddress))
        // signed for another pot
        assertNull(GiftRequestNote.open(hex, ownerKey, owner))
        assertNull(GiftRequestNote.open("zz", ownerKey, potAddress))
        assertNull(GiftRequestNote.open("ab".repeat(GiftRequestNote.MAX_PAYLOAD_BYTES * 2 + 1), ownerKey, potAddress))
    }

    @Test
    fun `a note naming another network's address is refused`() {
        val testnet = KaspaAddress.encode("kaspatest", 0x00, publicKeys[1])
        val note = GiftRequestNote.make(pot.address, testnet, "hi", mark, askerKey)
        assertNull(GiftRequestNote.open(KachatNames.hex(note.sealed(pot.owner, askerKey)), ownerKey, pot.address))
    }

    @Test
    fun `a note always fits under the cap`() {
        val long = GiftRequestNote.make(pot.address, asker, "👨‍👩‍👧‍👦".repeat(100), mark, askerKey).sealed(pot.owner, askerKey)
        assertTrue(long.size <= GiftRequestNote.MAX_PAYLOAD_BYTES)
        val plain = GiftRequestNote.trimmed("  ${"a".repeat(150)}\n")
        assertEquals("a".repeat(GiftRequestNote.MESSAGE_LIMIT), plain)
        val wide = GiftRequestNote.trimmed("€".repeat(100))
        assertEquals(GiftRequestNote.MESSAGE_BYTES / 3, wide.length)
        assertTrue(GiftRequestNote.trimmed("👨‍👩‍👧‍👦".repeat(100)).toByteArray().size <= GiftRequestNote.MESSAGE_BYTES)
        assertEquals("", GiftRequestNote.trimmed("   "))
        assertEquals(
            GiftRequestNote.Failure.TOO_LONG,
            (runCatching { GiftRequestNote(asker, "x".repeat(700), mark).sealed(pot.owner, askerKey) }.exceptionOrNull() as? GiftRequestNoteException)?.failure,
        )
    }

    @Test
    fun `a phone's mark differs for each pot`() {
        val secret = bytes(0x31)
        assertEquals(16, GiftRequestPhone.mark(secret, pot.address).length)
        assertEquals(GiftRequestPhone.mark(secret, pot.address), GiftRequestPhone.mark(secret, pot.address.uppercase()))
        assertFalse(GiftRequestPhone.mark(secret, pot.address) == GiftRequestPhone.mark(secret, owner))
    }

    // The transactions

    @Test
    fun `a request goes back to the pot, less the fee, with no key`() {
        val one = coin(100_000_000L, 6_010L)
        val asked = pot.ask(one, payload)
        val input = asked.inputs.single()
        assertEquals(GiftRequestPot.GAP, input.sequence)
        assertEquals(0, input.sigOpCount)
        assertEquals(KachatNames.hex(pot.lockingScript), asked.outputs.single().scriptPublicKey.scriptPublicKey)
        val fee = one.utxoEntry.amount - asked.outputs.single().amount
        assertTrue(fee in 1L..GiftRequestPot.MAX_FEE)
        assertEquals(KachatNames.hex(payload), asked.payload)
        assertEquals(GiftRequestPot.Entry.ASK, GiftRequestPot.entry(input.signatureScript))
        assertEquals(ExplorerTxKind.GIFT_REQUEST, CovenantReader.kind(listOf(input.signatureScript), emptyList(), asked.payload.orEmpty()))
        // too little left on the coin
        assertEquals(ContractSpend.TOO_SMALL, runCatching { pot.ask(coin(10_000_000L, 6_010L), payload) }.exceptionOrNull()?.message)
    }

    @Test
    fun `only the owner's key takes it out`() {
        val two = listOf(coin(100_000_000L, 10L, 0), coin(30_000_000L, 10L, 1))
        val takenOut = pot.takeOut(two, owner, ownerKey)
        assertEquals(1, takenOut.outputs.size)
        takenOut.inputs.forEachIndexed { i, input ->
            assertEquals(1, input.sigOpCount)
            assertEquals(GiftRequestPot.Entry.TAKE_OUT, GiftRequestPot.entry(input.signatureScript))
            val sighash = KaspaTransactionSigner.calculateSighash(takenOut, i, two[i].utxoEntry.amount, KachatNames.hex(pot.lockingScript))
            assertTrue(Schnorr.verify(sighash, KachatNames.unhex(input.signatureScript.substring(2, 130)), publicKeys[0]))
        }
        assertEquals(ExplorerTxKind.GIFT_REQUEST_TAKEN_OUT, CovenantReader.kind(listOf(takenOut.inputs[0].signatureScript), listOf(owner), ""))
        assertNull(GiftRequestPot.entry("41" + "00".repeat(65)))
    }

    // The asker's turn (M7)

    @Test
    fun `a coin is asked with as soon as the contract lets it`() {
        assertFalse(GiftRequestAsker.isReady(coin(1L, GiftRequestPot.GAP), daa))
        assertTrue(GiftRequestAsker.isReady(coin(1L, GiftRequestPot.GAP + 1), daa))
        assertNull(GiftRequestAsker.readyAt(listOf(coin(1L, 7_000L)), daa, now = 0L))
        assertEquals(101_100L, GiftRequestAsker.readyAt(listOf(coin(1L, 5_000L), coin(1L, 10L)), daa, now = 1_000L))
        assertEquals(20_000L, GiftRequestAsker.waitMs(1_000_000L, 0L))
        assertEquals(2_000L, GiftRequestAsker.waitMs(100L, 0L))
        assertEquals(3_000L, GiftRequestAsker.waitMs(null, 0L))
        val pending = GiftRequestAsker.Pending("kaspa:qme", "kaspa:qyou", "hi \"there\"", 5L)
        assertEquals(pending, GiftRequestAsker.decodePending(GiftRequestAsker.encodePending(pending)))
        assertNull(GiftRequestAsker.decodePending("broken"))
    }

    // The owner's list (M6, L4, L12)

    @Test
    fun `requests are kept, marked and set aside as the iPhone does`() {
        fun request(id: String, address: String, mark: String, at: Long) = GiftRequestManager.Request(id, address, "m", mark, at)
        val first = request("a", "kaspa:q1", "m1", 10L)
        val (list, ring) = GiftRequestManager.add(
            listOf(first),
            listOf(request("c", "kaspa:q3", "m1", 30L), request("b", "kaspa:q2", "m2", 20L), request("a", "kaspa:q1", "m1", 10L), request("d", "kaspa:q9", "m9", 40L)),
            blocked = setOf("kaspa:q9"),
        )
        assertEquals(listOf("d", "c", "b", "a"), list.map { it.id })
        assertEquals(listOf("b", "c"), ring.map { it.id })
        assertTrue(list.first { it.id == "c" }.askedBefore)
        assertFalse(list.first { it.id == "b" }.askedBefore)
        assertTrue(list.first { it.id == "d" }.isIgnored)

        val gifted = first.copy(answer = GiftRequestManager.Request.Answer.Gifted(5L, "t"), username = "al", isNewAccount = true, factsChecked = true)
        val saved = GiftRequestManager.Saved(listOf(gifted, list[0], first.copy(answer = GiftRequestManager.Request.Answer.Gifted(0L, null))), listOf("z", "y", "x"))
        assertEquals(saved, GiftRequestManager.decode(GiftRequestManager.encode(saved)))
        assertEquals(GiftRequestManager.Saved(), GiftRequestManager.decode("broken"))
        assertEquals(5L, GiftRequestManager.giftedSompi(saved.requests))

        // looked up once: settled as soon as the history says anything
        assertEquals(true, GiftRequestManager.withFacts(first, null, emptyList()).isNewAccount)
        assertEquals(true, GiftRequestManager.withFacts(first, null, emptyList()).factsChecked)
        assertEquals(false, GiftRequestManager.withFacts(first, "al", listOf(5L, null)).isNewAccount)
        assertEquals(true, GiftRequestManager.withFacts(first, null, listOf(50L)).isNewAccount)
        assertEquals(false, GiftRequestManager.withFacts(first, null, null).factsChecked)
        assertNull(GiftRequestManager.withFacts(first, null, null).isNewAccount)
        assertEquals("kachat_gift_requests_v1_kaspa:q", GiftRequestManager.key("KASPA:Q"))
        assertEquals("kachat_gift_request_pot_kaspa:q", GiftRequestManager.potKey("KASPA:Q"))
    }

    // For Kaspa's own script engine

    private class Case(val name: String, val coins: List<UtxoEntry>, val tx: RawTransaction, val fails: Boolean)

    /** The iPhone's ten cases, the same keys, coins and amounts. */
    private fun cases(): List<Case> {
        val one = coin(100_000_000L, 6_010L)
        val asked = pot.ask(one, payload)
        val big = coin(5_000_000_000L, 6_010L)
        val askedBig = pot.ask(big, payload)
        val two = listOf(coin(100_000_000L, 10L, 0), coin(30_000_000L, 10L, 1))
        val takenOut = pot.takeOut(two, owner, ownerKey)
        val oldTwo = listOf(coin(100_000_000L, 6_100L, 0), coin(30_000_000L, 6_100L, 1))
        val thief = byteArrayOf(0x20) + publicKeys[1] + byteArrayOf(0xac.toByte())
        val kept = asked.outputs[0].amount
        val fee = one.utxoEntry.amount - kept
        val small = coin(10_000_000L + fee, 6_010L)
        return listOf(
            Case("a request", listOf(one), asked, false),
            Case("a request from a big pot", listOf(big), askedBig, false),
            Case("taking everything out", two, takenOut, false),
            // what a thief would try
            Case("part of the pot to someone else", listOf(one), changed(asked, outputs = listOf(output(kept - 50_000_000L, pot.lockingScript), output(50_000_000L, thief))), true),
            Case("the pot to someone else", listOf(one), changed(asked, outputs = listOf(output(kept, thief))), true),
            Case("more than the fee kept", listOf(one), changed(asked, outputs = listOf(output(one.utxoEntry.amount - GiftRequestPot.MAX_FEE - 1_000L, pot.lockingScript))), true),
            Case("asking too often", listOf(coin(100_000_000L, 5_000L)), asked, true),
            Case("below the least", listOf(small), changed(asked, outputs = listOf(output(small.utxoEntry.amount - fee - 1, pot.lockingScript))), true),
            Case(
                "two coins asked with at once", oldTwo,
                changed(
                    asked,
                    inputs = oldTwo.map { RawInput(it.outpoint, asked.inputs[0].signatureScript, sequence = GiftRequestPot.GAP, sigOpCount = 0) },
                    outputs = listOf(output(oldTwo[0].utxoEntry.amount + oldTwo[1].utxoEntry.amount - 300_000L, pot.lockingScript)),
                ),
                true,
            ),
            Case("taking out with another key", two, pot.takeOut(two, asker, askerKey), true),
        )
    }

    @Test
    fun `the cases are the iPhone's`() {
        val all = cases()
        assertEquals(10, all.size)
        assertEquals(3, all.count { !it.fails })
        for (case in all) assertNotNull(KaspaTransactionId.compute(case.tx))
    }

    @Test
    fun writeForTheScriptEngine() {
        val path = System.getenv("KACHAT_GIFTASK_OUT")?.takeIf { it.isNotEmpty() }
            ?: "/private/tmp/a_giftrequest.json".takeIf { File("/private/tmp").isDirectory }
        assumeTrue(path != null)
        val out = JsonArray()
        for (case in cases()) {
            val tx = case.tx
            out.add(JsonObject().apply {
                addProperty("name", case.name)
                addProperty("daa", daa)
                addProperty("version", 0)
                addProperty("lockTime", tx.lockTime)
                addProperty("id", KaspaTransactionId.compute(tx))
                addProperty("mass", 0)
                addProperty("payload", tx.payload.orEmpty())
                addProperty("fails", case.fails)
                add("inputs", JsonArray().apply {
                    tx.inputs.zip(case.coins).forEach { (i, c) ->
                        add(JsonObject().apply {
                            addProperty("txId", i.previousOutpoint.transactionId)
                            addProperty("index", i.previousOutpoint.index)
                            addProperty("sequence", i.sequence)
                            addProperty("sigOps", i.sigOpCount)
                            addProperty("signatureScript", i.signatureScript)
                            addProperty("amount", c.utxoEntry.amount)
                            addProperty("script", c.utxoEntry.scriptPublicKey.scriptPublicKey)
                            addProperty("coinDaa", c.utxoEntry.blockDaaScore)
                            addProperty("covenant", "")
                        })
                    }
                })
                add("outputs", JsonArray().apply {
                    tx.outputs.forEach { o ->
                        add(JsonObject().apply {
                            addProperty("value", o.amount)
                            addProperty("script", o.scriptPublicKey.scriptPublicKey)
                            addProperty("covenant", "")
                            addProperty("by", 0)
                        })
                    }
                })
            })
        }
        File(path!!).writeText(GsonBuilder().setPrettyPrinting().create().toJson(out))
    }
}
