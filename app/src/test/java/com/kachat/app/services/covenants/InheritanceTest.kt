package com.kachat.app.services.covenants

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.CovenantFixtures.KAS
import com.kachat.app.services.covenants.CovenantFixtures.coin
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaNetwork
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Calendar
import java.util.TimeZone

/**
 * Inheritance Vaults (contracts/inheritance*.sil) against silverc's own output, byte for byte, their backup, how the one a
 * vault is left to finds it, and the transactions K signs (iOS 0c5a227d `InheritanceSelfTest`, every one of its checks).
 * With KACHAT_INHERIT_OUT (or KACHAT_INHERITANCE_OUT) set to a path, [writeForTheScriptEngine] writes Android's own for
 * Kaspa's script engine to judge (scripts/inheritance_check there, which also tries everything a thief could).
 */
class InheritanceTest {
    private val root = CovenantKeys.root(ByteArray(64) { 0x07 })
    private val today = InheritanceClock.DAYS.now()
    private val id = InheritanceID(generation = 1, slot = 4, months = 18, madeDay = InheritanceID.FIRST_DAY + 20, nonce = 9)
    private val key = InheritanceSeal.ownerKey(root, id.place)
    private val backupKey = InheritanceSeal.backupKey(root, id.place)
    private val trusted = byteArrayOf(0x20) + ByteArray(32) { 0x55 } + byteArrayOf(0xac.toByte())
    private val reset = KachatNames.Codec.p2shScript(byteArrayOf(0x52))
    private val seal = InheritanceSeal.of(root, id.place, reset)!!
    private val contract = Inheritance(seal.bytes, id.mark, id.limitDays, trusted)
    private val day = today + 200

    private fun hex(n: Int) = "%02x".format(n)

    private fun coin(n: Int, kas: Long, day: Int, on: Inheritance = contract): Inheritance.Coin =
        Inheritance.Coin(coin(hex(n).repeat(32), 0, kas * KAS, on.lockingScript(day)), day)

    private class Case(val name: String, val transaction: RawTransaction, val coins: List<UtxoEntry>)

    @Test
    fun `the scripts are silverc's, byte for byte`() {
        // scripts/inheritance_check/compile.py's output: vault a1a2a3, the seal 5555..., a key's script or a script's
        val compiled = JsonParser.parseString(javaClass.classLoader!!.getResource("covenants/inheritance.silverc.json")!!.readText()).asJsonObject
        val sealed = ByteArray(24) { 0x55 }
        val kinds = mapOf(
            "key" to byteArrayOf(0x20) + ByteArray(32) { 0x77 } + byteArrayOf(0xac.toByte()),
            "script" to byteArrayOf(0xaa.toByte(), 0x20) + ByteArray(32) { 0x66 } + byteArrayOf(0x87.toByte()),
        )
        val tags = Inheritance.tagsForTest.mapValues { KachatNames.hex(it.value) }
        val mark = byteArrayOf(0xa1.toByte(), 0xa2.toByte(), 0xa3.toByte())
        var matches = 0
        for (name in compiled.keySet()) {
            val made = compiled.getAsJsonObject(name)
            val parts = name.split(":")
            val ok = when (parts[0]) {
                "vault", "minutes" -> {
                    val clock = if (parts[0] == "minutes") InheritanceClock.MINUTES else InheritanceClock.DAYS
                    val one = Inheritance(sealed, mark, parts[3].toInt(), kinds.getValue(parts[1]), clock)
                    made.get("script").asString == KachatNames.hex(one.redeem(parts[2].toInt())) && listOf("checkIn", "claim", "end").all { made.get(it).asString == tags[it] }
                }
                "beacon" -> made.get("script").asString == KachatNames.hex(InheritanceBeacon.redeem(kinds.getValue(parts[1]))) && made.get("take").asString == tags["take"]
                "marker" -> made.get("script").asString == KachatNames.hex(InheritanceMarker.redeem(sealed, parts[1].toInt())) && made.get("take").asString == tags["take"]
                else -> false
            }
            assertTrue(name, ok)
            matches += 1
        }
        assertEquals(33, matches)
    }

