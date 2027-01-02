package app.lumbre

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.util.Arrays
import java.util.TreeMap
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

/**
 * Private conversations: a separate key for every two people, which the rest of the family cannot work out.
 *
 * Each phone has its own ML-KEM key pair, and its number in the family is the fingerprint of the public half.
 * Each of the two phones makes a secret that only the other can open. The conversation key mixes both secrets,
 * so whoever holds it must own one of the two phones. That also proves who wrote. The key counts only when the other
 * phone has proved that it holds the same one; until then both keep asking, so a forged or lost piece does no lasting harm.
 * All of this travels inside the family's own encryption: outsiders would have to break both.
 */
class Peers(saved: ByteArray?) {
    private class Peer {
        var pub = ByteArray(0)
        var theirHalf = ByteArray(0)
        var theirSecret = ByteArray(0)
        var myHalf: ByteArray? = null
        var mySecret: ByteArray? = null
        var key: ByteArray? = null
        var proven = false
        var told = 0L
    }

    @JvmField val me: Long
    private val seed: ByteArray
    private val pub: ByteArray
    private val all = TreeMap<Long, Peer>()
    private val arriving = HashMap<String, Array<ByteArray?>>()
    private var toldKey = 0L
    private var dirty = saved == null

    init {
        val b = if (saved == null) null else ByteBuffer.wrap(saved)
        seed = if (b == null) Keys.random(Kem.SEED) else take(b)
        pub = Kem.publicKey(seed)
        me = id(pub)
        while (b != null && b.hasRemaining()) {
            val p = peer(b.getLong())
            p.pub = take(b)
            p.theirHalf = take(b)
            p.theirSecret = take(b)
            p.proven = b.get().toInt() == 1
        }
    }

    /** Everything worth keeping if something changed, or null. */
    @Synchronized
    fun changes(): ByteArray? {
        if (!dirty) return null
        dirty = false
        val b = ByteBuffer.allocate(2 + seed.size + all.size * (8 + 3 * 2 + 2 * Kem.PUBLIC + 32 + 1))
        put(b, seed)
        for ((id, p) in all) {
            b.putLong(id)
            for (x in arrayOf(p.pub, p.theirHalf, p.theirSecret)) put(b, x)
            b.put(if (p.proven) 1 else 0)
        }
        return b.array().copyOf(b.position())
    }

    private fun put(b: ByteBuffer, x: ByteArray) {
        b.putShort(x.size.toShort()).put(x)
    }

    private fun take(b: ByteBuffer): ByteArray {
        val x = ByteArray(b.getShort().toInt())
        b.get(x)
        return x
    }

    private fun peer(id: Long) = all.getOrPut(id) { Peer() }

    // ---------------------------------------------------------------- getting acquainted

    /** What to ask of a member we have just heard. Nothing, once they have proved that we share a key. */
    @Synchronized
    fun ask(id: Long): List<ByteArray> {
        if (id == me) return emptyList()
        val p = peer(id)
        if (p.proven) return emptyList()
        val key = key(p, id)
        val what = if (p.pub.isEmpty()) ASK_KEY else if (key == null) ASK_HALF else ASK_PROOF
        return listOf(piece(what, 0, id, 0, if (key == null) ByteArray(0) else prove(key, me)))
    }

    /** Takes in one piece of the exchange and returns the pieces to answer with. */
    @Synchronized
    fun hear(raw: ByteArray, now: Long): List<ByteArray> {
        val b = ByteBuffer.wrap(raw)
        val kind = b.get().toInt()
        val index = b.get().toInt()
        val from = b.getLong()
        val to = b.getLong()
        val tag = b.getLong()
        if (from == me || to != me && to != 0L) return emptyList()
        if (!all.containsKey(from) && all.size >= 64) return emptyList()
        val p = peer(from)
        if (kind == ASK_KEY) { // everybody hears the answer, so do not repeat it for each one who asks
            if (now - toldKey < 1500) return emptyList()
            toldKey = now
            return cut(KEY, 0, pub)
        }
        if (kind == ASK_HALF) {
            if (p.pub.isEmpty()) return ask(from)
            if (now - p.told < 1000) return emptyList()
            p.told = now
            return cut(HALF, from, half(p))
        }
        if (kind == PROOF || kind == ASK_PROOF) {
            val key = key(p, from)
            if (key != null && !p.proven && MessageDigest.isEqual(prove(key, from), Arrays.copyOfRange(raw, HEAD, HEAD + 32))) {
                p.proven = true
                dirty = true
            }
            if (p.proven) return if (kind == PROOF) emptyList() else listOf(piece(PROOF, 0, from, 0, prove(key!!, me)))
            // One of us holds a wrong half. We ask for theirs again, and hand them ours.
            if (p.pub.isEmpty() || now - p.told < 1000) return ask(from)
            p.told = now
            return cut(HALF, from, half(p)) + piece(ASK_HALF, 0, from, 0, ByteArray(0))
        }
        if (kind != KEY && kind != HALF || index < 0 || index >= PIECES) return emptyList()
        if (raw.size != Packet.CHUNK || (if (kind == KEY) p.pub.isNotEmpty() else p.proven || p.pub.isEmpty())) return emptyList()
        if (arriving.size > 64) arriving.clear()
        val name = "$kind $from $tag"
        val parts = arriving.getOrPut(name) { arrayOfNulls(PIECES) }
        parts[index] = raw.copyOfRange(HEAD, raw.size)
        val whole = ByteBuffer.allocate(PIECES * PIECE)
        for (x in parts) whole.put(x ?: return emptyList())
        arriving.remove(name)
        val made = whole.array().copyOf(Kem.PUBLIC) // a half is as long as a key
        if (id(made) != tag) return emptyList()
        if (kind == KEY) {
            if (tag != from || !Kem.valid(made)) return emptyList() // a number belongs to one key only
            p.pub = made
        } else {
            if (made.contentEquals(p.theirHalf)) return emptyList()
            p.theirHalf = made // nothing is proven yet, so the latest one counts
            p.theirSecret = Kem.unwrap(seed, made)
            p.key = null
        }
        dirty = true
        return ask(from)
    }

