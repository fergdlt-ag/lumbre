package app.lumbre

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.TreeMap
import java.util.TreeSet
import kotlin.math.max

/** What there is to do, which day, and who owes whom, in each conversation. */
class Tasks(h: Hearth) : Part(h) {
    private var tasks: TreeMap<Long, Task>? = null     // read from the disk when somebody first asks
    private val asked = HashSet<Long>()                // phones that we have asked for everything
    private val compared = HashMap<Long, Long>()       // when we last told each phone what we have
    private val lack = HashMap<Int, Set<Int>>()        // the parts in which somebody lacks something, also of others
    private var dirty = false
    @Volatile @JvmField var changes = 0                // so that a screen knows whether it has to look again

    // ---------------------------------------------------------------- what the screens ask

    /** Those of one conversation: first what has a day, in order, then the rest as they came. */
    fun of(circle: Long): MutableList<Task> = everything().filterTo(ArrayList()) { it.circle() == circle }

    /** Those of all conversations in this tribe. */
    fun everything(): MutableList<Task> {
        synchronized(h) {
            val out = all().values.filter { !it.dropped() }.mapTo(ArrayList()) { it.copy() }
            out.sortWith(Comparator<Task>(::sooner).thenComparing(AGE))
            return out
        }
    }

    /** Is it ours, and are there people now who were not there then? Only whoever wrote it decides whether they see it too. */
    fun narrow(t: Task): Boolean {
        synchronized(h) {
            val f = t.fields[if (t.event()) Task.EVENT else Task.TEXT]
            if (!t.family || f == null || f.by != h.me || t.cost() != null || t.paid() != null || t.purse() != null || t.shop()) return false
            return h.others().any { !t.isFor(it.id) }
        }
    }

    /** The same once more, for all who are here now. Whom it is for never changes, so the old one goes. */
    fun widen(t: Task) {
        synchronized(h) {
            val now = (if (narrow(t)) add(emptySet()) else null) ?: return
            for (k in intArrayOf(Task.TEXT, Task.EVENT, Task.DAY, Task.HOUR, Task.WHO, Task.DONE)) t.fields[k]?.let { write(now, k, it.value) }
            write(t, Task.DROP, Task.flag(true))
        }
    }

    /** Who is in this conversation, though nobody has written a word in it yet. Without us. */
    fun people(circle: Long): MutableSet<Int> {
        val out = TreeSet<Int>()
        for (t in of(circle)) for (p in t.list) if (p != h.me) out.add(p)
        return out
    }

    /** How many of these are ours to do. */
    fun mine(of: List<Task>) = of.count { it.who() == h.me && !it.done() }

    /** A new one, for the people of this conversation. Nobody named: for all. */
    fun add(to: Set<Int>): Task? {
        synchronized(h) {
            if (h.me == 0 || h.closed || all().size >= MOST) return null
            val i = h.item(Item.TEXT, to)
            return Task(i.id, i.family, i.list)
        }
    }

    /** Writes down what is different, and tells the others. */
    fun write(t: Task, field: Int, value: ByteArray) {
        synchronized(h) {
            if (h.me == 0 || h.closed || !t.sane(field, value)) return
            val now = all()[t.id] ?: Task(t.id, t.family, t.list)
            val was = now.fields[field]
            if (if (was == null) value.isEmpty() else was.value.contentEquals(value)) return
            val f = Task.Field(value, if (was == null) h.world.now() else max(h.world.now(), was.time + 1), h.me)
            if (!now.write(field, f)) return
            all()[now.id] = now
            t.write(field, f)
            changed()
            for (id in now.list) tell(h.tribe.get(id))
            if (field == Task.COST && value.isNotEmpty()) renew(now)
        }
    }

    /** We need these. What was bought before comes back to the list, with its memory. */
    fun need(people: Set<Int>, typed: String) {
        synchronized(h) {
            for ((name, amount) in Shop.read(typed)) need(people, name, amount)
        }
    }

