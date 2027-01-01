package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.CovenantFixtures.KAS
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.explorer.ExplorerParsing
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaTransactionId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * Timed Vaults (contracts/vault.sil, vault_hold.sil, vault_safe.sil in the iPhone repository) against silverc's own output, byte
 * for byte, and the checks iOS 0c5a227d `WaitingPeriodSelfTest` makes. With KACHAT_VAULT_OUT set to a path, [writeForTheScriptEngine]
 * writes Android's own signed transactions for Kaspa's script engine to judge (scripts/vault_check there, which also tries
 * everything a thief could): `cargo run --release -- <silverc> <that path>`.
 */
class VaultTest {
    private val rule get() = chain[3]
    private val friend = KaspaAddress.encode(KaspaNetwork.hrp, 0x00, bytes(0x44))
    private val quantum = ContractSpend.address(KachatNames.Codec.p2shScript(byteArrayOf(0x51)))
    private fun coin(n: Int, kas: Long, script: ByteArray) = coin("%02x".format(n).repeat(32), 0, kas * KAS, script)
    private val coins get() = (1..9).map { coin(it, it * 10L, rule.lockingScript) }

    private fun held(started: RawTransaction): UtxoEntry =
        coin(KaspaTransactionId.compute(started), 0, started.outputs[0].amount, KachatNames.unhex(started.outputs[0].scriptPublicKey.scriptPublicKey))

    @Test
    fun `the scripts of every wait and the Safe Address are silverc's, byte for byte`() {
        // scripts/vault_check/compile.py's output
        val compiled = JsonParser.parseString(javaClass.classLoader!!.getResource("covenants/vault.silverc.json")!!.readText()).asJsonObject
        val tags = WaitingPeriod.tagsForTest
        val placeholderSafe = byteArrayOf(0xaa.toByte(), 0x20) + bytes(0x66) + byteArrayOf(0x87.toByte())
        // compile.py's Trusted Address: a key's address, 0x77...
        val placeholderTrusted = byteArrayOf(0x20) + bytes(0x77) + byteArrayOf(0xac.toByte())
        val placeholderSecret = bytes(0x44)
        var matches = 0
        for (wait in WaitingPeriod.CHOICES + WaitingPeriod.TEST_WAITS) {
            val one = WaitingPeriod(VaultID(0, 0, 0, wait), 0, bytes(0x22), bytes(0x55), placeholderSafe, bytes(0x33, 35), bytes(0x33), placeholderTrusted, placeholderSecret)
            val made = compiled.getAsJsonObject("$wait")
            assertEquals("rule $wait", made.get("rule").asString, KachatNames.hex(one.redeem))
            assertEquals("hold $wait", made.get("hold").asString, KachatNames.hex(one.holdRedeem))
            for (entry in listOf("start", "recover", "send", "hurry", "cancel", "escape", "back")) assertEquals(entry, made.get(entry).asString, KachatNames.hex(tags.getValue(entry)))
            matches += 1
        }
        assertEquals(10, matches)
        val safe = compiled.getAsJsonObject("safe")
        assertEquals(
            safe.get("script").asString,
            KachatNames.hex(WaitingPeriod.safeRedeem(bytes(0x99), bytes(0x88), WaitingPeriod.trustedHash(placeholderTrusted, placeholderSecret))),
        )
        assertEquals(safe.get("spend").asString, KachatNames.hex(tags.getValue("safeSpend")))
        assertEquals(safe.get("escape").asString, KachatNames.hex(tags.getValue("escape")))
    }

