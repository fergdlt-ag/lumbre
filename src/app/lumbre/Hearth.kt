package app.lumbre

import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.util.BitSet
import java.util.TreeMap
import java.util.TreeSet
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max
import kotlin.math.min

/**
 * Everything Lumbre knows and decides, without a word about Android, so that a whole tribe can be simulated in the tests.
 *
 * A message is sealed once for each person on its list. A recording travels once, sealed with its own key,
 * and that key goes in the envelopes. What a phone misses, any other phone hands over later.
 */
class Hearth(@JvmField val world: World, @JvmField val disk: Disk, @JvmField val first: Keys, @JvmField var name: String, @JvmField var animal: Int) {
    /** What the phone does for us. */
    interface World {
        fun now(): Long

        fun send(p: Packet, stream: ByteArray, seq: Int, key: Keys)

        /** The family key has changed, or there is one more door: listen there too. */
        fun keys()

        fun later(r: Runnable, ms: Long)

        fun changed()

        fun arrived(i: Item)

        fun removed(i: Item) {}

        /** Would the person see a warning from this phone? They may have switched our notifications off. */
        fun canWarn() = true

        /** Somebody is back from their outing. */
        fun back(i: Item) {}

        /** Somebody has given us something to do. */
        fun asked(by: Tribe.Person, t: Task) {}

        /** A thing at home says something that cannot wait. */
        fun alarm(t: Thing) {}

        /** The family meets somewhere else, or has finished moving: see "places". */
        fun places() {}

        fun piece(i: Item, n: Int, audio: ByteArray)

        fun over(i: Item)

        fun news(what: Int, p: Tribe.Person)

        /** Is this phone next to ours, on the same Wi-Fi or within reach of Bluetooth? Nobody can be there from far away. */
        fun near(device: Long): Boolean

        /** Is there a connection that costs nothing, good enough for a video? */
        fun roomy(): Boolean

        /** Starts or stops listening where the pieces of this photo or video pass. */
        fun follow(media: ByteArray, yes: Boolean)
    }

    private val inviter = first.inviter
    @JvmField val peers = Peers(disk.load("peers"))
    @JvmField val tribe = Tribe()
    @JvmField val voices = Voices(disk, "voice-", Packet.CHUNK, Ear.MAX)
    @JvmField val media = Voices(disk, "media-", Packet.BIG, Item.MOST / Packet.BIG + 1)
    @JvmField val story = Story(disk)
    @JvmField val mail = Mail(peers.me)
    @JvmField val outings = Outings(this)
    @JvmField val tasks = Tasks(this)
    @JvmField val things = Things(this)
    @JvmField val days = Days(this)
    private val parts = arrayOf(outings, tasks, things, days) // the subjects that have a file of their own

    /** The family key, then older ones for whoever was away when it changed, and the doors we have opened with a QR. */
    private val ring = ArrayList<Keys>()
    private val road = HashMap<Long, Keys>()          // under which key we last heard each phone
    private val caught = HashSet<Long>()              // phones that have the present family key
    private val toldKey = HashMap<Long, Long>()
    private val knocked = HashMap<Long, Long>()
    private val pushing = HashSet<Long>()
    private val strange = LinkedHashSet<String>()     // recordings without a message
    private var offered: Pair<Keys, Long>? = null     // a family key we did not take, and when it was sent. News about who is an admin may change that
    @JvmField var welcomed = 0L                       // when this phone was let in

    @JvmField var me = 0                              // our number in the tribe, 0 until an admin has let us in

    /**
     * For a trip or a party: whoever has the QR may ask to come in from afar, if an admin says yes. It is decided when the fire is lit,
     * never later, so that nobody can open the door of a family.
     */
    @JvmField var passing = false
    @Volatile @JvmField var forgotten = false         // this phone is being cleared: write nothing more
    @JvmField var online = false
    @JvmField var closed = false                      // this phone no longer speaks for anybody
    @Volatile @JvmField var ears = false              // this phone is listening
    private val approvals = TreeMap<Int, Approval>()  // each admin's latest, by who made it: 0 for one kept by version 1.23
    private var server = home()
    private val toldServer = HashMap<Long, Long>()

    private val doubts = TreeSet<Int>()               // changed phones, and nobody here has said "it is them"
    @JvmField val unproven: MutableSet<Long> = HashSet() // the phones an admin put in somebody's place, until we say "it is them"
    private val trusted = HashSet<Long>()             // new phones that may have their history back
    private val sources = LinkedHashMap<Long, String>() // who offers us our history, and how far we are
    private val tickets = HashMap<String, LongArray>() // {person or 0, until}
    private val knocking = LinkedHashMap<Long, Tribe.Person>() // scanned a QR, and wait for an admin to say who it is
    private val newcomers = HashSet<Long>()           // of those, who came with a QR for somebody new
    private var farAt = 0L                            // at the door: when we were last told that we are too far
    private val greeting = HashSet<Long>()
    private val got = HashMap<Long, ByteArray>()
    private val toldTribe = HashMap<Long, Long>()
    private val toldApproval = HashSet<Long>()
    @JvmField var version = 0                         // of Lumbre on this phone
    private val toldVersion = HashSet<Long>()         // the admins' phones that know it
    private val versions = HashMap<Int, Int>()        // what the others have, as far as an admin knows
    private var answering = false
    private var saving = false
    private var dirtyMail = false
    private var dirtyTribe = false
    private var gotDoor = false
    private var fetching: ByteArray? = null
    private var puzzle: ByteArray? = null
    private var knocks = 0

    private val tries = HashMap<Long, LongArray>()    // {rounds without success, not before}, of a message or of a phone that has our history
    private val asking = HashSet<Long>()
    private val batch = HashMap<Long, TreeSet<String>>() // what has come of the page we asked for, over several tries
    private var asked = 0L

    // Photos and videos, see below
    private val wished = HashSet<Long>()
    private var pulling: Item? = null
    private var lenders = ArrayList<Long>()
    private var silences = 0
    private var came = 0
    private var round = 0
    private var lastCame = 0L

    private var bonds: Map<Int, Bond> = HashMap()
    private var bonded = -1L                          // when they were last worked out: the screen asks all the time

    init {
        mail.fromBytes(disk.load("mail"))
        openRing(disk.load("keys"))
        passing = disk.load("passing") != null
        strange.addAll(voices.oldest())
        strange.removeIf { story.knows(it) }
        waiting(disk.load("knocking"))
        disk.file("words").delete() // of versions 1.26 to 1.29
        val had = ByteBuffer.wrap(disk.load("versions") ?: ByteArray(0))
        while (had.remaining() >= 8) {
            val person = had.getInt()
            versions[person] = had.getInt()
        }
        val saved = disk.load("tribe")
        if (saved != null) recall(saved)
        else if (inviter == peers.me) { // we light the fire
            val p = tribe.draft(Tribe.number(peers.me), world.now())
            p.device = peers.me
            p.admin = true
            p.name = name
            p.animal = animal
            tribe.merge(p, world.now())
            me = p.id
        }
        dirtyTribe = true
        save()
        if (me == 0) world.later({ knock() }, 3000)
    }

    private fun home(): Server {
        disk.load("server")?.let { saved -> Server.fromBytes(saved)?.let { return it } }
        val s = Server(0, first.relay, "", world.now())
        s.arrived = true
        s.done = true
        return s
    }

    /** Does this in a while, with our lock taken. */
    private fun later(ms: Long, what: () -> Unit) = world.later({ synchronized(this) { what() } }, ms)

    /** Did nobody open the door? */
    @Synchronized
    fun lockedOut() = me == 0 && knocks >= patience()

    /** Two minutes for somebody to open, and ten once the admin's phone has answered: a person has to look, and say yes. */
    private fun patience() = if (doorCode() == null) KNOCKS else 5 * KNOCKS

    /** Until an admin lets us in, we keep calling, but not for ever. */
    @Synchronized
    private fun knock() {
        if (me != 0 || knocks >= patience()) return // then the person decides
        knocks++
        hello()
        world.later({ knock() }, 5000)
        if (knocks == patience()) world.changed()
    }

    // ---------------------------------------------------------------- the family key

    private fun openRing(saved: ByteArray?) {
        val b = ByteBuffer.wrap(saved ?: ByteArray(0))
        while (b.hasRemaining()) {
            val epoch = b.getInt()
            val until = b.getLong()
            val k = Keys.fromBytes(read(b, ByteArray(b.getShort().toInt()))) ?: continue
            k.epoch = epoch
            k.until = until
            ring.add(k)
        }
        if (ring.isNotEmpty()) return
        val k = if (first.isBlank()) Keys.create(server.now, today(), peers.me) else first
        if (inviter == peers.me) k.epoch = (world.now() / 1000).toInt()
        ring.add(k)
        saveRing()
    }

    private fun saveRing() {
        val b = ByteBuffer.allocate(ring.size * (14 + Qr.MAX))
        for (k in ring) {
            val x = k.toBytes()
            b.putInt(k.epoch).putLong(k.until).putShort(x.size.toShort()).put(x)
        }
        disk.save("keys", b.array().copyOf(b.position()))
    }

    /** Are the family keys safely written down? */
    fun holdsKeys() = disk.load("keys") != null

    private fun today() = (world.now() / Keys.DAY).toInt()

    private fun current() = ring[0]

    /** Every key we listen to, the present one first. */
    @Synchronized
    fun ring(): MutableList<Keys> {
        if (ring.subList(1, ring.size).removeIf { it.until < world.now() }) saveRing()
        return ArrayList(ring)
    }

    /** Another phone agrees on today's date, so what opens older days can go for good. */
    @Synchronized
    fun advance(day: Int) {
        var any = false
        for (i in ring.indices) if (ring[i].day < day - 1) {
            ring[i] = ring[i].from(day - 1)
            any = true
        }
        if (any) saveRing()
    }

