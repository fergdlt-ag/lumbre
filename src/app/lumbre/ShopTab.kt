package app.lumbre

import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout

/** What we need, as one walks through the shop. */
class ShopTab(private val a: MainActivity, private val plans: PlanPages, private val paper: Paper, private val forms: Forms) {
    private val usual by lazy { Shop.usual(a.resources.getStringArray(R.array.products)) } // products that everybody buys, and where they are

    /** What we need, as one walks through the shop. Below, what is in the basket already. */
    fun show(body: LinearLayout) {
        var none = true
        for (p in plans.open(plans.places(true))) {
            val all = Shop.products(p.all(), usual).filter { it.needed || it.last() == Paper.today() }
            if (all.isEmpty()) continue
            show(p, all, plans.frame(body, p))
            none = false
        }
        if (none) body.addView(a.words(R.string.no_shopping, 17, false), a.wide(24))
    }

    private fun show(at: Place, products: List<Shop.Product>, inside: LinearLayout) {
        val sections = a.resources.getStringArray(R.array.sections)
        val (needed, had) = products.partition { it.needed }
        var section = 0
        for (p in needed) {
            if (p.section != section) inside.addView(paper.text(sections[p.section - 1], 14, Paper.GOLD), a.wide(10))
            section = p.section
            inside.addView(product(at, p))
        }
        if (needed.isEmpty()) inside.addView(a.words(R.string.all_bought, 17, false), a.wide(12))
        if (had.isEmpty()) return
        inside.addView(paper.text(a.getString(R.string.in_basket), 14, Paper.GOLD), a.wide(16))
        for (p in had) inside.addView(product(at, p))
        inside.addView(a.button(R.string.shop_cost, false) { at.tasks().add(at.people)?.let { forms.edit(at, it, a.getString(R.string.shopping), true, false) } }, a.wide(12))
    }

    private fun product(at: Place, p: Shop.Product): View {
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(paper.box(p.name, !p.needed) {
            at.tasks().bought(p, it, Paper.today())
            plans.chips()
        })
        row.addView(paper.line(p.name + (if (p.needed && p.amount.isNotEmpty()) "  \u00b7  " + p.amount else ""), "", !p.needed) { forms.change(at, p) }, Paper.rest())
        return row
    }

    /** Over the line where one writes: what we probably mean, or probably need. */
    fun chips(to: LinearLayout, line: EditText, at: Place) {
        val typed = line.text.toString()
        val all = Shop.products(at.all(), usual)
        if (typed.trim { it <= ' ' }.isEmpty()) {
            for (p in Shop.guess(all, Paper.today(), 12)) {
                val due = p.due(Paper.today())
                paper.chip(to, (if (due) "\u23f0 " else "") + p.name, if (due) a.getString(R.string.due, p.name, p.every()) else p.name) {
                    at.tasks().need(at.people, p.name)
                    plans.chips()
                }
            }
            return
        }
        for (name in Shop.complete(all, usual, typed, 8)) paper.chip(to, name, name) {
            val comma = typed.lastIndexOf(',') // what stands before is already said
            val much = Shop.read(typed.substring(comma + 1))[0][1]
            line.setText("")
            if (comma > 0) at.tasks().need(at.people, typed.substring(0, comma))
            at.tasks().need(at.people, (if (much.isEmpty()) "" else "$much ") + name)
            plans.chips()
        }
    }
}
