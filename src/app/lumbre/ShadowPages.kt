package app.lumbre

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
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
import android.view.View
import android.widget.Button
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
        if (what == Allow.SHADOW) ready(again)
    }

    /** Where one should be now: in the one that is going on, in the one that was cut, or among all of them. */
    fun open() {
        if (Tracker.on != null) live()
        else if (at == At.READY) ready(again)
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
            b.text = day(e) + "\n" + km(e.far) + "  ·  " + time(e.lasted) + (if (e.whole()) "" else "\n⚠ " + flaw(e))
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
        page.addView(text(time(e.lasted), 44f), a.wide(12))
        page.addView(text(km(e.far), 26f))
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

    private fun deaf() {
        ear?.let { a.getSystemService(LocationManager::class.java).removeUpdates(it) }
        ear = null
    }

    private var again = false // it is the one that was cut that we want to go on with

    /** It waits until the satellites know where we are: otherwise the first part would be missing. One that was cut goes on at once, if it may. */
    private fun ready(again: Boolean) {
        this.again = again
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
        if (broken != null) return start(true)
        val how = text("", 20f)
        val go = a.button(R.string.shadow_start, true) { start(false) }
        val anyway = a.button(R.string.shadow_anyway, false) { start(false) }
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

    private fun settings() = a.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))

    private fun off() = !a.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)

    @SuppressLint("MissingPermission")
    private fun listen(lm: LocationManager) {
        val mine = object : LocationListener {
            override fun onLocationChanged(l: Location) {
                if (l.hasAccuracy() && l.accuracy <= GOOD) fixed = max(fixed, l.elapsedRealtimeNanos / 1_000_000)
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

    private fun start(again: Boolean) {
        Tracker.start(a, again)
        timer.postDelayed({ if (viewing) if (Tracker.on != null) live() else a.toast(R.string.shadow_none) }, 300)
    }

    // ---------------------------------------------------------------- on the way

    private fun live() {
        val page = page(At.LIVE)
        page.addView(a.words(R.string.shadow, 24, true))
        page.addView(a.words(R.string.shadow_mine, 16, false), a.wide(4))
        if (Radio.on?.watchers() != null) page.addView(a.words(R.string.shadow_shared, 16, false), a.wide(10))
        val clock = text("", 64f)
        clock.typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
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

    private companion object {
        const val GOOD = 20f         // metres
        const val FRESH = 5000L
        const val PATIENCE = 30_000L // then it may also begin without them
    }
}
