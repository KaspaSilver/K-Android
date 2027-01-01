package com.kachat.app.services.covenants

import android.content.SharedPreferences
import com.kachat.app.R
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.util.KaspaAddress
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.HDKeyDerivation
import org.bitcoinj.crypto.MnemonicCode
import org.json.JSONObject
import java.security.SecureRandom

/**
 * The vault's Recovery Phrase (owner, 2026-12-14; iOS 0c5a227d VaultRecovery.swift): a second 12-word phrase, never the
 * account's words, whose key is the only one that can cancel a vault withdrawal or sweep a vault, and only to the Safe Address,
 * that key's own address. K shows the phrase once to be written down and keeps only its public key: a leaked account phrase or
 * a stolen phone can start a withdrawal but never finish one before the Recovery Phrase cancels it.
 *
 * Two keys come from it (owner, 2026-12-14: quantum resistant all through):
 * - the **recovery key**, m/44'/111111'/0'/0/0, which signs cancels and sweeps;
 * - the **Safe Address**'s key, m/22'/111111'/0'/0/0: the Safe Address is a script address (contracts/vault_safe.sil) that this
 *   key moves anywhere and the account's escape key moves only to the Trusted Address.
 * Every rule of a vault has its own of each, made from these two ([WaitingPeriod.Place]).
 *
 * The **Trusted Address** (owner, 2026-12-15) is picked when the vault is made and is in every one of its contracts. A phrase
 * and its Trusted Address are a **setup**, numbered (`generation`). One is in use at a time; a reset begins the next.
 * Everything is restored from the UTXO set with the account's words alone ([VaultData], [VaultMarker]).
 */
object VaultRecovery {
    const val WORD_COUNT = 12

    /** At most this many vaults in one setup (one marker coin slot each, [VaultMarker]). */
    const val MAX_VAULTS = 32

    /** The two public keys (x-only) a phrase gives, and the Trusted Address's script once picked. */
    data class Keys(val recovery: ByteArray, val safe: ByteArray, val trusted: ByteArray = ByteArray(0)) {
        override fun equals(other: Any?): Boolean = other is Keys && recovery.contentEquals(other.recovery) &&
            safe.contentEquals(other.safe) && trusted.contentEquals(other.trusted)
        override fun hashCode(): Int = 31 * (31 * recovery.contentHashCode() + safe.contentHashCode()) + trusted.contentHashCode()
        fun withTrusted(script: ByteArray) = Keys(recovery, safe, script)
    }

    /** A new phrase: its words and its two public keys. */
    fun make(): Pair<List<String>, Keys>? {
        val entropy = ByteArray(16)
        SecureRandom().nextBytes(entropy)
        val words = runCatching { MnemonicCode.INSTANCE.toMnemonic(entropy) }.getOrNull() ?: return null
        entropy.fill(0)
        val keys = publicKeys(words) ?: return null
        return words to keys
    }

    private enum class Path(val purpose: Int) { RECOVERY(44), SAFE(22) }

    private fun clean(words: List<String>): List<String> = words.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    /** Whether these are the words of a valid phrase. */
    fun isValid(words: List<String>): Boolean = runCatching { MnemonicCode.INSTANCE.check(clean(words)); true }.getOrDefault(false)

    /** A key of the phrase (no passphrase); null when the words aren't a valid phrase. */
    private fun privateKey(words: List<String>, path: Path): ByteArray? {
        val phrase = clean(words)
        if (!isValid(phrase)) return null
        val seed = runCatching { MnemonicCode.toSeed(phrase, "") }.getOrNull() ?: return null
        return try {
            var node = HDKeyDerivation.createMasterPrivateKey(seed)
            for (child in listOf(ChildNumber(path.purpose, true), ChildNumber(111_111, true), ChildNumber(0, true), ChildNumber(0, false), ChildNumber(0, false))) {
                node = HDKeyDerivation.deriveChildKey(node, child)
            }
            val bytes = node.privKeyBytes
            if (bytes.size == 32) bytes else ByteArray(32 - minOf(32, bytes.size)) + bytes.takeLast(32).toByteArray()
        } catch (e: Exception) {
            null
        } finally {
            seed.fill(0)
        }
    }

    fun publicKeys(words: List<String>): Keys? {
        val recovery = privateKey(words, Path.RECOVERY)?.let { key -> WaitingPeriod.publicKey(key).also { key.fill(0) } } ?: return null
        val safe = privateKey(words, Path.SAFE)?.let { key -> WaitingPeriod.publicKey(key).also { key.fill(0) } } ?: return null
        return Keys(recovery, safe)
    }

    /** The words typed for this vault: its recovery key, or null when they're another phrase's. */
    fun recoveryKey(words: List<String>, matching: Keys): ByteArray? {
        val key = privateKey(words, Path.RECOVERY) ?: return null
        return if (WaitingPeriod.publicKey(key)?.contentEquals(matching.recovery) == true) key else null
    }

