package app.lumbre

import java.nio.ByteBuffer

/**
 * Coming in. On one side, somebody with a QR who calls until the door opens. On the other, an admin who says whether it is
 * the person in front of them. Hearth calls these with its lock taken.
 */
class Door(private val h: Hearth) {
    // Ours, where others call
    private val tickets = HashMap<String, LongArray>()             // {person or 0, until}
    private val knocking = LinkedHashMap<Long, Tribe.Person>()     // scanned a QR, and wait for an admin to say who it is
    private val newcomers = HashSet<Long>()                        // of those, who came with a QR for somebody new

    // That of whoever invited us, where we call
    private var knocks = 0
    private var asked = 0L
    private var farAt = 0L                                         // when we were last told that we are too far

    // ---------------------------------------------------------------- we call

    /** Did nobody open the door? */
    fun lockedOut() = h.me == 0 && knocks >= patience()

    /** Two minutes for somebody to open, and ten once the admin's phone has answered: a person has to look, and say yes. */
    private fun patience() = if (h.doorCode() == null) KNOCKS else 5 * KNOCKS

    /** Until an admin lets us in, we keep calling, but not for ever. */
    fun knock() {
        if (h.me != 0 || knocks >= patience()) return // then the person decides
        knocks++
        h.hello()
        h.later(5000) { knock() }
        if (knocks == patience()) h.world.changed()
    }

    /** Shows our ticket, and says who we are. */
    fun claim(inviter: Long) {
        if (h.world.now() - asked <= 4000) return
        asked = h.world.now()
        h.hand(inviter, Hearth.inside(CLAIM, ByteBuffer.allocate(6 + 1 + Packet.NAME).put(h.first.ticket).put(h.animal.toByte()).put(h.name.toByteArray().copyOf(Packet.NAME)).array()))
        h.later(4500) { if (h.me == 0) h.settle(inviter) }
    }

    /** They say that we are too far. */
    fun toldFar() {
        farAt = h.world.now()
        h.world.changed()
        h.world.later({ h.world.changed() }, 15_500) // perhaps nobody asks any more
    }

    /** At the door, and too far from whoever invited us. */
    fun far() = h.me == 0 && farAt != 0L && h.world.now() - farAt <= 15_000

    // ---------------------------------------------------------------- others call

    /** A ticket for a QR: for a newcomer (0), or to give somebody their identity back on a new phone. */
    fun ticket(person: Int): ByteArray {
        val t = Keys.random(6)
        t[0] = (if (person == 0) t[0].toInt() and 1.inv() else t[0].toInt() or 1).toByte() // so that the new phone knows whether to ask for a name
        tickets[Hearth.hex(t)] = longArrayOf(person.toLong(), h.world.now() + good())
        return t
    }

    /** How long a QR is good for. One that travels as a photo needs longer to arrive. */
    fun good() = if (h.passing) 6 * Hearth.TICKET else Hearth.TICKET

    private fun inviting(): Boolean {
        tickets.values.removeIf { it[1] < h.world.now() }
        return h.admin() && tickets.isNotEmpty()
    }

    /** May somebody whom we do not know speak to us through the door? */
    fun hears(device: Long) = inviting() || knocking.containsKey(device)

    /** Somebody with one of our tickets is at the door. */
    fun claimed(device: Long, b: ByteBuffer) {
        val t = Hearth.read(b, ByteArray(6))
        val kind = b.get().toInt() and 255
        val called = Packet.fit(Note.clean(Hearth.read(b, ByteArray(Packet.NAME))).replace("\n", " "))
        if (h.tribe.byDevice(device) != null) { // already in, and the news got lost
            h.tell(device)
            return
        }
        if (knocking.containsKey(device)) {
            if (!sure(device)) h.hand(device, Hearth.inside(FAR, ByteArray(6)))
            return
        }
        if (!inviting()) return
        h.timeToComeIn(t)
        val good = tickets.remove(Hearth.hex(t)) ?: return // it works once
        val new = good[0] == 0L
        val id = if (new) Tribe.number(device) else good[0].toInt()
        val was = h.tribe.get(id)
        if (new && !room(was)) return
        val p = Tribe.Person()
        p.id = id
        p.device = device
        p.name = if (new || was == null) called else was.name
        p.animal = if (new || was == null) kind else was.animal
        p.seen = h.world.now()
        if (new) newcomers.add(device)
        h.saveRing()
        // Whoever has the QR, or a photo of it, could be anybody: the admin says whether it is the person in front of them.
        knocking[device] = p
        save()
        h.world.news(Hearth.KNOCK, p)
        h.world.changed()
    }

    /** Is there a place for somebody new? */
    private fun room(was: Tribe.Person?) = (was == null || was.gone) && h.tribe.people().size < Item.PEOPLE

    /** Phones that have scanned one of our QRs, and wait for us to say who they are. */
    fun knocking(): MutableList<Tribe.Person> {
        if (knocking.values.removeIf { h.world.now() - it.seen > Keys.DAY || !h.admin() }) save()
        newcomers.retainAll(knocking.keys)
        return ArrayList(knocking.values)
    }

    /** A voice, a face or a photo of a QR can be forged from far away. So whoever wants to come in has to be next to us. */
    fun sure(device: Long) = h.world.near(device) || h.passing && newcomers.contains(device) // somebody new. Nobody takes the place of another from afar

    /** "Yes, it is them": in they come, with their name, or their place back. Until then they have nothing. */
    fun letIn(device: Long, yes: Boolean) {
        if (yes && !sure(device)) return // not even in a hurry
        val newcomer = newcomers.remove(device)
        val k = knocking.remove(device)
        save()
        h.world.changed()
        if (!yes || k == null || !h.admin() || h.world.now() - k.seen > Keys.DAY) return
        val was = h.tribe.get(k.id)
        if (newcomer && !room(was) || !newcomer && was == null) return
        val p = h.tribe.draft(k.id, h.world.now())
        p.device = device
        p.gone = false
        if (newcomer) {
            p.name = k.name
            p.animal = k.animal
        }
        p.seen = h.world.now()
        h.decide(p)
    }

    // ---------------------------------------------------------------- the question must survive a restart: the QR worked once, and does not work again

    private fun save() {
        val b = ByteBuffer.allocate(knocking.size * (8 + 4 + 8 + 1 + 1 + Packet.NAME))
        for (p in knocking.values) b.putLong(p.device).putInt(p.id).putLong(p.seen).put(p.animal.toByte())
            .put(if (newcomers.contains(p.device)) 1 else 0).put(p.name.toByteArray().copyOf(Packet.NAME))
        h.disk.save("knocking", b.array())
    }

    fun load() {
        val b = ByteBuffer.wrap(h.disk.load("knocking") ?: ByteArray(0))
        while (b.hasRemaining()) {
            val p = Tribe.Person()
            p.device = b.getLong()
            p.id = b.getInt()
            p.seen = b.getLong()
            p.animal = b.get().toInt() and 255
            if (b.get().toInt() == 1) newcomers.add(p.device)
            p.name = Note.clean(Hearth.read(b, ByteArray(Packet.NAME)))
            knocking[p.device] = p
        }
    }

    companion object {
        const val CLAIM = 3
        const val FAR = 16
        private const val KNOCKS = 24
    }
}