    /** What the QR shows: for somebody new (0), or to give a person their identity back. The door leads only to us. */
    @Synchronized
    fun invite(person: Int): Keys {
        val door = first.door(today(), peers.me, ticket(person), server.now)
        door.until = world.now() + ticket() + 60_000
        var doors = 0
        for (i in ring.size - 1 downTo 1) if (ring[i].epoch == 0 && ++doors > 4) ring.removeAt(i)
        ring.add(door)
        saveRing()
        world.keys()
        return door
    }

    /** A new family key, because somebody who knows the old one should no longer hear us. */
    private fun rotate() {
        val k = Keys.create(server.now, today() - 1, peers.me)
        k.epoch = max(world.now() / 1000, current().epoch + 1L).toInt()
        adopt(k)
        for (o in others()) tellKey(o.device)
    }

    private fun adopt(k: Keys) {
        if (current().epoch == 0) ring.clear() // we have come in: the door is behind us
        else current().until = world.now() + Mail.KEEP
        ring.removeIf { it.epoch == k.epoch }
        ring.add(0, k)
        while (ring.size > 12) ring.removeAt(ring.size - 1)
        caught.clear()
        toldKey.clear()
        saveRing()
        world.keys()
    }

    /** Hands the present key to a member who does not have it. Any phone can carry the envelope. */
    private fun tellKey(device: Long) {
        val k = current()
        if (!admin() || k.epoch == 0 || caught.contains(device) || !peers.ready(device)) return
        val told = toldKey[device]
        if (told != null && world.now() - told < 60 * 60_000) return // the envelope waits for them in every phone
        toldKey[device] = world.now()
        post(device, inside(FAMILY, k.parcel(today())), 0, true)
    }

    // ---------------------------------------------------------------- memory

    fun keep() {
        if (saving) return
        saving = true
        world.later({ save() }, 400)
    }

    @Synchronized
    fun save() {
        saving = false
        if (forgotten) return
        peers.changes()?.let { disk.save("peers", it) }
        if (dirtyTribe) disk.save("tribe", remember())
        if (dirtyMail) disk.save("mail", mail.toBytes())
        dirtyTribe = false
        dirtyMail = false
        story.save()
        for (part in parts) part.save()
    }

    private fun remember(): ByteArray {
        val t = tribe.toBytes()
        val people = tribe.people()
        val b = ByteBuffer.allocate(76 + 12 * people.size + t.size + 4 * doubts.size + 8 * trusted.size + 40 * sources.size + 40)
        b.putInt(me).putLong(welcomed).put(if (closed) 1 else 0).putInt(t.size).put(t).putInt(doubts.size)
        for (d in doubts) b.putInt(d)
        b.putInt(trusted.size)
        for (d in trusted) b.putLong(d)
        b.putInt(sources.size)
        for ((device, at) in sources) b.putLong(device).put(at.toByteArray())
        val best = approved()
        b.putInt(best?.version ?: 0)
        if (best != null) b.put(bytes(best.hash))
        b.putInt(people.size)
        for (p in people) b.putInt(p.id).putLong(p.heard)
        val all = ByteBuffer.allocate(4 + 48 * approvals.size + 4 + 8 * unproven.size).putInt(approvals.size)
        for (a in approvals.values) all.putInt(a.by).putLong(a.at).putInt(a.version).put(bytes(a.hash))
        all.putInt(unproven.size)
        for (d in unproven) all.putLong(d)
        return b.array().copyOf(b.position()) + all.array().copyOf(all.position())
    }

    private fun recall(raw: ByteArray) {
        val b = ByteBuffer.wrap(raw)
        me = b.getInt()
        welcomed = b.getLong()
        closed = b.get().toInt() == 1
        for (p in Tribe.read(read(b, ByteArray(b.getInt())))) tribe.merge(p, Long.MAX_VALUE / 2)
        repeat(b.getInt()) { doubts.add(b.getInt()) }
        repeat(b.getInt()) { trusted.add(b.getLong()) }
        repeat(b.getInt()) {
            val device = b.getLong()
            sources[device] = String(read(b, ByteArray(32)))
        }
        val v = b.getInt()
        if (v != 0) approvals[0] = Approval(v, hex(read(b, ByteArray(32))))
        repeat(if (b.hasRemaining()) b.getInt() else 0) { // files of version 1.10 end before this
            val p = tribe.get(b.getInt())
            val heard = b.getLong()
            if (p != null) p.heard = heard
        }
        if (b.remaining() >= 4) { // files of version 1.23 end before this
            approvals.clear()
            repeat(b.getInt()) {
                val by = b.getInt()
                val at = b.getLong()
                val a = Approval(b.getInt(), hex(read(b, ByteArray(32))))
                a.by = by
                a.at = at
                approvals[by] = a
            }
        }
        if (b.remaining() >= 4) repeat(b.getInt()) { unproven.add(b.getLong()) }
        else for (d in doubts) tribe.get(d)?.let { unproven.add(it.device) } // files of version 1.28 end before this
    }

    // ---------------------------------------------------------------- the tribe

    @Synchronized
    fun admin(): Boolean {
        val p = tribe.get(me)
        return !closed && p != null && p.admin && !p.gone
    }

    /** Everybody else. */
    @Synchronized
    fun others(): MutableList<Tribe.Person> {
        val out = tribe.people()
        out.removeIf { it.id == me }
        return out
    }

    /** A ticket for a QR: for a newcomer (0), or to give somebody their identity back on a new phone. */
    private fun ticket(person: Int): ByteArray {
        val t = Keys.random(6)
        t[0] = (if (person == 0) t[0].toInt() and 1.inv() else t[0].toInt() or 1).toByte() // so that the new phone knows whether to ask for a name
        tickets[hex(t)] = longArrayOf(person.toLong(), world.now() + ticket())
        return t
    }

    private fun inviting(): Boolean {
        tickets.values.removeIf { it[1] < world.now() }
        return admin() && tickets.isNotEmpty()
    }

    @Synchronized
    fun appoint(person: Int, admin: Boolean) {
        val p = tribe.draft(person, world.now())
        p.admin = admin
        decide(p)
    }

    @Synchronized
    fun expel(person: Int) {
        val p = tribe.draft(person, world.now())
        p.gone = true
        p.admin = false
        decide(p)
    }

    private fun decide(p: Tribe.Person) {
        if (!admin() || p.id == me) return
        val old = tribe.get(p.id)?.device ?: 0L
        absorb(p, true)
        val over = old != 0L && (old != p.device || p.gone)
        if (over) tell(old, true) // so that the old phone learns it is over
        if (over) rotate() // and hears nothing more
        toldKey.remove(p.device)
        for (o in others()) {
            tell(o.device)
            tellKey(o.device)
        }
    }

    /** Sends a phone the whole list, and the approved version. */
    private fun tell(device: Long, door: Boolean = !caught.contains(device)) {
        if (!admin() || !peers.ready(device)) return
        toldTribe[device] = world.now()
        val all = tribe.toBytes()
        val most = 5 * Tribe.ENTRY
        for (at in all.indices step most) post(device, inside(TRIBE, all.copyOfRange(at, min(all.size, at + most))), 0, door)
        toldApproval.remove(device)
        tellApproval(device)
        if (passing) post(device, inside(PASSING, ByteArray(0)), 0, false)
        tellServer(device)
    }

    /**
     * Each admin speaks for their own approval only, so that it ends when they stop being an admin. For the same reason
     * nobody else tells a phone that has just come in: we do, when we first hear it.
     */
    private fun tellApproval(device: Long) {
        val a = approvals[me]
        if (a == null || !admin() || !a.same(approved()) || !peers.ready(device) || !toldApproval.add(device)) return
        post(device, inside(UPDATE, ByteBuffer.allocate(36).putInt(a.version).put(bytes(a.hash)).array()), 0, false)
    }

    /** One decision of an admin reaches this phone. */
    private fun absorb(p: Tribe.Person, mine: Boolean) {
        val id = p.id
        val before = tribe.get(id)?.device ?: 0L
        val what = tribe.merge(p, world.now())
        if (what == Tribe.SAME) return
        dirtyTribe = true
        if (p.device == peers.me && !p.gone) {
            val new = me == 0
            me = id
            if (new) welcomed = world.now()
            closed = false
            if (new && p.name.isNotEmpty()) {
                name = p.name
                animal = p.animal
            }
            if (new) world.news(WELCOME, p)
        } else if (id == me) {
            closed = true
            world.news(if (p.gone) EXPELLED else REPLACED, p)
        } else if (me != 0 && (what == Tribe.MOVED || what == Tribe.JOINED && before != 0L && before != p.device)) { // also by the back door: out, and in again
            for (i in story.since(0)) if (i.author == id && i.guest) { // whoever that was, it is not this phone's to confirm
                i.guest = false
                i.unsure = true
                story.touch(i)
            }
            unproven.remove(before)
            for (i in story.markers) if (i.author == me && i.sent.remove(id)) {
                i.reached.remove(id)
                story.touch(i)
            }
            if (mine) trust(p)
            else question(p)
            world.news(MOVED, p)
        } else if (me != 0 && what == Tribe.JOINED) {
            if (!mine && p.`when` * 1000L > welcomed && namesake(p)) question(p)
            world.news(JOINED, p)
        }
        if (what == Tribe.LEFT) doubts.remove(id)
        keep()
        world.changed()
    }

    /**
     * An admin decides who comes in, but not who somebody is: that is for each of us to say. Until then nothing private goes to
     * that phone, and what it says is marked.
     */
    private fun question(p: Tribe.Person) {
        doubts.add(p.id)
        unproven.add(p.device)
    }

