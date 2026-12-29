package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonParser
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.CovenantFixtures.KAS
import com.kachat.app.services.covenants.CovenantFixtures.Spent
import com.kachat.app.services.covenants.CovenantFixtures.bytes
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.covenants.CovenantFixtures.transaction
import com.kachat.app.services.covenants.CovenantFixtures.txId
import com.kachat.app.services.explorer.ExplorerParsing
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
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
 * Kaspa Gift against silverc's own output for contracts/kaspa_gift.sil, byte for byte, and against the transactions the
 * iPhone makes of the same keys and coins (iOS bbb15042 `KaspaGiftSelfTest`). With KACHAT_GIFT_OUT set to a path,
 * [writeForTheScriptEngine] writes Android's own for Kaspa's script engine to judge (scripts/kaspa_gift_check there).
 */
class KaspaGiftTest {
    private val expiresAt = 1_800_000_000_000L
    private val keys = listOf(bytes(0x07), bytes(0x09))
    private val publicKeys = keys.map { Schnorr.publicKeyXOnly(it) }
    private val addresses = publicKeys.map { KaspaAddress.encode("kaspa", 0x00, it) }
    private val gift = KaspaGift.of(publicKeys[0], publicKeys[1], expiresAt)!!
    private val link = KaspaGiftLink.own(root = keys[0], sender = publicKeys[1], expiresAt = expiresAt)!!

    private fun coinsOf(gift: KaspaGift): List<UtxoEntry> =
        listOf(5L, 2L).mapIndexed { i, kas -> coin(txId(0xab), i, kas * KAS, gift.lockingScript, gift.address) }

    @Test
    fun `the script is silverc's, byte for byte`() {
        // `silverc contracts/kaspa_gift.sil` with recipient 11..., sender 22..., expiresAt 1800000000000
        val silverc = "76042426ad45876375768201419d7576201111111111111111111111111111111111111111111111111111111111111111" +
            "ac6975516776045e85493e876375768201419d750600505c18a30176050088526a74a269b07620" +
            "2222222222222222222222222222222222222222222222222222222222222222ac697551676a6868"
        assertEquals(silverc, KachatNames.hex(KaspaGift.of(bytes(0x11), bytes(0x22), expiresAt)!!.redeem))
    }

    @Test
    fun `a gift the script can't hold isn't made`() {
        assertNull(KaspaGift.of(publicKeys[0], publicKeys[0], expiresAt))
        assertNull(KaspaGift.of(publicKeys[0], publicKeys[1], 1L shl 47))
        assertNull(KaspaGift.of(publicKeys[0], publicKeys[1], (1L shl 40) - 1))
        assertNull(KaspaGift.of(bytes(1, 31), publicKeys[1], expiresAt))
        assertNotNull(KaspaGift.of(publicKeys[0], publicKeys[1], 1L shl 40))
    }

    @Test
    fun `addresses and the link are the iPhone's`() {
        assertEquals("kaspa:pqxvr2ta7env8mavqp3sqxnc8p2tvw6qg4fsu4up3pfkvkcv2zgpunyamkr2c", gift.address)
        assertEquals("kaspa:ppn3xf0wx7el5k80g49g5vpw2783mwhzrfj3kc66jql98tx6aaplz67mt7ny4", link.gift.address)
        assertEquals(addresses[1], gift.senderAddress)
        assertEquals(
            "https://share.kdigitalfreedom.app/gift/open#ASGf7nhp_awIg1edB0qYRXNWsyizDIv1g54kBYdHh5QIvbNiQdycLnxhn6oSspIJZwBQXBijAQ",
            link.url,
        )
        // HKDF-SHA256(secret, "kachat-gift-claim-v1")
        assertEquals("630e16767145903ed7f691a86eee45ab1f40184498db25345e1da1b7e8a8f5fa", KachatNames.hex(link.claimKey))
    }

