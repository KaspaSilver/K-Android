package com.kachat.app.services.quantumsafe

import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The sealed bytes of quantum-safe chats (iOS `QuantumSafeCipher`, QUANTUM_SAFE_CHATS.md sections 4.1, 6, 7 and 9).
 * Pure: no keys are looked up here, so the shared vectors check these bytes (`QuantumSafeVectorsTest`).
 *
 * Every blob starts with `0xFF 'K' 'Q'` and a type:
 * ```
 * 1 setup     FF4B5101 || kid u32le || ct (1120) || wrapNonce (12) || wrap (32+16) || nonce (12) || body || tag (16)
 * 2 message   FF4B5102 || convId (8) || nonce (12) || body || tag (16)
 * 3 self      FF4B5103 || nonce (12) || body || tag (16)
 * 4 box       FF4B5104 || kid u32le || ct (1120) || nonce (12) || body || tag (16)
 * ```
 */
object QuantumSafeCipher {
    val MAGIC = byteArrayOf(0xFF.toByte(), 0x4B, 0x51)
    const val CONV_ID_BYTES = 8

    const val SETUP = 1
    const val MESSAGE = 2
    const val SELF_SEALED = 3
    const val BOX = 4

    class CannotOpenException : IllegalStateException("Can't open this quantum-safe blob")

    /**
     * A chat's key, from one setup. A chat can have two (both sides started at once): each message names its own by
     * [convId]. [initiator] sent the setup to [responder] (both lowercase).
     */
    class ChatKey(val convId: ByteArray, val key: ByteArray, initiator: String, responder: String) {
        val initiator: String = initiator.lowercase()
        val responder: String = responder.lowercase()

        /** The key [sender]'s messages in this chat are sealed with. */
        fun directionKey(sender: String): ByteArray =
            QuantumSafeKeys.hkdf(key, convId, "kachat-pq-dir-v1".toByteArray(Charsets.UTF_8) + sender.lowercase().toByteArray(Charsets.UTF_8))

        fun peer(of: String): String = if (of.lowercase() == initiator) responder else initiator

        val convIdHex: String get() = hex(convId)

        override fun equals(other: Any?): Boolean = other is ChatKey && other.convId.contentEquals(convId) &&
            other.key.contentEquals(key) && other.initiator == initiator && other.responder == responder
        override fun hashCode(): Int = convId.contentHashCode()
    }

    /**
     * The type a blob claims, or null when it doesn't start with the magic. A plain (ECIES) message can start with it by
     * chance, 1 in 16.7 million: a reader that fails to open it as claimed tries the old way too.
     */
    fun kind(blob: ByteArray): Int? {
        if (blob.size < 4 || blob[0] != MAGIC[0] || blob[1] != MAGIC[1] || blob[2] != MAGIC[2]) return null
        return blob[3].toInt() and 0xFF
    }

    fun convId(ciphertext: ByteArray): ByteArray =
        sha256("kachat-pq-conv-id-v1".toByteArray(Charsets.UTF_8) + ciphertext).copyOf(CONV_ID_BYTES)

    /**
     * [ssX]: the X-Wing shared secret. [ssEc]: today's secp256k1 one (the x-coordinate of the chatting keys' ECDH, as
     * `KasiaCipher` makes it), so breaking only the new part gains nothing.
     */
    fun chatKey(ssX: ByteArray, ssEc: ByteArray, convId: ByteArray, initiator: String, responder: String): ChatKey {
        val a = initiator.lowercase()
        val b = responder.lowercase()
        val key = QuantumSafeKeys.hkdf(ssX + ssEc, convId,
            "kachat-pq-ck-v1".toByteArray(Charsets.UTF_8) + a.toByteArray(Charsets.UTF_8) + b.toByteArray(Charsets.UTF_8))
        return ChatKey(convId, key, a, b)
    }

    // Setup (type 1)

    class Setup(val kid: Long, val ciphertext: ByteArray, val wrapped: ByteArray, val sealed: ByteArray) {
        val convId: ByteArray by lazy { convId(ciphertext) }
    }

    private const val WRAPPED_BYTES = 12 + 32 + 16

    /** What each kind adds to the sealed text's size. */
    const val SETUP_OVERHEAD = 4 + 4 + 1120 + WRAPPED_BYTES + 12 + 16
    const val MESSAGE_OVERHEAD = 4 + CONV_ID_BYTES + 12 + 16
    const val SELF_SEALED_OVERHEAD = 4 + 12 + 16