    /** Every transaction K makes of these, as iOS `InheritanceSelfTest` writes them out. */
    private fun cases(): List<Case> {
        val cases = ArrayList<Case>()
        fun add(name: String, transaction: RawTransaction, coins: List<Inheritance.Coin>) = cases.add(Case(name, transaction, coins.map { it.utxo }))
        fun addUtxos(name: String, transaction: RawTransaction, coins: List<UtxoEntry>) = cases.add(Case(name, transaction, coins))
        val one = listOf(coin(1, 100, day))
        val eight = (1..8).map { coin(it, it * 10L, day) }
        val mixed = listOf(coin(11, 50, day), coin(12, 5, today + 3), coin(13, 7, today - 2))
        add("check in, one coin", contract.checkIn(one, today, seal, key), one)
        add("check in, eight coins", contract.checkIn(eight, today, seal, key), eight)
        add("check in, coins of different days", contract.checkIn(mixed, today, seal, key), mixed)
        add("claim", contract.claim(coin(21, 100, today - 1)), listOf(coin(21, 100, today - 1)))
        add("check in, at the most it can pay", contract.checkIn(eight, today, seal, key, feeRate = 1_000_000.0), eight)
        add("end early, at the most it can pay", contract.end(eight, seal, key, feeRate = 1_000_000.0), eight)
        add("claim, at the most it can pay", contract.claim(coin(21, 100, today - 1), feeRate = 1_000_000.0), listOf(coin(21, 100, today - 1)))
        add("end early, one coin", contract.end(one, seal, key), one)
        add("end early, eight coins", contract.end(eight, seal, key), eight)
        add("end early, coins of different days", contract.end(mixed, seal, key), mixed)
        // testnet's one-day limit: a day more from today, then claimed
        val brief = listOf(today + 1, today).mapIndexed { n, at -> Inheritance.Coin(coin(hex(60 + n).repeat(32), 0, 500_000_000L, quick.lockingScript(at)), at) }
        add("check in, one day's limit", quick.checkIn(listOf(brief[0]), today, seal, key), listOf(brief[0]))
        add("claim, one day's limit", quick.claim(brief[1]), listOf(brief[1]))
        add("end early, one day's limit", quick.end(listOf(brief[0]), seal, key), listOf(brief[0]))
        // testnet's five minutes: the same three, counted in minutes
        val minute = five.clock.now()
        val minutes = listOf(minute + 3, minute).mapIndexed { n, at -> Inheritance.Coin(coin(hex(0x64 + n).repeat(32), 0, 500_000_000L, fiveContract.lockingScript(at)), at) }
        add("check in, five minutes", fiveContract.checkIn(listOf(minutes[0]), minute, seal, key), listOf(minutes[0]))
        add("claim, five minutes", fiveContract.claim(minutes[1]), listOf(minutes[1]))
        add("end early, five minutes", fiveContract.end(listOf(minutes[0]), seal, key), listOf(minutes[0]))
        // the backup paid from its temporary address, and taken back: what tells the one it's left to, and a vault's coin
        addUtxos("backup, the first half of what tells them", firstHalf(), listOf(funded))
        val own = InheritanceBeacon.own(crowd, seal.bytes)!!
        addUtxos("backup, what tells them taken back", InheritanceBeacon.take(own, trusted, seal, backupKey, home), own)
        addUtxos("backup, a vault's coin taken back", InheritanceMarker.take(listOf(marked), seal, backupKey, home), listOf(marked))
        return cases
    }

