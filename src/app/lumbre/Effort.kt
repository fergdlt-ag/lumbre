package app.lumbre

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.max

/**
 * One walk or run of ours, to race against later: where we were, and how long after the start. Only this phone ever has it.
 * Its clock is the one of the phone that only goes forward. It begins with the button and never stops: a red light counts, the next time too.
 */
class Effort(@JvmField val id: Long) { // when it began, by the clock on the wall
    @JvmField var began = 0L          // and by the one that only goes forward, which begins again when the phone is switched on
    @JvmField var boot = 0            // how often the phone had been switched on
    @JvmField var over = false
    @JvmField var cut = false         // it did not end with our button, and we kept what there was
    @JvmField var lasted = 0          // milliseconds
    @JvmField var far = 0             // metres
    @JvmField var missing = 0         // milliseconds without knowing where we were
    @JvmField var full = -1           // the battery at the start, in per cent
    @JvmField var left = -1           // and at the end
    // against an earlier one: see Race
    @JvmField var against = 0L        // which one, or 0
    @JvmField var from = 0            // decimetres beyond the start where we began
    @JvmField var verdict = NONE
    @JvmField var gap = 0             // milliseconds at the finish, more than nothing if we were faster
    @JvmField var arrived = 0         // and how long it took from the start to the finish, which is not when the button was pressed
    @JvmField var unseen = 0          // metres of the way of which nobody knows whether we took them
    @JvmField val points = ArrayList<IntArray>() // milliseconds, latitude, longitude, by how many decimetres it may be wrong

    /** The satellites say that we were here then. False if it is of no use. */
    fun add(at: Long, lat: Int, lon: Int, wrong: Float): Boolean {
        val t = at - began
        val was = points.lastOrNull()
        if (over || t < 0 || t > LONGEST || was != null && t <= was[0] || !(wrong >= 0 && wrong <= ROUGH) || lat == 0 && lon == 0) return false
        val p = intArrayOf(t.toInt(), lat, lon, (wrong * 10).toInt())
        if (was != null) {
            val jump = Spot.metres(place(was), place(p)) - (was[3] + p[3]) / 10.0
            if (jump > FASTEST * (p[0] - was[0]) / 1000.0) return false // nobody runs like that: an echo from a wall
        }
        points.add(p)
        sum(t.toInt())
        return true
    }

    /** The clock begins only now: until here we were on our way to the start. */
    fun restart(at: Long) {
        began = at
        points.clear()
        again()
        sum(0)
    }

    private fun again() {
        anchor = null
        upTo = 0
        metres = 0.0
        holes = 0
    }

    /** How long it took then, over the same stretch, in seconds. */
    fun then() = Math.round((arrived + gap) / 1000.0).toInt()

    /** And now. The two differ by what we say that they do. */
    fun now() = if (verdict in WON..OPEN) then() - (if (gap < 0) -1 else 1) * Math.round(abs(gap) / 1000.0).toInt() else lasted / 1000

    /** The race once more, and only with what there was until the end. "Asked": somebody has said that this is it, and not the clock. */
    fun judge(course: Course, asked: Boolean) {
        val r = Race(course, from / 10.0)
        for (p in points) r.feed(p)
        if (asked) r.rest(lasted / 1000.0)
        judge(r)
    }

    /** What came of the race, as far as it got. */
    fun judge(r: Race) {
        unseen = r.unseen.toInt()
        gap = (r.gap * 1000).toInt()
        arrived = (r.arrived * 1000).toInt()
        verdict = if (!r.done) LEFT else if (!r.proven()) OPEN else if (r.close()) CLOSE else if (r.gap > 0) WON else LOST
    }

    /** The end, at that moment: what came afterwards, while somebody thought about it, does not count. What was missing until then does. */
    fun finish(at: Long) {
        if (over) return
        if (points.removeAll { it[0] > at - began }) again()
        sum((at - began).coerceIn(points.lastOrNull()?.get(0)?.toLong() ?: 0L, LONGEST).toInt())
        over = true
    }

    /** It stopped without us: it ends where we were last. */
    fun cut() {
        if (over) return
        sum(points.lastOrNull()?.get(0) ?: 0)
        cut = true
        over = true
    }

    /** Can it go on? Not after the phone has been off: then nobody knows how long it took. */
    fun alive(now: Long, boot: Int) = !over && boot == this.boot && now >= began && now - began < LONGEST

    /** Good enough to race against. */
    fun whole() = over && !cut && missing == 0 && far >= SHORTEST

