package app.lumbre;

import java.util.*;

import static app.lumbre.CoreTest.check;

/** Phones that call each other over a line made of nothing: it loses, repeats and delays what it likes. */
final class CallsTest {
    private static final long SEED = Long.getLong("calls", System.nanoTime());
    private static final Random luck = new Random(SEED);

    private static final class Line {
        long now = 1_000_000, order;
        double loss, twice;
        long slow = 50;
        final List<Phone> phones = new ArrayList<>();
        final PriorityQueue<Object[]> plans = new PriorityQueue<>((a, b) -> (long) a[0] != (long) b[0] ? Long.compare((long) a[0], (long) b[0]) : Long.compare((long) a[1], (long) b[1]));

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

    /** One of its people touches the screen only through "call" and "answer": those taps are written down, and the microphone is held against them. */
    private static final class Phone implements Calls.World {
        final Line line;
        final long id;
        Calls calls;
        boolean on = true;
        Calls.Kind stop; // these do not leave
        int life;
        final Set<Long> taps = new HashSet<>(), ended = new HashSet<>();
        final List<Object[]> sent = new ArrayList<>();
        final List<String> missed = new ArrayList<>();
        boolean capture, play;
        long number;

        Phone(Line line, long id) {
            this.line = line;
            this.id = id;
            line.phones.add(this);
            begin();
        }

        /** Android has closed Lumbre, and it begins again. It remembers nothing. */
        void begin() {
            life++;
            capture = play = false;
            calls = new Calls(t -> id, this);
        }

        Peer peer(int tribe) { return new Peer(tribe, id); }

        @Override public long now() { return line.now + id * 1_000_000_000L; } // each has its own clock

        @Override public void later(long ms, Runnable what) { int mine = life; line.at(ms, () -> { if (life == mine) what.run(); }); }

        @Override public long random() { return luck.nextLong(); }

        @Override public void send(Peer to, Calls.Kind kind, long number, long mark, Call.Why why) {
            sent.add(new Object[]{to, kind, number, mark, why});
            if (kind == stop) return;
            for (int n = 0; n < (luck.nextDouble() < line.twice ? 2 : 1); n++) if (luck.nextDouble() >= line.loss)
                line.at(line.slow + luck.nextInt(30) + (luck.nextDouble() < line.twice ? luck.nextInt(8000) : 0), () -> deliver(to, kind, number, mark, why));
        }

        void deliver(Peer to, Calls.Kind kind, long number, long mark, Call.Why why) {
            for (Phone p : line.phones) if (p.id == to.device && p.on) p.calls.hear(new Peer(to.tribe, id), kind, number, mark, why);
            look(line);
        }

        @Override public void sound(long number, boolean capture, boolean play) {
            this.number = number;
            this.capture = capture;
            this.play = play;
        }

        @Override public void changed() {
            Call c = calls.getNow();
            if (c == null) return;
            if (c.getState() == Call.State.ENDED) ended.add(c.number);
            else if (ended.contains(c.number)) throw new AssertionError("a call came back after its end");
        }

        @Override public void missed(Call c) { missed.add(c.peer.device + " " + c.getWhy()); }

        Call call(Phone other, int tribe) {
            Call c = calls.call(other.peer(tribe));
            if (c != null) taps.add(c.number);
            return c;
        }

        boolean answer() {
            Call c = calls.getNow();
            if (c == null || !calls.answer(c.number)) return false;
            taps.add(c.number);
            return true;
        }

        void end() { if (calls.getNow() != null) calls.end(calls.getNow().number); }

        void line(boolean up) { if (calls.getNow() != null) calls.line(calls.getNow().number, up); }

        Call.State state() { return calls.getNow() == null ? null : calls.getNow().getState(); }

        Call.Why why() { return calls.getNow() == null ? null : calls.getNow().getWhy(); }

        boolean rings() { return state() == Call.State.RINGING && !calls.getNow().mine; }

        boolean may() { return calls.may(number); }
    }

