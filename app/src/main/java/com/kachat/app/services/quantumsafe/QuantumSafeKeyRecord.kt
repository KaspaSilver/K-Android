package com.kachat.app.services.quantumsafe

import com.kachat.app.util.GroupCipher
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress

/**
 * An account's published quantum-safe keys (iOS `QuantumSafeKeyRecord`, QUANTUM_SAFE_CHATS.md section 5.1): a self-send
 * from the chatting address, `kchat:1:self_stash:pq_key:` then the record's bytes (raw, as every self-stash note's bytes
 * are; the indexer serves them as hex). Public keys only.
 *
 * ```
 * "KPQK" || v = 1 || kid u32le || createdMs u64le || pk (1216, X-Wing) || spk (1952, ML-DSA-65)
 *        || sig (64) || qsig (3309) [|| prevQsig (3309), only when kid > 0]
 * m        = "kachat-pq-key-v1" || v || kid u32le || createdMs u64le || pk || spk || UTF8(chatting address, lowercase)
 * sig      = Schnorr(chatting key) over SHA-256(m)
 * qsig     = ML-DSA-65(sigSeed(kid),     m, context "kachat-pq-key-v1")
 * prevQsig = ML-DSA-65(sigSeed(kid - 1), m, context "kachat-pq-key-change-v1")
 * ```
 */
class QuantumSafeKeyRecord(
    val kid: Long,
    val createdMs: Long,
    /** X-Wing public key, what others encapsulate to. */
    val kemPublicKey: ByteArray,
    /** ML-DSA-65 public key. */
    val signingPublicKey: ByteArray,
    val signature: ByteArray,
    val quantumSignature: ByteArray,
    val previousQuantumSignature: ByteArray?,
) {
    val encoded: ByteArray
        get() = HEADER + byteArrayOf(VERSION.toByte()) + QuantumSafeKeys.u32le(kid) + QuantumSafeKeys.u64le(createdMs) +
            kemPublicKey + signingPublicKey + signature + quantumSignature + (previousQuantumSignature ?: ByteArray(0))

    /** The whole transaction payload. */
    val payload: ByteArray get() = "kchat:1:self_stash:$SCOPE:".toByteArray(Charsets.UTF_8) + encoded

    /**
     * Both signatures, for [address] (the transaction's sender: a record can't be replayed under another address). A key
     * change also needs the signing key of the record before it.
     */
    fun isValid(address: String, previousSigningKey: ByteArray? = null): Boolean {
        val payload = runCatching { KaspaAddress.decode(address).second }.getOrNull() ?: return false
        if (payload.size != 32) return false
        val m = message(kid, createdMs, kemPublicKey, signingPublicKey, address)
        if (!runCatching { GroupCipher.verify(signature, QuantumSafeCipher.sha256(m), payload) }.getOrDefault(false)) return false
        if (!QuantumSafeSigner.isValid(quantumSignature, m, CONTEXT.toByteArray(Charsets.UTF_8), signingPublicKey)) return false
        if (kid == 0L) return true
        val previous = previousQuantumSignature ?: return false
        previousSigningKey ?: return false
        return QuantumSafeSigner.isValid(previous, m, CHANGE_CONTEXT.toByteArray(Charsets.UTF_8), previousSigningKey)
    }

    override fun equals(other: Any?): Boolean = other is QuantumSafeKeyRecord && other.encoded.contentEquals(encoded)
    override fun hashCode(): Int = kemPublicKey.contentHashCode()

    companion object {
        const val SCOPE = "pq_key"
        const val VERSION = 1
        val HEADER = "KPQK".toByteArray(Charsets.US_ASCII)
        private const val CONTEXT = "kachat-pq-key-v1"
        private const val CHANGE_CONTEXT = "kachat-pq-key-change-v1"
        private const val FIXED = 4 + 1 + 4 + 8 + 1216 + 1952 + 64 + 3309

        fun message(kid: Long, createdMs: Long, kemPublicKey: ByteArray, signingPublicKey: ByteArray, address: String): ByteArray =
            "kachat-pq-key-v1".toByteArray(Charsets.UTF_8) + byteArrayOf(VERSION.toByte()) + QuantumSafeKeys.u32le(kid) +
                QuantumSafeKeys.u64le(createdMs) + kemPublicKey + signingPublicKey + address.lowercase().toByteArray(Charsets.UTF_8)

        /** A new record for [keys]' account. [chattingPrivateKey] signs `sig`. Key changes (kid > 0) are signed by the key before too. */
        fun make(keys: QuantumSafeKeys, kid: Long, createdMs: Long, chattingPrivateKey: ByteArray): QuantumSafeKeyRecord {
            val pk = QuantumSafeKEM.publicKey(keys.kemSeed(kid))
            val spk = QuantumSafeSigner.publicKey(keys.sigSeed(kid))
            val m = message(kid, createdMs, pk, spk, keys.account)
            val sig = GroupCipher.sign(QuantumSafeCipher.sha256(m), chattingPrivateKey)
            val qsig = QuantumSafeSigner.sign(m, CONTEXT.toByteArray(Charsets.UTF_8), keys.sigSeed(kid))
            val prev = if (kid == 0L) null else QuantumSafeSigner.sign(m, CHANGE_CONTEXT.toByteArray(Charsets.UTF_8), keys.sigSeed(kid - 1))
            return QuantumSafeKeyRecord(kid, createdMs, pk, spk, sig, qsig, prev)
        }

        /** Parses only; [isValid] checks it. */
        fun parse(d: ByteArray): QuantumSafeKeyRecord? {
            if (d.size != FIXED && d.size != FIXED + 3309) return null
            if (!d.copyOf(4).contentEquals(HEADER) || d[4].toInt() != VERSION) return null
            var at = 5
            fun take(n: Int): ByteArray = d.copyOfRange(at, at + n).also { at += n }
            val kid = QuantumSafeKeys.readU32le(take(4), 0)
            val createdMs = QuantumSafeKeys.readU64le(take(8), 0)
            val pk = take(1216)
            val spk = take(1952)
            val sig = take(64)
            val qsig = take(3309)
            val prev = if (d.size > FIXED) take(3309) else null
            // a first key has no key before it; a change must carry the old key's signature
            if ((kid == 0L) != (prev == null)) return null
            return QuantumSafeKeyRecord(kid, createdMs, pk, spk, sig, qsig, prev)
        }

        /** From the indexer's `stashed_data` (hex of the bytes after the scope). */
        fun fromStashedHex(hex: String): QuantumSafeKeyRecord? {
            if (hex.length >= 20_000) return null
            return KasiaCipher.hexBytes(hex)?.let { parse(it) }
        }
    }
}
