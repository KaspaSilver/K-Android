package com.kachat.app.services.quantumsafe

import com.kachat.app.util.ContextualMediaFrame
import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress

/**
 * Opens quantum-safe sealed bytes (iOS `QuantumSafeReader`, QUANTUM_SAFE_CHATS.md section 7.1) wherever a private
 * message, payment memo or note is opened: anything that isn't one of its types goes on to today's ECIES.
 */
object QuantumSafeReader {
    class Context(
        /** This account's chatting address, lowercase. */
        val account: String,
        val keys: QuantumSafeKeys,
        /** The chatting private key: today's half of a setup's chat key. */
        val privateKey: ByteArray,
        /** The other side of the chat, when the caller knows it: a setup can't be opened without it, unless already learned. */
        val counterpart: String?,
    )

    sealed class Outcome {
        /** Not one of the quantum-safe types (or not openable as one): try today's way. */
        object NotQuantumSafe : Outcome()
        class Opened(val plaintext: ByteArray) : Outcome()
        /** A message whose chat key this phone hasn't learned yet: its setup hasn't been read here. */
        object Waiting : Outcome()
    }

    fun open(sealed: ByteArray, context: Context?): Outcome {
        val kind = QuantumSafeCipher.kind(sealed) ?: return Outcome.NotQuantumSafe
        // a protected message with no keys at hand (wallet-only, signed out): a plain message that happens to start
        // with the magic still gets its try
        context ?: return Outcome.NotQuantumSafe
        // notes to yourself and boxes are never a message from somebody else (iOS 02665da9, audit 2027-01-01)
        if ((kind == QuantumSafeCipher.SELF_SEALED || kind == QuantumSafeCipher.BOX) &&
            !context.counterpart.isNullOrEmpty() && !context.counterpart.equals(context.account, ignoreCase = true)
        ) return Outcome.NotQuantumSafe
        return when (kind) {
            QuantumSafeCipher.MESSAGE -> openMessage(sealed, context)
            QuantumSafeCipher.SETUP -> openSetup(sealed, context)
            QuantumSafeCipher.SELF_SEALED ->
                runCatching { QuantumSafeCipher.openSelf(sealed, context.keys.selfKey) }.getOrNull()
                    ?.let { Outcome.Opened(it) } ?: Outcome.NotQuantumSafe
            QuantumSafeCipher.BOX -> openBox(sealed, context)
            else -> Outcome.NotQuantumSafe
        }
    }

    private fun openBox(sealed: ByteArray, context: Context): Outcome {
        val box = QuantumSafeCipher.parseBox(sealed) ?: return Outcome.NotQuantumSafe
        return runCatching {
            val ssX = QuantumSafeKEM.decapsulate(box.ciphertext, context.keys.kemSeed(box.kid))
            Outcome.Opened(QuantumSafeCipher.openBox(box, ssX, context.account))
        }.getOrDefault(Outcome.NotQuantumSafe)
    }

    private fun openMessage(sealed: ByteArray, context: Context): Outcome {
        val convId = QuantumSafeCipher.messageConvId(sealed) ?: return Outcome.NotQuantumSafe
        val chatKey = QuantumSafeChatKeyStore.key(convId)
        if (chatKey == null) {
            QuantumSafeChatKeyStore.noteWaiting(convId)
            return Outcome.Waiting
        }
        if (!isFrom(context.counterpart, chatKey, context.account)) return Outcome.NotQuantumSafe
        // from the other side, or one of this account's own sends read back
        for (sender in listOf(chatKey.peer(context.account), context.account)) {
            runCatching { QuantumSafeCipher.openMessage(sealed, chatKey, sender) }.getOrNull()?.let { return Outcome.Opened(it) }
        }
        return Outcome.NotQuantumSafe
    }

