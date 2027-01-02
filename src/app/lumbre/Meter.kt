package app.lumbre

/**
 * What Lumbre has done since a moment, to find out what it costs. Only how often and for how long: no names, no places, no hours. It stays in the memory of
 * this phone and goes nowhere.
 */
class Meter(now: Long) {
    enum class Times { PULSE, CAME, SENT, CONNECTED }

    enum class While { LINKED, GENTLE, EAGER, DIRECT, WIFI }

    private val times = IntArray(Times.values().size)
    private val spent = LongArray(While.values().size)
    private val began = LongArray(While.values().size) { -1L } // or not now

    /** Since when. */
    @Volatile var since = now
        private set

    @Synchronized
    fun again(now: Long) {
        since = now
        times.fill(0)
        spent.fill(0)
        for (n in began.indices) if (began[n] >= 0) began[n] = now // what goes on goes on
    }

    @Synchronized
    fun count(what: Times) {
        times[what.ordinal]++
    }

    /** It goes on, or has ended. To say the same twice changes nothing. */
    @Synchronized
    fun run(what: While, yes: Boolean, now: Long) {
        val n = what.ordinal
        if (yes == began[n] >= 0) return
        if (!yes) spent[n] += now - began[n]
        began[n] = if (yes) now else -1
    }

    @Synchronized
    fun how(what: Times) = times[what.ordinal]

    @Synchronized
    fun how(what: While, now: Long) = spent[what.ordinal] + if (began[what.ordinal] >= 0) now - began[what.ordinal] else 0
}
