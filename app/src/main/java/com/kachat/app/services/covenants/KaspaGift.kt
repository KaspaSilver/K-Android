package com.kachat.app.services.covenants

import android.content.Context
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.TransactionResponse
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.stringOrFormat
import java.util.Base64

// Kaspa Gift (owner, 2026-12-04, iOS bbb15042 KaspaGift.swift): Kaspa set aside behind a link, shown as a QR code
// too. The first to open it gets it, in K already or not yet; not opened by the day the giver picked, it goes back to
// them. The network holds both rules (contracts/kaspa_gift.sil in the iPhone repository) and nothing else has a part
// in it: no indexer, no server. MESSAGING.md, "Kaspa Gifts".

/** The contract: its script, its address, and the two ways to spend it. */
class KaspaGift private constructor(
    /** X-only keys: the link's one-time one, and the giver's chatting address. */
    private val recipientKey: ByteArray,
    private val senderKey: ByteArray,
    /** Milliseconds since 1970: from then on the sender can take it back. */
    val expiresAt: Long,
) {
    enum class Entry(internal val tagHex: String) {
        /** Whoever has the link opens it, any time. */
        OPEN("2426ad45"),

        /** The giver takes it back, once it has expired. */
        TAKE_BACK("5e85493e");

        /** silverc's dispatch tags: the first four bytes the script looks at. */
        internal val tag: ByteArray get() = KachatNames.unhex(tagHex)
    }

    val recipient: ByteArray get() = recipientKey.copyOf()
    val sender: ByteArray get() = senderKey.copyOf()

    /** The chatting address of whoever gave it. */
    val senderAddress: String by lazy { KaspaAddress.encode(KaspaNetwork.hrp, 0x00, senderKey) }

    /** What silverc makes of contracts/kaspa_gift.sil, with these three values in it (checked by `KaspaGiftTest`). */
    val redeem: ByteArray
        get() = KachatNames.unhex("7604" + Entry.OPEN.tagHex + "876375768201419d757620") + recipientKey +
            KachatNames.unhex("ac697551677604" + Entry.TAKE_BACK.tagHex + "876375768201419d7506") +
            ByteArray(6) { (expiresAt ushr (8 * it)).toByte() } +
            KachatNames.unhex("76050088526a74a269b07620") + senderKey + KachatNames.unhex("ac697551676a6868")

    val lockingScript: ByteArray by lazy { KachatNames.Codec.p2shScript(redeem) }
    val address: String by lazy { ContractSpend.address(lockingScript) }

    /** Everything on the gift's address, to one of the spender's own. Throws when there isn't enough for the fee. */
    fun spend(entry: Entry, coins: List<UtxoEntry>, to: String, privateKey: ByteArray): RawTransaction = ContractSpend.build(
        coins = coins, redeem = redeem, lockingScript = lockingScript, tag = entry.tag, sigOps = 2,
        // the script asks for a lock time of at least `expiresAt`; the network takes it once its own clock is past it
        lockTime = if (entry == Entry.TAKE_BACK) expiresAt else 0L, to = to, privateKey = privateKey,
    )

    override fun equals(other: Any?): Boolean = this === other ||
        (other is KaspaGift && expiresAt == other.expiresAt && recipientKey.contentEquals(other.recipientKey) && senderKey.contentEquals(other.senderKey))

    override fun hashCode(): Int = 31 * (31 * recipientKey.contentHashCode() + senderKey.contentHashCode()) + expiresAt.hashCode()

    companion object {
        private const val MINUTE_MS = 60_000L
        private const val HOUR_MS = 3_600_000L
        private const val DAY_MS = 86_400_000L

        /** How long someone has to open one, in milliseconds: what's offered, a week unless another is picked, and the most. */
        val LIFETIMES_MS: List<Long> = 
            listOf(5 * MINUTE_MS, 15 * MINUTE_MS, 30 * MINUTE_MS, HOUR_MS, DAY_MS, 3 * DAY_MS, 7 * DAY_MS, 30 * DAY_MS)
        const val USUAL_LIFETIME_MS: Long = 7 * DAY_MS
        const val LONGEST_MS: Long = 365 * DAY_MS
        const val SHORTEST_MS: Long = 5 * MINUTE_MS

        /** Enough to be worth opening after the network fee. */
        const val MINIMUM_SOMPI: Long = 20_000_000L

        /** What Max leaves on the Chatting Address for the note that brings a gift back from the words, as one coin
         *  a transaction can carry. */
        const val MESSAGE_RESERVE_SOMPI: Long = 20_000_000L

        /** Null for a time the script can't hold in six bytes. */
        fun of(recipient: ByteArray, sender: ByteArray, expiresAt: Long): KaspaGift? {
            if (recipient.size != 32 || sender.size != 32 || recipient.contentEquals(sender)) return null
            if (expiresAt < (1L shl 40) || expiresAt >= (1L shl 47)) return null
            return KaspaGift(recipient.copyOf(), sender.copyOf(), expiresAt)
        }

        /** The gift a script is, or null: the three values read out of it must make the same script again. */
        fun fromRedeem(redeem: ByteArray): KaspaGift? {
            if (redeem.size != 128) return null
            var expiresAt = 0L
            for (i in 0 until 6) expiresAt = expiresAt or ((redeem[70 + i].toLong() and 0xff) shl (8 * i))
            return of(recipient = redeem.copyOfRange(17, 49), sender = redeem.copyOfRange(88, 120), expiresAt = expiresAt)
                ?.takeIf { it.redeem.contentEquals(redeem) }
        }

        /** Which way a spend with this tag went; null for neither. */
        fun entry(tag: ByteArray): Entry? = Entry.entries.firstOrNull { it.tag.contentEquals(tag) }

        /** Which way a transaction spent the gift at [address]: its signature script is the signature, then the tag. */
        fun entry(transaction: TransactionResponse, address: String): Entry? {
            for (input in transaction.inputs) {
                if (!input.previousOutpointAddress.equals(address, ignoreCase = true)) continue
                // REST may leave it out, whatever the type says
                @Suppress("USELESS_CAST")
                val script = (input.signatureScript as String?).orEmpty().lowercase().drop(132)
                Entry.entries.firstOrNull { script.startsWith("04" + it.tagHex) }?.let { return it }
            }
            return null
        }
    }
}