    /** What must be true at any moment. */
    private static void look(Line l) {
        for (Phone p : l.phones) {
            Call c = p.calls.getNow();
            if (p.capture && (c == null || p.number != c.number || c.getState() != Call.State.TALKING || !p.taps.contains(c.number) || c.getMuted() || c.getHeld() || !p.may()))
                throw new AssertionError("a microphone is open without a tap on that phone for that call");
            if (p.play && (c == null || c.getState() != Call.State.TALKING || !p.taps.contains(c.number) || c.getHeld())) throw new AssertionError("sound without a tap");
            if (!p.capture && p.calls.may(p.number)) throw new AssertionError("sound goes out with a closed microphone");
        }
    }

    private static Phone[] three() {
        Line l = new Line();
        return new Phone[]{new Phone(l, 1), new Phone(l, 2), new Phone(l, 3)};
    }

    /** Ana calls, Ben answers, and the way is open. */
    private static void talk(Phone ana, Phone ben) {
        ana.call(ben, 7);
        ana.line.pass(1000);
        ben.answer();
        ana.line.pass(1000);
        ana.line(true);
        ben.line(true);
        look(ana.line);
    }

    private static boolean silent(Phone... some) {
        for (Phone p : some) if (p.capture || p.play || p.may()) return false;
        return true;
    }

    static void run() {
        System.out.println("  the luck of the calls: -Dcalls=" + SEED);
        ordinary();
        endings();
        crossed();
        late();
        interrupted();
        bad();
    }

    private static void ordinary() {
        Phone[] p = three();
        Phone ana = p[0], ben = p[1];
        Line l = ana.line;
        Call c = ana.call(ben, 7);
        check(c.getState() == Call.State.CALLING && ana.call(p[2], 7) == null, "one call at a time");
        l.pass(1000);
        check(ben.rings() && ana.state() == Call.State.RINGING && silent(ana, ben), "it rings, and nobody is heard");
        ana.line(true);
        ben.line(true);
        check(silent(ana, ben), "also when the way is open: nobody has answered");
        ben.answer();
        check(ben.state() == Call.State.CONNECTING && silent(ben), "who answers waits for the word of who calls");
        l.pass(1000);
        check(ana.capture && ben.capture && ana.play && ben.play && ana.state() == Call.State.TALKING && ben.state() == Call.State.TALKING, "they talk");
        ana.calls.mute(c.number, true);
        check(!ana.capture && ana.play && !ana.may() && ben.capture, "muted: the microphone is closed, and she still hears");
        ana.calls.mute(c.number, false);
        check(ana.capture, "and open again");
        l.pass(3_600_000);
        check(ana.state() == Call.State.TALKING && ben.state() == Call.State.TALKING && l.plans.isEmpty(), "for an hour, and no clock wakes anybody");
        ben.end();
        check(silent(ben), "who hangs up is silent at once, before the other one knows");
        l.pass(1000);
        check(silent(ana, ben) && ana.why() == Call.Why.HUNG_UP && ben.why() == Call.Why.HUNG_UP && ana.missed.isEmpty() && ben.missed.isEmpty(), "and then the other one");
        ana.calls.dismiss();
        check(ana.state() == null && ana.call(ben, 7) != null, "and one can call again");
    }

