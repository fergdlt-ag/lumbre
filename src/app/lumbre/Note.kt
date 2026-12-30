package app.lumbre

import java.nio.ByteBuffer
import java.security.MessageDigest

/** An envelope from one phone to one other. It fits in a single packet, so any phone can carry it, but only one can open it. */
class Note {
    @JvmField var id = 0L       // the fingerprint of all the rest, so nobody can pass off another envelope as this one
    @JvmField var salt = 0L
    @JvmField var from = 0L
    @JvmField var to = 0L
    @JvmField var time = 0L
    @JvmField var door = false  // brings a new family key or bad news: it may also travel under an older key
    @JvmField var lock = ByteArray(16) // whoever shows what fits in here has opened the envelope
    @JvmField var sealed = ByteArray(SEALED)

    // Only on this phone:
    @JvmField var item = 0L     // the message it carries, if it is ours
    @JvmField var heard = 0L    // when it was last in the air
    @JvmField var claims = 0    // how often its owner seemed to have it
    @JvmField var opened = false
    @JvmField var proof = ByteArray(16) // what fits in the lock, once we know it

    fun pack(): ByteArray =
        ByteBuffer.allocate(Packet.CHUNK).put(if (door) 1 else 0).putLong(salt).putLong(from).putLong(to).putLong(time).put(lock).put(sealed).array()

    fun named(): Note {
        id = ByteBuffer.wrap(Kem.sha3(256, pack())).getLong()
        return this
    }

    fun fits(key: ByteArray) = MessageDigest.isEqual(lock(key), lock)

    /** Names this envelope, and nothing else, for its own key. */
    fun about(): ByteArray = ByteBuffer.allocate(34).put('n'.code.toByte()).put(if (door) 1 else 0).putLong(from).putLong(to).putLong(salt).putLong(time).array()

    companion object {
        const val INSIDE = 232
        const val SEALED = INSIDE + 16

        @JvmStatic
        fun unpack(raw: ByteArray): Note {
            val b = ByteBuffer.wrap(raw)
            val n = Note()
            n.door = b.get().toInt() == 1
            n.salt = b.getLong()
            n.from = b.getLong()
            n.to = b.getLong()
            n.time = b.getLong()
            b.get(n.lock).get(n.sealed)
            return n.named()
        }

        @JvmStatic
        fun lock(proof: ByteArray): ByteArray = Kem.sha3(256, proof).copyOf(16)

        @JvmStatic
        fun clean(text: ByteArray): String = String(text).replace(Regex("[\\p{Cc}&&[^\n]]"), "")

        /** Cuts a long text into pieces that fit, at a space where possible. */
        @JvmStatic
        fun split(text: String, most: Int): List<String> {
            val out = ArrayList<String>()
            var s = text.trim { it <= ' ' }
            while (s.isNotEmpty()) {
                var piece = s
                while (piece.toByteArray().size > most) piece = piece.substring(0, piece.offsetByCodePoints(piece.length, -1))
                val space = piece.lastIndexOf(' ')
                if (piece.length < s.length && space > piece.length / 2) piece = piece.substring(0, space)
                out.add(piece.trim { it <= ' ' })
                s = s.substring(piece.length).trim { it <= ' ' }
            }
            return out
        }
    }
}
