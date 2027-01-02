package app.lumbre

import org.bouncycastle.crypto.digests.SHA3Digest
import org.bouncycastle.crypto.kems.MLKEMExtractor
import org.bouncycastle.crypto.kems.MLKEMGenerator
import org.bouncycastle.crypto.params.MLKEMParameters
import org.bouncycastle.crypto.params.MLKEMPrivateKeyParameters
import org.bouncycastle.crypto.params.MLKEMPublicKeyParameters

/**
 * ML-KEM-1024 (NIST FIPS 203), the strongest standard way to agree on a secret that a quantum computer cannot undo. No elliptic curves.
 * Bouncy Castle does the work. Our own, OwnKem in test/core, has to give the same before every version.
 */
object Kem {
    const val PUBLIC = 1568
    const val CIPHER = 1568
    const val SEED = 64
    private val SIZE = MLKEMParameters.ml_kem_1024

    private fun own(seed: ByteArray): MLKEMPrivateKeyParameters {
        require(seed.size == SEED) // theirs would also take the long private key, which we never write down
        return MLKEMPrivateKeyParameters(SIZE, seed)
    }

    @JvmStatic
    fun publicKey(seed: ByteArray): ByteArray = own(seed).publicKey

    /** Makes a fresh secret that only the owner of the public key can recover. Returns {secret, ciphertext}. */
    @JvmStatic
    fun wrap(pub: ByteArray, random32: ByteArray): Array<ByteArray> {
        val both = MLKEMGenerator.internalGenerateEncapsulated(MLKEMPublicKeyParameters(SIZE, pub), random32)
        return arrayOf(both.secret, both.encapsulation)
    }

    /** Recovers the secret. A forged ciphertext gives a useless random value, never an error to learn from. */
    @JvmStatic
    fun unwrap(seed: ByteArray, cipher: ByteArray): ByteArray = MLKEMExtractor(own(seed)).extractSecret(cipher)

    /** The check the standard asks for before using somebody's public key. */
    @JvmStatic
    fun valid(pub: ByteArray) = try {
        MLKEMPublicKeyParameters(SIZE, pub)
        true
    } catch (e: IllegalArgumentException) {
        false
    }

    /** SHA-3, which older Androids lack. */
    @JvmStatic
    fun sha3(bits: Int, vararg parts: ByteArray): ByteArray {
        val d = SHA3Digest(bits)
        for (p in parts) d.update(p, 0, p.size)
        return ByteArray(bits / 8).also { d.doFinal(it, 0) }
    }
}
