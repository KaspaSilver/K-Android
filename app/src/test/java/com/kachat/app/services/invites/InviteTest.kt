package com.kachat.app.services.invites

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.kachat.app.services.Outpoint
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.ScriptPublicKey
import com.kachat.app.services.UtxoData
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.ContractSpend
import com.kachat.app.services.covenants.CovenantKeys
import com.kachat.app.services.covenants.CovenantReader
import com.kachat.app.services.covenants.KaspaGiftLink
import com.kachat.app.services.covenants.OwnCovenants
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.Budgets
import com.kachat.app.services.kachatnames.BudgetRole
import com.kachat.app.services.kachatnames.Builder
import com.kachat.app.services.kachatnames.Env
import com.kachat.app.services.kachatnames.Event
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.services.kachatnames.Manifest
import com.kachat.app.services.kachatnames.NameFields
import com.kachat.app.services.kachatnames.NameRecord
import com.kachat.app.services.kachatnames.Plan
import com.kachat.app.services.kachatnames.Tx
import com.kachat.app.services.kachatnames.Utxo
import com.kachat.app.ui.screens.KaChatLink
import com.kachat.app.ui.screens.KaChatLinkRef
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaTransactionId
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.Schnorr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Invites (iOS 7e0a520b): every transaction the iPhone's `InviteSelfTest` builds and signs, with the same keys, coins
 * and numbers, checked here as far as Kotlin can; with KACHAT_INVITE_OUT set to a path, [writeForTheScriptEngine] writes
 * them in the shape the iPhone repository's scripts/invite_check reads, for Kaspa's own script engine to judge.
 */
class InviteTest {
    private val networks = listOf("mainnet" to InviteContracts.mainnet, "testnet-10" to InviteContracts.testnet)
    private val keys = (1..4).map { n -> ByteArray(32) { n.toByte() } }
    private val publicKeys = keys.map { Schnorr.publicKeyXOnly(it) }
    private val ownerKey = keys[0]
    private val owner = publicKeys[0]
    private val keeper = publicKeys[1]
    private val linkKey = keys[2]

    /** The app runs on mainnet in these tests, as the iPhone's self test does. */
    private val friend = KaspaAddress.encode(KachatNamesService.addressPrefix, 0x00, publicKeys[3])

    private fun daa(c: InviteContracts) = c.clockDaa + 200_000_000L
    private fun now(c: InviteContracts) = c.clockMs + 20_000_000_000L

    private fun manifest(network: String): Manifest = Manifest.decode(File("src/main/assets/${Manifest.assetName(network)}").readBytes())

    private val alice = NameFields(
        key = KachatNames.blake3("alice".toByteArray(Charsets.UTF_8)), paddedName = KachatNames.Codec.padded("alice"), owner = owner,
        price = 0L, periodStart = 0L, expiresAt = 0L,
    )

    private fun fields(c: InviteContracts) = NameFields(alice.key, alice.paddedName, owner, 0L, now(c), now(c) + 4_000_000_000_000L)

    // The invites out of the pot

    private class Taken(val name: String, val plan: Plan, val tx: Tx, val count: Int, val potSompi: Long, val nameCoin: Utxo)

    private fun taken(network: String, c: InviteContracts): List<Taken> {
        val manifest = manifest(network)
        val builder = Builder(manifest)
        val fields = fields(c)
        val daa = daa(c)
        return listOf(1 to 60_000_000L, 3 to 10_000_000_000L, 5 to 10_000_000_000L).map { (count, potSompi) ->
            val age = count.toLong() * c.week + 50
            val name = Utxo(
                com.kachat.app.services.kachatnames.Outpoint(ByteArray(32) { 0xa1.toByte() }, 0),
                com.kachat.app.services.kachatnames.UtxoEntry(
                    amount = manifest.params.bond, script = manifest.name.script(fields.encoded), blockDaaScore = daa - age,
                    covenantId = manifest.registryCovenantId,
                ),
            )
            val pot = Utxo(
                com.kachat.app.services.kachatnames.Outpoint(ByteArray(32) { 0xa2.toByte() }, 1),
                com.kachat.app.services.kachatnames.UtxoEntry(amount = potSompi, script = c.potScript, blockDaaScore = 1_000L),
            )
            val env = Env(
                me = owner, blockDaa = daa, blockTimeMs = now(c), wallMs = now(c), feerate = if (count == 5) 5_000.0 else 100.0,
                budgets = Budgets.recommended(manifest.registryVersion),
            )
            val plan = builder.invite(env, NameRecord(fields, manifest.params.bond, name), pot, count, keeper, c)
            val tx = KachatNamesService.sign(plan, ownerKey, owner)
            Taken("$network: $count out of the pot", plan, tx, count, potSompi, name)
        }
    }

