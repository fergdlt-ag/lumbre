package app.lumbre

import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.BitSet

/**
 * Recordings, photos and videos, in pieces. They stay sealed as they came through the air: the key is in the message,
 * so a phone can keep a recording for others without being able to play it.
 */
class Voices(private val disk: Disk, private val prefix: String, piece: Int, private val most: Int) {
    private val piece = piece + Packet.TAG

    class Clip {
        @JvmField val have = BitSet()
        @JvmField var end = -1 // how many pieces there are, once we know
        @JvmField var heard = 0L
        @JvmField var seal: ByteArray? = null // how many pieces there are and the fingerprint of them all, in the author's own word. Null if we have not heard it

        fun whole() = end >= 0 && have.nextClearBit(0) >= end
    }

    private val clips = HashMap<String, Clip>()

    private fun file(voice: ByteArray) = disk.file(prefix + name(voice))

    private fun at(n: Int) = 4 + n.toLong() * piece

    fun clip(voice: ByteArray): Clip {
        val name = name(voice)
        clips[name]?.let { return it }
        val c = Clip()
        clips[name] = c
        c.seal = disk.load("seal-$prefix$name")
        if (file(voice).exists()) try {
            RandomAccessFile(file(voice), "r").use { f ->
                c.end = f.readInt() - 1
                val one = ByteArray(piece)
                val none = ByteArray(piece)
                var i = 0
                while (f.filePointer + piece <= f.length()) {
                    f.readFully(one)
                    if (!one.contentEquals(none)) c.have.set(i)
                    i++
                }
            }
        } catch (e: IOException) {
            c.end = -1
        }
        return c
    }

    fun put(voice: ByteArray, n: Int, sealed: ByteArray, now: Long): Boolean {
        if (n < 0 || n >= most) return false
        val c = clip(voice)
        c.heard = now
        if (c.have.get(n) || !write(voice, at(n), sealed)) return false
        c.have.set(n)
        return true
    }

    fun end(voice: ByteArray, n: Int) {
        val c = clip(voice)
        val seal = c.seal
        if (n < 0 || n > most || c.end == n || seal != null && n != ByteBuffer.wrap(seal).getInt()) return
        c.end = n
        write(voice, 0, byteArrayOf(0, 0, ((n + 1) shr 8).toByte(), (n + 1).toByte()))
    }

    private fun write(voice: ByteArray, at: Long, data: ByteArray): Boolean = try {
        RandomAccessFile(file(voice), "rw").use { f ->
            f.seek(at)
            f.write(data)
        }
        true
    } catch (e: IOException) {
        false // no room left
    }

    fun get(voice: ByteArray, n: Int): ByteArray? {
        if (!clip(voice).have.get(n)) return null
        return try {
            RandomAccessFile(file(voice), "r").use { f ->
                f.seek(at(n))
                val b = ByteArray(piece)
                f.readFully(b)
                b
            }
        } catch (e: IOException) {
            null
        }
    }

    /** The number of pieces and the fingerprint of them all, just as they travel. Null if one is missing. */
    fun print(voice: ByteArray, count: Int): ByteArray? {
        if (count < 1 || count > most || clip(voice).have.nextClearBit(0) < count) return null
        return try {
            RandomAccessFile(file(voice), "r").use { f ->
                val d = MessageDigest.getInstance("SHA-256")
                val one = ByteArray(piece)
                f.seek(4)
                repeat(count) {
                    f.readFully(one)
                    d.update(one)
                }
                ByteBuffer.allocate(SEAL).putInt(count).put(d.digest()).array()
            }
        } catch (e: IOException) {
            null
        } catch (e: GeneralSecurityException) {
            null // without a fingerprint there is no seal, but the recording is as good as before
        }
    }

    fun seal(voice: ByteArray, seal: ByteArray) {
        clip(voice).seal = seal
        disk.save("seal-" + prefix + name(voice), seal)
        end(voice, ByteBuffer.wrap(seal).getInt())
    }

    /** Are all the pieces here, and yet not the author's? */
    fun spoilt(voice: ByteArray): Boolean {
        val c = clip(voice)
        return c.seal != null && c.whole() && !c.seal.contentEquals(print(voice, c.end))
    }

    /** Throws the pieces away, so that they come again. What the author said about them stays. */
    fun again(voice: ByteArray) {
        val seal = clip(voice).seal!!
        delete(voice)
        seal(voice, seal)
    }

    /** Forgets one piece, so that it can come again. */
    fun drop(voice: ByteArray, n: Int) {
        if (write(voice, at(n), ByteArray(piece))) clip(voice).have.clear(n)
    }

    fun delete(voice: ByteArray) = delete(name(voice))

    fun delete(name: String) {
        clips.remove(name)
        disk.file(prefix + name).delete()
        disk.file("seal-$prefix$name").delete()
    }

    /** The names of all recordings, the oldest first. */
    fun oldest(): Array<String> =
        disk.names(prefix).map { it to disk.file(it).lastModified() }.sortedBy { it.second }.map { it.first.substring(prefix.length) }.toTypedArray()

    fun forgetOld(now: Long, except: Set<String>) {
        for (n in disk.names(prefix)) if (disk.file(n).lastModified() < now - KEEP && n.substring(prefix.length) !in except) delete(n.substring(prefix.length))
    }

    companion object {
        const val SEAL = 4 + 32
        const val KEEP = 30 * Keys.DAY // voices and videos stay for a month; photos until somebody deletes them

        @JvmStatic
        fun name(voice: ByteArray) = voice.joinToString("") { String.format("%02x", it) }
    }
}