    @Synchronized
    fun unproven(person: Int): Boolean {
        val p = tribe.get(person)
        return p != null && unproven.contains(p.device)
    }

    /** Of these people, those we have not said to be themselves. Nothing private goes to them. */
    fun unproven(people: Iterable<Int>): Set<Int> = people.filterTo(TreeSet()) { unproven(it) }

    /** Is there, or was there, somebody else with this name? */
    @Synchronized
    fun namesake(p: Tribe.Person) = tribe.people().any { it.id != p.id && it.name.isNotEmpty() && plain(it.name).equals(plain(p.name), ignoreCase = true) }

    /** People who say they have a new phone. */
    @Synchronized
    fun doubts(): MutableList<Tribe.Person> = doubts.mapNotNullTo(ArrayList()) { d -> tribe.get(d)?.takeUnless { it.gone } }

    /**
     * "Yes, it is them": their new phone may have back what we said to each other.
     * False if it is a yes from far away: then nothing has changed.
     */
    @Synchronized
    fun confirm(person: Int, yes: Boolean): Boolean {
        val p = tribe.get(person)
        if (p == null || yes && !world.near(p.device)) return false // a yes is said face to face: from far away anybody can sound like them
        if (!doubts.remove(person) && !unproven(person)) return true
        if (yes) {
            unproven.remove(p.device)
            for (i in story.since(0)) if (i.author == person && i.guest) {
                i.guest = false
                story.touch(i)
            }
            trust(p)
            for (i in story.since(world.now() - Mail.KEEP)) if (i.author == me) deliver(i) // what was waiting for this
        }
        dirtyTribe = true
        keep()
        world.changed()
        return true
    }

    private fun trust(p: Tribe.Person) {
        trusted.add(p.device)
        dirtyTribe = true
        if (peers.ready(p.device)) post(p.device, inside(OFFER, ByteArray(0)), 0, false)
    }

    // ---------------------------------------------------------------- where the family meets

    /** An admin moves the family to another server. Nobody else has to do anything, or be there at the same time. */
    @Synchronized
    fun move(place: String) {
        if (!admin() || !place.matches(Regex(Keys.RELAY)) || place == server.now) return
        go(Server(server.number + 1, place, server.now, world.now()))
        for (o in others()) tellServer(o.device)
    }

    private fun go(s: Server) {
        s.arrived = s.now == server.now && server.arrived
        server = s
        toldServer.clear()
        disk.save("server", s.toBytes())
        world.places()
        if (s.arrived) hello()
        settled()
    }

    /** This phone has been connected there. */
    @Synchronized
    fun reached(place: String) {
        if (server.arrived || place != server.now) return
        server.arrived = true
        disk.save("server", server.toBytes())
        hello()
        settled()
    }

    /** When everybody has arrived, one connection is enough again. Never before we have seen that the new place works. */
    private fun settled() {
        if (server.done || !server.arrived || me == 0) return
        for (o in others()) if (o.server != (server.number and 255) && world.now() - max(o.heard, server.since) < Server.PATIENCE) return // somebody with an older version is not left behind
        later(60_000) { // a last greeting has gone out in both places
            if (!server.done && server.arrived) {
                server.done = true
                disk.save("server", server.toBytes())
                world.places()
            }
        }
    }

    private fun tellServer(device: Long) {
        if (!admin() || server.number == 0 || !peers.ready(device)) return
        val told = toldServer[device]
        if (told != null && world.now() - told < Keys.DAY) return
        toldServer[device] = world.now()
        post(device, inside(SERVER, server.pack()), 0, false)
    }

    @Synchronized
    fun server(): Server = server

    /** Lumbre itself proposes another server from this version on. Families with one of their own stay there. */
    private fun follow() {
        val latest = Server.OURS.last()
        if (server.now != latest && Server.OURS.contains(server.now)) move(latest)
    }

    /** The admins see who still needs an update. */
    private fun tellVersion(p: Tribe.Person) {
        if (version > 0 && p.admin && peers.ready(p.device) && toldVersion.add(p.device)) post(p.device, inside(RUNS, ByteBuffer.allocate(4).putInt(version).array()), 0, false)
    }

    /** The version somebody has, or 0: then it is one that did not say so yet, up to 1.34. */
    @Synchronized
    fun version(person: Int): Int = versions[person] ?: 0

    @Synchronized
    fun approve(a: Approval) {
        if (!admin()) return
        a.by = me
        a.at = world.now()
        approvals[me] = a
        dirtyTribe = true
        for (o in others()) tell(o.device)
        keep()
    }

    /**
     * The version to install. It counts only while whoever approved it is an admin: an admin who has been removed
     * cannot hold the family to their choice, not even to a version that will never exist. Approvals kept by version 1.23
     * do not say who made them: any admin's approval takes their place.
     */
    @Synchronized
    fun approved(): Approval? {
        var best: Approval? = null
        for (a in approvals.values) {
            val p = tribe.get(a.by)
            if (a.by != 0 && (p == null || !p.admin || p.gone)) continue
            if (best == null || best.by == 0 || a.by != 0 && a.version > best.version) best = a
        }
        return best
    }

    // ---------------------------------------------------------------- saying something

    /** The people a message is for: some of them, or all if none is named. */
    fun item(kind: Int, to: Set<Int>): Item {
        val i = Item()
        i.kind = kind
        i.id = Keys.RANDOM.nextLong()
        i.author = me
        // The time of our own clock, but never before something we have already heard: an answer always follows its question.
        i.time = max(world.now(), min(story.latest() + 1, world.now() + Keys.SKEW - 60_000))
        i.family = to.isEmpty()
        val list = TreeSet(to)
        if (i.family) for (p in tribe.people()) list.add(p.id)
        list.add(me)
        list.removeIf { tribe.get(it)?.gone != false }
        i.list = list.toIntArray()
        return i
    }

    @Synchronized
    fun write(text: String, to: Set<Int>): Boolean {
        if (me == 0 || closed || plain(text).isEmpty()) return false
        val people = item(Item.TEXT, to).list.size
        for ((k, piece) in Note.split(text, Item.room(people)).withIndex()) {
            val i = item(Item.TEXT, to)
            i.time += k
            i.text = piece
            story.add(i)
            deliver(i)
        }
        keep()
        world.changed()
        return true
    }

    /** Starts a spoken message. The key goes first, so that it can be heard live. */
    @Synchronized
    fun speak(to: Set<Int>): Item? {
        if (me == 0 || closed) return null
        val i = item(Item.VOICE, to)
        i.voice = Keys.random(16)
        i.key = Keys.random(32)
        story.add(i)
        deliver(i)
        keep()
        return i
    }

    @Synchronized
    fun piece(i: Item, n: Int, audio: ByteArray, stream: ByteArray) {
        if (i.withdrawn) return
        val voice = i.voice!!
        val sealed = crypt(true, i.key!!, n, audio)!!
        voices.put(voice, n, sealed, world.now())
        world.send(spoken(voice, n, sealed), stream, n, current())
        if (n == 2 || n == 8) for (e in mail.all()) if (e.item == i.id) send(e) // without the key nobody hears it live, so it goes again
    }

    @Synchronized
    fun over(i: Item, n: Int, stream: ByteArray) {
        if (i.withdrawn) return
        val voice = i.voice!!
        voices.end(voice, n)
        i.length = n
        i.whole = true
        voices.print(voice, n)?.let { voices.seal(voice, it) }
        story.touch(i)
        val p = packet(Packet.OVER)
        p.voice = voice
        p.n = n
        world.send(p, stream, n, current())
        for (id in i.sent) tribe.get(id)?.let { tellSeal(it.device, i) }
        keep()
        world.changed()
    }

    private fun spoken(voice: ByteArray, n: Int, sealed: ByteArray): Packet {
        val p = packet(Packet.TALK)
        p.voice = voice
        p.n = n
        p.audio = sealed.copyOf(Packet.CHUNK)
        p.tag = sealed.copyOfRange(Packet.CHUNK, sealed.size)
        return p
    }

    /** The sound of a recording, piece by piece; null where one is missing. */
    fun sound(i: Item, n: Int): ByteArray? {
        val sealed = synchronized(this) { voices.get(i.voice!!, n) } ?: return null
        return crypt(false, i.key!!, n, sealed)
    }

    /** Seals our message for everybody on its list whose keys we have. The others get theirs when we meet, or when there is room. */
    fun deliver(i: Item) {
        for (id in i.list) {
            val p = tribe.get(id)
            if (id == me || i.sent.contains(id) || p == null || p.gone || !i.family && unproven.contains(p.device) || !peers.ready(p.device) || mail.pending(p.device) >= Mail.EACH) continue
            post(p.device, i.pack(), i.id, false)
            tellSeal(p.device, i)
            for (part in parts) part.sent(p.device, i)
            i.sent.add(id)
            story.touch(i)
        }
    }

    private fun seal(device: Long, inside: ByteArray, door: Boolean): Note? {
        val n = Note()
        n.salt = Keys.RANDOM.nextLong()
        n.door = door
        n.from = peers.me
        n.to = device
        n.time = world.now()
        n.sealed = peers.crypt(true, device, n.about(), inside) ?: return null
        n.lock = Note.lock(peers.proof(device, n.about())!!)
        return n.named()
    }

    /**
     * The author tells each listener which are all the pieces of a recording, photo or video. Whoever has the key could make
     * others, but not say this in the author's name: it goes in an envelope between the two of us.
     */
    private fun tellSeal(device: Long, i: Item) {
        sealOf(i)?.let { post(device, it, 0, false) }
    }

