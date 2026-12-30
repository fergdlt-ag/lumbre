package app.lumbre

import java.nio.ByteBuffer
import java.text.Normalizer
import java.util.TreeMap
import kotlin.math.max

/**
 * The shopping list. Each product is a task that never goes away: ticked means that there is enough at home. So the list remembers by itself
 * what we buy, everybody has the same memory, and it guesses from when we bought it before. Nothing of this leaves the tribe.
 */
object Shop {
    const val OTHER = 10 // sections go from 1 to this one, in the order in which one walks through the shop
    const val KEEP = 10  // so many times that something was bought are remembered

    /** What people call the same thing, perhaps written twice by two of them at once. */
    class Product(@JvmField val key: String) {
        @JvmField val all: MutableList<Task> = ArrayList() // the first one gives its name
        @JvmField var name = ""
        @JvmField var amount = ""
        @JvmField var needed = false
        @JvmField var section = OTHER
        @JvmField var days = IntArray(0) // when it was bought, the oldest first, counted from 1970

        fun last() = if (days.isEmpty()) 0 else days.last()

        /** Every so many days, in the middle of all the times. 0: too early to say. */
        fun every(): Int {
            if (days.size < 3) return 0
            val gaps = IntArray(days.size - 1) { days[it + 1] - days[it] }
            gaps.sort()
            return gaps[gaps.size / 2]
        }

        /** It must be running out. But what nobody has bought for long is not missed. */
        fun due(today: Int): Boolean {
            val every = every()
            val since = today - last()
            return !needed && every > 0 && since >= max(1, every - every / 5) && since <= every * 3 + 14
        }
    }

    private fun simple(name: String) = Normalizer.normalize(name, Normalizer.Form.NFD).lowercase()

    private fun plain(name: String) = simple(name).replace(Regex("\\p{M}"), "")

    private fun String.cut() = trim { it <= ' ' }

    /** "Limones " and "limón" are the same. */
    @JvmStatic
    fun key(name: String) = simple(name).split(Regex("\\s+")).map { word ->
        var w = word.filter { it.isLetterOrDigit() }
        if (w.length > 3 && w.endsWith('s')) w = w.dropLast(1)
        if (w.length > 3 && w.endsWith('e') && w[w.length - 2] in "lnrd") w = w.dropLast(1) // limones, apples
        w
    }.filter { it.isNotEmpty() }.joinToString(" ")

    /** "2 kg de tomates, leche x3" is two things: each one with its name and how much. */
    @JvmStatic
    fun read(typed: String): MutableList<Array<String>> {
        val out = ArrayList<Array<String>>()
        var from = 0
        for (i in 0..typed.length) {
            val end = i == typed.length
            if (!end && typed[i] !in ",\n;") continue
            if (!end && typed[i] == ',' && i > 0 && i + 1 < typed.length && digit(typed[i - 1]) && digit(typed[i + 1])) continue // 1,5 kg
            val one = one(typed.substring(from, i).cut())
            if (key(one[0]).isNotEmpty()) out.add(one)
            from = i + 1
        }
        return out
    }

    const val CART = "\uD83D\uDED2 " // how a message begins that went to the list
    private val ASK = listOf("bring", "buy", "compra", "comprar")

    /** "bring: milk, bread" or "/bring milk" in a message goes to the list. How long the word is that says so, or 0. */
    @JvmStatic
    fun asks(typed: String): Int {
        var from = 0
        while (from < typed.length && typed[from] == ' ') from++
        val slash = from < typed.length && typed[from] == '/'
        if (slash) from++
        var end = from
        while (end < typed.length && typed[end].isLetter()) end++
        if (typed.substring(from, end).lowercase() !in ASK) return 0
        if (end < typed.length && typed[end] == ':') return end + 1
        return if (slash && (end == typed.length || typed[end] in " [\n")) end else 0
    }

    /** What stands after that word, also between brackets. */
    @JvmStatic
    fun asked(typed: String) = typed.substring(asks(typed)).cut().removePrefix("[").removeSuffix("]").cut()

    private fun digit(c: Char) = c in '0'..'9'

    private val UNITS = listOf("kg", "g", "l", "ml", "cl", "kilo", "kilos", "litro", "litros", "litre", "litres", "x")

    private fun unit(s: String) = s.lowercase() in UNITS

