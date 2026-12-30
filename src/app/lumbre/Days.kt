package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeSet

/**
 * The days on which we have been next to somebody: their phone spoke to ours itself, over Bluetooth or the same Wi-Fi.
 * Only the day, only for the pets, and only here: it is never sent. Whoever switches the pets off, forgets it.
 */
class Days(h: Hearth) : Part(h) {
    private var all: HashMap<Int, TreeSet<Int>>? = null
    private var dirty = false
    private var off = false
    @JvmField var changes = 0

    /** This phone is here. It says so all the time, and once a day is enough. */
    fun seen(device: Long) {
        synchronized(h) {
            val p = h.tribe.byDevice(device)
            if (off || h.closed || p == null || p.gone || p.id == h.me) return
            val days = all().getOrPut(p.id) { TreeSet() }
            if (!days.add((h.world.now() / Keys.DAY).toInt())) return
            if (days.size > MOST) days.pollFirst()
            changed()
        }
    }

    fun on(yes: Boolean) {
        synchronized(h) {
            off = !yes
            if (yes || all().isEmpty()) return
            all().clear()
            changed()
        }
    }

    /** Hearth has its lock. */
    fun all(): MutableMap<Int, TreeSet<Int>> {
        all?.let { return it }
        val read = HashMap<Int, TreeSet<Int>>()
        all = read
        val b = ByteBuffer.wrap(h.disk.load("days") ?: return read)
        while (b.remaining() >= 8) read.getOrPut(b.getInt()) { TreeSet() }.add(b.getInt())
        return read
    }

    private fun changed() {
        changes++
        dirty = true
        h.keep()
    }

    override fun save() {
        if (!dirty) return
        dirty = false
        val all = all()
        all.keys.removeIf { h.tribe.get(it)?.gone != false }
        val b = ByteBuffer.allocate(8 * all.values.sumOf { it.size })
        for ((person, days) in all) for (day in days) b.putInt(person).putInt(day)
        h.disk.save("days", b.array())
    }

    override fun knows(kind: Int) = false

    override fun hear(kind: Int, from: Tribe.Person?, b: ByteBuffer) = true

    private companion object {
        const val MOST = 400 // for each person
    }
}
