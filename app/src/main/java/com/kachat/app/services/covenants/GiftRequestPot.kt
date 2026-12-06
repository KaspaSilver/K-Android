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
    @Suppress("UNUSED_PARAMETER") checked: Boolean,
) {
    enum class Entry(internal val tagHex: String) {
        ASK("030e3147"),
        TAKE_OUT("8e53bef6");

        /** silverc's dispatch tags. */
        val tag: ByteArray get() = KachatNames.unhex(tagHex)
    }

    val owner: ByteArray get() = ownerKey.copyOf()

    val ownerAddress: String get() = KaspaAddress.encode(KachatNamesService.addressPrefix, 0x00, ownerKey)
    val redeem: ByteArray get() = HEAD + ownerKey + TAIL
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
        ) { fee -> if (fee <= MAX_FEE && amount >= fee + LEAST) listOf(ContractOutput(amount - fee, script)) else null }
    }

    /** Everything in the pot, to one of the owner's addresses. */
    fun takeOut(coins: List<UtxoEntry>, to: String, privateKey: ByteArray): RawTransaction = ContractSpend.build(
        coins = coins, redeem = redeem, lockingScript = lockingScript, tag = Entry.TAKE_OUT.tag, sigOps = 1,
        lockTime = 0L, to = to, privateKey = privateKey,
    )

    override fun equals(other: Any?): Boolean = this === other || (other is GiftRequestPot && ownerKey.contentEquals(other.ownerKey))
    override fun hashCode(): Int = ownerKey.contentHashCode()
    override fun toString(): String = "GiftRequestPot($address)"

    companion object {
        /** What one request may cost the pot at most, how often each coin can be asked with (DAA score, ten a second), and
         *  the least a request leaves on a coin: all as the contract has them (audit 2026-12-05-2 H1). */
        const val MAX_FEE: Long = 250_000L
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
        val TAIL: ByteArray get() = KachatNames.unhex("ac697551676a6868")

        private const val HEAD_SIZE = 115
        private const val TAIL_SIZE = 8

        operator fun invoke(owner: ByteArray): GiftRequestPot? = of(owner)
        operator fun invoke(ownerAddress: String): GiftRequestPot? = fromOwnerAddress(ownerAddress)

        fun of(owner: ByteArray): GiftRequestPot? = if (owner.size == 32) GiftRequestPot(owner.copyOf(), true) else null

        /** The pot of whoever's chatting address this is. */
        fun fromOwnerAddress(ownerAddress: String): GiftRequestPot? {
            val (version, key) = runCatching { KaspaAddress.decode(ownerAddress.trim().lowercase()) }.getOrNull() ?: return null
            if (version.toInt() != 0) return null
            return of(key)
        }

        /** The pot a script is, or null (iOS `CovenantReader`: the head, a key, the tail). */
        fun fromRedeem(redeem: ByteArray): GiftRequestPot? {
            if (redeem.size != HEAD_SIZE + 32 + TAIL_SIZE) return null
            if (!redeem.copyOfRange(0, HEAD_SIZE).contentEquals(HEAD)) return null
            if (!redeem.copyOfRange(HEAD_SIZE + 32, redeem.size).contentEquals(TAIL)) return null
            return of(redeem.copyOfRange(HEAD_SIZE, HEAD_SIZE + 32))
        }

        /** A coin a request can use: ordinary, and able to pay one. */
        fun takesRequests(coin: UtxoEntry): Boolean =
            coin.utxoEntry.covenantId.isNullOrEmpty() && coin.utxoEntry.amount >= LEAST + MAX_FEE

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

    /** Throws [GiftRequestNoteException] when the payload would be over [MAX_PAYLOAD_BYTES]. */
    fun sealed(to: ByteArray, senderKey: ByteArray): ByteArray {
        val sealed = KasiaCipher.encrypt(json.toByteArray(Charsets.UTF_8), to, senderKey).toBytes()
        val payload = PREFIX + sealed
        if (payload.size > MAX_PAYLOAD_BYTES) throw GiftRequestNoteException(Failure.TOO_LONG)
        return payload
    }

    companion object {
        const val MESSAGE_LIMIT = 100

        /** So that a request always costs the pot less than the contract's MAX_FEE (audit 2026-12-05-2 L5). */
        const val MESSAGE_BYTES = 300
        const val MAX_PAYLOAD_BYTES = 700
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
        fun open(payloadHex: String, privateKey: ByteArray, pot: String): GiftRequestNote? {
            if (payloadHex.length > MAX_PAYLOAD_BYTES * 4) return null
            val payload = KasiaCipher.hexBytes(payloadHex) ?: return null
            val prefix = PREFIX
            if (payload.size < prefix.size || !payload.copyOfRange(0, prefix.size).contentEquals(prefix)) return null
            val sealed = KasiaCipher.EncryptedMessage.fromBytes(payload.copyOfRange(prefix.size, payload.size)) ?: return null
            val text = runCatching { KasiaCipher.decrypt(sealed, privateKey) }.getOrNull() ?: return null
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
