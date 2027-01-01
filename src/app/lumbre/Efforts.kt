package app.lumbre

import java.nio.ByteBuffer

/** Our own walks and runs, sealed on this phone in a place of their own: no tribe knows of them, and none of them goes when a tribe does. */
class Efforts(private val disk: Disk) {
    private fun ids(): MutableList<Long> {
        val b = ByteBuffer.wrap(disk.load(LIST) ?: return ArrayList())
        val all = ArrayList<Long>()
        while (b.remaining() >= 8) all.add(b.getLong())
        return all
    }

    private fun ids(all: List<Long>) {
        val b = ByteBuffer.allocate(8 * all.size)
        for (id in all) b.putLong(id)
        disk.save(LIST, b.array())
    }

    private fun head(id: Long) = disk.hide("$id")

    private fun block(id: Long, n: Int) = disk.hide("$id.$n") // the name of the file does not say when we went out

    private fun blocks(points: Int) = (points + Effort.BLOCK - 1) / Effort.BLOCK

    /** The latest first, without their points. */
    @Synchronized
    fun all(): List<Effort> = ids().mapNotNull { id -> disk.load(head(id))?.let { Effort.read(it) }?.first }.sortedByDescending { it.id }

    /** With all its points, or null if some of them are gone. */
    @Synchronized
    fun load(id: Long): Effort? {
        if (id !in ids()) return null
        val (e, count) = Effort.read(disk.load(head(id)) ?: return null) ?: return null
        for (n in 0 until blocks(count)) e.fill(disk.load(block(id, n)) ?: return null)
        while (e.points.size > count) e.points.removeAt(e.points.size - 1) // written a moment before the head
        if (e.points.size < count) return null
        e.filled()
        written[id] = count
        return e
    }

    /** The one that has not ended, or null. */
    @Synchronized
    fun open(): Effort? = all().firstOrNull { !it.over }?.let { load(it.id) }

    private val written = HashMap<Long, Int>() // how many points are on the disk. Full blocks do not change any more

    /**
     * Keeps it as it is now. The head says how many points there are. It goes last, or first if there are fewer than before: whenever the power goes,
     * it never promises more than there is. Where we were after the end goes from the disk too, and not only from the list.
     */
    @Synchronized
    fun save(e: Effort) {
        val all = ids()
        if (e.id !in all) {
            all.add(e.id)
            ids(all)
        }
        val size = e.points.size
        val was = written[e.id] ?: 0
        if (size < was) disk.save(head(e.id), e.head())
        for (n in minOf(was, size) / Effort.BLOCK until blocks(size)) disk.save(block(e.id, n), e.block(n))
        for (n in blocks(size) until blocks(was)) disk.file(block(e.id, n)).delete()
        disk.save(head(e.id), e.head())
        written[e.id] = size
    }

    /** All that there is of it. */
    @Synchronized
    fun delete(id: Long) {
        disk.file(head(id)).delete()
        var n = 0
        while (disk.file(block(id, n)).delete()) n++
        written.remove(id)
        ids(ids().filter { it != id })
    }

    companion object {
        private const val LIST = "list"
    }
}