    @Test
    fun `invites out of the pot are as MESSAGING md says`() {
        for ((network, c) in networks) {
            val manifest = manifest(network)
            for (t in taken(network, c)) {
                val tx = t.tx
                assertEquals(t.name, 1, tx.version)
                assertEquals(t.name, 2, tx.inputs.size)
                assertEquals(t.name, 3, tx.outputs.size)
                // input 0 the username, by transfer to its own owner; the next the pot's coin
                assertTrue(t.name, tx.inputs[0].outpoint == t.nameCoin.outpoint)
                assertEquals(t.name, 12, tx.inputs[0].computeBudget)
                assertEquals(t.name, 7, tx.inputs[1].computeBudget)
                assertEquals(t.name, 7, Budgets.RECOMMENDED[BudgetRole.POT_INVITE])
                assertEquals(t.name, listOf(0L, 0L), tx.inputs.map { it.sequence })
                // the same username, count x 20,800,000 in the keeper's book, the rest of the pot's coin
                assertEquals(t.name, manifest.params.bond, tx.outputs[0].value)
                assertTrue(t.name, tx.outputs[0].script.contentEquals(manifest.name.script(fields(c).encoded)))
                assertTrue(t.name, tx.outputs[0].covenant?.covenantId.contentEquals(manifest.registryCovenantId))
                assertEquals(t.name, t.count * InviteContracts.AMOUNT, tx.outputs[1].value)
                assertTrue(t.name, tx.outputs[1].script.contentEquals(c.bookScript(keeper)))
                assertNull(t.name, tx.outputs[1].covenant)
                assertTrue(t.name, tx.outputs[2].script.contentEquals(c.potScript))
                assertNull(t.name, tx.outputs[2].covenant)
                // the network fee comes out of the pot, up to 0.03 KAS
                val fee = t.potSompi - t.count * InviteContracts.AMOUNT - tx.outputs[2].value
                assertEquals(t.name, t.plan.networkFee, fee)
                assertTrue(t.name, fee in 1..InviteContracts.MAX_INVITE_FEE)
                assertTrue(t.name, tx.outputs[2].value >= InviteContracts.LEAST_POT_COIN)
                // lock time = that coin's score + count weeks; the username transaction's payload
                assertEquals(t.name, t.nameCoin.entry.blockDaaScore + t.count * c.week, tx.lockTime)
                assertEquals(t.name, "kchat:1:name:transfer:alice", String(tx.payload, Charsets.UTF_8))
                assertTrue(t.name, tx.storageMass > 0L)
                // count, keeper, the username's input; then the tag and the pot
                val pot = KachatNames.hex(tx.inputs[1].signatureScript)
                val pushed = "%02x".format(0x50 + t.count) + "20" + KachatNames.hex(keeper) + "00" + "04" + KachatNames.hex(InviteContracts.Tag.invite) + "4d"
                assertTrue(t.name, pot.startsWith(pushed))
                assertTrue(t.name, pot.endsWith(KachatNames.hex(c.pot)))
                // signed by the owner
                val sighash = t.plan.unsignedTx.sighash(0, t.plan.entries)
                assertTrue(t.name, Schnorr.verify(sighash, tx.inputs[0].signatureScript.copyOfRange(34, 98), owner))
                assertEquals(t.name, ExplorerTxKind.INVITE_MADE, kind(tx.inputs.map { KachatNames.hex(it.signatureScript) }, ""))
            }
            // too soon by a block, the wrong pot, a listed name, more than five: refused
            val builder = Builder(manifest)
            val record = taken(network, c)[0]
            fun tryInvite(count: Int = 1, blockDaa: Long = daa(c), pot: Utxo = record.plan.inputs[1].utxo, fields: NameFields = fields(c)) = runCatching {
                val env = Env(me = owner, blockDaa = blockDaa, blockTimeMs = now(c), wallMs = now(c), budgets = Budgets.recommended(manifest.registryVersion))
                builder.invite(env, NameRecord(fields, manifest.params.bond, record.nameCoin), pot, count, keeper, c)
            }
            assertTrue(tryInvite().isSuccess)
            assertTrue(tryInvite(blockDaa = record.nameCoin.entry.blockDaaScore + c.week).isFailure)
            assertTrue(tryInvite(count = 6).isFailure)
            assertTrue(tryInvite(count = 0).isFailure)
            assertTrue(tryInvite(fields = fields(c).withPrice(1L)).isFailure)
            val other = (if (c === InviteContracts.mainnet) InviteContracts.testnet else InviteContracts.mainnet)
            val wrongPot = Utxo(record.plan.inputs[1].utxo.outpoint, com.kachat.app.services.kachatnames.UtxoEntry(60_000_000L, script = other.potScript, blockDaaScore = 1_000L))
            assertTrue(tryInvite(pot = wrongPot).isFailure)
            val smallPot = Utxo(
                record.plan.inputs[1].utxo.outpoint,
                com.kachat.app.services.kachatnames.UtxoEntry(InviteContracts.AMOUNT + InviteContracts.LEAST_POT_COIN + InviteContracts.MAX_INVITE_FEE - 1, script = c.potScript, blockDaaScore = 1_000L),
            )
            assertTrue(tryInvite(pot = smallPot).isFailure)
        }
    }