    private fun need(people: Set<Int>, name: String, amount: String) {
        val now = add(people) ?: return
        var days = IntArray(0)
        var section = 0
        for (t in of(now.circle())) {
            if (!t.shop() || Shop.key(t.text()) != Shop.key(name)) continue
            if (sees(t, now.list)) {
                if (t.done() || amount.isNotEmpty()) write(t, Task.AMOUNT, amount(amount)) // the one of last time no longer counts
                write(t, Task.DONE, Task.flag(false))
                return
            }
            days = t.bought() // somebody has come since then, and does not know it
            section = t.section()
            write(t, Task.DROP, Task.flag(true))
        }
        write(now, Task.TEXT, text(name))
        write(now, Task.SHOP, byteArrayOf(section.toByte()))
        write(now, Task.AMOUNT, amount(amount))
        write(now, Task.BOUGHT, Shop.days(days))
    }

    /** It is in the basket, or not after all. */
    fun bought(p: Shop.Product, yes: Boolean, today: Int) {
        synchronized(h) {
            for (t in p.all) {
                write(t, Task.DONE, Task.flag(yes))
                write(t, Task.BOUGHT, Shop.days(if (yes) Shop.bought(p.days, today) else Shop.notToday(p.days, today)))
            }
        }
    }

    /**
     * What the same people have spent together. Somebody who came later does not know of what was spent before: so that is settled apart,
     * and each of these sums is the same on the phone of everybody who sees it.
     */
    class Account(t: Task) {
        @JvmField val list = t.list
        @JvmField val family = t.family
        @JvmField val costs: MutableList<Task> = ArrayList() // also what has been given back
        @JvmField var balances: Map<Int, Long> = emptyMap()
        @JvmField var payments: List<Costs.Payment> = emptyList()
    }

    fun accounts(circle: Long): MutableList<Account> {
        val all = LinkedHashMap<Long, Account>()
        val of = of(circle)
        for (t in of) if (t.cost() != null || t.paid() != null) all.getOrPut(Item.circle(t.list)) { Account(t) }.costs.add(t)
        for (a in all.values) {
            val spent = ArrayList<Costs.Cost>()
            for (t in a.costs) {
                t.cost()?.let { spent.add(it) }
                t.paid()?.let { spent.add(Costs.Cost(it.from, it.cents, setOf(it.to))) } // whoever gives money has paid something for the other
            }
            a.balances = Costs.balances(spent, purses(of, a.list).values)
            a.payments = Costs.settle(a.balances)
        }
        return ArrayList(all.values)
    }

    /** Somebody has come since then, and has to know who pays together: it is written once more, for all who are here now. */
    private fun renew(cost: Task) {
        val of = of(cost.circle())
        val count = LinkedHashMap<Task, Costs.Purse?>()
        for (t in of) if (t.purse() != null && !sees(t, cost.list)) count[t] = purses(of, t.list)[t] // null: another one counted
        for ((t, p) in count) {
            val now = Task(Keys.RANDOM.nextLong(), cost.family, cost.list)
            if (p != null) write(now, Task.PURSE, Task.purse(p.keeper, p.one, p.who))
            if (p == null || now.purse() != null) write(t, Task.DROP, Task.flag(true))
        }
    }

    // ---------------------------------------------------------------- between phones

    private fun changed() {
        changes++
        dirty = true
        h.keep()
        h.world.changed()
    }

