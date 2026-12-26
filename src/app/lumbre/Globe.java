package app.lumbre;

import java.util.ArrayList;
import java.util.List;

/** The world as web maps draw it: a square from 0 to 1, x to the east and y to the south, cut into 2^zoom tiles each way. */
final class Globe {
    static final int LOW = 5, HIGH = 17, NEAR = 15; // the sheets we ask for; and the most detailed one that we keep for a whole area

    static double x(double lon) {
        return (lon + 180) / 360;
    }

    static double y(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-85, Math.min(85, lat))));
        return .5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI);
    }

    static double lon(double x) {
        return x * 360 - 180;
    }

    static double lat(double y) {
        return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y))));
    }

    /** How much of the square one metre is, there. */
    static double metre(double lat) {
        return 1 / (40_075_017 * Math.max(.01, Math.cos(Math.toRadians(lat))));
    }

    /** More or less Switzerland, whose map is another one. */
    static boolean swiss(double lat, double lon) {
        return lat > 45.8 && lat < 47.85 && lon > 5.9 && lon < 10.55;
    }

    /** One number for each tile. */
    static long tile(int zoom, int x, int y) {
        return (long) zoom << 48 | (long) x << 24 | y;
    }

    /** The tiles around these places, from the widest view to the most detailed one, as far as "most" allows. */
    static List<Long> around(List<int[]> places, double metres, int most) {
        List<Long> all = new ArrayList<>();
        if (places.isEmpty()) return all;
        double west = 1, east = 0, north = 1, south = 0;
        for (int[] p : places) {
            double lat = p[0] / 1e6, x = x(p[1] / 1e6), y = y(lat), edge = metres * metre(lat);
            west = Math.min(west, x - edge);
            east = Math.max(east, x + edge);
            north = Math.min(north, y - edge);
            south = Math.max(south, y + edge);
        }
        for (int z = LOW + 3; z <= NEAR; z++) {
            int n = 1 << z, x0 = at(west, n), x1 = at(east, n), y0 = at(north, n), y1 = at(south, n);
            if (all.size() + (long) (x1 - x0 + 1) * (y1 - y0 + 1) > most) break;
            for (int x = x0; x <= x1; x++) for (int y = y0; y <= y1; y++) all.add(tile(z, x, y));
        }
        return all;
    }

    private static int at(double v, int n) {
        return (int) Math.max(0, Math.min(n - 1, Math.floor(v * n)));
    }
}
