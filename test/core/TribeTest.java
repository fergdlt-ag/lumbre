package app.lumbre;

import java.io.File;
import java.nio.file.Files;
import java.util.*;

import static app.lumbre.CoreTest.check;

/** A whole tribe on one computer: phones that are off, lost and stolen, and a network that drops one packet in five. */
final class TribeTest {
    static final long START = System.currentTimeMillis();
    static long now = START;
    static double loss = .2;
    static final Set<String> dead = new HashSet<>(); // servers that answer nobody
    static final Random luck = new Random(3);
    static final PriorityQueue<Object[]> plans = new PriorityQueue<>((a, b) -> (long) a[0] != (long) b[0] ? Long.compare((long) a[0], (long) b[0]) : Long.compare((long) a[1], (long) b[1]));
    static long count, packets;
    static final List<Phone> air = new ArrayList<>();

    static class Phone implements Hearth.World {
        final File dir;
        final byte[] key = Keys.random(32);
        final String label;
        final Keys first;
        boolean on = true;
        boolean opens = true;   // as an admin, says "yes, it is them" to whoever scans its QR
        Set<String> can = null; // whom it can reach, by label. null: everybody
        Hearth h;
        final List<String> news = new ArrayList<>();
        final Map<Long, Integer> heard = new HashMap<>();
        final Map<Integer, Integer> said = new HashMap<>(); // packets sent, by kind

        /** With the QR of an admin, or none to light the fire. */
        Phone(String label, Keys qr, int animal) throws Exception {
            this.label = label;
            dir = Files.createTempDirectory("lumbre").toFile();
            if (qr == null) {
                Disk d = new Disk(dir, key);
                Peers p = new Peers(null);
                d.save("peers", p.changes());
                qr = Keys.create("a.b:8883", (int) (TribeTest.now / Keys.DAY), p.me);
            }
            first = Keys.fromBytes(qr.toBytes());
            h = new Hearth(this, new Disk(dir, key), first, label, animal);
            air.add(this);
        }

        void restart() {
            h.save();
            h = new Hearth(this, new Disk(dir, key), first.blank(), h.name, h.animal);
            h.hello();
        }

        long slow; // how far behind its clock runs

        public long now() { return now - slow; }

        public void later(Runnable r, long ms) { plans.add(new Object[]{now + ms, count++, r}); }

        final Set<String> gone = new HashSet<>(); // servers that this phone cannot reach

        /** Where it is connected at this moment. The spare is only tried when nothing else answers. */
        Set<String> at() {
            Set<String> s = new HashSet<>();
            if (h == null) s.add(first.relay);
            else {
                s.addAll(h.server().places());
                s.removeAll(gone);
                s.removeAll(dead);
                if (s.isEmpty()) s.add(h.server().spare());
            }
            s.removeAll(gone);
            s.removeAll(dead);
            return s;
        }

        public void places() { later(() -> { if (on) for (String s : at()) h.reached(s); }, 2000); }

        public void keys() { }

        public void send(Packet p, byte[] stream, int seq, Keys key) {
            if (p.type == Packet.HERE) return; // see "near"
            said.merge(p.type, 1, Integer::sum);
            if (!on) return;
            if (old && p.type == Packet.HELLO) p.voice[2] = 0;
            byte[] raw = p.pack();
            String where = topic(key);
            Set<String> here = at();
            for (Phone o : air) if (o != this && o.on && !Collections.disjoint(here, o.at()) && (!p.big() || o.follows.contains(Voices.name(p.voice))) && (can == null || can.contains(o.label)) && (o.can == null || o.can.contains(label)) && luck.nextDouble() >= loss) {
                packets++;
                plans.add(new Object[]{now + 20 + luck.nextInt(60), count++, (Runnable) () -> o.receive(raw, where)});
            }
        }

        boolean old;     // a version that knows nothing of calm greetings

        int woken;       // how often it has to get up: what comes within ten seconds is once
        long awake;

        /** What the real radio does: tries every key it has. */
        void receive(byte[] raw, String where) {
            if (TribeTest.now > awake) woken++;
            awake = TribeTest.now + 10_000;
            if (on) for (Keys k : h.ring()) if (topic(k).equals(where)) {
                Packet p = Packet.unpack(raw);
                if (p != null && old && p.type == Packet.HELLO) p.voice[2] = 0;
                if (p != null) h.hear(p, k);
                return;
            }
        }

        boolean free = true;
        final Set<String> follows = new HashSet<>();

        final Set<Long> far = new HashSet<>(); // phones that are not next to this one
        boolean apart;                         // nobody is

        public boolean near(long device) { return !apart && !far.contains(device); }

        public boolean roomy() { return free; }

        public void follow(byte[] m, boolean yes) { if (yes) follows.add(Voices.name(m)); else follows.remove(Voices.name(m)); }

        public void changed() { }

        public void back(Item i) { news.add("back"); }

        public void alarm(Thing t) { news.add("alarm " + t.name); }

        public void asked(Tribe.Person by, Task t) { news.add("asked " + t.text()); }

        public void live(long device, byte[] body) { news.add("live " + device + " " + Arrays.toString(body)); }

        boolean deaf; // the notifications are off