    /**
     * What this person does not have yet. Each of us says what we wrote ourselves, and gives back to others what was theirs.
     * What a third person wrote, only if it turns out to be missing: and then as what it is, lent.
     */
    private fun tell(p: Tribe.Person?) {
        if (p == null || h.me == 0 || h.closed || !trusted(p)) return
        val lacks = lack[p.id] ?: emptySet()
        for (t in all().values) {
            if (!t.isFor(p.id)) continue
            val b = arrayOfNulls<ByteBuffer>(2) // ours or theirs, and what is lent
            var full = false
            for (k in 1 until Task.FIELDS) {
                val f = t.fields[k]
                if (f == null || f.told.contains(p.id)) continue
                val way = if (f.by == h.me || f.by == p.id) 0 else 1
                if (way == 1 && (!lacks.contains(part(t)) || f.time > h.world.now() - HOUR)) continue
                b[way]?.let {
                    if (it.remaining() < FIELD + f.value.size) {
                        post(p, it, way)
                        b[way] = null
                    }
                }
                full = h.mail.pending(p.device) >= Mail.EACH
                if (full) break // the rest goes when we meet again
                val to = b[way] ?: head(t).also { b[way] = it }
                to.put(k.toByte()).putLong(f.time).putInt(f.by).put(f.value.size.toByte()).put(f.value)
                f.told.add(p.id)
                dirty = true
            }
            for (way in 0..1) b[way]?.let { post(p, it, way) }
            if (full) return
        }
        lack.remove(p.id)
    }

    // An envelope may be lost: it waits for a month and no longer. So now and then two phones tell each other in short what they have,
    // and whoever sees a difference says it all again. That costs one envelope a day, and finds what nobody knew to be missing.

    /** What both of us should have, in short. What we only have from a third person counts as missing for whoever wrote it: so they confirm it. */
    private fun sum(person: Int): ByteArray {
        val out = ByteArray(PARTS * SHORT)
        for (t in all().values) {
            if (!t.isFor(person)) continue
            for (k in 1 until Task.FIELDS) {
                val f = t.fields[k]
                if (f == null || f.lent != 0 && f.by == person) continue
                val one = Keys.sure { MessageDigest.getInstance("SHA-256") }.digest(ByteBuffer.allocate(8 + FIELD + f.value.size)
                    .putLong(t.id).put(k.toByte()).putLong(f.time).putInt(f.by).put(f.value.size.toByte()).put(f.value).array())
                for (i in 0 until SHORT) {
                    val at = part(t) * SHORT + i
                    out[at] = (out[at].toInt() xor one[i].toInt()).toByte()
                }
            }
        }
        return out
    }

    private fun compare(p: Tribe.Person, answer: Boolean) {
        compared[p.device] = h.world.now()
        val sum = sum(p.id)
        if (!answer && sum.all { it.toInt() == 0 }) return // whoever has something will begin
        h.post(p.device, Hearth.inside(SUM, ByteBuffer.allocate(1 + sum.size).put(if (answer) 1 else 0).put(sum).array()), 0, false)
    }

    private fun compared(p: Tribe.Person, b: ByteBuffer) {
        if (!trusted(p) || b.remaining() < 1 + PARTS * SHORT) return
        val answer = b.get().toInt() == 1
        val theirs = Hearth.read(b, ByteArray(PARTS * SHORT))
        val ours = sum(p.id)
        val other = ours.indices.filter { ours[it] != theirs[it] }.mapTo(TreeSet()) { it / SHORT }
        if (other.isEmpty()) return
        for (t in all().values) if (t.isFor(p.id) && other.contains(part(t))) for (f in t.fields) if (f != null && f.time < h.world.now() - HOUR) f.told.remove(p.id)
        lack[p.id] = other
        dirty = true
        tell(p)
        if (!answer) compare(p, true) // perhaps it is us who lack something
        h.keep()
    }

    private fun post(p: Tribe.Person, b: ByteBuffer, way: Int) {
        h.post(p.device, Hearth.inside(if (way == 1) LENT else TASK, b.array()), 0, false)
    }

    override fun met(p: Tribe.Person) {
        if (!trusted(p)) return
        all()
        if (asked.add(p.device)) { // this phone is new, or had a version that knew nothing of this
            h.post(p.device, Hearth.inside(ALL, ByteArray(0)), 0, false)
            compared[p.device] = h.world.now() - Keys.DAY + HOUR // first let it all arrive
            dirty = true
        }
        tell(p)
        if (h.world.now() - (compared[p.device] ?: 0) >= Keys.DAY) compare(p, false)
        if (dirty) h.keep()
    }

