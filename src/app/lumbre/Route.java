package app.lumbre;

import java.nio.ByteBuffer;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where somebody has been on an outing. The message (Item.OUTING) says where they are going and never changes; this grows while they walk.
 * It travels in pages, so that a point which gets lost on the way comes again with the next ones of its page.
 */
final class Route {
    static final int PAGE = 15, POINT = 12, SIZE = 18 + PAGE * POINT + 16, MOST = 20_000;
    static final long GRACE = 30 * 60_000, LONG = 12 * 3_600_000L; // how late they have to be before we worry; and before we stop looking
    static final long FAR = 14 * Keys.DAY;

    final long start;
    long due, told;   // when they expect to be back, and when they said so
    boolean over;     // they are back
    int[] goal, end;  // where they go and where they end, if they said so
    Plan plan;        // the way they want to walk, if they gave one
    byte[][] sheets = new byte[Plan.SHEETS][]; // of the plan, as they arrive
    boolean warned;   // only on this phone
    final TreeMap<Integer, Boolean> guards = new TreeMap<>(); // of our own: who has it, and whether their phone can warn them
    final TreeMap<Integer, int[]> points = new TreeMap<>(); // seconds since the start -> latitude and longitude, in millionths of a degree

    Route(long start, long due) {
        this.start = start;
        this.due = due;
    }

    Route copy() {
        Route r = new Route(start, due);
        r.told = told;
        r.over = over;
        r.goal = goal;
        r.end = end;
        r.plan = plan;
        r.guards.putAll(guards);
        r.points.putAll(points);
        return r;
    }

    boolean add(int second, int lat, int lon) {
        if (second < 0 || second > FAR / 1000 || !real(lat, lon)
                || points.size() >= MOST || points.containsKey(second)) return false;
        points.put(second, new int[]{lat, lon});
        return true;
    }

    void plan(Plan p) {
        for (int s = 0; p != null && s < Plan.SHEETS; s++) sheets[s] = p.sheet(s);
        plan = p;
    }

    /** One sheet of their plan. True if it is news. The first word counts: a plan does not change on the way. */
    boolean sheet(byte[] raw) {
        int s = Plan.which(raw);
        if (s < 0 || sheets[s] != null) return false;
        sheets[s] = raw;
        plan = Plan.join(sheets);
        return true;
    }

    static boolean real(int lat, int lon) {
        return Math.abs((long) lat) <= 90_000_000 && Math.abs((long) lon) <= 180_000_000;
    }

    /** Four numbers for the two places. Nobody walks at 0, 0, in the sea. */
    private void putPlaces(ByteBuffer b) {
        for (int[] p : new int[][]{goal, end}) b.putInt(p == null ? 0 : p[0]).putInt(p == null ? 0 : p[1]);
    }

    private static int[] place(ByteBuffer b) {
        int lat = b.getInt(), lon = b.getInt();
        return lat == 0 && lon == 0 || !real(lat, lon) ? null : new int[]{lat, lon};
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
        ByteBuffer b = ByteBuffer.allocate(SIZE).putLong(told).putLong(due).put((byte) (over ? 1 : 0));
        int from = n * PAGE, count = Math.max(0, Math.min(PAGE, points.size() - from)), k = 0;
        b.put((byte) count);
        for (Map.Entry<Integer, int[]> e : points.entrySet()) if (k++ >= from && k <= from + count) b.putInt(e.getKey()).putInt(e.getValue()[0]).putInt(e.getValue()[1]);
        putPlaces(b); // version 1.32 did not send them, and does not read them
        return b.array();
    }

    /** What their phone tells us. True if it is news. Pages may overtake each other: the last word about coming back counts. */
    boolean hear(ByteBuffer b, long now) {
        long t = b.getLong(), d = b.getLong();
        boolean o = b.get() == 1, news = false;
        int count = b.get();
        if (count < 0 || count > 16 || t > now + Keys.SKEW || !sane(start, d)) return false;
        boolean fresh = t > told;
        if (fresh) {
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
        if (fresh && b.remaining() >= 16) {
            int[] g = place(b), e = place(b);
            news |= !java.util.Arrays.equals(g, goal) || !java.util.Arrays.equals(e, end);
            goal = g;
            end = e;
        }
        return news;
    }

    byte[] pack() {
        ByteBuffer b = ByteBuffer.allocate(8 + 8 + 1 + 16 + 1 + Plan.SHEETS * Plan.SIZE + 1 + 5 * guards.size() + points.size() * POINT).putLong(told).putLong(due).put((byte) ((over ? 1 : 0) | (warned ? 2 : 0) | 4 | 8 | 16));
        putPlaces(b);
        int here = 0;
        for (byte[] s : sheets) if (s != null) here++;
        b.put((byte) here);
        for (byte[] s : sheets) if (s != null) b.put(s);
        b.put((byte) guards.size());
        for (Map.Entry<Integer, Boolean> e : guards.entrySet()) b.putInt(e.getKey()).put((byte) (e.getValue() ? 1 : 0));
        for (Map.Entry<Integer, int[]> e : points.entrySet()) b.putInt(e.getKey()).putInt(e.getValue()[0]).putInt(e.getValue()[1]);
        return java.util.Arrays.copyOf(b.array(), b.position());
    }

    void unpack(byte[] raw) {
        if (raw == null || raw.length < 17) return;
        ByteBuffer b = ByteBuffer.wrap(raw);
        told = b.getLong();
        due = b.getLong();
        int flags = b.get();
        over = (flags & 1) != 0;
        warned = (flags & 2) != 0;
        if ((flags & 4) != 0 && b.remaining() >= 16) {
            goal = place(b);
            end = place(b);
        }
        if ((flags & 8) != 0) for (int n = b.get(); n > 0; n--) {
            byte[] s = new byte[Plan.SIZE];
            b.get(s);
            sheet(s);
        }
        if ((flags & 16) != 0) for (int n = b.get(); n > 0; n--) guards.put(b.getInt(), b.get() == 1);
        while (b.remaining() >= POINT) add(b.getInt(), b.getInt(), b.getInt());
    }
}