    private val short = InheritanceID(generation = 1, slot = 5, months = InheritanceID.TEST_DAY, madeDay = InheritanceID.FIRST_DAY + 20, nonce = 3)
    private val quick = Inheritance(seal.bytes, short.mark, short.limitDays, trusted)
    private val five = InheritanceID(generation = 1, slot = 6, months = InheritanceID.TEST_MINUTES, madeDay = today, nonce = 2)
    private val fiveContract = Inheritance(seal.bytes, five.mark, five.limitDays, trusted, five.clock)
    private val fund = InheritanceData.place(InheritanceData.fundKey(root, id.place))!!
    private val fundScript = ContractSpend.script(fund.address)
    private val funded = coin("71".repeat(32), 0, 1_000_000_000L, fundScript, fund.address)
    private val beacon = InheritanceBeacon.address(trusted)!!
    private val beaconScript = KachatNames.Codec.p2shScript(InheritanceBeacon.redeem(trusted))
    private val amounts = InheritanceBeacon.amounts(seal.bytes)
    private val home = byteArrayOf(0x20) + ByteArray(32) { 0x56 } + byteArrayOf(0xac.toByte())
    private val marked = coin("91".repeat(32), 0, InheritanceMarker.amount(id), KachatNames.Codec.p2shScript(InheritanceMarker.redeem(seal.bytes)))

    private fun firstHalf(): RawTransaction = InheritancePayment(amounts.subList(0, 4).map { beacon to it }).transaction(fund, listOf(funded))

    private fun left(amounts: List<Long>, n: Int, score: Long = 5L): List<UtxoEntry> =
        amounts.mapIndexed { index, amount -> coin(hex(n).repeat(32), index, amount, beaconScript, beacon, score) }

    private val halves = left(amounts.subList(0, 4), 0x81) + left(amounts.subList(4, 8), 0x82)
    private val others = InheritanceSeal.of(CovenantKeys.root(ByteArray(64) { 0x09 }), 0, reset)!!

    // with somebody else's there too, and coins that are nothing
    private val crowd = left(InheritanceBeacon.amounts(others.bytes).subList(0, 4), 0x83, 2) + left(listOf(5L, 900_000_000L), 0x84) + halves.shuffled() +
        left(InheritanceBeacon.amounts(others.bytes).subList(4, 8), 0x85, 9)

    @Test
    fun `each goes only where it may`() {
        val one = listOf(coin(1, 100, day))
        assertEquals(listOf(KachatNames.hex(contract.lockingScript(today + id.limitDays))), contract.checkIn(one, today, seal, key).outputs.map { it.scriptPublicKey.scriptPublicKey })
        assertEquals(listOf(KachatNames.hex(trusted)), contract.claim(one[0]).outputs.map { it.scriptPublicKey.scriptPublicKey })
        assertEquals(listOf(KachatNames.hex(reset)), contract.end(one, seal, key).outputs.map { it.scriptPublicKey.scriptPublicKey })
    }

    @Test
    fun `histories and the explorer know each spend`() {
        for (case in cases()) {
            if (case.name.startsWith("backup")) continue
            val expected = when {
                case.name.startsWith("check in") -> ExplorerTxKind.INHERITANCE_CHECKED_IN
                case.name.startsWith("claim") -> ExplorerTxKind.INHERITANCE_CLAIMED
                else -> ExplorerTxKind.INHERITANCE_ENDED
            }
            for (input in case.transaction.inputs) {
                assertEquals(case.name, expected, CovenantReader.kind(listOf(input.signatureScript), emptyList(), ""))
                assertTrue(case.name, CovenantReader.isLong(input.signatureScript))
            }
        }
    }

