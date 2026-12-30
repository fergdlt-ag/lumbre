package app.lumbre

import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

/** The way somebody wants to walk, from a GPX file, with its heights. Two hundred points at the same distance: enough to draw it, and light to send. */
class Plan private constructor() {
    @JvmField var name = ""                              // only while it is read
    @JvmField val points = Array(COUNT) { IntArray(2) }  // latitude and longitude, in millionths of a degree
    @JvmField val high = ShortArray(COUNT)               // metres above the sea
    @JvmField val far = DoubleArray(COUNT)               // metres from the start

    private fun measure() {
        for (n in 1 until COUNT) far[n] = far[n - 1] + between(points[n - 1], points[n])
    }

    /** Heights all along? */
    fun steep() = NONE !in high

    fun top(): Int {
        var best = 0
        for (n in 1 until COUNT) if (high[n] > high[best]) best = n
        return best
    }

    /** Metres still to climb from there. Ups and downs of less than ten metres are only noise. */
    fun climb(from: Int): Int {
        var sum = 0
        var low = high[from].toInt()
        for (n in from + 1 until COUNT) {
            val h = high[n].toInt()
            if (h < low) low = h
            else if (h >= low + 10) {
                sum += h - low
                low = h
            }
        }
        return sum
    }

    /**
     * How far along the plan they are, or -1 while they are not on it. Many ways go up and come back by the same path,
     * so the nearest point is not enough: it follows them from the start.
     */
    fun at(walked: Iterable<IntArray>): Int {
        var i = -1
        for (p in walked) {
            var best = -1
            var least = 250.0
            if (i >= 0) for (n in max(0, i - 3) until min(COUNT, i + 25)) {
                val d = between(p, points[n])
                if (d < least) {
                    least = d
                    best = n
                }
            }
            if (best < 0) { // at the start, or back after a long way round
                val rest = max(0, i) until COUNT
                val d = DoubleArray(COUNT)
                for (n in rest) {
                    d[n] = between(p, points[n])
                    least = min(least, d[n])
                }
                best = rest.firstOrNull { d[it] < 250 && d[it] <= least + 50 } ?: -1
            }
            if (best >= 0) i = best
        }
        return i
    }

    /** It travels in ten sheets. */
    fun sheet(s: Int): ByteArray {
        val b = ByteBuffer.allocate(SIZE).put(SHEETS.toByte()).put(s.toByte()).put(SHEET.toByte())
        for (n in s * SHEET until (s + 1) * SHEET) b.putInt(points[n][0]).putInt(points[n][1]).putShort(high[n])
        return b.array()
    }

    /** What stands in the file. Nothing in it is believed. */
    private class Reader : DefaultHandler() {
        val track = ArrayList<DoubleArray>()
        val route = ArrayList<DoubleArray>()
        var name = ""
        private var now: DoubleArray? = null
        private val text = StringBuilder()

        override fun resolveEntity(a: String?, b: String?): InputSource {
            return InputSource(StringReader("")) // never fetches anything
        }

        override fun startElement(u: String?, l: String?, q: String, a: Attributes) {
            text.setLength(0)
            val t = q.endsWith("trkpt")
            if (!t && !q.endsWith("rtept")) return
            val at = try {
                doubleArrayOf(a.getValue("lat").toDouble(), a.getValue("lon").toDouble(), Double.NaN)
            } catch (e: RuntimeException) {
                throw SAXException(e)
            }
            now = at
            if (!(abs(at[0]) <= 90 && abs(at[1]) <= 180)) throw SAXException("no such place")
            if (track.size + route.size >= MOST) throw SAXException("too long")
            (if (t) track else route).add(at)
        }

        override fun characters(c: CharArray, from: Int, n: Int) {
            if (text.length < 200) text.append(c, from, min(n, 200))
        }

        override fun endElement(u: String?, l: String?, q: String) {
            val at = now
            if (q.endsWith("trkpt") || q.endsWith("rtept")) now = null
            else if (q.endsWith("ele") && at != null) at[2] = try {
                said().toDouble()
            } catch (e: NumberFormatException) {
                Double.NaN
            } else if (q == "name" && at == null && name.isEmpty()) name = said()
            text.setLength(0)
        }

        private fun said() = text.toString().trim { it <= ' ' }
    }

