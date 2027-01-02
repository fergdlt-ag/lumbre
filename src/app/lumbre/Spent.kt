package app.lumbre

import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.TrafficStats
import android.os.BatteryManager
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.text.format.Formatter
import android.widget.TextView
import java.util.Locale

/** What the phone and Lumbre have spent since somebody began to count: in the evening one begins, and in the morning one looks. */
class Spent(private val a: MainActivity) {
    /** How things stand at a moment. Android counts all of this anyway. */
    private class State(c: Context) {
        val time = SystemClock.elapsedRealtime()
        val awake = SystemClock.uptimeMillis() // stands still while the phone sleeps
        val work = Process.getElapsedCpuTime()
        val data = TrafficStats.getUidRxBytes(Process.myUid()) + TrafficStats.getUidTxBytes(Process.myUid())
        val charge = c.getSystemService(BatteryManager::class.java).getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        val level: Int
        val plugged: Boolean

        init {
            val b = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            level = if (b == null) 0 else b.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / maxOf(1, b.getIntExtra(BatteryManager.EXTRA_SCALE, 100))
            plugged = b != null && b.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        }
    }

    fun show() {
        begin(a)
        val before = start!!
        val says = report(before, State(a))
        val t = TextView(a)
        t.text = says
        t.textSize = 16f
        t.setTextIsSelectable(true)
        t.setPadding(a.dp(24), a.dp(16), a.dp(24), 0)
        AlertDialog.Builder(a).setTitle(R.string.drain).setView(android.widget.ScrollView(a).also { it.addView(t) })
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.drain_copy) { _, _ ->
                a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Lumbre", says))
            }
            .setNegativeButton(R.string.drain_again) { _, _ ->
                start = State(a).also { charged = it.plugged }
                Radio.meter.again(SystemClock.elapsedRealtime())
                a.toast(R.string.drain_begun)
            }.show()
    }

    private fun report(was: State, now: State): String {
        val m = Radio.meter
        val long = now.time - was.time
        if (now.plugged || now.level > was.level) charged = true
        val s = StringBuilder(a.getString(R.string.drain_since, time(long))).append("\n\n")
        s.append(a.getString(R.string.drain_level, was.level, now.level))
        if (charged) s.append("\n").append(a.getString(R.string.drain_plugged))
        Meter.drain(was.level, now.level, long, charged)?.let { s.append(String.format(Locale.getDefault(), " · %.1f %%/h", it)) }
        Meter.used(was.charge, now.charge, charged)?.let { s.append(" · $it mAh") }
        s.append("\n").append(a.getString(R.string.drain_awake, time(now.awake - was.awake), time(long))).append("\n\nLumbre\n")
        s.append(a.getString(R.string.drain_work, time(now.work - was.work), Formatter.formatShortFileSize(a, maxOf(0, now.data - was.data)))).append("\n")
        s.append(a.getString(R.string.drain_pulses, m.how(Meter.Times.PULSE), m.how(Meter.Times.CAME), m.how(Meter.Times.SENT))).append("\n")
        s.append(a.getString(R.string.drain_linked, time(m.how(Meter.While.LINKED, now.time)), m.how(Meter.Times.CONNECTED))).append("\n")
        s.append(a.getString(R.string.drain_blue, time(m.how(Meter.While.GENTLE, now.time)), time(m.how(Meter.While.EAGER, now.time)))).append("\n")
        s.append(a.getString(R.string.drain_wifi, time(m.how(Meter.While.WIFI, now.time)), time(m.how(Meter.While.DIRECT, now.time)))).append("\n\n")
        return s.append("${Build.MODEL} · Android ${Build.VERSION.RELEASE} · Lumbre ${Vault.version(a)}").toString()
    }

    private fun time(ms: Long): String {
        val s = maxOf(0, ms) / 1000
        return if (s < 60) "$s s" else if (s < 3600) "${s / 60} min" else "${s / 3600} h ${s / 60 % 60} min"
    }

    companion object {
        private var start: State? = null
        @Volatile private var charged = false // at any moment since then

        /** When Lumbre begins. Android says when somebody plugs the phone in, so nobody has to ask it again and again. */
        fun begin(c: Context) {
            if (start != null) return
            start = State(c).also { charged = it.plugged }
            c.applicationContext.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    charged = true
                }
            }, IntentFilter(Intent.ACTION_POWER_CONNECTED)) // only Android can send it
        }
    }
}
