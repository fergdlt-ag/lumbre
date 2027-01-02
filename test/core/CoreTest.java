package app.lumbre;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Tests of everything that does not need a phone. Run with ./test.sh */
public final class CoreTest {
    static int passed;

    static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
        passed++;
        System.out.println("  ok  " + what);
    }

    static Packet packet(int type, long time) {
        Packet p = new Packet();
        p.type = type; p.time = time; p.member = 42; p.animal = 3; p.name = "Abuela Inés 🦉";
        Keys.RANDOM.nextBytes(p.audio);
        return p;
    }

    public static void main(String[] a) throws Exception {
        long seed = Long.getLong("seed", System.nanoTime()); // the luck of the simulated network. Give it to repeat a failure
        TribeTest.luck.setSeed(seed);
        TribeTest.now = TribeTest.START + Math.floorMod(seed, 60 * Keys.DAY); // any hour of the day
        System.out.println("luck: SEED=" + seed + " ./test.sh" + (a.length > 0 ? " " + a[0] : ""));
        if (a.length > 0) {
            CostsTest.run();
            near();
            reach();
            SeekerTest.run();
            turns();
            TribeTest.quiet();
            TribeTest.outing();
            ChordTest.run();
            SpotTest.run();
            BondTest.run(); PageTest.run(); BondTest.days(); SpotTest.run();
            TribesTest.run();
            TasksTest.run();
            ShopTest.run();
            ThingsTest.run();
            PinsTest.run();
            EffortTest.run();
            RaceTest.run();
            CuesTest.run();
            CallsTest.run();
            CallKeysTest.run();
            WireTest.run();
            AttackTest.run();
            return;
        }
        crypto();
        kem();
        peers();
        CostsTest.run();
        TribeTest.run();
        TribeTest.quiet();
        TribeTest.outing();
        ChordTest.run();
        BondTest.run();
        PageTest.run();
        BondTest.days();
        SpotTest.run();
        TribesTest.run();
        TasksTest.run();
        ShopTest.run();
        ThingsTest.run();
        PinsTest.run();
        EffortTest.run();
        RaceTest.run();
        CuesTest.run();
        CallsTest.run();
        CallKeysTest.run();
        WireTest.run();
        AttackTest.run();
        gate();
        near();
        guests();
        roads();
        reach();
        SeekerTest.run();
        turns();
        ear();
        qr();
        relay();
        lan();
        System.out.println(passed + " checks passed");
    }

    static void guests() {
        Guests<String> g = new Guests<>();
        check(g.enter("ana", 0) == null && g.prove("ana") && !g.prove("ana") && g.count() == 1, "whoever makes a packet of the family is one of them");
        for (int n = 1; n <= 3; n++) check(g.enter("stranger " + n, n) == null, "strangers may come in");
        check(g.count() == 1 && g.stranger("stranger 1") && !g.stranger("ana"), "but do not count");
        check(!g.room(100) && "stranger 4".equals(g.enter("stranger 4", 100)) && !g.stranger("stranger 4"), "nor take all the places");
        check("stranger 1".equals(g.enter("ben", 5001)) && g.prove("ben"), "and make way for the next one, who may be family");
        for (int n = 0; n < 200; n++) g.enter("crowd " + n, 6000 + n * 100);
        String[] rest = {"luna", "eva", "leo", "mum"};
        for (int n = 0; n < 4; n++) {
            long t = 100_000 + n * 10_000;
            for (int k = 0; k < 20; k++) g.enter("more " + n + " " + k, t + k * 100);
            check(!rest[n].equals(g.enter(rest[n], t + 6000)) && g.prove(rest[n]), "in a crowd of strangers there is still a place for " + rest[n]);
        }
        check(g.count() == Guests.MOST && "late".equals(g.enter("late", 900_000)), "six of the family fill the radio, and nobody pushes them out");
        g.leave("eva");
        check(g.count() == 5 && g.enter("late", 900_000) == null, "until one of them goes");
    }

    static void near() {
        Roads r = new Roads();
        r.heard(7, Roads.NET, 1000);
        check(!r.near(7, 1000), "through the internet, anybody may be anywhere");
        r.heard(7, Roads.BLUE, 1500);
        check(!r.near(7, 1500), "and somebody may have passed on over Bluetooth what came through the internet");
        check(r.here(7, 2000) && !r.here(7, 2000), "it says itself that it is here");
        check(r.near(7, 60_000) && !r.near(7, 200_000) && !r.near(8, 2000), "on the same Wi-Fi a moment ago, they are here");
        Reach m = new Reach(0);
        m.link(true, 0);
        m.meet(1000);
        check(m.blue(Reach.NEVER, 2000, false) && !m.blue(Reach.NEVER, 1000 + Reach.TRY, false), "Bluetooth for a few minutes to meet somebody");
    }

    static void crypto() throws Exception {
        long now = System.currentTimeMillis();
        int today = Keys.today();
        Keys k = Keys.create("example.org:8883", today, 77), friend = Keys.fromBytes(k.toBytes());
        byte[] s = Keys.random(16);
        Packet p = packet(Packet.TALK, now), q;
        byte[] sealed = k.seal(p, s, 7);
        q = friend.open(sealed, now);
        check(q != null && q.name.equals(p.name) && Arrays.equals(q.audio, p.audio) && q.seq == 7, "a family member can open a packet");
        check(Keys.create("example.org:8883", today, 77).open(sealed, now) == null, "another family cannot");
        boolean any = false;
        for (int i = 0; i < sealed.length; i++) {
            byte[] bad = sealed.clone();
            bad[i] ^= 1;
            any |= friend.open(bad, now) != null;
        }
        check(!any, "flipping any one of " + sealed.length + " bytes is detected");
        check(friend.open(sealed, now + Keys.SKEW + 1) == null, "an old packet is refused");
        check(friend.open(new byte[0], now) == null && friend.open(new byte[Keys.SEALED], now) == null, "junk is refused");
        Set<Integer> sizes = new HashSet<>();
        for (int t = 0; t < 4; t++) sizes.add(k.seal(packet(t, now), Keys.random(16), 0).length);
        check(sizes.size() == 1, "every kind of packet has the same size");
        long tomorrow = now + Keys.DAY;
        Keys later = k.from(today + 1);
        check(later.open(k.seal(packet(1, tomorrow), s, 0), tomorrow) != null, "tomorrow's key agrees on both phones");
        check(later.open(sealed, now) == null, "tomorrow's key cannot open today's packet");
        check(!k.topic(today).equals(k.topic(today + 1)) && k.topic(today + 1).equals(later.topic(today + 1)), "the topic changes daily, in step");
        check(Packet.fit("👨‍👩‍👧‍👦👨‍👩‍👧‍👦").getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 24, "long names are cut safely");
        check(friend.inviter == 77 && friend.from(today + 3).inviter == 77, "the QR says who invites");
        String longest = "a".repeat(24) + ":12345";
        check(longest.matches(Keys.RELAY) && !("a" + longest).matches(Keys.RELAY) && Keys.create(longest, today, -1).toBytes().length == Qr.MAX, "the longest relay just fits in the QR");
        check(Keys.fromBytes("https://example.com/some/other/qr/code/that/is/long".getBytes()) == null, "a foreign QR is refused");

        // A phone that cannot do its sums must say so. It is not the same as a wrong packet, and whoever hears packets waits for this kind of exception.
        java.io.File dir = java.nio.file.Files.createTempDirectory("lumbre").toFile();
        Disk disk = new Disk(dir, Keys.random(32));
        without("SunJCE", () -> Keys.hmac(new byte[32], new byte[1]));
        without("SunJCE", () -> friend.open(sealed, now));
        without("SunJCE", () -> k.seal(packet(1, now), s, 1));
        without("SUN", () -> disk.hide("x"));
        check(friend.open(sealed, now) != null && dir.delete(), "and with everything in its place it works again");
        print();
    }

    /** A recording that has nobody to take its fingerprint is not sealed. That is no reason to stop. */
    private static void print() throws Exception {
        java.io.File dir = java.nio.file.Files.createTempDirectory("lumbre").toFile();
        Voices v = new Voices(new Disk(dir, Keys.random(32)), "voice-", Packet.CHUNK, Ear.MAX);
        byte[] voice = Keys.random(16);
        for (int n = 0; n < 3; n++) check(v.put(voice, n, Keys.random(Packet.CHUNK + Packet.TAG), 0), "piece " + n + " of a recording");
        byte[][] print = {{}, {}};
        lacking("SUN", () -> print[0] = v.print(voice, 3));
        print[1] = v.print(voice, 3);
        check(print[0] == null && print[1] != null && print[1].length == Voices.SEAL, "without SHA-256 it has no fingerprint, and later it does");
    }

    private static void lacking(String provider, Runnable what) {
        java.security.Provider[] all = java.security.Security.getProviders();
        java.security.Provider p = java.security.Security.getProvider(provider);
        java.security.Security.removeProvider(provider);
        try {
            what.run();
        } finally {
            java.security.Security.insertProviderAt(p, Arrays.asList(all).indexOf(p) + 1);
        }
    }

    static void without(String provider, Runnable what) {
        Throwable said = null;
        try {
            lacking(provider, what);
        } catch (Throwable e) {
            said = e;
        }
        check(said instanceof IllegalStateException && said.getCause() instanceof java.security.GeneralSecurityException, "without " + provider + " it says that it cannot: " + said);
    }

    /** ML-KEM and SHA-3 of Bouncy Castle, which Lumbre uses, against our own of before. Then against Java's, in both directions: that needs Java 24 or newer. */
    static void kem() throws Exception {
        boolean alike = true, useless = true, strict = true;
        for (int i = 0; i < 50; i++) {
            byte[] seed = Keys.random(Kem.SEED), m = Keys.random(32), pub = Kem.publicKey(seed);
            byte[][] a = Kem.wrap(pub, m), b = OwnKem.wrap(pub, m);
            alike &= Arrays.equals(pub, OwnKem.publicKey(seed)) && Arrays.equals(a[0], b[0]) && Arrays.equals(a[1], b[1]) && Arrays.equals(Kem.unwrap(seed, b[1]), a[0]) && Arrays.equals(OwnKem.unwrap(seed, a[1]), a[0]);
            a[1][i * 31] ^= 1 << i % 8;
            useless &= Arrays.equals(Kem.unwrap(seed, a[1]), OwnKem.unwrap(seed, a[1])) && !Arrays.equals(Kem.unwrap(seed, a[1]), a[0]);
            byte[] too = pub.clone(); // one number of 3329 or more
            too[3 * (i * 10)] = (byte) 255;
            too[3 * (i * 10) + 1] |= 15;
            strict &= Kem.valid(pub) && OwnKem.valid(pub) && !Kem.valid(too) && !OwnKem.valid(too) && !Kem.valid(Arrays.copyOf(pub, 1567)) && !Kem.valid(Arrays.copyOf(pub, 1569));
        }
        check(alike, "the ML-KEM-1024 of Bouncy Castle gives the same as our own of before: keys, ciphertexts and secrets, and each opens what the other has closed");
        check(useless, "a changed ciphertext gives both the same useless secret");
        check(strict, "both refuse a public key that the standard forbids");
        boolean hashes = true;
        for (int n = 0; n < 300; n++) {
            byte[] x = Keys.random(n), y = Keys.random(n / 3);
            for (int bits : new int[]{256, 512}) hashes &= Arrays.equals(Kem.sha3(bits, x, y), OwnKem.sha3(bits, x, y)) && Arrays.equals(Kem.sha3(bits, x), java.security.MessageDigest.getInstance("SHA3-" + bits).digest(x));
        }
        check(hashes, "and its SHA-3 the same as our own and as Java's, for every length up to 300");
        java.security.KeyPairGenerator g;
        try {
            g = java.security.KeyPairGenerator.getInstance("ML-KEM-1024");
        } catch (java.security.NoSuchAlgorithmException e) {
            if (System.getenv("CI") != null) throw e; // on GitHub this comparison is not optional
            System.out.println("  --  this Java has no ML-KEM to compare with (Java 24 does)");
            return;
        }
        java.security.KeyPair pair = g.generateKeyPair();
        byte[] x509 = pair.getPublic().getEncoded();
        int head = x509.length - Kem.PUBLIC;
        javax.crypto.KEM theirs = javax.crypto.KEM.getInstance("ML-KEM");
        boolean same = true;
        for (int i = 0; i < 50; i++) {
            byte[] seed = Keys.random(Kem.SEED), ours = x509.clone();
            System.arraycopy(Kem.publicKey(seed), 0, ours, head, Kem.PUBLIC);
            java.security.PublicKey pub = java.security.KeyFactory.getInstance("ML-KEM").generatePublic(new java.security.spec.X509EncodedKeySpec(ours));
            javax.crypto.KEM.Encapsulated e = theirs.newEncapsulator(pub).encapsulate();
            same &= Arrays.equals(e.key().getEncoded(), Kem.unwrap(seed, e.encapsulation()));
            byte[][] w = Kem.wrap(Arrays.copyOfRange(x509, head, x509.length), Keys.random(32));
            same &= Arrays.equals(theirs.newDecapsulator(pair.getPrivate()).decapsulate(w[1]).getEncoded(), w[0]);
        }
        check(same, "the ML-KEM-1024 of Lumbre agrees with Java's, both ways, 50 times");
    }

    /** Everybody hears everything, as on the air, except the share of pieces that get lost. */
    static void meet(double loss, Peers... all) {
        Random luck = new Random(7);
        long now = 0;
        for (int round = 0; round < 40; round++) {
            Deque<byte[]> air = new ArrayDeque<>();
            for (Peers a : all) for (Peers b : all) air.addAll(a.ask(b.me));
            while (!air.isEmpty()) {
                byte[] x = air.poll();
                now += 20;
                for (Peers p : all) if (luck.nextDouble() >= loss) air.addAll(p.hear(x, now));
            }
            now += 3000;
        }
    }

    static void peers() {
        Peers ana = new Peers(null), ben = new Peers(null), eva = new Peers(null);
        meet(.3, ana, ben, eva);
        check(ana.ready(ben.me) && ben.ready(ana.me) && eva.ready(ana.me) && ben.ready(eva.me), "three people agree on their keys while 30% of the pieces get lost");
        byte[] about = {1, 2, 3}, secret = "solo para ti".getBytes(), sealed = ana.crypt(true, ben.me, about, secret);
        check(Arrays.equals(ben.crypt(false, ana.me, about, sealed), secret), "the right person opens a private message");
        check(eva.crypt(false, ana.me, about, sealed) == null && eva.crypt(false, ben.me, about, sealed) == null, "another member of the family cannot");
        check(ben.crypt(false, ana.me, about, eva.crypt(true, ben.me, about, secret)) == null, "nor write in somebody else's name");
        check(ben.crypt(false, ana.me, new byte[]{1, 2, 4}, sealed) == null, "nor move it to another place");
        check(ana.code(ben.me).equals(ben.code(ana.me)) && !ana.code(ben.me).equals(ana.code(eva.me)), "both see the same numbers to compare");
        Peers again = new Peers(ana.changes());
        check(again.me == ana.me && Arrays.equals(again.crypt(false, ben.me, about, sealed), secret), "private keys survive a restart");
        check(ana.changes() == null, "and are saved only when something changes");
        byte[] junk = Keys.random(Packet.CHUNK);
        for (int i = 0; i < 2000; i++) {
            Keys.RANDOM.nextBytes(junk);
            junk[0] = (byte) (i % 5);
            junk[1] = (byte) (i % 8);
            for (int k = 10; k < 18; k++) junk[k] = 0;
            ben.hear(junk, i);
        }
        check(Arrays.equals(ben.crypt(false, ana.me, about, sealed), secret), "junk does not disturb them");
    }

    static void turns() throws Exception {
        for (int people = 2; people <= 12; people++) for (int a = 0; a < people; a++) for (int b = 0; b < people; b++) if (a != b)
            for (long from = 0; from < 40; from += 3) {
                boolean met = false; // whichever two are there, and whenever they begin
                for (long n = from; n < from + Math.max(9, people); n++) {
                    int one = Reach.turn(n, a, people, false), two = Reach.turn(n, b, people, false);
                    check((one == Reach.REST) == (two == Reach.REST), "they rest, and wake up, together");
                    check(one != Reach.OPEN || two != Reach.OPEN, "never two networks at once");
                    met |= one == Reach.OPEN && two == Reach.SEEK || two == Reach.OPEN && one == Reach.SEEK;
                }
                check(met, "any two find each other in one round");
            }
        int rest = 0;
        for (long n = 0; n < 9; n++) {
            if (Reach.turn(n, 0, 2, false) == Reach.REST) rest++;
            check(Reach.turn(n, 0, 2, true) != Reach.REST, "in a hurry nobody rests");
        }
        check(rest == 7, "between appointments the Wi-Fi sleeps");
        Keys k = Keys.create("example.org:8883", Keys.today(), 77);
        String[] here = k.direct(k.day), there = Keys.fromBytes(k.toBytes()).direct(k.day), later = k.direct(k.day + 1);
        check(Arrays.equals(here, there) && !here[0].equals(later[0]) && !here[1].equals(later[1]), "the same network in every phone, and another one each day");
        check(here[0].matches("DIRECT-[0-9a-f]{2}-[0-9a-f]{16}") && here[1].matches("[0-9a-f]{32}"), "as Android wants them");
        check(!here[1].contains(here[0].substring(10)), "the name says nothing about the password");
        Reach r = new Reach(0);
        check(!r.blue(Reach.DIRECT, 60_000, true), "direct Wi-Fi does without Bluetooth");
        r.meet(60_000);
        check(r.blue(Reach.DIRECT, 61_000, false), "except to let somebody in");
    }

    static void reach() {
        long t = 5_000_000, m = 60_000;
        Reach r = new Reach(t);
        r.link(true, t + 3000);
        check(!r.ask(Reach.ASK, t + 60_000, true) && !r.blue(Reach.AUTO, t + 60_000, false), "with coverage nobody asks, and Bluetooth stays off");
        t += 10 * m;
        r.link(false, t);
        check(!r.lost(t + 10_000) && !r.ask(Reach.ASK, t + 10_000, false), "a lift is not a loss of coverage");
        check(r.ask(Reach.ASK, t + 21_000, false) && !r.ask(Reach.ASK, t + 22_000, false), "one question when coverage is lost");
        check(!r.blue(Reach.ASK, t + 22_000, false), "no answer, no Bluetooth");
        check(r.ask(Reach.ASK, t + m, true) && !r.ask(Reach.ASK, t + 2 * m, true), "and one more when something is sent");
        r.once();
        check(r.blue(Reach.ASK, t + 2 * m, false) && !r.ask(Reach.ASK, t + 2 * m, true), "yes, this time");
        r.link(true, t + 5 * m);
        r.link(false, t + 6 * m);
        check(r.blue(Reach.ASK, t + 7 * m, false), "a moment of coverage does not end it");
        r.link(true, t + 8 * m);
        check(!r.blue(Reach.ASK, t + 11 * m, false), "real coverage does");
        r.link(false, t + 20 * m);
        check(!r.blue(Reach.ASK, t + 21 * m, false) && r.ask(Reach.ASK, t + 21 * m, false), "and the next time we ask again");
        check(r.blue(Reach.AUTO, t + 21 * m, false) && !r.blue(Reach.NEVER, t + 21 * m, true) && !r.ask(Reach.NEVER, t + 21 * m, true), "always, or never");
        r.link(true, t + 22 * m);
        check(r.blue(Reach.AUTO, t + 22 * m, false) && !r.blue(Reach.AUTO, t + 24 * m, false), "Bluetooth goes off by itself");
        check(r.blue(Reach.AUTO, t + 30 * m, true) && r.blue(Reach.AUTO, t + 31 * m, false) && !r.blue(Reach.AUTO, t + 33 * m, false), "but not while somebody hears the others only through us");
        check(r.peek(t + 40 * m, false) && !r.peek(t + 41 * m, true), "somebody is missing");
        check(r.blue(Reach.AUTO, t + 40 * m + 20_000, false) && !r.blue(Reach.AUTO, t + 41 * m, false) && r.blue(Reach.ALWAYS, t + 41 * m, false), "a short look for them");
        check(!r.peek(t + 90 * m, false) && r.peek(t + 90 * m, true) && !r.peek(t + 149 * m, false) && r.peek(t + 150 * m, false), "once an hour, or when the person opens Lumbre");
    }

    static void roads() {
        Roads r = new Roads();
        long t = 1_000_000_000L, m = 60_000;
        check(r.of(1, t) == 0 && r.heard(1, Roads.NET, t) && r.of(1, t) == Roads.NET && r.of(2, t) == 0, "one road, one phone");
        check(r.heard(1, Roads.BLUE, t + 200) && !r.heard(1, Roads.NET, t + 300) && r.of(1, t + 300) == Roads.NET + Roads.BLUE, "a second road shows at once, and only once");
        r.heard(1, Roads.NET, t + 12 * m);
        check(r.of(1, t + 12 * m) == Roads.NET + Roads.BLUE, "a slower road is given a moment");
        check(r.of(1, t + 13 * m) == Roads.NET, "and is gone if it brings nothing while the other does");
        r.heard(1, Roads.BLUE, t + 24 * m);
        check(r.of(1, t + 25 * m) == Roads.BLUE, "out of coverage, only Bluetooth is left");
        check(r.of(1, t + 55 * m) == 0, "after half an hour of silence we promise nothing");
    }

    static void gate() {
        Gate g = new Gate();
        byte[] s = Keys.random(16);
        boolean order = g.fresh(s, 5, 0) && g.fresh(s, 7, 0) && g.fresh(s, 6, 0) && g.fresh(s, 4, 0) && g.fresh(s, 200, 0);
        check(order, "late packets still get in");
        check(!g.fresh(s, 5, 0) && !g.fresh(s, 200, 0) && !g.fresh(s, 6, 0), "repeats do not");
        check(g.fresh(Keys.random(16), 5, 0), "streams are independent");
    }

    static void ear() throws Exception {
        Ear e = new Ear(null);
        for (int i : new int[]{1, 0, 2, 4, 5}) e.offer(i, new byte[]{(byte) i}); // 3 is lost
        e.over(6);
        String heard = "";
        for (byte[] c; (c = e.take()) != null; ) heard += c[0];
        check(heard.equals("01245"), "speech is put in order and a lost packet is skipped");
    }

    static void qr() throws Exception {
        byte[] invite = Keys.create("broker.hivemq.com:8883", Keys.today(), 77).toBytes();
        boolean[][] m = Qr.draw(invite);
        int s = 8, n = (Qr.N + 8) * s;
        byte[] img = new byte[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int u = x / s - 4, v = y / s - 4;
            img[y * n + x] = (byte) (u >= 0 && v >= 0 && u < Qr.N && v < Qr.N && m[v][u] ? 20 : 235);
        }
        check(Arrays.equals(invite, Qr.read(img, n, n, n)), "the QR reads back");
        byte[] turned = new byte[n * n];
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) turned[x * n + n - 1 - y] = img[y * n + x];
        check(Arrays.equals(invite, Qr.read(turned, n, n, n)), "also when turned sideways");
        Keys.RANDOM.nextBytes(img);
        check(Qr.read(img, n, n, n) == null, "noise is not a QR");
        byte[] full = Keys.random(84);
        Qr.draw(full);
    }

    static void pulses() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (Socket socket = new Socket() {
            @Override public OutputStream getOutputStream() { return bytes; }
        }) {
            Relay.Line line = new Relay.Line(socket);
            check(line.pulse(0) && line.pulse(1_000_000) && bytes.size() == 2, "two quick beats send just one ping");
            line.answered();
            check(line.pulse(2_000_000) && bytes.size() == 4, "a reply allows another ping");
            check(line.pulse(5_001_999_999L) && !line.pulse(5_002_000_000L), "only a full five seconds of silence expires a ping");
        }
        try (Socket broken = new Socket() {
            @Override public OutputStream getOutputStream() {
                return new OutputStream() {
                    @Override public void write(int b) throws IOException { throw new IOException("disconnected"); }
                };
            }
        }) {
            new Relay.Line(broken).pulse(0);
            check(broken.isClosed(), "a failed write closes the socket that supplied the stream");
        }
    }

    static void relay() throws Exception {
        pulses();
        Broker b = new Broker();
        String at = "127.0.0.1:1883";
        Keys k = Keys.create(at, Keys.today(), 77);
        String topic = k.topic(Keys.today());
        BlockingQueue<byte[]> anna = new LinkedBlockingQueue<>(), ben = new LinkedBlockingQueue<>();
        Semaphore up = new Semaphore(0);
        Relay r1 = new Relay(at, () -> List.of(topic, "l/other"), anna::add, ok -> { if (ok) up.release(); });
        Relay r2 = new Relay(at, () -> List.of(topic), ben::add, ok -> { if (ok) up.release(); });
        check(up.tryAcquire(2, 5, TimeUnit.SECONDS), "two phones reach the relay");
        // This subscriber always fails on write, independent of TCP close timing.
        try (Socket gone = new Socket()) {
            b.subs.put(gone, Set.of("m/gone"));
            r1.send("m/gone", new byte[]{1});
            r1.send(topic, new byte[]{2});
            check(Arrays.equals(ben.poll(3, TimeUnit.SECONDS), new byte[]{2})
                    && gone.isClosed() && !b.subs.containsKey(gone), "one departing subscriber leaves the publisher connected");
        }
        long t0 = System.nanoTime();
        byte[] s = Keys.random(16);
        for (int i = 0; i < 100; i++) r1.send(topic, k.seal(packet(1, System.currentTimeMillis()), s, i));
        int got = 0;
        for (byte[] x; got < 100 && (x = ben.poll(3, TimeUnit.SECONDS)) != null; got++)
            if (k.open(x, System.currentTimeMillis()).seq != got) throw new AssertionError("order");
        check(got == 100, "ten seconds of speech crosses, in order, in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        b.dropAll();
        check(up.tryAcquire(2, 10, TimeUnit.SECONDS), "both reconnect after the relay hangs up");
        r2.beat(); Thread.sleep(200); r2.beat(); Thread.sleep(200);
        check(up.availablePermits() == 0, "answered pulses keep the line open");
        b.mute = true;
        long pingAt = System.nanoTime();
        r2.beat(pingAt);
        r2.beat(pingAt + 1_000_000);
        r2.beat(pingAt + 5_000_000_000L);
        check(up.tryAcquire(5, TimeUnit.SECONDS), "an unanswered pulse starts a new line");
        b.mute = false;
        r2.follow("m/film", true);
        Thread.sleep(200);
        Packet big = packet(Packet.PIECE, System.currentTimeMillis());
        big.audio = Keys.random(Packet.BIG);
        r1.send("m/film", k.seal(big, Keys.random(16), 0));
        byte[] film = ben.poll(3, TimeUnit.SECONDS);
        check(film != null && Arrays.equals(k.open(film, System.currentTimeMillis()).audio, big.audio), "a large piece crosses on its own topic");
        r2.follow("m/film", false);
        Thread.sleep(200);
        r1.send("m/film", k.seal(big, Keys.random(16), 1));
        check(ben.poll(500, TimeUnit.MILLISECONDS) == null && up.availablePermits() == 0, "and only while somebody wants it");
        List<String> wanted = Collections.synchronizedList(new ArrayList<>(List.of(topic)));
        BlockingQueue<byte[]> eva = new LinkedBlockingQueue<>();
        Semaphore on = new Semaphore(0);
        Relay[] r3 = {null};
        int[] asked = {0};
        r3[0] = new Relay(at, () -> {
            List<String> now = new ArrayList<>(wanted);
            if (asked[0]++ == 0) wanted.add("m/late"); // somebody wants a photo right after the list was read
            return now;
        }, eva::add, ok -> { if (ok) on.release(); });
        on.tryAcquire(5, TimeUnit.SECONDS);
        Thread.sleep(200);
        r1.send("m/late", k.seal(big, Keys.random(16), 2));
        check(eva.poll(3, TimeUnit.SECONDS) != null, "a topic wanted while still connecting is not forgotten");
        r3[0].close();
        int calls = b.calls;
        int lines = b.calls;
        r1.send(topic, new byte[3000]); // somebody else on the server, with something no phone of ours sends
        r1.send(topic, new byte[]{9});
        byte[] after = ben.poll(3, TimeUnit.SECONDS);
        Thread.sleep(1000);
        check(Arrays.equals(after, new byte[]{9}) && b.calls == lines && up.availablePermits() == 0, "something too large is let go by, and the line stays open");
        r2.network(false);
        r2.beat(); r2.hurry(); Thread.sleep(2500); r2.beat();
        check(b.calls == calls, "without a network the phone does not even try");
        r2.network(true);
        check(up.tryAcquire(5, TimeUnit.SECONDS), "and connects at once when there is one");
        r1.close(); r2.close();
        b.server.close();
    }

    static void lan() throws Exception {
        byte[] us = {(byte) 192, (byte) 168, 1, 20};
        check(Lan.same(us, new byte[]{(byte) 192, (byte) 168, 1, 77}, 24) && !Lan.same(us, new byte[]{(byte) 192, (byte) 168, 2, 20}, 24) && !Lan.same(us, new byte[16], 24), "who is on this Wi-Fi");
        String any = null;
        for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces()))
            if (n.isUp() && n.supportsMulticast()) any = n.getName();
        if (any == null) { System.out.println("  --  no multicast here, Wi-Fi path skipped"); return; }
        BlockingQueue<byte[]> in = new LinkedBlockingQueue<>();
        Lan one = new Lan(any, x -> { }), two = null;
        one.close();
        one = new Lan(any, in::add);
        one.send(new byte[]{1, 2, 3});
        byte[] x = in.poll(2, TimeUnit.SECONDS);
        if (x == null) System.out.println("  --  multicast is filtered here, Wi-Fi path not proven");
        else check(Arrays.equals(x, new byte[]{1, 2, 3}), "the Wi-Fi path delivers");
        one.close();
    }
}
