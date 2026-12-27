package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * What the things of this tribe say. Only the latest: there is no history of anybody's home. The phone that is next to a thing tells everybody,
 * and nobody else can speak for it.
 */
final class Things extends Part {
    private static final int THING = 26, GONE = 27; // envelopes
    static final int EACH = 20;     // so many may one phone speak for

    private Map<Long, Thing> all;
    private final Map<Long, Set<Integer>> told = new HashMap<>(); // who has the latest of ours
    private boolean dirty;

    Things(Hearth h) {
        super(h);
    }

    List<Thing> list() {
        synchronized (h) {
            List<Thing> out = new ArrayList<>();
            for (Thing t : all().values()) if (here(t)) out.add(t.copy());
            out.sort((a, b) -> a.name.compareToIgnoreCase(b.name) != 0 ? a.name.compareToIgnoreCase(b.name) : Long.compare(a.id, b.id));
            return out;
        }
    }

    private boolean here(Thing t) {
        Tribe.Person p = h.tribe.get(t.host);
        return t.host == h.me || p != null && !p.gone;
    }

    /** One of ours says something new, or has another name. */
    void say(long id, String name, Map<Integer, Integer> says) {
        synchronized (h) {
            if (h.me == 0 || h.closed) return;
            Thing was = all().get(id);
            if (was != null && was.host != h.me || was == null && count(h.me) >= EACH) return;
            List<String> fit = Note.split(Note.clean(name.getBytes(UTF_8)), Thing.NAME);
            if (fit.isEmpty()) return;
            Thing t = new Thing(id, h.me, fit.get(0));
            t.time = Math.max(h.world.now(), was == null ? 0 : was.time + 1);
            if (says == null && was != null) t.says.putAll(was.says);
            else if (says != null) for (Map.Entry<Integer, Integer> e : says.entrySet()) if (t.says.size() < Thing.SAYS) t.says.put(e.getKey(), e.getValue());
            keep(t, was);
            told.remove(id);
            for (Tribe.Person p : h.others()) tell(p);
        }
    }

    /** One of ours is no longer here. */
    void remove(long id) {
        synchronized (h) {
            Thing t = all().get(id);
            if (t == null || t.host != h.me) return;
            all().remove(id);
            told.remove(id);
            for (Tribe.Person p : h.others()) if (trusted(p)) h.post(p.device, Hearth.inside(GONE, ByteBuffer.allocate(8).putLong(id).array()), 0, false);
            changed();
        }
    }

    private int count(int host) {
        int n = 0;
        for (Thing t : all().values()) if (t.host == host) n++;
        return n;
    }

    private void keep(Thing t, Thing was) {
        all().put(t.id, t);
        if (t.alarm() && (was == null || !was.alarm())) h.world.alarm(t);
        changed();
    }

    private void changed() {
        dirty = true;
        h.keep();
        h.world.changed();
    }

    private boolean trusted(Tribe.Person p) {
        return p != null && p.id != h.me && !p.gone && !h.unproven.contains(p.device) && h.peers.ready(p.device);
    }

    /** Only to whoever is there. For the others there will be something newer when they come back. */
    private void tell(Tribe.Person p) {
        if (h.me == 0 || h.closed || !trusted(p) || !p.awake(h.world.now())) return;
        for (Thing t : all().values()) {
            if (t.host != h.me || h.mail.pending(p.device) >= Mail.EACH / 2 || !told.computeIfAbsent(t.id, x -> new HashSet<>()).add(p.id)) continue;
            h.post(p.device, Hearth.inside(THING, t.pack()), 0, false);
        }
    }

    @Override
    void met(Tribe.Person p) {
        tell(p);
    }

    @Override
    boolean knows(int kind) {
        return kind == THING || kind == GONE;
    }

    @Override
    boolean hear(int kind, Tribe.Person from, ByteBuffer b) {
        if (from == null || h.unproven.contains(from.device)) return true; // it says it again soon
        if (kind == GONE) {
            Thing t = b.remaining() < 8 ? null : all().get(b.getLong());
            if (t != null && t.host == from.id) {
                all().remove(t.id);
                changed();
            }
            return true;
        }
        Thing t = Thing.read(b, from.id);
        if (t == null || t.time > h.world.now() + Keys.SKEW) return true;
        Thing was = all().get(t.id);
        if (was != null && was.host != from.id && here(was) || was == null && count(from.id) >= EACH) return true;
        if (was != null && was.host == from.id && t.time <= was.time) return true;
        keep(t, was);
        return true;
    }

    // ---------------------------------------------------------------- on the disk

    private Map<Long, Thing> all() {
        if (all != null) return all;
        all = new TreeMap<>();
        byte[] saved = h.disk.load("things");
        for (ByteBuffer b = saved == null ? ByteBuffer.allocate(0) : ByteBuffer.wrap(saved); b.remaining() > 4; ) {
            Thing t = Thing.read(b, b.getInt());
            if (t == null) break;
            all.put(t.id, t);
        }
        return all;
    }

    @Override
    void save() {
        if (!dirty) return;
        dirty = false;
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        for (Thing t : all().values()) {
            byte[] head = ByteBuffer.allocate(4).putInt(t.host).array(), one = t.pack();
            out.write(head, 0, 4);
            out.write(one, 0, one.length);
        }
        h.disk.save("things", out.toByteArray());
    }
}
