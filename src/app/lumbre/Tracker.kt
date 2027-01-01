package app.lumbre

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.text.format.DateUtils
import android.util.Log
import kotlin.math.abs
import kotlin.math.max

/**
 * Writes down a walk or run of ours, and nothing else: see Effort. It has no part in the radio and the radio has none in it. So it works without any
 * tribe, nothing of it can get into what the others see of an outing, and ending one of the two does not touch the other.
 */
class Tracker : Service(), LocationListener {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var wake: PowerManager.WakeLock
    @Volatile var effort: Effort? = null
        private set
    @Volatile var race: Race? = null // against an earlier one
        private set
    @Volatile var line: Course? = null // we are on our way to the start, and the clock begins when we cross it
        private set
    private var cues: Cues? = null // when to say something
    var teller: Teller? = null     // and who says it, if we want to hear it
        private set
    private var before: IntArray? = null // where we were last, on that way
    @Volatile var missed = false // we are beyond the line, and nobody can say when we crossed it
        private set
    private var reminded = 0L // how long it had lasted

    /** Writes it to the disk, and sees whether we have been forgotten. */
    private val keep = object : Runnable {
        override fun run() {
            val e = effort ?: return
            val time = SystemClock.elapsedRealtime() - e.began
            if (line != null) { // nothing to keep yet
                if (time >= PATIENCE) discard() else main.postDelayed(this, KEEP)
                return
            }
            if (time >= Effort.LONGEST) {
                finish(SystemClock.elapsedRealtime(), true)
                return
            }
            efforts(this@Tracker).save(e)
            if (time - reminded >= REMIND) {
                reminded = time
                remind()
            }
            main.postDelayed(this, KEEP)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val how = i?.action
        if (effort == null && (how == BEGIN || how == GO_ON)) begin(how == GO_ON, i.getLongExtra("against", 0), i.getIntExtra("from", -1), i.getLongArrayExtra("stood"))
        if (effort == null) stopSelf()
        return START_NOT_STICKY // Android would not let us see where we are without somebody opening Lumbre
    }

    private fun begin(again: Boolean, against: Long, from: Int, stood: LongArray?) {
        val now = SystemClock.elapsedRealtime()
        val e = if (again) efforts(this).open()?.takeIf { it.alive(now, boots(this)) } ?: return else Effort(System.currentTimeMillis()).also {
            it.began = now
            it.boot = boots(this)
            it.full = battery()
            it.against = against
            it.from = max(0, from)
        }
        race = null
        line = null
        missed = false
        before = stood?.let { intArrayOf((it[0] - e.began).toInt(), it[1].toInt(), it[2].toInt()) } // one may be running already
        val then = if (e.against == 0L) null else efforts(this).load(e.against)
        if (then != null && then.whole()) {
            val r = Race(Course(then), e.from / 10.0)
            for (p in e.points) r.feed(p) // it was cut: the same points give the same race
            race = r
            cues = Cues(r.course.length(), r.course.lasted())
            if (!again && from < 0) line = r.course
        }
        if (!stay(e) || !follow()) return
        effort = e
        on = this
        reminded = now - e.began
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:effort")
        wake.setReferenceCounted(false)
        wake.acquire(Effort.LONGEST)
        hear()
        keep.run()
    }

    /** Somebody wants to hear how the race goes, or elsewhere, or no longer. */
    fun hear() {
        teller?.close()
        teller = if (race != null && Teller.chosen(this) != null) Teller(this) else null
    }

    private fun follow(): Boolean = try {
        getSystemService(LocationManager::class.java).requestLocationUpdates(LocationManager.GPS_PROVIDER, Effort.EVERY, 0f, this, main.looper)
        true
    } catch (e: RuntimeException) {
        Log.w("lumbre", "effort", e) // not allowed, or no satellites in this device
        false
    }

    override fun onLocationChanged(l: Location) {
        val e = effort ?: return
        val at = l.elapsedRealtimeNanos / 1_000_000
        val wrong = if (l.hasAccuracy()) l.accuracy else Float.NaN
        val start = line
        if (start != null) {
            if (!(wrong <= Effort.ROUGH)) return
            val p = intArrayOf((at - e.began).toInt(), Spot.millionths(l.latitude), Spot.millionths(l.longitude))
            val was = before
            if (was != null && p[0] <= was[0]) return
            before = p
            val after = was?.let { start.crossed(it, p, (p[0] - it[0]).toLong()) }
            if (was == null || after == null) {
                val late = start.beyond(p) > 3
                if (late && !missed) {
                    buzz(100)
                    missed = true
                    stay(e)
                } else if (!late && missed && start.beyond(p) < -3) {
                    missed = false
                    stay(e)
                }
                return
            }
            missed = false
            e.restart(e.began + max(0L, was[0] + after)) // never before the button
            line = null
            buzz(400)
            stay(e)
        }
        if (!e.add(at, Spot.millionths(l.latitude), Spot.millionths(l.longitude), wrong)) return
        if (start != null) efforts(this).save(e)
        val r = race ?: return
        val t = e.points.last()[0] / 1000.0
        r.feed(e.points.last())
        val cue = cues?.next(t, r.how(t), r.ahead(t), r.along)
        if (!r.done) {
            if (cue != null) teller?.say(if (cue.what == Cues.What.AWAY) getString(R.string.shadow_away) else Teller.gap(this, cue.ahead))
            return
        }
        finish(at, false, true)
        buzz(800)
        getSystemService(NotificationManager::class.java).notify(TOLD, notice(LOUD, verdict(this, e)).setAutoCancel(true).build())
    }

    private fun buzz(ms: Long) = getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))

    override fun onProviderEnabled(p: String) {}

    override fun onProviderDisabled(p: String) {}

    @Deprecated("Android up to 9 still calls it")
    override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {
    }

    /** At that moment: the button was pressed then, although the question afterwards takes a while. "Alone": nobody pressed anything. */
    fun finish(at: Long, alone: Boolean, aloud: Boolean = false) {
        val e = effort ?: return
        if (line != null) return discard()
        e.left = battery()
        e.finish(at)
        e.cut = alone
        race?.let { // once more, and only with what there was until that moment
            val r = Race(it.course, e.from / 10.0)
            for (p in e.points) r.feed(p)
            if (!alone) r.rest((at - e.began) / 1000.0) // nobody has said that this is the end
            e.judge(r)
        }
        efforts(this).save(e)
        end(if (aloud) verdict(this, e, true) else null)
        if (alone) getSystemService(NotificationManager::class.java).notify(TOLD, notice(LOUD, getString(R.string.shadow_ended)).setAutoCancel(true).build())
    }

    fun discard() {
        val e = effort ?: return
        end()
        efforts(this).delete(e.id)
    }

    /** Nothing is written from here on. If there is a last word, Android lets us say it only while the service is in front: so it stays for that. */
    private fun end(last: String? = null) {
        effort = null
        race = null
        line = null
        on = null
        cues = null
        main.removeCallbacks(keep)
        getSystemService(LocationManager::class.java).removeUpdates(this)
        wake.release()
        getSystemService(NotificationManager::class.java).cancel(TOLD)
        val voice = teller
        if (last == null || voice == null) gone() else voice.last(last) { if (effort == null) gone() } // another one may have begun
    }

    private fun gone() {
        teller?.close()
        teller = null
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    /** Android closes us: what there is stays on the disk, and Lumbre asks about it when it is opened. */
    override fun onDestroy() {
        effort?.let {
            if (line == null) efforts(this).save(it)
            end()
        }
        teller?.close()
    }

    private fun battery() = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).takeIf { it in 0..100 } ?: -1

    private fun notice(channel: String, text: String): Notification.Builder = Notification.Builder(this, channel).setSmallIcon(R.drawable.fire)
        .setContentTitle(getString(R.string.shadow)).setContentText(text)
        .setContentIntent(PendingIntent.getActivity(this, 30, Intent(this, MainActivity::class.java).setAction("shadow").putExtra("pass", MainActivity.pass(this)), PendingIntent.FLAG_IMMUTABLE))

    private fun stay(e: Effort): Boolean {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(STILL, getString(R.string.shadow), NotificationManager.IMPORTANCE_LOW).also { it.setShowBadge(false) })
        nm.createNotificationChannel(NotificationChannel(LOUD, getString(R.string.shadow_warns), NotificationManager.IMPORTANCE_DEFAULT))
        val n = notice(STILL, getString(if (line == null) R.string.shadow_mine else if (missed) R.string.shadow_missed else R.string.shadow_cross)).setOngoing(true).setShowWhen(line == null).setUsesChronometer(line == null)
            .setWhen(System.currentTimeMillis() - (SystemClock.elapsedRealtime() - e.began)).build()
        return try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(STAYS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(STAYS, n)
            true
        } catch (x: RuntimeException) {
            Log.w("lumbre", "effort", x) // not from the background, or not allowed
            false
        }
    }

    private fun remind() = getSystemService(NotificationManager::class.java).notify(TOLD, notice(LOUD, getString(R.string.shadow_still)).setAutoCancel(true).build())

    companion object {
        @JvmStatic
        @Volatile
        var on: Tracker? = null // while it writes
            private set

        private const val BEGIN = "begin"
        private const val GO_ON = "go on"
        private const val KEEP = 30_000L          // what we lose at most if Android closes us
        private const val REMIND = 3 * 3_600_000L // forgotten in the pocket
        private const val PATIENCE = 30 * 60_000L // on the way to the start
        private const val STAYS = 31
        private const val TOLD = 32
        private const val STILL = "shadow"
        private const val LOUD = "shadow.warns"

        private var all: Efforts? = null

        @JvmStatic
        @Synchronized
        fun efforts(c: Context): Efforts = all ?: Efforts(Vault.disk(c.applicationContext, Vault.EFFORTS)).also { all = it }

        /** How often this phone has been switched on. */
        fun boots(c: Context) = Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, 0)

        /** "From": decimetres beyond the start of the one against which we race. Less than nothing if the clock waits until we cross it: then also when and where we were last. */
        fun start(c: Context, again: Boolean, against: Long, from: Int, stood: LongArray? = null) {
            c.startService(Intent(c, Tracker::class.java)
                .setAction(if (again) GO_ON else BEGIN).putExtra("against", against).putExtra("from", from).putExtra("stood", stood))
        }

        /** So many seconds, as one says it. */
        fun seconds(c: Context, s: Double): String {
            val n = Math.round(abs(s))
            return if (n < 60) c.getString(R.string.shadow_seconds, n.toInt()) else DateUtils.formatElapsedTime(n)
        }

        /** How the race ended, in words. */
        fun verdict(c: Context, e: Effort, aloud: Boolean = false): String = when (e.verdict) {
            Effort.WON -> c.getString(R.string.shadow_won, if (aloud) Teller.time(c, e.gap / 1000.0) else seconds(c, e.gap / 1000.0))
            Effort.LOST -> c.getString(R.string.shadow_lost, if (aloud) Teller.time(c, e.gap / 1000.0) else seconds(c, e.gap / 1000.0))
            Effort.CLOSE -> c.getString(R.string.shadow_close)
            Effort.OPEN -> c.getString(R.string.shadow_open, e.unseen)
            Effort.LEFT -> c.getString(R.string.shadow_left_it)
            else -> ""
        }

        /** One that Android or a flat battery has stopped, or null. */
        @JvmStatic
        fun broken(c: Context): Effort? = if (on != null || !Vault.own(c)) null else efforts(c).open()

        fun may(c: Context) = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
}
