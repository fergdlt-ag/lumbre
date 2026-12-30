package app.lumbre

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.InputType
import android.text.method.DigitsKeyListener
import android.view.View
import android.widget.ScrollView
import java.time.LocalDate
import java.util.TreeSet

/** The questions about one thing of the drawer: a task, an event or a cost, a product, and who pays together. They know nothing of the drawer. */
class Forms(private val a: MainActivity, private val paper: Paper) {
    /** Everything about it in one place. Only what is changed here is written, so nobody treads on what others change meanwhile. */
    fun edit(at: Place, t: Task, words: String, money: Boolean, event: Boolean, day: Int = 0) { // "day": the one that somebody looks at
        val h = at.camp.hearth
        val was = t.cost()
        val fresh = t.fields[Task.TEXT] == null && was == null
        val all = t.list.filter { h.tribe.get(it)?.gone == false }.sorted()
        var who = t.who()
        var on = if (t.day() != 0 || !event) t.day() else if (day != 0) day else Paper.number(LocalDate.now())
        var minutes = t.hour()
        var payer = was?.payer ?: h.me
        var share: Set<Int> = TreeSet(was?.who ?: all)

        val box = paper.form()
        val text = a.field(a.getString(if (money) R.string.what_cost else if (event) R.string.what_event else R.string.what_task), words)
        text.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        box.addView(text)
        val does = a.button(R.string.who_does, false, null)
        val which = a.button(R.string.which_day, false, null)
        val clock = a.button(R.string.which_hour, false, null)
        val paid = a.button(R.string.who_paid, false, null)
        val split = a.button(R.string.who_shares, false, null)
        val price = a.field(a.getString(R.string.price), if (was == null) "" else Costs.show(was.cents))
        price.setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        price.keyListener = DigitsKeyListener.getInstance("0123456789.,")
        val say = {
            does.text = a.getString(R.string.who_does) + ": " + (if (who == 0) a.getString(R.string.nobody) else at.name(who, a))
            which.text = a.getString(R.string.which_day) + ": " + (if (on == 0) "\u2013" else paper.date(on))
            clock.text = a.getString(R.string.which_hour) + ": " + (if (minutes < 0) "\u2013" else paper.hour(minutes))
            clock.visibility = if (on == 0) View.GONE else View.VISIBLE
            paid.text = a.getString(R.string.who_paid) + ": " + at.name(payer, a)
            split.text = a.getString(R.string.who_shares) + ": " + (if (share.containsAll(all)) a.getString(R.string.everybody) else at.names(share, a))
            val seen = if (price.text.isNotEmpty()) View.VISIBLE else View.GONE
            paid.visibility = seen
            split.visibility = seen
        }
        does.setOnClickListener {
            one(at, R.string.who_does, all, true) {
                who = it
                say()
            }
        }
        which.setOnClickListener {
            val d = if (on == 0) LocalDate.now() else Paper.dayOf(on)
            val pick = DatePickerDialog(a, { _, year, m, one ->
                on = year * 10_000 + (m + 1) * 100 + one
                say()
            }, d.year, d.monthValue - 1, d.dayOfMonth)
            if (!event) pick.setButton(AlertDialog.BUTTON_NEUTRAL, a.getString(R.string.no_day)) { _, _ ->
                on = 0
                say()
            }
            pick.show()
        }
        clock.setOnClickListener {
            val pick = TimePickerDialog(a, { _, one, minute ->
                minutes = one * 60 + minute
                say()
            }, if (minutes < 0) 12 else minutes / 60, if (minutes < 0) 0 else minutes % 60, android.text.format.DateFormat.is24HourFormat(a))
            pick.setButton(AlertDialog.BUTTON_NEUTRAL, a.getString(R.string.no_hour)) { _, _ ->
                minutes = -1
                say()
            }
            pick.show()
        }
        paid.setOnClickListener {
            one(at, R.string.who_paid, all, false) {
                payer = it
                say()
            }
        }
        split.setOnClickListener {
            several(at, R.string.who_shares, all, share, 1) {
                share = it
                say()
            }
        }
        price.addTextChangedListener(Screen.watch { say() })
        val order = if (money) listOf(price, paid, split, does, which, clock) else if (event) listOf(which, clock, price, paid, split) else listOf(does, which, clock, price, paid, split)
        for (v in order) box.addView(v, a.wide(10))
        say()
        var me: AlertDialog? = null
        if (!fresh && h.tasks.narrow(t)) box.addView(a.button(R.string.widen, false) {
            h.tasks.widen(t)
            me?.dismiss()
        }, a.wide(10))
        val scroll = ScrollView(a)
        scroll.addView(box)
        val b = AlertDialog.Builder(a).setView(scroll).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok, null)
        if (!fresh) b.setNeutralButton(R.string.throw_away) { _, _ -> h.tasks.write(t, Task.DROP, Task.flag(true)) }
        val d = b.show()
        me = d
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val s = price.text.toString().trim { it <= ' ' }
            val cents = if (s.isEmpty()) 0L else Costs.read(s)
            val nameless = text.text.toString().trim { it <= ' ' }.isEmpty()
            val wrong = cents < 0 || money && was == null && cents == 0L
            if (nameless) text.error = a.getString(R.string.need_words)
            if (wrong) price.error = a.getString(R.string.need_price)
            if (!nameless && !wrong) {
                change(at, t, Task.TEXT, Tasks.text(text.text.toString()))
                if (event) change(at, t, Task.EVENT, Task.flag(true))
                change(at, t, Task.WHO, Task.number(who))
                change(at, t, Task.DAY, Task.number(on))
                change(at, t, Task.HOUR, Task.hour(if (on == 0) -1 else minutes))
                change(at, t, Task.COST, if (cents == 0L) ByteArray(0) else Task.cost(cents, payer, share))
                d.dismiss()
            }
        }
        if (money && words.isNotEmpty() && was == null) price.requestFocus()
    }

    /** Its name, how much, and where it is in the shop. It learns the place for the next time. */
    fun change(at: Place, p: Shop.Product) {
        val sections = a.resources.getStringArray(R.array.sections)
        var section = p.section
        val box = paper.form()
        val name = a.field(a.getString(R.string.product), p.name)
        val much = a.field(a.getString(R.string.how_much), p.amount)
        name.setSingleLine()
        much.setSingleLine()
        box.addView(name)
        box.addView(much, a.wide(10))
        val where = a.button(R.string.section, false, null)
        val say = { where.text = a.getString(R.string.section) + ": " + sections[section - 1] }
        say()
        where.setOnClickListener {
            AlertDialog.Builder(a).setTitle(R.string.section).setItems(sections) { _, i ->
                section = i + 1
                say()
            }.show()
        }
        box.addView(where, a.wide(10))
        if (p.every() > 0) box.addView(paper.text(a.getString(R.string.bought_every, p.every()), 14, Paper.SOFT), a.wide(10))
        AlertDialog.Builder(a).setView(box).setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.forget_product) { _, _ -> for (t in p.all) at.tasks().write(t, Task.DROP, Task.flag(true)) }
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val said = name.text.toString()
                for (t in p.all) {
                    if (said != p.name && Shop.key(said).isNotEmpty()) change(at, t, Task.TEXT, Tasks.text(said))
                    if (much.text.toString() != p.amount) change(at, t, Task.AMOUNT, Tasks.amount(much.text.toString()))
                    if (section != p.section) change(at, t, Task.SHOP, byteArrayOf(section.toByte()))
                }
            }.show()
    }

    /** Who, who pays for them, and whether they count as one. */
    fun purse(at: Place, t: Task, taken: Collection<Costs.Purse>) {
        val free = t.list.filter { p -> taken.none { p in it.who } }
        several(at, R.string.purse_who, free, emptySet(), 2) { who ->
            one(at, R.string.purse_keeper, who.toList(), false) { keeper ->
                val ways = arrayOf(a.getString(R.string.count_each), a.getString(R.string.count_one))
                AlertDialog.Builder(a).setTitle(R.string.purse_count).setItems(ways) { _, i -> at.tasks().write(t, Task.PURSE, Task.purse(keeper, i == 1, who)) }.show()
            }
        }
    }

    fun drop(at: Place, t: Task, question: Int) {
        AlertDialog.Builder(a).setMessage(question).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.throw_away) { _, _ -> at.tasks().write(t, Task.DROP, Task.flag(true)) }.show()
    }

    /** One of these people, or nobody. */
    private fun one(at: Place, title: Int, from: List<Int>, nobody: Boolean, then: (Int) -> Unit) {
        val all = if (nobody) listOf(0) + from else from
        val names = all.map { if (it == 0) a.getString(R.string.nobody) else at.name(it, a) }.toTypedArray()
        AlertDialog.Builder(a).setTitle(title).setItems(names) { _, i -> then(all[i]) }.show()
    }

    /** Some of these people. */
    private fun several(at: Place, title: Int, all: List<Int>, had: Set<Int>, least: Int, then: (Set<Int>) -> Unit) {
        val names = all.map { at.name(it, a) }.toTypedArray()
        val on = BooleanArray(all.size) { all[it] in had }
        AlertDialog.Builder(a).setTitle(title).setMultiChoiceItems(names, on) { _, i, yes -> on[i] = yes }
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                val who = all.filterIndexedTo(TreeSet()) { i, _ -> on[i] }
                if (who.size >= least) then(who)
            }.show()
    }

    /** Only what is different is written. */
    private fun change(at: Place, t: Task, field: Int, value: ByteArray) {
        val was = t.fields[field]?.value ?: ByteArray(0)
        if (!was.contentEquals(value)) at.tasks().write(t, field, value)
    }
}
