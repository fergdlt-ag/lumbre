package app.lumbre

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.method.DigitsKeyListener
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Locale
import java.util.TreeSet
import kotlin.math.max

/**
 * The drawer at the edge of every screen: what there is to do, when, and who pays whom.
 * It shows everything there is for us: in all tribes, in one of them, or with somebody. A tribe also has what we share there with each person.
 * Whose something is stands next to it, with one colour for each place.
 */
class PlanPages(a: MainActivity) : Pages(a) {
    private var screen: FrameLayout? = null // where the handle is
    private var handle: TextView? = null
    private var drawer: Drawer? = null
    private var from: Camp? = null    // the tribe of the screen behind
    private var camp: Camp? = null    // and the one that we see. Null: all of them
    private var just: Place? = null   // the conversation of the screen behind
    private var only: Place? = null   // and the one that we see. Null: all of them
    private var to: Place? = null     // chosen for what one writes
    private var known: List<Place> = emptyList() // every place there is, so that each keeps its colour
    private var live: List<Camp> = emptyList()   // the tribes that we see
    private var jump = false          // to those that are over
    private var tab = TASKS
    private var past = 0              // how many of those that are over we see
    private var month = YearMonth.now()
    private var day = 0               // chosen in the calendar, or 0
    private var drawn = ""
    private val usual by lazy { Shop.usual(a.resources.getStringArray(R.array.products)) } // products that everybody buys, and where they are

    /** A conversation in a tribe: all of them, or some. */
    private class Place(val camp: Camp, val circle: Long, val people: Set<Int>) { // without us. Nobody: all
        constructor(camp: Camp, t: Task) : this(camp, t.circle(), if (t.family) emptySet() else t.list.filterTo(TreeSet()) { it != camp.hearth.me })

        fun same(o: Place) = camp === o.camp && circle == o.circle

        fun tasks() = camp.hearth.tasks

        fun all() = tasks().of(circle)

        fun name(person: Int, a: MainActivity): String = if (person == camp.hearth.me) a.getString(R.string.me) else camp.called(person)

        fun names(all: Iterable<Int>, a: MainActivity) = all.joinToString(", ") { name(it, a) }

        /** Which tribe, if there are several, and who sees it. */
        fun label(a: MainActivity) = camp.title(if (people.isEmpty()) a.getString(R.string.everybody) else "\ud83d\udd12 " + a.getString(R.string.only_you_and, names(people, a)))
    }

    /** What is on it while it is open. What it says is written in "refresh". */
    private class Drawer(a: MainActivity) {
        val panel = LinearLayout(a)
        val first = LinearLayout(a)  // everything
        val tribes = LinearLayout(a)
        val people = LinearLayout(a) // of a tribe
        val second = along(a, people)
        val body = LinearLayout(a)
        val chips = LinearLayout(a)
        val tabs = ArrayList<Button>()
        lateinit var whose: Button   // who will see what one writes
        lateinit var more: EditText
    }

    private fun camps(): List<Camp> = Radio.on?.camps?.filter { it.hearth.me != 0 } ?: emptyList()

    private fun everybody(c: Camp) = Place(c, 0, emptySet())

    /** Every place where something can stand: tribe by tribe, first what everybody there sees, then the people, then the groups that have something. */
    private fun places(used: Boolean): List<Place> {
        val all = ArrayList<Place>()
        for (c in camps()) {
            all.add(everybody(c))
            val here = ArrayList<Place>()
            if (!used) c.hearth.others().mapTo(here) { p -> Place(c, c.hearth.circle(setOf(p.id)), setOf(p.id)) }
            for (t in c.hearth.tasks.everything()) {
                val there = Place(c, t)
                if (there.circle != 0L && here.none { it.same(there) }) here.add(there)
            }
            all.addAll(here)
        }
        return all
    }

    /** Another screen takes our place. */
    override fun leave() {
        screen = null
        handle = null
        forget()
    }

    private fun forget() {
        drawer = null
        drawn = ""
    }

    fun isOpen() = drawer != null

    override fun back(): Boolean {
        if (!isOpen()) return false
        close()
        return true
    }

    private fun hearth(): Hearth? {
        val r = Radio.on ?: return null
        return ((only?.camp ?: camp)?.hearth ?: r.hearth).takeIf { it.me != 0 }
    }

    /** To another tribe or conversation. Null: all of them. */
    private fun go(tribe: Camp?, one: Place?) {
        camp = tribe
        only = one
        to = null
        past = 0
        drawn = ""
        refresh()
    }

    // ---------------------------------------------------------------- the handle, and pulling it

    /** Half hidden at the edge. One can pull it to the middle, or just tap it. */
    fun handle(root: FrameLayout) = handle(root, null, null)

    fun handle(root: FrameLayout, circle: Long, people: Set<Int>) {
        val here = Radio.on?.here
        handle(root, here, if (circle == 0L || here == null) null else Place(here, circle, TreeSet(people)))
    }

