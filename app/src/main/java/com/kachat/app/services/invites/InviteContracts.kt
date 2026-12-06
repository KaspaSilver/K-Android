package com.kachat.app.services.invites

import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.covenants.ContractOutput
import com.kachat.app.services.covenants.ContractSpend
import com.kachat.app.services.covenants.CovenantKeys
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesService

// Copied byte for byte from the iPhone's KaChat/Services/InviteContracts.swift (iOS 7e0a520b), which
// scripts/invite_check/compile.py writes from contracts/invite_pot.sil, invite_book.sil and invite_link.sil. Don't edit it.
// A pot's address comes from its script: once there's Kaspa in one, none of this may ever change (INVITES.md).

/** What silverc makes of the invite contracts, for one network (iOS 7e0a520b `InviteContracts`). */
class InviteContracts(
    val registryCovenantId: String,
    /** In DAA score, 10 a second. */
    val week: Long,
    val linkBack: Long,
    val bookBack: Long,
    val clockDaa: Long,
    val clockMs: Long,
    /** Each script is `head`, whose it is (32 bytes), 0x25, the pot (37 bytes), `tail`. */
    private val linkHeadBytes: ByteArray,
    private val linkTailBytes: ByteArray,
    private val bookHeadBytes: ByteArray,
    private val bookTailBytes: ByteArray,
    private val potBytes: ByteArray,
) {
    val linkHead: ByteArray get() = linkHeadBytes.copyOf()
    val linkTail: ByteArray get() = linkTailBytes.copyOf()
    val bookHead: ByteArray get() = bookHeadBytes.copyOf()
    val bookTail: ByteArray get() = bookTailBytes.copyOf()
    val pot: ByteArray get() = potBytes.copyOf()

    /** silverc's dispatch tags. */
    object Tag {
        val open: ByteArray get() = KachatNames.unhex("2426ad45")
        val linkBack: ByteArray get() = KachatNames.unhex("6297e077")
        val make: ByteArray get() = KachatNames.unhex("652a4d9b")
        val bookBack: ByteArray get() = KachatNames.unhex("6297e077")
        val invite: ByteArray get() = KachatNames.unhex("715c9f46")
        val merge: ByteArray get() = KachatNames.unhex("63d25bc2")
    }

    // From here on, the iPhone's `extension InviteContracts` in Invites.swift (iOS 7e0a520b): no bytes of a contract.

    /** The pot's script, as a P2SH output pays it. */
    val potScript: ByteArray get() = KachatNames.Codec.p2shScript(potBytes)

    /** The pot's script with its version, as the others hold it. */
    private val potKey: ByteArray get() = byteArrayOf(0, 0) + potScript

    fun linkRedeem(key: ByteArray): ByteArray = linkHeadBytes + key + byteArrayOf(0x25) + potKey + linkTailBytes
    fun bookRedeem(keeper: ByteArray): ByteArray = bookHeadBytes + keeper + byteArrayOf(0x25) + potKey + bookTailBytes
    fun linkScript(key: ByteArray): ByteArray = KachatNames.Codec.p2shScript(linkRedeem(key))
    fun bookScript(keeper: ByteArray): ByteArray = KachatNames.Codec.p2shScript(bookRedeem(keeper))

    /** How many a username whose coin is this old can take, and whether it may at all. */
    fun earned(coinDaa: Long, nowDaa: Long, price: Long, expiresAt: Long): Int {
        if (price != 0L || nowDaa <= coinDaa || !isPaid(coinDaa, expiresAt)) return 0
        return minOf(MOST.toLong(), (nowDaa - coinDaa - 1) / week).toInt()
    }

    /** The contract's own rule: it was paid for when its coin was made (invite_pot.sil says what [FAR] is for). */
    fun isPaid(coinDaa: Long, expiresAt: Long): Boolean =
        coinDaa > clockDaa + FAR || expiresAt > clockMs + (coinDaa - clockDaa) * 100

    // Transactions

    /** One of the saved invites behind a link. The rest goes back to the book. */
    fun make(coin: UtxoEntry, link: ByteArray, keeperKey: ByteArray): RawTransaction {
        val keeper = CovenantKeys.xOnly(keeperKey) ?: throw IllegalArgumentException("Invalid private key")
        val script = bookScript(keeper)
        val amount = coin.utxoEntry.amount
        return ContractSpend.build(
            coins = listOf(coin), redeem = bookRedeem(keeper), lockingScript = script, arguments = KachatNames.Codec.pushData(link),
            tag = Tag.make, sigOps = 1, lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = keeperKey,
        ) { fee ->
            // the contract sets what the network gets
            if (fee > AMOUNT - LINK_AMOUNT || amount < AMOUNT) return@build null
            val first = ContractOutput(LINK_AMOUNT, linkScript(link))
            if (amount >= 2 * AMOUNT) listOf(first, ContractOutput(amount - AMOUNT, script)) else listOf(first)
        }
    }

    /** Whoever has the link, to any address. */
    fun open(coins: List<UtxoEntry>, linkKey: ByteArray, to: String): RawTransaction {
        val key = CovenantKeys.xOnly(linkKey) ?: throw IllegalArgumentException("Invalid private key")
        val target = ContractSpend.script(to)
        val total = ContractSpend.total(coins)
        // everything the link has beyond what was promised goes to the network: the least it asks for is what a busy one drops
        val extra = if (total > GIVEN_SOMPI) minOf(total - GIVEN_SOMPI, LINK_AMOUNT - GIVEN_SOMPI) else 0L
        return ContractSpend.build(
            coins = coins, redeem = linkRedeem(key), lockingScript = linkScript(key), arguments = ByteArray(0), tag = Tag.open, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = linkKey,
        ) { fee ->
            val paid = maxOf(fee, extra)
            if (total > paid) listOf(ContractOutput(total - paid, target)) else null
        }
    }

    /** Nobody opened it in time: back to the pot. No key has a part in it. */
    fun linkGoesBack(coin: UtxoEntry, key: ByteArray): RawTransaction = goBack(coin, linkRedeem(key), Tag.linkBack, linkBack)

    /** Nobody used them for a long time. */
    fun bookGoesBack(coin: UtxoEntry, keeper: ByteArray): RawTransaction = goBack(coin, bookRedeem(keeper), Tag.bookBack, bookBack)

    private fun goBack(coin: UtxoEntry, redeem: ByteArray, tag: ByteArray, age: Long): RawTransaction {
        val amount = coin.utxoEntry.amount
        val pot = potScript
        return ContractSpend.build(
            coins = listOf(coin), redeem = redeem, lockingScript = KachatNames.Codec.p2shScript(redeem), arguments = ByteArray(0),
            tag = tag, sigOps = 0, lockTime = 0L, sequence = age, payload = ByteArray(0), privateKey = null,
        ) { fee -> if (fee <= MAX_BACK_FEE && amount > fee) listOf(ContractOutput(amount - fee, pot)) else null }
    }

    /** Small coins of the pot into one, when none of them is big enough alone. */
    fun merge(coins: List<UtxoEntry>): RawTransaction {
        val total = ContractSpend.total(coins)
        val pot = potScript
        return ContractSpend.build(
            coins = coins, redeem = potBytes, lockingScript = pot, arguments = ByteArray(0),
            tag = Tag.merge, sigOps = 0, lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = null,
        ) { fee -> if (fee <= coins.size.toLong() * MERGE_FEE_PER_COIN && total > fee) listOf(ContractOutput(total - fee, pot)) else null }
    }

    // Reading

    enum class Move { MADE, OPENED, RETURNED, MERGED }

    companion object {
        /** The most one username saves up. */
        const val MOST: Int = 5

        /** What leaves the pot for each, what's behind a link, and what the person gets at least: the rest pays the network. */
        const val AMOUNT: Long = 20_800_000L
        const val LINK_AMOUNT: Long = 20_400_000L
        const val GIVEN_SOMPI: Long = 20_000_000L
        const val MAX_INVITE_FEE: Long = 3_000_000L
        const val MAX_BACK_FEE: Long = 1_000_000L
        const val MERGE_FEE_PER_COIN: Long = 800_000L

        /** What can be put together: coins that aren't enough for five invites alone, and no specks. */
        val MERGEABLE: LongRange = 2_000_000L until 200_000_000L

        /** Five years of DAA score, after which the pot asks for no username's expiry any more. */
        const val FAR: Long = 1_576_800_000L
        const val LEAST_POT_COIN: Long = 30_000_000L
        const val MAX_POT_COINS: Int = 8

        /** Anything can go in; K asks for enough to be used without putting coins together first. */
        const val LEAST_ADDED_SOMPI: Long = 100_000_000L

        /** The network the app runs on. */
        val current: InviteContracts get() = if (KachatNamesService.addressPrefix == "kaspa") mainnet else testnet

        /** What a spend of one of the three did; null for any other script. */
        fun move(redeem: ByteArray, tag: ByteArray): Pair<InviteContracts, Move>? {
            for (c in listOf(mainnet, testnet)) {
                if (redeem.contentEquals(c.potBytes)) {
                    return when {
                        tag.contentEquals(Tag.invite) -> c to Move.MADE
                        tag.contentEquals(Tag.merge) -> c to Move.MERGED
                        else -> null
                    }
                }
                val head = c.linkHeadBytes.size
                if (redeem.size == head + 70 + c.linkTailBytes.size && redeem.contentEquals(c.linkRedeem(redeem.copyOfRange(head, head + 32)))) {
                    return when {
                        tag.contentEquals(Tag.open) -> c to Move.OPENED
                        tag.contentEquals(Tag.linkBack) -> c to Move.RETURNED
                        else -> null
                    }
                }
                val bookHead = c.bookHeadBytes.size
                if (redeem.size == bookHead + 70 + c.bookTailBytes.size && redeem.contentEquals(c.bookRedeem(redeem.copyOfRange(bookHead, bookHead + 32)))) {
                    return when {
                        tag.contentEquals(Tag.make) -> c to Move.MADE
                        tag.contentEquals(Tag.bookBack) -> c to Move.RETURNED
                        else -> null
                    }
                }
            }
            return null
        }

        val mainnet = InviteContracts(
            registryCovenantId = "348bd2c81170f267a2a7039cbf3a6f275e80b189d6c956183ea73ff3ffde75a4",
            week = 6_048_000L, linkBack = 25_920_000L, bookBack = 155_520_000L, clockDaa = 609_897_740L, clockMs = 1_796_410_427_000L,
            linkHeadBytes = hex("6b20"),
            linkTailBytes = hex(
                "6c76042426ad4587637552798201419d7552795279ac69757575516776046297e0778763750400828b017600050000000001a569b1b3519c69b4519c" +
                "6900c378876900d5200000000000000000000000000000000000000000000000000000000000000000876900c200be0340420f94a269757551676a68" +
                "68"
            ),
            bookHeadBytes = hex("6b20"),
            bookTailBytes = hex(
                "6c7604652a4d9b87637553798201209d7552798201419d7552795279ac69b9009c69026b2054797e01257e787e4c796c76042426ad45876375527982" +
                "01419d7552795279ac69757575516776046297e0778763750400828b017600050000000001a569b1b3519c69b4519c6900c378876900d52000000000" +
                "00000000000000000000000000000000000000000000000000000000876900c200be0340420f94a269757551676a68687e00c378aa02000001aa7e01" +
                "207e7c7e01877e876900c204804737019c6900be76520400623d0195a26351c300bf876951c2780400623d01949c6968757575757575516776046297" +
                "e07787637504000c45097600050000000001a569b1b3519c69b4519c6900c378876900d5200000000000000000000000000000000000000000000000" +
                "000000000000000000876900c200be0340420f94a269757551676a6868"
            ),
            // its address is the hash 72b17b583f68ddc838dcb0b17919cd3553022a9f398a096f79ebe273928f2a3e
            potBytes = hex(
                "7604715c9f46876375527982599f6975788201209d757682599f6975527951a269527955a1697600a26976b39f69b97851939c6976cf20348bd2c811" +
                "70f267a2a7039cbf3a6f275e80b189d6c956183ea73ff3ffde75a4876976bf785279c951017e9302cf0c93945379c951017e9302cf0c939451017e93" +
                "02cf0c9393bcaa02000001aa7e01207e7c7e01877e8820259e0250a2bba8587a74b2ad366c45916565593db6eb44c3751dacba943f19d65158cd5279" +
                "5379c951017e9302cf0c93945479c951017e9302cf0c93945193bc7e02cf0c58cd53795479c951017e9302cf0c93945193017e935579c951017e9302" +
                "cf0c93945193017e9302cf0c93bc7e7ed9887678c951017e9302cf0c9394515193935279c951017e9302cf0c939451519393012093bc785279c95101" +
                "7e9302cf0c939451012293935379c951017e9302cf0c93945101229393012093bc52795379c951017e9302cf0c939451014393935479c951017e9302" +
                "cf0c93945101439393012093bc53795479c951017e9302cf0c939451016493935579c951017e9302cf0c939451016493935893bc54795579c951017e" +
                "9302cf0c939451016d93935679c951017e9302cf0c939451016d93935893bc55795679c951017e9302cf0c939451017693935779c951017e9302cf0c" +
                "939451017693935893bc5279009c695679c0040c4d5a24947604000ffc5da052790678c66742a201537901649593a09b695779c05a790300495c9593" +
                "7600050088526a74a569b05779cb519c69577900cc0059795a79c951017e9302cf0c93945b79c951017e9302cf0c93945193bc77005a795b79c95101" +
                "7e9302cf0c93945193017e935c79c951017e9302cf0c93945193017e9302cf0c93bc77597959795979005979597920259e0250a2bba8587a74b2ad36" +
                "6c45916565593db6eb44c3751dacba943f19d65879827c75519658cd59797e5879827c75519658cd59797e7ed988012056797e012056797e01205679" +
                "7e0108567958cd7e0108567958cd7e0108567958cd7e7e7e7e7e7e58797c7e57797eaa02000001aa7e01207e7c7e01877e5979c388b9bf026b200113" +
                "797e01257e787e4d49016c7604652a4d9b87637553798201209d7552798201419d7552795279ac69b9009c69026b2054797e01257e787e4c796c7604" +
                "2426ad4587637552798201419d7552795279ac69757575516776046297e0778763750400828b017600050000000001a569b1b3519c69b4519c6900c3" +
                "78876900d5200000000000000000000000000000000000000000000000000000000000000000876900c200be0340420f94a269757551676a68687e00" +
                "c378aa02000001aa7e01207e7c7e01877e876900c204804737019c6900be76520400623d0195a26351c300bf876951c2780400623d01949c69687575" +
                "75757575516776046297e07787637504000c45097600050000000001a569b1b3519c69b4519c6900c378876900d52000000000000000000000000000" +
                "00000000000000000000000000000000000000876900c200be0340420f94a269757551676a68687e5a795193c378aa02000001aa7e01207e7c7e0187" +
                "7e87695a795193c20115790400623d01959c695a795293c25b795293c3537987695b795293d520000000000000000000000000000000000000000000" +
                "0000000000000000000000876976b9be0117790400623d01959403c0c62d94a269760480c3c901a26975757575757575757575757575757575757575" +
                "7575755167760463d25bc2876375b9bfb358a169000000b3787853799458a1697652799f637676bf5779876376be760380841ea269760400c2eb0b9f" +
                "6956797893577a7556795193577a757b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893" +
                "577a7556795193577a757b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a755679" +
                "5193577a757b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a75" +
                "7b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b75717168" +
                "7651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b757171687651937b75" +
                "77687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b757171687651937b757768765279" +
                "9f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b757171687651937b757768537952a26900c356" +
                "79876900d5200000000000000000000000000000000000000000000000000000000000000000876900c2557955790300350c9594a269757575757575" +
                "51676a6868"
            ),
        )

        val testnet = InviteContracts(
            registryCovenantId = "1283f749506c454488a6b7264197658ed1c12051f1887905c4396243a89fbfa2",
            week = 6_000L, linkBack = 36_000L, bookBack = 864_000L, clockDaa = 640_361_603L, clockMs = 1_796_371_611_000L,
            linkHeadBytes = hex("6b20"),
            linkTailBytes = hex(
                "6c76042426ad4587637552798201419d7552795279ac69757575516776046297e07787637503a08c007600050000000001a569b1b3519c69b4519c69" +
                "00c378876900d5200000000000000000000000000000000000000000000000000000000000000000876900c200be0340420f94a269757551676a6868"
            ),
            bookHeadBytes = hex("6b20"),
            bookTailBytes = hex(
                "6c7604652a4d9b87637553798201209d7552798201419d7552795279ac69b9009c69026b2054797e01257e787e4c786c76042426ad45876375527982" +
                "01419d7552795279ac69757575516776046297e07787637503a08c007600050000000001a569b1b3519c69b4519c6900c378876900d5200000000000" +
                "000000000000000000000000000000000000000000000000000000876900c200be0340420f94a269757551676a68687e00c378aa02000001aa7e0120" +
                "7e7c7e01877e876900c204804737019c6900be76520400623d0195a26351c300bf876951c2780400623d01949c6968757575757575516776046297e0" +
                "7787637503002f0d7600050000000001a569b1b3519c69b4519c6900c378876900d52000000000000000000000000000000000000000000000000000" +
                "00000000000000876900c200be0340420f94a269757551676a6868"
            ),
            // its address is the hash 15f0d01572b1b70ddc109ecd075d66b46cd21ed71c86f138d907a952964bad2b
            potBytes = hex(
                "7604715c9f46876375527982599f6975788201209d757682599f6975527951a269527955a1697600a26976b39f69b97851939c6976cf201283f74950" +
                "6c454488a6b7264197658ed1c12051f1887905c4396243a89fbfa2876976bf785279c951017e9302c10c93945379c951017e9302c10c939451017e93" +
                "02c10c9393bcaa02000001aa7e01207e7c7e01877e88209d4f91bfd7aea47f8529104d260dc7b80c673fe04e2595b21abe47209c39e0e85158cd5279" +
                "5379c951017e9302c10c93945479c951017e9302c10c93945193bc7e02c10c58cd53795479c951017e9302c10c93945193017e935579c951017e9302" +
                "c10c93945193017e9302c10c93bc7e7ed9887678c951017e9302c10c9394515193935279c951017e9302c10c939451519393012093bc785279c95101" +
                "7e9302c10c939451012293935379c951017e9302c10c93945101229393012093bc52795379c951017e9302c10c939451014393935479c951017e9302" +
                "c10c93945101439393012093bc53795479c951017e9302c10c939451016493935579c951017e9302c10c939451016493935893bc54795579c951017e" +
                "9302c10c939451016d93935679c951017e9302c10c939451016d93935893bc55795679c951017e9302c10c939451017693935779c951017e9302c10c" +
                "939451017693935893bc5279009c695679c00483242b26947604000ffc5da0527906787d1740a201537901649593a09b695779c05a79027017959376" +
                "00050088526a74a569b05779cb519c69577900cc0059795a79c951017e9302c10c93945b79c951017e9302c10c93945193bc77005a795b79c951017e" +
                "9302c10c93945193017e935c79c951017e9302c10c93945193017e9302c10c93bc775979597959790059795979209d4f91bfd7aea47f8529104d260d" +
                "c7b80c673fe04e2595b21abe47209c39e0e85879827c75519658cd59797e5879827c75519658cd59797e7ed988012056797e012056797e012056797e" +
                "0108567958cd7e0108567958cd7e0108567958cd7e7e7e7e7e7e58797c7e57797eaa02000001aa7e01207e7c7e01877e5979c388b9bf026b20011379" +
                "7e01257e787e4d47016c7604652a4d9b87637553798201209d7552798201419d7552795279ac69b9009c69026b2054797e01257e787e4c786c760424" +
                "26ad4587637552798201419d7552795279ac69757575516776046297e07787637503a08c007600050000000001a569b1b3519c69b4519c6900c37887" +
                "6900d5200000000000000000000000000000000000000000000000000000000000000000876900c200be0340420f94a269757551676a68687e00c378" +
                "aa02000001aa7e01207e7c7e01877e876900c204804737019c6900be76520400623d0195a26351c300bf876951c2780400623d01949c696875757575" +
                "7575516776046297e07787637503002f0d7600050000000001a569b1b3519c69b4519c6900c378876900d52000000000000000000000000000000000" +
                "00000000000000000000000000000000876900c200be0340420f94a269757551676a68687e5a795193c378aa02000001aa7e01207e7c7e01877e8769" +
                "5a795193c20115790400623d01959c695a795293c25b795293c3537987695b795293d520000000000000000000000000000000000000000000000000" +
                "0000000000000000876976b9be0117790400623d01959403c0c62d94a269760480c3c901a26975757575757575757575757575757575757575757575" +
                "5167760463d25bc2876375b9bfb358a169000000b3787853799458a1697652799f637676bf5779876376be760380841ea269760400c2eb0b9f695679" +
                "7893577a7556795193577a757b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a75" +
                "56795193577a757b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a755679519357" +
                "7a757b757171687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b7571" +
                "71687651937b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b75717168765193" +
                "7b7577687652799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b757171687651937b75776876" +
                "52799f637676bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b757171687651937b7577687652799f6376" +
                "76bf5779876376be760380841ea269760400c2eb0b9f6956797893577a7556795193577a757b757171687651937b757768537952a26900c356798769" +
                "00d5200000000000000000000000000000000000000000000000000000000000000000876900c2557955790300350c9594a26975757575757551676a" +
                "6868"
            ),
        )

        private fun hex(text: String): ByteArray = KachatNames.unhex(text)
    }
}