    /** Our half for this phone. Always the same one, so that nothing is lost if we stop before writing it down. */
    private fun half(p: Peer): ByteArray {
        p.myHalf?.let { return it }
        val (secret, half) = Kem.wrap(p.pub, Keys.hmac(seed, p.pub))
        p.mySecret = secret
        p.myHalf = half
        return half
    }

    private fun prove(key: ByteArray, who: Long) = Keys.hmac(key, ByteBuffer.allocate(13).put("proof".toByteArray()).putLong(who).array())

    private fun cut(kind: Int, to: Long, whole: ByteArray) =
        List(PIECES) { piece(kind, it, to, id(whole), whole.copyOfRange(it * PIECE, min(whole.size, (it + 1) * PIECE))) }

    private fun piece(kind: Int, index: Int, to: Long, tag: Long, data: ByteArray): ByteArray =
        ByteBuffer.allocate(Packet.CHUNK).put(kind.toByte()).put(index.toByte()).putLong(me).putLong(to).putLong(tag).put(data).array()

    // ---------------------------------------------------------------- talking in private

    /** The other phone has proved that it has the same key. */
    @Synchronized
    fun ready(id: Long) = all[id]?.proven == true

    private fun key(p: Peer, id: Long): ByteArray? {
        if (p.pub.isEmpty() || p.theirSecret.isEmpty()) return null
        p.key?.let { return it }
        val myHalf = half(p)
        val mySecret = p.mySecret!!
        val first = me < id // both phones must mix in the same order
        val secret = if (first) mySecret + p.theirSecret else p.theirSecret + mySecret
        val about = if (first) Kem.sha3(256, pub, p.pub, myHalf, p.theirHalf) else Kem.sha3(256, p.pub, pub, p.theirHalf, myHalf)
        return Keys.hmac(secret, about).also { p.key = it }
    }

    private fun key(with: Long): ByteArray? = if (ready(with)) key(all.getValue(with), with) else null

    /**
     * Seals or opens something for one person. "About" names the item and must never repeat:
     * every item gets its own key, so the nonce can stay at zero. Returns null if it is not genuine.
     */
    @Synchronized
    fun crypt(seal: Boolean, with: Long, about: ByteArray, data: ByteArray): ByteArray? {
        val key = key(with) ?: return null
        try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(if (seal) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(Keys.hmac(key, about), "AES"), GCMParameterSpec(128, ByteArray(12)))
            return c.doFinal(data)
        } catch (e: AEADBadTagException) {
            return null
        } catch (e: GeneralSecurityException) {
            throw IllegalStateException(e)
        }
    }

    /** What only the two of us can know about this envelope. Shown by whoever opened it, to say that it arrived. */
    @Synchronized
    fun proof(with: Long, about: ByteArray): ByteArray? {
        val key = key(with) ?: return null
        return Keys.hmac(Keys.hmac(key, about), "opened".toByteArray()).copyOf(16)
    }

    /** What only these two phones know about one call. "About" says which, and who calls. */
    @Synchronized
    fun call(with: Long, about: ByteArray): ByteArray? = key(with)?.let { key -> Keys.hmac(Keys.hmac(key, about), "call".toByteArray()) }

    /** Thirty digits that match on both phones only if nobody stands in between. */
    @Synchronized
    fun code(id: Long): String? {
        val p = all[id]
        if (p == null || p.pub.isEmpty()) return null
        val h = ByteBuffer.wrap(if (me < id) Kem.sha3(256, pub, p.pub) else Kem.sha3(256, p.pub, pub))
        val s = StringBuilder()
        for (i in 0 until 6) s.append(if (i == 0) "" else if (i == 3) "\n" else "  ").append(String.format("%05d", (h.getInt() and 0x7fffffff) % 100000))
        return s.toString()
    }

    companion object {
        private const val ASK_KEY = 0
        private const val ASK_HALF = 1
        private const val KEY = 2
        private const val HALF = 3
        private const val ASK_PROOF = 4
        private const val PROOF = 5
        private const val HEAD = 1 + 1 + 8 + 8 + 8
        private const val PIECE = Packet.CHUNK - HEAD
        private const val PIECES = (Kem.PUBLIC + PIECE - 1) / PIECE

        @JvmStatic
        fun id(pub: ByteArray) = ByteBuffer.wrap(Kem.sha3(256, pub)).getLong() or 1
    }
}
