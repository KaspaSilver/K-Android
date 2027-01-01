package com.kachat.app.services.covenants

import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.explorer.ExplorerTxKind
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaMass
import com.kachat.app.util.KaspaNetwork
import java.security.MessageDigest

// Inheritance Vaults (owner, 2026-12-16; iOS 8004db51..0c5a227d Inheritance.swift): Kaspa kept until a date, which Check In
// moves on, and which goes to the Trusted Address if nobody does. End Early sends it to the Reset Address, the only other
// place. contracts/inheritance*.sil in the iPhone repository; MESSAGING.md "Covenants: Inheritance Vaults". Everything here
// is byte for byte the iPhone's: an address depends on all of it (InheritanceTest, scripts/inheritance_check).

/**
 * What a vault's end is counted in, since 1970 (UTC): days, or on testnet minutes, for one that goes through everything in
 * five (owner, 2026-12-16). Wherever this says a day, it's one of these.
 */
enum class InheritanceClock(val millis: Long, /** Seconds: the network's clock is the middle of its last blocks' times. */ val lag: Long) {
    DAYS(86_400_000L, 7_200L),
    MINUTES(60_000L, 180L);

    /** Today, or this minute, as the network would have it. [at]: epoch milliseconds. */
    fun now(at: Long = System.currentTimeMillis()): Int = ((at / 1000.0 - lag) / (millis / 1000.0)).toInt()

    /** Epoch milliseconds a day begins. */
    fun date(day: Int): Long = day.toLong() * millis

    /** Over as the network has it: it can be claimed. */
    fun isOver(day: Int): Boolean = day <= now()

    /** When the network will have it over, epoch milliseconds. */
    fun claimable(day: Int): Long = date(day) + lag * 1000
}

/**
 * Which inheritance vault (owner, 2026-12-16): its setup (its Reset Address), its place among the setup's, its limit in
 * months, the day it was made and a small random number, in one whole number. All of it is in the marker coin, so the
 * account's words find it again on any full node.
 */
data class InheritanceID(val raw: Long) : Comparable<InheritanceID> {
    constructor(generation: Int, slot: Int, months: Int, madeDay: Int, nonce: Int) : this(
        ((((generation.toLong() * SLOTS + slot) * 128 + months) * DAYS + (madeDay - FIRST_DAY)) * NONCES + nonce),
    )

    val nonce: Int get() = (raw % NONCES).toInt()
    val madeDay: Int get() = (raw / NONCES % DAYS).toInt() + FIRST_DAY
    val months: Int get() = (raw / NONCES / DAYS % 128).toInt()
    val slot: Int get() = (raw / NONCES / DAYS / 128 % SLOTS).toInt()

    /** Its setup and slot: what its keys are made of. */
    val place: Int get() = (raw shr 24).toInt()
    val generation: Int get() = (raw / NONCES / DAYS / 128 / SLOTS).toInt()
    val isValid: Boolean get() = isValid(KaspaNetwork.launch)

    /** The test limits only on testnet, read from a coin too: anyone can leave one (audit 2026-12-16 S3). */
    fun isValid(network: KaspaNetwork.Type): Boolean =
        raw > 0 && generation < InheritanceData.GENERATIONS &&
            (months in 1..MAXIMUM_MONTHS || (isTest && network != KaspaNetwork.Type.MAINNET))

    /** Its limit, the day it was made and its random number: what its marker coin says. Never changed. */
    val low: Int get() = (raw and 0xff_ffffL).toInt()
    val mark: ByteArray get() = byteArrayOf((low shr 16 and 0xff).toByte(), (low shr 8 and 0xff).toByte(), (low and 0xff).toByte())

    val limitDays: Int get() = limitDays(months)
    val isTest: Boolean get() = months == TEST_DAY || months == TEST_MINUTES
    val clock: InheritanceClock get() = clock(months)

    /**
     * Where its Kaspa could first end: never before the whole limit from the start of the day it was made (a check-in only
     * moves it later). One made by a phone whose clock ran ahead is looked for from today (audit 2026-12-16 I6).
     */
    val firstEnd: Int
        get() {
            val made = minOf(madeDay, InheritanceClock.DAYS.now())
            return (if (clock == InheritanceClock.DAYS) made else made * 1_440) + limitDays - 1
        }

    /** Every end it could have, up to one made now. */
    val ends: IntRange get() = firstEnd..maxOf(firstEnd, clock.now() + 1 + limitDays)

    override fun compareTo(other: InheritanceID): Int =
        if (months == other.months) raw.compareTo(other.raw) else months.compareTo(other.months)

