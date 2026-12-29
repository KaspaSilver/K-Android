package com.kachat.app.services

import com.google.gson.Gson
import com.kachat.app.repository.ConnectionUrls
import com.kachat.app.services.OtherWalletFunds.Chain
import com.kachat.app.services.OtherWalletFunds.Place
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.MultiSendPlanner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kaspa another wallet left on the same words (iOS 79dc29e8): where it's looked for, how far, what's said about it and what a
 *  move sends. */
class OtherWalletFundsTest {
    private val words = "abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon about".split(" ")
    private val keys = OtherWalletKeys(WalletManager.seedFor(words, ""))

    /** Worked out apart from the app, by BIP32 and the address format alone. */
    private val known = listOf(
        Triple(Chain.RECEIVE, 0, "kaspa:qqd6e65yefepe9wk0m9vuxdufxd80sphy67gwwd0vdaumzdt4tc9s3qt0lqeh"),
        Triple(Chain.RECEIVE, 7, "kaspa:qq729xvyeasfr9yujucpylnxapkjhwzvxrc8rgj36dl9nl78emtext2p5geja"),
        Triple(Chain.CHANGE, 0, "kaspa:qqnkyg4hha30lnjystpugz42yh3paurdylxfrsshk3jfstgy95elu2a8l3jcs"),
        Triple(Chain.CHANGE, 7, "kaspa:qqatj3c4pkwu8a6nk0702uchwjeuk62hmmzv7eae9r6x4tsx2nd8jyha6v47f"),
        Triple(Chain.LEGACY_RECEIVE, 0, "kaspa:qzqy7mndl26vz2jq4pns2de7swhuvqea9fv2ykwpaxg8dtcnralqu3tmsxx42"),
        Triple(Chain.LEGACY_RECEIVE, 7, "kaspa:qqff04r6zzvp8yqv0y90csmqp94djkqyswvjrndz3f77nvclshy8c8cfkr68m"),
        Triple(Chain.LEGACY_CHANGE, 0, "kaspa:qqqw5cm79jsutuq4qjd6appexpf0e6w7nkydsezmtf8t4zzde26429nd58nfr"),
        Triple(Chain.LEGACY_CHANGE, 7, "kaspa:qrx7fqnvqu8aklrax4wu2n5w32zffp80ysyuu655nrx087mqey0l6tvrahfgv"),
        Triple(Chain.ECDSA_RECEIVE, 0, "kaspa:qyp3ht82sn98y8y46elv4nseh3ye5a7qxuntepee4a3hhnvf4w40qkq62g5j9h7"),
        Triple(Chain.ECDSA_RECEIVE, 7, "kaspa:qypreg5esn8kpyv5njtnqyn7vm5x62acfsc0qudz28fhuk0lcl8d0yc4fcsraj2"),
        Triple(Chain.ECDSA_CHANGE, 0, "kaspa:qypjwc3zk7lk9l7wgjpv83q24gj7y8hsd5nueywzz76xfxpdqskn8ls3um27fck"),
        Triple(Chain.ECDSA_CHANGE, 7, "kaspa:qypn4w28z5xemslh2weleatnza6t8jmf2l0vfnm8hy50g64wqe2d57g3rum8sh7"),
    )

    @Test
    fun `every chain gives the address the other wallet has`() {
        for ((chain, index, address) in known) assertEquals("$chain $index", address, keys.address(chain, index, "kaspa"))
        assertNull(keys.address(Chain.CHANGE, OtherWalletSearch.LIMIT, "kaspa"))
    }

    private val name = { chain: Chain, index: Int -> "$chain/$index" }

    private fun walk(used: Set<String>, asked: MutableList<String> = ArrayList(), ecdsaAnswers: Boolean = true) = runBlocking {
        OtherWalletSearch.walk(name) { addresses ->
            asked += addresses
            if (!ecdsaAnswers && addresses.any { it.startsWith("ECDSA") }) null else OtherWalletSearch.Said(addresses.filterTo(HashSet()) { it in used })
        }
    }

