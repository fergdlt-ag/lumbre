package app.lumbre

import java.util.TreeMap
import kotlin.math.max
import kotlin.math.min

/**
 * Somebody's animal eats what we say to each other, and most of all that we see each other: it grows with those days, and is hungry when they stop.
 * Nothing is sent for it. Each phone reads it in the messages it has, where what is deleted no longer counts, and in Days.
 * It says that we talk, and never that somebody can be trusted.
 */
class Bond {
    @JvmField var size = SMALL
    @JvmField var hunger = FED

    companion object {
        const val SMALL = 0
        const val MEDIUM = 1
        const val LARGE = 2
        const val FED = 0
        const val HUNGRY = 1
        const val STARVING = 2
        const val MOUTHFUL = 6 // what each of the two can give in a day: a hundred messages feed no more than a good talk
        private const val GROWN = 5 * 2 * MOUTHFUL
        private const val BIG = 25 * 2 * MOUTHFUL
        private const val PACE = 10

        /** How much one message feeds. Between two it is worth twice as much as said to several. */
        private fun food(i: Item): Int {
            val n = if (i.kind == Item.VOICE) (if (i.length in 1..4) 0 else 6) else if (i.media() || i.kind == Item.OUTING) 4 else if (i.kind == Item.TEXT) 2 else 0
            return if (i.list.size > 2) n / 2 else n
        }

        /** For each person that we have ever talked to, or seen. */
        @JvmStatic
        fun of(me: Int, said: Iterable<Item>, met: Map<Int, Iterable<Int>>, now: Long): Map<Int, Bond> {
            val days = HashMap<Int, TreeMap<Long, IntArray>>() // person -> day -> what they gave, what we gave
            val last = HashMap<Int, Long>()
            fun day(person: Int, day: Long) = days.getOrPut(person) { TreeMap() }.getOrPut(day) { IntArray(2) }
            fun heard(person: Int, time: Long) {
                last[person] = max(last[person] ?: time, time)
            }
            for (i in said) {
                val food = food(i)
                if (food == 0 || i.time > now || !i.isFor(me)) continue
                for (p in i.list) if (p != me && (i.author == me || i.author == p)) {
                    val gave = day(p, i.time / Keys.DAY)
                    val who = if (i.author == me) 1 else 0
                    gave[who] = min(MOUTHFUL, gave[who] + food)
                    heard(p, i.time)
                }
            }
            for ((p, seen) in met) for (d in seen) if (d * Keys.DAY <= now) {
                val gave = day(p, d.toLong())
                for (who in 0..1) gave[who] += MOUTHFUL // on top of what we say: more than any voice alone
                heard(p, min(now, (d + 1) * Keys.DAY))
            }
            val out = HashMap<Int, Bond>()
            for ((p, all) in days) {
                val they = all.values.sumOf { it[0] }
                val we = all.values.sumOf { it[1] }
                val b = Bond()
                val eaten = min(they + we, 4 * min(they, we)) // it takes two
                b.size = if (eaten >= BIG) LARGE else if (eaten >= GROWN) MEDIUM else SMALL
                // Everybody has their own pace: every day with some, once a month with others.
                val lately = all.keys.toList().takeLast(PACE)
                val usual = if (lately.size < 3) 7.0 else max(1.0, min(30.0, (lately.last() - lately.first()) / (lately.size - 1.0)))
                val quiet = (now - last.getValue(p)) / Keys.DAY.toDouble()
                b.hunger = if (quiet > max(6.0, 5 * usual)) STARVING else if (quiet > 2 * usual) HUNGRY else FED
                out[p] = b
            }
            return out
        }
    }
}
