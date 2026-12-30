package app.lumbre

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Peaks, passes, huts and water, from the gazetteers of the Instituto Geográfico Nacional (NGBE, CC BY 4.0) and swisstopo (swissNAMES3D).
 * They are fetched once for each square, when there is coverage, and stay sealed on the phone.
 */
class Spots private constructor(private val disk: Disk) {
    private val hand = Executors.newSingleThreadExecutor() // one request at a time: they are guests there
    private val here = ConcurrentHashMap<Long, List<Spot>>()
    private val asked = HashMap<Long, Long>()                    // when it was, under the lock of the next one
    private val waiting = HashMap<Long, MutableSet<Runnable>>() // what is on its way, and whom to tell

    /** What is known around these places. The rest is fetched, and then somebody is told: once, if it is always the same "then". */
    fun around(places: List<IntArray>, metres: Double, then: Runnable?): MutableList<Spot> {
        val out = ArrayList<Spot>()
        for (cell in Spot.cells(places, metres, 9)) {
            val some = here[cell]
            if (some != null) out.addAll(some)
            else ask(cell, then)
        }
        return out
    }

    private fun ask(cell: Long, then: Runnable?) {
        val now = SystemClock.elapsedRealtime()
        synchronized(waiting) {
            val others = waiting[cell]
            if (others != null) { // it is on its way for somebody else
                if (then != null) others.add(then)
                return
            }
            val last = asked[cell]
            if (last != null && now - last < 60_000 && !here.containsKey(cell)) return
            asked[cell] = now
            waiting[cell] = listOfNotNull(then).toMutableSet()
        }
        hand.execute {
            try {
                if (!here.containsKey(cell)) here[cell] = load(cell)
            } catch (e: Exception) {
                Log.w("lumbre", "spots", e) // no coverage: in a minute, if it is still wanted
            }
            val all = synchronized(waiting) { waiting.remove(cell) }
            if (here.containsKey(cell)) all?.forEach { it.run() }
        }
    }

    /** From this phone, or from the web and then kept here. */
    private fun load(cell: Long): List<Spot> {
        val name = "spot-" + disk.hide(java.lang.Long.toHexString(cell))
        disk.load(name)?.let { return Spot.unpack(it) }
        val all = fetch(cell)
        disk.save(name, Spot.pack(all))
        return all
    }

    companion object {
        private const val PAGES = 20
        private var only: Spots? = null

        @JvmStatic
        @Synchronized
        fun of(c: Context): Spots = only ?: Spots(Vault.disk(c, Vault.MAPS)).also { only = it }

        @JvmStatic
        @Throws(IOException::class, JSONException::class)
        fun fetch(cell: Long): MutableList<Spot> {
            val b = Spot.box(cell)
            val swiss = Globe.swiss((b[1] + b[3]) / 2, (b[0] + b[2]) / 2)
            val box = String.format(Locale.ROOT, "%.5f,%.5f,%.5f,%.5f", b[0], b[1], b[2], b[3])
            val out = ArrayList<Spot>()
            var had = 0
            for (page in 0 until PAGES) {
                val o = JSONObject(String(Tiles.web.get(
                    if (swiss) "https://api3.geo.admin.ch/rest/services/api/MapServer/identify?geometryType=esriGeometryEnvelope&tolerance=0&sr=4326&geometryFormat=geojson&limit=200" +
                        "&layers=all:ch.swisstopo.swissnames3d&offset=$had&geometry=$box"
                    else "https://api-features.ign.es/collections/namedplace/items?f=json&limit=1000&offset=$had&bbox=$box")))
                val some = o.getJSONArray(if (swiss) "results" else "features")
                for (i in 0 until some.length()) {
                    val f = some.getJSONObject(i)
                    val says = f.optJSONObject("properties") ?: continue
                    val at = (if (f.isNull("geometry")) null else first(f.getJSONObject("geometry").opt("coordinates"))) ?: continue
                    val type = says.optString(if (swiss) "objektart" else "tipo")
                    val name = says.optString(if (swiss) "name" else "etiqueta").trim { it <= ' ' }
                    Spot.add(out, Spot(Spot.kind(type, name), name, Spot.millionths(at[1]), Spot.millionths(at[0])))
                }
                had += if (swiss) 200 else some.length() // there each of their tables has its own pages
                if (some.length() == 0 || o.has("numberMatched") && had >= o.getInt("numberMatched") || swiss && some.length() < 200) break
            }
            return out
        }

        /** One place, also of a line or a surface. */
        private fun first(o: Any?): DoubleArray? {
            if (o !is JSONArray || o.length() == 0) return null
            return if (o.opt(0) is Number && o.length() > 1) doubleArrayOf(o.optDouble(0), o.optDouble(1)) else first(o.opt(0))
        }
    }
}