    @Test
    fun `a chain ends after thirty unused, the receive chain never before a hundred`() {
        val asked = ArrayList<String>()
        assertEquals(OtherWalletSearch.Found(emptyList(), isPartial = false, missedEcdsa = false), walk(emptySet(), asked))
        assertEquals(100, asked.count { it.startsWith("RECEIVE/") })
        for (chain in Chain.entries - Chain.RECEIVE) assertEquals(chain.name, 30, asked.count { it.startsWith("$chain/") })
    }

    @Test
    fun `it goes on thirty past the last one used, and never asks twice`() {
        val asked = ArrayList<String>()
        val used = setOf("CHANGE/29", "CHANGE/58", "CHANGE/89", "RECEIVE/95")
        // 89 sits thirty-one past 58: out of the other wallet's own reach too
        assertEquals(listOf("RECEIVE/95", "CHANGE/29", "CHANGE/58"), walk(used, asked)!!.used.map { it.address })
        assertEquals(89, asked.count { it.startsWith("CHANGE/") })
        assertEquals(126, asked.count { it.startsWith("RECEIVE/") })
        assertEquals(asked.size, asked.toSet().size)
    }

    @Test
    fun `no answer is never nothing, but ECDSA alone not answering keeps the rest`() {
        assertNull(runBlocking { OtherWalletSearch.walk(name) { null } })
        assertEquals(listOf("CHANGE/3"), walk(setOf("CHANGE/3", "ECDSA_RECEIVE/0"), ecdsaAnswers = false)!!.used.map { it.address })
    }

    @Test
    fun `a server that says yes to everything ends`() {
        val used = runBlocking { OtherWalletSearch.walk(name) { OtherWalletSearch.Said(it.toSet()) } }!!.used
        assertEquals(6 * OtherWalletSearch.LIMIT, used.size)
    }

    /** iOS 38e3570e (audit 2026-12-28 M9): part of an answer said "nothing" and forgot what an earlier look found. */
    @Test
    fun `part of an answer never forgets what was found`() {
        val byNodeAlone = runBlocking { OtherWalletSearch.walk(name) { OtherWalletSearch.Said(emptySet(), isWhole = false) } }!!
        assertTrue(byNodeAlone.isPartial)
        assertTrue(walk(emptySet(), ecdsaAnswers = false)!!.missedEcdsa)
        val plain = Place(Chain.CHANGE, 0, "a", 1)
        val ecdsa = Place(Chain.ECDSA_CHANGE, 0, "b", 1)
        val before = OtherWalletFunds(listOf(plain, ecdsa))
        val now = Place(Chain.CHANGE, 1, "c", 1)
        assertEquals(listOf(now, plain, ecdsa), OtherWalletFunds(listOf(now), isPartial = true).keeping(before).places)
        assertEquals(listOf(now, ecdsa), OtherWalletFunds(listOf(now), missedEcdsa = true).keeping(before).places)
        assertEquals(listOf(now), OtherWalletFunds(listOf(now)).keeping(before).places)
        // fresher news of the same address wins
        assertEquals(listOf(plain.copy(sompi = 5)), OtherWalletFunds(listOf(plain.copy(sompi = 5)), isPartial = true).keeping(OtherWalletFunds(listOf(plain))).places)
    }

    private val receive = known[0].third
    private val change = known[2].third

    @Test
    fun `specks aren't worth asking about, and ECDSA is only explained`() {
        val speck = OtherWalletFunds(listOf(Place(Chain.CHANGE, 0, change, OtherWalletFunds.LEAST_SOMPI)))
        assertTrue(speck.isNothing)
        val both = OtherWalletFunds(speck.places + Place(Chain.RECEIVE, 0, receive, 1) + Place(Chain.ECDSA_RECEIVE, 0, known[8].third, 100_000_000))
        assertEquals(2, both.movable.size)
        assertEquals(1, both.ecdsa.size)
        // the account's own address, in either network's form
        assertTrue(both.without(com.kachat.app.util.KaspaNetwork.reencode(receive, "kaspatest")).movable.isEmpty())
        assertEquals(both, both.without(null))
        assertEquals(both, Gson().fromJson(Gson().toJson(both), OtherWalletFunds::class.java))
    }