    @Test
    fun `a link is read back from its text alone`() {
        val code = link.url.substringAfter('#')
        val read = KaspaGiftLink.fromCode(code)
        assertEquals(link, read)
        assertEquals(link.gift, read?.gift)
        assertTrue(link.claimKey.contentEquals(read?.claimKey))
        assertNull(KaspaGiftLink.fromCode("abc"))
        assertNull(KaspaGiftLink.fromCode(""))
        assertNull(KaspaGiftLink.fromCode(code.dropLast(2)))
        assertNull(KaspaGiftLink.fromCode(code + "AAAA"))
        assertNull(KaspaGiftLink.fromCode("!" + code.drop(1)))
        // another network's: its first byte is 2
        assertNull(KaspaGiftLink.fromCode("Ag" + code.drop(2)))
        assertTrue(KaspaGiftLink.isIn("Open this: ${link.url}."))
        assertFalse(KaspaGiftLink.isIn("https://share.kdigitalfreedom.app/gift/"))
        // never printed by accident
        assertFalse("$link".contains(code))
    }

    /** A transaction's id covers its coins, amounts, scripts, lock time and so the fee: the same as the iPhone's. */
    @Test
    fun `the transactions are the iPhone's`() {
        val coins = coinsOf(gift)
        val opened = gift.spend(KaspaGift.Entry.OPEN, coins, addresses[0], keys[0])
        val back = gift.spend(KaspaGift.Entry.TAKE_BACK, coins, addresses[1], keys[1])
        val byLink = link.gift.spend(KaspaGift.Entry.OPEN, coinsOf(link.gift), addresses[0], link.claimKey)
        assertEquals("444c8b6eb91dcff0e4f99b5e21470daeb9d503e9cd8c61591703d21078161833", KaspaTransactionId.compute(opened))
        assertEquals("9a52b2efaefb312d139834b0d49f8c2f2d3e811f9a49e4892649f5b199483f9f", KaspaTransactionId.compute(back))
        assertEquals("444c8b6eb91dcff0e4f99b5e21470daeb9d503e9cd8c61591703d21078161833", KaspaTransactionId.compute(byLink))
        assertEquals(699_498_800L, opened.outputs.single().amount)
        assertEquals(0L, opened.lockTime)
        assertEquals(expiresAt, back.lockTime)
        assertSigned(opened, coins, gift, KaspaGift.Entry.OPEN, publicKeys[0])
        assertSigned(back, coins, gift, KaspaGift.Entry.TAKE_BACK, publicKeys[1])
        assertSigned(byLink, coinsOf(link.gift), link.gift, KaspaGift.Entry.OPEN, link.gift.recipient)
    }

    /** `41 <signature> 01`, `04 <tag>`, the script pushed; two signature operations, sequence 0; a signature that checks. */
    private fun assertSigned(transaction: RawTransaction, coins: List<UtxoEntry>, gift: KaspaGift, entry: KaspaGift.Entry, key: ByteArray) {
        assertEquals(coins.size, transaction.inputs.size)
        transaction.inputs.forEachIndexed { i, input ->
            assertEquals(2, input.sigOpCount)
            assertEquals(0L, input.sequence)
            val script = input.signatureScript
            assertEquals("41", script.take(2))
            assertEquals("01" + "04" + entry.tagHex + "4c" + "%02x".format(gift.redeem.size) + KachatNames.hex(gift.redeem), script.drop(130))
            val sighash = KaspaTransactionSigner.calculateSighash(transaction, i, coins[i].utxoEntry.amount, KachatNames.hex(gift.lockingScript))
            assertTrue(Schnorr.verify(sighash, KachatNames.unhex(script.substring(2, 130)), key))
        }
    }

    @Test
    fun `too little for the network fee is refused`() {
        val speck = listOf(coin(txId(1), 0, 100_000L, gift.lockingScript))
        val failure = runCatching { gift.spend(KaspaGift.Entry.OPEN, speck, addresses[0], keys[0]) }.exceptionOrNull()
        assertEquals(ContractSpend.TOO_SMALL, failure?.message)
        assertEquals(ContractSpend.NO_COINS, runCatching { gift.spend(KaspaGift.Entry.OPEN, emptyList(), addresses[0], keys[0]) }.exceptionOrNull()?.message)
        assertEquals(ContractSpend.INVALID_ADDRESS, runCatching { gift.spend(KaspaGift.Entry.OPEN, coinsOf(gift), "kaspa:no", keys[0]) }.exceptionOrNull()?.message)
    }

    // The note to oneself