    private fun handle(root: FrameLayout, here: Camp?, of: Place?) {
        screen = root
        from = here
        camp = here
        just = of
        only = of
        val handle = a.words(R.string.plans, 17, true)
        this.handle = handle
        handle.text = "\u2611"
        handle.gravity = Gravity.CENTER_VERTICAL
        handle.setPadding(a.dp(9), 0, 0, 0)
        handle.background = a.round(0xE6345C74.toInt(), 18)
        handle.isClickable = true
        handle.isFocusable = true
        handle.setOnClickListener { open() }
        val place = FrameLayout.LayoutParams(a.dp(62), a.dp(64), Gravity.TOP or Gravity.RIGHT)
        place.setMargins(0, 0, -a.dp(18), 0) // the rest is out of the screen
        root.addView(handle, place)
        handle.translationY = a.dp(116).toFloat()
        handle.setOnApplyWindowInsetsListener { v, i ->
            @Suppress("DEPRECATION") val top = i.systemWindowInsetTop
            v.translationY = (a.dp(if (TribePages.many()) 176 else 116) + top).toFloat()
            i
        }
        var start = 0f
        handle.setOnTouchListener { v, e ->
            val pulled = start - e.rawX
            val wide = root.width
            val panel = drawer?.panel
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> start = e.rawX
                MotionEvent.ACTION_MOVE -> if (panel != null || pulled > ViewConfiguration.get(a).scaledTouchSlop) {
                    if (panel == null) build()
                    drawer?.panel?.translationX = max(0f, wide - max(0f, pulled) * 1.6f)
                }
                MotionEvent.ACTION_UP -> if (panel == null) v.performClick()
                    else if (pulled > wide * .2f) panel.animate().translationX(0f).setDuration(150)
                    else close()
                MotionEvent.ACTION_CANCEL -> if (panel != null) close()
            }
            true
        }
        refresh()
    }

    /** Straight to the list. */
    fun shopping() {
        tab = SHOP
        open()
    }

    fun open() {
        if (drawer != null) return
        build()
        val panel = drawer?.panel ?: return
        panel.translationX = root().width.toFloat()
        panel.animate().translationX(0f).setDuration(180)
    }

    private fun root() = screen!! // there is one as long as there is a handle

    fun close() {
        val gone = drawer?.panel ?: return
        forget()
        camp = from
        only = just
        to = null
        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(gone.windowToken, 0)
        val root = root()
        behind(root, null)
        gone.animate().translationX(gone.width.toFloat()).setDuration(150).withEndAction { root.removeView(gone) }
        refresh()
    }

    private fun build() {
        val screen = screen ?: return
        if (hearth() == null) return
        day = 0
        past = 0
        camp = from
        only = just
        to = null
        val d = Drawer(a)
        drawer = d
        val panel = d.panel
        panel.orientation = LinearLayout.VERTICAL
        panel.setBackgroundColor(Screen.DEEP)
        panel.isClickable = true // nothing goes through to what is behind
        panel.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
        panel.setOnApplyWindowInsetsListener { v, i ->
            @Suppress("DEPRECATION") v.setPadding(a.dp(12), a.dp(8) + i.systemWindowInsetTop, a.dp(12), a.dp(8) + i.systemWindowInsetBottom)
            i
        }
        val top = LinearLayout(a)
        top.gravity = Gravity.CENTER_VERTICAL
        top.addView(a.backArrow())
        top.addView(d.first)
        top.addView(along(a, d.tribes), rest())
        panel.addView(top)
        panel.addView(d.second)
        val row = LinearLayout(a)
        for ((which, name) in intArrayOf(R.string.tasks, R.string.shopping, R.string.calendar, R.string.costs).withIndex()) {
            val b = a.button(name, false) {
                tab = which
                past = 0
                drawn = ""
                refresh()
            }
            b.setSingleLine()
            b.setAutoSizeTextTypeUniformWithConfiguration(9, 15, 1, TypedValue.COMPLEX_UNIT_SP)
            b.minHeight = a.dp(48)
            b.setPadding(a.dp(5), 0, a.dp(5), 0)
            d.tabs.add(b)
            val one = LinearLayout.LayoutParams(0, a.dp(48), 1f)
            one.setMargins(a.dp(2), a.dp(6), a.dp(2), a.dp(6))
            row.addView(b, one)
        }
        panel.addView(row)
        d.body.orientation = LinearLayout.VERTICAL
        val scroll = ScrollView(a)
        scroll.addView(d.body)
        panel.addView(scroll, LinearLayout.LayoutParams(Screen.FILL, 0, 1f))
        panel.addView(along(a, d.chips))
        val whose = a.button(R.string.whom_for, false) { ask { } }
        whose.textSize = 15f
        whose.setSingleLine()
        whose.ellipsize = TextUtils.TruncateAt.END
        whose.gravity = Gravity.CENTER_VERTICAL or Gravity.START
        whose.minHeight = a.dp(48)
        d.whose = whose
        panel.addView(whose, a.wide(4))
        val foot = LinearLayout(a)
        foot.gravity = Gravity.CENTER_VERTICAL
        val more = a.field(a.getString(R.string.new_task), "")
        more.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        more.imeOptions = EditorInfo.IME_ACTION_DONE
        more.setOnEditorActionListener { _, _, _ ->
            add()
            true
        }
        more.addTextChangedListener(Screen.watch { chips() })
        d.more = more
        foot.addView(more, rest())
        val plus = a.button(R.string.add, true) { add() }
        plus.text = "+"
        plus.textSize = 24f
        plus.contentDescription = a.getString(R.string.add)
        val corner = LinearLayout.LayoutParams(a.dp(60), a.dp(56))
        corner.setMargins(a.dp(8), 0, 0, 0)
        foot.addView(plus, corner)
        panel.addView(foot, a.wide(6))
        behind(screen, panel)
        screen.addView(panel, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        panel.requestApplyInsets()
        drawn = ""
        refresh()
    }

    /** What is left of a row. */
    private fun rest() = LinearLayout.LayoutParams(0, Screen.WRAP, 1f)

    /** What we see, always in sight: everything, one tribe, or what we share with somebody in it. */
    private fun head(d: Drawer) {
        val many = TribePages.many()
        d.first.removeAllViews()
        d.first.setPadding(a.dp(8), 0, 0, 0)
        d.tribes.removeAllViews()
        d.people.removeAllViews()
        mark(chip(d.first, a.getString(R.string.everything), a.getString(R.string.everything)) { go(null, null) }, WHITE, only == null && (camp == null || !many))
        if (many) for (c in camps()) mark(chip(d.tribes, c.name(), c.name()) { go(c, null) }, colour(everybody(c)), camp === c)
        val one = if (many) camp else Radio.on?.here
        d.second.visibility = if (many && one != null) View.VISIBLE else View.GONE
        if (one != null) for (p in known) if (p.camp === one) {
            val name = if (p.people.isEmpty()) a.getString(R.string.for_all) else p.names(p.people, a)
            val on = only?.same(p) == true
            mark(chip(if (many) d.people else d.tribes, if (p.people.isEmpty()) name else "\ud83d\udd12 $name", name) { go(one, if (on) null else p) }, colour(p), on)
        }
    }

    private fun mark(b: Button, colour: Int, on: Boolean) {
        b.background = a.round(if (on) colour else PALE, 24)
        b.setTextColor(if (on) Screen.INK else colour)
        b.isSelected = on
    }

    private fun colour(p: Place): Int {
        val i = known.indexOfFirst { it.same(p) }
        return if (i < 0) SOFT else COLOURS[i % COLOURS.size]
    }

    /** Everything that stands in one place, in a frame with its colour and its name. */
    private fun frame(body: LinearLayout, p: Place): LinearLayout {
        val out = LinearLayout(a)
        out.setBackgroundColor(FAINT)
        out.addView(side(p), LinearLayout.LayoutParams(a.dp(5), LayoutParams.MATCH_PARENT))
        val inside = LinearLayout(a)
        inside.orientation = LinearLayout.VERTICAL
        inside.setPadding(a.dp(10), a.dp(8), a.dp(6), a.dp(8))
        val name = text(p.label(a), 16, colour(p))
        name.typeface = Typeface.DEFAULT_BOLD
        inside.addView(name)
        out.addView(inside, rest())
        body.addView(out, a.wide(10))
        return inside
    }

    private fun side(p: Place): View {
        val v = View(a)
        v.setBackgroundColor(colour(p))
        return v
    }

    /** Whoever hears the screen instead of seeing it should not wander into what the drawer covers. */
    private fun behind(root: FrameLayout, panel: View?) {
        for (i in 0 until root.childCount) {
            val v = root.getChildAt(i)
            if (v.importantForAccessibility != View.IMPORTANT_FOR_ACCESSIBILITY_NO)
                v.importantForAccessibility = if (panel == null) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    // ---------------------------------------------------------------- what is in it

    override fun refresh() {
        val handle = handle ?: return
        val h = hearth()
        val d = drawer
        handle.visibility = if (h == null || d != null) View.GONE else View.VISIBLE
        if (h == null) return
        val now = "$tab $month $day $past ${LocalDate.now()} ${d != null}" + camps().joinToString("") { c ->
            " ${c.id}${c.name()}${c.hearth.tasks.changes}" + c.hearth.tribe.people().joinToString("") { it.name + it.gone }
        }
        if (drawn == now) return // reading it all takes time, and this is asked often
        drawn = now
        val seen = seen()
        val mine = seen.indices.sumOf { live[it].hearth.tasks.mine(seen[it]) } // each tribe has its own number for us
        handle.text = if (mine > 0) "\u2611$mine" else "\u2611"
        handle.contentDescription = a.getString(R.string.plans) + (if (mine > 0) ". " + a.getString(R.string.for_you, mine) else "")
        if (d == null) return
        known = places(false)
        head(d)
        aim()
        for ((k, b) in d.tabs.withIndex()) {
            b.background = a.round(if (k == tab) Screen.FLAME else PALE, 24)
            b.setTextColor(if (k == tab) Screen.INK else WHITE)
            b.isSelected = k == tab
        }
        d.more.setHint(when (tab) {
            MONEY -> R.string.new_cost
            SHOP -> R.string.new_product
            DAYS -> R.string.new_event
            else -> R.string.new_task
        })
        d.body.removeAllViews()
        when (tab) {
            TASKS -> tasks(d.body, Agenda.of(seen))
            SHOP -> shop(d.body)
            DAYS -> days(d.body, Agenda.of(seen))
            else -> money(d.body)
        }
        chips()
    }

    /** What we see, tribe by tribe. */
    private fun seen(): List<List<Task>> {
        val one = only
        live = (one?.camp ?: camp)?.let { listOf(it) } ?: camps()
        return live.map { if (one != null) one.all() else it.hearth.tasks.everything() }
    }

    /** The places that we see. */
    private fun open(all: List<Place>) = all.filter { only?.same(it) ?: (camp == null || camp === it.camp) }

    /** Where each of them stands. */
    private fun of(r: Agenda.Row) = r.all.indices.map { Place(live[r.tribes[it]], r.all[it]) }

    /** Whom it will be for. Null: we do not know yet, because there are several tribes. */
    private fun target(): Place? = only ?: to ?: (camp ?: if (TribePages.many()) null else Radio.on?.here)?.let { everybody(it) }

    /** Says so, before one writes. */
    private fun aim() {
        val whose = drawer?.whose ?: return
        val p = target()
        whose.text = (if (p == null) a.getString(R.string.whom_for) else a.getString(R.string.who_will, p.label(a))) + (if (only == null) "  \u25be" else "")
        whose.setTextColor(if (p == null) WHITE else colour(p))
        whose.isClickable = only == null
    }

    private fun ask(then: (Place) -> Unit) {
        if (only == null) pick(R.string.whom_for, open(places(false))) {
            to = it
            aim()
            chips()
            then(it)
        }
    }

    private fun where(then: (Place) -> Unit) {
        val p = target()
        if (p != null) then(p) else ask(then)
    }

    private fun pick(title: Int, all: List<Place>, then: (Place) -> Unit) {
        val names = all.map { it.label(a) }.toTypedArray()
        AlertDialog.Builder(a).setTitle(title).setItems(names) { _, i -> then(all[i]) }.setNegativeButton(android.R.string.cancel, null).show()
    }

    /** What stands in the line below becomes one more of what we are looking at. */
    private fun add() {
        val more = drawer?.more ?: return
        if (hearth() == null) return
        val text = more.text.toString().trim { it <= ' ' }
        val kind = tab
        if (text.isEmpty() && kind != MONEY) {
            more.requestFocus()
            return
        }
        where { p ->
            if (kind == SHOP) {
                more.setText("")
                p.tasks().need(p.people, text)
                chips()
            } else p.tasks().add(p.people)?.let { t ->
                more.setText("")
                when (kind) {
                    MONEY -> edit(p, t, text, true, false)
                    DAYS -> edit(p, t, text, false, true) // it still needs its day and hour
                    else -> p.tasks().write(t, Task.TEXT, Tasks.text(text))
                }
            }
        }
    }

    /** Each place with its own. What stands in several is in the first of them, and says so. */
    private fun tasks(body: LinearLayout, all: List<Agenda.Row>) {
        val (done, left) = all.filter { !it.first().event() }.partition { it.done() }
        for (p in open(places(true))) {
            val here = left.filter { of(it)[0].same(p) }
            if (here.isEmpty()) continue
            val inside = frame(body, p)
            for (r in here) inside.addView(row(r, 1))
        }
        if (left.isEmpty() && done.isEmpty()) body.addView(a.words(R.string.no_tasks, 17, false), a.wide(32))
        over(body, R.string.done_tasks, done)
    }

    /** What is over stays. But first only how many there are, and then not all at once. */
    private fun over(body: LinearLayout, title: Int, all: List<Agenda.Row>) {
        if (all.isEmpty()) return
        val b = a.button(title, false) {
            past = if (past == 0) 30 else 0
            jump = past > 0
            refresh()
        }
        b.text = a.getString(title) + "  \u00b7  " + all.size + (if (past == 0) "  \u25be" else "  \u25b4")
        b.contentDescription = a.getString(title)
        body.addView(b, a.wide(16))
        if (jump) body.post { if (b.parent != null) (body.parent as ScrollView).smoothScrollTo(0, b.top) } // they open below what one sees
        jump = false
        for (r in all.takeLast(past).asReversed()) body.addView(row(r, 0), a.wide(6)) // the latest first
        if (past > 0 && past < all.size) body.addView(a.button(R.string.show_more, false) {
            past += 30
            refresh()
        }, a.wide(8))
    }

    private fun box(says: String, on: Boolean, then: (Boolean) -> Unit): View {
        val box = CheckBox(a)
        box.isChecked = on
        box.buttonTintList = ColorStateList.valueOf(GOLD)
        box.contentDescription = says
        box.minimumWidth = a.dp(48)
        box.minimumHeight = a.dp(48)
        box.setOnClickListener { then(box.isChecked) }
        return box
    }

    /** A box to tick, what it is, and under it when, how much, and whose it is: all the places from this one on. */
    private fun row(r: Agenda.Row, first: Int): View {
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        val t = r.first()
        val at = of(r)
        if (first == 0) {
            row.setBackgroundColor(FAINT)
            row.addView(side(at[0]), LinearLayout.LayoutParams(a.dp(5), LayoutParams.MATCH_PARENT))
        }
        if (t.event()) {
            val d = dayOf(t.day())
            val sign = text("${d.dayOfMonth}\n${d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}", 14, GOLD)
            sign.gravity = Gravity.CENTER
            sign.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            row.addView(sign, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
        } else row.addView(box(t.text(), r.done()) { yes -> for (i in at.indices) at[i].tasks().write(r.all[i], Task.DONE, Task.flag(yes)) })
        val says = line(t.text(), about(at[0], t), !t.event() && r.done()) {
            if (at.size == 1) edit(at[0], t, t.text(), false, t.event())
            else pick(R.string.change_where, at) { p -> // it is one thing for us, but each place has its own
                val one = r.all[at.indexOf(p)]
                edit(p, one, one.text(), false, one.event())
            }
        }
        for (p in at.drop(first)) says.addView(text(p.label(a), 14, colour(p)))
        row.addView(says, rest())
        return row
    }

    // ---------------------------------------------------------------- the shop

    /** What we need, as one walks through the shop. Below, what is in the basket already. */
    private fun shop(body: LinearLayout) {
        var none = true
        for (p in open(places(true))) {
            val all = Shop.products(p.all(), usual).filter { it.needed || it.last() == today() }
            if (all.isEmpty()) continue
            shop(p, all, frame(body, p))
            none = false
        }
        if (none) body.addView(a.words(R.string.no_shopping, 17, false), a.wide(24))
    }

    private fun shop(at: Place, products: List<Shop.Product>, inside: LinearLayout) {
        val sections = a.resources.getStringArray(R.array.sections)
        val (needed, had) = products.partition { it.needed }
        var section = 0
        for (p in needed) {
            if (p.section != section) inside.addView(text(sections[p.section - 1], 14, GOLD), a.wide(10))
            section = p.section
            inside.addView(product(at, p))
        }
        if (needed.isEmpty()) inside.addView(a.words(R.string.all_bought, 17, false), a.wide(12))
        if (had.isEmpty()) return
        inside.addView(text(a.getString(R.string.in_basket), 14, GOLD), a.wide(16))
        for (p in had) inside.addView(product(at, p))
        inside.addView(a.button(R.string.shop_cost, false) { at.tasks().add(at.people)?.let { edit(at, it, a.getString(R.string.shopping), true, false) } }, a.wide(12))
    }

    private fun product(at: Place, p: Shop.Product): View {
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(box(p.name, !p.needed) {
            at.tasks().bought(p, it, today())
            chips()
        })
        row.addView(line(p.name + (if (p.needed && p.amount.isNotEmpty()) "  \u00b7  " + p.amount else ""), "", !p.needed) { change(at, p) }, rest())
        return row
    }

    /** Over the line where one writes: what we probably mean, or probably need. */
    private fun chips() {
        val d = drawer ?: return
        d.chips.removeAllViews()
        if (tab != SHOP) return
        val at = target() ?: return
        val typed = d.more.text.toString()
        val all = Shop.products(at.all(), usual)
        if (typed.trim { it <= ' ' }.isEmpty()) {
            for (p in Shop.guess(all, today(), 12)) {
                val due = p.due(today())
                chip(d.chips, (if (due) "\u23f0 " else "") + p.name, if (due) a.getString(R.string.due, p.name, p.every()) else p.name) { at.tasks().need(at.people, p.name) }
            }
            return
        }
        for (name in Shop.complete(all, usual, typed, 8)) chip(d.chips, name, name) {
            val comma = typed.lastIndexOf(',') // what stands before is already said
            val much = Shop.read(typed.substring(comma + 1))[0][1]
            d.more.setText("")
            if (comma > 0) at.tasks().need(at.people, typed.substring(0, comma))
            at.tasks().need(at.people, (if (much.isEmpty()) "" else "$much ") + name)
        }
    }

    private fun chip(to: LinearLayout, name: String, says: String, tap: () -> Unit): Button {
        val b = a.button(R.string.add, false) {
            tap()
            chips()
        }
        b.text = name
        b.contentDescription = says
        b.textSize = 15f
        b.minHeight = a.dp(48)
        b.setPadding(a.dp(14), 0, a.dp(14), 0)
        val at = LinearLayout.LayoutParams(Screen.WRAP, a.dp(48))
        at.setMargins(0, a.dp(4), a.dp(6), 0)
        to.addView(b, at)
        return b
    }

    /** The inside of a question with several things to fill in. */
    private fun form(): LinearLayout {
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(8))
        box.setBackgroundColor(Screen.DEEP)
        return box
    }

    /** Its name, how much, and where it is in the shop. It learns the place for the next time. */
    private fun change(at: Place, p: Shop.Product) {
        val sections = a.resources.getStringArray(R.array.sections)
        var section = p.section
        val box = form()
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
        if (p.every() > 0) box.addView(text(a.getString(R.string.bought_every, p.every()), 14, SOFT), a.wide(10))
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

    private fun line(text: String, under: String, over: Boolean, tap: View.OnClickListener?): LinearLayout {
        val two = LinearLayout(a)
        two.orientation = LinearLayout.VERTICAL
        two.setPadding(a.dp(6), a.dp(8), a.dp(6), a.dp(8))
        two.minimumHeight = a.dp(48)
        two.gravity = Gravity.CENTER_VERTICAL
        val big = text(text, 18, if (over) SOFT else WHITE)
        if (over) big.paintFlags = big.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        two.addView(big)
        if (under.isNotEmpty()) two.addView(text(under, 14, SOFT))
        if (tap != null) two.setOnClickListener(tap)
        return two
    }

    private fun text(s: String, size: Int, color: Int): TextView {
        val t = TextView(a)
        t.text = s
        t.textSize = size.toFloat()
        t.setTextColor(color)
        return t
    }

    private fun about(at: Place, t: Task) = listOfNotNull(
        if (t.who() != 0) at.name(t.who(), a) else null,
        if (t.day() != 0) date(t.day()) + (if (t.hour() < 0) "" else "  " + hour(t.hour())) else null,
        t.cost()?.let { Costs.show(it.cents) },
        if (t.lent() != 0) a.getString(R.string.recovered, at.name(t.lent(), a)) else null
    ).joinToString("  \u00b7  ")

    /** As this phone writes the hours. */
    private fun hour(minutes: Int): String {
        val c = Calendar.getInstance()
        c.set(2027, 0, 15, minutes / 60, minutes % 60)
        return android.text.format.DateFormat.getTimeFormat(a).format(c.time)
    }

    private fun date(day: Int): String {
        val d = dayOf(day)
        val today = LocalDate.now()
        if (d == today) return a.getString(R.string.today)
        if (d == today.plusDays(1)) return a.getString(R.string.tomorrow)
        return d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }

    // ---------------------------------------------------------------- the calendar

    private fun days(body: LinearLayout, all: List<Agenda.Row>) {
        val here = Locale.getDefault()
        val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, here) + " " + month.year
        val head = LinearLayout(a)
        head.gravity = Gravity.CENTER_VERTICAL
        for (step in -1..1) {
            val t = text(if (step < 0) "\u2039" else if (step > 0) "\u203a" else name, if (step == 0) 18 else 30, WHITE)
            t.gravity = Gravity.CENTER
            t.minHeight = a.dp(48)
            if (step != 0) {
                t.contentDescription = a.getString(if (step < 0) R.string.month_before else R.string.month_after)
                t.setOnClickListener {
                    month = month.plusMonths(step.toLong())
                    day = 0
                    past = 0
                    refresh()
                }
            }
            head.addView(t, if (step == 0) rest() else LinearLayout.LayoutParams(a.dp(56), Screen.WRAP))
        }
        body.addView(head)
        val busy = HashMap<Int, MutableSet<Int>>() // a dot for each place that has something on that day
        for (r in all) if (r.first().day() != 0) for (p in of(r)) busy.getOrPut(r.first().day()) { LinkedHashSet() }.add(colour(p))
        val first = WeekFields.of(here).firstDayOfWeek
        var week = week(body)
        for (k in 0L..6L) week.addView(cell(first.plus(k).getDisplayName(TextStyle.NARROW, here), SOFT))
        var d = month.atDay(1)
        d = d.minusDays((d.dayOfWeek.value - first.value + 7) % 7L)
        do {
            week = week(body)
            repeat(7) {
                week.addView(if (d.month == month.month) dated(d, busy[number(d)]) else cell("", WHITE))
                d = d.plusDays(1)
            }
        } while (d.month == month.month)
        val now = month == YearMonth.now() // in another month one wants to see that one, whole
        body.addView(text(if (day != 0) date(day) else if (now) a.getString(R.string.coming) else name, 16, GOLD), a.wide(12))
        val today = number(LocalDate.now())
        val (shown, before) = all.filter { it.first().day() != 0 }.partition {
            val on = it.first().day()
            if (day != 0) on == day else if (now) !over(it, today) else on / 100 == month.year * 100 + month.monthValue
        }
        for (r in shown) body.addView(row(r, 0), a.wide(6))
        if (shown.isEmpty()) body.addView(a.words(if (day != 0) R.string.free_day else if (now) R.string.no_days else R.string.free_month, 16, false), a.wide(12))
        if (day == 0 && now) over(body, R.string.earlier_plans, before)
    }

    /** One day of the month that we see. */
    private fun dated(d: LocalDate, busy: Set<Int>?): View {
        val n = number(d)
        val t = cell("${d.dayOfMonth}", if (n == day) Screen.INK else WHITE)
        if (busy != null) dots(t, busy, n == day)
        if (n == day) t.background = a.round(Screen.FLAME, 22)
        if (d == LocalDate.now()) t.paintFlags = t.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        t.contentDescription = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
        t.setOnClickListener {
            day = if (day == n) 0 else n
            refresh()
        }
        return t
    }

    /** An event is over with its day. A task, once it is also done. */
    private fun over(r: Agenda.Row, today: Int) = r.first().day() < today && (r.first().event() || r.done())

    private fun dots(day: TextView, colours: Set<Int>, chosen: Boolean) {
        val s = SpannableStringBuilder(day.text).append("\n")
        for (c in colours.take(4)) {
            s.append("\u25cf")
            s.setSpan(ForegroundColorSpan(if (chosen) Screen.INK else c), s.length - 1, s.length, 0)
            s.setSpan(RelativeSizeSpan(.9f), s.length - 1, s.length, 0)
        }
        day.text = s
        day.typeface = Typeface.DEFAULT_BOLD
    }

    private fun week(body: LinearLayout): LinearLayout {
        val w = LinearLayout(a)
        body.addView(w)
        return w
    }

    private fun cell(s: String, color: Int): TextView {
        val t = text(s, 16, color)
        t.gravity = Gravity.CENTER
        t.setLineSpacing(0f, .75f) // the dots close under the number
        t.layoutParams = LinearLayout.LayoutParams(0, a.dp(38), 1f)
        return t
    }

    // ---------------------------------------------------------------- money

    /** Each place settles its own: whom we owe here has nothing to do with there. */
    private fun money(body: LinearLayout) {
        val all = open(places(true)).filter { it.tasks().accounts(it.circle).isNotEmpty() }.ifEmpty { listOfNotNull(target()) }
        for (p in all) money(p, frame(body, p))
        if (all.isEmpty()) body.addView(a.words(R.string.no_costs, 17, false), a.wide(32))
    }

    private fun money(at: Place, inside: LinearLayout) {
        val tasks = at.tasks()
        val accounts = tasks.accounts(at.circle)
        for (one in accounts) {
            if (accounts.size > 1) inside.addView(text(a.getString(R.string.between, at.names(one.list.asIterable(), a)), 14, SOFT), a.wide(16))
            if (one.payments.isEmpty()) inside.addView(text("\u2713  " + a.getString(R.string.even), 18, GOLD), a.wide(12))
            else inside.addView(text(a.getString(R.string.to_settle), 16, GOLD), a.wide(12))
            for (p in one.payments) inside.addView(debt(at, one, p))
            inside.addView(text(a.getString(R.string.spent), 16, GOLD), a.wide(16))
            for (t in one.costs) {
                t.paid()?.let { p ->
                    inside.addView(line("\u2713 " + at.name(p.from, a) + " \u2192 " + at.name(p.to, a) + "  " + Costs.show(p.cents), a.getString(R.string.is_paid), false) { drop(at, t, R.string.paid_undo) })
                }
                t.cost()?.let { c ->
                    val who = if (c.who.size == t.list.size) a.getString(R.string.everybody) else at.names(c.who, a)
                    inside.addView(line(t.text() + "  " + Costs.show(c.cents), a.getString(R.string.paid_for, at.name(c.payer, a), who), false) { edit(at, t, t.text(), true, false) })
                }
            }
        }
        if (accounts.isEmpty()) inside.addView(a.words(R.string.no_costs, 17, false), a.wide(32))
        val now = tasks.add(at.people) ?: return
        if (now.list.size < 3) return // between two there is nothing to put together
        val purses = Tasks.purses(at.all(), now.list)
        inside.addView(text(a.getString(R.string.purses), 16, GOLD), a.wide(20))
        for ((t, p) in purses) {
            inside.addView(line(at.names(p.who, a), a.getString(if (p.one) R.string.purse_one else R.string.purse_each, at.name(p.keeper, a)), false) { drop(at, t, R.string.purse_undo) })
        }
        inside.addView(a.button(R.string.purse_new, false) { purse(at, now, purses.values) }, a.wide(8))
    }

    /** Who still owes whom, and a button for when it is paid. */
    private fun debt(at: Place, one: Tasks.Account, p: Costs.Payment): View {
        val payer = at.name(p.from, a)
        val paid = at.name(p.to, a)
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(line("$payer \u2192 $paid", Costs.show(p.cents), false, null), rest())
        val b = a.button(R.string.is_paid, false) {
            AlertDialog.Builder(a).setMessage(a.getString(R.string.paid_sure, payer, paid, Costs.show(p.cents)))
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.is_paid) { _, _ ->
                    at.tasks().write(Task(Keys.RANDOM.nextLong(), one.family, one.list), Task.PAID, Task.paid(p.from, p.to, p.cents))
                }.show()
        }
        b.minHeight = a.dp(48)
        row.addView(b, LinearLayout.LayoutParams(Screen.WRAP, Screen.WRAP))
        return row
    }

    private fun drop(at: Place, t: Task, question: Int) {
        AlertDialog.Builder(a).setMessage(question).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.throw_away) { _, _ -> at.tasks().write(t, Task.DROP, Task.flag(true)) }.show()
    }

    /** Who, who pays for them, and whether they count as one. */
    private fun purse(at: Place, t: Task, taken: Collection<Costs.Purse>) {
        val free = t.list.filter { p -> taken.none { p in it.who } }
        several(at, R.string.purse_who, free, emptySet(), 2) { who ->
            one(at, R.string.purse_keeper, who.toList(), false) { keeper ->
                val ways = arrayOf(a.getString(R.string.count_each), a.getString(R.string.count_one))
                AlertDialog.Builder(a).setTitle(R.string.purse_count).setItems(ways) { _, i -> at.tasks().write(t, Task.PURSE, Task.purse(keeper, i == 1, who)) }.show()
            }
        }
    }

    private fun one(at: Place, title: Int, from: List<Int>, nobody: Boolean, then: (Int) -> Unit) {
        val all = if (nobody) listOf(0) + from else from
        val names = all.map { if (it == 0) a.getString(R.string.nobody) else at.name(it, a) }.toTypedArray()
        AlertDialog.Builder(a).setTitle(title).setItems(names) { _, i -> then(all[i]) }.show()
    }

    private fun several(at: Place, title: Int, all: List<Int>, had: Set<Int>, least: Int, then: (Set<Int>) -> Unit) {
        val names = all.map { at.name(it, a) }.toTypedArray()
        val on = BooleanArray(all.size) { all[it] in had }
        AlertDialog.Builder(a).setTitle(title).setMultiChoiceItems(names, on) { _, i, yes -> on[i] = yes }
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
                val who = all.filterIndexedTo(TreeSet()) { i, _ -> on[i] }
                if (who.size >= least) then(who)
            }.show()
    }

    // ---------------------------------------------------------------- one task

    /** Everything about it in one place. Only what is changed here is written, so nobody treads on what others change meanwhile. */
    private fun edit(at: Place, t: Task, words: String, money: Boolean, event: Boolean) {
        val h = at.camp.hearth
        val was = t.cost()
        val fresh = t.fields[Task.TEXT] == null && was == null
        val all = t.list.filter { h.tribe.get(it)?.gone == false }.sorted()
        var who = t.who()
        var on = if (t.day() != 0 || !event) t.day() else if (day != 0) day else number(LocalDate.now())
        var minutes = t.hour()
        var payer = was?.payer ?: h.me
        var share: Set<Int> = TreeSet(was?.who ?: all)

        val box = form()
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
            which.text = a.getString(R.string.which_day) + ": " + (if (on == 0) "\u2013" else date(on))
            clock.text = a.getString(R.string.which_hour) + ": " + (if (minutes < 0) "\u2013" else hour(minutes))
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
            val d = if (on == 0) LocalDate.now() else dayOf(on)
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

    private fun change(at: Place, t: Task, field: Int, value: ByteArray) {
        val was = t.fields[field]?.value ?: ByteArray(0)
        if (!was.contentEquals(value)) at.tasks().write(t, field, value)
    }

    companion object {
        private const val TASKS = 0
        private const val SHOP = 1
        private const val DAYS = 2
        private const val MONEY = 3
        private const val WHITE = FireView.CREAM
        private const val PALE = 0x26FFF1D6
        private const val FAINT = 0x14FFFFFF
        private val SOFT = 0xFFDCCFBE.toInt()
        private val GOLD = 0xFFFFD08A.toInt()
        private val COLOURS = intArrayOf(0xFFFFC857.toInt(), 0xFF8EC9FF.toInt(), 0xFF7BD389.toInt(), 0xFFFF9BB3.toInt(), 0xFFC9A6FF.toInt(), 0xFFFFA36C.toInt(), 0xFF6FE0D6.toInt(), 0xFFE8E48F.toInt())

        /** A line that one moves with a finger if it is longer than the screen. */
        private fun along(a: MainActivity, line: View): View {
            val s = HorizontalScrollView(a)
            s.isHorizontalScrollBarEnabled = false
            s.addView(line)
            return s
        }

        private fun today() = LocalDate.now().toEpochDay().toInt()

        private fun dayOf(day: Int): LocalDate = LocalDate.of(day / 10_000, day / 100 % 100, day % 100)

        private fun number(d: LocalDate) = d.year * 10_000 + d.monthValue * 100 + d.dayOfMonth
    }
}
