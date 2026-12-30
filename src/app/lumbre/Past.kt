package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeSet

/**
 * What we said to each other, back on a new phone. Whoever has it gives it, page by page, and only after saying face to face
 * that it is us. Hearth calls these with its lock taken.
 */
class Past(private val h: Hearth) {
    private val trusted = HashSet<Long>()               // new phones that may have their history back
    private val sources = LinkedHashMap<Long, String>() // who offers us our history, and how far we are
    private val asking = HashSet<Long>()
    private val batch = HashMap<Long, TreeSet<String>>() // what has come of the page we asked for, over several tries

    fun returning() = sources.isNotEmpty()

    fun busy() = asking.isNotEmpty()

    /** Those that stopped half way. */
    fun stuck() = sources.keys.count { h.patience.tried(it) }

    /** Does this phone give us our past? Only then may it hand us the words of others. */
    fun source(device: Long) = sources.containsKey(device)

    /** One of its messages has come. */
    fun came(device: Long, i: Item) {
        batch.getOrPut(device) { TreeSet() }.add(Story.place(i.time, i.id))
    }

    /** It is them: their new phone may have what we said to each other. */
    fun trust(device: Long) {
        trusted.add(device)
        h.dirtyTribe = true
        if (h.peers.ready(device)) h.post(device, Hearth.inside(OFFER, ByteArray(0)), 0, false)
    }

    /** Somebody would give us our past. False if it has to wait. */
    fun offered(device: Long): Boolean {
        if (source(device)) return true
        if (!h.first.returning()) return true // we have lost nothing: nobody has a past to give us
        if (!h.world.near(device)) return false // it comes back when we meet
        sources[device] = Story.place(0, 0)
        h.dirtyTribe = true
        ask(device)
        return true
    }

    /** All of them once more. */
    fun retry() {
        for (device in ArrayList(sources.keys)) ask(device)
    }

    fun ask(device: Long, left: Int = 6) {
        val at = sources[device]
        if (at == null || !h.peers.ready(device) || !h.patience.due(device) || left == 6 && !asking.add(device)) return
        if (left == 0) {
            asking.remove(device)
            h.patience.failed(device)
            return
        }
        h.hand(device, Hearth.inside(ASK, at.toByteArray()))
        h.later(5000) { if (at == sources[device]) ask(device, left - 1) }
    }

    fun give(p: Tribe.Person, b: ByteBuffer) {
        if (!trusted.contains(p.device)) return
        val at = place(b) ?: return
        val some = h.story.with(p.id, at, BATCH, h.me)
        for (i in some) {
            h.hand(p.device, i.pack())
            h.sealOf(i)?.let { h.hand(p.device, it) }
        }
        val end = some.lastOrNull()?.let { Story.place(it.time, it.id) } ?: at
        h.hand(p.device, Hearth.inside(END, ByteBuffer.allocate(64 + 4).put(at.toByteArray()).put(end.toByteArray()).putInt(some.size).array()))
    }

    /** The end of a page. True if all of it is here, and we go on to the next one. */
    fun next(device: Long, b: ByteBuffer): Boolean {
        val from = place(b)
        val to = place(b)
        if (from == null || to == null || from > to) return false
        val count = b.getInt()
        val came = batch[device] ?: TreeSet()
        if (from != sources[device] || came.subSet(from, false, to, true).size < count) return false // some got lost: the timer asks again
        h.dirtyTribe = true
        batch.remove(device)
        asking.remove(device)
        h.patience.forget(device)
        if (count == 0) sources.remove(device)
        else {
            sources[device] = to
            ask(device)
        }
        h.keep()
        return true
    }

    fun size() = 8 + 8 * trusted.size + 40 * sources.size

    fun pack(b: ByteBuffer) {
        b.putInt(trusted.size)
        for (d in trusted) b.putLong(d)
        b.putInt(sources.size)
        for ((device, at) in sources) b.putLong(device).put(at.toByteArray())
    }

    fun unpack(b: ByteBuffer) {
        repeat(b.getInt()) { trusted.add(b.getLong()) }
        repeat(b.getInt()) {
            val device = b.getLong()
            sources[device] = String(Hearth.read(b, ByteArray(32)))
        }
    }

    companion object {
        const val OFFER = 5 // envelopes
        const val ASK = 6
        const val END = 7
        private const val BATCH = 20

        /** A place in a history, or null if it is not one. */
        private fun place(b: ByteBuffer): String? {
            val s = String(Hearth.read(b, ByteArray(32)), Charsets.ISO_8859_1)
            return if (s.matches(Regex("[0-9a-f]{32}"))) s else null
        }
    }
}