    companion object {
        const val SLOTS = 32
        const val NONCES = 16
        /** Years and months, up to ten years. */
        const val MAXIMUM_MONTHS = 120

        /** The longest a new one gets, two years (owner, 2026-12-30): a check-in starts it again whenever its owner likes, and whoever
         *  it's left to never waits longer. It can go up later; a vault keeps the limit it was made with. */
        const val LONGEST_NEW_MONTHS = 24
        /** In place of the months: one day, to try a claim out (owner, 2026-12-16). Testnet only; still read, not made. */
        const val TEST_DAY = 127
        /** And five minutes, to go through everything (owner, 2026-12-16). Testnet only too. */
        const val TEST_MINUTES = 126
        /** 2026-12-01, in days since 1970: the first day any was made. */
        const val FIRST_DAY = 20_788
        private const val DAYS = 8_192
        /** The last day one can be made (May 2049): no room in the marker coin for a later one (audit 2026-12-16 I11). */
        const val LAST_DAY = FIRST_DAY + DAYS - 1

        fun of(generation: Int, slot: Int, low: Int): InheritanceID =
            InheritanceID(((generation.toLong() * SLOTS + slot) shl 24) or (low.toLong() and 0xff_ffffL))

        /**
         * A limit in whole days, never shorter than its months: an average month is 30.436875 days, and a day more for the
         * one it's counted from. Eight minutes for the test one: what the network's clock is behind comes off it, which
         * leaves five. Never changed.
         */
        fun limitDays(months: Int): Int = when (months) {
            TEST_MINUTES -> 8
            TEST_DAY -> 2
            else -> ((months.toLong() * 30_436_875L + 999_999L) / 1_000_000L).toInt() + 1
        }

        /** How many days from today Kaspa put in an empty one ends: the testnet day's is one short of its limit. */
        fun firstDays(months: Int): Int = if (months == TEST_DAY) 1 else limitDays(months)

        fun clock(months: Int): InheritanceClock = if (months == TEST_MINUTES) InheritanceClock.MINUTES else InheritanceClock.DAYS
    }
}

/**
 * What's in a vault, as its card says it (audit 2026-12-16 I10): anyone can send a little to any day's address, so the day
 * shown is the one a real part of it ends, with what ended already and what ends before it told apart.
 */
class InheritanceStanding(held: Map<Int, Long>, isOver: (Int) -> Boolean) {
    /** The first day a tenth or more of what still runs ends; with nothing running, the day most of it ended. */
    val day: Int?
    /** What can be claimed now. */
    val ended: Long
    /** What ends before [day]. */
    val sooner: Long
    val soonerDay: Int?

    init {
        fun sum(days: Map<Int, Long>) = days.values.fold(0L) { a, b -> ContractSpend.plus(a, b) }
        val over = held.filter { isOver(it.key) }
        val running = held.filter { !isOver(it.key) }
        val least = sum(running) / 10
        val first = running.filter { it.value >= least }.keys.minOrNull()
        val before = running.filter { first != null && it.key < first }
        day = first ?: over.entries.maxByOrNull { it.value }?.key
        ended = sum(over)
        sooner = sum(before)
        soonerDay = before.keys.minOrNull()
    }
}

/**
 * What a vault hides behind 24 bytes: the key that checks in and ends it, the one that takes its backup back, and the Reset
 * Address. Shown only when it's used. Every vault has keys, a Trusted Address and a funding address of its own (owner,
 * 2026-12-16), so whoever one is left to finds nothing of the others.
 */
class InheritanceSeal(
    /** X-only, both: from the account's words. */
    val owner: ByteArray,
    val backup: ByteArray,
    val reset: ByteArray,
) {
    private val hidden: ByteArray get() = KachatNames.blake2b256(backup)
    private val versioned: ByteArray get() = byteArrayOf(0, 0) + reset
    val bytes: ByteArray by lazy { KachatNames.blake2b256(owner + hidden + versioned).copyOf(24) }

    /** Shown to a vault: not the backup key itself, so using the owner's key never gives the backup away. */
    internal val shownToVault: ByteArray get() = pushed(owner) + pushed(hidden) + pushed(versioned)
    internal val shownToBackup: ByteArray get() = pushed(owner) + pushed(backup) + pushed(versioned)

    companion object {
        fun ownerKey(root: ByteArray, place: Int): ByteArray = CovenantKeys.derive(root, "inherit:3:$place:owner", 32)
        fun backupKey(root: ByteArray, place: Int): ByteArray = CovenantKeys.derive(root, "inherit:3:$place:backup", 32)

        fun of(root: ByteArray, place: Int, reset: ByteArray): InheritanceSeal? {
            val owner = CovenantKeys.xOnly(ownerKey(root, place)) ?: return null
            val backup = CovenantKeys.xOnly(backupKey(root, place)) ?: return null
            return InheritanceSeal(owner, backup, reset)
        }

        private fun pushed(data: ByteArray): ByteArray = byteArrayOf(data.size.toByte()) + data
    }
}

