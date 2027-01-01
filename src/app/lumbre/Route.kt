package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max

/**
 * Where somebody has been on an outing. The message (Item.OUTING) says where they are going and never changes; this grows while they walk.
 * It travels in pages, so that a point which gets lost on the way comes again with the next ones of its page.
 */
class Route(@JvmField val start: Long, @JvmField var due: Long) { // when they expect to be back
    @JvmField var told = 0L              // when they said so
    @JvmField var over = false           // they are back
    @JvmField var goal: IntArray? = null // where they go and where they end, if they said so
    @JvmField var end: IntArray? = null
    @JvmField var plan: Plan? = null     // the way they want to walk, if they gave one
    @JvmField var sheets = arrayOfNulls<ByteArray>(Plan.SHEETS) // of the plan, as they arrive
    @JvmField var warned = false         // only on this phone
    @JvmField val guards = TreeMap<Int, Boolean>()  // of our own: who has it, and whether their phone can warn them
    @JvmField val points = TreeMap<Int, IntArray>() // seconds since the start -> latitude and longitude, in millionths of a degree

    fun copy(): Route {
        val r = Route(start, due)
        r.told = told
        r.over = over
        r.goal = goal
        r.end = end
        r.plan = plan
        r.guards.putAll(guards)
        r.points.putAll(points)
        return r
    }

    fun add(second: Int, lat: Int, lon: Int): Boolean {
        if (second < 0 || second > FAR / 1000 || !real(lat, lon) || points.size >= MOST || points.containsKey(second)) return false
        points[second] = intArrayOf(lat, lon)
        return true
    }

    fun plan(p: Plan?) {
        if (p != null) for (s in 0 until Plan.SHEETS) sheets[s] = p.sheet(s)
        plan = p
    }

    /** One sheet of their plan. True if it is news. The first word counts: a plan does not change on the way. */
    fun sheet(raw: ByteArray): Boolean {
        val s = Plan.which(raw)
        if (s < 0 || sheets[s] != null) return false
        sheets[s] = raw
        plan = Plan.join(sheets)
        return true
    }

    /** Four numbers for the two places. Nobody walks at 0, 0, in the sea. */
    private fun putPlaces(b: ByteBuffer) {
        for (p in arrayOf(goal, end)) b.putInt(p?.get(0) ?: 0).putInt(p?.get(1) ?: 0)
    }

    private fun putPoint(b: ByteBuffer, second: Int, at: IntArray) {
        b.putInt(second).putInt(at[0]).putInt(at[1])
    }

    private fun place(b: ByteBuffer): IntArray? {
        val lat = b.getInt()
        val lon = b.getInt()
        return if (lat == 0 && lon == 0 || !real(lat, lon)) null else intArrayOf(lat, lon)
    }

    /** When we last knew where they were, or 0. */
    fun seen(): Long = if (points.isEmpty()) 0 else start + points.lastKey() * 1000L

    fun on(now: Long) = !over && now < due + LONG

    /** Should they be back? Only their own word ends it: silence is what this is for. */
    fun late(now: Long, grace: Long) = on(now) && now > due + grace

    fun pages() = max(1, (points.size + PAGE - 1) / PAGE)

    fun page(n: Int): ByteArray {
        val some = points.entries.drop(n * PAGE).take(PAGE)
        val b = ByteBuffer.allocate(SIZE).putLong(told).putLong(due).put(if (over) 1 else 0).put(some.size.toByte())
        for ((second, at) in some) putPoint(b, second, at)
        putPlaces(b) // version 1.32 did not send them, and does not read them
        return b.array()
    }

    /** What their phone tells us. True if it is news. Pages may overtake each other: the last word about coming back counts. */
    fun hear(b: ByteBuffer, now: Long): Boolean {
        val t = b.getLong()
        val d = b.getLong()
        val o = b.get().toInt() == 1
        val count = b.get().toInt()
        var news = false
        if (count < 0 || count > 16 || t > now + Keys.SKEW || !sane(start, d)) return false
        val latest = t > told
        if (latest) {
            news = o != over || d != due
            if (d != due) warned = false
            told = t
            due = d
            over = o
        }
        repeat(count) {
            val second = b.getInt()
            val lat = b.getInt()
            val lon = b.getInt()
            if (start + second * 1000L <= now + Keys.SKEW && add(second, lat, lon)) news = true
        }
        if (latest && b.remaining() >= 16) {
            val g = place(b)
            val e = place(b)
            if (!g.contentEquals(goal) || !e.contentEquals(end)) news = true
            goal = g
            end = e
        }
        return news
    }

    fun pack(): ByteArray {
        val b = ByteBuffer.allocate(8 + 8 + 1 + 16 + 1 + Plan.SHEETS * Plan.SIZE + 1 + 5 * guards.size + points.size * POINT)
            .putLong(told).putLong(due).put(((if (over) 1 else 0) or (if (warned) 2 else 0) or 4 or 8 or 16).toByte())
        putPlaces(b)
        val here = sheets.filterNotNull()
        b.put(here.size.toByte())
        for (s in here) b.put(s)
        b.put(guards.size.toByte())
        for ((who, can) in guards) b.putInt(who).put(if (can) 1 else 0)
        for ((second, at) in points) putPoint(b, second, at)
        return b.array().copyOf(b.position())
    }

    fun unpack(raw: ByteArray?) {
        if (raw == null || raw.size < 17) return
        val b = ByteBuffer.wrap(raw)
        told = b.getLong()
        due = b.getLong()
        val flags = b.get().toInt()
        over = flags and 1 != 0
        warned = flags and 2 != 0
        if (flags and 4 != 0 && b.remaining() >= 16) {
            goal = place(b)
            end = place(b)
        }
        if (flags and 8 != 0) repeat(b.get().toInt()) {
            val s = ByteArray(Plan.SIZE)
            b.get(s)
            sheet(s)
        }
        if (flags and 16 != 0) repeat(b.get().toInt()) {
            val who = b.getInt()
            guards[who] = b.get().toInt() == 1
        }
        while (b.remaining() >= POINT) add(b.getInt(), b.getInt(), b.getInt())
    }

    companion object {
        const val PACE = 5 * 60_000L // between two points of the way
        private const val EARLY = 30_000L

        /**
         * The way has a point every five minutes, whatever else makes us look at where we are: what the others see must not tell it.
         * After a point, when the next one is due. 0 if it is too early for this one. Android itself may be a little early when it is asked every five minutes.
         */
        @JvmStatic
        fun next(due: Long, time: Long, often: Boolean): Long = when {
            time < due - (if (often) 0 else EARLY) -> 0
            time >= due + PACE -> time + PACE
            else -> due + PACE
        }

        const val PAGE = 15
        const val POINT = 12
        const val SIZE = 18 + PAGE * POINT + 16
        const val MOST = 20_000
        const val GRACE = 30 * 60_000L     // how late they have to be before we worry
        const val LONG = 12 * 3_600_000L   // and before we stop looking
        const val FAR = 14 * Keys.DAY

        @JvmStatic
        fun real(lat: Int, lon: Int) = abs(lat.toLong()) <= 90_000_000 && abs(lon.toLong()) <= 180_000_000

        @JvmStatic
        fun sane(start: Long, due: Long) = due >= start && due <= start + FAR
    }
}
