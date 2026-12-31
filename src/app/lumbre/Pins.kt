package app.lumbre

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.max

/**
 * Messages that wait in a place. It is an ordinary message, for the people it was for. Whoever wrote it says afterwards where it waits,
 * and it is said to each of them when they come by. Nobody hears of who came by.
 */
class Pins(h: Hearth) : Part(h) {
    private var all: TreeMap<Long, Pin>? = null
    private var dirty = false

    /** Where this message waits, or null. */
    fun of(i: Item): Pin? {
        synchronized(h) {
            return all()[i.id]?.takeIf { it.near > 0 }
        }
    }

    /** Everything that waits somewhere, for the map. */
    fun list(): MutableList<Pin> {
        synchronized(h) {
            return all().values.filterTo(ArrayList()) { it.near > 0 && h.story.get(it.id) != null }
        }
    }

    /** One of our messages waits here from now on, for whoever comes as near as this. With 0 it no longer waits. */
    fun put(i: Item, at: IntArray, near: Int): Boolean {
        synchronized(h) {
            if (h.me == 0 || h.closed || i.author != h.me || h.story.get(i.id) !== i || !can(i)) return false
            val was = all()[i.id]
            val p = Pin(i.id, at[0], at[1], near)
            p.time = max(h.world.now(), (was?.time ?: 0) + 1)
            if (Pin.read(ByteBuffer.wrap(p.pack())) == null) return false
            keep(p)
            for (id in i.list) {
                val o = h.tribe.get(id)
                if (id != h.me && i.sent.contains(id) && o != null && !o.gone && (i.family || !h.unproven.contains(o.device)) && h.peers.ready(o.device)) tell(o.device, p)
            }
            return true
        }
    }

    private fun can(i: Item) = i.kind == Item.TEXT || i.kind == Item.VOICE || i.media()

    /** What we have just come to. Each is said once, and not again until tomorrow. What has not arrived whole waits until it has. */
    fun reached(at: IntArray, wrong: Int): MutableList<Item> {
        synchronized(h) {
            val out = ArrayList<Item>()
            if (h.me == 0 || h.closed) return out
            for (p in waiting()) {
                val i = h.story.get(p.id) ?: continue
                if (!Pin.there(p, at, wrong) || i.kind == Item.VOICE && !i.whole) continue
                p.said = h.world.now()
                dirty = true
                out.add(i)
            }
            if (out.isNotEmpty()) h.keep()
            return out
        }
    }

    /** In how long to look again at where we are. */
    fun pace(at: IntArray): Long {
        synchronized(h) {
            return Pin.pace(waiting(), at)
        }
    }

    /** Those of others that we have not heard today. */
    private fun waiting(): List<Pin> = all().values.filter {
        val i = h.story.get(it.id)
        it.near > 0 && i != null && i.author != h.me && can(i) && h.world.now() - it.said >= Pin.AGAIN
    }

    /** The recordings that have to stay, although they are old. */
    fun voices(): Set<String> = list().mapNotNullTo(HashSet()) { p -> h.story.get(p.id)?.voice?.let { Voices.name(it) } }

    private fun tell(device: Long, p: Pin) {
        h.post(device, Hearth.inside(PIN, p.pack()), 0, false)
    }

    private fun keep(p: Pin) {
        all()[p.id] = p
        dirty = true
        h.keep()
        h.world.changed()
    }

    override fun knows(kind: Int) = kind == PIN

    override fun hear(kind: Int, from: Tribe.Person?, b: ByteBuffer): Boolean {
        val p = Pin.read(b) ?: return true
        val i = h.story.get(p.id) ?: return false // the message is still on its way
        // Only whoever wrote it says where it waits, and not a phone that came later and nobody here knows.
        if (from == null || i.author != from.id || !can(i) || h.unproven.contains(from.device) && !i.guest) return true
        val was = all()[p.id]
        if (p.time > h.world.now() + Keys.SKEW || was != null && p.time <= was.time) return true
        keep(p)
        return true
    }

    override fun sent(device: Long, i: Item) {
        if (i.author == h.me) all()[i.id]?.let { tell(device, it) }
    }

    override fun erased(i: Item) {
        if (all().remove(i.id) != null) dirty = true
    }

    // ---------------------------------------------------------------- on the disk

    private fun all(): TreeMap<Long, Pin> {
        all?.let { return it }
        val read = TreeMap<Long, Pin>()
        all = read
        val b = ByteBuffer.wrap(h.disk.load("pins") ?: return read)
        while (b.remaining() >= Pin.SIZE + 8) {
            val p = Pin.read(b) ?: break
            p.said = b.getLong()
            read[p.id] = p
        }
        return read
    }

    override fun save() {
        if (!dirty) return
        dirty = false
        val out = ByteArrayOutputStream()
        for (p in all().values) out.write(ByteBuffer.allocate(Pin.SIZE + 8).put(p.pack()).putLong(p.said).array(), 0, Pin.SIZE + 8)
        h.disk.save("pins", out.toByteArray())
    }

    private companion object {
        const val PIN = 30 // envelope
    }
}
