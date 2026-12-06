package com.kachat.app.util

import androidx.annotation.StringRes
import com.kachat.app.R
import com.kachat.app.services.kachatnames.KachatNames
import org.bitcoinj.base.Base58
import org.bitcoinj.crypto.DeterministicKey
import java.security.MessageDigest

// KasSigner multisig (Cold Storage, owner 2026-12-03, iOS 345a03c3 `MultisigGroup.swift`): Kaspa's 45'
// scheme as rusty-kaspa's wallet and KasSigner v1.1 make it (KasSigner repo:
// crates/kassigner-kaspa/src/multisig.rs, descriptor.rs, group.rs; its own test data is what
// `MultisigSelfTest` checks). Only public keys here: every signature is made on a KasSigner.

/** A string in the app's language; where there's no app (a unit test), [fallback]. */
internal fun multisigText(@StringRes id: Int, fallback: String, vararg args: Any?): String =
    runCatching { tr(id, *args) }.getOrDefault(fallback)

/** Where one address of a group is: whose branch, receive (0) or change (1), and its number. */
data class MultisigPlace(val cosigner: Int, val chain: Int, val index: Int) {
    /** This branch and chain, as [com.kachat.app.services.MultisigWallet.highest] keeps it. */
    val branchKey: Int get() = cosigner * 2 + chain

    /** What its name and hiding are saved under. */
    val key: String get() = "$cosigner/$chain/$index"

    companion object {
        const val RECEIVE = 0
        const val CHANGE = 1

        /** A place from its [key]; null when it isn't one. */
        fun fromKey(key: String): MultisigPlace? = key.split("/").mapNotNull { it.toIntOrNull() }.takeIf { it.size == 3 }
            ?.let { (cosigner, chain, index) -> MultisigPlace(cosigner, chain, index) }
    }
}

/**
 * M of N cosigner keys (`m/45'/111111'/0'`). The keys are kept in cosigner order: their base58 texts
 * sorted by bytes, so every unit and wallet holding the same keys builds the same addresses, and a
 * key's place in that order is its cosigner number and its place in every script.
 *
 * Making one checks everything (a saved group is checked again as it's read: a changed key would be
 * another wallet) and throws [MultisigGroupException].
 */
class MultisigGroup(val required: Int, kpubs: List<String>) {
    /** In cosigner order. */
    val kpubs: List<String>

    init {
        if (kpubs.size !in 2..MAX_KEYS) throw MultisigGroupException(GroupError.KEY_COUNT)
        if (required !in 1..kpubs.size) throw MultisigGroupException(GroupError.THRESHOLD)
        // a key text has one length and is ASCII, so sorting the texts sorts the encoded bytes
        val sorted = kpubs.sorted()
        val seen = HashSet<String>()
        for (text in sorted) {
            val key = cosignerKey(text) ?: throw MultisigGroupException(GroupError.BAD_KEY)
            // by its public key, whatever its text says: the holder of a key twice in a group could
            // not tell which place is theirs
            if (!seen.add(key.pubKey.toHex())) throw MultisigGroupException(GroupError.REPEATED_KEY)
        }
        this.kpubs = sorted
    }

    enum class GroupError(@StringRes internal val text: Int) {
        NOT_A_DESCRIPTOR(R.string.msig345_not_a_descriptor),
        BAD_KEY(R.string.msig345_bad_key),
        NOT_A_COSIGNER_KEY(R.string.msig345_not_a_cosigner_key),
        REPEATED_KEY(R.string.msig345_repeated_key),
        KEY_COUNT(R.string.msig345_key_count),
        THRESHOLD(R.string.msig345_threshold),
    }

    val total: Int get() = kpubs.size

    /** "2 of 3" */
    val title: String get() = multisigText(R.string.ga54_x_of_y, "$required of $total", required, total)

    /** The whole group in one line: what every cosigner keeps, and what a KasSigner loads to check change. */
    val descriptor: String get() = "$DESCRIPTOR_PREFIX$required,${kpubs.joinToString(",")})"

    /** A key's cosigner number; null when it isn't one of this group's. */
    fun position(kpub: String): Int? = kpubs.indexOf(kpub).takeIf { it >= 0 }

    /** `OP_M <key>... OP_N OP_CHECKMULTISIG`, the keys in cosigner order, each derived at [place]. */
    fun redeem(place: MultisigPlace): ByteArray {
        val keys = keys(place)
        val script = ByteArray(3 + 33 * keys.size)
        var at = 0
        script[at++] = (0x50 + required).toByte()
        for (key in keys) {
            script[at++] = 0x20
            key.copyInto(script, at)
            at += 32
        }
        script[at++] = (0x50 + keys.size).toByte()
        script[at] = 0xAE.toByte()
        return script
    }