    fun parseSetup(blob: ByteArray): Setup? {
        if (kind(blob) != SETUP || blob.size < 4 + 4 + 1120 + WRAPPED_BYTES + 12 + 16) return null
        var at = 4
        val kid = QuantumSafeKeys.readU32le(blob, at); at += 4
        val ct = blob.copyOfRange(at, at + 1120); at += 1120
        val wrapped = blob.copyOfRange(at, at + WRAPPED_BYTES); at += WRAPPED_BYTES
        return Setup(kid, ct, wrapped, blob.copyOfRange(at, blob.size))
    }

    /**
     * The setup blob. [ciphertext] and [ssX] come from encapsulating to the recipient's published key [kid];
     * [senderSelfKey] seals the chat key for the sender's own devices. Nonces are random unless given (test vectors).
     */
    fun makeSetup(
        plaintext: ByteArray, kid: Long, ciphertext: ByteArray, ssX: ByteArray, ssEc: ByteArray,
        sender: String, recipient: String, senderSelfKey: ByteArray,
        wrapNonce: ByteArray? = null, nonce: ByteArray? = null,
    ): Pair<ByteArray, ChatKey> {
        require(ciphertext.size == 1120 && ssX.size == 32 && ssEc.size == 32 && senderSelfKey.size == 32) { "malformed setup" }
        val id = convId(ciphertext)
        val chat = chatKey(ssX, ssEc, id, sender, recipient)
        val wrapped = seal(chat.key, senderSelfKey, wrapAad(id, recipient), wrapNonce)
        val body = seal(plaintext, chat.directionKey(sender), aad(SETUP, id), nonce)
        val blob = MAGIC + byteArrayOf(SETUP.toByte()) + QuantumSafeKeys.u32le(kid) + ciphertext + wrapped + body
        return blob to chat
    }

    /** The recipient opens a setup: [ssX] from decapsulating with the key its kid names, [ssEc] from its chatting key and the sender's. */
    fun openSetupAsRecipient(setup: Setup, ssX: ByteArray, ssEc: ByteArray, sender: String, recipient: String): Pair<ByteArray, ChatKey> {
        val chat = chatKey(ssX, ssEc, setup.convId, sender, recipient)
        return open(setup.sealed, chat.directionKey(sender), aad(SETUP, chat.convId)) to chat
    }

    /**
     * The sender's own devices (and a restored seed) open a setup they sent: the chat key from its wrap. X-Wing's
     * encapsulation is random, so the wrap is the only way back to it.
     */
    fun openSetupAsSender(setup: Setup, selfKey: ByteArray, sender: String, recipient: String): Pair<ByteArray, ChatKey> {
        val id = setup.convId
        val key = open(setup.wrapped, selfKey, wrapAad(id, recipient))
        if (key.size != 32) throw CannotOpenException()
        val chat = ChatKey(id, key, sender, recipient)
        return open(setup.sealed, chat.directionKey(sender), aad(SETUP, id)) to chat
    }

    /** A setup's message, with its chat key already known. */
    fun openSetupBody(setup: Setup, chatKey: ChatKey): ByteArray {
        if (!chatKey.convId.contentEquals(setup.convId)) throw CannotOpenException()
        return open(setup.sealed, chatKey.directionKey(chatKey.initiator), aad(SETUP, chatKey.convId))
    }

    // Message (type 2)

    fun sealMessage(plaintext: ByteArray, chatKey: ChatKey, sender: String, nonce: ByteArray? = null): ByteArray {
        val body = seal(plaintext, chatKey.directionKey(sender), aad(MESSAGE, chatKey.convId), nonce)
        return MAGIC + byteArrayOf(MESSAGE.toByte()) + chatKey.convId + body
    }

    /** The chat a type-2 blob names, to find its key. */
    fun messageConvId(blob: ByteArray): ByteArray? {
        if (kind(blob) != MESSAGE || blob.size < 4 + CONV_ID_BYTES + 12 + 16) return null
        return blob.copyOfRange(4, 4 + CONV_ID_BYTES)
    }

