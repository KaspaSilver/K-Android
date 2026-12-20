package com.kachat.app.services.quantumsafe

import org.bouncycastle.crypto.params.ParametersWithContext
import org.bouncycastle.crypto.params.ParametersWithRandom
import org.bouncycastle.crypto.prng.FixedSecureRandom
import org.bouncycastle.pqc.crypto.mldsa.MLDSAParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPrivateKeyParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSAPublicKeyParameters
import org.bouncycastle.pqc.crypto.mldsa.MLDSASigner
import org.bouncycastle.pqc.crypto.xwing.XWingKEMExtractor
import org.bouncycastle.pqc.crypto.xwing.XWingKEMGenerator
import org.bouncycastle.pqc.crypto.xwing.XWingKeyGenerationParameters
import org.bouncycastle.pqc.crypto.xwing.XWingKeyPairGenerator
import org.bouncycastle.pqc.crypto.xwing.XWingPrivateKeyParameters
import org.bouncycastle.pqc.crypto.xwing.XWingPublicKeyParameters
import java.security.SecureRandom

/**
 * X-Wing (ML-KEM-768 with X25519, draft-connolly-cfrg-xwing-kem-06) for quantum-safe chats (iOS `QuantumSafeKEM`,
 * QUANTUM_SAFE_CHATS.md section 13.2): BouncyCastle 1.83's lightweight API, never its JCA provider (Android ships a
 * trimmed "BC" of its own). Every key is its 32-byte seed, and the bytes are the same as iPhone's CryptoKit and
 * BoringSSL for the same seed (the shared vectors, `QuantumSafeVectorsTest`).
 */
object QuantumSafeKEM {
    const val PUBLIC_KEY_BYTES = 1216
    const val CIPHERTEXT_BYTES = 1120

    fun publicKey(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "X-Wing seed is 32 bytes" }
        // the generator reads the seed from its random: a fixed one gives the key of these 32 bytes
        val generator = XWingKeyPairGenerator()
        generator.init(XWingKeyGenerationParameters(FixedSecureRandom(seed)))
        return (generator.generateKeyPair().public as XWingPublicKeyParameters).encoded
    }

    /** A fresh shared secret for [publicKey], and the ciphertext that carries it. */
    fun encapsulate(publicKey: ByteArray, random: SecureRandom = SecureRandom()): Pair<ByteArray, ByteArray> {
        require(publicKey.size == PUBLIC_KEY_BYTES) { "X-Wing public key is $PUBLIC_KEY_BYTES bytes" }
        val result = XWingKEMGenerator(random).generateEncapsulated(XWingPublicKeyParameters(publicKey))
        return result.encapsulation to result.secret
    }

    /**
     * The shared secret in [ciphertext]. A tampered ciphertext gives a different secret, never an error (implicit
     * rejection): the message's tag is what fails.
     */
    fun decapsulate(ciphertext: ByteArray, seed: ByteArray): ByteArray {
        require(ciphertext.size == CIPHERTEXT_BYTES && seed.size == 32) { "X-Wing ciphertext or seed" }
        return XWingKEMExtractor(XWingPrivateKeyParameters(seed)).extractSecret(ciphertext)
    }
}

/** ML-DSA-65 (FIPS 204) from a 32-byte seed (iOS `QuantumSafeSigner`). Signing is hedged; only verifying has to agree. */
object QuantumSafeSigner {
    const val PUBLIC_KEY_BYTES = 1952
    const val SIGNATURE_BYTES = 3309

    fun publicKey(seed: ByteArray): ByteArray {
        require(seed.size == 32) { "ML-DSA seed is 32 bytes" }
        return MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, seed).publicKey
    }

    fun sign(message: ByteArray, context: ByteArray, seed: ByteArray): ByteArray {
        val signer = MLDSASigner()
        val key = MLDSAPrivateKeyParameters(MLDSAParameters.ml_dsa_65, seed)
        signer.init(true, ParametersWithContext(ParametersWithRandom(key, SecureRandom()), context))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun isValid(signature: ByteArray, message: ByteArray, context: ByteArray, publicKey: ByteArray): Boolean = runCatching {
        if (signature.size != SIGNATURE_BYTES || publicKey.size != PUBLIC_KEY_BYTES) return false
        val signer = MLDSASigner()
        signer.init(false, ParametersWithContext(MLDSAPublicKeyParameters(MLDSAParameters.ml_dsa_65, publicKey), context))
        signer.update(message, 0, message.size)
        signer.verifySignature(signature)
    }.getOrDefault(false)
}
