package app.lumbre;

import java.util.Arrays;

/** How long each of the two takes, on a computer or on a phone. The first time is measured apart: then nothing is ready yet. Speed ours|theirs [how often] */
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

    /** One of them in each process, or the second would find everything warm. */
    public static void main(String[] a) {
        boolean ours = a.length == 0 || a[0].equals("ours");
        int n = a.length > 1 ? Integer.parseInt(a[1]) : 1000, warm = n;
        String who = ours ? "ours" : "Bouncy Castle";
        System.out.println(System.getProperty("java.vm.name") + " " + System.getProperty("java.version") + ", " + System.getProperty("os.arch") + ", " + Runtime.getRuntime().availableProcessors() + " processors");
        byte[] seed = Keys.random(64), m = Keys.random(32), psk = Keys.random(32);
        many(who + ", a key from its seed", warm, n, ours ? () -> Kem.publicKey(seed) : () -> KemBouncy.publicKey(seed));
        byte[] pub = Kem.publicKey(seed), c = Kem.wrap(pub, m)[1];
        many(who + ", a secret for somebody", warm, n, ours ? () -> Kem.wrap(pub, m) : () -> KemBouncy.wrap(pub, m));
        many(who + ", and opening it", warm, n, ours ? () -> Kem.unwrap(seed, c) : () -> KemBouncy.unwrap(seed, c));
        many(who + ", the keys of a call, both ends", warm / 5, n / 5, () -> call(ours, psk));
    }
}