    /** The chat key is this chat's: sealed bytes copied off the chain and sent again by somebody else opened as theirs (iOS
     *  38e3570e, audit 2026-12-28 M8). With no other side known, the key alone says whose it is. */
    private fun isFrom(counterpart: String?, chatKey: QuantumSafeCipher.ChatKey, account: String): Boolean =
        counterpart.isNullOrEmpty() || chatKey.peer(account).equals(counterpart, ignoreCase = true)

    private fun openSetup(sealed: ByteArray, context: Context): Outcome {
        val setup = QuantumSafeCipher.parseSetup(sealed) ?: return Outcome.NotQuantumSafe
        val account = context.account
        // already learned (an earlier read, another device's copy): no X-Wing needed
        QuantumSafeChatKeyStore.key(setup.convId)?.takeIf { isFrom(context.counterpart, it, account) }?.let { known ->
            runCatching { QuantumSafeCipher.openSetupBody(setup, known) }.getOrNull()?.let { return Outcome.Opened(it) }
        }
        val counterpart = context.counterpart?.lowercase()?.takeIf { it != account } ?: return Outcome.NotQuantumSafe
        // sent to this account: X-Wing with its key kid, and today's ECDH with the sender's chatting key
        runCatching {
            val peerKey = KaspaAddress.decode(counterpart).second
            val ssX = QuantumSafeKEM.decapsulate(setup.ciphertext, context.keys.kemSeed(setup.kid))
            val ssEc = KasiaCipher.ecdhSharedX(context.privateKey, compressed(peerKey))
            QuantumSafeCipher.openSetupAsRecipient(setup, ssX, ssEc, counterpart, account)
        }.getOrNull()?.let { (plain, chatKey) ->
            QuantumSafeChatKeyStore.add(chatKey)
            return Outcome.Opened(plain)
        }
        // sent by this account, from another of its devices or before a restore: the chat key from its own copy
        runCatching { QuantumSafeCipher.openSetupAsSender(setup, context.keys.selfKey, account, counterpart) }.getOrNull()
            ?.let { (plain, chatKey) ->
                QuantumSafeChatKeyStore.add(chatKey)
                return Outcome.Opened(plain)
            }
        return Outcome.NotQuantumSafe
    }

    /** What an opened message reads as, the way KasiaCipher turns it into text: a binary media frame as its media JSON. */
    fun sealedText(plain: ByteArray): String? =
        ContextualMediaFrame.envelopeText(plain) ?: KasiaCipher.strictUtf8(plain)

    /** A Kaspa address's x-only key as the compressed key ECDH takes (either parity gives the same x-coordinate). */
    internal fun compressed(key: ByteArray): ByteArray = if (key.size == 32) byteArrayOf(0x02) + key else key

    /**
     * A message's sealed bytes: a quantum-safe type first, then today's ECIES (iOS `ChatService.openSealed`). Null when
     * it can't be read (or waits for its chat key).
     */
    fun openSealed(bytes: ByteArray, privateKey: ByteArray, context: Context?): String? {
        when (val outcome = open(bytes, context)) {
            is Outcome.Opened -> return sealedText(outcome.plaintext)
            Outcome.Waiting -> return null
            Outcome.NotQuantumSafe -> Unit
        }
        val encrypted = KasiaCipher.EncryptedMessage.fromBytes(bytes) ?: return null
        return runCatching { KasiaCipher.decrypt(encrypted, privateKey) }.getOrNull()
    }

    /** One of this account's own sends, read back: a quantum-safe type first, then today's way (iOS `openSealedSent`). */
    fun openSealedSent(bytes: ByteArray, privateKey: ByteArray, recipientXOnlyPubKey: ByteArray, context: Context?): String? {
        when (val outcome = open(bytes, context)) {
            is Outcome.Opened -> return sealedText(outcome.plaintext)
            Outcome.Waiting -> return null
            Outcome.NotQuantumSafe -> Unit
        }
        val encrypted = KasiaCipher.EncryptedMessage.fromBytes(bytes) ?: return null
        return runCatching { KasiaCipher.decryptSent(encrypted, privateKey, recipientXOnlyPubKey) }.getOrNull()
    }
}
