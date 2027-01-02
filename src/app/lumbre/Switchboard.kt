package app.lumbre

import java.net.InetSocketAddress
import java.nio.ByteBuffer

/** Joins what belongs to a call: who rings (Calls), the keys and the roads (Wire), and the messages for one phone that nobody keeps (Hearth.live). No Android here. */
class Switchboard(private val world: World) : Calls.World {
    interface World {
        fun now(): Long

        fun later(ms: Long, what: Runnable)

        fun me(tribe: Int): Long

        /** To this phone and for now, sealed for it. */
        fun live(to: Peer, body: ByteArray)

        /** What only we two know about this call. Null if we have no key with them. */
        fun secret(with: Peer, about: ByteArray): ByteArray?

        /** Has the person of this phone allowed that the sound goes through the relay? */
        fun relays(): Boolean

        fun follow(tribe: Int, topic: String, yes: Boolean)

        fun relay(tribe: Int, topic: String, packet: ByteArray)

        fun straight(packet: ByteArray, to: InetSocketAddress)

        fun places(): List<InetSocketAddress>

        fun sound(number: Long, capture: Boolean, play: Boolean)

        fun changed()

        fun missed(c: Call)
    }

    val calls = Calls({ world.me(it) }, this)

    /** The one of the call that is now. */
    @Volatile var wire: Wire? = null
        private set
    private var number = 0L

    // ---------------------------------------------------------------- what Calls asks for

    override fun now() = world.now()

    override fun later(ms: Long, what: Runnable) = world.later(ms, what)

    override fun random() = Keys.RANDOM.nextLong()

    override fun send(to: Peer, kind: Calls.Kind, number: Long, mark: Long, why: Call.Why?) = world.live(to, body(kind.ordinal, why, number, mark).array())

    override fun sound(number: Long, capture: Boolean, play: Boolean) = world.sound(number, capture, play)

    override fun changed() {
        world.later(0) { look() } // not now: Calls is in the middle of something
        world.changed()
    }

    override fun missed(c: Call) = world.missed(c)

    private fun body(kind: Int, why: Call.Why?, number: Long, mark: Long): ByteBuffer =
        ByteBuffer.allocate(Hearth.LIVE).put(kind.toByte()).put((if (why == null) 0 else why.ordinal + 1).toByte()).putLong(number).putLong(mark)

    // ---------------------------------------------------------------- the wire of the call

    /** A wire for each call that may become one, from the moment that the other phone is there. So there are keys when somebody answers. */
    @Synchronized
    private fun look() {
        val c = calls.now
        val goes = c != null && c.state != Call.State.ENDED && c.state != Call.State.CALLING && c.state != Call.State.CHECKING
        if (wire != null && (!goes || c!!.number != number)) {
            wire!!.close()
            wire = null
        }
        if (!goes || wire != null) return
        number = c!!.number
        val caller = if (c.mine) world.me(c.peer.tribe) else c.peer.device
        val secret = world.secret(c.peer, ByteBuffer.allocate(24).putLong(caller).putLong(c.number).putLong(c.mark).array()) ?: return calls.end(c.number)
        wire = Wire(c.mine, secret, Ends(c)).also { it.begin() }
    }

    private inner class Ends(private val c: Call) : Wire.World {
        private val tribe = c.peer.tribe

        /** Nothing leaves for a call that is over, also if the wire has not noticed yet. */
        private fun goes() = calls.now === c && c.state != Call.State.ENDED

        override fun now() = world.now()

        override fun later(ms: Long, what: Runnable) = world.later(ms, what)

        override fun tell(what: ByteArray) {
            if (goes()) world.live(c.peer, body(WIRE, null, c.number, c.mark).put(what).array())
        }

        override fun relays() = world.relays()

        override fun listen(topic: String, yes: Boolean) = world.follow(tribe, topic, yes)

        override fun relay(topic: String, packet: ByteArray) {
            if (goes()) world.relay(tribe, topic, packet)
        }

        override fun straight(packet: ByteArray, to: InetSocketAddress) {
            if (goes()) world.straight(packet, to)
        }

        override fun places() = world.places()

        override fun up(yes: Boolean) = calls.line(c.number, yes)

        override fun failed() = calls.end(c.number)
    }

    /** Something that Hearth has opened: it comes from this phone. Hearth waits for nobody, so it is looked at afterwards. */
    fun hear(from: Peer, body: ByteArray) = world.later(0) { read(from, ByteBuffer.wrap(body)) }

    private fun read(from: Peer, b: ByteBuffer) {
        val kind = b.get().toInt()
        val why = Call.Why.entries.getOrNull(b.get() - 1)
        val number = b.getLong()
        val mark = b.getLong()
        if (kind == WIRE) {
            val c = calls.now
            if (c != null && c.number == number && c.peer == from && c.mark == mark) synchronized(this) { wire.takeIf { this.number == number } }?.told(b)
        } else Calls.Kind.entries.getOrNull(kind)?.let { calls.hear(from, it, number, mark, why) }
    }

    private companion object {
        const val WIRE = 7
    }
}