    @Test
    fun `a note is read back, and only a note`() {
        val note = KaspaGiftNote(address = gift.address, amountSompi = 500_000_000L, expiresAt = expiresAt, txId = "ab")
        assertEquals(note, KaspaGiftNote.parse(note.text))
        // as the iPhone writes it, its fields in any order
        assertEquals(
            KaspaGiftNote("kaspa:p", 5L, 6L, "a1"),
            KaspaGiftNote.parse("{\"txId\":\"a1\",\"type\":\"kaspa_gift_link\",\"expiresAt\":6,\"amountSompi\":5,\"address\":\"kaspa:p\"}"),
        )
        assertNull(KaspaGiftNote.parse("{\"type\":\"reply\"}"))
        assertNull(KaspaGiftNote.parse("hi"))
        assertNull(KaspaGiftNote.parse("{\"type\":\"kaspa_gift_link\",\"address\":\"kaspa:p\"}"))
        assertNull(KaspaGiftNote.parse(note.text.replace("\"ab\"", "\"${"a".repeat(600)}\"")))
    }

    /** One missing a field, or a forged one of any size, is still never shown (iOS audit 2026-12-04 L9). */
    @Test
    fun `every note is recognised as one`() {
        val note = KaspaGiftNote(address = gift.address, amountSompi = 1L, expiresAt = 2L, txId = "ab")
        assertTrue(KaspaGiftNote.isNote(note.text))
        assertTrue(KaspaGiftNote.isNote(" {\"type\":\"kaspa_gift_link\"}"))
        assertTrue(KaspaGiftNote.isNote("{\"type\":\"kaspa_gift_link\",\"x\":\"${"a".repeat(2_000)}\"}"))
        assertFalse(KaspaGiftNote.isNote("\"kaspa_gift_link\""))
        assertFalse(KaspaGiftNote.isNote("{\"type\":\"reply\",\"text\":\"\\\"kaspa_gift_link\\\"\"}"))
        assertFalse(KaspaGiftNote.isNote("{\"x\":\"kaspa_gift_link\"}"))
    }

    // Days the words alone can find (iOS audit 2026-12-04 M1)

    @Test
    fun `a gift ends on a quarter of an hour, and a short one on the minute`() {
        val first = KaspaGiftSlots.FIRST
        val quarter = KaspaGiftSlots.QUARTER
        val minute = KaspaGiftSlots.MINUTE
        assertEquals(0L, first % KaspaGiftSlots.HOUR)
        assertEquals(listOf(4, 1, 2, 2, 2, 4), listOf(0L, minute, quarter, 2 * quarter, 3 * quarter, 4 * quarter).map { KaspaGiftSlots.count(first + it) })
        // 12:15 is 12:15, and a moment past it 12:30 (iPhone's self test)
        val day = first + 86_400_000L
        assertEquals(day + 44_100_000L, KaspaGiftSlots.quarterFrom(day + 44_100_000L))
        assertEquals(day + 45_000_000L, KaspaGiftSlots.quarterFrom(day + 44_100_001L))
        // given for longer than a day: quarters
        val long = first - 10 * 86_400_000L
        assertEquals(first + 2, KaspaGiftSlots.free(first, setOf(0L, 1L, 3L).map { first + it }.toSet(), long))
        val full = (0L until 4L).map { first + it }.toSet()
        assertEquals(first + quarter + 1, KaspaGiftSlots.free(first - 5, full, long) { it.last() })
        // for a day at most, a day picked with its five minutes to spare included: minutes
        assertEquals(first + minute, KaspaGiftSlots.free(first + 5, emptySet(), first))
        assertEquals(first + minute, KaspaGiftSlots.free(first + 5, emptySet(), first + 5 - KaspaGiftSlots.SHORT_GIFT))
        assertEquals(first + quarter, KaspaGiftSlots.free(first + 5, emptySet(), first + 4 - KaspaGiftSlots.SHORT_GIFT) { it.first() })
        // a minute has one: the next when it's taken
        assertEquals(first + 2 * minute, KaspaGiftSlots.free(first + 5, setOf(first + minute), first))
    }