    fun openMessage(blob: ByteArray, chatKey: ChatKey, sender: String): ByteArray {
        val id = messageConvId(blob)
        if (id == null || !id.contentEquals(chatKey.convId)) throw CannotOpenException()
        return open(blob.copyOfRange(4 + CONV_ID_BYTES, blob.size), chatKey.directionKey(sender), aad(MESSAGE, id))
    }

    // Self-sealed (type 3)

    fun sealSelf(plaintext: ByteArray, selfKey: ByteArray, nonce: ByteArray? = null): ByteArray {
        val header = MAGIC + byteArrayOf(SELF_SEALED.toByte())
        return header + seal(plaintext, selfKey, header, nonce)
    }

    fun openSelf(blob: ByteArray, selfKey: ByteArray): ByteArray {
        if (kind(blob) != SELF_SEALED || blob.size < 4 + 12 + 16) throw CannotOpenException()
        return open(blob.copyOfRange(4, blob.size), selfKey, blob.copyOf(4))
    }

    // Box (type 4)

    class Box(val kid: Long, val ciphertext: ByteArray, val sealed: ByteArray, val header: ByteArray)

    fun parseBox(blob: ByteArray): Box? {
        if (kind(blob) != BOX || blob.size < 4 + 4 + 1120 + 12 + 16) return null
        return Box(QuantumSafeKeys.readU32le(blob, 4), blob.copyOfRange(8, 1128), blob.copyOfRange(1128, blob.size), blob.copyOf(1128))
    }

    /** A box's body key: from the X-Wing secret alone, bound to whom it's for. */
    fun boxKey(ssX: ByteArray, recipient: String): ByteArray =
        QuantumSafeKeys.hkdf(ssX, "kachat-pq-box-v1".toByteArray(Charsets.UTF_8), recipient.lowercase().toByteArray(Charsets.UTF_8))

    /** [ciphertext] and [ssX] from encapsulating to the recipient's published key [kid]. */
    fun sealBox(plaintext: ByteArray, kid: Long, ciphertext: ByteArray, ssX: ByteArray, recipient: String, nonce: ByteArray? = null): ByteArray {
        require(ciphertext.size == 1120 && ssX.size == 32) { "malformed box" }
        val header = MAGIC + byteArrayOf(BOX.toByte()) + QuantumSafeKeys.u32le(kid) + ciphertext
        return header + seal(plaintext, boxKey(ssX, recipient), header, nonce)
    }

    fun openBox(box: Box, ssX: ByteArray, recipient: String): ByteArray = open(box.sealed, boxKey(ssX, recipient), box.header)

    // ChaCha20-Poly1305

    private fun aad(kind: Int, convId: ByteArray): ByteArray = MAGIC + byteArrayOf(kind.toByte()) + convId

    private fun wrapAad(convId: ByteArray, peer: String): ByteArray =
        "kachat-pq-wrap-v1".toByteArray(Charsets.UTF_8) + convId + peer.lowercase().toByteArray(Charsets.UTF_8)

    /** nonce (12) || ciphertext || tag (16) */
    private fun seal(plaintext: ByteArray, key: ByteArray, aad: ByteArray, nonce: ByteArray?): ByteArray {
        val n = nonce ?: ByteArray(12).also { SecureRandom().nextBytes(it) }
        require(n.size == 12 && key.size == 32) { "nonce or key size" }
        val cipher = ChaCha20Poly1305()
        cipher.init(true, AEADParameters(KeyParameter(key), 128, n, aad))
        val out = ByteArray(cipher.getOutputSize(plaintext.size))
        var len = cipher.processBytes(plaintext, 0, plaintext.size, out, 0)
        len += cipher.doFinal(out, len)
        return n + out.copyOf(len)
    }

    private fun open(combined: ByteArray, key: ByteArray, aad: ByteArray): ByteArray {
        if (combined.size < 12 + 16 || key.size != 32) throw CannotOpenException()
        return try {
            val cipher = ChaCha20Poly1305()
            cipher.init(false, AEADParameters(KeyParameter(key), 128, combined.copyOf(12), aad))
            val body = combined.copyOfRange(12, combined.size)
            val out = ByteArray(cipher.getOutputSize(body.size))
            var len = cipher.processBytes(body, 0, body.size, out, 0)
            len += cipher.doFinal(out, len)
            out.copyOf(len)
        } catch (e: Exception) {
            throw CannotOpenException()
        }
    }

    internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
}
