package app.lumbre

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.text.NumberFormat
import java.util.Locale

/** One outing, as large as the screen: how it is going, the map, and on our own one what is around us and the buttons to end it. */
class OpenOuting(private val a: MainActivity, private val pages: OutingPages, private val headset: BudsButton, private val r: Radio, private val i: Item) {
    private var guide: Guide? = null // only on our own outing: it says where we are and which way we look
    private var large: Boolean? = null // on our own way the map is what counts. Null: not decided yet
    val root = a.column()
    private val title = a.words(R.string.outing, 24, true)
    private val how = a.words(R.string.not_seen, 17, false)
    private val left = a.words(R.string.outing, 15, false)
    private val hill = ProfileView(a)
    private val again = a.button(R.string.strip_on, false) {
        a.prefs.edit().remove("unstrip").apply()
        it.visibility = View.GONE
    }
    private val view = MapView(a, false)
    private val me = small(R.string.follow, true) {
        view.follow = true
        stand()
    }
    private val details = small(R.string.details, false) {
        large = large != true
        draw()
    }
    private val buds = small(R.string.buds, false) { headset.tapped(r, i) }
    private val closest = LinearLayout(a)
    private val abroad = a.button(R.string.on_map, false) { elsewhere() }
    private val mineOnly = LinearLayout(a)

