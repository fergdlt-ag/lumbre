package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.max

/**
 * Who is who. A person belongs to the tribe, not to a phone: when Luna changes phones, an admin says
 * "Luna is now here", and she is still Luna. Only the word of an admin changes this list.
 */
class Tribe {
    class Person {
        @JvmField var id = 0
        @JvmField var `when` = 0     // the date of the last admin decision about this person
        @JvmField var animal = 0
        @JvmField var device = 0L    // the phone that speaks for this person now
        @JvmField var admin = false
        @JvmField var gone = false
        @JvmField var name = ""
        @JvmField var seen = 0L      // not part of the list, just what we notice. 0 after a goodbye
        @JvmField var heard = 0L     // the last sign of life, whatever it was
        @JvmField var ears = false   // they are listening: what we say sounds there at once
        @JvmField var told = 0L      // when they said so, by their clock
        @JvmField var server = 0     // the family's latest meeting place where they have been

        fun awake(now: Long) = now - seen < 30 * 60_000
    }

    private val all = TreeMap<Int, Person>()

    fun get(id: Int): Person? = all[id]

    fun byDevice(device: Long): Person? = all.values.firstOrNull { it.device == device && !it.gone }

    /** Everybody in the tribe today. */
    fun people(): MutableList<Person> = all.values.filterTo(ArrayList()) { !it.gone }

    /** Takes in one decision. The latest one about each person wins, on every phone alike. */
    fun merge(n: Person, now: Long): Int {
        val o = all[n.id]
        if (n.`when` > now / 1000 + 86_400) return SAME // from an impossible future
        if (o != null && (n.`when` < o.`when` || n.`when` == o.`when` && n.device <= o.device)) return SAME
        if (o != null) {
            val same = n.device == o.device
            n.seen = if (same) o.seen else 0
            n.heard = if (same) o.heard else 0
            n.ears = same && o.ears
            n.told = if (same) o.told else 0
            n.server = if (same) o.server else 0
            if (o.name.isNotEmpty()) { // names come fresh from their owners
                n.name = o.name
                n.animal = o.animal
            }
        }
        all[n.id] = n
        if (n.gone) return if (o == null || o.gone) SAME else LEFT
        if (o == null || o.gone) return JOINED
        return if (o.device != n.device) MOVED else OTHER
    }

    /** A copy to change and merge back, dated so that it wins. */
    fun draft(id: Int, now: Long): Person {
        val o = all[id]
        val n = Person()
        n.id = id
        n.`when` = (now / 1000).toInt()
        if (o != null) {
            n.`when` = max(n.`when`, o.`when` + 1)
            n.device = o.device
            n.admin = o.admin
            n.gone = o.gone
            n.animal = o.animal
            n.name = o.name
        }
        return n
    }

    /** Equal on two phones only if both hold the same decisions. */
    fun fingerprint(): Int {
        var h = 1
        for (p in all.values) h = 31 * h + longArrayOf(p.id.toLong(), p.device, p.`when`.toLong(), if (p.admin) 1 else 0, if (p.gone) 1 else 0).contentHashCode()
        return h
    }

    fun toBytes(): ByteArray {
        val b = ByteBuffer.allocate(all.size * ENTRY)
        for (p in all.values) b.putInt(p.id).putLong(p.device).putInt(p.`when`)
            .put(((if (p.admin) 1 else 0) or (if (p.gone) 2 else 0)).toByte()).put(p.animal.toByte()).put(p.name.toByteArray().copyOf(Packet.NAME))
        return b.array()
    }

    companion object {
        const val ENTRY = 4 + 8 + 4 + 1 + 1 + Packet.NAME // 42 bytes
        const val SAME = 0
        const val JOINED = 1
        const val MOVED = 2
        const val LEFT = 3
        const val OTHER = 4

        /** The first phone gives a person their number for life. */
        @JvmStatic
        fun number(device: Long): Int {
            val n = (device ushr 32).toInt()
            return if (n == 0) 1 else n
        }

        @JvmStatic
        fun read(raw: ByteArray): MutableList<Person> {
            val out = ArrayList<Person>()
            val b = ByteBuffer.wrap(raw)
            while (b.remaining() >= ENTRY) {
                val p = Person()
                p.id = b.getInt()
                p.device = b.getLong()
                p.`when` = b.getInt()
                val f = b.get().toInt()
                p.admin = f and 1 != 0
                p.gone = f and 2 != 0
                p.animal = b.get().toInt() and 255
                val name = ByteArray(Packet.NAME)
                b.get(name)
                p.name = Note.clean(name)
                if (p.id != 0) out.add(p) // zeros are padding
            }
            return out
        }
    }
}