    private static void endings() {
        Phone[] p = three();
        Phone ana = p[0], ben = p[1], eva = p[2];
        Line l = ana.line;
        ana.call(ben, 7);
        l.pass(1000);
        ben.end();
        l.pass(1000);
        check(ana.why() == Call.Why.DECLINED && ben.missed.isEmpty(), "no");
        ana.call(ben, 7);
        l.pass(1000);
        ana.end();
        l.pass(1000);
        check(!ben.rings() && ben.missed.equals(Arrays.asList("1 HUNG_UP")), "she thought better of it");
        ana.call(ben, 7);
        l.pass(60_000);
        check(ana.why() == Call.Why.NO_ANSWER && !ben.rings() && ben.missed.size() == 2, "nobody answers");
        ben.on = false;
        ana.call(ben, 7);
        l.pass(44_000);
        check(ana.state() == Call.State.CALLING, "a phone that is off does not ring");
        l.pass(3000);
        check(ana.why() == Call.Why.NO_ANSWER && l.plans.isEmpty(), "and after a while she stops");
        ben.on = true;
        l.pass(1000);
        check(ben.missed.size() == 2, "he is not told later of a call that never reached him");

        talk(ana, ben);
        Call seen = ben.calls.getNow();
        ana.sent.clear();
        eva.call(ana, 9);
        l.pass(3000);
        check(eva.why() == Call.Why.BUSY && ana.capture && ben.capture && ana.missed.size() == 1, "who calls meanwhile hears that the line is busy, and nothing else");
        for (Object[] s : ana.sent) check(((Peer) s[0]).device == 3 && (s[4] == null || s[4] == Call.Why.BUSY), "not with whom, nor in which tribe");
        ana.calls.gone(x -> x.tribe == 7);
        check(ana.why() == Call.Why.GONE && silent(ana), "who is no longer in the tribe is no longer in the call");
        ben.line(false);
        l.pass(5000);
        check(seen.getState() == Call.State.ENDED && silent(ben), "and the other side ends too");
    }

    private static void crossed() {
        int both = 0;
        for (int turn = 0; turn < 80; turn++) {
            Phone[] p = three();
            Phone ana = p[0], ben = p[1]; // whoever begins, the call of the lower number stays
            Line l = ana.line;
            Call hers = turn < 40 ? ana.call(ben, 7) : null, his = turn < 40 ? null : ben.call(ana, 7);
            l.pass(turn % 40 * 7);
            if (turn < 40) his = ben.call(ana, 7); // he may not know yet
            else hers = ana.call(ben, 7);
            l.pass(5000);
            if (his == null || hers == null) continue;
            both++;
            check(ben.rings() && ben.calls.getNow().number == hers.number && ana.state() == Call.State.RINGING && silent(ana, ben), "they call each other: one of both stays, and he still has to answer it");
            ana.line(true);
            ben.line(true);
            l.pass(5000);
            check(silent(ana, ben), "his tap was for the other one");
            ben.answer();
            l.pass(1000);
            check(ana.capture && ben.capture, "now they talk");
        }
        check(both > 40, "at the same time: " + both);
        Phone[] p = three();
        p[0].call(p[1], 7);
        p[1].call(p[0], 8);
        p[0].line.pass(3000);
        check(silent(p[0], p[1]) && !(p[0].rings() && p[1].rings()), "the same two people from two tribes: nothing opens by itself");
        p[0].line.pass(100_000);
        check(p[0].state() == Call.State.ENDED && p[1].state() == Call.State.ENDED, "and nothing stays hanging");
    }

