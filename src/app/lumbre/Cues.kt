package app.lumbre

import kotlin.math.abs
import kotlin.math.sign

/** When to say something into the ear of somebody who races: seldom, only what is sure, and never what is no longer true. It knows nothing of sound. */
class Cues(private val length: Double, lasted: Double) { // the way of then: metres, seconds
    enum class What { GAP, CHANGE, AWAY, DONE }

    class Cue(@JvmField val what: What, @JvmField val ahead: Double)

    /** So many metres between two, or 0 if that would be a long silence: then it is every five minutes. */
    @JvmField val every = (if (length < 5000) 500 else 1000).let { if (lasted / length * it <= MINUTES) it else 0 }

    private var side = 0.0      // who was in front when we last knew: 1, -1, or 0 at the beginning
    private var beyond = 0      // points in a row with the other one in front
    private var changed = -1e9  // when we said so
    private var lost = false    // off the way, or without satellites
    private var told = false    // and that we are off it
    private var split = 0       // how many have gone by
    private var was = 0.0       // where we were then
    private var last = 0.0      // the last point

    /** After each point. "Ahead" is null if it is not sure. What is not said now is not said later. */
    fun next(t: Double, how: Race.How, ahead: Double?, along: Double): Cue? {
        val dark = t - last > Effort.HOLE / 1000.0
        last = t
        if (how == Race.How.DONE) return Cue(What.DONE, ahead ?: 0.0)
        if (dark) lose()
        if (how != Race.How.FAIR || ahead == null) {
            lose()
            if (how != Race.How.OFF || told) return null
            told = true
            return Cue(What.AWAY, 0.0)
        }
        val due = due(t, along)
        if (lost) {
            lost = false
            told = false
            side = if (abs(ahead) >= CLEAR) sign(ahead) else side
            return Cue(What.GAP, ahead)
        }
        if (abs(ahead) >= CLEAR && sign(ahead) != side) {
            if (side == 0.0) side = sign(ahead)
            else if (++beyond >= 2 && t - changed >= REST) {
                side = sign(ahead)
                beyond = 0
                changed = t
                return Cue(What.CHANGE, ahead)
            }
        } else beyond = 0
        return if (due) Cue(What.GAP, ahead) else null
    }

    private fun lose() {
        lost = true
        beyond = 0
    }

    /** Has another kilometre gone by, or five minutes? Several at once are one. Not when we have hardly moved, nor just before the finish. */
    private fun due(t: Double, along: Double): Boolean {
        val n = (if (every > 0) along / every else t / MINUTES).toInt()
        if (n <= split || along - was < 20) return false
        split = n
        was = along
        return length - along > 100
    }

    private companion object {
        const val MINUTES = 300.0
        const val CLEAR = 5.0
        const val REST = 120.0
    }
}

/** Says it, if there is somebody to hear it and nobody else is speaking. A voice of the tribe always comes first, also in the middle of a word. */
class Mouth(private val sound: Sound, private val chosen: String?) { // chosen: the output that somebody has agreed to. Android does not say which are headphones and which a car
    interface Sound {
        /** Which output it would be heard in. Null if there is none, if it would be heard elsewhere too, or if nobody can say. */
        fun ears(): String?

        /** Somebody speaks on the walkie, or we do. */
        fun busy(): Boolean

        fun play(text: String)

        fun hush()
    }

    private var talking = false

    /** Would it be heard, and only there? */
    fun heard() = chosen != null && sound.ears() == chosen

    fun say(text: String): Boolean {
        if (sound.busy() || !heard()) return false
        talking = true
        sound.play(text)
        return true
    }

    /** Again and again while it talks. True if it still does. */
    fun watch(): Boolean {
        if (talking && (sound.busy() || !heard())) hush()
        return talking
    }

    fun said() {
        talking = false
    }

    fun hush() {
        if (!talking) return
        talking = false
        sound.hush()
    }
    companion object {
        private val OWN = Regex("([0-9A-F]{2}|XX)(:([0-9A-F]{2}|XX)){3}(:[0-9A-F]{2}){2}")

        /**
         * What we remember an output by. With an address of its own, for good: without the permission for Bluetooth Android may show only the end of it,
         * and then two with the same name and the same end are taken for one. That is enough for a few words about a race, and for nothing else.
         * A cable has none, nor has Bluetooth in old Androids: what hangs on it next time may be a car, so those only until they are disconnected.
         */
        @JvmStatic
        fun key(type: Int, name: String, address: String, id: Int, boots: Int): String {
            val own = (type == 8 || type == 23 || type == 26) && OWN.matches(address) && !address.endsWith(":00:00") // Bluetooth, hearing aid, Bluetooth LE
            return if (own) "$type $address $name" else "#$boots $id $type $name"
        }

        /** Will it be the same one when it comes back? */
        fun lasting(key: String) = !key.startsWith("#")

        /** The yes is to what was on the screen. If another has come in this moment, it is none. */
        @JvmStatic
        fun yes(shown: String?, now: String?) = if (shown == now) now else null
    }
}
