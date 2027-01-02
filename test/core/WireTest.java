package app.lumbre;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.util.*;

/** Whole calls between two phones made of nothing: the ringing, the keys, the roads and the sound that arrives. */
final class WireTest {
    private static final Random luck = TribeTest.luck;

    private static void check(boolean ok, String what) { CoreTest.check(ok, what); }

    /** The time, and whatever lies between the phones. */
    private static final class Air {
        long now = 1_000_000, order;
        final PriorityQueue<Object[]> plans = new PriorityQueue<>((a, b) -> (long) a[0] != (long) b[0] ? Long.compare((long) a[0], (long) b[0]) : Long.compare((long) a[1], (long) b[1]));
        final List<Phone> phones = new ArrayList<>();
        double lossRelay, lossStraight;
        int slowRelay = 80, slowStraight = 10, shakes = 30;
        boolean relay = true, straight = true;
        final Set<String> oneWay = new HashSet<>(); // from these addresses nothing gets through
        final List<byte[]> seen = new ArrayList<>(); // by whoever listens to the relay
        byte[] last; // and the last one of Ana
        byte[] near; // and the last one that went straight from Ana
        int relayed, direct, follows;

        void at(long ms, Runnable what) { plans.add(new Object[]{now + ms, order++, what}); }

        void pass(long ms) {
            long end = now + ms;
            while (!plans.isEmpty() && (long) plans.peek()[0] <= end) {
                Object[] p = plans.poll();
                now = (long) p[0];
                ((Runnable) p[2]).run();
            }
            now = end;
        }
    }

