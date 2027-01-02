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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max

/**
 * The radio itself: networks and sound. What is said, and to whom, is decided in Hearth. What shows outside the screen is in Notices.
 * At rest it only waits: it tells you when somebody speaks or writes, and stays silent.
 * It plays voices once you choose to listen, and goes back to rest after ten quiet minutes.
 */
class Radio : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val sender = worker()                   // all network writing
    @JvmField val relays = Relays(this, sender, { sealed, from -> hear(sealed, from) }, { yes -> link(yes) })
    @JvmField val nearby = Nearby(this, sender, { sealed, from -> hear(sealed, from) })
    private val speaker = worker()                  // one voice at a time
    private val ears = HashMap<Long, Ear>()         // what is being said, by message
    private val gate = Gate()
    @JvmField val notices = Notices(this)
    val phone by lazy { Phone(this) }
    private lateinit var work: Handler              // the memory of the tribe, away from the screen
    private var network: Network? = null
    private lateinit var wake: PowerManager.WakeLock
    private lateinit var gap: PowerManager.WakeLock // while we see whether the connection comes back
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

    internal fun lock(name: String): PowerManager.WakeLock {
        val lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, name)
        lock.setReferenceCounted(false)
        return lock
    }

    override fun onCreate() {
        notices.channels()
        if (!notices.stay() || !Vault.any(this)) { // Android would not let us start from the background, or there is no tribe
            if (Vault.any(this) && !Vault.prefs(this).getBoolean("off", false)) notices.shut()
            stopSelf()
            return
        }
        val t = HandlerThread("hearth")
        t.start()
        work = Handler(t.looper)
        wake = lock("lumbre:voice")
        gap = lock("lumbre:gap")
        Spent.begin(this)
        nearby.begin()
        on = this
        notices.shut(false)
        Loud.restore(this)
        val connections = getSystemService(ConnectivityManager::class.java)
        if (connections.activeNetwork == null) relays.network(false) // before the tribes ask for their places
        adopt()
        relays.tune()
        networks = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) {
                if (network != null && network != n) relays.reconnect() // Wi-Fi to mobile, or back
                val back = network == null
                network = n
                relays.network(true)
                nearby.openLan()
                phone.moved()
                if (back) beat()
            }

            override fun onLost(n: Network) {
                network = null // no coverage: hang up, and stop trying until Android finds some
                relays.network(false)
                nearby.openLan()
            }
        }
        connections.registerDefaultNetworkCallback(networks, main)
        for (c in camps) for (circle in c.hearth.waiting()) notices.unread(c, circle, false) // after a restart they would be gone
        nearby.lookIn(Reach.CALM)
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
        phone.close()
        on = null
        held = false
        for (c in camps) c.hearth.save()
        work.looper.quitSafely()
        getSystemService(AlarmManager::class.java).cancel(beatIntent())
        getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(networks)
        sender.execute {
            relays.close()
            nearby.close()
        }
        sender.shutdown()
        speaker.shutdownNow()
        getSystemService(LocationManager::class.java).removeUpdates(steps)
        nearby.closeDirect()
        nearby.end()
        if (gap.isHeld) gap.release()
        meter.run(Meter.While.LINKED, false, SystemClock.elapsedRealtime())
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
        relays.tune()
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
        nearby.openDirect(screen)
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
        phone.people()
        if (here === c) go(camps[0])
        Vault.forget(this, c.id)
        notices.left(c)
        relays.tune()
        keys()
        return true
    }

    /** Where we are out on an outing, or null. One at a time, in whatever tribe. */
    fun out(): Camp? = camps.firstOrNull { it.hearth.outings.outing() != null }

    // ---------------------------------------------------------------- an outing

    @Volatile var walking = false // Android tells us where we are
        private set

    @Volatile private var pace = PACE    // how often we look
    private var marking = 0L             // on which outing
    private var marked = 0L              // and when its next point is due
    private var stood: IntArray? = null  // where we were last. Only from the main thread

    private val steps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (l.hasAccuracy() && l.accuracy > 200) return
            wake.acquire(3000)
            out()?.let {
                val trip = it.hearth.outings.outing()?.id ?: 0L
                val next = Route.next(if (trip == marking) marked else 0, l.time, pace < PACE)
                if (next > 0) {
                    marking = trip
                    marked = next
                    it.hearth.outings.here(l.time, l.latitude, l.longitude)
                }
                nearby(intArrayOf(Spot.millionths(l.latitude), Spot.millionths(l.longitude)))
            }
            main.post {
                if (on === this@Radio) {
                    walk(false) // it may have lasted too long
                    waits(intArrayOf(Spot.millionths(l.latitude), Spot.millionths(l.longitude)), if (l.hasAccuracy()) l.accuracy.toInt() else 0)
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

    /** Messages that wait where we are, in any of our tribes. The nearer the next one is, the more often we look. */
    private fun waits(at: IntArray, wrong: Int) {
        if (!walking) return
        for (c in camps) for (i in c.hearth.pins.reached(at, wrong)) notices.waits(c, i)
        stood = at
        closer()
    }

    /** Also when a message is left near us while we are out: the next look could be five minutes away. */
    private fun closer() {
        val at = stood
        if (!walking || at == null) return
        val next = camps.minOfOrNull { it.hearth.pins.pace(at) } ?: PACE
        val fits = if (next >= PACE) PACE else if (next >= 60_000) 60_000L else Pin.OFTEN
        if (fits == pace) return
        pace = fits
        follow(getSystemService(LocationManager::class.java))
    }

    private fun follow(lm: LocationManager) {
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, pace, 0f, steps, work.looper)
        } catch (e: RuntimeException) {
            walking = false
            Log.w("lumbre", "location", e) // no satellites in this device
        }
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
        if (walking) follow(lm)
        else {
            pace = PACE
            stood = null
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
        meter.count(Meter.Times.PULSE)
        relays.beat()
        if (beats % 3 == 0) for (c in camps) if (c.mute == 0L && silent(c)) c.glance = SystemClock.elapsedRealtime() + 40_000 // the others may be waiting in the spare place
        relays.tune()
        nearby.beat(linked && silent())
        Updates.watch(this)
        changed()
        val heard = linked || nearby.blueCount() > 0 || (screen || nearby.lost()) && nearby.wifi() // is there anybody to talk to?
        if (heard) if (beats == 0) hello() else for (c in camps) work.post { c.hearth.greet() }
        beats++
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
        val reachable = network != null || nearby.reachable()
        getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(if (reachable) AlarmManager.ELAPSED_REALTIME_WAKEUP else AlarmManager.ELAPSED_REALTIME,
            SystemClock.elapsedRealtime() + (if (reachable) BEAT else 30 * 60_000), beatIntent())
    }

    /** After ten quiet minutes we go back to waiting in silence. */
    private fun rest() {
        if (listening && !recording && speaking == null && SystemClock.elapsedRealtime() - active > QUIET) listen(false)
    }

    fun hello() {
        for (c in camps) work.post { c.hearth.hello() }
    }

    /** To those who are next to us, while somebody is looking. */
    fun stillHere() {
        for (c in camps) work.post { c.hearth.here() }
    }

    /** Is somebody missing who was here today? Phones greet each other every twelve minutes. */
    private fun silent(): Boolean = camps.any { silent(it) }

    private fun silent(c: Camp): Boolean = c.hearth.others().any { now() - it.heard > 17 * 60_000 && now() - it.heard < 12 * 3_600_000L }

    private fun beatIntent() = notices.service(2, "beat")

    /** Called when the screen shows or hides the app. */
    fun visible(yes: Boolean) {
        nearby.visible(yes)
        if (!yes) return
        beats = 0
        beat()
        relays.hurry()
        main.postDelayed({ // a dead line shows up as an unanswered pulse
            if (on === this) relays.check()
        }, 6000) // Relay allows five seconds for the answer
    }

    /** We are connected, or no longer. */
    private fun link(yes: Boolean) {
        linked = yes
        meter.run(Meter.While.LINKED, yes, SystemClock.elapsedRealtime())
        if (yes) {
            meter.count(Meter.Times.CONNECTED)
            if (gap.isHeld) gap.release()
        } else gap.acquire(Reach.CALM + 3000)
        nearby.link(yes)
    }

    // ---------------------------------------------------------------- talking

    fun arm(trip: Item, device: AudioDeviceInfo?): Boolean {
        if (!screen || recording || phone.busy || headset != null || on !== this || device == null) return false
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
        if (yes && (hearth.me == 0 || phone.busy)) return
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
        relays.reconnect() // to listen at the new meeting points
        nearby.openBlue()
        nearby.openDirect(false)
    }

    fun send(c: Camp, p: Packet, stream: ByteArray, seq: Int, k: Keys) {
        nearby.refresh()
        if (p.time / Keys.DAY < k.day) return // this phone's clock is wrong
        meter.count(Meter.Times.SENT)
        sender.execute {
            val sealed = k.seal(p, stream, seq)
            val day = (p.time / Keys.DAY).toInt()
            if (p.big() && !p.near) relays.send(c, k.topic(day, p.voice), sealed) // photos and videos take one road only
            else {
                nearby.send(sealed)
                if (!p.big() && p.type != Packet.HERE) relays.send(c, k.topic(day), sealed)
            }
        }
    }

    /** Sound of a call. It is sealed already, for one person. If it had to wait, or the call is over by now, nobody needs it any more. */
    fun relay(c: Camp, topic: String, sealed: ByteArray) {
        val at = SystemClock.elapsedRealtime()
        sender.execute {
            if (c.call != topic || phone.calls.now?.state == Call.State.ENDED || SystemClock.elapsedRealtime() - at > 500) return@execute
            meter.count(Meter.Times.SENT)
            relays.sound(c, topic, sealed)
        }
    }

    private fun hear(sealed: ByteArray, from: Any?) {
        meter.count(Meter.Times.CAME)
        try {
            if (from is Relay && phone.hear(sealed)) return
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
            if (nearby.prove(from)) changed()
            val far = from is Relay
            if (p.type == Packet.HERE) {
                if (!far && gate.fresh(stream, p.seq, now())) present(c, p.member)
                return
            }
            // Versions up to 1.29 do not say it. But nobody else has the key of a door, so nobody has passed this on.
            if (!far && o.key.epoch == 0) present(c, p.member)
            val road = if (far) Roads.NET else nearby.road(from) // counts even if another road was quicker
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
        if (!(p.big() && from is Relay)) nearby.passByBlue(sealed, from)
        if (!p.offline || p.big() || from is Relay) return
        sender.execute {
            nearby.passByWifi(sealed, from)
            relays.send(c, key.topic(p.day), sealed)
        }
    }

    // ---------------------------------------------------------------- what Hearth tells us

    fun roomy() = linked && !getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    fun follow(c: Camp, media: ByteArray, yes: Boolean) {
        c.follows.removeIf { it.contentEquals(media) }
        if (yes) c.follows.add(media)
        val k = c.hearth.ring()[0]
        relays.follow(c, k.topic(max(Keys.today(), k.day), media), yes)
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
        phone.people()
        if (what == Hearth.EXPELLED || what == Hearth.REPLACED) nearby.openDirect(false) // we no longer belong on their Wi-Fi
        changed()
    }

    /** What they left somewhere no longer waits there, or has moved. */
    fun lifted(c: Camp, i: Item) = main.post { notices.lifted(c, i) }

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
        val busy = { recording || phone.busy } // who talks is not talked over
        try {
            while (busy()) Thread.sleep(50)
            if (hush || i.withdrawn) return
            wake.acquire(90_000)
            speaking = ear
            changed()
            Loud.begin(this)
            try {
                Voice.play(ear, incoming, { busy() }, { hush || i.withdrawn })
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
        if (speaking != null || recording || phone.busy) return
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
        if (speaking != null || recording || phone.busy) return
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
            closer()
            watcher?.run()
        }
    }

    companion object {
        private const val BEAT = 4 * 60_000L
        private const val QUIET = 10 * 60_000L
        private const val FRESH = 2 * 60_000L
        private const val PACE = Route.PACE

        @Volatile @JvmField var on: Radio? = null         // the running radio, or null
        @JvmField val meter = Meter(SystemClock.elapsedRealtime()) // also after a rest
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
