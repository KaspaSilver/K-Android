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
 * writes the iPhone's ten cases in the shape the iPhone writes them, then five of the pot kept as up to five coins (iOS
 * cbf88b2d `rebuild`: three that must pass, two that must fail; the third, iOS bf7867f7's lone coin folded into the
 * largest).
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
            .sealed(pot, null, askerKey)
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
        assertEquals(250_000L, GiftRequestPot.MAX_FEE_V1)
        assertEquals(250_000L, pot.maxFee)
        assertEquals(500_000L, GiftRequestPot.MAX_FEE_V2)
        assertEquals(6_000L, GiftRequestPot.GAP)
        assertEquals(10_000_000L, GiftRequestPot.LEAST)
        assertTrue(pot.takesRequests(coin(10_250_000L, 0)))
        assertFalse(pot.takesRequests(coin(10_249_999L, 0)))
    }

    /** silverc's own script of contracts/gift_request_pot_v2.sil for the same key (MAX_FEE 500,000), iOS 5.6
     *  `GiftRequestSelfTest.silvercV2`. */
    private val silvercV2 = "7604030e3147876375b3519c69b4519c690270177600050000000001a569b1b9bf00c378876900d5200000000000000000000000000000000000" +
        "000000000000000000000000000000876900c2b9be0320a10794a26900c20480969800a26975516776048e53bef6876375768201419d75762022" +
        "22222222222222222222222222222222222222222222222222222222222222ac697551676a6868"

    @Test
    fun `version 2's script is silverc's, and told apart from version 1's`() {
        val pot2 = GiftRequestPot(owner = bytes(0x22), version = 2)!!
        assertEquals(silvercV2, KachatNames.hex(pot2.redeem))
        assertTrue(silvercV2 != silverc)
        assertEquals(2, GiftRequestPot.version(pot2.redeem))
        assertEquals(1, GiftRequestPot.version(GiftRequestPot(owner = bytes(0x22))!!.redeem))
        assertEquals(pot2, GiftRequestPot.fromRedeem(pot2.redeem))
        assertEquals(2, GiftRequestPot.fromRedeem(pot2.redeem)!!.version)
        val mine2 = GiftRequestPot(owner = publicKeys[0], version = 2)!!
        assertTrue(mine2.address != pot.address)
        assertEquals(mine2, pot.other)
        assertEquals(pot, mine2.other)
        // a phone's records are kept by version 1's address, whichever is asked
        assertEquals(pot.address, mine2.linkKey)
        assertEquals(pot.address, pot.linkKey)
        assertEquals(500_000L, mine2.maxFee)
        assertNull(GiftRequestPot.of(bytes(0x22), 3))
    }

    @Test
    fun `a version 2 note is a box only the owner's words open, and it fits under its fee`() {
        val pot2 = GiftRequestPot(owner = publicKeys[0], version = 2)!!
        val ownerQS = com.kachat.app.services.quantumsafe.QuantumSafeKeys(ByteArray(64) { 0x5a }, pot2.ownerAddress)
        val askerQS = com.kachat.app.services.quantumsafe.QuantumSafeKeys(ByteArray(64) { 0x6b }, asker)
        val record = com.kachat.app.services.quantumsafe.QuantumSafeKeyRecord.make(ownerQS, 0, 1_766_000_000_000, ownerKey)
        val ownerContext = com.kachat.app.services.quantumsafe.QuantumSafeReader.Context(ownerQS.account, ownerQS, ownerKey, null)
        val askerContext = com.kachat.app.services.quantumsafe.QuantumSafeReader.Context(askerQS.account, askerQS, askerKey, null)
        val note2 = GiftRequestNote.make(pot2.address, asker, "Hi! Just made my account 👋", mark, askerKey)
        val payload2 = note2.sealed(pot2, record, askerKey)
        val body = payload2.copyOfRange(GiftRequestNote.PREFIX.size, payload2.size)
        assertEquals(com.kachat.app.services.quantumsafe.QuantumSafeCipher.BOX, com.kachat.app.services.quantumsafe.QuantumSafeCipher.kind(body))
        // no key, no note: never sealed the old way by mistake
        assertNull(runCatching { note2.sealed(pot2, null, askerKey) }.getOrNull())
        val hex = KachatNames.hex(payload2)
        assertEquals(note2, GiftRequestNote.open(hex, ownerKey, pot2.address, ownerContext))
        assertNull(GiftRequestNote.open(hex, ownerKey, pot2.address))
        assertNull(GiftRequestNote.open(hex, askerKey, pot2.address, askerContext))
        assertNull(GiftRequestNote.open(hex, ownerKey, pot.address, ownerContext))
        // the longest note still fits under version 2's cap and its 0.005 KAS, and version 1 can't take it
        val longest = GiftRequestNote.make(pot2.address, asker, "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67".repeat(100),
            "0123456789abcdef0123456789abcdef", askerKey).sealed(pot2, record, askerKey)
        assertTrue(longest.size <= GiftRequestNote.MAX_PAYLOAD_BYTES_V2)
        val coin2 = CovenantFixtures.coin("d5".repeat(32), 0, 100_000_000L, pot2.lockingScript, score = daa - 6_010)
        val asked2 = pot2.ask(coin2, longest)
        val fee2 = 100_000_000L - asked2.outputs[0].amount
        assertTrue("fee $fee2", fee2 <= GiftRequestPot.MAX_FEE_V2)
        assertNull(runCatching { pot.ask(coin(100_000_000L, 6_010), longest) }.getOrNull())
    }


    // The note (M3, L5, L6)

    @Test
    fun `a note is read by the owner alone, and only one its address signed`() {
        val potAddress = pot.address
        val note = GiftRequestNote.make(potAddress, asker, "Hi! Just made my account 👋", mark, askerKey)
        assertEquals(asker, note.a)
        var forged = GiftRequestNote.make(potAddress, asker, "pls", mark, ownerKey)
        forged = GiftRequestNote(a = asker, m = "pls", d = mark, s = forged.s)
        val forgedPayload = forged.sealed(pot, null, ownerKey)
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
        assertNull(GiftRequestNote.open(KachatNames.hex(note.sealed(pot, null, askerKey)), ownerKey, pot.address))
    }

    @Test
    fun `a note always fits under the cap`() {
        val long = GiftRequestNote.make(pot.address, asker, "👨‍👩‍👧‍👦".repeat(100), mark, askerKey).sealed(pot, null, askerKey)
        assertTrue(long.size <= GiftRequestNote.MAX_PAYLOAD_BYTES)
        val plain = GiftRequestNote.trimmed("  ${"a".repeat(150)}\n")
        assertEquals("a".repeat(GiftRequestNote.MESSAGE_LIMIT), plain)
        val wide = GiftRequestNote.trimmed("€".repeat(100))
        assertEquals(GiftRequestNote.MESSAGE_BYTES / 3, wide.length)
        assertTrue(GiftRequestNote.trimmed("👨‍👩‍👧‍👦".repeat(100)).toByteArray().size <= GiftRequestNote.MESSAGE_BYTES)
        assertEquals("", GiftRequestNote.trimmed("   "))
        assertEquals(
            GiftRequestNote.Failure.TOO_LONG,
            (runCatching { GiftRequestNote(asker, "x".repeat(700), mark).sealed(pot, null, askerKey) }.exceptionOrNull() as? GiftRequestNoteException)?.failure,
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
        ) + keepCoinsCases()
    }

    /**
     * The pot kept as up to five coins (iOS cbf88b2d `GiftRequestPot.rebuild`, `GiftRequestManager.keepCoins`): the owner's
     * `takeOut` back to the pot itself, split or merged. Android's own, after the iPhone's ten.
     */
    private fun keepCoinsCases(): List<Case> {
        val one = listOf(coin(500_000_000L, 10L))
        val split = pot.rebuild(one, 5, ownerKey)
        val three = listOf(coin(100_000_000L, 7_000L, 0), coin(50_000_000L, 10L, 1), coin(20_000_000L, 10L, 2))
        val merged = pot.rebuild(three, 2, ownerKey)
        val thief = byteArrayOf(0x20) + publicKeys[1] + byteArrayOf(0xac.toByte())
        val stolen = split.outputs.mapIndexed { i, o -> if (i == 0) output(o.amount, thief) else o }
        // a lone small coin joins the largest kept one and they split together (iOS bf7867f7, audit 2026-12-07 M2): the plan
        // as keepPlan makes it, a fresh coin first
        val folded = GiftRequestPot.keepPlan(listOf(coin(300_000_000L, 7_000L, 0), coin(25_000_000L, 10L, 1)), daa)!!
        return listOf(
            Case("keeping the pot as five coins", one, split, false),
            Case("three coins remade as two", three, merged, false),
            Case("a lone small coin folded into the largest, split together", folded.redo, pot.rebuild(folded.redo, folded.parts, ownerKey), false),
            Case("a split signed by another key", one, pot.rebuild(one, 5, askerKey), true),
            Case("a split with a part to someone else", one, changed(split, outputs = stolen), true),
        )
    }

    @Test
    fun `the cases are the iPhone's, then the five coins'`() {
        val all = cases()
        assertEquals(15, all.size)
        assertEquals(10, all.count { !it.name.contains("five coins") && !it.name.contains("split") && !it.name.contains("remade") })
        assertEquals(6, all.count { !it.fails })
        for (case in all) assertNotNull(KaspaTransactionId.compute(case.tx))
    }

    // The pot as up to five coins (iOS cbf88b2d)

    @Test
    fun `how many coins a pot is kept as`() {
        assertEquals(5, GiftRequestPot.MOST_COINS)
        assertEquals(1, GiftRequestPot.coinCount(0L))
        assertEquals(1, GiftRequestPot.coinCount(35_999_999L))
        assertEquals(2, GiftRequestPot.coinCount(36_000_000L))
        assertEquals(2, GiftRequestPot.coinCount(95_999_999L))
        assertEquals(3, GiftRequestPot.coinCount(96_000_000L))
        assertEquals(3, GiftRequestPot.coinCount(179_999_999L))
        assertEquals(4, GiftRequestPot.coinCount(180_000_000L))
        assertEquals(4, GiftRequestPot.coinCount(287_999_999L))
        assertEquals(5, GiftRequestPot.coinCount(288_000_000L))
        assertEquals(5, GiftRequestPot.coinCount(Long.MAX_VALUE))
    }

    @Test
    fun `a split is the owner's take out to the pot, in equal parts`() {
        val one = coin(500_000_000L, 10L)
        val split = pot.rebuild(listOf(one), 5, ownerKey)
        assertEquals(5, split.outputs.size)
        val script = KachatNames.hex(pot.lockingScript)
        assertTrue(split.outputs.all { it.scriptPublicKey.scriptPublicKey == script })
        val paid = split.outputs.sumOf { it.amount }
        // the network's minimum for its mass, as every contract spend here (about 0.0035 KAS: five outputs and a signature)
        val fee = one.utxoEntry.amount - paid
        assertTrue(fee in 1L..1_000_000L)
        val each = paid / 5
        assertTrue(split.outputs.dropLast(1).all { it.amount == each })
        assertEquals(paid - each * 4, split.outputs.last().amount)
        val input = split.inputs.single()
        assertEquals(1, input.sigOpCount)
        assertEquals(0L, input.sequence)
        assertEquals(GiftRequestPot.Entry.TAKE_OUT, GiftRequestPot.entry(input.signatureScript))
        val sighash = KaspaTransactionSigner.calculateSighash(split, 0, one.utxoEntry.amount, script)
        assertTrue(Schnorr.verify(sighash, KachatNames.unhex(input.signatureScript.substring(2, 130)), publicKeys[0]))
        // each part takes requests
        assertTrue(split.outputs.all { it.amount >= GiftRequestPot.LEAST + GiftRequestPot.MAX_FEE })
        // too small for the network's limit on small outputs (KIP-9): fewer parts, as the owner's K tries
        assertEquals(ContractSpend.TOO_SMALL, runCatching { pot.rebuild(listOf(coin(50_000_000L, 10L)), 5, ownerKey) }.exceptionOrNull()?.message)
        assertEquals(2, pot.rebuild(listOf(coin(50_000_000L, 10L)), 2, ownerKey).outputs.size)
        assertEquals(1, pot.rebuild(listOf(coin(50_000_000L, 10L)), 0, ownerKey).outputs.size)
    }

    @Test
    fun `the pot is remade only when a coin is unusable or the count is off by two`() {
        val kas = 100_000_000L
        val ready = GiftRequestPot.GAP + 1
        // nothing, or nothing to do
        assertNull(GiftRequestPot.keepPlan(emptyList(), daa))
        assertNull(GiftRequestPot.keepPlan(List(5) { coin(kas, ready, it) }, daa))
        // off by one: left alone, so a split's own fee can't set off another split
        assertNull(GiftRequestPot.keepPlan(List(4) { coin(125_000_000L, ready, it) }, daa))
        assertNull(GiftRequestPot.keepPlan(listOf(coin(30_000_000L, ready)), daa))
        assertNull(GiftRequestPot.keepPlan(listOf(coin(20_000_000L, ready, 0), coin(20_000_000L, ready, 1)), daa))
        // a pot from before, as one coin: split once
        val old = coin(5 * kas, ready)
        assertEquals(GiftRequestPot.Companion.KeepPlan(listOf(old), 5), GiftRequestPot.keepPlan(listOf(old), daa))
        // three ready coins of a five-coin pot: all of them remade
        val three = List(3) { coin(166_666_666L, ready, it) }
        assertEquals(three.toSet(), GiftRequestPot.keepPlan(three, daa)?.redo?.toSet())
        assertEquals(5, GiftRequestPot.keepPlan(three, daa)?.parts)
        // Kaspa just added is split, the ready coins keep their clocks
        val added = coin(3 * kas, 10L, 9)
        val plan = GiftRequestPot.keepPlan(listOf(coin(kas, ready, 0), coin(kas, ready, 1), added), daa)
        assertEquals(GiftRequestPot.Companion.KeepPlan(listOf(added), 3), plan)
        // a speck that can't take a request, with four that can: never one coin into one coin; it joins the largest kept one
        // and they split together (iOS bf7867f7, audit 2026-12-07 M2)
        val four = List(4) { coin(kas, ready, it) }
        val speck = coin(5_000_000L, 10L, 7)
        assertEquals(GiftRequestPot.Companion.KeepPlan(listOf(speck, four[0]), 2), GiftRequestPot.keepPlan(four + speck, daa))
        // too many: the smallest ready one joins the one just added
        val six = List(5) { coin(kas + it, ready, it) } + coin(kas, 10L, 8)
        val trimmed = GiftRequestPot.keepPlan(six, daa)
        assertEquals(setOf(six[5], six[0]), trimmed?.redo?.toSet())
        assertEquals(1, trimmed?.parts)
        // six all ready: left as they are (as the iPhone does)
        assertNull(GiftRequestPot.keepPlan(List(6) { coin(kas, ready, it) }, daa))
        // a small part added: fewer parts until each is 0.15 KAS, down to one, so it joins the big coin and they split
        // together (iOS bf7867f7, audit 2026-12-07 M2: a 1 to 1 self-spend went out on every check before)
        val small = coin(20_000_000L, 10L, 3)
        val big = coin(5 * kas, ready, 0)
        assertEquals(GiftRequestPot.Companion.KeepPlan(listOf(small, big), 5), GiftRequestPot.keepPlan(listOf(big, small), daa))
    }

    @Test
    fun `a lone coin is never spent into itself, and a split waits six hours`() {
        val kas = 100_000_000L
        val ready = GiftRequestPot.GAP + 1
        // the audit's pot: one ready 3 KAS coin and a fresh 0.25 KAS one
        val three = coin(3 * kas, ready, 0)
        val fresh = coin(25_000_000L, 10L, 1)
        val plan = GiftRequestPot.keepPlan(listOf(three, fresh), daa)
        assertEquals(GiftRequestPot.Companion.KeepPlan(listOf(fresh, three), 5), plan)
        // split within six hours: merged into one instead, never split
        assertEquals(GiftRequestPot.Companion.KeepPlan(listOf(fresh, three), 1), GiftRequestPot.keepPlan(listOf(three, fresh), daa, splitRecently = true))
        // one coin to split, split lately: left alone
        assertNull(GiftRequestPot.keepPlan(listOf(coin(5 * kas, ready)), daa, splitRecently = true))
        // a lone small coin with nothing kept beside it: left alone
        assertNull(GiftRequestPot.keepPlan(listOf(coin(5_000_000L, 10L)), daa))
        // the six hours
        assertFalse(GiftRequestPot.splitRecently(0L, 1_000L))
        assertTrue(GiftRequestPot.splitRecently(1_000L, 1_000L + GiftRequestPot.SPLIT_GAP_MS - 1))
        assertFalse(GiftRequestPot.splitRecently(1_000L, 1_000L + GiftRequestPot.SPLIT_GAP_MS))
        assertEquals("kachat_gift_request_pot_split_at_kaspa:q", GiftRequestManager.splitAtKey("KASPA:Q"))
        // the fold's spend is the owner's take out to the pot, in equal parts
        val split = pot.rebuild(plan!!.redo, plan.parts, ownerKey)
        assertEquals(5, split.outputs.size)
        assertEquals(2, split.inputs.size)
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