    /** The x-only keys of [place], in cosigner order: what its signatures are checked against. */
    fun keys(place: MultisigPlace): List<ByteArray> = MultisigKeyCache.keys(this, place)

    /** `OP_BLAKE2B <hash> OP_EQUAL`. */
    fun lockingScript(place: MultisigPlace): ByteArray = KachatNames.Codec.p2shScript(redeem(place))

    /** Mainnet only: a KasSigner signs for no other network. */
    fun address(place: MultisigPlace): String =
        KaspaAddress.encode(KaspaNetwork.Type.MAINNET.hrp, 0x08, KachatNames.blake2b256(redeem(place)))

    /** Bytes a redeem script of this group takes. */
    val redeemLength: Int get() = 3 + 33 * total

    /** A signed input's script: the signatures, then the redeem script pushed. */
    val signatureScriptLength: Int
        get() = required * 66 + (if (redeemLength <= 75) 1 else if (redeemLength <= 255) 2 else 3) + redeemLength

    override fun equals(other: Any?): Boolean =
        this === other || (other is MultisigGroup && required == other.required && kpubs == other.kpubs)

    override fun hashCode(): Int = 31 * kpubs.hashCode() + required

    override fun toString(): String = descriptor

    companion object {
        /** The most a KasSigner signs. */
        const val MAX_KEYS = 5
        const val DESCRIPTOR_PREFIX = "multi_hd45("

        private fun isNewline(c: Char) = c == '\n' || c == '\r' || c == '\u000B' || c == '\u000C' || c == '\u0085' || c == ' ' || c == ' '

        /** `multi_hd45(M,<kpub>,...)`, with or without KasSigner's `#` line above it. The written order
         *  means nothing. Throws [MultisigGroupException]. */
        fun fromDescriptor(text: String): MultisigGroup {
            var body = text.trim()
            if (body.startsWith("﻿")) body = body.substring(1)
            if (body.startsWith("#")) {
                val end = body.indexOfFirst { isNewline(it) }
                if (end < 0) throw MultisigGroupException(GroupError.NOT_A_DESCRIPTOR)
                body = body.substring(end + 1).trim()
            }
            if (!body.startsWith(DESCRIPTOR_PREFIX) || !body.endsWith(")")) throw MultisigGroupException(GroupError.NOT_A_DESCRIPTOR)
            val parts = body.substring(DESCRIPTOR_PREFIX.length, body.length - 1).split(",")
            val first = parts.first()
            if (first.isEmpty() || !first.all { it in '0'..'9' } || first.startsWith("0")) throw MultisigGroupException(GroupError.NOT_A_DESCRIPTOR)
            val required = first.toIntOrNull() ?: throw MultisigGroupException(GroupError.NOT_A_DESCRIPTOR)
            return MultisigGroup(required, parts.drop(1))
        }

        /** A key as the scheme needs it: the exact text of an account-level kpub that derives. */
        internal fun cosignerKey(text: String): DeterministicKey? {
            // `parse` trims: a key's text is kept and compared as it is
            if (text.any { it.isWhitespace() }) return null
            val parsed = KaspaExtendedPublicKey.parse(text).getOrNull() ?: return null
            if (parsed.depth != 3) return null
            return runCatching {
                KaspaExtendedPublicKey.toDeterministicKey(parsed).also { KaspaExtendedPublicKey.deriveChild(it, 0) }
            }.getOrNull()
        }
    }
}

/** A group K refuses to make or read; [message] is the localized reason. */
class MultisigGroupException(val error: MultisigGroup.GroupError) : IllegalArgumentException() {
    override val message: String get() = multisigText(error.text, error.name)
}

/** Each group's keys worked down to every branch's two chains, once a launch: an address after that is
 *  one step per key. */
internal object MultisigKeyCache {
    private data class Branch(val group: MultisigGroup, val cosigner: Int, val chain: Int)

    private val lock = Any()
    private val branches = HashMap<Branch, List<DeterministicKey>>()
    private val derived = HashMap<Branch, HashMap<Int, List<ByteArray>>>()

    /** Never changed by a caller: the arrays are the cache's own. */
    fun keys(group: MultisigGroup, place: MultisigPlace): List<ByteArray> {
        val branch = Branch(group, place.cosigner, place.chain)
        val parents = synchronized(lock) {
            derived[branch]?.get(place.index)?.let { return it }
            branches[branch]
        }
        val chainKeys = parents ?: group.kpubs.map { text ->
            val parsed = KaspaExtendedPublicKey.parse(text).getOrNull() ?: throw MultisigGroupException(MultisigGroup.GroupError.BAD_KEY)
            val root = KaspaExtendedPublicKey.toDeterministicKey(parsed)
            KaspaExtendedPublicKey.deriveChild(KaspaExtendedPublicKey.deriveChild(root, place.cosigner), place.chain)
        }
        val keys = chainKeys.map { KaspaExtendedPublicKey.xOnlyPubKey(KaspaExtendedPublicKey.deriveChild(it, place.index)) }
        synchronized(lock) {
            branches[branch] = chainKeys
            derived.getOrPut(branch) { HashMap() }[place.index] = keys
        }
        return keys
    }
}

