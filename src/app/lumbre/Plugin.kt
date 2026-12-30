package app.lumbre

import android.content.Context
import android.content.pm.PackageManager
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.function.BiConsumer
import java.util.function.Consumer

/**
 * Something that Lumbre can do without. Off until somebody turns it on, for one tribe and on one phone: the one that is near the thing.
 * It is given nothing: neither messages, nor keys, nor who is in the tribe. It only says what its things say.
 *
 * One that needs no library is a class like this one. One that needs a library does not come in here: it would be an app of its own.
 *
 * @param name for people, like "about"
 */
abstract class Plugin(@JvmField val key: String, @JvmField val name: Int, @JvmField val about: Int) {
    /** @param busy it is there, but it does not speak with us */
    class Found(@JvmField val serial: Long, @JvmField val strength: Int, @JvmField val busy: Boolean)

    /** What Android has to allow. */
    abstract fun needs(): Array<String>

    /** Looks around for a moment. */
    abstract fun find(c: Context, then: Consumer<List<Found>>)

    /** Asks these how they are. What cannot be reached is left out. Not on the main thread, and it may take its time. */
    abstract fun read(c: Context, serials: List<Long>, says: BiConsumer<Long, Map<Int, Int>>)

    // ---------------------------------------------------------------- which ones are ours to read

    private fun key(camp: Camp) = "plugin.${camp.id}.$key"

    fun mine(camp: Camp): MutableList<Long> =
        (Vault.prefs(camp.radio).getString(key(camp), null) ?: "").split(",").filter { it.isNotEmpty() }.mapTo(ArrayList()) { it.toLong() }

    fun mine(camp: Camp, serial: Long, yes: Boolean) {
        val all = mine(camp)
        all.remove(serial)
        if (yes) all.add(serial)
        val e = Vault.prefs(camp.radio).edit()
        (if (all.isEmpty()) e.remove(key(camp)) else e.putString(key(camp), all.joinToString(","))).apply()
    }

    /** Its number in the tribe. It does not give away the serial number. */
    fun id(camp: Camp, serial: Long): Long =
        ByteBuffer.wrap(Keys.sure { MessageDigest.getInstance("SHA-256") }.digest("$key$serial@${camp.hearth.peers.me}".toByteArray())).getLong()

    companion object {
        @JvmField val ALL: List<Plugin> = listOf(Airthings())
        const val HOUR = 60 * 60_000L
        private var next = 0L
        private val QUIET = Executors.newSingleThreadExecutor()

        /** Once an hour. Radio calls this at every beat. */
        @JvmStatic
        fun beat(r: Radio) {
            if (SystemClock.elapsedRealtime() < next || ALL.all { p -> r.camps.all { p.mine(it).isEmpty() } }) return
            next = SystemClock.elapsedRealtime() + HOUR - 60_000
            now(r)
        }

        @JvmStatic
        fun now(r: Radio) {
            val wake = r.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lumbre:things")
            wake.acquire(3 * 60_000)
            QUIET.execute {
                try {
                    for (p in ALL) for (c in r.camps) ask(r, p, c)
                } catch (e: RuntimeException) { // Bluetooth went off half way: in an hour again
                    Log.w("lumbre", "things", e)
                } finally {
                    if (wake.isHeld) wake.release()
                }
            }
        }

        private fun ask(r: Radio, p: Plugin, c: Camp) {
            val mine = p.mine(c)
            if (mine.isEmpty() || p.needs().any { r.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return
            p.read(r, mine) { serial, says ->
                val id = p.id(c, serial)
                if (says.isNotEmpty()) for (t in c.hearth.things.list()) if (t.id == id) c.hearth.things.say(id, t.name, says) // its name was given when it was added
            }
        }
    }
}