    /** As `KaspaGiftSelfTest` counts them: every moment a gift can be given for is one the words look at. */
    @Test
    fun `every moment a gift can end on is looked at`() {
        val day = KaspaGiftSlots.FIRST + 86_400_000L
        val end = day + 86_400_000L - 1
        val noon = day + 43_200_000L
        val quarters = KaspaGiftSlots.endings(day, end, now = noon + 400 * 86_400_000L).toList()
        val grid = KaspaGiftSlots.endings(day, end, now = noon).toList()
        assertEquals(240, quarters.size)
        assertEquals(240 + 1_440 - 96, grid.size)
        assertEquals(grid.size, grid.toSet().size)
        assertTrue(grid.containsAll(quarters))
        val moments = listOf(day + 44_100_000L, day + 44_100_001L, day + 45_000_000L, day + 3_600_003L, day + 43_560_000L)
        assertTrue(grid.containsAll(moments))
        // whatever the free one is, it's among them
        for (until in listOf(noon + 300_000L, noon + 900_000L, noon + 3_600_000L, noon + 5 * 3_600_000L)) assertTrue(KaspaGiftSlots.free(until, emptySet(), noon)!! in grid)
        // a minute 30 days back still is; one further back was found by then, or came home
        val far = KaspaGiftSlots.FIRST + 100 * 86_400_000L
        val around = KaspaGiftSlots.endings(KaspaGiftSlots.FIRST, far + KaspaGift.LONGEST_MS, far)
        assertTrue((far - 30 * 86_400_000L + KaspaGiftSlots.MINUTE) in around)
        assertFalse((far - 31 * 86_400_000L + KaspaGiftSlots.MINUTE) in around)
        val found = KaspaGiftSlots.addresses(keys[0], publicKeys[1], moments)
        for (moment in moments) assertEquals(moment, found[KaspaGiftLink.own(keys[0], publicKeys[1], moment)!!.gift.address])
    }

    @Test
    fun `one that ends with K open is looked at then`() {
        val now = 1_800_000_000_000L
        fun item(address: String, endsIn: Long, txId: String? = "t", unsure: Boolean = false) =
            KaspaGiftGiven(address, now + endsIn, 5L, txId = txId, createdAt = 1L, isUnsure = unsure)
        assertNull(KaspaGiftManager.nextLook(emptyList(), emptySet(), now))
        val five = item("a", 300_000L)
        assertEquals(485_000L, KaspaGiftManager.nextLook(listOf(five, item("b", 900_000L)), emptySet(), now))
        assertEquals(1_085_000L, KaspaGiftManager.nextLook(listOf(five, item("b", 900_000L)), setOf("a"), now))
        // it never left; a lost one may have
        assertNull(KaspaGiftManager.nextLook(listOf(item("a", 300_000L, txId = null)), emptySet(), now))
        assertEquals(485_000L, KaspaGiftManager.nextLook(listOf(item("a", 300_000L, txId = null, unsure = true)), emptySet(), now))
        // the next opening of K does for one half a day off
        assertNull(KaspaGiftManager.nextLook(listOf(item("a", 43_200_000L)), emptySet(), now))
        // the network's clock runs behind: each minute, for half an hour
        assertEquals(60_000L, KaspaGiftManager.nextLook(listOf(item("a", -185_000L)), emptySet(), now))
        assertNull(KaspaGiftManager.nextLook(listOf(item("a", -185_000L - 1_800_000L)), emptySet(), now))
    }

    // What histories and the Explorer make of each (iOS 77cb89a5)

