package app.lumbre

import android.app.AlertDialog
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

/** Who has paid what, and who owes whom. */
class MoneyTab(private val a: MainActivity, private val plans: PlanPages, private val paper: Paper, private val forms: Forms) {
    /** Each place settles its own: whom we owe here has nothing to do with there. */
    fun show(body: LinearLayout) {
        val all = plans.open(plans.places(true)).filter { it.tasks().accounts(it.circle).isNotEmpty() }.ifEmpty { listOfNotNull(plans.target()) }
        for (p in all) show(p, plans.frame(body, p))
        if (all.isEmpty()) body.addView(a.words(R.string.no_costs, 17, false), a.wide(32))
    }

    private fun show(at: Place, inside: LinearLayout) {
        val tasks = at.tasks()
        val accounts = tasks.accounts(at.circle)
        for (one in accounts) {
            if (accounts.size > 1) inside.addView(paper.text(a.getString(R.string.between, at.names(one.list.asIterable(), a)), 14, Paper.SOFT), a.wide(16))
            if (one.payments.isEmpty()) inside.addView(paper.text("\u2713  " + a.getString(R.string.even), 18, Paper.GOLD), a.wide(12))
            else inside.addView(paper.text(a.getString(R.string.to_settle), 16, Paper.GOLD), a.wide(12))
            for (p in one.payments) inside.addView(debt(at, one, p))
            inside.addView(paper.text(a.getString(R.string.spent), 16, Paper.GOLD), a.wide(16))
            for (t in one.costs) {
                t.paid()?.let { p ->
                    inside.addView(paper.line("\u2713 " + at.name(p.from, a) + " \u2192 " + at.name(p.to, a) + "  " + Costs.show(p.cents), a.getString(R.string.is_paid), false) { forms.drop(at, t, R.string.paid_undo) })
                }
                t.cost()?.let { c ->
                    val who = if (c.who.size == t.list.size) a.getString(R.string.everybody) else at.names(c.who, a)
                    inside.addView(paper.line(t.text() + "  " + Costs.show(c.cents), a.getString(R.string.paid_for, at.name(c.payer, a), who), false) { forms.edit(at, t, t.text(), true, false) })
                }
            }
        }
        if (accounts.isEmpty()) inside.addView(a.words(R.string.no_costs, 17, false), a.wide(32))
        val now = tasks.add(at.people) ?: return
        if (now.list.size < 3) return // between two there is nothing to put together
        val purses = Tasks.purses(at.all(), now.list)
        inside.addView(paper.text(a.getString(R.string.purses), 16, Paper.GOLD), a.wide(20))
        for ((t, p) in purses) {
            inside.addView(paper.line(at.names(p.who, a), a.getString(if (p.one) R.string.purse_one else R.string.purse_each, at.name(p.keeper, a)), false) { forms.drop(at, t, R.string.purse_undo) })
        }
        inside.addView(a.button(R.string.purse_new, false) { forms.purse(at, now, purses.values) }, a.wide(8))
    }

    /** Who still owes whom, and a button for when it is paid. */
    private fun debt(at: Place, one: Tasks.Account, p: Costs.Payment): View {
        val payer = at.name(p.from, a)
        val paid = at.name(p.to, a)
        val row = LinearLayout(a)
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(paper.line("$payer \u2192 $paid", Costs.show(p.cents), false, null), Paper.rest())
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
}
