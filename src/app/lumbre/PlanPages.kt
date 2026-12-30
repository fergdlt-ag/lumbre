package app.lumbre

import android.app.AlertDialog
import android.graphics.Typeface
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import java.util.TreeSet
import kotlin.math.max

/**
 * The drawer at the edge of every screen: what there is to do, when, and who pays whom.
 * It shows everything there is for us: in all tribes, in one of them, or with somebody. A tribe also has what we share there with each person.
 * Whose something is stands next to it, with one colour for each place.
 */
class PlanPages(a: MainActivity) : Pages(a) {
    private val paper = Paper(a)
    private val forms = Forms(a, paper)
    private val shop = ShopTab(a, this, paper, forms)
    private val days = DaysTab(a, this, paper)
    private val money = MoneyTab(a, this, paper, forms)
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
    var past = 0              // how many of those that are over we see
    private var drawn = ""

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
    fun places(used: Boolean): List<Place> {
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
        days.day = 0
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
        top.addView(along(a, d.tribes), Paper.rest())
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
        foot.addView(more, Paper.rest())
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

    /** What we see, always in sight: everything, one tribe, or what we share with somebody in it. */
    private fun head(d: Drawer) {
        val many = TribePages.many()
        d.first.removeAllViews()
        d.first.setPadding(a.dp(8), 0, 0, 0)
        d.tribes.removeAllViews()
        d.people.removeAllViews()
        mark(paper.chip(d.first, a.getString(R.string.everything), a.getString(R.string.everything)) { go(null, null) }, Paper.WHITE, only == null && (camp == null || !many))
        if (many) for (c in camps()) mark(paper.chip(d.tribes, c.name(), c.name()) { go(c, null) }, colour(everybody(c)), camp === c)
        val one = if (many) camp else Radio.on?.here
        d.second.visibility = if (many && one != null) View.VISIBLE else View.GONE
        if (one != null) for (p in known) if (p.camp === one) {
            val name = if (p.people.isEmpty()) a.getString(R.string.for_all) else p.names(p.people, a)
            val on = only?.same(p) == true
            mark(paper.chip(if (many) d.people else d.tribes, if (p.people.isEmpty()) name else "\ud83d\udd12 $name", name) { go(one, if (on) null else p) }, colour(p), on)
        }
    }

    private fun mark(b: Button, colour: Int, on: Boolean) {
        b.background = a.round(if (on) colour else Paper.PALE, 24)
        b.setTextColor(if (on) Screen.INK else colour)
        b.isSelected = on
    }

    fun colour(p: Place): Int {
        val i = known.indexOfFirst { it.same(p) }
        return if (i < 0) Paper.SOFT else COLOURS[i % COLOURS.size]
    }

    /** Everything that stands in one place, in a frame with its colour and its name. */
    fun frame(body: LinearLayout, p: Place): LinearLayout {
        val out = LinearLayout(a)
        out.setBackgroundColor(Paper.FAINT)
        out.addView(side(p), LinearLayout.LayoutParams(a.dp(5), LayoutParams.MATCH_PARENT))
        val inside = LinearLayout(a)
        inside.orientation = LinearLayout.VERTICAL
        inside.setPadding(a.dp(10), a.dp(8), a.dp(6), a.dp(8))
        val name = paper.text(p.label(a), 16, colour(p))
        name.typeface = Typeface.DEFAULT_BOLD
        inside.addView(name)
        out.addView(inside, Paper.rest())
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
        val now = "$tab ${days.month} ${days.day} $past ${LocalDate.now()} ${d != null}" + camps().joinToString("") { c ->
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
            b.background = a.round(if (k == tab) Screen.FLAME else Paper.PALE, 24)
            b.setTextColor(if (k == tab) Screen.INK else Paper.WHITE)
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
            SHOP -> shop.show(d.body)
            DAYS -> days.show(d.body, Agenda.of(seen))
            else -> money.show(d.body)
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
    fun open(all: List<Place>) = all.filter { only?.same(it) ?: (camp == null || camp === it.camp) }

    /** Where each of them stands. */
    fun of(r: Agenda.Row) = r.all.indices.map { Place(live[r.tribes[it]], r.all[it]) }

    /** Whom it will be for. Null: we do not know yet, because there are several tribes. */
    fun target(): Place? = only ?: to ?: (camp ?: if (TribePages.many()) null else Radio.on?.here)?.let { everybody(it) }

    /** Says so, before one writes. */
    private fun aim() {
        val whose = drawer?.whose ?: return
        val p = target()
        whose.text = (if (p == null) a.getString(R.string.whom_for) else a.getString(R.string.who_will, p.label(a))) + (if (only == null) "  \u25be" else "")
        whose.setTextColor(if (p == null) Paper.WHITE else colour(p))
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
                    MONEY -> forms.edit(p, t, text, true, false)
                    DAYS -> forms.edit(p, t, text, false, true, days.day) // it still needs its day and hour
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
    fun over(body: LinearLayout, title: Int, all: List<Agenda.Row>) {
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

    /** A box to tick, what it is, and under it when, how much, and whose it is: all the places from this one on. */
    fun row(r: Agenda.Row, first: Int): View {
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        val t = r.first()
        val at = of(r)
        if (first == 0) {
            row.setBackgroundColor(Paper.FAINT)
            row.addView(side(at[0]), LinearLayout.LayoutParams(a.dp(5), LayoutParams.MATCH_PARENT))
        }
        if (t.event()) {
            val d = Paper.dayOf(t.day())
            val sign = paper.text("${d.dayOfMonth}\n${d.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())}", 14, Paper.GOLD)
            sign.gravity = Gravity.CENTER
            sign.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            row.addView(sign, LinearLayout.LayoutParams(a.dp(48), a.dp(48)))
        } else row.addView(paper.box(t.text(), r.done()) { yes -> for (i in at.indices) at[i].tasks().write(r.all[i], Task.DONE, Task.flag(yes)) })
        val says = paper.line(t.text(), paper.about(at[0], t), !t.event() && r.done()) {
            if (at.size == 1) forms.edit(at[0], t, t.text(), false, t.event(), days.day)
            else pick(R.string.change_where, at) { p -> // it is one thing for us, but each place has its own
                val one = r.all[at.indexOf(p)]
                forms.edit(p, one, one.text(), false, one.event(), days.day)
            }
        }
        for (p in at.drop(first)) says.addView(paper.text(p.label(a), 14, colour(p)))
        row.addView(says, Paper.rest())
        return row
    }

    /** Over the line where one writes: what we probably mean, or probably need. */
    fun chips() {
        val d = drawer ?: return
        d.chips.removeAllViews()
        if (tab == SHOP) target()?.let { shop.chips(d.chips, d.more, it) }
    }

    companion object {
        private const val TASKS = 0
        private const val SHOP = 1
        private const val DAYS = 2
        private const val MONEY = 3
        private val COLOURS = intArrayOf(0xFFFFC857.toInt(), 0xFF8EC9FF.toInt(), 0xFF7BD389.toInt(), 0xFFFF9BB3.toInt(), 0xFFC9A6FF.toInt(), 0xFFFFA36C.toInt(), 0xFF6FE0D6.toInt(), 0xFFE8E48F.toInt())

        /** A line that one moves with a finger if it is longer than the screen. */
        private fun along(a: MainActivity, line: View): View {
            val s = HorizontalScrollView(a)
            s.isHorizontalScrollBarEnabled = false
            s.addView(line)
            return s
        }
    }
}
