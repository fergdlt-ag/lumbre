package lab

import java.io.IOException
import java.util.Vector
import org.bouncycastle.tls.*
import org.bouncycastle.tls.crypto.TlsCrypto

/** The keys of one call: TLS 1.3 with the key that two phones have already and a fresh ML-KEM-1024. The messages go inside our own envelopes, in order. */
class Session(private val mine: Boolean, private val psk: ByteArray, private val name: ByteArray, private val crypto: TlsCrypto) {
    private var key: ByteArray? = null
    private val line: TlsProtocol = if (mine) TlsClientProtocol() else TlsServerProtocol()

    init {
        if (!mine) (line as TlsServerProtocol).accept(Server())
    }

    val done get() = key != null

    fun begin(): ByteArray {
        (line as TlsClientProtocol).connect(Client())
        return out()
    }

    /** Whatever is wrong with it, it ends with an IOException. */
    fun hear(raw: ByteArray): ByteArray {
        line.offerInput(raw)
        return out()
    }

    fun export(): ByteArray = key!!.clone()

    private fun out() = ByteArray(line.availableOutputBytes).also { line.readOutput(it, 0, it.size) }

    private fun ours() = BasicTlsPSKExternal(name, crypto.createSecret(psk.clone()), PRFAlgorithm.tls13_hkdf_sha384)

    private fun end(c: TlsContext) {
        val s = c.securityParametersConnection
        if (s.negotiatedGroup != NamedGroup.MLKEM1024 || s.negotiatedVersion != ProtocolVersion.TLSv13 || s.cipherSuite != CipherSuite.TLS_AES_256_GCM_SHA384) throw TlsFatalAlert(AlertDescription.handshake_failure)
        key = c.exportKeyingMaterial("EXPORTER-lumbre-call", byteArrayOf(7), 64)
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
        override fun getExternalPSK(ids: Vector<*>): TlsPSKExternal? = if (ids.any { (it as PskIdentity).identity.contentEquals(name) }) ours() else null
        override fun notifyHandshakeComplete() { super.notifyHandshakeComplete(); end(context) }
    }
}