    private fun sealOf(i: Item): ByteArray? {
        val voice = i.voice
        if (i.author != me || !i.whole || i.kind == Item.DELETED || voice == null) return null
        val seal = store(i).clip(voice).seal ?: return null
        return inside(SEAL, ByteBuffer.allocate(16 + Voices.SEAL).put(voice).put(seal).array())
    }

    private fun store(i: Item) = if (i.media()) media else voices

    /** False if we do not know the message yet: this envelope waits for it. */
    private fun hearSeal(from: Tribe.Person, b: ByteBuffer): Boolean {
        val voice = read(b, ByteArray(16))
        val seal = read(b, ByteArray(Voices.SEAL))
        val i = story.byVoice(voice) ?: return false
        val count = ByteBuffer.wrap(seal).getInt()
        if (i.author != from.id || i.kind == Item.DELETED || count < 1 || count > (if (i.media()) i.pieces() else Ear.MAX) || i.media() && count != i.pieces()
            || store(i).clip(voice).seal != null) return true
        store(i).seal(voice, seal)
        if (store(i).spoilt(voice)) again(i)
        else if (!i.media()) finished(voice)
        if (i.media()) pull()
        else fetch()
        return true
    }

    /** Somebody slipped in pieces that are not the author's. */
    private fun again(i: Item) {
        store(i).again(i.voice!!)
        i.whole = false
        story.touch(i)
        keep()
        world.changed()
    }

    /** An envelope that other phones carry until it arrives. */
    fun post(device: Long, inside: ByteArray, item: Long, door: Boolean): Note? {
        val n = seal(device, inside, door) ?: return null
        n.item = item
        mail.add(n, world.now(), false)
        dirtyMail = true
        send(n)
        keep()
        later(5000) { again(n, 15_000) }
        return n
    }

    /** No receipt yet from somebody who should be there: the line may have broken just then. After two tries we wait for a greeting. */
    private fun again(n: Note, next: Long) {
        val p = tribe.byDevice(n.to)
        if (closed || p == null || !p.awake(world.now()) || !mail.all().contains(n)) return
        if (world.now() - n.heard > 4000) {
            n.heard = world.now()
            send(n)
        }
        if (next > 0) later(next) { again(n, 0) }
    }

    /** An envelope for a phone that is right here. Nobody keeps it. */
    private fun hand(device: Long, inside: ByteArray) {
        seal(device, inside, false)?.let { send(Packet.DIRECT, it.pack(), road(device)) }
    }

    private fun packet(type: Int): Packet {
        val p = Packet()
        p.type = type
        p.time = world.now()
        p.member = peers.me
        p.animal = animal
        p.name = if (me == 0) "" else name // a phone with no person yet has no name either
        p.offline = !online
        return p
    }

    private fun road(device: Long): Keys {
        val k = road[device] ?: return current()
        return ring.firstOrNull { it.same(k) } ?: current()
    }

    private fun send(type: Int, body: ByteArray?, key: Keys) {
        val p = packet(type)
        if (!key.same(current())) p.name = ""
        if (body != null) p.audio = body
        world.send(p, Keys.random(16), 0, key)
    }

    /** An envelope goes under the present key. Only those that bring a new one also knock at the older doors. */
    private fun send(n: Note) {
        for (k in doors(n.door)) send(Packet.NOTE, n.pack(), k)
    }

    private fun doors(all: Boolean): List<Keys> = if (all) ArrayList(ring) else listOf(current())

    @Synchronized
    fun hello() {
        if (closed) return
        ring()
        hello(current())
        if (!admin()) return
        // two admins may have changed the key at the same time, and then only an older one unites them
        if (others().any { !caught.contains(it.device) }) for (k in ArrayList(ring.subList(1, ring.size))) if (k.epoch != 0) hello(k)
    }

    private fun hello(key: Keys) {
        if (closed) return
        val p = packet(Packet.HELLO)
        p.audio = mail.describe()
        p.n = tribe.fingerprint()
        if (!key.same(current())) p.name = ""
        else { // only the family is told
            if (ears) p.voice[0] = 1
            if (server.arrived) p.voice[1] = server.number.toByte()
        }
        world.send(p, Keys.random(16), 0, key)
        send(Packet.HERE, null, key)
    }

    /** For whoever is next to us. */
    @Synchronized
    fun here() {
        if (!closed) send(Packet.HERE, null, current())
    }

    @Synchronized
    fun bye() {
        send(Packet.BYE, null, current())
        save()
    }

    // ---------------------------------------------------------------- hearing something

    @Synchronized
    fun hear(p: Packet, key: Keys) {
        val now = world.now()
        if (p.member == peers.me || p.type == Packet.HERE) return
        val who = tribe.byDevice(p.member)
        val late = !key.same(current()) // under an older key, or at a door: only what helps somebody to come in
        if (late && ring.none { key.same(it) }) return
        if (late && p.type != Packet.HELLO && p.type != Packet.KEY && p.type != Packet.NOTE && p.type != Packet.DIRECT && p.type != Packet.GOT) return
        // Strangers are ignored, except the admin who invited us, or somebody new at the door we have opened.
        if (who == null && !(me == 0 && p.member == inviter) && !(late && key.epoch == 0 && (inviting() || knocking.containsKey(p.member)))) {
            if (p.type == Packet.NOTE) keepMail(Note.unpack(p.audio), now, late)
            if (p.type == Packet.GOT) arrived(p.audio)
            if (p.type == Packet.HELLO) for (n in mail.all()) // a phone that was replaced still has to hear that it is over
                if (n.to == p.member && n.door && !Mail.has(p.audio, n.id)) send(Packet.NOTE, n.pack(), key)
            return
        }
        if (road.size > 200) road.clear()
        road[p.member] = key
        val away = now - (if (late || who == null) knocked[p.member] ?: 0L else who.seen) > 30_000
        if (away && (late || who == null)) {
            if (knocked.size > 200) knocked.clear()
            knocked[p.member] = now
        }
        if (who != null && !late) notice(who, p, now)
        if ((p.type == Packet.TALK || p.type == Packet.OVER || p.type == Packet.WANT || p.type == Packet.PIECE) && retired(p.voice)) return
        when (p.type) {
            Packet.HELLO -> {
                if (away) hello(key)
                if (who != null && late) tellKey(p.member)
                greet(p.member, peers.ask(p.member))
                compare(p, now, if (late || who != null && !caught.contains(p.member)) key else null)
                settle(p.member)
                if (!late) {
                    fetch()
                    pull()
                }
            }
            Packet.KEY -> {
                greet(p.member, peers.hear(p.audio, now))
                if (who != null) tellKey(p.member)
                settle(p.member)
            }
            Packet.NOTE -> keepMail(Note.unpack(p.audio), now, late)
            Packet.DIRECT -> {
                val n = Note.unpack(p.audio)
                if (n.to == peers.me) reads(n)
            }
            Packet.TALK -> listen(p, now)
            Packet.OVER -> {
                voices.end(p.voice, p.n)
                finished(p.voice)
            }
            Packet.GOT -> arrived(p.audio)
            Packet.WANT -> if (p.tag[8].toInt() == 1) lend(p, who) else serve(p, now)
            Packet.PIECE -> receive(p, now)
        }
    }

    /** What a packet says about whoever sent it, whatever else it brings. */
    private fun notice(who: Tribe.Person, p: Packet, now: Long) {
        if (p.name.isNotEmpty()) caught.add(p.member)
        else if (p.type == Packet.HELLO) {
            caught.remove(p.member) // it only knocks here, and lives under a key that we do not have
            tellKey(p.member)
        }
        var news = !who.awake(now) || p.name.isNotEmpty() && (who.animal != p.animal || who.name != p.name)
        who.seen = if (p.type == Packet.BYE) 0 else now
        if ((p.type == Packet.BYE || p.type == Packet.HELLO && p.name.isNotEmpty()) && p.time >= who.told) { // greetings may overtake each other
            who.told = p.time
            val listens = p.type == Packet.HELLO && p.voice[0].toInt() == 1
            if (listens != who.ears) news = true
            who.ears = listens
            if (p.type == Packet.HELLO) {
                who.server = p.voice[1].toInt() and 255
                if (who.server != (server.number and 255)) tellServer(p.member) // an older version does not listen, but may be newer tomorrow
                else settled()
            }
        }
        if (now - who.heard > 10 * 60_000) dirtyTribe = true // written down now and then, not at every word
        who.heard = now
        if (p.name.isNotEmpty() && !closed) {
            who.name = p.name
            who.animal = p.animal
        }
        if (news || p.type == Packet.BYE) {
            dirtyTribe = true
            keep()
            world.changed()
        }
    }

    /** Swaps keys with another phone. Asks again for a while, since pieces can get lost. */
    private fun greet(device: Long, pieces: List<ByteArray>) {
        for (x in pieces) send(Packet.KEY, x, road(device))
        if (peers.ask(device).isNotEmpty() && greeting.add(device)) later(2500) { greetAgain(device, 8) }
        keep()
    }

    private fun greetAgain(device: Long, left: Int) {
        val ask = peers.ask(device)
        if (ask.isEmpty() || left == 0) {
            greeting.remove(device)
            return
        }
        send(Packet.KEY, ask[0], road(device))
        later(2500) { greetAgain(device, left - 1) }
    }

