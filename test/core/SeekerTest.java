package app.lumbre;

import java.util.*;

import static app.lumbre.CoreTest.check;

/** A search by Bluetooth that changes its pace, with a clock and a radio made of nothing. */
final class SeekerTest {
    private static final class Air implements Seeker.Air {
        long now = 100_000;
        boolean off, hasty, stuck;
        final List<String> did = new ArrayList<>();
        final List<Object[]> plans = new ArrayList<>();

        @Override public long now() { return now; }

        @Override public boolean on() { return !off; }

        final Meter meter = new Meter(0);

        @Override public void runs(Boolean gently) {
            meter.run(Meter.While.GENTLE, gently != null && gently, now);
            meter.run(Meter.While.EAGER, gently != null && !gently, now);
        }

        final List<Runnable> failures = new ArrayList<>(); // what Android calls for each search, if it thinks better of it
        int running;

        @Override public Runnable start(boolean gently, Runnable failed) {
            if (off) throw new IllegalStateException("off");
            did.add(gently ? "gently" : "eagerly");
            failures.add(failed);
            running++;
            if (hasty) failed.run();
            return () -> {
                if (off || stuck) throw new IllegalStateException("no");
                did.add("stop");
                running--;
            };
        }

        @Override public void later(long ms, Runnable what) { plans.add(new Object[]{now + ms, what}); }

        /** Time goes by. Asleep: nothing that was planned happens. */
        void pass(long ms, boolean asleep) {
            now += ms;
            if (asleep) return;
            for (Object[] p : new ArrayList<>(plans)) if ((long) p[0] <= now) {
                plans.remove(p);
                ((Runnable) p[1]).run();
            }
        }

        String did() {
            String s = String.join(" ", did);
            did.clear();
            return s;
        }
    }

    /** What is counted, to know what Lumbre costs. */
    private static void meter() {
        Meter m = new Meter(1000);
        m.run(Meter.While.EAGER, true, 2000);
        m.run(Meter.While.EAGER, true, 5000);
        check(m.how(Meter.While.EAGER, 6000) == 4000, "what goes on counts, and to say it twice changes nothing");
        m.run(Meter.While.EAGER, false, 7000);
        m.run(Meter.While.EAGER, false, 9000);
        m.run(Meter.While.EAGER, true, 10_000);
        check(m.how(Meter.While.EAGER, 11_000) == 6000 && m.how(Meter.While.GENTLE, 11_000) == 0, "both times together");
        check(Meter.drain(80, 70, 8 * 3_600_000, false) == 1.25, "ten in eight hours");
        check(Meter.drain(80, 70, 8 * 3_600_000, true) == null && Meter.drain(70, 80, 8 * 3_600_000, false) == null && Meter.drain(80, 79, 60_000, false) == null, "down, charged and down again says nothing, nor does a minute");
        check(Meter.used(2_500_000, 2_100_000, false) == 400 && Meter.used(2_500_000, 2_100_000, true) == null && Meter.used(0, 0, false) == null && Meter.used(Long.MIN_VALUE, Long.MIN_VALUE, false) == null, "and some phones do not count");
        m.count(Meter.Times.PULSE);
        m.again(20_000);
        check(m.how(Meter.Times.PULSE) == 0 && m.how(Meter.While.EAGER, 21_000) == 1000 && m.getSince() == 20_000, "from zero, and what goes on goes on");
    }

