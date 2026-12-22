package com.kachat.app.services.quantumsafe

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * Others' pinned quantum-safe key records on disk (iOS `QuantumSafeKeyDirectory`'s pin files, audit 2026-12-21 M10). Before
 * then every pin was in one setting shared by every account, never capped or removed. Now a file a person, in a folder per
 * account: files/QuantumSafe/KeyPins/<account's hash>/<address's hash>.pin, at most [MAX_PINS] kept (the least recently used
 * go), removed with the account. A pin that goes is found again on chain, the same first record.
 */
object QuantumSafeKeyPins {
    const val MAX_PINS = 1_000
    /** The setting every pin was in before 2026-12-21. */
    const val OLD_PINS_KEY = "kachat_pq_key_pins_v1"
    const val OLD_PINS_PREFS = "kachat_quantum_safe"

    fun hashName(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.lowercase().toByteArray(Charsets.UTF_8))
            .take(8).joinToString("") { "%02x".format(it) }

    fun folder(context: Context, account: String): File =
        File(context.filesDir, "QuantumSafe/KeyPins/${hashName(account)}")

    fun file(folder: File, address: String): File = File(folder, hashName(address) + ".pin")

    fun write(data: ByteArray, address: String, folder: File) {
        runCatching {
            folder.mkdirs()
            val target = file(folder, address)
            val temp = File(folder, target.name + ".tmp")
            temp.writeBytes(data)
            if (!temp.renameTo(target)) { target.delete(); temp.renameTo(target) }
        }
    }

    /** Marks a pin used, so the least recently used go first. */
    fun touch(folder: File, address: String) {
        runCatching { file(folder, address).setLastModified(System.currentTimeMillis()) }
    }

    /** Past [max], the least recently used go. */
    fun prune(folder: File, max: Int = MAX_PINS) {
        val files = folder.listFiles { f -> f.name.endsWith(".pin") } ?: return
        if (files.size <= max) return
        files.sortedBy { it.lastModified() }.take(files.size - max).forEach { runCatching { it.delete() } }
    }

    /** Delete Account: the account's pins, everyone it looked up. */
    fun removeAll(context: Context, account: String) {
        runCatching { folder(context, account).deleteRecursively() }
    }

    /** The last account deleted: the old shared setting, if no account read it in. */
    fun removeShared(context: Context) {
        context.getSharedPreferences(OLD_PINS_PREFS, Context.MODE_PRIVATE).edit().remove(OLD_PINS_KEY).apply()
    }
}