/**
 * What opens a gift: a one-time key made for the link stands in the contract where a person's would, and the link
 * carries what makes it. It's after the `#`, which a browser never sends, so the site can't see it.
 * Whoever has the link can open the gift, once: never logged, saved or shown in a list, a quote or a notification.
 */
class KaspaGiftLink private constructor(
    private val secret: ByteArray,
    private val senderKey: ByteArray,
    val expiresAt: Long,
    private val claimKeyBytes: ByteArray,
    val gift: KaspaGift,
) {
    internal val claimKey: ByteArray get() = claimKeyBytes.copyOf()

    /** The link itself, also what the QR code holds. */
    val url: String
        get() {
            val bytes = byteArrayOf(version) + secret + senderKey + ByteArray(6) { (expiresAt ushr (8 * it)).toByte() }
            return "https://$HOST/gift/open#" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }

    override fun equals(other: Any?): Boolean = this === other ||
        (other is KaspaGiftLink && secret.contentEquals(other.secret) && senderKey.contentEquals(other.senderKey) && expiresAt == other.expiresAt)

    override fun hashCode(): Int = 31 * (31 * secret.contentHashCode() + senderKey.contentHashCode()) + expiresAt.hashCode()

    /** Never the link: it opens the gift. */
    override fun toString(): String = "KaspaGiftLink"

    companion object {
        /** iOS `KaChatInternalLink.universalLinkHost`. */
        private const val HOST = "share.kdigitalfreedom.app"
        private const val MARK = "/gift/open#"

        /** The network's number, before everything else in the code. */
        private val version: Byte get() = if (KaspaNetwork.isTestnet) 2 else 1

        fun of(secret: ByteArray, sender: ByteArray, expiresAt: Long): KaspaGiftLink? {
            if (secret.size != 16) return null
            val key = CovenantKeys.derive(secret, "kachat-gift-claim-v1", 32)
            val claim = CovenantKeys.xOnly(key) ?: return null
            val gift = KaspaGift.of(recipient = claim, sender = sender, expiresAt = expiresAt) ?: return null
            return KaspaGiftLink(secret.copyOf(), sender.copyOf(), expiresAt, key, gift)
        }

        /** One's own: worked out from the words, so they bring every link back, and nothing on chain leads to it.
         *  [sender] is the chatting address's key, which takes it back. */
        fun own(root: ByteArray, sender: ByteArray, expiresAt: Long): KaspaGiftLink? =
            of(CovenantKeys.derive(root, secretName(expiresAt), 16), sender, expiresAt)

        /** Testnet's are its own (iOS f5def5c8, audit 2026-12-05 M1): nothing else in a gift's script names the network,
         *  so a testnet link opened the mainnet gift that ended in the same slot. Mainnet's never change: the words find
         *  what was given. */
        fun secretName(expiresAt: Long, testnet: Boolean = KaspaNetwork.isTestnet): String =
            if (testnet) "gift-testnet:$expiresAt" else "gift:$expiresAt"

        /** What's after the `#`: version (the network), secret, sender, expiry, in URL-safe base64. */
        fun fromCode(code: String): KaspaGiftLink? {
            if (code.length >= 100) return null
            var text = code.replace('-', '+').replace('_', '/')
            while (text.length % 4 != 0) text += "="
            val bytes = runCatching { Base64.getDecoder().decode(text) }.getOrNull() ?: return null
            if (bytes.size != 55 || bytes[0] != version) return null
            var expiresAt = 0L
            for (i in 0 until 6) expiresAt = expiresAt or ((bytes[49 + i].toLong() and 0xff) shl (8 * i))
            return of(secret = bytes.copyOfRange(1, 17), sender = bytes.copyOfRange(17, 49), expiresAt = expiresAt)
        }

        /** Whether a text has one in it: its secret is never shown in a list, a quote or a banner. */
        fun isIn(text: String): Boolean =
            // Audit 2026-12-05 L6: also every link the card parser reads as one (any case, any path word)
            text.contains(MARK, ignoreCase = true) || com.kachat.app.ui.screens.KaChatLink.giftLinkCode(text) != null

        /** The line those show instead; null when there's none in [text]. */
        fun preview(context: Context, text: String, sentYou: Boolean = false): String? {
            if (!isIn(text)) return null
            // an invite has the same link (iOS 7e0a520b)
            if (com.kachat.app.services.invites.InviteLink.isIn(text)) {
                return "💌 " + context.stringOrFormat(if (sentYou) R.string.inv7e_sent_you_an_invite else R.string.inv7e_invite_to_k)
            }
            return "🎁 " + context.stringOrFormat(if (sentYou) R.string.covcorebb_sent_you_a_kaspa_gift else R.string.covcorebb_kaspa_gift)
        }
    }
}