    // The rest, all of them small and version 0

    private fun coin(c: InviteContracts, script: ByteArray, amount: Long, age: Long, index: Int = 0) = UtxoEntry(
        address = "",
        outpoint = Outpoint("b7".repeat(32), index),
        utxoEntry = UtxoData(amount = amount, scriptPublicKey = ScriptPublicKey(KachatNames.hex(script)), blockDaaScore = daa(c) - age, isCoinbase = false),
    )

    private class Case(val name: String, val coins: List<UtxoEntry>, val tx: RawTransaction)

    private fun cases(network: String, c: InviteContracts): List<Case> {
        val book = c.bookScript(keeper)
        val link = c.linkScript(publicKeys[2])
        val five = coin(c, book, 5 * InviteContracts.AMOUNT, age = 5)
        val one = coin(c, book, InviteContracts.AMOUNT, age = 5)
        val behind = coin(c, link, InviteContracts.LINK_AMOUNT, age = 5)
        val oldLink = coin(c, link, InviteContracts.LINK_AMOUNT, age = c.linkBack + 1)
        val oldBook = coin(c, book, 3 * InviteContracts.AMOUNT, age = c.bookBack + 1)
        val small = (0 until 8).map { coin(c, c.potScript, 20_000_000L + it, age = 100, index = it) }
        return listOf(
            Case("$network: a link, five saved", listOf(five), c.make(five, publicKeys[2], keys[1])),
            Case("$network: a link, the last one", listOf(one), c.make(one, publicKeys[2], keys[1])),
            Case("$network: opened", listOf(behind), c.open(listOf(behind), linkKey, friend)),
            Case("$network: a link goes back", listOf(oldLink), c.linkGoesBack(oldLink, publicKeys[2])),
            Case("$network: saved ones go back", listOf(oldBook), c.bookGoesBack(oldBook, keeper)),
            Case("$network: two pot coins", small.take(2), c.merge(small.take(2))),
            Case("$network: eight pot coins", small, c.merge(small)),
        )
    }

