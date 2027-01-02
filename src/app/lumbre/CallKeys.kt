package app.lumbre

import java.math.BigInteger
import java.security.GeneralSecurityException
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

/**
 * Fresh keys for one call, which nobody can find out later, not even with everything that both phones keep: TLS 1.3 with a new ML-KEM-1024 each time.
 * "Psk" is the key that only these two phones have, for this one call: so nobody can stand in between. The three messages travel in order inside our own envelopes.
 * Bouncy Castle speaks the protocol, and does ML-KEM in Kem. The rest of the encryption is that of Android, see Platform. Nothing but these two files may use it.
 */
class CallKeys(private val mine: Boolean, private val psk: ByteArray) {
    private val crypto = Platform(Keys.RANDOM)
    private var key: ByteArray? = null
    private val line: TlsProtocol = if (mine) TlsClientProtocol() else TlsServerProtocol()

    init {
        if (!mine) (line as TlsServerProtocol).accept(Server())
    }

    val done get() = key != null

    /** What the one who calls sends first. */
    fun begin(): ByteArray {
        (line as TlsClientProtocol).connect(Client())
        return out()
    }

    /** What the other phone has said, and our answer, which is empty at the end. Null if anything is wrong with it: then this call gets no keys, whatever comes later. */
    fun hear(raw: ByteArray): ByteArray? = try {
        line.offerInput(raw)
        out()
    } catch (e: Exception) { // it comes from outside, and a library that stumbles must not take the app with it
        key = null
        null
    }

    /** The key for what one of the two sends. Each direction has its own, so the same number is never used twice with one key. */
    fun key(fromCaller: Boolean, what: String): ByteArray = Keys.hmac(key!!, ((if (fromCaller) "caller " else "called ") + what).toByteArray())

    private fun out() = ByteArray(line.availableOutputBytes).also { line.readOutput(it, 0, it.size) }

    private fun ours() = BasicTlsPSKExternal(NAME, crypto.createSecret(psk.clone()), PRFAlgorithm.tls13_hkdf_sha384)

    private fun end(c: TlsContext) {
        val s = c.securityParametersConnection
        if (s.negotiatedGroup != NamedGroup.MLKEM1024 || s.negotiatedVersion != ProtocolVersion.TLSv13 || s.cipherSuite != CipherSuite.TLS_AES_256_GCM_SHA384) throw TlsFatalAlert(AlertDescription.handshake_failure)
        key = c.exportKeyingMaterial("EXPORTER-lumbre-call", null, 32)
    }

    private inner class Client : AbstractTlsClient(crypto) {
        override fun getSupportedCipherSuites() = intArrayOf(CipherSuite.TLS_AES_256_GCM_SHA384)
        override fun getSupportedVersions(): Array<ProtocolVersion> = ProtocolVersion.TLSv13.only()
        override fun getSupportedGroups(roles: Vector<*>?) = Vector(listOf(NamedGroup.MLKEM1024))
        override fun getEarlyKeyShareGroups(): Vector<*> = Vector(listOf(NamedGroup.MLKEM1024))
        override fun getPskKeyExchangeModes() = shortArrayOf(PskKeyExchangeMode.psk_dhe_ke)
        override fun getExternalPSKs(): Vector<*> = Vector(listOf(ours()))
        override fun notifySelectedPSK(p: TlsPSK?) { if (p == null) throw TlsFatalAlert(AlertDescription.handshake_failure) }
        override fun getAuthentication(): TlsAuthentication = throw TlsFatalAlert(AlertDescription.internal_error)
        override fun notifyHandshakeComplete() { super.notifyHandshakeComplete(); end(context) }
    }

    private inner class Server : AbstractTlsServer(crypto) {
        override fun getSupportedCipherSuites() = intArrayOf(CipherSuite.TLS_AES_256_GCM_SHA384)
        override fun getSupportedVersions(): Array<ProtocolVersion> = ProtocolVersion.TLSv13.only()
        override fun getSupportedGroups() = intArrayOf(NamedGroup.MLKEM1024)
        override fun getCredentials(): TlsCredentials? = null
        override fun getExternalPSK(ids: Vector<*>): TlsPSKExternal? = if (ids.any { (it as PskIdentity).identity.contentEquals(NAME) }) ours() else null
        override fun notifyHandshakeComplete() { super.notifyHandshakeComplete(); end(context) }
    }

    private companion object {
        val NAME = "lumbre call".toByteArray() // the same for everybody: which call it is, is in the key
    }
}

/** All that is encryption comes from Android and from Kem. Whatever we do not need does not exist. */
private class Platform(private val random: SecureRandom) : AbstractTlsCrypto() {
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
            return try { c.doFinal(x, at, n, o, to) } catch (e: GeneralSecurityException) { throw TlsFatalAlert(AlertDescription.bad_record_mac, e) }
        }
    }
}
