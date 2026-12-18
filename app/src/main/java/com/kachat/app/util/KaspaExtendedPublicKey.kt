package com.kachat.app.util

import org.bitcoinj.base.Base58
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.DeterministicKey
import org.bitcoinj.crypto.HDKeyDerivation
import org.bitcoinj.crypto.HDPath
import org.bitcoinj.crypto.LazyECPoint
import java.nio.ByteBuffer

/**
 * Parses a Kaspium-compatible "kpub..." extended public key (Base58Check, custom BIP32 version
 * bytes `0x038f332e` — confirmed against KasSigner's `bootloader/src/wallet/xpub.rs`) and derives
 * watch-only child addresses from it. No private key material is ever involved — this is the
 * entire point of the Cold Storage feature: KaChat never holds or needs the signing key.
 *
 * Bitcoinj's own `DeterministicKey.deserializeB58`/`deserialize` hard-reject any version-byte
 * header not tied to one of its built-in `Network`s, so a Kaspa kpub can't go through those —
 * instead the raw 78-byte BIP32 payload is decoded manually and fed into `DeterministicKey`'s
 * lower-level constructor that builds a public-only key from its raw components directly.
 */
object KaspaExtendedPublicKey {
    private val KPUB_VERSION = byteArrayOf(0x03, 0x8f.toByte(), 0x33, 0x2e)

    // version(4) + depth(1) + parentFingerprint(4) + childNumber(4) + chainCode(32) + pubkey(33)
    private const val PAYLOAD_SIZE = 78

    data class ParsedKpub(
        val depth: Int,
        val parentFingerprint: Int,
        val childNumber: Int,
        val chainCode: ByteArray,
        val compressedPubKey: ByteArray
    )