    private var anchor: IntArray? = null // from here we measure: standing still, the place trembles and must not add up
    private var upTo = 0                 // how many points have been counted

    private fun sum(until: Int) {
        while (upTo < points.size) {
            val p = points[upTo]
            val before = if (upTo == 0) 0 else points[upTo - 1][0]
            if (p[0] - before > HOLE) {
                holes += p[0] - before
                anchor = null // nobody knows which way we went meanwhile: no straight line, and no distance
            }
            val a = anchor
            if (a == null) anchor = p
            else {
                val d = Spot.metres(place(a), place(p))
                if (d >= max(STEP, p[3] / 10.0)) {
                    metres += d
                    anchor = p
                }
            }
            upTo++
        }
        lasted = until
        far = metres.toInt()
        val rest = until - (points.lastOrNull()?.get(0) ?: 0)
        missing = holes + (if (rest > HOLE) rest else 0)
    }

    private var metres = 0.0
    private var holes = 0

    /** All but the points. */
    fun head(): ByteArray = ByteBuffer.allocate(HEAD).put(2).putLong(id).putLong(began).putInt(boot).put(((if (over) 1 else 0) or (if (cut) 2 else 0)).toByte())
        .putInt(lasted).putInt(far).putInt(missing).put(full.toByte()).put(left.toByte()).putInt(points.size)
        .putLong(against).putInt(from).put(verdict.toByte()).putInt(gap).putInt(unseen).putInt(arrived).array()

    fun block(n: Int): ByteArray {
        val some = points.subList(n * BLOCK, minOf(points.size, (n + 1) * BLOCK))
        val b = ByteBuffer.allocate(some.size * POINT)
        for (p in some) b.putInt(p[0]).putInt(p[1]).putInt(p[2]).putShort(p[3].toShort())
        return b.array()
    }

    companion object {
        const val EVERY = 2000L       // milliseconds between two points
        const val HOLE = 10_000       // longer than this without one, and something is missing
        const val LONGEST = 12 * 3_600_000L // forgotten in the pocket
        const val ROUGH = 30f         // metres. Worse than this is no place
        const val BLOCK = 450         // points, a quarter of an hour: only the last block is written again
        private const val FASTEST = 25.0 // metres in a second
        private const val SHORTEST = 100
        private const val STEP = 8.0
        private const val POINT = 14
        private const val FIRST = 1 + 8 + 8 + 4 + 1 + 4 + 4 + 4 + 1 + 1 + 4 // the first version had no races
        private const val HEAD = FIRST + 8 + 4 + 1 + 4 + 4 + 4

        const val NONE = 0  // no race
        const val WON = 1
        const val LOST = 2
        const val CLOSE = 3 // too close to call
        const val OPEN = 4  // we arrived, but perhaps not all the way
        const val LEFT = 5  // we did not arrive

        private fun place(p: IntArray) = intArrayOf(p[1], p[2])

        /** All but the points, and how many there have to be. Null if it is not one of ours. */
        @JvmStatic
        fun read(head: ByteArray): Pair<Effort, Int>? {
            val b = ByteBuffer.wrap(head)
            val version = if (head.isEmpty()) 0 else b.get().toInt()
            if (!(version == 1 && head.size == FIRST || version == 2 && head.size == HEAD)) return null
            val e = Effort(b.getLong())
            e.began = b.getLong()
            e.boot = b.getInt()
            val how = b.get().toInt()
            e.over = how and 1 != 0
            e.cut = how and 2 != 0
            e.lasted = b.getInt()
            e.far = b.getInt()
            e.missing = b.getInt()
            e.full = b.get().toInt()
            e.left = b.get().toInt()
            val count = b.getInt()
            if (version == 1) return Pair(e, count)
            e.against = b.getLong()
            e.from = b.getInt()
            e.verdict = b.get().toInt()
            e.gap = b.getInt()
            e.unseen = b.getInt()
            e.arrived = b.getInt()
            return Pair(e, count)
        }
    }

    /** Points from the disk. */
    internal fun fill(block: ByteArray) {
        val b = ByteBuffer.wrap(block)
        while (b.remaining() >= POINT) points.add(intArrayOf(b.getInt(), b.getInt(), b.getInt(), b.getShort().toInt()))
    }

    /** They are all here. An open one goes on counting from there. */
    internal fun filled() {
        if (!over) sum(points.lastOrNull()?.get(0) ?: 0)
    }
}