/**
 * The note to oneself that brings a gift back on another phone, or after the words are typed in: sent to one's own
 * address, never shown.
 */
data class KaspaGiftNote(val address: String, val amountSompi: Long, val expiresAt: Long, val txId: String) {
    val text: String
        get() = JsonObject().apply {
            addProperty("type", KIND)
            addProperty("address", address)
            addProperty("amountSompi", amountSompi)
            addProperty("expiresAt", expiresAt)
            addProperty("txId", txId)
        }.toString()

    companion object {
        const val KIND = "kaspa_gift_link"
        private const val MARK = "\"kaspa_gift_link\""

        /** Every message asks: most text is ruled out by its first character. */
        fun parse(text: String): KaspaGiftNote? {
            if (text.firstOrNull() != '{' || text.length >= 600 || !text.contains(MARK) || text.toByteArray(Charsets.UTF_8).size >= 600) return null
            return runCatching {
                val json = JsonParser.parseString(text).asJsonObject
                // strictly, as iOS decodes it: a missing or misshapen field is no note
                fun string(name: String): String = json.get(name).asJsonPrimitive.also { require(it.isString) }.asString
                fun number(name: String): Long =
                    json.get(name).asJsonPrimitive.also { require(it.isNumber) }.asBigDecimal.longValueExact().also { require(it >= 0L) }
                if (string("type") != KIND) null
                else KaspaGiftNote(string("address"), number("amountSompi"), number("expiresAt"), string("txId"))
            }.getOrNull()
        }

        /** A gift's note whatever is in it: from anyone but oneself it's a forgery, and it's never shown either way,
         *  in a chat, a push or a banner (iOS audit 2026-12-04 L9). */
        fun isNote(text: String): Boolean {
            if (text.firstOrNull { !it.isWhitespace() } != '{' || !text.contains(MARK)) return false
            return runCatching {
                val type = JsonParser.parseString(text.trim()).asJsonObject.get("type")
                type != null && type.isJsonPrimitive && type.asJsonPrimitive.isString && type.asString == KIND
            }.getOrDefault(false)
        }
    }
}

