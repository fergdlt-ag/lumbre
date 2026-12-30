package app.lumbre

import java.nio.ByteBuffer

/**
 * Something at home that says how it is: a sensor, an oven. One phone stays near it and speaks for it.
 *
 * @param host whose phone speaks for it
 */
class Thing(@JvmField val id: Long, @JvmField val host: Int, @JvmField var name: String) {
    @JvmField var time = 0L
    @JvmField var says: MutableMap<Int, Int> = LinkedHashMap()

    /** There is so much radon that one should open the windows. */
    fun alarm() = (says[RADON] ?: 0) >= TOO_MUCH

    fun copy(): Thing {
        val t = Thing(id, host, name)
        t.time = time
        t.says = LinkedHashMap(says)
        return t
    }

    fun pack(): ByteArray {
        val n = name.toByteArray()
        val b = ByteBuffer.allocate(8 + 8 + 1 + n.size + 1 + 5 * says.size).putLong(id).putLong(time).put(n.size.toByte()).put(n).put(says.size.toByte())
        for ((what, value) in says) b.put(what.toByte()).putInt(value)
        return b.array()
    }

    companion object {
        // What can be said, in hundredths. Never used twice. A version that does not know one leaves it out.
        const val TEMPERATURE = 1
        const val HUMIDITY = 2
        const val RADON = 3
        const val RADON_LONG = 4
        const val CO2 = 5
        const val VOC = 6
        const val PRESSURE = 7
        const val KNOWN = 8

        const val NAME = 32
        const val SAYS = 12
        const val TOO_MUCH = 300_00 // Bq/m³ of radon: the most that Spain and Switzerland want at home

        /** Null if it is rubbish. */
        @JvmStatic
        fun read(b: ByteBuffer, host: Int): Thing? {
            if (b.remaining() < 18) return null
            val id = b.getLong()
            val time = b.getLong()
            val size = b.get().toInt() and 255
            if (size > NAME || b.remaining() < size + 1) return null
            val raw = ByteArray(size)
            b.get(raw)
            val name = Note.clean(raw).trim { it <= ' ' }
            val n = b.get().toInt() and 255
            if (name.isEmpty() || n > SAYS || b.remaining() < 5 * n) return null
            val t = Thing(id, host, name)
            t.time = time
            repeat(n) {
                val what = b.get().toInt() and 255
                val value = b.getInt()
                if (what > 0 && what < KNOWN) t.says[what] = value
            }
            return t
        }
    }
}
