package app.lumbre

import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * What lies between the two phones of one call: first it agrees on new keys, then it carries the sound. It knows nothing of Android.
 *
 * Every 20 ms one frame, also when nobody speaks or the microphone is closed, so nobody learns from outside who speaks and when. Each packet also repeats the four frames before.
 * It first tries to reach the addresses of the other phone straight away. Where that does not work in both directions, a fifth of the packets goes through the relay of the tribe,
 * which is enough, as each one carries five frames. But only if both people have allowed that.
 */
class Wire(private val mine: Boolean, psk: ByteArray, private val world: World) {
    interface World {
        fun now(): Long

        fun later(ms: Long, what: Runnable)

        /** To the other phone, sealed for it, on all roads. May get lost, or come twice. */
        fun tell(what: ByteArray)

        /** Has the person of this phone allowed that the sound goes through the relay? */
        fun relays(): Boolean

        /** Listens there, or stops. Only who knows the topic can. */
        fun listen(topic: String, yes: Boolean)

        fun relay(topic: String, packet: ByteArray)

        fun straight(packet: ByteArray, to: InetSocketAddress)

        /** Where this phone can be reached at this moment. */
        fun places(): List<InetSocketAddress>

        /** We have the keys, or hear the other phone again. Or not. */
        fun up(yes: Boolean)

        /** This call gets no keys. */
        fun failed()
    }

    private class Lock(key: ByteArray) {
        private val key = SecretKeySpec(key, "AES")
        private val c = Cipher.getInstance("AES/GCM/NoPadding")

