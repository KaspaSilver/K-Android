package com.kachat.app.services

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The cross-platform "Encrypted Backup Envelope" codec (see MESSAGING.md in the iOS repo) —
 * the ONE place every backup transport encrypts and decrypts the chat archive. The local
 * file-picker export carries this envelope as the file's entire content:
 *
 * ```json
 * {
 *   "kachatEncryptedBackup": 2,
 *   "cipher": "aes-256-gcm",
 *   "nonce": "<base64, 12 random bytes, fresh per write>",
 *   "ciphertext": "<base64, AES-256-GCM ciphertext with the 16-byte tag appended>",
 *   "walletHint": "<first 8 bytes of SHA-256(walletAddress), hex>"
 * }
 * ```
 *
 * **Version 2** (owner, 2027-01-01, iOS 02665da9) is what K writes: its key comes from the account's words
 * ([com.kachat.app.services.quantumsafe.QuantumSafeKeys.archiveKey]), so a quantum computer can't work it out from the address.
 * Version 1's is `SHA-256(identity_private_key_bytes || UTF8("kachat-backup-v1"))`, which one could: only read, for files made
 * before. Never write version 1 again. The plaintext is the unchanged
 * [com.kachat.app.models.ChatHistoryArchive] JSON. Writers ALWAYS encrypt, and readers detect
 * the envelope via [isEnvelope] and refuse anything else: a plaintext archive is checked against
 * neither the chain nor a key, so anyone could have written one (iOS d23e6f7a).
 * [envelopeWalletHint] lets a reader skip a foreign wallet's file without decrypting anything.
 */
object BackupCrypto {

    /** The exact user-facing error for a ciphertext this account's key cannot open. */
    const val DECRYPT_FAILED_MESSAGE =
        "Could not decrypt the backup. It may belong to a different account."

    private const val MARKER = "kachatEncryptedBackup"
    private const val CIPHER_NAME = "aes-256-gcm"
    private const val KEY_CONTEXT = "kachat-backup-v1"
    private const val NONCE_LENGTH = 12
    private const val TAG_LENGTH_BITS = 128

    /**
     * Version 1's, for reading only: `key = SHA-256(identity private key raw 32 bytes || UTF8("kachat-backup-v1"))` — the
     * private key is the chatting/identity address key ([WalletManager.getPrivateKeyBytes], the
     * same accessor every ECIES/signing consumer funnels through).
     */
    fun deriveKey(identityPrivateKeyBytes: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(identityPrivateKeyBytes)
        digest.update(KEY_CONTEXT.toByteArray(Charsets.UTF_8))
        return digest.digest()
    }

    /** First 8 bytes of SHA-256(walletAddress) as lowercase hex — byte-identical to iOS's
     *  `KeychainService.walletHashSuffix`. */
    fun walletHint(walletAddress: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(walletAddress.toByteArray(Charsets.UTF_8))
            .take(8)
            .joinToString("") { "%02x".format(it) }

    /** The envelope version this client writes. */
    const val ENVELOPE_VERSION = 2

    /** The one it also reads, with its own key only. */
    const val LEGACY_VERSION = 1

    /**
     * True when [content] is an envelope this app reads (`kachatEncryptedBackup` 1 or 2). The cheap `contains`
     * pre-filter keeps the common legacy-plaintext path free of a second full JSON parse (a
     * legacy archive can be megabytes).
     */
    fun isEnvelope(content: String): Boolean = envelopeVersion(content).let { it == ENVELOPE_VERSION || it == LEGACY_VERSION }

    /**
     * The `kachatEncryptedBackup` version of a JSON object that carries the envelope marker, or
     * null when [content] isn't one (or isn't JSON). Lets the sync tell a NEWER envelope - never
     * written over (NEXTCLOUD_SYNC.md §7) - from a damaged file. Parsed with Gson (as the archive
     * itself is) so the envelope checks run in plain JVM unit tests too.
     */
    fun envelopeVersion(content: String): Int? {
        if (!content.contains("\"$MARKER\"")) return null
        val envelope = runCatching { JsonParser.parseString(content) }.getOrNull() as? JsonObject ?: return null
        val marker = envelope.get(MARKER) as? JsonPrimitive ?: return null
        return runCatching { marker.asInt }.getOrNull()
    }

    /** The envelope's `walletHint`, or null when absent or unreadable — lets a reader skip a
     *  foreign wallet's file without paying for a decrypt. */
    fun envelopeWalletHint(content: String): String? = runCatching {
        val envelope = JsonParser.parseString(content) as? JsonObject
        (envelope?.get("walletHint") as? JsonPrimitive)?.asString?.trim()?.takeIf { it.isNotEmpty() }
    }.getOrNull()

    /** Encrypts the archive JSON into a fresh version 2 envelope (new random nonce every call). */
    fun encrypt(plaintextJson: String, key: ByteArray, walletAddress: String): String {
        val nonce = ByteArray(NONCE_LENGTH).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, nonce))
        // Java's GCM output is ciphertext || 16-byte tag — exactly the envelope's wire form.
        val ciphertext = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))
        return JsonObject().apply {
            addProperty(MARKER, ENVELOPE_VERSION)
            addProperty("cipher", CIPHER_NAME)
            addProperty("nonce", Base64.getEncoder().encodeToString(nonce))
            addProperty("ciphertext", Base64.getEncoder().encodeToString(ciphertext))
            addProperty("walletHint", walletHint(walletAddress))
        }.toString()
    }

    /**
     * Decrypts an envelope back to the archive JSON, with [key] for its own version. ANY failure — wrong key (different seed),
     * corrupt ciphertext, malformed envelope — throws `IllegalStateException(DECRYPT_FAILED_MESSAGE)`;
     * callers on an upload path must let that propagate BEFORE anything uploads, so a file that
     * cannot be read is never overwritten.
     */
    fun decrypt(envelopeJson: String, key: ByteArray): String {
        try {
            val envelope = JsonParser.parseString(envelopeJson) as JsonObject
            check(envelope.get(MARKER).asInt.let { it == ENVELOPE_VERSION || it == LEGACY_VERSION })
            check(envelope.get("cipher").asString.equals(CIPHER_NAME, ignoreCase = true))
            val nonce = Base64.getMimeDecoder().decode(envelope.get("nonce").asString)
            val ciphertext = Base64.getMimeDecoder().decode(envelope.get("ciphertext").asString)
            check(nonce.size == NONCE_LENGTH)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, nonce))
            return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            throw IllegalStateException(DECRYPT_FAILED_MESSAGE)
        }
    }
}