    @Test
    fun `the chain links, its keys are its own, and every part of a vault's number makes another`() {
        assertEquals(WaitingPeriod.CHAIN_LENGTH, chain.size)
        chain.zipWithNext().forEach { (one, after) -> assertTrue(one.next.contentEquals(after.lockingScript)) }
        assertEquals(chain.size, chain.map { KachatNames.hex(it.owner) }.toSet().size)
        assertTrue(chain.last().isLast)
        assertEquals(chain, runBlocking { WaitingPeriod.chain(root, vault, recoveryPublic, safePublic, trusted) })
        // another Recovery Phrase, or another Trusted Address, makes another vault
        val mine = chain.take(3).map { KachatNames.hex(it.lockingScript) }.toSet()
        val otherVault = runBlocking { WaitingPeriod.chain(root, vault, WaitingPeriod.publicKey(bytes(0x02))!!, safePublic, trusted, 3) }
        val otherTrusted = runBlocking { WaitingPeriod.chain(root, vault, recoveryPublic, safePublic, byteArrayOf(0x20) + bytes(0x56) + byteArrayOf(0xac.toByte()), 3) }
        assertTrue((otherVault + otherTrusted).none { KachatNames.hex(it.lockingScript) in mine })
        val owners = chain.take(3).map { KachatNames.hex(it.owner) }.toSet()
        for (other in others) {
            val made = runBlocking { WaitingPeriod.chain(root, other, recoveryPublic, safePublic, trusted, 3) }
            assertEquals(3, made.size)
            assertTrue(made.none { KachatNames.hex(it.owner) in owners })
        }
        assertEquals(864_000L, rule.waitScore)
    }

    @Test
    fun `the vault's number holds its parts`() {
        for (wait in WaitingPeriod.CHOICES + WaitingPeriod.TEST_WAITS + listOf(660, 2_591_940)) {
            for ((generation, slot, nonce) in listOf(Triple(0, 0, 0), Triple(0, 31, 127), Triple(1, 0, 64), Triple(31, 12, 1))) {
                val id = VaultID(generation, slot, nonce, wait)
                assertEquals(generation, id.generation)
                assertEquals(slot, id.slot)
                assertEquals(nonce, id.nonce)
                assertEquals(wait, id.wait)
                assertTrue(id.isValid)
                for (closed in listOf(false, true)) {
                    val amount = VaultMarker.amount(id, root, closed)
                    assertEquals(id, VaultMarker.vault(amount, root, generation, slot, closed))
                    assertNotEquals(id, VaultMarker.vault(amount, root, (generation + 1) % 32, slot, closed))
                }
            }
        }
        val places = (0 until VaultMarker.SLOTS).flatMap { slot -> listOf(false, true).mapNotNull { VaultMarker.address(root, 0, slot, it) } }
        val next = (0 until VaultMarker.SLOTS).flatMap { slot -> listOf(false, true).mapNotNull { VaultMarker.address(root, 1, slot, it) } }
        assertEquals(VaultMarker.SLOTS * 2, places.toSet().size)
        assertTrue(places.none { it in next })
        assertTrue(places.all { KaspaAddress.getScriptPublicKey(it).startsWith("aa") })
        assertNull(VaultMarker.vault(100_000_000L, root, 0, 0, false))
        assertNull(VaultMarker.vault(1_000L, root, 0, 0, true))
    }