    private fun fee(case: Case): Long = ContractSpend.total(case.coins) - case.tx.outputs.sumOf { it.amount }

    @Test
    fun `the book, the link and the pot's own spends are as MESSAGING md says`() {
        for ((network, c) in networks) {
            val all = cases(network, c)
            val book = KachatNames.hex(c.bookScript(keeper))
            val link = KachatNames.hex(c.linkScript(publicKeys[2]))
            val pot = KachatNames.hex(c.potScript)
            for (case in all) {
                assertEquals(case.name, 0, case.tx.version)
                assertEquals(case.name, 0L, case.tx.lockTime)
                assertTrue(case.name, case.tx.payload.isNullOrEmpty())
                assertEquals(case.name, case.coins.size, case.tx.inputs.size)
            }
            val (five, last, opened, linkBack, bookBack, two, eight) = all
            // output 0 is 20,400,000 to the link's contract, output 1 the rest to the book (none for the last one)
            assertEquals(listOf(InviteContracts.LINK_AMOUNT to link, 4 * InviteContracts.AMOUNT to book), five.tx.outputs.map { it.amount to it.scriptPublicKey.scriptPublicKey })
            assertEquals(listOf(InviteContracts.LINK_AMOUNT to link), last.tx.outputs.map { it.amount to it.scriptPublicKey.scriptPublicKey })
            assertEquals(InviteContracts.AMOUNT - InviteContracts.LINK_AMOUNT, fee(five))
            assertEquals(InviteContracts.AMOUNT - InviteContracts.LINK_AMOUNT, fee(last))
            // one signature operation, the link pushed first
            for (made in listOf(five, last)) {
                val input = made.tx.inputs.single()
                assertEquals(1, input.sigOpCount)
                assertEquals(0L, input.sequence)
                assertTrue(input.signatureScript.startsWith("20" + KachatNames.hex(publicKeys[2]) + "41"))
                assertSigned(made, keeper, c.bookScript(keeper), at = 66)
            }
            // whoever opens it gets 0.2 KAS at least: the rest is the network's
            assertEquals(listOf(InviteContracts.GIVEN_SOMPI to KachatNames.hex(KachatNames.Codec.p2pkScript(publicKeys[3]))), opened.tx.outputs.map { it.amount to it.scriptPublicKey.scriptPublicKey })
            assertEquals(1, opened.tx.inputs.single().sigOpCount)
            assertSigned(opened, publicKeys[2], c.linkScript(publicKeys[2]), at = 0)
            // back to the pot by anyone, with the age as the input's sequence, no signature
            for ((back, age) in listOf(linkBack to c.linkBack, bookBack to c.bookBack)) {
                val input = back.tx.inputs.single()
                assertEquals(back.name, age, input.sequence)
                assertEquals(back.name, 0, input.sigOpCount)
                assertEquals(back.name, pot, back.tx.outputs.single().scriptPublicKey.scriptPublicKey)
                assertTrue(back.name, fee(back) in 1..InviteContracts.MAX_BACK_FEE)
                assertTrue(back.name, input.signatureScript.startsWith("04" + KachatNames.hex(InviteContracts.Tag.linkBack)))
            }
            // pot coins together, by anyone
            for (merge in listOf(two, eight)) {
                assertEquals(pot, merge.tx.outputs.single().scriptPublicKey.scriptPublicKey)
                assertTrue(merge.name, fee(merge) in 1..merge.coins.size * InviteContracts.MERGE_FEE_PER_COIN)
                assertTrue(merge.tx.inputs.all { it.sigOpCount == 0 && it.sequence == 0L && it.signatureScript.startsWith("04" + KachatNames.hex(InviteContracts.Tag.merge)) })
            }
        }
    }

    private operator fun <T> List<T>.component6(): T = this[5]
    private operator fun <T> List<T>.component7(): T = this[6]