    /** Whatever was waiting for the keys of this phone. */
    private fun settle(device: Long) {
        if (!peers.ready(device)) return
        for (n in mail.all()) if (n.to == peers.me && n.from == device && !n.opened) unseal(n)
        if (me == 0) {
            if (device == inviter && world.now() - asked > 4000) { // knock on the door
                asked = world.now()
                hand(device, inside(CLAIM, ByteBuffer.allocate(6 + 1 + Packet.NAME).put(first.ticket).put(animal.toByte()).put(name.toByteArray().copyOf(Packet.NAME)).array()))
                later(4500) { if (me == 0) settle(device) }
            }
            return
        }
        val p = tribe.byDevice(device)
        if (p == null || closed) return
        tellApproval(device)
        tellVersion(p)
        // A withdrawal can outlive both the original and the envelope carrying it.
        if (story.markers.isNotEmpty()) {
            val pending = HashSet<Long>()
            for (n in mail.all()) if (n.from == peers.me && n.to == device) {
                if (n.time >= world.now() - Mail.KEEP) pending.add(n.item)
                else {
                    mail.done(n, n.proof)
                    dirtyMail = true
                    keep()
                }
            }
            for (i in story.markers) if (i.author == me && i.isFor(p.id) && !i.reached.contains(p.id) && !pending.contains(i.id)) {
                i.sent.remove(p.id)
                deliver(i)
            }
        }
        for (i in story.since(world.now() - Mail.KEEP)) if (i.author == me && i.isFor(p.id)) deliver(i)
        for (part in parts) part.met(p)
        if (sources.containsKey(device)) askHistory(device, 6)
    }

    /** Compares what the other phone has with what we have, and hands over the rest. */
    private fun compare(p: Packet, now: Long, late: Keys?) {
        if (closed || me == 0) return
        val told = toldTribe[p.member]
        if (p.n != tribe.fingerprint() && (told == null || now - told > (if (caught.contains(p.member)) 5 else 60) * 60_000)) {
            if (admin() && tribe.byDevice(p.member) != null) tell(p.member)
        }
        val give = ArrayList<Note>()
        val then = ArrayList<Note>()
        for (n in mail.all()) {
            val has = Mail.has(p.audio, n.id)
            if (late != null && !n.door) continue
            if (n.to == p.member) { // it seems to have it, but we have no proof: ask now and then, by sending it again
                if (!has || n.from == peers.me && ++n.claims > 1 && (n.claims < 6 || n.claims % 8 == 0)) give.add(n)
            } else if (late == null && !has && n.from != p.member && n.to != peers.me && n.time < now - 60_000 && tribe.byDevice(n.to) != null) then.add(n) // it is taking long: more hands
        }
        give.addAll(then)
        if (give.isEmpty()) return
        later(200L + Keys.RANDOM.nextInt(1200)) {
            var sent = 0
            val pending = HashSet(mail.all())
            for (n in give) if (n.heard < now && pending.contains(n) && sent++ < 40) { // unless another phone was quicker
                n.heard = world.now()
                send(Packet.NOTE, n.pack(), late ?: current())
            }
        }
    }

    private fun keepMail(n: Note, now: Long, late: Boolean) {
        if (late && !n.door || n.from == peers.me) return
        val stranger = tribe.byDevice(n.from) == null
        if (n.to != peers.me && (stranger || late)) return
        if (n.to == peers.me && peers.ready(n.from) && !genuine(n)) return
        if (mail.add(n, now, stranger)) {
            dirtyMail = true
            keep()
            if (n.to == peers.me) unseal(n)
        }
        confirm(n) // say so even if we knew: whoever sent it did not
    }

    /** Can we open it, and does its lock fit what we would show? Then nobody has touched it on the way. */
    private fun genuine(n: Note): Boolean {
        val proof = peers.proof(n.from, n.about())
        if (proof == null || !n.fits(proof) || peers.crypt(false, n.from, n.about(), n.sealed) == null) return false
        n.proof = proof
        return true
    }

    /** Tells the others that an envelope has arrived, with the proof that only its reader could have. */
    private fun confirm(n: Note) {
        got[n.id] = mail.proof(n.id) ?: return
        if (n.door) gotDoor = true
        if (answering) return
        answering = true
        later(300L + Keys.RANDOM.nextInt(900)) {
            answering = false
            val full = ArrayList<ByteArray>()
            for (some in got.entries.chunked(Packet.CHUNK / 24)) {
                val b = ByteBuffer.allocate(Packet.CHUNK)
                for ((id, proof) in some) b.putLong(id).put(proof)
                full.add(b.array())
            }
            for (k in doors(gotDoor)) for (x in full) send(Packet.GOT, x, k)
            got.clear()
            gotDoor = false
        }
    }

    /** Receipts. Whoever brings them, each one proves itself: only the reader of the envelope could make it. */
    private fun arrived(receipts: ByteArray) {
        val shown = HashMap<Long, ByteArray>()
        val b = ByteBuffer.wrap(receipts)
        while (b.remaining() >= 24) {
            val id = b.getLong()
            shown[id] = read(b, ByteArray(16))
        }
        for (n in mail.all()) {
            val proof = shown[n.id]
            if (proof == null || n.to == peers.me || !n.fits(proof)) continue
            delivered(n, proof)
            if (n.from == peers.me) push(n.to)
        }
    }

    /** That phone is here and reading: it gets the next envelopes at once. */
    private fun push(device: Long) {
        if (!pushing.add(device)) return
        later(400) {
            pushing.remove(device)
            settle(device)
            var sent = 0
            for (n in mail.all()) if (n.to == device && n.from == peers.me && world.now() - n.heard > 15_000 && sent++ < 20) {
                n.heard = world.now()
                send(n)
            }
        }
    }

    /** An envelope is where it had to go: nobody needs to carry it any more. */
    private fun delivered(n: Note, proof: ByteArray) {
        mail.done(n, proof)
        dirtyMail = true
        keep()
        val i = story.get(n.item)
        val who = tribe.byDevice(n.to)
        if (i == null || who == null || !i.reached.add(who.id)) return
        story.touch(i)
        world.changed()
    }

    private fun unseal(n: Note) {
        n.opened = true // before reading it: what it says may send us back here
        n.opened = genuine(n) && reads(n)
        if (!n.opened) {
            if (peers.ready(n.from) && !genuine(n)) mail.done(n, ByteArray(16)) // the keys are here, and they do not open it: a forgery
            return
        }
        dirtyMail = true
        keep()
        confirm(n)
    }

    /** Reads what is inside. False if the keys, or something else that has to come first, are still on their way. */
    private fun reads(n: Note): Boolean {
        val raw = peers.crypt(false, n.from, n.about(), n.sealed) ?: return peers.ready(n.from) // with the keys in hand, it is a forgery
        val from = tribe.byDevice(n.from)
        val boss = from != null && from.admin || me == 0 && n.from == inviter
        val b = ByteBuffer.wrap(raw)
        val kind = b.get().toInt()
        when {
            kind == CLAIM -> letIn(n.from, b)
            kind == FAR -> if (me == 0 && n.from == inviter) {
                farAt = world.now()
                world.changed()
                world.later({ world.changed() }, 15_500) // perhaps nobody asks any more
            }
            kind == TRIBE && boss -> {
                val people = Tribe.read(read(b, ByteArray(b.remaining())))
                // Once we know who we are, only a known admin may send the rest of the list.
                // Wait for the inviter's part first. settle below then reads the waiting parts.
                if (from == null && people.none { it.device == inviter && it.admin && !it.gone }) return false
                for (p in people) absorb(p, false)
                offered?.let { if (!closed) consider(it.first, it.second) }
                settle(n.from)
                hello()
            }
            closed -> return true
            kind == FAMILY && boss -> first.unparcel(b, world.now())?.let { consider(it, n.time) }
            from == null || me == 0 -> return false // not until an admin says who that is
            else -> return told(n, kind, from, b, raw)
        }
        return true
    }

    /** What somebody we know tells us. */
    private fun told(n: Note, kind: Int, from: Tribe.Person, b: ByteBuffer, raw: ByteArray): Boolean {
        when {
            kind in SAID -> Item.unpack(raw)?.let { entry ->
                n.item = entry.id
                take(entry, from)
                val kept = story.get(entry.id)
                if (kept != null && kept.kind == Item.DELETED && kept.author == entry.author) mail.done(n, n.proof)
            }
            kind == OFFER && !sources.containsKey(n.from) -> {
                if (!first.returning()) return true // we have lost nothing: nobody has a past to give us
                if (!world.near(n.from)) return false // it comes back when we meet
                sources[n.from] = Story.place(0, 0)
                dirtyTribe = true
                askHistory(n.from, 6)
            }
            kind == ASK -> giveHistory(from, b)
            kind == END -> nextHistory(n.from, b)
            kind == SERVER && from.admin -> {
                val s = Server.unpack(b, world.now())
                if (s != null && s.beats(server)) go(if (s.now == server.now) s else Server(s.number, s.now, server.now, world.now()))
            }
            kind == PASSING && from.admin -> if (!passing && world.now() - welcomed < TICKET) passing(true) // only whoever has just come in believes it
            kind == SEAL -> return hearSeal(from, b)
            kind == RUNS -> {
                versions[from.id] = max(0, b.getInt())
                val all = ByteBuffer.allocate(8 * versions.size)
                for ((person, version) in versions) all.putInt(person).putInt(version)
                disk.save("versions", all.array())
                world.changed()
            }
            kind == UPDATE && from.admin -> {
                val a = Approval(b.getInt(), hex(read(b, ByteArray(32))))
                a.by = from.id
                a.at = n.time
                val before = approved()
                val theirs = approvals[from.id]
                if (theirs == null || a.at > theirs.at) { // an admin may change their mind, also to an older version
                    approvals[from.id] = a
                    dirtyTribe = true
                    val after = approved()
                    if (after != null && !after.same(before)) world.news(APPROVED, from)
                }
            }
            else -> return parts.firstOrNull { it.knows(kind) }?.hear(kind, from, b) ?: true
        }
        return true
    }

