package app.lumbre

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.BitSet
import kotlin.math.max
import kotlin.math.min

/**
 * Photos and videos. Nobody is sent one without asking: the message says that it exists, and each phone fetches it from somebody
 * on the list, the author first, then the others. Photos come by themselves, videos only over a free connection or if tapped.
 * Hearth calls these with its lock taken, except share and read, which may take long and only take it now and then.
 */
class Album(private val h: Hearth) {
    private val wished = HashSet<Long>()  // videos that somebody has tapped
    private var pulling: Item? = null     // what is coming now, one at a time
    private var lenders = ArrayList<Long>() // the phones that may have it
    private var silences = 0
    private var came = 0
    private var round = 0
    private var lastCame = 0L

    fun busy() = pulling != null

    /** Should be here by now, and is not. */
    fun missing(i: Item, age: Long) = !i.whole && pulling !== i && age > Hearth.LATE && (i.kind == Item.PHOTO || age < Voices.KEEP && wished.contains(i.id))

    /** It has been deleted. */
    fun erased(i: Item) {
        if (pulling === i) stop()
        wished.remove(i.id)
    }

    /** Seals a photo or a video, keeps it, and tells the others that it is here. Null if there is no room for it. */
    @Throws(IOException::class)
    fun share(kind: Int, from: InputStream, size: Int, wide: Int, high: Int, to: Set<Int>): Item? {
        val i = synchronized(h) {
            if (h.me == 0 || h.closed || size < 1 || size > Item.MOST) return null
            h.item(kind, to)
        }
        val voice = Keys.random(16)
        val key = Keys.random(32)
        i.voice = voice
        i.key = key
        i.size = size
        i.wide = wide
        i.high = high
        for (n in 0 until i.pieces()) {
            val piece = ByteArray(Packet.BIG)
            val want = min(Packet.BIG, size - n * Packet.BIG)
            var at = 0
            while (at < want) {
                val r = from.read(piece, at, want - at)
                if (r < 0) throw EOFException()
                at += r
            }
            val sealed = Hearth.crypt(true, key, n, piece)!!
            synchronized(h) {
                if (!h.media.put(voice, n, sealed, h.world.now())) {
                    h.media.delete(voice)
                    return null
                }
            }
        }
        synchronized(h) {
            h.media.end(voice, i.pieces())
            h.media.print(voice, i.pieces())?.let { h.media.seal(voice, it) }
            i.whole = true
            h.story.add(i)
            h.deliver(i)
            h.keep()
        }
        h.world.changed()
        return i
    }

    /** Part of a photo or video, opened. For players, which jump about. Returns how many bytes, or -1 at the end. */
    fun read(i: Item, at: Long, into: ByteArray, offset: Int, size: Int): Int {
        var done = 0
        while (done < size && at + done < i.size) {
            val here = at + done
            val n = (here / Packet.BIG).toInt()
            val from = (here % Packet.BIG).toInt()
            val sealed = synchronized(h) { h.media.get(i.voice!!, n) } ?: break
            val piece = Hearth.crypt(false, i.key!!, n, sealed) ?: break
            val k = min(size - done, min(Packet.BIG - from, (i.size - here).toInt()))
            piece.copyInto(into, offset + done, from, from + k)
            done += k
        }
        return if (done == 0 && size > 0) -1 else done
    }

    /** How much of it is here, in percent. */
    fun progress(i: Item): Int = if (i.whole) 100 else h.media.clip(i.voice!!).have.cardinality() * 100 / i.pieces()

    /** "Yes, bring me that video, whatever it costs." */
    fun wish(i: Item) {
        wished.add(i.id)
        h.patience.forget(i.id)
        pull()
        h.world.changed()
    }

    fun pull() {
        if (pulling != null || h.closed || h.me == 0) return
        val now = h.world.now()
        for (i in h.story.partial()) {
            val video = i.kind == Item.VIDEO
            if (video && now - i.time > Voices.KEEP || video && !wished.contains(i.id) && !h.world.roomy() || !h.patience.due(i.id)) continue
            lenders = ArrayList()
            for (id in i.list) {
                val p = h.tribe.get(id)
                if (id == h.me || p == null || p.gone || !p.awake(now)) continue
                lenders.add(if (id == i.author) 0 else lenders.size, p.device)
            }
            if (lenders.isEmpty()) continue
            pulling = i
            silences = 0
            h.world.follow(i.voice!!, true)
            borrow(i)
            return
        }
    }

