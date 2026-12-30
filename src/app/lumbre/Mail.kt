package app.lumbre

import java.nio.ByteBuffer

/**
 * Envelopes on their way. Every phone carries those of the others until they arrive, for up to a month.
 * Each "hello" describes what a phone has in 300 bytes, as a Bloom filter with fresh salt every time:
 * it may now and then claim an envelope too many, but the next hello will not repeat the same mistake.
 */
class Mail(private val me: Long) {
    private val all = ArrayList<Note>()
    private val done = LinkedHashMap<Long, ByteArray>() // do not take them back. With the proof that they arrived, or zeros

    fun all(): MutableList<Note> = ArrayList(all)

    /** True if it is new here. */
    fun add(n: Note, now: Long, stranger: Boolean): Boolean {
        n.heard = now
        all.firstOrNull { it.id == n.id }?.let {
            it.heard = now
            return false
        }
        if (done.containsKey(n.id) || n.time > now + Keys.SKEW || n.time < now - KEEP) return false
        all.removeIf { it.time < now - KEEP }
        var read = 0
        var shut = 0
        var carried = 0
        for (o in all) if (o.to == me) {
            if (o.opened) read++
            else shut++
        } else if (o.from != me) carried++
        if (n.to == me && shut >= (if (stranger) STRANGE else SHUT)) return false // it can come again when there is room
        all.add(n)
        if (read >= MINE) drop(true)
        if (carried >= MOST) drop(false)
        return true
    }

    private fun drop(mine: Boolean) {
        all.firstOrNull { if (mine) it.to == me && it.opened else it.to != me && it.from != me && !it.door }?.let { done(it, it.proof) }
    }

    /** How many envelopes of ours are under way to this phone. */
    fun pending(device: Long) = all.count { it.from == me && it.to == device }

    fun done(n: Note, proof: ByteArray) {
        all.remove(n)
        done[n.id] = proof
        if (done.size > 4000) done.remove(done.keys.first())
    }

    /** The proof that this envelope arrived, or null if we have none. */
    fun proof(id: Long): ByteArray? {
        val n = all.firstOrNull { it.id == id }
        if (n != null) return if (n.opened) n.proof else null
        return done[id]?.takeUnless { it.contentEquals(ByteArray(16)) }
    }

    fun describe(): ByteArray {
        val b = Keys.random(4).copyOf(Packet.CHUNK)
        for (n in all) for (k in 0 until 4) {
            val i = bit(b, n.id, k)
            b[4 + i / 8] = (b[4 + i / 8].toInt() or (1 shl i % 8)).toByte()
        }
        return b
    }

    fun toBytes(): ByteArray {
        val b = ByteBuffer.allocate(4 + all.size * (Packet.CHUNK + 25) + done.size * 24).putInt(all.size)
        for (n in all) b.put(n.pack()).putLong(n.item).put(if (n.opened) 1 else 0).put(n.proof)
        for ((id, proof) in done) b.putLong(id).put(proof)
        return b.array()
    }

    fun fromBytes(raw: ByteArray?) {
        if (raw == null) return
        val b = ByteBuffer.wrap(raw)
        repeat(b.getInt()) {
            val one = ByteArray(Packet.CHUNK)
            b.get(one)
            val n = Note.unpack(one)
            n.item = b.getLong()
            n.opened = b.get().toInt() == 1
            b.get(n.proof)
            all.add(n)
        }
        while (b.hasRemaining()) {
            val id = b.getLong()
            val proof = ByteArray(16)
            b.get(proof)
            done[id] = proof
        }
    }

    companion object {
        const val KEEP = 30 * Keys.DAY
        private const val BITS = (Packet.CHUNK - 4) * 8
        private const val MOST = 1000
        private const val MINE = 100
        private const val SHUT = 300
        private const val STRANGE = 50
        const val EACH = 300 // envelopes of ours under way to one phone. The rest wait their turn

        @JvmStatic
        fun has(b: ByteArray, id: Long) = (0 until 4).all { k ->
            val i = bit(b, id, k)
            (b[4 + i / 8].toInt() shr (i % 8)) and 1 != 0
        }

        private fun bit(salt: ByteArray, id: Long, k: Int): Int {
            var x = id xor ((ByteBuffer.wrap(salt).getInt().toLong() and 0xffffffffL) * 0x9E3779B97F4A7C15uL.toLong() + k * 0xC2B2AE3D27D4EB4FuL.toLong())
            x = (x xor (x ushr 31)) * 0xBF58476D1CE4E5B9uL.toLong()
            x = (x xor (x ushr 27)) * 0x94D049BB133111EBuL.toLong()
            return (((x xor (x ushr 31)) ushr 1) % BITS).toInt()
        }
    }
}
