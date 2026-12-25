package app.lumbre;

import java.util.HashMap;
import java.util.Map;

/**
 * Over which roads each phone of the family has reached us lately. A phone says everything over all its roads at once,
 * so a road that brings nothing when the others do is no longer there.
 */
final class Roads {
    static final int BLUE = 1, WIFI = 2, NET = 4;
    private static final long PAUSE = 30_000, LONG = 30 * 60_000;
    private static final int[] ALL = {BLUE, WIFI, NET};

    private static final class Trace {
        long before, start, last;                  // when it last began to speak after a pause, and the time before that
        final long[] heard = new long[ALL.length];
        long here;
    }

    private final Map<Long, Trace> traces = new HashMap<>();

    /** Something genuine came from this phone. True if that changes what "of" says. */
    synchronized boolean heard(long device, int road, long now) {
        int was = of(device, now);
        if (traces.size() > 200) traces.clear();
        Trace t = traces.computeIfAbsent(device, x -> new Trace());
        if (now - t.last > PAUSE) {
            t.before = t.start;
            t.start = now;
        }
        t.last = now;
        for (int i = 0; i < ALL.length; i++) if (ALL[i] == road) t.heard[i] = now;
        return of(device, now) != was;
    }

    /** This phone itself has spoken to us, without the internet and without anybody passing it on. True if that is news. */
    synchronized boolean here(long device, long now) {
        boolean was = near(device, now);
        if (traces.size() > 200) traces.clear();
        traces.computeIfAbsent(device, x -> new Trace()).here = now;
        return !was;
    }

    /**
     * Is it next to us? What "of" says is not enough: a phone that hears somebody over the internet passes it on over Bluetooth,
     * and so a thief at the other end of the world would seem to be here.
     */
    synchronized boolean near(long device, long now) {
        Trace t = traces.get(device);
        return t != null && t.here > 0 && now - t.here < 2 * 60_000;
    }

    /** The roads that work, added up. */
    synchronized int of(long device, long now) {
        Trace t = traces.get(device);
        if (t == null) return 0;
        long since = now - t.start < PAUSE ? t.before : t.start; // give the slower roads a moment
        int out = 0;
        for (int i = 0; i < ALL.length; i++) if (t.heard[i] > 0 && t.heard[i] >= since && now - t.heard[i] < LONG) out |= ALL[i];
        return out;
    }
}