    /**
     * The latest key counts, and of two made in the same second, that of the higher number. But if whoever made ours
     * is no longer an admin, the word of one who is counts more.
     */
    private fun consider(k: Keys, sent: Long) {
        val now = current()
        val maker = tribe.byDevice(now.inviter)
        val newer = k.epoch > now.epoch || k.epoch == now.epoch && k.inviter > now.inviter
        val better = now.epoch != 0 && k.epoch != now.epoch && (maker == null || !maker.admin) && sent / 1000 > now.epoch
        if (!newer && !better) {
            if (k.epoch != now.epoch) offered = Pair(k, sent)
            return
        }
        offered = null
        adopt(k)
        hello()
    }

    /** Somebody with one of our tickets is at the door. */
    private fun letIn(device: Long, b: ByteBuffer) {
        val t = read(b, ByteArray(6))
        val kind = b.get().toInt() and 255
        val called = Packet.fit(Note.clean(read(b, ByteArray(Packet.NAME))).replace("\n", " "))
        if (tribe.byDevice(device) != null) { // already in, and the news got lost
            tell(device)
            return
        }
        if (knocking.containsKey(device)) {
            if (!sure(device)) hand(device, inside(FAR, ByteArray(6)))
            return
        }
        if (!inviting()) return
        for (k in ring) if (k.ticket.contentEquals(t) && k.epoch == 0) k.until = world.now() + Keys.DAY // time to come in
        val good = tickets.remove(hex(t)) ?: return // it works once
        val new = good[0] == 0L
        val id = if (new) Tribe.number(device) else good[0].toInt()
        val was = tribe.get(id)
        if (new && (was != null && !was.gone || tribe.people().size >= Item.PEOPLE)) return
        val p = Tribe.Person()
        p.id = id
        p.device = device
        p.name = if (new || was == null) called else was.name
        p.animal = if (new || was == null) kind else was.animal
        p.seen = world.now()
        if (new) newcomers.add(device)
        saveRing()
        // Whoever has the QR, or a photo of it, could be anybody: the admin says whether it is the person in front of them.
        knocking[device] = p
        saveKnocking()
        world.news(KNOCK, p)
        world.changed()
    }

    /** Phones that have scanned one of our QRs, and wait for us to say who they are. */
    @Synchronized
    fun knocking(): MutableList<Tribe.Person> {
        if (knocking.values.removeIf { world.now() - it.seen > Keys.DAY || !admin() }) saveKnocking()
        newcomers.retainAll(knocking.keys)
        return ArrayList(knocking.values)
    }

    // ---------------------------------------------------------------- is it really them?

    /** A voice, a face or a photo of a QR can be forged from far away. So whoever wants to come in has to be next to us. */
    @Synchronized
    fun sure(device: Long) = world.near(device) || passing && newcomers.contains(device) // somebody new. Nobody takes the place of another from afar

    /** How long a QR is good for. One that travels as a photo needs longer to arrive. */
    private fun ticket() = if (passing) 6 * TICKET else TICKET

    private fun passing(yes: Boolean) {
        passing = yes
        disk.save("passing", byteArrayOf(1))
        world.changed()
    }

    private fun forgetKnock(device: Long): Tribe.Person? {
        newcomers.remove(device)
        return knocking.remove(device)
    }

    /** At the door, and too far from whoever invited us. */
    @Synchronized
    fun far() = me == 0 && farAt != 0L && world.now() - farAt <= 15_000

    /** We came back on another phone, and have nothing that is only between this person and us. */
    @Synchronized
    fun misses(person: Int) = me != 0 && first.returning() && story.since(0).none { !it.family && it.isFor(person) }

    /** The question must survive a restart: the QR worked once, and does not work again. */
    private fun saveKnocking() {
        val b = ByteBuffer.allocate(knocking.size * (8 + 4 + 8 + 1 + 1 + Packet.NAME))
        for (p in knocking.values) b.putLong(p.device).putInt(p.id).putLong(p.seen).put(p.animal.toByte())
            .put(if (newcomers.contains(p.device)) 1 else 0).put(p.name.toByteArray().copyOf(Packet.NAME))
        disk.save("knocking", b.array())
    }

    private fun waiting(saved: ByteArray?) {
        val b = ByteBuffer.wrap(saved ?: ByteArray(0))
        while (b.hasRemaining()) {
            val p = Tribe.Person()
            p.device = b.getLong()
            p.id = b.getInt()
            p.seen = b.getLong()
            p.animal = b.get().toInt() and 255
            if (b.get().toInt() == 1) newcomers.add(p.device)
            p.name = Note.clean(read(b, ByteArray(Packet.NAME)))
            knocking[p.device] = p
        }
    }

    /** "Yes, it is them": in they come, with their name, or their place back. Until then they have nothing. */
    @Synchronized
    fun letIn(device: Long, yes: Boolean) {
        if (yes && !sure(device)) return // not even in a hurry
        val newcomer = newcomers.contains(device)
        val k = forgetKnock(device)
        saveKnocking()
        world.changed()
        if (!yes || k == null || !admin() || world.now() - k.seen > Keys.DAY) return
        val was = tribe.get(k.id)
        if (newcomer && (was != null && !was.gone || tribe.people().size >= Item.PEOPLE)) return
        if (!newcomer && was == null) return
        val p = tribe.draft(k.id, world.now())
        p.device = device
        p.gone = false
        if (newcomer) {
            p.name = k.name
            p.animal = k.animal
        }
        p.seen = world.now()
        decide(p)
    }

    /** A message for us. */
    private fun take(i: Item, from: Tribe.Person) {
        if (!i.isFor(me)) return
        val source = sources.containsKey(from.device)
        val history = i.author != from.id // only someone who is giving us our past may hand us the words of others
        if (history && !source) return
        if (history && (!i.isFor(from.id) || i.time > welcomed + Keys.SKEW)) return // a history holds what its giver was told, before we came back
        if (i.time > world.now() + Keys.SKEW) return
        if (source) batch.getOrPut(from.device) { TreeSet() }.add(Story.place(i.time, i.id))
        val previous = story.get(i.id)
        val owner = i.voice?.let { story.byVoice(it) }
        if (i.kind == Item.DELETED) {
            // History sources may supply old words, never revoke another person's words.
            if (from.id != i.author || i.author == me) return
            if (previous != null && (previous.author != from.id || previous.kind == Item.DELETED
                    || previous.time != i.time || previous.family != i.family || !previous.list.contentEquals(i.list))) return
            if (previous == null && owner != null) return
            erase(previous, previous?.marker() ?: i)
            return
        }
        if (previous != null && previous.unsure && !history && previous.author == i.author) { // the author's own word at last
            if (previous.pack().contentEquals(i.pack())) {
                previous.unsure = false
                story.touch(previous)
                keep()
                world.changed()
                return
            }
            story.delete(previous) // somebody had changed it
        }
        i.unsure = history && i.author != me
        i.guest = !history && unproven.contains(from.device)
        if (previous != null && previous.kind == Item.DELETED && previous.author != i.author && from.id == i.author) story.delete(previous)
        if (taken(i)) return
        val old = history || source || i.time < world.now() - Mail.KEEP
        if (old) for (p in i.list) { // long since delivered
            i.sent.add(p)
            i.reached.add(p)
        }
        i.fresh = !old
        if (i.kind == Item.VOICE) i.length = max(0, voices.clip(i.voice!!).end)
        if (!story.add(i)) return
        keep()
        world.arrived(i)
        if (i.kind == Item.VOICE) { // pieces that came before the key
            val voice = i.voice!!
            val have = voices.clip(voice).have
            var n = have.nextSetBit(0)
            while (n >= 0) {
                if (sound(i, n) == null) voices.drop(voice, n) // not the author's: the real one can still come
                else say(i, n)
                n = have.nextSetBit(n + 1)
            }
            finished(voice)
        }
        if (i.media()) pull()
        world.changed()
    }

    /** A recording belongs to the message that named it, not to whoever names it next. A deletion plays nothing: it stays, but keeps nothing. */
    private fun taken(i: Item): Boolean {
        val owner = story.byVoice(i.voice ?: return false)
        return owner != null && owner.kind != Item.DELETED && (owner.id != i.id || owner.author != i.author)
    }

    // ---------------------------------------------------------------- recordings

    private fun listen(p: Packet, now: Long) {
        val sealed = p.audio + p.tag
        val i = story.byVoice(p.voice)
        if (i != null && crypt(false, i.key!!, p.n, sealed) == null) return // not genuine
        if (!voices.put(p.voice, p.n, sealed, now)) return
        if (i == null) keepStrange(Voices.name(p.voice))
        else strange.remove(Voices.name(p.voice))
        if (i != null) say(i, p.n)
        else if (!p.voice.contentEquals(puzzle)) { // perhaps the envelope with the key got lost: a hello brings it
            puzzle = p.voice
            for (wait in longArrayOf(400, 1800)) later(wait) { if (story.byVoice(p.voice) == null) hello() }
        }
    }

    /** Recordings whose message we do not have may be for others, but there cannot be any number of them. */
    private fun keepStrange(voice: String) {
        if (!strange.add(voice) || strange.size <= STRANGE) return
        strange.removeIf { story.knows(it) }
        while (strange.size > STRANGE) {
            val oldest = strange.first()
            strange.remove(oldest)
            voices.delete(oldest)
        }
    }

    private fun say(i: Item, n: Int) {
        sound(i, n)?.let { world.piece(i, n, it) }
    }

    private fun finished(voice: ByteArray) {
        val i = story.byVoice(voice)
        val c = voices.clip(voice)
        if (i == null || c.end < 0) return
        if (!i.whole && voices.spoilt(voice)) {
            again(i)
            failed(i.id)
            return
        }
        if (i.length != c.end || i.whole != c.whole()) {
            i.length = c.end
            i.whole = c.whole()
            story.touch(i)
            keep()
        }
        world.over(i)
        world.changed()
    }

