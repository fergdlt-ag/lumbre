package app.lumbre

/** One phone in one tribe. The same person in another tribe is somebody else for us. */
data class Peer(@JvmField val tribe: Int, @JvmField val device: Long)

/** One attempt to talk with somebody, from the first ring to the end. Once it has ended it never comes back: a new one has a new number. */
class Call internal constructor(@JvmField val number: Long, @JvmField val peer: Peer, @JvmField val mine: Boolean, internal val began: Long) {
    enum class State { CHECKING, CALLING, RINGING, CONNECTING, TALKING, RECONNECTING, ENDED }

    enum class Why { HUNG_UP, DECLINED, NO_ANSWER, BUSY, LOST, GONE, CROSSED }

    @Volatile var state = if (mine) State.CALLING else State.CHECKING
        internal set

    /** Once it has ended. */
    var why: Why? = null
        internal set
    var muted = false
        internal set

    /** A normal phone call came, or the headphones went. Both directions are silent until the person says how to go on. */
    var held = false
        internal set

    /** When we began to talk. */
    var since = 0L
        internal set

    internal var asked = 0         // in which order we have asked those who call whether they are there. In a call of ours, when they said yes
    internal var mark = 0L         // of the one who is called, new for each attempt: who repeats it is calling now
    internal var tapped = mine     // somebody has touched "call" or "answer" on this phone, for this attempt
    internal var accepted = false  // and the other one has said the same
    internal var ready = false     // the way for the sound is open
    internal var down = 0L         // since when we do not hear the other phone
    internal var watched = false   // one clock for each attempt
}

/**
 * The calls of this phone: one at a time, whatever the tribe. It decides who rings, and when a microphone may be open. It knows nothing of sound, of Android,
 * nor of how the messages travel: whoever brings them has proved who sent them.
 *
 * A phone rings only after the caller has repeated what we have just sent: so an old invitation rings nowhere, and no clock has to be trusted.
 * The microphone needs a tap on this phone for this very call, and the word of the other phone.
 */
class Calls(private val me: (Int) -> Long, private val world: World) {
    enum class Kind { INVITE, HERE, PROOF, STILL, ANSWER, GO, END }

    interface World {
        fun now(): Long // goes on while the phone sleeps, and is never put back

        fun later(ms: Long, what: Runnable)

        fun random(): Long

        fun send(to: Peer, kind: Kind, number: Long, mark: Long, why: Call.Why?)

        /** From now on. Who opens a microphone asks "may" again once it is open, and before each piece of sound that goes out. */
        fun sound(number: Long, capture: Boolean, play: Boolean)

        fun changed()

        /** Somebody called while we were talking, or nobody answered here. */
        fun missed(c: Call)
    }

    /** The one on the screen: ringing, talking, or just over. */
    @Volatile var now: Call? = null
        private set

    private val checking = ArrayList<Call>()
    private val over = LinkedHashMap<Long, Call.Why>()
    private var asks = 0
    private var captures = false
    private var plays = false

    private val busy get() = now?.let { it.state != Call.State.ENDED } == true

    // ---------------------------------------------------------------- what the person does

    /** Null if we are talking already. */
    @Synchronized
    fun call(peer: Peer): Call? {
        expire()
        if (busy) return null
        val c = Call(world.random(), peer, true, world.now())
        now = c
        world.send(peer, Kind.INVITE, c.number, 0, null)
        watch(c)
        world.changed()
        return c
    }

    /** The number of the call that they saw: another one may have come in this moment. */
    @Synchronized
    fun answer(number: Long): Boolean {
        expire()
        val c = now
        if (c == null || c.number != number || c.mine || c.state != Call.State.RINGING) return false
        c.tapped = true
        c.state = Call.State.CONNECTING
        world.send(c.peer, Kind.ANSWER, c.number, c.mark, null)
        settle(c)
        return true
    }

    /** Hangs up, cancels or declines. */
    @Synchronized
    fun end(number: Long) {
        val c = now
        if (c == null || c.number != number || c.state == Call.State.ENDED) return
        finish(c, if (!c.mine && !c.tapped) Call.Why.DECLINED else Call.Why.HUNG_UP, true)
    }

    @Synchronized
    fun mute(number: Long, yes: Boolean) {
        val c = active(number) ?: return
        c.muted = yes
        settle(c)
    }