/**
 * An inheritance vault's contract (contracts/inheritance.sil): everything in it but the day it ends. None of it can move
 * anything early. Whoever it's left to works all of it out from the Trusted Address alone ([InheritanceBeacon]). The day is
 * a date, not an age in blocks: limits are years, and the network may make blocks faster by then.
 */
class Inheritance(
    /** [InheritanceSeal.bytes]. */
    val seal: ByteArray,
    /** [InheritanceID.mark]. */
    val mark: ByteArray,
    val limitDays: Int,
    /** Where it goes if its owner stops checking in: a script. */
    val trusted: ByteArray,
    val clock: InheritanceClock = InheritanceClock.DAYS,
) {
    override fun equals(other: Any?): Boolean = other is Inheritance && seal.contentEquals(other.seal) && mark.contentEquals(other.mark) &&
        limitDays == other.limitDays && trusted.contentEquals(other.trusted) && clock == other.clock

    override fun hashCode(): Int = ((seal.contentHashCode() * 31 + mark.contentHashCode()) * 31 + limitDays) * 31 + trusted.contentHashCode()

    /** All of it after the day, the same whatever the day: it names its own length, to put a new day in. */
    val tail: ByteArray by lazy {
        fun made(length: Int): ByteArray {
            val time = pushed(clock.millis) + Piece.afterUnit
            return joined(
                byteArrayOf(mark.size.toByte()), mark, Piece.start, seal, Piece.limit, time, byteArrayOf(0x56, 0x79), pushed(limitDays.toLong()),
                Piece.length, pushed(length.toLong()), Piece.rest, pushed((HEAD_COUNT - length).toLong()), Piece.checkIn, time, Piece.pays,
                pushedScript(trusted), Piece.claim, seal, Piece.finish,
            )
        }
        var length = 860
        var script = made(length)
        // its length is in it: until they agree
        while (script.size + 10 != length) {
            length = script.size + 10
            script = made(length)
        }
        script
    }

    fun redeem(day: Int): ByteArray = redeem(day, tail)
    fun lockingScript(day: Int): ByteArray = KachatNames.Codec.p2shScript(redeem(day))
    fun address(day: Int): String? = KachatNamesService.p2shAddress(lockingScript(day))

    /** The address of each of these days, lowercased. */
    fun addresses(days: IntRange): Map<String, Int> {
        val tail = tail
        val out = LinkedHashMap<String, Int>()
        for (day in days) {
            val address = KachatNamesService.p2shAddress(KachatNames.Codec.p2shScript(redeem(day, tail)))?.lowercase() ?: continue
            out.putIfAbsent(address, day)
        }
        return out
    }

    val trustedAddress: String? get() = InheritanceScripts.address(trusted)

    // Spending

    /** A coin and the day it ends. */
    class Coin(val utxo: UtxoEntry, val day: Int)

    class Failure(message: String) : IllegalArgumentException(message)

    private fun spend(
        coins: List<Coin>, arguments: ByteArray, tag: ByteArray, time: Long, privateKey: ByteArray?, to: ByteArray, feeRate: Double, cap: Long,
    ): RawTransaction {
        val tail = tail
        val total = ContractSpend.total(coins.map { it.utxo })
        return ContractSpend.build(
            pieces = coins.map { coin ->
                val redeem = redeem(coin.day, tail)
                ContractSpend.Piece(coin.utxo, redeem, KachatNames.Codec.p2shScript(redeem))
            },
            arguments = arguments, tag = tag, sigOps = 1, lockTime = time, sequence = 0L, payload = ByteArray(0), privateKey = privateKey,
        ) { least ->
            // at the network's own rate when it asks for more than the least, as a Timed Vault's way out
            val fee = priced(least, feeRate, moving = total, cap = cap)
            if (fee < total) listOf(ContractOutput(total - fee, to)) else null
        }
    }

    /** Check In: up to eight coins, whatever days they end, into one that ends the whole limit from [today]. */
    fun checkIn(coins: List<Coin>, today: Int, seal: InheritanceSeal, ownerKey: ByteArray, feeRate: Double = 0.0): RawTransaction {
        // a lock time reads a minus as a very late date
        if (today <= 0) throw Failure("bad day")
        return spend(
            coins, pushed(today.toLong()) + seal.shownToVault, CHECK_IN_TAG, today.toLong() * clock.millis, ownerKey,
            lockingScript(today + limitDays), feeRate, MAX_OWNER_FEE_SOMPI,
        )
    }

    /** Its day has come: one coin to the Trusted Address. Nobody's signature is needed. */
    fun claim(coin: Coin, feeRate: Double = 0.0): RawTransaction =
        spend(listOf(coin), ByteArray(0), CLAIM_TAG, coin.day.toLong() * clock.millis, null, trusted, feeRate, MAX_FEE_SOMPI)

    /** End Early: up to eight coins to the Reset Address, at any time. */
    fun end(coins: List<Coin>, seal: InheritanceSeal, ownerKey: ByteArray, feeRate: Double = 0.0): RawTransaction =
        spend(coins, seal.shownToVault, END_TAG, 0L, ownerKey, seal.reset, feeRate, MAX_OWNER_FEE_SOMPI)

    // The script, as silverc makes it (`InheritanceTest`, scripts/inheritance_check)
    private object Piece {
        private fun hex(text: String) = KachatNames.unhex(text)

        /** What it pays is tied to no contract (audit 2026-12-16 VR-1). */
        val free = hex("d520" + "00".repeat(32) + "87")
        val loop = hex("7652799f6376547978be93557a75785193537a757b75727b68".repeat(MAX_COINS))
        val start = hex("6c7604") + CHECK_IN_TAG + hex("876375567982599f697555798201209d7554798201209d755379825197009d7552798201419d75557955797e54797eaa0001187f18")
        val limit = hex("876952795679ac69b2009c695679")
        val afterUnit = hex("9576050088526a74a269b0")
        val length = hex("93765379a069b4519c697652790108527958cd7e010352797e7eb976c9")
        val rest = hex("94765193bc7c7eb976c976")
        val checkIn = hex("937cbc7eaa02000001aa7e01207e7c7e01877e00c38800b358a16900b3787853799458a169") + loop +
            hex("00c254790400e1f50594a269757575757575757575757575757551677604") + CLAIM_TAG + hex("87637578")
        // one output, or a version 0 transaction: never shared with another contract
        val pays = hex("b2009cb4519c9b69b976") + free + hex("6976c3")
        val claim = hex("876976c278be048096980094a26975757551677604") + END_TAG +
            hex("87637555798201209d7554798201209d755379825197009d7552798201419d75557955797e54797eaa0001187f18")
        val finish = hex("876952795679ac69b4519c6900") + free + hex("6900c35479876900b358a16900b3787853799458a169") + loop +
            hex("00c254790400e1f50594a2697575757575757575757551676a686868")
    }

    companion object {
        const val MAX_COINS = 8

        /**
         * The most the owner's own spends (a check-in, an end) may pay the network, as the contract has it: a limit is years,
         * and fees may rise far in that time (owner, 2026-12-16). A claim, which anyone can push through, may take a tenth.
         */
        const val MAX_OWNER_FEE_SOMPI = 100_000_000L
        const val MAX_FEE_SOMPI = 10_000_000L

        /** No more than this on one day's address is a speck anyone can leave there (audit 2026-12-16 I10). */
        const val SPECK_SOMPI = 5_000_000L

        internal val CHECK_IN_TAG = byteArrayOf(0x64, 0x10, 0x2a, 0xf3.toByte())
        internal val CLAIM_TAG = byteArrayOf(0x26, 0xaa.toByte(), 0x3f, 0xc0.toByte())
        internal val END_TAG = byteArrayOf(0x19, 0x80.toByte(), 0xf7.toByte(), 0x1c)

        /** What comes before the rest: the day, and which vault it is. */
        private const val HEAD_COUNT = 14

        fun redeem(day: Int, tail: ByteArray): ByteArray {
            val out = ByteArray(10 + tail.size)
            out[0] = 0x6b
            out[1] = 0x08
            var value = day.toLong()
            for (i in 0 until 8) {
                out[2 + i] = (value and 0xff).toByte()
                value = value shr 8
            }
            tail.copyInto(out, 10)
            return out
        }

        /** A script number, pushed: little-endian, its top bit the sign. 1 to 16 are one byte. */
        internal fun pushed(value: Long): ByteArray {
            if (value in 1..16) return byteArrayOf((0x50 + value).toByte())
            val bytes = ArrayList<Byte>()
            var rest = kotlin.math.abs(value)
            while (rest > 0) {
                bytes.add((rest and 0xff).toByte())
                rest = rest shr 8
            }
            if (bytes.isNotEmpty() && bytes.last().toInt() and 0x80 != 0) bytes.add(0)
            if (value < 0) bytes[bytes.size - 1] = (bytes.last().toInt() or 0x80).toByte()
            return byteArrayOf(bytes.size.toByte()) + bytes.toByteArray()
        }

        private fun pushedScript(script: ByteArray): ByteArray = byteArrayOf((script.size + 2).toByte(), 0, 0) + script

        private fun joined(vararg parts: ByteArray): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            for (part in parts) out.write(part)
            return out.toByteArray()
        }

        /**
         * What a spend that shouldn't wait pays: its least fee at the node's own rate, [feeRate] in sompi a gram (0: the
         * least), never more than [cap] or a tenth of what moves (iOS `WaitingPeriod.priced`, audit 2026-12-16 VA-8).
         */
        internal fun priced(least: Long, feeRate: Double, storage: Long = 0L, moving: Long, cap: Long): Long {
            if (least <= 0 || !feeRate.isFinite() || feeRate <= 0) return least
            val wanted = maxOf(least.toDouble() / KaspaMass.MINIMUM_FEE_RATE_SOMPI_PER_GRAM, storage.toDouble()) * feeRate
            return maxOf(least, minOf(wanted, minOf(cap, moving / 10).toDouble()).toLong())
        }

        /** What a spend of one of these did, by its tag, for histories and the explorer ([CovenantReader]); null when it isn't
         *  one (iOS `Inheritance.move(redeem:tag:)`). */
        fun move(redeem: ByteArray, tag: ByteArray): ExplorerTxKind? {
            if (redeem.size <= HEAD_COUNT + Piece.start.size) return null
            if (!redeem.copyOfRange(HEAD_COUNT, HEAD_COUNT + Piece.start.size).contentEquals(Piece.start)) return null
            if (redeem.size < Piece.finish.size || !redeem.copyOfRange(redeem.size - Piece.finish.size, redeem.size).contentEquals(Piece.finish)) return null
            return when {
                tag.contentEquals(CHECK_IN_TAG) -> ExplorerTxKind.INHERITANCE_CHECKED_IN
                tag.contentEquals(CLAIM_TAG) -> ExplorerTxKind.INHERITANCE_CLAIMED
                tag.contentEquals(END_TAG) -> ExplorerTxKind.INHERITANCE_ENDED
                else -> null
            }
        }

        internal val tagsForTest: Map<String, ByteArray>
            get() = mapOf("checkIn" to CHECK_IN_TAG, "claim" to CLAIM_TAG, "end" to END_TAG, "take" to BackupContract.TAG)
    }
}

