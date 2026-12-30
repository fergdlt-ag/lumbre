package app.lumbre

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView

/** What one can do here, one line for each thing, with a small picture that says it faster than words. */
class Menu(private val a: Screen) {
    private class Line(val sign: String, val text: String, val does: () -> Unit)

    private val lines = ArrayList<Line>()

    fun add(sign: String, text: Int, does: () -> Unit) = add(sign, a.getString(text), does)

    fun add(sign: String, text: String, does: () -> Unit) {
        lines.add(Line(sign, text, does))
    }

    fun show(title: String? = null) {
        val rows = object : ArrayAdapter<Line>(a, 0, lines) {
            override fun getView(i: Int, old: View?, parent: ViewGroup): View = row(lines[i], parent)
        }
        val d = AlertDialog.Builder(a).setAdapter(rows) { _, i -> lines[i].does() }
        if (title != null) d.setTitle(title)
        d.show()
    }

    private fun row(l: Line, parent: ViewGroup): View {
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        row.minimumHeight = a.dp(56)
        row.setPadding(a.dp(20), a.dp(6), a.dp(20), a.dp(6))
        val text = a.plain(l.text, 17f)
        text.setTextColor((View.inflate(parent.context, android.R.layout.simple_list_item_1, null) as TextView).textColors)
        val sign = a.plain(l.sign, 24f)
        sign.gravity = Gravity.CENTER
        sign.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        sign.setTextColor(text.textColors)
        row.addView(sign, LinearLayout.LayoutParams(a.dp(36), Screen.WRAP))
        val rest = LinearLayout.LayoutParams(0, Screen.WRAP, 1f)
        rest.setMargins(a.dp(16), 0, 0, 0)
        row.addView(text, rest)
        return row
    }
}
