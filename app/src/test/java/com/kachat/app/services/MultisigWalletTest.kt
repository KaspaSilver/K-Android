package com.kachat.app.services

import com.kachat.app.util.KaspaExtendedPublicKey
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.MultisigGroup
import com.kachat.app.util.MultisigPlace
import com.kachat.app.util.MultisigSelfTest
import com.kachat.app.util.MultisigTransaction
import org.bitcoinj.base.Base58
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.MessageDigest

/** A multisig wallet's own rules, away from the network (iOS bbb15042, audits 2026-12-03 and 2026-12-04). */
class MultisigWalletTest {
    private val group = MultisigGroup(2, MultisigSelfTest.BENCH_KEYS)
    private val wallet = MultisigWallet(label = "Savings", group = group, ownPosition = 1)

    private fun file(name: String): ByteArray = com.kachat.app.util.KasSignerVectors.file(name)

    // Addresses

    @Test
    fun `every branch is watched twenty past the last used`() {
        assertEquals(3 * 2 * 21, wallet.places.size)
        val used = wallet.withUsed(listOf(MultisigPlace(2, MultisigPlace.CHANGE, 18), MultisigPlace(2, MultisigPlace.CHANGE, 4)))
        assertEquals(mapOf(5 to 18), used.highest)
        assertEquals(0..38, used.watched(2, MultisigPlace.CHANGE))
        assertEquals(0..20, used.watched(2, MultisigPlace.RECEIVE))
        // nothing new is the same wallet, so nothing is saved
        assertTrue(used.withUsed(listOf(MultisigPlace(2, MultisigPlace.CHANGE, 3))) === used)
    }

    @Test
    fun `change goes to a fresh address every signer looks at`() {
        assertEquals(0, wallet.changeIndex)
        val spent = wallet.copy(highest = mapOf(MultisigPlace(1, MultisigPlace.CHANGE, 0).branchKey to 7))
        assertEquals(8, spent.changeIndex)
        assertEquals(12, spent.copy(nextChange = 12).changeIndex)
        assertEquals(27, spent.copy(nextChange = 27).changeIndex)
        // too far ahead: back to the first unused
        assertEquals(8, spent.copy(nextChange = 28).changeIndex)
        assertTrue(spent.isWithinReach(MultisigPlace(1, MultisigPlace.CHANGE, 27)))
        assertFalse(spent.isWithinReach(MultisigPlace(1, MultisigPlace.CHANGE, 28)))
        assertTrue(wallet.isWithinReach(MultisigPlace(0, MultisigPlace.CHANGE, 19)))
        assertFalse(wallet.isWithinReach(MultisigPlace(0, MultisigPlace.CHANGE, Int.MAX_VALUE)))
    }

    @Test
    fun `receives are announced a few past the last used`() {
        assertTrue(wallet.notifies(MultisigPlace(0, MultisigPlace.RECEIVE, 4)))
        assertFalse(wallet.notifies(MultisigPlace(0, MultisigPlace.RECEIVE, 5)))
        assertTrue(wallet.copy(lastReceive = 9).notifies(MultisigPlace(1, MultisigPlace.RECEIVE, 9)))
        assertFalse(wallet.copy(lastReceive = 9).notifies(MultisigPlace(0, MultisigPlace.RECEIVE, 9)))
    }

    @Test
    fun `only the next address comes on the list, never past twenty unused`() {
        var now = wallet
        assertEquals(1, now.nextReceive)
        for (index in 1..19) now = now.revealing(now.nextReceive!!).also { assertEquals(index, it.lastReceive) }
        assertEquals(19, now.lastReachable)
        assertNull("twenty unused in a row", now.nextReceive)
        // one taken off the list and never used comes first
        val hidden = now.withHidden(true, MultisigPlace(1, MultisigPlace.RECEIVE, 4))
        assertEquals(4, hidden.nextReceive)
        assertFalse(hidden.shownReceives.any { it.index == 4 })
        assertEquals(now, hidden.revealing(4))
        // the chain has seen #4 used: five more, and never a used one
        val used = hidden.withUsed(listOf(MultisigPlace(1, MultisigPlace.RECEIVE, 4)))
        assertEquals(20, used.nextReceive)
        assertEquals(24, used.lastReachable)
        // picked further on in Address Visibility: those between stay off the list
        assertEquals(listOf(0, 7), wallet.revealing(7).shownReceives.map { it.index })
    }