    fun parse(kpubString: String): Result<ParsedKpub> {
        return try {
            val payload = Base58.decodeChecked(kpubString.trim())
            if (payload.size != PAYLOAD_SIZE) {
                return Result.failure(IllegalArgumentException("Unexpected kpub payload size: ${payload.size}"))
            }
            if (!payload.copyOfRange(0, 4).contentEquals(KPUB_VERSION)) {
                return Result.failure(IllegalArgumentException("Not a Kaspa kpub (wrong version bytes)"))
            }
            // BIP32 extended-key fields are big-endian (unlike Kaspa's own little-endian tx wire format).
            val buffer = ByteBuffer.wrap(payload)
            Result.success(
                ParsedKpub(
                    depth = payload[4].toInt() and 0xFF,
                    parentFingerprint = buffer.getInt(5),
                    childNumber = buffer.getInt(9),
                    chainCode = payload.copyOfRange(13, 45),
                    compressedPubKey = payload.copyOfRange(45, 78)
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** A kpub K can watch: its first address is worked out too, so one that can't be derived (a key
     *  off the curve, or a crafted depth) is refused before it's saved, not at every launch after
     *  (iOS 345a03c3 `importAccount`, audit 2026-12-03 L2). */
    fun isValidKpub(kpubString: String): Boolean {
        val parsed = parse(kpubString).getOrNull() ?: return false
        if (parsed.depth >= 250) return false
        return runCatching { deriveChildAddress(toDeterministicKey(parsed), 0, 0) }.isSuccess
    }

    /** The public child [index] of [key]; never a hardened one, nor one below depth 255 (iOS
     *  345a03c3 `deriveChild`). */
    fun deriveChild(key: DeterministicKey, index: Int): DeterministicKey {
        require(index >= 0) { "Cannot derive a hardened child from a public key" }
        require(key.depth < 255) { "Cannot derive below this key" }
        return HDKeyDerivation.deriveChildKey(key, ChildNumber(index, false))
    }

    /** The x-only 32-byte public key (Kaspa's Schnorr form, used in scripts). */
    fun xOnlyPubKey(key: DeterministicKey): ByteArray {
        val pubKey = key.pubKey
        return if (pubKey.size == 33) pubKey.copyOfRange(1, 33) else pubKey
    }

    /** A pubkey-only bitcoinj key rooted at the imported kpub's own level — relative child indices from here on. */
    fun toDeterministicKey(parsed: ParsedKpub): DeterministicKey {
        return DeterministicKey(
            HDPath.M(),
            parsed.chainCode,
            LazyECPoint(parsed.compressedPubKey),
            null,
            parsed.depth,
            parsed.parentFingerprint
        )
    }

    /**
     * Derives address `chain/index` (chain 0 = external/receive, 1 = internal/change) from the
     * kpub's own root — non-hardened public derivation only, exactly what BIP32 allows without
     * ever needing a private key. Mirrors [com.kachat.app.services.WalletManager]'s own
     * pubkey-to-address conversion (strip the leading parity byte off the 33-byte compressed
     * key, encode the remaining x-only 32 bytes as a Schnorr (version 0) address).
     */
    fun deriveChildAddress(rootKey: DeterministicKey, chain: Int, index: Int, prefix: String = KaspaNetwork.hrp): String {
        val rootId = rootIdOf(rootKey)
        val addressKeyId = "$rootId/$chain/$index/$prefix"
        synchronized(addressCache) { addressCache[addressKeyId] }?.let { return it }
        val chainKeyId = "$rootId/$chain"
        val chainKey = synchronized(chainKeyCache) { chainKeyCache[chainKeyId] }
            ?: HDKeyDerivation.deriveChildKey(rootKey, ChildNumber(chain, false))
                .also { synchronized(chainKeyCache) { chainKeyCache[chainKeyId] = it } }
        val addressKey = HDKeyDerivation.deriveChildKey(chainKey, ChildNumber(index, false))
        val pubKey = addressKey.pubKey
        val xOnlyPubKey = if (pubKey.size == 33) pubKey.sliceArray(1..32) else pubKey
        return KaspaAddress.encode(prefix, 0x00, xOnlyPubKey)
            .also { synchronized(addressCache) { addressCache[addressKeyId] = it } }
    }

    // Derived chain keys and addresses, by the root's public key + chain code: public data only,
    // and the same kpub is derived again on every screen open, refresh and notifier pass.
    private fun rootIdOf(rootKey: DeterministicKey): String {
        val bytes = rootKey.pubKey + rootKey.chainCode
        val out = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            val v = b.toInt() and 0xFF
            out.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return out.toString()
    }

    private const val HEX = "0123456789abcdef"

    /**
     * Writes an account node as "kpub..." (BIP32's 78 bytes: version, depth, the parent's fingerprint, the child
     * number, chain code, compressed key; Base58Check), what Kaspium, KasWare and KasSigner read (iOS 5.6
     * `KaspaExtendedPublicKey.serialize`). Public data only; null when a part has the wrong size.
     */
    fun serialize(publicKey: ByteArray, chainCode: ByteArray, depth: Int, parentPublicKey: ByteArray, childNumber: Int): String? {
        if (publicKey.size != 33 || chainCode.size != 32 || parentPublicKey.size != 33) return null
        val payload = java.io.ByteArrayOutputStream(PAYLOAD_SIZE + 4)
        payload.write(KPUB_VERSION)
        payload.write(depth and 0xFF)
        val sha = java.security.MessageDigest.getInstance("SHA-256")
        payload.write(RIPEMD160.hash(sha.digest(parentPublicKey)), 0, 4)
        for (shift in intArrayOf(24, 16, 8, 0)) payload.write((childNumber ushr shift) and 0xFF)
        payload.write(chainCode)
        payload.write(publicKey)
        val body = payload.toByteArray()
        val checksum = sha.digest(sha.digest(body)).copyOfRange(0, 4)
        return Base58.encode(body + checksum)
    }

    private val chainKeyCache = object : LinkedHashMap<String, DeterministicKey>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DeterministicKey>?) = size > 32
    }
    private val addressCache = object : LinkedHashMap<String, String>(1024, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 8192
    }
}
