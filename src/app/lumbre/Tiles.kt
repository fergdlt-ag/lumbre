package app.lumbre

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import java.io.IOException
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * The topographic maps of Spain and Switzerland, and their names, from the Instituto Geográfico Nacional (CC BY 4.0)
 * and the Federal Office of Topography swisstopo.
 * What was seen once stays on the phone, sealed like everything else: the map says where we go.
 */
class Tiles private constructor(private val disk: Disk) {
    fun interface Web {
        @Throws(IOException::class)
        fun get(url: String): ByteArray
    }

    private val hands = Executors.newFixedThreadPool(4)
    private val back = Executors.newSingleThreadExecutor()
    private val asked = ConcurrentHashMap<Long, Long>() // when each was last asked for
    private val looking = Collections.newSetFromMap(WeakHashMap<View, Boolean>()) // every map there is
    private val ready = object : LruCache<Long, Bitmap>(24 shl 20) {
        override fun sizeOf(tile: Long, b: Bitmap) = b.byteCount
    }

    init {
        back.execute { tidy() }
    }

    /** Null while it is not here. Then it is fetched, and the view is drawn again. */
    fun get(tile: Long, view: View?): Bitmap? {
        val b = ready.get(tile)
        if (b != null || view == null) return b
        synchronized(looking) { looking.add(view) }
        val now = SystemClock.elapsedRealtime()
        val last = asked[tile]
        if (last != null && now - last < 20_000) return null
        asked[tile] = now
        hands.execute {
            val fresh = fetch(tile)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            if (fresh == null) again(21_000) // in twenty seconds, if it is still wanted
            else {
                ready.put(tile, fresh)
                asked.remove(tile)
                again(0)
            }
        }
        return null
    }

    /** All of them, and not only the one that asked: a conversation is drawn anew all the time, and its bubbles with it. */
    private fun again(wait: Long) {
        synchronized(looking) {
            for (v in looking) v.postInvalidateDelayed(wait)
        }
    }

    private fun name(tile: Long) = "map-" + disk.hide(java.lang.Long.toHexString(tile))

    private fun fetch(tile: Long): ByteArray? {
        val name = name(tile)
        disk.load(name)?.let { return it }
        val raw = try {
            web.get(address((tile shr 48).toInt(), (tile shr 24 and 0xFFFFFF).toInt(), (tile and 0xFFFFFF).toInt()))
        } catch (e: IOException) {
            return null
        }
        disk.save(name, raw)
        return raw
    }

    /** For when there is no coverage. */
    fun keep(tiles: List<Long>) = back.execute {
        for (t in tiles) if (!disk.file(name(t)).exists() && fetch(t) == null) SystemClock.sleep(500)
        tidy()
    }

    private fun tidy() {
        val all = disk.names("map-")
        if (all.size <= KEPT) return
        for ((f, _) in all.map { disk.file(it) }.map { it to it.lastModified() }.sortedBy { it.second }.take(all.size - KEPT * 4 / 5)) f.delete()
    }

    class Place {
        @JvmField var name = ""
        @JvmField var where = ""
        @JvmField var lat = 0
        @JvmField var lon = 0
        @JvmField var distance = -1.0
        @JvmField var order = 0.0 // the first one is what they most likely mean
        @JvmField var peak = false

        /** What they call it, without what stands in brackets. */
        fun called(): String = key(name.split('(', ',', limit = 2)[0])
    }