/**
 * A gift on its way to a send: its link and the address it goes to ([KaspaGiftManager.draft] makes one).
 * [owner] is the account it was made for.
 */
class KaspaGiftDraft internal constructor(val link: KaspaGiftLink, val owner: String) {
    val address: String get() = link.gift.address
}

/**
 * The moments a gift can end on, so the words alone find one (iOS audit 2026-12-04 M1): a quarter of an hour (iOS ecf192bc,
 * owner 2026-12-04: 12:15 is 12:15; whole hours before), and one of a few milliseconds in it, so gifts for the same quarter
 * have addresses of their own. One for a day at most can end on any minute: there are too many of those to look through
 * for all time, so the words look at the ones around now ([MINUTES_BACK]). Add to them; never drop one.
 */
object KaspaGiftSlots {
    const val HOUR: Long = 3_600_000L
    const val QUARTER: Long = 900_000L
    const val MINUTE: Long = 60_000L

    /** A gift given for no longer than this ends on the minute. */
    const val SHORT_GIFT: Long = 86_400_000L + 300_000L

    /** How far back, and ahead, the words look at every minute. */
    const val MINUTES_BACK: Long = 30 * 86_400_000L
    const val MINUTES_AHEAD: Long = 2 * 86_400_000L

    /** The first hour a gift could end in: 2026-12-04, 00:00 UTC. */
    const val FIRST: Long = 1_796_342_400_000L

    /** Four on the hour, as it was when there was nothing else; two on the other quarters, so there's less to look
     *  through. */
    fun count(moment: Long): Int = if (moment % HOUR == 0L) 4 else if (moment % QUARTER == 0L) 2 else 1

    /** The first quarter at or after a moment. */
    fun quarterFrom(ms: Long): Long = momentFrom(ms, QUARTER)

    fun momentFrom(ms: Long, step: Long): Long = (maxOf(0L, ms) + step - 1) / step * step

    /** Every moment from [start] to [end] a gift of one's own could have: the quarters, then the minutes around [now].
     *  [minutesFrom]: minutes are looked at from there when it's earlier than [MINUTES_BACK] before now (iOS 953af3a1). */
    fun endings(start: Long, end: Long, now: Long, minutesFrom: Long? = null): Sequence<Long> = sequence {
        for (at in start..end step QUARTER) for (slot in 0 until count(at)) yield(at + slot)
        val minuteStart = minOf(now - MINUTES_BACK, minutesFrom ?: Long.MAX_VALUE)
        val first = maxOf(start, momentFrom(minuteStart, MINUTE))
        val last = minOf(end, momentFrom(now + MINUTES_AHEAD, MINUTE))
        for (at in first..last step MINUTE) if (at % QUARTER != 0L) yield(at)
    }

    /** The addresses one's own links ending on [endings] have, with the moment each ends on. */
    fun addresses(root: ByteArray, sender: ByteArray, endings: Iterable<Long>): Map<String, Long> {
        val found = LinkedHashMap<String, Long>()
        for (at in endings) KaspaGiftLink.own(root, sender, at)?.let { found[it.gift.address] = at }
        return found
    }

    /** The first free moment at or after one: any of its few, since another phone may be giving one for the same.
     *  Null when nothing is free for two hundred of them. */
    fun free(fromMs: Long, taken: Set<Long>, now: Long = System.currentTimeMillis(), pick: (List<Long>) -> Long = { it.random() }): Long? {
        val step = if (fromMs - now <= SHORT_GIFT) MINUTE else QUARTER
        var at = momentFrom(fromMs, step)
        repeat(200) {
            val free = (0 until count(at)).map { at + it }.filter { it !in taken }
            if (free.isNotEmpty()) return pick(free)
            at += step
        }
        return null
    }
}