    @Test
    fun `every vault reads back from its marker coin, each with keys of its own`() {
        val ids = listOf(
            listOf(0, 0, 1, 0, 1), listOf(0, 31, 120, 8_191, 15), listOf(31, 7, 18, 400, 0), listOf(3, 12, 6, 1, 8),
            listOf(2, 9, InheritanceID.TEST_DAY, 30, 5), listOf(1, 5, 18, 20, 9),
        ).map { InheritanceID(it[0], it[1], it[2], InheritanceID.FIRST_DAY + it[3], it[4]) } + id
        val seals = ids.mapNotNull { InheritanceSeal.of(root, it.place, reset) }
        for (one in ids) {
            assertTrue(one.isValid(KaspaNetwork.Type.TESTNET))
            assertEquals(one, InheritanceMarker.id(InheritanceMarker.amount(one), one.generation, one.slot, KaspaNetwork.Type.TESTNET))
            assertEquals(one.generation * 32 + one.slot, one.place)
        }
        assertEquals(ids.size, seals.map { KachatNames.hex(it.bytes) }.toSet().size)
        assertEquals(2 * ids.size, (seals.map { KachatNames.hex(it.owner) } + seals.map { KachatNames.hex(it.backup) }).toSet().size)
        assertEquals(ids.size, seals.mapNotNull { InheritanceMarker.address(it.bytes) }.toSet().size)
        assertEquals(ids.size, ids.zip(seals).map { (one, its) -> Inheritance(its.bytes, one.mark, one.limitDays, trusted).address(day) }.toSet().size)
        val places = ids.flatMap { one -> (InheritanceData.places(root, InheritanceData.Item.Trusted(one)) + InheritanceData.places(root, InheritanceData.Item.Reset(one.generation))).map { it.address } }
        assertEquals(12 * (ids.size + 5), places.toSet().size)
    }

    @Test
    fun `each address back from its 12 amounts, and nothing from other words or another vault`() {
        val other = CovenantKeys.root(ByteArray(64) { 0x08 })
        val first = InheritanceID(0, 0, 1, InheritanceID.FIRST_DAY, 1)
        val scripts = listOf(
            trusted, reset, byteArrayOf(0x21, 0x02) + ByteArray(32) { 0x33 } + byteArrayOf(0xab.toByte()),
            byteArrayOf(0x21, 0x03) + ByteArray(32) { 0x34 } + byteArrayOf(0xab.toByte()),
        )
        for (script in scripts) {
            for (item in listOf(InheritanceData.Item.Reset(2), InheritanceData.Item.Trusted(id))) {
                val amounts = InheritanceData.encode(script, root, item)!!
                assertEquals(InheritanceData.COINS, amounts.size)
                val nudged = amounts.toMutableList().also { it[5] = it[5] + 1 }
                assertTrue(InheritanceData.decode(amounts, root, item)!!.contentEquals(script))
                assertNull(InheritanceData.decode(amounts, other, item))
                assertNull(InheritanceData.decode(amounts, root, InheritanceData.Item.Reset(3)))
                assertNull(InheritanceData.decode(amounts, root, InheritanceData.Item.Trusted(first)))
                assertNull(InheritanceData.decode(nudged, root, item))
                // strangers' coins at some of the places, before the own ones or after (audit 2026-12-17 I1)
                val crowded = amounts.mapIndexed { i, a -> if (i % 4 == 0) listOf(InheritanceData.BASE + 77, a, InheritanceData.BASE + 9, 5L) else listOf(a, InheritanceData.BASE + 3) }
                assertTrue(InheritanceData.read(crowded, root, item)!!.contentEquals(script))
                assertNull(InheritanceData.read(amounts.mapIndexed { i, a -> if (i == 2) listOf(InheritanceData.BASE + 77) else listOf(a) }, root, item))
            }
        }
    }

    @Test
    fun `whoever it's left to finds it from the Trusted Address alone`() {
        val own = InheritanceBeacon.own(crowd, seal.bytes)!!
        val found = InheritanceBeacon.seals(crowd).map { KachatNames.hex(it) }
        val read = InheritanceMarker.ids(listOf(marked), 0, 0).first()
        val theirs = Inheritance(seal.bytes, read.mark, read.limitDays, trusted)
        assertEquals(amounts, own.map { it.utxoEntry.amount })
        assertTrue(KachatNames.hex(seal.bytes) in found)
        assertTrue(KachatNames.hex(others.bytes) in found)
        assertEquals(id.madeDay, read.madeDay)
        assertEquals(contract.address(day), theirs.address(day))
        assertTrue(InheritanceBeacon.missing(crowd, seal.bytes).isEmpty())
        assertEquals(listOf(1), InheritanceBeacon.missing(halves.subList(0, 4), seal.bytes))
        assertNull(InheritanceBeacon.own(halves.subList(0, 7), seal.bytes))
        val first = firstHalf()
        assertEquals(5, first.outputs.size)
        assertEquals(amounts.subList(0, 4), first.outputs.take(4).map { it.amount })
        assertTrue(first.outputs.all { it.amount >= 20_000_000L })
    }

