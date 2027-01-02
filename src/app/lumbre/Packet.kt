package app.lumbre

import java.nio.ByteBuffer

/**
 * What one phone says to the others. Every packet has the same size, so its length reveals nothing,
 * except the pieces of photos and videos, which are larger and all alike.
 */
class Packet {
    @JvmField var type = 0
    @JvmField var animal = 0
    @JvmField var offline = false // the sender has no internet: whoever does, please pass it on
    @JvmField var time = 0L
    @JvmField var member = 0L
    @JvmField var voice = ByteArray(16)    // which spoken message this is a piece of
    @JvmField var n = 0                    // which piece, or how many there were. In a hello, a fingerprint of the tribe
    @JvmField var tag = ByteArray(TAG)     // proof that the piece is genuine
    @JvmField var name = ""
    @JvmField var audio = ByteArray(CHUNK) // sealed for its listeners. Or a note, or what a phone already has

    @JvmField var near = false             // not sent: whoever asked has no internet, so use Wi-Fi and Bluetooth

    // Filled in by Keys.open(): where this packet sits in its stream.
    @JvmField var stream: ByteArray? = null
    @JvmField var seq = 0
    @JvmField var day = 0

    fun big() = audio.size == BIG

    fun pack(): ByteArray = ByteBuffer.allocate(SIZE - CHUNK + audio.size).put((if (offline) type or OFFLINE else type).toByte()).putLong(time).putLong(member).put(animal.toByte())
        .put(name.toByteArray().copyOf(NAME)).put(voice).putInt(n).put(tag).put(audio).array()

    companion object {
        const val HELLO = 0
        const val TALK = 1
        const val OVER = 2
        const val BYE = 3
        const val NOTE = 4
        const val KEY = 5
        const val WANT = 6
        const val DIRECT = 7
        const val GOT = 8
        const val PIECE = 9
        const val HERE = 10 // never takes the internet, and nobody passes it on: see Roads.near
        const val CALL = 11 // for one phone and for now: who rings, and the keys of a call. Older versions do not know it
        private const val OFFLINE = 64
        const val NAME = 24
        const val CHUNK = 305
        const val TAG = 16
        const val SIZE = 1 + 8 + 8 + 1 + NAME + 16 + 4 + TAG + CHUNK
        const val BIG = 1184
        const val SIZE_BIG = SIZE - CHUNK + BIG // still fits in one Wi-Fi packet

        @JvmStatic
        fun unpack(raw: ByteArray): Packet? {
            if (raw.size != SIZE && raw.size != SIZE_BIG) return null
            val b = ByteBuffer.wrap(raw)
            val p = Packet()
            p.audio = ByteArray(raw.size - SIZE + CHUNK)
            val t = b.get().toInt()
            p.type = t and OFFLINE.inv()
            p.offline = t and OFFLINE != 0
            if (p.type < HELLO || p.type > CALL || p.big() != (p.type == PIECE)) return null // only pieces of photos are large
            p.time = b.getLong()
            p.member = b.getLong()
            p.animal = b.get().toInt() and 0xff
            val name = ByteArray(NAME)
            b.get(name).get(p.voice)
            p.n = b.getInt()
            b.get(p.tag).get(p.audio)
            p.name = String(name).replace(Regex("\\p{Cc}"), "")
            return p
        }

        /** Longest beginning of a name that fits, never cutting a letter in half. */
        @JvmStatic
        fun fit(name: String): String {
            var s = name.trim { it <= ' ' }
            while (s.toByteArray().size > NAME) s = s.substring(0, s.offsetByCodePoints(s.length, -1))
            return s
        }
    }
}
