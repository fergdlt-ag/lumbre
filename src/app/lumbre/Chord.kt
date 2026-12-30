package app.lumbre

/**
 * The two volume keys. One of them moves the volume, and both together talk for as long as they are held.
 * Two fingers never land at once: so a single key waits a moment before it means anything.
 */
class Chord {
    private var up = false      // which ones are held
    private var down = false
    private var both = false    // they were together: until both are let go, no key moves the volume
    private var talking = false // and still are
    private var waiting = false // one is held, and has not done anything yet

    private fun step() = if (up) LOUDER else SOFTER

    private fun held(louder: Boolean) = if (louder) up else down

    private fun hold(louder: Boolean, yes: Boolean) {
        if (louder) up = yes
        else down = yes
    }

    /** @param again Android repeats a key that is held */
    fun press(louder: Boolean, again: Boolean): Int {
        if (both) {
            hold(louder, true)
            return NOTHING
        }
        if (held(louder)) return if (again && !waiting) step() else NOTHING
        hold(louder, true)
        if (up && down) {
            both = true
            talking = true
            waiting = false
            return TALK
        }
        waiting = true
        return NOTHING
    }

    /** The moment is over, and the other one has not come. */
    fun late(): Int {
        if (!waiting) return NOTHING
        waiting = false
        return step()
    }

    fun release(louder: Boolean): Int {
        if (!held(louder)) return NOTHING
        val does = if (both) (if (talking) STOP else NOTHING) else if (waiting) step() else NOTHING
        waiting = false
        talking = false
        hold(louder, false)
        if (!up && !down) both = false
        return does
    }

    /** Another window has come in between, and nobody will tell us when they are let go. */
    fun forget() {
        up = false
        down = false
        both = false
        talking = false
        waiting = false
    }

    companion object {
        const val NOTHING = 0
        const val LOUDER = 1
        const val SOFTER = 2
        const val TALK = 3
        const val STOP = 4
        const val WAIT = 250L
    }
}