    @Test
    fun `the temporary address filled with exactly what it works out pays both halves`() {
        for (bytes in listOf(ByteArray(24), seal.bytes, ByteArray(24) { 0xff.toByte() })) {
            val parts = InheritanceBeacon.amounts(bytes)
            val payments = listOf(InheritancePayment(parts.subList(0, 4).map { beacon to it }), InheritancePayment(parts.subList(4, 8).map { beacon to it }))
            fun on(sompi: Long, n: String, index: Int) = coin(n.repeat(32), index, sompi, fundScript, fund.address, 0L)
            fun fee(tx: RawTransaction, from: Long) = from - tx.outputs.sumOf { it.amount }
            val trial = 10_000_000_000L
            val a = payments[0].transaction(fund, listOf(on(trial, "a1", 0)))
            val b = payments[1].transaction(fund, listOf(on(trial, "a1", 0)))
            val total = parts.sum() + fee(a, trial) + fee(b, trial)
            val one = payments[0].transaction(fund, listOf(on(total, "a2", 0)))
            assertEquals(5, one.outputs.size)
            val two = payments[1].transaction(fund, listOf(on(one.outputs[4].amount, "a3", 4)))
            assertEquals(parts.subList(4, 8), two.outputs.map { it.amount })
            assertEquals(parts.subList(0, 4), one.outputs.take(4).map { it.amount })
            assertTrue(fee(two, one.outputs[4].amount) < 1_000_000L)
        }
    }

    @Test
    fun `two made in one place on two phones are both found`() {
        val twin = InheritanceID(id.generation, id.slot, 6, id.madeDay + 3, 4)
        val twins = listOf(marked, coin("93".repeat(32), 0, InheritanceMarker.amount(twin), marked.utxoEntry.scriptPublicKey.scriptPublicKey.let(KachatNames::unhex), score = 7L))
        val kept = listOf(id, twin).mapNotNull { InheritanceData.places(root, InheritanceData.Item.Trusted(it)).firstOrNull()?.address }
        assertEquals(id.place, twin.place)
        assertEquals(2, kept.toSet().size)
        assertEquals(listOf(id, twin), InheritanceMarker.ids(twins, id.generation, id.slot, network = KaspaNetwork.Type.MAINNET))
    }

    @Test
    fun `with a crowd of somebody's coins there, the two that landed together are still tried`() {
        val busy = (0 until 400).flatMap { n ->
            val score = if (n < 200) 1_000L + n * 50 else 90_000L + n * 50
            val txId = "%064x".format(1_000_000 + n)
            (0 until 4).map { part -> coin(txId, part, 45_000_000L + n * 4 + part, beaconScript, beacon, score) }
        }
        val all = busy + left(amounts.subList(0, 4), 0x81, 50_000) + left(amounts.subList(4, 8), 0x82, 50_012)
        assertTrue(InheritanceBeacon.seals(all).any { it.contentEquals(seal.bytes) })
    }

    @Test
    fun `a speck or a little on an ended day never moves the vault's own end`() {
        val isOver: (Int) -> Boolean = { it <= today }
        val plain = InheritanceStanding(mapOf(day to 100 * KAS), isOver)
        assertEquals(day, plain.day)
        assertEquals(0L, plain.ended)
        assertEquals(0L, plain.sooner)
        val beside = InheritanceStanding(mapOf(day to 100 * KAS, today - 3 to KAS / 5, today + 1 to KAS / 5), isOver)
        assertEquals(day, beside.day)
        assertEquals(KAS / 5, beside.ended)
        assertEquals(KAS / 5, beside.sooner)
        assertEquals(today + 1, beside.soonerDay)
        val over = InheritanceStanding(mapOf(today - 3 to 100 * KAS, today - 9 to KAS), isOver)
        assertEquals(today - 3, over.day)
        assertEquals(101 * KAS, over.ended)
        val mostly = InheritanceStanding(mapOf(today to 100 * KAS, day to KAS), isOver)
        assertEquals(day, mostly.day)
        assertEquals(100 * KAS, mostly.ended)
    }

