package app.lumbre

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sinh

/** The world as web maps draw it: a square from 0 to 1, x to the east and y to the south, cut into 2^zoom tiles each way. */
object Globe {
    const val LOW = 5 // the sheets we ask for
    const val HIGH = 17
    const val NEAR = 15 // and the most detailed one that we keep for a whole area

    @JvmStatic
    fun x(lon: Double) = (lon + 180) / 360

    @JvmStatic
    fun y(lat: Double): Double {
        val s = sin(Math.toRadians(max(-85.0, min(85.0, lat))))
        return .5 - ln((1 + s) / (1 - s)) / (4 * PI)
    }

    @JvmStatic
    fun lon(x: Double) = x * 360 - 180

    @JvmStatic
    fun lat(y: Double) = Math.toDegrees(atan(sinh(PI * (1 - 2 * y))))

    /** How much of the square one metre is, there. */
    @JvmStatic
    fun metre(lat: Double) = 1 / (40_075_017 * max(.01, cos(Math.toRadians(lat))))

    /** More or less Switzerland, whose map is another one. */
    @JvmStatic
    fun swiss(lat: Double, lon: Double) = lat > 45.8 && lat < 47.85 && lon > 5.9 && lon < 10.55

    /** One number for each tile. */
    @JvmStatic
    fun tile(zoom: Int, x: Int, y: Int): Long = (zoom.toLong() shl 48) or (x.toLong() shl 24) or y.toLong()

    /** The tiles around these places, from the widest view to the most detailed one, as far as "most" allows. */
    @JvmStatic
    fun around(places: List<IntArray>, metres: Double, most: Int): List<Long> {
        val all = ArrayList<Long>()
        if (places.isEmpty()) return all
        var west = 1.0
        var east = 0.0
        var north = 1.0
        var south = 0.0
        for (p in places) {
            val high = p[0] / 1e6
            val px = x(p[1] / 1e6)
            val py = y(high)
            val edge = metres * metre(high)
            west = min(west, px - edge)
            east = max(east, px + edge)
            north = min(north, py - edge)
            south = max(south, py + edge)
        }
        for (z in LOW + 3..NEAR) {
            val n = 1 shl z
            val xs = at(west, n)..at(east, n)
            val ys = at(north, n)..at(south, n)
            if (all.size + (xs.last - xs.first + 1).toLong() * (ys.last - ys.first + 1) > most) break
            for (i in xs) for (j in ys) all.add(tile(z, i, j))
        }
        return all
    }

    private fun at(v: Double, n: Int) = max(0.0, min((n - 1).toDouble(), floor(v * n))).toInt()
}