    private static void late() {
        Phone[] p = three();
        Phone ana = p[0], ben = p[1], eva = p[2];
        Line l = ana.line;
        // Somebody has kept everything that Ana sent, and sends it again
        talk(ana, ben);
        List<Object[]> kept = new ArrayList<>(ana.sent);
        ben.end();
        l.pass(1000);
        Runnable again = () -> { for (Object[] s : kept) { ana.deliver((Peer) s[0], (Calls.Kind) s[1], (long) s[2], (long) s[3], (Call.Why) s[4]); l.pass(200); } };
        again.run();
        check(!ben.rings() && silent(ben), "an old call does not ring again");
        ben.begin();
        ana.on = false; // she cannot even say that it is not her
        again.run();
        l.pass(200_000);
        ana.on = true;
        check(!ben.rings() && ben.state() == null && ben.missed.isEmpty() && silent(ben), "nor after a restart, when nobody remembers it");

        // The word that they have hung up gets lost
        ana.call(ben, 7);
        l.pass(1000);
        l.loss = 1;
        ana.end();
        l.loss = 0;
        check(ben.rings(), "he does not know");
        l.pass(3000);
        check(!ben.rings(), "but his phone asks, and stops ringing within seconds");

        // Somebody with a strange version says "go" before he has answered
        ana.call(ben, 7);
        l.pass(1000);
        Call early = ben.calls.getNow();
        long mark = (long) ben.sent.get(ben.sent.size() - 1)[3];
        ana.deliver(ben.peer(7), Calls.Kind.GO, early.number, mark, null);
        ben.line(true);
        check(silent(ben) && ben.rings(), "that opens nothing");
        ben.answer();
        check(silent(ben), "nor does it count when he answers");
        ana.end();
        l.pass(1000);

        // Ben began anew and calls her. An old invitation of hers arrives, from when she called him
        Object[] first = null;
        for (Object[] s : ana.sent) if (s[1] == Calls.Kind.INVITE) { first = s; break; }
        ben.begin();
        for (int n = 0; n < 6; n++) {
            if (n == 1) ben.call(ana, 7);
            ana.deliver((Peer) first[0], (Calls.Kind) first[1], (long) first[2], (long) first[3], null);
            l.pass(70);
        }
        l.pass(3000);
        check(ben.state() == Call.State.RINGING && ana.rings(), "that does not end his call");
        ben.end();
        l.pass(1000);
        final Object[] old1 = first;
        ben.begin();
        ana.call(ben, 7);
        for (int n = 0; n < 6; n++) { l.pass(30); ana.deliver((Peer) old1[0], (Calls.Kind) old1[1], (long) old1[2], (long) old1[3], null); }
        l.pass(3000);
        check(ben.rings() && ana.state() == Call.State.RINGING, "nor the one that she makes now");
        ana.end();
        l.pass(1000);

        // She calls, hangs up, and calls again. What she said in the first call comes when they are talking already
        int id = 50;
        for (boolean ours : new boolean[]{false, true}) for (boolean talking : new boolean[]{true, false}) {
            l.pass(1000);
            Phone one = new Phone(l, id++), two = new Phone(l, id++);
            long[] held = new long[2];
            one.stop = Calls.Kind.PROOF;
            held[0] = one.call(two, 7).number;
            l.pass(500);
            for (Object[] s : one.sent) if (s[1] == Calls.Kind.PROOF) held[1] = (long) s[3];
            check(held[1] != 0 && !two.rings(), "the first one is under way");
            l.loss = 1;
            one.end();
            l.loss = 0;
            one.stop = null;
            Phone calls = ours ? two : one, hears = ours ? one : two;
            Call second = calls.call(hears, 7);
            l.pass(1000);
            check(hears.rings(), "the second one rings");
            if (talking) {
                hears.answer();
                l.pass(1000);
                one.line(true);
                two.line(true);
            }
            one.deliver(two.peer(7), Calls.Kind.PROOF, held[0], held[1], null);
            l.pass(3000);
            check(one.calls.getNow().number == second.number && two.calls.getNow().number == second.number && two.missed.isEmpty() && one.capture == talking && two.capture == talking && (talking || hears.rings()), "and nothing that was said in the first one touches it");
            one.end();
            l.pass(1000);
        }

        // Cancel crosses answer
        ana.call(ben, 7);
        l.pass(1000);
        ana.end();
        ben.answer();
        ben.line(true);
        ana.line(true);
        check(silent(ana, ben), "she hangs up while he answers");
        l.pass(1000);
        check(silent(ana, ben) && ana.state() == Call.State.ENDED && ben.state() == Call.State.ENDED, "and no microphone was ever open");

        // The tap was for a call that is over
        eva.call(ben, 7);
        l.pass(1000);
        long old = ben.calls.getNow().number;
        eva.end();
        l.pass(1000);
        ana.call(ben, 7);
        l.pass(1000);
        check(ben.rings() && !ben.calls.answer(old) && ben.rings(), "a tap on a call that has just gone does not answer the next one");
        ben.answer();
        l.pass(1000);
        ana.line(true);
        ben.line(true);
        check(ben.capture && !ben.calls.may(old), "a microphone that Android opens late for the old one is not for this one");
        long talking = ben.calls.getNow().number;
        ben.calls.end(old);
        ben.calls.mute(old, true);
        ben.calls.line(old, false);
        check(ben.capture && ben.calls.may(talking), "nor does anything else of the old one touch it");

        // GO arrives after he has hung up
        ana.end();
        l.pass(1000);
        l.slow = 3000;
        ana.call(ben, 7);
        l.pass(13_000);
        check(ben.rings(), "a slow line");
        ben.answer();
        l.pass(4000);
        ben.end();
        ben.line(true);
        l.pass(20_000);
        check(silent(ana, ben) && ana.state() == Call.State.ENDED, "what comes after hanging up opens nothing");
    }