    init {
        root.setBackgroundColor(Screen.DEEP)
        root.setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(12))
        root.addView(a.backArrow())
        title.text = r.called(i.author) + (if (i.text.isEmpty()) "" else ": " + i.text)
        root.addView(title)
        root.addView(how, a.wide(4))
        root.addView(left, a.wide(4))
        root.addView(hill, LinearLayout.LayoutParams(Screen.FILL, a.dp(80)))
        view.contentDescription = a.getString(R.string.outing)
        view.let = Runnable { Screen.see(me, guide?.here != null) }
        Screen.see(me, false)
        details.background = a.round(DARK, 22)
        buds.minHeight = a.dp(48)
        val frame = FrameLayout(a)
        frame.addView(view, FrameLayout.LayoutParams(Screen.FILL, Screen.FILL))
        frame.addView(me, corner(a.dp(44), Gravity.TOP or Gravity.END))
        frame.addView(details, corner(a.dp(44), Gravity.TOP or Gravity.START))
        frame.addView(buds, corner(Screen.WRAP, Gravity.BOTTOM or Gravity.END))
        val rest = LinearLayout.LayoutParams(Screen.FILL, 0, 1f)
        rest.setMargins(0, a.dp(12), 0, a.dp(8))
        root.addView(frame, rest)
        Screen.see(closest, false)
        root.addView(closest, a.wide(0))
        root.addView(abroad, a.wide(8))
        root.addView(again, a.wide(8))
        mineOnly.addView(a.button(R.string.hour_more, false) { r.back(i, false) }, a.share(Screen.WRAP, 0))
        mineOnly.addView(a.button(R.string.im_back, true) { r.back(i, true) }, a.share(Screen.WRAP, 8))
        root.addView(mineOnly, a.wide(8))
    }

    private fun small(text: Int, main: Boolean, tap: View.OnClickListener): Button {
        val b = a.button(text, main, tap)
        b.textSize = 14f
        return b
    }

    private fun corner(height: Int, where: Int): FrameLayout.LayoutParams {
        val p = FrameLayout.LayoutParams(Screen.WRAP, height, where)
        p.setMargins(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
        return p
    }

    /** In another app, with the last place that we know. */
    private fun elsewhere() {
        val w = r.hearth.outings.walk(i)
        val p = w.points.lastEntry()?.value ?: w.goal ?: return
        val at = String.format(Locale.ROOT, "%.6f,%.6f", p[0] / 1e6, p[1] / 1e6)
        try {
            a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$at?q=$at")))
        } catch (e: ActivityNotFoundException) {
            a.tell(R.string.no_map)
        }
    }

    /** We have moved, or we look another way. */
    private fun stand() {
        val g = guide ?: return
        view.stand(g.here, g.look)
        Screen.see(me, !view.follow && g.here != null)
        ahead(closest, view.spots, g)
    }

    /** Nobody looks: the compass rests. */
    fun rest() {
        guide?.stop()
    }

    fun wake() {
        guide?.start()
    }

    fun draw() {
        val w = r.hearth.outings.walk(i)
        val mine = i.author == r.hearth.me && w.on(System.currentTimeMillis())
        how.text = pages.standing(w) + pages.guarded(r.hearth, i, w)
        view.show(w)
        val large = (large ?: mine) && (mine || guide == null) // back: now it is about the whole way
        this.large = large
        details.setText(if (large) R.string.details else R.string.large_map)
        Screen.see(title, !large)
        Screen.see(abroad, !large)
        Screen.see(how, !large || '\u26a0' in how.text) // a warning is never hidden
        if (mine && guide == null) {
            view.follow = true
            guide = Guide(a) { stand() }.also { it.start() }
        } else if (!mine && guide != null) {
            headset.stop()
            rest()
            guide = null
            view.stand(null, Float.NaN)
            Screen.see(me, false)
            Screen.see(closest, false)
        }
        view.mates = mates(r.hearth, i.author)
        val places = listOfNotNull(w.end, w.goal, guide?.here) + w.points.values + (w.plan?.points ?: emptyArray())
        view.spots = Spots.of(a).around(places, 1500.0, pages.arrived)
        stand()
        val plan = w.plan?.takeIf { !large && it.steep() }
        Screen.see(left, plan != null)
        Screen.see(hill, plan != null)
        Screen.see(again, plan != null && a.prefs.getLong("unstrip", 0) == i.id)
        if (plan != null) {
            val at = plan.at(w.points.values)
            left.text = pages.progress(plan, at)
            hill.show(plan, at)
        }
        Screen.see(mineOnly, mine)
        val h = r.headset?.takeIf { it.trip === i }
        Screen.see(buds, Build.VERSION.SDK_INT >= 31 && mine && r.now() < w.due && i.list.size > 1 && (h != null || !large))
        buds.setText(if (h == null) R.string.buds else if (h.live()) R.string.buds_cut else R.string.buds_off)
        buds.background = a.round(if (h != null) 0xFF9A2C22.toInt() else DARK, 24)
    }

    /** Everybody else who is out there, on the same map. */
    private fun mates(h: Hearth, except: Int): List<MapView.Mate> = h.outings.mates(except).map { o ->
        val m = MapView.Mate()
        m.animal = o.animal
        m.at = o.at
        m.awake = System.currentTimeMillis() - o.seen < 30 * 60_000
        m.name = (Radio.on?.called(o.person) ?: "") + (if (m.awake) "" else " \u00b7 " + Radio.moment(a, o.seen))
        m
    }

    /** The nearest water, hut and peak: how far, and which way from where we look. */
    private fun ahead(row: LinearLayout, all: List<Spot>, g: Guide) {
        val kinds = a.resources.getStringArray(R.array.spots)
        val winds = a.resources.getStringArray(R.array.winds)
        val km = NumberFormat.getInstance()
        km.maximumFractionDigits = 1
        var shown = 0
        val here = g.here
        if (here != null) for (kind in intArrayOf(Spot.WATER, Spot.HUT, Spot.PEAK)) {
            val best = all.filter { it.kind == kind }.minByOrNull { Spot.metres(here, it.at()) } ?: continue
            val far = Spot.metres(here, best.at())
            if (far > 10_000) continue
            val t = row.getChildAt(shown) as TextView? ?: a.words(R.string.outing, 14, false).also {
                it.gravity = Gravity.CENTER
                it.maxLines = 2
                it.ellipsize = TextUtils.TruncateAt.END
                row.addView(it, a.share(Screen.WRAP, 0))
            }
            shown++
            val way = Spot.way(here, best.at())
            val distance = if (far < 1000) "${Math.round(far / 10) * 10} m" else km.format(far / 1000) + " km"
            val look = if (g.look.isNaN()) 0f else g.look
            val arrow = "\u2191\u2197\u2192\u2198\u2193\u2199\u2190\u2196"[wind(way - look + 360)]
            val says = (if (kind == Spot.WATER) "\ud83d\udca7 " else if (kind == Spot.HUT) "\ud83c\udfe0 " else "\u26f0 ") + distance + " " + arrow + "\n" + best.name
            if (says.contentEquals(t.text)) continue
            t.text = says
            t.contentDescription = a.getString(R.string.near_far, kinds[kind], best.name, distance, winds[wind(way)])
        }
        while (row.childCount > shown) row.removeViewAt(shown)
        Screen.see(row, shown > 0)
    }

    /** Which of the eight winds, from the north to the right. */
    private fun wind(degrees: Double) = Math.round(degrees % 360 / 45).toInt() % 8

    companion object {
        private val DARK = 0xE6305468.toInt()
    }
}
