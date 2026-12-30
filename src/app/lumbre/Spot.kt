package app.lumbre

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.text.Normalizer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** Something worth knowing about on the mountain: a peak, a pass, a hut or water. */
class Spot(@JvmField var kind: Int, @JvmField var name: String, @JvmField var lat: Int, @JvmField var lon: Int) { // in millionths of a degree
    fun at() = intArrayOf(lat, lon)

    fun id() = "$kind $lat $lon"

    companion object {
        const val PEAK = 0
        const val PASS = 1
        const val HUT = 2
        const val WATER = 3
        const val CELL = 11     // the world is asked for in squares of this zoom, some 15 km wide: the server learns no more than that
        const val CLOSE = 400.0 // metres. On foot we are asked where we are every 330, more or less

        private val SPRINGS = words("fuente fuentes fuentecilla font fonts fonteta fonte fontes manantial surgencia naciente nacedero iturri iturria iturriak")
        private val HUTS = words("refugio refugi refuxio aterpe aterpea refuge cabane capanna rifugio bivouac bivacco biwak biwakschachtel camona")

        private fun words(all: String) = all.split(" ").toHashSet()

        /** What the two gazetteers call each thing. -1 is nothing for us. */
        @JvmStatic
        fun kind(type: String, name: String): Int {
            val t = plain(type)
            if (t.contains("paso de montana") || t == "pass" || t == "strassenpass") return PASS
            if (t == "montana" || t.endsWith("gipfel")) return PEAK
            val point = t == "hidronimo puntual"
            val house = t == "edificacion"
            val swiss = t.startsWith("gebaeude")
            if (point || house || swiss) for (w in plain(name).split(Regex("[^a-z]+"))) {
                if (point && (w in SPRINGS || w.startsWith("iturri") || w.endsWith("iturri"))) return WATER // and not wells, waterfalls or pools
                if (!point && w in HUTS || swiss && (w.endsWith("hutte") || w.endsWith("huette"))) return HUT
            }
            return -1
        }

        /** Without accents or capitals. */
        @JvmStatic
        fun plain(s: String): String = Normalizer.normalize(s.trim { it <= ' ' }, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase()

        /** Metres between two places that are not far apart. */
        @JvmStatic
        fun metres(a: IntArray, b: IntArray): Double {
            val y = (b[0] - a[0]) / 1e6
            val x = (b[1] - a[1]) / 1e6 * cos(Math.toRadians((a[0] + b[0]) / 2e6))
            return hypot(x, y) * 111_195
        }

        /** Which way it is, in degrees from the north, to the east. */
        @JvmStatic
        fun way(a: IntArray, b: IntArray): Double {
            val y = (b[0] - a[0]).toDouble()
            val x = (b[1] - a[1]) * cos(Math.toRadians((a[0] + b[0]) / 2e6))
            return (Math.toDegrees(atan2(x, y)) + 360) % 360
        }

        /** Degrees as we keep them. What is no number at all is 0, as it may come from a gazetteer. */
        @JvmStatic
        fun millionths(degrees: Double) = if (degrees.isNaN()) 0 else (degrees * 1e6).roundToInt()

        /** The nearest first. Whoever asks may take some out: a list that Kotlin makes by itself does not allow that when there is only one. */
        @JvmStatic
        fun near(all: List<Spot>, here: IntArray, within: Double): MutableList<Spot> = all.filterTo(ArrayList()) { metres(here, it.at()) <= within }.apply { sortBy { metres(here, it.at()) } }

        /** The same place comes twice when it has two names or two sources: one is enough. */
        @JvmStatic
        fun add(all: MutableList<Spot>, s: Spot) {
            if (s.kind < 0 || s.name.isEmpty() || !Route.real(s.lat, s.lon)) return
            if (all.none { it.kind == s.kind && metres(it.at(), s.at()) < (if (plain(it.name) == plain(s.name)) 500 else 15) }) all.add(s)
        }

        /** The squares around these places. Whoever plans to cross a country gets the first ones. */
        @JvmStatic
        fun cells(places: List<IntArray>, metres: Double, most: Int): List<Long> {
            val out = LinkedHashSet<Long>()
            val n = 1 shl CELL
            for (p in places) {
                val x = Globe.x(p[1] / 1e6)
                val y = Globe.y(p[0] / 1e6)
                val edge = metres * Globe.metre(p[0] / 1e6)
                for (i in ((x - edge) * n).toInt()..((x + edge) * n).toInt())
                    for (j in ((y - edge) * n).toInt()..((y + edge) * n).toInt()) if (out.size < most) out.add(Globe.tile(CELL, i, j))
            }
            return ArrayList(out)
        }

        /** West, south, east, north. */
        @JvmStatic
        fun box(cell: Long): DoubleArray {
            val n = (1 shl CELL).toDouble()
            val x = ((cell shr 24) and 0xFFFFFF).toDouble()
            val y = (cell and 0xFFFFFF).toDouble()
            return doubleArrayOf(Globe.lon(x / n), Globe.lat((y + 1) / n), Globe.lon((x + 1) / n), Globe.lat(y / n))
        }

        @JvmStatic
        fun pack(all: List<Spot>): ByteArray {
            val out = ByteArrayOutputStream()
            for (s in all) {
                val name = s.name.toByteArray()
                val n = min(120, name.size)
                out.write(ByteBuffer.allocate(10 + n).put(s.kind.toByte()).putInt(s.lat).putInt(s.lon).put(n.toByte()).put(name, 0, n).array(), 0, 10 + n)
            }
            return out.toByteArray()
        }

        @JvmStatic
        fun unpack(raw: ByteArray): List<Spot> {
            val out = ArrayList<Spot>()
            val b = ByteBuffer.wrap(raw)
            while (b.remaining() >= 10) {
                val kind = b.get().toInt()
                val lat = b.getInt()
                val lon = b.getInt()
                val name = ByteArray(min(b.remaining(), b.get().toInt()))
                b.get(name)
                out.add(Spot(kind, String(name), lat, lon))
            }
            return out
        }
    }
}
