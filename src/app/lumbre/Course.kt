package app.lumbre

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * The way of an earlier effort, as something to race along: how far along it each place is, and when we were there. The wait before setting off and
 * the one after arriving do not count, since nobody waits at the start of a race; those on the way do.
 */
class Course(e: Effort) {
    private val lat0 = e.points[0][1] / 1e6
    private val lon0 = e.points[0][2] / 1e6
    private val wide = cos(Math.toRadians(lat0)) * DEGREE

    /** Metres to the east and to the north of the start: on a walk the world is flat. */
    fun east(p: IntArray) = (p[2] / 1e6 - lon0) * wide

    fun north(p: IntArray) = (p[1] / 1e6 - lat0) * DEGREE

    // the corners of the way, some metres apart: standing still, the place trembles, and that is no way
    @JvmField val x: DoubleArray
    @JvmField val y: DoubleArray
    @JvmField val far: DoubleArray       // metres from the start, along it
    private val came: DoubleArray        // seconds: when we got there
    private val went: DoubleArray        // and when we went on, later if we stood there

    init {
        val xs = ArrayList<Double>()
        val ys = ArrayList<Double>()
        val s = ArrayList<Double>()
        val a = ArrayList<Double>()
        val b = ArrayList<Double>()
        val end = e.points.last()
        var n = e.points.size // whoever has arrived stands there, and the place trembles: the way ends when we came close for good
        while (n > 3 && hypot(east(e.points[n - 1]) - east(end), north(e.points[n - 1]) - north(end)) <= CLOSE) n--
        for (p in e.points.subList(0, minOf(n + 1, e.points.size))) {
            val px = east(p)
            val py = north(p)
            val t = p[0] / 1000.0
            if (xs.isNotEmpty()) {
                val d = hypot(px - xs.last(), py - ys.last())
                if (d <= STILL && (t - a.last() > WAIT || xs.size == 1)) b[b.size - 1] = t
                if (d < max(STEP, p[3] / 10.0)) continue
                s.add(s.last() + d)
            } else s.add(0.0)
            xs.add(px)
            ys.add(py)
            a.add(t)
            b.add(t)
        }
        x = xs.toDoubleArray()
        y = ys.toDoubleArray()
        far = s.toDoubleArray()
        // When we set off: from how fast the first part went, since the first places tremble too
        val i = far.indexOfFirst { it >= 15 }
        val j = far.indexOfFirst { it >= 60 }
        val zero = if (j < 0) b[0] else (b[i] - (a[j] - b[i]) * far[i] / (far[j] - far[i])).coerceIn(0.0, a[i])
        came = DoubleArray(a.size) { max(0.0, a[it] - zero) }
        went = DoubleArray(b.size) { max(0.0, b[it] - zero) }
    }

    /** Is there a way at all? */
    fun real() = far.size > 2

    fun length() = far[far.size - 1]

    /** Seconds from the start to the finish. */
    fun lasted() = came[came.size - 1]

    /** The corner at or before so many metres. */
    fun corner(metres: Double): Int {
        val n = far.binarySearch(metres)
        return if (n >= 0) n else max(0, -n - 2)
    }

    /** After how many seconds we had come so far. */
    fun time(metres: Double): Double {
        val n = corner(metres)
        if (n >= far.size - 1) return lasted()
        if (metres <= far[n]) return came[n]
        return went[n] + (came[n + 1] - went[n]) * (metres - far[n]) / (far[n + 1] - far[n])
    }

    /** And how far we had come after so many seconds. */
    fun reached(seconds: Double): Double {
        if (seconds >= lasted()) return length()
        val at = came.binarySearch(seconds)
        val n = if (at >= 0) at else max(0, -at - 2)
        if (seconds <= went[n]) return far[n]
        return far[n] + (far[n + 1] - far[n]) * (seconds - went[n]) / max(.001, came[n + 1] - went[n])
    }

    /** The place so many metres along it: to the east and to the north. */
    fun place(metres: Double): DoubleArray {
        val n = corner(metres)
        if (n >= far.size - 1) return doubleArrayOf(x[n], y[n])
        val part = ((metres - far[n]) / (far[n + 1] - far[n])).coerceIn(0.0, 1.0)
        return doubleArrayOf(x[n] + (x[n + 1] - x[n]) * part, y[n] + (y[n + 1] - y[n]) * part)
    }

    /** The fastest we went over some distance, metres in a second. */
    fun fastest(): Double {
        var best = 0.0
        var from = 0
        for (n in 1 until far.size) {
            while (from < n - 1 && far[n] - far[from + 1] >= 30) from++
            if (far[n] - far[from] >= 30) best = max(best, (far[n] - far[from]) / max(1.0, came[n] - went[from]))
        }
        return if (best > 0) best else length() / max(1.0, lasted())
    }

    // ---------------------------------------------------------------- the start

    enum class Line { FAR, BEFORE, HERE, PAST }

    private val ahead = place(20.0).let { p -> hypot(p[0], p[1]).let { d -> if (d < 1) doubleArrayOf(0.0, 1.0) else doubleArrayOf(p[0] / d, p[1] / d) } }

    /** So many metres beyond the line of the start, in the direction of the race. Less than nothing before it. */
    fun beyond(p: IntArray) = east(p) * ahead[0] + north(p) * ahead[1]

    /** Where somebody stands who wants to begin. */
    fun line(p: IntArray): Line {
        val b = beyond(p)
        val aside = abs(east(p) * ahead[1] - north(p) * ahead[0])
        val d = hypot(east(p), north(p))
        return if (d <= AT) Line.HERE else if (d > NEAR || aside > 20) Line.FAR else if (b < 0) Line.BEFORE else Line.PAST
    }

    /** When the line was crossed between these two places, in milliseconds after the first one. Null if it was not. */
    fun crossed(from: IntArray, to: IntArray, lasted: Long): Long? {
        val a = beyond(from)
        val b = beyond(to)
        if (a >= 0 || b < 0 || line(to) == Line.FAR) return null
        return (lasted * -a / (b - a)).toLong()
    }

    companion object {
        const val NEAR = 30.0
        const val AT = 10.0
        private const val DEGREE = 111_195.0
        private const val STEP = 8.0
        private const val STILL = 3.0
        private const val WAIT = 6.0
        private const val CLOSE = 12.0
    }
}
