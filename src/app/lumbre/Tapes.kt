package app.lumbre

import java.util.BitSet

/**
 * What is said with the voice. Each piece goes out as soon as it is spoken, and whoever missed some asks for them when somebody greets.
 * Hearth calls these with its lock taken, except sound, which takes it for a moment.
 */
class Tapes(private val h: Hearth) {
    private val strange = LinkedHashSet<String>() // recordings without a message
    private var fetching: ByteArray? = null       // the one that we are asking for, one at a time
    private var puzzle: ByteArray? = null         // the last one whose key we do not have

    init {
        strange.addAll(h.voices.oldest())
        strange.removeIf { h.story.knows(it) }
    }

    fun busy() = fetching != null

    /** It has been deleted: nobody waits for it any more. */
    fun erased(voice: ByteArray) {
        if (fetching.contentEquals(voice)) fetching = null
        strange.remove(Voices.name(voice))
    }

    /** The key of a recording has come, perhaps after some of its pieces. */
    fun known(i: Item) {
        val voice = i.voice!!
        val have = h.voices.clip(voice).have
        var n = have.nextSetBit(0)
        while (n >= 0) {
            if (sound(i, n) == null) h.voices.drop(voice, n) // not the author's: the real one can still come
            else say(i, n)
            n = have.nextSetBit(n + 1)
        }
        finished(voice)
    }

    /** Starts a spoken message. The key goes first, so that it can be heard live. */
    fun speak(to: Set<Int>): Item? {
        if (h.me == 0 || h.closed) return null
        val i = h.item(Item.VOICE, to)
        i.voice = Keys.random(16)
        i.key = Keys.random(32)
        h.story.add(i)
        h.deliver(i)
        h.keep()
        return i
    }

    fun piece(i: Item, n: Int, audio: ByteArray, stream: ByteArray) {
        if (i.withdrawn) return
        val voice = i.voice!!
        val sealed = Hearth.crypt(true, i.key!!, n, audio)!!
        h.voices.put(voice, n, sealed, h.world.now())
        h.world.send(spoken(voice, n, sealed), stream, n, h.current())
        if (n == 2 || n == 8) for (e in h.mail.all()) if (e.item == i.id) h.send(e) // without the key nobody hears it live, so it goes again
    }

    fun over(i: Item, n: Int, stream: ByteArray) {
        if (i.withdrawn) return
        val voice = i.voice!!
        h.voices.end(voice, n)
        i.length = n
        i.whole = true
        h.voices.print(voice, n)?.let { h.voices.seal(voice, it) }
        h.story.touch(i)
        val p = h.packet(Packet.OVER)
        p.voice = voice
        p.n = n
        h.world.send(p, stream, n, h.current())
        for (id in i.sent) h.tribe.get(id)?.let { h.tellSeal(it.device, i) }
        h.keep()
        h.world.changed()
    }

    private fun spoken(voice: ByteArray, n: Int, sealed: ByteArray): Packet {
        val p = h.packet(Packet.TALK)
        p.voice = voice
        p.n = n
        p.audio = sealed.copyOf(Packet.CHUNK)
        p.tag = sealed.copyOfRange(Packet.CHUNK, sealed.size)
        return p
    }

    /** The sound of a recording, piece by piece; null where one is missing. */
    fun sound(i: Item, n: Int): ByteArray? {
        val sealed = synchronized(h) { h.voices.get(i.voice!!, n) } ?: return null
        return Hearth.crypt(false, i.key!!, n, sealed)
    }

    fun listen(p: Packet, now: Long) {
        val sealed = p.audio + p.tag
        val i = h.story.byVoice(p.voice)
        if (i != null && Hearth.crypt(false, i.key!!, p.n, sealed) == null) return // not genuine
        if (!h.voices.put(p.voice, p.n, sealed, now)) return
        if (i == null) keepStrange(Voices.name(p.voice))
        else strange.remove(Voices.name(p.voice))
        if (i != null) say(i, p.n)
        else if (!p.voice.contentEquals(puzzle)) { // perhaps the envelope with the key got lost: a hello brings it
            puzzle = p.voice
            for (wait in longArrayOf(400, 1800)) h.later(wait) { if (h.story.byVoice(p.voice) == null) h.hello() }
        }
    }