        public boolean canWarn() { return !deaf; }

        public void arrived(Item i) { news.add("item " + i.text); }

        public void piece(Item i, int n, byte[] audio) { heard.merge(i.id, 1, Integer::sum); }

        public void over(Item i) { }

        public void news(int what, Tribe.Person p) {
            news.add(what + " " + p.name);
            long device = p.device;
            if (what == Hearth.KNOCK && opens) later(() -> h.letIn(device, true), 1500); // the admin looks up, and taps
        }

        List<String> texts(long circle) {
            List<String> t = new ArrayList<>();
            for (Item i : h.circle(circle, "")) if (i.kind == Item.TEXT) t.add(i.text);
            return t;
        }

        int number() { return h.me; }
    }

    private static final Map<Keys, String> topics = new IdentityHashMap<>();
    private static long topicDay;

    static String topic(Keys k) {
        if (topicDay != now / Keys.DAY) topics.clear();
        topicDay = now / Keys.DAY;
        return topics.computeIfAbsent(k, x -> x.topic((int) Math.max(topicDay, x.day)));
    }

    /** Lets time pass. Every phone says hello now and then, as the real ones do. */
    static void pass(long ms) {
        long end = now + ms;
        for (Phone p : air) {
            long at = now + luck.nextInt(3000);
            for (; at < end; at += 60_000) plans.add(new Object[]{at, count++, (Runnable) () -> { if (p.on && p.h.me != 0) { for (String s : p.at()) p.h.reached(s); p.h.hello(); } }});
        }
        while (!plans.isEmpty() && (long) plans.peek()[0] <= end) {
            Object[] e = plans.poll();
            now = Math.max(now, (long) e[0]);
            ((Runnable) e[2]).run();
        }
        now = end;
    }

    /** Waits a while longer if it is not so yet. On a line this bad, every now and then a message needs one greeting more. */
    static boolean soon(java.util.function.BooleanSupplier so) {
        return soon(() -> { }, so);
    }

    /** The same, and what must never happen is looked at before waiting, and again after every minute. */
    static boolean soon(Runnable never, java.util.function.BooleanSupplier so) {
        never.run();
        for (int minute = 0; minute < 60 && !so.getAsBoolean(); minute++) {
            pass(60_000);
            never.run();
        }
        return so.getAsBoolean();
    }

    static Phone join(Phone admin, String label, int animal, int person) throws Exception {
        for (int tries = 0; ; tries++) { // on a line this bad, one in thousands has to scan a second QR
            Phone p = new Phone(label, admin.h.invite(person), animal);
            pass(90_000);
            if (p.h.me != 0) return p;
            pass(60_000);
            if (p.h.me != 0) return p;
            if (tries == 2) throw new AssertionError(label + " cannot come in");
            air.remove(p);
            p.on = false;
        }
    }

    static Set<Integer> to(Phone... p) {
        Set<Integer> s = new TreeSet<>();
        for (Phone x : p) s.add(x.number());
        return s;
    }

    static Item speak(Phone p, Set<Integer> to, int pieces) {
        return speak(p, p.h.speak(to), pieces);
    }

    static Item speak(Phone p, Item i, int pieces) {
        byte[] stream = Keys.random(16);
        for (int n = 0; n < pieces; n++) {
            byte[] a = new byte[Packet.CHUNK];
            Arrays.fill(a, (byte) n);
            p.h.piece(i, n, a, stream);
            pass(100);
        }
        p.h.over(i, pieces, stream);
        return i;
    }

    static boolean whole(Phone p, Item of) {
        for (Item i : p.h.circle(of.circle(), "")) if (i.id == of.id) {
            for (int n = 0; n < of.length; n++) {
                byte[] a = p.h.sound(i, n);
                if (a == null || a[0] != (byte) n || a[304] != (byte) n) return false;
            }
            return i.length == of.length;
        }
        return false;
    }

    static Item item(Phone p, long id) {
        for (Item c : p.h.circles()) for (Item i : p.h.circle(c.circle(), "")) if (i.id == id) return i;
        return null;
    }

    /** Envelopes under way. */
    private static int under(Phone p) {
        p.h.save();
        Mail m = new Mail(p.h.peers.me);
        m.fromBytes(new Disk(p.dir, p.key).load("mail"));
        int n = 0;
        for (Note o : m.all()) if (o.from == p.h.peers.me) n++;
        return n;
    }

    /** Up to a peak of 2400 metres and back by the same path: 5 km each way. */
    private static Plan gpx() throws Exception {
        StringBuilder s = new StringBuilder("<?xml version='1.0'?><gpx><metadata><name>Up and down</name></metadata><wpt lat='1' lon='1'><name>x</name></wpt><trk><trkseg>");
        for (int n = 0; n <= 100; n++) {
            int up = n <= 50 ? n : 100 - n;
            s.append("<trkpt lat='").append(40.8 + up * .0009).append("' lon='-3.95'><ele>").append(1400 + up * 20).append("</ele></trkpt>");
        }
        return Plan.read(new java.io.ByteArrayInputStream(s.append("</trkseg></trk></gpx>").toString().getBytes("UTF-8")));
    }