    /** Audit 2026-12-04 M15. */
    @Test
    fun `each signer's branch keeps its own count`() {
        val mine = wallet.copy(lastReceive = 9, nextChange = 3)
        val other = mine.withOwn(2)
        assertEquals(2, other.branch)
        assertEquals(0 to 0, other.lastReceive to other.nextChange)
        val moved = other.copy(lastReceive = 2)
        assertEquals(9 to 3, moved.withOwn(1).let { it.lastReceive to it.nextChange })
        assertEquals(2 to 0, moved.withOwn(1).withOwn(2).let { it.lastReceive to it.nextChange })
        assertTrue(mine.withOwn(1) === mine)
        // never more of them than the others' K looks at
        assertEquals(19, mine.copy(otherBranches = mapOf(2 to MultisigWallet.HandedOut(40, 0))).withOwn(2).lastReceive)
        // nobody's key is the first branch
        assertEquals(0, mine.withOwn(null).branch)
    }

    @Test
    fun `an address is called what it was named, else by its number`() {
        val place = MultisigPlace(1, MultisigPlace.RECEIVE, 2)
        assertEquals("Address #2", wallet.name(place))
        assertEquals("Cosigner 0 · Change #4", wallet.name(MultisigPlace(0, MultisigPlace.CHANGE, 4)))
        val named = wallet.renaming(place, " Rent ")
        assertEquals("Rent", named.name(place))
        assertEquals(wallet, named.renaming(place, " "))
        assertEquals(place, MultisigPlace.fromKey(place.key))
        assertNull(MultisigPlace.fromKey("1/0"))
        assertEquals("Your KasSigner", wallet.cosignerName(1))
        assertEquals("Safe", wallet.copy(names = mapOf(1 to "Safe")).cosignerName(1))
    }

    // Saved

    @Test
    fun `wallets and spends read back as they were saved`() {
        val full = wallet.copy(
            names = mapOf(0 to "Safe at home"), lastReceive = 3, nextChange = 4, highest = mapOf(1 to 9, 2 to 0), historyWasRead = true,
            notifyOnReceive = false, addressNames = mapOf("1/0/2" to "Rent"), hiddenAddresses = setOf("1/0/1"),
            otherBranches = mapOf(2 to MultisigWallet.HandedOut(5, 6)),
        )
        val other = MultisigWallet(label = "", group = MultisigGroup(3, MultisigSelfTest.BENCH_KEYS), isAllMine = true)
        val saved = MultisigStorage.encodeWallets(listOf(full, other))
        assertEquals(listOf(full, other), MultisigStorage.decodeWallets(saved))
        // a changed key would be another wallet: left out, the other stays
        val broken = saved.replaceFirst(group.kpubs[0], group.kpubs[0].dropLast(1) + "1")
        assertEquals(listOf(other), MultisigStorage.decodeWallets(broken))
        assertTrue(MultisigStorage.decodeWallets(null).isEmpty())
        assertTrue(MultisigStorage.decodeWallets("nonsense").isEmpty())
        // one saved while wallets had a signers' chat still opens
        val old = saved.replaceFirst("\"names\":", "\"people\":{\"0\":\"kaspa:q\"},\"pickedSigners\":[2],\"chat\":\"group:ab12\",\"names\":")
        assertTrue(old != saved)
        assertEquals(listOf(full, other), MultisigStorage.decodeWallets(old))

        val spend = MultisigSpend(walletId = full.id, ksptBase64 = java.util.Base64.getEncoder().encodeToString(file("multisig.request")), recipientName = "ana")
        assertEquals(listOf(spend), MultisigStorage.decodeSpends(MultisigStorage.encodeSpends(listOf(spend))))
        assertArrayEquals(file("multisig.request"), spend.kspt)
        assertEquals(mapOf("a" to 5L), MultisigStorage.decodeBalances(MultisigStorage.encodeBalances(mapOf("a" to 5L))))
        assertEquals(listOf("k"), MultisigStorage.decodeStrings(MultisigStorage.encodeStrings(listOf("k"))))
    }

    @Test
    fun `a wallet still being put together is kept`() {
        for (draft in listOf(MultisigDraft(2, 3, "mine", listOf("ana")), MultisigDraft(1, 2, null, listOf("ana")))) {
            assertEquals(draft, MultisigStorage.decodeDraft(MultisigStorage.encodeDraft(draft)))
        }
        assertEquals(2, MultisigDraft(2, 3, "mine", listOf("ana")).count)
        assertNull(MultisigStorage.decodeDraft(null))
        assertNull(MultisigStorage.decodeDraft("nonsense"))
        assertNull(MultisigStorage.decodeDraft(MultisigStorage.encodeDraft(MultisigDraft(4, 3, null, emptyList()))))
    }

    // Waiting spends

