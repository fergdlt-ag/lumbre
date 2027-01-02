package app.lumbre

import android.os.SystemClock
import java.util.concurrent.CopyOnWriteArrayList

/**
 * One tribe on this phone: its keys, its memory and what we want to hear of it. Tribes know nothing of each other;
 * they only share the roads, which are Radio's.
 *
 * @param id on this phone only
 */
class Camp(@JvmField val radio: Radio, @JvmField val id: Int, keys: Keys) : Hearth.World {
    @JvmField val roads = Roads() // how its people reach us. Nobody of another tribe can say that they are near
    @JvmField val follows: MutableList<ByteArray> = CopyOnWriteArrayList()
    @Volatile @JvmField var call: String? = null // where the sound of our call passes
    @JvmField var nextCleanup = 0L // elapsed time, on the main thread
    @Volatile @JvmField var mute = SystemClock.elapsedRealtime() // none of its own places answers since then, or 0
    @Volatile @JvmField var glance = 0L // looking at the spare until
    @JvmField val hearth: Hearth

    init {
        val p = Vault.prefs(radio)
        hearth = Hearth(this, Vault.disk(radio, id), keys, p.getString("name", null) ?: "", p.getInt("animal", 0))
        hearth.version = Vault.version(radio)
        hearth.days.on(p.getBoolean("grow", true))
        if (!keys.isBlank() && hearth.holdsKeys()) Vault.save(radio, id, keys.blank()) // the secret lives on in the sealed files, and moves forward there
    }

    private fun given() = Vault.prefs(radio).getString("camp.$id", null) ?: ""

    /** What its owner calls it. Only on this phone. */
    fun name(): String = given().ifEmpty { radio.getString(R.string.my_tribe) }

    fun nameless() = given().isEmpty()

    fun call(name: String) {
        Vault.prefs(radio).edit().putString("camp.$id", name).apply()
        radio.changed()
    }

    fun pin(yes: Boolean) {
        Vault.prefs(radio).edit().putBoolean("camp.pin.$id", yes).apply()
        radio.changed()
    }

    /** When to hear it, from now on. */
    fun hear(mode: Int) {
        Vault.prefs(radio).edit().putInt("camp.ears.$id", mode).apply()
        radio.ears()
        radio.changed()
    }

    fun mode() = Vault.prefs(radio).getInt("camp.ears.$id", HERE)

    fun pinned() = Vault.prefs(radio).getBoolean("camp.pin.$id", false)

    /** Do we hear it now, if our ears are open? */
    fun audible() = mode() == ALWAYS || mode() == HERE && radio.here === this

    fun meets(place: String): Boolean {
        val s = hearth.server()
        return s.places().contains(place) || s.spare() == place
    }

    fun called(person: Int): String {
        val p = hearth.tribe.get(person)
        return if (p == null || p.name.isEmpty()) "?" else if (hearth.unproven(person)) radio.getString(R.string.maybe, p.name) else p.name
    }

    /** With the name of the tribe, if there are several. */
    fun title(text: String): String = if (radio.camps.size < 2) text else name() + " \u00b7 " + text

    // ---------------------------------------------------------------- what Hearth asks and tells

    override fun now() = radio.now()

    override fun send(p: Packet, stream: ByteArray, seq: Int, key: Keys) = radio.send(this, p, stream, seq, key)

    override fun keys() = radio.keys()

    override fun later(r: Runnable, ms: Long) = radio.later(r, ms)

    override fun changed() = radio.changed()

    override fun arrived(i: Item) = radio.arrived(this, i)

    override fun removed(i: Item) = radio.removed(this, i)

    override fun lifted(i: Item) {
        radio.lifted(this, i)
    }

    override fun canWarn() = radio.notices.canWarn()

    override fun back(i: Item) = radio.notices.back(this, i)

    override fun asked(by: Tribe.Person, t: Task) = radio.notices.asked(this, by, t)

    override fun alarm(t: Thing) = radio.notices.alarm(this, t)

    override fun places() = radio.relays.tune()

    override fun piece(i: Item, n: Int, audio: ByteArray) = radio.piece(this, i, n, audio)

    override fun over(i: Item) = radio.over(this, i)

    override fun news(what: Int, p: Tribe.Person) = radio.news(this, what, p)

    override fun near(device: Long) = radio.nearby.near(this, device)

    override fun roomy() = radio.roomy()

    override fun live(device: Long, body: ByteArray) = radio.phone.hear(this, device, body)

    override fun follow(media: ByteArray, yes: Boolean) = radio.follow(this, media, yes)

    companion object {
        // When we hear it: while we are in it, from anywhere, or only when we play it
        const val HERE = 0
        const val ALWAYS = 1
        const val REST = 2
    }
}
