package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.CovenantFixtures.KAS
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.covenants.CovenantFixtures.txId
import com.kachat.app.services.explorer.ExplorerParsing
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.Schnorr
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * Covenants' Waiting Period against silverc's own output for contracts/waiting_period*.sil, byte for byte, and against
 * the chain and the transactions the iPhone makes of the same seed (iOS bbb15042 `WaitingPeriodSelfTest`). With
 * KACHAT_WAITING_OUT set to a path, [writeForTheScriptEngine] writes Android's own for Kaspa's script engine to judge
 * (scripts/waiting_period_check there, which also tries what someone with the key could).
 */
class WaitingPeriodTest {
    private val rule = chain[3]
    private val friend = KaspaAddress.encode("kaspa", 0x00, bytes(0x44))
    private val quantum = ContractSpend.address(KachatNames.Codec.p2shScript(byteArrayOf(0x51)))
    private val coins = (1..9).map { coin(txId(it), 0, it * 10 * KAS, rule.lockingScript, rule.address) }

    @Test
    fun `the scripts of all six waits are silverc's, byte for byte`() {
        // scripts/waiting_period_check/compile.py's output: owner 22..., the cancelling key's hash 55..., next 33...
        val compiled = JsonParser.parseString(javaClass.classLoader!!.getResource("covenants/waiting.silverc.json")!!.readText()).asJsonObject
        assertEquals(WaitingPeriod.CHOICES.map { "$it" }.toSet(), compiled.keySet())
        // the next rule's script has its version, two zeros, before it
        fun plain(data: ByteArray) = KachatNames.hex(data).replace("250000" + "33".repeat(35), "25" + "33".repeat(37))
        for (wait in WaitingPeriod.CHOICES) {
            val made = compiled.getAsJsonObject("$wait")
            val one = WaitingPeriod(wait, 0, owner = bytes(0x22), cancelHash = bytes(0x55), next = bytes(0x33, 35))
            assertEquals(made.get("rule").asString, plain(one.redeem))
            assertEquals(made.get("holdHead").asString, plain(one.holdHead))
            assertEquals(made.get("holdTail").asString, plain(one.holdTail))
            assertEquals(made.get("spend").asString, KachatNames.hex(WaitingPeriod.spendTag))
            assertEquals(made.get("send").asString, KachatNames.hex(WaitingPeriod.sendTag))
            assertEquals(made.get("cancel").asString, KachatNames.hex(WaitingPeriod.cancelTag))
        }
    }

    /** HKDF-SHA256 from the seed: the same keys on both, or the words wouldn't bring a rule back. */
    @Test
    fun `the keys are the iPhone's`() {
        assertEquals("3aae9446bab35feb9050ba6b087fa4b0ecad168bbb8a9f4428ed90a55ee23ba9", KachatNames.hex(root))
        assertEquals("7a211a6d4a67a83a26337a043f8b0e03d8de615a323ba6ebcc72e8805e3f1392", KachatNames.hex(WaitingPeriod.spendKey(root, WAIT, 3)))
        assertEquals("8d3f2a39a592a6b9fed41e031a016758bda9a69a792d845868083e80305158a9", KachatNames.hex(WaitingPeriod.cancelKey(root, WAIT, 3)))
        // RFC 5869's first case has a salt; its third has none, and no info
        assertEquals("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d", KachatNames.hex(CovenantKeys.derive(bytes(0x0b, 22), "", 32)))
        assertNull(CovenantKeys.xOnly(ByteArray(32)))
        assertNull(CovenantKeys.xOnly(bytes(0xff)))
    }

    @Test
    fun `the chain is the iPhone's, each rule naming the one after it`() {
        assertEquals(WaitingPeriod.CHAIN_LENGTH, chain.size)
        chain.forEachIndexed { i, one -> assertEquals(i, one.index) }
        chain.zipWithNext().forEach { (one, after) -> assertTrue(one.next.contentEquals(after.lockingScript)) }
        assertTrue(chain.last().next.contentEquals(WaitingPeriod.NOWHERE))
        assertEquals(2 * chain.size, (chain.map { it.ownerHexForTest() } + chain.map { it.cancelHashHexForTest() }).toSet().size)
        assertEquals("kaspa:pqy22jwg6jxqfa7387ahs90m9zjf3z399g70jzhpppdcufg9ahtqsnacm25cf", chain[0].address)
        assertEquals("kaspa:pzkjd7frlnxmfzc74ecc33aaws9jh0du3aaxx3g2sts8h49nrzmc5dwqwqscw", chain[3].address)
        assertEquals("kaspa:pqdvjrfzfkwmrvjpk4p3r6fgfrgjkr283qg8vyta2kxv5eq639jhyu9q0scfh", chain[999].address)
        assertEquals("aa20ba0f0e6805483d30514c050ee8a7dd93ad9a7711cf7ec24073740e50e851a0cb87", KachatNames.hex(chain[3].next))
        assertEquals("kaspa:ppzy2hz92uhz6jepmsa8fyn82hgfexe4a2qwva6fsl6rd9ze4g8q50gd3rshh", rule.holdAddress(friend))
        assertNull(rule.holdAddress("kaspa:no"))
        assertEquals(864_000L, rule.waitScore)
    }