    @Test
    fun `a waiting spend is read against its wallet alone`() {
        fun spend(walletId: String) = MultisigSpend(walletId = walletId, ksptBase64 = java.util.Base64.getEncoder().encodeToString(file("multisig.request")))
        val read = MultisigSpendReader.read(spend("a"), group)
        assertEquals(MultisigTransaction.read(file("multisig.request"), group), read)
        assertTrue("worked through once", MultisigSpendReader.read(spend("a"), group) === read)
        assertNull(MultisigSpendReader.read(spend("b"), MultisigGroup(1, MultisigSelfTest.BENCH_KEYS)))
    }

    /** Audit 2026-12-07 L14: worked out off the main thread, the same wallet as working through them. */
    @Test
    fun `the addresses watched name the first wallet watching each`() {
        val other = MultisigWallet(label = "Other", group = MultisigGroup(3, MultisigSelfTest.BENCH_KEYS))
        val twin = MultisigWallet(label = "Twin", group = group, ownPosition = 1)
        val wallets = listOf(wallet, other, twin)
        val owners = MultisigManager.addressOwners(wallets)
        fun slow(address: String) = wallets.firstOrNull { w -> w.places.any { place -> w.group.address(place) == address } }?.id
        for (probe in listOf(wallet.group.address(wallet.places.last()), other.group.address(other.places.first()))) {
            assertEquals(slow(probe), owners[probe])
        }
        assertEquals(wallet.id, owners[group.address(MultisigPlace(1, MultisigPlace.RECEIVE, 0))])
        assertEquals(other.id, owners[other.group.address(MultisigPlace(0, MultisigPlace.CHANGE, 3))])
        assertNull(owners["kaspa:nothing"])
        assertTrue(MultisigManager.addressOwners(emptyList()).isEmpty())
    }

    /** Audit 2026-12-07 L16: a spend sent before an account switch comes off its own account's saved list. */
    @Test
    fun `a sent spend comes off another account's saved list`() {
        val kspt = java.util.Base64.getEncoder().encodeToString(file("multisig.request"))
        val sent = MultisigSpend(walletId = "w", ksptBase64 = kspt)
        val other = MultisigSpend(walletId = "w", ksptBase64 = kspt, recipientName = "ana")
        val saved = MultisigStorage.encodeSpends(listOf(sent, other))
        assertEquals(listOf(other), MultisigStorage.decodeSpends(MultisigManager.withoutSpend(saved, sent.id)))
        // nothing to write: none saved, not in it, or a list that can't be read (never written over)
        assertNull(MultisigManager.withoutSpend(null, sent.id))
        assertNull(MultisigManager.withoutSpend(MultisigStorage.encodeSpends(listOf(other)), sent.id))
        assertNull(MultisigManager.withoutSpend("nonsense", sent.id))
    }

    // Coins

    private fun coin(tx: String, amount: Long) = MultisigTransaction.Coin(
        UtxoEntry("", Outpoint(tx.repeat(32), 0), UtxoData(amount, ScriptPublicKey(""), 1L, false)), MultisigPlace(0, 0, 0),
    )

    @Test
    fun `coins of waiting spends come last, one that may still land first`() {
        val coins = listOf(coin("01", 5), coin("02", 9), coin("03", 7))
        fun order(waiting: Set<String>, lead: String?) =
            MultisigManager.orderedCoins(coins, waiting, lead).map { it.utxo.outpoint.transactionId.take(2) }
        assertEquals(listOf("02", "03", "01"), order(emptySet(), null))
        val second = MultisigTransaction.outpointKey("02".repeat(32), 0)
        assertEquals(listOf("03", "01", "02"), order(setOf(second), null))
        assertEquals(listOf("01", "02", "03"), order(emptySet(), MultisigTransaction.outpointKey("01".repeat(32), 0)))
    }