    private fun borrow(i: Item) {
        val voice = i.voice!!
        val c = h.media.clip(voice)
        h.media.end(voice, i.pieces())
        if (h.media.spoilt(voice)) {
            h.again(i)
            h.patience.failed(i.id)
            stop()
            return
        }
        if (c.whole()) {
            i.whole = true
            h.story.touch(i)
            h.patience.forget(i.id)
            wished.remove(i.id)
            stop()
            return
        }
        if (silences >= max(6, 3 * lenders.size)) { // everybody was asked three times, and a single one six
            h.patience.failed(i.id)
            stop()
            return
        }
        val base = c.have.nextClearBit(0)
        val p = h.packet(Packet.WANT)
        p.voice = voice
        p.n = base
        ByteBuffer.wrap(p.tag).putLong(lenders[silences % lenders.size]).put(1)
        c.have.get(base, base + 8 * Packet.CHUNK).toByteArray().copyInto(p.audio)
        came = 0
        lastCame = h.world.now()
        h.world.send(p, Keys.random(16), 0, h.current())
        watch(++round)
    }

    /** Asks again as soon as the pieces stop coming: soon if some came, later if nobody answered. */
    private fun watch(mine: Int) {
        h.later(400) {
            val i = pulling
            val quiet = h.world.now() - lastCame
            if (round == mine && i != null) {
                if (came > 0 && quiet > 600) {
                    silences = 0
                    borrow(i)
                } else if (came == 0 && quiet > 3000) {
                    silences++ // somebody else, next time
                    borrow(i)
                } else watch(mine)
            }
        }
    }

    private fun stop() {
        pulling?.let { h.world.follow(it.voice!!, false) }
        pulling = null
        round++
        h.keep()
        h.world.changed()
        h.later(50) { pull() }
    }

    /** Somebody asks us for pieces. Only people on the list get them. */
    fun lend(p: Packet, who: Tribe.Person?) {
        if (who == null || h.closed || ByteBuffer.wrap(p.tag).getLong() != h.peers.me) return
        val i = h.story.byVoice(p.voice)
        if (i == null || !i.media() || !i.isFor(who.id) || !i.family && h.unproven.contains(who.device)) return
        val has = BitSet.valueOf(p.audio)
        val have = h.media.clip(p.voice).have
        val stream = Keys.random(16)
        var sent = 0
        var n = max(0, p.n) - 1
        while (sent < LOAN) {
            n = have.nextSetBit(n + 1)
            if (n < 0 || n >= p.n + 8 * Packet.CHUNK) break
            if (has.get(n - p.n)) continue
            val sealed = h.media.get(p.voice, n) ?: continue
            val out = h.packet(Packet.PIECE)
            out.voice = p.voice
            out.n = n
            out.audio = sealed.copyOf(Packet.BIG)
            out.tag = sealed.copyOfRange(Packet.BIG, sealed.size)
            out.near = p.offline || !h.online
            h.world.send(out, stream, sent++, h.current())
        }
    }

    fun receive(p: Packet, now: Long) {
        val i = if (p.big()) h.story.byVoice(p.voice) else null
        if (i == null || !i.media() || i.whole || p.n < 0 || p.n >= i.pieces()) return
        val sealed = p.audio + p.tag
        if (Hearth.crypt(false, i.key!!, p.n, sealed) == null || !h.media.put(p.voice, p.n, sealed, now) || pulling !== i) return
        if (came++ == 0) h.patience.forget(i.id) // it moves: the next stumble is a first one again
        lastCame = now
        silences = 0
        val left = i.pieces() - h.media.clip(p.voice).have.cardinality()
        if (came >= LOAN || left == 0) borrow(i)
        if (left % 64 == 0) h.world.changed()
    }

    companion object {
        private const val LOAN = 48 // pieces per request, 55 KB
    }
}
