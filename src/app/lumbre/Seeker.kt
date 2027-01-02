package app.lumbre

/**
 * How hard Bluetooth looks for the others: gently, or eagerly while somebody is looking at the screen. Android punishes those who change too often, so a change
 * may have to wait. Then the last wish counts, and it is not forgotten: an eager search that nobody stops costs battery all night.
 */
class Seeker(private val air: Air) {
    /** One search. Android may refuse it at once, by throwing, or a moment later. Then it calls "failed". */
    interface Air {
        fun now(): Long // also counts while the phone sleeps

        fun start(gently: Boolean, failed: Runnable): Runnable // what ends it

        /** When the phone is awake at that time. It is not worth waking it for this. */
        fun later(ms: Long, what: Runnable)
    }

    private var wanted = true
    private var gentle = true
    private var end: Runnable? = null // of the search that runs
    private var attempt = 0
    private var refused = 0
    private var since = -PAUSE
    private var waiting = false
    private var closed = false

    /** Every pulse of Radio says it again. So a search that Android has refused is tried again, and not all the time. */
    @Synchronized
    fun want(gently: Boolean) {
        wanted = gently
        settle()
    }

    private fun settle() {
        if (closed || end != null && gentle == wanted) return
        val now = air.now()
        val left = since + PAUSE - now
        if (left > 0) {
            if (waiting) return
            waiting = true
            air.later(left) { again() }
            return
        }
        finish()
        val mine = ++attempt
        since = now // also if it fails: each try counts for Android
        gentle = wanted
        end = air.start(wanted) { failed(mine) }
        if (refused == mine) finish() // it did not even wait
    }

    /** Android has just said so about one of our searches, perhaps about one that is over. */
    @Synchronized
    private fun failed(which: Int) {
        refused = which
        if (which == attempt) finish()
    }

    /** If Android cannot end it, Bluetooth is off, and the search with it. */
    private fun finish() {
        val e = end ?: return
        end = null
        try {
            e.run()
        } catch (x: RuntimeException) {
            // see above
        }
    }

    @Synchronized
    private fun again() {
        waiting = false
        try {
            settle()
        } catch (e: RuntimeException) {
            // Bluetooth is off, or no longer allowed. The next pulse tries again
        }
    }

    @Synchronized
    fun close() {
        closed = true
        finish()
    }

    companion object {
        const val PAUSE = 7000L
    }
}