/** What a KasSigner (or another K) hands over while a multisig wallet is being made. */
sealed class MultisigImport {
    /**
     * A cosigner's key. [marked]: it came with its path (`[fingerprint/45'/111111'/0']kpub...`, a
     * unit's `.K45` file), so it's certainly a multisig one. A bare kpub is the same 111 characters as
     * a watch-only (`44'`) one: only the person knows which screen it was read from.
     */
    data class Key(val kpub: String, val marked: Boolean) : MultisigImport()
    data class Group(val group: MultisigGroup) : MultisigImport()

    companion object {
        private const val COSIGNER_PATH = "/45'/111111'/0']"

        private fun refused(error: MultisigGroup.GroupError): Result<MultisigImport> = Result.failure(MultisigGroupException(error))

        /** A scanned code's bytes. A failure is always a [MultisigGroupException]. */
        fun read(data: ByteArray): Result<MultisigImport> {
            // a kpub's raw form: what one KasSigner shows another
            if (data.size == 79 && data[0].toInt() == 0x01 &&
                data.copyOfRange(1, 5).contentEquals(byteArrayOf(0x03, 0x8f.toByte(), 0x33, 0x2e))
            ) {
                return key(checked(data.copyOfRange(1, 79)), marked = false)
            }
            val text = String(data, Charsets.UTF_8)
            if (!text.toByteArray(Charsets.UTF_8).contentEquals(data)) return refused(MultisigGroup.GroupError.BAD_KEY)
            // A code is the key or the wallet itself, with no words around it: one frame of a wallet's several
            // can hold a whole key, and isn't one.
            val start = text.trimStart().removePrefix("\uFEFF")
            if (listOf("[", "kpub", "#", MultisigGroup.DESCRIPTOR_PREFIX).none { start.startsWith(it) }) return refused(MultisigGroup.GroupError.BAD_KEY)
            return read(text)
        }

        /** Scanned or pasted text, read wherever it stands: pasted from a chat it may have words around it.
         *  A failure is always a [MultisigGroupException]. */
        fun read(raw: String): Result<MultisigImport> {
            val text = MultisigText.code(raw)
            if (text.startsWith("[")) {
                val fingerprint = text.drop(1).take(8)
                val rest = text.drop(9)
                if (fingerprint.length != 8 || !fingerprint.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                    return refused(MultisigGroup.GroupError.BAD_KEY)
                }
                if (!rest.startsWith(COSIGNER_PATH)) {
                    return refused(if (rest.startsWith("/44'")) MultisigGroup.GroupError.NOT_A_COSIGNER_KEY else MultisigGroup.GroupError.BAD_KEY)
                }
                return key(rest.substring(COSIGNER_PATH.length), marked = true)
            }
            if (text.startsWith("kpub")) return key(text, marked = false)
            if (text.contains(MultisigGroup.DESCRIPTOR_PREFIX)) {
                return try {
                    Result.success(Group(MultisigGroup.fromDescriptor(text)))
                } catch (e: MultisigGroupException) {
                    Result.failure(e)
                }
            }
            return refused(MultisigGroup.GroupError.BAD_KEY)
        }

        private fun key(text: String, marked: Boolean): Result<MultisigImport> {
            if (MultisigGroup.cosignerKey(text) == null) return refused(MultisigGroup.GroupError.BAD_KEY)
            return Result.success(Key(kpub = text, marked = marked))
        }

        /** Base58Check of a key's 78 bytes: its text. */
        private fun checked(body: ByteArray): String {
            val sha = MessageDigest.getInstance("SHA-256")
            val sum = sha.digest(sha.digest(body)).copyOf(4)
            return Base58.encode(body + sum)
        }
    }
}

internal fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (b in this) {
        val v = b.toInt() and 0xFF
        out.append(digits[v ushr 4]).append(digits[v and 0x0F])
    }
    return out.toString()
}

/** Strict: an even number of hex digits, either case; null for anything else (iOS `Data(hexString:)`). */
internal fun bytesFromHex(hex: String): ByteArray? {
    if (hex.length % 2 != 0) return null
    fun nibble(c: Char): Int = when (c) {
        in '0'..'9' -> c - '0'
        in 'a'..'f' -> c - 'a' + 10
        in 'A'..'F' -> c - 'A' + 10
        else -> -1
    }
    val out = ByteArray(hex.length / 2)
    for (i in out.indices) {
        val high = nibble(hex[i * 2])
        val low = nibble(hex[i * 2 + 1])
        if (high < 0 || low < 0) return null
        out[i] = ((high shl 4) or low).toByte()
    }
    return out
}
