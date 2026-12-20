package com.kachat.app.services.quantumsafe

import com.kachat.app.util.KasiaCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Base64

/**
 * Which of the account's private-chat transactions were sealed the quantum-safe way, by txid (iOS `QuantumSafeLedger`):
 * what the chat shows (where protection starts, a held message's Quantum-Safe row). Filled as messages are opened and
 * sent, from the sealed bytes themselves, so a restored phone fills it again as it reads the chain. Nothing secret: a
 * file per account in files/QuantumSafe. Thread-safe.
 */
object QuantumSafeLedger {
    /** The newest this many are kept. */
    private const val LIMIT = 50_000

    private val lock = Any()
    private var account: String? = null
    private val order = ArrayList<String>()
    private val ids = HashSet<String>()
    private var loaded = false
    /** The file was there and couldn't be read: never written over this run. */
    private var unreadable = false
    private var saveScheduled = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Moves each time a transaction is newly marked: an open chat works out where its protection starts again. */
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    fun contains(txId: String): Boolean {
        if (txId.isEmpty()) return false
        return synchronized(lock) { syncAccount(); ids.contains(txId) }
    }

    /** [txId] carried quantum-safe sealed bytes. */
    fun note(txId: String) {
        if (txId.isEmpty() || txId.startsWith("pending_")) return
        val added = synchronized(lock) {
            syncAccount()
            if (account == null || !ids.add(txId)) return@synchronized false
            order.add(txId)
            if (order.size > LIMIT) {
                val drop = order.size - LIMIT
                order.subList(0, drop).forEach { ids.remove(it) }
                order.subList(0, drop).clear()
            }
            true
        }
        if (!added) return
        scheduleSave()
        _changes.value = _changes.value + 1
    }

    /** [txId] when its payload (any of the forms a private message, payment or note reaches K in) is quantum-safe. */
    fun noteIfSealed(txId: String?, payloadHex: String?) {
        if (txId == null || payloadHex == null || !isSealedHex(payloadHex)) return
        note(txId)
    }

    /** Delete Account. */
    fun removeAll(address: String) {
        val a = address.lowercase()
        synchronized(lock) {
            if (account == a) { order.clear(); ids.clear(); loaded = true; unreadable = false }
        }
        fileFor(a)?.delete()
    }

    // Telling sealed bytes apart

    private val PAY_PREFIXES = listOf("kchat:1:pay:", "ciph_msg:1:pay:", "ciph_msg:pay:")

    /**
     * Whether a payload, as hex, holds quantum-safe sealed bytes: the sealed bytes themselves (a payment record), the
     * indexer's hex(base64(sealed)), or a raw transaction payload (`kchat:1:comm:<alias>:<base64>`, a first-contact
     * `dm`, a payment's `kchat:1:pay:`).
     */
    fun isSealedHex(payloadHex: String): Boolean = KasiaCipher.hexBytes(payloadHex)?.let { isSealed(it) } ?: false

    fun isSealed(bytes: ByteArray): Boolean {
        if (QuantumSafeCipher.kind(bytes) != null) return true
        // a payment's record follows its prefix as raw bytes, so the payload isn't text
        for (prefix in PAY_PREFIXES) {
            val p = prefix.toByteArray(Charsets.UTF_8)
            if (bytes.size > p.size && bytes.copyOf(p.size).contentEquals(p) &&
                QuantumSafeCipher.kind(bytes.copyOfRange(p.size, bytes.size)) != null) return true
        }
        if (bytes.size >= 200_000) return false
        val text = KasiaCipher.strictUtf8(bytes) ?: return false
        base64(text)?.let { if (QuantumSafeCipher.kind(it) != null) return true }
        val field = text.substringAfterLast(':')
        base64(field)?.let { if (QuantumSafeCipher.kind(it) != null) return true }
        KasiaCipher.hexBytes(field)?.let { if (QuantumSafeCipher.kind(it) != null) return true }
        // an older record written as hex after the prefix
        for (prefix in PAY_PREFIXES) {
            if (text.startsWith(prefix)) {
                KasiaCipher.hexBytes(text.removePrefix(prefix))?.let { if (QuantumSafeCipher.kind(it) != null) return true }
            }
        }
        return false
    }

    /** Strict base64, as Foundation's `Data(base64Encoded:)` (padding required, no whitespace). */
    private fun base64(text: String): ByteArray? {
        if (text.isEmpty() || text.length % 4 != 0) return null
        return runCatching { Base64.getDecoder().decode(text) }.getOrNull()
    }

    // Saving

    /** Follows the chat keys' account ([QuantumSafeChatKeyStore.setAccount]). Under the lock. */
    private fun syncAccount() {
        val current = QuantumSafeChatKeyStore.currentAccount
        if (current != account) {
            account = current
            order.clear(); ids.clear(); loaded = false; unreadable = false
        }
        if (loaded) return
        val a = account ?: return
        loaded = true
        val file = fileFor(a) ?: return
        if (!file.exists()) return
        val text = runCatching { file.readText() }.getOrNull()
        if (text == null) { unreadable = true; return }
        for (line in text.split('\n')) if (line.length == 64 && ids.add(line)) order.add(line)
    }

    private fun scheduleSave() {
        synchronized(lock) {
            if (saveScheduled) return
            saveScheduled = true
        }
        scope.launch {
            delay(1000)
            val (snapshot, wallet) = synchronized(lock) {
                saveScheduled = false
                order.toList() to (if (unreadable) null else account)
            }
            val file = wallet?.let { fileFor(it) } ?: return@launch
            runCatching {
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, file.name + ".tmp")
                tmp.writeText(snapshot.joinToString("\n"))
                tmp.renameTo(file)
            }
        }
    }

    private fun fileFor(account: String): File? {
        val context = QuantumSafeStorage.context ?: return null
        val name = QuantumSafeCipher.hex(QuantumSafeCipher.sha256(account.lowercase().toByteArray(Charsets.UTF_8)).copyOf(8))
        return File(File(context.filesDir, "QuantumSafe"), "$name.txids")
    }
}
