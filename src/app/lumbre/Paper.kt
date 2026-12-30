package app.lumbre

import android.content.res.ColorStateList
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Calendar

/** What the drawer is written on: words, lines with a box to tick, days and hours, all in the same hand. */
class Paper(private val a: MainActivity) {
    fun box(says: String, on: Boolean, then: (Boolean) -> Unit): View {
        val box = CheckBox(a)
        box.isChecked = on
        box.buttonTintList = ColorStateList.valueOf(GOLD)
        box.contentDescription = says
        box.minimumWidth = a.dp(48)
        box.minimumHeight = a.dp(48)
        box.setOnClickListener { then(box.isChecked) }
        return box
    }

    /** A small button in a row that one moves with a finger. */
    fun chip(to: LinearLayout, name: String, says: String, tap: () -> Unit): Button {
        val b = a.button(R.string.add, false) { tap() }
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
    fun form(): LinearLayout {
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(a.dp(16), a.dp(16), a.dp(16), a.dp(8))
        box.setBackgroundColor(Screen.DEEP)
        return box
    }

    fun line(text: String, under: String, over: Boolean, tap: View.OnClickListener?): LinearLayout {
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

    fun text(s: String, size: Int, color: Int): TextView {
        val t = TextView(a)
        t.text = s
        t.textSize = size.toFloat()
        t.setTextColor(color)
        return t
    }

    fun about(at: Place, t: Task) = listOfNotNull(
        if (t.who() != 0) at.name(t.who(), a) else null,
        if (t.day() != 0) date(t.day()) + (if (t.hour() < 0) "" else "  " + hour(t.hour())) else null,
        t.cost()?.let { Costs.show(it.cents) },
        if (t.lent() != 0) a.getString(R.string.recovered, at.name(t.lent(), a)) else null
    ).joinToString("  \u00b7  ")

    /** As this phone writes the hours. */
    fun hour(minutes: Int): String {
        val c = Calendar.getInstance()
        c.set(2027, 0, 15, minutes / 60, minutes % 60)
        return android.text.format.DateFormat.getTimeFormat(a).format(c.time)
    }

    fun date(day: Int): String {
        val d = dayOf(day)
        val today = LocalDate.now()
        if (d == today) return a.getString(R.string.today)
        if (d == today.plusDays(1)) return a.getString(R.string.tomorrow)
        return d.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }

    companion object {
        const val WHITE = FireView.CREAM
        const val PALE = 0x26FFF1D6
        const val FAINT = 0x14FFFFFF
        val SOFT = 0xFFDCCFBE.toInt()
        val GOLD = 0xFFFFD08A.toInt()

        /** What is left of a row. */
        fun rest() = LinearLayout.LayoutParams(0, Screen.WRAP, 1f)

        fun today() = LocalDate.now().toEpochDay().toInt()

        fun dayOf(day: Int): LocalDate = LocalDate.of(day / 10_000, day / 100 % 100, day % 100)

        fun number(d: LocalDate) = d.year * 10_000 + d.monthValue * 100 + d.dayOfMonth
    }
}