    @Test
    fun `data coins bring the keys back, and nothing else reads as them`() {
        val otherRoot = CovenantKeys.root(ByteArray(64) { 0x08 })
        val kinds = listOf(trusted, KachatNames.Codec.p2shScript(byteArrayOf(0x51)), byteArrayOf(0x21, 0x02) + bytes(0x33) + byteArrayOf(0xab.toByte()))
        val addresses = (0 until VaultData.COINS).mapNotNull { VaultData.address(root, 0, it) }
        val nextData = (0 until VaultData.COINS).mapNotNull { VaultData.address(root, 1, it) }
        val markers = (0 until VaultMarker.SLOTS).flatMap { slot -> listOf(false, true).mapNotNull { VaultMarker.address(root, 0, slot, it) } }
        for (kind in kinds) {
            val made = keys.withTrusted(kind)
            val amounts = VaultData.encode(made, root, 0)!!
            val next = VaultData.encode(made, root, 1)!!
            val nudged = amounts.toMutableList().also { it[17] = it[17] + 1 }
            assertEquals(VaultData.COINS, amounts.size)
            assertTrue(amounts.all { it >= VaultData.BASE && it < VaultData.BASE + (1L shl 24) })
            assertEquals(made, VaultData.decode(amounts, root, 0))
            assertEquals(made, VaultData.decode(next, root, 1))
            assertNull(VaultData.decode(amounts, otherRoot, 0))
            assertNull(VaultData.decode(nudged, root, 0))
            assertNull(VaultData.decode(amounts.dropLast(1), root, 0))
            assertTrue(amounts.zip(next).count { it.first == it.second } < 3)
        }
        assertEquals(VaultData.COINS, addresses.toSet().size)
        assertTrue(addresses.none { it in markers || it in nextData })
        // a stranger's coins at a data address, older than K's own, never hide what they say; one K never wrote says nothing; a
        // later version is told from one that can't be read (audit 2026-12-16 V1, VA-6)
        val own = VaultData.encode(keys, root, 0)!!
        val crowded = own.map { listOf(it) }.toMutableList()
        for (index in listOf(0, 9, 34)) crowded[index] = listOf(VaultData.BASE + 5, VaultData.BASE + 77, own[index])
        val lost = crowded.toMutableList().also { it[9] = listOf(VaultData.BASE + 5) }
        fun plain(version: Int): ByteArray {
            val bytes = byteArrayOf(version.toByte()) + keys.recovery + keys.safe + byteArrayOf(keys.trusted.size.toByte()) + keys.trusted + ByteArray(35 - keys.trusted.size)
            return bytes + MessageDigest.getInstance("SHA-256").digest(bytes).copyOfRange(0, 4)
        }
        val change = plain(VaultData.VERSION).zip(plain(VaultData.VERSION + 1)).map { (a, b) -> (a.toInt() xor b.toInt()) and 0xff }
        val later = own.indices.map { index ->
            val mask = (change[3 * index].toLong() shl 16) or (change[3 * index + 1].toLong() shl 8) or change[3 * index + 2].toLong()
            listOf(VaultData.BASE + ((own[index] - VaultData.BASE) xor mask))
        }
        assertEquals(VaultData.Reading.Found(keys), VaultData.read(own.map { listOf(it) }, root, 0))
        assertEquals(VaultData.Reading.Found(keys), VaultData.read(crowded, root, 0))
        assertEquals(VaultData.Reading.Unreadable, VaultData.read(lost, root, 0))
        assertEquals(VaultData.Reading.Incomplete, VaultData.read(crowded.dropLast(1) + listOf(emptyList()), root, 0))
        assertEquals(VaultData.Reading.Newer, VaultData.read(later, root, 0))
    }

    @Test
    fun `the hold is the same whoever it's for, who it's for is read back, and the proof is the transaction's`() {
        for (to in listOf(friend, quantum)) {
            val started = rule.start(25 * KAS, to, coins, root)
            assertTrue(KachatNames.unhex(started.outputs[0].scriptPublicKey.scriptPublicKey).contentEquals(rule.holdScript))
            assertEquals(to.lowercase(), WaitingPeriod.recipient(KachatNames.unhex(started.payload!!)))
            assertFalse(KachatNames.hex(rule.holdRedeem).contains(KachatNames.hex(ContractSpend.script(to))))
            val proof = WaitingPeriod.proof(started)!!
            val whole = KaspaTransactionId.preimage(started)
            assertTrue(whole.copyOfRange(0, proof.size).contentEquals(proof))
        }
    }

