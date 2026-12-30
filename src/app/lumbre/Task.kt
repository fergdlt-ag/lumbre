package app.lumbre

import java.nio.ByteBuffer
import java.time.YearMonth
import java.util.TreeSet

/**
 * One thing to do, or to share: what, who, which day, how much. Everybody it is for may change it, also at the same time and without
 * coverage. So each field remembers when it was last written and by whom, and the later one counts, on every phone the same.
 *
 * @param family it was for everybody in the tribe at that moment
 * @param list whom it is for, in order. Like a message: whoever comes later does not see it
 */
class Task(@JvmField val id: Long, @JvmField val family: Boolean, @JvmField val list: IntArray) {
    class Field(@JvmField val value: ByteArray, @JvmField val time: Long, @JvmField val by: Int) {
        @JvmField val told: MutableSet<Int> = TreeSet() // who has it, as far as this phone knows
        @JvmField var lent = 0 // who gave it to us, if it was not whoever wrote it. 0: we have it from themselves

        /** Of two at the same moment, the same one on every phone. */
        fun beats(o: Field?): Boolean {
            if (o == null) return true
            if (time != o.time) return time > o.time
            if (by != o.by) return by > o.by
            return ByteBuffer.wrap(value) > ByteBuffer.wrap(o.value)
        }
    }

    @JvmField val fields = arrayOfNulls<Field>(FIELDS)

    fun circle(): Long = if (family) 0 else Item.circle(list)

    fun isFor(person: Int) = list.binarySearch(person) >= 0

    /** The same words, of the same person at the same moment. */
    fun has(field: Int, f: Field): Boolean {
        val o = fields[field]
        return o != null && o.time == f.time && o.by == f.by && o.value.contentEquals(f.value)
    }

    /** Who says so, if we cannot be sure who wrote it. 0: everything comes from whoever wrote it. */
    fun lent() = fields.firstOrNull { it != null && it.lent != 0 }?.lent ?: 0

    /** True if it says something new. What has been thrown away stays away, and nothing of it is kept. */
    fun write(field: Int, f: Field): Boolean {
        if (dropped() || !f.beats(fields[field])) return false
        if (field == DROP) fields.fill(null)
        fields[field] = f
        return true
    }

    fun copy(): Task {
        val t = Task(id, family, list)
        fields.copyInto(t.fields)
        return t
    }

    // ---------------------------------------------------------------- what the fields say

    private fun read(field: Int): ByteBuffer? = fields[field]?.value?.takeIf { it.isNotEmpty() }?.let { ByteBuffer.wrap(it) }

    private fun words(field: Int) = fields[field]?.let { String(it.value) } ?: ""

    fun dropped() = fields[DROP] != null

    fun text() = words(TEXT)

    /** 0: nobody yet. */
    fun who() = read(WHO)?.getInt() ?: 0

    /** Year, month and day, as in 20270131: it is the same day wherever one is. 0: none. */
    fun day() = read(DAY)?.getInt() ?: 0

    /** Minutes since midnight, wherever one is, or -1. */
    fun hour() = read(HOUR)?.getShort()?.toInt() ?: -1

    /** It takes place, and nobody has to do it. */
    fun event() = read(EVENT) != null

    fun done() = read(DONE)?.get()?.toInt() == 1

    /** Something to buy. Done: there is enough at home. */
    fun shop() = read(SHOP) != null

    /** Where it is in the shop. 0: nobody has said it. */
    fun section() = read(SHOP)?.get()?.toInt() ?: 0

    fun amount() = words(AMOUNT)

    /** The days on which it was bought, the oldest first. */
    fun bought(): IntArray {
        val b = read(BOUGHT) ?: return IntArray(0)
        return IntArray(b.remaining() / 4) { b.getInt() }
    }

    /** Who paid how much, and for whom. Null if it costs nothing. */
    fun cost(): Costs.Cost? {
        val b = read(COST) ?: return null
        val cents = b.getLong()
        val payer = b.getInt()
        return Costs.Cost(payer, cents, rest(b))
    }

    /** Some of us pay together. */
    fun purse(): Costs.Purse? {
        val b = read(PURSE) ?: return null
        val keeper = b.getInt()
        val one = b.get().toInt() == 1
        return Costs.Purse(keeper, one, rest(b))
    }

    /** Money that has gone from one hand to another. */
    fun paid(): Costs.Payment? {
        val b = read(PAID) ?: return null
        val from = b.getInt()
        val to = b.getInt()
        return Costs.Payment(from, to, b.getLong())
    }

