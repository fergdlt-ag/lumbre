package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where somebody has been on an outing. The message (Item.OUTING) says where they are going and never changes; this grows while they walk.
 * It travels in pages, so that a point which gets lost on the way comes again with the next ones of its page.
 */
final class Route {
    static final int PAGE = 16, POINT = 12, MOST = 20_000;
    static final long GRACE = 30 * 60_000, LONG = 12 * 3_600_000L; // how late they have to be before we worry; and before we stop looking
    static final long FAR = 14 * Keys.DAY;

    final long start;
    long due, told;   // when they expect to be back, and when they said so
    boolean over;     // they are back
    boolean warned;   // only on this phone
    final TreeMap<Integer, int[]> points = new TreeMap<>(); // seconds since the start -> latitude and longitude, in millionths of a degree

    Route(long start, long due) {
        this.start = start;
        this.due = due;
    }

    Route copy() {
        Route r = new Route(start, due);
        r.told = told;
        r.over = over;
        r.points.putAll(points);
        return r;
    }

    boolean add(int second, int lat, int lon) {
        if (second < 0 || second > FAR / 1000 || Math.abs((long) lat) > 90_000_000 || Math.abs((long) lon) > 180_000_000
                || points.size() >= MOST || points.containsKey(second)) return false;
        points.put(second, new int[]{lat, lon});
        return true;
    }

    /** When we last knew where they were, or 0. */
    long seen() {
        return points.isEmpty() ? 0 : start + points.lastKey() * 1000L;
    }

    boolean on(long now) {
        return !over && now < due + LONG;
    }

    /** Should they be back? Only their own word ends it: silence is what this is for. */
    boolean late(long now, long grace) {
        return on(now) && now > due + grace;
    }

    static boolean sane(long start, long due) {
        return due >= start && due <= start + FAR;
    }

    int pages() {
        return Math.max(1, (points.size() + PAGE - 1) / PAGE);
    }

    byte[] page(int n) {
        ByteBuffer b = ByteBuffer.allocate(8 + 8 + 1 + 1 + PAGE * POINT).putLong(told).putLong(due).put((byte) (over ? 1 : 0));
        int from = n * PAGE, count = Math.max(0, Math.min(PAGE, points.size() - from)), k = 0;
        b.put((byte) count);
        for (Map.Entry<Integer, int[]> e : points.entrySet()) if (k++ >= from && k <= from + count) b.putInt(e.getKey()).putInt(e.getValue()[0]).putInt(e.getValue()[1]);
        return b.array();
    }

    /** What their phone tells us. True if it is news. Pages may overtake each other: the last word about coming back counts. */
    boolean hear(ByteBuffer b, long now) {
        long t = b.getLong(), d = b.getLong();
        boolean o = b.get() == 1, news = false;
        int count = b.get();
        if (count < 0 || count > PAGE || t > now + Keys.SKEW || !sane(start, d)) return false;
        if (t > told) {
            news = o != over || d != due;
            if (d != due) warned = false;
            told = t;
            due = d;
            over = o;
        }
        for (; count > 0; count--) {
            int second = b.getInt(), lat = b.getInt(), lon = b.getInt();
            if (start + second * 1000L <= now + Keys.SKEW) news |= add(second, lat, lon);
        }
        return news;
    }

    byte[] pack() {
        ByteBuffer b = ByteBuffer.allocate(8 + 8 + 1 + points.size() * POINT).putLong(told).putLong(due).put((byte) ((over ? 1 : 0) | (warned ? 2 : 0)));
        for (Map.Entry<Integer, int[]> e : points.entrySet()) b.putInt(e.getKey()).putInt(e.getValue()[0]).putInt(e.getValue()[1]);
        return b.array();
    }

    void unpack(byte[] raw) {
        if (raw == null || raw.length < 17) return;
        ByteBuffer b = ByteBuffer.wrap(raw);
        told = b.getLong();
        due = b.getLong();
        int flags = b.get();
        over = (flags & 1) != 0;
        warned = (flags & 2) != 0;
        while (b.remaining() >= POINT) add(b.getInt(), b.getInt(), b.getInt());
    }
}