    @Test
    fun `fees stay within what the contracts allow`() {
        val held = coin(50, 30L, rule.holdScript)
        val dear = rule.cancel(held, recoveryKey, feeRate = 1_000_000.0)
        assertEquals(held.utxoEntry.amount - WaitingPeriod.MAX_EXIT_FEE_SOMPI, dear.outputs[0].amount)
        assertEquals(held.utxoEntry.amount - WaitingPeriod.MAX_FEE_SOMPI, rule.back(held, chain[9], chain, root, feeRate = 1_000_000.0).outputs[0].amount)
        val busyStart = rule.start(25 * KAS, friend, coins, root, 1_000_000.0)
        assertEquals(WaitingPeriod.MAX_FEE_SOMPI, WaitingPeriodManager.fee(busyStart, coins))
        val busyHeld = held(busyStart)
        assertEquals(WaitingPeriod.MAX_FEE_SOMPI, WaitingPeriodManager.fee(rule.send(busyHeld, friend, WaitingPeriod.proof(busyStart)!!, 1_000_000.0), listOf(busyHeld)))
        assertEquals(WaitingPeriod.MAX_FEE_SOMPI, WaitingPeriodManager.fee(rule.move(coins, root, 1_000_000.0), coins))
        val paid = cases().filter { "escape" in it.first && "at the most" in it.first }.associate { (name, tx, spent) -> name to WaitingPeriodManager.fee(tx, spent) }
        assertEquals(
            mapOf(
                "escape, at the most it can pay" to 100_000_000L, "escape, a small vault at the most it can pay" to 10_000_000L,
                "escape, on hold, at the most it can pay" to 30_000_000L, "safe escape, at the most it can pay" to 40_000_000L,
            ), paid,
        )
        assertEquals(WaitingPeriod.MAX_FEE_SOMPI, WaitingPeriod.maxEscapeFeeSompi(0L))
        assertEquals(WaitingPeriod.MAX_EXIT_FEE_SOMPI, WaitingPeriod.maxEscapeFeeSompi(Long.MAX_VALUE))
        val tight = coin(60, 1L, rule.lockingScript)
        assertTrue(runCatching { rule.start(75_000_000L, friend, listOf(tight), root, 1_000_000.0) }.isFailure)
        assertEquals(4_000_000L, WaitingPeriod.priced(2_000_000L, 200.0, moving = 10_000_000_000L))
        assertEquals(2_000_000L, WaitingPeriod.priced(2_000_000L, 50.0, moving = 10_000_000_000L))
        assertEquals(2_000_000L, WaitingPeriod.priced(200_000L, 100_000.0, moving = 20_000_000L))
        assertEquals(200_000L, WaitingPeriod.priced(200_000L, Double.NaN, moving = 20_000_000L))
    }

    @Test
    fun `specks never stop the rest, and can't move alone`() {
        val speck = coin("ee".repeat(32), 0, 1_200_000L, rule.lockingScript)
        val beside = WaitingPeriodManager.split(listOf(coins[0], speck))
        assertTrue(runCatching { rule.recover(listOf(speck), recoveryKey) }.isFailure)
        assertTrue(WaitingPeriodManager.split(listOf(speck)).isEmpty())
        assertEquals(listOf(8), WaitingPeriodManager.split(coins.take(8) + speck).map { it.size })
        assertEquals(listOf(2), beside.map { it.size })
        assertTrue(beside.all { runCatching { rule.recover(it, recoveryKey) }.isSuccess && runCatching { rule.escape(it, root) }.isSuccess })
    }

    @Test
    fun `vault keys have names of their own on each network, gifts' and invites' don't`() {
        assertEquals("mainnet:vault:x", CovenantKeys.name("vault:x", mainnet = true))
        assertEquals("mainnet:inherit:x", CovenantKeys.name("inherit:x", mainnet = true))
        assertEquals("testnet4:vault:x", CovenantKeys.name("vault:x", mainnet = false))
        assertEquals("testnet2:inherit:x", CovenantKeys.name("inherit:x", mainnet = false))
        for (info in listOf("gift:1", "gift-testnet:1", "invite:keeper", "invite:link:a", "kachat-covenants-v1")) assertEquals(info, CovenantKeys.name(info, mainnet = true))
    }

