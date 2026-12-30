package app.lumbre

import android.Manifest
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateFormat
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.io.BufferedInputStream
import java.io.IOException
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale
import java.util.TreeSet

/** The screens of an outing: planning it, the open map, the profile over the conversation and the red bar while somebody sees us. */
class OutingPages(a: MainActivity) : Pages(a) {
    private val waypoint = Waypoint(a)
    private var probe: AlertDialog? = null
    private var open: Open? = null // the outing that fills the screen
    private val arrived = Runnable { a.runOnUiThread { open?.draw() } } // more of what is around it

    /** Another screen takes our place. */
    override fun leave() {
        strip = null
        planned = null
        locate = null
        searchId++
        pause()
        open = null
    }

    /** Nobody looks: the satellites and the compass rest. */
    override fun pause() {
        probe?.dismiss()
        open?.guide?.stop()
        stopFix()
    }

    override fun resume() {
        open?.guide?.start()
    }

    /** Something has changed: the open outing is drawn again. */
    override fun refresh() {
        drawSharing()
        open?.draw()
    }

    /** The place over a conversation where the mountain goes. */
    fun strip(): View {
        val v = column()
        v.visibility = View.GONE
        strip = v
        return v
    }

    /** A new screen: the bar has to be laid over it again. */
    fun shown() {
        sharing = null
        drawSharing()
    }

    /** The room that the red bar needs at the top. */
    fun room() = if (sharing?.visibility == View.VISIBLE) a.dp(BAR) else 0

    private fun column(): LinearLayout {
        val v = LinearLayout(a)
        v.orientation = LinearLayout.VERTICAL
        return v
    }

    /** A share of the row, as wide as the others. */
    private fun share(height: Int, left: Int): LinearLayout.LayoutParams {
        val p = LinearLayout.LayoutParams(0, height, 1f)
        p.setMargins(a.dp(left), 0, 0, 0)
        return p
    }

    private fun see(v: View, yes: Boolean) {
        v.visibility = if (yes) View.VISIBLE else View.GONE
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
        if (!satellites().isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            AlertDialog.Builder(a).setMessage(R.string.place_off).setNegativeButton(R.string.later, null)
                .setPositiveButton(android.R.string.ok) { _, _ -> a.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }.show()
            return
        }
        plan(TreeSet(a.chosen), true)
    }

    /** A map without recipients, even before joining a family. No GPS or outing. */
    fun personal(fromChat: Boolean) = plan(null, fromChat)

    private var goal: IntArray? = null // of the outing that we are planning
    private var end: IntArray? = null
    private var ending = false         // the next tap on the map says where we end
    private var plan: Plan? = null     // from a GPX file
    private var planned: ((Plan) -> Unit)? = null // the screen that waits for it

    /** A GPX file: from Wikiloc, from a watch, from a friend. */
    private fun open(file: Uri) = Thread({
        val read = quietly("gpx") { a.contentResolver.openInputStream(file)?.use { Plan.read(BufferedInputStream(it)) } }
        a.runOnUiThread { if (read == null) a.tell(R.string.gpx_bad) else planned?.invoke(read) }
    }, "gpx").start()

    /** Null if it could not be read. */
    private fun <T> quietly(name: String, read: () -> T): T? {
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
        line.addView(text, share(Screen.WRAP, 0))
        line.addView(shut, LinearLayout.LayoutParams(a.dp(44), a.dp(32)))
        strip.addView(line)
        val hill = ProfileView(a)
        hill.show(plan, at)
        val size = LinearLayout.LayoutParams(Screen.FILL, a.dp(58))
        size.setMargins(0, 0, a.dp(6), 0)
        strip.addView(hill, size)
        strip.setOnClickListener { map(i) }
    }

    private fun progress(p: Plan, at: Int): String {
        val km = NumberFormat.getInstance()
        km.maximumFractionDigits = 1
        km.minimumFractionDigits = 1
        val all = km.format(p.far[Plan.COUNT - 1] / 1000)
        return if (at < 0) a.getString(R.string.climb_all, all, p.climb(0)) else a.getString(R.string.climb_left, km.format(p.far[at] / 1000), all, p.climb(at))
    }

    // ---------------------------------------------------------------- where this phone is

    private var searchId = 0
    private var locate: (() -> Unit)? = null
    private var fixing: LocationListener? = null
    private val timer = Handler(Looper.getMainLooper())
    private val timeout = Runnable {
        stopFix()
        a.toast(R.string.search_move)
    }

