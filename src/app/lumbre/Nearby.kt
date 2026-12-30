package app.lumbre

import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executor
import kotlin.math.max

/**
 * The others who are close by: on the same Wi-Fi, or within reach of Bluetooth. When it is worth looking for them is decided
 * in Reach. The doors open and close on "sender", the thread that writes to the network.
 */
class Nearby(private val radio: Radio, private val sender: Executor, private val heard: (ByteArray, Any?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val reach = Reach(SystemClock.elapsedRealtime())
    @Volatile private var lan: Lan? = null
    @Volatile private var blue: Blue? = null
    @Volatile private var blocked = false    // Bluetooth is off, or not allowed
    private lateinit var glancing: PowerManager.WakeLock
    private lateinit var multicast: WifiManager.MulticastLock
    private var pulses = 0                   // since somebody last looked
    private var turns = 0
    private var told = false                 // the notification, once for each time without coverage
    private var looked = 0L

    // ---------------------------------------------------------------- when

    fun begin() {
        glancing = radio.lock("lumbre:look")
        multicast = radio.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("lumbre")
        multicast.setReferenceCounted(false)
    }

    fun end() = multicast.release()

    /** Not a lift or a tunnel: we have been without a connection for a while. */
    fun lost() = reach.lost(SystemClock.elapsedRealtime())

    /** We are connected to the internet, or no longer. */
    fun link(yes: Boolean) {
        reach.link(yes, SystemClock.elapsedRealtime())
        if (yes) told = false
        lookIn(if (yes) Reach.STAY else Reach.CALM)
    }

    /** A pulse, every few minutes. "Missing": we are connected, and somebody who was here today says nothing. */
    fun beat(missing: Boolean) {
        refresh()
        if (missing && reach.peek(SystemClock.elapsedRealtime(), Radio.screen)) { // they may be near and without coverage
            // A phone that falls asleep would not switch Bluetooth off until it wakes, many minutes later.
            if (reach.blue(mode(), SystemClock.elapsedRealtime(), false)) glancing.acquire(Reach.PEEK + 3000)
            lookIn(Reach.PEEK)
        }
        openBlue()
        pulses++
    }

    /** The screen shows or hides Lumbre. */
    fun visible(yes: Boolean) {
        main.removeCallbacks(lookout)
        sender.execute {
            val b = blue
            if (b != null && b.open()) b.search(!yes)
        }
        if (!yes) {
            if (!lost()) multicast.release() // listening for Wi-Fi multicast costs battery
            return
        }
        multicast.acquire()
        openLan()
        main.postDelayed(lookout, 5000)
        pulses = 0
    }

    /** Android says nothing when this phone becomes a hotspot: its own network stays as it was. So we look, while somebody is looking at us. */
    private val lookout = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            if (Radio.on !== radio) return
            refresh()
            if (Radio.screen && (wifi() || blueCount() > 0)) radio.stillHere()
            if (Radio.screen) main.postDelayed(this, 5000)
        }
    }

    /** Looks again when that has had its time. */
    fun lookIn(ms: Long) {
        main.postDelayed({ look() }, ms + 500)
    }

    /** Coverage came or went a moment ago: is it time for Bluetooth, for Wi-Fi alone, or for a question? */
    private fun look() {
        if (Radio.on !== radio) return
        openBlue()
        val lost = lost()
        if (lost) multicast.acquire() // Wi-Fi without internet still joins those who are on it
        else {
            if (!Radio.screen) multicast.release()
            radio.notices.covered()
        }
        radio.changed()
        if (!lost || Radio.screen || Build.VERSION.SDK_INT < 29 || !apart()) return
        main.postDelayed({ offerBlue() }, 40_000) // a longer wait before disturbing somebody who is not looking
    }

    private fun offerBlue() {
        if (Radio.on !== radio || Radio.screen || !lost()) return
        val p = Vault.prefs(radio)
        val ask = mode() == Reach.ASK && radio.now() - p.getLong("reach.asked", 0) > Keys.DAY
        if (!ask && !blocked || blueCount() > 0 || told) return
        told = true
        if (ask) p.edit().putLong("reach.asked", radio.now()).apply()
        radio.notices.noCoverage(blocked)
    }

    // ---------------------------------------------------------------- what the person chooses

    /** What to do without coverage, as chosen in this phone. */
    fun mode(): Int {
        val p = Vault.prefs(radio)
        return p.getInt("reach", if (p.getBoolean("blue", false)) Reach.ALWAYS else Reach.ASK)
    }

    /** Should the screen ask now? */
    fun offer(sending: Boolean) = Build.VERSION.SDK_INT >= 29 && apart() && reach.ask(mode(), SystemClock.elapsedRealtime(), sending)

    /** Bluetooth is wanted, and Android does not let us. */
    fun blocked() = blocked && blue == null && (mode() == Reach.ALWAYS || lost())

    /** Only until there is coverage again. */
    fun only() {
        reach.once()
        openBlue()
    }

    /** Bluetooth for a few minutes, so that two phones can tell that they are together. */
    fun meet() {
        reach.meet(SystemClock.elapsedRealtime())
        openBlue()
        lookIn(Reach.TRY + 500)
    }

    /** Something of ours went out. If somebody does not get it, they may be near and without coverage. */
    fun wrote() {
        main.postDelayed({
            if (Radio.on === radio && radio.linked && radio.hearth.unanswered(radio.now() - 60_000)) {
                reach.look(SystemClock.elapsedRealtime(), Reach.TRY)
                openBlue()
                lookIn(Reach.TRY + 500)
            }
        }, 12_000)
    }

    // ---------------------------------------------------------------- who is there

    /** Are we on a Wi-Fi? */
    fun wifi() = lan?.open() == true

    fun blueOn() = blue != null

    fun blueCount() = blue?.count() ?: 0

    /** Could somebody reach us now without the internet? Then it is worth waking up. */
    fun reachable() = blue != null || lost() && wifi()

    fun near(device: Long): Boolean = near(radio.here, device)

    /** Is this phone next to us? */
    fun near(c: Camp, device: Long): Boolean {
        if (c.roads.near(device, radio.now())) return true
        refresh()
        return false
    }

    /** How a phone of the family can be reached now. */
    fun roads(device: Long): Int = roads(radio.here, device)

    private fun roads(c: Camp, device: Long): Int = c.roads.of(device, radio.now()) and (if (blueCount() > 0) 0.inv() else Roads.BLUE.inv())

    /** Somebody hears the family only through our Bluetooth. */
    private fun bridge() = radio.camps.any { c -> c.hearth.others().any { roads(c, it.device) and (Roads.BLUE or Roads.NET) == Roads.BLUE } }

    /** Is there anybody whom Bluetooth might bring closer? */
    private fun apart() = radio.camps.any { c -> c.hearth.me != 0 && c.hearth.others().any { roads(c, it.device) and (Roads.BLUE or Roads.WIFI) == 0 } }

    // ---------------------------------------------------------------- what comes and goes

    /** Over which road did this come? */
    fun road(from: Any?) = if (from === lan) Roads.WIFI else Roads.BLUE

    /** One of our keys has opened something that came from there. True if that is news: it is one of ours. */
    fun prove(from: Any?) = blue?.prove(from) == true

    /** To everybody who is near. Only from "sender". */
    fun send(sealed: ByteArray) {
        lan?.send(sealed)
        blue?.send(sealed, null)
    }

    /** On to the others by Bluetooth, but not back to where it came from. */
    fun passByBlue(sealed: ByteArray, from: Any?) {
        blue?.send(sealed, from)
    }

    /** On to those on the Wi-Fi, if it did not come from there. Only from "sender". */
    fun passByWifi(sealed: ByteArray, from: Any?) {
        val l = lan
        if (l != null && from !== l) l.send(sealed)
    }

    // ---------------------------------------------------------------- the doors

    /** A Wi-Fi or a hotspot that has just come up must not go unnoticed. */
    fun refresh() {
        val now = SystemClock.elapsedRealtime()
        if (now - looked < 4000) return
        looked = now
        sender.execute {
            if (lan?.stale() != false) {
                openLan()
                main.postDelayed({ radio.hello() }, 1000) // whoever is there will want to know
            }
        }
    }

    fun openLan() = sender.execute {
        val old = lan
        lan = null
        old?.close()
        try {
            lan = Lan { heard(it, lan) }
        } catch (e: IOException) {
            // No local network. The relay carries everything.
        }
        radio.changed()
    }

    /** Opens, reopens or closes Bluetooth, whatever the moment calls for. */
    fun openBlue() = sender.execute {
        val old = blue
        val wanted = Build.VERSION.SDK_INT >= 29 && reach.blue(mode(), SystemClock.elapsedRealtime(), bridge())
        if (!wanted) blocked = false
        // One name is called out and the others are only listened for. With several tribes they take turns, while nobody is here.
        val camps = radio.camps
        val turn = if (blueCount() > 0) turns else if (camps.size < 2) 0 else pulses
        turns = turn
        val names = ArrayList<UUID>()
        for (n in camps.indices) for (k in camps[(n + turn) % camps.size].hearth.ring()) names.add(k.beacon(max(Keys.today(), k.day)))
        if (if (old == null) !wanted else wanted && old.open() && old.names == names) return@execute
        blue = null
        old?.close()
        blocked = false
        if (wanted) try {
            blue = Blue(radio, names, { x, from -> heard(x, from) }, {
                for (c in camps) c.hearth.hello() // a phone came or went: compare messages
                radio.changed()
            }, !Radio.screen)
        } catch (e: Exception) {
            blocked = true
            Log.w("lumbre", "bluetooth", e) // off, or not allowed. The next beat tries again
        }
        radio.changed()
    }

    /** Only from "sender". */
    fun close() {
        lan?.close()
        blue?.close()
    }
}
