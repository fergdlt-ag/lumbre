package app.lumbre;

import java.util.Arrays;

/** How long each of the two takes, on a computer or on a phone. The first time is measured apart: then nothing is ready yet. So there is one thing in each process, and what it needs is prepared by the other of the two. Speed ours|theirs key|wrap|open|call [how often] */
final class Speed {
    private interface Work { Object go(); }

    private static volatile Object sink; // so that nobody finds out that the result is not used

    private static long once(Work w) {
        long t = System.nanoTime();
        sink = w.go();
        return System.nanoTime() - t;
    }

    private static void many(String what, int warm, int n, Work w) {
        long first = once(w);
        for (int i = 0; i < warm; i++) sink = w.go();
        long[] t = new long[n];
        for (int i = 0; i < n; i++) t[i] = once(w);
        Arrays.sort(t);
        long bytes = 0;
        try {
            bytes = Memory.of(w);
        } catch (Throwable e) {
            // Android does not say it
        }
        System.out.printf("%-34s first %8d us   then %6d us in the middle, %6d us for 95 of 100   (%d times after %d)%s%n", what, first / 1000, t[n / 2] / 1000, t[n * 95 / 100] / 1000, n, warm, bytes > 0 ? "   " + bytes / 1024 + " KB each" : "");
    }

    /** What is thrown away each time. Only where Java tells. */
    private static final class Memory {
        static long of(Work w) {
            com.sun.management.ThreadMXBean m = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
            long id = Thread.currentThread().getId(), before = m.getThreadAllocatedBytes(id);
            for (int i = 0; i < 100; i++) sink = w.go();
            return (m.getThreadAllocatedBytes(id) - before) / 100;
        }
    }

    private static Object call(boolean ours, byte[] psk) {
        if (ours) {
            CallKeys a = new CallKeys(true, psk), b = new CallKeys(false, psk);
            b.hear(a.hear(b.hear(a.begin())));
            if (!b.getDone()) throw new AssertionError();
            return b.key(true, "voice");
        }
        CallKeysBouncy a = new CallKeysBouncy(true, psk), b = new CallKeysBouncy(false, psk);
        b.hear(a.hear(b.hear(a.begin())));
        if (!b.getDone()) throw new AssertionError();
        return b.key(true, "voice");
    }

    public static void main(String[] a) {
        boolean ours = a[0].equals("ours");
        int n = a.length > 2 ? Integer.parseInt(a[2]) : 1000;
        String who = ours ? "ours" : "Bouncy Castle";
        byte[] seed = Keys.random(64), m = Keys.random(32);
        switch (a[1]) {
            case "key": many(who + ", a key from its seed", n, n, ours ? () -> Kem.publicKey(seed) : () -> KemBouncy.publicKey(seed)); break;
            case "wrap": {
                byte[] pub = ours ? KemBouncy.publicKey(seed) : Kem.publicKey(seed);
                many(who + ", a secret for somebody", n, n, ours ? () -> Kem.wrap(pub, m) : () -> KemBouncy.wrap(pub, m));
                break;
            }
            case "open": {
                byte[] c = ours ? KemBouncy.wrap(KemBouncy.publicKey(seed), m)[1] : Kem.wrap(Kem.publicKey(seed), m)[1];
                many(who + ", and opening it", n, n, ours ? () -> Kem.unwrap(seed, c) : () -> KemBouncy.unwrap(seed, c));
                break;
            }
            case "call": many(who + ", the keys of a call, both ends", n / 5, n / 5, () -> call(ours, m)); break;
            default: throw new IllegalArgumentException(a[1]);
        }
    }
}