    private fun satellites() = a.getSystemService(LocationManager::class.java)

    private fun stopFix() {
        timer.removeCallbacks(timeout)
        fixing?.let { satellites().removeUpdates(it) }
        fixing = null
    }

    override fun save(state: Bundle) = waypoint.save(state)

    override fun restore(state: Bundle) = waypoint.restore(state)

    override fun granted(what: Int) {
        if (what == Allow.PLACE) outing()
        if (what == Allow.NEAR && a.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) locate?.invoke()
    }

    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.ROUTE && file != null) open(file)
        if (what == Bring.WAYPOINT) waypoint.result(file)
    }

    /** One fix, only on request, and only while this map is visible. */
    private fun fix(center: (IntArray) -> Unit) {
        stopFix()
        if (!a.allowed(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            a.ask(Allow.NEAR, R.string.search_why, Manifest.permission.ACCESS_COARSE_LOCATION)
            return
        }
        val last = near()
        if (last != null) {
            center(last)
            return
        }
        val lm = satellites()
        val ear = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                if (this !== fixing) return
                stopFix()
                center(at(l))
            }

            override fun onProviderDisabled(provider: String) {}

            override fun onProviderEnabled(provider: String) {}

            @Deprecated("Older phones still call it, and without it they stop")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {
            }
        }
        fixing = ear
        var started = false
        for (provider in lm.getProviders(true)) {
            if (provider == LocationManager.PASSIVE_PROVIDER) continue
            try {
                lm.requestLocationUpdates(provider, 0L, 0f, ear)
                started = true
            } catch (e: SecurityException) { // then another one
            } catch (e: IllegalArgumentException) {
            }
        }
        if (started) {
            timer.postDelayed(timeout, 15000)
            a.toast(R.string.search_wait)
        } else timeout.run()
    }

    private fun at(l: Location) = intArrayOf(Spot.millionths(l.latitude), Spot.millionths(l.longitude))

    /** Where a phone last knew that it was, without asking the satellites. */
    private fun near(): IntArray? {
        val lm = satellites()
        var best: Location? = null
        val ways = try {
            lm.getProviders(true)
        } catch (e: SecurityException) {
            return null
        }
        for (way in ways) {
            val l: Location = try {
                lm.getLastKnownLocation(way)
            } catch (e: SecurityException) {
                null
            } ?: continue
            if (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos < 600_000_000_000L && l.elapsedRealtimeNanos > (best?.elapsedRealtimeNanos ?: Long.MIN_VALUE)) best = l
        }
        return best?.let { at(it) }
    }

    // ---------------------------------------------------------------- planning one

    /** Nobody: only a map for ourselves. An empty set means the whole family. */
    private fun plan(to: Set<Int>?, fromChat: Boolean) {
        a.leaveAll()
        viewing = true
        a.returnChat = fromChat
        goal = null
        end = null
        plan = null
        ending = false
        val root = column()
        root.setBackgroundColor(Screen.DEEP)
        root.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
        val top = LinearLayout(a)
        top.addView(a.backArrow())
        val place = a.field(a.getString(R.string.where_to), "")
        top.addView(place, share(Screen.WRAP, 8))
        root.addView(top)
        val found = column()
        root.addView(found)

        val map = MapView(a, false)
        map.contentDescription = a.getString(R.string.pick_place)
        val there = a.button(R.string.pin_goal, false, null)
        val here = a.button(R.string.pin_end, false, null)
        val garmin = a.button(R.string.garmin, to == null) { waypoint.choose(goal, end) }
        garmin.textSize = 15f
        garmin.minHeight = a.dp(48)
        garmin.visibility = View.GONE
        val mark = {
            see(garmin, goal != null || end != null)
            map.goal = goal
            map.end = end
            map.invalidate()
            there.alpha = if (ending) .55f else 1f
            here.alpha = if (ending) 1f else .55f
        }
        there.setOnClickListener {
            ending = false
            mark()
        }
        here.setOnClickListener {
            ending = true
            mark()
        }
        map.tap = MapView.Tap { lat, lon ->
            if (ending) end = intArrayOf(lat, lon)
            else goal = intArrayOf(lat, lon)
            mark()
        }
        val file = a.button(R.string.gpx, false) { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), Bring.ROUTE) }
        val which = LinearLayout(a)
        which.isBaselineAligned = false // all three as high as the highest
        for (b in arrayOf(there, here, file)) {
            b.textSize = 15f
            which.addView(b, share(Screen.FILL, if (b === there) 0 else 8))
        }
        root.addView(which, a.wide(8))
        val hint = a.words(R.string.pick_place, 14, false)
        val tips = LinearLayout(a)
        tips.gravity = Gravity.CENTER_VERTICAL
        tips.addView(hint, share(Screen.WRAP, 0))
        if (to != null) tips.addView(garmin)
        root.addView(tips, a.wide(4))
        val hill = ProfileView(a)
        hill.visibility = View.GONE
        root.addView(hill, LinearLayout.LayoutParams(Screen.FILL, a.dp(64)))
        val all = LinearLayout.LayoutParams(Screen.FILL, 0, 1f)
        all.setMargins(0, a.dp(6), 0, 0)
        root.addView(map, all)

        var taken = false // the words are chosen, not written: nothing to look for
        val named = { name: String ->
            taken = true
            place.setText(name)
            taken = false
        }
        planned = { p ->
            plan = p
            goal = p.points[if (p.steep()) p.top() else Plan.COUNT - 1]
            end = p.points[Plan.COUNT - 1]
            map.whole(p)
            mark()
            see(hill, p.steep())
            hill.show(p, -1)
            found.removeAllViews()
            hint.text = if (p.steep()) progress(p, -1) else a.getString(R.string.gpx_flat)
            if (place.text.toString().trim { it <= ' ' }.isEmpty() && p.name.isNotEmpty()) named(p.name)
        }
        if (to != null) near()?.let { map.go(it[0] / 1e6, it[1] / 1e6, 12.0) }
        val nearby = a.button(R.string.search_near, false) { locate?.invoke() }
        nearby.textSize = 14f
        nearby.minHeight = a.dp(48)
        top.addView(nearby)
        locate = {
            fix { at ->
                map.go(at[0] / 1e6, at[1] / 1e6, 12.0)
                val words = place.text.toString()
                if (words.trim { it <= ' ' }.length >= 3) { // looked for again, now from here
                    place.setText(words)
                    place.setSelection(words.length)
                }
            }
        }
        var look: Runnable? = null
        place.addTextChangedListener(Screen.watch { words ->
            val request = ++searchId
            look?.let { place.removeCallbacks(it) }
            found.removeAllViews()
            if (!taken && words.trim { it <= ' ' }.length >= 3) {
                val next = Runnable {
                    if (request == searchId) search(request, words, place, map.searchCenter(), found) { p ->
                        named(p.name)
                        place.clearFocus()
                        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(place.windowToken, 0)
                        goal = intArrayOf(p.lat, p.lon)
                        map.go(p.lat / 1e6, p.lon / 1e6, 14.0)
                        mark()
                    }
                }
                look = next
                place.postDelayed(next, 500)
            }
        })

        mark()
        if (to == null) {
            root.addView(a.words(R.string.personal_hint, 14, false), a.wide(6))
            root.addView(garmin, a.wide(6))
        } else root.addView(setOff(to, place), a.wide(8))
        a.show(root, root)
    }

    /** The places with this name, under the field where it is written. */
    private fun search(request: Int, words: String, place: EditText, center: IntArray?, found: LinearLayout, chosen: (Tiles.Place) -> Unit) = Thread({
        val came = quietly("places") { Tiles.find(words.trim { it <= ' ' }, center) } // without coverage there is still the map
        a.runOnUiThread {
            if (request == searchId && place.text.toString() == words) {
                found.removeAllViews()
                if (came.isNullOrEmpty()) found.addView(a.words(if (came == null) R.string.names_off else R.string.names_none, 14, false))
                else for (p in came) {
                    val row = a.words(R.string.where_to, 16, false)
                    row.gravity = Gravity.LEFT
                    row.setSingleLine()
                    row.ellipsize = TextUtils.TruncateAt.END
                    row.setPadding(a.dp(16), a.dp(10), a.dp(16), a.dp(10))
                    val distance = if (p.distance < 0) "" else if (p.distance < 1000) "${Math.round(p.distance)} m · " else String.format(Locale.getDefault(), "%.1f km · ", p.distance / 1000)
                    row.text = "📍  " + distance + p.name + (if (p.where.isEmpty()) "" else "  ·  " + p.where)
                    row.setOnClickListener { chosen(p) }
                    found.addView(row)
                }
            }
        }
    }, "places").start()

    /** Until when, and off we go. */
    private fun setOff(to: Set<Int>, place: EditText): View {
        val back = Calendar.getInstance()
        back.add(Calendar.HOUR_OF_DAY, 4)
        back.set(Calendar.MINUTE, 0)
        val hour = a.button(R.string.back_at, false, null)
        val say = { hour.text = a.getString(R.string.back_at, Radio.moment(a, back.timeInMillis)) }
        say()
        hour.setOnClickListener {
            TimePickerDialog(a, { _, h, m ->
                val today = Calendar.getInstance()
                back.set(today.get(Calendar.YEAR), today.get(Calendar.MONTH), today.get(Calendar.DAY_OF_MONTH), h, m)
                if (back.before(today)) back.add(Calendar.DAY_OF_MONTH, 1)
                say()
            }, back.get(Calendar.HOUR_OF_DAY), back.get(Calendar.MINUTE), DateFormat.is24HourFormat(a)).show()
        }
        val foot = LinearLayout(a)
        foot.addView(hour, share(Screen.WRAP, 0))
        foot.addView(a.button(R.string.set_off, true) {
            AlertDialog.Builder(a).setTitle(a.recipients()).setMessage(R.string.outing_help)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.set_off) { _, _ -> go(to, place.text.toString(), back.timeInMillis) }.show()
        }, share(Screen.WRAP, 8))
        return foot
    }

    private fun go(to: Set<Int>, place: String, due: Long) {
        Radio.on?.hearth?.outings?.go(place, due, to, goal, end, plan) ?: return
        Radio.walk(a)
        val places = listOfNotNull(near(), goal, end) + (plan?.points ?: emptyArray())
        Tiles.of(a).keep(Globe.around(places, 1500.0, 300))
        Spots.of(a).around(places, 1500.0, null)
        a.messages(to)
        a.sent()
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
        val o = Open(r, i)
        open = o
        o.draw()
        a.show(o.root, o.root)
    }

    private inner class Open(private val r: Radio, private val i: Item) {
        var guide: Guide? = null // only on our own outing: it says where we are and which way we look
        private var large: Boolean? = null // on our own way the map is what counts. Null: not decided yet
        val root = column()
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
        private val buds = small(R.string.buds, false) { headset(r, i) }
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
            view.let = Runnable { see(me, guide?.here != null) }
            see(me, false)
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
            see(closest, false)
            root.addView(closest, a.wide(0))
            root.addView(abroad, a.wide(8))
            root.addView(again, a.wide(8))
            mineOnly.addView(a.button(R.string.hour_more, false) { r.back(i, false) }, share(Screen.WRAP, 0))
            mineOnly.addView(a.button(R.string.im_back, true) { r.back(i, true) }, share(Screen.WRAP, 8))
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
            see(me, !view.follow && g.here != null)
            ahead(closest, view.spots, g)
        }

        fun draw() {
            val w = r.hearth.outings.walk(i)
            val mine = i.author == r.hearth.me && w.on(System.currentTimeMillis())
            how.text = standing(w) + guarded(r.hearth, i, w)
            view.show(w)
            val large = (large ?: mine) && (mine || guide == null) // back: now it is about the whole way
            this.large = large
            details.setText(if (large) R.string.details else R.string.large_map)
            see(title, !large)
            see(abroad, !large)
            see(how, !large || '\u26a0' in how.text) // a warning is never hidden
            if (mine && guide == null) {
                view.follow = true
                guide = Guide(a) { stand() }.also { it.start() }
            } else if (!mine && guide != null) {
                pause()
                guide = null
                view.stand(null, Float.NaN)
                see(me, false)
                see(closest, false)
            }
            view.mates = mates(r.hearth, i.author)
            val places = listOfNotNull(w.end, w.goal, guide?.here) + w.points.values + (w.plan?.points ?: emptyArray())
            view.spots = Spots.of(a).around(places, 1500.0, arrived)
            stand()
            val plan = w.plan?.takeIf { !large && it.steep() }
            see(left, plan != null)
            see(hill, plan != null)
            see(again, plan != null && a.prefs.getLong("unstrip", 0) == i.id)
            if (plan != null) {
                val at = plan.at(w.points.values)
                left.text = progress(plan, at)
                hill.show(plan, at)
            }
            see(mineOnly, mine)
            val h = r.headset?.takeIf { it.trip === i }
            see(buds, Build.VERSION.SDK_INT >= 31 && mine && r.now() < w.due && i.list.size > 1 && (h != null || !large))
            buds.setText(if (h == null) R.string.buds else if (h.live()) R.string.buds_cut else R.string.buds_off)
            buds.background = a.round(if (h != null) 0xFF9A2C22.toInt() else DARK, 24)
        }
    }

    // ---------------------------------------------------------------- the button of the headset

    private fun headset(r: Radio, trip: Item) {
        val h = r.headset
        if (h != null) {
            h.close()
            return
        }
        if (r.hearth.outings.outing() !== trip || r.out() !== r.here) return
        AlertDialog.Builder(a).setTitle(R.string.buds)
            .setMessage(a.getString(R.string.buds_help, r.watchers(), Radio.moment(a, r.hearth.outings.walk(trip).due)))
            .setNegativeButton(R.string.later, null)
            .setNeutralButton(R.string.buds_test) { _, _ -> testButton() }
            .setPositiveButton(R.string.buds_arm) { _, _ -> arm(r, trip) }.show()
    }

    private fun testButton() {
        val dialog = AlertDialog.Builder(a).setTitle(R.string.buds_test)
            .setMessage(R.string.buds_test_help).setPositiveButton(android.R.string.ok, null).show()
        probe = dialog
        val session = Headset.probe(a, dialog)
        dialog.setOnDismissListener {
            session.release()
            probe = null
        }
    }

    private fun arm(r: Radio, trip: Item) {
        val device = Headset.find(a.getSystemService(AudioManager::class.java))
        if (device == null) {
            a.tell(R.string.buds_missing)
            return
        }
        if (!a.allowed(Manifest.permission.RECORD_AUDIO)) {
            a.ask(Allow.TALK, R.string.buds_mic, Manifest.permission.RECORD_AUDIO)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !a.allowed(Manifest.permission.POST_NOTIFICATIONS)) {
            a.ask(Allow.NOTICES, R.string.buds_notice, Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        if (!r.arm(trip, device)) a.tell(R.string.buds_failed)
    }

    // ---------------------------------------------------------------- what is around us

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
                row.addView(it, share(Screen.WRAP, 0))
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
        see(row, shown > 0)
    }

    /** Which of the eight winds, from the north to the right. */
    private fun wind(degrees: Double) = Math.round(degrees % 360 / 45).toInt() % 8

    // ---------------------------------------------------------------- the red bar

    private var sharing: LinearLayout? = null // over every screen, while somebody sees where we are

    fun drawSharing() {
        val who = Radio.on?.watchers()
        val bar = sharing ?: if (who == null) return else newBar()
        sharing = bar
        val was = bar.visibility == View.VISIBLE
        if (who == null) bar.visibility = View.GONE
        else if (who != bar.tag || !was) {
            bar.removeAllViews()
            bar.tag = who
            bar.visibility = View.VISIBLE
            val text = a.words(R.string.share_on, 15, true)
            text.text = "📍  " + a.getString(R.string.share_on, who)
            text.gravity = Gravity.CENTER_VERTICAL
            text.maxLines = 2
            bar.addView(text, share(a.dp(BAR), 0))
            val stop = a.button(R.string.share_off, true) { unshare() }
            stop.textSize = 14f
            bar.addView(stop, LinearLayout.LayoutParams(Screen.WRAP, a.dp(BAR - 8)))
        }
        if (was != (who != null)) a.window.decorView.requestApplyInsets()
    }

    private fun newBar(): LinearLayout {
        val bar = LinearLayout(a)
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setBackgroundColor(0xFFB3261E.toInt())
        bar.visibility = View.GONE
        bar.setOnApplyWindowInsetsListener { _, i ->
            @Suppress("DEPRECATION") bar.setPadding(a.dp(14), i.systemWindowInsetTop, a.dp(8), 0)
            i
        }
        a.addContentView(bar, FrameLayout.LayoutParams(Screen.FILL, Screen.WRAP, Gravity.TOP))
        return bar
    }

    private fun unshare() {
        AlertDialog.Builder(a).setTitle(R.string.share_off).setMessage(R.string.share_sure)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.im_back) { _, _ ->
                val r = Radio.on
                val c = r?.out()
                if (c != null) {
                    r.go(c)
                    c.hearth.outings.outing()?.let { r.back(it, true) }
                }
            }
            .setPositiveButton(R.string.share_yes) { _, _ -> Radio.on?.unshare() }.show()
    }

    companion object {
        private const val BAR = 52
        private val DARK = 0xE6305468.toInt()
    }
}
