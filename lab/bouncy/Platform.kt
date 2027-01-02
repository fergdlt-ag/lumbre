package lab

import app.lumbre.Kem
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Vector
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.tls.*
import org.bouncycastle.tls.crypto.*
import org.bouncycastle.tls.crypto.impl.*

/** Bouncy Castle only speaks the protocol. All that is encryption comes from Android and from our own ML-KEM. Whatever we do not need does not exist. */
class Platform(private val random: SecureRandom) : AbstractTlsCrypto() {
    private fun no(): Nothing = throw UnsupportedOperationException()

    override fun hasAnyStreamVerifiers(a: Vector<*>?) = false
    override fun hasAnyStreamVerifiersLegacy(a: ShortArray?) = false
    override fun hasCryptoHashAlgorithm(a: Int) = a == CryptoHashAlgorithm.sha384
    override fun hasCryptoSignatureAlgorithm(a: Int) = false
    override fun hasDHAgreement() = false
    override fun hasECDHAgreement() = false
    override fun hasEncryptionAlgorithm(a: Int) = a == EncryptionAlgorithm.AES_256_GCM
    override fun hasHKDFAlgorithm(a: Int) = a == CryptoHashAlgorithm.sha384
    override fun hasKemAgreement() = true
    override fun hasMacAlgorithm(a: Int) = false
    override fun hasNamedGroup(a: Int) = a == NamedGroup.MLKEM1024
    override fun hasRSAEncryption() = false
    override fun hasSignatureAlgorithm(a: Short) = false
    override fun hasSignatureAndHashAlgorithm(a: SignatureAndHashAlgorithm?) = false
    override fun hasSignatureScheme(a: Int) = false
    override fun hasSRPAuthentication() = false
    override fun createHybridSecret(a: TlsSecret?, b: TlsSecret?): TlsSecret = no()
    override fun generateRSAPreMasterSecret(v: ProtocolVersion?): TlsSecret = no()
    override fun createCertificate(b: ByteArray?): TlsCertificate = no()
    override fun createCertificate(t: Short, b: ByteArray?): TlsCertificate = no()
    override fun createDHDomain(c: TlsDHConfig?): TlsDHDomain = no()
    override fun createECDomain(c: TlsECConfig?): TlsECDomain = no()
    override fun createSRP6Client(c: TlsSRPConfig?): TlsSRP6Client = no()
    override fun createSRP6Server(c: TlsSRPConfig?, v: BigInteger?): TlsSRP6Server = no()
    override fun createSRP6VerifierGenerator(c: TlsSRPConfig?): TlsSRP6VerifierGenerator = no()

    override fun getSecureRandom() = random
    override fun createSecret(data: ByteArray): TlsSecret = Secret(data)
    override fun hkdfInit(a: Int): TlsSecret = Secret(ByteArray(48))
    override fun createNonceGenerator(extra: ByteArray?) = TlsNonceGenerator { n -> ByteArray(n).also { random.nextBytes(it) } }
    override fun createHMAC(a: Int): TlsHMAC = no()
    override fun createHMACForHash(a: Int): TlsHMAC = if (a == CryptoHashAlgorithm.sha384) Hmac() else no()
    override fun createHash(a: Int): TlsHash = if (a == CryptoHashAlgorithm.sha384) Hash(MessageDigest.getInstance("SHA-384")) else no()

    override fun createCipher(p: TlsCryptoParameters, a: Int, mac: Int): TlsCipher =
        if (a != EncryptionAlgorithm.AES_256_GCM) no() else TlsAEADCipher(p, Aead(Cipher.ENCRYPT_MODE), Aead(Cipher.DECRYPT_MODE), 32, 16, TlsAEADCipher.AEAD_GCM, null)

    override fun createKemDomain(c: TlsKemConfig): TlsKemDomain = TlsKemDomain { if (c.namedGroup == NamedGroup.MLKEM1024) Agreement(c.isServer) else no() }