    @Test
    fun `a day before 1970 is never signed`() {
        val one = listOf(coin(1, 100, day))
        for (bad in listOf(-1, -today, 0)) assertTrue(runCatching { contract.checkIn(one, bad, seal, key) }.isFailure)
    }

    @Test
    fun `every vault is paid for from an address of its own`() {
        val funds = (0 until InheritanceData.RESET_FUNDS + InheritanceData.GENERATIONS).mapNotNull { InheritanceData.fund(root, it)?.address }
        val datas = InheritanceData.places(root, InheritanceData.Item.Reset(1)) + InheritanceData.places(root, InheritanceData.Item.Trusted(id))
        assertEquals(1_056, funds.size)
        assertEquals(funds.size, funds.toSet().size)
        assertEquals(fund.address, funds[id.place])
        assertTrue(funds.toSet().intersect(datas.map { it.address }.toSet()).isEmpty())
        // another Reset Address most often gets another setup, and the same one the same
        val setups = (0 until 64).map { InheritanceData.firstSetup(byteArrayOf(0x20) + ByteArray(32) { _ -> it.toByte() } + byteArrayOf(0xac.toByte())) }.toSet()
        assertTrue(setups.size > 8)
        assertTrue(setups.all { it in 0 until InheritanceData.GENERATIONS })
        assertEquals(InheritanceData.firstSetup(reset), InheritanceData.firstSetup(reset))
    }

    @Test
    fun `none of the owner's keys, nor the Reset Address, is on chain before it's used`() {
        for (script in listOf(contract.redeem(day), InheritanceBeacon.redeem(trusted), InheritanceMarker.redeem(seal.bytes))) {
            val text = KachatNames.hex(script)
            for (secret in listOf(seal.owner, seal.backup, reset.copyOfRange(2, reset.size - 1))) assertTrue(KachatNames.hex(secret) !in text)
        }
    }

    @Test
    fun `the test limits are testnet's alone`() {
        val testCoins = listOf(short, InheritanceID(1, 5, InheritanceID.TEST_MINUTES, InheritanceID.FIRST_DAY, 1)).map {
            coin("92".repeat(32), 0, InheritanceMarker.amount(it), ByteArray(0))
        }
        assertTrue(!short.isValid(KaspaNetwork.Type.MAINNET))
        assertTrue(InheritanceMarker.ids(testCoins, 1, 5, network = KaspaNetwork.Type.MAINNET).isEmpty())
        assertTrue(id.isValid(KaspaNetwork.Type.MAINNET))
        assertTrue(short.isValid(KaspaNetwork.Type.TESTNET))
        assertEquals(2, InheritanceMarker.ids(testCoins, 1, 5, network = KaspaNetwork.Type.TESTNET).size)
        assertEquals(2, short.limitDays)
        // put in today it ends where it's first looked for, and a check-in the same day puts it off
        assertEquals(short.limitDays - 1, InheritanceID.firstDays(short.months))
        assertEquals(InheritanceID.limitDays(18), InheritanceID.firstDays(18))
        val brief = Inheritance.Coin(coin("3c".repeat(32), 0, 500_000_000L, quick.lockingScript(today + 1)), today + 1)
        assertEquals(listOf(KachatNames.hex(quick.lockingScript(today + 2))), quick.checkIn(listOf(brief), today, seal, key).outputs.map { it.scriptPublicKey.scriptPublicKey })

        // five minutes, counted in minutes
        val minute = five.clock.now()
        val fiveCoin = Inheritance.Coin(coin("64".repeat(32), 0, 500_000_000L, fiveContract.lockingScript(minute + 3)), minute + 3)
        val putOff = fiveContract.checkIn(listOf(fiveCoin), minute, seal, key)
        val real = InheritanceID(1, 7, 18, InheritanceID.FIRST_DAY + 2, 1)
        assertTrue(five.isValid(KaspaNetwork.Type.TESTNET) && !five.isValid(KaspaNetwork.Type.MAINNET))
        assertEquals(InheritanceClock.MINUTES, five.clock)
        assertEquals(InheritanceClock.DAYS, short.clock)
        assertEquals(InheritanceClock.DAYS, id.clock)
        assertTrue(minute + 8 in five.ends && minute in five.ends)
        assertEquals(listOf(KachatNames.hex(fiveContract.lockingScript(minute + 8))), putOff.outputs.map { it.scriptPublicKey.scriptPublicKey })
        assertTrue(five.clock.isOver(minute) && !five.clock.isOver(minute + 2))
        assertTrue(kotlin.math.abs((five.clock.date(minute + 8) - System.currentTimeMillis()) / 1000.0 - 300) <= 61)
        assertTrue(today + real.limitDays in real.ends && InheritanceID.FIRST_DAY + 2 + real.limitDays in real.ends)
    }