    @Test
    fun `a gift is named by what became of it`() {
        fun kind(transaction: RawTransaction, to: String) = ExplorerParsing.classify(
            transaction.payload, null, emptyList(), KaspaNetwork.Type.MAINNET,
            signatureScripts = transaction.inputs.map { it.signatureScript }, outputs = listOf(to),
        ).first
        val coins = coinsOf(gift)
        val opened = gift.spend(KaspaGift.Entry.OPEN, coins, addresses[0], keys[0])
        assertEquals(ExplorerTxKind.GIFT_OPENED, kind(opened, addresses[0]))
        assertEquals(ExplorerTxKind.GIFT_RETURNED, kind(gift.spend(KaspaGift.Entry.TAKE_BACK, coins, addresses[1], keys[1]), addresses[1]))
        // the giver's own link, opened by the giver
        assertEquals(ExplorerTxKind.GIFT_RETURNED, kind(gift.spend(KaspaGift.Entry.OPEN, coins, addresses[1], keys[0]), addresses[1]))
        val script = opened.inputs[0].signatureScript
        assertEquals(ExplorerTxKind.GIFT_SENT, CovenantReader.funding(script))
        assertEquals(gift, KaspaGift.fromRedeem(gift.redeem))
        // one byte of the script, or its tag, changed: not a gift
        assertNull(KaspaGift.fromRedeem(gift.redeem.also { it[60] = 0 }))
        assertNull(CovenantReader.funding(script.replace("04" + KaspaGift.Entry.OPEN.tagHex + "4c", "04000000004c")))
        assertNull(CovenantReader.kind(listOf("41".repeat(250), "41" + "ab".repeat(65), "zz".repeat(250), "4d".repeat(250)), emptyList(), ""))
    }

    @Test
    fun `a send to one's own gift is known before anyone opens it`() {
        fun kind(payload: String?) = ExplorerParsing.classify(payload, null, emptyList(), KaspaNetwork.Type.MAINNET, outputs = listOf("kaspa:qme", gift.address)).first
        assertEquals(ExplorerTxKind.PAYMENT, kind(null))
        try {
            OwnCovenants.setGifts(setOf(gift.address))
            assertEquals(ExplorerTxKind.GIFT_SENT, kind(null))
            OwnCovenants.setGifts(emptySet())
            OwnCovenants.setRules(setOf(gift.address))
            assertEquals(ExplorerTxKind.WAITING_ADDED, kind(""))
        } finally {
            OwnCovenants.setGifts(emptySet())
            OwnCovenants.setRules(emptySet())
        }
    }

    /** An address's page: the payment is known by the spend that came after it. */
    @Test
    fun `what went into an opened gift is named in the Explorer`() {
        val script = gift.spend(KaspaGift.Entry.OPEN, coinsOf(gift), addresses[0], keys[0]).inputs[0].signatureScript
        fun row(id: String, from: String, signature: String, to: String) = JsonParser.parseString(
            """{"transaction_id":"$id","inputs":[{"previous_outpoint_address":"$from","previous_outpoint_amount":500,"signature_script":"$signature"}],
               "outputs":[{"script_public_key_address":"$to","amount":400}]}""",
        ).asJsonObject
        val sent = row("a", addresses[1], "41" + "00".repeat(65), gift.address)
        val spent = row("b", gift.address, script, addresses[0])
        fun kinds(vararg rows: com.google.gson.JsonObject) = ExplorerParsing.indexedPage(rows.toList(), null, KaspaNetwork.Type.MAINNET).map { it.kind }
        assertEquals(listOf(ExplorerTxKind.GIFT_OPENED, ExplorerTxKind.GIFT_SENT), kinds(spent, sent))
        assertEquals(listOf(ExplorerTxKind.PAYMENT), kinds(sent))
        // only that payment has an address worth asking about
        fun asked(row: com.google.gson.JsonObject) = ExplorerParsing.scriptsPaid(ExplorerParsing.indexedTransaction(row, null, KaspaNetwork.Type.MAINNET)!!)
        assertEquals(listOf(gift.address), asked(sent))
        assertEquals(emptyList<String>(), asked(spent))
        assertEquals(emptyList<String>(), asked(row("c", addresses[1], "", addresses[0])))
        // change back to a script's own address
        assertEquals(emptyList<String>(), asked(row("d", gift.address, "", gift.address)))
    }

    // What became of one

    private fun script(entry: KaspaGift.Entry) = "41" + "00".repeat(64) + "01" + "04" + entry.tagHex + "4c80"

