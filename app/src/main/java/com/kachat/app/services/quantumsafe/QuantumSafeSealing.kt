package com.kachat.app.services.quantumsafe

import com.kachat.app.util.KasiaCipher
import com.kachat.app.util.KaspaAddress
import java.util.Base64

/**
 * A setup the next text may carry (iOS `QuantumSafeSetupOffer`, QUANTUM_SAFE_CHATS.md section 6): made for a text send
 * when the chat has no key yet and the recipient has a published one. Every build makes a fresh setup (X-Wing's
 * encapsulation is random); after the send went out, [chatKey] finds the one in the transaction that was sent, and only
 * that one is kept.
 */
class QuantumSafeSetupOffer(account: String, peer: String, val record: QuantumSafeKeyRecord, val selfKey: ByteArray) {
    val account: String = account.lowercase()
    val peer: String = peer.lowercase()
    private val made = HashMap<String, QuantumSafeCipher.ChatKey>()

    @Synchronized
    internal fun note(chatKey: QuantumSafeCipher.ChatKey) {
        made[chatKey.convIdHex] = chatKey
    }

    /** The chat key of the setup in a sent transaction's payload (`kchat:1:comm:…:<base64>` or a first-contact `dm`). */
    fun chatKey(sentIn: ByteArray): QuantumSafeCipher.ChatKey? {
        val text = KasiaCipher.strictUtf8(sentIn) ?: return null
        val blob = runCatching { Base64.getDecoder().decode(text.substringAfterLast(':')) }.getOrNull() ?: return null
        val setup = QuantumSafeCipher.parseSetup(blob) ?: return null
        return synchronized(this) { made[setup.convIdHex] }
    }

    private val QuantumSafeCipher.Setup.convIdHex: String get() = QuantumSafeCipher.hex(convId)
}

/**
 * Seals what goes to one person the quantum-safe way when it can (iOS `QuantumSafeSealing`): with the chat's key, or as
 * a setup when one is offered. A message to your own chat is self-sealed (type 3). Null: seal it today's way (sending
 * off, no key with them, no self key yet).
 */
object QuantumSafeSealing {
    /** The saved chat keys couldn't be read just now: nothing to one person goes today's way by mistake. */
    class RecordsUnreadableException : IllegalStateException("K couldn't read this phone's records. Unlock your phone and try again.")

    /** [sender]: the address it goes out from. Another account signed in meanwhile never seals it: the other person couldn't
     *  open it (iOS 02665da9, audit 2027-01-01). */
    fun seal(
        plaintext: ByteArray, recipientXOnlyPubKey: ByteArray, senderPrivateKey: ByteArray?,
        offer: QuantumSafeSetupOffer? = null, sender: String? = null,
    ): ByteArray? {
        if (!QuantumSafe.sends) return null
        val account = QuantumSafeChatKeyStore.currentAccount ?: return null
        if (sender != null && sender.lowercase() != account) throw com.kachat.app.services.SendAccountChangedException()
        val recipient = address(recipientXOnlyPubKey, account) ?: return null
        // a message to your own chat (Your Address): sealed with the key from your words, as every note to yourself is
        // (section 4.1; iOS audit 2026-12-19). Without the key this run, today's way
        if (recipient == account) {
            val selfKey = QuantumSafeAccount.selfKey(account) ?: return null
            return QuantumSafeCipher.sealSelf(plaintext, selfKey)
        }
        if (QuantumSafeChatKeyStore.cannotReadNow) throw RecordsUnreadableException()
        // once a chat has a key, never back to today's way (section 7). With two (both sides started one), the one they
        // started: they're sure to have it. Of theirs, the newest: a fresh setup from them means they lost the one before
        val known = QuantumSafeChatKeyStore.keys(recipient)
        val chatKey = known.lastOrNull { it.initiator == recipient } ?: known.firstOrNull()
        if (chatKey != null) return QuantumSafeCipher.sealMessage(plaintext, chatKey, account)
        if (offer == null || offer.account != account || offer.peer != recipient) return null
        val (ciphertext, ssX) = QuantumSafeKEM.encapsulate(offer.record.kemPublicKey)
        // a price, not a send: only the size matters
        val ssEc = senderPrivateKey?.let { KasiaCipher.ecdhSharedX(it, QuantumSafeReader.compressed(recipientXOnlyPubKey)) } ?: ByteArray(32)
        val (blob, made) = QuantumSafeCipher.makeSetup(plaintext, offer.record.kid, ciphertext, ssX, ssEc, account, recipient, offer.selfKey)
        if (senderPrivateKey != null) offer.note(made)
        return blob
    }

    /** The chatting address of a 32-byte (x-only) or compressed key, on the account's network. */
    private fun address(publicKey: ByteArray, account: String): String? {
        val xOnly = if (publicKey.size == 33) publicKey.copyOfRange(1, 33) else publicKey
        if (xOnly.size != 32) return null
        val hrp = account.substringBefore(':', "").takeIf { it.isNotEmpty() } ?: return null
        return runCatching { KaspaAddress.encode(hrp, 0, xOnly).lowercase() }.getOrNull()
    }
}