    private fun held(started: RawTransaction) = coin(
        KaspaTransactionId.compute(started), 0, started.outputs[0].amount, KachatNames.unhex(started.outputs[0].scriptPublicKey.scriptPublicKey),
    )

    private class Case(val name: String, val transaction: RawTransaction, val coins: List<UtxoEntry>)

    /** As `WaitingPeriodSelfTest` makes them, in its order. */
    private fun cases(): List<Case> {
        val made = ArrayList<Case>()
        for ((name, to) in listOf("a friend" to friend, "a script address" to quantum)) {
            val started = rule.start(25 * KAS, to, coins, root)
            val held = held(started)
            made += Case("start for $name", started, coins)
            made += Case("send to $name", rule.send(held, to), listOf(held))
            made += Case("cancel for $name", rule.cancel(held, to, root), listOf(held))
        }
        made += Case("start, all eight coins", rule.start(null, friend, coins, root), coins)
        made += Case("start, several coins", rule.start(300 * KAS, friend, coins, root), coins)
        made += Case("moved on, eight coins", rule.move(coins, root), coins)
        return made
    }

    /** What histories and the Explorer make of each (iOS 77cb89a5). */
    @Test
    fun `each is named by what it did`() {
        for (case in cases()) {
            val expected = when {
                case.name.startsWith("start") -> ExplorerTxKind.WAITING_HELD
                case.name.startsWith("send") -> ExplorerTxKind.WAITING_SENT
                case.name.startsWith("cancel") -> ExplorerTxKind.WAITING_CANCELLED
                else -> ExplorerTxKind.WAITING_ADDED
            }
            val scripts = case.transaction.inputs.map { it.signatureScript }
            assertEquals(case.name, expected, ExplorerParsing.classify(case.transaction.payload, null, emptyList(), KaspaNetwork.Type.MAINNET, signatureScripts = scripts).first)
        }
        assertEquals(ExplorerTxKind.WAITING_ADDED, CovenantReader.funding(rule.move(coins, root).inputs[0].signatureScript))
    }

    /** A transaction's id covers its coins, amounts, scripts, sequences and payload, and so the fee: the same as the iPhone's. */
    @Test
    fun `the transactions are the iPhone's`() {
        assertEquals(
            listOf(
                "67329d7a31c9b326e125f0a54c7e10d9c72de35127dff3bb8a0b2156d59612f5",
                "76ab3a13d46356438584f1c64024f565f180723d7163d8e2c029de04672734b2",
                "c956199c86af6cfe21ad596620de5e91605f8f01ba8da29ac485d83f9bb16737",
                "12212d92ddb70c07658e778fa3d501ca9e249a59aa53861b96491bd06450d65a",
                "df18a1bd3c17c4b9f80a87b554719c7b9ea88726a73a07cb47dfe35ea1eebb4a",
                "74fc19ccc1515ed972a7b1fe2756f1e2e7f2b84556a0b5583e0f56211fc194a1",
                "692de1357d2207f6b5e96811de08dbbe41000077647b6bb029c4bade5e1bdf1a",
                "3b75d954c5f8cfb5e7f861d32c3c70da761af071f32d619d4874150dfcba699b",
                "6a65124bb46eaa58fe0a04afc87dedf8e99cbf443177a03e417180959f26abc8",
            ),
            cases().map { KaspaTransactionId.compute(it.transaction) },
        )
    }

    @Test
    fun `every spend is signed by the right key over its own coin`() {
        for (case in cases()) {
            val byName = case.coins.associateBy { coinName(it) }
            case.transaction.inputs.forEachIndexed { i, input ->
                assertEquals(1, input.sigOpCount)
                val script = input.signatureScript
                val coin = byName.getValue(coinName(input.previousOutpoint.transactionId, input.previousOutpoint.index))
                if (case.name.startsWith("send")) {
                    // nobody's signature, and the wait in the sequence
                    assertTrue(script.startsWith("04151a4c95"))
                    assertEquals(rule.waitScore, input.sequence)
                    return@forEachIndexed
                }
                assertEquals(0L, input.sequence)
                // the recipient's hash, or the cancelling key, is pushed before the signature
                assertEquals("20", script.take(2))
                assertEquals("41", script.substring(66, 68))
                val key = if (case.name.startsWith("cancel")) script.substring(2, 66) else rule.ownerHexForTest()
                val sighash = KaspaTransactionSigner.calculateSighash(case.transaction, i, coin.utxoEntry.amount, coin.utxoEntry.scriptPublicKey.scriptPublicKey)
                assertTrue(case.name, Schnorr.verify(sighash, KachatNames.unhex(script.substring(68, 196)), KachatNames.unhex(key)))
            }
        }
    }

