package app.lumbre;

import android.content.Context;
import android.os.SystemClock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Peaks, passes, huts and water, from the gazetteers of the Instituto Geográfico Nacional (NGBE, CC BY 4.0) and swisstopo (swissNAMES3D).
 * They are fetched once for each square, when there is coverage, and stay sealed on the phone.
 */
final class Spots {
    private static final int PAGES = 20;
    private static Spots only;

    private final Disk disk;
    private final ExecutorService hand = Executors.newSingleThreadExecutor(); // one request at a time: they are guests there
    private final Map<Long, List<Spot>> here = new ConcurrentHashMap<>();
    private final Map<Long, Long> asked = new ConcurrentHashMap<>();

    private Spots(Disk disk) {
        this.disk = disk;
    }

    static synchronized Spots of(Context c) {
        if (only == null) only = new Spots(Vault.disk(c, Vault.MAPS));
        return only;
    }

    /** What is known around these places. The rest is fetched, and then somebody is told. */
    List<Spot> around(List<int[]> places, double metres, Runnable then) {
        List<Spot> out = new ArrayList<>();
        for (long cell : Spot.cells(places, metres, 9)) {
            List<Spot> some = here.get(cell);
            if (some != null) out.addAll(some);
            else ask(cell, then);
        }
        return out;
    }

    private void ask(long cell, Runnable then) {
        long now = SystemClock.elapsedRealtime();
        Long last = asked.get(cell);
        if (last != null && now - last < 60_000) return;
        asked.put(cell, now);
        hand.execute(() -> {
            String name = "spot-" + disk.hide(Long.toHexString(cell));
            byte[] raw = disk.load(name);
            try {
                List<Spot> all = raw != null ? Spot.unpack(raw) : fetch(cell);
                if (raw == null) disk.save(name, Spot.pack(all));
                here.put(cell, all);
                if (then != null) then.run();
            } catch (IOException | JSONException | RuntimeException e) {
                android.util.Log.w("lumbre", "spots", e); // no coverage: in a minute, if it is still wanted
            }
        });
    }

    static List<Spot> fetch(long cell) throws IOException, JSONException {
        double[] b = Spot.box(cell);
        boolean swiss = Globe.swiss((b[1] + b[3]) / 2, (b[0] + b[2]) / 2);
        String box = String.format(java.util.Locale.ROOT, "%.5f,%.5f,%.5f,%.5f", b[0], b[1], b[2], b[3]);
        List<Spot> out = new ArrayList<>();
        for (int page = 0, had = 0; page < PAGES; page++) {
            JSONObject o = new JSONObject(new String(Tiles.web.get(swiss
                    ? "https://api3.geo.admin.ch/rest/services/api/MapServer/identify?geometryType=esriGeometryEnvelope&tolerance=0&sr=4326&geometryFormat=geojson&limit=200"
                    + "&layers=all:ch.swisstopo.swissnames3d&offset=" + had + "&geometry=" + box
                    : "https://api-features.ign.es/collections/namedplace/items?f=json&limit=1000&offset=" + had + "&bbox=" + box), "UTF-8"));
            JSONArray some = o.getJSONArray(swiss ? "results" : "features");
            for (int i = 0; i < some.length(); i++) {
                JSONObject f = some.getJSONObject(i), says = f.optJSONObject("properties");
                double[] at = f.isNull("geometry") ? null : first(f.getJSONObject("geometry").opt("coordinates"));
                if (says == null || at == null) continue;
                String type = says.optString(swiss ? "objektart" : "tipo"), name = says.optString(swiss ? "name" : "etiqueta").trim();
                Spot.add(out, new Spot(Spot.kind(type, name), name, (int) Math.round(at[1] * 1e6), (int) Math.round(at[0] * 1e6)));
            }
            had += swiss ? 200 : some.length(); // there each of their tables has its own pages
            if (some.length() == 0 || o.has("numberMatched") && had >= o.getInt("numberMatched") || swiss && some.length() < 200) break;
        }
        return out;
    }

    /** One place, also of a line or a surface. */
    private static double[] first(Object o) {
        if (!(o instanceof JSONArray) || ((JSONArray) o).length() == 0) return null;
        JSONArray a = (JSONArray) o;
        return a.opt(0) instanceof Number && a.length() > 1 ? new double[]{a.optDouble(0), a.optDouble(1)} : first(a.opt(0));
    }
}