    @Test
    fun `every rule's Safe Address is its own, and the phrase's keys meet at every place`() {
        val safes = chain.map { KachatNames.hex(it.safe) }.toSet()
        assertEquals(chain.size, safes.size)
        assertEquals(chain.size, chain.map { KachatNames.hex(it.recoveryHash) }.toSet().size)
        assertEquals(chain.size, chain.map { KachatNames.hex(it.holdScript) }.toSet().size)
        for (index in 0 until 200) {
            val at = WaitingPeriod.Place(vault, index)
            for ((what, key, shown) in listOf(Triple(WaitingPeriod.PhraseKey.SAFE, safeKey, safePublic), Triple(WaitingPeriod.PhraseKey.RECOVERY, recoveryKey, recoveryPublic))) {
                val private = WaitingPeriod.placePrivateKey(key, what, at)!!
                assertTrue(WaitingPeriod.publicKey(private)!!.contentEquals(WaitingPeriod.placePublicKey(shown, what, at)!!))
                assertFalse(WaitingPeriod.placePublicKey(shown, what, at)!!.contentEquals(shown))
            }
            assertTrue(chain[index].safe.contentEquals(WaitingPeriod.safeScript(safePublic, at, trusted, root)!!))
        }
        assertFalse(KachatNames.hex(chain[7].redeem).contains(KachatNames.hex(safePublic)))
        assertFalse(KachatNames.hex(chain[7].holdRedeem).contains(KachatNames.hex(recoveryPublic)))
    }

    @Test
    fun `what K refuses - amounts it can't send, and any key but the Recovery Phrase's to cancel or sweep`() {
        fun refused(amount: Long, coins: List<UtxoEntry>) = runCatching { rule.start(amount, friend, coins, root) }.isFailure
        val ownerKey = WaitingPeriod.spendKey(root, rule.vault, rule.index)
        val probe = coin(30, 10L, rule.lockingScript)
        assertTrue(refused(1_000_000L, coins))
        assertTrue(refused(9_990_000_000L, listOf(coins[8], coin(20, 10L, rule.lockingScript))))
        assertTrue(refused(50_000_000_000L, coins))
        assertTrue(refused(10 * KAS - 10_000_000L, listOf(coins[0])))
        assertTrue(runCatching { rule.recover(listOf(probe), ownerKey) }.isFailure)
        assertTrue(runCatching { rule.recover(listOf(probe), bytes(0x32)) }.isFailure)
        assertTrue(runCatching { rule.cancel(probe, ownerKey) }.isFailure)
        assertTrue(runCatching { rule.hurry(probe, friend, byteArrayOf(1), ownerKey) }.isFailure)
        assertTrue(runCatching { chain.last().back(probe, chain.last(), chain, root) }.isFailure)
        // never back to a rule the vault already left, nor to itself, nor into another vault (iOS 75f61141, 2026-12-21)
        assertTrue(runCatching { rule.back(probe, chain[2], chain, root) }.isFailure)
        assertTrue(runCatching { rule.back(probe, rule, chain, root) }.isFailure)
        val otherVault = runBlocking { WaitingPeriod.chain(root, vault, WaitingPeriod.publicKey(bytes(0x02))!!, safePublic, trusted, 5) }
        assertTrue(runCatching { rule.back(probe, otherVault[4], chain, root) }.isFailure)
        // every rule's tree holds exactly the rules after it
        for (at in listOf(0, 3, 500, 998, 999)) assertTrue(chain[at].ahead.contentEquals(WaitingPeriod.Ahead.of(chain, at).root))
        assertTrue(chain[999].ahead.contentEquals(WaitingPeriod.Ahead().root))
        // the cancel and the sweep pay the Safe Address; no script holds the recovery key or the safe key themselves
        val place = WaitingPeriod.Place(vault, rule.index)
        val safeScript = WaitingPeriod.safeScript(safePublic, place, trusted, root)!!
        assertEquals(listOf(KachatNames.hex(safeScript)), rule.recover(coins, recoveryKey).outputs.map { it.scriptPublicKey.scriptPublicKey })
        assertEquals(35, safeScript.size)
        assertEquals(0xaa.toByte(), safeScript[0])
        assertFalse(KachatNames.hex(rule.redeem).contains(KachatNames.hex(recoveryPublic)))
        assertFalse(KachatNames.hex(rule.redeem).contains(KachatNames.hex(safePublic)))
        assertFalse(KachatNames.hex(rule.holdRedeem).contains(KachatNames.hex(safePublic)))
        // every escape pays the Trusted Address alone
        assertEquals(listOf(KachatNames.hex(trusted)), rule.escape(coins, root).outputs.map { it.scriptPublicKey.scriptPublicKey })
        val safeCoins = (40..42).map { coin(it, 10L, rule.safe) }
        assertEquals(listOf(KachatNames.hex(trusted)), WaitingPeriod.escapeSafe(safeCoins, place, safePublic, trusted, root).outputs.map { it.scriptPublicKey.scriptPublicKey })
        assertEquals("That Recovery Phrase isn't this vault's.", WaitingPeriodException(WaitingPeriod.Failure.NOT_THIS_VAULT).message)
    }

