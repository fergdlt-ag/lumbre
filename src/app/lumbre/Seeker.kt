package app.lumbre

/**
 * How hard Bluetooth looks for the others: gently, or eagerly while somebody is looking at the screen. Android punishes those who change too often, so a change
 * may have to wait. Then the last wish counts, and it is not forgotten: an eager search that nobody stops costs battery all night.
 */
class Seeker(private val air: Air) {
    interface Air {
        fun now(): Long // also counts while the phone sleeps

        fun start(gently: Boolean)

        fun stop()

        /** When the phone is awake at that time. It is not worth waking it for this. */
        fun later(ms: Long, what: Runnable)
    }

    private var wanted = true
    private var gentle = true
    private var running = false
    private var since = 0L
    private var waiting = false
    private var closed = false

    /** Fails if Android does. Then nothing runs, and the next wish tries again. */
    @Synchronized
    fun want(gently: Boolean) {
        wanted = gently
        settle()
    }

    private fun settle() {
        if (closed || running && gentle == wanted) return
        val now = air.now()
        val left = since + PAUSE - now
        if (running && left > 0) {
            if (waiting) return
            waiting = true
            air.later(left) { again() }
            return
        }
        if (running) {
            running = false
            air.stop()
        }
        air.start(wanted)
        running = true
        gentle = wanted
        since = now
    }

    @Synchronized
    private fun again() {
        waiting = false
        try {
            settle()
        } catch (e: RuntimeException) {
            // Bluetooth is off, or no longer allowed. The next pulse of Radio sees to it
        }
    }

    @Synchronized
    fun close() {
        closed = true
        if (!running) return
        running = false
        air.stop()
    }

    companion object {
        const val PAUSE = 7000L
    }
}