    @Test
    fun `whose a gift is, the accepted spend says`() {
        val me = addresses[0]
        val other = KaspaAddress.encode("kaspa", 0x00, bytes(0x44))
        fun spent(entry: KaspaGift.Entry, to: String, amount: Long = 5 * KAS, id: Int = 1, isAccepted: Boolean? = true) = transaction(
            txId(id), listOf(Spent(txId(0xab), 0, gift.address, amount, script(entry))), listOf(to to amount - 1), at = 77L, isAccepted = isAccepted,
        )
        assertNull(KaspaGiftHistory.outcome(gift, emptyList(), me))
        // it arrived, and nothing took it
        assertNull(KaspaGiftHistory.outcome(gift, listOf(transaction(txId(9), pays = listOf(gift.address to 5 * KAS))), me))
        assertNull(KaspaGiftHistory.outcome(gift, listOf(spent(KaspaGift.Entry.OPEN, me, isAccepted = false)), me))
        assertEquals(
            KaspaGiftOutcome(KaspaGift.Entry.OPEN, 5 * KAS, wentHome = false, isOurs = true, atMs = 77L, txId = txId(1), opener = me, isAccepted = true),
            KaspaGiftHistory.outcome(gift, listOf(spent(KaspaGift.Entry.OPEN, me)), me),
        )
        // who opened it, for the opened notice (iOS d866f750)
        assertEquals(other, KaspaGiftHistory.outcome(gift, listOf(spent(KaspaGift.Entry.OPEN, other)), me)?.opener)
        // two opened it at the same moment, and the other one got it (M7)
        assertEquals(false, KaspaGiftHistory.outcome(gift, listOf(spent(KaspaGift.Entry.OPEN, other)), me)?.isOurs)
        // the giver's own link, opened by the giver
        assertEquals(true, KaspaGiftHistory.outcome(gift, listOf(spent(KaspaGift.Entry.OPEN, gift.senderAddress)), gift.senderAddress)?.wentHome)
        assertEquals(KaspaGift.Entry.TAKE_BACK, KaspaGiftHistory.outcome(gift, listOf(spent(KaspaGift.Entry.TAKE_BACK, gift.senderAddress)), me)?.entry)
        // a speck to the giver beside the opener's share isn't "returned": its largest output says (iOS 65001a63)
        val withSpeck = transaction(
            txId(3), listOf(Spent(txId(0xab), 0, gift.address, 5 * KAS, script(KaspaGift.Entry.OPEN))),
            listOf(other to 5 * KAS - 2_000L, gift.senderAddress to 1_000L), at = 77L,
        )
        assertEquals(false, KaspaGiftHistory.outcome(gift, listOf(withSpeck), me)?.wentHome)
        val homeWithSpeck = transaction(
            txId(4), listOf(Spent(txId(0xab), 0, gift.address, 5 * KAS, script(KaspaGift.Entry.OPEN))),
            listOf(gift.senderAddress to 5 * KAS - 2_000L, other to 1_000L), at = 77L,
        )
        assertEquals(true, KaspaGiftHistory.outcome(gift, listOf(homeWithSpeck), me)?.wentHome)
        // taken back by hand on this phone: home, never "opened", even when the outputs read as someone else's (iOS 7aea37ee)
        val takenBack = KaspaGiftHistory.outcome(gift, listOf(withSpeck), me) { it == txId(3) }
        assertEquals(true, takenBack?.wentHome)
        assertEquals(false, takenBack?.isOurs)
        assertEquals(false, KaspaGiftHistory.outcome(gift, listOf(withSpeck), me) { it == txId(4) }?.wentHome)
        // a speck sent and opened after it says nothing
        val speck = spent(KaspaGift.Entry.OPEN, other, amount = 1_000L, id = 2)
        assertEquals(true, KaspaGiftHistory.outcome(gift, listOf(speck, spent(KaspaGift.Entry.OPEN, me)), me)?.isOurs)
    }

    /** iOS 9eb1c52b: an opening of weeks ago whose time the server left out was a new message in Chats. */
    @Test
    fun `an opening is dated by the chain, never now once it was accepted`() {
        val now = 1_798_000_000_000L
        val ends = now - 86_400_000L
        fun opened(at: Long?, accepted: Long?, isAccepted: Boolean, expiresAt: Long = ends, justSentHere: Boolean = false) = KaspaGiftOutcome(
            KaspaGift.Entry.OPEN, 1L, wentHome = false, isOurs = false, atMs = at, acceptedAtMs = accepted, isAccepted = isAccepted,
        ).openedAt(expiresAt, now, justSentHere)
        assertEquals(now - 5L, opened(now - 5L, now - 4L, true))
        assertEquals(now - 4L, opened(0L, now - 4L, true))
        assertEquals(now - 4L, opened(null, now - 4L, true))
        assertEquals(ends, opened(null, null, true))
        assertEquals(now, opened(null, null, true, expiresAt = now + 5L))
        assertEquals(now, opened(0L, null, false))
        // one this phone just sent is now
        assertEquals(now, opened(null, null, true, justSentHere = true))
    }