    /** The words typed for this vault: the Safe Address's key, or null when they're another phrase's. */
    fun safeKey(words: List<String>, matching: Keys): ByteArray? {
        val key = privateKey(words, Path.SAFE) ?: return null
        return if (WaitingPeriod.publicKey(key)?.contentEquals(matching.safe) == true) key else null
    }

    /** A Trusted Address typed or scanned, and its script or why it won't do. */
    class Trusted(val script: ByteArray?, val problem: String?)

    /**
     * A Trusted Address typed or scanned: its script, or why it won't do. Never one of this account's own addresses, nor a
     * vault's: the account's words can always reach those, which is what the Trusted Address is kept apart from. [isOwn]: the
     * account's own (its chatting addresses before this one too, audit 2026-12-16 S9), and its vaults'.
     */
    fun trustedScript(address: String, isOwn: (String, ByteArray) -> Boolean): Trusted {
        val typed = address.trim().lowercase()
        val script = if (KaspaAddress.isValidOnActiveNetwork(typed)) runCatching { ContractSpend.script(typed) }.getOrNull() else null
        if (script == null) return Trusted(null, covenantText(R.string.vault56_not_kaspa_address, "That isn't a Kaspa address."))
        if (isOwn(typed, script)) {
            return Trusted(
                null,
                covenantText(R.string.vault56_trusted_is_own, "That's one of this account's addresses. Pick one this account's words can't reach, like your KasSigner's."),
            )
        }
        return Trusted(script, null)
    }

    // This account's

    /** Setups of contracts before 2026-12-31 (testnet only), never read: theirs aren't in K any more. */
    private fun oldKeys(account: String): List<String> =
        listOf("vault_recovery_v3_", "vault_setups_v1_", "vault_setups_v2_", "vault_generation_", "vault_setups_v4_", "vault_generation_v4_",
            "vault_setups_v5_", "vault_generation_v5_").map { it + account.lowercase() }
    private fun setupsKey(account: String) = "vault_setups_v6_${account.lowercase()}"
    private fun generationKey(account: String) = "vault_generation_v6_${account.lowercase()}"

    /** The setup in use: 0 for the first. */
    fun generation(prefs: SharedPreferences, account: String): Int = prefs.getInt(generationKey(account), 0)

    /** One past the last when every setup was used: never the last again, whose coins are still coming back (audit 2026-12-16 VA-11). */
    fun setGeneration(prefs: SharedPreferences, value: Int, account: String) {
        prefs.edit().putInt(generationKey(account), value.coerceIn(0, VaultData.GENERATIONS)).commit()
    }

    /** Whether this phone knows how far the account's setups had got. */
    fun hasGeneration(prefs: SharedPreferences, account: String): Boolean = prefs.contains(generationKey(account))

    private fun parse(saved: String): Keys? {
        val data = runCatching { KachatNames.unhex(saved) }.getOrNull() ?: return null
        if (data.size <= 64) return null
        return Keys(data.copyOfRange(0, 32), data.copyOfRange(32, 64), data.copyOfRange(64, data.size))
    }

    private fun saved(prefs: SharedPreferences, account: String): JSONObject =
        prefs.getString(setupsKey(account), null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    /** Every setup kept on this phone: each one's two public keys and Trusted Address. */
    fun setups(prefs: SharedPreferences, account: String): Map<Int, Keys> {
        val saved = saved(prefs, account)
        val found = HashMap<Int, Keys>()
        for (number in saved.keys()) {
            val keys = number.toIntOrNull()?.let { n -> parse(saved.optString(number))?.let { n to it } } ?: continue
            found[keys.first] = keys.second
        }
        return found
    }

    /** The setup in use's, once a vault is made (or found again from the words). */
    fun keys(prefs: SharedPreferences, account: String?): Keys? = account?.let { setups(prefs, it)[generation(prefs, it)] }

    fun setKeys(prefs: SharedPreferences, keys: Keys, account: String, generation: Int) {
        if (keys.trusted.isEmpty()) return
        val saved = saved(prefs, account)
        saved.put("$generation", KachatNames.hex(keys.recovery + keys.safe + keys.trusted))
        prefs.edit().putString(setupsKey(account), saved.toString()).commit()
    }

    /** A setup let go of (a reset). */
    fun forget(prefs: SharedPreferences, account: String, generation: Int) {
        val saved = saved(prefs, account)
        saved.remove("$generation")
        prefs.edit().putString(setupsKey(account), saved.toString()).commit()
    }

    fun removeAllData(prefs: SharedPreferences, address: String) {
        prefs.edit().apply { (oldKeys(address) + listOf(setupsKey(address), generationKey(address))).forEach { remove(it) } }.commit()
    }

    /** Old keys found on this phone, removed once (vaults of earlier contracts aren't read). */
    fun dropOld(prefs: SharedPreferences, address: String) {
        val old = oldKeys(address).filter { prefs.contains(it) }
        if (old.isNotEmpty()) prefs.edit().apply { old.forEach { remove(it) } }.apply()
    }
}
