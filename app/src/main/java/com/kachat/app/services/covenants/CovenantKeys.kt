package com.kachat.app.services.covenants

import com.kachat.app.services.WalletManager
import com.kachat.app.util.Schnorr
import com.kachat.app.util.Secp256k1
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import java.math.BigInteger

/**
 * Keys for what the network's scripts hold (Kaspa Gifts, Covenants), from the words: none can be worked
 * out from any other key of the account (iOS bbb15042 `CovenantKeys`, WaitingPeriod.swift; MESSAGING.md,
 * "Covenants: Waiting Period"). Every address depends on these, so none of it may ever change.
 */
object CovenantKeys {
    private class Cached(val account: String, val root: ByteArray)

    private var cached: Cached? = null

    /** Moves with every [reset]: a root worked out across one belongs to an account that has left. */
    private var generation = 0

    /**
     * [owner]'s root, worked out from its words once and kept in memory; null when it isn't the signed-in account (any
     * more), or its words aren't here. The seed takes a moment (PBKDF2): never on the main thread.
     */
    fun root(walletManager: WalletManager, owner: String): ByteArray? {
        if (walletManager.isLoggedOut) return null
        val account = walletManager.getActiveAccount() ?: return null
        val address = account.address
        if (address != owner) return null
        val began = synchronized(this) {
            cached?.let { if (it.account == address) return it.root.copyOf() }
            generation
        }
        if (account.mnemonic.isBlank()) return null
        // the account's own seed, as its addresses come from it (an old record's passphrase included)
        val seed = runCatching {
            WalletManager.seedFor(account.mnemonic.split(" "), account.passphrase ?: "", WalletManager.passphraseFormOf(account))
        }.getOrNull() ?: return null
        val root = try {
            root(seed)
        } finally {
            seed.fill(0)
        }
        synchronized(this) {
            // signed out, or switched, while it was worked out: not kept
            if (generation != began) return null
            cached = Cached(address, root.copyOf())
        }
        return root
    }

    /** Log Out, a switch and Delete Account (iOS audit 2026-12-04 L20). */
    @Synchronized
    fun reset() {
        cached?.root?.fill(0)
        cached = null
        generation++
    }

    /** From the 64-byte BIP39 seed. */
    fun root(seed: ByteArray): ByteArray = derive(seed, "kachat-covenants-v1", 32)

    /** HKDF-SHA256 with no salt (CryptoKit's `HKDF<SHA256>.deriveKey(inputKeyMaterial:info:outputByteCount:)`). */
    fun derive(key: ByteArray, info: String, count: Int): ByteArray {
        val generator = HKDFBytesGenerator(SHA256Digest())
        generator.init(HKDFParameters(key, null, name(info).toByteArray(Charsets.UTF_8)))
        val out = ByteArray(count)
        generator.generateBytes(out, 0, count)
        return out
    }

    /**
     * Vaults' keys (Timed and Inheritance) have names of their own on each network (iOS 0c5a227d `CovenantKeys.name`, audit
     * 2026-12-16 MON-1): the same words on testnet would show mainnet's keys and use its scrambling twice. Gifts and invites
     * have their own names for this. Mainnet's can never change. Testnet's number goes up when the contracts do: what older
     * ones made isn't looked for.
     */
    fun name(info: String, mainnet: Boolean = !com.kachat.app.util.KaspaNetwork.isTestnet): String {
        if (!info.startsWith("vault:") && !info.startsWith("inherit:")) return info
        if (mainnet) return "mainnet:$info"
        // Timed Vaults' contracts changed on 2026-12-21 (Put Back straight to the vault's address now) and 2026-12-31 (what an escape
        // may pay the network); Inheritance Vaults' didn't
        return (if (info.startsWith("vault:")) "testnet4:" else "testnet2:") + info
    }

    /**
     * An x-only key plus a tweak (iOS 0c5a227d `P256K.Schnorr.XonlyKey.add`, libsecp256k1's `xonly_pubkey_tweak_add`): the
     * point with that x and an even y, plus tweak times G, as x-only. Null for bytes that aren't a key or a tweak.
     */
    fun xOnlyAdd(base: ByteArray, tweak: ByteArray): ByteArray? {
        if (base.size != 32 || tweak.size != 32) return null
        val t = BigInteger(1, tweak)
        if (t >= Secp256k1.N) return null
        return runCatching {
            val point = Secp256k1.CURVE.decodePoint(byteArrayOf(0x02) + base)
            val sum = point.add(Secp256k1.G.multiply(t)).normalize()
            if (sum.isInfinity) null else fixed32(sum.affineXCoord.toBigInteger())
        }.getOrNull()
    }

    /**
     * A private key plus a tweak, as its x-only public key is tweaked (iOS 0c5a227d `P256K.Signing.PrivateKey.add(xonly:)`,
     * libsecp256k1's `keypair_xonly_tweak_add`): the key negated first when its point has an odd y.
     */
    fun privateXOnlyAdd(privateKey: ByteArray, tweak: ByteArray): ByteArray? {
        if (privateKey.size != 32 || tweak.size != 32) return null
        val d = BigInteger(1, privateKey)
        val t = BigInteger(1, tweak)
        if (d.signum() == 0 || d >= Secp256k1.N || t >= Secp256k1.N) return null
        val point = Secp256k1.G.multiply(d).normalize()
        val even = if (point.affineYCoord.toBigInteger().testBit(0)) Secp256k1.N.subtract(d) else d
        val sum = even.add(t).mod(Secp256k1.N)
        if (sum.signum() == 0) return null
        return fixed32(sum)
    }

    private fun fixed32(value: BigInteger): ByteArray {
        val bytes = value.toByteArray()
        return when {
            bytes.size == 32 -> bytes
            bytes.size > 32 -> bytes.copyOfRange(bytes.size - 32, bytes.size)
            else -> ByteArray(32 - bytes.size) + bytes
        }
    }

    /** The x-only public key of a private one; null for bytes that aren't one (`P256K.Schnorr.PrivateKey` throws). */
    fun xOnly(privateKey: ByteArray): ByteArray? {
        if (privateKey.size != 32) return null
        val d = BigInteger(1, privateKey)
        if (d.signum() == 0 || d >= Secp256k1.N) return null
        return Schnorr.publicKeyXOnly(privateKey)
    }
}
