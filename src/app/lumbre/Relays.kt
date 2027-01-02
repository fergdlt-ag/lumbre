package app.lumbre

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.function.Consumer
import kotlin.math.max

/**
 * The places on the internet where our tribes meet: usually one, and two while a family moves (see Server).
 * Everything here is done by "sender", the thread that writes to the network.
 */
class Relays(private val radio: Radio, private val sender: Executor, private val heard: (ByteArray, Relay?) -> Unit, private val linked: (Boolean) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val relays: MutableMap<String, Relay> = ConcurrentHashMap()
    private val answering: MutableSet<String> = ConcurrentHashMap.newKeySet() // those that answer now
    private var covered = true // is there any network?
    @Volatile private var day = Keys.today() // the one of the meeting points that we have asked for

    // ---------------------------------------------------------------- whenever we like

    /** Connects where the family meets now, and hangs up everywhere else. */
    fun tune() = sender.execute {
        if (Radio.on !== radio) return@execute
        val wanted = LinkedHashSet<String>()
        val now = SystemClock.elapsedRealtime()
        for (c in radio.camps) {
            val s = c.hearth.server()
            wanted.addAll(s.places())
            if (s.spare().isNotEmpty() && covered && (c.mute > 0 && now - c.mute > 3 * 60_000 || now < c.glance)) wanted.add(s.spare())
        }
        for (place in ArrayList(relays.keys)) if (place !in wanted) {
            relays.remove(place)?.close()
            answers(place, false)
        }
        for (place in wanted) if (!relays.containsKey(place)) connect(place)
    }

    /** Android has a network for us, or has none: then we hang up, and stop trying until it finds some. */
    fun network(there: Boolean) = sender.execute {
        covered = there
        for (r in relays.values) r.network(there)
    }

    /** A light pulse. On a new day there are new meeting points. */
    fun beat() = sender.execute {
        val same = Keys.today() == day
        for (r in relays.values) if (same) r.beat() else r.reconnect()
    }

    /** Is the line dead? The answer to a pulse says it. */
    fun check() = sender.execute { for (r in relays.values) r.beat() }

    /** Somebody is looking: do not wait to try again. */
    fun hurry() = sender.execute { for (r in relays.values) r.hurry() }

    fun reconnect() = sender.execute { for (r in relays.values) r.reconnect() }

    fun follow(c: Camp, topic: String, yes: Boolean) = sender.execute { each(c) { it.follow(topic, yes) } }

    /** Where the sound of a call passes: see "sound". */
    fun call(c: Camp, topic: String, yes: Boolean) = sender.execute { relays[c.hearth.server().now]?.follow(topic, yes) }

    /** Moves the family, once the new place has answered. */
    fun move(c: Camp, place: String, told: Consumer<Boolean>) = Thread({
        val up = CountDownLatch(1)
        val r = Relay(place, { topics(c) }, { }, { yes -> if (yes) up.countDown() })
        val works = try {
            up.await(20, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }
        r.close()
        if (works) c.hearth.move(place)
        main.post { told.accept(works) }
    }, "move").start()

    // ---------------------------------------------------------------- only from "sender"

    fun send(c: Camp, topic: String, sealed: ByteArray) = each(c) { it.send(topic, sealed) }

    /** The sound of a call, in the place where the tribe meets now and in no other: neither the one before nor the spare. */
    fun sound(c: Camp, topic: String, sealed: ByteArray) {
        relays[c.hearth.server().now]?.send(topic, sealed)
    }

    fun close() {
        for (r in relays.values) r.close()
        relays.clear()
    }

    private inline fun each(c: Camp, what: (Relay) -> Unit) {
        for ((place, r) in relays) if (c.meets(place)) what(r)
    }

    private fun connect(place: String) {
        var r: Relay? = null
        val relay = Relay(place, { topics(place) }, { heard(it, r) }, { up -> sender.execute { if (relays[place] === r) answers(place, up) } })
        r = relay
        relays[place] = relay
        if (!covered) relay.network(false)
    }

    /** A server answers, or no longer does. We are connected while any of them does. */
    private fun answers(place: String, up: Boolean) {
        val before = answering.isNotEmpty()
        if (up) answering.add(place)
        else answering.remove(place)
        val after = answering.isNotEmpty()
        val now = SystemClock.elapsedRealtime()
        for (c in radio.camps) {
            c.hearth.online = answering.any { c.meets(it) }
            if (c.hearth.server().places().any { it in answering }) c.mute = 0
            else if (c.mute == 0L) {
                c.mute = now
                main.postDelayed({ tune() }, 3 * 60_000 + 500)
            }
        }
        if (before != after) linked(after)
        if (up) for (c in radio.camps) if (c.meets(place)) {
            c.hearth.reached(place)
            c.hearth.hello()
        }
        radio.changed()
    }

    /** What our tribes that meet there listen to. One connection carries them all. */
    private fun topics(place: String): List<String> = radio.camps.filter { it.meets(place) }.flatMap { topics(it) } + radio.camps.filter { it.hearth.server().now == place }.mapNotNull { it.call }

    private fun topics(c: Camp): List<String> {
        val t = ArrayList<String>()
        val today = Keys.today()
        day = today
        for (d in today - 1..today + 1) for (k in c.hearth.ring()) if (d >= k.day) t.add(k.topic(d))
        val now = c.hearth.ring()[0]
        for (m in c.follows) t.add(now.topic(max(today, now.day), m))
        return t
    }
}
