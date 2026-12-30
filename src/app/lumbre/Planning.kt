package app.lumbre

import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.text.TextUtils
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import java.io.BufferedInputStream
import java.util.Calendar
import java.util.Locale

/**
 * The screen where an outing is planned: where to, by which way, where it ends, and until when. For nobody ("to" is null) it is only
 * a map for ourselves. An empty set means the whole family.
 */
class Planning(private val a: MainActivity, private val pages: OutingPages, private val locator: Locator, private val waypoint: Waypoint, private val to: Set<Int>?) {
    private var goal: IntArray? = null
    private var end: IntArray? = null
    private var ending = false          // the next tap on the map says where we end
    private var plan: Plan? = null      // from a GPX file

    private var read = 0                // the GPX file that was chosen last. An older one comes too late
    private var asked = 0               // for places with a name. Only the last answer counts
    private var look: Runnable? = null  // the next question, when the person stops writing
    private var taken = false           // the words are chosen, not written: nothing to look for

    val root = a.column()
    private val place = a.field(a.getString(R.string.where_to), "")
    private val found = a.column()      // the places with that name
    private val there = a.button(R.string.pin_goal, false) { pin(false) }
    private val here = a.button(R.string.pin_end, false) { pin(true) }
    private val garmin = a.button(R.string.garmin, to == null) { waypoint.choose(goal, end) }
    private val hint = a.words(R.string.pick_place, 14, false)
    private val hill = ProfileView(a)
    private val map = MapView(a, false)

    init {
        root.setBackgroundColor(Screen.DEEP)
        root.setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
        root.addView(top())
        root.addView(found)
        root.addView(pins(), a.wide(8))
        garmin.textSize = 15f
        garmin.minHeight = a.dp(48)
        garmin.visibility = View.GONE
        val tips = LinearLayout(a)
        tips.gravity = Gravity.CENTER_VERTICAL
        tips.addView(hint, a.share(Screen.WRAP, 0))
        if (to != null) tips.addView(garmin)
        root.addView(tips, a.wide(4))
        hill.visibility = View.GONE
        root.addView(hill, LinearLayout.LayoutParams(Screen.FILL, a.dp(64)))
        map.contentDescription = a.getString(R.string.pick_place)
        map.tap = MapView.Tap { lat, lon ->
            if (ending) end = intArrayOf(lat, lon)
            else goal = intArrayOf(lat, lon)
            mark()
        }
        val all = LinearLayout.LayoutParams(Screen.FILL, 0, 1f)
        all.setMargins(0, a.dp(6), 0, 0)
        root.addView(map, all)
        if (to != null) locator.near()?.let { map.go(it[0] / 1e6, it[1] / 1e6, 12.0) }
        place.addTextChangedListener(Screen.watch { written(it) })
        mark()
        if (to == null) {
            root.addView(a.words(R.string.personal_hint, 14, false), a.wide(6))
            root.addView(garmin, a.wide(6))
        } else root.addView(setOff(to), a.wide(8))
    }

    /** Another screen takes our place: what is still on its way comes too late. */
    fun close() {
        read++
        asked++
    }

    private fun top(): View {
        val top = LinearLayout(a)
        top.addView(a.backArrow())
        top.addView(place, a.share(Screen.WRAP, 8))
        val nearby = a.button(R.string.search_near, false) { locate() }
        nearby.textSize = 14f
        nearby.minHeight = a.dp(48)
        top.addView(nearby)
        return top
    }

