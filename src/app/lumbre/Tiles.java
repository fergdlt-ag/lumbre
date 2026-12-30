package app.lumbre;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;
import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The topographic maps of Spain and Switzerland, and their names, from the Instituto Geográfico Nacional (CC BY 4.0)
 * and the Federal Office of Topography swisstopo.
 * What was seen once stays on the phone, sealed like everything else: the map says where we go.
 */
final class Tiles {
    interface Web {
        byte[] get(String url) throws IOException;
    }

    static Web web = Download::get; // the tests have their own
    static final int KEPT = 3000;
    private static Tiles only;

    private final Disk disk;
    private final ExecutorService hands = Executors.newFixedThreadPool(4), back = Executors.newSingleThreadExecutor();
    private final Map<Long, Long> asked = new ConcurrentHashMap<>(); // when each was last asked for
    private final java.util.Set<View> looking = java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>()); // every map there is
    private final LruCache<Long, Bitmap> ready = new LruCache<Long, Bitmap>(24 << 20) {
        @Override
        protected int sizeOf(Long tile, Bitmap b) {
            return b.getByteCount();
        }
    };

    private Tiles(Disk disk) {
        this.disk = disk;
        back.execute(this::tidy);
    }

    static synchronized Tiles of(Context c) {
        if (only == null) only = new Tiles(Vault.disk(c, Vault.MAPS));
        return only;
    }

    /** Null while it is not here. Then it is fetched, and the view is drawn again. */
    Bitmap get(long tile, View view) {
        Bitmap b = ready.get(tile);
        if (b != null || view == null) return b;
        synchronized (looking) {
            looking.add(view);
        }
        long now = SystemClock.elapsedRealtime();
        Long last = asked.get(tile);
        if (last != null && now - last < 20_000) return null;
        asked.put(tile, now);
        hands.execute(() -> {
            byte[] raw = fetch(tile);
            Bitmap fresh = raw == null ? null : BitmapFactory.decodeByteArray(raw, 0, raw.length);
            if (fresh == null) { // in twenty seconds, if it is still wanted
                again(21_000);
                return;
            }
            ready.put(tile, fresh);
            asked.remove(tile);
            again(0);
        });
        return null;
    }

    /** All of them, and not only the one that asked: a conversation is drawn anew all the time, and its bubbles with it. */
    private void again(long in) {
        synchronized (looking) {
            for (View v : looking) v.postInvalidateDelayed(in);
        }
    }

    private String name(long tile) {
        return "map-" + disk.hide(Long.toHexString(tile));
    }

    /** Each country has its own map. The middle of the tile says which. */
    static String address(int zoom, int x, int y) {
        double n = 1 << zoom;
        return Globe.swiss(Globe.lat((y + .5) / n), Globe.lon((x + .5) / n))
                ? "https://wmts.geo.admin.ch/1.0.0/ch.swisstopo.pixelkarte-farbe/default/current/3857/" + zoom + "/" + x + "/" + y + ".jpeg"
                : "https://www.ign.es/wmts/mapa-raster?layer=MTN&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0"
                + "&Format=image/jpeg&TileMatrix=" + zoom + "&TileCol=" + x + "&TileRow=" + y;
    }

    private byte[] fetch(long tile) {
        String name = name(tile);
        byte[] raw = disk.load(name);
        if (raw != null) return raw;
        try {
            raw = web.get(address((int) (tile >> 48), (int) (tile >> 24 & 0xFFFFFF), (int) (tile & 0xFFFFFF)));
        } catch (IOException e) {
            return null;
        }
        disk.save(name, raw);
        return raw;
    }

    /** For when there is no coverage. */
    void keep(List<Long> tiles) {
        back.execute(() -> {
            for (long t : tiles) if (!disk.file(name(t)).exists() && fetch(t) == null) SystemClock.sleep(500);
            tidy();
        });
    }

    private void tidy() {
        String[] all = disk.names("map-");
        if (all.length <= KEPT) return;
        File[] files = new File[all.length];
        for (int i = 0; i < all.length; i++) files[i] = disk.file(all[i]);
        Map<File, Long> age = new java.util.HashMap<>();
        for (File f : files) age.put(f, f.lastModified());
        Arrays.sort(files, java.util.Comparator.comparing(age::get));
        for (int i = 0; i < files.length - KEPT * 4 / 5; i++) files[i].delete();
    }

    static final class Place {
        String name, where;
        int lat, lon;
        double distance = -1;
        double order; // the first one is what they most likely mean
        boolean peak;
    }

    /** Peaks, refuges, villages... whose name looks like this: first the ones that are called just so, and then the nearest. Not for the screen's thread. */
    static List<Place> find(String words, int[] near) throws IOException {
        boolean swiss = near == null ? java.util.Locale.getDefault().getCountry().equals("CH") : Globe.swiss(near[0] / 1e6, near[1] / 1e6);
        List<Place> out;
        try {
            out = swiss ? swiss(words) : spain(words);
            if (out.isEmpty()) out = swiss ? spain(words) : swiss(words); // planning a journey
        } catch (JSONException e) {
            throw new IOException(e);
        }
        String query = key(words);
        for (Place p : out) {
            String name = key(p.name.split("[(,]", 2)[0]);
            if (near != null) p.distance = Spot.metres(near, new int[]{p.lat, p.lon});
            else if (p.peak) p.where = String.format(java.util.Locale.ROOT, "%.4f, %.4f · %s", p.lat / 1e6, p.lon / 1e6, p.where);
            int match = name.equals(query) ? 0 : name.startsWith(query) ? 1 : name.contains(query) ? 2 : 3;
            // A nearby prefix can beat a distant namesake, never an unrelated suggestion.
            p.order = match * 25_000 + Math.min(60_000, Math.max(0, p.distance)) - (p.peak ? 100 : 0);
        }
        out.sort(java.util.Comparator.comparingDouble((Place p) -> p.order).thenComparingDouble(p -> p.distance));
        List<Place> five = new ArrayList<>();
        next: for (Place p : out) {
            for (Place q : five) if (Math.abs(q.lat - p.lat) < 300 && Math.abs(q.lon - p.lon) < 300
                    && key(q.name.split("[(,]", 2)[0]).equals(key(p.name.split("[(,]", 2)[0]))) continue next;
            five.add(p);
            if (five.size() == 5) break;
        }
        return five;
    }

    /** Cerro San Pedro and Cerro de San Pedro stand for the same name. */
    private static String key(String words) {
        String all = plain(words).replaceAll("[^\\p{L}0-9]+", " ").trim();
        String shortName = all.replaceAll("\\b(de|del|la|las|los|el)\\b", " ").replaceAll(" +", " ").trim();
        return shortName.isEmpty() ? all : shortName;
    }

    private static Place add(List<Place> all, String name, String where, double lat, double lon) {
        Place p = new Place();
        p.name = name.trim();
        p.where = where.trim();
        p.lat = (int) Math.round(lat * 1e6);
        p.lon = (int) Math.round(lon * 1e6);
        if (!p.name.isEmpty() && (p.lat != 0 || p.lon != 0) && Route.real(p.lat, p.lon)) all.add(p);
        return p;
    }

    private static List<Place> spain(String words) throws IOException, JSONException {
        List<Place> out = new ArrayList<>();
        // CartoCiudad can miss the local summit entirely. Ask the national gazetteer too.
        String query = key(words);
        if (query.length() >= 5 && query.length() <= 80) {
            try {
                mountains(query, out);
            } catch (IOException | JSONException ignored) {
                // CartoCiudad also knows some summits.
            }
        }
        try {
            towns(words, out);
        } catch (IOException | JSONException e) {
            if (out.isEmpty()) throw e;
        }
        return out;
    }

    private static void mountains(String query, List<Place> out) throws IOException, JSONException {
        // Only letters and digits from key() enter the filter. Recheck wildcards locally.
        String pattern = query.replace(" ", "%").replace('n', '_');
        String filter = "etiqueta ILIKE '%" + pattern + "%'";
        String url = "https://api-features.ign.es/collections/namedplace/items?f=json&limit=100&filter="
                + URLEncoder.encode(filter, "UTF-8").replace("+", "%20");
        JSONArray features = new JSONObject(new String(web.get(url), "UTF-8")).getJSONArray("features");
        for (int i = 0; i < features.length(); i++) {
            JSONObject feature = features.optJSONObject(i);
            if (feature == null) continue;
            JSONObject props = feature.optJSONObject("properties"), geometry = feature.optJSONObject("geometry");
            if (props == null || geometry == null || !"Point".equals(geometry.optString("type"))) continue;
            JSONArray xy = geometry.optJSONArray("coordinates");
            String name = props.optString("etiqueta", ""), type = props.optString("tipo", "");
            if (xy == null || xy.length() < 2 || !key(name).contains(query)) continue;
            double lat = xy.optDouble(1), lon = xy.optDouble(0);
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) continue;
            add(out, name, type, lat, lon).peak = Spot.kind(type, name) == Spot.PEAK;
        }
    }

    private static void towns(String words, List<Place> out) throws IOException, JSONException {
        JSONArray all = new JSONArray(new String(web.get("https://www.cartociudad.es/geocoder/api/geocoder/candidates?limit=40"
                + "&no_process=callejero,portal,carretera,expendeduria,punto_recarga_electrica,provincia,comunidad%20autonoma&q=" + URLEncoder.encode(words, "UTF-8")), "UTF-8"));
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i);
            String name = o.isNull("address") ? "" : o.optString("address"), town = o.isNull("muni") ? "" : o.optString("muni"), province = o.isNull("province") ? "" : o.optString("province");
            add(out, name, town.isEmpty() || name.contains(town) || town.equals(province) ? province : town + ", " + province, o.optDouble("lat", 0), o.optDouble("lng", 0))
                    .peak = plain(name).contains("(montana)");
        }
    }

    /** They write "&lt;i&gt;Peak&lt;/i&gt; &lt;b&gt;Säntis&lt;/b&gt; (AI) - Schwende". */
    private static List<Place> swiss(String words) throws IOException, JSONException {
        List<Place> out = asked(words);
        for (Place p : out) if (plain(p.name).startsWith(plain(words))) return out;
        String dots = words.toLowerCase(java.util.Locale.ROOT); // "santis" is Säntis, and "zurich" is Zürich
        for (int i = 0; i < dots.length(); i++) {
            int which = "aou".indexOf(dots.charAt(i));
            if (which < 0) continue;
            out.addAll(asked(dots.substring(0, i) + "äöü".charAt(which) + dots.substring(i + 1)));
            break;
        }
        return out;
    }

    private static List<Place> asked(String words) throws IOException, JSONException {
        List<Place> out = new ArrayList<>();
        JSONArray all = new JSONObject(new String(web.get("https://api3.geo.admin.ch/rest/services/api/SearchServer?type=locations&origins=gazetteer,gg25,zipcode&sr=4326&limit=40&lang=de"
                + "&searchText=" + URLEncoder.encode(words, "UTF-8")), "UTF-8")).getJSONArray("results");
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.getJSONObject(i).getJSONObject("attrs");
            String label = o.optString("label");
            int from = label.indexOf("<b>"), to = label.indexOf("</b>", Math.max(0, from));
            if (from < 0 || to < 0) add(out, bare(label), "", o.optDouble("lat", 0), o.optDouble("lon", 0));
            else add(out, bare(label.substring(from, to)), bare(label.substring(0, from)).trim() + " " + bare(label.substring(to)).trim(), o.optDouble("lat", 0), o.optDouble("lon", 0))
                    .peak = plain(label.substring(0, from)).contains("gipfel"); // Hauptgipfel, Alpiner Gipfel...
        }
        return out;
    }

    private static String bare(String html) {
        StringBuilder s = new StringBuilder();
        boolean tag = false;
        for (char c : html.toCharArray()) {
            if (c == '<') tag = true;
            else if (c == '>') tag = false;
            else if (!tag) s.append(c);
        }
        return s.toString();
    }

    /** People write "penalara". */
    private static String plain(String s) {
        return Spot.plain(s);
    }
}