    // ---------------------------------------------------------------- asking for what is missing, without wearing out the battery

    private fun due(what: Long): Boolean {
        val t = tries[what]
        return t == null || world.now() >= t[1]
    }

    private fun failed(what: Long) {
        val t = tries.getOrPut(what) { LongArray(2) }
        t[1] = world.now() + PAUSE[min(t[0], PAUSE.size - 1L).toInt()]
        t[0]++
        world.changed()
    }

    /** Asks for the recordings we should have but do not, one at a time. Called only when another phone has just greeted us. */
    private fun fetch() {
        val now = world.now()
        if (fetching != null || closed) return
        for (i in story.since(now - Voices.KEEP)) if (i.kind == Item.VOICE && !i.whole && due(i.id)) {
            val voice = i.voice!!
            val c = voices.clip(voice)
            if (c.whole()) finished(voice)
            if (c.whole() || now - c.heard < 4000 || now - i.time < 4000) continue
            fetching = voice
            fetchMore(i, 3)
            return
        }
    }

    private fun fetchMore(i: Item, left: Int) {
        if (i.withdrawn) return
        val voice = i.voice!!
        val c = voices.clip(voice)
        val has = c.have.cardinality()
        if (c.whole()) {
            fetching = null
            tries.remove(i.id)
            finished(voice) // or it was not the author's, and we try later
            fetch()
            return
        }
        if (left == 0) {
            fetching = null
            failed(i.id)
            return
        }
        val p = packet(Packet.WANT)
        p.voice = voice
        p.n = c.end
        c.have.toByteArray().copyInto(p.audio)
        world.send(p, Keys.random(16), 0, current())
        later(4000) { fetchMore(i, if (voices.clip(voice).have.cardinality() > has) 3 else left - 1) }
    }

    /** How many messages we know of and could not get. Nothing while we are still busy getting them. */
    @Synchronized
    fun missing(): Int {
        if (me == 0 || closed || fetching != null || pulling != null || asking.isNotEmpty()) return 0
        val now = world.now()
        return story.since(now - Voices.KEEP).count { it.kind == Item.VOICE && missing(it) } +
            story.partial().count { missing(it) } +
            sources.keys.count { tries.containsKey(it) } + // a history that stopped half way
            mail.all().count { it.to == peers.me && !it.opened && now - it.time > LATE && tribe.byDevice(it.from) != null } // sealed envelopes whose key never came
    }

    @Synchronized
    fun missing(i: Item): Boolean {
        val age = world.now() - i.time
        if (i.media()) return !i.whole && pulling !== i && age > LATE && (i.kind == Item.PHOTO || age < Voices.KEEP && wished.contains(i.id))
        return i.kind == Item.VOICE && !i.whole && fetching == null && age > LATE && age < Voices.KEEP
    }

    /** The person asks for one more try, now. */
    @Synchronized
    fun retry() {
        tries.clear()
        hello()
        fetch()
        pull()
        for (device in ArrayList(sources.keys)) askHistory(device, 6)
        world.changed()
    }

    // ---------------------------------------------------------------- photos and videos

    // Nobody is sent a photo without asking. The message says that it exists, and each phone fetches it from somebody
    // on the list: the author first, then the others. Photos come by themselves, videos only over a free connection or if tapped.

    /** Seals a photo or a video, keeps it, and tells the others that it is here. Null if there is no room for it. */
    @Throws(IOException::class)
    fun share(kind: Int, from: InputStream, size: Int, wide: Int, high: Int, to: Set<Int>): Item? {
        val i = synchronized(this) {
            if (me == 0 || closed || size < 1 || size > Item.MOST) return null
            item(kind, to)
        }
        val voice = Keys.random(16)
        val key = Keys.random(32)
        i.voice = voice
        i.key = key
        i.size = size
        i.wide = wide
        i.high = high
        for (n in 0 until i.pieces()) {
            val piece = ByteArray(Packet.BIG)
            val want = min(Packet.BIG, size - n * Packet.BIG)
            var at = 0
            while (at < want) {
                val r = from.read(piece, at, want - at)
                if (r < 0) throw EOFException()
                at += r
            }
            val sealed = crypt(true, key, n, piece)!!
            synchronized(this) {
                if (!media.put(voice, n, sealed, world.now())) {
                    media.delete(voice)
                    return null
                }
            }
        }
        synchronized(this) {
            media.end(voice, i.pieces())
            media.print(voice, i.pieces())?.let { media.seal(voice, it) }
            i.whole = true
            story.add(i)
            deliver(i)
            keep()
        }
        world.changed()
        return i
    }

    /** Part of a photo or video, opened. For players, which jump about. Returns how many bytes, or -1 at the end. */
    fun read(i: Item, at: Long, into: ByteArray, offset: Int, size: Int): Int {
        var done = 0
        while (done < size && at + done < i.size) {
            val here = at + done
            val n = (here / Packet.BIG).toInt()
            val from = (here % Packet.BIG).toInt()
            val sealed = synchronized(this) { media.get(i.voice!!, n) } ?: break
            val piece = crypt(false, i.key!!, n, sealed) ?: break
            val k = min(size - done, min(Packet.BIG - from, (i.size - here).toInt()))
            piece.copyInto(into, offset + done, from, from + k)
            done += k
        }
        return if (done == 0 && size > 0) -1 else done
    }

    /** How much of it is here, in percent. */
    @Synchronized
    fun progress(i: Item): Int = if (i.whole) 100 else media.clip(i.voice!!).have.cardinality() * 100 / i.pieces()

    /** "Yes, bring me that video, whatever it costs." */
    @Synchronized
    fun wish(i: Item) {
        wished.add(i.id)
        tries.remove(i.id)
        pull()
        world.changed()
    }

    private fun pull() {
        if (pulling != null || closed || me == 0) return
        val now = world.now()
        for (i in story.partial()) {
            val video = i.kind == Item.VIDEO
            if (video && now - i.time > Voices.KEEP || video && !wished.contains(i.id) && !world.roomy() || !due(i.id)) continue
            lenders = ArrayList()
            for (id in i.list) {
                val p = tribe.get(id)
                if (id == me || p == null || p.gone || !p.awake(now)) continue
                lenders.add(if (id == i.author) 0 else lenders.size, p.device)
            }
            if (lenders.isEmpty()) continue
            pulling = i
            silences = 0
            world.follow(i.voice!!, true)
            borrow(i)
            return
        }
    }

    private fun borrow(i: Item) {
        val voice = i.voice!!
        val c = media.clip(voice)
        media.end(voice, i.pieces())
        if (media.spoilt(voice)) {
            again(i)
            failed(i.id)
            stop()
            return
        }
        if (c.whole()) {
            i.whole = true
            story.touch(i)
            tries.remove(i.id)
            wished.remove(i.id)
            stop()
            return
        }
        if (silences >= max(6, 3 * lenders.size)) { // everybody was asked three times, and a single one six
            failed(i.id)
            stop()
            return
        }
        val base = c.have.nextClearBit(0)
        val p = packet(Packet.WANT)
        p.voice = voice
        p.n = base
        ByteBuffer.wrap(p.tag).putLong(lenders[silences % lenders.size]).put(1)
        c.have.get(base, base + 8 * Packet.CHUNK).toByteArray().copyInto(p.audio)
        came = 0
        lastCame = world.now()
        world.send(p, Keys.random(16), 0, current())
        watch(++round)
    }

    /** Asks again as soon as the pieces stop coming: soon if some came, later if nobody answered. */
    private fun watch(mine: Int) {
        later(400) {
            val i = pulling
            val quiet = world.now() - lastCame
            if (round == mine && i != null) {
                if (came > 0 && quiet > 600) {
                    silences = 0
                    borrow(i)
                } else if (came == 0 && quiet > 3000) {
                    silences++ // somebody else, next time
                    borrow(i)
                } else watch(mine)
            }
        }
    }

    private fun stop() {
        pulling?.let { world.follow(it.voice!!, false) }
        pulling = null
        round++
        keep()
        world.changed()
        later(50) { pull() }
    }

    /** Somebody asks us for pieces. Only people on the list get them. */
    private fun lend(p: Packet, who: Tribe.Person?) {
        if (who == null || closed || ByteBuffer.wrap(p.tag).getLong() != peers.me) return
        val i = story.byVoice(p.voice)
        if (i == null || !i.media() || !i.isFor(who.id) || !i.family && unproven.contains(who.device)) return
        val has = BitSet.valueOf(p.audio)
        val have = media.clip(p.voice).have
        val stream = Keys.random(16)
        var sent = 0
        var n = max(0, p.n) - 1
        while (sent < LOAN) {
            n = have.nextSetBit(n + 1)
            if (n < 0 || n >= p.n + 8 * Packet.CHUNK) break
            if (has.get(n - p.n)) continue
            val sealed = media.get(p.voice, n) ?: continue
            val out = packet(Packet.PIECE)
            out.voice = p.voice
            out.n = n
            out.audio = sealed.copyOf(Packet.BIG)
            out.tag = sealed.copyOfRange(Packet.BIG, sealed.size)
            out.near = p.offline || !online
            world.send(out, stream, sent++, current())
        }
    }

    private fun receive(p: Packet, now: Long) {
        val i = if (p.big()) story.byVoice(p.voice) else null
        if (i == null || !i.media() || i.whole || p.n < 0 || p.n >= i.pieces()) return
        val sealed = p.audio + p.tag
        if (crypt(false, i.key!!, p.n, sealed) == null || !media.put(p.voice, p.n, sealed, now) || pulling !== i) return
        if (came++ == 0) tries.remove(i.id) // it moves: the next stumble is a first one again
        lastCame = now
        silences = 0
        val left = i.pieces() - media.clip(p.voice).have.cardinality()
        if (came >= LOAN || left == 0) borrow(i)
        if (left % 64 == 0) world.changed()
    }

