package app.lumbre

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Keeps the family secret and messages on this phone, locked with a key that never leaves the phone's secure hardware. */
object Vault {
    private const val NAME = "lumbre"
    private const val OWN = "disk.own"
    const val MAPS = -1 // not a tribe: the maps we have seen
    const val EFFORTS = -2 // nor this: our own walks and runs, which stay when a tribe goes

    @JvmStatic
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    // Each tribe has a number on this phone. The first one is 0, and keeps the names it had when there was only one.

    private fun of(what: String, id: Int) = if (id == 0) what else "$what.$id"

    private fun text(c: Context, name: String) = prefs(c).getString(name, null) ?: ""

    /** The tribes on this phone, in the order in which they came. */
    @JvmStatic
    fun camps(c: Context): MutableList<Int> {
        val s = prefs(c).getString("camps", null) ?: if (prefs(c).contains("family")) "0" else ""
        return s.split(",").filter { it.isNotEmpty() }.mapTo(ArrayList()) { it.toInt() }
    }

    private fun camps(c: Context, all: List<Int>) {
        prefs(c).edit().putString("camps", all.joinToString(",")).commit()
    }

    /** A number for one more. Whatever an earlier one left there, perhaps from an older version, goes. */
    @JvmStatic
    fun fresh(c: Context): Int {
        val id = (camps(c).maxOrNull() ?: -1) + 1
        wipe(c, id)
        return id
    }

    @JvmStatic
    fun save(c: Context, id: Int, keys: Keys) {
        val sealed = sure { Base64.encodeToString(lock(keys.toBytes()), Base64.NO_WRAP) }
        prefs(c).edit().putString(of("family", id), sealed).commit()
        val all = camps(c)
        if (all.contains(id)) return
        all.add(id)
        camps(c, all)
    }

    @JvmStatic
    fun load(c: Context, id: Int): Keys? = try {
        val all = Base64.decode(text(c, of("family", id)), Base64.NO_WRAP)
        if (all.size < 13) null else Keys.fromBytes(unlock(all))
    } catch (e: Exception) {
        null // the phone's lock was reset: join again by QR
    }

    /** Is there any tribe on this phone? */
    @JvmStatic
    fun any(c: Context) = camps(c).any { load(c, it) != null }

    private fun place(c: Context, id: Int) = File(c.filesDir, if (id == MAPS) "maps" else if (id == EFFORTS) "efforts" else of("hearth", id))

    /** The files of one tribe. Their key is random, and locked by the one in the secure hardware. */
    @JvmStatic
    fun disk(c: Context, id: Int): Disk {
        val name = if (id == MAPS) "disk.maps" else if (id == EFFORTS) OWN else of("disk", id)
        val all = Base64.decode(text(c, name), Base64.NO_WRAP)
        if (all.size > 12) return Disk(place(c, id), sure { unlock(all) })
        if (id == MAPS && prefs(c).contains("disk")) { // up to 1.35 the maps lay among the messages: they move as they are
            prefs(c).edit().putString(name, text(c, "disk")).commit()
            val old = place(c, 0).listFiles { _, n -> n.startsWith("map-") }
            place(c, MAPS).mkdirs()
            for (f in old ?: arrayOf()) f.renameTo(File(place(c, MAPS), f.name))
            return disk(c, id)
        }
        val key = Keys.random(32)
        prefs(c).edit().putString(name, sure { Base64.encodeToString(lock(key), Base64.NO_WRAP) }).commit()
        return Disk(place(c, id), key)
    }

    private fun empty(dir: File) {
        for (f in dir.listFiles() ?: arrayOf()) f.delete()
    }

    private fun wipe(c: Context, id: Int) {
        empty(place(c, id))
        val e = prefs(c).edit()
        for (k in prefs(c).all.keys) if (k.startsWith("plugin.$id.")) e.remove(k)
        e.remove(of("disk", id)).remove(of("family", id)).remove("camp.$id").remove("camp.ears.$id").remove("camp.pin.$id").remove("talk.$id").commit()
    }

    /** Before the first tribe: whatever an old or damaged one left behind goes. */
    @JvmStatic
    fun sweep(c: Context) {
        val e = prefs(c).edit().remove("camps")
        for (k in prefs(c).all.keys) if (listOf("camp.", "talk.", "plugin.", "family", "disk").any { k.startsWith(it) } && k != OWN) e.remove(k)
        e.commit()
        for (f in c.filesDir.listFiles() ?: arrayOf()) if (f.isDirectory && (f.name.startsWith("hearth") || f.name == "maps")) empty(f)
    }

    /** One tribe goes, and the others stay. */
    @JvmStatic
    fun forget(c: Context, id: Int) {
        wipe(c, id)
        camps(c, camps(c).filter { it != id })
    }

    /** Has anything been written down of our own walks and runs? */
    fun own(c: Context) = text(c, OWN).isNotEmpty()

    /** All but our own walks and runs, which are not of any tribe. Without any, the key in the secure hardware goes too. */
    @JvmStatic
    fun clear(c: Context) {
        sweep(c)
        val own = text(c, OWN)
        val e = prefs(c).edit().clear()
        if (own.isNotEmpty()) e.putString(OWN, own)
        e.commit()
        if (own.isNotEmpty()) return
        try {
            val s = KeyStore.getInstance("AndroidKeyStore")
            s.load(null)
            s.deleteEntry(NAME)
        } catch (e: GeneralSecurityException) {
            // The sealed copy above is gone already.
        } catch (e: IOException) {
            // The same.
        }
    }

    /** What the secure hardware of every phone can do. */
    private fun <T> sure(what: () -> T): T = try {
        what()
    } catch (e: GeneralSecurityException) {
        throw IllegalStateException(e)
    } catch (e: IOException) {
        throw IllegalStateException(e)
    }

    private fun lock(plain: ByteArray): ByteArray {
        val k = Cipher.getInstance("AES/GCM/NoPadding")
        k.init(Cipher.ENCRYPT_MODE, hardwareKey())
        val iv = k.iv
        val body = k.doFinal(plain)
        return ByteBuffer.allocate(iv.size + body.size).put(iv).put(body).array()
    }

    private fun unlock(all: ByteArray): ByteArray {
        val k = Cipher.getInstance("AES/GCM/NoPadding")
        k.init(Cipher.DECRYPT_MODE, hardwareKey(), GCMParameterSpec(128, all, 0, 12))
        return k.doFinal(all, 12, all.size - 12)
    }

    private fun hardwareKey(): SecretKey {
        val s = KeyStore.getInstance("AndroidKeyStore")
        s.load(null)
        (s.getKey(NAME, null) as SecretKey?)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return g.generateKey()
    }

    /** Of this Lumbre. */
    @JvmStatic
    @Suppress("DEPRECATION")
    fun version(c: Context): Int = try {
        c.packageManager.getPackageInfo(c.packageName, 0).versionCode
    } catch (e: PackageManager.NameNotFoundException) {
        0
    }
}