    @Test
    fun `the chain's last address sends everything or nothing`() {
        val last = chain.last()
        val only = listOf(coin(1, 50L, last.lockingScript))
        assertEquals(WaitingPeriod.Failure.LAST_ADDRESS, (runCatching { last.start(10 * KAS, friend, only, root) }.exceptionOrNull() as WaitingPeriodException).failure)
        val most = last.start(null, friend, only, root)
        assertEquals(1, most.outputs.size)
        // the amount Max fills in, typed: everything too, the same transaction
        assertEquals(most.outputs.map { it.amount }, last.start(most.outputs[0].amount, friend, only, root).outputs.map { it.amount })
        assertTrue(runCatching { last.move(only, root) }.isFailure)
    }

    /** As `WaitingPeriodSelfTest` makes them, in its order. */
    private fun cases(): List<Triple<String, RawTransaction, List<UtxoEntry>>> {
        val made = ArrayList<Triple<String, RawTransaction, List<UtxoEntry>>>()
        fun add(name: String, tx: RawTransaction, coins: List<UtxoEntry>) { made += Triple(name, tx, coins) }
        for ((name, to) in listOf("a friend" to friend, "a script address" to quantum)) {
            val started = rule.start(25 * KAS, to, coins, root)
            add("start for $name", started, coins)
            val held = held(started)
            val proof = WaitingPeriod.proof(started)!!
            add("send to $name", rule.send(held, to, proof), listOf(held))
            add("hurry to $name, at once, by the Recovery Phrase", rule.hurry(held, to, proof, recoveryKey), listOf(held))
            add("cancel for $name, to the Safe Address", rule.cancel(held, recoveryKey), listOf(held))
            add("back into the vault's next address, for $name", rule.back(held, chain[4], chain, root), listOf(held))
            add("back straight to where the vault is now, for $name", rule.back(held, chain[640], chain, root), listOf(held))
            add("escape for $name, to the Trusted Address", rule.escapeHold(held, root), listOf(held))
        }
        add("start, all eight coins", rule.start(null, friend, coins, root), coins)
        add("start, several coins", rule.start(300 * KAS, friend, coins, root), coins)
        add("sweep, eight coins to the Safe Address", rule.recover(coins, recoveryKey), coins)
        add("sweep, one coin", rule.recover(listOf(coins[4]), recoveryKey), listOf(coins[4]))
        add("moved on, eight coins", rule.move(coins, root), coins)
        add("escape, eight coins to the Trusted Address", rule.escape(coins, root), coins)
        add("escape, one coin", rule.escape(listOf(coins[2]), root), listOf(coins[2]))
        // in a rush, up to the most the contracts let a spend pay (audit 2026-12-16 VA-8)
        val held = coin(50, 30L, rule.holdScript)
        add("cancel, at the most it can pay", rule.cancel(held, recoveryKey, 1_000_000.0), listOf(held))
        add("sweep, at the most it can pay", rule.recover(coins, recoveryKey, 1_000_000.0), coins)
        // an escape's depends on what moves: a hundredth, 0.1 KAS at least and 1 KAS at most (owner, 2026-12-31)
        val few = listOf(coin(51, 5L, rule.lockingScript))
        val escapePlace = WaitingPeriod.Place(vault, rule.index)
        val safeHeld = listOf(coin(52, 40L, WaitingPeriod.safeScript(safePublic, escapePlace, trusted, root)!!))
        add("escape, at the most it can pay", rule.escape(coins, root, 1_000_000.0), coins)
        add("escape, a small vault at the most it can pay", rule.escape(few, root, 1_000_000.0), few)
        add("escape, on hold, at the most it can pay", rule.escapeHold(held, root, 1_000_000.0), listOf(held))
        add("safe escape, at the most it can pay", WaitingPeriod.escapeSafe(safeHeld, escapePlace, safePublic, trusted, root, 1_000_000.0), safeHeld)
        // ordinary spends on a busy network, up to what the contracts let those pay (audit 2026-12-17 V5)
        val busyStart = rule.start(25 * KAS, friend, coins, root, 1_000_000.0)
        add("start, at the most it can pay", busyStart, coins)
        val busyHeld = held(busyStart)
        add("send, at the most it can pay", rule.send(busyHeld, friend, WaitingPeriod.proof(busyStart)!!, 1_000_000.0), listOf(busyHeld))
        add("moved on, at the most it can pay", rule.move(coins, root, 1_000_000.0), coins)
        add("start, on a busy network", rule.start(25 * KAS, friend, coins, root, 208.0), coins)
        // the least that can be left behind, whatever the fee
        val tight = coin(60, 1L, rule.lockingScript)
        add("start, leaving the least there can be", rule.start(70_000_000L, friend, listOf(tight), root, 1_000_000.0), listOf(tight))
        // a speck anyone can send beside the rest (VA-1)
        val speck = coin("ee".repeat(32), 0, 1_200_000L, rule.lockingScript)
        val beside = WaitingPeriodManager.split(listOf(coins[0], speck))
        add("sweep, a speck beside a coin", rule.recover(beside[0], recoveryKey), beside[0])
        // the Safe Address: the Recovery Phrase's key anywhere, the account's escape key to the Trusted Address only
        val safeCoins = (40..42).map { coin(it, 10L, rule.safe) }
        val place = WaitingPeriod.Place(vault, rule.index)
        add("safe, moved by the Recovery Phrase", WaitingPeriod.spendSafe(safeCoins, place, ContractSpend.script(friend), safeKey, trusted, root), safeCoins)
        add("safe escape, to the Trusted Address", WaitingPeriod.escapeSafe(safeCoins, place, safePublic, trusted, root), safeCoins)
        return made
    }

