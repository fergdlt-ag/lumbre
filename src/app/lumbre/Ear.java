package app.lumbre;

import java.util.TreeMap;

/** One spoken message. Puts late packets back in order, skips lost ones, and can be played again. */
final class Ear {
    static final int MAX = 700; // 70 seconds

    final long member, to, born = now();
    boolean queued;          // waiting for its turn at the loudspeaker
    private long heard = born;
    private final TreeMap<Integer, byte[]> chunks = new TreeMap<>();
    private int next = -1, end = Integer.MAX_VALUE;

    Ear(long member, long to) {
        this.member = member;
        this.to = to;
    }

    synchronized void offer(int seq, byte[] audio) {
        if (seq < MAX) chunks.put(seq, audio);
        heard = now();
        notifyAll();
    }

    synchronized void over(int seq) {
        end = seq;
        notifyAll();
    }

    /** Is somebody speaking into it at this moment? */
    synchronized boolean live() {
        return end == Integer.MAX_VALUE && now() - heard < 3000;
    }

    long age() {
        return now() - born;
    }

    synchronized void rewind() {
        next = -1;
    }

    /** The next tenth of a second of sound, or null when the message has finished. */
    synchronized byte[] take() throws InterruptedException {
        long start = now();
        if (next < 0) { // gather a small cushion first, so the voice does not stutter
            while (chunks.size() < 3 && end == Integer.MAX_VALUE && now() - start < 400) wait(50);
            next = chunks.isEmpty() ? 0 : chunks.firstKey();
            start = now();
        }
        while (true) {
            byte[] c = chunks.get(next);
            if (c != null) {
                next++;
                return c;
            }
            if (next >= end) return null;
            Integer later = chunks.higherKey(next);
            long patience = later != null || end != Integer.MAX_VALUE ? 150 : 2000;
            if (now() - start < patience) wait(25);
            else if (later != null) next = later;
            else {
                end = next;
                return null;
            }
        }
    }

    private static long now() {
        return System.nanoTime() / 1_000_000;
    }
}
