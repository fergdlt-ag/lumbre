package app.lumbre

import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.view.View
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** The things at home, and the plugins that bring them. */
class PluginPages(a: MainActivity) : Pages(a) {
    private var things: LinearLayout? = null
    private var drawn = ""
    private var waiting: Plugin? = null // for Android to allow it

    override fun leave() {
        things = null
        drawn = ""
    }

    override fun back(): Boolean {
        if (things == null) return false
        a.begin()
        return true
    }

    fun page() {
        if (Radio.on == null) return
        a.leaveAll()
        val page = a.page()
        page.addView(a.backArrow())
        page.addView(a.words(R.string.plugins, 30, true))
        page.addView(a.words(R.string.plugins_help, 16, false), a.wide(12))
        val list = LinearLayout(a)
        list.orientation = LinearLayout.VERTICAL
        things = list
        page.addView(list, a.wide(20))
        for (p in Plugin.ALL) {
            page.addView(a.words(p.name, 22, true), a.wide(28))
            page.addView(a.words(p.about, 16, false), a.wide(6))
            page.addView(a.button(R.string.plugin_add, false) { add(p) }, a.wide(12))
        }
        refresh()
    }

    private fun old(r: Radio, t: Thing) = r.now() - t.time > 3 * Plugin.HOUR

    override fun refresh() {
        val r = Radio.on ?: return
        val list = things ?: return
        val all = r.hearth.things.list()
        val now = all.joinToString("") { "${it.id}${it.name}${it.time}${old(r, it)}" }
        if (drawn == now) return
        drawn = now
        list.removeAllViews()
        for (t in all) list.addView(card(r, t), a.wide(10))
    }

    private fun card(r: Radio, t: Thing): View {
        val box = LinearLayout(a)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(a.dp(18), a.dp(14), a.dp(18), a.dp(14))
        box.background = a.round(if (t.alarm()) 0xFFB3261E.toInt() else 0xFF2F5A6E.toInt(), 20)
        fun line(size: Int, title: Boolean, says: String) {
            val v = a.words(R.string.plugins, size, title)
            v.text = says
            box.addView(v)
        }
        line(20, true, t.name)
        for ((what, v) in t.says) line(17, false, say(what, v))
        if (t.alarm()) box.addView(a.words(R.string.radon_help, 16, false))
        val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t.time))
        line(14, false, if (t.says.isEmpty()) a.getString(R.string.thing_waits)
            else a.getString(if (old(r, t)) R.string.thing_old else R.string.thing_from, if (t.host == r.hearth.me) a.getString(R.string.me) else r.called(t.host), time))
        if (t.host == r.hearth.me) box.setOnClickListener { mine(t) }
        return box
    }

    private fun say(what: Int, v: Int): String {
        val names = intArrayOf(R.string.says_temperature, R.string.says_humidity, R.string.says_radon, R.string.says_radon_long, R.string.says_co2, R.string.says_voc, R.string.says_pressure)
        return a.getString(names[what - 1], if (what == Thing.TEMPERATURE) String.format(Locale.getDefault(), "%.1f", v / 100.0) else "${Math.round(v / 100.0)}")
    }

    private fun mine(t: Thing) {
        val menu = Menu(a)
        menu.add("✏\uFE0F", R.string.thing_name) { name(t.name) { Radio.on?.hearth?.things?.say(t.id, it, null) } }
        menu.add("🔄", R.string.thing_now) { Radio.on?.let { Plugin.now(it) } }
        menu.add("🗑\uFE0F", R.string.throw_away) {
            Radio.on?.let { r ->
                for (p in Plugin.ALL) for (serial in p.mine(r.here)) if (p.id(r.here, serial) == t.id) p.mine(r.here, serial, false)
                r.hearth.things.remove(t.id)
            }
        }
        menu.show(t.name)
    }

    private fun name(was: String, then: (String) -> Unit) {
        val f = a.field(a.getString(R.string.thing_name), was)
        f.setSingleLine()
        AlertDialog.Builder(a).setTitle(R.string.thing_name).setView(f).setNegativeButton(android.R.string.cancel, null).setPositiveButton(android.R.string.ok) { _, _ ->
            val name = f.text.toString().trim { it <= ' ' }
            if (name.isNotEmpty()) then(name)
        }.show()
    }

    override fun granted(what: Int) {
        if (what != Allow.SENSOR) return
        val p = waiting
        if (p != null && may(p)) add(p)
        else a.toast(R.string.why_sensor)
        waiting = null
    }

    private fun may(p: Plugin) = p.needs().all { a.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun add(p: Plugin) {
        val r = Radio.on ?: return
        if (!may(p)) {
            waiting = p
            a.ask(Allow.SENSOR, R.string.why_sensor, *p.needs())
            return
        }
        val blue = a.getSystemService(BluetoothManager::class.java).adapter ?: return
        if (!blue.isEnabled) {
            a.startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), Bring.BLUE)
            return
        }
        val camp = r.here
        val looking = AlertDialog.Builder(a).setMessage(R.string.plugin_looking).setNegativeButton(android.R.string.cancel, null).show()
        p.find(a.applicationContext) { found ->
            if (!a.isFinishing && !a.isDestroyed && looking.isShowing) {
                looking.dismiss()
                choose(p, camp, found.filter { it.serial !in p.mine(camp) })
            }
        }
    }

    private fun choose(p: Plugin, camp: Camp, all: List<Plugin.Found>) {
        if (all.isEmpty()) {
            a.tell(R.string.plugin_none)
            return
        }
        val names = all.map { "${it.serial}" + (if (it.busy) "\n" + a.getString(R.string.plugin_busy) else "") }.toTypedArray()
        AlertDialog.Builder(a).setTitle(R.string.plugin_which).setItems(names) { _, i ->
            val one = all[i]
            if (one.busy) a.tell(R.string.plugin_busy_help)
            else name("") {
                p.mine(camp, one.serial, true)
                camp.hearth.things.say(p.id(camp, one.serial), it, null)
                Radio.on?.let { r -> Plugin.now(r) }
            }
        }.show()
    }
}
