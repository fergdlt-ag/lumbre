package app.lumbre

import java.nio.ByteBuffer

/**
 * Where the family meets on the internet, and how it moves somewhere else without anybody noticing. An admin's phone names
 * the new place. Until every phone has been there, all of them listen in both. Afterwards the old one stays as a spare,
 * for the day when the new one does not answer.
 *
 * @param number how often this family has moved
 * @param since when this phone heard of it
 */
class Server(@JvmField val number: Int, @JvmField val now: String, before: String, @JvmField var since: Long) {
    @JvmField val before = if (before == now) "" else before
    @JvmField var arrived = false // this phone has been there
    @JvmField var done = false    // everybody has. "before" is only a spare

    /** Of two decisions the later one counts, and of two made at once, the same one on every phone. */
    fun beats(o: Server) = number > o.number || number == o.number && now > o.now

    /** Where to be, all the time. */
    fun places(): List<String> {
        val all = arrayListOf(now)
        if (!done && before.isNotEmpty()) all.add(before)
        return all
    }

    /** Where to look when nobody answers. */
    fun spare() = if (done) before else ""

    /** For an envelope. */
    fun pack(): ByteArray {
        val a = now.toByteArray()
        val b = before.toByteArray()
        return ByteBuffer.allocate(6 + a.size + b.size).putInt(number).put(a.size.toByte()).put(a).put(b.size.toByte()).put(b).array()
    }

    fun toBytes(): ByteArray {
        val p = pack()
        return ByteBuffer.allocate(p.size + 10).put(p).putLong(since).put(if (arrived) 1 else 0).put(if (done) 1 else 0).array()
    }

    companion object {
        const val PATIENCE = 60 * Keys.DAY // a phone that has been silent for so long holds up nobody

        /** The places that Lumbre itself has proposed over time, the present one last. Families that never chose their own follow. */
        @JvmField val OURS = arrayOf("broker.hivemq.com:8883")

        /** Null if it makes no sense. */
        @JvmStatic
        fun unpack(b: ByteBuffer, now: Long): Server? {
            val n = b.getInt()
            val a = text(b)
            val c = text(b)
            val place = Regex(Keys.RELAY)
            return if (n < 0 || n > 1_000_000 || !a.matches(place) || c.isNotEmpty() && !c.matches(place)) null else Server(n, a, c, now)
        }

        private fun text(b: ByteBuffer): String {
            val t = ByteArray(b.get().toInt() and 255)
            if (t.size > b.remaining()) return "?"
            b.get(t)
            return String(t)
        }

        @JvmStatic
        fun fromBytes(raw: ByteArray): Server? {
            val b = ByteBuffer.wrap(raw)
            val s = unpack(b, 0) ?: return null
            s.since = b.getLong()
            s.arrived = b.get().toInt() == 1
            s.done = b.get().toInt() == 1
            return s
        }
    }
}
