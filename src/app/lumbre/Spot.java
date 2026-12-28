package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Something worth knowing about on the mountain: a peak, a pass, a hut or water. */
final class Spot {
    static final int PEAK = 0, PASS = 1, HUT = 2, WATER = 3;
    static final int CELL = 11;                // the world is asked for in squares of this zoom, some 15 km wide: the server learns no more than that
    static final double CLOSE = 400;           // metres. On foot we are asked where we are every 330, more or less

    int kind, lat, lon;                        // in millionths of a degree
    String name;

    Spot(int kind, String name, int lat, int lon) {
        this.kind = kind;
        this.name = name;
        this.lat = lat;
        this.lon = lon;
    }

    private static final java.util.Set<String> SPRINGS = words("fuente fuentes fuentecilla font fonts fonteta fonte fontes manantial surgencia naciente nacedero iturri iturria iturriak"),
            HUTS = words("refugio refugi refuxio aterpe aterpea refuge cabane capanna rifugio bivouac bivacco biwak biwakschachtel camona");

    private static java.util.Set<String> words(String all) {
        return new java.util.HashSet<>(java.util.Arrays.asList(all.split(" ")));
    }

    /** What the two gazetteers call each thing. -1 is nothing for us. */
    static int kind(String type, String name) {
        String t = plain(type);
        if (t.contains("paso de montana") || t.equals("pass") || t.equals("strassenpass")) return PASS;
        if (t.equals("montana") || t.endsWith("gipfel")) return PEAK;
        boolean point = t.equals("hidronimo puntual"), house = t.equals("edificacion"), swiss = t.startsWith("gebaeude");
        if (point || house || swiss) for (String w : plain(name).split("[^a-z]+")) {
            if (point && (SPRINGS.contains(w) || w.startsWith("iturri") || w.endsWith("iturri"))) return WATER; // and not wells, waterfalls or pools
            if (!point && HUTS.contains(w) || swiss && (w.endsWith("hutte") || w.endsWith("huette"))) return HUT;
        }
        return -1;
    }

    /** Without accents or capitals. */
    static String plain(String s) {
        return java.text.Normalizer.normalize(s.trim(), java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT);
    }

    /** Metres between two places that are not far apart. */
    static double metres(int[] a, int[] b) {
        double y = (b[0] - a[0]) / 1e6, x = (b[1] - a[1]) / 1e6 * Math.cos(Math.toRadians((a[0] + b[0]) / 2e6));
        return Math.hypot(x, y) * 111_195;
    }

    /** Which way it is, in degrees from the north, to the east. */
    static double way(int[] a, int[] b) {
        double y = b[0] - a[0], x = (b[1] - a[1]) * Math.cos(Math.toRadians((a[0] + b[0]) / 2e6));
        return (Math.toDegrees(Math.atan2(x, y)) + 360) % 360;
    }

    int[] at() {
        return new int[]{lat, lon};
    }

    /** The nearest first. */
    static List<Spot> near(List<Spot> all, int[] here, double metres) {
        List<Spot> out = new ArrayList<>();
        for (Spot s : all) if (metres(here, s.at()) <= metres) out.add(s);
        out.sort(java.util.Comparator.comparingDouble(s -> metres(here, s.at())));
        return out;
    }

    String id() {
        return kind + " " + lat + " " + lon;
    }

    /** The same place comes twice when it has two names or two sources: one is enough. */
    static void add(List<Spot> all, Spot s) {
        if (s.kind < 0 || s.name.isEmpty() || !Route.real(s.lat, s.lon)) return;
        for (Spot o : all) if (o.kind == s.kind && metres(o.at(), s.at()) < (plain(o.name).equals(plain(s.name)) ? 500 : 15)) return;
        all.add(s);
    }

    /** The squares around these places. Whoever plans to cross a country gets the first ones. */
    static List<Long> cells(List<int[]> places, double metres, int most) {
        java.util.Set<Long> out = new java.util.LinkedHashSet<>();
        int n = 1 << CELL;
        for (int[] p : places) {
            double x = Globe.x(p[1] / 1e6), y = Globe.y(p[0] / 1e6), edge = metres * Globe.metre(p[0] / 1e6);
            for (int i = (int) ((x - edge) * n); i <= (int) ((x + edge) * n); i++)
                for (int j = (int) ((y - edge) * n); j <= (int) ((y + edge) * n); j++) if (out.size() < most) out.add(Globe.tile(CELL, i, j));
        }
        return new ArrayList<>(out);
    }

    /** West, south, east, north. */
    static double[] box(long cell) {
        double n = 1 << CELL, x = cell >> 24 & 0xFFFFFF, y = cell & 0xFFFFFF;
        return new double[]{Globe.lon(x / n), Globe.lat((y + 1) / n), Globe.lon((x + 1) / n), Globe.lat(y / n)};
    }

    static byte[] pack(List<Spot> all) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (Spot s : all) {
            byte[] name = s.name.getBytes(UTF_8);
            int n = Math.min(120, name.length);
            out.write(ByteBuffer.allocate(10 + n).put((byte) s.kind).putInt(s.lat).putInt(s.lon).put((byte) n).put(name, 0, n).array(), 0, 10 + n);
        }
        return out.toByteArray();
    }

    static List<Spot> unpack(byte[] raw) {
        List<Spot> out = new ArrayList<>();
        for (ByteBuffer b = ByteBuffer.wrap(raw); b.remaining() >= 10; ) {
            int kind = b.get(), lat = b.getInt(), lon = b.getInt();
            byte[] name = new byte[Math.min(b.remaining(), b.get())];
            b.get(name);
            out.add(new Spot(kind, new String(name, UTF_8), lat, lon));
        }
        return out;
    }
}