    static void plan() throws Exception {
        Plan p = gpx();
        check(p.name.equals("Up and down") && Math.abs(p.far[Plan.COUNT - 1] - 10_000) < 100 && Math.abs(p.climb(0) - 1000) <= 20, "a GPX file");
        java.util.List<int[]> walked = new java.util.ArrayList<>();
        check(p.at(walked) == -1, "nobody has set off");
        for (int n = 0; n <= 4; n++) walked.add(new int[]{40_800_000 + n * 4500, -3_950_300});
        check(Math.abs(p.at(walked) - 40) <= 3, "on the way up");
        check(Math.abs(p.climb(p.at(walked)) - 600) < 45, "what is left to climb");
        for (int n = 5; n <= 10; n++) walked.add(new int[]{40_800_000 + n * 4500, -3_950_000});
        for (int n = 9; n >= 4; n--) walked.add(new int[]{40_800_000 + n * 4500, -3_950_000});
        check(Math.abs(p.at(walked) - 159) <= 3 && p.climb(p.at(walked)) == 0, "the same place on the way down is another one");
        walked.add(new int[]{41_500_000, -3_950_000});
        check(Math.abs(p.at(walked) - 159) <= 3, "somebody who leaves the path stays where they left it");
        for (String bad : new String[]{"", "<gpx/>", "no", "<gpx><trkpt lat='91' lon='0'/></gpx>", "<gpx><trkpt lat='x'/></gpx>", "<gpx><trkpt lat='NaN' lon='1'/><trkpt lat='2' lon='1'/></gpx>"}) {
            Plan none = null;
            try {
                none = Plan.read(new java.io.ByteArrayInputStream(bad.getBytes("UTF-8")));
            } catch (java.io.IOException e) {
                // As it should.
            }
            check(none == null, "no route in " + bad);
        }
        java.io.File secret = java.io.File.createTempFile("secret", "");
        java.nio.file.Files.write(secret.toPath(), "taken".getBytes("UTF-8"));
        Plan x = Plan.read(new java.io.ByteArrayInputStream(("<!DOCTYPE g [<!ENTITY e SYSTEM '" + secret.toURI() + "'>]><gpx><name>&e;</name><rtept lat='40' lon='1'/><rtept lat='41' lon='1'/></gpx>").getBytes("UTF-8")));
        check(!x.name.contains("taken") && !x.steep(), "a file cannot ask for other files");
        byte[] wrong = p.sheet(0);
        wrong[3] = 127;
        check(Plan.which(wrong) == -1 && Plan.which(new byte[5]) == -1 && Plan.which(p.sheet(9)) == 9, "rubbish is no sheet");
    }

    /** A night: nobody looks, and each phone only has its pulse, every four minutes or a little later. */
    private static void night(List<Phone> all, double hours) {
        long end = now + (long) (hours * 3_600_000);
        for (Phone p : all) for (long at = now + luck.nextInt(240_000); at < end; at += 240_000 + luck.nextInt(20_000))
            plans.add(new Object[]{at, count++, (Runnable) () -> { if (p.on) p.h.greet(); }});
        while (!plans.isEmpty() && (long) plans.peek()[0] <= end) {
            Object[] e = plans.poll();
            now = Math.max(now, (long) e[0]);
            ((Runnable) e[2]).run();
        }
        now = end;
    }

    private static int greetings(Phone p) { return p.said.getOrDefault((int) Packet.HELLO, 0); }

    /** Greetings keep a family together, and every one of them wakes all its phones. */
    static void quiet() throws Exception {
        AttackTest.fresh();
        List<Phone> all = new ArrayList<>();
        all.add(new Phone("Ana", null, 1));
        for (String name : new String[]{"Ben", "Clara", "Dani", "Eva", "Fran"}) all.add(join(all.get(0), name, all.size(), 0));
        pass(20 * 60_000);
        loss = 0;
        night(all, 1);
        int[] before = new int[6];
        for (int n = 0; n < 6; n++) before[n] = greetings(all.get(n));
        long came = packets;
        for (Phone p : all) p.woken = 0;
        night(all, 6);
        for (int n = 0; n < 6; n++) {
            int said = greetings(all.get(n)) - before[n];
            check(said >= 22 && said <= 36, all.get(n).label + " greets every ten or twelve minutes of a quiet night, and does not answer greetings: " + said);
            check(all.get(n).woken <= 48, "they greet together, so that each one gets up once for all the others: " + all.get(n).woken);
            for (Phone o : all) if (o != all.get(n)) check(now - all.get(n).h.tribe.byDevice(o.h.peers.me).heard < 17 * 60_000, "and nobody seems to be missing");
        }
        check((packets - came) / 6 / 6 <= 30, "what wakes a phone in an hour: " + (packets - came) / 6 / 6);

        // One that has not updated answers as always, but it cannot start the others off
        all.get(5).old = true;
        night(all, 1);
        came = packets;
        night(all, 6);
        check((packets - came) / 6 / 6 <= 100, "with an older version among them: " + (packets - came) / 6 / 6);
        all.get(5).old = false;
        night(all, 1);

        // Whoever comes back asks, and everybody answers once
        Phone eva = all.get(4), ana = all.get(0);
        eva.on = false;
        night(all, .2);
        ana.h.write("while she was away", to());
        night(all, .2);
        for (int n = 0; n < 6; n++) before[n] = greetings(all.get(n));
        eva.on = true;
        eva.h.hello();
        night(all, .01);
        check(eva.texts(0).contains("while she was away"), "what she missed comes at once");
        for (int n = 0; n < 6; n++) check(greetings(all.get(n)) - before[n] == 1, "one greeting from each, and not one for each of the others: " + (greetings(all.get(n)) - before[n]));

        // On a bad line the pulse alone has to be enough
        loss = .2;
        ana.h.write("in the night", to());
        int halves = 0;
        for (; halves < 6 && !all.stream().allMatch(p -> p.texts(0).contains("in the night")); halves++) night(all, .5);
        check(all.stream().allMatch(p -> p.texts(0).contains("in the night")), "and a lost message still arrives: " + halves + " half hours");
        air.clear();
        plans.clear();
    }