    private fun pins(): View {
        val file = a.button(R.string.gpx, false) { a.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), Bring.ROUTE) }
        val which = LinearLayout(a)
        which.isBaselineAligned = false // all three as high as the highest
        for (b in arrayOf(there, here, file)) {
            b.textSize = 15f
            which.addView(b, a.share(Screen.FILL, if (b === there) 0 else 8))
        }
        return which
    }

    // ---------------------------------------------------------------- the map

    private fun pin(end: Boolean) {
        ending = end
        mark()
    }

    private fun mark() {
        Screen.see(garmin, goal != null || end != null)
        map.goal = goal
        map.end = end
        map.invalidate()
        there.alpha = if (ending) .55f else 1f
        here.alpha = if (ending) 1f else .55f
    }

    /** A GPX file: from Wikiloc, from a watch, from a friend. */
    fun open(file: Uri) {
        val request = ++read
        Thread({
            val p = OutingPages.quietly("gpx") { a.contentResolver.openInputStream(file)?.use { Plan.read(BufferedInputStream(it)) } }
            a.runOnUiThread {
                if (request != read || a.isFinishing) return@runOnUiThread
                if (p == null) a.tell(R.string.gpx_bad)
                else take(p)
            }
        }, "gpx").start()
    }

    private fun take(p: Plan) {
        plan = p
        goal = p.points[if (p.steep()) p.top() else Plan.COUNT - 1]
        end = p.points[Plan.COUNT - 1]
        map.whole(p)
        mark()
        Screen.see(hill, p.steep())
        hill.show(p, -1)
        found.removeAllViews()
        hint.text = if (p.steep()) pages.progress(p, -1) else a.getString(R.string.gpx_flat)
        if (place.text.toString().trim { it <= ' ' }.isEmpty() && p.name.isNotEmpty()) named(p.name)
    }

    /** To where this phone is. */
    fun locate() = locator.fix { at ->
        map.go(at[0] / 1e6, at[1] / 1e6, 12.0)
        val words = place.text.toString()
        if (words.trim { it <= ' ' }.length >= 3) { // looked for again, now from here
            place.setText(words)
            place.setSelection(words.length)
        }
    }

    // ---------------------------------------------------------------- places with a name

    private fun named(name: String) {
        taken = true
        place.setText(name)
        taken = false
    }

    private fun written(words: String) {
        val request = ++asked
        look?.let { place.removeCallbacks(it) }
        found.removeAllViews()
        if (taken || words.trim { it <= ' ' }.length < 3) return
        val next = Runnable { if (request == asked) search(request, words) }
        look = next
        place.postDelayed(next, 500)
    }

    private fun search(request: Int, words: String) {
        val center = map.searchCenter()
        Thread({
            val came = OutingPages.quietly("places") { Tiles.find(words.trim { it <= ' ' }, center) } // without coverage there is still the map
            a.runOnUiThread { if (request == asked && place.text.toString() == words) offer(came) }
        }, "places").start()
    }

    /** Under the field where the name is written. */
    private fun offer(came: List<Tiles.Place>?) {
        found.removeAllViews()
        if (came.isNullOrEmpty()) {
            found.addView(a.words(if (came == null) R.string.names_off else R.string.names_none, 14, false))
            return
        }
        for (p in came) {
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

    private fun chosen(p: Tiles.Place) {
        named(p.name)
        place.clearFocus()
        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(place.windowToken, 0)
        goal = intArrayOf(p.lat, p.lon)
        map.go(p.lat / 1e6, p.lon / 1e6, 14.0)
        mark()
    }

    // ---------------------------------------------------------------- setting off

    /** Until when, and off we go. */
    private fun setOff(to: Set<Int>): View {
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
        foot.addView(hour, a.share(Screen.WRAP, 0))
        foot.addView(a.button(R.string.set_off, true) {
            AlertDialog.Builder(a).setTitle(a.recipients()).setMessage(R.string.outing_help)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.set_off) { _, _ -> go(to, place.text.toString(), back.timeInMillis) }.show()
        }, a.share(Screen.WRAP, 8))
        return foot
    }

    private fun go(to: Set<Int>, place: String, due: Long) {
        Radio.on?.hearth?.outings?.go(place, due, to, goal, end, plan) ?: return
        Radio.walk(a)
        val places = listOfNotNull(locator.near(), goal, end) + (plan?.points ?: emptyArray())
        Tiles.of(a).keep(Globe.around(places, 1500.0, 300))
        Spots.of(a).around(places, 1500.0, null)
        a.messages(to)
        a.sent()
    }
}