    /** `41 <signature> 01` after the arguments, then `04 <tag>` and the script; a signature that checks. */
    private fun assertSigned(case: Case, key: ByteArray, lockingScript: ByteArray, at: Int) {
        case.tx.inputs.forEachIndexed { i, input ->
            val script = input.signatureScript
            assertEquals(case.name, "41", script.substring(at, at + 2))
            val sighash = KaspaTransactionSigner.calculateSighash(case.tx, i, case.coins[i].utxoEntry.amount, KachatNames.hex(lockingScript))
            assertTrue(case.name, Schnorr.verify(sighash, KachatNames.unhex(script.substring(at + 2, at + 130)), key))
            assertEquals(case.name, "01", script.substring(at + 130, at + 132))
        }
    }

    // What histories and the Explorer make of each

    private fun kind(signatureScripts: List<String>, to: String): ExplorerTxKind? =
        CovenantReader.kind(signatureScripts, if (to.isEmpty()) emptyList() else listOf(to), "")

    private fun kind(tx: RawTransaction, to: String) = kind(tx.inputs.map { it.signatureScript }, to)

    @Test
    fun `every invite transaction is named by what it did`() {
        for ((network, c) in networks) {
            val pot = KachatNamesService.p2shAddress(c.potScript)!!
            val all = cases(network, c)
            assertEquals(ExplorerTxKind.INVITE_MADE, kind(all[0].tx, ""))
            assertEquals(ExplorerTxKind.INVITE_OPENED, kind(all[2].tx, friend))
            // cancelled by whoever made it: opened to the pot
            assertEquals(ExplorerTxKind.INVITE_RETURNED, kind(all[2].tx, pot))
            assertEquals(ExplorerTxKind.INVITE_RETURNED, kind(all[3].tx, pot))
            assertEquals(ExplorerTxKind.INVITE_RETURNED, kind(all[4].tx, pot))
            assertEquals(ExplorerTxKind.INVITE_ADDED, kind(all[6].tx, pot))
            assertEquals(ExplorerTxKind.INVITE_MADE, CovenantReader.funding(all[2].tx.inputs[0].signatureScript))
            // every script of theirs is long enough to be read
            assertTrue(all.all { case -> case.tx.inputs.all { CovenantReader.isLong(it.signatureScript) } })
            // what they are, from the scripts alone
            assertEquals(c to InviteContracts.Move.MADE, InviteContracts.move(c.pot, InviteContracts.Tag.invite))
            assertEquals(c to InviteContracts.Move.MERGED, InviteContracts.move(c.pot, InviteContracts.Tag.merge))
            assertNull(InviteContracts.move(c.pot, InviteContracts.Tag.open))
            assertEquals(c to InviteContracts.Move.OPENED, InviteContracts.move(c.linkRedeem(publicKeys[2]), InviteContracts.Tag.open))
            assertEquals(c to InviteContracts.Move.RETURNED, InviteContracts.move(c.linkRedeem(publicKeys[2]), InviteContracts.Tag.linkBack))
            assertEquals(c to InviteContracts.Move.MADE, InviteContracts.move(c.bookRedeem(keeper), InviteContracts.Tag.make))
            assertEquals(c to InviteContracts.Move.RETURNED, InviteContracts.move(c.bookRedeem(keeper), InviteContracts.Tag.bookBack))
            assertNull(InviteContracts.move(c.bookRedeem(keeper).also { it[40] = (it[40] + 1).toByte() }, InviteContracts.Tag.make))
            // one byte of the tag changed: nothing
            assertNull(kind(all[2].tx.inputs.map { it.signatureScript.replace("04" + KachatNames.hex(InviteContracts.Tag.open), "0400000000") }, friend))
        }
        // a send to the pot is known by its address, whoever sent it
        val pot = KachatNamesService.p2shAddress(InviteContracts.current.potScript)!!
        try {
            OwnCovenants.setInvites(pot)
            assertEquals(ExplorerTxKind.INVITE_ADDED, OwnCovenants.kind(listOf("kaspa:qme", pot.uppercase())))
            assertNull(OwnCovenants.kind(listOf("kaspa:qme")))
        } finally {
            OwnCovenants.setInvites(null)
        }
    }

