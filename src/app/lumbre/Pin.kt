package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.abs

/** Where a message waits for whoever comes by, and how near one has to be. */
class Pin(@JvmField val id: Long, @JvmField val lat: Int, @JvmField val lon: Int, @JvmField val near: Int) { // near: metres. 0 if it no longer waits there
    @JvmField var time = 0L
    @JvmField var said = 0L // when it was last said to us. Only on this phone
    @JvmField val told = TreeMap<Long, Long>() // of our own: each phone that has to know, and the envelope that tells it, or 0 once it has it

    fun at() = intArrayOf(lat, lon)

    fun pack(): ByteArray = ByteBuffer.allocate(SIZE).putLong(id).putLong(time).putInt(lat).putInt(lon).putShort(near.toShort()).array()

    companion object {
        const val SIZE = 8 + 8 + 4 + 4 + 2
        const val AGAIN = 12 * 3_600_000L // whoever comes by every day hears it once a day
        const val OFTEN = 15_000L         // so often we look at where we are next to one
        const val SELDOM = 5 * 60_000L    // and far from all of them
        private const val FAST = 3        // metres in a second: somebody who runs

        /** What one can choose. */
        @JvmField
        val NEAR = intArrayOf(20, 50, 100, 300)

        /** Null if it makes no sense. */
        @JvmStatic
        fun read(b: ByteBuffer): Pin? {
            if (b.remaining() < SIZE) return null
            val id = b.getLong()
            val time = b.getLong()
            val p = Pin(id, b.getInt(), b.getInt(), b.getShort().toInt())
            p.time = time
            return if (abs(p.lat.toLong()) > 90_000_000 || abs(p.lon.toLong()) > 180_000_000 || p.near != 0 && p.near !in NEAR) null else p
        }

        /** Are we there? A position that may be wrong by more than that says nothing. */
        @JvmStatic
        fun there(p: Pin, at: IntArray, wrong: Int) = p.near > 0 && wrong <= maxOf(p.near, 30) && Spot.metres(at, p.at()) <= p.near

        /** In how long to look again at where we are, so as not to run past the nearest one. */
        @JvmStatic
        fun pace(pins: List<Pin>, at: IntArray): Long {
            val nearest = pins.minOfOrNull { Spot.metres(at, it.at()) - it.near } ?: return SELDOM
            return (nearest / FAST * 1000).toLong().coerceIn(OFTEN, SELDOM)
        }
    }
}