    override fun knows(kind: Int) = kind == TASK || kind == ALL || kind == SUM || kind == LENT

    override fun hear(kind: Int, from: Tribe.Person?, b: ByteBuffer): Boolean {
        if (from == null) return true
        val known = !h.unproven.contains(from.device)
        val lent = kind == LENT
        if (!known && (lent || kind == SUM)) return true
        if (kind == SUM) {
            compared(from, b)
            return true
        }
        if (kind == ALL || !known) {
            val all = all()
            if (!known && !asked.remove(from.device) && kind == TASK) return true
            for (t in all.values) for (f in t.fields) f?.told?.remove(from.id)
            if (!known) { // nothing in or out until somebody has said that it is them. Then we begin from the beginning
                dirty = true
                return true
            }
            tell(from)
            changed()
            return true
        }
        val id = b.getLong()
        val family = b.get().toInt() == 1
        val n = b.get().toInt()
        if (n < 2 || n > Item.PEOPLE) return true
        val list = IntArray(n)
        for (k in 0 until n) {
            list[k] = b.getInt()
            if (list[k] <= (if (k == 0) Int.MIN_VALUE else list[k - 1])) return true
        }
        val had = all()[id]
        if (had == null && all().size >= MOST) return true
        val t = had ?: Task(id, family, list)
        if (t.family != family || !t.list.contentEquals(list) || !t.isFor(from.id) || !t.isFor(h.me)) return true
        var news = false
        val ours = t.who() == h.me && t.text().isNotEmpty() // the words may come after
        while (b.remaining() >= FIELD) {
            val field = b.get().toInt()
            if (field == 0) break
            val time = b.getLong()
            val by = b.getInt()
            val size = b.get().toInt() and 255
            if (size > b.remaining()) break
            val value = Hearth.read(b, ByteArray(size))
            // Nobody speaks for others, unless they say that they do. It gives them no power, since everybody here may write the same in their own name;
            // but we show whose word it is until we have it from whoever wrote it. And only what we wrote ourselves, on a phone that we no longer have, may come from somebody else.
            val back = by == h.me && h.first.returning() && time < h.welcomed
            if (field < 0 || field >= Task.FIELDS || time > h.world.now() + Keys.SKEW) continue
            if (if (lent) by == from.id || by == h.me || !t.isFor(by) else by != from.id && !back) continue
            if (!t.sane(field, value)) continue
            val f = Task.Field(value, time, by)
            f.told.add(from.id)
            val was = t.fields[field]
            if (lent) f.lent = from.id
            else if (was != null && was.lent != 0 && t.has(field, f)) { // now we have it from themselves
                was.lent = 0
                was.told.add(from.id)
                changed()
            }
            if (t.write(field, f)) news = true
        }
        if (!news) return true
        all()[id] = t
        if (!lent && !ours && t.who() == h.me && t.text().isNotEmpty() && !t.done()) h.world.asked(from, t)
        changed()
        return true
    }

    // ---------------------------------------------------------------- on the disk

    private fun all(): TreeMap<Long, Task> {
        tasks?.let { return it }
        val read = TreeMap<Long, Task>()
        tasks = read
        val b = ByteBuffer.wrap(h.disk.load("tasks") ?: return read)
        repeat(b.getInt()) { asked.add(b.getLong()) }
        while (b.hasRemaining()) {
            val id = b.getLong()
            val family = b.get().toInt() == 1
            val t = Task(id, family, people(b))
            while (true) {
                val k = b.get().toInt()
                if (k == 0) break
                val time = b.getLong()
                val by = b.getInt()
                val f = Task.Field(Hearth.read(b, ByteArray(b.get().toInt() and 255)), time, by)
                if (k and FROM != 0) f.lent = b.getInt()
                for (p in people(b)) f.told.add(p)
                val field = k and FROM.inv()
                if (field > 0 && field < Task.FIELDS) t.fields[field] = f
            }
            read[id] = t
        }
        return read
    }

