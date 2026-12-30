package app.lumbre

import android.Manifest
import android.app.AlarmManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioDeviceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateUtils
import android.util.Log
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer
import kotlin.math.max

/**
 * The radio itself: networks and sound. What is said, and to whom, is decided in Hearth. What shows outside the screen is in Notices.
 * At rest it only waits: it tells you when somebody speaks or writes, and stays silent.
 * It plays voices once you choose to listen, and goes back to rest after ten quiet minutes.
 */
class Radio : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val sender = worker()                   // all network writing
    private val speaker = worker()                  // one voice at a time
    private val ears = HashMap<Long, Ear>()         // what is being said, by message
    private val gate = Gate()
    @JvmField val notices = Notices(this)
    private lateinit var work: Handler              // the memory of the tribe, away from the screen
    @Volatile private var lan: Lan? = null
    @Volatile private var blue: Blue? = null
    @Volatile private var blocked = false           // Bluetooth is off, or not allowed
    private val reach = Reach(SystemClock.elapsedRealtime())
    private val relays: MutableMap<String, Relay> = ConcurrentHashMap() // one, or two while the family moves: see Server
    private val reached: MutableSet<String> = ConcurrentHashMap.newKeySet() // those that answer now
    private var network: Network? = null
    private lateinit var wake: PowerManager.WakeLock
    private lateinit var glancing: PowerManager.WakeLock
    private lateinit var multicast: WifiManager.MulticastLock
    private lateinit var networks: ConnectivityManager.NetworkCallback
    private val telling = AtomicBoolean()
    private var beats = 0
    @Volatile private var active = 0L               // when somebody last used the channel
    @Volatile private var hush = false              // stop the voice that is playing

    @Volatile @JvmField var linked = false
    @Volatile @JvmField var held = false
    @Volatile @JvmField var recording = false
    @Volatile @JvmField var listening = false
    @Volatile @JvmField var speaking: Ear? = null   // playing now
    @Volatile @JvmField var air: Ear? = null        // and coming in now
    @Volatile @JvmField var last: Item? = null      // the latest voice
    @Volatile private var lastIn: Camp? = null      // and in which tribe
    @JvmField val camps: MutableList<Camp> = CopyOnWriteArrayList() // the tribes on this phone, the oldest first
    @Volatile lateinit var here: Camp               // the one on the screen
    @Volatile lateinit var hearth: Hearth           // its memory
    @Volatile @JvmField var entries = 0             // how often somebody came in, or came back
    @Volatile @JvmField var entered = ""            // the last one
    @Volatile @JvmField var headset: Headset? = null

    // ---------------------------------------------------------------- life

    private fun lock(name: String): PowerManager.WakeLock {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, name)
        lock.setReferenceCounted(false)
        return lock
    }

    override fun onCreate() {
        notices.channels()
        if (!notices.stay() || !Vault.any(this)) { // Android would not let us start from the background, or there is no tribe
            stopSelf()
            return
        }
        val t = HandlerThread("hearth")
        t.start()
        work = Handler(t.looper)
        wake = lock("lumbre:voice")
        glancing = lock("lumbre:look")
        multicast = applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("lumbre")
        multicast.setReferenceCounted(false)
        on = this
        Loud.restore(this)
        adopt()
        val connections = getSystemService(ConnectivityManager::class.java)
        if (connections.activeNetwork == null) covered = false
        tune()
        networks = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                if (network != null && network != n) sender.execute { each { it.reconnect() } } // Wi-Fi to mobile, or back
                val back = network == null
                network = n
                sender.execute {
                    covered = true
                    each { it.network(true) }
                }
                openLan()
                if (back) beat()
            }

            override fun onLost(n: Network) {
                network = null // no coverage: hang up, and stop trying until Android finds some
                sender.execute {
                    covered = false
                    each { it.network(false) }
                }
                openLan()
            }
        }
        connections.registerDefaultNetworkCallback(networks, main)
        for (c in camps) for (circle in c.hearth.waiting()) notices.unread(c, circle, false) // after a restart they would be gone
        main.postDelayed({ look() }, Reach.CALM + 500)
        if (screen) visible(true)
        else beat()
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val a = i?.action ?: ""
        if (a == "stop") stop()
        else if (on === this) when (a) {
            "beat" -> beat()
            "listen" -> listen(true)
            "headsetOff" -> disarm()
            "rest" -> listen(false)
            "walk" -> walk(true)
            "unshare" -> unshare()
            "back", "longer" -> out()?.let { back(it.hearth.outings.outing(), a == "back") }
            else -> if (a.startsWith("listen@")) listen(camp(a.substring(7).toInt())) else adopt()
        }
        return if (on === this) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        if (on !== this) return
        disarm()
        on = null
        held = false
        for (c in camps) c.hearth.save()
        work.looper.quitSafely()
        getSystemService(AlarmManager::class.java).cancel(beatIntent())
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
        sender.execute {
            each { it.close() }
            relays.clear()
            lan?.close()
            blue?.close()
        }
        sender.shutdown()
        speaker.shutdownNow()
        getSystemService(LocationManager::class.java).removeUpdates(steps)
        multicast.release()
        changed()
    }

    override fun onBind(i: Intent?): IBinder? = null

    fun stop() {
        disarm()
        Vault.prefs(this).edit().putBoolean("off", true).apply()
        if (on === this) for (c in camps) c.hearth.bye()
        stopSelf()
    }

    /** Lights the tribes that are on this phone and not here yet. A new one comes to the screen. */
    private fun adopt() {
        var more = false
        for (id in Vault.camps(this)) {
            if (camp(id) != null) continue
            camps.add(Camp(this, id, Vault.load(this, id) ?: continue))
            more = true
        }
        if (!more) return
        go(camp(Vault.prefs(this).getInt("here", 0)) ?: camps[0])
        if (camps.size < 2) return
        tune()
        keys()
        for (one in camps) one.hearth.hello()
    }

    fun camp(id: Int): Camp? = camps.firstOrNull { it.id == id }

    /** To another tribe. We hear the one where we are, and those that we always want to hear. */
    fun go(c: Camp?) {
        if (c == null || this::here.isInitialized && c === here || recording) return
        disarm()
        here = c
        hearth = c.hearth
        Vault.prefs(this).edit().putInt("here", c.id).apply()
        ears()
        changed()
    }

    /** The others see an ear above us, each tribe only if we hear it. */
    fun ears() {
        for (c in camps) {
            val yes = listening && c.audible()
            if (c.hearth.ears == yes) continue
            c.hearth.ears = yes
            work.post { c.hearth.hello() }
        }
        if (listening) listen(true) // what was said there a moment ago
    }

    /** One tribe leaves this phone. False if it was the last one: then everything goes. */
    fun leave(c: Camp): Boolean {
        if (camps.size < 2) return false
        if (here === c) disarm()
        c.hearth.bye()
        c.hearth.forgotten = true
        camps.remove(c)
        if (here === c) go(camps[0])
        Vault.forget(this, c.id)
        notices.left(c)
        tune()
        keys()
        return true
    }

    /** Where we are out on an outing, or null. One at a time, in whatever tribe. */
    fun out(): Camp? = camps.firstOrNull { it.hearth.outings.outing() != null }

    // ---------------------------------------------------------------- an outing

    @Volatile var walking = false // Android tells us where we are
        private set

    private val steps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (l.hasAccuracy() && l.accuracy > 200) return
            wake.acquire(3000)
            out()?.let {
                it.hearth.outings.here(l.time, l.latitude, l.longitude)
                nearby(intArrayOf(Spot.millionths(l.latitude), Spot.millionths(l.longitude)))
            }
            main.post {
                if (on === this@Radio) {
                    walk(false) // it may have lasted too long
                    worry()
                }
            }
        }

        override fun onProviderEnabled(p: String) {}

        override fun onProviderDisabled(p: String) {}

        @Deprecated("Android up to 9 still calls it")
        override fun onStatusChanged(p: String?, s: Int, b: Bundle?) {
        }
    }

    private val passed = HashSet<String>() // what we have said on this outing
    private var passing = 0L
    private var lately: IntArray? = null // where we were last, on that same outing
    private val found = Runnable { work.post { arrived() } }

    /** What is around us has just come from the web. It says nothing on another outing, which does not know yet where it is. */
    @Synchronized
    private fun arrived() {
        val at = lately
        if (at != null && passing == out()?.hearth?.outings?.outing()?.id) nearby(at)
    }

    /** Water, a hut, a pass or a peak that we come close to: each is said once on an outing. */
    @Synchronized
    fun nearby(at: IntArray) {
        val c = out() ?: return
        val i = c.hearth.outings.outing() ?: return
        lately = at
        if (passing != i.id) passed.clear()
        passing = i.id
        val some = Spot.near(Spots.of(this).around(listOf(at), Spot.CLOSE, found), at, Spot.CLOSE)
        some.removeIf { !passed.add(it.id()) }
        if (some.isEmpty()) return
        notices.near(c, some, at)
    }

    /** Follows us only while we are on an outing, and only by satellite, which needs no coverage. "Seen": the person is looking, so Android lets us. */
    private fun walk(seen: Boolean) {
        headset?.check()
        val want = out() != null && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (want == walking && !(want && seen)) return
        walking = want
        val lm = getSystemService(LocationManager::class.java)
        lm.removeUpdates(steps)
        if (!notices.stay() && want) { // after a restart Android waits until Lumbre is opened
            walking = false
            notices.stay()
        }
        if (walking) try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, PACE, 0f, steps, work.looper)
        } catch (e: RuntimeException) {
            walking = false
            Log.w("lumbre", "location", e) // no satellites in this device
        }
    }

    private fun quietOuting() {
        notices.home()
        walk(false)
    }

    fun back(i: Item?, over: Boolean) {
        val o = out()?.hearth?.outings ?: return
        val due = o.walk(i!!).due
        o.back(i, if (over) due else max(now(), due) + 60 * 60_000, over)
        quietOuting()
        changed()
    }

    /** Perhaps it went to the wrong person. So what they already have goes away too. */
    fun unshare() {
        out()?.hearth?.let { h -> h.outings.outing()?.let { h.delete(it) } }
        quietOuting()
        notices.stay()
        changed()
    }

    /** Who sees where we are now, or null if nobody does. */
    fun watchers(): String? {
        val c = out() ?: return null
        val i = c.hearth.outings.outing() ?: return null
        return i.list.filter { it != c.hearth.me }.joinToString(", ") { c.called(it) }
    }

    /** The one who is out may have no coverage, or no battery. So it is our phone that looks at the clock. */
    private fun worry() {
        for (c in camps) for (i in c.hearth.outings.late(notices.canWarn())) notices.late(c, i)
    }

    // ---------------------------------------------------------------- staying reachable

    /** A light pulse every few minutes. Between pulses the phone is free to sleep. */
    private fun beat() {
        wake.acquire(3000)
        sender.execute { // new day, new meeting point
            val same = Keys.today() == topicsDay
            each { if (same) it.beat() else it.reconnect() }
        }
        if (beats % 3 == 0) for (c in camps) if (c.mute == 0L && silent(c)) c.glance = SystemClock.elapsedRealtime() + 40_000 // the others may be waiting in the spare place
        tune()
        refreshLan()
        val lost = reach.lost(SystemClock.elapsedRealtime())
        if (linked && silent() && reach.peek(SystemClock.elapsedRealtime(), screen)) { // they may be near and without coverage
            // A phone that falls asleep would not switch Bluetooth off until it wakes, many minutes later.
            if (reach.blue(mode(), SystemClock.elapsedRealtime(), false)) glancing.acquire(Reach.PEEK + 3000)
            main.postDelayed({ look() }, Reach.PEEK + 500)
        }
        openBlue()
        Updates.watch(this)
        changed()
        val heard = linked || blueCount() > 0 || (screen || lost) && near() // is there anybody to talk to?
        if (beats++ % 3 == 0 && heard) hello()
        // Each return to the screen resets beats. It need not scan all the recordings again.
        val now = SystemClock.elapsedRealtime()
        for (c in camps) if (now >= c.nextCleanup) {
            c.nextCleanup = now + 300 * BEAT
            work.post { c.hearth.daily() }
        }
        rest()
        walk(false)
        worry()
        Plugin.beat(this)
        // Without coverage or Bluetooth there is no reason to wake the phone: Android calls us when the network is back.
        val reachable = network != null || blue != null || lost && near()
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(if (reachable) AlarmManager.ELAPSED_REALTIME_WAKEUP else AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + (if (reachable) BEAT else 30 * 60_000), beatIntent())
    }

    /** After ten quiet minutes we go back to waiting in silence. */
    private fun rest() {
        if (listening && !recording && speaking == null && SystemClock.elapsedRealtime() - active > QUIET) listen(false)
    }

    private fun hello() {
        for (c in camps) work.post { c.hearth.hello() }
    }

    /** Is somebody missing who was here today? Phones greet each other every twelve minutes. */
    private fun silent(): Boolean = camps.any { silent(it) }

    private fun silent(c: Camp): Boolean = c.hearth.others().any { now() - it.heard > 17 * 60_000 && now() - it.heard < 12 * 3_600_000L }

    private fun beatIntent() = notices.service(2, "beat")

    /** Called when the screen shows or hides the app. */
    fun visible(yes: Boolean) {
        main.removeCallbacks(lookout)
        sender.execute {
            val b = blue
            if (b != null && b.open()) b.search(!yes)
        }
        if (!yes) {
            if (!reach.lost(SystemClock.elapsedRealtime())) multicast.release() // listening for Wi-Fi multicast costs battery
            return
        }
        multicast.acquire()
        openLan()
        main.postDelayed(lookout, 5000)
        beats = 0
        beat()
        sender.execute { each { it.hurry() } }
        main.postDelayed({ // a dead line shows up as an unanswered pulse
            if (on === this) sender.execute { each { it.beat() } }
        }, 6000) // Relay allows five seconds for the answer
    }

    private var covered = true // is there any network? Only for "sender"

    private inline fun each(what: (Relay) -> Unit) {
        for (r in relays.values) what(r)
    }

    private inline fun each(c: Camp, what: (Relay) -> Unit) {
        for ((place, r) in relays) if (c.meets(place)) what(r)
    }

    /** Connects where the family meets now, and hangs up everywhere else. */
    fun tune() = sender.execute {
        if (on !== this) return@execute
        val wanted = LinkedHashSet<String>()
        val now = SystemClock.elapsedRealtime()
        for (c in camps) {
            val s = c.hearth.server()
            wanted.addAll(s.places())
            if (s.spare().isNotEmpty() && covered && (c.mute > 0 && now - c.mute > 3 * 60_000 || now < c.glance)) wanted.add(s.spare())
        }
        for (place in ArrayList(relays.keys)) if (place !in wanted) {
            relays.remove(place)?.close()
            answers(place, false)
        }
        for (place in wanted) if (!relays.containsKey(place)) connect(place)
    }

    private fun connect(place: String) {
        var r: Relay? = null
        val relay = Relay(place, { topics(place) }, { hear(it, r) }, { up -> sender.execute { if (relays[place] === r) answers(place, up) } })
        r = relay
        relays[place] = relay
        if (!covered) relay.network(false)
    }

    /** A server answers, or no longer does. We are connected while any of them does. */
    private fun answers(place: String, up: Boolean) {
        val before = reached.isNotEmpty()
        if (up) reached.add(place)
        else reached.remove(place)
        val after = reached.isNotEmpty()
        val now = SystemClock.elapsedRealtime()
        for (c in camps) {
            c.hearth.online = reached.any { c.meets(it) }
            if (c.hearth.server().places().any { it in reached }) c.mute = 0
            else if (c.mute == 0L) {
                c.mute = now
                main.postDelayed({ tune() }, 3 * 60_000 + 500)
            }
        }
        if (before != after) {
            linked = after
            reach.link(after, now)
            if (!after) wake.acquire(Reach.CALM + 3000)
            else told = false
            main.postDelayed({ look() }, (if (after) Reach.STAY else Reach.CALM) + 500)
        }
        if (up) for (c in camps) if (c.meets(place)) {
            c.hearth.reached(place)
            c.hearth.hello()
        }
        changed()
    }

    /** Moves the family, once the new place has answered. */
    fun move(place: String, told: Consumer<Boolean>) = Thread({
        val up = CountDownLatch(1)
        val c = here
        val r = Relay(place, { topics(c) }, { }, { yes -> if (yes) up.countDown() })
        val works = try {
            up.await(20, TimeUnit.SECONDS)
        } catch (e: InterruptedException) {
            false
        }
        r.close()
        if (works) c.hearth.move(place)
        main.post { told.accept(works) }
    }, "move").start()

    private fun openLan() = sender.execute {
        val old = lan
        lan = null
        old?.close()
        try {
            lan = Lan { hear(it, lan) }
        } catch (e: IOException) {
            // No local network. The relay carries everything.
        }
        changed()
    }

    private var turns = 0

    /** Opens, reopens or closes Bluetooth, whatever the moment calls for. */
    fun openBlue() = sender.execute {
        val old = blue
        val wanted = Build.VERSION.SDK_INT >= 29 && reach.blue(mode(), SystemClock.elapsedRealtime(), bridge())
        if (!wanted) blocked = false
        // One name is called out and the others are only listened for. With several tribes they take turns, while nobody is here.
        val turn = if (blueCount() > 0) turns else if (camps.size < 2) 0 else beats
        turns = turn
        val names = ArrayList<UUID>()
        for (n in camps.indices) for (k in camps[(n + turn) % camps.size].hearth.ring()) names.add(k.beacon(max(Keys.today(), k.day)))
        if (if (old == null) !wanted else wanted && old.open() && old.names == names) return@execute
        blue = null
        old?.close()
        blocked = false
        if (wanted) try {
            blue = Blue(this, names, { x, from -> hear(x, from) }, {
                for (c in camps) c.hearth.hello() // a phone came or went: compare messages
                changed()
            }, !screen)
        } catch (e: Exception) {
            blocked = true
            Log.w("lumbre", "bluetooth", e) // off, or not allowed. The next beat tries again
        }
        changed()
    }

    /** What to do without coverage, as chosen in this phone. */
    fun mode(): Int {
        val p = Vault.prefs(this)
        return p.getInt("reach", if (p.getBoolean("blue", false)) Reach.ALWAYS else Reach.ASK)
    }

    /** Somebody hears the family only through our Bluetooth. */
    private fun bridge() = camps.any { c -> c.hearth.others().any { roads(c, it.device) and (Roads.BLUE or Roads.NET) == Roads.BLUE } }

    /** Is there anybody whom Bluetooth might bring closer? */
    private fun apart() = camps.any { c -> c.hearth.me != 0 && c.hearth.others().any { roads(c, it.device) and (Roads.BLUE or Roads.WIFI) == 0 } }

    /** Coverage came or went a moment ago: is it time for Bluetooth, for Wi-Fi alone, or for a question? */
    private fun look() {
        if (on !== this) return
        openBlue()
        val lost = reach.lost(SystemClock.elapsedRealtime())
        if (lost) multicast.acquire() // Wi-Fi without internet still joins those who are on it
        else {
            if (!screen) multicast.release()
            notices.covered()
        }
        changed()
        if (!lost || screen || Build.VERSION.SDK_INT < 29 || !apart()) return
        main.postDelayed({ offerBlue() }, 40_000) // a longer wait before disturbing somebody who is not looking
    }

    private var told = false // the notification, once for each time without coverage

    private fun offerBlue() {
        if (on !== this || screen || !reach.lost(SystemClock.elapsedRealtime())) return
        val p = Vault.prefs(this)
        val ask = mode() == Reach.ASK && now() - p.getLong("reach.asked", 0) > Keys.DAY
        if (!ask && !blocked || blueCount() > 0 || told) return
        told = true
        if (ask) p.edit().putLong("reach.asked", now()).apply()
        notices.noCoverage(blocked)
    }

    /** Should the screen ask now? */
    fun offer(sending: Boolean) = Build.VERSION.SDK_INT >= 29 && apart() && reach.ask(mode(), SystemClock.elapsedRealtime(), sending)

    /** Bluetooth is wanted, and Android does not let us. */
    fun blocked() = blocked && blue == null && (mode() == Reach.ALWAYS || reach.lost(SystemClock.elapsedRealtime()))

    fun only() {
        reach.once()
        openBlue()
    }

    /** Bluetooth for a few minutes, so that two phones can tell that they are together. */
    fun meet() {
        reach.meet(SystemClock.elapsedRealtime())
        openBlue()
        main.postDelayed({ look() }, Reach.TRY + 1000)
    }

    fun near(device: Long): Boolean = near(here, device)

    fun near(c: Camp, device: Long): Boolean {
        if (c.roads.near(device, now())) return true
        refreshLan()
        return false
    }

    private var looked = 0L

    /** A Wi-Fi or a hotspot that has just come up must not go unnoticed. */
    private fun refreshLan() {
        val now = SystemClock.elapsedRealtime()
        if (now - looked < 4000) return
        looked = now
        sender.execute {
            if (lan?.stale() != false) {
                openLan()
                main.postDelayed({ hello() }, 1000) // whoever is there will want to know
            }
        }
    }

    /** Android says nothing when this phone becomes a hotspot: its own network stays as it was. So we look, while somebody is looking at us. */
    private val lookout = object : Runnable {
        override fun run() {
            main.removeCallbacks(this)
            if (on !== this@Radio) return
            refreshLan()
            if (screen && (near() || blueCount() > 0)) for (c in camps) work.post { c.hearth.here() }
            if (screen) main.postDelayed(this, 5000)
        }
    }

    /** Something of ours went out. If somebody does not get it, they may be near and without coverage. */
    fun wrote() {
        main.postDelayed({
            if (on === this && linked && hearth.unanswered(now() - 60_000)) {
                reach.look(SystemClock.elapsedRealtime(), Reach.TRY)
                openBlue()
                main.postDelayed({ look() }, Reach.TRY + 1000)
            }
        }, 12_000)
    }

    fun blueOn() = blue != null

    fun blueCount() = blue?.count() ?: 0

    /** How a phone of the family can be reached now. */
    fun roads(device: Long): Int = roads(here, device)

    private fun roads(c: Camp, device: Long): Int = c.roads.of(device, now()) and (if (blueCount() > 0) 0.inv() else Roads.BLUE.inv())

    fun near(): Boolean = lan?.open() == true

    @Volatile private var topicsDay = Keys.today()

    /** What our tribes that meet there listen to. One connection carries them all. */
    private fun topics(place: String): List<String> = camps.filter { it.meets(place) }.flatMap { topics(it) }

    private fun topics(c: Camp): List<String> {
        val t = ArrayList<String>()
        val today = Keys.today()
        topicsDay = today
        for (d in today - 1..today + 1) for (k in c.hearth.ring()) if (d >= k.day) t.add(k.topic(d))
        val now = c.hearth.ring()[0]
        for (m in c.follows) t.add(now.topic(max(today, now.day), m))
        return t
    }

    // ---------------------------------------------------------------- talking

    fun arm(trip: Item, device: AudioDeviceInfo?): Boolean {
        if (!screen || recording || headset != null || on !== this || device == null) return false
        val h = Headset(this, trip, device)
        headset = h
        try {
            if (!notices.stay()) h.close()
            else h.start()
        } catch (e: RuntimeException) {
            h.close()
        }
        changed()
        return headset === h
    }

    private fun disarm() {
        headset?.close()
    }

    fun headsetChanged() {
        if (on !== this) return
        if (!notices.stay()) disarm()
        changed()
    }

    /** Talks to some people, or to everybody if none is named, for as long as the button is held. It also opens our ears. */
    fun talk(yes: Boolean, to: Set<Int>) {
        val h = headset
        if (h != null && h.live()) {
            if (yes) h.finish()
            return
        }
        if (yes && hearth.me == 0) return
        val hearth = hearth // also if we go elsewhere meanwhile
        held = yes
        if (!yes || recording) return
        recording = true
        listen(true)
        Thread({
            while (held) if (!speak(hearth, to)) break // again, if the button was pressed anew while the last words were going out
            active = SystemClock.elapsedRealtime()
            held = false
            recording = false
            changed()
        }, "mic").start()
        changed()
    }

    /** One message, for as long as the button is held. False if there was none. */
    private fun speak(hearth: Hearth, to: Set<Int>): Boolean {
        Squelch.talk(Loud.get(this), null) // before the microphone opens
        if (!held) return false
        val i = hearth.speak(to) ?: return false
        val stream = Keys.random(16)
        var n = 0
        val limit = SystemClock.elapsedRealtime() + 60_000
        try {
            Voice.record({ held && SystemClock.elapsedRealtime() < limit }, { hearth.piece(i, n++, it, stream) })
            if (SystemClock.elapsedRealtime() >= limit) held = false
        } catch (e: Exception) {
            Log.w("lumbre", "microphone", e)
            held = false
        }
        hearth.over(i, n, stream)
        return true
    }

    // ---------------------------------------------------------------- the air

    fun now() = System.currentTimeMillis()

    fun later(r: Runnable, ms: Long) {
        work.postDelayed({
            try {
                r.run()
            } catch (e: RuntimeException) {
                Log.w("lumbre", "work", e) // better one thing undone than the whole radio gone
            }
        }, ms)
    }

    fun keys() {
        sender.execute { each { it.reconnect() } } // to listen at the new meeting points
        openBlue()
    }

    fun send(c: Camp, p: Packet, stream: ByteArray, seq: Int, k: Keys) {
        refreshLan()
        if (p.time / Keys.DAY < k.day) return // this phone's clock is wrong
        sender.execute {
            val sealed = k.seal(p, stream, seq)
            val day = (p.time / Keys.DAY).toInt()
            if (p.big() && !p.near) each(c) { it.send(k.topic(day, p.voice), sealed) } // photos and videos take one road only
            else {
                lan?.send(sealed)
                blue?.send(sealed, null)
                if (!p.big() && p.type != Packet.HERE) each(c) { it.send(k.topic(day), sealed) }
            }
        }
    }

    private fun hear(sealed: ByteArray, from: Any?) {
        try {
            take(sealed, from)
        } catch (e: RuntimeException) {
            Log.w("lumbre", "strange packet", e) // whatever they send us, we go on
        }
    }

    /** A packet that one of our keys opens. */
    private class Opened(val camp: Camp, val key: Keys, val packet: Packet)

    private fun open(sealed: ByteArray): Opened? {
        for (c in camps) for (k in c.hearth.ring()) k.open(sealed, now())?.let { return Opened(c, k, it) }
        return null
    }

    private fun take(sealed: ByteArray, from: Any?) {
        val it = synchronized(gate) {
            if (on !== this) return
            val o = open(sealed) ?: return
            val c = o.camp
            val p = o.packet
            val stream = p.stream!!
            if (p.member == c.hearth.peers.me) return
            if (blue?.prove(from) == true) changed()
            val far = from is Relay
            if (p.type == Packet.HERE) {
                if (!far && gate.fresh(stream, p.seq, now())) present(c, p.member)
                return
            }
            // Versions up to 1.29 do not say it. But nobody else has the key of a door, so nobody has passed this on.
            if (!far && o.key.epoch == 0) present(c, p.member)
            val road = if (far) Roads.NET else if (from === lan) Roads.WIFI else Roads.BLUE // counts even if another road was quicker
            if (!p.big() && p.type != Packet.BYE && c.roads.heard(p.member, road, now())) changed()
            if (!gate.fresh(stream, p.seq, now())) return
            wake.acquire(3000)
            passOn(c, sealed, p, o.key, from)
            o
        }
        if (it.packet.day == Keys.today()) it.camp.hearth.advance(it.packet.day)
        it.camp.hearth.hear(it.packet, it.key)
    }

    /** This phone is next to us. */
    private fun present(c: Camp, device: Long) {
        work.post { c.hearth.days.seen(device) } // not under the lock of the gate
        if (c.roads.here(device, now())) changed()
    }

    /** Every phone is a bridge: from the internet to Bluetooth, from Bluetooth to more Bluetooth, and back. */
    private fun passOn(c: Camp, sealed: ByteArray, p: Packet, key: Keys, from: Any?) {
        if (!(p.big() && from is Relay)) blue?.send(sealed, from)
        if (!p.offline || p.big() || from is Relay) return
        sender.execute {
            val l = lan
            if (l != null && from !== l) l.send(sealed)
            each(c) { it.send(key.topic(p.day), sealed) }
        }
    }

    // ---------------------------------------------------------------- what Hearth tells us

    fun roomy() = linked && !getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    fun follow(c: Camp, media: ByteArray, yes: Boolean) {
        c.follows.removeIf { it.contentEquals(media) }
        if (yes) c.follows.add(media)
        val k = c.hearth.ring()[0]
        sender.execute { each(c) { it.follow(k.topic(max(Keys.today(), k.day), media), yes) } }
    }

    fun arrived(c: Camp, i: Item) {
        if (!i.fresh) return
        if (i.kind == Item.VOICE && now() - i.time < FRESH) ear(c, i)
        else notices.announce(c, i, true) // also a voice that comes late
    }

    private fun earOf(i: Item) = synchronized(ears) { ears[i.id] }

    fun piece(c: Camp, i: Item, n: Int, audio: ByteArray) {
        if (i.author == c.hearth.me || now() - i.time > FRESH + 60_000) return // an old recording being completed
        val e = earOf(i) ?: return
        active = SystemClock.elapsedRealtime()
        e.offer(n, audio)
    }

    fun over(c: Camp, i: Item) {
        val e = earOf(i) ?: return
        e.over(i.length)
        if (!e.queued) notices.announce(c, i, false) // it rang when it began. Now it waits like any other message
    }

    /** Somebody opens the channel to us. */
    private fun ear(c: Camp, i: Item) {
        rest() // the pulse may be late: a voice after a long silence must not burst out
        val e = Ear(i)
        e.camp = c
        synchronized(ears) {
            ears.values.removeIf { it.age() > FRESH }
            if (ears.size > 15) return
            ears[i.id] = e
        }
        air = e
        last = i
        lastIn = c
        active = SystemClock.elapsedRealtime()
        if (listening && c.audible()) play(e, true)
        else {
            if (!screen) notices.ring(c, i, FRESH)
            main.postDelayed({ if (!e.queued) notices.unread(c, i.circle(), false) }, FRESH) // if the end of it never comes
        }
        changed()
    }

    fun news(c: Camp, what: Int, p: Tribe.Person) {
        if (what == Hearth.JOINED || what == Hearth.MOVED) {
            entered = p.name
            entries++
        }
        if (what == Hearth.WELCOME) Vault.prefs(this).edit().putString("name", p.name).putInt("animal", p.animal).apply()
        notices.news(c, what, p)
        changed()
    }

    fun called(person: Int): String = here.called(person)

    /** Who speaks into it. In another tribe than ours, also which one. */
    fun called(e: Ear): String {
        val c = e.camp as Camp?
        val who = e.item!!.author
        return if (c == null || c === here) called(who) else c.title(c.called(who))
    }

    /** Is it our own voice? */
    fun ours(e: Ear) = e.item!!.author == (e.camp as Camp? ?: here).hearth.me

    fun removed(c: Camp, i: Item) {
        synchronized(ears) { ears.remove(i.id) }
        if (last === i) last = null
        if (air?.item === i) air = null
        Pictures.SMALL.remove(i.id)
        notices.removed(c, i)
    }

    // ---------------------------------------------------------------- listening

    /** Somebody speaks there, and we want to hear it. */
    fun listen(c: Camp?) {
        if (c == null) return
        go(c)
        if (!c.audible()) c.hear(Camp.HERE)
        listen(true)
    }

    /** Opens our ears, and plays what was said in the last two minutes. Or closes them, at once. */
    fun listen(yes: Boolean) {
        active = SystemClock.elapsedRealtime()
        hush = !yes
        if (yes) {
            notices.answered()
            val waiting = synchronized(ears) { ArrayList(ears.values) }
            for (e in waiting) if (!e.queued && e.age() < FRESH && (e.camp as Camp).audible()) play(e, true)
        }
        if (listening != yes) {
            listening = yes
            notices.stay()
            for (c in camps) c.hearth.ears = yes && c.audible()
            hello() // the others see an ear above us
        }
        changed()
    }

    /** Do we hear the tribe on the screen? */
    fun sounding() = listening && here.audible()

    /** The person speaking at this moment, heard or not. */
    fun air(): Ear? = air?.takeIf { it.live() }

    /** Queues a voice. If two people speak at once, the second plays right after the first. */
    private fun play(ear: Ear, incoming: Boolean) {
        ear.queued = true
        speaker.execute { sound(ear, incoming) }
    }

    private fun sound(ear: Ear, incoming: Boolean) {
        val i = ear.item!!
        try {
            while (recording) Thread.sleep(50)
            if (hush || i.withdrawn) return
            wake.acquire(90_000)
            speaking = ear
            changed()
            Loud.begin(this)
            try {
                Voice.play(ear, incoming, { recording }, { hush || i.withdrawn })
                val c = ear.camp as Camp?
                if (!hush && c != null) {
                    c.hearth.listened(i)
                    notices.announce(c, i, false)
                }
            } finally {
                Loud.end(this)
            }
        } catch (e: InterruptedException) {
            return
        } catch (e: Exception) {
            Log.w("lumbre", "loudspeaker", e)
        } finally {
            speaking = null
            active = SystemClock.elapsedRealtime()
            synchronized(ears) { ears.values.remove(ear) }
            wake.acquire(1000)
            changed()
        }
    }

    fun invitation(person: Int): ByteArray = hearth.invite(person).toBytes()

    /** Plays a recording from the last month. */
    fun play(i: Item): Unit = play(here, i)

    private fun play(c: Camp, i: Item) {
        if (speaking != null || recording) return
        hush = false
        val e = Ear(i)
        e.camp = c
        speaker.execute {
            for (n in 0 until i.length) c.hearth.sound(i, n)?.let { e.offer(n, it) }
            e.over(i.length)
            play(e, false)
        }
    }

    /** Two short notes, to choose the volume. */
    fun taste() {
        if (speaking != null || recording) return
        speaker.execute {
            Loud.begin(this)
            try {
                Voice.notes()
            } catch (e: IOException) {
                Log.w("lumbre", "loudspeaker", e)
            } catch (e: InterruptedException) {
                Log.w("lumbre", "loudspeaker", e)
            } finally {
                Loud.end(this)
            }
        }
    }

    fun replay() {
        val c = lastIn
        val i = last
        if (c != null && i != null) play(c, i)
    }

    fun changed() {
        if (telling.getAndSet(true)) return // many changes at once are painted once
        main.post {
            telling.set(false)
            headset?.check()
            watcher?.run()
        }
    }

    companion object {
        private const val BEAT = 4 * 60_000L
        private const val QUIET = 10 * 60_000L
        private const val FRESH = 2 * 60_000L
        private const val PACE = 5 * 60_000L

        @Volatile @JvmField var on: Radio? = null         // the running radio, or null
        @Volatile @JvmField var watcher: Runnable? = null // the screen, told on the main thread when something changes
        @Volatile @JvmField var screen = false            // is the app on the screen?
        @Volatile @JvmField var reading = ""              // the conversation that somebody has before their eyes

        @JvmStatic
        fun start(c: Context) {
            Vault.prefs(c).edit().putBoolean("off", false).apply()
            c.startForegroundService(Intent(c, Radio::class.java))
        }

        /** From the screen: Android only follows somebody who has just asked for it. */
        @JvmStatic
        fun walk(c: Context) {
            c.startForegroundService(Intent(c, Radio::class.java).setAction("walk"))
        }

        /** The hour, and the day if it is not today. */
        @JvmStatic
        fun moment(c: Context, time: Long): String = DateUtils.formatDateTime(c, time,
            DateUtils.FORMAT_SHOW_TIME or (if (DateUtils.isToday(time)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_ALL))

        @JvmStatic
        fun place(c: Camp, circle: Long) = "${c.id} $circle"

        /** One background thread that quietly ignores work after it has been shut down. */
        private fun worker(): ExecutorService = ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, LinkedBlockingQueue(), ThreadPoolExecutor.DiscardPolicy())
    }
}