    @Test
    fun `a username sent to its own owner is invites being made`() {
        assertTrue(Event(txId = "a", op = "transfer", from = "ab", to = "ab").isInvite)
        assertFalse(Event(txId = "a", op = "transfer", from = "ab", to = "cd").isInvite)
        assertFalse(Event(txId = "a", op = "transfer", from = null, to = null).isInvite)
        assertFalse(Event(txId = "a", op = "list", from = "ab", to = "ab").isInvite)
    }

    // The rules a count follows (iOS InviteSelfTest's `rules`)

    @Test
    fun `a username earns one a week, up to five, while it's paid for`() {
        for ((_, c) in networks) {
            val daa = daa(c)
            val now = now(c)
            assertEquals(0, c.earned(daa - c.week, daa, 0L, now))
            assertEquals(1, c.earned(daa - c.week - 1, daa, 0L, now))
            assertEquals(5, c.earned(daa - 50 * c.week, daa, 0L, now))
            assertEquals(0, c.earned(daa - 50 * c.week, daa, 1L, now))
            assertEquals(0, c.earned(daa - c.week - 1, daa, 0L, now - 2 * c.week * 100))
            assertEquals(0, c.earned(daa, daa, 0L, now))
            // five years of blocks on, the pot asks for no expiry any more
            assertTrue(c.isPaid(c.clockDaa + InviteContracts.FAR + 1, 0L))
        }
        assertEquals(InviteContracts.AMOUNT + InviteContracts.LEAST_POT_COIN + InviteContracts.MAX_INVITE_FEE, InviteManager.need(1))
        assertEquals(5 * InviteContracts.AMOUNT + 33_000_000L, InviteManager.need(5))
    }

    // What the contracts are: their addresses come from these bytes

    @Test
    fun `the pots are the iPhone's, byte for byte`() {
        val hashes = mapOf(
            InviteContracts.mainnet to "72b17b583f68ddc838dcb0b17919cd3553022a9f398a096f79ebe273928f2a3e",
            InviteContracts.testnet to "15f0d01572b1b70ddc109ecd075d66b46cd21ed71c86f138d907a952964bad2b",
        )
        for ((c, hash) in hashes) {
            assertEquals(hash, KachatNames.hex(KachatNames.blake2b256(c.pot)))
            assertEquals("aa20${hash}87", KachatNames.hex(c.potScript))
            assertEquals(KaspaAddress.encode(KachatNamesService.addressPrefix, 0x08, KachatNames.unhex(hash)), KachatNamesService.p2shAddress(c.potScript))
            // each script is head, whose it is, 0x25, the pot with its version, tail
            val book = c.bookRedeem(keeper)
            assertEquals(KachatNames.hex(c.bookHead + keeper + byteArrayOf(0x25) + byteArrayOf(0, 0) + c.potScript + c.bookTail), KachatNames.hex(book))
            // the pot holds the book, and the book the link, around their keys
            assertTrue(KachatNames.hex(c.pot).contains(KachatNames.hex(c.bookTail)))
            assertTrue(KachatNames.hex(c.bookTail).contains(KachatNames.hex(c.linkTail)))
            assertTrue(KachatNames.hex(c.pot).contains(c.registryCovenantId))
        }
        assertEquals(1_805, InviteContracts.mainnet.pot.size)
        assertEquals(1_802, InviteContracts.testnet.pot.size)
        assertEquals("1283f749506c454488a6b7264197658ed1c12051f1887905c4396243a89fbfa2", InviteContracts.testnet.registryCovenantId)
        assertEquals("348bd2c81170f267a2a7039cbf3a6f275e80b189d6c956183ea73ff3ffde75a4", InviteContracts.mainnet.registryCovenantId)
        assertEquals(KaspaNetwork.Type.MAINNET, KaspaNetwork.launch)
        assertTrue(InviteContracts.current === InviteContracts.mainnet)
    }

    // The link

