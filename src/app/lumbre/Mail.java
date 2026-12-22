package app.lumbre;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Envelopes on their way. Every phone carries those of the others until they arrive, for up to a month.
 * Each "hello" describes what a phone has in 300 bytes, as a Bloom filter with fresh salt every time:
 * it may now and then claim an envelope too many, but the next hello will not repeat the same mistake.
 */
final class Mail {
    static final long KEEP = 30 * Keys.DAY;
    private static final int BITS = (Packet.CHUNK - 4) * 8, MOST = 1000, MINE = 100;

    private final List<Note> all = new ArrayList<>();
    private final Set<Long> done = new LinkedHashSet<>(); // delivered: do not take them back
    private final long me;

    Mail(long me) {
        this.me = me;
    }

    List<Note> all() {
        return new ArrayList<>(all);
    }

    /** True if it is new here. */
    boolean add(Note n, long now) {
        n.heard = now;
        for (Note o : all) if (o.id == n.id) {
            o.heard = now;
            return false;
        }
        if (done.contains(n.id) || n.time > now + Keys.SKEW || n.time < now - KEEP) return false;
        all.add(n);
        all.removeIf(o -> o.time < now - KEEP);
        int mine = 0;
        for (Note o : all) if (o.to == me) mine++;
        if (mine > MINE) drop(true);
        if (all.size() - Math.min(mine, MINE) > MOST) drop(false);
        return true;
    }

    private void drop(boolean mine) {
        for (Note o : all) if (o.to == me == mine && (!mine || o.opened)) {
            done(o);
            return;
        }
    }

    void done(Note n) {
        all.remove(n);
        done.add(n.id);
        if (done.size() > 4000) done.remove(done.iterator().next());
    }

    boolean finished(long id) {
        return done.contains(id);
    }

    byte[] describe() {
        byte[] b = new byte[Packet.CHUNK];
        System.arraycopy(Keys.random(4), 0, b, 0, 4);
        for (Note n : all) for (int k = 0; k < 4; k++) {
            int i = bit(b, n.id, k);
            b[4 + i / 8] |= (byte) (1 << i % 8);
        }
        return b;
    }

    static boolean has(byte[] b, long id) {
        for (int k = 0; k < 4; k++) {
            int i = bit(b, id, k);
            if ((b[4 + i / 8] >> i % 8 & 1) == 0) return false;
        }
        return true;
    }

    /** Is the description sparse enough to take "I have it" at its word? */
    static boolean certain(byte[] b) {
        int ones = 0;
        for (int i = 4; i < b.length; i++) ones += Integer.bitCount(b[i] & 255);
        return ones < BITS / 6; // under one mistake in a thousand
    }

    private static int bit(byte[] salt, long id, int k) {
        long x = id ^ (ByteBuffer.wrap(salt).getInt() & 0xffffffffL) * 0x9E3779B97F4A7C15L + k * 0xC2B2AE3D27D4EB4FL;
        x = (x ^ x >>> 31) * 0xBF58476D1CE4E5B9L;
        x = (x ^ x >>> 27) * 0x94D049BB133111EBL;
        return (int) (((x ^ x >>> 31) >>> 1) % BITS);
    }

    byte[] toBytes() {
        ByteBuffer b = ByteBuffer.allocate(4 + all.size() * (Packet.CHUNK + 9) + done.size() * 8).putInt(all.size());
        for (Note n : all) b.put(n.pack()).putLong(n.item).put((byte) (n.opened ? 1 : 0));
        for (long id : done) b.putLong(id);
        return b.array();
    }

    void fromBytes(byte[] raw) {
        if (raw == null) return;
        ByteBuffer b = ByteBuffer.wrap(raw);
        for (int i = b.getInt(); i > 0; i--) {
            byte[] one = new byte[Packet.CHUNK];
            b.get(one);
            Note n = Note.unpack(one);
            n.item = b.getLong();
            n.opened = b.get() == 1;
            all.add(n);
        }
        while (b.hasRemaining()) done.add(b.getLong());
    }
}