    private inner class Agreement(private val server: Boolean) : TlsAgreement {
        private var seed = ByteArray(0)
        private var theirs = ByteArray(0)
        private var secret: ByteArray? = null

        override fun generateEphemeral(): ByteArray {
            if (!server) return Kem.publicKey(ByteArray(Kem.SEED).also { random.nextBytes(it); seed = it })
            val both = Kem.wrap(theirs, ByteArray(32).also { random.nextBytes(it) })
            secret = both[0]
            return both[1]
        }

        override fun receivePeerValue(x: ByteArray) {
            if (server) { if (!Kem.valid(x)) throw TlsFatalAlert(AlertDescription.illegal_parameter); theirs = x }
            else { if (x.size != Kem.CIPHER) throw TlsFatalAlert(AlertDescription.illegal_parameter); secret = Kem.unwrap(seed, x); seed.fill(0) }
        }

        override fun calculateSecret(): TlsSecret = Secret(secret!!).also { secret = null }
    }

    private inner class Secret(data: ByteArray) : AbstractTlsSecret(data) {
        override fun getCrypto(): AbstractTlsCrypto = this@Platform
        private fun mac(vararg x: ByteArray): ByteArray = Mac.getInstance("HmacSHA384").run { init(SecretKeySpec(data.takeIf { it.isNotEmpty() } ?: ByteArray(1), "HmacSHA384")); for (b in x) update(b); doFinal() }

        override fun deriveUsingPRF(prf: Int, label: String, seed: ByteArray, size: Int): TlsSecret =
            if (prf == PRFAlgorithm.tls13_hkdf_sha384) TlsCryptoUtils.hkdfExpandLabel(this, CryptoHashAlgorithm.sha384, label, seed, size) else no()

        @Synchronized override fun hkdfExpand(a: Int, info: ByteArray, size: Int): TlsSecret {
            checkAlive()
            var t = ByteArray(0)
            var all = ByteArray(0)
            var n = 1
            while (all.size < size) { t = mac(t, info, byteArrayOf(n++.toByte())); all += t }
            return Secret(all.copyOf(size))
        }

        @Synchronized override fun hkdfExtract(a: Int, x: TlsSecret): TlsSecret {
            checkAlive()
            val in2 = copyData(x as AbstractTlsSecret)
            x.destroy()
            return Secret(mac(in2))
        }
    }

    private class Hash(private val d: MessageDigest) : TlsHash {
        override fun update(x: ByteArray, at: Int, n: Int) = d.update(x, at, n)
        override fun calculateHash(): ByteArray = d.digest()
        override fun cloneHash(): TlsHash = Hash(d.clone() as MessageDigest)
        override fun reset() = d.reset()
    }

    private class Hmac : TlsHMAC {
        private val m = Mac.getInstance("HmacSHA384")
        override fun setKey(k: ByteArray, at: Int, n: Int) = m.init(SecretKeySpec(k, at, n, "HmacSHA384"))
        override fun update(x: ByteArray, at: Int, n: Int) = m.update(x, at, n)
        override fun calculateMAC(): ByteArray = m.doFinal()
        override fun calculateMAC(o: ByteArray, at: Int) { m.doFinal(o, at) }
        override fun getInternalBlockSize() = 128
        override fun getMacLength() = 48
        override fun reset() = m.reset()
    }

    private class Aead(private val mode: Int) : TlsAEADCipherImpl {
        private val c = Cipher.getInstance("AES/GCM/NoPadding")
        private var key: SecretKeySpec? = null
        override fun setKey(k: ByteArray, at: Int, n: Int) { key = SecretKeySpec(k, at, n, "AES") }
        override fun init(nonce: ByteArray, mac: Int) = c.init(mode, key, GCMParameterSpec(mac * 8, nonce))
        override fun getOutputSize(n: Int) = if (mode == Cipher.ENCRYPT_MODE) n + 16 else n - 16
        override fun doFinal(more: ByteArray?, x: ByteArray, at: Int, n: Int, o: ByteArray, to: Int): Int {
            if (!(more == null || more.isEmpty())) c.updateAAD(more)
            return try { c.doFinal(x, at, n, o, to) } catch (e: java.security.GeneralSecurityException) { throw TlsFatalAlert(AlertDescription.bad_record_mac, e) }
        }
    }
}