/** Addresses from scripts and back, of every kind a Trusted or Reset Address can be. */
object InheritanceScripts {
    /** The address an output with this script pays, on the network the app runs on. */
    fun address(script: ByteArray, hrp: String = KachatNamesService.addressPrefix): String? {
        fun at(i: Int) = script[i].toInt() and 0xff
        if (script.size == 34 && at(0) == 0x20 && at(33) == 0xac) return KaspaAddress.encode(hrp, 0x00, script.copyOfRange(1, 33))
        if (script.size == 35 && at(0) == 0x21 && at(34) == 0xab) return KaspaAddress.encode(hrp, 0x01, script.copyOfRange(1, 34))
        if (script.size == 35 && at(0) == 0xaa && at(1) == 0x20 && at(34) == 0x87) return KaspaAddress.encode(hrp, 0x08, script.copyOfRange(2, 34))
        return null
    }

    /** An address's script; null for what isn't one. */
    fun script(address: String): ByteArray? = runCatching { KachatNames.unhex(KaspaAddress.getScriptPublicKey(address.trim())) }.getOrNull()

    internal fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)
}

/** An address's script in 33 bytes: what kind, then its key or hash. */
object PackedScript {
    const val COUNT = 33

    fun pack(script: ByteArray): ByteArray? {
        fun at(i: Int) = script[i].toInt() and 0xff
        if (script.size == 34 && at(0) == 0x20 && at(33) == 0xac) return byteArrayOf(0) + script.copyOfRange(1, 33)
        if (script.size == 35 && at(0) == 0xaa && at(1) == 0x20 && at(34) == 0x87) return byteArrayOf(1) + script.copyOfRange(2, 34)
        if (script.size == 35 && at(0) == 0x21 && at(34) == 0xab && (at(1) == 2 || at(1) == 3)) return byteArrayOf(script[1]) + script.copyOfRange(2, 34)
        return null
    }

