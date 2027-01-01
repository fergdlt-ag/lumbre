package app.lumbre

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateUtils
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/** My shadow: writing down a walk or a run, and those that we have. Nobody else sees any of it. */
class ShadowPages(a: MainActivity) : Pages(a) {
    private enum class At { NOWHERE, LIST, READY, LIVE, ONE }

    private var at = At.NOWHERE
    private val timer = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            draw()
            timer.postDelayed(this, 500)
        }
    }
    private var draw: () -> Unit = {}

    override fun leave() {
        pause()
        at = At.NOWHERE
        draw = {}
    }

    override fun pause() {
        timer.removeCallbacks(tick)
        deaf()
        trial?.close()
        trial = null
    }

    override fun resume() {
        if (at == At.READY || at == At.LIVE || at == At.LIST) open() // it may have ended meanwhile, or the satellites be on by now
    }

    override fun back(): Boolean {
        if (!viewing) return false
        if (at == At.ONE || at == At.READY) list() else a.goBack()
        return true
    }

    override fun granted(what: Int) {
        if (what == Allow.SHADOW) ready(again, rival)
    }

    /** Where one should be now: in the one that is going on, in the one that was cut, or among all of them. */
    fun open() {
        if (Tracker.on != null) live()
        else if (at == At.READY) ready(again, rival)
        else list()
    }

    /** Is there something that does not wait until somebody finds it? */
    fun urgent() = Tracker.on != null || Tracker.broken(a) != null

    private fun page(now: At): LinearLayout {
        a.leaveAll()
        viewing = true
        a.returnChat = false
        at = now
        val page = a.page()
        page.addView(a.backArrow())
        return page
    }

    private fun text(s: CharSequence, size: Float): TextView = a.plain(s, size).also {
        it.setTextColor(FireView.CREAM)
        it.gravity = android.view.Gravity.CENTER
    }

    private fun km(metres: Int) = a.getString(R.string.shadow_km, metres / 1000f)

    private fun time(ms: Int): String = DateUtils.formatElapsedTime(ms / 1000L)

    private fun day(e: Effort) = DateUtils.formatDateTime(a, e.id, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)

    /** What is wrong with it, in words, or null. */
    private fun flaw(e: Effort): String? = when {
        e.cut -> a.getString(R.string.shadow_cut)
        e.missing > 0 -> a.getString(R.string.shadow_missing, time(e.missing))
        !e.whole() -> a.getString(R.string.shadow_short)
        else -> null
    }

    // ---------------------------------------------------------------- those that we have

    fun list() {
        val page = page(At.LIST)
        page.addView(a.words(R.string.shadow, 30, true))
        page.addView(a.words(R.string.shadow_mine, 17, false), a.wide(4))
        page.addView(a.words(R.string.shadow_help, 16, false), a.wide(12))
        val broken = Tracker.broken(a)
        if (broken != null) {
            interrupted(page, broken)
            return
        }
        page.addView(a.button(R.string.shadow_record, true) { ready(false) }, a.wide(20))
        if (!Vault.own(a)) return
        for (e in Tracker.efforts(a).all()) {
            val b = a.button(R.string.shadow, false) { one(e.id) }
            b.text = day(e) + "\n" + km(e.far) + "  ·  " + time(e.lasted) + (if (e.whole()) "" else "\n⚠ " + flaw(e)) + (if (e.verdict == Effort.NONE) "" else "\n" + Tracker.verdict(a, e))
            page.addView(b, a.wide(10))
        }
    }

    /** Android has closed us, or the battery was empty. */
    private fun interrupted(page: LinearLayout, e: Effort) {
        page.addView(text(a.getString(R.string.shadow_broken, day(e), time(e.lasted)), 18f), a.wide(20))
        if (e.alive(SystemClock.elapsedRealtime(), Tracker.boots(a))) page.addView(a.button(R.string.shadow_go_on, true) { ready(true) }, a.wide(16))
        keep(page, e)
        page.addView(a.button(R.string.shadow_discard, false) { sure(e.id) }, a.wide(28))
    }

    private fun keep(page: LinearLayout, e: Effort) = page.addView(a.button(R.string.shadow_keep, false) {
        e.cut()
        Tracker.efforts(a).save(e)
        one(e.id)
    }, a.wide(10))

    fun one(id: Long) {
        val e = Tracker.efforts(a).load(id) ?: return list()
        val page = page(At.ONE)
        page.addView(a.words(R.string.shadow, 24, true))
        page.addView(text(day(e), 17f), a.wide(4))
        if (e.verdict != Effort.NONE) page.addView(text(Tracker.verdict(a, e), 28f).also { it.typeface = BLACK }, a.wide(16))
        page.addView(text(time(e.now() * 1000), 44f), a.wide(12))
        if (e.verdict in Effort.WON..Effort.OPEN) page.addView(text(a.getString(R.string.shadow_then, time(e.then() * 1000)), 20f))
        page.addView(text(km(e.far), 26f))
        if (e.whole()) page.addView(a.button(R.string.shadow_race, true) { ready(false, e.id) }, a.wide(14))
        flaw(e)?.let { page.addView(text("⚠ $it", 16f), a.wide(10)) }
        val shape = TrackView(a, e.points)
        shape.contentDescription = a.getString(R.string.shadow_shape)
        shape.background = a.round(0x26FFF1D6, 16)
        page.addView(shape, LinearLayout.LayoutParams(Screen.FILL, a.dp(220)).also { it.setMargins(0, a.dp(14), 0, 0) })
        val battery = if (e.full in 0..100 && e.left in 0..100) "\n" + a.getString(R.string.shadow_battery, e.full, e.left) else ""
        page.addView(text(a.getString(R.string.shadow_points, e.points.size) + battery, 14f), a.wide(10))
        page.addView(a.button(R.string.shadow_delete, false) { sure(id) }, a.wide(24))
    }

    private fun sure(id: Long) {
        AlertDialog.Builder(a).setMessage(R.string.shadow_delete_sure).setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.shadow_delete) { _, _ ->
                Tracker.efforts(a).delete(id)
                list()
            }.show()
    }

    // ---------------------------------------------------------------- before it begins

    private var ear: LocationListener? = null
    private var fixed = 0L // when the satellites last knew well where we are
    private var stood: IntArray? = null // and where that was

    private fun deaf() {
        ear?.let { a.getSystemService(LocationManager::class.java).removeUpdates(it) }
        ear = null
    }

    private var rival = 0L    // the earlier one against which we want to race, or 0
    private var again = false // it is the one that was cut that we want to go on with

    /** It waits until the satellites know where we are: otherwise the first part would be missing. One that was cut goes on at once, if it may. */
    private fun ready(again: Boolean, rival: Long = 0) {
        this.again = again
        this.rival = rival
        val broken = if (again) Tracker.broken(a) else null
        if (again && broken?.alive(SystemClock.elapsedRealtime(), Tracker.boots(a)) != true) return list()
        if (!Tracker.may(a)) {
            a.ask(Allow.SHADOW, R.string.shadow_why, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            return
        }
        val page = page(At.READY)
        page.addView(a.words(R.string.shadow, 30, true))
        page.addView(a.words(R.string.shadow_mine, 17, false), a.wide(4))
        if (Radio.on?.watchers() != null) page.addView(a.words(R.string.shadow_shared, 16, false), a.wide(10))
        val lm = a.getSystemService(LocationManager::class.java)
        if (off()) {
            page.addView(a.words(R.string.shadow_off, 18, false), a.wide(28))
            page.addView(a.button(R.string.shadow_settings, true) { settings() }, a.wide(16))
            if (broken != null) keep(page, broken)
            return
        }
        if (broken != null) return start(true, 0, 0)
        if (rival != 0L) return line(page, lm, rival)
        val how = text("", 20f)
        val go = a.button(R.string.shadow_start, true) { start(false, 0, 0) }
        val anyway = a.button(R.string.shadow_anyway, false) { start(false, 0, 0) }
        val warn = a.words(R.string.shadow_anyway_help, 15, false)
        page.addView(how, a.wide(28))
        page.addView(go, a.wide(20))
        page.addView(warn, a.wide(24))
        page.addView(anyway, a.wide(8))
        page.addView(a.words(R.string.shadow_clock, 15, false), a.wide(24))
        val since = SystemClock.elapsedRealtime()
        fixed = 0
        listen(lm)
        draw = {
            val now = SystemClock.elapsedRealtime()
            val well = now - fixed < FRESH
            how.setText(if (well) R.string.shadow_ready else R.string.shadow_wait)
            go.isEnabled = well
            go.alpha = if (well) 1f else .4f
            val late = if (!well && now - since > PATIENCE) View.VISIBLE else View.GONE
            warn.visibility = late
            anyway.visibility = late
        }
        tick.run()
    }

    /** At the start of the way of an earlier one: which way it goes, how to get there, and when it may begin. */
    private fun line(page: LinearLayout, lm: LocationManager, rival: Long) {
        val then = Tracker.efforts(a).load(rival)?.takeIf { it.whole() } ?: return list()
        val course = Course(then)
        if (!course.real()) return list()
        page.addView(text(a.getString(R.string.shadow_rival, day(then), km(then.far), time((course.lasted() * 1000).toInt())), 16f), a.wide(8))
        val how = text("", 21f)
        page.addView(how, a.wide(18))
        var ticks = 0 // the seconds still to go
        val go = a.button(R.string.shadow_start, true, null)
        val shape = TrackView(a, then.points)
        fun here() = stood?.takeIf { SystemClock.elapsedRealtime() - fixed < FRESH }
        go.setOnClickListener {
            val p = here() ?: return@setOnClickListener
            if (ticks > 0) ticks = 0
            else if (course.line(p) == Course.Line.HERE) ticks = 5
            else if (course.line(p) == Course.Line.BEFORE) start(false, rival, -1, longArrayOf(fixed, p[1].toLong(), p[2].toLong()))
        }
        page.addView(go, a.wide(14))
        val say = voice(page, course)
        shape.contentDescription = a.getString(R.string.shadow_shape)
        shape.background = a.round(0x26FFF1D6, 16)
        shape.names = arrayOf(a.getString(R.string.shadow_me), a.getString(R.string.shadow), "")
        page.addView(shape, LinearLayout.LayoutParams(Screen.FILL, a.dp(220)).also { it.setMargins(0, a.dp(14), 0, 0) })
        page.addView(a.words(R.string.shadow_clock, 15, false), a.wide(12))
        fixed = 0
        stood = null
        listen(lm)
        var next = 0L
        draw = draw@{
            say()
            val p = here()
            val line = p?.let { course.line(it) }
            shape.me = p?.let { intArrayOf(it[1], it[2]) }
            shape.invalidate()
            val may = line == Course.Line.HERE || line == Course.Line.BEFORE
            go.isEnabled = may
            go.alpha = if (may) 1f else .4f
            val now = SystemClock.elapsedRealtime()
            if (ticks > 0 && line != Course.Line.HERE) ticks = 0 // we have walked away
            if (ticks == 0) next = now + 1000
            else if (now >= next) {
                next += 1000
                ticks--
                a.window.decorView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (ticks == 0) {
                    start(false, rival, (course.beyond(p!!).coerceIn(0.0, Course.AT) * 10).toInt())
                    return@draw
                }
            }
            go.setText(if (ticks > 0) android.R.string.cancel else R.string.shadow_start)
            how.text = if (ticks > 0) "$ticks" else when (line) {
                null -> a.getString(R.string.shadow_wait)
                Course.Line.HERE -> a.getString(R.string.shadow_here)
                Course.Line.BEFORE -> a.getString(R.string.shadow_before)
                Course.Line.PAST -> a.getString(R.string.shadow_past, course.beyond(p!!).toInt())
                Course.Line.FAR -> {
                    val to = course.spot(0.0)
                    val me = intArrayOf(p!![1], p[2])
                    a.getString(R.string.shadow_far, Math.round(Spot.metres(me, to) / 10).toInt() * 10, a.resources.getStringArray(R.array.winds)[Math.round(Spot.way(me, to) / 45).toInt() % 8])
                }
            }
        }
        tick.run()
    }

    private fun settings() = a.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))

    private fun off() = !a.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)

    @SuppressLint("MissingPermission")
    private fun listen(lm: LocationManager) {
        val mine = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                if (!l.hasAccuracy() || l.accuracy > GOOD) return
                fixed = max(fixed, l.elapsedRealtimeNanos / 1_000_000)
                if (l.elapsedRealtimeNanos / 1_000_000 == fixed) stood = intArrayOf(0, Spot.millionths(l.latitude), Spot.millionths(l.longitude))
            }

            override fun onProviderEnabled(p: String) {}

            override fun onProviderDisabled(p: String) {}

            @Deprecated("Android up to 9 still calls it")
            override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {
            }
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0f, mine, Looper.getMainLooper())
            ear = mine
        } catch (e: RuntimeException) { // no satellites in this device
            a.toast(R.string.shadow_none)
        }
    }

    private fun start(again: Boolean, against: Long, from: Int, stood: LongArray? = null) {
        timer.removeCallbacks(tick)
        Tracker.start(a, again, against, from, stood)
        timer.postDelayed({ if (viewing) if (Tracker.on != null) live() else a.toast(R.string.shadow_none) }, 300)
    }

    // ---------------------------------------------------------------- on the way

    private fun live() {
        val page = page(At.LIVE)
        val t = Tracker.on
        val against = t?.effort?.against ?: 0L
        val then = if (t?.race == null || against == 0L) null else Tracker.efforts(a).load(against)
        if (t != null && then != null) return racing(page, t, then.points)
        page.addView(a.words(R.string.shadow, 24, true))
        page.addView(a.words(R.string.shadow_mine, 16, false), a.wide(4))
        if (Radio.on?.watchers() != null) page.addView(a.words(R.string.shadow_shared, 16, false), a.wide(10))
        val clock = text("", 64f)
        clock.typeface = BLACK
        clock.maxLines = 1
        clock.setAutoSizeTextTypeUniformWithConfiguration(20, 64, 2, TypedValue.COMPLEX_UNIT_SP) // ten hours on a small screen with large letters
        val far = text("", 34f)
        val how = text("", 17f)
        page.addView(clock, LinearLayout.LayoutParams(Screen.FILL, a.dp(84)).also { it.setMargins(0, a.dp(20), 0, 0) })
        page.addView(a.words(R.string.shadow_clock, 15, false))
        page.addView(far, a.wide(14))
        page.addView(how, a.wide(10))
        val switch = a.button(R.string.shadow_settings, false) { settings() }
        page.addView(switch, a.wide(6))
        val stop: Button = a.button(R.string.shadow_finish, true) { ask(SystemClock.elapsedRealtime()) }
        stop.minHeight = a.dp(72)
        page.addView(stop, a.wide(32))
        draw = draw@{
            val e = Tracker.on?.effort
            if (e == null) { // it ended by itself
                list()
                return@draw
            }
            val ms = (SystemClock.elapsedRealtime() - e.began).toInt()
            clock.text = time(ms)
            far.text = km(e.far)
            val dark = off()
            switch.visibility = if (dark) View.VISIBLE else View.GONE
            how.setText(if (dark) R.string.shadow_off else if (ms - (e.points.lastOrNull()?.get(0) ?: 0) > Effort.HOLE) R.string.shadow_blind else R.string.shadow_pocket)
        }
        tick.run()
    }

    /** It is the moment of the button that counts, not that of the answer. Going on, nothing has happened. */
    private fun ask(now: Long) {
        AlertDialog.Builder(a).setTitle(R.string.shadow_finish_ask)
            .setPositiveButton(R.string.shadow_save) { _, _ ->
                val t = Tracker.on ?: return@setPositiveButton list()
                val id = t.effort?.id ?: return@setPositiveButton list()
                t.finish(now, false)
                one(id)
            }
            .setNegativeButton(R.string.shadow_go_on, null)
            .setNeutralButton(R.string.shadow_discard) { _, _ ->
                AlertDialog.Builder(a).setMessage(R.string.shadow_delete_sure).setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.shadow_discard) { _, _ ->
                        Tracker.on?.discard()
                        list()
                    }.show()
            }.show()
    }

    /** On the way against an earlier one. One line above all others: how far ahead, or behind. In words, and never only in a colour. */
    private fun racing(page: LinearLayout, t: Tracker, then: List<IntArray>) {
        if (Radio.on?.watchers() != null) page.addView(a.words(R.string.shadow_shared, 16, false), a.wide(4))
        val word = text("", 40f)
        word.typeface = BLACK
        word.setAutoSizeTextTypeUniformWithConfiguration(18, 44, 2, TypedValue.COMPLEX_UNIT_SP)
        page.addView(word, LinearLayout.LayoutParams(Screen.FILL, a.dp(104)).also { it.setMargins(0, a.dp(8), 0, 0) })
        val clock = text("", 24f)
        page.addView(clock, a.wide(4))
        val stop = a.button(R.string.shadow_finish, false) { if (t.line != null) t.discard() else ask(SystemClock.elapsedRealtime()) }
        val shape = TrackView(a, then)
        shape.contentDescription = a.getString(R.string.shadow_shape)
        shape.background = a.round(0x26FFF1D6, 16)
        shape.names = arrayOf(a.getString(R.string.shadow_me), a.getString(R.string.shadow), a.getString(R.string.shadow_both))
        page.addView(shape, LinearLayout.LayoutParams(Screen.FILL, a.dp(220)).also { it.setMargins(0, a.dp(10), 0, 0) })
        page.addView(stop, a.wide(16))
        val say = t.race?.let { voice(page, it.course) }
        val id = t.effort?.id ?: 0
        draw = draw@{
            val e = Tracker.on?.effort
            val r = Tracker.on?.race
            if (e == null || r == null) { // the finish, or we gave up on the way to the start
                one(id)
                return@draw
            }
            say?.invoke()
            if (Tracker.on?.line != null) {
                word.setText(if (t.missed) R.string.shadow_missed else R.string.shadow_cross)
                clock.text = ""
                stop.setText(android.R.string.cancel)
                return@draw
            }
            stop.setText(R.string.shadow_finish)
            val now = (SystemClock.elapsedRealtime() - e.began) / 1000.0
            val ahead = r.ahead(now)
            word.text = if (ahead != null) gap(ahead) else a.getString(if (off()) R.string.shadow_off else if (r.how(now) == Race.How.OFF) R.string.shadow_away else if (r.how(now) == Race.How.BLIND) R.string.shadow_blind else R.string.shadow_level)
            clock.text = time((now * 1000).toInt()) + "  ·  " + a.getString(R.string.shadow_left, r.left() / 1000)
            shape.me = e.points.lastOrNull()?.let { intArrayOf(it[1], it[2]) }
            shape.shadow = r.course.spot(r.shadow(now))
            shape.invalidate()
        }
        tick.run()
    }

    private var trial: Teller? = null // before the start: only to see whether this phone can speak

    /** The switch for the headphones: a yes to those that are connected, which is remembered. What it gives back says, again and again, where it would be heard, and if not why. */
    private fun voice(page: LinearLayout, course: Course): () -> Unit {
        val box = CheckBox(a)
        box.setText(R.string.shadow_voice)
        box.textSize = 17f
        box.setTextColor(FireView.CREAM)
        box.buttonTintList = ColorStateList.valueOf(Paper.GOLD)
        box.minHeight = a.dp(48)
        val how = a.words(R.string.shadow_voice_first, 15, false)
        how.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        page.addView(box, a.wide(14))
        page.addView(how, a.wide(2))
        val often = a.getString(when (Cues(course.length(), course.lasted()).every) {
            0 -> R.string.shadow_voice_time
            500 -> R.string.shadow_voice_half
            else -> R.string.shadow_voice_km
        })
        var shown: String? = null
        val look: () -> Unit = {
            val chosen = Teller.chosen(a)
            val now = Teller.output(a)
            shown = now?.let { Teller.key(a, it) }
            val on = chosen != null && if (now == null) Mouth.lasting(chosen) else shown == chosen
            if (on && Tracker.on == null && trial == null) trial = Teller(a)
            val able = (Tracker.on?.teller ?: trial)?.able
            val says = if (!on) { if (now == null) a.getString(R.string.shadow_voice_first) else a.getString(R.string.shadow_voice_here, Teller.name(a, now)) }
            else if (able == false) a.getString(R.string.shadow_voice_none)
            else if (now == null) a.getString(R.string.shadow_voice_wait, Teller.name(a))
            else often + "\n🎧 " + Teller.name(a)
            if (how.text.toString() != says) how.text = says
            if (box.isChecked != on) box.isChecked = on
        }
        box.setOnClickListener {
            val now = if (box.isChecked) Teller.output(a) else null
            val yes = Mouth.yes(shown, now?.let { Teller.key(a, it) })
            if (box.isChecked && yes == null) return@setOnClickListener look() // nothing there, or something else than a moment ago
            Teller.choose(a, yes, now?.let { Teller.name(a, it) })
            trial?.close()
            trial = null
            Tracker.on?.hear()
            look()
        }
        return look
    }

    private fun gap(s: Double) = if (kotlin.math.abs(s) < 2) a.getString(R.string.shadow_level) else a.getString(if (s > 0) R.string.shadow_ahead else R.string.shadow_behind, Tracker.seconds(a, s))

    private companion object {
        val BLACK: android.graphics.Typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
        const val GOOD = 20f         // metres
        const val FRESH = 5000L
        const val PATIENCE = 30_000L // then it may also begin without them
    }
}