    @Test
    fun `what this phone did with a vault is known, and how far back the list is whole`() {
        val (one, since) = VaultSpends.noted(emptyMap(), 100L, listOf("AB", "ab:0"), 200L)
        assertEquals(mapOf("ab" to 200L, "ab:0" to 200L), one)
        assertEquals(100L, since)
        assertEquals(one, VaultSpends.decode(VaultSpends.encode(one)))
        assertTrue(VaultSpends.decode(null).isEmpty() && VaultSpends.decode("broken").isEmpty())
        val full = (0 until VaultSpends.LIMIT).associate { "t$it" to 1_000L + it }
        val (kept, whole) = VaultSpends.noted(full, 100L, listOf("new"), 9_999L)
        assertEquals(VaultSpends.LIMIT, kept.size)
        assertFalse("t0" in kept)
        assertEquals("nothing older than the oldest left is said", 1_001L, whole)
    }

    /** What histories and the Explorer make of each. */
    @Test
    fun `each is named by what it did`() {
        for ((name, transaction, _) in cases()) {
            val expected = when {
                name.startsWith("start") -> ExplorerTxKind.WAITING_HELD
                name.startsWith("send") || name.startsWith("hurry") -> ExplorerTxKind.WAITING_SENT
                name.startsWith("back") -> ExplorerTxKind.WAITING_BACK
                name.startsWith("cancel") || name.startsWith("sweep") -> ExplorerTxKind.WAITING_CANCELLED
                name.startsWith("escape") || name.startsWith("safe escape") -> ExplorerTxKind.WAITING_ESCAPED
                // a move out of the Safe Address by the Recovery Phrase is a payment like any other
                name.startsWith("safe,") -> null
                else -> ExplorerTxKind.WAITING_ADDED
            }
            val scripts = transaction.inputs.map { it.signatureScript }
            val kind = CovenantReader.kind(scripts, emptyList(), transaction.payload.orEmpty())
            assertEquals(name, expected, kind)
            if (expected != null) assertEquals(name, expected, ExplorerParsing.classify(transaction.payload, null, emptyList(), KaspaNetwork.Type.MAINNET, signatureScripts = scripts).first)
        }
    }

