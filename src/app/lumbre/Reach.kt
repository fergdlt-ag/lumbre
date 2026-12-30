package app.lumbre

import kotlin.math.max

/**
 * When to look for the family without the internet, so that nobody has to remember a "mode". Without coverage we ask once,
 * and if the person says "always", Bluetooth goes on when it is needed and off when it is not. Wi-Fi needs no question.
 */
class Reach(now: Long) {
    private var since = now    // without a connection since then, or -1
    private var back = -STAY   // connected again since
    private var until = 0L     // Bluetooth stays on until
    private var meet = Long.MIN_VALUE // two phones that are being introduced look for each other until then
    private var peeked = Long.MIN_VALUE / 2
    private var once = false
    private var offered = false
    private var insisted = false

    @Synchronized
    fun link(up: Boolean, now: Long) {
        if (up && since >= 0) {
            since = -1
            back = now
        } else if (!up && since < 0) {
            if (now - back > STAY) { // another day, another question
                once = false
                offered = false
                insisted = false
            }
            since = now
        }
    }

    /** Not a lift or a tunnel: we have been without a connection for a while. */
    @Synchronized
    fun lost(now: Long) = since >= 0 && now - since >= CALM

    /** Only until there is coverage again. */
    @Synchronized
    fun once() {
        once = true
    }

    /** Somebody is coming in, and has to be next to us: whatever was chosen, for a few minutes. */
    @Synchronized
    fun meet(now: Long) {
        meet = now + TRY
    }

    /** Somebody may be close by, and without coverage: look for them for a while. */
    @Synchronized
    fun look(now: Long, how: Long) {
        until = max(until, now + how)
    }

    /** Somebody is missing: a short look, now and then. Asleep phones miss greetings all night, so this has to cost nearly nothing. */
    @Synchronized
    fun peek(now: Long, screen: Boolean): Boolean {
        if (now - peeked < (if (screen) 5 else 60) * 60_000) return false
        peeked = now
        look(now, PEEK)
        return true
    }

    /** Should Bluetooth be on? "Needed": somebody hears the others only through us. */
    @Synchronized
    fun blue(mode: Int, now: Long, needed: Boolean): Boolean {
        if (now < meet) return true
        if (mode == NEVER || mode == DIRECT) return false
        if (mode == ALWAYS) return true
        if (mode == ASK && !once) return false
        if (lost(now) || needed) look(now, STAY)
        return now < until
    }

    /** Is this the moment to ask? Once when coverage is lost, and once more if the person then sends something. */
    @Synchronized
    fun ask(mode: Int, now: Long, sending: Boolean): Boolean {
        if (mode != ASK || once || !lost(now) || (if (sending) insisted else offered)) return false
        offered = true
        if (sending) insisted = true
        return true
    }

    companion object {
        const val ASK = 0
        const val AUTO = 1
        const val ALWAYS = 2
        const val NEVER = 3
        const val DIRECT = 4 // Wi-Fi from phone to phone

        // what to do in a turn of direct Wi-Fi
        const val REST = 0
        const val OPEN = 1
        const val SEEK = 2
        const val TURN = 20_000L
        const val CALM = 20_000L
        const val STAY = 2 * 60_000L
        const val TRY = 10 * 60_000L
        const val PEEK = 30_000L
        private const val ROUND = 9L // turns: every three minutes

        /**
         * Who opens the direct Wi-Fi in this turn, and who looks for it? One at a time, so that any two that are there find each other
         * before everybody has had a turn. All phones count the turns by the clock, so they also rest at the same time, and wake up
         * together. "Place": ours among the people of the tribe, which is the same list everywhere.
         */
        @JvmStatic
        fun turn(n: Long, place: Int, people: Int, hurry: Boolean): Int {
            val all = max(2, people).toLong()
            if (!hurry && n % max(ROUND, all) >= all) return REST
            return if (n % max(ROUND, all) % all == place.toLong()) OPEN else SEEK
        }
    }
}