    fun unpack(packed: ByteArray): ByteArray? {
        if (packed.size != COUNT) return null
        val rest = packed.copyOfRange(1, COUNT)
        return when (packed[0].toInt() and 0xff) {
            0 -> byteArrayOf(0x20) + rest + byteArrayOf(0xac.toByte())
            1 -> byteArrayOf(0xaa.toByte(), 0x20) + rest + byteArrayOf(0x87.toByte())
            2, 3 -> byteArrayOf(0x21) + packed + byteArrayOf(0xab.toByte())
            else -> null
        }
    }
}

/** A key behind its hash (KIP-22), with the script that spends it: a backup coin's place, or a temporary address. */
class InheritancePlace(val address: String, val key: ByteArray, val redeem: ByteArray)

// The backup on chain: the same idea as Timed Vaults' (`VaultData`, `VaultMarker`)

/**
 * An address kept for the vaults' owner as 12 coins, three bytes each, scrambled with the account's words, so nobody else
 * reads it: whoever has the words finds every inheritance vault on any full node, with no server and no history.
 */
object InheritanceData {
    sealed class Item {
        abstract val name: String

        /** One for all of a setup's vaults. */
        data class Reset(val generation: Int) : Item() {
            override val name: String get() = "reset:$generation"
        }

        /** A vault's own. */
        data class Trusted(val id: InheritanceID) : Item() {
            override val name: String get() = "trusted:${id.raw}"
        }
    }