    private fun rest(b: ByteBuffer): Set<Int> {
        val s = TreeSet<Int>()
        while (b.remaining() >= 4) s.add(b.getInt())
        return s
    }

    /** What comes from another phone may be anything. Empty means that somebody has taken it away. */
    fun sane(field: Int, v: ByteArray): Boolean {
        if (field == TEXT || field == AMOUNT) return v.size <= (if (field == TEXT) LONGEST else MUCH) && Note.clean(v).toByteArray().contentEquals(v)
        if (field == DONE || field == DROP) return v.size == 1 && (v[0].toInt() == 1 || v[0].toInt() == 0 && field == DONE)
        if (v.isEmpty()) return field > 0 && field < FIELDS
        val b = ByteBuffer.wrap(v)
        if (field == SHOP) return v.size == 1 && v[0] in 0..Shop.OTHER
        if (field == EVENT) return v.size == 1 && v[0].toInt() == 1
        if (field == HOUR) return v.size == 2 && b.getShort(0) in 0 until 24 * 60
        if (field == BOUGHT) {
            if (v.size % 4 != 0 || v.size > 4 * Shop.KEEP) return false
            var last = 0
            while (b.hasRemaining()) {
                val d = b.getInt()
                if (d <= last || d > 100_000) return false
                last = d
            }
            return true
        }
        if (field == WHO) return v.size == 4 && isFor(b.getInt())
        if (field == DAY) return v.size == 4 && day(b.getInt())
        if (field == PAID) return v.size == 16 && isFor(b.getInt()) && isFor(b.getInt()) && b.getInt(0) != b.getInt(4) && money(b.getLong())
        val head = if (field == COST) 12 else if (field == PURSE) 5 else 0
        if (head == 0 || v.size < head + 4 || (v.size - head) % 4 != 0) return false
        if (field == COST && !money(b.getLong()) || !isFor(b.getInt())) return false
        if (field == PURSE && b.get().toInt() and 1.inv() != 0) return false
        val who = TreeSet<Int>()
        while (b.hasRemaining()) {
            val p = b.getInt()
            if (!isFor(p) || !who.add(p)) return false
        }
        return field == COST || who.contains(b.getInt(0)) && who.size > 1
    }

    companion object {
        // never used twice
        const val TEXT = 1
        const val WHO = 2
        const val DAY = 3
        const val DONE = 4
        const val COST = 5
        const val DROP = 6
        const val PURSE = 7
        const val PAID = 8
        const val SHOP = 9
        const val AMOUNT = 10
        const val BOUGHT = 11
        const val HOUR = 12
        const val EVENT = 13
        const val FIELDS = 14
        const val LONGEST = 100 // bytes of text
        const val MUCH = 24     // and of how much of it

        @JvmStatic
        fun number(n: Int): ByteArray = if (n == 0) ByteArray(0) else ByteBuffer.allocate(4).putInt(n).array()

        @JvmStatic
        fun hour(minutes: Int): ByteArray = if (minutes < 0) ByteArray(0) else ByteBuffer.allocate(2).putShort(minutes.toShort()).array()

        @JvmStatic
        fun flag(yes: Boolean) = byteArrayOf(if (yes) 1 else 0)

        @JvmStatic
        fun cost(cents: Long, payer: Int, who: Set<Int>) = people(ByteBuffer.allocate(12 + 4 * who.size).putLong(cents).putInt(payer), who)

        @JvmStatic
        fun purse(keeper: Int, one: Boolean, who: Set<Int>) = people(ByteBuffer.allocate(5 + 4 * who.size).putInt(keeper).put(if (one) 1 else 0), who)

        @JvmStatic
        fun paid(from: Int, to: Int, cents: Long): ByteArray = ByteBuffer.allocate(16).putInt(from).putInt(to).putLong(cents).array()

        private fun people(b: ByteBuffer, who: Set<Int>): ByteArray {
            for (p in who) b.putInt(p)
            return b.array()
        }

        private fun money(cents: Long) = cents > 0 && cents <= Costs.MOST

        @JvmStatic
        fun day(d: Int): Boolean {
            val month = d / 100 % 100
            val day = d % 100
            return d >= 2020_01_01 && d <= 2199_12_31 && month in 1..12 && day >= 1 && day <= YearMonth.of(d / 10_000, month).lengthOfMonth()
        }
    }
}
