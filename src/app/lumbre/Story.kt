package app.lumbre

import java.nio.ByteBuffer
import java.util.Locale
import java.util.TreeMap
import kotlin.math.max

/** Everything ever said to us, until we delete it. Kept in one file per month, so old months are never rewritten. */
class Story(private val disk: Disk) {
    private val all = TreeMap<String, Item>() // in order of time
    private val byId = HashMap<Long, Item>()
    private val byVoice = HashMap<String, Item>()
    private val dirty = HashSet<Long>()
    private val partial = HashSet<Item>() // photos and videos that are not here yet
    @JvmField val markers: MutableSet<Item> = HashSet()
    private val news = HashSet<Item>()    // not looked at yet
    @JvmField var changes = 0             // one more each time that something is different

    init {
        for (name in disk.names("story-")) {
            val b = ByteBuffer.wrap(disk.load(name) ?: ByteArray(0))
            while (b.hasRemaining()) {
                val one = ByteArray(Note.INSIDE)
                b.get(one)
                val i = Item.unpack(one)
                val flags = b.get().toInt()
                val length = b.getShort().toInt()
                val sent = read(b)
                val reached = read(b)
                if (i == null) continue
                i.fresh = flags and 1 != 0
                i.whole = flags and 2 != 0
                i.unsure = flags and 4 != 0
                i.guest = flags and 8 != 0
                i.length = length
                i.sent.addAll(sent)
                i.reached.addAll(reached)
                put(i)
            }
        }
    }

    private fun read(b: ByteBuffer): Set<Int> {
        val s = HashSet<Int>()
        repeat(b.get().toInt()) { s.add(b.getInt()) }
        return s
    }

    private fun put(i: Item) {
        all[place(i.time, i.id)] = i
        byId[i.id] = i
        if (i.kind == Item.DELETED) markers.add(i)
        if (i.fresh) news.add(i)
        if (i.media() && !i.whole) partial.add(i)
        i.voice?.let { if (i.kind != Item.DELETED || !byVoice.containsKey(Voices.name(it))) byVoice[Voices.name(it)] = i }
    }

    fun add(i: Item): Boolean {
        if (byId.containsKey(i.id)) return false
        put(i)
        touch(i)
        return true
    }

    fun touch(i: Item) {
        changes++
        dirty.add(i.time / MONTH)
        if (!i.fresh) news.remove(i)
        if (i.whole) partial.remove(i)
        else if (i.media() && byId[i.id] === i) partial.add(i)
    }

    fun delete(i: Item) {
        all.remove(place(i.time, i.id))
        byId.remove(i.id)
        markers.remove(i)
        news.remove(i)
        partial.remove(i)
        i.voice?.let { byVoice.remove(Voices.name(it), i) }
        touch(i)
    }

    /** What nobody has looked at yet in one conversation, the oldest first. A button touched by mistake is no message. */
    fun unread(circle: Long): MutableList<Item> {
        val out = news.filterTo(ArrayList()) { it.circle() == circle && !(it.kind == Item.VOICE && it.length > 0 && it.length < 5) }
        out.sortWith(compareBy({ it.time }, { it.id }))
        return out
    }

    /** The conversations where something waits. */
    fun waiting(): MutableSet<Long> = news.mapTo(HashSet()) { it.circle() }

    fun get(id: Long): Item? = byId[id]

    /** Is there a message for this recording? */
    fun knows(voice: String) = byVoice.containsKey(voice)

    fun byVoice(voice: ByteArray): Item? = byVoice[Voices.name(voice)]

    fun all(): Collection<Item> = all.values

    fun since(time: Long): MutableList<Item> = ArrayList(all.tailMap(place(max(0, time), 0)).values)

    /** Some messages that a person took part in, right after a given place. For giving a history back. */
    fun with(person: Int, after: String, most: Int, me: Int): MutableList<Item> {
        val out = ArrayList<Item>()
        for (i in all.tailMap(after, false).values) {
            if (out.size == most) break
            if (i.isFor(person) && (i.kind != Item.DELETED || i.author == me)) out.add(i)
        }
        return out
    }

    fun circle(circle: Long, search: String): MutableList<Item> {
        val s = low(search.trim { it <= ' ' })
        return all.values.filterTo(ArrayList()) { it.circle() == circle && (s.isEmpty() || low(it.text).contains(s)) }
    }

    private fun low(s: String) = s.lowercase(Locale.getDefault())

    /** The last message of every conversation, newest conversation first. */
    fun circles(): MutableList<Item> {
        val last = LinkedHashMap<Long, Item>()
        for (i in all.descendingMap().values) if (!last.containsKey(i.circle())) last[i.circle()] = i
        return ArrayList(last.values)
    }

    /** Photos and videos that we do not have yet, newest first. */
    fun partial(): MutableList<Item> {
        val out = ArrayList(partial)
        out.sortByDescending { it.time }
        return out
    }

    /** When the latest message was said, as far as we know. */
    fun latest(): Long = if (all.isEmpty()) 0L else all.lastEntry().value.time

    fun talked(me: Int): Boolean {
        var we = false
        var they = false
        for (i in all.values) {
            if (i.author == me) we = true
            else they = true
            if (we && they) return true
        }
        return false
    }

    /** What we have not heard or read yet from one person: how many voices, and how much of everything else. */
    fun waiting(author: Int): IntArray {
        val n = IntArray(2)
        for (i in news) if (i.author == author) n[if (i.kind == Item.VOICE) 0 else 1]++
        return n
    }

    /** Of what waits: what several can read, or what is between two. */
    fun fresh(shared: Boolean) = news.count { (it.family || it.list.size > 2) == shared }

    /** Everything that waits, or only what waits in one conversation. */
    fun fresh(circle: Long?) = news.count { circle == null || it.circle() == circle }

    fun save() {
        for (month in dirty) {
            val some = all.subMap(place(month * MONTH, 0), place((month + 1) * MONTH, 0)).values
            val b = ByteBuffer.allocate(some.sumOf { Note.INSIDE + 5 + 4 * (it.sent.size + it.reached.size) })
            for (i in some) {
                b.put(i.pack()).put(((if (i.fresh) 1 else 0) or (if (i.whole) 2 else 0) or (if (i.unsure) 4 else 0) or (if (i.guest) 8 else 0)).toByte()).putShort(i.length.toShort())
                for (s in listOf(i.sent, i.reached)) {
                    b.put(s.size.toByte())
                    for (p in s) b.putInt(p)
                }
            }
            disk.save("story-$month", b.array())
        }
        dirty.clear()
    }

    companion object {
        private const val MONTH = 30 * Keys.DAY

        @JvmStatic
        fun place(time: Long, id: Long) = String.format("%016x%016x", time, id)
    }
}
