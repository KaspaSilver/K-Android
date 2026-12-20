package com.kachat.app.services.quantumsafe

import android.content.Context
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletOnly

/**
 * Where the quantum-safe stores keep what they save (the app context), set at launch. Without it (unit tests) they keep
 * everything in memory.
 */
object QuantumSafeStorage {
    @Volatile var context: Context? = null
        private set

    fun init(context: Context) {
        this.context = context.applicationContext
    }
}

/** The switch for sending quantum-safe chats (iOS `QuantumSafe.sends`): publishing the key record and sealing the new way. Reading is always on. */
object QuantumSafe {
    /** On, mainnet and testnet, as iPhone (owner, 2026-12-19: "start this on mainnet"). */
    @Volatile var sends: Boolean = true
}

/**
 * The signed-in account's quantum-safe keys, from its words (iOS `QuantumSafeAccount`). Worked out once per account and
 * kept in memory only, as [com.kachat.app.services.covenants.CovenantKeys] is. Null for a wallet-only account, signed
 * out, or with no words. The seed takes a moment (PBKDF2): never on the main thread.
 */
object QuantumSafeAccount {
    @Volatile private var cached: QuantumSafeKeys? = null
    private var generation = 0
    private val selfKeyLock = Any()
    private var sealingSelfKey: Pair<String, ByteArray>? = null

    fun keys(walletManager: WalletManager): QuantumSafeKeys? {
        if (WalletOnly.isOn || walletManager.isLoggedOut) return null
        val account = walletManager.getActiveAccount() ?: return null
        val address = account.address
        QuantumSafeChatKeyStore.setAccount(address)
        cached?.let { if (it.account == address.lowercase()) return it }
        if (account.mnemonic.isBlank()) return null
        val began = synchronized(this) { generation }
        val seed = runCatching {
            WalletManager.seedFor(account.mnemonic.split(" "), account.passphrase ?: "", WalletManager.passphraseFormOf(account))
        }.getOrNull() ?: return null
        val keys = try {
            QuantumSafeKeys(seed, address)
        } finally {
            seed.fill(0)
        }
        synchronized(this) {
            // signed out, or switched, while it was worked out: not kept
            if (generation != began) return null
            cached = keys
        }
        synchronized(selfKeyLock) { sealingSelfKey = keys.account to keys.selfKey }
        return keys
    }

    /** Keys already worked out for [account] this run, with nothing derived (any thread). */
    fun cachedKeys(account: String): QuantumSafeKeys? = cached?.takeIf { it.account == account.lowercase() }

    /** Log Out, a switch, Delete Account. */
    fun reset() {
        synchronized(this) {
            cached = null
            generation++
        }
        synchronized(selfKeyLock) { sealingSelfKey = null }
        QuantumSafeChatKeyStore.setAccount(null)
    }

    /**
     * The self key of [account], once [keys] worked it out this run, from any thread: what seals a note to itself
     * (type 3) inside the payload builders.
     */
    fun selfKey(account: String): ByteArray? = synchronized(selfKeyLock) {
        sealingSelfKey?.takeIf { it.first == account.lowercase() }?.second
    }

    /** What the reader needs: this account's keys and the other side of the chat. Null with no words here. */
    fun readerContext(walletManager: WalletManager, privateKey: ByteArray, counterpart: String?): QuantumSafeReader.Context? {
        val keys = runCatching { keys(walletManager) }.getOrNull() ?: return null
        return QuantumSafeReader.Context(keys.account, keys, privateKey, counterpart)
    }

    /** For tests: keys as if worked out from words. */
    internal fun setForTest(keys: QuantumSafeKeys?) {
        synchronized(this) { cached = keys; generation++ }
        synchronized(selfKeyLock) { sealingSelfKey = keys?.let { it.account to it.selfKey } }
        QuantumSafeChatKeyStore.setAccount(keys?.account)
    }
}
