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
        crypto(); kem(); peers(); notes(); gate(); ear(); qr(); relay(); lan();
        System.out.println(passed + " checks passed");
    }

    static void crypto() {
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
        check(friend.guardian == 77 && friend.from(today + 3).guardian == 77, "the QR says who guards the updates");
        String longest = "a".repeat(30) + ":12345";
        check(longest.matches(Keys.RELAY) && !("a" + longest).matches(Keys.RELAY) && Keys.create(longest, today, -1).toBytes().length == Qr.MAX, "the longest relay just fits in the QR");
        String h = "0123456789abcdef".repeat(4);
        check(Approval.parse(new Approval(12, h).toString()).hash.equals(h) && Approval.parse("lumbre-update 12 " + h + "0") == null && Approval.parse("lumbre-update 0 " + h) == null && Approval.parse(null) == null, "an approval names one version and its exact bytes");
        check(Keys.fromBytes("https://example.com/some/other/qr/code/that/is/long".getBytes()) == null, "a foreign QR is refused");
    }

    /** Compares our ML-KEM with Java's own, in both directions. Needs Java 24 or newer. */
    static void kem() throws Exception {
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
        check(same, "our ML-KEM-1024 agrees with Java's own, both ways, 50 times");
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

        Note n = note("", 5);
        n.author = ana.me;
        n.to = ben.me;
        n.sealed = ana.crypt(true, ben.me, n.about(), Arrays.copyOf("te quiero ❤".getBytes(java.nio.charset.StandardCharsets.UTF_8), Note.PRIVATE));
        Note m = Note.unpack(n.pack());
        check(m.to == ben.me && m.text.isEmpty() && Note.clean(ben.crypt(false, m.author, m.about(), m.sealed)).equals("te quiero ❤"), "a private note crosses other phones sealed");
    }

    static Note note(String text, long time) {
        Note n = new Note();
        n.id = Keys.RANDOM.nextLong(); n.author = 42; n.time = time; n.name = "Luna"; n.text = text;
        return n;
    }

    static void notes() {
        long now = System.currentTimeMillis();
        Note n = Note.unpack(note("Estoy bien 👨‍👩‍👧\nen casa", now).pack());
        check(n.text.equals("Estoy bien 👨‍👩‍👧\nen casa") && n.name.equals("Luna"), "a written message survives packing");
        String big = String.join(" ", Collections.nCopies(200, "árbol"));
        List<String> cut = Note.split(big, Note.TEXT);
        check(cut.size() > 3 && String.join(" ", cut).equals(big) && cut.stream().allMatch(x -> x.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= Note.TEXT), "a long text is split and nothing is lost");
        check(Note.split("x".repeat(600), Note.PRIVATE).size() == 3 && Note.split("  ", 9).isEmpty(), "also without spaces");

        // Ana writes. Ben walks between Ana and Carla, who never meet.
        Notes ana = new Notes(), ben = new Notes(), carla = new Notes();
        for (int i = 0; i < 5; i++) ana.add(note("a" + i, now - i * 1000), now);
        carla.add(note("c", now), now);
        for (Notes[] pair : new Notes[][]{{ana, ben}, {ben, carla}, {carla, ben}, {ben, ana}})
            for (Note x : pair[0].missing(pair[1].list(now), now)) pair[1].add(Note.unpack(x.pack()), now);
        check(ana.all().size() == 6 && carla.all().size() == 6, "messages are carried between phones that never meet");
        check(ana.missing(carla.list(now), now).isEmpty(), "then nothing more is sent");
        check(ana.reached(carla.list(now), 7) && !ana.reached(carla.list(now), 7) && ana.all().get(0).reached.contains(7L), "the writer learns who has it");
        for (int i = 0; i < 400; i++) ana.add(note("n" + i, now - 400 + i), now);
        check(ana.all().size() == 300 && ben.missing(ana.list(now), now).isEmpty(), "a full list does not cause old messages to be resent");
        check(!ana.add(note("old", now - 8 * Keys.DAY), now) && !ana.add(note("future", now + Keys.DAY), now), "messages with absurd dates are refused");
        Notes copy = new Notes();
        copy.fromBytes(ana.toBytes());
        check(copy.all().size() == 300 && Arrays.equals(copy.toBytes(), ana.toBytes()), "messages survive a restart");
        int d = Keys.today();
        Keys k = Keys.create("a.b:1", d, 77);
        check(k.beacon(d).equals(Keys.fromBytes(k.toBytes()).beacon(d)) && !k.beacon(d).equals(k.beacon(d + 1)), "the Bluetooth name is shared and changes daily");
        Packet p = packet(Packet.NOTE, now);
        p.offline = true;
        Packet q = Packet.unpack(p.pack());
        check(q.offline && q.type == Packet.NOTE, "a phone without internet can ask others to pass it on");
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
        Ear e = new Ear(1, 0);
        for (int i : new int[]{1, 0, 2, 4, 5}) e.offer(i, new byte[]{(byte) i}); // 3 is lost
        e.over(6);
        String heard = "";
        for (byte[] c; (c = e.take()) != null; ) heard += c[0];
        check(heard.equals("01245"), "speech is put in order and a lost packet is skipped");
        e.rewind();
        heard = "";
        for (byte[] c; (c = e.take()) != null; ) heard += c[0];
        check(heard.equals("01245"), "a message can be replayed");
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

    static void relay() throws Exception {
        Broker b = new Broker();
        String at = "127.0.0.1:1883";
        Keys k = Keys.create(at, Keys.today(), 77);
        String topic = k.topic(Keys.today());
        BlockingQueue<byte[]> anna = new LinkedBlockingQueue<>(), ben = new LinkedBlockingQueue<>();
        Semaphore up = new Semaphore(0);
        Relay r1 = new Relay(at, () -> List.of(topic, "l/other"), anna::add, ok -> { if (ok) up.release(); });
        Relay r2 = new Relay(at, () -> List.of(topic), ben::add, ok -> { if (ok) up.release(); });
        check(up.tryAcquire(2, 5, TimeUnit.SECONDS), "two phones reach the relay");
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
        r2.beat(); Thread.sleep(100); b.mute = false; r2.beat();
        check(up.tryAcquire(5, TimeUnit.SECONDS), "an unanswered pulse starts a new line");
        r1.close(); r2.close();
        b.server.close();
    }

    static void lan() throws Exception {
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

    /** Just enough of an MQTT 3.1.1 server for the test. */
    static final class Broker {
        final ServerSocket server = new ServerSocket(1883, 9, InetAddress.getLoopbackAddress());
        final Map<Socket, Set<String>> subs = new ConcurrentHashMap<>();
        volatile boolean mute;

        Broker() throws IOException {
            new Thread(() -> {
                while (!server.isClosed()) try { Socket s = server.accept(); new Thread(() -> serve(s)).start(); } catch (IOException e) { return; }
            }).start();
        }

        void dropAll() throws IOException { for (Socket s : subs.keySet()) s.close(); }

        void serve(Socket s) {
            subs.put(s, ConcurrentHashMap.newKeySet());
            try {
                DataInputStream in = new DataInputStream(s.getInputStream());
                while (true) {
                    int type = in.readUnsignedByte(), size = 0, mul = 1, b;
                    do { b = in.readUnsignedByte(); size += (b & 127) * mul; mul *= 128; } while (b > 127);
                    byte[] d = new byte[size];
                    in.readFully(d);
                    DataInputStream v = new DataInputStream(new ByteArrayInputStream(d));
                    if (type == 0x10) {
                        if (!v.readUTF().equals("MQTT") || v.read() != 4 || v.read() != 2 || v.readShort() != 1800 || v.readUTF().length() != 20 || v.available() != 0) throw new IOException("bad connect");
                        reply(s, 0x20, 2, 0, 0);
                    } else if (type == 0x82) {
                        int id = v.readShort(), n = 0;
                        while (v.available() > 0) { subs.get(s).add(v.readUTF()); if (v.read() != 0) throw new IOException("qos"); n++; }
                        int[] ack = new int[3 + n]; ack[0] = 2 + n; ack[2] = id;
                        reply(s, 0x90, ack);
                    } else if (type == 0xC0) { if (!mute) reply(s, 0xD0, 0); }
                    else if (type == 0x30) {
                        String t = v.readUTF();
                        for (Map.Entry<Socket, Set<String>> e : subs.entrySet()) if (e.getValue().contains(t)) {
                            ByteArrayOutputStream o = new ByteArrayOutputStream();
                            o.write(type); int n = size; do { o.write(n > 127 ? n & 127 | 128 : n); n >>= 7; } while (n > 0);
                            o.write(d);
                            synchronized (e.getKey()) { e.getKey().getOutputStream().write(o.toByteArray()); }
                        }
                    } else throw new IOException("type " + type);
                }
            } catch (IOException e) { if (String.valueOf(e.getMessage()).startsWith("bad")) e.printStackTrace(); }
            finally { subs.remove(s); }
        }

        static void reply(Socket s, int type, int... rest) throws IOException {
            byte[] b = new byte[rest.length + 1]; b[0] = (byte) type;
            for (int i = 0; i < rest.length; i++) b[i + 1] = (byte) rest[i];
            synchronized (s) { s.getOutputStream().write(b); }
        }
    }
}