    static void outing() throws Exception {
        plan();
        AttackTest.fresh();
        check(Math.abs(Globe.lat(Globe.y(40.85)) - 40.85) < 1e-9 && Math.abs(Globe.lon(Globe.x(-3.95)) + 3.95) < 1e-9, "to the map and back");
        check((int) (Globe.x(-3.95) * (1 << 15)) == 16024 && (int) (Globe.y(40.85) * (1 << 15)) == 12303, "the same tiles as everybody else");
        java.util.List<int[]> places = java.util.Arrays.asList(new int[]{40_850_000, -3_950_000}, new int[]{40_800_000, -4_000_000});
        java.util.List<Long> tiles = Globe.around(places, 1500, 300);
        check(tiles.size() > 100 && tiles.size() <= 300 && tiles.contains(Globe.tile(15, 16024, 12303)), "the whole area, also in detail");
        check(Globe.around(java.util.Arrays.asList(new int[]{43_000_000, -8_000_000}, new int[]{36_000_000, 0}), 1500, 300).size() <= 300, "but never half a country");
        // A page from version 1.32: sixteen points, and no places.
        Route r = new Route(0, 1000), old = new Route(0, 1000);
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(223).putLong(5).putLong(1000).put((byte) 0).put((byte) 16);
        for (int n = 1; n <= 16; n++) b.putInt(n).putInt(40_000_000 + n).putInt(-3_000_000);
        b.rewind();
        check(r.hear(b, Keys.DAY) && r.points.size() == 16 && r.goal == null && r.end == null, "what 1.32 says is understood");
        Phone ana = new Phone("Ana", null, 1), clara = join(ana, "Clara", 0, 0), ben = join(ana, "Ben", 2, 0);
        pass(300_000);
        Item trip = clara.h.outings.go("Pe\u00f1alara", now + 4 * 3_600_000L, to(ben), new int[]{40_850_300, -3_956_200}, null, gpx());
        long due = trip.due, start = now;
        check(clara.h.outings.go("twice", due, to()) == null && clara.h.outings.outing() == trip, "one outing at a time");
        for (int n = 0; n < 20; n++) {
            clara.h.outings.here(now, 40.85 + n / 1000., -3.95);
            pass(300_000);
        }
        Item seen = item(ben, trip.id);
        check(seen != null && seen.text.equals("Pe\u00f1alara") && seen.due == due && seen.kind == Item.OUTING, "Ben sees where she is going");
        check(ben.h.outings.walk(seen).points.size() == 20 && ben.h.outings.walk(seen).points.lastEntry().getValue()[0] == 40_869_000 && ben.h.outings.walk(seen).points.lastEntry().getValue()[1] == -3_950_000, "and the whole way, also when packets are lost");
        check(item(ana, trip.id) == null, "Ana was not told, and does not know");

        check(ben.h.outings.walk(seen).goal[1] == -3_956_200 && ben.h.outings.walk(seen).end == null, "and the place on the map");
        Plan plan = ben.h.outings.walk(seen).plan;
        check(plan != null && plan.steep() && plan.high[plan.top()] == 2400 && ben.h.outings.climbing(seen.circle()) == seen, "and the mountain itself");

        // Ben sets off too: from then on they see each other.
        Item his = ben.h.outings.go("behind her", now + 3_600_000L, to(clara));
        check(clara.h.outings.mates(clara.number()).isEmpty(), "nobody is on the map before they have been somewhere");
        ben.h.outings.here(now, 40.84, -3.95);
        pass(300_000);
        java.util.List<Outings.Mate> mates = clara.h.outings.mates(clara.number());
        check(mates.size() == 1 && mates.get(0).person == ben.number() && mates.get(0).at[0] == 40_840_000 && ana.h.outings.mates(ana.number()).isEmpty(), "she sees him on her map, and Ana does not");
        check(ben.h.outings.mates(ben.number()).size() == 1 && ben.h.outings.mates(clara.number()).isEmpty(), "and he sees her");
        ben.h.outings.back(his, his.due, true);
        pass(300_000);
        check(clara.h.outings.mates(clara.number()).isEmpty(), "until he is back");
        ben.h.delete(his);
        pass(300_000);

        // Up there is no coverage.
        clara.on = false;
        for (int n = 20; n < 60; n++) {
            clara.h.outings.here(now, 40.85 + n / 1000., -3.95);
            now += 150_000;
        }
        check(ben.h.outings.walk(seen).points.size() == 20 && under(clara) < 12, "without coverage it waits, and does not pile up");
        clara.restart();
        clara.on = true;
        clara.h.hello();
        pass(900_000);
        check(ben.h.outings.walk(seen).points.size() == 60, "one moment of coverage, and all of it arrives");
        ben.restart();
        check(ben.h.outings.walk(item(ben, trip.id)).points.size() == 60 && ben.h.outings.walk(item(ben, trip.id)).goal != null && ben.h.outings.walk(item(ben, trip.id)).plan != null, "and stays");

        // Is there somebody at the other end?
        check(Boolean.TRUE.equals(clara.h.outings.walk(clara.h.outings.outing()).guards.get(ben.number())) && clara.h.outings.walk(clara.h.outings.outing()).guards.size() == 1, "she sees that Ben would be warned");
        ben.deaf = true;
        ben.h.outings.late(ben.canWarn());
        pass(300_000);
        check(Boolean.FALSE.equals(clara.h.outings.walk(clara.h.outings.outing()).guards.get(ben.number())), "and that he has switched it off");
        clara.restart();
        check(clara.h.outings.walk(clara.h.outings.outing()).guards.size() == 1, "she remembers it");

        // She is not back in time.
        now = due - 60_000;
        check(clara.h.outings.late(true).isEmpty() && ben.h.outings.late(true).isEmpty(), "nobody is late yet");
        now = due + 60_000;
        check(clara.h.outings.late(true).size() == 1 && clara.h.outings.late(true).isEmpty() && ben.h.outings.late(true).isEmpty(), "her own phone asks her first, once");
        clara.h.outings.back(clara.h.outings.outing(), due + 3_600_000L, false);
        pass(300_000);
        now = due + Route.GRACE + 60_000;
        check(ben.h.outings.late(true).isEmpty(), "she said that it takes an hour more");
        clara.on = false;
        now = due + 3_600_000L + Route.GRACE + 60_000;
        check(ben.h.outings.late(false).isEmpty(), "a warning that nobody can see does not count");
        check(ben.h.outings.late(true).size() == 1 && ben.h.outings.late(true).isEmpty() && ana.h.outings.late(true).isEmpty(), "his phone worries by itself, although hers says nothing");
        clara.on = true;
        clara.h.outings.back(clara.h.outings.outing(), clara.h.outings.walk(clara.h.outings.outing()).due, true);
        pass(300_000);
        check(ben.h.outings.walk(item(ben, trip.id)).over && ben.news.contains("back") && clara.h.outings.outing() == null, "she is back, and he knows");
        clara.h.outings.here(now, 41, -3);
        pass(60_000);
        check(clara.h.outings.walk(item(clara, trip.id)).points.size() == 60, "and from then on nobody follows her");

        clara.h.delete(item(clara, trip.id));
        pass(300_000);
        for (Phone p : new Phone[]{clara, ben}) check(item(p, trip.id).kind == Item.DELETED && p.dir.list((d, n) -> n.startsWith("route-")).length == 0, "a deleted outing leaves no trace of where she was");

        Item forgotten = clara.h.outings.go("", now + 3_600_000L, to());
        clara.h.outings.here(now, 40, -3);
        pass(120_000);
        now = forgotten.due + Route.LONG + 1000;
        check(clara.h.outings.outing() == null && ben.h.outings.late(true).isEmpty(), "whoever forgets to say it is not followed for ever");
    }