    companion object {
        @JvmField var web = Web { Download.get(it) } // the tests have their own
        const val KEPT = 3000
        private var only: Tiles? = null

        @JvmStatic
        @Synchronized
        fun of(c: Context): Tiles = only ?: Tiles(Vault.disk(c, Vault.MAPS)).also { only = it }

        /** Each country has its own map. The middle of the tile says which. */
        @JvmStatic
        fun address(zoom: Int, x: Int, y: Int): String {
            val n = (1 shl zoom).toDouble()
            return if (Globe.swiss(Globe.lat((y + .5) / n), Globe.lon((x + .5) / n))) "https://wmts.geo.admin.ch/1.0.0/ch.swisstopo.pixelkarte-farbe/default/current/3857/$zoom/$x/$y.jpeg"
            else "https://www.ign.es/wmts/mapa-raster?layer=MTN&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0" +
                "&Format=image/jpeg&TileMatrix=$zoom&TileCol=$x&TileRow=$y"
        }

        /** Peaks, refuges, villages... whose name looks like this: first the ones that are called just so, and then the nearest. Not for the screen's thread. */
        @JvmStatic
        @Throws(IOException::class)
        fun find(words: String, near: IntArray?): MutableList<Place> {
            val alps = if (near == null) Locale.getDefault().country == "CH" else Globe.swiss(near[0] / 1e6, near[1] / 1e6)
            val out = try {
                (if (alps) swiss(words) else spain(words)).ifEmpty { if (alps) spain(words) else swiss(words) } // planning a journey
            } catch (e: JSONException) {
                throw IOException(e)
            }
            val query = key(words)
            for (p in out) {
                val name = p.called()
                if (near != null) p.distance = Spot.metres(near, intArrayOf(p.lat, p.lon))
                else if (p.peak) p.where = String.format(Locale.ROOT, "%.4f, %.4f · %s", p.lat / 1e6, p.lon / 1e6, p.where)
                val match = if (name == query) 0 else if (name.startsWith(query)) 1 else if (name.contains(query)) 2 else 3
                // A nearby prefix can beat a distant namesake, never an unrelated suggestion.
                p.order = match * 25_000 + min(60_000.0, max(0.0, p.distance)) - (if (p.peak) 100 else 0)
            }
            val five = ArrayList<Place>()
            for (p in out.sortedWith(compareBy({ it.order }, { it.distance }))) {
                if (five.any { abs(it.lat - p.lat) < 300 && abs(it.lon - p.lon) < 300 && it.called() == p.called() }) continue
                five.add(p)
                if (five.size == 5) break
            }
            return five
        }

        /** Cerro San Pedro and Cerro de San Pedro stand for the same name. */
        private fun key(words: String): String {
            val all = trim(Spot.plain(words).replace(Regex("[^\\p{L}0-9]+"), " "))
            return trim(all.replace(Regex("\\b(de|del|la|las|los|el)\\b"), " ").replace(Regex(" +"), " ")).ifEmpty { all }
        }

        private fun trim(s: String) = s.trim { it <= ' ' }

        private fun add(all: MutableList<Place>, name: String, where: String, lat: Double, lon: Double, peak: Boolean = false) {
            val p = Place()
            p.name = trim(name)
            p.where = trim(where)
            p.lat = Spot.millionths(lat)
            p.lon = Spot.millionths(lon)
            p.peak = peak
            if (p.name.isNotEmpty() && (p.lat != 0 || p.lon != 0) && Route.real(p.lat, p.lon)) all.add(p)
        }

        /** What they answer, or null if this one fails and the other one may still know. */
        private fun <T> tried(what: () -> T): Exception? = try {
            what()
            null
        } catch (e: IOException) {
            e
        } catch (e: JSONException) {
            e
        }

        private fun spain(words: String): MutableList<Place> {
            val out = ArrayList<Place>()
            // CartoCiudad can miss the local summit entirely. Ask the national gazetteer too.
            val query = key(words)
            if (query.length in 5..80) tried { mountains(query, out) } // CartoCiudad also knows some summits
            val wrong = tried { towns(words, out) }
            if (wrong != null && out.isEmpty()) throw wrong
            return out
        }

        private fun ask(url: String) = String(web.get(url))

        private fun mountains(query: String, out: MutableList<Place>) {
            // Only letters and digits from key() enter the filter. Recheck wildcards locally.
            val pattern = query.replace(" ", "%").replace('n', '_')
            val filter = URLEncoder.encode("etiqueta ILIKE '%$pattern%'", "UTF-8").replace("+", "%20")
            val features = JSONObject(ask("https://api-features.ign.es/collections/namedplace/items?f=json&limit=100&filter=$filter")).getJSONArray("features")
            for (i in 0 until features.length()) {
                val feature = features.optJSONObject(i) ?: continue
                val props = feature.optJSONObject("properties") ?: continue
                val geometry = feature.optJSONObject("geometry") ?: continue
                if (geometry.optString("type") != "Point") continue
                val xy = geometry.optJSONArray("coordinates") ?: continue
                val name = props.optString("etiqueta", "")
                val type = props.optString("tipo", "")
                if (xy.length() < 2 || !key(name).contains(query)) continue
                val lat = xy.optDouble(1)
                val lon = xy.optDouble(0)
                if (!lat.isFinite() || !lon.isFinite() || abs(lat) > 90 || abs(lon) > 180) continue
                add(out, name, type, lat, lon, Spot.kind(type, name) == Spot.PEAK)
            }
        }

        private fun towns(words: String, out: MutableList<Place>) {
            val all = JSONArray(ask("https://www.cartociudad.es/geocoder/api/geocoder/candidates?limit=40" +
                "&no_process=callejero,portal,carretera,expendeduria,punto_recarga_electrica,provincia,comunidad%20autonoma&q=" + URLEncoder.encode(words, "UTF-8")))
            for (i in 0 until all.length()) {
                val o = all.getJSONObject(i)
                fun says(what: String) = if (o.isNull(what)) "" else o.optString(what)
                val name = says("address")
                val town = says("muni")
                val province = says("province")
                add(out, name, if (town.isEmpty() || name.contains(town) || town == province) province else "$town, $province",
                    o.optDouble("lat", 0.0), o.optDouble("lng", 0.0), Spot.plain(name).contains("(montana)"))
            }
        }

        /** They write "&lt;i&gt;Peak&lt;/i&gt; &lt;b&gt;Säntis&lt;/b&gt; (AI) - Schwende". */
        private fun swiss(words: String): MutableList<Place> {
            val out = named(words)
            if (out.any { Spot.plain(it.name).startsWith(Spot.plain(words)) }) return out
            val dots = words.lowercase() // "santis" is Säntis, and "zurich" is Zürich
            val i = dots.indexOfFirst { it in "aou" }
            if (i >= 0) out.addAll(named(dots.substring(0, i) + "äöü"["aou".indexOf(dots[i])] + dots.substring(i + 1)))
            return out
        }

        private fun named(words: String): MutableList<Place> {
            val out = ArrayList<Place>()
            val all = JSONObject(ask("https://api3.geo.admin.ch/rest/services/api/SearchServer?type=locations&origins=gazetteer,gg25,zipcode&sr=4326&limit=40&lang=de" +
                "&searchText=" + URLEncoder.encode(words, "UTF-8"))).getJSONArray("results")
            for (i in 0 until all.length()) {
                val o = all.getJSONObject(i).getJSONObject("attrs")
                val label = o.optString("label")
                val lat = o.optDouble("lat", 0.0)
                val lon = o.optDouble("lon", 0.0)
                val from = label.indexOf("<b>")
                val to = label.indexOf("</b>", max(0, from))
                if (from < 0 || to < 0) add(out, bare(label), "", lat, lon)
                else add(out, bare(label.substring(from, to)), trim(bare(label.substring(0, from))) + " " + trim(bare(label.substring(to))), lat, lon,
                    Spot.plain(label.substring(0, from)).contains("gipfel")) // Hauptgipfel, Alpiner Gipfel...
            }
            return out
        }

        private fun bare(html: String): String {
            val s = StringBuilder()
            var tag = false
            for (c in html) {
                if (c == '<') tag = true
                else if (c == '>') tag = false
                else if (!tag) s.append(c)
            }
            return s.toString()
        }
    }
}