    /** The person has chosen where to go on hearing. */
    @Synchronized
    fun resume(number: Long) {
        val c = active(number) ?: return
        c.held = false
        settle(c)
    }

    /** What is over goes from the screen. */
    @Synchronized
    fun dismiss() {
        if (busy) return
        now = null
        world.changed()
    }

    // ---------------------------------------------------------------- what the phone says

    /** The way for the sound of this call is open, or broken. */
    @Synchronized
    fun line(number: Long, up: Boolean) {
        val c = active(number) ?: return
        c.ready = up
        if (c.state == Call.State.TALKING && !up) {
            c.state = Call.State.RECONNECTING
            c.down = world.now()
            watch(c)
        }
        settle(c)
    }

    /** A normal phone call, or the headphones are gone. */
    @Synchronized
    fun hold() {
        val c = now ?: return
        if (c.state == Call.State.ENDED || !c.tapped) return
        c.held = true
        settle(c)
    }

    /** This phone is no longer in the tribe, or was replaced; or we have left. */
    @Synchronized
    fun gone(which: (Peer) -> Boolean) {
        checking.removeAll { which(it.peer) }
        now?.let { if (it.state != Call.State.ENDED && which(it.peer)) finish(it, Call.Why.GONE, false) }
    }

    /** May the sound of this phone go out in this call, at this moment? */
    @Synchronized
    fun may(number: Long): Boolean {
        expire()
        return captures && now?.number == number
    }

    // ---------------------------------------------------------------- what the other phones say

    @Synchronized
    fun hear(from: Peer, kind: Kind, number: Long, mark: Long, why: Call.Why?) {
        expire()
        if (kind == Kind.INVITE) return invited(from, number)
        val c = (checking + listOfNotNull(now)).firstOrNull { it.number == number && it.peer == from && it.state != Call.State.ENDED }
        if (c == null) { // it is over here, or we have begun anew
            if (kind != Kind.END) world.send(from, Kind.END, number, mark, over[number] ?: Call.Why.LOST)
            return
        }
        if (kind == Kind.END) return finish(c, if (why == null || why == Call.Why.GONE) Call.Why.LOST else why, false)
        if (c.mine) when (kind) {
            Kind.HERE -> if (c.state == Call.State.CALLING && (c.mark == 0L || c.mark == mark)) {
                c.mark = mark
                world.send(from, Kind.PROOF, number, mark, null)
            }
            Kind.STILL -> if (c.state == Call.State.CALLING && mark == c.mark) {
                c.state = Call.State.RINGING
                world.changed()
            }
            Kind.ANSWER -> if (mark == c.mark && c.mark != 0L) { // perhaps once more, because our GO was lost
                if (!c.accepted) {
                    c.accepted = true
                    c.asked = ++asks
                    c.state = Call.State.CONNECTING
                }
                world.send(from, Kind.GO, number, mark, null)
                settle(c)
            }
            else -> {}
        } else if (mark == c.mark) when (kind) {
            Kind.PROOF -> proved(c)
            Kind.GO -> if (c.tapped && !c.accepted) {
                c.accepted = true
                settle(c)
            }
            else -> {}
        }
    }

    /** It may be an old one. So it changes nothing yet, not even if we are calling them. */
    private fun invited(from: Peer, number: Long) {
        over[number]?.let { return world.send(from, Kind.END, number, 0, it) }
        val n = now
        if (n != null && n.number == number) return
        var c = checking.firstOrNull { it.peer == from && it.number == number }
        if (c == null) {
            if (checking.size >= CROWD || checking.count { it.peer == from } >= 2) return // an old one does not push out the one that is real
            c = Call(number, from, false, world.now())
            c.mark = world.random()
            c.asked = ++asks
            checking.add(c)
            watch(c)
        }
        world.send(from, Kind.HERE, number, c.mark, null)
    }

    /** When two call each other, whose call stays? Both phones say the same. */
    private fun first(other: Peer) = me(other.tribe) < other.device

