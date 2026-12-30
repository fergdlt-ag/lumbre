package app.lumbre

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.max

/**
 * What the things of this tribe say. Only the latest: there is no history of anybody's home. The phone that is next to a thing tells everybody,
 * and nobody else can speak for it.
 */
class Things(h: Hearth) : Part(h) {
    private var all: TreeMap<Long, Thing>? = null
    private val told = HashMap<Long, MutableSet<Int>>() // who has the latest of ours
    private var dirty = false

    fun list(): MutableList<Thing> {
        synchronized(h) {
            val out = all().values.filter { here(it) }.mapTo(ArrayList()) { it.copy() }
            out.sortWith { a, b -> a.name.compareTo(b.name, ignoreCase = true).let { if (it != 0) it else a.id.compareTo(b.id) } }
            return out
        }
    }

    private fun here(t: Thing) = t.host == h.me || h.tribe.get(t.host)?.gone == false

    /** One of ours says something new, or has another name. */
    fun say(id: Long, name: String, says: Map<Int, Int>?) {
        synchronized(h) {
            if (h.me == 0 || h.closed) return
            val was = all()[id]
            if (was != null && was.host != h.me || was == null && count(h.me) >= EACH) return
            val fit = Note.split(Note.clean(name.toByteArray()), Thing.NAME)
            if (fit.isEmpty()) return
            val t = Thing(id, h.me, fit[0])
            t.time = max(h.world.now(), if (was == null) 0 else was.time + 1)
            if (says != null) for ((what, value) in says) {
                if (t.says.size < Thing.SAYS) t.says[what] = value
            } else if (was != null) t.says.putAll(was.says)
            keep(t, was)
            told.remove(id)
            for (p in h.others()) tell(p)
        }
    }

    /** One of ours is no longer here. */
    fun remove(id: Long) {
        synchronized(h) {
            if (all()[id]?.host != h.me) return
            all().remove(id)
            told.remove(id)
            for (p in h.others()) if (trusted(p)) h.post(p.device, Hearth.inside(GONE, ByteBuffer.allocate(8).putLong(id).array()), 0, false)
            changed()
        }
    }

    private fun count(host: Int) = all().values.count { it.host == host }

    private fun keep(t: Thing, was: Thing?) {
        all()[t.id] = t
        if (t.alarm() && (was == null || !was.alarm())) h.world.alarm(t)
        changed()
    }

    private fun changed() {
        dirty = true
        h.keep()
        h.world.changed()
    }

    /** Only to whoever is there. For the others there will be something newer when they come back. */
    private fun tell(p: Tribe.Person) {
        if (h.me == 0 || h.closed || !trusted(p) || !p.awake(h.world.now())) return
        for (t in all().values) {
            if (t.host != h.me || h.mail.pending(p.device) >= Mail.EACH / 2 || !told.getOrPut(t.id) { HashSet() }.add(p.id)) continue
            h.post(p.device, Hearth.inside(THING, t.pack()), 0, false)
        }
    }

    override fun met(p: Tribe.Person) = tell(p)

    override fun knows(kind: Int) = kind == THING || kind == GONE

    override fun hear(kind: Int, from: Tribe.Person?, b: ByteBuffer): Boolean {
        if (from == null || h.unproven.contains(from.device)) return true // it says it again soon
        if (kind == GONE) {
            val t = if (b.remaining() < 8) null else all()[b.getLong()]
            if (t != null && t.host == from.id) {
                all().remove(t.id)
                changed()
            }
            return true
        }
        val t = Thing.read(b, from.id)
        if (t == null || t.time > h.world.now() + Keys.SKEW) return true
        val was = all()[t.id]
        if (was != null && was.host != from.id && here(was) || was == null && count(from.id) >= EACH) return true
        if (was != null && was.host == from.id && t.time <= was.time) return true
        keep(t, was)
        return true
    }

    // ---------------------------------------------------------------- on the disk

    private fun all(): TreeMap<Long, Thing> {
        all?.let { return it }
        val read = TreeMap<Long, Thing>()
        all = read
        val b = ByteBuffer.wrap(h.disk.load("things") ?: return read)
        while (b.remaining() > 4) {
            val host = b.getInt()
            val t = Thing.read(b, host) ?: break
            read[t.id] = t
        }
        return read
    }

    override fun save() {
        if (!dirty) return
        dirty = false
        val out = ByteArrayOutputStream()
        for (t in all().values) {
            val one = t.pack()
            out.write(ByteBuffer.allocate(4).putInt(t.host).array(), 0, 4)
            out.write(one, 0, one.size)
        }
        h.disk.save("things", out.toByteArray())
    }

    companion object {
        private const val THING = 26 // envelopes
        private const val GONE = 27
        const val EACH = 20 // so many may one phone speak for
    }
}