    private static InetSocketAddress at(int a, int port) {
        try {
            return new InetSocketAddress(InetAddress.getByAddress(new byte[]{10, 0, 0, (byte) a}), port);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static final class Phone implements Switchboard.World {
        final Air air;
        final long id;
        InetSocketAddress place;
        final Set<String> topics = new HashSet<>();
        final Switchboard board = new Switchboard(this);
        boolean capture, play, runs, relays = true;
        String secret = "ours";
        // what has been heard
        int good, gaps, wrong;
        long worst, late, last = -1;
        final List<Long> lates = new ArrayList<>();
        int said;

        Phone(Air air, long id) {
            this.air = air;
            this.id = id;
            place = at((int) id, 4000 + (int) id);
            air.phones.add(this);
        }

        Peer peer() { return new Peer(1, id); }

        @Override public long now() { return air.now + id * 1_000_000_000L; }

        @Override public void later(long ms, Runnable what) { air.at(ms, what); }

        @Override public long me(int tribe) { return id; }

        @Override public void live(Peer to, byte[] body) {
            if (luck.nextDouble() < air.lossRelay || !air.relay) return;
            air.at(air.slowRelay + luck.nextInt(air.shakes), () -> { for (Phone p : air.phones) if (p.id == to.device) p.board.hear(peer(), body); });
        }

        @Override public byte[] secret(Peer with, byte[] about) { return Keys.hmac(secret.getBytes(), about); }

        @Override public boolean relays() { return relays; }

        @Override public void follow(int tribe, String topic, boolean yes) { if (yes) air.follows++; if (yes) topics.add(topic); else topics.remove(topic); }

        @Override public void relay(int tribe, String topic, byte[] packet) {
            air.relayed++;
            air.seen.add(packet);
            if (id == 1) air.last = packet;
            if (luck.nextDouble() < air.lossRelay || !air.relay) return;
            air.at(air.slowRelay + luck.nextInt(air.shakes), () -> { for (Phone p : air.phones) if (p != this && p.topics.contains(topic)) p.hear(packet, null); });
        }

        @Override public void straight(byte[] packet, InetSocketAddress to) {
            air.direct++;
            if (id == 1) air.near = packet;
            if (luck.nextDouble() < air.lossStraight || !air.straight || air.oneWay.contains(place.toString())) return;
            InetSocketAddress from = place;
            air.at(air.slowStraight + luck.nextInt(air.shakes), () -> { for (Phone p : air.phones) if (p != this && p.place.equals(to)) p.hear(packet, from); });
        }

        void hear(byte[] packet, InetSocketAddress from) { Wire w = board.getWire(); if (w != null) w.hear(packet, from); }

        @Override public List<InetSocketAddress> places() { return Collections.singletonList(place); }

        @Override public void sound(long number, boolean capture, boolean play) { this.capture = capture; this.play = play; }

        @Override public void changed() { if (!runs) { runs = true; air.at(0, this::step); } }

        @Override public void missed(Call c) { }

        Call call() { return board.getCalls().getNow(); }

        long number() { return call().number; }

        boolean talks() { return call() != null && call().getState() == Call.State.TALKING; }

        /** What the sound of Android will do: every 20 ms one frame out and one in, as long as the call is open. */
        void step() {
            Call c = call();
            boolean open = c != null && (c.getState() == Call.State.TALKING || c.getState() == Call.State.RECONNECTING);
            Wire w = board.getWire();
            if (open && w != null) {
                byte[] f = new byte[Wire.FRAME];
                if (board.getCalls().may(c.number)) ByteBuffer.wrap(f).put((byte) id).putLong(air.now).putInt(said);
                said++;
                w.say(f);
                byte[] x = w.getSound().take();
                if (x == null) gaps++;
                else if (x[0] != 0) {
                    ByteBuffer b = ByteBuffer.wrap(x);
                    if (b.get() == id) wrong++;
                    long age = air.now - b.getLong(), n = b.getInt();
                    if (n <= last) wrong++;
                    last = n;
                    good++;
                    late += age;
                    worst = Math.max(worst, age);
                    lates.add(age);
                }
            }
            if (c == null || c.getState() == Call.State.ENDED) runs = false;
            else air.at(20, this::step);
        }

        void afresh() { good = gaps = wrong = 0; worst = late = 0; lates.clear(); }

        long usual() { Collections.sort(lates); return lates.isEmpty() ? 9999 : lates.get(lates.size() / 2); }
    }

    private static Phone[] two() { Air a = new Air(); return new Phone[]{new Phone(a, 1), new Phone(a, 2)}; }

    private static void talk(Phone ana, Phone ben) {
        ana.board.getCalls().call(ben.peer());
        for (int i = 0; i < 80 && (ben.call() == null || ben.call().getState() != Call.State.RINGING); i++) ana.air.pass(500);
        if (ben.call() == null) return; // on a bad line, one of many hundreds
        ben.air.pass(2000);
        ben.board.getCalls().answer(ben.number());
        for (int i = 0; i < 40 && !(ana.talks() && ben.talks()); i++) ana.air.pass(500);
    }

    static void run() throws Exception {
        waits();
        ordinary();
        roads();
        bad();
        hearth();
    }

    /** The place where sound waits. */
    private static void waits() {
        for (int shake : new int[]{0, 40, 200}) for (double loss : new double[]{0, .1, .3}) {
            Heard h = new Heard();
            TreeMap<Integer, List<Integer>> come = new TreeMap<>();
            for (int n = 0; n < 3000; n++) if (luck.nextDouble() >= loss) come.computeIfAbsent(n * 20 + luck.nextInt(shake + 1), k -> new ArrayList<>()).add(n);
            int good = 0, last = -1, back = 0;
            long wait = 0;
            for (int t = 0; t < 3000 * 20; t += 20) {
                while (!come.isEmpty() && come.firstKey() <= t) for (int n : come.pollFirstEntry().getValue()) {
                    List<byte[]> some = new ArrayList<>();
                    for (int k = Math.max(0, n - 4); k <= n; k++) some.add(ByteBuffer.allocate(61).putInt(k).array());
                    h.put(n, some);
                }
                byte[] x = h.take();
                if (x == null) continue;
                int n = ByteBuffer.wrap(x).getInt();
                if (n <= last) back++;
                last = n;
                good++;
                wait += t - n * 20;
            }
            check(back == 0 && good > (shake > 100 ? 2700 : 2900) && wait / good <= shake + 90, "20 ms frames that come up to " + shake + " ms late, " + (int) (100 * loss) + "% lost: "
                + good / 30 + "% is heard, in order, " + wait / good + " ms after it was said");
        }
    }

    private static void ordinary() {
        Phone[] p = two();
        Phone ana = p[0], ben = p[1];
        Air air = ana.air;
        ana.relays = false;
        talk(ana, ben);
        check(ana.talks() && ben.talks() && ana.board.getWire().getTopic().equals(ben.board.getWire().getTopic()), "Ana calls, Ben answers, both have the keys and talk");
        air.pass(5000);
        check(ana.board.getWire().straight() && ben.board.getWire().straight(), "on one Wi-Fi the sound goes straight");
        ana.afresh(); ben.afresh();
        air.pass(20_000);
        check(air.relayed == 0, "and nothing of it has gone through the relay since the beginning");
        check(ana.wrong + ben.wrong == 0 && ana.good > 985 && ben.good > 985 && ana.usual() <= 80 && ben.usual() <= 80, "both hear all of it, " + ana.usual() + " and " + ben.usual() + " ms after it was said");
        air.lossStraight = .1;
        ana.afresh();
        air.pass(20_000);
        check(ana.good > 980 && ana.wrong == 0, "one packet of ten lost, and nothing is missing: " + ana.good + " of 1000");
        air.lossStraight = 0;

        byte[] old = air.near;
        air.pass(1000);
        for (int i = 0; i < 2000; i++) air.at(i, () -> ben.board.getWire().hear(old, at(66, 6))); // somebody on the same Wi-Fi repeats it from his own address
        ana.afresh();
        air.pass(2000);
        check(ana.good >= 98, "and who repeats an old packet does not draw the sound to himself");

        ana.board.getCalls().mute(ana.number(), true);
        air.pass(1000);
        ben.afresh();
        int size = air.direct;
        air.pass(5000);
        check(ben.good == 0 && air.direct - size >= 498, "with the microphone closed Ben hears nothing, and from outside it looks the same");
        ana.board.getCalls().mute(ana.number(), false);
        air.pass(1000);
        check(ben.good > 20, "and then again");
        Wire late = ana.board.getWire();
        size = air.direct + air.relayed;
        ana.board.getCalls().end(ana.number());
        for (int i = 0; i < 10; i++) late.say(new byte[Wire.FRAME]); // a frame that was on its way, before anybody has cleaned up
        check(air.direct + air.relayed == size, "what comes from the microphone after the end goes nowhere");
        air.pass(1000);
        check(ben.call().getState() == Call.State.ENDED && ana.board.getWire() == null && ben.board.getWire() == null && ana.topics.isEmpty() && ben.topics.isEmpty(), "Ana hangs up: both are free, and nobody listens there any more");
        size = air.direct + air.relayed;
        for (int i = 0; i < 10; i++) late.say(new byte[Wire.FRAME]); // Android may stop the microphone a moment later
        air.pass(5000);
        check(air.direct + air.relayed == size, "no packet goes out after the end");
    }

    private static void roads() {
        Phone[] p = two();
        Phone ana = p[0], ben = p[1];
        Air air = ana.air;
        air.straight = false; // mobile data on both sides
        talk(ana, ben);
        air.pass(5000);
        ana.afresh(); ben.afresh();
        int before = air.relayed;
        air.pass(20_000);
        int each = (air.relayed - before) / 2;
        check(ana.good > 980 && ben.good > 980 && ana.wrong + ben.wrong == 0 && ana.usual() < 330, "with no straight way it goes through the relay, " + ana.usual() + " ms after it was said");
        check(each >= 198 && each <= 202, "ten packets a second and no more: " + each / 20);
        Set<Integer> sizes = new HashSet<>();
        for (byte[] x : air.seen) sizes.add(x.length);
        check(sizes.size() == 1, "all of the same size");

        air.straight = true;
        air.pass(7000);
        check(ana.board.getWire().straight() && ben.board.getWire().straight(), "as soon as there is a straight way, it is used");
        ben.place = at(9, 7000); // from Wi-Fi to mobile data
        ben.board.getWire().moved();
        ana.afresh(); ben.afresh();
        air.pass(6000);
        check(ana.board.getWire().straight() && ana.good > 240 && ben.good > 240 && ana.talks() && ben.talks(), "Ben changes his address while he talks, and they go on: " + ana.good + " and " + ben.good + " of 300");
        air.oneWay.add(ana.place.toString());
        ana.afresh(); ben.afresh();
        air.pass(6000);
        check(!ana.board.getWire().straight() && !ben.board.getWire().straight() && ana.good > 240 && ben.good > 240, "a way that works in one direction only is not used: " + ana.good + " and " + ben.good + " of 300");
        air.oneWay.clear();

        air.relay = air.straight = false;
        air.pass(8000);
        check(ana.call().getState() == Call.State.RECONNECTING && ben.call().getState() == Call.State.RECONNECTING, "without any way both know it");
        air.relay = true;
        air.pass(3000);
        ana.afresh();
        air.pass(3000);
        check(ana.talks() && ben.talks() && ana.good > 130, "and when it comes back they go on");

        // One that the relay had kept back comes while there is no way: it is the newest of all, and still proves nothing
        air.relay = false;
        air.pass(300);
        byte[] kept = air.last;
        air.pass(8000);
        check(ben.call().getState() == Call.State.RECONNECTING, "gone again");
        ben.hear(kept, null);
        air.pass(100);
        check(ben.call().getState() == Call.State.RECONNECTING && !ben.capture && !ben.board.getCalls().may(ben.number()), "what comes late opens no microphone");
        air.pass(50_000);
        check(ana.call().getState() == Call.State.ENDED && ben.call().getState() == Call.State.ENDED, "if it does not, the call ends on both sides");

        for (int who = 0; who < 2; who++) {
            p = two();
            p[who].relays = false;
            p[0].air.straight = false;
            talk(p[0], p[1]);
            p[0].air.pass(60_000);
            check(p[0].air.relayed == 0 && !p[0].talks() && !p[1].talks(), "if one of them has not allowed the relay, nothing goes there, and the call ends");
        }

        int worked = 0;
        for (int i = 0; i < 20; i++) {
            p = two();
            p[0].air.lossRelay = .2;
            p[0].air.straight = i % 2 == 0;
            talk(p[0], p[1]);
            if (p[0].talks() && p[1].talks()) worked++;
        }
        check(worked >= 19, "one of five messages lost, and the calls come about all the same: " + worked + " of 20");
    }

    private static void bad() {
        Phone[] p = two();
        Phone ana = p[0], ben = p[1];
        Air air = ana.air;
        air.straight = false;
        talk(ana, ben);
        air.pass(2000);
        Wire w = ben.board.getWire();
        boolean strong = true;
        byte[] one = air.seen.get(air.seen.size() - 1);
        for (int i = 0; i < 2000; i++) {
            byte[] x = one.clone();
            x[luck.nextInt(x.length)] ^= 1 << luck.nextInt(8);
            strong &= !w.hear(x, null) && !w.hear(x, at(66, 6));
        }
        check(strong, "whoever changes one bit of the sound is not heard");
        check(!w.hear(one, at(66, 6)) && !w.straight(), "what went through the relay does not count as straight");
        Set<String> all = new HashSet<>();
        for (byte[] x : air.seen) all.add(Arrays.toString(Arrays.copyOfRange(x, 4, x.length)));
        check(all.size() == air.seen.size(), "the same silence never looks the same twice");
        ana.board.getCalls().end(ana.number());

        p = two();
        p[1].secret = "another";
        talk(p[0], p[1]);
        p[0].air.pass(5000);
        check(!p[0].talks() && !p[1].talks() && p[0].said + p[1].said == 0, "without the key of the two there is no call, and no sound");

        p = two();
        Phone c = p[0], d = p[1];
        for (int i = 0; i < 3000; i++) { // somebody of the tribe with a changed Lumbre
            byte[] junk = new byte[Hearth.LIVE];
            luck.nextBytes(junk);
            junk[0] = (byte) luck.nextInt(9);
            if (c.call() != null && luck.nextBoolean()) ByteBuffer.wrap(junk).put(2, (byte) 0).putLong(2, c.call().number);
            if (i % 500 == 0) c.board.getCalls().call(d.peer());
            junk[18] = (byte) luck.nextInt(5);
            c.board.hear(d.peer(), junk);
            c.air.pass(luck.nextInt(20));
        }
        check(c.said == 0, "nonsense from one of the tribe opens no microphone");
    }

    /** How the messages travel: sealed for one phone, and nobody keeps them. */
    private static void hearth() throws Exception {
        TribeTest.air.clear();
        TribeTest.plans.clear();
        double before = TribeTest.loss;
        TribeTest.Phone ana = new TribeTest.Phone("Ana", null, 0), ben = TribeTest.join(ana, "Ben", 1, 0), eva = TribeTest.join(ana, "Eva", 2, 0);
        TribeTest.pass(600_000);
        TribeTest.loss = 0;
        byte[] body = Keys.random(Hearth.LIVE);
        ana.h.live(ben.h.peers.me, body);
        TribeTest.pass(1000);
        String said = "live " + ana.h.peers.me + " " + Arrays.toString(body);
        check(live(ben).equals(Collections.singletonList(said)) && live(eva).isEmpty() && live(ana).isEmpty(), "a message for now reaches one phone of the tribe and no other");
        ben.on = false;
        ana.h.live(ben.h.peers.me, body);
        TribeTest.pass(1000);
        ben.on = true;
        ben.h.hello();
        TribeTest.pass(600_000);
        check(live(ben).size() == 1, "and if it is off at that moment, it never does");
        ana.h.live(77, body); // nobody
        ana.h.expel(ben.h.me);
        TribeTest.pass(600_000);
        ben.h.live(ana.h.peers.me, body);
        TribeTest.pass(1000);
        check(live(ana).isEmpty(), "who was removed from the tribe no longer reaches anybody");
        TribeTest.loss = before;
    }

    private static List<String> live(TribeTest.Phone p) {
        List<String> all = new ArrayList<>(p.news);
        all.removeIf(x -> !x.startsWith("live "));
        return all;
    }
}
