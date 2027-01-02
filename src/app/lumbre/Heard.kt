package app.lumbre

/**
 * The sound that has come and waits for its turn, in frames of 20 ms. It waits as little as the road allows: what comes late is waited for,
 * and when it has come early for a while, one frame now and then is left out, until nothing waits for nothing.
 */
class Heard {
    private val frames = arrayOfNulls<ByteArray>(ROOM)
    private val numbers = IntArray(ROOM) { -1 }
    private var at = -1         // the next one to be played
    private var newest = -1
    private var least = ROOM    // how many were waiting at the worst moment, lately
    private var taken = 0
    private var filled = 0      // how many gaps we have filled while nothing came: if it turns out to be lost, that was its time

    /** Some frames in a row, the last of which has this number. The same one may come many times. */
    @Synchronized
    fun put(last: Int, some: List<ByteArray>) {
        for ((k, f) in some.withIndex()) {
            val n = last - some.size + 1 + k
            if (n < 0 || n < at) continue
            frames[n % ROOM] = f
            numbers[n % ROOM] = n
        }
        if (last > newest) newest = last
    }

    /** What is to be played in the next 20 ms. Null if it is not there: then something has to be made up. */
    @Synchronized
    fun take(): ByteArray? {
        if (newest < 0) return null
        if (at < 0 || newest - at >= MOST) { // the beginning, or after a long silence on the road
            at = maxOf(0, newest - 1)
            filled = 0
            afresh()
        }
        while (filled > 0 && newest >= at && !here()) { at++; filled-- }
        val waiting = newest - at + 1
        least = minOf(least, waiting)
        if (++taken % 10 == 0 && taken >= LONG && least > SPARE) { // for three seconds there was always more than enough
            at++
            least--
        }
        if (taken >= 2 * LONG) afresh()
        if (waiting <= 0) {
            if (filled < MOST) filled++
            return null
        }
        val f = if (here()) frames[at % ROOM] else null
        at++
        return f
    }

    /** How many frames wait. */
    @Synchronized
    fun waiting() = if (at < 0) 0 else maxOf(0, newest - at + 1)

    private fun here() = numbers[at % ROOM] == at

    private fun afresh() {
        least = ROOM
        taken = 0
    }

    private companion object {
        const val ROOM = 128
        const val MOST = 75   // a second and a half
        const val LONG = 150
        const val SPARE = 2
    }
}