    /** RFC 5869 with no salt, written out here so CovenantKeys' own isn't what checks it. */
    private fun hkdf(key: ByteArray, info: String, count: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(ByteArray(32), "HmacSHA256"))
        val prk = mac.doFinal(key)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        var block = ByteArray(0)
        val out = java.io.ByteArrayOutputStream()
        var i = 1
        while (out.size() < count) {
            mac.update(block)
            mac.update(info.toByteArray(Charsets.UTF_8))
            mac.update(byteArrayOf(i.toByte()))
            block = mac.doFinal()
            out.write(block)
            i++
        }
        return out.toByteArray().copyOf(count)
    }

    private val root = ByteArray(32) { 7 }
    private val inviter = ByteArray(32) { 9 }

    @Test
    fun `a link's keys come from the words and the coin`() {
        val link = InviteLink.of(root, "ab:1", inviter)!!
        val secret = hkdf(root, "invite:link:ab:1", 16)
        assertTrue(secret.contentEquals(link.secret))
        assertTrue(hkdf(secret + inviter, "kachat-invite-claim-v1", 32).contentEquals(link.claimKey))
        assertTrue(Schnorr.publicKeyXOnly(link.claimKey).contentEquals(link.key))
        assertTrue(CovenantKeys.derive(root, "invite:keeper", 32).contentEquals(hkdf(root, "invite:keeper", 32)))
        assertEquals(KaspaAddress.encode("kaspa", 0x00, inviter), link.inviterAddress)
        assertEquals(KachatNamesService.p2shAddress(InviteContracts.current.linkScript(link.key)), link.address)
        // who it's from has a part in it
        assertNotEquals(link.address, InviteLink.of(link.secret, ByteArray(32) { 8 })!!.address)
        assertNull(InviteLink.of(ByteArray(15), inviter))
        assertNull(InviteLink.of(ByteArray(16), ByteArray(31)))
    }

    @Test
    fun `a link is read back from its text alone, and a gift's isn't one`() {
        val link = InviteLink.of(root, "ab:1", inviter)!!
        val text = link.url
        val code = text.substringAfter('#')
        assertTrue(text.startsWith("https://share.kdigitalfreedom.app/gift/open#"))
        // 03 (mainnet), secret, inviter
        val bytes = java.util.Base64.getUrlDecoder().decode(code)
        assertTrue((byteArrayOf(3) + link.secret + inviter).contentEquals(bytes))
        assertFalse(code.contains('='))
        val read = (KaChatLink.findFirst("Join me: $text .")?.ref as? KaChatLinkRef.Invite)?.link
        assertEquals(link, read)
        assertTrue(link.claimKey.contentEquals(read!!.claimKey))
        assertEquals(KaChatLinkRef.Invite(link), KaChatLink.parse(text))
        assertNotEquals(link, InviteLink.of(root, "ab:2", inviter))
        assertTrue(InviteLink.isIn(text))
        assertTrue(KaspaGiftLink.isIn(text))
        val gift = KaspaGiftLink.own(root, Schnorr.publicKeyXOnly(inviter), 1_800_000_000_000L)!!
        assertFalse(InviteLink.isIn(gift.url))
        assertTrue(KaChatLink.parse(gift.url) is KaChatLinkRef.Gift)
        assertNull(InviteLink.fromCode("abc"))
        assertNull(KaspaGiftLink.fromCode(code))
        assertNull(InviteLink.fromCode(gift.url.substringAfter('#')))
        // the other network's: its first byte is 4
        val testnet = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(4) + link.secret + inviter)
        assertNull(InviteLink.fromCode(testnet))
        assertTrue(testnet.startsWith("B"))
        assertTrue(InviteLink.isIn("x/gift/open#$testnet"))
        assertFalse(InviteLink.isIn("x/gift/open#A"))
        // never printed by accident
        assertFalse("$link".contains(code))
        assertFalse(KaChatLinkRef.Invite(link).toString().contains(code))
        assertNotNull(InviteLink.fromCode(code))
    }

    @Test
    fun `made links are kept as they were`() {
        val all = listOf(
            InviteManager.Made(coin = "ab:1", address = "kaspa:p1", createdAt = 5L, txId = "t", checks = 1),
            InviteManager.Made(coin = "ab:2", address = "kaspa:p2", createdAt = 6L),
        )
        assertEquals(all, InviteManager.decodeMade(InviteManager.encodeMade(all)))
        assertEquals(emptyList<InviteManager.Made>(), InviteManager.decodeMade("broken"))
        assertEquals(listOf("invites_made_kaspa:q", "invites_made_kaspa:q_unreadable", "invites_over_kaspa:q", "invites_opened_kaspa:q", "invites_looked_kaspa:q", "invites_tried_kaspa:q", "invites_book_seen_kaspa:q"), InviteManager.keys("KASPA:Q"))
    }

    // For Kaspa's own script engine

    @Test
    fun writeForTheScriptEngine() {
        val path = System.getenv("KACHAT_INVITE_OUT")
        org.junit.Assume.assumeTrue(!path.isNullOrEmpty())
        val out = JsonArray()
        for ((network, c) in networks) {
            for (t in taken(network, c)) {
                val tx = t.tx
                out.add(JsonObject().apply {
                    addProperty("name", t.name)
                    addProperty("network", network)
                    addProperty("daa", daa(c))
                    addProperty("time", now(c))
                    addProperty("version", 1)
                    addProperty("lockTime", tx.lockTime)
                    addProperty("id", tx.idHex)
                    addProperty("mass", tx.storageMass)
                    addProperty("payload", KachatNames.hex(tx.payload))
                    add("inputs", JsonArray().apply {
                        tx.inputs.zip(t.plan.entries).forEach { (i, e) ->
                            add(JsonObject().apply {
                                addProperty("txId", KachatNames.hex(i.outpoint.txid))
                                addProperty("index", i.outpoint.index)
                                addProperty("sequence", i.sequence)
                                addProperty("budget", i.computeBudget)
                                addProperty("signatureScript", KachatNames.hex(i.signatureScript))
                                addProperty("amount", e.amount)
                                addProperty("script", KachatNames.hex(e.script))
                                addProperty("coinDaa", e.blockDaaScore)
                                addProperty("covenant", e.covenantId?.let { KachatNames.hex(it) } ?: "")
                            })
                        }
                    })
                    add("outputs", JsonArray().apply {
                        tx.outputs.forEach { o ->
                            add(JsonObject().apply {
                                addProperty("value", o.value)
                                addProperty("script", KachatNames.hex(o.script))
                                addProperty("covenant", o.covenant?.let { KachatNames.hex(it.covenantId) } ?: "")
                                addProperty("by", o.covenant?.authorizingInput ?: 0)
                            })
                        }
                    })
                })
            }
            for (case in cases(network, c)) {
                out.add(JsonObject().apply {
                    addProperty("name", case.name)
                    addProperty("network", network)
                    addProperty("daa", daa(c))
                    addProperty("time", now(c))
                    addProperty("version", 0)
                    addProperty("lockTime", case.tx.lockTime)
                    addProperty("id", KaspaTransactionId.compute(case.tx))
                    addProperty("mass", 0)
                    addProperty("payload", "")
                    add("inputs", JsonArray().apply {
                        case.tx.inputs.zip(case.coins).forEach { (i, e) ->
                            add(JsonObject().apply {
                                addProperty("txId", i.previousOutpoint.transactionId)
                                addProperty("index", i.previousOutpoint.index)
                                addProperty("sequence", i.sequence)
                                addProperty("sigOps", i.sigOpCount)
                                addProperty("signatureScript", i.signatureScript)
                                addProperty("amount", e.utxoEntry.amount)
                                addProperty("script", e.utxoEntry.scriptPublicKey.scriptPublicKey)
                                addProperty("coinDaa", e.utxoEntry.blockDaaScore)
                                addProperty("covenant", "")
                            })
                        }
                    })
                    add("outputs", JsonArray().apply {
                        case.tx.outputs.forEach { o ->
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
        }
        File(path!!).writeText(GsonBuilder().setPrettyPrinting().create().toJson(out))
    }
}