    private fun serve(p: Packet, now: Long) {
        if (tribe.byDevice(p.member) == null || closed) return
        val c = voices.clip(p.voice)
        val lacks = c.have.clone() as BitSet
        lacks.andNot(BitSet.valueOf(p.audio.copyOf((Ear.MAX + 7) / 8)))
        if (lacks.isEmpty() && (c.end < 0 || p.n == c.end)) return
        // the author first: theirs are the true ones
        later(if (story.byVoice(p.voice)?.author == me) 50L else 200L + Keys.RANDOM.nextInt(1000)) {
            if (!retired(p.voice) && c.heard <= now) answer(p.voice, lacks, c.end) // or else another phone is already answering
        }
    }

    private fun answer(voice: ByteArray, lacks: BitSet, count: Int) {
        val stream = Keys.random(16)
        var sent = 0
        var n = lacks.nextSetBit(0)
        while (n >= 0 && sent < 60) {
            voices.get(voice, n)?.let { world.send(spoken(voice, n, it), stream, sent++, current()) }
            n = lacks.nextSetBit(n + 1)
        }
        if (count < 0) return
        val end = packet(Packet.OVER)
        end.voice = voice
        end.n = count
        world.send(end, stream, sent, current())
    }

    // ---------------------------------------------------------------- giving a history back

    private fun askHistory(device: Long, left: Int) {
        val at = sources[device]
        if (at == null || !peers.ready(device) || !due(device) || left == 6 && !asking.add(device)) return
        if (left == 0) {
            asking.remove(device)
            failed(device)
            return
        }
        hand(device, inside(ASK, at.toByteArray()))
        later(5000) { if (at == sources[device]) askHistory(device, left - 1) }
    }

    private fun giveHistory(p: Tribe.Person, b: ByteBuffer) {
        if (!trusted.contains(p.device)) return
        val at = place(b) ?: return
        val some = story.with(p.id, at, BATCH, me)
        for (i in some) {
            hand(p.device, i.pack())
            sealOf(i)?.let { hand(p.device, it) }
        }
        val end = some.lastOrNull()?.let { Story.place(it.time, it.id) } ?: at
        hand(p.device, inside(END, ByteBuffer.allocate(64 + 4).put(at.toByteArray()).put(end.toByteArray()).putInt(some.size).array()))
    }

    private fun nextHistory(device: Long, b: ByteBuffer) {
        val from = place(b)
        val to = place(b)
        if (from == null || to == null || from > to) return
        val count = b.getInt()
        val came = batch[device] ?: TreeSet()
        if (from != sources[device] || came.subSet(from, false, to, true).size < count) return // some got lost: the timer asks again
        dirtyTribe = true
        batch.remove(device)
        asking.remove(device)
        tries.remove(device)
        if (count == 0) sources.remove(device)
        else {
            sources[device] = to
            askHistory(device, 6)
        }
        keep()
        fetch()
        world.changed()
    }

    // ---------------------------------------------------------------- looking back

    @Synchronized
    fun circle(circle: Long, search: String): MutableList<Item> = story.circle(circle, search)

    @Synchronized
    fun circles(): MutableList<Item> = story.circles()

    /** Have we said something, and has somebody else? Then the first steps are over. */
    @Synchronized
    fun talked() = story.talked(me)

    @Synchronized
    fun fresh() = story.fresh(null)

    /** Has anything that we said since then not reached everybody? */
    @Synchronized
    fun unanswered(since: Long) = story.since(since).any { i -> i.author == me && i.kind != Item.DELETED && i.list.any { it != me && !i.reached.contains(it) } }

    /** How somebody's animal is. */
    @Synchronized
    fun bond(person: Int): Bond {
        val state = (story.changes + days.changes) * 100_000_000L + world.now() / 3_600_000
        if (state != bonded) bonds = Bond.of(me, story.all(), days.all(), world.now())
        bonded = state
        return bonds[person] ?: Bond()
    }

    @Synchronized
    fun waiting(author: Int): IntArray = story.waiting(author)

    /** What waits for everybody or a group, if it is shared. Or else what is only between two. */
    @Synchronized
    fun fresh(shared: Boolean) = story.fresh(shared)

    /** What waits from one person, only for us. */
    @Synchronized
    fun fresh(person: Int) = story.fresh(circle(setOf(person)))

    @Synchronized
    fun fresh(circle: Long) = story.fresh(circle)

    @Synchronized
    fun unread(circle: Long): MutableList<Item> = story.unread(circle)

    @Synchronized
    fun waiting(): MutableSet<Long> = story.waiting()

    /** Somebody has listened to it to the end. */
    @Synchronized
    fun listened(i: Item) {
        if (!i.fresh || story.get(i.id) !== i) return
        i.fresh = false
        story.touch(i)
        keep()
    }

    @Synchronized
    fun read(circle: Long) {
        val some = story.circle(circle, "").filter { it.fresh }
        for (i in some) {
            i.fresh = false
            story.touch(i)
        }
        if (some.isNotEmpty()) keep()
    }

    @Synchronized
    fun delete(i: Item) {
        if (closed || me == 0 || i.author != me || story.get(i.id) !== i || i.kind == Item.DELETED) return
        val marker = i.marker()
        erase(i, marker)
        deliver(marker)
        save()
    }

    private fun retired(voice: ByteArray) = story.byVoice(voice)?.kind == Item.DELETED

    // Keep the marker as long as the conversation. History has no age limit.
    private fun erase(old: Item?, marker: Item) {
        if (old != null) {
            old.withdrawn = true
            if (pulling === old) stop()
            if (old.voice != null && fetching.contentEquals(old.voice)) fetching = null
            story.delete(old)
            for (n in mail.all()) if (n.item == old.id && (n.from == peers.me || n.to == peers.me)) mail.done(n, n.proof)
            dirtyMail = true
            for (p in parts) p.erased(old)
            world.removed(old)
        }
        story.add(marker)
        tries.remove(marker.id)
        wished.remove(marker.id)
        marker.voice?.let {
            strange.remove(Voices.name(it))
            voices.delete(it)
            media.delete(it)
        }
        save()
        world.changed()
    }

    /** What the newcomer shows the admin who invited them: the same numbers the admin sees. */
    @Synchronized
    fun doorCode(): String? = if (me == 0) peers.code(inviter) else null

    @Synchronized
    fun returning() = sources.isNotEmpty()

    /** The conversation with these people: what Item.circle() will say of a message to them. */
    @Synchronized
    fun circle(to: Set<Int>): Long {
        if (to.isEmpty()) return 0
        val list = TreeSet(to)
        list.add(me)
        return Item.circle(list.toIntArray())
    }

    @Synchronized
    fun daily() {
        follow()
        settled()
        val old = world.now() - Voices.KEEP
        voices.forgetOld(world.now())
        for (i in story.since(old - 10 * Keys.DAY)) if (i.kind == Item.VIDEO && i.time < old) media.delete(i.voice!!)
    }

    companion object {
        // news
        const val JOINED = 1
        const val MOVED = 2
        const val REPLACED = 3
        const val EXPELLED = 4
        const val WELCOME = 5
        const val APPROVED = 6
        const val KNOCK = 7

        // What an envelope can hold, besides a message. The parts have others. 15 and 17 were the four words of versions 1.26 to 1.29
        private val SAID = setOf(Item.TEXT, Item.VOICE, Item.PHOTO, Item.VIDEO, Item.OUTING, Item.DELETED)
        private const val CLAIM = 3
        private const val TRIBE = 4
        private const val OFFER = 5
        private const val ASK = 6
        private const val END = 7
        private const val UPDATE = 8
        private const val FAMILY = 11
        private const val SERVER = 13
        private const val SEAL = 14
        private const val FAR = 16
        private const val RUNS = 21
        private const val PASSING = 25

        const val TICKET = 10 * 60_000L
        private const val BATCH = 20
        private const val KNOCKS = 24
        private const val STRANGE = 100
        private const val LATE = 5 * 60_000L
        private const val LOAN = 48 // pieces per request, 55 KB

        /** What we could not get, and when it is worth asking again: after 1 minute, 10 minutes, an hour, then every 6 hours. */
        private val PAUSE = longArrayOf(60_000, 10 * 60_000, 60 * 60_000, 6 * 60 * 60_000)

        @JvmStatic
        fun inside(kind: Int, data: ByteArray): ByteArray = ByteBuffer.allocate(Note.INSIDE).put(kind.toByte()).put(data).array()

        @JvmStatic
        fun read(b: ByteBuffer, into: ByteArray): ByteArray {
            b.get(into)
            return into
        }

        @JvmStatic
        fun nobody(): Set<Int> = emptySet()

        /** Each recording has its own key, so the number of the piece is a nonce that never repeats. */
        private fun crypt(seal: Boolean, key: ByteArray, n: Int, data: ByteArray): ByteArray? = try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(if (seal) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(8, n).array()))
            c.doFinal(data)
        } catch (e: GeneralSecurityException) {
            null
        }

        /** A place in a history, or null if it is not one. */
        private fun place(b: ByteBuffer): String? {
            val s = String(read(b, ByteArray(32)), Charsets.ISO_8859_1)
            return if (s.matches(Regex("[0-9a-f]{32}"))) s else null
        }

        private fun plain(text: String) = text.trim { it <= ' ' }

        private fun hex(b: ByteArray) = b.joinToString("") { String.format("%02x", it) }

        private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
    }
}