    @Test
    fun `a start takes every coin it can and leaves the rest to the next rule`() {
        val started = rule.start(25 * KAS, friend, coins, root)
        assertEquals(8, started.inputs.size)
        assertEquals(25 * KAS, started.outputs[0].amount)
        assertEquals(KachatNames.hex(rule.next), started.outputs[1].scriptPublicKey.scriptPublicKey)
        assertEquals("kmr:1:hold:$friend", String(KachatNames.unhex(started.payload!!)))
        assertEquals(44_000_000_000L - 25 * KAS - started.outputs[1].amount, WaitingPeriodManager.fee(started, coins))
        assertTrue(WaitingPeriodManager.fee(started, coins) < WaitingPeriod.MAX_FEE_SOMPI)
    }

    private fun refusal(amount: Long?, coins: List<UtxoEntry>, rule: WaitingPeriod = this.rule): WaitingPeriod.Failure? =
        (runCatching { rule.start(amount, friend, coins, root) }.exceptionOrNull() as WaitingPeriodException?)?.failure

    @Test
    fun `what a rule can't send is refused, and says why`() {
        assertEquals(WaitingPeriod.Failure.TOO_SMALL, refusal(1_000_000L, coins))
        assertEquals(WaitingPeriod.Failure.LEAVES_TOO_LITTLE, refusal(9_990_000_000L, listOf(coins[8], coin(txId(20), 0, 10 * KAS, rule.lockingScript))))
        assertEquals(WaitingPeriod.Failure.NOT_ENOUGH, refusal(50_000_000_000L, coins))
        assertEquals(WaitingPeriod.Failure.NOT_ENOUGH, refusal(45_000_000_000L, coins))
        // more than eight coins hold
        assertEquals(WaitingPeriod.Failure.TOO_MANY_COINS, refusal(44_500_000_000L, coins))
        assertEquals(WaitingPeriod.Failure.LEAVES_TOO_LITTLE, refusal(10 * KAS - 10_000_000L, listOf(coins[0])))
        assertEquals("Send at least 0.2 KAS.", WaitingPeriodException(WaitingPeriod.Failure.TOO_SMALL).message)
        assertEquals("One send can carry 440 KAS from here. Send the rest after it.", WaitingPeriodException(WaitingPeriod.Failure.TOO_MANY_COINS, 440 * KAS).message)
        assertTrue(runCatching { rule.start(KAS, "kaspa:no", coins, root) }.exceptionOrNull() is IllegalArgumentException)
    }

    /** Less than 0.2 KAS left under a rule can be taken out whole (iOS audit 2026-12-04 L2). */
    @Test
    fun `everything can always be sent, however little`() {
        val little = listOf(coin(txId(1), 0, 10_000_000L, rule.lockingScript))
        val most = rule.start(null, friend, little, root).outputs.single().amount
        assertEquals(KaspaTransactionId.compute(rule.start(null, friend, little, root)), KaspaTransactionId.compute(rule.start(most, friend, little, root)))
        assertEquals(WaitingPeriod.Failure.TOO_SMALL, refusal(most / 2, little))
    }

    @Test
    fun `after the last rule there is nowhere to leave anything`() {
        val last = chain.last()
        val only = listOf(coin(txId(1), 0, 50 * KAS, last.lockingScript))
        assertEquals(WaitingPeriod.Failure.LEAVES_TOO_LITTLE, refusal(10 * KAS, only, last))
        assertEquals(1, last.start(null, friend, only, root).outputs.size)
        assertTrue(runCatching { last.move(only, root) }.exceptionOrNull() is WaitingPeriodException)
    }

    @Test
    fun writeForTheScriptEngine() {
        val path = System.getenv("KACHAT_WAITING_OUT")
        assumeTrue(!path.isNullOrEmpty())
        val out = JsonObject().apply {
            addProperty("key", KachatNames.hex(WaitingPeriod.spendKey(root, rule.wait, rule.index)))
            addProperty("cancelKey", KachatNames.hex(WaitingPeriod.cancelKey(root, rule.wait, rule.index)))
            addProperty("rule", KachatNames.hex(rule.redeem))
            addProperty("next", KachatNames.hex(rule.next))
            addProperty("spendTag", KachatNames.hex(WaitingPeriod.spendTag))
            addProperty("sendTag", KachatNames.hex(WaitingPeriod.sendTag))
            addProperty("cancelTag", KachatNames.hex(WaitingPeriod.cancelTag))
            addProperty("holdHead", KachatNames.hex(rule.holdHead))
            addProperty("holdTail", KachatNames.hex(rule.holdTail))
            addProperty("wait", rule.waitScore)
            add("cases", JsonArray().apply { cases().forEach { add(CovenantFixtures.json(it.name, it.transaction, it.coins)) } })
        }
        File(path!!).writeText(out.toString())
    }

    companion object {
        private const val WAIT = 86_400
        private val root = CovenantKeys.root(ByteArray(64) { 0x07 })
        private lateinit var chain: List<WaitingPeriod>

        @BeforeClass
        @JvmStatic
        fun makeChain() {
            chain = runBlocking { WaitingPeriod.chain(root, WAIT) }
        }
    }
}
