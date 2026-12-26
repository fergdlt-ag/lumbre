package app.lumbre;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Everything Lumbre knows and decides, without a word about Android, so that a whole tribe can be simulated in the tests.
 *
 * A message is sealed once for each person on its list. A recording travels once, sealed with its own key,
 * and that key goes in the envelopes. What a phone misses, any other phone hands over later.
 */
final class Hearth {
    /** What the phone does for us. */
    interface World {
        long now();

        void send(Packet p, byte[] stream, int seq, Keys key);

        /** The family key has changed, or there is one more door: listen there too. */
        void keys();

        void later(Runnable r, long ms);

        void changed();

        void arrived(Item i);

        default void removed(Item i) { }

        /** Would the person see a warning from this phone? They may have switched our notifications off. */
        default boolean canWarn() { return true; }

        /** Somebody is back from their outing. */
        default void back(Item i) { }

        /** The family meets somewhere else, or has finished moving: see "places". */
        default void places() { }

        void piece(Item i, int n, byte[] audio);

        void over(Item i);

        void news(int what, Tribe.Person p);

        /** Is this phone next to ours, on the same Wi-Fi or within reach of Bluetooth? Nobody can be there from far away. */
        boolean near(long device);

        /** Is there a connection that costs nothing, good enough for a video? */
        boolean roomy();

        /** Starts or stops listening where the pieces of this photo or video pass. */
        void follow(byte[] media, boolean yes);
    }

    static final int JOINED = 1, MOVED = 2, REPLACED = 3, EXPELLED = 4, WELCOME = 5, APPROVED = 6, KNOCK = 7; // news

    // What an envelope can hold, besides a message (Item.TEXT, Item.VOICE)
    private static final int CLAIM = 3, TRIBE = 4, OFFER = 5, ASK = 6, END = 7, UPDATE = 8, FAMILY = 11, SERVER = 13, SEAL = 14, FAR = 16, TRACK = 19, PLAN = 20, RUNS = 21, GUARD = 22; // 15 and 17 were the four words of versions 1.26 to 1.29
    static final long TICKET = 10 * 60_000;
    private static final int BATCH = 20, KNOCKS = 24, STRANGE = 100;
    private static final long LATE = 5 * 60_000;

    final Peers peers;
    final Tribe tribe = new Tribe();
    final Voices voices, media;
    private final Story story;
    private final Mail mail;
    private final World world;
    private final Disk disk;
    private final long inviter;
    private final Keys first;

    /** The family key, then older ones for whoever was away when it changed, and the doors we have opened with a QR. */
    private final List<Keys> ring = new ArrayList<>();
    private final Map<Long, Keys> road = new HashMap<>();      // under which key we last heard each phone
    private final Set<Long> caught = new HashSet<>();          // phones that have the present family key
    private final Map<Long, Long> toldKey = new HashMap<>();
    private final Map<Long, Long> knocked = new HashMap<>();
    private final Set<Long> pushing = new HashSet<>();
    private final java.util.LinkedHashSet<String> strange = new java.util.LinkedHashSet<>(); // recordings without a message
    private Object[] offered; // a family key we did not take, {key, when}. News about who is an admin may change that
    private long welcomed;  // when this phone was let in

    int me;                 // our number in the tribe, 0 until an admin has let us in
    String name;
    int animal;
    volatile boolean forgotten; // this phone is being cleared: write nothing more
    boolean online, closed; // closed: this phone no longer speaks for anybody
    volatile boolean ears;     // this phone is listening
    private final Map<Integer, Approval> approvals = new java.util.TreeMap<>(); // each admin's latest, by who made it: 0 for one kept by version 1.23
    private Server server;
    private final Map<Long, Long> toldServer = new HashMap<>();

    private final Set<Integer> doubts = new TreeSet<>();              // changed phones, and nobody here has said "it is them"
    private final Set<Long> unproven = new HashSet<>();               // the phones an admin put in somebody's place, until we say "it is them"
    private final Set<Long> trusted = new HashSet<>();                // new phones that may have their history back
    private final Map<Long, String> sources = new LinkedHashMap<>();  // who offers us our history, and how far we are
    private final Map<String, long[]> tickets = new HashMap<>();      // {person or 0, until}
    private final Map<Long, Tribe.Person> knocking = new LinkedHashMap<>(); // scanned a QR, and wait for an admin to say who it is
    private final Set<Long> newcomers = new HashSet<>();                     // of those, who came with a QR for somebody new
    private long farAt;                                                      // at the door: when we were last told that we are too far
    private final Set<Long> greeting = new HashSet<>();
    private final Map<Long, byte[]> got = new HashMap<>();
    private final Map<Long, Long> toldTribe = new HashMap<>();
    private final Set<Long> toldApproval = new HashSet<>();
    int version;                                                  // of Lumbre on this phone
    private final Set<Long> toldVersion = new HashSet<>();        // the admins' phones that know it
    private final Map<Integer, Integer> versions = new HashMap<>(); // what the others have, as far as an admin knows
    private boolean answering, saving, dirtyMail, dirtyTribe, gotDoor;
    private byte[] fetching, puzzle;
    private int knocks;

    /** What we could not get, and when it is worth asking again: after 1 minute, 10 minutes, an hour, then every 6 hours. */
    private static final long[] PAUSE = {60_000, 10 * 60_000, 60 * 60_000, 6 * 60 * 60_000};
    private final Map<Object, long[]> tries = new HashMap<>(); // {rounds without success, not before}
    private final Set<Long> asking = new HashSet<>();
    private final Map<Long, TreeSet<String>> batch = new HashMap<>(); // what has come of the page we asked for, over several tries
    private long asked;

    Hearth(World world, Disk disk, Keys first, String name, int animal) {
        this.world = world;
        this.disk = disk;
        this.first = first;
        inviter = first.inviter;
        this.name = name;
        this.animal = animal;
        peers = new Peers(disk.load("peers"));
        voices = new Voices(disk, "voice-", Packet.CHUNK, Ear.MAX);
        media = new Voices(disk, "media-", Packet.BIG, Item.MOST / Packet.BIG + 1);
        story = new Story(disk);
        mail = new Mail(peers.me);
        mail.fromBytes(disk.load("mail"));
        byte[] place = disk.load("server");
        server = place == null ? null : Server.fromBytes(place);
        if (server == null) {
            server = new Server(0, first.relay, "", world.now());
            server.arrived = server.done = true;
        }
        openRing(disk.load("keys"));
        for (String n : voices.oldest()) strange.add(n);
        strange.removeIf(story::knows);
        waiting(disk.load("knocking"));
        disk.file("words").delete(); // of versions 1.26 to 1.29
        byte[] had = disk.load("versions");
        for (ByteBuffer b = ByteBuffer.wrap(had == null ? new byte[0] : had); b.remaining() >= 8; ) versions.put(b.getInt(), b.getInt());
        byte[] saved = disk.load("tribe");
        if (saved != null) recall(saved);
        else if (inviter == peers.me) { // we light the fire
            Tribe.Person p = tribe.draft(Tribe.number(peers.me), world.now());
            p.device = peers.me;
            p.admin = true;
            p.name = name;
            p.animal = animal;
            tribe.merge(p, world.now());
            me = p.id;
        }
        dirtyTribe = true;
        save();
        if (me == 0) world.later(this::knock, 3000);
    }

    /** Did nobody open the door? */
    synchronized boolean lockedOut() {
        return me == 0 && knocks >= patience();
    }

    /** Two minutes for somebody to open, and ten once the admin's phone has answered: a person has to look, and say yes. */
    private int patience() {
        return doorCode() == null ? KNOCKS : 5 * KNOCKS;
    }

    /** Until an admin lets us in, we keep calling, but not for ever. */
    private synchronized void knock() {
        if (me != 0 || knocks >= patience()) return; // then the person decides
        knocks++;
        hello();
        world.later(this::knock, 5000);
        if (knocks == patience()) world.changed();
    }

    // ---------------------------------------------------------------- the family key

    private void openRing(byte[] saved) {
        for (ByteBuffer b = ByteBuffer.wrap(saved == null ? new byte[0] : saved); b.hasRemaining(); ) {
            int epoch = b.getInt();
            long until = b.getLong();
            Keys k = Keys.fromBytes(read(b, new byte[b.getShort()]));
            if (k == null) continue;
            k.epoch = epoch;
            k.until = until;
            ring.add(k);
        }
        if (!ring.isEmpty()) return;
        Keys k = first.isBlank() ? Keys.create(server.now, today(), peers.me) : first;
        if (inviter == peers.me) k.epoch = (int) (world.now() / 1000);
        ring.add(k);
        saveRing();
    }

    private void saveRing() {
        ByteBuffer b = ByteBuffer.allocate(ring.size() * (14 + Qr.MAX));
        for (Keys k : ring) {
            byte[] x = k.toBytes();
            b.putInt(k.epoch).putLong(k.until).putShort((short) x.length).put(x);
        }
        disk.save("keys", Arrays.copyOf(b.array(), b.position()));
    }

    /** Are the family keys safely written down? */
    boolean holdsKeys() {
        return disk.load("keys") != null;
    }

    private int today() {
        return (int) (world.now() / Keys.DAY);
    }

    private Keys current() {
        return ring.get(0);
    }

    /** Every key we listen to, the present one first. */
    synchronized List<Keys> ring() {
        if (ring.subList(1, ring.size()).removeIf(k -> k.until < world.now())) saveRing();
        return new ArrayList<>(ring);
    }

    /** Another phone agrees on today's date, so what opens older days can go for good. */
    synchronized void advance(int day) {
        boolean any = false;
        for (int i = 0; i < ring.size(); i++) if (ring.get(i).day < day - 1) {
            ring.set(i, ring.get(i).from(day - 1));
            any = true;
        }
        if (any) saveRing();
    }

    /** What the QR shows: for somebody new (0), or to give a person their identity back. The door leads only to us. */
    synchronized Keys invite(int person) {
        Keys door = first.door(today(), peers.me, ticket(person), server.now);
        door.until = world.now() + TICKET + 60_000;
        for (int i = ring.size() - 1, doors = 0; i > 0; i--) if (ring.get(i).epoch == 0 && ++doors > 4) ring.remove(i);
        ring.add(door);
        saveRing();
        world.keys();
        return door;
    }

    /** A new family key, because somebody who knows the old one should no longer hear us. */
    private void rotate() {
        Keys k = Keys.create(server.now, today() - 1, peers.me);
        k.epoch = (int) Math.max(world.now() / 1000, current().epoch + 1L);
        adopt(k);
        for (Tribe.Person o : others()) tellKey(o.device);
    }