    private fun coin(address: String, n: Int, sompi: Long) =
        UtxoEntry(address, Outpoint("%064x".format(n), 0), UtxoData(sompi, ScriptPublicKey(KaspaAddress.getScriptPublicKey(address)), 1L, false))

    @Test
    fun `everything goes to one address, in as many sends as it takes`() {
        val grouped = mapOf(receive to (1..90).map { coin(receive, it, 100_000_000L + it) }, change to listOf(coin(change, 500, 900_000_000L), coin(change, 501, 100L)))
        val coins = OtherWalletMove.worthMoving(grouped, 0.0)
        // the coin that costs more than it holds stays; the largest is first
        assertEquals(91, coins.size)
        assertEquals(900_000_000L, coins.first().coin.utxoEntry.amount)
        val sends = OtherWalletMove.sends(coins, MultiSendPlanner.FRESH_SLOT_SCRIPT_LEN, 0.0)
        assertEquals(listOf(80, 11), sends.map { it.coins.size })
        for (send in sends) {
            assertEquals(0L, send.change)
            assertEquals(send.coins.sumOf { it.utxo.utxoEntry.amount }, send.amount + send.feeSompi)
        }
        // a busy network costs more, never over a tenth of what moves
        val busy = OtherWalletMove.sends(coins, MultiSendPlanner.FRESH_SLOT_SCRIPT_LEN, 500.0)
        assertTrue(busy[0].feeSompi > sends[0].feeSompi)
        assertTrue(busy.all { it.feeSompi <= it.coins.sumOf { c -> c.utxo.utxoEntry.amount } / 10 + 1 })
        // signed by each coin's own key
        val signers = mapOf(
            receive to MultiSendPlanner.Signer(keys.privateKey(Chain.RECEIVE, 0)!!, null),
            change to MultiSendPlanner.Signer(keys.privateKey(Chain.CHANGE, 0)!!, null),
        )
        val home = KaspaAddress.encode("kaspa", 8, ByteArray(32) { 7 })
        val transaction = MultiSendPlanner.build(sends[0], home, null, signers)
        assertEquals(1, transaction.outputs.size)
        assertEquals(80, transaction.inputs.size)
        transaction.inputs.forEachIndexed { index, input ->
            val spent = sends[0].coins[index]
            val hash = com.kachat.app.util.KaspaTransactionSigner.calculateSighash(
                transaction, index, spent.utxo.utxoEntry.amount, spent.utxo.utxoEntry.scriptPublicKey.scriptPublicKey,
            )
            val signature = input.signatureScript.substring(2, 130).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val publicKey = KaspaAddress.decode(spent.address).second
            assertTrue(com.kachat.app.util.Schnorr.verify(hash, signature, publicKey))
        }
    }

    @Test
    fun `too little to pay its own way isn't sent`() {
        assertTrue(OtherWalletMove.sends(listOf(OtherWalletMove.Held(change, coin(change, 1, 130_000L))), 35, 0.0).isEmpty())
    }

    @Test
    fun `a long list's tail is one row`() {
        val places = (0 until 15).map { Place(if (it % 2 == 0) Chain.RECEIVE else Chain.CHANGE, it, "kaspa:a$it", 10) }
        val rows = OtherWalletFinder.parties(places, places.associate { it.address to 10L })
        assertEquals(OtherWalletFinder.MOST_ROWS, rows.size)
        assertNull(rows.last().address)
        assertEquals("0.0000004", rows.last().detail!!.substringBefore(' '))
        assertEquals(12, OtherWalletFinder.parties(places.take(12), emptyMap()).count { it.address != null })
    }

    @Test
    fun `server addresses take https, and refuse http`() {
        val urls = ConnectionUrls(" indexer.example.com ", "", "HTTPS://names.example.com", "https://api.example.com")
        assertFalse(urls.hasCleartext)
        assertEquals(ConnectionUrls("https://indexer.example.com", "", "HTTPS://names.example.com", "https://api.example.com"), urls.normalized())
        assertTrue(urls.copy(push = " HTTP://push.example.com").hasCleartext)
    }
}