    private static void interrupted() {
        Phone[] p = three();
        Phone ana = p[0], ben = p[1];
        Line l = ana.line;
        talk(ana, ben);
        long number = ben.calls.getNow().number;
        ben.calls.hold();
        check(silent(ben) && ana.capture, "a normal phone call, or the headphones are gone: silence in both directions");
        ben.line(false);
        ben.line(true);
        l.pass(10_000);
        check(silent(ben), "and nothing opens it again by itself");
        ben.calls.mute(number, true);
        ben.calls.resume(number);
        check(!ben.capture && ben.play, "only the person. And muted stays muted");
        ben.calls.mute(number, false);
        ana.line(false);
        check(silent(ana) && ana.state() == Call.State.RECONNECTING, "without a way nothing is recorded");
        l.pass(20_000);
        ana.line(true);
        check(ana.capture && ana.state() == Call.State.TALKING, "she is back within half a minute");
        ana.line(false);
        l.pass(31_000);
        check(ana.why() == Call.Why.LOST && ben.state() == Call.State.ENDED && silent(ana, ben), "or not");

        // Android lets no clock run for a while, and something else happens first
        talk(ana, ben);
        ana.line(false);
        l.now += 31_000;
        ana.line(true);
        check(ana.why() == Call.Why.LOST && silent(ana), "after half a minute it is over, whoever says it first");
        l.pass(60_000);
        ben.end();
        l.pass(1000);
        ana.call(ben, 7);
        l.pass(1000);
        l.now += 44_500;
        check(!ben.answer() && ben.why() == Call.Why.NO_ANSWER && silent(ben), "nor can one answer a call that nobody makes any more");
        l.pass(60_000);

        // In and out of a tunnel
        talk(ana, ben);
        l.pass(3000);
        for (int n = 0; n < 5; n++) { ana.line(false); l.pass(50); ana.line(true); l.pass(50); }
        ana.line(false);
        ana.sent.clear();
        l.pass(20_500);
        check(ana.sent.size() >= 9 && ana.sent.size() <= 11, "one clock, and not one for each time: " + ana.sent.size());
        ana.line(true);
        l.pass(3000);
        check(l.plans.isEmpty() && ana.capture, "and none when all is well");
        ana.end();
        l.pass(1000);

        // Lumbre closes on one side, and that person calls again
        talk(ana, ben);
        ana.begin();
        ana.call(ben, 7);
        l.pass(1000);
        check(ben.rings() && silent(ben), "who begins anew can call again, and it has to be answered again");
        ben.end();

        // A muted one answers twice
        p = three();
        talk(p[0], p[1]);
        Phone she = p[0], he = p[1];
        she.calls.mute(she.calls.getNow().number, true);
        for (Object[] s : new ArrayList<>(he.sent)) he.deliver((Peer) s[0], (Calls.Kind) s[1], (long) s[2], (long) s[3], (Call.Why) s[4]);
        she.line.pass(1000);
        check(!she.capture && she.calls.getNow().getMuted(), "an answer that comes twice does not open a muted microphone");

        // Many who ask do not keep the phone from ringing for long
        Line w = new Line();
        Phone one = new Phone(w, 1);
        for (int n = 10; n < 60; n++) one.calls.hear(new Peer(7, n), Calls.Kind.INVITE, n, 0, null);
        Phone friend = new Phone(w, 2);
        w.pass(21_000);
        friend.call(one, 7);
        w.pass(1000);
        check(one.rings() && one.calls.getNow().peer.device == 2, "fifty who only ask are forgotten in seconds");
    }

