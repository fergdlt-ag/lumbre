package app.lumbre

/** Lets each genuine packet through once. Stops replays, and echoes when Wi-Fi and internet both deliver. */
class Gate {
    private val seen = HashMap<String, LongArray>() // stream -> {highest number, last 64 seen, when}

    fun fresh(stream: ByteArray, seq: Int, now: Long): Boolean {
        seen.values.removeIf { now - it[2] > 3 * Keys.SKEW }
        val s = seen.getOrPut(stream.contentToString()) { longArrayOf(seq.toLong(), 0, now) }
        s[2] = now
        val ahead = seq - s[0]
        if (ahead > 0) {
            s[1] = if (ahead > 63) 0 else s[1] shl ahead.toInt()
            s[0] = seq.toLong()
        }
        val bit = if (ahead > 0) 1L else if (ahead < -63) 0L else 1L shl (-ahead).toInt()
        if (bit == 0L || s[1] and bit != 0L) return false
        s[1] = s[1] or bit
        return true
    }
}