/** What an accepted transaction did with a gift; [KaspaGiftHistory.outcome] reads it. */
data class KaspaGiftOutcome(
    val entry: KaspaGift.Entry,
    /** What it took from the gift's address. */
    val sompi: Long,
    /** Back with whoever gave it: taken back, or their own link opened by themselves. */
    val wentHome: Boolean,
    /** It paid this account. */
    val isOurs: Boolean,
    val atMs: Long?,
    /** The transaction that took it, and whoever it paid the most other than the gift's own address: who opened it, for the
     *  opened notice (iOS d866f750). */
    val txId: String? = null,
    val opener: String? = null,
    /** The block that accepted it, and whether one did: for one whose own time the server left out (iOS 9eb1c52b). */
    val acceptedAtMs: Long? = null,
    val isAccepted: Boolean = false,
) {
    /**
     * When it was opened: its block's time, else the accepting block's. Accepted, but the server left its time out: not now, or
     * an opening of weeks ago was a new message in Chats (owner, 2026-12-28); a gift whose time is up at [expiresAt] was opened
     * by then. One this phone just sent ([justSentHere]) is now (iOS 38e3570e, a gift come home or opened here too).
     */
    fun openedAt(expiresAt: Long, now: Long = System.currentTimeMillis(), justSentHere: Boolean = false): Long =
        listOfNotNull(atMs, acceptedAtMs).firstOrNull { it > GiftRequestChat.EPOCH_FLOOR_MS }
            ?: if (isAccepted && !justSentHere) minOf(now, expiresAt) else now
}

/** What became of a gift, from its address's history. Pure. */
object KaspaGiftHistory {
    fun outcome(
        gift: KaspaGift,
        history: List<TransactionResponse>,
        owner: String,
        /** A spend this phone noted as taken back by hand ([GiftLinkWatch.wasTakenBackHere], iOS 7aea37ee). */
        takenBackHere: (String) -> Boolean = { false },
    ): KaspaGiftOutcome? {
        val address = gift.address
        fun taken(tx: TransactionResponse): Long = tx.inputs
            .filter { it.previousOutpointAddress.equals(address, ignoreCase = true) }
            .fold(0L) { sum, input -> ContractSpend.plus(sum, input.previousOutpointAmount ?: 0L) }
        // the one that took the most: specks can be sent to its address, and opened, after it
        val spend = history
            .filter { tx -> tx.isAccepted != false && tx.inputs.any { it.previousOutpointAddress.equals(address, ignoreCase = true) } }
            .maxByOrNull { taken(it) } ?: return null
        val entry = KaspaGift.entry(spend, address) ?: return null
        fun pays(to: String) = spend.outputs.any { it.scriptPublicKeyAddress.equals(to, ignoreCase = true) }
        // one's own link opened by oneself is a gift taken back early: its largest output, never any, going home; whoever
        // opens it picks the outputs, and a speck sent to the giver read as "returned" (iOS 65001a63, Desktop's audit
        // 2026-12-07 L8)
        // or taken back by hand on this phone: its spend's txid was noted before it went out, so a REST answer that doesn't
        // name the outputs yet never makes it "opened" (iOS 7aea37ee, found testing 2026-12-10)
        val wentHome = entry == KaspaGift.Entry.TAKE_BACK ||
            takenBackHere(spend.transactionId) ||
            spend.outputs.maxByOrNull { it.amount }?.scriptPublicKeyAddress.equals(gift.senderAddress, ignoreCase = true)
        // two people can open one at the same moment: whose it is, the chain says (iOS audit 2026-12-04 M7)
        return KaspaGiftOutcome(
            entry, taken(spend), wentHome, isOurs = !wentHome && pays(owner), atMs = spend.blockTime,
            txId = spend.transactionId, opener = GiftLinkWatchRules.opener(spend.outputs.map { it.scriptPublicKeyAddress to it.amount }, address),
            acceptedAtMs = spend.acceptingBlockTime, isAccepted = spend.isAccepted == true,
        )
    }
}
