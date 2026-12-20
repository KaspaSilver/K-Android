package com.kachat.app.services.covenants

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.services.RawTransaction
import com.kachat.app.services.UtxoEntry
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.util.GroupCipher
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.BreakIterator

// Gift Requests (owner, 2026-12-05; iOS b4ca4a7b GiftRequestPot.swift): a permanent link for a bio. Someone new to K taps it,
// makes an account and asks its owner for a gift; the owner sees who asked and decides. Someone new has no Kaspa, so the
// owner's request pot pays the network fee of a request: a transaction spending one of the pot's coins straight back to
// the pot, carrying a note sealed to the owner (contracts/gift_request_pot.sil in the iPhone repository). The network keeps
// the pot's rules: asking needs no key, and nothing but the fee leaves; only the owner takes the Kaspa out. Nothing else
// has a part in it: no indexer, no server.

/** The contract: its script around the owner's key, its address, and its two ways to spend. */
class GiftRequestPot private constructor(
    /** The owner's chatting key (x-only): the pot's address comes from their chatting address alone, so the link needs
     *  nothing more. */
    private val ownerKey: ByteArray,
    /**
     * 1: contracts/gift_request_pot.sil, notes sealed today's way. 2 (iOS 5.6, owner 2026-12-19):
     * contracts/gift_request_pot_v2.sil, the same with room for a note sealed to the owner's quantum-safe key (a box). One
     * link, two pots: someone asking uses version 2 when the owner has published a quantum-safe key, and the owner's K reads
     * both and moves version 1's Kaspa over ([GiftRequestManager]).
     */
    val version: Int,
) {
    enum class Entry(internal val tagHex: String) {
        ASK("030e3147"),
        TAKE_OUT("8e53bef6");

        /** silverc's dispatch tags. */
        val tag: ByteArray get() = KachatNames.unhex(tagHex)
    }

    val owner: ByteArray get() = ownerKey.copyOf()

    val ownerAddress: String get() = KaspaAddress.encode(KachatNamesService.addressPrefix, 0x00, ownerKey)
    val redeem: ByteArray get() = (if (version == 2) HEAD_V2 else HEAD) + ownerKey + TAIL

    /** What one request may cost this pot at most, as its version's contract has it. */
    val maxFee: Long get() = if (version == 2) MAX_FEE_V2 else MAX_FEE_V1

    /** The same owner's pot of the other version. */
    val other: GiftRequestPot get() = GiftRequestPot(ownerKey.copyOf(), if (version == 2) 1 else 2)

    /** What a link's phone records are kept by (asked before, its mark): version 1's address, whichever pot is asked, so
     *  the same phone asking both shows as Asked Before. */
    val linkKey: String get() = if (version == 1) address else other.address

    /** A coin a request can use: ordinary, and able to pay one, by this pot's own contract's cap (version 1's as K iPhone
     *  and K Desktop judge it too). */
    fun takesRequests(coin: UtxoEntry): Boolean =
        // not a REST-read coin either (iOS 7d3fc478 `isPlainSpendable`, audit 2026-12-07-4 L2)
        coin.utxoEntry.isPlainSpendable && coin.utxoEntry.amount >= LEAST + maxFee
    val lockingScript: ByteArray by lazy { KachatNames.Codec.p2shScript(redeem) }
    val address: String by lazy { ContractSpend.address(lockingScript) }

    /** A request: the coin back to the pot, less the network fee, with the sealed note. No key has a part in it. */
    fun ask(coin: UtxoEntry, payload: ByteArray): RawTransaction {
        val script = lockingScript
        val amount = coin.utxoEntry.amount
        return ContractSpend.build(
            coins = listOf(coin), redeem = redeem, lockingScript = script, arguments = ByteArray(0), tag = Entry.ASK.tag, sigOps = 0,
            // the contract asks the coin to be GAP old
            lockTime = 0L, sequence = GAP, payload = payload, privateKey = null,
        ) { fee -> if (fee <= maxFee && amount >= fee + LEAST) listOf(ContractOutput(amount - fee, script)) else null }
    }

    /** Everything in the pot, to one of the owner's addresses. */
    fun takeOut(coins: List<UtxoEntry>, to: String, privateKey: ByteArray): RawTransaction = ContractSpend.build(
        coins = coins, redeem = redeem, lockingScript = lockingScript, tag = Entry.TAKE_OUT.tag, sigOps = 1,
        lockTime = 0L, to = to, privateKey = privateKey,
    )

    /**
     * The owner's coins back into the pot as [count] coins of one size (iOS cbf88b2d `rebuild`): how K keeps the pot as
     * several coins, each with its own 10-minute clock (owner, 2026-12-06). Taking out with the owner's key, to the pot
     * itself. Throws [ContractSpend.TOO_SMALL] when the fee or the network's limit on small outputs won't take it.
     */
    fun rebuild(coins: List<UtxoEntry>, count: Int, privateKey: ByteArray): RawTransaction {
        val script = lockingScript
        val total = ContractSpend.total(coins)
        val parts = maxOf(1, count).toLong()
        return ContractSpend.build(
            coins = coins, redeem = redeem, lockingScript = script, arguments = ByteArray(0), tag = Entry.TAKE_OUT.tag, sigOps = 1,
            lockTime = 0L, sequence = 0L, payload = ByteArray(0), privateKey = privateKey,
        ) { fee ->
            if (total <= fee) return@build null
            val each = (total - fee) / parts
            val last = (total - fee) - each * (parts - 1)
            (0 until parts.toInt()).map { index -> ContractOutput(if (index == parts.toInt() - 1) last else each, script) }
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is GiftRequestPot && ownerKey.contentEquals(other.ownerKey) && version == other.version)
    override fun hashCode(): Int = ownerKey.contentHashCode() * 31 + version
    override fun toString(): String = "GiftRequestPot($address)"

    companion object {
        /** What one request may cost the pot at most, how often each coin can be asked with (DAA score, ten a second), and
         *  the least a request leaves on a coin: all as the contract has them (audit 2026-12-05-2 H1). */
        const val MAX_FEE_V1: Long = 250_000L
        const val MAX_FEE_V2: Long = 500_000L
        /** The larger of the two: what a coin needs to take a request in either pot. */
        const val MAX_FEE: Long = MAX_FEE_V2
        const val GAP: Long = 6_000L
        const val LEAST: Long = 10_000_000L

        /** What silverc makes of contracts/gift_request_pot.sil, before and after the owner's key (checked by
         *  `GiftRequestPotTest`). */
        val HEAD: ByteArray
            get() = KachatNames.unhex(
                "7604030e3147876375b3519c69b4519c690270177600050000000001a569b1b9bf00c378876900d5" +
                    "200000000000000000000000000000000000000000000000000000000000000000876900c2b9be03" +
                    "90d00394a26900c20480969800a26975516776048e53bef6876375768201419d757620",
            )
        /** silverc's own compile of contracts/gift_request_pot_v2.sil (MAX_FEE 500,000), before the owner's key (iOS
         *  `GiftRequestSelfTest.silvercV2`, checked by `GiftRequestPotTest`). */
        val HEAD_V2: ByteArray
            get() = KachatNames.unhex(
                "7604030e3147876375b3519c69b4519c690270177600050000000001a569b1b9bf00c378876900d5" +
                    "200000000000000000000000000000000000000000000000000000000000000000876900c2b9be03" +
                    "20a10794a26900c20480969800a26975516776048e53bef6876375768201419d757620",
            )
        val TAIL: ByteArray get() = KachatNames.unhex("ac697551676a6868")

        private const val HEAD_SIZE = 115
        private const val TAIL_SIZE = 8

        operator fun invoke(owner: ByteArray, version: Int = 1): GiftRequestPot? = of(owner, version)
        operator fun invoke(ownerAddress: String, version: Int = 1): GiftRequestPot? = fromOwnerAddress(ownerAddress, version)

        fun of(owner: ByteArray, version: Int = 1): GiftRequestPot? =
            if (owner.size == 32 && (version == 1 || version == 2)) GiftRequestPot(owner.copyOf(), version) else null

        /** The pot of whoever's chatting address this is. */
        fun fromOwnerAddress(ownerAddress: String, version: Int = 1): GiftRequestPot? {
            val (type, key) = runCatching { KaspaAddress.decode(ownerAddress.trim().lowercase()) }.getOrNull() ?: return null
            if (type.toInt() != 0) return null
            return of(key, version)
        }

        /** The version of a pot's script, or null when it isn't one (iOS `version(ofRedeem:)`). */
        fun version(redeem: ByteArray): Int? {
            if (redeem.size != HEAD_SIZE + 32 + TAIL_SIZE) return null
            if (!redeem.copyOfRange(HEAD_SIZE + 32, redeem.size).contentEquals(TAIL)) return null
            val head = redeem.copyOfRange(0, HEAD_SIZE)
            return when {
                head.contentEquals(HEAD) -> 1
                head.contentEquals(HEAD_V2) -> 2
                else -> null
            }
        }

        /** The pot a script is, or null (iOS `CovenantReader`: a head, a key, the tail). */
        fun fromRedeem(redeem: ByteArray): GiftRequestPot? {
            val version = version(redeem) ?: return null
            return of(redeem.copyOfRange(HEAD_SIZE, HEAD_SIZE + 32), version)
        }

        /** Up to five requests back to back, then one about every two minutes: each coin takes one every ten (iOS cbf88b2d
         *  `mostCoins`, owner 2026-12-06; one coin and one every ten minutes before). Spam burns at most about 1.8 KAS a day. */
        const val MOST_COINS = 5

        /**
         * How many coins a pot of [total] is kept as (iOS cbf88b2d `coinCount`): up to [MOST_COINS], each big enough for many
         * requests, and few enough that splitting it fits the network's limit on small outputs (KIP-9 storage mass: about
         * (k²−1)·0.1 KAS).
         */
        fun coinCount(total: Long): Int {
            var count = MOST_COINS
            while (count > 1) {
                // 0.1 KAS per (k²−1), with room for the fee
                val massFloor = (count * count - 1).toLong() * 12_000_000L
                if (total >= massFloor && total / count >= LEAST * 3 / 2) return count
                count -= 1
            }
            return 1
        }

        /** What [keepPlan] decides: [redo] made into [parts] coins, the rest of the pot left as it is. */
        data class KeepPlan(val redo: List<UtxoEntry>, val parts: Int)

        /**
         * The pot as [coinCount] coins, touching as few that are ready as it can (iOS cbf88b2d `keepCoins`): Kaspa just added
         * (or anything too small to take a request) is folded in, so the coins already ready keep their clocks and the link
         * doesn't stop to wait. Null: left alone, unless a coin can't take a request, there are too many, or clearly too few
         * for its size, so a split's own fee can't set off another split and a pot already that many coins never splits
         * again. [parts] may still come down if the network's limit on small outputs won't take that many.
         *
         * A lone coin is never made into one coin: re-spent on every check it burned itself away and never let the big coin
         * split, so a lone small coin joins the largest kept one and they split together (iOS bf7867f7, audit 2026-12-07
         * M2). With [splitRecently] (a split went out from this pot within [SPLIT_GAP_MS]) nothing is split, only merged: an
         * older K merges the pot back into one coin, and the two kept the link busy (M3).
         */
        fun keepPlan(coins: List<UtxoEntry>, daa: Long, splitRecently: Boolean = false, maxFee: Long = MAX_FEE_V1): KeepPlan? {
            if (coins.isEmpty()) return null
            val total = ContractSpend.total(coins)
            val target = coinCount(total)
            val usable = coins.filter { it.utxoEntry.isPlainSpendable && it.utxoEntry.amount >= LEAST + maxFee }
            if (!(usable.size < coins.size || coins.size > MOST_COINS || coins.size < target - 1)) return null
            // kept as they are: ready coins that can take a request, the largest first
            var keep = usable.filter { daa >= it.utxoEntry.blockDaaScore + GAP + 1 }.sortedByDescending { it.utxoEntry.amount }.toMutableList()
            val kept = keep.mapTo(HashSet()) { coinName(it) }
            var redo = coins.filter { coinName(it) !in kept }.toMutableList()
            if (redo.isEmpty()) {
                // every coin ready but too few of them (a pot from before, as one coin): split once, a 10-minute wait once
                if (keep.size >= target) return null
                redo = keep
                keep = ArrayList()
            }
            // too many kept: the smallest join the ones being redone
            while (keep.size > target - 1 && keep.isNotEmpty()) redo.add(keep.removeAt(keep.size - 1))
            fun planned(): Int {
                var count = maxOf(1, target - keep.size)
                val redoTotal = ContractSpend.total(redo)
                while (count > 1 && redoTotal / count < LEAST * 3 / 2) count -= 1
                return count
            }
            var parts = planned()
            // one coin made into one coin changes nothing: a lone one joins the largest kept (iOS bf7867f7, audit 2026-12-07 M2)
            if (redo.size == 1 && parts == 1) {
                if (keep.isEmpty()) return null
                redo.add(keep.removeAt(0))
                parts = planned()
            }
            // at most one split in six hours per pot (iOS bf7867f7, audit 2026-12-07 M3)
            if (parts > 1 && splitRecently) {
                if (redo.size <= 1) return null
                parts = 1
            }
            return KeepPlan(redo, parts)
        }

        /** How long after a split the pot isn't split again (iOS bf7867f7: six hours, audit 2026-12-07 M3). */
        const val SPLIT_GAP_MS: Long = 6 * 3_600_000L

        /** A split went out from this pot at [splitAt] (epoch ms; 0 for never) within [SPLIT_GAP_MS] of [now]. */
        fun splitRecently(splitAt: Long, now: Long): Boolean = splitAt > 0L && now - splitAt < SPLIT_GAP_MS

        /** Which way a spend with this tag went; null for neither. */
        fun entry(tag: ByteArray): Entry? = Entry.entries.firstOrNull { it.tag.contentEquals(tag) }

        /** Which way a signature script spent a pot: a request is the tag first, taking out the signature then the tag. */
        fun entry(signatureScriptHex: String): Entry? {
            val script = signatureScriptHex.lowercase()
            if (script.startsWith("04" + Entry.ASK.tagHex)) return Entry.ASK
            if (script.drop(132).startsWith("04" + Entry.TAKE_OUT.tagHex)) return Entry.TAKE_OUT
            return null
        }
    }
}

/**
 * What someone new tells the owner, sealed to the owner's chatting key and readable by the sender's words too, and signed
 * by the asker's chatting key, so a request can't claim someone else's address (audit 2026-12-05-2 M3).
 */
data class GiftRequestNote(
    /** Their Chatting Address, where a gift goes. */
    val a: String,
    /** Their message, at most [MESSAGE_LIMIT] characters and [MESSAGE_BYTES] bytes. */
    val m: String,
    /** This phone, for this pot only ([GiftRequestPhone.mark]): the same phone asking again shows as Asked Before. */
    val d: String,
    /** Schnorr signature (hex) by [a]'s key over [signingHash]. */
    val s: String = "",
) {
    enum class Failure { TOO_LONG }

    /** The note as it travels: JSON, in the iPhone's field names. */
    val json: String
        get() = JsonObject().apply {
            addProperty("a", a)
            addProperty("m", m)
            addProperty("d", d)
            addProperty("s", s)
        }.toString()

    /**
     * Sealed for [pot]: to [ownerKey] (the owner's published quantum-safe key) for version 2, which needs it (a box: only
     * the owner's words open it, and a quantum computer can't), else to the owner's chatting key (iOS 5.6). Throws
     * [GiftRequestNoteException] when the payload would be over its pot's cap, and [GiftRequestException] (UNCHECKED) for
     * version 2 with no key.
     */
    fun sealed(pot: GiftRequestPot, ownerKey: com.kachat.app.services.quantumsafe.QuantumSafeKeyRecord?, senderKey: ByteArray): ByteArray {
        val plain = json.toByteArray(Charsets.UTF_8)
        val sealed = if (pot.version == 2) {
            ownerKey ?: throw GiftRequestException(GiftRequestAsker.Failure.UNCHECKED)
            val (ciphertext, ssX) = com.kachat.app.services.quantumsafe.QuantumSafeKEM.encapsulate(ownerKey.kemPublicKey)
            com.kachat.app.services.quantumsafe.QuantumSafeCipher.sealBox(plain, ownerKey.kid, ciphertext, ssX, pot.ownerAddress.lowercase())
        } else {
            KasiaCipher.encrypt(plain, pot.owner, senderKey).toBytes()
        }
        val payload = PREFIX + sealed
        if (payload.size > maxPayloadBytes(pot.version)) throw GiftRequestNoteException(Failure.TOO_LONG)
        return payload
    }

    companion object {
        const val MESSAGE_LIMIT = 100

        /** So that a request always costs the pot less than the contract's MAX_FEE (audit 2026-12-05-2 L5). */
        const val MESSAGE_BYTES = 300
        const val MAX_PAYLOAD_BYTES = 700
        /** A box is about 1,160 bytes more: version 2's request then costs about 0.0045 KAS at most, under its 0.005. */
        const val MAX_PAYLOAD_BYTES_V2 = 1_900
        fun maxPayloadBytes(version: Int): Int = if (version == 2) MAX_PAYLOAD_BYTES_V2 else MAX_PAYLOAD_BYTES
        const val PREFIX_TEXT = "kchat:1:giftask:"
        val PREFIX: ByteArray get() = PREFIX_TEXT.toByteArray(Charsets.UTF_8)

        /** A message as it can go: trimmed, then cut to the characters (as a person counts them) and bytes a note holds. */
        fun trimmed(text: String): String {
            val trimmed = text.trim()
            val breaks = BreakIterator.getCharacterInstance().apply { setText(trimmed) }
            val ends = ArrayList<Int>()
            var end = breaks.next()
            while (end != BreakIterator.DONE && ends.size < MESSAGE_LIMIT) {
                ends += end
                end = breaks.next()
            }
            var count = ends.size
            while (count > 0 && trimmed.substring(0, ends[count - 1]).toByteArray(Charsets.UTF_8).size > MESSAGE_BYTES) count--
            return if (count == 0) "" else trimmed.substring(0, ends[count - 1])
        }

        fun signingHash(pot: String, a: String, m: String, d: String): ByteArray =
            MessageDigest.getInstance("SHA-256").digest("kachat-giftask-v1|${pot.lowercase()}|${a.lowercase()}|$m|$d".toByteArray(Charsets.UTF_8))

        /** The note, signed with the asker's chatting key. */
        fun make(pot: String, address: String, message: String, mark: String, key: ByteArray): GiftRequestNote {
            val note = GiftRequestNote(a = address.lowercase(), m = trimmed(message), d = mark)
            return note.copy(s = KachatNames.hex(GroupCipher.sign(signingHash(pot, note.a, note.m, note.d), key)))
        }

        /** Strictly, as the iPhone decodes it: four strings, or no note. */
        internal fun parse(text: String): GiftRequestNote? = runCatching {
            val json = JsonParser.parseString(text).asJsonObject
            fun string(name: String): String = json.get(name).asJsonPrimitive.also { require(it.isString) }.asString
            GiftRequestNote(a = string("a"), m = string("m"), d = string("d"), s = string("s"))
        }.getOrNull()

        /**
         * The note in a request's payload to [pot], opened with the owner's key: null for anything else, a note on another
         * network (audit 2026-12-05-2 L6), or one its address didn't sign (M3).
         */
        fun open(
            payloadHex: String, privateKey: ByteArray, pot: String,
            /** The owner's quantum-safe keys: a version 2 pot's note is a box to them (iOS 5.6). */
            quantumSafe: com.kachat.app.services.quantumsafe.QuantumSafeReader.Context? = null,
        ): GiftRequestNote? {
            if (payloadHex.length > MAX_PAYLOAD_BYTES_V2 * 4) return null
            val payload = KasiaCipher.hexBytes(payloadHex) ?: return null
            val prefix = PREFIX
            if (payload.size < prefix.size || !payload.copyOfRange(0, prefix.size).contentEquals(prefix)) return null
            val body = payload.copyOfRange(prefix.size, payload.size)
            val boxed = if (com.kachat.app.services.quantumsafe.QuantumSafeCipher.kind(body) == com.kachat.app.services.quantumsafe.QuantumSafeCipher.BOX) {
                (com.kachat.app.services.quantumsafe.QuantumSafeReader.open(body, quantumSafe)
                    as? com.kachat.app.services.quantumsafe.QuantumSafeReader.Outcome.Opened)?.plaintext?.let { KasiaCipher.strictUtf8(it) }
            } else null
            val text = boxed ?: run {
                val sealed = KasiaCipher.EncryptedMessage.fromBytes(body) ?: return null
                runCatching { KasiaCipher.decrypt(sealed, privateKey) }.getOrNull()
            } ?: return null
            val note = parse(text) ?: return null
            val address = KaspaAddress.onActiveNetwork(note.a)?.lowercase() ?: return null
            val (version, key) = runCatching { KaspaAddress.decode(address) }.getOrNull() ?: return null
            if (version.toInt() != 0 || key.size != 32) return null
            val signature = KasiaCipher.hexBytes(note.s) ?: return null
            if (!GroupCipher.verify(signature, signingHash(pot, address, note.m, note.d), key)) return null
            return GiftRequestNote(a = address, m = trimmed(note.m), d = note.d.take(32), s = note.s)
        }
    }
}

/** A note over the payload's cap; [message] is the localized reason. */
class GiftRequestNoteException(val failure: GiftRequestNote.Failure) : IllegalStateException() {
    override val message: String
        get() = covenantText(R.string.grcoreb4_message_too_long, "Your message is too long. Make it shorter and try again.")
}

/**
 * This phone: a secret that makes its mark for each pot (never the same one twice, so two owners can't tell it's the same
 * phone), and the pots it asked. The iPhone keeps it in the Keychain, which outlives K being deleted; Android has nothing
 * that does without a server or a backup, so here it's in K's own encrypted storage (as `InviteOpenedHere`) and goes with
 * K. Made only when there's none: a store that can't be read now says so, and what's there is never replaced (audit
 * 2026-12-05-2 L2).
 */
object GiftRequestPhone {
    private const val TAG = "GiftRequestPhone"
    private const val FILE = "kachat_giftask_secure"
    private const val KEY = "phone"
    private const val ASKED_KEPT = 200

    private class Saved(val secret: ByteArray, val asked: List<String> = emptyList())

    private val lock = Any()
    @Volatile private var store: SharedPreferences? = null

    /** The encrypted store, or null when the Keystore won't open it now (nothing on disk is touched then). */
    private fun store(context: Context): SharedPreferences? {
        store?.let { return it }
        return try {
            val app = context.applicationContext ?: context
            val masterKey = MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                app, FILE, masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            ).also { store = it }
        } catch (e: Exception) {
            Log.w(TAG, "This phone's records couldn't be opened: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Null when the records can't be read: only "not there" makes a new secret. */
    private fun read(context: Context): Saved? {
        synchronized(lock) {
            val prefs = store(context) ?: return null
            val text = try {
                prefs.getString(KEY, null)
            } catch (e: Exception) {
                Log.w(TAG, "This phone's records couldn't be read: ${e.javaClass.simpleName}")
                return null
            }
            // there but unreadable: kept as it is, and nothing is asked
            if (text != null) return decode(text)
            val made = Saved(ByteArray(32).also { SecureRandom().nextBytes(it) })
            return if (write(prefs, made)) made else null
        }
    }

    private fun write(prefs: SharedPreferences, saved: Saved): Boolean = try {
        prefs.edit().putString(KEY, encode(saved)).commit()
    } catch (e: Exception) {
        Log.w(TAG, "This phone's records couldn't be written: ${e.javaClass.simpleName}")
        false
    }

    private fun encode(saved: Saved): String = JsonObject().apply {
        addProperty("secret", KachatNames.hex(saved.secret))
        add("asked", JsonArray().apply { saved.asked.forEach { add(it) } })
    }.toString()

    private fun decode(text: String): Saved? = runCatching {
        val json = JsonParser.parseString(text).asJsonObject
        val secret = KasiaCipher.hexBytes(json.get("secret").asString)?.takeIf { it.size == 32 } ?: return@runCatching null
        Saved(secret, json.getAsJsonArray("asked")?.map { it.asString }.orEmpty())
    }.getOrNull()

    /** This phone's mark for [pot]: 16 hex characters; null when the records can't be read. */
    fun mark(context: Context, pot: String): String? = read(context)?.let { mark(it.secret, pot) }

    internal fun mark(secret: ByteArray, pot: String): String =
        KachatNames.hex(MessageDigest.getInstance("SHA-256").digest(secret + pot.lowercase().toByteArray(Charsets.UTF_8)).copyOfRange(0, 8))

    fun hasAsked(context: Context, pot: String): Boolean = read(context)?.asked?.contains(pot.lowercase()) ?: false

    fun noteAsked(context: Context, pot: String) {
        synchronized(lock) {
            val now = read(context) ?: return
            if (now.asked.contains(pot.lowercase())) return
            val prefs = store(context) ?: return
            write(prefs, Saved(now.secret, (now.asked + pot.lowercase()).takeLast(ASKED_KEPT)))
        }
    }
}
