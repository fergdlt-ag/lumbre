package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeMap
import kotlin.math.max

/** Where we go, the way there, and who would be warned if we did not come back. */
class Outings(h: Hearth) : Part(h) {
    private val routes = HashMap<Long, Route>()
    private val walked = HashSet<Item>()           // to be written down
    private val pages = HashMap<String, Note?>()   // the last envelope with each page: a newer one takes its place
    private val guarding = HashMap<Long, Boolean>() // what we have told each walker

    private fun file(i: Item) = "route-" + java.lang.Long.toHexString(i.id)

    private fun route(i: Item): Route = routes.getOrPut(i.id) {
        val r = Route(i.time, i.due)
        r.unpack(h.disk.load(file(i)))
        r
    }

    /** For drawing it. */
    fun walk(i: Item): Route {
        synchronized(h) {
            return route(i).copy()
        }
    }

    private fun outings(): List<Item> =
        h.story.since(h.world.now() - Route.FAR - Route.LONG).filter { i -> i.kind == Item.OUTING && route(i).on(h.world.now()) }

    /** Somebody else's, or null. */
    fun away(): Item? {
        synchronized(h) {
            return outings().firstOrNull { it.author != h.me }
        }
    }

    /** Somebody else who is out there now, and where they were last. */
    class Mate(@JvmField val person: Int, @JvmField val animal: Int, @JvmField val at: IntArray, @JvmField val seen: Long)

    /** The others who let us see where they are. In a group everybody sets off for themselves, and then all see each other. */
    fun mates(except: Int): MutableList<Mate> {
        synchronized(h) {
            val out = TreeMap<Int, Mate>()
            for (i in outings()) {
                val r = route(i)
                val p = h.tribe.get(i.author)
                if (i.author == h.me || i.author == except || p == null || p.gone || r.points.isEmpty()) continue
                val o = out[i.author]
                if (o == null || o.seen < r.seen()) out[i.author] = Mate(i.author, p.animal, r.points.lastEntry().value, r.seen())
            }
            return ArrayList(out.values)
        }
    }

    /** Our own outing, while it lasts. */
    fun outing(): Item? {
        synchronized(h) {
            return outings().firstOrNull { it.author == h.me }
        }
    }

    /** The newest outing of this conversation that has a plan with heights and is still going on, or null. */
    fun climbing(circle: Long): Item? {
        synchronized(h) {
            return outings().lastOrNull { it.circle() == circle && route(it).plan?.steep() == true }
        }
    }

    /** Null if we are already on one. */
    fun go(place: String, due: Long, to: Set<Int>): Item? = go(place, due, to, null, null, null)

    fun go(place: String, due: Long, to: Set<Int>, goal: IntArray?, end: IntArray?, plan: Plan?): Item? {
        synchronized(h) {
            if (h.me == 0 || h.closed || outing() != null) return null
            val i = h.item(Item.OUTING, to)
            if (!Route.sane(i.time, due)) return null
            i.due = due
            i.text = Note.split(place, Item.room(i.list.size) - 8).firstOrNull() ?: ""
            val r = route(i)
            r.told = i.time
            r.goal = goal
            r.end = end
            r.plan(plan)
            walked.add(i)
            h.story.add(i)
            h.deliver(i)
            h.keep()
            h.world.changed()
            return i
        }
    }

    /** We are here. */
    fun here(time: Long, lat: Double, lon: Double) {
        synchronized(h) {
            val i = outing()
            if (i == null || !route(i).add(((time - i.time) / 1000).toInt(), Math.round(lat * 1e6).toInt(), Math.round(lon * 1e6).toInt())) return
            tellRoute(i)
        }
    }

    /** It will take longer, or we are back. */
    fun back(i: Item, due: Long, over: Boolean) {
        synchronized(h) {
            val r = route(i)
            if (h.closed || i.author != h.me || !r.on(h.world.now()) || !Route.sane(r.start, due)) return
            r.due = due
            r.over = over
            r.warned = false
            tellRoute(i)
        }
    }

