package app.lumbre

/**
 * Over which roads each phone of the family has reached us lately. A phone says everything over all its roads at once,
 * so a road that brings nothing when the others do is no longer there.
 */
class Roads {
    private class Trace {
        var before = 0L // when it last began to speak after a pause, and the time before that
        var start = 0L
        var last = 0L
        val heard = LongArray(ALL.size)
        var here = 0L
    }

    private val traces = HashMap<Long, Trace>()

    private fun trace(device: Long): Trace {
        if (traces.size > 200) traces.clear()
        return traces.getOrPut(device) { Trace() }
    }

    /** Something genuine came from this phone. True if that changes what "of" says. */
    @Synchronized
    fun heard(device: Long, road: Int, now: Long): Boolean {
        val was = of(device, now)
        val t = trace(device)
        if (now - t.last > PAUSE) {
            t.before = t.start
            t.start = now
        }
        t.last = now
        for (i in ALL.indices) if (ALL[i] == road) t.heard[i] = now
        return of(device, now) != was
    }

    /** This phone itself has spoken to us, without the internet and without anybody passing it on. True if that is news. */
    @Synchronized
    fun here(device: Long, now: Long): Boolean {
        val was = near(device, now)
        trace(device).here = now
        return !was
    }

    /**
     * Is it next to us? What "of" says is not enough: a phone that hears somebody over the internet passes it on over Bluetooth,
     * and so a thief at the other end of the world would seem to be here.
     */
    @Synchronized
    fun near(device: Long, now: Long): Boolean {
        val t = traces[device]
        return t != null && t.here > 0 && now - t.here < 2 * 60_000
    }

    /** The roads that work, added up. */
    @Synchronized
    fun of(device: Long, now: Long): Int {
        val t = traces[device] ?: return 0
        val since = if (now - t.start < PAUSE) t.before else t.start // give the slower roads a moment
        var out = 0
        for (i in ALL.indices) if (t.heard[i] > 0 && t.heard[i] >= since && now - t.heard[i] < LONG) out = out or ALL[i]
        return out
    }

    companion object {
        const val BLUE = 1
        const val WIFI = 2
        const val NET = 4
        private const val PAUSE = 30_000L
        private const val LONG = 30 * 60_000L
        private val ALL = intArrayOf(BLUE, WIFI, NET)
    }
}
