package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Where we go, the way there, and who would be warned if we did not come back. */
final class Outings extends Part {
    private static final int TRACK = 19, PLAN = 20, GUARD = 22; // envelopes

    Outings(Hearth h) {
        super(h);
    }

    private final Map<Long, Route> routes = new HashMap<>();
    private final Set<Item> walked = new HashSet<>();             // to be written down
    private final Map<String, Note> pages = new HashMap<>();      // the last envelope with each page: a newer one takes its place

    private static String file(Item i) {
        return "route-" + Long.toHexString(i.id);
    }

    private Route route(Item i) {
        return routes.computeIfAbsent(i.id, x -> {
            Route r = new Route(i.time, i.due);
            r.unpack(h.disk.load(file(i)));
            return r;
        });
    }

    /** For drawing it. */
    Route walk(Item i) {
        synchronized (h) {
            return route(i).copy();
        }
    }

    private List<Item> outings() {
        List<Item> out = new ArrayList<>();
        for (Item i : h.story.since(h.world.now() - Route.FAR - Route.LONG)) if (i.kind == Item.OUTING && route(i).on(h.world.now())) out.add(i);
        return out;
    }

    /** Somebody else's, or null. */
    Item away() {
        synchronized (h) {
            for (Item i : outings()) if (i.author != h.me) return i;
            return null;
        }
    }

    /** Somebody else who is out there now, and where they were last. */
    static final class Mate {
        int person, animal;
        int[] at;
        long seen;
    }

    /** The others who let us see where they are. In a group everybody sets off for themselves, and then all see each other. */
    List<Mate> mates(int except) {
        synchronized (h) {
            Map<Integer, Mate> out = new java.util.TreeMap<>();
            for (Item i : outings()) {
                Route r = route(i);
                Tribe.Person p = h.tribe.get(i.author);
                if (i.author == h.me || i.author == except || p == null || p.gone || r.points.isEmpty()) continue;
                Mate m = new Mate();
                m.person = i.author;
                m.animal = p.animal;
                m.at = r.points.lastEntry().getValue();
                m.seen = r.seen();
                Mate o = out.get(m.person);
                if (o == null || o.seen < m.seen) out.put(m.person, m);
            }
            return new ArrayList<>(out.values());
        }
    }

    /** Our own outing, while it lasts. */
    Item outing() {
        synchronized (h) {
            for (Item i : outings()) if (i.author == h.me) return i;
            return null;
        }
    }

    /** The newest outing of this conversation that has a plan with heights and is still going on, or null. */
    Item climbing(long circle) {
        synchronized (h) {
            Item out = null;
            for (Item i : outings()) if (i.circle() == circle && route(i).plan != null && route(i).plan.steep()) out = i;
            return out;
        }
    }

    /** Null if we are already on one. */
    Item go(String place, long due, Set<Integer> to) {
        synchronized (h) {
            return go(place, due, to, null, null, null);
        }
    }

    Item go(String place, long due, Set<Integer> to, int[] goal, int[] end, Plan plan) {
        synchronized (h) {
            if (h.me == 0 || h.closed || outing() != null) return null;
            Item i = h.item(Item.OUTING, to);
            if (!Route.sane(i.time, due)) return null;
            i.due = due;
            List<String> name = Note.split(place, Item.room(i.list.length) - 8);
            i.text = name.isEmpty() ? "" : name.get(0);
            Route r = route(i);
            r.told = i.time;
            r.goal = goal;
            r.end = end;
            r.plan(plan);
            walked.add(i);
            h.story.add(i);
            h.deliver(i);
            h.keep();
            h.world.changed();
            return i;
        }
    }

    /** We are here. */
    void here(long time, double lat, double lon) {
        synchronized (h) {
            Item i = outing();
            if (i == null || !route(i).add((int) ((time - i.time) / 1000), (int) Math.round(lat * 1e6), (int) Math.round(lon * 1e6))) return;
            tellRoute(i);
        }
    }

    /** It will take longer, or we are back. */
    void back(Item i, long due, boolean over) {
        synchronized (h) {
            Route r = route(i);
            if (h.closed || i.author != h.me || !r.on(h.world.now()) || !Route.sane(r.start, due)) return;
            r.due = due;
            r.over = over;
            r.warned = false;
            tellRoute(i);
        }
    }