    @Test
    fun writeForTheScriptEngine() {
        val path = System.getenv("KACHAT_VAULT_OUT")
        assumeTrue(!path.isNullOrEmpty())
        val out = JsonObject().apply {
            add("cases", JsonArray().apply { cases().forEach { (name, tx, coins) -> add(CovenantFixtures.json(name, tx, coins)) } })
        }
        File(path!!).writeText(out.toString())
    }

    companion object {
        private val root = CovenantKeys.root(ByteArray(64) { 0x07 })
        private val recoveryKey = bytes(0x31)
        private val safeKey = bytes(0x41)
        private val recoveryPublic = WaitingPeriod.publicKey(recoveryKey)!!
        private val safePublic = WaitingPeriod.publicKey(safeKey)!!

        /** The Trusted Address: a KasSigner's, say (0x55... as a key). */
        private val trusted = byteArrayOf(0x20) + bytes(0x55) + byteArrayOf(0xac.toByte())
        private val keys = VaultRecovery.Keys(recoveryPublic, safePublic, trusted)
        private val vault = VaultID(2, 5, 77, 86_400)
        private val others = listOf(VaultID(1, 5, 77, 86_400), VaultID(2, 6, 77, 86_400), VaultID(2, 5, 78, 86_400), VaultID(2, 5, 77, 86_460))
        private lateinit var chain: List<WaitingPeriod>

        @BeforeClass
        @JvmStatic
        fun makeChain() {
            chain = runBlocking { WaitingPeriod.chain(root, vault, recoveryPublic, safePublic, trusted) }
        }
    }

    @Test
    fun `a backup paid by a regular address it empties is priced with its change on a quantum address, as the send builds it`() = runBlocking {
        // 2026-12-20: the Review priced the change as a regular address's, the send moved it to a fresh quantum one, a byte longer,
        // and paid 1,100 sompi more than the Review showed: refused every time
        val regular = byteArrayOf(0x20) + bytes(0x31) + byteArrayOf(0xac.toByte())
        val coins = listOf(coin(1, 40, regular))
        val fund = KachatNames.Codec.p2shScript(byteArrayOf(0x51))
        val sig = com.kachat.app.util.KaspaMass.SCHNORR_SIGNATURE_SCRIPT_LEN
        val amount = 13 * KAS
        fun built(changeScriptLen: Int, extra: Long) = com.kachat.app.util.KaspaUtxoSelector.selectUtxosAndCalculateFee(
            utxos = coins, amountSompi = amount, feeRateSompiPerGram = com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM,
            payloadBytes = null, recipientScriptLen = fund.size, changeScriptLen = changeScriptLen, extraFeeSompi = extra, signatureScriptSize = sig,
            allowNoChangeOutput = true,
        ).estimatedFee
        for (extra in listOf(0L, 150_000L)) {
            val priced = WaitingPeriodManager.payerFee(coins, false, fund.size, sig, amount, extra, listed = { coins }) { false }
            assertEquals("extra $extra", built(com.kachat.app.util.SendFeeModel.P2SH_SCRIPT_LEN, extra), priced)
            assertEquals(1_100L, priced - built(com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN, extra))
        }
        // one it doesn't empty keeps its change, on its own script
        val more = coins + coin(2, 40, regular)
        val kept = WaitingPeriodManager.payerFee(more, false, fund.size, sig, amount, 0L, listed = { more }) { false }
        assertEquals(com.kachat.app.util.KaspaUtxoSelector.selectUtxosAndCalculateFee(
            utxos = more, amountSompi = amount, feeRateSompiPerGram = com.kachat.app.util.KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM,
            payloadBytes = null, recipientScriptLen = fund.size, changeScriptLen = com.kachat.app.util.SendFeeModel.STANDARD_SCRIPT_LEN, signatureScriptSize = sig,
            allowNoChangeOutput = true,
        ).estimatedFee, kept)
    }
}