    @Test
    fun `each limit is at least as long as its months`() {
        for (months in 1..InheritanceID.MAXIMUM_MONTHS) {
            val from = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = 1_797_000_000_000L }
            val to = (from.clone() as Calendar).apply { add(Calendar.MONTH, months) }
            val exact = Math.round((to.timeInMillis - from.timeInMillis) / 86_400_000.0).toInt()
            assertTrue("$months", kotlin.math.abs(InheritanceID.limitDays(months) - exact) <= 4)
        }
    }

    @Test
    fun `the next deposit never ends with what whoever it's left to put there`() {
        fun deposit(held: Map<Int, Long>, whole: Int = 366, isTest: Boolean = false) = InheritanceManager.depositDay(held, today = 1_000, whole = whole, isTest = isTest)
        assertEquals(1_366, deposit(emptyMap()))
        assertEquals(1_366, deposit(mapOf(1_001 to KAS / 2)))
        assertEquals(1_366, deposit(mapOf(1_001 to KAS)))
        assertEquals(1_366, deposit(mapOf(1_001 to 5_000 * KAS)))
        assertEquals(1_366, deposit(mapOf(1_182 to 50 * KAS)))
        assertEquals(1_300, deposit(mapOf(1_300 to 50 * KAS)))
        assertEquals(1_300, deposit(mapOf(1_300 to 50 * KAS, 1_001 to KAS)))
        assertEquals(1_300, deposit(mapOf(1_300 to 50 * KAS, 1_360 to KAS / 4)))
        assertEquals(1_366, deposit(mapOf(900 to 50 * KAS)))
        assertEquals(1_366, deposit(mapOf(1_300 to 50 * KAS), isTest = true))
    }

    @Test
    fun `ten years of a vault's addresses are worked out quickly`() {
        val began = System.nanoTime()
        val addresses = contract.addresses(today..today + 3_652)
        val took = (System.nanoTime() - began) / 1e9
        assertEquals(3_653, addresses.size)
        println("INHERIT addresses ${addresses.size} in ${"%.2f".format(took)} s")
    }

    @Test
    fun writeForTheScriptEngine() {
        val path = System.getenv("KACHAT_INHERIT_OUT") ?: System.getenv("KACHAT_INHERITANCE_OUT")
        assumeTrue(!path.isNullOrEmpty())
        val all = cases()
        val out = JsonObject().apply { add("cases", JsonArray().apply { all.forEach { add(CovenantFixtures.json(it.name, it.transaction, it.coins)) } }) }
        File(path!!).writeText(out.toString())
        println("INHERIT cases ${all.size}")
    }
}
