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
 * The topographic map of Spain, and its names, from the Instituto Geográfico Nacional (CC BY 4.0).
 * What was seen once stays on the phone, sealed like everything else: the map says where we go.
 */
final class Tiles {
    interface Web {
        byte[] get(String url) throws IOException;
    }

    static Web web = Update::get; // the tests have their own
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
        if (only == null) only = new Tiles(Vault.disk(c));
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

    private byte[] fetch(long tile) {
        String name = name(tile);
        byte[] raw = disk.load(name);
        if (raw != null) return raw;
        try {
            raw = web.get("https://www.ign.es/wmts/mapa-raster?layer=MTN&style=default&tilematrixset=GoogleMapsCompatible&Service=WMTS&Request=GetTile&Version=1.0.0"
                    + "&Format=image/jpeg&TileMatrix=" + (tile >> 48) + "&TileCol=" + (tile >> 24 & 0xFFFFFF) + "&TileRow=" + (tile & 0xFFFFFF));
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
        double order; // the first one is what they most likely mean
    }

    /** Peaks, refuges, villages... whose name looks like this: first the ones that are called just so, and then the nearest. Not for the screen's thread. */
    static List<Place> find(String words, int[] near) throws IOException {
        List<Place> out = new ArrayList<>();
        try {
            JSONArray all = new JSONArray(new String(web.get("https://www.cartociudad.es/geocoder/api/geocoder/candidates?limit=40"
                    + "&no_process=callejero,portal,carretera,expendeduria,punto_recarga_electrica,provincia,comunidad%20autonoma&q=" + URLEncoder.encode(words, "UTF-8")), "UTF-8"));
            for (int i = 0; i < all.length(); i++) {
                JSONObject o = all.getJSONObject(i);
                Place p = new Place();
                p.name = o.optString("address");
                String town = o.isNull("muni") ? "" : o.optString("muni"), province = o.isNull("province") ? "" : o.optString("province");
                String bare = p.name.split("[(,]", 2)[0]; // "Peñalara (Montaña) (Rascafría)"
                p.where = town.isEmpty() || town.equals(province) ? province : town + ", " + province;
                p.lat = (int) Math.round(o.optDouble("lat", 0) * 1e6);
                p.lon = (int) Math.round(o.optDouble("lng", 0) * 1e6);
                if (p.name.contains(town)) p.where = province;
                double far = near == null ? 0 : Math.hypot(p.lat - near[0], (p.lon - near[1]) * Math.cos(Math.toRadians(near[0] / 1e6))) / 1e6; // degrees
                p.order = far + (plain(bare).equals(plain(words)) ? 0 : plain(bare).startsWith(plain(words)) ? 50 : 100);
                if (!p.name.isEmpty() && (p.lat != 0 || p.lon != 0)) out.add(p);
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
        out.sort(java.util.Comparator.comparingDouble(p -> p.order));
        return out.subList(0, Math.min(5, out.size()));
    }

    /** Without accents or capitals: people write "penalara". */
    private static String plain(String s) {
        return java.text.Normalizer.normalize(s.trim(), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }
}