    const val COINS = 12
    const val BASE = 20_000_000L
    const val LENGTH = COINS * 3
    const val VERSION: Byte = 3
    const val GENERATIONS = 32

    /** Every temporary address by a number: a vault's place, then, from here on, a setup. */
    const val RESET_FUNDS = GENERATIONS * InheritanceID.SLOTS

    /**
     * Where an account's first setup goes: it follows from its Reset Address, so after a reset and a reinstall another
     * address most likely gets another setup, and the stream that scrambled the last one isn't used twice (audit 2026-12-16 I11).
     */
    fun firstSetup(reset: ByteArray): Int = (InheritanceScripts.sha256(reset).first().toInt() and 0xff) % 16

    fun key(root: ByteArray, item: Item, coin: Int): ByteArray = CovenantKeys.derive(root, "inherit:3:${item.name}:$coin", 32)

    /** The temporary address that pays for a vault's backup: each vault's own (audit 2026-12-16 I4). */
    fun fundKey(root: ByteArray, place: Int): ByteArray = CovenantKeys.derive(root, "inherit:3:fund:$place", 32)

    /** Reset Address coins that went missing are sent again from one of their own, never from another vault's. */
    fun resetFundKey(root: ByteArray, generation: Int): ByteArray = CovenantKeys.derive(root, "inherit:3:fund-reset:$generation", 32)

    fun fund(root: ByteArray, number: Int): InheritancePlace? =
        place(if (number < RESET_FUNDS) fundKey(root, number) else resetFundKey(root, number - RESET_FUNDS))

    /** A key behind its hash (KIP-22), with the script that spends it. */
    fun place(key: ByteArray): InheritancePlace? {
        val publicKey = CovenantKeys.xOnly(key) ?: return null
        val redeem = byteArrayOf(0x20) + publicKey + byteArrayOf(0xac.toByte())
        val address = KachatNamesService.p2shAddress(KachatNames.Codec.p2shScript(redeem)) ?: return null
        return InheritancePlace(address, key, redeem)
    }

    fun places(root: ByteArray, item: Item): List<InheritancePlace> = (0 until COINS).mapNotNull { place(key(root, item, it)) }

    private fun stream(root: ByteArray, item: Item): ByteArray = CovenantKeys.derive(root, "inherit:3:${item.name}:stream", LENGTH)
    private fun check(packed: ByteArray): ByteArray = InheritanceScripts.sha256(byteArrayOf(VERSION) + packed).copyOf(LENGTH - PackedScript.COUNT)

    fun encode(script: ByteArray, root: ByteArray, item: Item): List<Long>? {
        val packed = PackedScript.pack(script) ?: return null
        val plain = packed + check(packed)
        val pad = stream(root, item)
        val sealed = IntArray(LENGTH) { (plain[it].toInt() xor pad[it].toInt()) and 0xff }
        return (0 until COINS).map { coin ->
            BASE + ((sealed[3 * coin].toLong() shl 16) or (sealed[3 * coin + 1].toLong() shl 8) or sealed[3 * coin + 2].toLong())
        }
    }

    fun decode(amounts: List<Long>, root: ByteArray, item: Item): ByteArray? = read(amounts.map { listOf(it) }, root, item)

    fun isInRange(amount: Long): Boolean = amount >= BASE && amount - BASE < (1L shl 24)