    /** Anything at any time, on a line that loses and repeats. "look" watches after every step. */
    private static void bad() {
        int talked = 0;
        for (int round = 0; round < 400; round++) {
            Phone[] p = three();
            Line l = p[0].line;
            l.loss = luck.nextInt(4) * .1;
            l.twice = luck.nextInt(3) * .2;
            for (int step = 0; step < 120; step++) {
                Phone x = p[luck.nextInt(3)], y = p[luck.nextInt(3)];
                Call c = x.calls.getNow();
                Phone one = null, two = null; // who talk with each other
                for (Phone q : p) for (Phone r : p) if (q.id < r.id && q.state() == Call.State.TALKING && r.state() == Call.State.TALKING && q.calls.getNow().number == r.calls.getNow().number) { one = q; two = r; }
                long number = one == null ? 0 : one.calls.getNow().number;
                int does = luck.nextInt(12), lives = one == null ? 0 : one.life + two.life;
                boolean cut = does == 5 || does == 8;
                switch (does) {
                    case 0: case 1: if (x != y) x.call(y, 7 + luck.nextInt(2)); break;
                    case 2: case 3: case 4: x.answer(); break;
                    case 5: if (luck.nextInt(3) == 0) x.end(); break;
                    case 6: case 7: x.line(true); break;
                    case 8: if (luck.nextInt(3) == 0) x.line(false); break;
                    case 9: if (c != null) x.calls.mute(c.number, luck.nextBoolean()); break;
                    case 10: if (luck.nextBoolean()) x.calls.hold(); else if (c != null) x.calls.resume(c.number); break;
                    default: if (luck.nextInt(8) == 0) x.begin();
                }
                look(l);
                l.pass(luck.nextInt(4) * luck.nextInt(1500));
                look(l);
                if (one != null && !cut && lives == one.life + two.life && (one.state() != Call.State.TALKING || two.state() != Call.State.TALKING || one.calls.getNow().number != number || two.calls.getNow().number != number))
                    throw new AssertionError("two who talk were cut off, and neither of them did it");
                if (p[0].capture && p[1].capture || p[1].capture && p[2].capture || p[0].capture && p[2].capture) talked++;
            }
            // In the end the line is good again, and whoever still talks talks with somebody who does
            l.loss = l.twice = 0;
            for (Phone x : p) if (x.state() != Call.State.TALKING) x.line(false);
            for (Phone x : p) x.line(x.state() == Call.State.TALKING);
            for (Phone x : p) { // sound that nobody sends is a broken line
                Call c = x.calls.getNow();
                if (c == null || c.getState() != Call.State.TALKING) continue;
                boolean other = false;
                for (Phone y : p) if (y != x && y.state() == Call.State.TALKING && y.calls.getNow().number == c.number) other = true;
                if (!other) x.line(false);
            }
            l.pass(200_000);
            for (Phone x : p) {
                Call.State s = x.state();
                if (s != null && s != Call.State.ENDED && s != Call.State.TALKING) throw new AssertionError("a call that neither begins nor ends: " + s);
                if (s == Call.State.TALKING) {
                    int both = 0;
                    for (Phone y : p) if (y.state() == Call.State.TALKING && y.calls.getNow().number == x.calls.getNow().number) both++;
                    if (both != 2) throw new AssertionError("somebody talks alone");
                }
            }
        }
        check(talked > 200, "anything at any time: no microphone without a tap, no call that comes back, none that hangs. They talked " + talked + " times");
    }
}
