@file:Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // only Java's Object can wait

package app.lumbre

import java.util.TreeMap

/** One spoken message. Puts late packets back in order, skips lost ones, and can be played again. */
class Ear(@JvmField val item: Item?) { // none if it only tries the loudspeaker
    @JvmField val born = now()
    @JvmField var camp: Any? = null   // the tribe in which it is said
    @JvmField var queued = false      // waiting for its turn at the loudspeaker
    private var heard = born
    private val chunks = TreeMap<Int, ByteArray>()
    private var next = -1
    private var end = Int.MAX_VALUE

    @Synchronized
    fun offer(seq: Int, audio: ByteArray) {
        if (seq < MAX) chunks[seq] = audio
        heard = now()
        (this as Object).notifyAll()
    }

    @Synchronized
    fun over(seq: Int) {
        end = seq
        (this as Object).notifyAll()
    }

    /** Is somebody speaking into it at this moment? */
    @Synchronized
    fun live() = end == Int.MAX_VALUE && now() - heard < 3000

    fun age() = now() - born

    /** The next tenth of a second of sound, or null when the message has finished. */
    @Synchronized
    @Throws(InterruptedException::class)
    fun take(): ByteArray? {
        var start = now()
        if (next < 0) { // gather a small cushion first, so the voice does not stutter
            while (chunks.size < 3 && end == Int.MAX_VALUE && now() - start < 400) (this as Object).wait(50)
            next = if (chunks.isEmpty()) 0 else chunks.firstKey()
            start = now()
        }
        while (true) {
            val c = chunks[next]
            if (c != null) {
                next++
                return c
            }
            if (next >= end) return null
            val later = chunks.higherKey(next)
            val patience = if (later != null || end != Int.MAX_VALUE) 150 else 2000
            if (now() - start < patience) (this as Object).wait(25)
            else if (later != null) next = later
            else {
                end = next
                return null
            }
        }
    }

    companion object {
        const val MAX = 700 // 70 seconds

        private fun now() = System.nanoTime() / 1_000_000
    }
}
