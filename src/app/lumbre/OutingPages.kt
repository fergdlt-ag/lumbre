package app.lumbre

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.io.IOException
import java.text.NumberFormat
import java.util.TreeSet

/** The screens of an outing: planning it, the open map, the profile over the conversation and the red bar while somebody sees us. */
class OutingPages(a: MainActivity) : Pages(a) {
    private val waypoint = Waypoint(a)
    private val locator = Locator(a)
    private val bar = RedBar(a)
    private val buds = BudsButton(a)
    private var planning: Planning? = null // these two fill the screen
    private var open: OpenOuting? = null
    val arrived = Runnable { a.runOnUiThread { open?.draw() } } // more of what is around the open one

    /** Another screen takes our place. */
    override fun leave() {
        strip = null
        planning?.close()
        planning = null
        pause()
        open = null
    }

    /** Nobody looks: the satellites and the compass rest. */
    override fun pause() {
        buds.stop()
        open?.rest()
        locator.stop()
    }

    override fun resume() {
        open?.wake()
    }

    /** Something has changed: the open outing is drawn again. */
    override fun refresh() {
        bar.draw()
        open?.draw()
    }

    /** A new screen: the bar has to be laid over it again. */
    fun shown() = bar.shown()

    /** The room that the red bar needs at the top. */
    fun room() = bar.room()

    /** The place over a conversation where the mountain goes. */
    fun strip(): View {
        val v = a.column()
        v.visibility = View.GONE
        strip = v
        return v
    }

