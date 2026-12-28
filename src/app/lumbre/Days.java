package app.lumbre;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * The days on which we have been next to somebody: their phone spoke to ours itself, over Bluetooth or the same Wi-Fi.
 * Only the day, only for the pets, and only here: it is never sent. Whoever switches the pets off, forgets it.
 */
final class Days extends Part {
    private static final int MOST = 400; // for each person

    private Map<Integer, TreeSet<Integer>> all;
    private boolean dirty, off;
    int changes;

    Days(Hearth h) {
        super(h);
    }

    /** This phone is here. It says so all the time, and once a day is enough. */
    void seen(long device) {
        synchronized (h) {
            Tribe.Person p = h.tribe.byDevice(device);
            if (off || h.closed || p == null || p.gone || p.id == h.me) return;
            TreeSet<Integer> days = all().computeIfAbsent(p.id, x -> new TreeSet<>());
            if (!days.add((int) (h.world.now() / Keys.DAY))) return;
            if (days.size() > MOST) days.pollFirst();
            changed();
        }
    }

    void on(boolean yes) {
        synchronized (h) {
            off = !yes;
            if (yes || all().isEmpty()) return;
            all().clear();
            changed();
        }
    }

    /** Hearth has its lock. */
    Map<Integer, TreeSet<Integer>> all() {
        if (all != null) return all;
        all = new HashMap<>();
        byte[] raw = h.disk.load("days");
        if (raw != null) for (ByteBuffer b = ByteBuffer.wrap(raw); b.remaining() >= 8; ) all.computeIfAbsent(b.getInt(), x -> new TreeSet<>()).add(b.getInt());
        return all;
    }

    private void changed() {
        changes++;
        dirty = true;
        h.keep();
    }

    @Override
    void save() {
        if (!dirty) return;
        dirty = false;
        all().keySet().removeIf(p -> h.tribe.get(p) == null || h.tribe.get(p).gone);
        int n = 0;
        for (TreeSet<Integer> days : all.values()) n += days.size();
        ByteBuffer b = ByteBuffer.allocate(8 * n);
        for (Map.Entry<Integer, TreeSet<Integer>> e : all.entrySet()) for (int day : e.getValue()) b.putInt(e.getKey()).putInt(day);
        h.disk.save("days", b.array());
    }

    @Override
    boolean knows(int kind) {
        return false;
    }

    @Override
    boolean hear(int kind, Tribe.Person from, ByteBuffer b) {
        return true;
    }
}
