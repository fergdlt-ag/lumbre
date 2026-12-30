package app.lumbre

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The files of this phone, sealed with a key that Android's secure hardware keeps for us (see Vault). */
class Disk(private val dir: File, key: ByteArray) {
    private val key = SecretKeySpec(key, "AES")

    init {
        dir.mkdirs()
    }

    fun file(name: String) = File(dir, name)

    /** A name that says nothing to whoever sees the list of files. */
    fun hide(name: String): String {
        val m = Keys.sure { MessageDigest.getInstance("SHA-256") }
        m.update(key.encoded)
        return m.digest(name.toByteArray()).copyOf(16).joinToString("") { String.format("%02x", it) }
    }

    fun names(start: String): Array<String> = dir.list { _, n -> n.startsWith(start) && !n.endsWith("~") } ?: arrayOf()

    /** Writes a new copy first and then swaps it in, so a power cut never leaves half a file. */
    @Synchronized
    fun save(name: String, data: ByteArray) {
        val fresh = file("$name~")
        try {
            FileOutputStream(fresh).use { out ->
                val nonce = Keys.random(12)
                out.write(nonce)
                out.write(cipher(Cipher.ENCRYPT_MODE, nonce, name).doFinal(data))
                out.fd.sync()
            }
        } catch (e: IOException) {
            return // the previous copy stays
        } catch (e: GeneralSecurityException) {
            return
        }
        fresh.renameTo(file(name))
    }

    @Synchronized
    fun load(name: String): ByteArray? = try {
        val raw = FileInputStream(file(name)).use { it.readBytes() }
        cipher(Cipher.DECRYPT_MODE, raw.copyOf(12), name).doFinal(raw, 12, raw.size - 12)
    } catch (e: Exception) {
        null // none yet
    }

    private fun cipher(mode: Int, nonce: ByteArray, name: String): Cipher {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(mode, key, GCMParameterSpec(128, nonce))
        c.updateAAD(name.toByteArray())
        return c
    }
}