    /** Where to, and until when. Whoever is in a conversation sees where we are, until we are back. */
    fun outing() {
        val r = Radio.on ?: return
        if (r.hearth.me == 0) return
        val out = r.out() // one at a time, in whatever tribe
        if (out != null) r.go(out)
        val now = out?.hearth?.outings?.outing()
        if (now != null) {
            map(now)
            return
        }
        if (!a.allowed(Manifest.permission.ACCESS_FINE_LOCATION)) {
            a.ask(Allow.PLACE, R.string.why_outing, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            return
        }
        if (!locator.on()) {
            AlertDialog.Builder(a).setMessage(R.string.place_off).setNegativeButton(R.string.later, null)
                .setPositiveButton(android.R.string.ok) { _, _ -> a.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }.show()
            return
        }
        plan(TreeSet(a.chosen), true)
    }

    /** A map without recipients, even before joining a family. No GPS or outing. */
    fun personal(fromChat: Boolean) = plan(null, fromChat)

    /** Nobody: only a map for ourselves. An empty set means the whole family. */
    private fun plan(to: Set<Int>?, fromChat: Boolean) {
        a.leaveAll()
        viewing = true
        a.returnChat = fromChat
        val p = Planning(a, this, locator, waypoint, to)
        planning = p
        a.show(p.root, p.root)
    }

    /** Is this one still on the screen? */
    fun plans(p: Planning) = planning === p

    // ---------------------------------------------------------------- over the conversation

    private var strip: LinearLayout? = null // the mountain, while somebody is on it
    private var stripped = ""

    fun drawStrip(h: Hearth, circle: Long) {
        val strip = strip ?: return
        val i = h.outings.climbing(circle)
        if (i == null || a.prefs.getLong("unstrip", 0) == i.id) {
            strip.visibility = View.GONE
            stripped = ""
            return
        }
        val r = h.outings.walk(i)
        val plan = r.plan!! // whoever climbs has given one
        val now = "${i.id} ${r.points.size} ${r.due}"
        if (strip.childCount > 0 && stripped == now) return
        stripped = now
        strip.removeAllViews()
        strip.visibility = View.VISIBLE
        strip.background = a.round(0xD917384A.toInt(), 16)
        strip.setPadding(a.dp(10), a.dp(4), a.dp(4), a.dp(6))
        val at = plan.at(r.points.values)
        val line = LinearLayout(a)
        line.gravity = Gravity.CENTER_VERTICAL
        val text = a.small(R.string.outing)
        text.text = (Radio.on?.called(i.author) ?: "") + "  \u00b7  " + progress(plan, at)
        text.gravity = Gravity.START
        text.setSingleLine()
        text.ellipsize = TextUtils.TruncateAt.END
        val shut = a.small(R.string.outing)
        shut.text = "\u2715"
        shut.textSize = 18f
        shut.gravity = Gravity.CENTER
        shut.contentDescription = a.getString(R.string.strip_off)
        shut.setOnClickListener {
            a.prefs.edit().putLong("unstrip", i.id).apply()
            drawStrip(h, circle)
        }
        line.addView(text, a.share(Screen.WRAP, 0))
        line.addView(shut, LinearLayout.LayoutParams(a.dp(44), a.dp(32)))
        strip.addView(line)
        val hill = ProfileView(a)
        hill.show(plan, at)
        val size = LinearLayout.LayoutParams(Screen.FILL, a.dp(58))
        size.setMargins(0, 0, a.dp(6), 0)
        strip.addView(hill, size)
        strip.setOnClickListener { map(i) }
    }

    /** How far, and how much is left to climb. */
    fun progress(p: Plan, at: Int): String {
        val km = NumberFormat.getInstance()
        km.maximumFractionDigits = 1
        km.minimumFractionDigits = 1
        val all = km.format(p.far[Plan.COUNT - 1] / 1000)
        return if (at < 0) a.getString(R.string.climb_all, all, p.climb(0)) else a.getString(R.string.climb_left, km.format(p.far[at] / 1000), all, p.climb(at))
    }

    override fun save(state: Bundle) = waypoint.save(state)

    override fun restore(state: Bundle) = waypoint.restore(state)

    override fun granted(what: Int) {
        if (what == Allow.PLACE) outing()
        if (what == Allow.NEAR && a.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) planning?.locate()
    }

    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.ROUTE && file != null) planning?.open(file)
        if (what == Bring.WAYPOINT) waypoint.result(file)
    }

    // ---------------------------------------------------------------- one that is on its way

    /** How it is going, in two lines. */
    fun standing(r: Route): String {
        if (r.over) return a.getString(R.string.back_since, Radio.moment(a, r.told))
        val late = r.late(System.currentTimeMillis(), 0)
        return (if (late) "\u26a0  " + a.getString(R.string.back_late, Radio.moment(a, r.due)) else a.getString(R.string.back_at, Radio.moment(a, r.due))) + "\n" +
            (if (r.seen() == 0L) a.getString(R.string.not_seen) else a.getString(R.string.seen_at, Radio.moment(a, r.seen())))
    }

    /** Is there somebody at the other end? */
    fun guarded(h: Hearth, i: Item, r: Route): String {
        if (i.author != h.me || !r.on(System.currentTimeMillis())) return ""
        val all = i.list.filter { it != h.me }
        val can = all.filter { r.guards[it] == true }
        val cannot = all.filter { r.guards[it] == false }
        val none = all.filter { r.guards[it] == null }
        return "\n" + (if (can.isEmpty()) "\u26a0  " + a.getString(R.string.guard_nobody) else "\u2713  " + a.getString(R.string.guard_can, a.names(can))) +
            (if (cannot.isEmpty()) "" else "\n\u26a0  " + a.getString(R.string.guard_cannot, a.names(cannot))) +
            (if (none.isEmpty() || can.isEmpty() && cannot.isEmpty()) "" else "\n\u2026  " + a.getString(R.string.guard_wait, a.names(none)))
    }

    /** In the conversation. */
    fun route(bubble: LinearLayout, text: TextView, h: Hearth, i: Item) {
        val r = h.outings.walk(i)
        if (r.points.isNotEmpty() || r.goal != null || r.plan != null) {
            val map = MapView(a, true)
            map.show(r)
            bubble.addView(map, 0, LinearLayout.LayoutParams(a.dp(240), a.dp(170)))
        }
        text.text = i.text.ifEmpty { a.getString(R.string.outing) } + "\n" + standing(r) + guarded(h, i, r)
        bubble.setOnClickListener { map(i) }
    }

    /** One outing, as large as the screen. */
    fun map(i: Item) {
        val r = Radio.on ?: return
        val to = TreeSet(a.chosen)
        a.leaveAll()
        a.chosen.addAll(to)
        viewing = true
        a.returnChat = true
        val o = OpenOuting(a, this, buds, r, i)
        open = o
        o.draw()
        a.show(o.root, o.root)
    }

    companion object {
        /** Null if it could not be read. */
        fun <T> quietly(name: String, read: () -> T): T? {
            val e = try {
                return read()
            } catch (e: IOException) {
                e
            } catch (e: RuntimeException) {
                e
            }
            Log.w("lumbre", name, e)
            return null
        }
    }
}