    /** Recordings whose message we do not have may be for others, but there cannot be any number of them. */
    private fun keepStrange(voice: String) {
        if (!strange.add(voice) || strange.size <= STRANGE) return
        strange.removeIf { h.story.knows(it) }
        while (strange.size > STRANGE) {
            val oldest = strange.first()
            strange.remove(oldest)
            h.voices.delete(oldest)
        }
    }

    private fun say(i: Item, n: Int) {
        sound(i, n)?.let { h.world.piece(i, n, it) }
    }

    fun finished(voice: ByteArray) {
        val i = h.story.byVoice(voice)
        val c = h.voices.clip(voice)
        if (i == null || c.end < 0) return
        if (!i.whole && h.voices.spoilt(voice)) {
            h.again(i)
            h.patience.failed(i.id)
            return
        }
        if (i.length != c.end || i.whole != c.whole()) {
            i.length = c.end
            i.whole = c.whole()
            h.story.touch(i)
            h.keep()
        }
        h.world.over(i)
        h.world.changed()
    }

    /** Asks for the recordings we should have but do not, one at a time. Called only when another phone has just greeted us. */
    fun fetch() {
        val now = h.world.now()
        if (fetching != null || h.closed) return
        for (i in h.story.since(now - Voices.KEEP)) if (i.kind == Item.VOICE && !i.whole && h.patience.due(i.id)) {
            val voice = i.voice!!
            val c = h.voices.clip(voice)
            if (c.whole()) finished(voice)
            if (c.whole() || now - c.heard < 4000 || now - i.time < 4000) continue
            fetching = voice
            fetchMore(i, 3)
            return
        }
    }

    private fun fetchMore(i: Item, left: Int) {
        if (i.withdrawn) return
        val voice = i.voice!!
        val c = h.voices.clip(voice)
        val has = c.have.cardinality()
        if (c.whole()) {
            fetching = null
            h.patience.forget(i.id)
            finished(voice) // or it was not the author's, and we try later
            fetch()
            return
        }
        if (left == 0) {
            fetching = null
            h.patience.failed(i.id)
            return
        }
        val p = h.packet(Packet.WANT)
        p.voice = voice
        p.n = c.end
        c.have.toByteArray().copyInto(p.audio)
        h.world.send(p, Keys.random(16), 0, h.current())
        h.later(4000) { fetchMore(i, if (h.voices.clip(voice).have.cardinality() > has) 3 else left - 1) }
    }

    fun serve(p: Packet, now: Long) {
        if (h.tribe.byDevice(p.member) == null || h.closed) return
        val c = h.voices.clip(p.voice)
        val lacks = c.have.clone() as BitSet
        lacks.andNot(BitSet.valueOf(p.audio.copyOf((Ear.MAX + 7) / 8)))
        if (lacks.isEmpty() && (c.end < 0 || p.n == c.end)) return
        // the author first: theirs are the true ones
        h.later(if (h.story.byVoice(p.voice)?.author == h.me) 50L else 200L + Keys.RANDOM.nextInt(1000)) {
            if (!h.retired(p.voice) && c.heard <= now) answer(p.voice, lacks, c.end) // or else another phone is already answering
        }
    }

    private fun answer(voice: ByteArray, lacks: BitSet, count: Int) {
        val stream = Keys.random(16)
        var sent = 0
        var n = lacks.nextSetBit(0)
        while (n >= 0 && sent < 60) {
            h.voices.get(voice, n)?.let { h.world.send(spoken(voice, n, it), stream, sent++, h.current()) }
            n = lacks.nextSetBit(n + 1)
        }
        if (count < 0) return
        val end = h.packet(Packet.OVER)
        end.voice = voice
        end.n = count
        h.world.send(end, stream, sent, h.current())
    }

    companion object {
        private const val STRANGE = 100
    }
}