    private void tellRoute(Item i) {
        Route r = route(i);
        r.told = Math.max(r.told + 1, h.world.now());
        walked.add(i);
        for (int id : i.list) {
            Tribe.Person p = h.tribe.get(id);
            if (id != h.me && i.sent.contains(id) && p != null && !p.gone && (i.family || !h.unproven.contains(p.device)) && h.peers.ready(p.device)) tellRoute(p.device, i, r.pages() - 1);
        }
        h.keep();
        h.world.changed();
    }

    private void tellRoute(long device, Item i, int page) {
        String name = device + "/" + i.id + "/" + page;
        Note old = pages.get(name);
        if (old != null && h.mail.all().contains(old)) h.mail.done(old, new byte[16]); // it had not arrived, and this one says more
        pages.put(name, h.post(device, Hearth.inside(TRACK, ByteBuffer.allocate(8 + Route.SIZE).putLong(i.id).put(route(i).page(page)).array()), 0, false));
    }

    private boolean walks(Tribe.Person from, ByteBuffer b, boolean plan) {
        Item i = h.story.get(b.getLong());
        if (i == null) return false;
        // Only their own phone says where they are, and not one that came later and nobody here knows.
        if (i.kind != Item.OUTING || from == null || i.author != from.id || h.unproven.contains(from.device) && !i.guest) return true;
        Route r = route(i);
        boolean before = r.over;
        if (plan ? !r.sheet(Hearth.read(b, new byte[Plan.SIZE])) : !r.hear(b, h.world.now())) return true;
        walked.add(i);
        h.keep();
        if (r.on(h.world.now())) guard(i);
        if (r.over && !before) h.world.back(i);
        h.world.changed();
        return true;
    }

    private final Map<Long, Boolean> guarding = new HashMap<>(); // what we have told each walker

    /** Whoever goes out wants to know that somebody would really be warned. */
    private void guard(Item i) {
        Tribe.Person p = h.tribe.get(i.author);
        boolean can = h.world.canWarn();
        if (i.author == h.me || p == null || p.gone || !h.peers.ready(p.device) || Boolean.valueOf(can).equals(guarding.get(i.id))) return;
        guarding.put(i.id, can);
        h.post(p.device, Hearth.inside(GUARD, ByteBuffer.allocate(9).putLong(i.id).put((byte) (can ? 1 : 0)).array()), 0, false);
    }

    /** Who should be back by now. Each is said once: to ourselves when the time comes, about the others half an hour later. */
    List<Item> late(boolean shown) {
        synchronized (h) {
            List<Item> out = new ArrayList<>();
            for (Item i : outings()) {
                Route r = route(i);
                guard(i);
                if (!shown) continue; // it counts as said only when somebody can see it
                if (r.warned || !r.late(h.world.now(), i.author == h.me ? 0 : Route.GRACE)) continue;
                r.warned = true;
                walked.add(i);
                out.add(i);
            }
            if (!out.isEmpty()) h.keep();
            return out;
        }
    }

    @Override
    boolean knows(int kind) {
        return kind == TRACK || kind == PLAN || kind == GUARD;
    }

    @Override
    boolean hear(int kind, Tribe.Person from, ByteBuffer b) {
        return kind == GUARD ? guarded(from, b) : walks(from, b, kind == PLAN);
    }

    private boolean guarded(Tribe.Person from, ByteBuffer b) {
        Item i = h.story.get(b.getLong());
        if (from == null || i == null || i.kind != Item.OUTING || i.author != h.me || !i.isFor(from.id)) return true;
        route(i).guards.put(from.id, b.get() == 1);
        walked.add(i);
        h.keep();
        h.world.changed();
        return true;
    }

    @Override
    void sent(long device, Item i) {
        if (i.kind != Item.OUTING) return;
        Route r = route(i);
        for (int n = 0; n < r.pages(); n++) tellRoute(device, i, n);
        if (r.plan != null) for (byte[] s : r.sheets) h.post(device, Hearth.inside(PLAN, ByteBuffer.allocate(8 + Plan.SIZE).putLong(i.id).put(s).array()), 0, false);
    }

    @Override
    void erased(Item i) {
        if (i.kind != Item.OUTING) return;
        routes.remove(i.id);
        walked.remove(i);
        h.disk.file(file(i)).delete();
    }

    @Override
    void save() {
        for (Item i : walked) h.disk.save(file(i), route(i).pack());
        walked.clear();
    }
}