    private void adopt(Keys k) {
        if (current().epoch == 0) ring.clear(); // we have come in: the door is behind us
        else current().until = world.now() + Mail.KEEP;
        ring.removeIf(o -> o.epoch == k.epoch);
        ring.add(0, k);
        while (ring.size() > 12) ring.remove(ring.size() - 1);
        caught.clear();
        toldKey.clear();
        saveRing();
        world.keys();
    }

    /** Hands the present key to a member who does not have it. Any phone can carry the envelope. */
    private void tellKey(long device) {
        Keys k = current();
        if (!admin() || k.epoch == 0 || caught.contains(device) || !peers.ready(device)) return;
        Long told = toldKey.get(device);
        if (told != null && world.now() - told < 60 * 60_000) return; // the envelope waits for them in every phone
        toldKey.put(device, world.now());
        post(device, inside(FAMILY, k.parcel(today())), 0, true);
    }

    // ---------------------------------------------------------------- memory

    private void keep() {
        if (saving) return;
        saving = true;
        world.later(this::save, 400);
    }

    synchronized void save() {
        saving = false;
        if (forgotten) return;
        byte[] p = peers.changes();
        if (p != null) disk.save("peers", p);
        if (dirtyTribe) disk.save("tribe", remember());
        if (dirtyMail) disk.save("mail", mail.toBytes());
        dirtyTribe = dirtyMail = false;
        story.save();
        for (Item i : walked) disk.save(file(i), route(i).pack());
        walked.clear();
    }

    private byte[] remember() {
        byte[] t = tribe.toBytes();
        ByteBuffer b = ByteBuffer.allocate(76 + 12 * tribe.people().size() + t.length + 4 * doubts.size() + 8 * trusted.size() + 40 * sources.size() + 40);
        b.putInt(me).putLong(welcomed).put((byte) (closed ? 1 : 0)).putInt(t.length).put(t).putInt(doubts.size());
        for (int d : doubts) b.putInt(d);
        b.putInt(trusted.size());
        for (long d : trusted) b.putLong(d);
        b.putInt(sources.size());
        for (Map.Entry<Long, String> e : sources.entrySet()) b.putLong(e.getKey()).put(e.getValue().getBytes(UTF_8));
        Approval best = approved();
        b.putInt(best == null ? 0 : best.version);
        if (best != null) b.put(bytes(best.hash));
        b.putInt(tribe.people().size());
        for (Tribe.Person p : tribe.people()) b.putInt(p.id).putLong(p.heard);
        ByteBuffer all = ByteBuffer.allocate(4 + 48 * approvals.size() + 4 + 8 * unproven.size()).putInt(approvals.size());
        for (Approval a : approvals.values()) all.putInt(a.by).putLong(a.at).putInt(a.version).put(bytes(a.hash));
        all.putInt(unproven.size());
        for (long d : unproven) all.putLong(d);
        byte[] start = Arrays.copyOf(b.array(), b.position());
        return ByteBuffer.allocate(start.length + all.position()).put(start).put(all.array(), 0, all.position()).array();
    }

    private void recall(byte[] raw) {
        ByteBuffer b = ByteBuffer.wrap(raw);
        me = b.getInt();
        welcomed = b.getLong();
        closed = b.get() == 1;
        byte[] t = new byte[b.getInt()], at = new byte[32];
        b.get(t);
        for (Tribe.Person p : Tribe.read(t)) tribe.merge(p, Long.MAX_VALUE / 2);
        for (int n = b.getInt(); n > 0; n--) doubts.add(b.getInt());
        for (int n = b.getInt(); n > 0; n--) trusted.add(b.getLong());
        for (int n = b.getInt(); n > 0; n--) {
            long d = b.getLong();
            b.get(at);
            sources.put(d, new String(at, UTF_8));
        }
        int v = b.getInt();
        if (v != 0) {
            b.get(at);
            approvals.put(0, new Approval(v, hex(at)));
        }
        for (int n = b.hasRemaining() ? b.getInt() : 0; n > 0; n--) { // files of version 1.10 end before this
            Tribe.Person p = tribe.get(b.getInt());
            long heard = b.getLong();
            if (p != null) p.heard = heard;
        }
        if (b.remaining() >= 4) { // files of version 1.23 end before this
            approvals.clear();
            for (int n = b.getInt(); n > 0; n--) {
                int by = b.getInt();
                long when = b.getLong();
                Approval a = new Approval(b.getInt(), hex(read(b, new byte[32])));
                a.by = by;
                a.at = when;
                approvals.put(by, a);
            }
        }
        if (b.remaining() >= 4) for (int n = b.getInt(); n > 0; n--) unproven.add(b.getLong());
        else for (int d : doubts) if (tribe.get(d) != null) unproven.add(tribe.get(d).device); // files of version 1.28 end before this
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }

    private static byte[] bytes(String hex) {
        byte[] b = new byte[hex.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    // ---------------------------------------------------------------- the tribe

    synchronized boolean admin() {
        Tribe.Person p = tribe.get(me);
        return !closed && p != null && p.admin && !p.gone;
    }

    /** Everybody else. */
    synchronized List<Tribe.Person> others() {
        List<Tribe.Person> out = tribe.people();
        out.removeIf(p -> p.id == me);
        return out;
    }

    /** A ticket for a QR: for a newcomer (0), or to give somebody their identity back on a new phone. */
    private byte[] ticket(int person) {
        byte[] t = Keys.random(6);
        t[0] = (byte) (person == 0 ? t[0] & ~1 : t[0] | 1); // so that the new phone knows whether to ask for a name
        tickets.put(hex(t), new long[]{person, world.now() + TICKET});
        return t;
    }

    private boolean inviting() {
        tickets.values().removeIf(t -> t[1] < world.now());
        return admin() && !tickets.isEmpty();
    }

    synchronized void appoint(int person, boolean admin) {
        Tribe.Person p = tribe.draft(person, world.now());
        p.admin = admin;
        decide(p);
    }

    synchronized void expel(int person) {
        Tribe.Person p = tribe.draft(person, world.now());
        p.gone = true;
        p.admin = false;
        decide(p);
    }

    private void decide(Tribe.Person p) {
        if (!admin() || p.id == me) return;
        Tribe.Person before = tribe.get(p.id);
        long old = before == null ? 0 : before.device;
        absorb(p, true);
        boolean over = old != 0 && (old != p.device || p.gone);
        if (over) tell(old, true); // so that the old phone learns it is over
        if (over) rotate();  // and hears nothing more
        toldKey.remove(p.device);
        for (Tribe.Person o : others()) {
            tell(o.device);
            tellKey(o.device);
        }
    }

    /** Sends a phone the whole list, and the approved version. */
    private void tell(long device) {
        tell(device, !caught.contains(device));
    }

    private void tell(long device, boolean door) {
        if (!admin() || !peers.ready(device)) return;
        toldTribe.put(device, world.now());
        byte[] all = tribe.toBytes();
        int most = 5 * Tribe.ENTRY;
        for (int at = 0; at < all.length; at += most)
            post(device, inside(TRIBE, Arrays.copyOfRange(all, at, Math.min(all.length, at + most))), 0, door);
        toldApproval.remove(device);
        tellApproval(device);
        tellServer(device);
    }

    /**
     * Each admin speaks for their own approval only, so that it ends when they stop being an admin. For the same reason
     * nobody else tells a phone that has just come in: we do, when we first hear it.
     */
    private void tellApproval(long device) {
        Approval a = approvals.get(me);
        if (a == null || !admin() || !a.same(approved()) || !peers.ready(device) || !toldApproval.add(device)) return;
        post(device, inside(UPDATE, ByteBuffer.allocate(36).putInt(a.version).put(bytes(a.hash)).array()), 0, false);
    }

    /** One decision of an admin reaches this phone. */
    private void absorb(Tribe.Person p, boolean mine) {
        int id = p.id;
        Tribe.Person was = tribe.get(id);
        long before = was == null ? 0 : was.device;
        int what = tribe.merge(p, world.now());
        if (what == Tribe.SAME) return;
        dirtyTribe = true;
        if (p.device == peers.me && !p.gone) {
            boolean first = me == 0;
            me = id;
            if (first) welcomed = world.now();
            closed = false;
            if (first && !p.name.isEmpty()) {
                name = p.name;
                animal = p.animal;
            }
            if (first) world.news(WELCOME, p);
        } else if (id == me) {
            closed = true;
            world.news(p.gone ? EXPELLED : REPLACED, p);
        } else if (me != 0 && (what == Tribe.MOVED || what == Tribe.JOINED && before != 0 && before != p.device)) { // also by the back door: out, and in again
            for (Item i : story.since(0)) if (i.author == id && i.guest) { // whoever that was, it is not this phone's to confirm
                i.guest = false;
                i.unsure = true;
                story.touch(i);
            }
            unproven.remove(before);
            for (Item i : story.markers) if (i.author == me && i.sent.remove(id)) {
                i.reached.remove(id);
                story.touch(i);
            }
            if (mine) trust(p);
            else question(p);
            world.news(MOVED, p);
        } else if (me != 0 && what == Tribe.JOINED) {
            if (!mine && p.when * 1000L > welcomed && namesake(p)) question(p);
            world.news(JOINED, p);
        }
        if (what == Tribe.LEFT) doubts.remove(id);
        keep();
        world.changed();
    }

    /** People who say they have a new phone. */
    /**
     * An admin decides who comes in, but not who somebody is: that is for each of us to say. Until then nothing private goes to
     * that phone, and what it says is marked.
     */
    private void question(Tribe.Person p) {
        doubts.add(p.id);
        unproven.add(p.device);
    }

    synchronized boolean unproven(int person) {
        Tribe.Person p = tribe.get(person);
        return p != null && unproven.contains(p.device);
    }

    /** Is there, or was there, somebody else with this name? */
    synchronized boolean namesake(Tribe.Person p) {
        for (Tribe.Person o : tribe.people()) if (o.id != p.id && !o.name.isEmpty() && o.name.trim().equalsIgnoreCase(p.name.trim())) return true;
        return false;
    }

    synchronized List<Tribe.Person> doubts() {
        List<Tribe.Person> out = new ArrayList<>();
        for (int d : doubts) if (tribe.get(d) != null && !tribe.get(d).gone) out.add(tribe.get(d));
        return out;
    }

    /** "Yes, it is them": their new phone may have back what we said to each other. */
    /** False if it is a yes from far away: then nothing has changed. */
    synchronized boolean confirm(int person, boolean yes) {
        Tribe.Person p = tribe.get(person);
        if (p == null || yes && !world.near(p.device)) return false; // a yes is said face to face: from far away anybody can sound like them
        if (!doubts.remove(person) && !unproven(person)) return true;
        if (yes) {
            unproven.remove(p.device);
            for (Item i : story.since(0)) if (i.author == person && i.guest) {
                i.guest = false;
                story.touch(i);
            }
            trust(p);
            for (Item i : story.since(world.now() - Mail.KEEP)) if (i.author == me) deliver(i); // what was waiting for this
        }
        dirtyTribe = true;
        keep();
        world.changed();
        return true;
    }

    private void trust(Tribe.Person p) {
        trusted.add(p.device);
        dirtyTribe = true;
        if (peers.ready(p.device)) post(p.device, inside(OFFER, new byte[0]), 0, false);
    }

    // ---------------------------------------------------------------- where the family meets

    /** An admin moves the family to another server. Nobody else has to do anything, or be there at the same time. */
    synchronized void move(String place) {
        if (!admin() || !place.matches(Keys.RELAY) || place.equals(server.now)) return;
        go(new Server(server.number + 1, place, server.now, world.now()));
        for (Tribe.Person o : others()) tellServer(o.device);
    }

    private void go(Server s) {
        s.arrived = s.now.equals(server.now) && server.arrived;
        server = s;
        toldServer.clear();
        disk.save("server", s.toBytes());
        world.places();
        if (s.arrived) hello();
        settled();
    }

    /** This phone has been connected there. */
    synchronized void reached(String place) {
        if (server.arrived || !place.equals(server.now)) return;
        server.arrived = true;
        disk.save("server", server.toBytes());
        hello();
        settled();
    }

    /** When everybody has arrived, one connection is enough again. Never before we have seen that the new place works. */
    private void settled() {
        if (server.done || !server.arrived || me == 0) return;
        for (Tribe.Person o : others()) if (o.server != (server.number & 255) && world.now() - Math.max(o.heard, server.since) < Server.PATIENCE) return; // somebody with an older version is not left behind
        world.later(() -> {
            synchronized (this) { // a last greeting has gone out in both places
                if (server.done || !server.arrived) return;
                server.done = true;
                disk.save("server", server.toBytes());
                world.places();
            }
        }, 60_000);
    }

    private void tellServer(long device) {
        if (!admin() || server.number == 0 || !peers.ready(device)) return;
        Long told = toldServer.get(device);
        if (told != null && world.now() - told < Keys.DAY) return;
        toldServer.put(device, world.now());
        post(device, inside(SERVER, server.pack()), 0, false);
    }

    synchronized Server server() {
        return server;
    }

    /** Lumbre itself proposes another server from this version on. Families with one of their own stay there. */
    private void follow() {
        String latest = Server.OURS[Server.OURS.length - 1];
        for (String old : Server.OURS) if (old.equals(server.now) && !old.equals(latest)) {
            move(latest);
            return;
        }
    }

    /** The admins see who still needs an update. */
    private void tellVersion(Tribe.Person p) {
        if (version > 0 && p.admin && peers.ready(p.device) && toldVersion.add(p.device)) post(p.device, inside(RUNS, ByteBuffer.allocate(4).putInt(version).array()), 0, false);
    }

    /** The version somebody has, or 0: then it is one that did not say so yet, up to 1.34. */
    synchronized int version(int person) {
        return versions.getOrDefault(person, 0);
    }

    synchronized void approve(Approval a) {
        if (!admin()) return;
        a.by = me;
        a.at = world.now();
        approvals.put(me, a);
        dirtyTribe = true;
        for (Tribe.Person o : others()) tell(o.device);
        keep();
    }

    /**
     * The version to install. It counts only while whoever approved it is an admin: an admin who has been removed
     * cannot hold the family to their choice, not even to a version that will never exist. Approvals kept by version 1.23
     * do not say who made them: any admin's approval takes their place.
     */
    synchronized Approval approved() {
        Approval best = null;
        for (Approval a : approvals.values()) {
            Tribe.Person p = tribe.get(a.by);
            if (a.by != 0 && (p == null || !p.admin || p.gone)) continue;
            if (best == null || best.by == 0 || a.by != 0 && a.version > best.version) best = a;
        }
        return best;
    }

    // ---------------------------------------------------------------- saying something

    /** The people a message is for: some of them, or all if none is named. */
    private Item item(int kind, Set<Integer> to) {
        Item i = new Item();
        i.kind = kind;
        i.id = Keys.RANDOM.nextLong();
        i.author = me;
        // The time of our own clock, but never before something we have already heard: an answer always follows its question.
        i.time = Math.max(world.now(), Math.min(story.latest() + 1, world.now() + Keys.SKEW - 60_000));
        i.family = to.isEmpty();
        Set<Integer> list = new TreeSet<>(to);
        if (i.family) for (Tribe.Person p : tribe.people()) list.add(p.id);
        list.add(me);
        list.removeIf(p -> tribe.get(p) == null || tribe.get(p).gone);
        i.list = new int[list.size()];
        int n = 0;
        for (int p : list) i.list[n++] = p;
        return i;
    }

    synchronized boolean write(String text, Set<Integer> to) {
        if (me == 0 || closed || text.trim().isEmpty()) return false;
        int people = item(Item.TEXT, to).list.length, k = 0;
        for (String piece : Note.split(text, Item.room(people))) {
            Item i = item(Item.TEXT, to);
            i.time += k++;
            i.text = piece;
            story.add(i);
            deliver(i);
        }
        keep();
        world.changed();
        return true;
    }

    /** Starts a spoken message. The key goes first, so that it can be heard live. */
    synchronized Item speak(Set<Integer> to) {
        if (me == 0 || closed) return null;
        Item i = item(Item.VOICE, to);
        i.voice = Keys.random(16);
        i.key = Keys.random(32);
        story.add(i);
        deliver(i);
        keep();
        return i;
    }

    synchronized void piece(Item i, int n, byte[] audio, byte[] stream) {
        if (i.withdrawn) return;
        byte[] sealed = crypt(true, i.key, n, audio);
        voices.put(i.voice, n, sealed, world.now());
        world.send(spoken(i.voice, n, sealed), stream, n, current());
        if (n == 2 || n == 8) for (Note e : mail.all()) if (e.item == i.id) send(e); // without the key nobody hears it live, so it goes again
    }

    synchronized void over(Item i, int n, byte[] stream) {
        if (i.withdrawn) return;
        voices.end(i.voice, n);
        i.length = n;
        i.whole = true;
        byte[] seal = voices.print(i.voice, n);
        if (seal != null) voices.seal(i.voice, seal);
        story.touch(i);
        Packet p = packet(Packet.OVER);
        p.voice = i.voice;
        p.n = n;
        world.send(p, stream, n, current());
        for (int id : i.sent) if (tribe.get(id) != null) tellSeal(tribe.get(id).device, i);
        keep();
        world.changed();
    }

    private Packet spoken(byte[] voice, int n, byte[] sealed) {
        Packet p = packet(Packet.TALK);
        p.voice = voice;
        p.n = n;
        p.audio = Arrays.copyOf(sealed, Packet.CHUNK);
        p.tag = Arrays.copyOfRange(sealed, Packet.CHUNK, sealed.length);
        return p;
    }

    /** Each recording has its own key, so the number of the piece is a nonce that never repeats. */
    private static byte[] crypt(boolean seal, byte[] key, int n, byte[] data) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(seal ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"),
                    new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(8, n).array()));
            return c.doFinal(data);
        } catch (GeneralSecurityException e) {
            return null;
        }
    }

    /** The sound of a recording, piece by piece; null where one is missing. */
    byte[] sound(Item i, int n) {
        byte[] sealed;
        synchronized (this) {
            sealed = voices.get(i.voice, n);
        }
        return sealed == null ? null : crypt(false, i.key, n, sealed);
    }

    /** Seals our message for everybody on its list whose keys we have. The others get theirs when we meet, or when there is room. */
    private void deliver(Item i) {
        for (int id : i.list) {
            Tribe.Person p = tribe.get(id);
            if (id == me || i.sent.contains(id) || p == null || p.gone || !i.family && unproven.contains(p.device) || !peers.ready(p.device) || mail.pending(p.device) >= Mail.EACH) continue;
            post(p.device, i.pack(), i.id, false);
            tellSeal(p.device, i);
            if (i.kind == Item.OUTING) for (int n = 0; n < route(i).pages(); n++) tellRoute(p.device, i, n);
            if (i.kind == Item.OUTING && route(i).plan != null) for (byte[] s : route(i).sheets) post(p.device, inside(PLAN, ByteBuffer.allocate(8 + Plan.SIZE).putLong(i.id).put(s).array()), 0, false);
            i.sent.add(id);
            story.touch(i);
        }
    }

    private static byte[] inside(int kind, byte[] data) {
        return ByteBuffer.allocate(Note.INSIDE).put((byte) kind).put(data).array();
    }

    private Note seal(long device, byte[] inside, boolean door) {
        Note n = new Note();
        n.salt = Keys.RANDOM.nextLong();
        n.door = door;
        n.from = peers.me;
        n.to = device;
        n.time = world.now();
        n.sealed = peers.crypt(true, device, n.about(), inside);
        if (n.sealed == null) return null;
        n.lock = Note.lock(peers.proof(device, n.about()));
        return n.named();
    }

    /** An envelope that other phones carry until it arrives. */
    /**
     * The author tells each listener which are all the pieces of a recording, photo or video. Whoever has the key could make
     * others, but not say this in the author's name: it goes in an envelope between the two of us.
     */
    private void tellSeal(long device, Item i) {
        byte[] seal = sealOf(i);
        if (seal != null) post(device, seal, 0, false);
    }

    private byte[] sealOf(Item i) {
        byte[] seal = i.author != me || !i.whole || i.kind == Item.DELETED || i.voice == null ? null : store(i).clip(i.voice).seal;
        return seal == null ? null : inside(SEAL, ByteBuffer.allocate(16 + Voices.SEAL).put(i.voice).put(seal).array());
    }

    private Voices store(Item i) {
        return i.media() ? media : voices;
    }

    /** False if we do not know the message yet: this envelope waits for it. */
    private boolean sealed(Tribe.Person from, ByteBuffer b) {
        byte[] voice = read(b, new byte[16]), seal = read(b, new byte[Voices.SEAL]);
        Item i = story.byVoice(voice);
        if (i == null) return false;
        int count = ByteBuffer.wrap(seal).getInt();
        if (i.author != from.id || i.kind == Item.DELETED || count < 1 || count > (i.media() ? i.pieces() : Ear.MAX) || i.media() && count != i.pieces()
                || store(i).clip(voice).seal != null) return true;
        store(i).seal(voice, seal);
        if (store(i).spoilt(voice)) again(i);
        else if (!i.media()) finished(voice);
        if (i.media()) pull();
        else fetch();
        return true;
    }

    /** Somebody slipped in pieces that are not the author's. */
    private void again(Item i) {
        store(i).again(i.voice);
        i.whole = false;
        story.touch(i);
        keep();
        world.changed();
    }

    private Note post(long device, byte[] inside, long item, boolean door) {
        Note n = seal(device, inside, door);
        if (n == null) return null;
        n.item = item;
        mail.add(n, world.now(), false);
        dirtyMail = true;
        send(n);
        keep();
        world.later(() -> again(n, 15_000), 5000);
        return n;
    }

    /** No receipt yet from somebody who should be there: the line may have broken just then. After two tries we wait for a greeting. */
    private synchronized void again(Note n, long next) {
        Tribe.Person p = tribe.byDevice(n.to);
        if (closed || p == null || !p.awake(world.now()) || !mail.all().contains(n)) return;
        if (world.now() - n.heard > 4000) {
            n.heard = world.now();
            send(n);
        }
        if (next > 0) world.later(() -> again(n, 0), next);
    }

    /** An envelope for a phone that is right here. Nobody keeps it. */
    private void hand(long device, byte[] inside) {
        Note n = seal(device, inside, false);
        if (n != null) send(Packet.DIRECT, n.pack(), road(device));
    }

    private Packet packet(int type) {
        Packet p = new Packet();
        p.type = type;
        p.time = world.now();
        p.member = peers.me;
        p.animal = animal;
        p.name = me == 0 ? "" : name; // a phone with no person yet has no name either
        p.offline = !online;
        return p;
    }

    private Keys road(long device) {
        Keys k = road.get(device);
        if (k != null) for (Keys r : ring) if (r.same(k)) return r;
        return current();
    }

    private void send(int type, byte[] body, Keys key) {
        Packet p = packet(type);
        if (!key.same(current())) p.name = "";
        if (body != null) p.audio = body;
        world.send(p, Keys.random(16), 0, key);
    }

    /** An envelope goes under the present key. Only those that bring a new one also knock at the older doors. */
    private void send(Note n) {
        for (Keys k : n.door ? new ArrayList<>(ring) : Collections.singletonList(current())) send(Packet.NOTE, n.pack(), k);
    }

    synchronized void hello() {
        if (closed) return;
        ring();
        hello(current());
        if (!admin()) return;
        boolean behind = false; // two admins may have changed the key at the same time, and then only an older one unites them
        for (Tribe.Person o : others()) behind |= !caught.contains(o.device);
        if (behind) for (Keys k : new ArrayList<>(ring.subList(1, ring.size()))) if (k.epoch != 0) hello(k);
    }

    private void hello(Keys key) {
        if (closed) return;
        Packet p = packet(Packet.HELLO);
        p.audio = mail.describe();
        p.n = tribe.fingerprint();
        if (!key.same(current())) p.name = "";
        else { // only the family is told
            if (ears) p.voice[0] = 1;
            if (server.arrived) p.voice[1] = (byte) server.number;
        }
        world.send(p, Keys.random(16), 0, key);
        send(Packet.HERE, null, key);
    }

    /** For whoever is next to us. */
    synchronized void here() {
        if (!closed) send(Packet.HERE, null, current());
    }

    synchronized void bye() {
        send(Packet.BYE, null, current());
        save();
    }

    // ---------------------------------------------------------------- hearing something

    synchronized void hear(Packet p, Keys key) {
        long now = world.now();
        if (p.member == peers.me || p.type == Packet.HERE) return;
        Tribe.Person who = tribe.byDevice(p.member);
        boolean late = !key.same(current()); // under an older key, or at a door: only what helps somebody to come in
        if (late && ring.stream().noneMatch(key::same)) return;
        if (late && p.type != Packet.HELLO && p.type != Packet.KEY && p.type != Packet.NOTE && p.type != Packet.DIRECT && p.type != Packet.GOT) return;
        // Strangers are ignored, except the admin who invited us, or somebody new at the door we have opened.
        if (who == null && !(me == 0 && p.member == inviter) && !(late && key.epoch == 0 && (inviting() || knocking.containsKey(p.member)))) {
            if (p.type == Packet.NOTE) keepMail(Note.unpack(p.audio), now, late);
            if (p.type == Packet.GOT) arrived(p.audio);
            if (p.type == Packet.HELLO) for (Note n : mail.all()) // a phone that was replaced still has to hear that it is over
                if (n.to == p.member && n.door && !Mail.has(p.audio, n.id)) send(Packet.NOTE, n.pack(), key);
            return;
        }
        if (road.size() > 200) road.clear();
        road.put(p.member, key);
        boolean away = late || who == null ? now - knocked.getOrDefault(p.member, 0L) > 30_000 : now - who.seen > 30_000;
        if (away && (late || who == null)) {
            if (knocked.size() > 200) knocked.clear();
            knocked.put(p.member, now);
        }
        if (who != null && !late) {
            if (!p.name.isEmpty()) caught.add(p.member);
            else if (p.type == Packet.HELLO) {
                caught.remove(p.member); // it only knocks here, and lives under a key that we do not have
                tellKey(p.member);
            }
            boolean news = !who.awake(now) || !p.name.isEmpty() && (who.animal != p.animal || !who.name.equals(p.name));
            who.seen = p.type == Packet.BYE ? 0 : now;
            if ((p.type == Packet.BYE || p.type == Packet.HELLO && !p.name.isEmpty()) && p.time >= who.told) { // greetings may overtake each other
                who.told = p.time;
                boolean ears = p.type == Packet.HELLO && p.voice[0] == 1;
                news |= ears != who.ears;
                who.ears = ears;
                if (p.type == Packet.HELLO) {
                    who.server = p.voice[1] & 255;
                    if (who.server != (server.number & 255)) tellServer(p.member); // an older version does not listen, but may be newer tomorrow
                    else settled();
                }
            }
            if (now - who.heard > 10 * 60_000) dirtyTribe = true; // written down now and then, not at every word
            who.heard = now;
            if (!p.name.isEmpty() && !closed) {
                who.name = p.name;
                who.animal = p.animal;
            }
            if (news || p.type == Packet.BYE) {
                dirtyTribe = true;
                keep();
                world.changed();
            }
        }
        if ((p.type == Packet.TALK || p.type == Packet.OVER || p.type == Packet.WANT || p.type == Packet.PIECE)
                && retired(p.voice)) return;
        switch (p.type) {
            case Packet.HELLO:
                if (away) hello(key);
                if (who != null && late) tellKey(p.member);
                greet(p.member, peers.ask(p.member));
                compare(p, now, late || who != null && !caught.contains(p.member) ? key : null);
                settle(p.member);
                if (late) break;
                fetch();
                pull();
                break;
            case Packet.KEY:
                greet(p.member, peers.hear(p.audio, now));
                if (who != null) tellKey(p.member);
                settle(p.member);
                break;
            case Packet.NOTE:
                keepMail(Note.unpack(p.audio), now, late);
                break;
            case Packet.DIRECT:
                Note d = Note.unpack(p.audio);
                if (d.to == peers.me) open(d);
                break;
            case Packet.TALK:
                listen(p, now);
                break;
            case Packet.OVER:
                voices.end(p.voice, p.n);
                finished(p.voice);
                break;
            case Packet.GOT:
                arrived(p.audio);
                break;
            case Packet.WANT:
                if (p.tag[8] == 1) lend(p, who);
                else serve(p, now);
                break;
            case Packet.PIECE:
                receive(p, now);
                break;
            default:
        }
    }

    /** Swaps keys with another phone. Asks again for a while, since pieces can get lost. */
    private void greet(long device, List<byte[]> pieces) {
        for (byte[] x : pieces) send(Packet.KEY, x, road(device));
        if (!peers.ask(device).isEmpty() && greeting.add(device)) world.later(() -> greetAgain(device, 8), 2500);
        keep();
    }

    private synchronized void greetAgain(long device, int left) {
        List<byte[]> ask = peers.ask(device);
        if (ask.isEmpty() || left == 0) {
            greeting.remove(device);
            return;
        }
        send(Packet.KEY, ask.get(0), road(device));
        world.later(() -> greetAgain(device, left - 1), 2500);
    }

    /** Whatever was waiting for the keys of this phone. */
    private void settle(long device) {
        if (!peers.ready(device)) return;
        for (Note n : mail.all()) if (n.to == peers.me && n.from == device && !n.opened) unseal(n);
        if (me == 0) {
            if (device == inviter && world.now() - asked > 4000) { // knock on the door
                asked = world.now();
                hand(device, inside(CLAIM, ByteBuffer.allocate(6 + 1 + Packet.NAME).put(first.ticket).put((byte) animal)
                        .put(Arrays.copyOf(name.getBytes(UTF_8), Packet.NAME)).array()));
                world.later(() -> {
                    synchronized (this) {
                        if (me == 0) settle(device);
                    }
                }, 4500);
            }
            return;
        }
        Tribe.Person p = tribe.byDevice(device);
        if (p == null || closed) return;
        tellApproval(device);
        tellVersion(p);
        // A withdrawal can outlive both the original and the envelope carrying it.
        if (!story.markers.isEmpty()) {
            Set<Long> pending = new HashSet<>();
            for (Note n : mail.all()) if (n.from == peers.me && n.to == device) {
                if (n.time >= world.now() - Mail.KEEP) pending.add(n.item);
                else {
                    mail.done(n, n.proof);
                    dirtyMail = true;
                    keep();
                }
            }
            for (Item i : story.markers) if (i.author == me && i.isFor(p.id) && !i.reached.contains(p.id) && !pending.contains(i.id)) {
                i.sent.remove(p.id);
                deliver(i);
            }
        }
        for (Item i : story.since(world.now() - Mail.KEEP)) if (i.author == me && i.isFor(p.id)) deliver(i);
        if (sources.containsKey(device)) askHistory(device, 6);
    }

    /** Compares what the other phone has with what we have, and hands over the rest. */
    private void compare(Packet p, long now, Keys late) {
        if (closed || me == 0) return;
        Long told = toldTribe.get(p.member);
        if (p.n != tribe.fingerprint() && (told == null || now - told > (caught.contains(p.member) ? 5 : 60) * 60_000)) {
            if (admin() && tribe.byDevice(p.member) != null) tell(p.member);
        }
        List<Note> first = new ArrayList<>(), then = new ArrayList<>();
        for (Note n : mail.all()) {
            boolean has = Mail.has(p.audio, n.id);
            if (late != null && !n.door) continue;
            if (n.to == p.member) { // it seems to have it, but we have no proof: ask now and then, by sending it again
                if (!has || n.from == peers.me && ++n.claims > 1 && (n.claims < 6 || n.claims % 8 == 0)) first.add(n);
            } else if (late == null && !has && n.from != p.member && n.to != peers.me && n.time < now - 60_000 && tribe.byDevice(n.to) != null) then.add(n); // it is taking long: more hands
        }
        first.addAll(then);
        if (first.isEmpty()) return;
        world.later(() -> {
            synchronized (this) {
                int sent = 0;
                Set<Note> pending = new HashSet<>(mail.all());
                for (Note n : first) if (n.heard < now && pending.contains(n) && sent++ < 40) { // unless another phone was quicker
                    n.heard = world.now();
                    send(Packet.NOTE, n.pack(), late == null ? current() : late);
                }
            }
        }, 200 + Keys.RANDOM.nextInt(1200));
    }

    private void keepMail(Note n, long now, boolean late) {
        if (late && !n.door || n.from == peers.me) return;
        boolean stranger = tribe.byDevice(n.from) == null;
        if (n.to != peers.me && (stranger || late)) return;
        if (n.to == peers.me && peers.ready(n.from) && !genuine(n)) return;
        if (mail.add(n, now, stranger)) {
            dirtyMail = true;
            keep();
            if (n.to == peers.me) unseal(n);
        }
        confirm(n); // say so even if we knew: whoever sent it did not
    }

    /** Can we open it, and does its lock fit what we would show? Then nobody has touched it on the way. */
    private boolean genuine(Note n) {
        byte[] proof = peers.proof(n.from, n.about());
        if (proof == null || !n.fits(proof) || peers.crypt(false, n.from, n.about(), n.sealed) == null) return false;
        n.proof = proof;
        return true;
    }

    /** Tells the others that an envelope has arrived, with the proof that only its reader could have. */
    private void confirm(Note n) {
        byte[] proof = mail.proof(n.id);
        if (proof == null) return;
        got.put(n.id, proof);
        gotDoor |= n.door;
        if (answering) return;
        answering = true;
        world.later(() -> {
            synchronized (this) {
                answering = false;
                List<byte[]> full = new ArrayList<>();
                ByteBuffer b = ByteBuffer.allocate(Packet.CHUNK);
                for (Map.Entry<Long, byte[]> e : got.entrySet()) {
                    if (b.remaining() < 24) {
                        full.add(b.array());
                        b = ByteBuffer.allocate(Packet.CHUNK);
                    }
                    b.putLong(e.getKey()).put(e.getValue());
                }
                full.add(b.array());
                for (Keys k : gotDoor ? new ArrayList<>(ring) : Collections.singletonList(current())) for (byte[] x : full) send(Packet.GOT, x, k);
                got.clear();
                gotDoor = false;
            }
        }, 300 + Keys.RANDOM.nextInt(900));
    }

    /** Receipts. Whoever brings them, each one proves itself: only the reader of the envelope could make it. */
    private void arrived(byte[] receipts) {
        Map<Long, byte[]> shown = new HashMap<>();
        for (ByteBuffer b = ByteBuffer.wrap(receipts); b.remaining() >= 24; ) shown.put(b.getLong(), read(b, new byte[16]));
        for (Note n : mail.all()) {
            byte[] proof = shown.get(n.id);
            if (proof == null || n.to == peers.me || !n.fits(proof)) continue;
            delivered(n, proof);
            if (n.from == peers.me) push(n.to);
        }
    }

    /** That phone is here and reading: it gets the next envelopes at once. */
    private void push(long device) {
        if (!pushing.add(device)) return;
        world.later(() -> {
            synchronized (this) {
                pushing.remove(device);
                settle(device);
                int sent = 0;
                for (Note n : mail.all()) if (n.to == device && n.from == peers.me && world.now() - n.heard > 15_000 && sent++ < 20) {
                    n.heard = world.now();
                    send(n);
                }
            }
        }, 400);
    }

    /** An envelope is where it had to go: nobody needs to carry it any more. */
    private void delivered(Note n, byte[] proof) {
        mail.done(n, proof);
        dirtyMail = true;
        keep();
        Item i = story.get(n.item);
        Tribe.Person who = tribe.byDevice(n.to);
        if (i == null || who == null || !i.reached.add(who.id)) return;
        story.touch(i);
        world.changed();
    }

    private void unseal(Note n) {
        n.opened = true; // before reading it: what it says may send us back here
        n.opened = genuine(n) && open(n);
        if (!n.opened) {
            if (peers.ready(n.from) && !genuine(n)) mail.done(n, new byte[16]); // the keys are here, and they do not open it: a forgery
            return;
        }
        dirtyMail = true;
        keep();
        confirm(n);
    }

    /** Reads what is inside. False if the keys are still on their way. */
    private boolean open(Note n) {
        byte[] raw = peers.crypt(false, n.from, n.about(), n.sealed);
        if (raw == null) return peers.ready(n.from); // with the keys in hand, it is a forgery
        Tribe.Person from = tribe.byDevice(n.from);
        boolean boss = from != null && from.admin || me == 0 && n.from == inviter;
        ByteBuffer b = ByteBuffer.wrap(raw);
        int kind = b.get();
        if (kind == CLAIM) letIn(n.from, b);
        else if (kind == FAR) {
            if (me != 0 || n.from != inviter) return true;
            farAt = world.now();
            world.changed();
            world.later(world::changed, 15_500); // perhaps nobody asks any more
        }
        else if (kind == TRIBE && boss) {
            byte[] list = new byte[b.remaining()];
            b.get(list);
            for (Tribe.Person p : Tribe.read(list)) absorb(p, false);
            if (offered != null && !closed) consider((Keys) offered[0], (Long) offered[1]);
            settle(n.from);
            hello();
        } else if (closed) return true;
        else if (kind == FAMILY && boss) {
            Keys k = first.unparcel(b, world.now());
            if (k != null) consider(k, n.time);
        }
        else if (from == null || me == 0) return false; // not until an admin says who that is
        else if (kind == Item.TEXT || kind == Item.VOICE || kind == Item.PHOTO || kind == Item.VIDEO || kind == Item.OUTING || kind == Item.DELETED) {
            Item entry = Item.unpack(raw);
            if (entry != null) {
                n.item = entry.id;
                take(entry, from);
                Item kept = story.get(entry.id);
                if (kept != null && kept.kind == Item.DELETED && kept.author == entry.author)
                    mail.done(n, n.proof);
            }
        }
        else if (kind == OFFER && !sources.containsKey(n.from)) {
            if (!first.returning()) return true; // we have lost nothing: nobody has a past to give us
            if (!world.near(n.from)) return false; // it comes back when we meet
            sources.put(n.from, Story.place(0, 0));
            dirtyTribe = true;
            askHistory(n.from, 6);
        } else if (kind == ASK) giveHistory(from, b);
        else if (kind == END) nextHistory(n.from, b);
        else if (kind == SERVER && boss) {
            Server s = Server.unpack(b, world.now());
            if (s != null && s.beats(server)) go(s.now.equals(server.now) ? s : new Server(s.number, s.now, server.now, world.now()));
        }
        else if (kind == SEAL) return sealed(from, b);
        else if (kind == TRACK || kind == PLAN) return walks(from, b, kind == PLAN);
        else if (kind == GUARD && from != null) {
            Item i = story.get(b.getLong());
            if (i == null || i.kind != Item.OUTING || i.author != me || !i.isFor(from.id)) return true;
            route(i).guards.put(from.id, b.get() == 1);
            walked.add(i);
            keep();
            world.changed();
        }
        else if (kind == RUNS && from != null) {
            versions.put(from.id, Math.max(0, b.getInt()));
            ByteBuffer all = ByteBuffer.allocate(8 * versions.size());
            for (Map.Entry<Integer, Integer> e : versions.entrySet()) all.putInt(e.getKey()).putInt(e.getValue());
            disk.save("versions", all.array());
            world.changed();
        }
        else if (kind == UPDATE && from != null && from.admin) {
            byte[] hash = new byte[32];
            Approval a = new Approval(b.getInt(), hex(read(b, hash)));
            a.by = from.id;
            a.at = n.time;
            Approval before = approved(), theirs = approvals.get(from.id);
            if (theirs == null || a.at > theirs.at) { // an admin may change their mind, also to an older version
                approvals.put(from.id, a);
                dirtyTribe = true;
                Approval after = approved();
                if (after != null && !after.same(before)) world.news(APPROVED, from);
            }
        }
        return true;
    }

    /**
     * The latest key counts, and of two made in the same second, that of the higher number. But if whoever made ours
     * is no longer an admin, the word of one who is counts more.
     */
    private void consider(Keys k, long when) {
        Keys now = current();
        Tribe.Person maker = tribe.byDevice(now.inviter);
        boolean newer = k.epoch > now.epoch || k.epoch == now.epoch && k.inviter > now.inviter;
        boolean better = now.epoch != 0 && k.epoch != now.epoch && (maker == null || !maker.admin) && when / 1000 > now.epoch;
        if (!newer && !better) {
            if (k.epoch != now.epoch) offered = new Object[]{k, when};
            return;
        }
        offered = null;
        adopt(k);
        hello();
    }

    private static byte[] read(ByteBuffer b, byte[] into) {
        b.get(into);
        return into;
    }

    /** Somebody with one of our tickets is at the door. */
    private void letIn(long device, ByteBuffer b) {
        byte[] t = read(b, new byte[6]);
        int kind = b.get() & 255;
        String called = Packet.fit(Note.clean(read(b, new byte[Packet.NAME])).replace("\n", " "));
        if (tribe.byDevice(device) != null) { // already in, and the news got lost
            tell(device);
            return;
        }
        if (knocking.containsKey(device)) {
            if (!sure(device)) hand(device, inside(FAR, new byte[6]));
            return;
        }
        if (!inviting()) return;
        for (Keys k : ring) if (Arrays.equals(k.ticket, t) && k.epoch == 0) k.until = world.now() + Keys.DAY; // time to come in
        long[] good = tickets.remove(hex(t)); // it works once
        if (good == null) return;
        int id = good[0] == 0 ? Tribe.number(device) : (int) good[0];
        if (good[0] == 0 && (tribe.get(id) != null && !tribe.get(id).gone || tribe.people().size() >= Item.PEOPLE)) return;
        Tribe.Person p = new Tribe.Person();
        p.id = id;
        p.device = device;
        Tribe.Person was = tribe.get(id);
        p.name = good[0] == 0 || was == null ? called : was.name;
        p.animal = good[0] == 0 || was == null ? kind : was.animal;
        p.seen = world.now();
        if (good[0] == 0) newcomers.add(device);
        saveRing();
        // Whoever has the QR, or a photo of it, could be anybody: the admin says whether it is the person in front of them.
        knocking.put(device, p);
        saveKnocking();
        world.news(KNOCK, p);
        world.changed();
    }

    /** Phones that have scanned one of our QRs, and wait for us to say who they are. */
    synchronized List<Tribe.Person> knocking() {
        if (knocking.values().removeIf(p -> world.now() - p.seen > Keys.DAY || !admin())) saveKnocking();
        newcomers.retainAll(knocking.keySet());
        return new ArrayList<>(knocking.values());
    }

    // ---------------------------------------------------------------- is it really them?

    /** A voice, a face or a photo of a QR can be forged from far away. So whoever wants to come in has to be next to us. */
    synchronized boolean sure(long device) {
        return world.near(device);
    }

    private Tribe.Person forgetKnock(long device) {
        newcomers.remove(device);
        return knocking.remove(device);
    }

    /** At the door, and too far from whoever invited us. */
    synchronized boolean far() {
        return me == 0 && farAt != 0 && world.now() - farAt <= 15_000;
    }

    /** We came back on another phone, and have nothing that is only between this person and us. */
    synchronized boolean misses(int person) {
        if (me == 0 || !first.returning()) return false;
        for (Item i : story.since(0)) if (!i.family && i.isFor(person)) return false;
        return true;
    }

    /** The question must survive a restart: the QR worked once, and does not work again. */
    private void saveKnocking() {
        ByteBuffer b = ByteBuffer.allocate(knocking.size() * (8 + 4 + 8 + 1 + 1 + Packet.NAME));
        for (Tribe.Person p : knocking.values()) b.putLong(p.device).putInt(p.id).putLong(p.seen).put((byte) p.animal)
                .put((byte) (newcomers.contains(p.device) ? 1 : 0)).put(Arrays.copyOf(p.name.getBytes(UTF_8), Packet.NAME));
        disk.save("knocking", b.array());
    }

    private void waiting(byte[] saved) {
        for (ByteBuffer b = ByteBuffer.wrap(saved == null ? new byte[0] : saved); b.hasRemaining(); ) {
            Tribe.Person p = new Tribe.Person();
            p.device = b.getLong();
            p.id = b.getInt();
            p.seen = b.getLong();
            p.animal = b.get() & 255;
            if (b.get() == 1) newcomers.add(p.device);
            p.name = Note.clean(read(b, new byte[Packet.NAME]));
            knocking.put(p.device, p);
        }
    }

    /** "Yes, it is them": in they come, with their name, or their place back. Until then they have nothing. */
    synchronized void letIn(long device, boolean yes) {
        if (yes && !sure(device)) return; // not even in a hurry
        boolean newcomer = newcomers.contains(device);
        Tribe.Person k = forgetKnock(device);
        saveKnocking();
        world.changed();
        if (!yes || k == null || !admin() || world.now() - k.seen > Keys.DAY) return;
        Tribe.Person was = tribe.get(k.id);
        if (newcomer && (was != null && !was.gone || tribe.people().size() >= Item.PEOPLE)) return;
        if (!newcomer && was == null) return;
        Tribe.Person p = tribe.draft(k.id, world.now());
        p.device = device;
        p.gone = false;
        if (newcomer) {
            p.name = k.name;
            p.animal = k.animal;
        }
        p.seen = world.now();
        decide(p);
    }

    /** A message for us. */
    private void take(Item i, Tribe.Person from) {
        if (i == null || !i.isFor(me)) return;
        boolean history = i.author != from.id; // only someone who is giving us our past may hand us the words of others
        if (history && !sources.containsKey(from.device)) return;
        if (history && (!i.isFor(from.id) || i.time > welcomed + Keys.SKEW)) return; // a history holds what its giver was told, before we came back
        if (i.time > world.now() + Keys.SKEW) return;
        if (sources.containsKey(from.device)) batch.computeIfAbsent(from.device, k -> new TreeSet<>()).add(Story.place(i.time, i.id));
        Item previous = story.get(i.id);
        if (i.kind == Item.DELETED) {
            // History sources may supply old words, never revoke another person's words.
            if (from.id != i.author || i.author == me) return;
            if (previous != null && (previous.author != from.id || previous.kind == Item.DELETED
                    || previous.time != i.time || previous.family != i.family || !Arrays.equals(previous.list, i.list))) return;
            if (previous == null && i.voice != null && story.byVoice(i.voice) != null) return;
            erase(previous, previous == null ? i : previous.marker());
            return;
        }
        if (previous != null && previous.unsure && !history && previous.author == i.author) { // the author's own word at last
            if (Arrays.equals(previous.pack(), i.pack())) {
                previous.unsure = false;
                story.touch(previous);
                keep();
                world.changed();
                return;
            }
            story.delete(previous); // somebody had changed it
        }
        i.unsure = history && i.author != me;
        i.guest = !history && unproven.contains(from.device);
        if (previous != null && previous.kind == Item.DELETED && previous.author != i.author && from.id == i.author)
            story.delete(previous);
        Item owner = i.voice == null ? null : story.byVoice(i.voice);
        // A recording belongs to the message that named it, not to whoever names it next. A deletion plays nothing: it stays, but keeps nothing.
        if (owner != null && owner.kind != Item.DELETED && (owner.id != i.id || owner.author != i.author)) return;
        history |= i.time < world.now() - Mail.KEEP || sources.containsKey(from.device);
        if (history) for (int p : i.list) { // long since delivered
            i.sent.add(p);
            i.reached.add(p);
        }
        i.fresh = !history;
        if (i.kind == Item.VOICE) i.length = Math.max(0, voices.clip(i.voice).end);
        if (!story.add(i)) return;
        keep();
        world.arrived(i);
        if (i.kind == Item.VOICE) { // pieces that came before the key
            Voices.Clip c = voices.clip(i.voice);
            for (int n = c.have.nextSetBit(0); n >= 0; n = c.have.nextSetBit(n + 1)) {
                if (sound(i, n) == null) voices.drop(i.voice, n); // not the author's: the real one can still come
                else say(i, n);
            }
            finished(i.voice);
        }
        if (i.media()) pull();
        world.changed();
    }

    // ---------------------------------------------------------------- recordings

    private void listen(Packet p, long now) {
        byte[] sealed = Arrays.copyOf(p.audio, Packet.CHUNK + Packet.TAG);
        System.arraycopy(p.tag, 0, sealed, Packet.CHUNK, Packet.TAG);
        Item i = story.byVoice(p.voice);
        if (i != null && crypt(false, i.key, p.n, sealed) == null) return; // not genuine
        if (!voices.put(p.voice, p.n, sealed, now)) return;
        if (i == null) keepStrange(Voices.name(p.voice));
        else strange.remove(Voices.name(p.voice));
        if (i != null) say(i, p.n);
        else if (!Arrays.equals(p.voice, puzzle)) { // perhaps the envelope with the key got lost: a hello brings it
            puzzle = p.voice;
            for (long wait : new long[]{400, 1800}) world.later(() -> {
                synchronized (this) {
                    if (story.byVoice(p.voice) == null) hello();
                }
            }, wait);
        }
    }

    /** Recordings whose message we do not have may be for others, but there cannot be any number of them. */
    private void keepStrange(String voice) {
        if (!strange.add(voice) || strange.size() <= STRANGE) return;
        strange.removeIf(story::knows);
        while (strange.size() > STRANGE) {
            String oldest = strange.iterator().next();
            strange.remove(oldest);
            voices.delete(oldest);
        }
    }

    private void say(Item i, int n) {
        byte[] audio = sound(i, n);
        if (audio != null) world.piece(i, n, audio);
    }

    private void finished(byte[] voice) {
        Item i = story.byVoice(voice);
        Voices.Clip c = voices.clip(voice);
        if (i == null || c.end < 0) return;
        if (!i.whole && voices.spoilt(voice)) {
            again(i);
            failed(i.id);
            return;
        }
        if (i.length != c.end || i.whole != c.whole()) {
            i.length = c.end;
            i.whole = c.whole();
            story.touch(i);
            keep();
        }
        world.over(i);
        world.changed();
    }

    // ---------------------------------------------------------------- asking for what is missing, without wearing out the battery

    private boolean due(Object what) {
        long[] t = tries.get(what);
        return t == null || world.now() >= t[1];
    }

    private void failed(Object what) {
        long[] t = tries.computeIfAbsent(what, k -> new long[2]);
        t[1] = world.now() + PAUSE[(int) Math.min(t[0]++, PAUSE.length - 1)];
        world.changed();
    }

    /** Asks for the recordings we should have but do not, one at a time. Called only when another phone has just greeted us. */
    private void fetch() {
        long now = world.now();
        if (fetching != null || closed) return;
        for (Item i : story.since(now - Voices.KEEP)) if (i.kind == Item.VOICE && !i.whole && due(i.id)) {
            Voices.Clip c = voices.clip(i.voice);
            if (c.whole()) finished(i.voice);
            if (c.whole() || now - c.heard < 4000 || now - i.time < 4000) continue;
            fetching = i.voice;
            fetchMore(i, 3);
            return;
        }
    }

    private void fetchMore(Item i, int left) {
        if (i.withdrawn) return;
        Voices.Clip c = voices.clip(i.voice);
        int has = c.have.cardinality();
        if (c.whole()) {
            fetching = null;
            tries.remove(i.id);
            finished(i.voice); // or it was not the author's, and we try later
            fetch();
            return;
        }
        if (left == 0) {
            fetching = null;
            failed(i.id);
            return;
        }
        Packet p = packet(Packet.WANT);
        p.voice = i.voice;
        p.n = c.end;
        byte[] map = c.have.toByteArray();
        System.arraycopy(map, 0, p.audio, 0, map.length);
        world.send(p, Keys.random(16), 0, current());
        world.later(() -> {
            synchronized (this) {
                fetchMore(i, voices.clip(i.voice).have.cardinality() > has ? 3 : left - 1);
            }
        }, 4000);
    }

    /** How many messages we know of and could not get. Nothing while we are still busy getting them. */
    synchronized int missing() {
        if (me == 0 || closed || fetching != null || pulling != null || !asking.isEmpty()) return 0;
        int n = 0;
        long now = world.now();
        for (Item i : story.since(now - Voices.KEEP)) if (i.kind == Item.VOICE && missing(i)) n++;
        for (Item i : story.partial()) if (missing(i)) n++;
        for (long device : sources.keySet()) if (tries.containsKey(device)) n++; // a history that stopped half way
        for (Note e : mail.all()) // sealed envelopes whose key never came
            if (e.to == peers.me && !e.opened && now - e.time > LATE && tribe.byDevice(e.from) != null) n++;
        return n;
    }

    synchronized boolean missing(Item i) {
        long age = world.now() - i.time;
        if (i.media()) return !i.whole && pulling != i && age > LATE && (i.kind == Item.PHOTO || age < Voices.KEEP && wished.contains(i.id));
        return i.kind == Item.VOICE && !i.whole && fetching == null && age > LATE && age < Voices.KEEP;
    }

    /** The person asks for one more try, now. */
    synchronized void retry() {
        tries.clear();
        hello();
        fetch();
        pull();
        for (long device : new ArrayList<>(sources.keySet())) askHistory(device, 6);
        world.changed();
    }

    // ---------------------------------------------------------------- photos and videos

    // Nobody is sent a photo without asking. The message says that it exists, and each phone fetches it from somebody
    // on the list: the author first, then the others. Photos come by themselves, videos only over a free connection or if tapped.
    private static final int LOAN = 48; // pieces per request, 55 KB

    private final Set<Long> wished = new HashSet<>();
    private Item pulling;
    private List<Long> lenders;
    private int silences, came, round;
    private long lastCame;

    /** Seals a photo or a video, keeps it, and tells the others that it is here. Null if there is no room for it. */
    Item share(int kind, java.io.InputStream in, int size, int wide, int high, Set<Integer> to) throws java.io.IOException {
        Item i;
        synchronized (this) {
            if (me == 0 || closed || size < 1 || size > Item.MOST) return null;
            i = item(kind, to);
        }
        i.voice = Keys.random(16);
        i.key = Keys.random(32);
        i.size = size;
        i.wide = wide;
        i.high = high;
        for (int n = 0; n < i.pieces(); n++) {
            byte[] piece = new byte[Packet.BIG];
            int want = Math.min(Packet.BIG, size - n * Packet.BIG);
            for (int at = 0, r; at < want; at += r) if ((r = in.read(piece, at, want - at)) < 0) throw new java.io.EOFException();
            byte[] sealed = crypt(true, i.key, n, piece);
            synchronized (this) {
                if (!media.put(i.voice, n, sealed, world.now())) {
                    media.delete(i.voice);
                    return null;
                }
            }
        }
        synchronized (this) {
            media.end(i.voice, i.pieces());
            byte[] seal = media.print(i.voice, i.pieces());
            if (seal != null) media.seal(i.voice, seal);
            i.whole = true;
            story.add(i);
            deliver(i);
            keep();
        }
        world.changed();
        return i;
    }

    /** Part of a photo or video, opened. For players, which jump about. Returns how many bytes, or -1 at the end. */
    int read(Item i, long at, byte[] into, int offset, int size) {
        int done = 0;
        while (size > 0 && at < i.size) {
            int n = (int) (at / Packet.BIG), from = (int) (at % Packet.BIG);
            byte[] sealed;
            synchronized (this) {
                sealed = media.get(i.voice, n);
            }
            byte[] piece = sealed == null ? null : crypt(false, i.key, n, sealed);
            if (piece == null) break;
            int k = Math.min(size, Math.min(Packet.BIG - from, (int) (i.size - at)));
            System.arraycopy(piece, from, into, offset, k);
            done += k;
            offset += k;
            size -= k;
            at += k;
        }
        return done == 0 && size > 0 ? -1 : done;
    }

    /** How much of it is here, in percent. */
    synchronized int progress(Item i) {
        return i.whole ? 100 : media.clip(i.voice).have.cardinality() * 100 / i.pieces();
    }

    /** "Yes, bring me that video, whatever it costs." */
    synchronized void wish(Item i) {
        wished.add(i.id);
        tries.remove(i.id);
        pull();
        world.changed();
    }

    private void pull() {
        if (pulling != null || closed || me == 0) return;
        long now = world.now();
        for (Item i : story.partial()) {
            boolean video = i.kind == Item.VIDEO;
            if (video && now - i.time > Voices.KEEP || video && !wished.contains(i.id) && !world.roomy() || !due(i.id)) continue;
            lenders = new ArrayList<>();
            for (int id : i.list) {
                Tribe.Person p = tribe.get(id);
                if (id == me || p == null || p.gone || !p.awake(now)) continue;
                lenders.add(id == i.author ? 0 : lenders.size(), p.device);
            }
            if (lenders.isEmpty()) continue;
            pulling = i;
            silences = 0;
            world.follow(i.voice, true);
            borrow();
            return;
        }
    }

    private void borrow() {
        Item i = pulling;
        Voices.Clip c = media.clip(i.voice);
        media.end(i.voice, i.pieces());
        if (media.spoilt(i.voice)) {
            again(i);
            failed(i.id);
            stop();
            return;
        }
        if (c.whole()) {
            i.whole = true;
            story.touch(i);
            tries.remove(i.id);
            wished.remove(i.id);
            stop();
            return;
        }
        if (silences >= Math.max(6, 3 * lenders.size())) { // everybody was asked three times, and a single one six
            failed(i.id);
            stop();
            return;
        }
        int base = c.have.nextClearBit(0);
        Packet p = packet(Packet.WANT);
        p.voice = i.voice;
        p.n = base;
        ByteBuffer.wrap(p.tag).putLong(lenders.get(silences % lenders.size())).put((byte) 1);
        byte[] map = c.have.get(base, base + 8 * Packet.CHUNK).toByteArray();
        System.arraycopy(map, 0, p.audio, 0, map.length);
        came = 0;
        lastCame = world.now();
        world.send(p, Keys.random(16), 0, current());
        watch(++round);
    }

    /** Asks again as soon as the pieces stop coming: soon if some came, later if nobody answered. */
    private void watch(int mine) {
        world.later(() -> {
            synchronized (this) {
                if (round != mine || pulling == null) return;
                long quiet = world.now() - lastCame;
                if (came > 0 && quiet > 600) {
                    silences = 0;
                    borrow();
                } else if (came == 0 && quiet > 3000) {
                    silences++; // somebody else, next time
                    borrow();
                } else watch(mine);
            }
        }, 400);
    }

    private void stop() {
        world.follow(pulling.voice, false);
        pulling = null;
        round++;
        keep();
        world.changed();
        world.later(() -> {
            synchronized (this) {
                pull();
            }
        }, 50);
    }

    /** Somebody asks us for pieces. Only people on the list get them. */
    private void lend(Packet p, Tribe.Person who) {
        if (who == null || closed || ByteBuffer.wrap(p.tag).getLong() != peers.me) return;
        Item i = story.byVoice(p.voice);
        if (i == null || !i.media() || !i.isFor(who.id) || !i.family && unproven.contains(who.device)) return;
        java.util.BitSet has = java.util.BitSet.valueOf(p.audio);
        Voices.Clip c = media.clip(i.voice);
        byte[] stream = Keys.random(16);
        int sent = 0;
        for (int n = c.have.nextSetBit(Math.max(0, p.n)); n >= 0 && sent < LOAN && n < p.n + 8 * Packet.CHUNK; n = c.have.nextSetBit(n + 1)) {
            if (has.get(n - p.n)) continue;
            byte[] sealed = media.get(i.voice, n);
            if (sealed == null) continue;
            Packet out = packet(Packet.PIECE);
            out.voice = i.voice;
            out.n = n;
            out.audio = Arrays.copyOf(sealed, Packet.BIG);
            out.tag = Arrays.copyOfRange(sealed, Packet.BIG, sealed.length);
            out.near = p.offline || !online;
            world.send(out, stream, sent++, current());
        }
    }

    private void receive(Packet p, long now) {
        Item i = p.big() ? story.byVoice(p.voice) : null;
        if (i == null || !i.media() || i.whole || p.n < 0 || p.n >= i.pieces()) return;
        byte[] sealed = Arrays.copyOf(p.audio, Packet.BIG + Packet.TAG);
        System.arraycopy(p.tag, 0, sealed, Packet.BIG, Packet.TAG);
        if (crypt(false, i.key, p.n, sealed) == null || !media.put(i.voice, p.n, sealed, now) || pulling != i) return;
        if (came++ == 0) tries.remove(i.id); // it moves: the next stumble is a first one again
        lastCame = now;
        silences = 0;
        int left = i.pieces() - media.clip(i.voice).have.cardinality();
        if (came >= LOAN || left == 0) borrow();
        if (left % 64 == 0) world.changed();
    }

    private void serve(Packet p, long now) {
        if (tribe.byDevice(p.member) == null || closed) return;
        Voices.Clip c = voices.clip(p.voice);
        java.util.BitSet has = java.util.BitSet.valueOf(Arrays.copyOf(p.audio, (Ear.MAX + 7) / 8));
        java.util.BitSet lacks = (java.util.BitSet) c.have.clone();
        lacks.andNot(has);
        if (lacks.isEmpty() && (c.end < 0 || p.n == c.end)) return;
        world.later(() -> {
            synchronized (this) {
                if (retired(p.voice) || c.heard > now) return; // another phone is already answering
                byte[] stream = Keys.random(16);
                int sent = 0;
                for (int n = lacks.nextSetBit(0); n >= 0 && sent < 60; n = lacks.nextSetBit(n + 1)) {
                    byte[] sealed = voices.get(p.voice, n);
                    if (sealed != null) world.send(spoken(p.voice, n, sealed), stream, sent++, current());
                }
                if (c.end < 0) return;
                Packet end = packet(Packet.OVER);
                end.voice = p.voice;
                end.n = c.end;
                world.send(end, stream, sent, current());
            }
        }, story.byVoice(p.voice) != null && story.byVoice(p.voice).author == me ? 50 : 200 + Keys.RANDOM.nextInt(1000)); // the author first: theirs are the true ones
    }

    // ---------------------------------------------------------------- an outing

    private final Map<Long, Route> routes = new HashMap<>();
    private final Set<Item> walked = new HashSet<>();             // to be written down
    private final Map<String, Note> pages = new HashMap<>();      // the last envelope with each page: a newer one takes its place

    private static String file(Item i) {
        return "route-" + Long.toHexString(i.id);
    }

    private Route route(Item i) {
        return routes.computeIfAbsent(i.id, x -> {
            Route r = new Route(i.time, i.due);
            r.unpack(disk.load(file(i)));
            return r;
        });
    }

    /** For drawing it. */
    synchronized Route walk(Item i) {
        return route(i).copy();
    }

    private List<Item> outings() {
        List<Item> out = new ArrayList<>();
        for (Item i : story.since(world.now() - Route.FAR - Route.LONG)) if (i.kind == Item.OUTING && route(i).on(world.now())) out.add(i);
        return out;
    }

    /** Somebody else's, or null. */
    synchronized Item away() {
        for (Item i : outings()) if (i.author != me) return i;
        return null;
    }

    /** Our own outing, while it lasts. */
    synchronized Item outing() {
        for (Item i : outings()) if (i.author == me) return i;
        return null;
    }

    /** The newest outing of this conversation that has a plan with heights and is still going on, or null. */
    synchronized Item climbing(long circle) {
        Item out = null;
        for (Item i : outings()) if (i.circle() == circle && route(i).plan != null && route(i).plan.steep()) out = i;
        return out;
    }

    /** Null if we are already on one. */
    synchronized Item go(String place, long due, Set<Integer> to) {
        return go(place, due, to, null, null, null);
    }

    synchronized Item go(String place, long due, Set<Integer> to, int[] goal, int[] end, Plan plan) {
        if (me == 0 || closed || outing() != null) return null;
        Item i = item(Item.OUTING, to);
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
        story.add(i);
        deliver(i);
        keep();
        world.changed();
        return i;
    }

    /** We are here. */
    synchronized void here(long time, double lat, double lon) {
        Item i = outing();
        if (i == null || !route(i).add((int) ((time - i.time) / 1000), (int) Math.round(lat * 1e6), (int) Math.round(lon * 1e6))) return;
        tellRoute(i);
    }

    /** It will take longer, or we are back. */
    synchronized void back(Item i, long due, boolean over) {
        Route r = route(i);
        if (closed || i.author != me || !r.on(world.now()) || !Route.sane(r.start, due)) return;
        r.due = due;
        r.over = over;
        r.warned = false;
        tellRoute(i);
    }

    private void tellRoute(Item i) {
        Route r = route(i);
        r.told = Math.max(r.told + 1, world.now());
        walked.add(i);
        for (int id : i.list) {
            Tribe.Person p = tribe.get(id);
            if (id != me && i.sent.contains(id) && p != null && !p.gone && (i.family || !unproven.contains(p.device)) && peers.ready(p.device)) tellRoute(p.device, i, r.pages() - 1);
        }
        keep();
        world.changed();
    }

    private void tellRoute(long device, Item i, int page) {
        String name = device + "/" + i.id + "/" + page;
        Note old = pages.get(name);
        if (old != null && mail.all().contains(old)) mail.done(old, new byte[16]); // it had not arrived, and this one says more
        pages.put(name, post(device, inside(TRACK, ByteBuffer.allocate(8 + Route.SIZE).putLong(i.id).put(route(i).page(page)).array()), 0, false));
    }

    /** False if we do not know the message yet: this envelope waits for it. */
    private boolean walks(Tribe.Person from, ByteBuffer b, boolean plan) {
        Item i = story.get(b.getLong());
        if (i == null) return false;
        // Only their own phone says where they are, and not one that came later and nobody here knows.
        if (i.kind != Item.OUTING || i.author != from.id || unproven.contains(from.device) && !i.guest) return true;
        Route r = route(i);
        boolean before = r.over;
        if (plan ? !r.sheet(read(b, new byte[Plan.SIZE])) : !r.hear(b, world.now())) return true;
        walked.add(i);
        keep();
        if (r.on(world.now())) guard(i);
        if (r.over && !before) world.back(i);
        world.changed();
        return true;
    }

    private final Map<Long, Boolean> guarding = new HashMap<>(); // what we have told each walker

    /** Whoever goes out wants to know that somebody would really be warned. */
    private void guard(Item i) {
        Tribe.Person p = tribe.get(i.author);
        boolean can = world.canWarn();
        if (i.author == me || p == null || p.gone || !peers.ready(p.device) || Boolean.valueOf(can).equals(guarding.get(i.id))) return;
        guarding.put(i.id, can);
        post(p.device, inside(GUARD, ByteBuffer.allocate(9).putLong(i.id).put((byte) (can ? 1 : 0)).array()), 0, false);
    }

    /** Who should be back by now. Each is said once: to ourselves when the time comes, about the others half an hour later. */
    synchronized List<Item> late(boolean shown) {
        List<Item> out = new ArrayList<>();
        for (Item i : outings()) {
            Route r = route(i);
            guard(i);
            if (!shown) continue; // it counts as said only when somebody can see it
            if (r.warned || !r.late(world.now(), i.author == me ? 0 : Route.GRACE)) continue;
            r.warned = true;
            walked.add(i);
            out.add(i);
        }
        if (!out.isEmpty()) keep();
        return out;
    }

    // ---------------------------------------------------------------- giving a history back

    private void askHistory(long device, int left) {
        String at = sources.get(device);
        if (at == null || !peers.ready(device) || !due(device) || left == 6 && !asking.add(device)) return;
        if (left == 0) {
            asking.remove(device);
            failed(device);
            return;
        }
        hand(device, inside(ASK, at.getBytes(UTF_8)));
        world.later(() -> {
            synchronized (this) {
                if (at.equals(sources.get(device))) askHistory(device, left - 1);
            }
        }, 5000);
    }

    private void giveHistory(Tribe.Person p, ByteBuffer b) {
        if (!trusted.contains(p.device)) return;
        String at = place(b);
        if (at == null) return;
        List<Item> some = story.with(p.id, at, BATCH, me);
        for (Item i : some) {
            hand(p.device, i.pack());
            byte[] seal = sealOf(i);
            if (seal != null) hand(p.device, seal);
        }
        Item last = some.isEmpty() ? null : some.get(some.size() - 1);
        hand(p.device, inside(END, ByteBuffer.allocate(64 + 4).put(at.getBytes(UTF_8))
                .put((last == null ? at : Story.place(last.time, last.id)).getBytes(UTF_8)).putInt(some.size()).array()));
    }

    /** A place in a history, or null if it is not one. */
    private static String place(ByteBuffer b) {
        String s = new String(read(b, new byte[32]), java.nio.charset.StandardCharsets.ISO_8859_1);
        return s.matches("[0-9a-f]{32}") ? s : null;
    }

    private void nextHistory(long device, ByteBuffer b) {
        String from = place(b), to = place(b);
        if (from == null || to == null || from.compareTo(to) > 0) return;
        int count = b.getInt();
        TreeSet<String> came = batch.getOrDefault(device, new TreeSet<>());
        if (!from.equals(sources.get(device)) || came.subSet(from, false, to, true).size() < count) return; // some got lost: the timer asks again
        dirtyTribe = true;
        batch.remove(device);
        asking.remove(device);
        tries.remove(device);
        if (count == 0) sources.remove(device);
        else {
            sources.put(device, to);
            askHistory(device, 6);
        }
        keep();
        fetch();
        world.changed();
    }

    // ---------------------------------------------------------------- looking back

    synchronized List<Item> circle(long circle, String search) {
        return story.circle(circle, search);
    }

    synchronized List<Item> circles() {
        return story.circles();
    }

    /** Have we said something, and has somebody else? Then the first steps are over. */
    synchronized boolean talked() {
        return story.talked(me);
    }

    synchronized int fresh() {
        return story.fresh(null);
    }

    /** Has anything that we said since then not reached everybody? */
    synchronized boolean unanswered(long since) {
        for (Item i : story.since(since)) if (i.author == me && i.kind != Item.DELETED) for (int p : i.list) if (p != me && !i.reached.contains(p)) return true;
        return false;
    }

    synchronized int[] waiting(int author) {
        return story.waiting(author);
    }

    synchronized int fresh(long circle) {
        return story.fresh(circle);
    }

    synchronized void read(long circle) {
        boolean any = false;
        for (Item i : story.circle(circle, "")) if (i.fresh) {
            i.fresh = false;
            story.touch(i);
            any = true;
        }
        if (any) keep();
    }

    synchronized void delete(Item i) {
        if (closed || me == 0 || i.author != me || story.get(i.id) != i || i.kind == Item.DELETED) return;
        Item marker = i.marker();
        erase(i, marker);
        deliver(marker);
        save();
    }

    private boolean retired(byte[] voice) {
        Item i = story.byVoice(voice);
        return i != null && i.kind == Item.DELETED;
    }

    // Keep the marker as long as the conversation. History has no age limit.
    private void erase(Item old, Item marker) {
        if (old != null) {
            old.withdrawn = true;
            if (pulling == old) stop();
            if (old.voice != null && Arrays.equals(fetching, old.voice)) fetching = null;
            story.delete(old);
            for (Note n : mail.all()) if (n.item == old.id && (n.from == peers.me || n.to == peers.me))
                mail.done(n, n.proof);
            dirtyMail = true;
            if (old.kind == Item.OUTING) {
                routes.remove(old.id);
                walked.remove(old);
                disk.file(file(old)).delete();
            }
            world.removed(old);
        }
        story.add(marker);
        tries.remove(marker.id);
        wished.remove(marker.id);
        if (marker.voice != null) {
            strange.remove(Voices.name(marker.voice));
            voices.delete(marker.voice);
            media.delete(marker.voice);
        }
        save();
        world.changed();
    }

    /** What the newcomer shows the admin who invited them: the same numbers the admin sees. */
    synchronized String doorCode() {
        return me == 0 ? peers.code(inviter) : null;
    }

    synchronized boolean returning() {
        return !sources.isEmpty();
    }

    /** The conversation with these people: what Item.circle() will say of a message to them. */
    synchronized long circle(Set<Integer> to) {
        if (to.isEmpty()) return 0;
        Set<Integer> list = new TreeSet<>(to);
        list.add(me);
        int[] a = new int[list.size()];
        int n = 0;
        for (int p : list) a[n++] = p;
        return Item.circle(a);
    }

    synchronized void daily() {
        follow();
        settled();
        long old = world.now() - Voices.KEEP;
        voices.forgetOld(world.now());
        for (Item i : story.since(old - 10 * Keys.DAY)) if (i.kind == Item.VIDEO && i.time < old) media.delete(i.voice);
    }

    static Set<Integer> nobody() {
        return Collections.emptySet();
    }
}