    /**
     * The same from everything at each place, the likeliest first: the first of each, then the others a stranger's coin
     * there hid (audit 2026-12-17 I1). At most 65,536 tries.
     */
    fun read(places: List<List<Long>>, root: ByteArray, item: Item): ByteArray? {
        val amounts = places.map { list -> list.filter(::isInRange) }
        if (amounts.size != COINS || amounts.any { it.isEmpty() }) return null
        val pad = stream(root, item)
        val plain = ByteArray(LENGTH)
        fun put(index: Int, amount: Long) {
            val value = amount - BASE
            plain[3 * index] = ((value shr 16 and 0xff).toInt() xor pad[3 * index].toInt()).toByte()
            plain[3 * index + 1] = ((value shr 8 and 0xff).toInt() xor pad[3 * index + 1].toInt()).toByte()
            plain[3 * index + 2] = ((value and 0xff).toInt() xor pad[3 * index + 2].toInt()).toByte()
        }
        fun script(): ByteArray? {
            // what an address can be, before anything is hashed
            if ((plain[0].toInt() and 0xff) > 3) return null
            val packed = plain.copyOfRange(0, PackedScript.COUNT)
            return if (check(packed).contentEquals(plain.copyOfRange(PackedScript.COUNT, LENGTH))) PackedScript.unpack(packed) else null
        }
        for (index in 0 until COINS) put(index, amounts[index][0])
        script()?.let { return it }
        val several = (0 until COINS).filter { amounts[it].size > 1 }
        if (several.isEmpty()) return null
        val picks = IntArray(several.size)
        for (attempt in 1 until 65_536) {
            // the next combination, as a number goes up by one
            var at = 0
            while (at < several.size) {
                val index = several[at]
                picks[at] = (picks[at] + 1) % amounts[index].size
                put(index, amounts[index][picks[at]])
                if (picks[at] != 0) break
                at += 1
            }
            if (at == several.size) break
            script()?.let { return it }
        }
        return null
    }
}

/** What both backup contracts share: whoever takes a coin of theirs shows what the seal hides and signs with the backup key. */
internal object BackupContract {
    val TAG = byteArrayOf(0x43, 0x3e, 0x86.toByte(), 0x98.toByte())
    val START: ByteArray = KachatNames.unhex("7604433e869887637553798201209d7552798201209d7578825197009d75768201419d75")

    fun take(coins: List<UtxoEntry>, redeem: ByteArray, seal: InheritanceSeal, backupKey: ByteArray, to: ByteArray): RawTransaction {
        val total = ContractSpend.total(coins)
        val locking = KachatNames.Codec.p2shScript(redeem)
        return ContractSpend.build(
            pieces = coins.map { ContractSpend.Piece(it, redeem, locking) }, arguments = seal.shownToBackup, tag = TAG, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = backupKey,
        ) { fee -> if (fee < total) listOf(ContractOutput(total - fee, to)) else null }
    }
}

/**
 * What tells the one it's left to (contracts/inheritance_beacon.sil; owner, 2026-12-16: on the Kaspa network itself,
 * nothing handed over): eight coins at an address made of the Trusted Address alone, so whoever has that address looks
 * there on any full node. Their amounts say the seal, three bytes each, from which the vaults' own addresses follow.
 */
object InheritanceBeacon {
    const val PARTS = 8
    const val BASE = 45_000_000L
    /** Four coins a transaction: what keeps anyone from taking them one by one. */
    const val EACH = 4

    private val check = KachatNames.unhex("76bfb9bf876976be0440a5ae02947600a2697604000000019f6952797804000000019354cd00537f7e537a757777")

    fun redeem(trusted: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(BackupContract.START)
        out.write(KachatNames.unhex("765379ac69"))
        out.write(byteArrayOf((trusted.size + 2).toByte(), 0, 0))
        out.write(trusted)
        out.write(KachatNames.unhex("827c75519600a06900"))
        for (part in 0 until PARTS) {
            out.write(if (part == 0) 0x00 else 0x50 + part)
            out.write(check)
        }
        for (part in 1 until EACH) {
            out.write(0x50 + part)
            out.write(KachatNames.unhex("76ba00ba8769765493ba54ba876975"))
        }
        out.write(KachatNames.unhex("5379aa5579787e54797eaa0001187f5279876975757575757551676a68"))
        return out.toByteArray()
    }

    fun address(trusted: ByteArray): String? = KachatNamesService.p2shAddress(KachatNames.Codec.p2shScript(redeem(trusted)))

    fun amounts(seal: ByteArray): List<Long> = (0 until PARTS).map { part ->
        val low = seal[3 * part].toLong() and 0xff
        val middle = (seal[3 * part + 1].toLong() and 0xff) shl 8
        val high = (seal[3 * part + 2].toLong() and 0xff) shl 16
        BASE + (low or middle or high)
    }

    private class Half(val coins: List<UtxoEntry>, val bytes: ByteArray)

    /** The halves on an address: the four coins of one transaction, in order, and the twelve bytes they say. */
    private fun halves(coins: List<UtxoEntry>): List<Half> =
        coins.groupBy { it.outpoint.transactionId.lowercase() }.values.mapNotNull { group ->
            val four = group.sortedBy { it.outpoint.index }
            if (four.size != EACH || !four.all { it.utxoEntry.amount >= BASE && it.utxoEntry.amount - BASE < (1L shl 24) }) return@mapNotNull null
            val bytes = four.flatMap { coin ->
                val value = coin.utxoEntry.amount - BASE
                listOf((value and 0xff).toByte(), (value shr 8 and 0xff).toByte(), (value shr 16 and 0xff).toByte())
            }.toByteArray()
            Half(four, bytes)
        }.sortedBy { it.coins[0].utxoEntry.blockDaaScore }

