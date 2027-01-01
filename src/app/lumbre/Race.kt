package app.lumbre

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Against an earlier effort of ours along the same way. What counts is how far along that way we are, and not which part of it is nearest: from the last
 * sure place we look no further ahead than one could have run since, and only in the direction in which we go. So crossing it, or coming back by the same
 * path, cannot make us jump. It is fed with the points of the new effort, one after another, and the same points always give the same result.
 */
class Race(@JvmField val course: Course, from: Double) { // from: how far beyond the line we began. Those metres are not a present
    enum class How { FAIR, OFF, BLIND, DONE }

    @JvmField var along = from       // metres
    @JvmField var unseen = 0.0       // metres of the way of which nobody knows whether we took them
    @JvmField var done = false
    @JvmField var gap = 0.0          // seconds at the finish, more than nothing if we were faster
    @JvmField var unsure = 0.0       // and by how much that may be wrong
    @JvmField var arrived = 0.0      // seconds from the start to the finish
    private var sure = 0.0           // when we last knew how far we were, in seconds
    private var heard = 0.0          // and when the satellites last said anything
    private var last: DoubleArray? = null // the last sure place
    private var top = from           // as far as we have come
    private var came = 0.0           // when we got there, in seconds
    private var dim = 0.0            // and for how long before that nobody saw us
    private val lately = ArrayDeque<DoubleArray>() // seconds, east, north: to see which way we go
    private val gaps = ArrayDeque<Double>()
    private val most = max(5.0, 2 * course.fastest())
    private val zero = course.time(from)

    fun feed(p: IntArray) {
        if (done) return
        val t = p[0] / 1000.0
        val x = course.east(p)
        val y = course.north(p)
        heard = t
        while (lately.isNotEmpty() && t - lately.first()[0] > 20) lately.removeFirst()
        val back = lately.lastOrNull { hypot(x - it[1], y - it[2]) >= 10 }
        lately.addLast(doubleArrayOf(t, x, y))
        val since = t - sure
        val here = find(x, y, p[3] / 10.0, since, if (back == null) null else doubleArrayOf(x - back[1], y - back[2])) ?: return
        val step = here - along
        val moved = last?.let { hypot(x - it[0], y - it[1]) } ?: step
        if (step > 1.05 * moved + 40) unseen += step // the way between makes a turn that we may not have made. Along a straight one nothing can be gained
        if (since > LOST) gaps.clear() // what we knew before says nothing about now
        val over = if (here < course.length() - 3) 0.0 else course.over(x, y) // between two points we ran past the finish
        val passed = t - if (over > 0 && step + over > 0) min(since, over * since / (step + over)) else 0.0
        val before = sure
        along = here
        sure = t
        last = doubleArrayOf(x, y)
        gaps.addLast(course.time(here) - zero - passed)
        if (gaps.size > 5) gaps.removeFirst()
        val door = course.length() - DOOR
        if (here > top + 3 || since > LOST || here >= door && top < door) {
            top = here
            came = t
            dim = if (since > SPARSE) since else 0.0
        }
        if (here < course.length() - 3) {
            if (t - came >= LOST && lately.all { t - it[0] > LOST || hypot(x - it[1], y - it[2]) <= 9 }) rest(t) // standing, and not walking about there
            return
        }
        // It was some time in between, and nobody saw when
        end(gaps.last(), passed, if (since > SPARSE) max(passed - before, t - passed) else 0.0)
    }

    private fun end(gap: Double, arrived: Double, blind: Double) {
        done = true
        this.gap = gap
        this.arrived = arrived
        unsure = max(2.0, 20 / max(.5, course.length() / max(1.0, course.lasted()))) + blind
    }

    /**
     * We stand here, or somebody says that this is the end. The satellites are some metres wrong, and standing at the same door that does not change: so whoever is
     * that near to the finish has arrived. Both are compared at the place to which we got, and when we got there, so the metres that are missing help nobody.
     */
    fun rest(seconds: Double) {
        if (!done && seconds - sure <= LOST && along > top - 10 && top >= course.length() - DOOR) end(course.time(top) - zero - came, came, dim)
    }

    /** How far along the way this place is, or null if it is not on the part where we can be. */
    private fun find(x: Double, y: Double, wrong: Double, since: Double, going: DoubleArray?): Double? {
        val low = max(0.0, along - 20)
        val high = min(course.length(), along + most * since + 15)
        val likely = along + min(most, pace()) * since
        var best = Double.MAX_VALUE
        var at: Double? = null
        for (n in course.corner(low) until course.far.size - 1) {
            if (course.far[n] > high) break
            val dx = course.x[n + 1] - course.x[n]
            val dy = course.y[n + 1] - course.y[n]
            val long = hypot(dx, dy)
            if (going != null && (going[0] * dx + going[1] * dy) < -.3 * long * hypot(going[0], going[1])) continue // the other way
            val part = (((x - course.x[n]) * dx + (y - course.y[n]) * dy) / (long * long)).coerceIn(0.0, 1.0)
            val off = hypot(x - course.x[n] - dx * part, y - course.y[n] - dy * part)
            val s = course.far[n] + long * part
            if (off > max(20.0, wrong + 12) || s < low || s > high) continue
            val worth = (off / 8) * (off / 8) + ((s - likely) / (15 + 2 * since)).let { it * it }
            if (worth < best) {
                best = worth
                at = s
            }
        }
        return at
    }

    /** How fast we have been going lately. */
    private fun pace(): Double {
        val a = lately.firstOrNull() ?: return 0.0
        val b = lately.last()
        return if (b[0] - a[0] < 4) 0.0 else hypot(b[1] - a[1], b[2] - a[2]) / (b[0] - a[0])
    }

    fun how(seconds: Double) = if (done) How.DONE else if (seconds - heard > LOST) How.BLIND else if (seconds - sure > LOST) How.OFF else How.FAIR

    /** How many seconds we are ahead, or behind if it is less than nothing. Null if it is not sure. One bad place does not show. */
    fun ahead(seconds: Double): Double? = if (done) gap else if (how(seconds) != How.FAIR || gaps.isEmpty()) null else gaps.sorted()[gaps.size / 2]

    /** How far along the way the one of then was, at this time. */
    fun shadow(seconds: Double) = course.reached(seconds + zero)

    fun left() = max(0.0, course.length() - along)

    /** Did we go all the way, as far as anybody can say? */
    fun proven() = unseen == 0.0

    /** Level, or too close to say. */
    fun close() = abs(gap) < unsure

    private companion object {
        const val LOST = Effort.HOLE / 1000.0
        const val DOOR = 20.0  // metres
        const val SPARSE = 4.0 // seconds. Longer than between two points that follow each other
    }
}