    companion object {
        const val COUNT = 200
        const val SHEET = 20
        const val SHEETS = COUNT / SHEET
        const val SIZE = 3 + SHEET * 10
        const val NONE = Short.MIN_VALUE // a file without heights
        private const val MOST = 200_000

        /** Metres. */
        @JvmStatic
        fun between(lat: Double, lon: Double, lat2: Double, lon2: Double): Double {
            val x = (lon2 - lon) * cos(Math.toRadians((lat + lat2) / 2))
            val y = lat2 - lat
            return sqrt(x * x + y * y) * 111_195
        }

        @JvmStatic
        fun between(a: IntArray, b: IntArray) = between(a[0] / 1e6, a[1] / 1e6, b[0] / 1e6, b[1] / 1e6)

        private fun between(a: DoubleArray, b: DoubleArray) = between(a[0], a[1], b[0], b[1])

        /** From a file made by somebody else. Null if it goes nowhere. */
        @JvmStatic
        @Throws(IOException::class)
        fun read(file: InputStream): Plan? {
            val r = Reader()
            try {
                SAXParserFactory.newInstance().newSAXParser().parse(file, r)
            } catch (e: SAXException) {
                throw IOException(e)
            } catch (e: ParserConfigurationException) {
                throw IOException(e)
            }
            return of(r.track.ifEmpty { r.route })?.also { it.name = r.name }
        }

        private fun spot(lat: Double, lon: Double) = intArrayOf(Math.round(lat * 1e6).toInt(), Math.round(lon * 1e6).toInt())

        private fun metres(h: Double) = Math.round(h).toInt().toShort()

        /** Null if it goes nowhere. */
        @JvmStatic
        fun of(all: List<DoubleArray>): Plan? {
            var total = 0.0
            for (i in 1 until all.size) total += between(all[i - 1], all[i])
            if (!(total > 50) || total > 1_000_000) return null
            val p = Plan()
            var i = 1
            var before = 0.0
            for (n in 0 until COUNT) {
                val want = total * n / (COUNT - 1)
                var a = all[i - 1]
                var b = all[i]
                var leg = between(a, b)
                while (before + leg < want && i < all.size - 1) {
                    before += leg
                    a = b
                    b = all[++i]
                    leg = between(a, b)
                }
                val part = if (leg == 0.0) 0.0 else max(0.0, min(1.0, (want - before) / leg))
                val h = a[2] + (b[2] - a[2]) * part
                p.points[n] = spot(a[0] + (b[0] - a[0]) * part, a[1] + (b[1] - a[1]) * part)
                p.high[n] = if (h.isNaN() || abs(h) > 9000) NONE else metres(h)
            }
            var peak = 0 // between two of our points, but it is the one that everybody knows
            var way = 0.0
            var there = 0.0
            for (k in all.indices) {
                if (k > 0) way += between(all[k - 1], all[k])
                if (!(all[k][2] > all[peak][2])) continue
                peak = k
                there = way
            }
            val t = all[peak]
            val n = Math.round(there / total * (COUNT - 1)).toInt()
            if (abs(t[2]) <= 9000 && p.high[n] != NONE) {
                p.points[n] = spot(t[0], t[1])
                p.high[n] = metres(t[2])
            }
            p.measure()
            return p
        }

        /** Which sheet this is, or -1 if it is none. */
        @JvmStatic
        fun which(raw: ByteArray): Int {
            if (raw.size != SIZE || raw[0].toInt() != SHEETS || raw[1] < 0 || raw[1] >= SHEETS || raw[2].toInt() != SHEET) return -1
            val b = ByteBuffer.wrap(raw, 3, SIZE - 3)
            while (b.hasRemaining()) {
                val real = Route.real(b.getInt(), b.getInt())
                val h = b.getShort()
                if (!real || h != NONE && abs(h.toInt()) > 9000) return -1
            }
            return raw[1].toInt()
        }

        /** Null until all of them are here. */
        @JvmStatic
        fun join(sheets: Array<ByteArray?>): Plan? {
            val p = Plan()
            for (s in 0 until SHEETS) {
                val b = ByteBuffer.wrap(sheets[s] ?: return null, 3, SIZE - 3)
                for (n in s * SHEET until (s + 1) * SHEET) {
                    p.points[n] = intArrayOf(b.getInt(), b.getInt())
                    p.high[n] = b.getShort()
                }
            }
            p.measure()
            return p
        }
    }
}
