package app.lumbre

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.max

/**
 * Messages that wait in a place. It is an ordinary message, for the people it was for. Whoever wrote it says afterwards where it waits,
 * and it is said to each of them when they come by. Nobody hears of who came by. An envelope lives for a month; whoever was away
 * for longer is told again on coming back, so that nobody goes on hearing of what has been taken away.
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
            if (h.me == 0 || h.closed || i.author != h.me || h.story.get(i.id) !== i) return false
            val was = all()[i.id]
            if (if (near == 0) was == null else !can(i)) return false // what is gone can still be taken away
            val p = Pin(i.id, at[0], at[1], near)
            p.time = max(h.world.now(), (was?.time ?: 0) + 1)
            if (Pin.read(ByteBuffer.wrap(p.pack())) == null) return false
            keep(p)
            for (id in i.list) h.tribe.get(id)?.let { if (hears(it, i)) tell(it.device, p) }
            return true
        }
    }

    /** Does this message go to them, and can we reach them? */
    private fun hears(o: Tribe.Person, i: Item) =
        o.id != h.me && i.isFor(o.id) && i.sent.contains(o.id) && !o.gone && (i.family || !h.unproven.contains(o.device)) && h.peers.ready(o.device)

    /** What can wait somewhere: words, a photo, or a voice that is still here. Videos go away after a month. */
    fun can(i: Item) = i.kind == Item.TEXT || i.kind == Item.PHOTO || i.kind == Item.VOICE && here(i)

    /** Is the recording really on this phone? After a month it goes, but the message does not forget that it was whole. */
    fun here(i: Item): Boolean {
        synchronized(h) {
            return i.voice?.let { h.voices.clip(it).whole() } ?: true
        }
    }

    /** What we have just come to. Each is said once, and not again until tomorrow. What has not arrived whole waits until it has. */
    fun reached(at: IntArray, wrong: Int): MutableList<Item> {
        synchronized(h) {
            val out = ArrayList<Item>()
            if (h.me == 0 || h.closed) return out
            for (p in waiting()) {
                val i = h.story.get(p.id) ?: continue
                if (!Pin.there(p, at, wrong)) continue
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
        val n = h.post(device, Hearth.inside(PIN, p.pack()), 0, false) ?: return
        p.told[device] = n.id
        dirty = true
    }

    override fun delivered(n: Note) {
        for (p in all().values) if (p.told[n.to] == n.id) {
            p.told[n.to] = 0
            dirty = true
        }
    }

    /** Whoever does not have our latest word yet, and has no envelope with it on its way, gets another one. */
    override fun met(p: Tribe.Person) {
        val due = all().values.filter { pin -> pin.told[p.device] != 0L && h.story.get(pin.id)?.let { it.author == h.me && hears(p, it) } == true }
        if (due.isEmpty()) return
        val flying = h.mail.all().filter { it.from == h.peers.me && it.to == p.device && it.time >= h.world.now() - Mail.KEEP }.mapTo(HashSet<Long?>()) { it.id }
        for (pin in due) if (pin.told[p.device] !in flying && h.mail.pending(p.device) < Mail.EACH) tell(p.device, pin)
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
        if (from == null || i.author != from.id || i.kind != Item.TEXT && i.kind != Item.PHOTO && i.kind != Item.VOICE || h.unproven.contains(from.device) && !i.guest) return true
        val was = all()[p.id]
        if (p.time > h.world.now() + Keys.SKEW || was != null && p.time <= was.time) return true
        keep(p)
        if (was != null) h.world.lifted(i)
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
        while (b.remaining() >= Pin.SIZE + 10) {
            val p = Pin.read(b) ?: break
            p.said = b.getLong()
            repeat(b.getShort().toInt()) { p.told[b.getLong()] = b.getLong() }
            read[p.id] = p
        }
        return read
    }

    override fun save() {
        if (!dirty) return
        dirty = false
        val out = ByteArrayOutputStream()
        for (p in all().values) {
            val b = ByteBuffer.allocate(Pin.SIZE + 10 + 16 * p.told.size).put(p.pack()).putLong(p.said).putShort(p.told.size.toShort())
            for ((device, n) in p.told) b.putLong(device).putLong(n)
            out.write(b.array(), 0, b.capacity())
        }
        h.disk.save("pins", out.toByteArray())
    }

    private companion object {
        const val PIN = 30 // envelope
    }
}
