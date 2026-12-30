package app.lumbre

import java.math.BigInteger
import java.text.DecimalFormatSymbols
import java.util.TreeMap
import java.util.TreeSet
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Who pays whom, after sharing what was spent. In cents, so that nothing is lost or invented on the way.
 * Some people pay together, like a parent with three children among friends: that is a purse, and only whoever keeps it pays or is paid.
 */
object Costs {
    const val MOST = 100_000_000_00L // nobody shares more than this, and sums of them still fit

    /** "12.5", "12,50" or "12", as people write it. -1 if it is no amount. */
    @JvmStatic
    fun read(text: String): Long {
        val s = text.trim { it <= ' ' }.replace(',', '.')
        val whole = s.substringBefore('.')
        val rest = s.substringAfter('.', "")
        if (whole.isEmpty() || whole.length > 9 || rest.length > 2 || !(whole + rest).all { it in '0'..'9' }) return -1
        return whole.toLong() * 100 + rest.padEnd(2, '0').toLong()
    }

    /** Without a currency: each group knows its own. */
    @JvmStatic
    fun show(cents: Long): String {
        val dot = DecimalFormatSymbols.getInstance().decimalSeparator
        val all = abs(cents)
        return (if (cents < 0) "-" else "") + all / 100 + dot + (if (all % 100 < 10) "0" else "") + all % 100
    }

    /** Somebody paid something for some people. */
    class Cost(@JvmField val payer: Int, @JvmField val cents: Long, who: Collection<Int>) {
        @JvmField val who = TreeSet(who)

        init {
            require(cents in 1..MOST && who.isNotEmpty())
        }
    }

    /** People who pay together. As one: the four of them count like one person alone. Otherwise each of them counts. */
    class Purse(@JvmField val keeper: Int, @JvmField val one: Boolean, who: Collection<Int>) {
        @JvmField val who = TreeSet(who + keeper)
    }

    class Payment(@JvmField val from: Int, @JvmField val to: Int, @JvmField val cents: Long)

    /**
     * What each has to get back, or to pay if it is less than zero. They add up to zero. It is rounded only once, at the end,
     * so everybody is less than a cent away from their exact part, also after a hundred costs.
     */
    @JvmStatic
    fun balances(costs: List<Cost>, purses: Collection<Purse>): Map<Int, Long> {
        val purse = TreeMap<Int, Purse>()
        for (p in purses) for (one in p.who) require(purse.put(one, p) == null) { "in two purses" }
        var scale = BigInteger.ONE // all parts are kept as whole numbers of 1/scale cents
        val parts = costs.map { c ->
            val part = TreeMap<Int, Int>()
            for (one in c.who) {
                val p = purse[one]
                if (p != null && p.one) part[p.keeper] = 1
                else (p?.keeper ?: one).let { part[it] = (part[it] ?: 0) + 1 }
            }
            val all = part.values.sum().toBigInteger()
            scale = scale * all / scale.gcd(all)
            part
        }
        val exact = TreeMap<Int, BigInteger>()
        fun add(who: Int, what: BigInteger) {
            exact[who] = (exact[who] ?: BigInteger.ZERO) + what
        }
        for ((c, part) in costs.zip(parts)) {
            val paid = c.cents.toBigInteger() * scale
            add(purse[c.payer]?.keeper ?: c.payer, paid)
            val one = paid / part.values.sum().toBigInteger()
            for ((who, n) in part) add(who, -one * n.toBigInteger())
        }
        // Down to whole cents, and the cents that are left go to whoever lost most. If two lost the same, the same one on every phone.
        val out = TreeMap<Int, Long>()
        val lost = TreeMap<Int, BigInteger>()
        var left = 0L
        for ((who, what) in exact) {
            var (whole, rest) = what.divideAndRemainder(scale)
            if (rest.signum() < 0) {
                whole -= BigInteger.ONE
                rest += scale
            }
            out[who] = whole.toLong()
            lost[who] = rest
            left -= whole.toLong()
        }
        val order = exact.keys.sortedWith { a, b ->
            val most = lost.getValue(b).compareTo(lost.getValue(a))
            if (most != 0) most else a.compareTo(b)
        }
        for (n in 0 until left.toInt()) out[order[n]] = out.getValue(order[n]) + 1
        return out
    }

    /**
     * The fewest payments that leave everybody even. People whose balances add up to zero can settle among themselves, and a group of n needs
     * n - 1 payments: so it looks for as many such groups as possible. Exact up to 16 people who owe or are owed; good beyond that.
     */
    @JvmStatic
    fun settle(balances: Map<Int, Long>): List<Payment> {
        require(balances.values.sum() == 0L) { "it does not add up" }
        val who = balances.filterValues { it != 0L }.keys.toMutableList()
        val out = ArrayList<Payment>()
        if (who.size > 16) { // first those who fit exactly in pairs
            var i = 0
            while (i < who.size) {
                val j = (i + 1 until who.size).firstOrNull { balances.getValue(who[i]) == -balances.getValue(who[it]) }
                if (j == null) i++
                else {
                    group(balances, listOf(who[i], who[j]), out)
                    who.removeAt(j)
                    who.removeAt(i)
                }
            }
        }
        if (who.size > 16) {
            group(balances, who, out)
            return out
        }
        val all = 1 shl who.size
        val total = LongArray(all)
        val best = IntArray(all) // how many groups that add up to zero can be made with these people
        for (set in 1 until all) {
            total[set] = total[set and (set - 1)] + balances.getValue(who[set.countTrailingZeroBits()])
            for (i in who.indices) if ((set shr i) and 1 != 0) best[set] = max(best[set], best[set xor (1 shl i)])
            if (total[set] == 0L) best[set]++
        }
        var now = ArrayList<Int>()
        var set = all - 1
        while (set != 0) { // back along the best way: each time the rest adds up to zero, a group is complete
            val goal = best[set] - (if (total[set] == 0L) 1 else 0)
            val i = who.indices.first { (set shr it) and 1 != 0 && best[set xor (1 shl it)] == goal }
            now.add(who[i])
            set = set xor (1 shl i)
            if (total[set] != 0L) continue
            group(balances, now, out)
            now = ArrayList()
        }
        return out
    }

    /** One group: whoever owes most pays whoever is owed most, so that nobody has to make many small payments. */
    private fun group(balances: Map<Int, Long>, who: List<Int>, out: MutableList<Payment>) {
        val left = TreeMap<Int, Long>()
        for (one in who) left[one] = balances.getValue(one)
        while (true) {
            val poor = left.entries.minBy { it.value } // the first of them, if two owe the same
            val rich = left.entries.maxBy { it.value }
            if (poor.value == 0L) return
            val pays = min(-poor.value, rich.value)
            out.add(Payment(poor.key, rich.key, pays))
            left[poor.key] = poor.value + pays
            left[rich.key] = rich.value - pays
        }
    }
}