    @Test
    fun `a spend keeps its change, or folds only dust`() {
        val fee = { count: Int, withChange: Boolean -> MultisigManager.fee(group, count, if (withChange) listOf(34, 35) else listOf(34), 100L) }
        val kas = 100_000_000L
        val limit = MultisigManager.maxCoins(group)
        val kept = MultisigManager.chooseCoins(listOf(10 * kas, 5 * kas), 3 * kas, limit, fee)
        assertEquals(1, kept.count)
        assertEquals(7 * kas - fee(1, true), kept.change)
        // Max: everything but the fee, no change
        val max = MultisigManager.chooseCoins(listOf(10 * kas), 10 * kas - fee(1, false), limit, fee)
        assertEquals(MultisigManager.Companion.Choice(1, 0L), max)
        assertEquals(2, MultisigManager.chooseCoins(listOf(10 * kas, 5 * kas), 12 * kas, limit, fee).count)
        fun refused(amounts: List<Long>, amount: Long, limit: Int): MultisigManager.Failure? = try {
            MultisigManager.chooseCoins(amounts, amount, limit, fee)
            null
        } catch (e: MultisigException) {
            e.failure
        }
        assertEquals(MultisigManager.Failure.NOT_ENOUGH, refused(listOf(kas), kas, limit))
        assertEquals(MultisigManager.Failure.TOO_MANY_COINS, refused(listOf(5 * kas, 5 * kas, 5 * kas), 12 * kas, limit = 2))
        // 0.05 KAS left can't stand as an output of its own: it goes to the fee
        assertEquals(
            MultisigManager.Companion.Choice(1, 0L),
            MultisigManager.chooseCoins(listOf(10 * kas), 10 * kas - fee(1, true) - 5_000_000L, limit, fee),
        )
        assertTrue(KaspaMass.fitsStorageMass(listOf(10 * kas), listOf(3 * kas, kept.change)))
    }

    /** Audit 2026-12-07 L13; a gram's margin as iOS 65001a63. */
    @Test
    fun `a spend pays a gram over its mass`() {
        for (coins in listOf(1, 3)) {
            val mass = KaspaMass.calculateMass(
                numInputs = coins, outputScriptLens = listOf(34, 35), payloadSize = 0,
                sigOpCountPerInput = group.total, sigScriptLens = List(coins) { group.signatureScriptLength.toLong() },
            )
            assertEquals(
                KaspaMass.calculateFee(mass + 1, 100L),
                MultisigManager.fee(group, coins, listOf(34, 35), 100L),
            )
            assertEquals(KaspaMass.calculateFee(mass, 100L) + 100L, MultisigManager.fee(group, coins, listOf(34, 35), 100L))
        }
    }

    @Test
    fun `a request never passes 64 codes`() {
        for (size in 2..3) {
            val limit = MultisigManager.maxCoins(MultisigGroup(2, MultisigSelfTest.BENCH_KEYS.take(size)))
            assertTrue(limit in 1..32)
            assertTrue(limit * (94 + 3 + 33 * size + 66 * size + 14) <= 7_500)
        }
    }

    // Elsewhere in K

    @Test
    fun `a cosigner paying you from a shared wallet is a receive`() {
        val ownAll = setOf("chat", "cold", "m1", "m2", "n1")
        val multisig = mapOf("m1" to "A", "m2" to "A", "n1" to "B")
        fun isOwn(inputs: List<String>, to: String) = AddressActivityNotifier.isOwnTransfer(inputs, to, ownAll, multisig)
        assertFalse(isOwn(listOf("m1"), "chat"))
        assertFalse(isOwn(listOf("m1"), "n1"))
        assertTrue(isOwn(listOf("m1"), "m2"))
        assertTrue(isOwn(listOf("cold"), "m1"))
        assertTrue(isOwn(listOf("stranger", "cold"), "chat"))
        assertFalse(isOwn(listOf("stranger"), "chat"))
        assertFalse(isOwn(emptyList(), "chat"))
    }

    @Test
    fun `a kpub that can't be worked down is refused`() {
        val kpub = group.kpubs[0]
        assertTrue(KaspaExtendedPublicKey.isValidKpub(kpub))
        fun changed(change: (ByteArray) -> Unit): String {
            val body = Base58.decodeChecked(kpub).also(change)
            val sha = MessageDigest.getInstance("SHA-256")
            return Base58.encode(body + sha.digest(sha.digest(body)).copyOf(4))
        }
        assertTrue(KaspaExtendedPublicKey.isValidKpub(changed { }))
        assertFalse(KaspaExtendedPublicKey.isValidKpub(changed { it[4] = 255.toByte() }))
        assertFalse(KaspaExtendedPublicKey.isValidKpub(changed { it[4] = 250.toByte() }))
        // a key that is no point of the curve
        assertFalse(KaspaExtendedPublicKey.isValidKpub(changed { body -> for (i in 46 until 78) body[i] = 0xFF.toByte() }))
        assertNotNull(KaspaExtendedPublicKey.parse(changed { it[4] = 255.toByte() }).getOrNull())
        try {
            MultisigGroup(1, listOf(changed { it[4] = 4 }, group.kpubs[1]))
            fail("a key of another depth isn't a cosigner's")
        } catch (e: com.kachat.app.util.MultisigGroupException) {
            assertEquals(MultisigGroup.GroupError.BAD_KEY, e.error)
        }
    }
}
