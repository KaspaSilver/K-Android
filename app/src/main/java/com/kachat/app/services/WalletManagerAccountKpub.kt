package com.kachat.app.services

import com.kachat.app.models.WalletSourceFamily
import com.kachat.app.util.KaspaExtendedPublicKey
import com.kachat.app.util.KaspaNetwork
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.HDKeyDerivation

/**
 * The account's extended public keys (Settings > Account > Extended Public Key, iOS 5.6 `WalletManager+AccountKpub`,
 * owner 2026-12-15), to watch the account in another wallet. Two branches hold K's regular addresses: the chatting
 * chain (m/44'/111111'/0', the standard account other wallets open the same words on) and Manage Addresses'
 * (m/44'/111111'/1'). Quantum-protected addresses (m/22') have none: a kpub would show the keys they hide.
 */
enum class AccountKpubBranch(val account: Int) {
    CHATTING(0),
    ADDRESSES(1);

    val path: String get() = "m/44'/111111'/$account'"
}

/**
 * The branch's kpub, or null when it can't be made or doesn't match what K derives. Checked before it's handed out:
 * the addresses it gives must be this account's own (the chatting address, Manage Addresses' first), so a wrong key is
 * never shown. The chatting branch only for accounts on the standard path (an import from another wallet's path has no
 * kpub that gives its chatting address). Slow (the seed's PBKDF2): off the main thread.
 */
fun WalletManager.accountKpub(branch: AccountKpubBranch): String? {
    val account = getActiveAccount() ?: return null
    if (branch == AccountKpubBranch.CHATTING &&
        WalletSourceFamily.fromRaw(account.sourceFamily) != WalletSourceFamily.KASPA_STANDARD
    ) return null
    if (account.mnemonic.isBlank()) return null
    return try {
        val seed = WalletManager.seedFor(account.mnemonic.split(" "), account.passphrase ?: "", WalletManager.passphraseFormOf(account))
        val master = HDKeyDerivation.createMasterPrivateKey(seed)
        seed.fill(0)
        val purpose = HDKeyDerivation.deriveChildKey(master, ChildNumber(44, true))
        val coinType = HDKeyDerivation.deriveChildKey(purpose, ChildNumber(111111, true))
        val accountNode = HDKeyDerivation.deriveChildKey(coinType, ChildNumber(branch.account, true))
        val kpub = KaspaExtendedPublicKey.serialize(
            publicKey = accountNode.pubKey,
            chainCode = accountNode.chainCode,
            depth = 3,
            parentPublicKey = coinType.pubKey,
            childNumber = branch.account or 0x80000000.toInt(),
        ) ?: return null
        val parsed = KaspaExtendedPublicKey.parse(kpub).getOrNull() ?: return null
        val root = KaspaExtendedPublicKey.toDeterministicKey(parsed)
        when (branch) {
            AccountKpubBranch.CHATTING -> {
                val derived = KaspaExtendedPublicKey.deriveChildAddress(root, 0, account.chattingAddressIndex, KaspaNetwork.hrp)
                if (KaspaNetwork.accountAddressVariants(account.address).none { it.equals(derived, ignoreCase = true) }) return null
            }
            AccountKpubBranch.ADDRESSES -> {
                val own = deriveSpendingAddress(0)
                val derived = KaspaExtendedPublicKey.deriveChildAddress(root, 0, 0, KaspaNetwork.hrp)
                if (!own.equals(derived, ignoreCase = true)) return null
            }
        }
        kpub
    } catch (e: Exception) {
        null
    }
}
