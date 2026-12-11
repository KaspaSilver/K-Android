package com.kachat.app.util

import org.bouncycastle.crypto.digests.Blake2bDigest
import java.security.MessageDigest

/**
 * Signs an arbitrary short message (not a transaction) with the wallet's key — used only to
 * prove wallet ownership to an off-chain API (KNS's image-upload auth), never for anything
 * that moves funds. Verified against the iOS reference's `WalletManager.signArbitraryMessage`.
 *
 * There is no raw mode: signing the bytes as given could sign anything with the key, a transaction's
 * sighash included, and nothing used it (iOS 1c54aa68, audit 2026-12-10-3 L17). [SigningMode.SHA256_DIGEST]
 * is the push service's auth (iOS `PushNotificationManager` signs the preimage's SHA-256 the same way).
 */
object KaspaMessageSigner {
    enum class SigningMode { KASPA_PERSONAL_MESSAGE, SHA256_DIGEST }

    private val PERSONAL_MESSAGE_KEY = "PersonalMessageSigningHash".toByteArray(Charsets.US_ASCII)

    /** Returns a lowercase hex-encoded 64-byte Schnorr signature. */
    fun sign(message: String, privateKey: ByteArray, mode: SigningMode): String {
        val messageBytes = message.toByteArray(Charsets.UTF_8)
        val toSign = when (mode) {
            SigningMode.KASPA_PERSONAL_MESSAGE -> keyedBlake2b(messageBytes)
            SigningMode.SHA256_DIGEST -> MessageDigest.getInstance("SHA-256").digest(messageBytes)
        }
        return Schnorr.sign(toSign, privateKey).joinToString("") { "%02x".format(it) }
    }

    /** rusty-kaspa's `calc_personal_message_hash`: blake2b-256 keyed "PersonalMessageSigningHash",
     *  what KasWare and the K extension sign for `signMessage` (iOS 48f5c357 `KaChatSiteWallet.sign`). */
    fun personalMessageHash(data: ByteArray): ByteArray = keyedBlake2b(data)

    private fun keyedBlake2b(data: ByteArray): ByteArray {
        val digest = Blake2bDigest(PERSONAL_MESSAGE_KEY, 32, null, null)
        digest.update(data, 0, data.size)
        val out = ByteArray(32)
        digest.doFinal(out, 0)
        return out
    }
}