    private fun tellRoute(i: Item) {
        val r = route(i)
        r.told = max(r.told + 1, h.world.now())
        walked.add(i)
        for (id in i.list) {
            val p = h.tribe.get(id)
            if (id != h.me && i.sent.contains(id) && p != null && !p.gone && (i.family || !h.unproven.contains(p.device)) && h.peers.ready(p.device)) tellRoute(p.device, i, r.pages() - 1)
        }
        h.keep()
        h.world.changed()
    }

    private fun tellRoute(device: Long, i: Item, page: Int) {
        val name = "$device/${i.id}/$page"
        val old = pages[name]
        if (old != null && h.mail.all().contains(old)) h.mail.done(old, ByteArray(16)) // it had not arrived, and this one says more
        pages[name] = h.post(device, Hearth.inside(TRACK, ByteBuffer.allocate(8 + Route.SIZE).putLong(i.id).put(route(i).page(page)).array()), 0, false)
    }

    private fun walks(from: Tribe.Person?, b: ByteBuffer, plan: Boolean): Boolean {
        val i = h.story.get(b.getLong()) ?: return false
        // Only their own phone says where they are, and not one that came later and nobody here knows.
        if (i.kind != Item.OUTING || from == null || i.author != from.id || h.unproven.contains(from.device) && !i.guest) return true
        val r = route(i)
        val before = r.over
        val news = if (plan) r.sheet(Hearth.read(b, ByteArray(Plan.SIZE))) else r.hear(b, h.world.now())
        if (!news) return true
        walked.add(i)
        h.keep()
        if (r.on(h.world.now())) guard(i)
        if (r.over && !before) h.world.back(i)
        h.world.changed()
        return true
    }

    /** Whoever goes out wants to know that somebody would really be warned. */
    private fun guard(i: Item) {
        val p = h.tribe.get(i.author)
        val can = h.world.canWarn()
        if (i.author == h.me || p == null || p.gone || !h.peers.ready(p.device) || guarding[i.id] == can) return
        guarding[i.id] = can
        h.post(p.device, Hearth.inside(GUARD, ByteBuffer.allocate(9).putLong(i.id).put(if (can) 1 else 0).array()), 0, false)
    }

    /** Who should be back by now. Each is said once: to ourselves when the time comes, about the others half an hour later. */
    fun late(shown: Boolean): MutableList<Item> {
        synchronized(h) {
            val out = ArrayList<Item>()
            for (i in outings()) {
                val r = route(i)
                guard(i)
                if (!shown) continue // it counts as said only when somebody can see it
                if (r.warned || !r.late(h.world.now(), if (i.author == h.me) 0 else Route.GRACE)) continue
                r.warned = true
                walked.add(i)
                out.add(i)
            }
            if (out.isNotEmpty()) h.keep()
            return out
        }
    }

    override fun knows(kind: Int) = kind == TRACK || kind == PLAN || kind == GUARD

    override fun hear(kind: Int, from: Tribe.Person?, b: ByteBuffer) = if (kind == GUARD) guarded(from, b) else walks(from, b, kind == PLAN)

    private fun guarded(from: Tribe.Person?, b: ByteBuffer): Boolean {
        val i = h.story.get(b.getLong())
        if (from == null || i == null || i.kind != Item.OUTING || i.author != h.me || !i.isFor(from.id)) return true
        route(i).guards[from.id] = b.get().toInt() == 1
        walked.add(i)
        h.keep()
        h.world.changed()
        return true
    }

    override fun sent(device: Long, i: Item) {
        if (i.kind != Item.OUTING) return
        val r = route(i)
        for (n in 0 until r.pages()) tellRoute(device, i, n)
        if (r.plan != null) for (s in r.sheets) h.post(device, Hearth.inside(PLAN, ByteBuffer.allocate(8 + Plan.SIZE).putLong(i.id).put(s!!).array()), 0, false)
    }

    override fun erased(i: Item) {
        if (i.kind != Item.OUTING) return
        routes.remove(i.id)
        walked.remove(i)
        h.disk.file(file(i)).delete()
    }

    override fun save() {
        for (i in walked) h.disk.save(file(i), route(i).pack())
        walked.clear()
    }

    private companion object {
        const val TRACK = 19 // envelopes
        const val PLAN = 20
        const val GUARD = 22
    }
}
