package app.lumbre

import kotlin.math.min

/** What we could not get, and when it is worth asking for again: after 1 minute, 10 minutes, an hour, then every 6 hours. It saves the battery of everybody. */
class Patience(private val world: Hearth.World) {
    private val tries = HashMap<Long, LongArray>() // {rounds without success, not before}, of a message or of a phone that has our history

    fun due(what: Long): Boolean {
        val t = tries[what]
        return t == null || world.now() >= t[1]
    }

    fun failed(what: Long) {
        val t = tries.getOrPut(what) { LongArray(2) }
        t[1] = world.now() + PAUSE[min(t[0], PAUSE.size - 1L).toInt()]
        t[0]++
        world.changed()
    }

    /** Has it failed since it last moved? */
    fun tried(what: Long) = tries.containsKey(what)

    /** It is here, or it moves: the next stumble is a first one again. */
    fun forget(what: Long) {
        tries.remove(what)
    }

    /** The person asks for one more try, now. */
    fun clear() = tries.clear()

    companion object {
        private val PAUSE = longArrayOf(60_000, 10 * 60_000, 60 * 60_000, 6 * 60 * 60_000)
    }
}
