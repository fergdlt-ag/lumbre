package app.lumbre

import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

/** The calendar: a month, and below it what there is on a day, or what is coming. */
class DaysTab(private val a: MainActivity, private val plans: PlanPages, private val paper: Paper) {
    var month: YearMonth = YearMonth.now()
        private set
    var day = 0 // chosen in it, or 0

    fun show(body: LinearLayout, all: List<Agenda.Row>) {
        val here = Locale.getDefault()
        val name = month.month.getDisplayName(TextStyle.FULL_STANDALONE, here) + " " + month.year
        val head = LinearLayout(a)
        head.gravity = Gravity.CENTER_VERTICAL
        for (step in -1..1) {
            val t = paper.text(if (step < 0) "\u2039" else if (step > 0) "\u203a" else name, if (step == 0) 18 else 30, Paper.WHITE)
            t.gravity = Gravity.CENTER
            t.minHeight = a.dp(48)
            if (step != 0) {
                t.contentDescription = a.getString(if (step < 0) R.string.month_before else R.string.month_after)
                t.setOnClickListener {
                    month = month.plusMonths(step.toLong())
                    day = 0
                    plans.past = 0
                    plans.refresh()
                }
            }
            head.addView(t, if (step == 0) Paper.rest() else LinearLayout.LayoutParams(a.dp(56), Screen.WRAP))
        }
        body.addView(head)
        val busy = HashMap<Int, MutableSet<Int>>() // a dot for each place that has something on that day
        for (r in all) if (r.first().day() != 0) for (p in plans.of(r)) busy.getOrPut(r.first().day()) { LinkedHashSet() }.add(plans.colour(p))
        val first = WeekFields.of(here).firstDayOfWeek
        var week = week(body)
        for (k in 0L..6L) week.addView(cell(first.plus(k).getDisplayName(TextStyle.NARROW, here), Paper.SOFT))
        var d = month.atDay(1)
        d = d.minusDays((d.dayOfWeek.value - first.value + 7) % 7L)
        do {
            week = week(body)
            repeat(7) {
                week.addView(if (d.month == month.month) dated(d, busy[Paper.number(d)]) else cell("", Paper.WHITE))
                d = d.plusDays(1)
            }
        } while (d.month == month.month)
        val now = month == YearMonth.now() // in another month one wants to see that one, whole
        body.addView(paper.text(if (day != 0) paper.date(day) else if (now) a.getString(R.string.coming) else name, 16, Paper.GOLD), a.wide(12))
        val today = Paper.number(LocalDate.now())
        val (shown, before) = all.filter { it.first().day() != 0 }.partition {
            val on = it.first().day()
            if (day != 0) on == day else if (now) !over(it, today) else on / 100 == month.year * 100 + month.monthValue
        }
        for (r in shown) body.addView(plans.row(r, 0), a.wide(6))
        if (shown.isEmpty()) body.addView(a.words(if (day != 0) R.string.free_day else if (now) R.string.no_days else R.string.free_month, 16, false), a.wide(12))
        if (day == 0 && now) plans.over(body, R.string.earlier_plans, before)
    }

    /** One day of the month that we see. */
    private fun dated(d: LocalDate, busy: Set<Int>?): View {
        val n = Paper.number(d)
        val t = cell("${d.dayOfMonth}", if (n == day) Screen.INK else Paper.WHITE)
        if (busy != null) dots(t, busy, n == day)
        if (n == day) t.background = a.round(Screen.FLAME, 22)
        if (d == LocalDate.now()) t.paintFlags = t.paintFlags or Paint.UNDERLINE_TEXT_FLAG
        t.contentDescription = d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))
        t.setOnClickListener {
            day = if (day == n) 0 else n
            plans.refresh()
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
        val t = paper.text(s, 16, color)
        t.gravity = Gravity.CENTER
        t.setLineSpacing(0f, .75f) // the dots close under the number
        t.layoutParams = LinearLayout.LayoutParams(0, a.dp(38), 1f)
        return t
    }
}