    /** The list comes in pieces. Our own entry may get here before the admin's. */
    static void inPieces() throws Exception {
        AttackTest.fresh();
        loss = 0;
        Phone ana = new Phone("Ana", null, 1);
        ana.opens = false; // send the two parts ourselves, in a known order
        Phone ben = new Phone("Ben", ana.h.invite(0), 2);
        pass(30_000);
        long device = ben.h.peers.me;
        Tribe piece = new Tribe();
        Tribe.Person self = piece.draft(Tribe.number(device), now);
        self.device = device;
        self.name = "Ben";
        piece.merge(self, now);
        ana.h.post(device, Hearth.inside(4, piece.toBytes()), 0, true);
        pass(1000);
        ana.h.post(device, Hearth.inside(4, ana.h.tribe.toBytes()), 0, true);
        pass(1000);
        check(ben.number() == self.id && ben.h.others().size() == 1 && ben.h.others().get(0).admin
                && ben.h.others().get(0).id == ana.number(), "our entry before the admin's still gives us both");
        AttackTest.fresh();
    }

    static void run() throws Exception {
        inPieces();
        Phone ana = new Phone("Ana", null, 1);
        check(ana.h.admin() && ana.h.me != 0, "whoever lights the fire is an admin");
        Phone luna = join(ana, "Luna", 0, 0), ben = join(ana, "Ben", 5, 0), eva = join(ana, "Eva", 3, 0);
        pass(300_000);
        check(soon(() -> check(!ben.h.admin(), "whoever joins is no admin"), () -> ben.h.others().size() == 3 && luna.h.others().size() == 3), "three join with a QR each, and everybody knows everybody");

        ana.h.write("hola familia", to());
        pass(1000);
        luna.h.write("hola mamá", to());
        ben.h.write("solo para Luna", to(luna));
        pass(1000);
        ana.h.write("para Luna y Ben", to(luna, ben));
        pass(300_000);
        long three = ana.h.circle(to(luna, ben)), two = ben.h.circle(to(luna));
        check(ben.texts(0).equals(Arrays.asList("hola familia", "hola mamá")) && eva.texts(0).size() == 2, "what is for everybody reaches everybody");
        check(luna.texts(two).equals(Arrays.asList("solo para Luna")) && ben.texts(three).equals(Arrays.asList("para Luna y Ben")) && luna.h.circles().size() == 3, "conversations of two and three stay apart");
        check(eva.h.circles().size() == 1 && eva.texts(two).isEmpty(), "somebody not on the list sees nothing");
        check(soon(() -> ana.h.circle(0, "").get(0).reached.size() == 3), "the writer sees whom it has reached");
        check(ana.h.circle(0, "MAMÁ").size() == 1 && ana.h.circle(0, "xyz").isEmpty(), "one can search");

        Item voice = speak(ana, to(), 100); // its key may get lost more than once, and has to come while she still speaks
        check(luna.heard.getOrDefault(voice.id, 0) > 5, "a voice is heard live");
        pass(300_000);
        check(whole(luna, voice) && whole(ben, voice) && whole(eva, voice), "and then every lost piece is recovered");

        eva.on = false;
        ben.h.write("Eva está apagada", to());
        Item missed = speak(luna, to(), 25);
        pass(300_000);
        check(soon(() -> ana.texts(0).contains("Eva está apagada") && whole(ana, missed)), "Ana has it all");
        ben.on = luna.on = false;
        eva.on = true;
        pass(1_500_000);
        check(soon(() -> eva.texts(0).contains("Eva está apagada") && whole(eva, missed)), "a phone that was off gets words and voice from another one, not from the author");
        ben.on = luna.on = true;

        Phone dani = join(ana, "Dani", 6, 0);
        pass(300_000);
        check(dani.h.others().size() == 4 && dani.h.circles().isEmpty() && dani.texts(0).isEmpty(), "whoever joins later does not see what was said before");
        ana.h.write("bienvenido", to());
        pass(300_000);
        check(dani.texts(0).equals(Arrays.asList("bienvenido")), "but does see what comes after");

        eva.slow = 3 * 60_000; // three minutes behind, with no network to set it right
        ben.h.write("¿quién hace la cena?", to());
        pass(120_000);
        eva.h.write("yo", to());
        pass(300_000);
        List<String> talk = ben.texts(0);
        check(talk.indexOf("yo") > talk.indexOf("¿quién hace la cena?"), "an answer never appears before its question, even with a slow clock");
        eva.slow = 0;

        Phone thief = new Phone("Ladrón", dani.first, 7);
        pass(300_000);
        Keys old = ana.h.invite(0);
        now += Hearth.TICKET + 1000;
        Phone late = new Phone("Tarde", old, 7);
        pass(300_000);
        check(thief.h.me == 0 && late.h.me == 0 && ana.h.others().size() == 4 && thief.h.circles().isEmpty(), "a photo of an old QR lets nobody in");
        thief.on = late.on = false;

        // Luna loses her phone. Ana gives her identity back.
        luna.on = false;
        ben.h.write("Luna, ¿dónde estás?", to(luna));
        pass(60_000);
        int number = luna.number();
        Phone luna2 = join(ana, "Móvil nuevo", 2, number);
        pass(400_000);
        check(luna2.h.me == number && luna2.h.name.equals("Luna") && luna2.h.animal == 0, "Luna is still Luna on her new phone");
        List<String> mine = luna2.texts(0);
        check(mine.contains("hola familia") && mine.contains("hola mamá") && luna2.texts(three).contains("para Luna y Ben") && !mine.contains("nada"), "her conversations with the admin come back by themselves");
        check(luna2.texts(two).isEmpty() && ben.h.doubts().size() == 1, "Ben's private words wait until he says it is her");
        ben.h.confirm(number, true);
        pass(400_000);
        check(soon(() -> luna2.texts(two).equals(Arrays.asList("solo para Luna", "Luna, ¿dónde estás?"))), "and then come back too, even the one she never got");
        check(whole(luna2, voice), "with the voices of the last month");
        check(luna2.h.circle(0, "hola mamá").get(0).author == number && luna2.h.fresh() == 0, "under the right names, and not as news");
        luna2.h.write("ya estoy aquí", to(ben));
        pass(300_000);
        check(ben.texts(two).contains("ya estoy aquí"), "the conversation goes on where it was");

        luna.on = true;
        luna.h.write("soy el ladrón", to());
        pass(400_000);
        check(soon(() -> check(!ben.texts(0).contains("soy el ladrón"), "nobody listens to the lost phone"), () -> luna.h.closed), "and it learns that it no longer speaks for her");
        int had = luna.texts(0).size();
        ana.h.write("después del robo", to());
        pass(300_000);
        check(luna.texts(0).size() == had && luna2.texts(0).contains("después del robo"), "and gets nothing new");

        // Two admins: one can restore the other.
        ana.h.appoint(ben.number(), true);
        pass(300_000);
        check(ben.h.admin() && !eva.h.admin(), "there can be two admins");
        ana.on = false;
        Phone ana2 = join(ben, "Otro", 4, ana.number());
        pass(400_000);
        check(ana2.h.me == ana.number() && ana2.h.admin() && ana2.h.name.equals("Ana") && eva.h.tribe.get(ana.number()).device == ana2.h.peers.me, "an admin who lost her phone comes back as admin");

        for (int i = 0; i < 90; i++) ben.h.write("historia " + i, to());
        pass(900_000);
        ana2.on = false;
        Phone ana3 = join(ben, "Tercero", 4, ana.number());
        pass(3_600_000);
        check(ana3.texts(0).stream().filter(t -> t.startsWith("historia")).count() == 90 && ana3.texts(0).contains("hola familia") && !ana3.h.returning(), "a long history comes back whole over a bad connection");
        ana2 = ana3;

        ben.h.expel(dani.number());
        pass(300_000);
        ben.h.write("sin Dani", to());
        pass(300_000);
        check(dani.h.closed && !dani.texts(0).contains("sin Dani") && eva.texts(0).contains("sin Dani") && eva.h.others().size() == 3, "an admin can expel somebody");
        int size = eva.h.others().size();
        eva.h.expel(ben.number());
        eva.h.appoint(eva.number(), true);
        pass(60_000);
        check(eva.h.others().size() == size && ben.h.others().size() == 3 && !eva.h.admin(), "nobody else can");
        Tribe.Person fake = eva.h.tribe.draft(eva.number(), now);
        fake.admin = true;
        eva.h.tribe.merge(fake, now); // a doctored app
        eva.h.expel(ben.number());
        pass(400_000);
        check(!ana2.h.tribe.get(eva.number()).admin && ana2.h.tribe.byDevice(ben.h.peers.me) != null, "not even with a doctored app");

        ben.h.approve(new Approval(9, "ab".repeat(32)));
        pass(300_000);
        check(ana2.h.approved().version == 9 && luna2.h.approved().hash.equals("ab".repeat(32)), "an approved version is announced to everybody");
        luna2.h.version = 7;
        luna2.h.hello();
        pass(300_000);
        check(ben.h.version(number) == 7 && ana2.h.version(number) == 7 && eva.h.version(number) == 0 && ben.h.version(eva.number()) == 0, "only the admins see who needs an update");

        List<String> before = ben.texts(0);
        for (Phone p : Arrays.asList(ben, luna2, ana2)) p.restart();
        long heard = ben.h.tribe.get(number).heard;
        check(now - heard < 20 * 60_000 && ben.h.talked(), "a phone remembers when it last heard the others");
        check(ben.texts(0).equals(before) && ben.h.admin() && whole(ben, voice) && luna2.h.me == number, "everything survives a restart");
        check(ben.h.version(number) == 7, "also who has which version");
        ben.h.write("sigo aquí", to());
        pass(300_000);
        check(ana2.texts(0).contains("sigo aquí"), "and goes on working");

        // Luna walks between two phones that never meet.
        ben.can = new HashSet<>(Arrays.asList("Móvil nuevo"));
        ana2.can = new HashSet<>(Arrays.asList("Móvil nuevo"));
        ben.h.write("llévaselo a mamá", to(ana2));
        pass(200_000);
        ben.on = false;
        pass(600_000);
        check(ana2.texts(ana2.h.circle(to(ben))).contains("llévaselo a mamá") && luna2.h.circles().stream().noneMatch(i -> i.text.contains("llévaselo")), "Luna carries an envelope she cannot open");
        ben.on = true;
        ben.can = ana2.can = null;

        for (int i = 0; i < 300; i++) ana2.h.write("mensaje " + i, to());
        eva.on = true;
        long p0 = packets;
        pass(1_200_000);
        check(luna2.texts(0).size() >= 300 && ben.texts(0).size() >= 300, "three hundred messages in a row all arrive");
        long busy = packets - p0;
        p0 = packets;
        pass(600_000);
        check((packets - p0) / 600 < 4, "and then the tribe goes quiet (" + (packets - p0) / 10 + " packets a minute among " + 4 + " phones that greet every minute)");

        String longText = String.join(" ", Collections.nCopies(300, "árbol"));
        ben.h.write(longText, to());
        pass(300_000);
        StringBuilder all = new StringBuilder();
        for (String t : luna2.texts(0)) if (t.startsWith("árbol")) all.append(all.length() > 0 ? " " : "").append(t);
        check(all.toString().equals(longText), "a long text arrives complete");

        ana2.h.appoint(ben.number(), true); // a new decision of an admin also mends Eva's doctored list
        ben.h.appoint(eva.number(), false);
        pass(300_000);
        // Photos and videos.
        byte[] photo = Keys.random(250_000), film = Keys.random(3_000_000);
        luna2.free = false;
        Item p1 = ben.h.share(Item.PHOTO, new java.io.ByteArrayInputStream(photo), photo.length, 1600, 1200, to());
        Item v1 = ben.h.share(Item.VIDEO, new java.io.ByteArrayInputStream(film), film.length, 640, 480, to(luna2));
        long t = now;
        while (!same(luna2, p1, photo) && now - t < 600_000) pass(1000);
        check(same(luna2, p1, photo), "a photo arrives by itself, whole, in " + (now - t) / 1000 + " s while one piece in five is lost");
        pass(300_000);
        Phone boss = ana2;
        check(soon(() -> {
            check(!same(luna2, v1, film) && luna2.h.progress(find(luna2, v1)) == 0 && luna2.h.missing() == 0, "a video waits while the connection costs money");
            check(find(boss, v1) == null && !new File(boss.dir, "media-" + Voices.name(v1.voice)).exists(), "and whoever is not on the list gets not one piece");
        }, () -> same(boss, p1, photo)), "the photo gets to Ana too");
        luna2.h.wish(find(luna2, v1));
        t = now;
        while (!same(luna2, v1, film) && now - t < 900_000) pass(1000);
        check(same(luna2, v1, film), "one tap brings it, 3 MB in " + (now - t) / 1000 + " s");
        byte[] some = new byte[5000];
        check(luna2.h.read(find(luna2, v1), 1_234_567, some, 0, 5000) == 5000 && Arrays.equals(some, Arrays.copyOfRange(film, 1_234_567, 1_239_567))
                && luna2.h.read(find(luna2, v1), film.length, some, 0, 10) == -1, "a player can jump to any point");
        eva.on = false;
        Item p2 = ben.h.share(Item.PHOTO, new java.io.ByteArrayInputStream(photo), photo.length, 1600, 1200, to());
        t = now;
        while (!same(luna2, p2, photo) && now - t < 900_000) pass(1000);
        pass(240_000); // and somebody carries the envelope for Eva
        ben.on = false;
        eva.on = true;
        pass(600_000);
        check(same(eva, p2, photo), "if the author is away, somebody else on the list lends the photo");
        ana2.said.clear(); luna2.said.clear(); eva.said.clear();
        pass(600_000);
        check(ana2.said.getOrDefault(Packet.PIECE, 0) + luna2.said.getOrDefault(Packet.PIECE, 0) + eva.said.getOrDefault(Packet.PIECE, 0) == 0, "and afterwards nobody sends anything more");
        ben.on = true;
        pass(60_000);

        // Mum speaks and vanishes. Luna caught only part of it, and nobody else has the rest.
        ben.on = eva.on = dani.on = false;
        loss = 0;
        Item start = ana2.h.speak(to()); // the envelope arrives, and then the line gets bad
        pass(2000);
        loss = .2;
        Item half = speak(ana2, start, 60);
        ana2.on = false;
        check(luna2.h.missing() == 0, "no alarm while a message is still arriving");
        pass(600_000);
        check(find(luna2, half) == null || luna2.h.missing() == 1 && luna2.h.missing(find(luna2, half)), "then the phone says that something is missing");
        luna2.said.clear();
        pass(24 * 3_600_000L);
        check(luna2.said.getOrDefault(Packet.WANT, 0) == 0 && luna2.said.size() == 1, "alone, it asks nobody for anything in a whole day");
        ben.on = true; // he was off: he does not have it either
        ben.h.hello();
        pass(24 * 3_600_000L);
        check(luna2.h.missing() == 1 && luna2.said.getOrDefault(Packet.WANT, 0) <= 30, "next to somebody who cannot help, it asks " + luna2.said.getOrDefault(Packet.WANT, 0) + " times a day");
        ana2.on = true;
        pass(60_000);
        luna2.h.retry();
        pass(1_800_000);
        check(whole(luna2, half) && luna2.h.missing() == 0, "and with one tap, once she is back, it all arrives");

        Phone lost = new Phone("Nadie", Keys.create("a.b:8883", (int) (now / Keys.DAY), ana2.h.peers.me), 1);
        lost.on = false;
        pass(600_000);
        lost.said.clear();
        pass(600_000);
        check(lost.h.lockedOut() && lost.said.getOrDefault(Packet.HELLO, 0) == 0, "a phone that nobody lets in stops knocking");

        now += 31 * Keys.DAY;
        for (File f : new Disk(ben.dir, ben.key).file("x").getParentFile().listFiles()) if (f.getName().startsWith("voice-")) f.setLastModified(START);
        ben.h.daily();
        ben.restart();
        pass(300_000);
        check(ben.h.circle(0, "hola familia").size() == 1 && ben.h.sound(find(ben, voice), 0) == null, "after a month the voice is gone and the words stay");
        for (Phone p : air) {
            for (File f : p.dir.listFiles()) {
                String raw = new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.UTF_8);
                if (raw.contains("familia") || raw.contains("para Luna")) throw new AssertionError("readable file " + f);
                f.delete();
            }
            p.dir.delete();
        }
        check(true, "no file on any phone can be read without its key");
    }

    static boolean same(Phone p, Item of, byte[] data) {
        Item i = find(p, of);
        if (i == null || !i.whole) return false;
        byte[] all = new byte[data.length];
        return p.h.read(i, 0, all, 0, all.length) == all.length && Arrays.equals(all, data);
    }

    static Item find(Phone p, Item of) {
        for (Item i : p.h.circle(of.circle(), "")) if (i.id == of.id) return i;
        return null;
    }
}