    private fun one(s: String): Array<String> {
        val w = s.split(Regex("\\s+"))
        if (w.size < 2) return arrayOf(s, "")
        val end = w.last()
        if (end.length in 2..4 && end[0] == 'x' && number(end.substring(1))) return arrayOf(join(w, 0, w.size - 1), end.substring(1))
        var k = 0
        var much = ""
        if (number(w[0])) {
            much = w[k++]
            if (w.size > 2 && unit(w[1])) {
                if (!w[1].equals("x", ignoreCase = true)) much += " " + w[1]
                k++
            }
        } else if (digit(w[0][0]) && unit(w[0].dropWhile { digit(it) || it == '.' || it == ',' })) much = w[k++].replace("x", "") // 500g
        if (k > 0 && w.size > k + 1 && (w[k].equals("de", ignoreCase = true) || w[k].equals("of", ignoreCase = true))) k++
        return arrayOf(join(w, k, w.size), much)
    }

    private fun number(s: String) = s.isNotEmpty() && s.length <= 6 && digit(s.first()) && digit(s.last()) &&
        s.all { digit(it) || it == ',' || it == '.' } && s.count { !digit(it) } < 2

    private fun join(w: List<String>, from: Int, to: Int) = w.subList(from, to).joinToString(" ").cut()

    /** Which section each usual product is in. The names come from the language of the phone: "3|leche, yogures". */
    @JvmStatic
    fun usual(lines: Array<String>): MutableMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (line in lines) {
            val section = line.substringBefore('|').toInt()
            for (name in line.substringAfter('|').split(",")) out[name.cut()] = section
        }
        return out
    }

    /** All products of a conversation, as one walks through the shop. */
    @JvmStatic
    fun products(of: List<Task>, usual: Map<String, Int>): MutableList<Product> {
        val where = HashMap<String, Int>()
        for ((name, section) in usual) where[key(name)] = section
        val all = TreeMap<String, Product>()
        for (t in of.sortedBy { it.id }) { // two phones choose the same one
            if (!t.shop()) continue
            val key = key(t.text())
            if (key.isEmpty()) continue
            val p = all.getOrPut(key) { Product(key) }
            if (p.all.isEmpty()) p.name = t.text()
            p.all.add(t)
            if (!t.done()) {
                p.needed = true
                if (p.amount.isEmpty()) p.amount = t.amount()
            }
            if (t.section() != 0) p.section = t.section()
            p.days = together(p.days, t.bought())
        }
        for (p in all.values) if (p.section == OTHER && p.all.all { it.section() == 0 }) p.section = section(p.key, where)
        return all.values.sortedWith(compareBy<Product> { it.section }.thenBy { it.key }).toMutableList()
    }

    /** "leche entera" is where the "leche" is. Several words together say more than one, and the first one more than the rest. */
    private fun section(key: String, where: Map<String, Int>): Int {
        val w = key.split(" ")
        for (size in w.size downTo 1) for (from in 0..w.size - size) where[join(w, from, from + size)]?.let { return it }
        return OTHER
    }

    private fun together(a: IntArray, b: IntArray) = (a + b).distinct().sorted().takeLast(KEEP).toIntArray()

    /** Before writing anything: what must be running out, and then what we buy most. */
    @JvmStatic
    fun guess(all: List<Product>, today: Int, most: Int): MutableList<Product> = all.filter { !it.needed && it.last() != today }
        .sortedWith(compareByDescending<Product> { it.due(today) }.thenByDescending { it.days.size }.thenByDescending { it.last() }.thenBy { it.key })
        .take(most).toMutableList()

    /** While writing: what we have bought before, and then what people usually buy. */
    @JvmStatic
    fun complete(all: List<Product>, usual: Map<String, Int>, typed: String, most: Int): MutableList<String> {
        val parts = read(typed)
        val out = ArrayList<String>()
        if (parts.isEmpty() || typed.cut().endsWith(",")) return out
        val start = plain(parts.last()[0])
        val names = LinkedHashMap<String, String>()
        for (p in all.sortedByDescending { it.days.size }) names[p.key] = p.name
        for (name in usual.keys) names.putIfAbsent(key(name), name)
        for (first in booleanArrayOf(true, false)) for (name in names.values) { // those that begin like that, then those with a word that does
            val plain = plain(name)
            if (out.size < most && (if (first) plain.startsWith(start) else !plain.startsWith(start) && plain.contains(" $start"))) out.add(name)
        }
        return out
    }

    // ---------------------------------------------------------------- how it is kept in a task

    @JvmStatic
    fun days(days: IntArray): ByteArray {
        val b = ByteBuffer.allocate(4 * days.size)
        for (d in days) b.putInt(d)
        return b.array()
    }

    @JvmStatic
    fun bought(days: IntArray, today: Int) = if (days.isNotEmpty() && days.last() >= today) days else together(days, intArrayOf(today))

    @JvmStatic
    fun notToday(days: IntArray, today: Int) = if (days.isNotEmpty() && days.last() == today) days.copyOf(days.size - 1) else days
}