    /**
     * Every seal they could say: two transactions each, and whose belong together isn't known until a vault is found with
     * it. Those that landed closest come first (audit 2026-12-16 S6); with more than 64, only the ones near each other.
     */
    fun seals(coins: List<UtxoEntry>): List<ByteArray> {
        val some = halves(coins)
        val reach = if (some.size > 64) 8 else some.size
        class Pair(val apart: Long, val seal: ByteArray)
        val pairs = ArrayList<Pair>()
        for ((i, first) in some.withIndex()) {
            for (j in maxOf(0, i - reach) until minOf(some.size, i + reach + 1)) {
                if (j == i) continue
                val a = first.coins[0].utxoEntry.blockDaaScore
                val b = some[j].coins[0].utxoEntry.blockDaaScore
                pairs.add(Pair(if (a > b) a - b else b - a, first.bytes + some[j].bytes))
            }
        }
        return pairs.sortedBy { it.apart }.take(4_096).map { it.seal }
    }

    /** The eight that say this one, in order; null when they aren't all there. */
    fun own(coins: List<UtxoEntry>, seal: ByteArray): List<UtxoEntry>? {
        val some = halves(coins)
        val firstBytes = seal.copyOfRange(0, 12)
        val secondBytes = seal.copyOfRange(seal.size - 12, seal.size)
        val first = some.firstOrNull { it.bytes.contentEquals(firstBytes) } ?: return null
        val second = some.firstOrNull {
            it.bytes.contentEquals(secondBytes) && it.coins[0].outpoint.transactionId != first.coins[0].outpoint.transactionId
        } ?: return null
        return first.coins + second.coins
    }

    /** Which of its two transactions aren't there (0 and 1). */
    fun missing(coins: List<UtxoEntry>, seal: ByteArray): List<Int> {
        val there = halves(coins).map { it.bytes.toList() }.toSet()
        return listOf(seal.copyOfRange(0, 12), seal.copyOfRange(seal.size - 12, seal.size)).withIndex()
            .filter { it.value.toList() !in there }.map { it.index }
    }

    fun take(coins: List<UtxoEntry>, trusted: ByteArray, seal: InheritanceSeal, backupKey: ByteArray, to: ByteArray): RawTransaction =
        BackupContract.take(coins, redeem(trusted), seal, backupKey, to)
}

/**
 * One small coin a vault (contracts/inheritance_marker.sil), at an address made of its seal: its amount says which vault
 * it is. The owner finds it from the words, the one it's left to from the seal.
 */
object InheritanceMarker {
    const val BASE = 20_000_000L

    /** [slot]: always 0 now that every vault has a seal of its own. */
    fun redeem(seal: ByteArray, slot: Int = 0): ByteArray =
        BackupContract.START + byteArrayOf(1, (0x20 + slot).toByte()) +
            KachatNames.unhex("827c75519600a069765379ac695279aa5479787e53797eaa0001187f18") + seal + KachatNames.unhex("8769757575757551676a68")

    fun address(seal: ByteArray): String? = KachatNamesService.p2shAddress(KachatNames.Codec.p2shScript(redeem(seal)))

    fun amount(id: InheritanceID): Long = BASE + id.low

    fun id(amount: Long, generation: Int, slot: Int, network: KaspaNetwork.Type = KaspaNetwork.launch): InheritanceID? {
        if (amount < BASE || amount - BASE >= (1L shl 24)) return null
        val id = InheritanceID.of(generation, slot, (amount - BASE).toInt())
        return if (id.isValid(network)) id else null
    }

    /** The vaults its coins say, the oldest first: anyone can send one there, so a few. */
    fun ids(coins: List<UtxoEntry>, generation: Int, slot: Int, most: Int = 6, network: KaspaNetwork.Type = KaspaNetwork.launch): List<InheritanceID> {
        val seen = HashSet<InheritanceID>()
        return coins.sortedBy { it.utxoEntry.blockDaaScore }.mapNotNull { id(it.utxoEntry.amount, generation, slot, network) }
            .filter { seen.add(it) }.take(most)
    }

    fun take(coins: List<UtxoEntry>, seal: InheritanceSeal, backupKey: ByteArray, to: ByteArray): RawTransaction =
        BackupContract.take(coins, redeem(seal.bytes), seal, backupKey, to)
}