        fun turn(mode: Int, n: Int, x: ByteArray, from: Int, size: Int): ByteArray {
            c.init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(8, n).array()))
            return c.doFinal(x, from, size)
        }
    }

    private val keys = CallKeys(mine, psk)
    private val parts = arrayOfNulls<ByteArray>(MAX / PART + 1)
    private var said: ByteArray? = null    // our latest message about the keys
    private var step = 0                   // and its number, 0 to 2
    private var saidAt = 0L
    private var over = false
    private var hears = false              // what "up" has said last

    private lateinit var out: Array<Lock>  // through the relay, and straight. One key for each: the same number never seals two things
    private lateinit var into: Array<Lock>
    private var n = 0                      // of the next frame
    private val past = ArrayDeque<ByteArray>()
    private var began = 0L                 // when we sent the first one
    private var heard = 0L                 // when we heard the last one
    private val newest = intArrayOf(-1, -1)
    private var direct = 0L                // when something came straight from them,
    private var agreed = 0L                // and when they said that ours does so too
    private var best: InetSocketAddress? = null
    private var theirs = emptyList<InetSocketAddress>()
    private var ours = emptyList<InetSocketAddress>()
    private var told = 0L
    private var allowed = false            // by the other person too: through the relay
    private var listens = false
    private var fell = 0                   // the first number that we sent after losing them

    /** Where both listen on the relay. Nobody else knows it. Null until there are keys. */
    var topic: String? = null
        private set

    /** What they have said, to be played. */
    val sound = Heard()

    /** Is the sound going straight from phone to phone? */
    @Synchronized
    fun straight() = world.now() - direct < FRESH && world.now() - agreed < FRESH && best != null

    @Synchronized
    fun begin() {
        if (mine) say(0, keys.begin())
        tick()
    }

    @Synchronized
    fun close() {
        over = true
        listen(false)
    }

    private fun tick() {
        if (over) return
        val now = world.now()
        if (topic == null || !mine && !keys.done) {
            if (said != null && now - saidAt >= AGAIN) send()
        } else if (began > 0) {
            if (now - maxOf(heard, began) > GONE) up(false)
            if (!straight() && now - told >= TELL) tellPlaces()
        }
        world.later(500) { synchronized(this) { tick() } }
    }

    private fun up(yes: Boolean) {
        if (hears == yes) return
        hears = yes
        if (!yes) fell = n
        world.up(yes)
    }

    // ---------------------------------------------------------------- the keys

    private fun say(which: Int, what: ByteArray) {
        step = which
        said = what
        send()
    }

    private fun send() {
        val all = said ?: return
        saidAt = world.now()
        for (k in 0..(all.size - 1) / PART)
            world.tell(ByteBuffer.allocate(4 + PART).put(step.toByte()).put(k.toByte()).putShort(all.size.toShort()).put(all, k * PART, minOf(PART, all.size - k * PART)).array())
    }

    /** What the other phone has told. Whoever calls this knows that it comes from there. */
    @Synchronized
    fun told(b: ByteBuffer) {
        if (over || b.remaining() < 4 + PART) return
        val which = b.get().toInt()
        if (which == PLACES) return places(b)
        val k = b.get().toInt()
        val size = b.getShort().toInt()
        if (which !in 0..2 || which % 2 == (if (mine) 0 else 1) || size !in 1..MAX || k !in 0..(size - 1) / PART) return
        if (which < step || keys.done) { // they have not got our answer
            if (which == step - 1 && world.now() - saidAt >= AGAIN) send()
            return
        }
        if (which != (if (mine) 1 else if (said == null) 0 else 2)) return
        parts[k] = ByteArray(PART).also { b.get(it) }
        val all = ByteArray(size)
        for (i in 0..(size - 1) / PART) (parts[i] ?: return).copyInto(all, i * PART, 0, minOf(PART, size - i * PART))
        parts.fill(null)
        val answer = keys.hear(all)
        if (answer == null) {
            over = true
            return world.failed()
        }
        if (answer.isNotEmpty()) say(which + 1, answer)
        if (!keys.done) return
        out = Array(2) { Lock(keys.key(mine, ROADS[it])) }
        into = Array(2) { Lock(keys.key(!mine, ROADS[it])) }
        topic = "c/" + keys.key(true, "topic").copyOf(16).joinToString("") { String.format("%02x", it) }
        up(true)
    }

    // ---------------------------------------------------------------- the roads

    private fun listen(yes: Boolean) {
        val t = topic ?: return
        if (listens == yes) return
        listens = yes
        world.listen(t, yes)
    }

    private fun tellPlaces() {
        told = world.now()
        val relays = world.relays()
        listen(relays)
        ours = world.places().take(MOST)
        val b = ByteBuffer.allocate(4 + PART).put(PLACES.toByte()).put(if (relays) 1 else 0).put(ours.size.toByte())
        for (p in ours) b.put(p.address.address.size.toByte()).put(p.address.address).putShort(p.port.toShort())
        world.tell(b.array())
    }

    private fun places(b: ByteBuffer) {
        allowed = b.get().toInt() == 1
        theirs = List(b.get().toInt().coerceIn(0, MOST)) {
            val a = ByteArray(if (b.get().toInt() == 16) 16 else 4).also { b.get(it) }
            InetSocketAddress(InetAddress.getByAddress(a), b.getShort().toInt() and 0xFFFF)
        }.filter { it.port > 0 && !it.address.isLoopbackAddress && !it.address.isMulticastAddress && !it.address.isAnyLocalAddress }
    }

    /** Another Wi-Fi, or none: tells them at once. */
    @Synchronized
    fun moved() {
        if (began > 0 && !over && world.places() != ours) tellPlaces()
    }

    // ---------------------------------------------------------------- the sound

    /** The next 20 ms of this phone, whether somebody speaks or not. */
    @Synchronized
    fun say(frame: ByteArray) {
        if (over || topic == null || n == Int.MAX_VALUE) return
        val now = world.now()
        if (began == 0L) {
            began = now
            tellPlaces()
        }
        past.addLast(frame)
        if (past.size > TIMES) past.removeFirst()
        val plain = ByteArray(HEAD + TIMES * FRAME)
        ByteBuffer.wrap(plain).put(if (now - direct < FRESH) 1 else 0).putInt(newest.max())
        for ((k, f) in past.withIndex()) f.copyInto(plain, HEAD + (TIMES - past.size + k) * FRAME)
        val number = n++
        val turn = number % TIMES == 0
        if (straight()) world.straight(seal(STRAIGHT, number, plain), best!!)
        else if (turn) {
            if (allowed && listens && now - began >= PROBE) world.relay(topic!!, seal(RELAY, number, plain))
            if (theirs.isNotEmpty()) seal(STRAIGHT, number, plain).let { for (p in theirs) world.straight(it, p) }
        }
    }

    private fun seal(road: Int, number: Int, plain: ByteArray) =
        ByteBuffer.allocate(SIZE).putInt(number).put(out[road].turn(Cipher.ENCRYPT_MODE, number, plain, 0, plain.size)).array()

    /** Something has come, from the relay or straight from somewhere. False if it is not from this call. */
    @Synchronized
    fun hear(raw: ByteArray, from: InetSocketAddress?): Boolean {
        if (over || topic == null || raw.size != SIZE) return false
        val road = if (from == null) RELAY else STRAIGHT
        val number = ByteBuffer.wrap(raw).getInt()
        if (number < 0) return false
        val plain = try {
            into[road].turn(Cipher.DECRYPT_MODE, number, raw, 4, raw.size - 4)
        } catch (e: GeneralSecurityException) {
            return false
        }
        val now = world.now()
        if (number > newest.max()) { // what comes late, or what somebody repeats, says nothing about now
            val got = ByteBuffer.wrap(plain, 1, 4).getInt()
            agreed = if (plain[0].toInt() == 1) now else 0
            if (hears || got >= fell) { // after a silence they have to show that they have heard something newer of ours
                heard = now
                up(true)
            }
        }
        if (number > newest[road]) {
            newest[road] = number
            if (from != null) {
                direct = now
                best = from
            }
        }
        val first = maxOf(0, TIMES - 1 - number) // the first packets have nothing before them
        sound.put(number, List(TIMES - first) { plain.copyOfRange(HEAD + (first + it) * FRAME, HEAD + (first + it + 1) * FRAME) })
        return true
    }

    companion object {
        const val FRAME = 61                 // 20 ms of AMR-WB
        const val TIMES = 5                  // in how many packets each frame travels
        private const val HEAD = 1 + 4       // do we hear them straight, and the last number that we have heard
        const val SIZE = 4 + HEAD + TIMES * FRAME + 16
        const val PART = 260
        private const val MAX = 3000         // the longest message about the keys
        private const val PLACES = 3
        private const val MOST = 12          // addresses
        private const val RELAY = 0
        private const val STRAIGHT = 1
        private val ROADS = arrayOf("relay", "straight")
        private const val AGAIN = 1500L
        private const val TELL = 5000L
        private const val FRESH = 400L
        private const val GONE = 5000L
        private const val PROBE = 800L       // so long we look for a straight way before anything goes through the relay
    }
}
