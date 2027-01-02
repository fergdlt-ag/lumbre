package app.lumbre;

import java.util.*;

import static app.lumbre.CoreTest.check;

/** A search by Bluetooth that changes its pace, with a clock and a radio made of nothing. */
final class SeekerTest {
    private static final class Air implements Seeker.Air {
        long now = 100_000;
        boolean off;
        final List<String> did = new ArrayList<>();
        final List<Object[]> plans = new ArrayList<>();

        @Override public long now() { return now; }

        @Override public void start(boolean gently) {
            if (off) throw new IllegalStateException("off");
            did.add(gently ? "gently" : "eagerly");
        }

        @Override public void stop() { did.add("stop"); }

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

    static void run() {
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
        b.pass(7000, false);
        check(b.did().equals("stop"), "without Bluetooth nothing runs, and nothing breaks");
        b.off = false;
        t.want(true);
        check(b.did().equals("gently"), "and the next wish begins again");
    }
}
