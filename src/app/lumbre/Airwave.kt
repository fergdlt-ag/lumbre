package app.lumbre

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the air sensors of Airthings say, as the maker publishes it for its own library. Only reading, nothing of Android. */
object Airwave {
    const val MAKER = 820
    const val PLUS = 2930 // the serial number begins with the model
    const val RADON = 2950
    const val MINI = 2920
    const val VALUES = "-ade7-11e4-89d3-123b93f75cba" // the end of all their names

    private fun little(b: ByteArray) = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)

    private fun model(serial: Long) = (serial / 1_000_000).toInt()

    /** The number under its lid, or 0 if it is not one that we can read. */
    @JvmStatic
    fun serial(shown: ByteArray?): Long {
        if (shown == null || shown.size < 4) return 0
        val n = little(shown).getInt().toLong() and 0xFFFFFFFFL
        return if (where(n) == null) 0 else n
    }

    /** It speaks only with another one of the same maker, and not with us. */
    @JvmStatic
    fun busy(shown: ByteArray?): Boolean {
        val n = serial(shown)
        if (shown == null || n == 0L || model(n) == MINI || shown.size < 6) return false
        val flags = u(little(shown), 4)
        return flags != 0x5AA5 && flags and (1 shl 12) != 0
    }

    /** Under which name it keeps its values. */
    @JvmStatic
    fun where(serial: Long): String? = if (serial !in 1_000_000_000L..9_999_999_999L) null else when (model(serial)) {
        PLUS -> "b42e2a68$VALUES"
        RADON -> "b42e4dcc$VALUES"
        MINI -> "b42e3b98$VALUES"
        else -> null
    }

    /** Everything in hundredths. What the sensor does not know yet, after new batteries for example, is not there. */
    @JvmStatic
    fun read(serial: Long, v: ByteArray?): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        if (v == null || where(serial) == null || v.size != 20) return out
        val b = little(v)
        if (model(serial) == MINI) {
            put(out, Thing.TEMPERATURE, u(b, 2) - 273_15, -40_00, 100_00)
            put(out, Thing.HUMIDITY, u(b, 6), 0, 100_00)
            put(out, Thing.PRESSURE, u(b, 4) * 2, 0, 1310_00)
            put(out, Thing.VOC, u(b, 8) * 100, 0, 65534_00)
            return out
        }
        put(out, Thing.RADON, u(b, 4) * 100, 0, 16383_00)
        put(out, Thing.RADON_LONG, u(b, 6) * 100, 0, 16383_00)
        val wet = (v[1].toInt() and 255) * 50
        put(out, Thing.HUMIDITY, wet, 0, 100_00)
        if (wet <= 100_00 && u(b, 8) != 0xFFFF) put(out, Thing.TEMPERATURE, b.getShort(8).toInt(), -40_00, 100_00)
        if (model(serial) == RADON) return out
        put(out, Thing.CO2, u(b, 12) * 100, 0, 65534_00)
        put(out, Thing.VOC, u(b, 14) * 100, 0, 65534_00)
        put(out, Thing.PRESSURE, u(b, 10) * 2, 0, 1310_00)
        return out
    }

    private fun u(b: ByteBuffer, at: Int) = b.getShort(at).toInt() and 0xFFFF

    private fun put(out: MutableMap<Int, Int>, what: Int, value: Int, least: Int, most: Int) {
        if (value in least..most) out[what] = value
    }
}
