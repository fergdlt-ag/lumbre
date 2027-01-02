package app.lumbre

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView

/** What is behind the button with the dots: how to be reached without coverage, what the signs mean, trying the sound, and what Android has to allow. */
class MorePages(a: MainActivity) : Pages(a) {
    private var wish = Reach.ASK           // what was being chosen when Android asked for permission
    private var offer: AlertDialog? = null

    override fun refresh() {
        val r = Radio.on ?: return
        if (Radio.screen && (a.inChat() || a.atFire()) && !r.recording && r.nearby.offer(false)) offer()
    }

    override fun granted(what: Int) {
        if (what == Allow.BLUE || what == Allow.DIRECT) reach(wish)
        if (what == Allow.SOUND) sound()
    }

    override fun brought(what: Int, well: Boolean, file: Uri?) {
        if (what == Bring.BLUE) Radio.on?.nearby?.openBlue() // it is on, or not
    }

    fun show() {
        val r = Radio.on
        val inside = r?.takeIf { it.hearth.me != 0 }
        val h = inside?.hearth
        val menu = Menu(a)
        a.updates.menu(h, menu)
        menu.add("🗺", R.string.personal_map) { a.personalMap() }
        menu.add("👣", R.string.shadow) { a.shadows.open() }
        if (r != null && r.last != null && r.speaking == null && !r.recording) menu.add("🔁", R.string.replay) {
            a.volume.audible()
            Radio.on?.replay()
        }
        if (inside != null && h != null) {
            if (h.admin()) menu.add("➕", R.string.invite) { a.people.invite(0) }
            if (h.others().isNotEmpty()) menu.add("👪", R.string.family) { a.people.family(inside) }
            if (TribePages.many()) menu.add("⛺", R.string.this_tribe) { a.tribes.settings(inside.here) }
            else menu.add("🔌", R.string.plugins) { a.plugins.page() }
            menu.add("🔥", R.string.add_tribe) { a.tribes.add() }
        }
        menu.add("📡", R.string.reach) { reachMenu() }
        if (h != null) menu.add("✏\uFE0F", R.string.rename) { a.joins.rename() }
        menu.add("🔊", R.string.loud) { a.volume.show() }
        if (inside != null) {
            menu.add("🎧", R.string.sound) { sound() }
            menu.add("❓", R.string.signs) { signs() }
            menu.add("📞", R.string.calls) { calls() }
            menu.add("💾", R.string.take) { a.take.ask(inside.here, 0) }
        }
        menu.add("🔋", R.string.sleep_ok) { asleep() }
        menu.add("📊", R.string.drain) { Spent(a).show() }
        menu.add("🌙", R.string.stop) {
            Radio.on?.stop()
            a.finish()
        }
        menu.add("ℹ\uFE0F", a.getString(R.string.channel, Vault.version(a))) { a.tell(R.string.channel_help) }
        if (!TribePages.many()) menu.add("🚪", R.string.leave) {
            AlertDialog.Builder(a).setMessage(R.string.leave_sure)
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.leave) { _, _ -> a.joins.startOver() }.show()
        }
        menu.show()
    }

    /** For now only for those who want to try them. */
    private fun calls() {
        val now = Phone.mode(a)
        val text = a.plain(a.getText(R.string.calls_help), 15f)
        text.setPadding(a.dp(24), a.dp(12), a.dp(24), 0)
        val ways = RadioGroup(a)
        ways.setPadding(a.dp(18), a.dp(8), a.dp(24), 0)
        for ((n, way) in listOf(R.string.calls_off, R.string.calls_straight, R.string.calls_relay).withIndex()) ways.addView(RadioButton(a).also {
            it.id = n + 1
            it.setText(way)
            it.textSize = 16f
            it.minHeight = a.dp(52)
            it.isChecked = n == now
        })
        val all = a.column()
        all.addView(text)
        all.addView(ways)
        val scroll = ScrollView(a)
        scroll.addView(all)
        AlertDialog.Builder(a).setTitle(R.string.calls).setView(scroll).setNegativeButton(R.string.later, null).setPositiveButton(android.R.string.ok) { _, _ ->
            val how = ways.checkedRadioButtonId - 1
            a.prefs.edit().putInt("calls", how).apply()
            if (how != Phone.OFF && !a.allowed(Manifest.permission.RECORD_AUDIO)) a.ask(Allow.CALL, R.string.why_call, Manifest.permission.RECORD_AUDIO)
            a.refresh()
        }.show()
    }

    /** How to reach each other, also without coverage: planes, mountains and blackouts. */
    fun reach(how: Int) {
        if (how == Reach.DIRECT) return direct()
        val blue = how != Reach.ASK && how != Reach.NEVER
        if (blue && Build.VERSION.SDK_INT < 29) {
            a.toast(R.string.blue_old)
            return
        }
        wish = how
        val needs = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT)
            else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // older Androids file Bluetooth search under location
        if (blue && !needs.all { a.allowed(it) }) {
            a.ask(Allow.BLUE, R.string.why_blue, *needs)
            return
        }
        if (how != ONCE && how != MEET) a.prefs.edit().putInt("reach", how).commit()
        val r = Radio.on
        val now = how != Reach.AUTO || r == null || !r.linked // with coverage there is no hurry
        val adapter: BluetoothAdapter? = a.getSystemService(BluetoothManager::class.java).adapter
        if (blue && now && adapter != null && !adapter.isEnabled) a.startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), Bring.BLUE)
        if (r == null) return
        if (how == ONCE) r.nearby.only()
        else if (how == MEET) r.nearby.meet()
        else r.nearby.chosen()
        a.refresh()
    }

    /** Wi-Fi from phone to phone. */
    private fun direct() {
        if (Build.VERSION.SDK_INT < 29 || !a.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)) {
            a.toast(R.string.direct_none)
            return
        }
        wish = Reach.DIRECT
        val needs = Nearby.needs(Build.VERSION.SDK_INT)
        if (!needs.all { a.allowed(it) }) {
            a.ask(Allow.DIRECT, R.string.why_direct, *needs)
            return
        }
        a.prefs.edit().putInt("reach", Reach.DIRECT).commit()
        if (!a.getSystemService(WifiManager::class.java).isWifiEnabled) a.startActivity(Intent(Settings.Panel.ACTION_WIFI)) // no app may switch it on
        Radio.on?.nearby?.chosen()
        a.refresh()
    }

    private fun reachMenu() {
        val now = Radio.on?.nearby?.mode() ?: a.prefs.getInt("reach", Reach.ASK)
        val says = a.resources.getStringArray(R.array.reach)
        AlertDialog.Builder(a).setTitle(R.string.reach).setSingleChoiceItems(WAYS.map { says[it] }.toTypedArray(), WAYS.indexOf(now)) { d, i ->
            d.dismiss()
            reach(WAYS[i])
        }.show()
    }

    /** There is no coverage. The person decides once, and does not have to remember anything. */
    fun offer() {
        if (offer?.isShowing == true) return
        offer = AlertDialog.Builder(a).setTitle(R.string.no_cover).setMessage(R.string.reach_ask)
            .setPositiveButton(R.string.reach_always) { _, _ -> reach(Reach.AUTO) }
            .setNeutralButton(R.string.reach_once) { _, _ -> reach(ONCE) }
            .setNegativeButton(R.string.reach_no, null).show()
    }

    /** What the small signs above the faces mean. */
    private fun signs() {
        val all = LinearLayout(a)
        all.orientation = LinearLayout.VERTICAL
        all.setPadding(a.dp(24), a.dp(16), a.dp(24), 0)
        fun note(text: Int, size: Float): TextView {
            val t = a.plain(a.getString(text), size)
            t.setPadding(0, 0, 0, a.dp(10))
            all.addView(t)
            return t
        }
        for ((k, says) in a.resources.getStringArray(R.array.signs).take(Symbol.ALL).withIndex()) {
            if (k == Symbol.HUNGRY) { // from here on it is no longer about the phones
                val cut = View(a)
                cut.setBackgroundColor(0x33000000)
                val thin = LinearLayout.LayoutParams(Screen.FILL, a.dp(1))
                thin.setMargins(0, a.dp(16), 0, a.dp(16))
                all.addView(cut, thin)
                val care = note(R.string.care, 20f)
                care.typeface = Typeface.DEFAULT_BOLD
                care.setTextColor(0xFF1F1B24.toInt())
                note(R.string.care_help, 16f)
            }
            val sign = ImageView(a)
            sign.setImageBitmap(symbol(k))
            val t = a.plain(says, 16f)
            t.setPadding(a.dp(14), a.dp(8), 0, a.dp(8))
            val line = LinearLayout(a)
            line.gravity = Gravity.CENTER_VERTICAL
            line.addView(sign)
            line.addView(t)
            all.addView(line)
        }
        val grow = CheckBox(a)
        grow.setText(R.string.grow)
        grow.textSize = 16f
        grow.isChecked = a.prefs.getBoolean("grow", true)
        grow.setOnCheckedChangeListener { _, yes ->
            a.prefs.edit().putBoolean("grow", yes).apply()
            Radio.on?.let { for (c in it.camps) c.hearth.days.on(yes) }
            a.refresh()
        }
        all.addView(grow)
        note(R.string.grow_help, 14f)
        val v = ScrollView(a)
        v.addView(all)
        AlertDialog.Builder(a).setTitle(R.string.signs).setView(v).setPositiveButton(android.R.string.ok, null).show()
    }

    private fun symbol(k: Int): Bitmap {
        val half = a.dp(17).toFloat()
        val b = Bitmap.createBitmap(a.dp(34), a.dp(34), Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = FireView.CREAM
        c.drawCircle(half, half, half, p)
        p.color = (if (k <= Symbol.NOTE) 0xFFB3261E else 0xFF3A3640).toInt()
        Symbol.draw(c, p, k, half, half, a.dp(20).toFloat())
        return b
    }

    /** Tries the loudspeaker, the microphone and the codec, one after the other. */
    private fun sound() {
        val r = Radio.on
        if (r == null || r.recording || r.speaking != null) return
        if (!a.allowed(Manifest.permission.RECORD_AUDIO)) {
            a.ask(Allow.SOUND, R.string.why_sound, Manifest.permission.RECORD_AUDIO)
            return
        }
        a.volume.audible()
        val d = AlertDialog.Builder(a).setTitle(R.string.sound).setMessage(a.getString(R.string.sound_wait)).setCancelable(false).show()
        val phone = a.getSystemService(AudioManager::class.java)
        val volume = "${Build.MODEL} ${Build.VERSION.RELEASE} · volume ${Loud.get(a)}/${Loud.MOST}, phone ${phone.getStreamVolume(AudioManager.STREAM_MUSIC)}/${phone.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}"
        Thread({
            Loud.begin(r)
            val report = try {
                volume + " · " + Voice.check { a.runOnUiThread { d.setMessage(a.getString(R.string.sound_say)) } }
            } finally {
                Loud.end(r)
            }
            Log.i("lumbre", report)
            a.runOnUiThread {
                if (!a.isFinishing && !a.isDestroyed) {
                    d.dismiss()
                    val t = TextView(a)
                    t.text = a.getString(R.string.sound_done, report)
                    t.setTextIsSelectable(true)
                    t.setPadding(a.dp(24), a.dp(16), a.dp(24), 0)
                    AlertDialog.Builder(a).setTitle(R.string.sound).setView(t).setPositiveButton(android.R.string.ok, null).show()
                }
            }
        }, "sound").start()
    }

    /** Something in Android keeps messages from arriving. We say it once a week, until it is right or they say no more. */
    fun arrive() {
        val r = Radio.on
        val asked = a.prefs.getLong("asked.sleep", 0)
        val now = System.currentTimeMillis()
        if (asked == 0L) a.prefs.edit().putLong("asked.sleep", now - 6 * Keys.DAY).apply() // tomorrow, not on the first day
        val shut = a.prefs.getBoolean("shut", false) // it has just happened: that does not wait for a week
        if (r == null || r.hearth.me == 0 || r.recording || !shut && (asked == 0L || now - asked < 7 * Keys.DAY)) return
        a.prefs.edit().remove("shut").apply()
        if (!a.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            a.prefs.edit().putLong("asked.sleep", now).apply()
            AlertDialog.Builder(a).setMessage(R.string.notices_off).setNegativeButton(R.string.later, null)
                .setPositiveButton(R.string.allow) { _, _ -> a.noticeSettings() }.show()
        } else if (!sleepless()) asleep()
    }

    private fun sleepless() = a.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(a.packageName)

    /** Android's own question does not say what it is for. So we say it before. */
    private fun asleep() {
        if (sleepless()) {
            a.tell(R.string.sleep_done)
            return
        }
        a.prefs.edit().putLong("asked.sleep", System.currentTimeMillis()).apply()
        AlertDialog.Builder(a).setTitle(R.string.sleep_title).setMessage(R.string.battery_help).setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.allow) { _, _ -> a.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${a.packageName}"))) }.show()
    }

    companion object {
        private val WAYS = listOf(Reach.ASK, Reach.AUTO, Reach.ALWAYS, Reach.DIRECT, Reach.NEVER) // from top to bottom
        const val ONCE = -1 // ways to be reached that are not kept
        const val MEET = -2
    }
}