    override fun save() {
        if (!dirty) return
        dirty = false
        val all = all().values
        var size = 4 + 8 * asked.size
        for (t in all) {
            size += 11 + 4 * t.list.size
            for (f in t.fields) if (f != null) size += FIELD + 5 + f.value.size + 4 * f.told.size
        }
        val b = ByteBuffer.allocate(size).putInt(asked.size)
        for (d in asked) b.putLong(d)
        for (t in all) {
            b.putLong(t.id).put(if (t.family) 1 else 0).put(t.list.size.toByte())
            for (p in t.list) b.putInt(p)
            for (k in 1 until Task.FIELDS) {
                val f = t.fields[k] ?: continue
                b.put((if (f.lent == 0) k else k or FROM).toByte()).putLong(f.time).putInt(f.by).put(f.value.size.toByte()).put(f.value)
                if (f.lent != 0) b.putInt(f.lent)
                b.put(f.told.size.toByte())
                for (p in f.told) b.putInt(p)
            }
            b.put(0)
        }
        h.disk.save("tasks", b.array().copyOf(b.position()))
    }

    companion object {
        private const val TASK = 23 // envelopes: something written
        private const val ALL = 24  // and "tell me everything, I have nothing"
        private const val SUM = 28  // what I have, in short
        private const val LENT = 29 // and something that a third person wrote
        const val MOST = 10_000     // what is over stays, so this has to last for many years
        private const val PARTS = 64 // the short of it: so many parts, and so many bytes for each
        private const val SHORT = 3
        private const val HOUR = 3_600_000L // what is newer than this may still be on its way
        private const val FIELD = 1 + 8 + 4 + 1
        private const val FROM = 64 // on the disk: this field was lent

        /** What has no day comes last, and what has no hour comes first on its day. */
        @JvmStatic
        fun sooner(a: Task, b: Task): Int {
            val one = if (a.day() == 0) Int.MAX_VALUE else a.day()
            val two = if (b.day() == 0) Int.MAX_VALUE else b.day()
            return if (one != two) one.compareTo(two) else a.hour().compareTo(b.hour())
        }

        private fun born(t: Task) = t.fields.minOf { it?.time ?: Long.MAX_VALUE }

        private val AGE: Comparator<Task> = compareBy<Task> { born(it) }.thenBy { it.id }

        private fun first(s: String, most: Int) = (Note.split(Note.clean(s.toByteArray()), most).firstOrNull() ?: "").toByteArray()

        @JvmStatic
        fun amount(s: String) = first(s.trim { it <= ' ' }, Task.MUCH)

        @JvmStatic
        fun text(s: String) = first(s, Task.LONGEST)

        /** Who pays together, as far as all of these people know. In two at once? Then the older one counts, on every phone. */
        @JvmStatic
        fun purses(of: List<Task>, list: IntArray): MutableMap<Task, Costs.Purse> {
            val out = LinkedHashMap<Task, Costs.Purse>()
            val taken = HashSet<Int>()
            for (t in of.sortedWith(AGE)) {
                val p = t.purse()
                if (p == null || !sees(t, list)) continue
                val who = TreeSet(p.who)
                who.removeAll(taken)
                if (!who.contains(p.keeper) || who.size < 2) continue
                taken.addAll(who)
                out[t] = Costs.Purse(p.keeper, p.one, who)
            }
            return out
        }

        private fun sees(t: Task, list: IntArray) = list.all { t.isFor(it) }

        private fun part(t: Task) = (t.id ushr 58).toInt()

        private fun head(t: Task): ByteBuffer {
            val b = ByteBuffer.allocate(Note.INSIDE - 1).putLong(t.id).put(if (t.family) 1 else 0).put(t.list.size.toByte())
            for (p in t.list) b.putInt(p)
            return b
        }

        private fun people(b: ByteBuffer) = IntArray(b.get().toInt() and 255) { b.getInt() }
    }
}