    /** They are calling at this moment. */
    private fun proved(c: Call) {
        if (c.state != Call.State.CHECKING) { // our answer was lost
            world.send(c.peer, Kind.STILL, c.number, c.mark, null)
            return
        }
        checking.remove(c)
        val n = now
        if (n != null && busy && n.peer == c.peer) {
            if (!n.mine || n.accepted) {
                // Who answers a question is there after it was asked. If that was before this call, it is an old answer that comes late.
                if (c.asked < n.asked) return finish(c, Call.Why.LOST, true)
                finish(n, Call.Why.LOST, false) // or else their Lumbre began anew, and ours has not noticed
            } else if (n.state == Call.State.RINGING || first(c.peer)) return finish(c, Call.Why.CROSSED, true) // they ring for us: so they no longer call
            else finish(n, Call.Why.CROSSED, true)
        }
        if (busy) {
            finish(c, Call.Why.BUSY, true)
            world.missed(c)
            return
        }
        c.state = Call.State.RINGING
        now = c
        world.send(c.peer, Kind.STILL, c.number, c.mark, null)
        world.changed()
    }

    // ---------------------------------------------------------------- time, and sound

    private fun active(number: Long): Call? {
        expire()
        return now?.takeIf { it.number == number && it.state != Call.State.ENDED }
    }

    /** Repeats what may have been lost, and ends what takes too long. All limits count from the beginning, so nobody can put them off. */
    private fun watch(c: Call) {
        if (c.watched) return
        c.watched = true
        world.later(AGAIN) { tick(c) }
    }

    /** Android may run a clock late, after what it should have stopped. So whatever happens looks first at what is over by now. */
    private fun expire() {
        checking.removeAll { world.now() - it.began >= CHECK } // who is really calling asks again
        val c = now ?: return
        val age = world.now() - c.began
        when (c.state) {
            Call.State.CALLING, Call.State.RINGING -> if (age >= RING) finish(c, Call.Why.NO_ANSWER, true)
            Call.State.CONNECTING -> if (age >= CONNECT) finish(c, Call.Why.LOST, true)
            Call.State.RECONNECTING -> if (world.now() - c.down >= RETURN) finish(c, Call.Why.LOST, true)
            else -> {}
        }
    }

    @Synchronized
    private fun tick(c: Call) {
        c.watched = false
        expire()
        when (c.state) {
            Call.State.ENDED -> return
            Call.State.CHECKING -> if (c !in checking) return
            Call.State.CALLING, Call.State.RINGING -> {
                if (c.mine && c.state == Call.State.CALLING) world.send(c.peer, if (c.mark == 0L) Kind.INVITE else Kind.PROOF, c.number, c.mark, null)
                if (!c.mine) world.send(c.peer, Kind.STILL, c.number, c.mark, null) // if they have hung up, they say so
            }
            Call.State.CONNECTING -> {
                if (!c.mine && !c.accepted) world.send(c.peer, Kind.ANSWER, c.number, c.mark, null)
            }
            Call.State.TALKING -> return // "line" begins to watch again
            Call.State.RECONNECTING -> world.send(c.peer, Kind.STILL, c.number, c.mark, null)
        }
        watch(c)
    }

    /** What the microphone and the loudspeaker have to do now. */
    private fun settle(c: Call) {
        if (c.tapped && c.accepted && c.ready && (c.state == Call.State.CONNECTING || c.state == Call.State.RECONNECTING)) {
            if (c.since == 0L) c.since = world.now()
            c.state = Call.State.TALKING
        }
        val talks = c.state == Call.State.TALKING && !c.held
        val capture = talks && !c.muted
        if (capture != captures || talks != plays) {
            captures = capture
            plays = talks
            world.sound(c.number, capture, talks)
        }
        world.changed()
    }

    private fun finish(c: Call, why: Call.Why, tell: Boolean) {
        val rang = !c.mine && !c.tapped && c.state == Call.State.RINGING
        checking.remove(c)
        c.state = Call.State.ENDED
        c.why = why
        close(c.number, why)
        if (now === c) settle(c)
        if (tell) world.send(c.peer, Kind.END, c.number, c.mark, why)
        if (rang && why != Call.Why.DECLINED && why != Call.Why.GONE) world.missed(c)
    }

    private fun close(number: Long, why: Call.Why) {
        over[number] = why
        if (over.size > 64) over.remove(over.keys.first())
    }

    companion object {
        private const val AGAIN = 2000L
        private const val CROWD = 4       // how many may be asking at the same time whether we are there
        const val CHECK = 20_000L
        const val RING = 45_000L
        const val CONNECT = 60_000L
        const val RETURN = 30_000L
    }
}