    /** iOS 9eb1c52b: 0.6 KAS showed as waiting for three gifts long over, before any had been read. */
    @Test
    fun `what waits isn't known until every gift has been read`() {
        val one = KaspaGiftGiven("a", 1L, 5L, txId = "t", createdAt = 10L)
        val two = KaspaGiftGiven("b", 2L, 6L, txId = "u", createdAt = 20L)
        val never = KaspaGiftGiven("c", 3L, 7L, createdAt = 30L)
        val all = listOf(one, two, never)
        assertTrue(KaspaGiftManager.isChecking(all, emptyMap()))
        assertTrue(KaspaGiftManager.isChecking(all, mapOf("a" to KaspaGiftState.Opened(5L))))
        // one whose Kaspa never left isn't listed, so it isn't waited for
        assertFalse(KaspaGiftManager.isChecking(all, mapOf("a" to KaspaGiftState.Opened(5L), "b" to KaspaGiftState.Empty)))
        assertFalse(KaspaGiftManager.isChecking(emptyList(), emptyMap()))
    }

    @Test
    fun `gifts are kept as they were, and listed once their Kaspa left`() {
        val one = KaspaGiftGiven("a", 1L, 5L, txId = "t", createdAt = 10L, isNoted = true)
        val lost = KaspaGiftGiven("b", 2L, 6L, createdAt = 30L, checks = 1, isUnsure = true)
        val never = KaspaGiftGiven("c", 3L, 7L, createdAt = 20L)
        val all = listOf(one, lost, never)
        assertEquals(all, KaspaGiftStorage.decodeGiven(KaspaGiftStorage.encodeGiven(all)))
        assertEquals(emptyList<KaspaGiftGiven>(), KaspaGiftStorage.decodeGiven("broken"))
        assertEquals(listOf(lost, one), KaspaGiftManager.sent(all, emptyMap()))
        assertEquals(listOf(lost, never, one), KaspaGiftManager.sent(all, mapOf("c" to KaspaGiftState.Waiting(7L))))
        assertEquals(6L + 9L, KaspaGiftManager.lockedSompi(all, mapOf("a" to KaspaGiftState.Opened(5L), "c" to KaspaGiftState.Waiting(9L))))
        for (state in listOf(KaspaGiftState.Opened(5L), KaspaGiftState.Returned(6L), KaspaGiftState.Opened(null))) {
            assertEquals(state, KaspaGiftState.fromSaved(state.saved!!))
        }
        assertFalse(KaspaGiftManager.isExpired(1_000_000L, now = 1_180_000L))
        assertTrue(KaspaGiftManager.isExpired(1_000_000L, now = 1_180_001L))
    }

    @Test
    fun writeForTheScriptEngine() {
        val path = System.getenv("KACHAT_GIFT_OUT")
        assumeTrue(!path.isNullOrEmpty())
        val coins = coinsOf(gift)
        val read = KaspaGiftLink.fromCode(link.url.substringAfter('#'))!!
        val cases = listOf(
            Triple("open", gift.spend(KaspaGift.Entry.OPEN, coins, addresses[0], keys[0]), gift),
            Triple("takeBack", gift.spend(KaspaGift.Entry.TAKE_BACK, coins, addresses[1], keys[1]), gift),
            Triple("openByOther", gift.spend(KaspaGift.Entry.OPEN, coins, addresses[1], keys[1]), gift),
            Triple("openByLink", link.gift.spend(KaspaGift.Entry.OPEN, coinsOf(link.gift), addresses[0], read.claimKey), link.gift),
        )
        val out = JsonArray()
        for ((name, transaction, spent) in cases) {
            out.add(CovenantFixtures.json(name, transaction, coinsOf(spent)).apply { addProperty("script", KachatNames.hex(spent.lockingScript)) })
        }
        File(path!!).writeText(out.toString())
    }
}