    static void run() {
        meter();
        Air a = new Air();
        Seeker s = new Seeker(a);
        s.want(true);
        check(a.did().equals("gently"), "in a pocket it looks gently");
        a.pass(60_000, false);
        s.want(false);
        a.pass(2000, false);
        s.want(true);
        check(a.did().equals("stop eagerly") && a.plans.size() == 1, "opened and locked again after two seconds: Android wants us to wait");
        a.pass(4999, false);
        check(a.did().isEmpty(), "not before its time");
        a.pass(1, false);
        check(a.did().equals("stop gently"), "but then it looks gently again, and not eagerly all night");
        s.want(true);
        a.pass(60_000, false);
        check(a.did().isEmpty() && a.plans.isEmpty(), "and that is all");

        s.want(false);
        a.did();
        for (int n = 0; n < 6; n++) { a.pass(500, false); s.want(n % 2 == 0); }
        check(a.plans.size() == 1, "in and out and in again: one plan");
        a.pass(10_000, false);
        check(a.did().isEmpty(), "and nothing to do, if it ends as it was");

        a.pass(60_000, false);
        s.want(true);
        s.want(false);
        a.did();
        a.pass(240_000, true);
        check(a.did().isEmpty(), "a sleeping phone is not woken for this");
        s.want(false);
        check(a.did().equals("stop eagerly"), "the next pulse does it");
        a.pass(1, false);
        check(a.did().isEmpty(), "once");

        a.pass(1000, false);
        s.want(true);
        s.close();
        check(a.did().equals("stop"), "closed");
        a.pass(60_000, false);
        s.want(true);
        s.close();
        check(a.did().isEmpty(), "and what was planned does not open it again");

        Air b = new Air();
        Seeker t = new Seeker(b);
        t.want(false);
        t.want(true);
        b.did();
        b.off = true;
        b.running = 0; // Android ends them all
        b.pass(7000, false);
        check(b.did().isEmpty(), "without Bluetooth nothing runs, and nothing breaks");
        b.off = false;
        b.pass(240_000, false);
        t.want(true);
        check(b.did().equals("gently") && b.running == 1, "and the next pulse begins again");

        // Bluetooth is on, and Android still does not let us end it
        b.pass(60_000, false);
        b.stuck = true;
        t.want(false);
        check(b.did().isEmpty() && b.running == 1, "then no second one begins beside it");
        long gentle = b.meter.how(Meter.While.GENTLE, b.now);
        b.pass(60_000, false);
        check(b.meter.how(Meter.While.GENTLE, b.now) == gentle + 60_000, "and as it may still run, it still counts");
        check(b.plans.isEmpty(), "nor does the phone insist by itself");
        b.stuck = false;
        t.want(false);
        check(b.did().equals("stop eagerly") && b.running == 1, "the next pulse ends the old one first");
        b.stuck = true;
        b.pass(60_000, false);
        t.want(true);
        b.stuck = false;
        t.close();
        check(b.running == 0, "and closing ends what was left");
        long all = b.meter.how(Meter.While.GENTLE, b.now) + b.meter.how(Meter.While.EAGER, b.now);
        b.pass(60_000, false);
        check(b.meter.how(Meter.While.GENTLE, b.now) + b.meter.how(Meter.While.EAGER, b.now) == all, "and then nothing counts");

        // Android says yes, and a moment later no
        Air c = new Air();
        Seeker u = new Seeker(c);
        u.want(false);
        c.pass(10_000, false);
        u.want(true);
        c.did();
        c.failures.get(1).run();
        check(c.did().equals("stop") && c.running == 0, "refused afterwards: it is not taken for a search that runs");
        u.want(true);
        u.want(true);
        check(c.did().isEmpty() && c.plans.size() == 1, "it does not insist at once");
        c.pass(240_000, true);
        u.want(true);
        check(c.did().equals("gently"), "the next pulse tries again");
        c.pass(10_000, false);
        u.want(true);
        check(c.did().isEmpty() && c.running == 1, "once");
        c.pass(10_000, false);
        u.want(false);
        c.did();
        c.failures.get(2).run();
        check(c.did().isEmpty() && c.running == 1, "what Android says late about an older one does not end the new one");
        c.hasty = true;
        c.pass(10_000, false);
        u.want(true);
        check(c.did().equals("stop gently stop") && c.running == 0, "refused before it has begun");
        c.hasty = false;
        c.pass(10_000, false);
        u.want(true);
        c.did();
        u.close();
        c.failures.get(4).run();
        c.pass(60_000, false);
        u.want(true);
        check(c.did().equals("stop") && c.running == 0, "nor does it open a closed one");
    }
}
