package app.lumbre

import java.nio.ByteBuffer
import java.util.TreeSet

/**
 * One message: words, voice, a photo, a video or an outing. It is born with the list of the people it is for, and that list never changes:
 * whoever joins later does not see it, and there is no way to show it to them.
 */
class Item {
    @JvmField var kind = 0
    @JvmField var author = 0
    @JvmField var id = 0L
    @JvmField var time = 0L
    @JvmField var family = false        // it was for everybody in the tribe at that moment
    @JvmField var list = IntArray(0)    // everybody it is for, the author too, in order
    @JvmField var text = ""
    @JvmField var voice: ByteArray? = null // which recording, photo or video
    @JvmField var key: ByteArray? = null   // and the key that opens it
    @JvmField var size = 0              // of a photo or a video
    @JvmField var wide = 0
    @JvmField var high = 0
    @JvmField var due = 0L              // when they expect to be back from an outing. Where they are is in Route

    // Only on this phone:
    @JvmField var fresh = false         // not looked at yet
    @JvmField var guest = false         // from a phone in the author's place that nobody here has said is theirs
    @JvmField var unsure = false        // handed back by somebody else, and the author has not confirmed it yet
    @JvmField var whole = false         // every piece of the recording is here
    @JvmField var length = 0            // of a recording, in tenths of a second
    @JvmField val sent: MutableSet<Int> = TreeSet()    // people we have sealed an envelope for
    @JvmField val reached: MutableSet<Int> = TreeSet() // people who have it

    @Volatile @JvmField var withdrawn = false // invalidates queued playback of an earlier instance

    fun marker(): Item {
        val m = Item()
        m.kind = DELETED
        m.author = author
        m.time = time
        m.id = id
        m.family = family
        m.list = list.copyOf()
        m.voice = voice // opaque transfer id only, never the media key
        return m
    }

    fun media() = kind == PHOTO || kind == VIDEO

    fun pieces() = (size + Packet.BIG - 1) / Packet.BIG

    fun isFor(person: Int) = list.binarySearch(person) >= 0

    /** Messages for the same people form one conversation. Those for the whole tribe are always number 0. */
    fun circle(): Long = if (family) 0 else circle(list)

    /** What goes inside each envelope. */
    fun pack(): ByteArray {
        val b = ByteBuffer.allocate(Note.INSIDE).put(kind.toByte()).putLong(id).putInt(author).putLong(time)
            .put(if (family) 1 else 0).put(list.size.toByte())
        for (p in list) b.putInt(p)
        if (kind == DELETED) voice?.let { b.put(1).put(it) }
        else if (kind != TEXT && kind != OUTING) b.put(voice!!).put(key!!)
        if (kind == OUTING) b.putLong(due)
        if (media()) b.putInt(size).putShort(wide.toShort()).putShort(high.toShort())
        if (kind == TEXT || kind == OUTING) b.put(text.toByteArray())
        return b.array()
    }

    companion object {
        const val TEXT = 1 // the numbers between are taken, see Hearth
        const val VOICE = 2
        const val PHOTO = 9
        const val VIDEO = 10
        const val DELETED = 12
        const val OUTING = 18
        private const val HEAD = 1 + 8 + 4 + 8 + 1 + 1
        private const val EPOCH = 1_600_000_000_000L // nobody used Lumbre before 2020
        const val PEOPLE = 24
        const val MOST = 30 shl 20 // 30 MB

        @JvmStatic
        fun circle(list: IntArray): Long {
            var h = 1125899906842597L
            for (p in list) h = 31 * h + p
            return if (h == 0L) 1 else h
        }

        @JvmStatic
        fun room(people: Int) = Note.INSIDE - HEAD - 4 * people

        /** Null if it makes no sense. */
        @JvmStatic
        fun unpack(raw: ByteArray): Item? {
            val b = ByteBuffer.wrap(raw)
            val i = Item()
            i.kind = b.get().toInt()
            i.id = b.getLong()
            i.author = b.getInt()
            i.time = b.getLong()
            i.family = b.get().toInt() == 1
            val n = b.get().toInt()
            val words = i.kind == TEXT || i.kind == OUTING
            if (!words && i.kind != VOICE && !i.media() && i.kind != DELETED || n < 1 || n > PEOPLE) return null
            i.list = IntArray(n)
            for (k in 0 until n) {
                i.list[k] = b.getInt()
                if (k > 0 && i.list[k] <= i.list[k - 1]) return null
            }
            if (!i.isFor(i.author) || i.time < EPOCH) return null
            if (i.kind == DELETED) {
                if (b.get().toInt() == 1) i.voice = take(b, 16)
            } else if (!words) {
                i.voice = take(b, 16)
                i.key = take(b, 32)
                if (i.media()) {
                    i.size = b.getInt()
                    i.wide = b.getShort().toInt()
                    i.high = b.getShort().toInt()
                    if (i.size < 1 || i.size > MOST) return null
                }
            } else {
                if (i.kind == OUTING) {
                    i.due = b.getLong()
                    if (!Route.sane(i.time, i.due)) return null
                }
                i.text = Note.clean(take(b, b.remaining()))
            }
            return i
        }

        private fun take(b: ByteBuffer, n: Int): ByteArray {
            val raw = ByteArray(n)
            b.get(raw)
            return raw
        }
    }
}
