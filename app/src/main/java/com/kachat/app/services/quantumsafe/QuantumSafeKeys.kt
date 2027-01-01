package com.kachat.app.services.quantumsafe

import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters

/**
 * Quantum-safe chats' keys (iOS `QuantumSafeKeys`, QUANTUM_SAFE_CHATS.md section 4). Every one comes from the BIP39
 * seed (the words and passphrase), never from the chatting private key: a quantum computer can work that out from the
 * chatting address, but not the seed.
 *
 * ```
 * root       = HKDF-SHA256(ikm = seed64, salt = "kachat-pq-v1",     info = UTF8(chatting address, lowercase))
 * selfKey    = HKDF-SHA256(ikm = root,   salt = "kachat-self-v1",   info = "")
 * kemSeed(k) = HKDF-SHA256(ikm = root,   salt = "kachat-pq-kem-v1", info = u32le(k))
 * sigSeed(k) = HKDF-SHA256(ikm = root,   salt = "kachat-pq-sig-v1", info = u32le(k))
 * archiveKey = HKDF-SHA256(ikm = root,   salt = "kachat-archive-v2", info = "")
 * ```
 */
class QuantumSafeKeys(seed: ByteArray, chattingAddress: String) {
    /** The chatting address these keys belong to, lowercase. */
    val account: String = chattingAddress.lowercase()
    val root: ByteArray = hkdf(seed, "kachat-pq-v1", account.toByteArray(Charsets.UTF_8))

    /** Seals what only this account reads back (its copy of a chat key, notes to itself). */
    val selfKey: ByteArray by lazy { hkdf(root, "kachat-self-v1", ByteArray(0)) }

    /** Seals an exported chat archive ([com.kachat.app.services.BackupCrypto], version 2; iOS 02665da9). */
    val archiveKey: ByteArray by lazy { hkdf(root, "kachat-archive-v2", ByteArray(0)) }

    /** X-Wing private key [kid] (its 32-byte seed). */
    fun kemSeed(kid: Long): ByteArray = hkdf(root, "kachat-pq-kem-v1", u32le(kid))

    /** ML-DSA-65 private key [kid] (its 32-byte seed). */
    fun sigSeed(kid: Long): ByteArray = hkdf(root, "kachat-pq-sig-v1", u32le(kid))

    override fun equals(other: Any?): Boolean = other is QuantumSafeKeys && other.account == account && other.root.contentEquals(root)
    override fun hashCode(): Int = account.hashCode() * 31 + root.contentHashCode()

    companion object {
        fun hkdf(ikm: ByteArray, salt: String, info: ByteArray): ByteArray = hkdf(ikm, salt.toByteArray(Charsets.UTF_8), info)

        fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
            val generator = HKDFBytesGenerator(SHA256Digest())
            generator.init(HKDFParameters(ikm, salt, info))
            val out = ByteArray(32)
            generator.generateBytes(out, 0, 32)
            return out
        }

        fun u32le(value: Long): ByteArray = byteArrayOf(
            (value and 0xFF).toByte(), ((value shr 8) and 0xFF).toByte(),
            ((value shr 16) and 0xFF).toByte(), ((value shr 24) and 0xFF).toByte(),
        )

        fun u64le(value: Long): ByteArray = ByteArray(8) { ((value ushr (8 * it)) and 0xFF).toByte() }

        fun readU32le(bytes: ByteArray, at: Int): Long =
            (0 until 4).fold(0L) { acc, i -> acc or ((bytes[at + i].toLong() and 0xFF) shl (8 * i)) }

        fun readU64le(bytes: ByteArray, at: Int): Long =
            (0 until 8).fold(0L) { acc, i -> acc or ((bytes[at + i].toLong() and 0xFF) shl (8 * i)) }
    }
}
